// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UserNotifications
import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 68): the push preview of a group with topics, end to end as
 the push extension takes it (NotificationService.didReceive): a wake the sender's half seals for this device, opened by
 PushPreviewPresenter and decided by PushSound on what it put into the notification. A preview of a topic names its
 group, then the topic by `tt`, else Unnamed topic, since the extension opens no profile; one without `tid` is General's
 and names its group alone. It goes in the thread of its place and names its topic for the app, which opens that place
 on a tap and takes the notification away with the place's own. The mute of its topic holds it back as the group's mute
 does. Nothing is read from the keychain the extension shares with the app: the keys and the record are handed over.
 */
final class ForumTopicPushTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed
    private static let sender = String(repeating: "7E5A", count: 16)
    private static let masterKeyHex = String(repeating: "0F1E", count: 16)
    private static let author = String(repeating: "A1", count: 32)

    private let now = Date(timeIntervalSince1970: 1_796_000_000)
    private var directories: [URL] = []

    override func tearDown() {
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    // MARK: - The title (rules 63 and 68)

    /// The vectors' cases of the receiver: a preview of a topic names its group, then the topic by `tt`, else Unnamed
    /// topic in the language of the app, as the vectors word it; a title held for the topic is no matter here, as the
    /// extension holds none. One without `tid` names its group alone. No text names both, No sender name and Off
    /// neither; the name this device gives the group comes first; a preview whose group has no name names no place.
    func testAPreviewOfATopicIsTitledByItsGroupThenItsTopic() throws {
        let vectors = try AppearanceCascadeTests.json("tools/topics/topic_vectors.json")
        let constants = try XCTUnwrap(vectors["constants"] as? [String: Any])
        XCTAssertEqual(constants["gid"] as? String, Bed.group)
        let unnamed = try XCTUnwrap(constants["unnamed"] as? [String: String])
        let cases = try XCTUnwrap(vectors["push"] as? [[String: Any]]).filter { $0["fields"] != nil }
        XCTAssertEqual(cases.count, 4)
        for one in cases {
            let id = try XCTUnwrap(one["id"] as? String)
            let fields = try XCTUnwrap(one["fields"] as? [String: Any], id)
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            let carried = fields["tt"] as? String
            let shown = try deliver(try wake(topic: fields["tid"] as? String, title: carried)).content
            if one["heldHere"] is String {
                XCTAssertEqual(shown.title, ForumTopicPushTests.titled("Book club", carried),
                               id + ": the extension holds no title")
            }
            else {
                XCTAssertEqual(shown.title, ForumTopicPushTests.titled("Book club", expect["topicTitle"] as? String),
                               id)
            }
        }
        XCTAssertEqual(unnamed.count, 4)
        for (language, word) in unnamed {
            let shown = try deliver(try wake(topic: Bed.lessons, title: nil), language: language).content
            XCTAssertEqual(shown.title, ForumTopicPushTests.titled("Book club", word), language)
        }

        let lessons = try wake(topic: Bed.lessons, title: "Lessons")
        let both = ForumTopicPushTests.titled("Book club", "Lessons")
        let normal = try deliver(lessons).content
        XCTAssertEqual(normal.title, both)
        XCTAssertEqual(normal.body, "\u{2068}Writer\u{2069}: Salam", "the body as before")
        let noText = try deliver(lessons, level: .noText).content
        XCTAssertEqual(noText.title, both, "No text names both")
        XCTAssertEqual(noText.body, PushPreviewText.strings("en").newMessage)
        XCTAssertEqual(try deliver(lessons, level: .noSender).content.title, "Khandaq", "No sender name names neither")
        XCTAssertEqual(try deliver(lessons, level: .off).content.title, "Khandaq", "Off names neither")
        let names = PushNamesRecord(contacts: [:], groups: [PushNotifyRecord.key(of: Bed.group): "Our circle"])
        XCTAssertEqual(try deliver(lessons, names: names).content.title,
                       ForumTopicPushTests.titled("Our circle", "Lessons"),
                       "the name this device gives the group first")
        XCTAssertEqual(try deliver(try wake(topic: Bed.lessons, title: "Lessons", group: nil)).content.title, "Khandaq",
                       "a group with no name names no place")
    }

    // MARK: - The thread and the place (rules 61, 65 and 68)

    /// A preview of a topic goes in the thread of its place, the group's chat id, "#" and the topic, and names the
    /// topic in `khq_tid`; General's goes in the group's thread, as before, and names none, whatever the wake carried.
    /// The app reads the place of each as the extension left it: opening a topic takes away its own pushes, General
    /// its own, the feed every place's.
    func testAPreviewOfATopicIsInTheThreadOfItsPlaceAndNamesItsTopic() throws {
        let lessons = try deliver(try wake(topic: Bed.lessons, title: "Lessons")).content
        XCTAssertEqual(lessons.threadIdentifier, Bed.group + "#" + Bed.lessons)
        XCTAssertEqual(lessons.userInfo[PushPreviewPresenter.topicKey] as? String, Bed.lessons)
        XCTAssertEqual(lessons.userInfo["khq_gid"] as? String, Bed.group)
        let news = try deliver(try wake(topic: Bed.news, title: nil)).content
        XCTAssertEqual(news.threadIdentifier, Bed.group + "#" + Bed.news)
        XCTAssertEqual(news.userInfo[PushPreviewPresenter.topicKey] as? String, Bed.news)
        var carried = try wake(topic: nil, title: nil)
        carried[PushPreviewPresenter.topicKey] = Bed.lessons
        let general = try deliver(carried).content
        XCTAssertEqual(general.threadIdentifier, Bed.group, "General's thread is the group's, as before")
        XCTAssertNil(general.userInfo[PushPreviewPresenter.topicKey], "a topic the wake carried outside its preview")

        let delivered: [(identifier: String, userInfo: [AnyHashable: Any])] = [
            ("lessons", lessons.userInfo), ("news", news.userInfo), ("general", general.userInfo),
        ]
        func taken(_ place: ForumTopicPlace) -> [String] {
            return ForumTopicNotify.taken(by: place, from: delivered, chatId: "chat-1", groupId: Bed.group, open: nil)
        }
        XCTAssertEqual(taken(.topic(Bed.lessons)), ["lessons"])
        XCTAssertEqual(taken(.topic(Bed.news)), ["news"])
        XCTAssertEqual(taken(.general), ["general"])
        XCTAssertEqual(taken(.feed), ["lessons", "news", "general"])
    }

    // MARK: - The mute of a topic (rule 68)

    /// The mute of a topic the app keeps (AirLocalStore), copied into the record the extension reads, holds back a
    /// preview of the topic as the group's mute holds back every preview of the group: no sound, passive, marked for
    /// the app to take away; a mention and a reaction too, as the mention gets through when its message comes. It
    /// holds back no preview of another topic, of General or of the same topic of another group; it ends at its time,
    /// and the longer of the two mutes holds.
    func testTheMuteOfATopicHoldsBackItsPreviewsAsTheGroupsMuteDoes() throws {
        let store = makeStore()
        let until = Int64(now.timeIntervalSince1970) + 3_600
        store.setTopicMutedUntil(until, groupKey: Bed.group, topic: Bed.lessons)
        store.setTopicMutedUntil(ChatMute.forever, groupKey: Bed.otherGroup, topic: Bed.news)
        let lessons = try wake(topic: Bed.lessons, title: "Lessons")
        let wakes = try [lessons, wake(topic: Bed.news, title: "News"), wake(topic: nil, title: nil),
                         wake(topic: Bed.lessons, title: "Lessons", extra: ["m": 1]),
                         wake("reaction", topic: Bed.lessons, title: "Lessons")]
        func held(at moment: Date? = nil) throws -> [Bool] {
            let record = ChatNotifications.pushRecord(store: store, soundSet: .paper)
            return try wakes.map { userInfo -> Bool in
                let (content, decision) = try deliver(userInfo, record: record, at: moment)
                let heldBack = decision.presentation != .shown
                XCTAssertEqual(content.interruptionLevel == .passive, heldBack)
                XCTAssertEqual(content.userInfo[PushSound.mutedMarkKey] != nil, heldBack)
                if heldBack {
                    XCTAssertNil(content.sound)
                }
                return heldBack
            }
        }

        XCTAssertEqual(try held(), [true, false, false, true, true], "Lessons, News, General, a mention, a reaction")
        let ofLessons = try deliver(lessons).content.userInfo
        let place = try XCTUnwrap(PushSound.placeKey(of: ofLessons,
                                                     chatKey: PushSound.chatKey(of: ofLessons, previewOpened: true)))
        XCTAssertEqual(place, Bed.group + "#" + Bed.lessons)
        XCTAssertEqual(ChatNotifications.pushRecord(store: store, soundSet: .paper).chat(place)?.mutedUntil, until)
        XCTAssertNil(PushSound.placeKey(of: ofLessons, chatKey: nil), "a preview that did not open")
        XCTAssertNil(PushSound.placeKey(of: ofLessons, chatKey: Bed.otherGroup), "the chat of another group")
        let ofGeneral = try deliver(try wake(topic: nil, title: nil)).content.userInfo
        XCTAssertNil(PushSound.placeKey(of: ofGeneral, chatKey: Bed.group), "General's")
        let odd: [AnyHashable: Any] = ["khq_gid": Bed.group, PushPreviewPresenter.topicKey: "lessons"]
        XCTAssertNil(PushSound.placeKey(of: odd, chatKey: Bed.group), "a topic that is no topic id")
        XCTAssertEqual(try held(at: Date(timeIntervalSince1970: TimeInterval(until))),
                       [false, false, false, false, false], "the mute of the topic ran out")

        store.setMutedUntil(until - 1_800, chatKey: Bed.group, isContact: false)
        XCTAssertEqual(try held(), [true, true, true, true, true], "the group's mute holds every place")
        XCTAssertEqual(try held(at: Date(timeIntervalSince1970: TimeInterval(until - 900))),
                       [true, false, false, true, true], "the topic's holds on after the group's")
        store.setMutedUntil(ChatMute.forever, chatKey: Bed.group, isContact: false)
        XCTAssertEqual(try held(at: Date(timeIntervalSince1970: TimeInterval(until))),
                       [true, true, true, true, true], "the group's holds on after the topic's")
        store.setTopicMutedUntil(0, groupKey: Bed.group, topic: Bed.lessons)
        XCTAssertEqual(try held(), [true, true, true, true, true], "the group's mute for good holds every place")
        store.setMutedUntil(0, chatKey: Bed.group, isContact: false)
        XCTAssertEqual(try held(), [false, false, false, false, false], "nothing muted")
    }

    // MARK: - A tap (rule 64)

    /// A tap on the push of a topic opens that topic over the list of topics, on General's push General, on either the
    /// feed alone with Show as messages on; a group without topics opens as before. The app reads the topic the
    /// extension left in the notification, one that is no topic id standing for General, and the session opens the
    /// group of a push so.
    func testATapOnAPushOpensThePlaceOfItsPreview() throws {
        let bed = try makeBed("push-tap")
        let groups = OCTSubmanagerGroupsMock()
        let defaults = PushTapKeyValues()
        let chat = bed.chat
        let chatId: String = chat.uniqueIdentifier
        let lessons = try deliver(try wake(topic: Bed.lessons, title: "Lessons")).content.userInfo
        let general = try deliver(try wake(topic: nil, title: nil)).content.userInfo
        func opens(_ userInfo: [AnyHashable: Any]) -> [ForumTopicPlace?] {
            let reason = ForumTopicNotify.opening(of: chat, topic: ForumTopicNotify.topic(ofPush: userInfo),
                                                  groups: groups, in: defaults)
            return ForumTopicOpening.places(of: chat, for: reason, groups: groups, in: defaults)
        }

        XCTAssertEqual(ForumTopicNotify.topic(ofPush: lessons), Bed.lessons)
        XCTAssertNil(ForumTopicNotify.topic(ofPush: general))
        XCTAssertNil(ForumTopicNotify.topic(ofPush: [PushPreviewPresenter.topicKey: "0000000000000000"]))
        XCTAssertEqual(opens(lessons), [.group], "a group without topics opens as before")
        try bed.knowTopics()
        XCTAssertEqual(opens(lessons), [nil, .topic(Bed.lessons)], "the topic over the list")
        XCTAssertEqual(opens(general), [nil, .general], "General over the list")
        ForumTopicScreens.setShowsAsMessages(true, chatId: chatId, in: defaults)
        XCTAssertEqual(opens(lessons), [.feed], "the feed alone with Show as messages on")
        ForumTopicScreens.setShowsAsMessages(false, chatId: chatId, in: defaults)

        let session = try ForumTopicWiringTests.source("Antidote/ActiveSessionCoordinator.swift")
        try ForumTopicWiringTests.assertInOrder(session, [
            "    func handleNotificationUserInfo(_ userInfo: [AnyHashable: Any]) {\n",
            "        if let groupId = userInfo[\"khq_gid\"] as? String,\n"
                + "           openGroupChatWithChatIdHex(groupId, topic: ForumTopicNotify.topic(ofPush: userInfo)) {\n"
                + "            return\n        }\n",
        ])
        try ForumTopicWiringTests.assertInOrder(session, [
            "    func openGroupChatWithChatIdHex(_ chatIdHex: String, topic: String?) -> Bool {\n",
            "        let chat = groups[0]\n"
                + "        showChat(chat, for: ForumTopicNotify.opening(of: chat, topic: topic, "
                + "groups: toxManager.groups))\n"
                + "        return true\n    }\n",
        ])
    }

    // MARK: - Helpers

    /// "Group › Place" as the notification of a place says it, each isolated; the group alone without a place.
    private static func titled(_ group: String, _ place: String?) -> String {
        guard let place = place else {
            return group
        }
        return "\u{2068}" + group + "\u{2069} \u{203A} \u{2068}" + place + "\u{2069}"
    }

    /// The wake the sender's half makes for this device of a group event of `kind` that stands in `topic` (nil:
    /// General), its title held there `title`, in the group named `group`; `extra` over its fields.
    private func wake(_ kind: String = "text", topic: String?, title: String?, group: String? = "Book club",
                      extra: [String: Any] = [:]) throws -> [AnyHashable: Any] {
        let fields = NSMutableDictionary(dictionary: ["k": kind, "n": "Writer", "gid": Bed.group,
                                                      "ts": NSNumber(value: Int64(now.timeIntervalSince1970) - 60)])
        if let group = group {
            fields["g"] = group
        }
        fields["b"] = "Salam"
        if kind == "reaction" {
            fields["e"] = "\u{1F44D}"
            fields["rk"] = "text"
            fields["h"] = "r:" + String(repeating: "0", count: 64) + ":\u{1F44D}"
        }
        else {
            fields["h"] = "gt:0000ABCD:" + ForumTopicPushTests.author
        }
        OCTPushPreview.addForumTopicWakeFields(fields, topicId: topic, title: title)
        fields.addEntries(from: extra)
        let plaintext = try XCTUnwrap(OCTPushPreview.plaintext(withFields: try XCTUnwrap(fields as? [String: Any])))
        let masterKey = try XCTUnwrap(PushPreviewCrypto.data(fromHex: ForumTopicPushTests.masterKeyHex))
        let key = try XCTUnwrap(OCTPushPreview.perContactKey(withMasterKey: masterKey,
                                                             publicKeyHex: ForumTopicPushTests.sender))
        let sealed = try XCTUnwrap(OCTPushPreview.sealPlaintext(plaintext, key: key, nonce: nil))
        let alert: [String: Any] = ["alert": ["title": "Khandaq", "body": "New activity"], "mutable-content": 1,
                                    "sound": "default"]
        return ["aps": alert, "khq_pv": sealed, "sender_pubkey": ForumTopicPushTests.sender]
    }

    /// What the extension makes of `userInfo` at `moment`: the notification PushPreviewPresenter fills at `level` in
    /// `language` with the names `names`, and the decision PushSound takes on it by the record `record`.
    private func deliver(_ userInfo: [AnyHashable: Any], level: NotifyLevel = .normal, language: String = "en",
                         names: PushNamesRecord? = nil, record: PushNotifyRecord? = nil,
                         at moment: Date? = nil) throws -> (content: UNMutableNotificationContent,
                                                            decision: ChatSoundDecision) {
        let at = moment ?? now
        let content = UNMutableNotificationContent()
        content.title = "Khandaq"
        content.body = "New activity"
        content.sound = UNNotificationSound.default()
        content.userInfo = userInfo
        let masterKey = try XCTUnwrap(PushPreviewCrypto.data(fromHex: ForumTopicPushTests.masterKeyHex))
        let allowed = try XCTUnwrap(PushPreviewCrypto.data(fromHex: ForumTopicPushTests.sender))
        let opened = PushPreviewPresenter.apply(to: content, userInfo: userInfo, masterKey: masterKey,
                                                allowedSenders: allowed, level: level, language: language,
                                                names: names, hidesLivingBeings: false, second: nil, now: at)
        XCTAssertTrue(opened, "the preview did not open")
        let suite = "grp16-push-" + UUID().uuidString
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer {
            defaults.removePersistentDomain(forName: suite)
        }
        let decision = PushSound.apply(to: content,
                                       chatKey: PushSound.chatKey(of: content.userInfo, previewOpened: opened),
                                       record: record ?? PushNotifyRecord(soundSet: "drops", chats: [:]),
                                       inCall: false, now: at, defaults: defaults, busyQuiet: false,
                                       groupMentionsOnly: false)
        return (content, decision)
    }

    private func makeStore() -> AirLocalStore {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("topic-push-" + UUID().uuidString,
                                                                                isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        directories.append(url)
        let store = AirLocalStore(sealing: PushTestSealing())
        store.attach(directory: url)
        return store
    }
}

/// Keeps the sealed part of the local file as it is, so that a test needs no keychain.
private struct PushTestSealing: AirSealing {
    func seal(_ data: Data, keyId: String) -> Data? {
        return data
    }

    func open(_ data: Data, keyId: String) -> AirUnsealed {
        return .opened(data)
    }
}

/// The keys of a profile in memory.
private final class PushTapKeyValues: ProfileKeyValues {
    private var values = [String: Any]()

    func object(forKey defaultName: String) -> Any? {
        return values[defaultName]
    }

    func set(_ value: Any?, forKey defaultName: String) {
        values[defaultName] = value
    }

    func removeObject(forKey defaultName: String) {
        values.removeValue(forKey: defaultName)
    }
}
