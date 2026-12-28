// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 42 and 51, decisions 1, 2 and 6): the screens a group opens
/// as. A group with topics opens on the list of its topics, or on its feed with Show as messages on; a text shared to
/// it opens General, where it went, or alone the place chosen for it in the picker of the share; a message found in the
/// list of chats, or chosen in its gallery, opens the place it stands in at the message, the list of its topics under
/// it (the feed alone with Show as messages on), and so does a forward the place it went into
/// (docs/DESIGN-forward-multi.md section 8). A group without topics opens as before.
enum ForumTopicOpening {
    /// Why a group opens.
    enum Reason: Equatable {
        /// A tap on its row, a notification, a link: where the group opens (rule 42).
        case open
        /// A text or a file shared to it, or forwarded with no place chosen, which went into General (decision 6).
        case shared
        /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): a share that went into this place of a group with
        /// topics, chosen for it in the picker of the share: the place alone, as a share with none chosen opens
        /// General.
        case sharedInto(ForumTopicPlace)
        /// A message of it to go to, which stands in this place (rule 51).
        case message(ForumTopicPlace)
    }

    /// The reason the group of `chat` opens for, `asked` being why it was asked to: where a message of it waits to be
    /// gone to (a hit of the search, a message chosen in its gallery; GlobalSearchScrollTarget), the place of that
    /// message. A message not here leaves it as asked.
    static func reason(for chat: OCTChat, asked: Reason, objects: OCTSubmanagerObjects?,
                       groups: OCTSubmanagerGroups?) -> Reason {
        guard asked == .open, !chat.isInvalidated, let pending = GlobalSearchScrollTarget.pending,
              pending.chatId == chat.uniqueIdentifier,
              let message = objects?.object(withUniqueIdentifier: pending.messageId, for: .messageAbstract) as? OCTMessageAbstract,
              !message.isInvalidated else {
            return asked
        }
        return .message(ForumTopicScreens.placeOfMessage(message, in: chat, groups: groups))
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): the reason the group of `chat` opens for after a
    /// forward went into its place `place`: that place over the list of its topics, or the feed with Show as messages
    /// on, as a notification of a message there opens it (ForumTopicNotify.opening). A forward that chose no place,
    /// into a group without topics or into a person, opens as one shared (General for a group with topics).
    static func forwarded(_ chat: OCTChat, into place: ForumTopicPlace?, groups: OCTSubmanagerGroups?,
                          in defaults: ProfileKeyValues = SpaceDefaults.current) -> Reason {
        guard let place = place, ForumTopicScreens.hasTopics(chat, groups: groups) else {
            return .shared
        }
        return ForumTopicNotify.opening(of: chat, topic: place.topicId, groups: groups, in: defaults)
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): the reason the group of `chat` opens for after a share
    /// went into its place `place`: that place alone, Show as messages on or not, as Android's
    /// ForumTopicScreens.sharedPlace opens it. A share that chose no place, into a group without topics or into a
    /// person, opens as before (General for a group with topics).
    static func shared(_ chat: OCTChat, into place: ForumTopicPlace?, groups: OCTSubmanagerGroups?) -> Reason {
        guard let place = place, ForumTopicScreens.hasTopics(chat, groups: groups) else {
            return .shared
        }
        return .sharedInto(place)
    }

    /// The places of the screens the group of `chat` opens as for `reason`, the bottom one first; nil stands for the
    /// list of its topics.
    static func places(of chat: OCTChat, for reason: Reason, groups: OCTSubmanagerGroups?,
                       in defaults: ProfileKeyValues = SpaceDefaults.current) -> [ForumTopicPlace?] {
        switch reason {
            case .open:
                return [ForumTopicScreens.openingPlace(of: chat, groups: groups, in: defaults)]
            case .shared:
                return [ForumTopicScreens.openingPlace(of: chat, groups: groups, sharesText: true, in: defaults)]
            case .sharedInto(let place):
                return [place]
            case .message(let place):
                // The group as before and its feed show every row; General and a topic open over the list.
                return place.showsEveryRow ? [place] : [nil, place]
        }
    }

    /// Whether `top` shows the group of `chat` as wanted already, and nothing opens: any screen of the group for a plain
    /// open, as before; else the screen of the place wanted on top.
    static func isShown(_ chat: OCTChat, as places: [ForumTopicPlace?], for reason: Reason,
                        on top: UIViewController?) -> Bool {
        guard !chat.isInvalidated, let wanted = places.last else {
            return false
        }
        let shown: ForumTopicPlace?
        if let list = top as? ForumTopicListController, list.chat == chat {
            shown = nil
        }
        else if let conversation = top as? ChatGroupController, conversation.chat == chat {
            shown = conversation.place
        }
        else {
            return false
        }
        return reason == .open || shown == wanted
    }

    /// `old` gives its place in its stack to `new`, and the screens over it go: the list of topics to the feed and back
    /// (Show as messages), a place to the place of the message its gallery went to.
    static func replace(_ old: UIViewController, with new: UIViewController) {
        guard let navigation = old.navigationController,
              let index = navigation.viewControllers.firstIndex(where: { $0 === old }) else {
            return
        }
        var stack = Array(navigation.viewControllers.prefix(index + 1))
        stack[index] = new
        navigation.setViewControllers(stack, animated: false)
    }
}
