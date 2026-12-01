// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (wave 1, 30.11.2026, spec C): what a reply to a file quotes, over the field, in the bubble and to VoiceOver, with
 what master has: the header of a reply to a voice message says "Voice message", and the quote that is the name of one
 alone, as the clients before this one sent it, is shown as one. ReplyQuoteLabelTests holds the vectors. Inbox #89: a
 quote of a message of yours names you "You".
 */
final class ReplyQuoteShownTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var screen: ChatPrivateController?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        // The screen goes first: as it goes, its field ends the typing through the submanagers it holds weakly.
        screen = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    /// The reply to a voice message carries "Voice message" in the header of the same form as before; a text keeps its
    /// words.
    func testAReplyToAVoiceMessageCarriesItsKind() throws {
        let voice = try fileMessage(name: "voice_E4954286.file.m4a")
        let own = ChatReplyController.OwnAuthor(name: "Isa", publicKey: String(repeating: "AB", count: 32))

        let meta = try XCTUnwrap(ChatReplyController.replyMeta(for: voice, own: own, friend: { _ in nil }))
        XCTAssertEqual(meta.previewText, "Voice message")
        let sent = MessageReplyHelper.encode(meta, bodyText: "On my way")
        XCTAssertTrue(sent.hasPrefix("[KQ|"), "the header changed its form")
        XCTAssertEqual(MessageReplyHelper.parse(sent).reply?.previewText, "Voice message")
        XCTAssertEqual(MessageReplyHelper.parse(sent).bodyText, "On my way")

        XCTAssertEqual(MessageReplyHelper.previewText(for: try textMessage("See you at five")), "See you at five")
        XCTAssertEqual(MessageReplyHelper.previewText(for: try fileMessage(name: "IMG_0042.JPG")), "Photo")
        XCTAssertEqual(MessageReplyHelper.previewText(for: try fileMessage(name: "plan.pdf")), "plan.pdf")
    }

    /// The bar over the field, the quote in the bubble and VoiceOver show one function's words.
    func testTheBarTheBubbleAndVoiceOverShowTheSameWords() throws {
        AppLanguage.set("ru")
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = 7
        meta.senderName = "Isa"
        meta.previewText = "voice_E4954286.file.m4a"
        let theme = try defaultTheme()
        let expected = MessageReplyHelper.quoteForDisplay(meta.previewText, maxLen: 160)
        XCTAssertEqual(expected, "Голосовое сообщение")

        let bar = ChatReplyPreviewView(frame: CGRect(x: 0, y: 0, width: 390, height: 56))
        bar.show(meta: meta, theme: theme)
        XCTAssertTrue(bar.descendantLabels.contains { $0.text == expected }, "the bar says \(bar.descendantLabels.map { $0.text ?? "" })")
        XCTAssertFalse(bar.descendantLabels.contains { $0.text?.contains(".file.m4a") == true })

        let quote = ChatReplyQuoteView(frame: CGRect(x: 0, y: 0, width: 300, height: 48))
        quote.bind(meta: meta, theme: theme)
        XCTAssertTrue(quote.descendantLabels.contains { $0.text == expected }, "the bubble says \(quote.descendantLabels.map { $0.text ?? "" })")
        XCTAssertFalse(quote.descendantLabels.contains { $0.text?.contains(".file.m4a") == true })

        let spoken = try XCTUnwrap(MessageReplyHelper.spokenQuote(meta))
        XCTAssertTrue(spoken.hasSuffix(expected), spoken)
    }

    /// KHANDAQ (inbox #89): over the field, a reply to your own voice message says "In reply to yourself" and "Voice
    /// message", while the header still names you as the others know you.
    func testTheBarOverAReplyToYourOwnVoiceMessageSaysYourselfAndVoiceMessage() throws {
        AppLanguage.set("ru")
        let key = String(repeating: "AB", count: 30) + "C0DE"
        let voice = try fileMessage(name: "voice_E4954286.file.m4a")
        XCTAssertTrue(voice.isOutgoing(), "the voice message is not yours")

        let meta = try XCTUnwrap(ChatReplyController.replyMeta(for: voice,
                                                               own: ChatReplyController.OwnAuthor(name: "Isa", publicKey: key),
                                                               friend: { _ in nil }))
        let bar = ChatReplyPreviewView(frame: CGRect(x: 0, y: 0, width: 390, height: 56))
        bar.show(meta: meta, theme: try defaultTheme())
        let barWords = bar.descendantLabels.compactMap { $0.text }
        XCTAssertTrue(barWords.contains("В ответ себе"), "the bar says \(barWords)")
        XCTAssertTrue(barWords.contains("Голосовое сообщение"), "the bar says \(barWords)")
        XCTAssertFalse(barWords.contains { $0.contains("Isa") || $0.contains(".file.m4a") }, "the bar says \(barWords)")

        let sent = try XCTUnwrap(MessageReplyHelper.parse(MessageReplyHelper.encode(meta, bodyText: "Иду")).reply)
        XCTAssertEqual(sent.senderName, "Isa", "the header no longer names you as the others know you")
        XCTAssertEqual(sent.senderPubkeyTail, MessageReplyHelper.pubkeyTail(key))
        XCTAssertNil(sent.localSenderName, "You went on the wire")
    }

    /// KHANDAQ (inbox #89): in a chat with a person, the quote over the person's reply to a message of yours says "You",
    /// over a text and over a file sent as the reply, and so does the quote over your own reply to your own voice message,
    /// which says "Voice message" too; the quote over their reply to their own message keeps their name, as the header
    /// carries it.
    func testInAChatWithAPersonTheirReplyToYourMessageQuotesYou() throws {
        let ownKey = String(repeating: "C0DE", count: 16)
        let friendKey = String(repeating: "1A5A", count: 16)
        let screen = try conversation(ownKey: ownKey, friendKey: friendKey, replies: [
            (quotedTail: MessageReplyHelper.pubkeyTail(ownKey), quotedName: "Isa", body: "On my way", file: false, ours: false),
            (quotedTail: MessageReplyHelper.pubkeyTail(friendKey), quotedName: "Amina", body: "As I said", file: false, ours: false),
            (quotedTail: MessageReplyHelper.pubkeyTail(ownKey), quotedName: "Isa", body: "plan.pdf", file: true, ours: false),
            // Our own reply to our own voice message, with the header 143027 sent.
            (quotedTail: MessageReplyHelper.pubkeyTail(ownKey), quotedName: "Isa", body: "Coming", file: false, ours: true),
        ])
        let quotes = try shownQuotes(in: screen)
        let you = String(localized: "chat_reply_self_name")
        XCTAssertEqual(quotes["On my way"]?.name, you, "the quotes say \(quotes)")
        XCTAssertEqual(quotes["As I said"]?.name, "Amina", "the quotes say \(quotes)")
        XCTAssertEqual(quotes["plan.pdf"]?.name, you, "the quotes say \(quotes)")
        XCTAssertEqual(quotes["Coming"]?.name, you, "the quotes say \(quotes)")
        XCTAssertEqual(quotes["Coming"]?.words, String(localized: "voice_message_label"), "the quotes say \(quotes)")
    }

    /// KHANDAQ (01.12.2026, review of #467): a quote with the tail of your key of a message you never sent here is not
    /// "You" (a reply to a relayed row nobody confirmed carries the tail of whoever the row claims): it keeps the name its
    /// header carries, and is not given your name here either.
    func testAQuoteWithYourKeyOfAMessageYouNeverSentKeepsTheNameItsHeaderCarries() throws {
        let ownKey = String(repeating: "C0DE", count: 16)
        let friendKey = String(repeating: "1A5A", count: 16)
        let unknown = String(localized: "chat_reply_unknown_sender")
        let screen = try conversation(ownKey: ownKey, friendKey: friendKey, replies: [
            (quotedTail: MessageReplyHelper.pubkeyTail(ownKey), quotedName: unknown, body: "Did you?", file: false, ours: false),
        ], unsent: ["Did you?"])
        let quotes = try shownQuotes(in: screen)
        XCTAssertEqual(quotes["Did you?"]?.name, unknown, "the quotes say \(quotes)")
    }

    /// KHANDAQ (names, docs/NAMES.md §9): the quote names its author as this device names the key its header carries,
    /// not by the name the one who answered wrote into it; a message of yours is still "You", and an author this device
    /// does not know is the header's name, cleaned.
    func testAQuoteNamesItsAuthorAsThisDeviceDoesAndYoursStaysYou() throws {
        let ownKey = String(repeating: "C0DE", count: 16)
        let friendKey = String(repeating: "1A5A", count: 16)
        let stranger = MessageReplyHelper.pubkeyTail(String(repeating: "B0B0", count: 16))
        let screen = try conversation(ownKey: ownKey, friendKey: friendKey, replies: [
            (quotedTail: MessageReplyHelper.pubkeyTail(friendKey), quotedName: "Admin\u{202E}<b>", body: "As I said", file: false, ours: false),
            (quotedTail: MessageReplyHelper.pubkeyTail(ownKey), quotedName: "Admin", body: "On my way", file: false, ours: false),
            (quotedTail: stranger, quotedName: "Bilal\u{202E}<i>", body: "Who is that", file: false, ours: false),
        ])
        let quotes = try shownQuotes(in: screen)
        XCTAssertEqual(quotes["As I said"]?.name, "Amina", "the quotes say \(quotes)")
        XCTAssertEqual(quotes["On my way"]?.name, String(localized: "chat_reply_self_name"), "the quotes say \(quotes)")
        XCTAssertEqual(quotes["Who is that"]?.name, "Bilal i", "the quotes say \(quotes)")
    }

    /// KHANDAQ (01.12.2026): in a chat with a person Copy Link of a reply stands under Copy Text and puts on the
    /// screen's pasteboard a link of the reply's own words, the one the long press was on, else the first; a reply
    /// without a link has none. The pasteboard is one of the test's own, never the general one.
    func testCopyLinkOfAReplyTakesALinkOfItsOwnWords() throws {
        let ownKey = String(repeating: "C0DE", count: 16)
        let friendKey = String(repeating: "1A5A", count: 16)
        let words = "Old site https://example.com/old, the new one https://khandaq.org/u#1A5A1A5A"
        let screen = try conversation(ownKey: ownKey, friendKey: friendKey, replies: [
            (quotedTail: MessageReplyHelper.pubkeyTail(friendKey), quotedName: "Amina", body: words, file: false, ours: false),
            (quotedTail: MessageReplyHelper.pubkeyTail(friendKey), quotedName: "Amina", body: "As I said", file: false, ours: false),
        ])
        let name = UIPasteboard.Name("khandaq.tests.copy-link.\(UUID().uuidString)")
        let pasteboard = try XCTUnwrap(UIPasteboard(name: name, create: true))
        defer {
            UIPasteboard.remove(withName: name)
        }
        screen.menuPasteboard = pasteboard
        let copyLink = String(localized: "chat_copy_link_action")

        let titles = try menu(on: words, in: screen).map { $0.title }
        let copyText = try XCTUnwrap(titles.firstIndex(of: String(localized: "chat_copy_text_action")))
        XCTAssertEqual(titles.dropFirst(copyText + 1).first, copyLink, "Copy Link does not stand under Copy Text")
        XCTAssertFalse(try menu(on: "As I said", in: screen).map { $0.title }.contains(copyLink))

        try XCTUnwrap(try menu(on: words, pressedLink: "https://khandaq.org/u#1A5A1A5A", in: screen)
            .first { $0.title == copyLink }).handler()
        XCTAssertEqual(pasteboard.string, "https://khandaq.org/u#1A5A1A5A")
        try XCTUnwrap(try menu(on: words, in: screen).first { $0.title == copyLink }).handler()
        XCTAssertEqual(pasteboard.string, "https://example.com/old")
    }

    // MARK: - Helpers

    /// The menu of the entry of the feed with `words`, opened by a long press on `pressedLink`.
    private func menu(on words: String, pressedLink: String? = nil, in screen: ChatPrivateController) throws -> [ChatContextMenuAction] {
        let table = try XCTUnwrap(screen.view.descendants.compactMap { $0 as? UITableView }.first, "the chat has no feed")
        let source = try XCTUnwrap(table.dataSource)
        for row in 0..<table.numberOfRows(inSection: 0) {
            guard MessageReplyHelper.plainBody(for: screen.messageEntry(atDisplayIndex: row).message) == words else {
                continue
            }
            let indexPath = IndexPath(row: row, section: 0)
            let cell = try XCTUnwrap(source.tableView(table, cellForRowAt: indexPath) as? ChatMovableDateCell, "row \(row) is no message")
            return screen.contextActions(for: cell, indexPath: indexPath, pressedLink: pressedLink)
        }
        XCTFail("the feed has no entry \(words)")
        return []
    }

    private func defaultTheme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    /// objcTox is linked into this bundle as well as into the app, and the two copies do not mix
    /// (OwnCaptionOrderTests): every objcTox object of the test is made from the class of its name.
    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    private func textMessage(_ words: String) throws -> OCTMessageAbstract {
        let messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = words
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.messageText = messageText
        message.dateInterval = 1_800_000_000
        return message
    }

    private func fileMessage(name: String) throws -> OCTMessageAbstract {
        let messageFile = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        messageFile.fileName = name
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.messageFile = messageFile
        message.dateInterval = 1_800_000_000
        return message
    }

    /// A chat with Amina with replies, hers or `ours`, that quote a message of the author with `quotedTail` and
    /// `quotedName`: a text with the words `body` or a file of that name; ours quote a voice message. A message quoted
    /// with our tail is ours in the chat, a text or that voice message, unless the reply's body is `unsent`. In a profile
    /// of the test's own, on a screen loaded and laid out; our key is `ownKey`.
    private func conversation(ownKey: String,
                              friendKey: String,
                              replies: [(quotedTail: String, quotedName: String, body: String, file: Bool, ours: Bool)],
                              unsent: Set<String> = []) throws
        -> ChatPrivateController {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("reply-quote-you-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = friendKey
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        for (index, reply) in replies.enumerated() {
            var quoted = MessageReplyHelper.ReplyMeta()
            quoted.localMessageId = Int64(100 + index)
            quoted.senderPubkeyTail = reply.quotedTail
            quoted.sortTimestampMs = Int64(1_800_000_000 + index) * 1000
            quoted.senderName = reply.quotedName
            quoted.previewText = reply.ours ? "voice_E4954286.file.m4a" : "See you at five"
            if reply.quotedTail == MessageReplyHelper.pubkeyTail(ownKey), !unsent.contains(reply.body) {
                realm.add(try sentMessage(quoting: quoted, in: chat, voice: reply.ours, directory: directory))
            }
            let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.senderUniqueIdentifier = reply.ours ? nil : friend.uniqueIdentifier
            message.dateInterval = 1_800_000_100 + TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            if reply.file {
                let path = directory.appendingPathComponent(reply.body)
                try Data("plan".utf8).write(to: path)
                let messageFile = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
                messageFile.fileName = reply.body
                messageFile.fileType = .ready
                messageFile.fileSize = 4
                messageFile.internalFilePath = path.path
                messageFile.replyHeader = MessageReplyHelper.encode(quoted, bodyText: "")
                message.messageFile = messageFile
            }
            else {
                let messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
                messageText.text = MessageReplyHelper.encode(quoted, bodyText: reply.body)
                // Ours went and was delivered: a text of ours that was not waits in the tray while Amina is away,
                // not in the log (trayItems).
                messageText.isDelivered = reply.ours
                message.messageText = messageText
            }
            realm.add(message)
        }
        try realm.commitWriteTransaction()

        let user = OCTSubmanagerUserMock()
        user.publicKey = ownKey
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let delegate = QuietReplyConversation()
        kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        self.screen = screen
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        return screen
    }

    /// The message of ours that `quoted` quotes, dated as it says: a text with its words, or the voice message.
    private func sentMessage(quoting quoted: MessageReplyHelper.ReplyMeta,
                             in chat: OCTChat,
                             voice: Bool,
                             directory: URL) throws -> OCTMessageAbstract {
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = TimeInterval(quoted.sortTimestampMs) / 1000
        message.sortTimestamp = message.dateInterval
        if voice {
            let path = directory.appendingPathComponent(quoted.previewText)
            try Data("voice".utf8).write(to: path)
            let messageFile = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            messageFile.fileName = quoted.previewText
            messageFile.fileType = .ready
            messageFile.fileSize = 5
            messageFile.internalFilePath = path.path
            message.messageFile = messageFile
        }
        else {
            let messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            messageText.text = quoted.previewText
            messageText.isDelivered = true
            message.messageText = messageText
        }
        return message
    }

    /// The name and the words the quote over each reply of the screen's feed shows, by the words of the reply.
    private func shownQuotes(in screen: ChatPrivateController) throws -> [String: (name: String, words: String)] {
        let table = try XCTUnwrap(screen.view.descendants.compactMap { $0 as? UITableView }.first, "the chat has no feed")
        let source = try XCTUnwrap(table.dataSource)
        var quotes: [String: (name: String, words: String)] = [:]
        for row in 0..<table.numberOfRows(inSection: 0) {
            let cell = source.tableView(table, cellForRowAt: IndexPath(row: row, section: 0))
            guard let quote = cell.descendants.compactMap({ $0 as? ChatReplyQuoteView }).first(where: { !$0.isHidden }) else {
                continue
            }
            let body = MessageReplyHelper.plainBody(for: screen.messageEntry(atDisplayIndex: row).message) ?? ""
            let labels = quote.descendantLabels.map { $0.text ?? "" }
            quotes[body] = (labels.first ?? "", labels.dropFirst().first ?? "")
        }
        return quotes
    }
}

private final class QuietReplyConversation: ChatPrivateControllerDelegate {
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

private extension UIView {
    /// Every label under this one, hidden ones included.
    var descendantLabels: [UILabel] {
        return subviews.compactMap { $0 as? UILabel } + subviews.flatMap { $0.descendantLabels }
    }

    /// Every view under this one.
    var descendants: [UIView] {
        return subviews.flatMap { [$0] + $0.descendants }
    }
}
