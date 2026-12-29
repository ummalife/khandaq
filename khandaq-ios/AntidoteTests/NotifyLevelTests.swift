// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Security
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I6; docs/DESIGN-spaces.md 9.2, 9.6, F9): the four levels of notifications on iOS, as Android's
 NotifyLevelTest. The rule is held to the "notify" vectors every client reads; a phone without a level gets the one
 "show message preview" maps to; the notification extension words a push by the level and keeps names only where the
 level shows them; the app's own notifications follow it, requests and invitations as the contract says. At Off the
 phone gives contacts no address and deletes its push token (SEC-05), through Firebase calls of the test's own.

 The level is set here through the raw key of the app's defaults and put back afterwards: never through the setting,
 which would write into the Keychain the extension shares with the app the tests run in.
 */
final class NotifyLevelTests: XCTestCase {
    private static let levelKey = "user-info/notification-level"
    private static let previewKey = "user-info/snow-notification-preview"
    private static let livingKey = "user-info/hide-living-emoji"
    private static let mentionsKey = "user-info/group-mentions-only"
    /// The values the keys had, and the keys that had none (a nil put into the dictionary would take its key away).
    private var kept: [String: Any] = [:]
    private var absent: Set<String> = []
    private var folder: URL?
    /// What the coordinator reads, kept by the test: the coordinator holds it weakly, as the app's manager keeps its own.
    private var realmManager: OCTRealmManager?
    private var objects: OCTSubmanagerObjectsMock?
    /// SEC-05: objcTox's OCTPushPreview as the app has it, its two switches as they were, and the token calls.
    private var preview: OCTPushPreview.Type?
    private var pushRegisteredBefore = true
    private var pushOffBefore = false
    private var tokenOps: TokenOpsRecord?

    override func setUp() {
        super.setUp()
        for key in [NotifyLevelTests.levelKey, NotifyLevelTests.previewKey, NotifyLevelTests.livingKey,
                    NotifyLevelTests.mentionsKey, KhandaqPushManager.appliedTokenKey] {
            if let value = UserDefaults.standard.object(forKey: key) {
                kept[key] = value
            } else {
                absent.insert(key)
            }
        }
    }

    override func tearDown() {
        if let record = tokenOps {
            // A deletion a test left under way comes back, so the app's manager is not left waiting on it.
            record.token = nil
            record.finishDelete(true)
            drainMain()
            KhandaqPushManager.shared.tokenOps = .firebase
        }
        if let preview = preview {
            preview.ownPushRegistered = pushRegisteredBefore
            preview.ownPushOff = pushOffBefore
        }
        for (key, value) in kept {
            UserDefaults.standard.set(value, forKey: key)
        }
        for key in absent {
            UserDefaults.standard.removeObject(forKey: key)
        }
        objects = nil
        realmManager = nil
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    private func keep(level: NotifyLevel?) {
        if let level = level {
            UserDefaults.standard.set(level.rawValue, forKey: NotifyLevelTests.levelKey)
        } else {
            UserDefaults.standard.removeObject(forKey: NotifyLevelTests.levelKey)
        }
    }

    // MARK: The rule

    func testTheLevelsHoldToTheVectors() throws {
        let levels: [String: NotifyLevel] = ["off": .off, "no_text": .noText, "no_sender": .noSender, "normal": .normal]
        let events: [String: NotifyLevel.Event] = [
            "message": .message, "group_message": .groupMessage, "reaction": .reaction,
            "group_reaction": .groupReaction, "call": .call, "file": .file, "group_file": .groupFile]
        let titles: [String: NotifyLevel.Title] = ["sender": .sender, "group": .group, "khandaq": .khandaq]
        let bodies: [String: NotifyLevel.Body] = [
            "text": .text, "reaction": .reaction, "file_kind": .fileKind, "new_message": .newMessage,
            "new_reaction": .newReaction, "incoming_call": .incomingCall, "new_file": .newFile]
        let cases = try NotifyLevelTests.cases("notify")
        XCTAssertEqual(cases.count, 56)
        for item in cases {
            let name = "\(item["level"]!) \(item["event"]!) second=\(item["second_space"]!)"
            let level = try XCTUnwrap(levels[item["level"] as! String], name)
            let event = try XCTUnwrap(events[item["event"] as! String], name)
            let shown = level.shown(event, secondSpace: item["second_space"] as! Bool)
            guard let want = item["shown"] as? [String: Any] else {
                XCTAssertNil(shown, name)
                continue
            }
            let got = try XCTUnwrap(shown, name)
            XCTAssertEqual(got.title, titles[want["title"] as! String], name)
            XCTAssertEqual(got.body, bodies[want["body"] as! String], name)
            XCTAssertEqual(got.author, want["author"] as! Bool, name)
            XCTAssertEqual(got.avatar, want["avatar"] is String, name)
            XCTAssertEqual(got.publicVersion, want["public"] is [String: Any], name)
        }
        XCTAssertEqual(NotifyLevel.of(7), .normal, "an unknown number is Normal, as the switch before was")
        XCTAssertTrue(NotifyLevel.noText.showsNames)
        XCTAssertTrue(NotifyLevel.normal.showsNames)
        XCTAssertFalse(NotifyLevel.noSender.showsNames)
        XCTAssertFalse(NotifyLevel.off.showsNames)
    }

    /// A phone without a level gets the one "show message preview" maps to: on, Normal; off, No text, which names who
    /// wrote as the switch did. A kept level wins.
    func testWithoutALevelTheSwitchBeforeGivesIt() {
        keep(level: nil)
        UserDefaults.standard.set(true, forKey: NotifyLevelTests.previewKey)
        XCTAssertEqual(UserDefaultsManager().notificationLevel, .normal)
        UserDefaults.standard.set(false, forKey: NotifyLevelTests.previewKey)
        XCTAssertEqual(UserDefaultsManager().notificationLevel, .noText)
        keep(level: .noSender)
        XCTAssertEqual(UserDefaultsManager().notificationLevel, .noSender)
        keep(level: .off)
        XCTAssertEqual(UserDefaultsManager().notificationLevel, .off)
    }

    // MARK: The extension

    private func preview(_ kind: PushPreview.Kind, body: String?, group: Bool) -> PushPreview {
        return PushPreview(kind: kind, body: body, reactedKind: kind == .reaction ? .text : nil,
                           emoji: kind == .reaction ? "\u{1F44D}" : nil, senderName: "Isa",
                           groupName: group ? "Book club" : nil, groupId: group ? String(repeating: "A", count: 64) : nil,
                           groupPeerKey: nil, sentAt: 1_800_000_000, eventKey: nil, album: nil)
    }

    private func words(_ preview: PushPreview, _ level: NotifyLevel,
                       names: PushNamesRecord? = nil) -> (title: String, body: String) {
        return PushPreviewText.content(for: preview, showsContent: true, language: "en", names: names,
                                       senderKey: nil, level: level)
    }

    /// Each level words a push as the table says; Off, which iOS cannot hide, says only "Khandaq", "New message".
    func testTheExtensionWordsAPushByTheLevel() {
        let text = preview(.text, body: "See you at six", group: false)
        let groupText = preview(.text, body: "See you at six", group: true)
        let photo = preview(.photo, body: nil, group: false)
        let reaction = preview(.reaction, body: "See you at six", group: true)

        XCTAssertTrue(words(text, .normal) == ("Isa", "See you at six"))
        XCTAssertEqual(words(groupText, .normal).title, "Book club")
        XCTAssertTrue(words(groupText, .normal).body.hasSuffix(": See you at six"), "a group's line not led by who wrote")
        XCTAssertTrue(words(groupText, .normal).body.contains("Isa"))

        XCTAssertTrue(words(text, .noText) == ("Isa", "New message"))
        XCTAssertTrue(words(groupText, .noText) == ("Book club", "New message"))
        XCTAssertTrue(words(photo, .noText) == ("Isa", "New file"))
        XCTAssertTrue(words(reaction, .noText) == ("Book club", "New reaction"))

        XCTAssertTrue(words(text, .noSender) == ("Khandaq", "See you at six"))
        XCTAssertTrue(words(groupText, .noSender) == ("Khandaq", "See you at six"), "who wrote shown without names")
        XCTAssertEqual(words(photo, .noSender).title, "Khandaq")
        XCTAssertTrue(words(photo, .noSender).body.hasSuffix("Photo"))
        XCTAssertFalse(words(reaction, .noSender).body.contains("Isa"))

        XCTAssertTrue(words(text, .off) == ("Khandaq", "New message"))
        XCTAssertTrue(words(groupText, .off) == ("Khandaq", "New message"))

        // The switch before the levels, as the push extension of a build before the levels read it.
        XCTAssertTrue(PushPreviewText.content(for: photo, showsContent: false, language: "en") == ("Isa", "New file"))
        XCTAssertTrue(PushPreviewText.content(for: text, showsContent: true, language: "en") == ("Isa", "See you at six"))
    }

    /// The names the app gives its contacts and groups reach the extension only at No text and Normal (9.6).
    func testTheExtensionKeepsNamesOnlyAtTheLevelsThatShowThem() throws {
        let friend = OCTFriend()
        friend.publicKey = String(repeating: "B", count: 64)
        friend.nickname = "Isa Q"
        friend.name = "Isa Q"
        for level in [NotifyLevel.off, .noSender] {
            let record = PushNameMirror.record(friends: [friend], groups: [], level: level)
            XCTAssertTrue(record.contacts.isEmpty, "\(level) kept a name")
            XCTAssertTrue(record.groups.isEmpty)
        }
        for level in [NotifyLevel.noText, .normal] {
            let record = PushNameMirror.record(friends: [friend], groups: [], level: level)
            XCTAssertEqual(record.contacts.count, 1, "\(level)")
        }
    }

    // MARK: The app

    private func coordinator() throws -> NotificationCoordinator {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("notify-level-\(UUID().uuidString)")
        self.folder = folder
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let realmManager = try XCTUnwrap(unsafeBitCast(realmManagerClass, to: OCTRealmManager.Type.self)
            .init(databaseFileURL: folder.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        self.realmManager = realmManager
        self.objects = objects
        return NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects)
    }

    /// A message by the level: No sender name says the words under "Khandaq" without a photo; No text says only that
    /// a message or a file came.
    func testTheAppsNotificationsFollowTheLevel() throws {
        let notifications = try coordinator()
        // objcTox's classes as the app has them (the test bundle links its own copies, which Realm does not take).
        let message = try NotifyLevelTests.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = "no-such-chat"
        message.senderUniqueIdentifier = "no-such-friend"
        let text = try NotifyLevelTests.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = "See you at six"
        message.messageText = text

        keep(level: .noSender)
        let nameless = notifications.shownObject(message: message)
        XCTAssertEqual(nameless.title, "Khandaq")
        XCTAssertEqual(nameless.body, "See you at six")
        XCTAssertNil(nameless.icon)
        XCTAssertNil(nameless.tile)

        keep(level: .noText)
        XCTAssertEqual(notifications.shownObject(message: message).body, String(localized: "notification_new_message"))

        keep(level: .normal)
        XCTAssertEqual(notifications.shownObject(message: message).body, "See you at six")

        let file = try NotifyLevelTests.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        file.chatUniqueIdentifier = "no-such-chat"
        file.senderUniqueIdentifier = "no-such-friend"
        let attachment = try NotifyLevelTests.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        attachment.fileName = "plan.pdf"
        file.messageFile = attachment
        keep(level: .noText)
        XCTAssertEqual(notifications.shownObject(message: file).body,
                       PushPreviewText.strings(AppLanguage.current).newFile)
        keep(level: .noSender)
        XCTAssertTrue(notifications.shownObject(message: file).body.contains("plan.pdf"))
    }

    /// A request names nobody: its words at No sender name, none at No text. An invitation is whole at No text and
    /// says only "Invites you to a group" at No sender name.
    func testRequestsAndInvitationsFollowTheLevel() throws {
        let notifications = try coordinator()
        let request = OCTFriendRequest()
        request.publicKey = String(repeating: "C", count: 64)
        request.message = "Hello, this is Bilal"
        keep(level: .noSender)
        XCTAssertEqual(notifications.shownObject(request: request).body, "Hello, this is Bilal")
        keep(level: .noText)
        XCTAssertEqual(notifications.shownObject(request: request).body, "")
        XCTAssertEqual(notifications.shownObject(request: request).title,
                       String(localized: "notification_incoming_contact_request"))

        let invite = AirGroupInvite(id: "i1", inviterKey: String(repeating: "D", count: 64), groupName: "Book club",
                                    data: Data(), date: Date())
        keep(level: .noText)
        let whole = notifications.shownObject(invite: invite)
        XCTAssertTrue(whole.body.contains("Book club"), "an invitation at No text is not whole")
        keep(level: .noSender)
        let nameless = notifications.shownObject(invite: invite)
        XCTAssertEqual(nameless.title, "Khandaq")
        XCTAssertEqual(nameless.body, String(localized: "notification_group_invite"))
        XCTAssertNil(nameless.icon)
    }

    /// SEC-05, I2: a local notification says its title and its words after a colon, in either space, and its title
    /// alone when it has no words, as a request at No text: never the title, a colon and nothing.
    func testALocalNotificationWithoutWordsSaysItsTitleAlone() throws {
        let notifications = try coordinator()
        let request = OCTFriendRequest()
        request.publicKey = String(repeating: "C", count: 64)
        request.message = "Hello, this is Bilal"
        let title = String(localized: "notification_incoming_contact_request")

        keep(level: .noText)
        let bare = notifications.shownObject(request: request)
        XCTAssertEqual(NotificationCoordinator.localNotificationBody(title: bare.title, body: bare.body), title)

        keep(level: .noSender)
        let worded = notifications.shownObject(request: request)
        XCTAssertEqual(NotificationCoordinator.localNotificationBody(title: worded.title, body: worded.body),
                       title + ": Hello, this is Bilal")

        XCTAssertEqual(NotificationCoordinator.localNotificationBody(title: "Isa", body: "See you at six"),
                       "Isa: See you at six")
    }

    /// SEC-05, I3: a contact's chat, the contact with a photo, and a group, in the coordinator's Realm.
    private func chats() throws -> (contact: OCTChat, group: OCTChat) {
        let realmManager = try XCTUnwrap(self.realmManager, "no coordinator yet")
        let realm: RLMRealm = realmManager.realm
        let contact = try NotifyLevelTests.appClass("OCTChat", as: OCTChat.Type.self).init()
        realmManager.add(contact)
        let friend = try NotifyLevelTests.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = String(repeating: "E1", count: 32)
        friend.nickname = "Amina"
        friend.name = "Amina"
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        let photo = UIGraphicsImageRenderer(size: CGSize(width: 4, height: 4), format: format).image { context in
            UIColor.gray.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 4, height: 4))
        }
        friend.avatarData = UIImagePNGRepresentation(photo)
        realm.beginWriteTransaction()
        realm.add(friend)
        contact.friends.add(friend)
        try realm.commitWriteTransaction()

        let group = try NotifyLevelTests.appClass("OCTChat", as: OCTChat.Type.self).init()
        group.isGroup = true
        group.groupNumber = 4
        group.groupName = "Book club"
        group.groupChatIdHex = String(repeating: "C3", count: 32)
        realmManager.add(group)
        return (contact, group)
    }

    /// A text in `chat` as objcTox keeps it: ours, or a member's under the name it came with.
    private func text(in chat: OCTChat, by member: String? = nil) throws -> OCTMessageAbstract {
        let message = try NotifyLevelTests.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        let words = try NotifyLevelTests.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        words.text = "See you at six"
        if let member = member {
            message.groupSenderPeerId = 3
            words.groupPeerName = member
        }
        message.messageText = words
        return message
    }

    /// A reaction to our message by the level: No text says only that one came, under the contact or the group, with
    /// the photo; No sender name says what it was under "Khandaq", without the photo or who reacted; Normal says it
    /// under the contact or the group, and in a group who reacted. At Off nothing is told (the next test).
    func testAReactionInTheAppFollowsTheLevel() throws {
        let notifications = try coordinator()
        let (contact, group) = try chats()
        let toContact = try text(in: contact)
        let toGroup = try text(in: group)
        let emoji = "\u{1F44D}"
        let line = PushPreviewText.reactionBody(emoji: emoji, reactedKind: .text, text: "See you at six",
                                                language: AppLanguage.current)
        let newReaction = PushPreviewText.strings(AppLanguage.current).newReaction

        keep(level: .noText)
        let contactNoText = notifications.shownObject(reactionTo: toContact, emoji: emoji, reactorName: nil)
        XCTAssertEqual(contactNoText.title, "Amina")
        XCTAssertEqual(contactNoText.body, newReaction)
        XCTAssertNotNil(contactNoText.icon, "the contact's photo is not shown at No text")
        let groupNoText = notifications.shownObject(reactionTo: toGroup, emoji: emoji, reactorName: "Bilal")
        XCTAssertEqual(groupNoText.title, "Book club")
        XCTAssertEqual(groupNoText.body, newReaction)
        XCTAssertNotNil(groupNoText.tile)

        keep(level: .noSender)
        let contactNameless = notifications.shownObject(reactionTo: toContact, emoji: emoji, reactorName: nil)
        XCTAssertEqual(contactNameless.title, "Khandaq")
        XCTAssertEqual(contactNameless.body, line)
        XCTAssertNil(contactNameless.icon, "the contact's photo is shown at No sender name")
        XCTAssertNil(contactNameless.tile)
        let groupNameless = notifications.shownObject(reactionTo: toGroup, emoji: emoji, reactorName: "Bilal")
        XCTAssertEqual(groupNameless.title, "Khandaq")
        XCTAssertEqual(groupNameless.body, line, "who reacted is named at No sender name")
        XCTAssertNil(groupNameless.tile)

        keep(level: .normal)
        let contactWhole = notifications.shownObject(reactionTo: toContact, emoji: emoji, reactorName: nil)
        XCTAssertEqual(contactWhole.title, "Amina")
        XCTAssertEqual(contactWhole.body, line)
        XCTAssertNotNil(contactWhole.icon)
        let groupWhole = notifications.shownObject(reactionTo: toGroup, emoji: emoji, reactorName: "Bilal")
        XCTAssertEqual(groupWhole.title, "Book club")
        XCTAssertEqual(groupWhole.body, NameDisplay.isolate("Bilal") + ": " + line)
    }

    /// At Off nothing is told: what the app tells of in a band or a notification waits in one queue, and the queue's
    /// one door asks the level before anything joins it. The call's notification keeps its own rule, tested below.
    func testAtOffNothingJoinsTheQueueOfWhatIsTold() throws {
        let source = try NotifyLevelTests.source("Antidote/NotificationCoordinator.swift")
        let door = try XCTUnwrap(source.range(of: "func enqueueNotification(_ notification: NotificationType) {"))
        let join = try XCTUnwrap(source.range(of: "notificationQueue.append(notification)",
                                              range: door.upperBound..<source.endIndex))
        let before = source[door.upperBound..<join.lowerBound]
        let ask = try XCTUnwrap(before.range(of: "guard userDefaults.notificationLevel != .off else {"),
                                "the door of the queue does not ask the level")
        XCTAssertTrue(before[ask.upperBound...].trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("return\n"))
        let ahead = before[..<ask.lowerBound].split(separator: "\n").map { $0.trimmingCharacters(in: .whitespaces) }
        XCTAssertTrue(ahead.allSatisfy { $0.isEmpty || $0.hasPrefix("//") },
                      "something comes before the level is asked")
        XCTAssertEqual(source.components(separatedBy: "notificationQueue.append(").count, 2,
                       "the queue has another door")
    }

    /// A group's message names who wrote only at Normal: No text says "New message" under the group, No sender name
    /// the words alone under "Khandaq".
    func testAGroupsMessageNamesWhoWroteOnlyAtNormal() throws {
        let notifications = try coordinator()
        let message = try text(in: chats().group, by: "Bilal")

        keep(level: .noText)
        let bare = notifications.shownObject(message: message)
        XCTAssertEqual(bare.title, "Book club")
        XCTAssertEqual(bare.body, String(localized: "notification_new_message"))

        keep(level: .noSender)
        let nameless = notifications.shownObject(message: message)
        XCTAssertEqual(nameless.title, "Khandaq")
        XCTAssertEqual(nameless.body, "See you at six", "who wrote is named at No sender name")
        XCTAssertNil(nameless.tile)

        keep(level: .normal)
        let whole = notifications.shownObject(message: message)
        XCTAssertEqual(whole.title, "Book club")
        XCTAssertEqual(whole.body, NameDisplay.isolate("Bilal") + ": See you at six")
    }

    /// KHANDAQ (GRP-16, docs/PARITY.md): the row of a member's file is written as its offer comes, loading with no path
    /// yet, and tells of itself as it is written. At each level the app tells of it what it tells once the BEGIN gave
    /// it its path and once it is here: the kind its name says, never anything of its path.
    func testAMembersFileAtItsOfferIsToldAsOnceItsPathCame() throws {
        let notifications = try coordinator()
        let group = try chats().group
        let kinds: [(String, PushPreview.Kind)] = [("sea.jpg", .photo), ("lesson.mp4", .video),
                                                   ("voice_1a2b3c4d.file.m4a", .voice), ("notes.pdf", .file)]
        for (name, kind) in kinds {
            let message = try NotifyLevelTests.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = group.uniqueIdentifier
            message.groupSenderPeerId = 3
            let file = try NotifyLevelTests.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = name
            file.fileType = .loading
            file.groupSenderPubkey = String(repeating: "c3", count: 32)
            message.messageFile = file
            XCTAssertNil(file.filePath(), "\(name): a row at its offer has a path")
            for level in [NotifyLevel.noText, .noSender, .normal] {
                keep(level: level)
                let atOffer = notifications.shownObject(message: message)
                file.internalFilePath = "Documents/notify-level-tests/\(name)"
                let withPath = notifications.shownObject(message: message)
                file.fileType = .ready
                let here = notifications.shownObject(message: message)
                file.fileType = .loading
                file.internalFilePath = nil
                for (told, when) in [(withPath, "with its path"), (here, "here")] {
                    XCTAssertEqual(told.title, atOffer.title, "\(name) at \(level) \(when)")
                    XCTAssertEqual(told.body, atOffer.body, "\(name) at \(level) \(when)")
                }
                if level == .noSender {
                    XCTAssertEqual(atOffer.body, PushPreviewText.messageBody(kind: kind, text: NameDisplay.text(name),
                                                                             language: AppLanguage.current),
                                   "\(name) is not told by its kind")
                }
            }
        }
    }

    /// The extension reads the level the app mirrors into the Keychain the two share; with none mirrored, the level
    /// "show message preview" maps to, as a phone from before the levels has. The items are put back as they were.
    func testTheExtensionReadsTheLevelTheAppMirrors() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        let accounts = ["level", "show", "lang"]
        let kept = NotifyLevelTests.previewItems(accounts)
        defer {
            NotifyLevelTests.putBack(kept, of: accounts)
        }
        PushPreviewStore.mirror(showContent: true, language: "en")
        for level in [NotifyLevel.off, .noText, .noSender, .normal] {
            PushPreviewStore.mirror(level: level)
            XCTAssertEqual(PushPreviewStore.level(), level, "the extension does not read the level mirrored")
        }

        NotifyLevelTests.removePreviewItems(["level"])
        XCTAssertEqual(PushPreviewStore.level(), .normal)
        PushPreviewStore.mirror(showContent: false, language: "en")
        XCTAssertEqual(PushPreviewStore.level(), .noText)
    }

    /// SEC-05: the extension's items are the main space's. A language picked in the main space goes into them with
    /// the main space's level, preview setting, Hide emoji of living beings and Only when someone mentions you; one
    /// picked while the second space is open goes in alone, as the language is the device's, and the second space's
    /// settings stay in it. The space, the language, the settings and the items are put back as they were.
    func testALanguagePickedInTheSecondSpaceLeavesTheMainSpacesItems() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        let accounts = ["show", "lang", "level", "living", "mentions"]
        let keptItems = NotifyLevelTests.previewItems(accounts)
        let languageBefore = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        let systemBefore = UserDefaults.standard.object(forKey: AppLanguage.systemLanguagesKey)
        let spacesBefore = LockSession.spacesOn
        let preview = try NotifyLevelTests.appClass("OCTPushPreview", as: OCTPushPreview.Type.self)
        if self.preview == nil {
            pushRegisteredBefore = preview.ownPushRegistered
            pushOffBefore = preview.ownPushOff
        }
        self.preview = preview
        let secondBefore = preview.secondPushRegistered
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("notify-level-\(UUID().uuidString)",
                                                                                 isDirectory: true)
        defer {
            OpenSpace.current?.close()
            preview.secondPushRegistered = secondBefore
            LockSession.spacesOn = spacesBefore
            try? FileManager.default.removeItem(at: root)
            UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
            UserDefaults.standard.set(systemBefore, forKey: AppLanguage.systemLanguagesKey)
            AppLanguage.applyAtLaunch()
            NotifyLevelTests.putBack(keptItems, of: accounts)
        }

        // The main space at No sender name with every switch off; the items hold the other values before the pick.
        keep(level: .noSender)
        for key in [NotifyLevelTests.previewKey, NotifyLevelTests.livingKey, NotifyLevelTests.mentionsKey] {
            UserDefaults.standard.set(false, forKey: key)
        }
        PushPreviewStore.mirror(showContent: true, language: "ru")
        PushPreviewStore.mirror(level: .normal)
        PushPreviewStore.mirror(hidesLivingBeings: true)
        PushPreviewStore.mirror(groupMentionsOnly: true)
        AppLanguage.set("en")
        XCTAssertEqual(PushPreviewStore.language(), "en", "the main space's pick")
        XCTAssertFalse(PushPreviewStore.showsContent(), "the main space's preview setting")
        XCTAssertEqual(PushPreviewStore.level(), .noSender, "the main space's level")
        XCTAssertFalse(PushPreviewStore.hidesLivingBeings(), "the main space's Hide emoji of living beings")
        XCTAssertFalse(PushPreviewStore.groupMentionsOnly(), "the main space's Only when someone mentions you")

        // The second space open, each of its settings the other way.
        LockSession.spacesOn = true
        let folders = SpaceFolders(support: root.appendingPathComponent("support"),
                                   temporary: root.appendingPathComponent("tmp"))
        let space = try XCTUnwrap(OpenSpace.open(id: Data(repeating: 3, count: 16), sk: Data(repeating: 8, count: 32),
                                                 folders: folders))
        space.settings.set(NotifyLevel.normal.rawValue, forKey: NotifyLevelTests.levelKey)
        for key in [NotifyLevelTests.previewKey, NotifyLevelTests.livingKey, NotifyLevelTests.mentionsKey] {
            space.settings.set(true, forKey: key)
        }
        XCTAssertEqual(UserDefaultsManager().notificationLevel, .normal, "the second space's own level")
        AppLanguage.set("ru")
        XCTAssertEqual(PushPreviewStore.language(), "ru", "the language picked in the second space")
        XCTAssertFalse(PushPreviewStore.showsContent(), "the second space's preview setting went into the main's item")
        XCTAssertEqual(PushPreviewStore.level(), .noSender, "the second space's level went into the main's item")
        XCTAssertFalse(PushPreviewStore.hidesLivingBeings(), "the second space's Hide emoji went into the main's item")
        XCTAssertFalse(PushPreviewStore.groupMentionsOnly(), "the second space's mentions went into the main's item")
    }

    /// A call's notification says "Incoming call" at every level but Off: under who calls, with their picture, at No
    /// text and Normal, and under "Khandaq" without one at No sender name. At Off there is none.
    func testACallsNotificationSaysIncomingCallAtEveryLevelButOff() throws {
        let notifications = try coordinator()
        let incoming = String(localized: "air_call_incoming")
        keep(level: .off)
        XCTAssertNil(notifications.callNotificationObject(caller: "Amina", userInfo: "no-such-call"))
        for level in [NotifyLevel.noText, .normal] {
            keep(level: level)
            let named = try XCTUnwrap(notifications.callNotificationObject(caller: "Amina", userInfo: "no-such-call"),
                                      "\(level)")
            XCTAssertEqual(named.title, "Amina", "\(level)")
            XCTAssertEqual(named.body, incoming, "\(level)")
            XCTAssertNotNil(named.icon, "\(level)")
        }
        keep(level: .noSender)
        let nameless = try XCTUnwrap(notifications.callNotificationObject(caller: "Amina", userInfo: "no-such-call"))
        XCTAssertEqual(nameless.title, "Khandaq")
        XCTAssertEqual(nameless.body, incoming)
        XCTAssertNil(nameless.icon)
    }

    /// Settings > Notifications offers the four levels in the order of every client, the one kept chosen.
    func testNotificationsOffersTheFourLevels() {
        keep(level: .noSender)
        let screen = AirNotificationsController()
        screen.loadViewIfNeeded()
        XCTAssertEqual(screen.levelRows.map { $0.accessibilityIdentifier ?? "" },
                       ["settings.level.0", "settings.level.1", "settings.level.2", "settings.level.3"])
        XCTAssertEqual(screen.levelRows.map { $0.isSelected }, [false, false, true, false])
        XCTAssertEqual(screen.levelRows.map { $0.accessibilityLabel ?? "" },
                       ["air_notify_level_off", "air_notify_level_no_text", "air_notify_level_no_sender",
                        "air_notify_level_normal"].map { String(localized: $0) })
    }

    // MARK: Off registers no push (SEC-05)

    /// What the app asked of Firebase; a deletion and a fetch come back when the test says.
    final class TokenOpsRecord {
        var token: String? = "fcm-token-before-off-12"
        private(set) var autoInit: [Bool] = []
        private(set) var deletes = 0
        private(set) var fetches = 0
        private var pendingDelete: ((Bool) -> Void)?
        private var pendingFetch: ((String?) -> Void)?

        var ops: PushTokenOps {
            return PushTokenOps(setAutoInit: { [unowned self] on in self.autoInit.append(on) },
                                current: { [unowned self] in self.token },
                                delete: { [unowned self] done in
                                    self.deletes += 1
                                    self.pendingDelete = done
                                },
                                fetch: { [unowned self] done in
                                    self.fetches += 1
                                    self.pendingFetch = done
                                })
        }

        func finishDelete(_ deleted: Bool) {
            let done = pendingDelete
            pendingDelete = nil
            done?(deleted)
        }

        func finishFetch(_ token: String?) {
            let done = pendingFetch
            pendingFetch = nil
            done?(token)
        }
    }

    /// The app's manager on Firebase calls of the test's own, the main space registering push, at `level`.
    private func pushAt(_ level: NotifyLevel) throws -> (KhandaqPushManager, TokenOpsRecord, OCTPushPreview.Type) {
        let preview = try NotifyLevelTests.appClass("OCTPushPreview", as: OCTPushPreview.Type.self)
        if self.preview == nil {
            pushRegisteredBefore = preview.ownPushRegistered
            pushOffBefore = preview.ownPushOff
        }
        self.preview = preview
        preview.ownPushRegistered = true
        let record = TokenOpsRecord()
        tokenOps = record
        KhandaqPushManager.shared.tokenOps = record.ops
        KhandaqPushManager.launched(mainLevel: level)
        return (KhandaqPushManager.shared, record, preview)
    }

    private func drainMain() {
        let drained = expectation(description: "the main queue")
        DispatchQueue.main.async {
            drained.fulfill()
        }
        wait(for: [drained], timeout: 5)
    }

    private var applied: String? {
        return UserDefaults.standard.string(forKey: KhandaqPushManager.appliedTokenKey)
    }

    /// objcTox's rule: the token our address carries goes only while the open profile registers push and its level
    /// is not Off; packet 181 and the packets 190 with it ask it (OCTOwnFCMToken).
    func testAtOffOurAddressCarriesNoToken() throws {
        let (_, _, preview) = try pushAt(.normal)
        XCTAssertEqual(preview.ownWakeToken("fcm-token-value-12"), "fcm-token-value-12")
        preview.ownPushOff = true
        XCTAssertNil(preview.ownWakeToken("fcm-token-value-12"), "at Off a contact gets our address")
        preview.ownPushRegistered = false
        XCTAssertNil(preview.ownWakeToken("fcm-token-value-12"))
        preview.ownPushOff = false
        XCTAssertNil(preview.ownWakeToken("fcm-token-value-12"), "the second space gives an address")
        XCTAssertNil(preview.ownWakeToken(nil))
    }

    /// Off chosen: no address for contacts, Firebase makes no token, the one the address they hold names is deleted,
    /// and a token that comes while at Off is not given out. Off again asks nothing more.
    func testOffGivesNoAddressAndDeletesTheToken() throws {
        let (manager, record, preview) = try pushAt(.normal)
        UserDefaults.standard.set("fcm-token-before-off-12", forKey: KhandaqPushManager.appliedTokenKey)

        manager.levelChanged(.off)
        XCTAssertTrue(preview.ownPushOff)
        XCTAssertNil(preview.ownWakeToken("fcm-token-before-off-12"), "at Off a contact gets our address")
        XCTAssertEqual(record.autoInit, [false])
        XCTAssertEqual(record.deletes, 1, "at Off the token contacts hold is not deleted")
        XCTAssertNil(applied)

        manager.applyNotificationTokenAuto("fcm-token-came-at-off-12")
        XCTAssertNil(applied, "a token that came at Off was given out")

        manager.levelChanged(.off)
        XCTAssertEqual(record.deletes, 1)
        XCTAssertEqual(record.autoInit, [false])
        record.token = nil
        record.finishDelete(true)
        drainMain()
        XCTAssertEqual(record.fetches, 0)
    }

    /// Off left: Firebase makes tokens again, a new one is asked for and given out (applied, then broadcast by a
    /// session), and contacts get an address again.
    func testLeavingOffGivesANewToken() throws {
        let (manager, record, preview) = try pushAt(.off)
        record.token = nil

        manager.levelChanged(.noText)
        XCTAssertFalse(preview.ownPushOff)
        XCTAssertEqual(record.autoInit, [true])
        XCTAssertEqual(record.fetches, 1, "leaving Off asks for no token")
        XCTAssertEqual(record.deletes, 0)
        record.finishFetch("fcm-token-after-off-12")
        drainMain()
        XCTAssertEqual(applied, "fcm-token-after-off-12")
        XCTAssertEqual(preview.ownWakeToken("fcm-token-after-off-12"), "fcm-token-after-off-12")

        manager.levelChanged(.normal)
        XCTAssertEqual(record.fetches, 1, "a level that is not Off for another asked again")
    }

    /// Off, then not Off before the deletion came back: the token is asked for once the deletion is done, never the
    /// one being deleted.
    func testATokenAskedForWhileOneIsDeletedWaitsForIt() throws {
        let (manager, record, _) = try pushAt(.normal)
        manager.levelChanged(.off)
        XCTAssertEqual(record.deletes, 1)

        manager.levelChanged(.normal)
        XCTAssertEqual(record.fetches, 0, "a token asked for while the old one is being deleted")
        record.token = nil
        record.finishDelete(true)
        drainMain()
        XCTAssertEqual(record.fetches, 1)
        record.finishFetch("fcm-token-after-off-12")
        drainMain()
        XCTAssertEqual(applied, "fcm-token-after-off-12")
    }

    /// A launch at Off: Firebase, once configured, makes no token and deletes one left from before (a deletion that
    /// did not go, or Off chosen by an app before SEC-05). At the other levels it makes tokens and deletes none.
    func testALaunchAtOffDeletesATokenLeftFromBefore() throws {
        let (manager, record, preview) = try pushAt(.off)
        XCTAssertTrue(preview.ownPushOff)
        manager.firebaseConfigured()
        XCTAssertEqual(record.autoInit, [false])
        XCTAssertEqual(record.deletes, 1, "a token left from before stays at Off")
        record.token = nil
        record.finishDelete(true)
        drainMain()

        KhandaqPushManager.launched(mainLevel: .noSender)
        XCTAssertFalse(preview.ownPushOff)
        record.token = "fcm-token-value-12"
        manager.firebaseConfigured()
        XCTAssertEqual(record.autoInit, [false, true])
        XCTAssertEqual(record.deletes, 1)
    }

    /// Where the rule is used: both of objcTox's own token helpers ask it, the main space's level reaches the manager
    /// when it is set, and a launch gives it the level and Firebase before anything gives an address.
    func testEveryWayOutOfOurAddressAsksTheLevel() throws {
        let objcTox = "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/"
        for file in [objcTox + "OCTSubmanagerChatsImpl.m", objcTox + "OCTSubmanagerFriendsImpl.m"] {
            let source = try NotifyLevelTests.source(file)
            let helper = try XCTUnwrap(source.range(of: "static inline NSString *OCTOwnFCMToken(void)"), file)
            let body = source[helper.upperBound...].prefix { $0 != "}" }
            XCTAssertTrue(body.contains("[OCTPushPreview ownWakeToken:[FIRMessaging messaging].FCMToken]"), file)
            XCTAssertEqual(source.components(separatedBy: "[FIRMessaging messaging].FCMToken").count, 2,
                           "\(file) reads the token outside OCTOwnFCMToken")
        }
        let defaults = try NotifyLevelTests.source("Antidote/UserDefaultsManager.swift")
        let setter = try XCTUnwrap(defaults.range(of: "PushNameMirror.levelChanged(newValue)"))
        let handedOn = "KhandaqPushManager.shared.levelChanged(newValue)"
        XCTAssertTrue(defaults[setter.upperBound...].prefix(200).contains(handedOn))
        let delegate = try NotifyLevelTests.source("Antidote/AppDelegate.swift")
        let atLaunch = "KhandaqPushManager.launched(mainLevel: UserDefaultsManager().notificationLevel)"
        let launched = try XCTUnwrap(delegate.range(of: atLaunch))
        let configure = try XCTUnwrap(delegate.range(of: "self?.configureFirebaseAndNotifications(application)"))
        XCTAssertLessThan(launched.lowerBound, configure.lowerBound)
        let configured = try XCTUnwrap(delegate.range(of: "KhandaqPushManager.shared.firebaseConfigured()"))
        let firebase = try XCTUnwrap(delegate.range(of: "FirebaseApp.configure()"))
        XCTAssertLessThan(firebase.lowerBound, configured.lowerBound)
        XCTAssertTrue(delegate.contains("OCTPushPreview.ownWakeToken(Messaging.messaging().fcmToken)"))
    }

    /// A file of khandaq-ios in the checkout the tests were built from.
    private static func source(_ path: String) throws -> String {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .appendingPathComponent(path)
        return try String(contentsOf: url, encoding: .utf8)
    }

    /// SEC-05, I3: every copy of the extension's Keychain items of `accounts`: its group, protection and value.
    private static func previewItems(_ accounts: [String]) -> [[String: Any]] {
        var items: [[String: Any]] = []
        for account in accounts {
            let query: [String: Any] = [
                kSecClass as String: kSecClassGenericPassword,
                kSecAttrService as String: PushPreviewStore.service,
                kSecAttrAccount as String: account,
                kSecReturnAttributes as String: true,
                kSecReturnData as String: true,
                kSecMatchLimit as String: kSecMatchLimitAll,
            ]
            var found: CFTypeRef?
            guard SecItemCopyMatching(query as CFDictionary, &found) == errSecSuccess,
                  let copies = found as? [[String: Any]] else {
                continue
            }
            for copy in copies {
                var item: [String: Any] = [kSecAttrAccount as String: account]
                for key in [kSecAttrAccessGroup, kSecAttrAccessible, kSecValueData] {
                    item[key as String] = copy[key as String]
                }
                items.append(item)
            }
        }
        return items
    }

    /// Every copy of the items of `accounts`, in whichever group.
    private static func removePreviewItems(_ accounts: [String]) {
        for account in accounts {
            let query: [String: Any] = [
                kSecClass as String: kSecClassGenericPassword,
                kSecAttrService as String: PushPreviewStore.service,
                kSecAttrAccount as String: account,
            ]
            SecItemDelete(query as CFDictionary)
        }
    }

    /// The items of `accounts` as previewItems kept them, in place of what a test wrote.
    private static func putBack(_ items: [[String: Any]], of accounts: [String]) {
        removePreviewItems(accounts)
        for item in items {
            var add = item
            add[kSecClass as String] = kSecClassGenericPassword
            add[kSecAttrService as String] = PushPreviewStore.service
            XCTAssertEqual(SecItemAdd(add as CFDictionary, nil), errSecSuccess, "an item was not put back")
        }
    }

    static func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    /// tools/spaces/spaces_vectors.json in the checkout the tests were built from.
    private static func cases(_ name: String) throws -> [[String: Any]] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/spaces/spaces_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        return try XCTUnwrap(vectors[name] as? [[String: Any]], name)
    }
}
