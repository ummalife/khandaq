// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Foundation

// KHANDAQ (PRF-02, 12.12.2026): Export profile's encrypted backup (docs/PROFILE-BACKUP.md sections 5 and 7). What goes
// in is taken on the main thread, where Realm lives (ProfileBackupExport.gather): the Tox save, the person's picture,
// the block list, the look and the per-chat map with their photos when ticked, and every chat with its rows and the
// marks kept beside Realm (air-local.json, the pins and stars of UserDefaults). The file is then written off the main
// thread (write): every file hashed once to count it, then the sections in their order, each file hashed again as it
// is sealed; a file that changed between the two is a backup that failed. Nothing of the second space ever goes in:
// Export is not offered there.

enum ProfileBackupExport {
    /// Where the bytes of a file of a chat are, and their size when the snapshot was taken.
    struct FileRef: Equatable {
        let path: String
        let size: Int64
    }

    struct Chat {
        var header: KQJSONObject
        var kind: ProfileBackup.ChatKind
        var rows: [ProfileBackupRow]
        /// The files of rows by the row's index: those on this device.
        var files: [Int: FileRef] = [:]
    }

    struct Snapshot {
        var name = ""
        var app = ""
        var madeMs: Int64 = 0
        var save = Data()
        var avatar: Data?
        var blocked: [String] = []
        /// KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the default timer of new chats, seconds; 0 is off.
        var autoDeleteDefault: Int64 = 0
        /// KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): Got it on the card of Khandaq Community.
        var communityHintSeen = false
        /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9 rule 1): who sees that the person is online, once the
        /// profile changed it (its mark `changed`); nil otherwise, and then the backup leaves it out.
        var onlineSeenBy: OnlineSeenBy?
        /// The appearance section (KQExchange.fileBytes) as it goes: with the look's photo when it was ticked.
        var appearance: Data?
        var chatLooks = KQJSONObject()
        /// The photos of the per-chat map by the chat's key, when they were ticked.
        var chatPhotos: [String: String] = [:]
        var chats: [Chat] = []

        /// The bytes of the files on this device, each path once.
        var filesBytes: Int64 {
            var seen = Set<String>()
            var total: Int64 = 0
            for chat in chats {
                for file in chat.files.values where seen.insert(file.path).inserted {
                    total += file.size
                }
            }
            return total
        }
    }

    struct Choice {
        var includeFiles = true
        var includePhotos = false
    }

    /// `khandaq-backup-YYYY-MM-DD.kbk`: the date of the export, nothing of the person in the name.
    static func fileName(_ date: Date, timeZone: TimeZone = .current) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        let day = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "khandaq-backup-%04d-%02d-%02d.%@", day.year ?? 0, day.month ?? 0, day.day ?? 0,
                      ProfileBackup.fileExtension)
    }

    // MARK: - Writing

    /// The section "profile" of `snapshot` (docs/PROFILE-BACKUP.md 4.3), its keys in the order they are written.
    static func profileSection(_ snapshot: Snapshot) -> KQJSONObject {
        var section = KQJSONObject([("blocked", .array(snapshot.blocked.map { .string($0) }))])
        if snapshot.autoDeleteDefault > 0 {
            section["autoDeleteDefault"] = ProfileBackup.integer(snapshot.autoDeleteDefault)
        }
        if snapshot.communityHintSeen {
            section["communityHintSeen"] = .bool(true)
        }
        if let setting = snapshot.onlineSeenBy {
            section[OnlineSeenBy.backupKey] = .string(setting.rawValue)
        }
        return section
    }

    /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9 rule 1): who sees that the person is online as a backup of
    /// `user` keeps it: only once the profile changed it (its mark `changed`), nil otherwise.
    static func onlineSeenBy(of user: OCTSubmanagerUser) -> OnlineSeenBy? {
        return user.onlineSeenByChanged ? OnlineSeenBy.of(user.onlineSeenBy) : nil
    }

    /// Writes the backup of `snapshot` into `sink` under `password`. `progress` gets the share done (0 to 1) and says
    /// whether to go on; false stops the writing with `cancelled`. The salt and the prefix are drawn here unless given
    /// (the tests give them, and a cost of their own).
    static func write(_ snapshot: Snapshot, choice: Choice, to sink: ProfileBackup.Sink, password: String,
                      salt: Data? = nil, prefix: Data? = nil, passes: UInt32 = ProfileBackup.writePasses,
                      memoryKib: UInt32 = ProfileBackup.writeMemoryKib,
                      progress: (Double) -> Bool = { _ in true }) throws -> Int64 {
        let primitives = SodiumLockPrimitives()
        // The files, each path once, hashed to be counted: meta comes first and says how many.
        var digests: [String: String] = [:]
        var order: [String] = []
        let fileTotal = choice.includeFiles ? snapshot.filesBytes : 0
        let total = Double(max(1, 2 * fileTotal + 1))
        var done: Int64 = 0
        if choice.includeFiles {
            for chat in snapshot.chats {
                for index in chat.files.keys.sorted() {
                    guard let file = chat.files[index], digests[file.path] == nil else {
                        continue
                    }
                    guard let digest = try hashFile(file, onRead: { count in
                        done += Int64(count)
                        return progress(Double(done) / total)
                    }) else {
                        continue
                    }
                    digests[file.path] = digest
                    order.append(file.path)
                }
            }
        }
        // One section per hash: the same file in two chats goes in once.
        var sections: [(digest: String, file: FileRef)] = []
        var written = Set<String>()
        var sizes: [String: Int64] = [:]
        for chat in snapshot.chats {
            for (_, file) in chat.files {
                sizes[file.path] = file.size
            }
        }
        for path in order {
            guard let digest = digests[path], written.insert(digest).inserted, let size = sizes[path] else {
                continue
            }
            sections.append((digest, FileRef(path: path, size: size)))
        }
        var bodies: [Data] = []
        var counts = ProfileBackup.Counts()
        for chat in snapshot.chats {
            var body = ProfileBackup.jsonBytes(.object(chat.header))
            body.append(0x0A)
            for (index, var row) in chat.rows.enumerated() {
                if case .file(let name, let size, let id, _, let reply) = row.content {
                    let digest = chat.files[index].flatMap { digests[$0.path] }
                    row.content = .file(name: name, size: size, id: id, sha256: digest, reply: reply)
                }
                body.append(ProfileBackup.jsonBytes(.object(ProfileBackup.line(of: row, chat: chat.kind))))
                body.append(0x0A)
            }
            counts.chats += 1
            counts.messages += Int64(chat.rows.count)
            bodies.append(body)
        }
        counts.files = Int64(sections.count)
        counts.fileBytes = sections.reduce(0) { $0 + $1.file.size }

        let writer = ProfileBackup.FileWriter(sink, primitives: primitives)
        guard writer.start(password: password, salt: salt ?? primitives.random(ProfileBackup.saltSize),
                           prefix: prefix ?? primitives.random(ProfileBackup.prefixSize), passes: passes,
                           memoryKib: memoryKib) else {
            throw ProfileBackup.Refusal(.notWritten, "start")
        }
        func put(_ kind: ProfileBackup.Kind, _ body: Data, needed: Bool) throws {
            guard writer.write(ProfileBackup.sectionHead(kind.rawValue, length: UInt64(body.count), needed: needed)),
                  writer.write(body) else {
                throw ProfileBackup.Refusal(.notWritten, "section")
            }
        }
        let meta = ProfileBackup.metaBody(madeMs: snapshot.madeMs, client: "ios", app: snapshot.app, name: snapshot.name,
                                          counts: counts)
        try put(.meta, meta, needed: true)
        try put(.identity, snapshot.save, needed: true)
        try put(.profile, ProfileBackup.jsonBytes(.object(profileSection(snapshot))),
                needed: false)
        if let avatar = snapshot.avatar, ProfileBackup.pictureKind(avatar) != nil, avatar.count <= ProfileBackup.avatarMaxBytes {
            try put(.avatar, avatar, needed: false)
        }
        if let appearance = snapshot.appearance {
            try put(.appearance, appearance, needed: false)
        }
        if !snapshot.chatLooks.keys.isEmpty {
            try put(.chatLooks, ProfileBackup.jsonBytes(.object(KQJSONObject([("chats", .object(snapshot.chatLooks))]))),
                    needed: false)
        }
        if choice.includePhotos {
            for key in snapshot.chatPhotos.keys.sorted() {
                guard let path = snapshot.chatPhotos[key], let jpeg = SpaceMedia.data(path),
                      ProfileBackup.pictureKind(jpeg) == "jpeg" else {
                    continue
                }
                var body = Data(key.utf8)
                body.append(jpeg)
                try put(.chatPicture, body, needed: false)
            }
        }
        for body in bodies {
            try put(.chat, body, needed: false)
        }
        for section in sections {
            guard writer.write(ProfileBackup.sectionHead(ProfileBackup.Kind.file.rawValue,
                                                         length: UInt64(32 + section.file.size))),
                  let digestBytes = hexBytes(section.digest), writer.write(digestBytes) else {
                throw ProfileBackup.Refusal(.notWritten, "file")
            }
            var hash = SHA256()
            var left = section.file.size
            guard let handle = FileHandle(forReadingAtPath: section.file.path) else {
                throw ProfileBackup.Refusal(.notWritten, "file gone")
            }
            defer {
                try? handle.close()
            }
            while left > 0 {
                let part = Int(min(left, Int64(ProfileBackup.chunkSize)))
                guard let piece = try handle.read(upToCount: part), piece.count == part else {
                    throw ProfileBackup.Refusal(.notWritten, "file changed")
                }
                hash.update(data: piece)
                guard writer.write(piece) else {
                    throw ProfileBackup.Refusal(.notWritten, "file")
                }
                left -= Int64(part)
                done += Int64(part)
                guard progress(Double(done) / total) else {
                    throw ProfileBackup.Refusal(.cancelled)
                }
            }
            guard ProfileBackup.hexUpper(Data(hash.finalize())) == section.digest else {
                throw ProfileBackup.Refusal(.notWritten, "file changed")
            }
        }
        guard writer.finish() else {
            throw ProfileBackup.Refusal(.notWritten, "finish")
        }
        _ = progress(1)
        return writer.fileBytes
    }

    /// The SHA-256 of a file in upper case; nil when it is not there or not of its size any more (it is left out).
    private static func hashFile(_ file: FileRef, onRead: (Int) -> Bool) throws -> String? {
        guard let handle = FileHandle(forReadingAtPath: file.path) else {
            return nil
        }
        defer {
            try? handle.close()
        }
        var hash = SHA256()
        var read: Int64 = 0
        while true {
            guard let piece = try handle.read(upToCount: ProfileBackup.chunkSize), !piece.isEmpty else {
                break
            }
            hash.update(data: piece)
            read += Int64(piece.count)
            guard onRead(piece.count) else {
                throw ProfileBackup.Refusal(.cancelled)
            }
        }
        guard read == file.size else {
            return nil
        }
        return ProfileBackup.hexUpper(Data(hash.finalize()))
    }

    /// The bytes of hexadecimal digits; nil for a character that is no digit and for an odd count.
    static func hexBytes(_ text: String) -> Data? {
        var out = Data()
        var index = text.startIndex
        while index < text.endIndex {
            guard let next = text.index(index, offsetBy: 2, limitedBy: text.endIndex),
                  let byte = UInt8(text[index..<next], radix: 16) else {
                return nil
            }
            out.append(byte)
            index = next
        }
        return out
    }
}

extension KQJSON {
    /// A value of JSONSerialization or of the stores of the app (a bool apart from a number); nil for what JSON has
    /// no place for.
    static func of(_ value: Any?) -> KQJSON? {
        switch value {
            case nil, is NSNull:
                return .null
            case let text as String:
                return .string(text)
            case let number as NSNumber:
                if CFGetTypeID(number) == CFBooleanGetTypeID() {
                    return .bool(number.boolValue)
                }
                let double = number.doubleValue
                let whole = !CFNumberIsFloatType(number)
                return .number(double, whole: whole)
            case let items as [Any]:
                var out: [KQJSON] = []
                for item in items {
                    guard let made = of(item) else {
                        return nil
                    }
                    out.append(made)
                }
                return .array(out)
            case let object as [String: Any]:
                var out = KQJSONObject()
                for key in object.keys.sorted() {
                    guard let made = of(object[key]) else {
                        return nil
                    }
                    out[key] = made
                }
                return .object(out)
            default:
                return nil
        }
    }
}
