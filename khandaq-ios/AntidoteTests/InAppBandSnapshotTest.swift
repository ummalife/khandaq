// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C12, the kit's .km-banner): the in-app band of a message in a group, with the group's photo on its
 tile and "sender: text" under its name, at the top of a conversation's ground, for a look beside the kit's banner. Light
 and dark in English left to right, light in Arabic right to left; at the scale of the simulator they run on.
 */
final class InAppBandSnapshotTest: SnapshotBaseTest {
    private var windows: [UIWindow] = []
    private var directionBefore: [UISemanticContentAttribute] = []
    private var languageBefore: Any?

    override func setUp() {
        super.setUp()
        ThemeAppearance.closeProfile()
        languageBefore = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        directionBefore = [TestViewDirection.views, TestViewDirection.tables, TestViewDirection.collections]
        InAppBandSnapshotTest.direction(.forceLeftToRight)
    }

    override func tearDown() {
        for window in windows {
            window.isHidden = true
        }
        windows = []
        Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
        UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
        if directionBefore.count == 3 {
            TestViewDirection.views = directionBefore[0]
            TestViewDirection.tables = directionBefore[1]
            TestViewDirection.collections = directionBefore[2]
        }
        super.tearDown()
    }

    // Not throwing: the name of a throwing test ends in "AndReturnError:", and its pictures would be named so.
    func testTheBandOfAMessageInAGroup() {
        everySide { language in
            let photo = try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture())
            let arabic = language == "ar"
            return NotificationBannerView(title: arabic ? "رحلة إلى إلبروس" : "Book club",
                                          body: arabic ? "زيد: خذوني معكم!" : "Zaid: Take me too!",
                                          tile: .group(initials: arabic ? "ر" : "BC", tone: 2),
                                          photo: AirGroupPhoto.image(jpeg: photo, digest: nil),
                                          hint: String(localized: "air_banner_hint"))
        }
    }

    // MARK: - Helpers

    static func direction(_ attribute: UISemanticContentAttribute) {
        TestViewDirection.views = attribute
        TestViewDirection.tables = attribute
        TestViewDirection.collections = attribute
    }

    /// The band `make` builds at the top of a conversation's ground, in English light and dark and in Arabic light.
    private func everySide(_ make: (String) throws -> NotificationBannerView) {
        for (language, style) in [("en", UIUserInterfaceStyle.light), ("en", .dark), ("ar", .light)] {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
            InAppBandSnapshotTest.direction(language == "ar" ? .forceRightToLeft : .forceLeftToRight)
            do {
                let screen = InAppBandSnapshotTest.screen(with: try make(language), style: style, windows: &windows)
                if language == "ar" {
                    screen.forceRightToLeft()
                    screen.setNeedsLayout()
                    screen.layoutIfNeeded()
                }
                FBSnapshotVerifyView(screen, identifier: "\(language)-\(style == .dark ? "dark" : "light")")
            }
            catch {
                XCTFail("the band did not show: \(error)")
            }
        }
    }

    /// The top of a conversation with the band where its window puts it, in a window of its own.
    static func screen(with band: NotificationBannerView, style: UIUserInterfaceStyle, windows: inout [UIWindow]) -> UIView {
        let controller = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 110))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        windows.append(window)
        let screen = controller.view!
        screen.frame = window.bounds
        screen.backgroundColor = KQColor.chatGround
        screen.addSubview(band)
        band.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            band.topAnchor.constraint(equalTo: screen.topAnchor, constant: KQSpace.x8),
            band.leadingAnchor.constraint(equalTo: screen.leadingAnchor, constant: KQSpace.x12),
            band.trailingAnchor.constraint(equalTo: screen.trailingAnchor, constant: -KQSpace.x12),
        ])
        screen.setNeedsLayout()
        screen.layoutIfNeeded()
        screen.layoutIfNeeded()
        return screen
    }
}
