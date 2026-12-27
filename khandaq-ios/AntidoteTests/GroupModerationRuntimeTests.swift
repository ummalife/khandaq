// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md sections 3 to 6 and 8): a group's moderation on a device
 (OCTGroupModerations), with toxcore, the clock and the rows of the profile played here (ModerationWorld): a manager's
 entries taken one by one and an ordinary member's dropped, what a deletion or a purge takes from the rows at the moment
 of the action and any other way, the entries kept in a row of the profile, the state that goes to a peer that joins,
 the asks of a joiner and the answers of a manager with their pace, a banned peer that joins, a manager's action here
 with the removal of its ban as a step of its own, our own device banned or removed, the entries gone with their group,
 and the ban list. As Android's GroupModerationTest.
 */
final class GroupModerationRuntimeTests: XCTestCase {
    static let group = "5A6B7C8D9E0F5A6B7C8D9E0F5A6B7C8D9E0F5A6B7C8D9E0F5A6B7C8D9E0F5A6B"
    static let nowMs: Int64 = 1_765_843_200_000
    static let founder = String(repeating: "1", count: 64)
    static let moderator = String(repeating: "3", count: 64)
    static let moderator2 = String(repeating: "4", count: 64)
    static let user = String(repeating: "6", count: 64)
    static let user2 = String(repeating: "7", count: 64)
    static let newcomer = String(repeating: "8", count: 64)
    /// Our own key in the group, with letters.
    static let selfKey = String(repeating: "ABCDEF0123456789", count: 4)

    private var tox = ModerationWorld()
    private var moderation: OCTGroupModerations!

    override func setUp() {
        super.setUp()
        tox = ModerationWorld()
        moderation = ModerationClasses.runtime.init(platform: tox)
        tox.moderation = moderation
    }

    override func tearDown() {
        moderation = nil
        super.tearDown()
    }

    // MARK: - What comes (rules 14, 15 and 20)

    func testAManagersChangeIsHeldAppliedAtItsMomentAndPassedOnByNobody() {
        tox.peer(1, Self.moderator, .moderator)
        tox.peer(2, Self.user, .user)
        let deletion = ModerationClasses.entry.deletionOfText(key: key(Self.user), at: nowS, textId: 5)
        let purge = ModerationClasses.entry.purge(key: key(Self.user), at: nowS)
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [deletion, purge]))

        XCTAssertEqual(moderation.held(chatId: Self.group), sorted([deletion, purge]))
        XCTAssertEqual(tox.applied, ["deletion 6666 moment", "purge 6666 moment"])
        XCTAssertEqual(tox.changed, [Self.group])
        XCTAssertTrue(tox.sent.isEmpty, "a member passes nothing on (rule 15)")

        // The same again changes nothing and takes nothing twice.
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [deletion, purge]))
        XCTAssertEqual(tox.applied.count, 2)
        XCTAssertEqual(tox.changed.count, 1)

        // Taken another way (an answer, no bit 0), a purge takes what is up to its time (rule 31).
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagLast,
                                                         entries: [ModerationClasses.entry.purge(key: key(Self.user2), at: nowS)]))
        XCTAssertEqual(tox.applied.dropFirst(2).first, "purge 7777 late")
        // A ban takes nothing from the rows (rule 32).
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange,
                                                         entries: [ModerationClasses.entry.ban(key: key(Self.user2), at: nowS)]))
        XCTAssertEqual(tox.applied.count, 3)
        XCTAssertEqual(moderation.held(chatId: Self.group).count, 4)
        XCTAssertEqual(tox.changed.count, 3)
        XCTAssertTrue(moderation.isBanned(key: Self.user2, chatId: Self.group))
        XCTAssertTrue(tox.left.isEmpty)
    }

    func testAnOrdinaryMembersEntriesAreDroppedAndEachEntryIsCheckedByItself() {
        tox.peer(2, Self.user, .user)
        receive(2, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange,
                                                         entries: [ModerationClasses.entry.ban(key: key(Self.user2), at: nowS)]))
        XCTAssertTrue(moderation.held(chatId: Self.group).isEmpty, "an ordinary member's are dropped (rule 14)")
        XCTAssertTrue(tox.changed.isEmpty)

        tox.peer(1, Self.moderator, .moderator)
        tox.peer(3, Self.moderator2, .moderator)
        tox.peer(9, Self.founder, .founder)
        // Not listed now, kept as a moderator (rule 1).
        tox.kept[Self.user2] = .moderator
        let good = ModerationClasses.entry.ban(key: key(Self.user), at: nowS)
        var packet = ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [
            ModerationClasses.entry.ban(key: key(Self.moderator), at: nowS),
            ModerationClasses.entry.ban(key: key(Self.founder), at: nowS),
            ModerationClasses.entry.ban(key: key(Self.moderator2), at: nowS),
            ModerationClasses.entry.ban(key: key(Self.user2), at: nowS),
            ModerationClasses.entry.ban(key: key(Self.newcomer), at: nowS + kOCTGroupModerationClockSlackSeconds + 1),
            ModerationClasses.entry.ban(key: key(Self.newcomer), at: nowS),
            good,
        ])
        // The sixth of a later version: its kind is 5.
        packet[Int(kOCTGroupModerationEntriesHeadLength) + 5 * Int(kOCTGroupModerationEntryLength)] = 5
        receive(1, packet)
        XCTAssertEqual(moderation.held(chatId: Self.group), [good],
                       "the sender's own key, the founder, a moderator by a moderator, one too far ahead and one of a later version are passed over")
        XCTAssertTrue(moderation.isBanned(key: Self.user, chatId: Self.group))
        XCTAssertTrue(moderation.isBanned(key: Self.user.lowercased(), chatId: Self.group.lowercased()))
        XCTAssertFalse(moderation.isBanned(key: Self.moderator2, chatId: Self.group))
        XCTAssertFalse(moderation.isBanned(key: "not a key", chatId: Self.group))
        XCTAssertFalse(moderation.isBanned(key: Self.user, chatId: nil))

        // The founder bans a moderator.
        receive(9, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange,
                                                         entries: [ModerationClasses.entry.ban(key: key(Self.moderator2), at: nowS)]))
        XCTAssertTrue(moderation.isBanned(key: Self.moderator2, chatId: Self.group))

        // A packet of another length is dropped by its bytes, whole.
        var longer = ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange,
                                                           entries: [ModerationClasses.entry.ban(key: key(Self.newcomer), at: nowS)])
        longer.append(0)
        receive(1, longer)
        XCTAssertFalse(moderation.isBanned(key: Self.newcomer, chatId: Self.group))
    }

    /// Rule 73: the entries of a group are one row of the profile, `kqmod_` and the chat id in upper case, the entries'
    /// bytes in Base64; an entry that does not read, a tail shorter than an entry and a row that is no Base64 are passed
    /// over.
    func testEntriesStayWithTheProfileAndADamagedRowReadsAsWhatOfItIsWhole() throws {
        tox.peer(1, Self.moderator, .moderator)
        let ban = ModerationClasses.entry.ban(key: key(Self.user), at: nowS)
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [ban]))
        XCTAssertEqual(ModerationClasses.runtime.init(platform: tox).held(chatId: Self.group), [ban], "after a start")
        XCTAssertEqual(ModerationClasses.runtime.init(platform: tox).held(chatId: Self.group.lowercased()), [ban])
        XCTAssertEqual(Array(tox.rows.keys), [rowKey])

        let kept = try XCTUnwrap(tox.rows[rowKey])
        XCTAssertEqual(Data(base64Encoded: kept), ban.bytes, "the row is the entry's 74 bytes")
        let purge = ModerationClasses.entry.purge(key: key(Self.user2), at: nowS - 5)
        var unreadable = ModerationClasses.entry.ban(key: key(Self.user2), at: nowS).bytes
        unreadable[0] = 9
        tox.rows[rowKey] = (ban.bytes + unreadable + purge.bytes + Data(count: 10)).base64EncodedString()
        XCTAssertEqual(ModerationClasses.runtime.init(platform: tox).held(chatId: Self.group), sorted([ban, purge]),
                       "an entry that does not read and a tail shorter than an entry are passed over")
        tox.rows[rowKey] = "not what was written"
        XCTAssertTrue(ModerationClasses.runtime.init(platform: tox).held(chatId: Self.group).isEmpty)

        // A group whose id is no chat id keeps nothing.
        tox.rows = [:]
        tox.chatId = "../x"
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [ban]))
        XCTAssertTrue(tox.rows.isEmpty)
    }

    // MARK: - A peer that joins (rules 24, 26 and 28)

    func testAPeerThatJoinsGetsTheState5To11SLaterFromAManagerThatHoldsAnEntry() {
        holdHere([ModerationClasses.entry.ban(key: key(Self.user2), at: nowS - 100)])
        tox.selfRole = .moderator
        tox.randomValue = 3250
        tox.peer(5, Self.newcomer, .user)

        moderation.peerJoined(groupNumber: ModerationWorld.number, peerId: 5)
        tox.advance(8_249)
        XCTAssertTrue(tox.sent.isEmpty)
        tox.advance(1)
        XCTAssertEqual(tox.sentNames, ["to 5 state 1"])
        XCTAssertEqual(tox.randomBounds, [6_001])
        let state = ModerationClasses.rules.readState(went(0)?.packet ?? Data())
        XCTAssertEqual(state.digest, ModerationClasses.rules.digest(moderation.held(chatId: Self.group)))
        tox.advance(60_000)
        XCTAssertEqual(tox.sent.count, 1, "once")
    }

    func testNoStateFromAMemberNorToAnObserverNorToAPeerGoneNorWithoutAnEntry() {
        holdHere([ModerationClasses.entry.ban(key: key(Self.user2), at: nowS - 100)])
        tox.peer(5, Self.newcomer, .user)
        moderation.peerJoined(groupNumber: ModerationWorld.number, peerId: 5)
        tox.advance(20_000)
        XCTAssertTrue(tox.sent.isEmpty, "an ordinary member sends none")

        tox.selfRole = .founder
        tox.peer(6, Self.user, .observer)
        moderation.peerJoined(groupNumber: ModerationWorld.number, peerId: 6)
        tox.advance(20_000)
        XCTAssertTrue(tox.sent.isEmpty, "an observer gets none (rule 26)")

        moderation.peerJoined(groupNumber: ModerationWorld.number, peerId: 5)
        tox.gone(5)
        tox.advance(20_000)
        XCTAssertTrue(tox.sent.isEmpty, "gone before it went")

        holdHere([])
        tox.peer(5, Self.newcomer, .user)
        moderation.peerJoined(groupNumber: ModerationWorld.number, peerId: 5)
        tox.advance(20_000)
        XCTAssertTrue(tox.sent.isEmpty, "no entry held: nothing")
    }

    func testAPeerMadeMemberGetsTheStateAsAtAJoinAndIsNotRemovedByIt() {
        holdHere([ModerationClasses.entry.ban(key: key(Self.user), at: nowS - 100)])
        tox.selfRole = .moderator
        tox.peer(6, Self.user, .user)
        moderation.madeMember(groupNumber: ModerationWorld.number, peerId: 6)
        tox.advance(4_999)
        XCTAssertTrue(tox.sent.isEmpty)
        tox.advance(1)
        XCTAssertEqual(tox.sentNames, ["to 6 state 1"])
        tox.advance(20_000)
        XCTAssertTrue(tox.removed.isEmpty, "only a join removes a banned peer (rule 28)")
    }

    func testABannedPeerThatJoinsGetsItsBanAtOnceAndAgainRightBeforeItsRemoval() {
        let ban = ModerationClasses.entry.ban(key: key(Self.user), at: nowS - 500)
        holdHere([ban])
        tox.selfRole = .founder
        tox.peer(5, Self.user, .user)

        moderation.peerJoined(groupNumber: ModerationWorld.number, peerId: 5)
        XCTAssertEqual(tox.sentNames, ["to 5 entries 1"])
        XCTAssertEqual(went(0)?.entries, [ban])
        tox.advance(2_999)
        XCTAssertTrue(tox.removed.isEmpty)
        tox.advance(1)
        XCTAssertEqual(tox.events, ["to 5 entries 1", "to 5 entries 1", "removed 5"], "the founder: 3 s after the join")
        tox.advance(20_000)
        XCTAssertEqual(tox.events.count, 3, "nothing after the removal")

        // A moderator: 5 + random(0..4) s after the join. An observer banned is removed too.
        tox.selfRole = .moderator
        tox.randomValue = 2500
        tox.events.removeAll()
        tox.peer(6, Self.user, .observer)
        moderation.peerJoined(groupNumber: ModerationWorld.number, peerId: 6)
        tox.advance(7_499)
        XCTAssertEqual(tox.events, ["to 6 entries 1"])
        tox.advance(1)
        XCTAssertEqual(tox.events, ["to 6 entries 1", "to 6 entries 1", "removed 6"])
    }

    func testABannedModeratorOrAPeerGoneOrAManagerNoLongerOneRemovesNobody() {
        holdHere([ModerationClasses.entry.ban(key: key(Self.moderator2), at: nowS - 500)])
        tox.selfRole = .founder
        tox.peer(3, Self.moderator2, .moderator)
        moderation.peerJoined(groupNumber: ModerationWorld.number, peerId: 3)
        tox.advance(20_000)
        XCTAssertTrue(tox.removed.isEmpty, "a moderator is not removed at a join")
        XCTAssertEqual(tox.sentNames, ["to 3 state 1"], "it gets the state")

        holdHere([ModerationClasses.entry.ban(key: key(Self.user), at: nowS - 500)])
        tox.peer(5, Self.user, .user)
        moderation.peerJoined(groupNumber: ModerationWorld.number, peerId: 5)
        tox.gone(5)
        tox.advance(20_000)
        XCTAssertEqual(tox.events, ["to 5 entries 1"])

        holdHere([ModerationClasses.entry.ban(key: key(Self.user), at: nowS - 500)])
        tox.peer(5, Self.user, .user)
        moderation.peerJoined(groupNumber: ModerationWorld.number, peerId: 5)
        tox.selfRole = .user
        tox.advance(20_000)
        XCTAssertEqual(tox.events, ["to 5 entries 1"])
    }

    // MARK: - The asks of a joiner and the answers (rules 25 and 27)

    func testAStateThatDiffersIsAskedForAndTheAnswerIsTakenAsItComes() {
        tox.peer(1, Self.moderator, .moderator)
        tox.peer(9, Self.founder, .founder)
        let theirs = sorted([ModerationClasses.entry.ban(key: key(Self.user), at: nowS - 50),
                             ModerationClasses.entry.purge(key: key(Self.user2), at: nowS - 40)])
        let digest = ModerationClasses.rules.digest(theirs)
        receive(1, ModerationClasses.rules.statePacket(kind: OCTGroupModerationStateKind.state.rawValue, count: 2, digest: digest))
        XCTAssertEqual(tox.sentNames, ["to 1 ask 0"])
        XCTAssertEqual(ModerationClasses.rules.readState(went(0)?.packet ?? Data()).digest, ModerationClasses.rules.digest([]))

        // Another manager's state while the ask waits: no second ask.
        receive(9, ModerationClasses.rules.statePacket(kind: OCTGroupModerationStateKind.state.rawValue, count: 2, digest: digest))
        XCTAssertEqual(tox.sent.count, 1)

        // The answer, part by part, each taken as it comes.
        receive(1, ModerationClasses.rules.entriesPacket(flags: 0, entries: [theirs[0]]))
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagLast, entries: [theirs[1]]))
        XCTAssertEqual(moderation.held(chatId: Self.group), theirs)
        XCTAssertEqual(tox.applied, ["purge 7777 late"])
        // The founder's state is what is held now: nobody else is asked.
        tox.advance(30_000)
        XCTAssertEqual(tox.sent.count, 1)

        // An ordinary member's state is dropped (rule 21).
        tox.peer(2, Self.user, .user)
        receive(2, ModerationClasses.rules.statePacket(kind: OCTGroupModerationStateKind.state.rawValue, count: 5, digest: Data(count: 32)))
        XCTAssertEqual(tox.sent.count, 1)
    }

    /// Rule 25: the packet with bit 1 of the manager asked ends its ask, and the next manager whose state still differs
    /// from what is held then is asked at once, not after the wait of 10 s; bit 1 from another ends nothing.
    func testTheEndOfAnAnswerAsksTheNextManagerWhoseStateStillDiffersAtOnce() {
        tox.peer(1, Self.moderator, .moderator)
        tox.peer(9, Self.founder, .founder)
        let first = [ModerationClasses.entry.ban(key: key(Self.user), at: nowS - 50)]
        let more = sorted(first + [ModerationClasses.entry.purge(key: key(Self.user2), at: nowS - 40)])
        receive(1, ModerationClasses.rules.statePacket(kind: OCTGroupModerationStateKind.state.rawValue, count: 1,
                                                       digest: ModerationClasses.rules.digest(first)))
        receive(9, ModerationClasses.rules.statePacket(kind: OCTGroupModerationStateKind.state.rawValue, count: 2,
                                                       digest: ModerationClasses.rules.digest(more)))
        XCTAssertEqual(tox.sentNames, ["to 1 ask 0"])

        receive(9, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagLast, entries: []))
        XCTAssertEqual(tox.sentNames, ["to 1 ask 0"], "bit 1 of a manager not asked")

        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagLast, entries: first))
        XCTAssertEqual(moderation.held(chatId: Self.group), first)
        XCTAssertEqual(tox.sentNames, ["to 1 ask 0", "to 9 ask 1"], "at once, with what is held now")
    }

    func testAnAskWaits10SAndAJoinOfOurOwnAsksAtMostThreeTimes() {
        tox.peer(1, Self.moderator, .moderator)
        tox.peer(3, Self.moderator2, .moderator)
        tox.peer(9, Self.founder, .founder)
        tox.peer(4, Self.user2, .moderator)
        let other = Data(repeating: 7, count: 32)
        for id: UInt32 in [1, 3, 9, 4] {
            receive(id, ModerationClasses.rules.statePacket(kind: OCTGroupModerationStateKind.state.rawValue, count: 1, digest: other))
        }
        XCTAssertEqual(tox.sentNames, ["to 1 ask 0"])
        tox.advance(9_999)
        XCTAssertEqual(tox.sent.count, 1)
        tox.advance(1)
        XCTAssertEqual(tox.sentNames, ["to 1 ask 0", "to 3 ask 0"])
        tox.advance(10_000)
        XCTAssertEqual(tox.sentNames, ["to 1 ask 0", "to 3 ask 0", "to 9 ask 0"])
        tox.advance(60_000)
        XCTAssertEqual(tox.sent.count, 3, "three asks for a join of our own")

        // A join of our own: three again, for the states that come after it.
        moderation.selfJoined(groupNumber: ModerationWorld.number)
        receive(4, ModerationClasses.rules.statePacket(kind: OCTGroupModerationStateKind.state.rawValue, count: 1, digest: other))
        XCTAssertEqual(tox.sentNames.count, 4)
        XCTAssertEqual(tox.sentNames.last, "to 4 ask 0")

        // An observer never asks (rule 26).
        tox.selfRole = .observer
        moderation.selfJoined(groupNumber: ModerationWorld.number)
        tox.clearSent()
        receive(1, ModerationClasses.rules.statePacket(kind: OCTGroupModerationStateKind.state.rawValue, count: 1, digest: other))
        tox.advance(30_000)
        XCTAssertTrue(tox.sent.isEmpty)
    }

    func testAManagerAnswersWithEveryEntry18ToAPacketTheLastWithBit1() {
        let held = (1...20).map { ModerationClasses.entry.deletionOfText(key: key(Self.user), at: nowS - UInt64($0), textId: UInt32($0)) }
        holdHere(held)
        tox.selfRole = .moderator
        tox.peer(5, Self.newcomer, .user)
        receive(5, ModerationClasses.rules.statePacket(kind: OCTGroupModerationStateKind.ask.rawValue, count: 0,
                                                       digest: ModerationClasses.rules.digest([])))
        XCTAssertEqual(tox.sentNames, ["to 5 entries 18", "to 5 entries 2 last"])
        XCTAssertEqual((went(0)?.entries ?? []) + (went(1)?.entries ?? []), sorted(held), "in ascending order of their bytes")

        // With none held, one packet with no entry and bit 1.
        holdHere([])
        tox.peer(6, Self.user2, .user)
        receive(6, ModerationClasses.rules.statePacket(kind: OCTGroupModerationStateKind.ask.rawValue, count: 3,
                                                       digest: Data(repeating: 7, count: 32)))
        XCTAssertEqual(tox.sentNames, ["to 6 entries 0 last"])
    }

    func testAnswersArePacedByPeerAndByGroupAndAMemberNeverAnswers() {
        let one = ModerationClasses.entry.ban(key: key(Self.user), at: nowS - 10)
        holdHere([one])
        tox.selfRole = .moderator
        let empty = ModerationClasses.rules.digest([])
        for id: UInt32 in 10...22 {
            tox.peer(id, String(format: "%064X", id), .user)
        }
        let ask = OCTGroupModerationStateKind.ask.rawValue
        receive(10, ModerationClasses.rules.statePacket(kind: ask, count: 0, digest: empty))
        receive(10, ModerationClasses.rules.statePacket(kind: ask, count: 0, digest: empty))
        XCTAssertEqual(tox.sent.count, 1, "one ask of a peer in 60 s")
        receive(11, ModerationClasses.rules.statePacket(kind: ask, count: 1, digest: ModerationClasses.rules.digest([one])))
        XCTAssertEqual(tox.sent.count, 1, "one that holds what we hold: none, and not counted")
        for id: UInt32 in 12...20 {
            receive(id, ModerationClasses.rules.statePacket(kind: ask, count: 0, digest: empty))
        }
        XCTAssertEqual(tox.sent.count, 10)
        receive(21, ModerationClasses.rules.statePacket(kind: ask, count: 0, digest: empty))
        XCTAssertEqual(tox.sent.count, 10, "ten of a group in 60 s")
        tox.advance(60_000)
        receive(21, ModerationClasses.rules.statePacket(kind: ask, count: 0, digest: empty))
        XCTAssertEqual(tox.sent.count, 11)

        tox.selfRole = .user
        receive(22, ModerationClasses.rules.statePacket(kind: ask, count: 0, digest: empty))
        XCTAssertEqual(tox.sent.count, 11, "a member never answers")
    }

    // MARK: - An action made here (rules 1, 3, 8, 13, 23 and 43)

    func testOurActionIsHeldAppliedAndSentToTheGroup18ToAPacketThenABanRemoves() {
        tox.selfRole = .moderator
        tox.peer(2, Self.user, .user)
        let action = ModerationClasses.action.init()
        for i: UInt32 in 1...20 {
            action.deleteText(author: Self.user, textId: i)
        }
        action.purge(author: Self.user).ban(author: Self.user)
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: action), .done)

        // The entries alone: the removal of the ban is a step of its own, after ours by 01 42 (rule 8, step 3).
        XCTAssertEqual(tox.events, ["group entries 18 change", "group entries 4 change"])
        let sent = (went(0)?.entries ?? []) + (went(1)?.entries ?? [])
        XCTAssertEqual(sent.count, 22)
        if sent.count == 22 {
            for i in 0..<20 {
                XCTAssertEqual(sent[i].kind, .deletion)
                XCTAssertEqual(sent[i].textId, UInt32(i + 1))
            }
            XCTAssertEqual(sent[20].kind, .purge, "the deletions, Delete all from, then the ban")
            XCTAssertEqual(sent[21].kind, .ban)
        }
        for entry in sent {
            XCTAssertEqual(entry.keyHex, Self.user)
            XCTAssertEqual(entry.at, nowS)
        }
        XCTAssertEqual(moderation.held(chatId: Self.group).count, 22)
        XCTAssertEqual(ModerationClasses.runtime.init(platform: tox).held(chatId: Self.group), moderation.held(chatId: Self.group),
                       "kept with the profile (rule 73)")
        // What the deletions and the purge take from the rows here goes right after the action, not in it.
        XCTAssertTrue(tox.applied.isEmpty)
        tox.advance(0)
        XCTAssertEqual(tox.applied.count, 21)
        for applied in tox.applied {
            XCTAssertTrue(applied.hasSuffix(" moment"), applied)
        }
        XCTAssertTrue(moderation.isBanned(key: Self.user, chatId: Self.group))
        XCTAssertEqual(tox.changed, [Self.group])
        moderation.removeBanned(chatId: Self.group, action: action)
        XCTAssertEqual(tox.events, ["group entries 18 change", "group entries 4 change", "removed 2"])

        // Made again in the same second: a deletion held already goes no more.
        tox.events.removeAll()
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().deleteText(author: Self.user, textId: 1)),
                       .done)
        XCTAssertTrue(tox.events.isEmpty)
        XCTAssertEqual(tox.changed.count, 1)
    }

    func testOurActionIsRefusedWhileItMayNotBeMade() {
        tox.peer(3, Self.moderator2, .moderator)
        tox.peer(2, Self.user, .user)
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().ban(author: Self.user)), .notAllowed,
                       "a member")
        tox.selfRole = .moderator
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().ban(author: Self.moderator2)), .notAllowed,
                       "a moderator by a moderator")
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().ban(author: Self.selfKey.lowercased())),
                       .notAllowed, "ourselves")
        tox.kept[Self.user2] = .moderator
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().ban(author: Self.user2)), .notAllowed,
                       "not listed, kept as a moderator")
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init()), .notAllowed, "nothing to do")
        XCTAssertEqual(moderation.moderate(chatId: "not a group", action: ModerationClasses.action.init().ban(author: Self.user)), .notAllowed,
                       "not a group")
        tox.connected = false
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().ban(author: Self.user)), .notConnected)
        tox.connected = true
        tox.chatId = Self.newcomer
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().ban(author: Self.user)), .notAllowed,
                       "a group that we left")
        tox.chatId = Self.group
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().deleteFile(author: Self.user, fileId: Data(count: 31))),
                       .failed, "a file id of another length")
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().deleteText(author: Self.user, textId: 0)),
                       .failed, "a text of id 0")
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().ban(author: "not a key")), .failed,
                       "a key that is no key")
        XCTAssertTrue(tox.events.isEmpty)
        XCTAssertTrue(moderation.held(chatId: Self.group).isEmpty)
        XCTAssertTrue(tox.rows.isEmpty)

        // The founder bans a moderator, who is removed in the step of its own; one who is not online is banned alone.
        tox.selfRole = .founder
        let moderator = ModerationClasses.action.init().ban(author: Self.moderator2)
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: moderator), .done)
        XCTAssertTrue(tox.removed.isEmpty)
        moderation.removeBanned(chatId: Self.group, action: moderator)
        XCTAssertEqual(tox.removed, ["3"])
        let away = ModerationClasses.action.init().ban(author: Self.newcomer)
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: away), .done)
        moderation.removeBanned(chatId: Self.group, action: away)
        XCTAssertEqual(tox.removed.count, 1)
        XCTAssertTrue(moderation.isBanned(key: Self.newcomer, chatId: Self.group))
    }

    /// Rule 8, step 3, a step of its own after the entries and ours: a ban among the action's removes its member while
    /// the ban is held and toxcore lists them, and nothing else removes anyone.
    func testTheRemovalOfABanIsAStepOfItsOwnWhileTheBanIsHeldAndToxcoreListsThem() {
        tox.selfRole = .moderator
        tox.peer(2, Self.user, .user)
        tox.peer(4, Self.user2, .user)
        let ban = ModerationClasses.action.init().deleteText(author: Self.user, textId: 7).ban(author: Self.user)
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ban), .done)
        XCTAssertEqual(tox.events, ["group entries 2 change"], "the entries alone")

        moderation.removeBanned(chatId: Self.group, action: ban)
        XCTAssertEqual(tox.events, ["group entries 2 change", "removed 2"])
        moderation.removeBanned(chatId: Self.group, action: ban)
        XCTAssertEqual(tox.removed, ["2"], "no longer listed")

        // No ban among them: a deletion, Delete all from, an unban.
        let none = ModerationClasses.action.init().deleteText(author: Self.user2, textId: 8).purge(author: Self.user2)
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: none), .done)
        moderation.removeBanned(chatId: Self.group, action: none)
        moderation.removeBanned(chatId: Self.group, action: ModerationClasses.action.init().unban(author: Self.user2))
        XCTAssertEqual(tox.removed.count, 1)

        // A ban lifted meanwhile, and one of a group that is not held, remove nobody.
        let ban2 = ModerationClasses.action.init().ban(author: Self.user2)
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ban2), .done)
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().unban(author: Self.user2)), .done)
        moderation.removeBanned(chatId: Self.group, action: ban2)
        XCTAssertEqual(tox.removed.count, 1)
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ban2), .done)
        moderation.removeBanned(chatId: "not a group", action: ban2)
        moderation.removeBanned(chatId: nil, action: ban2)
        tox.chatId = Self.newcomer
        moderation.removeBanned(chatId: Self.group, action: ban2)
        tox.chatId = Self.group
        XCTAssertEqual(tox.removed.count, 1)
        // Nor an action with no ban, of a member banned already.
        moderation.removeBanned(chatId: Self.group, action: none)
        XCTAssertEqual(tox.removed.count, 1)
        moderation.removeBanned(chatId: Self.group, action: ban2)
        XCTAssertEqual(tox.removed, ["2", "4"])
    }

    /// Rule 8, step 3: a removal that toxcore refuses is said in the log alone. The ban holds, nothing else goes and
    /// nothing here changes, and the next step 3 asks toxcore again.
    func testARemovalThatToxcoreRefusesLeavesTheBanAsItIsAndTheNextStepAsksAgain() {
        tox.selfRole = .moderator
        tox.peer(2, Self.user, .user)
        tox.removes = false
        let ban = ModerationClasses.action.init().ban(author: Self.user)
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ban), .done)
        moderation.removeBanned(chatId: Self.group, action: ban)
        XCTAssertEqual(tox.events, ["group entries 1 change", "not removed 2"])
        XCTAssertTrue(tox.removed.isEmpty)
        XCTAssertTrue(moderation.isBanned(key: Self.user, chatId: Self.group))
        XCTAssertEqual(moderation.held(chatId: Self.group).count, 1)
        XCTAssertEqual(tox.changed, [Self.group], "a refusal changes nothing here")

        tox.removes = true
        moderation.removeBanned(chatId: Self.group, action: ban)
        XCTAssertEqual(tox.events, ["group entries 1 change", "not removed 2", "removed 2"])
        XCTAssertEqual(tox.removed, ["2"])
    }

    func testAnUnbanMadeOnAClockBehindIsNewerThanTheBanHeld() throws {
        tox.peer(9, Self.founder, .founder)
        let banAt = nowS + 200
        receive(9, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange,
                                                         entries: [ModerationClasses.entry.ban(key: key(Self.user), at: banAt)]))
        XCTAssertTrue(moderation.isBanned(key: Self.user, chatId: Self.group))

        tox.selfRole = .moderator
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().unban(author: Self.user)), .done)
        XCTAssertFalse(moderation.isBanned(key: Self.user, chatId: Self.group))
        let unban = try XCTUnwrap(tox.sent.last?.entries.first)
        XCTAssertEqual(unban.kind, .unban)
        XCTAssertEqual(unban.at, banAt + 1, "after the ban held (rule 13)")

        // Delete all from twice in one second: the second is after the first.
        moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().purge(author: Self.user))
        moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().purge(author: Self.user))
        XCTAssertEqual(tox.sent.last?.entries.first?.at, nowS + 1)
    }

    /// docs/NETWORK.md rule 74: a ban of another member's key that comes to hold here, taken from a manager or made by
    /// our action, is told to the device, which forgets when it first saw the key. A deletion, Delete all from, an
    /// unban, a ban held already and a ban of our own key are not.
    func testABanThatComesToHoldIsToldAndNothingElseIs() {
        tox.peer(1, Self.moderator, .moderator)
        tox.peer(2, Self.user, .user)
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [
            ModerationClasses.entry.deletionOfText(key: key(Self.user), at: nowS, textId: 5),
            ModerationClasses.entry.purge(key: key(Self.user), at: nowS),
        ]))
        XCTAssertEqual(tox.bansHeld, [])
        // Taken from a manager, as at a join: with an answer's bit too.
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagLast,
                                                         entries: [ModerationClasses.entry.ban(key: key(Self.user2), at: nowS)]))
        XCTAssertEqual(tox.bansHeld, ["7777 " + Self.group])
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange,
                                                         entries: [ModerationClasses.entry.ban(key: key(Self.user2), at: nowS)]))
        XCTAssertEqual(tox.bansHeld.count, 1, "a ban held already")

        // Our action: the ban it makes, not its deletion nor the unban after it.
        tox.selfRole = .moderator
        let ban = ModerationClasses.action.init().deleteText(author: Self.user, textId: 7).ban(author: Self.user)
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ban), .done)
        XCTAssertEqual(tox.bansHeld, ["7777 " + Self.group, "6666 " + Self.group])
        XCTAssertEqual(moderation.moderate(chatId: Self.group, action: ModerationClasses.action.init().unban(author: Self.user)),
                       .done)
        XCTAssertEqual(tox.bansHeld.count, 2)

        // A ban of our own key leaves the group, and is not one of another member.
        tox.selfRole = .user
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange,
                                                         entries: [ModerationClasses.entry.ban(key: key(Self.selfKey), at: nowS)]))
        XCTAssertEqual(tox.left, [Self.group + " banned"])
        XCTAssertEqual(tox.bansHeld.count, 2)
    }

    // MARK: - Our own device (rules 39 to 41)

    func testABanOfOurOwnKeyLeavesTheGroupWithItsLineAndRefusesAJoin() {
        tox.peer(1, Self.moderator, .moderator)
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange,
                                                         entries: [ModerationClasses.entry.ban(key: key(Self.selfKey), at: nowS)]))
        XCTAssertEqual(tox.left, [Self.group + " banned"], "the line kept before the leave")
        XCTAssertEqual(moderation.line(chatId: Self.group), kOCTGroupModerationLineBanned)
        XCTAssertTrue(moderation.refusesJoin(chatId: Self.group))
        XCTAssertTrue(moderation.refusesJoin(chatId: Self.group.lowercased()))
        XCTAssertEqual(tox.changed, [Self.group])

        moderation.forget(chatId: Self.group)
        XCTAssertTrue(moderation.held(chatId: Self.group).isEmpty)
        XCTAssertTrue(tox.rows.isEmpty)
    }

    func testABanOfOurKeyThatRule14DoesNotTakeLeavesNothing() {
        tox.selfRole = .moderator
        tox.peer(1, Self.moderator, .moderator)
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange,
                                                         entries: [ModerationClasses.entry.ban(key: key(Self.selfKey), at: nowS)]))
        tox.selfRole = .founder
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange,
                                                         entries: [ModerationClasses.entry.ban(key: key(Self.selfKey), at: nowS)]))
        XCTAssertTrue(tox.left.isEmpty)
        XCTAssertNil(moderation.line(chatId: Self.group))
        XCTAssertTrue(moderation.held(chatId: Self.group).isEmpty)
    }

    func testARemovalOfOurselvesLeavesTheGroupWithItsLineAndAJoinIsAllowed() {
        moderation.removed(groupNumber: ModerationWorld.number)
        XCTAssertEqual(tox.left, [Self.group + " removed"])
        XCTAssertEqual(moderation.line(chatId: Self.group), kOCTGroupModerationLineRemoved)
        XCTAssertFalse(moderation.refusesJoin(chatId: Self.group))
        XCTAssertEqual(tox.changed, [Self.group])

        // A line that is neither is none.
        tox.outLines[Self.group] = "gone"
        XCTAssertNil(moderation.line(chatId: Self.group))
        XCTAssertFalse(moderation.refusesJoin(chatId: Self.group))

        // A group that toxcore does not know: nothing.
        moderation.removed(groupNumber: 99)
        XCTAssertEqual(tox.left.count, 1)
    }

    // MARK: - Gone (rule 74)

    func testAGroupGoneTakesItsEntries() {
        tox.peer(1, Self.moderator, .moderator)
        receive(1, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange,
                                                         entries: [ModerationClasses.entry.ban(key: key(Self.user), at: nowS)]))
        moderation.removed(groupNumber: ModerationWorld.number)
        let changes = tox.changed.count
        moderation.forget(chatId: Self.group.lowercased())
        XCTAssertTrue(moderation.held(chatId: Self.group).isEmpty)
        XCTAssertTrue(tox.rows.isEmpty)
        XCTAssertTrue(ModerationClasses.runtime.init(platform: tox).held(chatId: Self.group).isEmpty)
        XCTAssertEqual(tox.changed.count, changes + 1, "said once more")
        XCTAssertEqual(tox.changed.last, Self.group)
    }

    // MARK: - The ban list (rule 44)

    func testKhandaqCommunityIsModeratedAsAnyGroupAndTheBanListIsTheNewestFirst() {
        tox.chatId = kOCTNewMemberHistoryCommunityChatIdHex.lowercased()
        tox.peer(9, Self.founder, .founder)
        receive(9, ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [
            ModerationClasses.entry.ban(key: key(Self.newcomer), at: nowS - 10),
            ModerationClasses.entry.ban(key: key(Self.user2), at: nowS),
            ModerationClasses.entry.ban(key: key(Self.user), at: nowS - 10),
            ModerationClasses.entry.unban(key: key(Self.moderator), at: nowS),
        ]))
        XCTAssertEqual(moderation.bans(chatId: kOCTNewMemberHistoryCommunityChatIdHex).map { $0.keyHex },
                       [Self.user2, Self.user, Self.newcomer], "the newest first, of two at one second the smaller key first")
        XCTAssertTrue(moderation.bans(chatId: "not a group").isEmpty)
        XCTAssertTrue(moderation.bans(chatId: nil).isEmpty)
    }

    // MARK: - The test's world

    private var nowS: UInt64 {
        return UInt64(tox.now / 1000)
    }

    private var rowKey: String {
        return ModerationClasses.runtime.rowPrefix() + Self.group
    }

    private func key(_ hex: String) -> Data {
        return OCTNewMemberHistory.data(hex: hex) ?? Data()
    }

    private func sorted(_ entries: [OCTGroupModerationEntry]) -> [OCTGroupModerationEntry] {
        return entries.sorted { $0.compare($1) == .orderedAscending }
    }

    /// The packet that went `index`th; none fails the test, not the run.
    private func went(_ index: Int, file: StaticString = #filePath, line: UInt = #line) -> ModerationWorld.Sent? {
        guard index < tox.sent.count else {
            XCTFail("no packet \(index) went", file: file, line: line)
            return nil
        }
        return tox.sent[index]
    }

    private func receive(_ peerId: UInt32, _ packet: Data, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(ModerationClasses.rules.isModerationPacket(packet), file: file, line: line)
        moderation.packet(packet, groupNumber: ModerationWorld.number, peerId: peerId)
    }

    /// These entries held, as after a start of the app; whatever was due before goes.
    private func holdHere(_ entries: [OCTGroupModerationEntry]) {
        tox.cancelAll()
        tox.clearSent()
        tox.events.removeAll()
        tox.clearRemoved()
        tox.outLines = [:]
        tox.rows = [rowKey: entries.reduce(Data()) { $0 + $1.bytes }.base64EncodedString()]
        moderation = ModerationClasses.runtime.init(platform: tox)
        tox.moderation = moderation
    }
}

/// toxcore, the clock and the rows of the profile of a test: one group, its peers by number.
final class ModerationWorld: NSObject, OCTGroupModerationsPlatform {
    static let number: UInt32 = 7

    struct Sent {
        let to: String
        let packet: Data

        var name: String {
            if packet.count > 7 && packet[packet.startIndex + 7] == kOCTGroupModerationPacketState {
                let read = ModerationClasses.rules.readState(packet)
                XCTAssertFalse(read.dropped)
                return to + (read.kind == OCTGroupModerationStateKind.ask.rawValue ? " ask " : " state ") + "\(read.count)"
            }
            let read = ModerationClasses.rules.readEntries(packet)
            XCTAssertFalse(read.dropped)
            return to + " entries \(read.entries.count)" + (read.change ? " change" : "") + (read.last ? " last" : "")
        }

        var entries: [OCTGroupModerationEntry] {
            return ModerationClasses.rules.readEntries(packet).entries.compactMap { $0.entry }
        }
    }

    private final class Task {
        let at: Int64
        let order: Int
        let run: () -> Void
        var cancelled = false

        init(at: Int64, order: Int, run: @escaping () -> Void) {
            self.at = at
            self.order = order
            self.run = run
        }
    }

    var now = GroupModerationRuntimeTests.nowMs
    var chatId = GroupModerationRuntimeTests.group
    var connected = true
    var selfRole: OCTToxGroupRole = .user
    var randomValue: UInt32 = 0
    /// Whether toxcore removes the member it is asked to remove.
    var removes = true
    var keys: [UInt32: String] = [:]
    var roles: [UInt32: OCTToxGroupRole] = [:]
    /// The roles kept here for keys toxcore does not list (rule 1).
    var kept: [String: OCTToxGroupRole] = [:]
    var rows: [String: String] = [:]
    /// The line kept with each group that we left, by its chat id.
    var outLines: [String: String] = [:]
    weak var moderation: OCTGroupModerations?
    private(set) var sent: [Sent] = []
    /// What went out and whom toxcore removed, in their order.
    var events: [String] = []
    private(set) var removed: [String] = []
    /// What the deletions and the purges took from the rows here: the kind, the first 4 digits of the key, and whether
    /// at the moment of the action.
    private(set) var applied: [String] = []
    private(set) var left: [String] = []
    /// The bans of other members' keys that came to hold here (docs/NETWORK.md rule 74): the first 4 digits of the key
    /// and the group's chat id.
    private(set) var bansHeld: [String] = []
    /// The rows of the profile read, by their keys, in order.
    private(set) var reads: [String] = []
    private(set) var changed: [String] = []
    private(set) var randomBounds: [UInt32] = []
    private var tasks: [Task] = []
    private var order = 0

    var sentNames: [String] {
        return sent.map { $0.name }
    }

    func peer(_ id: UInt32, _ key: String, _ role: OCTToxGroupRole) {
        keys[id] = key
        roles[id] = role
    }

    func gone(_ id: UInt32) {
        keys[id] = nil
        roles[id] = nil
    }

    func clearSent() {
        sent.removeAll()
    }

    func clearRemoved() {
        removed.removeAll()
    }

    func cancelAll() {
        tasks.forEach { $0.cancelled = true }
        tasks.removeAll()
    }

    /// The clock goes on, and what was due runs, in order.
    func advance(_ ms: Int64) {
        let end = now + ms
        while let next = tasks.filter({ !$0.cancelled && $0.at <= end }).min(by: { ($0.at, $0.order) < ($1.at, $1.order) }) {
            tasks.removeAll { $0 === next }
            now = max(now, next.at)
            next.run()
        }
        now = end
    }

    private func record(_ sent: Sent) {
        self.sent.append(sent)
        events.append(sent.name)
    }

    func moderationNowMs() -> Int64 {
        return now
    }

    func moderationRandom(_ bound: UInt32) -> UInt32 {
        randomBounds.append(bound)
        return bound > 0 ? min(randomValue, bound - 1) : 0
    }

    func moderationAfter(_ seconds: TimeInterval, run block: @escaping () -> Void) -> () -> Void {
        let task = Task(at: now + Int64((seconds * 1000).rounded()), order: order, run: block)
        order += 1
        tasks.append(task)
        return { task.cancelled = true }
    }

    func moderationGroupNumber(chatId: String) -> Int64 {
        return self.chatId.caseInsensitiveCompare(chatId) == .orderedSame ? Int64(Self.number) : -1
    }

    func moderationChatId(groupNumber: UInt32) -> String? {
        return groupNumber == Self.number ? chatId : nil
    }

    func moderationConnected(_ groupNumber: UInt32) -> Bool {
        return connected
    }

    func moderationSelfRole(_ groupNumber: UInt32) -> Int {
        return selfRole.rawValue
    }

    func moderationSelfKey(_ groupNumber: UInt32) -> String? {
        return GroupModerationRuntimeTests.selfKey
    }

    func moderationRole(peer: UInt32, group: UInt32) -> Int {
        return roles[peer]?.rawValue ?? kOCTGroupModerationRoleNone
    }

    func moderationKey(peer: UInt32, group: UInt32) -> String? {
        return keys[peer]
    }

    func moderationPeer(key: String, group: UInt32) -> Int64 {
        return keys.first { $0.value.caseInsensitiveCompare(key) == .orderedSame }.map { Int64($0.key) } ?? -2
    }

    func moderationMemberRole(key: String, chatId: String) -> Int {
        if GroupModerationRuntimeTests.selfKey.caseInsensitiveCompare(key) == .orderedSame {
            return selfRole.rawValue
        }
        let peer = moderationPeer(key: key, group: Self.number)
        if peer >= 0 {
            return moderationRole(peer: UInt32(peer), group: Self.number)
        }
        return (kept[key.uppercased()] ?? .user).rawValue
    }

    func moderationSend(group: UInt32, packet: Data) -> Bool {
        record(Sent(to: "group", packet: packet))
        return true
    }

    func moderationSend(peer: UInt32, group: UInt32, packet: Data) -> Bool {
        record(Sent(to: "to \(peer)", packet: packet))
        return true
    }

    func moderationRemove(peer: UInt32, group: UInt32) -> Bool {
        guard removes else {
            events.append("not removed \(peer)")
            return false
        }
        removed.append(String(peer))
        events.append("removed \(peer)")
        gone(peer)
        return true
    }

    func moderationApply(entry: OCTGroupModerationEntry, chatId: String, moment: Bool) {
        let kind = entry.kind == .purge ? "purge" : "deletion"
        applied.append("\(kind) \(entry.keyHex.prefix(4))" + (moment ? " moment" : " late"))
    }

    func moderationLeave(chatId: String) {
        left.append(chatId + " " + (moderation?.line(chatId: chatId) ?? "none"))
    }

    func moderationBanHeld(key: String, chatId: String) {
        bansHeld.append("\(key.prefix(4)) \(chatId)")
    }

    func moderationLine(chatId: String) -> String? {
        return outLines[chatId]
    }

    func moderationKeep(line: String, chatId: String) -> Bool {
        outLines[chatId] = line
        return true
    }

    func moderationValue(key: String) -> String? {
        reads.append(key)
        return rows[key]
    }

    func moderationSet(value: String, key: String) -> Bool {
        rows[key] = value
        return true
    }

    func moderationRemove(key: String) {
        rows[key] = nil
    }

    func moderationChanged(chatId: String) {
        changed.append(chatId)
    }
}

/**
 The classes of a group's moderation these tests make objects of and ask, as the runtime names them. objcTox is linked
 into this test bundle as well as into the app, and the two copies do not mix (OwnCaptionOrderTests): Swift takes an
 element of an array that comes from Objective-C for the copy the runtime names, and an entry the bundle's own copy made
 stopped the host of the tests there ("NSArray element failed to match the Swift Array Element type", their first
 hosted run, 24.12.2026). Made and asked by the class of its name, an object of these tests is of the copy the runtime
 names, as are the objects of the classes GroupTestBed.appClass gives; a run outside the app has one copy alone.
 */
enum ModerationClasses {
    static let rules: OCTGroupModeration.Type = named("OCTGroupModeration")
    static let runtime: OCTGroupModerations.Type = named("OCTGroupModerations")
    static let entry: OCTGroupModerationEntry.Type = named("OCTGroupModerationEntry")
    static let store: OCTGroupModerationStore.Type = named("OCTGroupModerationStore")
    static let action: OCTGroupModerationAction.Type = named("OCTGroupModerationAction")
    static let asks: OCTGroupModerationAsks.Type = named("OCTGroupModerationAsks")
    static let answerPace: OCTGroupModerationAnswerPace.Type = named("OCTGroupModerationAnswerPace")
    static let sheetMessage: OCTGroupModerationSheetMessage.Type = named("OCTGroupModerationSheetMessage")

    private static func named<T>(_ name: String) -> T {
        guard let cls = NSClassFromString(name) else {
            preconditionFailure("no class \(name)")
        }
        return unsafeBitCast(cls, to: T.self)
    }
}
