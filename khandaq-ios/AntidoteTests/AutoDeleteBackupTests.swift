// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): auto-delete in the profile backup on iOS. A message line carries its end
/// (`expires`), a person's chat line the kept changes (`autoDelete`), a group's our own period (`autoDeleteOwn`), the
/// profile the default (`autoDeleteDefault`); a value that does not hold is left out; the backup holds no message that
/// has ended; a restore writes no message whose end has passed, counts it, and writes the rest and the timers back.
final class AutoDeleteBackupTests: XCTestCase {
    private let bilal = "5F5A8619F6759771D68BF8DDB53C0A9799CD863A723AABA9C7B877E371EB4036"
    private let group = "882321A41FA5250E0D46C3157372B41EFB6B460C8D311E481CC357F8552F1DC2"
    private let member = "B2F10AF75048AECFB6072DCB2C6A2F44A60F7B883EC06417DD317834040C17A3"
    private let community = "CFF1995F235303B88C4EF1CE903DCEDC77CEAC82DD1323DAB2CACD2EF840646F"
    private let meSave = "000000001f1bed15440000000100ce01cbb7eb53971ac104b6faef5fccbed129b9bb2738895351be15f585849ee5a0ebe"
        + "78d8e0a99e50e73fbb92b8e9ba6028f41014f59731171273f6beda70fd5e707455101f0050000000400ce01416d696e6100000000ff00ce01"
    private let nowMs: Int64 = 1_765_600_000_000
    private var folder: URL!

    override func setUp() {
        super.setUp()
        folder = URL(fileURLWithPath: NSTemporaryDirectory(), isDirectory: true)
            .appendingPathComponent("kq-ad-backup-" + UUID().uuidString, isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    private func bytes(_ object: KQJSONObject) -> Data {
        return ProfileBackup.jsonBytes(.object(object))
    }

    private func hex(_ text: String) -> Data {
        var out = Data()
        var index = text.startIndex
        while index < text.endIndex, let next = text.index(index, offsetBy: 2, limitedBy: text.endIndex) {
            out.append(UInt8(text[index..<next], radix: 16) ?? 0)
            index = next
        }
        return out
    }

    private func change(_ version: Int64, _ period: Int64, _ at: Int64, _ by: String, _ byDefault: Bool) -> KQJSON {
        return .object(KQJSONObject([("period", ProfileBackup.integer(period)), ("version", ProfileBackup.integer(version)),
                                     ("at", ProfileBackup.integer(at)), ("by", .string(by)), ("default", .bool(byDefault))]))
    }

    /// The changes of Bilal's chat: his default first, then our week.
    private func changes() -> [OCTAutoDeleteChange] {
        return [OCTAutoDeleteChange(version: 1, period: 86400, atMs: 1_765_500_000_000, changer: .them, byDefault: true),
                OCTAutoDeleteChange(version: 2, period: 604800, atMs: 1_765_500_060_000, changer: .me, byDefault: false)]
    }

    private func timer() -> OCTAutoDeleteTimer {
        return OCTAutoDeleteTimer(period: 604800, version: 2, changer: .me, atMs: 1_765_500_060_000, byDefault: false)
    }

    /// What Bilal's chat holds, our change confirmed.
    private func held() -> OCTAutoDeleteHeld {
        return OCTAutoDeleteHeld(timer: timer(), changes: changes(), confirmed: NSNumber(value: true))
    }

    func testAMessageLineCarriesItsEnd() throws {
        var row = ProfileBackupRow(content: .text("Read and gone", action: false), timeMs: 1_765_500_000_000, ours: true)
        row.state = "delivered"
        row.expiresMs = 1_765_586_400_000
        let line = ProfileBackup.line(of: row, chat: .person)
        XCTAssertEqual(line["expires"], ProfileBackup.integer(1_765_586_400_000))
        XCTAssertEqual(ProfileBackup.row(of: line), row)
        XCTAssertEqual(ProfileBackup.line(of: row, chat: .group)["expires"], ProfileBackup.integer(1_765_586_400_000))
        XCTAssertNil(ProfileBackup.line(of: row, chat: .saved)["expires"], "no timer in Saved Messages")
        row.expiresMs = nil
        XCTAssertNil(ProfileBackup.line(of: row, chat: .person)["expires"])

        let base = KQJSONObject([("t", ProfileBackup.integer(1)), ("from", .string("me")), ("text", .string("Hi"))])
        func read(_ expires: KQJSON, chat: ProfileBackup.ChatKind = .person) throws -> KQJSON? {
            var one = base
            one["expires"] = expires
            return try XCTUnwrap(try ProfileBackup.readMessage(bytes(one), chat: chat))["expires"]
        }
        XCTAssertEqual(try read(ProfileBackup.integer(1_765_586_400_000)), ProfileBackup.integer(1_765_586_400_000))
        XCTAssertEqual(try read(ProfileBackup.integer(1_765_586_400_000), chat: .group),
                       ProfileBackup.integer(1_765_586_400_000))
        // A value that does not hold is left out, the message kept.
        XCTAssertNil(try read(ProfileBackup.integer(0)))
        XCTAssertNil(try read(ProfileBackup.integer(-5)))
        XCTAssertNil(try read(.number(1.5, whole: false)))
        XCTAssertNil(try read(.string("1765586400000")))
        XCTAssertNil(try read(ProfileBackup.integer(ProfileBackup.safeInteger + 1)))
        XCTAssertNil(try read(ProfileBackup.integer(1_765_586_400_000), chat: .saved))
    }

    func testAChatLineCarriesItsTimers() throws {
        let line = try XCTUnwrap(ProfileBackup.autoDeleteLine(of: held(), friendKey: bilal.lowercased()))
        XCTAssertEqual(line, .array([change(1, 86400, 1_765_500_000_000, bilal, true),
                                     change(2, 604800, 1_765_500_060_000, "me", false)]))
        let back = try XCTUnwrap(ProfileBackup.autoDeleteHeld(from: line, friendKey: bilal))
        XCTAssertEqual(back.timer.period, 604800)
        XCTAssertEqual(back.timer.version, 2)
        XCTAssertEqual(back.timer.changer, .me)
        XCTAssertEqual(back.timer.atMs, 1_765_500_060_000)
        XCTAssertNil(back.confirmed, "nothing was said of it on this device")
        XCTAssertEqual(back.jsonString(), OCTAutoDeleteHeld(timer: timer(), changes: changes(), confirmed: nil).jsonString())
        let unset = OCTAutoDeleteHeld(timer: OCTAutoDeleteTimer.unset, changes: [], confirmed: nil)
        XCTAssertNil(ProfileBackup.autoDeleteLine(of: unset, friendKey: bilal))

        func header(_ kind: String, _ key: String, _ extra: [(String, KQJSON)]) throws -> KQJSONObject {
            var object = KQJSONObject([("chat", .string(kind)), ("key", .string(key))])
            for (name, value) in extra {
                object[name] = value
            }
            return try ProfileBackup.readChatHeader(bytes(object)).header
        }
        XCTAssertEqual(try header("person", bilal, [("autoDelete", line)])["autoDelete"], line)
        let off = KQJSON.array([change(3, 0, 1_765_500_120_000, bilal, false)])
        XCTAssertEqual(try header("person", bilal, [("autoDelete", off)])["autoDelete"], off, "off is a change too")
        // Values that do not hold are left out, the chat kept.
        let wrong: [KQJSON] = [
            .array([change(1, 86400, 1, member, false)]),
            .array([change(1, 86400, 1, bilal.lowercased(), false)]),
            .array([change(1, 30, 1, "me", false)]),
            .array([change(1, 400 * 86400, 1, "me", false)]),
            .array([change(0, 86400, 1, "me", false)]),
            .array([change(1, 86400, 0, "me", false)]),
            .array([.object(KQJSONObject([("period", ProfileBackup.integer(86400)), ("version", ProfileBackup.integer(1)),
                                          ("at", ProfileBackup.integer(1)), ("by", .string("me"))]))]),
            .array(Array(repeating: change(1, 86400, 1, "me", false), count: 17)),
            .array([]),
            .object(KQJSONObject()),
        ]
        for value in wrong {
            let made = try header("person", bilal, [("autoDelete", value)])
            XCTAssertNil(made["autoDelete"], "\(value)")
            XCTAssertEqual(made["key"]?.string, bilal)
        }
        XCTAssertNotNil(try header("person", bilal, [("autoDelete", .array(Array(repeating: change(1, 86400, 1, "me", false),
                                                                                  count: 16)))])["autoDelete"])
        XCTAssertNil(try header("group", group, [("autoDelete", line)])["autoDelete"])

        XCTAssertEqual(try header("group", group, [("autoDeleteOwn", ProfileBackup.integer(3600))])["autoDeleteOwn"],
                       ProfileBackup.integer(3600))
        XCTAssertEqual(try header("group", group, [("autoDeleteOwn", ProfileBackup.integer(0))])["autoDeleteOwn"],
                       ProfileBackup.integer(0), "off reads")
        for value in [ProfileBackup.integer(30), ProfileBackup.integer(-1), ProfileBackup.integer(366 * 86400),
                      ProfileBackup.integer(3601), KQJSON.string("3600")] {
            XCTAssertNil(try header("group", group, [("autoDeleteOwn", value)])["autoDeleteOwn"], "\(value)")
        }
        XCTAssertNil(try header("person", bilal, [("autoDeleteOwn", ProfileBackup.integer(3600))])["autoDeleteOwn"])

        let profile = { (value: KQJSON) in
            try ProfileBackup.readProfile(self.bytes(KQJSONObject([("autoDeleteDefault", value)])))["autoDeleteDefault"]
        }
        XCTAssertEqual(try profile(ProfileBackup.integer(604800)), ProfileBackup.integer(604800))
        XCTAssertNil(try profile(ProfileBackup.integer(59)))
        XCTAssertEqual(try profile(ProfileBackup.integer(0)), ProfileBackup.integer(0), "off reads")
        XCTAssertNil(try profile(.bool(true)))
        XCTAssertNil(try ProfileBackup.readProfile(bytes(KQJSONObject()))["autoDeleteDefault"])
    }

    func testTheBackupHoldsNoMessageThatHasEnded() throws {
        let now = Date(timeIntervalSince1970: Double(nowMs) / 1000)
        let row = ProfileBackupRow(content: .text("x", action: false), timeMs: 1, ours: true)
        func made(_ expires: Int64, _ kind: ProfileBackup.ChatKind) -> ProfileBackupRow? {
            return ProfileBackupExport.withAutoDeleteEnd(row, expiresMs: expires, kind: kind, now: now)
        }
        XCTAssertNil(made(nowMs - 1, .person))
        XCTAssertNil(made(nowMs, .group), "its end is now")
        XCTAssertEqual(made(nowMs + 1000, .person)?.expiresMs, nowMs + 1000)
        XCTAssertEqual(made(nowMs + 1000, .group)?.expiresMs, nowMs + 1000)
        let saved = try XCTUnwrap(made(nowMs + 1000, .saved))
        XCTAssertNil(saved.expiresMs)
        let kept = try XCTUnwrap(made(0, .person))
        XCTAssertNil(kept.expiresMs)
        XCTAssertEqual(kept, row)
    }

    func testARestoreLeavesOutWhatEndedAndWritesTheRestBack() throws {
        let photo = folder.appendingPathComponent("photo.jpg")
        let photoBytes = Data([0xFF, 0xD8, 0xFF] + [UInt8](repeating: 0x42, count: 3000))
        try photoBytes.write(to: photo)
        var snapshot = ProfileBackupExport.Snapshot()
        snapshot.name = "Amina"
        snapshot.app = "1.4.40"
        snapshot.madeMs = nowMs - 3_600_000
        snapshot.save = hex(meSave)
        snapshot.autoDeleteDefault = 86400

        func text(_ words: String, _ timeMs: Int64, author: String?, expires: Int64?) -> ProfileBackupRow {
            var row = ProfileBackupRow(content: .text(words, action: false), timeMs: timeMs, ours: author == nil,
                                       author: author)
            row.state = author == nil ? "delivered" : nil
            row.expiresMs = expires
            return row
        }
        var ended = ProfileBackupRow(content: .file(name: "photo.jpg", size: Int64(photoBytes.count),
                                                    id: String(repeating: "AB", count: 32), sha256: nil, reply: nil),
                                     timeMs: nowMs - 7_000_000, ours: false, author: bilal)
        ended.expiresMs = nowMs - 60_000
        let line = try XCTUnwrap(ProfileBackup.autoDeleteLine(of: held(), friendKey: bilal))
        var person = ProfileBackupExport.Chat(
            header: KQJSONObject([("chat", .string("person")), ("key", .string(bilal)), ("autoDelete", line)]),
            kind: .person,
            rows: [text("Before the timer", nowMs - 9_000_000, author: bilal, expires: nil),
                   ended,
                   text("Gone between the backup and now", nowMs - 6_000_000, author: nil, expires: nowMs - 1),
                   text("Still here", nowMs - 5_000_000, author: nil, expires: nowMs + 86_400_000)])
        person.files = [1: ProfileBackupExport.FileRef(path: photo.path, size: Int64(photoBytes.count))]
        let groupChat = ProfileBackupExport.Chat(
            header: KQJSONObject([("chat", .string("group")), ("key", .string(group)), ("name", .string("Study circle")),
                                  ("autoDeleteOwn", ProfileBackup.integer(3600))]),
            kind: .group,
            rows: [text("Theirs, ended", nowMs - 4_000_000, author: member, expires: nowMs - 2_000_000),
                   text("Theirs, an hour", nowMs - 1_000_000, author: member, expires: nowMs + 2_600_000),
                   text("Ours, an hour", nowMs - 900_000, author: nil, expires: nowMs + 2_700_000)])
        let communityChat = ProfileBackupExport.Chat(
            header: KQJSONObject([("chat", .string("group")), ("key", .string(community)), ("name", .string("Khandaq Community")),
                                  ("autoDeleteOwn", ProfileBackup.integer(3600))]),
            kind: .group, rows: [])
        snapshot.chats = [person, groupChat, communityChat]
        let sink = ProfileBackup.DataSink()
        _ = try ProfileBackupExport.write(snapshot, choice: ProfileBackupExport.Choice(), to: sink,
                                          password: "Backup 2026 here", passes: 1, memoryKib: 8)
        let made = folder.appendingPathComponent("made.kbk")
        try sink.data.write(to: made)

        let staging = folder.appendingPathComponent("staging", isDirectory: true)
        try FileManager.default.createDirectory(at: staging, withIntermediateDirectories: true)
        let fixedNow = nowMs
        let stager = ProfileBackupRestore.Stager(staging: staging, target: folder.appendingPathComponent("Profile"),
                                                 secret: "Restored 2026 here", screenLongest: 1000, total: 1,
                                                 sealing: AirSpaceSealing(key: Data(repeating: 7, count: 32)),
                                                 nowMs: { fixedNow }, progress: { _ in true })
        let reader = ProfileBackup.FileReader(ProfileBackup.DataSource(try Data(contentsOf: made)))
        try reader.readHeader()
        try reader.unlock(password: "Backup 2026 here")
        try ProfileBackup.readContent(reader, stager)
        try stager.finish(closing: false)
        let realm = try XCTUnwrap(stager.realm)
        defer {
            realm.invalidate()
        }
        XCTAssertEqual(stager.outcome.autoDeleted, 3, "the file, our text and the member's text had ended")
        XCTAssertFalse(stager.outcome.filesLeftOut)
        XCTAssertEqual((try? FileManager.default.contentsOfDirectory(atPath: staging.appendingPathComponent("files").path))?
            .count ?? 0, 0, "the bytes of an ended file are not written")

        var messages: RLMResults<AnyObject> = OCTMessageAbstract.allObjects(in: realm)
        messages = messages.sortedResults(using: OCTMessageAbstract.chatOrderSortDescriptors(ascending: true))
        let rows = (0..<messages.count).map { unsafeBitCast(messages.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
        XCTAssertEqual(rows.map { $0.messageText?.text ?? $0.messageFile?.fileName ?? "" },
                       ["Before the timer", "Still here", "Theirs, an hour", "Ours, an hour"])
        XCTAssertEqual(rows.map { $0.autoDeleteExpires }, [0, nowMs + 86_400_000, nowMs + 2_600_000, nowMs + 2_700_000])
        XCTAssertEqual(rows.map { $0.autoDeleteSource }, [0, 2, 2, 2], "an end restored is final, never judged again")

        let values = try GroupTestBed.appClass("OCTNgcKeyValue", as: RLMObject.Type.self)
        func value(_ key: String) -> String? {
            let found = values.objects(in: realm, with: NSPredicate(format: "uniqueIdentifier == %@", key))
            return found.count == 1 ? (found.object(at: 0) as AnyObject).value(forKey: "value") as? String : nil
        }
        let restored = try XCTUnwrap(OCTAutoDeleteHeld.held(json: value(kOCTAutoDeletePersonKeyPrefix + bilal)))
        XCTAssertEqual(restored.timer.period, 604800)
        XCTAssertEqual(restored.timer.version, 2)
        XCTAssertEqual(restored.changes.count, 2)
        XCTAssertNil(restored.confirmed)
        XCTAssertEqual(value(kOCTAutoDeleteGroupKeyPrefix + group), "3600")
        XCTAssertNil(value(kOCTAutoDeleteGroupKeyPrefix + community), "no timer in Khandaq Community")
        XCTAssertEqual(value(kOCTAutoDeleteDefaultKey), "86400")
    }

    // MARK: - The vectors of tools/profile-backup (autoDelete)

    private func autoDeleteVectors() throws -> [String: Any] {
        let all = try AppearanceCascadeTests.json("tools/profile-backup/profile_backup_vectors.json")
        return try XCTUnwrap(all["autoDelete"] as? [String: Any])
    }

    func testTheLinesReadAsTheVectorsSay() throws {
        let lines = try XCTUnwrap(try autoDeleteVectors()["lines"] as? [[String: Any]])
        XCTAssertEqual(lines.count, 34)
        for one in lines {
            let name = one["case"] as? String ?? ""
            let line = Data((one["line"] as? String ?? "").utf8)
            let read: KQJSON?
            switch one["section"] as? String {
                case "profile"?:
                    read = .object(try ProfileBackup.readProfile(line))
                case "chat"?:
                    read = .object(try ProfileBackup.readChatHeader(line).header)
                default:
                    let kind: ProfileBackup.ChatKind
                    switch one["chat"] as? String {
                        case "saved"?:
                            kind = .saved
                        case "group"?:
                            kind = .group
                        default:
                            kind = .person
                    }
                    read = try ProfileBackup.readMessage(line, chat: kind).map { .object($0) }
            }
            let got = read?.foundation ?? NSNull()
            XCTAssertTrue((got as AnyObject).isEqual(one["reads"]), "\(name)\n got \(got)\n want \(one["reads"] ?? "")")
        }
    }

    func testTheBackupOfTheVectorsRestoresAsTheySay() throws {
        let vector = try autoDeleteVectors()
        let backup = try XCTUnwrap(vector["backup"] as? [String: Any])
        let file = folder.appendingPathComponent("vector.kbk")
        try hex(backup["file"] as? String ?? "").write(to: file)
        let now = Int64(try XCTUnwrap(backup["now"] as? NSNumber).int64Value)
        let staging = folder.appendingPathComponent("staging-vector", isDirectory: true)
        try FileManager.default.createDirectory(at: staging, withIntermediateDirectories: true)
        let stager = ProfileBackupRestore.Stager(staging: staging, target: folder.appendingPathComponent("Profile"),
                                                 secret: "Restored 2026 here", screenLongest: 1000, total: 1,
                                                 sealing: AirSpaceSealing(key: Data(repeating: 7, count: 32)),
                                                 nowMs: { now }, progress: { _ in true })
        let reader = ProfileBackup.FileReader(ProfileBackup.DataSource(try Data(contentsOf: file)))
        try reader.readHeader()
        try reader.unlock(password: backup["password"] as? String ?? "")
        try ProfileBackup.readContent(reader, stager)
        try stager.finish(closing: false)
        let realm = try XCTUnwrap(stager.realm)
        defer {
            realm.invalidate()
        }
        XCTAssertEqual(stager.outcome.autoDeleted, (backup["autoDeleted"] as? NSNumber)?.intValue)

        // The messages written, chat by chat in the order of the backup (a person, a group, Saved Messages).
        let chats: RLMResults<AnyObject> = OCTChat.allObjects(in: realm)
        let byKind = (0..<chats.count).map { unsafeBitCast(chats.object(at: $0) as AnyObject, to: OCTChat.self) }
        let person = try XCTUnwrap(byKind.first { !$0.isGroup && !$0.isSavedMessages })
        let group = try XCTUnwrap(byKind.first { $0.isGroup })
        let saved = try XCTUnwrap(byKind.first { $0.isSavedMessages })
        let reads = try XCTUnwrap(backup["reads"] as? [String: Any])
        let lines = try XCTUnwrap(reads["chats"] as? [[String: Any]])
        var written: [[Int64]] = []
        for (index, chat) in [person, group, saved].enumerated() {
            var rows: RLMResults<AnyObject> = OCTMessageAbstract.objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@",
                                                                                                    chat.uniqueIdentifier))
            rows = rows.sortedResults(using: OCTMessageAbstract.chatOrderSortDescriptors(ascending: true))
            let made = (0..<rows.count).map { unsafeBitCast(rows.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
            written.append(made.map { Int64(($0.dateInterval * 1000).rounded()) })
            // Each written row keeps the end of its line, final.
            let ends = Dictionary(uniqueKeysWithValues: (lines[index]["messages"] as? [[String: Any]] ?? []).map {
                (Int64(($0["t"] as? NSNumber)?.int64Value ?? 0), Int64(($0["expires"] as? NSNumber)?.int64Value ?? 0))
            })
            for row in made {
                let t = Int64((row.dateInterval * 1000).rounded())
                XCTAssertEqual(row.autoDeleteExpires, ends[t] ?? -1, "the end of \(t)")
                XCTAssertEqual(row.autoDeleteSource, row.autoDeleteExpires > 0 ? 2 : 0, "the source of \(t)")
            }
        }
        let want = try XCTUnwrap(backup["written"] as? [[NSNumber]]).map { $0.map { $0.int64Value } }
        XCTAssertEqual(written, want)

        // The timers: the person's kept changes, our own in the group, the default.
        let values = try GroupTestBed.appClass("OCTNgcKeyValue", as: RLMObject.Type.self)
        func value(_ key: String) -> String? {
            let found = values.objects(in: realm, with: NSPredicate(format: "uniqueIdentifier == %@", key))
            return found.count == 1 ? (found.object(at: 0) as AnyObject).value(forKey: "value") as? String : nil
        }
        let personKey = try XCTUnwrap(lines[0]["header"] as? [String: Any])["key"] as? String ?? ""
        let held = try XCTUnwrap(OCTAutoDeleteHeld.held(json: value(kOCTAutoDeletePersonKeyPrefix + personKey)))
        XCTAssertEqual(held.changes.count, 2)
        XCTAssertEqual(held.timer.period, 3600)
        XCTAssertEqual(held.timer.version, 2)
        XCTAssertEqual(held.timer.changer, .them)
        let groupKey = try XCTUnwrap(lines[1]["header"] as? [String: Any])["key"] as? String ?? ""
        XCTAssertEqual(value(kOCTAutoDeleteGroupKeyPrefix + groupKey), "604800")
        XCTAssertEqual(value(kOCTAutoDeleteDefaultKey), "86400")
    }
}
