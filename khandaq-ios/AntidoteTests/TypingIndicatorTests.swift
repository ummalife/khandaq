// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 Task 28 (owner, 07.12.2026): "typing" between two people, both ways, on the conversation as the app shows it.
 Sending: the field on screen tells the person while text is typed and the switch (Settings > Privacy > Show that I'm
 typing) is on, and says "not typing" at once when the field empties, a message goes or the chat closes; never from
 Saved Messages. Receiving: toxcore's callback reaches the line under the name in the title and the line of the list,
 and a person who goes offline while typing types no more. objcTox and Realm objects are of the app's copy of their
 classes (OwnCaptionOrderTests).
 */
final class TypingIndicatorTests: XCTestCase {
    private static let switchKey = "user-info/send-typing-indicator"
    private static let aminaKey = String(repeating: "7A1F", count: 16)
    private static let aminaNumber: OCTToxFriendNumber = 3

    private let screens = HeaderScreens()
    private var kept: [AnyObject] = []
    private var ownNode: AirNetworkState = .connecting
    private var storedSwitch: Any?

    override func setUp() {
        super.setUp()
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
        storedSwitch = UserDefaults.standard.object(forKey: TypingIndicatorTests.switchKey)
        // On until the person turns it off.
        UserDefaults.standard.removeObject(forKey: TypingIndicatorTests.switchKey)
    }

    override func tearDown() {
        // Our own node back while the screens still have their submanagers, then the screens go.
        AirSelfNetwork.update(ownNode)
        screens.close()
        kept = []
        if let stored = storedSwitch {
            UserDefaults.standard.set(stored, forKey: TypingIndicatorTests.switchKey)
        }
        else {
            UserDefaults.standard.removeObject(forKey: TypingIndicatorTests.switchKey)
        }
        super.tearDown()
    }

    // MARK: - Sending

    func testTheFieldOnScreenTellsThePersonWhileTextIsTypedAndStopsAtOnceWhenItEmpties() throws {
        let chat = try openChat()
        let field = try self.field(of: chat.screen)

        type("Sa", into: field)
        XCTAssertEqual(chat.chats.told.last, true, "typing in the field of the conversation told the person nothing")
        XCTAssertFalse(chat.chats.told.contains(false))

        erase(field)
        XCTAssertEqual(field.text, "")
        XCTAssertEqual(chat.chats.told.last, false,
                       "an emptied field still says typing: \(chat.chats.told) (it said so again, and stopped 4 s later)")

        type("S", into: field)
        XCTAssertEqual(chat.chats.told.last, true, "typing again after the field emptied told nothing")
    }

    func testSendingAMessageOrLeavingTheChatSaysNotTyping() throws {
        let chat = try openChat()
        let field = try self.field(of: chat.screen)

        type("Salam", into: field)
        XCTAssertEqual(chat.chats.told.last, true)
        let send = try XCTUnwrap(view(in: chat.screen.view, "air.chat.send") as? UIControl, "no send button")
        send.sendActions(for: .touchUpInside)
        waitUntil("the field emptied after the send") { field.text.isEmpty }
        XCTAssertEqual(chat.chats.told.last, false, "a message went and the person still reads typing")

        type("And", into: field)
        XCTAssertEqual(chat.chats.told.last, true)
        let navigation = try XCTUnwrap(chat.screen.navigationController)
        navigation.popViewController(animated: false)
        settle(0.2)
        XCTAssertEqual(chat.chats.told.last, false, "the chat closed and the person still reads typing")
    }

    func testWithTheSwitchOffTheFieldTellsNothing() throws {
        UserDefaultsManager().sendTypingIndicator = false
        let chat = try openChat()
        let field = try self.field(of: chat.screen)

        type("Salam", into: field)
        erase(field)
        type("S", into: field)
        XCTAssertFalse(chat.chats.told.contains(true), "typing went with the switch off: \(chat.chats.told)")
    }

    func testSavedMessagesTellsNobody() throws {
        let chat = try openChat(saved: true)
        let field = try self.field(of: chat.screen)

        type("A note", into: field)
        erase(field)
        type("Another", into: field)
        let navigation = try XCTUnwrap(chat.screen.navigationController)
        navigation.popViewController(animated: false)
        settle(0.2)
        // objcTox takes friend number 0 for a chat without a friend: anything said here reaches the first contact.
        XCTAssertEqual(chat.chats.told, [], "Saved Messages told a contact of our typing")
    }

    // MARK: - Receiving

    func testToxcoresTypingReachesTheTitleOfTheOpenChatAndTheListLine() throws {
        let chat = try openChat()
        let world = try friendsWorld(for: chat)
        let title = try titleView(of: chat.screen)
        XCTAssertEqual(title.presence, String(localized: "air_reach_live"))

        typingArrives(true, in: world)
        waitUntil("the title said typing") { title.presence == String(localized: "air_presence_typing") }
        XCTAssertTrue(world.friend.isTyping)
        XCTAssertEqual(ChatListContent.preview(in: chat.chat, friend: world.friend),
                       ChatListContent.Preview(text: String(localized: "chat_is_typing_text"), kind: .typing))

        typingArrives(false, in: world)
        waitUntil("the title said online again") { title.presence == String(localized: "air_reach_live") }
        XCTAssertFalse(world.friend.isTyping)
        XCTAssertNotEqual(ChatListContent.preview(in: chat.chat, friend: world.friend).kind, .typing)
    }

    func testAChatOpenedWhileThePersonTypesSaysItAtOnce() throws {
        let chat = try openChat(typing: true)
        settle(0.1)
        XCTAssertEqual(try titleView(of: chat.screen).presence, String(localized: "air_presence_typing"))
    }

    func testAPersonWhoGoesOfflineWhileTypingTypesNoMoreInTheTitleOrTheList() throws {
        let chat = try openChat()
        let world = try friendsWorld(for: chat)
        let title = try titleView(of: chat.screen)
        typingArrives(true, in: world)
        waitUntil("the title said typing") { title.presence == String(localized: "air_presence_typing") }

        // toxcore says nothing of typing when the link goes: no "not typing" comes until the person is back.
        world.friends.friendConnectionChanged(tox: world.tox, status: OCTToxConnectionStatus.none,
                                              friendNumber: TypingIndicatorTests.aminaNumber)
        drainMainQueue()
        waitUntil("the title left typing") { title.presence != String(localized: "air_presence_typing") }
        XCTAssertFalse(world.friend.isConnected)
        XCTAssertFalse(world.friend.isTyping, "a person offline is still typing")
        XCTAssertNotEqual(ChatListContent.preview(in: chat.chat, friend: world.friend).kind, .typing,
                          "the list says an offline person is typing")
    }

    // MARK: - Helpers

    private struct OpenChat {
        let screen: ChatPrivateController
        let chat: OCTChat
        let chats: TypingChats
        let realmManager: OCTRealmManager
        let friend: OCTFriend?
    }

    private struct FriendsWorld {
        let friends: OCTSubmanagerFriendsImpl
        let tox: TypingTox
        let friend: OCTFriend
    }

    /// A conversation with Amina (online, friend number 3) or Saved Messages, over the list, as the app shows it.
    private func openChat(saved: Bool = false, typing: Bool = false) throws -> OpenChat {
        let realmManager = try screens.profile()
        let chat: OCTChat
        var person: OCTFriend?
        if saved {
            chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.isSavedMessages = true
            realmManager.add(chat)
        }
        else {
            let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            friend.nickname = "Amina"
            friend.publicKey = TypingIndicatorTests.aminaKey
            friend.capabilities2 = ""
            friend.friendNumber = TypingIndicatorTests.aminaNumber
            friend.connectionStatus = .UDP
            friend.isConnected = true
            friend.isTyping = typing
            realmManager.add(friend)
            chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
            person = friend
        }
        let realm: RLMRealm = realmManager.realm
        let chats = TypingChats(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = PersonScreenRecorder()
        screens.kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: screens.theme(.unspecified), chat: chat, submanagerChats: chats,
                                           submanagerObjects: objects, submanagerFiles: files, submanagerUser: user,
                                           delegate: delegate)
        try screens.show(screen, over: "Chats")
        settle(0.3)
        return OpenChat(screen: screen, chat: chat, chats: chats, realmManager: realmManager, friend: person)
    }

    /// objcTox's friends submanager on the profile of the open chat, hearing toxcore through a stand-in for OCTTox.
    private func friendsWorld(for chat: OpenChat) throws -> FriendsWorld {
        let friend = try XCTUnwrap(chat.friend)
        let tox = TypingTox()
        tox.keys[TypingIndicatorTests.aminaNumber] = TypingIndicatorTests.aminaKey
        let profile = TypingProfile(tox: tox, realmManager: chat.realmManager)
        let friends = try GroupTestBed.appClass("OCTSubmanagerFriendsImpl", as: OCTSubmanagerFriendsImpl.Type.self).init()
        // The data source and the delegate are weak: the test keeps them.
        friends.setValue(profile, forKey: "dataSource")
        tox.delegate = friends
        kept += [tox, profile, friends]
        return FriendsWorld(friends: friends, tox: tox, friend: friend)
    }

    /// toxcore's friend_typing for Amina, as toxcore calls it, with the OCTTox as its user data.
    private func typingArrives(_ typing: Bool, in world: FriendsWorld) {
        friendTypingCallback(nil, UInt32(TypingIndicatorTests.aminaNumber), typing, Unmanaged.passUnretained(world.tox).toOpaque())
        drainMainQueue()
    }

    private func field(of screen: UIViewController) throws -> UITextView {
        return try XCTUnwrap(view(in: screen.view, "air.chat.field") as? UITextView, "the conversation has no field")
    }

    private func titleView(of screen: UIViewController) throws -> ChatPrivateTitleView {
        return try XCTUnwrap(screen.navigationItem.leftBarButtonItems?.compactMap { $0.customView as? ChatPrivateTitleView }.first,
                             "the header has no title view")
    }

    /// Each letter as the keyboard puts it: the text changes, then the field's delegate hears it.
    private func type(_ text: String, into field: UITextView) {
        for letter in text {
            field.text = (field.text ?? "") + String(letter)
            field.delegate?.textViewDidChange?(field)
        }
    }

    /// Backspace until nothing is left, each press heard by the field's delegate.
    private func erase(_ field: UITextView) {
        while let text = field.text, !text.isEmpty {
            field.text = String(text.dropLast())
            field.delegate?.textViewDidChange?(field)
        }
    }

    private func view(in root: UIView?, _ identifier: String) -> UIView? {
        guard let root = root else {
            return nil
        }
        if root.accessibilityIdentifier == identifier {
            return root
        }
        return root.subviews.lazy.compactMap { self.view(in: $0, identifier) }.first
    }

    private func drainMainQueue() {
        let drained = expectation(description: "the main queue drained")
        DispatchQueue.main.async {
            drained.fulfill()
        }
        wait(for: [drained], timeout: 10)
    }

    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }

    /// Lets the main loop run until `condition` holds; the bound is only for a state that never comes.
    private func waitUntil(_ what: String, within seconds: TimeInterval = 5, _ condition: () -> Bool,
                           file: StaticString = #file, line: UInt = #line) {
        let bound = Date().addingTimeInterval(seconds)
        while !condition(), Date() < bound {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertTrue(condition(), "never: \(what)", file: file, line: line)
    }
}

// MARK: - Stand-ins

/// The chats of the mock profile, keeping what the field tells objcTox of our typing, in order.
private final class TypingChats: OCTSubmanagerChatsMock {
    private(set) var told: [Bool] = []

    override func setIsTyping(_ isTyping: Bool, in chat: OCTChat!) throws {
        told.append(isTyping)
    }
}

/// Stands in for OCTTox where objcTox's friends submanager hears toxcore of a contact: their key by friend number and
/// when they were last online.
private final class TypingTox: NSObject {
    @objc weak var delegate: AnyObject?
    var keys: [OCTToxFriendNumber: String] = [:]

    @objc(publicKeyFromFriendNumber:error:)
    func key(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return keys[friendNumber]
    }

    @objc(friendGetLastOnlineWithFriendNumber:error:)
    func lastOnline(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> Date? {
        return Date()
    }
}

/// What the friends submanager asks its manager for (OCTSubmanagerDataSource): the stand-in for Tox and the profile's
/// Realm, nothing else of a manager.
private final class TypingProfile: NSObject {
    private let tox: NSObject
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: NSObject, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return false
    }

    @objc func managerSaveTox() {
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return false
    }

    @objc func managerGetChats() -> NSObject? {
        return nil
    }
}
