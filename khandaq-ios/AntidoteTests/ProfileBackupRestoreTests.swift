// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/// KHANDAQ (PRF-02, 12.12.2026): a restore of a backup of version 2 on iOS (docs/PROFILE-BACKUP.md section 6, 10.3):
/// the vectors' backups staged as objcTox keeps a profile and read back from it (the save under the new password, the
/// rows of Realm, the marks of air-local.json, the files, the look), a backup made here from a snapshot and restored,
/// and the refusals that leave nothing behind (a wrong password, a cut file, Cancel).
final class ProfileBackupRestoreTests: XCTestCase {
    private var folder: URL!

    override func setUp() {
        super.setUp()
        folder = URL(fileURLWithPath: NSTemporaryDirectory(), isDirectory: true)
            .appendingPathComponent("kq-restore-" + UUID().uuidString, isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    private func vectors() throws -> [String: Any] {
        return try AppearanceCascadeTests.json("tools/profile-backup/profile_backup_vectors.json")
    }

    private func hex(_ value: Any?) -> Data {
        let text = value as? String ?? ""
        var out = Data()
        var index = text.startIndex
        while index < text.endIndex, let next = text.index(index, offsetBy: 2, limitedBy: text.endIndex) {
            out.append(UInt8(text[index..<next], radix: 16) ?? 0)
            index = next
        }
        return out
    }

    private func backup(_ index: Int) throws -> (file: URL, password: String, reads: [String: Any]) {
        let one = try XCTUnwrap((try vectors()["backups"] as? [Any])?[index] as? [String: Any])
        let file = folder.appendingPathComponent("backup-\(index).kbk")
        try hex(one["file"]).write(to: file)
        return (file, one["password"] as? String ?? "", one["reads"] as? [String: Any] ?? [:])
    }

    /// The vectors' backup staged into a folder, the database left open to be read.
    private func stage(_ file: URL, password: String, secret: String = "Restored 2026 here") throws
        -> (ProfileBackupRestore.Stager, URL) {
        let staging = folder.appendingPathComponent("staging-" + UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: staging, withIntermediateDirectories: true)
        let target = folder.appendingPathComponent("Profile", isDirectory: true)
        let stager = ProfileBackupRestore.Stager(staging: staging, target: target, secret: secret, screenLongest: 1000,
                                                 total: 1, sealing: AirSpaceSealing(key: Data(repeating: 7, count: 32)),
                                                 progress: { _ in true })
        let reader = ProfileBackup.FileReader(ProfileBackup.DataSource(try Data(contentsOf: file)))
        try reader.readHeader()
        try reader.unlock(password: password)
        try ProfileBackup.readContent(reader, stager)
        try stager.finish(closing: false)
        return (stager, staging)
    }

    /// The objects of a class of the database. The app's copies of objcTox's classes are not the test bundle's, so a
    /// cast with `as?` fails on them: they are taken as they are (as the other tests of the database do).
    private func objects<T: RLMObject>(_ type: T.Type, _ name: String, in realm: RLMRealm,
                                       _ predicate: NSPredicate? = nil) -> [T] {
        var results: RLMResults<AnyObject> = predicate.map { type.objects(in: realm, with: $0) } ?? type.allObjects(in: realm)
        if name == "OCTMessageAbstract" {
            results = results.sortedResults(using: OCTMessageAbstract.chatOrderSortDescriptors(ascending: true))
        }
        return (0..<results.count).map { unsafeBitCast(results.object(at: $0) as AnyObject, to: T.self) }
    }

    private func rows(in realm: RLMRealm, chat: OCTChat) -> [OCTMessageAbstract] {
        return objects(OCTMessageAbstract.self, "OCTMessageAbstract", in: realm,
                       NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
    }

    private func chat(in realm: RLMRealm, _ format: String) throws -> OCTChat {
        return try XCTUnwrap(objects(OCTChat.self, "OCTChat", in: realm, NSPredicate(format: format)).first)
    }

    func testTheEverythingBackupIsStagedAsAProfile() throws {
        let one = try backup(1)
        let (stager, staging) = try stage(one.file, password: one.password)
        let realm = try XCTUnwrap(stager.realm)
        defer {
            realm.invalidate()
        }
        // The save, under the new password: the identity of the backup.
        let save = try Data(contentsOf: staging.appendingPathComponent("save.tox"))
        let plain = try OCTToxEncryptSave.decryptData(save, withPassphrase: "Restored 2026 here")
        XCTAssertEqual(Data(SHA256.hash(data: plain)).map { String(format: "%02x", $0) }.joined(),
                       one.reads["identitySha256"] as? String)
        // The chats of Realm: a person, a group and Saved Messages.
        XCTAssertEqual(objects(OCTChat.self, "OCTChat", in: realm).count, 3)
        let person = try chat(in: realm, "isGroup == NO AND isSavedMessages == NO")
        let group = try chat(in: realm, "isGroup == YES")
        let saved = try chat(in: realm, "isSavedMessages == YES")
        let people = try XCTUnwrap(try vectors()["people"] as? [String: Any])
        let bilal = try XCTUnwrap(people["bilal"] as? String)
        let friend = unsafeBitCast(try XCTUnwrap(person.friends.firstObject()) as AnyObject, to: OCTFriend.self)
        XCTAssertEqual(friend.publicKey, bilal)
        XCTAssertEqual(friend.nickname, "Bilal (work)")
        XCTAssertEqual(person.enteredText, "See you after Asr")
        XCTAssertEqual(group.groupChatIdHex, people["group"] as? String)
        XCTAssertEqual(group.groupName, "Study circle")
        XCTAssertEqual(group.groupNumber, -1)
        XCTAssertEqual(saved.enteredText, "milk, dates")
        // The history comes read, and the list keeps the order of the last messages.
        for chat in [person, group, saved] {
            XCTAssertGreaterThanOrEqual(chat.lastReadDateInterval, chat.lastActivityDateInterval)
        }
        XCTAssertEqual(person.lastActivityDateInterval, 1765500074.0, accuracy: 0.0005)

        let personRows = rows(in: realm, chat: person)
        // "Not sent yet" waits with Send again in air-local.json, never as a row any loop sends.
        XCTAssertEqual(personRows.count, 11)
        XCTAssertEqual(stager.local.failedSends(chatId: person.uniqueIdentifier).map { $0.text }, ["Not sent yet"])
        let first = personRows[0]
        XCTAssertEqual(first.messageText?.text, "Assalamu alaikum")
        XCTAssertEqual(first.senderUniqueIdentifier, friend.uniqueIdentifier)
        XCTAssertFalse(first.isOutgoing())
        XCTAssertEqual(first.sortTimestamp, 1765500000.0, accuracy: 0.0005)
        XCTAssertEqual(first.reactionsJSON.flatMap { ChatReactionsFormat.ownEmoji(from: $0) }, "👍")
        let edited = personRows[1]
        XCTAssertTrue(edited.isOutgoing())
        XCTAssertTrue(edited.edited)
        XCTAssertEqual(edited.editedTimestamp, 1765500120.0, accuracy: 0.0005)
        XCTAssertEqual(edited.messageText?.isDelivered, true)
        XCTAssertEqual(edited.messageText?.msgv3HashHex, "6ba9969666b415dc2abc9c05eaf116297b4c9ee078125d2ffee7dc86736dc9c6")
        XCTAssertEqual(stager.marks.messagePins[person.uniqueIdentifier], [edited.uniqueIdentifier])
        // The photo and the voice message came with their bytes; the lecture is a file that is not here.
        let garden = try XCTUnwrap(personRows.first { $0.messageFile?.fileName == "garden.jpg" })
        XCTAssertEqual(garden.messageFile?.fileType, .ready)
        let gardenPath = try XCTUnwrap(garden.messageFile?.internalFilePath)
        let gardenName = (gardenPath as NSString).lastPathComponent
        let gardenBytes = try Data(contentsOf: staging.appendingPathComponent("files").appendingPathComponent(gardenName))
        XCTAssertEqual(gardenBytes.count, 320)
        XCTAssertTrue(personRows.contains { $0.messageText?.text == "Our garden" && $0.isCaption })
        let lecture = try XCTUnwrap(personRows.first { $0.messageFile?.fileName == "lecture.pdf" })
        XCTAssertEqual(lecture.messageFile?.fileType, .canceled)
        XCTAssertTrue(stager.outcome.filesLeftOut)
        let calls = personRows.compactMap { $0.messageCall }
        XCTAssertEqual(calls.map { $0.callDuration }, [95, 0])
        XCTAssertEqual(calls.map { $0.callEvent }, [.answered, .unanswered])
        // "sent" is restored as delivered: no loop sends it once more.
        let waves = try XCTUnwrap(personRows.last)
        XCTAssertEqual(waves.messageText?.text, "waves")
        XCTAssertEqual(waves.messageText?.type, .action)
        XCTAssertEqual(waves.messageText?.isDelivered, true)

        let groupRows = rows(in: realm, chat: group)
        XCTAssertEqual(groupRows.count, 6)
        let hafsa = groupRows[0]
        XCTAssertFalse(hafsa.isOutgoing())
        XCTAssertEqual(hafsa.messageText?.groupSenderPubkey, people["member"] as? String)
        XCTAssertEqual(hafsa.messageText?.groupPeerName, "Hafsa")
        XCTAssertEqual(hafsa.messageText?.messageId, 0x0A1B2C3D)
        XCTAssertTrue(groupRows[1].isOutgoing())
        XCTAssertTrue(groupRows[2].groupHistorySync)
        XCTAssertFalse(groupRows[2].isOutgoing())
        XCTAssertTrue(groupRows[3].groupPrivateMessage)
        XCTAssertEqual(groupRows[3].groupPrivatePeerPubkey, (people["member"] as? String)?.lowercased())
        XCTAssertTrue(groupRows[4].isOutgoing() && groupRows[4].groupPrivateMessage)
        XCTAssertEqual(groupRows[5].messageFile?.groupSenderPubkey, (people["member"] as? String)?.lowercased())
        // A reaction of a member given by key stays the key; ours is "-OWN-".
        XCTAssertTrue(groupRows[1].reactionsJSON?.contains(people["member"] as? String ?? "?") == true)
        XCTAssertEqual(rows(in: realm, chat: saved).map { $0.messageText?.text ?? "" },
                       ["Passport number is in the drawer", "Call the clinic"])

        // air-local.json: the block list, the hidden member, the mute, the sound, the verified date.
        XCTAssertEqual(stager.local.blockedKeys, [people["stranger"] as? String ?? "?"])
        XCTAssertEqual(stager.local.hiddenMemberKeys, [people["other"] as? String ?? "?"])
        XCTAssertEqual(stager.local.storedMutedUntil(chatKey: bilal), 1766104800)
        XCTAssertEqual(stager.local.chatSound(chatKey: bilal), "chime")
        XCTAssertEqual(stager.local.verifiedAt(publicKey: bilal)?.timeIntervalSince1970 ?? 0, 1765413600, accuracy: 0.001)
        // The pins and the star of the person, by the chat's unique identifier, written once the profile is in.
        XCTAssertEqual(stager.marks.pinnedChats, [ChatFavoritesStore.favoriteKey(for: person)])
        XCTAssertEqual(stager.marks.favourites, [ChatFavoritesStore.favoriteKey(for: person)])
        // The look with its photo and the per-chat map with the chat's photo.
        let wallpapers = staging.appendingPathComponent("wallpapers")
        let photos = (try? FileManager.default.contentsOfDirectory(atPath: wallpapers.path)) ?? []
        XCTAssertEqual(photos.count, 2, "\(photos)")
        XCTAssertTrue(photos.contains("a1b2c3d4e5f60718.jpg"))
    }

    /// KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 6; PROFILE-BACKUP.md section 6, rule 11): a restored profile is
    /// not a new one. It never joins Khandaq Community by itself, and a mute for good the backup gave the Community
    /// stays: before this the restore set autoJoinDone alone, and the lift of 0.2.60 turned that sound on at the first
    /// start. The marks are those of the "restore" cases of tools/community-hint.
    func testARestoredProfileNeverJoinsTheCommunityAndKeepsItsMute() throws {
        let cases = try XCTUnwrap(try AppearanceCascadeTests.json("tools/community-hint/community_hint_vectors.json")["restore"]
            as? [[String: Any]])
        XCTAssertEqual(cases.count, 2)
        XCTAssertEqual(cases[0]["backupHintSeen"] as? Bool, false)
        let marks = try XCTUnwrap(cases[0]["marks"] as? [String: Bool])
        XCTAssertEqual(marks.keys.sorted(), ["autoJoinDone", "soundRestored"])

        let one = try backup(0)
        let (stager, staging) = try stage(one.file, password: one.password)
        XCTAssertEqual(stager.local.communityAutoJoinDone, marks["autoJoinDone"])
        XCTAssertEqual(stager.local.communitySoundRestored, marks["soundRestored"])
        XCTAssertFalse(stager.local.communityLeft)
        // Kept in the restored profile's air-local.json, as the next start reads it.
        let read = AirLocalStore(sealing: AirSpaceSealing(key: Data(repeating: 7, count: 32)))
        read.attach(directory: staging)
        XCTAssertTrue(read.communityAutoJoinDone)
        XCTAssertTrue(read.communitySoundRestored)
        XCTAssertFalse(read.communityLeft)
        // Connected, the Community not in the save: never joined by itself.
        XCTAssertFalse(KhandaqCommunity.shouldAutoJoin(connected: true, autoJoinDone: read.communityAutoJoinDone,
                                                       left: read.communityLeft, alreadyInGroup: false))
        // The Community in the save, muted for good: the start's lift (ActiveSessionCoordinator) leaves it so.
        var unmuted = 0
        XCTAssertFalse(KhandaqCommunity.restoreSound(marks: read, chat: { () -> String? in KhandaqCommunity.chatIdHex },
                                                     isSilent: { _ in true }, unmute: { _ in unmuted += 1 }))
        XCTAssertEqual(unmuted, 0)
    }

    /// KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): Got it on the card of Khandaq Community goes in the profile
    /// section of a backup made here, and a restore of it sets the mark beside the two of every restored profile (the
    /// second "restore" case of tools/community-hint); a backup without it leaves the card to show.
    func testGotItOnTheCommunityCardGoesWithTheBackup() throws {
        let cases = try XCTUnwrap(try AppearanceCascadeTests.json("tools/community-hint/community_hint_vectors.json")["restore"]
            as? [[String: Any]])
        let marks = try XCTUnwrap(cases[1]["marks"] as? [String: Bool])
        XCTAssertEqual(cases[1]["backupHintSeen"] as? Bool, true)
        XCTAssertEqual(marks.keys.sorted(), ["autoJoinDone", "hintSeen", "soundRestored"])
        let people = try XCTUnwrap(try vectors()["people"] as? [String: Any])
        let me = try XCTUnwrap(people["me"] as? [String: Any])
        for seen in [true, false] {
            var snapshot = ProfileBackupExport.Snapshot()
            snapshot.name = "Amina"
            snapshot.app = "1.4.41"
            snapshot.madeMs = 1765503600000
            snapshot.save = hex(me["save"])
            snapshot.communityHintSeen = seen
            let sink = ProfileBackup.DataSink()
            _ = try ProfileBackupExport.write(snapshot, choice: ProfileBackupExport.Choice(), to: sink,
                                              password: "Backup 2026 here", passes: 1, memoryKib: 8)
            let made = folder.appendingPathComponent("hint-\(seen).kbk")
            try sink.data.write(to: made)
            let (stager, _) = try stage(made, password: "Backup 2026 here")
            XCTAssertEqual(stager.local.communityHintSeen, seen)
            XCTAssertEqual(stager.local.communityAutoJoinDone, marks["autoJoinDone"])
            XCTAssertEqual(stager.local.communitySoundRestored, marks["soundRestored"])
        }
    }

    func testANewerLookIsLeftOutAndTheRestIsRestored() throws {
        let one = try backup(3)
        let (stager, _) = try stage(one.file, password: one.password)
        defer {
            stager.realm?.invalidate()
        }
        XCTAssertTrue(stager.outcome.lookNewer)
        XCTAssertEqual(objects(OCTChat.self, "OCTChat", in: try XCTUnwrap(stager.realm)).count, 3)
    }

    func testARestoreMovesInAndWrongPasswordsAndCutFilesLeaveNothing() throws {
        let one = try backup(1)
        let target = folder.appendingPathComponent("Moved in", isDirectory: true)
        let root = folder.appendingPathComponent("restore-staging", isDirectory: true)
        let sealing = AirSpaceSealing(key: Data(repeating: 9, count: 32))
        func request(_ url: URL, _ password: String) -> ProfileBackupRestore.Request {
            return ProfileBackupRestore.Request(url: url, backupPassword: password, folder: "Moved in",
                                                secret: .password("Restored 2026 here"), replace: false)
        }
        // A wrong password: refused, nothing made.
        XCTAssertThrowsError(try ProfileBackupRestore.restore(request(one.file, "Sabr 2026 hikmaH"), target: target, root: root,
                                                             screenLongest: 1000, sealing: sealing, writeMarks: false)) { error in
            XCTAssertEqual((error as? ProfileBackup.Refusal)?.code, .wrongPassword)
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: target.path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: root.path))
        // A cut file: damaged, nothing made.
        let cut = folder.appendingPathComponent("cut.kbk")
        let whole = try Data(contentsOf: one.file)
        try whole.prefix(whole.count - 30).write(to: cut)
        XCTAssertThrowsError(try ProfileBackupRestore.restore(request(cut, one.password), target: target, root: root,
                                                             screenLongest: 1000, sealing: sealing, writeMarks: false)) { error in
            XCTAssertEqual((error as? ProfileBackup.Refusal)?.code, .damaged)
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: target.path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: root.path))
        // Cancel halfway: nothing made.
        XCTAssertThrowsError(try ProfileBackupRestore.restore(request(one.file, one.password), target: target, root: root,
                                                             screenLongest: 1000, sealing: sealing, writeMarks: false,
                                                             progress: { $0 < 0.5 })) { error in
            XCTAssertEqual((error as? ProfileBackup.Refusal)?.code, .cancelled)
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: target.path))
        // The whole file: the profile's folder is there, with its save, database and key, and no staging left.
        let outcome = try ProfileBackupRestore.restore(request(one.file, one.password), target: target, root: root,
                                                       screenLongest: 1000, sealing: sealing, writeMarks: false)
        XCTAssertEqual(outcome.secret, "Restored 2026 here")
        for name in ["save.tox", "database", "database.encryptionkey", "air-local.json"] {
            XCTAssertTrue(FileManager.default.fileExists(atPath: target.appendingPathComponent(name).path), name)
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: root.path))
        // The same ID again, in place of it: the folder is replaced, never two side by side.
        let marker = target.appendingPathComponent("marker")
        try Data("old".utf8).write(to: marker)
        var replace = request(one.file, one.password)
        replace.replace = true
        _ = try ProfileBackupRestore.restore(replace, target: target, root: root, screenLongest: 1000, sealing: sealing,
                                             writeMarks: false)
        XCTAssertFalse(FileManager.default.fileExists(atPath: marker.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: target.appendingPathComponent("save.tox").path))
        // Without Replace a folder that is there is never written over.
        XCTAssertThrowsError(try ProfileBackupRestore.restore(request(one.file, one.password), target: target, root: root,
                                                             screenLongest: 1000, sealing: sealing, writeMarks: false))
    }

    func testTheSummaryIsReadBeforeRestore() throws {
        let one = try backup(1)
        let summary = try ProfileBackupRestore.openBackup(one.file, password: one.password)
        let people = try XCTUnwrap(try vectors()["people"] as? [String: Any])
        let me = try XCTUnwrap(people["me"] as? [String: Any])
        XCTAssertEqual(summary.publicKey, (me["public"] as? String)?.uppercased())
        XCTAssertEqual(summary.counts.chats, 3)
        XCTAssertEqual(summary.counts.files, 2)
        let meta = try XCTUnwrap(one.reads["meta"] as? [String: Any])
        XCTAssertEqual(summary.client, meta["client"] as? String)
        // W22 filled in: the day, where it was made, the chats, the files, the size; no placeholder left empty.
        let line = ProfileBackupRestore.summaryLine(summary)
        XCTAssertFalse(line.contains("(null)"), line)
        XCTAssertFalse(line.contains("%"), line)
        XCTAssertTrue(line.contains(summary.client == "android" ? "Android" : summary.client == "ios" ? "iPhone" : ""), line)
        XCTAssertThrowsError(try ProfileBackupRestore.openBackup(one.file, password: "wrong 2026 x")) { error in
            XCTAssertEqual((error as? ProfileBackup.Refusal)?.code, .wrongPassword)
        }
        // A file of version 1 and one of a newer version are refused by their first bytes, before a password.
        let v1 = try XCTUnwrap(try vectors()["v1"] as? [String: Any])
        let old = folder.appendingPathComponent("v1.kbk")
        try hex(v1["file"]).write(to: old)
        XCTAssertEqual(ProfileBackupRestore.refusalOfHead(ProfileBackupRestore.firstBytes(of: old))?.code, .androidV1)
        var newer = Data(ProfileBackup.magic)
        newer.append(3)
        XCTAssertEqual(ProfileBackupRestore.refusalOfHead(newer)?.code, .newer)
        XCTAssertNil(ProfileBackupRestore.refusalOfHead(ProfileBackupRestore.firstBytes(of: one.file)))
        XCTAssertEqual(ProfileBackupRestore.refusalOfHead(Data("toxEsave".utf8))?.code, .notBackup)
    }

    /// A snapshot made by hand (as gather makes one from Realm) written here and restored here.
    func testABackupMadeHereRestoresHere() throws {
        let people = try XCTUnwrap(try vectors()["people"] as? [String: Any])
        let me = try XCTUnwrap(people["me"] as? [String: Any])
        let bilal = try XCTUnwrap(people["bilal"] as? String)
        let photo = folder.appendingPathComponent("photo.jpg")
        let photoBytes = Data([0xFF, 0xD8, 0xFF] + [UInt8](repeating: 0x42, count: 5000))
        try photoBytes.write(to: photo)
        var snapshot = ProfileBackupExport.Snapshot()
        snapshot.name = "Amina"
        snapshot.app = "1.4.40"
        snapshot.madeMs = 1765503600000
        snapshot.save = hex(me["save"])
        snapshot.blocked = [people["stranger"] as? String ?? ""]
        var text = ProfileBackupRow(content: .text("Assalamu alaikum", action: false), timeMs: 1765500000000, ours: false,
                                    author: bilal)
        text.reactions = [ProfileBackupRow.Reaction(emoji: "❤️", actors: ["me"])]
        var mine = ProfileBackupRow(content: .text("Wa alaikum assalam", action: false), timeMs: 1765500060000, ours: true)
        mine.state = "read"
        mine.editedMs = 1765500120000
        mine.pinned = true
        let file = ProfileBackupRow(content: .file(name: "photo.jpg", size: Int64(photoBytes.count),
                                                   id: String(repeating: "AB", count: 32), sha256: nil, reply: nil),
                                    timeMs: 1765500070000, ours: false, author: bilal)
        let twice = ProfileBackupRow(content: .file(name: "photo again.jpg", size: Int64(photoBytes.count),
                                                    id: String(repeating: "CD", count: 32), sha256: nil, reply: nil),
                                     timeMs: 1765500071000, ours: true)
        var chat = ProfileBackupExport.Chat(header: KQJSONObject([("chat", .string("person")), ("key", .string(bilal)),
                                                                  ("pinned", .bool(true))]),
                                            kind: .person, rows: [text, mine, file, twice])
        chat.files = [2: ProfileBackupExport.FileRef(path: photo.path, size: Int64(photoBytes.count)),
                      3: ProfileBackupExport.FileRef(path: photo.path, size: Int64(photoBytes.count))]
        snapshot.chats = [chat]
        let sink = ProfileBackup.DataSink()
        _ = try ProfileBackupExport.write(snapshot, choice: ProfileBackupExport.Choice(), to: sink,
                                          password: "Backup 2026 here", passes: 1, memoryKib: 8)
        let made = folder.appendingPathComponent("made.kbk")
        try sink.data.write(to: made)
        let summary = try ProfileBackupRestore.openBackup(made, password: "Backup 2026 here")
        XCTAssertEqual(summary.counts, ProfileBackup.Counts(chats: 1, messages: 4, files: 1, fileBytes: Int64(photoBytes.count)))
        XCTAssertEqual(summary.client, "ios")
        let (stager, staging) = try stage(made, password: "Backup 2026 here")
        let realm = try XCTUnwrap(stager.realm)
        defer {
            realm.invalidate()
        }
        let person = try XCTUnwrap(objects(OCTChat.self, "OCTChat", in: realm).first)
        let restored = rows(in: realm, chat: person)
        XCTAssertEqual(restored.map { $0.messageText?.text ?? $0.messageFile?.fileName ?? "" },
                       ["Assalamu alaikum", "Wa alaikum assalam", "photo.jpg", "photo again.jpg"])
        XCTAssertEqual(restored[0].reactionsJSON.flatMap { ChatReactionsFormat.ownEmoji(from: $0) }, "❤️")
        XCTAssertEqual(restored[1].editedTimestamp, 1765500120.0, accuracy: 0.0005)
        // The same bytes in two rows: one section, and each row a copy of its own.
        let paths = restored[2...3].compactMap { $0.messageFile?.internalFilePath }
        XCTAssertEqual(Set(paths).count, 2)
        for path in paths {
            let name = (path as NSString).lastPathComponent
            XCTAssertEqual(try Data(contentsOf: staging.appendingPathComponent("files").appendingPathComponent(name)), photoBytes)
        }
        XCTAssertEqual(stager.local.blockedKeys, snapshot.blocked)
    }

    /// Backups of the other clients (KHANDAQ_BACKUP_CROSS: "path|password;..." through TEST_RUNNER_), staged here as a
    /// restore stages them; skipped without it. With KHANDAQ_BACKUP_OUT the backup made here goes there for the reference.
    func testBackupsOfTheOtherClientsRestoreHere() throws {
        let env = ProcessInfo.processInfo.environment
        if let out = env["KHANDAQ_BACKUP_OUT"] {
            try testABackupMadeHereRestoresHere()
            try FileManager.default.copyItem(at: folder.appendingPathComponent("made.kbk"), to: URL(fileURLWithPath: out))
        }
        guard let cross = env["KHANDAQ_BACKUP_CROSS"], !cross.isEmpty else {
            throw XCTSkip("no backups of the other clients given")
        }
        for pair in cross.split(separator: ";") {
            let parts = pair.split(separator: "|", maxSplits: 1).map(String.init)
            let file = URL(fileURLWithPath: parts[0])
            let summary = try ProfileBackupRestore.openBackup(file, password: parts[1])
            let (stager, _) = try stage(file, password: parts[1])
            let realm = try XCTUnwrap(stager.realm)
            let chats = objects(OCTChat.self, "OCTChat", in: realm)
            let rows = chats.reduce(0) { $0 + self.rows(in: realm, chat: $1).count }
            print("CROSS \(file.lastPathComponent) client=\(summary.client) app=\(summary.app) chats=\(chats.count)/\(summary.counts.chats) "
                + "rows=\(rows) failedSends=\(chats.reduce(0) { $0 + stager.local.failedSends(chatId: $1.uniqueIdentifier).count }) "
                + "messages=\(summary.counts.messages) files=\(summary.counts.files) newer=\(stager.outcome.newerMessages)")
            XCTAssertEqual(Int64(chats.count), summary.counts.chats, file.lastPathComponent)
            realm.invalidate()
        }
    }

    func testAFileThatChangesWhileItIsSealedFailsTheBackup() throws {
        let people = try XCTUnwrap(try vectors()["people"] as? [String: Any])
        let me = try XCTUnwrap(people["me"] as? [String: Any])
        let photo = folder.appendingPathComponent("changing.jpg")
        try Data(repeating: 1, count: 1000).write(to: photo)
        var snapshot = ProfileBackupExport.Snapshot()
        snapshot.save = hex(me["save"])
        var chat = ProfileBackupExport.Chat(header: KQJSONObject([("chat", .string("saved"))]), kind: .saved,
                                            rows: [ProfileBackupRow(content: .file(name: "changing.jpg", size: 1000,
                                                                                   id: String(repeating: "EF", count: 32),
                                                                                   sha256: nil, reply: nil),
                                                                    timeMs: 1, ours: true)])
        chat.files = [0: ProfileBackupExport.FileRef(path: photo.path, size: 1000)]
        snapshot.chats = [chat]
        var changed = false
        XCTAssertThrowsError(try ProfileBackupExport.write(snapshot, choice: ProfileBackupExport.Choice(),
                                                           to: ProfileBackup.DataSink(), password: "Backup 2026 here",
                                                           passes: 1, memoryKib: 8, progress: { share in
            // Once the first pass has hashed it, the file changes before it is sealed.
            if share > 0.3, !changed {
                changed = true
                try? Data(repeating: 2, count: 1000).write(to: photo)
            }
            return true
        })) { error in
            XCTAssertEqual((error as? ProfileBackup.Refusal)?.code, .notWritten)
        }
    }

    /// A text the network refused waits in air-local.json, not in Realm: the export writes it as "unsent" in its place.
    func testATextThatWasNotSentGoesInAsUnsent() throws {
        let first = ProfileBackupRow(content: .text("One", action: false), timeMs: 1000, ours: true)
        let photo = ProfileBackupRow(content: .file(name: "p.jpg", size: 3, id: String(repeating: "A", count: 64), sha256: nil,
                                                    reply: nil), timeMs: 3000, ours: false, author: String(repeating: "B", count: 64))
        var chat = ProfileBackupExport.Chat(header: KQJSONObject([("chat", .string("person"))]), kind: .person, rows: [first, photo])
        chat.files = [1: ProfileBackupExport.FileRef(path: "/p.jpg", size: 3)]
        ProfileBackupExport.appendNotSent([AirFailedSend(id: "x", text: "Not sent yet", date: Date(timeIntervalSince1970: 2))],
                                          to: &chat)
        XCTAssertEqual(chat.rows.map { $0.timeMs }, [1000, 2000, 3000])
        XCTAssertEqual(chat.rows[1].state, "unsent")
        XCTAssertEqual(ProfileBackup.line(of: chat.rows[1], chat: .person)["state"]?.string, "unsent")
        XCTAssertEqual(chat.files.keys.sorted(), [2])
    }

    func testARowAndItsLineAgree() throws {
        var row = ProfileBackupRow(content: .text("Hello", action: false), timeMs: 1765500000000, ours: true)
        row.state = "sent"
        row.reactions = [ProfileBackupRow.Reaction(emoji: "🙏", actors: ["me", String(repeating: "A", count: 64)])]
        let line = ProfileBackup.line(of: row, chat: .person)
        XCTAssertEqual(line["from"]?.string, "me")
        XCTAssertEqual(line["state"]?.string, "sent")
        let back = try XCTUnwrap(ProfileBackup.row(of: line))
        XCTAssertEqual(back, row)
        // Saved Messages has no state; a call has neither state nor reactions.
        XCTAssertNil(ProfileBackup.line(of: row, chat: .saved)["state"])
        var call = ProfileBackupRow(content: .call(seconds: 5, answered: true), timeMs: 1, ours: true)
        call.state = "delivered"
        call.reactions = row.reactions
        let callLine = ProfileBackup.line(of: call, chat: .person)
        XCTAssertNil(callLine["state"])
        XCTAssertNil(callLine["reactions"])
        // Realm's reactions: "-OWN-" travels as "me", a key in upper case; a hash made a key where it is known.
        XCTAssertEqual(ProfileBackup.reactions(fromStored: "[{\"e\":\"👍\",\"p\":[\"-OWN-\",\"\(String(repeating: "b", count: 64))\"]}]"),
                       [ProfileBackupRow.Reaction(emoji: "👍", actors: ["me", String(repeating: "B", count: 64)])])
        let hash = ProfileBackup.hashedKey(String(repeating: "C", count: 64))
        let stored = ProfileBackup.storedReactions([ProfileBackupRow.Reaction(emoji: "👍", actors: ["me", hash])],
                                                   keyOfHash: { $0 == hash ? String(repeating: "C", count: 64) : nil })
        XCTAssertEqual(stored, "[{\"e\":\"👍\",\"p\":[\"-OWN-\",\"\(String(repeating: "C", count: 64))\"]}]")
        XCTAssertEqual(ProfileBackupExport.fileName(Date(timeIntervalSince1970: 1765500000), timeZone: TimeZone(identifier: "UTC")!),
                       "khandaq-backup-2025-12-12.kbk")
    }
}
