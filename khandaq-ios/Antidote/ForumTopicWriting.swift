// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 1 to 4, docs/LONG-TEXTS.md 7.1): the block of the topic a
/// text of ours to a group goes into, before every part of it, each part holding the 1348 bytes left after it. The map
/// of a message of more parts is of its parts without it (objcTox), and the words a message of ours is made of are its
/// block once, then its parts without theirs. Android's ForumTopicRules.blockFor and blockOf, GroupWholeSend.without
/// and wholeWords. A file of ours carries its topic in its id (12.4 rules 12 and 13), and its caption opens every part
/// with the block.
enum ForumTopicWriting {
    /// The bytes of the id of a file of a group (12.4).
    static let fileIdBytes = 32

    /// Rule 1: the block of `topic`, its line feed with it, 24 bytes; "" for none and for what is no topic id, as
    /// General writes none (rule 2).
    static func block(of topic: String?) -> String {
        guard let topic = topic, OCTForumTopicRules.isTopicId(topic) else {
            return ""
        }
        return OCTForumTopicRules.writeBlock(topic: topic, text: "") ?? ""
    }

    /// Rule 4: the block `text` opens with, as the text holds it: its 23 characters, and the line feed right after them
    /// when one is there; "" for a text that opens with none.
    static func block(openedBy text: String) -> String {
        let read = OCTForumTopicRules.readBlock(text)
        guard read.topic != nil else {
            return ""
        }
        let whole = text as NSString
        return whole.substring(to: whole.length - (read.rest as NSString).length)
    }

    /// `parts` without `opening`, the block each opens with ("" for none), in their order: those a map names (7.1). A
    /// part opens with it unit for unit, as the bytes of the block are compared.
    static func strip(_ opening: String, from parts: [String]) -> [String] {
        guard !opening.isEmpty else {
            return parts
        }
        let length = (opening as NSString).length
        return parts.map { $0.utf16.starts(with: opening.utf16) ? ($0 as NSString).substring(from: length) : $0 }
    }

    /// 7.1 and 7.4: the words of a message of ours that goes or waits as `parts`: the block its first part opens with,
    /// then the parts put together without it; the parts one after the other in General. The queue cuts them again into
    /// the same parts (AirTextLimit.groupParts(ofWaiting:)).
    static func words(ofParts parts: [String]) -> String {
        guard let first = parts.first else {
            return ""
        }
        let opening = block(openedBy: first)
        return opening + strip(opening, from: parts).joined()
    }

    /// Rule 2: `parts`, cut in the room a part of `topic` has (AirGroupComposeLimit.room(inTopic:)), each opened with
    /// the block of `topic`; as they are in General.
    static func open(_ parts: [String], in topic: String?) -> [String] {
        let opening = block(of: topic)
        return opening.isEmpty ? parts : parts.map { opening + $0 }
    }

    /// 12.4 rules 12 and 13: the id a file of ours goes under in `topic`, made from the one it would take in General
    /// (`id`; for none, 32 random bytes, as the core makes them) by OCTForumTopicRules.fileIdIn: an album's item, a
    /// forwarded file and a circle keep their tag with the topic in it, any other id becomes the topic tag. In General,
    /// and for what is no topic id, `id` as it is: nil lets the core make its random id, as before topics.
    static func fileId(_ id: String?, in topic: String?) -> String? {
        guard let topic = topic, OCTForumTopicRules.isTopicId(topic),
              let general = id ?? MediaAlbum.randomBytes(fileIdBytes).map({ MediaAlbum.hex($0, uppercase: true) })
        else {
            return id
        }
        return OCTForumTopicRules.fileIdIn(general, topic: topic)
    }
}
