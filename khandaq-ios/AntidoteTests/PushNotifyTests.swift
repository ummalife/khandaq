// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UserNotifications
import XCTest
@testable import Antidote

/**
 The push extension's side of docs/SOUNDS.md, rule 14: the record the app shares with it in the keychain (the global
 set and the chats whose sound or muted_until is not the default, by the hash the app files them under), the decision
 it makes from that record, and the passive notification with no sound for a muted chat. Nothing here reads or writes
 the keychain: the record is handed over as the extension would read it.
 */
final class PushNotifyTests: XCTestCase {
    private let groupKey = "C0FFEE00112233445566778899AABBCCDDEEFF00112233445566778899AABBCC"
    private let aminaKey = "7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71"
    private let now = Date(timeIntervalSince1970: 1_796_000_000)
    private var directories: [URL] = []
    private var defaults: UserDefaults!
    private var defaultsName = ""

    override func setUp() {
        super.setUp()
        defaultsName = "push-notify-tests-" + UUID().uuidString
        defaults = UserDefaults(suiteName: defaultsName)
    }

    override func tearDown() {
        defaults.removePersistentDomain(forName: defaultsName)
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    // MARK: The record

    func testTheRecordKeysChatsAsTheAppFilesThem() {
        XCTAssertEqual(PushNotifyRecord.key(of: groupKey), AirLocalStore.hashedKey(groupKey))
        XCTAssertEqual(PushNotifyRecord.key(of: groupKey.lowercased()), PushNotifyRecord.key(of: groupKey))
        XCTAssertEqual(PushNotifyRecord.key(of: aminaKey).count, 32)
        XCTAssertFalse(PushNotifyRecord.key(of: aminaKey).contains(aminaKey.prefix(8)), "no key in the clear")
    }

    func testTheAppWritesTheGlobalSetAndTheChatsThatAreNotDefault() throws {
        let store = makeStore()
        store.setMutedUntil(1_796_003_600, chatKey: groupKey, isContact: false)
        store.setChatSound("none", chatKey: aminaKey)
        store.setChatSound("wood", chatKey: "0B1C2D3E4F5061728394A5B6C7D8E9F00112233445566778899AABBCCDDEEFF0")
        store.setChatSound("", chatKey: "0B1C2D3E4F5061728394A5B6C7D8E9F00112233445566778899AABBCCDDEEFF0")

        let record = ChatNotifications.pushRecord(store: store, soundSet: .paper)
        XCTAssertEqual(record.soundSet, "paper")
        XCTAssertEqual(record.chats.count, 2, "a chat back to the defaults is left out")
        XCTAssertEqual(record.chat(groupKey), PushNotifyRecord.Chat(mutedUntil: 1_796_003_600, sound: nil))
        XCTAssertEqual(record.chat(aminaKey.lowercased())?.sound, "none")

        // What the extension reads back is what the app wrote.
        let data = try JSONEncoder().encode(record)
        let json = String(decoding: data, as: UTF8.self)
        XCTAssertFalse(json.contains(groupKey) || json.contains(aminaKey), json)
        XCTAssertEqual(try JSONDecoder().decode(PushNotifyRecord.self, from: data), record)
    }

    func testTheChatIsKnownOnlyFromAnOpenedPreview() {
        let group: [AnyHashable: Any] = ["khq_gid": groupKey.lowercased(), "sender_pubkey": aminaKey]
        XCTAssertEqual(PushSound.chatKey(of: group, previewOpened: true), groupKey)
        XCTAssertEqual(PushSound.chatKey(of: ["sender_pubkey": aminaKey.lowercased()], previewOpened: true), aminaKey)
        XCTAssertNil(PushSound.chatKey(of: group, previewOpened: false), "a wake alone does not tell the chat")
        XCTAssertNil(PushSound.chatKey(of: [:], previewOpened: true))
    }

    // MARK: The decision

    private func record(set: String = "drops", _ chats: [String: PushNotifyRecord.Chat] = [:]) -> PushNotifyRecord {
        var byHash: [String: PushNotifyRecord.Chat] = [:]
        for (key, chat) in chats {
            byHash[PushNotifyRecord.key(of: key)] = chat
        }
        return PushNotifyRecord(soundSet: set, chats: byHash)
    }

    private func pushDecision(chat: String?, _ record: PushNotifyRecord?, eventKey: String? = "m:1",
                              at moment: Date? = nil) -> ChatSoundDecision {
        return ChatSoundPolicy.decision(for: PushSound.facts(eventKey: eventKey, chatKey: chat, record: record, inCall: false,
                                                             lastChatSoundAt: nil, now: moment ?? now))
    }

    func testThePushRingsWithTheGlobalSetElseDrops() {
        XCTAssertEqual(pushDecision(chat: aminaKey, record(set: "bubbles")).fileName, "khandaq_bubbles_notification.caf")
        XCTAssertEqual(pushDecision(chat: aminaKey, nil).fileName, "khandaq_notification.caf", "no record yet")
        XCTAssertEqual(pushDecision(chat: aminaKey, record(set: "glass")).fileName, "khandaq_notification.caf", "unknown id")
    }

    func testAChatsOwnSetOrNoSoundComesFromTheRecord() {
        let shared = record(set: "wood", [groupKey: .init(mutedUntil: nil, sound: "clicks"), aminaKey: .init(mutedUntil: 0, sound: "none")])
        XCTAssertEqual(pushDecision(chat: groupKey, shared).fileName, "khandaq_clicks_notification.caf")
        let silent = pushDecision(chat: aminaKey, shared)
        XCTAssertEqual(silent.presentation, .shown)
        XCTAssertNil(silent.sound)
        XCTAssertEqual(pushDecision(chat: nil, shared).fileName, "khandaq_wood_notification.caf", "the chat unknown")
    }

    func testAMutedChatsPushIsPassiveUntilItsTimeRunsOut() {
        let until: Int64 = 1_796_003_600
        let shared = record([groupKey: .init(mutedUntil: until, sound: "wood")])
        let muted = pushDecision(chat: groupKey, shared)
        XCTAssertEqual(muted.presentation, .passive)
        XCTAssertNil(muted.sound)
        XCTAssertEqual(pushDecision(chat: groupKey, shared, at: Date(timeIntervalSince1970: TimeInterval(until))).presentation, .shown)
        XCTAssertEqual(pushDecision(chat: groupKey, record([groupKey: .init(mutedUntil: ChatMute.forever, sound: nil)])).presentation,
                       .passive)
        XCTAssertEqual(pushDecision(chat: groupKey, shared, eventKey: "r:1").presentation, .passive, "a reaction too")
    }

    func testOnlyThePushExtensionMakesAMutedChatPassive() {
        var facts = ChatSoundFacts(event: .message)
        facts.mutedUntil = ChatMute.forever
        XCTAssertEqual(ChatSoundPolicy.decision(for: facts).presentation, .hidden)
        facts.inPushExtension = true
        XCTAssertEqual(ChatSoundPolicy.decision(for: facts).presentation, .passive)
    }

    // MARK: The notification

    private func content(sound: UNNotificationSound? = UNNotificationSound.default(), eventKey: String = "m:1") -> UNMutableNotificationContent {
        let content = UNMutableNotificationContent()
        content.title = "Amina"
        content.body = "Salam"
        content.sound = sound
        content.userInfo = ["khq_ev": eventKey]
        return content
    }

    func testAMutedChatsPushHasNoSoundIsPassiveAndMarked() {
        let push = content()
        let shared = record([aminaKey: .init(mutedUntil: 1_796_003_600, sound: nil)])
        PushSound.apply(to: push, chatKey: aminaKey, record: shared, inCall: false, now: now, defaults: defaults)
        XCTAssertNil(push.sound)
        XCTAssertEqual(push.interruptionLevel, .passive)
        XCTAssertNotNil(push.userInfo[PushSound.mutedMarkKey])
        XCTAssertNil(defaults.object(forKey: PushSound.lastSoundKey), "a muted chat does not move the burst clock")
    }

    func testAPushThatRingsNamesTheFileOfTheDecision() {
        let push = content()
        let decision = PushSound.apply(to: push, chatKey: aminaKey, record: record(set: "paper"), inCall: false, now: now,
                                       defaults: defaults)
        XCTAssertEqual(decision.fileName, "khandaq_paper_notification.caf")
        XCTAssertNotNil(push.sound)
        XCTAssertNotEqual(push.sound, UNNotificationSound.default(), "the app's file, not the relay's default")
        XCTAssertEqual(push.interruptionLevel, .active)
        XCTAssertNil(push.userInfo[PushSound.mutedMarkKey])
        XCTAssertEqual(defaults.object(forKey: PushSound.lastSoundKey) as? Date, now)

        // Within the burst limit the next one is silent, and a push the relay sent silent stays silent.
        let next = content()
        PushSound.apply(to: next, chatKey: aminaKey, record: record(set: "paper"), inCall: false, now: now.addingTimeInterval(1),
                        defaults: defaults)
        XCTAssertNil(next.sound)
        let quiet = content(sound: nil)
        PushSound.apply(to: quiet, chatKey: aminaKey, record: record(set: "paper"), inCall: false, now: now.addingTimeInterval(60),
                        defaults: defaults)
        XCTAssertNil(quiet.sound)
    }

    func testTheAppRemovesOnlyTheMarkedPushes() {
        let delivered: [(identifier: String, userInfo: [AnyHashable: Any])] = [
            ("a", [PushSound.mutedMarkKey: 1]),
            ("b", ["khq_ev": "m:1"]),
            ("c", [PushSound.mutedMarkKey: 1, "khq_gid": groupKey]),
        ]
        XCTAssertEqual(PushSound.mutedIdentifiers(delivered), ["a", "c"])
    }

    func testEverySetsNotificationIsInThePushExtension() throws {
        let plugins = try XCTUnwrap(Bundle.main.builtInPlugInsURL)
        let appex = plugins.appendingPathComponent("pushextension.appex", isDirectory: true)
        let bundle = try XCTUnwrap(Bundle(url: appex))
        for set in SoundSet.allCases {
            let name = KhandaqSound.notification.resourceName(in: set)
            XCTAssertNotNil(bundle.url(forResource: name, withExtension: KhandaqSound.fileExtension), "\(name) in \(appex.lastPathComponent)")
        }
    }

    // MARK: Helpers

    private func makeStore() -> AirLocalStore {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("push-notify-" + UUID().uuidString, isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        directories.append(url)
        let store = AirLocalStore(sealing: PushNotifyPlainSealing())
        store.attach(directory: url)
        return store
    }
}

/// Keeps the sealed part as it is, so that a test needs no keychain.
private struct PushNotifyPlainSealing: AirSealing {
    func seal(_ data: Data, keyId: String) -> Data? {
        return data
    }

    func open(_ data: Data, keyId: String) -> AirUnsealed {
        return .opened(data)
    }
}
