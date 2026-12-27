// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 42 to 52): which messages of a group a screen of it shows, and the
/// keys under which that screen keeps what it keeps. A group with no topics known here shows every row as it always
/// did; one with topics shows General, a topic, or all of them as one feed (Show as messages). The same places as
/// Android's ForumTopicPlace.
enum ForumTopicPlace: Equatable {
    /// A group with no topics known here: every row, as before.
    case group
    /// A group with topics shown as one feed: every row, each run of one place under the title of that place (rule 45).
    case feed
    /// General: the rows that stand in no topic (forumTopic nil).
    case general
    /// A topic: the rows of its id, 16 small hex digits as a block writes it.
    case topic(String)

    /// The place of a row that stands in `topic` (nil: General).
    static func of(topic: String?) -> ForumTopicPlace {
        guard let topic = topic else {
            return .general
        }
        return .topic(topic)
    }

    /// The id of the topic shown; nil for any other place.
    var topicId: String? {
        if case .topic(let id) = self {
            return id
        }
        return nil
    }

    /// Whether every row of the group stands on the screen: a group with no topics, and the feed.
    var showsEveryRow: Bool {
        switch self {
            case .group, .feed:
                return true
            case .general, .topic:
                return false
        }
    }

    /// Whether a row that stands in `rowTopic` (nil: General) is shown here.
    func shows(rowTopic: String?) -> Bool {
        switch self {
            case .group, .feed:
                return true
            case .general:
                return rowTopic == nil
            case .topic(let id):
                return rowTopic == id
        }
    }

    /// Whether the screen titles each run of rows of one place with the title of that place (rule 45).
    var titlesRuns: Bool {
        return self == .feed
    }

    /// The key of what General shares with the group as it was before topics, and the feed with General (rule 47,
    /// decision 7: the pins and the draft of the feed are General's): the draft, a reply begun, the pins.
    /// "<chat>#<topic>" for a topic (docs/DESIGN-group-topics.md §5); the chat's own id for any other place.
    func chatKey(_ chatId: String) -> String {
        if case .topic(let id) = self {
            return chatId + "#" + id
        }
        return chatId
    }

    /// The key of what each screen keeps for itself (rule 47): the place to resume at and the marks of the jump buttons.
    /// "<chat>#<topic>" for a topic, "<chat>#*" for the feed, the chat's own id for General and a group with no topics,
    /// so General goes on where the group was.
    func viewKey(_ chatId: String) -> String {
        switch self {
            case .topic(let id):
                return chatId + "#" + id
            case .feed:
                return chatId + "#*"
            case .group, .general:
                return chatId
        }
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53, §6): the topic a text written here goes into, its block
    /// opening every part (12.2): that of the message of the group its reply answers, none for one of General, wherever
    /// it is written; with no reply, or a quote of words alone, the place's: a topic's id, none for General, the feed
    /// and a group without topics. nil for none, as General writes no block. ForumTopicPlace.sendsInto on Android.
    func sendsInto(_ reply: MessageReplyHelper.ReplyMeta?) -> String? {
        if let reply = reply, reply.localMessageId > 0 {
            return reply.quotedTopic.flatMap { OCTForumTopicRules.isTopicId($0) ? $0 : nil }
        }
        return topicId
    }

    /// What the log of the place asks of a row besides its chat: nil for every row.
    var logPredicate: NSPredicate? {
        switch self {
            case .group, .feed:
                return nil
            case .general:
                return NSPredicate(format: "forumTopic == nil")
            case .topic(let id):
                return NSPredicate(format: "forumTopic == %@", id)
        }
    }
}
