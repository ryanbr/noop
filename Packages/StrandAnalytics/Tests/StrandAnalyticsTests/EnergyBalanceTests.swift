import XCTest
@testable import StrandAnalytics

final class EnergyBalanceTests: XCTestCase {
    func testNetIsIntakeMinusBurned() {
        let d = EnergyBalance.days(burned: [("2026-12-01", 2500)], intake: [("2026-12-01", 2000)],
                                   fallbackIntake: [], from: "2026-12-01", to: "2026-12-01")
        XCTAssertEqual(d, [EnergyDay(day: "2026-12-01", burned: 2500, intake: 2000)])
        XCTAssertEqual(d[0].net, -500)
    }

    func testMissingIntakeHasNoNet() {
        let d = EnergyBalance.days(burned: [("2026-12-01", 2500)], intake: [], fallbackIntake: [],
                                   from: "2026-12-01", to: "2026-12-01")
        XCTAssertNil(d[0].net)
        XCTAssertEqual(d[0].burned, 2500)
    }

    func testPrimaryIntakeWinsOverFallback() {
        let d = EnergyBalance.days(burned: [], intake: [("2026-12-01", 1800)],
                                   fallbackIntake: [("2026-12-01", 2200), ("2026-12-02", 1500)],
                                   from: "2026-12-01", to: "2026-12-02")
        XCTAssertEqual(d.map(\.intake), [1800, 1500])
    }

    func testFillsEveryDayInRange() {
        let d = EnergyBalance.days(burned: [("2026-12-02", 2400)], intake: [], fallbackIntake: [],
                                   from: "2026-12-01", to: "2026-12-03")
        XCTAssertEqual(d.map(\.day), ["2026-12-01", "2026-12-02", "2026-12-03"])
        XCTAssertNil(d[0].burned)
        XCTAssertNil(d[2].burned)
    }

    func testFillsAcrossMonthEnd() {
        let d = EnergyBalance.days(burned: [], intake: [], fallbackIntake: [], from: "2026-11-29", to: "2026-12-02")
        XCTAssertEqual(d.map(\.day), ["2026-11-29", "2026-11-30", "2026-12-01", "2026-12-02"])
    }

    func testSummarySkipsTodayAndIncomplete() {
        let days = [
            EnergyDay(day: "2026-12-01", burned: 2500, intake: 2000),   // -500
            EnergyDay(day: "2026-12-02", burned: 2000, intake: 2300),   // +300
            EnergyDay(day: "2026-12-03", burned: 2000, intake: nil),    // incomplete
            EnergyDay(day: "2026-12-04", burned: 1500, intake: 500),    // today, -1000
        ]
        XCTAssertEqual(EnergyBalance.summary(days, excluding: "2026-12-04"),
                       EnergySummary(netKcal: -200, countedDays: 2))
        XCTAssertEqual(EnergyBalance.summary([days[2]], excluding: "2026-12-04").countedDays, 0)
    }

    func testSevenThousandSevenHundredKcalIsOneKilo() {
        XCTAssertEqual(EnergySummary(netKcal: -7_700, countedDays: 7).kg, -1, accuracy: 1e-9)
        XCTAssertEqual(EnergySummary(netKcal: 3_850, countedDays: 7).kg, 0.5, accuracy: 1e-9)
    }
}
