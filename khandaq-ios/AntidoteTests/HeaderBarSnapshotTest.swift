// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (TF 143033): the headers of a person's chat, of a group and of a member's private messages, pushed over the list
 as the app shows them, with the back button, the title and the buttons the bar draws as its own items (HeaderBarItemsTests),
 in the light, in the dark and from the right in an Arabic session.

 The pictures are of the navigation bar, recorded on a phone of 402 by 874 points (iPhone 17 Pro) with the bar the app
 asks for (UIDesignRequiresCompatibility); on a phone of another size the test is skipped. Task 19A: the line under the
 name says the person online, the group's counts and the member's status, with our own node online. KHANDAQ (iOS 27,
 19.12.2026): on iOS 27 the pictures are their own (perSystem, recorded on 27.2), the actions drawn on the bar.
 */
final class HeaderBarSnapshotTest: SnapshotBaseTest {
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
        // The line under the name follows our own node: the same in every run.
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        // Our own node back while the screens still have their submanagers, then the screens go.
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
    func testTheHeaderOfAPerson() {
        verifyHeader(identifier: "light") { try self.screens.openPersonChat(over: "Chats", style: .light, connection: .UDP) }
    }

    func testTheHeaderOfAPersonInTheDark() {
        verifyHeader(identifier: "dark") { try self.screens.openPersonChat(over: "Chats", style: .dark, connection: .UDP) }
    }

    func testTheHeaderOfAPersonFromTheRight() {
        speakArabic()
        verifyHeader(identifier: "right-to-left") { try self.screens.openPersonChat(over: "Chats", style: .light, connection: .UDP) }
    }

    func testTheHeaderOfAGroup() {
        verifyHeader(identifier: "light") { try self.screens.openGroup(over: "Chats", style: .light) }
    }

    func testTheHeaderOfAGroupInTheDark() {
        verifyHeader(identifier: "dark") { try self.screens.openGroup(over: "Chats", style: .dark) }
    }

    func testTheHeaderOfAGroupFromTheRight() {
        speakArabic()
        verifyHeader(identifier: "right-to-left") { try self.screens.openGroup(over: "Chats", style: .light) }
    }

    func testTheHeaderOfAMembersPrivateMessages() {
        verifyHeader(identifier: "light") { try self.screens.openMemberPrivate(over: "Book club", style: .light) }
    }

    func testTheHeaderOfAMembersPrivateMessagesInTheDark() {
        verifyHeader(identifier: "dark") { try self.screens.openMemberPrivate(over: "Book club", style: .dark) }
    }

    func testTheHeaderOfAMembersPrivateMessagesFromTheRight() {
        speakArabic()
        verifyHeader(identifier: "right-to-left") { try self.screens.openMemberPrivate(over: "Book club", style: .light) }
    }

    /// KHANDAQ (redesign v2, C06): a member online, drawn as a person online: the dot on the photo, the word of it in
    /// the live colour after the role in ink-2.
    func testTheHeaderOfAMemberOnline() {
        verifyHeader(identifier: "light") { try self.screens.openMemberPrivate(over: "Book club", style: .light, online: true) }
    }

    func testTheHeaderOfAMemberOnlineInTheDark() {
        verifyHeader(identifier: "dark") { try self.screens.openMemberPrivate(over: "Book club", style: .dark, online: true) }
    }

    func testTheHeaderOfAMemberOnlineFromTheRight() {
        speakArabic()
        verifyHeader(identifier: "right-to-left") {
            try self.screens.openMemberPrivate(over: "Book club", style: .light, online: true)
        }
    }

    // MARK: - Helpers

    /// The words, the digits and the direction of an Arabic session, before the screen is made (AirDigitsSnapshotTest).
    private func speakArabic() {
        changedLanguage = true
        AppLanguage.set("ar")
    }

    private func verifyHeader(identifier: String, file: StaticString = #filePath, line: UInt = #line,
                              _ open: () throws -> UIViewController) {
        let screen: UIViewController
        do {
            screen = try open()
        }
        catch {
            XCTFail("the screen did not open: \(error)", file: file, line: line)
            return
        }
        AppLanguage.applyDirection(to: screens.window)
        spin(0.6)
        guard let bar = screen.navigationController?.navigationBar else {
            XCTFail("the screen has no navigation bar", file: file, line: line)
            return
        }
        FBSnapshotVerifyView(bar, identifier: perSystem(identifier), file: file, line: line)
    }

    private func spin(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date(timeIntervalSinceNow: seconds))
    }
}
