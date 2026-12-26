// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 44 to 51): what the screen of a place of a group keeps
/// and shows. Red first: the screen as the group's before topics.
extension ChatGroupController {
    var placeViewKey: String {
        return chat.uniqueIdentifier
    }

    var pinsKey: String {
        return chat.uniqueIdentifier
    }

    func placeOfRow(id: String) -> ForumTopicPlace {
        return .group
    }

    func pinsKey(of id: String) -> String {
        return chat.uniqueIdentifier
    }

    var placeTakesText: Bool {
        return true
    }

    func feedTitle(forDisplayIndex row: Int) -> String? {
        return nil
    }

    func placeElsewhere(ofMessage messageId: String) -> ForumTopicPlace? {
        return nil
    }

    func standsHere(messageId: String) -> Bool {
        return true
    }
}
