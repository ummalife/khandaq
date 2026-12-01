// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 A re-forwarded voice note arrived as a plain file named "voice_welcome.file 2.m4a". The forward
 sent the on-disk name, which the file store makes unique with " 2", and that broke the ".file.m4a"
 marker both platforms read as "voice message".
 */
class MessageForwarderTest: XCTestCase {
    private func file(named name: String?) -> OCTMessageFile {
        let file = OCTMessageFile()
        file.fileName = name
        return file
    }

    func testForwardKeepsTheNameTheFileCameWith() {
        let name = MessageForwarder.forwardFileName(for: file(named: "voice_welcome.file.m4a"),
                                                    diskPath: "/downloads/voice_welcome.file 2.m4a")
        XCTAssertEqual(name, "voice_welcome.file.m4a")
        XCTAssertTrue(VoiceMessageHelper.isVoiceMessage(fileName: name, filePath: nil))
    }

    func testNamesThatLeaveTheTempDirectoryFallBackToTheDiskName() {
        // The name is the sender's: anything that is not a plain file name must not reach a path.
        for hostile in ["../../Documents/x.m4a", "a/b.m4a", "..", ".", "a\\b.m4a", ""] {
            XCTAssertEqual(MessageForwarder.forwardFileName(for: file(named: hostile), diskPath: "/downloads/safe 2.m4a"),
                           "safe 2.m4a", hostile)
        }
        XCTAssertEqual(MessageForwarder.forwardFileName(for: file(named: nil), diskPath: "/downloads/safe.m4a"),
                       "safe.m4a")
    }

    // MARK: Who a forward and a reply name

    private let contactKey = String(repeating: "1A5A", count: 16)

    /// A contact called `name` by themselves and `alias` by you, and their message, of the app's copy of the classes
    /// (OwnCaptionOrderTests says why).
    private func contact(name: String?, alias: String) throws -> (friend: OCTFriend, message: OCTMessageAbstract) {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = contactKey
        friend.name = name
        friend.nickname = alias
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.senderUniqueIdentifier = friend.uniqueIdentifier
        message.messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        message.messageText?.text = "Salam"
        return (friend, message)
    }

    private func replyName(of message: OCTMessageAbstract, by friend: OCTFriend) throws -> String {
        let own = ChatReplyController.OwnAuthor(name: "Isa", publicKey: String(repeating: "B0B0", count: 16))
        return try XCTUnwrap(ChatReplyController.replyMeta(for: message, own: own, friend: { _ in friend })).senderName
    }

    /// The header of a forward and of a reply goes to others: it named the contact by the alias you gave them, which
    /// stays on this device (docs/NAMES.md §1).
    func testTheAliasYouGaveAContactNeverTravels() throws {
        let named = try contact(name: "Amina", alias: "Debtor")
        XCTAssertEqual(MessageForwarder.forwardSourceName(for: named.message, withholdsAuthor: false, friend: { _ in named.friend }),
                       "Amina")
        XCTAssertEqual(try replyName(of: named.message, by: named.friend), "Amina")

        // Without a name of their own they are the label of their key.
        for name in [nil, "", "\u{202E}\u{200B}"] {
            let unnamed = try contact(name: name, alias: "Debtor")
            let label = KhandaqNames.fallbackLabel(publicKey: contactKey, role: .contact, language: NameDisplay.language)
            XCTAssertEqual(MessageForwarder.forwardSourceName(for: unnamed.message, withholdsAuthor: false,
                                                              friend: { _ in unnamed.friend }), label)
            XCTAssertEqual(try replyName(of: unnamed.message, by: unnamed.friend), label)
        }
    }

    // MARK: A forwarded text

    private let header = MessageReplyHelper.forwardMark + "Forwarded from Amina"

    func testAForwardThatFitsGoesAsOneMessageAsBefore() {
        let parts = MessageForwarder.forwardTextParts(header: header, body: "Assalamu alaikum", maxBytes: AirComposeLimit.bytes)
        XCTAssertEqual(parts, [header + "\nAssalamu alaikum"])
    }

    /// A part of a long text is as long as a message already: with the header it no longer fit, and went
    /// cut short to a person or refused by a group.
    func testTheForwardOfAPartOfALongTextGoesInPartsThatEachFit() {
        for maxBytes in [AirComposeLimit.bytes, AirGroupComposeLimit.bytes] {
            // Ten bytes a word and a space between: as long as a message, nearly.
            let words = Array(repeating: "слово", count: (maxBytes + 1) / 11)
            let body = words.joined(separator: " ")
            XCTAssertGreaterThan(body.utf8.count, maxBytes - 20)
            XCTAssertLessThanOrEqual(body.utf8.count, maxBytes)

            let parts = MessageForwarder.forwardTextParts(header: header, body: body, maxBytes: maxBytes)
            XCTAssertEqual(parts.count, 2, "\(maxBytes)")
            XCTAssertTrue(parts.allSatisfy { $0.utf8.count <= maxBytes }, "a part does not fit one message")
            XCTAssertTrue(parts[0].hasPrefix(header + "\n"), "the header no longer leads the forward")
            let sentWords = parts.joined(separator: " ").dropFirst(header.count + 1).split(separator: " ").map(String.init)
            XCTAssertEqual(sentWords, words, "words were lost or reordered")
        }
    }
}
