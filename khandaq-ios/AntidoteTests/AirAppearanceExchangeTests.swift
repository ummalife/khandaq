// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import ImageIO
import UniformTypeIdentifiers
import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 5, design/DESIGN.md "Export and import, in detail"): Export appearance and Import appearance
/// on the phone. Export: the rows above Restore, the sheet (Include my photo off and only for a photo whose file is
/// here, Save as a file into the temporary folder and gone with the sheet, Show code or the line of a look too large,
/// Copy link on a pasteboard of the test's own). Import: the ways, a file read within its cap, the preview and its
/// lines, the warnings of a person's colours with Apply waiting, nothing written before Apply, a picture that travelled
/// written the stage 3 way under a new id with the replaced one swept, a refusal's words, the router's handler of kind
/// `a` (pending before sign-in, never applied by itself), nothing logged with a path or a link, and nothing done once
/// the profile went (#893). Every picture and file is made by the test; the system's clipboard is never touched.
///
/// With TEST_RUNNER_APP07_SHOTS set to a folder, pictures of the screens are written there (testShotsOfTheScreens).
final class AirAppearanceExchangeTests: XCTestCase {
    private var windows: [UIWindow] = []
    private var folders: [URL] = []
    private var logged: [String] = []
    private let pasteboard = UIPasteboard(name: UIPasteboard.Name("app07-test-\(UUID().uuidString)"), create: true)
    private let brightness = FixedBrightness()

    /// The screen's brightness, never the simulator's own.
    private final class FixedBrightness: AirScreenBrightness {
        var brightness: CGFloat = 0.5
    }

    override func setUp() {
        super.setUp()
        logged = []
        KQExchangeLog.sink = { [weak self] line in
            self?.logged.append(line)
        }
        ChatWallpaperPhotoLog.sink = { [weak self] line in
            self?.logged.append(line)
        }
    }

    override func tearDown() {
        windows.forEach {
            $0.rootViewController = nil
            $0.isHidden = true
        }
        windows = []
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        ThemeAppearance.closeProfile()
        KQExchangeLog.sink = nil
        ChatWallpaperPhotoLog.sink = nil
        KQPalette.current = KQPalette(theme: "air", black: false)
        folders.forEach { try? FileManager.default.removeItem(at: $0) }
        folders = []
        if let pasteboard = pasteboard {
            UIPasteboard.remove(withName: pasteboard.name)
        }
        if AppLanguage.current != "en" {
            AppLanguage.set("en")
        }
        UIView.setAnimationsEnabled(true)
        super.tearDown()
    }

    // MARK: - The profile, files and pictures made by the test

    private final class Store {
        var kept: String?
        var saves = 0
    }

    private func folder() -> URL {
        let made = FileManager.default.temporaryDirectory.appendingPathComponent("app07-test-\(UUID().uuidString)",
                                                                                 isDirectory: true)
        folders.append(made)
        return made
    }

    @discardableResult
    private func open(_ document: [String: Any], wallpapers: URL? = nil) throws -> Store {
        var object = document
        object["format"] = AppearanceDocument.format
        let store = Store()
        store.kept = String(decoding: try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]), as: UTF8.self)
        ThemeAppearance.openProfile(stored: store.kept, before: .system, wallpapers: wallpapers) { json in
            store.kept = json
            store.saves += 1
        }
        return store
    }

    private func stored(_ store: Store) throws -> [String: Any] {
        let data = try XCTUnwrap(store.kept?.data(using: .utf8))
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    /// A JPEG of a scene made by the test, with a place, a date and a camera written into it, as a phone writes them.
    private func photoWithMetadata(_ width: Int = 900, _ height: Int = 700) throws -> Data {
        let image = try ChatPhotoTests.scene(width, height)
        let data = NSMutableData()
        let destination = try XCTUnwrap(CGImageDestinationCreateWithData(data, UTType.jpeg.identifier as CFString, 1, nil))
        let properties: [CFString: Any] = [
            kCGImageDestinationLossyCompressionQuality: 0.9,
            kCGImagePropertyGPSDictionary: [kCGImagePropertyGPSLatitude: 41.0082, kCGImagePropertyGPSLatitudeRef: "N"],
            kCGImagePropertyTIFFDictionary: [kCGImagePropertyTIFFMake: "TestMaker"],
        ]
        CGImageDestinationAddImage(destination, image, properties as CFDictionary)
        XCTAssertTrue(CGImageDestinationFinalize(destination))
        return data as Data
    }

    /// A stored photo wallpaper of every chat: its file in the profile's folder, its entry in the document.
    private func openWithPhoto(_ extra: [String: Any] = [:]) throws -> (store: Store, id: String, folder: URL) {
        let wallpapers = folder().appendingPathComponent("wallpapers", isDirectory: true)
        let id = ChatWallpaperPhotos.newId()
        let picture = try XCTUnwrap(ChatWallpaperPhotos.decode(try photoWithMetadata(), screenLongest: 1200))
        try ChatWallpaperPhotos.write(try XCTUnwrap(ChatWallpaperPhotos.encode(picture)), id: id, in: wallpapers)
        var document: [String: Any] = ["background": ["kind": "photo", "photo": id, "dim": ["light": 0.1, "dark": 0.4],
                                                      "blur": 6, "samples": ["#101418", "#f4f0e8"]]]
        extra.forEach { document[$0.key] = $0.value }
        let store = try open(document, wallpapers: wallpapers)
        return (store, id, wallpapers)
    }

    private func host(_ controller: UIViewController, style: UIUserInterfaceStyle = .light,
                      height: CGFloat = 844) -> UIViewController {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: height))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        windows.append(window)
        return controller
    }

    private func exportSheet(style: UIUserInterfaceStyle = .light) -> AirAppearanceExportController {
        let export = AirAppearanceExportController()
        export.pasteboard = pasteboard ?? UIPasteboard.withUniqueName()
        export.screenBrightness = brightness
        _ = host(KhandaqNavigationController(rootViewController: export), style: style)
        export.view.layoutIfNeeded()
        return export
    }

    private func preview(_ source: AirAppearanceImportController.Source, style: UIUserInterfaceStyle = .light,
                         finished: (() -> Void)? = nil) -> AirAppearanceImportController {
        let controller = AirAppearanceImportController(source: source)
        controller.worksAtOnce = true
        controller.announcesChanges = false
        controller.screenLongest = 1200
        controller.finish = finished ?? {}
        _ = host(KhandaqNavigationController(rootViewController: controller), style: style, height: 1400)
        controller.view.layoutIfNeeded()
        return controller
    }

    private func file(_ data: Data, name: String = "look.khandaq-appearance") throws -> URL {
        let made = folder()
        try FileManager.default.createDirectory(at: made, withIntermediateDirectories: true)
        let url = made.appendingPathComponent(name)
        try data.write(to: url)
        return url
    }

    private func toggle(in view: UIView) -> UISwitch? {
        if let found = view as? UISwitch {
            return found
        }
        for subview in view.subviews {
            if let found = toggle(in: subview) {
                return found
            }
        }
        return nil
    }

    /// A look whose light side's own bubble is unreadable (#777777 on Air: Fix #a6a6a6, AppearanceYourColoursTests).
    private let unreadable: [String: Any] = ["format": "khandaq-appearance", "version": 1, "theme": "custom",
                                             "custom": ["base": "air", "light": ["bubble-own": "#777777"]]]

    // MARK: - Settings > Appearance

    func testExportAndImportStandAboveRestore() throws {
        try open([:])
        let screen = AirAppearanceController()
        _ = host(KhandaqNavigationController(rootViewController: screen))
        let rows = [screen.exportRow, screen.importRow, screen.restoreRow].map { $0.convert($0.bounds, to: screen.view).minY }
        XCTAssertLessThan(rows[0], rows[1])
        XCTAssertLessThan(rows[1], rows[2], "above Restore default appearance")
        XCTAssertEqual(screen.exportRow.titleLabel.text, "Export appearance")
        XCTAssertEqual(screen.importRow.titleLabel.text, "Import appearance")
    }

    func testImportOffersAFileAndACode() throws {
        try open([:])
        let screen = AirAppearanceController()
        _ = host(KhandaqNavigationController(rootViewController: screen))
        let sheet = AirAppearanceImport.sheet(from: screen, row: screen.importRow, chooseFile: {}, scan: {})
        XCTAssertEqual(sheet.actions.map { $0.title ?? "" }, ["Choose a file", "Scan a code", String(localized: "alert_cancel")])
        XCTAssertEqual(sheet.actions.map { $0.style }, [.default, .default, .cancel])
    }

    // MARK: - Export

    func testTheSheetWithoutAPhotoOffersTheFileTheCodeAndTheLink() throws {
        let document: [String: Any] = ["theme": "sand", "mode": "dark",
                                       "background": ["kind": "pattern", "pattern": "khatam", "intensity": 0.35]]
        try open(document)
        let export = exportSheet()
        XCTAssertNil(export.photoRow, "Include my photo only for a photo wallpaper")
        XCTAssertFalse(export.includesPhoto)
        XCTAssertEqual(export.link, KQExchange.linkOf(KQExchange.lookOf(try XCTUnwrap(ThemeAppearance.storedDocument))))
        XCTAssertTrue(export.offersCode)
        XCTAssertFalse(export.codeRow.isHidden)
        XCTAssertTrue(export.tooLargeLine.isHidden)
        XCTAssertEqual(export.saveRow.titleLabel.text, "Save as a file")
        XCTAssertEqual(export.codeRow.titleLabel.text, "Show code")
        XCTAssertEqual(export.copyRow.titleLabel.text, "Copy link")
    }

    func testIncludeMyPhotoIsOffWhenTheSheetOpensAndSaysTheStoredSize() throws {
        let (_, id, wallpapers) = try openWithPhoto()
        let size = try XCTUnwrap(SpaceMedia.plainSize(ChatWallpaperPhotos.file(of: id, in: wallpapers).path))
        for _ in 0..<2 {
            let export = exportSheet()
            let row = try XCTUnwrap(export.photoRow)
            XCTAssertEqual(row.titleLabel.text, "Include my photo (\(AirByteSize.text(size)))")
            XCTAssertFalse(try XCTUnwrap(toggle(in: row)).isOn, "off each time the sheet opens")
            XCTAssertFalse(export.includesPhoto)
            let control = try XCTUnwrap(toggle(in: row))
            control.isOn = true
            control.sendActions(for: .valueChanged)
            XCTAssertTrue(export.includesPhoto)
        }
        // A photo whose file is gone is not offered.
        try FileManager.default.removeItem(at: ChatWallpaperPhotos.file(of: id, in: wallpapers))
        ThemeAppearance.sweepPhotos()
        XCTAssertNil(exportSheet().photoRow)
    }

    func testSaveAsAFileGivesTheShareSheetAFileThatReadsBackAndGoesWithIt() throws {
        let (_, id, wallpapers) = try openWithPhoto(["theme": "emerald", "density": "compact"])
        for include in [false, true] {
            let export = exportSheet()
            if include {
                let control = try XCTUnwrap(toggle(in: try XCTUnwrap(export.photoRow)))
                control.isOn = true
                control.sendActions(for: .valueChanged)
            }
            var shared: (url: URL, done: () -> Void)?
            export.shareFile = { url, _, done in
                shared = (url, done)
            }
            export.saveTapped()
            let (url, done) = try XCTUnwrap(shared)
            XCTAssertEqual(url.lastPathComponent, AirAppearanceExport.fileName(Date()))
            XCTAssertTrue(url.lastPathComponent.hasPrefix("appearance-") && url.pathExtension == "khandaq-appearance")
            XCTAssertTrue(url.path.hasPrefix(FileManager.default.temporaryDirectory.resolvingSymlinksInPath().path)
                || url.path.hasPrefix(FileManager.default.temporaryDirectory.path), "the app's temporary folder")
            let read = KQExchange.readFile(try Data(contentsOf: url))
            let look = KQExchange.lookOf(try XCTUnwrap(ThemeAppearance.storedDocument), includePhoto: include)
            let stored = try Data(contentsOf: ChatWallpaperPhotos.file(of: id, in: wallpapers))
            XCTAssertEqual(read, .look(look, picture: include ? stored : nil), "include \(include)")
            done()
            XCTAssertFalse(FileManager.default.fileExists(atPath: url.deletingLastPathComponent().path),
                           "the file goes with the sheet")
        }
        let type = try XCTUnwrap(UTType(filenameExtension: "khandaq-appearance"))
        XCTAssertEqual(type.identifier, "org.khandaq.appearance")
        XCTAssertTrue(type.conforms(to: .json))
    }

    func testFileNamesNameTheDayOnly() {
        let date = Date(timeIntervalSince1970: 1_797_000_000)
        XCTAssertEqual(AirAppearanceExport.fileName(date, timeZone: TimeZone(identifier: "UTC")!),
                       "appearance-2026-12-11.khandaq-appearance")
    }

    func testShowCodeShowsTheLinkFullScreenUnderItsTitle() throws {
        try open(["theme": "ink"])
        let export = exportSheet()
        export.codeTapped()
        let viewer = try XCTUnwrap(export.navigationController?.topViewController as? QRViewerController)
        viewer.view.layoutIfNeeded()
        XCTAssertEqual(viewer.codeView.text, export.link)
        XCTAssertEqual(AirQRSymbol.level, "M")
        XCTAssertEqual(viewer.title, "Export appearance", "not the title of a person's code")
        let labels = viewer.view.allSubviews.compactMap { $0 as? UILabel }
        for words in [String(localized: "qr_screen_title"), String(localized: "qr_my_id_heading"),
                      String(localized: "qr_my_id_subtitle")] {
            XCTAssertFalse(labels.contains { $0.text == words && !$0.isHidden }, words)
        }
        XCTAssertTrue(labels.filter { ($0.text ?? "").isEmpty }.allSatisfy { $0.isHidden }, "no empty heading or line")
        // A person's code keeps its own title.
        XCTAssertNil(QRViewerController(theme: ThemeAppearance.resolvedTheme(), text: "x").title)
        let own = QRViewerController(theme: ThemeAppearance.resolvedTheme(), text: "x")
        own.loadViewIfNeeded()
        XCTAssertEqual(own.title, String(localized: "qr_screen_title"))
    }

    /// A person's colours per side with every text setting give a link above the code's limit (the vectors).
    func testALookTooLargeForACodeSaysSoAndKeepsTheFileAndTheLink() throws {
        let vectors = try AppearanceCascadeTests.json("tools/appearance/exchange_vectors.json")
        let exports = try XCTUnwrap(vectors["exports"] as? [[String: Any]])
        let large = try XCTUnwrap(exports.first { $0["qr"] as? Bool == false })
        try open(try XCTUnwrap(large["document"] as? [String: Any]))
        let export = exportSheet()
        XCTAssertFalse(export.offersCode)
        XCTAssertTrue(export.codeRow.isHidden)
        XCTAssertFalse(export.tooLargeLine.isHidden)
        XCTAssertEqual(export.tooLargeLine.text, "This appearance is too large for a code. Export it as a file.")
        export.codeTapped()
        XCTAssertFalse(export.navigationController?.topViewController is QRViewerController)
        XCTAssertEqual(export.link, large["link"] as? String)
        XCTAssertGreaterThan(export.link.count, KQExchange.linkQrMaxChars)
    }

    /// Copy link puts the link on the pasteboard given (the test's own, never the system's) and says so.
    func testCopyLinkPutsTheLinkAndSaysSo() throws {
        try open(["theme": "rose"])
        let export = exportSheet()
        export.copyTapped()
        XCTAssertEqual(pasteboard?.string, export.link)
        XCTAssertTrue(export.view.allSubviews.contains { ($0 as? UILabel)?.text == "Link copied" })
    }

    // MARK: - Reading a file

    func testAFileIsRefusedByItsSizeBeforeItIsReadAndAgainWhileItIsRead() throws {
        let url = try file(Data(repeating: 0x20, count: 64))
        XCTAssertEqual(AirAppearanceImport.readBounded(url, cap: 63), .refused(code: "too_large", detail: "size"))
        XCTAssertEqual(AirAppearanceImport.readBounded(url, cap: 63, sizeFirst: false),
                       .refused(code: "too_large", detail: "read"))
        let big = try file(Data(count: KQExchange.fileMaxBytes + 1))
        XCTAssertEqual(AirAppearanceImport.read(big).code, "too_large")
        let good = try file(KQExchange.fileBytes(KQExchange.lookOf(["theme": "ink"])))
        XCTAssertEqual(AirAppearanceImport.read(good).look?.theme, "ink")
        let missing = URL(fileURLWithPath: "/nonexistent-\(UUID().uuidString)")
        XCTAssertEqual(AirAppearanceImport.read(missing).code, "damaged")
    }

    // MARK: - The preview

    func testThePreviewOfAFileWritesNothingUntilApplyThenTheLookAsAWhole() throws {
        let chat = String(repeating: "AB12", count: 16)
        let store = try open(["theme": "sand", "density": "compact", "type": ["message": 1.3, "interface": 1.2],
                              "chats": [chat: ["kind": "gradient"]], "later": "kept"])
        let before = store.kept
        let imported = KQExchange.lookOf(["theme": "ink", "mode": "dark",
                                          "background": ["kind": "gradient", "gradient": "radial", "brightness": 0.04],
                                          "type": ["message": 1.25, "weight": "heavier"]])
        var finished = 0
        let controller = preview(.file(try file(KQExchange.fileBytes(imported)))) { finished += 1 }
        XCTAssertEqual(controller.look, imported)
        XCTAssertFalse(controller.preview.isHidden)
        XCTAssertNotNil(controller.preview.image, "the look drawn")
        XCTAssertFalse(controller.replacesLine.isHidden)
        XCTAssertEqual(controller.replacesLine.text,
                       "Apply replaces your theme, colours, wallpaper and text settings. Wallpapers of single chats stay.")
        XCTAssertTrue(controller.photoLine.isHidden)
        XCTAssertTrue(controller.refusalLine.isHidden)
        XCTAssertFalse(controller.bar.isHidden)
        XCTAssertTrue(controller.bar.applyButton.isEnabled)
        XCTAssertEqual(store.kept, before, "nothing written before Apply")
        XCTAssertEqual(store.saves, 0)

        XCTAssertTrue(controller.apply())
        XCTAssertEqual(finished, 1)
        let written = try stored(store)
        XCTAssertEqual(written["theme"] as? String, "ink")
        XCTAssertEqual(written["mode"] as? String, "dark")
        XCTAssertEqual(written["density"] as? String, "compact", "density the look leaves out stays")
        XCTAssertEqual((written["type"] as? [String: Any])?["interface"] as? Double, 1.2)
        XCTAssertEqual((written["type"] as? [String: Any])?["message"] as? Double, 1.25)
        XCTAssertNotNil((written["chats"] as? [String: Any])?[chat])
        XCTAssertEqual(written["later"] as? String, "kept")
        XCTAssertEqual(ThemeAppearance.preference, .dark)
        XCTAssertFalse(controller.apply(), "once")
    }

    func testCancelAndLeavingWriteNothing() throws {
        let store = try open(["theme": "sand"])
        let before = store.kept
        var finished = 0
        let controller = preview(.read(.look(KQExchange.lookOf(["theme": "ink"]), picture: nil))) { finished += 1 }
        controller.cancel()
        XCTAssertEqual(finished, 1)
        XCTAssertFalse(controller.apply(), "nothing after Cancel")
        XCTAssertEqual(store.kept, before)
        XCTAssertEqual(store.saves, 0)
    }

    func testARefusedFileSaysItsWords() throws {
        try open([:])
        let words = [
            "too_large": "This file is too large to be a Khandaq appearance.",
            "not_appearance": "This is not a Khandaq appearance file.",
            "damaged": "This appearance is damaged and cannot be imported.",
            "newer": "This appearance was made by a newer Khandaq. Update the app to import it.",
            "photo": "The photo in this file could not be opened.",
        ]
        let files: [String: Data] = [
            "too_large": Data(count: KQExchange.fileMaxBytes + 1),
            "not_appearance": Data(#"{"format":"khandaq-profile","version":1}"#.utf8),
            "damaged": Data(#"{"format":"khandaq-appearance","version":1,"x":[[[[[[1]]]]]]}"#.utf8),
            "newer": Data(#"{"format":"khandaq-appearance","version":3}"#.utf8),
            "photo": Data(#"{"format":"khandaq-appearance","version":1,"background":{"kind":"photo"},"picture":"AAAA"}"#.utf8),
        ]
        for (code, data) in files {
            let controller = preview(.file(try file(data)))
            XCTAssertEqual(controller.refusal, code)
            XCTAssertEqual(controller.refusalLine.text, words[code], code)
            XCTAssertFalse(controller.refusalLine.isHidden, code)
            XCTAssertTrue(controller.preview.isHidden, code)
            XCTAssertTrue(controller.bar.isHidden, code)
            XCTAssertFalse(controller.apply(), code)
        }
        XCTAssertTrue(logged.contains("Appearance import: refused newer (\(files["newer"]!.count) bytes)"), "\(logged)")
    }

    /// A picture that is canonical base64 of a JPEG header but does not decode is `photo`.
    func testAPictureThatDoesNotDecodeIsPhoto() throws {
        try open([:])
        let header = Data([0xFF, 0xD8, 0xFF, 0xC0, 0x00, 0x11, 0x08, 0x00, 0x10, 0x00, 0x10, 0x03, 0x01, 0x22, 0x00, 0x02,
                           0x11, 0x01, 0x03, 0x11, 0x01, 0xFF, 0xD9])
        let look = KQExchange.lookOf(["background": ["kind": "photo", "photo": "0123456789abcdef"]], includePhoto: true)
        let read = KQExchange.readFile(KQExchange.fileBytes(look, picture: header))
        guard case .look(_, let picture?) = read else {
            return XCTFail("its header gives a size: read \(read)")
        }
        XCTAssertEqual(picture, header)
        let controller = preview(.read(read))
        XCTAssertEqual(controller.refusal, "photo")
    }

    func testAPhotoThatDidNotTravelSaysTheWallpaperStays() throws {
        let (store, id, _) = try openWithPhoto()
        let link = KQExchange.linkOf(KQExchange.lookOf(try XCTUnwrap(ThemeAppearance.storedDocument), includePhoto: true))
        let look = try XCTUnwrap(KQExchange.readLink(link).look)
        XCTAssertEqual(look.background, .photoKept, "a link never holds a picture")
        let controller = preview(.read(.look(look, picture: nil)))
        XCTAssertFalse(controller.photoLine.isHidden)
        XCTAssertEqual(controller.photoLine.text, "The photo is not included: your wallpaper stays as it is.")
        XCTAssertTrue(controller.apply())
        let background = try XCTUnwrap(try stored(store)["background"] as? [String: Any])
        XCTAssertEqual(background["photo"] as? String, id, "the wallpaper of every chat kept")
    }

    func testAPersonsColoursWarnAndApplyWaitsForAFix() throws {
        let store = try open([:])
        let read = KQExchange.readFile(try JSONSerialization.data(withJSONObject: unreadable))
        let controller = preview(.read(read))
        let line = try XCTUnwrap(controller.lines.first)
        XCTAssertEqual(line.warning.code, .unreadable)
        XCTAssertFalse(line.keepable)
        XCTAssertTrue(controller.applyWaits)
        XCTAssertFalse(controller.bar.applyButton.isEnabled)
        XCTAssertFalse(controller.bar.note.isHidden)
        XCTAssertFalse(controller.warningList.isHidden)
        XCTAssertFalse(controller.apply())
        XCTAssertEqual(store.saves, 0, "nothing written while Apply waits")
        controller.fix(line)
        // The fix of the shared vectors (tools/appearance/theme_vectors.json); #ababab since the kit v2 palette.
        XCTAssertEqual(controller.look?.custom?.light["bubble-own"], "#ababab")
        XCTAssertTrue(controller.lines.isEmpty)
        XCTAssertTrue(controller.bar.applyButton.isEnabled)
        XCTAssertTrue(controller.apply())
        let custom = try XCTUnwrap(try stored(store)["custom"] as? [String: Any])
        XCTAssertEqual((custom["light"] as? [String: Any])?["bubble-own"] as? String, "#ababab")
        XCTAssertTrue(ThemeAppearance.isCustom)
    }

    /// KHANDAQ (task 56, APP-15 level 1): the bars and screens of an import, which the preview does not show yet, go
    /// through its Fix and its Apply as they came; its warnings are those of the conversation's colours alone.
    func testFixOfAnImportKeepsItsBarsAndScreens() throws {
        let store = try open([:])
        var look = unreadable
        look["custom"] = ["base": "air", "light": ["bubble-own": "#777777", "bars": "#ffffff", "screens": "#fffcf7"],
                          "dark": ["bars": "#262626"]]
        let controller = preview(.read(KQExchange.readFile(try JSONSerialization.data(withJSONObject: look))))
        XCTAssertEqual(controller.lines.map { $0.warning.code }, [.unreadable])
        let line = try XCTUnwrap(controller.lines.first)
        XCTAssertEqual(line.warning.seed, .bubbleOwn)
        XCTAssertFalse(line.dark)
        controller.fix(line)
        XCTAssertEqual(controller.look?.custom?.light,
                       ["bubble-own": "#ababab", "bars": "#ffffff", "screens": "#fffcf7"])
        XCTAssertEqual(controller.look?.custom?.dark, ["bars": "#262626"])
        XCTAssertTrue(controller.lines.isEmpty)
        XCTAssertTrue(controller.apply())
        let custom = try XCTUnwrap(try stored(store)["custom"] as? [String: Any])
        XCTAssertEqual(NSDictionary(dictionary: try XCTUnwrap(custom["light"] as? [String: Any])),
                       NSDictionary(dictionary: ["bubble-own": "#ababab", "bars": "#ffffff", "screens": "#fffcf7"]))
        XCTAssertEqual(NSDictionary(dictionary: try XCTUnwrap(custom["dark"] as? [String: Any])),
                       NSDictionary(dictionary: ["bars": "#262626"]))
        XCTAssertTrue(ThemeAppearance.isCustom)
    }

    /// A picture that travelled: decoded at this device's size, encoded the stage 3 way (nothing but its pixels) under a
    /// new id with its samples taken again; the document follows, and the sweep removes the photo it replaced.
    func testAPictureThatTravelledIsWrittenTheStage3WayAndReplacesTheOld() throws {
        let (store, old, wallpapers) = try openWithPhoto()
        let picture = try photoWithMetadata(1600, 1200)
        let look = KQExchange.lookOf(["theme": "emerald", "background": ["kind": "photo", "photo": "fedcba9876543210",
                                                                         "dim": ["light": 0.05, "dark": 0.4], "blur": 3]],
                                     includePhoto: true)
        let controller = preview(.file(try file(KQExchange.fileBytes(look, picture: picture))))
        XCTAssertNotNil(controller.travelled)
        XCTAssertTrue(controller.photoLine.isHidden)
        XCTAssertEqual(ChatWallpaperPhotos.names(in: wallpapers), ["\(old).jpg"], "nothing written before Apply")
        XCTAssertTrue(controller.apply())
        let background = try XCTUnwrap(try stored(store)["background"] as? [String: Any])
        let id = try XCTUnwrap(background["photo"] as? String)
        XCTAssertNotEqual(id, old)
        XCTAssertNotEqual(id, "fedcba9876543210", "a new id, never the sender's")
        XCTAssertEqual(background["blur"] as? Int, 3)
        XCTAssertEqual((background["samples"] as? [String])?.count, 2)
        XCTAssertEqual(ChatWallpaperPhotos.names(in: wallpapers), ["\(id).jpg"], "the replaced photo swept")
        let written = try Data(contentsOf: ChatWallpaperPhotos.file(of: id, in: wallpapers))
        XCTAssertTrue(KQPhotos.jpegIsClean(written), "nothing but its pixels")
        XCTAssertLessThanOrEqual(written.count, KQBackgroundTokens.photo.mostBytes)
        let size = try XCTUnwrap(KQExchange.jpegSize(written))
        XCTAssertLessThanOrEqual(max(size.width, size.height), 1200, "kept at this device's size")
        XCTAssertEqual(ThemeAppearance.drawnBackground(forChat: nil).photo, id)
    }

    // MARK: - The router and the scanner

    private final class Session: KhandaqLinkSession {
        var looks: [KQLook] = []
        var errors: [(KhandaqLink.Message, KhandaqLink.Refusal)] = []
        var cards = 0
        var linkOwnPublicKey: String {
            return String(repeating: "A", count: 64)
        }

        func linkRelation(of target: KhandaqLink.Target) -> KhandaqLinkRoute.Relation {
            return .none
        }

        func showLinkCard(_ card: KhandaqLinkRoute.Card, target: KhandaqLink.Target) {
            cards += 1
        }

        func showLinkError(_ message: KhandaqLink.Message, refusal: KhandaqLink.Refusal) {
            errors.append((message, refusal))
        }

        func showAppearanceImport(_ look: KQLook) {
            looks.append(look)
        }
    }

    private func link(_ json: String, version: Int = 1) -> String {
        let head = "\(version)." + KQExchange.base64url(Data(json.utf8))
        return "https://khandaq.org/a#" + head + "." + KhandaqLink.linkCheck(kind: "a", head: head)
    }

    func testTheRouterOpensThePreviewOfALookAndNeverAppliesIt() throws {
        let store = try open(["theme": "sand"])
        let before = store.kept
        let suite = "app07-test-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        let router = KhandaqLinkRouter(store: KhandaqPendingLinkStore(defaults: defaults))
        let session = Session()
        var state = KhandaqLinkRoute.AppState.ready
        router.appState = { state }
        router.session = { session }
        router.receive("  " + link(#"{"theme":"emerald"}"#) + "\n")
        XCTAssertEqual(session.looks.map { $0.theme }, ["emerald"])
        XCTAssertEqual(store.kept, before, "never applied by itself")

        // Refused looks say the words of docs/LINKS.md 4.1.
        router.receive(link(#"{"theme":"neon"}"#))
        router.receive(link(#"{"type":{"message":0.5}}"#))
        router.receive(link(#"{"theme":"air"}"#, version: 2))
        XCTAssertEqual(session.errors.map { $0.0 }, [.update, .damaged, .update])

        // Before sign-in it waits, then opens once.
        state = .locked
        router.receive(link(#"{"theme":"rose"}"#))
        XCTAssertEqual(session.looks.count, 1)
        XCTAssertNotNil(router.store.pending)
        state = .ready
        router.deliverPending()
        XCTAssertEqual(session.looks.map { $0.theme }, ["emerald", "rose"])
        XCTAssertNil(router.store.pending)
        XCTAssertEqual(store.kept, before)
        XCTAssertEqual(session.cards, 0)
        defaults.removePersistentDomain(forName: suite)
    }

    func testAScannedCodeGoesToTheRouterAsItIs() {
        let look = link(#"{"theme":"ink"}"#)
        let person = "https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A.0JjRgdCw.03F8C1"
        XCTAssertEqual(AirAppearanceImport.scanned(["hello", look]), look)
        XCTAssertEqual(AirAppearanceImport.scanned([person, look]), person, "a person's link goes to its card")
        XCTAssertNil(AirAppearanceImport.scanned(["hello", "https://example.com/a"]))
    }

    // MARK: - Privacy and the profile gone

    func testNothingIsLoggedWithAPathAFileNameALinkOrAColour() throws {
        let (_, _, wallpapers) = try openWithPhoto()
        let picture = try photoWithMetadata()
        let look = KQExchange.lookOf(["theme": "custom", "custom": ["accent": "#2a6fdb"],
                                      "background": ["kind": "photo", "photo": "0123456789abcdef"]], includePhoto: true)
        let url = try file(KQExchange.fileBytes(look, picture: picture), name: "secret-name.khandaq-appearance")
        let controller = preview(.file(url))
        controller.apply()
        _ = AirAppearanceImport.read(try file(Data("{".utf8), name: "other-secret.khandaq-appearance"))
        let export = exportSheet()
        export.shareFile = { _, _, done in done() }
        export.saveTapped()
        XCTAssertFalse(logged.isEmpty)
        for line in logged {
            for leak in ["/", "secret", "khandaq.org", "#", ".jpg", wallpapers.lastPathComponent, "appearance-"] {
                XCTAssertFalse(line.contains(leak), "\(line) names \(leak)")
            }
            XCTAssertNil(line.range(of: "[0-9a-f]{16}", options: .regularExpression), "\(line) names an id")
        }
    }

    /// #893: once the profile went, the screen, the picker's callback and the preview do nothing.
    func testNothingIsDoneOnceTheProfileWent() throws {
        try open(["theme": "sand"])
        let screen = AirAppearanceController()
        _ = host(KhandaqNavigationController(rootViewController: screen))
        let controller = preview(.read(.look(KQExchange.lookOf(["theme": "ink"]), picture: nil)))
        ThemeAppearance.closeProfile()
        XCTAssertFalse(controller.apply())
        XCTAssertFalse(ThemeAppearance.applyLook(KQLook(), announce: false))
        screen.exportChosen()
        screen.importChosen()
        screen.showPreview(of: try file(Data("{}".utf8)))
        XCTAssertNil(screen.presentedViewController)
        let export = exportSheet()
        export.copyTapped()
        XCTAssertNil(pasteboard?.string)
        XCTAssertEqual(export.link, "")
    }

    // MARK: - Pictures for the eyes

    /// The window drawn at two pixels a point, as ChatPhotoTests draws its screens (a window of the test host is on no
    /// screen, so drawHierarchy gives black); what is presented over its screen stands in the same window.
    private func shoot(_ controller: UIViewController, _ name: String, in folder: URL) throws {
        let window = try XCTUnwrap(controller.view.window)
        window.layoutIfNeeded()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        window.layoutIfNeeded()
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        format.preferredRange = .standard
        let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { context in
            window.layer.render(in: context.cgContext)
        }
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: folder.appendingPathComponent("\(name).png"))
    }

    private func close() {
        windows.forEach {
            $0.rootViewController = nil
            $0.isHidden = true
        }
        windows = []
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
    }

    /// Appearance with the two rows; the export sheet without and with Include my photo; the code; the line of a look
    /// too large for a code; the import ways; the preview of a person's colours with a warning, of a look whose photo
    /// did not travel, of a photo that travelled; a refusal's words. In en, ar and sd, light and dark.
    func testShotsOfTheScreens() throws {
        guard let folder = ProcessInfo.processInfo.environment["APP07_SHOTS"].map({ URL(fileURLWithPath: $0) }) else {
            throw XCTSkip("TEST_RUNNER_APP07_SHOTS names no folder")
        }
        UIView.setAnimationsEnabled(false)
        let vectors = try AppearanceCascadeTests.json("tools/appearance/exchange_vectors.json")
        let exports = try XCTUnwrap(vectors["exports"] as? [[String: Any]])
        let large = try XCTUnwrap(exports.first { $0["qr"] as? Bool == false }?["document"] as? [String: Any])
        for code in ["en", "ar", "sd"] {
            AppLanguage.set(code)
            for dark in [false, true] {
                let side = dark ? "dark" : "light", style: UIUserInterfaceStyle = dark ? .dark : .light
                let suffix = "\(side)-\(code)"
                _ = try openWithPhoto(["mode": side, "theme": "sand"])

                let screen = AirAppearanceController()
                _ = host(KhandaqNavigationController(rootViewController: screen), style: style)
                screen.view.layoutIfNeeded()
                let rowsTop = screen.exportRow.convert(screen.exportRow.bounds, to: screen.scroll).minY
                screen.scroll.setContentOffset(CGPoint(x: 0, y: max(0, rowsTop - 300)), animated: false)
                try shoot(screen, "appearance-rows-\(suffix)", in: folder)
                let ways = AirAppearanceImport.sheet(from: screen, row: screen.importRow, chooseFile: {}, scan: {})
                screen.present(ways, animated: false, completion: nil)
                try shoot(screen, "import-ways-\(suffix)", in: folder)
                ways.dismiss(animated: false, completion: nil)
                close()

                let export = exportSheet(style: style)
                try shoot(export, "export-sheet-photo-\(suffix)", in: folder)
                export.codeTapped()
                try shoot(export, "code-\(suffix)", in: folder)
                close()

                ThemeAppearance.closeProfile()
                var plain = large
                plain["mode"] = side
                try open(plain)
                try shoot(exportSheet(style: style), "export-sheet-too-large-\(suffix)", in: folder)
                close()
                try open(["mode": side, "theme": "ink"])
                try shoot(exportSheet(style: style), "export-sheet-plain-\(suffix)", in: folder)
                close()

                let colours = preview(.read(KQExchange.readFile(try JSONSerialization.data(withJSONObject: unreadable))),
                                      style: style)
                try shoot(colours, "preview-colours-warning-\(suffix)", in: folder)
                close()
                ThemeAppearance.closeProfile()
                _ = try openWithPhoto(["mode": side])
                let kept = KQExchange.readLink(KQExchange.linkOf(KQExchange.lookOf(["theme": "emerald", "mode": side,
                                                                                    "background": ["kind": "photo", "photo": "0123456789abcdef"]])))
                try shoot(preview(.read(kept), style: style), "preview-photo-kept-\(suffix)", in: folder)
                close()
                let travelled = KQExchange.lookOf(["theme": "rose", "mode": side, "density": "regular",
                                                   "background": ["kind": "photo", "photo": "0123456789abcdef", "dim": 0.2],
                                                   "type": ["message": 1.25, "spacing": "relaxed"]], includePhoto: true)
                let photo = preview(.read(KQExchange.readFile(KQExchange.fileBytes(travelled, picture: try photoWithMetadata()))),
                                    style: style)
                try shoot(photo, "preview-photo-travelled-\(suffix)", in: folder)
                close()
                try shoot(preview(.read(KQExchange.readFile(Data(#"{"format":"khandaq-appearance","version":3}"#.utf8))),
                                  style: style), "preview-refused-newer-\(suffix)", in: folder)
                close()
                ThemeAppearance.closeProfile()
            }
        }
    }
}

private extension UIView {
    var allSubviews: [UIView] {
        return subviews + subviews.flatMap { $0.allSubviews }
    }
}
