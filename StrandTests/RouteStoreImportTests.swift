import XCTest
@testable import Strand

/// #1205: imported Apple Health routes never clobber or evict an existing route (in-app recordings win).
final class RouteStoreImportTests: XCTestCase {
    private func defaults() -> UserDefaults {
        let name = "RouteStoreImportTests-\(UUID().uuidString)"
        addTeardownBlock { UserDefaults().removePersistentDomain(forName: name) }
        return UserDefaults(suiteName: name)!
    }

    /// Synthetic route near Null Island; no real coordinates.
    private func route(_ tag: Double) -> WorkoutRoute {
        let pts = [RouteMath.LatLng(0.001 * tag, 0.001), RouteMath.LatLng(0.001 * tag, 0.002)]
        return WorkoutRoute(polyline: RouteMath.encode(pts), distanceM: RouteMath.totalMeters(pts))
    }

    func testImportNeverOverwritesAnExistingRouteAndReimportIsANoOp() {
        let d = defaults()
        RouteStore.store(route(1), startTs: 978_343_200, sport: "Running", into: d)   // recorded in-app
        let first = RouteStore.storeImported([(route(2), 978_343_200, "Running"), (route(3), 978_350_400, "Walking")], into: d)
        XCTAssertEqual(first.stored, 1); XCTAssertEqual(first.existing, 1)
        XCTAssertEqual(RouteStore.load(startTs: 978_343_200, sport: "Running", from: d), route(1), "in-app route kept")
        let again = RouteStore.storeImported([(route(3), 978_350_400, "Walking")], into: d)
        XCTAssertEqual(again.stored, 0); XCTAssertEqual(again.existing, 1)
    }

    func testAtTheCapTheImportLosesAndNothingIsEvicted() {
        let d = defaults()
        RouteStore.storeAll((0..<RouteStore.maxRoutes).map { (route(1), 1_000 + $0, "Running") }, into: d)
        let before = RouteStore.loadMap(from: d)
        let r = RouteStore.storeImported([(route(2), 999_999, "Walking")], into: d)
        XCTAssertEqual(r.stored, 0); XCTAssertEqual(r.overCap, 1)
        XCTAssertEqual(RouteStore.loadMap(from: d), before, "no recorded route evicted to make room")
    }
}
