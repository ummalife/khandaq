// KHANDAQ (#248): in-app language switching.
//
// iOS normally only lets the user change an app's language from the system Settings app. Khandaq
// ships the languages of AppLanguageList.offered (task 25: generated from tools/app-languages/offered.json) and the
// picker has to live inside the app, next to the theme switch, so we
// resolve the bundle ourselves: the chosen language is stored, Bundle.main is swizzled to read from
// that language's .lproj (English for a key it lacks), and a language written right to left forces a right-to-left
// layout.

import Foundation
import UIKit

@objc final class AppLanguage: NSObject {
    /// Languages we actually ship translations for. Order is the order shown in the picker. KHANDAQ (task 25): the
    /// languages iOS offers (tools/app-languages/offered.json through the generated AppLanguageList), each listed only
    /// once the checker finds it whole; the bundle holds the .lproj of exactly these (scripts/copy-offered-languages.sh).
    @objc static let supportedCodes: [String] = AppLanguageList.offered

    /// Name of each language written in that language (languages.json "native"): nobody looking for their own language
    /// recognises it spelled in someone else's.
    @objc static let nativeNames: [String] = supportedCodes.map { nativeName(for: $0) }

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
    /// KHANDAQ (18.12.2026): the language the words speak (inEffect): a language passed at launch held `current`, and
    /// after Arabic was picked in a UI walk the row said English under Arabic words.
    static var choiceName: String {
        return followsSystem ? String(localized: "settings_language_system") : nativeName(for: inEffect)
    }

    /// The language the app's words speak: the one last applied, `current` before anything was. The two differ only
    /// while a language passed at launch (-khandaq_app_language, the UI walks) holds `current` after a pick.
    static var inEffect: String {
        return applied ?? current
    }

    /// The name of `code` in itself; English's for a code outside the set.
    @objc static func nativeName(for code: String) -> String {
        return AppLanguageList.nativeNames[code] ?? AppLanguageList.nativeNames[AppStrings.english] ?? "English"
    }

    @objc static var isRightToLeft: Bool {
        return isRightToLeft(current)
    }

    /// KHANDAQ (task 25): whether `code` is written right to left (ar, ur, fa, ps; pa-Arab, sd, ug since 09.12.2026), as
    /// the set says.
    static func isRightToLeft(_ code: String) -> Bool {
        return AppStrings.isRightToLeft(code)
    }

    /// The direction the views of `code` are laid out in.
    static func semanticContentAttribute(for code: String) -> UISemanticContentAttribute {
        return isRightToLeft(code) ? .forceRightToLeft : .forceLeftToRight
    }

    /// Locale for formatting what the user reads: dates ("Today", "Yesterday", month names), times, sizes and the
    /// plural forms in Localizable.stringsdict. Foundation takes them from the phone's locale and the
    /// process language, not ours when the language was picked in the app (until the next launch) or
    /// when the phone's language is one we don't ship. Keeps the phone's region. KHANDAQ (UX-1, CNT-10; DESIGN.md,
    /// Digits): its digits are those of the app's language (AppDigits), Arabic-Indic in Arabic whatever the region,
    /// Extended Arabic-Indic in Persian and Pashto, 0 to 9 in the others (task 25); Western digits in Arabic before.
    static var locale: Locale {
        return locale(forLanguage: current, system: Locale.current)
    }

    static func locale(forLanguage language: String, system: Locale) -> Locale {
        let components = NSLocale.components(fromLocaleIdentifier: system.identifier)
        // The phone's own locale, with the settings of its owner, when it speaks the language in its digits. The
        // digits of an Arabic phone depend on its region and its settings: one that writes 0 to 9 gives way to
        // Arabic with its region and Arabic-Indic digits. KHANDAQ (09.12.2026, docs/APP-LANGUAGES.md 2.1): it speaks
        // the language when its tag names it by the tags of the set: pa_Arab_PK and pa_PK speak pa-Arab, pa_IN does
        // not, nor ku_Arab_IQ ku.
        let tag = [NSLocale.Key.languageCode, .scriptCode, .countryCode].compactMap { components[$0.rawValue] }
            .joined(separator: "-")
        if AppStrings.names(tag, language: language),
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
        // KHANDAQ (task 25): digits other than 0 to 9 are always named; 0 to 9 only where the language in the phone's
        // region would write others (Uzbek in Afghanistan writes Extended Arabic-Indic by default).
        let wanted = AppDigits.zero(forLanguage: language)
        if wanted != AppDigits.latinZero || AppDigits.zero(of: Locale(identifier: written(identifier, keywords))) != wanted {
            keywords.append(numbersKeyword + "=" + AppStrings.numberingSystem(language))
        }
        return Locale(identifier: written(identifier, keywords))
    }

    /// A locale identifier from its language and region and its keywords, sorted.
    private static func written(_ identifier: String, _ keywords: [String]) -> String {
        return keywords.isEmpty ? identifier : identifier + "@" + keywords.sorted().joined(separator: ";")
    }

    /// The keyword of a locale identifier that names its digits.
    private static let numbersKeyword = "numbers"

    /// Nearest shipped language for the phone's preferred languages, English if none match. The list is read from the
    /// defaults rather than Locale.preferredLanguages, which keeps the list the process started with: after
    /// "Match system" the app's own list is gone and the phone's is there.
    private static func systemPreferred() -> String {
        return systemPreferred(UserDefaults.standard.stringArray(forKey: systemLanguagesKey) ?? Locale.preferredLanguages)
    }

    /// KHANDAQ (task 25): the first of the phone's languages `preferred` that names a language the app offers
    /// (`offered`): any Chinese is zh, pt-BR and pt-PT are pt; English if none is offered. KHANDAQ (09.12.2026,
    /// docs/APP-LANGUAGES.md 2.1): by the tags of the set (AppStrings.systemLanguage), not by the first subtag: pa-Arab,
    /// pa-Aran and pa-PK are Punjabi in Shahmukhi (pa-Arab), pa and pa-IN, Gurmukhi, are not; ku-Arab is not Kurmanji.
    static func systemPreferred(_ preferred: [String], offered: [String] = supportedCodes) -> String {
        return AppStrings.systemLanguage(preferred, offered: offered)
    }

    /// Call once, before any UI is built.
    @objc static func applyAtLaunch() {
        takeLaunchLanguage()
        apply(current)
    }

    /// KHANDAQ (18.12.2026): a language passed at launch (-khandaq_app_language, the UI walks) chooses the language the
    /// app starts in, as a pick does, and no more. Left in the defaults' argument domain, under the key a pick is
    /// stored under, it held `current` whatever was picked later: after Arabic picked in Settings the words spoke
    /// Arabic while the names of the wallpaper patterns, the digits of the sliders and the windows' direction stayed
    /// English (window uislidertwo, 18.12.2026). It is stored as the pick (an empty or unknown one as no pick: the
    /// phone's language) and taken out of the argument domain; the other arguments stay. A start without it, every
    /// person's, is left as it is.
    static func takeLaunchLanguage(defaults: UserDefaults = .standard) {
        var arguments = defaults.volatileDomain(forName: UserDefaults.argumentDomain)
        guard let passed = arguments[storageKey] else {
            return
        }
        arguments.removeValue(forKey: storageKey)
        // A volatile domain is replaced by removing it first: setting one that is there raises.
        defaults.removeVolatileDomain(forName: UserDefaults.argumentDomain)
        defaults.setVolatileDomain(arguments, forName: UserDefaults.argumentDomain)
        if let code = passed as? String, supportedCodes.contains(code) {
            defaults.set(code, forKey: storageKey)
        }
        else {
            defaults.removeObject(forKey: storageKey)
        }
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

    /// KHANDAQ (redesign v2, 17.12.2026): the language the app's words were last given (apply): `current` as a rule. A
    /// language passed at launch (-khandaq_app_language, the UI walks) keeps `current` on it for the whole run, while
    /// a pick in Settings still gives the words its own; a pick is told by what the words speak, not by `current`.
    private(set) static var applied: String?

    private static func apply(_ code: String) {
        applied = code
        let path = Bundle.main.path(forResource: code, ofType: "lproj")
            ?? Bundle.main.path(forResource: "en", ofType: "lproj")
        Bundle.setLanguageBundle(path.flatMap(Bundle.init(path:)))
        // The share extension speaks it too (stage 5).
        ShareInboxStorage.appLanguage = code
        // And the push extension, which reads it, with the preview setting, from the Keychain (0.2.64). KHANDAQ
        // (SEC-05): its items are the main space's (task 18, I8). The language is the device's, whatever space it is
        // picked in, while the settings that go with it are the open space's: in the second space the language goes
        // in alone, and that space's settings stay in it, as their own setters keep them.
        if SpaceDefaults.inSecondSpace {
            PushPreviewStore.mirror(language: code)
        } else {
            PushPreviewStore.mirror(showContent: UserDefaultsManager().showNotificationPreview, language: code)
            // KHANDAQ (task 27): and Hide emoji of living beings, for the words of a preview.
            PushPreviewStore.mirror(hidesLivingBeings: UserDefaultsManager().hideLivingEmoji)
            // KHANDAQ (task 18, I6): and the notification level, by which it words a preview and uses names.
            PushPreviewStore.mirror(level: UserDefaultsManager().notificationLevel)
            // KHANDAQ (GRP-08): and Only when someone mentions you, by which a group's push comes passive.
            PushPreviewStore.mirror(groupMentionsOnly: UserDefaultsManager().groupMentionsOnly)
        }

        // The search bar's Cancel is UIKit's own string, which follows the language the app was
        // launched in. The appearance proxy reaches the bar button item of every search bar built from
        // here on, and a language switch rebuilds the session, so its search bars come up new.
        UIBarButtonItem.appearance(whenContainedInInstancesOf: [UISearchBar.self]).title = String(localized: "alert_cancel")

        // KHANDAQ (18.12.2026): the appearance proxy gives the in-app language's direction to each view as the view
        // comes into a window, and in a navigation transition UIKit then applies it to every view of the new screen
        // and builds each view's leading and trailing constraints again: about 3.3 of 8 seconds of the main thread in
        // the sample of ChatOwnWallpaperTests.testTheConversationAndTheDossierFollowApplyAndReset (88.5 s, window
        // pbguard), and the path of the crash of 17.12.2026 (EXC_BAD_ACCESS in -[NSISEngine
        // removeConstraintWithMarker:] under -[UIView setSemanticContentAttribute:]). The proxy is needed only while
        // the language runs the other way than the process, which takes its direction from the language it started in
        // (AppleLanguages, which set() stores for the next start): after a pick in Settings until the next start, and
        // in the tests. A start in the language picked leaves the proxy unset. Once set in a process it stays set, so
        // a later pick of the process's own direction is given too. The windows' direction alone (traitOverrides,
        // applyDirection) does not lay out the views: auto layout, the bars and effectiveUserInterfaceLayoutDirection
        // follow semanticContentAttribute and the process (window dir, 18.12.2026).
        let direction = semanticContentAttribute(for: code)
        if proxiesDirection(direction, process: processDirection, alreadySet: proxyHasDirection) {
            proxyHasDirection = true
            giveViews(direction)
        }
        // The direction of the language applied, `code`: `current` was not always it (a language passed at launch).
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            scene.windows.forEach { applyDirection(to: $0, language: code) }
        }
    }

    /// Whether the appearance proxy has been given a direction in this process (apply).
    private static var proxyHasDirection = false

    /// The views take `direction` as they come into a window: through the appearance proxy, or through the hand the
    /// host of the unit tests put in (givesViewsDirection).
    private static func giveViews(_ direction: UISemanticContentAttribute) {
        #if DEBUG
        if let give = givesViewsDirection {
            give(direction)
            return
        }
        #endif
        UIView.appearance().semanticContentAttribute = direction
        UINavigationBar.appearance().semanticContentAttribute = direction
        UITableView.appearance().semanticContentAttribute = direction
        UICollectionView.appearance().semanticContentAttribute = direction
    }

    #if DEBUG
    /// KHANDAQ (18.12.2026): nil in the app. The host of the unit tests puts in a hand of its own (TestViewDirection in
    /// AntidoteTests) that gives each view the direction as it comes into a window, as the proxy does, without UIKit's
    /// search of each view's class for the setter: from the first test that turned the proxy on to the end of the run
    /// that search made the windows of the unit tests run out of time (window dirtwo, 18.12.2026).
    static var givesViewsDirection: ((UISemanticContentAttribute) -> Void)?
    #endif

    /// Whether the proxy gives the views `direction`: while it runs the other way than the `process`, or once it was
    /// given one in this process.
    static func proxiesDirection(_ direction: UISemanticContentAttribute, process: UISemanticContentAttribute,
                                 alreadySet: Bool) -> Bool {
        return alreadySet || direction != process
    }

    /// The direction the process lays its views out in without one forced on them: that of the language it started in.
    private static var processDirection: UISemanticContentAttribute {
        return UIApplication.shared.userInterfaceLayoutDirection == .rightToLeft ? .forceRightToLeft : .forceLeftToRight
    }

    /// KHANDAQ (redesign stage 5): the views follow the in-app language through
    /// `semanticContentAttribute`, but UIKit draws its own arrows (the back chevron of the navigation
    /// bar, the "backward" symbols) by the trait direction, which comes from the language the process
    /// was started in. Arabic picked in the app on an English iPhone (until the next launch, which
    /// starts in Arabic) put the back button on the right with its chevron pointing left, and English
    /// on an Arabic iPhone the reverse. Each window is told the direction of the in-app language, so
    /// the two agree. iOS 17 and later; an earlier system keeps the process direction until the next
    /// launch.
    static func applyDirection(to window: UIWindow?, language: String = current) {
        guard let window = window else {
            return
        }
        if #available(iOS 17.0, *) {
            window.traitOverrides.layoutDirection = isRightToLeft(language) ? .rightToLeft : .leftToRight
        }
    }
}

/// KHANDAQ (UX-1, CNT-10; design/DESIGN.md, Digits): the digits of the app's language for what the app itself writes:
/// times, dates, lengths, counts and sizes; Arabic-Indic in Arabic, Extended Arabic-Indic in Persian and Pashto and 0 to
/// 9 in the other languages (task 25, the table of docs/APP-LANGUAGES.md 2.5 in AppStrings).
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
        return AppStrings.zeroDigit(language)
    }

    /// A locale of `language` alone that writes in its digits: "ar@numbers=arab", "fa@numbers=arabext",
    /// "bn@numbers=latn" (a language's own default may be other digits than those of the table).
    static func numbersLocale(_ language: String) -> Locale {
        return Locale(identifier: language + "@numbers=" + AppStrings.numberingSystem(language))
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
    /// "18:05" is "١٨:٠٥" in Arabic, "۱۸:۰۵" in Persian, and 0 to 9 again after a switch to another language.
    static func local(_ text: String, language: String = AppLanguage.current) -> String {
        return AppStrings.digits(text, language: language)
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
        return AppStrings.digitValue(of: scalar)
    }

    /// A text from `format` and `arguments` in the words of the app (String(localized:)), its numbers in the digits
    /// of `language`: the numbers of the arguments and the digits the words hold ("24", "%d:00"), while what
    /// comes as text (a name, a key, an ID, another of our texts) stays as it is. KHANDAQ (task 25): in a language written
    /// right to left a text put in is isolated (FSI, PDI) when the sentence could move its signs and punctuation: one
    /// with a letter written left to right, or one that does not start and end with a letter or a digit ("-30dB",
    /// "#A1B2C3", "photo.jpg" read as written, not "30dB-"). Words of the language alone ("المؤسس", "١٫٣ م.ب") stay as
    /// they are, and a text isolated already is not isolated again. A sentence whose letters were all in its isolated
    /// texts keeps the direction they gave it, and words of ours that start with a Latin word read right to left (a
    /// right-to-left mark in front of both).
    static func format(_ format: String, locale: Locale?, arguments: [CVarArg],
                       language: String = AppLanguage.current) -> String {
        let latin = zero(forLanguage: language) == latinZero
        let isolates = AppStrings.isRightToLeft(language)
        guard !latin || isolates else {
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
        let formatted = String(format: format, locale: locale, arguments: marked)
        let written = latin ? formatted : local(formatted, language: language)
        // KHANDAQ (task 25, as the desktop's AirStrings::inAppDirection): our words that start with a Latin word ("PIN
        // ...", "Khandaq ...") read right to left in a language written right to left. A label lays its text out in
        // the direction of its first letter, so a right-to-left mark goes before them; the places of the texts put in
        // are not our words and do not count. Only here: no word on the wire nor anything people wrote passes this way.
        let leadsLatin = isolates && firstStrongIsRightToLeft(written) == false
        guard !texts.isEmpty else {
            return leadsLatin ? rightToLeftMark + written : written
        }
        var plain = ""
        var result = ""
        for scalar in written.unicodeScalars {
            if scalar.value >= textMarkBase, scalar.value < textMarkBase + UInt32(texts.count) {
                let text = texts[Int(scalar.value - textMarkBase)]
                plain += text
                result += isolates && movesInRightToLeft(text) ? isolated(text) : text
            }
            else {
                plain.unicodeScalars.append(scalar)
                result.unicodeScalars.append(scalar)
            }
        }
        let lostItsLetters = result != plain && firstStrongIsRightToLeft(plain) == true
            && firstStrongIsRightToLeft(result) == nil
        return leadsLatin || lostItsLetters ? rightToLeftMark + result : result
    }

    /// The first scalar of the Supplementary Private Use Area-A: no text of ours holds one, and a text argument is
    /// out of the text while it is written.
    private static let textMarkBase: UInt32 = 0xF0000

    /// `text` between FSI and PDI, as a name in our words (KhandaqNames.isolate); as it is when it is so already or empty.
    private static func isolated(_ text: String) -> String {
        guard !text.isEmpty, !(text.hasPrefix("\u{2068}") && text.hasSuffix("\u{2069}")) else {
            return text
        }
        return "\u{2068}" + text + "\u{2069}"
    }

    private static let rightToLeftMark = "\u{200F}"

    /// Whether a sentence written right to left could move the signs or the punctuation of `text`: it holds a letter
    /// written left to right, or it does not start and end with a letter of a right-to-left script or a digit.
    private static func movesInRightToLeft(_ text: String) -> Bool {
        let scalars = text.unicodeScalars
        guard let first = scalars.first, let last = scalars.last else {
            return false
        }
        if scalars.contains(where: { isLetter($0) && !isRightToLeftLetter($0) }) {
            return true
        }
        let standsFirm = { (scalar: Unicode.Scalar) -> Bool in isRightToLeftLetter(scalar) || digitValue(of: scalar) != nil
            || scalar.properties.numericType == .decimal }
        return !standsFirm(first) || !standsFirm(last)
    }

    /// Whether the first letter of `text` outside its isolated parts is written right to left; nil for no letter there.
    private static func firstStrongIsRightToLeft(_ text: String) -> Bool? {
        var depth = 0
        for scalar in text.unicodeScalars {
            switch scalar {
                case "\u{2066}", "\u{2067}", "\u{2068}":
                    depth += 1
                case "\u{2069}":
                    depth = max(depth - 1, 0)
                case _ where depth == 0 && isLetter(scalar):
                    return isRightToLeftLetter(scalar)
                default:
                    break
            }
        }
        return nil
    }

    /// A letter or a mark of a letter: what sets the direction of a run.
    private static func isLetter(_ scalar: Unicode.Scalar) -> Bool {
        switch scalar.properties.generalCategory {
            case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter, .nonspacingMark,
                 .spacingMark:
                return true
            default:
                return false
        }
    }

    /// A letter or a mark of the Hebrew, Arabic, Syriac, Thaana, NKo and Arabic presentation blocks.
    private static func isRightToLeftLetter(_ scalar: Unicode.Scalar) -> Bool {
        let value = scalar.value
        let rightToLeft = (0x0590...0x08FF).contains(value) || (0xFB1D...0xFDFF).contains(value)
            || (0xFE70...0xFEFF).contains(value)
        return rightToLeft && isLetter(scalar)
    }
}

private var languageBundleKey: UInt8 = 0
private var englishBundleKey: UInt8 = 0

extension Bundle {
    /// Swap Bundle.main's localization lookup for the chosen language. Swizzled once; after that
    /// every NSLocalizedString / String(localized:) in the app resolves through the stored bundle, and a key that
    /// bundle lacks through English's (task 25).
    static func setLanguageBundle(_ bundle: Bundle?) {
        struct Once { static var done = false }
        if !Once.done {
            Once.done = true
            let english = Bundle.main.path(forResource: AppStrings.english, ofType: "lproj").flatMap(Bundle.init(path:))
            objc_setAssociatedObject(Bundle.main, &englishBundleKey, english, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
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
        // KHANDAQ (task 25, docs/APP-LANGUAGES.md 3): a key the language lacks reads English, never the key.
        let found = bundle.localizedString(forKey: key, value: AppStrings.missing, table: tableName)
        guard found == AppStrings.missing else {
            return found
        }
        let english = objc_getAssociatedObject(self, &englishBundleKey) as? Bundle
        return (english ?? bundle).localizedString(forKey: key, value: value, table: tableName)
    }
}
