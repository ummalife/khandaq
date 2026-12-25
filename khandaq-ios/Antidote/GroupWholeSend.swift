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
/// message. The floors are kept in memory, one a group, by its chat id in any case, or by its chat while it has none.
enum GroupWholeSend {
    /// The ms from a message of a text of ours to the next in their rows.
    static let messageMs: Int64 = 16

    /// The clock of the device, in ms since 1970.
    static let deviceClock: () -> Int64 = { Int64((Date().timeIntervalSince1970 * 1000).rounded(.down)) }

    /// The clock texts are dated by: the device's; a test sets one of its own.
    static var clock: () -> Int64 = deviceClock

    private static let lock = NSLock()
    private static var floors: [String: Int64] = [:]

    /// The time t of a text of ours to `chat` of `messages` messages, written now: now, and no earlier than 16 ms past
    /// each message of the text before it in the group; it leaves the floor 16 ms past each message of this one, one at
    /// the least.
    static func dated(_ chat: OCTChat, messages: Int) -> Int64 {
        let key = floorKey(of: chat)
        let now = clock()
        lock.lock()
        defer { lock.unlock() }
        let t = max(now, floors[key] ?? now)
        floors[key] = t + messageMs * Int64(max(1, messages))
        return t
    }

    /// `text` to the group as `messages` (AirTextLimit.groupMessages), dated now (dated), in one hand-over, on the
    /// calling thread. `taken` runs once the text was taken, all of it or the parts before one refused; `refused`, with
    /// the part refused, counted over all the parts of the text, and why, once a part was refused: the parts before it
    /// went and stay messages of their own, and nothing of the text from it on is kept. Both run before this returns.
    static func send(_ text: String,
                     as messages: [AirTextLimit.GroupCut],
                     to chat: OCTChat,
                     with groups: OCTSubmanagerGroups,
                     taken: (() -> Void)? = nil,
                     refused: ((_ part: Int, _ error: Error?) -> Void)? = nil) {
        guard !messages.isEmpty, !chat.isInvalidated else {
            return
        }
        let whole = text as NSString
        let words = messages.map { message in
            message.parts.map { whole.substring(with: NSRange(location: $0.lowerBound, length: $0.count)) }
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
    /// sender knows it) in the first part and counted in none; as above.
    static func send(_ text: String,
                     headUnits: Int? = nil,
                     to chat: OCTChat,
                     with groups: OCTSubmanagerGroups,
                     taken: (() -> Void)? = nil,
                     refused: ((_ part: Int, _ error: Error?) -> Void)? = nil) {
        let messages = AirTextLimit.groupMessages(of: text, headUnits: headUnits ?? AirTextLimit.groupHead(of: text),
                                                  room: AirGroupComposeLimit.bytes)
        send(text, as: messages, to: chat, with: groups, taken: taken, refused: refused)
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
    /// as a text of one message (dated), and the rows of its caption, which objcTox dates after it, move them on
    /// (rowsWritten).
    static func shareFloors(with groups: OCTSubmanagerGroups) {
        groups.groupFileDated = { chat in
            dated(chat, messages: 1)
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
