// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 35): the order of the rows of topics in the list of a group's
/// topics, under General, which is always first: the topics held, by the time of their latest message here (else when
/// they were opened; with neither, last), then the ids of messages here that no topic held names, by their latest
/// message. Of two at one time the smaller id comes first. At most 100 rows of topics: the ids not held fill what the
/// topics held leave. tools/topics/build_topic_vectors.py rows() is the reference, and its "rows" vectors hold it.
enum ForumTopicRows {
    /// The most rows of topics the list shows (rule 35): as many as a device holds topics (rule 19).
    static let limit = Int(kOCTForumTopicLimitTopics)

    /// `held`: the ids of the topics held, each with when it was opened, in Unix seconds (0 when that is not known).
    /// `latest`: the ids of the topics of messages here, each with the time of its latest message, in milliseconds.
    /// The ids are as a block writes them, 16 small hex digits. General is not among them.
    static func order(held: [String: UInt64], latest: [String: Int64]) -> [String] {
        func heldTime(_ id: String) -> Int64 {
            if let time = latest[id] {
                return time
            }
            let opened = held[id] ?? 0
            let (ms, overflow) = opened.multipliedReportingOverflow(by: 1000)
            return (overflow || ms > UInt64(Int64.max)) ? Int64.max : Int64(ms)
        }
        let heldRows = held.keys.map { ($0, heldTime($0)) }
            .sorted { $0.1 != $1.1 ? $0.1 > $1.1 : $0.0 < $1.0 }
            .map { $0.0 }
        let others = latest.filter { held[$0.key] == nil }
            .sorted { $0.value != $1.value ? $0.value > $1.value : $0.key < $1.key }
            .map { $0.key }
        return heldRows + others.prefix(max(0, limit - heldRows.count))
    }
}
