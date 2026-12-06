// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 16, stage 3): a tile of a pattern that repeats (tools/appearance/patterns.json, kind "tile"): its size,
/// its strokes (each a polyline of x, y pairs, closed when `closed`) and its dots, in tile units, and the share of the
/// tile its strokes and its dots cover at scale 1 (patterns.json "coverage").
struct KQPatternTile: Equatable {
    let width: Double
    let height: Double
    let closed: Bool
    let lines: [[Double]]
    let dots: [KQPatternDot]
    let strokeCoverage: Double
    let dotCoverage: Double

    init(width: Double, height: Double, closed: Bool, lines: [[Double]], dots: [KQPatternDot],
         coverage: (strokes: Double, dots: Double)) {
        self.width = width
        self.height = height
        self.closed = closed
        self.lines = lines
        self.dots = dots
        strokeCoverage = coverage.strokes
        dotCoverage = coverage.dots
    }

    /// The share of the tile covered at a scale (derive.tile_coverage): the strokes keep their width, so they cover
    /// their share over the scale; the dots grow with the tile. At most 1.
    func coverage(scale: Double) -> Double {
        return Swift.min(1, strokeCoverage / scale + dotCoverage)
    }
}

/// A dot of a tile, in tile units.
struct KQPatternDot: Equatable {
    let x: Double
    let y: Double
    let radius: Double
}

/// A soft shape of aurora, in fractions of the view: an ellipse fading from its colour at the soft share of the ink's
/// alpha in the middle to nothing at its edge, in our bubble's colour or the seen mark's.
struct KQPatternBlob: Equatable {
    let x: Double
    let y: Double
    let rx: Double
    let ry: Double
    let role: KQColorRole
}

/// A wave of dunes: the area under y + amplitude x sin(2 pi (x / period + phase)), y and the amplitude in fractions of
/// the height, x and the period of the width.
struct KQPatternBand: Equatable {
    let y: Double
    let amplitude: Double
    let period: Double
    let phase: Double
}

/// The geometry of a pattern of the set (tools/appearance/patterns.py).
enum KQPatternGeometry: Equatable {
    case tile(KQPatternTile)
    case blobs([KQPatternBlob])
    case bands([KQPatternBand])
}

/// KHANDAQ (task 16, stage 3): a chat wallpaper as a client draws it (design/DESIGN.md, "Chat backgrounds"): the
/// document's entry read as derive.read_background reads it, with only the fields of its kind.
struct KQBackground: Equatable {
    enum Kind: String, CaseIterable {
        case none
        case solid
        case gradient
        case pattern
        case photo
    }

    var kind: Kind
    /// A gradient's form: "linear" or "radial".
    var gradient: String?
    /// A pattern's id (KQBackgroundTokens.order).
    var pattern: String?
    var intensity: Double?
    var scale: Double?
    /// The ground's OKLCH lightness moves by this much (a solid, a gradient, a pattern).
    var brightness: Double?
    /// A solid's colour of the light side and of the night side (dark and black), #rrggbb in lower case. KHANDAQ (task
    /// 16, stage 3, part 2): one stored colour reads as both; a side without a well formed colour takes the other's.
    var colourLight: String?
    var colourDark: String?
    /// A photo's id, 16 lower case hexadecimal digits.
    var photo: String?
    var dimLight: Double?
    var dimDark: Double?
    var blur: Int?
    /// KHANDAQ (task 16, stage 3, part 3): a photo's two samples (#rrggbb), the darkest and the lightest of the picture
    /// as stored, written with it at Apply. Not part of what draws, so equality passes over them.
    var samples: [String]?

    init(kind: Kind = .none, gradient: String? = nil, pattern: String? = nil, intensity: Double? = nil,
         scale: Double? = nil, brightness: Double? = nil, colourLight: String? = nil, colourDark: String? = nil,
         photo: String? = nil, dimLight: Double? = nil, dimDark: Double? = nil, blur: Int? = nil,
         samples: [String]? = nil) {
        self.kind = kind
        self.gradient = gradient
        self.pattern = pattern
        self.intensity = intensity
        self.scale = scale
        self.brightness = brightness
        self.colourLight = colourLight
        self.colourDark = colourDark
        self.photo = photo
        self.dimLight = dimLight
        self.dimDark = dimDark
        self.blur = blur
        self.samples = samples
    }

    /// Two wallpapers draw the same: every field but the samples.
    static func == (lhs: KQBackground, rhs: KQBackground) -> Bool {
        return lhs.kind == rhs.kind && lhs.gradient == rhs.gradient && lhs.pattern == rhs.pattern
            && lhs.intensity == rhs.intensity && lhs.scale == rhs.scale && lhs.brightness == rhs.brightness
            && lhs.colourLight == rhs.colourLight && lhs.colourDark == rhs.colourDark && lhs.photo == rhs.photo
            && lhs.dimLight == rhs.dimLight && lhs.dimDark == rhs.dimDark && lhs.blur == rhs.blur
    }

    /// The plain ground of the theme.
    static let none = KQBackground()

    /// A gradient, linear or radial, at a brightness.
    static func gradient(radial: Bool, brightness: Double = KQBackgroundTokens.defaults.brightness) -> KQBackground {
        return KQBackground(kind: .gradient, gradient: radial ? "radial" : "linear", brightness: brightness)
    }

    /// A pattern of the set at its settings; with no intensity, the pattern's own default (KQBackgrounds.defaultIntensity).
    static func pattern(_ id: String, intensity: Double? = nil, scale: Double = KQBackgroundTokens.defaults.scale,
                        brightness: Double = KQBackgroundTokens.defaults.brightness) -> KQBackground {
        return KQBackground(kind: .pattern, pattern: id, intensity: intensity ?? KQBackgrounds.defaultIntensity(id),
                            scale: scale, brightness: brightness)
    }

    /// KHANDAQ (task 16, stage 3, part 2): a solid colour for one chat, a colour per side (#rrggbb, any case), at a
    /// brightness.
    static func solid(light: String, dark: String,
                      brightness: Double = KQBackgroundTokens.defaults.brightness) -> KQBackground {
        return KQBackground(kind: .solid, brightness: brightness, colourLight: light.lowercased(),
                            colourDark: dark.lowercased())
    }

    /// A solid's colour on a side, #RRGGBBAA; nil for another kind or a colour not well formed.
    func solidColour(dark: Bool) -> UInt32? {
        guard kind == .solid else {
            return nil
        }
        return (dark ? colourDark : colourLight).flatMap(KQDerive.colour)
    }

    /// Whether this is a radial gradient.
    var isRadial: Bool {
        return kind == .gradient && gradient == "radial"
    }

    /// The fields of its kind, as derive.read_background returns them and as the document writes them.
    var fields: [String: Any] {
        var out: [String: Any] = ["kind": kind.rawValue]
        switch kind {
            case .none:
                break
            case .solid:
                // Always both sides (design/DESIGN.md, "The Solid colour's choice").
                var sides: [String: Any] = [:]
                sides["light"] = colourLight
                sides["dark"] = colourDark
                out["colour"] = sides
                out["brightness"] = brightness
            case .gradient:
                out["gradient"] = gradient
                out["brightness"] = brightness
            case .pattern:
                out["pattern"] = pattern
                out["intensity"] = intensity
                out["scale"] = scale
                out["brightness"] = brightness
            case .photo:
                out["photo"] = photo
                out["dim"] = ["light": dimLight ?? KQBackgroundTokens.defaults.dimLight,
                              "dark": dimDark ?? KQBackgroundTokens.defaults.dimDark]
                out["blur"] = blur
                // The samples go with the photo when the screen has them (derive.photo_entry).
                if let samples = samples {
                    out["samples"] = samples
                }
        }
        return out
    }

    /// Every field a kind may have: what a setter replaces, keeping every other key as a newer version wrote it.
    static let knownFields: Set<String> = ["kind", "gradient", "pattern", "intensity", "scale", "brightness", "colour",
                                           "photo", "dim", "blur", "samples"]
}

/// What the fit moved: a setting, from the person's value to the one drawn, and the sides that blended when it began
/// to move (the side fitted, for the fit of one side).
struct KQBackgroundMove: Equatable {
    let setting: String
    let from: Double
    let to: Double
    let sides: [KQVariant]
}

/// A warning of the fit: the bubbles still blend into the wallpaper on these sides; a solid colour's carries the fix
/// of the ground seed of each of them (nil on a side with none).
struct KQBackgroundWarning: Equatable {
    let code: KQWarningCode
    let sides: [KQVariant]
    /// Whether it is a solid colour's, which has fixes.
    let hasFix: Bool
    let fixes: [KQVariant: UInt32?]
}

/// What derive.fit_background gives: the wallpaper drawn, what moved (in order) and the warnings.
struct KQBackgroundFit: Equatable {
    let background: KQBackground
    let moved: [KQBackgroundMove]
    let warnings: [KQBackgroundWarning]
}

/// KHANDAQ (task 16, stage 3): the chat wallpapers on the phone (design/DESIGN.md, "Chat backgrounds"), the port of the
/// wallpaper part of tools/appearance/derive.py (read_background, resolve_background, pattern_alpha, with_alpha,
/// ground_of, gradient_stops, background_samples, fit_background) on the constants build.py writes into
/// KQBackgroundTokens, tested against the vectors "backgrounds" of tools/appearance/theme_vectors.json. Palettes are
/// tables in the order of KQColorRole, colours #RRGGBBAA in a UInt32, as KQDerive keeps them.
enum KQBackgrounds {
    // MARK: - Reading the document

    /// Python's round(value, 4): the double nearest to the decimal of four places nearest to the value, half to even,
    /// as the reference rounds every setting it reads.
    static func round4(_ value: Double) -> Double {
        return Double(String(format: "%.4f", value)) ?? value
    }

    /// A number of the document clamped to its range; anything that is not a number (true and false included) reads
    /// as the default.
    static func number(_ value: Any?, _ range: (low: Double, high: Double), _ fallback: Double) -> Double {
        guard let number = value as? NSNumber, CFGetTypeID(number) != CFBooleanGetTypeID() else {
            return fallback
        }
        let read = number.doubleValue
        guard !read.isNaN else {
            return fallback
        }
        return Swift.max(range.low, Swift.min(read, range.high))
    }

    /// "#" and six hexadecimal digits, in any case.
    private static func isColour(_ value: Any?) -> Bool {
        guard let text = value as? String else {
            return false
        }
        return KQDerive.colour(text) != nil
    }

    /// Sixteen lower case hexadecimal digits: a photo's id, nothing that could name another path.
    private static func isPhotoId(_ value: Any?) -> Bool {
        guard let text = value as? String else {
            return false
        }
        let scalars = Array(text.unicodeScalars)
        return scalars.count == 16 && scalars.allSatisfy { ("0"..."9").contains($0) || ("a"..."f").contains($0) }
    }

    /// A stored wallpaper as a client draws it (derive.read_background): a kind not known, a solid without its colour, a
    /// pattern not in the set or a photo without a well formed id read as none; numbers are clamped to their ranges,
    /// the rest takes the defaults.
    static func read(_ stored: Any?) -> KQBackground {
        typealias T = KQBackgroundTokens
        let entry = stored as? [String: Any] ?? [:]
        let kind = (entry["kind"] as? String).flatMap(KQBackground.Kind.init(rawValue:)) ?? .none
        let brightness = round4(number(entry["brightness"], T.brightnessRange, T.defaults.brightness))
        switch kind {
            case .none:
                return .none
            case .solid:
                // One colour for both sides, or one per side; a side without a well formed colour takes the other's.
                let colour = entry["colour"]
                let sides = colour as? [String: Any] ?? colour.map { ["light": $0, "dark": $0] } ?? [:]
                let side = { (name: String) -> String? in
                    isColour(sides[name]) ? (sides[name] as? String)?.lowercased() : nil
                }
                let light = side("light"), dark = side("dark")
                guard light != nil || dark != nil else {
                    return .none
                }
                return KQBackground(kind: .solid, brightness: brightness, colourLight: light ?? dark,
                                    colourDark: dark ?? light)
            case .gradient:
                let form = entry["gradient"] as? String
                return KQBackground(kind: .gradient, gradient: form == "radial" ? "radial" : "linear",
                                    brightness: brightness)
            case .pattern:
                guard let id = entry["pattern"] as? String, T.order.contains(id) else {
                    return .none
                }
                return KQBackground(kind: .pattern, pattern: id,
                                    intensity: round4(number(entry["intensity"], T.intensityRange, defaultIntensity(id))),
                                    scale: round4(number(entry["scale"], T.scaleRange, T.defaults.scale)),
                                    brightness: brightness)
            case .photo:
                guard isPhotoId(entry["photo"]), let photo = entry["photo"] as? String else {
                    return .none
                }
                // A number for both sides, or one per side.
                let dim = entry["dim"]
                let sides = dim as? [String: Any] ?? dim.map { ["light": $0, "dark": $0] } ?? [:]
                let blur = number(entry["blur"], T.blurRange, T.defaults.blur).rounded(.toNearestOrEven)
                return KQBackground(kind: .photo, photo: photo,
                                    dimLight: round4(number(sides["light"], T.dimRange, T.defaults.dimLight)),
                                    dimDark: round4(number(sides["dark"], T.dimRange, T.defaults.dimDark)),
                                    blur: Int(blur))
        }
    }

    /// The wallpaper under a conversation (derive.resolve_background): the chat's own entry in `chats` (a stored key
    /// matches the chat's in any case), else `background`, the wallpaper of every chat, else none. The scope is "chat"
    /// or "all". KHANDAQ (task 16, stage 3, part 2): a conversation asks with its chat's key (ChatWallpaperTarget); with
    /// several spellings of the key, the one in upper case first (the reference takes the first of the document).
    static func resolve(_ document: [String: Any], chat: String?) -> (scope: String, background: KQBackground) {
        let chats = document["chats"] as? [String: Any] ?? [:]
        if let key = chat?.uppercased(), !key.isEmpty {
            let spellings = chats.keys.filter { $0.uppercased() == key }
                .sorted { ($0 == key ? 0 : 1, $0) < ($1 == key ? 0 : 1, $1) }
            for stored in spellings {
                if let entry = chats[stored] as? [String: Any] {
                    return ("chat", read(entry))
                }
            }
        }
        return ("all", read(document["background"]))
    }

    /// A pattern's intensity when none is set (derive.default_intensity): its own (aurora's shapes cover the view, so
    /// they start fainter), else the default of every pattern.
    static func defaultIntensity(_ pattern: String?) -> Double {
        return pattern.flatMap { KQBackgroundTokens.patternIntensity[$0] } ?? KQBackgroundTokens.defaults.intensity
    }

    // MARK: - Writing the document

    /// The keys of an entry this version knows (derive.KNOWN_ENTRY_KEYS): what Apply replaces.
    static var knownEntryKeys: Set<String> {
        return KQBackground.knownFields
    }

    /// What Apply writes for a wallpaper (derive.write_entry): the fields chosen, and every key of the stored entry
    /// this version does not know, as it was; the known fields of another kind go.
    static func writeEntry(_ stored: Any?, _ chosen: [String: Any]) -> [String: Any] {
        var out = (stored as? [String: Any] ?? [:]).filter { !knownEntryKeys.contains($0.key) }
        for (key, value) in chosen {
            out[key] = value
        }
        return out
    }

    /// The screen of every chat applies (derive.write_background): `background` written as writeEntry says, the rest
    /// of the document, `chats` included, as it was.
    static func writeBackground(_ document: [String: Any], _ chosen: [String: Any]) -> [String: Any] {
        var out = document
        out["background"] = writeEntry(document["background"], chosen)
        return out
    }

    /// A chat's screen applies (derive.write_chat_background): its entry in `chats` under the key in upper case, any
    /// other spelling of the key gone, the keys of the entry this version does not know kept (those of the spelling in
    /// upper case when there are several), the rest of the document as it was.
    static func writeChatBackground(_ document: [String: Any], chat: String, _ chosen: [String: Any]) -> [String: Any] {
        var out = document
        var chats = document["chats"] as? [String: Any] ?? [:]
        let key = chat.uppercased()
        var stored: [String: Any]?
        // The spelling in upper case first, then the others in a fixed order, so the same document always writes the
        // same entry.
        let spellings = chats.keys.filter { $0.uppercased() == key }.sorted { ($0 == key ? 0 : 1, $0) < ($1 == key ? 0 : 1, $1) }
        for name in spellings {
            let entry = chats.removeValue(forKey: name)
            if stored == nil, let object = entry as? [String: Any] {
                stored = object
            }
        }
        chats[key] = writeEntry(stored, chosen)
        out["chats"] = chats
        return out
    }

    /// Reset for this chat (derive.reset_chat_background): every spelling of the chat's key leaves `chats`; an empty
    /// `chats` stays an empty object, a document without `chats` stays without it.
    static func resetChatBackground(_ document: [String: Any], chat: String) -> [String: Any] {
        guard let chats = document["chats"] as? [String: Any] else {
            return document
        }
        let key = chat.uppercased()
        var out = document
        out["chats"] = chats.filter { $0.key.uppercased() != key }
        return out
    }

    /// Whether the document holds an entry of its own for the chat (any spelling of its key, an object).
    static func hasOwnEntry(_ document: [String: Any], chat: String?) -> Bool {
        return resolve(document, chat: chat).scope == "chat"
    }

    // MARK: - Colours

    /// The alpha of a pattern's ink at an intensity.
    static func patternAlpha(_ intensity: Double) -> Double {
        return KQBackgroundTokens.inkAlpha.base + KQBackgroundTokens.inkAlpha.perIntensity * intensity
    }

    /// A colour at an alpha, rounded half to even to a byte as the reference writes it.
    static func withAlpha(_ colour: UInt32, _ alpha: Double) -> UInt32 {
        let byte = Swift.max(0, Swift.min(255, (alpha * 255).rounded(.toNearestOrEven)))
        return colour & 0xFFFF_FF00 | UInt32(byte)
    }

    /// The ground a wallpaper stands on: `chatGround` with its OKLCH lightness moved by the brightness.
    static func ground(_ chatGround: UInt32, brightness: Double) -> UInt32 {
        guard brightness != 0 else {
            return chatGround
        }
        let lch = KQDerive.oklch(chatGround)
        return KQDerive.fromOklch(lch.l + brightness, lch.c, lch.h)
    }

    private static func role(_ palette: [UInt32], _ role: KQColorRole) -> UInt32 {
        return palette.indices.contains(role.rawValue) ? palette[role.rawValue] : 0x000000FF
    }

    /// The least separation of "blends": how far both bubbles stand from every colour of a wallpaper.
    static var blendsGap: Double {
        return KQDeriveTokens.separation.first(where: { $0.warning == .blends })?.min ?? 0
    }

    /// Whether both bubbles of the palette stand at least the separation of "blends" from every colour.
    static func apart(_ palette: [UInt32], _ colours: [UInt32]) -> Bool {
        let least = blendsGap
        for fill in [role(palette, .bubbleOwn), role(palette, .bubbleOther)] {
            for colour in colours where KQDerive.distance(fill, colour) < least - 1e-9 {
                return false
            }
        }
        return true
    }

    /// The two stops of a gradient (derive.gradient_stops): the ground, and the ground's own lightness in the hue of
    /// our bubble (of the accent when our bubble has next to no colour) at the chroma of the tokens, less a step at a
    /// time until both bubbles stand apart from it; the ground twice when no chroma does.
    static func gradientStops(_ palette: [UInt32], brightness: Double = 0) -> (top: UInt32, bottom: UInt32) {
        let fit = KQBackgroundTokens.fit
        let ground = self.ground(role(palette, .chatGround), brightness: brightness)
        let lightness = KQDerive.oklch(ground).l
        let own = KQDerive.oklch(role(palette, .bubbleOwn))
        let hue = own.c >= 0.01 ? own.h : KQDerive.oklch(role(palette, .accent)).h
        var chroma = fit.gradientChroma
        while chroma > 1e-9 {
            let stop = KQDerive.fromOklch(lightness, chroma, hue)
            if apart(palette, [stop]) {
                return (ground, stop)
            }
            chroma = round4(chroma - fit.gradientChromaStep)
        }
        return (ground, ground)
    }

    /// The colours a wallpaper shows under the log (derive.background_samples): a pattern's ground and its ink over it
    /// (aurora's two colours; the dunes where all of them stack), a gradient's stops, a solid's ground, a photo's two
    /// samples under the veil of its dim on the side drawn.
    static func samples(_ palette: [UInt32], _ background: KQBackground, side: KQVariant,
                        photoSamples: [UInt32]? = nil) -> [UInt32] {
        let brightness = background.brightness ?? 0
        switch background.kind {
            case .none:
                return [role(palette, .chatGround)]
            case .solid:
                return [ground(background.solidColour(dark: side != .light) ?? role(palette, .chatGround),
                               brightness: brightness)]
            case .gradient:
                let stops = gradientStops(palette, brightness: brightness)
                return [stops.top, stops.bottom]
            case .pattern:
                let floor = ground(role(palette, .chatGround), brightness: brightness)
                var alpha = patternAlpha(background.intensity ?? defaultIntensity(background.pattern))
                var inks: [KQColorRole] = [.ink3]
                switch background.pattern.flatMap({ KQBackgroundTokens.geometry[$0] }) {
                    case .some(.tile(let tile)):
                        // A stroke is thinner than any text and no bubble stands on one alone: what a bubble stands on
                        // is the tile's mean, the ink at its alpha times the share of the tile it covers.
                        alpha *= tile.coverage(scale: background.scale ?? KQBackgroundTokens.defaults.scale)
                    case .some(.blobs):
                        // A shape takes the soft share of the alpha, as the waves do (task 16, stage 3, part 2), and
                        // fades linearly from its middle to its edge: its mean is a third of the middle.
                        alpha *= KQBackgroundTokens.inkAlpha.soft * KQBackgroundTokens.blobMean
                        inks = [.bubbleOwn, .markSeen]
                    case .some(.bands(let bands)):
                        let soft = alpha * KQBackgroundTokens.inkAlpha.soft
                        alpha = 1 - pow(1 - soft, Double(bands.count))
                    case .none:
                        break
                }
                return [floor] + inks.map { KQDerive.composite(withAlpha(role(palette, $0), alpha), floor) }
            case .photo:
                let dim = (side == .light ? background.dimLight : background.dimDark) ?? 0
                let veil = withAlpha(role(palette, .chatGround), dim)
                return (photoSamples ?? []).map { KQDerive.composite(veil, $0) }
        }
    }

    // MARK: - The fit

    /// Keeps both bubbles apart from a wallpaper (derive.fit_background): while they blend, a ground's brightness goes
    /// back towards 0 first, then a pattern loses intensity or a photo gains dim on the side drawn, a step at a time.
    /// Gives the wallpaper drawn, what moved in that order, and the warning "blends" when nothing more can move; a
    /// solid colour keeps its colour, and its warning carries the fix of the ground seed over `seeds` (the seeds of
    /// the side the palette was derived from; Air's by default).
    static func fit(_ palette: [UInt32], _ background: KQBackground, side: KQVariant, photoSamples: [UInt32]? = nil,
                    seeds: KQSeeds? = nil) -> KQBackgroundFit {
        let fit = KQBackgroundTokens.fit
        var drawn = background
        var moved: [KQBackgroundMove] = []

        func isApart() -> Bool {
            return apart(palette, samples(palette, drawn, side: side, photoSamples: photoSamples))
        }

        func move(_ setting: String, from start: Double, step: Double, until: Double, set: (Double) -> Void) {
            var value = start
            while !isApart() && value != until {
                value = round4(until > value ? value + step : value - step)
                value = until > start ? Swift.min(value, until) : Swift.max(value, until)
                set(value)
            }
            if value != start {
                moved.append(KQBackgroundMove(setting: setting, from: start, to: value, sides: [side]))
            }
        }

        // The brightness first: a ground moved away from chat-ground is what most often brings it to a bubble.
        if [.solid, .gradient, .pattern].contains(drawn.kind), let brightness = drawn.brightness, brightness != 0 {
            move("brightness", from: brightness, step: fit.brightnessStep, until: 0) { drawn.brightness = $0 }
        }
        if drawn.kind == .pattern {
            move("intensity", from: drawn.intensity ?? defaultIntensity(drawn.pattern), step: fit.intensityStep,
                 until: 0) { drawn.intensity = $0 }
        } else if drawn.kind == .photo {
            let top = KQBackgroundTokens.dimRange.high
            if side == .light {
                move("dim", from: drawn.dimLight ?? KQBackgroundTokens.defaults.dimLight, step: fit.dimStep,
                     until: top) { drawn.dimLight = $0 }
            } else {
                move("dim", from: drawn.dimDark ?? KQBackgroundTokens.defaults.dimDark, step: fit.dimStep,
                     until: top) { drawn.dimDark = $0 }
            }
        }
        var warnings: [KQBackgroundWarning] = []
        if !isApart() {
            if let colour = drawn.solidColour(dark: side != .light) {
                var trial = seeds ?? KQDeriveTokens.seeds(theme: "air", dark: side.isDark)
                trial.ground = colour
                warnings.append(KQBackgroundWarning(code: .blends, sides: [side], hasFix: true,
                                                    fixes: [side: KQDerive.fix(trial, variant: side, seed: .ground)]))
            } else {
                warnings.append(KQBackgroundWarning(code: .blends, sides: [side], hasFix: false, fixes: [:]))
            }
        }
        return KQBackgroundFit(background: drawn, moved: moved, warnings: warnings)
    }

    /// The sides of `palettes` (light, then dark or black) on which the bubbles blend into a wallpaper, in that order.
    static func blending(_ palettes: [KQVariant: [UInt32]], _ background: KQBackground, photoSamples: [UInt32]? = nil,
                         only: [KQVariant]? = nil) -> [KQVariant] {
        let variants = only ?? KQVariant.allCases.filter { palettes[$0] != nil }
        return variants.filter { variant in
            guard let palette = palettes[variant] else {
                return false
            }
            return !apart(palette, samples(palette, background, side: variant, photoSamples: photoSamples))
        }
    }

    /// What Apply writes (derive.fit_both): the document keeps one brightness and one intensity for both sides, so the
    /// light side and the night side in force (dark, or black when the document asks for it) are fitted at once: a
    /// shared setting moves until the bubbles stand apart on every side, the brightness first, then the intensity; a
    /// photo's dim moves on each side by itself. Each move names the sides that blended when it began; the warning
    /// names the sides that still blend, a solid colour's with the fix of its ground seed on each (over `seeds` of
    /// that side, Air's by default).
    static func fitBoth(_ palettes: [KQVariant: [UInt32]], _ background: KQBackground, photoSamples: [UInt32]? = nil,
                        seeds: [KQVariant: KQSeeds]? = nil) -> KQBackgroundFit {
        let fit = KQBackgroundTokens.fit
        let variants = KQVariant.allCases.filter { palettes[$0] != nil }
        var drawn = background
        var moved: [KQBackgroundMove] = []

        func shift(_ setting: String, step: Double, until: Double, only: [KQVariant]? = nil, get: () -> Double,
                   put: (Double) -> Void) {
            let start = get()
            let sides = blending(palettes, drawn, photoSamples: photoSamples, only: only)
            var value = start
            while !blending(palettes, drawn, photoSamples: photoSamples, only: only).isEmpty && value != until {
                value = round4(until > value ? value + step : value - step)
                value = until > start ? Swift.min(value, until) : Swift.max(value, until)
                put(value)
            }
            if value != start {
                moved.append(KQBackgroundMove(setting: setting, from: start, to: value, sides: sides))
            }
        }

        if [.solid, .gradient, .pattern].contains(drawn.kind), let brightness = drawn.brightness, brightness != 0 {
            shift("brightness", step: fit.brightnessStep, until: 0, get: { brightness }, put: { drawn.brightness = $0 })
        }
        if drawn.kind == .pattern {
            let intensity = drawn.intensity ?? defaultIntensity(drawn.pattern)
            shift("intensity", step: fit.intensityStep, until: 0, get: { intensity }, put: { drawn.intensity = $0 })
        } else if drawn.kind == .photo {
            let top = KQBackgroundTokens.dimRange.high
            for variant in variants {
                if variant == .light {
                    let dim = drawn.dimLight ?? KQBackgroundTokens.defaults.dimLight
                    shift("dim", step: fit.dimStep, until: top, only: [variant], get: { dim },
                          put: { drawn.dimLight = $0 })
                } else {
                    let dim = drawn.dimDark ?? KQBackgroundTokens.defaults.dimDark
                    shift("dim", step: fit.dimStep, until: top, only: [variant], get: { dim },
                          put: { drawn.dimDark = $0 })
                }
            }
        }
        var warnings: [KQBackgroundWarning] = []
        let left = blending(palettes, drawn, photoSamples: photoSamples)
        if !left.isEmpty {
            if drawn.kind == .solid {
                warnings.append(KQBackgroundWarning(code: .blends, sides: left, hasFix: true,
                                                    fixes: solidFixes(drawn, sides: left, seeds: seeds)))
            } else {
                warnings.append(KQBackgroundWarning(code: .blends, sides: left, hasFix: false, fixes: [:]))
            }
        }
        return KQBackgroundFit(background: drawn, moved: moved, warnings: warnings)
    }

    /// The fix of a solid colour on each of `sides` (derive.fit_both): the fix of the ground seed of Your colours over
    /// that side's own colour, with the other seeds of `seeds` of that side (Air's by default); nil where none clears it.
    static func solidFixes(_ background: KQBackground, sides: [KQVariant],
                           seeds: [KQVariant: KQSeeds]? = nil) -> [KQVariant: UInt32?] {
        var fixes: [KQVariant: UInt32?] = [:]
        for variant in sides {
            guard let colour = background.solidColour(dark: variant != .light) else {
                fixes[variant] = .some(nil)
                continue
            }
            var trial = seeds?[variant] ?? KQDeriveTokens.seeds(theme: "air", dark: variant.isDark)
            trial.ground = colour
            fixes[variant] = .some(KQDerive.fix(trial, variant: variant, seed: .ground))
        }
        return fixes
    }

    // MARK: - Names

    /// A pattern's name in a language of the app; in English in another language, the id for a pattern not known.
    static func name(_ pattern: String, language: String) -> String {
        guard let names = KQBackgroundTokens.names[pattern] else {
            return pattern
        }
        return names[language] ?? names["en"] ?? pattern
    }
}
