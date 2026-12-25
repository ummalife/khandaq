// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (02.12.2026, inbox #113): the header a forward writes over the words of a text, and how a chat shows a text
/// that has one, Saved Messages above all, by the cases the clients share (tools/forwards/forward_vectors.json), read
/// where the repository keeps them; then what a forward hands the core and what it keeps in Saved Messages.
final class ForwardVectorsTests: XCTestCase {
    private static let friendId = "forward-friend-A"
    /// KHANDAQ (GRP-29): the keys in a group of the author and the members who relayed the rows of "relayed".
    private static let relayedKeys = ["A": String(repeating: "B2", count: 32), "Z": String(repeating: "E5", count: 32),
                                      "W": String(repeating: "97", count: 32)]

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

    /// The mark, the dot, the limits and the words of every language are those of the vectors.
    func testTheWordsOfTheForwards() throws {
        let vectors = try Self.vectors()
        XCTAssertEqual(ForwardHeaders.mark, vectors["mark"] as? String)
        XCTAssertEqual(ForwardHeaders.dot, vectors["dot"] as? String)
        XCTAssertEqual(ForwardHeaders.headerMaxChars, (vectors["headerMaxChars"] as? NSNumber)?.intValue)
        XCTAssertEqual(ForwardHeaders.maxHeaders, (vectors["maxHeaders"] as? NSNumber)?.intValue)
        XCTAssertEqual(ReplyHeads.unknownWords, vectors["unknownWords"] as? [String])
        XCTAssertEqual(ReplyHeads.selfWords, vectors["selfWords"] as? [String])
        let from = try XCTUnwrap(vectors["from"] as? [String])
        let nobody = try XCTUnwrap(vectors["nobody"] as? [String])
        XCTAssertFalse(from.isEmpty)
        XCTAssertFalse(nobody.isEmpty)
        var wrong: [String] = []
        for words in from {
            let read = ForwardHeaders.parse(ForwardHeaders.mark + words + "Amina\nSalam")?.names.first
            if read != ForwardHeaders.Named(name: "Amina", group: nil) {
                wrong.append("\(words.debugDescription) names \(String(describing: read))")
            }
        }
        for words in nobody + ReplyHeads.unknownWords {
            let read = ForwardHeaders.parse(ForwardHeaders.mark + words + "\nSalam")?.names.first
            if read != ForwardHeaders.Named(name: "", group: nil) {
                wrong.append("\(words.debugDescription) names \(String(describing: read))")
            }
            // Nobody with the group, as a client writes a member whose authorship nobody confirmed.
            let grouped = ForwardHeaders.parse(ForwardHeaders.mark + words + ForwardHeaders.dot + "Lessons\nSalam")?.names.first
            if grouped != ForwardHeaders.Named(name: "", group: "Lessons") {
                wrong.append("\(words.debugDescription) with the group names \(String(describing: grouped))")
            }
        }
        // The words after "Forwarded from" are trimmed of what lies at or under U+0020 alone, as the line is: a space of
        // another kind before the dot leaves nobody with the group, as the reference reads it (tools/forwards).
        for space in ["\u{00A0}", "\u{3000}"] {
            let read = ForwardHeaders.parse(ForwardHeaders.mark + from[0] + space + ForwardHeaders.dot + "Lessons\nSalam")?.names.first
            if read != ForwardHeaders.Named(name: "", group: "Lessons") {
                wrong.append("\(from[0].debugDescription), \(space.debugDescription) and the dot name \(String(describing: read))")
            }
        }
        XCTAssertTrue(wrong.isEmpty, wrong.joined(separator: "\n"))
    }

    /// Every read: the side of the row, the line over its words, and the words, in Saved Messages, with a person and in
    /// a group (ForwardHeaders.rowSide); and the text the conversation shows, the author named by the name they gave
    /// themselves when they are confirmed or the label of their key (ForwardHeaders.shown, as ChatPrivateController and
    /// ChatGroupController call it).
    func testEveryReadOfTheForwards() throws {
        let vectors = try Self.vectors()
        let keys = try XCTUnwrap(vectors["keys"] as? [String: String])
        let reads = try XCTUnwrap(vectors["reads"] as? [[String: Any]])
        XCTAssertGreaterThan(reads.count, 30)
        var wrong: [String] = []
        for read in reads {
            let chat = read["in"] as? String ?? "?"
            let author = read["author"] as? String ?? "?"
            let text = read["text"] as? String ?? ""
            let words = read["words"] as? String ?? ""
            let key = keys[author] ?? ""
            let group = chat == "group"
            let row = ForwardHeaders.rowSide(text: text, inSavedMessages: chat == "saved", outgoing: author == "me")

            let line = read["line"] as? [String: Any]
            let wantLine: ForwardHeaders.Line?
            var wantShown = words
            var shownName: String?
            switch line?["shows"] as? String {
                case nil:
                    wantLine = nil
                case "said":
                    let name = line?["name"] as? String ?? ""
                    let inGroup = line?["group"] as? String
                    wantLine = .said(name: name, group: inGroup)
                    shownName = name
                    wantShown = Self.shownLine(name: name, group: inGroup) + "\n" + words
                case "author":
                    wantLine = .author
                    if let role = line?["label"] as? String {
                        shownName = KhandaqNames.fallbackLabel(publicKey: key, role: role == "member" ? .member : .contact,
                                                               language: NameDisplay.language)
                    }
                    else {
                        shownName = line?["name"] as? String ?? ""
                    }
                    wantShown = Self.shownLine(name: shownName ?? "", group: nil) + "\n" + words
                case "you":
                    wantLine = .you
                    wantShown = Self.shownLine(name: String(localized: "chat_reply_self_name"), group: nil) + "\n" + words
                case let other:
                    wantLine = nil
                    wrong.append("\(read): shows \(String(describing: other))")
            }
            let wantSide: ForwardHeaders.Side = read["side"] as? String == "end" ? .own : .other
            let want = "side \(wantSide), line \(String(describing: wantLine)), words \(words.debugDescription)"
            let got = "side \(row.side), line \(String(describing: row.line)), words \(row.words.debugDescription)"
            if got != want {
                wrong.append("\(Self.json(read)): \(got), not \(want)")
            }
            if chat == "saved" && row.showsAuthor {
                wrong.append("\(Self.json(read)): the author shows over a row of Saved Messages")
            }

            // The name the author gave themselves, as the conversation reads it.
            let ownName = read["name"] as? String ?? ""
            let authorName = group
                ? NameDisplay.memberCleanName(ownName)
                : NameDisplay.contactCleanName(nickname: nil, name: ownName, publicKey: key)
            let label = KhandaqNames.fallbackLabel(publicKey: key, role: group ? .member : .contact, language: NameDisplay.language)
            let shown = ForwardHeaders.shown(text, inSavedMessages: chat == "saved", outgoing: author == "me",
                                             authorName: author == "me" ? nil : authorName, authorLabel: label,
                                             withholdsAuthor: !(read["confirmed"] as? Bool ?? true))
            if shown != wantShown {
                wrong.append("\(Self.json(read)): shows \(shown.debugDescription), not \(wantShown.debugDescription)"
                             + " (\(shownName ?? "no line"))")
            }
        }
        XCTAssertTrue(wrong.isEmpty, "\(wrong.count) differences in \(reads.count) reads:\n" + wrong.joined(separator: "\n"))
    }

    /// Every write: what a forward of a row sends, to people or into Saved Messages (MessageForwarder.forwardedText on
    /// the source MessageForwarder.forwardSource makes of the row), read back by the rule of every client.
    func testEveryWriteOfTheForwards() throws {
        let vectors = try Self.vectors()
        let keys = try XCTUnwrap(vectors["keys"] as? [String: String])
        let writes = try XCTUnwrap(vectors["writes"] as? [[String: Any]])
        XCTAssertGreaterThan(writes.count, 20)
        var wrong: [String] = []
        for write in writes {
            let from = write["from"] as? String ?? "?"
            let author = write["author"] as? String ?? "?"
            let key = keys[author] ?? ""
            let name = write["name"] as? String ?? ""
            let confirmed = write["confirmed"] as? Bool ?? true
            let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            friend.uniqueIdentifier = Self.friendId
            friend.publicKey = key
            friend.name = name
            friend.nickname = write["alias"] as? String ?? ""
            let message = try self.message(write["text"] as? String ?? "", author: author, key: key, name: name,
                                           confirmed: confirmed, inGroup: from == "group")
            let source = MessageForwarder.forwardSource(of: message,
                                                        ownName: author == "me" ? name : "Yusuf",
                                                        inSavedMessages: from == "saved",
                                                        isGroup: from == "group",
                                                        groupTitle: write["group"] as? String,
                                                        withholdsAuthor: !confirmed,
                                                        friend: { $0 == ForwardVectorsTests.friendId ? friend : nil })
            let goes = MessageForwarder.forwardedText(message, source: source, toSaved: write["to"] as? String == "saved")

            let got = Self.describe(goes)
            let want = Self.describe(write["goes"] as? [String: Any], key: key)
            if got != want {
                wrong.append("\(Self.json(write)): \(got), not \(want)")
            }
        }
        XCTAssertTrue(wrong.isEmpty, "\(wrong.count) of \(writes.count) writes differ:\n" + wrong.joined(separator: "\n"))
    }

    /// KHANDAQ (task 25, docs/APP-LANGUAGES.md decision 5, "language" of tools/forwards): a write with a language is made
    /// by a device in that language: its line is in the words of "wordsIn", English for a language other than those
    /// every client reads, the label of a key in it too; a device in one of those writes its own.
    func testAWriterInAnotherLanguageWritesTheWordsOfEnglish() throws {
        let vectors = try Self.vectors()
        XCTAssertEqual(Set(try XCTUnwrap(vectors["wireLanguages"] as? [String])), AppStrings.wireLanguages)
        let keys = try XCTUnwrap(vectors["keys"] as? [String: String])
        let writes = try XCTUnwrap(vectors["writes"] as? [[String: Any]]).filter { $0["language"] != nil }
        XCTAssertGreaterThanOrEqual(writes.count, 12)
        var wrong: [String] = []
        for write in writes {
            let language = try XCTUnwrap(write["language"] as? String)
            let wordsIn = try XCTUnwrap(write["wordsIn"] as? String)
            XCTAssertEqual(AppStrings.wireLanguage(language), wordsIn, language)
            let from = write["from"] as? String ?? "?"
            let author = write["author"] as? String ?? "?"
            let key = keys[author] ?? ""
            let name = write["name"] as? String ?? ""
            let confirmed = write["confirmed"] as? Bool ?? true
            let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            friend.uniqueIdentifier = Self.friendId
            friend.publicKey = key
            friend.name = name
            friend.nickname = write["alias"] as? String ?? ""
            let message = try self.message(write["text"] as? String ?? "", author: author, key: key, name: name,
                                           confirmed: confirmed, inGroup: from == "group")
            let source = MessageForwarder.forwardSource(of: message,
                                                        ownName: author == "me" ? name : "Yusuf",
                                                        inSavedMessages: from == "saved",
                                                        isGroup: from == "group",
                                                        groupTitle: write["group"] as? String,
                                                        withholdsAuthor: !confirmed,
                                                        language: language,
                                                        friend: { $0 == ForwardVectorsTests.friendId ? friend : nil })
            let goes = MessageForwarder.forwardedText(message, source: source, toSaved: write["to"] as? String == "saved",
                                                      language: language)
            let header = (write["goes"] as? [String: Any])?["header"] as? [String: Any]
            let wanted: String?
            if let header = header {
                let group = header["group"] as? String
                let line: ForwardHeaders.Header = header["label"] != nil ? .label(group: group)
                    : .named(name: header["name"] as? String ?? "", group: group)
                let role: KhandaqNames.Role = header["label"] as? String == "member" ? .member : .contact
                wanted = ForwardHeaders.headerLine(line, label: KhandaqNames.fallbackLabel(publicKey: key, role: role,
                                                                                          language: wordsIn),
                                                   language: wordsIn)
            }
            else {
                wanted = nil
            }
            if goes?.header != wanted {
                wrong.append("\(Self.json(write)): \(String(describing: goes?.header)), not \(String(describing: wanted))")
            }
            // The words of English as the contract writes them, whatever this device's tables say.
            if wordsIn == "en", let line = goes?.header {
                let english = try XCTUnwrap(vectors["from"] as? [String]).first ?? "?"
                let nobody = try XCTUnwrap(vectors["nobody"] as? [String]).first ?? "?"
                XCTAssertTrue(line.hasPrefix(ForwardHeaders.mark + english) || line.hasPrefix(ForwardHeaders.mark + nobody),
                              "\(language): \(line)")
            }
        }
        XCTAssertTrue(wrong.isEmpty, "\(wrong.count) of \(writes.count) writes differ:\n" + wrong.joined(separator: "\n"))

        // The label of the key of a contact with no name of their own goes into the line in the same words, from a device
        // whose language has words of its own too.
        let key = keys["A"] ?? ""
        try withGermanWords {
            try self.labelsGoInTheWordsOfTheLine(key: key)
        }
    }

    private func labelsGoInTheWordsOfTheLine(key: String) throws {
        for (language, wordsIn) in [("fa", "en"), ("de", "en"), ("ru", "ru"), ("ar", "ar")] {
            let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            friend.uniqueIdentifier = Self.friendId
            friend.publicKey = key
            friend.name = ""
            let message = try self.message("Salam", author: "A", key: key, name: "", confirmed: true, inGroup: false)
            let source = MessageForwarder.forwardSource(of: message, ownName: "Yusuf", inSavedMessages: false, isGroup: false,
                                                        groupTitle: nil, withholdsAuthor: false, language: language,
                                                        friend: { $0 == ForwardVectorsTests.friendId ? friend : nil })
            let goes = MessageForwarder.forwardedText(message, source: source, toSaved: false, language: language)
            let label = KhandaqNames.fallbackLabel(publicKey: key, role: .contact, language: wordsIn)
            XCTAssertEqual(goes?.header, ForwardHeaders.headerLine(.label(group: nil), label: label, language: wordsIn), language)
        }
    }

    /// KHANDAQ (03.12.2026, the names gate): our name goes into forwardSource as the profile keeps it (`names: raw` in
    /// MessageForwarder), and a forward of ours, from Saved Messages or from a chat with a person, writes it cleaned
    /// (sanitize_incoming_name, docs/NAMES.md §5.1 and §7): without a control or a mark of direction, and nobody for a
    /// name that cleans to a word for us.
    func testOurOwnNameGoesIntoTheHeaderOfAForwardCleaned() throws {
        let cases: [(raw: String, written: String)] = [
            ("\u{202E}Yusuf\u{202C}", "Yusuf"),
            ("Yu\u{0007}suf\u{200F}", "Yusuf"),
            ("\u{2067}You\u{2069}", ""),
        ]
        for (raw, written) in cases {
            for inSaved in [true, false] {
                let message = try self.message("Salam", author: "me", key: "", name: raw, confirmed: true, inGroup: false)
                let source = MessageForwarder.forwardSource(of: message, ownName: raw, inSavedMessages: inSaved, isGroup: false,
                                                            groupTitle: nil, withholdsAuthor: false, friend: { _ in nil })
                let goes = try XCTUnwrap(MessageForwarder.forwardedText(message, source: source, toSaved: false))
                XCTAssertEqual(goes.header, ForwardHeaders.headerLine(.named(name: written, group: nil), label: ""),
                               "\(raw.unicodeScalars.map { String($0.value, radix: 16) }), in Saved Messages: \(inSaved)")
                XCTAssertEqual(goes.words, "Salam")
            }
        }
    }

    /// The side of a row of Saved Messages and the line over it, which the bubbles of the redesign take from
    /// ForwardHeaders.rowSide: a note of ours, a forward of somebody else, one of ours an older version wrote; and a row
    /// of a conversation keeps its side whatever its header says.
    func testTheSideOfARowOfSavedMessages() {
        let theirs = ForwardHeaders.rowSide(text: "\u{21AA} Forwarded from Amina\nSalam", inSavedMessages: true, outgoing: true)
        XCTAssertEqual(theirs, ForwardHeaders.RowSide(side: .other, line: .said(name: "Amina", group: nil), words: "Salam",
                                                      showsAuthor: false))
        let ofGroup = ForwardHeaders.rowSide(text: "\u{21AA} Amina \u{00B7} Lessons\nSalam", inSavedMessages: true, outgoing: false)
        XCTAssertEqual(ofGroup.side, .other)
        XCTAssertEqual(ofGroup.line, .said(name: "Amina", group: "Lessons"))
        let note = ForwardHeaders.rowSide(text: "Salam", inSavedMessages: true, outgoing: true)
        XCTAssertEqual(note, ForwardHeaders.RowSide(side: .own, line: nil, words: "Salam", showsAuthor: false))
        // Every row of Saved Messages is ours, whatever objcTox says of who sent it.
        let kept = ForwardHeaders.rowSide(text: "Salam", inSavedMessages: true, outgoing: false)
        XCTAssertEqual(kept, ForwardHeaders.RowSide(side: .own, line: nil, words: "Salam", showsAuthor: false))
        let older = ForwardHeaders.rowSide(text: "\u{21AA} You\nSalam", inSavedMessages: true, outgoing: true)
        XCTAssertEqual(older, ForwardHeaders.RowSide(side: .own, line: nil, words: "Salam", showsAuthor: false))

        let ours = ForwardHeaders.rowSide(text: "\u{21AA} Forwarded from Amina\nSalam", inSavedMessages: false, outgoing: true)
        XCTAssertEqual(ours, ForwardHeaders.RowSide(side: .own, line: .said(name: "Amina", group: nil), words: "Salam",
                                                    showsAuthor: true))
        let came = ForwardHeaders.rowSide(text: "\u{21AA} You\nSalam", inSavedMessages: false, outgoing: false)
        XCTAssertEqual(came, ForwardHeaders.RowSide(side: .other, line: .author, words: "Salam", showsAuthor: true))
    }

    /// The header lines this client writes: in its own words, the name on one line, the group after the dot, and nobody
    /// as "Forwarded", before the group of a member whose authorship nobody confirmed too, which every client reads as
    /// nobody with the group. A word for nobody kept by the build before ("Unknown · Lessons") is only read.
    func testTheHeaderLinesThisClientWrites() {
        let label = "Member #A1B2C3"
        XCTAssertEqual(ForwardHeaders.headerLine(.named(name: "Amina", group: nil), label: label), "\u{21AA} Forwarded from Amina")
        XCTAssertEqual(ForwardHeaders.headerLine(.named(name: "Amina", group: "Lessons"), label: label),
                       "\u{21AA} Forwarded from Amina \u{00B7} Lessons")
        XCTAssertEqual(ForwardHeaders.headerLine(.named(name: "", group: nil), label: label), "\u{21AA} Forwarded")
        XCTAssertEqual(ForwardHeaders.headerLine(.named(name: "", group: "Lessons"), label: label), "\u{21AA} Forwarded \u{00B7} Lessons")
        XCTAssertEqual(ForwardHeaders.headerLine(.label(group: nil), label: label), "\u{21AA} Forwarded from Member #A1B2C3")
        XCTAssertEqual(ForwardHeaders.headerLine(.named(name: "Ami\nna", group: "Less\r\nons"), label: label),
                       "\u{21AA} Forwarded from Ami na \u{00B7} Less  ons")
        XCTAssertEqual(ForwardHeaders.parse(ForwardHeaders.headerLine(.named(name: "", group: "Lessons"), label: label) + "\nSalam")?.names,
                       [ForwardHeaders.Named(name: "", group: "Lessons")])

        for language in ["ru", "ar", "zh"] {
            AppLanguage.set(language)
            let line = ForwardHeaders.headerLine(.named(name: "", group: "Lessons"), label: label)
            XCTAssertEqual(line, ForwardHeaders.mark + String(localized: "chat_forwarded_noname") + ForwardHeaders.dot + "Lessons", language)
            XCTAssertFalse(ReplyHeads.unknownWords.contains { line.contains($0) }, "\(language): \(line) says a word for nobody")
            XCTAssertEqual(ForwardHeaders.parse(line + "\nSalam")?.names, [ForwardHeaders.Named(name: "", group: "Lessons")], language)
            let alone = ForwardHeaders.headerLine(.named(name: "", group: nil), label: label)
            XCTAssertEqual(ForwardHeaders.parse(alone + "\nSalam")?.names, [ForwardHeaders.Named(name: "", group: nil)], language)
            let named = ForwardHeaders.headerLine(.named(name: "Amina", group: "Lessons"), label: label)
            XCTAssertEqual(ForwardHeaders.parse(named + "\nSalam")?.names, [ForwardHeaders.Named(name: "Amina", group: "Lessons")],
                           language)
        }
    }

    /// KHANDAQ (02.12.2026, inbox #113, "you" of tools/forwards): our word for us over a forward ("Forwarded from You")
    /// is shown over a message of ours that an older version wrote with its word for us, in a conversation, and not in
    /// Saved Messages; it is never written: no forward of a row with such a header, ours or somebody else's, to people or
    /// into Saved Messages, says a word for us, in any language of this device.
    func testOurWordForUsIsShownOverOursAndNeverWritten() throws {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.uniqueIdentifier = Self.friendId
        friend.publicKey = String(repeating: "A1", count: 32)
        friend.name = "Amina"
        let rows: [(from: String, author: String, confirmed: Bool)] = [
            ("person", "me", true), ("group", "me", true), ("saved", "me", true),
            ("person", "A", true), ("group", "A", true), ("group", "A", false),
        ]
        var wrong: [String] = []
        for language in ["en", "ru", "ar", "zh"] {
            AppLanguage.set(language)
            let you = String(localized: "chat_reply_self_name")
            for word in ReplyHeads.selfWords {
                let text = ForwardHeaders.mark + word + "\nSalam"
                let shown = ForwardHeaders.shown(text, inSavedMessages: false, outgoing: true, authorName: nil, authorLabel: "")
                if shown != Self.shownLine(name: you, group: nil) + "\nSalam" {
                    wrong.append("\(language): ours \(text.debugDescription) shows \(shown.debugDescription)")
                }
                let kept = ForwardHeaders.shown(text, inSavedMessages: true, outgoing: true, authorName: nil, authorLabel: "")
                if kept != "Salam" {
                    wrong.append("\(language): Saved Messages show \(kept.debugDescription) for \(text.debugDescription)")
                }
                for row in rows {
                    let message = try self.message(text, author: row.author, key: friend.publicKey, name: word,
                                                   confirmed: row.confirmed, inGroup: row.from == "group")
                    let source = MessageForwarder.forwardSource(of: message,
                                                                ownName: "Yusuf",
                                                                inSavedMessages: row.from == "saved",
                                                                isGroup: row.from == "group",
                                                                groupTitle: row.from == "group" ? "Lessons" : nil,
                                                                withholdsAuthor: !row.confirmed,
                                                                friend: { $0 == ForwardVectorsTests.friendId ? friend : nil })
                    for toSaved in [false, true] {
                        guard let goes = MessageForwarder.forwardedText(message, source: source, toSaved: toSaved),
                              let header = goes.header else {
                            continue
                        }
                        let named = ForwardHeaders.parse(header + "\n" + goes.words)?.names.first?.name ?? ""
                        if header.contains(you) || ReplyHeads.isSelfWord(named) {
                            wrong.append("\(language): a forward of \(row) with \(text.debugDescription)"
                                         + " \(toSaved ? "into Saved Messages" : "to people") wrote \(header.debugDescription)")
                        }
                    }
                }
            }
        }
        XCTAssertTrue(wrong.isEmpty, "\(wrong.count) differences:\n" + wrong.joined(separator: "\n"))
    }

    // MARK: - What goes to the core and what is kept

    /// KHANDAQ (02.12.2026, inbox #113): a forward to a person hands the core one text: the header with the name the
    /// author gave themselves, never the alias, and the words without the headers the row had; to a group the same.
    func testAForwardHandsTheCoreTheHeaderAndTheWords() throws {
        let bed = try ForwardingBed(test: self)
        let amina = try bed.friend(name: "Amina", alias: "Mother", key: String(repeating: "A1", count: 32))
        let bilal = try bed.friend(name: "Bilal", alias: "", key: String(repeating: "B2", count: 32))
        let row = try bed.text("\u{21AA} Forwarded from Omar\nSalam", in: try bed.chat(with: amina), from: amina)

        XCTAssertTrue(MessageForwarder.forward(row, to: try bed.chat(with: bilal), manager: bed.manager))
        XCTAssertEqual(bed.chats.sent, ["\u{21AA} Forwarded from Amina\nSalam"])

        let lessons = try bed.group(named: "Lessons")
        XCTAssertTrue(MessageForwarder.forward(row, to: lessons, manager: bed.manager))
        XCTAssertEqual(bed.groups.sent, ["\u{21AA} Forwarded from Amina\nSalam"])

        let blank = try bed.text("  \n", in: try bed.chat(with: amina), from: amina)
        XCTAssertFalse(MessageForwarder.forward(blank, to: try bed.chat(with: bilal), manager: bed.manager))
        XCTAssertEqual(bed.chats.sent.count, 1, "nothing to forward went")
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a forward to a group is a text of ours as any other: one
    /// hand-over of its messages of section 2, the header in the first and counted in none, each in the parts 7.2 cuts;
    /// the next is dated after the messages of the one before it.
    func testAForwardToAGroupGoesInOneHandOverOfItsMessages() throws {
        let bed = try ForwardingBed(test: self)
        let amina = try bed.friend(name: "Amina", alias: "", key: String(repeating: "A1", count: 32))
        let words = String(repeating: "word ", count: 999) + "word"
        let row = try bed.text(words, in: try bed.chat(with: amina), from: amina)
        let lessons = try bed.group(named: "Lessons")

        XCTAssertTrue(MessageForwarder.forward(row, to: lessons, manager: bed.manager))
        XCTAssertTrue(MessageForwarder.forward(row, to: lessons, manager: bed.manager))

        let header = "\u{21AA} Forwarded from Amina\n"
        let text = header + words
        let units = text as NSString
        let messages = AirTextLimit.groupMessages(of: text, headUnits: header.utf16.count,
                                                  room: AirGroupComposeLimit.bytes).map {
            $0.parts.map { units.substring(with: NSRange(location: $0.lowerBound, length: $0.count)) }
        }
        XCTAssertEqual(messages.count, 2)
        XCTAssertEqual(bed.groups.texts.map { $0.messages }, [messages, messages],
                       "the forward did not go to the group whole")
        let parts = messages.flatMap { $0 }
        XCTAssertEqual(bed.groups.sent, parts + parts)
        let dates = bed.groups.texts.map { $0.writtenMs }
        XCTAssertGreaterThanOrEqual(dates.last ?? 0, (dates.first ?? 0) + 32,
                                    "the second forward was dated among the messages of the first")
    }

    /// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 4): a forward into Saved Messages keeps its order: a file,
    /// copied off the main thread, before the text forwarded after it; nothing is written as it is handed over.
    func testAForwardIntoSavedMessagesKeepsItsOrderWithItsFiles() throws {
        let bed = try ForwardingBed(test: self)
        let saved = try bed.savedMessages()
        let amina = try bed.friend(name: "Amina", alias: "", key: String(repeating: "A1", count: 32))
        let person = try bed.chat(with: amina)
        let source = try temporaryDirectory().appendingPathComponent("lesson.pdf")
        try Data("lesson".utf8).write(to: source)

        XCTAssertTrue(MessageForwarder.forward(try bed.file("lesson.pdf", at: source.path, in: person, from: amina),
                                               to: saved, manager: bed.manager))
        XCTAssertTrue(MessageForwarder.forward(try bed.text("After it", in: person, from: amina), to: saved,
                                               manager: bed.manager))
        XCTAssertEqual(bed.objects.saved, [])
        let written = expectation(description: "Saved Messages wrote the forward")
        SavedMessagesQueue.shared.afterAll { written.fulfill() }
        wait(for: [written], timeout: 10)

        XCTAssertEqual(bed.objects.saved, ["file lesson.pdf", "\u{21AA} Forwarded from Amina\nAfter it"])
        let copy = try XCTUnwrap(bed.objects.savedPaths.first)
        XCTAssertNotEqual(copy, source.path)
        XCTAssertEqual(FileManager.default.contents(atPath: copy), Data("lesson".utf8))
        XCTAssertTrue(FileManager.default.fileExists(atPath: source.path))
        try? FileManager.default.removeItem(atPath: copy)
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1, the glue "again" of tools/forwards): a forward of a file
    /// writes the header a text of its row writes, from the line it came with: ours under our name, and into Saved
    /// Messages with no line; theirs under the name they gave themselves; a forward that came under the one it came
    /// from, whatever its line says; a forward of ours goes on with its line; a member's file names its group into
    /// Saved Messages only; a file kept in Saved Messages goes to people under whom its line names, without the group,
    /// and one of ours kept there under our name, into Saved Messages again with no line.
    func testAForwardedFileGoesWithTheLineATextOfItsRowWrites() throws {
        let bed = try ForwardingBed(test: self)
        let amina = try bed.friend(name: "Amina", alias: "Ami", key: String(repeating: "A1", count: 32))
        let person = try bed.chat(with: amina)
        let lessons = try bed.group(named: "Lessons")
        let saved = try bed.savedMessages()
        let source = try temporaryDirectory().appendingPathComponent("notes.pdf")
        try Data("notes".utf8).write(to: source)
        let theirs = try bed.file("notes.pdf", at: source.path, in: person, from: amina)
        let ours = try bed.file("notes.pdf", at: source.path, in: person, from: amina)
        let member = try bed.file("notes.pdf", at: source.path, in: lessons, from: amina)
        let kept = try bed.file("notes.pdf", at: source.path, in: saved, from: amina)
        let bilal = String(repeating: "B2", count: 32)
        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        ours.senderUniqueIdentifier = nil
        member.senderUniqueIdentifier = nil
        member.groupSenderPeerId = 7
        member.groupPrivatePeerPubkey = bilal
        member.messageFile?.groupPeerName = "Bilal"
        member.messageFile?.groupSenderPubkey = bilal
        try realm.commitWriteTransaction()
        func line(_ file: OCTMessageAbstract, _ came: String?, _ words: String?, toSaved: Bool) -> String {
            guard let text = MessageForwarder.forwardedLine(of: file, lineText: came, words: words, toSaved: toSaved,
                                                            manager: bed.manager, language: "en") else {
                return "no line"
            }
            return Self.describeLine(text)
        }
        func said(_ name: String, in group: String? = nil, words: String = "") -> String {
            return "header \(name.debugDescription) in \(String(describing: group)), words \(words.debugDescription)"
        }
        XCTAssertEqual(line(ours, nil, "The sea", toSaved: false), said("Yusuf", words: "The sea"))
        XCTAssertEqual(line(ours, nil, "The sea", toSaved: true), "no line", "ours into Saved Messages: a line")
        XCTAssertEqual(line(theirs, nil, nil, toSaved: false), said("Amina"), "not the name they gave themselves")
        XCTAssertEqual(line(theirs, nil, nil, toSaved: true), said("Amina"))
        XCTAssertEqual(line(theirs, "\u{21AA} Forwarded from Omar\nThe sea", "The sea", toSaved: false),
                       said("Amina", words: "The sea"), "a forward that came names whom its line names")
        XCTAssertEqual(line(ours, "\u{21AA} Forwarded from Omar", nil, toSaved: false), said("Omar"),
                       "a forward of ours does not go on with its line")
        XCTAssertEqual(line(ours, "\u{21AA} Forwarded from Omar", nil, toSaved: true), said("Omar"))
        let memberToSaved = MessageForwarder.forwardedLine(of: member, lineText: nil, words: nil, toSaved: true,
                                                           manager: bed.manager, language: "en")
        XCTAssertEqual(memberToSaved.map { Self.describeLine($0) }, said("Bilal", in: "Lessons"),
                       "a member's file goes into Saved Messages without its group")
        XCTAssertEqual(line(member, nil, nil, toSaved: false), said("Bilal"),
                       "a member's file names its group to people")
        XCTAssertEqual(line(kept, memberToSaved, "Our trip", toSaved: false), said("Bilal", words: "Our trip"),
                       "a file of Saved Messages names the group to people")
        XCTAssertEqual(line(kept, memberToSaved, "Our trip", toSaved: true),
                       said("Bilal", in: "Lessons", words: "Our trip"))
        XCTAssertEqual(line(kept, nil, nil, toSaved: false), said("Yusuf"), "a file of ours kept there")
        XCTAssertEqual(line(kept, nil, nil, toSaved: true), "no line",
                       "a file of ours into Saved Messages again: a line")
    }

    /// KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 6): a circle forwarded into Saved Messages is a new circle there,
    /// a new tag of its length and side, as a forward to anyone; it used to be kept as a video, with no id.
    func testACircleForwardedIntoSavedMessagesIsANewCircleThere() throws {
        let bed = try ForwardingBed(test: self)
        let saved = try bed.savedMessages()
        let amina = try bed.friend(name: "Amina", alias: "", key: String(repeating: "A1", count: 32))
        let person = try bed.chat(with: amina)
        let source = try temporaryDirectory().appendingPathComponent("circle_1a2b3c4d.mp4")
        try Data("a circle".utf8).write(to: source)
        let circle = try bed.file("circle_1a2b3c4d.mp4", at: source.path, in: person, from: amina)
        let tag = try XCTUnwrap(VideoMessage.newTagHex(durationMs: 4_200))
        bed.realmManager.realm.beginWriteTransaction()
        circle.messageFile?.fileIdHex = tag
        try bed.realmManager.realm.commitWriteTransaction()
        XCTAssertEqual(VideoMessage.circleMs(of: circle, isGroup: false), 4_200, "a circle of theirs")

        XCTAssertTrue(MessageForwarder.forward(circle, to: saved, manager: bed.manager))
        let written = expectation(description: "Saved Messages wrote the forward")
        SavedMessagesQueue.shared.afterAll { written.fulfill() }
        wait(for: [written], timeout: 10)

        XCTAssertEqual(bed.objects.saved, ["file circle_1a2b3c4d.mp4"])
        let kept = try XCTUnwrap(bed.objects.savedIds.first ?? nil, "kept under a tag")
        let read = try XCTUnwrap(VideoMessage.readTag(hex: kept), "a circle's tag")
        XCTAssertEqual(read.durationMs, 4_200)
        XCTAssertEqual(read.side, 480)
        XCTAssertNotEqual(kept.uppercased(), tag.uppercased(), "a new circle, a new tag")
        try? FileManager.default.removeItem(atPath: try XCTUnwrap(bed.objects.savedPaths.first))
    }

    /// KHANDAQ (02.12.2026, inbox #113): what Saved Messages keep: a row of somebody else with whose it is, a member's
    /// with the group, one whose author nobody confirmed with nobody, and one of ours as ours, without a header. The
    /// words alone were kept, and every row of Saved Messages was ours.
    func testSavedMessagesKeepWhoseARowIs() throws {
        let bed = try ForwardingBed(test: self)
        let saved = try bed.savedMessages()
        let amina = try bed.friend(name: "Amina", alias: "Mother", key: String(repeating: "A1", count: 32))
        let person = try bed.chat(with: amina)
        let lessons = try bed.group(named: "Lessons")
        let memberKey = String(repeating: "C3", count: 32)

        XCTAssertTrue(MessageForwarder.forward(try bed.text("Salam", in: person, from: amina), to: saved, manager: bed.manager))
        XCTAssertTrue(MessageForwarder.forward(try bed.text("Salam", in: person, from: nil), to: saved, manager: bed.manager))
        XCTAssertTrue(MessageForwarder.forward(try bed.member("Salam", key: memberKey, name: "Amina", in: lessons, relayed: false),
                                               to: saved, manager: bed.manager))
        XCTAssertTrue(MessageForwarder.forward(try bed.member("Salam", key: memberKey, name: "Amina", in: lessons, relayed: true),
                                               to: saved, manager: bed.manager))
        // KHANDAQ (task 14, part 2): Saved Messages writes them in their turn, after the files before them.
        let written = expectation(description: "Saved Messages wrote them")
        SavedMessagesQueue.shared.afterAll { written.fulfill() }
        wait(for: [written], timeout: 10)
        XCTAssertEqual(bed.objects.saved, [
            "\u{21AA} Forwarded from Amina\nSalam",
            "Salam",
            "\u{21AA} Forwarded from Amina \u{00B7} Lessons\nSalam",
            "\u{21AA} Forwarded \u{00B7} Lessons\nSalam",
        ])
        XCTAssertTrue(bed.chats.sent.isEmpty && bed.groups.sent.isEmpty, "Saved Messages went to the core")

        // A kept row of somebody else goes on with whose it is; one of ours with our name.
        let keptRow = try bed.text("\u{21AA} Forwarded from Amina \u{00B7} Lessons\nSalam", in: saved, from: nil)
        XCTAssertTrue(MessageForwarder.forward(keptRow, to: person, manager: bed.manager))
        let note = try bed.text("Salam", in: saved, from: nil)
        XCTAssertTrue(MessageForwarder.forward(note, to: person, manager: bed.manager))
        XCTAssertEqual(bed.chats.sent, ["\u{21AA} Forwarded from Amina\nSalam", "\u{21AA} Forwarded from Yusuf\nSalam"])
    }

    /// KHANDAQ (17.12.2026, "nobody" of tools/forwards): a service line of a group, which Select picked until
    /// 20.12.2026, names no member and is not ours: should one go, it goes as of nobody, "Forwarded" to people and with
    /// the group into Saved Messages, never under our name.
    func testAServiceLineOfAGroupGoesAsOfNobody() throws {
        let words = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        words.text = "Amina joined the group"
        let line = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        line.dateInterval = 1_795_870_000
        line.groupSystemMessage = true
        line.messageText = words
        XCTAssertFalse(line.isOutgoing(), "a service line is ours")
        let source = MessageForwarder.forwardSource(of: line, ownName: "Yusuf", inSavedMessages: false, isGroup: true,
                                                    groupTitle: "Lessons", withholdsAuthor: false, friend: { _ in nil })
        for (toSaved, header) in [(false, "\u{21AA} Forwarded"), (true, "\u{21AA} Forwarded \u{00B7} Lessons")] {
            let goes = try XCTUnwrap(MessageForwarder.forwardedText(line, source: source, toSaved: toSaved, language: "en"))
            XCTAssertEqual(goes.header, header, "into Saved Messages: \(toSaved)")
            XCTAssertEqual(goes.words, "Amina joined the group")
        }
    }

    // MARK: - Helpers

    /// A row of `text`: ours, the person's, or a member's of a group (relayed when nobody confirmed its author).
    private func message(_ text: String, author: String, key: String, name: String, confirmed: Bool, inGroup: Bool) throws -> OCTMessageAbstract {
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = text
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = 1_795_870_000
        message.messageText = messageText
        if author != "me" {
            if inGroup {
                messageText.groupPeerName = name
                if confirmed {
                    message.groupSenderPeerId = 7
                    message.groupPrivatePeerPubkey = key
                }
                else {
                    message.groupHistorySync = true
                    messageText.groupSenderPubkey = key
                }
            }
            else {
                message.senderUniqueIdentifier = Self.friendId
            }
        }
        XCTAssertEqual(message.isOutgoing(), author == "me")
        return message
    }

    /// KHANDAQ (GRP-29): a row of a case of "relayed" as objcTox keeps a row of a group its history brought: the key of
    /// its author on its text or its file, the member that relayed it ("via"; none for null, as a row stored before it
    /// was kept), a file by its tag.
    private func relayedRow(_ row: [String: Any]) throws -> OCTMessageAbstract {
        let key = Self.relayedKeys[row["author"] as? String ?? ""] ?? ""
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = 1_795_870_000 + TimeInterval((row["ms"] as? NSNumber)?.int64Value ?? 0) / 1000
        message.groupHistorySync = true
        message.groupRelayerPubkey = (row["via"] as? String).flatMap { Self.relayedKeys[$0] }
        if row["kind"] as? String == "text" {
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = row["text"] as? String
            text.groupSenderPubkey = key
            message.messageText = text
        }
        else {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = row["kind"] as? String == "voice" ? "voice.m4a" : "photo.jpg"
            file.groupMsgIdHashHex = row["id"] as? String
            file.groupSenderPubkey = key
            message.messageFile = file
        }
        return message
    }

    /// The line over the words of a forward as this device shows it.
    private static func shownLine(name: String, group: String?) -> String {
        let said = name.isEmpty
            ? String(localized: "chat_forwarded_noname")
            : String(localized: "chat_forwarded_from_format", NameDisplay.isolate(name) as NSString)
        return ForwardHeaders.mark + said + (group.map { ForwardHeaders.dot + NameDisplay.isolate($0) } ?? "")
    }

    // MARK: - The line of a forwarded file (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171)

    /// Every tag of the contract reads as it says, and a tag this client makes reads back as one.
    func testEveryCaseOfTheTags() throws {
        let tags = try XCTUnwrap(try Self.vectors()["tags"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(tags.count, 11)
        var wrong: [String] = []
        for one in tags {
            let reads = one["reads"] as? [String: Any] ?? [:]
            let tag = ForwardLine.readTag(hex: one["hex"] as? String)
            let index = (reads["index"] as? NSNumber).map { String($0.intValue) } ?? "nil"
            let want = "\(reads["kind"] as? String ?? "?") \(reads["forwardId"] as? String ?? "nil") \(index) "
                + "\(reads["forwarded"] as? Bool ?? false)"
            let got = "\(tag.kind.rawValue) \(tag.forwardId ?? "nil") \(tag.index.map { String($0) } ?? "nil") \(tag.forwarded)"
            if got != want {
                wrong.append("\(one["what"] as? String ?? ""): \(got), not \(want)")
            }
        }
        XCTAssertTrue(wrong.isEmpty, wrong.joined(separator: "\n"))
        let id = try XCTUnwrap(ForwardLine.newForwardId())
        let file = ForwardLine.readTag(hex: ForwardLine.tagHex(forwardId: id, index: ForwardLine.fileIndex))
        let line = ForwardLine.readTag(hex: ForwardLine.tagHex(forwardId: id, index: ForwardLine.lineIndex))
        XCTAssertEqual(file.kind, .forward)
        XCTAssertEqual(file.index, ForwardLine.fileIndex)
        XCTAssertEqual(line.index, ForwardLine.lineIndex)
        XCTAssertEqual(file.forwardId, line.forwardId)
        XCTAssertNil(ForwardLine.tagHex(forwardId: [UInt8](repeating: 0, count: 8), index: ForwardLine.fileIndex))
    }

    /// Every line a forward of a file writes: the header a forward of a text of its row writes, from the line it has,
    /// and the caption of a picture or an album, read back with this client's own reader.
    func testEveryCaseOfTheLines() throws {
        let vectors = try Self.vectors()
        let keys = try XCTUnwrap(vectors["keys"] as? [String: String])
        let lines = try XCTUnwrap(vectors["lines"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(lines.count, 12)
        var wrong: [String] = []
        for one in lines {
            let from = one["from"] as? String ?? "?"
            let author = one["author"] as? String ?? "?"
            let key = keys[author] ?? ""
            let kind = one["kind"] as? String ?? ""
            let picture = ["photo", "video", "album"].contains(kind)
            let goes = ForwardHeaders.lineGoes(line: one["line"] as? String,
                                               words: picture ? one["caption"] as? String ?? "" : "",
                                               ours: author == "me",
                                               authorName: one["name"] as? String,
                                               confirmed: one["confirmed"] as? Bool ?? true,
                                               group: from == "group" ? one["group"] as? String : nil,
                                               toSaved: one["to"] as? String == "saved")
            let label = KhandaqNames.fallbackLabel(publicKey: key, role: from == "group" ? .member : .contact,
                                                   language: NameDisplay.language)
            let got: String
            if let goes = goes, let text = ForwardHeaders.lineText(goes, label: label, language: "en") {
                got = Self.describeLine(text)
            }
            else {
                got = goes.map { "no header, words \($0.words.debugDescription)" } ?? "nothing"
            }
            let expected = one["goes"] as? [String: Any]
            let want = expected?["header"] is NSNull && (expected?["words"] as? String ?? "").isEmpty
                ? "nothing" : Self.describe(expected, key: key)
            if got != want {
                wrong.append("\(one["what"] as? String ?? ""): \(got), not \(want)")
            }
        }
        XCTAssertTrue(wrong.isEmpty, "\(wrong.count) of \(lines.count) lines differ:\n" + wrong.joined(separator: "\n"))
    }

    /// Which text is the line of which file, on both sides, and what the file shows: its side, the line over it and the
    /// caption under a picture or an album.
    func testEveryCaseOfTheFiles() throws {
        let files = try XCTUnwrap(try Self.vectors()["files"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(files.count, 13)
        var wrong: [String] = []
        for one in files {
            let what = one["what"] as? String ?? ""
            let isGroup = one["where"] as? String == "group"
            let (rows, numbers, kinds) = Self.fileRows(one)
            let lineOf = one["lineOf"] as? [String: Any] ?? [:]
            let shows = one["shows"] as? [String: Any] ?? [:]
            for (key, value) in lineOf {
                guard let number = Int(key), let at = numbers.firstIndex(of: number) else {
                    wrong.append("\(what): no row \(key)")
                    continue
                }
                let found = ForwardLine.lineOf(rows, at: at, isGroup: isGroup)
                let expected = (value as? NSNumber).flatMap { numbers.firstIndex(of: $0.intValue) }
                if found != expected {
                    wrong.append("\(what): \(String(describing: found)), not \(String(describing: expected))")
                    continue
                }
                let show = shows[key] as? [String: Any] ?? [:]
                let ours = rows[at]?.author == "me"
                if show["side"] as? String != (ours ? "end" : "start") {
                    wrong.append("\(what): the side")
                }
                guard let said = show["line"] as? [String: Any] else {
                    if found != nil {
                        wrong.append("\(what): a line where none is")
                    }
                    continue
                }
                guard let line = found.flatMap({ rows[$0]?.text }) else {
                    wrong.append("\(what): no line")
                    continue
                }
                let side = ForwardHeaders.lineSide(text: line, inSavedMessages: false, outgoing: ours)
                if side.line != .said(name: said["name"] as? String ?? "", group: nil) {
                    wrong.append("\(what): the line \(String(describing: side.line))")
                }
                let picture = ["photo", "video", "album"].contains(kinds[at])
                let caption = picture && !side.words.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? side.words : nil
                if caption != show["caption"] as? String {
                    wrong.append("\(what): the caption \(String(describing: caption))")
                }
            }
        }
        XCTAssertTrue(wrong.isEmpty, wrong.joined(separator: "\n"))
    }

    /// KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 6): every case of the forwarded files of a
    /// group and their lines that came by its history ("relayed"), on the rows as objcTox keeps them, read as the chat
    /// reads them (ForwardLineLog.row): a file and its line that name nobody are one only when they claim one author
    /// through one member, or were both kept without that member, as before; a row that names its author and one that
    /// names nobody never are, and two that name their author are one whoever relayed them.
    func testEveryCaseOfTheRelayedFiles() throws {
        let relayed = try XCTUnwrap(try Self.vectors()["relayed"] as? [[String: Any]])
        XCTAssertGreaterThan(relayed.count, 0)
        var wrong: [String] = []
        for one in relayed {
            let what = one["what"] as? String ?? ""
            var rows: [ForwardLine.Row?] = []
            var numbers: [Int] = []
            for row in one["rows"] as? [[String: Any]] ?? [] {
                let nobody = row["confirmed"] as? Bool == false
                rows.append(ForwardLineLog.row(of: try relayedRow(row), isGroup: true, withheld: { _ in nobody }))
                numbers.append((row["row"] as? NSNumber)?.intValue ?? -1)
            }
            for (key, value) in one["lineOf"] as? [String: Any] ?? [:] {
                guard let number = Int(key), let at = numbers.firstIndex(of: number) else {
                    wrong.append("\(what): no row \(key)")
                    continue
                }
                let found = ForwardLine.lineOf(rows, at: at, isGroup: true)
                let expected = (value as? NSNumber).flatMap { numbers.firstIndex(of: $0.intValue) }
                if found != expected {
                    wrong.append("\(what): \(String(describing: found)), not \(String(describing: expected))")
                }
            }
            if let row = Self.differs(rows, isGroup: true) {
                wrong.append("\(what): the search of the chat, row \(row)")
            }
        }
        XCTAssertTrue(wrong.isEmpty, wrong.joined(separator: "\n"))
    }

    /// The search of a whole chat at once (ForwardLine.linesOf, what the chat runs) finds for each file what the rule
    /// says of it: in every case of the files, and in chats made at random.
    func testTheSearchOfAChatFindsWhatTheRuleSaysOfEachFile() throws {
        let files = try XCTUnwrap(try Self.vectors()["files"] as? [[String: Any]])
        var wrong: [String] = []
        for one in files {
            let isGroup = one["where"] as? String == "group"
            let rows = Self.fileRows(one).rows
            if let row = Self.differs(rows, isGroup: isGroup) {
                wrong.append("\(one["what"] as? String ?? ""): row \(row)")
            }
        }
        var random = SystemRandomNumberGenerator()
        let authors = ["me", "A", "B"]
        let texts = [ForwardHeaders.mark + "Forwarded from Amina\nThe sea", ForwardHeaders.mark + "Amina", "Salam",
                     ForwardHeaders.mark + "\nx"]
        let forwards: [[UInt8]] = [[1, 2, 3, 4, 5, 6, 7, 8], [8, 7, 6, 5, 4, 3, 2, 1], [9, 9, 9, 9, 9, 9, 9, 9]]
        let ordinary = String(repeating: "0A", count: 32)
        for round in 0..<2_000 {
            var rows: [ForwardLine.Row?] = []
            var ms: Int64 = 0
            for _ in 0...Int.random(in: 0..<24, using: &random) {
                ms += Int64.random(in: 0..<3_000, using: &random)
                let isFile = Bool.random(using: &random)
                let kind = Int.random(in: 0..<4, using: &random)
                let id = kind == 0 ? nil : kind == 1 ? ordinary
                    : ForwardLine.tagHex(forwardId: forwards[Int.random(in: 0..<3, using: &random)],
                                         index: isFile ? ForwardLine.fileIndex : ForwardLine.lineIndex)
                rows.append(Int.random(in: 0..<20, using: &random) == 0 ? nil
                    : ForwardLine.Row(isFile: isFile, author: authors[Int.random(in: 0..<3, using: &random)], ms: ms, id: id,
                                      text: isFile ? nil : texts[Int.random(in: 0..<4, using: &random)],
                                      aside: Int.random(in: 0..<6, using: &random) == 0))
            }
            for isGroup in [false, true] {
                if let row = Self.differs(rows, isGroup: isGroup) {
                    wrong.append("round \(round), \(isGroup ? "a group" : "a person"): row \(row)")
                }
            }
        }
        XCTAssertTrue(wrong.isEmpty, wrong.prefix(20).joined(separator: "\n"))
    }

    /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, Notifications): every case of the alerts through
    /// ForwardLineAlertGate as the app passes the rows to it: a person's file and text by their ids; a group's file at
    /// its offer, which always alerts, and its text, a private message and a place aside.
    func testEveryCaseOfTheAlerts() throws {
        let cases = try XCTUnwrap(try Self.vectors()["alerts"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 15)
        var wrong: [String] = []
        for one in cases {
            let what = one["what"] as? String ?? ""
            let isGroup = one["where"] as? String == "group"
            let alerts = one["alerts"] as? [String: Bool] ?? [:]
            let gate = ForwardLineAlertGate()
            let (rows, numbers, _) = Self.fileRows(one)
            for (at, row) in rows.enumerated() {
                guard let row = row else {
                    continue
                }
                let key = String(numbers[at])
                let alerted: Bool
                if !isGroup {
                    alerted = row.isFile ? gate.personFile(chat: "C", author: row.author, id: row.id, nowMs: row.ms)
                        : gate.personText(chat: "C", author: row.author, id: row.id, nowMs: row.ms)
                }
                else if row.isFile {
                    gate.groupFile(chat: "G", author: row.author, id: row.id, nowMs: row.ms)
                    alerted = true
                }
                else {
                    alerted = gate.groupText(chat: "G", author: row.author, aside: row.aside, text: row.text,
                                             nowMs: row.ms)
                }
                if alerts[key] != alerted {
                    wrong.append("\(what): row \(key) alerts \(alerted)")
                }
            }
        }
        XCTAssertTrue(wrong.isEmpty, wrong.joined(separator: "\n"))
    }

    /// KHANDAQ (15.12.2026): the same row again alerts as it did the first time, the file first or its line; a pair is
    /// forgotten 30 minutes after the last of the two came; an album's line is its caption, which this gate never
    /// takes.
    func testTheSameRowAgainAlertsAsBeforeAndAPairIsForgotten() throws {
        let forward: [UInt8] = [1, 2, 3, 4, 5, 6, 7, 8]
        let file = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex))
        let line = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.lineIndex))
        let gate = ForwardLineAlertGate()
        XCTAssertTrue(gate.personFile(chat: "C", author: "A", id: file, nowMs: 0))
        XCTAssertTrue(gate.personFile(chat: "C", author: "A", id: file, nowMs: 10))
        XCTAssertFalse(gate.personText(chat: "C", author: "A", id: line, nowMs: 20))
        XCTAssertFalse(gate.personText(chat: "C", author: "A", id: line.lowercased(), nowMs: 30))
        XCTAssertTrue(gate.personFile(chat: "C", author: "A", id: file, nowMs: 40))
        XCTAssertTrue(gate.personText(chat: "D", author: "D", id: line, nowMs: 50), "another chat is another pair")
        XCTAssertFalse(gate.personFile(chat: "D", author: "D", id: file, nowMs: 60))
        XCTAssertTrue(gate.personText(chat: "C", author: "A", id: line, nowMs: 40 + ForwardLineAlertGate.forgetMs + 1))
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        XCTAssertFalse(ForwardLineAlertGate.alertsWithItsLine(ForwardLine.forwardedAlbum(plan.itemIds[0])))
        XCTAssertTrue(ForwardLineAlertGate.alertsWithItsLine(file))
        XCTAssertFalse(ForwardLineAlertGate.alertsWithItsLine(line))
    }

    /// KHANDAQ (15.12.2026): the app's own path, what a change of the messages passes (NotificationCoordinator
    /// .passAlbumGate): a person's forwarded photo alerts and its line, which comes in the same change, comes back
    /// silent; a text of no forward alerts.
    func testTheAppKeepsTheLineOfAForwardedFileSilent() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("line-alerts-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        defer {
            try? FileManager.default.removeItem(at: folder)
        }
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(
            databaseFileURL: folder.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        let notifications = NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects)
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "3C7C", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let forward = try XCTUnwrap(ForwardLine.newForwardId())
        let now = Date().timeIntervalSince1970
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        let photo = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "sea.jpg"
        file.fileType = .waitingConfirmation
        file.fileIdHex = ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex)
        photo.messageFile = file
        let line = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = ForwardHeaders.mark + "Forwarded from Bilal\nThe sea"
        text.msgv3HashHex = ForwardLine.tagHex(forwardId: forward, index: ForwardLine.lineIndex)
        line.messageText = text
        let plain = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        let words = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        words.text = "Salam"
        plain.messageText = words
        for (index, message) in [photo, line, plain].enumerated() {
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.senderUniqueIdentifier = friend.uniqueIdentifier
            message.dateInterval = now + TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            realm.add(message)
        }
        try realm.commitWriteTransaction()
        // Newest first, as a change hands them over (NotificationCoordinator.newestFirst): the plain text, the line,
        // the photo.
        let inserted = [photo, line, plain]
        let newestFirst = NotificationCoordinator.newestFirst(inserted.map { $0.dateInterval }).map { inserted[$0] }
        XCTAssertEqual(newestFirst[1].uniqueIdentifier, line.uniqueIdentifier)
        XCTAssertEqual(notifications.passAlbumGate(newestFirst), [1],
                       "the line alerts, the photo does not, or the plain text is kept silent")
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): in a group the line of a member's forwarded file is
    /// their first text after it, a private message and a place passed over, as the reference of tools/forwards passes
    /// them; an action of theirs is a text as any other, no line, after which the file has none; a service line is no
    /// member's text. The row of each as the app reads it, the search and the alerts. An action was passed over too.
    func testInAGroupOnlyAPrivateMessageAndAPlaceArePassedOverToTheLine() throws {
        let key = String(repeating: "3C7C", count: 16)
        let fileTag = try XCTUnwrap(ForwardLine.tagHex(forwardId: try XCTUnwrap(ForwardLine.newForwardId()),
                                                       index: ForwardLine.fileIndex))
        let start = Date().timeIntervalSince1970
        var made = 0
        func row(_ words: String?, isPrivate: Bool = false, isAction: Bool = false,
                 isService: Bool = false) throws -> OCTMessageAbstract {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            if let words = words {
                let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
                text.text = words
                text.type = isAction ? .action : .normal
                message.messageText = text
            }
            else {
                let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
                file.fileName = "sea.jpg"
                file.fileType = .ready
                file.groupMsgIdHashHex = fileTag
                file.groupSenderPubkey = key
                message.messageFile = file
            }
            message.chatUniqueIdentifier = "G"
            if isService {
                message.groupSystemMessage = true
            }
            else {
                message.groupSenderPeerId = 7
                message.groupPrivatePeerPubkey = key
                message.groupPrivateMessage = isPrivate
            }
            message.dateInterval = start + TimeInterval(made) * 0.5
            made += 1
            return message
        }
        let line = ForwardHeaders.mark + "Forwarded from Bilal\nThe sea"
        let passed = try [row(nil), row("Salam", isPrivate: true), row("khandaq-location:41.00000,29.00000"),
                          row("Bilal joined", isService: true), row(line)]
        made = 0
        let stopped = try [row(nil), row("waves", isAction: true), row(line)]
        let read = { (messages: [OCTMessageAbstract]) -> [ForwardLine.Row?] in
            messages.map { ForwardLineLog.row(of: $0, isGroup: true, withheld: { _ in false }) }
        }
        XCTAssertEqual(read(passed).map { $0?.aside }, [false, true, true, true, false])
        XCTAssertEqual(read(stopped).map { $0?.aside }, [false, false, false], "an action is passed over")
        XCTAssertEqual(ForwardLine.lineOf(read(passed), at: 0, isGroup: true), 4)
        XCTAssertEqual(ForwardLine.linesOf(read(passed), isGroup: true), [4, nil, nil, nil, nil])
        XCTAssertNil(ForwardLine.lineOf(read(stopped), at: 0, isGroup: true),
                     "the text after an action is taken for the line")
        XCTAssertEqual(ForwardLine.linesOf(read(stopped), isGroup: true), [nil, nil, nil])
        for (messages, alerts) in [(passed, [true, true, true, true, false]), (stopped, [true, true, true])] {
            let gate = ForwardLineAlertGate()
            let alerted = messages.map { message in
                gate.alerts(for: message, isGroup: true, nowMs: Int64((message.dateInterval * 1000).rounded()))
            }
            XCTAssertEqual(alerted, alerts)
        }
    }

    /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, Unread): every case of "unread", the unread rows of each
    /// chat in their order as the count reads them: a file and its line count once.
    func testEveryCaseOfTheUnread() throws {
        let cases = try XCTUnwrap(try Self.vectors()["unread"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 11)
        var wrong: [String] = []
        for one in cases {
            let isGroup = one["where"] as? String == "group"
            var unread = one
            unread["rows"] = (one["rows"] as? [[String: Any]] ?? []).filter { $0["read"] as? Bool != true }
            let rows = Self.fileRows(unread).rows
            let counted = rows.count - ForwardLine.linesCountedWithTheirFiles(rows, isGroup: isGroup)
            if counted != (one["counts"] as? NSNumber)?.intValue {
                wrong.append("\(one["what"] as? String ?? ""): \(counted)")
            }
        }
        XCTAssertTrue(wrong.isEmpty, wrong.joined(separator: "\n"))
    }

    /// KHANDAQ (15.12.2026): the count of the list of chats (ChatListContent.unreadCount) counts a person's forwarded
    /// photo with its line once, and the line alone once its photo was read; reading the chat to its end, as opening it
    /// does, reads both.
    func testTheListCountsAFileWithItsLineOnceAndReadingReadsBoth() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("line-unread-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        defer {
            try? FileManager.default.removeItem(at: folder)
        }
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(
            databaseFileURL: folder.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        let groups = OCTSubmanagerGroupsMock()
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "3C7C", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let forward = try XCTUnwrap(ForwardLine.newForwardId())
        let start = Date().timeIntervalSince1970 - 100
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        let photo = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "sea.jpg"
        file.fileType = .ready
        file.fileIdHex = ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex)
        photo.messageFile = file
        let line = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = ForwardHeaders.mark + "Forwarded from Bilal\nThe sea"
        text.msgv3HashHex = ForwardLine.tagHex(forwardId: forward, index: ForwardLine.lineIndex)
        line.messageText = text
        let plain = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        let words = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        words.text = "Salam"
        plain.messageText = words
        for (index, message) in [photo, line, plain].enumerated() {
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.senderUniqueIdentifier = friend.uniqueIdentifier
            message.dateInterval = start + TimeInterval(index * 10)
            message.sortTimestamp = message.dateInterval
            realm.add(message)
        }
        chat.lastReadDateInterval = start - 10
        try realm.commitWriteTransaction()
        XCTAssertEqual(ChatListContent.unreadCount(for: chat, submanagerGroups: groups, submanagerObjects: objects), 2,
                       "the photo with its line and the text")
        realm.beginWriteTransaction()
        chat.lastReadDateInterval = start + 5
        try realm.commitWriteTransaction()
        XCTAssertEqual(ChatListContent.unreadCount(for: chat, submanagerGroups: groups, submanagerObjects: objects), 2,
                       "the line, which came after its photo was read, and the text")
        realm.beginWriteTransaction()
        chat.lastReadDateInterval = start + 30
        try realm.commitWriteTransaction()
        XCTAssertEqual(ChatListContent.unreadCount(for: chat, submanagerGroups: groups, submanagerObjects: objects), 0)

        // KHANDAQ (16.12.2026): and the count over the down button of the chat, of what came below, the same.
        let newestFirst = objects.messages().sortedResultsUsingProperty("dateInterval", ascending: false)
        let log = ForwardLineLog.build(messages: newestFirst, isGroup: false, withheld: { _ in false })
        let ids = [photo, line, plain].compactMap { $0.uniqueIdentifier }
        XCTAssertEqual(ids.count, 3)
        XCTAssertEqual(log.countedWithTheirFiles(Set(ids)), 2, "the photo with its line and the text")
        XCTAssertEqual(log.countedWithTheirFiles(Set(ids.suffix(2))), 2, "the line, its photo seen, and the text")
        XCTAssertEqual(log.countedWithTheirFiles(Set(ids.prefix(2))), 1, "the photo with its line")
        XCTAssertEqual(ForwardLineLog.empty.countedWithTheirFiles(Set(ids)), 3)
    }

    /// The rows of a case of the files, their numbers and their kinds.
    private static func fileRows(_ one: [String: Any]) -> (rows: [ForwardLine.Row?], numbers: [Int], kinds: [String]) {
        var rows: [ForwardLine.Row?] = []
        var numbers: [Int] = []
        var kinds: [String] = []
        for row in one["rows"] as? [[String: Any]] ?? [] {
            let kind = row["kind"] as? String ?? ""
            rows.append(ForwardLine.Row(isFile: kind != "text",
                                        author: row["author"] as? String ?? "",
                                        ms: (row["ms"] as? NSNumber)?.int64Value ?? 0,
                                        id: row["id"] as? String,
                                        text: row["text"] as? String,
                                        aside: row["private"] as? Bool == true || row["place"] as? Bool == true))
            numbers.append((row["row"] as? NSNumber)?.intValue ?? -1)
            kinds.append(kind)
        }
        return (rows, numbers, kinds)
    }

    /// The first row whose line the one-pass search and the rule tell apart; nil when they agree on every row.
    private static func differs(_ rows: [ForwardLine.Row?], isGroup: Bool) -> Int? {
        let all = ForwardLine.linesOf(rows, isGroup: isGroup)
        return rows.indices.first { all[$0] != ForwardLine.lineOf(rows, at: $0, isGroup: isGroup) }
    }

    /// A line as this client reads it back: whom its header names and its words.
    private static func describeLine(_ text: String) -> String {
        guard let read = ForwardHeaders.parseLine(text), read.names.count == 1 else {
            return "a line that is not read back: \(text.debugDescription)"
        }
        return "header \(read.names[0].name.debugDescription) in \(String(describing: read.names[0].group)), "
            + "words \(read.words.debugDescription)"
    }

    /// What a forward sends, read back by the rule of every client.
    private static func describe(_ goes: (header: String?, words: String)?) -> String {
        guard let goes = goes else {
            return "nothing"
        }
        guard let header = goes.header else {
            return "no header, words \(goes.words.debugDescription)"
        }
        if header.contains("\n") || !header.hasPrefix(ForwardHeaders.mark) {
            return "a header of more than a line: \(header.debugDescription)"
        }
        guard let read = ForwardHeaders.parse(header + "\n" + goes.words), read.names.count == 1 else {
            return "a header that is not read back: \(header.debugDescription)"
        }
        return "header \(read.names[0].name.debugDescription) in \(String(describing: read.names[0].group)), "
            + "words \(read.words.debugDescription)"
    }

    private static func describe(_ goes: [String: Any]?, key: String) -> String {
        guard let goes = goes else {
            return "nothing"
        }
        let words = goes["words"] as? String ?? ""
        guard let header = goes["header"] as? [String: Any] else {
            return "no header, words \(words.debugDescription)"
        }
        let name: String
        if let role = header["label"] as? String {
            name = KhandaqNames.fallbackLabel(publicKey: key, role: role == "member" ? .member : .contact, language: NameDisplay.language)
        }
        else {
            name = header["name"] as? String ?? ""
        }
        return "header \(name.debugDescription) in \(String(describing: header["group"] as? String)), words \(words.debugDescription)"
    }

    private static func json(_ object: [String: Any]) -> String {
        return (try? JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]))
            .flatMap { String(data: $0, encoding: .utf8) } ?? "\(object)"
    }

    /// tools/forwards/forward_vectors.json in the checkout the tests were built from.
    private static func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/forwards/forward_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    fileprivate func keep(_ object: AnyObject) {
        kept.append(object)
    }

    fileprivate func temporaryDirectory() throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("forward-vectors-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        return directory
    }
}

// MARK: - A manager that records

/// A profile of the test's own with a manager whose core records what it is handed, and whose Saved Messages record
/// what they keep. Our name is Yusuf.
private final class ForwardingBed {
    let realmManager: OCTRealmManager
    let chats: RecordingChats
    let groups: RecordingGroups
    let objects: RecordingObjects
    let manager: ForwardingManager

    init(test: ForwardVectorsTests) throws {
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: try test.temporaryDirectory().appendingPathComponent("profile.realm"),
                                                            encryptionKey: nil))
        let realm: RLMRealm = realmManager.realm
        chats = RecordingChats(realm: realm)
        groups = RecordingGroups()
        groups.realm = realm
        objects = RecordingObjects(realm: realm)
        let user = OCTSubmanagerUserMock()
        try user.setUserName("Yusuf")
        manager = ForwardingManager(chats: chats, groups: groups, objects: objects, user: user)
        test.keep(realmManager)
        test.keep(manager)
    }

    func friend(name: String, alias: String, key: String) throws -> OCTFriend {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.name = name
        friend.nickname = alias
        friend.publicKey = key
        friend.capabilities2 = ""
        realmManager.add(friend)
        return friend
    }

    func chat(with friend: OCTFriend) throws -> OCTChat {
        return realmManager.getOrCreateChat(with: friend)
    }

    func group(named name: String) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 3
        chat.groupName = name
        chat.groupChatIdHex = String(repeating: "5E", count: 32)
        realmManager.add(chat)
        return chat
    }

    func savedMessages() throws -> OCTChat {
        return realmManager.getOrCreateSavedMessagesChat()
    }

    /// A text in `chat`: the friend's, or ours when `friend` is nil.
    func text(_ words: String, in chat: OCTChat, from friend: OCTFriend?) throws -> OCTMessageAbstract {
        let message = try made(words, in: chat)
        message.senderUniqueIdentifier = friend?.uniqueIdentifier
        try store(message)
        return message
    }

    /// KHANDAQ (task 14, part 2): the friend's file `name` in `chat`, here at `path`.
    func file(_ name: String, at path: String, in chat: OCTChat, from friend: OCTFriend) throws -> OCTMessageAbstract {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.internalFilePath = path
        file.fileSize = OCTToxFileSize((try? FileManager.default.attributesOfItem(atPath: path)[.size] as? NSNumber)??.int64Value ?? 0)
        file.fileType = .ready
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.senderUniqueIdentifier = friend.uniqueIdentifier
        message.messageFile = file
        try store(message)
        return message
    }

    /// A member's text in the group `chat`: live, or relayed by the history, which nothing attributes here.
    func member(_ words: String, key: String, name: String, in chat: OCTChat, relayed: Bool) throws -> OCTMessageAbstract {
        let message = try made(words, in: chat)
        message.messageText?.groupPeerName = name
        if relayed {
            message.groupHistorySync = true
            message.messageText?.groupSenderPubkey = key
        }
        else {
            message.groupSenderPeerId = 7
            message.groupPrivatePeerPubkey = key
        }
        try store(message)
        return message
    }

    private func made(_ words: String, in chat: OCTChat) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.isDelivered = true
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.messageText = text
        return message
    }

    private func store(_ message: OCTMessageAbstract) throws {
        realmManager.add(message)
    }
}

private final class ForwardingManager: NSObject, OCTManager {
    var bootstrap: OCTSubmanagerBootstrap = OCTSubmanagerBootstrapMock()
    var calls: OCTSubmanagerCalls = OCTSubmanagerCallsMock()
    var chats: OCTSubmanagerChats
    var files: OCTSubmanagerFiles = OCTSubmanagerFilesMock()
    var friends: OCTSubmanagerFriends = OCTSubmanagerFriendsMock()
    var groups: OCTSubmanagerGroups
    var objects: OCTSubmanagerObjects
    var user: OCTSubmanagerUser

    init(chats: OCTSubmanagerChats, groups: OCTSubmanagerGroups, objects: OCTSubmanagerObjects, user: OCTSubmanagerUser) {
        self.chats = chats
        self.groups = groups
        self.objects = objects
        self.user = user
        super.init()
    }

    func configuration() -> OCTManagerConfiguration {
        return OCTManagerConfiguration()
    }

    func exportToxSaveFile() throws -> String {
        return ""
    }

    func changeEncryptPassword(_ newPassword: String, oldPassword: String) -> Bool {
        return false
    }

    func isManagerEncrypted(withPassword password: String) -> Bool {
        return false
    }

    /// KHANDAQ (task 10, power P5): the pace of tox_iterate, which these tests do not run.
    func setIdleIteration(allowed: Bool) {}
    func holdToxcorePace() {}
}

/// The core of a person's chat: what it is handed, part by part.
private final class RecordingChats: OCTSubmanagerChatsMock {
    private(set) var sent: [String] = []

    override func sendMessageParts(to chat: OCTChat!,
                                   parts: [String]!,
                                   type: OCTToxMessageType,
                                   successBlock userSuccessBlock: ((OCTMessageAbstract?, Int) -> Void)!,
                                   failureBlock userFailureBlock: ((Error?, Int) -> Void)!) {
        sent += parts ?? []
    }
}

/// The core of a group: what it is handed, text by text. It attributes no relayed row to its author.
private final class RecordingGroups: OCTSubmanagerGroupsMock {
    private(set) var sent: [String] = []
    /// KHANDAQ (task 50, MSG-44): each text handed over whole, its messages and the time it was written; the mock hands
    /// its parts on as texts of their own (`sent`).
    private(set) var texts: [(messages: [[String]], writtenMs: Int64)] = []

    override func sendText(to chat: OCTChat, messages: [[String]], writtenMs: Int64,
                           successBlock: (([OCTMessageAbstract]) -> Void)?, failureBlock: ((UInt, Error?) -> Void)?) {
        texts.append((messages: messages, writtenMs: writtenMs))
        super.sendText(to: chat, messages: messages, writtenMs: writtenMs, successBlock: successBlock,
                       failureBlock: failureBlock)
    }

    override func sendMessage(to chat: OCTChat!,
                              text: String!,
                              type: OCTToxMessageType,
                              successBlock: ((OCTMessageAbstract?) -> Void)!,
                              failureBlock: ((Error?) -> Void)!) {
        sent.append(text ?? "")
    }

    override func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
        return false
    }
}

/// Saved Messages: what they keep.
private final class RecordingObjects: OCTSubmanagerObjectsMock {
    private(set) var saved: [String] = []
    /// KHANDAQ (task 14, part 2): where the copies of the files kept are.
    private(set) var savedPaths: [String] = []
    /// KHANDAQ (task 30): the id each file was kept under, nil for none.
    private(set) var savedIds: [String?] = []

    override func addSavedTextMessage(_ text: String!, to chat: OCTChat!) -> OCTMessageAbstract! {
        saved.append(text ?? "")
        return nil
    }

    override func addSavedFileMessage(withPath filePath: String!, fileName: String!, fileSize: OCTToxFileSize,
                                      fileUTI: String?, to chat: OCTChat!) -> OCTMessageAbstract! {
        saved.append("file " + (fileName ?? ""))
        savedPaths.append(filePath ?? "")
        savedIds.append(nil)
        return nil
    }

    override func addSavedFileMessage(withPath filePath: String!, fileName: String!, fileSize: OCTToxFileSize,
                                      fileUTI: String?, fileIdHex: String?, to chat: OCTChat!) -> OCTMessageAbstract! {
        saved.append("file " + (fileName ?? ""))
        savedPaths.append(filePath ?? "")
        savedIds.append(fileIdHex)
        return nil
    }
}
