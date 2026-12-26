// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 6 and 54, decision 9): the sheet of New topic and of Rename
/// topic.
final class ForumTopicManageSheet: UIViewController {
    let line = AirLineField(placeholder: "", secret: false)
    let iconRow = AirSettingRow(title: "")
    let noIconRow = AirSettingRow(title: "", opens: false)
    let verbButton = AirButton(style: .ink, title: "")
    let cancelButton = AirQuietButton(title: "")
    private(set) var icon: String
    let renames: Bool

    init(renames: Bool, title: String?, icon: String, onDone: @escaping (_ title: String, _ icon: String) -> Void) {
        self.renames = renames
        self.icon = icon
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func choose(icon chosen: String) {
    }
}

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 6, decision 9): the icon of a topic, from the app's list of emoji.
final class ForumTopicIconSheet: UIViewController {
    init(onPick: @escaping (String) -> Void) {
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func pick(_ emoji: String) {
    }
}
