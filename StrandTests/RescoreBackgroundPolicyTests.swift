import XCTest
@testable import Strand

/// #1538: what a backgrounded re-score is allowed to attempt, and how it paces itself.
///
/// The rules exist because getting them wrong is expensive in both directions. Too eager and the phone
/// pays for passes it is killed partway through — the livelock in the report, which on-device crash
/// reports showed to be iOS's background CPU limit (`cpu_resource_fatal`, 80% over 60 s). Too shy and a
/// night goes unscored while the app waits for a background task that may not arrive for hours. Neither
/// failure is visible from inside a single run, so they are pinned here rather than discovered on
/// someone's wrist.
final class RescoreBackgroundPolicyTests: XCTestCase {

    private func decide(background: Bool = true,
                        realUpdate: Bool = true,
                        unfinished: Bool = false,
                        running: Bool = false,
                        attemptedSecondsAgo: Double? = 60) -> RescoreBackgroundPolicy.Decision {
        RescoreBackgroundPolicy.decide(isBackground: background,
                                       isRealUpdate: realUpdate,
                                       rescoreAlreadyOwed: unfinished,
                                       passInProgress: running,
                                       secondsSinceLastAttempt: attemptedSecondsAgo)
    }

    private func isDeferred(_ d: RescoreBackgroundPolicy.Decision) -> Bool {
        if case .deferToBackgroundTask = d { return true }
        return false
    }

    // MARK: - Foreground is never deferred

    /// The user is looking at the screen and there is no suspension deadline. Deferring here would be a
    /// pure regression: it would turn a pass that works today into one that waits for iOS.
    func testAForegroundPassAlwaysRuns() {
        XCTAssertEqual(decide(background: false), .run)
        XCTAssertEqual(decide(background: false, unfinished: true), .run)
        XCTAssertEqual(decide(background: false, realUpdate: false), .run)
    }

    // MARK: - A real update runs, paced

    /// An offload in the background runs now once the spacing since the last pass has passed. It paces
    /// itself under the CPU limit and resumes across wakes, so how long it takes is no longer a reason to
    /// hand it to a processing task that iOS may not grant until the afternoon — which is when last
    /// night's scores used to appear.
    func testABackgroundOffloadRuns() {
        XCTAssertEqual(decide(attemptedSecondsAgo: RescoreBackgroundPolicy.backgroundSpacingSeconds), .run)
        // No recorded attempt (a first pass, or an install from before the attempt time existed).
        XCTAssertEqual(decide(attemptedSecondsAgo: nil), .run)
    }

    // MARK: - Spacing

    /// A strap offloads about every ten minutes, and a pass after each one re-scored the whole window in
    /// the background all day and night. Within the spacing the offload defers, and says why.
    func testABackgroundOffloadWithinTheSpacingDefers() {
        let spacing = RescoreBackgroundPolicy.backgroundSpacingSeconds
        guard case .deferToBackgroundTask(let reason) = decide(attemptedSecondsAgo: 9 * 60) else {
            return XCTFail("expected an offload 9 min after the last pass to defer")
        }
        XCTAssertEqual(reason, "the last pass started 9 min ago; a backgrounded offload re-scores at most every 30 min")
        XCTAssertTrue(isDeferred(decide(attemptedSecondsAgo: 0)))
        XCTAssertTrue(isDeferred(decide(attemptedSecondsAgo: spacing - 1)))
        XCTAssertEqual(decide(attemptedSecondsAgo: spacing), .run)
    }

    /// The spacing is for the background only: an open app re-scores every offload, as before.
    func testSpacingNeverHoldsBackAForegroundPass() {
        XCTAssertEqual(decide(background: false, attemptedSecondsAgo: 0), .run)
    }

    /// A trigger while a pass runs here still reaches the engine, which queues one follow-up. Deferring it
    /// would record a debt the running pass could not settle (#1681); the spacing leaves that path alone.
    func testSpacingLeavesATriggerDuringARunningPassAlone() {
        XCTAssertEqual(decide(running: true, attemptedSecondsAgo: 0), .run)
    }

    /// A clock set back makes the last start look like the future. That is not a recent pass, and waiting
    /// on it could hold scoring back for as long as the clock moved.
    func testALastStartInTheFutureDoesNotDefer() {
        XCTAssertEqual(decide(attemptedSecondsAgo: -600), .run)
    }

    /// The shipped spacing; pinned so a change is deliberate.
    func testTheShippedSpacing() {
        XCTAssertEqual(RescoreBackgroundPolicy.backgroundSpacingSeconds, 30 * 60)
    }

    // MARK: - The livelock

    /// An earlier pass marked itself started and never finished, and nothing is running now: that pass
    /// was killed. Attempting it again on every offload is what burned the phone in #1538.
    func testAnInterruptedPriorAttemptDefersInsteadOfRetrying() {
        XCTAssertTrue(isDeferred(decide(unfinished: true)))
    }

    /// ...but only for a while. A suspended app is routinely terminated for memory, so an unfinished pass
    /// is ordinary; deferring on it forever left a night unscored for 19 hours on one phone.
    func testAnInterruptedAttemptIsRetriedOnceTheCooldownHasPassed() {
        let cooldown = RescoreBackgroundPolicy.interruptedRetryCooldownSeconds
        XCTAssertTrue(isDeferred(decide(unfinished: true, attemptedSecondsAgo: cooldown - 1)))
        XCTAssertEqual(decide(unfinished: true, attemptedSecondsAgo: cooldown), .run)
        // No recorded attempt (an install from before the attempt time existed) is not a recent one.
        XCTAssertEqual(decide(unfinished: true, attemptedSecondsAgo: nil), .run)
    }

    /// A pass running in THIS process reads as owed through its own started-mark. That is not a killed
    /// pass, and deferring on it recorded a newer debt the running pass could then never settle (#1681),
    /// so every later offload deferred too. The engine re-arms a follow-up pass for a mid-run trigger.
    func testARunningPassIsNotMistakenForAKilledOne() {
        XCTAssertEqual(decide(unfinished: true, running: true), .run)
    }

    // MARK: - The backstop

    /// The steady-state tick cannot tell live HR from a real change, and a paced pass costs minutes, so a
    /// backgrounded tick does not run. Real updates run their own.
    func testABackgroundedBackstopDoesNotRun() {
        guard case .deferToBackgroundTask(let reason) = decide(realUpdate: false) else {
            return XCTFail("expected the backstop to be skipped")
        }
        XCTAssertTrue(reason.contains("backstop"), reason)
    }

    // MARK: - Pacing

    /// Resting as long as it worked holds a backgrounded pass near 50% CPU, under the 80% iOS kills at.
    func testABackgroundedPassRestsAsLongAsItWorked() {
        XCTAssertEqual(RescoreBackgroundPolicy.restSeconds(afterWorkSeconds: 12, isBackground: true), 12)
    }

    /// Short units run back to back until a quantum of work has built up: every rest is a chance for iOS to
    /// suspend the process until the next wake, so resting after each night advanced a pass one night a wake.
    func testWorkUnderAQuantumDoesNotRest() {
        let quantum = RescoreBackgroundPolicy.backgroundWorkQuantumSeconds
        XCTAssertEqual(RescoreBackgroundPolicy.restSeconds(afterWorkSeconds: 0.05, isBackground: true), 0)
        XCTAssertEqual(RescoreBackgroundPolicy.restSeconds(afterWorkSeconds: quantum - 0.01, isBackground: true), 0)
        XCTAssertEqual(RescoreBackgroundPolicy.restSeconds(afterWorkSeconds: quantum, isBackground: true), quantum)
    }

    /// No CPU limit applies in the foreground, and the user is waiting on the result.
    func testTheForegroundNeverRests() {
        XCTAssertEqual(RescoreBackgroundPolicy.restSeconds(afterWorkSeconds: 6, isBackground: false), 0)
    }

    /// Work measured on the uptime clock can include a suspension; resting for all of it would stall a
    /// pass that has already been idle.
    func testARestIsCapped() {
        XCTAssertEqual(RescoreBackgroundPolicy.restSeconds(afterWorkSeconds: 3_600, isBackground: true),
                       RescoreBackgroundPolicy.maxBackgroundRestSeconds)
    }

    /// An unreadable measurement rests zero rather than stalling the pass on a value that means nothing.
    func testAnUnreadableMeasurementDoesNotRest() {
        XCTAssertEqual(RescoreBackgroundPolicy.restSeconds(afterWorkSeconds: 0, isBackground: true), 0)
        XCTAssertEqual(RescoreBackgroundPolicy.restSeconds(afterWorkSeconds: -1, isBackground: true), 0)
        XCTAssertEqual(RescoreBackgroundPolicy.restSeconds(afterWorkSeconds: .nan, isBackground: true), 0)
        XCTAssertEqual(RescoreBackgroundPolicy.restSeconds(afterWorkSeconds: .infinity, isBackground: true), 0)
    }

    /// The shipped constants are the ones the app uses; pin them so a change is deliberate.
    func testTheShippedPacingConstants() {
        XCTAssertEqual(RescoreBackgroundPolicy.backgroundRestPerWorkSecond, 1.0)
        XCTAssertEqual(RescoreBackgroundPolicy.maxBackgroundRestSeconds, 30)
    }

    // MARK: - An offload is draining

    /// The drain's own decode and writes already use CPU, and a cold re-score beside them is what took
    /// the process past the background limit. While backgrounded, a new pass waits for the drain to end.
    func testBackgroundOffloadDefers() {
        XCTAssertEqual(
            RescoreBackgroundPolicy.decide(isBackground: true, rescoreAlreadyOwed: false, offloadActive: true),
            .deferToBackgroundTask(reason: "an offload is in progress; the re-score stays owed until a later trigger after it ends"))
    }

    /// The user opened the app mid-drain: nothing holds, and Today refreshes without waiting.
    func testForegroundNeverHolds() {
        XCTAssertEqual(
            RescoreBackgroundPolicy.decide(isBackground: false, rescoreAlreadyOwed: false, offloadActive: true),
            .run)
    }

    /// A trigger landing while a pass runs here keeps its #1681 bypass: deferring would record a newer debt
    /// the running pass cannot settle. The running pass waits at its own pace points instead.
    func testPassInProgressKeepsBypassDuringOffload() {
        XCTAssertEqual(
            RescoreBackgroundPolicy.decide(isBackground: true, rescoreAlreadyOwed: true, passInProgress: true,
                                           offloadActive: true),
            .run)
    }

    /// With no offload running, nothing changes: the existing paced background pass still starts.
    func testNoOffloadLeavesBackgroundBehaviourAlone() {
        XCTAssertEqual(
            RescoreBackgroundPolicy.decide(isBackground: true, rescoreAlreadyOwed: false, offloadActive: false),
            .run)
    }
}
