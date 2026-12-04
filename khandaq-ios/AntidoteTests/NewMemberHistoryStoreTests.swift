// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #137): what a device keeps for the history of new members (docs/DESIGN-history-new-members.md), as
/// Android's NewMemberHistoryStoreTest checks it: the setting held and the founder's own choice (section 1), the join
/// and its attempt (rules 8, 20 and 21), the serves of rule 22 and the previews of rule 31. Over rows of a table of the
/// test's own, as the profile's key-value table holds them.
final class NewMemberHistoryStoreTests: XCTestCase {
    private let group = String(repeating: "5a", count: 32)
    private let asker = String(repeating: "10", count: 32)
    private let now: TimeInterval = 1_764_806_400
    private let hour: TimeInterval = 3_600

    private var rows: [String: String] = [:]
    private var store: OCTNewMemberHistoryStore!

    override func setUp() {
        super.setUp()
        rows = [:]
        store = OCTNewMemberHistoryStore(get: { [unowned self] key in self.rows[key] },
                                         set: { [unowned self] key, value in
                                             self.rows[key] = value
                                             return true
                                         },
                                         remove: { [unowned self] key in self.rows[key] = nil },
                                         prefix: { [unowned self] prefix in self.rows.filter { $0.key.hasPrefix(prefix) } })
    }

    func testAGroupNeverHeardOfHoldsNoValueAndCommunityHoldsVisible() {
        XCTAssertEqual(store.held(chatId: group), .unknown)
        XCTAssertEqual(store.held(chatId: kOCTNewMemberHistoryCommunityChatIdHex), .visible)
        XCTAssertEqual(store.held(chatId: kOCTNewMemberHistoryCommunityChatIdHex.lowercased()), .visible)
        store.hold(.hidden, chatId: kOCTNewMemberHistoryCommunityChatIdHex)
        XCTAssertEqual(store.held(chatId: kOCTNewMemberHistoryCommunityChatIdHex), .visible)
    }

    func testTheValueHeardIsKeptInAnyCaseOfTheIdAndABadValueIsNot() {
        store.hold(.visible, chatId: group.uppercased())
        XCTAssertEqual(store.held(chatId: group), .visible)
        store.hold(.unknown, chatId: group)
        XCTAssertEqual(store.held(chatId: group), .visible)
        store.hold(.hidden, chatId: group)
        XCTAssertEqual(store.held(chatId: group), .hidden)
        // A value heard is no choice of this device's own (rule 6).
        XCTAssertEqual(store.own(chatId: group), .unknown)
    }

    func testTheFoundersChoiceIsItsOwnAndHeldToo() {
        XCTAssertEqual(store.own(chatId: group), .unknown)
        store.choose(visible: true, chatId: group)
        XCTAssertEqual(store.own(chatId: group), .visible)
        XCTAssertEqual(store.held(chatId: group), .visible)
        store.choose(visible: false, chatId: group)
        XCTAssertEqual(store.own(chatId: group), .hidden)
        XCTAssertEqual(store.held(chatId: group), .hidden)
    }

    func testANewMemberWaitsWithAnAttemptAndAGroupMadeHereDoesNot() {
        store.joined(chatId: group, at: now, newMember: true)
        XCTAssertEqual(store.joinedAt(chatId: group), UInt64(now))
        XCTAssertEqual(store.attemptSince(chatId: group), now, accuracy: 0.001)
        XCTAssertEqual(store.attempts(), [group.uppercased()])
        store.attemptOver(chatId: group)
        XCTAssertEqual(store.attemptSince(chatId: group), 0)
        XCTAssertEqual(store.attempts(), [])
        XCTAssertEqual(store.joinedAt(chatId: group), UInt64(now), "the record of the join stays for coverFrom (rule 21)")

        store.joined(chatId: group, at: now + hour, newMember: false)
        XCTAssertEqual(store.attemptSince(chatId: group), 0)
        XCTAssertEqual(store.joinedAt(chatId: group), UInt64(now + hour))
    }

    func testLeavingForgetsTheSettingTheJoinTheServesOfTheGroupAndItsPreviews() {
        let other = String(repeating: "77", count: 32)
        store.joined(chatId: group, at: now, newMember: true)
        store.choose(visible: true, chatId: group)
        store.recordServe(member: asker, chatId: group, at: now)
        store.markPreview(true, chatId: group, msgId: "AB")
        store.markPreview(true, chatId: other, msgId: "AB")
        store.forget(chatId: group.uppercased())
        XCTAssertEqual(store.held(chatId: group), .unknown)
        XCTAssertEqual(store.own(chatId: group), .unknown)
        XCTAssertEqual(store.joinedAt(chatId: group), 0)
        XCTAssertEqual(store.attemptSince(chatId: group), 0)
        XCTAssertFalse(store.served(member: asker, chatId: group, at: now))
        XCTAssertFalse(store.isPreview(chatId: group, msgId: "AB"))
        XCTAssertTrue(store.isPreview(chatId: other, msgId: "AB"), "another group keeps its previews")
        // The count of the device's serves is the device's, not the group's.
        XCTAssertEqual(store.servesInLastDay(at: now), 1)
    }

    func testTheServesAreCountedInTheLastHourAndDayAndOlderOnesDropOff() {
        store.recordServe(member: "A1", chatId: group, at: now - 23 * hour)
        store.recordServe(member: "B1", chatId: group, at: now - 2 * hour)
        store.recordServe(member: "C1", chatId: group, at: now - hour / 2)
        store.recordServe(member: asker, chatId: group, at: now - 1)
        XCTAssertEqual(store.servesInLastHour(at: now), 2)
        XCTAssertEqual(store.servesInLastDay(at: now), 4)
        XCTAssertEqual(store.servesInLastDay(at: now + 2 * hour), 3)
        XCTAssertTrue(store.served(member: asker.lowercased(), chatId: group, at: now))
        XCTAssertTrue(store.served(member: asker.uppercased(), chatId: group.uppercased(), at: now))
        XCTAssertFalse(store.served(member: asker, chatId: group, at: now + 24 * hour))
        XCTAssertFalse(store.served(member: asker, chatId: String(repeating: "99", count: 32), at: now))
    }

    func testAMemberServedOverADayAgoLeavesNoMark() {
        store.recordServe(member: "A1", chatId: group, at: now - 25 * hour)
        store.recordServe(member: asker, chatId: group, at: now)
        XCTAssertFalse(rows.keys.contains { $0.hasSuffix("_A1") }, "the mark of a serve over a day old stayed")
        XCTAssertEqual(store.servesInLastDay(at: now), 1)
    }

    func testADamagedListOfServesCountsWhatItCan() {
        rows["kqnmh_serves"] = "x,\(now - hour / 4),,12a"
        XCTAssertEqual(store.servesInLastHour(at: now), 1)
        store.recordServe(member: asker, chatId: group, at: now)
        XCTAssertEqual(store.servesInLastHour(at: now), 2)
    }

    func testAPreviewIsMarkedByGroupAndIdInAnyCase() {
        XCTAssertFalse(store.isPreview(chatId: group, msgId: "abcd"))
        store.markPreview(true, chatId: group.uppercased(), msgId: "abcd")
        XCTAssertTrue(store.isPreview(chatId: group, msgId: "ABCD"))
        XCTAssertFalse(store.isPreview(chatId: group, msgId: nil))
        store.markPreview(false, chatId: group, msgId: "ABCD")
        XCTAssertFalse(store.isPreview(chatId: group, msgId: "abcd"))
    }

    func testEveryRowIsTheStoresOwn() {
        store.joined(chatId: group, at: now, newMember: true)
        store.choose(visible: true, chatId: group)
        store.recordServe(member: asker, chatId: group, at: now)
        store.markPreview(true, chatId: group, msgId: "AB")
        XCTAssertFalse(rows.isEmpty)
        for key in rows.keys {
            XCTAssertTrue(key.hasPrefix(OCTNewMemberHistoryStore.rowPrefix()), key)
        }
    }
}
