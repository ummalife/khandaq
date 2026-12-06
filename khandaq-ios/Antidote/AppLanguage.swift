// KHANDAQ (#248): in-app language switching.
//
// iOS normally only lets the user change an app's language from the system Settings app. Khandaq
// ships four languages and the picker has to live inside the app, next to the theme switch, so we
// resolve the bundle ourselves: the chosen language is stored, Bundle.main is swizzled to read from
// that language's .lproj, and Arabic additionally forces a right-to-left layout.

import Foundation
import UIKit

@objc final class AppLanguage: NSObject {
    /// Languages we actually ship translations for. Order is the order shown in the picker.
    @objc static let supportedCodes = ["en", "ru", "ar", "zh"]

    /// Name of each language written in that language — nobody looking for their own language
    /// recognises it spelled in someone else's.
    @objc static let nativeNames = ["English", "Русский", "العربية", "中文"]

    static let storageKey = "khandaq_app_language"

    /// The key of the system's list of languages; the app's own value of it overrides the phone's.
    static let systemLanguagesKey = "AppleLanguages"

    /// The language in effect: the user's pick, or the phone's language when we speak it, English
    /// otherwise (matching the Android side).
    @objc static var current: String {
        if let saved = UserDefaults.standard.string(forKey: storageKey), supportedCodes.contains(saved) {
            return saved
        }
        return systemPreferred()
    }

    /// KHANDAQ (task 19C, SET-07): true while no language is picked in the app, so it follows the phone, as on Android
    /// and the desktop: a new install, and a person who picked "Match system".
    static var followsSystem: Bool {
        guard let saved = UserDefaults.standard.string(forKey: storageKey) else {
            return true
        }
        return !supportedCodes.contains(saved)
    }

    /// What the Language rows show: "Match system" while the app follows the phone, the language picked otherwise.
    static var choiceName: String {
        return followsSystem ? String(localized: "settings_language_system") : nativeName(for: current)
    }

    @objc static func nativeName(for code: String) -> String {
        guard let i = supportedCodes.firstIndex(of: code) else { return nativeNames[0] }
        return nativeNames[i]
    }

    @objc static var isRightToLeft: Bool {
        return current == "ar"
    }

    /// Locale for formatting what the user reads: dates ("Today", "Yesterday", month names), times, sizes and the
    /// plural forms in Localizable.stringsdict. Foundation takes them from the phone's locale and the
    /// process language — not ours when the language was picked in the app (until the next launch) or
    /// when the phone's language is one we don't ship. Keeps the phone's region. KHANDAQ (UX-1, CNT-10; DESIGN.md,
    /// Digits): its digits are those of the app's language (AppDigits), Arabic-Indic in Arabic whatever the region,
    /// 0 to 9 in the others; Western digits in Arabic before.
    static var locale: Locale {
        return locale(forLanguage: current, system: Locale.current)
    }

    static func locale(forLanguage language: String, system: Locale) -> Locale {
        let components = NSLocale.components(fromLocaleIdentifier: system.identifier)
        // The phone's own locale, with the settings of its owner, when it speaks the language in its digits. The
        // digits of an Arabic phone depend on its region and its settings: one that writes 0 to 9 gives way to
        // Arabic with its region and Arabic-Indic digits.
        if components[NSLocale.Key.languageCode.rawValue] == language,
           AppDigits.zero(of: system) == AppDigits.zero(forLanguage: language) {
            return system
        }
        var identifier = language
        if let region = components[NSLocale.Key.countryCode.rawValue] {
            identifier += "_" + region
        }
        // The phone's own settings stay (its calendar, its clock, the region of its formats); the digits are the
        // language's. Without them an Arabic phone set to the Gregorian calendar and to 0 to 9 wrote its dates in the
        // calendar of its region once the digits were Arabic-Indic.
        let named = [NSLocale.Key.languageCode, .countryCode, .scriptCode, .variantCode].map { $0.rawValue }
        var keywords = components.filter { !named.contains($0.key) && $0.key != numbersKeyword }.map { "\($0.key)=\($0.value)" }
        if language == "ar" {
            keywords.append(numbersKeyword + "=arab")
        }
        if !keywords.isEmpty {
            identifier += "@" + keywords.sorted().joined(separator: ";")
        }
        return Locale(identifier: identifier)
    }

    /// The keyword of a locale identifier that names its digits.
    private static let numbersKeyword = "numbers"

    /// Nearest shipped language for the phone's preferred languages, English if none match. The list is read from the
    /// defaults rather than Locale.preferredLanguages, which keeps the list the process started with: after
    /// "Match system" the app's own list is gone and the phone's is there.
    private static func systemPreferred() -> String {
        let preferred = UserDefaults.standard.stringArray(forKey: systemLanguagesKey) ?? Locale.preferredLanguages
        for tag in preferred {
            let base = tag.split(separator: "-").first.map(String.init) ?? tag
            if supportedCodes.contains(base) {
                return base
            }
        }
        return "en"
    }

    /// Call once, before any UI is built.
    @objc static func applyAtLaunch() {
        apply(current)
    }

    /// Store the pick and make it take effect immediately.
    @objc static func set(_ code: String) {
        guard supportedCodes.contains(code) else { return }
        UserDefaults.standard.set(code, forKey: storageKey)
        // Keep the system list in sync too, so anything reading it directly (and the next cold
        // start, before our swizzle installs) agrees with us.
        UserDefaults.standard.set([code], forKey: systemLanguagesKey)
        UserDefaults.standard.synchronize()
        apply(code)
    }

    /// KHANDAQ (task 19C, SET-07): forget the pick, and the app's own list of languages with it, so the app speaks
    /// the phone's language from now on and follows it when it changes; in effect at once.
    static func followSystem() {
        UserDefaults.standard.removeObject(forKey: storageKey)
        UserDefaults.standard.removeObject(forKey: systemLanguagesKey)
        UserDefaults.standard.synchronize()
        apply(current)
    }

    private static func apply(_ code: String) {
        let path = Bundle.main.path(forResource: code, ofType: "lproj")
            ?? Bundle.main.path(forResource: "en", ofType: "lproj")
        Bundle.setLanguageBundle(path.flatMap(Bundle.init(path:)))
        // The share extension speaks it too (stage 5).
        ShareInboxStorage.appLanguage = code
        // And the push extension, which reads it, with the preview setting, from the Keychain (0.2.64).
        PushPreviewStore.mirror(showContent: UserDefaultsManager().showNotificationPreview, language: code)
        // KHANDAQ (task 27): and Hide emoji of living beings, for the words of a preview.
        PushPreviewStore.mirror(hidesLivingBeings: UserDefaultsManager().hideLivingEmoji)

        // The search bar's Cancel is UIKit's own string, which follows the language the app was
        // launched in. The appearance proxy reaches the bar button item of every search bar built from
        // here on, and a language switch rebuilds the session, so its search bars come up new.
        UIBarButtonItem.appearance(whenContainedInInstancesOf: [UISearchBar.self]).title = String(localized: "alert_cancel")

        let direction: UISemanticContentAttribute = (code == "ar") ? .forceRightToLeft : .forceLeftToRight
        UIView.appearance().semanticContentAttribute = direction
        UINavigationBar.appearance().semanticContentAttribute = direction
        UITableView.appearance().semanticContentAttribute = direction
        UICollectionView.appearance().semanticContentAttribute = direction
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            scene.windows.forEach { applyDirection(to: $0) }
        }
    }

    /// KHANDAQ (redesign stage 5): the views follow the in-app language through
    /// `semanticContentAttribute`, but UIKit draws its own arrows (the back chevron of the navigation
    /// bar, the "backward" symbols) by the trait direction, which comes from the language the process
    /// was started in. Arabic picked in the app on an English iPhone (until the next launch, which
    /// starts in Arabic) put the back button on the right with its chevron pointing left, and English
    /// on an Arabic iPhone the reverse. Each window is told the direction of the in-app language, so
    /// the two agree. iOS 17 and later; an earlier system keeps the process direction until the next
    /// launch.
    static func applyDirection(to window: UIWindow?) {
        guard let window = window else {
            return
        }
        if #available(iOS 17.0, *) {
            window.traitOverrides.layoutDirection = isRightToLeft ? .rightToLeft : .leftToRight
        }
    }
}

/// KHANDAQ (UX-1, CNT-10; design/DESIGN.md, Digits): the digits of the app's language for what the app itself writes:
/// times, dates, lengths, counts and sizes; Arabic-Indic in Arabic and 0 to 9 in the other languages Khandaq ships.
/// Never for what people wrote, a name, a link, a key, an ID or a code, a version, coordinates, a field that takes a
/// number, or what is copied, exported or logged. The one place that knows the digits: String(localized:) writes
/// its numbers through it, AppLanguage.locale has them, and a number the app writes by itself goes through
/// `number(_:)` or `local(_:)`.
enum AppDigits {
    static let latinZero: Unicode.Scalar = "0"
    static let arabicIndicZero: Unicode.Scalar = "\u{0660}"
    static let extendedArabicIndicZero: Unicode.Scalar = "\u{06F0}"

    /// The zero of the digits `language` writes.
    static func zero(forLanguage language: String) -> Unicode.Scalar {
        return language == "ar" ? arabicIndicZero : latinZero
    }

    /// The zero of the digits `locale` formats numbers with; kept by the locale's identifier, as AppLanguage.locale
    /// asks for it with every plural.
    static func zero(of locale: Locale) -> Unicode.Scalar {
        zeroLock.lock()
        defer {
            zeroLock.unlock()
        }
        if let known = zeros[locale.identifier] {
            return known
        }
        let formatter = NumberFormatter()
        formatter.locale = locale
        let written = formatter.string(from: NSNumber(value: 0)) ?? "0"
        let zero = written.unicodeScalars.first(where: { digitValue(of: $0) != nil }) ?? latinZero
        zeros[locale.identifier] = zero
        return zero
    }

    private static let zeroLock = NSLock()
    private static var zeros: [String: Unicode.Scalar] = [:]

    /// `text` with each digit, 0 to 9, Arabic-Indic or Extended Arabic-Indic, written in the digits of `language`:
    /// "18:05" is "١٨:٠٥" in Arabic, and 0 to 9 again after a switch to another language.
    static func local(_ text: String, language: String = AppLanguage.current) -> String {
        let target = zero(forLanguage: language)
        var scalars = String.UnicodeScalarView()
        var changed = false
        for scalar in text.unicodeScalars {
            if let value = digitValue(of: scalar), let wanted = Unicode.Scalar(target.value + value), wanted != scalar {
                scalars.append(wanted)
                changed = true
            }
            else {
                scalars.append(scalar)
            }
        }
        return changed ? String(scalars) : text
    }

    /// A count in the digits of the app's language, with no separator of thousands: "6", "٦".
    static func number(_ value: Int, language: String = AppLanguage.current) -> String {
        return local(String(value), language: language)
    }

    /// The count `number(_:language:)` wrote, in whichever digits; nil for anything else ("99+").
    static func integer(_ text: String?) -> Int? {
        return text.flatMap { Int(local($0, language: "en")) }
    }

    /// The value of a digit of the three systems `local(_:language:)` writes, nil for anything else.
    static func digitValue(of scalar: Unicode.Scalar) -> UInt32? {
        for zero in [latinZero, arabicIndicZero, extendedArabicIndicZero] where scalar.value >= zero.value
            && scalar.value <= zero.value + 9 {
            return scalar.value - zero.value
        }
        return nil
    }

    /// A text from `format` and `arguments` in the words of the app (String(localized:)), its numbers in the digits
    /// of `language`: the numbers of the arguments and the digits the words hold ("24", "%d:00"), while what
    /// comes as text (a name, a key, an ID, another of our texts) stays as it is.
    static func format(_ format: String, locale: Locale?, arguments: [CVarArg],
                       language: String = AppLanguage.current) -> String {
        guard zero(forLanguage: language) != latinZero else {
            return String(format: format, locale: locale, arguments: arguments)
        }
        // A text argument goes in as a mark of the private use area, which has no digit, and comes back after.
        var texts: [String] = []
        let marked: [CVarArg] = arguments.map { argument -> CVarArg in
            guard let text = argument as? String, let mark = Unicode.Scalar(textMarkBase + UInt32(texts.count)) else {
                return argument
            }
            texts.append(text)
            return String(Character(mark)) as NSString
        }
        let written = local(String(format: format, locale: locale, arguments: marked), language: language)
        guard !texts.isEmpty else {
            return written
        }
        var result = ""
        for scalar in written.unicodeScalars {
            if scalar.value >= textMarkBase, scalar.value < textMarkBase + UInt32(texts.count) {
                result += texts[Int(scalar.value - textMarkBase)]
            }
            else {
                result.unicodeScalars.append(scalar)
            }
        }
        return result
    }

    /// The first scalar of the Supplementary Private Use Area-A: no text of ours holds one, and a text argument is
    /// out of the text while it is written.
    private static let textMarkBase: UInt32 = 0xF0000
}

private var languageBundleKey: UInt8 = 0

extension Bundle {
    /// Swap Bundle.main's localization lookup for the chosen language. Swizzled once; after that
    /// every NSLocalizedString / String(localized:) in the app resolves through the stored bundle.
    static func setLanguageBundle(_ bundle: Bundle?) {
        struct Once { static var done = false }
        if !Once.done {
            Once.done = true
            object_setClass(Bundle.main, KhandaqLanguageBundle.self)
        }
        objc_setAssociatedObject(Bundle.main, &languageBundleKey, bundle, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
    }
}

private final class KhandaqLanguageBundle: Bundle, @unchecked Sendable {
    override func localizedString(forKey key: String, value: String?, table tableName: String?) -> String {
        guard let bundle = objc_getAssociatedObject(self, &languageBundleKey) as? Bundle else {
            return super.localizedString(forKey: key, value: value, table: tableName)
        }
        return bundle.localizedString(forKey: key, value: value, table: tableName)
    }
}
