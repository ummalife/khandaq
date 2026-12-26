// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 42 to 52): the places of a group a screen shows. Red
/// first: the names the tests call, each place as the group was before topics.
enum ForumTopicPlace: Equatable {
    case group
    case feed
    case general
    case topic(String)

    static func of(topic: String?) -> ForumTopicPlace {
        return .group
    }

    var topicId: String? {
        return nil
    }

    var showsEveryRow: Bool {
        return true
    }

    func shows(rowTopic: String?) -> Bool {
        return true
    }

    var titlesRuns: Bool {
        return false
    }

    func chatKey(_ chatId: String) -> String {
        return chatId
    }

    func viewKey(_ chatId: String) -> String {
        return chatId
    }

    var logPredicate: NSPredicate? {
        return nil
    }
}
