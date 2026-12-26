// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rule 35): the order of the rows of topics in the list of a
/// group's topics. Red first: no row.
enum ForumTopicRows {
    static func order(held: [String: UInt64], latest: [String: Int64]) -> [String] {
        return []
    }
}
