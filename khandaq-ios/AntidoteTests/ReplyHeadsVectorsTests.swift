// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (02.12.2026, inbox #115): whom the head of a reply names, by the cases the clients share ("heads" in
/// tools/replies/reply_vectors.json), read where the repository keeps them: a reply begun to each message of a case and
/// what stands over the field (ChatReplyController.replyMeta, ChatReplyPreviewView.title), what the line over each quote
/// says on the rows of a chat as objcTox keeps them (MessageReplyHelper.namedHere), every draft, the wire and the words.
/// Each test goes through a whole set and lists every case that differs.
final class ReplyHeadsVectorsTests: XCTestCase {
    private static let start: Int64 = 1_795_870_000_000
    private static let keys: [String: String] = [
        "me": String(repeating: "A1", count: 28) + "AAAA0001",
        "A": String(repeating: "B2", count: 28) + "BBBB0002",
        "B": String(repeating: "C3", count: 28) + "CCCC0003",
        "C": String(repeating: "D4", count: 28) + "DDDD0004",
        "X": String(repeating: "E5", count: 28) + "EEEE0005",
    ]
    /// Our key in a group: one of its own in each.
    private static let groupSelf = String(repeating: "F6", count: 28) + "FFFF0006"
    private static let friendId = "heads-friend-A"
    private static let lesson = "Is the lesson at nine?"

    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var directories: [URL] = []
    private var kept: [AnyObject] = []

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        kept = []
        super.tearDown()
    }

    // MARK: - The sets

    /// Every case: a reply begun to each message it names (the key and the name its head carries, and the bar), and
    /// what the quote of each head shows in a chat that holds the messages of the case. iOS reads every message of a
    /// chat from its store, so a chat that reads its messages from a history is the same chat here.
    func testEveryCaseOfTheHeads() throws {
        let cases = try XCTUnwrap(try Self.heads()["cases"] as? [[String: Any]], "no cases of the heads")
        XCTAssertGreaterThan(cases.count, 40)
        let realmManager = try profile()
        var wrong: [String] = []
        var asked = 0
        for (at, one) in cases.enumerated() {
            let chat = try store(one, number: at + 1, in: realmManager)
            for write in one["writes"] as? [[String: Any]] ?? [] {
                asked += 1
                wrong += self.wrong(write, in: chat)
            }
            // Those under replies of their own one after another, each answered by a row of the case alone.
            var own = 0
            for read in one["reads"] as? [[String: Any]] ?? [] {
                asked += 1
                if let answered = Self.int(read["reply"]) {
                    wrong += try self.wrong(read, answeredBy: try XCTUnwrap(chat.rows[answered]), in: chat)
                }
                else {
                    wrong += try self.wrong(read, answeredBy: try reply(to: read, at: own, in: chat), in: chat)
                    own += 1
                }
            }
        }
        XCTAssertGreaterThan(asked, 200)
        XCTAssertTrue(wrong.isEmpty, "\(wrong.count) of \(asked) heads differ:\n" + wrong.joined(separator: "\n"))
    }

    /// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): every case of a caption that came in the fields of a file's BEGIN
    /// ("beginCaptions"), on the rows of a group as objcTox keeps them. A reply begun as the screen begins one
    /// (ChatGroupController.startReply), to the file or to a row of its caption, names the file by its id, its author
    /// and its time, and quotes the label of the file, or of its album, alone; a reply to a text quotes the text, and
    /// one to a photo whose caption came as a text that caption, as before.
    func testEveryCaseOfACaptionInTheFieldsOfABegin() throws {
        let cases = try XCTUnwrap(try Self.heads()["beginCaptions"] as? [[String: Any]], "no cases of the BEGIN")
        XCTAssertEqual(cases.count, 6)
        let realmManager = try profile()
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept.append(objects)
        var wrong: [String] = []
        var asked = 0
        for (at, one) in cases.enumerated() {
            let chat = try store(one, number: at + 1, in: realmManager)
            XCTAssertTrue(chat.group, "\(chat.number). \(chat.says)")
            let albums = MediaAlbumLog.build(messages: chat.messages, isGroup: true, nowMs: 0, withheld: chat.withholds)
            for write in one["writes"] as? [[String: Any]] ?? [] {
                asked += 1
                wrong += self.wrong(beginCaption: write, albums: albums, objects: objects, in: chat)
            }
        }
        XCTAssertEqual(asked, 16)
        XCTAssertTrue(wrong.isEmpty, "\(wrong.count) of \(asked) replies differ:\n" + wrong.joined(separator: "\n"))
    }

    /// Every draft of a reply, those kept by older versions with them, as it comes back and goes out
    /// (ChatReplyController.restoredMeta), and what stands over the field.
    func testEveryDraftOfTheHeads() throws {
        let drafts = try XCTUnwrap(try Self.heads()["drafts"] as? [[String: Any]], "no drafts of the heads")
        XCTAssertGreaterThan(drafts.count, 10)
        var wrong: [String] = []
        for draft in drafts {
            let says = draft["says"] as? String ?? "?"
            let kept = draft["kept"] as? [String: Any] ?? [:]
            var meta = MessageReplyHelper.ReplyMeta()
            meta.localMessageId = 7
            meta.sortTimestampMs = Self.start
            meta.previewText = Self.lesson
            meta.senderPubkeyTail = Self.tail(of: kept["author"] as? String, group: false)
            meta.senderName = kept["name"] as? String ?? ""
            meta.localSenderName = kept["ours"] as? Bool == true ? String(localized: "chat_reply_self_name") : nil
            guard let restored = ChatReplyController.restoredMeta(from: try JSONEncoder().encode(meta)) else {
                wrong.append("\(says): the draft does not come back")
                continue
            }
            let goesOut = draft["goesOut"] as? [String: Any] ?? [:]
            let want = describe(tail: Self.tail(of: goesOut["author"] as? String, group: false),
                                name: goesOut["name"] as? String ?? "",
                                over: draft["over"] as? String ?? "?")
            let got = describeSent(restored)
            if got != want {
                wrong.append("\(says): \(got), not \(want)")
            }
        }
        XCTAssertTrue(wrong.isEmpty, "\(wrong.count) of \(drafts.count) drafts differ:\n" + wrong.joined(separator: "\n"))
    }

    /// A head is written as it travels, and read back as it was written.
    func testEveryHeadTravelsAsItIsWritten() throws {
        let wires = try XCTUnwrap(try Self.heads()["wires"] as? [[String: Any]], "no wires of the heads")
        XCTAssertFalse(wires.isEmpty)
        var wrong: [String] = []
        for wire in wires {
            let text = wire["text"] as? String ?? "?"
            var meta = MessageReplyHelper.ReplyMeta()
            meta.localMessageId = Self.int64(wire["id"])
            meta.senderPubkeyTail = wire["tail"] as? String ?? ""
            meta.sortTimestampMs = Self.int64(wire["ms"])
            meta.senderName = wire["name"] as? String ?? ""
            meta.previewText = wire["words"] as? String ?? ""
            let written = MessageReplyHelper.encode(meta, bodyText: "")
            if written != text {
                wrong.append("written \(written.debugDescription), not \(text.debugDescription)")
            }
            let read = MessageReplyHelper.parse(text + "Thank you").reply
            let got = read.map { "\($0.localMessageId)|\($0.senderPubkeyTail)|\($0.sortTimestampMs)|\($0.senderName)|\($0.previewText)" }
            let want = "\(meta.localMessageId)|\(meta.senderPubkeyTail)|\(meta.sortTimestampMs)|\(meta.senderName)|\(meta.previewText)"
            if got != want {
                wrong.append("read \(got ?? "nothing"), not \(want)")
            }
        }
        XCTAssertTrue(wrong.isEmpty, wrong.joined(separator: "\n"))
    }

    /// The words an older version wrote for nobody and the words for us are nobody's name, and the labels of files and
    /// albums, in every language and with any number, are labels; other words are not.
    /// KHANDAQ (task 25, docs/APP-LANGUAGES.md decision 5, "language" of tools/replies): a device in a language other than
    /// those every client reads quotes a file or an album by the English label, one in those languages by its own, and
    /// every label it writes is one the receivers of today read. KHANDAQ (10.12.2026, PARITY MSG-02): a file without a
    /// name too, by "File", whatever stands for no name (none, nothing, spaces); it was quoted by nothing.
    func testAWriterInAnotherLanguageQuotesByTheEnglishLabel() throws {
        let heads = try Self.heads()
        XCTAssertEqual(Set(try XCTUnwrap(heads["wireLanguages"] as? [String])), AppStrings.wireLanguages)
        let cases = try XCTUnwrap(heads["labelsOnTheWire"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 11)
        let files: [String: (name: String, uti: String?)] = [
            "photo": ("IMG_0001.jpg", "public.jpeg"), "video": ("clip.mp4", "public.mpeg-4"),
            "voice": ("voice_E4954286.file.m4a", nil), "audio": ("song.mp3", "public.mp3"),
        ]
        var quoted = 0
        for one in cases {
            let language = try XCTUnwrap(one["language"] as? String)
            let words = try XCTUnwrap(one["words"] as? String)
            XCTAssertEqual(AppStrings.wireLanguage(language), one["wordsIn"] as? String, language)
            if let kind = one["kind"] as? String, kind == "file" {
                for name in [nil, "", " \n "] as [String?] {
                    XCTAssertEqual(MessageReplyHelper.replyPreviewLabel(fileName: name, filePath: nil, uti: nil,
                                                                        language: language),
                                   words, "\(language) a file named \(name.debugDescription)")
                }
            }
            else if let kind = one["kind"] as? String {
                let file = try XCTUnwrap(files[kind], "no file of the kind \(kind)")
                XCTAssertEqual(MessageReplyHelper.replyPreviewLabel(fileName: file.name, filePath: nil, uti: file.uti,
                                                                    language: language), words, "\(language) \(kind)")
            }
            else {
                let photos = one["photos"] as? Int ?? 0
                let videos = one["videos"] as? Int ?? 0
                XCTAssertEqual(MediaAlbumActions.quote(count: photos + videos, videos: videos, language: language), words,
                               "\(language) album")
            }
            XCTAssertTrue(ReplyHeads.isFileLabel(words) || ReplyHeads.isAlbumLabel(words),
                          "\(language): \(words) is no label the receivers read")
            quoted += 1
        }
        XCTAssertEqual(quoted, cases.count, "every case")
    }

    /// KHANDAQ (10.12.2026, PARITY MSG-02): a reply is offered to a file without a name, and its quote says "File" in
    /// the words of the wire, as Android quotes it; in each of the languages every client reads, by its own word, and in
    /// another one by the English. A file with a name is still quoted by it, and a picture by its kind.
    func testAReplyToAFileWithoutANameQuotesItAsAFile() throws {
        let own = ChatReplyController.OwnAuthor(name: "Yusuf", publicKey: Self.keys["me"] ?? "")
        let labels = ["en": "File", "ru": "\u{0424}\u{0430}\u{0439}\u{043B}", "ar": "\u{0645}\u{0644}\u{0641}",
                      "zh": "\u{6587}\u{4EF6}", "de": "File", "ja": "File"]
        for (language, label) in labels.sorted(by: { $0.key < $1.key }) {
            AppLanguage.set(language)
            for name in [nil, "", "   "] as [String?] {
                let file = try fileMessage(named: name)
                XCTAssertEqual(MessageReplyHelper.previewText(for: file), label, "\(language) \(name.debugDescription)")
                let meta = try XCTUnwrap(ChatReplyController.replyMeta(for: file, own: own, friend: { _ in nil }),
                                         "\(language): no reply begins to a file named \(name.debugDescription)")
                XCTAssertEqual(meta.previewText, label, language)
                XCTAssertTrue(ReplyHeads.isFileLabel(meta.previewText), "\(language): \(meta.previewText)")
            }
        }
        AppLanguage.set("en")
        XCTAssertEqual(MessageReplyHelper.previewText(for: try fileMessage(named: "report.pdf")), "report.pdf")
        XCTAssertEqual(MessageReplyHelper.previewText(for: try fileMessage(named: "IMG_0001.jpg")), "Photo")
    }

    /// A file of ours in a chat, named `name`, with no type of its own.
    private func fileMessage(named name: String?) throws -> OCTMessageAbstract {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = "heads-file-\(UUID().uuidString)"
        message.dateInterval = Double(Self.start) / 1000
        message.sortTimestamp = message.dateInterval
        message.messageFile = file
        return message
    }

    func testTheWordsAndTheLabelsOfTheHeads() throws {
        let heads = try Self.heads()
        let unknownWords = try XCTUnwrap(heads["unknownWords"] as? [String])
        let selfWords = try XCTUnwrap(heads["selfWords"] as? [String])
        XCTAssertEqual(ReplyHeads.unknownWords, unknownWords)
        XCTAssertEqual(ReplyHeads.selfWords, selfWords)
        for word in unknownWords + selfWords {
            XCTAssertEqual(ReplyHeads.carriedName(word), "", word)
            XCTAssertEqual(ReplyHeads.carriedName(" " + word.uppercased() + " "), "", word)
        }
        XCTAssertTrue(ReplyHeads.isUnknownWord("unknown"))
        XCTAssertFalse(ReplyHeads.isUnknownWord("Unknown soldier"))
        XCTAssertFalse(ReplyHeads.isSelfWord("Yousef"))
        XCTAssertEqual(ReplyHeads.carriedName(" Amina "), "Amina")

        let labels = try XCTUnwrap(heads["fileLabels"] as? [String: [String]])
        var wrong: [String] = []
        for words in labels["files"] ?? [] where !ReplyHeads.isFileLabel(words) {
            wrong.append("no file label: \(words)")
        }
        for words in labels["albums"] ?? [] where !ReplyHeads.isAlbumLabel(words) {
            wrong.append("no album label: \(words)")
        }
        for words in labels["words"] ?? [] where ReplyHeads.isFileLabel(words) || ReplyHeads.isAlbumLabel(words) {
            wrong.append("a label: \(words)")
        }
        XCTAssertFalse((labels["files"] ?? []).isEmpty)
        XCTAssertFalse((labels["albums"] ?? []).isEmpty)
        XCTAssertFalse((labels["words"] ?? []).isEmpty)
        XCTAssertTrue(wrong.isEmpty, wrong.joined(separator: "\n"))
    }

    // MARK: - A case

    /// A chat of a case as objcTox keeps it: its rows by their number in the case, and how the chat reads them.
    private struct CaseChat {
        let number: Int
        let says: String
        let group: Bool
        let known: [String: [String: Any]]
        let rows: [Int: OCTMessageAbstract]
        let messages: Results<OCTMessageAbstract>
        let friend: OCTFriend
        let names: ReplyAuthorNames
        let withholds: (OCTMessageAbstract) -> Bool
        let chatId: String

        var authors: ReplyTargetMatcher.Authors {
            return group
                ? .group(ownTail: ReplyHeadsVectorsTests.tail(of: "me", group: true))
                : .direct(ownTail: ReplyHeadsVectorsTests.tail(of: "me", group: false),
                          personTail: ReplyHeadsVectorsTests.tail(of: "A", group: false))
        }

        func name(of author: String) -> String {
            return known[author]?["name"] as? String ?? ""
        }
    }

    /// The rows of the case `one` in a chat of their own in `realmManager`.
    private func store(_ one: [String: Any], number: Int, in realmManager: OCTRealmManager) throws -> CaseChat {
        let group = one["group"] as? Bool ?? false
        let known = one["known"] as? [String: [String: Any]] ?? [:]
        let chatId = "heads-case-\(number)"

        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.uniqueIdentifier = Self.friendId
        friend.publicKey = try XCTUnwrap(Self.keys["A"])
        friend.name = known["A"]?["name"] as? String
        friend.nickname = known["A"]?["alias"] as? String ?? ""

        let realm: RLMRealm = realmManager.realm
        var rows: [Int: OCTMessageAbstract] = [:]
        realm.beginWriteTransaction()
        for (place, row) in (one["log"] as? [[String: Any]] ?? []).enumerated() {
            let message = try self.row(row, place: place, of: number, group: group, known: known)
            message.chatUniqueIdentifier = chatId
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): a row of a caption that came in the fields of the BEGIN of
            // the file of row `inBegin`, as objcTox marks it: the uniqueIdentifier of the row of its file, and the hash
            // of the tail it came in on the file, whose id every file of a group keeps.
            if let fileRow = Self.int(row["inBegin"]) {
                let file = try XCTUnwrap(rows[fileRow]?.messageFile, "\(chatId): row \(fileRow) is no file")
                message.beginCaptionOf = rows[fileRow]?.uniqueIdentifier
                file.beginCaptionTail = Data(repeating: 0x5A, count: 32)
                if file.groupMsgIdHashHex == nil {
                    file.groupMsgIdHashHex = String(repeating: "C4", count: 31) + String(format: "%02X", fileRow)
                }
            }
            realm.add(message)
            rows[try XCTUnwrap(Self.int(row["row"]))] = message
        }
        try realm.commitWriteTransaction()

        // As the screens read them: the newest first (ChatPrivateController, ChatGroupController).
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        kept.append(objects)
        let messages = objects.messages(predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chatId))
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))

        let names: ReplyAuthorNames
        let withholds: (OCTMessageAbstract) -> Bool
        if group {
            // As ChatGroupController.replyAuthorNames: each member by the name they gave themselves, "" for none.
            names = ReplyAuthorNames(people: known.filter { $0.key != "me" }.map { member in
                (key: Self.keys[member.key], name: NameDisplay.memberCleanName(member.value["name"] as? String), alias: "")
            }, role: .member)
            // A relayed row is nobody's here: nothing attributes it (AirGroupTranscript.withholdsAuthor).
            let groups = HeadsUnattributingGroups()
            let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.isGroup = true
            kept += [groups, chat]
            withholds = { AirGroupTranscript.withholdsAuthor(of: $0, in: chat, groups: groups) }
        }
        else {
            // As ChatPrivateController.replyAuthorNames: the contact as this device shows them, and the alias it gives.
            names = ReplyAuthorNames(people: [(key: friend.publicKey, name: friend.cleanName, alias: NameDisplay.clean(friend.nickname))],
                                     role: .contact)
            withholds = { _ in false }
        }
        return CaseChat(number: number,
                        says: one["says"] as? String ?? "?",
                        group: group,
                        known: known,
                        rows: rows,
                        messages: messages,
                        friend: friend,
                        names: names,
                        withholds: withholds,
                        chatId: chatId)
    }

    /// A row of a case: ours, a member's (live, or relayed when nobody confirmed its author) or the person's; a text, a
    /// photo or a file, an item of an album, a private message of a group.
    private func row(_ row: [String: Any], place: Int, of number: Int, group: Bool, known: [String: [String: Any]]) throws -> OCTMessageAbstract {
        let author = try XCTUnwrap(row["author"] as? String)
        let confirmed = row["confirmed"] as? Bool ?? true
        let key = try XCTUnwrap(Self.key(of: author, group: group))
        let name = known[author]?["name"] as? String ?? ""
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = "heads-\(number)-row-\(Self.int(row["row"]) ?? place)"
        let date = Double(Self.start + Self.int64(row["ms"])) / 1000
        message.dateInterval = date
        message.sortTimestamp = date
        // KHANDAQ (inbox #162): a row that came after it was sent. Of the history of a group, kept as objcTox keeps
        // one (OCTRealmManager): dated by its record, never after it came here; whether its author is confirmed is the
        // case's (below).
        if let arrived = row["arrived"], group {
            let came = Double(Self.start + Self.int64(arrived)) / 1000
            message.dateInterval = min(date, came)
            message.sortTimestamp = message.dateInterval
        }
        // KHANDAQ (inbox #198): a text of a person that came after it was sent: when it came, and the time its trailer
        // says (tssent), as objcTox keeps it.
        else if let arrived = row["arrived"] {
            message.dateInterval = Double(Self.start + Self.int64(arrived)) / 1000
            message.sortTimestamp = min(date, message.dateInterval)
            message.tssent = date.rounded(.down)
        }

        let kind = row["kind"] as? String ?? "text"
        if kind == "text" {
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = row["words"] as? String ?? ""
            text.isDelivered = true
            message.messageText = text
        }
        else {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = row["name"] as? String
                ?? (kind == "file" ? "report.pdf" : kind == "video" ? "clip \(place).mp4" : "photo \(place).png")
            if let album = row["album"] as? [String: Any] {
                let of = UInt8(Self.int(album["of"]) ?? 1)
                let tag = MediaAlbum.Tag(album: String(repeating: String(format: "%02x", 0x40 + of), count: 8),
                                         index: Self.int(album["index"]),
                                         count: Self.int(album["count"]) ?? 2,
                                         videos: 0,
                                         hasCaption: album["caption"] as? Bool ?? false)
                let hex = try XCTUnwrap(MediaAlbum.makeTag(tag, random16: [UInt8](repeating: 0x11, count: 16)))
                if group {
                    file.groupMsgIdHashHex = hex
                }
                else {
                    file.fileIdHex = hex
                }
            }
            message.messageFile = file
        }

        let ours = author == "me" && confirmed
        if group {
            if !ours {
                if confirmed {
                    // A live entry keeps the key of its author on itself.
                    message.groupSenderPeerId = 7
                    message.groupPrivatePeerPubkey = key
                }
                else {
                    // The history brought it with a key and a name of its choice, through the member `via`.
                    message.groupHistorySync = true
                    message.messageText?.groupSenderPubkey = key
                    message.messageFile?.groupSenderPubkey = key
                    message.groupRelayerPubkey = (row["via"] as? String).flatMap { Self.key(of: $0, group: group) }
                }
                message.messageText?.groupPeerName = name
                message.messageFile?.groupPeerName = name
            }
            if row["private"] as? Bool == true {
                message.groupPrivateMessage = true
                if ours {
                    message.groupPrivatePeerPubkey = Self.keys["A"]
                }
            }
        }
        else if !ours {
            message.senderUniqueIdentifier = Self.friendId
        }
        XCTAssertEqual(message.isOutgoing(), ours, "row \(row)")
        return message
    }

    /// A reply of its own, far from the time of every head: ours when its head names a message by its id, an id being
    /// of a row on the device that wrote the reply; else the person's, or a member's.
    private func reply(to read: [String: Any], at place: Int, in chat: CaseChat) throws -> OCTMessageAbstract {
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = "heads-\(chat.number)-reply-\(place)"
        message.chatUniqueIdentifier = chat.chatId
        let date = Double(Self.start + Int64(10 + place) * 60_000) / 1000
        message.dateInterval = date
        message.sortTimestamp = date
        if Self.int(read["id"]) ?? 0 == 0 {
            if chat.group {
                message.groupSenderPeerId = 9
                message.groupPrivatePeerPubkey = Self.keys["A"]
            }
            else {
                message.senderUniqueIdentifier = Self.friendId
            }
        }
        return message
    }

    // MARK: - What a case says

    /// A reply begun to the row of `write`: the key and the name its head carries as it travels, and the bar.
    private func wrong(_ write: [String: Any], in chat: CaseChat) -> [String] {
        guard let number = Self.int(write["row"]), let message = chat.rows[number] else {
            return ["\(chat.number). \(chat.says) No row \(write)"]
        }
        let own = ChatReplyController.OwnAuthor(name: chat.name(of: "me"), publicKey: Self.key(of: "me", group: chat.group) ?? "")
        let friend = chat.friend
        guard let meta = ChatReplyController.replyMeta(for: message,
                                                       own: own,
                                                       friend: { $0 == ReplyHeadsVectorsTests.friendId ? friend : nil },
                                                       withholdsAuthor: chat.withholds(message)) else {
            return ["\(chat.number). \(chat.says) Row \(number): no reply begins"]
        }
        let want = describe(tail: Self.tail(of: write["author"] as? String, group: chat.group),
                            name: write["name"] as? String ?? "",
                            over: write["over"] as? String ?? "?")
        let got = describeSent(meta)
        var wrong = got == want ? [] : ["\(chat.number). \(chat.says) Row \(number): \(got), not \(want)"]
        // KHANDAQ (inbox #162): the time it carries, when the message was sent, never when it came here.
        if let ms = write["ms"] {
            let carried = MessageReplyHelper.parse(MessageReplyHelper.encode(meta, bodyText: "Thank you")).reply?.sortTimestampMs
            if carried != Self.start + Self.int64(ms) {
                wrong.append("\(chat.number). \(chat.says) Row \(number): carries \(String(describing: carried)), not \(Self.start + Self.int64(ms))")
            }
        }
        return wrong
    }

    /// What the line over the quote of `read` shows, its reply being `reply`.
    private func wrong(_ read: [String: Any], answeredBy reply: OCTMessageAbstract, in chat: CaseChat) throws -> [String] {
        var head = MessageReplyHelper.ReplyMeta()
        if let id = Self.int(read["id"]), id != 0 {
            head.localMessageId = MessageReplyHelper.stableLocalId(try XCTUnwrap(chat.rows[id]).uniqueIdentifier)
        }
        head.senderPubkeyTail = Self.tail(of: read["author"] as? String, group: chat.group)
        head.sortTimestampMs = Self.start + Self.int64(read["ms"])
        head.senderName = read["name"] as? String ?? ""
        head.previewText = read["words"] as? String ?? ""
        // As it came: a head is read from the text it travels in.
        let arrived = MessageReplyHelper.parse(MessageReplyHelper.encode(head, bodyText: "Thank you")).reply
        let messages = chat.messages
        let headsChat = ReplyHeads.chat(near: { ReplyTargetMatcher.messagesNear($0, in: messages) },
                                        reply: reply,
                                        authors: chat.authors,
                                        names: chat.names,
                                        ownTail: Self.tail(of: "me", group: chat.group),
                                        isGroup: chat.group,
                                        withholds: chat.withholds)
        let named = MessageReplyHelper.namedHere(arrived, in: headsChat, ourReply: reply.isOutgoing())
        let got: String
        if let named = named {
            got = named.localSenderName.map { "you (\($0))" } ?? "name \(named.senderName.debugDescription)"
        }
        else {
            got = "no quote"
        }

        let said = read["said"] as? String ?? ""
        let want: String
        switch read["shows"] as? String ?? "?" {
            case "you":
                want = "you (\(String(localized: "chat_reply_self_name")))"
            case "name", "header":
                want = "name \(said.debugDescription)"
            case "label":
                let key = Self.key(of: read["of"] as? String ?? "?", group: chat.group) ?? "?"
                let label = KhandaqNames.fallbackLabel(publicKey: key, role: chat.group ? .member : .contact, language: NameDisplay.language)
                want = "name \(label.debugDescription)"
            case "unconfirmed":
                want = "name \(String(localized: "air_group_author_unconfirmed").debugDescription)"
            case "unknown":
                want = "name \("".debugDescription)"
            case let other:
                want = "shows \(other)"
        }
        guard got != want else {
            return []
        }
        let asked = (try? JSONSerialization.data(withJSONObject: read, options: [.sortedKeys]))
            .flatMap { String(data: $0, encoding: .utf8) } ?? "\(read)"
        return ["\(chat.number). \(chat.says) \(asked): \(got), not \(want)"]
    }

    /// A reply begun to the row of `write`, of a case of the captions of a BEGIN, as the screen begins one
    /// (ChatGroupController.startReply): a whole by its first part, a row of such a caption by its file, quoted by the
    /// label of the file or of its album (BeginCaptionRows.quote), any other item of an album by its album
    /// (MediaAlbumActions.quote), any other picture by the caption the screen shows under it (captionShown). The id,
    /// the key, the name, the bar, the time and the words it carries.
    private func wrong(beginCaption write: [String: Any], albums: MediaAlbumLog, objects: OCTSubmanagerObjects,
                       in chat: CaseChat) -> [String] {
        let says = "\(chat.number). \(chat.says)"
        guard let number = Self.int(write["row"]), let row = chat.rows[number] else {
            return ["\(says) No row \(write)"]
        }
        guard let target = BeginCaptionRows.replyTarget(of: GroupWholeShown.whole(of: row)) else {
            return ["\(says) Row \(number): no reply begins, its file is gone"]
        }
        let replies = ChatReplyController()
        replies.captionOf = { Self.captionShown(under: $0, albums: albums, in: chat) }
        let album = albums.album(containing: target).map { MediaAlbumActions.quote(of: $0) }
        let quoting = BeginCaptionRows.quote(of: target) ?? album
        let own = ChatReplyController.OwnAuthor(name: chat.name(of: "me"), publicKey: Self.key(of: "me", group: true))
        replies.startReply(to: target, submanagerObjects: objects, own: own, theme: ThemeAppearance.resolvedTheme(),
                           withholdsAuthor: chat.withholds(target), quoting: quoting)
        guard let meta = replies.pendingMeta else {
            return ["\(says) Row \(number): no reply begins"]
        }
        var wrong: [String] = []
        let named = Self.int(write["id"]).flatMap { chat.rows[$0] }
        if named.map({ MessageReplyHelper.stableLocalId($0.uniqueIdentifier ?? "") }) != meta.localMessageId {
            wrong.append("\(says) Row \(number): names another message than row \(String(describing: write["id"]))")
        }
        let want = describe(tail: Self.tail(of: write["author"] as? String, group: true),
                            name: write["name"] as? String ?? "",
                            over: write["over"] as? String ?? "?")
        let got = describeSent(meta)
        if got != want {
            wrong.append("\(says) Row \(number): \(got), not \(want)")
        }
        let carried = MessageReplyHelper.parse(MessageReplyHelper.encode(meta, bodyText: "Thank you")).reply
        if carried?.sortTimestampMs != Self.start + Self.int64(write["ms"]) {
            wrong.append("\(says) Row \(number): carries \(String(describing: carried?.sortTimestampMs)), "
                         + "not \(Self.start + Self.int64(write["ms"]))")
        }
        if carried?.previewText != write["words"] as? String {
            wrong.append("\(says) Row \(number): quotes \(String(describing: carried?.previewText)), "
                         + "not \(String(describing: write["words"]))")
        }
        return wrong
    }

    /// The caption the screen shows under `file` (ChatGroupController.captionShown): its album's under an item of an
    /// album, else the text right after it in the log, by its author and within its 5 s (ChatGroupController.isCaption,
    /// short of its other rules, which no case of the BEGIN asks for).
    private static func captionShown(under file: OCTMessageAbstract, albums: MediaAlbumLog,
                                     in chat: CaseChat) -> OCTMessageAbstract? {
        guard file.messageFile != nil else {
            return nil
        }
        if let album = albums.album(containing: file) {
            return album.caption
        }
        // The log is the newest first: the row after the file stands before it.
        let place = chat.messages.indexOfObject(file)
        guard place > 0, let next = chat.messages.object(at: place - 1), next.messageFile == nil,
              !(next.messageText?.text ?? "").isEmpty, next.isOutgoing() == file.isOutgoing(),
              (0 ... 5).contains(next.dateInterval - file.dateInterval),
              let author = MediaAlbumLog.captionAuthor(of: file, withheld: chat.withholds),
              MediaAlbumLog.captionAuthor(of: next, withheld: chat.withholds) == author else {
            return nil
        }
        return next
    }

    private func describe(tail: String, name: String, over: String) -> String {
        let bar: String
        switch over {
            case "you":
                bar = String(localized: "chat_reply_header_self")
            case "name":
                // The name isolated in our words (UX-1, CNT-09); the vectors say whom the bar names.
                bar = String(localized: "chat_reply_header", NameDisplay.isolate(name))
            case "message":
                bar = String(localized: "chat_reply_header_message")
            default:
                bar = "over \(over)"
        }
        return "tail \(tail.debugDescription), name \(name.debugDescription), bar \(bar.debugDescription)"
    }

    /// The head of a reply begun as it travels, and the bar over the field.
    private func describeSent(_ meta: MessageReplyHelper.ReplyMeta) -> String {
        guard let sent = MessageReplyHelper.parse(MessageReplyHelper.encode(meta, bodyText: "Thank you")).reply else {
            return "no head on the wire"
        }
        return "tail \(sent.senderPubkeyTail.debugDescription), name \(sent.senderName.debugDescription), "
            + "bar \(ChatReplyPreviewView.title(for: meta).debugDescription)"
    }

    // MARK: - Helpers

    /// The heads of tools/replies/reply_vectors.json in the checkout the tests were built from.
    private static func heads() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/replies/reply_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        return try XCTUnwrap(vectors["heads"] as? [String: Any], "the vectors have no heads")
    }

    private static func key(of author: String, group: Bool) -> String? {
        return author == "me" && group ? groupSelf : keys[author]
    }

    /// The tail of the key of `author` as a head carries it, "" for none.
    private static func tail(of author: String?, group: Bool) -> String {
        return author.flatMap { key(of: $0, group: group) }.map { MessageReplyHelper.pubkeyTail($0) } ?? ""
    }

    private static func int(_ value: Any?) -> Int? {
        return (value as? NSNumber)?.intValue
    }

    private static func int64(_ value: Any?) -> Int64 {
        return (value as? NSNumber)?.int64Value ?? 0
    }

    /// A profile of the test's own, made from the app's classes.
    private func profile() throws -> OCTRealmManager {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("reply-heads-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        return realmManager
    }
}

/// Groups that attribute no relayed row to its author: whoever it names, nobody confirmed them.
private final class HeadsUnattributingGroups: OCTSubmanagerGroupsMock {
    override func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
        return false
    }
}
