// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C06, the kit's group header): the header of an invite-only group with members online, as the
 mockup draws it: the group's tile, its name, and the counts with who is online in the live colour and the members in the
 second ink; the live video and "⋯" at the end (Search and the live audio in it), no chevron after the name. The
 navigation bar as the app shows it over the list, in the light, in the dark and from the right in an Arabic session.

 As HeaderBarSnapshotTest: recorded on a phone of 402 by 874 points (iPhone 17 Pro); on a phone of another size the test
 is skipped. On iOS 27 the pictures are their own (perSystem, recorded on 27.2).
 */
final class GroupHeaderSnapshotTest: SnapshotBaseTest {
    private let screens = HeaderScreens()
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var changedLanguage = false
    private var ownNode: AirNetworkState = .connecting

    override func setUpWithError() throws {
        try super.setUpWithError()
        try XCTSkipUnless(UIScreen.main.bounds.size == CGSize(width: 402, height: 874),
                          "the pictures are of a phone of 402 by 874 points (iPhone 17 Pro)")
    }

    override func setUp() {
        super.setUp()
        // The bar is drawn by the system: only the drawing of the hierarchy has it.
        usesDrawViewHierarchyInRect = true
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        // Who is online is known only while our own node is.
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        AirSelfNetwork.update(ownNode)
        screens.close()
        if changedLanguage {
            UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
            UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
            AppLanguage.applyAtLaunch()
        }
        super.tearDown()
    }

    // Not throwing: the name of a throwing test ends in "AndReturnError:", and its pictures would be named so.
    func testTheHeaderOfAGroupWithMembersOnline() {
        verifyHeader(identifier: "light", style: .light)
    }

    func testTheHeaderOfAGroupWithMembersOnlineInTheDark() {
        verifyHeader(identifier: "dark", style: .dark)
    }

    func testTheHeaderOfAGroupWithMembersOnlineFromTheRight() {
        changedLanguage = true
        AppLanguage.set("ar")
        verifyHeader(identifier: "right-to-left", style: .light)
    }

    // MARK: - Helpers

    /// The group opened over the list; then four members come, three of them online (HeaderScreens.openGroupWithMembersOnline).
    private func verifyHeader(identifier: String, style: UIUserInterfaceStyle, file: StaticString = #filePath, line: UInt = #line) {
        let screen: ChatGroupController
        do {
            screen = try screens.openGroupWithMembersOnline(style: style)
        }
        catch {
            XCTFail("the screen did not open: \(error)", file: file, line: line)
            return
        }
        guard let bar = screen.navigationController?.navigationBar else {
            XCTFail("the screen has no navigation bar", file: file, line: line)
            return
        }
        let title = screen.navigationItem.leftBarButtonItems?.compactMap { $0.customView as? ChatPrivateTitleView }.first
        XCTAssertNotNil(title?.presenceLivePart, "nothing of \(title?.presence ?? "") is live", file: file, line: line)
        // The window takes the direction of the language as the app's windows do (HeaderBarSnapshotTest).
        AppLanguage.applyDirection(to: screens.window)
        bar.layoutIfNeeded()
        FBSnapshotVerifyView(bar, identifier: perSystem(identifier), file: file, line: line)
    }
}
