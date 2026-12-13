// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UserNotifications
import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-08, docs/DESIGN-group-mentions-hidden.md sections 2 and 4): Only when someone mentions you on iOS, held to
 the cases of tools/groups/attention_vectors.json: "arrival" (what one event that comes to a group comes to: the decision
 of its sound and notification, whether the app tells at all, the unread count, the mark, the icon's badge, a file that
 comes by itself), "preview" (whether a push of a group alerts in the extension), "sender" (whether a wake carries `m`)
 and "wakes" (which of our groups the 190/03 set for a friend lists). The coordinator's own path is checked on rows of a
 profile of the test's own.

 The switch is set through the raw key of the app's defaults and put back afterwards: never through the setting, which
 would write into the Keychain the extension shares with the app the tests run in.
 */
final class GroupMentionsOnlyTests: XCTestCase {
    private static let switchKey = "user-info/group-mentions-only"
    private static let levelKey = "user-info/notification-level"
    private static let author = String(repeating: "B2", count: 32)
    private static let ours = String(repeating: "A1", count: 32)
    private let now = Date(timeIntervalSince1970: 1_800_000_000)

    private var kept: [String: Any] = [:]
    private var absent: Set<String> = []
    private var savedKeys: (() -> [String])?
    private var savedShownAgainAt: ((String) -> TimeInterval?)?
    private var folder: URL?
    private var realmManager: OCTRealmManager?
    private var objects: OCTSubmanagerObjectsMock?

    override func setUp() {
        super.setUp()
        for key in [GroupMentionsOnlyTests.switchKey, GroupMentionsOnlyTests.levelKey] {
            if let value = UserDefaults.standard.object(forKey: key) {
                kept[key] = value
            }
            else {
                absent.insert(key)
            }
        }
        savedKeys = AirHiddenMembers.keys
        savedShownAgainAt = AirHiddenMembers.shownAgainAt
        AirHiddenMembers.keys = { [] }
        AirHiddenMembers.shownAgainAt = { _ in nil }
        ChatBadgeBook.installRules()
    }

    override func tearDown() {
        for (key, value) in kept {
            UserDefaults.standard.set(value, forKey: key)
        }
        for key in absent {
            UserDefaults.standard.removeObject(forKey: key)
        }
        if let keys = savedKeys {
            AirHiddenMembers.keys = keys
        }
        if let shown = savedShownAgainAt {
            AirHiddenMembers.shownAgainAt = shown
        }
        objects = nil
        realmManager = nil
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    // MARK: - The vectors

    static func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/groups/attention_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        XCTAssertEqual(vectors["rule"] as? String, "docs/DESIGN-group-mentions-hidden.md")
        return try XCTUnwrap(vectors["cases"] as? [String: Any], "the vectors have no cases")
    }

    static func cases(_ set: String) throws -> [[String: Any]] {
        return try XCTUnwrap(try vectors()[set] as? [[String: Any]], "no \(set) cases")
    }

    /// "arrival": every case comes to what the vectors say, by the rules the app decides with.
    func testEveryArrivalCaseComesToWhatTheVectorsSay() throws {
        let cases = try GroupMentionsOnlyTests.cases("arrival")
        XCTAssertEqual(cases.count, 23)
        var wrong: [String] = []
        for one in cases {
            let name = one["name"] as? String ?? "?"
            let event = try XCTUnwrap(one["event"] as? [String: Any], name)
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], name)
            let got = try arrival(event)
            if !NSDictionary(dictionary: got).isEqual(to: expect) {
                wrong.append("\(name): \(got)")
            }
        }
        XCTAssertEqual(wrong, [], "cases that differ")
    }

    /// What one event of a case comes to on iOS: a text, a file or a private message of the member `author` stored as
    /// objcTox keeps it, or their reaction to a message of ours.
    private func arrival(_ event: [String: Any]) throws -> [String: Any] {
        let kind = try XCTUnwrap(event["kind"] as? String)
        let mentions = (event["mentionsUs"] as? Bool ?? false) && kind == "text"
        let mentionsOnly = event["mentionsOnly"] as? Bool ?? false
        let notifications = event["notifications"] as? Bool ?? true
        let muted = event["muted"] as? String ?? "no"
        let community = event["community"] as? Bool ?? false
        let hidden = event["hidden"] as? Bool ?? false
        let onScreen = event["onScreen"] as? Bool ?? false
        let author = GroupMentionsOnlyTests.author
        AirHiddenMembers.keys = { hidden ? [author] : [] }
        let message = try row(kind: kind, author: author)

        var out: [String: Any] = ["stored": true]
        if kind == "file" {
            // A file of a member hidden here waits for a tap (objcTox, OCTSubmanagerGroupsImpl, tested below), and so
            // does one of Khandaq Community: it comes, and is held until Show.
            let comes = AirAutoDownload.groupFileComes(community: community, choice: .Always, onWiFi: true, size: 4_096,
                                                       voiceNote: false)
            let held = community && KhandaqCommunity.heldWhenItComes(4_096)
            out["byItself"] = comes && !held && !AirHiddenMembers.isHidden(author)
        }
        let isReaction = kind == "reactionToOurs"
        if isReaction {
            out["shown"] = !ChatReactionsFormat.chips(from: "[{\"e\":\"\u{1F44D}\",\"p\":[\"\(author)\"]}]",
                                                      hiding: AirHiddenMembers.keys()).isEmpty
        }
        else {
            out["shown"] = !AirHiddenMembers.hides(message)
        }

        var facts = ChatSoundFacts(event: isReaction ? .reaction : .message)
        facts.now = now
        facts.mutedUntil = muted == "time" ? Int64(now.timeIntervalSince1970) + 3_600 : muted == "forever" ? ChatMute.forever : 0
        facts.chatIsMuted = muted == "member"
        facts.isCommunity = community
        facts.mentionsMe = mentions
        facts.chatIsOpen = onScreen
        facts.heldByMentionsOnly = !isReaction && GroupMentionsOnly.holds(mentionsOnly: mentionsOnly, isGroup: true,
                                                                         mentionsMe: mentions, isPrivate: kind == "private")
        let decision = ChatSoundPolicy.decision(for: facts)
        // A hidden member's message tells of nothing (shouldEnqueueMessage, ringsInOpenChat), nor their reaction
        // (objcTox posts none); in the chat open on screen only message_in plays; elsewhere the notification shows
        // while the level lets the app tell (enqueueNotification).
        let alert: String
        if AirHiddenMembers.isHidden(author) {
            alert = "none"
        }
        else if onScreen {
            alert = !isReaction && decision.sound == .messageIn ? "messageIn" : "none"
        }
        else {
            alert = decision.presentation == .shown && notifications ? "notification" : "none"
        }
        out["alert"] = alert

        // Read where it lands on the screen; a reaction is no message to read. The marks ask the app's rule of a key
        // blocked or hidden (ChatBadgeBook.blockedKey, which objcTox asks through OCTChatBadgeRules.isBlocked): the test
        // bundle's own copy of objcTox has no rule installed.
        let unread = !onScreen && !isReaction && ChatListContent.countsAsUnread(message)
        out["unread"] = unread
        let mark = !onScreen && OCTChatBadgeRules.mentionsUs(inGroup: true, ours: false, isPrivate: kind == "private",
                                                                    authorBlocked: ChatBadgeBook.blockedKey(author),
                                                                    namesUs: mentions)
        out["mentionMark"] = mark
        let reactionMark = isReaction && !onScreen
            && OCTChatBadgeRules.reactionCounts(onOurs: true, fromUs: false, blocked: ChatBadgeBook.blockedKey(author))
        let news = NotificationCoordinator.BadgeNews(shownUnread: unread, unreadMention: mark,
                                                     privateUnread: unread && kind == "private", newReaction: reactionMark)
        out["badge"] = NotificationCoordinator.countsOnBadges(isGroup: true, muted: muted == "time" || muted == "forever",
                                                              community: community, mentionsOnly: mentionsOnly, news: news)
        return out
    }

    /// A row of `kind` by the member with `key`, unmanaged, as objcTox stores one.
    private func row(kind: String, author key: String) throws -> OCTMessageAbstract {
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = "group"
        message.groupSenderPeerId = 3
        message.dateInterval = now.timeIntervalSince1970
        if kind == "file" {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = "plan.pdf"
            file.groupSenderPubkey = key.lowercased()
            message.messageFile = file
        }
        else {
            // A live text keeps its author's key on the row (objcTox, freezeGroupTextSenderPubkeyOnMessage).
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = "Salam"
            message.messageText = text
            message.groupPrivatePeerPubkey = key.lowercased()
        }
        if kind == "private" {
            message.groupPrivateMessage = true
            message.groupPrivatePeerPubkey = key.lowercased()
        }
        return message
    }

    /// "preview": a push of a group alerts in the extension as the case says: with the switch on, a message alerts only
    /// with `m` 1, a reaction always; a muted group never.
    func testEveryPreviewCaseAlertsAsTheVectorsSay() throws {
        let cases = try GroupMentionsOnlyTests.cases("preview")
        XCTAssertEqual(cases.count, 15)
        let groupId = String(repeating: "C3", count: 32)
        var wrong: [String] = []
        for one in cases {
            let name = one["name"] as? String ?? "?"
            let preview = try XCTUnwrap(one["preview"] as? [String: Any], name)
            let kind = try XCTUnwrap(preview["kind"] as? String, name)
            var fields: [String: Any] = ["v": 1, "k": kind, "gid": groupId, "ts": Int(now.timeIntervalSince1970)]
            if let m = preview["m"] as? Int {
                fields["m"] = m
            }
            let plaintext = try JSONSerialization.data(withJSONObject: fields)
            let opened = try XCTUnwrap(PushPreviewCrypto.decode(plaintext), name)
            // What PushPreviewPresenter puts into the notification for the decision.
            var info: [AnyHashable: Any] = ["khq_gid": try XCTUnwrap(opened.groupId, name)]
            info["khq_ev"] = kind == "reaction" ? "r:" + String(repeating: "0", count: 64) + ":\u{1F44D}"
                : kind == "text" ? "gt:00000001:" + GroupMentionsOnlyTests.author : "gf:" + String(repeating: "D4", count: 32)
            if opened.mentionsYou {
                info[PushSound.mentionKey] = 1
            }
            let content = UNMutableNotificationContent()
            content.userInfo = info
            content.sound = UNNotificationSound.default()
            let muted = preview["muted"] as? Bool ?? false
            let record = PushNotifyRecord(soundSet: "drops",
                                          chats: muted ? [PushNotifyRecord.key(of: groupId): PushNotifyRecord.Chat(mutedUntil: ChatMute.forever, sound: nil)] : [:])
            let defaults = try XCTUnwrap(UserDefaults(suiteName: "grp08-preview-\(UUID().uuidString)"))
            let decision = PushSound.apply(to: content, chatKey: PushSound.chatKey(of: info, previewOpened: true), record: record,
                                           inCall: false, now: now, defaults: defaults, busyQuiet: false,
                                           groupMentionsOnly: preview["mentionsOnly"] as? Bool ?? false)
            let alerts = decision.presentation == .shown
            if alerts != (one["alerts"] as? Bool) {
                wrong.append("\(name): \(alerts)")
            }
            // One that does not alert comes passive, with no sound, marked for the app to take away.
            if !alerts && (content.interruptionLevel != .passive || content.sound != nil || content.userInfo[PushSound.mutedMarkKey] == nil) {
                wrong.append("\(name): not passive")
            }
        }
        XCTAssertEqual(wrong, [], "cases that differ")
    }

    /// `m` is read only from a preview of a group.
    func testAnMOutsideAGroupIsNoMention() throws {
        let plaintext = try JSONSerialization.data(withJSONObject: ["v": 1, "k": "text", "m": 1, "ts": 1])
        XCTAssertEqual(PushPreviewCrypto.decode(plaintext)?.mentionsYou, false)
    }

    /// A push woken while the app is away, end to end as the extension takes it (NotificationService.didReceive): the
    /// sender's `m` for the woken member, sealed for this device, opened by PushPreviewPresenter and decided by
    /// PushSound on what it put into the notification. With the switch on, a text whose block lists our key alerts with
    /// its sound; a text that mentions another member, and a file, come passive and silent, marked for the app; with the
    /// switch off a plain text alerts. Nothing is read from the Keychain the extension shares with the app.
    func testAWakeOpenedInTheExtensionAlertsOnlyForAMentionUnderTheSwitch() throws {
        let masterKey = try XCTUnwrap(PushPreviewCrypto.data(fromHex: String(repeating: "0F1E", count: 16)))
        let sender = String(repeating: "7E5A", count: 16)
        let allowed = try XCTUnwrap(PushPreviewCrypto.data(fromHex: sender))
        let sealingKey = try XCTUnwrap(OCTPushPreview.perContactKey(withMasterKey: masterKey, publicKeyHex: sender))
        let groupId = String(repeating: "C3", count: 32)
        let ourMember = String(repeating: "D5", count: 32)
        let otherMember = String(repeating: "E6", count: 32)
        let sentAt = now.addingTimeInterval(-60)

        /// The wake the sender's device sends for `kind`: `m` as the sender sets it for our member in the group.
        func wake(kind: String, mentioning key: String?) throws -> [AnyHashable: Any] {
            let text = key.map { GroupMentionHelper.block(for: [GroupMentionHelper.MentionEntry(pubkey: $0, handle: "m0")]) + "Salam @m0" }
                ?? "Salam"
            let m = OCTPushPreview.mentionField(forKind: kind, mentionedKeys: OCTPushPreview.mentionedMemberKeys(inText: text),
                                                memberKeyHex: ourMember)
            var fields: [String: Any] = ["k": kind, "n": "Isa", "g": "Book club", "gid": groupId,
                                         "ts": NSNumber(value: Int64(sentAt.timeIntervalSince1970))]
            fields["b"] = kind == "text" ? "Salam" : nil
            fields["h"] = kind == "text" ? "gt:00000001:" + GroupMentionsOnlyTests.author : "gf:" + String(repeating: "D4", count: 32)
            fields["m"] = m
            let plaintext = try XCTUnwrap(OCTPushPreview.plaintext(withFields: fields))
            let sealed = try XCTUnwrap(OCTPushPreview.sealPlaintext(plaintext, key: sealingKey, nonce: nil))
            return ["aps": ["alert": ["title": "Khandaq", "body": "New activity"], "mutable-content": 1, "sound": "default"],
                    "khq_pv": sealed, "sender_pubkey": sender]
        }

        func deliver(_ userInfo: [AnyHashable: Any], switchOn: Bool) throws -> (ChatSoundDecision, UNMutableNotificationContent) {
            let content = UNMutableNotificationContent()
            content.title = "Khandaq"
            content.body = "New activity"
            content.sound = UNNotificationSound.default()
            content.userInfo = userInfo
            let opened = PushPreviewPresenter.apply(to: content, userInfo: userInfo, masterKey: masterKey,
                                                    allowedSenders: allowed, level: .normal, language: "en", names: nil,
                                                    hidesLivingBeings: false, second: nil, now: now)
            XCTAssertTrue(opened, "the preview did not open")
            XCTAssertEqual(content.title, "Book club")
            let suite = "grp08-wake-\(UUID().uuidString)"
            let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
            defer {
                defaults.removePersistentDomain(forName: suite)
            }
            let decision = PushSound.apply(to: content, chatKey: PushSound.chatKey(of: content.userInfo, previewOpened: opened),
                                           record: PushNotifyRecord(soundSet: "drops", chats: [:]), inCall: false, now: now,
                                           defaults: defaults, busyQuiet: false, groupMentionsOnly: switchOn)
            return (decision, content)
        }

        let (mentioned, mentionedContent) = try deliver(try wake(kind: "text", mentioning: ourMember.lowercased()), switchOn: true)
        XCTAssertEqual(mentioned.presentation, .shown, "a mention of us did not alert")
        XCTAssertNotNil(mentionedContent.sound, "a mention of us came without its sound")
        XCTAssertNotEqual(mentionedContent.interruptionLevel, .passive)
        XCTAssertNil(mentionedContent.userInfo[PushSound.mutedMarkKey])

        for (name, userInfo) in [("a mention of another member", try wake(kind: "text", mentioning: otherMember)),
                                 ("a plain text", try wake(kind: "text", mentioning: nil)),
                                 ("a file", try wake(kind: "file", mentioning: ourMember))] {
            let (decision, content) = try deliver(userInfo, switchOn: true)
            XCTAssertNotEqual(decision.presentation, .shown, "\(name) alerted under the switch")
            XCTAssertEqual(content.interruptionLevel, .passive, name)
            XCTAssertNil(content.sound, name)
            XCTAssertNotNil(content.userInfo[PushSound.mutedMarkKey], "\(name) was not marked for the app")
        }

        let (plain, plainContent) = try deliver(try wake(kind: "text", mentioning: nil), switchOn: false)
        XCTAssertEqual(plain.presentation, .shown, "with the switch off a plain text did not alert")
        XCTAssertNotNil(plainContent.sound)
    }

    /// "sender": a wake carries `m` 1 for a text whose mention block lists the woken member, in any case, and nothing
    /// else does; the block is read from the text as the app writes it (GroupMentionHelper.block).
    func testEverySenderCaseSetsMAsTheVectorsSay() throws {
        let cases = try GroupMentionsOnlyTests.cases("sender")
        XCTAssertEqual(cases.count, 5)
        var wrong: [String] = []
        for one in cases {
            let name = one["name"] as? String ?? "?"
            let block = try XCTUnwrap(one["block"] as? [String], name)
            let kind = try XCTUnwrap(one["kind"] as? String, name)
            let member = try XCTUnwrap(one["member"] as? String, name)
            let mentions = block.enumerated().map { GroupMentionHelper.MentionEntry(pubkey: $0.element, handle: "m\($0.offset)") }
            let text = GroupMentionHelper.block(for: mentions) + "Salam @m0"
            let keys = OCTPushPreview.mentionedMemberKeys(inText: text)
            let m = OCTPushPreview.mentionField(forKind: kind, mentionedKeys: keys, memberKeyHex: member)?.intValue
            if m != one["m"] as? Int {
                wrong.append("\(name): \(String(describing: m))")
            }
        }
        XCTAssertEqual(wrong, [], "cases that differ")
        // The field goes in the order of the spec, after gp.
        let bytes = try XCTUnwrap(OCTPushPreview.plaintext(withFields: ["k": "text", "b": "Salam", "gid": String(repeating: "C3", count: 32),
                                                                         "m": 1, "ts": 5]))
        XCTAssertEqual(String(decoding: bytes, as: UTF8.self),
                       "{\"v\":1,\"k\":\"text\",\"b\":\"Salam\",\"gid\":\"" + String(repeating: "C3", count: 32) + "\",\"m\":1,\"ts\":5}")
    }

    /// "wakes": the 190/03 set for a friend leaves out a group muted here and one where the friend's member is muted or
    /// hidden here, as OCTSubmanagerChatsImpl gives the groups (the hidden keys stand in every group's list).
    func testEveryWakesCaseListsTheGroupsTheVectorsSay() throws {
        let cases = try GroupMentionsOnlyTests.cases("wakes")
        XCTAssertEqual(cases.count, 2)
        for one in cases {
            let name = one["name"] as? String ?? "?"
            let groups = try XCTUnwrap(one["groups"] as? [[String: Any]], name)
            var made: [OCTPushPreviewGroup] = []
            var presence: [String] = []
            var names: [String: String] = [:]
            let hidden = groups.enumerated().compactMap { index, group in
                (group["friendMemberHidden"] as? Bool ?? false) ? memberKey(index) : nil
            }
            for (index, group) in groups.enumerated() {
                let chat = try XCTUnwrap(group["chat"] as? String, name)
                let chatId = String(format: "%064X", index + 1)
                let own = String(repeating: String(format: "%02X", index + 0x40), count: 32)
                var muted = (group["friendMemberMuted"] as? Bool ?? false) ? [memberKey(index)] : []
                muted += hidden
                made.append(OCTPushPreviewGroup(chatIdHex: chatId, ownPeerKeyHex: own, muted: group["muted"] as? Bool ?? false,
                                                mutedMemberKeyHexes: muted))
                presence.append(try XCTUnwrap(OCTPushPreview.groupPresenceHash(forChatIdHex: chatId, peerPublicKeyHex: memberKey(index))))
                names[try XCTUnwrap(OCTPushPreview.groupPresenceHash(forChatIdHex: chatId, peerPublicKeyHex: own))] = chat
            }
            let listed = OCTPushPreview.groupWakeHashes(for: made, friendPresenceHashes: presence).compactMap { names[$0] }
            XCTAssertEqual(listed, one["listed"] as? [String], name)
        }
    }

    private func memberKey(_ index: Int) -> String {
        return String(repeating: String(format: "%02X", index + 0x10), count: 32)
    }

    // MARK: - The app's own path

    private func keep(mentionsOnly: Bool, level: NotifyLevel = .normal) {
        UserDefaults.standard.set(mentionsOnly, forKey: GroupMentionsOnlyTests.switchKey)
        UserDefaults.standard.set(level.rawValue, forKey: GroupMentionsOnlyTests.levelKey)
    }

    private func coordinator() throws -> (NotificationCoordinator, OCTRealmManager) {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("grp08-\(UUID().uuidString)")
        self.folder = folder
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: folder.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        self.realmManager = realmManager
        self.objects = objects
        let notifications = NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects)
        notifications.groupSelfIdentity = { _ in (GroupMentionsOnlyTests.ours, "Isa") }
        return (notifications, realmManager)
    }

    /// A group of the profile, Khandaq Community when asked.
    private func group(in realmManager: OCTRealmManager, community: Bool = false) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 4
        chat.groupName = "Book club"
        chat.groupChatIdHex = community ? KhandaqCommunity.chatIdHex : String(repeating: "C3", count: 32)
        realmManager.add(chat)
        return chat
    }

    /// A message of `author` in `chat` as objcTox stores it: a text (with the block of the members it mentions), a
    /// file, or a private message to us.
    @discardableResult
    private func store(_ kind: String, mentioning: [String] = [], by author: String = GroupMentionsOnlyTests.author,
                       in chat: OCTChat, realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        let message = try row(kind: kind, author: author)
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        if let text = message.messageText {
            let mentions = mentioning.map { GroupMentionHelper.MentionEntry(pubkey: $0, handle: "Isa") }
            text.text = GroupMentionHelper.block(for: mentions) + (mentions.isEmpty ? "Salam" : "Salam @Isa")
        }
        realmManager.add(message)
        return message
    }

    /// With the switch on, a message of a group that does not mention us tells of nothing, a mention does (Khandaq
    /// Community too), and so does a private message to us; with it off, every one does.
    func testTheAppTellsOfAGroupsMessageAsTheSwitchSays() throws {
        let (notifications, realmManager) = try coordinator()
        let chat = try group(in: realmManager)
        let plain = try store("text", in: chat, realmManager: realmManager)
        let mention = try store("text", mentioning: [GroupMentionsOnlyTests.ours], in: chat, realmManager: realmManager)
        let other = try store("text", mentioning: [String(repeating: "E5", count: 32)], in: chat, realmManager: realmManager)
        let file = try store("file", in: chat, realmManager: realmManager)
        let privately = try store("private", in: chat, realmManager: realmManager)

        keep(mentionsOnly: false)
        for message in [plain, mention, other, file, privately] {
            XCTAssertTrue(notifications.tellsOf(message: message), "the switch off holds a message back")
        }
        keep(mentionsOnly: true)
        XCTAssertFalse(notifications.tellsOf(message: plain), "a plain text tells of itself")
        XCTAssertFalse(notifications.tellsOf(message: other), "a mention of another member tells of itself")
        XCTAssertFalse(notifications.tellsOf(message: file), "a file tells of itself")
        XCTAssertTrue(notifications.tellsOf(message: mention), "a mention of us is held back")
        XCTAssertTrue(notifications.tellsOf(message: privately), "a private message to us is held back")
        // Held back, it still counts as unread on the group's row.
        XCTAssertTrue(ChatListContent.countsAsUnread(plain))

        let community = try group(in: realmManager, community: true)
        let communityMention = try store("text", mentioning: [GroupMentionsOnlyTests.ours], in: community, realmManager: realmManager)
        let communityPlain = try store("text", in: community, realmManager: realmManager)
        XCTAssertTrue(notifications.tellsOf(message: communityMention), "a mention in Khandaq Community is held back")
        XCTAssertFalse(notifications.tellsOf(message: communityPlain))
    }

    /// The decision of a held-back message: none in the background, passive in the extension, message_in in the chat open
    /// on screen.
    func testAHeldBackMessageIsHeardOnlyInTheChatOnTheScreen() {
        var facts = ChatSoundFacts(event: .message)
        facts.heldByMentionsOnly = true
        XCTAssertEqual(ChatSoundPolicy.decision(for: facts).presentation, .hidden)
        XCTAssertNil(ChatSoundPolicy.decision(for: facts).sound)
        facts.inPushExtension = true
        XCTAssertEqual(ChatSoundPolicy.decision(for: facts).presentation, .passive)
        facts.inPushExtension = false
        facts.chatIsOpen = true
        XCTAssertEqual(ChatSoundPolicy.decision(for: facts).presentation, .shown)
        XCTAssertEqual(ChatSoundPolicy.decision(for: facts).sound, .messageIn)
        // A reaction is not held back.
        var reaction = ChatSoundFacts(event: .reaction)
        reaction.heldByMentionsOnly = true
        XCTAssertEqual(ChatSoundPolicy.decision(for: reaction).presentation, .shown)
        XCTAssertFalse(GroupMentionsOnly.holds(mentionsOnly: true, isGroup: false, mentionsMe: false, isPrivate: false),
                       "a contact's message is held back")
    }

    /// The icon's badge: with the switch on a group counts only for what would notify; a muted group for a mention.
    func testTheBadgeCountsAGroupForWhatWouldNotify() {
        typealias News = NotificationCoordinator.BadgeNews
        func counts(muted: Bool = false, community: Bool = false, on: Bool, _ news: News) -> Bool {
            return NotificationCoordinator.countsOnBadges(isGroup: true, muted: muted, community: community, mentionsOnly: on, news: news)
        }
        XCTAssertTrue(counts(on: false, News(shownUnread: true)))
        XCTAssertFalse(counts(on: true, News(shownUnread: true)))
        XCTAssertTrue(counts(on: true, News(shownUnread: true, unreadMention: true)))
        XCTAssertTrue(counts(on: true, News(shownUnread: true, privateUnread: true)))
        XCTAssertTrue(counts(on: true, News(shownUnread: false, newReaction: true)))
        XCTAssertFalse(counts(muted: true, on: false, News(shownUnread: true)))
        XCTAssertTrue(counts(muted: true, on: false, News(shownUnread: true, unreadMention: true)))
        XCTAssertFalse(counts(muted: true, community: true, on: false, News(shownUnread: true, unreadMention: true)))
        XCTAssertFalse(counts(on: false, News(shownUnread: false)))
        // A contact's chat as before: unread and not muted.
        XCTAssertTrue(NotificationCoordinator.countsOnBadges(isGroup: false, muted: false, community: false, mentionsOnly: true,
                                                            news: News(shownUnread: true)))
        XCTAssertFalse(NotificationCoordinator.countsOnBadges(isGroup: false, muted: true, community: false, mentionsOnly: false,
                                                             news: News(shownUnread: true, newReaction: true)))
    }

    /// Settings > Notifications ends with Groups, Only when someone mentions you, with its line; the switch shows the
    /// value kept and is disabled while the level is Off or the system lets Khandaq notify nothing.
    func testTheSwitchIsUnderGroupsAndDisabledWhileNotificationsAreOff() throws {
        keep(mentionsOnly: true)
        let screen = AirNotificationsController()
        screen.readSystemState = { $0(SystemNotificationState(authorization: .authorized, sound: .enabled)) }
        screen.loadViewIfNeeded()
        screen.refreshSystemState()
        let toggle = try XCTUnwrap(screen.mentionsOnlySwitch)
        XCTAssertEqual(toggle.accessibilityIdentifier, "settings.mentions-only")
        XCTAssertTrue(toggle.isOn)
        XCTAssertTrue(toggle.isEnabled)
        let words = screen.view.allLabels
        XCTAssertTrue(words.contains(String(localized: "air_settings_groups_title")))
        XCTAssertTrue(words.contains(String(localized: "air_settings_mentions_only")))
        XCTAssertTrue(words.contains(String(localized: "air_settings_mentions_only_detail")))
        XCTAssertEqual(String(localized: "air_settings_mentions_only"), "Only when someone mentions you")

        screen.readSystemState = { $0(SystemNotificationState(authorization: .denied, sound: .disabled)) }
        screen.refreshSystemState()
        XCTAssertFalse(toggle.isEnabled, "the switch takes a tap while the system lets Khandaq notify nothing")
        XCTAssertTrue(toggle.isOn, "the switch lost the value it keeps")

        keep(mentionsOnly: false, level: .off)
        let off = AirNotificationsController()
        off.readSystemState = { $0(SystemNotificationState(authorization: .authorized, sound: .enabled)) }
        off.loadViewIfNeeded()
        off.refreshSystemState()
        XCTAssertEqual(off.mentionsOnlySwitch?.isEnabled, false, "the switch takes a tap at the level Off")
        XCTAssertEqual(off.mentionsOnlySwitch?.isOn, false)
    }
}

private extension UIView {
    /// The words of every label under the view.
    var allLabels: [String] {
        var found: [String] = []
        var stack: [UIView] = [self]
        while let view = stack.popLast() {
            if let label = view as? UILabel, let text = label.text {
                found.append(text)
            }
            stack.append(contentsOf: view.subviews)
        }
        return found
    }
}
