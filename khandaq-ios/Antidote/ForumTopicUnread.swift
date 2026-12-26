// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rule 46): the unread of the places of a group with topics, as
/// the marks of reading (ForumTopicReads) say it, counted as the list of chats counts a group's (ChatListContent): the
/// unread of the places add up to the group's, as both leave out the rows a place read past the floor.
enum ForumTopicUnread {
    /// `predicate`, which finds rows of `chat` after its floor, without the rows a place of the group read past it;
    /// `predicate` itself for a chat whose places hold no mark.
    static func leavingOutMarks(_ predicate: NSPredicate, of chat: OCTChat,
                                in defaults: ProfileKeyValues = SpaceDefaults.current) -> NSPredicate {
        guard !chat.isInvalidated, chat.isGroup,
              let read = ForumTopicReadStore.reads(of: chat, in: defaults).readByMarks else {
            return predicate
        }
        return NSCompoundPredicate(andPredicateWithSubpredicates: [predicate,
                                                                    NSCompoundPredicate(notPredicateWithSubpredicate: read)])
    }

    /// The unread of `place` of the group of `chat`: its rows past where the place is read, that count
    /// (ChatListContent.countsAsUnread), an album with its caption once, up to ChatListContent.unreadCap. A group without
    /// topics and the feed count as the group's row does.
    static func count(of place: ForumTopicPlace, in chat: OCTChat, reads: ForumTopicReads,
                      groups: OCTSubmanagerGroups, objects: OCTSubmanagerObjects) -> Int {
        guard !chat.isInvalidated, let term = place.logPredicate else {
            return ChatListContent.unreadCount(for: chat, submanagerGroups: groups, submanagerObjects: objects)
        }
        let until = reads.readUntil(topic: place.topicId)
        let rows = NSPredicate(format: "chatUniqueIdentifier == %@ AND dateInterval > %@", chat.uniqueIdentifier,
                               NSNumber(value: until))
        let predicate = NSCompoundPredicate(andPredicateWithSubpredicates: [rows, term])
        guard let results = objects.objects(for: .messageAbstract, predicate: predicate) else {
            return 0
        }
        let withheld: (OCTMessageAbstract) -> Bool = {
            AirGroupTranscript.withholdsAuthor(of: $0, in: chat, groups: groups)
        }
        if let count = ChatListContent.cappedUnreadCount(of: results, isGroup: true, withheld: withheld).count {
            return count
        }
        return min(ChatListContent.unreadCount(of: Results<OCTMessageAbstract>(results: results), isGroup: true,
                                               lastRead: until, now: Date(), withheld: withheld),
                   ChatListContent.unreadCap)
    }

    /// The rows read at most to find the oldest that still counts (oldestUnread), after which the floor stays.
    static let oldestRowsRead = 2_000

    /// The date of the oldest row of the group of `chat` that still counts as unread in some place with `reads`; nil
    /// for none, and when none counts among the first oldestRowsRead past the floor.
    static func oldestUnread(in chat: OCTChat, reads: ForumTopicReads, objects: OCTSubmanagerObjects) -> TimeInterval? {
        guard !chat.isInvalidated else {
            return nil
        }
        var predicate: NSPredicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND dateInterval > %@",
                                                 chat.uniqueIdentifier, NSNumber(value: reads.floor))
        if let read = reads.readByMarks {
            predicate = NSCompoundPredicate(andPredicateWithSubpredicates: [predicate,
                                                                             NSCompoundPredicate(notPredicateWithSubpredicate: read)])
        }
        guard let results = objects.objects(for: .messageAbstract, predicate: predicate) else {
            return nil
        }
        let counting = Results<OCTMessageAbstract>(results: results)
            .objects(with: ChatListContent.countsAsUnreadPredicate(now: Date()))
            .sortedResultsUsingProperty("dateInterval", ascending: true)
        for index in 0..<min(counting.count, oldestRowsRead) {
            if let message = counting.object(at: index), !message.isInvalidated, ChatListContent.countsAsUnread(message) {
                return message.dateInterval
            }
        }
        return nil
    }

    /// Reads `place` of the group of `chat` now (rule 46): General or a topic marks itself read and lifts the floor to
    /// just before the oldest row still unread in another place, or to now; the feed and a group without topics read
    /// every place. The chat's lastReadDateInterval follows the floor, which never falls.
    static func read(_ place: ForumTopicPlace, of chat: OCTChat, objects: OCTSubmanagerObjects,
                     now: TimeInterval = Date().timeIntervalSince1970,
                     in defaults: ProfileKeyValues = SpaceDefaults.current) {
        guard !chat.isInvalidated else {
            return
        }
        var reads = ForumTopicReadStore.reads(of: chat, in: defaults)
        if place.showsEveryRow {
            reads.readAll(at: now)
        }
        else {
            reads.read(topic: place.topicId, at: now) { marked in
                oldestUnread(in: chat, reads: marked, objects: objects)
            }
        }
        ForumTopicReadStore.save(reads.marks, forChat: chat.uniqueIdentifier, in: defaults)
        if reads.floor > chat.lastReadDateInterval {
            objects.change(chat, lastReadDateInterval: reads.floor)
        }
    }
}
