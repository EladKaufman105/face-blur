import XCTest
@testable import ONIT

/// What the faces menu shows for its people (Android `FacesList`).
final class FacesMenuTests: XCTestCase {
    func testMergingNeedsTwoBlurs() {
        XCTAssertFalse(FacesMenu.canMerge(blurs: 1))
        XCTAssertTrue(FacesMenu.canMerge(blurs: 2))
        XCTAssertTrue(FacesMenu.merging(blurs: 2, editing: true))
        XCTAssertFalse(FacesMenu.merging(blurs: 2, editing: false))
        // With one blur left the mode is over: a tap on a tile turns its blur off or on again.
        XCTAssertFalse(FacesMenu.merging(blurs: 1, editing: true))
    }

    func testRowsOfTheCard() {
        XCTAssertEqual(FacesMenu.rows(blurs: 3, comparing: false), [.group, .merge, .rerun])
        XCTAssertEqual(FacesMenu.rows(blurs: 3, comparing: true), [.rerun])
        XCTAssertEqual(FacesMenu.rows(blurs: 1, comparing: false), [.rerun])
    }

    func testAtMostTwoPeopleAreChosen() {
        XCTAssertEqual(FacesMenu.picking([], tapped: 4), [4])
        XCTAssertEqual(FacesMenu.picking([4], tapped: 7), [4, 7])
        XCTAssertEqual(FacesMenu.picking([4, 7], tapped: 9), [7, 9])
        XCTAssertEqual(FacesMenu.picking([4, 7], tapped: 4), [7])
    }
}
