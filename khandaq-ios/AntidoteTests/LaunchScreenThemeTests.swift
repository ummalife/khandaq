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
        XCTAssertEqual(launch["UIImageName"] as? String, "login-logo")
        XCTAssertNotNil(UIColor(named: "LaunchBackground"), "the color of the launch screen is not in the catalog")
        XCTAssertNotNil(UIImage(named: "login-logo"), "the logo of the launch screen is not in the catalog")
    }

    /// The plate of the launch screen is the plate of the placeholder, light and dark: only the logo moves between them.
    func testTheLaunchScreenHasThePlateOfThePlaceholder() throws {
        let launchColor = try XCTUnwrap(UIColor(named: "LaunchBackground"))
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(userInterfaceStyle: style)
            assertSame(launchColor.resolvedColor(with: traits),
                       ThemeAppearance.placeholderBackgroundColor.resolvedColor(with: traits),
                       "the launch screen and the placeholder differ in the \(style == .dark ? "dark" : "light") appearance")
        }
        let dark = try theme(dark: true).colorForType(.NormalBackground)
        assertSame(launchColor.resolvedColor(with: UITraitCollection(userInterfaceStyle: .dark)), dark,
                   "the dark launch screen is not the plate of the dark theme")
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
            let logo = try XCTUnwrap(placeholder.view.subviews.compactMap { $0 as? UIImageView }.first,
                                     "no logo in the placeholder")
            let frame = logo.convert(logo.bounds, to: nil)
            XCTAssertEqual(frame.width, picture.size.width, accuracy: 0.5, "the logo's width in a \(name) window")
            XCTAssertEqual(frame.height, picture.size.height, accuracy: 0.5, "the logo's height in a \(name) window")
            XCTAssertEqual(frame.midX, bounds.midX, accuracy: 0.5, "the logo off the middle across in a \(name) window")
            XCTAssertEqual(frame.midY, bounds.midY, accuracy: 0.5, "the logo off the middle down in a \(name) window")
            let spinner = try XCTUnwrap(placeholder.view.subviews.compactMap { $0 as? UIActivityIndicatorView }.first)
            let label = try XCTUnwrap(placeholder.view.subviews.compactMap { $0 as? UILabel }.first)
            XCTAssertGreaterThanOrEqual(spinner.frame.minY, logo.frame.maxY,
                                        "the spinner over the logo in a \(name) window")
            XCTAssertGreaterThanOrEqual(label.frame.minY, spinner.frame.maxY,
                                        "the words over the spinner in a \(name) window")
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
                       theme.colorForType(.NormalBackground), "the plate of the placeholder in a \(name) window")
            let label = try XCTUnwrap(placeholder.view.subviews.compactMap { $0 as? UILabel }.first)
            assertSame(label.textColor.resolvedColor(with: traits), theme.colorForType(.EmptyScreenPlaceholderText),
                       "the words of the placeholder in a \(name) window")
            assertSame(try XCTUnwrap(window?.backgroundColor).resolvedColor(with: traits),
                       theme.colorForType(.NormalBackground), "the window under the placeholder in a \(name) window")
        }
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
