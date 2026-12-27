// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest

/**
 KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 43 and 44): the screens of a group with topics find the rows
 of a place by the topic a row stands in (OCTMessageAbstract.forumTopic): the log of a topic, the newest message of each
 place in the list of topics, the unread of each place. The profile indexes the topic of a row, with no step of its
 schema: Realm adds an index to a file of the same version as it opens it.

 The tests hold that the profile the app opens indexes the topic of a row, and that a profile written without the index,
 as each build before this one wrote it, opens in the app with its rows and their places, is not moved aside, and has
 the index in its file once the app opened it: a profile of the version of today's code, which the app opens with no
 step of its schema, and one of version 58, the version the topics came with, which reaches today's by the steps since.
 */
final class ForumTopicIndexTests: XCTestCase {
    /// The version of the schema the topics came with, before today's: a profile of it was written without the index.
    private static let olderVersion: UInt64 = 58
    private static let group = "0102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F20"
    private static let lessons = "91afa260d5159acd"
    private static let news = "5e36ec6f20716a9c"
    private static let written: TimeInterval = 1_766_400_000

    private var directory: URL?

    override func setUpWithError() throws {
        try super.setUpWithError()
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("forum-topic-index-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
    }

    override func tearDown() {
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        directory = nil
        super.tearDown()
    }

    /// The profile the app opens indexes the topic of a row.
    func testTheTopicOfARowIsIndexedInTheProfileTheAppOpens() throws {
        let directory = try XCTUnwrap(self.directory)
        try autoreleasepool {
            let manager = try openAsTheApp(directory.appendingPathComponent("profile.realm"))
            XCTAssertEqual(try topicIndexed(in: manager.realm), true, "the profile the app opened has no index of the topic")
            manager.realm.invalidate()
        }
    }

    /// A profile of the version of today's code (the version the app's manager opens a profile at) written without the
    /// index opens in the app with its rows, each in its place, is not moved aside, and has the index in its file: no
    /// step of the schema.
    func testAProfileOfTodaysVersionWrittenWithoutTheIndexOpensWithItAndKeepsThePlacesOfItsRows() throws {
        try assertAProfileWrittenWithoutTheIndexOpensWithIt(version: nil)
    }

    /// A profile of version 58 written without the index opens the same way, by the steps of the schema since.
    func testAProfileOf58WrittenWithoutTheIndexOpensWithItAndKeepsThePlacesOfItsRows() throws {
        try assertAProfileWrittenWithoutTheIndexOpensWithIt(version: Self.olderVersion)
    }

    /// A profile written without the index at `version` (nil: the version of today's code) opens in the app with its
    /// rows, each in its place, is not moved aside, and has the index in its file.
    private func assertAProfileWrittenWithoutTheIndexOpensWithIt(version: UInt64?) throws {
        let directory = try XCTUnwrap(self.directory)
        let todayManager = try openAsTheApp(directory.appendingPathComponent("today.realm"))
        defer {
            todayManager.realm.invalidate()
        }
        let today: RLMRealm = todayManager.realm
        let current = today.configuration.schemaVersion
        let profileVersion = version ?? current
        XCTAssertGreaterThanOrEqual(current, profileVersion)
        let url = directory.appendingPathComponent("profile-\(profileVersion).realm")
        let chatId = UUID().uuidString
        let unindexed = try configuration(at: url, version: profileVersion, as: today)
        try autoreleasepool {
            let realm = try openRealm(unindexed)
            XCTAssertEqual(try topicIndexed(in: realm), false, "the profile was written with the index")
            realm.beginWriteTransaction()
            realm.add(try row("Of General", topic: nil, chatId: chatId, at: Self.written))
            realm.add(try row("Of Lessons", topic: Self.lessons, chatId: chatId, at: Self.written + 1))
            realm.add(try row("Of Lessons again", topic: Self.lessons, chatId: chatId, at: Self.written + 2))
            realm.add(try row("Of News", topic: Self.news, chatId: chatId, at: Self.written + 3))
            try realm.commitWriteTransaction()
            realm.invalidate()
        }
        XCTAssertEqual(try fileIndexesTopics(at: url, version: profileVersion), false,
                       "the profile was written with the index")

        try autoreleasepool {
            let manager = try openAsTheApp(url)
            XCTAssertEqual(try topicIndexed(in: manager.realm), true, "the app opened the profile without the index")
            let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
            let own = NSPredicate(format: "chatUniqueIdentifier == %@", chatId)
            func words(_ place: NSPredicate) -> [String] {
                let rows = messageClass.objects(in: manager.realm,
                                                with: NSCompoundPredicate(andPredicateWithSubpredicates: [own, place]))
                    .sortedResults(usingKeyPath: "dateInterval", ascending: true)
                // Objects of the app's classes, which a cast of this bundle would check against its own copies.
                return (0 ..< Int(rows.count)).compactMap {
                    unsafeBitCast(rows.object(at: UInt($0)) as AnyObject, to: OCTMessageAbstract.self).messageText?.text
                }
            }
            XCTAssertEqual(words(NSPredicate(format: "forumTopic == nil")), ["Of General"])
            XCTAssertEqual(words(NSPredicate(format: "forumTopic == %@", Self.lessons)), ["Of Lessons", "Of Lessons again"])
            XCTAssertEqual(words(NSPredicate(format: "forumTopic == %@", Self.news)), ["Of News"])
            manager.realm.invalidate()
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: url.path + ".corrupt"), "the profile was moved aside")
        XCTAssertEqual(try fileIndexesTopics(at: url, version: current), true,
                       "the profile the app opened has no index of the topic in its file")
    }

    // MARK: - Rows

    /// A text of the chat `chatId` in `topic` (nil: General), not yet written.
    private func row(_ words: String, topic: String?, chatId: String, at date: TimeInterval) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.uniqueIdentifier = UUID().uuidString
        text.text = words
        text.isDelivered = true
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = UUID().uuidString
        message.chatUniqueIdentifier = chatId
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = 9
        message.forumTopic = topic
        message.messageText = text
        return message
    }

    // MARK: - Profiles

    /// The app's realm manager of the profile at `url`.
    private func openAsTheApp(_ url: URL) throws -> OCTRealmManager {
        let managerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        return try XCTUnwrap(managerClass.init(databaseFileURL: url, encryptionKey: nil), "the profile did not open")
    }

    /// Whether the classes of `realm` index the topic of a row; nil when a row has no topic.
    private func topicIndexed(in realm: RLMRealm) throws -> Bool? {
        let objectSchemas = try XCTUnwrap(realm.schema.value(forKey: "objectSchema") as? [AnyObject])
        let rows = objectSchemas.first { ($0.value(forKey: "className") as? String) == "OCTMessageAbstract" }
        let properties = rows?.value(forKey: "properties") as? [AnyObject]
        let topic = properties?.first { ($0.value(forKey: "name") as? String) == "forumTopic" }
        return topic?.value(forKey: "indexed") as? Bool
    }

    /// The configuration of a profile at `url` of `version` with the classes of `today` without the index of the topic
    /// of a row: Realm's own schema objects, of the app's copy of Realm, copied (RLMSchema and RLMObjectSchema copy what
    /// they hold) and changed by key.
    private func configuration(at url: URL, version: UInt64, as today: RLMRealm) throws -> RLMRealmConfiguration {
        let schema = try XCTUnwrap(today.schema.copy() as? NSObject)
        let objectSchemas = try XCTUnwrap(schema.value(forKey: "objectSchema") as? [AnyObject])
        let isRows: (AnyObject) -> Bool = { ($0.value(forKey: "className") as? String) == "OCTMessageAbstract" }
        let rows = try XCTUnwrap(objectSchemas.first(where: isRows), "the profile has no rows")
        let properties = try XCTUnwrap(rows.value(forKey: "properties") as? [AnyObject])
        var found = 0
        let unindexed = try properties.map { property -> AnyObject in
            guard (property.value(forKey: "name") as? String) == "forumTopic" else {
                return property
            }
            let copy = try XCTUnwrap((property as? NSObject)?.copy() as? NSObject)
            copy.setValue(false, forKey: "indexed")
            found += 1
            return copy
        }
        XCTAssertEqual(found, 1, "a row has no topic")
        rows.setValue(unindexed, forKey: "properties")

        let configuration = try GroupTestBed.appClass("RLMRealmConfiguration", as: RLMRealmConfiguration.Type.self)
            .default()
        configuration.fileURL = url
        configuration.schemaVersion = version
        configuration.encryptionKey = nil
        // The default configuration of the process may come with these from objcTox: the profile written here needs
        // neither.
        configuration.deleteRealmIfMigrationNeeded = false
        configuration.migrationBlock = nil
        (configuration as AnyObject).setValue(schema, forKey: "customSchema")
        return configuration
    }

    /// Whether the file at `url` indexes the topic of a row, as Realm reads the classes of the file itself (an open of
    /// it without classes of its own, RLMRealmConfiguration.dynamic, which changes nothing of the file), at `version`,
    /// the version of the file.
    private func fileIndexesTopics(at url: URL, version: UInt64) throws -> Bool? {
        let configuration = try GroupTestBed.appClass("RLMRealmConfiguration", as: RLMRealmConfiguration.Type.self)
            .default()
        configuration.fileURL = url
        configuration.schemaVersion = version
        configuration.encryptionKey = nil
        configuration.deleteRealmIfMigrationNeeded = false
        configuration.migrationBlock = nil
        (configuration as AnyObject).setValue(nil, forKey: "customSchema")
        // -setDynamic: takes a C bool, which key-value coding is not asked to set.
        let setDynamic = NSSelectorFromString("setDynamic:")
        let method = try XCTUnwrap(class_getInstanceMethod(object_getClass(configuration), setDynamic),
                                   "a configuration of Realm cannot be made dynamic")
        typealias SetBool = @convention(c) (AnyObject, Selector, Bool) -> Void
        unsafeBitCast(method_getImplementation(method), to: SetBool.self)(configuration, setDynamic, true)
        return try autoreleasepool { () -> Bool? in
            let realm = try openRealm(configuration)
            defer {
                realm.invalidate()
            }
            return try topicIndexed(in: realm)
        }
    }

    /// The app's RLMRealm of `configuration`, or the error it did not open with.
    private func openRealm(_ configuration: RLMRealmConfiguration) throws -> RLMRealm {
        let realmClass: AnyClass = try XCTUnwrap(NSClassFromString("RLMRealm"))
        let selector = NSSelectorFromString("realmWithConfiguration:error:")
        let method = try XCTUnwrap(class_getClassMethod(realmClass, selector), "RLMRealm opens no configuration")
        typealias Open = @convention(c) (AnyClass, Selector, RLMRealmConfiguration,
                                         AutoreleasingUnsafeMutablePointer<NSError?>?) -> Unmanaged<RLMRealm>?
        var error: NSError?
        let opened = unsafeBitCast(method_getImplementation(method), to: Open.self)(realmClass, selector, configuration,
                                                                                     &error)
        guard let realm = opened?.takeUnretainedValue() else {
            throw error ?? NSError(domain: "ForumTopicIndexTests", code: 1,
                                   userInfo: [NSLocalizedDescriptionKey: "the profile did not open"])
        }
        return realm
    }
}
