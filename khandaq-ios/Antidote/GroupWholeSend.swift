// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 50, red check of I-A2): no dates of 7.1 and no whole yet; each part of a text to a group goes as a
/// text of its own, as before.
enum GroupWholeSend {
    /// The ms from a message of a text of ours to the next in their rows.
    static let messageMs: Int64 = 16

    /// The clock of the device, in ms since 1970.
    static let deviceClock: () -> Int64 = { Int64((Date().timeIntervalSince1970 * 1000).rounded(.down)) }

    /// The clock texts are dated by: the device's; a test sets one of its own.
    static var clock: () -> Int64 = deviceClock

    /// KHANDAQ (task 50, red check of I-A2): now, with no floor.
    static func dated(_ chat: OCTChat, messages: Int) -> Int64 {
        return clock()
    }

    /// KHANDAQ (task 50, red check of I-A2): the parts of `messages` one after another, each a text of its own.
    static func send(_ text: String,
                     as messages: [AirTextLimit.GroupCut],
                     to chat: OCTChat,
                     with groups: OCTSubmanagerGroups,
                     taken: (() -> Void)? = nil,
                     refused: ((_ part: Int, _ error: Error?) -> Void)? = nil) {
        let whole = text as NSString
        let parts = messages.flatMap { $0.parts }.map {
            whole.substring(with: NSRange(location: $0.lowerBound, length: $0.count))
        }
        send(parts, from: 0, to: chat, with: groups, taken: taken, refused: refused)
    }

    /// KHANDAQ (task 50, red check of I-A2): `text` cut as groupMessages cuts it.
    static func send(_ text: String,
                     to chat: OCTChat,
                     with groups: OCTSubmanagerGroups,
                     taken: (() -> Void)? = nil,
                     refused: ((_ part: Int, _ error: Error?) -> Void)? = nil) {
        let messages = AirTextLimit.groupMessages(of: text, headUnits: AirTextLimit.groupHead(of: text),
                                                  room: AirGroupComposeLimit.bytes)
        send(text, as: messages, to: chat, with: groups, taken: taken, refused: refused)
    }

    private static func send(_ parts: [String],
                             from index: Int,
                             to chat: OCTChat,
                             with groups: OCTSubmanagerGroups,
                             taken: (() -> Void)?,
                             refused: ((_ part: Int, _ error: Error?) -> Void)?) {
        guard parts.indices.contains(index), !chat.isInvalidated else {
            return
        }
        groups.sendMessage(to: chat, text: parts[index], type: .normal, successBlock: { _ in
            if index == 0 {
                taken?()
            }
            send(parts, from: index + 1, to: chat, with: groups, taken: taken, refused: refused)
        }, failureBlock: { error in
            refused?(index, error)
        })
    }
}
