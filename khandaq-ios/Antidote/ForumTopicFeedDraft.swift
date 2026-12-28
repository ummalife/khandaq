// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/**
 KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 47, 57 and 58): where the field of the feed keeps its text and the
 reply over it, for one opening of the feed. Not yet the rules: the feed keeps both in General's draft, as its screen
 keeps them.
 */
final class ForumTopicFeedDraft {
    private let chat: OCTChat
    private weak var objects: OCTSubmanagerObjects?
    private let keyValues: ProfileKeyValues?

    /// The feed of the group of `chat` opens, its field holding `opened`: the text of General's draft, or none.
    /// General's draft is written through `objects`; a topic's, and the reply kept with a draft, in `defaults`, those
    /// of the profile open now when nil.
    init(chat: OCTChat, opened: String?, objects: OCTSubmanagerObjects, defaults: ProfileKeyValues? = nil) {
        self.chat = chat
        self.objects = objects
        keyValues = defaults
    }

    /// Whether `reply` answers a message of a topic: none yet.
    static func answersTopic(_ reply: MessageReplyHelper.ReplyMeta?) -> Bool {
        return false
    }

    /// The place whose draft a save of the field takes with `reply` over it: General's.
    func into(_ reply: MessageReplyHelper.ReplyMeta?) -> ForumTopicPlace {
        return .general
    }

    /// A save of the field: its text and its reply into General's draft.
    func save(_ text: String?, reply: MessageReplyHelper.ReplyMeta?) {
        keep(text, reply: reply)
    }

    /// The field's text went: General's draft is empty.
    func sent() {
        keep(nil, reply: nil)
    }

    /// The field took the text of General's draft.
    func took() {
    }

    /// A text of this field that did not go goes into General's draft, its reply untouched.
    func refused(_ text: String, reply: MessageReplyHelper.ReplyMeta?) -> ForumTopicPlace {
        if let objects = objects {
            ForumTopicScreens.keepDraft(text, of: .general, in: chat, objects: objects, defaults: defaults)
        }
        return .general
    }

    private var defaults: ProfileKeyValues {
        return keyValues ?? SpaceDefaults.current
    }

    private func keep(_ text: String?, reply: MessageReplyHelper.ReplyMeta?) {
        guard let objects = objects, !chat.isInvalidated else {
            return
        }
        ForumTopicScreens.keepDraft(text, of: .general, in: chat, objects: objects, defaults: defaults)
        ChatReplyController.keepPending(reply, forChatId: ForumTopicPlace.general.chatKey(chat.uniqueIdentifier),
                                        in: defaults)
    }
}
