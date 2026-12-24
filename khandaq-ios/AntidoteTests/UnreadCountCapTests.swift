// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 48, C): the unread count of a chat's row stops at 100 (ChatListContent.unreadCap): past 99 its badge
 writes "99+", and VoiceOver says what the badge writes. Below it the count is that of all the rows after the read date,
 as the query counts them (C4), the chat named by == or by LIKE (namesByLike). The rows are read from the last stored
 until a lower bound of those that count reaches 100, which no order of the rows in the table puts above the count of
 all of them (unreadLowerBound); past 2 000 rows read the query counts.
 */
final class UnreadCountCapTests: XCTestCase {
    private let t0: TimeInterval = 1_800_000_000
    private static let keys = [String(repeating: "A1", count: 32), String(repeating: "B2", count: 32),
                               String(repeating: "C3", count: 32), String(repeating: "D4", count: 32)]
    /// A forwarded file's line, as the header of a forward of a text writes it.
    private static let lineWords = "\u{21AA} Forwarded from Amina\nLook at this"

    private var savedKeys: (() -> [String])?
    private var savedShownAgainAt: ((String) -> TimeInterval?)?
    private var savedShownAgain: (() -> [String: TimeInterval])?
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var folders: [URL] = []
    private var kept: [AnyObject] = []

    override func setUp() {
        super.setUp()
        savedKeys = AirHiddenMembers.keys
        savedShownAgainAt = AirHiddenMembers.shownAgainAt
        savedShownAgain = AirHiddenMembers.shownAgain
        hide([], shownAgain: [:])
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        use("en")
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
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        kept = []
        for folder in folders {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    // MARK: - U1, the cap and what the row says

    /// 99, 100 and 1 000 unread texts count 99, 100 and 100; the badge of the row writes "99", "99+" and "99+", and
    /// VoiceOver says what it writes, in English and in Arabic, never 100. Every language with the words says them of
    /// a text, the badge's.
    func testTheCountStopsAtAHundredAndTheRowSaysWhatItsBadgeWrites() throws {
        let bed = try Bed(self)
        for (texts, count, badge) in [(99, 99, "99"), (100, 100, "99+"), (1_000, 100, "99+")] {
            let chat = try bed.chat(group: false)
            try bed.store(try (0..<texts).map { index in
                try personText("text \(index)", ours: false, at: t0 + Double(index), in: chat)
            })
            try bed.readUpTo(t0 - 1, chat)
            XCTAssertEqual(ChatListContent.unreadCount(for: chat, submanagerGroups: bed.groups,
                                                       submanagerObjects: bed.objects), count, "\(texts) unread texts")
            for language in ["en", "ar"] {
                use(language)
                let entry = ChatBadgesTests.entry(id: "c\(texts)", unread: count)
                let row = ChatBadgesTests.row(entry, rightToLeft: language == "ar", style: .light)
                let shown = ChatBadgesTests.first(AirCountBadge.self, in: row)?.countText
                XCTAssertEqual(shown, AppDigits.local(badge), "the badge of \(texts) texts in \(language)")
                let spoken = AirRowCell.accessibilityText(for: entry, reach: "")
                XCTAssertTrue(spoken.contains(String(localized: "air_unread_a11y", AppDigits.local(badge))),
                              "\(language), \(texts) texts: \(spoken)")
                XCTAssertTrue(spoken.contains(language == "ar" ? "\u{0669}\u{0669}" : "99"), spoken)
                if count > 99 {
                    XCTAssertFalse(spoken.contains(AppDigits.number(count)), "\(language) says the count: \(spoken)")
                }
            }
            use("en")
        }
        XCTAssertTrue(AirRowCell.accessibilityText(for: ChatBadgesTests.entry(id: "c", unread: 250), reach: "")
            .contains("unread: 99+"))

        var checked = 0
        for language in Bundle.main.localizations {
            guard let path = Bundle.main.path(forResource: language, ofType: "lproj"),
                  let bundle = Bundle(path: path) else {
                continue
            }
            let words = bundle.localizedString(forKey: "air_unread_a11y", value: "\u{1}", table: nil)
            guard words != "\u{1}" else {
                continue
            }
            XCTAssertTrue(words.contains("%@") && !words.contains("%d"), "\(language): \(words)")
            checked += 1
        }
        XCTAssertGreaterThanOrEqual(checked, 37, "the languages that have the words")
    }

    // MARK: - U2, below the cap, by either name

    /// Below the cap the count is that of all the rows after the read date, of a person and of a group, with an album
    /// and its caption, a forwarded file and its line, ours, a line of the group and a row past its end: by == in a
    /// chat of a few rows, by LIKE once a thousand rows read before are in it.
    func testBelowTheCapTheCountIsThatOfAllTheRowsByEitherName() throws {
        for isGroup in [false, true] {
            for byLike in [false, true] {
                let bed = try Bed(self)
                let chat = try bed.chat(group: isGroup)
                if byLike {
                    try bed.store(try (0..<1_200).map { index in
                        try theirText("read \(index)", by: 1, at: t0 - 5_000 + Double(index), group: isGroup, in: chat)
                    })
                }
                try bed.store(try fewRows(isGroup: isGroup, in: chat))
                try bed.readUpTo(t0 - 1, chat)
                let what = "\(isGroup ? "a group" : "a person") by \(byLike ? "LIKE" : "==")"
                XCTAssertEqual(ChatListContent.namesByLike(chat.uniqueIdentifier, submanagerObjects: bed.objects), byLike,
                               what)
                assertCounts(chat, bed, isGroup ? 5 : 4, what)
                XCTAssertEqual(bed.objects.naming(of: chat), byLike ? "LIKE" : "==", what)
            }
        }
    }

    // MARK: - U3, an album cut by the edge

    /// A group's album cut by the edge of the rows read: its first item stored first, then 98 texts, then its last item
    /// and its caption. The first 100 rows read show the item and the caption apart, 100, where all the rows count 99:
    /// the album's file among them comes off the bound, and the count reads on to 99.
    func testAnAlbumCutByTheEdgeOfTheRowsReadDoesNotMakeTheCountAHundred() throws {
        let bed = try Bed(self)
        let group = try bed.chat(group: true)
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        let first = try groupFile(id: plan.itemIds[0], by: 0, at: t0 + 1, in: group)
        let texts = try (0..<98).map { index in
            try groupText("text \(index)", by: 1, at: t0 + 100 + Double(index), in: group)
        }
        let last = try groupFile(id: plan.itemIds[1], by: 0, at: t0 + 2, in: group)
        let caption = try groupText("Our trip", by: 0, at: t0 + 3, in: group)
        let stored = [first] + texts + [last, caption]
        try bed.store(stored)
        try bed.readUpTo(t0 - 1, group)
        try assertStoredOrder(group, bed, stored)
        assertCounts(group, bed, 99, "an album cut by the edge")
    }

    // MARK: - U4, past 2 000 rows read

    /// 50 texts of theirs stored first, then 3 000 of ours, which count nothing: the 2 000 rows read tell nothing, and
    /// the query counts the 50.
    func testPastTwoThousandRowsReadTheQueryCounts() throws {
        let bed = try Bed(self)
        let chat = try bed.chat(group: false)
        let theirs = try (0..<50).map { index in
            try personText("theirs \(index)", ours: false, at: t0 + Double(index), in: chat)
        }
        let ours = try (0..<3_000).map { index in
            try personText("ours \(index)", ours: true, at: t0 + 100 + Double(index), in: chat)
        }
        try bed.store(theirs + ours)
        try bed.readUpTo(t0 - 1, chat)
        let results = try XCTUnwrap(bed.objects.objects(for: .messageAbstract, predicate: bed.unreadPredicate(chat)))
        let capped = ChatListContent.cappedUnreadCount(of: results, isGroup: false) { _ in false }
        XCTAssertNil(capped.count, "2 000 rows of ours told a count")
        XCTAssertEqual(capped.read, 2_000, "the rows read")
        assertCounts(chat, bed, 50, "50 of theirs under 3 000 of ours")
    }

    // MARK: - U5, == or LIKE

    /// A chat is named by LIKE from 1 000 rows of its own that are a tenth of the messages of the profile, else by ==;
    /// never by LIKE when its id holds a sign LIKE reads as a pattern, which would count a chat whose id it matches.
    /// The counts are those of the query either way.
    func testTheChatIsNamedByLikeOnlyWhenItHoldsATenthOfTheMessagesAndNoPattern() throws {
        let bed = try Bed(self)
        let thousand = try bed.chat(group: false)
        let fewer = try bed.chat(group: false)
        let small = try bed.chat(group: false)
        try bed.store(try rows(1_000, unread: 10, in: thousand) + rows(999, unread: 10, in: fewer)
                      + rows(10, unread: 10, in: small))
        try bed.readUpTo(t0, thousand, fewer, small)
        for (chat, naming, what) in [(thousand, "LIKE", "1 000 rows of 2 009"), (fewer, "==", "999 rows"),
                                     (small, "==", "10 rows")] {
            assertCounts(chat, bed, 10, what)
            XCTAssertEqual(bed.objects.naming(of: chat), naming, what)
        }
        let large = try bed.chat(group: false)
        try bed.store(try rows(9_100, unread: 10, in: large))
        try bed.readUpTo(t0, large)
        for (chat, naming, what) in [(thousand, "==", "1 000 rows of 11 109"), (large, "LIKE", "9 100 rows of 11 109")] {
            assertCounts(chat, bed, 10, what)
            XCTAssertEqual(bed.objects.naming(of: chat), naming, what)
        }

        let patterned = try Bed(self)
        let star = try patterned.chat(group: false, id: "chat*1")
        let matched = try patterned.chat(group: false, id: "chatX1")
        try patterned.store(try rows(1_000, unread: 10, in: star) + rows(10, unread: 10, in: matched))
        try patterned.readUpTo(t0, star, matched)
        assertCounts(star, patterned, 10, "an id with a star")
        XCTAssertEqual(patterned.objects.naming(of: star), "==", "an id with a star")
        assertCounts(matched, patterned, 10, "the id it matches")
    }

    // MARK: - U6, rows a sync stored late

    /// Rows a sync brought, stored after rows newer by time, and three albums of a group cut by the edge of the rows
    /// read: the first item of each stored first, then 2 000 of ours, then 96 texts, then the last item and the caption
    /// of each. Each last item and its caption show apart among the rows read, 102 at the most read, where all of them
    /// count 99.
    func testAlbumsASyncStoredLateAndCutByTheEdgeDoNotMakeTheCountAHundred() throws {
        let bed = try Bed(self)
        let group = try bed.chat(group: true)
        let plans = try (0..<3).map { _ in try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true)) }
        let firsts = try plans.enumerated().map { album, plan in
            try groupFile(id: plan.itemIds[0], by: 0, at: t0 + 10 * Double(album), in: group)
        }
        let ours = try (0..<2_000).map { index in
            try groupText("ours \(index)", by: nil, at: t0 + 50 + Double(index) / 100, in: group)
        }
        let texts = try (0..<96).map { index in
            try groupText("text \(index)", by: 1, at: t0 + 1_000 + Double(index), in: group)
        }
        var synced: [OCTMessageAbstract] = []
        for (album, plan) in plans.enumerated() {
            synced.append(try groupFile(id: plan.itemIds[1], by: 0, at: t0 + 10 * Double(album) + 1, in: group))
            synced.append(try groupText("caption \(album)", by: 0, at: t0 + 10 * Double(album) + 2, in: group))
        }
        let stored = firsts + ours + texts + synced
        try bed.store(stored)
        try bed.readUpTo(t0 - 1, group)
        try assertStoredOrder(group, bed, stored)
        assertCounts(group, bed, 99, "albums a sync stored late")
    }

    // MARK: - U7, profiles at random

    /// 200 profiles at random, seed 4 800 on, of people and of groups: albums with captions and without, items left
    /// out, copies of items, another id on an index and another shape; forwarded files and circles with their lines,
    /// rows between, several files on one line; ours, lines of the group, rows past their end, synced and relayed rows,
    /// members hidden and shown again; the rows stored in an order at random, the read date anywhere. Each counts
    /// min(C4, 100); and of the rows that count, read as the count reads them, from the last stored, no first part has
    /// a lower bound above C4.
    func testProfilesAtRandomCountUpToAHundredAndNoBoundPassesTheirCount() throws {
        let bed = try Bed(self)
        var overTheCap = 0
        var underTheCap = 0
        for seed in 0..<200 {
            var dice = Dice(seed: 4_800 + UInt64(seed))
            let kind: Kind = seed % 10 == 9 ? .texts : (seed % 3 == 1 ? .albums : .mixed)
            let isGroup = seed % 4 != 0
            let chat = try bed.chat(group: isGroup)
            var rows = try randomRows(&dice, kind: kind, in: chat)
            dice.shuffle(&rows)
            try bed.store(rows)
            var hidden: [String] = []
            var shown: [String: TimeInterval] = [:]
            for key in UnreadCountCapTests.keys {
                if dice.chance(15) {
                    hidden.append(dice.chance(50) ? key : key.lowercased())
                }
                else if dice.chance(25) {
                    shown[key] = t0 + Double(dice.below(2_000))
                }
            }
            hide(hidden, shownAgain: shown)
            let lastRead = dice.chance(30) && !rows.isEmpty ? rows[dice.below(rows.count)].dateInterval : t0 - 1
            try bed.readUpTo(lastRead, chat)

            let what = "seed \(seed), \(kind), \(isGroup ? "a group" : "a person")"
            let withheld: (OCTMessageAbstract) -> Bool = {
                AirGroupTranscript.withholdsAuthor(of: $0, in: chat, groups: bed.groups)
            }
            let unread = bed.unread(chat)
            let all = unread.allObjects()
            let before = MediaAlbumLog.unreadCount(of: all, isGroup: isGroup, countsAsUnread: ChatListContent.countsAsUnread,
                                                   withheld: withheld)
            let c4 = ChatListContent.unreadCount(of: unread, isGroup: isGroup, lastRead: lastRead, now: Date(),
                                                 withheld: withheld)
            XCTAssertEqual(c4, before, "the query, \(what)")
            XCTAssertEqual(ChatListContent.unreadCount(for: chat, submanagerGroups: bed.groups,
                                                       submanagerObjects: bed.objects), min(c4, 100), what)
            if c4 > 100 {
                overTheCap += 1
            }
            else if c4 < 100 {
                underTheCap += 1
            }
            let newestFirst = Array(all.reversed()).filter(ChatListContent.countsAsUnread)
            for taken in stride(from: 1, through: newestFirst.count, by: 1) {
                let bound = ChatListContent.unreadLowerBound(of: Array(newestFirst[0..<taken].reversed()),
                                                             isGroup: isGroup, withheld: withheld)
                if bound > c4 {
                    XCTFail("the bound of the last \(taken) rows that count is \(bound), all of them count \(c4): \(what)")
                    break
                }
            }
        }
        XCTAssertGreaterThan(overTheCap, 0, "no profile counts more than 100")
        XCTAssertGreaterThan(underTheCap, 0, "no profile counts fewer than 100")
    }

    // MARK: - U8, two files of a forward cut from their line

    /// Two forwarded files that go with one line, of a person and of a group, cut from their line by the edge of the
    /// rows read: the line stored first, then 98 texts, then the two files. The first 100 rows read show the two files
    /// apart, 100, where all the rows count 99: the files without their line come off the bound, and the count reads
    /// on to 99.
    func testTwoFilesOfAForwardCutFromTheirLineDoNotMakeTheCountAHundred() throws {
        for isGroup in [false, true] {
            let bed = try Bed(self)
            let chat = try bed.chat(group: isGroup)
            let forward = try XCTUnwrap(ForwardLine.newForwardId())
            let lineId = isGroup ? nil : ForwardLine.tagHex(forwardId: forward, index: ForwardLine.lineIndex)
            let line = try isGroup ? groupText(UnreadCountCapTests.lineWords, by: 2, at: t0 + 3, in: chat)
                : personText(UnreadCountCapTests.lineWords, msgId: lineId, ours: false, at: t0 + 3, in: chat)
            let texts = try (0..<98).map { index in
                try theirText("text \(index)", by: 1, at: t0 + 100 + Double(index), group: isGroup, in: chat)
            }
            let files = try (1...2).map { place -> OCTMessageAbstract in
                let id = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex))
                return try isGroup ? groupFile(id: id, by: 2, at: t0 + Double(place), in: chat)
                    : personFile(id: id, ours: false, at: t0 + Double(place), in: chat)
            }
            let stored = [line] + texts + files
            try bed.store(stored)
            try bed.readUpTo(t0 - 1, chat)
            try assertStoredOrder(chat, bed, stored)
            assertCounts(chat, bed, 99, "two files of a forward cut from their line, \(isGroup ? "a group" : "a person")")
        }
    }

    // MARK: - U9, a group's album whole among the rows read, its caption apart

    /// A group's album of two with a caption, whole among the rows read with a copy of its last item in the place of
    /// the item, which is stored first, under 2 000 rows of ours: among the rows read the caption goes by the copy's
    /// time and shows apart, where all the rows give it to the album. Up to the 2 000 rows read the album and its
    /// caption show as two, 100, where all of them count 99: the album there whole comes off the bound by one, and the
    /// query counts the 99.
    func testAGroupsAlbumWholeAmongTheRowsReadWithItsCaptionApartDoesNotMakeTheCountAHundred() throws {
        let bed = try Bed(self)
        let group = try bed.chat(group: true)
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        let last = try groupFile(id: plan.itemIds[1], by: 0, at: t0 + 2, in: group)
        let ours = try (0..<2_000).map { index in
            try groupText("ours \(index)", by: nil, at: t0 + 50 + Double(index) / 100, in: group)
        }
        let texts = try (0..<98).map { index in
            try groupText("text \(index)", by: 1, at: t0 + 100 + Double(index), in: group)
        }
        let first = try groupFile(id: plan.itemIds[0], by: 0, at: t0 + 1, in: group)
        let copy = try groupFile(id: plan.itemIds[1], by: 0, at: t0 + 20, in: group)
        let caption = try groupText("Our trip", by: 0, at: t0 + 4, in: group)
        let stored = [last] + ours + texts + [first, copy, caption]
        try bed.store(stored)
        try bed.readUpTo(t0 - 1, group)
        try assertStoredOrder(group, bed, stored)
        assertCounts(group, bed, 99, "an album whole among the rows read, its caption apart")
    }

    // MARK: - Helpers

    /// What all the rows of `chat` after its read date count, the query (C4) and the count of the row, which stops at
    /// 100.
    private func assertCounts(_ chat: OCTChat, _ bed: Bed, _ expected: Int, _ what: String,
                              file: StaticString = #file, line: UInt = #line) {
        let withheld: (OCTMessageAbstract) -> Bool = {
            AirGroupTranscript.withholdsAuthor(of: $0, in: chat, groups: bed.groups)
        }
        let unread = bed.unread(chat)
        let before = MediaAlbumLog.unreadCount(of: unread.allObjects(), isGroup: chat.isGroup,
                                               countsAsUnread: ChatListContent.countsAsUnread, withheld: withheld)
        XCTAssertEqual(before, expected, "all the rows, \(what)", file: file, line: line)
        XCTAssertEqual(ChatListContent.unreadCount(of: unread, isGroup: chat.isGroup, lastRead: chat.lastReadDateInterval,
                                                   now: Date(), withheld: withheld),
                       expected, "the query, \(what)", file: file, line: line)
        XCTAssertEqual(ChatListContent.unreadCount(for: chat, submanagerGroups: bed.groups, submanagerObjects: bed.objects),
                       min(expected, 100), "the count, \(what)", file: file, line: line)
    }

    /// The rows of `chat` after its read date are in the table in the order they were stored, as the count, which
    /// reads them from the last, finds them: what the case is made of.
    private func assertStoredOrder(_ chat: OCTChat, _ bed: Bed, _ stored: [OCTMessageAbstract],
                                   file: StaticString = #file, line: UInt = #line) throws {
        let format = ChatListContent.namesByLike(chat.uniqueIdentifier, submanagerObjects: bed.objects)
            ? "chatUniqueIdentifier LIKE %@ AND dateInterval > %@" : "chatUniqueIdentifier == %@ AND dateInterval > %@"
        let predicate = NSPredicate(format: format, chat.uniqueIdentifier, NSNumber(value: chat.lastReadDateInterval))
        let results = try XCTUnwrap(bed.objects.objects(for: .messageAbstract, predicate: predicate))
        // The rows are of the app's own class, which `as?` to the tests' copy of it does not take
        // (GroupTestBed.appClass).
        let found: [String] = (0..<Int(results.count)).compactMap { index -> String? in
            let row = unsafeBitCast(results.object(at: UInt(index)) as AnyObject, to: OCTMessageAbstract.self)
            return row.uniqueIdentifier
        }
        let ids: [String] = stored.compactMap { $0.uniqueIdentifier }
        XCTAssertEqual(found, ids, "the rows are not in the table in the order stored", file: file, line: line)
    }

    private func use(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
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
        let objects: NamingObjects
        let groups: UnconfirmedRelayedGroups

        init(_ test: UnreadCountCapTests) throws {
            let folder = FileManager.default.temporaryDirectory
                .appendingPathComponent("unread-cap-\(UUID().uuidString)", isDirectory: true)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
            test.folders.append(folder)
            let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: folder.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
            objects = NamingObjects(realm: realmManager.realm)
            groups = UnconfirmedRelayedGroups()
            test.kept += [realmManager, objects, groups]
        }

        func chat(group: Bool, id: String? = nil) throws -> OCTChat {
            let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.isGroup = group
            if let id = id {
                chat.uniqueIdentifier = id
            }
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

        func readUpTo(_ date: TimeInterval, _ chats: OCTChat...) throws {
            let realm: RLMRealm = realmManager.realm
            realm.beginWriteTransaction()
            for chat in chats {
                chat.lastReadDateInterval = date
            }
            try realm.commitWriteTransaction()
        }

        func unreadPredicate(_ chat: OCTChat) -> NSPredicate {
            return NSPredicate(format: "chatUniqueIdentifier == %@ AND dateInterval > %@", chat.uniqueIdentifier,
                               NSNumber(value: chat.lastReadDateInterval))
        }

        /// The rows of `chat` after its read date, in the order of the table.
        func unread(_ chat: OCTChat) -> Results<OCTMessageAbstract> {
            return objects.messages(predicate: unreadPredicate(chat))
        }
    }

    /// The objects submanager of the tests, which keeps how each read of rows after a read date named its chat.
    private final class NamingObjects: OCTSubmanagerObjectsMock {
        private var formats: [String] = []

        override func objects(for type: OCTFetchRequestType, predicate: NSPredicate!) -> RLMResults<AnyObject>! {
            if type == .messageAbstract, let format = predicate?.predicateFormat, format.contains(" AND dateInterval > ") {
                formats.append(format)
            }
            return super.objects(for: type, predicate: predicate)
        }

        /// "LIKE" or "==": how the last read of the rows of `chat` after its read date named it.
        func naming(of chat: OCTChat) -> String? {
            let id: String = chat.uniqueIdentifier
            guard let format = formats.last(where: { $0.contains("\"" + id + "\"") }) else {
                return nil
            }
            if format.hasPrefix("chatUniqueIdentifier LIKE ") {
                return "LIKE"
            }
            return format.hasPrefix("chatUniqueIdentifier == ") ? "==" : format
        }
    }

    /// The groups submanager of the tests, which confirms the author of every row but one the history brought through
    /// a member that relayed it.
    private final class UnconfirmedRelayedGroups: OCTSubmanagerGroupsMock {
        override func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
            return message?.groupRelayerPubkey == nil
        }
    }

    // MARK: - Rows

    /// `count` texts of theirs to a person, all but the last `unread` dated before t0.
    private func rows(_ count: Int, unread: Int, in chat: OCTChat) throws -> [OCTMessageAbstract] {
        return try (0..<count).map { index in
            let read = index < count - unread
            return try personText("text \(index)", ours: false,
                                  at: read ? t0 - Double(count - index) : t0 + 1 + Double(index), in: chat)
        }
    }

    /// A few rows of every kind: a group's count 5 (an album of three with its caption, a text, a forwarded file with
    /// its line, an album of two without one, a text); a person's 4 (an album with its caption, a forwarded file and a
    /// circle with their lines, a text). Besides them ours, a line of the group and a row past its end.
    private func fewRows(isGroup: Bool, in chat: OCTChat) throws -> [OCTMessageAbstract] {
        let past = Int64((Date().timeIntervalSince1970 - 3_600) * 1000)
        var rows: [OCTMessageAbstract] = []
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        let forward = try XCTUnwrap(ForwardLine.newForwardId())
        let forwardId = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex))
        if isGroup {
            rows += try plan.itemIds.enumerated().map { place, id in
                try groupFile(id: id, by: 0, at: t0 + 10 + 0.5 * Double(place), in: chat)
            }
            rows.append(try groupText("Our trip", by: 0, at: t0 + 12, in: chat))
            rows.append(try groupText("Lovely", by: 1, at: t0 + 20, in: chat))
            rows.append(try groupText("ours", by: nil, at: t0 + 21, in: chat))
            let line = try groupText("Bilal joined", by: 1, at: t0 + 22, in: chat)
            line.groupSystemMessage = true
            rows.append(line)
            rows.append(try groupFile(id: forwardId, by: 2, at: t0 + 30, in: chat))
            rows.append(try groupText(UnreadCountCapTests.lineWords, by: 2, at: t0 + 31, in: chat))
            let gone = try groupText("gone", by: 2, at: t0 + 40, in: chat)
            gone.autoDeleteExpires = past
            rows.append(gone)
            let pair = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: false))
            rows += try pair.itemIds.enumerated().map { place, id in
                try groupFile(id: id, by: 1, at: t0 + 50 + Double(place), in: chat)
            }
            rows.append(try groupText("See you", by: 3, at: t0 + 60, in: chat))
            return rows
        }
        rows += try plan.itemIds.enumerated().map { place, id in
            try personFile(id: id, ours: false, at: t0 + 10 + Double(place), in: chat)
        }
        rows.append(try personText("Our trip", msgId: plan.captionId, ours: false, at: t0 + 30, in: chat))
        rows.append(try personFile(id: forwardId, ours: false, at: t0 + 50, in: chat))
        rows.append(try personText("Look at this", msgId: ForwardLine.tagHex(forwardId: forward, index: ForwardLine.lineIndex),
                                   ours: false, at: t0 + 70, in: chat))
        let circleId = try XCTUnwrap(ForwardLine.newForwardId())
        let circle = ForwardLine.forwardedCircle(try XCTUnwrap(VideoMessage.newTagHex(durationMs: 3_000)), forwardId: circleId)
        rows.append(try personFile(id: circle, ours: false, at: t0 + 90, in: chat))
        rows.append(try personText("A circle", msgId: ForwardLine.tagHex(forwardId: circleId, index: ForwardLine.lineIndex),
                                   ours: false, at: t0 + 91, in: chat))
        rows.append(try personText("ours", ours: true, at: t0 + 92, in: chat))
        let gone = try personText("gone", ours: false, at: t0 + 93, in: chat)
        gone.autoDeleteExpires = past
        rows.append(gone)
        rows.append(try personText("Hello", ours: false, at: t0 + 95, in: chat))
        return rows
    }

    private enum Kind {
        case mixed
        case albums
        case texts
    }

    /// Rows of every kind for `chat`, in bursts that put captions and lines at the ends of their 5 s and rows between
    /// a file and its line, some sorted away from their dates: of every kind (mixed), mostly albums of two with their
    /// captions (albums), or mostly texts, over 100 of them (texts).
    private func randomRows(_ dice: inout Dice, kind: Kind, in chat: OCTChat) throws -> [OCTMessageAbstract] {
        let isGroup = chat.isGroup
        let keys = UnreadCountCapTests.keys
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
        func album(by author: Int?, _ dice: inout Dice) throws {
            let count = kind == .albums ? (dice.chance(80) ? 2 : 3 + dice.below(2)) : 2 + dice.below(3)
            let hasCaption = dice.chance(kind == .albums ? 90 : 70)
            let plan = try XCTUnwrap(MediaAlbum.plan(count: count, videos: 0, hasCaption: hasCaption))
            var at = clock
            var last = clock
            for (index, id) in plan.itemIds.enumerated() where !dice.chance(8) {
                let shown = dice.chance(8) ? ForwardLine.forwardedAlbum(id) : id
                rows.append(try file(shown, by: author, at: at, &dice))
                if dice.chance(8) {
                    // The same item again, later.
                    rows.append(try file(shown, by: author, at: at + Double(dice.below(40)), &dice))
                }
                if dice.chance(5) {
                    // Another id on the same index.
                    var tag = plan.shape
                    tag.index = index
                    rows.append(try file(try XCTUnwrap(MediaAlbum.makeTag(tag)), by: author, at: at + 1, &dice))
                }
                last = at
                at += Double(dice.below(3))
            }
            if dice.chance(5) {
                // An item of the same album that says another shape.
                var tag = plan.shape
                tag.index = 0
                tag.count = count + 1
                tag.hasCaption = !hasCaption
                rows.append(try file(try XCTUnwrap(MediaAlbum.makeTag(tag)), by: author, at: at, &dice))
            }
            if dice.chance(80) {
                let by = dice.chance(85) ? author : dice.below(keys.count)
                let offsets: [TimeInterval] = [0, -0.0004, 0.5, 2, 4.999, 5, 5.0004, 5.002, 7]
                let caption = try text("caption", by: by, at: last + offsets[dice.below(offsets.count)], &dice)
                if !isGroup {
                    caption.messageText?.msgv3HashHex = plan.captionId
                }
                rows.append(caption)
            }
            clock = at
        }
        func forwarded(by author: Int?, _ dice: inout Dice) throws {
            let forward = try XCTUnwrap(ForwardLine.newForwardId())
            // Now and then two files go with one line.
            for _ in 0..<(dice.chance(12) ? 2 : 1) {
                let id: String
                if dice.chance(30) {
                    id = ForwardLine.forwardedCircle(try XCTUnwrap(VideoMessage.newTagHex(durationMs: 2_000)),
                                                     forwardId: forward)
                }
                else {
                    id = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex))
                }
                rows.append(try file(id, by: author, at: clock, &dice))
                clock += Double(dice.below(2))
            }
            if dice.chance(30) {
                let by = dice.chance(70) ? author : nil
                let between = try text("between", by: by, at: clock + Double(dice.below(100)), &dice)
                between.sortTimestamp = clock + 0.5
                rows.append(between)
            }
            if dice.chance(85) {
                let by = dice.chance(85) ? author : nil
                let offsets: [TimeInterval] = [0, 0.5, 2, 4.999, 5, 5.0004, 7]
                let line = try text(UnreadCountCapTests.lineWords, by: by, at: clock + offsets[dice.below(offsets.count)],
                                    &dice)
                if !isGroup {
                    line.messageText?.msgv3HashHex = ForwardLine.tagHex(forwardId: forward, index: ForwardLine.lineIndex)
                }
                if dice.chance(10) {
                    line.groupPrivateMessage = true
                }
                rows.append(line)
            }
        }

        let bursts: Int
        switch kind {
            case .mixed:
                bursts = 20 + dice.below(50)
            case .albums:
                bursts = 15 + dice.below(30)
            case .texts:
                bursts = 110 + dice.below(80)
        }
        for _ in 0..<bursts {
            clock += Double(dice.below(30))
            let author: Int? = dice.chance(kind == .texts ? 5 : 15) ? nil : dice.below(keys.count)
            if kind == .albums {
                if dice.chance(70) {
                    try album(by: author, &dice)
                }
                else {
                    rows.append(try text("plain", by: author, at: clock, &dice))
                }
                continue
            }
            if kind == .texts {
                switch dice.below(20) {
                    case 0:
                        try album(by: author, &dice)
                    case 1:
                        try forwarded(by: author, &dice)
                    default:
                        rows.append(try text("plain", by: author, at: clock, &dice))
                }
                continue
            }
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
                    try album(by: author, &dice)
                case 9, 10:
                    try forwarded(by: author, &dice)
                case 11:
                    rows.append(try file(nil, by: author, at: clock, &dice))
                default:
                    let words = dice.chance(50) ? "plain" : UnreadCountCapTests.lineWords
                    rows.append(try text(words, by: author, at: clock, &dice))
            }
        }
        return rows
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

    private func theirText(_ words: String, by author: Int, at date: TimeInterval, group: Bool,
                           in chat: OCTChat) throws -> OCTMessageAbstract {
        return try group ? groupText(words, by: author, at: date, in: chat)
            : personText(words, ours: false, at: date, in: chat)
    }

    /// A text of member `author` (of `keys`) of a group, as objcTox keeps a live one: their number, and their key in
    /// lower case on the row; ours (nil) has neither.
    private func groupText(_ words: String, by author: Int?, at date: TimeInterval, sort: TimeInterval? = nil,
                           in chat: OCTChat) throws -> OCTMessageAbstract {
        let row = try newRow(at: date, sort: sort, in: chat)
        if let author = author {
            row.groupSenderPeerId = Int32(3 + author)
            row.groupPrivatePeerPubkey = UnreadCountCapTests.keys[author].lowercased()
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
            file.groupSenderPubkey = UnreadCountCapTests.keys[author].lowercased()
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

    /// Fisher and Yates.
    mutating func shuffle<T>(_ items: inout [T]) {
        guard items.count > 1 else {
            return
        }
        for index in stride(from: items.count - 1, to: 0, by: -1) {
            items.swapAt(index, below(index + 1))
        }
    }
}
