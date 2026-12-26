// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 6, 19, 20, 54 and 55, decision 9): New topic, Rename topic, Close
/// topic and Reopen topic.
enum ForumTopicManage {
    static func manages(connected: Bool, role: OCTToxGroupRole) -> Bool {
        return false
    }

    static func weManage(_ chat: OCTChat, groups: OCTSubmanagerGroups?) -> Bool {
        return false
    }

    static func opensMore(_ held: Int) -> Bool {
        return false
    }

    static func offersNew(in chat: OCTChat, groups: OCTSubmanagerGroups?) -> Bool {
        return false
    }

    static func newId<Random: RandomNumberGenerator>(held: Set<String>, using random: inout Random) -> String {
        return ""
    }

    static func title(_ typed: String?) -> String? {
        return nil
    }

    static func eventText(topic topicId: String, op: String, icon: String, title: String?, held: OCTForumTopicHeld?,
                          now: UInt64, language: String = AppLanguage.current) -> String? {
        return nil
    }

    @discardableResult
    static func write(_ op: String, topic topicId: String, icon: String, title: String?, held: OCTForumTopicHeld?,
                      in chat: OCTChat, groups: OCTSubmanagerGroups?) -> Bool {
        return false
    }

    static func create(in chat: OCTChat, groups: OCTSubmanagerGroups?, icon: String, title: String) -> String? {
        return nil
    }

    @discardableResult
    static func closeOrReopen(_ topicId: String, in chat: OCTChat, groups: OCTSubmanagerGroups?) -> Bool {
        return false
    }

    static func topicActions(_ topicId: String, chat: OCTChat, groups: OCTSubmanagerGroups?,
                             presenter: UIViewController) -> [UIAction] {
        return []
    }

    static func askNew(on presenter: UIViewController, chat: OCTChat, groups: OCTSubmanagerGroups?,
                       opened: @escaping (String) -> Void) {
    }

    static func askRename(_ topicId: String, on presenter: UIViewController, chat: OCTChat,
                          groups: OCTSubmanagerGroups?) {
    }
}
