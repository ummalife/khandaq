// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (06.12.2026, iOS batch 20): a conversation with one person whose managers went (a logout, or a test that let
/// them go) and that is still alive hears the app become active, a change of its failed sends and a reload of its log:
/// it writes no read date, reports nothing and draws no message, as the group screen (#820). In batch 20 such a screen
/// unwrapped the objects manager in updateLastReadDate when a later test made the app active.
///
/// Only the files manager goes here, which none of these paths read before: the code before the guard wrote the read
/// date and drew the messages, so the test fails on it without a trap.
final class ChatManagersGoneTests: XCTestCase {
    private var kept: [AnyObject] = []
    private var directories: [URL] = []

    override func tearDown() {
        kept = []
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    /// The objects manager of the mock profile, counting the read dates written.
    private final class CountingObjects: OCTSubmanagerObjectsMock {
        var readDates = 0

        override func change(_ chat: OCTChat!, lastReadDateInterval: TimeInterval) {
            readDates += 1
        }
    }

    func testAConversationWhoseManagersWentWritesNothingAndDrawsNoMessage() throws {
        let objects = try conversationObjects()
        var files: OCTSubmanagerFilesMock? = OCTSubmanagerFilesMock()
        weak var filesGone = files
        let screen = try conversation(objects: objects, files: try XCTUnwrap(files))
        let table = try XCTUnwrap(firstView(UITableView.self, in: screen.view), "no log")
        let source = try XCTUnwrap(table.dataSource)
        XCTAssertGreaterThan(table.numberOfRows(inSection: 0), 0)
        XCTAssertTrue(source.tableView(table, cellForRowAt: IndexPath(row: 0, section: 0)) is ChatMovableDateCell,
                      "with its managers the screen draws its messages")
        let before = objects.manager.readDates
        NotificationCenter.default.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(objects.manager.readDates, before + 1, "with its managers the screen writes the read date")

        // The files manager goes; nothing else holds it.
        files = nil
        XCTAssertNil(filesGone, "the files manager is still held")

        NotificationCenter.default.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(objects.manager.readDates, before + 1, "a screen whose managers went wrote the read date")
        XCTAssertFalse(source.tableView(table, cellForRowAt: IndexPath(row: 0, section: 0)) is ChatMovableDateCell,
                       "a screen whose managers went drew a message")
        // A change of the failed sends and a reload of the log are heard all the same, and read nothing of them.
        NotificationCenter.default.post(name: .airFailedSendsDidChange, object: nil,
                                        userInfo: ["chatId": objects.chat.uniqueIdentifier])
        table.reloadData()
        table.layoutIfNeeded()
    }

    // MARK: - Helpers

    /// A profile of the test's own with a chat with Amina and a few messages in it, and its counting objects manager.
    private func conversationObjects() throws -> (manager: CountingObjects, realm: RLMRealm, chat: OCTChat) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("managers-gone-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "2B6B", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        let start: TimeInterval = 1_800_000_000
        realm.beginWriteTransaction()
        for (index, text) in [("Salam", false), ("Wa alaykum salam", true)].enumerated() {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.senderUniqueIdentifier = text.1 ? nil : friend.uniqueIdentifier
            message.dateInterval = start + 60 * TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            messageText.text = text.0
            messageText.isDelivered = text.1
            message.messageText = messageText
            realm.add(message)
        }
        chat.lastReadDateInterval = start + 120
        try realm.commitWriteTransaction()
        let manager = CountingObjects(realm: realm)
        kept.append(manager)
        return (manager, realm, chat)
    }

    /// The conversation on those objects and that files manager, which the test holds itself, loaded and laid out.
    private func conversation(objects: (manager: CountingObjects, realm: RLMRealm, chat: OCTChat),
                              files: OCTSubmanagerFilesMock) throws -> ChatPrivateController {
        let user = OCTSubmanagerUserMock()
        let chats = OCTSubmanagerChatsMock(realm: objects.realm)
        let delegate = QuietManagersGoneConversation()
        kept += [chats, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: objects.chat,
                                           submanagerChats: chats, submanagerObjects: objects.manager,
                                           submanagerFiles: files, submanagerUser: user, delegate: delegate)
        kept.append(screen)
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        return screen
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        for subview in view.subviews {
            if let match = subview as? T ?? firstView(type, in: subview) {
                return match
            }
        }
        return nil
    }
}

private final class QuietManagersGoneConversation: ChatPrivateControllerDelegate {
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
