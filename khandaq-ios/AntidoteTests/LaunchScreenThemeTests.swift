// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #108): the screen iOS shows while the app starts, and the placeholder the app shows next, are in the
/// dark theme on a dark phone. The launch screen came from a storyboard whose named color was compiled into its plate
/// as plain white, while its logo followed the phone: a white screen with the logo for the dark, which then faded into
/// the dark placeholder.
final class LaunchScreenThemeTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    /// iOS draws the launch screen from the catalog of the app, in the appearance of the phone: the color and the
    /// logo, each with its dark variant.
    func testTheLaunchScreenComesFromTheCatalogOfTheApp() throws {
        XCTAssertNil(Bundle.main.object(forInfoDictionaryKey: "UILaunchStoryboardName"),
                     "the launch screen is still a storyboard, whose plate is compiled to one color")
        let launch = try XCTUnwrap(Bundle.main.object(forInfoDictionaryKey: "UILaunchScreen") as? [String: Any],
                                   "no launch screen in Info.plist")
        XCTAssertEqual(launch["UIColorName"] as? String, "LaunchBackground")
        // KHANDAQ (launch, 18.12.2026): the app's tile, Pine on light and Night on dark, on the kit's bg.
        XCTAssertEqual(launch["UIImageName"] as? String, LaunchTileView.imageName)
        XCTAssertNotNil(UIColor(named: "LaunchBackground"), "the color of the launch screen is not in the catalog")
        var pictures: [Data] = []
        for style in [UIUserInterfaceStyle.light, .dark] {
            let picture = try XCTUnwrap(UIImage(named: LaunchTileView.imageName, in: Bundle.main,
                                                compatibleWith: UITraitCollection(userInterfaceStyle: style)),
                                        "the tile of the launch screen is not in the catalog")
            XCTAssertEqual(picture.size, CGSize(width: 120, height: 120), "the tile is not 120 points")
            pictures.append(try XCTUnwrap(UIImagePNGRepresentation(picture)))
        }
        XCTAssertNotEqual(pictures[0], pictures[1], "the dark launch screen has the light tile")
    }

    /// The plate of the launch screen is the plate of the placeholder, light and dark: only the logo moves between them.
    func testTheLaunchScreenHasThePlateOfThePlaceholder() throws {
        let launchColor = try XCTUnwrap(UIColor(named: "LaunchBackground"))
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(userInterfaceStyle: style)
            // KHANDAQ (launch, 18.12.2026): the kit's bg, the ground of the placeholder.
            assertSame(launchColor.resolvedColor(with: traits), ThemeAppearance.launchBackgroundColor.resolvedColor(with: traits),
                       "the launch screen and the placeholder differ in the \(style == .dark ? "dark" : "light") appearance")
        }
        assertSame(launchColor.resolvedColor(with: UITraitCollection(userInterfaceStyle: .light)),
                   UIColor(red: 0xed / 255, green: 0xf3 / 255, blue: 0xf1 / 255, alpha: 1), "the light launch screen is not bg")
        assertSame(launchColor.resolvedColor(with: UITraitCollection(userInterfaceStyle: .dark)),
                   UIColor(red: 0x15 / 255, green: 0x1d / 255, blue: 0x26 / 255, alpha: 1), "the dark launch screen is not bg")
    }

    /// The logo of the placeholder stands where the launch screen left it, light and dark: at the size of the launch
    /// screen's picture and in the middle of the whole window, so it does not move as the app takes over (16.12.2026:
    /// it stood 36 points higher and 240 points wide, and jumped up and shrank at every start). The spinner and the
    /// words come under it.
    func testTheLogoOfThePlaceholderStaysWhereTheLaunchScreenLeftIt() throws {
        let launch = try XCTUnwrap(Bundle.main.object(forInfoDictionaryKey: "UILaunchScreen") as? [String: Any],
                                   "no launch screen in Info.plist")
        XCTAssertEqual(launch["UIImageRespectsSafeAreaInsets"] as? Bool, false,
                       "the launch screen centres its picture in the safe area, the placeholder in the whole window")
        let pictureName = try XCTUnwrap(launch["UIImageName"] as? String)
        for style in [UIUserInterfaceStyle.light, .dark] {
            let name = style == .dark ? "dark" : "light"
            let placeholder = try showPlaceholder(in: style)
            let bounds = try XCTUnwrap(window).bounds
            let picture = try XCTUnwrap(UIImage(named: pictureName, in: Bundle.main,
                                                compatibleWith: UITraitCollection(userInterfaceStyle: style)))
            let logo = try XCTUnwrap((placeholder as? LaunchPlaceholderController)?.tileView.tile, "no tile in the placeholder")
            let frame = logo.convert(logo.bounds, to: nil)
            XCTAssertEqual(frame.width, picture.size.width, accuracy: 0.5, "the logo's width in a \(name) window")
            XCTAssertEqual(frame.height, picture.size.height, accuracy: 0.5, "the logo's height in a \(name) window")
            XCTAssertEqual(frame.midX, bounds.midX, accuracy: 0.5, "the logo off the middle across in a \(name) window")
            XCTAssertEqual(frame.midY, bounds.midY, accuracy: 0.5, "the logo off the middle down in a \(name) window")
            // KHANDAQ (launch, 18.12.2026): no words; the spinner under the tile only once a start takes a while.
            let spinner = try XCTUnwrap(placeholder.view.subviews.compactMap { $0 as? UIActivityIndicatorView }.first)
            XCTAssertGreaterThanOrEqual(spinner.convert(spinner.bounds, to: nil).minY, frame.maxY,
                                        "the spinner over the tile in a \(name) window")
            XCTAssertFalse(spinner.isAnimating, "the spinner shows at once in a \(name) window")
            XCTAssertEqual(spinner.accessibilityLabel, String(localized: "launch_loading"))
            XCTAssertTrue(placeholder.view.subviews.compactMap { $0 as? UILabel }.isEmpty, "words in the placeholder")
        }
    }

    /// The placeholder takes the appearance of the window it is shown in, whatever UIScreen.main says of the phone.
    func testThePlaceholderIsInTheAppearanceOfItsWindow() throws {
        for style in [UIUserInterfaceStyle.dark, .light] {
            let placeholder = try showPlaceholder(in: style)
            let traits = placeholder.view.traitCollection
            XCTAssertEqual(traits.userInterfaceStyle, style)
            let theme = try self.theme(dark: style == .dark)
            let name = style == .dark ? "dark" : "light"
            assertSame(try XCTUnwrap(placeholder.view.backgroundColor).resolvedColor(with: traits),
                       ThemeAppearance.launchBackgroundColor.resolvedColor(with: traits),
                       "the plate of the placeholder in a \(name) window")
            assertSame(try XCTUnwrap(window?.backgroundColor).resolvedColor(with: traits),
                       theme.colorForType(.NormalBackground), "the window under the placeholder in a \(name) window")
        }
    }

    /// KHANDAQ (launch, 18.12.2026): the first screen comes under the placeholder's fade, which takes no touch and goes
    /// by itself; a screen that follows another screen comes without it.
    func testTheFirstScreenComesUnderTheFadeOfThePlaceholder() throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = AirWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        self.window = window
        window.rootViewController = UIStoryboard(name: "LaunchPlaceholderBoard", bundle: Bundle.main)
            .instantiateViewController(withIdentifier: "LaunchPlaceholderController")
        window.isHidden = false
        XCTAssertNil(curtain(in: window), "a fade before the first screen")

        window.rootViewController = UIViewController()
        let curtain = try XCTUnwrap(self.curtain(in: window), "the first screen came without the fade")
        XCTAssertFalse(curtain.isUserInteractionEnabled, "the fade takes the first screen's touches")
        XCTAssertTrue(window.subviews.last === curtain, "the fade is under the first screen")
        let deadline = Date().addingTimeInterval(2)
        while self.curtain(in: window) != nil && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertNil(self.curtain(in: window), "the fade stayed")

        window.rootViewController = UIViewController()
        XCTAssertNil(self.curtain(in: window), "a fade between two screens")
    }

    /// KHANDAQ (brand, 18.12.2026): the lock shows the launch screen's tile in its Night form whatever the phone's
    /// appearance (its ground is dark in both), 74 points where the kit's PIN screen has the profile's photo; the old
    /// wordmark is gone from the catalog.
    func testTheLockShowsTheNightTileOfTheLaunchScreen() throws {
        XCTAssertNil(UIImage(named: "login-logo"), "the old wordmark is still in the catalog")
        let night = try XCTUnwrap(UIImage(named: LaunchTileView.imageName, in: Bundle.main,
                                          compatibleWith: UITraitCollection(userInterfaceStyle: .dark)))
        let nightPicture = try XCTUnwrap(UIImagePNGRepresentation(night))
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        for style in [UIUserInterfaceStyle.light, .dark] {
            window?.isHidden = true
            let window = UIWindow(windowScene: scene)
            window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            window.overrideUserInterfaceStyle = style
            let lock = EnterPinController(theme: ThemeAppearance.resolvedTheme(), state: .unlock, lock: true)
            lock.showLogo = true
            window.rootViewController = lock
            window.isHidden = false
            self.window = window
            lock.view.layoutIfNeeded()
            let tiles = imageViews(in: lock.view).filter { !$0.isHidden && $0.image?.imageAsset != nil &&
                $0.image?.size == night.size }
            let tile = try XCTUnwrap(tiles.first, "no tile on the lock in a \(style == .dark ? "dark" : "light") window")
            XCTAssertEqual(tile.bounds.width, EnterPinController.tileSide, accuracy: 0.5)
            XCTAssertEqual(tile.bounds.height, EnterPinController.tileSide, accuracy: 0.5)
            XCTAssertEqual(EnterPinController.tileSide, 74)
            let shown = try XCTUnwrap(tile.image?.imageAsset?.image(with: tile.traitCollection))
            XCTAssertEqual(UIImagePNGRepresentation(shown), nightPicture, "the lock's tile is not Night")
        }
    }

    private func imageViews(in view: UIView) -> [UIImageView] {
        return view.subviews.flatMap { subview -> [UIImageView] in
            (subview as? UIImageView).map { [$0] + imageViews(in: $0) } ?? imageViews(in: subview)
        }
    }

    private func curtain(in window: UIWindow) -> UIView? {
        return window.subviews.first { $0.accessibilityIdentifier == "air.launch.curtain" }
    }

    /// The dark or the light theme of the app, read from its file.
    private func theme(dark: Bool) throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: dark ? "dark-theme" : "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    private func showPlaceholder(in style: UIUserInterfaceStyle) throws -> UIViewController {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        window?.isHidden = true
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.overrideUserInterfaceStyle = style
        window.backgroundColor = ThemeAppearance.placeholderBackgroundColor
        let placeholder = UIStoryboard(name: "LaunchPlaceholderBoard", bundle: Bundle.main)
            .instantiateViewController(withIdentifier: "LaunchPlaceholderController")
        window.rootViewController = placeholder
        window.isHidden = false
        placeholder.view.layoutIfNeeded()
        self.window = window
        return placeholder
    }

    private func assertSame(_ color: UIColor, _ expected: UIColor, _ message: String,
                            file: StaticString = #filePath, line: UInt = #line) {
        var actual: (CGFloat, CGFloat, CGFloat, CGFloat) = (0, 0, 0, 0)
        var wanted: (CGFloat, CGFloat, CGFloat, CGFloat) = (0, 0, 0, 0)
        XCTAssertTrue(color.getRed(&actual.0, green: &actual.1, blue: &actual.2, alpha: &actual.3), message,
                      file: file, line: line)
        XCTAssertTrue(expected.getRed(&wanted.0, green: &wanted.1, blue: &wanted.2, alpha: &wanted.3), message,
                      file: file, line: line)
        let tolerance: CGFloat = 1.5 / 255
        XCTAssertEqual(actual.0, wanted.0, accuracy: tolerance, "\(message): red", file: file, line: line)
        XCTAssertEqual(actual.1, wanted.1, accuracy: tolerance, "\(message): green", file: file, line: line)
        XCTAssertEqual(actual.2, wanted.2, accuracy: tolerance, "\(message): blue", file: file, line: line)
        XCTAssertEqual(actual.3, wanted.3, accuracy: tolerance, "\(message): alpha", file: file, line: line)
    }
}
