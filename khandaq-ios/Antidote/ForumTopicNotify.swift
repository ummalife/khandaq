// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import UserNotifications

/**
 KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rules 61 to 65): the notification of each place of a group with
 topics, as Android's ForumTopicNotify. A message of such a group notifies in the place its row stands in: a topic's, or
 General's, where a private message to us notifies too; a reaction in the place of the message it is on, a whole in the
 place of its first part. On iOS each message is a notification of its own, as before topics; the place is in what each
 says and keeps: its title "Group › Place", its tap, which opens the place over the list of topics, and what opening a
 place takes away. The chat of a place is its group: its sound, its photo and whether it is on screen. A group without
 topics here, and a chat with a person, notify as before. Main thread, but for what a notification center lists.
 */
enum ForumTopicNotify {
    /// The place a message of a group notifies in (rule 61), the place its row stands in (rule 33): a topic's, an event
    /// not taken in the topic it names (rule 8); General's for a row of no topic, a private message to us among them,
    /// whose row stands in none; .group in a group not known here to have topics (rule 42), which notifies as before.
    static func place(of message: OCTMessageAbstract, hasTopics: Bool) -> ForumTopicPlace {
        guard hasTopics, !message.isInvalidated else {
            return .group
        }
        return ForumTopicPlace.of(topic: ForumTopicScreens.topicOfRow(message))
    }

    /// What a tap on the notification of `place` of the group `chatId`, or on its band, does: open that place, General's
    /// or a topic's (rule 64); open the chat as before for a group without topics.
    static func action(chatId: String, place: ForumTopicPlace) -> NotificationAction {
        switch place {
            case .general, .topic:
                return .openGroupPlace(chatUniqueIdentifier: chatId, topic: place.topicId)
            case .group, .feed:
                return .openChat(chatUniqueIdentifier: chatId)
        }
    }

    // MARK: - A tap (rule 64)

    /// Why the group of `chat` opens for a tap on the notification of its place `topic` (nil: General), or on its band:
    /// that place over the list of topics, or the feed with Show as messages on, as a message found in the list of chats
    /// opens (rule 42); a group not known here to have topics opens as before.
    static func opening(of chat: OCTChat, topic: String?, groups: OCTSubmanagerGroups?,
                        in defaults: ProfileKeyValues = SpaceDefaults.current) -> ForumTopicOpening.Reason {
        guard ForumTopicScreens.hasTopics(chat, groups: groups) else {
            return .open
        }
        if ForumTopicScreens.showsAsMessages(chat.uniqueIdentifier, in: defaults) {
            return .message(.feed)
        }
        return .message(ForumTopicPlace.of(topic: topic.flatMap { OCTForumTopicRules.isTopicId($0) ? $0 : nil }))
    }

    /// KHANDAQ (GRP-16, rule 68): the topic of a push the extension posted, its `khq_tid`; nil for General's, and for
    /// anything that is no topic id.
    static func topic(ofPush userInfo: [AnyHashable: Any]) -> String? {
        return PushPreviewCrypto.forumTopicId(userInfo[PushPreviewPresenter.topicKey])
    }

    // MARK: - What opening a place takes away (rule 65)

    /// The place of the group of the chat `chatId` (its chat id `groupId`, in upper case) that a delivered notification
    /// with `userInfo` stands in; nil for a notification of anything else, and for one of a space not open (`open`,
    /// SpaceNotifications). One the app posted names its place in its action; an action of the chat alone, posted while
    /// the group had no topics here, is General's, the group's of before. One the push extension posted names its group
    /// in `khq_gid` and its topic in `khq_tid`, General's without it (rule 68).
    static func place(ofDelivered userInfo: [AnyHashable: Any], chatId: String, groupId: String,
                      open: OpenSpace?) -> ForumTopicPlace? {
        guard SpaceNotifications.belongsToLive(userInfo, open: open) else {
            return nil
        }
        if let strings = userInfo as? [String: String], let action = NotificationAction(dictionary: strings) {
            switch action {
                case .openGroupPlace(let chat, let topic) where chat == chatId:
                    return ForumTopicPlace.of(topic: topic)
                case .openChat(let chat) where chat == chatId:
                    return .general
                default:
                    return nil
            }
        }
        guard let group = userInfo["khq_gid"] as? String, group.uppercased() == groupId else {
            return nil
        }
        return ForumTopicPlace.of(topic: ForumTopicNotify.topic(ofPush: userInfo))
    }

    /// The identifiers of the notifications of `delivered` that opening `place` of the group takes away (rule 65):
    /// General's own or a topic's own, and no other place's; every place's for the feed, which shows every row of the
    /// group; none for a group without topics (.group), as before.
    static func taken(by place: ForumTopicPlace, from delivered: [(identifier: String, userInfo: [AnyHashable: Any])],
                      chatId: String, groupId: String, open: OpenSpace?) -> [String] {
        guard place != .group else {
            return []
        }
        return delivered.filter { entry in
            guard let stands = self.place(ofDelivered: entry.userInfo, chatId: chatId, groupId: groupId, open: open) else {
                return false
            }
            return place == .feed || stands == place
        }.map { $0.identifier }
    }

    /// Takes away what opening `place` of the group of `chat` takes (taken(by:from:chatId:groupId:open:)), from the
    /// app's notification center or a test's own: the notifications the app posted and those of the push extension.
    static func placeOpened(_ place: ForumTopicPlace, of chat: OCTChat,
                            center: DeliveredCenter = UNUserNotificationCenter.current()) {
        guard place != .group, !chat.isInvalidated, chat.isGroup, let chatId = chat.uniqueIdentifier,
              let groupId = chat.groupChatIdHex?.uppercased(), !chatId.isEmpty, !groupId.isEmpty else {
            return
        }
        let open = OpenSpace.current
        center.listDelivered { delivered in
            let identifiers = taken(by: place, from: delivered, chatId: chatId, groupId: groupId, open: open)
            if !identifiers.isEmpty {
                center.removeDeliveredNotifications(withIdentifiers: identifiers)
            }
        }
    }
}
