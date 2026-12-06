// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// The layout of the app's screens.
///
/// KHANDAQ (task 23, 06.12.2026): the iPad takes the phone's layout, one stack with Air at its root, at the iPad's own
/// size. The app was for the iPhone only until then (TARGETED_DEVICE_FAMILY 1), so an iPad ran it as a scaled iPhone
/// with black bars and huge buttons; the split of Antidote's iPad layout (PrimaryIpadController) holds the screens from
/// before the redesign (the old chat list, contacts and settings) and was never shipped, so it is not used.
enum InterfaceIdiom {
    case iPhone
    case iPad

    static func current() -> InterfaceIdiom {
        return .iPhone
    }

    /// The orientations of a screen that stays upright on a phone: every one on an iPad, whose windows take any shape
    /// (Split View, Stage Manager) and which is turned any way round.
    static var uprightOnPhone: UIInterfaceOrientationMask {
        return UIDevice.current.userInterfaceIdiom == .pad ? .all : .portrait
    }

    /// Whether such a screen turns with the device: only on an iPad.
    static var turnsOnTablet: Bool {
        return UIDevice.current.userInterfaceIdiom == .pad
    }
}

