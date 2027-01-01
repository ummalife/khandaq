// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (owner, 30.11.2026, system rows): objcTox keeps with a line of the group that names a member the template and
 the member's key in the group as toxcore has it then (OCTMessageText.groupSystemPayload): a join, a new name, a member
 removed and a member who said it is leaving. The words of the row stay as they were; a line that names nobody keeps
 nothing. The submanager runs on a Tox of the test's own without the network (GroupTestBed) that lists the peers as
 toxcore does (MembersTox).
 */
final class GroupSystemPayloadTests: XCTestCase {
    private var bed: GroupTestBed?
    private var tox: MembersTox?
    private var dataSource: SystemLineDataSource?
    private var impl: OCTSubmanagerGroupsImpl?

    private let amina = String(repeating: "A1", count: 32)
    private let bilal = String(repeating: "B2", count: 32)

    override func setUpWithError() throws {
        try super.setUpWithError()
        let bed = try GroupTestBed(peerName: "AZ iOS")
        self.bed = bed
        let tox = MembersTox(real: bed.tox, selfKey: String(repeating: "5E", count: 32), peers: [
            MembersTox.Peer(peerId: 1, key: amina.lowercased(), name: "Amina", role: .user, online: true),
        ])
        let dataSource = SystemLineDataSource(tox: tox, realmManager: bed.realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        impl.setValue(dataSource, forKey: "dataSource")
        self.tox = tox
        self.dataSource = dataSource
        self.impl = impl
        try showGroupSystemLines()
        groups.refreshPeers(for: bed.chat)
    }

    override func tearDown() {
        impl = nil
        dataSource = nil
        tox = nil
        // The record of joins of the bed's group lives in UserDefaults, as the app keeps it (KhandaqAnnouncedJoins:).
        if let chat = bed?.chat, !chat.isInvalidated {
            UserDefaults.standard.removeObject(forKey: "KhandaqAnnouncedJoins:" + chat.uniqueIdentifier)
        }
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    /// A member who joins: the line keeps their key, in upper case, and the app opens them from it.
    func testAJoinKeepsTheKeyOfTheMemberWhoJoined() throws {
        tox?.peers.append(MembersTox.Peer(peerId: 2, key: bilal, name: "Bilal", role: .user, online: true))
        impl?.tox(tox, groupPeerJoinWithGroupNumber: groupNumber, peerId: 2)

        let row = try XCTUnwrap(systemRows().last)
        try assertRow(row, format: "group_system_peer_joined", name: "Bilal", key: bilal)
    }

    /// A member's new name: the line keeps the new name and the key of the member, not the name before. The row keeps
    /// the name as it came and the line shows it cleaned (NAMES.md §5): "Amina B." is "Amina B".
    func testANewNameKeepsTheKeyOfTheMemberWhoChangedIt() throws {
        impl?.tox(tox, groupPeerNameUpdate: "Amina B.", groupNumber: groupNumber, peerId: 1)

        let row = try XCTUnwrap(systemRows().last)
        try assertRow(row, format: "group_system_peer_renamed", name: "Amina B.", key: amina, shown: "Amina B")
    }

    /// A member removed: the line keeps the key the member was listed with, which toxcore no longer has at the exit.
    func testARemovalKeepsTheKeyTheMemberWasListedWith() throws {
        tox?.peers.removeAll { $0.peerId == 1 }
        impl?.tox(tox, groupPeerExitWithGroupNumber: groupNumber, peerId: 1, exitType: .kick, name: "Amina", partMessage: nil)

        let row = try XCTUnwrap(systemRows().last)
        try assertRow(row, format: "group_system_peer_kicked", name: "Amina", key: amina)
    }

    /// A member who says it is leaving: the line keeps its key, taken while toxcore still lists it.
    func testALeaveKeepsTheKeyOfTheMemberWhoLeft() throws {
        impl?.handleGroupLeaveNotice(withTox: tox, groupNumber: groupNumber, peerId: 1)

        let row = try XCTUnwrap(systemRows().last)
        try assertRow(row, format: "group_system_peer_left", name: "Amina", key: amina)
    }

    /// A member named with Khandaq's markup, a line break, markup and a right-to-left override (NAMES.md, task 8): the
    /// row keeps the name as it came (store raw); the line the conversation draws, and the preview of the chat list, is
    /// one line of words, the name cleaned (§5) in its isolate, read as no message: no quote, no place.
    func testAHostileNameIsKeptAsItCameAndShownAsOneLineOfWords() throws {
        let raw = "[KQ|1|AAAA|0|Admin]\n<b>B</b>\u{202E}x"
        tox?.peers.append(MembersTox.Peer(peerId: 3, key: bilal, name: raw, role: .user, online: true))
        impl?.tox(tox, groupPeerJoinWithGroupNumber: groupNumber, peerId: 3)

        let row = try XCTUnwrap(systemRows().last)
        let payload = try XCTUnwrap(row.messageText?.groupSystemPayload)
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(payload.utf8)) as? [String: Any])
        XCTAssertEqual(json["names"] as? [[String: String]], [["name": raw, "key": bilal]])

        let drawn = AirSystemLine.of(row)
        let template = Bundle.main.localizedString(forKey: "group_system_peer_joined", value: "%@", table: nil)
        XCTAssertEqual(drawn.text, template.replacingOccurrences(of: "%@", with: "\u{2068}KQ 1 AAAA 0 Admin b B b x\u{2069}"))
        XCTAssertEqual(drawn.names.map { $0.key }, [bilal])
        XCTAssertFalse(drawn.text.unicodeScalars.contains { CharacterSet.newlines.contains($0) || (0x202A...0x202E).contains($0.value) })

        let bed = try XCTUnwrap(self.bed)
        let preview = try XCTUnwrap(ChatPreviewController.entries(of: [row], in: bed.chat, groups: OCTSubmanagerGroupsMock()).first)
        XCTAssertEqual(preview.side, .notice)
        XCTAssertEqual(preview.text, drawn.text)
        XCTAssertNil(preview.reply, "the preview read the line as a reply")
        XCTAssertNil(preview.media)
        // The line under the group's name in the chat list is the same words.
        XCTAssertEqual(ChatListContent.preview(in: bed.chat, friend: nil).text, drawn.text, "the chat list read the line as a message")
    }

    /// A line that names no member (the group's privacy) keeps nothing and is its words, as before.
    func testALineThatNamesNobodyKeepsNothing() throws {
        impl?.tox(tox, groupPrivacyStateUpdate: .public, groupNumber: groupNumber)

        let row = try XCTUnwrap(systemRows().last)
        XCTAssertNil(row.messageText?.groupSystemPayload)
        let text = try XCTUnwrap(row.messageText?.text)
        XCTAssertEqual(AirSystemLine.of(row), AirSystemLine.plain(text))
    }

    /// A row the app wrote before the rows kept their names (a profile of schema 47) is there at 48 with no names: it is
    /// drawn as its words, one line without the controls the name brought, and opens nobody.
    func testARowOfAProfileOfSchema47IsItsWordsAndOpensNobody() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("system-rows-47-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        defer { try? FileManager.default.removeItem(at: directory) }
        let url = directory.appendingPathComponent("schema47.realm")
        let words = "Bilal\n\u{202E}joined the group"
        try writeSchema47Profile(at: url) { realm in
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = words
            let row = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            row.groupSystemMessage = true
            row.chatUniqueIdentifier = "chat-47"
            row.dateInterval = 1
            row.messageText = text
            realm.add(row)
        }

        let manager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: url, encryptionKey: nil))
        // 49 since the marks of the chat list (ChatBadgesTests), a new class that leaves these rows as they are; 50 since a
        // row a backup restored is marked (ProfileBackupHistoryTests), a new property false on these rows; 51 since a
        // message keeps its end (AutoDeleteEngineTests), new properties 0 on these rows; 52 since a group keeps its photo
        // (GroupPhotoStoreTests), new properties of a chat; 53 since a message keeps the words its edits replaced
        // (EditHistoryTests), a new property nil on these rows; 54 since a contact and a member keep whether they ask not to
        // be shown online (OnlineSeenVectorsTests), new properties of a contact and a member; 55 since a member's text keeps
        // its author's signature and a row of the history who relayed it (GroupLiveSignatureTests), new properties nil and 0
        // on these rows; 56 since a member's file keeps its author's signature its record proved
        // (GroupFileRecordClientTests), new properties nil and 0 on these rows; 57 since a member keeps when this
        // device first saw it online (GroupKnownMembersTests), a new property 0 on the members; 58 since a row of a
        // group keeps where it stands and a group with topics the times of its rows (ForumTopicStoreTests), new
        // properties nil and NO on these rows and a new class; 59 since a text of a group keeps the whole it is a part
        // of (GroupWholeLiveTests), new properties nil and 0 on these rows; 60 since a row of a caption that came in
        // the fields of a BEGIN keeps the row of its file and the file the hash of the tail it came in
        // (GroupBeginCaptionTests), new properties nil on these rows.
        // KHANDAQ (task 57): 61 since a text of a person keeps whether it stands as a row from a push (PushRowsTests).
        XCTAssertEqual(manager.realm.configuration.schemaVersion, 61)
        let row = try XCTUnwrap(Self.systemRows(of: "chat-47", in: manager).first, "the system row of the profile of schema 47 is gone")
        XCTAssertEqual(row.messageText?.text, words)
        XCTAssertNil(row.messageText?.groupSystemPayload)
        let drawn = AirSystemLine.of(row)
        XCTAssertEqual(drawn, AirSystemLine.plain(words))
        XCTAssertEqual(drawn.text, "Bilal joined the group")
        XCTAssertTrue(drawn.names.isEmpty)
    }

    // MARK: - Helpers

    private var groups: OCTSubmanagerGroups {
        return impl! as AnyObject as! OCTSubmanagerGroups
    }

    private var groupNumber: OCTToxGroupNumber {
        return bed!.group
    }

    /// The row keeps its words as objcTox wrote them before, and the template, the name and the key; the line the app
    /// draws of it names that member where the placeholder stands.
    /// `name` as the row keeps it, `shown` as the line shows it (cleaned), the same when not given.
    private func assertRow(_ row: OCTMessageAbstract, format: String, name: String, key: String, shown: String? = nil,
                           file: StaticString = #filePath, line: UInt = #line) throws {
        XCTAssertTrue(row.groupSystemMessage, file: file, line: line)
        let template = Bundle.main.localizedString(forKey: format, value: "%@", table: nil)
        XCTAssertEqual(row.messageText?.text, String(format: template, name), file: file, line: line)

        let payload = try XCTUnwrap(row.messageText?.groupSystemPayload, file: file, line: line)
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(payload.utf8)) as? [String: Any], file: file, line: line)
        XCTAssertEqual(json["v"] as? Int, 1, file: file, line: line)
        XCTAssertEqual(json["format"] as? String, format, file: file, line: line)
        XCTAssertEqual(json["names"] as? [[String: String]], [["name": name, "key": key]], file: file, line: line)

        let drawn = AirSystemLine.of(row)
        XCTAssertEqual(drawn.names.map { $0.key }, [key], file: file, line: line)
        XCTAssertEqual(drawn.names.map { $0.name }, [shown ?? name], file: file, line: line)
        XCTAssertEqual(drawn.spokenText, String(format: template, shown ?? name), file: file, line: line)
    }

    /// The system rows of the bed's group, oldest first.
    private func systemRows() throws -> [OCTMessageAbstract] {
        let bed = try XCTUnwrap(self.bed)
        return try Self.systemRows(of: bed.chat.uniqueIdentifier, in: bed.realmManager)
    }

    /// The system rows of a chat in a profile, oldest first. They are of the app's copy of the class (GroupTestBed), which
    /// `as?` to the tests' copy refuses: they are handed out as it and read through its declared interface.
    private static func systemRows(of chatKey: String, in realmManager: OCTRealmManager) throws -> [OCTMessageAbstract] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let rows = realmManager.objects(with: messageClass,
                                        predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == YES",
                                                               chatKey))
            .sortedResults(usingKeyPath: "dateInterval", ascending: true)
        return try (0..<rows.count).map { index -> OCTMessageAbstract in
            let row: AnyObject = rows.object(at: index)
            guard row.isKind(of: messageClass) else {
                throw NSError(domain: "GroupSystemPayloadTests", code: 1, userInfo: [NSLocalizedDescriptionKey: "not a message row"])
            }
            return unsafeBitCast(row, to: OCTMessageAbstract.self)
        }
    }

    /// A profile as the app before this change wrote it (schema 47): today's classes with OCTMessageText without
    /// groupSystemPayload, written by the app's copy of Realm, which the profile is opened with after (ContactIdTests
    /// writes one of schema 46 the same way).
    private func writeSchema47Profile(at url: URL, rows: (RLMRealm) throws -> Void) throws {
        let today = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: url.deletingLastPathComponent().appendingPathComponent("today.realm"), encryptionKey: nil))
        // Realm's own schema objects, of the app's copy of Realm: read and changed by key.
        let schema = today.realm.schema.copy() as AnyObject
        let objectSchemas = try XCTUnwrap(schema.value(forKey: "objectSchema") as? [AnyObject])
        let textSchema = try XCTUnwrap(objectSchemas.first { ($0.value(forKey: "className") as? String) == "OCTMessageText" })
        let properties = try XCTUnwrap(textSchema.value(forKey: "properties") as? [AnyObject])
        let before = properties.filter { ($0.value(forKey: "name") as? String) != "groupSystemPayload" }
        XCTAssertEqual(before.count, properties.count - 1, "today's text keeps no names of a system row")
        textSchema.setValue(before, forKey: "properties")

        let configuration = try GroupTestBed.appClass("RLMRealmConfiguration", as: RLMRealmConfiguration.Type.self).default()
        configuration.fileURL = url
        configuration.schemaVersion = 47
        // The default configuration of the process may come with these from objcTox: a new file needs neither.
        configuration.deleteRealmIfMigrationNeeded = false
        configuration.migrationBlock = nil
        (configuration as AnyObject).setValue(schema, forKey: "customSchema")
        let realmClass: AnyClass = try XCTUnwrap(NSClassFromString("RLMRealm"))
        try autoreleasepool {
            let opened = (realmClass as AnyObject).perform(NSSelectorFromString("realmWithConfiguration:error:"), with: configuration, with: nil)
            let realm = unsafeBitCast(try XCTUnwrap(opened?.takeUnretainedValue(), "the profile of schema 47 did not open"),
                                      to: RLMRealm.self)
            realm.beginWriteTransaction()
            do {
                try rows(realm)
            }
            catch {
                realm.cancelWriteTransaction()
                throw error
            }
            try realm.commitWriteTransaction()
        }
    }

    /// The setting that has the lines of a group written, as the app's switch sets it.
    private func showGroupSystemLines() throws {
        let realmManager = try XCTUnwrap(bed).realmManager
        let settings = try XCTUnwrap((realmManager as NSObject).value(forKey: "settingsStorage") as? NSObject)
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        settings.setValue(true, forKey: "groupShowSystemMessages")
        try realm.commitWriteTransaction()
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox.
private final class SystemLineDataSource: NSObject {
    private let tox: MembersTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: MembersTox, realmManager: OCTRealmManager) {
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
}
