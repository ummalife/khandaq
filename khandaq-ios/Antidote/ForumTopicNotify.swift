// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import UserNotifications

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 61 to 65): the notification of each place of a group with topics.
/// Its tests come first: until the places do, every message of a group notifies as the group's, as before.
enum ForumTopicNotify {
    static func place(of message: OCTMessageAbstract, hasTopics: Bool) -> ForumTopicPlace {
        return .group
    }

    static func action(chatId: String, place: ForumTopicPlace) -> NotificationAction {
        return .openChat(chatUniqueIdentifier: chatId)
    }

    static func opening(of chat: OCTChat, topic: String?, groups: OCTSubmanagerGroups?,
                        in defaults: ProfileKeyValues = SpaceDefaults.current) -> ForumTopicOpening.Reason {
        return .open
    }

    static func place(ofDelivered userInfo: [AnyHashable: Any], chatId: String, groupId: String,
                      open: OpenSpace?) -> ForumTopicPlace? {
        return nil
    }

    static func taken(by place: ForumTopicPlace, from delivered: [(identifier: String, userInfo: [AnyHashable: Any])],
                      chatId: String, groupId: String, open: OpenSpace?) -> [String] {
        return []
    }

    static func placeOpened(_ place: ForumTopicPlace, of chat: OCTChat,
                            center: DeliveredCenter = UNUserNotificationCenter.current()) {
    }
}
