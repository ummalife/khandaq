// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 46 and 47): what is read in the places of a group with topics.
/// On iOS a row is read by a date, the chat's lastReadDateInterval, not by a flag of its own. That date stays the floor
/// F: every row up to it is read in every place, so every path that reads it (the badge of the app, the dot of a chat,
/// Mark as read, objcTox) stays right as it is. A place read past the floor keeps its mark M_p, only while M_p > F; a
/// row of place p is unread when its date is past max(F, M_p). Reading a place marks it now and lifts the floor to just
/// before the oldest row still unread in any place, or to now when none is; the marks the floor reaches go. The feed
/// (Show as messages) and a group with no topics read everything: the floor goes to now and the marks go.
/// The places are keyed as rows are: General by "", a topic by its id.
struct ForumTopicReads: Equatable {
    /// F: the chat's lastReadDateInterval.
    private(set) var floor: TimeInterval
    /// M_p of each place read past the floor.
    private(set) var marks: [String: TimeInterval]

    init(floor: TimeInterval, marks: [String: TimeInterval] = [:]) {
        self.floor = floor
        self.marks = marks.filter { $0.value.isFinite && $0.value > floor }
    }

    /// The key of the place of a row that stands in `topic` (nil: General).
    static func key(of topic: String?) -> String {
        return topic ?? ""
    }

    /// Up to when the rows of the place of `topic` (nil: General) are read.
    func readUntil(topic: String?) -> TimeInterval {
        return max(floor, marks[ForumTopicReads.key(of: topic)] ?? floor)
    }

    /// Whether a row of the place of `topic` (nil: General) dated `date` is unread here.
    func isUnread(topic: String?, date: TimeInterval) -> Bool {
        return date > readUntil(topic: topic)
    }

    /// Reads the place of `topic` (nil: General) at `now`. `oldestUnread` answers, for the marks as they then are, the
    /// date of the oldest row of the group that still counts as unread in any place, nil for none; the floor rises to
    /// just before it, or to `now`, and never falls.
    mutating func read(topic: String?, at now: TimeInterval, oldestUnread: (ForumTopicReads) -> TimeInterval?) {
        let key = ForumTopicReads.key(of: topic)
        marks[key] = max(marks[key] ?? floor, now)
        let rise: TimeInterval
        if let oldest = oldestUnread(self) {
            rise = min(oldest.nextDown, now)
        }
        else {
            rise = now
        }
        lift(to: rise)
    }

    /// Reads every place: the feed, and a group with no topics.
    mutating func readAll(at now: TimeInterval) {
        lift(to: now)
        marks = [:]
    }

    /// The floor raised to `time` (never lowered) and the marks it reaches gone.
    mutating func lift(to time: TimeInterval) {
        guard time.isFinite else {
            return
        }
        floor = max(floor, time)
        marks = marks.filter { $0.value > floor }
    }

    /// The rows past the floor that a mark has read, nil when no place holds a mark: what the unread count of the
    /// group leaves out (NOT this) besides the rows up to the floor.
    var readByMarks: NSPredicate? {
        guard !marks.isEmpty else {
            return nil
        }
        let read = marks.keys.sorted().map { key -> NSPredicate in
            let place = key.isEmpty ? NSPredicate(format: "forumTopic == nil") : NSPredicate(format: "forumTopic == %@", key)
            let until = NSPredicate(format: "dateInterval <= %@", NSNumber(value: marks[key] ?? floor))
            return NSCompoundPredicate(andPredicateWithSubpredicates: [place, until])
        }
        return NSCompoundPredicate(orPredicateWithSubpredicates: read)
    }
}

/// KHANDAQ (GRP-16, rule 47): where the marks of the places of a chat are kept, in the profile's own keys
/// (SpaceDefaults.current, as ResumePlaceStore keeps the place of a chat): no field of the database for them.
enum ForumTopicReadStore {
    static func key(forChat chatId: String) -> String {
        return "khandaq_topic_reads_\(chatId)"
    }

    /// The marks kept for the chat; none for a damaged value.
    static func marks(forChat chatId: String,
                      in defaults: ProfileKeyValues = SpaceDefaults.current) -> [String: TimeInterval] {
        guard let kept = defaults.object(forKey: key(forChat: chatId)) as? [String: Any] else {
            return [:]
        }
        var marks = [String: TimeInterval]()
        for (place, value) in kept {
            guard let time = (value as? NSNumber)?.doubleValue, time.isFinite else {
                continue
            }
            marks[place] = time
        }
        return marks
    }

    /// The chat's marks from now on; none forgets them. A change is told (forumTopicReadsDidChange): the counts of the
    /// group's row and of the rows of its places are made again.
    static func save(_ marks: [String: TimeInterval], forChat chatId: String,
                     in defaults: ProfileKeyValues = SpaceDefaults.current) {
        guard !chatId.isEmpty else {
            return
        }
        let before = self.marks(forChat: chatId, in: defaults)
        if marks.isEmpty {
            defaults.removeObject(forKey: key(forChat: chatId))
        }
        else {
            defaults.set(marks.mapValues { NSNumber(value: $0) }, forKey: key(forChat: chatId))
        }
        if marks != before {
            NotificationCenter.default.post(name: .forumTopicReadsDidChange, object: nil, userInfo: ["chatId": chatId])
        }
    }

    /// The reads of the chat: its floor as the database keeps it, with the marks past it.
    static func reads(of chat: OCTChat, in defaults: ProfileKeyValues = SpaceDefaults.current) -> ForumTopicReads {
        return ForumTopicReads(floor: chat.lastReadDateInterval, marks: marks(forChat: chat.uniqueIdentifier, in: defaults))
    }
}

extension Notification.Name {
    /// KHANDAQ (GRP-16 stage 3, rule 46): the marks of the places of a chat changed (ForumTopicReadStore.save); userInfo
    /// "chatId" names the chat.
    static let forumTopicReadsDidChange = Notification.Name("KhandaqForumTopicReadsDidChange")
}
