// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import ImageIO
import UniformTypeIdentifiers
import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 3, part 3, design/DESIGN.md "Your photo"): Your photo on real pixels. Every picture here is
/// made by the test (a split colour, a checkerboard, noise, a picture with EXIF, a GPS place and an ICC profile written
/// by the test): no photo of this Mac, of the simulator or of a phone. A picture turned by its EXIF orientation comes
/// out upright at the kept size; one with a place, a date, a camera and a profile is written with nothing but its
/// pixels and under 1.5 MB; a large noisy one walks the ladder; the folder is out of the backups; a write cut between
/// its rename and the document is cleaned by the next sweep; Restore, Reset for this chat, a chat that goes and a
/// replaced photo leave no file; an entry whose file is gone draws none and stays; Dim moves one side; the samples
/// follow the blur; a picture that does not open says so; Apply waits for the work; nothing is logged with a path or
/// an id; and nothing is done once the chat went.
///
/// With TEST_RUNNER_WALLPAPER_SHOTS set to a folder, pictures of the screens are written there (testShotsOfTheScreens).
final class ChatPhotoTests: XCTestCase {
    private static let amina = String(repeating: "2B6B", count: 16)
    private static let bilal = String(repeating: "7C1D", count: 16)

    private var windows: [UIWindow] = []
    private var folders: [URL] = []
    private var logged: [String] = []

    override func setUp() {
        super.setUp()
        logged = []
        ChatWallpaperPhotoLog.sink = { [weak self] line in
            self?.logged.append(line)
        }
    }

    private var shots: URL? {
        return ProcessInfo.processInfo.environment["WALLPAPER_SHOTS"].map { URL(fileURLWithPath: $0) }
    }

    override func tearDown() {
        windows.forEach {
            $0.rootViewController = nil
            $0.isHidden = true
        }
        windows = []
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        ThemeAppearance.closeProfile()
        ChatWallpaperPhotoLog.sink = nil
        KQPalette.current = KQPalette(theme: "air", black: false)
        folders.forEach { try? FileManager.default.removeItem(at: $0) }
        folders = []
        if AppLanguage.current != "en" {
            AppLanguage.set("en")
        }
        UIView.setAnimationsEnabled(true)
        super.tearDown()
    }

    // MARK: - Pictures made by the test

    private var sRGB: CGColorSpace {
        return ChatPhotoTests.sRGB
    }

    private static var sRGB: CGColorSpace {
        return CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
    }

    /// A picture of a size drawn by `draw` in a colour space.
    private func picture(_ width: Int, _ height: Int, space: CGColorSpace? = nil,
                         draw: (CGContext) -> Void) throws -> CGImage {
        return try ChatPhotoTests.picture(width, height, space: space, draw: draw)
    }

    private static func picture(_ width: Int, _ height: Int, space: CGColorSpace? = nil,
                                draw: (CGContext) -> Void) throws -> CGImage {
        let canvas = try XCTUnwrap(CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                                             space: space ?? sRGB, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue))
        draw(canvas)
        return try XCTUnwrap(canvas.makeImage())
    }

    /// Red on the left half and blue on the right (Core Graphics counts y from the bottom, x from the left).
    private func split(_ width: Int, _ height: Int) throws -> CGImage {
        return try picture(width, height) { canvas in
            canvas.setFillColor(red: 1, green: 0, blue: 0, alpha: 1)
            canvas.fill(CGRect(x: 0, y: 0, width: width / 2, height: height))
            canvas.setFillColor(red: 0, green: 0, blue: 1, alpha: 1)
            canvas.fill(CGRect(x: width / 2, y: 0, width: width - width / 2, height: height))
        }
    }

    /// Black and white squares of `square` pixels.
    private func checkerboard(_ width: Int, _ height: Int, square: Int) throws -> CGImage {
        return try picture(width, height) { canvas in
            canvas.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
            canvas.fill(CGRect(x: 0, y: 0, width: width, height: height))
            canvas.setFillColor(red: 0, green: 0, blue: 0, alpha: 1)
            for y in stride(from: 0, to: height, by: square) {
                for x in stride(from: 0, to: width, by: square) where (x / square + y / square) % 2 == 0 {
                    canvas.fill(CGRect(x: x, y: y, width: square, height: square))
                }
            }
        }
    }

    /// Noise of a fixed seed: every pixel its own colour, which JPEG cannot squeeze.
    private func noise(_ width: Int, _ height: Int) throws -> CGImage {
        var state: UInt64 = 0x9E37_79B9_7F4A_7C15
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        for index in 0..<bytes.count {
            state = state &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407
            bytes[index] = UInt8(truncatingIfNeeded: state >> 33)
        }
        let provider = try XCTUnwrap(CGDataProvider(data: Data(bytes) as CFData))
        return try XCTUnwrap(CGImage(width: width, height: height, bitsPerComponent: 8, bitsPerPixel: 32,
                                     bytesPerRow: width * 4, space: sRGB,
                                     bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue),
                                     provider: provider, decode: nil, shouldInterpolate: false, intent: .defaultIntent))
    }

    private func scene(_ width: Int, _ height: Int, light: Bool = false) throws -> CGImage {
        return try ChatPhotoTests.scene(width, height, light: light)
    }

    /// A quiet scene made by the test: a sky from teal to sand over a darker ground, a sun at the top left (the side a
    /// mirror would move); `light` all pale and grey, which the light side's bubbles blend into (derive.fit_both moves
    /// the light side's dim to its top for samples near #ebebeb and #ffffff).
    static func scene(_ width: Int, _ height: Int, light: Bool = false) throws -> CGImage {
        return try picture(width, height) { canvas in
            let top: [CGFloat] = light ? [0.97, 0.97, 0.97] : [0.18, 0.42, 0.45]
            let bottom: [CGFloat] = light ? [1, 1, 1] : [0.83, 0.71, 0.52]
            for row in 0..<height {
                let t = CGFloat(row) / CGFloat(Swift.max(height - 1, 1))
                // Core Graphics counts y from the bottom: row 0 is the ground.
                canvas.setFillColor(red: bottom[0] + (top[0] - bottom[0]) * t, green: bottom[1] + (top[1] - bottom[1]) * t,
                                    blue: bottom[2] + (top[2] - bottom[2]) * t, alpha: 1)
                canvas.fill(CGRect(x: 0, y: row, width: width, height: 1))
            }
            canvas.setFillColor(red: light ? 0.93 : 0.35, green: light ? 0.93 : 0.3, blue: light ? 0.93 : 0.24, alpha: 1)
            canvas.fill(CGRect(x: 0, y: 0, width: width, height: height / 4))
            canvas.setFillColor(red: 1, green: light ? 1 : 0.85, blue: light ? 1 : 0.55, alpha: 1)
            canvas.fillEllipse(in: CGRect(x: width / 8, y: height - height / 4, width: width / 6, height: width / 6))
        }
    }

    /// A JPEG of a picture with the properties given (an orientation, EXIF, GPS, TIFF).
    private func jpeg(_ image: CGImage, properties: [CFString: Any] = [:]) throws -> Data {
        let data = NSMutableData()
        let destination = try XCTUnwrap(CGImageDestinationCreateWithData(data, UTType.jpeg.identifier as CFString, 1, nil))
        var all = properties
        all[kCGImageDestinationLossyCompressionQuality] = 0.9
        CGImageDestinationAddImage(destination, image, all as CFDictionary)
        XCTAssertTrue(CGImageDestinationFinalize(destination))
        return data as Data
    }

    /// A place, a date and a camera, as a phone writes them.
    private var placeDateAndCamera: [CFString: Any] {
        return [kCGImagePropertyGPSDictionary: [kCGImagePropertyGPSLatitude: 41.0082, kCGImagePropertyGPSLatitudeRef: "N",
                                                kCGImagePropertyGPSLongitude: 28.9784, kCGImagePropertyGPSLongitudeRef: "E"],
                kCGImagePropertyExifDictionary: [kCGImagePropertyExifDateTimeOriginal: "2026:12:06 10:00:00"],
                kCGImagePropertyTIFFDictionary: [kCGImagePropertyTIFFMake: "TestMaker", kCGImagePropertyTIFFModel: "TestModel"]]
    }

    private func colour(_ pixels: [UInt32], _ width: Int, x: Int, y: Int) -> UInt32 {
        return pixels.indices.contains(y * width + x) ? pixels[y * width + x] : 0
    }

    /// The mean difference of neighbouring pixels across a row in the middle: noise is rough, a blurred picture smooth.
    private func roughness(_ image: CGImage) -> Int {
        let pixels = ChatWallpaperPhotos.pixels(image)
        let y = image.height / 2
        var total = 0
        for x in 1..<image.width {
            let a = KQDerive.channels(colour(pixels, image.width, x: x - 1, y: y))
            let b = KQDerive.channels(colour(pixels, image.width, x: x, y: y))
            total += abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)
        }
        return total / Swift.max(1, image.width - 1)
    }

    /// A view's layers at one pixel a point, #RRGGBBAA row by row.
    private func rendered(_ view: UIView) -> (pixels: [UInt32], width: Int) {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.preferredRange = .standard
        let image = UIGraphicsImageRenderer(bounds: view.bounds, format: format).image { context in
            view.layer.render(in: context.cgContext)
        }
        guard let picture = image.cgImage else {
            return ([], 0)
        }
        return (ChatWallpaperPhotos.pixels(picture), picture.width)
    }

    private func isReddish(_ value: UInt32) -> Bool {
        let c = KQDerive.channels(value)
        return c.red > 180 && c.blue < 80
    }

    private func isBluish(_ value: UInt32) -> Bool {
        let c = KQDerive.channels(value)
        return c.blue > 180 && c.red < 80
    }

    // MARK: - The profile and its folder

    private func folder() throws -> URL {
        let made = FileManager.default.temporaryDirectory.appendingPathComponent("photo-test-\(UUID().uuidString)",
                                                                                 isDirectory: true)
        folders.append(made)
        return made.appendingPathComponent("wallpapers", isDirectory: true)
    }

    private final class Store {
        var kept: String?
    }

    @discardableResult
    private func open(_ document: [String: Any], wallpapers: URL?) throws -> Store {
        var object = document
        object["format"] = AppearanceDocument.format
        let store = Store()
        store.kept = String(decoding: try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]),
                            as: UTF8.self)
        ThemeAppearance.openProfile(stored: store.kept, before: .system, wallpapers: wallpapers) { json in
            store.kept = json
        }
        return store
    }

    private func object(_ store: Store) throws -> [String: Any] {
        let data = try XCTUnwrap(store.kept?.data(using: .utf8))
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func names(_ folder: URL) -> [String] {
        return ChatWallpaperPhotos.names(in: folder).sorted()
    }

    /// A photo file written for an id, as Apply writes it.
    private func storedPhoto(_ id: String, in folder: URL) throws {
        let data = try XCTUnwrap(ChatWallpaperPhotos.encode(try split(320, 240)))
        try ChatWallpaperPhotos.write(data, id: id, in: folder)
    }

    // MARK: - The screen

    private func screen(_ chat: ChatWallpaperTarget?, style: UIUserInterfaceStyle = .light,
                        picked: Data?) -> AirChatWallpaperController {
        let controller = AirChatWallpaperController(chat: chat)
        controller.announcesChanges = false
        controller.photoWorkAtOnce = true
        controller.screenLongest = 1200
        controller.pickPhoto = { give in
            give(picked)
        }
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 2000))
        window.overrideUserInterfaceStyle = style
        let navigation = UINavigationController(rootViewController: UIViewController())
        window.rootViewController = navigation
        window.isHidden = false
        AppLanguage.applyDirection(to: window)
        navigation.pushViewController(controller, animated: false)
        window.layoutIfNeeded()
        controller.view.layoutIfNeeded()
        windows.append(window)
        return controller
    }

    private func target(_ key: String, there: @escaping () -> Bool = { true }) -> ChatWallpaperTarget {
        return ChatWallpaperTarget(key: key, name: "Amina", isThere: there)
    }

    private func wait(until done: () -> Bool, seconds: TimeInterval = 10) {
        let deadline = Date().addingTimeInterval(seconds)
        while !done(), Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
    }

    // MARK: - The picture's way

    /// A picture stored on its side (EXIF orientation 6) comes out upright, its sides swapped, at the kept size: the
    /// left of the stored pixels is the top of the picture.
    func testAPictureTurnedBySixComesOutUprightAtTheKeptSize() throws {
        let data = try jpeg(try split(300, 200), properties: [kCGImagePropertyOrientation: 6])
        let upright = try XCTUnwrap(ChatWallpaperPhotos.decode(data, screenLongest: 1000))
        XCTAssertEqual([upright.width, upright.height], [200, 300], "upright, never enlarged")
        let pixels = ChatWallpaperPhotos.pixels(upright)
        XCTAssertTrue(isReddish(colour(pixels, 200, x: 100, y: 20)), KQDerive.hex(colour(pixels, 200, x: 100, y: 20)))
        XCTAssertTrue(isBluish(colour(pixels, 200, x: 100, y: 280)), KQDerive.hex(colour(pixels, 200, x: 100, y: 280)))
        // At a screen of 150 pixels: 100 by 150.
        let small = try XCTUnwrap(ChatWallpaperPhotos.decode(data, screenLongest: 150))
        XCTAssertEqual([small.width, small.height], [100, 150])
    }

    /// A picture with a place, a date, a camera and a wide-gamut ICC profile is written with nothing but its pixels,
    /// under 1.5 MB, its colours in sRGB.
    func testAPictureWithAPlaceADateACameraAndAProfileIsWrittenClean() throws {
        let p3 = try XCTUnwrap(CGColorSpace(name: CGColorSpace.displayP3))
        let source = try jpeg(try picture(640, 480, space: p3) { canvas in
            canvas.setFillColor(red: 0.2, green: 0.6, blue: 0.4, alpha: 1)
            canvas.fill(CGRect(x: 0, y: 0, width: 640, height: 480))
        }, properties: placeDateAndCamera)
        XCTAssertFalse(KQPhotos.jpegIsClean(source), "the test's picture carries its metadata: \(KQPhotos.jpegMarkers(source))")
        let kept = try XCTUnwrap(ChatWallpaperPhotos.decode(source, screenLongest: 2532))
        let written = try XCTUnwrap(ChatWallpaperPhotos.encode(kept))
        XCTAssertTrue(KQPhotos.jpegIsClean(written), "\(KQPhotos.jpegMarkers(written))")
        XCTAssertLessThanOrEqual(written.count, KQBackgroundTokens.photo.mostBytes)
        let folder = try self.folder()
        try ChatWallpaperPhotos.write(written, id: "00000000000000a1", in: folder)
        let file = try Data(contentsOf: ChatWallpaperPhotos.file(of: "00000000000000a1", in: folder))
        XCTAssertTrue(KQPhotos.jpegIsClean(file), "\(KQPhotos.jpegMarkers(file))")
        let read = try XCTUnwrap(CGImageSourceCreateWithData(file as CFData, nil))
        let properties = CGImageSourceCopyPropertiesAtIndex(read, 0, nil) as? [CFString: Any] ?? [:]
        XCTAssertNil(properties[kCGImagePropertyGPSDictionary], "a place left")
        XCTAssertNil((properties[kCGImagePropertyTIFFDictionary] as? [CFString: Any])?[kCGImagePropertyTIFFMake], "a camera left")
        XCTAssertNil((properties[kCGImagePropertyExifDictionary] as? [CFString: Any])?[kCGImagePropertyExifDateTimeOriginal],
                     "a date left")
        // No profile of its own (ImageIO names the sRGB it assumes for an untagged file): not the source's Display P3.
        XCTAssertFalse(KQPhotos.jpegMarkers(file).contains("APP2"), "an ICC profile left")
        XCTAssertNotEqual(properties[kCGImagePropertyProfileName] as? String, "Display P3", "the source's profile left")
    }

    /// A large noisy picture is over 1.5 MB at the first quality: the ladder goes on until one fits, or writes the last.
    func testALargeNoisyPictureWalksTheLadder() throws {
        let image = try noise(2560, 1920)
        var tried: [KQPhotos.Attempt] = []
        let data = try XCTUnwrap(ChatWallpaperPhotos.encode(image) { picture, attempt in
            tried.append(attempt)
            return ChatWallpaperPhotos.jpeg(picture, attempt: attempt)
        })
        let attempts = KQPhotos.jpegAttempts(width: 2560, height: 1920)
        XCTAssertGreaterThan(tried.count, 1, "the first quality fits a noisy picture of 2560 by 1920")
        XCTAssertEqual(tried, Array(attempts.prefix(tried.count)), "in the order of the ladder")
        XCTAssertTrue(data.count <= KQBackgroundTokens.photo.mostBytes || tried.count == attempts.count,
                      "\(data.count) bytes after \(tried.count) attempts")
        XCTAssertTrue(KQPhotos.jpegIsClean(data))
    }

    // MARK: - The folder and the sweep

    /// The folder is marked so that no backup takes it.
    func testTheFolderIsExcludedFromBackups() throws {
        let folder = try self.folder()
        try storedPhoto("00000000000000b2", in: folder)
        let values = try folder.resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(values.isExcludedFromBackup, true)
        XCTAssertEqual(names(folder), ["00000000000000b2.jpg"], "the .part renamed")
    }

    /// A write cut between its rename and the document leaves a file no entry names, and a write cut before its rename
    /// a .part: the next opening of the profile sweeps both, and keeps the photo the document names.
    func testACrashBetweenTheRenameAndTheDocumentIsCleanedByTheNextSweep() throws {
        let folder = try self.folder()
        try storedPhoto("00000000000000c3", in: folder)
        try storedPhoto("00000000000000c4", in: folder)
        try Data([0xFF, 0xD8]).write(to: folder.appendingPathComponent("00000000000000c5.jpg.part"))
        XCTAssertEqual(names(folder).count, 3)
        try open(["background": ["kind": "photo", "photo": "00000000000000c3"]], wallpapers: folder)
        XCTAssertEqual(names(folder), ["00000000000000c3.jpg"])
    }

    /// Reset for this chat, a chat that goes (its entry reset by the paths of part 2), a replaced photo and Restore
    /// default appearance each leave no file of the photo whose entry went.
    func testResetAChatThatGoesAReplacedPhotoAndRestoreLeaveNoFile() throws {
        let folder = try self.folder()
        for id in ["00000000000000d1", "00000000000000d2", "00000000000000d3"] {
            try storedPhoto(id, in: folder)
        }
        try open(["background": ["kind": "photo", "photo": "00000000000000d1"],
                  "chats": [ChatPhotoTests.amina: ["kind": "photo", "photo": "00000000000000d2"],
                            ChatPhotoTests.bilal: ["kind": "photo", "photo": "00000000000000d3"]]], wallpapers: folder)
        XCTAssertEqual(names(folder).count, 3)
        XCTAssertTrue(ThemeAppearance.resetChatBackground(chat: ChatPhotoTests.amina))
        XCTAssertEqual(names(folder), ["00000000000000d1.jpg", "00000000000000d3.jpg"], "Reset for this chat")
        XCTAssertTrue(ThemeAppearance.resetChatBackground(chat: ChatPhotoTests.bilal))
        XCTAssertEqual(names(folder), ["00000000000000d1.jpg"], "a chat that goes")
        XCTAssertTrue(ThemeAppearance.applyBackground(.pattern("dots"), announce: false))
        XCTAssertEqual(names(folder), [], "a replaced photo")
        try storedPhoto("00000000000000d4", in: folder)
        XCTAssertTrue(ThemeAppearance.applyBackground(KQBackground(kind: .photo, photo: "00000000000000d4"), announce: false))
        XCTAssertEqual(names(folder), ["00000000000000d4.jpg"])
        ThemeAppearance.restore(announce: false)
        XCTAssertEqual(names(folder), [], "Restore default appearance")
    }

    /// A photo entry whose file is not there (a restored backup) draws as none, the row says None, the screen opens
    /// with None marked and Your photo empty; the entry stays as written.
    func testAPhotoWithoutItsFileDrawsNoneAndKeepsItsEntry() throws {
        let folder = try self.folder()
        let store = try open(["background": ["kind": "photo", "photo": "00000000000000e5", "dim": 0.2]], wallpapers: folder)
        XCTAssertEqual(ThemeAppearance.drawnBackground(forChat: ChatPhotoTests.amina), KQBackground.none)
        XCTAssertEqual(ThemeAppearance.background.kind, .photo, "the entry as read")
        XCTAssertEqual(AirWallpaperTileKind.rowValue(ThemeAppearance.drawnBackground(forChat: nil)), "None")
        let controller = screen(nil, picked: nil)
        XCTAssertEqual(controller.start, KQBackground.none)
        XCTAssertTrue(try XCTUnwrap(controller.tiles.first { $0.kind == .none }).isMarked)
        // KHANDAQ (redesign v2, C11 `wallpaper`): Your photo is the row under the tiles.
        XCTAssertFalse(controller.photoRow.hasPhoto, "Your photo empty")
        XCTAssertEqual((try object(store)["background"] as? [String: Any])?["photo"] as? String, "00000000000000e5",
                       "the entry stays")
        let wallpaper = ChatWallpaperView(frame: CGRect(x: 0, y: 0, width: 100, height: 100))
        XCTAssertEqual(wallpaper.background, KQBackground.none)
        if let folder = shots {
            try shoot(controller, "gone-screen-light-en", in: folder)
            let appearance = AirAppearanceController()
            let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 1400))
            window.overrideUserInterfaceStyle = .light
            window.rootViewController = UINavigationController(rootViewController: appearance)
            window.isHidden = false
            windows.append(window)
            appearance.showThemes()
            window.layoutIfNeeded()
            XCTAssertEqual(appearance.wallpaperRow.accessibilityValue, "None")
            let format = UIGraphicsImageRendererFormat()
            format.scale = 2
            format.preferredRange = .standard
            let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { context in
                window.layer.render(in: context.cgContext)
            }
            try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: folder.appendingPathComponent("gone-row-light-en.png"))
        }
        // Its file back: the photo draws and the row says so.
        try storedPhoto("00000000000000e5", in: folder)
        XCTAssertEqual(wallpaper.background.photo, "00000000000000e5")
        XCTAssertEqual(AirWallpaperTileKind.rowValue(ThemeAppearance.drawnBackground(forChat: nil)), "Your photo")
    }

    // MARK: - The screen

    /// A picture chosen: the tile holds it at blur 0 with the defaults' dim; Dim moves the side in force only; Apply
    /// writes its file (clean, under 1.5 MB) and its entry with both dims and the samples; then Blur gives way to its
    /// line and Choose another photo stands.
    func testDimMovesOneSideAndApplyWritesTheFileAndTheEntry() throws {
        let folder = try self.folder()
        let store = try open(["mode": "light"], wallpapers: folder)
        let controller = screen(target(ChatPhotoTests.amina), picked: try jpeg(try split(800, 600)))
        XCTAssertFalse(controller.photoRow.hasPhoto)
        XCTAssertFalse(controller.tiles.contains { $0.kind == .photo }, "Your photo is a tile again")
        controller.choose(.photo)
        XCTAssertEqual(controller.tile, .photo)
        XCTAssertTrue(controller.photoIsNew)
        XCTAssertTrue(controller.photoRow.hasPhoto, "the row holds the picture")
        XCTAssertTrue(controller.photoRow.isChosen, "the row is not marked chosen")
        XCTAssertEqual(controller.shown.blur, 0)
        XCTAssertEqual(controller.shown.dimDark, KQBackgroundTokens.defaults.dimDark)
        XCTAssertEqual(controller.sliders.filter { !$0.isHidden }.map { $0.setting }, [.dim, .blur])
        controller.choose(.dim, 0.3)
        XCTAssertEqual(controller.shown.dimLight, 0.3)
        XCTAssertEqual(controller.shown.dimDark, KQBackgroundTokens.defaults.dimDark, "the other side keeps its dim")
        XCTAssertFalse(controller.bar.isHidden)
        XCTAssertTrue(controller.apply())
        let id = try XCTUnwrap(controller.start.photo)
        XCTAssertEqual(names(folder), ["\(id).jpg"])
        let file = try Data(contentsOf: ChatWallpaperPhotos.file(of: id, in: folder))
        XCTAssertTrue(KQPhotos.jpegIsClean(file))
        XCTAssertLessThanOrEqual(file.count, KQBackgroundTokens.photo.mostBytes)
        let entry = try XCTUnwrap((try object(store)["chats"] as? [String: Any])?[ChatPhotoTests.amina] as? [String: Any])
        XCTAssertEqual(entry["photo"] as? String, id)
        XCTAssertEqual(entry["dim"] as? [String: Double], ["light": 0.3, "dark": KQBackgroundTokens.defaults.dimDark])
        XCTAssertEqual(entry["blur"] as? Int, 0)
        XCTAssertEqual((entry["samples"] as? [String])?.count, 2)
        XCTAssertFalse(controller.photoIsNew)
        XCTAssertFalse(controller.blurNote.isHidden, "To change the blur, choose the photo again")
        XCTAssertEqual(controller.sliders.filter { !$0.isHidden }.map { $0.setting }, [.dim])
        XCTAssertFalse(controller.choosePhotoButton.superview?.isHidden ?? true)
        XCTAssertTrue(controller.bar.isHidden)
        // Another photo replaces it: its dim starts at the replaced one's, and Apply leaves one file.
        controller.takePicked(try jpeg(try checkerboard(400, 300, square: 50)))
        // The person's dim (the fit may raise what is shown over a checkerboard).
        XCTAssertEqual(controller.chosen.dimLight, 0.3, "the dim of the photo it replaces")
        XCTAssertTrue(controller.apply())
        XCTAssertEqual(names(folder).count, 1, "the replaced photo's file goes")
        XCTAssertNotEqual(controller.start.photo, id, "a new id")
    }

    /// The samples follow the blur: a checkerboard's darkest are black at blur 0 and grey when blurred.
    func testTheSamplesChangeWithTheBlur() throws {
        try open(["mode": "light"], wallpapers: try folder())
        let controller = screen(nil, picked: try jpeg(try checkerboard(640, 480, square: 40)))
        controller.choose(.photo)
        let sharp = try XCTUnwrap(controller.photo?.samples)
        controller.choose(.blur, 24)
        XCTAssertEqual(controller.shown.blur, 24)
        let blurred = try XCTUnwrap(controller.photo?.samples)
        XCTAssertNotEqual(sharp, blurred)
        let dark = try XCTUnwrap(KQDerive.colour(sharp[0])), darkBlurred = try XCTUnwrap(KQDerive.colour(blurred[0]))
        XCTAssertLessThan(KQDerive.channels(dark).red, KQDerive.channels(darkBlurred).red, "the blur greys the darkest")
    }

    /// A file that does not decode says "This picture could not be opened" and leaves the screen as it was; cancelling
    /// the picker changes nothing.
    func testAPictureThatDoesNotOpenSaysSoAndCancelChangesNothing() throws {
        try open(["mode": "light", "background": ["kind": "pattern", "pattern": "dots"]], wallpapers: try folder())
        let controller = screen(nil, picked: nil)
        controller.choose(.photo)
        XCTAssertNil(controller.photo, "cancelled: nothing")
        XCTAssertTrue(controller.photoLine.isHidden)
        controller.takePicked(Data("not a picture".utf8))
        XCTAssertFalse(controller.photoLine.isHidden)
        XCTAssertEqual(controller.photoLine.text, "This picture could not be opened")
        XCTAssertNil(controller.photo)
        XCTAssertEqual(controller.tile, .pattern("dots"))
        XCTAssertTrue(controller.bar.isHidden)
    }

    /// Apply pressed while the blur is still being made is taken: the bar stays, then the file and the document; Cancel
    /// during the work drops it and writes nothing.
    func testApplyWhileTheWorkRunsWaitsAndCancelDropsIt() throws {
        let folder = try self.folder()
        let store = try open(["mode": "light"], wallpapers: folder)
        let controller = screen(nil, picked: try jpeg(try noise(1200, 900)))
        controller.photoWorkAtOnce = false
        controller.choose(.photo)
        wait(until: { controller.photo != nil && !controller.working })
        XCTAssertTrue(controller.photoIsNew)
        controller.choose(.blur, 12)
        XCTAssertTrue(controller.working, "the blur runs off the main thread")
        XCTAssertTrue(controller.apply(), "Apply is taken while the work runs")
        XCTAssertTrue(controller.applyWaiting)
        XCTAssertFalse(controller.bar.isHidden, "the bar stays")
        wait(until: { !controller.applyWaiting && !controller.working }, seconds: 20)
        let id = try XCTUnwrap(controller.start.photo)
        XCTAssertEqual(names(folder), ["\(id).jpg"])
        XCTAssertEqual((try object(store)["background"] as? [String: Any])?["blur"] as? Int, 12)
        let file = try XCTUnwrap(ChatWallpaperPhotos.load(id, maxPixel: 1200))
        XCTAssertLessThan(roughness(file), 30, "the file holds the blurred picture, not the noise")

        // Another photo, and Cancel while its picture is made: nothing written, the file of the first stays.
        controller.takePicked(try jpeg(try checkerboard(1200, 900, square: 30)))
        XCTAssertTrue(controller.working)
        controller.cancel()
        ChatWallpaperPhotos.queue.sync {}
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        XCTAssertFalse(controller.working)
        XCTAssertEqual(controller.photo?.photo, id, "Cancel drops the work")
        XCTAssertEqual(names(folder), ["\(id).jpg"])

        // Another photo, Apply, and Cancel while its file is written: the file that landed goes, the entry stays.
        controller.takePicked(try jpeg(try checkerboard(1200, 900, square: 30)))
        wait(until: { !controller.working })
        XCTAssertTrue(controller.photoIsNew)
        XCTAssertTrue(controller.apply())
        XCTAssertTrue(controller.working, "the encoding runs off the main thread")
        controller.cancel()
        ChatWallpaperPhotos.queue.sync {}
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        XCTAssertEqual(names(folder), ["\(id).jpg"], "a dropped write leaves no file")
        XCTAssertEqual((try object(store)["background"] as? [String: Any])?["photo"] as? String, id)
    }

    /// The blur's edges are clamped: a picture of one colour keeps that colour to its corners at the largest blur.
    func testTheBlurClampsItsEdges() throws {
        let sand = try picture(400, 300) { canvas in
            canvas.setFillColor(red: 0.85, green: 0.72, blue: 0.5, alpha: 1)
            canvas.fill(CGRect(x: 0, y: 0, width: 400, height: 300))
        }
        let blurred = try XCTUnwrap(ChatWallpaperPhotos.blurred(sand, blur: 24))
        XCTAssertEqual([blurred.width, blurred.height], [400, 300])
        let pixels = ChatWallpaperPhotos.pixels(blurred)
        let middle = KQDerive.channels(colour(pixels, 400, x: 200, y: 150))
        for (x, y) in [(0, 0), (399, 0), (0, 299), (399, 299), (200, 0), (0, 150)] {
            let edge = KQDerive.channels(colour(pixels, 400, x: x, y: y))
            let off = abs(edge.red - middle.red) + abs(edge.green - middle.green) + abs(edge.blue - middle.blue)
            XCTAssertLessThanOrEqual(off, 6, "the edge at (\(x), \(y)) faded by \(off)")
        }
    }

    /// A photo between its file and its entry is held: a sweep meanwhile (another write of the document) passes over its
    /// file and its .part; released, the next sweep takes them.
    func testAPhotoBeingWrittenIsPassedOverBySweeps() throws {
        let folder = try self.folder()
        try open(["mode": "light"], wallpapers: folder)
        let id = "00000000000000a9"
        ChatWallpaperPhotos.hold(id)
        defer {
            ChatWallpaperPhotos.release(id)
        }
        try storedPhoto(id, in: folder)
        try Data([0xFF, 0xD8]).write(to: folder.appendingPathComponent("\(id).jpg.part"))
        XCTAssertTrue(ThemeAppearance.applyBackground(.pattern("dots"), announce: false))
        XCTAssertEqual(names(folder), ["\(id).jpg", "\(id).jpg.part"])
        ChatWallpaperPhotos.release(id)
        ThemeAppearance.sweepPhotos()
        XCTAssertEqual(names(folder), [])
    }

    /// Nothing logged by Your photo names a path, a file, an id or a colour: the steps and sizes only.
    func testNothingIsLoggedWithAPathOrAnId() throws {
        let folder = try self.folder()
        try open(["mode": "light"], wallpapers: folder)
        let controller = screen(nil, picked: try jpeg(try split(500, 400)))
        controller.choose(.photo)
        controller.choose(.blur, 4)
        XCTAssertTrue(controller.apply())
        controller.takePicked(Data("broken".utf8))
        ThemeAppearance.restore(announce: false)
        let id = try XCTUnwrap(controller.start.photo)
        XCTAssertFalse(logged.isEmpty, "the steps are logged")
        for line in logged {
            XCTAssertFalse(line.contains(folder.path), "a path in: \(line)")
            XCTAssertFalse(line.contains("wallpapers/"), "a path in: \(line)")
            XCTAssertFalse(line.contains(id), "an id in: \(line)")
            XCTAssertFalse(line.contains(".jpg"), "a file in: \(line)")
            XCTAssertNil(line.range(of: "#[0-9a-fA-F]{6}", options: .regularExpression), "a colour in: \(line)")
        }
    }

    /// The picker's answer and Apply do nothing once the chat or what the screen was opened from went.
    func testNothingIsDoneOnceTheChatWent() throws {
        let folder = try self.folder()
        let store = try open(["mode": "light"], wallpapers: folder)
        var there = true
        let controller = screen(target(ChatPhotoTests.amina, there: { there }), picked: try jpeg(try split(300, 200)))
        controller.choose(.photo)
        controller.choose(.dim, 0.2)
        there = false
        XCTAssertFalse(controller.apply())
        controller.takePicked(try jpeg(try checkerboard(200, 200, square: 20)))
        XCTAssertEqual(names(folder), [], "no file")
        XCTAssertNil(try object(store)["chats"], "no entry")
    }

    /// The veil of the side drawn: the light side's Dim over the light theme, the dark side's over the dark.
    func testTheDimOfTheSideDrawnVeilsThePhoto() throws {
        let folder = try self.folder()
        try storedPhoto("00000000000000f7", in: folder)
        try open(["mode": "light", "background": ["kind": "photo", "photo": "00000000000000f7", "dim": ["light": 0.5, "dark": 0]]],
                 wallpapers: folder)
        for dark in [false, true] {
            let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 200, height: 300))
            window.overrideUserInterfaceStyle = dark ? .dark : .light
            window.isHidden = false
            windows.append(window)
            let view = ChatWallpaperView(frame: window.bounds)
            window.addSubview(view)
            wait(until: {
                view.layoutIfNeeded()
                return view.photoDrawn != nil
            })
            let drawn = rendered(view)
            let red = KQDerive.channels(colour(drawn.pixels, drawn.width, x: 10, y: 150))
            if dark {
                XCTAssertLessThan(red.green, 40, "the dark side at dim 0: \(red)")
            }
            else {
                XCTAssertGreaterThan(red.green, 70, "the light side at dim 0.5 veils the red: \(red)")
            }
        }
    }

    // MARK: - Pictures for the eyes

    /// The screen's window drawn at two pixels a point, as far down as its content goes.
    private func shoot(_ controller: AirChatWallpaperController, _ name: String, in folder: URL) throws {
        let window = try XCTUnwrap(controller.view.window)
        controller.view.setNeedsLayout()
        window.layoutIfNeeded()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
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

    private func closeScreens() {
        windows.forEach {
            $0.rootViewController = nil
            $0.isHidden = true
        }
        windows = []
    }

    /// The screens of Your photo in English and Arabic, light and dark: the screen of every chat and a chat's with the
    /// empty tile, a photo chosen at blur 0, at blur 12 with Dim moved, applied (its line and Choose another photo),
    /// a picture that does not open; and the fit's line with Set back on a light photo in the dark theme.
    func testShotsOfTheScreens() throws {
        guard let folder = shots else {
            throw XCTSkip("TEST_RUNNER_WALLPAPER_SHOTS names no folder")
        }
        UIView.setAnimationsEnabled(false)
        for code in ["en", "ar"] {
            AppLanguage.set(code)
            for dark in [false, true] {
                let side = dark ? "dark" : "light", style: UIUserInterfaceStyle = dark ? .dark : .light
                try open(["mode": side], wallpapers: try self.folder())
                let picked = try jpeg(try scene(1200, 900))
                let every = screen(nil, style: style, picked: picked)
                XCTAssertFalse(try XCTUnwrap(every.tiles.last).emptyPlate.isHidden)
                try shoot(every, "every-empty-\(side)-\(code)", in: folder)
                every.choose(.photo)
                try shoot(every, "every-photo-blur0-\(side)-\(code)", in: folder)
                every.choose(.blur, 12)
                every.choose(.dim, dark ? 0.5 : 0.25)
                try shoot(every, "every-photo-blur12-dim-\(side)-\(code)", in: folder)
                XCTAssertTrue(every.apply())
                try shoot(every, "every-applied-\(side)-\(code)", in: folder)
                closeScreens()

                // A chat's screen in a profile of its own, so the wallpaper of every chat is none there.
                ThemeAppearance.closeProfile()
                try open(["mode": side], wallpapers: try self.folder())
                let chat = screen(target(ChatPhotoTests.amina), style: style, picked: picked)
                XCTAssertFalse(try XCTUnwrap(chat.tiles.last).emptyPlate.isHidden)
                try shoot(chat, "chat-empty-\(side)-\(code)", in: folder)
                chat.choose(.photo)
                try shoot(chat, "chat-photo-blur0-\(side)-\(code)", in: folder)
                chat.choose(.blur, 12)
                chat.choose(.dim, dark ? 0.5 : 0.25)
                try shoot(chat, "chat-photo-blur12-dim-\(side)-\(code)", in: folder)
                chat.takePicked(Data("not a picture".utf8))
                try shoot(chat, "chat-error-\(side)-\(code)", in: folder)
                closeScreens()
                ThemeAppearance.closeProfile()
            }
            try open(["mode": "dark"], wallpapers: try self.folder())
            let fit = screen(nil, style: .dark, picked: try jpeg(try scene(1200, 900, light: true)))
            fit.choose(.photo)
            XCTAssertEqual(fit.moves.first?.setting, "dim", "a light photo raises the light side's dim")
            XCTAssertEqual(fit.moves.first?.sides, [.light])
            try shoot(fit, "fit-light-photo-dark-\(code)", in: folder)
            fit.setBack()
            try shoot(fit, "fit-set-back-dark-\(code)", in: folder)
            closeScreens()
            ThemeAppearance.closeProfile()
        }
    }

    // MARK: - The conversation

    /// A conversation draws the stored photo aspect-filled under the dim of its side, decoded once at its size off the
    /// main thread; the same pixels right to left.
    func testAConversationDrawsTheStoredPhotoNeverMirrored() throws {
        let folder = try self.folder()
        try storedPhoto("00000000000000f6", in: folder)
        try open(["mode": "light", "background": ["kind": "photo", "photo": "00000000000000f6", "dim": 0]],
                 wallpapers: folder)
        var pictures: [Data] = []
        for rightToLeft in [false, true] {
            let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 200, height: 300))
            window.overrideUserInterfaceStyle = .light
            window.isHidden = false
            windows.append(window)
            let view = ChatWallpaperView(frame: window.bounds)
            view.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
            window.addSubview(view)
            view.layoutIfNeeded()
            wait(until: {
                view.layoutIfNeeded()
                return view.photoDrawn != nil
            })
            XCTAssertNotNil(view.photoDrawn, "the stored picture drawn")
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            let image = UIGraphicsImageRenderer(bounds: view.bounds, format: format).image { context in
                view.layer.render(in: context.cgContext)
            }
            pictures.append(try XCTUnwrap(UIImagePNGRepresentation(image)))
            if let cg = image.cgImage {
                let pixels = ChatWallpaperPhotos.pixels(cg)
                // Red on the left, blue on the right, whatever the direction.
                XCTAssertTrue(isReddish(colour(pixels, cg.width, x: 10, y: 150)), "left: \(rightToLeft)")
                XCTAssertTrue(isBluish(colour(pixels, cg.width, x: cg.width - 10, y: 150)), "right: \(rightToLeft)")
            }
        }
        XCTAssertEqual(pictures.first, pictures.last, "never mirrored")
    }
}

/// KHANDAQ (task 16, stage 3, part 3, design/DESIGN.md "Chat backgrounds"): the corners of a bubble over its picture show
/// what the wallpaper draws there. Over a photo they are cut (a mask of the bubble's path on the picture); over a solid
/// colour moved by its brightness they are painted in that ground, which costs no pass off screen; the same while the
/// row is chosen in Select, whose light stays in the bubble's shape. The picture is a place's map tile; the photo is
/// made by the test.
final class ChatPhotoCornerTests: CellSnapshotTest {
    private var windows: [UIWindow] = []
    private var folders: [URL] = []

    override func tearDown() {
        windows.forEach {
            $0.subviews.forEach { $0.removeFromSuperview() }
            $0.isHidden = true
        }
        windows = []
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        ThemeAppearance.closeProfile()
        KQPalette.current = KQPalette(theme: "air", black: false)
        folders.forEach { try? FileManager.default.removeItem(at: $0) }
        folders = []
        super.tearDown()
    }

    private func open(_ background: [String: Any], wallpapers: URL? = nil) throws {
        let object: [String: Any] = ["format": AppearanceDocument.format, "mode": "light", "background": background]
        let json = String(decoding: try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]), as: UTF8.self)
        ThemeAppearance.openProfile(stored: json, before: .system, wallpapers: wallpapers) { _ in }
    }

    /// A folder holding one photo of plain red, made by the test.
    private func redPhoto(_ id: String) throws -> URL {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("photo-corner-\(UUID().uuidString)", isDirectory: true)
        folders.append(folder)
        let space = try XCTUnwrap(CGColorSpace(name: CGColorSpace.sRGB))
        let canvas = try XCTUnwrap(CGContext(data: nil, width: 300, height: 400, bitsPerComponent: 8, bytesPerRow: 0,
                                             space: space, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue))
        canvas.setFillColor(red: 0.9, green: 0.1, blue: 0.1, alpha: 1)
        canvas.fill(CGRect(x: 0, y: 0, width: 300, height: 400))
        let picture = try XCTUnwrap(canvas.makeImage())
        try ChatWallpaperPhotos.write(try XCTUnwrap(ChatWallpaperPhotos.encode(picture)), id: id, in: folder)
        return folder
    }

    /// A place's row (its map's tile is the bubble's picture), measured and laid out first as the log does it, then in a
    /// log over the wallpaper of every chat; the row chosen in Select when asked. Nothing lays the bubble out again on
    /// purpose: joining the window does (BubbleView.didMoveToWindow).
    private func row(chosen: Bool = false) throws -> (host: UIView, wallpaper: ChatWallpaperView, bubble: BubbleView) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 400))
        window.overrideUserInterfaceStyle = .light
        window.isHidden = false
        windows.append(window)
        let host = UIView(frame: window.bounds)
        window.addSubview(host)
        let log = UITableView(frame: host.bounds, style: .plain)
        log.backgroundColor = .clear
        host.addSubview(log)
        let wallpaper = ChatWallpaperView.install(under: log, in: host)
        let model = AirEntryTextCellModel()
        model.message = "41.00824, 28.97836"
        model.timeText = "9:41"
        model.locationLatitude = 41.00824
        model.locationLongitude = 28.97836
        let cell = AirEntryTextCell()
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        cell.frame.origin.y = 60
        log.addSubview(cell)
        if chosen {
            cell.setEditing(true, animated: false)
            cell.setSelected(true, animated: false)
        }
        let deadline = Date().addingTimeInterval(10)
        repeat {
            host.layoutIfNeeded()
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        } while wallpaper.background.kind == .photo && wallpaper.photoDrawn == nil && Date() < deadline
        cell.layoutIfNeeded()
        XCTAssertNotNil(cell.bubbleView.pictureView, "the place has its map's tile")
        return (host, wallpaper, cell.bubbleView)
    }

    /// The colour at a point of a view's layers as they stand, at one pixel a point.
    private func colour(of view: UIView, at point: CGPoint) -> UInt32 {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.preferredRange = .standard
        let image = UIGraphicsImageRenderer(bounds: view.bounds, format: format).image { context in
            view.layer.render(in: context.cgContext)
        }
        guard let picture = image.cgImage else {
            return 0
        }
        let pixels = ChatWallpaperPhotos.pixels(picture)
        let index = Int(point.y) * picture.width + Int(point.x)
        return pixels.indices.contains(index) ? pixels[index] : 0
    }

    /// The tips of the bubble's two top corners, outside its round shape, show what the wallpaper alone draws there.
    private func assertTheTipsShowTheWallpaper(_ shown: (host: UIView, wallpaper: ChatWallpaperView, bubble: BubbleView),
                                               _ message: String, file: StaticString = #filePath, line: UInt = #line) {
        let bubble = shown.bubble
        for tip in [CGPoint(x: 1, y: 1), CGPoint(x: bubble.bounds.width - 2, y: 1)] {
            let drawn = KQDerive.channels(colour(of: shown.host, at: bubble.convert(tip, to: shown.host)))
            let ground = KQDerive.channels(colour(of: shown.wallpaper, at: bubble.convert(tip, to: shown.wallpaper)))
            let off = abs(drawn.red - ground.red) + abs(drawn.green - ground.green) + abs(drawn.blue - ground.blue)
            XCTAssertLessThanOrEqual(off, 6, "\(message): the tip at \(tip) is \(drawn), the wallpaper \(ground)",
                                     file: file, line: line)
        }
    }

    private func isCut(_ bubble: BubbleView) -> Bool {
        return bubble.pictureView?.layer.mask is AirBubbleCutLayer
    }

    /// Over a photo the corners are cut: the photo shows in them, not the ground of the log.
    func testTheCornersOverAPhotoShowThePhoto() throws {
        try open(["kind": "photo", "photo": "00000000000000c7", "dim": 0], wallpapers: try redPhoto("00000000000000c7"))
        let shown = try row()
        XCTAssertNotNil(shown.wallpaper.photoDrawn, "the photo drawn")
        XCTAssertTrue(isCut(shown.bubble), "a mask over a photo")
        assertTheTipsShowTheWallpaper(shown, "a photo")
    }

    /// Over a solid colour moved by its brightness the corners are painted in that ground, with no mask; chosen in
    /// Select, the same.
    func testTheCornersOverASolidColourArePaintedInItsGroundAndChosenToo() throws {
        try open(["kind": "solid", "colour": ["light": "#d9c6a5", "dark": "#1e2622"], "brightness": -0.1])
        for chosen in [false, true] {
            let shown = try row(chosen: chosen)
            XCTAssertFalse(isCut(shown.bubble), "no mask over a flat ground")
            assertTheTipsShowTheWallpaper(shown, chosen ? "a solid colour, chosen in Select" : "a solid colour")
        }
    }

    /// A bubble in no log stands over no wallpaper: its corners are painted and nothing of it is masked, whatever the
    /// wallpaper of every chat in the open profile (a row measured before it joins the log, a copy drawn elsewhere).
    func testABubbleInNoLogIsNeverCut() throws {
        try open(["kind": "pattern", "pattern": "honeycomb", "intensity": 1])
        let model = AirEntryTextCellModel()
        model.message = "41.00824, 28.97836"
        model.timeText = "9:41"
        model.locationLatitude = 41.00824
        model.locationLongitude = 28.97836
        let cell = AirEntryTextCell()
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        XCTAssertNotNil(cell.bubbleView.pictureView)
        var layers = [cell.contentView.layer]
        while let layer = layers.popLast() {
            XCTAssertNil(layer.mask, "\(layer)")
            layers.append(contentsOf: layer.sublayers ?? [])
        }
        let cover = try XCTUnwrap(cell.bubbleView.subviews.first { $0 is AirBubbleCoverView })
        XCTAssertEqual(cover.alpha, 1, "the corners painted")
    }

    /// Over a pattern too the corners are cut; over none they are painted.
    func testTheCornersAreCutOverAPatternAndPaintedOverNone() throws {
        try open(["kind": "pattern", "pattern": "honeycomb", "intensity": 1])
        XCTAssertTrue(isCut(try row().bubble), "a mask over a pattern")
        ThemeAppearance.closeProfile()
        try open(["kind": "none"])
        let plain = try row()
        XCTAssertFalse(isCut(plain.bubble), "no mask over none")
        assertTheTipsShowTheWallpaper(plain, "none")
    }
}
