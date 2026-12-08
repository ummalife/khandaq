// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I6; docs/DESIGN-spaces.md 9.2, 9.6, F9): the four levels of notifications on iOS, as Android's
 NotifyLevelTest. The rule is held to the "notify" vectors every client reads; a phone without a level gets the one
 "show message preview" maps to; the notification extension words a push by the level and keeps names only where the
 level shows them; the app's own notifications follow it, requests and invitations as the contract says.

 The level is set here through the raw key of the app's defaults and put back afterwards: never through the setting,
 which would write into the Keychain the extension shares with the app the tests run in.
 */
final class NotifyLevelTests: XCTestCase {
    private static let levelKey = "user-info/notification-level"
    private static let previewKey = "user-info/snow-notification-preview"
    /// The values the keys had, and the keys that had none (a nil put into the dictionary would take its key away).
    private var kept: [String: Any] = [:]
    private var absent: Set<String> = []
    private var folder: URL?
    /// What the coordinator reads, kept by the test: the coordinator holds it weakly, as the app's manager keeps its own.
    private var realmManager: OCTRealmManager?
    private var objects: OCTSubmanagerObjectsMock?

    override func setUp() {
        super.setUp()
        for key in [NotifyLevelTests.levelKey, NotifyLevelTests.previewKey] {
            if let value = UserDefaults.standard.object(forKey: key) {
                kept[key] = value
            } else {
                absent.insert(key)
            }
        }
    }

    override func tearDown() {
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
