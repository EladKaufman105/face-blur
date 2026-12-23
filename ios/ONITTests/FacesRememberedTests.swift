import XCTest
@testable import ONIT

/// "Remember my choice" for add or replace (A/prefs/RememberedChoices.kt).
final class FacesRememberedTests: XCTestCase {
    func testNothingRememberedMeansAsk() {
        let suite = "onit.tests.remembered"
        let d = UserDefaults(suiteName: suite)!
        d.removePersistentDomain(forName: suite)
        let r = FacesRemembered(defaults: d)
        XCTAssertNil(r.rerun)
        r.remember(.replace)
        XCTAssertEqual(r.rerun, .replace)
        d.set("something newer", forKey: FacesRemembered.key)
        XCTAssertNil(r.rerun)
        r.remember(.add)
        r.clear()
        XCTAssertNil(r.rerun)
        d.removePersistentDomain(forName: suite)
    }
}
