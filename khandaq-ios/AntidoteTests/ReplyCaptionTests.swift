// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #109, MSG-20): a reply to a photo or a video with a caption quotes the caption, and a tap on a quote of
/// the picture, of its caption or of any item of an album brings the bubble that shows them to the middle and lights it
/// whole, by the cases the clients share ("cases", "reply" and "light" of tools/replies/reply_vectors.json). Each case
/// is put in a profile of the test's own as objcTox keeps its rows, and its conversation is opened as the app opens it:
/// a group, or a chat with one person. A reply is begun on the row that shows the message, as a press on Reply begins
/// it, and a quote is tapped on a reply of ours in the log. A test goes through a whole set and lists every case that
/// differs.
final class ReplyCaptionTests: XCTestCase {
    /// Whole seconds, a day back: no album of a case still moves.
    private static let start = Date().timeIntervalSince1970.rounded() - 86_400
    private static let keys: [String: String] = [
        "me": String(repeating: "A1", count: 28) + "AAAA0001",
        "A": String(repeating: "B2", count: 28) + "BBBB0002",
        "B": String(repeating: "C3", count: 28) + "CCCC0003",
        "C": String(repeating: "D4", count: 28) + "DDDD0004",
        // KHANDAQ (GRP-29): members who relayed rows of the history ("via" of the cases of "relayed").
        "Z": String(repeating: "E5", count: 28) + "EEEE0005",
        "W": String(repeating: "97", count: 28) + "99990009",
    ]
    /// Our key in a group: one of its own.
    private static let groupSelf = String(repeating: "F6", count: 28) + "FFFF0006"
    private static let peers: [String: Int32] = ["A": 7, "B": 8, "C": 9]
    /// What the quote of a head that asks only for the row of its id says.
    private static let anyWords = "?"

    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var directories: [URL] = []
    private var window: UIWindow?
    private var kept: [AnyObject] = []

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
        // The light stands still without animations, so it is there whenever the main loop comes to it.
        UIView.setAnimationsEnabled(false)
    }

    override func tearDown() {
        close()
        UIView.setAnimationsEnabled(true)
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The sets

    /// Every case: the row that shows each message and whether it is folded into another, what a reply begun to a
    /// message quotes, and the row each head leads to.
    func testEveryCaseOfTheVectors() throws {
        try everyCase(of: try Self.cases())
    }

    /// KHANDAQ (inbox #153, docs/DESIGN-forward-multi.md section 5): the cases of texts forwarded right after a picture:
    /// a forwarded text is never a caption, and the plain caption a forward of a picture sends after it is.
    func testEveryCaseOfTheForwards() throws {
        try everyCase(of: try Self.cases(in: "forwards"))
    }

    /// KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): a person's words that came right after their picture,
    /// which the log stands before it at the second they say, are its caption all the same.
    func testEveryCaseOfTheLateCaptions() throws {
        try everyCase(of: try Self.cases(in: "late"))
    }

    /// KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 6): rows the history of a group brought,
    /// each with the member that relayed it: a picture and its words that nobody confirmed are one when they claim one
    /// author through one member, and so are the items of an album and their words; a row that names its author and
    /// one that names nobody never are, two that name their author are one whoever relayed them, and rows kept
    /// without that member take no caption, as before.
    func testEveryCaseOfTheRelayedRows() throws {
        try everyCase(of: try Self.cases(in: "relayed"))
    }

    /// KHANDAQ (23.12.2026, MSG-20): words flagged as a caption that a phone stood over a picture of the other side
    /// are not its caption: ours, flagged as they go (the caption of a document of ours here), and the person's,
    /// flagged by a backup of Android (the caption of a document of theirs).
    func testAFlaggedCaptionStoodOverAPictureOfTheOtherSideIsNotItsCaption() throws {
        try everyCase(of: [
            Case(says: "ours over the person's photo", group: false, log: [
                ["row": 1, "kind": "file", "author": "me", "ms": 0],
                ["row": 2, "kind": "text", "author": "me", "ms": 300, "words": "The tickets", "flagged": true,
                 "stamped": true],
                ["row": 3, "kind": "photo", "author": "A", "ms": 60_000],
            ], shownBy: [1: 1, 2: 2, 3: 3], quotes: [], taps: []),
            Case(says: "the person's over our photo", group: false, log: [
                ["row": 1, "kind": "file", "author": "A", "ms": 0],
                ["row": 2, "kind": "text", "author": "A", "ms": 300, "arrived": 300, "words": "The tickets",
                 "flagged": true],
                ["row": 3, "kind": "photo", "author": "me", "ms": 60_000],
            ], shownBy: [1: 1, 2: 2, 3: 3], quotes: [], taps: []),
        ])
    }

    /// KHANDAQ (23.12.2026, MSG-20): words of one side are never the late caption of a picture of the other, flagged as
    /// a caption and in the second they say as they are.
    func testALateCaptionIsNeverOfAPictureOfTheOtherSide() throws {
        let (screen, rows) = try openTwoSides()
        XCTAssertFalse(screen.isLateCaption(try XCTUnwrap(rows[2]), forFile: try XCTUnwrap(rows[1])),
                       "ours, the late caption of the person's photo")
        XCTAssertFalse(screen.isLateCaption(try XCTUnwrap(rows[4]), forFile: try XCTUnwrap(rows[3])),
                       "the person's, the late caption of our photo")
    }

    /// KHANDAQ (23.12.2026, MSG-20): words flagged as a caption right after a picture of the other side are not its
    /// caption: ours that went without their file, after the person's photo, and the person's a backup of Android
    /// flagged, after ours.
    func testAFlaggedCaptionRightAfterAPictureOfTheOtherSideIsNotItsCaption() throws {
        try everyCase(of: [
            Case(says: "ours after the person's photo", group: false, log: [
                ["row": 1, "kind": "photo", "author": "A", "ms": 0],
                ["row": 2, "kind": "text", "author": "me", "ms": 300, "words": "The tickets", "flagged": true,
                 "stamped": true],
            ], shownBy: [1: 1, 2: 2], quotes: [], taps: []),
            Case(says: "the person's after our photo", group: false, log: [
                ["row": 1, "kind": "photo", "author": "me", "ms": 0],
                ["row": 2, "kind": "text", "author": "A", "ms": 300, "arrived": 300, "words": "The tickets",
                 "flagged": true],
            ], shownBy: [1: 1, 2: 2], quotes: [], taps: []),
        ])
        let (screen, rows) = try openTwoSides()
        XCTAssertFalse(screen.isCaption(try XCTUnwrap(rows[2]), forFile: try XCTUnwrap(rows[1])),
                       "ours, the caption of the person's photo")
        XCTAssertFalse(screen.isCaption(try XCTUnwrap(rows[4]), forFile: try XCTUnwrap(rows[3])),
                       "the person's, the caption of our photo")
    }

    private func everyCase(of cases: [Case]) throws {
        XCTAssertGreaterThan(cases.count, 0)
        var differ: [String] = []
        for one in cases {
            let world = try open(one)
            for row in one.log {
                let id = Self.int(row["row"])
                let shownBy = one.shownBy[id]
                let message = try XCTUnwrap(world.rows[id])
                let storage = try XCTUnwrap(world.storageIndex(of: message), "\(one.says) row \(id) is not in the log")
                if world.screen.isMergedCaptionRow(storageIndex: storage) != (shownBy != id) {
                    differ.append("\(one.says) Row \(id): folded \(shownBy != id), the screen says otherwise")
                }
                let lit = try world.tap(world.shownReplies[id])
                if lit != shownBy.map({ [$0] }) {
                    differ.append("\(one.says) Row \(id): shown by \(String(describing: shownBy)), the light is on \(lit)")
                }
            }
            for quote in one.quotes {
                let said = try world.replyBegun(to: quote.row, shownBy: one.shownBy)
                let expected = quote.quotes.map { Self.words(of: one, row: $0) } ?? Self.label(of: one, row: quote.row)
                if ReplyTargetMatcher.oneLine(said) != ReplyTargetMatcher.oneLine(expected) {
                    differ.append("\(one.says) A reply to row \(quote.row) quotes \"\(said ?? "nothing")\", not \"\(expected)\"")
                }
            }
            for (index, tap) in one.taps.enumerated() {
                let lit = try world.tap(world.tapReplies[index])
                let leadsTo = tap["leadsTo"].flatMap { $0 is NSNull ? nil : Self.int($0) }
                if lit != leadsTo.map({ [$0] }) ?? [] {
                    differ.append("\(one.says) \(tap): leads to \(String(describing: leadsTo)), the light is on \(lit)")
                }
            }
            close()
        }
        XCTAssertTrue(differ.isEmpty, "\(differ.count) differ:\n" + differ.joined(separator: "\n"))
    }

    /// A reply begun to a photo with a caption, in a group and between two people: the head names the photo, its id on
    /// this device, its time and its author, and the quote says the words of the caption: as they are over the field, on
    /// one line in the head that goes out, as every quote.
    func testAReplyNamesThePictureAndSaysItsCaption() throws {
        for group in [true, false] {
            let one = Case(says: group ? "a group" : "two people", group: group, log: [
                ["row": 2, "kind": "photo", "author": "A", "confirmed": true, "ms": 0],
                ["row": 3, "kind": "text", "author": "A", "confirmed": true, "ms": 300, "words": "The sea\nthis morning"],
            ], shownBy: [2: 2, 3: 2], quotes: [], taps: [])
            let world = try open(one)
            let said = try world.replyBegun(to: 2, shownBy: one.shownBy)
            let meta = try XCTUnwrap(world.screen.caseReplies.pendingMeta, one.says)
            let photo = try XCTUnwrap(world.rows[2])
            XCTAssertEqual(said, "The sea\nthis morning", one.says)
            XCTAssertEqual(meta.localMessageId, MessageReplyHelper.stableLocalId(photo.uniqueIdentifier), one.says)
            XCTAssertEqual(meta.sortTimestampMs, Int64(Self.start * 1000), one.says)
            XCTAssertEqual(meta.senderPubkeyTail, MessageReplyHelper.pubkeyTail(Self.keys["A"]), one.says)
            // What goes out: the head of the photo over the words of its caption.
            let parsed = MessageReplyHelper.parse(MessageReplyHelper.encode(meta, bodyText: "Lovely"))
            XCTAssertEqual(parsed.reply?.previewText, "The sea this morning", one.says)
            XCTAssertEqual(parsed.reply?.localMessageId, meta.localMessageId, one.says)
            close()
        }
    }

    /// A tap on a quote of the caption, of the photo or of an item of an album lights the one bubble that shows the
    /// picture and its caption, the whole of it, and nothing else.
    func testTheWholeBubbleIsLit() throws {
        let photo = Case(says: "a photo", group: true, log: [
            ["row": 2, "kind": "photo", "author": "A", "confirmed": true, "ms": 0],
            ["row": 3, "kind": "text", "author": "A", "confirmed": true, "ms": 300, "words": "The sea this morning"],
        ], shownBy: [2: 2, 3: 2], quotes: [], taps: [
            ["id": 0, "ms": 300, "author": "A", "words": "The sea this morning", "leadsTo": 2],
            ["id": 0, "ms": 0, "author": "A", "words": "Photo", "leadsTo": 2],
        ])
        let album = Case(says: "an album", group: true, log: [
            ["row": 2, "kind": "photo", "author": "A", "confirmed": true, "ms": 0,
             "album": ["index": 0, "count": 3, "of": 1, "caption": true] as [String: Any]],
            ["row": 3, "kind": "photo", "author": "A", "confirmed": true, "ms": 700,
             "album": ["index": 1, "count": 3, "of": 1, "caption": true] as [String: Any]],
            ["row": 4, "kind": "photo", "author": "A", "confirmed": true, "ms": 900,
             "album": ["index": 2, "count": 3, "of": 1, "caption": true] as [String: Any]],
            ["row": 5, "kind": "text", "author": "A", "confirmed": true, "ms": 1200, "words": "The sea this morning"],
        ], shownBy: [2: 2, 3: 2, 4: 2, 5: 2], quotes: [], taps: [
            ["id": 0, "ms": 900, "author": "A", "words": "Photo", "leadsTo": 2],
            ["id": 0, "ms": 1200, "author": "A", "words": "The sea this morning", "leadsTo": 2],
        ])
        for one in [photo, album] {
            let world = try open(one)
            for (index, tap) in one.taps.enumerated() {
                let lit = try world.tap(world.tapReplies[index])
                XCTAssertEqual(lit, [2], "\(one.says): \(tap)")
                let shown = try XCTUnwrap(world.rows[2])
                let cell = try XCTUnwrap(world.cell(of: shown), one.says)
                XCTAssertTrue(AirBubbleLight.glows(on: cell), one.says)
                XCTAssertTrue(world.words(in: cell).contains { $0.contains("The sea this morning") },
                              "\(one.says): the bubble lit does not show the caption")
            }
            close()
        }
    }

    /// KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): every case of the edits ("edits" of
    /// tools/replies/reply_vectors.json): the quote over a reply under each head, in its conversation on the screen, says
    /// the words now of the message it quotes, the words it carries, the label of a picture whose caption was saved
    /// empty, or that the message was deleted here.
    func testEveryCaseOfTheEdits() throws {
        let cases = try Self.edits()
        XCTAssertGreaterThan(cases.count, 20)
        var differ: [String] = []
        var asked = 0
        for one in cases {
            let world = try open(one)
            for (index, head) in one.taps.enumerated() {
                asked += 1
                let said = try world.quoted(world.tapReplies[index])
                let want = Self.shown(head)
                if said != want {
                    differ.append("\(one.says) \(head): the quote says \(said.debugDescription), not \(want.debugDescription)")
                }
                // KHANDAQ (B1, section 6.2, 10): "You" over a message of ours for certain, an edited one too.
                let you = try world.quoteNames(world.tapReplies[index]) == String(localized: "chat_reply_self_name")
                if you != (head["you"] as? Bool ?? false) {
                    differ.append("\(one.says) \(head): You \(you)")
                }
            }
            close()
        }
        XCTAssertGreaterThan(asked, 40)
        XCTAssertTrue(differ.isEmpty, "\(differ.count) of \(asked) differ:\n" + differ.joined(separator: "\n"))
    }

    /// KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 8): an edit that comes while the reply is on the screen
    /// draws its quote again with the words now, a text's and a caption's, in a group and with a person; a caption saved
    /// empty then leaves the label of its photo, and the message deleted says so.
    func testAQuoteSaysTheWordsNowOnceItsMessageIsEditedOnTheScreen() throws {
        for group in [true, false] {
            let one = Case(says: group ? "a group" : "two people", group: group, log: [
                ["row": 1, "kind": "text", "author": "A", "confirmed": true, "ms": 0, "words": "The lesson is at nine"],
                ["row": 2, "kind": "photo", "author": "A", "confirmed": true, "ms": 60_000],
                ["row": 3, "kind": "text", "author": "A", "confirmed": true, "ms": 60_300, "words": "The sea this morning"],
            ], shownBy: [:], quotes: [], taps: [
                ["id": 0, "ms": 0, "author": "A", "words": "The lesson is at nine"],
                ["id": 0, "ms": 60_000, "author": "A", "words": "The sea this morning"],
            ])
            let world = try open(one)
            let text = try XCTUnwrap(world.rows[1])
            let caption = try XCTUnwrap(world.rows[3])
            XCTAssertEqual(try world.quoted(world.tapReplies[0]), "The lesson is at nine", one.says)
            XCTAssertEqual(try world.quoted(world.tapReplies[1]), "The sea this morning", one.says)

            world.chats.editMessage(text, newText: "The lesson is at ten")
            world.chats.editMessage(caption, newText: "The sea this evening")
            settle(for: 0.5)
            XCTAssertEqual(try world.quoted(world.tapReplies[0]), "The lesson is at ten", one.says)
            XCTAssertEqual(try world.quoted(world.tapReplies[1]), "The sea this evening", one.says)

            // The caption saved empty goes as the delete of its text, and the message quoted is deleted.
            world.chats.deleteHere([caption, text])
            settle(for: 0.5)
            XCTAssertEqual(try world.quoted(world.tapReplies[1]), String(localized: "media_label_photo"), one.says)
            XCTAssertEqual(try world.quoted(world.tapReplies[0]), String(localized: "chat_reply_deleted"), one.says)
            close()
        }
    }

    /// KHANDAQ (B1): the tester's report of 11.12.2026 in Saved Messages, through the controls of the screen, in the
    /// tester's own words: a note sent, a reply to it from its Reply, then the note edited from its Edit: the quote of the
    /// reply says the words now, and its head stays as it was sent.
    func testTheTestersNoteInSavedMessagesQuotesItsEdit() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("reply-caption-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isSavedMessages = true
        realmManager.add(chat)
        let realm: RLMRealm = realmManager.realm
        let chats = CaseChats(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        user.publicKey = Self.keys["me"] ?? ""
        let delegate = CasePersonDelegate()
        kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 1200)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        settle(for: 0.4)

        let notes = objects.messages(predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: true))
        // The field of the screen, as a person types into it and presses Send.
        let field = try XCTUnwrap(Self.find(ChatInputView.self, in: screen.view), "the screen has no field")
        func send(_ words: String) {
            field.text = words
            field.delegate?.chatInputViewSendButtonPressed(field)
            settle(for: 0.4)
        }
        send("Тест1")
        let note = try XCTUnwrap(notes.object(at: 0))
        let world = World(test: self, screen: screen, rows: [1: note], shownReplies: [:], tapReplies: [], chats: chats,
                          chat: chat, objects: objects, groups: CaseGroups())
        screen.chatMovableDateCellReplyPressed(try XCTUnwrap(world.cell(of: note) as? ChatMovableDateCell))
        send("Тест2")
        XCTAssertEqual(notes.count, 2)
        let reply = try XCTUnwrap(notes.object(at: 1))
        let sent = try XCTUnwrap(reply.messageText?.text)
        XCTAssertEqual(MessageReplyHelper.parse(sent).reply?.previewText, "Тест1")
        XCTAssertEqual(try world.quoted(reply), "Тест1")

        screen.chatMovableDateCellEditPressed(try XCTUnwrap(world.cell(of: note) as? ChatMovableDateCell))
        send("Тест111")
        XCTAssertEqual(note.messageText?.text, "Тест111")
        XCTAssertTrue(note.edited)
        XCTAssertEqual(try world.quoted(reply), "Тест111")
        XCTAssertEqual(reply.messageText?.text, sent)
        close()
    }

    /// KHANDAQ (B1): the preview of a long press in the list of chats says of a quote what the conversation says: the
    /// words now of the message it quotes, with a person and in a group.
    func testThePreviewOfAChatQuotesTheWordsNow() throws {
        for group in [true, false] {
            let one = Case(says: group ? "a group" : "two people", group: group, log: [
                ["row": 1, "kind": "text", "author": "A", "confirmed": true, "ms": 0, "words": "The lesson is at ten",
                 "edited": true],
            ], shownBy: [:], quotes: [], taps: [
                ["id": 0, "ms": 0, "author": "A", "words": "The lesson is at nine"],
            ])
            let world = try open(one)
            XCTAssertEqual(try world.quoted(world.tapReplies[0]), "The lesson is at ten", one.says)
            let preview = ChatListContent.previewController(for: world.chat,
                                                            theme: ThemeAppearance.resolvedTheme(),
                                                            submanagerChats: world.chats,
                                                            submanagerGroups: world.groups,
                                                            submanagerObjects: world.objects)
            let window = try XCTUnwrap(self.window)
            window.rootViewController = preview
            window.layoutIfNeeded()
            settle(for: 0.4)
            // Both replies of the case quote the row, the one by its id and the one by its time and author: each
            // quote on the screen says its words now.
            let quotes = Self.all(ChatReplyQuoteView.self, in: preview.view, shown: true)
            XCTAssertEqual(quotes.count, 2, one.says)
            XCTAssertEqual(Set(quotes.compactMap { world.words(in: $0).last }), ["The lesson is at ten"], one.says)
            close()
        }
    }

    // MARK: - A case on the screen

    fileprivate struct Case {
        let says: String
        let group: Bool
        let log: [[String: Any]]
        let shownBy: [Int: Int]
        let quotes: [(row: Int, quotes: Int?)]
        let taps: [[String: Any]]
    }

    /// A case in its conversation on the screen: its rows by their number in the case, the replies of ours whose quotes
    /// ask for the row that shows each message, and those whose quotes are the heads of the case.
    fileprivate final class World {
        let test: ReplyCaptionTests
        let screen: CaseScreen
        let rows: [Int: OCTMessageAbstract]
        let shownReplies: [Int: OCTMessageAbstract]
        let tapReplies: [OCTMessageAbstract]
        /// KHANDAQ (B1): the chats of the profile: an edit, and the marks of the messages deleted here.
        let chats: CaseChats
        /// KHANDAQ (B1): the chat, its objects and its groups, for the preview of a long press in the list.
        let chat: OCTChat
        let objects: OCTSubmanagerObjectsMock
        let groups: OCTSubmanagerGroupsMock

        init(test: ReplyCaptionTests, screen: CaseScreen, rows: [Int: OCTMessageAbstract],
             shownReplies: [Int: OCTMessageAbstract], tapReplies: [OCTMessageAbstract], chats: CaseChats,
             chat: OCTChat, objects: OCTSubmanagerObjectsMock, groups: OCTSubmanagerGroupsMock) {
            self.test = test
            self.screen = screen
            self.rows = rows
            self.shownReplies = shownReplies
            self.tapReplies = tapReplies
            self.chats = chats
            self.chat = chat
            self.objects = objects
            self.groups = groups
        }

        var table: UITableView? {
            return ReplyCaptionTests.find(UITableView.self, in: screen.caseView)
        }

        /// The rows of the table, with the message of each and its place in the log.
        var entries: [(display: Int, message: OCTMessageAbstract, storage: Int)] {
            guard let table = table else {
                return []
            }
            return (0..<table.numberOfRows(inSection: 0)).map { display in
                let entry = screen.messageEntry(atDisplayIndex: display)
                return (display, entry.message, entry.storageIndex)
            }
        }

        func storageIndex(of message: OCTMessageAbstract) -> Int? {
            return entries.first { $0.message.uniqueIdentifier == message.uniqueIdentifier }?.storage
        }

        func cell(of message: OCTMessageAbstract) -> UITableViewCell? {
            guard let table = table,
                  let display = entries.first(where: { $0.message.uniqueIdentifier == message.uniqueIdentifier })?.display else {
                return nil
            }
            let path = IndexPath(row: display, section: 0)
            table.scrollToRow(at: path, at: .middle, animated: false)
            table.layoutIfNeeded()
            return table.cellForRow(at: path)
        }

        /// The number in the case of the message a row of the table shows.
        func caseRow(of display: Int) -> Int? {
            let message = screen.messageEntry(atDisplayIndex: display).message
            return rows.first { $0.value.uniqueIdentifier == message.uniqueIdentifier }?.key
        }

        /// Taps the quote over `reply` and gives the rows of the case whose bubbles light up.
        func tap(_ reply: OCTMessageAbstract?) throws -> [Int] {
            let reply = try XCTUnwrap(reply, "no reply to tap")
            let table = try XCTUnwrap(self.table)
            let cell = try XCTUnwrap(cell(of: reply), "the reply has no row on the screen")
            let quote = try XCTUnwrap(ReplyCaptionTests.find(ChatReplyQuoteView.self, in: cell, shown: true),
                                      "the reply shows no quote")
            for other in table.visibleCells {
                AirBubbleLight.endGlow(on: other)
            }
            quote.onTap?()
            test.settle(for: 0.05)
            return table.visibleCells
                .filter { AirBubbleLight.glows(on: $0) }
                .compactMap { table.indexPath(for: $0).flatMap { caseRow(of: $0.row) } }
                .sorted()
        }

        /// Begins a reply to row `id` of the case on the row of the table that shows it, as a press on Reply does, and
        /// gives what its quote says.
        func replyBegun(to id: Int, shownBy: [Int: Int]) throws -> String? {
            let shown = try XCTUnwrap(rows[shownBy[id] ?? id])
            let cell = try XCTUnwrap(cell(of: shown) as? ChatMovableDateCell, "row \(id) is shown by no row of its own kind")
            screen.caseReplies.clear()
            screen.chatMovableDateCellReplyPressed(cell)
            return screen.caseReplies.pendingMeta?.previewText
        }

        /// KHANDAQ (B1): whom the line over the quote over `reply` names; nil when it shows no quote.
        func quoteNames(_ reply: OCTMessageAbstract?) throws -> String? {
            let reply = try XCTUnwrap(reply, "no reply")
            let cell = try XCTUnwrap(cell(of: reply), "the reply has no row on the screen")
            guard let quote = ReplyCaptionTests.find(ChatReplyQuoteView.self, in: cell, shown: true) else {
                return nil
            }
            return words(in: quote).first
        }

        /// KHANDAQ (B1): the words the quote over `reply` shows; nil when it shows none.
        func quoted(_ reply: OCTMessageAbstract?) throws -> String? {
            let reply = try XCTUnwrap(reply, "no reply")
            let cell = try XCTUnwrap(cell(of: reply), "the reply has no row on the screen")
            guard let quote = ReplyCaptionTests.find(ChatReplyQuoteView.self, in: cell, shown: true) else {
                return nil
            }
            // The name, then the words.
            return words(in: quote).last
        }

        func words(in view: UIView) -> [String] {
            return [(view as? UILabel)?.text, (view as? UITextView)?.text].compactMap { $0 }
                + view.subviews.flatMap { words(in: $0) }
        }
    }

    /// Puts `one` in a profile of its own and opens its conversation in a window, as the app does.
    private func open(_ one: Case) throws -> World {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("reply-caption-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let chat: OCTChat
        var friend: OCTFriend?
        if one.group {
            chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.isGroup = true
            chat.groupNumber = 12
            chat.groupName = "Book club"
            chat.groupPeerCount = 4
            chat.lastReadDateInterval = Date().timeIntervalSince1970
            realmManager.add(chat)
        }
        else {
            let person = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            person.nickname = "Amina"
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
            let of = Self.int(album["of"])
            let videos = one.log.filter {
                ($0["album"] as? [String: Any]).map { Self.int($0["of"]) == of } == true && $0["kind"] as? String == "video"
            }.count
            plans[of] = try XCTUnwrap(MediaAlbum.plan(count: Self.int(album["count"]), videos: videos,
                                                      hasCaption: album["caption"] as? Bool ?? false))
        }

        let groups = CaseGroups()
        let realm: RLMRealm = realmManager.realm
        // KHANDAQ (B1): a row marked deleted is not in the log, and its mark is kept for the replies to it.
        let chats = CaseChats(realm: realm)
        var rows: [Int: OCTMessageAbstract] = [:]
        var shownReplies: [Int: OCTMessageAbstract] = [:]
        var tapReplies: [OCTMessageAbstract] = []
        realm.beginWriteTransaction()
        for row in one.log {
            let message = try store(row, of: one, in: chat, friend: friend, plans: plans)
            if row["deleted"] as? Bool == true {
                chats.marks.append(CaseChats.mark(of: message))
            }
            else {
                realm.add(message)
            }
            rows[Self.int(row["row"])] = message
            if row["confirmed"] as? Bool == false {
                groups.unconfirmed.insert(message.uniqueIdentifier)
            }
        }
        // Replies of ours an hour on: none is near the time of a head, and no words of them are quoted.
        var next = 0
        func reply(_ meta: MessageReplyHelper.ReplyMeta, atMs: Int64? = nil) throws -> OCTMessageAbstract {
            next += 1
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = MessageReplyHelper.encode(meta, bodyText: "Reply \(next)")
            text.isDelivered = true
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            // KHANDAQ (B1): or at the time a case gives it, a moment after the message it quotes.
            message.dateInterval = atMs.map { Self.start + TimeInterval($0) / 1000 } ?? Self.start + 3600 + TimeInterval(next)
            message.sortTimestamp = message.dateInterval
            message.messageText = text
            realm.add(message)
            return message
        }
        for row in one.log {
            let id = Self.int(row["row"])
            let message = try XCTUnwrap(rows[id])
            shownReplies[id] = try reply(head(id: MessageReplyHelper.stableLocalId(message.uniqueIdentifier),
                                              ms: Self.int64(row["ms"]), tail: "", words: Self.anyWords))
        }
        for tap in one.taps {
            let id = Self.int(tap["id"])
            let localId = try id > 0 ? MessageReplyHelper.stableLocalId(XCTUnwrap(rows[id]).uniqueIdentifier) : 0
            let author = tap["author"] as? String
            tapReplies.append(try reply(head(id: localId, ms: Self.int64(tap["ms"]),
                                             tail: author.map { Self.tail(of: $0, group: one.group) } ?? "",
                                             words: tap["words"] as? String ?? ""),
                                        atMs: (tap["at"] as? NSNumber)?.int64Value))
        }
        try realm.commitWriteTransaction()

        let screen: CaseScreen
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        if one.group {
            groups.realm = realm
            groups.selfPublicKey = Self.groupSelf
            let friends = OCTSubmanagerFriendsMock()
            let user = OCTSubmanagerUserMock()
            let delegate = CaseGroupDelegate()
            kept += [groups, objects, friends, chats, user, delegate]
            screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: chat,
                                         submanagerGroups: groups,
                                         submanagerObjects: objects,
                                         submanagerFriends: friends,
                                         submanagerChats: chats,
                                         submanagerUser: user,
                                         delegate: delegate)
        }
        else {
            let files = OCTSubmanagerFilesMock()
            let user = OCTSubmanagerUserMock()
            user.publicKey = Self.keys["me"] ?? ""
            let delegate = CasePersonDelegate()
            kept += [chats, objects, files, user, delegate]
            screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        }
        // In the app's scene, tall enough for every row of a case and its replies at once.
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 6000)
        window.rootViewController = UINavigationController(rootViewController: screen as! UIViewController)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        settle(for: 0.4)
        return World(test: self, screen: screen, rows: rows, shownReplies: shownReplies, tapReplies: tapReplies,
                     chats: chats, chat: chat, objects: objects, groups: groups)
    }

    /// A row of a case as objcTox keeps it: a member of a group by the key the entry kept and a number of their own, one
    /// nobody confirmed as a row the history brought; the person, or we; an item of an album by its id.
    private func store(_ row: [String: Any], of one: Case, in chat: OCTChat, friend: OCTFriend?,
                       plans: [Int: MediaAlbum.Plan]) throws -> OCTMessageAbstract {
        let author = row["author"] as? String ?? "A"
        let ours = author == "me"
        let key = Self.keys[author]
        let album = row["album"] as? [String: Any]
        let plan = album.flatMap { plans[Self.int($0["of"])] }
        let index = album.map { Self.int($0["index"]) }
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = Self.start + TimeInterval(Self.int64(row["ms"])) / 1000
        message.sortTimestamp = message.dateInterval
        // KHANDAQ (23.12.2026, 2.4.4): a person's text that came after the whole second it says, as objcTox stores it:
        // that second, the moment it came, and its place by them.
        if !one.group, !ours, row["kind"] as? String == "text", let arrived = row["arrived"] {
            let second = UInt32(message.dateInterval)
            message.tssent = TimeInterval(second)
            message.dateInterval = Self.start + TimeInterval(Self.int64(arrived)) / 1000
            message.sortTimestamp = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
                .sortTimestamp(ofTextWrittenInSecond: second, arrivedAt: message.dateInterval, afterALiveRow: false)
        }
        // KHANDAQ (23.12.2026, MSG-20): a text of ours in the whole second it went in, as objcTox stores it (msgV3),
        // and words flagged as a caption (isCaption): ours as they go, a person's as a backup of Android brings them.
        if !one.group, ours, row["kind"] as? String == "text", row["stamped"] as? Bool == true {
            message.tssent = TimeInterval(UInt32(message.dateInterval))
        }
        if row["flagged"] as? Bool == true {
            message.isCaption = true
        }
        if one.group {
            message.groupSenderPeerId = ours ? 0 : Self.peers[author] ?? 7
            message.groupHistorySync = row["confirmed"] as? Bool == false
            // KHANDAQ (GRP-29): a row the history brought with the member that relayed it ("via"), or kept without that
            // member (null), as objcTox keeps it; its author is confirmed or not as the case says.
            if let via = row["via"] {
                message.groupHistorySync = true
                message.groupRelayerPubkey = (via as? String).flatMap { Self.keys[$0] }
            }
            if row["private"] as? Bool == true {
                message.groupPrivateMessage = true
                // Ours goes to a member; another's came to us.
                message.groupPrivatePeerPubkey = (ours ? Self.keys["B"] : key)?.lowercased()
            }
        }
        else if !ours {
            message.senderUniqueIdentifier = friend?.uniqueIdentifier
        }
        // KHANDAQ (B1): edited since it came, as objcTox marks an edit.
        message.edited = row["edited"] as? Bool ?? false
        let kind = row["kind"] as? String ?? "text"
        if kind == "text" {
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = row["words"] as? String ?? ""
            text.isDelivered = true
            if one.group, !ours {
                text.groupSenderPubkey = key?.uppercased()
            }
            if !one.group, index == -1 {
                text.msgv3HashHex = plan?.captionId
            }
            message.messageText = text
        }
        else {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            let name = row["name"] as? String ?? ["photo": "photo.jpg", "video": "video.mp4"][kind] ?? "notes.pdf"
            file.fileName = name
            file.internalFilePath = "Documents/reply-caption/\(name)"
            file.fileType = .ready
            if one.group, !ours {
                file.groupSenderPubkey = key?.lowercased()
            }
            if let plan = plan, let index = index, index >= 0, index < plan.itemIds.count {
                if one.group {
                    file.groupMsgIdHashHex = plan.itemIds[index]
                }
                else {
                    file.fileIdHex = plan.itemIds[index]
                }
            }
            message.messageFile = file
        }
        return message
    }

    /// KHANDAQ (23.12.2026, MSG-20): between two people, the person's photo with our words flagged as a caption right
    /// after it, then our photo with the person's words flagged so right after it, each text in the second it says.
    private func openTwoSides() throws -> (screen: ChatPrivateController, rows: [Int: OCTMessageAbstract]) {
        let world = try open(Case(says: "two sides", group: false, log: [
            ["row": 1, "kind": "photo", "author": "A", "ms": 0],
            ["row": 2, "kind": "text", "author": "me", "ms": 300, "words": "Ours", "flagged": true, "stamped": true],
            ["row": 3, "kind": "photo", "author": "me", "ms": 60_000],
            ["row": 4, "kind": "text", "author": "A", "ms": 60_300, "arrived": 60_300, "words": "Theirs",
             "flagged": true],
        ], shownBy: [:], quotes: [], taps: []))
        let screen = try XCTUnwrap(world.screen as? ChatPrivateController)
        XCTAssertGreaterThan(try XCTUnwrap(world.rows[2]).tssent, 0)
        XCTAssertGreaterThan(try XCTUnwrap(world.rows[4]).tssent, 0)
        return (screen, world.rows)
    }

    private func head(id: Int64, ms: Int64, tail: String, words: String) -> MessageReplyHelper.ReplyMeta {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = id
        meta.sortTimestampMs = Int64(Self.start * 1000) + ms
        meta.senderPubkeyTail = tail
        meta.previewText = words
        return meta
    }

    /// Lets everything go: the screen leaves its window first, as it does in the app when it is closed.
    private func close() {
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
    }

    fileprivate func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }

    // MARK: - The vectors

    /// The cases of tools/replies/reply_vectors.json in the checkout the tests were built from.
    private static func cases(in list: String = "cases") throws -> [Case] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/replies/reply_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        let cases = try XCTUnwrap(vectors[list] as? [[String: Any]], "the vectors have no \(list)")
        return try cases.map { one in
            let shownBy = try XCTUnwrap(one["shownBy"] as? [String: Any])
            return Case(says: one["says"] as? String ?? "",
                        group: one["group"] as? Bool ?? false,
                        log: try XCTUnwrap(one["log"] as? [[String: Any]]),
                        shownBy: Dictionary(uniqueKeysWithValues: shownBy.map { (Int($0.key) ?? -1, int($0.value)) }),
                        quotes: (one["quotes"] as? [[String: Any]] ?? []).map { quote in
                            (row: int(quote["row"]), quotes: quote["quotes"].flatMap { $0 is NSNull ? nil : int($0) })
                        },
                        taps: one["taps"] as? [[String: Any]] ?? [])
        }
    }

    /// KHANDAQ (B1): the cases of the edits, each head of a quote as a tap of a reply of ours.
    private static func edits() throws -> [Case] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/replies/reply_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        let edits = try XCTUnwrap(vectors["edits"] as? [String: Any], "the vectors have no edits")
        let cases = try XCTUnwrap(edits["cases"] as? [[String: Any]], "the edits have no cases")
        return try cases.map { one in
            Case(says: one["says"] as? String ?? "",
                 group: one["group"] as? Bool ?? false,
                 log: try XCTUnwrap(one["log"] as? [[String: Any]]),
                 shownBy: [:],
                 quotes: [],
                 taps: one["quotes"] as? [[String: Any]] ?? [])
        }
    }

    /// KHANDAQ (B1): what the quote of a head of the edits shows: "Deleted message", or the words it says, as the quote
    /// draws them. A label is in English in the vectors, as the test's language is.
    private static func shown(_ head: [String: Any]) -> String {
        if head["from"] as? String == "deleted" {
            return String(localized: "chat_reply_deleted")
        }
        return MessageReplyHelper.quoteForDisplay(head["shows"] as? String ?? "", maxLen: 160)
    }

    private static func row(_ id: Int, of one: Case) -> [String: Any]? {
        return one.log.first { int($0["row"]) == id }
    }

    private static func words(of one: Case, row id: Int) -> String {
        return row(id, of: one)?["words"] as? String ?? ""
    }

    /// What the quote of a file without a caption says: the label of its album while two items or more of it are
    /// here and the case shows them as one ("shownBy": the items of an album that nobody confirmed, through two
    /// members, are photos of their own), else of what it is.
    private static func label(of one: Case, row id: Int) -> String {
        let row = self.row(id, of: one) ?? [:]
        if let album = row["album"] as? [String: Any] {
            let of = int(album["of"])
            let items = one.log.filter {
                ($0["album"] as? [String: Any]).map { int($0["of"]) == of } == true && $0["kind"] as? String != "text"
                    && one.shownBy[int($0["row"])] == one.shownBy[id]
            }
            if items.count > 1 {
                let videos = items.filter { $0["kind"] as? String == "video" }.count
                return MediaAlbum.title(count: int(album["count"]), videos: videos)
            }
        }
        switch row["kind"] as? String {
        case "photo":
            return String(localized: "media_label_photo")
        case "video":
            return String(localized: "media_label_video")
        default:
            // A file that is no picture is quoted by its name (store names it).
            return row["name"] as? String ?? "notes.pdf"
        }
    }

    private static func tail(of author: String, group: Bool) -> String {
        let key = author == "me" && group ? groupSelf : keys[author]
        return MessageReplyHelper.pubkeyTail(key)
    }

    private static func int(_ value: Any?) -> Int {
        return (value as? NSNumber)?.intValue ?? 0
    }

    private static func int64(_ value: Any?) -> Int64 {
        return (value as? NSNumber)?.int64Value ?? 0
    }

    /// KHANDAQ (B1): every view of `type` under `view`; with `shown`, none under a hidden view.
    fileprivate static func all<T: UIView>(_ type: T.Type, in view: UIView, shown: Bool = false) -> [T] {
        if shown && view.isHidden {
            return []
        }
        return ((view as? T).map { [$0] } ?? []) + view.subviews.flatMap { all(type, in: $0, shown: shown) }
    }

    fileprivate static func find<T: UIView>(_ type: T.Type, in view: UIView?, shown: Bool = false) -> T? {
        guard let view = view, !(shown && view.isHidden) else {
            return nil
        }
        if let found = view as? T {
            return found
        }
        return view.subviews.lazy.compactMap { self.find(type, in: $0, shown: shown) }.first
    }
}

/// The two screens of a conversation, as the cases of the replies ask them.
private protocol CaseScreen: AnyObject {
    var caseView: UIView { get }
    var caseReplies: ChatReplyController { get }
    func messageEntry(atDisplayIndex index: Int) -> (message: OCTMessageAbstract, storageIndex: Int)
    func isMergedCaptionRow(storageIndex: Int) -> Bool
    func chatMovableDateCellReplyPressed(_ cell: ChatMovableDateCell)
}

extension ChatGroupController: CaseScreen {
    fileprivate var caseView: UIView {
        return view
    }

    fileprivate var caseReplies: ChatReplyController {
        return replyController
    }
}

extension ChatPrivateController: CaseScreen {
    fileprivate var caseView: UIView {
        return view
    }

    fileprivate var caseReplies: ChatReplyController {
        return replyController
    }
}

/// A group whose history brought the rows of `unconfirmed`, whose authors nobody confirmed.
private final class CaseGroups: OCTSubmanagerGroupsMock {
    var unconfirmed = Set<String>()

    override func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
        guard let message = message, !message.isInvalidated else {
            return true
        }
        return !unconfirmed.contains(message.uniqueIdentifier)
    }
}

/// KHANDAQ (B1): the chats of a case's profile, with the marks objcTox keeps of the messages deleted here (inbox #10).
final class CaseChats: OCTSubmanagerChatsMock {
    /// "<date in ms> <uniqueIdentifier>", as OCTSubmanagerChats.deletedReplyTargets gives them.
    var marks: [String] = []
    private weak var caseRealm: RLMRealm?

    override init(realm: RLMRealm?) {
        caseRealm = realm
        super.init(realm: realm)
    }

    /// By the time the head of a reply to the message carries, as objcTox keeps it (replyDateInterval,
    /// recordDeletedReplyTargetsOfMessages).
    static func mark(of message: OCTMessageAbstract) -> String {
        let ms = MessageReplyHelper.replyDateMs(message.replyDateInterval()) ?? 0
        return "\(ms) \(message.uniqueIdentifier ?? "")"
    }

    override func deletedReplyTargets(in chat: OCTChat!) -> [String]! {
        return marks
    }

    /// The messages go from the log, here, each with its mark, as objcTox removes them.
    func deleteHere(_ messages: [OCTMessageAbstract]) {
        guard let realm = caseRealm else {
            return
        }
        marks += messages.map { CaseChats.mark(of: $0) }
        realm.beginWriteTransaction()
        for message in messages where !message.isInvalidated {
            realm.delete(message)
        }
        try? realm.commitWriteTransaction()
    }
}

private final class CaseGroupDelegate: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}

private final class CasePersonDelegate: ChatPrivateControllerDelegate {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {}
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}
