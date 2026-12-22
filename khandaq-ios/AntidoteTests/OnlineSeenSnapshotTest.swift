// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md sections 6 and 12.6 to 12.8): what "Who sees that I'm online" changes on
/// the screens, light, dark and in an Arabic session. Settings > Privacy with its row and note, and the page of its three
/// choices; the filter Online of the chat list under Nobody, which says why it is empty and opens Privacy; and, with
/// contacts who chose Nobody, the Contacts page, a group's members and New group: no dot, the approximate words in place
/// of their presence, and nothing said of what an invitation waits for.
///
/// The pictures of before are those of the same tests on the code of master (the commit "Before" of PRS-02's branch).
/// Not throwing tests: the name of a throwing test ends in "AndReturnError:", and its pictures would be named so (a
/// colon no checkout on Windows takes).
final class OnlineSeenSnapshotTest: CellSnapshotTest {
    /// Read receipts and Show that I'm typing, held as a new profile has them (on), whatever the simulator keeps.
    private static let privacyKeys = ["user-info/send-read-receipts", "user-info/send-typing-indicator"]
    /// The time of the pictures, which "seen 25 minutes ago" is counted from.
    private static let now: TimeInterval = 1_765_000_000

    private var windows: [UIWindow] = []
    private var directionBefore: [UISemanticContentAttribute] = []
    private var languageBefore: Any?
    private var privacyBefore: [Any?] = []
    private var networkBefore: AirNetworkState?
    private var settingBefore = OnlineSeenBy.everyone
    private var restoredBefore: TimeInterval = 0

    override func setUp() {
        super.setUp()
        // The theme of the system and the regular list, as before a profile opens (AirGroupScreensSnapshotTest).
        ThemeAppearance.closeProfile()
        directionBefore = [TestViewDirection.views, TestViewDirection.tables, TestViewDirection.collections,
                           TestViewDirection.bars]
        languageBefore = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        privacyBefore = OnlineSeenSnapshotTest.privacyKeys.map { UserDefaults.standard.object(forKey: $0) }
        for key in OnlineSeenSnapshotTest.privacyKeys {
            UserDefaults.standard.removeObject(forKey: key)
        }
        networkBefore = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
        settingBefore = OnlineSeenNow.setting
        restoredBefore = OnlineSeenNow.restoredAt
    }

    override func tearDown() {
        for window in windows {
            window.isHidden = true
        }
        windows = []
        restoreDirections()
        UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
        for (key, value) in zip(OnlineSeenSnapshotTest.privacyKeys, privacyBefore) {
            UserDefaults.standard.set(value, forKey: key)
        }
        if let network = networkBefore {
            AirSelfNetwork.update(network)
        }
        OnlineSeenNow.update(setting: settingBefore, restoredAt: restoredBefore)
        super.tearDown()
    }

    // MARK: - Settings > Privacy

    /// Privacy: Who sees that I'm online after Show that I'm typing, on a card of its own, Nobody chosen, and its note:
    /// what the setting cannot hide, and that it is mutual.
    func testWhoSeesThatImOnlineInPrivacy() {
        OnlineSeenNow.update(setting: .nobody, restoredAt: 0)
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyScreen(style: style, identifier: name(style)) {
                AirPrivacyController()
            }
        }
        inArabic {
            verifyScreen(style: .light, identifier: "arabic", rightToLeft: true) {
                AirPrivacyController()
            }
        }
    }

    /// The page the row opens: Everyone, My contacts and Nobody, Nobody held.
    func testThePageOfTheThreeChoices() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyScreen(style: style, identifier: name(style)) {
                AirOnlineSeenChoicesController(held: .nobody)
            }
        }
        inArabic {
            verifyScreen(style: .light, identifier: "arabic", rightToLeft: true) {
                AirOnlineSeenChoicesController(held: .nobody)
            }
        }
    }

    // MARK: - The chat list

    /// The filter Online under Nobody: no row, since nobody's presence shows to whom shows theirs to nobody (it is
    /// mutual), and the list says why, its button opening Privacy.
    func testTheFilterOnlineUnderNobody() {
        OnlineSeenNow.update(setting: .nobody, restoredAt: 0)
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyList(filterOnline(english: true), style: style, identifier: name(style))
        }
        inArabic {
            verifyList(filterOnline(english: false), style: .light, identifier: "arabic", rightToLeft: true)
        }
    }

    // MARK: - Contacts, a group's members, New group

    /// The Contacts page: Amina, linked now, and Omar, seen five days ago, chose Nobody: no dot, and the approximate
    /// words in the second ink; Yusuf, through a relay, and Khadija, seen an hour ago, show as they are.
    func testTheContactsPageWithContactsWhoChoseNobody() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyContacts(english: true, style: style, identifier: name(style))
        }
        inArabic {
            verifyContacts(english: false, style: .light, identifier: "arabic", rightToLeft: true)
        }
    }

    /// A group's members on their plate: Bilal, linked now, and Omar, seen five days ago, chose Nobody: no dot, the
    /// approximate words, and a place among those offline without a date; you, Amina online and Ibrahim seen 25 minutes
    /// ago as they are.
    func testTheMembersOfAGroupWithMembersWhoChoseNobody() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyMembers(english: true, style: style, identifier: name(style))
        }
        inArabic {
            verifyMembers(english: false, style: .light, identifier: "arabic", rightToLeft: true)
        }
    }

    /// New group, whom to invite: Kamil chose Nobody: his approximate words alone, not that his invitation waits until he
    /// is online, and no dot; Leila and Yusuf online and Musa offline as they are.
    func testNewGroupWithAContactWhoChoseNobody() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyNewGroup(english: true, style: style, identifier: name(style))
        }
        inArabic {
            verifyNewGroup(english: false, style: .light, identifier: "arabic", rightToLeft: true)
        }
    }

    // MARK: - What the pictures are of

    /// What the filter Online has of the chat list: Amina and Yusuf linked now, a group and Saved Messages. Under Nobody
    /// each person shows approximately, as AirListDataSource makes them (OnlineSeenNow.contact).
    private func filterOnline(english: Bool) -> AirSnapshot {
        let entries = [
            entry("p1", .direct, english ? "Amina Safina" : "أمينة صافينا", AirReach.direct.shownAs(approximately: true),
                  preview: english ? "See you at the gate" : "نلتقي عند البوابة", time: english ? "12:41" : "١٢:٤١", tone: 1),
            entry("p2", .direct, english ? "Yusuf Karimov" : "يوسف كريموف", AirReach.relay.shownAs(approximately: true),
                  preview: english ? "And the burner, if yours is in repair" : "والموقد إن كان موقدك في التصليح",
                  time: english ? "12:31" : "١٢:٣١", tone: 0),
            entry("g1", .group, english ? "Book club" : "نادي الكتاب", .group(online: 4),
                  preview: english ? "Take me with you!" : "خذوني معكم!", time: english ? "12:22" : "١٢:٢٢", tone: 2),
            entry("s", .saved, String(localized: "saved_messages_title"), .local,
                  preview: english ? "For Saturday: water 3 l, torch" : "للسبت: ماء ٣ لتر، مصباح", time: english ? "8:30" : "٨:٣٠",
                  tone: 0),
        ]
        return AirListBuilder.build(entries: entries, requests: [], filter: .online, query: "", ownNode: .direct,
                                    onlineSeenBy: OnlineSeenNow.setting)
    }

    private func entry(_ id: String, _ kind: AirEntry.Kind, _ title: String, _ reach: AirReach, preview: String,
                       time: String, tone: Int) -> AirEntry {
        return AirEntry(id: id, kind: kind, title: title, reach: reach, preview: preview, previewStyle: .message,
                        lastDelivery: nil, timeText: time, activity: 1, transitCount: 0, unreadCount: 0, isFavorite: false,
                        avatarData: nil, tone: tone)
    }

    private func verifyContacts(english: Bool, style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool = false,
                                file: StaticString = #filePath, line: UInt = #line) {
        let people: [(String, String, AirReach)] = [
            ("Amina Safina", "أمينة صافينا", AirReach.direct.shownAs(approximately: true)),
            ("Yusuf Karimov", "يوسف كريموف", .relay),
            ("Khadija Yunusova", "خديجة يونسوفا", .away(secondsAgo: 3_600)),
            ("Omar Khasanov", "عمر حسانوف", AirReach.away(secondsAgo: 5 * 86_400).shownAs(approximately: true)),
        ]
        let rows = people.enumerated().map { index, values -> UIView in
            let person = AirContactPerson(publicKey: "\(index)", name: english ? values.0 : values.1, reach: values.2,
                                          avatarData: nil, tone: index)
            return AirContactRow(person: person, photo: nil)
        }
        verifyColumn(rows, style: style, identifier: identifier, rightToLeft: rightToLeft, file: file, line: line)
    }

    private func verifyMembers(english: Bool, style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool = false,
                               file: StaticString = #filePath, line: UInt = #line) {
        let now = OnlineSeenSnapshotTest.now
        // Toxcore lists those online; this device keeps the others with when it last saw them.
        func member(_ peerId: UInt32, _ names: (String, String), _ key: String, _ role: OCTToxGroupRole, online: Bool,
                    seen: TimeInterval, isSelf: Bool = false, approximate: Bool = false) -> AirGroupMember {
            return AirGroupMember(peerId: peerId, name: english ? names.0 : names.1, publicKey: key, role: role,
                                  isOnline: online, lastSeen: seen, isSelf: isSelf, approximate: approximate)
        }
        let members = AirGroupRoster.sorted([
            member(0, ("Samir Valiev", "سمير ولييف"), "", .founder, online: true, seen: 0, isSelf: true),
            member(1, ("Amina Safina", "أمينة صافينا"), String(repeating: "A1", count: 32), .moderator, online: true, seen: 0),
            member(2, ("Bilal Haddad", "بلال حداد"), String(repeating: "B2", count: 32), .user, online: true, seen: 0,
                   approximate: true),
            member(AirGroupMember.unlistedPeerId, ("Ibrahim Gasanov", "إبراهيم حسنوف"), String(repeating: "C3", count: 32),
                   .user, online: false, seen: now - 25 * 60),
            member(AirGroupMember.unlistedPeerId, ("Omar Khasanov", "عمر حسانوف"), String(repeating: "D4", count: 32),
                   .user, online: false, seen: now - 5 * 86_400, approximate: true),
        ])
        let rows = members.map { member in
            AirGroupMemberRow(member: member, status: AirGroupRoster.statusLine(for: member, now: now),
                              presence: AirGroupRoster.presenceLine(for: member, now: now), opens: !member.isSelf)
        }
        let page = AirScrollController()
        show(page, size: CGSize(width: 390, height: 500), style: style)
        page.addSection(String(localized: "air_group_members"), rows: rows)
        if rightToLeft {
            page.view.forceRightToLeft()
        }
        settle(page.view)
        FBSnapshotVerifyView(page.view, identifier: identifier, file: file, line: line)
    }

    private func verifyNewGroup(english: Bool, style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool = false,
                                file: StaticString = #filePath, line: UInt = #line) {
        let candidates = [
            AirInviteCandidate(friendNumber: 1, publicKey: String(repeating: "A1", count: 32),
                               name: english ? "Leila Abbasova" : "ليلى عباسوفا", isOnline: true, isMember: false),
            // Offline now, which the list does not say of somebody who chose Nobody (12.6, rule 8).
            AirInviteCandidate(friendNumber: 2, publicKey: String(repeating: "B2", count: 32),
                               name: english ? "Kamil Akhmedov" : "كامل أحمدوف", isOnline: false, isMember: false,
                               approximate: .recently),
            AirInviteCandidate(friendNumber: 3, publicKey: String(repeating: "C3", count: 32),
                               name: english ? "Musa Aliev" : "موسى علييف", isOnline: false, isMember: false),
            AirInviteCandidate(friendNumber: 4, publicKey: String(repeating: "D4", count: 32),
                               name: english ? "Yusuf Karimov" : "يوسف كريموف", isOnline: true, isMember: false),
        ]
        let sheet = AirNewGroupController(candidates: candidates)
        show(sheet, size: CGSize(width: 390, height: 900), style: style)
        if rightToLeft {
            sheet.view.forceRightToLeft()
        }
        settle(sheet.view)
        FBSnapshotVerifyView(sheet.view, identifier: identifier, file: file, line: line)
    }

    // MARK: - Helpers

    /// The screen `make` makes, pushed in the app's navigation as Settings pushes it, in a window of a phone's size.
    /// What Blocked and Hidden in groups count is this simulator's own: the picture holds them at none.
    private func verifyScreen(style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool = false,
                              file: StaticString = #filePath, line: UInt = #line, _ make: () -> UIViewController) {
        let screen = make()
        let navigation = pushed(screen, style: style)
        show(navigation, size: CGSize(width: 390, height: 844), style: style)
        let counted = ["air.settings.privacy.blocked", "air.settings.privacy.hidden"]
        for row in views(under: screen.view).compactMap({ $0 as? AirSettingRow })
            where counted.contains(row.accessibilityIdentifier ?? "") {
            row.setValue(String(localized: "air_blocked_none"))
        }
        if rightToLeft {
            navigation.view.forceRightToLeft()
        }
        settle(navigation.view)
        FBSnapshotVerifyView(navigation.view, identifier: identifier, file: file, line: line)
    }

    /// What the list shows of `snapshot`: its rows one under the other, or its empty state, on the ground of the list in
    /// a window the width of a phone.
    private func verifyList(_ snapshot: AirSnapshot, style: UIUserInterfaceStyle, identifier: String,
                            rightToLeft: Bool = false, file: StaticString = #filePath, line: UInt = #line) {
        let width: CGFloat = 390
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 900))
        window.overrideUserInterfaceStyle = style
        let ground = UIView()
        ground.backgroundColor = KQColor.surface
        window.addSubview(ground)
        window.isHidden = false
        windows.append(window)
        var y: CGFloat = 0
        if let state = snapshot.emptyState {
            let copy = ChatListController.emptyCopy(for: state)
            let empty = AirEmptyView(title: copy.title, body: copy.body, action: copy.action,
                                     glyph: ChatListController.emptyGlyph(for: state))
            ground.addSubview(empty)
            if rightToLeft {
                empty.forceRightToLeft()
            }
            let size = empty.systemLayoutSizeFitting(CGSize(width: width, height: 0),
                                                     withHorizontalFittingPriority: .required,
                                                     verticalFittingPriority: .fittingSizeLevel)
            empty.frame = CGRect(x: 0, y: 0, width: width, height: ceil(size.height))
            empty.layoutIfNeeded()
            y = empty.frame.height
        }
        for section in snapshot.sections {
            for item in section.items {
                guard case .entry(let entry) = item else {
                    continue
                }
                let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
                ground.addSubview(cell)
                cell.configure(with: entry, photo: nil)
                if rightToLeft {
                    cell.forceRightToLeft()
                }
                layoutAsTheLogDoes(cell, width: width)
                cell.frame.origin.y = y
                y += cell.frame.height
            }
        }
        ground.frame = CGRect(x: 0, y: 0, width: width, height: y)
        ground.layoutIfNeeded()
        FBSnapshotVerifyView(ground, identifier: identifier, file: file, line: line)
    }

    /// `rows` one under the other on the ground of a page, in a window the width of a phone (a row lays itself out by
    /// its constraints, not by a frame).
    private func verifyColumn(_ rows: [UIView], style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool,
                              file: StaticString, line: UInt) {
        let width: CGFloat = 390
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 900))
        window.overrideUserInterfaceStyle = style
        let ground = UIView()
        ground.backgroundColor = KQColor.surface
        window.addSubview(ground)
        window.isHidden = false
        windows.append(window)
        let column = UIStackView(arrangedSubviews: rows)
        column.axis = .vertical
        column.translatesAutoresizingMaskIntoConstraints = false
        ground.addSubview(column)
        NSLayoutConstraint.activate([
            column.topAnchor.constraint(equalTo: ground.topAnchor),
            column.leadingAnchor.constraint(equalTo: ground.leadingAnchor),
            column.widthAnchor.constraint(equalToConstant: width),
        ])
        if rightToLeft {
            column.forceRightToLeft()
        }
        let size = column.systemLayoutSizeFitting(CGSize(width: width, height: 0),
                                                  withHorizontalFittingPriority: .required,
                                                  verticalFittingPriority: .fittingSizeLevel)
        ground.frame = CGRect(x: 0, y: 0, width: width, height: size.height)
        ground.layoutIfNeeded()
        FBSnapshotVerifyView(ground, identifier: identifier, file: file, line: line)
    }

    /// `body` in an Arabic session: the app's Arabic words and digits, every view from the right as it comes into a
    /// window; English and the directions of before again after it.
    private func inArabic(_ body: () -> Void) {
        guard let arabic = Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)),
              let english = Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)) else {
            XCTFail("the app has no ar.lproj or en.lproj")
            return
        }
        UserDefaults.standard.set("ar", forKey: AppLanguage.storageKey)
        Bundle.setLanguageBundle(arabic)
        TestViewDirection.views = .forceRightToLeft
        TestViewDirection.tables = .forceRightToLeft
        TestViewDirection.collections = .forceRightToLeft
        TestViewDirection.bars = .forceRightToLeft
        defer {
            restoreDirections()
            UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
            Bundle.setLanguageBundle(english)
        }
        body()
    }

    private func restoreDirections() {
        guard directionBefore.count == 4 else {
            return
        }
        TestViewDirection.views = directionBefore[0]
        TestViewDirection.tables = directionBefore[1]
        TestViewDirection.collections = directionBefore[2]
        TestViewDirection.bars = directionBefore[3]
    }

    private func name(_ style: UIUserInterfaceStyle) -> String {
        return style == .dark ? "dark" : "light"
    }

    private func show(_ controller: UIViewController, size: CGSize, style: UIUserInterfaceStyle) {
        let window = UIWindow(frame: CGRect(origin: .zero, size: size))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        controller.loadViewIfNeeded()
        controller.viewWillAppear(false)
        controller.view.frame = window.bounds
        settle(controller.view)
        windows.append(window)
    }

    /// `screen` pushed over a screen of its own in the app's navigation, its bar in the theme of `style`.
    private func pushed(_ screen: UIViewController, style: UIUserInterfaceStyle) -> UINavigationController {
        let navigation = KhandaqNavigationController(rootViewController: UIViewController())
        if let path = Bundle.main.path(forResource: style == .dark ? "dark-theme" : "default-theme", ofType: "yaml"),
           let yaml = try? String(contentsOfFile: path, encoding: .utf8), let theme = try? Theme(yamlString: yaml) {
            ThemeChrome.apply(to: navigation, theme: theme)
        }
        navigation.pushViewController(screen, animated: false)
        return navigation
    }

    /// A label that wraps settles on the second pass, as it does in the app on the next frame.
    private func settle(_ view: UIView) {
        view.setNeedsLayout()
        view.layoutIfNeeded()
        view.layoutIfNeeded()
    }

    private func views(under view: UIView) -> [UIView] {
        return view.subviews.flatMap { [$0] + views(under: $0) }
    }
}
