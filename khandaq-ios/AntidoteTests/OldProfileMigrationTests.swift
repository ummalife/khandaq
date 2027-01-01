// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest

/**
 KHANDAQ (23.12.2026, TestFlight 1.4.34): a profile of any older schema opens at today's. The realm manager runs every
 step above the profile's own version at once, so a step can meet a row older than a property it reads: a profile of
 schema 23 stopped the app at every start, in step 27, which read the confirmations of a file that came with step 24.
 Step 40 did the same to a profile older than 14 (the second a message was sent), step 46 to one older than the groups.

 Each profile here is written as the app of its version wrote it, today's classes without what came after that version,
 encrypted as the realm manager encrypts a profile (a key of 64 bytes), and opened as the app opens it: by the
 configuration of the realm manager (createRealmWithFileURL:encryptionKey:error:, where an exception of a step is caught
 and fails the test where the app stopped), then by the realm manager itself. objcTox and Realm are linked into this
 test bundle as well as into the app, and the two copies do not mix (OwnCaptionOrderTests): every object of theirs is
 made from the app's copy of its class.
 */
final class OldProfileMigrationTests: XCTestCase {
    /// What each version added to a profile, by class: its properties, or the whole class (no properties named). A
    /// version not here added nothing the steps name. The groups came with 17 (OCTChat.isGroup): the properties of
    /// groups no step names (OCTChat.groupChatIdHex and groupName, OCTMessageText.groupPeerName, the class OCTGroupPeer)
    /// are taken to have come with them; 32 and 33 added Saved Messages and the captions.
    private static let additions: [UInt64: [String: [String]]] = [
        6: ["OCTSettingsStorageObject": ["genericSettingsData"]],
        8: ["OCTFriend": ["pushToken"]],
        11: ["OCTFriend": ["msgv3Capability"]],
        12: ["OCTMessageText": ["msgv3HashHex"]],
        13: ["OCTMessageText": ["sentPush"]],
        14: ["OCTMessageAbstract": ["tssent", "tsrcvd"]],
        16: ["OCTFriend": ["capabilities2"]],
        17: [
            "OCTChat": ["isGroup", "groupNumber", "groupPrivacyState", "groupChatIdHex", "groupName"],
            "OCTMessageAbstract": ["groupSenderPeerId"],
            "OCTMessageText": ["groupPeerName"],
            "OCTGroupPeer": [],
        ],
        18: ["OCTChat": ["groupPeerCount"]],
        19: ["OCTMessageFile": ["groupMsgIdHashHex", "groupTransferProgress"]],
        20: ["OCTMessageAbstract": ["groupHistorySync"]],
        21: ["OCTChat": ["groupNotificationsSilent"], "OCTGroupPeer": ["peerNotificationsSilent"]],
        22: ["OCTGroupPeer": ["peerRole"]],
        23: [
            "OCTChat": ["groupTopic", "groupPassword"],
            "OCTMessageAbstract": ["groupPrivateMessage", "groupPrivatePeerId"],
            "OCTMessageText": ["groupSyncConfirmations"],
        ],
        24: [
            "OCTChat": ["groupTopicLockEnabled", "groupPeerLimit"],
            "OCTMessageText": ["groupSyncPeerKey1", "groupSyncPeerKey2", "groupSyncPeerKey3"],
            "OCTMessageFile": ["groupSyncConfirmations", "groupSyncPeerKey1", "groupSyncPeerKey2", "groupSyncPeerKey3"],
        ],
        25: ["OCTGroupPeer": ["privateLastReadDateInterval"]],
        26: ["OCTChat": ["groupVoiceState"]],
        27: ["OCTMessageFile": ["isDelivered"]],
        28: ["OCTMessageAbstract": ["groupSystemMessage"]],
        29: ["OCTMessageAbstract": ["groupPendingSend"]],
        30: ["OCTGroupPeer": ["peerPublicKeyHex"], "OCTSettingsStorageObject": ["groupShowSystemMessages"]],
        31: ["OCTGroupPeer": ["peerLastSeenDateInterval"]],
        32: ["OCTChat": ["isSavedMessages"]],
        33: ["OCTMessageAbstract": ["isCaption"]],
        34: ["OCTMessageAbstract": ["groupPrivatePeerPubkey"]],
        35: ["OCTMessageAbstract": ["groupSyncDedupTimestamp"]],
        36: ["OCTMessageFile": ["groupPeerName", "groupSenderPubkey"]],
        37: ["OCTMessageAbstract": ["reactionsJSON", "reactionsPending"]],
        38: ["OCTMessageFile": ["fileIdHex"]],
        39: ["OCTMessageAbstract": ["edited", "editedTimestamp", "editPending"]],
        40: ["OCTMessageAbstract": ["sortTimestamp"]],
        41: ["OCTNgcKeyValue": []],
        42: ["OCTMessageText": ["groupSenderPubkey"]],
        43: ["OCTFriend": ["seenWatermark", "seenReportedDateInterval", "seenPendingPacket"]],
        44: ["OCTMessageFile": ["transferredBytes"]],
        45: ["OCTMessageFile": ["replyHeader"]],
        46: ["OCTGroupMember": []],
        47: ["OCTFriend": ["address"]],
        48: ["OCTMessageText": ["groupSystemPayload"]],
        49: ["OCTChatBadge": []],
        50: ["OCTMessageAbstract": ["restoredFromBackup"]],
        51: ["OCTMessageAbstract": ["autoDeleteExpires", "autoDeleteSource", "autoDeleteSent", "autoDeletePeriod"]],
        52: ["OCTChat": ["groupPhotoSetAt", "groupPhotoSize", "groupPhotoHash", "groupPhotoData"]],
        53: ["OCTMessageAbstract": ["earlierVersionsJSON"]],
        54: ["OCTFriend": ["hidesOnline"], "OCTGroupMember": ["hidesOnline"]],
        55: ["OCTMessageAbstract": ["groupRelayerPubkey"], "OCTMessageText": ["authorSigTs", "authorSig"]],
        56: ["OCTMessageFile": ["fileSigTs", "fileSha256", "fileSig", "fileTailSha256", "fileTail"]],
        57: ["OCTGroupMember": ["firstSeenDateInterval"]],
        58: ["OCTMessageAbstract": ["forumTopic", "forumTopicTaken"], "OCTForumTopicDated": []],
        59: ["OCTMessageAbstract": ["groupWholeFirst", "groupWholeIndex"],
             "OCTMessageText": ["groupWholeWords", "groupWholeMap"]],
        60: ["OCTMessageAbstract": ["beginCaptionOf"], "OCTMessageFile": ["beginCaptionTail"]],
        61: ["OCTMessageText": ["pushRow"]],
    ]

    /// The indexes of today's classes that came with no version of the schema (an index needs none: Realm adds and
    /// takes it off as it opens a profile). Every profile is written here without them, as the builds before them wrote
    /// it.
    private static let unversionedIndexes: [String: [String]] = [
        "OCTMessageAbstract": ["chatUniqueIdentifier"],
        "OCTMessageText": ["messageId"],
    ]

    /// The oldest version written here: 5 gave a message the keys of its chat and its sender, in place of the links
    /// before, which no class of today has.
    private static let oldest: UInt64 = 5
    private static let today: UInt64 = 61

    /// When the messages of the profiles were written and sent.
    private static let written: TimeInterval = 1_700_000_000

    /// The key every profile here is encrypted with: 64 bytes, as OCTManagerFactory makes the key of a profile.
    private let key = Data((0 ..< 64).map { UInt8(truncatingIfNeeded: $0 &* 37 &+ 11) })
    private var directories: [URL] = []
    /// Today's classes, as the realm manager opens a new profile with them.
    private var todaysSchema: NSObject?

    override func tearDown() {
        todaysSchema = nil
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    // MARK: - The profile of the report

    /// The profile of the report: schema 23, whose files had no confirmations. It opens at today's schema with all it
    /// held, and none of its files is delivered, as a profile updated a version at a time has it: 24 gave every file
    /// no confirmations, and 27 delivered a finished file somebody confirmed. Its texts keep the confirmations they had.
    func testAProfileOfSchema23OpensWithItsFilesNotDelivered() throws {
        let url = try makeDirectory("schema-23").appendingPathComponent("profile.realm")
        try writeProfile(ofVersion: 23, at: url)

        let manager = try XCTUnwrap(try openAsTheApp(url))
        XCTAssertEqual(manager.realm.configuration.schemaVersion, Self.today)
        let files = try rows("OCTMessageFile", in: manager)
        XCTAssertEqual(files.count, 4)
        for file in files {
            XCTAssertEqual(file.value(forKey: "isDelivered") as? Bool, false, "\(text(of: file.value(forKey: "uniqueIdentifier")))")
        }
        XCTAssertEqual(try row("OCTMessageText", "text-g1", in: manager).value(forKey: "groupSyncConfirmations") as? Int, 3)
        XCTAssertEqual(try rows("OCTMessageAbstract", in: manager).count, 7)
        XCTAssertEqual(try rows("OCTGroupPeer", in: manager).count, 3)
        XCTAssertEqual(try row("OCTChat", "chat-1", in: manager).value(forKey: "enteredText") as? String, "Draft")
    }

    // MARK: - A version at a time

    /// A profile updated through any version and then to today's holds the very rows of one updated to today's at once:
    /// of schema 20 through 23, the one of the report, or through 24, the first whose files counted confirmations; of
    /// 13, which kept no second a message was sent; of 23, whose files counted none; of 5, the oldest here.
    func testAProfileHoldsTheSameRowsUpdatedThroughAnyVersionAsAtOnce() throws {
        for base: UInt64 in [5, 13, 20, 23] {
            let directory = try makeDirectory("schema-\(base)")
            let profile = directory.appendingPathComponent("profile.realm")
            try writeProfile(ofVersion: base, at: profile)

            let atOnce = directory.appendingPathComponent("at-once.realm")
            try FileManager.default.copyItem(at: profile, to: atOnce)
            let expected = try autoreleasepool { try dump(of: try XCTUnwrap(try openAsTheApp(atOnce, version: base))) }
            XCTAssertGreaterThan(expected.count, 10, "schema \(base)")

            for middle in base + 1 ..< Self.today {
                let url = directory.appendingPathComponent("through-\(middle).realm")
                try FileManager.default.copyItem(at: profile, to: url)
                guard try update(url, from: base, to: middle) else {
                    continue
                }
                let through = try autoreleasepool { try dump(of: try XCTUnwrap(try openAsTheApp(url, version: middle))) }
                let way = "\(base), \(middle), \(Self.today)"
                XCTAssertEqual(through.subtracting(expected).sorted(), [], "\(way): rows not there at once")
                XCTAssertEqual(expected.subtracting(through).sorted(), [], "\(way): rows lost on the way")
            }
        }
    }

    // MARK: - Every version

    /// A profile of every version from 5 on opens at today's with all it held, and the steps make of it what they make of
    /// a profile updated a version at a time: the texts we sent delivered (7), a message ordered by the second it was
    /// sent (40, by the second 14 kept), a finished file delivered once somebody confirmed it (27, with the
    /// confirmations 24 kept), the members of a group known by key (46, with the keys 30 kept), none of them seen
    /// online for the first time (57), a member the profile kept or one 46 made of a peer, and every message in no
    /// topic, a time of none of them kept (58): a row of before stands in General (docs/DESIGN-group-topics.md 12.8
    /// rule 34). No row of before is of a caption that came in the fields of a BEGIN, and no file took one (60,
    /// docs/LARGE-FILES.md 11.4). No text of before is a row from a push (61, docs/PUSH_PREVIEWS.md "A text's preview
    /// in its chat").
    func testAProfileOfEveryOlderSchemaOpensAtTodays() throws {
        let directory = try makeDirectory("every-schema")
        for version in Self.oldest ..< Self.today {
            try autoreleasepool {
                let url = directory.appendingPathComponent("schema-\(version).realm")
                try writeProfile(ofVersion: version, at: url)
                guard let manager = try openAsTheApp(url, version: version) else {
                    return
                }
                let at = "schema \(version)"
                XCTAssertEqual(manager.realm.configuration.schemaVersion, Self.today, at)
                XCTAssertEqual(try rows("OCTFriend", in: manager).count, 1, at)
                XCTAssertEqual(try rows("OCTChat", in: manager).count, 2, at)
                XCTAssertEqual(try rows("OCTMessageAbstract", in: manager).count, 7, at)
                XCTAssertEqual(try rows("OCTMessageText", in: manager).count, 3, at)
                XCTAssertEqual(try rows("OCTMessageFile", in: manager).count, 4, at)
                XCTAssertEqual(try rows("OCTSettingsStorageObject", in: manager).count, 1, at)
                XCTAssertEqual(try rows("OCTGroupPeer", in: manager).count, version >= 17 ? 3 : 0, at)
                let chat = try row("OCTChat", "chat-1", in: manager)
                XCTAssertEqual(chat.value(forKey: "enteredText") as? String, "Draft", at)
                XCTAssertEqual(text(of: chat.value(forKey: "lastMessage")), "->m2", at)
                XCTAssertEqual(text(of: chat.value(forKey: "friends")), "[friend-1]", at)

                func delivered(_ className: String, _ identifier: String) throws -> Bool? {
                    return try row(className, identifier, in: manager).value(forKey: "isDelivered") as? Bool
                }
                XCTAssertEqual(try delivered("OCTMessageText", "text-m1"), version < 7, "\(at): our text")
                XCTAssertEqual(try delivered("OCTMessageText", "text-m2"), true, "\(at): their text")
                XCTAssertEqual(try delivered("OCTMessageFile", "file-m3"), version >= 24, "\(at): a confirmed file")
                XCTAssertEqual(try delivered("OCTMessageFile", "file-m4"), false, "\(at): a file nobody confirmed")
                XCTAssertEqual(try delivered("OCTMessageFile", "file-m5"), false, "\(at): a cancelled file")
                XCTAssertEqual(try delivered("OCTMessageFile", "file-g2"), version >= 24, "\(at): a confirmed file of the group")

                func order(_ identifier: String) throws -> TimeInterval? {
                    return try row("OCTMessageAbstract", identifier, in: manager).value(forKey: "sortTimestamp") as? TimeInterval
                }
                XCTAssertEqual(try order("m1"), Self.written + (version < 14 ? 50 : 0), "\(at): a text sent before it came")
                XCTAssertEqual(try order("m2"), Self.written + 100, "\(at): a text that says no second")
                XCTAssertEqual(try order("m3"), Self.written + 200, "\(at): a file sent after it came")

                let members = try rows("OCTGroupMember", in: manager)
                let kept = (30 ..< 46).contains(version) ? 2 : (version >= 46 ? 1 : 0)
                XCTAssertEqual(members.count, kept, "\(at): members")
                for member in members {
                    XCTAssertEqual(member.value(forKey: "firstSeenDateInterval") as? TimeInterval, 0,
                                   "\(at): first seen")
                }
                for message in try rows("OCTMessageAbstract", in: manager) {
                    XCTAssertNil(message.value(forKey: "forumTopic") as? String, "\(at): the topic of a row")
                    XCTAssertEqual(message.value(forKey: "forumTopicTaken") as? Bool, false, "\(at): an event taken")
                    XCTAssertNil(message.value(forKey: "beginCaptionOf") as? String, "\(at): the file of a caption")
                }
                for file in try rows("OCTMessageFile", in: manager) {
                    XCTAssertNil(file.value(forKey: "beginCaptionTail") as? Data, "\(at): the tail of a caption")
                }
                for text in try rows("OCTMessageText", in: manager) {
                    XCTAssertEqual(text.value(forKey: "pushRow") as? Int, 0, "\(at): a row from a push")
                }
                XCTAssertEqual(try rows("OCTForumTopicDated", in: manager).count, 0, "\(at): the times kept")
                if version >= 46 {
                    let dana = try row("OCTGroupMember", "group-1:\(Self.hexKey("d1"))", in: manager)
                    XCTAssertEqual(dana.value(forKey: "name") as? String, "Dana", at)
                    XCTAssertEqual(dana.value(forKey: "lastSeenDateInterval") as? TimeInterval, Self.written + 500, at)
                }
                if (30 ..< 46).contains(version) {
                    let amina = try row("OCTGroupMember", "group-1:\(Self.hexKey("a1"))", in: manager)
                    XCTAssertEqual(amina.value(forKey: "name") as? String, "Amina", at)
                    XCTAssertEqual(amina.value(forKey: "role") as? Int, OCTToxGroupRole.moderator.rawValue, at)
                    XCTAssertEqual(amina.value(forKey: "lastSeenDateInterval") as? TimeInterval,
                                   version >= 31 ? Self.written : 0, at)
                    let unnamed = try row("OCTGroupMember", "group-1:\(Self.hexKey("b1"))", in: manager)
                    XCTAssertNil(unnamed.value(forKey: "name") as? String, "\(at): the name OCTTox gives a peer without one")
                }
            }
        }
    }

    // MARK: - The index of the chat of a message (task 48 C1)

    /// A profile written without an index of the chat of a message, as every build before the index wrote it, opens at
    /// the same version with the index in its file, as Realm reads the classes of the file itself: every message there,
    /// and a query of one chat gives the very messages it gave before.
    func testAProfileWithoutTheIndexOpensWithTheChatOfEveryMessageIndexed() throws {
        let url = try makeDirectory("chat-index").appendingPathComponent("profile.realm")
        try writeProfile(ofVersion: Self.today, at: url)
        XCTAssertEqual(try chatIndexed(at: url), false, "the profile was written with the index")

        try autoreleasepool {
            let manager = try XCTUnwrap(try openAsTheApp(url, version: Self.today))
            XCTAssertEqual(manager.realm.configuration.schemaVersion, Self.today)
            XCTAssertEqual(try messageKeys(in: manager.realm).count, 7)
            XCTAssertEqual(try messageKeys(in: manager.realm, chat: "chat-1"), ["m1", "m2", "m3", "m4", "m5"])
            XCTAssertEqual(try messageKeys(in: manager.realm, chat: "group-1"), ["g1", "g2"])
            XCTAssertEqual(try messageKeys(in: manager.realm, chat: "chat-2"), [])
            manager.realm.invalidate()
        }
        XCTAssertEqual(try chatIndexed(at: url), true, "the profile the app opened has no index of the chat of a message")
    }

    /// A build without the index (each build before it, at the same version of the schema) opens a profile the app gave
    /// the index to as it did before: Realm takes the index off as it opens the profile, with no migration and with
    /// nothing moved aside (the .corrupt of OCTRealmManager), every message there; the app gives the index back at its
    /// next open.
    func testABuildWithoutTheIndexOpensAProfileWithItAsBefore() throws {
        let url = try makeDirectory("chat-index-older-build").appendingPathComponent("profile.realm")
        try writeProfile(ofVersion: Self.today, at: url)
        try autoreleasepool {
            try XCTUnwrap(try openAsTheApp(url, version: Self.today)).realm.invalidate()
        }
        XCTAssertEqual(try chatIndexed(at: url), true, "the app gave the profile no index of the chat of a message")

        // The configuration the realm manager opens a profile with, of a build whose classes have no index.
        let older = try appConfiguration(at: url)
        (older as AnyObject).setValue(try schema(ofVersion: Self.today), forKey: "customSchema")
        let steps = older.migrationBlock
        var migrated = false
        older.migrationBlock = { migration, version in
            migrated = true
            steps?(migration, version)
        }
        try autoreleasepool {
            let realm = try open(older)
            XCTAssertEqual(realm.configuration.schemaVersion, Self.today)
            XCTAssertEqual(try messageKeys(in: realm).count, 7)
            XCTAssertEqual(try messageKeys(in: realm, chat: "chat-1"), ["m1", "m2", "m3", "m4", "m5"])
            XCTAssertEqual(try messageKeys(in: realm, chat: "group-1"), ["g1", "g2"])
            realm.invalidate()
        }
        XCTAssertFalse(migrated, "a build without the index migrated the profile")
        XCTAssertEqual(try chatIndexed(at: url), false, "a build without the index kept it")
        XCTAssertEqual(historyMovedAside(beside: url), [], "the profile was moved aside")

        try autoreleasepool {
            let manager = try XCTUnwrap(try openAsTheApp(url, version: Self.today))
            XCTAssertEqual(try messageKeys(in: manager.realm).count, 7)
            XCTAssertEqual(try messageKeys(in: manager.realm, chat: "chat-1"), ["m1", "m2", "m3", "m4", "m5"])
            manager.realm.invalidate()
        }
        XCTAssertEqual(try chatIndexed(at: url), true, "the app did not give the index back")
        XCTAssertEqual(historyMovedAside(beside: url), [], "the profile was moved aside")
    }

    /// The first open of a large profile without the index builds it, on the thread that opens the profile (the main
    /// thread in the app): 100,000 messages in one chat and the rows of the others. The seconds of that open are
    /// printed ("T48 ios chat index"); every message is there and a query of a chat finds its own.
    func testTheFirstOpenOfALargeProfileWithoutTheIndexIndexesTheChatOfItsMessages() throws {
        let url = try makeDirectory("chat-index-large").appendingPathComponent("profile.realm")
        try writeProfile(ofVersion: Self.today, at: url)
        let configuration = try self.configuration(ofVersion: Self.today, at: url)
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let count = 100_000
        try autoreleasepool {
            let realm = try open(configuration)
            var index = 0
            while index < count {
                try autoreleasepool {
                    realm.beginWriteTransaction()
                    let end = min(count, index + 5_000)
                    while index < end {
                        let row = messageClass.init()
                        row.uniqueIdentifier = "large-\(index)"
                        row.chatUniqueIdentifier = "chat-large"
                        row.senderUniqueIdentifier = "friend-1"
                        row.dateInterval = Self.written + Double(index)
                        row.sortTimestamp = row.dateInterval
                        realm.add(row)
                        index += 1
                    }
                    try realm.commitWriteTransaction()
                }
            }
            realm.invalidate()
        }
        XCTAssertEqual(try chatIndexed(at: url), false, "the large profile was written with the index")
        let size = T48Probe.fileSize(url)

        let started = CACurrentMediaTime()
        try autoreleasepool {
            let manager = try XCTUnwrap(try openAsTheApp(url, version: Self.today))
            let seconds = CACurrentMediaTime() - started
            print("T48 ios chat index: messages=\(count + 7) file=\(String(format: "%.1f", Double(size) / 1_048_576))MB"
                  + " first_open_s=\(String(format: "%.2f", seconds))")
            XCTAssertEqual(try messageKeys(in: manager.realm).count, count + 7)
            XCTAssertEqual(try messageKeys(in: manager.realm, chat: "group-1"), ["g1", "g2"])
            XCTAssertEqual(try messageKeys(in: manager.realm, chat: "chat-large").count, count)
            manager.realm.invalidate()
        }
        XCTAssertEqual(try chatIndexed(at: url), true,
                       "the large profile the app opened has no index of the chat of a message")
    }

    /// The keys of the messages of the profile, of `chat` alone when given, in their order, as a query finds them.
    private func messageKeys(in realm: RLMRealm, chat: String? = nil) throws -> [String] {
        let predicate = chat.map { NSPredicate(format: "chatUniqueIdentifier == %@", $0) }
        let found = try XCTUnwrap((realm as AnyObject).perform(NSSelectorFromString("objects:withPredicate:"),
                                                               with: "OCTMessageAbstract", with: predicate))
        return try XCTUnwrap(found.takeUnretainedValue().value(forKey: "uniqueIdentifier") as? [String]).sorted()
    }

    /// Whether the file at `url` indexes the chat of a message, as Realm reads the classes of the file itself (an open
    /// of it without classes of its own, RLMRealmConfiguration.dynamic, which changes nothing of the file).
    private func chatIndexed(at url: URL) throws -> Bool? {
        let configuration = try GroupTestBed.appClass("RLMRealmConfiguration", as: RLMRealmConfiguration.Type.self).default()
        configuration.fileURL = url
        configuration.schemaVersion = Self.today
        configuration.encryptionKey = key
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
            let realm = try open(configuration)
            let objectSchemas = try XCTUnwrap(realm.schema.value(forKey: "objectSchema") as? [AnyObject])
            let isMessages: (AnyObject) -> Bool = { ($0.value(forKey: "className") as? String) == "OCTMessageAbstract" }
            let messages = try XCTUnwrap(objectSchemas.first(where: isMessages), "the file has no messages")
            let properties = try XCTUnwrap(messages.value(forKey: "properties") as? [AnyObject])
            let chat = try XCTUnwrap(properties.first { ($0.value(forKey: "name") as? String) == "chatUniqueIdentifier" },
                                     "the messages of the file have no chat")
            return chat.value(forKey: "indexed") as? Bool
        }
    }

    /// The configuration the realm manager opens the profile at `url` with (+configurationWithFileURL:encryptionKey:):
    /// today's version, its steps, never deleted when it needs a migration.
    private func appConfiguration(at url: URL) throws -> RLMRealmConfiguration {
        let managerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let selector = NSSelectorFromString("configurationWithFileURL:encryptionKey:")
        let made = try XCTUnwrap((managerClass as AnyObject).perform(selector, with: url as NSURL, with: key as NSData),
                                 "the realm manager makes no configuration")
        return unsafeBitCast(made.takeUnretainedValue(), to: RLMRealmConfiguration.self)
    }

    // MARK: - Profiles

    /// Writes a profile of `version`: today's classes without what came after it, the rows any version could hold (a
    /// property the version lacks is not written), encrypted with the profile's key.
    private func writeProfile(ofVersion version: UInt64, at url: URL) throws {
        let configuration = try self.configuration(ofVersion: version, at: url)
        try autoreleasepool {
            let realm = try open(configuration)
            realm.beginWriteTransaction()
            do {
                try addRows(to: realm)
            }
            catch {
                realm.cancelWriteTransaction()
                throw error
            }
            try realm.commitWriteTransaction()
        }
    }

    /// A person and the chat with them, a group with three peers (you first, one named by OCTTox for want of a name),
    /// texts and files both ways, and the settings of the profile.
    private func addRows(to realm: RLMRealm) throws {
        let classes = Set(try XCTUnwrap(realm.schema.value(forKey: "objectSchema") as? [AnyObject])
            .compactMap { $0.value(forKey: "className") as? String })

        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.uniqueIdentifier = "friend-1"
        friend.publicKey = Self.hexKey("f1").uppercased()
        friend.nickname = "Bilal"
        friend.name = "Bilal"
        friend.statusMessage = "At work"
        realm.add(friend)

        let chatClass = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self)
        let chat = chatClass.init()
        chat.uniqueIdentifier = "chat-1"
        chat.friends.add(friend)
        chat.enteredText = "Draft"
        chat.lastActivityDateInterval = Self.written + 200
        realm.add(chat)

        let group = chatClass.init()
        group.uniqueIdentifier = "group-1"
        group.isGroup = true
        group.groupNumber = 0
        group.groupName = "Study circle"
        group.groupChatIdHex = Self.hexKey("c1")
        group.lastActivityDateInterval = Self.written + 400
        realm.add(group)

        let textClass = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self)
        let fileClass = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self)
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        /// A message stored `came` seconds after `written`, sent `sent` seconds after it (nil: it says no second).
        @discardableResult
        func message(_ identifier: String, in chat: String, from sender: String?, came: TimeInterval, sent: TimeInterval?,
                     text: (words: String, delivered: Bool, confirmations: Int32)? = nil,
                     file: (type: OCTMessageFileType, confirmations: Int32, delivered: Bool)? = nil) -> OCTMessageAbstract {
            let row = messageClass.init()
            row.uniqueIdentifier = identifier
            row.chatUniqueIdentifier = chat
            row.senderUniqueIdentifier = sender
            row.dateInterval = Self.written + came
            row.tssent = sent.map { Self.written + $0 } ?? 0
            // As 40 made it of the second it was sent.
            row.sortTimestamp = row.tssent > 0 ? min(row.tssent, row.dateInterval) : row.dateInterval
            if let text = text {
                let words = textClass.init()
                words.uniqueIdentifier = "text-\(identifier)"
                words.text = text.words
                words.isDelivered = text.delivered
                words.groupSyncConfirmations = text.confirmations
                row.messageText = words
            }
            if let file = file {
                let sending = fileClass.init()
                sending.uniqueIdentifier = "file-\(identifier)"
                sending.fileName = "\(identifier).jpg"
                sending.fileUTI = "public.jpeg"
                sending.fileSize = 2048
                sending.fileType = file.type
                sending.groupSyncConfirmations = file.confirmations
                // As 27 made it of the confirmations.
                sending.isDelivered = file.delivered
                row.messageFile = sending
            }
            realm.add(row)
            return row
        }
        // Ours, stored 50 seconds after it was sent; theirs, which says no second; ours, sent by a clock ahead.
        message("m1", in: "chat-1", from: nil, came: 50, sent: 0, text: ("Hello", false, 0))
        chat.lastMessage = message("m2", in: "chat-1", from: "friend-1", came: 100, sent: nil, text: ("Hi there", true, 0))
        message("m3", in: "chat-1", from: nil, came: 200, sent: 300, file: (.ready, 2, true))
        message("m4", in: "chat-1", from: nil, came: 250, sent: nil, file: (.ready, 0, false))
        message("m5", in: "chat-1", from: nil, came: 260, sent: nil, file: (.canceled, 1, false))
        message("g1", in: "group-1", from: nil, came: 300, sent: nil, text: ("Hello all", true, 3))
        message("g2", in: "group-1", from: nil, came: 400, sent: nil, file: (.ready, 1, true))

        if classes.contains("OCTGroupPeer") {
            let peerClass = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self)
            let peers: [(Int32, String, String, OCTToxGroupRole, TimeInterval)] = [
                (0, Self.hexKey("e1"), "AZ iOS", .founder, 0),
                (3, Self.hexKey("a1"), "Amina", .moderator, Self.written),
                (4, Self.hexKey("b1"), "Peer 4", .user, 0),
            ]
            for (peerId, key, name, role, seen) in peers {
                let peer = peerClass.init()
                peer.uniqueIdentifier = "group-1:\(peerId)"
                peer.chatUniqueIdentifier = "group-1"
                peer.peerId = peerId
                peer.peerName = name
                peer.peerPublicKeyHex = key
                peer.peerRole = Int32(role.rawValue)
                peer.peerLastSeenDateInterval = seen
                realm.add(peer)
            }
        }

        // A member kept by key (46), last seen online after the texts.
        if classes.contains("OCTGroupMember") {
            let member = try GroupTestBed.appClass("OCTGroupMember", as: OCTGroupMember.Type.self).init()
            member.uniqueIdentifier = "group-1:\(Self.hexKey("d1"))"
            member.chatUniqueIdentifier = "group-1"
            member.publicKeyHex = Self.hexKey("d1")
            member.name = "Dana"
            member.role = Int32(OCTToxGroupRole.user.rawValue)
            member.lastSeenDateInterval = Self.written + 500
            realm.add(member)
        }

        // The one settings row of a profile, under the key the realm manager gives it.
        let settings = try GroupTestBed.appClass("OCTSettingsStorageObject", as: NSObject.Type.self).init()
        settings.setValue("kSettingsStorageObjectPrimaryKey", forKey: "uniqueIdentifier")
        settings.setValue(true, forKey: "bootstrapDidConnect")
        settings.setValue(Data("{}".utf8), forKey: "genericSettingsData")
        realm.add(unsafeBitCast(settings, to: RLMObject.self))
    }

    /// Updates the profile at `url` from `old` to `version` as the app of `version` did: its classes, and the steps of the
    /// realm manager above `old` up to `version`, in their order. False, the test failed, if the profile stopped there.
    private func update(_ url: URL, from old: UInt64, to version: UInt64) throws -> Bool {
        let managerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        typealias Step = @convention(c) (AnyClass, Selector, AnyObject) -> Void
        // A version with no step (6, 41) only changed the classes.
        let steps: [(Selector, Step)] = (old + 1 ... version).compactMap { number in
            let selector = NSSelectorFromString("doMigrationVersion\(number):")
            return class_getClassMethod(managerClass, selector).map {
                (selector, unsafeBitCast(method_getImplementation($0), to: Step.self))
            }
        }
        let configuration = try self.configuration(ofVersion: version, at: url)
        configuration.migrationBlock = { migration, _ in
            for (selector, step) in steps {
                step(managerClass, selector, migration)
            }
        }
        var failure: Error?
        let exception = try objcException {
            autoreleasepool {
                do {
                    _ = try self.open(configuration)
                }
                catch {
                    failure = error
                }
            }
        }
        XCTAssertNil(exception, "\(old) to \(version) stopped the app: \(exception?.reason ?? "")")
        XCTAssertNil(failure, "\(old) to \(version): the profile did not open")
        return exception == nil && failure == nil
    }

    /// Opens the profile at `url` as the app does (OCTManagerFactory): first by the configuration of today the realm
    /// manager makes, encrypted with the profile's key, where a step that throws is caught; then by the realm manager.
    private func openAsTheApp(_ url: URL, version: UInt64? = nil, file: StaticString = #filePath,
                              line: UInt = #line) throws -> OCTRealmManager? {
        let managerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let selector = NSSelectorFromString("createRealmWithFileURL:encryptionKey:error:")
        let method = try XCTUnwrap(class_getClassMethod(managerClass, selector), "the realm manager makes no realm")
        typealias Make = @convention(c) (AnyClass, Selector, NSURL, NSData?,
                                         AutoreleasingUnsafeMutablePointer<NSError?>?) -> Unmanaged<AnyObject>?
        let make = unsafeBitCast(method_getImplementation(method), to: Make.self)
        let key = self.key as NSData
        var opened = false
        var failure: NSError?
        let exception = try objcException {
            autoreleasepool {
                var error: NSError?
                opened = make(managerClass, selector, url as NSURL, key, &error) != nil
                failure = error
            }
        }
        let profile = version.map { "the profile of schema \($0)" } ?? "the profile"
        if let exception = exception {
            XCTFail("\(profile) stopped the app: \(exception.name.rawValue), \(exception.reason ?? "")", file: file, line: line)
            return nil
        }
        guard opened else {
            XCTFail("\(profile) did not open: \(failure.map { "\($0)" } ?? "no error")", file: file, line: line)
            return nil
        }
        return try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: url, encryptionKey: self.key), file: file, line: line)
    }

    /// The configuration of a profile of `version` at `url`: its classes, encrypted with the profile's key.
    private func configuration(ofVersion version: UInt64, at url: URL) throws -> RLMRealmConfiguration {
        let configuration = try GroupTestBed.appClass("RLMRealmConfiguration", as: RLMRealmConfiguration.Type.self).default()
        configuration.fileURL = url
        configuration.schemaVersion = version
        configuration.encryptionKey = key
        // The default configuration of the process may come with these from objcTox: a profile written here needs
        // neither, and one updated here is given its steps.
        configuration.deleteRealmIfMigrationNeeded = false
        configuration.migrationBlock = nil
        (configuration as AnyObject).setValue(try schema(ofVersion: version), forKey: "customSchema")
        return configuration
    }

    /// Today's classes without what came after `version` (additions): Realm's own schema objects, of the app's copy of
    /// Realm, copied whole (RLMSchema and RLMObjectSchema copy what they hold) and changed by key.
    private func schema(ofVersion version: UInt64) throws -> AnyObject {
        if todaysSchema == nil {
            let directory = try makeDirectory("today")
            let today = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
                .init(databaseFileURL: directory.appendingPathComponent("today.realm"), encryptionKey: nil))
            todaysSchema = try XCTUnwrap(today.realm.schema.copy() as? NSObject)
        }
        let schema = try XCTUnwrap(todaysSchema?.copy() as? NSObject)
        var laterProperties: [String: Set<String>] = [:]
        var laterClasses = Set<String>()
        for (added, classes) in Self.additions where added > version {
            for (className, properties) in classes {
                if properties.isEmpty {
                    laterClasses.insert(className)
                }
                else {
                    laterProperties[className, default: []].formUnion(properties)
                }
            }
        }
        let laterIndexes = Self.unversionedIndexes.mapValues { Set($0) }
        let objectSchemas = try XCTUnwrap(schema.value(forKey: "objectSchema") as? [AnyObject])
        var kept: [AnyObject] = []
        for objectSchema in objectSchemas {
            let className = try XCTUnwrap(objectSchema.value(forKey: "className") as? String)
            guard !laterClasses.contains(className) else {
                continue
            }
            if let later = laterProperties[className] {
                let properties = try XCTUnwrap(objectSchema.value(forKey: "properties") as? [AnyObject])
                let before = properties.filter { !later.contains(($0.value(forKey: "name") as? String) ?? "") }
                XCTAssertEqual(before.count, properties.count - later.count, "today's \(className) has each of \(later.sorted())")
                objectSchema.setValue(before, forKey: "properties")
            }
            if let unindexed = laterIndexes[className] {
                // A copy of each such property, without its index: today's schema is copied for every version.
                let properties = try XCTUnwrap(objectSchema.value(forKey: "properties") as? [AnyObject])
                var found = 0
                let before = try properties.map { property -> AnyObject in
                    guard unindexed.contains((property.value(forKey: "name") as? String) ?? "") else {
                        return property
                    }
                    XCTAssertEqual(property.value(forKey: "indexed") as? Bool, true,
                                   "today's \(className) indexes each of \(unindexed.sorted())")
                    let copy = try XCTUnwrap((property as? NSObject)?.copy() as? NSObject)
                    copy.setValue(false, forKey: "indexed")
                    found += 1
                    return copy
                }
                XCTAssertEqual(found, unindexed.count, "today's \(className) has each of \(unindexed.sorted())")
                objectSchema.setValue(before, forKey: "properties")
            }
            kept.append(objectSchema)
        }
        XCTAssertEqual(kept.count, objectSchemas.count - laterClasses.count, "today's profile has each of \(laterClasses.sorted())")
        schema.setValue(kept, forKey: "objectSchema")
        return schema
    }

    /// The app's RLMRealm of `configuration`, or the error it did not open with.
    private func open(_ configuration: RLMRealmConfiguration) throws -> RLMRealm {
        let realmClass: AnyClass = try XCTUnwrap(NSClassFromString("RLMRealm"))
        let selector = NSSelectorFromString("realmWithConfiguration:error:")
        let method = try XCTUnwrap(class_getClassMethod(realmClass, selector), "RLMRealm opens no configuration")
        typealias Open = @convention(c) (AnyClass, Selector, RLMRealmConfiguration,
                                         AutoreleasingUnsafeMutablePointer<NSError?>?) -> Unmanaged<RLMRealm>?
        var error: NSError?
        let opened = unsafeBitCast(method_getImplementation(method), to: Open.self)(realmClass, selector, configuration, &error)
        guard let realm = opened?.takeUnretainedValue() else {
            throw error ?? NSError(domain: "OldProfileMigrationTests", code: 1,
                                   userInfo: [NSLocalizedDescriptionKey: "the profile did not open"])
        }
        return realm
    }

    // MARK: - Rows

    /// The rows of `className` in the profile.
    private func rows(_ className: String, in manager: OCTRealmManager) throws -> [NSObject] {
        let results = try XCTUnwrap((manager.realm as AnyObject).perform(NSSelectorFromString("allObjects:"), with: className),
                                    "the profile has no \(className)")
        return try XCTUnwrap(results.takeUnretainedValue().value(forKey: "self") as? [NSObject])
    }

    /// The row of `className` with the key `identifier`.
    private func row(_ className: String, _ identifier: String, in manager: OCTRealmManager) throws -> NSObject {
        let found = try rows(className, in: manager).first { ($0.value(forKey: "uniqueIdentifier") as? String) == identifier }
        return try XCTUnwrap(found, "no \(className) \(identifier)")
    }

    /// Every row of the profile as a line: its class and each of its properties, the rows a link or a list leads to by
    /// their keys.
    private func dump(of manager: OCTRealmManager) throws -> Set<String> {
        var lines = Set<String>()
        for objectSchema in try XCTUnwrap(manager.realm.schema.value(forKey: "objectSchema") as? [AnyObject]) {
            let className = try XCTUnwrap(objectSchema.value(forKey: "className") as? String)
            let properties = try XCTUnwrap(objectSchema.value(forKey: "properties") as? [AnyObject])
                .compactMap { $0.value(forKey: "name") as? String }
                .sorted()
            for row in try rows(className, in: manager) {
                lines.insert(([className] + properties.map { "\($0)=\(text(of: row.value(forKey: $0)))" }).joined(separator: " "))
            }
        }
        return lines
    }

    /// A value of a row as a line: a row a link leads to by its key, a list by the keys of its rows, bytes in base 64.
    private func text(of value: Any?) -> String {
        guard let value = value, !(value is NSNull) else {
            return "nil"
        }
        if let object = value as? NSObject {
            if let list: AnyClass = NSClassFromString("RLMArray"), object.isKind(of: list) {
                let keys = (object.value(forKey: "uniqueIdentifier") as? [Any]) ?? []
                return "[" + keys.map { text(of: $0) }.joined(separator: ",") + "]"
            }
            if let row: AnyClass = NSClassFromString("RLMObject"), object.isKind(of: row) {
                return "->" + text(of: object.value(forKey: "uniqueIdentifier"))
            }
        }
        if let data = value as? Data {
            return data.base64EncodedString()
        }
        return "\(value)"
    }

    // MARK: - The history kept across versions (docs/KEEP-HISTORY.md)

    /// A profile a newer version wrote (a build of TestFlight, then the older build of the App Store over it): the
    /// start stops with its own error before anything opens or moves it, and the file and its folder stay as they
    /// were. The version of the schema this build counts as its own is the code's (+currentSchemaVersion), not a
    /// number of the test.
    func testAProfileANewerVersionWroteIsLeftAsItIs() throws {
        let directory = try makeDirectory("newer")
        let url = directory.appendingPathComponent("profile.realm")
        let managerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        try writeProfile(ofVersion: managerClass.currentSchemaVersion() + 1, at: url)
        let bytes = try Data(contentsOf: url)
        let entries = try FileManager.default.contentsOfDirectory(atPath: directory.path).sorted()

        let keep = try GroupTestBed.appClass("OCTKeepHistory", as: OCTKeepHistory.Type.self)
        XCTAssertThrowsError(try keep.prepareDatabase(at: url, encryptionKey: key)) { error in
            XCTAssertEqual((error as NSError).domain, kOCTManagerErrorDomain)
            XCTAssertEqual((error as NSError).code, OCTManagerInitError.databaseNewerThanApp.rawValue)
        }
        XCTAssertThrowsError(try autoreleasepool { () -> Void in
            let manager = try managerClass.init(openingDatabaseAt: url, encryptionKey: key)
            manager.realm.invalidate()
        }) { error in
            XCTAssertEqual((error as NSError).domain, kOCTManagerErrorDomain)
            XCTAssertEqual((error as NSError).code, OCTManagerInitError.databaseNewerThanApp.rawValue)
        }
        XCTAssertEqual(try Data(contentsOf: url), bytes, "the profile a newer version wrote was changed")
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: directory.path).sorted(), entries)
        XCTAssertEqual(historyMovedAside(beside: url), [])
    }

    /// The report of 01.01: a build of TestFlight wrote the profile (schema 59), the App Store's 1.4.45 (schema 56) did
    /// not open it and moved it aside (.corrupt), with an empty profile in its place, where the person wrote since. The
    /// next start of this version takes the history back in place of the empty profile, with what was written since, to
    /// the contact and the chat it had; the copy stays beside it as it was.
    func testTheHistoryAnOlderBuildMovedAsideComesBackAtTheNextStart() throws {
        let directory = try makeDirectory("moved-aside")
        let url = directory.appendingPathComponent("profile.realm")
        let aside = URL(fileURLWithPath: url.path + ".corrupt")
        try writeProfile(ofVersion: 59, at: aside)
        let asideBytes = try Data(contentsOf: aside)
        // The empty profile of 1.4.45: the contact again from the save, with a key of another case, and a text since.
        try autoreleasepool {
            let realm = try open(try configuration(ofVersion: 56, at: url))
            realm.beginWriteTransaction()
            let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            friend.uniqueIdentifier = "friend-again"
            friend.publicKey = Self.hexKey("f1").lowercased()
            friend.nickname = "sailor"
            realm.add(friend)
            let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.uniqueIdentifier = "chat-again"
            chat.friends.add(friend)
            realm.add(chat)
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.uniqueIdentifier = "text-since"
            text.text = "Are you there?"
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.uniqueIdentifier = "since"
            message.chatUniqueIdentifier = "chat-again"
            message.senderUniqueIdentifier = "friend-again"
            message.dateInterval = Self.written + 1_000
            message.sortTimestamp = message.dateInterval
            message.messageText = text
            realm.add(message)
            chat.lastMessage = message
            try realm.commitWriteTransaction()
            realm.invalidate()
        }

        let keep = try GroupTestBed.appClass("OCTKeepHistory", as: OCTKeepHistory.Type.self)
        XCTAssertNoThrow(try keep.prepareDatabase(at: url, encryptionKey: key))
        let current = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self).currentSchemaVersion()
        try autoreleasepool {
            let manager = try XCTUnwrap(try openAsTheApp(url))
            XCTAssertEqual(manager.realm.configuration.schemaVersion, current)
            XCTAssertEqual(try messageKeys(in: manager.realm, chat: "chat-1"), ["m1", "m2", "m3", "m4", "m5", "since"])
            XCTAssertEqual(try messageKeys(in: manager.realm, chat: "group-1"), ["g1", "g2"])
            XCTAssertEqual(try messageKeys(in: manager.realm, chat: "chat-again"), [])
            XCTAssertEqual(try rows("OCTFriend", in: manager).count, 1)
            XCTAssertEqual(try row("OCTMessageAbstract", "since", in: manager).value(forKey: "senderUniqueIdentifier")
                as? String, "friend-1")
            XCTAssertEqual(try row("OCTChat", "chat-1", in: manager).value(forKey: "enteredText") as? String, "Draft")
            manager.realm.invalidate()
        }
        XCTAssertEqual(historyMovedAside(beside: url), [])
        let entries = try FileManager.default.contentsOfDirectory(atPath: directory.path)
        let restoredName = "^profile\\.realm\\.restored-[0-9]{8}T[0-9]{6}Z(-[0-9]+)?$"
        let restored = entries.filter { $0.range(of: restoredName, options: .regularExpression) != nil }
        XCTAssertEqual(restored.count, 1, "\(entries.sorted())")
        if let copy = restored.first {
            XCTAssertEqual(try Data(contentsOf: directory.appendingPathComponent(copy)), asideBytes,
                           "the copy taken back was changed")
        }
        XCTAssertEqual(entries.filter { $0.hasPrefix("profile.realm.fallback-") && !$0.contains(".lock") }.count, 1,
                       "\(entries.sorted())")
    }

    // MARK: - Helpers

    private static func hexKey(_ pair: String) -> String {
        return String(repeating: pair, count: 32)
    }

    private func makeDirectory(_ name: String) throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("old-profile-\(name)-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        return directory
    }

    /// The Objective-C exception `body` throws, nil if none: the app's ExceptionHandling catches it, found at run time as
    /// the app's classes are (appClass), so that the test fails where the app would stop.
    private func objcException(in body: @escaping () -> Void) throws -> NSException? {
        typealias TryCatch = @convention(c) (AnyClass, Selector, @convention(block) () -> Void,
                                             @convention(block) (NSException) -> Void) -> Void
        let handling: AnyClass = try XCTUnwrap(NSClassFromString("ExceptionHandling"), "the app has no ExceptionHandling")
        let selector = NSSelectorFromString("tryWithBlock:catch:")
        let method = try XCTUnwrap(class_getClassMethod(handling, selector), "ExceptionHandling has no tryWithBlock:catch:")
        var caught: NSException?
        unsafeBitCast(method_getImplementation(method), to: TryCatch.self)(handling, selector, body, { caught = $0 })
        return caught
    }
}

/// KHANDAQ (docs/KEEP-HISTORY.md): what lies beside the database at `url` of its history moved or kept aside: the copy
/// an earlier build moved aside (.corrupt) and the copies kept aside since (.kept-<time>), none of their side files.
func historyMovedAside(beside url: URL) -> [String] {
    let name = url.lastPathComponent
    let entries = (try? FileManager.default.contentsOfDirectory(atPath: url.deletingLastPathComponent().path)) ?? []
    let sideFile = "\\.(lock|note|management|attempts)$"
    return entries.filter {
        $0 == name + ".corrupt"
            || ($0.hasPrefix(name + ".kept-") && $0.range(of: sideFile, options: .regularExpression) == nil)
    }.sorted()
}
