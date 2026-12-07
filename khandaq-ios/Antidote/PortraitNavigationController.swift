// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

class PortraitNavigationController: UINavigationController {
    override var shouldAutorotate : Bool {
        // KHANDAQ (task 23): upright on a phone; an iPad turns.
        return InterfaceIdiom.turnsOnTablet
    }

    override var supportedInterfaceOrientations : UIInterfaceOrientationMask {
        return InterfaceIdiom.uprightOnPhone
    }
}
