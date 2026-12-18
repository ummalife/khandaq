// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import TOCropViewController
import XCTest
@testable import Antidote

/// KHANDAQ (09.12.2026): UIKit has no words of its own in 18 of the app's 37 languages (fa, uz, ky, tg, az, tk, bs, sq,
/// sw, am, so, ha, ps, ku, pnb, sd, ug, yo) and says them in English there; nor does it follow a language picked in the
/// app. Our own controls never show a word of the system: the back button is the chevron alone, named in our words, and
/// the items of our bars and the button of a row slid open say our words.
final class SystemWordsTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: AppLanguage.systemLanguagesKey)
        AppLanguage.set("sd")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: AppLanguage.systemLanguagesKey)
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    /// A screen with another over it gives that one only the chevron, named by its title or by our "Back", in every
    /// way a stack of the app takes screens: pushed, set whole, set through its property.
    func testAScreenUnderAnotherGivesOnlyTheChevronInOurWords() {
        let back = String(localized: "air_back")
        XCTAssertEqual(back, "واپس", "the words of Sindhi")

        let untitled = UIViewController()
        let titled = UIViewController()
        titled.title = "رابطا"
        let sheet = PortraitNavigationController(rootViewController: untitled)
        sheet.pushViewController(titled, animated: false)
        sheet.pushViewController(UIViewController(), animated: false)
        expectChevron(untitled, named: back, "an untitled screen pushed over")
        expectChevron(titled, named: nil, "a titled screen pushed over")

        let coordinator = ActiveSessionNavigationCoordinator(theme: ThemeAppearance.resolvedTheme())
        let first = UIViewController()
        let second = UIViewController()
        let top = UIViewController()
        coordinator.navigationController.setViewControllers([first, second, top], animated: false)
        expectChevron(first, named: back, "the first of a stack set whole")
        expectChevron(second, named: back, "the second of a stack set whole")
        XCTAssertEqual(top.navigationItem.backButtonDisplayMode, .default, "the top screen has nothing over it")
        XCTAssertNil(top.navigationItem.backButtonTitle, "the top screen has nothing over it")

        let below = UIViewController()
        coordinator.navigationController.viewControllers = [below, UIViewController()]
        expectChevron(below, named: back, "a stack set through its property")

        let ownName = UIViewController()
        ownName.navigationItem.backButtonTitle = "Chats"
        coordinator.navigationController.pushViewController(ownName, animated: false)
        coordinator.navigationController.pushViewController(UIViewController(), animated: false)
        expectChevron(ownName, named: "Chats", "a screen that names its back button itself")
    }

    /// Every stack the app makes is one of ours, so every push of it gets the chevron: no stack of UIKit's own class is
    /// made in the app's code, and every subclass derives from ours.
    func testEveryStackTheAppMakesIsOurs() throws {
        var made: [String] = []
        var subclasses: [String] = []
        for (place, line) in try codeLines() {
            if line.range(of: "(?<![A-Za-z0-9_])UINavigationController\\s*\\(", options: .regularExpression) != nil
                || line.contains("[UINavigationController alloc]") || line.contains("[UINavigationController new]") {
                made.append(place)
            }
            if line.range(of: "class\\s+\\w+\\s*:\\s*UINavigationController\\b", options: .regularExpression) != nil,
               !line.contains("class KhandaqNavigationController:") {
                subclasses.append(place)
            }
        }
        XCTAssertEqual(made, [], "stacks of UIKit's class: their pushes would show the system's \"Back\"")
        XCTAssertEqual(subclasses, [], "stacks that do not derive from KhandaqNavigationController")
    }

    /// KHANDAQ (iOS 27, 19.12.2026): in the app's stacks the way back is the kit's back item (StackBack), and the system's
    /// back button never shows: a screen that has no way back for a while says so with hidesStackBack. A screen that set
    /// hidesBackButton itself would have it undone by the bar and keep the kit's back item while it is busy.
    func testNoScreenHidesTheSystemsBackButtonItself() throws {
        var found: [String] = []
        let hiding = "\\.hidesBackButton\\s*=|setHidesBackButton"
        for (place, line) in try codeLines() where line.range(of: hiding, options: .regularExpression) != nil {
            if !place.hasPrefix("Antidote/KhandaqBackButton.swift:") {
                found.append(place)
            }
        }
        XCTAssertEqual(found, [], "screens that hide the system's back button instead of saying hidesStackBack")
    }

    /// No bar of ours shows an item of the system that brings its own word or name (Cancel, Done, Close, the trash):
    /// spaces only.
    func testNoBarItemOfOursIsOneOfTheSystemsWithItsOwnWord() throws {
        var found: [String] = []
        for (place, line) in try codeLines() {
            guard let range = line.range(of: "(barButtonSystemItem|systemItem)\\s*:\\s*\\.?\\w+", options: .regularExpression) else {
                continue
            }
            let item = String(line[range])
            if !item.hasSuffix("flexibleSpace") && !item.hasSuffix("fixedSpace") {
                found.append("\(place) \(item)")
            }
        }
        XCTAssertEqual(found, [], "items of the system with their own words")
    }

    /// A table whose rows are deleted names the button of a row slid open in our words: its own title, or swipe
    /// actions of ours.
    func testATableThatDeletesNamesItsButtonInOurWords() throws {
        var unnamed: [String] = []
        for (file, text) in try sources() where text.contains("commit editingStyle") {
            if !text.contains("titleForDeleteConfirmationButtonForRowAt")
                && !text.contains("trailingSwipeActionsConfigurationForRowAt") {
                unnamed.append(file)
            }
        }
        XCTAssertEqual(unnamed, [], "tables that leave the system's \"Delete\" on a row slid open")
    }

    /// The crop editor of a photo to send says our words, not those of TOCropViewController's own bundle, which has
    /// none in Sindhi (nor in 20 more of the 37) and never follows the language picked in the app: Done and Cancel, the
    /// name of its reset button, and the sheet its aspect ratio button opens.
    func testTheCropEditorSaysOurWords() throws {
        let cancel = String(localized: "alert_cancel")
        let original = String(localized: "media_crop_original")
        XCTAssertEqual(original, "اصل", "the words of Sindhi")
        let photo = UIGraphicsImageRenderer(size: CGSize(width: 64, height: 48)).image { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 64, height: 48))
        }
        let crop = KhandaqCropViewController(image: photo)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = crop
        window.makeKeyAndVisible()
        defer {
            crop.presentedViewController?.dismiss(animated: false)
            window.isHidden = true
        }
        crop.view.layoutIfNeeded()
        XCTAssertEqual(crop.toolbar.doneTextButton.title(for: .normal), String(localized: "nav_edit_done"))
        XCTAssertEqual(crop.toolbar.cancelTextButton.title(for: .normal), cancel)
        XCTAssertEqual(crop.toolbar.resetButton.accessibilityLabel, String(localized: "media_crop_set_back"))

        let tapped = try XCTUnwrap(crop.toolbar.clampButtonTapped, "the aspect ratio button does nothing")
        tapped()
        let sheet = try XCTUnwrap(crop.presentedViewController as? UIAlertController, "no sheet of ratios")
        let ratios = crop.cropView.cropBoxAspectRatioIsPortrait
            ? ["1:1", "2:3", "3:5", "3:4", "4:5", "5:7", "9:16"]
            : ["1:1", "3:2", "5:3", "4:3", "5:4", "7:5", "16:9"]
        XCTAssertEqual(sheet.actions.map { $0.title ?? "" }, [cancel, original] + ratios)
        XCTAssertEqual(sheet.actions.first?.style, .cancel)
        XCTAssertEqual(KhandaqCropViewController.aspectRatioTitles(portrait: true),
                       [original, "1:1", "2:3", "3:5", "3:4", "4:5", "5:7", "9:16"])
        XCTAssertEqual(KhandaqCropViewController.aspectRatioTitles(portrait: false),
                       [original, "1:1", "3:2", "5:3", "4:3", "5:4", "7:5", "16:9"])
    }

    /// KHANDAQ (09.12.2026): the words of the crop editor's bar are read on its dark ground in both themes of the app.
    /// Cancel is in the ink of media screens, fixed-white, as on Android (#1154): the library left it a system button
    /// with the tint of every button of the app, ink, near black on that ground in the light theme. Done keeps the
    /// library's yellow, which stands on it.
    func testTheWordsOfTheCropBarStandOnItsGround() throws {
        let photo = UIGraphicsImageRenderer(size: CGSize(width: 64, height: 48)).image { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 64, height: 48))
        }
        func packed(_ colour: UIColor) -> UInt32 {
            var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
            colour.getRed(&red, green: &green, blue: &blue, alpha: &alpha)
            let byte = { (value: CGFloat) in UInt32(max(0, min(255, (value * 255).rounded()))) }
            return byte(red) << 24 | byte(green) << 16 | byte(blue) << 8 | byte(alpha)
        }
        for style in [UIUserInterfaceStyle.light, .dark] {
            let crop = KhandaqCropViewController(image: photo)
            let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
            window.overrideUserInterfaceStyle = style
            window.rootViewController = crop
            window.makeKeyAndVisible()
            defer {
                window.isHidden = true
            }
            crop.view.layoutIfNeeded()
            let traits = crop.toolbar.traitCollection
            let ground = try XCTUnwrap((crop.toolbar.value(forKey: "backgroundView") as? UIView)?.backgroundColor,
                                       "the bar has no ground")
            let ground32 = packed(ground.resolvedColor(with: traits))
            let cancel = packed(crop.toolbar.cancelTextButton.currentTitleColor.resolvedColor(with: traits))
            let done = packed(crop.toolbar.doneTextButton.currentTitleColor.resolvedColor(with: traits))
            XCTAssertEqual(cancel, packed(KQColor.fixedWhite.resolvedColor(with: traits)), "\(style.rawValue)")
            XCTAssertGreaterThanOrEqual(KQDerive.contrast(cancel, ground32), 4.5,
                                        "Cancel on the bar, style \(style.rawValue): \(KQDerive.hex(cancel))")
            XCTAssertGreaterThanOrEqual(KQDerive.contrast(done, ground32), 4.5,
                                        "Done on the bar, style \(style.rawValue): \(KQDerive.hex(done))")
        }
    }

    /// Every crop editor the app opens is ours: none of TOCropViewController's own class, which says its words.
    func testEveryCropEditorTheAppMakesIsOurs() throws {
        var made: [String] = []
        for (place, line) in try codeLines()
        where line.range(of: "(?<![A-Za-z0-9_])TOCropViewController\\s*\\(", options: .regularExpression) != nil {
            made.append(place)
        }
        XCTAssertEqual(made, [], "crop editors of the library's class: they say Done and Cancel in English")
    }

    private func expectChevron(_ controller: UIViewController, named name: String?, _ what: String,
                               file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(controller.navigationItem.backButtonDisplayMode, .minimal, what, file: file, line: line)
        XCTAssertEqual(controller.navigationItem.backButtonTitle, name, what, file: file, line: line)
    }

    /// The Swift and Objective-C sources of the app and its extensions in the checkout the tests were built from.
    private func sources() throws -> [(String, String)] {
        let root = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
        var found: [(String, String)] = []
        for folder in ["Antidote", "shareextension", "pushextension"] {
            let base = root.appendingPathComponent(folder)
            guard let walk = FileManager.default.enumerator(at: base, includingPropertiesForKeys: nil) else {
                continue
            }
            for case let url as URL in walk where ["swift", "m"].contains(url.pathExtension) {
                let text = try String(contentsOf: url, encoding: .utf8)
                found.append(("\(folder)/\(url.lastPathComponent)", text))
            }
        }
        XCTAssertGreaterThan(found.count, 200, "the sources are not readable from here")
        return found.sorted { $0.0 < $1.0 }
    }

    /// Every line of code of the sources, with its place; lines of comments left out.
    private func codeLines() throws -> [(String, String)] {
        var lines: [(String, String)] = []
        for (file, text) in try sources() {
            for (index, line) in text.components(separatedBy: "\n").enumerated() {
                let trimmed = line.trimmingCharacters(in: .whitespaces)
                if trimmed.hasPrefix("//") || trimmed.hasPrefix("*") || trimmed.hasPrefix("/*") {
                    continue
                }
                lines.append(("\(file):\(index + 1)", line))
            }
        }
        return lines
    }
}
