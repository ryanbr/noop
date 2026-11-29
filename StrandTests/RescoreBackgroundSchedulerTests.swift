import XCTest
@testable import Strand

/// #1538: the bookkeeping that makes a deferred re-score actually happen.
///
/// The durable mark is the whole mechanism. If it is not set when work is handed to a background task,
/// the task wakes, finds nothing owed, and returns having done nothing — the deferral would silently DROP
/// the pass rather than move it, which is strictly worse than the livelock it replaced. That failure is
/// invisible on macOS (where the app is never backgrounded, so the branch is never taken) and invisible in
/// a single run on iOS (the score just never appears), which is why it is pinned here.
@MainActor
final class RescoreBackgroundSchedulerTests: XCTestCase {

    private var savedOwed: Any?
    private var savedSeconds: Any?
    private var savedToken: Any?
    private var savedAfterCompleted: Any?
    private var savedAttemptAt: Any?
    private var savedSignalAt: UInt64?
    private var savedCPUProbe: (() -> Double?)?
    private var savedRestSleep: ((Double) async -> Void)?
    private var savedPerRestLog: (() -> Bool)?
    private var savedUptimeProbe: (() -> Double)?

    override func setUp() {
        super.setUp()
        // These live in UserDefaults.standard, shared with every other test in the target. Save and
        // restore rather than assume this suite owns them.
        savedOwed = UserDefaults.standard.object(forKey: RescoreBackgroundScheduler.owedKey)
        savedSeconds = UserDefaults.standard.object(forKey: RescoreBackgroundScheduler.lastPassSecondsKey)
        savedToken = UserDefaults.standard.object(forKey: RescoreBackgroundScheduler.owedTokenKey)
        savedAfterCompleted = UserDefaults.standard.object(
            forKey: RescoreBackgroundScheduler.owedAfterCompletedPassKey)
        savedAttemptAt = UserDefaults.standard.object(forKey: RescoreBackgroundScheduler.lastAttemptStartedAtKey)
        // The drain-signal stamp is static state that outlives a test, so no test inherits a remembered drain.
        savedSignalAt = RescoreBackgroundScheduler.lastOffloadSignalAt
        RescoreBackgroundScheduler.lastOffloadSignalAt = nil
        UserDefaults.standard.removeObject(forKey: RescoreBackgroundScheduler.lastAttemptStartedAtKey)
        UserDefaults.standard.removeObject(forKey: RescoreBackgroundScheduler.owedKey)
        UserDefaults.standard.removeObject(forKey: RescoreBackgroundScheduler.lastPassSecondsKey)
        UserDefaults.standard.removeObject(forKey: RescoreBackgroundScheduler.owedTokenKey)
        UserDefaults.standard.removeObject(forKey: RescoreBackgroundScheduler.owedAfterCompletedPassKey)
        // Pacing state is static too. Leftover real samples above an injected probe would make the window
        // go backwards, and every pacing test would then silently exercise the fallback.
        savedCPUProbe = RescoreBackgroundScheduler.cpuProbe
        savedRestSleep = RescoreBackgroundScheduler.restSleep
        savedPerRestLog = RescoreBackgroundScheduler.perRestLogEnabled
        savedUptimeProbe = RescoreBackgroundScheduler.uptimeProbe
        RescoreBackgroundScheduler.resetCPUSamplesForTesting()
    }

    override func tearDown() {
        RescoreBackgroundScheduler.cpuProbe = savedCPUProbe ?? { RescoreBackgroundScheduler.processCPUSeconds() }
        RescoreBackgroundScheduler.restSleep = savedRestSleep ?? { _ in }
        RescoreBackgroundScheduler.perRestLogEnabled = savedPerRestLog ?? { false }
        if let savedUptimeProbe { RescoreBackgroundScheduler.uptimeProbe = savedUptimeProbe }
        RescoreBackgroundScheduler.isBackgroundedOverride = nil
        RescoreBackgroundScheduler.resetCPUSamplesForTesting()
        RescoreBackgroundScheduler.lastOffloadSignalAt = savedSignalAt
        restore(savedOwed, RescoreBackgroundScheduler.owedKey)
        restore(savedSeconds, RescoreBackgroundScheduler.lastPassSecondsKey)
        restore(savedToken, RescoreBackgroundScheduler.owedTokenKey)
        restore(savedAfterCompleted, RescoreBackgroundScheduler.owedAfterCompletedPassKey)
        restore(savedAttemptAt, RescoreBackgroundScheduler.lastAttemptStartedAtKey)
        super.tearDown()
    }

    private func restore(_ value: Any?, _ key: String) {
        if let value { UserDefaults.standard.set(value, forKey: key) }
        else { UserDefaults.standard.removeObject(forKey: key) }
    }

    // MARK: - The durable mark

    /// A pass that starts owes a re-score until it finishes. The mark is what a LATER process reads to
    /// discover that an earlier one was killed — the killed process never gets to report anything itself.
    func testAStartedPassOwesUntilItCompletes() {
        XCTAssertFalse(RescoreBackgroundScheduler.isRescoreOwed)
        let token = RescoreBackgroundScheduler.markRescoreOwed()
        XCTAssertTrue(RescoreBackgroundScheduler.isRescoreOwed)
        RescoreBackgroundScheduler.markRescoreCompleted(seconds: 12, owedToken: token)
        XCTAssertFalse(RescoreBackgroundScheduler.isRescoreOwed)
    }

    /// Only a completed pass banks a duration, and only a usable one — the policy reads this to decide
    /// whether a background wake can finish the work, so a garbage value must read as "no measurement"
    /// rather than as a number.
    func testOnlyAUsableDurationIsBanked() {
        RescoreBackgroundScheduler.markRescoreCompleted(seconds: 474.778, owedToken: nil)   // fixture: bank a duration, settle nothing
        XCTAssertEqual(RescoreBackgroundScheduler.lastCompletedPassSeconds ?? 0, 474.778, accuracy: 0.001)

        RescoreBackgroundScheduler.markRescoreCompleted(seconds: .nan, owedToken: nil)   // fixture: bank a duration, settle nothing
        XCTAssertEqual(RescoreBackgroundScheduler.lastCompletedPassSeconds ?? 0, 474.778, accuracy: 0.001,
                       "a NaN must not overwrite a good measurement")

        UserDefaults.standard.removeObject(forKey: RescoreBackgroundScheduler.lastPassSecondsKey)
        XCTAssertNil(RescoreBackgroundScheduler.lastCompletedPassSeconds)
    }

    // MARK: - Deferral must move the work, never drop it

    /// The bug this file exists for: deferring has to record the debt, or the background task it defers
    /// to has nothing to find.
    func testDeferringMarksTheWorkOwedAndDoesNotRunIt() async {
        // An earlier pass was killed moments ago: its mark is set and nothing runs now, so the policy defers.
        let killedToken = RescoreBackgroundScheduler.markRescoreOwed(passStarting: true)

        var ran = false
        var logged: [String] = []
        await RescoreBackgroundScheduler.run(isBackground: true, log: { logged.append($0) }) {
            ran = true
        }

        XCTAssertFalse(ran, "the pass must not be started in a context that cannot finish it")
        XCTAssertTrue(RescoreBackgroundScheduler.isRescoreOwed,
                      "the deferred work must be recorded, or the background task does nothing")
        XCTAssertNotEqual(RescoreBackgroundScheduler.currentOwedToken, killedToken,
                          "the deferral records its own debt for the processing task to settle")
        XCTAssertEqual(logged.count, 1)
        XCTAssertTrue(logged[0].contains("deferred"), logged[0])
        XCTAssertTrue(logged[0].contains("outstanding"), logged[0])
    }

    /// A foregrounded pass runs, whatever the measurement says. This is the case the mechanism must not
    /// break: there is no suspension deadline, so deferring would be a pure regression.
    func testAForegroundPassRunsEvenWhenSlow() async {
        RescoreBackgroundScheduler.markRescoreCompleted(seconds: 474.778, owedToken: nil)   // fixture: bank a duration, settle nothing

        var ran = false
        var logged: [String] = []
        await RescoreBackgroundScheduler.run(isBackground: false, log: { logged.append($0) }) {
            ran = true
        }

        XCTAssertTrue(ran)
        XCTAssertTrue(logged.isEmpty, "a pass that simply runs should not narrate itself")
    }

    /// A background offload with nothing outstanding runs now, paced, however long the last pass took.
    func testAnUnmeasuredBackgroundPassRuns() async {
        RescoreBackgroundScheduler.markRescoreCompleted(seconds: 474.778, owedToken: nil)   // fixture: bank a duration, settle nothing
        var ran = false
        await RescoreBackgroundScheduler.run(isBackground: true, log: { _ in }) { ran = true }
        XCTAssertTrue(ran)
    }

    /// A background offload soon after a pass that finished is spaced: it does not run, and the debt it
    /// leaves is what the next offload past the spacing, the processing task or the next foreground pays.
    func testASpacedOffloadIsOwedNotDropped() async {
        let finished = RescoreBackgroundScheduler.markRescoreOwed(passStarting: true)
        RescoreBackgroundScheduler.markRescoreCompleted(seconds: 8, owedToken: finished)
        XCTAssertFalse(RescoreBackgroundScheduler.isRescoreOwed)

        var ran = false
        var logged: [String] = []
        await RescoreBackgroundScheduler.run(isBackground: true, log: { logged.append($0) }) { ran = true }

        XCTAssertFalse(ran, "a pass started moments ago spaces the next backgrounded offload")
        XCTAssertTrue(RescoreBackgroundScheduler.isRescoreOwed, "the spaced offload's data must still be scored")
        XCTAssertEqual(logged.count, 1)
        let line = logged.first ?? ""
        XCTAssertTrue(line.contains("at most every 30 min"), line)
    }

    /// Once work is owed, a further background trigger defers instead of starting a duplicate pass. This
    /// is the livelock fix: #1538 paid for a full eight-minute pass on every offload because nothing
    /// remembered that the previous one had not finished.
    func testASecondBackgroundTriggerDoesNotStartADuplicatePass() async {
        RescoreBackgroundScheduler.markRescoreOwed(passStarting: true)

        var ran = false
        await RescoreBackgroundScheduler.run(isBackground: true, log: { _ in }) { ran = true }
        XCTAssertFalse(ran)
    }

    /// ...unless the owed mark is the running pass's own. The trigger then reaches the engine, which
    /// re-arms one follow-up pass, and records no newer debt for the running pass to fail to settle.
    func testATriggerDuringARunningPassReachesTheEngine() async {
        let runningToken = RescoreBackgroundScheduler.markRescoreOwed()

        var ran = false
        await RescoreBackgroundScheduler.run(isBackground: true, passInProgress: true, log: { _ in }) { ran = true }
        XCTAssertTrue(ran)
        XCTAssertEqual(RescoreBackgroundScheduler.currentOwedToken, runningToken)
    }

    // MARK: - The backstop tick owes nothing

    /// The steady-state tick is a backstop: every real update forces its own pass, so a tick that cannot
    /// run here is simply skipped. Recording a debt for it would send a processing task off to run a
    /// forced full pass when most likely nothing changed — the churn #1146 exists to avoid.
    func testASkippedBackstopDoesNotConjureADebt() async {
        RescoreBackgroundScheduler.markRescoreCompleted(seconds: 474.778, owedToken: nil)   // fixture: bank a duration, settle nothing

        var ran = false
        var logged: [String] = []
        await RescoreBackgroundScheduler.run(isBackground: true, owesOnDefer: false,
                                             log: { logged.append($0) }) { ran = true }

        XCTAssertFalse(ran, "a backstop that cannot finish here must not start")
        XCTAssertFalse(RescoreBackgroundScheduler.isRescoreOwed,
                       "a skipped backstop owes nothing — no real update went unscored")
        XCTAssertEqual(logged.count, 1)
        XCTAssertTrue(logged[0].contains("backstop"), logged[0])
        XCTAssertFalse(logged[0].contains("deferred"),
                       "must not promise a background task that is not coming: \(logged[0])")
    }

    /// ...but a debt a REAL pass already recorded survives a skipped backstop untouched. Clearing it
    /// here would strand the very work the mechanism exists to rescue.
    func testASkippedBackstopLeavesAnExistingDebtAlone() async {
        RescoreBackgroundScheduler.markRescoreOwed()

        await RescoreBackgroundScheduler.run(isBackground: true, owesOnDefer: false, log: { _ in }) {}

        XCTAssertTrue(RescoreBackgroundScheduler.isRescoreOwed)
    }

    /// A backstop still RUNS in the foreground. In the background it does not, however fast the last pass
    /// was: a paced pass costs minutes, and every real update runs its own.
    func testABackstopRunsOnlyInTheForeground() async {
        var foreground = false
        await RescoreBackgroundScheduler.run(isBackground: false, owesOnDefer: false,
                                             log: { _ in }) { foreground = true }
        XCTAssertTrue(foreground)

        var background = false
        RescoreBackgroundScheduler.markRescoreCompleted(seconds: 3, owedToken: nil)   // fixture: bank a duration, settle nothing
        await RescoreBackgroundScheduler.run(isBackground: true, owesOnDefer: false,
                                             log: { _ in }) { background = true }
        XCTAssertFalse(background)
    }

    // MARK: - #1681: whose debt is it?

    /// The reported bug. A pass records its debt, and while it is running a LATER trigger records another
    /// — for data that arrived after this pass had already read its inputs. Completion used to clear one
    /// global boolean unconditionally, erasing that newer debt before the correction it was recorded for
    /// ever ran. The night stayed scored from a partial sync until something unrelated happened to
    /// re-score it.

    // MARK: - #2238: a debt from a COMPLETED pass is not the same as one from an interrupted pass

    /// The distinction the Oura re-score storm turns on. A pass that finishes and is outvoted by a token
    /// recorded mid-pass HAS advanced the watermark, so its resume may ask the fingerprint whether anything
    /// changed. A pass that dies has not, so its resume must force.
    func testACompletedButUnsettledPassMarksItsDebtAsProven() {
        let mine = RescoreBackgroundScheduler.markRescoreOwed()
        XCTAssertFalse(RescoreBackgroundScheduler.isOwedAfterCompletedPass,
                       "a debt is unproven until the pass owning it finishes")

        _ = RescoreBackgroundScheduler.markRescoreOwed()   // a newer trigger lands mid-pass
        let settled = RescoreBackgroundScheduler.markRescoreCompleted(seconds: 1, owedToken: mine)

        XCTAssertFalse(settled, "an outvoted pass must not settle the debt (#1681)")
        XCTAssertTrue(RescoreBackgroundScheduler.isRescoreOwed)
        XCTAssertTrue(RescoreBackgroundScheduler.isOwedAfterCompletedPass,
                      "#2238: this pass completed and advanced the watermark, so the resume may gate")
    }

    /// A pass that never reaches completion leaves the flag where `markRescoreOwed` put it: false. The
    /// resume then forces, which is the behaviour #1538 relies on.
    func testAnInterruptedPassLeavesItsDebtUnproven() {
        _ = RescoreBackgroundScheduler.markRescoreOwed()
        // no markRescoreCompleted: the process died here

        XCTAssertTrue(RescoreBackgroundScheduler.isRescoreOwed)
        XCTAssertFalse(RescoreBackgroundScheduler.isOwedAfterCompletedPass,
                       "#2238: an interrupted pass never advanced the watermark, so its resume must force")
    }

    /// The flag describes the CURRENT debt. A resume that starts its own pass and is then killed must not
    /// inherit the previous debt's proof, or the chain would gate on a watermark that was never advanced.
    func testAFreshDebtClearsThePreviousProof() {
        let first = RescoreBackgroundScheduler.markRescoreOwed()
        _ = RescoreBackgroundScheduler.markRescoreOwed()
        _ = RescoreBackgroundScheduler.markRescoreCompleted(seconds: 1, owedToken: first)
        XCTAssertTrue(RescoreBackgroundScheduler.isOwedAfterCompletedPass)

        _ = RescoreBackgroundScheduler.markRescoreOwed()   // the resume's own pass starts, then dies

        XCTAssertFalse(RescoreBackgroundScheduler.isOwedAfterCompletedPass,
                       "#2238: proof belongs to the debt that earned it, not to whatever is owed next")
    }

    /// A settled pass clears the debt outright, so the flag is moot; pinned so a later change cannot leave
    /// a stale proof behind a cleared debt.
    func testASettledPassLeavesNoOutstandingProof() {
        let mine = RescoreBackgroundScheduler.markRescoreOwed()
        let settled = RescoreBackgroundScheduler.markRescoreCompleted(seconds: 1, owedToken: mine)

        XCTAssertTrue(settled)
        XCTAssertFalse(RescoreBackgroundScheduler.isRescoreOwed)
        XCTAssertFalse(RescoreBackgroundScheduler.isOwedAfterCompletedPass)
    }

    func testADebtRecordedMidPassSurvivesThatPassCompleting() {
        let mine = RescoreBackgroundScheduler.markRescoreOwed()
        _ = RescoreBackgroundScheduler.markRescoreOwed()   // a later trigger, while the pass is still running

        RescoreBackgroundScheduler.markRescoreCompleted(seconds: 9, owedToken: mine)

        XCTAssertTrue(RescoreBackgroundScheduler.isRescoreOwed,
                      "the newer debt must outlive the pass that did not pay it")
    }

    /// …and the pass that DOES hold the current token still settles, or the flag would never clear and
    /// every launch would re-score forever.
    func testTheHolderOfTheCurrentTokenSettles() {
        _ = RescoreBackgroundScheduler.markRescoreOwed()
        let latest = RescoreBackgroundScheduler.markRescoreOwed()
        RescoreBackgroundScheduler.markRescoreCompleted(seconds: 9, owedToken: latest)
        XCTAssertFalse(RescoreBackgroundScheduler.isRescoreOwed)
    }

    /// The duration is telemetry about THIS pass and is banked either way — it is true regardless of
    /// whose debt is now outstanding, and the policy needs it to size a background wake.
    func testAPassThatCannotSettleStillBanksItsDuration() {
        let mine = RescoreBackgroundScheduler.markRescoreOwed()
        _ = RescoreBackgroundScheduler.markRescoreOwed()
        RescoreBackgroundScheduler.markRescoreCompleted(seconds: 33.5, owedToken: mine)
        XCTAssertEqual(RescoreBackgroundScheduler.lastCompletedPassSeconds ?? 0, 33.5, accuracy: 0.001)
    }

    // MARK: - the settlement rule itself

    /// A pass with NO token never settles. That costs one extra pass; the other direction costs a night's
    /// scores until something unrelated re-scores it, which is the failure being fixed.
    func testNoTokenNeverSettles() {
        XCTAssertFalse(RescoreBackgroundScheduler.maySettleDebt(capturedToken: nil, currentToken: "a"))
        XCTAssertFalse(RescoreBackgroundScheduler.maySettleDebt(capturedToken: "", currentToken: ""))
    }

    func testOnlyTheCurrentTokenSettles() {
        XCTAssertTrue(RescoreBackgroundScheduler.maySettleDebt(capturedToken: "a", currentToken: "a"))
        XCTAssertFalse(RescoreBackgroundScheduler.maySettleDebt(capturedToken: "a", currentToken: "b"))
        XCTAssertFalse(RescoreBackgroundScheduler.maySettleDebt(capturedToken: "a", currentToken: nil))
    }

    /// Each mark stamps a DISTINCT token. A counter would need read-modify-write, and two triggers marking
    /// at the same moment could both read N and both write N+1 — losing exactly the debt this protects.
    func testEveryMarkStampsADistinctToken() {
        let seen = Set((0..<50).map { _ in RescoreBackgroundScheduler.markRescoreOwed() })
        XCTAssertEqual(seen.count, 50)
    }

    // MARK: - the outcome has to be reportable

    /// Declining is the interesting outcome, and the caller can only SAY so if it is told. #1538 cost
    /// three nights because the log recorded that scoring had not happened without recording why; a pass
    /// that completes while leaving the mark set looks identical in a capture to one that cleared it.
    func testCompletionReportsWhetherItSettled() {
        let mine = RescoreBackgroundScheduler.markRescoreOwed()
        _ = RescoreBackgroundScheduler.markRescoreOwed()
        XCTAssertFalse(RescoreBackgroundScheduler.markRescoreCompleted(seconds: 1, owedToken: mine),
                       "a pass that could not settle must report that, or the log cannot explain itself")

        let latest = RescoreBackgroundScheduler.markRescoreOwed()
        XCTAssertTrue(RescoreBackgroundScheduler.markRescoreCompleted(seconds: 1, owedToken: latest))
    }

    func testThePassCostLineSeparatesASuspendedPassFromABusyOne() {
        // The field shape: 2 h 27 min of uptime for a pass that is ~2 min of CPU when run in the foreground.
        XCTAssertEqual(RescoreBackgroundScheduler.passCostLogLine(cpuSeconds: 150, elapsedSeconds: 8_813.2,
                                                                  assertionExpiries: 1, backgroundedAtEnd: true),
                       "re-score: cost cpu=150.0s elapsed=8813.2s cpuShare=2% assertionExpired=1 backgrounded=true")
        XCTAssertEqual(RescoreBackgroundScheduler.passCostLogLine(cpuSeconds: nil, elapsedSeconds: 3,
                                                                  assertionExpiries: 0, backgroundedAtEnd: false),
                       "re-score: cost cpu=n/a elapsed=3.0s cpuShare=n/a assertionExpired=0 backgrounded=false")
    }

    func testProcessCpuFieldFormats() {
        XCTAssertEqual(RescoreBackgroundScheduler.processCpuField(12.34), " processCpuTotal=12.3s")
        XCTAssertEqual(RescoreBackgroundScheduler.processCpuField(nil), " processCpuTotal=n/a")
        XCTAssertEqual(RescoreBackgroundScheduler.processCpuField(-1), " processCpuTotal=0.0s")
    }

    func testRefreshLineCarriesCpu() {
        XCTAssertEqual(RescoreBackgroundScheduler.refreshLogLine(milliseconds: 412, cpuSeconds: 3.26),
                       "refresh: 120 days in 412ms processCpuTotal=3.3s")
        XCTAssertEqual(RescoreBackgroundScheduler.refreshLogLine(milliseconds: 0, cpuSeconds: nil),
                       "refresh: 120 days in 0ms processCpuTotal=n/a")
    }

    func testProcessingTaskStartedLine() {
        XCTAssertEqual(RescoreBackgroundScheduler.processingTaskStartedLine(cpuSeconds: 7),
                       "re-score: processing task started processCpuTotal=7.0s")
        XCTAssertEqual(RescoreBackgroundScheduler.processingTaskStartedLine(cpuSeconds: nil),
                       "re-score: processing task started processCpuTotal=n/a")
    }

    func testProcessCPUTimeAdvances() {
        let start = RescoreBackgroundScheduler.processCPUSeconds() ?? 0
        var x = 0.0
        for i in 0..<2_000_000 { x += sin(Double(i)) }
        XCTAssertNotEqual(x, 0)
        XCTAssertGreaterThan(RescoreBackgroundScheduler.processCPUSeconds() ?? 0, start)
    }

    /// Repeated deferrals re-mark the debt but must not refresh the attempt time, or an old unfinished pass
    /// would look recent forever and every offload would keep deferring.
    func testADeferralDoesNotMakeAnOldAttemptLookRecent() async {
        RescoreBackgroundScheduler.markRescoreOwed(passStarting: true)
        let old = Date().timeIntervalSince1970 - RescoreBackgroundPolicy.interruptedRetryCooldownSeconds - 60
        UserDefaults.standard.set(old, forKey: RescoreBackgroundScheduler.lastAttemptStartedAtKey)
        RescoreBackgroundScheduler.markRescoreOwed()
        var ran = false
        await RescoreBackgroundScheduler.run(isBackground: true, log: { _ in }) { ran = true }
        XCTAssertTrue(ran, "an attempt older than the cooldown is retried in the background")
    }

    // MARK: - Holding for an offload

    private var savedOffloadActive: (@MainActor () -> Bool)?
    private var savedHoldLog: (@MainActor (String) -> Void)?

    private func stubOffload(_ active: @escaping @MainActor () -> Bool,
                             log: @escaping @MainActor (String) -> Void = { _ in }) {
        savedOffloadActive = RescoreBackgroundScheduler.offloadActive
        savedHoldLog = RescoreBackgroundScheduler.holdLog
        RescoreBackgroundScheduler.offloadActive = active
        RescoreBackgroundScheduler.holdLog = log
        addTeardownBlock { @MainActor [saved = savedOffloadActive, savedLog = savedHoldLog] in
            RescoreBackgroundScheduler.offloadActive = saved ?? { false }
            RescoreBackgroundScheduler.holdLog = savedLog ?? { _ in }
        }
    }

    /// The pass is held and the work stays owed. The owed mark is durable, so a process killed mid-drain
    /// leaves the work for the next drain end, foreground or BGProcessingTask to find.
    func testHeldPassStaysOwedIfProcessDies() async {
        stubOffload { true }
        XCTAssertFalse(RescoreBackgroundScheduler.isRescoreOwed)

        var ran = false
        var logged: [String] = []
        await RescoreBackgroundScheduler.run(isBackground: true, log: { logged.append($0) }) { ran = true }

        XCTAssertFalse(ran, "no pass starts beside a drain while backgrounded")
        XCTAssertTrue(RescoreBackgroundScheduler.isRescoreOwed, "the held work must remain owed")
        XCTAssertEqual(logged.count, 1)
        XCTAssertTrue(logged.first?.contains("an offload is in progress") == true, logged.first ?? "")
    }

    /// The same drain in the foreground never holds the pass.
    func testForegroundRunsDuringAnOffload() async {
        stubOffload { true }
        var ran = false
        await RescoreBackgroundScheduler.run(isBackground: false, log: { _ in }) { ran = true }
        XCTAssertTrue(ran)
    }

    /// A pass already running waits at its pace point while the drain lasts, says so once, and resumes
    /// when it ends. It returns true so the caller resets its work mark: held time is not work.
    func testPacePointHoldsUntilTheOffloadEnds() async {
        var polls = 0
        var logged: [String] = []
        stubOffload({ false }, log: { logged.append($0) })

        let waited = await RescoreBackgroundScheduler.holdWhileOffloadActive(pollSeconds: 0.01) {
            polls += 1
            return polls <= 3
        }

        XCTAssertTrue(waited)
        XCTAssertEqual(logged.count, 2, "one line to hold and one to resume, not one per poll")
        XCTAssertTrue(logged.first?.hasPrefix("re-score: holding while an offload is in progress processCpuTotal=") == true,
                      logged.first ?? "")
        XCTAssertTrue(logged.last?.hasPrefix("re-score: hold ended, resuming (held ") == true, logged.last ?? "")
        XCTAssertTrue(logged.last!.contains(" processCpuTotal="), logged.last ?? "")
    }

    /// With nothing to hold for, the pace point returns at once and logs nothing.
    func testPacePointDoesNotWaitWithoutAnOffload() async {
        var logged: [String] = []
        stubOffload({ false }, log: { logged.append($0) })
        let waited = await RescoreBackgroundScheduler.holdWhileOffloadActive(pollSeconds: 0.01) { false }
        XCTAssertFalse(waited)
        XCTAssertTrue(logged.isEmpty)
    }

    // MARK: - Grace across offload chunk boundaries

    /// Resets the grace stamp so a test starts with no drain remembered, and restores it after.
    private func isolateDrainSignal(grace: Double? = nil) {
        let savedStamp = RescoreBackgroundScheduler.lastOffloadSignalAt
        let savedGrace = RescoreBackgroundScheduler.offloadGraceSeconds
        RescoreBackgroundScheduler.lastOffloadSignalAt = nil
        if let grace { RescoreBackgroundScheduler.offloadGraceSeconds = grace }
        addTeardownBlock { @MainActor in
            RescoreBackgroundScheduler.lastOffloadSignalAt = savedStamp
            RescoreBackgroundScheduler.offloadGraceSeconds = savedGrace
        }
    }

    /// The signal reads as draining for the grace window after the raw value falls, and not past it.
    func testDrainSignalRidesOutAChunkGap() {
        isolateDrainSignal()
        var raw = true
        stubOffload { raw }
        let t0: UInt64 = 1_000_000_000_000
        XCTAssertTrue(RescoreBackgroundScheduler.offloadDraining(now: t0))
        raw = false
        XCTAssertTrue(RescoreBackgroundScheduler.offloadDraining(now: t0 + 13_000_000_000), "a 13 s gap between sessions is inside the grace")
        let grace = UInt64(RescoreBackgroundScheduler.offloadGraceSeconds * 1_000_000_000)
        XCTAssertFalse(RescoreBackgroundScheduler.offloadDraining(now: t0 + grace + 1_000_000_000), "past the grace")
    }

    /// With nothing ever seen, the signal is quiet: the grace must not invent a drain.
    func testDrainSignalIsQuietWithoutAnyOffload() {
        isolateDrainSignal()
        stubOffload { false }
        XCTAssertFalse(RescoreBackgroundScheduler.offloadDraining())
    }

    /// A push from the source falling starts the grace from the real fall, not from the last poll.
    func testAFallingSignalStartsTheGraceAtTheFall() {
        isolateDrainSignal()
        stubOffload { false }
        let t0: UInt64 = 5_000_000_000_000
        RescoreBackgroundScheduler.noteOffloadSignalFell(now: t0)
        XCTAssertTrue(RescoreBackgroundScheduler.offloadDraining(now: t0 + 1_000_000_000))
        XCTAssertFalse(RescoreBackgroundScheduler.offloadDraining(now: t0 + 60_000_000_000))
    }

    /// A drain-ended event ends the grace: with the raw signal down, the grace window after the fall no longer reads
    /// as a drain, so the refresh that follows is not deferred (and no forced debt is recorded).
    func testDrainEndedEndsTheGraceInsideTheWindow() async {
        isolateDrainSignal()
        stubOffload { false }
        let t0: UInt64 = 7_000_000_000_000
        RescoreBackgroundScheduler.noteOffloadSignalFell(now: t0)
        XCTAssertTrue(RescoreBackgroundScheduler.offloadDraining(now: t0 + 1_000_000_000), "inside the grace")
        RescoreBackgroundScheduler.noteDrainEnded()
        XCTAssertFalse(RescoreBackgroundScheduler.offloadDraining(now: t0 + 1_000_000_000))
        var ran = false
        await RescoreBackgroundScheduler.run(isBackground: false, log: { _ in }) { ran = true }
        XCTAssertTrue(ran)
    }

    /// The raw signal still wins over a cleared grace.
    func testDrainEndedDoesNotHideALiveSignal() {
        isolateDrainSignal()
        stubOffload { true }
        RescoreBackgroundScheduler.noteDrainEnded()
        XCTAssertTrue(RescoreBackgroundScheduler.offloadDraining())
    }

    /// The decision does not start a cold pass in a chunk gap: the raw signal is down but the drain is not over.
    func testNoPassStartsInAChunkGap() async {
        isolateDrainSignal()
        var raw = true
        stubOffload { raw }
        var ran = false
        await RescoreBackgroundScheduler.run(isBackground: true, log: { _ in }) { ran = true }
        XCTAssertFalse(ran)

        raw = false   // HISTORY_END: the gap before the next chunk's beginBackfill
        var logged: [String] = []
        await RescoreBackgroundScheduler.run(isBackground: true, log: { logged.append($0) }) { ran = true }
        XCTAssertFalse(ran, "a gap between chunks is not the end of the drain")
        XCTAssertTrue(logged.first?.contains("an offload is in progress") == true, logged.first ?? "")
    }

    /// One poll landing in a chunk gap must not end the hold, and the resume line is logged once, after
    /// the signal has really stayed down.
    func testAHoldSurvivesOnePollInAChunkGap() async {
        isolateDrainSignal(grace: 0.15)
        var logged: [String] = []
        var calls = 0
        // true, true, then ONE false poll (the gap), true again, then down for good.
        stubOffload({
            calls += 1
            return calls <= 2 || calls == 4
        }, log: { logged.append($0) })
        let waited = await RescoreBackgroundScheduler.holdWhileOffloadActive(
            pollSeconds: 0.02, isHeld: { RescoreBackgroundScheduler.offloadDraining(now: DispatchTime.now().uptimeNanoseconds) })

        XCTAssertTrue(waited)
        XCTAssertGreaterThan(calls, 5, "the hold kept polling past the gap and the later true poll")
        XCTAssertEqual(logged.filter { $0.hasPrefix("re-score: hold ended") }.count, 1)
        XCTAssertEqual(logged.filter { $0.hasPrefix("re-score: holding") }.count, 1)
    }

    // MARK: - Pacing by process CPU

    /// Feeds `cpuProbe` from a list, one value per read, repeating the last one, and clears the samples after
    /// installing it. The test host is the app, whose own launch-time pass can record a real sample between
    /// `setUp` and the stub; a real total above the stubbed values reads as a window going backwards and sends
    /// the pace point to the fallback.
    private func stubProbe(_ values: [Double?]) {
        var i = 0
        RescoreBackgroundScheduler.cpuProbe = {
            defer { i += 1 }
            return values[min(i, values.count - 1)]
        }
        RescoreBackgroundScheduler.resetCPUSamplesForTesting()
    }

    /// Records every rest instead of sleeping.
    private func recordRests() -> () -> [Double] {
        var rests: [Double] = []
        RescoreBackgroundScheduler.restSleep = { rests.append($0) }
        return { rests }
    }

    func testHoldRecordsACPUSamplePerPoll() async {
        stubOffload({ false })
        stubProbe([1, 2, 3, 4, 5, 6])
        var polls = 0
        _ = await RescoreBackgroundScheduler.holdWhileOffloadActive(pollSeconds: 0.01) {
            polls += 1
            return polls <= 3
        }
        XCTAssertGreaterThanOrEqual(RescoreBackgroundScheduler.cpuSamples.count, 3)
    }

    func testPostHoldRestWhenWindowOverBudget() async {
        isolateDrainSignal(grace: 0)
        var draining = true
        stubOffload {
            defer { draining = false }
            return draining
        }
        stubProbe([10, 45])
        let rests = recordRests()
        RescoreBackgroundScheduler.isBackgroundedOverride = true
        var mark = DispatchTime.now().uptimeNanoseconds
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-1")
        XCTAssertFalse(rests().isEmpty, "a window of 45 s after the hold must rest before the next unit")
    }

    func testForegroundPacePointNeverSleepsButSamples() async {
        stubOffload({ false })
        stubProbe([59])
        let rests = recordRests()
        RescoreBackgroundScheduler.isBackgroundedOverride = false
        var mark = DispatchTime.now().uptimeNanoseconds
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-1")
        XCTAssertEqual(rests(), [])
        XCTAssertEqual(RescoreBackgroundScheduler.cpuSamples.count, 1)
    }

    /// Foregrounded during the hold: the drain's CPU is still in the window, but the foreground never rests.
    func testForegroundingDuringTheHoldNeverRests() async {
        isolateDrainSignal(grace: 0)
        RescoreBackgroundScheduler.isBackgroundedOverride = true
        stubOffload({ true }, log: { line in
            if line.hasPrefix("re-score: holding") { RescoreBackgroundScheduler.isBackgroundedOverride = false }
        })
        stubProbe([10, 45])
        let rests = recordRests()
        var mark = DispatchTime.now().uptimeNanoseconds
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-1")
        XCTAssertEqual(rests(), [])
    }

    /// Foregrounded during the first rest: no second rest follows, even with the window still over budget.
    func testForegroundingDuringARestEndsTheRests() async {
        stubOffload({ false })
        stubProbe([50])
        var rests: [Double] = []
        RescoreBackgroundScheduler.restSleep = { seconds in
            rests.append(seconds)
            RescoreBackgroundScheduler.isBackgroundedOverride = false
        }
        RescoreBackgroundScheduler.isBackgroundedOverride = true
        var mark = DispatchTime.now().uptimeNanoseconds
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-1")
        XCTAssertEqual(rests.count, 1)
    }

    /// A sample another caller records after the pace point's own must not send it to the wall-time fallback:
    /// the window ends at the newest sample. The stub records one between the entry sample and the rest
    /// decision, as a drain end or the refresh could.
    func testASampleRecordedMidPointStillReadsTheCPUWindow() async {
        isolateDrainSignal(grace: 0)
        stubOffload {
            RescoreBackgroundScheduler.recordCPUSample()
            return false
        }
        stubProbe([10, 45])
        let rests = recordRests()
        RescoreBackgroundScheduler.isBackgroundedOverride = true
        var mark = DispatchTime.now().uptimeNanoseconds
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-1")
        XCTAssertFalse(rests().isEmpty, "a 45 s window must rest, not fall back to the wall-time rule")
    }

    func testNilCPUFallsBackToWallRest() async throws {
        stubOffload({ false })
        stubProbe([nil])
        let rests = recordRests()
        RescoreBackgroundScheduler.isBackgroundedOverride = true
        var mark = DispatchTime.now().uptimeNanoseconds - 15_000_000_000
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-1")
        XCTAssertEqual(rests().count, 1)
        XCTAssertEqual(try XCTUnwrap(rests().first), 15, accuracy: 0.5)
    }

    func testBackgroundingDoesNotClearSamples() {
        stubProbe([1, 2])
        RescoreBackgroundScheduler.recordCPUSample()
        RescoreBackgroundScheduler.isBackgroundedOverride = true
        RescoreBackgroundScheduler.recordCPUSample()
        RescoreBackgroundScheduler.isBackgroundedOverride = false
        XCTAssertEqual(RescoreBackgroundScheduler.cpuSamples.map(\.cpu), [1, 2])
    }

    func testRestsArePerPacePointCapped() async {
        stubOffload({ false })
        stubProbe([50])
        let rests = recordRests()
        RescoreBackgroundScheduler.isBackgroundedOverride = true
        var mark = DispatchTime.now().uptimeNanoseconds
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-1")
        XCTAssertEqual(rests().count, CPUPacingPolicy.maxRestsPerPacePoint)
    }

    func testGapLineAboveTenSecondsNamesBothPoints() async {
        var logged: [String] = []
        stubOffload({ false }, log: { logged.append($0) })
        RescoreBackgroundScheduler.isBackgroundedOverride = false
        var mark = DispatchTime.now().uptimeNanoseconds

        stubProbe([0, 12])
        RescoreBackgroundScheduler.beginPassPacing()
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-1")
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-2")
        XCTAssertEqual(logged, ["re-score: process CPU gap 12.0s between night-1 and night-2"])

        logged.removeAll()
        RescoreBackgroundScheduler.resetCPUSamplesForTesting()
        stubProbe([0, 9])
        RescoreBackgroundScheduler.beginPassPacing()
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-1")
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-2")
        XCTAssertEqual(logged, [])
    }

    func testAHoldBetweenPointsIsNotAGap() async {
        isolateDrainSignal(grace: 0)
        var logged: [String] = []
        var draining = false
        stubOffload({ draining }, log: { logged.append($0) })
        let rests = recordRests()
        RescoreBackgroundScheduler.isBackgroundedOverride = true
        stubProbe([0, 2, 92])
        RescoreBackgroundScheduler.beginPassPacing()
        var mark = DispatchTime.now().uptimeNanoseconds
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-1")
        draining = true
        RescoreBackgroundScheduler.holdLog = { line in
            logged.append(line)
            draining = false
        }
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-2")
        XCTAssertFalse(logged.contains { $0.contains("process CPU gap") }, "\(logged)")
        XCTAssertEqual(RescoreBackgroundScheduler.passPacing.maxGapCpu, 2, accuracy: 0.001)
        XCTAssertFalse(rests().isEmpty, "the drain's 90 s must be rested off before the next unit")
    }

    func testARestIsNotAGap() async {
        var logged: [String] = []
        stubOffload({ false }, log: { logged.append($0) })
        _ = recordRests()
        RescoreBackgroundScheduler.isBackgroundedOverride = true
        stubProbe([40, 52, 52, 52, 55])
        RescoreBackgroundScheduler.beginPassPacing()
        var mark = DispatchTime.now().uptimeNanoseconds
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-1")
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-2")
        XCTAssertFalse(logged.contains { $0.contains("process CPU gap") }, "\(logged)")
        XCTAssertEqual(RescoreBackgroundScheduler.passPacing.maxGapCpu, 3, accuracy: 0.001)
    }

    func testNoteDrainEndedRecordsACPUSample() {
        stubProbe([7])
        RescoreBackgroundScheduler.noteDrainEnded()
        XCTAssertEqual(RescoreBackgroundScheduler.cpuSamples.map(\.cpu), [7])
    }

    func testPerRestLineOnlyWhenEnabled() async {
        var logged: [String] = []
        stubOffload({ false }, log: { logged.append($0) })
        let rests = recordRests()
        RescoreBackgroundScheduler.isBackgroundedOverride = true
        stubProbe([50])
        var mark = DispatchTime.now().uptimeNanoseconds

        RescoreBackgroundScheduler.perRestLogEnabled = { false }
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-1")
        XCTAssertFalse(logged.contains { $0.hasPrefix("re-score: pacing rest ") })

        RescoreBackgroundScheduler.perRestLogEnabled = { true }
        let before = rests().count
        await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "night-2")
        let perRest = logged.filter { $0.hasPrefix("re-score: pacing rest ") }
        XCTAssertEqual(perRest.count, rests().count - before)
        XCTAssertTrue(perRest.first?.contains(" window=") == true, perRest.first ?? "")
    }

    func testPacingLogLineFormat() {
        var s = RescoreBackgroundScheduler.PassPacingStats()
        s.rests = 2
        s.restTotal = 65.04
        s.maxGapCpu = 3.24
        s.maxWindowCpuSampled = 41.96
        s.unboundedWindows = 1
        XCTAssertEqual(RescoreBackgroundScheduler.pacingLogLine(s),
                       "re-score: pacing processCpuBudget=30.0s/60s rests=2 restTotal=65.0s maxGapCpu=3.2s "
                       + "maxWindowCpuSampled=42.0s unboundedWindows=1")
    }

    /// A window with no sample near its start is an upper bound (here all CPU since a stale anchor), so it
    /// must not raise `maxWindowCpuSampled`, though the policy still rests on it. One anchored within a poll of
    /// the window's start is measured and does raise it.
    func testOnlyAMeasuredWindowRaisesMaxWindowCpuSampled() throws {
        var clock = [0.0, 200.0]
        RescoreBackgroundScheduler.uptimeProbe = { clock.removeFirst() }
        stubProbe([0, 100])
        RescoreBackgroundScheduler.recordCPUSample()
        RescoreBackgroundScheduler.recordCPUSample()
        XCTAssertEqual(RescoreBackgroundScheduler.passPacing.maxWindowCpuSampled, 0)
        XCTAssertEqual(RescoreBackgroundScheduler.passPacing.unboundedWindows, 2,
                       "both reads are bounds: CPU since launch, then CPU since a stale anchor")
        let samples = RescoreBackgroundScheduler.cpuSamples
        let last = try XCTUnwrap(samples.last)
        let rest = try XCTUnwrap(CPUPacingPolicy.restSeconds(Array(samples.dropLast()), now: last, headroom: 0))
        XCTAssertGreaterThan(rest, 0, "the upper bound still paces")

        clock = [0, 30, 62]
        stubProbe([0, 10, 40])
        for _ in 0..<3 { RescoreBackgroundScheduler.recordCPUSample() }
        XCTAssertEqual(RescoreBackgroundScheduler.passPacing.maxWindowCpuSampled, 40, accuracy: 0.001)
    }

    /// An expired processing task cancels the pass, and a cancelled `Task.sleep` returns at once. The rest is
    /// counted as measured, not as requested, and no further rest is spent.
    func testACancelledTaskRecordsOneRestAtItsMeasuredLength() async {
        stubOffload({ false })
        stubProbe([50])
        let rests = recordRests()
        RescoreBackgroundScheduler.isBackgroundedOverride = true
        let task = Task { @MainActor in
            withUnsafeCurrentTask { $0?.cancel() }
            var mark = DispatchTime.now().uptimeNanoseconds
            await RescoreBackgroundScheduler.paceIfBackgrounded(since: &mark, label: "pass-start")
        }
        await task.value
        XCTAssertLessThanOrEqual(rests().count, 1)
        XCTAssertLessThanOrEqual(RescoreBackgroundScheduler.passPacing.rests, 1)
        XCTAssertLessThan(RescoreBackgroundScheduler.passPacing.restTotal, 1,
                          "a rest that returned at once must not count as the \(rests().first ?? 0) s it asked for")
    }

    // MARK: Pacing call sites (source guards)

    private func source(_ path: String) throws -> String {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        return try String(contentsOf: root.appendingPathComponent(path), encoding: .utf8)
    }

    /// The refresh after a drain is a CPU spike the next pace point must see.
    func testRefreshAfterTheDrainRecordsACPUSample() throws {
        let src = try source("Strand/App/AppModel.swift")
        let fn = try XCTUnwrap(src.range(of: "private func refreshAfterCompletedBackfill()"))
        let body = String(src[fn.upperBound...].prefix(1500))
        let refresh = try XCTUnwrap(body.range(of: "await repo.refresh(days: 120)"))
        XCTAssertTrue(body[refresh.upperBound...].contains("RescoreBackgroundScheduler.recordCPUSample()"))
    }

    /// The steps calibration walks 60 days with no other pace point, so it needs one per day.
    func testStepsCalibrationLoopHasAPacePoint() throws {
        let src = try source("Strand/Data/IntelligenceEngine.swift")
        let loop = try XCTUnwrap(src.range(of: "for off in 0..<stepsCalDays {"))
        let body = String(src[loop.upperBound...].prefix(400))
        XCTAssertTrue(body.contains("paceIfBackgrounded(since: &stepsPaceMark, label: \"steps-"), body)
    }

    /// A pass that starts right after a drain must be paced before night 0, not only from night 1.
    func testPassStartPacePointFollowsBeginPassPacing() throws {
        let src = try source("Strand/Data/IntelligenceEngine.swift")
        let begin = try XCTUnwrap(src.range(of: "RescoreBackgroundScheduler.beginPassPacing()"))
        let start = try XCTUnwrap(src.range(of: "label: \"pass-start\")"))
        XCTAssertLessThan(begin.lowerBound, start.lowerBound)
        XCTAssertLessThan(src.distance(from: begin.upperBound, to: start.lowerBound), 400)
    }
}
