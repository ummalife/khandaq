// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a text of ours to a group with no file (from the field, a
/// forward and its comment, a share, the location pin, a caption whose files all stayed behind) leaves the app in one
/// hand-over to objcTox (OCTSubmanagerGroups sendText): its messages of section 2, each in the parts 7.2 cuts, and the
/// time t it was written, by which objcTox dates message m t + 16m ms and its part k k ms after it. t is the device's
/// clock, but never before the floor the text before it left in the same group, 16 ms past each of its messages, so
/// that the rows of two texts never stand among each other (GroupWholeSend.dated on Android), nor a text among the rows
/// of a caption, which objcTox dates 1 + j ms after its file. A file of ours is dated so too, as a text of one
/// message, and while a Send with a caption goes, with the room of that caption after it (datedFile). The floors are
/// kept in memory, one a group, by its chat id in any case, or by its chat while it has none.
enum GroupWholeSend {
    /// The ms from a message of a text of ours to the next in their rows.
    static let messageMs: Int64 = 16

    /// The clock of the device, in ms since 1970.
    static let deviceClock: () -> Int64 = { Int64((Date().timeIntervalSince1970 * 1000).rounded(.down)) }

    /// The clock texts are dated by: the device's; a test sets one of its own.
    static var clock: () -> Int64 = deviceClock

    private static let lock = NSLock()
    private static var floors: [String: Int64] = [:]
    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the rooms of the captions of the Sends under way, by their
    /// number: the key of the group and the rows of the caption (filesWithCaption).
    private static var captionRooms: [Int: (key: String, rows: Int)] = [:]
    private static var lastRoom = 0

    /// The time t of a text of ours to `chat` of `messages` messages, written now: now, and no earlier than 16 ms past
    /// each message of the text before it in the group; it leaves the floor 16 ms past each message of this one, one at
    /// the least.
    static func dated(_ chat: OCTChat, messages: Int) -> Int64 {
        return datedWith(chat) { _ in messageMs * Int64(max(1, messages)) }
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the time t of a file of ours to `chat`, its row written now,
    /// as a text of one message (dated). While a Send with a caption goes to the group (filesWithCaption), the floor is
    /// also 1 ms past the last row of that caption, which objcTox dates 1 + j ms after the file of ours it was handed
    /// last there: each file of the Send keeps that room after it, the largest of the Sends under way there, as the
    /// caption goes under the last file handed over, known only once the Send ended. 1 ms, as 7.1 says: the app knows
    /// the rows of a caption by their flag, not by their dates.
    static func datedFile(_ chat: OCTChat) -> Int64 {
        return datedWith(chat) { key in
            let rows = captionRooms.values.filter { $0.key == key }.map { $0.rows }.max() ?? 0
            return max(messageMs, Int64(rows) + 1)
        }
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a Send to `chat` whose caption goes in `rows` rows begins:
    /// the number of the room each of its files keeps after it (datedFile) until endRoom; nil for no rows.
    static func filesWithCaption(rows: Int, in chat: OCTChat) -> Int? {
        guard rows > 0 else {
            return nil
        }
        let key = floorKey(of: chat)
        lock.lock()
        defer { lock.unlock() }
        lastRoom += 1
        captionRooms[lastRoom] = (key: key, rows: rows)
        return lastRoom
    }

    /// The Send of the room `number` ended (filesWithCaption), its caption written: the files of ours after it are
    /// dated without that room. A room that ended already is left as it is.
    static func endRoom(_ number: Int) {
        lock.lock()
        defer { lock.unlock() }
        captionRooms[number] = nil
    }

    /// The t of a row of ours to `chat` written now: now, or the floor of the group when it is later; the floor is then
    /// `room` past t, asked under the lock with the key of the group.
    private static func datedWith(_ chat: OCTChat, room: (String) -> Int64) -> Int64 {
        let key = floorKey(of: chat)
        let now = clock()
        lock.lock()
        defer { lock.unlock() }
        let t = max(now, floors[key] ?? now)
        floors[key] = t + room(key)
        return t
    }

    /// `text` to the group as `messages` (AirTextLimit.groupMessages), dated now (dated), in one hand-over, on the
    /// calling thread. `taken` runs once the text was taken, all of it or the parts before one refused; `refused`, with
    /// the part refused, counted over all the parts of the text, and why, once a part was refused: the parts before it
    /// went and stay messages of their own, and nothing of the text from it on is kept. Both run before this returns.
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 2 and 3): into `topic` (nil: General), whose block opens
    /// every part of every message, as it goes, in its row, its signature and what waits; `messages` are cut from the
    /// words without it, in the room a part has after it (AirGroupComposeLimit.room(inTopic:)).
    static func send(_ text: String,
                     as messages: [AirTextLimit.GroupCut],
                     to chat: OCTChat,
                     with groups: OCTSubmanagerGroups,
                     topic: String? = nil,
                     taken: (() -> Void)? = nil,
                     refused: ((_ part: Int, _ error: Error?) -> Void)? = nil) {
        guard !messages.isEmpty, !chat.isInvalidated else {
            return
        }
        let whole = text as NSString
        let opening = ForumTopicWriting.block(of: topic)
        let words = messages.map { message in
            message.parts.map { opening + whole.substring(with: NSRange(location: $0.lowerBound, length: $0.count)) }
        }
        groups.sendText(to: chat, messages: words, writtenMs: dated(chat, messages: words.count), successBlock: { _ in
            taken?()
        }, failureBlock: { part, error in
            if part > 0 {
                taken?()
            }
            refused?(Int(part), error)
        })
    }

    /// `text` to the group as section 2 and 7.2 cut it, its head (AirTextLimit.groupHead, or `headUnits` when the
    /// sender knows it) in the first part and counted in none; as above, into `topic` (nil: General).
    static func send(_ text: String,
                     headUnits: Int? = nil,
                     to chat: OCTChat,
                     with groups: OCTSubmanagerGroups,
                     topic: String? = nil,
                     taken: (() -> Void)? = nil,
                     refused: ((_ part: Int, _ error: Error?) -> Void)? = nil) {
        let messages = AirTextLimit.groupMessages(of: text, headUnits: headUnits ?? AirTextLimit.groupHead(of: text),
                                                  room: AirGroupComposeLimit.room(inTopic: topic))
        send(text, as: messages, to: chat, with: groups, topic: topic, taken: taken, refused: refused)
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): rows of ours that this did not date were written into `chat`
    /// up to `lastMs`, those of a caption after its file: the next text or file of ours there is dated at least 1 ms
    /// after them.
    static func rowsWritten(in chat: OCTChat, upTo lastMs: Int64) {
        let key = floorKey(of: chat)
        lock.lock()
        defer { lock.unlock() }
        floors[key] = max(floors[key] ?? lastMs + 1, lastMs + 1)
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the floors kept here are those of the rows of ours that
    /// objcTox writes in `groups`, the groups submanager of the app (AutomationCoordinator): a file of ours is dated
    /// as a text of one message, with the room of the caption of its Send (datedFile), and the rows of its caption,
    /// which objcTox dates after it, move them on (rowsWritten).
    static func shareFloors(with groups: OCTSubmanagerGroups) {
        groups.groupFileDated = { chat in
            datedFile(chat)
        }
        groups.groupOwnRowsWritten = { chat, lastMs in
            rowsWritten(in: chat, upTo: lastMs)
        }
    }

    /// The group's chat id in lower case; while it has none, its chat's.
    private static func floorKey(of chat: OCTChat) -> String {
        if let id = chat.groupChatIdHex, !id.isEmpty {
            return id.lowercased()
        }
        if let unique = chat.uniqueIdentifier, !unique.isEmpty {
            return "chat " + unique
        }
        return "object \(ObjectIdentifier(chat).hashValue)"
    }
}
