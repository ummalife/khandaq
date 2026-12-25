// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 50, docs/LONG-TEXTS.md sections 2, 3 and 5): what the app cuts into messages of 4096 characters and how:
 the header of a reply and the header lines of a forward stay in the first message and are not counted, a note of Saved
 Messages longer than a message is kept as several notes, and the counter under the field counts characters. Where each
 cut falls is the reference's (LongTextVectorsTests).
 */
final class LongTextCutTests: XCTestCase {
    private static let replyHead = "[KQ|12|A1B2C3D4|1798106400000|Friend]\nSee you at five\n[KQ/end]\n"
    private static let forwardHead = "\u{21AA} Forwarded from Amina\n"
    /// 19 units a sentence, 5700 in all: two messages, cut after the last sentence that fits the first.
    private static let sentences = String(repeating: "Peace be upon you. ", count: 300)

    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var directory: URL?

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
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    func testATextOfOneMessageGoesWholeAndALongerOneGoesOnInTheNext() {
        XCTAssertEqual(AirTextLimit.messages(of: ""), [])
        let full = String(repeating: "a", count: AirTextLimit.units)
        XCTAssertEqual(AirTextLimit.messages(of: full), [full])
        XCTAssertEqual(AirTextLimit.messages(of: full + "b"), [full, "b"])
        // An emoji counts the two units of its pair, and its pair stays whole.
        let smiles = String(repeating: "\u{1F600}", count: 2049)
        XCTAssertEqual(AirTextLimit.messages(of: smiles).map { $0.utf16.count }, [4096, 2])

        let messages = AirTextLimit.messages(of: Self.sentences)
        XCTAssertEqual(messages.map { $0.utf16.count }, [4084, 1615])
        XCTAssertTrue(messages[0].hasSuffix("upon you."), "the first message does not end after a sentence")
        XCTAssertEqual(messages.joined(separator: " "), Self.sentences, "the space at the cut is all that goes")
    }

    func testTheHeadOfAReplyOrAForwardStaysInTheFirstMessageAndIsNotCounted() {
        let words = String(repeating: "x", count: AirTextLimit.units)
        let reply = Self.replyHead + words
        XCTAssertEqual(AirTextLimit.headUnits(of: reply), Self.replyHead.utf16.count)
        XCTAssertEqual(AirTextLimit.messages(of: reply), [reply])
        XCTAssertEqual(AirTextLimit.messages(of: reply + "y"), [reply, "y"])
        XCTAssertEqual(AirTextLimit.messages(ofComposed: reply + "y", body: words + "y"), [reply, "y"])

        let forward = Self.forwardHead + words
        XCTAssertEqual(AirTextLimit.headUnits(of: forward), Self.forwardHead.utf16.count)
        XCTAssertEqual(AirTextLimit.messages(of: forward + "y"), [forward, "y"])

        XCTAssertEqual(AirTextLimit.headUnits(of: words), 0)
        XCTAssertEqual(AirTextLimit.messages(ofComposed: words + "y", body: words + "y"), [words, "y"])
    }

    func testANoteLongerThanAMessageIsKeptAsSeveralNotesInOrder() throws {
        let objects = OCTSubmanagerObjectsMock(realm: try makeRealmManager().realm)
        let chat = try XCTUnwrap(objects.getOrCreateSavedMessagesChat())
        let before = try XCTUnwrap(objects.addSavedTextMessage("Kept before", to: chat))

        let notes = objects.addSavedNotes(Self.sentences, to: chat)
        XCTAssertEqual(notes.map { Self.words(of: $0) }, AirTextLimit.messages(of: Self.sentences).map { Optional($0) })
        XCTAssertEqual(try texts(in: chat, objects), [Self.words(of: before)] + notes.map { Self.words(of: $0) },
                       "the notes are not kept in order after the note kept before")
        XCTAssertEqual(Self.words(of: chat.value(forKey: "lastMessage") as? NSObject), Self.words(of: notes.last))

        // A caption that is one note keeps the tag of its album; one longer than a message is notes with no tag.
        let tag = String(repeating: "AB", count: 32)
        XCTAssertEqual(objects.addSavedNotes("The garden", msgv3HashHex: tag, to: chat).map { Self.tag(of: $0) }, [tag])
        let long = objects.addSavedNotes(Self.sentences, msgv3HashHex: tag, to: chat)
        XCTAssertEqual(long.count, 2)
        XCTAssertEqual(long.map { Self.tag(of: $0) }, [nil, nil])
        XCTAssertEqual(objects.addSavedNotes("", to: chat).count, 0, "an empty text makes no note")
    }

    func testTheCounterSaysTheCharactersLeftThenTheMessages() {
        let roomy = String(repeating: "a", count: AirTextLimit.units - 410)
        XCTAssertNil(AirTextLimit.counterText(of: roomy))
        XCTAssertEqual(AirTextLimit.counterText(of: roomy + "a"), "409 characters left")
        XCTAssertEqual(AirTextLimit.counterText(of: String(repeating: "a", count: AirTextLimit.units - 1)),
                       "1 character left")
        XCTAssertEqual(AirTextLimit.counterText(of: String(repeating: "a", count: AirTextLimit.units)), "0 characters left")
        XCTAssertEqual(AirTextLimit.counterText(of: String(repeating: "a", count: AirTextLimit.units + 1)),
                       "Goes as 2 messages")
        XCTAssertEqual(AirTextLimit.counterText(of: Self.sentences), "Goes as 2 messages")
        // The header of a reply is not counted: it is not in the field.
        XCTAssertNil(AirTextLimit.counterText(of: Self.replyHead + roomy, headUnits: Self.replyHead.utf16.count))
        XCTAssertNotNil(AirTextLimit.counterText(of: Self.replyHead + roomy))

        AppLanguage.set("ru")
        XCTAssertEqual(AirTextLimit.counterText(of: roomy + "a"), "осталось 409 символов")
        XCTAssertEqual(AirTextLimit.counterText(of: String(repeating: "a", count: AirTextLimit.units - 1)),
                       "остался 1 символ")
        XCTAssertEqual(AirTextLimit.counterText(of: String(repeating: "a", count: AirTextLimit.units - 2)),
                       "осталось 2 символа")
    }

    /// An edit counts the same characters and has no messages to go on in: past 4096 it says by how many it is over, in
    /// the colour of a fault, and Save saves nothing (ChatMessageEditor).
    func testTheCounterOfAnEditSaysByHowManyItIsOver() {
        let over = AirTextLimit.counter(of: String(repeating: "a", count: AirTextLimit.units + 1), edit: true)
        XCTAssertEqual(over, .over(1))
        XCTAssertEqual(over?.isOver, true)
        XCTAssertEqual(AirTextLimit.counter(of: String(repeating: "a", count: AirTextLimit.units), edit: true), .left(0))
        XCTAssertEqual(AirTextLimit.counter(of: String(repeating: "a", count: AirTextLimit.units), edit: true)?.isOver,
                       false)
        XCTAssertNil(AirTextLimit.counter(of: String(repeating: "a", count: AirTextLimit.units - 410), edit: true))
        XCTAssertEqual(AirTextLimit.Counter.messages(2).isOver, false)
        XCTAssertEqual(AirTextLimit.words(of: .over(1)), "1 character over the limit: too long to save")
        XCTAssertEqual(AirTextLimit.words(of: .over(5)), "5 characters over the limit: too long to save")
        XCTAssertEqual(AirTextLimit.words(of: .left(409)), "409 characters left")
        XCTAssertEqual(AirTextLimit.words(of: .messages(3)), "Goes as 3 messages")

        AppLanguage.set("ru")
        XCTAssertEqual(AirTextLimit.words(of: .over(1)), "на 1 символ больше предела: так не сохранится")
        XCTAssertEqual(AirTextLimit.words(of: .over(3)), "на 3 символа больше предела: так не сохранится")
        XCTAssertEqual(AirTextLimit.words(of: .over(5)), "на 5 символов больше предела: так не сохранится")
    }

    /// The field hands its text over as an NSString (AirConversationModelTests,
    /// testTheCounterOfMegabytesFromTheFieldIsCheapAndSaysTheSame): the counter of a pasted megabyte stays cheap.
    func testTheCounterOfMegabytesFromTheFieldIsCheapAndSaysTheSame() throws {
        let text = Array(repeating: "салам alaikum", count: 2 * 1_048_576 / 20).joined(separator: " ")
        let fromField = try XCTUnwrap(NSMutableString(string: text).copy() as? NSString) as String

        let start = CFAbsoluteTimeGetCurrent()
        let counter = AirTextLimit.counterText(of: fromField)
        let elapsed = CFAbsoluteTimeGetCurrent() - start

        XCTAssertEqual(counter, AirTextLimit.counterText(of: text))
        XCTAssertEqual(AirTextLimit.messages(of: fromField), AirTextLimit.messages(of: text))
        XCTAssertLessThan(elapsed, 0.5, "the counter of two megabytes from the field took \(elapsed) s")
    }

    // MARK: - Helpers

    /// A profile of its own, of the app's classes: objcTox is linked into this bundle as well, and the two copies do
    /// not mix (OwnCaptionOrderTests).
    private func makeRealmManager() throws -> OCTRealmManager {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("long-text-cut-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        return try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                    encryptionKey: nil))
    }

    /// The words of the notes of `chat`, oldest first.
    private func texts(in chat: OCTChat, _ objects: OCTSubmanagerObjectsMock) throws -> [String?] {
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier)
        let rows = try XCTUnwrap(objects.objects(for: .messageAbstract, predicate: predicate))
            .sortedResults(usingKeyPath: "dateInterval", ascending: true)
        return (0 ..< Int(rows.count)).map { Self.words(of: rows.object(at: UInt($0)) as? NSObject) }
    }

    /// The words of a note, read by key: its class is the app's copy.
    private static func words(of message: NSObject?) -> String? {
        return message?.value(forKeyPath: "messageText.text") as? String
    }

    private static func tag(of message: NSObject) -> String? {
        return message.value(forKeyPath: "messageText.msgv3HashHex") as? String
    }
}

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1 and 7.2): what holds of every cut of a text to a group, beyond the
 cases of the reference (LongTextVectorsTests): the parts put together are the message, each fits one message of the
 group in the bytes toxcore gets, none but the last is shorter than 1030 bytes unless it is the head alone, no cut falls
 inside a surrogate pair, the head stays whole in the first part, and a message of 4096 characters goes in at most 14
 parts. Android holds the same (GroupTextCutTest).
 */
final class GroupTextCutTests: XCTestCase {
    private static let room = AirGroupComposeLimit.bytes
    /// The room of a part in a topic: its block, "[KQ|t|", 16 hex and "]\n", takes 24 bytes (LONG-TEXTS.md 7.1).
    private static let topicRoom = room - 24
    private static let header = "[KQ|7|ABCDEF12|1731370000000|Amina]\nHello\n[KQ/end]\n"
    private static let family = "\u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}"
    private static let flag = "\u{1F1E9}\u{1F1EA}"
    private static let thumb = "\u{1F44D}\u{1F3FD}"
    private static let eAcute = "e\u{0301}"
    private static let pieces = ["word", "слово", "كلمة", "词语", "x", "\u{1F600}", thumb, family, flag, eAcute, " ",
                                 " ", " ", "\n", "\n\n", "\t", "\u{3000}", "\u{00A0}", ". ", "!\n"]

    override func setUp() {
        super.setUp()
        // A cut that fails says so once, not at every part of 400 texts.
        continueAfterFailure = false
    }

    func testThePartsPutTogetherAreTheMessageAndEachFitsOneMessageOfTheGroup() {
        var random = GroupCutRandom(seed: 50_2026)
        for run in 0 ..< 400 {
            let head = run % 4 == 0 ? Self.header : (run % 4 == 1 ? String(repeating: "h", count: 1371) : "")
            let message = head + Self.randomText(&random, units: 1 + Int.random(in: 0 ..< 5000, using: &random))
            for room in [Self.room, Self.topicRoom] {
                check(message, headUnits: head.utf16.count, room: room, "run \(run) room \(room)")
            }
        }
    }

    func testACutAtWhiteSpaceLeavesItAtTheEndOfThePartBeforeAndALineBreakComesFirst() {
        // Words of four letters and a space: every window has the end of a run of white space; a line break past the
        // floor wins over every space after it.
        let text = String(repeating: "word ", count: 230) + "\n" + String(repeating: "word ", count: 300)
        let units = Array(text.utf16)
        let parts = AirTextLimit.groupPartRanges(of: text, headUnits: 0, room: Self.room)
        XCTAssertEqual(parts.first?.upperBound, 1151)
        XCTAssertEqual(units[1150], 0x0A)
        for (i, part) in parts.dropLast().enumerated() {
            XCTAssertTrue(Self.isWhite(units[part.upperBound - 1]), "part \(i) does not end with its white space")
            XCTAssertFalse(Self.isWhite(units[part.upperBound]), "part \(i + 1) does not open with a word")
        }
        check(text, headUnits: 0, room: Self.room, "words")
    }

    func testTheHeadStaysWholeInTheFirstPartAndAHeadOfTheRoomOrMoreIsCutAsTheWordsAre() {
        let words = String(repeating: "слово ", count: 400)
        let parts = AirTextLimit.groupPartRanges(of: Self.header + words, headUnits: Self.header.utf16.count,
                                                 room: Self.room)
        XCTAssertGreaterThan(parts.count, 1)
        XCTAssertGreaterThan(parts.first?.upperBound ?? 0, Self.header.utf16.count)
        // A head of two lines, 1252 bytes, its line breaks in the window of the first part: they are no end there, the
        // first part ends at the last space of the words in its room, byte 1362.
        let lines = String(repeating: "h", count: 1100) + "\n" + String(repeating: "h", count: 150) + "\n"
        XCTAssertEqual(AirTextLimit.groupPartRanges(of: lines + words, headUnits: lines.utf16.count, room: Self.room)
                           .first?.upperBound, 1252 + 60)
        // A head of 1371 bytes before a letter of 2: no place in the window, the head goes alone.
        let full = String(repeating: "h", count: 1371)
        XCTAssertEqual(AirTextLimit.groupPartRanges(of: full + words, headUnits: 1371, room: Self.room)
                           .first?.upperBound, 1371)
        // A head of 1372 bytes and more leaves no room: it is cut as the words are, at the room.
        let over = String(repeating: "h", count: 1400)
        XCTAssertEqual(AirTextLimit.groupPartRanges(of: over + words, headUnits: 1400, room: Self.room)
                           .first?.upperBound, 1372)
    }

    func testEmojiFlagsAndAccentsStayWholeWhereNoSpaceIsLeft() {
        // A family of three joined by ZWJ (8 units), a flag (4), a thumb with its skin tone (4), an e and its accent
        // (2), 37 bytes: a part starts only where one of them starts. Letters before them move the end of the room
        // among their code points, in both rooms: with none, the room of 1372 bytes ends 3 bytes into a family, where
        // the last code point that fits ends a character too.
        let unit = Self.family + Self.flag + Self.thumb + Self.eAcute
        let length = unit.utf16.count
        let starts = [0, Self.family.utf16.count, (Self.family + Self.flag).utf16.count,
                      (Self.family + Self.flag + Self.thumb).utf16.count]
        for room in [Self.room, Self.topicRoom] {
            for letters in 0 ..< unit.utf8.count {
                let text = String(repeating: "x", count: letters) + String(repeating: unit, count: 400)
                let why = "\(letters) letters before, room \(room)"
                let parts = AirTextLimit.groupPartRanges(of: text, headUnits: 0, room: room)
                XCTAssertGreaterThan(parts.count, 10, why)
                for part in parts.dropFirst() {
                    XCTAssertTrue(starts.contains((part.lowerBound - letters) % length),
                                  "\(why): a part starts at unit \(part.lowerBound), inside a character")
                }
                check(text, headUnits: 0, room: room, why)
            }
        }
    }

    /// 7.2: a run of white space before a mark, a ZWJ, a skin tone or a tag is no end of a run, as the part after it
    /// would open with what belongs to the space; the part ends at a run before it.
    func testARunOfWhiteSpaceBeforeAMarkIsNoEndAsTheMarkWouldOpenThePartAfterIt() {
        // The run of the last space that fits ends at byte 1370, before an accent: the part ends at the run before.
        let spaced = String(repeating: "word ", count: 274) + "\u{0301}" + String(repeating: "word ", count: 200)
        let spacedParts = AirTextLimit.groupPartRanges(of: spaced, headUnits: 0, room: Self.room)
        XCTAssertEqual(spacedParts.first?.upperBound, 1365)
        check(spaced, headUnits: 0, room: Self.room, "a space before a mark")
        // The run of the last line break in the window ends at byte 1252, before an accent: the part ends at the run
        // of the line break before it, at byte 1151, and not at a space after it.
        let lines = String(repeating: "word ", count: 230) + "\n" + String(repeating: "word ", count: 20) + "\n\u{0301}"
            + String(repeating: "word ", count: 300)
        let linesParts = AirTextLimit.groupPartRanges(of: lines, headUnits: 0, room: Self.room)
        XCTAssertEqual(linesParts.first?.upperBound, 1151)
        check(lines, headUnits: 0, room: Self.room, "a line break before a mark")
    }

    func testAMessageOf4096CharactersGoesInAtMost14Parts() {
        // Lines of 344 letters of 3 bytes, each part as short as the floor lets it: the worst a message holds.
        var lines = ""
        while lines.utf16.count < AirTextLimit.units {
            lines += String(repeating: "词", count: 344) + "\n"
        }
        let head = String(repeating: "h", count: 1371)
        let text = head + (lines as NSString).substring(to: AirTextLimit.units)
        let messages = AirTextLimit.groupMessages(of: text, headUnits: head.utf16.count, room: Self.room)
        XCTAssertEqual(messages.count, 1)
        XCTAssertLessThanOrEqual(messages.first?.parts.count ?? 0, 14)
        check(text, headUnits: head.utf16.count, room: Self.room, "4096 letters of 3 bytes")
    }

    func testATextGoesAsThePartsOfItsMessagesOf4096CharactersInTheirOrder() {
        let body = String(repeating: "слово ", count: 1000)
        let wire = Self.header + body
        let head = Self.header.utf16.count
        let messages = AirTextLimit.groupMessages(of: wire, headUnits: head, room: Self.room)
        XCTAssertEqual(messages.map { $0.range }, AirTextLimit.ranges(of: wire, headUnits: head))
        XCTAssertEqual(messages.count, 2)
        var rows: [Range<Int>] = []
        for message in messages {
            XCTAssertEqual(message.parts.first?.lowerBound, message.range.lowerBound)
            XCTAssertEqual(message.parts.last?.upperBound, message.range.upperBound)
            rows += message.parts
        }
        XCTAssertEqual(AirTextLimit.groupRows(ofComposed: wire, body: body, room: Self.room), rows)
        // 4096 characters of words go as one message, one more as two.
        let full = String(repeating: "a", count: AirTextLimit.units)
        XCTAssertEqual(AirTextLimit.groupMessages(of: full, headUnits: 0, room: Self.room).count, 1)
        XCTAssertEqual(AirTextLimit.groupMessages(of: full + "a", headUnits: 0, room: Self.room).count, 2)
        XCTAssertEqual(AirTextLimit.groupRows(ofComposed: "", body: "", room: Self.room), [])
    }

    /// 7.2: a head of fewer than 1030 bytes leaves the cut as no head does, as the window of the first part starts
    /// past it; one of 1030 bytes and more stays whole in the first part, with words after it. A block of mentions
    /// whose line break ends at byte 1029, then at byte 1030: the one place where the head changes the cut.
    func testAHeadOfFewerThan1030BytesCutsAsNoHeadAndALongerOneStaysWholeWithWordsAfterIt() {
        let words = String(repeating: "word ", count: 500).trimmingCharacters(in: .whitespaces)
        for headBytes in [1029, 1030] {
            let head = Self.mentionHead(bytes: headBytes)
            let why = "\(headBytes) bytes of head"
            XCTAssertEqual(head.utf8.count, headBytes)
            let text = head + words
            let rows = AirTextLimit.groupRows(ofComposed: text, body: words, room: Self.room)
            let messages = AirTextLimit.groupMessages(of: text, headUnits: head.utf16.count, room: Self.room)
            XCTAssertEqual(messages.count, 1, why)
            XCTAssertEqual(rows, messages.first?.parts, why)
            let noHead = AirTextLimit.groupPartRanges(of: text, headUnits: 0, room: Self.room)
            if headBytes < 1030 {
                XCTAssertEqual(rows, noHead, "\(why): not as with no head")
            }
            else {
                XCTAssertEqual(noHead.first?.upperBound, head.utf16.count,
                               "\(why): with no head, the first part is not the head alone")
                XCTAssertGreaterThan(rows.first?.upperBound ?? 0, head.utf16.count,
                                     "\(why): no words after the head in the first part")
            }
            check(text, headUnits: head.utf16.count, room: Self.room, why)
        }
    }

    // MARK: - Helpers

    /// What every cut of `message` holds; `why` names the case.
    private func check(_ message: String, headUnits: Int, room: Int, _ why: String,
                       file: StaticString = #filePath, line: UInt = #line) {
        let parts = AirTextLimit.groupPartRanges(of: message, headUnits: headUnits, room: room)
        let whole = message as NSString
        let units = Array(message.utf16)
        let headBytes = Self.bytes(whole.substring(to: headUnits))
        let size = Self.bytes(message)
        var joined: [UInt16] = []
        for (i, part) in parts.enumerated() {
            XCTAssertEqual(part.lowerBound, joined.count, "\(why): part \(i) starts where the one before ended",
                           file: file, line: line)
            XCTAssertFalse(part.isEmpty, "\(why): part \(i) is empty", file: file, line: line)
            let piece = whole.substring(with: NSRange(location: part.lowerBound, length: part.count))
            let bytes = Self.bytes(piece)
            XCTAssertLessThanOrEqual(bytes, room, "\(why): part \(i) holds \(bytes) bytes", file: file, line: line)
            XCTAssertFalse(part.lowerBound > 0 && UTF16.isTrailSurrogate(units[part.lowerBound])
                           && UTF16.isLeadSurrogate(units[part.lowerBound - 1]),
                           "\(why): part \(i) starts inside a surrogate pair", file: file, line: line)
            if i + 1 < parts.count {
                let headAlone = i == 0 && part.upperBound == headUnits && headBytes < room
                XCTAssertTrue(bytes >= 1030 || headAlone, "\(why): part \(i) of \(bytes) bytes", file: file, line: line)
            }
            if i == 0 && headUnits > 0 && headBytes < room && size > room {
                XCTAssertGreaterThanOrEqual(part.upperBound, headUnits,
                                            "\(why): the head is not whole in the first part", file: file, line: line)
            }
            joined += piece.utf16
        }
        XCTAssertEqual(joined, units, "\(why): the parts put together are not the message", file: file, line: line)
        if size <= room {
            XCTAssertEqual(parts.count, 1, "\(why): a message that fits is not one part", file: file, line: line)
        }
    }

    /// The bytes toxcore gets of `text`: objcTox hands it the UTF-8 of the NSString (OCTTox groupSendMessage).
    private static func bytes(_ text: String) -> Int {
        return (text as NSString).lengthOfBytes(using: String.Encoding.utf8.rawValue)
    }

    private static func isWhite(_ unit: UInt16) -> Bool {
        return AirTextLimit.isSpace(unit) || AirTextLimit.isLineBreak(unit)
    }

    private static func randomText(_ random: inout GroupCutRandom, units: Int) -> String {
        var text = ""
        var length = 0
        while length < units {
            let piece = pieces[Int.random(in: 0 ..< pieces.count, using: &random)]
            text += piece
            length += piece.utf16.count
        }
        return text
    }

    /// A block of mentions as the field writes one before the words: of `bytes` bytes, with its line break.
    private static func mentionHead(bytes: Int) -> String {
        let room = bytes - GroupMentionHelper.mentionBlockPrefix.utf8.count
            - GroupMentionHelper.mentionBlockSuffix.utf8.count - 1
        var payload = ""
        var member = 1
        while payload.utf8.count + 74 <= room {
            if !payload.isEmpty {
                payload += ";"
            }
            payload += String(repeating: String(format: "%02X", member), count: 32)
            payload += String(format: ":member%02d", member)
            member += 1
        }
        payload += String(repeating: "x", count: room - payload.utf8.count)
        return GroupMentionHelper.mentionBlockPrefix + payload + GroupMentionHelper.mentionBlockSuffix + "\n"
    }
}

/// SplitMix64: the same random texts on every run.
private struct GroupCutRandom: RandomNumberGenerator {
    private var state: UInt64

    init(seed: UInt64) {
        state = seed
    }

    mutating func next() -> UInt64 {
        state &+= 0x9E3779B97F4A7C15
        var value = state
        value = (value ^ (value >> 30)) &* 0xBF58476D1CE4E5B9
        value = (value ^ (value >> 27)) &* 0x94D049BB133111EB
        return value ^ (value >> 31)
    }
}
