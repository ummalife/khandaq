// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest

/**
 KHANDAQ (task 48 B): a group's text is looked up by its id through an index of the id of a text. Whether a group keeps
 a copy of a text by its id and words (the dedup of every text that comes in, #114, and of the history) asked Realm for
 the chat's public rows with a text of that id, and Realm compared the id of each text of the chat to answer no for a
 new one. Now the realm manager asks first whether any text has the id (-anyTextHasMessageId:, through the index of
 OCTMessageText.messageId), and queries the chat's rows only when one has.

 The tests hold that the profile the app opens indexes the id; that a lookup of an id no text has asks that and queries
 none of the chat's rows, and one of an id a text has queries them as before; that the answers are those of before; and
 that a profile of 30,000 texts of a group written without the index, as each build before it wrote one, has it once
 the app opened it. The seconds of that open and of the next, and the time of a lookup of an id no text has, now and as
 the chat's rows were queried before, are printed ("T48 ios text id"), not held.

 KHANDAQ (task 48 D2): a lookup of a copy of a text in a window of time, by its words near a time, has Realm query the
 rows of the window once (-rowOfWindowPredicate:nearDateInterval:withText:senderName:): they are evaluated before they
 are counted. Rows Realm has not evaluated are counted by a query of their own, and the lookup then queried them again
 to compare their words. The test holds that no results of Realm are counted before they are evaluated in such a
 lookup, in each way of a window, and that the answers are those of before.
 */
final class GroupTextIdIndexTests: XCTestCase {
    private typealias ById = @convention(c) (AnyObject, Selector, OCTChat, UInt32, NSString) -> Bool
    private typealias ByIdOfPeer = @convention(c) (AnyObject, Selector, OCTChat, UInt32, UInt32, NSString) -> Bool
    private typealias PublicRows = @convention(c) (AnyObject, Selector, OCTChat, UInt32, NSString) -> AnyObject
    private typealias FirstRow = @convention(c) (AnyObject, Selector, NSPredicate, NSString, NSString?, NSString?)
        -> AnyObject?

    /// Amina's key, as a row of the group keeps its author's.
    private static let aminaKey = String(repeating: "a1b2", count: 16)
    /// The key of the large profile, 64 bytes, as OCTManagerFactory makes the key of a profile.
    private static let key = Data((0 ..< 64).map { UInt8(truncatingIfNeeded: $0 &* 29 &+ 7) })
    private static let written: TimeInterval = 1_766_400_000

    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var group: OCTChat?
    private var other: OCTChat?
    private var calls: LookupCalls?
    private var rowCalls: WindowRowCalls?

    override func setUpWithError() throws {
        try super.setUpWithError()
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("text-id-index-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManager = try openAsTheApp(directory.appendingPathComponent("profile.realm"), key: nil)
        self.realmManager = realmManager
        group = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 3,
                                                                chatIdHex: String(repeating: "AB", count: 32),
                                                                groupName: "Study circle",
                                                                privacyState: .private))
        other = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 4,
                                                                chatIdHex: String(repeating: "CD", count: 32),
                                                                groupName: "Book club",
                                                                privacyState: .private))
    }

    override func tearDown() {
        calls?.remove()
        calls = nil
        rowCalls?.remove()
        rowCalls = nil
        group = nil
        other = nil
        realmManager = nil
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        directory = nil
        super.tearDown()
    }

    // MARK: - The index

    /// The profile the app opens indexes the id of a text.
    func testTheIdOfATextIsIndexedInTheProfileTheAppOpens() throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        XCTAssertEqual(try textIdIndexed(in: realmManager.realm), true,
                       "the profile the app opened has no index of the id")
    }

    // MARK: - The lookups

    /// A lookup of an id no text has asks whether a text has it and queries none of the chat's rows: the two lookups by
    /// id and words compare no row, and the public rows of an author's text of the id are no query of the chat. A
    /// lookup of an id a text has queries the chat's rows as before.
    func testAnIdNoTextHasIsLookedUpWithoutAQueryOfTheChatsRows() throws {
        let group = try XCTUnwrap(self.group)
        try addText("Same words", id: 0x0B11, in: group)
        let calls = try LookupCalls(of: XCTUnwrap(realmManager))
        self.calls = calls

        XCTAssertFalse(try kept("Same words", id: 0x0B14, in: group))
        XCTAssertEqual(try publicRows(id: 0x0B14, in: group), 0)
        XCTAssertEqual(calls.idChecks, 3, "a lookup by id did not ask whether a text has the id")
        XCTAssertEqual(calls.rowLookups, 0, "the chat's rows were compared for an id no text has")
        XCTAssertEqual(calls.queries, ["FALSEPREDICATE"], "the chat's rows were queried for an id no text has")

        XCTAssertTrue(try kept("Same words", id: 0x0B11, in: group))
        XCTAssertEqual(try publicRows(id: 0x0B11, in: group), 1)
        XCTAssertEqual(calls.idChecks, 6, "a lookup by id did not ask whether a text has the id")
        XCTAssertEqual(calls.rowLookups, 2, "the chat's rows were not compared for an id a text has")
        XCTAssertEqual(calls.queries.count, 2, "\(calls.queries)")
        XCTAssertTrue(calls.queries.last?.contains("messageText.messageId == ") == true,
                      "the chat's rows were not queried for an id a text has: \(calls.queries)")
    }

    /// The answers are those of before: a copy of a text is one of its id and its words, in the chat asked for, a
    /// public row; an id from the upper half of 32 bits as one from the lower (a text keeps it as an int).
    func testACopyOfATextIsFoundByItsIdAndWordsInItsChatAsBefore() throws {
        let group = try XCTUnwrap(self.group)
        let other = try XCTUnwrap(self.other)
        try addText("Same words", id: 0x0B11, in: group)
        try addText("Words of another chat", id: 0x0B12, in: other)
        try addText("Private words", id: 0x0B13, in: group, privately: true)
        try addText("Upper half", id: 0x9A3C_5E71, in: group)

        XCTAssertTrue(try kept("Same words", id: 0x0B11, in: group))
        XCTAssertFalse(try kept("Other words", id: 0x0B11, in: group), "a text of the id with other words is a copy")
        XCTAssertFalse(try kept("Same words", id: 0x0B14, in: group), "an id no text has is a copy")
        XCTAssertFalse(try kept("Words of another chat", id: 0x0B12, in: group), "a text of another chat is a copy")
        XCTAssertTrue(try kept("Words of another chat", id: 0x0B12, in: other))
        XCTAssertFalse(try kept("Private words", id: 0x0B13, in: group), "a private text is a public copy")
        XCTAssertTrue(try kept("Upper half", id: 0x9A3C_5E71, in: group), "an id from the upper half is not found")
        XCTAssertFalse(try kept("Upper half", id: 0x1A3C_5E71, in: group), "an id that differs in its top bit is found")

        XCTAssertEqual(try publicRows(id: 0x0B11, in: group), 1)
        XCTAssertEqual(try publicRows(id: 0x0B12, in: group), 0, "a row of another chat")
        XCTAssertEqual(try publicRows(id: 0x0B13, in: group), 0, "a private row")
        XCTAssertEqual(try publicRows(id: 0x9A3C_5E71, in: group), 1, "an id from the upper half")
        XCTAssertEqual(try publicRows(id: 0x0B14, in: group), 0, "an id no text has")
    }

    // MARK: - The window of time

    /// A lookup of a copy of a text in a window of time, by its words with the sender's name or without, evaluates the
    /// rows of the window before it counts them, in each way of a window: of a few rows, each compared; of none; and of
    /// more than 1,000, the nearest in time compared. The answers are those of before.
    func testTheRowsOfAWindowOfTimeAreEvaluatedBeforeTheyAreCounted() throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let group = try XCTUnwrap(self.group)
        try addText("Same words", id: 0x0D21, in: group)
        try addText("Other words", id: 0x0D22, in: group)
        // A flood a day later: 1,200 texts within 50 s of a moment, and one at it.
        let flood = Self.written + 86_400
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        for index in 0 ..< 1_200 {
            realm.add(try row("Flood \(index)", id: 0x0E00_0000 + UInt32(index), chatId: group.uniqueIdentifier,
                              at: flood - 50 + 100 * Double(index) / 1_200))
        }
        realm.add(try row("At the moment", id: 0x0E10_0000, chatId: group.uniqueIdentifier, at: flood))
        try realm.commitWriteTransaction()
        // The class of Realm's results, of the app's copy of Realm.
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let results = messageClass.objects(in: realm, with: NSPredicate(value: false))
        let calls = try WindowRowCalls(of: XCTUnwrap(object_getClass(results), "Realm's results have no class"))
        rowCalls = calls

        func lookup(_ words: String, by name: String? = nil, near date: TimeInterval, seconds: TimeInterval,
                    found: Bool, _ window: String, file: StaticString = #filePath, line: UInt = #line) {
            calls.reset()
            let answer: Bool
            if let name = name {
                answer = realmManager.groupTextMessageExists(in: group, text: words, senderName: name,
                                                             nearDateInterval: date, windowSeconds: seconds)
            } else {
                answer = realmManager.groupTextMessageExists(in: group, text: words, nearDateInterval: date,
                                                             windowSeconds: seconds)
            }
            XCTAssertEqual(answer, found, "\(window): not the answer of before", file: file, line: line)
            XCTAssertGreaterThan(calls.evaluations, 0, "\(window): the rows were not evaluated", file: file, line: line)
            XCTAssertEqual(calls.countedBeforeEvaluated, 0, "\(window): rows were counted before they were evaluated",
                           file: file, line: line)
        }
        lookup("Same words", near: Self.written, seconds: 45, found: true, "a window of a few rows")
        lookup("Words of nobody", near: Self.written, seconds: 45, found: false, "a window of a few rows")
        lookup("Same words", by: "Amina", near: Self.written, seconds: 45, found: true, "a few rows, Amina's")
        lookup("Same words", by: "Yusuf", near: Self.written, seconds: 45, found: false, "a few rows, Yusuf's")
        lookup("Same words", near: Self.written - 86_400, seconds: 45, found: false, "a window of no rows")
        lookup("At the moment", near: flood, seconds: 60, found: true, "a window of 1,201 rows")
        lookup("At the moment", by: "Amina", near: flood, seconds: 60, found: true, "1,201 rows, Amina's")
        XCTAssertGreaterThan(calls.counts, 0, "the rows of a window of 1,201 rows were not counted")
    }

    // MARK: - A profile written without the index

    /// A profile of 30,000 texts of a group written without the index, as each build before it wrote one, has it in
    /// its file once the app opened it (as Realm reads the classes of the file itself), and its texts are found by
    /// their ids as before. Printed: the seconds of that first open and of the next, and the milliseconds of a lookup
    /// of an id no text has, now and as the chat's rows were queried before.
    func testAProfileWrittenWithoutTheIndexHasItOnceTheAppOpenedIt() throws {
        let directory = try XCTUnwrap(self.directory)
        let today: RLMRealm = try XCTUnwrap(realmManager).realm
        let url = directory.appendingPathComponent("large.realm")
        let chatId = UUID().uuidString
        let count = 30_000
        let unindexed = try configuration(at: url, as: today)
        try autoreleasepool {
            let realm = try openRealm(unindexed)
            XCTAssertEqual(try textIdIndexed(in: realm), false, "the profile was written with the index")
            var index = 0
            while index < count {
                try autoreleasepool {
                    realm.beginWriteTransaction()
                    let end = min(count, index + 5_000)
                    while index < end {
                        let message = try row("Text \(index)", id: 0x4000_0000 + UInt32(index), chatId: chatId,
                                              at: Self.written + Double(index))
                        realm.add(message)
                        index += 1
                    }
                    try realm.commitWriteTransaction()
                }
            }
            realm.invalidate()
        }
        let attributes = try FileManager.default.attributesOfItem(atPath: url.path)
        let size = (attributes[.size] as? NSNumber)?.doubleValue ?? 0
        XCTAssertEqual(try fileIndexesTextIds(at: url, as: today), false, "the profile was written with the index")

        var started = CACurrentMediaTime()
        let firstOpen: TimeInterval = try autoreleasepool {
            let manager = try openAsTheApp(url, key: Self.key)
            let seconds = CACurrentMediaTime() - started
            XCTAssertEqual(try textIdIndexed(in: manager.realm), true, "the app opened the profile without the index")
            manager.realm.invalidate()
            return seconds
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: url.path + ".corrupt"), "the profile was moved aside")
        XCTAssertEqual(try fileIndexesTextIds(at: url, as: today), true,
                       "the profile the app opened has no index of the id in its file")
        started = CACurrentMediaTime()
        let manager = try openAsTheApp(url, key: Self.key)
        let reopen = CACurrentMediaTime() - started
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.uniqueIdentifier = chatId

        XCTAssertTrue(try kept("Text 7", id: 0x4000_0007, in: chat, of: manager))
        XCTAssertTrue(try kept("Text 29999", id: 0x4000_752F, in: chat, of: manager))
        XCTAssertFalse(try kept("Text 7", id: 0x4000_0008, in: chat, of: manager))

        // Ids no text has: as the lookup asks now, and the query of the chat's rows it made before, the words compared
        // on the rows it leaves (-firstRowOfPredicate:withText:senderName:authorKeyHex:).
        let lookups = 100
        let byId = try method("groupTextMessageExistsInChat:messageId:text:", of: manager, as: ById.self)
        started = CACurrentMediaTime()
        for step in 0 ..< lookups {
            XCTAssertFalse(byId.call(manager, byId.selector, chat, 0x2000_0000 + UInt32(step), "Text 7"))
        }
        let now = (CACurrentMediaTime() - started) / Double(lookups)
        let firstRow = try method("firstRowOfPredicate:withText:senderName:authorKeyHex:", of: manager,
                                  as: FirstRow.self)
        started = CACurrentMediaTime()
        for step in 0 ..< lookups {
            let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND groupPrivateMessage == NO"
                                            + " AND messageText != nil AND messageText.messageId == %d",
                                        chatId, Int32(bitPattern: 0x2000_0000 + UInt32(step)))
            XCTAssertNil(firstRow.call(manager, firstRow.selector, predicate, "Text 7", nil, nil))
        }
        let before = (CACurrentMediaTime() - started) / Double(lookups)
        print("T48 ios text id: texts=\(count) file=\(String(format: "%.1f", size / 1_048_576))MB"
              + " first_open_s=\(String(format: "%.3f", firstOpen)) reopen_s=\(String(format: "%.3f", reopen))"
              + " absent_id_ms=\(String(format: "%.3f", now * 1000))"
              + " chat_rows_ms=\(String(format: "%.3f", before * 1000))")
        manager.realm.invalidate()
    }

    // MARK: - Rows

    /// A text of `chat` as a row of the group keeps it: `words` under `id`, of Amina, public unless `privately`.
    private func addText(_ words: String, id: UInt32, in chat: OCTChat, privately: Bool = false) throws {
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        let message = try row(words, id: id, chatId: chat.uniqueIdentifier, at: Self.written)
        message.groupPrivateMessage = privately
        realm.beginWriteTransaction()
        realm.add(message)
        try realm.commitWriteTransaction()
    }

    /// A row of a text of the chat `chatId` from Amina (peer 9), with its key, not yet written.
    private func row(_ words: String, id: UInt32, chatId: String, at date: TimeInterval) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.uniqueIdentifier = UUID().uuidString
        text.text = words
        text.messageId = OCTToxMessageId(bitPattern: id)
        text.groupPeerName = "Amina"
        text.isDelivered = true
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = UUID().uuidString
        message.chatUniqueIdentifier = chatId
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSyncDedupTimestamp = date
        message.groupSenderPeerId = 9
        message.groupPrivatePeerPubkey = Self.aminaKey
        message.messageText = text
        return message
    }

    // MARK: - The lookups by id

    /// Whether the group keeps a copy of a text of the id and words, as both lookups by id of the realm manager answer
    /// (-groupTextMessageExistsInChat:messageId:text: and -groupTextMessageExistsInChat:messageId:peerId:text:, of
    /// peer 9).
    private func kept(_ words: String, id: UInt32, in chat: OCTChat, of manager: OCTRealmManager? = nil,
                      file: StaticString = #filePath, line: UInt = #line) throws -> Bool {
        let manager = try XCTUnwrap(manager ?? realmManager)
        let byId = try method("groupTextMessageExistsInChat:messageId:text:", of: manager, as: ById.self)
        let byIdOfPeer = try method("groupTextMessageExistsInChat:messageId:peerId:text:", of: manager,
                                    as: ByIdOfPeer.self)
        let found = byId.call(manager, byId.selector, chat, id, words as NSString)
        let foundOfPeer = byIdOfPeer.call(manager, byIdOfPeer.selector, chat, id, 9, words as NSString)
        XCTAssertEqual(found, foundOfPeer, "the two lookups by id answer apart", file: file, line: line)
        return found
    }

    /// The number of public rows of the chat with Amina's text of the id (-groupPublicTextRowsInChat:messageId:
    /// authorKeyHex:).
    private func publicRows(id: UInt32, in chat: OCTChat) throws -> UInt {
        let manager = try XCTUnwrap(realmManager)
        let rows = try method("groupPublicTextRowsInChat:messageId:authorKeyHex:", of: manager, as: PublicRows.self)
        let results = rows.call(manager, rows.selector, chat, id, Self.aminaKey as NSString)
        // The app's copy of Realm made the results: asked by message, never cast.
        return unsafeBitCast(results, to: RLMResults<AnyObject>.self).count
    }

    private func method<F>(_ name: String, of manager: OCTRealmManager, as type: F.Type) throws
        -> (selector: Selector, call: F) {
        let selector = NSSelectorFromString(name)
        let found = try XCTUnwrap(class_getInstanceMethod(object_getClass(manager), selector),
                                  "the realm manager has no -\(name)")
        return (selector, unsafeBitCast(method_getImplementation(found), to: type))
    }

    // MARK: - Profiles

    /// The app's realm manager of the profile at `url`.
    private func openAsTheApp(_ url: URL, key: Data?) throws -> OCTRealmManager {
        let managerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        return try XCTUnwrap(managerClass.init(databaseFileURL: url, encryptionKey: key), "the profile did not open")
    }

    /// Whether the classes of `realm` index the id of a text; nil when they have no id of a text.
    private func textIdIndexed(in realm: RLMRealm) throws -> Bool? {
        let objectSchemas = try XCTUnwrap(realm.schema.value(forKey: "objectSchema") as? [AnyObject])
        let texts = objectSchemas.first { ($0.value(forKey: "className") as? String) == "OCTMessageText" }
        let properties = texts?.value(forKey: "properties") as? [AnyObject]
        let id = properties?.first { ($0.value(forKey: "name") as? String) == "messageId" }
        return id?.value(forKey: "indexed") as? Bool
    }

    /// The configuration of a profile at `url` of the classes and version of `today` without the index of the id of a
    /// text, encrypted with the key of the large profile: Realm's own schema objects, of the app's copy of Realm,
    /// copied (RLMSchema and RLMObjectSchema copy what they hold) and changed by key.
    private func configuration(at url: URL, as today: RLMRealm) throws -> RLMRealmConfiguration {
        let schema = try XCTUnwrap(today.schema.copy() as? NSObject)
        let objectSchemas = try XCTUnwrap(schema.value(forKey: "objectSchema") as? [AnyObject])
        let isTexts: (AnyObject) -> Bool = { ($0.value(forKey: "className") as? String) == "OCTMessageText" }
        let texts = try XCTUnwrap(objectSchemas.first(where: isTexts), "the profile has no texts")
        let properties = try XCTUnwrap(texts.value(forKey: "properties") as? [AnyObject])
        var found = 0
        let unindexed = try properties.map { property -> AnyObject in
            guard (property.value(forKey: "name") as? String) == "messageId" else {
                return property
            }
            let copy = try XCTUnwrap((property as? NSObject)?.copy() as? NSObject)
            copy.setValue(false, forKey: "indexed")
            found += 1
            return copy
        }
        XCTAssertEqual(found, 1, "a text has no id")
        texts.setValue(unindexed, forKey: "properties")

        let configuration = try GroupTestBed.appClass("RLMRealmConfiguration", as: RLMRealmConfiguration.Type.self)
            .default()
        configuration.fileURL = url
        configuration.schemaVersion = today.configuration.schemaVersion
        configuration.encryptionKey = Self.key
        // The default configuration of the process may come with these from objcTox: the profile written here needs
        // neither.
        configuration.deleteRealmIfMigrationNeeded = false
        configuration.migrationBlock = nil
        (configuration as AnyObject).setValue(schema, forKey: "customSchema")
        return configuration
    }

    /// Whether the file at `url`, of the version of `today` and the key of the large profile, indexes the id of a text,
    /// as Realm reads the classes of the file itself (an open of it without classes of its own,
    /// RLMRealmConfiguration.dynamic, which changes nothing of the file).
    private func fileIndexesTextIds(at url: URL, as today: RLMRealm) throws -> Bool? {
        let configuration = try GroupTestBed.appClass("RLMRealmConfiguration", as: RLMRealmConfiguration.Type.self)
            .default()
        configuration.fileURL = url
        configuration.schemaVersion = today.configuration.schemaVersion
        configuration.encryptionKey = Self.key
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
            return try textIdIndexed(in: realm)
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
            throw error ?? NSError(domain: "GroupTextIdIndexTests", code: 1,
                                   userInfo: [NSLocalizedDescriptionKey: "the profile did not open"])
        }
        return realm
    }
}

/// The realm manager's lookups of a text by its id, counted while installed, each then running as it did: the question
/// whether any text has an id (-anyTextHasMessageId:), the lookups of a row of a predicate by its words
/// (-firstRowOfPredicate:withText:senderName:authorKeyHex:), and the predicate of each query of rows it hands out
/// (-objectsWithClass:predicate:). The test asks the lookups on the main thread, and they call these on it.
private final class LookupCalls {
    private(set) var idChecks = 0
    private(set) var rowLookups = 0
    private(set) var queries: [String] = []
    private var installed: [(method: Method, original: IMP)] = []

    init(of manager: OCTRealmManager) throws {
        let managerClass: AnyClass = try XCTUnwrap(object_getClass(manager))

        typealias IdCheck = @convention(c) (AnyObject, Selector, Int32) -> Bool
        try replace("anyTextHasMessageId:", in: managerClass, as: IdCheck.self) { original, selector in
            let counted: @convention(block) (AnyObject, Int32) -> Bool = { [weak self] manager, messageId in
                self?.idChecks += 1
                return original(manager, selector, messageId)
            }
            return counted
        }

        typealias FirstRow = @convention(c) (AnyObject, Selector, NSPredicate, NSString, NSString?, NSString?)
            -> AnyObject?
        try replace("firstRowOfPredicate:withText:senderName:authorKeyHex:", in: managerClass,
                    as: FirstRow.self) { original, selector in
            let counted: @convention(block) (AnyObject, NSPredicate, NSString, NSString?, NSString?) -> AnyObject? = {
                [weak self] manager, predicate, text, senderName, authorKeyHex in
                self?.rowLookups += 1
                return original(manager, selector, predicate, text, senderName, authorKeyHex)
            }
            return counted
        }

        typealias Objects = @convention(c) (AnyObject, Selector, AnyClass, NSPredicate?) -> AnyObject
        try replace("objectsWithClass:predicate:", in: managerClass, as: Objects.self) { original, selector in
            let recorded: @convention(block) (AnyObject, AnyClass, NSPredicate?) -> AnyObject = {
                [weak self] manager, rowClass, predicate in
                self?.queries.append(predicate?.predicateFormat ?? "")
                return original(manager, selector, rowClass, predicate)
            }
            return recorded
        }
    }

    /// Puts the methods back as they were.
    func remove() {
        for (method, original) in installed {
            method_setImplementation(method, original)
        }
        installed = []
    }

    private func replace<F>(_ name: String, in managerClass: AnyClass, as type: F.Type,
                            with make: (F, Selector) -> Any) throws {
        let selector = NSSelectorFromString(name)
        let method = try XCTUnwrap(class_getInstanceMethod(managerClass, selector), "the realm manager has no -\(name)")
        let original = method_getImplementation(method)
        method_setImplementation(method, imp_implementationWithBlock(make(unsafeBitCast(original, to: type), selector)))
        installed.append((method, original))
    }
}

/// The messages Realm's results of the app get on the main thread while installed, each then running as it did:
/// whether results were counted (-count) before they were evaluated (-firstObject, -objectAtIndex:,
/// -objectAtIndexedSubscript:, a fast enumeration). Realm counts results it has not evaluated by a query of their own.
/// The test asks the lookups on the main thread, and the realm manager runs them on it (dispatch_sync runs its block on
/// the thread that asks).
private final class WindowRowCalls {
    private(set) var counts = 0
    private(set) var evaluations = 0
    private(set) var countedBeforeEvaluated = 0
    private var evaluated = Set<ObjectIdentifier>()
    private var installed: [(method: Method, original: IMP)] = []

    init(of resultsClass: AnyClass) throws {
        typealias Count = @convention(c) (AnyObject, Selector) -> UInt
        try replace("count", in: resultsClass, as: Count.self) { original, selector in
            let counted: @convention(block) (AnyObject) -> UInt = { [weak self] results in
                self?.note(results, evaluating: false)
                return original(results, selector)
            }
            return counted
        }

        typealias First = @convention(c) (AnyObject, Selector) -> AnyObject?
        try replace("firstObject", in: resultsClass, as: First.self) { original, selector in
            let evaluating: @convention(block) (AnyObject) -> AnyObject? = { [weak self] results in
                self?.note(results, evaluating: true)
                return original(results, selector)
            }
            return evaluating
        }

        typealias ObjectAt = @convention(c) (AnyObject, Selector, UInt) -> AnyObject?
        for name in ["objectAtIndex:", "objectAtIndexedSubscript:"] {
            try replace(name, in: resultsClass, as: ObjectAt.self) { original, selector in
                let evaluating: @convention(block) (AnyObject, UInt) -> AnyObject? = { [weak self] results, index in
                    self?.note(results, evaluating: true)
                    return original(results, selector, index)
                }
                return evaluating
            }
        }

        typealias Enumerate = @convention(c) (AnyObject, Selector, UnsafeMutableRawPointer?, UnsafeMutableRawPointer?,
                                              UInt) -> UInt
        try replace("countByEnumeratingWithState:objects:count:", in: resultsClass,
                    as: Enumerate.self) { original, selector in
            let evaluating: @convention(block) (AnyObject, UnsafeMutableRawPointer?, UnsafeMutableRawPointer?, UInt)
                -> UInt = { [weak self] results, state, buffer, length in
                self?.note(results, evaluating: true)
                return original(results, selector, state, buffer, length)
            }
            return evaluating
        }
    }

    /// Forgets the messages noted so far.
    func reset() {
        counts = 0
        evaluations = 0
        countedBeforeEvaluated = 0
        evaluated = []
    }

    /// Puts the methods back as they were.
    func remove() {
        for (method, original) in installed {
            method_setImplementation(method, original)
        }
        installed = []
    }

    private func note(_ results: AnyObject, evaluating: Bool) {
        guard Thread.isMainThread else {
            return
        }
        let identifier = ObjectIdentifier(results)
        if evaluating {
            evaluations += 1
            evaluated.insert(identifier)
        } else {
            counts += 1
            if !evaluated.contains(identifier) {
                countedBeforeEvaluated += 1
            }
        }
    }

    private func replace<F>(_ name: String, in resultsClass: AnyClass, as type: F.Type,
                            with make: (F, Selector) -> Any) throws {
        let selector = NSSelectorFromString(name)
        let method = try XCTUnwrap(class_getInstanceMethod(resultsClass, selector), "Realm's results have no -\(name)")
        let original = method_getImplementation(method)
        method_setImplementation(method, imp_implementationWithBlock(make(unsafeBitCast(original, to: type), selector)))
        installed.append((method, original))
    }
}
