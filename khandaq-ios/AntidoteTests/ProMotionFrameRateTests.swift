// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #118): an iPhone with ProMotion runs the animations of an app (Core Animation, UIView animations: the
/// arrival of a message, AirArrivals) above 60 Hz only when the app's Info.plist sets
/// CADisableMinimumFrameDurationOnPhone; without it they stop at 60 Hz there, while the system's scrolling does not.
/// An iPad needs no key. The rate itself is seen only on such an iPhone: a simulator does not show it.
final class ProMotionFrameRateTests: XCTestCase {
    func testTheAppAsksForTheFullFrameRateOfProMotionOnAnIPhone() {
        XCTAssertEqual(Bundle.main.object(forInfoDictionaryKey: "CADisableMinimumFrameDurationOnPhone") as? Bool, true)
    }
}
