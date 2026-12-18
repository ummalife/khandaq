// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (launch, 18.12.2026): the placeholder of the start at a phone's size, light and dark, as iOS draws the launch
 screen before it (the kit's bg and the app's tile in the middle, LaunchScreenThemeTests): the picture the owner looks at.
 */
final class LaunchScreenSnapshotTest: SnapshotBaseTest {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    // Not throwing: the name of a throwing test ends in "AndReturnError:", and its pictures would be named so.
    func testThePlaceholderOfTheStart() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            guard let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first else {
                XCTFail("the app has no scene")
                return
            }
            window?.isHidden = true
            let window = UIWindow(windowScene: scene)
            window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            window.overrideUserInterfaceStyle = style
            let placeholder = UIStoryboard(name: "LaunchPlaceholderBoard", bundle: Bundle.main)
                .instantiateViewController(withIdentifier: "LaunchPlaceholderController")
            window.rootViewController = placeholder
            window.isHidden = false
            placeholder.view.layoutIfNeeded()
            self.window = window
            FBSnapshotVerifyView(placeholder.view, identifier: style == .dark ? "dark" : "light")
        }
    }
}
