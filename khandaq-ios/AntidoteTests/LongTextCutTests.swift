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
