// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 3, part 1, design/DESIGN.md "Chat backgrounds"): Settings > Appearance > Chat wallpaper. The
/// row under Your colours names the wallpaper of every chat; a tile previews and nothing is written before Apply; Apply
/// writes `background` with only the fields of its kind and keeps the keys a newer version wrote; Cancel, Back and the
/// app going to the background write nothing and put back what the screen opened with; a choice is fitted on both
/// sides at once, its lines say what moved and Set back puts the person's values back with the warning; opening fits
/// nothing; the settings carry between the tiles; the sliders move by their steps and say whole percents; Restore
/// takes the wallpaper away; and the rows of two actions read in the screen's direction.
final class AppearanceWallpaperTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        ThemeAppearance.closeProfile()
        KQPalette.current = KQPalette(theme: "air", black: false)
        Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
        UserDefaults.standard.set("en", forKey: AppLanguage.storageKey)
        UIView.appearance().semanticContentAttribute = .forceLeftToRight
        super.tearDown()
    }

    private func stored(_ object: [String: Any]) throws -> String {
        var object = object
        object["format"] = AppearanceDocument.format
        let data = try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys])
        return String(decoding: data, as: UTF8.self)
    }

    private func object(_ json: String?) throws -> [String: Any] {
        let data = try XCTUnwrap(json?.data(using: .utf8), "nothing stored")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    /// A profile opened with `document`; what it saves goes into `kept`, counted.
    private final class Store {
        var kept: String?
        var saves = 0
    }

    private func open(_ document: [String: Any]) throws -> Store {
        let store = Store()
        store.kept = try stored(document)
        ThemeAppearance.openProfile(stored: store.kept, before: .system) { json in
            store.kept = json
            store.saves += 1
        }
        return store
    }

    /// The screen of Chat wallpaper in a window of its own, in a navigation stack over Appearance.
    private func screen(style: UIUserInterfaceStyle = .light, rightToLeft: Bool = false) -> AirChatWallpaperController {
        let controller = AirChatWallpaperController()
        controller.announcesChanges = false
        let shown = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 1600))
        shown.overrideUserInterfaceStyle = style
        let navigation = UINavigationController(rootViewController: AirAppearanceController())
        shown.rootViewController = navigation
        shown.isHidden = false
        navigation.pushViewController(controller, animated: false)
        if rightToLeft {
            controller.view.forceRightToLeft()
        }
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        controller.view.layoutIfNeeded()
        window = shown
        return controller
    }

    // MARK: - The names of the tiles

    /// KHANDAQ (follow-ups 09.12; design/DESIGN.md "Chat backgrounds"): the name of every tile, in every language
    /// offered, stands whole under it: in two lines at most, broken between words, no word wider than the tile.
    /// Somali's "Godadka shinnida" and Albanian's "Ngjyrë e njëtrajtshme" were cut at one line.
    func testEveryNameOfATileStandsWholeInEveryLanguage() throws {
        let controller = screen()
        let tile = try XCTUnwrap(controller.tiles.first { $0.kind == .pattern("honeycomb") })
        let label = tile.nameLabel
        XCTAssertEqual(label.numberOfLines, AirWallpaperTile.nameLines)
        let width = KQSize.themeCard
        let font = try XCTUnwrap(label.font)
        let kinds = ["settings_wallpaper_none", "settings_wallpaper_gradient", "settings_wallpaper_radial",
                     "settings_wallpaper_solid", "settings_wallpaper_photo"]
        var cut: [String] = []
        var twoLines = 0
        for language in AppLanguage.supportedCodes {
            let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                                      forLocalization: language), language)
            let table = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String], language)
            let names = KQBackgroundTokens.order.map { KQBackgrounds.name($0, language: language) }
                + kinds.map { table[$0] ?? $0 }
            for name in names {
                let attributes: [NSAttributedString.Key: Any] = [.font: font]
                let needed = (name as NSString).boundingRect(with: CGSize(width: width, height: 10_000),
                                                             options: [.usesLineFragmentOrigin], attributes: attributes,
                                                             context: nil)
                let lines = Int((needed.height / font.lineHeight).rounded())
                let widest = name.split(separator: " ").map {
                    (String($0) as NSString).size(withAttributes: attributes).width
                }.max() ?? 0
                if lines > 1 {
                    twoLines += 1
                }
                if lines > label.numberOfLines || widest > width {
                    cut.append("\(language) \(name): \(lines) lines, widest word \(Int(widest)) of \(Int(width))")
                }
            }
        }
        XCTAssertEqual(cut, [])
        XCTAssertGreaterThan(twoLines, 0, "no name takes two lines: the case is not measured")
        // A name of two lines makes its tile taller by a line, and the grid gives its row that height.
        label.text = "Godadka shinnida"
        let tall = tile.systemLayoutSizeFitting(UILayoutFittingCompressedSize).height
        label.text = "Dots"
        let short = tile.systemLayoutSizeFitting(UILayoutFittingCompressedSize).height
        XCTAssertGreaterThan(tall, short + font.lineHeight / 2)
    }

    /// Pictures for the eyes, only with TEST_RUNNER_WALLPAPER_SHOTS: the tiles of the screen of every chat with the
    /// names of a few languages whose names are long, each written as tiles-<language>.png.
    func testTileNameShots() throws {
        guard let folder = ProcessInfo.processInfo.environment["WALLPAPER_SHOTS"].map({ URL(fileURLWithPath: $0) }) else {
            throw XCTSkip("a picture for the eyes, only with TEST_RUNNER_WALLPAPER_SHOTS")
        }
        let controller = screen()
        let grid = try XCTUnwrap(controller.view.wallpaperGrid)
        let kinds = ["settings_wallpaper_none", "settings_wallpaper_gradient", "settings_wallpaper_radial",
                     "settings_wallpaper_solid", "settings_wallpaper_photo"]
        for language in ["so", "sq", "ky", "uz", "en"] {
            let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                                      forLocalization: language), language)
            let table = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String], language)
            for tile in controller.tiles {
                switch tile.kind {
                    case .pattern(let id):
                        tile.nameLabel.text = KQBackgrounds.name(id, language: language)
                    case .none:
                        tile.nameLabel.text = table[kinds[0]]
                    case .gradient(let radial):
                        tile.nameLabel.text = table[radial ? kinds[2] : kinds[1]]
                    case .solid:
                        tile.nameLabel.text = table[kinds[3]]
                    case .photo:
                        tile.nameLabel.text = table[kinds[4]]
                }
                tile.invalidateIntrinsicContentSize()
            }
            grid.invalidateIntrinsicContentSize()
            grid.setNeedsLayout()
            controller.view.setNeedsLayout()
            controller.view.layoutIfNeeded()
            controller.view.layoutIfNeeded()
            let format = UIGraphicsImageRendererFormat()
            format.scale = 2
            let image = UIGraphicsImageRenderer(bounds: grid.bounds, format: format).image { context in
                grid.layer.render(in: context.cgContext)
            }
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: folder.appendingPathComponent("tiles-\(language).png"))
        }
    }

    // MARK: - The row

    /// Chat wallpaper stands under Your colours, its value the wallpaper of every chat as this version draws it.
    func testTheRowSaysTheWallpaperOfEveryChat() throws {
        let cases: [([String: Any]?, String)] = [
            (nil, "None"), (["kind": "pattern", "pattern": "khatam"], "Khatam"),
            (["kind": "pattern", "pattern": "brand", "intensity": 0.2], "Khandaq"),
            (["kind": "gradient"], "Gradient"), (["kind": "gradient", "gradient": "radial"], "Radial"),
            (["kind": "solid", "colour": "#2a6fdb"], "Solid colour"),
            (["kind": "photo", "photo": "0123456789abcdef"], "None"), (["kind": "pattern", "pattern": "hexagram"], "None"),
        ]
        for (entry, value) in cases {
            var document: [String: Any] = ["mode": "light"]
            document["background"] = entry
            _ = try open(document)
            let controller = AirAppearanceController()
            controller.loadViewIfNeeded()
            controller.showThemes()
            XCTAssertEqual(controller.wallpaperRow.accessibilityValue, value, "\(String(describing: entry))")
            let rows = try XCTUnwrap(controller.yourColoursRow.superview as? UIStackView, "the rows of Theme")
            let order = rows.arrangedSubviews
            XCTAssertEqual(order.firstIndex(of: controller.wallpaperRow), order.firstIndex(of: controller.yourColoursRow).map { $0 + 1 },
                           "Chat wallpaper stands under Your colours")
        }
    }

    // MARK: - Choosing and writing

    /// A tile previews its wallpaper and brings the bar; nothing is written until Apply; Cancel puts back what the
    /// screen opened with.
    func testATilePreviewsAndNothingIsWrittenBeforeApply() throws {
        let store = try open(["mode": "light", "background": ["kind": "pattern", "pattern": "khatam"]])
        let controller = screen()
        XCTAssertEqual(controller.preview.wallpaper.shown, .pattern("khatam"))
        XCTAssertTrue(controller.bar.isHidden, "no bar before a change")
        XCTAssertTrue(try XCTUnwrap(controller.tiles.first { $0.kind == .pattern("khatam") }).isMarked)

        try XCTUnwrap(controller.tiles.first { $0.kind == .pattern("dots") }).sendActions(for: .touchUpInside)
        XCTAssertEqual(controller.preview.wallpaper.shown, .pattern("dots"))
        XCTAssertFalse(controller.bar.isHidden, "the bar from the first change on")
        XCTAssertTrue(try XCTUnwrap(controller.tiles.first { $0.kind == .pattern("dots") }).isMarked)
        XCTAssertFalse(try XCTUnwrap(controller.tiles.first { $0.kind == .pattern("khatam") }).isMarked)
        XCTAssertEqual(store.saves, 0, "a tile writes nothing")
        XCTAssertEqual(ThemeAppearance.background, .pattern("khatam"), "the wallpaper in force stays")

        controller.bar.cancelButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(controller.preview.wallpaper.shown, .pattern("khatam"))
        XCTAssertTrue(controller.bar.isHidden)
        XCTAssertEqual(store.saves, 0, "Cancel writes nothing")
    }

    /// Apply writes `background` with the fields of its kind only: the known fields of another kind go, the keys this
    /// version does not know stay, in the entry and around it.
    func testApplyWritesOnlyTheFieldsOfItsKindAndKeepsUnknownKeys() throws {
        let store = try open(["mode": "light", "x-top": ["kept": true],
                              "background": ["kind": "pattern", "pattern": "khatam", "intensity": 0.3, "scale": 1.25,
                                             "x-entry": "kept", "colour": "#123456"]])
        let controller = screen()
        controller.choose(.gradient(radial: true))
        XCTAssertTrue(controller.apply())
        XCTAssertEqual(store.saves, 1)
        let written = try object(store.kept)
        XCTAssertEqual(written["x-top"] as? [String: Bool], ["kept": true])
        let entry = try XCTUnwrap(written["background"] as? [String: Any])
        XCTAssertEqual(Set(entry.keys), ["kind", "gradient", "brightness", "x-entry"])
        XCTAssertEqual(entry["kind"] as? String, "gradient")
        XCTAssertEqual(entry["gradient"] as? String, "radial")
        XCTAssertEqual(entry["brightness"] as? Double, 0)
        XCTAssertEqual(entry["x-entry"] as? String, "kept")
        XCTAssertEqual(ThemeAppearance.background, .gradient(radial: true))
        XCTAssertTrue(controller.bar.isHidden, "the bar goes with Apply")

        // A pattern again: its own fields, the gradient's gone.
        controller.choose(.pattern("zellij"))
        XCTAssertTrue(controller.apply())
        let pattern = try XCTUnwrap(try object(store.kept)["background"] as? [String: Any])
        XCTAssertEqual(Set(pattern.keys), ["kind", "pattern", "intensity", "scale", "brightness", "x-entry"])
        XCTAssertEqual(pattern["intensity"] as? Double, 0.3, "the intensity carried from the khatam opened")
        XCTAssertEqual(pattern["scale"] as? Double, 1.25)

        // None: the kind alone.
        controller.choose(AirWallpaperTileKind.none)
        XCTAssertTrue(controller.apply())
        let none = try XCTUnwrap(try object(store.kept)["background"] as? [String: Any])
        XCTAssertEqual(Set(none.keys), ["kind", "x-entry"])
        XCTAssertEqual(store.saves, 3)
    }

    /// Back and the app going to the background write nothing and put back what the screen opened with.
    func testBackAndTheBackgroundWriteNothing() throws {
        let store = try open(["mode": "light"])
        let controller = screen()
        controller.choose(.pattern("arcs"))
        NotificationCenter.default.post(name: .UIApplicationDidEnterBackground, object: nil)
        XCTAssertEqual(controller.preview.wallpaper.shown, KQBackground.none, "the background is Cancel")
        XCTAssertTrue(controller.bar.isHidden)
        controller.choose(.gradient(radial: false))
        let navigation = try XCTUnwrap(controller.navigationController)
        navigation.popViewController(animated: false)
        controller.view.layoutIfNeeded()
        XCTAssertFalse(navigation.viewControllers.contains(controller))
        XCTAssertEqual(store.saves, 0, "Back writes nothing")
        XCTAssertEqual(ThemeAppearance.background, KQBackground.none)
        XCTAssertNil(try object(store.kept)["background"])
    }

    // MARK: - The fit

    /// High contrast, honeycomb at full intensity and +20 % brightness: the fit of both sides moves the brightness to
    /// +4 % for the light theme; Set back puts +20 % back with the warning of that side, and Apply writes what the
    /// preview shows.
    func testTheFitLineSetBackAndWhatApplyWrites() throws {
        let store = try open(["mode": "light", "theme": "contrast"])
        let controller = screen()
        controller.choose(.pattern("honeycomb"))
        controller.choose(.intensity, 1)
        controller.choose(.brightness, 0.2)
        XCTAssertEqual(controller.moves, [KQBackgroundMove(setting: "brightness", from: 0.2, to: 0.04, sides: [.light])])
        XCTAssertEqual(controller.shown.brightness, 0.04)
        XCTAssertEqual(controller.preview.wallpaper.shown, controller.shown, "the preview shows what Apply writes")
        let line = try XCTUnwrap(controller.fitList.arrangedSubviews.first as? AirWallpaperFitLine)
        XCTAssertEqual(line.words.text, "Brightness moved to +4% so messages stand out in the light theme")
        XCTAssertNotNil(line.setBackButton)
        XCTAssertTrue(controller.warningLabel.isHidden, "nothing blends once moved")
        let brightness = try XCTUnwrap(controller.sliders.first { $0.setting == .brightness })
        XCTAssertEqual(brightness.valueLabel.text, "+4%", "the slider shows the moved value")

        line.setBackButton?.sendActions(for: .touchUpInside)
        XCTAssertTrue(controller.heldBack)
        XCTAssertEqual(controller.shown.brightness, 0.2, "Set back keeps the person's value")
        XCTAssertTrue(controller.fitList.isHidden)
        XCTAssertFalse(controller.warningLabel.isHidden)
        XCTAssertEqual(controller.warningLabel.text, "Messages blend into the background in the light theme")
        XCTAssertEqual(brightness.valueLabel.text, "+20%")
        XCTAssertEqual(store.saves, 0)

        XCTAssertTrue(controller.apply())
        let entry = try XCTUnwrap(try object(store.kept)["background"] as? [String: Any])
        XCTAssertEqual(entry["brightness"] as? Double, 0.2, "after Set back Apply writes the person's value")

        // Without Set back, Apply writes the moved value.
        controller.choose(.brightness, 0.18)
        XCTAssertEqual(controller.shown.brightness, 0.04)
        XCTAssertTrue(controller.apply())
        XCTAssertEqual((try object(store.kept)["background"] as? [String: Any])?["brightness"] as? Double, 0.04)
    }

    /// Two settings moved: a line each in the order they moved, Set back on the first only, putting both back. Sand,
    /// honeycomb at full intensity and +20 % written (by another device), its tile tapped: both move at once.
    func testTwoMovesTwoLinesOneSetBack() throws {
        _ = try open(["mode": "light", "theme": "sand",
                      "background": ["kind": "pattern", "pattern": "honeycomb", "intensity": 1, "brightness": 0.2]])
        let controller = screen()
        XCTAssertTrue(controller.moves.isEmpty, "opening fits nothing")
        controller.choose(.pattern("honeycomb"))
        XCTAssertEqual(controller.moves.map { $0.setting }, ["brightness", "intensity"])
        let lines = controller.fitList.arrangedSubviews.compactMap { $0 as? AirWallpaperFitLine }
        XCTAssertEqual(lines.count, 2)
        XCTAssertEqual(lines.first?.words.text, "Brightness moved to 0% so messages stand out in the light theme")
        // derive.fit_both on the kit v2 palette of Sand: the intensity stops at 0.8 (it stopped at 0.6 before).
        XCTAssertEqual(lines.last?.words.text, "Intensity moved to 80% so messages stand out in the light theme")
        XCTAssertNotNil(lines.first?.setBackButton)
        XCTAssertNil(lines.last?.setBackButton)
        lines.first?.setBackButton?.sendActions(for: .touchUpInside)
        XCTAssertEqual(controller.shown, .pattern("honeycomb", intensity: 1, scale: 1, brightness: 0.2))
    }

    /// Opening the screen fits nothing: the wallpaper as written, the warning of the side it blends on, no bar.
    func testOpeningFitsNothing() throws {
        let store = try open(["mode": "dark", "theme": "contrast",
                              "background": ["kind": "pattern", "pattern": "honeycomb", "intensity": 1, "brightness": 0.2]])
        let controller = screen(style: .dark)
        XCTAssertEqual(controller.shown, .pattern("honeycomb", intensity: 1, scale: 1, brightness: 0.2))
        XCTAssertTrue(controller.moves.isEmpty)
        XCTAssertTrue(controller.fitList.isHidden)
        XCTAssertEqual(controller.warningLabel.text, "Messages blend into the background in the light theme")
        XCTAssertTrue(controller.bar.isHidden)
        XCTAssertEqual(store.saves, 0)
    }

    /// The settings carry between the tiles: the brightness across the gradients and the patterns, the intensity and the
    /// scale across the patterns; every tile shows them. (-6 %: on Air a brightness of -4 % to +6 % blends on a side, and
    /// the fit takes it back to 0, which then carries.)
    func testTheSettingsCarryBetweenTheTiles() throws {
        _ = try open(["mode": "light"])
        let controller = screen()
        controller.choose(.pattern("khatam"))
        controller.choose(.intensity, 0.3)
        controller.choose(.scale, 1.25)
        controller.choose(.brightness, -0.06)
        controller.choose(.pattern("dots"))
        XCTAssertEqual(controller.chosen, .pattern("dots", intensity: 0.3, scale: 1.25, brightness: -0.06))
        controller.choose(.gradient(radial: false))
        XCTAssertEqual(controller.chosen, .gradient(radial: false, brightness: -0.06))
        controller.choose(.pattern("lines"))
        XCTAssertEqual(controller.chosen, .pattern("lines", intensity: 0.3, scale: 1.25, brightness: -0.06))
        let arcs = try XCTUnwrap(controller.tiles.first { $0.kind == .pattern("arcs") })
        XCTAssertEqual(arcs.wallpaper.shown, .pattern("arcs", intensity: 0.3, scale: 1.25, brightness: -0.06))
        // The sliders of the kind chosen.
        XCTAssertEqual(controller.sliders.filter { !$0.isHidden }.map { $0.setting }, [.intensity, .scale, .brightness])
        controller.choose(.gradient(radial: true))
        XCTAssertEqual(controller.sliders.filter { !$0.isHidden }.map { $0.setting }, [.brightness])
        controller.choose(AirWallpaperTileKind.none)
        XCTAssertTrue(controller.sliders.allSatisfy { $0.isHidden })
    }

    /// The tiles show the settings as the sliders show them: once the fit moved the brightness to +4 %, a tile stands on
    /// High contrast's ground moved by +4 %, as the preview does, not by the +20 % it moved away from; and the next tile
    /// starts from what was shown.
    func testTheTilesShowTheSettingsAsShown() throws {
        _ = try open(["mode": "light", "theme": "contrast"])
        let controller = screen()
        controller.choose(.pattern("honeycomb"))
        controller.choose(.intensity, 1)
        controller.choose(.brightness, 0.2)
        XCTAssertEqual(controller.shown.brightness, 0.04)
        let moved = KQBackgrounds.ground(KQPalette.current.value(.chatGround, dark: false), brightness: 0.04)
        XCTAssertEqual(String(format: "#%08x", controller.preview.wallpaper.groundValue), String(format: "#%08x", moved))
        let kinds: [AirWallpaperTileKind] = [.gradient(radial: false), .gradient(radial: true), .pattern("khatam"),
                                             .pattern("honeycomb")]
        for kind in kinds {
            let tile = try XCTUnwrap(controller.tiles.first { $0.kind == kind })
            XCTAssertEqual(tile.wallpaper.shown?.brightness, 0.04, kind.identifier)
            XCTAssertEqual(String(format: "#%08x", tile.wallpaper.groundValue), String(format: "#%08x", moved),
                           "\(kind.identifier) stands on another ground than the preview")
        }
        controller.choose(.gradient(radial: false))
        XCTAssertEqual(controller.chosen.brightness, 0.04, "the next tile starts from what was shown")
    }

    /// What carries between the tiles and what each tile then shows are those of the reference (derive.carry_settings
    /// and derive.tile_entry, the vectors "backgrounds.carry": seven starts, seven tiles each, exactly): the brightness
    /// carries across a solid colour too (part 2), a setting not carried yet is not set and a tile takes its default
    /// (aurora its own 0.4), Solid colour shows the sand of solid-hue or the colour given.
    func testTheCarryIsThatOfTheVectors() throws {
        let vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
        let carry = try XCTUnwrap((vectors["backgrounds"] as? [String: Any])?["carry"] as? [[String: Any]],
                                  "no backgrounds.carry")
        XCTAssertEqual(carry.count, 7)
        let given = try XCTUnwrap(AirSolidColour.of(KQBackgrounds.read(["kind": "solid",
                                                                         "colour": ["light": "#f4e9dc", "dark": "#1e2622"]])))
        let kinds: [(AirWallpaperTileKind, AirSolidColour?)] = [
            (.none, nil), (.gradient(radial: false), nil), (.gradient(radial: true), nil), (.pattern("khatam"), nil),
            (.pattern("aurora"), nil), (.solid, nil), (.solid, given),
        ]
        func canonical(_ value: Any) throws -> String {
            return String(decoding: try JSONSerialization.data(withJSONObject: value, options: [.sortedKeys]), as: UTF8.self)
        }
        for vector in carry {
            let name = vector["case"] as? String ?? "?"
            let before = try XCTUnwrap(vector["carried_before"] as? [String: Double], name)
            let settings = AirWallpaperSettings(intensity: before["intensity"], scale: before["scale"],
                                                brightness: before["brightness"])
            let carried = settings.taking(KQBackgrounds.read(vector["shown"]))
            XCTAssertEqual(carried.carried, try XCTUnwrap(vector["carried"] as? [String: Double], name), name)
            let tiles = try XCTUnwrap(vector["tiles"] as? [[String: Any]], name)
            XCTAssertEqual(tiles.count, kinds.count, name)
            for ((kind, solid), tile) in zip(kinds, tiles) {
                XCTAssertEqual(try canonical(kind.background(carried, solid: solid).fields), try canonical(tile),
                               "\(name): the tile \(kind.identifier)")
            }
        }
    }

    /// Aurora starts at its own intensity, 0.4, when nothing carried one: its tile, and chosen on the screen.
    func testAuroraStartsAtItsOwnDefault() throws {
        _ = try open(["mode": "light"])
        let controller = screen()
        let aurora = try XCTUnwrap(controller.tiles.first { $0.kind == .pattern("aurora") })
        XCTAssertEqual(aurora.wallpaper.shown?.intensity, 0.4)
        XCTAssertEqual(try XCTUnwrap(controller.tiles.first { $0.kind == .pattern("khatam") }).wallpaper.shown?.intensity, 0.5)
        controller.choose(.pattern("aurora"))
        XCTAssertEqual(controller.chosen, .pattern("aurora", intensity: 0.4, scale: 1, brightness: 0))
        let intensity = try XCTUnwrap(controller.sliders.first { $0.setting == .intensity })
        XCTAssertEqual(intensity.valueLabel.text, "40%")
        // A pattern's intensity once set carries to aurora as to any pattern.
        controller.choose(.pattern("khatam"))
        controller.choose(.intensity, 0.7)
        controller.choose(.pattern("aurora"))
        XCTAssertEqual(controller.chosen.intensity, 0.7)
    }

    /// The screen of every chat writes `background` and never touches `chats`; it has no Solid colour.
    func testTheScreenOfEveryChatNeverTouchesTheChats() throws {
        let chats: [String: Any] = [String(repeating: "A1", count: 32): ["kind": "solid", "colour": "#2a6fdb", "x": 1],
                                    "a1b2": ["kind": "none"]]
        let store = try open(["mode": "light", "chats": chats])
        let controller = screen()
        XCTAssertFalse(controller.tiles.contains { $0.kind == .solid }, "Solid colour is a chat's only")
        controller.choose(.solid)
        XCTAssertNotEqual(controller.tile, .solid)
        controller.choose(.pattern("arcs"))
        XCTAssertTrue(controller.apply())
        let written = try object(store.kept)
        let sorted = { (value: Any) in
            String(decoding: try JSONSerialization.data(withJSONObject: value, options: [.sortedKeys]), as: UTF8.self)
        }
        XCTAssertEqual(try sorted(try XCTUnwrap(written["chats"])), try sorted(chats))
        XCTAssertEqual((written["background"] as? [String: Any])?["pattern"] as? String, "arcs")
    }

    /// A slider moves by the step of its setting and says a whole percent in the app's digits, the brightness signed.
    func testTheSlidersMoveByTheirStepsAndSayPercents() {
        XCTAssertEqual(AirWallpaperSetting.intensity.snapped(0.337), 0.35)
        XCTAssertEqual(AirWallpaperSetting.scale.snapped(1.12), 1.1)
        XCTAssertEqual(AirWallpaperSetting.scale.snapped(2), 1.5)
        XCTAssertEqual(AirWallpaperSetting.brightness.snapped(0.031), 0.04)
        XCTAssertEqual(AirWallpaperSetting.brightness.snapped(-0.5), -0.2)
        XCTAssertEqual(AirWallpaperSetting.intensity.words(0.35, language: "en"), "35%")
        XCTAssertEqual(AirWallpaperSetting.scale.words(1, language: "en"), "100%")
        XCTAssertEqual(AirWallpaperSetting.brightness.words(0.04, language: "en"), "+4%")
        XCTAssertEqual(AirWallpaperSetting.brightness.words(0, language: "en"), "0%")
        XCTAssertEqual(AirWallpaperSetting.brightness.words(-0.2, language: "en"), "-20%")
        XCTAssertTrue(AirWallpaperSetting.intensity.words(0.35, language: "ru").hasPrefix("35"), "Russian writes its own percent")
        XCTAssertTrue(AirWallpaperSetting.intensity.words(0.35, language: "ar").contains("٣٥"), "Arabic-Indic digits")
        let arabic = AirWallpaperSetting.brightness.words(0.04, language: "ar")
        XCTAssertFalse(arabic.unicodeScalars.contains { ("0"..."9").contains($0) }, "a Latin digit in Arabic: \(arabic)")
        XCTAssertTrue(arabic.unicodeScalars.contains("\u{0664}"), "no Arabic-Indic four: \(arabic)")
    }

    // MARK: - Restore

    /// Restore default appearance takes the wallpaper of every chat and the chats' own away.
    func testRestoreTakesTheWallpaperAway() throws {
        let store = try open(["mode": "light", "x-top": 1,
                              "background": ["kind": "pattern", "pattern": "khatam"],
                              "chats": [String(repeating: "A1", count: 32): ["kind": "none"]]])
        XCTAssertEqual(ThemeAppearance.background, .pattern("khatam"))
        ThemeAppearance.restore(announce: false)
        let written = try object(store.kept)
        XCTAssertNil(written["background"])
        XCTAssertNil(written["chats"])
        XCTAssertEqual(written["x-top"] as? Int, 1)
        XCTAssertEqual(ThemeAppearance.background, KQBackground.none)
    }

    // MARK: - Two actions in a row

    /// Set back stands beside its line at the end, Cancel at the start of the bar and Apply at its end: on the right
    /// left to right, on the left right to left.
    func testTheRowsOfTwoActionsReadInTheScreensDirection() throws {
        for rightToLeft in [false, true] {
            _ = try open(["mode": "light", "theme": "contrast"])
            if rightToLeft {
                Bundle.setLanguageBundle(Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)))
                UserDefaults.standard.set("ar", forKey: AppLanguage.storageKey)
                UIView.appearance().semanticContentAttribute = .forceRightToLeft
            }
            let controller = screen(rightToLeft: rightToLeft)
            controller.choose(.pattern("honeycomb"))
            controller.choose(.intensity, 1)
            controller.choose(.brightness, 0.2)
            controller.view.layoutIfNeeded()
            controller.view.layoutIfNeeded()
            let line = try XCTUnwrap(controller.fitList.arrangedSubviews.first as? AirWallpaperFitLine)
            let button = try XCTUnwrap(line.setBackButton)
            let words = line.words.convert(line.words.bounds, to: controller.view)
            let back = button.convert(button.bounds, to: controller.view)
            XCTAssertGreaterThan(back.width, 0)
            XCTAssertLessThan(back.width, line.bounds.width / 2, "Set back as wide as its word")
            XCTAssertEqual(back.midY, words.midY, accuracy: max(words.height, back.height) / 2,
                           "Set back beside its line")
            let cancel = controller.bar.cancelButton.convert(controller.bar.cancelButton.bounds, to: controller.view)
            let apply = controller.bar.applyButton.convert(controller.bar.applyButton.bounds, to: controller.view)
            if rightToLeft {
                XCTAssertLessThan(back.maxX, words.minX + 0.5, "right to left: Set back on the left")
                XCTAssertGreaterThan(cancel.minX, apply.minX, "right to left: Cancel on the right, Apply on the left")
            } else {
                XCTAssertGreaterThan(back.minX, words.maxX - 0.5, "left to right: Set back on the right")
                XCTAssertLessThan(cancel.minX, apply.minX, "left to right: Cancel on the left, Apply on the right")
            }
            window?.isHidden = true
            window = nil
            ThemeAppearance.closeProfile()
            Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set("en", forKey: AppLanguage.storageKey)
            UIView.appearance().semanticContentAttribute = .forceLeftToRight
        }
    }
}

private extension UIView {
    /// The grid of the tiles under this view.
    var wallpaperGrid: AirWallpaperTileGrid? {
        if let grid = self as? AirWallpaperTileGrid {
            return grid
        }
        for view in subviews {
            if let grid = view.wallpaperGrid {
                return grid
            }
        }
        return nil
    }
}
