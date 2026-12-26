// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 30 to 37): what the entries held for a group take from the rows here
 and keep out of them. What they keep out (OCTGroupModerations): a message of the group that comes live, one that a way
 of history brings, and a row held here that a way of history would serve; as Android's GroupModerationAdmitsTest, the
 store and the clock GroupModerationRuntimeTests' world. Which rows an entry takes (OCTGroupModeration
 takes(_:author:textId:fileIdHex:time:moment:)): a text by its id and its author, a file by its id, a purge every row
 of its author at the moment of the action and those up to its time any other way, and nothing for a ban; as Android's
 GroupModerationRowsTest, whose rows of another group and private to the group are the groups submanager's to leave
 out (GroupModerationStoreTests).
 */
final class GroupModerationHistoryTests: XCTestCase {
    private static let group = GroupModerationRuntimeTests.group
    private static let otherGroup = "0F0E0D0C0B0A09080706050403020100" + "0F0E0D0C0B0A09080706050403020100"
    private static let user = GroupModerationRuntimeTests.user
    private static let user2 = GroupModerationRuntimeTests.user2
    private static let fileId = "C0FFEE00112233445566778899AABBCCDDEEFF00112233445566778899AABBCC"
    private static let otherFileId = "C0FFEE00112233445566778899AABBCCDDEEFF00112233445566778899AABBCD"
    private static let noFileId = String(repeating: "0", count: 64)
    /// The time of the rows' entries, in seconds; the rows are dated around it.
    private static let t: UInt64 = 1_765_843_200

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

    // MARK: - What the entries keep out (rules 32, 36 and 37)

    func testATextThatADeletionNamesIsNeitherTakenLiveNorStoredNorServed() {
        hold([ModerationClasses.entry.deletionOfText(key: key(Self.user), at: nowS - 60, textId: 0x1234_abcd)])
        let hourAgo = tox.now - 3_600_000

        XCTAssertFalse(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                             anchor: text(0x1234_abcd)))
        XCTAssertFalse(moderation.admitsHistory(chatId: Self.group.lowercased(), author: Self.user.lowercased(),
                                                what: kOCTGroupModerationWhatMessage, anchor: text(0x1234_abcd), timeMs: hourAgo),
                       "the group and the key in either case")
        XCTAssertFalse(moderation.serves(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                         anchor: text(0x1234_abcd), timeMs: hourAgo), "held, it is not served (rule 37)")

        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                            anchor: text(0x1234_abce)), "another text of theirs")
        XCTAssertTrue(moderation.admitsHistory(chatId: Self.group, author: Self.user2, what: kOCTGroupModerationWhatMessage,
                                               anchor: text(0x1234_abcd), timeMs: hourAgo), "the same id of another member")
        XCTAssertTrue(moderation.serves(chatId: Self.group, author: Self.user2, what: kOCTGroupModerationWhatMessage,
                                        anchor: text(0x1234_abcd), timeMs: hourAgo))
        XCTAssertTrue(moderation.admitsLive(chatId: Self.otherGroup, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                            anchor: text(0x1234_abcd)), "another group")
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                            anchor: nil), "no id")
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                            anchor: text(0)), "id 0 names no text")
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                            anchor: text(0x1234_abcd).prefix(4)), "an anchor that is not 32 bytes names nothing")
    }

    func testAFileThatADeletionNamesIsKeptOutByItsIdWhicheverWayItComes() throws {
        hold([ModerationClasses.entry.deletionOfFile(key: key(Self.user), at: nowS - 60, fileId: try XCTUnwrap(OCTNewMemberHistory.data(hex: Self.fileId)))])

        XCTAssertFalse(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatFile,
                                             anchor: ModerationClasses.rules.fileAnchor(hex: Self.fileId)))
        XCTAssertFalse(moderation.admitsHistory(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatFile,
                                                anchor: ModerationClasses.rules.fileAnchor(hex: Self.fileId.lowercased()),
                                                timeMs: tox.now - 60_000))
        XCTAssertFalse(moderation.serves(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatFile,
                                         anchor: ModerationClasses.rules.fileAnchor(hex: Self.fileId), timeMs: tox.now - 60_000))

        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatFile,
                                            anchor: ModerationClasses.rules.fileAnchor(hex: Self.otherFileId)))
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                            anchor: text(1)), "a text is not a file")
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatFile,
                                            anchor: ModerationClasses.rules.fileAnchor(hex: Self.noFileId)), "32 zero bytes name no file")

        // A file's anchor is its 32 bytes, from 64 hex digits of any case and nothing else.
        XCTAssertEqual(ModerationClasses.rules.fileAnchor(hex: Self.fileId.lowercased()), OCTNewMemberHistory.data(hex: Self.fileId))
        for id in [Self.noFileId, String(Self.fileId.dropLast()), Self.fileId + "0", String(Self.fileId.dropLast()) + "G",
                   String(Self.fileId.dropLast()) + "\u{0663}", ""] {
            XCTAssertNil(ModerationClasses.rules.fileAnchor(hex: id), id)
        }
        XCTAssertNil(ModerationClasses.rules.fileAnchor(hex: nil))
    }

    func testAPurgeKeepsOutWhatItsAuthorWroteUpToItsTimeAndTakesWhatCameAfter() {
        let t = nowS - 600
        let tMs = Int64(t) * 1000
        hold([ModerationClasses.entry.purge(key: key(Self.user), at: t)])

        XCTAssertFalse(moderation.admitsHistory(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                                anchor: text(1), timeMs: tMs), "at its time")
        XCTAssertFalse(moderation.admitsHistory(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatFile,
                                                anchor: ModerationClasses.rules.fileAnchor(hex: Self.fileId), timeMs: tMs - 1000),
                       "before it")
        XCTAssertTrue(moderation.admitsHistory(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                               anchor: text(1), timeMs: tMs + 1000), "after it")
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                            anchor: text(2)), "live, it is now")
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatReaction,
                                            anchor: nil))
        XCTAssertFalse(moderation.serves(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                         anchor: text(3), timeMs: tMs), "held, by its time as the chat shows it")
        XCTAssertTrue(moderation.serves(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                        anchor: text(3), timeMs: tMs + 1000))
        XCTAssertTrue(moderation.admitsHistory(chatId: Self.group, author: Self.user2, what: kOCTGroupModerationWhatMessage,
                                               anchor: text(1), timeMs: tMs), "another member's")

        // A purge ahead of this device's clock (rule 14 lets 300 s pass) keeps out what comes live up to it too.
        hold([ModerationClasses.entry.purge(key: key(Self.user2), at: nowS + 120)])
        XCTAssertFalse(moderation.admitsLive(chatId: Self.group, author: Self.user2, what: kOCTGroupModerationWhatMessage,
                                             anchor: text(4)))
    }

    func testABanKeepsOutAllThatComesLiveWhileItHoldsAndWhatHistoryDatesAfterIt() {
        let b = nowS - 600
        let bMs = Int64(b) * 1000
        hold([ModerationClasses.entry.ban(key: key(Self.user), at: b)])

        XCTAssertFalse(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                             anchor: text(1)))
        XCTAssertFalse(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatFile,
                                             anchor: ModerationClasses.rules.fileAnchor(hex: Self.fileId)))
        XCTAssertFalse(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatEdit, anchor: nil))
        XCTAssertFalse(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatReaction,
                                             anchor: nil))
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatDelete,
                                            anchor: text(1)), "their delete of a message of their own is taken as today")

        XCTAssertTrue(moderation.admitsHistory(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                               anchor: text(2), timeMs: bMs), "written before the ban, it stays (rule 32)")
        XCTAssertFalse(moderation.admitsHistory(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                                anchor: text(3), timeMs: bMs + 1000))
        XCTAssertTrue(moderation.serves(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                        anchor: text(4), timeMs: bMs - 100_000))
        XCTAssertFalse(moderation.serves(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                         anchor: text(5), timeMs: bMs + 100_000))
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user2, what: kOCTGroupModerationWhatMessage,
                                            anchor: text(1)), "a member not banned")

        // An unban newer than the ban lifts it: what comes from then on is taken (rule 33).
        hold([ModerationClasses.entry.ban(key: key(Self.user), at: b), ModerationClasses.entry.unban(key: key(Self.user), at: b + 60)])
        XCTAssertEqual(moderation.held(chatId: Self.group).map { $0.kind }, [.unban], "the unban took the ban's place")
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                            anchor: text(6)))
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatReaction,
                                            anchor: nil))
    }

    func testARowOfNoKeyAGroupOfNoIdAndAGroupWithNothingHeldAreNeverKeptOut() {
        hold([ModerationClasses.entry.ban(key: key(Self.user), at: nowS - 600), ModerationClasses.entry.purge(key: key(Self.user), at: nowS - 60)])

        XCTAssertTrue(moderation.serves(chatId: Self.group, author: "-1", what: kOCTGroupModerationWhatMessage,
                                        anchor: text(1), timeMs: tox.now - 120_000), "no author's key")
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: "", what: kOCTGroupModerationWhatMessage, anchor: text(1)))
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: nil, what: kOCTGroupModerationWhatFile,
                                            anchor: ModerationClasses.rules.fileAnchor(hex: Self.fileId)))
        XCTAssertTrue(moderation.admitsLive(chatId: "not a group", author: Self.user, what: kOCTGroupModerationWhatMessage,
                                            anchor: text(1)))
        XCTAssertTrue(moderation.admitsLive(chatId: nil, author: Self.user, what: kOCTGroupModerationWhatMessage, anchor: text(1)))

        hold([])
        XCTAssertTrue(moderation.admitsLive(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                            anchor: text(1)))
        XCTAssertTrue(moderation.serves(chatId: Self.group, author: Self.user, what: kOCTGroupModerationWhatMessage,
                                        anchor: text(1), timeMs: tox.now))
    }

    // MARK: - A walk of rows that may not read the profile (rule 37)

    /// A walk of rows on the queue of the realm, where a read of the profile would wait for itself, takes the entries
    /// held where it starts (OCTGroupModerationServe): of each row it says what servesOfChatId said then, and it reads
    /// nothing of the platform however many rows it is asked of.
    func testATakenSnapshotServesAsTheRuntimeDoesAndReadsNothingMore() throws {
        let b = nowS - 600
        let bMs = Int64(b) * 1000
        let fileAnchor = ModerationClasses.rules.fileAnchor(hex: Self.fileId)
        let otherFile = ModerationClasses.rules.fileAnchor(hex: Self.otherFileId)
        hold([
            ModerationClasses.entry.ban(key: key(Self.user), at: b),
            ModerationClasses.entry.purge(key: key(Self.user2), at: b),
            ModerationClasses.entry.deletionOfText(key: key(Self.user2), at: b, textId: 7),
            ModerationClasses.entry.deletionOfFile(key: key(Self.user2), at: b,
                                                   fileId: try XCTUnwrap(OCTNewMemberHistory.data(hex: Self.fileId))),
        ])

        let serve = try XCTUnwrap(moderation.serve(chatId: Self.group.lowercased()),
                                  "no snapshot of a group with entries held, its id in either case")
        let reads = tox.reads.count
        let rows: [(author: String?, what: String, anchor: Data?, timeMs: Int64, serves: Bool)] = [
            (Self.user, kOCTGroupModerationWhatMessage, text(1), bMs - 1000, true),
            (Self.user, kOCTGroupModerationWhatMessage, text(1), bMs + 1000, false),
            (Self.user.lowercased(), kOCTGroupModerationWhatFile, otherFile, bMs + 1000, false),
            (Self.user2, kOCTGroupModerationWhatMessage, text(8), bMs, false),
            (Self.user2, kOCTGroupModerationWhatMessage, text(8), bMs + 1000, true),
            (Self.user2, kOCTGroupModerationWhatMessage, text(7), bMs + 1000, false),
            (Self.user2, kOCTGroupModerationWhatFile, fileAnchor, bMs + 1000, false),
            (Self.user2, kOCTGroupModerationWhatFile, otherFile, bMs + 1000, true),
            ("-1", kOCTGroupModerationWhatMessage, text(1), bMs + 1000, true),
            (nil, kOCTGroupModerationWhatFile, fileAnchor, bMs + 1000, true),
        ]
        for _ in 0 ..< 3 {
            for (i, row) in rows.enumerated() {
                XCTAssertEqual(serve.serves(author: row.author, what: row.what, anchor: row.anchor, timeMs: row.timeMs),
                               row.serves, "row \(i)")
                XCTAssertEqual(moderation.serves(chatId: Self.group, author: row.author, what: row.what, anchor: row.anchor,
                                                 timeMs: row.timeMs), row.serves, "row \(i) of the runtime")
            }
        }
        XCTAssertEqual(tox.reads.count, reads, "the snapshot or the runtime read the profile again")
    }

    /// A snapshot keeps the entries of its moment: one taken later by the runtime, an unban newer than the ban, is not
    /// in it, and the next snapshot has it. A group with nothing held, or of no id, has none: it serves every row.
    func testASnapshotKeepsTheEntriesOfItsMomentAndAGroupWithNothingHeldHasNone() throws {
        let b = nowS - 600
        let after = Int64(b) * 1000 + 60_000
        hold([ModerationClasses.entry.ban(key: key(Self.user), at: b)])
        let before = try XCTUnwrap(moderation.serve(chatId: Self.group))
        XCTAssertFalse(before.serves(author: Self.user, what: kOCTGroupModerationWhatMessage, anchor: text(1), timeMs: after))

        tox.peer(9, GroupModerationRuntimeTests.founder, .founder)
        moderation.packet(ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [
            ModerationClasses.entry.unban(key: key(Self.user), at: b + 30),
        ]), groupNumber: ModerationWorld.number, peerId: 9)
        XCTAssertEqual(moderation.held(chatId: Self.group).map { $0.kind }, [.unban], "the unban was not taken")
        XCTAssertFalse(before.serves(author: Self.user, what: kOCTGroupModerationWhatMessage, anchor: text(1), timeMs: after),
                       "a snapshot took an entry taken after it")
        let later = try XCTUnwrap(moderation.serve(chatId: Self.group))
        XCTAssertTrue(later.serves(author: Self.user, what: kOCTGroupModerationWhatMessage, anchor: text(1), timeMs: after))

        XCTAssertNil(moderation.serve(chatId: Self.otherGroup), "a group with nothing held")
        XCTAssertNil(moderation.serve(chatId: "not a group"))
        XCTAssertNil(moderation.serve(chatId: nil))
        hold([])
        XCTAssertNil(moderation.serve(chatId: Self.group))
    }

    // MARK: - The bytes of a row held from before the entries (rule 36)

    /// The file of a row of the history that the entries keep out and that was here before they came takes no bytes:
    /// its sources (OCTGroupFileSources, which the groups submanager tells) ask nobody, neither a member that holds the
    /// file nor its author, and the member asked before is no longer the one asked, so that its BEGIN is not taken. Once
    /// the file is no longer kept out, its sources are those of before.
    func testTheSourcesOfAFileTheEntriesKeepOutAskNobodyAndTakeNoBeginOfAMemberThatHoldsIt() {
        let sources = OCTGroupFileSources()
        let number: UInt32 = 3
        let holder = Self.user2
        let ms = Self.t * 1000
        let everyone: (String) -> Bool = { _ in true }
        func pick(_ fileId: String = Self.fileId) -> String? {
            return sources.pick(inGroupNumber: number, fileIdHex: fileId, authorKeyHex: Self.user, inGroup: everyone,
                                nowMs: ms)
        }
        sources.recordCame(inGroupNumber: number, fileIdHex: Self.fileId, authorKeyHex: Self.user, senderKeyHex: holder,
                           holds: true, madeOrNamed: true, nowMs: ms)
        XCTAssertEqual(pick(), holder)
        XCTAssertTrue(sources.holderAsked(inGroupNumber: number, fileIdHex: Self.fileId, memberKeyHex: holder))

        sources.keptOut(true, inGroupNumber: number, fileIdHex: Self.fileId.lowercased(), authorKeyHex: Self.user)
        XCTAssertFalse(sources.holderAsked(inGroupNumber: number, fileIdHex: Self.fileId, memberKeyHex: holder),
                       "the member that holds a file kept out is still the one asked")
        XCTAssertFalse(sources.hasSource(inGroupNumber: number, fileIdHex: Self.fileId, authorKeyHex: Self.user,
                                         inGroup: everyone, nowMs: ms), "a file kept out has a source")
        XCTAssertNil(pick(), "a source of a file kept out is asked")
        XCTAssertTrue(sources.stopped(inGroupNumber: number, fileIdHex: Self.fileId))

        sources.keptOut(false, inGroupNumber: number, fileIdHex: Self.fileId, authorKeyHex: Self.user)
        XCTAssertEqual(pick(), holder, "a file no longer kept out lost its sources")
        XCTAssertTrue(sources.holderAsked(inGroupNumber: number, fileIdHex: Self.fileId, memberKeyHex: holder))

        // A file whose sources nobody kept yet: its author, asked as its only source, is not while it is kept out.
        let unknown = String(repeating: "5C", count: 32)
        sources.keptOut(true, inGroupNumber: number, fileIdHex: unknown, authorKeyHex: Self.user)
        XCTAssertNil(pick(unknown), "the author of a file kept out is asked")
        sources.keptOut(false, inGroupNumber: number, fileIdHex: unknown, authorKeyHex: Self.user)
        XCTAssertEqual(pick(unknown), Self.user)
    }

    // MARK: - The rows an entry takes (rules 30, 31 and 34)

    func testADeletionOfATextTakesTheRowOfItsIdWhoseAuthorHoldsEitherCaseOfTheKey() {
        let deletion = ModerationClasses.entry.deletionOfText(key: key(Self.user), at: Self.t, textId: 10)

        XCTAssertTrue(takes(deletion, author: Self.user, textId: 10), "upper")
        XCTAssertTrue(takes(deletion, author: Self.user.lowercased(), textId: 10), "lower")
        XCTAssertFalse(takes(deletion, author: Self.user2, textId: 10), "another author")
        XCTAssertFalse(takes(deletion, author: Self.user, textId: 11), "another id")
        XCTAssertFalse(takes(deletion, author: nil, textId: 10), "a row that kept no key")
        XCTAssertFalse(takes(deletion, author: "-1", textId: 10))
        XCTAssertFalse(takes(deletion, author: Self.user, textId: 0, fileIdHex: Self.fileId), "a file is no text")
        XCTAssertTrue(takes(deletion, author: Self.user, textId: 10, moment: false), "the moment does not matter to a deletion")
        XCTAssertFalse(takes(ModerationClasses.entry.deletionOfText(key: key(Self.user), at: Self.t, textId: 12), author: Self.user, textId: 10))
    }

    func testADeletionOfAFileTakesTheRowOfItsIdWhoseKeyIsItsAuthorsOrUnknown() throws {
        let deletion = ModerationClasses.entry.deletionOfFile(key: key(Self.user), at: Self.t,
                                                              fileId: try XCTUnwrap(OCTNewMemberHistory.data(hex: Self.fileId)))

        XCTAssertTrue(takes(deletion, author: Self.user, fileIdHex: Self.fileId), "ours")
        XCTAssertTrue(takes(deletion, author: Self.user.lowercased(), fileIdHex: Self.fileId.lowercased()),
                      "the key and the id in either case")
        XCTAssertTrue(takes(deletion, author: "-1", fileIdHex: Self.fileId), "no key")
        XCTAssertTrue(takes(deletion, author: nil, fileIdHex: Self.fileId))
        XCTAssertFalse(takes(deletion, author: Self.user2, fileIdHex: Self.fileId), "another author")
        XCTAssertFalse(takes(deletion, author: Self.user, fileIdHex: Self.otherFileId), "another file")
        XCTAssertFalse(takes(deletion, author: Self.user, textId: 1), "a text is no file")
    }

    func testAPurgeTakesEveryRowOfItsAuthorAtItsMomentAndElseThoseUpToItsTime() {
        let purge = ModerationClasses.entry.purge(key: key(Self.user), at: Self.t)
        let rows: [(name: String, author: String, textId: UInt32, fileIdHex: String?, time: UInt64)] = [
            ("before", Self.user, 1, nil, Self.t - 10),
            ("at its time", Self.user.lowercased(), 2, nil, Self.t),
            ("a file at its time", Self.user, 0, Self.fileId, Self.t),
            ("after", Self.user, 3, nil, Self.t + 1),
            ("another author", Self.user2, 4, nil, Self.t - 10),
        ]
        let taken = { (moment: Bool) in
            rows.filter { self.takes(purge, author: $0.author, textId: $0.textId, fileIdHex: $0.fileIdHex, time: $0.time,
                                     moment: moment) }.map { $0.name }
        }

        XCTAssertEqual(taken(true), ["before", "at its time", "a file at its time", "after"],
                       "at the moment of the action, every row of the author held then")
        XCTAssertEqual(taken(false), ["before", "at its time", "a file at its time"],
                       "any other way, those whose time here is at most its own")
        XCTAssertFalse(takes(purge, author: nil, textId: 5, time: Self.t - 10), "a row that kept no key")
    }

    func testABanAndAnUnbanTakeNoRow() {
        for entry in [ModerationClasses.entry.ban(key: key(Self.user), at: Self.t),
                      ModerationClasses.entry.unban(key: key(Self.user), at: Self.t)] {
            XCTAssertFalse(takes(entry, author: Self.user, textId: 1, time: Self.t - 10))
            XCTAssertFalse(takes(entry, author: Self.user, fileIdHex: Self.fileId, time: Self.t - 10))
        }
    }

    // MARK: - The test's world

    private var nowS: UInt64 {
        return UInt64(tox.now / 1000)
    }

    private func key(_ hex: String) -> Data {
        return OCTNewMemberHistory.data(hex: hex) ?? Data()
    }

    private func text(_ textId: UInt32) -> Data {
        return ModerationClasses.rules.textAnchor(textId: textId)
    }

    /// These entries held for the group and nothing for any other, as after a start of the app.
    private func hold(_ entries: [OCTGroupModerationEntry]) {
        let bytes = entries.reduce(Data()) { $0 + $1.bytes }
        tox.rows = entries.isEmpty ? [:] : [ModerationClasses.runtime.rowPrefix() + Self.group: bytes.base64EncodedString()]
        moderation = ModerationClasses.runtime.init(platform: tox)
        tox.moderation = moderation
    }

    private func takes(_ entry: OCTGroupModerationEntry, author: String?, textId: UInt32 = 0, fileIdHex: String? = nil,
                       time: UInt64 = GroupModerationHistoryTests.t, moment: Bool = true) -> Bool {
        return ModerationClasses.rules.takes(entry, author: author, textId: textId, fileIdHex: fileIdHex, time: time, moment: moment)
    }
}
