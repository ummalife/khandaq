// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C08, the kit's requests page; on the phone the Requests filter of the chat list): a request with
 what they wrote, a member of a group who asks, and an invitation to a group, as the list stacks their cards, for a look
 beside the mockup. Light and dark in English left to right, light in Arabic right to left; at the scale of the
 simulator they run on.
 */
final class RequestCardSnapshotTest: SnapshotBaseTest {
    private var windows: [UIWindow] = []
    private var directionBefore: [UISemanticContentAttribute] = []
    private var languageBefore: Any?

    override func setUp() {
        super.setUp()
        ThemeAppearance.closeProfile()
        languageBefore = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        directionBefore = [TestViewDirection.views, TestViewDirection.tables, TestViewDirection.collections]
        RequestCardSnapshotTest.direction(.forceLeftToRight)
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

    func testTheRequestCards() {
        for (language, style) in [("en", UIUserInterfaceStyle.light), ("en", .dark), ("ar", .light)] {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
            RequestCardSnapshotTest.direction(language == "ar" ? .forceRightToLeft : .forceLeftToRight)
            let arabic = language == "ar"
            let requests = [
                AirRequest(id: "r1", publicKey: "6BF8A231" + String(repeating: "C0", count: 28),
                           message: arabic ? "السلام عليكم! أضفني إلى جهات الاتصال من فضلك." : "Peace be upon you! Please add me to your contacts.",
                           timeText: "8:55", date: 300),
                AirRequest(id: "r2", publicKey: "32CF180A" + String(repeating: "D1", count: 28), message: "", timeText: "8:41",
                           date: 200, kind: .member(name: arabic ? "سعيد" : "Said", group: arabic ? "رحلة إلى إلبروس" : "Trip to Elbrus")),
                AirRequest(id: "i1", publicKey: "9A0B77E2" + String(repeating: "E2", count: 28), message: "", timeText: "7:30",
                           date: 100, kind: .group(name: arabic ? "نادي الكتاب" : "Book club", inviter: arabic ? "أمينة" : "Amina",
                                                   inviterOnline: false)),
            ]
            let screen = cards(requests, style: style)
            if arabic {
                screen.forceRightToLeft()
                screen.setNeedsLayout()
                screen.layoutIfNeeded()
            }
            FBSnapshotVerifyView(screen, identifier: "\(language)-\(style == .dark ? "dark" : "light")")
        }
    }

    // MARK: - Helpers

    private static func direction(_ attribute: UISemanticContentAttribute) {
        TestViewDirection.views = attribute
        TestViewDirection.tables = attribute
        TestViewDirection.collections = attribute
    }

    /// The cards one under the other on the list's ground, each at the height the list gives it.
    private func cards(_ requests: [AirRequest], style: UIUserInterfaceStyle) -> UIView {
        let width: CGFloat = 390
        let controller = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 900))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        windows.append(window)
        let screen = controller.view!
        screen.frame = window.bounds
        screen.backgroundColor = KQColor.surface
        var top: CGFloat = 0
        for request in requests {
            let cell = AirRequestCell(style: .default, reuseIdentifier: AirRequestCell.reuseIdentifier)
            screen.addSubview(cell)
            cell.configure(with: request)
            let size = cell.contentView.systemLayoutSizeFitting(CGSize(width: width, height: 0),
                                                                withHorizontalFittingPriority: .required,
                                                                verticalFittingPriority: .fittingSizeLevel)
            cell.frame = CGRect(x: 0, y: top, width: width, height: ceil(size.height))
            cell.setNeedsLayout()
            cell.layoutIfNeeded()
            top += ceil(size.height)
        }
        screen.frame.size.height = top + KQSpace.x12
        screen.setNeedsLayout()
        screen.layoutIfNeeded()
        return screen
    }
}
