// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): the line under a chat's name of a photo, a video, a voice
/// message and an album opens with the glyph of its kind, and that of a picture or an album with its caption says the
/// caption's words, whichever of its messages is the last; a screen reader hears the kind before the words. By the
/// cases the clients share (tools/chatlist-line/caption_vectors.json), each put in a profile of the test's own as
/// objcTox keeps its rows, as ReplyCaptionTests puts the cases of tools/replies, and read by the list of chats of the
/// phone and by that of the iPad. A test goes through a whole set and lists every case that differs.
final class ChatListCaptionTests: XCTestCase {
    /// Whole seconds, a day back: no album of a case still moves.
    fileprivate static let start = Date().timeIntervalSince1970.rounded() - 86_400
    fileprivate static let keys: [String: String] = [
        "me": String(repeating: "A1", count: 28) + "AAAA0001",
        "A": String(repeating: "B2", count: 28) + "BBBB0002",
        "B": String(repeating: "C3", count: 28) + "CCCC0003",
    ]
    /// The names the members of a group came with.
    fileprivate static let names: [String: String] = ["A": "Zayd", "B": "Nadia"]
    fileprivate static let peers: [String: Int32] = ["A": 7, "B": 8]
    /// The files of the kinds of the cases, by their names.
    fileprivate static let fileNames: [String: String] = [
        "photo": "photo.jpg",
        "video": "video.mp4",
        "voice": "voice_63733C12.file.m4a",
        "circle": "circle_0a1b2c3d.mp4",
    ]
    private static let groupId = "0102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F20"
    /// What an attachment is in the string of a text.
    private static let attachment = "\u{FFFC}"

    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var savedKeys: (() -> [String])?
    private var savedFilter = AirFilter.all
    private var directories: [URL] = []
    private var kept: [AnyObject] = []

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
        savedKeys = AirHiddenMembers.keys
        AirHiddenMembers.keys = { [] }
        // Every row of the list.
        savedFilter = AirFilter.current
        AirFilter.current = .all
        ChatListMedia.forgetAll()
    }

    override func tearDown() {
        ChatListMedia.forgetAll()
        if let keys = savedKeys {
            AirHiddenMembers.keys = keys
        }
        AirFilter.current = savedFilter
        // The realm managers go before their files.
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The vectors

    /// The vectors are those of the contract, their glyphs the kit's icons the app holds, and what is said of a caption
    /// a label and what it labels, as SPOKEN.md joins them in English.
    func testTheVectorsAreTheContractsAndTheirGlyphsTheKitsIcons() throws {
        let vectors = try Self.vectors()
        XCTAssertEqual(vectors["contract"] as? String, "docs/CHATLIST-LINE.md")
        XCTAssertEqual(Self.int(vectors["section"]), 5)
        XCTAssertEqual(Self.int(vectors["version"]), 1)
        XCTAssertEqual(Self.int64(vectors["captionMs"]), MediaAlbum.captionWindowMs)
        let glyphs = try XCTUnwrap(vectors["glyphs"] as? [String: String])
        XCTAssertEqual(glyphs, ["photo": ChatListMedia.Glyph.image.rawValue, "video": ChatListMedia.Glyph.video.rawValue,
                                "voice": ChatListMedia.Glyph.mic.rawValue, "album": ChatListMedia.Glyph.images.rawValue])
        for name in glyphs.values {
            XCTAssertNotNil(ChatListMedia.Glyph(rawValue: name), name)
            XCTAssertNotNil(AirIcon.image(name, side: KQSize.iconSmall), "the kit's icon \(name) is not in the app")
        }
        XCTAssertEqual(vectors["spokenFormat"] as? String, "%1$s" + SpokenJoin.english.afterLabel + "%2$s")
        XCTAssertEqual(try Self.cases().count, 46)
    }

    /// Every case in the list of chats of the phone: the glyph of the row, the member before it in a group, its words,
    /// what is said of them, and the caption the line found; as the row draws them and says them.
    func testEveryCaseOnThePhone() throws {
        var differ: [String] = []
        for one in try Self.cases() {
            let world = try open(one)
            differ += try phoneDifferences(one, world)
        }
        XCTAssertEqual(differ, [], differ.joined(separator: "\n"))
    }

    /// Every case in the list of chats of the iPad: the glyph and the words of the row, and what it says of them first.
    func testEveryCaseOnTheIPad() throws {
        var differ: [String] = []
        for one in try Self.cases() {
            differ += try ipadDifferences(one, try open(one))
        }
        XCTAssertEqual(differ, [], differ.joined(separator: "\n"))
    }

    /// KHANDAQ (inbox #285, docs/CHATLIST-LINE.md rule 8, version 3): every case of a chat with a person in the list of
    /// chats of the phone, its rows stored as they came to the phone, the one that came last the chat's last message,
    /// as objcTox keeps it: the line is the case's, that of the message the conversation shows last.
    func testEveryCaseOfAPersonOnThePhoneWithItsRowsAsTheyCame() throws {
        var differ: [String] = []
        var cameOtherwise = 0
        for one in try Self.cases() where !one.group && !one.saved {
            let world = try open(one, asTheyCame: true)
            if world.last?.uniqueIdentifier != world.rows[Self.int(one.log.last?["row"])]?.uniqueIdentifier {
                cameOtherwise += 1
            }
            differ += try phoneDifferences(one, world)
        }
        XCTAssertGreaterThanOrEqual(cameOtherwise, 2, "no case came in another order than its conversation shows")
        XCTAssertEqual(differ, [], differ.joined(separator: "\n"))
    }

    /// The same in the list of chats of the iPad.
    func testEveryCaseOfAPersonOnTheIPadWithItsRowsAsTheyCame() throws {
        var differ: [String] = []
        for one in try Self.cases() where !one.group && !one.saved {
            differ += try ipadDifferences(one, try open(one, asTheyCame: true))
        }
        XCTAssertEqual(differ, [], differ.joined(separator: "\n"))
    }

    /// Rules 10 and 11: a picture and its caption, or an album and its caption, say the same whichever of their
    /// messages is the chat's last.
    func testTheLineIsTheSameWhicheverOfItsMessagesIsTheLast() throws {
        var differ: [String] = []
        var tried = 0
        for one in try Self.cases() where one.caption != nil {
            let world = try open(one)
            let lastRow = Self.int(one.log.last?["row"])
            for id in Self.shownTogether(one) where id != lastRow {
                try world.makeLast(try XCTUnwrap(world.rows[id], one.says))
                tried += 1
                differ += try phoneDifferences(one, world).map { "row \(id) the last: " + $0 }
            }
        }
        XCTAssertGreaterThanOrEqual(tried, 20, "the cases hold few pairs")
        XCTAssertEqual(differ, [], differ.joined(separator: "\n"))
    }

    // MARK: - The glyph

    /// Rule 9: the kit's icon at its small size, in the second ink of the row's appearance whatever the colour of the
    /// words, its middle on the middle of a capital, then a space; marked with its name, which no other character is.
    func testTheGlyphIsTheKitsIconAtItsSmallSizeInTheSecondInkOnTheLetters() throws {
        let font = KQFont.font(.label, weight: 400)
        let light = UITraitCollection(userInterfaceStyle: .light)
        let dark = UITraitCollection(userInterfaceStyle: .dark)
        XCTAssertFalse(Self.same(ChatListMedia.ink(for: light), ChatListMedia.ink(for: dark)),
                       "the second ink is one in both appearances")
        for traits in [light, dark] {
            let ink = KQColor.ink2.resolvedColor(with: traits)
            for glyph in [ChatListMedia.Glyph.image, .video, .mic, .images] {
                let drawn = ChatListMedia.drawn(glyph, font: font, color: KQColor.ink, ink: ChatListMedia.ink(for: traits))
                XCTAssertEqual(drawn.string, Self.attachment + " ")
                XCTAssertEqual(Self.glyphs(in: drawn), [glyph.rawValue])
                guard drawn.length == 2 else {
                    continue
                }
                let attachment = try XCTUnwrap(drawn.attribute(.attachment, at: 0, effectiveRange: nil) as? NSTextAttachment)
                XCTAssertEqual(attachment.bounds.width, KQSize.iconSmall)
                XCTAssertEqual(attachment.bounds.height, KQSize.iconSmall)
                XCTAssertEqual(attachment.bounds.midY, font.capHeight / 2, accuracy: 0.5, "\(glyph) is not on the letters")
                let image = try XCTUnwrap(attachment.image, "\(glyph) has no picture")
                XCTAssertEqual(image.size, CGSize(width: KQSize.iconSmall, height: KQSize.iconSmall))
                let pixels = Self.inkOfPixels(image)
                XCTAssertFalse(pixels.isEmpty, "\(glyph) draws nothing")
                XCTAssertTrue(pixels.allSatisfy { Self.near($0, ink) }, "\(glyph) is not in the second ink")
                XCTAssertTrue((drawn.attribute(.foregroundColor, at: 1, effectiveRange: nil) as? UIColor) === KQColor.ink,
                              "the space after \(glyph) is not in the colour of the words")
            }
        }

        // In a row of a group with unread messages: the member and the dot, the glyph in the second ink, the words in
        // ink.
        let entry = AirEntry(id: "g", kind: .group, title: "Book club", reach: .group(online: 2),
                             preview: "The sea this morning", previewStyle: .message, lastDelivery: nil, timeText: "12:22",
                             activity: 1, transitCount: 0, unreadCount: 3, isFavorite: false, avatarData: nil, tone: 1,
                             previewAuthor: "Zayd", previewGlyph: .image, previewKind: "Photo")
        let text = AirRowCell.previewText(for: entry, font: font, color: AirRowCell.previewColor(for: entry), traits: light)
        let head = NameDisplay.isolate("Zayd") + ForwardHeaders.dot
        XCTAssertEqual(text.string, head + Self.attachment + " The sea this morning")
        let at = (head as NSString).length
        XCTAssertEqual(text.attribute(ChatListMedia.glyphKey, at: at, effectiveRange: nil) as? String, "image")
        let attachment = try XCTUnwrap(text.attribute(.attachment, at: at, effectiveRange: nil) as? NSTextAttachment)
        let pixels = Self.inkOfPixels(try XCTUnwrap(attachment.image))
        XCTAssertTrue(!pixels.isEmpty && pixels.allSatisfy { Self.near($0, KQColor.ink2.resolvedColor(with: light)) },
                      "the glyph of a row with unread messages is not in the second ink")
        XCTAssertTrue((text.attribute(.foregroundColor, at: text.length - 1, effectiveRange: nil) as? UIColor) === KQColor.ink)
        let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
        cell.configure(with: entry, photo: nil)
        let said = cell.accessibilityLabel ?? ""
        XCTAssertTrue(said.contains(NameDisplay.spokenName("Zayd") + SpokenJoin.english.parts + "Photo: The sea this morning"),
                      said)
        XCTAssertFalse(said.contains(Self.attachment), said)
    }

    // MARK: - As the rows change

    /// The line changes as the caption comes, says its words as they are when they are edited, and goes back to the
    /// photo when the caption is deleted: what the list keeps of a search goes with the rows.
    func testTheLineChangesAsTheCaptionComesAndGoes() throws {
        let world = try open(Case(says: "a photo", group: false, saved: false,
                                  log: [["row": 1, "kind": "photo", "author": "A", "confirmed": true, "ms": 0]], line: [:]))
        var entry = try phoneEntry(of: world)
        XCTAssertEqual(entry.previewGlyph, .image)
        XCTAssertEqual(entry.preview, "Photo")
        XCTAssertNil(entry.previewKind)

        let caption = try world.add(["row": 2, "kind": "text", "author": "A", "confirmed": true, "ms": 1_000,
                                     "words": "The sea this morning"])
        entry = try phoneEntry(of: world)
        XCTAssertEqual(entry.previewGlyph, .image)
        XCTAssertEqual(entry.preview, "The sea this morning")
        XCTAssertEqual(entry.previewKind, "Photo")

        let realm = world.realm
        realm.beginWriteTransaction()
        caption.messageText?.text = "The sea at noon"
        caption.edited = true
        try realm.commitWriteTransaction()
        entry = try phoneEntry(of: world)
        XCTAssertEqual(entry.preview, "The sea at noon")

        world.realmManager.removeMessages([caption])
        entry = try phoneEntry(of: world)
        XCTAssertEqual(entry.previewGlyph, .image)
        XCTAssertEqual(entry.preview, "Photo")
        XCTAssertNil(entry.previewKind)
    }

    /// Words of a member, then their photo a second older that the history of the group brought after them: the
    /// conversation shows the two as one message, and the line says so while its last message stays the words.
    func testWordsWhosePictureCameAfterThemTakeItsGlyph() throws {
        let world = try open(Case(says: "words", group: true, saved: false,
                                  log: [["row": 2, "kind": "text", "author": "A", "confirmed": true, "ms": 1_000,
                                         "words": "The sea this morning"]], line: [:]))
        let words = try XCTUnwrap(world.last)
        var entry = try phoneEntry(of: world)
        XCTAssertNil(entry.previewGlyph)
        XCTAssertEqual(entry.preview, "The sea this morning")

        let photo = try world.add(["row": 1, "kind": "photo", "author": "A", "confirmed": true, "ms": 0], last: false)
        let realm = world.realm
        realm.beginWriteTransaction()
        photo.groupHistorySync = true
        try realm.commitWriteTransaction()
        XCTAssertEqual(world.chat.lastMessage?.uniqueIdentifier, words.uniqueIdentifier)
        entry = try phoneEntry(of: world)
        XCTAssertEqual(entry.previewGlyph, .image)
        XCTAssertEqual(entry.preview, "The sea this morning")
        XCTAssertEqual(entry.previewKind, "Photo")
        XCTAssertEqual(entry.previewAuthor, "Zayd")
    }

    /// Rule 10: in a group, words of another member right after a photo are no caption of it.
    func testAMembersWordsRightAfterAnothersPhotoAreNoCaption() throws {
        let world = try open(Case(says: "another member", group: true, saved: false, log: [
            ["row": 1, "kind": "photo", "author": "A", "confirmed": true, "ms": 0],
            ["row": 2, "kind": "text", "author": "B", "confirmed": true, "ms": 1_000, "words": "Nice"],
        ], line: [:]))
        let entry = try phoneEntry(of: world)
        XCTAssertNil(entry.previewGlyph)
        XCTAssertEqual(entry.preview, "Nice")
        XCTAssertEqual(entry.previewAuthor, "Nadia")
        XCTAssertNil(ChatListMedia.of(try XCTUnwrap(world.last), in: world.chat, groups: world.groups))
    }

    /// Rule 9: a draft and typing have no glyph, whatever the last message is.
    func testADraftAndTypingHaveNoGlyph() throws {
        let world = try open(Case(says: "a photo and its caption", group: false, saved: false, log: [
            ["row": 1, "kind": "photo", "author": "A", "confirmed": true, "ms": 0],
            ["row": 2, "kind": "text", "author": "A", "confirmed": true, "ms": 1_000, "words": "The sea this morning"],
        ], line: [:]))
        let realm = world.realm
        realm.beginWriteTransaction()
        world.chat.enteredText = "Words begun"
        try realm.commitWriteTransaction()
        var entry = try phoneEntry(of: world)
        XCTAssertEqual(entry.previewStyle, .draft)
        XCTAssertNil(entry.previewGlyph)
        XCTAssertNil(entry.previewKind)

        realm.beginWriteTransaction()
        world.chat.enteredText = nil
        world.friend?.isTyping = true
        try realm.commitWriteTransaction()
        entry = try phoneEntry(of: world)
        XCTAssertEqual(entry.previewStyle, .typing)
        XCTAssertNil(entry.previewGlyph)
        XCTAssertNil(entry.previewKind)
    }

    // MARK: - What a build costs

    /// What the line costs the list of the phone: 200 chats, every fifth a group, each a photo and its caption, the
    /// caption the chat's last message. The first build searches the rows of each chat once, a build again none, a
    /// build with nothing kept each chat again, and a build after a photo and its caption in one chat that chat alone;
    /// every row opens with the glyph of the photo and says the words of its caption. Each build after the first is the
    /// one a change of the filter makes, which builds the rows of every chat as any build does (makeEntries), at once.
    /// The times of the builds go to the log ("T256 ios list").
    func testTheListSearchesTheRowsOfAChatOnceUntilTheyChange() throws {
        let count = 200
        let realmManager = try profile()
        let realm: RLMRealm = realmManager.realm
        let groups = CaptionGroups()
        groups.realm = realm
        kept.append(groups)
        var chats: [(chat: OCTChat, friend: OCTFriend?, group: Bool)] = []
        for index in 0 ..< count {
            let id = String(format: "%064lX", index + 1)
            if index % 5 == 4 {
                chats.append((try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: UInt32(index), chatIdHex: id,
                                                                              groupName: "Group \(index)",
                                                                              privacyState: .private)), nil, true))
            }
            else {
                let person = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
                person.nickname = "Person \(index)"
                person.publicKey = id
                person.capabilities2 = ""
                realmManager.add(person)
                chats.append((try XCTUnwrap(realmManager.getOrCreateChat(with: person)), person, false))
            }
        }
        realm.beginWriteTransaction()
        for (index, one) in chats.enumerated() {
            try picture(withCaption: "Caption \(index)", at: Int64(index) * 10_000, in: one.chat, friend: one.friend,
                        group: one.group, realm: realm)
        }
        try realm.commitWriteTransaction()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let chatsOfTheList = OCTSubmanagerChatsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        kept += [objects, chatsOfTheList, friends]
        ChatListMedia.forgetAll()

        var times: [String] = []
        var searched: [Int] = []
        func timed(_ what: String, _ build: () -> Void) {
            let searches = ChatListMedia.searches
            let began = ProcessInfo.processInfo.systemUptime
            build()
            let took = (ProcessInfo.processInfo.systemUptime - began) * 1000
            searched.append(ChatListMedia.searches - searches)
            times.append("\(what) \(String(format: "%.1f", took)) ms, \(ChatListMedia.searches - searches) searches")
        }
        var made: AirListDataSource?
        timed("the first build, with the start of the list") {
            made = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: UITableView(),
                                     submanagerChats: chatsOfTheList, submanagerGroups: groups, submanagerObjects: objects,
                                     submanagerFriends: friends)
        }
        let list = try XCTUnwrap(made)
        kept.append(list)
        timed("a build again") {
            list.setFilter(.favorites)
        }
        timed("a build with nothing kept") {
            ChatListMedia.forgetAll()
            list.setFilter(.all)
        }
        let changed = chats[6]
        realm.beginWriteTransaction()
        try picture(withCaption: "Caption again", at: Int64(count) * 10_000, in: changed.chat, friend: changed.friend,
                    group: changed.group, realm: realm)
        try realm.commitWriteTransaction()
        timed("a build after a photo and its caption in one chat") {
            list.setFilter(.favorites)
        }
        list.setFilter(.all)
        print("T256 ios list of \(count) chats, each a photo and its caption: " + times.joined(separator: "; "))
        XCTAssertEqual(searched, [count, 0, count, 1], times.joined(separator: "; "))

        let ids = Set(chats.map { $0.chat.uniqueIdentifier as String })
        var rows = 0
        var wrong: [String] = []
        for (section, content) in list.snapshot.sections.enumerated() {
            for row in content.items.indices {
                guard let entry = list.snapshot.entry(at: IndexPath(row: row, section: section)), ids.contains(entry.id) else {
                    continue
                }
                rows += 1
                if entry.previewGlyph != .image || !entry.preview.hasPrefix("Caption ") || entry.previewKind != "Photo" {
                    wrong.append("\(entry.title): \(entry.previewGlyph?.rawValue ?? "no glyph") \"\(entry.preview)\"")
                }
            }
        }
        XCTAssertEqual(rows, count)
        XCTAssertEqual(wrong, [], wrong.prefix(5).joined(separator: "\n"))
    }

    /// A photo of the person of `chat` or of a member of the group at `ms` of the case, and its caption `words` a second
    /// after it, the chat's last message; in a write.
    private func picture(withCaption words: String, at ms: Int64, in chat: OCTChat, friend: OCTFriend?, group: Bool,
                         realm: RLMRealm) throws {
        let one = Case(says: words, group: group, saved: false, log: [], line: [:])
        let photo = try Self.store(["kind": "photo", "author": "A", "ms": NSNumber(value: ms)], of: one, in: chat,
                                   friend: friend, plans: [:])
        let caption = try Self.store(["kind": "text", "author": "A", "ms": NSNumber(value: ms + 1_000), "words": words],
                                     of: one, in: chat, friend: friend, plans: [:])
        realm.add(photo)
        realm.add(caption)
        chat.lastMessage = caption
        chat.lastActivityDateInterval = caption.dateInterval
    }

    // MARK: - A case in a profile

    fileprivate struct Case {
        let says: String
        let group: Bool
        let saved: Bool
        let log: [[String: Any]]
        let line: [String: Any]

        var glyph: String? {
            return line["glyph"] as? String
        }

        var author: String? {
            return line["author"] as? String
        }

        var caption: Int? {
            return (line["caption"] as? NSNumber)?.intValue
        }

        var words: String? {
            return line["words"] as? String
        }

        var spoken: String? {
            return line["spoken"] as? String
        }
    }

    /// A case in a profile of its own: its chat, its rows by their number in the case, and the groups of the profile.
    fileprivate final class World {
        let realmManager: OCTRealmManager
        let chat: OCTChat
        let friend: OCTFriend?
        let groups: CaptionGroups
        let one: Case
        let plans: [Int: MediaAlbum.Plan]
        private(set) var rows: [Int: OCTMessageAbstract] = [:]
        private(set) var last: OCTMessageAbstract?

        init(realmManager: OCTRealmManager, chat: OCTChat, friend: OCTFriend?, groups: CaptionGroups, one: Case,
             plans: [Int: MediaAlbum.Plan]) {
            self.realmManager = realmManager
            self.chat = chat
            self.friend = friend
            self.groups = groups
            self.one = one
            self.plans = plans
        }

        var realm: RLMRealm {
            return realmManager.realm
        }

        /// Stores `row` of the case as objcTox keeps it, the chat's last message unless `last` is false.
        @discardableResult
        func add(_ row: [String: Any], last: Bool = true) throws -> OCTMessageAbstract {
            let realm = self.realm
            realm.beginWriteTransaction()
            let message = try ChatListCaptionTests.store(row, of: one, in: chat, friend: friend, plans: plans)
            realm.add(message)
            if row["confirmed"] as? Bool == false {
                groups.unconfirmed.insert(message.uniqueIdentifier)
            }
            if last {
                chat.lastMessage = message
                chat.lastActivityDateInterval = message.dateInterval
            }
            try realm.commitWriteTransaction()
            rows[ChatListCaptionTests.int(row["row"])] = message
            if last {
                self.last = message
            }
            return message
        }

        /// Makes `message` the chat's last message.
        func makeLast(_ message: OCTMessageAbstract) throws {
            let realm = self.realm
            realm.beginWriteTransaction()
            chat.lastMessage = message
            try realm.commitWriteTransaction()
            last = message
        }

        /// Makes the row that came last the chat's last message, and its place in the list, as objcTox keeps those of
        /// a chat with a person: by when each came (dateInterval); of rows that came at once, the later in the log.
        func makeLastTheRowThatCameLast() throws {
            var came: OCTMessageAbstract?
            for row in one.log {
                if let message = rows[ChatListCaptionTests.int(row["row"])],
                   message.dateInterval >= came?.dateInterval ?? -TimeInterval.greatestFiniteMagnitude {
                    came = message
                }
            }
            guard let message = came else {
                return
            }
            let realm = self.realm
            realm.beginWriteTransaction()
            chat.lastMessage = message
            chat.lastActivityDateInterval = message.dateInterval
            try realm.commitWriteTransaction()
            last = message
        }
    }

    /// A profile of the test's own, gone with the test; nothing kept of a search before it.
    private func profile() throws -> OCTRealmManager {
        ChatListMedia.forgetAll()
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("chatlist-caption-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        return realmManager
    }

    /// The case `one` in a profile of its own, each of its rows the chat's last message in the order of its log; or,
    /// `asTheyCame`, the row that came last (World.makeLastTheRowThatCameLast).
    private func open(_ one: Case, asTheyCame: Bool = false) throws -> World {
        let realmManager = try profile()
        let chat: OCTChat
        var friend: OCTFriend?
        if one.group {
            chat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 12, chatIdHex: Self.groupId,
                                                                   groupName: "Book club", privacyState: .private))
        }
        else if one.saved {
            chat = try XCTUnwrap(realmManager.getOrCreateSavedMessagesChat())
        }
        else {
            let person = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            person.nickname = "Zayd"
            person.publicKey = Self.keys["A"] ?? ""
            person.capabilities2 = ""
            realmManager.add(person)
            chat = try XCTUnwrap(realmManager.getOrCreateChat(with: person))
            friend = person
        }
        // The ids of the items of each album, and the caption of one to a person.
        var plans: [Int: MediaAlbum.Plan] = [:]
        for row in one.log {
            guard let album = row["album"] as? [String: Any], plans[Self.int(album["of"])] == nil else {
                continue
            }
            plans[Self.int(album["of"])] = try XCTUnwrap(MediaAlbum.plan(count: Self.int(album["count"]),
                                                                         videos: Self.int(album["videos"]),
                                                                         hasCaption: album["caption"] as? Bool ?? false))
        }
        let groups = CaptionGroups()
        groups.realm = realmManager.realm
        kept.append(groups)
        let world = World(realmManager: realmManager, chat: chat, friend: friend, groups: groups, one: one, plans: plans)
        for row in one.log {
            try world.add(row, last: !asTheyCame)
        }
        if asTheyCame {
            try world.makeLastTheRowThatCameLast()
        }
        return world
    }

    /// A row of a case as objcTox keeps it: a member of a group by the key the entry kept, its name and a number of
    /// their own; the person, or we; an item of an album by its id, the caption of an album to a person by its own.
    fileprivate static func store(_ row: [String: Any], of one: Case, in chat: OCTChat, friend: OCTFriend?,
                                  plans: [Int: MediaAlbum.Plan]) throws -> OCTMessageAbstract {
        let author = row["author"] as? String ?? "A"
        let ours = author == "me"
        let key = keys[author]
        let kind = row["kind"] as? String ?? "text"
        let album = row["album"] as? [String: Any]
        let plan = album.flatMap { plans[int($0["of"])] }
        let index = album.map { int($0["index"]) }
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = start + TimeInterval(int64(row["ms"])) / 1000
        message.sortTimestamp = message.dateInterval
        // KHANDAQ (23.12.2026, MESSAGE-TIME-AND-EDITS.md 2.4.4): a person's text that came after the whole second it
        // says, as objcTox stores it: that second, the moment it came, and its place by them.
        if !one.group, !ours, kind == "text", let arrived = row["arrived"] {
            let second = UInt32(message.dateInterval)
            message.tssent = TimeInterval(second)
            message.dateInterval = start + TimeInterval(int64(arrived)) / 1000
            message.sortTimestamp = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
                .sortTimestamp(ofTextWrittenInSecond: second, arrivedAt: message.dateInterval, afterALiveRow: false)
        }
        if one.group {
            message.groupSenderPeerId = ours ? 0 : peers[author] ?? 7
            message.groupHistorySync = row["confirmed"] as? Bool == false
            if row["private"] as? Bool == true {
                message.groupPrivateMessage = true
                // Ours goes to a member; another's came to us.
                message.groupPrivatePeerPubkey = (ours ? keys["B"] : key)?.lowercased()
            }
        }
        else if !ours {
            message.senderUniqueIdentifier = friend?.uniqueIdentifier
        }
        if kind == "text" || kind == "place" {
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = row["words"] as? String ?? ""
            text.isDelivered = true
            if one.group, !ours {
                text.groupSenderPubkey = key?.uppercased()
                text.groupPeerName = names[author]
            }
            if !one.group, index == -1 {
                text.msgv3HashHex = plan?.captionId
            }
            message.messageText = text
        }
        else {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            let name = row["name"] as? String ?? fileNames[kind] ?? "notes.pdf"
            file.fileName = name
            file.fileSize = 120_000
            file.internalFilePath = "Documents/chatlist-caption/\(name)"
            file.fileType = .ready
            var id: String?
            if let plan = plan, let index = index, index >= 0, index < plan.itemIds.count {
                id = plan.itemIds[index]
            }
            else if kind == "circle" {
                // A video message of 12 s, by the tag of its id.
                id = try XCTUnwrap(VideoMessage.newTagHex(durationMs: 12_000))
            }
            if one.group {
                file.groupMsgIdHashHex = id
                if !ours {
                    file.groupSenderPubkey = key?.lowercased()
                    file.groupPeerName = names[author]
                }
            }
            else {
                file.fileIdHex = id
            }
            message.messageFile = file
        }
        return message
    }

    // MARK: - The lists

    /// What differs of the row of the case on the phone, its chat's last message `world.last`, from what the case says.
    private func phoneDifferences(_ one: Case, _ world: World) throws -> [String] {
        var differ: [String] = []
        func check(_ what: String, _ got: String?, _ wanted: String?) {
            if got != wanted {
                differ.append("\(one.says) [\(what)] got \(got.map { "\"\($0)\"" } ?? "nil"), wanted "
                              + (wanted.map { "\"\($0)\"" } ?? "nil"))
            }
        }
        let last = try XCTUnwrap(world.last, one.says)
        let entry = try phoneEntry(of: world)
        let words = Self.words(of: one, last: last, in: world.chat)
        check("glyph", entry.previewGlyph?.rawValue, one.glyph)
        check("words", entry.preview, words)
        check("author", entry.previewAuthor, one.group ? one.author.flatMap { Self.names[$0] } ?? "" : "")
        check("spoken", entry.previewKind.map { $0 + SpokenJoin.english.afterLabel + entry.preview } ?? entry.preview,
              one.spoken ?? words)
        let found = ChatListMedia.of(last, in: world.chat, groups: world.groups)
        check("caption", found?.caption?.uniqueIdentifier, one.caption.flatMap { world.rows[$0]?.uniqueIdentifier })

        // The row as it draws its line and says it.
        let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
        cell.configure(with: entry, photo: nil)
        let author = entry.previewAuthor.isEmpty ? "" : NameDisplay.isolate(entry.previewAuthor) + ForwardHeaders.dot
        let drawn = author + (one.glyph == nil ? "" : Self.attachment + " ") + words
        let label = Self.labels(in: cell).first { $0.attributedText?.string == drawn }
        check("drawn", label?.attributedText?.string, drawn)
        check("drawn glyph", Self.glyphs(in: label?.attributedText).joined(separator: " "), one.glyph ?? "")
        let said = cell.accessibilityLabel ?? ""
        let spoken = one.spoken ?? words
        if !said.contains(SpokenJoin.english.parts + spoken + SpokenJoin.english.parts) || said.contains(Self.attachment) {
            differ.append("\(one.says) [said] \"\(said)\" does not say \"\(spoken)\"")
        }
        return differ
    }

    /// What differs of the row of the case on the iPad, its chat's last message `world.last`, from what the case says:
    /// the glyph and the words of the row, and what it says of them first.
    private func ipadDifferences(_ one: Case, _ world: World) throws -> [String] {
        var differ: [String] = []
        let last = try XCTUnwrap(world.last, one.says)
        let words = Self.words(of: one, last: last, in: world.chat)
        let drawn = (one.glyph == nil ? "" : Self.attachment + " ") + words
        let cell = try ipadCell(of: world)
        let label = Self.labels(in: cell).first { $0.attributedText?.string == drawn }
        if label == nil {
            differ.append("\(one.says) [drawn] no label says \"\(drawn)\"")
        }
        let glyphs = Self.glyphs(in: label?.attributedText)
        if glyphs != (one.glyph.map { [$0] } ?? []) {
            differ.append("\(one.says) [glyph] \(glyphs)")
        }
        let said = cell.accessibilityValue ?? ""
        let spoken = one.spoken ?? words
        if !said.hasPrefix(spoken + SpokenJoin.english.parts) || said.contains(Self.attachment) {
            differ.append("\(one.says) [said] \"\(said)\" does not open with \"\(spoken)\"")
        }
        return differ
    }

    /// The row of the chat of `world` in the list of chats of the phone, as the list builds it now.
    private func phoneEntry(of world: World) throws -> AirEntry {
        let realm = world.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: UITableView(),
                                     submanagerChats: chats, submanagerGroups: world.groups,
                                     submanagerObjects: objects, submanagerFriends: friends)
        kept += [chats, objects, friends, list]
        for (section, content) in list.snapshot.sections.enumerated() {
            for row in content.items.indices {
                if let entry = list.snapshot.entry(at: IndexPath(row: row, section: section)),
                   entry.id == world.chat.uniqueIdentifier {
                    return entry
                }
            }
        }
        return try XCTUnwrap(nil as AirEntry?, "the list of chats has no row of the chat of \(world.one.says)")
    }

    /// The row of the chat of `world` in the list of chats of the iPad, as the table asks for it.
    private func ipadCell(of world: World) throws -> UITableViewCell {
        let realm = world.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let table = UITableView(frame: CGRect(x: 0, y: 0, width: 420, height: 600))
        table.register(ChatListCell.self, forCellReuseIdentifier: ChatListCell.staticReuseIdentifier)
        let list = ChatListTableManager(theme: ThemeAppearance.resolvedTheme(), tableView: table,
                                        submanagerChats: chats, submanagerGroups: world.groups, submanagerObjects: objects)
        kept += [chats, objects, table, list]
        list.reloadRows()
        let at = try XCTUnwrap(list.row(ofChat: world.chat.uniqueIdentifier),
                               "the iPad's list has no row of the chat of \(world.one.says)")
        let cell = list.tableView(table, cellForRowAt: at)
        cell.frame = CGRect(x: 0, y: 0, width: 420, height: 72)
        cell.layoutIfNeeded()
        return cell
    }

    // MARK: - Reading

    /// The vectors of tools/chatlist-line/caption_vectors.json in the checkout the tests were built from.
    private static func vectors() throws -> [String: Any] {
        return try AppearanceCascadeTests.json("tools/chatlist-line/caption_vectors.json")
    }

    private static func cases() throws -> [Case] {
        let cases = try XCTUnwrap(try vectors()["cases"] as? [[String: Any]], "the vectors have no cases")
        return try cases.map { one in
            Case(says: one["says"] as? String ?? "",
                 group: one["group"] as? Bool ?? false,
                 saved: one["saved"] as? Bool ?? false,
                 log: try XCTUnwrap(one["log"] as? [[String: Any]]),
                 line: try XCTUnwrap(one["line"] as? [String: Any]))
        }
    }

    /// The words after the glyph: those the case says, else the line of the message as before this version.
    private static func words(of one: Case, last: OCTMessageAbstract, in chat: OCTChat) -> String {
        return one.words ?? ChatListContent.line(of: last, in: chat).replacingOccurrences(of: "\n", with: " ")
    }

    /// The rows the conversation shows as one message with the caption of `one`: every item of its album, or the
    /// picture beside the caption, and the caption.
    private static func shownTogether(_ one: Case) -> [Int] {
        guard let caption = one.caption else {
            return []
        }
        let items = one.log.filter { $0["album"] != nil && $0["kind"] as? String != "text" }.map { int($0["row"]) }
        if !items.isEmpty {
            return items + [caption]
        }
        guard let at = one.log.firstIndex(where: { int($0["row"]) == caption }) else {
            return [caption]
        }
        let pictures = [at - 1, at + 1].filter {
            one.log.indices.contains($0) && ["photo", "video"].contains(one.log[$0]["kind"] as? String ?? "")
        }
        return pictures.prefix(1).map { int(one.log[$0]["row"]) } + [caption]
    }

    fileprivate static func int(_ value: Any?) -> Int {
        return (value as? NSNumber)?.intValue ?? 0
    }

    private static func int64(_ value: Any?) -> Int64 {
        return (value as? NSNumber)?.int64Value ?? 0
    }

    /// Every label under `view`.
    private static func labels(in view: UIView) -> [UILabel] {
        return ((view as? UILabel).map { [$0] } ?? []) + view.subviews.flatMap { labels(in: $0) }
    }

    /// The glyphs `text` holds, by the kit's names, in their order.
    private static func glyphs(in text: NSAttributedString?) -> [String] {
        guard let text = text else {
            return []
        }
        var found: [String] = []
        text.enumerateAttribute(ChatListMedia.glyphKey, in: NSRange(location: 0, length: text.length),
                                options: []) { value, _, _ in
            if let name = value as? String {
                found.append(name)
            }
        }
        return found
    }

    /// The colours `image` draws, as red, green and blue of 0 to 255, of each pixel at least half covered.
    private static func inkOfPixels(_ image: UIImage) -> [(red: Int, green: Int, blue: Int)] {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 3
        format.opaque = false
        format.preferredRange = .standard
        let drawn = UIGraphicsImageRenderer(size: image.size, format: format).image { _ in
            image.draw(at: .zero)
        }
        guard let picture = drawn.cgImage, let space = CGColorSpace(name: CGColorSpace.sRGB),
              let context = CGContext(data: nil, width: picture.width, height: picture.height, bitsPerComponent: 8,
                                      bytesPerRow: picture.width * 4, space: space,
                                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
            return []
        }
        context.draw(picture, in: CGRect(x: 0, y: 0, width: picture.width, height: picture.height))
        guard let data = context.data else {
            return []
        }
        let count = picture.width * picture.height * 4
        let bytes = data.bindMemory(to: UInt8.self, capacity: count)
        var found: [(red: Int, green: Int, blue: Int)] = []
        for at in stride(from: 0, to: count, by: 4) where bytes[at + 3] >= 128 {
            let alpha = Int(bytes[at + 3])
            found.append((red: Int(bytes[at]) * 255 / alpha, green: Int(bytes[at + 1]) * 255 / alpha,
                          blue: Int(bytes[at + 2]) * 255 / alpha))
        }
        return found
    }

    /// Whether `pixel` is `colour`, within what drawing and the undoing of the alpha may move it.
    private static func near(_ pixel: (red: Int, green: Int, blue: Int), _ colour: UIColor) -> Bool {
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        guard colour.getRed(&red, green: &green, blue: &blue, alpha: &alpha) else {
            return false
        }
        let wanted = [red, green, blue].map { Int(($0 * 255).rounded()) }
        return abs(pixel.red - wanted[0]) <= 4 && abs(pixel.green - wanted[1]) <= 4 && abs(pixel.blue - wanted[2]) <= 4
    }

    private static func same(_ first: UIColor, _ second: UIColor) -> Bool {
        return first.cgColor == second.cgColor
    }
}

/// The groups of a case's profile: the rows of `unconfirmed` came with the history, their authors confirmed by nobody.
private final class CaptionGroups: OCTSubmanagerGroupsMock {
    var unconfirmed = Set<String>()

    override func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
        guard let message = message, !message.isInvalidated else {
            return true
        }
        return !unconfirmed.contains(message.uniqueIdentifier)
    }
}

/// KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 6): the row of a place in the list of a group's topics shows the
/// picture of that place with its caption, as the place shows them, whatever rows of another place come between them.
/// The list of chats of the iPad reads the topics a group holds as the phone's does: the line of the event of a topic
/// names the topic there too.
final class ChatListCaptionTopicTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed

    private var chatIds: [String] = []
    private var savedKeys: (() -> [String])?
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var kept: [AnyObject] = []
    private let timeFormatter = DateFormatter(type: .time)
    private let dateFormatter = DateFormatter(type: .relativeDate)

    override func setUpWithError() throws {
        try super.setUpWithError()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
        ForumTopicScreens.heldChanged(groupId: nil)
        ForumTopicScreens.forgetLeftGroups()
        savedKeys = AirHiddenMembers.keys
        AirHiddenMembers.keys = { [] }
        ChatListMedia.forgetAll()
    }

    override func tearDown() {
        for chatId in chatIds {
            ForumTopicScreens.groupGone(chatId)
        }
        chatIds = []
        kept = []
        if let keys = savedKeys {
            AirHiddenMembers.keys = keys
        }
        ForumTopicScreens.heldChanged(groupId: nil)
        ForumTopicScreens.forgetLeftGroups()
        ChatListMedia.forgetAll()
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testATopicsRowShowsThePictureOfItsPlaceWithItsCaption() throws {
        let (bed, groups, objects) = try topicsBed("caption")

        // Each place its own photo with its caption, by two members at once: a photo in General, a photo in Lessons
        // half a second after it, then the caption of each a second after its photo. Each caption stands where its
        // photo stands (docs/DESIGN-group-topics.md rule 33); the rows of one place come between those of the other.
        let photoOfLessons = try XCTUnwrap(OCTForumTopicRules.fileIdIn(Bed.photoOfGeneral, topic: Bed.lessons))
        try bed.store(try bed.file(Bed.memberA, Bed.t, Bed.photoOfGeneral, "photo.jpg"))
        try bed.store(try bed.file(Bed.memberB, Bed.t + 500, photoOfLessons, "photo.jpg"))
        let ofGeneral = try bed.store(try bed.text(Bed.memberA, Bed.t + 1_000, "The sea this morning"))
        let ofLessons = try bed.store(try bed.text(Bed.memberB, Bed.t + 1_500, Bed.topic(Bed.lessons, "Of Lessons")))
        XCTAssertNil(ofGeneral.forumTopic, "the caption of General stands in General")
        XCTAssertEqual(ofLessons.forumTopic, Bed.lessons, "the caption of Lessons stands in Lessons")

        // The row of each place shows what its conversation shows: its photo with its caption, by its author.
        let rows = ForumTopicListController.rows(of: bed.chat, groups: groups, objects: objects,
                                                 timeFormatter: timeFormatter, dateFormatter: dateFormatter)
        let general = try entry(.general, of: rows)
        XCTAssertEqual(general.previewGlyph, .image)
        XCTAssertEqual(general.preview, "The sea this morning")
        XCTAssertEqual(general.previewKind, "Photo")
        XCTAssertEqual(general.previewAuthor, bed.nameA)
        let lessons = try entry(.topic(Bed.lessons), of: rows)
        XCTAssertEqual(lessons.previewGlyph, .image)
        XCTAssertEqual(lessons.preview, "Of Lessons")
        XCTAssertEqual(lessons.previewKind, "Photo")
        XCTAssertEqual(lessons.previewAuthor, bed.nameB)
    }

    /// The list of chats of the iPad reads the topics the group holds, as the phone's list does: the line of the event
    /// of a topic closed names the topic, where it named an unnamed topic, and is said so.
    func testTheIPadsLineOfATopicsEventNamesTheTopicAsThePhonesDoes() throws {
        let (bed, groups, objects) = try topicsBed("ipad-event")
        let held = try TopicEvents.appTopic(openedAt: 1_798_106_300, opener: Bed.memberA, namedAt: 1_798_106_300,
                                            icon: nil, title: "Lessons", stateAt: 1_798_106_400, closed: true)
        groups.setForumTopicsHeld([Bed.lessons: held], in: bed.chat)
        let event = try bed.text(Bed.memberA, Bed.t + 1_000, TopicEvents.closeLessons(at: 1_798_106_400))
        event.forumTopicTaken = true
        try bed.store(event)
        let realm = bed.realm
        realm.beginWriteTransaction()
        bed.chat.lastMessage = event
        bed.chat.lastActivityDateInterval = event.dateInterval
        try realm.commitWriteTransaction()
        let line = String(localized: "air_forum_topic_event_close_format", NameDisplay.isolate("Lessons"))
        XCTAssertEqual(ChatListContent.preview(in: bed.chat, friend: nil, groups: groups).text, line,
                       "the phone's line of the event does not name its topic")

        let chats = OCTSubmanagerChatsMock(realm: realm)
        let table = UITableView(frame: CGRect(x: 0, y: 0, width: 420, height: 600))
        table.register(ChatListCell.self, forCellReuseIdentifier: ChatListCell.staticReuseIdentifier)
        let list = ChatListTableManager(theme: ThemeAppearance.resolvedTheme(), tableView: table,
                                        submanagerChats: chats, submanagerGroups: groups, submanagerObjects: objects)
        kept += [chats, table, list]
        list.reloadRows()
        let at = try XCTUnwrap(list.row(ofChat: bed.chat.uniqueIdentifier), "the iPad's list has no row of the group")
        let cell = list.tableView(table, cellForRowAt: at)
        cell.frame = CGRect(x: 0, y: 0, width: 420, height: 72)
        cell.layoutIfNeeded()
        let texts = Self.texts(in: cell)
        XCTAssertTrue(texts.contains(line), "the iPad's row says \(texts)")
        let said = cell.accessibilityValue ?? ""
        XCTAssertTrue(said.hasPrefix(line), said)
    }

    /// A profile of the test's own whose group has topics, with the managers of its lists.
    private func topicsBed(_ name: String) throws -> (ForumTopicBed, OCTSubmanagerGroupsMock, OCTSubmanagerObjectsMock) {
        let bed = try makeBed(name)
        try bed.knowTopics()
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = bed.realm
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        kept += [groups, objects]
        chatIds.append(bed.chat.uniqueIdentifier)
        ForumTopicReadStore.save([:], forChat: bed.chat.uniqueIdentifier)
        return (bed, groups, objects)
    }

    /// The row of `place` among `rows`.
    private func entry(_ place: ForumTopicPlace, of rows: (entries: [AirEntry], places: [ForumTopicPlace]),
                       file: StaticString = #filePath, line: UInt = #line) throws -> AirEntry {
        let index = try XCTUnwrap(rows.places.firstIndex(of: place), "no row of \(place)", file: file, line: line)
        return rows.entries[index]
    }

    /// What every label under `view` says.
    private static func texts(in view: UIView) -> [String] {
        return (((view as? UILabel)?.text).map { [$0] } ?? []) + view.subviews.flatMap { texts(in: $0) }
    }
}
