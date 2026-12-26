// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rule 46): the unread of the places of a group with topics. Red
/// first: reading a place reads nothing.
enum ForumTopicUnread {
    static func read(_ place: ForumTopicPlace, of chat: OCTChat, objects: OCTSubmanagerObjects,
                     now: TimeInterval = Date().timeIntervalSince1970,
                     in defaults: ProfileKeyValues = SpaceDefaults.current) {
    }
}
