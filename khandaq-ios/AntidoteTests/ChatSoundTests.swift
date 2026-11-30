// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 A chat's own sound (docs/SOUNDS.md, rule 10): a set of its own gives the chat's notification only, No sound silences
 the notification and message_in, the value is kept with the chat as "", a set id or "none", and "Choose sound" lists
 Default, the sets and No sound. Nothing is played aloud: the lists play through a player that only takes notes.
 */
final class ChatSoundTests: XCTestCase {
    private static let setKey = "user-info/sound-set"
    private var storedSet: Any?
    private var directories: [URL] = []
    private var window: UIWindow?
    private let groupKey = "C0FFEE00112233445566778899AABBCCDDEEFF00112233445566778899AABBCC"
    private let aminaKey = "7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71"

    override func setUp() {
        super.setUp()
        storedSet = UserDefaults.standard.object(forKey: ChatSoundTests.setKey)
        UserDefaults.standard.removeObject(forKey: ChatSoundTests.setKey)
    }

    override func tearDown() {
        window?.isHidden = true
        window = nil
        UserDefaults.standard.set(storedSet, forKey: ChatSoundTests.setKey)
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    // MARK: The stored value

    func testTheValueIsEmptyASetIdOrNone() {
        XCTAssertEqual(ChatSound(stored: nil), .standard)
        XCTAssertEqual(ChatSound(stored: ""), .standard)
        XCTAssertEqual(ChatSound(stored: "none"), .noSound)
        for set in SoundSet.allCases {
            XCTAssertEqual(ChatSound(stored: set.rawValue), .set(set))
            XCTAssertEqual(ChatSound.set(set).stored, set.rawValue)
        }
        XCTAssertEqual(ChatSound.standard.stored, "")
        XCTAssertEqual(ChatSound.noSound.stored, "none")
        XCTAssertEqual(ChatSound(stored: "glass"), .standard, "a set a newer version added plays as Default")
    }

    // MARK: The decision

    private func decision(_ event: ChatSoundEvent = .message, global: SoundSet = .drops, sound: ChatSound,
                          _ change: (inout ChatSoundFacts) -> Void = { _ in }) -> ChatSoundDecision {
        var facts = ChatSoundFacts(event: event)
        facts.soundSet = global
        facts.chatSound = sound
        facts.appIsActive = false
        change(&facts)
        return ChatSoundPolicy.decision(for: facts)
    }

    private func openChat(_ facts: inout ChatSoundFacts) {
        facts.appIsActive = true
        facts.chatIsOpen = true
    }

    func testAChatsOwnSetGivesItsNotificationOnly() {
        let notification = decision(global: .wood, sound: .set(.bubbles))
        XCTAssertEqual(notification.sound, .notification)
        XCTAssertEqual(notification.fileName, "khandaq_bubbles_notification.caf")
        XCTAssertEqual(decision(global: .wood, sound: .set(.drops)).fileName, "khandaq_notification.caf")

        XCTAssertEqual(decision(global: .wood, sound: .set(.bubbles), openChat).resourceName, "khandaq_wood_message_in")
        XCTAssertEqual(decision(.sent, global: .wood, sound: .set(.bubbles)).resourceName, "khandaq_wood_message_out")
    }

    func testDefaultPlaysTheGlobalSet() {
        XCTAssertEqual(decision(global: .paper, sound: .standard).fileName, "khandaq_paper_notification.caf")
    }

    func testNoSoundSilencesTheNotificationAndMessageInButShowsIt() {
        let away = decision(global: .clicks, sound: .noSound)
        XCTAssertEqual(away.presentation, .shown)
        XCTAssertNil(away.sound)
        XCTAssertNil(away.fileName)
        XCTAssertFalse(away.movesBurstClock)

        let inOpenChat = decision(global: .clicks, sound: .noSound, openChat)
        XCTAssertNil(inOpenChat.sound, "no message_in")

        XCTAssertEqual(decision(.sent, global: .clicks, sound: .noSound).sound, .messageOut, "our own send keeps its sound")
    }

    func testAMuteStillHidesAChatWithItsOwnSound() {
        let muted = decision(sound: .set(.wood)) { $0.mutedUntil = ChatMute.forever }
        XCTAssertEqual(muted.presentation, .hidden)
        XCTAssertNil(muted.sound)
    }

    // MARK: The store

    func testTheSoundIsKeptWithTheChatAndDefaultKeepsNoRecord() {
        let directory = makeDirectory()
        let store = makeStore(directory)
        XCTAssertEqual(store.chatSound(chatKey: groupKey), "")
        store.setChatSound("wood", chatKey: groupKey)
        store.setChatSound("none", chatKey: aminaKey)
        store.flush()

        let again = makeStore(directory)
        XCTAssertEqual(again.chatSound(chatKey: groupKey), "wood")
        XCTAssertEqual(again.chatSound(chatKey: aminaKey.lowercased()), "none")
        XCTAssertEqual(again.mutedUntil(contactKey: aminaKey), 0, "a sound is not a mute")

        again.setChatSound("", chatKey: groupKey)
        again.setMutedUntil(ChatMute.forever, chatKey: aminaKey, isContact: true)
        again.setChatSound("", chatKey: aminaKey)
        XCTAssertEqual(again.mutedUntil(contactKey: aminaKey), ChatMute.forever, "the mute stays")
        again.setMutedUntil(0, chatKey: aminaKey, isContact: true)
        XCTAssertTrue(again.storedMutedUntils.isEmpty, "the defaults keep no record")
    }

    func testDeletingAContactsChatDropsItsSoundAndKeepsItsMute() throws {
        let store = makeStore(makeDirectory())
        let chat = try contactChat(aminaKey)
        ChatNotifications.setSound(.noSound, for: chat, store: store)
        store.setMutedUntil(ChatMute.forever, chatKey: aminaKey, isContact: true)
        XCTAssertEqual(ChatNotifications.sound(of: chat, store: store), .noSound)
        ChatNotifications.chatWillBeDeleted(chat, store: store)
        XCTAssertEqual(store.chatSound(chatKey: aminaKey), "")
        XCTAssertEqual(store.mutedUntil(contactKey: aminaKey), ChatMute.forever)
    }

    // MARK: The menu

    func testTheMenuHasChooseSoundAndTurnOffOrOnSound() {
        let now = Date()
        let heard = ChatMuteMenu.entries(mutedUntil: 0, sound: .standard, now: now)
        XCTAssertEqual(Array(heard.prefix(2)), [.chooseSound, .soundOff])
        let silent = ChatMuteMenu.entries(mutedUntil: 0, sound: .noSound, now: now)
        XCTAssertEqual(Array(silent.prefix(2)), [.chooseSound, .soundOn])
        let muted = ChatMuteMenu.entries(mutedUntil: ChatMute.forever, sound: .set(.paper), now: now)
        XCTAssertEqual(Array(muted.prefix(3)), [.unmute, .chooseSound, .soundOff])
        XCTAssertEqual(ChatMuteMenu.title(of: .chooseSound), String(localized: "chat_notify_choose_sound"))
        XCTAssertEqual(ChatMuteMenu.title(of: .soundOff), String(localized: "chat_notify_sound_off"))
        XCTAssertEqual(ChatMuteMenu.title(of: .soundOn), String(localized: "chat_notify_sound_on"))
    }

    func testTurnOffAndOnSound() throws {
        let store = makeStore(makeDirectory())
        let group = try groupChat(groupKey)
        ChatMuteMenu.perform(.soundOff, chat: group, groups: nil, store: store, player: NotingPlayer()) { _ in }
        XCTAssertEqual(store.chatSound(chatKey: groupKey), "none")
        XCTAssertEqual(ChatNotifications.state(of: group, store: store), .soundOff)
        ChatMuteMenu.perform(.soundOn, chat: group, groups: nil, store: store, player: NotingPlayer()) { _ in }
        XCTAssertEqual(store.chatSound(chatKey: groupKey), "")
        XCTAssertEqual(ChatNotifications.state(of: group, store: store), .on)
    }

    func testChooseSoundListsDefaultTheSetsAndNoSound() throws {
        UserDefaultsManager().soundSet = .wood
        let store = makeStore(makeDirectory())
        let group = try groupChat(groupKey)
        store.setChatSound("paper", chatKey: groupKey)
        let player = NotingPlayer()
        var presented: [UIViewController] = []
        ChatMuteMenu.perform(.chooseSound, chat: group, groups: nil, store: store, player: player) { presented.append($0) }
        let navigation = try XCTUnwrap(presented.first as? UINavigationController)
        let list = try XCTUnwrap(navigation.viewControllers.first as? AirSoundChoiceController)
        XCTAssertNotNil(list.navigationItem.rightBarButtonItem, "a list presented on its own closes")
        host(navigation)

        XCTAssertEqual(list.title, String(localized: "chat_notify_choose_sound"))
        XCTAssertEqual(list.choices.map { $0.id }, ["", "drops", "clicks", "wood", "paper", "bubbles", "none"])
        XCTAssertEqual(list.choices.first?.title, String(localized: "chat_sound_default_format", SoundSet.wood.localizedName))
        XCTAssertEqual(list.choices.last?.title, String(localized: "chat_sound_none"))
        XCTAssertTrue(list.isMarked("paper"))

        list.pick("bubbles")
        XCTAssertEqual(store.chatSound(chatKey: groupKey), "bubbles")
        XCTAssertEqual(player.previews, [.bubbles])

        list.pick("")
        XCTAssertEqual(store.chatSound(chatKey: groupKey), "")
        XCTAssertEqual(player.previews, [.bubbles, .wood], "Default plays the global set")

        let stopsBefore = player.stops
        list.pick("none")
        XCTAssertEqual(store.chatSound(chatKey: groupKey), "none")
        XCTAssertEqual(player.previews, [.bubbles, .wood], "No sound plays nothing")
        XCTAssertEqual(player.stops, stopsBefore + 1, "and stops a preview that still plays")
    }

    func testTheDossierSaysSoundOff() {
        XCTAssertEqual(ChatNotifications.state(mutedUntil: 0, sound: .noSound, now: Date()), .soundOff)
        XCTAssertEqual(ChatNotifications.state(mutedUntil: ChatMute.forever, sound: .noSound, now: Date()), .muted,
                       "a mute says more")
        XCTAssertEqual(ChatNotifications.state(mutedUntil: 0, sound: .set(.wood), now: Date()), .on)
        XCTAssertEqual(ChatNotifications.valueText(.soundOff, now: Date()), String(localized: "chat_notify_value_sound_off"))
    }

    func testTheWordsAreTranslated() {
        assertTranslated(["chat_notify_choose_sound", "chat_notify_sound_off", "chat_notify_sound_on",
                          "chat_sound_default_format", "chat_sound_none", "chat_notify_value_sound_off"])
    }

    // MARK: Helpers

    private func makeDirectory() -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("chat-sound-" + UUID().uuidString, isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        directories.append(url)
        return url
    }

    private func makeStore(_ directory: URL) -> AirLocalStore {
        let store = AirLocalStore(sealing: ChatSoundPlainSealing())
        store.attach(directory: directory)
        return store
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    private func groupChat(_ id: String) throws -> OCTChat {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.uniqueIdentifier = UUID().uuidString
        chat.isGroup = true
        chat.groupChatIdHex = id
        return chat
    }

    /// A contact's chat outside any Realm, with the contact in it.
    private func contactChat(_ publicKey: String) throws -> OCTChat {
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = publicKey
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.uniqueIdentifier = UUID().uuidString
        chat.friends.add(friend)
        return chat
    }

    private func host(_ controller: UIViewController) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 800))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        self.window = window
    }
}

/// Keeps the sealed part as it is, so that a test needs no keychain.
private struct ChatSoundPlainSealing: AirSealing {
    func seal(_ data: Data, keyId: String) -> Data? {
        return data
    }

    func open(_ data: Data, keyId: String) -> AirUnsealed {
        return .opened(data)
    }
}
