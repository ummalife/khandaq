// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C12, the kit's .km-banner; Android AirBandView after cc0188dde): the in-app band of another chat as
 the kit's card: the surface at the phone card's radius with the hairline in the line colour, the tile of a row (44) with
 its corners at 34 % of its side, the chat at the label's size and 600, "sender: text" under it in the second ink, the
 close at the end in a target of 44. The band stays one element for VoiceOver, a button named by its words, with the close
 as its action Close and the escape; the close and the action put it away, and a tap on the close opens nothing.
 */
final class InAppBandTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testTheBandOfAMessageIsTheKitsCard() throws {
        let band = try shown(NotificationBannerView(title: "Book club", body: "Zaid: Take me too!",
                                                    tile: .group(initials: "BC", tone: 2), photo: nil,
                                                    hint: String(localized: "air_banner_hint")))
        let card = try XCTUnwrap(band.subviews.first)
        XCTAssertEqual(card.backgroundColor, KQColor.surface, "the band is not on the surface")
        XCTAssertEqual(card.layer.cornerRadius, KQRadius.cardPhone)
        XCTAssertEqual(band.layer.cornerRadius, KQRadius.cardPhone, "the shadow is not of the card's shape")
        XCTAssertEqual(card.layer.borderWidth, KQStroke.hairline, "no hairline round the band")
        let line = try XCTUnwrap(card.layer.borderColor)
        XCTAssertTrue(CFEqual(line, KQColor.line.resolvedColor(with: band.traitCollection).cgColor), "the hairline is not the line")

        let tile = try XCTUnwrap(band.subviews.compactMap { $0 as? AirTileView }.first)
        XCTAssertFalse(tile.isHidden)
        XCTAssertEqual(tile.bounds.size, CGSize(width: KQSize.tileRow, height: KQSize.tileRow))
        XCTAssertEqual(tile.currentCornerRadius, KQSize.tileRow * KQRatio.avatarCorner, accuracy: 0.001)

        let labels = band.subviews.compactMap { $0 as? UILabel }
        XCTAssertEqual(labels.map { $0.text }, ["Book club", "Zaid: Take me too!"])
        XCTAssertEqual(labels[0].font, KQFont.font(.label, weight: 600))
        XCTAssertEqual(labels[0].textColor, KQColor.ink)
        XCTAssertEqual(labels[1].font, KQFont.font(.label, weight: 400))
        XCTAssertEqual(labels[1].textColor, KQColor.ink2)

        let close = band.closeButton
        XCTAssertTrue(close.isDescendant(of: band))
        XCTAssertGreaterThanOrEqual(close.bounds.width, KQSize.targetIos)
        XCTAssertGreaterThanOrEqual(close.bounds.height, KQSize.targetIos)
        let closeFrame = close.convert(close.bounds, to: band)
        XCTAssertGreaterThan(closeFrame.minX, labels[0].convert(labels[0].bounds, to: band).maxX - 0.5,
                             "the close is not at the end of the words")
        XCTAssertEqual(closeFrame.maxX, band.bounds.maxX - KQSpace.x4, accuracy: 0.5)
    }

    func testTheBandIsOneElementWithCloseAsItsAction() throws {
        var opened = 0
        var dismissed = 0
        let band = try shown(NotificationBannerView(title: "Amina Safina", body: "See you at the station",
                                                    tile: .person(initials: "AS", tone: 4), photo: nil,
                                                    hint: String(localized: "air_banner_hint")))
        band.onTap = { opened += 1 }
        band.onDismiss = { dismissed += 1 }

        XCTAssertTrue(band.isAccessibilityElement)
        XCTAssertEqual(band.accessibilityIdentifier, "air.banner")
        XCTAssertEqual(band.accessibilityLabel, "Amina Safina, See you at the station")
        XCTAssertNotEqual(band.accessibilityTraits & UIAccessibilityTraitButton, 0)
        XCTAssertFalse(band.closeButton.isAccessibilityElement, "the close is read apart from the band")
        let actions = band.accessibilityCustomActions ?? []
        XCTAssertEqual(actions.map { $0.name }, [String(localized: "own_name_banner_close")])
        XCTAssertEqual(band.closeButton.accessibilityLabel, String(localized: "own_name_banner_close"))

        // The action Close, the close, and the escape put the band away; none of them opens the chat.
        let action = try XCTUnwrap(actions.first)
        XCTAssertEqual(action.actionHandler?(action), true)
        band.closeButton.sendActions(for: .touchUpInside)
        XCTAssertTrue(band.accessibilityPerformEscape())
        XCTAssertEqual(dismissed, 3)
        XCTAssertEqual(opened, 0)
        XCTAssertTrue(band.accessibilityActivate())
        XCTAssertEqual(opened, 1)

        // A tap on the close goes to the close, anywhere else to the band.
        let close = band.closeButton.convert(band.closeButton.bounds, to: band)
        XCTAssertFalse(band.opens(at: CGPoint(x: close.midX, y: close.midY)))
        XCTAssertTrue(band.opens(at: CGPoint(x: KQSpace.x24, y: band.bounds.midY)))
    }

    func testTheCloseOfTheBandsWindowPutsTheBandAway() {
        let window = NotificationWindow()
        var opened = false
        window.showBanner(title: "Amina Safina", body: "See you at the station",
                          tile: .person(initials: "AS", tone: 4), photo: nil,
                          hint: String(localized: "air_banner_hint")) { opened = true }
        XCTAssertFalse(window.isHidden)
        let band = window.subviews.compactMap { $0 as? NotificationBannerView }.first
        band?.closeButton.sendActions(for: .touchUpInside)
        let deadline = Date().addingTimeInterval(3)
        while !window.isHidden && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertTrue(window.isHidden, "the close left the band up")
        XCTAssertFalse(opened, "the close opened the chat")
    }

    /// KHANDAQ (redesign v2, C12; main, 17.12.2026; Android AirBandUnderBarTest): the band stands under the screen's
    /// top bar, which stays in sight; under the safe area where no bar shows, a hidden bar or one low on the screen
    /// counting for nothing.
    func testTheBandStandsUnderTheScreensTopBar() throws {
        let band = NotificationWindow()
        band.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        let screen = UIViewController()
        let navigation = UINavigationController(rootViewController: screen)
        // The app's window in the scene of the band's, as the app's own is.
        let app = UIWindow(frame: band.frame)
        app.windowScene = band.windowScene
        app.rootViewController = navigation
        app.isHidden = false
        window = app
        app.layoutIfNeeded()
        let bar = navigation.navigationBar
        let barBottom = bar.convert(bar.bounds, to: app).maxY
        XCTAssertNotNil(band.windowScene, "the band's window is in no scene")
        XCTAssertGreaterThan(barBottom, band.safeAreaInsets.top, "the bar is not under the safe area")
        XCTAssertEqual(band.bandTop(over: [app]), max(band.safeAreaInsets.top, barBottom), accuracy: 0.5,
                       "the band does not stand under the top bar")

        // A bar low on the screen (a sheet's, a toolbar's) is no top bar.
        let low = UINavigationBar(frame: CGRect(x: 0, y: 600, width: 390, height: 44))
        screen.view.addSubview(low)
        XCTAssertEqual(band.bandTop(over: [app]), max(band.safeAreaInsets.top, barBottom), accuracy: 0.5)

        // No bar shown: the safe area.
        navigation.setNavigationBarHidden(true, animated: false)
        app.layoutIfNeeded()
        XCTAssertEqual(band.bandTop(over: [app]), band.safeAreaInsets.top, accuracy: 0.5,
                       "a hidden bar keeps the band down")
        XCTAssertEqual(band.bandTop(over: []), band.safeAreaInsets.top, accuracy: 0.5)
    }

    // MARK: - Helpers

    /// The band laid out at the width of a phone's band, in a window, as the band's window shows it.
    private func shown(_ band: NotificationBannerView) throws -> NotificationBannerView {
        let controller = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 140))
        window.rootViewController = controller
        window.isHidden = false
        self.window = window
        controller.view.addSubview(band)
        band.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            band.topAnchor.constraint(equalTo: controller.view.topAnchor, constant: KQSpace.x8),
            band.leadingAnchor.constraint(equalTo: controller.view.leadingAnchor, constant: KQSpace.x12),
            band.trailingAnchor.constraint(equalTo: controller.view.trailingAnchor, constant: -KQSpace.x12),
        ])
        controller.view.layoutIfNeeded()
        controller.view.layoutIfNeeded()
        return band
    }
}

/**
 KHANDAQ (docs/SPOKEN.md sections 4 and 5, APP-13; Android AirBandView.sayCome): the in-app band of a new message, a
 request or an invitation says its words once it came down and stands in sight: the sender and then the text, with the
 comma of the language, as the band is read. Nothing on its way down, nothing of a band that another took the place of
 or that was put away on its way, nothing more as it goes; the same words in a band of their own are said again. They
 are said after what the screen reader is saying, never over it, as a polite live region on Android: the band is a
 change of the other side. Under a lock: LockQuietTests.

 What the bands tell a screen reader is heard in one place (`listen`), with whether the way down of the band was over.
 */
final class InAppBandSpeechTests: XCTestCase {
    private var windows: [NotificationWindow] = []
    /// What the bands told a screen reader, in order.
    private var heard: [String] = []
    /// For each of `heard`: whether the way down of the last band shown was over then.
    private var cameDown: [Bool] = []
    /// For each of `heard`: whether it was to be said after what the screen reader is saying.
    private var queued: [Bool] = []
    /// When the test showed its last band.
    private var shownAt = Date.distantPast
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown, "a lock of another test is still up")
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        heard = []
        cameDown = []
        queued = []
        listen()
    }

    override func tearDown() {
        for window in windows {
            window.dismissBanner(animated: false)
            window.isHidden = true
        }
        windows = []
        stopListening()
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    /// A band says the sender and then the text once it came down, and nothing more while it shows and as it goes.
    func testABandSaysItsWordsOnceItCameDown() {
        speak("en")
        let window = bandWindow()
        show(in: window, title: "Amina Safina", body: "See you at the station", tile: .person(initials: "AS", tone: 4),
             hint: String(localized: "air_banner_hint"))
        XCTAssertEqual(heard, [], "the band spoke as it showed, before it came down")

        waitUntil("the band said its words") { !self.heard.isEmpty }
        XCTAssertEqual(heard, ["Amina Safina, See you at the station"])
        XCTAssertEqual(cameDown, [true], "the band spoke on its way down")
        XCTAssertEqual(queued, [true], "the band spoke over what the screen reader was saying")

        window.dismissBanner(animated: true)
        waitUntil("the band went") { window.isHidden }
        XCTAssertEqual(heard, ["Amina Safina, See you at the station"], "the band said its words again")
    }

    /// The band of a request and the band of an invitation say their words the same way, each once.
    func testTheBandsOfARequestAndAnInvitationSayTheirWordsOnce() {
        speak("en")
        let window = bandWindow()
        let request = String(localized: "notification_incoming_contact_request")
        show(in: window, title: request, body: "Hello, it is Yusuf from the course", tile: .pending,
             hint: NotificationAction.openRequest(requestUniqueIdentifier: "r").bandHint)
        waitUntil("the request said its words") { !self.heard.isEmpty }

        let invitation = String(localized: "notification_group_invite_format", NameDisplay.isolate("Book club"))
        show(in: window, title: "Amina Safina", body: invitation, tile: .person(initials: "AS", tone: 4),
             hint: NotificationAction.openGroupInvite(inviteIdentifier: "i").bandHint)
        waitUntil("the invitation said its words") { self.heard.count > 1 }
        XCTAssertEqual(heard, [request + ", Hello, it is Yusuf from the course", "Amina Safina, " + invitation])
        XCTAssertEqual(cameDown, [true, true], "a band spoke on its way down")
    }

    /// A band that another took the place of on its way down says nothing, nor one put away on its way.
    func testABandThatDidNotComeDownSaysNothing() {
        speak("en")
        let window = bandWindow()
        show(in: window, title: "Yusuf", body: "Are you coming?")
        show(in: window, title: "Amina Safina", body: "See you at the station")
        waitUntil("the second band said its words") { !self.heard.isEmpty }
        // The way down of the first one is over too by then.
        settle(KQMotion.layout * 2)
        XCTAssertEqual(heard, ["Amina Safina, See you at the station"], "a band replaced on its way down spoke")

        window.dismissBanner(animated: false)
        heard = []
        cameDown = []
        queued = []
        show(in: window, title: "Yusuf", body: "I am here")
        window.dismissBanner(animated: true)
        waitUntil("the band went") { window.isHidden }
        settle(KQMotion.layout * 2)
        XCTAssertEqual(heard, [], "a band put away on its way down spoke")
    }

    /// The same words in a band of their own are said again (SPOKEN.md section 4).
    func testTheSameWordsInANewBandAreSaidAgain() {
        speak("en")
        let window = bandWindow()
        for round in 1...2 {
            show(in: window, title: "Amina Safina", body: "See you at the station")
            waitUntil("band \(round) said its words") { self.heard.count >= round }
            window.dismissBanner(animated: false)
        }
        XCTAssertEqual(heard, ["Amina Safina, See you at the station", "Amina Safina, See you at the station"])
    }

    /// In Arabic the band says its words with the comma of Arabic (SPOKEN.md section 1).
    func testInArabicTheBandSaysItsWordsWithTheArabicComma() {
        speak("ar")
        let window = bandWindow()
        show(in: window, title: "أمينة صافينا", body: "أراك في المحطة")
        waitUntil("the band said its words") { !self.heard.isEmpty }
        XCTAssertEqual(heard, ["أمينة صافينا\u{060C} أراك في المحطة"])
    }

    // MARK: - Helpers

    private func speak(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    /// The one place the tests hear what the bands say.
    private func listen() {
        postBefore = NotificationWindow.post
        NotificationWindow.post = { [weak self] notification, argument in
            guard let self = self, notification == UIAccessibilityAnnouncementNotification else {
                return
            }
            let words = argument as? NSAttributedString
            self.heard.append(words?.string ?? (argument as? String) ?? String(describing: argument))
            self.cameDown.append(Date().timeIntervalSince(self.shownAt) >= KQMotion.duration(KQMotion.layout) - 0.01)
            self.queued.append(words.map { $0.isEqual(to: TheirVideosAskedFor.queued($0.string)) } ?? false)
        }
    }

    private func stopListening() {
        if let post = postBefore {
            NotificationWindow.post = post
        }
        postBefore = nil
    }

    /// A window of the band of the test's own, in the app's scene; it goes at the end of the test.
    private func bandWindow() -> NotificationWindow {
        let window = NotificationWindow()
        windows.append(window)
        return window
    }

    /// A band shown in `window` as the app shows one, held up until the test puts it away; the time it showed kept.
    private func show(in window: NotificationWindow, title: String, body: String, tile: AirTileView.Style? = nil,
                      hint: String = "") {
        shownAt = Date()
        window.showBanner(title: title, body: body, tile: tile, photo: nil, hint: hint, seconds: 60) {}
    }

    private func waitUntil(_ what: String, file: StaticString = #filePath, line: UInt = #line,
                           _ condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(3)
        while !condition() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
        XCTAssertTrue(condition(), "not in 3 s: \(what)", file: file, line: line)
    }

    private func settle(_ seconds: TimeInterval) {
        RunLoop.current.run(until: Date().addingTimeInterval(seconds))
    }
}
