// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C06, the kit's group header): the header of an invite-only group with members online, as the
 mockup draws it: the group's tile, its name, and the counts with who is online in the live colour and the members in the
 second ink; search, live video and live audio at the end. The navigation bar as the app shows it over the list, in the
 light, in the dark and from the right in an Arabic session.

 As HeaderBarSnapshotTest: recorded on a phone of 402 by 874 points (iPhone 17 Pro); on a phone of another size the test
 is skipped.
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

    /// The group opened over the list; then four members come, three of them online, as toxcore lists them.
    private func verifyHeader(identifier: String, style: UIUserInterfaceStyle, file: StaticString = #filePath, line: UInt = #line) {
        let groups = OCTSubmanagerGroupsMock()
        groups.onlinePeers[12] = [3, 4, 5]
        let screen: ChatGroupController
        do {
            screen = try screens.openGroup(groups: groups, over: "Chats", style: style)
            let realm = try XCTUnwrap(groups.realm, file: file, line: line)
            let peerClass = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self)
            realm.beginWriteTransaction()
            // Invite-only: the header says the members, then who is online.
            screen.chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.private.rawValue)
            for (peerId, name) in [(3, "Amina"), (4, "Omar"), (5, "Yusuf"), (6, "Zaid")] {
                let peer = peerClass.init()
                peer.chatUniqueIdentifier = "header-bar-group-12"
                peer.peerId = Int32(peerId)
                peer.peerName = name
                peer.peerPublicKeyHex = String(repeating: String(format: "%02X", peerId), count: 32)
                realm.add(peer)
            }
            try realm.commitWriteTransaction()
        }
        catch {
            XCTFail("the screen did not open: \(error)", file: file, line: line)
            return
        }
        NotificationCenter.default.post(name: .octGroupPeersUpdated, object: nil)
        AppLanguage.applyDirection(to: screens.window)
        spin(0.6)
        guard let bar = screen.navigationController?.navigationBar else {
            XCTFail("the screen has no navigation bar", file: file, line: line)
            return
        }
        let title = screen.navigationItem.leftBarButtonItems?.compactMap { $0.customView as? ChatPrivateTitleView }.first
        XCTAssertNotNil(title?.presenceLivePart, "nothing of \(title?.presence ?? "") is live", file: file, line: line)
        FBSnapshotVerifyView(bar, identifier: identifier, file: file, line: line)
    }

    private func spin(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date(timeIntervalSinceNow: seconds))
    }
}
