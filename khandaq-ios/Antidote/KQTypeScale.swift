// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (task 16, stage 4): the person's text settings (design/DESIGN.md, "Font settings"), the rules of
/// derive.TypeScale in tools/appearance/derive.py on the constants of KQTypeScaleTokens, tested against the vectors
/// every client reads ("type" in tools/appearance/theme_vectors.json).
enum KQTypeScale {
    enum Kind {
        case message
        case interface
    }

    enum Spacing: String {
        case compact
        case normal
        case relaxed
    }

    /// A preset by its index, 0 (XS) to 4 (XL); 2 is M.
    static func preset(_ index: Int) -> CGFloat {
        let presets = KQTypeScaleTokens.presets
        return presets[max(0, min(index, presets.count - 1))]
    }

    /// The factor of a number of the fine slider: kept in the range of its kind and taken to the nearest of the presets
    /// and the slider's steps; at an equal distance a preset, otherwise the larger.
    static func size(_ value: CGFloat, _ kind: Kind) -> CGFloat {
        let low = kind == .message ? KQTypeScaleTokens.messageMin : KQTypeScaleTokens.interfaceMin
        let high = kind == .message ? KQTypeScaleTokens.messageMax : KQTypeScaleTokens.interfaceMax
        let step = kind == .message ? KQTypeScaleTokens.messageStep : KQTypeScaleTokens.interfaceStep
        let kept = min(max(value, low), high)
        let steps = Int(((high - low) / step).rounded())
        var candidates: [(value: CGFloat, preset: Bool)] = (0...steps).map {
            (value: rounded(low + CGFloat($0) * step), preset: false)
        }
        candidates += KQTypeScaleTokens.presets.filter { $0 >= low && $0 <= high }.map { (value: $0, preset: true) }
        var best = candidates[0]
        var bestGap = CGFloat.greatestFiniteMagnitude
        for candidate in candidates {
            // To nine places, so that a tie in decimals is a tie in binary too.
            let gap = (abs(candidate.value - kept) * 1e9).rounded() / 1e9
            let better = gap < bestGap
                || (gap == bestGap && candidate.preset && !best.preset)
                || (gap == bestGap && candidate.preset == best.preset && candidate.value > best.value)
            if better {
                best = candidate
                bestGap = gap
            }
        }
        return best.value
    }

    /// The preset a factor is, or nil when it is a size of the fine slider only.
    static func presetIndex(_ factor: CGFloat) -> Int? {
        return KQTypeScaleTokens.presets.firstIndex { abs($0 - factor) < 1e-6 }
    }

    /// Message text in points: its role at M times the size times the system's scale, never above the clamp, unless
    /// the system's scale alone draws the role larger: then never above that, so the message size never makes a use
    /// smaller than the system's text size does (the largest accessibility sizes, 05.12.2026).
    static func messagePoints(base: CGFloat, factor: CGFloat, system: CGFloat) -> CGFloat {
        let ceiling = max(KQTypeScaleTokens.messageMaxPx, base * system)
        return rounded(min(base * factor * system, ceiling))
    }

    /// Whether the accessibility layout of a conversation takes over.
    static func accessibilityLayout(factor: CGFloat, system: CGFloat) -> Bool {
        return factor * system >= KQTypeScaleTokens.accessibilityLayoutFrom - 1e-9
    }

    /// A role of the interface: its default times the size times the system scale, at most twice its default, unless
    /// the system's scale alone draws it larger: then never above that, so the interface size never cuts a role below
    /// what the system's text size gives it (05.12.2026).
    static func rolePoints(default defaultPoints: CGFloat, factor: CGFloat, system: CGFloat) -> CGFloat {
        let ceiling = max(defaultPoints * KQTypeScaleTokens.interfaceMaxFactor, defaultPoints * system)
        return rounded(min(defaultPoints * factor * system, ceiling))
    }

    /// The line of a role drawn at points: grown with its size and with the spacing in proportion to Normal.
    static func line(defaultLine: CGFloat, defaultPoints: CGFloat, points: CGFloat, spacing: Spacing) -> CGFloat {
        let ratio: CGFloat
        switch spacing {
        case .compact: ratio = KQTypeScaleTokens.lineCompact
        case .normal: ratio = KQTypeScaleTokens.lineNormal
        case .relaxed: ratio = KQTypeScaleTokens.lineRelaxed
        }
        return rounded(defaultLine * (points / defaultPoints) * (ratio / KQTypeScaleTokens.lineNormal))
    }

    /// A row of the chat list (tokens.json type-scale.rows): its height grows by what its lines grew over their
    /// default lines at the interface size, the system's scale and the spacing; never below its height, so a row
    /// never clips its lines (derive.TypeScale.row_px).
    static func rowPoints(height: CGFloat, lines: [(points: CGFloat, line: CGFloat)], factor: CGFloat, system: CGFloat,
                          spacing: Spacing = .normal) -> CGFloat {
        var grown: CGFloat = 0
        var base: CGFloat = 0
        for role in lines {
            let points = rolePoints(default: role.points, factor: factor, system: system)
            grown += line(defaultLine: role.line, defaultPoints: role.points, points: points, spacing: spacing)
            base += role.line
        }
        return rounded(max(height, height + grown - base))
    }

    /// A weight (100 to 900) with Heavier on; one not in the table stays.
    static func heavier(_ weight: Int) -> Int {
        return KQTypeScaleTokens.heavier[weight] ?? weight
    }

    /// Message text at the person's settings: the body role at its size and weight, scaled with the system's text
    /// size (traits: those of a view, the app's when nil), never above the clamp, in the person's faces for Latin
    /// and Arabic (KQFont.chain). The system's Bold Text turns Heavier on as the setting does.
    static func messageFont(_ text: AppearanceText, weight: Int = 400, traits: UITraitCollection? = nil) -> UIFont {
        let heavy = text.heavier || boldText()
        let body = KQFont.unscaled(.body, weight: heavy ? heavier(weight) : weight, latin: text.latin, arabic: text.arabic)
        let system = UIFontMetrics(forTextStyle: .body).scaledValue(for: body.pointSize, compatibleWith: traits)
            / body.pointSize
        return body.withSize(messagePoints(base: body.pointSize, factor: text.messageSize, system: system))
    }

    /// A use of the type (tokens.json "use-role"): its role at its weight in our faces (Plex, and Naskh for the Arabic
    /// script in an interface of cascade.naskh-first: KQFont.ownArabic), at the size of its setting. A use of the message size is drawn as message text is, its role times the message size times the
    /// system's scale of its text style, never above the clamp (messagePoints), one step heavier with Heavier; a use
    /// of the interface size is a role of the interface (rolePoints). Message text itself is messageFont, in the
    /// person's faces. At M a use is its role as the system scales it, as KQFont.font draws it, and follows the
    /// system's text size by itself; another size is exact (the system's scaling rounds to whole points, which would
    /// lose the 5 % steps), and the session is made again when the system's text size changes (AppCoordinator).
    static func font(_ use: KQTypeUse, text: AppearanceText = ThemeAppearance.text,
                     interfaceSize: CGFloat = KQFont.interfaceSize, traits: UITraitCollection? = nil) -> UIFont {
        let heavy = use.scalesWithMessage && (text.heavier || boldText())
        let role = KQFont.unscaled(use.role, weight: heavy ? heavier(use.weight) : use.weight)
        let metrics = UIFontMetrics(forTextStyle: KQFont.textStyle(use.role))
        let factor = use.scalesWithMessage ? text.messageSize : interfaceSize
        if factor == 1 {
            // Both rules give the system's own size at M: nothing above it is cut.
            return metrics.scaledFont(for: role, compatibleWith: traits)
        }
        let system = metrics.scaledValue(for: role.pointSize, compatibleWith: traits) / role.pointSize
        let points = use.scalesWithMessage
            ? messagePoints(base: role.pointSize, factor: factor, system: system)
            : rolePoints(default: role.pointSize, factor: factor, system: system)
        return role.withSize(points)
    }

    /// Whether the fonts of the session are of a size the system's text size does not follow by itself, so a change
    /// of it makes the session again.
    static func sizesAreFixed(_ text: AppearanceText = ThemeAppearance.text) -> Bool {
        return text.messageSize != 1 || text.interfaceSize != 1
    }

    /// The line spacing as a multiple of the line a face draws by itself at its size, which is Normal: the line of
    /// any role grows in proportion to the chosen ratio over Normal (design/DESIGN.md, "Lines").
    static func lineMultiple(_ spacing: Spacing) -> CGFloat {
        switch spacing {
        case .compact: return KQTypeScaleTokens.lineCompact / KQTypeScaleTokens.lineNormal
        case .normal: return 1
        case .relaxed: return KQTypeScaleTokens.lineRelaxed / KQTypeScaleTokens.lineNormal
        }
    }

    /// Whether the system's Bold Text is on; the tests stand in for it.
    static var boldText: () -> Bool = { UIAccessibilityIsBoldTextEnabled() }

    private static func rounded(_ value: CGFloat) -> CGFloat {
        return (value * 10000).rounded() / 10000
    }
}
