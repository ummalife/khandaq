// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 48, C4): the unread count of a chat's row is counted by a query, and only the rows that may change it are
 read into objects (ChatListContent.unreadCount, holdsUnread). Each case holds it against what reading every row said,
 MediaAlbumLog.unreadCount over all the rows after the read date, on rows of each kind as objcTox stores them, of a
 person and of a group: ours, the lines of a group, rows past their end, synced rows with a key and without, albums with
 their captions, forwarded files and circles with their lines, the rows of hidden members and of those shown again, the
 rows of a caption that came in the fields of a BEGIN; at the read date, at the ends of a caption's 5 s, and with a row
 of the author between a file and its line.
 */
final class UnreadCountQueryTests: XCTestCase {
    private let t0: TimeInterval = 1_800_000_000
    private static let keys = [String(repeating: "A1", count: 32), String(repeating: "B2", count: 32),
                               String(repeating: "C3", count: 32), String(repeating: "D4", count: 32)]
    /// A forwarded file's line, as the header of a forward of a text writes it.
    private static let lineWords = "\u{21AA} Forwarded from Amina\nLook at this"

    private var savedKeys: (() -> [String])?
    private var savedShownAgainAt: ((String) -> TimeInterval?)?
    private var savedShownAgain: (() -> [String: TimeInterval])?
    private var folders: [URL] = []
    private var kept: [AnyObject] = []

    override func setUp() {
        super.setUp()
        savedKeys = AirHiddenMembers.keys
        savedShownAgainAt = AirHiddenMembers.shownAgainAt
        savedShownAgain = AirHiddenMembers.shownAgain
        hide([], shownAgain: [:])
    }

    override func tearDown() {
        if let keys = savedKeys {
            AirHiddenMembers.keys = keys
        }
        if let shown = savedShownAgainAt {
            AirHiddenMembers.shownAgainAt = shown
        }
        if let shown = savedShownAgain {
            AirHiddenMembers.shownAgain = shown
        }
        kept = []
        for folder in folders {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    // MARK: - Each kind of row

    /// Ours, a line of the group, a row past its end, a synced row nobody can be named for: none counts, and every other
    /// row counts one, whatever date the chat was read up to, one of theirs included.
    func testEachKindOfRowCountsAsReadingEveryRowSaid() throws {
        let bed = try Bed(self)
        let past = Int64((Date().timeIntervalSince1970 - 3_600) * 1000)
        let later = Int64((Date().timeIntervalSince1970 + 3_600) * 1000)
        let group = try bed.chat(group: true)
        var rows: [OCTMessageAbstract] = []
        rows.append(try groupText("live", by: 0, at: t0 + 1, in: group))
        rows.append(try groupText("ours", by: nil, at: t0 + 2, in: group))
        let line = try groupText("Bilal joined", by: 1, at: t0 + 3, in: group)
        line.groupSystemMessage = true
        rows.append(line)
        let gone = try groupText("gone", by: 2, at: t0 + 4, in: group)
        gone.autoDeleteExpires = past
        rows.append(gone)
        let going = try groupText("going", by: 2, at: t0 + 5, in: group)
        going.autoDeleteExpires = later
        rows.append(going)
        rows.append(try syncedText("named on the text", key: UnreadCountQueryTests.keys[1], peerId: 0, at: t0 + 6, in: group))
        rows.append(try syncedText("nobody", key: nil, peerId: 0, at: t0 + 7, in: group))
        rows.append(try syncedText("an empty key is a key", key: "", peerId: 0, at: t0 + 8, in: group))
        rows.append(try syncedText("a number", key: nil, peerId: 4, at: t0 + 9, in: group))
        let syncedFile = try groupFile(id: nil, by: nil, at: t0 + 10, in: group)
        syncedFile.groupHistorySync = true
        syncedFile.messageFile?.groupSenderPubkey = UnreadCountQueryTests.keys[2].lowercased()
        rows.append(syncedFile)
        rows.append(try groupFile(id: nil, by: 2, at: t0 + 11, in: group))
        try bed.store(rows)

        let person = try bed.chat(group: false)
        var personRows: [OCTMessageAbstract] = []
        personRows.append(try personText("theirs", ours: false, at: t0 + 1, in: person))
        personRows.append(try personText("ours", ours: true, at: t0 + 2, in: person))
        let personGone = try personText("gone", ours: false, at: t0 + 3, in: person)
        personGone.autoDeleteExpires = past
        personRows.append(personGone)
        personRows.append(try personFile(id: nil, ours: false, at: t0 + 4, in: person))
        personRows.append(try personFile(id: nil, ours: true, at: t0 + 5, in: person))
        let empty = try personText("", ours: false, at: t0 + 6, in: person)
        empty.senderUniqueIdentifier = ""
        personRows.append(empty)
        try bed.store(personRows)

        try bed.readUpTo(t0, group, person)
        XCTAssertEqual(ChatListContent.unreadCount(for: group, submanagerGroups: bed.groups, submanagerObjects: bed.objects), 7)
        XCTAssertEqual(ChatListContent.unreadCount(for: person, submanagerGroups: bed.groups, submanagerObjects: bed.objects), 3)
        for chat in [group, person] {
            for second in stride(from: t0 - 1, through: t0 + 12, by: 0.5) {
                try bed.readUpTo(second, chat)
                assertSame(chat, bed, "read up to \(second - t0) s")
            }
        }
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the texts of a whole count once, by its first part: a part
    /// after the first counts for nothing, whatever date the chat was read up to, as reading every row said.
    func testTheTextsOfAWholeCountOnceByItsFirstPart() throws {
        let bed = try Bed(self)
        let group = try bed.chat(group: true)
        let parts = try ["Peace be ", "upon you ", "all"].enumerated().map {
            try groupText($0.element, by: 0, at: t0 + 1 + Double($0.offset), in: group)
        }
        for (place, part) in parts.enumerated() {
            part.groupWholeFirst = parts[0].uniqueIdentifier
            part.groupWholeIndex = place + 1
        }
        let plain = try groupText("Salam", by: 1, at: t0 + 4, in: group)
        try bed.store(parts + [plain])
        try bed.readUpTo(t0, group)
        XCTAssertEqual(ChatListContent.unreadCount(for: group, submanagerGroups: bed.groups,
                                                   submanagerObjects: bed.objects), 2)
        for second in stride(from: t0 - 1, through: t0 + 5, by: 0.5) {
            try bed.readUpTo(second, group)
            assertSame(group, bed, "read up to \(second - t0) s")
        }
    }

    // MARK: - Albums, captions, lines

    /// An album with its caption counts once, a forwarded file or circle with its line once; a caption or line dated
    /// within 5 s after its file, to the millisecond the two are read in, is one, a later text is not.
    func testAnAlbumWithItsCaptionAndAFileWithItsLineCountOnce() throws {
        let bed = try Bed(self)
        let group = try bed.chat(group: true)
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        var rows = try plan.itemIds.enumerated().map { place, id in
            try groupFile(id: id, by: 0, at: t0 + 10 + 0.5 * Double(place), in: group)
        }
        let caption = try groupText("Our trip", by: 0, at: t0 + 11 + 5.0004, in: group)
        rows.append(caption)
        let second = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        rows += try second.itemIds.enumerated().map { place, id in
            try groupFile(id: id, by: 1, at: t0 + 40 + Double(place), in: group)
        }
        rows.append(try groupText("Taken a moment before", by: 1, at: t0 + 41 - 0.0004, in: group))
        let third = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        rows += try third.itemIds.enumerated().map { place, id in
            try groupFile(id: id, by: 2, at: t0 + 60 + Double(place), in: group)
        }
        let late = try groupText("Too late to be its caption", by: 2, at: t0 + 61 + 5.002, in: group)
        rows.append(late)
        let forward = try XCTUnwrap(ForwardLine.newForwardId())
        let forwarded = try groupFile(id: try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex)),
                                      by: 0, at: t0 + 80, in: group)
        rows.append(forwarded)
        XCTAssertNotNil(ForwardHeaders.parseLine(UnreadCountQueryTests.lineWords))
        rows.append(try groupText(UnreadCountQueryTests.lineWords, by: 0, at: t0 + 85.0004, in: group))
        let circleId = try XCTUnwrap(ForwardLine.newForwardId())
        let circle = ForwardLine.forwardedCircle(try XCTUnwrap(VideoMessage.newTagHex(durationMs: 3_000)), forwardId: circleId)
        rows.append(try groupFile(id: circle, by: 1, at: t0 + 100, in: group))
        rows.append(try groupText(UnreadCountQueryTests.lineWords, by: 1, at: t0 + 101, in: group))
        try bed.store(rows)

        let person = try bed.chat(group: false)
        let personPlan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        var personRows = try personPlan.itemIds.enumerated().map { place, id in
            try personFile(id: id, ours: false, at: t0 + 10 + Double(place), in: person)
        }
        // A caption to a person is its album's by its tag, whenever it comes.
        personRows.append(try personText("Our trip", msgId: personPlan.captionId, ours: false, at: t0 + 30, in: person))
        let personForward = try XCTUnwrap(ForwardLine.newForwardId())
        personRows.append(try personFile(id: try XCTUnwrap(ForwardLine.tagHex(forwardId: personForward,
                                                                               index: ForwardLine.fileIndex)),
                                         ours: false, at: t0 + 50, in: person))
        personRows.append(try personText("Look at this", msgId: ForwardLine.tagHex(forwardId: personForward,
                                                                                   index: ForwardLine.lineIndex),
                                         ours: false, at: t0 + 70, in: person))
        let personCircleId = try XCTUnwrap(ForwardLine.newForwardId())
        let personCircle = ForwardLine.forwardedCircle(try XCTUnwrap(VideoMessage.newTagHex(durationMs: 3_000)),
                                                       forwardId: personCircleId)
        personRows.append(try personFile(id: personCircle, ours: false, at: t0 + 90, in: person))
        personRows.append(try personText("A circle", msgId: ForwardLine.tagHex(forwardId: personCircleId,
                                                                               index: ForwardLine.lineIndex),
                                         ours: false, at: t0 + 91, in: person))
        personRows.append(try personText("Hello", ours: false, at: t0 + 95, in: person))
        try bed.store(personRows)

        try bed.readUpTo(t0, group, person)
        // The albums of three and two with their captions, the third with none and the text after it, a forwarded file
        // and a circle with their lines.
        XCTAssertEqual(ChatListContent.unreadCount(for: group, submanagerGroups: bed.groups, submanagerObjects: bed.objects), 6)
        // The album with its caption, the file and the circle with their lines, the text.
        XCTAssertEqual(ChatListContent.unreadCount(for: person, submanagerGroups: bed.groups, submanagerObjects: bed.objects), 4)
        for chat in [group, person] {
            for second in [t0, t0 + 10.5, t0 + 11, t0 + 41 - 0.001, t0 + 61, t0 + 80, t0 + 85, t0 + 100] {
                try bed.readUpTo(second, chat)
                assertSame(chat, bed, "read up to \(second - t0) s")
            }
        }

        // Rows deleted, their objects invalidated: the caption, which leaves its album as one; the text after the third
        // album; the forwarded file, whose line then counts on its own.
        try bed.delete([caption, late, forwarded])
        try bed.readUpTo(t0, group)
        XCTAssertEqual(ChatListContent.unreadCount(for: group, submanagerGroups: bed.groups, submanagerObjects: bed.objects), 5)
        assertSame(group, bed, "rows deleted")
    }

    /// A line is the next row of the file's author: a row of theirs that sorts between the file and a text dated within
    /// its 5 s, though dated long after, leaves the file without a line, as reading every row did.
    func testARowOfTheAuthorBetweenAFileAndItsLineLeavesTheFileWithout() throws {
        let bed = try Bed(self)
        let group = try bed.chat(group: true)
        let forward = try XCTUnwrap(ForwardLine.newForwardId())
        let id = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex))
        try bed.store([try groupFile(id: id, by: 0, at: t0 + 10, in: group),
                       try groupText("dated later, sorted before", by: 0, at: t0 + 300, sort: t0 + 11, in: group),
                       try groupText(UnreadCountQueryTests.lineWords, by: 0, at: t0 + 12, in: group)])
        try bed.readUpTo(t0, group)
        XCTAssertEqual(ChatListContent.unreadCount(for: group, submanagerGroups: bed.groups, submanagerObjects: bed.objects), 3)
        assertSame(group, bed, "a row between")

        let another = try bed.chat(group: true)
        let next = try XCTUnwrap(ForwardLine.tagHex(forwardId: try XCTUnwrap(ForwardLine.newForwardId()),
                                                    index: ForwardLine.fileIndex))
        try bed.store([try groupFile(id: next, by: 0, at: t0 + 10, in: another),
                       try groupText("of another member", by: 1, at: t0 + 300, sort: t0 + 11, in: another),
                       try groupText(UnreadCountQueryTests.lineWords, by: 0, at: t0 + 12, in: another)])
        try bed.readUpTo(t0, another)
        XCTAssertEqual(ChatListContent.unreadCount(for: another, submanagerGroups: bed.groups, submanagerObjects: bed.objects),
                       2, "a row of another member does not stand between")
        assertSame(another, bed, "another member's row between")
    }

    // MARK: - The caption of a BEGIN

    /// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the rows of a caption that came in the fields of a member's BEGIN,
    /// written as objcTox writes them right after the row of their file, count for nothing: the file counts one, as
    /// reading every row says, and a text of the member after them one more.
    func testTheRowsOfTheCaptionOfABeginCountForNothing() throws {
        let bed = try Bed(self)
        let group = try bed.chat(group: true)
        let file = try groupFile(id: String(repeating: "C4", count: 32), by: 1, at: t0 + 10, in: group)
        try bed.store([file])
        let written = bed.realmManager.addBeginCaption(texts: ["The sea this morning", "Look"], ofFileRow: file,
                                                       in: group, tailSha256: Data(repeating: 0x5A, count: 32),
                                                       authorKeyHex: UnreadCountQueryTests.keys[1],
                                                       relayerKeyHex: nil) as NSArray
        XCTAssertEqual(written.count, 2, "the profile wrote no caption")
        try bed.store([try groupText("And this", by: 1, at: t0 + 20, in: group)])
        try bed.readUpTo(t0, group)
        let count = ChatListContent.unreadCount(for: group, submanagerGroups: bed.groups,
                                                submanagerObjects: bed.objects)
        XCTAssertEqual(count, 2, "a row of the caption counted")
        assertSame(group, bed, "the caption of a BEGIN")
    }

    // MARK: - Hidden members

    /// The rows of a member hidden now count for nothing, on whichever key the row keeps the author's, and so do those a
    /// member shown again sent until then; a row whose author is another, though it keeps a hidden key too, counts.
    func testTheRowsOfHiddenMembersAndOfThoseShownAgainCountAsReadingEveryRowSaid() throws {
        let bed = try Bed(self)
        let keys = UnreadCountQueryTests.keys
        let group = try bed.chat(group: true)
        var rows: [OCTMessageAbstract] = []
        rows.append(try groupText("hidden, live", by: 0, at: t0 + 1, in: group))
        rows.append(try syncedText("hidden, synced", key: keys[0], peerId: 0, at: t0 + 2, in: group))
        let file = try groupFile(id: nil, by: 0, at: t0 + 3, in: group)
        rows.append(file)
        let theirs = try syncedText("Chen's, relayed with the hidden key", key: keys[2], peerId: 3, at: t0 + 4, in: group)
        theirs.groupPrivatePeerPubkey = keys[0].lowercased()
        rows.append(theirs)
        let emptyKey = try syncedText("an empty key on the text", key: "", peerId: 3, at: t0 + 5, in: group)
        emptyKey.groupPrivatePeerPubkey = keys[0]
        rows.append(emptyKey)
        rows.append(try groupText("shown again, before", by: 1, at: t0 + 20, in: group))
        rows.append(try groupText("shown again, at the show", by: 1, at: t0 + 30, in: group))
        rows.append(try groupText("shown again, after", by: 1, at: t0 + 40, in: group))
        rows.append(try groupText("shown again before the reading", by: 3, at: t0 + 21, in: group))
        rows.append(try groupText("Chen", by: 2, at: t0 + 22, in: group))
        try bed.store(rows)
        hide([keys[0]], shownAgain: [keys[1]: t0 + 30, keys[3]: t0 - 10])

        try bed.readUpTo(t0, group)
        // Chen's two, B's after the show, D's: an empty key on the text gives way to the hidden one on the row.
        XCTAssertEqual(ChatListContent.unreadCount(for: group, submanagerGroups: bed.groups, submanagerObjects: bed.objects), 4)
        for second in stride(from: t0, through: t0 + 41, by: 1) {
            try bed.readUpTo(second, group)
            assertSame(group, bed, "read up to \(second - t0) s")
        }

        // The rows a hide may judge are only those that keep a hidden key and those dated until a show after the read.
        try bed.readUpTo(t0, group)
        let judged = try XCTUnwrap(AirHiddenMembers.judgedPredicate(after: t0))
        let read = bed.unread(group).objects(with: judged).allObjects().map { $0.messageText?.text ?? "file" }
        XCTAssertEqual(Set(read), ["hidden, live", "hidden, synced", "file", "Chen's, relayed with the hidden key",
                                   "an empty key on the text", "shown again, before", "shown again, at the show"])
        XCTAssertNil(AirHiddenMembers.judgedPredicate(after: t0, keys: [], shownAgain: [keys[1]: t0]),
                     "a show before the read date judges nothing")
    }

    /// The list of members shown again holds a key with the moment of its last show, and not while it is hidden.
    func testTheMembersShownAgainAreThoseNotHiddenNow() {
        let store = AirLocalStore()
        let bilal = UnreadCountQueryTests.keys[1]
        store.setHidden(true, memberKey: bilal, now: Date(timeIntervalSince1970: t0))
        XCTAssertEqual(store.shownAgainMembers, [:])
        store.setHidden(false, memberKey: bilal, now: Date(timeIntervalSince1970: t0 + 10))
        XCTAssertEqual(store.shownAgainMembers, [bilal: t0 + 10])
        store.setHidden(true, memberKey: bilal, now: Date(timeIntervalSince1970: t0 + 20))
        XCTAssertEqual(store.shownAgainMembers, [:], "a member hidden again is in no list of those shown again")
        store.setHidden(false, memberKey: bilal, now: Date(timeIntervalSince1970: t0 + 30))
        XCTAssertEqual(store.shownAgainMembers, [bilal: t0 + 30])
    }

    // MARK: - Whether a chat holds an unread message

    func testHoldsUnreadSaysWhatReadingEveryRowSaid() throws {
        let bed = try Bed(self)
        let keys = UnreadCountQueryTests.keys
        hide([keys[0]], shownAgain: [keys[1]: t0 + 30])
        var chats: [OCTChat] = []
        func chat(_ rows: (OCTChat) throws -> [OCTMessageAbstract]) throws {
            let chat = try bed.chat(group: true)
            try bed.store(try rows(chat))
            try bed.readUpTo(t0, chat)
            chats.append(chat)
        }
        try chat { [try self.groupText("hidden", by: 0, at: self.t0 + 1, in: $0)] }
        try chat { [try self.groupText("hidden", by: 0, at: self.t0 + 1, in: $0),
                    try self.groupText("Chen", by: 2, at: self.t0 + 2, in: $0)] }
        try chat { [try self.groupText("before the show", by: 1, at: self.t0 + 1, in: $0)] }
        try chat { [try self.groupText("after the show", by: 1, at: self.t0 + 31, in: $0)] }
        try chat { [try self.groupText("ours", by: nil, at: self.t0 + 1, in: $0)] }
        try chat { _ in [] }
        try chat { chat in
            let theirs = try self.syncedText("Chen's, with the hidden key", key: keys[2], peerId: 3, at: self.t0 + 1, in: chat)
            theirs.groupPrivatePeerPubkey = keys[0]
            return [try self.groupText("hidden", by: 0, at: self.t0 + 2, in: chat), theirs]
        }
        let holds = chats.map { ChatListContent.holdsUnread($0, submanagerObjects: bed.objects) }
        XCTAssertEqual(holds, [false, true, false, true, false, false, true])
        for chat in chats {
            assertSame(chat, bed, "holds")
        }
    }

    // MARK: - Chats of every kind

    /// Chats made of rows of every kind at random, of people and of groups, members hidden and shown again, the read
    /// date anywhere, one of the rows' own dates among them: each counts as reading every row counted.
    func testChatsOfEveryKindCountAsReadingEveryRowSaid() throws {
        let bed = try Bed(self)
        for seed in 0..<160 {
            var dice = Dice(seed: UInt64(seed))
            let isGroup = seed % 4 != 0
            let chat = try bed.chat(group: isGroup)
            let rows = try randomRows(&dice, in: chat)
            try bed.store(rows)
            var hidden: [String] = []
            var shown: [String: TimeInterval] = [:]
            for key in UnreadCountQueryTests.keys {
                if dice.chance(20) {
                    hidden.append(dice.chance(50) ? key : key.lowercased())
                }
                else if dice.chance(30) {
                    shown[key] = t0 + Double(dice.below(400))
                }
            }
            hide(hidden, shownAgain: shown)
            for _ in 0..<3 {
                let lastRead = dice.chance(30) && !rows.isEmpty ? rows[dice.below(rows.count)].dateInterval
                    : t0 + Double(dice.below(400)) - 20
                try bed.readUpTo(lastRead, chat)
                assertSame(chat, bed, "seed \(seed), read up to \(lastRead - t0) s")
            }
        }
    }

    // MARK: - What is read

    /// Of a chat of plain texts nothing is read; of one with an album, only its files and what is dated within 5 s after
    /// them.
    func testOnlyTheRowsThatMayJoinAreRead() throws {
        let bed = try Bed(self)
        let group = try bed.chat(group: true)
        var rows = try (0..<300).map { index in
            try groupText("text \(index)", by: index % 3, at: t0 + 10 * Double(index), in: group)
        }
        try bed.store(rows)
        let person = try bed.chat(group: false)
        try bed.store(try (0..<300).map { index in
            try personText("text \(index)", ours: index % 5 == 0, at: t0 + 10 * Double(index), in: person)
        })
        try bed.readUpTo(t0 - 1, group, person)
        for chat in [group, person] {
            let counting = bed.unread(chat).objects(with: ChatListContent.countsAsUnreadPredicate(now: Date()))
            XCTAssertEqual(ChatListContent.rowsThatMayJoin(counting, isGroup: chat.isGroup).count, 0)
            XCTAssertNil(AirHiddenMembers.judgedPredicate(after: chat.lastReadDateInterval))
        }
        // KHANDAQ (task 48, C): the query counts them all; the row's count stops at 100.
        XCTAssertEqual(queryCount(group, bed), 300)
        XCTAssertEqual(queryCount(person, bed), 240)
        XCTAssertEqual(ChatListContent.unreadCount(for: group, submanagerGroups: bed.groups, submanagerObjects: bed.objects), 100)
        XCTAssertEqual(ChatListContent.unreadCount(for: person, submanagerGroups: bed.groups, submanagerObjects: bed.objects), 100)

        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        rows = try plan.itemIds.enumerated().map { place, id in
            try groupFile(id: id, by: 0, at: t0 + 995 + Double(place), in: group)
        }
        rows.append(try groupText("Our trip", by: 0, at: t0 + 998, in: group))
        try bed.store(rows)
        let counting = bed.unread(group).objects(with: ChatListContent.countsAsUnreadPredicate(now: Date()))
        let read = ChatListContent.rowsThatMayJoin(counting, isGroup: true).map { $0.messageText?.text ?? "file" }
        XCTAssertEqual(read.sorted(), ["Our trip", "file", "file", "text 100"].sorted())
        XCTAssertEqual(queryCount(group, bed), 301)
        XCTAssertEqual(ChatListContent.unreadCount(for: group, submanagerGroups: bed.groups, submanagerObjects: bed.objects), 100)
        assertSame(group, bed, "an album among the texts")
    }

    // MARK: - Helpers

    /// What reading every row of `chat` after its read date counted, and whether one of them counted at all, as the
    /// two did before the query; the count of the row stops at 100 (task 48, C).
    private func assertSame(_ chat: OCTChat, _ bed: Bed, _ what: String, file: StaticString = #file, line: UInt = #line) {
        let rows = bed.unread(chat).allObjects()
        let before = MediaAlbumLog.unreadCount(of: rows, isGroup: chat.isGroup, countsAsUnread: ChatListContent.countsAsUnread) {
            AirGroupTranscript.withholdsAuthor(of: $0, in: chat, groups: bed.groups)
        }
        XCTAssertEqual(queryCount(chat, bed), before, "the query of \(chat.isGroup ? "a group" : "a person"), \(what)",
                       file: file, line: line)
        let now = ChatListContent.unreadCount(for: chat, submanagerGroups: bed.groups, submanagerObjects: bed.objects)
        XCTAssertEqual(now, min(before, 100), "the count of \(chat.isGroup ? "a group" : "a person"), \(what)",
                       file: file, line: line)
        XCTAssertEqual(ChatListContent.holdsUnread(chat, submanagerObjects: bed.objects),
                       rows.contains(where: ChatListContent.countsAsUnread),
                       "holdsUnread of \(chat.isGroup ? "a group" : "a person"), \(what)", file: file, line: line)
    }

    /// What the query counts of the rows of `chat` after its read date (C4), with no cap.
    private func queryCount(_ chat: OCTChat, _ bed: Bed) -> Int {
        return ChatListContent.unreadCount(of: bed.unread(chat), isGroup: chat.isGroup, lastRead: chat.lastReadDateInterval,
                                           now: Date()) {
            AirGroupTranscript.withholdsAuthor(of: $0, in: chat, groups: bed.groups)
        }
    }

    private func hide(_ keys: [String], shownAgain: [String: TimeInterval]) {
        AirHiddenMembers.keys = { keys }
        AirHiddenMembers.shownAgainAt = { key in
            let normalized = AirLocalStore.normalizedKey(key)
            return keys.contains { $0.caseInsensitiveCompare(normalized) == .orderedSame } ? nil : shownAgain[normalized]
        }
        AirHiddenMembers.shownAgain = { shownAgain }
    }

    /// A profile of the test's own, with the submanagers the count asks.
    private final class Bed {
        let realmManager: OCTRealmManager
        let objects: OCTSubmanagerObjectsMock
        let groups: UnconfirmedRelayedGroups

        init(_ test: UnreadCountQueryTests) throws {
            let folder = FileManager.default.temporaryDirectory
                .appendingPathComponent("unread-count-\(UUID().uuidString)", isDirectory: true)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
            test.folders.append(folder)
            let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: folder.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
            objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
            groups = UnconfirmedRelayedGroups()
            test.kept += [realmManager, objects, groups]
        }

        func chat(group: Bool) throws -> OCTChat {
            let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.isGroup = group
            realmManager.add(chat)
            return chat
        }

        func store(_ rows: [OCTMessageAbstract]) throws {
            let realm: RLMRealm = realmManager.realm
            realm.beginWriteTransaction()
            for row in rows {
                realm.add(row)
            }
            try realm.commitWriteTransaction()
        }

        func delete(_ rows: [OCTMessageAbstract]) throws {
            let realm: RLMRealm = realmManager.realm
            realm.beginWriteTransaction()
            for row in rows {
                let text = row.messageText
                let file = row.messageFile
                realm.delete(row)
                if let text = text {
                    realm.delete(text)
                }
                if let file = file {
                    realm.delete(file)
                }
            }
            try realm.commitWriteTransaction()
        }

        func readUpTo(_ date: TimeInterval, _ chats: OCTChat...) throws {
            let realm: RLMRealm = realmManager.realm
            realm.beginWriteTransaction()
            for chat in chats {
                chat.lastReadDateInterval = date
            }
            try realm.commitWriteTransaction()
        }

        /// The rows of `chat` after its read date, as the count asks for them.
        func unread(_ chat: OCTChat) -> Results<OCTMessageAbstract> {
            return objects.messages(predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND dateInterval > %@",
                                                           chat.uniqueIdentifier,
                                                           NSNumber(value: chat.lastReadDateInterval)))
        }
    }

    /// The groups submanager of the tests, which confirms the author of every row but one the history brought through
    /// a member that relayed it.
    private final class UnconfirmedRelayedGroups: OCTSubmanagerGroupsMock {
        override func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
            return message?.groupRelayerPubkey == nil
        }
    }

    private func newRow(at date: TimeInterval, sort: TimeInterval?, in chat: OCTChat) throws -> OCTMessageAbstract {
        let row = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        row.chatUniqueIdentifier = chat.uniqueIdentifier
        row.dateInterval = date
        row.sortTimestamp = sort ?? date
        return row
    }

    private func newText(_ words: String, msgId: String? = nil) throws -> OCTMessageText {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.msgv3HashHex = msgId
        return text
    }

    /// A text of member `author` (of `keys`) of a group, as objcTox keeps a live one: their number, and their key in
    /// lower case on the row; ours (nil) has neither.
    private func groupText(_ words: String, by author: Int?, at date: TimeInterval, sort: TimeInterval? = nil,
                           in chat: OCTChat) throws -> OCTMessageAbstract {
        let row = try newRow(at: date, sort: sort, in: chat)
        if let author = author {
            row.groupSenderPeerId = Int32(3 + author)
            row.groupPrivatePeerPubkey = UnreadCountQueryTests.keys[author].lowercased()
        }
        row.messageText = try newText(words)
        return row
    }

    /// A text the history of a group brought: its author's key on the text, in upper case, when it kept one.
    private func syncedText(_ words: String, key: String?, peerId: Int32, at date: TimeInterval, sort: TimeInterval? = nil,
                            in chat: OCTChat) throws -> OCTMessageAbstract {
        let row = try newRow(at: date, sort: sort, in: chat)
        row.groupHistorySync = true
        row.groupSenderPeerId = peerId
        let text = try newText(words)
        text.groupSenderPubkey = key?.uppercased()
        row.messageText = text
        return row
    }

    /// A file of member `author` of a group: its id, their number, their key on the file in lower case.
    private func groupFile(id: String?, by author: Int?, at date: TimeInterval, sort: TimeInterval? = nil,
                           in chat: OCTChat) throws -> OCTMessageAbstract {
        let row = try newRow(at: date, sort: sort, in: chat)
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "photo.jpg"
        file.groupMsgIdHashHex = id
        if let author = author {
            row.groupSenderPeerId = Int32(3 + author)
            file.groupSenderPubkey = UnreadCountQueryTests.keys[author].lowercased()
        }
        row.messageFile = file
        return row
    }

    private func personText(_ words: String, msgId: String? = nil, ours: Bool, at date: TimeInterval,
                            sort: TimeInterval? = nil, in chat: OCTChat) throws -> OCTMessageAbstract {
        let row = try newRow(at: date, sort: sort, in: chat)
        row.senderUniqueIdentifier = ours ? nil : "friend"
        row.messageText = try newText(words, msgId: msgId)
        return row
    }

    private func personFile(id: String?, ours: Bool, at date: TimeInterval, sort: TimeInterval? = nil,
                            in chat: OCTChat) throws -> OCTMessageAbstract {
        let row = try newRow(at: date, sort: sort, in: chat)
        row.senderUniqueIdentifier = ours ? nil : "friend"
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "photo.jpg"
        file.fileIdHex = id
        row.messageFile = file
        return row
    }

    /// Rows of every kind for `chat`, in bursts that put captions and lines at the ends of their 5 s and rows between
    /// a file and its line, some sorted away from their dates.
    private func randomRows(_ dice: inout Dice, in chat: OCTChat) throws -> [OCTMessageAbstract] {
        let isGroup = chat.isGroup
        let keys = UnreadCountQueryTests.keys
        var rows: [OCTMessageAbstract] = []
        var clock = t0
        func sortOf(_ date: TimeInterval, _ dice: inout Dice) -> TimeInterval? {
            switch dice.below(20) {
                case 0, 1, 2:
                    return date + Double(dice.below(999)) / 1000
                case 3:
                    return date - Double(dice.below(60))
                case 4:
                    return 0
                default:
                    return nil
            }
        }
        // Some rows of a group as its history brings them: the author's key on the text, by a member who relayed them.
        func synced(_ row: OCTMessageAbstract, by author: Int?, _ dice: inout Dice) -> OCTMessageAbstract {
            guard isGroup, dice.chance(12) else {
                return row
            }
            row.groupHistorySync = true
            if dice.chance(50) {
                row.groupSenderPeerId = 0
            }
            if let author = author, let text = row.messageText, dice.chance(80) {
                text.groupSenderPubkey = keys[author]
            }
            if dice.chance(30) {
                row.groupRelayerPubkey = keys[dice.below(keys.count)]
            }
            return row
        }
        func text(_ words: String, by author: Int?, at date: TimeInterval, _ dice: inout Dice) throws -> OCTMessageAbstract {
            let sort = sortOf(date, &dice)
            if isGroup {
                return synced(try groupText(words, by: author, at: date, sort: sort, in: chat), by: author, &dice)
            }
            return try personText(words, ours: author == nil, at: date, sort: sort, in: chat)
        }
        func file(_ id: String?, by author: Int?, at date: TimeInterval, _ dice: inout Dice) throws -> OCTMessageAbstract {
            let sort = sortOf(date, &dice)
            if isGroup {
                return synced(try groupFile(id: id, by: author, at: date, sort: sort, in: chat), by: author, &dice)
            }
            return try personFile(id: id, ours: author == nil, at: date, sort: sort, in: chat)
        }
        let offsets: [TimeInterval] = [0, -0.0004, 0.5, 2, 4.999, 5, 5.0004, 5.002, 7]
        for _ in 0..<(8 + dice.below(18)) {
            clock += Double(dice.below(30))
            let author: Int? = dice.chance(15) ? nil : dice.below(keys.count)
            switch dice.below(14) {
                case 0, 1, 2, 3:
                    rows.append(try text("plain", by: author, at: clock, &dice))
                case 4:
                    let line = try text("joined", by: author, at: clock, &dice)
                    line.groupSystemMessage = true
                    rows.append(line)
                case 5:
                    let gone = try text("ends", by: author, at: clock, &dice)
                    let shift: TimeInterval = dice.chance(50) ? -3_600 : 3_600
                    gone.autoDeleteExpires = Int64((Date().timeIntervalSince1970 + shift) * 1000)
                    rows.append(gone)
                case 6:
                    guard isGroup else {
                        rows.append(try text("plain", by: author, at: clock, &dice))
                        break
                    }
                    let key: String? = dice.chance(25) ? nil : (dice.chance(10) ? "" : keys[dice.below(keys.count)])
                    let peerId: Int32 = dice.chance(50) ? 0 : 4
                    let sort = sortOf(clock, &dice)
                    let synced = try syncedText("synced", key: key, peerId: peerId, at: clock, sort: sort, in: chat)
                    if dice.chance(40) {
                        synced.groupRelayerPubkey = keys[dice.below(keys.count)]
                    }
                    if dice.chance(30) {
                        synced.groupPrivatePeerPubkey = keys[dice.below(keys.count)]
                    }
                    rows.append(synced)
                case 7, 8:
                    let plan = try XCTUnwrap(MediaAlbum.plan(count: 2 + dice.below(3), videos: 0, hasCaption: dice.chance(70)))
                    var at = clock
                    var last = clock
                    for id in plan.itemIds where !dice.chance(10) {
                        let shown = dice.chance(10) ? ForwardLine.forwardedAlbum(id) : id
                        rows.append(try file(shown, by: author, at: at, &dice))
                        last = at
                        at += Double(dice.below(3))
                    }
                    if dice.chance(80) {
                        let by = dice.chance(80) ? author : dice.below(keys.count)
                        let after = offsets[dice.below(offsets.count)]
                        let caption = try text("caption", by: by, at: last + after, &dice)
                        if !isGroup {
                            caption.messageText?.msgv3HashHex = plan.captionId
                        }
                        rows.append(caption)
                    }
                    clock = at
                case 9, 10:
                    let forward = try XCTUnwrap(ForwardLine.newForwardId())
                    let id: String
                    if dice.chance(30) {
                        id = ForwardLine.forwardedCircle(try XCTUnwrap(VideoMessage.newTagHex(durationMs: 2_000)),
                                                         forwardId: forward)
                    }
                    else {
                        id = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex))
                    }
                    rows.append(try file(id, by: author, at: clock, &dice))
                    if dice.chance(30) {
                        let by = dice.chance(70) ? author : nil
                        let later = Double(dice.below(100))
                        let between = try text("between", by: by, at: clock + later, &dice)
                        between.sortTimestamp = clock + 0.5
                        rows.append(between)
                    }
                    if dice.chance(85) {
                        let by = dice.chance(85) ? author : nil
                        let after = offsets[dice.below(offsets.count)]
                        let line = try text(UnreadCountQueryTests.lineWords, by: by, at: clock + after, &dice)
                        if !isGroup {
                            line.messageText?.msgv3HashHex = ForwardLine.tagHex(forwardId: forward, index: ForwardLine.lineIndex)
                        }
                        if dice.chance(10) {
                            line.groupPrivateMessage = true
                        }
                        rows.append(line)
                    }
                case 11:
                    rows.append(try file(nil, by: author, at: clock, &dice))
                default:
                    let words = dice.chance(50) ? "plain" : UnreadCountQueryTests.lineWords
                    rows.append(try text(words, by: author, at: clock, &dice))
            }
        }
        return rows
    }
}

/// SplitMix64: the same rows for the same seed on every run.
private struct Dice {
    private var state: UInt64

    init(seed: UInt64) {
        state = seed
    }

    mutating func next() -> UInt64 {
        state = state &+ 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }

    mutating func below(_ bound: Int) -> Int {
        return Int(next() % UInt64(bound))
    }

    mutating func chance(_ percent: Int) -> Bool {
        return below(100) < percent
    }
}
