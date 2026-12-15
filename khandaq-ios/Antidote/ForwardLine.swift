// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171; the cases are tools/forwards "tags", "lines" and
/// "files"): a forwarded file, photo, video, voice note, circle or album says whom it came from, as a forwarded text
/// does. Its line is a text right after it, the header a forward of a text of its row writes and the caption of a
/// picture or an album, tied to the file by the id the file goes with:
/// - a single file goes with the forward tag ("KQF", version 1, a forward id, index 00), and its line to a person is
///   the msgV3 text whose id is the same tag with index FF;
/// - an album sets flags bit 1 of its tag, and its caption is its line;
/// - a circle sets flags bit 0 of its tag, whose bytes 12 to 19 are its forward id;
/// - in a group, where a text goes with no id of the sender's, the line is the first text of the file's author, not
///   private and not a place, dated 0 to 5 s after it that opens with header lines, only for a file that says one
///   follows.
enum ForwardLine {
    /// A tag is the whole id: 32 bytes.
    static let tagBytes = 32
    /// The forward id in a forward tag, and in a circle forwarded.
    static let forwardIdBytes = 8
    /// The index of the file in its forward tag.
    static let fileIndex = 0x00
    /// The index of its line.
    static let lineIndex = 0xFF
    /// How far after its file the line of a group's file may be dated (the caption's 5 s).
    static let lineMs: Int64 = 5_000
    /// The prefix of every forward tag in hex: "KQF", version 1.
    static let tagPrefixHex = "4B514601"

    private static let forwardMagic: [UInt8] = [0x4B, 0x51, 0x46]
    private static let albumMagic: [UInt8] = [0x4B, 0x51, 0x41]
    private static let circleMagic: [UInt8] = [0x4B, 0x51, 0x56]
    private static let version: UInt8 = 1
    private static let albumForwarded: UInt8 = 0x02
    private static let albumCaption: UInt8 = 0x01
    private static let circleForwarded: UInt8 = 0x01

    /// What an id says of a forward.
    struct Tag: Equatable {
        enum Kind: String {
            case forward
            case album
            case circle
            case none
        }

        let kind: Kind
        /// The forward id of a forward tag or of a circle forwarded, in upper-case hex; nil for none.
        let forwardId: String?
        /// The index of a forward tag or of an album tag; nil for none.
        let index: Int?
        /// Whether the file says a line follows.
        let forwarded: Bool

        static let none = Tag(kind: .none, forwardId: nil, index: nil, forwarded: false)
    }

    // MARK: - Tags

    /// What `hex`, the id a file or a text travels with in hex of either case, says of a forward.
    static func readTag(hex: String?) -> Tag {
        guard let hex = hex, hex.utf8.count == tagBytes * 2, let bytes = MediaAlbum.bytes(fromHex: hex) else {
            return .none
        }
        return readTag(bytes)
    }

    /// The same for the 32 bytes of an id.
    static func readTag(_ id: [UInt8]) -> Tag {
        guard id.count == tagBytes, id[3] == version else {
            return .none
        }
        let magic = Array(id[0..<3])
        if magic == forwardMagic {
            let forwardId = Array(id[4..<12])
            let index = Int(id[12])
            guard forwardId.contains(where: { $0 != 0 }), index == fileIndex || index == lineIndex else {
                return .none
            }
            return Tag(kind: .forward, forwardId: MediaAlbum.hex(forwardId, uppercase: true), index: index, forwarded: true)
        }
        if magic == albumMagic {
            let index = Int(id[12])
            let count = Int(id[13])
            let videos = Int(id[14])
            guard id[4..<12].contains(where: { $0 != 0 }), (2...20).contains(count), videos <= count,
                  index < count || index == lineIndex else {
                return .none
            }
            return Tag(kind: .album, forwardId: nil, index: index, forwarded: id[15] & albumForwarded != 0)
        }
        if magic == circleMagic {
            guard VideoMessage.readTag(id) != nil else {
                return .none
            }
            let forwarded = id[10] & circleForwarded != 0
            return Tag(kind: .circle, forwardId: forwarded ? MediaAlbum.hex(Array(id[12..<20]), uppercase: true) : nil,
                       index: nil, forwarded: forwarded)
        }
        return .none
    }

    /// A new forward id: 8 random bytes, never all zero; nil when no random bytes came.
    static func newForwardId() -> [UInt8]? {
        for _ in 0..<8 {
            guard let id = MediaAlbum.randomBytes(forwardIdBytes) else {
                return nil
            }
            if id.contains(where: { $0 != 0 }) {
                return id
            }
        }
        return nil
    }

    /// The forward tag of the file (`fileIndex`) or of its line (`lineIndex`), 64 upper-case hex: "KQF", version 1, the
    /// forward id, the index, flags 0, then `random18` (made random when nil). Nil for a forward id that is not 8 bytes
    /// or is all zero, another index, or no random bytes.
    static func tagHex(forwardId: [UInt8], index: Int, random18: [UInt8]? = nil) -> String? {
        guard forwardId.count == forwardIdBytes, forwardId.contains(where: { $0 != 0 }),
              index == fileIndex || index == lineIndex,
              let random = random18 ?? MediaAlbum.randomBytes(18), random.count == 18 else {
            return nil
        }
        return MediaAlbum.hex(forwardMagic + [version] + forwardId + [UInt8(index), 0] + random, uppercase: true)
    }

    /// Whether a file that goes with the id `hex` says its line follows.
    static func saysALineFollows(_ hex: String?) -> Bool {
        let tag = readTag(hex: hex)
        return tag.forwarded && !(tag.kind == .forward && tag.index != fileIndex)
    }

    /// Whether `hex`, the msgV3 id of a text, is the forward tag of a line.
    static func isLineTag(_ hex: String?) -> Bool {
        let tag = readTag(hex: hex)
        return tag.kind == .forward && tag.index == lineIndex
    }

    /// Whether the text that goes with `textHex` is, to a person, the line of the file that goes with `fileHex`: the
    /// forward tag of a line with the forward id of the file (a single file's or a circle's).
    static func isLineOfPersonFile(fileHex: String?, textHex: String?) -> Bool {
        let file = readTag(hex: fileHex)
        let text = readTag(hex: textHex)
        return file.forwarded && file.forwardId != nil && text.kind == .forward && text.index == lineIndex
            && file.forwardId == text.forwardId
    }

    /// Whether a text of a group is the line of the file before it, as far as the two say: the file says one follows,
    /// the text is dated 0 to `lineMs` after it and opens with header lines.
    static func isLineOfGroupFile(fileHex: String?, fileMs: Int64, textMs: Int64, text: String?) -> Bool {
        guard saysALineFollows(fileHex), let text = text else {
            return false
        }
        let after = textMs - fileMs
        return after >= 0 && after <= lineMs && ForwardHeaders.parseLine(text) != nil
    }

    /// The circle tag `hex` forwarded: flags bit 0 set, `forwardId` as its bytes 12 to 19; `hex` as it is else.
    static func forwardedCircle(_ hex: String, forwardId: [UInt8]) -> String {
        guard var bytes = MediaAlbum.bytes(fromHex: hex), bytes.count == tagBytes, Array(bytes[0..<3]) == circleMagic,
              forwardId.count == forwardIdBytes else {
            return hex
        }
        bytes[10] |= circleForwarded
        bytes.replaceSubrange(12..<20, with: forwardId)
        return MediaAlbum.hex(bytes, uppercase: true)
    }

    /// The album tag `hex` forwarded: flags bit 1 set, and bit 0, its caption being its line; `hex` as it is else.
    static func forwardedAlbum(_ hex: String) -> String {
        guard var bytes = MediaAlbum.bytes(fromHex: hex), bytes.count == tagBytes, Array(bytes[0..<3]) == albumMagic else {
            return hex
        }
        bytes[15] |= albumForwarded | albumCaption
        return MediaAlbum.hex(bytes, uppercase: true)
    }

    // MARK: - The rows of a chat

    /// A row of a chat as the line of a file is looked for among them.
    struct Row: Equatable {
        let isFile: Bool
        /// Its author: whoever, as the chat tells them apart.
        let author: String
        /// When it is dated here; a member's file when its offer came.
        let ms: Int64
        /// The id it travels with, in hex; nil for none.
        let id: String?
        /// The words of a text.
        let text: String?
        /// A private message of a group, or a place: never a line.
        let aside: Bool
    }

    /// The index in `rows` of the text that is the line of the file at `at`, nil for none: to a person the text of its
    /// author whose id is the forward tag of its line, wherever it stands; in a group the first text of its author after
    /// it, not aside, when it is dated 0 to `lineMs` after the file and opens with header lines.
    static func lineOf(_ rows: [Row?], at: Int, isGroup: Bool) -> Int? {
        guard rows.indices.contains(at), let file = rows[at], file.isFile, saysALineFollows(file.id) else {
            return nil
        }
        if !isGroup {
            return rows.firstIndex { row in
                guard let row = row else {
                    return false
                }
                return !row.isFile && row.author == file.author && isLineOfPersonFile(fileHex: file.id, textHex: row.id)
            }
        }
        for index in (at + 1)..<max(at + 1, rows.count) {
            guard let row = rows[index], !row.isFile, row.author == file.author, !row.aside else {
                continue
            }
            return isLineOfGroupFile(fileHex: file.id, fileMs: file.ms, textMs: row.ms, text: row.text) ? index : nil
        }
        return nil
    }

    /// The same for every row at once, in one pass each way: the index of its line, nil for none.
    static func linesOf(_ rows: [Row?], isGroup: Bool) -> [Int?] {
        var out = [Int?](repeating: nil, count: rows.count)
        if !isGroup {
            // The first line of each forward of each author, then the file of each finds its own.
            var first: [String: Int] = [:]
            for (index, row) in rows.enumerated() {
                guard let row = row, !row.isFile, isLineTag(row.id), let forwardId = readTag(hex: row.id).forwardId else {
                    continue
                }
                let key = row.author + "\n" + forwardId
                if first[key] == nil {
                    first[key] = index
                }
            }
            for (index, row) in rows.enumerated() {
                guard let row = row, row.isFile, saysALineFollows(row.id),
                      let forwardId = readTag(hex: row.id).forwardId else {
                    continue
                }
                out[index] = first[row.author + "\n" + forwardId]
            }
            return out
        }
        // From the end: the next text of each author that may be a line, for each file before it.
        var next: [String: Int] = [:]
        for index in stride(from: rows.count - 1, through: 0, by: -1) {
            guard let row = rows[index] else {
                continue
            }
            if !row.isFile {
                if !row.aside {
                    next[row.author] = index
                }
                continue
            }
            if let text = next[row.author], let line = rows[text],
               isLineOfGroupFile(fileHex: row.id, fileMs: row.ms, textMs: line.ms, text: line.text) {
                out[index] = text
            }
        }
        return out
    }
}

extension ForwardLine {
    /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, Unread; the cases are tools/forwards "unread"): of
    /// `rows`, the unread rows of a chat in their order, how many are the line of a file among them that says a line
    /// follows on its own (a single file's forward tag, a circle forwarded): each counts with its file, once. An
    /// album's line is its caption, which the album's count takes (MediaAlbumLog.unreadCount).
    static func linesCountedWithTheirFiles(_ rows: [Row?], isGroup: Bool) -> Int {
        let lines = linesOf(rows, isGroup: isGroup)
        return rows.indices.filter { index in
            guard let row = rows[index], row.isFile, lines[index] != nil else {
                return false
            }
            return ForwardLineAlertGate.alertsWithItsLine(row.id)
        }.count
    }
}

/// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, Notifications; the cases are tools/forwards "alerts"): a
/// forwarded file and its line alert once, as an album and its caption do (MediaAlbumAlertGate): of the two, joined by
/// the rule of the line, the first to come alerts and the other alerts nobody, the first alert staying as it is. An
/// album's line is its caption, which the album's gate takes. The same row again answers as it did the first time. A
/// pair is remembered for `forgetMs` after the last of the two came. Main queue.
final class ForwardLineAlertGate {
    static let forgetMs: Int64 = 30 * 60 * 1000

    private struct Pair {
        /// The id of the row that came first, which alerted.
        let first: String
        var lastMs: Int64
    }

    private struct Waiting {
        let fileId: String
        let ms: Int64
    }

    /// A person's pairs, by chat, author and forward id.
    private var pairs: [String: Pair] = [:]
    /// In a group: the file whose line is its author's next text within `ForwardLine.lineMs`, by chat and author.
    private var waiting: [String: Waiting] = [:]

    /// A file whose alert takes its line with it: a single file's forward tag, or a circle forwarded.
    static func alertsWithItsLine(_ hex: String?) -> Bool {
        let tag = ForwardLine.readTag(hex: hex)
        return (tag.kind == .forward && tag.index == ForwardLine.fileIndex)
            || (tag.kind == .circle && tag.forwarded && tag.forwardId != nil)
    }

    /// A file of a person came with its id: whether it alerts.
    func personFile(chat: String, author: String, id: String?, nowMs: Int64) -> Bool {
        guard let id = id, ForwardLineAlertGate.alertsWithItsLine(id),
              let forwardId = ForwardLine.readTag(hex: id).forwardId else {
            return true
        }
        return pairAlerts(chat: chat, author: author, forwardId: forwardId, id: id, nowMs: nowMs)
    }

    /// A text of a person came with its msgV3 id: whether it alerts.
    func personText(chat: String, author: String, id: String?, nowMs: Int64) -> Bool {
        guard let id = id, ForwardLine.isLineTag(id), let forwardId = ForwardLine.readTag(hex: id).forwardId else {
            return true
        }
        return pairAlerts(chat: chat, author: author, forwardId: forwardId, id: id, nowMs: nowMs)
    }

    /// A file of a group came: its author's next text may be its line.
    func groupFile(chat: String, author: String, id: String?, nowMs: Int64) {
        forget(nowMs)
        guard let id = id, ForwardLineAlertGate.alertsWithItsLine(id) else {
            return
        }
        waiting[ForwardLineAlertGate.key(chat, author)] = Waiting(fileId: id, ms: nowMs)
    }

    /// A text of a group came: whether it alerts. Not when it is the line of its author's file: their first text after
    /// it, not `aside` (a private message or a place, passed over), 0 to `ForwardLine.lineMs` after the file, that
    /// opens with header lines.
    func groupText(chat: String, author: String, aside: Bool, text: String?, nowMs: Int64) -> Bool {
        forget(nowMs)
        guard !aside, let file = waiting.removeValue(forKey: ForwardLineAlertGate.key(chat, author)) else {
            return true
        }
        return !ForwardLine.isLineOfGroupFile(fileHex: file.fileId, fileMs: file.ms, textMs: nowMs, text: text)
    }

    private func pairAlerts(chat: String, author: String, forwardId: String, id: String, nowMs: Int64) -> Bool {
        forget(nowMs)
        let key = ForwardLineAlertGate.key(chat, author) + "|" + forwardId.uppercased()
        var pair = pairs[key] ?? Pair(first: id.uppercased(), lastMs: nowMs)
        pair.lastMs = nowMs
        pairs[key] = pair
        return pair.first == id.uppercased()
    }

    private func forget(_ nowMs: Int64) {
        pairs = pairs.filter {
            nowMs - $0.value.lastMs >= 0 && nowMs - $0.value.lastMs <= ForwardLineAlertGate.forgetMs
        }
        // A file waits for its line only `ForwardLine.lineMs` (isLineOfGroupFile); it is let go with the pairs.
        waiting = waiting.filter { nowMs - $0.value.ms >= 0 && nowMs - $0.value.ms <= ForwardLineAlertGate.forgetMs }
    }

    private static func key(_ chat: String, _ author: String) -> String {
        return chat.lowercased() + "|" + author.lowercased()
    }
}
