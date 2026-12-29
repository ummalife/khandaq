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

    /// KHANDAQ (task 16, stage 2b): the theme chosen, `theme` of the document: an authored id or "custom"; anything
    /// else, or nothing, reads as Air (derive.resolve). Apply writes an authored id, and `custom` stays as it is, so
    /// "Your colours" finds it again. A value not known here is not written.
    var themeChoice: String {
        get {
            let theme = object["theme"] as? String
            return theme == "custom" ? "custom" : AppearanceDocument.authored(theme) ?? "air"
        }
        set {
            guard newValue == "custom" || KQPalette.themes.contains(newValue) else {
                return
            }
            if object["theme"] == nil || themeChoice != newValue {
                object["theme"] = newValue
            }
        }
    }

    /// KHANDAQ (task 16, stage 2b): the black form of the dark side, `black` of the document; only JSON's true is on.
    var black: Bool {
        get {
            return AppearanceDocument.isTrue(object["black"])
        }
        set {
            if object["black"] == nil || black != newValue {
                object["black"] = newValue
            }
        }
    }

    /// The keys of the document this version reads; Restore keeps every other key at the top as it is.
    static let knownKeys: Set<String> = ["format", "version", "mode", "theme", "black", "custom", "background", "chats",
                                         "density", "type"]

    /// What a profile made or imported on this phone starts with: the defaults, with the compact chat list
    /// (design/DESIGN.md, "density").
    static func newProfile() -> AppearanceDocument {
        var made = AppearanceDocument()
        made.density = .compact
        return made
    }

    /// KHANDAQ (task 16, stage 5): Apply of an imported look (design/DESIGN.md, "Export and import, in detail"): the
    /// look as a whole in place of this document's (KQExchange.applyLook, the vectors "applies"); `chats`, every key
    /// this version does not know, density and type.interface the look leaves out and a wallpaper whose photo did not
    /// travel kept. `photo` is the picture that travelled, written under a new id with its samples.
    mutating func applyLook(_ look: KQLook, photo: (id: String, samples: [String])?) {
        object = KQExchange.applyLook(object, look, photo: photo)
    }

    /// KHANDAQ (task 16, stage 2b): Restore default appearance (design/DESIGN.md, "Restore, in detail"): the document of
    /// a new profile, with every key at its top that this version does not know, as it was.
    func restored() -> AppearanceDocument {
        var made = AppearanceDocument.newProfile()
        for (key, value) in object where !AppearanceDocument.knownKeys.contains(key) {
            made.object[key] = value
        }
        return made
    }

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

    /// KHANDAQ (task 56, APP-15, design/DESIGN.md "Colours of the whole app"): the person's bars and screens of the
    /// side in force with the system dark or not (derive.resolve_app, its vectors "app"), read from `custom` as
    /// `theme` reads the other seeds; nil for an authored theme. The palette in force reads them the same way
    /// (coloursInForce).
    func appSeeds(systemDark: Bool) -> [String: String]? {
        let drawn = theme(systemDark: systemDark)
        guard drawn.theme == "custom" else {
            return nil
        }
        return AppearanceDocument.appSeeds(object["custom"] as? [String: Any] ?? [:],
                                           side: drawn.variant == "light" ? "light" : "dark")
    }

    /// The bars and screens of a side of `custom` (the black side takes the dark ones): the side's own object, else
    /// the seeds at the top; each a #rrggbb, in lower case.
    private static func appSeeds(_ custom: [String: Any], side: String) -> [String: String] {
        let seeds = custom[side] as? [String: Any] ?? custom
        var out = [String: String]()
        for seed in KQAppSeed.allCases {
            if let value = seeds[seed.rawValue] as? String, isColour(value) {
                out[seed.rawValue] = value.lowercased()
            }
        }
        return out
    }

    /// KHANDAQ (task 16, stage 2b, part 3): the person's colours as stored, each side read as derive.resolve reads the
    /// side drawn: the base an authored id, else Air; a side's seeds its own object, else the seeds at the top of
    /// `custom`; a colour only as #rrggbb.
    var colours: AppearanceColours {
        return readColours(app: false)
    }

    /// KHANDAQ (task 56, APP-15 level 2a, design/DESIGN.md "Colours of the whole app"): the colours the palette in
    /// force draws: those of `colours`, each side with the person's bars and screens of that side, read as its other
    /// seeds. Your colours reads `colours` (its level 3).
    var coloursInForce: AppearanceColours {
        return readColours(app: true)
    }

    private func readColours(app: Bool) -> AppearanceColours {
        let custom = object["custom"] as? [String: Any] ?? [:]
        let base = AppearanceDocument.authored(custom["base"] as? String) ?? "air"
        let side = { (name: String) in KQSeeds(document: custom[name] as? [String: Any] ?? custom, app: app) }
        return AppearanceColours(base: base, light: side("light"), dark: side("dark"))
    }

    /// KHANDAQ (task 16, stage 2b, part 3): Apply of Your colours (design/DESIGN.md, "What Apply keeps"): `theme` custom,
    /// and `custom` with its base and both sides, each with only the seeds chosen. The seeds at the top of `custom` go;
    /// a key that is no seed, at the top or in a side, stays as a newer version wrote it. A person's bars and screens
    /// (task 56), which Your colours does not show yet, stay on each side as they hold there: those at the top of
    /// `custom`, which hold for both sides, go to both (as Android's AppearanceDocument.setCustom of APP-15 level 3).
    mutating func setColours(_ colours: AppearanceColours) {
        var custom = object["custom"] as? [String: Any] ?? [:]
        let kept = ["light": AppearanceDocument.appSeeds(custom, side: "light"),
                    "dark": AppearanceDocument.appSeeds(custom, side: "dark")]
        for seed in AppearanceDocument.customSeeds + KQAppSeed.allCases.map({ $0.rawValue }) {
            custom.removeValue(forKey: seed)
        }
        custom["base"] = KQPalette.themes.contains(colours.base) ? colours.base : "air"
        for (name, seeds) in [("light", colours.light), ("dark", colours.dark)] {
            var side = custom[name] as? [String: Any] ?? [:]
            for seed in KQSeed.allCases {
                side.removeValue(forKey: seed.rawValue)
            }
            for (key, value) in seeds.conversation.document {
                side[key] = value
            }
            for (key, value) in kept[name] ?? [:] {
                side[key] = value
            }
            custom[name] = side
        }
        object["custom"] = custom
        object["theme"] = "custom"
    }

    /// KHANDAQ (task 16, stage 3): the wallpaper of every chat, `background` of the document, as
    /// derive.read_background reads it: none when nothing is stored, a kind not known or a pattern not in the set.
    var background: KQBackground {
        return KQBackgrounds.read(object["background"])
    }

    /// KHANDAQ (task 16, stage 3): Apply of Chat wallpaper (design/DESIGN.md, "Chat backgrounds"): `background` with
    /// only the fields of its kind; a key of the entry this version does not know stays as a newer version wrote it
    /// (derive.write_background); `chats` stays as it is.
    mutating func setBackground(_ background: KQBackground) {
        object = KQBackgrounds.writeBackground(object, background.fields)
    }

    /// KHANDAQ (task 16, stage 3, part 2): the wallpaper under a chat's conversation (derive.resolve_background): the
    /// chat's own entry in `chats`, else the wallpaper of every chat; with no key, the wallpaper of every chat.
    func background(forChat chat: String?) -> KQBackground {
        return KQBackgrounds.resolve(object, chat: chat).background
    }

    /// Whether the chat has an entry of its own in `chats`.
    func hasOwnBackground(chat: String?) -> Bool {
        return KQBackgrounds.hasOwnEntry(object, chat: chat)
    }

    /// KHANDAQ (task 16, stage 3, part 2): Apply of a chat's Wallpaper: its entry in `chats` under the key in upper case,
    /// any other spelling gone, the keys of the entry this version does not know kept (derive.write_chat_background).
    mutating func setChatBackground(_ background: KQBackground, chat: String) {
        object = KQBackgrounds.writeChatBackground(object, chat: chat, background.fields)
    }

    /// KHANDAQ (task 16, stage 3, part 2): Reset for this chat, and a chat that goes: every spelling of the key leaves
    /// `chats` (derive.reset_chat_background). False when the chat had no entry: nothing changed.
    @discardableResult
    mutating func resetChatBackground(chat: String) -> Bool {
        let written = KQBackgrounds.resetChatBackground(object, chat: chat)
        guard NSDictionary(dictionary: written) != NSDictionary(dictionary: object) else {
            return false
        }
        object = written
        return true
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

/// KHANDAQ (task 16, stage 2b, part 3): a person's colours of both sides over an authored theme (design/DESIGN.md,
/// "Your colours"): what the screen of Your colours edits and Apply writes.
struct AppearanceColours: Equatable {
    /// The authored theme they lie on.
    var base: String
    var light: KQSeeds
    /// The dark side's, which the black side takes too.
    var dark: KQSeeds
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

    /// KHANDAQ (task 16, stage 2b): the theme looked at in Settings > Appearance before Apply, in memory only (nothing
    /// is written until Apply); nil when there is no preview.
    private(set) static var previewTheme: String?

    /// The authored theme the open profile draws (the base of the person's colours for "custom"); Air before one
    /// opens.
    static var theme: String {
        return profile?.document.theme(systemDark: false).base ?? "air"
    }

    /// The theme on the screen: the one previewed, else the theme in force.
    static var shownTheme: String {
        return previewTheme ?? theme
    }

    /// KHANDAQ (task 16, stage 2b, part 3): whether the open profile draws a person's colours (`theme` custom).
    static var isCustom: Bool {
        return profile?.document.themeChoice == "custom"
    }

    /// The card with the ring: the theme previewed, else the theme in force; none while a person's colours are in
    /// force (design/DESIGN.md, "Your colours").
    static var markedTheme: String? {
        return previewTheme ?? (isCustom ? nil : theme)
    }

    /// The palette of the person's colours last derived, kept so a preview, Cancel or black derives them only when
    /// they or black changed; their bars and screens among them (task 56).
    private static var customInForce: (colours: AppearanceColours, black: Bool, palette: KQPalette)?

    /// KHANDAQ (task 18, I9): another space opens: the palette derived from the closed one's colours is not kept.
    static func forgetCustomPalette() {
        customInForce = nil
    }

    /// Whether the open profile draws its dark side black.
    static var black: Bool {
        return profile?.document.black ?? false
    }

    /// The palette of the theme on the screen with the profile's black; Air before a profile opens (design/DESIGN.md,
    /// "Before a profile is open").
    private static func shownPalette() -> KQPalette {
        guard let document = profile?.document else {
            return KQPalette(theme: "air", black: false)
        }
        // KHANDAQ (task 16, stage 2b, part 3): a person's colours, each side derived over the base once per choice;
        // with their bars and screens (task 56, APP-15 level 2a).
        if previewTheme == nil, document.themeChoice == "custom" {
            let colours = document.coloursInForce
            if let made = customInForce, made.colours == colours, made.black == black {
                return made.palette
            }
            let palette = KQPalette(base: colours.base, black: black, light: colours.light, dark: colours.dark)
            customInForce = (colours, black, palette)
            return palette
        }
        return KQPalette(theme: shownTheme, black: black)
    }

    /// A tap on a card of Settings > Appearance: the theme drawn on the whole app, written nowhere; the card of the
    /// theme in force cancels the preview. False when nothing changes. `announce` makes the app again in it
    /// (AppCoordinator); the tests choose without it. While a person's colours are in force no card is: the card of
    /// their base previews the authored theme.
    @discardableResult
    static func preview(_ theme: String, announce: Bool = true) -> Bool {
        guard profile != nil, KQPalette.themes.contains(theme), theme != markedTheme else {
            return false
        }
        previewTheme = theme == self.theme && !isCustom ? nil : theme
        KQPalette.current = shownPalette()
        if announce {
            NotificationCenter.default.post(name: didChangeNotification, object: nil)
        }
        return true
    }

    /// Cancel, Back, leaving Appearance or the app going to the background: the theme in force again. False when no
    /// preview was open.
    @discardableResult
    static func cancelPreview(announce: Bool = true) -> Bool {
        guard previewTheme != nil else {
            return false
        }
        previewTheme = nil
        KQPalette.current = shownPalette()
        if announce {
            NotificationCenter.default.post(name: didChangeNotification, object: nil)
        }
        return true
    }

    /// Apply: the theme previewed written into the open profile and in force; the app is drawn in it already.
    @discardableResult
    static func applyPreview(announce: Bool = true) -> Bool {
        guard var open = profile, let chosen = previewTheme else {
            return false
        }
        open.document.themeChoice = chosen
        profile = open
        previewTheme = nil
        open.save(open.document.json)
        KQPalette.current = shownPalette()
        if announce {
            NotificationCenter.default.post(name: didChangeNotification, object: nil)
        }
        return true
    }

    /// KHANDAQ (task 16, stage 2b, part 3): Apply of Your colours: written into the open profile as `theme` custom
    /// (AppearanceDocument.setColours) and in force at once; a preview closes. `announce` makes the app again in them.
    @discardableResult
    static func applyColours(_ colours: AppearanceColours, announce: Bool = true) -> Bool {
        guard var open = profile else {
            return false
        }
        previewTheme = nil
        open.document.setColours(colours)
        profile = open
        open.save(open.document.json)
        KQPalette.current = shownPalette()
        if announce {
            NotificationCenter.default.post(name: didChangeNotification, object: nil)
        }
        return true
    }

    /// KHANDAQ (task 16, stage 3): a new wallpaper of every chat applied: the app is made again under the cross-fade
    /// (AppCoordinator), so every conversation and the corners of its pictures stand on it.
    static let wallpaperDidChangeNotification = Notification.Name("KhandaqChatWallpaperDidChange")

    /// KHANDAQ (task 16, stage 3): the wallpaper of every chat of the open profile; none before one opens.
    static var background: KQBackground {
        return profile?.document.background ?? .none
    }

    /// KHANDAQ (task 16, stage 3): Apply of Chat wallpaper: written into the open profile as `background`
    /// (AppearanceDocument.setBackground); `announce` makes the app again on it.
    @discardableResult
    static func applyBackground(_ background: KQBackground, announce: Bool = true) -> Bool {
        guard var open = profile else {
            return false
        }
        open.document.setBackground(background)
        profile = open
        open.save(open.document.json)
        if announce {
            NotificationCenter.default.post(name: wallpaperDidChangeNotification, object: nil)
        }
        return true
    }

    /// KHANDAQ (task 16, stage 3, part 2): a chat's own wallpaper was applied or reset, or went with its chat: the
    /// conversations of that chat draw it at once, without making the app again (ChatWallpaperView), and its dossier's
    /// row says it. The chat's key, in upper case, is in the user info under `chatKeyInfo`.
    static let chatWallpaperDidChangeNotification = Notification.Name("KhandaqChatOwnWallpaperDidChange")
    static let chatKeyInfo = "chat"

    /// KHANDAQ (task 16, stage 3, part 2): what a chat's conversation draws in the open profile: its own entry, else
    /// the wallpaper of every chat; none before a profile opens.
    static func background(forChat chat: String?) -> KQBackground {
        return profile?.document.background(forChat: chat) ?? .none
    }

    /// KHANDAQ (task 16, stage 3, part 3): the entry as stored that a chat draws: its own (the spelling in upper case
    /// first), else the wallpaper of every chat; what a photo's kept samples are read from.
    static func storedEntry(forChat chat: String?) -> Any? {
        guard let object = profile?.document.object else {
            return nil
        }
        if let key = chat?.uppercased(), !key.isEmpty, let chats = object["chats"] as? [String: Any] {
            let spellings = chats.keys.filter { $0.uppercased() == key }
                .sorted { ($0 == key ? 0 : 1, $0) < ($1 == key ? 0 : 1, $1) }
            for name in spellings where chats[name] is [String: Any] {
                return chats[name]
            }
        }
        return object["background"]
    }

    /// KHANDAQ (task 16, stage 3, part 3): what draws (KQPhotos.drawn): as background(forChat:), with a photo whose
    /// file is not in the profile's folder drawn as none in its scope; its entry stays as written.
    static func drawnBackground(forChat chat: String?) -> KQBackground {
        guard let document = profile?.document else {
            return .none
        }
        return KQPhotos.drawn(document.object, chat: chat, photos: ChatWallpaperPhotos.presentIds()).background
    }

    /// Whether the chat has a wallpaper of its own in the open profile.
    static func hasOwnBackground(chat: String?) -> Bool {
        return profile?.document.hasOwnBackground(chat: chat) ?? false
    }

    /// KHANDAQ (task 16, stage 3, part 2): Apply on a chat's Wallpaper: its entry written into the open profile
    /// (AppearanceDocument.setChatBackground), and that chat's conversations told. False with no profile open or no key.
    @discardableResult
    static func applyChatBackground(_ background: KQBackground, chat: String) -> Bool {
        guard var open = profile, !chat.isEmpty else {
            return false
        }
        open.document.setChatBackground(background, chat: chat)
        profile = open
        open.save(open.document.json)
        tellChatWallpaper(chat)
        return true
    }

    /// KHANDAQ (task 16, stage 3, part 2): Reset for this chat, and a chat that goes (a contact removed, a group deleted
    /// or left): its entry leaves the open profile, and its conversations draw the wallpaper of every chat. False when
    /// it had none: nothing is written.
    @discardableResult
    static func resetChatBackground(chat: String?) -> Bool {
        guard var open = profile, let chat = chat, !chat.isEmpty, open.document.resetChatBackground(chat: chat) else {
            return false
        }
        profile = open
        open.save(open.document.json)
        tellChatWallpaper(chat)
        return true
    }

    private static func tellChatWallpaper(_ chat: String) {
        NotificationCenter.default.post(name: chatWallpaperDidChangeNotification, object: nil,
                                        userInfo: [chatKeyInfo: chat.uppercased()])
    }

    /// What Your colours opens with: the base in force (the theme's, or the base of `custom`) and the colours stored
    /// when their base is that theme; otherwise none (design/DESIGN.md, "The rules of the screen").
    static func coloursToEdit() -> AppearanceColours {
        let base = theme
        guard let stored = profile?.document.colours, stored.base == base else {
            return AppearanceColours(base: base, light: KQSeeds(), dark: KQSeeds())
        }
        return stored
    }

    /// Black background in the dark theme: saved into the open profile and in force at once, as the mode is; a
    /// preview stays open.
    static func chooseBlack(_ on: Bool, announce: Bool = true) {
        guard var open = profile, open.document.black != on else {
            return
        }
        open.document.black = on
        profile = open
        open.save(open.document.json)
        KQPalette.current = shownPalette()
        if announce {
            NotificationCenter.default.post(name: didChangeNotification, object: nil)
        }
    }

    /// Restore default appearance: the open profile's document as a new profile's, with the keys this version does
    /// not know kept (AppearanceDocument.restored); the preview closed, then the app made again in it.
    static func restore(announce: Bool = true) {
        guard var open = profile else {
            return
        }
        previewTheme = nil
        open.document = open.document.restored()
        profile = open
        open.save(open.document.json)
        mode = UserDefaultsManager().launchThemePreference ?? open.document.mode
        KQFont.interfaceSize = open.document.text.interfaceSize
        KQPalette.current = shownPalette()
        if announce {
            NotificationCenter.default.post(name: textDidChangeNotification, object: nil)
        }
    }

    /// KHANDAQ (task 16, stage 5): whether a profile is open; a screen of the import does nothing once it is gone.
    static var isProfileOpen: Bool {
        return profile != nil
    }

    /// KHANDAQ (task 16, stage 5): the open profile's document as stored, what Export reads its look from; nil while
    /// none is open.
    static var storedDocument: [String: Any]? {
        return profile?.document.object
    }

    /// KHANDAQ (task 16, stage 5): Apply of an imported look: written into the open profile as a whole
    /// (AppearanceDocument.applyLook) and the sweep after it, which removes a photo it replaced; the mode, the
    /// interface size and the palette in force from it, a preview closed; `announce` makes the app again in it, as
    /// Restore does. False with no profile open: nothing is written.
    @discardableResult
    static func applyLook(_ look: KQLook, photo: (id: String, samples: [String])? = nil, announce: Bool = true) -> Bool {
        guard var open = profile else {
            return false
        }
        previewTheme = nil
        open.document.applyLook(look, photo: photo)
        profile = open
        open.save(open.document.json)
        mode = UserDefaultsManager().launchThemePreference ?? open.document.mode
        KQFont.interfaceSize = open.document.text.interfaceSize
        KQPalette.current = shownPalette()
        if announce {
            NotificationCenter.default.post(name: textDidChangeNotification, object: nil)
        }
        return true
    }

    /// The text settings or the chat list changed: the interface is made again (AppCoordinator).
    static let textDidChangeNotification = Notification.Name("KhandaqAppearanceTextDidChange")

    /// KHANDAQ (task 16, stage 5): the text settings a picture of another look is drawn in (the import's preview), for as
    /// long as it is drawn on the main thread; nil otherwise.
    private static var drawnText: AppearanceText?

    /// `draw` with the text settings `text` in force, and the interface size of them, then those of the profile
    /// again, as a theme card draws in its palette.
    static func drawing<Result>(text: AppearanceText, _ draw: () -> Result) -> Result {
        let savedText = drawnText
        let savedInterface = KQFont.interfaceSize
        drawnText = text
        KQFont.interfaceSize = text.interfaceSize
        defer {
            drawnText = savedText
            KQFont.interfaceSize = savedInterface
        }
        return draw()
    }

    /// The text settings in force: the open profile's, the defaults before one opens.
    static var text: AppearanceText {
        return drawnText ?? profile?.document.text ?? AppearanceText()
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
    ///
    /// KHANDAQ (task 16, stage 3, part 3): `wallpapers` is the folder of the profile's photos; every write of the
    /// document is followed by the sweep of that folder, and so is the opening (design/DESIGN.md, "The sweep").
    static func openProfile(stored: String?, before: ThemePreference, wallpapers: URL? = nil,
                            save: @escaping (String) -> Void) {
        let document: AppearanceDocument
        if let stored = stored, let read = AppearanceDocument(json: stored) {
            document = read
        } else {
            var made = AppearanceDocument()
            made.mode = before
            save(made.json)
            document = made
        }
        ChatWallpaperPhotos.folder = wallpapers
        let sweeping: (String) -> Void = { json in
            save(json)
            if let written = AppearanceDocument(json: json) {
                ChatWallpaperPhotos.sweep(written.object, in: wallpapers)
            }
        }
        profile = (document, sweeping)
        ChatWallpaperPhotos.sweep(document.object, in: wallpapers)
        mode = UserDefaultsManager().launchThemePreference ?? document.mode
        KQFont.interfaceSize = document.text.interfaceSize
        // KHANDAQ (task 16, stage 2b): and its theme, before its first screen.
        previewTheme = nil
        KQPalette.current = shownPalette()
    }

    /// KHANDAQ (task 16, stage 3, part 3): the sweep of the open profile's folder against its document as it stands,
    /// for a photo whose write was dropped (Cancel, the screen gone) after its file landed.
    static func sweepPhotos() {
        guard let document = profile?.document else {
            return
        }
        ChatWallpaperPhotos.sweep(document.object, in: ChatWallpaperPhotos.folder)
    }

    /// The profile closed: the sign-in follows the system again. Tells nobody, as openProfile.
    static func closeProfile() {
        profile = nil
        ChatWallpaperPhotos.folder = nil
        mode = UserDefaultsManager().launchThemePreference ?? .system
        KQFont.interfaceSize = 1
        previewTheme = nil
        KQPalette.current = shownPalette()
    }

    /// A profile made or imported on this phone starts with the defaults, not with what an older profile showed,
    /// and with the compact chat list (design/DESIGN.md, "density").
    static func startNewProfile(save: (String) -> Void) {
        save(AppearanceDocument.newProfile().json)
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

    /// The dark or the light side of the palette in force, for the roles of the screens before Air. KHANDAQ (task
    /// 16, stage 2b): from KQPalette.current, no longer the yaml of Air, so they follow the theme as KQColor does.
    static func loadTheme(dark: Bool) throws -> Theme {
        return Theme(palette: KQPalette.current, dark: dark)
    }

    /// The roles of the theme in force on the side in effect.
    static func resolvedTheme() -> Theme {
        return Theme(palette: KQPalette.current, dark: isDarkMode)
    }

    /// KHANDAQ (task 18, I3): the default palette in the phone's own appearance, for the lock (DESIGN-spaces.md 7.1):
    /// Air, whatever the profile's theme.
    static func systemTheme() -> Theme {
        return Theme(palette: KQPalette(theme: "air", black: false), dark: systemIsDark)
    }

    static func applyUserInterfaceStyle(to window: UIWindow?) {
        ThemeChrome.applyWindowStyle(window, theme: resolvedTheme())
    }

    static var placeholderBackgroundColor: UIColor {
        return placeholderColor(.NormalBackground)
    }

    /// KHANDAQ (launch, 18.12.2026): the ground of the launch screen and of the placeholder after it, the kit's bg
    /// of the default palette (Air) in the traits it is drawn with, as LaunchBackground is in the catalog. A
    /// profile's own colours do not reach it: it is the cover of the lock too (DESIGN-spaces.md 7.1).
    static var launchBackgroundColor: UIColor {
        let air = KQPalette(theme: "air", black: false)
        let light = KQColor.rgba(air.value(.bg, dark: false))
        let dark = KQColor.rgba(air.value(.bg, dark: true))
        return UIColor { traits in
            return traits.userInterfaceStyle == .dark ? dark : light
        }
    }

    /// KHANDAQ (inbox #108): a color of the placeholder shown while the app starts, in the palette of the traits it is
    /// drawn with, as its logo is: the window of a scene that has just connected has the appearance of the phone, or
    /// the style the app forces on it, while UIScreen.main may not have heard of the dark appearance yet, and a light
    /// plate then stood under the logo for the dark.
    private static func placeholderColor(_ type: Theme.ColorType) -> UIColor {
        // Before a profile opens: Air (design/DESIGN.md, "Before a profile is open").
        let air = KQPalette(theme: "air", black: false)
        let lightColor = Theme(palette: air, dark: false).colorForType(type)
        let darkColor = Theme(palette: air, dark: true).colorForType(type)
        return UIColor { traits in
            return traits.userInterfaceStyle == .dark ? darkColor : lightColor
        }
    }
}

extension ThemeAppearance {
    /// openProfile with the profile's ProfileSettings and this phone's old keys; `profileFolder` the profile's own
    /// folder, which holds `wallpapers` (task 16, stage 3, part 3).
    static func openProfile(_ objects: OCTSubmanagerObjects, profileFolder: String? = nil) {
        openProfile(stored: objects.getProfileSettings().appearance,
                    before: UserDefaultsManager().themePreference,
                    wallpapers: profileFolder.map { URL(fileURLWithPath: $0, isDirectory: true)
                        .appendingPathComponent("wallpapers", isDirectory: true) },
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
