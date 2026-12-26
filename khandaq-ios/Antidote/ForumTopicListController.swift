// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 42 and 43): the list of the topics of a group. Red first:
/// a screen with no row.
final class ForumTopicListController: UIViewController {
    let chat: OCTChat

    init(theme: Theme, chat: OCTChat, submanagerGroups: OCTSubmanagerGroups, submanagerObjects: OCTSubmanagerObjects) {
        self.chat = chat
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    static func rows(of chat: OCTChat, groups: OCTSubmanagerGroups, objects: OCTSubmanagerObjects,
                     timeFormatter: DateFormatter, dateFormatter: DateFormatter)
        -> (entries: [AirEntry], places: [ForumTopicPlace]) {
        return ([], [])
    }
}
