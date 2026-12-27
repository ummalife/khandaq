// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (#48 packet copies): toxcore may hand a group custom packet over again later, after newer ones and after a
 restart. A copy changes nothing the packet changed before, as on Android (#465) and the desktop (#464):

 - 0x43 reaction: the newest of each member on a message wins by the time its packet carries, kept with the reactions
   (also after a removal, at most 12 x 128). An older one changes nothing, nor does a copy of the newest (its second and
   its state); another state in that second goes as it came (two quick taps of an older build). A time of 0 is none.
   Only a change that shows is news. Our own reactions on a message go with times that grow. KHANDAQ (MSG-46): beside
   the times each reaction keeps when it was given, as the list of who reacted shows it; its copies leave it.
 - 0x61 contact offer: an offer declined or accepted here (group, member, nonce; at most 256) asks nothing again, after a
   restart and once the contact is removed; a copy of the offer that waits leaves its card as it is; a contact hears the
   accept again and keeps the link and the ID it has. KHANDAQ (GRP-09): an offer of a member hidden here is not taken,
   as one of a blocked key, and not answered either: once they are shown again it asks; their accept of an offer we
   made is taken.
 - 0x02 history text: a text kept under its author and id, live, proved or edited, takes no second row and the edit
   stays. Rows nobody proved still stay apart (K-01).
 */
final class GroupPacketCopiesTests: XCTestCase {
    /// The time of Android's tests (GroupPacketCopiesTest).
    private let stamp: UInt32 = 1_795_867_300
    // Keys, 64 hex digits each, upper case as toxcore gives them (named so that gitleaks does not take them for secrets).
    private let aminaKey = String(repeating: "A1", count: 32)
    private let yusufKey = String(repeating: "B2", count: 32)
    private let bilalKey = String(repeating: "B1", count: 32)
    /// The key of Bilal's own Tox ID, which his offers carry. Its last byte is below 0x80, as toxcore takes no other key
    /// of a contact (public_key_valid).
    private let bilalContactKey = String(repeating: "C0", count: 31) + "40"
    private let authorKey = String(repeating: "A07A", count: 16)
    private let authorSigningKey = String(repeating: "5161", count: 16)
    private let memberKey = String(repeating: "B0B0", count: 16)
    private let aminaPeer: UInt32 = 5
    private let yusufPeer: UInt32 = 6
    private let bilalPeer: UInt32 = 2
    private let authorPeer: UInt32 = 9
    private let relayPeer: UInt32 = 7
    private let thumbsUp = "\u{1F44D}"
    private let heart = "\u{2764}\u{FE0F}"
    private let fire = "\u{1F525}"
    private let verdictStored = Notification.Name("kOCTNgcSignedHistoryVerdictStoredNotification")

    private var kept: [AnyObject] = []
    private var beds: [GroupTestBed] = []

    override func tearDown() {
        kept.removeAll()
        beds.forEach { $0.remove() }
        beds.removeAll()
        super.tearDown()
    }

    // MARK: - 0x43 reaction

    /// Amina's three packets come again, before and after a restart: none brings back what a newer one changed, and a
    /// newer one still goes. Each member has a newest of their own.
    func testAReactionNoNewerThanTheNewestChangesNothingAfterARestartToo() throws {
        let world = try copiesWorld()
        let row = try storeLiveText(messageId: 0x0BAD_F00D, peerId: Int32(aminaPeer), key: aminaKey, in: world)

        react(reaction(on: 0x0BAD_F00D, emoji: thumbsUp, at: stamp), from: aminaPeer, in: world)
        XCTAssertEqual(shown(row), [thumbsUp: [aminaKey]])
        let once = row.reactionsJSON
        react(reaction(on: 0x0BAD_F00D, emoji: thumbsUp, at: stamp), from: aminaPeer, in: world)
        XCTAssertEqual(row.reactionsJSON, once, "a copy of the newest changed the row")
        react(reaction(on: 0x0BAD_F00D, emoji: heart, at: stamp + 5), from: aminaPeer, in: world)
        react(reaction(on: 0x0BAD_F00D, emoji: nil, at: stamp + 9), from: aminaPeer, in: world)
        XCTAssertEqual(shown(row), [:])

        // The copies of all three bring nothing back.
        react(reaction(on: 0x0BAD_F00D, emoji: thumbsUp, at: stamp), from: aminaPeer, in: world)
        react(reaction(on: 0x0BAD_F00D, emoji: heart, at: stamp + 5), from: aminaPeer, in: world)
        react(reaction(on: 0x0BAD_F00D, emoji: nil, at: stamp + 9), from: aminaPeer, in: world)
        XCTAssertEqual(shown(row), [:], "an older reaction came back")
        XCTAssertEqual(times(of: row)[aminaKey], stamp + 9, "what she took back is not kept by its time")

        // Each member has their own newest: Amina's is no bar to Yusuf's.
        react(reaction(on: 0x0BAD_F00D, emoji: thumbsUp, at: stamp + 1), from: yusufPeer, in: world)
        XCTAssertEqual(shown(row), [thumbsUp: [yusufKey]])

        try world.restart()
        let before = row.reactionsJSON
        react(reaction(on: 0x0BAD_F00D, emoji: heart, at: stamp + 5), from: aminaPeer, in: world)
        react(reaction(on: 0x0BAD_F00D, emoji: nil, at: stamp), from: yusufPeer, in: world)
        XCTAssertEqual(row.reactionsJSON, before, "a copy changed the row after a restart")
        react(reaction(on: 0x0BAD_F00D, emoji: heart, at: stamp + 10), from: aminaPeer, in: world)
        XCTAssertEqual(shown(row), [thumbsUp: [yusufKey], heart: [aminaKey]])
    }

    /// The chips the chat draws under the text (ChatReactionsFormat, as ChatGroupController reads the row) change once for
    /// each reaction that shows: a copy, an older one and a newer one of the same state change nothing that shows, and the
    /// times kept are no chip. Our own reaction on the row reads as before.
    func testTheChipsChangeOnceForEachReactionThatShows() throws {
        let world = try copiesWorld()
        let row = try storeLiveText(messageId: 85, peerId: Int32(aminaPeer), key: aminaKey, in: world)
        let packets: [(emoji: String?, time: UInt32)] = [(thumbsUp, stamp), (thumbsUp, stamp), (thumbsUp, stamp + 3), (heart, stamp + 5),
                                                         (thumbsUp, stamp), (nil, stamp + 9), (nil, stamp + 9), (heart, stamp + 5)]
        var chips = ChatReactionsFormat.chips(from: row.reactionsJSON)
        var drawn: [[AirReactionChip]] = []
        for packet in packets {
            react(reaction(on: 85, emoji: packet.emoji, at: packet.time), from: aminaPeer, in: world)
            let now = ChatReactionsFormat.chips(from: row.reactionsJSON)
            if now != chips {
                drawn.append(now)
                chips = now
            }
        }

        XCTAssertEqual(drawn, [[AirReactionChip(emoji: thumbsUp, count: 1, own: false, actors: [aminaKey])],
                               [AirReactionChip(emoji: heart, count: 1, own: false, actors: [aminaKey])],
                               []])
        XCTAssertNotNil(row.reactionsJSON, "the time she took her reaction back with is not kept")
        XCTAssertNil(ChatReactionsFormat.display(from: row.reactionsJSON))

        world.groups.toggleReaction(onGroupMessage: row, emoji: fire, in: world.bed.chat)
        XCTAssertEqual(ChatReactionsFormat.chips(from: row.reactionsJSON),
                       [AirReactionChip(emoji: fire, count: 1, own: true, actors: [ChatReactionsFormat.ownActor])])
        XCTAssertEqual(ChatReactionsFormat.ownEmoji(from: row.reactionsJSON), fire)
        XCTAssertEqual(times(of: row)[aminaKey], stamp + 9)
    }

    /// A copy of a reaction others followed under its emoji leaves their order as it is: the row is not written.
    func testACopyAfterOthersFollowedUnderItsEmojiLeavesTheRowAsItIs() throws {
        let world = try copiesWorld()
        let row = try storeLiveText(messageId: 81, peerId: Int32(aminaPeer), key: aminaKey, in: world)
        react(reaction(on: 81, emoji: thumbsUp, at: stamp), from: aminaPeer, in: world)
        react(reaction(on: 81, emoji: thumbsUp, at: stamp + 1), from: yusufPeer, in: world)
        let before = row.reactionsJSON

        react(reaction(on: 81, emoji: thumbsUp, at: stamp), from: aminaPeer, in: world)

        XCTAssertEqual(row.reactionsJSON, before)
        XCTAssertEqual(shown(row), [thumbsUp: [aminaKey, yusufKey]])
    }

    /// Two quick taps of a build before 01.12.2026 come in one second: the second, another state, goes as it came, and
    /// its copy changes nothing. The time stays that second.
    func testAnotherStateInTheSecondOfTheNewestGoesAsItCame() throws {
        let world = try copiesWorld()
        let row = try storeLiveText(messageId: 82, peerId: Int32(aminaPeer), key: aminaKey, in: world)
        react(reaction(on: 82, emoji: thumbsUp, at: stamp), from: aminaPeer, in: world)
        react(reaction(on: 82, emoji: thumbsUp, at: stamp + 1), from: yusufPeer, in: world)

        react(reaction(on: 82, emoji: nil, at: stamp + 1), from: yusufPeer, in: world)
        XCTAssertEqual(shown(row), [thumbsUp: [aminaKey]], "the second tap in that second was taken for a copy")
        let before = row.reactionsJSON
        react(reaction(on: 82, emoji: nil, at: stamp + 1), from: yusufPeer, in: world)
        XCTAssertEqual(row.reactionsJSON, before, "a copy of the second tap changed the row")
        XCTAssertEqual(times(of: row)[yusufKey], stamp + 1)

        // A switch in that second goes as it came too.
        react(reaction(on: 82, emoji: heart, at: stamp), from: aminaPeer, in: world)
        XCTAssertEqual(shown(row), [heart: [aminaKey]])
        XCTAssertEqual(times(of: row)[aminaKey], stamp)
    }

    /// A time of 0 is none: applied as before, and no time of a packet is kept for it. KHANDAQ (MSG-46): when the
    /// reaction was given is, the time it came (testAReactionKeepsWhenItWasGivenAndItsCopiesLeaveIt).
    func testATimeOfZeroIsAppliedAsBefore() throws {
        let world = try copiesWorld()
        let row = try storeLiveText(messageId: 83, peerId: Int32(aminaPeer), key: aminaKey, in: world)

        react(reaction(on: 83, emoji: thumbsUp, at: 0), from: aminaPeer, in: world)
        XCTAssertEqual(shown(row), [thumbsUp: [aminaKey]])
        react(reaction(on: 83, emoji: nil, at: 0), from: aminaPeer, in: world)
        XCTAssertNil(times(of: row)[writerKey], "a time was kept for a packet without one")
        XCTAssertEqual(shown(row), [:])
        react(reaction(on: 83, emoji: heart, at: 0), from: aminaPeer, in: world)
        XCTAssertEqual(shown(row), [heart: [aminaKey]])

        // One with a time, then one without: the one without goes, and the time stays.
        react(reaction(on: 83, emoji: thumbsUp, at: stamp), from: aminaPeer, in: world)
        react(reaction(on: 83, emoji: fire, at: 0), from: aminaPeer, in: world)
        XCTAssertEqual(shown(row), [fire: [aminaKey]])
        XCTAssertEqual(times(of: row)[aminaKey], stamp)
    }

    /// The times stay within 12 x 128: of the others, the oldest time of a member with no reaction now goes first, then
    /// the oldest of all. One comes in at a time, so one goes.
    func testTheTimesStayWithinTwelveTimes128AndTheOldestOfAMemberWithoutAReactionGoesFirst() throws {
        let world = try copiesWorld()
        let row = try storeLiveText(messageId: 84, peerId: Int32(aminaPeer), key: aminaKey, in: world)
        let maxTimes = 12 * 128
        var crowd: [String: UInt32] = [aminaKey: stamp - 1]
        for index in 1..<maxTimes {
            crowd[actor(index)] = stamp + UInt32(index)
        }
        let seeded: [[String: Any]] = [["e": thumbsUp, "p": [aminaKey]], ["e": "", "p": [String](), "t": crowd]]
        let json = try JSONSerialization.data(withJSONObject: seeded)
        try write(in: world) {
            row.reactionsJSON = String(data: json, encoding: .utf8)
        }
        XCTAssertEqual(times(of: row).count, maxTimes)

        react(reaction(on: 84, emoji: thumbsUp, at: stamp + 100_000), from: yusufPeer, in: world)

        let kept = times(of: row)
        XCTAssertEqual(kept.count, maxTimes)
        XCTAssertNil(kept[actor(1)], "the oldest time of a member without a reaction did not go first")
        XCTAssertEqual(kept[aminaKey], stamp - 1, "the time of a member whose reaction shows went first")
        XCTAssertEqual(kept[yusufKey], stamp + 100_000)
        XCTAssertEqual(shown(row), [thumbsUp: [aminaKey, yusufKey]])
    }

    /// Only a change that shows is news: a copy, an older reaction, and a 13th emoji the row refuses tell nobody.
    func testOnlyAReactionThatShowsIsToldAsOneToOurs() throws {
        let emoji = [thumbsUp, heart, fire, "\u{1F602}", "\u{1F62E}", "\u{1F622}", "\u{1F64F}", "\u{1F44F}", "\u{1F389}",
                     "\u{1F91D}", "\u{1F4AF}", "\u{2705}", "\u{2B50}"]
        let others = (0..<12).map { MembersTox.Peer(peerId: 20 + UInt32($0), key: actor($0 + 1), name: "M\($0)", role: .user, online: true) }
        let world = try copiesWorld(others: others)
        let own = try storeOwnText(messageId: 0x00C0_FFEE, in: world)
        var told = 0
        let observer = world.profile.center.addObserver(forName: .octMessageReaction, object: nil, queue: nil) { _ in
            told += 1
        }
        defer {
            world.profile.center.removeObserver(observer)
        }

        react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: thumbsUp, at: stamp), from: aminaPeer, in: world)
        XCTAssertEqual(told, 1)
        react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: thumbsUp, at: stamp), from: aminaPeer, in: world)
        react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: heart, at: stamp - 5), from: aminaPeer, in: world)
        XCTAssertEqual(told, 1, "a copy or an older reaction was told")
        XCTAssertEqual(shown(own), [thumbsUp: [aminaKey]])

        for index in 0..<11 {
            react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: emoji[index + 1], at: stamp), from: 20 + UInt32(index),
                  in: world)
        }
        XCTAssertEqual(told, 12)
        XCTAssertEqual(shown(own).count, 12)
        react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: emoji[12], at: stamp), from: 31, in: world)
        XCTAssertEqual(shown(own).count, 12)
        XCTAssertEqual(told, 12, "a 13th emoji the row refused was told")
    }

    /// Our reactions on a message go with times that grow, quick taps in one second too, so that the members tell each
    /// of them from a copy of the one before it, late copies included. The vectors of Android and the desktop.
    func testOurReactionsOnAMessageGoWithTimesThatGrow() throws {
        let groupsClass = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self)
        try requireSelector("nextGroupReactionTimeAfter:now:", of: groupsClass as AnyObject)
        XCTAssertEqual(groupsClass.nextGroupReactionTime(after: 0, now: stamp), stamp)
        XCTAssertEqual(groupsClass.nextGroupReactionTime(after: stamp - 3, now: stamp), stamp)
        XCTAssertEqual(groupsClass.nextGroupReactionTime(after: stamp, now: stamp), stamp + 1)
        XCTAssertEqual(groupsClass.nextGroupReactionTime(after: stamp + 1, now: stamp), stamp + 2)
        XCTAssertEqual(groupsClass.nextGroupReactionTime(after: UInt32.max, now: stamp), stamp)

        // Kept by message, for the 64 reacted on last.
        let world = try copiesWorld()
        let impl = world.impl
        try requireSelector("nextGroupReactionTimeForMessageKey:now:", of: impl)
        XCTAssertEqual(impl.nextGroupReactionTime(forMessageKey: "a", now: stamp), stamp)
        XCTAssertEqual(impl.nextGroupReactionTime(forMessageKey: "a", now: stamp), stamp + 1)
        XCTAssertEqual(impl.nextGroupReactionTime(forMessageKey: "b", now: stamp), stamp, "another message took the time of the first")
        XCTAssertEqual(impl.nextGroupReactionTime(forMessageKey: "a", now: stamp + 30), stamp + 30)
        for index in 0..<63 {
            _ = impl.nextGroupReactionTime(forMessageKey: "m\(index)", now: stamp)
        }
        XCTAssertEqual(impl.nextGroupReactionTime(forMessageKey: "a", now: stamp + 30), stamp + 31,
                       "one of the 64 messages reacted on last was forgotten")
        for index in 0..<64 {
            _ = impl.nextGroupReactionTime(forMessageKey: "n\(index)", now: stamp)
        }
        XCTAssertEqual(impl.nextGroupReactionTime(forMessageKey: "a", now: stamp + 30), stamp + 30,
                       "more than 64 messages are kept")

        // Three quick taps on a member's text: each packet goes after the one before it.
        let row = try storeLiveText(messageId: 0x0BAD_F00D, peerId: Int32(aminaPeer), key: aminaKey, in: world)
        let now = UInt32(Date().timeIntervalSince1970)
        world.groups.toggleReaction(onGroupMessage: row, emoji: thumbsUp, in: world.bed.chat)
        world.groups.toggleReaction(onGroupMessage: row, emoji: thumbsUp, in: world.bed.chat)
        world.groups.toggleReaction(onGroupMessage: row, emoji: heart, in: world.bed.chat)
        let sent = world.tox.sent.filter { $0.count > 77 && $0[7] == 0x43 }
        XCTAssertEqual(sent.map { $0[77] }, [1, 0, 1], "not the three taps")
        let sentTimes = sent.map { timeOf($0) }
        XCTAssertEqual(sentTimes.count, 3)
        XCTAssertGreaterThanOrEqual(sentTimes.first ?? 0, now)
        XCTAssertEqual(sentTimes, sentTimes.sorted())
        XCTAssertEqual(Set(sentTimes).count, 3, "two taps went with one second: \(sentTimes)")
    }

    /// A private message of the group takes no reaction, as a reaction goes to the whole group (the menu offers none
    /// on one): asked for one, ours to Amina and hers to us stay as they are and no 0x43 goes; her 0x43 that names
    /// either (from another client, or a build before the rule) changes nothing and tells nobody. Her text of the
    /// group takes both.
    func testAPrivateMessageOfTheGroupTakesNoReaction() throws {
        let world = try copiesWorld()
        let ours = try storeOwnText(messageId: 0x0A1B_0606, in: world)
        let theirs = try storeLiveText(messageId: 0x0A1B_0808, peerId: Int32(aminaPeer), key: aminaKey, in: world)
        let counterpartyKey = aminaKey.lowercased()
        try write(in: world) {
            ours.groupPrivateMessage = true
            ours.groupPrivatePeerPubkey = counterpartyKey
            theirs.groupPrivateMessage = true
        }
        var told = 0
        let observer = world.profile.center.addObserver(forName: .octMessageReaction, object: nil, queue: nil) { _ in
            told += 1
        }
        defer {
            world.profile.center.removeObserver(observer)
        }

        world.groups.toggleReaction(onGroupMessage: ours, emoji: thumbsUp, in: world.bed.chat)
        world.groups.toggleReaction(onGroupMessage: theirs, emoji: thumbsUp, in: world.bed.chat)
        react(reaction(on: 0x0A1B_0606, author: world.ownKey, emoji: heart, at: stamp), from: aminaPeer, in: world)
        react(reaction(on: 0x0A1B_0808, author: aminaKey, emoji: heart, at: stamp), from: aminaPeer, in: world)

        let reactions = { world.tox.sent.filter { $0.count > 77 && $0[7] == 0x43 } }
        XCTAssertEqual(reactions().count, 0, "a reaction on a private message went to the group")
        XCTAssertNil(ours.reactionsJSON)
        XCTAssertNil(theirs.reactionsJSON)
        XCTAssertEqual(told, 0)

        let open = try storeLiveText(messageId: 0x0A1B_0909, peerId: Int32(aminaPeer), key: aminaKey, in: world)
        world.groups.toggleReaction(onGroupMessage: open, emoji: thumbsUp, in: world.bed.chat)
        react(reaction(on: 0x0A1B_0909, author: aminaKey, emoji: heart, at: stamp), from: aminaPeer, in: world)
        XCTAssertEqual(reactions().count, 1)
        XCTAssertEqual(shown(open)[heart], [aminaKey])
    }

    /// KHANDAQ (MSG-46, docs/MESSAGE-MENU.md 3.6; design/DESIGN.md, "Who reacted"): a reaction keeps when it was given,
    /// as the list of who reacted shows it: the time its packet carried, never later than it came here, and the time it
    /// came for a packet without one. A copy of it and a newer packet of the same reaction leave it; another reaction
    /// takes its own. The list reads it so (AirReactionTimes), in the order of the chips. Android:
    /// GroupPacketCopiesTest.a_reaction_keeps_when_it_was_given_and_its_copies_leave_it.
    func testAReactionKeepsWhenItWasGivenAndItsCopiesLeaveIt() throws {
        let world = try copiesWorld()
        let row = try storeLiveText(messageId: 86, peerId: Int32(writerPeer), key: writerKey, in: world)

        react(reaction(on: 86, emoji: thumbsUp, at: stamp), from: writerPeer, in: world)
        XCTAssertEqual(given(of: row)[writerKey], stamp)
        // Its copy, and a newer packet of the same reaction: the time it was given stays.
        react(reaction(on: 86, emoji: thumbsUp, at: stamp), from: writerPeer, in: world)
        react(reaction(on: 86, emoji: thumbsUp, at: stamp + 50), from: writerPeer, in: world)
        XCTAssertEqual(times(of: row)[writerKey], stamp + 50)
        XCTAssertEqual(given(of: row)[writerKey], stamp, "a newer packet of the same reaction moved when it was given")
        // Another reaction of the writer's: when it was sent.
        react(reaction(on: 86, emoji: heart, at: stamp + 400), from: writerPeer, in: world)
        XCTAssertEqual(given(of: row)[writerKey], stamp + 400)

        // A clock ahead: when it came here; the time of the packet is kept as it came.
        let aheadFrom = UInt32(Date().timeIntervalSince1970)
        react(reaction(on: 86, emoji: fire, at: aheadFrom + 9_000), from: secondPeer, in: world)
        let aheadTo = UInt32(Date().timeIntervalSince1970)
        let aheadGiven = try XCTUnwrap(given(of: row)[secondKey], "no time kept for a reaction sent ahead of our clock")
        XCTAssertTrue(aheadGiven >= aheadFrom && aheadGiven <= aheadTo, "\(aheadGiven) is not when it came")
        XCTAssertEqual(times(of: row)[secondKey], aheadFrom + 9_000)

        // A build before 01.12.2026 sends no time: when it came here.
        let noneFrom = UInt32(Date().timeIntervalSince1970)
        react(reaction(on: 86, emoji: thumbsUp, at: 0), from: firstPeer, in: world)
        let noneTo = UInt32(Date().timeIntervalSince1970)
        let noneGiven = try XCTUnwrap(given(of: row)[firstKey], "no time kept for a packet without one")
        XCTAssertTrue(noneGiven >= noneFrom && noneGiven <= noneTo, "\(noneGiven) is not when it came")
        XCTAssertNil(times(of: row)[firstKey])

        // Taken back, the writer's is on the list no more; the list reads the others' in the order of the chips.
        react(reaction(on: 86, emoji: nil, at: stamp + 450), from: writerPeer, in: world)
        XCTAssertEqual(shown(row), [fire: [secondKey], thumbsUp: [firstKey]])
        let listed = ChatReactionsFormat.whoReacted(ChatReactionsFormat.chips(from: row.reactionsJSON),
                                                    times: AirReactionTimes([row.reactionsJSON]),
                                                    nowSec: Int64(noneTo) + 60,
                                                    isYou: { $0 == ChatReactionsFormat.ownActor })
        XCTAssertEqual(listed.map { $0.actor }, [secondKey, firstKey])
        XCTAssertEqual(listed.map { $0.emoji }, [fire, thumbsUp])
        XCTAssertEqual(listed.map { $0.at }, [Int64(aheadGiven), Int64(noneGiven)])
    }

    /// KHANDAQ (MSG-46, design/DESIGN.md "Who reacted"): a newer packet of the reaction a member shows is no new
    /// reaction. The member stays in the same place under its emoji, and its chip where it is, so the list keeps
    /// its order: under one emoji in the order of reacting. Only the time of the packet is kept. Android:
    /// GroupPacketCopiesTest.a_newer_packet_of_the_same_reaction_leaves_its_member_and_its_chip_where_they_were.
    func testANewerPacketOfTheSameReactionLeavesItsMemberAndItsChipWhereTheyWere() throws {
        let world = try copiesWorld()
        let row = try storeLiveText(messageId: 88, peerId: Int32(writerPeer), key: writerKey, in: world)
        react(reaction(on: 88, emoji: heart, at: stamp), from: secondPeer, in: world)
        react(reaction(on: 88, emoji: thumbsUp, at: stamp + 5), from: writerPeer, in: world)
        react(reaction(on: 88, emoji: thumbsUp, at: stamp + 10), from: firstPeer, in: world)
        let listed = ["\(secondKey) \(heart) \(stamp)", "\(writerKey) \(thumbsUp) \(stamp + 5)",
                      "\(firstKey) \(thumbsUp) \(stamp + 10)"]
        XCTAssertEqual(whoReacted(row), listed)

        // A newer packet of the writer's, whom the first member followed under the emoji, and one of the second
        // member's, alone under the other: the writer stays first under the emoji, and the second member's chip first.
        react(reaction(on: 88, emoji: thumbsUp, at: stamp + 50), from: writerPeer, in: world)
        react(reaction(on: 88, emoji: heart, at: stamp + 60), from: secondPeer, in: world)
        XCTAssertEqual(whoReacted(row), listed, "a newer packet of the same reaction moved its member or its chip")
        XCTAssertEqual(times(of: row)[writerKey], stamp + 50)
        XCTAssertEqual(times(of: row)[secondKey], stamp + 60)

        // Another reaction of the writer's is a new one: it goes after the second member under the heart, given
        // when it was sent.
        react(reaction(on: 88, emoji: heart, at: stamp + 70), from: writerPeer, in: world)
        XCTAssertEqual(whoReacted(row), ["\(secondKey) \(heart) \(stamp)", "\(writerKey) \(heart) \(stamp + 70)",
                                         "\(firstKey) \(thumbsUp) \(stamp + 10)"])
    }

    /// KHANDAQ (MSG-46): ours keeps when it was picked, and a member's reaction after it leaves that alone; picked
    /// anew, it is when it was picked anew. The entry of the times keeps the times of the packets too, empty, by which
    /// every client knows it, and stays last.
    func testOursKeepsWhenItWasPicked() throws {
        let world = try copiesWorld()
        let row = try storeLiveText(messageId: 87, peerId: Int32(writerPeer), key: writerKey, in: world)
        let own = ChatReactionsFormat.ownActor

        let pickFrom = UInt32(Date().timeIntervalSince1970)
        world.groups.toggleReaction(onGroupMessage: row, emoji: heart, in: world.bed.chat)
        let pickTo = UInt32(Date().timeIntervalSince1970)
        XCTAssertEqual(shown(row), [heart: [own]])
        let picked = try XCTUnwrap(given(of: row)[own], "ours keeps no time")
        XCTAssertTrue(picked >= pickFrom && picked <= pickTo, "\(picked) is not when it was picked")
        let last = try XCTUnwrap(entries(of: row).last)
        XCTAssertEqual(last["e"] as? String, "")
        XCTAssertEqual((last["t"] as? [String: Any])?.count, 0, "the entry of the times keeps no times of the packets")

        react(reaction(on: 87, emoji: heart, at: stamp), from: writerPeer, in: world)
        XCTAssertEqual(shown(row), [heart: [own, writerKey]])
        XCTAssertEqual(given(of: row)[own], picked, "a member's reaction moved when ours was given")
        XCTAssertEqual(given(of: row)[writerKey], stamp)
        XCTAssertNil(times(of: row)[own], "ours took a time of a packet")

        world.groups.toggleReaction(onGroupMessage: row, emoji: heart, in: world.bed.chat)
        XCTAssertEqual(shown(row), [heart: [writerKey]])
        let againFrom = UInt32(Date().timeIntervalSince1970)
        world.groups.toggleReaction(onGroupMessage: row, emoji: thumbsUp, in: world.bed.chat)
        XCTAssertEqual(shown(row), [heart: [writerKey], thumbsUp: [own]])
        XCTAssertGreaterThanOrEqual(given(of: row)[own] ?? 0, againFrom, "ours picked anew kept the time before")
    }

    /// KHANDAQ (MSG-46): the times stay within 12 x 128 members timed by either time: of the others, the oldest of a
    /// member with no reaction now goes first by the later of the two times, both of its times with it.
    func testTheTimesStayWithinTheBoundByTheLaterOfTheTwoTimes() throws {
        let world = try copiesWorld()
        let row = try storeLiveText(messageId: 88, peerId: Int32(writerPeer), key: writerKey, in: world)
        let maxTimes = 12 * 128
        var sent: [String: UInt32] = [writerKey: stamp - 1]
        var picked: [String: UInt32] = [:]
        for index in 1..<maxTimes {
            if index % 2 == 0 {
                sent[actor(index)] = stamp + UInt32(index)
            }
            else {
                picked[actor(index)] = stamp + UInt32(index)
            }
        }
        let seeded: [[String: Any]] = [["e": thumbsUp, "p": [writerKey]],
                                       ["e": "", "p": [String](), "t": sent, "s": picked]]
        let json = try JSONSerialization.data(withJSONObject: seeded)
        try write(in: world) {
            row.reactionsJSON = String(data: json, encoding: .utf8)
        }

        react(reaction(on: 88, emoji: thumbsUp, at: stamp + 100_000), from: secondPeer, in: world)

        let keptSent = times(of: row)
        let keptGiven = given(of: row)
        XCTAssertEqual(Set(keptSent.keys).union(keptGiven.keys).count, maxTimes)
        XCTAssertNil(keptGiven[actor(1)], "the oldest by the later of its two times did not go first")
        XCTAssertEqual(keptSent[actor(2)], stamp + 2)
        XCTAssertEqual(keptGiven[actor(3)], stamp + 3, "a time a reaction was given went")
        XCTAssertEqual(keptSent[writerKey], stamp - 1, "the time of a member whose reaction shows went first")
        XCTAssertEqual(keptSent[secondKey], stamp + 100_000)
        XCTAssertEqual(keptGiven[secondKey], stamp + 100_000)
        XCTAssertEqual(shown(row), [thumbsUp: [writerKey, secondKey]])
    }

    // MARK: - 0x61 contact offer

    /// A declined offer stays declined: its copy asks nothing, after a restart too. A new offer of the member asks.
    func testADeclinedOfferThatComesAgainAsksNothingAfterARestartToo() throws {
        let world = try copiesWorld()
        let address = contactAddress(antispam: "0A0B0C0D")
        let first = try offerPacket(address: address, nonce: "0123456789abcdef")

        offer(first, in: world)
        let request = try XCTUnwrap(requests(in: world).first, "the offer asked nothing")
        world.friendsAPI.remove(request)
        XCTAssertTrue(requests(in: world).isEmpty)
        let heard = listenForMembers(of: world)

        offer(first, in: world)
        XCTAssertTrue(requests(in: world).isEmpty, "a declined offer asked again")
        XCTAssertEqual(heard.chats, [], "the screens heard of a member who is no contact")
        XCTAssertNil(world.store.incomingOffer(fromContact: bilalContactKey))
        try requireSelector("isOfferAnsweredFromMember:inGroup:nonceHex:", of: world.store)
        XCTAssertTrue(try contactStore(in: world).isOfferAnswered(fromMember: bilalKey.lowercased(), inGroup: world.chatId,
                                                                  nonceHex: "0123456789abcdef"))

        offer(try offerPacket(address: address, nonce: "fedcba9876543210"), in: world)
        XCTAssertEqual(requests(in: world).count, 1, "a new offer of the member asked nothing")
    }

    /// An accepted offer asks nothing again when it comes once the contact is removed: no request, no accept.
    func testAnAcceptedOfferThatComesAgainAsksNothingOnceTheContactIsRemoved() throws {
        let world = try copiesWorld()
        let address = contactAddress(antispam: "0A0B0C0D")
        let first = try offerPacket(address: address, nonce: "00112233aabbccdd")

        offer(first, in: world)
        let request = try XCTUnwrap(requests(in: world).first, "the offer asked nothing")
        try world.friendsAPI.approve(request)
        let contact = try XCTUnwrap(contactRow(bilalContactKey, in: world), "the accept added no contact")
        try world.friendsAPI.remove(unsafeBitCast(contact, to: OCTFriend.self))
        XCTAssertNil(contactRow(bilalContactKey, in: world))
        let acceptsBefore = world.tox.contactPackets.count

        offer(first, in: world)
        XCTAssertTrue(requests(in: world).isEmpty, "an accepted offer asked again once the contact was removed")
        XCTAssertEqual(world.tox.contactPackets.count, acceptsBefore, "an accept went to a member who is no contact")

        offer(try offerPacket(address: address, nonce: "99887766554433ff"), in: world)
        XCTAssertEqual(requests(in: world).count, 1)
    }

    /// A copy of the offer that waits as a request leaves its card as it is.
    func testACopyOfTheOfferThatWaitsLeavesItsCardAsItIs() throws {
        let world = try copiesWorld()
        let first = try offerPacket(address: contactAddress(antispam: "0A0B0C0D"), nonce: "0123456789abcdef")

        offer(first, in: world)
        let request = try XCTUnwrap(requests(in: world).first, "the offer asked nothing")
        let requestId = request.uniqueIdentifier
        let card = world.bed.realmManager.ngcValues(withKeyPrefix: "kqgcin|")
        XCTAssertEqual(card.count, 1)

        offer(first, in: world)

        XCTAssertEqual(requests(in: world).map { $0.uniqueIdentifier }, [requestId])
        XCTAssertEqual(world.bed.realmManager.ngcValues(withKeyPrefix: "kqgcin|"), card, "a copy wrote the card again")
    }

    /// Their key is a contact already: the accept goes once that contact confirmed the member (SEC-08), and its copy only
    /// hears the accept again. The link and the ID the contact has since stay: the copy brings back the ID of then.
    func testACopyOfAnOfferOfAContactOnlyHearsTheAcceptAgain() throws {
        let world = try copiesWorld()
        world.tox.connected = true
        try addContact(key: bilalContactKey, in: world)
        let then = contactAddress(antispam: "0A0B0C0D")
        let since = contactAddress(antispam: "1A1B1C1D")
        let first = try offerPacket(address: then, nonce: "0123456789abcdef")

        offer(first, in: world)
        XCTAssertEqual(acceptNonces(in: world), [], "the accept went before the contact confirmed the member")
        XCTAssertNil(linkAddress(in: world))
        world.impl.contact(bilalContactKey, answeredSubject: try proofSubject(of: bilalKey, in: world), yes: true)
        XCTAssertEqual(acceptNonces(in: world), ["0123456789abcdef"])
        XCTAssertEqual(linkAddress(in: world), then)
        XCTAssertEqual(contactRow(bilalContactKey, in: world)?.value(forKey: "address") as? String, then)

        XCTAssertTrue(world.friends.keepContactAddress(since))
        let link = try GroupTestBed.appClass("OCTGroupContactLink", as: OCTGroupContactLink.Type.self)
            .init(contactPublicKeyHex: bilalContactKey, contactAddressHex: since)
        world.store.saveLink(link, forMember: bilalKey.lowercased(), inGroup: world.chatId)
        let heard = listenForMembers(of: world)

        offer(first, in: world)

        XCTAssertEqual(acceptNonces(in: world), ["0123456789abcdef", "0123456789abcdef"], "the copy was not accepted again")
        XCTAssertEqual(heard.chats, [world.bed.chat.uniqueIdentifier], "the copy did not tell the screens Bilal is the contact")
        XCTAssertEqual(linkAddress(in: world), since, "a copy wrote the link of then")
        XCTAssertEqual(contactRow(bilalContactKey, in: world)?.value(forKey: "address") as? String, since,
                       "a copy brought back the ID of then")
        XCTAssertTrue(requests(in: world).isEmpty)
    }

    // MARK: - 0x61 and 0x62 and the proof of a member (SEC-08)

    /// KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md): an offer whose ID names a contact links the member to nobody
    /// and tells them nothing: no accept, no ID of ours, no word to the screens; the contact is asked (packet 162 of why
    /// 03 with the subject of the group and the member) once a connection, while they are online.
    func testAnOfferNamingAContactLinksNothingAndAsksTheContact() throws {
        let world = try copiesWorld()
        try addContact(key: bilalContactKey, in: world, online: true)
        let heard = listenForMembers(of: world)

        offer(try offerPacket(address: contactAddress(antispam: "0A0B0C0D"), nonce: "0123456789abcdef"), in: world)

        XCTAssertEqual(acceptNonces(in: world), [], "an accept went to a member whose ID names a contact")
        XCTAssertNil(world.store.link(forMember: bilalKey.lowercased(), inGroup: world.chatId))
        XCTAssertNil(world.groups.contactPublicKey(forMemberPublicKeyHex: bilalKey, in: world.bed.chat))
        XCTAssertEqual(heard.chats, [], "the screens heard of a member known as a contact")
        XCTAssertNil(contactRow(bilalContactKey, in: world)?.value(forKey: "address") as? String, "the ID of the offer was kept")
        let claims = try contactStore(in: world).claims(ofContact: bilalContactKey)
        XCTAssertEqual(claims.count, 1)
        XCTAssertEqual(claims.first?.acceptWaits, true)
        let question = try XCTUnwrap(OCTGroupMemberProof.packet(why: .question, subject: try proofSubject(of: bilalKey, in: world)))
        XCTAssertEqual(world.tox.friendPackets.map { $0.data }, [question])

        // A copy after a start of the app is the claim again, and the new run asks once more: what was asked lives in
        // memory, for one connection (testAContactIsAskedAboutTheirClaimOnceAConnection).
        offer(try offerPacket(address: contactAddress(antispam: "0A0B0C0D"), nonce: "fedcba9876543210"), in: world)
        XCTAssertEqual(world.tox.friendPackets.map { $0.data }, [question, question])
        XCTAssertEqual(try contactStore(in: world).claims(ofContact: bilalContactKey).count, 1)
    }

    /// The contact's no drops the claim silently and keeps a quiet day: the next offer of the member asks nothing; a contact
    /// the person added stays.
    func testTheContactsNoDropsTheClaimAndKeepsAQuietDay() throws {
        let world = try copiesWorld()
        try addContact(key: bilalContactKey, in: world, online: true)
        offer(try offerPacket(address: contactAddress(antispam: "0A0B0C0D"), nonce: "0123456789abcdef"), in: world)

        world.impl.contact(bilalContactKey, answeredSubject: try proofSubject(of: bilalKey, in: world), yes: false)

        XCTAssertTrue(try contactStore(in: world).claims(ofContact: bilalContactKey).isEmpty)
        XCTAssertNil(world.store.link(forMember: bilalKey.lowercased(), inGroup: world.chatId))
        XCTAssertEqual(acceptNonces(in: world), [])
        XCTAssertNotNil(contactRow(bilalContactKey, in: world), "a contact the person added went")
        offer(try offerPacket(address: contactAddress(antispam: "0A0B0C0D"), nonce: "fedcba9876543210"), in: world)
        XCTAssertTrue(try contactStore(in: world).claims(ofContact: bilalContactKey).isEmpty, "a denied claim came back that day")
        XCTAssertEqual(world.tox.friendPackets.count, 1)
    }

    /// An answer of another contact, or about another member, changes nothing.
    func testAnAnswerAboutNoClaimOfThatContactChangesNothing() throws {
        let world = try copiesWorld()
        try addContact(key: bilalContactKey, in: world, online: true)
        offer(try offerPacket(address: contactAddress(antispam: "0A0B0C0D"), nonce: "0123456789abcdef"), in: world)

        world.impl.contact(String(repeating: "D4", count: 32), answeredSubject: try proofSubject(of: bilalKey, in: world), yes: true)
        world.impl.contact(bilalContactKey, answeredSubject: try proofSubject(of: aminaKey, in: world), yes: true)

        XCTAssertNil(world.store.link(forMember: bilalKey.lowercased(), inGroup: world.chatId))
        XCTAssertEqual(try contactStore(in: world).claims(ofContact: bilalContactKey).count, 1)
    }

    /// We answer a contact's question about ourselves only: yes for our key in the group, no for anyone else's.
    func testWeAnswerOnlyAboutOurOwnKeyInTheGroup() throws {
        let world = try copiesWorld()

        world.impl.answerMemberQuestion(try proofSubject(of: world.ownKey, in: world), ofContact: bilalContactKey, friendNumber: 0)
        world.impl.answerMemberQuestion(try proofSubject(of: bilalKey, in: world), ofContact: bilalContactKey, friendNumber: 0)
        world.impl.answerMemberQuestion(try XCTUnwrap(OCTGroupMemberProof.subject(chatIdHex: String(repeating: "01", count: 32),
                                                                                  memberPublicKeyHex: world.ownKey)),
                                        ofContact: bilalContactKey, friendNumber: 0)

        let answers = world.tox.friendPackets.compactMap { sent -> OCTGroupMemberProofWhy? in
            sent.data.withUnsafeBytes { raw in
                raw.bindMemory(to: UInt8.self).baseAddress.flatMap { OCTGroupMemberProof.parse(bytes: $0, length: sent.data.count)?.why }
            }
        }
        XCTAssertEqual(answers, [.yes, .no, .no])
    }

    /// The contact's no about a claim the exchange made removes that contact, as Remove contact does; a link that stands on
    /// the contact keeps them.
    func testANoAboutAClaimTheExchangeMadeRemovesThatContact() throws {
        let world = try copiesWorld()
        try addContact(key: bilalContactKey, in: world, online: true)
        XCTAssertTrue(world.store.save(try madeClaim(of: bilalKey, contact: bilalContactKey, in: world), at: Date().timeIntervalSince1970))

        world.impl.contact(bilalContactKey, answeredSubject: try proofSubject(of: bilalKey, in: world), yes: false)

        XCTAssertNil(contactRow(bilalContactKey, in: world), "a contact the exchange made stayed after their no")
        XCTAssertTrue(try contactStore(in: world).claims(ofContact: bilalContactKey).isEmpty)

        let other = try copiesWorld()
        try addContact(key: bilalContactKey, in: other, online: true)
        let link = try GroupTestBed.appClass("OCTGroupContactLink", as: OCTGroupContactLink.Type.self)
            .init(contactPublicKeyHex: bilalContactKey, contactAddressHex: nil)
        other.store.saveLink(link, forMember: aminaKey.lowercased(), inGroup: other.chatId)
        XCTAssertTrue(other.store.save(try madeClaim(of: bilalKey, contact: bilalContactKey, in: other), at: Date().timeIntervalSince1970))

        other.impl.contact(bilalContactKey, answeredSubject: try proofSubject(of: bilalKey, in: other), yes: false)

        XCTAssertNotNil(contactRow(bilalContactKey, in: other), "a contact a link stands on went")
    }

    /// The claims of a contact are asked about when the contact comes online, once a connection (section 4).
    func testAContactIsAskedAboutTheirClaimOnceAConnection() throws {
        let world = try copiesWorld()
        try addContact(key: bilalContactKey, in: world)
        var claim = try madeClaim(of: bilalKey, contact: bilalContactKey, in: world)
        XCTAssertTrue(world.store.save(claim, at: claim.since))
        claim = try XCTUnwrap(world.store.claims(ofContact: bilalContactKey).first)
        // The row is of the app's copy of the class, which a cast to the tests' copy does not take.
        let friend = unsafeBitCast(try XCTUnwrap(contactRow(bilalContactKey, in: world)), to: OCTFriend.self)
        let question = try XCTUnwrap(OCTGroupMemberProof.packet(why: .question, subject: try proofSubject(of: claim.memberPublicKeyHex, in: world)))

        try connect(friend, .UDP, in: world)
        XCTAssertEqual(world.tox.friendPackets.map { $0.data }, [question])
        try connect(friend, .TCP, in: world)
        XCTAssertEqual(world.tox.friendPackets.count, 1, "asked twice in one connection")
        try connect(friend, .none, in: world)
        try connect(friend, .UDP, in: world)
        XCTAssertEqual(world.tox.friendPackets.map { $0.data }, [question, question])
    }

    /// GRP-21 (section 7): a key of ours new in the group offers itself, silently, to each member we are linked with there:
    /// the offer goes to the member online now, and the link keeps the key.
    func testANewKeyOfOursOffersItselfToALinkedMember() throws {
        let world = try copiesWorld()
        world.tox.connected = true
        try addContact(key: bilalContactKey, in: world, online: true)
        let before = String(repeating: "0E", count: 32)
        XCTAssertTrue(world.store.save(try madeClaim(of: bilalKey, contact: bilalContactKey, in: world), at: Date().timeIntervalSince1970))
        world.store.confirm(try XCTUnwrap(world.store.claims(ofContact: bilalContactKey).first), selfKeyHex: before)
        world.impl.noteOwnGroupKey(before, forChatIdHex: world.chatId, inChat: world.bed.chat)
        XCTAssertEqual(offerNonces(in: world), [], "an offer went while our key was the one of the link")

        world.impl.noteOwnGroupKey(world.ownKey, forChatIdHex: world.chatId, inChat: world.bed.chat)

        XCTAssertEqual(offerNonces(in: world).count, 1, "no offer went from our new key to the linked member")
        XCTAssertEqual(world.store.links(inGroup: world.chatId).first?.selfKeyHex, world.ownKey.uppercased())
        XCTAssertFalse(world.groups.hasWaitingContactOfferToMember(withPublicKeyHex: bilalKey, in: world.bed.chat),
                       "the silent offer showed as one that waits")
    }

    /// An accept to our offer whose ID names a key that is no contact adds nobody: the offer waits for their request.
    func testAnAcceptNamingAKeyThatIsNoContactAddsNobody() throws {
        let world = try copiesWorld()
        let offerClass = try GroupTestBed.appClass("OCTGroupContactPendingOffer", as: OCTGroupContactPendingOffer.Type.self)
        world.store.save(offerClass.init(groupChatIdHex: world.chatId, memberPublicKeyHex: bilalKey.lowercased(),
                                         memberName: "Bilal", nonceHex: "0123456789abcdef",
                                         sentAt: Date().timeIntervalSince1970))
        let accept = try XCTUnwrap(OCTGroupContactExchange.packet(with: .accept, addressHex: contactAddress(antispam: "0A0B0C0D"),
                                                                  nonceHex: "0123456789abcdef"))

        world.impl.handleGroupContactPacket(accept, groupNumber: world.bed.group, peerId: bilalPeer)

        XCTAssertNil(contactRow(bilalContactKey, in: world), "an accept added a contact")
        XCTAssertNotNil(world.store.pendingOffer(toMember: bilalKey.lowercased(), inGroup: world.chatId,
                                                 at: Date().timeIntervalSince1970), "the offer did not wait for their request")
    }

    // MARK: - 0x61 of a member hidden here (GRP-09)

    /// KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 7): an offer of a member hidden here is not taken,
    /// as one of a blocked key: no request, no card, no word to the screens, no accept. Nor is it answered: once the
    /// member is shown again, the same offer, as toxcore hands it over again, asks.
    func testAnOfferOfAHiddenMemberIsNotTakenAndAsksOnceTheyAreShownAgain() throws {
        let world = try copiesWorld()
        let first = try offerPacket(address: contactAddress(antispam: "0A0B0C0D"), nonce: "0123456789abcdef")
        // The app keeps the keys in upper case; objcTox takes them in any case.
        try hide([bilalKey.lowercased()], in: world)
        let heard = listenForMembers(of: world)

        offer(first, in: world)

        XCTAssertTrue(requests(in: world).isEmpty, "a hidden member's offer asked")
        XCTAssertNil(world.store.incomingOffer(fromContact: bilalContactKey), "a hidden member's offer left a card")
        XCTAssertEqual(world.bed.realmManager.ngcValues(withKeyPrefix: "kqgcin|").count, 0)
        XCTAssertEqual(acceptNonces(in: world), [], "an accept went to a hidden member")
        XCTAssertEqual(heard.chats, [], "the screens heard of a hidden member's offer")
        XCTAssertFalse(try contactStore(in: world).isOfferAnswered(fromMember: bilalKey.lowercased(), inGroup: world.chatId,
                                                                   nonceHex: "0123456789abcdef"),
                       "the offer of a hidden member was taken for answered")

        try hide([], in: world)
        offer(first, in: world)

        XCTAssertEqual(requests(in: world).count, 1, "once shown again, the member's offer asked nothing")
        XCTAssertNotNil(world.store.incomingOffer(fromContact: bilalContactKey))
    }

    /// A hidden member whose key is a contact already hears no accept, and no link of theirs is kept: the offer goes
    /// before anything, as on the desktop and Android.
    func testAnOfferOfAHiddenMemberWhoIsAContactHearsNoAccept() throws {
        let world = try copiesWorld()
        try addContact(key: bilalContactKey, in: world)
        try hide([bilalKey], in: world)
        let heard = listenForMembers(of: world)

        offer(try offerPacket(address: contactAddress(antispam: "0A0B0C0D"), nonce: "0123456789abcdef"), in: world)

        XCTAssertEqual(acceptNonces(in: world), [], "an accept went to a hidden member")
        XCTAssertNil(linkAddress(in: world), "a link was kept for a hidden member")
        XCTAssertEqual(heard.chats, [], "the screens heard of a hidden member's offer")
        XCTAssertTrue(requests(in: world).isEmpty)
    }

    /// The list goes by the key: with Amina hidden, Bilal's offer asks as before.
    func testAnOfferAsksWhileAnotherMemberIsHidden() throws {
        let world = try copiesWorld()
        try hide([aminaKey], in: world)

        offer(try offerPacket(address: contactAddress(antispam: "0A0B0C0D"), nonce: "0123456789abcdef"), in: world)

        XCTAssertEqual(requests(in: world).count, 1, "a member not hidden was taken for hidden")
    }

    /// KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 7, decision of 13.12): Bilal's accept of the offer
    /// we sent him is taken although he is hidden here since: the offer was ours. SEC-08: it is a claim of the contact its
    /// ID names, who is asked; their yes makes Bilal the contact with the ID his accept carried, the screens hear of it,
    /// and nothing goes back to him.
    func testTheAcceptOfOurOfferFromAHiddenMemberIsTaken() throws {
        let world = try copiesWorld()
        try addContact(key: bilalContactKey, in: world, online: true)
        let nonce = "0123456789abcdef"
        let address = contactAddress(antispam: "0A0B0C0D")
        let offerClass = try GroupTestBed.appClass("OCTGroupContactPendingOffer", as: OCTGroupContactPendingOffer.Type.self)
        world.store.save(offerClass.init(groupChatIdHex: world.chatId, memberPublicKeyHex: bilalKey.lowercased(),
                                         memberName: "Bilal", nonceHex: nonce, sentAt: Date().timeIntervalSince1970))
        try hide([bilalKey], in: world)
        let heard = listenForMembers(of: world)

        try world.restart()
        world.impl.handleGroupContactPacket(try acceptPacket(address: address, nonce: nonce), groupNumber: world.bed.group,
                                            peerId: bilalPeer)

        XCTAssertNil(world.store.pendingOffer(toMember: bilalKey.lowercased(), inGroup: world.chatId,
                                              at: Date().timeIntervalSince1970),
                     "our offer still waits")
        XCTAssertNil(linkAddress(in: world), "the accept linked the member before the contact said yes")
        XCTAssertEqual(heard.chats, [], "the screens heard of a member the contact has not confirmed")
        XCTAssertEqual(world.tox.friendPackets.count, 1, "the contact was not asked")

        world.impl.contact(bilalContactKey, answeredSubject: try proofSubject(of: bilalKey, in: world), yes: true)

        XCTAssertEqual(linkAddress(in: world), address)
        XCTAssertEqual(heard.chats, [world.bed.chat.uniqueIdentifier], "the screens did not hear Bilal is the contact")
        XCTAssertEqual(world.tox.contactPackets.count, 0, "a packet went back to Bilal")
    }

    /// The offers answered stay within 256: the oldest answer goes first, and they are read back after a restart.
    func testTheOffersAnsweredStayWithin256() throws {
        let world = try copiesWorld()
        let store = world.store
        try requireSelector("markOfferAnsweredFromMember:inGroup:nonceHex:at:", of: store)
        let member = bilalKey.lowercased()
        func nonce(_ index: Int) -> String {
            return String(format: "%016x", index)
        }
        for index in 0...256 {
            store.markOfferAnswered(fromMember: member, inGroup: world.chatId, nonceHex: nonce(index), at: 1_000 + Double(index))
        }

        let later = try contactStore(in: world)
        XCTAssertEqual(world.bed.realmManager.ngcValues(withKeyPrefix: "kqgcans|").count, 256)
        XCTAssertFalse(later.isOfferAnswered(fromMember: member, inGroup: world.chatId, nonceHex: nonce(0)), "the oldest stayed")
        XCTAssertTrue(later.isOfferAnswered(fromMember: member, inGroup: world.chatId, nonceHex: nonce(1)))
        XCTAssertTrue(later.isOfferAnswered(fromMember: member, inGroup: world.chatId, nonceHex: nonce(256)))
        XCTAssertFalse(later.isOfferAnswered(fromMember: member, inGroup: world.chatId, nonceHex: nonce(257)))
        XCTAssertFalse(later.isOfferAnswered(fromMember: aminaKey.lowercased(), inGroup: world.chatId, nonceHex: nonce(256)),
                       "another member's offer with that nonce is taken for answered")
    }

    // MARK: - 0x63 offer to a contact, and the exchange an invitation starts (GRP-23)

    /// KHANDAQ (GRP-23, docs/DESIGN-group-member-proof.md section 13): a 63 from a member whose ID is no contact, as
    /// toxcore's callback of private packets hands it over, does nothing at all: no request card, no card of the
    /// exchange, no claim, no question, no accept, no word to the screens. So a key a contact named falsely never
    /// shows a stranger our ID. The same bytes as an offer 61 are the card, as before.
    func testAnOfferToAContactFromAMemberWhoseIdIsNoContactShowsNoCardAndSendsNothing() throws {
        let world = try copiesWorld()
        world.tox.connected = true
        let heard = listenForMembers(of: world)
        let address = contactAddress(antispam: "0A0B0C0D")

        try deliverPrivately(offerToContactPacket(address: address, nonce: "0123456789abcdef"), in: world)

        XCTAssertTrue(requests(in: world).isEmpty, "a 63 from a member who is no contact made a request card")
        XCTAssertNil(world.store.incomingOffer(fromContact: bilalContactKey), "a 63 left a card of the exchange")
        XCTAssertEqual(world.bed.realmManager.ngcValues(withKeyPrefix: "kqgcin|").count, 0)
        XCTAssertTrue(try contactStore(in: world).claims(ofContact: bilalContactKey).isEmpty, "a 63 made a claim")
        XCTAssertEqual(world.tox.contactPackets.count, 0, "a packet of the exchange went back to the member")
        XCTAssertEqual(world.tox.friendPackets.count, 0, "a question went")
        XCTAssertEqual(heard.chats, [], "the screens heard of the member")

        try deliverPrivately(offerPacket(address: address, nonce: "fedcba9876543210"), in: world)
        XCTAssertEqual(requests(in: world).count, 1, "the offer 61 of the same member made no card")
    }

    /// A 63 from a member whose ID is a contact is the offer of a contact (section 3): a claim whose accept waits and
    /// the question to the contact, no card; their yes sends the accept. Once the member is linked, a 63 hears the
    /// accept at once.
    func testAnOfferToAContactFromAContactIsTheOfferOfAContact() throws {
        let world = try copiesWorld()
        world.tox.connected = true
        try addContact(key: bilalContactKey, in: world, online: true)
        let subject = try proofSubject(of: bilalKey, in: world)
        let address = contactAddress(antispam: "0A0B0C0D")

        try deliverPrivately(offerToContactPacket(address: address, nonce: "0123456789abcdef"), in: world)

        XCTAssertEqual(acceptNonces(in: world), [], "the accept went before the contact confirmed the member")
        let claims = try contactStore(in: world).claims(ofContact: bilalContactKey)
        XCTAssertEqual(claims.count, 1)
        XCTAssertEqual(claims.first?.acceptWaits, true)
        let question = try XCTUnwrap(OCTGroupMemberProof.packet(why: .question, subject: subject))
        XCTAssertEqual(world.tox.friendPackets.map { $0.data }, [question])
        XCTAssertTrue(requests(in: world).isEmpty)

        world.impl.contact(bilalContactKey, answeredSubject: subject, yes: true)
        XCTAssertEqual(acceptNonces(in: world), ["0123456789abcdef"], "the contact's yes sent no accept")

        try deliverPrivately(offerToContactPacket(address: address, nonce: "1111222233334444"), in: world)
        XCTAssertEqual(acceptNonces(in: world), ["0123456789abcdef", "1111222233334444"],
                       "a linked member's 63 heard no accept")
    }

    /// Section 13 on the inviter's side, as it runs: toxcore takes our invitation of Bilal, which is kept for this
    /// device alone; his packet 162 of why 01 takes the record and sends his key in the group a silent offer to a
    /// contact (63), never an offer 61; his accept naming his ID is a claim we ask him about, and his yes links him.
    /// Nobody tapped anything. A second why 01 starts nothing.
    func testOurInvitationOfAContactWhoJoinsStartsTheExchangeByItself() throws {
        let world = try copiesWorld()
        world.tox.connected = true
        world.tox.friendKeys = [0: bilalContactKey]
        try addContact(key: bilalContactKey, in: world, online: true)
        let address = contactAddress(antispam: "0A0B0C0D")

        try world.groups.inviteFriend(withNumber: 0, toGroupNumber: world.bed.group)

        XCTAssertEqual(world.tox.invited, [0])
        XCTAssertTrue(hasInvitation(of: bilalContactKey, in: world), "our invitation toxcore took was not kept")
        XCTAssertEqual(offerToContactNonces(in: world), [], "an offer went before the contact told their key")

        receiveInviteMember(OCTGroupInviteMemberReason.joined.rawValue, in: world)

        let nonces = offerToContactNonces(in: world)
        XCTAssertEqual(nonces.count, 1, "no offer to a contact went to the key of the contact who joined")
        XCTAssertEqual(offerNonces(in: world), [], "an offer 61 went to a key a contact named")
        XCTAssertFalse(hasInvitation(of: bilalContactKey, in: world), "the why 01 left the record")
        XCTAssertFalse(world.groups.hasWaitingContactOfferToMember(withPublicKeyHex: bilalKey, in: world.bed.chat),
                       "the silent offer showed as one that waits")
        XCTAssertEqual(world.bed.realmManager.ngcValues(withKeyPrefix: "kqgcout|").count, 0,
                       "the offer to a contact is in a row a client of before reads, and would send as a 61")

        let accept = try acceptPacket(address: address, nonce: try XCTUnwrap(nonces.first))
        world.impl.handleGroupContactPacket(accept, groupNumber: world.bed.group, peerId: bilalPeer)

        let now = Date().timeIntervalSince1970
        XCTAssertNil(world.store.pendingOffer(toMember: bilalKey.lowercased(), inGroup: world.chatId, at: now),
                     "his accept did not take our offer")
        XCTAssertNil(linkAddress(in: world), "his accept linked him before he confirmed it")
        let subject = try proofSubject(of: bilalKey, in: world)
        let question = try XCTUnwrap(OCTGroupMemberProof.packet(why: .question, subject: subject))
        XCTAssertTrue(world.tox.friendPackets.map { $0.data }.contains(question), "he was not asked")

        world.impl.contact(bilalContactKey, answeredSubject: subject, yes: true)
        XCTAssertEqual(linkAddress(in: world), address, "his yes did not link him")

        try world.restart()
        receiveInviteMember(OCTGroupInviteMemberReason.joined.rawValue, in: world)
        XCTAssertEqual(offerToContactNonces(in: world).count, 1, "a second why 01 started another offer")
    }

    /// A contact request marked with the nonce of our offer to a contact (63) is an ordinary request (section 13): that
    /// offer asked nobody to become a contact, so nobody is added without asking, and the offer stays for its accept. A
    /// request with the nonce of an offer 61 is added without asking, as before.
    func testARequestMarkedWithTheNonceOfAnOfferToAContactIsAnOrdinaryRequest() throws {
        let world = try copiesWorld()
        world.tox.connected = true
        // Bilal is not friend 0, the number the bed's Tox gives the first contact it adds (the stranger, were he
        // added).
        world.tox.friendKeys = [7: bilalContactKey]
        try addContact(key: bilalContactKey, number: 7, in: world, online: true)
        try world.groups.inviteFriend(withNumber: 7, toGroupNumber: world.bed.group)
        receiveInviteMember(OCTGroupInviteMemberReason.joined.rawValue, from: 7, in: world)
        let nonce = try XCTUnwrap(offerToContactNonces(in: world).first, "no offer to a contact went")
        let stranger = String(repeating: "77", count: 32)

        world.friends.receiveFriendRequest(tox: world.tox,
                                           message: OCTGroupContactExchange.requestMessage(withNonceHex: nonce,
                                                                                           text: "hello"),
                                           publicKey: stranger)

        XCTAssertNil(contactRow(stranger, in: world), "a request with the nonce of a 63 added its sender unasked")
        XCTAssertEqual(contactRequests(from: stranger, in: world).map { $0.message }, ["hello"],
                       "the request with the nonce of a 63 asked nobody")
        let now = Date().timeIntervalSince1970
        XCTAssertNotNil(world.store.pendingOffer(toMember: bilalKey.lowercased(), inGroup: world.chatId, at: now),
                        "the request took the offer to a contact")
    }

    /// Every case of the `starts` vectors through the submanager: the record of our invitation, the member linked, an
    /// offer of ours to them, the contact blocked or the member hidden as each says, then the contact's packet 162:
    /// whether an offer to a contact goes to their key, and whether the record goes.
    func testEveryStartOfSection13GoesThroughTheSubmanagerAsTheVectorsSay() throws {
        let grp23 = try XCTUnwrap(try GroupMemberProofTests.vectors()["grp23"] as? [String: Any])
        let all = try XCTUnwrap(grp23["starts"] as? [[String: Any]])
        XCTAssertEqual(all.count, 10)
        ChatBadgeBook.installRules()
        let blockedKey = ChatBadgeBook.blockedKey
        defer {
            ChatBadgeBook.blockedKey = blockedKey
        }
        let offerClass = try GroupTestBed.appClass("OCTGroupContactPendingOffer",
                                                   as: OCTGroupContactPendingOffer.Type.self)
        let linkClass = try GroupTestBed.appClass("OCTGroupContactLink", as: OCTGroupContactLink.Type.self)
        let contactKey = bilalContactKey
        let member = bilalKey.lowercased()
        for one in all {
            let name = one["name"] as? String ?? ""
            let world = try copiesWorld()
            world.tox.connected = true
            world.tox.friendKeys = [0: contactKey]
            try addContact(key: contactKey, in: world, online: true)
            let now = Date().timeIntervalSince1970
            let ago = (one["invitedMsAgo"] as? Double).map { $0 / 1000 }
            if let ago = ago {
                // The submanager reads its clock a moment later: a record younger than the limit is kept a little
                // younger, so that it still is then. The limit itself is the rule's (GroupMemberProofTests).
                let slack: TimeInterval = ago < kOCTGroupMemberProofInvitationLifetime ? 5 : 0
                world.store.noteInvitation(ofContact: contactKey, toGroup: world.chatId, at: now - ago + slack)
            }
            if one["linked"] as? Bool == true {
                world.store.saveLink(linkClass.init(contactPublicKeyHex: contactKey, contactAddressHex: nil),
                                     forMember: member, inGroup: world.chatId)
            }
            if one["offerWaits"] as? Bool == true {
                world.store.save(offerClass.init(groupChatIdHex: world.chatId, memberPublicKeyHex: member,
                                                 memberName: "Bilal", nonceHex: "0123456789abcdef", sentAt: now))
            }
            let blocked = one["blocked"] as? Bool == true
            ChatBadgeBook.blockedKey = { key in
                return blocked && key.caseInsensitiveCompare(contactKey) == .orderedSame
            }
            try hide(one["hidden"] as? Bool == true ? [bilalKey] : [], in: world)

            receiveInviteMember(UInt8(one["why"] as? Int ?? 0), in: world)

            let expect = try XCTUnwrap(one["expect"] as? [String: Bool], name)
            let offer = expect["offer"] ?? false
            XCTAssertEqual(offerToContactNonces(in: world).count, offer ? 1 : 0, "\(name): an offer to a contact")
            XCTAssertEqual(world.bed.realmManager.ngcValues(withKeyPrefix: "kqgcoutc|").count, offer ? 1 : 0,
                           "\(name): the offer kept")
            XCTAssertEqual(offerNonces(in: world), [], "\(name): an offer 61 went")
            XCTAssertEqual(hasInvitation(of: contactKey, in: world), ago != nil && !(expect["takesRecord"] ?? true),
                           "\(name): the record")
        }
    }

    /// Every case of the `forgets` vectors through the submanagers: leaving the group with its history kept, deleting
    /// it (the leave of Delete), removing the contact, blocking them (the block list, then Remove contact, as Block in
    /// their conversation does) take our record of the invitation and our offer to a contact made for it; the same
    /// event of another group or contact leaves both.
    func testEveryEventOfSection13RemovesWhatTheVectorsSay() throws {
        let grp23 = try XCTUnwrap(try GroupMemberProofTests.vectors()["grp23"] as? [String: Any])
        let all = try XCTUnwrap(grp23["forgets"] as? [[String: Any]])
        XCTAssertEqual(all.count, 8)
        ChatBadgeBook.installRules()
        let blockedKey = ChatBadgeBook.blockedKey
        defer {
            ChatBadgeBook.blockedKey = blockedKey
        }
        let offerClass = try GroupTestBed.appClass("OCTGroupContactPendingOffer",
                                                   as: OCTGroupContactPendingOffer.Type.self)
        let otherContactKey = String(repeating: "D0", count: 31) + "4D"
        let member = bilalKey.lowercased()
        for one in all {
            let name = one["name"] as? String ?? ""
            let ours = one["ours"] as? Bool ?? false
            let world = try copiesWorld()
            world.tox.friendKeys = [0: bilalContactKey, 1: otherContactKey]
            try addContact(key: bilalContactKey, in: world)
            try addContact(key: otherContactKey, number: 1, in: world)
            let now = Date().timeIntervalSince1970
            world.store.noteInvitation(ofContact: bilalContactKey, toGroup: world.chatId, at: now)
            world.store.save(offerClass.init(groupChatIdHex: world.chatId, memberPublicKeyHex: member,
                                             memberName: "Bilal", nonceHex: "0123456789abcdef", sentAt: now,
                                             waiting: false, silent: true, invitedContactPublicKeyHex: bilalContactKey))
            let event = one["event"] as? String ?? ""
            switch event {
                case "groupLeft":
                    let chat = ours ? world.bed.chat : try otherGroup(in: world).chat
                    try world.groups.leaveGroupKeepingHistory(in: chat)
                case "groupDeleted":
                    let number = ours ? world.bed.group : try otherGroup(in: world).number
                    try world.groups.leaveGroup(withNumber: number, partMessage: nil)
                case "contactRemoved", "contactBlocked":
                    let key = ours ? bilalContactKey : otherContactKey
                    ChatBadgeBook.blockedKey = { candidate in
                        return event == "contactBlocked" && candidate.caseInsensitiveCompare(key) == .orderedSame
                    }
                    let contact = try XCTUnwrap(contactRow(key, in: world), name)
                    try world.friendsAPI.remove(unsafeBitCast(contact, to: OCTFriend.self))
                default:
                    XCTFail("\(name): an event the test does not know")
            }

            let expect = try XCTUnwrap(one["expect"] as? [String: Bool], name)
            XCTAssertEqual(hasInvitation(of: bilalContactKey, in: world), !(expect["record"] ?? false),
                           "\(name): the record")
            XCTAssertEqual(world.store.pendingOffer(toMember: member, inGroup: world.chatId, at: now) != nil,
                           !(expect["offer"] ?? false), "\(name): the offer to a contact")
        }
    }

    // MARK: - The marks of the chat list (task 19 B, docs/DESIGN-chatlist-badges.md)

    /// A member's reaction to our text is a mark with its emoji; a change replaces it, the same again changes nothing, one
    /// taken back takes it. A reaction to someone else's text, or our own reaction, makes none.
    func testAReactionToOurTextIsMarkedUntilItIsTakenBack() throws {
        let world = try copiesWorld()
        let own = try storeOwnText(messageId: 0x00C0_FFEE, in: world)
        _ = try storeLiveText(messageId: 0x00BE_EF00, peerId: Int32(yusufPeer), key: yusufKey, in: world)
        let ownId = try XCTUnwrap(own.uniqueIdentifier)
        let stamp = UInt32(Date().timeIntervalSince1970)

        react(reaction(on: 0x00BE_EF00, author: yusufKey, emoji: heart, at: stamp), from: aminaPeer, in: world)
        XCTAssertEqual(badgeMarks(in: world), [], "a reaction to their text was marked")

        react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: thumbsUp, at: stamp), from: aminaPeer, in: world)
        XCTAssertEqual(badgeMarks(in: world), ["1 \(ownId) \(aminaKey.uppercased()) \(thumbsUp)"])
        react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: thumbsUp, at: stamp), from: aminaPeer, in: world)
        react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: heart, at: stamp + 1), from: aminaPeer, in: world)
        XCTAssertEqual(badgeMarks(in: world), ["1 \(ownId) \(aminaKey.uppercased()) \(heart)"])

        react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: nil, at: stamp + 2), from: aminaPeer, in: world)
        XCTAssertEqual(badgeMarks(in: world), [], "a reaction taken back kept its mark")
    }

    /// KHANDAQ (MSG-46): a member's reaction to our text that an emoji the message has no room for (a 13th) takes
    /// away takes its mark, as one taken back does; nothing of the 13th is marked. Android does so
    /// (GroupPacketCopiesTest.only_a_reaction_that_shows_anew_marks_the_chat_of_ours).
    func testAThirteenthEmojiThatTakesAMembersReactionAwayTakesItsMark() throws {
        let world = try copiesWorld()
        let own = try storeOwnText(messageId: 0x00C0_FFEE, in: world)
        let ownId = try XCTUnwrap(own.uniqueIdentifier)
        // Eleven emoji of others on our text, as a build kept them: no marks.
        let eleven = [heart, fire, "\u{1F602}", "\u{1F62E}", "\u{1F622}", "\u{1F64F}", "\u{1F44F}", "\u{1F389}",
                      "\u{1F91D}", "\u{1F4AF}", "\u{2705}"]
        let json = try JSONSerialization.data(withJSONObject: eleven.enumerated().map { item -> [String: Any] in
            ["e": item.element, "p": [actor(item.offset + 1)]]
        })
        try write(in: world) {
            own.reactionsJSON = String(data: json, encoding: .utf8)
        }
        // The writer's, then the second member's, under a twelfth.
        react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: thumbsUp, at: stamp), from: writerPeer, in: world)
        react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: thumbsUp, at: stamp + 1), from: secondPeer,
              in: world)
        XCTAssertEqual(shown(own).count, 12)
        XCTAssertEqual(badgeMarks(in: world), ["1 \(ownId) \(writerKey) \(thumbsUp)",
                                               "1 \(ownId) \(secondKey) \(thumbsUp)"])

        // A 13th emoji of the writer's finds no room: the reaction the writer held goes, and its mark with it.
        react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: "\u{1F319}", at: stamp + 2), from: writerPeer,
              in: world)
        XCTAssertEqual(shown(own)[thumbsUp], [secondKey])
        XCTAssertEqual(shown(own).count, 12)
        XCTAssertEqual(badgeMarks(in: world), ["1 \(ownId) \(secondKey) \(thumbsUp)"],
                       "a reaction a 13th emoji took away kept its mark")
    }

    /// A member's live text that names our key in its mention block is a mention mark, one that names another member is
    /// not; an edit that takes our key out takes the mark. A reply to our text counts, by the tail of our key, and so
    /// does a mention the history of the group brings.
    func testAMentionOfOurKeyIsMarkedLiveAndFromTheHistoryAndAnEditTakesItOut() throws {
        ChatBadgeBook.installRules()
        let world = try copiesWorld(others: [author(), member()])
        sendLive(mention(of: world.ownKey) + "@AZ salam", id: 170, in: world)
        sendLive(mention(of: memberKey) + "@Member salam", id: 171, in: world)
        sendLive("AZ salam", id: 172, in: world)
        XCTAssertEqual(badgeMarks(in: world).map { String($0.prefix(2)) }, ["2 "], "only the mention of our key is marked")

        let edited = UInt32(Date().timeIntervalSince1970 + 60)
        XCTAssertTrue(world.impl.handleIncomingGroupEditPacket(withGroupNumber: world.bed.group, peerId: authorPeer,
                                                              data: editPacket(id: 170, at: edited, text: "salam")))
        XCTAssertEqual(badgeMarks(in: world), [], "an edit that took our key out kept the mark")

        var head = MessageReplyHelper.ReplyMeta()
        head.localMessageId = 5
        head.senderPubkeyTail = MessageReplyHelper.pubkeyTail(world.ownKey)
        head.sortTimestampMs = 1
        head.senderName = "AZ iOS"
        head.previewText = "Salam"
        sendLive(MessageReplyHelper.encode(head, bodyText: "wa alaykum"), id: 173, in: world)
        XCTAssertEqual(badgeMarks(in: world).count, 1, "a reply to our text is no mention")

        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        serve(historyPacket(id: 300, author: authorKey, at: sent, text: mention(of: world.ownKey) + "@AZ from the history"),
              in: world)
        XCTAssertEqual(badgeMarks(in: world).count, 2, "a mention the history brought is no mark")
    }

    /// A reaction to our text, or a mention of our key, from a key this device blocks makes no mark.
    func testAReactionOrAMentionFromABlockedKeyMakesNoMark() throws {
        ChatBadgeBook.installRules()
        let blockedKey = ChatBadgeBook.blockedKey
        let aminaKey = self.aminaKey
        let authorKey = self.authorKey
        ChatBadgeBook.blockedKey = { key in
            return key.caseInsensitiveCompare(aminaKey) == .orderedSame || key.caseInsensitiveCompare(authorKey) == .orderedSame
        }
        defer {
            ChatBadgeBook.blockedKey = blockedKey
        }
        let world = try copiesWorld(others: [author()])
        _ = try storeOwnText(messageId: 0x00C0_FFEE, in: world)
        react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: thumbsUp, at: UInt32(Date().timeIntervalSince1970)),
              from: aminaPeer, in: world)
        sendLive(mention(of: world.ownKey) + "@AZ salam", id: 180, in: world)
        XCTAssertEqual(badgeMarks(in: world), [], "a blocked key made a mark")
        react(reaction(on: 0x00C0_FFEE, author: world.ownKey, emoji: heart, at: UInt32(Date().timeIntervalSince1970) + 1),
              from: yusufPeer, in: world)
        XCTAssertEqual(badgeMarks(in: world).count, 1, "a key nobody blocked made no mark")
    }

    /// The mention block of one member, as the field writes it.
    private func mention(of key: String) -> String {
        var entry = GroupMentionHelper.MentionEntry()
        entry.pubkey = key.uppercased()
        entry.handle = "AZ"
        return GroupMentionHelper.block(for: [entry])
    }

    /// The marks of the world's profile: "<kind> <message> <actor> <emoji>", sorted.
    private func badgeMarks(in world: CopiesWorld) -> [String] {
        guard let badgeClass = NSClassFromString("OCTChatBadge"),
              let results = world.bed.realmManager.objects(with: badgeClass, predicate: nil) else {
            XCTFail("no marks to read")
            return []
        }
        return (0..<results.count).map { index -> String in
            let row = results.object(at: index) as AnyObject as! NSObject
            let fields = ["kind", "messageUniqueIdentifier", "actor", "emoji"].map { "\(row.value(forKey: $0) ?? "")" }
            return fields.joined(separator: " ").trimmingCharacters(in: .whitespaces)
        }.sorted()
    }

    // MARK: - 0x02 history text

    /// A text that came live is no second row when the history brings its id again with other words. Another author's
    /// text under that id, and another id, are news.
    func testAHistoryCopyOfALiveTextTakesNoSecondRow() throws {
        let world = try copiesWorld(others: [author(), member()])
        sendLive("Salam", id: 200, in: world)
        XCTAssertEqual(texts(in: world), ["Salam"])
        let sent = UInt32(Date().timeIntervalSince1970 - 600)

        serve(historyPacket(id: 200, author: authorKey, at: sent, text: "Salam, the words of a relay"), in: world)
        XCTAssertEqual(texts(in: world), ["Salam"], "the history made a second row of a live text")

        serve(historyPacket(id: 200, author: memberKey, at: sent, text: "Another member's"), in: world)
        serve(historyPacket(id: 201, author: authorKey, at: sent + 1, text: "The next one"), in: world)
        XCTAssertEqual(texts(in: world).sorted(), ["Another member's", "Salam", "The next one"])
    }

    /// An edited text's old words handed over again add no row, after a restart too, and the edit stays.
    func testAHistoryCopyOfAnEditedTextChangesNothingAfterARestart() throws {
        let world = try copiesWorld(others: [author()])
        try learnSigningKey(in: world)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        let row = try XCTUnwrap(world.bed.realmManager.addGroupSyncedMessage(withText: "Meet at six", type: .normal,
                                                                             chat: world.bed.chat, peerId: authorPeer,
                                                                             peerName: "Author", senderPubkeyHex: authorKey,
                                                                             messageId: 170, dateInterval: TimeInterval(sent)))
        XCTAssertTrue(row.groupHistorySync)
        XCTAssertFalse(world.groups.isGroupMessageAttributable(row, in: world.bed.chat),
                       "the row is proved: the edit is not what keeps the copy out")

        XCTAssertTrue(world.impl.handleIncomingGroupEditPacket(withGroupNumber: world.bed.group, peerId: authorPeer,
                                                              data: editPacket(id: 170, at: sent + 60, text: "Meet at seven")))
        XCTAssertEqual(texts(in: world), ["Meet at seven"])
        XCTAssertTrue(row.edited)

        try world.restart()
        serve(historyPacket(id: 170, author: authorKey, at: sent, text: "Meet at six"), in: world)
        XCTAssertEqual(texts(in: world), ["Meet at seven"], "the old words came back beside the edit")
        XCTAssertTrue(row.edited)

        serve(historyPacket(id: 171, author: authorKey, at: sent + 1, text: "Bring water"), in: world)
        XCTAssertEqual(texts(in: world).sorted(), ["Bring water", "Meet at seven"])
    }

    /// Once the author proved a text, other words under its id are dropped.
    func testOnceTheAuthorProvedATextOtherWordsUnderItsIdAreDropped() throws {
        let world = try copiesWorld(others: [author()])
        try learnSigningKey(in: world)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        let words = "Meet at the gate"

        serve(historyPacket(id: 190, author: authorKey, at: sent, text: words), in: world)
        let relayed = try XCTUnwrap(rows(in: world).first, "the relayed text was refused")
        XCTAssertFalse(world.groups.isGroupMessageAttributable(relayed, in: world.bed.chat))
        let redrawn = try redraw(of: world)
        sendLive(words, id: 190, in: world)
        wait(for: [redrawn], timeout: 5)
        XCTAssertTrue(world.groups.isGroupMessageAttributable(relayed, in: world.bed.chat), "the live copy proved nothing")

        serve(historyPacket(id: 190, author: authorKey, at: sent + 2, text: "Meet at the back door"), in: world)
        XCTAssertEqual(texts(in: world), [words], "other words came under the id of a text its author proved")
    }

    /// A text the author relayed themselves is proved as a live one (#88): a copy of it is no second row, and other
    /// words under its id are dropped.
    func testATextTheAuthorRelayedThemselvesHoldsItsId() throws {
        let world = try copiesWorld(others: [author()])
        try learnSigningKey(in: world)
        seatAuthor(in: world)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        let words = "Meet at the gate"

        let redrawn = try redraw(of: world)
        serve(historyPacket(id: 195, author: authorKey, at: sent, text: words), from: authorPeer, in: world)
        wait(for: [redrawn], timeout: 5)
        let relayed = try XCTUnwrap(rows(in: world).first, "the author's copy was refused")
        XCTAssertTrue(world.groups.isGroupMessageAttributable(relayed, in: world.bed.chat), "the author's copy proved nothing")

        serve(historyPacket(id: 195, author: authorKey, at: sent + 2, text: "Meet at the back door"), in: world)
        serve(historyPacket(id: 195, author: authorKey, at: sent, text: words), in: world)
        serve(historyPacket(id: 195, author: authorKey, at: sent, text: words), from: authorPeer, in: world)
        XCTAssertEqual(texts(in: world), [words], "a copy under the id of a text its author relayed made a row")
    }

    /// K-01: rows nobody proved and nobody edited stay apart, each with its words, until the author proves some.
    func testRowsNobodyProvedStayApart() throws {
        let world = try copiesWorld(others: [author()])
        try learnSigningKey(in: world)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)

        serve(historyPacket(id: 180, author: authorKey, at: sent, text: "Meet at the back door"), in: world)
        serve(historyPacket(id: 180, author: authorKey, at: sent + 2, text: "Meet at the gate"), in: world)

        XCTAssertEqual(texts(in: world).sorted(), ["Meet at the back door", "Meet at the gate"],
                       "a row nobody proved kept the other words out")
        XCTAssertFalse(rows(in: world).contains { world.groups.isGroupMessageAttributable($0, in: world.bed.chat) })
    }

    // MARK: - Helpers

    /// The groups and the friends submanagers on a bed of their own with its group «Book club», a stand-in for Tox that
    /// lists Amina, Yusuf and Bilal (and `others`) and keeps every packet that goes, and the store of the exchange.
    private func copiesWorld(others: [MembersTox.Peer] = []) throws -> CopiesWorld {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Book club", privacy: .public)
        beds.append(bed)
        let ownKey = try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group).uppercased()
        let peers = [MembersTox.Peer(peerId: aminaPeer, key: aminaKey, name: "Amina", role: .user, online: true),
                     MembersTox.Peer(peerId: yusufPeer, key: yusufKey, name: "Yusuf", role: .user, online: true),
                     MembersTox.Peer(peerId: bilalPeer, key: bilalKey, name: "Bilal", role: .user, online: true)] + others
        let members = MembersTox(real: bed.tox, selfKey: ownKey, peers: peers)
        let tox = CopiesTox(members: members, real: bed.tox)
        let profile = CopiesProfile(tox: tox, realmManager: bed.realmManager)
        let chats = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: NSObject.Type.self).init()
        let friends = try GroupTestBed.appClass("OCTSubmanagerFriendsImpl", as: OCTSubmanagerFriendsImpl.Type.self).init()
        // The data sources are weak: the test keeps them.
        chats.setValue(profile, forKey: "dataSource")
        friends.setValue(profile, forKey: "dataSource")
        profile.chats = chats
        profile.friends = friends
        let world = try CopiesWorld(bed: bed, tox: tox, profile: profile, friends: friends,
                                    store: contactStore(on: bed.realmManager), ownKey: ownKey,
                                    chatId: try XCTUnwrap(bed.chat.groupChatIdHex).lowercased())
        kept += [members, tox, profile, chats, friends, world]
        return world
    }

    private func contactStore(on realmManager: OCTRealmManager) throws -> OCTGroupContactStore {
        return try GroupTestBed.appClass("OCTGroupContactStore", as: OCTGroupContactStore.Type.self).init(realmManager: realmManager)
    }

    /// The store of the exchange as a start of the app makes it again: the rows of the profile only.
    private func contactStore(in world: CopiesWorld) throws -> OCTGroupContactStore {
        return try contactStore(on: world.bed.realmManager)
    }

    /// A build without the change has no such method: the test fails instead of the run.
    private func requireSelector(_ name: String, of object: AnyObject) throws {
        guard object.responds(to: NSSelectorFromString(name)) else {
            throw NSError(domain: "GroupPacketCopiesTests", code: 1, userInfo: [NSLocalizedDescriptionKey: "no \(name)"])
        }
    }

    private func actor(_ index: Int) -> String {
        return String(format: "%064X", index)
    }

    private func author() -> MembersTox.Peer {
        return MembersTox.Peer(peerId: authorPeer, key: authorKey, name: "Author", role: .user, online: true)
    }

    private func member() -> MembersTox.Peer {
        return MembersTox.Peer(peerId: 11, key: memberKey, name: "Member", role: .user, online: true)
    }

    // 0x43

    /// A 0x43 on a text as Android and the desktop build it: the anchor type 1, the text's id in 4 bytes and zeros to 32,
    /// the author's key (Amina's by default), the time, the action and the emoji; nil takes the reaction back ("*").
    private func reaction(on messageId: UInt32, author: String? = nil, emoji: String?, at time: UInt32) -> [UInt8] {
        let emojiBytes = Array((emoji ?? "*").utf8)
        let action: UInt8 = emoji == nil ? 0 : 1
        var packet: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x43, 0x01]
        packet += bigEndian(messageId)
        packet += [UInt8](repeating: 0, count: 28)
        packet += hexBytes(author ?? aminaKey)
        packet += bigEndian(time)
        packet += [action, UInt8(emojiBytes.count)]
        packet += emojiBytes
        return packet
    }

    /// Hands the groups submanager a 0x43 from the member with that peer number, as toxcore hands it.
    private func react(_ packet: [UInt8], from peerId: UInt32, in world: CopiesWorld) {
        XCTAssertTrue(world.impl.handleIncomingGroupReactionPacket(withGroupNumber: world.bed.group, peerId: peerId, data: Data(packet)))
    }

    /// Who reacted to the row with which emoji, as the chips show it.
    private func shown(_ row: OCTMessageAbstract) -> [String: [String]] {
        var reactions: [String: [String]] = [:]
        for entry in entries(of: row) {
            if let emoji = entry["e"] as? String, !emoji.isEmpty, let actors = entry["p"] as? [String], !actors.isEmpty {
                reactions[emoji] = actors
            }
        }
        return reactions
    }

    /// The time of each member's newest reaction the row keeps.
    private func times(of row: OCTMessageAbstract) -> [String: UInt32] {
        for entry in entries(of: row) {
            if let times = entry["t"] as? [String: NSNumber] {
                return times.mapValues { $0.uint32Value }
            }
        }
        return [:]
    }

    /// KHANDAQ (MSG-46): who reacted to the row as the list shows them, each "key emoji when", in its order.
    private func whoReacted(_ row: OCTMessageAbstract) -> [String] {
        return ChatReactionsFormat.whoReacted(ChatReactionsFormat.chips(from: row.reactionsJSON),
                                              times: AirReactionTimes([row.reactionsJSON]),
                                              nowSec: Int64(stamp) + 3_600,
                                              isYou: { $0 == ChatReactionsFormat.ownActor }).map {
            "\($0.actor) \($0.emoji) \($0.at)"
        }
    }

    /// KHANDAQ (MSG-46): when each member's reaction as it stands now was given, as the row keeps it beside the times.
    private func given(of row: OCTMessageAbstract) -> [String: UInt32] {
        for entry in entries(of: row) where entry["t"] is [String: Any] {
            return (entry["s"] as? [String: NSNumber])?.mapValues { $0.uint32Value } ?? [:]
        }
        return [:]
    }

    private func entries(of row: OCTMessageAbstract) -> [[String: Any]] {
        guard let data = row.reactionsJSON?.data(using: .utf8),
              let entries = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
            return []
        }
        return entries
    }

    private func timeOf(_ packet: [UInt8]) -> UInt32 {
        return UInt32(packet[73]) << 24 | UInt32(packet[74]) << 16 | UInt32(packet[75]) << 8 | UInt32(packet[76])
    }

    /// A member's text as objcTox stores one that came live: the peer number its author had then and the key it froze
    /// on the row in lower case (groupTextSenderPubkeyToFreeze).
    private func storeLiveText(messageId: UInt32, peerId: Int32, key: String, in world: CopiesWorld) throws -> OCTMessageAbstract {
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = "Salam"
        messageText.messageId = OCTToxMessageId(bitPattern: messageId)
        messageText.groupPeerName = "Amina"
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.groupSyncDedupTimestamp = message.dateInterval
        message.groupSenderPeerId = peerId
        message.groupPrivatePeerPubkey = key.lowercased()
        message.chatUniqueIdentifier = world.bed.chat.uniqueIdentifier
        message.messageText = messageText
        world.bed.realmManager.add(message)
        return message
    }

    /// One of our own texts as objcTox stores it once it went with the id toxcore gave it.
    private func storeOwnText(messageId: UInt32, in world: CopiesWorld) throws -> OCTMessageAbstract {
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = "Salam"
        messageText.isDelivered = true
        messageText.messageId = OCTToxMessageId(bitPattern: messageId)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.chatUniqueIdentifier = world.bed.chat.uniqueIdentifier
        message.messageText = messageText
        world.bed.realmManager.add(message)
        return message
    }

    private func write(in world: CopiesWorld, _ change: () -> Void) throws {
        let realm: RLMRealm = world.bed.realmManager.realm
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }

    // 0x61

    /// Bilal's Tox ID with that antispam and the check toxcore puts after them.
    private func contactAddress(antispam: String) -> String {
        let bytes = hexBytes(bilalContactKey + antispam)
        var check: [UInt8] = [0, 0]
        for (index, byte) in bytes.enumerated() {
            check[index % 2] ^= byte
        }
        return (bytes + check).map { String(format: "%02X", $0) }.joined()
    }

    private func offerPacket(address: String, nonce: String) throws -> Data {
        return try XCTUnwrap(OCTGroupContactExchange.packet(with: .offer, addressHex: address, nonceHex: nonce))
    }

    private func acceptPacket(address: String, nonce: String) throws -> Data {
        return try XCTUnwrap(OCTGroupContactExchange.packet(with: .accept, addressHex: address, nonceHex: nonce))
    }

    /// Bilal's offer, as toxcore hands it over to a start of the app: the submanager made again, so that what it keeps in
    /// memory (an offer of the member once a minute) is no bar to it.
    private func offer(_ packet: Data, in world: CopiesWorld) {
        XCTAssertNoThrow(try world.restart())
        world.impl.handleGroupContactPacket(packet, groupNumber: world.bed.group, peerId: bilalPeer)
    }

    /// The members this device hides, as the app hands its list to objcTox (OCTSubmanagerChats.groupHiddenMemberKeys).
    private func hide(_ keys: [String], in world: CopiesWorld) throws {
        let impl = try XCTUnwrap(world.profile.chats, "the world has no chats submanager")
        // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
        let chats = try XCTUnwrap(impl as AnyObject as? OCTSubmanagerChats, "the chats submanager is no OCTSubmanagerChats")
        chats.groupHiddenMemberKeys = { keys }
    }

    /// The chats whose members the world's submanagers say changed (kOCTGroupPeersUpdatedNotification), from now until
    /// the test ends.
    private func listenForMembers(of world: CopiesWorld) -> PeersHeard {
        let heard = PeersHeard(center: world.profile.center)
        kept.append(heard)
        return heard
    }

    /// The contact requests that wait from Bilal's key.
    private func requests(in world: CopiesWorld) -> [OCTFriendRequest] {
        return contactRequests(from: bilalContactKey, in: world)
    }

    /// The contact requests waiting here from that key.
    private func contactRequests(from key: String, in world: CopiesWorld) -> [OCTFriendRequest] {
        let predicate = NSPredicate(format: "publicKey ==[c] %@", key)
        guard let requestClass = NSClassFromString("OCTFriendRequest"),
              let results = world.bed.realmManager.objects(with: requestClass, predicate: predicate) else {
            return []
        }
        return (0..<results.count).map { unsafeBitCast(results.object(at: $0) as AnyObject, to: OCTFriendRequest.self) }
    }

    private func addContact(key: String, number: OCTToxFriendNumber = 0, in world: CopiesWorld,
                            online: Bool = false) throws {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = key
        friend.nickname = "Bilal"
        friend.name = "Bilal"
        friend.friendNumber = number
        if online {
            friend.connectionStatus = .UDP
            friend.isConnected = true
        }
        world.bed.realmManager.add(friend)
    }

    /// KHANDAQ (SEC-08): the subject of the question about the member with that key in the world's group.
    private func proofSubject(of memberKey: String, in world: CopiesWorld) throws -> Data {
        return try XCTUnwrap(OCTGroupMemberProof.subject(chatIdHex: world.chatId, memberPublicKeyHex: memberKey))
    }

    /// KHANDAQ (SEC-08): a claim of the member in the world's group, made by the exchange (their request with our nonce).
    private func madeClaim(of memberKey: String, contact: String, in world: CopiesWorld) throws -> OCTGroupContactClaim {
        return try GroupTestBed.appClass("OCTGroupContactClaim", as: OCTGroupContactClaim.Type.self)
            .init(groupChatIdHex: world.chatId, memberPublicKeyHex: memberKey.lowercased(), contactPublicKeyHex: contact,
                  contactAddressHex: nil, memberName: "Bilal", nonceHex: "0123456789abcdef", acceptWaits: false,
                  madeByExchange: true, since: Date().timeIntervalSince1970, confirmed: false, selfKeyHex: "")
    }

    /// KHANDAQ (SEC-08): the contact's friend connection is now that, as toxcore's callback tells the submanagers.
    private func connect(_ friend: OCTFriend, _ status: OCTToxConnectionStatus, in world: CopiesWorld) throws {
        let realm: RLMRealm = world.bed.realmManager.realm
        realm.beginWriteTransaction()
        friend.connectionStatus = status
        friend.isConnected = status != .none
        try realm.commitWriteTransaction()
        world.impl.friendConnectionStatusChange(Notification(name: Notification.Name("FriendConnectionStatusChanged"), object: friend))
    }

    private func contactRow(_ key: String, in world: CopiesWorld) -> AnyObject? {
        guard let friendClass = try? GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self) else {
            return nil
        }
        let rows = friendClass.objects(in: world.bed.realmManager.realm, with: NSPredicate(format: "publicKey ==[c] %@", key))
        return rows.count > 0 ? rows.object(at: 0) as AnyObject : nil
    }

    /// The ID the link of Bilal in the group keeps.
    private func linkAddress(in world: CopiesWorld) -> String? {
        return world.store.link(forMember: bilalKey.lowercased(), inGroup: world.chatId)?.value(forKey: "contactAddressHex") as? String
    }

    /// The nonces of the offers (61) that went to Bilal.
    private func offerNonces(in world: CopiesWorld) -> [String] {
        return world.tox.contactPackets.compactMap { sent in
            guard sent.peerId == bilalPeer, let packet = OCTGroupContactExchange.parsePacket(sent.data), packet.kind == .offer else {
                return nil
            }
            return packet.nonceHex.lowercased()
        }
    }

    /// The nonces of the accepts (62) that went to Bilal.
    private func acceptNonces(in world: CopiesWorld) -> [String] {
        return world.tox.contactPackets.compactMap { sent in
            guard sent.peerId == bilalPeer, let packet = OCTGroupContactExchange.parsePacket(sent.data), packet.kind == .accept else {
                return nil
            }
            return packet.nonceHex.lowercased()
        }
    }

    // 0x63 (GRP-23)

    private func offerToContactPacket(address: String, nonce: String) throws -> Data {
        return try XCTUnwrap(OCTGroupContactExchange.packet(with: .offerToContact, addressHex: address,
                                                            nonceHex: nonce))
    }

    /// The nonces of the offers to a contact (63) that went to Bilal.
    private func offerToContactNonces(in world: CopiesWorld) -> [String] {
        return world.tox.contactPackets.compactMap { sent in
            guard sent.peerId == bilalPeer, let packet = OCTGroupContactExchange.parsePacket(sent.data),
                  packet.kind == .offerToContact else {
                return nil
            }
            return packet.nonceHex.lowercased()
        }
    }

    /// A private packet from Bilal, as toxcore's callback hands it to a start of the app (the offers of a member once a
    /// minute are kept in memory): every handler before the exchange sees it first, the history for new members among
    /// them.
    private func deliverPrivately(_ packet: Data, in world: CopiesWorld) throws {
        try world.restart()
        world.impl.tox(world.tox, groupCustomPrivatePacketWithGroupNumber: world.bed.group, peerId: bilalPeer,
                       data: packet)
    }

    /// Bilal's packet 162 with `why` and his key in the world's group, once OCTTox let it through, from his friend
    /// number.
    private func receiveInviteMember(_ why: UInt8, from friendNumber: OCTToxFriendNumber = 0, in world: CopiesWorld) {
        world.impl.receiveInviteMember(tox: world.tox, reason: why, groupChatIdHex: world.chatId.uppercased(),
                                       memberPublicKeyHex: bilalKey, friendNumber: friendNumber)
    }

    /// Whether the store keeps our record of an invitation of that contact to the world's group.
    private func hasInvitation(of contactKey: String, in world: CopiesWorld) -> Bool {
        return world.store.invitation(ofContact: contactKey, toGroup: world.chatId, invitedAt: nil)
    }

    /// A second group of the bed's Tox, with its chat: one whose events are not the world's group's.
    private func otherGroup(in world: CopiesWorld) throws -> (number: OCTToxGroupNumber, chat: OCTChat) {
        var error: NSError?
        let number = world.bed.tox.groupNew(with: .private, groupName: "Hikes", peerName: "AZ iOS", error: &error)
        if let error = error {
            throw error
        }
        let chatIdHex = try world.bed.tox.groupChatIdHex(forGroupNumber: number).uppercased()
        let made = world.bed.realmManager.getOrCreateGroupChat(withGroupNumber: number, chatIdHex: chatIdHex,
                                                               groupName: "Hikes", privacyState: .private)
        return (number: number, chat: try XCTUnwrap(made))
    }

    // 0x02

    /// The author announced a signing key in this group a moment ago (OCTNgcHskDirectory): an unsigned copy of their text
    /// is theirs only once they prove it.
    private func learnSigningKey(in world: CopiesWorld) throws {
        let recordClass = try GroupTestBed.appClass("OCTNgcHskRecord", as: OCTNgcHskRecord.Type.self)
        let directoryClass = try GroupTestBed.appClass("OCTNgcHskDirectory", as: OCTNgcHskDirectory.Type.self)
        let now = UInt64(Date().timeIntervalSince1970 * 1000)
        let record = recordClass.init(hskPub: Data(hexBytes(authorSigningKey)), firstSeenMs: now - 60_000, lastSeenMs: now - 1_000)
        let groupId = try world.bed.tox.groupChatIdHex(forGroupNumber: world.bed.group)
        let key = try XCTUnwrap(directoryClass.rowKey(groupId: groupId, peerGroupPubHex: authorKey))
        let value = try XCTUnwrap(directoryClass.encodeRecord(record))
        XCTAssertTrue(world.bed.realmManager.setNgcValue(value, forKey: key))
        // The signed history the submanager sets up with its sync, which says whether a row is the author's.
        world.impl.setupHistSyncIfNeeded()
    }

    /// A message of the history sync (type 0x02): magic, layer 1, type 2, the message id, the author's key, the time it
    /// was sent, the author's name in 25 bytes, the text.
    private func historyPacket(id: UInt32, author: String, at time: UInt32, text: String) -> Data {
        let name = Array("Author".utf8)
        var packet: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02]
        packet += bigEndian(id)
        packet += hexBytes(author)
        packet += bigEndian(time)
        packet += name
        packet += [UInt8](repeating: 0, count: 25 - name.count)
        packet += Array(text.utf8)
        return Data(packet)
    }

    /// A 0x41 of the author: the message id, the time of the edit, the new words.
    private func editPacket(id: UInt32, at time: UInt32, text: String) -> Data {
        var packet: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x41]
        packet += bigEndian(id)
        packet += bigEndian(time)
        packet += Array(text.utf8)
        return Data(packet)
    }

    /// To the history sync the submanager sets up, as the private packet of a member who relays it (`peer`; by default
    /// a member who is not the author).
    private func serve(_ packet: Data, from peer: UInt32? = nil, in world: CopiesWorld) {
        world.impl.setupHistSyncIfNeeded()
        world.impl.histSync.handleIncomingPrivatePacket(withGroupNumber: world.bed.group, peerId: peer ?? relayPeer, data: packet)
    }

    /// toxcore names the author's peer by their key, so a copy that peer serves is the author's own (syncerIsAuthor).
    private func seatAuthor(in world: CopiesWorld) {
        world.impl.setupHistSyncIfNeeded()
        let author = authorKey
        let authorPeer = self.authorPeer
        world.impl.histSync.peerIdForPublicKeyBlock = { _, key in
            return key?.caseInsensitiveCompare(author) == .orderedSame ? authorPeer : 0
        }
    }

    /// The chat of the world's group told to draw its rows again (kOCTNgcSignedHistoryVerdictStoredNotification); not the
    /// chat of another bed, whose refresh may come late.
    private func redraw(of world: CopiesWorld) throws -> XCTestExpectation {
        let groupId = try world.bed.tox.groupChatIdHex(forGroupNumber: world.bed.group)
        return expectation(forNotification: verdictStored, object: nil) { note in
            (note.object as? String)?.caseInsensitiveCompare(groupId) == .orderedSame
        }
    }

    /// A live text of the author in the group, as toxcore hands one to the submanager.
    private func sendLive(_ text: String, id: UInt32, in world: CopiesWorld) {
        world.impl.tox(world.tox, groupMessage: text, type: .normal, groupNumber: world.bed.group, peerId: authorPeer, messageId: id)
    }

    /// The public texts of the group's chat, system lines left out.
    private func rows(in world: CopiesWorld) -> [OCTMessageAbstract] {
        guard let messageClass = NSClassFromString("OCTMessageAbstract"),
              let results = world.bed.realmManager.objects(with: messageClass,
                                                           predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO",
                                                                                  world.bed.chat.uniqueIdentifier)) else {
            XCTFail("no messages to read")
            return []
        }
        return (0..<results.count).map { unsafeBitCast(results.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    private func texts(in world: CopiesWorld) -> [String] {
        return rows(in: world).map { ($0 as NSObject).value(forKeyPath: "messageText.text") as? String ?? "?" }
    }

    private func bigEndian(_ value: UInt32) -> [UInt8] {
        return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
    }

    private func hexBytes(_ hex: String) -> [UInt8] {
        var bytes = [UInt8]()
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            bytes.append(UInt8(hex[index..<next], radix: 16) ?? 0)
            index = next
        }
        return bytes
    }
}

// MARK: - Stand-ins

/// The groups submanager of objcTox on a bed of its own (GroupTestBed says why every object is of the app's copy of its
/// class) with what it asks its manager for; a restart makes it again on the same profile.
private final class CopiesWorld {
    let bed: GroupTestBed
    let tox: CopiesTox
    let profile: CopiesProfile
    let friends: OCTSubmanagerFriendsImpl
    let store: OCTGroupContactStore
    /// Our key in the bed's group, upper case.
    let ownKey: String
    /// The group's chat id, lower case, as the store of the exchange keeps it.
    let chatId: String
    private(set) var impl: OCTSubmanagerGroupsImpl

    var groups: OCTSubmanagerGroups {
        // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
        return impl as AnyObject as! OCTSubmanagerGroups
    }

    var friendsAPI: OCTSubmanagerFriends {
        return friends as AnyObject as! OCTSubmanagerFriends
    }

    init(bed: GroupTestBed, tox: CopiesTox, profile: CopiesProfile, friends: OCTSubmanagerFriendsImpl, store: OCTGroupContactStore,
         ownKey: String, chatId: String) throws {
        self.bed = bed
        self.tox = tox
        self.profile = profile
        self.friends = friends
        self.store = store
        self.ownKey = ownKey
        self.chatId = chatId
        self.impl = try CopiesWorld.makeGroups(profile: profile)
    }

    /// The submanager made again, as at a start of the app: what it kept in memory is gone, the profile's rows stay.
    func restart() throws {
        impl = try CopiesWorld.makeGroups(profile: profile)
    }

    private static func makeGroups(profile: CopiesProfile) throws -> OCTSubmanagerGroupsImpl {
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the world keeps it.
        groups.setValue(profile, forKey: "dataSource")
        return groups
    }
}

/// Stands in for OCTTox: the members MembersTox lists, every packet sent to the group, and every packet of the contact
/// exchange sent to a member, in order. Everything else goes to MembersTox, and on to the bed's Tox.
private final class CopiesTox: NSObject {
    let members: MembersTox
    private(set) var sent: [[UInt8]] = []
    private(set) var contactPackets: [(peerId: UInt32, data: Data)] = []
    /// KHANDAQ (SEC-08): the friend lossless packets that went (the questions and the answers about members).
    private(set) var friendPackets: [(friendNumber: OCTToxFriendNumber, data: Data)] = []
    /// KHANDAQ (SEC-08): the group is connected in toxcore and its members are found by key, as a test asks; else the
    /// bed's Tox answers, as before.
    var connected = false
    /// KHANDAQ (GRP-23): contacts toxcore knows by friend number, with their keys, as a test sets them; any other
    /// number is the bed's Tox's.
    var friendKeys: [OCTToxFriendNumber: String] = [:]
    /// KHANDAQ (GRP-23): the friend numbers toxcore took an invitation of, in order.
    private(set) var invited: [OCTToxFriendNumber] = []
    private let real: OCTTox

    init(members: MembersTox, real: OCTTox) {
        self.members = members
        self.real = real
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func sendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        sent.append([UInt8](data))
        return true
    }

    @objc(groupSendCustomPrivatePacket:groupNumber:peerId:lossless:error:)
    func sendCustomPrivatePacket(_ data: Data, groupNumber: OCTToxGroupNumber, peerId: UInt32, lossless: Bool,
                                 error: NSErrorPointer) -> Bool {
        if OCTGroupContactExchange.isContactPacket(data) {
            contactPackets.append((peerId: peerId, data: data))
        }
        return true
    }

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        friendPackets.append((friendNumber: friendNumber, data: bytes))
        return true
    }

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return connected ? 1 : real.groupConnectionStatus(forGroupNumber: groupNumber, error: error)
    }

    @objc(groupPeerIdForPublicKeyHex:groupNumber:error:)
    func groupPeerId(publicKeyHex: String, groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        if connected, let peer = members.peers.first(where: { $0.key.caseInsensitiveCompare(publicKeyHex) == .orderedSame }) {
            return peer.peerId
        }
        return real.groupPeerId(forPublicKeyHex: publicKeyHex, groupNumber: groupNumber, error: error)
    }

    /// KHANDAQ (SEC-08): Remove contact of a contact the exchange made; the bed's Tox has no such friend.
    @objc(deleteFriendWithFriendNumber:error:)
    func deleteFriend(friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> Bool {
        return true
    }

    @objc(publicKeyFromFriendNumber:error:)
    func publicKey(friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        if let key = friendKeys[friendNumber] {
            return key
        }
        do {
            return try real.publicKey(fromFriendNumber: friendNumber)
        }
        catch let thrown as NSError {
            error?.pointee = thrown
            return nil
        }
    }

    /// KHANDAQ (GRP-23): toxcore takes the invitation of a contact a test set; any other goes to the bed's Tox.
    @objc(groupInviteFriendWithGroupNumber:friendNumber:error:)
    func inviteFriend(groupNumber: OCTToxGroupNumber, friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> Bool {
        guard friendKeys[friendNumber] != nil else {
            do {
                try real.groupInviteFriend(withGroupNumber: groupNumber, friendNumber: friendNumber)
                return true
            }
            catch let thrown as NSError {
                error?.pointee = thrown
                return false
            }
        }
        invited.append(friendNumber)
        return true
    }
}

/// The chats a center names in its "the members of the group changed", in order.
private final class PeersHeard {
    private(set) var chats: [String] = []
    private let center: NotificationCenter
    private var token: NSObjectProtocol?

    init(center: NotificationCenter) {
        self.center = center
        token = center.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: nil) { [weak self] note in
            self?.chats.append(note.userInfo?[kOCTGroupPeersUpdatedChatUniqueIdentifierKey] as? String ?? "")
        }
    }

    deinit {
        token.map { center.removeObserver($0) }
    }
}

/// What the submanagers ask their manager for (OCTSubmanagerDataSource): the stand-in for Tox, the bed's Realm, a center
/// of its own, and the chats and friends submanagers on the same profile.
private final class CopiesProfile: NSObject {
    let center = NotificationCenter()
    var chats: NSObject?
    var friends: NSObject?
    private let tox: NSObject
    private let realmManager: OCTRealmManager

    init(tox: NSObject, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return false
    }

    @objc func managerSaveTox() {
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return center
    }

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return false
    }

    @objc func managerGetChats() -> NSObject? {
        return chats
    }

    @objc func managerGetFriends() -> NSObject? {
        return friends
    }

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }

    @objc func managerGetFileStorage() -> NSObject? {
        return nil
    }
}

/// KHANDAQ (MSG-46): the members of the tests of when a reaction was given, by role, as the bed of the class has them:
/// the writer of the texts, who reacts too, and the first and the second member, who react.
private extension GroupPacketCopiesTests {
    var writerKey: String { return aminaKey }
    var writerPeer: UInt32 { return aminaPeer }
    var firstKey: String { return bilalKey }
    var firstPeer: UInt32 { return bilalPeer }
    var secondKey: String { return yusufKey }
    var secondPeer: UInt32 { return yusufPeer }
}
