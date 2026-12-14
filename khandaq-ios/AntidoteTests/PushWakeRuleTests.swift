// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 10, power P1): when a push wake ends. It waits for the sender the push names to be online and for a new
 message or file offer from it, then for 3 s with nothing coming in and nothing of ours waiting to go. A call or a file
 transfer holds it; nothing holds it past 25 s, where a sender that never comes ends it, as before. It reconnects only
 when our node is offline or slept more than 2 minutes.
 */
final class PushWakeRuleTests: XCTestCase {
    private func decide(at elapsed: TimeInterval,
                        sender: PushWakeRule.Sender = .heard,
                        quietFor: TimeInterval = 10,
                        call: Bool = false,
                        file: Bool = false,
                        outgoing: Bool = false) -> PushWakeRule.Decision {
        return PushWakeRule.decide(elapsed: elapsed, sender: sender, sinceActivity: quietFor,
                                   callActive: call, fileTransferActive: file, outgoingPending: outgoing)
    }

    func testTheSendersMessageAndThreeQuietSecondsEndTheWake() {
        XCTAssertEqual(decide(at: 4, quietFor: 3), .finish(timedOut: false))
        XCTAssertEqual(decide(at: 4, quietFor: 2.9), .keepAwake(.incoming), "something came in less than 3 s ago")
    }

    func testASenderThatNeverComesHoldsTheWake25sAsBefore() {
        for sender in [PushWakeRule.Sender.unknown, .away, .online] {
            XCTAssertEqual(decide(at: 0, sender: sender), .keepAwake(.sender), sender.rawValue)
            XCTAssertEqual(decide(at: 24.9, sender: sender), .keepAwake(.sender), sender.rawValue)
            XCTAssertEqual(decide(at: 25, sender: sender), .finish(timedOut: true), sender.rawValue)
        }
        XCTAssertEqual(PushWakeRule.cap, 25)
    }

    func testAFileTransferEitherWayHoldsTheWakeUntilTheCap() {
        XCTAssertEqual(decide(at: 6, file: true), .keepAwake(.file))
        XCTAssertEqual(decide(at: 24.9, file: true), .keepAwake(.file))
        XCTAssertEqual(decide(at: 25, file: true), .finish(timedOut: true))
    }

    func testACallHoldsTheWakeAsBefore() {
        XCTAssertEqual(decide(at: 6, call: true), .keepAwake(.call))
        XCTAssertEqual(decide(at: 6, sender: .away, call: true), .keepAwake(.sender))
        XCTAssertEqual(decide(at: 25, call: true), .finish(timedOut: true))
    }

    func testSomethingOfOursWaitingToGoHoldsTheWake() {
        XCTAssertEqual(decide(at: 6, outgoing: true), .keepAwake(.outgoing))
        XCTAssertEqual(decide(at: 25, outgoing: true), .finish(timedOut: true))
    }

    /// The database is read only when it can still matter: not while the sender is awaited or it is not yet quiet.
    func testTheDatabaseIsReadOnlyWhenItCanMatter() {
        var reads = 0
        func read() -> Bool {
            reads += 1
            return false
        }
        _ = PushWakeRule.decide(elapsed: 1, sender: .away, sinceActivity: 10,
                                callActive: read(), fileTransferActive: read(), outgoingPending: read())
        _ = PushWakeRule.decide(elapsed: 1, sender: .heard, sinceActivity: 1,
                                callActive: read(), fileTransferActive: read(), outgoingPending: read())
        _ = PushWakeRule.decide(elapsed: 25, sender: .heard, sinceActivity: 10,
                                callActive: read(), fileTransferActive: read(), outgoingPending: read())
        XCTAssertEqual(reads, 0)
        XCTAssertEqual(PushWakeRule.decide(elapsed: 5, sender: .heard, sinceActivity: 10,
                                           callActive: read(), fileTransferActive: read(), outgoingPending: read()),
                       .finish(timedOut: false))
        XCTAssertEqual(reads, 3)
    }

    func testThePushNamesTheGroupOfItsPreviewElseTheContactThatSentIt() {
        let contact = String(repeating: "ab", count: 32)
        let group = String(repeating: "cd", count: 32)
        let preview = PushPreview(kind: .text, body: "hi", reactedKind: nil, emoji: nil, senderName: nil,
                                  groupName: "G", groupId: group, groupPeerKey: nil, sentAt: 0, eventKey: nil)
        XCTAssertEqual(PushWakeRule.target(of: ["sender_pubkey": contact], preview: preview),
                       .group(chatIdHex: group.uppercased()))
        XCTAssertEqual(PushWakeRule.target(of: ["sender_pubkey": contact], preview: nil),
                       .friend(publicKey: contact.uppercased()))
        XCTAssertEqual(PushWakeRule.target(of: ["sender_pubkey": contact + "0123456789AB"], preview: nil),
                       .friend(publicKey: contact.uppercased()), "a Tox ID names its public key")
        XCTAssertEqual(PushWakeRule.target(of: ["khq_gid": group, "sender_pubkey": contact], preview: nil),
                       .group(chatIdHex: group.uppercased()))
        XCTAssertNil(PushWakeRule.target(of: ["wake": "1"], preview: nil), "a push to our own device names nobody")
        XCTAssertNil(PushWakeRule.target(of: ["sender_pubkey": "ABCD"], preview: nil))
    }

    func testTheSleepIsThePauseTheWakeThawedFromOrTheOneStillGoing() {
        func times(sinceLast: TimeInterval, lastPause: TimeInterval, sinceLastPause: TimeInterval) -> OCTToxIterateTimes {
            return OCTToxIterateTimes(sinceLast: sinceLast, lastPause: lastPause, lastPauseOnToxcoreClock: 0,
                                      sinceLastPause: sinceLastPause)
        }
        XCTAssertEqual(PushWakeRule.sleep(before: times(sinceLast: 0.04, lastPause: 600, sinceLastPause: 0.2)), 600)
        XCTAssertEqual(PushWakeRule.sleep(before: times(sinceLast: 0.04, lastPause: 600, sinceLastPause: 90)), 0.04,
                       "a pause that ended long ago is not this wake's")
        XCTAssertEqual(PushWakeRule.sleep(before: times(sinceLast: 300, lastPause: 0, sinceLastPause: 0)), 300,
                       "not thawed yet")
        XCTAssertEqual(PushWakeRule.sleep(before: times(sinceLast: -1, lastPause: 0, sinceLastPause: 0)), .infinity)
    }

    func testAWakeReconnectsOnlyOfflineOrAfterASleepOfMoreThanTwoMinutes() {
        XCTAssertTrue(PushWakeRule.reconnects(status: .none, slept: 0))
        XCTAssertFalse(PushWakeRule.reconnects(status: .TCP, slept: 120))
        XCTAssertTrue(PushWakeRule.reconnects(status: .TCP, slept: 121))
        XCTAssertFalse(PushWakeRule.reconnects(status: .UDP, slept: 30))
    }

    func testAnOnlineWakeAfterAShortSleepLeavesTheConnectionsAsTheyAre() {
        let coordinator = ReconnectBackoffCoordinator(clock: { 0 })
        let restricted = RestrictedNetworkMode(clock: { 0 })

        let short = OCTSubmanagerBootstrapMock()
        short.wakeIterate = OCTToxIterateTimes(sinceLast: 0.04, lastPause: 40, lastPauseOnToxcoreClock: 40,
                                               sinceLastPause: 0.3)
        AppDelegate.reconnectForWake(short, status: .TCP, restricted: restricted, coordinator: coordinator)
        XCTAssertEqual(short.rebootstrapCount, 0)
        XCTAssertEqual(short.forgetCount, 0)

        let long = OCTSubmanagerBootstrapMock()
        long.wakeIterate = OCTToxIterateTimes(sinceLast: 0.04, lastPause: 3_725, lastPauseOnToxcoreClock: 4.5,
                                              sinceLastPause: 0.3)
        AppDelegate.reconnectForWake(long, status: .TCP, restricted: restricted, coordinator: coordinator)
        XCTAssertEqual(long.rebootstrapCount, 1)
        XCTAssertEqual(long.forgetCount, 0, "online, the rests stand")

        let offline = OCTSubmanagerBootstrapMock()
        offline.wakeIterate = short.wakeIterate
        AppDelegate.reconnectForWake(offline, status: .none, restricted: restricted, coordinator: coordinator)
        XCTAssertEqual(offline.rebootstrapCount, 1, "offline, the wake starts over however short the sleep")
    }
}
