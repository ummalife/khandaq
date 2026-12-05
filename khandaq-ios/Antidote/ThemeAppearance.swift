// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// Which theme the person chose. `system` follows the phone's appearance and is the default.
enum ThemePreference: String, CaseIterable {
    case system
    case light
    case dark

    var localizedName: String {
        switch self {
            case .system:
                return String(localized: "settings_theme_system")
            case .light:
                return String(localized: "settings_theme_light")
            case .dark:
                return String(localized: "settings_theme_dark")
        }
    }
}

/// KHANDAQ (task 16): the appearance of a profile as one versioned object (design/DESIGN.md, "One appearance
/// document"), kept in the profile's `ProfileSettings`. Stage 2 starts it with the mode.
///
/// Keys this version does not know are kept as they are, so what a newer version writes survives this one. A value
/// it does not know reads as the default and stays stored until the person chooses another, for the same reason: a
/// setter writes only what reads differently.
struct AppearanceDocument {
    static let format = "khandaq-appearance"
    static let version = 1

    private(set) var object: [String: Any]

    /// A new document, of this format and version, with no value chosen.
    init() {
        object = ["format": AppearanceDocument.format, "version": AppearanceDocument.version]
    }

    /// A stored document; nil when the text holds no object of this format.
    init?(json: String) {
        guard let data = json.data(using: .utf8),
              let read = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              read["format"] as? String == AppearanceDocument.format else {
            return nil
        }
        object = read
    }

    var json: String {
        guard let data = try? JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]) else {
            return ""
        }
        return String(data: data, encoding: .utf8) ?? ""
    }

    /// The mode: the system's when none is stored or one is not known here.
    var mode: ThemePreference {
        get {
            return (object["mode"] as? String).flatMap(ThemePreference.init(rawValue:)) ?? .system
        }
        set {
            if object["mode"] == nil || mode != newValue {
                object["mode"] = newValue.rawValue
            }
        }
    }

    /// KHANDAQ (task 16, stage 4): the chat list, `density` of the document. A profile without the key reads as
    /// Regular, the row this client drew before the choice; a new profile is made Compact (startNewProfile).
    var density: ChatListDensity {
        get {
            return (object["density"] as? String).flatMap(ChatListDensity.init(rawValue:)) ?? .regular
        }
        set {
            if object["density"] == nil || density != newValue {
                object["density"] = newValue.rawValue
            }
        }
    }

    /// KHANDAQ (task 16, stage 4): the text settings, `type` of the document. Keys of `type` this version does not
    /// know stay as they are.
    var text: AppearanceText {
        get {
            let type = object["type"] as? [String: Any] ?? [:]
            var text = AppearanceText()
            if let message = type["message"] as? Double {
                text.messageSize = KQTypeScale.size(CGFloat(message), .message)
            }
            if let interface = type["interface"] as? Double {
                text.interfaceSize = KQTypeScale.size(CGFloat(interface), .interface)
            }
            text.heavier = type["weight"] as? String == "heavier"
            text.spacing = (type["spacing"] as? String).flatMap(KQTypeScale.Spacing.init(rawValue:)) ?? .normal
            let families = type["families"] as? [String: Any] ?? [:]
            text.latin = (families["latin"] as? String).flatMap { AppearanceText.latinFaces.contains($0) ? $0 : nil } ?? "plex"
            text.arabic = (families["arabic"] as? String).flatMap { AppearanceText.arabicFaces.contains($0) ? $0 : nil } ?? "plex"
            return text
        }
        set {
            var type = object["type"] as? [String: Any] ?? [:]
            let now = text
            if type["message"] == nil || now.messageSize != newValue.messageSize {
                type["message"] = Double(newValue.messageSize)
            }
            if type["interface"] == nil || now.interfaceSize != newValue.interfaceSize {
                type["interface"] = Double(newValue.interfaceSize)
            }
            if type["weight"] == nil || now.heavier != newValue.heavier {
                type["weight"] = newValue.heavier ? "heavier" : "regular"
            }
            if type["spacing"] == nil || now.spacing != newValue.spacing {
                type["spacing"] = newValue.spacing.rawValue
            }
            // The faces per script keep what else the families of a newer client hold.
            var families = type["families"] as? [String: Any] ?? [:]
            if families["latin"] == nil || now.latin != newValue.latin {
                families["latin"] = newValue.latin
            }
            if families["arabic"] == nil || now.arabic != newValue.arabic {
                families["arabic"] = newValue.arabic
            }
            type["families"] = families
            object["type"] = type
        }
    }

    /// The colours a person may set in "Your colours" (design/DESIGN.md, "Themes on tokens").
    static let customSeeds = ["accent", "bubble-own", "bubble-other", "ground"]

    /// KHANDAQ (task 16, stage 2b): what the profile's screens are drawn in, with the system light or dark
    /// (design/DESIGN.md, "Themes on the clients"; the reference is derive.resolve, its vectors "documents"). Read as
    /// every stored value: a theme not known reads as Air, black only when it is true, a colour only as #rrggbb.
    func theme(systemDark: Bool) -> AppearanceTheme {
        let dark = mode == .system ? systemDark : mode == .dark
        let variant = dark ? (AppearanceDocument.isTrue(object["black"]) ? "black" : "dark") : "light"
        let theme = object["theme"] as? String
        guard theme == "custom" else {
            let base = AppearanceDocument.authored(theme) ?? "air"
            return AppearanceTheme(theme: base, base: base, variant: variant, custom: nil)
        }
        let custom = object["custom"] as? [String: Any] ?? [:]
        let base = AppearanceDocument.authored(custom["base"] as? String) ?? "air"
        // The seeds of the side drawn, the black side taking the dark ones; seeds at the top hold for both sides.
        let seeds = custom[variant == "light" ? "light" : "dark"] as? [String: Any] ?? custom
        var colours = [String: String]()
        for key in AppearanceDocument.customSeeds {
            if let value = seeds[key] as? String, AppearanceDocument.isColour(value) {
                colours[key] = value.lowercased()
            }
        }
        return AppearanceTheme(theme: "custom", base: base, variant: variant, custom: colours)
    }

    private static func authored(_ theme: String?) -> String? {
        return theme.flatMap { KQPalette.themes.contains($0) ? $0 : nil }
    }

    /// Only JSON's true: a number or a word that reads as yes is not.
    private static func isTrue(_ value: Any?) -> Bool {
        guard let number = value as? NSNumber, CFGetTypeID(number) == CFBooleanGetTypeID() else {
            return false
        }
        return number.boolValue
    }

    /// "#" and six hexadecimal digits, in any case.
    private static func isColour(_ value: String) -> Bool {
        let scalars = Array(value.unicodeScalars)
        guard scalars.count == 7, scalars[0] == "#" else {
            return false
        }
        return scalars.dropFirst().allSatisfy { scalar in
            ("0"..."9").contains(scalar) || ("a"..."f").contains(scalar) || ("A"..."F").contains(scalar)
        }
    }
}

/// KHANDAQ (task 16, stage 2b): what a document asks to be drawn in (AppearanceDocument.theme(systemDark:)).
struct AppearanceTheme: Equatable {
    /// An authored theme, or "custom" for a person's colours.
    let theme: String
    /// The authored theme whose palette is drawn; a person's colours lie on top of it.
    let base: String
    /// light, dark or black.
    let variant: String
    /// The person's colours of that side by seed, #rrggbb in lower case; nil for an authored theme.
    let custom: [String: String]?
}

/// KHANDAQ (task 16, stage 4): the rows of the chat list (design/DESIGN.md, "density"): Regular, row-phone, or
/// Compact, row-phone-compact.
enum ChatListDensity: String {
    case regular
    case compact
}

/// KHANDAQ (task 16, stage 4): the person's text settings (design/DESIGN.md, "Font settings"): the size of message
/// text, Heavier, the line spacing and the face per script of message text, for Latin and Cyrillic and for Arabic
/// (tokens.json cascade). The defaults are what the app drew before them.
struct AppearanceText: Equatable {
    static let latinFaces = ["plex", "system"]
    static let arabicFaces = ["plex", "naskh", "system"]

    var messageSize: CGFloat = 1
    /// The size of the interface, every role of it (task 16, the profile's `type.interface`).
    var interfaceSize: CGFloat = 1
    var heavier = false
    var spacing = KQTypeScale.Spacing.normal
    var latin = "plex"
    var arabic = "plex"
}

enum ThemeAppearance {
    static let didChangeNotification = Notification.Name("KhandaqThemeAppearanceDidChange")

    /// KHANDAQ (task 16): the mode in force. It belongs to the open profile; before one opens and after Log out
    /// the app follows the system (design/DESIGN.md, "Before a profile is open"). A theme named at launch, for the
    /// store screenshots, holds for that run everywhere and is never saved.
    private static var mode: ThemePreference = UserDefaultsManager().launchThemePreference ?? .system

    /// The open profile's appearance and how a new choice is saved into it; nil while none is open.
    private static var profile: (document: AppearanceDocument, save: (String) -> Void)?

    /// The text settings or the chat list changed: the interface is made again (AppCoordinator).
    static let textDidChangeNotification = Notification.Name("KhandaqAppearanceTextDidChange")

    /// The text settings in force: the open profile's, the defaults before one opens.
    static var text: AppearanceText {
        return profile?.document.text ?? AppearanceText()
    }

    /// A choice of the text settings: saved into the open profile, then told (the interface is made again in it).
    /// `announce` false keeps the interface as it is: the tests choose without making the app around them again.
    static func chooseText(_ newText: AppearanceText, announce: Bool = true) {
        guard var open = profile, newText != text else {
            return
        }
        open.document.text = newText
        profile = open
        KQFont.interfaceSize = open.document.text.interfaceSize
        open.save(open.document.json)
        if announce {
            NotificationCenter.default.post(name: textDidChangeNotification, object: nil)
        }
    }

    static var preference: ThemePreference {
        get {
            return mode
        }
        set {
            if choose(newValue) {
                NotificationCenter.default.post(name: didChangeNotification, object: nil)
            }
        }
    }

    /// The person's choice: in force at once and saved into the open profile. False, and nothing saved, when it is
    /// the mode in force already. `preference` tells the app afterwards.
    @discardableResult
    static func choose(_ newMode: ThemePreference) -> Bool {
        guard newMode != mode else {
            return false
        }
        mode = newMode
        if var open = profile {
            open.document.mode = newMode
            profile = open
            open.save(open.document.json)
        }
        return true
    }

    /// The appearance of a profile as it opens, before its first screen. A profile that holds none yet shows what
    /// this phone showed before the appearance moved into the profile (`before`, the old keys of UserDefaults) and
    /// keeps it from now on. Tells nobody: the caller builds what opens in it.
    static func openProfile(stored: String?, before: ThemePreference, save: @escaping (String) -> Void) {
        let document: AppearanceDocument
        if let stored = stored, let read = AppearanceDocument(json: stored) {
            document = read
        } else {
            var made = AppearanceDocument()
            made.mode = before
            save(made.json)
            document = made
        }
        profile = (document, save)
        mode = UserDefaultsManager().launchThemePreference ?? document.mode
        KQFont.interfaceSize = document.text.interfaceSize
    }

    /// The profile closed: the sign-in follows the system again. Tells nobody, as openProfile.
    static func closeProfile() {
        profile = nil
        mode = UserDefaultsManager().launchThemePreference ?? .system
        KQFont.interfaceSize = 1
    }

    /// A profile made or imported on this phone starts with the defaults, not with what an older profile showed,
    /// and with the compact chat list (design/DESIGN.md, "density").
    static func startNewProfile(save: (String) -> Void) {
        var made = AppearanceDocument()
        made.density = .compact
        save(made.json)
    }

    /// KHANDAQ (task 16, stage 4): the chat list of the open profile; before a profile opens, Regular.
    static var density: ChatListDensity {
        return profile?.document.density ?? .regular
    }

    /// A choice of the chat list: saved into the open profile, then told, as a choice of the text settings is.
    static func chooseDensity(_ newDensity: ChatListDensity, announce: Bool = true) {
        guard var open = profile, newDensity != open.document.density else {
            return
        }
        open.document.density = newDensity
        profile = open
        open.save(open.document.json)
        if announce {
            NotificationCenter.default.post(name: textDidChangeNotification, object: nil)
        }
    }

    /// Whether the dark palette is in effect right now. Setting it makes an explicit choice, which is
    /// what the debug command and older call sites mean by it.
    static var isDarkMode: Bool {
        get {
            switch preference {
                case .system:
                    return systemIsDark
                case .light:
                    return false
                case .dark:
                    return true
            }
        }
        set {
            preference = newValue ? .dark : .light
        }
    }

    /// The phone's own appearance, independent of any style the app puts on its windows.
    static var systemIsDark: Bool {
        return UIScreen.main.traitCollection.userInterfaceStyle == .dark
    }

    /// The style for the app's windows: unspecified while following the system, so system-drawn
    /// controls and the trait-based design tokens switch together with the phone.
    static var windowInterfaceStyle: UIUserInterfaceStyle {
        switch preference {
            case .system:
                return .unspecified
            case .light:
                return .light
            case .dark:
                return .dark
        }
    }

    static func loadTheme() throws -> Theme {
        return try loadTheme(dark: isDarkMode)
    }

    /// The dark or the light theme, whichever is in effect.
    static func loadTheme(dark: Bool) throws -> Theme {
        let resource = dark ? "dark-theme" : "default-theme"
        guard let filepath = Bundle.main.path(forResource: resource, ofType: "yaml") else {
            throw ErrorTheme.cannotParseFile(resource)
        }

        let yamlString = try String(contentsOfFile: filepath, encoding: .utf8)
        return try Theme(yamlString: yamlString)
    }

    /// Loads the active theme, falling back to default-theme if dark-theme fails to parse.
    static func resolvedTheme() -> Theme {
        if let theme = try? loadTheme() {
            return theme
        }

        if isDarkMode,
           let filepath = Bundle.main.path(forResource: "default-theme", ofType: "yaml"),
           let yamlString = try? String(contentsOfFile: filepath, encoding: .utf8),
           let theme = try? Theme(yamlString: yamlString) {
            return theme
        }

        if let filepath = Bundle.main.path(forResource: "default-theme", ofType: "yaml"),
           let yamlString = try? String(contentsOfFile: filepath, encoding: .utf8),
           let theme = try? Theme(yamlString: yamlString) {
            return theme
        }

        return Theme.fallbackTheme(isDarkMode: isDarkMode)
    }

    /// KHANDAQ (task 18, I3): the default palette in the phone's own appearance, for the lock (DESIGN-spaces.md 7.1).
    static func systemTheme() -> Theme {
        if let theme = try? loadTheme(dark: systemIsDark) {
            return theme
        }
        return Theme.fallbackTheme(isDarkMode: systemIsDark)
    }

    static func applyUserInterfaceStyle(to window: UIWindow?) {
        ThemeChrome.applyWindowStyle(window, theme: resolvedTheme())
    }

    static var placeholderBackgroundColor: UIColor {
        return placeholderColor(.NormalBackground) { dark in dark ? UIColor(white: 0.11, alpha: 1) : .white }
    }

    static var placeholderSecondaryTextColor: UIColor {
        return placeholderColor(.EmptyScreenPlaceholderText) { dark in UIColor(white: dark ? 0.65 : 0.45, alpha: 1) }
    }

    /// KHANDAQ (inbox #108): a color of the placeholder shown while the app starts, in the palette of the traits it is
    /// drawn with, as its logo is: the window of a scene that has just connected has the appearance of the phone, or
    /// the style the app forces on it, while UIScreen.main may not have heard of the dark appearance yet, and a light
    /// plate then stood under the logo for the dark. `fallback` gives the color of the dark palette (true) or the
    /// light one when the theme has none.
    private static func placeholderColor(_ type: Theme.ColorType, fallback: (Bool) -> UIColor) -> UIColor {
        let lightColor = (try? loadTheme(dark: false).colorForType(type)) ?? fallback(false)
        let darkColor = (try? loadTheme(dark: true).colorForType(type)) ?? fallback(true)
        return UIColor { traits in
            return traits.userInterfaceStyle == .dark ? darkColor : lightColor
        }
    }
}

extension ThemeAppearance {
    /// openProfile with the profile's ProfileSettings and this phone's old keys.
    static func openProfile(_ objects: OCTSubmanagerObjects) {
        openProfile(stored: objects.getProfileSettings().appearance,
                    before: UserDefaultsManager().themePreference,
                    save: saving(into: objects))
    }

    static func startNewProfile(_ objects: OCTSubmanagerObjects) {
        startNewProfile(save: saving(into: objects))
    }

    private static func saving(into objects: OCTSubmanagerObjects) -> (String) -> Void {
        return { [weak objects] json in
            guard let objects = objects else {
                return
            }
            let settings = objects.getProfileSettings()
            settings.appearance = json
            objects.saveProfileSettings(settings)
        }
    }
}

/// An invisible view that lives in the main window and reports when the phone switches between
/// light and dark. Only trait changes reach it, so it costs nothing while nothing changes.
final class ThemeSystemAppearanceWatcher: UIView {
    var onChange: (() -> Void)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isHidden = true
        isUserInteractionEnabled = false
        isAccessibilityElement = false
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        guard traitCollection.userInterfaceStyle != previousTraitCollection?.userInterfaceStyle else {
            return
        }
        onChange?()
    }
}
