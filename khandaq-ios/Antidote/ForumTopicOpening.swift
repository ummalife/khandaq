// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 42, 51 and 64): what a group opens on. Red first: a group
/// opens as before topics.
enum ForumTopicOpening {
    enum Reason: Equatable {
        case open
        case shared
        case message(ForumTopicPlace)
    }

    static func reason(for chat: OCTChat, asked: Reason, objects: OCTSubmanagerObjects?,
                       groups: OCTSubmanagerGroups?) -> Reason {
        return asked
    }

    static func places(of chat: OCTChat, for reason: Reason, groups: OCTSubmanagerGroups?,
                       in defaults: ProfileKeyValues = SpaceDefaults.current) -> [ForumTopicPlace?] {
        return [.group]
    }

    static func isShown(_ chat: OCTChat, as places: [ForumTopicPlace?], for reason: Reason,
                        on top: UIViewController?) -> Bool {
        return false
    }

    static func replace(_ old: UIViewController, with new: UIViewController) {
    }
}
