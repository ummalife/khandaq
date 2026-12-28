// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/**
 KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 47, 57 and 58): where the field of the feed keeps its text and the
 reply over it, for one opening of the feed. Each save puts them into the draft of exactly one place: General's, the
 feed's own, or, for a reply to a message of a topic T, T's while the draft of T is empty or holds the text that this
 field saved there last; else General's, the reply with it, and its send still goes to T by its block. A save into
 another place than the one before moves the text whole: the draft that held it is cleared, its reply with it. An
 opening starts from the draft of General, so a draft of T that the feed saved in an opening before is T's own. As
 Android's ForumTopicFeedDraft, which also goes on in a screen of the feed that the system makes again: iOS makes no
 screen again, so an opening ends with its screen. On the main thread.
 */
final class ForumTopicFeedDraft {
    private let chat: OCTChat
    private weak var objects: OCTSubmanagerObjects?
    private let keyValues: ProfileKeyValues?
    /// The place whose draft holds the field's text: General, or a topic.
    private var savedInto = ForumTopicPlace.general
    /// That text as the draft keeps it; nil for none.
    private var savedText: String?

    /// The feed of the group of `chat` opens, its field holding `opened`: the text of General's draft, or none.
    /// General's draft is written through `objects`; a topic's, and the reply kept with a draft, in `defaults`, those
    /// of the profile open now when nil.
    init(chat: OCTChat, opened: String?, objects: OCTSubmanagerObjects, defaults: ProfileKeyValues? = nil) {
        self.chat = chat
        self.objects = objects
        keyValues = defaults
        savedText = (opened?.isEmpty ?? true) ? nil : opened
    }

    /// Whether `reply` answers a message of a topic: a text with it goes into that topic (rule 53).
    static func answersTopic(_ reply: MessageReplyHelper.ReplyMeta?) -> Bool {
        return ForumTopicPlace.feed.sendsInto(reply) != nil
    }

    /// The place whose draft a save of the field takes with `reply` over it (rule 58): for a reply to a message of a
    /// topic T, T's while its draft is empty or holds the text this field saved there last; else General's.
    func into(_ reply: MessageReplyHelper.ReplyMeta?) -> ForumTopicPlace {
        guard let topic = ForumTopicPlace.feed.sendsInto(reply) else {
            return .general
        }
        let ofTopic = ForumTopicPlace.topic(topic)
        let held = draft(of: ofTopic)
        return (held == nil || (ofTopic == savedInto && held == savedText)) ? ofTopic : .general
    }

    /// A save of the field, as the screen goes, as typing pauses, after a send: its text and its reply into the draft
    /// of one place (rule 57).
    func save(_ text: String?, reply: MessageReplyHelper.ReplyMeta?) {
        let into = self.into(reply)
        leave(for: into)
        keep(text, reply: reply, in: into)
        savedInto = into
        savedText = draft(of: into)
    }

    /// The field's text went: the draft that held it loses it, and General's, which the empty field saves to now.
    func sent() {
        leave(for: .general)
        keep(nil, reply: nil, in: .general)
        savedInto = .general
        savedText = nil
    }

    /// The field took the text of General's draft, one of its own that did not go: it holds that one now.
    func took() {
        savedInto = .general
        savedText = draft(of: .general)
    }

    /// A text of this field that did not go, and the reply it answered (rules 47 and 58): a reply to a message of a
    /// topic goes into the draft that a save would take now, its reply with it, so a text of the topic's own stays; any
    /// other text into General's, as before, its reply untouched. The place it went into.
    func refused(_ text: String, reply: MessageReplyHelper.ReplyMeta?) -> ForumTopicPlace {
        guard ForumTopicFeedDraft.answersTopic(reply) else {
            if let objects = objects {
                ForumTopicScreens.keepDraft(text, of: .general, in: chat, objects: objects, defaults: defaults)
            }
            return .general
        }
        let into = self.into(reply)
        keep(text, reply: reply, in: into)
        return into
    }

    private var defaults: ProfileKeyValues {
        return keyValues ?? SpaceDefaults.current
    }

    /// The text of the draft of `place`; nil for none, no words.
    private func draft(of place: ForumTopicPlace) -> String? {
        let text = ForumTopicScreens.draft(of: place, in: chat, defaults: defaults)
        return (text?.isEmpty ?? true) ? nil : text
    }

    /// Keeps `text` and `reply` as the draft of `place`: none for nil or no words, and no reply for nil. A topic that
    /// keeps either goes with its group (ForumTopicScreens.groupGone).
    private func keep(_ text: String?, reply: MessageReplyHelper.ReplyMeta?, in place: ForumTopicPlace) {
        guard let objects = objects, !chat.isInvalidated else {
            return
        }
        let chatId: String = chat.uniqueIdentifier
        ForumTopicScreens.keepDraft(text, of: place, in: chat, objects: objects, defaults: defaults)
        ChatReplyController.keepPending(reply, forChatId: place.chatKey(chatId), in: defaults)
        if reply != nil {
            ForumTopicScreens.keeps(place, ofChat: chatId, in: defaults)
        }
    }

    /// A save goes into `into`: the draft of another place that still holds the field's text is cleared, its reply
    /// too.
    private func leave(for into: ForumTopicPlace) {
        if into != savedInto && draft(of: savedInto) == savedText {
            keep(nil, reply: nil, in: savedInto)
        }
    }
}
