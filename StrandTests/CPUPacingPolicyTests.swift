import XCTest
@testable import Strand

/// The pure CPU pacing policy behind the background re-score (R4.1 to R4.5).
///
/// iOS kills a background process that uses more than 48 CPU-s in a 60 s window. The policy reads that
/// window from process-CPU samples, so the cases below pin the arithmetic (budget 30, hysteresis 10) and the
/// simulations pin the outcome that matters: a drain followed by a re-score stays under the ledger, in a
/// process that sampled through the drain and in a fresh one that did not.
final class CPUPacingPolicyTests: XCTestCase {

    private func s(_ uptime: Double, _ cpu: Double) -> CPUSample { CPUSample(uptime: uptime, cpu: cpu) }

    private func rest(_ samples: [CPUSample], _ now: CPUSample, headroom: Double = 0) -> Double? {
        CPUPacingPolicy.restSeconds(samples, now: now, headroom: headroom)
    }

    // MARK: - Arithmetic

    func testNoSamplesSmallTotalRestsZero() {
        XCTAssertEqual(rest([], s(100, 10)), 0)
    }

    func testInsideBudgetRestsZero() {
        let samples = [s(0, 0), s(30, 10), s(60, 25)]
        XCTAssertEqual(CPUPacingPolicy.windowCPU(samples, now: s(60, 25)), 25)
        XCTAssertEqual(rest(samples, s(60, 25)), 0)
    }

    func testOverBudgetRestsUntilTarget() {
        let samples = [s(0, 0), s(10, 10), s(20, 20), s(30, 30), s(40, 40)]
        XCTAssertEqual(CPUPacingPolicy.windowCPU(samples, now: s(40, 40)), 40)
        XCTAssertEqual(rest(samples, s(40, 40)), 40)
    }

    func testHeadroomRaisesTheMargin() {
        let samples = [s(0, 0), s(10, 10), s(20, 20), s(30, 30), s(40, 40)]
        XCTAssertEqual(rest(samples, s(40, 40), headroom: 5), 50)
    }

    func testShortRestIsRaisedToTheMinimum() {
        XCTAssertEqual(rest([s(0, 0), s(3, 20)], s(62, 36)), 5)
    }

    func testUnsampledCPUCountsAsInsideTheWindow() {
        XCTAssertEqual(CPUPacingPolicy.windowCPU([], now: s(500, 200)), 60)
        XCTAssertEqual(rest([], s(500, 200)), 60)
    }

    /// A Bluetooth relaunch: the drain deferred every pass and left no samples, so the first two samples
    /// are drain end and refresh. The drain's CPU is still in the kernel window and must be counted.
    func testFreshProcessCountsTheDrainBeforeTheFirstSample() throws {
        let samples = [s(120, 90), s(125, 95)]
        let now = s(125.85, 96)
        XCTAssertEqual(CPUPacingPolicy.windowCPU(samples, now: now), 60)
        XCTAssertEqual(try XCTUnwrap(rest(samples, now)), 54.15, accuracy: 1e-9)
    }

    func testHeadroomIsCapped() {
        // Uncapped, headroom 100 would put the trigger below zero and rest here.
        XCTAssertEqual(rest([s(0, 0), s(30, 14)], s(60, 14), headroom: 100), 0)
        // Uncapped, the target would be 0 (rest 60); capped at 15 it is 5 (rest 55).
        let samples = [s(0, 0), s(50, 10), s(55, 15)]
        XCTAssertEqual(rest(samples, s(60, 20), headroom: 100), 55)
        XCTAssertEqual(rest(samples, s(60, 20), headroom: 100), rest(samples, s(60, 20), headroom: 15))
    }

    func testBadSamplesFallBack() {
        let cases: [([CPUSample], CPUSample)] = [
            ([s(0, 0), s(10, .nan)], s(20, 5)),
            ([s(0, 0), s(10, 5)], s(20, .nan)),
            ([s(0, 0), s(10, 5)], s(20, 4)),
            ([s(0, 0), s(10, 5)], s(5, 6)),
            ([s(10, 0), s(5, 1)], s(20, 2)),
        ]
        for (samples, now) in cases {
            XCTAssertNil(CPUPacingPolicy.windowCPU(samples, now: now), "\(samples) \(now)")
            XCTAssertNil(rest(samples, now), "\(samples) \(now)")
        }
    }

    func testPruneKeepsTheWindowAnchor() {
        let samples = [s(0, 0), s(250, 10), s(290, 20)]
        let kept = CPUPacingPolicy.pruned(samples, now: 300)
        XCTAssertEqual(kept, samples)
        XCTAssertEqual(CPUPacingPolicy.windowCPU(samples, now: s(300, 25)), 25)
        XCTAssertEqual(CPUPacingPolicy.windowCPU(kept, now: s(300, 25)), 25)

        let every10 = stride(from: 0.0, through: 300, by: 10).map { s($0, $0) }
        XCTAssertEqual(CPUPacingPolicy.pruned(every10, now: 300), every10.filter { $0.uptime >= 120 })
    }

    // MARK: - Simulations

    /// A fake clock and a ground-truth CPU trace. The pace points below model the shape the scheduler runs:
    /// record a sample, rest while the policy asks (up to `maxRestsPerPacePoint`), and track the largest CPU
    /// gap between one pace point's exit and the next one's entry as the headroom.
    private struct Sim {
        var t = 0.0
        var cpu = 0.0
        var trace: [(t: Double, cpu: Double)] = [(0, 0)]
        var samples: [CPUSample] = []
        var headroom = 0.0
        var lastExitCPU: Double?
        var rests = 0
        var firstUnitStart: Double?
        /// CPU-s per second while idle or resting (the Bluetooth connection).
        var idleRate = 0.0

        mutating func advance(_ seconds: Double, rate: Double) {
            var left = seconds
            while left > 1e-9 {
                let step = min(0.5, left)
                t += step
                cpu += step * rate
                trace.append((t, cpu))
                left -= step
            }
        }

        mutating func sample() {
            samples.append(CPUSample(uptime: t, cpu: cpu))
            samples = CPUPacingPolicy.pruned(samples, now: t)
        }

        mutating func pacePoint() {
            if let exit = lastExitCPU { headroom = max(headroom, cpu - exit) }
            var restsHere = 0
            while restsHere < CPUPacingPolicy.maxRestsPerPacePoint {
                let now = CPUSample(uptime: t, cpu: cpu)
                let r = CPUPacingPolicy.restSeconds(samples, now: now, headroom: headroom) ?? 0
                sample()
                guard r > 0 else { break }
                advance(r, rate: idleRate)
                restsHere += 1
                rests += 1
            }
            lastExitCPU = cpu
        }

        mutating func unit(cpuSeconds: Double) {
            if firstUnitStart == nil { firstUnitStart = t }
            advance(cpuSeconds, rate: 1.0 + idleRate)
        }

        func cpuAt(_ time: Double) -> Double {
            if time <= 0 { return 0 }
            guard let i = trace.firstIndex(where: { $0.t >= time }) else { return trace.last!.cpu }
            if i == 0 { return trace[0].cpu }
            let a = trace[i - 1], b = trace[i]
            return a.cpu + (b.cpu - a.cpu) * (time - a.t) / (b.t - a.t)
        }

        /// The largest ground-truth CPU in any 60 s window ending at or after the first unit's start.
        /// A piecewise-linear window peaks where its end or its start sits on a trace point.
        func maxWindowAfterFirstUnit() -> Double {
            let from = firstUnitStart ?? 0
            let ends = trace.map(\.t) + trace.map { $0.t + CPUPacingPolicy.windowSeconds }
            return ends.filter { $0 >= from && $0 <= t }
                .map { cpuAt($0) - cpuAt($0 - CPUPacingPolicy.windowSeconds) }
                .max() ?? 0
        }
    }

    /// Drain held for 120 s at 0.75 CPU-s/s with a sample on every 5 s hold poll, then Bluetooth at 0.2 and
    /// six re-score units of 10 s CPU, a pace point before each.
    func testDrainThenUnitStaysUnderTheLedger() {
        // Today's rule: the work mark is reset after the hold, so the first unit lands on the drain.
        var old = Sim()
        old.idleRate = 0.2
        for _ in 0..<24 { old.advance(5, rate: 0.75) }
        var workSince = old.t
        for _ in 0..<6 {
            let r = RescoreBackgroundPolicy.restSeconds(afterWorkSeconds: old.t - workSince, isBackground: true)
            if r > 0 { old.advance(r, rate: old.idleRate); workSince = old.t }
            old.unit(cpuSeconds: 10)
        }
        XCTAssertGreaterThan(old.maxWindowAfterFirstUnit(), 48)

        var sim = Sim()
        sim.idleRate = 0.2
        sim.sample()
        for _ in 0..<24 { sim.advance(5, rate: 0.75); sim.sample() }
        for _ in 0..<6 {
            sim.pacePoint()
            sim.unit(cpuSeconds: 10)
        }
        XCTAssertLessThanOrEqual(sim.maxWindowAfterFirstUnit(), 40)
    }

    /// The same drain in a process relaunched for Bluetooth: no samples until drain end and the refresh,
    /// then a pass-start pace point and 21 nights of 0.85 s CPU.
    func testFreshProcessPassStaysUnderTheLedger() {
        var sim = Sim()
        sim.idleRate = 0.2
        sim.advance(120, rate: 0.75)
        sim.sample()
        sim.advance(5, rate: 1.2)
        sim.sample()
        for _ in 0..<21 {
            sim.pacePoint()
            sim.unit(cpuSeconds: 0.85)
        }
        XCTAssertLessThanOrEqual(sim.maxWindowAfterFirstUnit(), 40)
    }

    /// The #2318 guard: a 21-night pass of 2.4 s nights must not crawl through rests.
    func testTwentyOneNightPassRestsRarely() {
        var sim = Sim()
        for _ in 0..<21 {
            sim.pacePoint()
            sim.unit(cpuSeconds: 2.4)
        }
        XCTAssertLessThanOrEqual(sim.rests, 8)
        XCTAssertLessThanOrEqual(sim.t, 3 * 21 * 2.4)
    }
}
