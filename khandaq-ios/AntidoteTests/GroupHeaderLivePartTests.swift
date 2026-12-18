// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C06, the kit's group header; Android AirGroupPanel.liveStart): the part of a group's counts said in
 the live colour is who is online now: the whole line of a public group with somebody online, the part after the members
 and their comma of an invite-only one, in every language the app offers; nothing of a line that says nobody is.
 */
final class GroupHeaderLivePartTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testWhoIsOnlineIsTheLivePart() {
        XCTAssertEqual(AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: true).headerLivePart, "4 online")
        XCTAssertEqual(AirGroupReach(peerCount: 128, knownMembers: 128, online: 37, connected: true).headerLivePart, "37 online")
        let open = AirGroupReach(peerCount: 60, knownMembers: 0, online: 52, connected: true, isPublic: true)
        XCTAssertEqual(open.headerLivePart, open.headerText, "a public group's line is who is online, all of it")

        AppLanguage.set("ru")
        XCTAssertEqual(AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: true).headerLivePart, "4 в сети")
    }

    func testALineThatSaysNobodyIsOnlineHasNoLivePart() {
        let lines: [AirGroupReach] = [
            AirGroupReach(peerCount: 9, knownMembers: 9, online: 0, connected: true),
            AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: false),
            AirGroupReach(peerCount: 52, knownMembers: 0, online: 0, connected: true, isPublic: true),
            AirGroupReach(peerCount: 52, knownMembers: 0, online: 7, connected: false, isPublic: true),
            AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: true, ownNode: .offline),
            AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: true, ownNode: .connecting),
        ]
        for reach in lines {
            XCTAssertNil(reach.headerLivePart, reach.headerText)
        }
    }

    /// AirPresenceFit: the whole line where it has room; else the words before the live part give way at their end and
    /// keep their comma; the live part alone where not even a letter before it fits.
    func testTheWordsBeforeWhoIsOnlineGiveWayAndItStaysWhole() {
        let font = KQFont.font(.caption)
        func width(_ text: String) -> CGFloat {
            return ceil((text as NSString).size(withAttributes: [NSAttributedStringKey.font: font]).width)
        }
        for (line, live) in [("5 members, 3 online", "3 online"), ("5 участников, 3 в сети", "3 в сети")] {
            let whole = AirPresenceFit.fitted(line, livePart: live, font: font, width: width(line))
            XCTAssertEqual(whole.text, line)
            XCTAssertEqual((whole.text as NSString).substring(with: whole.live), live)

            let room = width(line) - 12
            let cut = AirPresenceFit.fitted(line, livePart: live, font: font, width: room)
            XCTAssertTrue(cut.text.hasSuffix(AirPresenceFit.ellipsis + ", " + live), cut.text)
            XCTAssertTrue(cut.text.hasPrefix("5 "), cut.text)
            XCTAssertLessThanOrEqual(width(cut.text), room)
            XCTAssertEqual((cut.text as NSString).substring(with: cut.live), live)

            let narrow = AirPresenceFit.fitted(line, livePart: live, font: font, width: width(live) + 2)
            XCTAssertEqual(narrow.text, live, "the live part does not stand alone where only it fits")
            XCTAssertEqual(narrow.live, NSRange(location: 0, length: (live as NSString).length))
        }
        // A live part that does not end the line is left to the label's own cut.
        let member = AirPresenceFit.fitted("online, founder", livePart: "online", font: font, width: 10)
        XCTAssertEqual(member.text, "online, founder")
    }

    func testEveryLanguageSaysWhoIsOnlineAfterTheMembers() {
        let reach = AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: true)
        for language in AppLanguageList.offered {
            AppLanguage.set(language)
            let line = reach.headerText
            let members = String(localized: "air_group_members_count", 9)
            guard let live = reach.headerLivePart else {
                XCTFail("\(language): nothing of \(line) is live")
                continue
            }
            XCTAssertTrue(line.hasSuffix(live), "\(language): \(live) does not end \(line)")
            XCTAssertFalse(live.contains(members), "\(language): the members are live in \(line)")
            XCTAssertFalse(live.hasPrefix(" ") || live.hasPrefix(",") || live.hasPrefix("\u{060C}"),
                           "\(language): the comma is live in \(line)")
        }
    }
}
