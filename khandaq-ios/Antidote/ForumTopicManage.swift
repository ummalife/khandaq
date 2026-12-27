// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 6, 19, 20, 54 and 55, decision 9): New topic, Rename topic, Close
/// topic and Reopen topic, offered to a founder and a moderator while they are online in the group, as Android's
/// ForumTopicManage. Each writes its event (rule 6) with the at of rule 20, its sentence in the writer's own words
/// where every client reads them (AppStrings.wireLanguages), else in English, and sends it as a text of ours
/// (GroupWholeSend), as the field sends one: objcTox takes it as toxcore takes its text, by the role toxcore gives us
/// then, at once or from the queue of the group, never as it waits there.
enum ForumTopicManage {
    /// Rule 55: whether a device connected to the group (`connected`) with the role `role` in it manages its topics.
    /// Pure.
    static func manages(connected: Bool, role: OCTToxGroupRole) -> Bool {
        return connected && OCTGroupPhoto.isManager(role: role.rawValue)
    }

    /// Rule 55: whether we manage the topics of the group of `chat` now: online in it, founder or moderator as toxcore
    /// says. Never for a group toxcore does not run, nor without the managers.
    static func weManage(_ chat: OCTChat, groups: OCTSubmanagerGroups?) -> Bool {
        guard let groups = groups, !chat.isInvalidated, chat.isGroup, chat.groupNumber >= 0 else {
            return false
        }
        return manages(connected: groups.isGroupConnected(for: chat), role: groups.selfRole(in: chat))
    }

    /// Rule 19: New topic is offered only while fewer than 100 topics are held.
    static func opensMore(_ held: Int) -> Bool {
        return held < Int(kOCTForumTopicLimitTopics)
    }

    /// Rules 19, 54 and 55: whether the list of the topics of the group of `chat` offers New topic now.
    static func offersNew(in chat: OCTChat, groups: OCTSubmanagerGroups?) -> Bool {
        return weManage(chat, groups: groups) && opensMore(ForumTopicScreens.held(of: chat, groups: groups).count)
    }

    /// 12.1: the id of a topic we open: 8 bytes at random, never all zero, and none of those held (`held`).
    static func newId<Random: RandomNumberGenerator>(held: Set<String>, using random: inout Random) -> String {
        while true {
            let id = String(format: "%016llx", random.next())
            if OCTForumTopicRules.isTopicId(id) && !held.contains(id) {
                return id
            }
        }
    }

    /// A title as the sheet takes it: what was typed, without the white space around it; nil when that is nothing or no
    /// title (rule 6: 1 to 128 bytes of UTF-8 with no control character).
    static func title(_ typed: String?) -> String? {
        let words = (typed ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return words.isEmpty ? nil : OCTForumTopicRules.title(ofBytes: Data(words.utf8))
    }

    /// Rule 6: the text of the event `op` of the topic `topicId`: for new and edit with the icon and the title it sets;
    /// for close and open with the title of `held` in its sentence (Unnamed topic with none). The sentence in the words
    /// of `language` when every client reads them, else in English (AppStrings.wireLanguage); its at by rule 20, from
    /// what `held` holds and `now`, in Unix seconds. nil for what is no event.
    static func eventText(topic topicId: String, op: String, icon: String, title: String?, held: OCTForumTopicHeld?,
                          now: UInt64, language: String = AppLanguage.current) -> String? {
        let words = AppStrings.wireLanguage(language)
        let sentence = String(format: AppStrings.string(ForumTopicScreens.eventWords(op), language: words), "%1")
        return OCTForumTopicRules.writeEvent(topic: topicId, op: op,
                                             at: OCTForumTopicListRules.writeAt(op: op, held: held, now: now),
                                             icon: icon, title: title, sentence: sentence,
                                             unnamed: AppStrings.string("air_forum_topic_unnamed", language: words),
                                             heldTitle: held?.titleText)
    }

    /// Sends the event `op` of the topic `topicId`, held as `held`, to the group of `chat` while we manage its topics:
    /// a text of ours with no file and no block, as the field sends one in General (GroupWholeSend), on the calling
    /// thread. Whether it went to be sent.
    @discardableResult
    static func write(_ op: String, topic topicId: String, icon: String, title: String?, held: OCTForumTopicHeld?,
                      in chat: OCTChat, groups: OCTSubmanagerGroups?) -> Bool {
        let now = UInt64(max(0, Date().timeIntervalSince1970))
        guard let groups = groups, weManage(chat, groups: groups),
              let text = eventText(topic: topicId, op: op, icon: icon, title: title, held: held, now: now) else {
            return false
        }
        GroupWholeSend.send(text, to: chat, with: groups)
        return true
    }

    /// Create: the event new of a topic of a new id, with the icon and the title chosen. Not while we no longer manage
    /// the topics of the group, nor at 100 topics held (rule 19). The id of the topic, for it to open; nil when nothing
    /// went.
    static func create(in chat: OCTChat, groups: OCTSubmanagerGroups?, icon: String, title: String) -> String? {
        let held = ForumTopicScreens.held(of: chat, groups: groups)
        guard opensMore(held.count) else {
            return nil
        }
        var random = SystemRandomNumberGenerator()
        let topicId = newId(held: Set(held.keys), using: &random)
        guard write(kOCTForumTopicOpNew, topic: topicId, icon: icon, title: title, held: nil, in: chat,
                    groups: groups) else {
            return nil
        }
        return topicId
    }

    /// Close topic, or Reopen topic for a topic held closed: its event, by what is held as it is chosen. Whether it
    /// went to be sent.
    @discardableResult
    static func closeOrReopen(_ topicId: String, in chat: OCTChat, groups: OCTSubmanagerGroups?) -> Bool {
        let held = ForumTopicScreens.held(of: chat, groups: groups)[topicId]
        let op = held?.closed == true ? kOCTForumTopicOpOpen : kOCTForumTopicOpClose
        return write(op, topic: topicId, icon: "", title: nil, held: held, in: chat, groups: groups)
    }

    // MARK: - Where they stand (rule 54)

    /// Rule 54: Rename topic, and Close topic or Reopen topic as the topic `topicId` is held, while we manage the
    /// topics of the group of `chat` (rule 55); none otherwise. The menu of the screen of a topic and the long press on
    /// its row in the list; Rename opens its sheet over `presenter`.
    static func topicActions(_ topicId: String, chat: OCTChat, groups: OCTSubmanagerGroups?,
                             presenter: UIViewController) -> [UIAction] {
        guard OCTForumTopicRules.isTopicId(topicId), weManage(chat, groups: groups) else {
            return []
        }
        let closed = ForumTopicScreens.held(of: chat, groups: groups)[topicId]?.closed == true
        let rename = UIAction(title: String(localized: "air_forum_topic_rename"),
                              image: AirIcon.image("pencil")) { [weak presenter, weak chat, weak groups] _ in
            guard let presenter = presenter, let chat = chat, !chat.isInvalidated else {
                return
            }
            askRename(topicId, on: presenter, chat: chat, groups: groups)
        }
        rename.accessibilityIdentifier = "forum.topic.rename"
        let state = UIAction(title: String(localized: closed ? "air_forum_topic_reopen" : "air_forum_topic_close"),
                             image: AirIcon.image(closed ? "lock-open" : "lock")) { [weak chat, weak groups] _ in
            guard let chat = chat, !chat.isInvalidated else {
                return
            }
            closeOrReopen(topicId, in: chat, groups: groups)
        }
        state.accessibilityIdentifier = closed ? "forum.topic.reopen" : "forum.topic.close"
        return [rename, state]
    }

    /// Rule 54: the sheet of New topic for the group of `chat`, over `presenter`. Create writes the event new of a
    /// topic of a new id (create), then hands the id over, for the topic to open over the list as its row opens it.
    static func askNew(on presenter: UIViewController, chat: OCTChat, groups: OCTSubmanagerGroups?,
                       opened: @escaping (String) -> Void) {
        let sheet = ForumTopicManageSheet(renames: false, title: nil,
                                          icon: "") { [weak chat, weak groups] title, icon in
            guard let chat = chat, !chat.isInvalidated,
                  let topicId = create(in: chat, groups: groups, icon: icon, title: title) else {
                return
            }
            opened(topicId)
        }
        presenter.present(sheet, animated: true)
    }

    /// Rule 54, decision 9: the sheet of Rename topic for the topic `topicId` of the group of `chat`, over `presenter`.
    /// It opens with the title held and with the icon held, one of up to 64 bytes from another client too, which the
    /// rename keeps unless another is chosen or No icon takes it off. Save writes the event edit.
    static func askRename(_ topicId: String, on presenter: UIViewController, chat: OCTChat,
                          groups: OCTSubmanagerGroups?) {
        let held = ForumTopicScreens.held(of: chat, groups: groups)[topicId]
        let icon = held.map { OCTForumTopicRules.iconOk($0.iconText) ? $0.iconText : "" } ?? ""
        let sheet = ForumTopicManageSheet(renames: true, title: held?.titleText,
                                          icon: icon) { [weak chat, weak groups] title, icon in
            guard let chat = chat, !chat.isInvalidated else {
                return
            }
            write(kOCTForumTopicOpEdit, topic: topicId, icon: icon, title: title,
                  held: ForumTopicScreens.held(of: chat, groups: groups)[topicId], in: chat, groups: groups)
        }
        presenter.present(sheet, animated: true)
    }
}
