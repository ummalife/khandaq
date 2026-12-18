// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C12): the bands of a request (the dashed tile of somebody not answered yet) and of an invitation (the
 tile of who invites) on the card of the in-app band, at the top of a conversation's ground. Light and dark in English
 left to right, light in Arabic right to left; at the scale of the simulator they run on.
 */
final class InAppBandKindsSnapshotTest: SnapshotBaseTest {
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

    func testTheBandOfARequest() {
        everySide { language in
            NotificationBannerView(title: String(localized: "notification_incoming_contact_request"),
                                   body: language == "ar" ? "مرحبًا، أنا يوسف من الدورة" : "Hello, it is Yusuf from the course",
                                   tile: .pending, photo: nil,
                                   hint: NotificationAction.openRequest(requestUniqueIdentifier: "r").bandHint)
        }
    }

    func testTheBandOfAnInvitation() {
        everySide { language in
            let arabic = language == "ar"
            let group = arabic ? "نادي الكتاب" : "Book club"
            return NotificationBannerView(title: arabic ? "أمينة صافينا" : "Amina Safina",
                                          body: String(localized: "notification_group_invite_format", NameDisplay.isolate(group)),
                                          tile: .person(initials: arabic ? "أص" : "AS", tone: 4), photo: nil,
                                          hint: NotificationAction.openGroupInvite(inviteIdentifier: "i").bandHint)
        }
    }

    // MARK: - Helpers

    /// The band `make` builds, in the words of the language drawn, in English light and dark and in Arabic light.
    private func everySide(_ make: (String) -> NotificationBannerView) {
        for (language, style) in [("en", UIUserInterfaceStyle.light), ("en", .dark), ("ar", .light)] {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
            InAppBandSnapshotTest.direction(language == "ar" ? .forceRightToLeft : .forceLeftToRight)
            let screen = InAppBandSnapshotTest.screen(with: make(language), style: style, windows: &windows)
            if language == "ar" {
                screen.forceRightToLeft()
                screen.setNeedsLayout()
                screen.layoutIfNeeded()
            }
            FBSnapshotVerifyView(screen, identifier: "\(language)-\(style == .dark ? "dark" : "light")")
        }
    }
}
