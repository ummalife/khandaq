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

    override func tearDown() {
        screens.close()
        super.tearDown()
    }

    // MARK: - A person's chat

    /// Redesign v2 (the kit's chat header, as Android's W1): the call and "⋯" at the trailing edge; Search and the video
    /// call in "⋯", which says "More" to VoiceOver.
    func testEveryItemOfTheHeaderOfAPersonStandsInTheMenuOfTheBar() throws {
        let screen = try screens.openPersonChat()
        settle(0.3)
        let items = try XCTUnwrap(screen.navigationItem.rightBarButtonItems, "the header has no buttons")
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
        let items = try XCTUnwrap(screen.navigationItem.rightBarButtonItems).compactMap { $0.accessibilityIdentifier }
        XCTAssertEqual(items, ["air.chat.files", "air.chat.search"])
    }

    /// The glyphs take the colour of their items: grey at rest, the colour of a state (live media on, a video coming
    /// in) when the item has one; the global tint of the app's buttons does not reach the bar's own buttons.
    func testTheGlyphsOfAHeaderTakeTheColourOfTheirItems() throws {
        let screen = try screens.openPersonChat(over: "Chats", style: .dark)
        settle(0.3)
        let bar = try XCTUnwrap(screen.navigationController?.navigationBar)
        let items = try XCTUnwrap(screen.navigationItem.rightBarButtonItems)
        let title = try titleView(of: screen)
        func glyphs() -> [UIImageView] {
            var found: [UIImageView] = []
            func walk(_ view: UIView) {
                // The buttons' glyphs, not the glyphs of the title (its tile, the timer of auto-delete).
                if let glyph = view as? UIImageView, glyph.image?.renderingMode == .alwaysTemplate, !glyph.isDescendant(of: title),
                   glyph.convert(glyph.bounds, to: bar).midX > bar.bounds.midX {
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
        let items = try XCTUnwrap(screen.navigationItem.rightBarButtonItems, "the header has no buttons")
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
        let video = try XCTUnwrap(screen.navigationItem.rightBarButtonItems?.first { $0.accessibilityIdentifier == "air.group.liveVideo" })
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
            XCTAssertEqual(title.bounds.width - frame.maxX, KQSpace.x4, accuracy: 0.5, "\(kind): something stands after the name")
            let glyphs = imageViews(in: title).filter { !$0.isHidden && $0.alpha > 0 && $0.window != nil &&
                $0.convert($0.bounds, to: title).minX >= frame.minX }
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
            XCTAssertEqual(back.convert(back.bounds, to: title).minX, 0, accuracy: 0.5, "\(kind): the arrow is not at the start")
            let name = try XCTUnwrap(elements.last as? UIAccessibilityElement, kind)
            XCTAssertEqual(name.accessibilityLabel, title.name, kind)
            XCTAssertEqual(name.accessibilityIdentifier, "air.chat.title", kind)
            XCTAssertEqual(name.accessibilityFrameInContainerSpace.minX, ChatPrivateTitleView.backWidth, accuracy: 0.5, kind)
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

    /// KHANDAQ (19.12.2026, the RTL audit): the chevron of the way back, the stack's item and the one in the title of a
    /// conversation, is drawn as it runs left to right, pointing left, and marked to mirror, whatever the direction of
    /// the moment it is made in; the view that shows it in a right-to-left bar turns it to point right, once. On a phone
    /// in Arabic it was drawn already mirrored, then mirrored again: it pointed left on the right of every bar. Run in a
    /// process started in Arabic too (xcodebuild -testLanguage ar), where the catalog gives its right-to-left look.
    func testTheWayBackPointsToTheStartOfTheLanguage() throws {
        for direction in [UITraitEnvironmentLayoutDirection.leftToRight, .rightToLeft] {
            let moment = UITraitCollection(traitsFrom: [UITraitCollection.current, UITraitCollection(layoutDirection: direction)])
            var made: UIImage?
            moment.performAsCurrent {
                made = AirIcon.image("chevron-left", side: StackBack.side)
            }
            let chevron = try XCTUnwrap(made, "no chevron")
            XCTAssertTrue(chevron.flipsForRightToLeftLayoutDirection, "\(direction.rawValue): the chevron does not turn right to left")
            let (tip, ends) = try tipAndEnds(of: chevron)
            XCTAssertLessThan(tip, ends, "\(direction.rawValue): the chevron is drawn pointing right, so a right-to-left bar shows it pointing left")
        }
        XCTAssertTrue(StackBack.makeItem(target: nil, action: #selector(UIView.layoutIfNeeded)).image?.flipsForRightToLeftLayoutDirection ?? false)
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
                let items = screen.navigationItem.rightBarButtonItems ?? []
                XCTAssertEqual(items.count, 2, context)
                XCTAssertNil(screen.navigationItem.overflowPresentationSource, "\(context): buttons in the menu behind \"⋯\"")
                let title = try titleView(of: screen)
                let titleFrame = title.convert(title.bounds, to: bar)
                for item in items {
                    let button = item.accessibilityLabel ?? "?"
                    guard let frame = item.frame(in: bar), !frame.isNull, !frame.isEmpty else {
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

    // MARK: - Checks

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
        let realmManager = try profile()
        let chat = try groupChat(realmManager, name: name)
        let realm: RLMRealm = realmManager.realm
        groups.realm = realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        kept += [groups, objects, friends, chats, user, delegate]
        let screen = ChatGroupController(theme: theme(style), chat: chat, submanagerGroups: groups,
                                         submanagerObjects: objects, submanagerFriends: friends, submanagerChats: chats,
                                         submanagerUser: user, delegate: delegate)
        try show(screen, over: list, style: style)
        return screen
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
