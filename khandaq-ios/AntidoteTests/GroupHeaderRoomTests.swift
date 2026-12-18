// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C06): the line under a group's name runs as far as the first button of the bar really stands
 (ChatPrivateTitleView.fitName, AirTitleRoom.spare), not only as far as the estimate reckoned from the screen's width, and
 where it still has no room the words before who is online give way (AirPresenceFit): on a phone of 402 points and on the
 narrowest one (320) the live part of "5 members, 3 online" stands whole, in English and in Russian (main 18.12). Since
 the kit's headers (the call or the live video and "⋯", no chevron) the names and the lines of the kit's chat and group
 stand whole on phones of 402 and 375 points.

 As HeaderBarSnapshotTest: on a phone of 402 by 874 points (iPhone 17 Pro); on a phone of another size the test is skipped.
 */
final class GroupHeaderRoomTests: XCTestCase {
    private let screens = HeaderScreens()
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var ownNode: AirNetworkState = .connecting

    override func setUpWithError() throws {
        try super.setUpWithError()
        try XCTSkipUnless(UIScreen.main.bounds.size == CGSize(width: 402, height: 874),
                          "the bar is measured on a phone of 402 by 874 points (iPhone 17 Pro)")
    }

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        AirSelfNetwork.update(ownNode)
        screens.close()
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testWhoIsOnlineStandsWholeOnAPhoneOf402() throws {
        for language in ["en", "ru"] {
            AppLanguage.set(language)
            let screen = try screens.openGroupWithMembersOnline(style: .light)
            let shown = try assertTheLivePartIsWhole(on: screen, language, width: 402)
            // Only what has no room gives way: the members keep their first letters on this phone.
            if let cut = shown.range(of: AirPresenceFit.ellipsis) {
                XCTAssertGreaterThanOrEqual(shown[..<cut.lowerBound].count, 4, "\(language): \(shown) gave way more than it had to")
            }
            screens.close()
        }
    }

    func testWhoIsOnlineStandsWholeOnTheNarrowestPhone() throws {
        for language in ["en", "ru"] {
            AppLanguage.set(language)
            let screen = try screens.openGroupWithMembersOnline(style: .light)
            let window = try XCTUnwrap(screens.window)
            window.frame = CGRect(x: 0, y: 0, width: 320, height: 568)
            window.layoutIfNeeded()
            screen.updateGroupTitleWidth()
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.4))
            screen.updateGroupTitleWidth()
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
            let title = try XCTUnwrap(titleView(of: screen))
            XCTAssertFalse(title.isCompact, "\(language): the bar of 320 shows the tile alone")
            let line = try assertTheLivePartIsWhole(on: screen, language, width: 320)
            XCTAssertNotEqual(line, title.presence, "\(language): the whole line stands on 320, nothing given way")
            screens.close()
        }
    }

    /// Redesign v2 (the kit's chat and group headers; owner 18.12: on iOS the person's name and the group's counts were
    /// cut): the name and the line under it, as the kit's mockups have them, have their whole room on phones of 402 and
    /// 375 points, in English and in Russian.
    func testTheKitsNamesAndLinesStandWholeOnPhonesOf402And375() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("the room is measured on the bar (UIBarButtonItem.frame(in:), iOS 17)")
        }
        if #available(iOS 27.0, *) {
            // iOS 27 stands the system's back button in a round plate of glass, whatever its item asks (18.12, KQ-dsg-ios27):
            // the title loses about 40 points (110 for the line on 375, 138 on 402). Until the app's own back button, a bar
            // item of ours without the plate (dsg-ios-header, the task of the flat back button for 1.4.44), the kit's names
            // stand cut there; the release runs on iOS 26.5, where they stand whole.
            let options = XCTExpectedFailure.Options()
            options.isStrict = false
            XCTExpectFailure("iOS 27: the system's back button in its glass plate takes the title's room (the task of the "
                             + "app's own flat back button)", options: options)
        }
        let cases: [(language: String, person: String, group: String)] = [("en", "Amina Safina", "Hike to Elbrus"),
                                                                          ("ru", "Амина Сафина", "Поход на Эльбрус")]
        for (language, person, group) in cases {
            AppLanguage.set(language)
            let away = AirPresenceLine.text(reach: .away(secondsAgo: 25 * 60), isTyping: false)
            let counts = AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: true).headerText
            for width in [402.0, 375.0] {
                for kind in ["person", "group"] {
                    let name = kind == "person" ? person : group
                    let line = kind == "person" ? away : counts
                    let screen: UIViewController = kind == "person"
                        ? try screens.openPersonChat(name: name, over: "Chats", style: .light)
                        : try screens.openGroup(name: name, over: "Chats", style: .light)
                    let window = try XCTUnwrap(screens.window)
                    window.frame = CGRect(x: 0, y: 0, width: width, height: 874)
                    window.layoutIfNeeded()
                    RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.6))
                    (screen as? ChatGroupController)?.updateGroupTitleWidth()
                    RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
                    let context = "\(language), a \(kind) at \(Int(width)) points"
                    let title = try XCTUnwrap(titleView(of: screen), context)
                    XCTAssertFalse(title.isCompact, "\(context): the tile alone")
                    let nameLabel = try XCTUnwrap(labels(in: title).first { $0.text == name }, "\(context): no name")
                    let presence = try presence(of: screen)
                    XCTAssertLessThanOrEqual(needed(name, font: nameLabel.font), title.maximumNameWidth + 0.5,
                                             "\(context): \(name) is cut in \(title.maximumNameWidth)")
                    XCTAssertLessThanOrEqual(needed(line, font: presence.font), title.maximumNameWidth + 0.5,
                                             "\(context): \(line) is cut in \(title.maximumNameWidth)")
                    XCTAssertNil(screen.navigationItem.overflowPresentationSource, "\(context): buttons in the menu behind \"⋯\"")
                    screens.close()
                }
            }
        }
    }

    // MARK: - Helpers

    /// The line shown ends with the live part, whole, and stands in the room of its label. Returns the line shown.
    @discardableResult
    private func assertTheLivePartIsWhole(on screen: UIViewController, _ language: String, width: CGFloat,
                                          file: StaticString = #filePath, line: UInt = #line) throws -> String {
        let title = try XCTUnwrap(titleView(of: screen), "the group has no title", file: file, line: line)
        XCTAssertEqual(title.presence, AirGroupReach(peerCount: 5, knownMembers: 5, online: 3, connected: true).headerText,
                       language, file: file, line: line)
        let live = try XCTUnwrap(title.presenceLivePart, "\(language): nothing is live", file: file, line: line)
        let label = try presence(of: screen)
        let shown = label.attributedText?.string ?? label.text ?? ""
        XCTAssertTrue(shown.hasSuffix(live), "\(language) at \(width): \(shown) has lost \(live)", file: file, line: line)
        // Where only the live part stands, it may shrink a little rather than be cut (AirPresenceFit.smallest).
        let smallest = shown == live && label.adjustsFontSizeToFitWidth ? label.minimumScaleFactor : 1
        XCTAssertLessThanOrEqual(needed(label) * smallest, label.bounds.width + 0.5,
                                 "\(language) at \(width): \(shown) is cut in \(label.bounds.width)", file: file, line: line)
        let colour = label.attributedText?.attribute(.foregroundColor, at: (shown as NSString).length - 1, effectiveRange: nil)
        XCTAssertEqual(colour as? UIColor, KQColor.live, "\(language) at \(width)", file: file, line: line)
        return shown
    }

    private func titleView(of screen: UIViewController) -> ChatPrivateTitleView? {
        return screen.navigationItem.leftBarButtonItems?.compactMap { $0.customView as? ChatPrivateTitleView }.first
    }

    private func presence(of screen: UIViewController) throws -> UILabel {
        let title = try XCTUnwrap(titleView(of: screen), "the group has no title")
        return try XCTUnwrap(labels(in: title).first { $0.accessibilityIdentifier == "air.chat.title.presence" },
                             "no line under the name")
    }

    /// The width the line of `line` takes on one line, at its font, not rounded up: the label takes the width of its
    /// text to the pixel, and with the kit's two buttons the Russian line on 320 had a label of 103.33 points for a text
    /// of a little more than 103, whole, which rounded up to 104 read as cut.
    private func needed(_ line: UILabel) -> CGFloat {
        let text = (line.attributedText?.string ?? line.text ?? "") as NSString
        return text.size(withAttributes: [NSAttributedStringKey.font: line.font as Any]).width
    }

    /// The room `text` needs at `font`, rounded up to a point as AirPresenceFit reckons it.
    private func needed(_ text: String, font: UIFont) -> CGFloat {
        return ceil((text as NSString).size(withAttributes: [NSAttributedStringKey.font: font]).width)
    }

    private func labels(in root: UIView) -> [UILabel] {
        return root.subviews.flatMap { ([$0 as? UILabel].compactMap { $0 }) + labels(in: $0) }
    }
}

extension HeaderScreens {
    /// An invite-only group over the list, then four members come, three of them online, as toxcore lists them: the
    /// header says "5 members, 3 online" (GroupHeaderSnapshotTest, GroupHeaderRoomTests).
    func openGroupWithMembersOnline(style: UIUserInterfaceStyle) throws -> ChatGroupController {
        let groups = OCTSubmanagerGroupsMock()
        groups.onlinePeers[12] = [3, 4, 5]
        let screen = try openGroup(groups: groups, over: "Chats", style: style)
        let realm = try XCTUnwrap(groups.realm)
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
        NotificationCenter.default.post(name: .octGroupPeersUpdated, object: nil)
        AppLanguage.applyDirection(to: window)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.6))
        return screen
    }
}
