// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #141, MSG-26): the list of chats and the preview of a long press name a voice note, a photo and a
/// video by what they are, as the notifications of every client and the lists of Android and the desktop do; any other
/// file by its name. A voice note from Android in Khandaq Community read "Incoming file: cff1995f235303b88c4ef…".
final class ChatListFileLineTests: XCTestCase {
    /// The name Android gives a voice note recorded in a group: the group's id, the time, a number, the voice suffix.
    private let androidGroupVoice = "cff1995f235303b88c4ef0c3b8e0c71e4b8f1e7a5d1f6a1a09c33f3d1e6f2a10_1234567890123_17.file.m4a"

    func testAVoiceNoteThatCameInAGroupFromAndroidIsAVoiceMessageInTheList() throws {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.lastMessage = try fileMessage(androidGroupVoice, outgoing: false)

        // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 9): after the glyph of a voice message.
        XCTAssertEqual(ChatListContent.preview(in: chat, friend: nil),
                       ChatListContent.Preview(text: String(localized: "voice_message_label"), kind: .message, glyph: .mic))
    }

    func testOurVoiceNoteToAPersonIsAVoiceMessageInTheList() throws {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.lastMessage = try fileMessage("voice_63733C12.file.m4a", outgoing: true)

        XCTAssertEqual(ChatListContent.preview(in: chat, friend: nil).text, String(localized: "voice_message_label"))
    }

    func testAPhotoAndAVideoAreNamedByWhatTheyAreAndAnyOtherFileByItsName() throws {
        XCTAssertEqual(try listLine("IMG_0412.JPG", outgoing: false), String(localized: "media_label_photo"))
        XCTAssertEqual(try listLine("clip.mov", outgoing: true), String(localized: "media_label_video"))
        XCTAssertEqual(try listLine("plan.pdf", outgoing: false),
                       String(localized: "chat_incoming_file") + " " + NameDisplay.isolate("plan.pdf"))
        XCTAssertEqual(try listLine("plan.pdf", outgoing: true),
                       String(localized: "chat_outgoing_file") + " " + NameDisplay.isolate("plan.pdf"))
        // The suffix names a voice note, as the push says; the marker inside another name does not.
        XCTAssertEqual(try listLine("photo.file.m4a.pdf", outgoing: false),
                       String(localized: "chat_incoming_file") + " " + NameDisplay.isolate("photo.file.m4a.pdf"))
    }

    func testThePreviewOfALongPressNamesAVoiceNoteThatIsNotHere() throws {
        let message = try fileMessage(androidGroupVoice, outgoing: false)

        let content = ChatPreviewController.content(of: message)

        XCTAssertEqual(content.text, String(localized: "voice_message_label"))
        XCTAssertNil(content.media)
    }

    // MARK: - Helpers

    /// The line under the name of a chat whose last message is the file `name`.
    private func listLine(_ name: String, outgoing: Bool) throws -> String {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.lastMessage = try fileMessage(name, outgoing: outgoing)
        return ChatListContent.preview(in: chat, friend: nil).text
    }

    private func fileMessage(_ name: String, outgoing: Bool) throws -> OCTMessageAbstract {
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.fileType = .loading
        message.messageFile = file
        message.senderUniqueIdentifier = outgoing ? nil : "friend"
        return message
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }
}
