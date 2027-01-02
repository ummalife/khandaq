// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Foundation

// KHANDAQ (PRF-02, 12.12.2026): the content of a backup of version 2 read section by section, with every rule of
// docs/PROFILE-BACKUP.md 2.5 and 4 (profile_backup.read_content of the reference): meta and the identity first, the
// kinds in their order, one section of each single kind, a chat line by line as it streams, a file hashed as it
// streams, the counts of meta checked at the end. A section of a kind this version does not know is skipped, unless
// it says it is needed: then the file is newer, once the rest of it has been opened (a file damaged further on is
// damaged, as the reference splits every section before it reads one).

/// What a restore does with the content as it is read. Each call may throw a refusal to stop the reading (Cancel, no
/// space); the defaults take everything and keep nothing.
protocol ProfileBackupVisitor: AnyObject {
    func meta(_ meta: KQJSONObject) throws
    func identity(_ save: Data) throws
    func profile(_ profile: KQJSONObject) throws
    func avatar(_ picture: Data, kind: String) throws
    func appearance(_ file: Data) throws
    func chatLooks(_ chats: KQJSONObject) throws
    func chatPicture(key: String, jpeg: Data) throws
    func chatHeader(_ header: KQJSONObject) throws
    func message(_ message: KQJSONObject) throws
    func chatEnd(skipped: Int) throws
    func fileStart(sha256: String, size: Int64) throws
    func fileData(_ data: Data) throws
    func fileEnd() throws
    func unknownSection(_ kind: UInt8)
    func progress(fileBytesRead: Int64) throws
}

extension ProfileBackupVisitor {
    func meta(_ meta: KQJSONObject) throws {}
    func identity(_ save: Data) throws {}
    func profile(_ profile: KQJSONObject) throws {}
    func avatar(_ picture: Data, kind: String) throws {}
    func appearance(_ file: Data) throws {}
    func chatLooks(_ chats: KQJSONObject) throws {}
    func chatPicture(key: String, jpeg: Data) throws {}
    func chatHeader(_ header: KQJSONObject) throws {}
    func message(_ message: KQJSONObject) throws {}
    func chatEnd(skipped: Int) throws {}
    func fileStart(sha256: String, size: Int64) throws {}
    func fileData(_ data: Data) throws {}
    func fileEnd() throws {}
    func unknownSection(_ kind: UInt8) {}
    func progress(fileBytesRead: Int64) throws {}
}

extension ProfileBackup {
    /// A JSON object read as untrusted input (2.5, profile_backup.parse_object): the nesting counted over the bytes
    /// first, strict UTF-8 without a byte order mark, the strict reader (no NaN or Infinity, the last of two equal
    /// keys, a whole number apart from a fraction), an object at the top. Then typed questions, each one of the
    /// reference.
    struct JSONCheck {
        let root: KQJSONObject
        private let lone: Set<String>

        init?(_ data: Data) {
            let bytes = [UInt8](data)
            guard KQStrictJSON.depth(bytes) <= ProfileBackup.jsonDepthMax, KQStrictJSON.isStrictUTF8(bytes),
                  !bytes.starts(with: [0xEF, 0xBB, 0xBF]) else {
                return nil
            }
            var lone = Set<String>()
            guard let value = try? KQStrictJSON.parse(bytes, loneSurrogates: &lone), let object = value.object else {
                return nil
            }
            self.root = object
            self.lone = lone
        }

        /// profile_backup._integer: a whole number of JSON (not a bool, not a fraction), low to high.
        func integer(_ value: KQJSON?, _ low: Int64, _ high: Int64) -> Bool {
            guard case .number(let number, let whole)? = value, whole else {
                return false
            }
            return number >= Double(low) && number <= Double(high)
        }

        /// profile_backup._text: a string of at most maxBytes of UTF-8, not empty unless empty is allowed.
        func text(_ value: KQJSON?, _ maxBytes: Int, empty: Bool = false) -> Bool {
            guard case .string(let text)? = value else {
                return false
            }
            if text.isEmpty, !empty {
                return false
            }
            return !lone.contains(text) && text.utf8.count <= maxBytes
        }

        func key(_ value: KQJSON?) -> Bool {
            guard case .string(let text)? = value else {
                return false
            }
            return ProfileBackup.isKey(text)
        }

        func hashed(_ value: KQJSON?) -> Bool {
            guard case .string(let text)? = value else {
                return false
            }
            return ProfileBackup.isUpperHex(text, 32)
        }

        func boolean(_ value: KQJSON?) -> Bool {
            if case .bool? = value {
                return true
            }
            return false
        }

        /// `v is True`
        func isTrue(_ value: KQJSON?) -> Bool {
            if case .bool(true)? = value {
                return true
            }
            return false
        }

        func string(_ value: KQJSON?, _ expected: String) -> Bool {
            if case .string(let text)? = value {
                return text == expected
            }
            return false
        }

        func array(_ value: KQJSON?) -> [KQJSON]? {
            if case .array(let items)? = value {
                return items
            }
            return nil
        }

        /// An array of unique keys, at most `most` of them (blocked, hidden).
        func uniqueKeys(_ value: KQJSON?, _ most: Int) -> Bool {
            guard let items = array(value), items.count <= most else {
                return false
            }
            var seen = Set<String>()
            for item in items {
                guard key(item), let text = item.string, seen.insert(text).inserted else {
                    return false
                }
            }
            return true
        }

        /// profile_backup._muted: -1 (for ever; json.loads gives -1.0 == -1 too), or until a time.
        func muted(_ value: KQJSON?) -> Bool {
            if case .number(let number, _)? = value, number == -1 {
                return true
            }
            return integer(value, 1, ProfileBackup.safeInteger)
        }
    }

    static func isUpperHex(_ text: String, _ length: Int) -> Bool {
        guard text.utf8.count == length else {
            return false
        }
        return text.utf8.allSatisfy { ($0 >= 0x30 && $0 <= 0x39) || ($0 >= 0x41 && $0 <= 0x46) }
    }

    /// A public key, a group's chat id or a hash of a file: 64 hexadecimal digits in upper case.
    static func isKey(_ text: String) -> Bool {
        return isUpperHex(text, 64)
    }

    // MARK: - The sections of JSON (4.1 to 4.7)

    static func readMeta(_ body: Data) throws -> KQJSONObject {
        guard let json = JSONCheck(body) else {
            throw Refusal(.damaged, "meta json")
        }
        let root = json.root
        guard json.string(root["format"], format) else {
            throw Refusal(.damaged, "meta format")
        }
        let client = root["client"]
        let knownClient = json.string(client, "android") || json.string(client, "ios") || json.string(client, "desktop")
        guard json.integer(root["made"], 0, safeInteger), knownClient, json.text(root["app"], 64),
              json.text(root["name"], nameMaxBytes, empty: true) else {
            throw Refusal(.damaged, "meta")
        }
        guard let counts = root["counts"]?.object else {
            throw Refusal(.damaged, "meta counts")
        }
        var countsOut = KQJSONObject()
        for name in ["chats", "messages", "files", "fileBytes"] {
            guard json.integer(counts[name], 0, safeInteger) else {
                throw Refusal(.damaged, "meta counts")
            }
            countsOut[name] = counts[name]
        }
        return KQJSONObject([("made", root["made"] ?? .null), ("client", client ?? .null), ("app", root["app"] ?? .null),
                             ("name", root["name"] ?? .null), ("counts", .object(countsOut))])
    }

    static func readProfile(_ body: Data) throws -> KQJSONObject {
        guard let json = JSONCheck(body) else {
            throw Refusal(.damaged, "profile json")
        }
        var keys: [KQJSON] = []
        if let blocked = json.root["blocked"] {
            guard json.uniqueKeys(blocked, blockedMax), let items = json.array(blocked) else {
                throw Refusal(.damaged, "profile blocked")
            }
            keys = items
        }
        var made = KQJSONObject([("blocked", .array(keys))])
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the default timer, left out when it does not hold.
        if let period = autoDeleteSetting(from: json.root["autoDeleteDefault"]) {
            made["autoDeleteDefault"] = integer(period)
        }
        // KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): Got it on the card of Khandaq Community, kept only as the JSON
        // value true; any other value is left out, never refused.
        if case .bool(true)? = json.root["communityHintSeen"] {
            made["communityHintSeen"] = .bool(true)
        }
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9 rule 1): who sees that the person is online, kept only as one
        // of its three values; any other is left out, never refused (onlineSeenBy.lines of the vectors).
        if case .string(let setting)? = json.root[OnlineSeenBy.backupKey], OnlineSeenBy(rawValue: setting) != nil {
            made[OnlineSeenBy.backupKey] = .string(setting)
        }
        return made
    }

    static func readChatLooks(_ body: Data) throws -> KQJSONObject {
        guard let json = JSONCheck(body) else {
            throw Refusal(.damaged, "chat-looks json")
        }
        guard let chats = json.root["chats"]?.object else {
            throw Refusal(.damaged, "chat-looks")
        }
        // The last of two equal keys is the one kept: as a dict, the map counts each key once.
        guard chats.keys.allSatisfy(isKey), chats.keys.count <= chatLooksMax else {
            throw Refusal(.damaged, "chat-looks")
        }
        return chats
    }

    enum ChatKind {
        case person
        case group
        case saved
    }

    static func readChatHeader(_ line: Data) throws -> (header: KQJSONObject, kind: ChatKind) {
        guard let json = JSONCheck(line) else {
            throw Refusal(.damaged, "chat header json")
        }
        let root = json.root
        let chat = root["chat"]
        let kind: ChatKind
        if json.string(chat, "person") {
            kind = .person
        } else if json.string(chat, "group") {
            kind = .group
        } else if json.string(chat, "saved") {
            kind = .saved
        } else {
            throw Refusal(.damaged, "chat kind")
        }
        var made = KQJSONObject([("chat", chat ?? .null)])
        if kind == .saved {
            guard !root.contains("key") else {
                throw Refusal(.damaged, "saved key")
            }
        } else {
            guard json.key(root["key"]) else {
                throw Refusal(.damaged, "chat key")
            }
            made["key"] = root["key"]
        }
        let person = kind == .person
        let group = kind == .group
        let saved = kind == .saved
        let checks: [(String, (KQJSON) -> Bool)] = [
            ("alias", { person && json.text($0, nameMaxBytes) }),
            ("note", { person && json.text($0, textMaxBytes) }),
            ("verified", { person && json.integer($0, 0, safeInteger) }),
            ("name", { group && json.text($0, nameMaxBytes, empty: true) }),
            ("selfName", { group && json.text($0, nameMaxBytes) }),
            ("left", { group && json.boolean($0) }),
            ("hidden", { group && json.uniqueKeys($0, hiddenMax) }),
            ("newMemberHistory", { group && (json.string($0, "visible") || json.string($0, "hidden")) }),
            ("signKey", { group && json.key($0) }),
            ("muted", { !saved && json.muted($0) }),
            ("sound", { !saved && json.text($0, soundMaxBytes) }),
            ("pinned", { json.boolean($0) }),
            ("favourite", { !saved && json.boolean($0) }),
            ("draft", { json.text($0, textMaxBytes) }),
        ]
        for (name, ok) in checks {
            guard let value = root[name] else {
                continue
            }
            guard ok(value) else {
                throw Refusal(.damaged, "chat " + name)
            }
            made[name] = value
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the timers, left out when they do not hold.
        if person, let key = root["key"]?.string, autoDeleteHeld(from: root["autoDelete"], friendKey: key) != nil {
            made["autoDelete"] = root["autoDelete"]
        }
        if group, let own = autoDeleteSetting(from: root["autoDeleteOwn"]) {
            made["autoDeleteOwn"] = integer(own)
        }
        return (made, kind)
    }

    static func reactionsOk(_ json: JSONCheck, _ value: KQJSON) -> Bool {
        guard let items = json.array(value), items.count <= reactionsMax else {
            return false
        }
        var emoji = Set<String>()
        for item in items {
            guard let object = item.object, json.text(object["e"], emojiMaxBytes), let e = object["e"]?.string,
                  emoji.insert(e).inserted, let actors = json.array(object["by"]), !actors.isEmpty,
                  actors.count <= actorsMax else {
                return false
            }
            var seen = Set<String>()
            for actor in actors {
                guard json.string(actor, "me") || json.key(actor) || json.hashed(actor), let text = actor.string,
                      seen.insert(text).inserted else {
                    return false
                }
            }
        }
        return true
    }

    /// A message line; nil for a line of a kind a newer version writes (none of text, file, call): it is skipped.
    static func readMessage(_ line: Data, chat: ChatKind) throws -> KQJSONObject? {
        guard let json = JSONCheck(line) else {
            throw Refusal(.damaged, "message json")
        }
        let root = json.root
        let textAt = root["text"]
        let fileAt = root["file"]
        let callAt = root["call"]
        let kinds = [textAt, fileAt, callAt].filter { $0 != nil }.count
        if kinds == 0 {
            return nil
        }
        guard kinds == 1 else {
            throw Refusal(.damaged, "message kinds")
        }
        guard json.integer(root["t"], 0, safeInteger) else {
            throw Refusal(.damaged, "message t")
        }
        let sender = root["from"]
        let ours = json.string(sender, "me")
        guard ours || (json.key(sender) && chat != .saved) else {
            throw Refusal(.damaged, "message from")
        }
        var made = KQJSONObject([("t", root["t"] ?? .null), ("from", sender ?? .null)])
        enum Is {
            case text
            case file
            case call
        }
        let kind: Is = textAt != nil ? .text : fileAt != nil ? .file : .call
        switch kind {
            case .text:
                guard json.text(textAt, textMaxBytes) else {
                    throw Refusal(.damaged, "message text")
                }
                made["text"] = textAt
            case .file:
                guard let file = fileAt?.object, json.text(file["name"], nameMaxBytes),
                      json.integer(file["size"], 0, safeInteger), json.key(file["id"]),
                      file["sha256"] == nil || json.key(file["sha256"]) else {
                    throw Refusal(.damaged, "message file")
                }
                var out = KQJSONObject()
                for name in ["name", "size", "id", "sha256"] {
                    if let value = file[name] {
                        out[name] = value
                    }
                }
                made["file"] = .object(out)
            case .call:
                guard chat == .person, let call = callAt?.object, json.integer(call["seconds"], 0, safeInteger),
                      json.boolean(call["answered"]) else {
                    throw Refusal(.damaged, "message call")
                }
                made["call"] = .object(KQJSONObject([("seconds", call["seconds"] ?? .null),
                                                     ("answered", call["answered"] ?? .null)]))
        }
        let group = chat == .group
        let person = chat == .person
        let checks: [(String, (KQJSON) -> Bool)] = [
            ("name", { group && json.text($0, nameMaxBytes, empty: true) }),
            ("state", { value in
                ours && chat != .saved && kind != .call
                    && ["unsent", "sent", "delivered", "read"].contains { json.string(value, $0) }
            }),
            ("v3", { person && kind == .text && json.key($0) }),
            ("gid", { value in
                group && kind == .text && value.string.map { isUpperHex($0, 8) } == true
            }),
            ("private", { group && kind != .call && json.key($0) }),
            ("synced", { group && !ours && json.isTrue($0) }),
            ("unconfirmed", { group && !ours && json.isTrue($0) }),
            ("edited", { kind == .text && json.integer($0, 0, safeInteger) }),
            ("reply", { kind == .file && json.text($0, textMaxBytes) }),
            ("caption", { kind == .text && json.isTrue($0) }),
            ("action", { kind == .text && json.isTrue($0) }),
            ("pinned", { kind != .call && json.isTrue($0) }),
            ("reactions", { kind != .call && reactionsOk(json, $0) }),
        ]
        for (name, ok) in checks {
            guard let value = root[name] else {
                continue
            }
            guard ok(value) else {
                throw Refusal(.damaged, "message " + name)
            }
            made[name] = value
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): its end, never in Saved Messages, left out when it does not hold.
        if chat != .saved, let expires = autoDeleteExpires(from: root["expires"]) {
            made["expires"] = integer(expires)
        }
        // KHANDAQ (GRP-24, 4.7): when a file of a member said it was sent, from 1 up to its t; left out else.
        if group, !ours, kind == .file, case .number(let t, _)? = root["t"], json.integer(root["sentAt"], 1, Int64(t)) {
            made["sentAt"] = root["sentAt"]
        }
        // KHANDAQ (MSG-35, 4.7): when a text of a member was written (its author's 02 69), from 1 up to its t; left out
        // else.
        if group, !ours, kind == .text, case .number(let t, _)? = root["t"], json.integer(root["written"], 1, Int64(t)) {
            made["written"] = root["written"]
        }
        // KHANDAQ (GRP-37 level 2, 4.7): the way of the caption of a group's file of ours ("" or the SHA-256 of the bytes
        // of its fields), and on a group's text of ours with no gid that is not "unsent" the id of the line of the file
        // whose caption it is; left out else, never a refusal. This client leaves out captionTail and the file a member's
        // row names, as it applies neither (docs/LARGE-FILES.md 11.4, The mark).
        if group, ours, kind == .file, let way = root["captionWay"], json.string(way, "") || json.key(way) {
            made["captionWay"] = way
        }
        if group, ours, kind == .text, made["gid"] == nil, !json.string(made["state"], "unsent"),
           json.key(root["captionOf"]) {
            made["captionOf"] = root["captionOf"]
        }
        return made
    }

    // MARK: - The content

    /// The whole content of an unlocked file, every section given to the visitor as it is read and checked.
    static func readContent(_ reader: FileReader, _ visitor: ProfileBackupVisitor) throws {
        var counts = Counts()
        var promised = Counts()
        var last = Kind.identity.rawValue
        var index = 0
        var single = Set<UInt8>()
        var pictures = Set<String>()
        var chats = Set<String>()
        var files = Set<String>()
        while try !reader.atEnd() {
            let head = try sectionHead(reader)
            index += 1
            if (index == 1 && head.kind != Kind.meta.rawValue) || (index == 2 && head.kind != Kind.identity.rawValue) {
                throw Refusal(.damaged, "meta and identity first")
            }
            if index == 1 {
                let meta = try readMeta(try body(reader, head.length))
                if let numbers = meta["counts"]?.object {
                    promised = Counts(chats: number(numbers["chats"]), messages: number(numbers["messages"]),
                                      files: number(numbers["files"]), fileBytes: number(numbers["fileBytes"]))
                }
                try visitor.meta(meta)
                continue
            }
            if index == 2 {
                var save = try body(reader, head.length)
                defer {
                    wipe(&save)
                }
                guard save.starts(with: saveHeader) else {
                    throw Refusal(.damaged, "identity")
                }
                try visitor.identity(save)
                continue
            }
            guard let kind = Kind(rawValue: head.kind) else {
                if head.flags & neededFlag != 0 {
                    try reader.skip(head.length)
                    try drain(reader)
                    throw Refusal(.newer, "section \(head.kind)")
                }
                do {
                    try reader.skip(head.length)
                }
                catch {
                    throw Refusal(.damaged, "section length")
                }
                visitor.unknownSection(head.kind)
                continue
            }
            guard head.kind >= last, kind != .meta, kind != .identity else {
                throw Refusal(.damaged, "section order")
            }
            last = head.kind
            if kind.rawValue >= Kind.profile.rawValue, kind.rawValue <= Kind.chatLooks.rawValue {
                guard single.insert(kind.rawValue).inserted else {
                    throw Refusal(.damaged, "two sections of one kind")
                }
            }
            switch kind {
                case .chat:
                    let (ident, lines) = try readChat(reader, length: head.length, visitor: visitor)
                    guard chats.insert(ident).inserted else {
                        throw Refusal(.damaged, "two sections of a chat")
                    }
                    counts.chats += 1
                    counts.messages += lines
                case .file:
                    let (digest, size) = try readFile(reader, length: head.length, visitor: visitor)
                    guard files.insert(digest).inserted else {
                        throw Refusal(.damaged, "two sections of a file")
                    }
                    counts.files += 1
                    counts.fileBytes += size
                default:
                    let data = try body(reader, head.length)
                    switch kind {
                        case .profile:
                            try visitor.profile(try readProfile(data))
                        case .avatar:
                            guard data.count <= avatarMaxBytes, let picture = pictureKind(data) else {
                                throw Refusal(.damaged, "avatar")
                            }
                            try visitor.avatar(data, kind: picture)
                        case .appearance:
                            try visitor.appearance(data)
                        case .chatLooks:
                            try visitor.chatLooks(try readChatLooks(data))
                        case .chatPicture:
                            let key = String(decoding: data.prefix(64), as: UTF8.self)
                            let jpeg = data.dropFirst(64)
                            guard data.count >= 64, isKey(key), pictureKind(Data(jpeg)) == "jpeg" else {
                                throw Refusal(.damaged, "chat-picture")
                            }
                            guard pictures.insert(key).inserted else {
                                throw Refusal(.damaged, "two pictures of a chat")
                            }
                            try visitor.chatPicture(key: key, jpeg: Data(jpeg))
                        default:
                            break
                    }
            }
            try visitor.progress(fileBytesRead: reader.fileBytesRead)
        }
        guard index >= 2 else {
            throw Refusal(.damaged, "meta and identity first")
        }
        guard counts == promised else {
            throw Refusal(.damaged, "counts")
        }
    }

    private static func number(_ value: KQJSON?) -> Int64 {
        if case .number(let number, _)? = value {
            return Int64(number)
        }
        return -1
    }

    private struct SectionHead {
        let kind: UInt8
        let flags: UInt8
        let length: Int64
    }

    private static func sectionHead(_ reader: FileReader) throws -> SectionHead {
        let head: Data
        do {
            head = try reader.read(sectionHeadSize)
        }
        catch {
            throw Refusal(.damaged, "section head")
        }
        let bytes = [UInt8](head)
        let length = uint64(bytes, at: 2)
        if let most = sectionMax(bytes[0]), length > UInt64(most) {
            throw Refusal(.damaged, "section too large")
        }
        guard length <= UInt64(Int64.max) else {
            throw Refusal(.damaged, "section length")
        }
        return SectionHead(kind: bytes[0], flags: bytes[1], length: Int64(length))
    }

    private static func body(_ reader: FileReader, _ length: Int64) throws -> Data {
        guard length <= Int64(Int32.max) else {
            throw Refusal(.damaged, "section length")
        }
        do {
            return try reader.read(Int(length))
        }
        catch {
            throw Refusal(.damaged, "section length")
        }
    }

    /// The rest of the file after a section that refuses it as newer.
    private static func drain(_ reader: FileReader) throws {
        while try !reader.atEnd() {
            let head = try sectionHead(reader)
            do {
                try reader.skip(head.length)
            }
            catch {
                throw Refusal(.damaged, "section length")
            }
        }
    }

    /// A chat section, line by line as it streams (profile_backup.read_chat): the key of the chat, or "saved", and
    /// the number of its message lines.
    private static func readChat(_ reader: FileReader, length: Int64,
                                 visitor: ProfileBackupVisitor) throws -> (String, Int64) {
        var line = Data()
        var left = length
        var kind = ChatKind.person
        var headerDone = false
        var ident = ""
        var last: Int64 = 0
        var skipped = 0
        var lines: Int64 = 0
        var endedWithNewline = false
        while left > 0 {
            let size = Int(min(left, Int64(chunkSize)))
            let piece: Data
            do {
                piece = try reader.read(size)
            }
            catch {
                throw Refusal(.damaged, "section length")
            }
            left -= Int64(size)
            var from = piece.startIndex
            while from < piece.endIndex {
                let newline = piece[from...].firstIndex(of: 0x0A)
                let end = newline ?? piece.endIndex
                line.append(piece[from..<end])
                guard line.count <= lineMax else {
                    throw Refusal(.damaged, "chat line")
                }
                guard let found = newline else {
                    endedWithNewline = false
                    break
                }
                from = found + 1
                endedWithNewline = true
                guard !line.isEmpty, line.last != 0x0D else {
                    throw Refusal(.damaged, "chat line")
                }
                if !headerDone {
                    let read = try readChatHeader(line)
                    kind = read.kind
                    headerDone = true
                    ident = read.header["key"]?.string ?? "saved"
                    try visitor.chatHeader(read.header)
                } else {
                    lines += 1
                    if let message = try readMessage(line, chat: kind) {
                        let t = number(message["t"])
                        guard t >= last else {
                            throw Refusal(.damaged, "message order")
                        }
                        last = t
                        try visitor.message(message)
                    } else {
                        skipped += 1
                    }
                }
                line.removeAll(keepingCapacity: true)
            }
            try visitor.progress(fileBytesRead: reader.fileBytesRead)
        }
        guard endedWithNewline, line.isEmpty, headerDone else {
            throw Refusal(.damaged, "chat end")
        }
        try visitor.chatEnd(skipped: skipped)
        return (ident, lines)
    }

    /// A file section: its SHA-256, then its bytes, hashed as they stream (profile_backup.read_file_section).
    private static func readFile(_ reader: FileReader, length: Int64,
                                 visitor: ProfileBackupVisitor) throws -> (String, Int64) {
        guard length >= 32 else {
            throw Refusal(.damaged, "file")
        }
        let digest: Data
        do {
            digest = try reader.read(32)
        }
        catch {
            throw Refusal(.damaged, "section length")
        }
        let digestText = hexUpper(digest)
        let size = length - 32
        try visitor.fileStart(sha256: digestText, size: size)
        var hash = SHA256()
        var left = size
        while left > 0 {
            let part = Int(min(left, Int64(chunkSize)))
            let piece: Data
            do {
                piece = try reader.read(part)
            }
            catch {
                throw Refusal(.damaged, "section length")
            }
            left -= Int64(part)
            hash.update(data: piece)
            try visitor.fileData(piece)
            try visitor.progress(fileBytesRead: reader.fileBytesRead)
        }
        guard Data(hash.finalize()) == digest else {
            throw Refusal(.damaged, "file hash")
        }
        try visitor.fileEnd()
        return (digestText, size)
    }
}

extension KQJSON {
    /// The value as JSONSerialization gives one: what the stores of the app keep and the tests compare.
    var foundation: Any {
        switch self {
            case .null:
                return NSNull()
            case .bool(let flag):
                return flag
            case .number(let number, let whole):
                if whole, number.isFinite, abs(number) <= Double(ProfileBackup.safeInteger) {
                    return NSNumber(value: Int64(number))
                }
                return NSNumber(value: number)
            case .string(let text):
                return text
            case .array(let items):
                return items.map { $0.foundation }
            case .object(let object):
                var out: [String: Any] = [:]
                for (key, value) in object.pairs {
                    out[key] = value.foundation
                }
                return out
        }
    }
}
