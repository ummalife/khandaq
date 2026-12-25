// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): back on the screen after more than 30 s, toxcore's word
 that our node and a contact are online is as old as the time away. Our node reads connecting until a packet of any
 contact counts, until the relays' check of the return is over (15 s) or until toxcore says it went offline. A contact
 toxcore listed online at the return reads connecting until a packet of theirs counts or toxcore drops their link,
 32 s at most. What OCTTox tells is of a watch of its own, by number. The clock is the test's, in seconds.
 */
final class ReturnCheckTests: XCTestCase {
    private var now: TimeInterval = 1_000
    private var watch: UInt = 0
    private lazy var check = ReturnCheck(clock: { [unowned self] in self.now })

    /// Back on the screen now, toxcore listing contacts 1 and 2 online; OCTTox watches the contacts from now on.
    private func returnNow(selfOnline: Bool = true, connected: Set<Int32> = [1, 2]) {
        watch += 1
        check.returned(selfOnline: selfOnline, connected: connected, watch: watch)
    }

    /// OCTTox told that a packet of the contact counted.
    @discardableResult
    private func heard(_ friendNumber: Int32) -> Bool {
        return check.friend(friendNumber, dropped: false, watch: watch)
    }

    /// OCTTox told that toxcore dropped the contact's link.
    @discardableResult
    private func dropped(_ friendNumber: Int32) -> Bool {
        return check.friend(friendNumber, dropped: true, watch: watch)
    }

    func testWithNoReturnNothingReadsConnecting() {
        XCTAssertFalse(check.selfChecking)
        XCTAssertFalse(check.friendChecking(1))
    }

    func testOurNodeOnlineAtTheReturnReadsConnectingUntilAContactIsHeardFrom() {
        returnNow()
        XCTAssertTrue(check.selfChecking, "our node read online as it came back")
        now += 5
        XCTAssertTrue(check.selfChecking)
        // A contact toxcore did not list online at the return counts too.
        XCTAssertTrue(heard(3), "the packet changed nothing that reads connecting")
        XCTAssertFalse(check.selfChecking, "our node read connecting after a contact was heard from")
    }

    func testOurNodeReadsAsToxcoreSaysOnceTheRelaysCheckIsOver() {
        returnNow()
        now += 14.9
        XCTAssertTrue(check.selfChecking)
        now += 0.1
        XCTAssertFalse(check.selfChecking, "our node read connecting after the relays' check of the return")
        XCTAssertEqual(ReturnCheck.relaysCheckTime, 15)
    }

    func testOurNodeReadsAsToxcoreSaysOnceItWentOffline() {
        returnNow()
        now += 3
        XCTAssertTrue(check.selfWentOffline(), "going offline changed nothing that reads connecting")
        XCTAssertFalse(check.selfChecking, "our node read connecting after toxcore said it went offline")
        XCTAssertFalse(check.selfWentOffline())

        returnNow(selfOnline: false)
        XCTAssertFalse(check.selfChecking, "our node offline at the return read connecting")
    }

    func testADroppedLinkDoesNotEndTheCheckOfOurNode() {
        returnNow()
        now += 2
        XCTAssertTrue(dropped(1))
        XCTAssertTrue(check.selfChecking, "a dropped link told of our node")
    }

    func testAContactListedOnlineAtTheReturnReadsConnectingUntilAPacketOfTheirsCounts() {
        returnNow()
        XCTAssertTrue(check.friendChecking(1), "a contact read online as we came back")
        now += 10
        XCTAssertTrue(check.friendChecking(2))
        XCTAssertTrue(heard(1))
        XCTAssertFalse(check.friendChecking(1), "a contact heard from still read connecting")
        XCTAssertTrue(check.friendChecking(2), "a packet of one contact told of another")
    }

    func testAContactWhoseLinkToxcoreDroppedReadsAsToxcoreSays() {
        returnNow()
        now += 4
        XCTAssertTrue(dropped(2))
        XCTAssertFalse(check.friendChecking(2), "a link toxcore brought up after its drop read connecting")
    }

    func testAContactReadsConnectingForToxcoresTimeForAQuietLinkAtMost() {
        returnNow()
        now += 31.9
        XCTAssertTrue(check.friendChecking(2))
        now += 0.1
        XCTAssertFalse(check.friendChecking(2), "a contact read connecting after toxcore's time for a quiet link")
        XCTAssertEqual(ReturnCheck.longestFriendWait, 32)
    }

    func testAContactNotListedOnlineAtTheReturnReadsAsToxcoreSays() {
        returnNow()
        now += 1
        XCTAssertFalse(check.friendChecking(3), "a link that came up after the return read connecting")
    }

    func testANewReturnStartsOver() {
        returnNow()
        now += 1
        heard(1)
        now += 100
        returnNow(connected: [1])
        now += 1
        XCTAssertTrue(check.selfChecking, "a contact heard from before the new return counted")
        XCTAssertTrue(check.friendChecking(1), "a packet before the new return counted")
        XCTAssertFalse(check.friendChecking(2), "a contact of the return before read connecting")
    }

    func testWhatAnEarlierWatchTellsChangesNothing() {
        returnNow()
        let earlier = watch
        now += 100
        returnNow()
        XCTAssertFalse(check.friend(1, dropped: false, watch: earlier),
                       "a packet told of the watch before changed something")
        XCTAssertFalse(check.friend(2, dropped: true, watch: earlier),
                       "a drop told of the watch before changed something")
        XCTAssertTrue(check.selfChecking, "a packet before the return counted for our node")
        XCTAssertTrue(check.friendChecking(1), "a packet before the return counted for the contact")
        XCTAssertTrue(check.friendChecking(2), "a drop before the return counted")
    }

    func testWhatChangedIsTold() {
        returnNow()
        now += 1
        XCTAssertFalse(dropped(3), "the drop of a contact nobody checked changed something")
        XCTAssertTrue(dropped(2), "the drop of a contact checked changed nothing")
        XCTAssertTrue(heard(3), "the first packet of a contact left our node connecting")
        XCTAssertFalse(heard(3), "a second packet changed something")
        now += 40
        XCTAssertFalse(heard(1), "a packet after the check was over changed something")
    }

    func testForgetEndsTheCheck() {
        returnNow()
        check.forget()
        XCTAssertFalse(check.selfChecking)
        XCTAssertFalse(check.friendChecking(1))
        XCTAssertFalse(heard(1), "a packet of the watch forgotten changed something")
    }
}
