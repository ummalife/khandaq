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

/// KHANDAQ (task 48): a conversation with a person and the screen of a group whose chat is no longer valid, their
/// profile closed under them, hear our own node change and the rest of what such a screen hears, and read nothing of
/// that chat; nor does a tick of the video poll of the group, nor the group leaving its window. A conversation that
/// outlived its profile read its chat as our own node changed (the line under the field), and Realm threw; the screen
/// of a group and its poll asked only whether its managers were still there. The profile closes here as a profile of
/// the memory tests does, its Realm letting every object of it go (RLMRealm.invalidate), while its managers are still
/// there: only the chat says it went (the managers that went: ChatManagersGoneTests). What Realm throws is caught (the
/// app's ExceptionHandling), so that the test fails where the run would end.
final class ChatAfterItsProfileTests: XCTestCase {
    private var kept: [AnyObject] = []
    private var directories: [URL] = []
    private var window: UIWindow?
    private var ownNode: AirNetworkState = .connecting

    override func setUp() {
        super.setUp()
        // Our own node online: as it changes, a conversation reads where the person is online in a group too.
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        takeTheWindowAway()
        kept = []
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        // Each test puts our own node back as it was itself, as one more thing heard; here only if it ended before.
        AirSelfNetwork.update(ownNode)
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    func testAConversationWhoseProfileClosedReadsNothingOfItsChat() throws {
        let ownNode = self.ownNode
        let realmManager = try profile()
        let screen = try conversation(in: realmManager)
        let chatId: String = screen.chat.uniqueIdentifier
        // The profile closes under the conversation: its Realm lets every object of it go.
        realmManager.realm.invalidate()
        XCTAssertTrue(screen.chat.isInvalidated, "the chat of a profile that closed is still valid")

        let center = NotificationCenter.default
        let failed: [AnyHashable: Any] = ["chatId": chatId]
        let gone: [AnyHashable: Any] = [kOCTAutoDeleteRemovedIdentifiersKey: ["a row of another chat"]]
        let heard: [(String, () -> Void)] = [
            ("our own node", { AirSelfNetwork.update(.relay) }),
            ("the setting of presence", { center.post(name: OnlineSeenNow.didChange, object: nil) }),
            ("the members of a group", { center.post(name: .octGroupPeersUpdated, object: nil) }),
            ("the link of a group", { center.post(name: .octGroupConnectionStatusChange, object: nil) }),
            ("its failed sends", { center.post(name: .airFailedSendsDidChange, object: nil, userInfo: failed) }),
            ("the network", { center.post(name: AirNetworkNotice.didChange, object: nil) }),
            ("the size of the text", { center.post(name: .UIContentSizeCategoryDidChange, object: nil) }),
            ("the marks of this device", { center.post(name: .airLocalStoreDidChange, object: nil) }),
            ("the notifications of chats", { center.post(name: .chatNotificationsDidChange, object: nil) }),
            ("the app becoming active", { center.post(name: .UIApplicationDidBecomeActive, object: nil) }),
            ("the lock screen gone", { center.post(name: .khandaqLockScreenDidHide, object: nil) }),
            ("media shared to it", { center.post(name: SharedMediaHandoff.didChange, object: nil) }),
            ("messages gone at their end", { center.post(name: .octAutoDeleteDidRemoveMessages, object: nil,
                                                         userInfo: gone) }),
            ("our own node as it was", { AirSelfNetwork.update(ownNode) }),
        ]
        for (what, hear) in heard {
            let thrown = try objcException(in: hear)
            XCTAssertNil(thrown, "a conversation whose profile closed read its chat as it heard \(what): "
                             + (thrown?.reason ?? ""))
        }
    }

    func testTheScreenOfAGroupWhoseProfileClosedReadsNothingOfItsChat() throws {
        let ownNode = self.ownNode
        let realmManager = try profile()
        let screen = try groupScreen(in: realmManager)
        let chatId: String = screen.chat.uniqueIdentifier
        realmManager.realm.invalidate()
        XCTAssertTrue(screen.chat.isInvalidated, "the chat of a profile that closed is still valid")

        let center = NotificationCenter.default
        let members: [AnyHashable: Any] = [kOCTGroupPeersUpdatedChatUniqueIdentifierKey: chatId]
        let link: [AnyHashable: Any] = [kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey: chatId]
        let gone: [AnyHashable: Any] = [kOCTAutoDeleteRemovedIdentifiersKey: ["a row of another chat"]]
        let video: [AnyHashable: Any] = ["chatId": chatId]
        let heard: [(String, () -> Void)] = [
            ("our own node", { AirSelfNetwork.update(.relay) }),
            ("the setting of presence", { center.post(name: OnlineSeenNow.didChange, object: nil) }),
            ("its members", { center.post(name: .octGroupPeersUpdated, object: nil, userInfo: members) }),
            ("its link", { center.post(name: .octGroupConnectionStatusChange, object: nil, userInfo: link) }),
            ("the network", { center.post(name: AirNetworkNotice.didChange, object: nil) }),
            ("the size of the text", { center.post(name: .UIContentSizeCategoryDidChange, object: nil) }),
            ("the members hidden here", { center.post(name: .airLocalStoreDidChange, object: AirLocalStore.shared) }),
            ("media shared to it", { center.post(name: SharedMediaHandoff.didChange, object: nil) }),
            ("messages gone at their end", { center.post(name: .octAutoDeleteDidRemoveMessages, object: nil,
                                                         userInfo: gone) }),
            ("a signature of its history", { center.post(name: .octNgcSignedHistoryVerdictStored, object: "") }),
            ("a video made smaller", { center.post(name: VideoPreparationBoard.didChange, object: nil,
                                                   userInfo: video) }),
            ("our own node as it was", { AirSelfNetwork.update(ownNode) }),
        ]
        for (what, hear) in heard {
            let thrown = try objcException(in: hear)
            XCTAssertNil(thrown, "the screen of a group whose profile closed read its chat as it heard \(what): "
                             + (thrown?.reason ?? ""))
        }
    }

    func testATickOfTheVideoPollOfAGroupWhoseProfileClosedReadsNothingOfItsChat() throws {
        let realmManager = try profile()
        let screen = try groupScreen(in: realmManager, groups: ChatReadingGroups())
        try show(screen)
        XCTAssertTrue(screen.incomingVideoPollMayRun, "the group on the screen does not poll its live video")
        realmManager.realm.invalidate()
        XCTAssertTrue(screen.chat.isInvalidated, "the chat of a profile that closed is still valid")

        let ticked = try objcException { screen.pollIncomingVideo() }
        XCTAssertNil(ticked, "a tick of the video poll of a group whose profile closed read its chat: "
                         + (ticked?.reason ?? ""))
        let left = try objcException { [weak self] in self?.takeTheWindowAway() }
        XCTAssertNil(left, "the screen of a group whose profile closed read its chat as it left its window: "
                         + (left?.reason ?? ""))
    }

    // MARK: - Helpers

    /// A profile of the test's own, made from the app's classes (OwnCaptionOrderTests).
    private func profile() throws -> OCTRealmManager {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("chat-after-profile-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        kept.append(realmManager)
        return realmManager
    }

    /// A conversation with Amina, loaded and laid out; the test keeps its managers.
    private func conversation(in realmManager: OCTRealmManager) throws -> ChatPrivateController {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "3C7C", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietManagersGoneConversation()
        kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: chat,
                                           submanagerChats: chats, submanagerObjects: objects,
                                           submanagerFiles: files, submanagerUser: user, delegate: delegate)
        kept.append(screen)
        load(screen)
        return screen
    }

    /// The screen of the group Book club on `groups`, loaded and laid out; the test keeps its managers.
    private func groupScreen(in realmManager: OCTRealmManager,
                             groups: OCTSubmanagerGroupsMock = OCTSubmanagerGroupsMock())
        throws -> ChatGroupController {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 12
        chat.groupName = "Book club"
        chat.groupPeerCount = 2
        realmManager.add(chat)
        let realm: RLMRealm = realmManager.realm
        groups.realm = realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuietGroupAfterItsProfile()
        kept += [groups, objects, friends, chats, user, delegate]
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerGroups: groups,
                                         submanagerObjects: objects, submanagerFriends: friends, submanagerChats: chats,
                                         submanagerUser: user, delegate: delegate)
        kept.append(screen)
        load(screen)
        return screen
    }

    /// Loads and lays out `screen`; what it lets the autorelease pool hold and the work it leaves for the main loop as
    /// it loads go while its chat is still valid.
    private func load(_ screen: UIViewController) {
        autoreleasepool {
            screen.loadViewIfNeeded()
            screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            screen.view.layoutIfNeeded()
        }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
    }

    /// `screen` on a window of the app's scene, as the app shows a chat (GroupVideoPollTests); the main loop runs a
    /// moment.
    private func show(_ screen: UIViewController) throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
    }

    /// The window goes, its root first: UIKit may keep a window it let go, and the screen on it with it.
    private func takeTheWindowAway() {
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
    }

    /// The Objective-C exception `body` throws, nil if none: Realm throws one for an object that is no longer valid.
    /// The app's ExceptionHandling catches it, found at run time as the app's classes are (appClass), so that the test
    /// fails where the run would end.
    private func objcException(in body: @escaping () -> Void) throws -> NSException? {
        typealias TryCatch = @convention(c) (AnyClass, Selector, @convention(block) () -> Void,
                                             @convention(block) (NSException) -> Void) -> Void
        let handling: AnyClass = try XCTUnwrap(NSClassFromString("ExceptionHandling"),
                                               "the app has no ExceptionHandling")
        let selector = NSSelectorFromString("tryWithBlock:catch:")
        let method = try XCTUnwrap(class_getClassMethod(handling, selector),
                                   "ExceptionHandling has no tryWithBlock:catch:")
        var caught: NSException?
        unsafeBitCast(method_getImplementation(method), to: TryCatch.self)(handling, selector, body, { caught = $0 })
        return caught
    }
}

/// The groups manager of the mock profile whose icon of the live video reads the number of the group of its chat, as
/// the app's manager does (OCTSubmanagerGroupsImpl groupLiveVideoIconStateForChat:).
private final class ChatReadingGroups: OCTSubmanagerGroupsMock {
    override func groupLiveVideoIconState(for chat: OCTChat!) -> OCTGroupLiveVideoIconState {
        _ = chat.groupNumber
        return super.groupLiveVideoIconState(for: chat)
    }
}

private final class QuietGroupAfterItsProfile: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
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
