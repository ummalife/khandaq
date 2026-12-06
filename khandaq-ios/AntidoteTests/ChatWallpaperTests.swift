// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 3, part 1): the wallpaper under the log (ChatWallpaperView, design/DESIGN.md "Chat
/// backgrounds"): one tile bitmap per pattern, scale and screen scale, two kept at most; where strokes cross nothing
/// grows darker than one stroke; none and a gradient on the black side are plain black; the gradients run from the
/// ground to their stop as the tokens draw them; the layer is the same right to left; and the conversations stand on
/// it, their log clear over it. With TEST_RUNNER_WALLPAPER_SHOTS set to a folder, a conversation with one person on
/// every wallpaper in light, dark and black, in English and Arabic, is written there as pictures for the eyes.
final class ChatWallpaperTests: XCTestCase {
    private var windows: [UIWindow] = []
    private var directories: [URL] = []

    override func tearDown() {
        windows.forEach { $0.isHidden = true }
        windows = []
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        ThemeAppearance.closeProfile()
        KQPalette.current = KQPalette(theme: "air", black: false)
        // The bars of the test app in its own theme again (a conversation of the profile's theme set them).
        ThemeChrome.applyGlobalAppearance(ThemeAppearance.resolvedTheme())
        Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
        UserDefaults.standard.set("en", forKey: AppLanguage.storageKey)
        UIView.appearance().semanticContentAttribute = .forceLeftToRight
        super.tearDown()
    }

    // MARK: - Pictures

    /// The pixels of a picture as RGBA bytes in sRGB, row by row.
    private struct Pixels {
        let width: Int
        let height: Int
        let bytes: [UInt8]

        init?(_ image: UIImage) {
            guard let cgImage = image.cgImage, let space = CGColorSpace(name: CGColorSpace.sRGB) else {
                return nil
            }
            let wide = cgImage.width, high = cgImage.height
            var bytes = [UInt8](repeating: 0, count: wide * high * 4)
            let drawn = bytes.withUnsafeMutableBytes { buffer -> Bool in
                guard let context = CGContext(data: buffer.baseAddress, width: wide, height: high, bitsPerComponent: 8,
                                              bytesPerRow: wide * 4, space: space,
                                              bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
                    return false
                }
                context.draw(cgImage, in: CGRect(x: 0, y: 0, width: wide, height: high))
                return true
            }
            guard drawn else {
                return nil
            }
            width = wide
            height = high
            self.bytes = bytes
        }

        /// #RRGGBBAA of a pixel, (0, 0) at the top left.
        func at(_ x: Int, _ y: Int) -> UInt32 {
            guard x >= 0, y >= 0, x < width, y < height else {
                return 0
            }
            let index = (y * width + x) * 4
            return UInt32(bytes[index]) << 24 | UInt32(bytes[index + 1]) << 16 | UInt32(bytes[index + 2]) << 8
                | UInt32(bytes[index + 3])
        }

        /// The pixels that differ from another picture's over the rows both cover whole, from their top left corners
        /// (a log of a fractional height ends in a row partly covered), and the first of them; a picture of another
        /// width differs everywhere.
        func differences(_ other: Pixels) -> (count: Int, first: String) {
            guard width == other.width else {
                return (width * height, "widths \(width) and \(other.width)")
            }
            var count = 0
            var first = ""
            for y in 0..<max(0, min(height, other.height) - 1) {
                for x in 0..<width where at(x, y) != other.at(x, y) {
                    count += 1
                    if first.isEmpty {
                        first = "(\(x), \(y)) of \(width) x \(height) and \(other.height): " +
                            String(format: "#%08x, #%08x", at(x, y), other.at(x, y))
                    }
                }
            }
            return (count, first)
        }

        /// The darkest pixel by the sum of its channels.
        var darkest: UInt32 {
            var best: UInt32 = 0xFFFF_FFFF
            var bestSum = Int.max
            for y in 0..<height {
                for x in 0..<width {
                    let value = at(x, y)
                    let channels = KQDerive.channels(value)
                    let sum = channels.red + channels.green + channels.blue
                    if sum < bestSum {
                        bestSum = sum
                        best = value
                    }
                }
            }
            return best
        }
    }

    private func hex(_ value: UInt32) -> String {
        return String(format: "#%08x", value)
    }

    private func near(_ a: UInt32, _ b: UInt32, within tolerance: Int) -> Bool {
        let x = KQDerive.channels(a), y = KQDerive.channels(b)
        return abs(x.red - y.red) <= tolerance && abs(x.green - y.green) <= tolerance && abs(x.blue - y.blue) <= tolerance
    }

    /// A wallpaper of `size` in a window of its own on a side, laid out.
    private func wallpaper(_ background: KQBackground, palette: KQPalette = KQPalette(theme: "air", black: false),
                           dark: Bool = false, size: CGSize = CGSize(width: 160, height: 240),
                           tiles: KQPatternTiles = KQPatternTiles(limit: 2), rightToLeft: Bool = false) -> ChatWallpaperView {
        let window = UIWindow(frame: CGRect(origin: .zero, size: size))
        window.overrideUserInterfaceStyle = dark ? .dark : .light
        window.isHidden = false
        windows.append(window)
        let view = ChatWallpaperView(frame: window.bounds)
        view.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
        view.palette = palette
        view.tiles = tiles
        view.shown = background
        window.addSubview(view)
        view.layoutIfNeeded()
        return view
    }

    /// The view's layers as they are, at the screen's scale.
    private func render(_ view: UIView) -> Pixels? {
        let format = UIGraphicsImageRendererFormat()
        format.scale = UIScreen.main.scale
        format.preferredRange = .standard
        let image = UIGraphicsImageRenderer(bounds: view.bounds, format: format).image { context in
            view.layer.render(in: context.cgContext)
        }
        return Pixels(image)
    }

    // MARK: - The tile

    /// One bitmap per pattern, scale and screen scale: drawn once, found again, two kept at most.
    func testOneTilePerPatternScaleAndScreenScaleTwoKeptAtMost() throws {
        XCTAssertEqual(KQPatternTiles.shared.limit, 2, "a conversation keeps the current tile and the previous one")
        let tiles = KQPatternTiles(limit: 2)
        let ink: UInt32 = 0x5F6676FF
        let khatam = KQPatternTiles.Key(pattern: "khatam", scale: 1, screenScale: 2, ink: ink)
        let first = try XCTUnwrap(tiles.image(khatam))
        XCTAssertTrue(tiles.image(khatam) === first, "the same bitmap again")
        XCTAssertEqual(tiles.drawCount, 1)
        let larger = KQPatternTiles.Key(pattern: "khatam", scale: 1.5, screenScale: 2, ink: ink)
        let sharper = KQPatternTiles.Key(pattern: "khatam", scale: 1, screenScale: 3, ink: ink)
        XCTAssertNotNil(tiles.image(larger))
        XCTAssertNotNil(tiles.image(sharper))
        XCTAssertEqual(tiles.drawCount, 3, "another scale and another screen scale are bitmaps of their own")
        XCTAssertEqual(tiles.keys, [larger, sharper], "two kept, the oldest gone")
        XCTAssertNotNil(tiles.image(khatam))
        XCTAssertEqual(tiles.drawCount, 4, "a bitmap let go is drawn again")
        XCTAssertNil(tiles.image(KQPatternTiles.Key(pattern: "aurora", scale: 1, screenScale: 2, ink: ink)),
                     "aurora is no tile")
        XCTAssertEqual(tiles.drawCount, 4)

        // A tile is its unit times the scale, in whole pixels of the screen.
        XCTAssertEqual(first.size, CGSize(width: 48, height: 48))
        XCTAssertEqual(first.scale, 2)
        let honeycomb = try XCTUnwrap(tiles.image(KQPatternTiles.Key(pattern: "honeycomb", scale: 1, screenScale: 3,
                                                                     ink: ink)))
        XCTAssertEqual(honeycomb.size.width * 3, 216)
        XCTAssertEqual(honeycomb.size.height * 3, (0.866 * 48 * 3).rounded(), accuracy: 0.001)

        // Two conversations on the same wallpaper draw it once.
        let shared = KQPatternTiles(limit: 2)
        let one = wallpaper(.pattern("zellij"), tiles: shared)
        let two = wallpaper(.pattern("zellij"), tiles: shared)
        XCTAssertNotNil(one.patternImage)
        XCTAssertTrue(one.patternImage === two.patternImage)
        XCTAssertEqual(shared.drawCount, 1)
        // A new size draws no tile again.
        one.frame.size.height = 120
        one.layoutIfNeeded()
        XCTAssertEqual(shared.drawCount, 1)
    }

    /// Where two strokes cross (the honeycomb's cells share their edges) nothing is darker than one stroke: the
    /// darkest pixel is ink-3 at the ink's alpha over the ground, once.
    func testWhereStrokesCrossNothingGrowsDarker() throws {
        let palette = KQPalette(theme: "air", black: false)
        for pattern in ["honeycomb", "khatam", "lines"] {
            let view = wallpaper(.pattern(pattern, intensity: 1), palette: palette)
            let pixels = try XCTUnwrap(render(view))
            let ground = palette.value(.chatGround, dark: false)
            let once = KQDerive.composite(KQBackgrounds.withAlpha(palette.value(.ink3, dark: false),
                                                                  KQBackgrounds.patternAlpha(1)), ground)
            let darkest = pixels.darkest
            XCTAssertTrue(near(darkest, once, within: 2), "\(pattern): the darkest is \(hex(darkest)), one stroke \(hex(once))")
        }
    }

    // MARK: - The ground and the gradients

    /// None and both gradients on the black side: every pixel black.
    func testNoneAndAGradientOnTheBlackSideArePlainBlack() throws {
        let black = KQPalette(theme: "air", black: true)
        for background in [KQBackground.none, .gradient(radial: false), .gradient(radial: true)] {
            let view = wallpaper(background, palette: black, dark: true)
            let pixels = try XCTUnwrap(render(view))
            var others = 0
            for y in 0..<pixels.height {
                for x in 0..<pixels.width where pixels.at(x, y) != 0x000000FF {
                    others += 1
                }
            }
            XCTAssertEqual(others, 0, "\(background.fields): \(others) pixels not black")
        }
    }

    /// None draws chat-ground, as the log did before stage 3; a brightness moves the ground's OKLCH lightness.
    func testTheGroundIsChatGroundMovedByTheBrightness() throws {
        let palette = KQPalette(theme: "sand", black: false)
        for dark in [false, true] {
            let ground = palette.value(.chatGround, dark: dark)
            let none = try XCTUnwrap(render(wallpaper(.none, palette: palette, dark: dark)))
            XCTAssertEqual(hex(none.at(10, 10)), hex(ground))
            let moved = try XCTUnwrap(render(wallpaper(.pattern("dots", brightness: 0.1), palette: palette, dark: dark)))
            XCTAssertTrue(near(moved.at(1, 1), KQBackgrounds.ground(ground, brightness: 0.1), within: 1),
                          "\(hex(moved.at(1, 1)))")
        }
    }

    /// Linear: the ground at the top, the stop at the bottom. Radial: the ground at the top middle, the stop at 0.9 of
    /// the height straight under it and beyond, in the corners.
    func testTheGradientsRunFromTheGroundToTheirStop() throws {
        let palette = KQPalette(theme: "air", black: false)
        let stops = KQBackgrounds.gradientStops(palette.light)
        let size = CGSize(width: 160, height: 300)
        let scale = Int(UIScreen.main.scale)
        let width = Int(size.width) * scale, height = Int(size.height) * scale

        let linear = try XCTUnwrap(render(wallpaper(.gradient(radial: false), palette: palette, size: size)))
        XCTAssertTrue(near(linear.at(width / 2, 0), stops.top, within: 2), hex(linear.at(width / 2, 0)))
        XCTAssertTrue(near(linear.at(width / 2, height - 1), stops.bottom, within: 2), hex(linear.at(width / 2, height - 1)))
        XCTAssertTrue(near(linear.at(0, height / 2), linear.at(width - 1, height / 2), within: 1), "a row is one colour")

        let radial = try XCTUnwrap(render(wallpaper(.gradient(radial: true), palette: palette, size: size)))
        XCTAssertTrue(near(radial.at(width / 2, 0), stops.top, within: 2), hex(radial.at(width / 2, 0)))
        let reach = Int(0.9 * Double(height))
        XCTAssertTrue(near(radial.at(width / 2, reach + 2), stops.bottom, within: 2), hex(radial.at(width / 2, reach + 2)))
        XCTAssertTrue(near(radial.at(0, height - 1), stops.bottom, within: 2), "a corner beyond the radius")
        XCTAssertTrue(near(radial.at(0, 0), radial.at(width - 1, 0), within: 1), "the circle stands in the middle")
        XCTAssertFalse(near(radial.at(0, 0), stops.top, within: 2), "the top corners are on the way to the stop")
    }

    /// KHANDAQ (task 16, stage 3, part 2): aurora's shapes take the soft share of the ink's alpha, as the waves do: at
    /// the middle of its first shape, which no other shape reaches, our bubble's colour at half the alpha over the
    /// ground (High contrast's dark side, where a bubble of colour on black tells the two apart).
    func testAurorasShapesTakeTheSoftShareOfTheAlpha() throws {
        let palette = KQPalette(theme: "contrast", black: false)
        let size = CGSize(width: 160, height: 240)
        guard case .some(.blobs(let blobs)) = KQBackgroundTokens.geometry["aurora"], let first = blobs.first else {
            XCTFail("aurora is no set of shapes")
            return
        }
        for other in blobs.dropFirst() {
            let dx = (first.x - other.x) / other.rx, dy = (first.y - other.y) / other.ry
            XCTAssertGreaterThan(dx * dx + dy * dy, 1, "another shape reaches the middle of the first")
        }
        let view = wallpaper(.pattern("aurora", intensity: 1), palette: palette, dark: true, size: size)
        let pixels = try XCTUnwrap(render(view))
        let scale = Double(UIScreen.main.scale)
        let x = Int(first.x * Double(size.width) * scale), y = Int(first.y * Double(size.height) * scale)
        let ground = palette.value(.chatGround, dark: true)
        let colour = palette.value(first.role, dark: true)
        let alpha = KQBackgrounds.patternAlpha(1)
        let soft = KQDerive.composite(KQBackgrounds.withAlpha(colour, alpha * KQBackgroundTokens.inkAlpha.soft), ground)
        let whole = KQDerive.composite(KQBackgrounds.withAlpha(colour, alpha), ground)
        XCTAssertFalse(near(soft, whole, within: 3), "the palette tells the soft share from the whole alpha")
        XCTAssertTrue(near(pixels.at(x, y), soft, within: 2),
                      "\(hex(pixels.at(x, y))) for \(hex(soft)) (the whole alpha: \(hex(whole)))")
    }

    // MARK: - Right to left

    /// The wallpaper never mirrors: the same pixels left to right and right to left.
    func testTheWallpaperIsTheSameRightToLeft() throws {
        let palette = KQPalette(theme: "emerald", black: false)
        let walls: [KQBackground] = [.pattern("brand"), .pattern("arcs", scale: 1.25), .pattern("aurora", intensity: 1),
                                     .pattern("dunes", intensity: 1), .gradient(radial: true)]
        for background in walls {
            let left = wallpaper(background, palette: palette)
            let right = wallpaper(background, palette: palette, rightToLeft: true)
            XCTAssertEqual(right.effectiveUserInterfaceLayoutDirection, .rightToLeft)
            let a = try XCTUnwrap(render(left)), b = try XCTUnwrap(render(right))
            XCTAssertEqual(a.width, b.width)
            XCTAssertEqual(a.height, b.height)
            let differing = a.differences(b)
            XCTAssertEqual(differing.count, 0, "\(background.fields) mirrors: \(differing.first)")
            // And it is drawn at all: the pattern shows over the ground.
            var colours = Set<UInt32>()
            for y in stride(from: 0, to: a.height, by: 3) {
                for x in stride(from: 0, to: a.width, by: 3) {
                    colours.insert(a.at(x, y))
                }
            }
            XCTAssertGreaterThan(colours.count, 1, "\(background.fields) drew nothing over the ground")
        }
    }

    // MARK: - The conversations

    /// A conversation with one person stands on the wallpaper of every chat: under its log, over the log's frame, the
    /// log clear; with none written, the wallpaper is chat-ground, as before. Written as pictures for the eyes when
    /// TEST_RUNNER_WALLPAPER_SHOTS names a folder, and in any case the wallpaper of the Arabic conversation is that of
    /// the English one.
    func testAConversationStandsOnTheWallpaper() throws {
        let shots = ProcessInfo.processInfo.environment["WALLPAPER_SHOTS"].map { URL(fileURLWithPath: $0) }
        let walls: [(name: String, entry: [String: Any]?)] = shots == nil
            ? [("none", nil), ("radial", ["kind": "gradient", "gradient": "radial"]),
               ("honeycomb", ["kind": "pattern", "pattern": "honeycomb"])]
            : [("none", nil), ("gradient", ["kind": "gradient", "gradient": "linear"]),
               ("radial", ["kind": "gradient", "gradient": "radial"])]
                + KQBackgroundTokens.order.map { ($0, ["kind": "pattern", "pattern": $0]) }
        let sides = shots == nil ? ["light", "black"] : ["light", "dark", "black"]
        for wall in walls {
            for side in sides {
                var layers: [String: Pixels] = [:]
                for language in ["en", "ar"] {
                    layers[language] = try drawConversation(wall: wall, side: side, language: language, shots: shots)
                }
                let english = try XCTUnwrap(layers["en"]), arabic = try XCTUnwrap(layers["ar"])
                XCTAssertEqual(english.width, arabic.width, "\(wall.name) \(side)")
                // The log may be of another height in Arabic (the field, the header): the part both show is the same.
                let differing = english.differences(arabic)
                XCTAssertEqual(differing.count, 0,
                               "\(wall.name) \(side): the wallpaper is not that of English: \(differing.first)")
            }
        }
    }

    /// One conversation on a wallpaper, checked, its wallpaper drawn and, with a folder, written; then taken apart: out
    /// of its window, the window hidden, the screen let go and checked gone before its managers go, so nothing of it
    /// hears what a later test does (iOS batch 20: a screen left alive heard the app become active after its managers
    /// had gone).
    private func drawConversation(wall: (name: String, entry: [String: Any]?), side: String, language: String,
                                  shots: URL?) throws -> Pixels {
        var document: [String: Any] = ["format": AppearanceDocument.format, "version": 1,
                                       "mode": side == "light" ? "light" : "dark", "black": side == "black"]
        document["background"] = wall.entry
        let data = try JSONSerialization.data(withJSONObject: document, options: [.sortedKeys])
        ThemeAppearance.openProfile(stored: String(decoding: data, as: UTF8.self), before: .system) { _ in }
        defer {
            ThemeAppearance.closeProfile()
        }
        Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
        UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
        UIView.appearance().semanticContentAttribute = language == "ar" ? .forceRightToLeft : .forceLeftToRight
        weak var gone: ChatPrivateController?
        var held: [AnyObject] = []
        let pixels: Pixels = try autoreleasepool {
            let opened = try conversation(dark: side != "light")
            held = opened.held
            let screen = opened.screen, window = opened.window
            gone = screen
            defer {
                // Out of the window first, then the window hidden: the screen leaves the screen as in the app.
                window.rootViewController = nil
                window.isHidden = true
            }
            let table = try XCTUnwrap(firstView(UITableView.self, in: screen.view), "no log")
            let wallpaper = try XCTUnwrap(firstView(ChatWallpaperView.self, in: screen.view), "no wallpaper")
            let message = "\(wall.name) \(side) \(language)"
            XCTAssertTrue(wallpaper.superview === table.superview, message)
            let order = screen.view.subviews
            XCTAssertLessThan(order.firstIndex(of: wallpaper) ?? .max, order.firstIndex(of: table) ?? .min,
                              "\(message): the wallpaper stands under the log")
            XCTAssertEqual(wallpaper.frame, table.frame, message)
            XCTAssertEqual(table.backgroundColor?.cgColor.alpha ?? 0, 0, "\(message): the log is clear")
            XCTAssertNil(wallpaper.shown, "\(message): the wallpaper of every chat in force")
            XCTAssertEqual(wallpaper.background, KQBackgrounds.read(wall.entry), message)
            if wall.entry == nil {
                XCTAssertEqual(hex(wallpaper.groundValue),
                               hex(KQPalette.current.value(.chatGround, dark: side != "light")),
                               "\(message): none is the ground the log stood on before")
            }
            let drawn = try XCTUnwrap(render(wallpaper))
            if let folder = shots {
                try write(window, to: folder.appendingPathComponent("conversation-\(wall.name)-\(side)-\(language).png"))
            }
            return drawn
        }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        XCTAssertNil(gone, "\(wall.name) \(side) \(language): the conversation outlived its test")
        held.removeAll()
        return pixels
    }

    private func write(_ window: UIWindow, to url: URL) throws {
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        format.preferredRange = .standard
        let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { context in
            window.layer.render(in: context.cgContext)
        }
        try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: url)
    }

    /// A conversation with Amina in a profile of the test's own, a few messages a minute apart, in a window of a
    /// phone's size on a side, laid out; with what it stands on (the profile's database, the managers, the delegate),
    /// which the caller holds and lets go only after the screen.
    private func conversation(dark: Bool) throws -> (screen: ChatPrivateController, window: UIWindow, held: [AnyObject]) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("wallpaper-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "2B6B", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        let start: TimeInterval = 1_800_000_000
        let texts: [(words: String, ours: Bool)] = [
            ("As-salamu alaykum! Are you coming on Friday?", false), ("Wa alaykum as-salam, yes, after Jumu'ah", true),
            ("السلام عليكم، نلتقي بعد الصلاة", false), ("Отлично, до встречи", true), ("See you there", false),
        ]
        realm.beginWriteTransaction()
        for (index, text) in texts.enumerated() {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.senderUniqueIdentifier = text.ours ? nil : friend.uniqueIdentifier
            message.dateInterval = start + 60 * TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            messageText.text = text.words
            messageText.isDelivered = text.ours
            message.messageText = messageText
            realm.add(message)
        }
        chat.lastReadDateInterval = start + 60 * TimeInterval(texts.count)
        try realm.commitWriteTransaction()

        let user = OCTSubmanagerUserMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let delegate = QuietWallpaperConversation()
        let held: [AnyObject] = [realmManager, chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerChats: chats,
                                           submanagerObjects: objects, submanagerFiles: files, submanagerUser: user,
                                           delegate: delegate)
        // The bars in the profile's theme, as the app sets them when a profile opens (AppCoordinator).
        ThemeChrome.applyGlobalAppearance(ThemeAppearance.resolvedTheme())
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.overrideUserInterfaceStyle = dark ? .dark : .light
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        // The navigation puts the conversation in the window as it lays itself out.
        window.layoutIfNeeded()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
        window.layoutIfNeeded()
        XCTAssertTrue(screen.view.window === window, "the conversation is not in its window")
        XCTAssertEqual(screen.view.traitCollection.userInterfaceStyle, dark ? .dark : .light)
        return (screen, window, held)
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        for subview in view.subviews {
            if let match = subview as? T ?? firstView(type, in: subview) {
                return match
            }
        }
        return nil
    }
}

private final class QuietWallpaperConversation: ChatPrivateControllerDelegate {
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
