// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (owner request 17.08): where a horizontal swipe on the Air list lands.

 The three things worth pinning: the order matches what the user sees, the ends do not wrap, and
 Arabic walks the other way. The RTL case is the one that would ship broken unnoticed: the pills are
 mirrored on screen, so a swipe left has to move backwards through the list, and nobody testing in
 Russian would ever see it.
 */
class ChatListSwipeNavigationTest: XCTestCase {
    // KHANDAQ (16.12.2026, docs/DESIGN-chatlist-online-filter.md section 1): All, Online, In transit, Requests,
    // Favorites.
    func testSwipingLeftMovesForwardInLTR() {
        XCTAssertEqual(ChatListSwipeNavigation.nextFilter(from: .all, swipingLeft: true, isRightToLeft: false), .online)
        XCTAssertEqual(ChatListSwipeNavigation.nextFilter(from: .online, swipingLeft: true, isRightToLeft: false), .transit)
        XCTAssertEqual(ChatListSwipeNavigation.nextFilter(from: .transit, swipingLeft: true, isRightToLeft: false), .requests)
        XCTAssertEqual(ChatListSwipeNavigation.nextFilter(from: .requests, swipingLeft: true, isRightToLeft: false),
                       .favorites)
    }

    func testSwipingRightMovesBackInLTR() {
        XCTAssertEqual(ChatListSwipeNavigation.nextFilter(from: .favorites, swipingLeft: false, isRightToLeft: false),
                       .requests)
        XCTAssertEqual(ChatListSwipeNavigation.nextFilter(from: .transit, swipingLeft: false, isRightToLeft: false), .online)
        XCTAssertEqual(ChatListSwipeNavigation.nextFilter(from: .online, swipingLeft: false, isRightToLeft: false), .all)
    }

    func testDirectionIsMirroredInRTL() {
        // Arabic: the pills read right to left, so a swipe LEFT must go backwards.
        XCTAssertEqual(ChatListSwipeNavigation.nextFilter(from: .transit, swipingLeft: true, isRightToLeft: true), .online)
        XCTAssertEqual(ChatListSwipeNavigation.nextFilter(from: .transit, swipingLeft: false, isRightToLeft: true), .requests)
    }

    func testEndsDoNotWrapAround() {
        XCTAssertNil(ChatListSwipeNavigation.nextFilter(from: .all, swipingLeft: false, isRightToLeft: false))
        XCTAssertNil(ChatListSwipeNavigation.nextFilter(from: .favorites, swipingLeft: true, isRightToLeft: false))
        // The same edges, mirrored.
        XCTAssertNil(ChatListSwipeNavigation.nextFilter(from: .all, swipingLeft: true, isRightToLeft: true))
        XCTAssertNil(ChatListSwipeNavigation.nextFilter(from: .favorites, swipingLeft: false, isRightToLeft: true))
    }

    /// KHANDAQ (tester 8250): swiping a row to delete it or add it to Favourites switched the filter too.
    func testASwipeThatOpensARowsActionsStaysWithTheRow() {
        XCTAssertTrue(ChatListSwipeNavigation.swipeBelongsToRow(swipingLeft: true, isRightToLeft: false,
                                                                startedOnRowWithActions: true, rowActionsOpen: false))
        // Arabic: the actions come out from the left, so a swipe to the right opens them.
        XCTAssertTrue(ChatListSwipeNavigation.swipeBelongsToRow(swipingLeft: false, isRightToLeft: true,
                                                                startedOnRowWithActions: true, rowActionsOpen: false))
    }

    func testASwipeAwayFromTheActionsStillSwitchesTheFilter() {
        XCTAssertFalse(ChatListSwipeNavigation.swipeBelongsToRow(swipingLeft: false, isRightToLeft: false,
                                                                 startedOnRowWithActions: true, rowActionsOpen: false))
        XCTAssertFalse(ChatListSwipeNavigation.swipeBelongsToRow(swipingLeft: true, isRightToLeft: true,
                                                                 startedOnRowWithActions: true, rowActionsOpen: false))
    }

    func testASwipeOffTheRowsStillSwitchesTheFilter() {
        XCTAssertFalse(ChatListSwipeNavigation.swipeBelongsToRow(swipingLeft: true, isRightToLeft: false,
                                                                 startedOnRowWithActions: false, rowActionsOpen: false))
    }

    func testASwipeWhileARowShowsItsActionsOnlyClosesThem() {
        XCTAssertTrue(ChatListSwipeNavigation.swipeBelongsToRow(swipingLeft: false, isRightToLeft: false,
                                                                startedOnRowWithActions: true, rowActionsOpen: true))
        XCTAssertTrue(ChatListSwipeNavigation.swipeBelongsToRow(swipingLeft: true, isRightToLeft: false,
                                                                startedOnRowWithActions: false, rowActionsOpen: true))
    }

    /// KHANDAQ (0.2.65, tester feedback): everything has a pill of its own, first, so the swipe walks exactly
    /// the pills the user sees.
    func testOrderMatchesTheVisiblePills() {
        XCTAssertEqual(ChatListSwipeNavigation.order, [.all, .online, .transit, .requests, .favorites])
        XCTAssertEqual(ChatListSwipeNavigation.order, AirFilter.pills)
        XCTAssertEqual(AirFilter.pills.first, .all)
    }
}
