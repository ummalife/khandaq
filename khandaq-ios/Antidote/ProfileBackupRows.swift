// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

// KHANDAQ (PRF-02, 12.12.2026): a message of the history as a line of a chat section (docs/PROFILE-BACKUP.md 4.7) and
// back. The export reads a row of Realm into a ProfileBackupRow and writes its line; a restore reads a line into a row
// and writes the row into Realm. Times travel in milliseconds (Realm keeps seconds), our own reactions as "me" (Realm
// keeps "-OWN-"), keys in upper case.

struct ProfileBackupRow: Equatable {
    enum Content: Equatable {
        case text(String, action: Bool)
        case file(name: String, size: Int64, id: String, sha256: String?, reply: String?)
        case call(seconds: Int64, answered: Bool)
    }

    struct Reaction: Equatable {
        var emoji: String
        /// "me", a key in upper case, or a key by its hash.
        var actors: [String]
    }

    var content: Content
    var timeMs: Int64
    var ours: Bool
    /// Theirs: the author's key in upper case (a person's key, a member's key in a group); nil for ours.
    var author: String?
    /// A group's: the author's name when it came.
    var name: String?
    /// Ours, not in Saved Messages, not a call: "unsent", "sent", "delivered" or "read".
    var state: String?
    var v3: String?
    var gid: String?
    var privatePeer: String?
    var synced = false
    var unconfirmed = false
    var editedMs: Int64?
    var caption = false
    var pinned = false
    var reactions: [Reaction] = []
    /// KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): its end, Unix ms; nil for none (never in Saved Messages).
    var expiresMs: Int64?
    /// KHANDAQ (GRP-24, docs/PROFILE-BACKUP.md 4.7): a file of a member of a group, when it said it was sent, Unix ms,
    /// from 1 up to timeMs; nil for none.
    var sentAtMs: Int64?
    /// KHANDAQ (MSG-35, docs/PROFILE-BACKUP.md 4.7): a text of a member of a group, when its author's 02 69 said it was
    /// written, Unix ms, from 1 up to timeMs; nil for none.
    var writtenMs: Int64?
    /// KHANDAQ (GRP-37 level 2, docs/PROFILE-BACKUP.md 4.7): a group's file of ours, the way of its caption: "" or the
    /// SHA-256 of the bytes of its fields, in upper case; nil for none.
    var captionWay: String?
    /// KHANDAQ (GRP-37 level 2): a group's text of ours, a row of such a caption: the id of the line of its file; nil for
    /// none.
    var captionOf: String?

    init(content: Content, timeMs: Int64, ours: Bool, author: String? = nil) {
        self.content = content
        self.timeMs = timeMs
        self.ours = ours
        self.author = author
    }
}

extension ProfileBackup {
    /// Seconds of Realm as the milliseconds of a line.
    static func milliseconds(_ seconds: TimeInterval) -> Int64 {
        guard seconds.isFinite, seconds > 0 else {
            return 0
        }
        return min(safeInteger, Int64((seconds * 1000).rounded()))
    }

    /// The line of a row (4.7): only the keys of its kind and chat, the others left out.
    static func line(of row: ProfileBackupRow, chat: ChatKind) -> KQJSONObject {
        var line = KQJSONObject([("t", integer(row.timeMs)), ("from", .string(row.ours || chat == .saved ? "me" : row.author ?? ""))])
        let group = chat == .group
        let person = chat == .person
        if group, let name = row.name {
            line["name"] = .string(name)
        }
        var isCall = false
        var isText = false
        switch row.content {
            case .text(let words, let action):
                isText = true
                line["text"] = .string(words)
                if action {
                    line["action"] = .bool(true)
                }
            case .file(let name, let size, let id, let sha256, let reply):
                var file = KQJSONObject([("name", .string(name)), ("size", integer(size)), ("id", .string(id))])
                if let sha256 = sha256 {
                    file["sha256"] = .string(sha256)
                }
                line["file"] = .object(file)
                if let reply = reply, !reply.isEmpty {
                    line["reply"] = .string(reply)
                }
            case .call(let seconds, let answered):
                isCall = true
                line["call"] = .object(KQJSONObject([("seconds", integer(seconds)), ("answered", .bool(answered))]))
        }
        if row.ours, chat != .saved, !isCall, let state = row.state {
            line["state"] = .string(state)
        }
        if person, isText, let v3 = row.v3 {
            line["v3"] = .string(v3)
        }
        if group, isText, let gid = row.gid {
            line["gid"] = .string(gid)
        }
        if group, !isCall, let peer = row.privatePeer {
            line["private"] = .string(peer)
        }
        if group, !row.ours, row.synced {
            line["synced"] = .bool(true)
        }
        if group, !row.ours, row.unconfirmed {
            line["unconfirmed"] = .bool(true)
        }
        if isText, let edited = row.editedMs {
            line["edited"] = integer(edited)
        }
        if isText, row.caption {
            line["caption"] = .bool(true)
        }
        if !isCall, row.pinned {
            line["pinned"] = .bool(true)
        }
        if !isCall, !row.reactions.isEmpty {
            line["reactions"] = .array(row.reactions.map { reaction in
                .object(KQJSONObject([("e", .string(reaction.emoji)), ("by", .array(reaction.actors.map { .string($0) }))]))
            })
        }
        if chat != .saved, let expires = row.expiresMs {
            line["expires"] = integer(expires)
        }
        if group, !row.ours, case .file = row.content, let sentAt = row.sentAtMs, sentAt >= 1, sentAt <= row.timeMs {
            line["sentAt"] = integer(sentAt)
        }
        if group, !row.ours, case .text = row.content, let written = row.writtenMs, written >= 1, written < row.timeMs {
            line["written"] = integer(written)
        }
        // KHANDAQ (GRP-37 level 2, docs/PROFILE-BACKUP.md 4.7): the way of the caption of a group's file of ours, and on a
        // group's text of ours that never went as a text the id of the line of the file whose caption it is, on the terms
        // readMessage keeps them.
        if group, row.ours, case .file = row.content, let way = row.captionWay, way.isEmpty || isKey(way) {
            line["captionWay"] = .string(way)
        }
        if group, row.ours, isText, row.gid == nil, row.state != "unsent", let file = row.captionOf, isKey(file) {
            line["captionOf"] = .string(file)
        }
        return line
    }

    /// The row of a line readMessage checked.
    static func row(of line: KQJSONObject) -> ProfileBackupRow? {
        let timeMs = Int64(numberOf(line["t"]) ?? 0)
        let sender = line["from"]?.string ?? ""
        let ours = sender == "me"
        let content: ProfileBackupRow.Content
        if let words = line["text"]?.string {
            content = .text(words, action: line["action"] == .bool(true))
        } else if let file = line["file"]?.object, let name = file["name"]?.string, let id = file["id"]?.string {
            content = .file(name: name, size: Int64(numberOf(file["size"]) ?? 0), id: id, sha256: file["sha256"]?.string,
                            reply: line["reply"]?.string)
        } else if let call = line["call"]?.object {
            content = .call(seconds: Int64(numberOf(call["seconds"]) ?? 0), answered: call["answered"] == .bool(true))
        } else {
            return nil
        }
        var row = ProfileBackupRow(content: content, timeMs: timeMs, ours: ours, author: ours ? nil : sender)
        row.name = line["name"]?.string
        row.state = line["state"]?.string
        row.v3 = line["v3"]?.string
        row.gid = line["gid"]?.string
        row.privatePeer = line["private"]?.string
        row.synced = line["synced"] == .bool(true)
        row.unconfirmed = line["unconfirmed"] == .bool(true)
        row.editedMs = numberOf(line["edited"]).map { Int64($0) }
        row.caption = line["caption"] == .bool(true)
        row.pinned = line["pinned"] == .bool(true)
        row.expiresMs = autoDeleteExpires(from: line["expires"])
        row.sentAtMs = numberOf(line["sentAt"]).map { Int64($0) }
        row.writtenMs = numberOf(line["written"]).map { Int64($0) }
        row.captionWay = line["captionWay"]?.string
        row.captionOf = line["captionOf"]?.string
        if case .array(let items)? = line["reactions"] {
            row.reactions = items.compactMap { item in
                guard let object = item.object, let emoji = object["e"]?.string, case .array(let by)? = object["by"] else {
                    return nil
                }
                return ProfileBackupRow.Reaction(emoji: emoji, actors: by.compactMap { $0.string })
            }
        }
        return row
    }

    static func numberOf(_ value: KQJSON?) -> Double? {
        if case .number(let number, _)? = value {
            return number
        }
        return nil
    }

    // MARK: - Reactions as Realm keeps them

    /// The marker of our own reaction in OCTMessageAbstract.reactionsJSON.
    static let ownActor = "-OWN-"

    /// reactionsJSON ([{"e": emoji, "p": [actors]}]) as the reactions of a line: "-OWN-" as "me", keys in upper case,
    /// an actor that is neither left out; an emoji without an actor left out; at most the contract's numbers.
    static func reactions(fromStored json: String?) -> [ProfileBackupRow.Reaction] {
        guard let json = json, !json.isEmpty, let data = json.data(using: .utf8),
              let entries = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
            return []
        }
        var out: [ProfileBackupRow.Reaction] = []
        var emoji = Set<String>()
        for entry in entries {
            guard let e = entry["e"] as? String, !e.isEmpty, e.utf8.count <= emojiMaxBytes, emoji.insert(e).inserted else {
                continue
            }
            var seen = Set<String>()
            var actors: [String] = []
            for stored in entry["p"] as? [String] ?? [] {
                let actor: String
                if stored == ownActor {
                    actor = "me"
                } else if isKey(stored.uppercased()) || isUpperHex(stored.uppercased(), 32) {
                    actor = stored.uppercased()
                } else {
                    continue
                }
                if seen.insert(actor).inserted, actors.count < actorsMax {
                    actors.append(actor)
                }
            }
            if !actors.isEmpty, out.count < reactionsMax {
                out.append(ProfileBackupRow.Reaction(emoji: e, actors: actors))
            }
        }
        return out
    }

    /// The reactions of a line as reactionsJSON: "me" as "-OWN-", a hash made a key again where `keyOfHash` knows it
    /// (a contact or a member), and kept as it is where it does not. One reaction per actor, as Realm keeps them: an
    /// actor under two emoji keeps the first.
    static func storedReactions(_ reactions: [ProfileBackupRow.Reaction], keyOfHash: (String) -> String?) -> String? {
        var taken = Set<String>()
        var entries: [[String: Any]] = []
        for reaction in reactions {
            var actors: [String] = []
            for actor in reaction.actors {
                let stored: String
                if actor == "me" {
                    stored = ownActor
                } else if isUpperHex(actor, 32) {
                    stored = keyOfHash(actor) ?? actor
                } else {
                    stored = actor
                }
                if taken.insert(stored).inserted {
                    actors.append(stored)
                }
            }
            if !actors.isEmpty {
                entries.append(["e": reaction.emoji, "p": actors])
            }
        }
        // Sorted keys: the same reactions give the same text in every run (a dictionary's order is not fixed).
        guard !entries.isEmpty, let data = try? JSONSerialization.data(withJSONObject: entries, options: [.sortedKeys]) else {
            return nil
        }
        return String(data: data, encoding: .utf8)
    }
}
