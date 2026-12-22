// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (redesign v2, shared): the kit's search field and its rule between rows (AirSearchField, AirRowHairline),
/// light, dark and right to left: on the page (a paper plate) with its hint and with words and the X, and on a card
/// (a field-fill plate) over three rows ruled between them, the last rule from the start of the words.
final class AirSearchFieldSnapshotTest: SnapshotBaseTest {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testTheSearchFieldAndTheRuleBetweenRows() {
        verifyView(screen(style: .light))
    }

    func testTheSearchFieldAndTheRuleBetweenRowsInTheDark() {
        FBSnapshotVerifyView(screen(style: .dark), identifier: "dark")
    }

    /// KHANDAQ (redesign v2, C02): the command line of the chat list, empty with Scan QR at its end and with words
    /// and the X, on the list's paper.
    func testTheCommandLineOfTheChatList() {
        verifyView(commandLines(style: .light))
        FBSnapshotVerifyView(commandLines(style: .dark), identifier: "dark")
    }

    /// KHANDAQ (redesign v2, C02; mockups list-light-state_empty, search-light-state_empty): the kit's empty states of
    /// the chat list: nobody yet, with New contact, and nothing found, with Show all chats; light and dark.
    func testTheEmptyStatesOfTheChatList() {
        FBSnapshotVerifyView(emptyStates(style: .light), identifier: "light")
        FBSnapshotVerifyView(emptyStates(style: .dark), identifier: "dark")
    }

    /// The same in Arabic, from the right: the words of the app's Arabic, the badge and the button in the middle.
    /// Not a throwing test: its name names the reference images.
    func testTheEmptyStatesOfTheChatListInArabic() {
        guard let arabic = Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)) else {
            XCTFail("the app has no ar.lproj")
            return
        }
        Bundle.setLanguageBundle(arabic)
        let view = emptyStates(style: .light)
        view.forceRightToLeft()
        view.setNeedsLayout()
        view.layoutIfNeeded()
        FBSnapshotVerifyView(view, identifier: "arabic")
    }

    /// Every empty state has the kit's badge with its glyph in the action colour, a heading for a title and the main
    /// button; the glyphs are Android's (d3ae030c2).
    func testEveryEmptyStateHasTheKitsBadgeAndGlyph() {
        let glyphs: [(AirEmptyState, String)] = [
            (.nothingYet, "messages-square"), (.noMatch, "search"), (.noRequests, "user-plus"), (.noTransit, "clock-3"),
            (.noFavorites, "heart"), (.noOnline, "users"), (.presenceUnknown(.connecting), "network"),
            // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.8): the glyph of the setting it speaks of.
            (.presenceHidden, "circle-dot"),
        ]
        for (state, glyph) in glyphs {
            XCTAssertEqual(ChatListController.emptyGlyph(for: state), glyph, "\(state)")
            XCTAssertNotNil(AirIcon.image(glyph), "no glyph \(glyph)")
        }
        let copy = ChatListController.emptyCopy(for: .noMatch)
        let view = AirEmptyView(title: copy.title, body: copy.body, action: copy.action, glyph: "search")
        view.frame = CGRect(x: 0, y: 0, width: 390, height: 500)
        view.layoutIfNeeded()
        XCTAssertEqual(view.badge.bounds.size, CGSize(width: KQSize.stateBadge, height: KQSize.stateBadge))
        XCTAssertEqual(view.badge.layer.cornerRadius, KQSize.stateBadge * KQRatio.avatarCorner, accuracy: 0.01)
        XCTAssertEqual(view.badge.backgroundColor, KQColor.selected)
        XCTAssertTrue(view.titleLabel.accessibilityTraits & UIAccessibilityTraitHeader != 0)
        XCTAssertEqual(view.titleLabel.text, String(localized: "air_empty_no_match_title"))
        XCTAssertEqual(view.button.accessibilityLabel, String(localized: "air_empty_show_all"))
        XCTAssertEqual(view.button.backgroundColor, KQColor.accent, "the main button is not the action colour")
    }

    private func emptyStates(style: UIUserInterfaceStyle) -> UIView {
        let controller = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 760))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        self.window = window
        let screen: UIView = controller.view
        screen.frame = window.bounds
        screen.backgroundColor = KQColor.surface
        let views = [AirEmptyState.nothingYet, .noMatch].map { state -> UIView in
            let copy = ChatListController.emptyCopy(for: state)
            return AirEmptyView(title: copy.title, body: copy.body, action: copy.action,
                                glyph: ChatListController.emptyGlyph(for: state))
        }
        let column = AirKit.column(views, spacing: 0)
        screen.addSubview(column)
        column.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview()
        }
        screen.setNeedsLayout()
        screen.layoutIfNeeded()
        return screen
    }

    private func commandLines(style: UIUserInterfaceStyle) -> UIView {
        let controller = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 140))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        self.window = window
        let screen: UIView = controller.view
        screen.frame = window.bounds
        screen.backgroundColor = KQColor.surface
        let empty = AirCommandField()
        empty.onScan = {}
        let typed = AirCommandField()
        typed.onScan = {}
        let column = AirKit.column([empty, typed], spacing: KQSpace.x12)
        screen.addSubview(column)
        column.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x16)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x16)
        }
        screen.setNeedsLayout()
        screen.layoutIfNeeded()
        typed.text = "Amina"
        screen.layoutIfNeeded()
        return screen
    }

    /// A page the width of a phone in a window of its own, so the theme reaches every view as it does in the app.
    private func screen(style: UIUserInterfaceStyle) -> UIView {
        let controller = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 400))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        self.window = window
        let screen: UIView = controller.view
        screen.frame = window.bounds
        screen.backgroundColor = KQColor.bg

        let empty = AirSearchField(placeholder: "Search members")
        let typed = AirSearchField(placeholder: "Search members")
        let inCard = AirSearchField(placeholder: "Find a chat or paste an ID")
        let rows = ["Amina", "Yusuf", "Bilal"].enumerated().map { index, name -> UIView in
            let row = UIView()
            let label = AirKit.label(.body)
            label.text = name
            row.addSubview(label)
            label.snp.makeConstraints {
                $0.leading.trailing.equalToSuperview().inset(KQSpacing.rowInline)
                $0.centerY.equalToSuperview()
            }
            row.snp.makeConstraints {
                $0.height.equalTo(KQSize.settingsRow)
            }
            AirRowHairline.rule(row, insetStart: index == 2 ? KQSpacing.rowInline : 0).show(at: index)
            return row
        }
        let fieldRoom = UIView()
        fieldRoom.addSubview(inCard)
        inCard.snp.makeConstraints {
            $0.edges.equalToSuperview().inset(KQSpace.x12)
        }
        let card = AirKit.card()
        let list = AirKit.column([fieldRoom] + rows, spacing: 0)
        card.addSubview(list)
        list.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        let column = AirKit.column([empty, typed, card], spacing: KQSpace.x16)
        screen.addSubview(column)
        column.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x16)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x16)
        }
        screen.setNeedsLayout()
        screen.layoutIfNeeded()
        typed.textField.text = "Amina"
        typed.textField.sendActions(for: .editingChanged)
        screen.layoutIfNeeded()
        return screen
    }
}
