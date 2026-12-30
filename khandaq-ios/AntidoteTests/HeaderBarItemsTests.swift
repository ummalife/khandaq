// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (TF 143033): every item of the navigation bars can stand in the menu behind "⋯" that a bar of iOS 26 and later
 makes of the items it has no room for. Such a menu shows an item by its title and image and runs its action; it cannot
 show a custom view. The buttons of the headers were custom views, and on a phone that draws the iOS 26 bar the header
 of a group read "search, ⋯", and the "⋯" did nothing.

 Each button-like item is the bar's own: no custom view, a title, an image and an action that does what the button
 does, or a menu of its own ("⋯" of a conversation's header, redesign v2). The titles of the conversations keep their
 view (the tile and the name, no chevron since the kit's header) and stand in such a menu as their menu representation:
 the name with a picture, which opens the dossier as a tap on the title does, or which is dimmed where there is no
 dossier. Live audio and video and the calls are not pressed here: they would ask for the microphone and the camera;
 their actions are checked to be there.
 */
final class HeaderBarItemsTests: XCTestCase {
    private let screens = HeaderScreens()
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var changedLanguage = false

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
    }

    override func tearDown() {
        screens.close()
        if changedLanguage {
            UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
            UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
            AppLanguage.applyAtLaunch()
        }
        super.tearDown()
    }

    /// The language of a side picked as a pick turns the app, before the screen is made: Arabic right to left,
    /// English left to right. The views take the direction as they come into the window (the bar's own items and the
    /// actions drawn on it follow it), the window after the screen (turnAsTheLanguage). The window's direction alone
    /// does not lay the views out (AppLanguage.apply). KHANDAQ (20.12.2026, p.7 of main): left to right was the
    /// language of the moment, and in a process started in Arabic (xcodebuild -testLanguage ar) the screens of "left to
    /// right" were Arabic (window ihqa, 20.12.2026).
    private func speak(rightToLeft: Bool) {
        changedLanguage = true
        AppLanguage.set(rightToLeft ? "ar" : "en")
    }

    /// The window of the screen made after speak(rightToLeft:) takes the direction of the language.
    private func turnAsTheLanguage() {
        AppLanguage.applyDirection(to: screens.window)
    }

    // MARK: - A person's chat

    /// Redesign v2 (the kit's chat header, as Android's W1): the call and "⋯" at the trailing edge; Search and the video
    /// call in "⋯", which says "More" to VoiceOver.
    func testEveryItemOfTheHeaderOfAPersonStandsInTheMenuOfTheBar() throws {
        let screen = try screens.openPersonChat()
        settle(0.3)
        let items = screen.navigationItem.headerActions
        XCTAssertEqual(items.map { $0.accessibilityIdentifier ?? "?" }, ["air.chat.more", "air.chat.call"],
                       "\"⋯\" at the trailing edge, the call next to it")
        for item in items {
            assertStandsInAMenu(item, "the button \(item.accessibilityIdentifier ?? "?") of a person's header")
        }
        XCTAssertEqual(items[0].accessibilityLabel, String(localized: "air_you_more"), "\"⋯\" has no name for VoiceOver")
        let entries = screen.headerMoreEntries().compactMap { $0 as? UIAction }
        XCTAssertEqual(entries.map { $0.accessibilityIdentifier ?? "?" }, ["air.chat.search", "air.chat.video"],
                       "\"⋯\" offers Search and the video call")
        XCTAssertEqual(entries.map { $0.title }, [String(localized: "air_chat_search"), String(localized: "air_chat_video")])
        for entry in entries {
            XCTAssertNotNil(entry.image, "\(entry.title) stands in \"⋯\" without its glyph")
            XCTAssertFalse(entry.attributes.contains(.disabled), "\(entry.title) is dimmed while its button is enabled")
        }
        XCTAssertTrue(run(entries[0]), "the menu cannot run Search")
        XCTAssertNotNil(screen.navigationItem.searchController, "the search did not open")
        settle(0.3)

        let title = try titleView(of: screen)
        XCTAssertEqual(title.name, "Amina")
        let open = try XCTUnwrap(titleAction(of: screen), "the title of a person's chat has nothing to show in the menu")
        XCTAssertEqual(open.title, "Amina")
        XCTAssertNotNil(open.image, "the title stands in the menu without a picture")
        XCTAssertFalse(open.attributes.contains(.disabled), "the title of a person's chat opens the dossier")
        screen.navigationItem.searchController?.isActive = false
        settle(0.2)
        XCTAssertTrue(run(open), "the menu cannot run the title's action")
        XCTAssertTrue(title.isExpanded, "the title in the menu did not open the dossier")
    }

    /// KHANDAQ (redesign v2, C09; Android 73e5da23e): Saved Messages say where they are kept under their name, in the
    /// presence line's place, and VoiceOver hears it with the name; no dossier, no calls (Files and Search stay).
    func testSavedMessagesSayWhereTheyAreKeptUnderTheirName() throws {
        let screen = try screens.openSavedMessages()
        settle(0.3)
        let title = try titleView(of: screen)
        XCTAssertEqual(title.name, String(localized: "saved_messages_title"))
        XCTAssertEqual(title.presence, String(localized: "air_hint_saved"))
        XCTAssertEqual(title.accessibilityValue, String(localized: "air_hint_saved"))
        XCTAssertFalse(title.opensDossier, "Saved Messages have a dossier")
        XCTAssertNotNil(label(in: title, text: String(localized: "air_hint_saved")), "the line is not drawn")
        let items = screen.navigationItem.headerActions.compactMap { $0.accessibilityIdentifier }
        XCTAssertEqual(items, ["air.chat.files", "air.chat.search"])
    }

    /// The glyphs take the colour of their items: grey at rest, the colour of a state (live media on, a video coming
    /// in) when the item has one; the global tint of the app's buttons does not reach the bar's own buttons.
    func testTheGlyphsOfAHeaderTakeTheColourOfTheirItems() throws {
        let screen = try screens.openPersonChat(over: "Chats", style: .dark)
        settle(0.3)
        let bar = try XCTUnwrap(screen.navigationController?.navigationBar)
        let items = screen.navigationItem.headerActions
        let title = try titleView(of: screen)
        // KHANDAQ (20.12.2026, p.7 of main): the buttons stand in the trailing half of the bar, its right half left to
        // right and its left half right to left (a process started in Arabic; window ihpa, 20.12.2026).
        let trailingIsRight = bar.effectiveUserInterfaceLayoutDirection == .leftToRight
        func glyphs() -> [UIImageView] {
            var found: [UIImageView] = []
            func walk(_ view: UIView) {
                // The buttons' glyphs, not the glyphs of the title (its tile, the timer of auto-delete).
                if let glyph = view as? UIImageView, glyph.image?.renderingMode == .alwaysTemplate, !glyph.isDescendant(of: title),
                   (glyph.convert(glyph.bounds, to: bar).midX > bar.bounds.midX) == trailingIsRight {
                    found.append(glyph)
                }
                view.subviews.forEach(walk)
            }
            walk(bar)
            return found
        }
        func colour(_ color: UIColor, of view: UIView) -> UIColor {
            return color.resolvedColor(with: view.traitCollection)
        }
        XCTAssertEqual(glyphs().count, items.count, "a glyph for each button")
        for glyph in glyphs() {
            XCTAssertEqual(colour(glyph.tintColor, of: glyph), colour(KQColor.ink2, of: glyph), "a glyph at rest is not grey")
        }
        items.forEach { $0.tintColor = KQColor.live }
        bar.layoutIfNeeded()
        for glyph in glyphs() {
            XCTAssertEqual(colour(glyph.tintColor, of: glyph), colour(KQColor.live, of: glyph), "a glyph does not take the colour of its item")
        }
    }

    // MARK: - A group

    /// Redesign v2 (the kit's group header): the live video and "⋯" at the trailing edge; Search and the live audio in
    /// "⋯" (main 18.12: the counts under the name keep their room).
    func testEveryItemOfTheHeaderOfAGroupStandsInTheMenuOfTheBar() throws {
        let delegate = GroupScreenRecorder()
        let screen = try screens.openGroup(delegate: delegate)
        settle(0.3)
        let items = screen.navigationItem.headerActions
        XCTAssertEqual(items.map { $0.accessibilityIdentifier ?? "?" }, ["air.group.more", "air.group.liveVideo"],
                       "\"⋯\" at the trailing edge, the live video next to it")
        for item in items {
            assertStandsInAMenu(item, "the button \(item.accessibilityIdentifier ?? "?") of a group's header")
        }
        XCTAssertEqual(items[0].accessibilityLabel, String(localized: "air_you_more"), "\"⋯\" has no name for VoiceOver")
        let entries = screen.groupMoreEntries().compactMap { $0 as? UIAction }
        XCTAssertEqual(entries.map { $0.accessibilityIdentifier ?? "?" }, ["air.group.search", "air.group.liveAudio"],
                       "\"⋯\" offers Search and the live audio")
        XCTAssertEqual(entries.map { $0.title }, [String(localized: "air_chat_search"), String(localized: "group_live_audio_toggle")])
        XCTAssertEqual(entries.map { $0.state }, [.off, .off], "the live audio is checked while it is off")
        XCTAssertTrue(run(entries[0]), "the menu cannot run Search")
        XCTAssertNotNil(screen.navigationItem.searchController, "the search did not open")
        settle(0.3)

        let open = try XCTUnwrap(titleAction(of: screen), "the title of a group has nothing to show in the menu")
        XCTAssertEqual(open.title, "Book club")
        XCTAssertNotNil(open.image, "the title stands in the menu without a picture")
        XCTAssertFalse(open.attributes.contains(.disabled), "the title of a group opens its dossier")
        XCTAssertTrue(run(open), "the menu cannot run the title's action")
        XCTAssertEqual(delegate.dossierRequests, 1, "the title in the menu did not open the group's dossier")
    }

    /// The live video item says its state in the menu as it does to VoiceOver.
    func testTheLiveVideoItemOfAGroupNamesItsStateInTheMenu() throws {
        let groups = OCTSubmanagerGroupsMock()
        let screen = try screens.openGroup(delegate: GroupScreenRecorder(), groups: groups)
        settle(0.3)
        let video = try XCTUnwrap(screen.navigationItem.headerActions.first { $0.accessibilityIdentifier == "air.group.liveVideo" })
        XCTAssertEqual(video.title, String(localized: "group_live_video_toggle"))
        XCTAssertEqual(video.accessibilityLabel, video.title)
    }

    /// Redesign v2 (the kit's headers): "⋯" is made when it opens, so each entry says what its button says then: dimmed
    /// while the button is disabled, checked while it is on, its identifier kept for the walks, and choosing it does what
    /// a press of the button did.
    func testAnEntryOfMoreSaysWhatItsButtonSaysAndDoesWhatItDid() throws {
        let target = PressRecorder()
        let item = AirBarItem.make(icon: "video", label: "Video call", identifier: "air.test.video", target: target,
                                   action: #selector(PressRecorder.pressed))
        let enabled = AirBarItem.menuAction(for: item)
        XCTAssertEqual(enabled.title, "Video call")
        XCTAssertNotNil(enabled.image)
        XCTAssertEqual(enabled.accessibilityIdentifier, "air.test.video")
        XCTAssertFalse(enabled.attributes.contains(.disabled))
        XCTAssertEqual(enabled.state, .off)
        XCTAssertTrue(run(enabled), "the menu cannot run the entry")
        XCTAssertEqual(target.presses, 1, "the entry did not do what the button does")

        item.isEnabled = false
        let dimmed = AirBarItem.menuAction(for: item, isOn: true)
        XCTAssertTrue(dimmed.attributes.contains(.disabled), "the entry of a disabled button is not dimmed")
        XCTAssertEqual(dimmed.state, .on, "the entry of a button that is on is not checked")

        var built = 0
        let more = AirBarItem.more(identifier: "air.test.more") {
            built += 1
            return [AirBarItem.menuAction(for: item)]
        }
        XCTAssertEqual(more.accessibilityIdentifier, "air.test.more")
        XCTAssertEqual(more.title, String(localized: "air_you_more"))
        XCTAssertNotNil(more.image)
        XCTAssertNil(more.action, "\"⋯\" acts instead of opening its menu")
        XCTAssertTrue(more.menu?.children.first is UIDeferredMenuElement, "\"⋯\" is not made when it opens")
        XCTAssertEqual(built, 0, "\"⋯\" was made before it opened")
    }

    /// Redesign v2 (the kit's headers): no chevron after the name of a person or a group; the name and the line under it
    /// end the title, and a tap on it still opens the dossier.
    func testNoChevronFollowsTheName() throws {
        for kind in ["person", "group"] {
            let delegate = GroupScreenRecorder()
            let screen: UIViewController = kind == "person" ? try screens.openPersonChat(over: "Chats")
                                                            : try screens.openGroup(delegate: delegate, over: "Chats")
            settle(0.4)
            let title = try titleView(of: screen)
            XCTAssertTrue(title.opensDossier, kind)
            let column = try XCTUnwrap(label(in: title, text: title.name)?.superview, "\(kind): no name")
            let frame = column.convert(column.bounds, to: title)
            // KHANDAQ (20.12.2026, p.7 of main): after the name is at its right left to right and at its left right to
            // left (a process started in Arabic; window ihpa, 20.12.2026).
            let leftToRight = title.effectiveUserInterfaceLayoutDirection == .leftToRight
            let room = leftToRight ? title.bounds.width - frame.maxX : frame.minX
            XCTAssertEqual(room, KQSpace.x4, accuracy: 0.5, "\(kind): something stands after the name")
            let glyphs = imageViews(in: title).filter {
                let place = $0.convert($0.bounds, to: title)
                return !$0.isHidden && $0.alpha > 0 && $0.window != nil
                    && (leftToRight ? place.minX >= frame.minX : place.maxX <= frame.maxX)
            }
            XCTAssertTrue(glyphs.isEmpty, "\(kind): a glyph next to the name")
            title.sendActions(for: .touchUpInside)
            settle(0.6)
            if kind == "person" {
                XCTAssertTrue(title.isExpanded, "a tap on the name of a person no longer opens the dossier")
            }
            else {
                XCTAssertEqual(delegate.dossierRequests, 1, "a tap on the name of a group no longer opens the dossier")
            }
            screens.close()
        }
    }

    /// KHANDAQ (iOS 27, 19.12.2026; as on Android): the arrow, the photo and the name of a conversation are one item: the
    /// title draws the way back (no back item of the stack beside it), at its start before the photo; VoiceOver hears two
    /// elements, "Back" (with the identifier the UI walks tap) and the name, which opens the dossier where there is one;
    /// the arrow takes the stack back and the swipe back goes on.
    func testTheTitleOfAConversationDrawsTheWayBack() throws {
        for kind in ["person", "group", "member"] {
            let screen: UIViewController
            switch kind {
                case "person":
                    screen = try screens.openPersonChat(over: "Chats")
                case "group":
                    screen = try screens.openGroup(over: "Chats")
                default:
                    screen = try screens.openMemberPrivate(over: "Book club")
            }
            settle(0.4)
            let navigation = try XCTUnwrap(screen.navigationController)
            let title = try titleView(of: screen)
            XCTAssertTrue(title.showsBack, "\(kind): the title has no way back")
            XCTAssertEqual(screen.navigationItem.leftBarButtonItems?.count, 1, "\(kind): a second way back beside the title")
            XCTAssertFalse(title.isAccessibilityElement, kind)
            let elements = title.accessibilityElements ?? []
            XCTAssertEqual(elements.count, 2, "\(kind): VoiceOver does not hear the way back and the name apart")
            let back = try XCTUnwrap(elements.first as? UIButton, kind)
            XCTAssertEqual(back.accessibilityLabel, String(localized: "air_back"), kind)
            XCTAssertEqual(back.accessibilityIdentifier, "BackButton", kind)
            // KHANDAQ (20.12.2026, p.7 of main): the start is the left left to right and the right right to left, and
            // the name follows the arrow (a process started in Arabic; window ihr2, 20.12.2026).
            let leftToRight = title.effectiveUserInterfaceLayoutDirection == .leftToRight
            func fromStart(_ frame: CGRect) -> CGFloat {
                return leftToRight ? frame.minX : title.bounds.width - frame.maxX
            }
            XCTAssertEqual(fromStart(back.convert(back.bounds, to: title)), 0, accuracy: 0.5,
                           "\(kind): the arrow is not at the start")
            let name = try XCTUnwrap(elements.last as? UIAccessibilityElement, kind)
            XCTAssertEqual(name.accessibilityLabel, title.name, kind)
            XCTAssertEqual(name.accessibilityIdentifier, "air.chat.title", kind)
            XCTAssertEqual(fromStart(name.accessibilityFrameInContainerSpace), ChatPrivateTitleView.backWidth,
                           accuracy: 0.5, kind)
            if let swipe = navigation.interactivePopGestureRecognizer {
                XCTAssertEqual(swipe.delegate?.gestureRecognizerShouldBegin?(swipe), true, "\(kind): no swipe back")
            }
            if kind == "person" {
                XCTAssertTrue(name.accessibilityActivate(), "the name does not open the dossier for VoiceOver")
                settle(0.6)
                XCTAssertTrue(title.isExpanded, "the name did not open the dossier")
                title.sendActions(for: .touchUpInside)
                settle(0.6)
            }
            if kind == "member" {
                XCTAssertFalse(name.accessibilityActivate(), "a member's name promises a dossier")
            }
            back.sendActions(for: .touchUpInside)
            let deadline = Date().addingTimeInterval(3)
            while (navigation.viewControllers.count > 1 || navigation.transitionCoordinator != nil) && Date() < deadline {
                settle(0.05)
            }
            XCTAssertEqual(navigation.viewControllers.count, 1, "\(kind): the arrow did not go back")
            screens.close()
        }
    }

    // MARK: - A member's private messages

    func testTheTitleOfAMembersPrivateMessagesStandsInTheMenuDimmed() throws {
        let screen = try screens.openMemberPrivate()
        settle(0.3)
        let title = try titleView(of: screen)
        XCTAssertEqual(title.name, "Bilal")
        let name = try XCTUnwrap(titleAction(of: screen), "the title of a member's messages has nothing to show in the menu")
        XCTAssertEqual(name.title, "Bilal")
        XCTAssertNotNil(name.image)
        XCTAssertTrue(name.attributes.contains(.disabled), "there is no dossier to open: the name must not promise one")
    }

    // MARK: - The way back

    /// KHANDAQ (iOS 27, 19.12.2026): a screen pushed in a stack of the app goes back by the kit's back item (StackBack),
    /// the bar's own item, not by the system's back button: named "Back", with the identifier the UI walks tap.
    func testTheBackButtonOfAPushedScreenStandsInTheMenuAndGoesBack() throws {
        let pushed = UIViewController()
        try screens.show(pushed, over: "Settings")
        settle(0.3)
        let navigation = try XCTUnwrap(pushed.navigationController)
        let back = try XCTUnwrap(pushed.navigationItem.leftBarButtonItems?.first, "no back button")
        XCTAssertTrue(StackBack.isStackBack(back), "the first leading item is not the stack's back item")
        XCTAssertTrue(pushed.navigationItem.hidesBackButton, "the system's back button stands beside it")
        assertStandsInAMenu(back, "the back button")
        XCTAssertEqual(back.title, String(localized: "air_back"))
        XCTAssertEqual(back.accessibilityLabel, String(localized: "air_back"))
        XCTAssertEqual(back.accessibilityIdentifier, "BackButton")
        press(back)
        settle(0.8)
        XCTAssertEqual(navigation.viewControllers.count, 1, "the back button did not go back")
    }

    /// KHANDAQ (19.12.2026, the RTL audit): the kit's chevron drawn at a side of its own is drawn as it runs left to right,
    /// pointing left, and marked to mirror, whatever the direction of the moment it is made in; the view that shows it
    /// in a right-to-left layout turns it to point right, once. On a phone in Arabic it was drawn already mirrored, then
    /// mirrored again: it pointed left on the right of every bar. KHANDAQ (20.12.2026): the ways back are drawn pointing
    /// the way asked, mirrored once as they are drawn and marked to mirror no more (StackBack.glyph), whatever the
    /// direction of the moment too. Run in a process started in Arabic too (xcodebuild -testLanguage ar), where the
    /// catalog gives its right-to-left look.
    func testTheWayBackPointsToTheStartOfTheLanguage() throws {
        for direction in [UITraitEnvironmentLayoutDirection.leftToRight, .rightToLeft] {
            let moment = UITraitCollection(traitsFrom: [UITraitCollection.current, UITraitCollection(layoutDirection: direction)])
            var made: UIImage?
            var ways: [Bool: UIImage] = [:]
            moment.performAsCurrent {
                made = AirIcon.image("chevron-left", side: StackBack.side)
                for rightToLeft in [false, true] {
                    ways[rightToLeft] = StackBack.glyph(rightToLeft: rightToLeft)
                }
            }
            let chevron = try XCTUnwrap(made, "no chevron")
            XCTAssertTrue(chevron.flipsForRightToLeftLayoutDirection, "\(direction.rawValue): the chevron does not turn right to left")
            let (tip, ends) = try tipAndEnds(of: chevron)
            XCTAssertLessThan(tip, ends, "\(direction.rawValue): the chevron is drawn pointing right, so a right-to-left bar shows it pointing left")
            for rightToLeft in [false, true] {
                try assertWayBack(ways[rightToLeft], pointsRight: rightToLeft,
                                  "\(direction.rawValue): asked right to left: \(rightToLeft)")
            }
        }
    }

    /// KHANDAQ (20.12.2026): every way back is drawn pointing the way its bar lays it out, at the right pointing right in
    /// Arabic picked in the app, at the left pointing left in English, and marked to mirror no more: the stack's back item
    /// of a pushed screen, the one in the title of a conversation and the contact profile's. Marked to mirror in its view,
    /// it pointed left at the right of every bar of a phone in English with Arabic picked in the app, and right at the
    /// left with English picked on a phone in Arabic (windows ihmd and ihnc, 20.12.2026). And Forward on the bar of the
    /// messages picked is drawn mirrored right to left, marked to mirror no more.
    func testEveryWayBackPointsTheWayItsBarLaysItOut() throws {
        for rightToLeft in [false, true] {
            speak(rightToLeft: rightToLeft)
            let context = "right to left: \(rightToLeft)"
            let pushed = UIViewController()
            try screens.show(pushed, over: "Settings")
            turnAsTheLanguage()
            settle(0.3)
            let back = try XCTUnwrap(pushed.navigationItem.leftBarButtonItems?.first(where: StackBack.isStackBack),
                                     "no back item, \(context)")
            try assertWayBack(back.image, pointsRight: rightToLeft, "the stack's back item, \(context)")
            screens.close()

            let chat = try screens.openPersonChat(over: "Chats")
            turnAsTheLanguage()
            settle(0.4)
            let title = try titleView(of: chat)
            let titleBack = try XCTUnwrap(title.accessibilityElements?.first as? UIButton, "no way back in the title, \(context)")
            try assertWayBack(titleBack.image(for: .normal), pointsRight: rightToLeft, "the way back in the title, \(context)")
            title.sendActions(for: .touchUpInside)
            settle(0.6)
            let close = chat.navigationItem.leftBarButtonItems?.first { $0.accessibilityIdentifier == "air.chat.dossier.close" }
            try assertWayBack(XCTUnwrap(close, "no way back on the contact profile, \(context)").image, pointsRight: rightToLeft,
                              "the contact profile's way back, \(context)")
            title.sendActions(for: .touchUpInside)
            settle(0.6)
            screens.close()
        }
        let ways = try [false, true].map { rightToLeft -> UIImage in
            let bar = ChatSelectBar(target: self, forward: #selector(UIView.layoutIfNeeded),
                                    copy: #selector(UIView.layoutIfNeeded), delete: #selector(UIView.layoutIfNeeded),
                                    identifiers: "chat.select")
            bar.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
            bar.setNeedsLayout()
            bar.layoutIfNeeded()
            let forward = try XCTUnwrap(bar.forwardItem.image, "no Forward, right to left: \(rightToLeft)")
            XCTAssertFalse(forward.flipsForRightToLeftLayoutDirection,
                           "Forward is marked to mirror, right to left: \(rightToLeft)")
            return forward
        }
        let width = try XCTUnwrap(ways[0].cgImage).width
        let leftToRight = try alphas(of: ways[0]), rightToLeft = try alphas(of: ways[1])
        XCTAssertNotEqual(leftToRight, rightToLeft, "Forward is drawn the same both ways")
        XCTAssertEqual(rightToLeft, mirrored(leftToRight, width: width),
                       "Forward right to left is not Forward left to right mirrored")
    }

    /// `image`, a way back, is drawn pointing right (`pointsRight`) or left, and is not marked to mirror again.
    private func assertWayBack(_ image: UIImage?, pointsRight: Bool, _ context: String, file: StaticString = #filePath,
                               line: UInt = #line) throws {
        let way = try XCTUnwrap(image, "no picture of the way back, \(context)", file: file, line: line)
        XCTAssertFalse(way.flipsForRightToLeftLayoutDirection, "the way back is marked to mirror once more, \(context)",
                       file: file, line: line)
        let (tip, ends) = try tipAndEnds(of: way)
        XCTAssertEqual(tip > ends, pointsRight, "the way back points \(tip > ends ? "right" : "left"), \(context)",
                       file: file, line: line)
    }

    /// The opacity of each pixel of `image`, row by row.
    private func alphas(of image: UIImage) throws -> [UInt8] {
        let cgImage = try XCTUnwrap(image.cgImage, "no bitmap")
        let width = cgImage.width, height = cgImage.height
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        let space = try XCTUnwrap(CGColorSpace(name: CGColorSpace.sRGB))
        let drawn = bytes.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8,
                                          bytesPerRow: width * 4, space: space,
                                          bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
                return false
            }
            context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        XCTAssertTrue(drawn)
        return stride(from: 3, to: bytes.count, by: 4).map { bytes[$0] }
    }

    /// `alphas`, rows of `width`, each row mirrored.
    private func mirrored(_ alphas: [UInt8], width: Int) -> [UInt8] {
        return stride(from: 0, to: alphas.count, by: width).flatMap { alphas[$0..<($0 + width)].reversed() }
    }

    /// The x of the chevron's tip (the middle row) and of the ends of its arms (the row a quarter down), in pixels, from
    /// the opaque pixels of `image`.
    private func tipAndEnds(of image: UIImage) throws -> (CGFloat, CGFloat) {
        let cgImage = try XCTUnwrap(image.cgImage, "no bitmap")
        let width = cgImage.width
        let height = cgImage.height
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        let space = try XCTUnwrap(CGColorSpace(name: CGColorSpace.sRGB))
        let drawn = bytes.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8,
                                          bytesPerRow: width * 4, space: space,
                                          bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
                return false
            }
            context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        XCTAssertTrue(drawn)
        // The mean x of the opaque pixels of a row (rows counted from the top of the picture).
        func meanX(_ row: Int) -> CGFloat? {
            let xs = (0..<width).filter { bytes[(row * width + $0) * 4 + 3] > 128 }
            return xs.isEmpty ? nil : CGFloat(xs.reduce(0, +)) / CGFloat(xs.count)
        }
        let tip = try XCTUnwrap(meanX(height / 2), "no tip in the middle row")
        let quarter = (height / 4...height / 2).lazy.compactMap { row in meanX(row).map { _ in row } }.first ?? height / 4
        let ends = try XCTUnwrap(meanX(quarter), "no arm a quarter down")
        return (tip, ends)
    }

    func testTheAddButtonOfTheContactsStandsInTheMenu() throws {
        let realm: RLMRealm = try screens.profile().realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = ContactsRecorder()
        screens.kept += [objects, friends, chats, user, delegate]
        let contacts = FriendListController(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects,
                                            submanagerFriends: friends, submanagerChats: chats, submanagerUser: user)
        contacts.delegate = delegate
        let add = try XCTUnwrap(contacts.navigationItem.rightBarButtonItem, "no add button")
        assertStandsInAMenu(add, "the add button of the contacts")
        press(add)
        XCTAssertEqual(delegate.adds, 1, "the add button did nothing")
    }

    func testTheProfileAndSettingsOfTheIpadListStandInTheMenu() throws {
        let realm: RLMRealm = try screens.profile().realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let groups = OCTSubmanagerGroupsMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let delegate = IpadRecorder()
        screens.kept += [chats, groups, objects, delegate]
        let list = PrimaryIpadController(theme: ThemeAppearance.resolvedTheme(), submanagerChats: chats,
                                         submanagerGroups: groups, submanagerObjects: objects)
        list.delegate = delegate
        list.userName = "Isa"

        let settings = try XCTUnwrap(list.navigationItem.rightBarButtonItem, "no settings button")
        assertStandsInAMenu(settings, "the settings button of the iPad list")
        press(settings)
        XCTAssertEqual(delegate.settings, 1, "the settings button did nothing")

        let profileItem = try XCTUnwrap(list.navigationItem.leftBarButtonItem, "no profile in the bar")
        guard #available(iOS 16.0, *) else {
            return
        }
        let profile = try XCTUnwrap(profileItem.menuRepresentation as? UIAction, "the profile has nothing to show in the menu")
        XCTAssertEqual(profile.title, "Isa")
        XCTAssertNotNil(profile.image)
        XCTAssertTrue(run(profile), "the menu cannot run the profile's action")
        XCTAssertEqual(delegate.profiles, 1, "the profile in the menu did not open the profile")
    }

    // MARK: - A narrow bar

    /// TF 143033 (glass): the bar of iOS 26 sets its buttons in capsules wider than the 44 point slots the title
    /// reckoned with, and moved the call and the video call of a person, the live audio and video of a group into its
    /// "⋯" while a long name kept its width (three buttons then; the call or the live video and "⋯" since the kit). On a phone of 375 and of 320 points every button of the header stands on
    /// the bar, clear of the title, and the name is cut short instead; on the classic bar as well. Where not a letter
    /// of the name fits (320 points under glass) the title is its tile alone.
    func testTheButtonsOfANarrowHeaderStayOnTheBarAndTheNameIsCut() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("UIBarButtonItem.frame(in:) needs iOS 17")
        }
        let long = "Abdurrahman ibn Muhammad al-Khandaqi of the Book Club"
        for width in [375.0, 320.0] {
            for kind in ["person", "group"] {
                let screen: UIViewController = kind == "person" ? try screens.openPersonChat(name: long, over: "Chats")
                                                                : try screens.openGroup(name: long, over: "Chats")
                let window = try XCTUnwrap(screens.window)
                window.frame = CGRect(x: 0, y: 0, width: width, height: window.frame.height)
                window.layoutIfNeeded()
                settle(0.8)
                let context = "a \(kind)'s header at \(Int(width)) points"
                let bar = try XCTUnwrap(screen.navigationController?.navigationBar)
                let items = screen.navigationItem.headerActions
                XCTAssertEqual(items.count, 2, context)
                XCTAssertNil(screen.navigationItem.overflowPresentationSource, "\(context): buttons in the menu behind \"⋯\"")
                let title = try titleView(of: screen)
                let titleFrame = title.convert(title.bounds, to: bar)
                for item in items {
                    let button = item.accessibilityLabel ?? "?"
                    guard let frame = actionFrame(of: item, in: screen, bar: bar), !frame.isNull, !frame.isEmpty else {
                        XCTFail("\(context): \(button) is not on the bar")
                        continue
                    }
                    XCTAssertTrue(bar.bounds.insetBy(dx: -0.5, dy: -0.5).contains(frame), "\(context): \(button) is off the bar")
                    XCTAssertFalse(frame.intersects(titleFrame), "\(context): \(button) is under the title")
                }
                let name = try XCTUnwrap(label(in: title, text: long), "\(context): no name")
                if title.isCompact {
                    // No room for a letter of it: the tile alone, which still says the whole name.
                    XCTAssertTrue(name.isHidden || name.superview?.isHidden == true, context)
                    XCTAssertEqual(title.accessibilityLabel, long, context)
                }
                else {
                    XCTAssertGreaterThan(name.bounds.width, 0, "\(context): no room for the name")
                    XCTAssertGreaterThan(name.intrinsicContentSize.width, name.bounds.width + 0.5, "\(context): the name is not cut short")
                }
                if width >= 375 {
                    XCTAssertFalse(title.isCompact, "\(context): the name is gone")
                }
                screens.close()
            }
        }
    }

    // MARK: - iOS 27: the actions drawn on the bar

    /// KHANDAQ (iOS 27, 19.12.2026, main): the bar of iOS 27 stands its own items 16 from its edge and further apart, so a
    /// conversation's actions are drawn on the bar at the kit's place: targets of 44 side by side, the last 6 from the
    /// end edge, on the row of the title and clear of it, glyphs in the middle of their targets, a touch anywhere in a
    /// target reaching its button; mirrored right to left. The private messages of a member have none; iOS 26 keeps the
    /// bar's own items.
    func testTheActionsOfAHeaderStandAtTheKitsPlace() throws {
        for rightToLeft in [false, true] {
            for kind in ["person", "group", "member"] {
                speak(rightToLeft: rightToLeft)
                let screen: UIViewController
                switch kind {
                case "person":
                    screen = try screens.openPersonChat(over: "Chats")
                case "group":
                    screen = try screens.openGroup(over: "Chats")
                default:
                    screen = try screens.openMemberPrivate(over: "Book club")
                }
                turnAsTheLanguage()
                settle(0.5)
                let context = "a \(kind)'s header\(rightToLeft ? " right to left" : "")"
                let bar = try XCTUnwrap(screen.navigationController?.navigationBar as? KhandaqNavigationBar, context)
                let item = screen.navigationItem
                let drawn = bar.subviews.compactMap { $0 as? AirHeaderActions }
                guard #available(iOS 27.0, *), kind != "member" else {
                    XCTAssertNil(item.drawnTrailingActions, "\(context): actions drawn")
                    XCTAssertTrue(drawn.isEmpty, "\(context): actions drawn on the bar")
                    screens.close()
                    continue
                }
                XCTAssertTrue(item.rightBarButtonItems?.isEmpty ?? true, "\(context): the bar's own items stand too")
                let actions = try XCTUnwrap(item.drawnTrailingActions, "\(context): no actions drawn")
                XCTAssertTrue(drawn.count == 1 && drawn.first === actions && bar.shownActions === actions,
                              "\(context): the bar does not stand the actions of its screen alone")
                XCTAssertEqual(actions.alpha, 1, context)
                XCTAssertTrue(bar.subviews.last === actions, "\(context): the actions stand under a view of the bar")
                let title = try titleView(of: screen)
                let titleFrame = title.convert(title.bounds, to: bar)
                let frames = actions.buttons.map { $0.convert($0.bounds, to: bar) }
                for (button, frame) in zip(actions.buttons, frames) {
                    let name = "\(context): \(button.accessibilityIdentifier ?? "?")"
                    XCTAssertEqual(frame.width, KQSize.targetIos, accuracy: 0.5, name)
                    XCTAssertEqual(frame.height, KQSize.targetIos, accuracy: 0.5, name)
                    XCTAssertEqual(frame.midY, titleFrame.midY, accuracy: 0.5, "\(name) is not on the row of the title")
                    XCTAssertFalse(frame.intersects(titleFrame), "\(name) is under the title")
                    XCTAssertTrue(bar.bounds.contains(frame), "\(name) is off the bar")
                    let glyph = try XCTUnwrap(button.imageView, name)
                    let middle = glyph.convert(CGPoint(x: glyph.bounds.midX, y: glyph.bounds.midY), to: button)
                    XCTAssertEqual(middle.x, KQSize.targetIos / 2, accuracy: 0.5, "\(name): the glyph is off the middle")
                    XCTAssertEqual(middle.y, KQSize.targetIos / 2, accuracy: 0.5, "\(name): the glyph is off the middle")
                    let inset: CGFloat = 1
                    for point in [CGPoint(x: frame.minX + inset, y: frame.midY), CGPoint(x: frame.maxX - inset, y: frame.midY),
                                  CGPoint(x: frame.midX, y: frame.minY + inset), CGPoint(x: frame.midX, y: frame.maxY - inset)] {
                        XCTAssertTrue(bar.hitTest(point, with: nil) === button, "\(name): a touch at \(point) misses it")
                    }
                }
                // items[0] ("⋯") at the end edge, the next before it, side by side.
                let fromEdge = rightToLeft ? frames[0].minX : bar.bounds.width - frames[0].maxX
                XCTAssertEqual(fromEdge, KQSpace.x6, accuracy: 0.5, "\(context): the last action is not 6 from the edge")
                for index in frames.indices.dropFirst() {
                    let gap = rightToLeft ? frames[index].minX - frames[index - 1].maxX : frames[index - 1].minX - frames[index].maxX
                    XCTAssertEqual(gap, 0, accuracy: 0.5, "\(context): the actions do not stand side by side")
                }
                screens.close()
            }
        }
    }

    /// KHANDAQ (iOS 27, 19.12.2026, main): VoiceOver reads the way back, the name, then the actions as they stand from the
    /// start of the bar, "⋯" last, each a button with its words and its picture in the Large Content Viewer of the actions'
    /// own (the bar's viewer shows the views of its items only, and showed nothing for them: window ihfc, 20.12.2026).
    func testVoiceOverReadsTheWayBackTheNameAndThenTheActions() throws {
        guard #available(iOS 27.0, *) else {
            throw XCTSkip("the actions are the bar's own items before iOS 27")
        }
        for rightToLeft in [false, true] {
            for kind in ["person", "group"] {
                speak(rightToLeft: rightToLeft)
                let screen: UIViewController = kind == "person" ? try screens.openPersonChat(over: "Chats")
                                                                : try screens.openGroup(over: "Chats")
                turnAsTheLanguage()
                settle(0.5)
                let context = "a \(kind)'s header\(rightToLeft ? " right to left" : "")"
                let bar = try XCTUnwrap(screen.navigationController?.navigationBar, context)
                let actions = try XCTUnwrap(screen.navigationItem.drawnTrailingActions, context)
                let expected = kind == "person" ? [StackBack.identifier, ChatPrivateTitleView.identifier, "air.chat.call", "air.chat.more"]
                                                : [StackBack.identifier, ChatPrivateTitleView.identifier, "air.group.liveVideo", "air.group.more"]
                let read = spokenElements(in: bar).compactMap { identifier(of: $0) }
                let places = expected.map { read.firstIndex(of: $0) }
                XCTAssertFalse(places.contains(nil), "\(context): VoiceOver does not read \(expected) in \(read)")
                let found = places.compactMap { $0 }
                XCTAssertEqual(found, found.sorted(), "\(context): VoiceOver reads \(read)")
                for identifier in expected.suffix(2) {
                    XCTAssertEqual(read.filter { $0 == identifier }.count, 1, "\(context): \(identifier) is read more than once")
                }
                for (item, button) in zip(actions.items, actions.buttons) {
                    let name = "\(context): \(item.accessibilityIdentifier ?? "?")"
                    XCTAssertTrue(button.isAccessibilityElement, name)
                    XCTAssertTrue(button.accessibilityTraits & UIAccessibilityTraitButton != 0, "\(name) is not a button to VoiceOver")
                    XCTAssertEqual(button.accessibilityLabel, item.accessibilityLabel, name)
                    XCTAssertFalse((button.accessibilityLabel ?? "").isEmpty, "\(name) has no name for VoiceOver")
                    XCTAssertTrue(button.showsLargeContentViewer, "\(name) does not show in the Large Content Viewer")
                    XCTAssertEqual(button.largeContentTitle, item.title, "\(name) has another name in the viewer")
                    XCTAssertNotNil(button.largeContentImage, "\(name) has no glyph in the viewer")
                    XCTAssertTrue(button.scalesLargeContentImage, "\(name) shows its glyph small in the viewer")
                    XCTAssertFalse(button.interactions.contains { $0 is UILargeContentViewerInteraction }, name)
                }
                XCTAssertEqual(actions.interactions.filter { $0 is UILargeContentViewerInteraction }.count, 1,
                               "\(context): the actions have no viewer of their own")
                screens.close()
            }
        }
    }

    /// KHANDAQ (iOS 27, 19.12.2026, main): "⋯" opens the menu of its item as its first action, the menu that lists Search
    /// and the video call; another button sends the action of its item, the item as the sender, as the bar sent it.
    func testTheDrawnActionsOpenTheMenuAndSendTheActionsOfTheirItems() throws {
        guard #available(iOS 27.0, *) else {
            throw XCTSkip("the actions are the bar's own items before iOS 27")
        }
        let screen = try screens.openPersonChat(over: "Chats")
        settle(0.4)
        let actions = try XCTUnwrap(screen.navigationItem.drawnTrailingActions)
        let more = try XCTUnwrap(actions.buttons.first { $0.accessibilityIdentifier == "air.chat.more" })
        let moreItem = try XCTUnwrap(actions.items.first { $0.accessibilityIdentifier == "air.chat.more" })
        // The button's menu is another object than its item's (iOS 27.2): the same title and entries, the list of
        // Search and the video call made as the menu opens (the UI walk opens it).
        let menu = try XCTUnwrap(more.menu, "\"⋯\" has no menu")
        let itemMenu = try XCTUnwrap(moreItem.menu)
        XCTAssertEqual(menu.title, itemMenu.title)
        XCTAssertEqual(menu.children.count, itemMenu.children.count, "\"⋯\" opens another menu than its item's")
        for (shown, own) in zip(menu.children, itemMenu.children) {
            XCTAssertTrue(shown === own || type(of: shown) == type(of: own), "\"⋯\" opens another menu than its item's")
        }
        XCTAssertTrue(more.showsMenuAsPrimaryAction, "\"⋯\" does not open its menu with a tap")
        let call = try XCTUnwrap(actions.buttons.first { $0.accessibilityIdentifier == "air.chat.call" })
        XCTAssertNil(call.menu)
        XCTAssertFalse(call.showsMenuAsPrimaryAction)

        let recorder = PressRecorder()
        let item = UIBarButtonItem(image: AirIcon.image("phone", side: KQSize.icon), style: .plain, target: recorder,
                                   action: #selector(PressRecorder.pressed))
        item.title = "Call"
        let standalone = AirHeaderActions(items: [item])
        standalone.buttons[0].sendActions(for: .primaryActionTriggered)
        XCTAssertEqual(recorder.presses, 1, "a press of a drawn button does not send its item's action")

        // At the accessibility text sizes a lift on the button in the viewer does what a tap does; a lift off the
        // buttons or on a disabled one does nothing ("⋯" opened its menu on a lift in the UI walk, window ihfc).
        let viewer = try XCTUnwrap(standalone.interactions.compactMap { $0 as? UILargeContentViewerInteraction }.first,
                                   "the actions have no viewer of their own")
        XCTAssertTrue(viewer.delegate === standalone, "a lift in the viewer is nobody's")
        standalone.largeContentViewerInteraction(viewer, didEndOn: standalone.buttons[0], at: .zero)
        XCTAssertEqual(recorder.presses, 2, "a lift in the viewer does not send the item's action")
        standalone.largeContentViewerInteraction(viewer, didEndOn: nil, at: .zero)
        item.isEnabled = false
        standalone.largeContentViewerInteraction(viewer, didEndOn: standalone.buttons[0], at: .zero)
        XCTAssertEqual(recorder.presses, 2, "a lift off the buttons or on a disabled one sends an action")
    }

    /// KHANDAQ (iOS 27, 19.12.2026, main): a button follows its item at once: the call disabled, the colour of a state,
    /// the words of the live video of a group as its state changes.
    func testTheDrawnActionsFollowTheirItemsAtOnce() throws {
        guard #available(iOS 27.0, *) else {
            throw XCTSkip("the actions are the bar's own items before iOS 27")
        }
        let screen = try screens.openPersonChat(over: "Chats")
        settle(0.4)
        let actions = try XCTUnwrap(screen.navigationItem.drawnTrailingActions)
        let index = try XCTUnwrap(actions.items.firstIndex { $0.accessibilityIdentifier == "air.chat.call" })
        let item = actions.items[index]
        let button = actions.buttons[index]
        XCTAssertTrue(button.isEnabled)
        item.isEnabled = false
        XCTAssertFalse(button.isEnabled, "the call stays enabled while its item is not")
        item.isEnabled = true
        XCTAssertTrue(button.isEnabled)
        item.tintColor = KQColor.live
        XCTAssertEqual(button.tintColor, KQColor.live, "the button does not take the colour of its item")
        item.accessibilityValue = "busy"
        XCTAssertEqual(button.accessibilityValue, "busy")
        screens.close()

        let group = try screens.openGroup(over: "Chats")
        settle(0.4)
        let groupActions = try XCTUnwrap(group.navigationItem.drawnTrailingActions)
        let videoIndex = try XCTUnwrap(groupActions.items.firstIndex { $0.accessibilityIdentifier == "air.group.liveVideo" })
        let video = groupActions.items[videoIndex]
        video.title = "Stop the video"
        video.accessibilityLabel = "Stop the video"
        XCTAssertEqual(groupActions.buttons[videoIndex].accessibilityLabel, "Stop the video")
        XCTAssertEqual(groupActions.buttons[videoIndex].largeContentTitle, "Stop the video")
    }

    /// KHANDAQ (iOS 27, 19.12.2026, main): the actions come and go with their screen, as the bar's own items do: faded in
    /// along a push and out along a pop; a swipe back drives the fade with the finger, gives the actions back whole when
    /// it is given up and takes them when it ends (driven here as the swipe drives a transition). None hangs over another
    /// screen.
    func testTheActionsOfAHeaderComeAndGoWithTheirScreen() throws {
        guard #available(iOS 27.0, *) else {
            throw XCTSkip("the actions are the bar's own items before iOS 27")
        }
        let screen = try screens.openPersonChat(over: "Chats")
        settle(0.4)
        let navigation = try XCTUnwrap(screen.navigationController)
        let bar = try XCTUnwrap(navigation.navigationBar as? KhandaqNavigationBar)
        let actions = try XCTUnwrap(screen.navigationItem.drawnTrailingActions)
        func drawn() -> [AirHeaderActions] {
            return bar.subviews.compactMap { $0 as? AirHeaderActions }
        }
        func opacity() -> Float {
            return actions.layer.presentation()?.opacity ?? actions.layer.opacity
        }
        XCTAssertTrue(drawn().count == 1 && actions.superview === bar)

        // A swipe back given up halfway.
        let swipe = SwipeBack()
        navigation.delegate = swipe
        _ = navigation.popViewController(animated: true)
        settle(0.05)
        swipe.interaction.update(0.5)
        settle(0.6)
        XCTAssertTrue(actions.superview === bar, "the actions went at the start of the swipe")
        XCTAssertEqual(opacity(), 0.5, accuracy: 0.2, "the actions do not fade with the finger")
        swipe.interaction.cancel()
        settle(0.8)
        XCTAssertTrue(navigation.topViewController === screen, "the swipe given up left the conversation")
        XCTAssertTrue(drawn().count == 1 && actions.superview === bar && actions.alpha == 1 && bar.shownActions === actions,
                      "the actions did not come back whole")
        XCTAssertEqual(opacity(), 1, accuracy: 0.01)

        // A swipe back to its end.
        _ = navigation.popViewController(animated: true)
        settle(0.05)
        swipe.interaction.update(0.6)
        swipe.interaction.finish()
        settle(0.8)
        XCTAssertTrue(navigation.topViewController !== screen)
        XCTAssertTrue(drawn().isEmpty, "the actions of the conversation stay over the list")
        XCTAssertNil(bar.shownActions)

        // Pushed again: the actions come with it, faded in.
        navigation.delegate = nil
        navigation.pushViewController(screen, animated: true)
        XCTAssertTrue(actions.superview === bar, "the actions do not come with the push")
        settle(0.05)
        XCTAssertNotNil(actions.layer.animation(forKey: "opacity"), "the actions do not fade in with the push")
        settle(0.8)
        XCTAssertTrue(drawn().count == 1 && actions.alpha == 1)

        // Back by the way back: they go with it, faded out.
        _ = navigation.popViewController(animated: true)
        settle(0.05)
        XCTAssertNotNil(actions.layer.animation(forKey: "opacity"), "the actions do not fade out with the pop")
        settle(0.8)
        XCTAssertTrue(drawn().isEmpty, "the actions of the conversation stay over the list")

        // A conversation over another: the actions of the one on top alone.
        navigation.pushViewController(screen, animated: false)
        let group = try screens.makeGroup()
        navigation.pushViewController(group, animated: true)
        settle(0.8)
        let groupActions = try XCTUnwrap(group.navigationItem.drawnTrailingActions)
        XCTAssertTrue(drawn().count == 1 && drawn().first === groupActions, "the actions of the conversation under it stay")
        _ = navigation.popViewController(animated: false)
        bar.layoutIfNeeded()
        XCTAssertTrue(drawn().count == 1 && drawn().first === actions, "the actions of the conversation back on top are not")
    }

    /// KHANDAQ (iOS 27, 19.12.2026, main): the search of a conversation takes the bar while it is open; its actions go
    /// with it and come back when it closes. Picking messages (in a group here) puts Cancel in their place.
    func testTheActionsGiveWayToTheSearchAndToPicking() throws {
        guard #available(iOS 27.0, *) else {
            throw XCTSkip("the actions are the bar's own items before iOS 27")
        }
        let screen = try screens.openPersonChat(over: "Chats")
        settle(0.4)
        let bar = try XCTUnwrap(screen.navigationController?.navigationBar as? KhandaqNavigationBar)
        let more = try XCTUnwrap(screen.headerMoreEntries().compactMap { $0 as? UIAction }.first)
        XCTAssertTrue(run(more), "the menu cannot run Search")
        settle(0.8)
        XCTAssertEqual(screen.navigationItem.searchController?.isActive, true, "the search did not open")
        XCTAssertNil(bar.shownActions, "the actions stand over the open search")
        screen.navigationItem.searchController?.isActive = false
        settle(0.8)
        XCTAssertNotNil(bar.shownActions, "the actions did not come back after the search")

        screens.close()

        let group = try screens.openGroup(over: "Chats")
        settle(0.4)
        let groupBar = try XCTUnwrap(group.navigationController?.navigationBar as? KhandaqNavigationBar)
        XCTAssertNotNil(groupBar.shownActions)
        group.toggleTableViewEditing(true, animated: false)
        settle(0.4)
        XCTAssertNil(group.navigationItem.drawnTrailingActions, "the actions stand beside Cancel")
        XCTAssertNil(groupBar.shownActions, "the actions stand beside Cancel")
        XCTAssertEqual(group.navigationItem.rightBarButtonItems?.map { $0.title }, [String(localized: "alert_cancel")])
        group.toggleTableViewEditing(false, animated: false)
        settle(0.4)
        XCTAssertNotNil(groupBar.shownActions, "the actions did not come back after picking")
        XCTAssertTrue(group.navigationItem.rightBarButtonItems?.isEmpty ?? true, "Cancel stays after picking")
    }

    /// KHANDAQ (iOS 27, 20.12.2026): the contact profile, a page over the conversation, takes its bar
    /// (AirDossierView.takeBar): the conversation's actions go and Rename stands alone; closing the page brings the
    /// same actions back.
    func testTheActionsGiveWayToTheContactProfile() throws {
        guard #available(iOS 27.0, *) else {
            throw XCTSkip("the actions are the bar's own items before iOS 27")
        }
        let screen = try screens.openPersonChat(over: "Chats")
        settle(0.4)
        let bar = try XCTUnwrap(screen.navigationController?.navigationBar as? KhandaqNavigationBar)
        let actions = try XCTUnwrap(screen.navigationItem.drawnTrailingActions)
        // A tap on the title opens the page; the same title's action closes it (toggleDossier), as the page's way back.
        let title = try titleView(of: screen)
        title.sendActions(for: .touchUpInside)
        settle(0.6)
        XCTAssertNil(screen.navigationItem.drawnTrailingActions, "the actions stand over the contact profile")
        XCTAssertNil(bar.shownActions, "the actions stand over the contact profile")
        XCTAssertFalse(bar.subviews.contains { $0 is AirHeaderActions }, "the actions stand over the contact profile")
        XCTAssertEqual(screen.navigationItem.rightBarButtonItems?.map { $0.accessibilityIdentifier ?? "" },
                       ["air.chat.dossier.rename"])
        title.sendActions(for: .touchUpInside)
        settle(0.8)
        XCTAssertTrue(screen.navigationItem.drawnTrailingActions === actions, "the actions did not come back")
        XCTAssertTrue(bar.shownActions === actions, "the actions did not come back")
        XCTAssertEqual(actions.alpha, 1)
        XCTAssertTrue(screen.navigationItem.rightBarButtonItems?.isEmpty ?? true, "Rename stays after the page")
    }

    /// KHANDAQ (iOS 27, 19.12.2026, main): at the largest text sizes the targets and glyphs keep their size and place and
    /// the name its room before them, on the phones of 320 to 440 points and on a wide window of an iPad turned either
    /// way (the phone's stack on a regular width); a safe area at the sides keeps the 6 points from its edge. KHANDAQ
    /// (20.12.2026): the end edge of the bar, the left one right to left, in a process in Arabic (window ihrh).
    func testAtTheLargestTextAndOnWideWindowsTheActionsKeepTheirPlace() throws {
        guard #available(iOS 27.0, *) else {
            throw XCTSkip("the actions are the bar's own items before iOS 27")
        }
        let long = "Abdurrahman ibn Muhammad al-Khandaqi of the Book Club"
        let cases: [(width: CGFloat, height: CGFloat, regular: Bool, sides: CGFloat)] = [
            (320, 568, false, 0), (375, 812, false, 0), (402, 874, false, 0), (440, 956, false, 0),
            (820, 1180, true, 0), (1180, 820, true, 0), (874, 402, false, 62),
        ]
        for size in cases {
            for kind in ["person", "group"] {
                let screen: UIViewController = kind == "person" ? try screens.openPersonChat(name: long, over: "Chats")
                                                                : try screens.openGroup(name: long, over: "Chats")
                let window = try XCTUnwrap(screens.window)
                window.traitOverrides.preferredContentSizeCategory = .accessibilityExtraExtraExtraLarge
                if size.regular {
                    window.traitOverrides.horizontalSizeClass = .regular
                }
                window.frame = CGRect(x: 0, y: 0, width: size.width, height: size.height)
                let navigation = try XCTUnwrap(screen.navigationController)
                navigation.additionalSafeAreaInsets = UIEdgeInsets(top: 0, left: size.sides, bottom: 0, right: size.sides)
                window.layoutIfNeeded()
                settle(0.8)
                let context = "a \(kind)'s header at \(Int(size.width)) by \(Int(size.height))\(size.sides > 0 ? " with sides" : "")"
                let bar = try XCTUnwrap(navigation.navigationBar as? KhandaqNavigationBar, context)
                let actions = try XCTUnwrap(screen.navigationItem.drawnTrailingActions, context)
                XCTAssertTrue(bar.shownActions === actions, context)
                let title = try titleView(of: screen)
                let titleFrame = title.convert(title.bounds, to: bar)
                let frames = actions.buttons.map { $0.convert($0.bounds, to: bar) }
                let rightToLeft = bar.effectiveUserInterfaceLayoutDirection == .rightToLeft
                let fromEdge = rightToLeft ? frames[0].minX - bar.safeAreaInsets.left
                                           : bar.bounds.width - bar.safeAreaInsets.right - frames[0].maxX
                XCTAssertEqual(fromEdge, KQSpace.x6, accuracy: 0.5,
                               "\(context)\(rightToLeft ? ", right to left" : ""): the last action is not 6 from the edge")
                for (button, frame) in zip(actions.buttons, frames) {
                    let name = "\(context): \(button.accessibilityIdentifier ?? "?")"
                    XCTAssertEqual(frame.size.width, KQSize.targetIos, accuracy: 0.5, name)
                    XCTAssertEqual(frame.size.height, KQSize.targetIos, accuracy: 0.5, name)
                    XCTAssertFalse(frame.intersects(titleFrame), "\(name) is under the title")
                    XCTAssertEqual(frame.midY, titleFrame.midY, accuracy: 0.5, "\(name) is not on the row of the title")
                    let glyph = try XCTUnwrap(button.imageView, name)
                    XCTAssertEqual(glyph.bounds.width, KQSize.icon, accuracy: 0.5, "\(name): the glyph grew")
                    XCTAssertTrue(button.bounds.contains(glyph.frame), "\(name): the glyph is out of its target")
                }
                let name = try XCTUnwrap(label(in: title, text: long), "\(context): no name")
                XCTAssertTrue(title.isCompact || name.bounds.width > 0, "\(context): no room for the name")
                screens.close()
            }
        }
    }

    /// KHANDAQ (iOS 27, 19.12.2026, main): an iPad shows the phone's stack and turns; turned either way and back, the
    /// actions stand 6 from the end edge of the bar, clear of the title, on its row, right to left too. The window of the
    /// test takes the turned size: the iPad of iOS 27 runs the apps in its windows and turns none on request ("The current
    /// windowing mode does not allow for programmatic changes to interface orientation", window ihze, 20.12.2026). Skipped
    /// on a phone, which stays upright.
    func testOnAnIPadTurnedTheActionsKeepTheirPlace() throws {
        guard #available(iOS 27.0, *) else {
            throw XCTSkip("the actions are the bar's own items before iOS 27")
        }
        guard UIDevice.current.userInterfaceIdiom == .pad else {
            throw XCTSkip("a phone stays upright")
        }
        for rightToLeft in [false, true] {
            speak(rightToLeft: rightToLeft)
            let screen = try screens.openPersonChat(over: "Chats")
            turnAsTheLanguage()
            let window = try XCTUnwrap(screens.window)
            let upright = window.bounds.size
            let turned = CGSize(width: max(upright.width, upright.height), height: min(upright.width, upright.height))
            for size in [turned, CGSize(width: turned.height, height: turned.width), turned] {
                window.frame = CGRect(origin: .zero, size: size)
                settle(1)
                let context = "an iPad \(Int(size.width)) wide\(rightToLeft ? " right to left" : "")"
                let bar = try XCTUnwrap(screen.navigationController?.navigationBar as? KhandaqNavigationBar, context)
                XCTAssertEqual(bar.bounds.width, size.width, accuracy: 0.5, "\(context): the bar did not take the width")
                let actions = try XCTUnwrap(screen.navigationItem.drawnTrailingActions, context)
                XCTAssertTrue(bar.shownActions === actions, context)
                let title = try titleView(of: screen)
                let titleFrame = title.convert(title.bounds, to: bar)
                let frames = actions.buttons.map { $0.convert($0.bounds, to: bar) }
                let fromEdge = rightToLeft ? frames[0].minX - bar.safeAreaInsets.left
                                           : bar.bounds.width - bar.safeAreaInsets.right - frames[0].maxX
                XCTAssertEqual(fromEdge, KQSpace.x6, accuracy: 0.5, "\(context): the last action is not 6 from the edge")
                for frame in frames {
                    XCTAssertEqual(frame.midY, titleFrame.midY, accuracy: 0.5, "\(context): not on the row of the title")
                    XCTAssertFalse(frame.intersects(titleFrame), "\(context): under the title")
                    XCTAssertTrue(bar.bounds.contains(frame), "\(context): off the bar")
                }
            }
            screens.close()
        }
    }

    // MARK: - Questions

    /// TF 143033 (glass): a question comes up from below with its red verb and Cancel. From iOS 26 an action sheet that
    /// has a source is a popover at the source on a phone too: the question of deleting a message of a group pointed at
    /// the message, see-through over the conversation and without its Cancel.
    func testTheQuestionOfDeletingAMessageComesFromBelowWithItsCancel() throws {
        let screen = try screens.openGroup(over: "Chats")
        settle(0.3)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        screen.confirmDelete(of: message, sourceView: screen.view)
        let deadline = Date().addingTimeInterval(5)
        while (screen.presentedViewController == nil || screen.presentedViewController?.isBeingPresented == true) && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        let sheet = try XCTUnwrap(screen.presentedViewController as? UIAlertController, "nothing asked")
        XCTAssertEqual(sheet.preferredStyle, .actionSheet)
        XCTAssertEqual(sheet.actions.filter { $0.style == .destructive }.count, 1, "one red verb")
        XCTAssertEqual(sheet.actions.filter { $0.style == .cancel }.map { $0.title }, [String(localized: "alert_cancel")], "and Cancel")
        XCTAssertNil(sheet.popoverPresentationController?.sourceView, "a popover at the message on a phone")
        let gone = expectation(description: "the question went away")
        sheet.dismiss(animated: false) {
            gone.fulfill()
        }
        wait(for: [gone], timeout: 5)
    }

    // MARK: - On a person's bars (task 56, APP-15 level 2b)

    /// KHANDAQ (task 56, APP-15 level 2b): on a person's bars the glyphs of a header take the bar's roles: `bar-ink-2`
    /// at rest; the live audio and the live video of a group the role of their state, `bar-live` while ours is on and
    /// `bar-ink` while a member's video comes in (design/DESIGN.md, a state with no role of its own on a bar); an item
    /// with no tint of its own drawn on the bar takes the bar's second ink too. A group makes its tints once: the poll
    /// of its state gives the same colours again. Nothing is pressed: the groups of the test say what is on.
    func testOnBarsTheGlyphsOfAHeaderTakeTheirRoles() throws {
        defer {
            KQBarCase.restore()
        }
        for bars in try KQPaletteTests.contrastingBarCases() {
            bars.use()
            do {
                let person = try screens.openPersonChat(over: "Chats", style: bars.style)
                settle(0.3)
                let items = person.navigationItem.headerActions
                XCTAssertFalse(items.isEmpty, "\(bars.name): no buttons in the header of a person")
                for item in items {
                    let name = item.accessibilityIdentifier ?? "a button"
                    bars.expect(item.tintColor, is: .barInk2, "\(name) of a person")
                }
                for button in person.navigationItem.drawnTrailingActions?.buttons ?? [] {
                    let name = button.accessibilityIdentifier ?? "a button"
                    bars.expect(button.tintColor, is: .barInk2, "\(name) drawn")
                }
            }
            screens.close()

            let recorder = PressRecorder()
            let made = AirBarItem.make(icon: "phone", label: "Call", identifier: "test.call", target: recorder,
                                       action: #selector(PressRecorder.pressed))
            let plain = UIBarButtonItem(image: AirIcon.image("search"), style: .plain, target: recorder,
                                        action: #selector(PressRecorder.pressed))
            let drawn = AirHeaderActions(items: [made, plain])
            bars.expect(drawn.buttons.first?.tintColor, is: .barInk2, "a button of the kit drawn on the bar")
            bars.expect(drawn.buttons.last?.tintColor, is: .barInk2,
                        "a button with no tint of its own drawn on the bar")

            do {
                let groups = LiveGroups()
                let group = try screens.openGroup(groups: groups, over: "Chats", style: bars.style)
                settle(0.3)
                group.updateGroupInfoBarButton()
                let audio = try XCTUnwrap(group.groupAudioItem, "\(bars.name): no live audio")
                let video = try XCTUnwrap(group.groupVideoItem, "\(bars.name): no live video")
                bars.expect(audio.tintColor, is: .barLive, "the live audio on")
                bars.expect(video.tintColor, is: .barInk, "a video coming in")
                bars.expect(group.groupSearchItem?.tintColor, is: .barInk2, "Search of a group")
                bars.expect(group.groupMoreItem?.tintColor, is: .barInk2, "More of a group")
                let on = audio.tintColor, coming = video.tintColor
                group.updateGroupInfoBarButton()
                XCTAssertTrue(audio.tintColor === on, "\(bars.name): the poll gave the live audio another colour")
                XCTAssertTrue(video.tintColor === coming, "\(bars.name): the poll gave the video another colour")
                groups.audioOn = false
                groups.video = .active
                group.updateGroupInfoBarButton()
                bars.expect(audio.tintColor, is: .barInk2, "the live audio off")
                bars.expect(video.tintColor, is: .barLive, "the live video on")
            }
            screens.close()
        }
    }

    /// KHANDAQ (task 56, APP-15 level 2b): on a person's bars the words the screens set on their headers by hand take
    /// the bar's roles: Cancel `bar-ink` (the list of chats and the iPad's list choosing chats, New group, Join a
    /// group, the contacts and the groups to pick), Delete `bar-danger` and `bar-ink-2` while it is off, the add button
    /// of the Contacts `bar-accent`, the title of the files of a chat `bar-ink` over `bar-ink-2`; a title of the kit
    /// takes the bar's title, `bar-ink`.
    func testOnBarsTheWordsOfTheHeadersTakeTheirRoles() throws {
        defer {
            KQBarCase.restore()
        }
        for bars in try KQPaletteTests.contrastingBarCases() {
            let theme = bars.use()
            do {
                let realm: RLMRealm = try screens.profile().realm
                let chats = OCTSubmanagerChatsMock(realm: realm)
                let groups = OCTSubmanagerGroupsMock()
                groups.realm = realm
                let objects = OCTSubmanagerObjectsMock(realm: realm)
                let friends = OCTSubmanagerFriendsMock()
                friends.realm = realm
                let user = OCTSubmanagerUserMock()
                screens.kept += [chats, groups, objects, friends, user]

                let ipad = PrimaryIpadController(theme: theme, submanagerChats: chats, submanagerGroups: groups,
                                                 submanagerObjects: objects)
                ipad.loadViewIfNeeded()
                ipad.setEditing(true, animated: false)
                let choosing = ipad.navigationItem
                bars.expect(choosing.leftBarButtonItem?.tintColor, is: .barInk, "Cancel of the iPad's list")
                bars.expect(choosing.rightBarButtonItem?.tintColor, is: .barDanger, "Delete of the iPad's list")

                let list = try screens.chatList(theme: theme)
                list.loadViewIfNeeded()
                let selecting = list.navigationItem
                bars.expect(selecting.leftBarButtonItem?.tintColor, is: .barInk, "Cancel of the list of chats")
                let delete = try XCTUnwrap(selecting.rightBarButtonItem, "\(bars.name): no Delete in the list of chats")
                func words(_ state: UIControlState) -> UIColor? {
                    let attributes = delete.titleTextAttributes(for: state)
                    return attributes?[NSAttributedStringKey.foregroundColor.rawValue] as? UIColor
                }
                bars.expect(words(.normal), is: .barDanger, "Delete of the list of chats")
                bars.expect(words(.disabled), is: .barInk2, "Delete of the list of chats while it is off")
                bars.expect(delete.tintColor, is: .barDanger, "the tint of Delete of the list of chats")

                let newGroup = AirNewGroupController(candidates: [])
                newGroup.loadViewIfNeeded()
                let join = AirJoinGroupController(key: nil)
                join.loadViewIfNeeded()
                let sheets: [(String, UIViewController)] = [
                    ("New group", newGroup),
                    ("Join a group", join),
                    ("the contacts to pick", FriendSelectController(submanagerObjects: objects)),
                    ("the groups to pick", GroupSelectController(theme: theme, submanagerObjects: objects,
                                                                 submanagerGroups: groups)),
                ]
                for (sheet, controller) in sheets {
                    let cancel = controller.navigationItem.leftBarButtonItem
                    bars.expect(cancel?.tintColor, is: .barInk, "Cancel of \(sheet)")
                }
                let contacts = FriendListController(theme: theme, submanagerObjects: objects,
                                                    submanagerFriends: friends, submanagerChats: chats,
                                                    submanagerUser: user)
                let add = contacts.navigationItem.rightBarButtonItem
                bars.expect(add?.tintColor, is: .barAccent, "the add button of the Contacts")

                let files = ChatGalleryTitleView()
                bars.expect(files.title.textColor, is: .barInk, "the title of the files of a chat")
                bars.expect(files.subtitle.textColor, is: .barInk2, "the line under the title of the files")
            }
            do {
                let page = AirScrollController()
                page.title = "Notifications"
                try screens.show(page, over: "Settings", style: bars.style)
                settle(0.3)
                XCTAssertTrue(page.navigationItem.titleView === page.barTitle,
                              "\(bars.name): the page shows no title of the kit")
                bars.expect(page.barTitle.label.textColor, is: .barInk, "a title of the kit")
            }
            screens.close()
        }
    }

    /// KHANDAQ (task 56, APP-15 level 2b, decided 30.12.2026): beside a person's bars the search of a conversation
    /// stands its field on a plate of the screens, as Android's AirQueryField: the fill of a field, its words in ink
    /// and its caret in the action colour, the glass in ink-2 and the hint in ink-3; its Cancel in the bar's accent.
    /// The system's field, see-through, wrote dark words on a dark bar of the light side. Without bars no plate is laid
    /// on the field: it is the system's, as before.
    func testOnBarsTheSearchOfAConversationStandsOnAPlateOfTheScreens() throws {
        defer {
            KQBarCase.restore()
        }
        for bars in try KQPaletteTests.contrastingBarCases() {
            bars.use()
            do {
                let person = try screens.openPersonChat(over: "Chats", style: bars.style)
                settle(0.3)
                let search = try XCTUnwrap(person.headerMoreEntries().compactMap { $0 as? UIAction }
                    .first { $0.accessibilityIdentifier == "air.chat.search" }, "\(bars.name): no Search in More")
                XCTAssertTrue(run(search), "the menu cannot run Search")
                settle(0.8)
                let opened = try XCTUnwrap(person.navigationItem.searchController,
                                           "\(bars.name): Search opened no search")
                assertOnAPlate(opened.searchBar, bars, "the search of a person's chat")
            }
            screens.close()
            do {
                let group = try screens.openGroup(over: "Chats", style: bars.style)
                settle(0.3)
                press(try XCTUnwrap(group.groupSearchItem, "\(bars.name): no Search in a group"))
                settle(0.8)
                let opened = try XCTUnwrap(group.navigationItem.searchController,
                                           "\(bars.name): Search opened no search")
                assertOnAPlate(opened.searchBar, bars, "the search of a group")
            }
            screens.close()
        }

        KQBarCase.restore()
        let plain = UISearchController(searchResultsController: nil)
        plain.searchBar.placeholder = String(localized: "group_messages_search_placeholder")
        let field = plain.searchBar.searchTextField
        func look() -> [UIColor?] {
            return [field.backgroundColor, field.textColor, field.tintColor, field.leftView?.tintColor,
                    plain.searchBar.tintColor]
        }
        let before = look(), hint = field.attributedPlaceholder
        ChatMessageSearch.standFieldOnAPlate(of: plain.searchBar)
        XCTAssertEqual(look(), before, "without bars a plate was laid on the field")
        XCTAssertEqual(field.attributedPlaceholder, hint, "without bars the hint changed")
    }

    // MARK: - Checks

    /// The field of the search `bar` on its plate of the screens, on the side of `bars`, and its Cancel in the bar's
    /// accent.
    private func assertOnAPlate(_ bar: UISearchBar, _ bars: KQBarCase, _ context: String,
                                file: StaticString = #filePath, line: UInt = #line) {
        let field = bar.searchTextField
        let side = bars.traits
        func expect(_ colour: UIColor?, as theme: UIColor, _ what: String) {
            bars.expect(colour, as: theme, on: side, "\(context): \(what)", file: file, line: line)
        }
        expect(field.backgroundColor, as: KQColor.fieldFill, "the plate")
        expect(field.textColor, as: KQColor.ink, "the words")
        expect(field.tintColor, as: KQColor.accent, "the caret")
        expect(field.leftView?.tintColor, as: KQColor.ink2, "the glass")
        let hint = field.attributedPlaceholder ?? NSAttributedString()
        expect(hint.length > 0 ? hint.attribute(.foregroundColor, at: 0, effectiveRange: nil) as? UIColor : nil,
               as: KQColor.ink3, "the hint")
        bars.expect(bar.tintColor, is: .barAccent, "\(context): Cancel", file: file, line: line)
    }

    /// No custom view, a title, an image and an action its target answers, or a menu of its own.
    private func assertStandsInAMenu(_ item: UIBarButtonItem, _ context: String, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertNil(item.customView, "\(context) is a view of its own, which the menu behind \"⋯\" cannot show", file: file, line: line)
        XCTAssertFalse((item.title ?? "").isEmpty, "\(context) has no title to stand in the menu by", file: file, line: line)
        XCTAssertNotNil(item.image, "\(context) has no image", file: file, line: line)
        if let menu = item.menu {
            XCTAssertFalse(menu.children.isEmpty, "\(context) opens an empty menu", file: file, line: line)
            return
        }
        guard let action = item.action, let target = item.target as? NSObject else {
            XCTFail("\(context) has no action", file: file, line: line)
            return
        }
        XCTAssertTrue(target.responds(to: action), "\(context): \(target) does not answer \(action)", file: file, line: line)
    }

    /// The identifier of an element VoiceOver reads. A view is asked itself: on iOS 27.2 a view does not answer a cast to
    /// UIAccessibilityIdentification, so the buttons of the bar were read without theirs (window ihfb, 20.12.2026).
    private func identifier(of element: NSObject) -> String? {
        if let view = element as? UIView {
            return view.accessibilityIdentifier
        }
        return (element as? UIAccessibilityIdentification)?.accessibilityIdentifier
    }

    /// What VoiceOver reads in `root`, in its order: the elements, through the containers that list theirs and the views'
    /// subviews; hidden and transparent views are left out.
    private func spokenElements(in root: NSObject) -> [NSObject] {
        var found: [NSObject] = []
        func walk(_ object: NSObject) {
            if let view = object as? UIView, view.isHidden || view.alpha < 0.01 {
                return
            }
            // UIKit makes a button an element only while an assistive technology runs (MenuAccessibilityTests): a
            // button counts as VoiceOver counts it, the way back in the title of a conversation among them.
            if object.isAccessibilityElement || object is UIButton {
                found.append(object)
                return
            }
            if let elements = object.accessibilityElements {
                elements.compactMap { $0 as? NSObject }.forEach(walk)
                return
            }
            (object as? UIView)?.subviews.forEach(walk)
        }
        walk(root)
        return found
    }

    /// Where the action of `item` stands on `bar`: the bar's item (iOS 26 and before) or its button drawn on the bar
    /// (iOS 27, AirHeaderActions).
    private func actionFrame(of item: UIBarButtonItem, in screen: UIViewController, bar: UINavigationBar) -> CGRect? {
        if let drawn = screen.navigationItem.drawnTrailingActions, let index = drawn.items.firstIndex(where: { $0 === item }) {
            let button = drawn.buttons[index]
            return button.window == nil ? nil : button.convert(button.bounds, to: bar)
        }
        guard #available(iOS 17.0, *) else {
            return nil
        }
        return item.frame(in: bar)
    }

    /// What a press of the item does: its action sent to its target, as the bar and its menu send it.
    private func press(_ item: UIBarButtonItem) {
        guard let action = item.action else {
            return
        }
        UIApplication.shared.sendAction(action, to: item.target, from: item, for: nil)
    }

    /// The action a menu of the bar would run for the title item, when the item has one.
    private func titleAction(of screen: UIViewController) throws -> UIAction? {
        let item = try XCTUnwrap(screen.navigationItem.ownLeftItems.first, "the header has no title")
        guard #available(iOS 16.0, *) else {
            throw XCTSkip("menu representations need iOS 16")
        }
        return item.menuRepresentation as? UIAction
    }

    /// Runs `action` as a menu does: UIKit has no public way to, so the method a menu calls is asked first.
    private func run(_ action: UIAction) -> Bool {
        let selector = NSSelectorFromString("performWithSender:target:")
        guard action.responds(to: selector) else {
            return false
        }
        action.perform(selector, with: nil, with: nil)
        return true
    }

    /// The label of `view` that shows `text`.
    private func label(in view: UIView, text: String) -> UILabel? {
        if let label = view as? UILabel, label.text == text {
            return label
        }
        return view.subviews.lazy.compactMap { self.label(in: $0, text: text) }.first
    }

    private func imageViews(in view: UIView) -> [UIImageView] {
        return view.subviews.flatMap { ([$0 as? UIImageView].compactMap { $0 }) + imageViews(in: $0) }
    }

    private func titleView(of screen: UIViewController) throws -> ChatPrivateTitleView {
        return try XCTUnwrap(screen.navigationItem.leftBarButtonItems?.compactMap { $0.customView as? ChatPrivateTitleView }.first,
                             "the header has no title view")
    }

    /// Lets the main loop run for `seconds`.
    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }
}

/// The screens whose headers the tests look at, each in a profile of the test's own made from the app's classes
/// (OwnCaptionOrderTests), in a window of its own; close() lets them go in the order the app does.
final class HeaderScreens {
    var directories: [URL] = []
    var kept: [AnyObject] = []
    var window: UIWindow?
    var screen: UIViewController?
    /// The person of the last chat opened (openPersonChat), in the test's profile.
    var friend: OCTFriend?

    /// The theme the app loads in the light or in the dark (ThemeAppearance.loadTheme), so the bar and its items take
    /// the colours of the style of the window.
    func theme(_ style: UIUserInterfaceStyle) -> Theme {
        guard style != .unspecified,
              let path = Bundle.main.path(forResource: style == .dark ? "dark-theme" : "default-theme", ofType: "yaml"),
              let yaml = try? String(contentsOfFile: path, encoding: .utf8),
              let theme = try? Theme(yamlString: yaml) else {
            return ThemeAppearance.resolvedTheme()
        }
        return theme
    }

    /// A conversation leaves its window and goes before the submanagers it holds weakly (ChatRowGoneTests).
    func close() {
        if let search = screen?.navigationItem.searchController {
            search.isActive = false
        }
        window?.endEditing(true)
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        screen = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        friend = nil
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
    }

    /// A profile of the test's own, made from the app's classes (OwnCaptionOrderTests).
    func profile() throws -> OCTRealmManager {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("header-bar-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        return realmManager
    }

    /// `screen` in a navigation stack of the app's (KhandaqNavigationController: the kit's bar and its back item), in a
    /// window of its own in the app's scene. With `over`, pushed over a screen of that title with a back button, as the
    /// app shows a conversation over the list.
    func show(_ screen: UIViewController, over list: String? = nil, style: UIUserInterfaceStyle = .unspecified) throws {
        // In the app's scene: a window of no scene never shows, and its screens never appear.
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first, "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(origin: .zero, size: scene.screen.bounds.size)
        window.overrideUserInterfaceStyle = style
        let navigation: UINavigationController
        if let list = list {
            let root = UIViewController()
            root.title = list
            navigation = KhandaqNavigationController(rootViewController: root)
            navigation.pushViewController(screen, animated: false)
        }
        else {
            navigation = KhandaqNavigationController(rootViewController: screen)
        }
        ThemeChrome.apply(to: navigation, theme: theme(style))
        window.rootViewController = navigation
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        self.screen = screen
    }

    /// `connection` and `lastSeen` (seconds since 1970) make the person online or offline since then; `photo` is the
    /// bytes of their photo.
    func openPersonChat(name: String = "Amina", over list: String? = nil, style: UIUserInterfaceStyle = .unspecified,
                        connection: OCTToxConnectionStatus = .none, lastSeen: TimeInterval = 0,
                        photo: Data? = nil) throws -> ChatPrivateController {
        let realmManager = try profile()
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = name
        friend.connectionStatus = connection
        friend.isConnected = connection != .none
        friend.lastSeenOnlineInterval = lastSeen
        friend.avatarData = photo
        self.friend = friend
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = PersonScreenRecorder()
        kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: theme(style), chat: chat, submanagerChats: chats,
                                           submanagerObjects: objects, submanagerFiles: files, submanagerUser: user,
                                           delegate: delegate)
        try show(screen, over: list, style: style)
        return screen
    }

    /// Saved Messages, the chat for yourself, in the test's profile.
    func openSavedMessages(style: UIUserInterfaceStyle = .unspecified) throws -> ChatPrivateController {
        let realmManager = try profile()
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.uniqueIdentifier = "header-bar-saved"
        chat.isSavedMessages = true
        realmManager.add(chat)
        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = PersonScreenRecorder()
        kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: theme(style), chat: chat, submanagerChats: chats,
                                           submanagerObjects: objects, submanagerFiles: files, submanagerUser: user,
                                           delegate: delegate)
        try show(screen, over: "Chats", style: style)
        return screen
    }

    func groupChat(_ realmManager: OCTRealmManager, name: String = "Book club") throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        // Fixed, as the tile takes its tone from the identifier.
        chat.uniqueIdentifier = "header-bar-group-12"
        chat.groupChatIdHex = String(repeating: "7f3a91c0", count: 8)
        chat.isGroup = true
        chat.groupNumber = 12
        chat.groupName = name
        chat.groupPeerCount = 2
        realmManager.add(chat)
        return chat
    }

    func openGroup(delegate: GroupScreenRecorder = GroupScreenRecorder(), groups: OCTSubmanagerGroupsMock = OCTSubmanagerGroupsMock(),
                   name: String = "Book club", over list: String? = nil,
                   style: UIUserInterfaceStyle = .unspecified) throws -> ChatGroupController {
        let screen = try makeGroup(delegate: delegate, groups: groups, name: name, style: style)
        try show(screen, over: list, style: style)
        return screen
    }

    /// A group's screen in the test's profile, not shown yet (pushed by the test).
    func makeGroup(delegate: GroupScreenRecorder = GroupScreenRecorder(), groups: OCTSubmanagerGroupsMock = OCTSubmanagerGroupsMock(),
                   name: String = "Book club", style: UIUserInterfaceStyle = .unspecified) throws -> ChatGroupController {
        let realmManager = try profile()
        let chat = try groupChat(realmManager, name: name)
        let realm: RLMRealm = realmManager.realm
        groups.realm = realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        kept += [groups, objects, friends, chats, user, delegate]
        return ChatGroupController(theme: theme(style), chat: chat, submanagerGroups: groups,
                                   submanagerObjects: objects, submanagerFriends: friends, submanagerChats: chats,
                                   submanagerUser: user, delegate: delegate)
    }

    /// KHANDAQ (task 56, APP-15 level 2b): the list of chats in the test's profile with nothing in it, as the tab of
    /// Chats holds it (AirQrCodesTests), not shown yet.
    func chatList(theme: Theme) throws -> ChatListController {
        let realm: RLMRealm = try profile().realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let friends = OCTSubmanagerFriendsMock()
        friends.realm = realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        kept += [groups, friends, chats, objects, user]
        return ChatListController(theme: theme, submanagerChats: chats, submanagerGroups: groups,
                                  submanagerObjects: objects, submanagerFriends: friends, submanagerUser: user)
    }

    /// `online`: toxcore lists the member online in the group (redesign v2, C06: the dot and the live word).
    func openMemberPrivate(name: String = "Bilal", over list: String? = nil,
                           style: UIUserInterfaceStyle = .unspecified, online: Bool = false) throws -> GroupPeerPrivateController {
        let realmManager = try profile()
        let chat = try groupChat(realmManager)
        let realm: RLMRealm = realmManager.realm
        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        let chatKey = try XCTUnwrap(chat.uniqueIdentifier)
        peer.uniqueIdentifier = "\(chatKey):3"
        peer.chatUniqueIdentifier = chatKey
        peer.peerId = 3
        peer.peerName = name
        peer.peerPublicKeyHex = String(repeating: "b1", count: 32)
        realm.beginWriteTransaction()
        realm.add(peer)
        try realm.commitWriteTransaction()
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        if online {
            groups.onlinePeers[chat.groupNumber] = [3]
        }
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        kept += [groups, objects]
        let screen = GroupPeerPrivateController(theme: theme(style), chat: chat, peer: peer,
                                                submanagerGroups: groups, submanagerObjects: objects)
        try show(screen, over: list, style: style)
        return screen
    }
}

final class PersonScreenRecorder: ChatPrivateControllerDelegate {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {}
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}

/// A pop driven as the swipe back drives it: a transition of the stack whose progress the test sets, given up or ended.
private final class SwipeBack: NSObject, UINavigationControllerDelegate, UIViewControllerAnimatedTransitioning {
    let interaction = UIPercentDrivenInteractiveTransition()

    func navigationController(_ navigationController: UINavigationController,
                              animationControllerFor operation: UINavigationControllerOperation,
                              from fromVC: UIViewController, to toVC: UIViewController) -> UIViewControllerAnimatedTransitioning? {
        return operation == .pop ? self : nil
    }

    func navigationController(_ navigationController: UINavigationController,
                              interactionControllerFor animationController: UIViewControllerAnimatedTransitioning)
        -> UIViewControllerInteractiveTransitioning? {
        return interaction
    }

    func transitionDuration(using transitionContext: UIViewControllerContextTransitioning?) -> TimeInterval {
        return 0.3
    }

    func animateTransition(using context: UIViewControllerContextTransitioning) {
        guard let from = context.view(forKey: .from), let to = context.view(forKey: .to) else {
            context.completeTransition(false)
            return
        }
        context.containerView.insertSubview(to, belowSubview: from)
        to.frame = context.finalFrame(for: context.viewController(forKey: .to) ?? UIViewController())
        UIView.animate(withDuration: transitionDuration(using: context), delay: 0, options: .curveLinear, animations: {
            from.transform = CGAffineTransform(translationX: context.containerView.bounds.width, y: 0)
        }, completion: { _ in
            from.transform = .identity
            context.completeTransition(!context.transitionWasCancelled)
        })
    }
}

private final class PressRecorder: NSObject {
    private(set) var presses = 0

    @objc func pressed() {
        presses += 1
    }
}

final class GroupScreenRecorder: ChatGroupControllerDelegate {
    private(set) var dossierRequests = 0

    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {
        dossierRequests += 1
    }
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}

private final class ContactsRecorder: FriendListControllerDelegate {
    private(set) var adds = 0

    func friendListController(_ controller: FriendListController, didSelectFriend friend: OCTFriend) {}
    func friendListController(_ controller: FriendListController, didSelectRequest request: OCTFriendRequest) {}
    func friendListControllerAddFriend(_ controller: FriendListController) {
        adds += 1
    }
    func friendListController(_ controller: FriendListController, showQRCodeWithText text: String) {}
}

private final class IpadRecorder: PrimaryIpadControllerDelegate {
    private(set) var settings = 0
    private(set) var profiles = 0

    func primaryIpadController(_ controller: PrimaryIpadController, didSelectChat chat: OCTChat) {}
    func primaryIpadController(_ controller: PrimaryIpadController, didRequestGroupInfo chat: OCTChat) {}
    func primaryIpadController(_ controller: PrimaryIpadController, didRequestPersonInfo chat: OCTChat) {}
    func primaryIpadController(_ controller: PrimaryIpadController, didRequestNewGroupWith friend: OCTFriend) {}
    func primaryIpadControllerShowFriends(_ controller: PrimaryIpadController) {}
    func primaryIpadControllerShowSettings(_ controller: PrimaryIpadController) {
        settings += 1
    }
    func primaryIpadControllerShowProfile(_ controller: PrimaryIpadController) {
        profiles += 1
    }
}

/// KHANDAQ (task 56, APP-15 level 2b): the groups of a test whose live audio and video say what the test sets: on and
/// coming in at first. Nothing is pressed, so nothing asks for the microphone or the camera.
private final class LiveGroups: OCTSubmanagerGroupsMock {
    var audioOn = true
    var video: OCTGroupLiveVideoIconState = .incoming

    override func isGroupLiveAudioActive() -> Bool {
        return audioOn
    }

    override func groupLiveVideoIconState(for chat: OCTChat!) -> OCTGroupLiveVideoIconState {
        return video
    }
}
