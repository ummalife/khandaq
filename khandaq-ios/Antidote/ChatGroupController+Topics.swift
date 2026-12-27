// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 44 to 47, decision 7): what the log of a place of a group
/// with topics keeps by the key of its place, and where a row of the feed stands.
extension ChatGroupController {
    /// The key of what this screen keeps for itself: the place to resume at (rule 47).
    var placeViewKey: String {
        return place.viewKey(chat.uniqueIdentifier)
    }

    /// The key of the pins the strip shows: a topic's own, General's in General and in the feed (decision 7).
    var pinsKey: String {
        return place.chatKey(chat.uniqueIdentifier)
    }

    /// The rows the pins of the strip are found among: the log of the place.
    var pinnedAmong: Results<OCTMessageAbstract> {
        return messages
    }

    /// The place the row `id` of the log stands in: the screen's own; in the feed, the place of the row.
    func placeOfRow(id: String) -> ForumTopicPlace {
        guard place == .feed else {
            return place
        }
        let row = messages.objects(with: NSPredicate(format: "uniqueIdentifier == %@", id)).object(at: 0)
        return ForumTopicPlace.of(topic: row.flatMap { $0.isInvalidated ? nil : ForumTopicScreens.topicOfRow($0) })
    }

    /// The key of the pins of the place the row `id` stands in (decision 7: from the feed, its own place's).
    func pinsKey(of id: String) -> String {
        return placeOfRow(id: id).chatKey(chat.uniqueIdentifier)
    }

    /// Up to when the rows of the log are read, for the unread band (rule 46): General and a topic from where their
    /// place is read, the feed from where the whole group is (the floor), a group without topics as before.
    var readUntil: TimeInterval {
        guard !chat.isInvalidated else {
            return 0
        }
        switch place {
            case .group:
                return chat.lastReadDateInterval
            case .feed:
                return ForumTopicReadStore.reads(of: chat).floor
            case .general, .topic:
                return ForumTopicReadStore.reads(of: chat).readUntil(topic: place.topicId)
        }
    }
}

extension ChatGroupController {
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 47): the key of the reply begun that the place keeps: a topic's
    /// own, General's on General, the feed and a group without topics.
    var replyKey: String {
        return place.chatKey(chat.uniqueIdentifier)
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, rules 53 and 60): whether the place on screen is a topic closed
    /// to us (ForumTopicScreens.closedToUs): the bar "The topic is closed" stands in place of its field.
    var placeClosedToUs: Bool {
        return ForumTopicScreens.closedToUs(place.topicId, in: chat, groups: submanagerGroups)
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): whether the topic `message` stands in is closed to us: it
    /// offers no Reply, and a text of ours in it no Edit, wherever it shows.
    func closedToUs(rowOf message: OCTMessageAbstract) -> Bool {
        guard !message.isInvalidated else {
            return false
        }
        return ForumTopicScreens.closedToUs(ForumTopicScreens.topicOfRow(message), in: chat, groups: submanagerGroups)
    }
}

extension ChatGroupController {
    /// How far back a row of the feed looks for the row its run would go on from (Android's LOOK_BACK).
    static let feedTitleLookBack = 64

    /// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md decision 3): in the feed, the title over the row at `row`
    /// where a run of one place begins, its oldest message (the log is flipped: the older row is the next one): a topic's
    /// title, or General's word. nil elsewhere, and on any other screen. A service line stands in no run: it neither
    /// begins one nor ends one.
    func feedTitle(forDisplayIndex row: Int) -> String? {
        guard place.titlesRuns, !chat.isInvalidated, let message = messageEntryIfPresent(atDisplayIndex: row)?.message,
              !message.isInvalidated, !ForumTopicScreens.isServiceLine(message) else {
            return nil
        }
        let topic = ForumTopicScreens.topicOfRow(message)
        let count = displayableRowCount()
        var older = row + 1
        var looked = 0
        while older < count && looked < ChatGroupController.feedTitleLookBack {
            defer {
                older += 1
                looked += 1
            }
            guard let before = messageEntryIfPresent(atDisplayIndex: older)?.message, !before.isInvalidated,
                  !ForumTopicScreens.isServiceLine(before) else {
                continue
            }
            if ForumTopicScreens.topicOfRow(before) == topic {
                return nil
            }
            break
        }
        return ForumTopicScreens.title(of: ForumTopicPlace.of(topic: topic), in: chat, groups: submanagerGroups)
    }
}

extension ChatGroupController {
    /// The place the message `messageId` of the group stands in, where it is not on this screen: General and a topic
    /// hold their own rows; nil on a screen of every row, for a message of this place and for one not here.
    func placeElsewhere(ofMessage messageId: String) -> ForumTopicPlace? {
        guard !place.showsEveryRow, !chat.isInvalidated,
              let message = submanagerObjects?.object(withUniqueIdentifier: messageId, for: .messageAbstract) as? OCTMessageAbstract,
              !message.isInvalidated, message.chatUniqueIdentifier == chat.uniqueIdentifier else {
            return nil
        }
        let stands = ForumTopicPlace.of(topic: ForumTopicScreens.topicOfRow(message))
        return stands == place ? nil : stands
    }
}

extension ChatGroupController {
    /// Whether the message `messageId` of the group stands on this screen: every message on a screen of every row, the
    /// rows of the place on General and a topic; a message not here stands nowhere.
    func standsHere(messageId: String) -> Bool {
        guard !place.showsEveryRow else {
            return true
        }
        guard let message = submanagerObjects?.object(withUniqueIdentifier: messageId, for: .messageAbstract) as? OCTMessageAbstract,
              !message.isInvalidated else {
            return false
        }
        return place.shows(rowTopic: ForumTopicScreens.topicOfRow(message))
    }
}
