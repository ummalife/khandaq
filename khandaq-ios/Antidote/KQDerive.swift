// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 16, stage 2b, part 3): the side a palette is derived for: light, dark, or the black form of the dark
/// side (design/DESIGN.md, "Themes on tokens").
enum KQVariant: String, CaseIterable {
    case light
    case dark
    case black

    /// The seeds of the black side are the dark ones.
    var isDark: Bool {
        return self != .light
    }
}

/// A colour a person may set in Your colours (derive.py Model.CUSTOM), by its name in the document.
enum KQSeed: String, CaseIterable {
    case accent
    case bubbleOwn = "bubble-own"
    case bubbleOther = "bubble-other"
    case ground
}

/// The neutral tint of a theme's greys: a hue in degrees and a chroma.
struct KQTint: Equatable {
    let hue: Double
    let chroma: Double
}

/// A chroma made of another: times `factor`, within `low` and `high`.
struct KQDeriveChroma: Equatable {
    let factor: Double
    let low: Double
    let high: Double
}

/// The seeds of a side: the neutral tint of an authored theme and the colours of the seeds, #RRGGBBAA, nil where none
/// is set.
struct KQSeeds: Equatable {
    var tint: KQTint?
    var accent: UInt32?
    var bubbleOwn: UInt32?
    var bubbleOther: UInt32?
    var ground: UInt32?
    /// KHANDAQ (task 56, design/DESIGN.md "Colours of the whole app"): a person's bars and screens (KQAppSeed); no
    /// authored theme has them.
    var bars: UInt32?
    var screens: UInt32?

    init(tint: KQTint? = nil, accent: UInt32? = nil, bubbleOwn: UInt32? = nil, bubbleOther: UInt32? = nil,
         ground: UInt32? = nil, bars: UInt32? = nil, screens: UInt32? = nil) {
        self.tint = tint
        self.accent = accent
        self.bubbleOwn = bubbleOwn
        self.bubbleOther = bubbleOther
        self.ground = ground
        self.bars = bars
        self.screens = screens
    }

    subscript(seed: KQSeed) -> UInt32? {
        get {
            switch seed {
                case .accent: return accent
                case .bubbleOwn: return bubbleOwn
                case .bubbleOther: return bubbleOther
                case .ground: return ground
            }
        }
        set {
            switch seed {
                case .accent: accent = newValue
                case .bubbleOwn: bubbleOwn = newValue
                case .bubbleOther: bubbleOther = newValue
                case .ground: ground = newValue
            }
        }
    }

    /// KHANDAQ (task 56): a person's bars or screens.
    subscript(app seed: KQAppSeed) -> UInt32? {
        get {
            switch seed {
                case .bars: return bars
                case .screens: return screens
            }
        }
        set {
            switch seed {
                case .bars: bars = newValue
                case .screens: screens = newValue
            }
        }
    }

    /// The person's colours of a side of the appearance document (design/DESIGN.md, "The document"): each seed a
    /// #rrggbb in any case; anything else is left out. The four of the conversation only, for Your colours and the
    /// screen of an import, which show no bars and screens yet (their level 3 of APP-15).
    init(document: [String: Any]) {
        self.init(document: document, app: false)
    }

    /// The person's colours of a side of the appearance document, and with `app` their bars and screens too (task 56).
    init(document: [String: Any], app: Bool) {
        self.init()
        for seed in KQSeed.allCases {
            if let text = document[seed.rawValue] as? String, let colour = KQDerive.colour(text) {
                self[seed] = colour
            }
        }
        guard app else {
            return
        }
        for seed in KQAppSeed.allCases {
            if let text = document[seed.rawValue] as? String, let colour = KQDerive.colour(text) {
                self[app: seed] = colour
            }
        }
    }

    /// The colours set, as the document writes them: #rrggbb in lower case by seed.
    var document: [String: String] {
        var out: [String: String] = [:]
        for seed in KQSeed.allCases {
            if let colour = self[seed] {
                out[seed.rawValue] = KQDerive.hex(colour)
            }
        }
        for seed in KQAppSeed.allCases {
            if let colour = self[app: seed] {
                out[seed.rawValue] = KQDerive.hex(colour)
            }
        }
        return out
    }

    /// KHANDAQ (task 56): these seeds without a person's bars and screens, what the conversation's palette derives
    /// from (KQDerive.palette).
    var conversation: KQSeeds {
        var out = self
        out.bars = nil
        out.screens = nil
        return out
    }

    /// KHANDAQ (task 56): whether a person's bars or screens are set.
    var holdsApp: Bool {
        return bars != nil || screens != nil
    }

    /// These seeds with a person's colours laid on top, their bars and screens among them.
    func laying(_ colours: KQSeeds) -> KQSeeds {
        var out = self
        for seed in KQSeed.allCases {
            if let colour = colours[seed] {
                out[seed] = colour
            }
        }
        for seed in KQAppSeed.allCases {
            if let colour = colours[app: seed] {
                out[app: seed] = colour
            }
        }
        return out
    }
}

/// What a warning of a person's colour says (design/DESIGN.md, "A person's own colours").
enum KQWarningCode: String {
    case unreadable
    case hardToRead = "hard-to-read"
    case blends
    case sides
    case meaning
    case accentMeaning = "accent-meaning"
    case marks
}

/// A warning of a person's colour: its code, the person's colour that causes it, the colour that fails and what it
/// fails against (none for unreadable and hard-to-read), the value and its least, and the fix: the nearest colour of
/// that seed that clears every warning the seed causes, nil when there is none.
struct KQWarning: Equatable {
    let code: KQWarningCode
    let seed: KQSeed
    let token: KQColorRole
    let against: KQColorRole?
    let value: Double
    let min: Double
    let fix: UInt32?
}

/// A contrast rule that does not hold: an ink on a ground at a ratio below its least.
struct KQRuleFailure: Equatable {
    let fg: KQColorRole
    let ground: KQColorRole
    let ratio: Double
    let min: Double
}

/// A separation rule that does not hold: a fill closer than its least to another colour.
struct KQSeparationFailure: Equatable {
    let code: KQWarningCode
    let fill: KQColorRole
    let other: KQColorRole
    let gap: Double
    let min: Double
}

/// KHANDAQ (task 56, design/DESIGN.md "Colours of the whole app"): a contrast rule of a bar that does not hold.
struct KQBarFailure: Equatable {
    let fg: KQBarRole
    let ground: KQBarRole
    let ratio: Double
    let min: Double
}

/// KHANDAQ (task 56): a colour a warning of bars and screens names: a role of the palette or a role of a bar.
enum KQAppRole: Equatable {
    case palette(KQColorRole)
    case bar(KQBarRole)

    /// Its name in tokens.json.
    var token: String {
        switch self {
            case .palette(let role): return role.token
            case .bar(let role): return role.token
        }
    }
}

/// KHANDAQ (task 56): a warning of a person's bars or screens (derive.Model.app_warnings): its code, the seed, the
/// colour that fails and what it fails against, the value and its minimum, the fix (the nearest lightness of the seed
/// that clears every warning of that seed, darker first; nil when there is none), and whether it holds Apply
/// (tokens.json app-colours.blocking).
struct KQAppWarning: Equatable {
    let code: KQWarningCode
    let seed: KQAppSeed
    let token: KQAppRole
    let against: KQAppRole
    let value: Double
    let min: Double
    let fix: UInt32?
    let blocks: Bool
}

/// KHANDAQ (task 56): a side derived from its seeds (derive.Model.derive_palette): the palette in the order of
/// KQColorRole, the roles of a bar in the order of KQBarRole, there only with a person's bars, and the contrast rules
/// that do not hold, those of a bar apart.
struct KQDerived: Equatable {
    let palette: [UInt32]
    let bars: [UInt32]?
    let failures: [KQRuleFailure]
    let barFailures: [KQBarFailure]
}

/// KHANDAQ (task 56): a person's colours of a side with their bars and screens (derive.Model.custom_palette): the
/// palette, the roles of a bar (only with bars), the warnings of the conversation's seeds, then those of bars and
/// screens.
struct KQAppColours: Equatable {
    let palette: [UInt32]
    let bars: [UInt32]?
    let warnings: [KQWarning]
    let appWarnings: [KQAppWarning]
}

/// KHANDAQ (task 16, stage 2b, part 3): a palette from a few seeds on the phone, the port of
/// tools/appearance/derive.py (design/DESIGN.md, "Themes on tokens" and "Your colours") on the constants build.py
/// writes into KQDeriveTokens, tested against tools/appearance/theme_vectors.json. Colours are #RRGGBBAA in a UInt32
/// and palettes are tables in the order of KQColorRole, as KQPalette keeps them. The steps keep the order of the
/// reference's, with its rounding (half to even) and its sum (compensated), so a colour derived here is the
/// reference's within a step of a channel.
enum KQDerive {
    // MARK: - Colour math

    private static let radiansPerDegree = Double.pi / 180
    private static let degreesPerRadian = 180 / Double.pi

    /// A colour as the document writes it: #rrggbb, in lower case.
    static func hex(_ colour: UInt32) -> String {
        return String(format: "#%06x", colour >> 8)
    }

    /// "#" and six hexadecimal digits, in any case, as an opaque colour; nil for anything else.
    static func colour(_ text: String) -> UInt32? {
        let scalars = Array(text.unicodeScalars)
        guard scalars.count == 7, scalars[0] == "#" else {
            return nil
        }
        let hexadecimal = scalars.dropFirst().allSatisfy { scalar in
            ("0"..."9").contains(scalar) || ("a"..."f").contains(scalar) || ("A"..."F").contains(scalar)
        }
        guard hexadecimal, let value = UInt32(String(text.dropFirst()), radix: 16) else {
            return nil
        }
        return value << 8 | 0xFF
    }

    /// The channels of a colour, 0 to 255.
    static func channels(_ colour: UInt32) -> (red: Int, green: Int, blue: Int, alpha: Int) {
        return (Int(colour >> 24 & 0xFF), Int(colour >> 16 & 0xFF), Int(colour >> 8 & 0xFF), Int(colour & 0xFF))
    }

    /// The colour of channels that may stand outside 0 to 255 or between two values: each rounded half to even and
    /// kept within them, as to_hex does; opaque unless an alpha is given.
    static func pack(_ red: Double, _ green: Double, _ blue: Double, alpha: UInt32 = 0xFF) -> UInt32 {
        func channel(_ value: Double) -> UInt32 {
            return UInt32(Swift.max(0, Swift.min(255, value.rounded(.toNearestOrEven))))
        }
        return channel(red) << 24 | channel(green) << 16 | channel(blue) << 8 | alpha
    }

    /// Python's x % m for a positive m: never negative.
    private static func modulo(_ value: Double, _ divisor: Double) -> Double {
        var result = fmod(value, divisor)
        if result != 0 {
            if (divisor < 0) != (result < 0) {
                result += divisor
            }
        } else {
            result = copysign(0, divisor)
        }
        return result
    }

    /// The linear light of each value of a channel, for OKLab (the 0.04045 threshold of sRGB).
    private static let linearOfChannel: [Double] = (0..<256).map { value in
        let c = Double(value) / 255
        return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)
    }

    /// The same for WCAG luminance, with the 0.03928 threshold build.py has always used.
    private static let luminanceOfChannel: [Double] = (0..<256).map { value in
        let c = Double(value) / 255
        return c <= 0.03928 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)
    }

    private static func fromLinear(_ value: Double) -> Double {
        let c = value <= 0.0031308 ? 12.92 * value : 1.055 * pow(value, 1 / 2.4) - 0.055
        return c * 255
    }

    private static func cubeRoot(_ value: Double) -> Double {
        return copysign(pow(abs(value), 1.0 / 3.0), value)
    }

    /// Björn Ottosson's OKLab of an sRGB colour (D65); the alpha is left out.
    static func oklab(_ colour: UInt32) -> (l: Double, a: Double, b: Double) {
        let r = linearOfChannel[Int(colour >> 24 & 0xFF)], g = linearOfChannel[Int(colour >> 16 & 0xFF)]
        let b = linearOfChannel[Int(colour >> 8 & 0xFF)]
        let l = cubeRoot(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        let m = cubeRoot(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        let s = cubeRoot(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return (0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
                1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
                0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s)
    }

    /// OKLCH: lightness, chroma, and the hue in degrees, 0 to 360.
    static func oklch(_ colour: UInt32) -> (l: Double, c: Double, h: Double) {
        let lab = oklab(colour)
        return (lab.l, hypot(lab.a, lab.b), modulo(atan2(lab.b, lab.a) * degreesPerRadian, 360))
    }

    private static func linear(_ l: Double, _ c: Double, _ h: Double) -> (Double, Double, Double) {
        let a = c * cos(h * radiansPerDegree), b = c * sin(h * radiansPerDegree)
        let ll = pow(l + 0.3963377774 * a + 0.2158037573 * b, 3)
        let mm = pow(l - 0.1055613458 * a - 0.0638541728 * b, 3)
        let ss = pow(l - 0.0894841775 * a - 1.2914855480 * b, 3)
        return (4.0767416621 * ll - 3.3077115913 * mm + 0.2309699292 * ss,
                -1.2684380046 * ll + 2.6097574011 * mm - 0.3413193965 * ss,
                -0.0041960863 * ll - 0.7034186147 * mm + 1.7076147010 * ss)
    }

    private static func inGamut(_ rgb: (Double, Double, Double)) -> Bool {
        return -1e-6 <= rgb.0 && rgb.0 <= 1 + 1e-6 && -1e-6 <= rgb.1 && rgb.1 <= 1 + 1e-6
            && -1e-6 <= rgb.2 && rgb.2 <= 1 + 1e-6
    }

    /// OKLCH to an opaque sRGB colour. Out of the gamut the chroma halves its way in (24 steps): the hue and the
    /// lightness are kept, which is what a person chose.
    static func fromOklch(_ lightness: Double, _ chroma: Double, _ hue: Double) -> UInt32 {
        let l = Swift.max(0, Swift.min(1, lightness))
        var high = Swift.max(0, chroma)
        var rgb = linear(l, high, hue)
        if !inGamut(rgb) {
            var low = 0.0
            for _ in 0..<24 {
                let middle = (low + high) / 2
                if inGamut(linear(l, middle, hue)) {
                    low = middle
                } else {
                    high = middle
                }
            }
            rgb = linear(l, low, hue)
        }
        func channel(_ value: Double) -> Double {
            return fromLinear(Swift.max(0, Swift.min(1, value)))
        }
        return pack(channel(rgb.0), channel(rgb.1), channel(rgb.2))
    }

    /// WCAG 2.x relative luminance, with the 0.03928 threshold build.py has always used.
    static func luminance(_ colour: UInt32) -> Double {
        return 0.2126 * luminanceOfChannel[Int(colour >> 24 & 0xFF)] + 0.7152 * luminanceOfChannel[Int(colour >> 16 & 0xFF)]
            + 0.0722 * luminanceOfChannel[Int(colour >> 8 & 0xFF)]
    }

    static func contrast(_ fg: UInt32, _ bg: UInt32) -> Double {
        let a = luminance(fg), b = luminance(bg)
        return (Swift.max(a, b) + 0.05) / (Swift.min(a, b) + 0.05)
    }

    /// `top` laid over `bottom` by its alpha; opaque.
    static func composite(_ top: UInt32, _ bottom: UInt32) -> UInt32 {
        let t = channels(top), u = channels(bottom)
        let alpha = Double(t.alpha) / 255
        func mix(_ a: Int, _ b: Int) -> Double {
            return Double(a) * alpha + Double(b) * (1 - alpha)
        }
        return pack(mix(t.red, u.red), mix(t.green, u.green), mix(t.blue, u.blue))
    }

    private static func isOpaque(_ colour: UInt32) -> Bool {
        return colour & 0xFF == 0xFF
    }

    /// A translucent ground is judged over black and over white; a translucent ink over its ground.
    static func worstContrast(_ fg: UInt32, _ bg: UInt32) -> Double {
        if isOpaque(bg) && isOpaque(fg) {
            return contrast(fg, bg)
        }
        let grounds = isOpaque(bg) ? [bg] : [composite(bg, 0x000000FF), composite(bg, 0xFFFFFFFF)]
        var worst = Double.infinity
        for ground in grounds {
            worst = Swift.min(worst, contrast(isOpaque(fg) ? fg : composite(fg, ground), ground))
        }
        return worst
    }

    /// How far two colours stand apart for the eye: their OKLab distance, whatever the text on them.
    static func distance(_ a: UInt32, _ b: UInt32) -> Double {
        let x = oklab(a), y = oklab(b)
        return (pow(x.l - y.l, 2) + pow(x.a - y.a, 2) + pow(x.b - y.b, 2)).squareRoot()
    }

    /// How far two colours stand apart in colour alone, lightness left out: a dark green and a light green are both
    /// green.
    static func hueDistance(_ a: UInt32, _ b: UInt32) -> Double {
        let x = oklab(a), y = oklab(b)
        return hypot(x.a - y.a, x.b - y.b)
    }

    static func shift(_ colour: UInt32, lightness: Double = 0, chromaScale: Double = 1, chromaAdd: Double = 0,
                      hue: Double? = nil) -> UInt32 {
        let lch = oklch(colour)
        return fromOklch(lch.l + lightness, Swift.max(0, lch.c * chromaScale + chromaAdd), hue ?? lch.h)
    }

    static func withLightness(_ colour: UInt32, _ lightness: Double) -> UInt32 {
        let lch = oklch(colour)
        return fromOklch(lightness, lch.c, lch.h)
    }

    private static func clamp(_ value: Double, _ low: Double, _ high: Double) -> Double {
        return Swift.max(low, Swift.min(value, high))
    }

    /// The ink of the theme that stands further from the fill (automatic text colour); the dark one when both stand
    /// as far.
    static func autoInk(_ fill: UInt32, dark: UInt32, light: UInt32) -> UInt32 {
        return contrast(light, fill) > contrast(dark, fill) ? light : dark
    }

    // MARK: - Fitting

    /// The sum of Python 3.12 and later: compensated (Neumaier), so a mean on a threshold falls where it does there.
    static func sum(_ values: [Double]) -> Double {
        var total = 0.0, compensation = 0.0
        for value in values {
            let next = total + value
            if abs(total) >= abs(value) {
                compensation += (total - next) + value
            } else {
                compensation += (value - next) + total
            }
            total = next
        }
        return compensation != 0 && compensation.isFinite ? total + compensation : total
    }

    private static func holds(_ colour: UInt32, _ demands: [(ground: UInt32, min: Double)]) -> Bool {
        for demand in demands where worstContrast(colour, demand.ground) < demand.min {
            return false
        }
        return true
    }

    /// Moves `fg` in lightness only, the least, until it stands at its ratio on every ground: darker on grounds whose
    /// mean luminance is above 0.18, else lighter. A demand that cannot be met gives the extreme reached, not ok.
    static func fit(_ fg: UInt32, _ demands: [(ground: UInt32, min: Double)], step: Double) -> (colour: UInt32, ok: Bool) {
        if holds(fg, demands) {
            return (fg, true)
        }
        let darker = sum(demands.map { luminance($0.ground) }) / Double(demands.count) > 0.18
        let lch = oklch(fg)
        var l = lch.l
        while 0 <= l && l <= 1 {
            l += darker ? -step : step
            let candidate = fromOklch(l, lch.c, lch.h)
            if holds(candidate, demands) {
                return (candidate, true)
            }
        }
        return (fromOklch(clamp(l, 0, 1), lch.c, lch.h), false)
    }

    /// The colour of the same hue and chroma whose lightness is nearest and passes `ok`, darker first at each
    /// distance; nil when no lightness passes.
    static func nearestLightness(_ colour: UInt32, step: Double, steps: Int, ok: (UInt32) -> Bool) -> UInt32? {
        if ok(colour) {
            return colour
        }
        let lch = oklch(colour)
        for k in 1...Swift.max(1, steps) {
            for lightness in [lch.l - Double(k) * step, lch.l + Double(k) * step] where 0 <= lightness && lightness <= 1 {
                let candidate = fromOklch(lightness, lch.c, lch.h)
                if ok(candidate) {
                    return candidate
                }
            }
        }
        return nil
    }

    // MARK: - The palette of a side

    /// The Air palette of a side, every role in the order of KQColorRole (tokens.json, which derive.py starts from).
    static func base(dark: Bool) -> [UInt32] {
        return KQPalette.table(theme: "air", side: dark ? "dark" : "light") ?? []
    }

    private static func role(_ palette: [UInt32], _ role: KQColorRole) -> UInt32 {
        return palette[role.rawValue]
    }

    private static func fills(_ p: [UInt32], own: Bool) -> [UInt32] {
        if own {
            return [p[KQColorRole.bubbleOwn.rawValue], p[KQColorRole.bubbleOwnPlate.rawValue],
                    p[KQColorRole.bubbleOwnSelected.rawValue]]
        }
        return [p[KQColorRole.bubbleOther.rawValue], p[KQColorRole.bubbleOtherPlate.rawValue],
                p[KQColorRole.bubbleOtherSelected.rawValue], p[KQColorRole.selected.rawValue],
                p[KQColorRole.privateSoft.rawValue]]
    }

    /// The palette of one side from the Air palette and the seeds of the conversation (derive.Model.derive_palette):
    /// a person's bars and screens are passed over, as Your colours and the screen of an import pass over them (their
    /// level 3 of APP-15). The contrast rules that still do not hold come with it.
    static func palette(_ seeds: KQSeeds, variant: KQVariant) -> (palette: [UInt32], failures: [KQRuleFailure]) {
        let drawn = derived(seeds.conversation, variant: variant)
        return (drawn.palette, drawn.failures)
    }

    /// A side from the Air palette and every seed (derive.Model.derive_palette): the tint, black, a person's screens
    /// (task 56), the accent's bubble and seen mark, the bubbles and the ground given, plates and selected fills, the
    /// inks, meta and links of the bubbles, then every fitted colour fitted to its rules and the switch's track, and
    /// last the roles of a bar on a person's bars. The contrast rules that still do not hold come with it.
    static func derived(_ seeds: KQSeeds, variant: KQVariant) -> KQDerived {
        typealias T = KQDeriveTokens
        let dark = variant.isDark
        let black = variant == KQVariant.black
        let base = self.base(dark: dark)
        var p = base
        guard p.count == KQColorRole.allCases.count else {
            return KQDerived(palette: p, bars: nil, failures: [], barFailures: [])
        }
        if let tint = seeds.tint {
            for (name, weight) in T.neutralWeight {
                p[name.rawValue] = shift(base[name.rawValue], chromaScale: 0, chromaAdd: tint.chroma * weight,
                                         hue: tint.hue)
            }
        }
        let unblack = p
        if black {
            for (name, lightness) in T.blackLightness {
                p[name.rawValue] = withLightness(p[name.rawValue], lightness)
            }
        }
        // Task 56: the grounds of the screens follow a person's seed, stronger than black; the ground of a
        // conversation stays the theme's (or its own seed).
        let themeGround = p[KQColorRole.bg.rawValue]
        if let screens = seeds.screens {
            layScreens(&p, unblack: unblack, seed: screens)
        }
        if let accent = seeds.accent {
            let lch = oklch(accent)
            if seeds.bubbleOwn == nil {
                let own = T.ownBubble[variant == .light ? 0 : variant == .dark ? 1 : 2]
                p[KQColorRole.bubbleOwn.rawValue] = fromOklch(
                    own.lightness, clamp(lch.c * own.chroma.factor, own.chroma.low, own.chroma.high), lch.h)
            }
            p[KQColorRole.markSeen.rawValue] = fromOklch(dark ? T.seenLightness.dark : T.seenLightness.light,
                                                         clamp(lch.c, T.seenChroma.low, T.seenChroma.high), lch.h)
            p[KQColorRole.accent.rawValue] = accent
        }
        if let own = seeds.bubbleOwn {
            p[KQColorRole.bubbleOwn.rawValue] = own
        }
        if let other = seeds.bubbleOther {
            p[KQColorRole.bubbleOther.rawValue] = other
        }
        p[KQColorRole.chatGround.rawValue] = seeds.ground ?? themeGround

        let changed = seeds.accent != nil || seeds.tint != nil || black
        let sides: [(own: Bool, given: Bool, fill: KQColorRole, plate: KQColorRole, selected: KQColorRole,
                     ink: KQColorRole, meta: KQColorRole, link: KQColorRole)] = [
            (true, seeds.bubbleOwn != nil, .bubbleOwn, .bubbleOwnPlate, .bubbleOwnSelected, .bubbleOwnInk,
             .bubbleOwnMeta, .bubbleOwnLink),
            (false, seeds.bubbleOther != nil, .bubbleOther, .bubbleOtherPlate, .bubbleOtherSelected, .bubbleOtherInk,
             .bubbleOtherMeta, .bubbleOtherLink),
        ]
        // Plates and selected fills are steps of their bubble: a plate towards the ground, selected away.
        for side in sides where changed || side.given {
            let fill = p[side.fill.rawValue]
            let fl = oklch(fill).l
            var plateStep = fl < 0.5 ? T.plate.onDark : T.plate.onLight
            var selectedStep = fl < 0.5 ? T.selectedFill.onDark : T.selectedFill.onLight
            if !side.own && !side.given {
                plateStep = oklch(p[side.plate.rawValue]).l - fl
                selectedStep = oklch(p[side.selected.rawValue]).l - fl
            }
            p[side.plate.rawValue] = shift(fill, lightness: plateStep, chromaScale: T.plate.chroma)
            p[side.selected.rawValue] = shift(fill, lightness: selectedStep, chromaScale: T.selectedFill.chroma)
        }
        // The inks of a bubble: the theme's dark or light ink, whichever reads, at the ink rule; meta as faint as its
        // rule allows, in the hue of its bubble; links in the accent at the ink rule, since a link is message text.
        for side in sides where changed || side.given {
            let under = fills(p, own: side.own)
            let darkInk = dark ? p[KQColorRole.onInk.rawValue] : p[KQColorRole.ink.rawValue]
            let lightInk = dark ? p[KQColorRole.ink.rawValue] : p[KQColorRole.onInk.rawValue]
            let ink = fit(autoInk(under[0], dark: darkInk, light: lightInk),
                          under.map { (ground: $0, min: T.bubbleInk) }, step: T.step).colour
            p[side.ink.rawValue] = ink
            let lch = oklch(under[0])
            let metaChroma = clamp(lch.c * T.bubbleMeta.chroma.factor, T.bubbleMeta.chroma.low,
                                   T.bubbleMeta.chroma.high)
            p[side.meta.rawValue] = fit(fromOklch(lch.l, metaChroma, lch.h),
                                        under.map { (ground: $0, min: T.bubbleMeta.target) }, step: T.step).colour
            if let accent = seeds.accent {
                p[side.link.rawValue] = fit(accent, under.map { (ground: $0, min: T.bubbleLink) }, step: T.step).colour
            } else {
                p[side.link.rawValue] = ink
            }
        }

        // Without an accent seed the accent is Air's own, a colour of tokens.json since the redesign v2 (16.12.2026),
        // fitted by its rules like any other; before, it was the ink (derive.py derive_palette).
        applyRules(&p, screens: seeds.screens != nil)
        if let accent = seeds.accent {
            p[KQColorRole.switchOn.rawValue] = switchTrack(p, accent: accent)
        }
        // Task 56: the roles of the menu and the headers exist only on a person's bars, from the colours in force.
        let bars = seeds.bars.map { layBars(p, seed: $0, dark: dark) }
        return KQDerived(palette: p, bars: bars, failures: ruleFailures(p),
                         barFailures: bars.map { barFailures($0) } ?? [])
    }

    /// KHANDAQ (task 56, derive.Model.lay_screens): the grounds of the lists and the pages on a person's seed: surface
    /// is the seed; each of the steps stands from it by the lightness the theme has between that ground and surface on
    /// this side before black (the seed is stronger than black), in the seed's hue and chroma; each kept one the same
    /// way in its own hue and chroma. The fit of the colours drawn on them comes after (applyRules).
    private static func layScreens(_ p: inout [UInt32], unblack: [UInt32], seed: UInt32) {
        let surface = oklch(unblack[KQColorRole.surface.rawValue]).l
        let lch = oklch(seed)
        p[KQColorRole.surface.rawValue] = seed
        for name in KQDeriveTokens.screenSteps {
            let lightness = clamp(lch.l + oklch(unblack[name.rawValue]).l - surface, 0, 1)
            p[name.rawValue] = fromOklch(lightness, lch.c, lch.h)
        }
        for name in KQDeriveTokens.screenKept {
            let kept = oklch(unblack[name.rawValue])
            p[name.rawValue] = fromOklch(clamp(lch.l + kept.l - surface, 0, 1), kept.c, kept.h)
        }
    }

    /// KHANDAQ (task 56, derive.Model.lay_bars): the roles of the main menu and the headers on a person's seed, in the
    /// order of KQBarRole: bar is the seed; bar-selected, the plate of the chosen tab, starts as a step of it (that of
    /// a light bar when its lightness is 0.5 or more) and moves on to its rule from the bar; bar-line is a step of it;
    /// bar-ink the theme's dark or light ink, whichever stands further from the bar; each role of barFrom starts from
    /// the colour in force of its source. Each is fitted to its rules in that order, so that a rule against another
    /// role finds it laid: bar-on-selected on the plate alone.
    private static func layBars(_ p: [UInt32], seed: UInt32, dark: Bool) -> [UInt32] {
        typealias T = KQDeriveTokens
        var bars = [UInt32](repeating: seed, count: KQBarRole.allCases.count)
        let light = oklch(seed).l >= 0.5
        bars[KQBarRole.bar.rawValue] = seed
        let selected = shift(seed, lightness: light ? T.barSelected.onLight : T.barSelected.onDark,
                             chromaScale: T.barSelected.chroma)
        bars[KQBarRole.barLine.rawValue] = shift(seed, lightness: light ? T.barLine.onLight : T.barLine.onDark,
                                                 chromaScale: T.barLine.chroma)
        func barDemands(_ name: KQBarRole) -> [(ground: UInt32, min: Double)] {
            var out: [(ground: UInt32, min: Double)] = []
            for rule in T.barRules where rule.fg == name {
                out += rule.on.map { (ground: bars[$0.rawValue], min: rule.min) }
            }
            return out
        }
        bars[KQBarRole.barSelected.rawValue] = fit(selected, barDemands(.barSelected), step: T.step).colour
        let darkInk = dark ? p[KQColorRole.onInk.rawValue] : p[KQColorRole.ink.rawValue]
        let lightInk = dark ? p[KQColorRole.ink.rawValue] : p[KQColorRole.onInk.rawValue]
        bars[KQBarRole.barInk.rawValue] = fit(autoInk(seed, dark: darkInk, light: lightInk), barDemands(.barInk),
                                              step: T.step).colour
        for (name, source) in T.barFrom {
            bars[name.rawValue] = fit(p[source.rawValue], barDemands(name), step: T.step).colour
        }
        return bars
    }

    /// The demands of each colour named, every rule of it in order: the grounds and their minimum ratios.
    private static func demands(of names: [KQColorRole])
        -> [(name: KQColorRole, demands: [(ground: KQColorRole, min: Double)])] {
        return names.map { name in
            var demands: [(ground: KQColorRole, min: Double)] = []
            for rule in KQDeriveTokens.rules where rule.fg == name {
                demands += rule.on.map { (ground: $0, min: rule.min) }
            }
            return (name, demands)
        }
    }

    /// The demands of each fitted colour, and of each fitted with a person's screens (task 56).
    private static let demandsOfFitted = demands(of: KQDeriveTokens.fitted)
    private static let demandsOfScreenFitted = demands(of: KQDeriveTokens.screenFitted)

    /// Fits every colour of derive.fitted, and with a person's screens those of app-colours.screens.fitted, to all its
    /// rules at once, a few rounds, since one ground can be another rule's ink.
    private static func applyRules(_ p: inout [UInt32], screens: Bool) {
        let fitted = screens ? demandsOfFitted + demandsOfScreenFitted : demandsOfFitted
        for _ in 0..<KQDeriveTokens.rounds {
            for (name, demands) in fitted where !demands.isEmpty {
                p[name.rawValue] = fit(p[name.rawValue], demands.map { (ground: p[$0.ground.rawValue], min: $0.min) },
                                       step: KQDeriveTokens.step).colour
            }
        }
    }

    /// The track of a switch that is on: the accent at the lightness nearest its own that stands on the grounds at
    /// 3:1 and under the white knob at 4.5:1; the track as it was when none does.
    private static func switchTrack(_ p: [UInt32], accent: UInt32) -> UInt32 {
        let grounds = KQDeriveTokens.switchGrounds.map { p[$0.rawValue] }
        let knob = p[KQDeriveTokens.switchKnob.rawValue]
        let found = nearestLightness(accent, step: KQDeriveTokens.step, steps: KQDeriveTokens.fixLightnessSteps) { colour in
            grounds.allSatisfy { worstContrast(colour, $0) >= KQDeriveTokens.switchMin }
                && worstContrast(knob, colour) >= KQDeriveTokens.switchKnobMin
        }
        return found ?? p[KQColorRole.switchOn.rawValue]
    }

    /// Every contrast rule that does not hold, in the order of the rules.
    static func ruleFailures(_ p: [UInt32]) -> [KQRuleFailure] {
        var failures: [KQRuleFailure] = []
        for rule in KQDeriveTokens.rules {
            for ground in rule.on {
                let ratio = worstContrast(p[rule.fg.rawValue], p[ground.rawValue])
                if ratio < rule.min - 1e-9 {
                    failures.append(KQRuleFailure(fg: rule.fg, ground: ground, ratio: ratio, min: rule.min))
                }
            }
        }
        return failures
    }

    /// KHANDAQ (task 56): every contrast rule of a bar that does not hold, in the order of the rules.
    static func barFailures(_ bars: [UInt32]) -> [KQBarFailure] {
        var failures: [KQBarFailure] = []
        for rule in KQDeriveTokens.barRules {
            for ground in rule.on {
                let ratio = worstContrast(bars[rule.fg.rawValue], bars[ground.rawValue])
                if ratio < rule.min - 1e-9 {
                    failures.append(KQBarFailure(fg: rule.fg, ground: ground, ratio: ratio, min: rule.min))
                }
            }
        }
        return failures
    }

    /// Every separation rule that does not hold, in the order of the rules.
    static func separationFailures(_ p: [UInt32]) -> [KQSeparationFailure] {
        var failures: [KQSeparationFailure] = []
        for rule in KQDeriveTokens.separation {
            for other in rule.from {
                let a = p[rule.fill.rawValue], b = p[other.rawValue]
                let gap = rule.colourAlone ? hueDistance(a, b) : distance(a, b)
                if gap < rule.min - 1e-9 {
                    failures.append(KQSeparationFailure(code: rule.warning, fill: rule.fill, other: other, gap: gap,
                                                        min: rule.min))
                }
            }
        }
        return failures
    }

    // MARK: - A person's own colours

    /// The seeds of an authored theme on a side, the black side taking the dark ones.
    static func themeSeeds(_ theme: String, variant: KQVariant) -> KQSeeds {
        return KQDeriveTokens.seeds(theme: theme, dark: variant.isDark)
    }

    /// What Your colours and the screen of an import draw for a person's colours of a side over an authored theme: the
    /// palette alone, without the warnings and their fixes. Their bars and screens are passed over (KQDerive.palette);
    /// the palette in force draws them (KQPalette(base:black:light:dark:)).
    static func customPalette(base theme: String, colours: KQSeeds, variant: KQVariant) -> [UInt32] {
        return palette(themeSeeds(theme, variant: variant).laying(colours), variant: variant).palette
    }

    /// A person's colours of a side over an authored theme (derive.Model.custom_palette): the theme's seeds with
    /// theirs on top, derived, and the warnings: one per seed and code, in the order unreadable, hard-to-read,
    /// blends, sides, meaning, accent-meaning, marks, each with its fix. Their bars and screens are passed over, as
    /// Your colours passes over them; `app` gives them.
    static func custom(base theme: String, colours: KQSeeds, variant: KQVariant)
        -> (palette: [UInt32], warnings: [KQWarning]) {
        let seeds = themeSeeds(theme, variant: variant).laying(colours.conversation)
        let (p, failures) = palette(seeds, variant: variant)
        return (p, warnings(seeds, colours: colours.conversation, variant: variant, palette: p, failures: failures))
    }

    /// KHANDAQ (task 56, design/DESIGN.md "Colours of the whole app"): a person's colours of a side over an authored
    /// theme with their bars and screens (derive.Model.custom_palette): the palette with the screens laid, the roles
    /// of a bar with the bars, the warnings of the seeds of the conversation (what bars and screens break is theirs,
    /// so a rule counts there only when it breaks without them too), then the warnings of bars and screens. The
    /// palette in force asks it whether the screens hold Apply (drawnSeeds).
    static func app(base theme: String, colours: KQSeeds, variant: KQVariant) -> KQAppColours {
        let seeds = themeSeeds(theme, variant: variant).laying(colours)
        let drawn = derived(seeds, variant: variant)
        guard seeds.holdsApp else {
            let warnings = self.warnings(seeds, colours: colours, variant: variant, palette: drawn.palette,
                                         failures: drawn.failures)
            return KQAppColours(palette: drawn.palette, bars: drawn.bars, warnings: warnings, appWarnings: [])
        }
        let known = failurePairs(seeds, variant: variant)
        let failures = drawn.failures.filter { known.contains(pair($0.fg, $0.ground)) }
        let warnings = self.warnings(seeds, colours: colours, variant: variant, palette: drawn.palette,
                                     failures: failures)
        return KQAppColours(palette: drawn.palette, bars: drawn.bars, warnings: warnings,
                            appWarnings: appWarnings(seeds, variant: variant, drawn: drawn, known: known))
    }

    /// KHANDAQ (task 56, APP-15 level 2a, design/DESIGN.md "Colours of the whole app"): the seeds the palette in force
    /// draws of a person's colours over a theme on a side, the theme's with theirs laid on top: every one of them,
    /// their screens only while no warning of theirs holds Apply (the guard: Your colours applies no such screens, but
    /// a look imported or synced may bring them, and on them a text could not be read or a mark seen), as Android's
    /// KqDerive.drawnSeeds.
    static func drawnSeeds(base theme: String, colours: KQSeeds, variant: KQVariant) -> KQSeeds {
        var drawn = colours
        if screensHoldApply(base: theme, colours: colours, variant: variant) {
            drawn.screens = nil
        }
        return themeSeeds(theme, variant: variant).laying(drawn)
    }

    /// KHANDAQ (task 56): whether a person's screens give a warning that holds Apply on a side (KQAppWarning.blocks):
    /// of what `app` finds, without the fixes it looks for.
    static func screensHoldApply(base theme: String, colours: KQSeeds, variant: KQVariant) -> Bool {
        guard colours.screens != nil else {
            return false
        }
        let seeds = themeSeeds(theme, variant: variant).laying(colours)
        let known = failurePairs(seeds, variant: variant)
        return appFound(seeds, drawn: derived(seeds, variant: variant), known: known).contains {
            $0.seed == .screens && KQDeriveTokens.appBlocking.contains($0.code)
        }
    }

    /// The warnings of a person's colours of the conversation on a side derived from `seeds`: one per seed and code,
    /// in the order unreadable, hard-to-read, blends, sides, meaning, accent-meaning, marks, each with its fix.
    private static func warnings(_ seeds: KQSeeds, colours: KQSeeds, variant: KQVariant, palette p: [UInt32],
                                 failures: [KQRuleFailure]) -> [KQWarning] {
        var found: [(code: KQWarningCode, seed: KQSeed, token: KQColorRole, against: KQColorRole?, value: Double,
                     min: Double)] = []
        for (seed, fill) in [(KQSeed.bubbleOwn, KQColorRole.bubbleOwn), (.bubbleOther, .bubbleOther)]
            where colours[seed] != nil {
            let best = bestInk(p, fill)
            if best < KQDeriveTokens.bubbleInk {
                found.append((best < 4.5 ? .unreadable : .hardToRead, seed, fill, nil, best, KQDeriveTokens.bubbleInk))
            }
        }
        for failure in separationFailures(p) {
            if let seed = seedOf(colours, failure.fill, failure.other) {
                found.append((failure.code, seed, failure.fill, failure.other, failure.gap, failure.min))
            }
        }
        for failure in failures {
            if let seed = seedOf(colours, failure.fg, failure.ground), !found.contains(where: { $0.seed == seed }) {
                found.append((.marks, seed, failure.fg, failure.ground, failure.ratio, failure.min))
            }
        }
        var warnings: [KQWarning] = []
        var fixes: [KQSeed: UInt32?] = [:]
        for item in found where !warnings.contains(where: { $0.seed == item.seed && $0.code == item.code }) {
            if fixes[item.seed] == nil {
                fixes[item.seed] = .some(fix(seeds, variant: variant, seed: item.seed))
            }
            warnings.append(KQWarning(code: item.code, seed: item.seed, token: item.token, against: item.against,
                                      value: item.value, min: item.min, fix: fixes[item.seed] ?? nil))
        }
        return warnings
    }

    /// The better of the theme's two inks on a bubble's fill.
    static func bestInk(_ p: [UInt32], _ fill: KQColorRole) -> Double {
        return Swift.max(contrast(p[KQColorRole.ink.rawValue], p[fill.rawValue]),
                         contrast(p[KQColorRole.onInk.rawValue], p[fill.rawValue]))
    }

    /// Which of a person's colours a failing pair comes from: a fill and what is made of it, the accent and what is
    /// made of it, the ground. A bubble the person set wins over the ground.
    static func seedOf(_ colours: KQSeeds, _ token: KQColorRole, _ other: KQColorRole?) -> KQSeed? {
        func madeOf(_ seed: KQSeed, _ role: KQColorRole) -> Bool {
            switch seed {
                case .bubbleOwn:
                    return [.bubbleOwn, .bubbleOwnInk, .bubbleOwnMeta, .bubbleOwnPlate, .bubbleOwnSelected].contains(role)
                case .bubbleOther:
                    return [.bubbleOther, .bubbleOtherInk, .bubbleOtherMeta, .bubbleOtherPlate,
                            .bubbleOtherSelected].contains(role)
                case .accent:
                    return [.accent, .markSeen, .switchOn, .bubbleOwnLink, .bubbleOtherLink].contains(role)
                case .ground:
                    return role == .chatGround
            }
        }
        for seed in [KQSeed.bubbleOwn, .bubbleOther, .accent, .ground] where colours[seed] != nil {
            if madeOf(seed, token) || other.map({ madeOf(seed, $0) }) == true {
                return seed
            }
        }
        return nil
    }

    /// Whether a colour for this seed leaves no warning that the seed causes (derive.Model.clean).
    /// With a person's bars or screens among the seeds, a rule counts only when it breaks without them too (task 56).
    static func clean(_ seeds: KQSeeds, variant: KQVariant, seed: KQSeed, colour: UInt32) -> Bool {
        var trial = seeds
        trial[seed] = colour
        let drawn = derived(trial, variant: variant)
        let p = drawn.palette
        var failures = drawn.failures
        if trial.holdsApp {
            let known = failurePairs(trial, variant: variant)
            failures = failures.filter { known.contains(pair($0.fg, $0.ground)) }
        }
        var mine = KQSeeds()
        mine[seed] = colour
        if seed != .accent && seed != .ground && bestInk(p, seed == .bubbleOwn ? .bubbleOwn : .bubbleOther)
            < KQDeriveTokens.bubbleInk {
            return false
        }
        if separationFailures(p).contains(where: { seedOf(mine, $0.fill, $0.other) != nil }) {
            return false
        }
        return !failures.contains(where: { seedOf(mine, $0.fg, $0.ground) != nil })
    }

    /// The nearest colour for this seed that is clean: in hue for the accent, a degree at a time, in lightness for a
    /// fill, darker first at each step; nil when there is none.
    static func fix(_ seeds: KQSeeds, variant: KQVariant, seed: KQSeed) -> UInt32? {
        guard let colour = seeds[seed] else {
            return nil
        }
        if seed == .accent {
            let lch = oklch(colour)
            for k in 1...Swift.max(1, KQDeriveTokens.fixHueSteps) {
                for hue in [modulo(lch.h + Double(k), 360), modulo(lch.h - Double(k), 360)] {
                    let candidate = fromOklch(lch.l, lch.c, hue)
                    if clean(seeds, variant: variant, seed: seed, colour: candidate) {
                        return candidate
                    }
                }
            }
            return nil
        }
        // The inks of the theme do not follow a bubble (their rules stand on the grounds alone, a person's screens
        // among them), so a fill that neither ink reads on is not clean without deriving it: the answer of clean,
        // found sooner.
        let inks = derived(seeds, variant: variant).palette
        let ink = inks[KQColorRole.ink.rawValue], onInk = inks[KQColorRole.onInk.rawValue]
        let readable = seed == .ground ? { (_: UInt32) in true } : { (fill: UInt32) in
            Swift.max(contrast(ink, fill), contrast(onInk, fill)) >= KQDeriveTokens.bubbleInk
        }
        return nearestLightness(colour, step: KQDeriveTokens.step, steps: KQDeriveTokens.fixLightnessSteps) { candidate in
            readable(candidate) && clean(seeds, variant: variant, seed: seed, colour: candidate)
        }
    }

    // MARK: - The warnings of bars and screens

    /// KHANDAQ (task 56, derive.Model.failure_pairs): the pairs of a colour and its ground that break their rule
    /// without a person's bars and screens: what the seeds of the conversation and the theme break on their own.
    static func failurePairs(_ seeds: KQSeeds, variant: KQVariant) -> Set<Int> {
        return Set(palette(seeds, variant: variant).failures.map { pair($0.fg, $0.ground) })
    }

    /// A pair of a colour and its ground as failurePairs keeps it.
    private static func pair(_ fg: KQColorRole, _ ground: KQColorRole) -> Int {
        return fg.rawValue * KQColorRole.allCases.count + ground.rawValue
    }

    /// KHANDAQ (task 56, derive.Model.app_code): the warning of a rule broken by bars or screens: text under 4.5:1
    /// cannot be read, text under its 7:1 is hard to read, a mark under its 3:1 is hard to see.
    static func appCode(_ ratio: Double, _ min: Double) -> KQWarningCode {
        if min >= 4.5 {
            return ratio < 4.5 ? .unreadable : .hardToRead
        }
        return .marks
    }

    private typealias AppFound = (code: KQWarningCode, seed: KQAppSeed, token: KQAppRole, against: KQAppRole,
                                  value: Double, min: Double)

    /// KHANDAQ (task 56, derive.Model.app_found): what a person's bars and screens break: every rule that holds
    /// without them (not in `known`, failurePairs of the seeds) and fails with them, a rule of a bar being the bars'
    /// own and any other the screens', and the separation of the screens from the grounds of the meanings; in the
    /// order of KQAppSeed, then unreadable, hard-to-read, meaning, marks, and otherwise as found.
    private static func appFound(_ seeds: KQSeeds, drawn: KQDerived, known: Set<Int>) -> [AppFound] {
        var found: [AppFound] = []
        func add(_ token: KQAppRole, _ ground: KQAppRole, _ ratio: Double, _ min: Double) {
            let seed: KQAppSeed = token.token.hasPrefix("bar-") ? .bars : .screens
            if seeds[app: seed] != nil {
                found.append((appCode(ratio, min), seed, token, ground, ratio, min))
            }
        }
        for failure in drawn.failures where !known.contains(pair(failure.fg, failure.ground)) {
            add(.palette(failure.fg), .palette(failure.ground), failure.ratio, failure.min)
        }
        for failure in drawn.barFailures {
            add(.bar(failure.fg), .bar(failure.ground), failure.ratio, failure.min)
        }
        if seeds.screens != nil {
            let p = drawn.palette
            for rule in KQDeriveTokens.screenSeparation {
                for other in rule.from {
                    let a = p[rule.fill.rawValue], b = p[other.rawValue]
                    let gap = rule.colourAlone ? hueDistance(a, b) : distance(a, b)
                    if gap < rule.min - 1e-9 {
                        found.append((rule.warning, .screens, .palette(rule.fill), .palette(other), gap, rule.min))
                    }
                }
            }
        }
        // Sorted as derive.py sorts them, keeping the order found within a seed and code.
        var sorted: [AppFound] = []
        for seed in KQAppSeed.allCases {
            for code in [KQWarningCode.unreadable, .hardToRead, .meaning, .marks] {
                sorted += found.filter { $0.seed == seed && $0.code == code }
            }
        }
        return sorted
    }

    /// KHANDAQ (task 56, derive.Model.app_warnings): the warnings of bars and screens, one per seed and code, each with
    /// the fix of its seed and whether it holds Apply (KQDeriveTokens.appBlocking).
    private static func appWarnings(_ seeds: KQSeeds, variant: KQVariant, drawn: KQDerived, known: Set<Int>)
        -> [KQAppWarning] {
        var warnings: [KQAppWarning] = []
        var fixes: [KQAppSeed: UInt32?] = [:]
        for item in appFound(seeds, drawn: drawn, known: known)
            where !warnings.contains(where: { $0.seed == item.seed && $0.code == item.code }) {
            if fixes[item.seed] == nil {
                fixes[item.seed] = .some(appFix(seeds, variant: variant, seed: item.seed, known: known))
            }
            warnings.append(KQAppWarning(code: item.code, seed: item.seed, token: item.token, against: item.against,
                                         value: item.value, min: item.min, fix: fixes[item.seed] ?? nil,
                                         blocks: KQDeriveTokens.appBlocking.contains(item.code)))
        }
        return warnings
    }

    /// KHANDAQ (task 56, derive.Model.app_clean): whether bars or screens of this colour give no warning of their
    /// own. `known` does not change with them: failurePairs passes over bars and screens.
    private static func appClean(_ seeds: KQSeeds, variant: KQVariant, seed: KQAppSeed, colour: UInt32,
                                 known: Set<Int>) -> Bool {
        var trial = seeds
        trial[app: seed] = colour
        return !appFound(trial, drawn: derived(trial, variant: variant), known: known).contains { $0.seed == seed }
    }

    /// KHANDAQ (task 56, derive.Model.app_fix): the nearest lightness of bars or screens that clears every warning
    /// of theirs, darker first at each step; nil when there is none.
    private static func appFix(_ seeds: KQSeeds, variant: KQVariant, seed: KQAppSeed, known: Set<Int>) -> UInt32? {
        guard let colour = seeds[app: seed] else {
            return nil
        }
        let steps = KQDeriveTokens.fixLightnessSteps
        return nearestLightness(colour, step: KQDeriveTokens.step, steps: steps) { candidate in
            appClean(seeds, variant: variant, seed: seed, colour: candidate, known: known)
        }
    }

    // MARK: - The swatches of Your colours

    /// The swatches of a seed (derive.Model.swatches), each the pair of its light and dark colour at one hue.
    static func swatches(_ seed: KQSeed) -> [(hue: Double, light: UInt32, dark: UInt32)] {
        guard let spec = KQDeriveTokens.swatchSpecs.first(where: { $0.seed == seed }) else {
            return []
        }
        return spec.hues.map { hue in
            (hue, fromOklch(spec.light.lightness, spec.light.chroma, hue),
             fromOklch(spec.dark.lightness, spec.dark.chroma, hue))
        }
    }

    /// KHANDAQ (task 56, derive.Model.app_swatches): the swatches of bars or screens: first the neutral pair, with no
    /// hue and no chroma, then the pair of its light and dark colour at each hue.
    static func appSwatches(_ seed: KQAppSeed) -> [(hue: Double?, light: UInt32, dark: UInt32)] {
        guard let spec = KQDeriveTokens.appSwatchSpecs.first(where: { $0.seed == seed }) else {
            return []
        }
        var out: [(hue: Double?, light: UInt32, dark: UInt32)] = [
            (nil, fromOklch(spec.neutral.light, 0, 0), fromOklch(spec.neutral.dark, 0, 0)),
        ]
        for hue in spec.hues {
            out.append((hue, fromOklch(spec.light.lightness, spec.light.chroma, hue),
                        fromOklch(spec.dark.lightness, spec.dark.chroma, hue)))
        }
        return out
    }
}

extension KQPalette {
    /// KHANDAQ (task 16, stage 2b, part 3): a person's colours over an authored theme, as the palette in force draws
    /// them (design/DESIGN.md, "The palette in force"): each side the base's with the person's seeds of that side
    /// derived over it, the dark side black when asked; derived here once, then looked up as any palette is.
    /// KHANDAQ (task 56, APP-15 level 2a, "Colours of the whole app"): every seed of a side, its bars among them with
    /// the roles of a bar, and its screens while they hold no Apply (KQDerive.drawnSeeds).
    init(base: String, black: Bool, light: KQSeeds, dark: KQSeeds) {
        let known = KQPalette.themes.contains(base) ? base : "air"
        let darkVariant: KQVariant = black ? .black : .dark
        let lightSide = KQDerive.derived(KQDerive.drawnSeeds(base: known, colours: light, variant: .light),
                                         variant: .light)
        let darkSide = KQDerive.derived(KQDerive.drawnSeeds(base: known, colours: dark, variant: darkVariant),
                                        variant: darkVariant)
        self.init(theme: known, black: black, light: lightSide.palette, dark: darkSide.palette,
                  lightBars: lightSide.bars, darkBars: darkSide.bars)
    }
}
