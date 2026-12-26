// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 46 and 47): what is read in the places of a group with
/// topics. Red first: the names the tests call; a row is read by the chat's date alone, as before topics.
struct ForumTopicReads: Equatable {
    private(set) var floor: TimeInterval
    private(set) var marks: [String: TimeInterval]

    init(floor: TimeInterval, marks: [String: TimeInterval] = [:]) {
        self.floor = floor
        self.marks = marks
    }

    static func key(of topic: String?) -> String {
        return topic ?? ""
    }

    func isUnread(topic: String?, date: TimeInterval) -> Bool {
        return date > floor
    }

    mutating func read(topic: String?, at now: TimeInterval, oldestUnread: (ForumTopicReads) -> TimeInterval?) {
    }

    mutating func readAll(at now: TimeInterval) {
    }

    var readByMarks: NSPredicate? {
        return nil
    }
}

/// KHANDAQ (GRP-16 stage 3, rule 47): where the marks of the places of a chat are kept. Red first: none kept.
enum ForumTopicReadStore {
    static func key(forChat chatId: String) -> String {
        return "khandaq_topic_reads_\(chatId)"
    }

    static func marks(forChat chatId: String,
                      in defaults: ProfileKeyValues = SpaceDefaults.current) -> [String: TimeInterval] {
        return [:]
    }

    static func save(_ marks: [String: TimeInterval], forChat chatId: String,
                     in defaults: ProfileKeyValues = SpaceDefaults.current) {
    }
}
