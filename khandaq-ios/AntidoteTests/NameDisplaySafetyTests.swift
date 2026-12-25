// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CallKit
import MobileCoreServices
import XCTest
@testable import Antidote

/**
 KHANDAQ (names, docs/NAMES.md §6, §8, §12.3): how the names of others are shown on iOS. A name put into a sentence is
 isolated (FSI … PDI), a group's name and a file's name are display-safe, and a file is typed and stored by the name it
 is shown by: `invoice\u{202E}fdp.exe` was drawn as `invoiceexe.pdf` and opened as what it is. CallKit (finding I-1)
 names a caller by their cleaned local name, and keeps an opaque key as the handle. objcTox and Realm objects are of the
 app's copy of their classes (OwnCaptionOrderTests says why).
 */
final class NameDisplaySafetyTests: XCTestCase {
    private let fsi = "\u{2068}"
    private let pdi = "\u{2069}"
    private let callerKey = String(repeating: "CA11", count: 16)
    private let groupKey = String(repeating: "C4", count: 32)
    private var directories: [URL] = []
    private var hidingBefore = false

    override func setUp() {
        super.setUp()
        hidingBefore = UserDefaultsManager().hideLivingEmoji
    }

    override func tearDown() {
        UserDefaultsManager().hideLivingEmoji = hidingBefore
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        super.tearDown()
    }

    // MARK: - A name in a sentence

    func testAMembersNameInASentenceIsCleanedAndIsolated() {
        let name = NameDisplay.member(raw: "Ami\u{202E}na\u{200B}", publicKey: callerKey)

        let title = AirGroupMemberAction.kick.confirmation(name: name).title
        let done = AirGroupMemberAction.makeModerator.doneText(name: name)

        XCTAssertEqual(name, "Amina")
        for sentence in [title, done] {
            XCTAssertTrue(sentence.contains(fsi + "Amina" + pdi), "the name is not isolated in \(sentence.debugDescription)")
            XCTAssertFalse(sentence.unicodeScalars.contains { $0.value == 0x202E }, "a bidi control of the name reached the sentence")
        }
    }

    func testTheNameOfAForwardIsCleanedAndIsolated() {
        let raw = "Ma\u{202E}ma<b>"
        let expected = NameDisplay.clean(raw)

        let shown = MessageReplyHelper.normalizeForwardedHeader("\u{21AA} Forwarded from \(raw)\nSalam")

        XCTAssertFalse(expected.isEmpty)
        XCTAssertFalse(expected.contains("<"))
        let header = String(shown.split(separator: "\n", omittingEmptySubsequences: false)[0])
        XCTAssertTrue(header.contains(fsi + expected + pdi), "the forward's name is not cleaned and isolated: \(header.debugDescription)")
        XCTAssertFalse(header.unicodeScalars.contains { $0.value == 0x202E })
        XCTAssertTrue(shown.hasSuffix("\nSalam"))
    }

    // MARK: - Group names and file names

    func testAGroupsNameIsDisplaySafeOnOneLine() throws {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupName = "Team\u{202E}evil\n\u{2066}2\u{200B}"

        XCTAssertEqual(ChatListContent.groupTitle(for: chat), "Teamevil 2")

        chat.groupName = "\u{202E}\u{200B}\n"
        XCTAssertEqual(ChatListContent.groupTitle(for: chat), String(localized: "group_chat_default_title"),
                       "a name with nothing left to show is the default label")
    }

    /// KHANDAQ (names, docs/NAMES.md §8; task 27): a group goes by the first of its topic and its name that shows
    /// something once the emoji the rules hide are left out, as on Android (HelperGroup.get_effective_group_title).
    /// A topic of hidden emoji alone gave no title at all, nor a name to the group's link. U+2648 and U+2649 are
    /// removed whatever the setting.
    func testATopicOfRemovedEmojiAloneGivesWayToTheName() throws {
        let chat = try groupChat(topic: "\u{2648}\u{2649}", name: "Study circle")
        for hiding in [false, true] {
            UserDefaultsManager().hideLivingEmoji = hiding
            XCTAssertEqual(ChatListContent.namedGroupTitle(for: chat), "Study circle", "hiding: \(hiding)")
            XCTAssertEqual(ChatListContent.groupTitle(for: chat), "Study circle", "hiding: \(hiding)")
            XCTAssertEqual(link(of: chat), KhandaqLink.groupLink(chatId: groupKey, name: "Study circle"),
                           "hiding: \(hiding)")
        }

        let worded = try groupChat(topic: "\u{2648} Study circle", name: "Evening class")
        XCTAssertEqual(ChatListContent.namedGroupTitle(for: worded), "Study circle", "the topic, its emoji left out")
        XCTAssertEqual(ChatListContent.groupTitle(for: worded), "Study circle")
    }

    /// The emoji of living beings are hidden only while Settings > Chats > Hide emoji of living beings is on: a topic
    /// of them alone is the title while they show, and gives way to the name while they do not.
    func testATopicOfLivingBeingsGivesWayToTheNameOnlyWhileTheyAreHidden() throws {
        let topic = "\u{1F431}\u{1F436}"
        let chat = try groupChat(topic: topic, name: "Study circle")

        UserDefaultsManager().hideLivingEmoji = false
        XCTAssertEqual(ChatListContent.namedGroupTitle(for: chat), topic)
        XCTAssertEqual(ChatListContent.groupTitle(for: chat), topic)

        UserDefaultsManager().hideLivingEmoji = true
        XCTAssertEqual(ChatListContent.namedGroupTitle(for: chat), "Study circle")
        XCTAssertEqual(ChatListContent.groupTitle(for: chat), "Study circle")
        XCTAssertEqual(link(of: chat), KhandaqLink.groupLink(chatId: groupKey, name: "Study circle"))
    }

    /// Nothing left of the topic nor of the name: no title, the word that stands in for one, and a link without a
    /// name (LINKS §5: never that word).
    func testAGroupWithNothingLeftToShowHasNoTitleAndItsLinkNoName() throws {
        let chat = try groupChat(topic: "\u{2648}", name: "\u{2649}\u{200B}")

        XCTAssertNil(ChatListContent.namedGroupTitle(for: chat))
        XCTAssertEqual(ChatListContent.groupTitle(for: chat), String(localized: "group_chat_default_title"))
        XCTAssertEqual(link(of: chat), KhandaqLink.groupLink(chatId: groupKey, name: nil))
    }

    private func groupChat(topic: String?, name: String?) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupTopic = topic
        chat.groupName = name
        return chat
    }

    /// The group's link as its dossier copies, shares and shows it (AirGroupDossier groupLink).
    private func link(of chat: OCTChat) -> String? {
        return KhandaqLink.groupLink(chatId: groupKey, name: ChatListContent.namedGroupTitle(for: chat))
    }

    func testAFileIsShownAndTypedByItsDisplaySafeName() throws {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "invoice\u{202E}fdp.exe"

        XCTAssertEqual(NameDisplay.fileName(file.fileName), "invoicefdp.exe")
        let executable = UTTypeCreatePreferredIdentifierForTag(kUTTagClassFilenameExtension, "exe" as CFString, nil)?
            .takeRetainedValue() as String?
        XCTAssertEqual(ChatFileMediaLoader.inferredUTI(for: file), executable,
                       "a file is typed by what a bidi control makes it look like")
        XCTAssertNotEqual(ChatFileMediaLoader.inferredUTI(for: file), kUTTypePDF as String)
    }

    /// objcTox stores a file under the name it is shown by: a NUL cut the path (the file was lost), a bidi control made
    /// it another name.
    func testObjcToxStoresAFileUnderItsDisplaySafeName() throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("names-files-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        directories.append(directory)

        XCTAssertEqual(OCTFileTools.displaySafeFileName("photo\u{0}.jpg"), "photo.jpg")
        XCTAssertEqual(OCTFileTools.displaySafeFileName("invoice\u{202E}fdp.exe"), "invoicefdp.exe")
        XCTAssertEqual(OCTFileTools.displaySafeFileName("  a\u{FEFF}\u{200B}b\u{FFFD}.txt\u{0007} "), "ab.txt")
        XCTAssertEqual(OCTFileTools.displaySafeFileName("Отчёт 2026.pdf"), "Отчёт 2026.pdf")

        let path = OCTFileTools.createNewFilePath(inDirectory: directory.path, fileName: "photo\u{0}.jpg")
        XCTAssertEqual((path as NSString).lastPathComponent, "photo.jpg")
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: Data([1, 2, 3])), "the file could not be stored")

        let renamed = OCTFileTools.createNewFilePath(inDirectory: directory.path, fileName: "invoice\u{202E}fdp.exe")
        XCTAssertEqual((renamed as NSString).lastPathComponent, "invoicefdp.exe")
    }

    // MARK: - CallKit

    func testCallKitNamesTheCallerByTheirCleanedLocalNameAndKeepsAnOpaqueHandle() throws {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = callerKey
        friend.name = "\u{202E}Mama<script>"

        let update = ProviderDelegate.incomingCallUpdate(callerKey: friend.publicKey, callerName: friend.displayName,
                                                         hasVideo: true)

        XCTAssertEqual(update.localizedCallerName, friend.displayName)
        XCTAssertEqual(update.localizedCallerName, NameDisplay.clean(friend.name))
        XCTAssertFalse((update.localizedCallerName ?? "").contains("<"))
        let handle = try XCTUnwrap(update.remoteHandle)
        XCTAssertEqual(handle.type, .generic)
        XCTAssertEqual(handle.value, PushNotifyRecord.key(of: callerKey))
        XCTAssertEqual(handle.value.count, 32)
        XCTAssertFalse(handle.value.contains("Mama"), "the caller's own name went to Recents as the handle")
        XCTAssertFalse(handle.value.uppercased().contains(callerKey), "the caller's key went to Recents in the clear")
        XCTAssertTrue(update.hasVideo)

        // A caller with a name that cleans to nothing is the label of their key, still not the handle.
        friend.name = "\u{202E}\u{200B}"
        let unnamed = ProviderDelegate.incomingCallUpdate(callerKey: callerKey, callerName: friend.displayName, hasVideo: false)
        XCTAssertEqual(unnamed.localizedCallerName, KhandaqNames.fallbackLabel(publicKey: callerKey, role: .contact,
                                                                               language: NameDisplay.language))
    }
}
