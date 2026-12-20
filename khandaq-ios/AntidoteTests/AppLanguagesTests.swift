// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 25, docs/APP-LANGUAGES.md): every language of the site can be offered on iOS. The languages come from the
 generated list (AppLanguageList, from tools/app-languages/offered.json): the picker, the phone's language, the bundle and
 the two extensions alike; a language is written in its direction and its digits; a key a language lacks reads English;
 the words that travel in a message are written in words every client reads.
 */
final class AppLanguagesTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        // KHANDAQ (20.12.2026): the app's own values, from its own domain. The list the process was started with
        // (-AppleLanguages, -testLanguage of xcodebuild) stands over the app's in the argument domain; put back as the
        // app's own, it made a process in Arabic leave Arabic as the app's list (window ihrh).
        let own = Bundle.main.bundleIdentifier.flatMap { UserDefaults.standard.persistentDomain(forName: $0) } ?? [:]
        savedLanguage = own[AppLanguage.storageKey]
        savedAppleLanguages = own[AppLanguage.systemLanguagesKey]
    }

    override func tearDown() {
        // Put back the test host's own language, stored and applied.
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: AppLanguage.systemLanguagesKey)
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The languages offered

    /// The picker and the phone's language take the offered languages of the generated list, in its order, each named
    /// in itself; the bundle's CFBundleLocalizations are the same.
    func testThePickerOffersTheLanguagesOfTheGeneratedList() throws {
        XCTAssertEqual(AppLanguage.supportedCodes, AppLanguageList.offered)
        XCTAssertEqual(AppLanguage.nativeNames, AppLanguageList.offered.map { AppLanguageList.nativeNames[$0] ?? "" })
        let offered = try XCTUnwrap(Bundle.main.object(forInfoDictionaryKey: "CFBundleLocalizations") as? [String])
        XCTAssertEqual(offered, AppLanguageList.offered)
        for code in AppLanguageList.offered {
            XCTAssertTrue(AppLanguageList.codes.contains(code), code)
        }
        // The four of today, as the site names them; a code outside the set is named in English.
        if AppLanguageList.offered == ["ru", "en", "ar", "zh"] {
            XCTAssertEqual(AppLanguage.nativeNames, ["Русский", "English", "العربية", "简体中文"])
        }
        XCTAssertEqual(AppLanguage.nativeName(for: "xx"), "English")
    }

    /// The phone's languages pick the first one offered, by its language alone (any Chinese is zh, Portuguese of Brazil
    /// and of Portugal is pt); a language not offered is never picked, and English is the last word.
    func testThePhonesLanguageIsPickedOnlyWhenOffered() {
        let today = ["ru", "en", "ar", "zh"]
        XCTAssertEqual(AppLanguage.systemPreferred(["de-DE", "ru-RU", "en-US"], offered: today), "ru")
        XCTAssertEqual(AppLanguage.systemPreferred(["zh-Hant-TW"], offered: today), "zh")
        XCTAssertEqual(AppLanguage.systemPreferred(["zh-Hans-CN"], offered: today), "zh")
        XCTAssertEqual(AppLanguage.systemPreferred(["fa-IR", "ar-SA"], offered: today), "ar")
        XCTAssertEqual(AppLanguage.systemPreferred(["fa-IR", "hi-IN"], offered: today), "en")
        XCTAssertEqual(AppLanguage.systemPreferred([], offered: today), "en")
        let more = today + ["fa", "pt", "id"]
        XCTAssertEqual(AppLanguage.systemPreferred(["fa-IR", "ar-SA"], offered: more), "fa")
        XCTAssertEqual(AppLanguage.systemPreferred(["pt-BR"], offered: more), "pt")
        XCTAssertEqual(AppLanguage.systemPreferred(["pt-PT"], offered: more), "pt")
        XCTAssertEqual(AppLanguage.systemPreferred(["id-ID"], offered: more), "id")
        // The phone's list as the app keeps it, in a language not offered: the app speaks English. KHANDAQ
        // (20.12.2026): the list the process was started with (-AppleLanguages, -testLanguage of xcodebuild) stands
        // over the app's own in the argument domain and answered instead, Arabic in a process in Arabic (window
        // ihrh): it is out of the argument domain for the check and back after it.
        let defaults = UserDefaults.standard
        let arguments = defaults.volatileDomain(forName: UserDefaults.argumentDomain)
        var withoutTheList = arguments
        withoutTheList.removeValue(forKey: AppLanguage.systemLanguagesKey)
        defaults.removeVolatileDomain(forName: UserDefaults.argumentDomain)
        defaults.setVolatileDomain(withoutTheList, forName: UserDefaults.argumentDomain)
        defer {
            defaults.removeVolatileDomain(forName: UserDefaults.argumentDomain)
            defaults.setVolatileDomain(arguments, forName: UserDefaults.argumentDomain)
        }
        defaults.removeObject(forKey: AppLanguage.storageKey)
        defaults.set(["xx-XX"], forKey: AppLanguage.systemLanguagesKey)
        XCTAssertEqual(AppLanguage.current, "en")
        AppLanguage.set("xx")
        XCTAssertNil(defaults.string(forKey: AppLanguage.storageKey), "a language not offered is not kept")
    }

    /// KHANDAQ (09.12.2026, docs/APP-LANGUAGES.md 2.1): the phone's language is the first of its tags that names an
    /// offered language by the tags of the set, in every case of tools/app-languages/system_language_vectors.json (read
    /// from the repository): Punjabi in Gurmukhi is not the Shahmukhi of the set, Central Kurdish is not Kurmanji, Sindhi
    /// in Devanagari is not the set's Sindhi, and the other 32 answer as before; in the app and in the push and share
    /// extensions (AppStrings.systemLanguage). The codes are iOS's (pnb is pa-Arab).
    func testThePhonesLanguageIsTheFirstTagThatNamesAnOfferedLanguage() throws {
        let vectors = try AppearanceCascadeTests.json("tools/app-languages/system_language_vectors.json")
        let names = try XCTUnwrap((vectors["codes"] as? [String: [String: String]])?["ios"])
        let ios = { (code: String) -> String in names[code] ?? code }
        let set = try XCTUnwrap(try AppearanceCascadeTests.json("tools/site-i18n/languages.json")["languages"] as? [[String: Any]])
        XCTAssertEqual(set.compactMap { $0["code"] as? String }.map(ios), AppLanguageList.codes)
        let cases = try XCTUnwrap(vectors["cases"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 33, "the vectors hold their cases")
        for spec in cases {
            let why = try XCTUnwrap(spec["why"] as? String)
            let tags = try XCTUnwrap(spec["tags"] as? [String])
            let offered = (spec["offered"] as? [String]).map { $0.map(ios) } ?? AppLanguageList.codes
            let expected = ios(try XCTUnwrap(spec["expect"] as? String))
            XCTAssertEqual(AppLanguage.systemPreferred(tags, offered: offered), expected, "\(why): \(tags)")
            // The push and share extensions pick theirs by the same rule.
            XCTAssertEqual(AppStrings.systemLanguage(tags, offered: offered), expected, "extensions, \(why): \(tags)")
        }
    }

    /// KHANDAQ (09.12.2026, docs/APP-LANGUAGES.md 2.1): the phone's own locale, with its owner's settings, is kept when
    /// its tag names the app's language by the rule of the set: a phone in Shahmukhi for Punjabi, never one in
    /// Gurmukhi; a phone in Central Kurdish is not one in Kurmanji. The other languages as before.
    func testThePhonesLocaleIsKeptWhenItsTagNamesTheLanguage() {
        for phone in ["pa_Arab_PK", "pa_Aran_PK", "pa_PK"] {
            let system = Locale(identifier: phone)
            XCTAssertEqual(AppLanguage.locale(forLanguage: "pa-Arab", system: system), system, phone)
        }
        for phone in ["pa_IN", "pa_Guru_IN", "ur_PK", "en_PK"] {
            let locale = AppLanguage.locale(forLanguage: "pa-Arab", system: Locale(identifier: phone))
            XCTAssertNotEqual(locale, Locale(identifier: phone), phone)
            XCTAssertTrue(locale.identifier.hasPrefix("pa-Arab_"), "\(phone): \(locale.identifier)")
        }
        let sorani = AppLanguage.locale(forLanguage: "ku", system: Locale(identifier: "ku_Arab_IQ"))
        XCTAssertEqual(sorani.identifier, "ku_IQ", "Central Kurdish is not the Kurmanji of the set")
        XCTAssertNotEqual(AppLanguage.locale(forLanguage: "sd", system: Locale(identifier: "sd_Deva_IN")),
                          Locale(identifier: "sd_Deva_IN"))
        for (phone, language) in [("ku_TR", "ku"), ("sd_PK", "sd"), ("ug_CN", "ug"), ("yo_NG", "yo"), ("en_GB", "en"),
                                  ("zh_Hant_TW", "zh"), ("pt_PT", "pt"), ("uz_Cyrl_UZ", "uz"), ("ru_RU", "ru")] {
            let system = Locale(identifier: phone)
            XCTAssertEqual(AppLanguage.locale(forLanguage: language, system: system), system, phone)
        }
    }

    /// KHANDAQ (09.12.2026, docs/APP-LANGUAGES.md 9): Punjabi in Shahmukhi is pa-Arab on iOS, as Foundation reads pnb as
    /// Lahnda, without data. The locale the app formats it with writes the months of Shahmukhi and Extended Arabic-Indic
    /// digits on any phone, an English, a Russian or a Gurmukhi one too, and so does the day mark; it is written right to
    /// left, its digits ۰ to ۹, in the app and in the push extension alike.
    func testPunjabiInShahmukhiIsWrittenInItsOwnLocale() throws {
        let gregorian: Calendar = {
            var calendar = Calendar(identifier: .gregorian)
            calendar.timeZone = TimeZone(identifier: "UTC") ?? calendar.timeZone
            return calendar
        }()
        func months(_ locale: Locale) -> [String] {
            let formatter = DateFormatter()
            formatter.locale = locale
            formatter.calendar = gregorian
            return formatter.monthSymbols ?? []
        }
        let shahmukhi = months(Locale(identifier: "pa_Arab"))
        XCTAssertEqual(shahmukhi.count, 12)
        XCTAssertEqual(shahmukhi.last, "دسمبر")
        for other in ["en_US", "ru_RU", "pnb", "pa_Guru_IN"] {
            XCTAssertNotEqual(months(Locale(identifier: other)), shahmukhi, other)
        }
        let date = Date(timeIntervalSince1970: 1_796_745_600)  // 8 December 2026, 16:00 UTC
        for phone in ["en_US", "ru_RU", "pa_IN", "pa_Guru_IN", "pa_Arab_PK", "pa_PK", "ur_PK", "ar_SA"] {
            let locale = AppLanguage.locale(forLanguage: "pa-Arab", system: Locale(identifier: phone))
            XCTAssertEqual(months(locale), shahmukhi, phone)
            let formatter = DateFormatter()
            formatter.locale = locale
            formatter.calendar = gregorian
            formatter.timeZone = gregorian.timeZone
            formatter.setLocalizedDateFormatFromTemplate("dMMMMy")
            let written = formatter.string(from: date)
            XCTAssertTrue(written.contains("دسمبر") && written.contains("۲۰۲۶") && written.contains("۸"), "\(phone): \(written)")
            XCTAssertNil(written.rangeOfCharacter(from: CharacterSet(charactersIn: "0123456789")), "\(phone): \(written)")
            let mark = AirDayMark.text(for: date, now: date.addingTimeInterval(400 * 86400), locale: locale, calendar: gregorian)
            XCTAssertTrue(mark.contains("دسمبر") && mark.contains("۸") && mark.contains("۲۰۲۶"), "\(phone): \(mark)")
        }
        XCTAssertEqual(AppDigits.zero(forLanguage: "pa-Arab"), "\u{06F0}")
        XCTAssertEqual(AppDigits.local("0123456789", language: "pa-Arab"), "۰۱۲۳۴۵۶۷۸۹")
        XCTAssertEqual(AppDigits.number(1234, language: "pa-Arab"), "۱۲۳۴")
        XCTAssertEqual(PushPreviewText.number(1234, language: "pa-Arab"), "۱۲۳۴")
        XCTAssertEqual(AppDigits.zero(of: AppDigits.numbersLocale("pa-Arab")), "\u{06F0}")
        XCTAssertTrue(AppLanguage.isRightToLeft("pa-Arab"))
        XCTAssertEqual(AppLanguage.semanticContentAttribute(for: "pa-Arab"), .forceRightToLeft)
        XCTAssertEqual(Locale.characterDirection(forLanguage: "pa-Arab"), .rightToLeft)
        XCTAssertFalse(AppLanguage.isRightToLeft("pa"), "Punjabi in Gurmukhi is no language of the set")
        XCTAssertTrue(KQFont.arabicFirst.contains("pa-Arab"))
    }

    /// KHANDAQ (18.12.2026): AppLanguage's hand for the views' direction is empty in the app, as it started as the host
    /// of these tests, and the tests' own (TestViewDirection): an Arabic pick in this English process goes to it, not
    /// to UIKit's appearance proxy; with it a view takes the direction as it comes into a window, a direction set on
    /// the view stays, one it took follows a later one, and a table takes that of the tables. KHANDAQ (20.12.2026):
    /// where the app came up in a language an earlier run left stored and gave the proxy its direction, the proxy
    /// gives what the hand gives (TestViewDirection.proxyFollowsTheHand).
    func testTheViewsTakeTheDirectionFromTheTestsHandAsFromTheProxy() throws {
        XCTAssertTrue(TestViewDirection.appLeftTheHandEmpty, "the app put a hand of its own in AppLanguage")
        // Where a later iOS has no place for the hand, the tests go back to UIKit's proxy, which this check cannot
        // follow: it says so (testTheTestsGoBackToTheProxyWhereUIKitHasNoPlaceForTheHand).
        guard TestViewDirection.mode == .hand else {
            throw XCTSkip("UIView has no \(TestViewDirection.hookName) here: the tests run on UIKit's proxy")
        }
        XCTAssertNotNil(AppLanguage.givesViewsDirection)
        let saved = [TestViewDirection.views, TestViewDirection.bars, TestViewDirection.tables,
                     TestViewDirection.collections]
        defer {
            TestViewDirection.views = saved[0]
            TestViewDirection.bars = saved[1]
            TestViewDirection.tables = saved[2]
            TestViewDirection.collections = saved[3]
        }
        AppLanguage.set("ar")
        XCTAssertEqual(TestViewDirection.views, .forceRightToLeft, "an Arabic pick did not reach the tests' hand")
        XCTAssertEqual(TestViewDirection.bars, .forceRightToLeft)
        if TestViewDirection.proxyFollowsTheHand {
            XCTAssertEqual(UIView.appearance().semanticContentAttribute, .forceRightToLeft,
                           "the proxy kept the direction the app came up in")
            XCTAssertEqual(UINavigationBar.appearance().semanticContentAttribute, .forceRightToLeft)
        }

        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 200, height: 200))
        let holder = UIView()
        // A subclass of its own that overrides none of the window callbacks, as most of the app's views.
        let plain = PlainView()
        let fixed = UILabel()
        fixed.semanticContentAttribute = .forceLeftToRight
        holder.addSubview(plain)
        holder.addSubview(fixed)
        window.addSubview(holder)
        XCTAssertEqual(plain.semanticContentAttribute, .forceRightToLeft, "a view in a window took no direction")
        XCTAssertEqual(fixed.semanticContentAttribute, .forceLeftToRight, "a direction set on the view was replaced")

        holder.removeFromSuperview()
        TestViewDirection.views = .forceLeftToRight
        window.addSubview(holder)
        XCTAssertEqual(plain.semanticContentAttribute, .forceLeftToRight, "a direction given did not follow")

        TestViewDirection.views = .forceRightToLeft
        TestViewDirection.tables = .forceLeftToRight
        let table = UITableView()
        window.addSubview(table)
        XCTAssertEqual(table.semanticContentAttribute, .forceLeftToRight, "a table did not take the tables' direction")
    }

    /// KHANDAQ (18.12.2026): the hand needs UIKit's -[UIView _didMoveFromWindow:toWindow:]; a name UIView does not have
    /// sends the tests back to UIKit's appearance proxy instead of stopping the host. On this iOS the hand is in.
    func testTheTestsGoBackToTheProxyWhereUIKitHasNoPlaceForTheHand() {
        XCTAssertEqual(TestViewDirection.modeOfAHook(named: "_khandaqNoSuchMethodOfUIView:"), .proxy)
        XCTAssertEqual(TestViewDirection.modeOfAHook(named: TestViewDirection.hookName), .hand,
                       "UIView has no \(TestViewDirection.hookName) on this iOS: the tests run on the proxy, slower")
        XCTAssertEqual(TestViewDirection.mode, .hand)
    }

    /// KHANDAQ (18.12.2026): a language passed at launch is taken once, as the pick the app starts with, and leaves the
    /// argument domain: a pick after it, Arabic then Russian, speaks in the names of the wallpaper patterns and the
    /// words and digits of the sliders, as it does on a phone; an empty one is no pick.
    func testALanguagePassedAtLaunchIsTakenOnceAndAPickAfterItSpeaksEverywhere() throws {
        let defaults = UserDefaults.standard
        let arguments = defaults.volatileDomain(forName: UserDefaults.argumentDomain)
        defer {
            defaults.removeVolatileDomain(forName: UserDefaults.argumentDomain)
            defaults.setVolatileDomain(arguments, forName: UserDefaults.argumentDomain)
        }
        func launch(with language: String) {
            var launched = arguments
            launched[AppLanguage.storageKey] = language
            defaults.removeVolatileDomain(forName: UserDefaults.argumentDomain)
            defaults.setVolatileDomain(launched, forName: UserDefaults.argumentDomain)
            AppLanguage.takeLaunchLanguage()
        }
        launch(with: "en")
        XCTAssertNil(defaults.volatileDomain(forName: UserDefaults.argumentDomain)[AppLanguage.storageKey],
                     "the language passed at launch stayed in the argument domain")
        XCTAssertEqual(defaults.string(forKey: AppLanguage.storageKey), "en")
        XCTAssertEqual(AppLanguage.current, "en")

        let pattern = try XCTUnwrap(KQBackgroundTokens.order.first)
        for code in ["ar", "ru"] {
            AppLanguage.set(code)
            XCTAssertEqual(AppLanguage.current, code, "a pick after a language passed at launch")
            let name = AirWallpaperTileKind.pattern(pattern).name
            XCTAssertEqual(name, KQBackgrounds.name(pattern, language: code), code)
            XCTAssertNotEqual(name, KQBackgrounds.name(pattern, language: "en"),
                              "\(code): the pattern's name stayed English")
            let words = AirWallpaperSetting.brightness.words(0.25)
            XCTAssertEqual(words, AirWallpaperSetting.brightness.words(0.25, language: code), code)
        }
        AppLanguage.set("ar")
        XCTAssertTrue(AirWallpaperSetting.brightness.words(0.25).unicodeScalars.contains("\u{0662}"),
                      "the slider's words are not in Arabic digits: \(AirWallpaperSetting.brightness.words(0.25))")

        launch(with: "")
        XCTAssertNil(defaults.string(forKey: AppLanguage.storageKey), "an empty language passed at launch kept a pick")
    }

    /// KHANDAQ (18.12.2026): the windows take the direction of the language applied even while `current` says
    /// another (a language passed at launch held it): the back chevron and the sliders follow the windows' traits.
    func testTheWindowsTakeTheDirectionOfTheLanguageApplied() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("the windows' direction is a trait of iOS 17")
        }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 200, height: 200)
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        let defaults = UserDefaults.standard
        let arguments = defaults.volatileDomain(forName: UserDefaults.argumentDomain)
        var launched = arguments
        launched[AppLanguage.storageKey] = "en"
        defaults.removeVolatileDomain(forName: UserDefaults.argumentDomain)
        defaults.setVolatileDomain(launched, forName: UserDefaults.argumentDomain)
        defer {
            defaults.removeVolatileDomain(forName: UserDefaults.argumentDomain)
            defaults.setVolatileDomain(arguments, forName: UserDefaults.argumentDomain)
        }
        AppLanguage.set("ar")
        XCTAssertEqual(AppLanguage.current, "en", "the argument held current, as before it is taken")
        XCTAssertEqual(window.traitOverrides.layoutDirection, .rightToLeft, "the window kept the direction of current")
        AppLanguage.set("en")
        XCTAssertEqual(window.traitOverrides.layoutDirection, .leftToRight)
    }

    /// KHANDAQ (18.12.2026): with a language passed at launch (-khandaq_app_language, the UI walks), which holds
    /// `current`, the Language rows of Settings name the language the words speak after a pick, and its row is the one
    /// checked: after Arabic was picked the row said English under Arabic words.
    func testTheLanguageRowsNameTheLanguagePickedOverOnePassedAtLaunch() {
        // A volatile domain is replaced by removing it first: setting one that is there raises.
        let defaults = UserDefaults.standard
        let arguments = defaults.volatileDomain(forName: UserDefaults.argumentDomain)
        var launched = arguments
        launched[AppLanguage.storageKey] = "en"
        defaults.removeVolatileDomain(forName: UserDefaults.argumentDomain)
        defaults.setVolatileDomain(launched, forName: UserDefaults.argumentDomain)
        defer {
            defaults.removeVolatileDomain(forName: UserDefaults.argumentDomain)
            defaults.setVolatileDomain(arguments, forName: UserDefaults.argumentDomain)
        }
        AppLanguage.set("ar")
        XCTAssertEqual(AppLanguage.current, "en", "the language passed at launch no longer holds current")
        XCTAssertEqual(AppLanguage.inEffect, "ar")
        XCTAssertEqual(AppLanguage.choiceName, AppLanguage.nativeName(for: "ar"))
        XCTAssertTrue(AirLanguageController.isChosen("ar"), "Arabic not checked")
        XCTAssertFalse(AirLanguageController.isChosen("en"), "English checked under Arabic words")
    }

    /// KHANDAQ (18.12.2026): the appearance proxy gives a direction only while the language runs the other way than
    /// the process (a pick in Settings until the next start, the tests), and keeps giving one once it did: a start in
    /// the language picked turns no view one by one as it comes into a window.
    func testTheProxyTurnsTheViewsOnlyAgainstTheProcess() {
        let rtl = UISemanticContentAttribute.forceRightToLeft
        let ltr = UISemanticContentAttribute.forceLeftToRight
        XCTAssertFalse(AppLanguage.proxiesDirection(rtl, process: rtl, alreadySet: false), "Arabic started in Arabic")
        XCTAssertFalse(AppLanguage.proxiesDirection(ltr, process: ltr, alreadySet: false), "English started in English")
        XCTAssertTrue(AppLanguage.proxiesDirection(rtl, process: ltr, alreadySet: false), "Arabic picked in English")
        XCTAssertTrue(AppLanguage.proxiesDirection(ltr, process: rtl, alreadySet: false), "English picked in Arabic")
        XCTAssertTrue(AppLanguage.proxiesDirection(ltr, process: ltr, alreadySet: true), "back to English after Arabic")
    }

    /// KHANDAQ (09.12.2026): a relative date in a language whose locale has no words of its own for today and
    /// yesterday takes our own words (air_day_today, air_day_yesterday), found by the locale and not by a list:
    /// Foundation writes Punjabi in Shahmukhi's in English, as the root locale does ("today", "yesterday ۲:۰۲"). The
    /// other 36 languages of the set write Foundation's words as before, in a date, a date with its time, the chat
    /// list's column and an older day alike.
    func testTodayAndYesterdayAreOurWordsWhereTheLocaleHasNone() throws {
        let phone = Locale(identifier: "en_US")
        let now = Date()
        let yesterday = try XCTUnwrap(Calendar.current.date(byAdding: .day, value: -1, to: now))
        let older = try XCTUnwrap(Calendar.current.date(byAdding: .day, value: -3, to: now))
        func formatter(_ language: String, time: Bool) -> DateFormatter {
            let formatter = DateFormatter(type: time ? .relativeDateAndTime : .relativeDate)
            formatter.locale = AppLanguage.locale(forLanguage: language, system: phone)
            return formatter
        }
        let clock = DateFormatter(type: .time)
        for language in AppLanguageList.codes where language != "pa-Arab" {
            XCTAssertTrue(DateFormatter.hasRelativeDays(AppLanguage.locale(forLanguage: language, system: phone)), language)
            for time in [false, true] {
                let written = formatter(language, time: time)
                for date in [now, yesterday, older] {
                    XCTAssertEqual(written.relativeString(from: date, now: now), written.string(from: date), "\(language) \(time)")
                }
            }
            let column = formatter(language, time: false)
            XCTAssertEqual(ChatListContent.timeText(for: yesterday, timeFormatter: clock, dateFormatter: column),
                           column.string(from: yesterday), language)
        }
        for (language, word) in [("ar", "أمس"), ("fa", "دیروز"), ("ur", "کل"), ("zh", "昨天"), ("ja", "昨日"), ("ru", "Вчера"),
                                 ("sd", "ڪل"), ("ug", "تۈنۈگۈن")] {
            XCTAssertEqual(formatter(language, time: false).relativeString(from: yesterday, now: now), word, language)
        }

        let punjabi = AppLanguage.locale(forLanguage: "pa-Arab", system: phone)
        XCTAssertFalse(DateFormatter.hasRelativeDays(punjabi), "Foundation has no words of pa_Arab for today")
        try withWords(["air_day_today": "اج", "air_day_yesterday": "کل"], for: "pa-Arab") {
            let day = formatter("pa-Arab", time: false)
            XCTAssertEqual(day.relativeString(from: now, now: now), "اج")
            XCTAssertEqual(day.relativeString(from: yesterday, now: now), "کل")
            XCTAssertEqual(ChatListContent.timeText(for: yesterday, timeFormatter: clock, dateFormatter: day), "کل")
            let plain = DateFormatter()
            plain.locale = punjabi
            plain.dateStyle = .short
            XCTAssertEqual(day.relativeString(from: older, now: now), plain.string(from: older))
            XCTAssertTrue(day.doesRelativeDateFormatting, "the formatter keeps its settings")
            let withTime = formatter("pa-Arab", time: true)
            let line = withTime.relativeString(from: yesterday, now: now)
            plain.dateStyle = .none
            plain.timeStyle = .short
            XCTAssertTrue(line.contains("کل") && line.contains(plain.string(from: yesterday)), line)
            XCTAssertFalse(line.lowercased().contains("yesterday"), line)
        }
    }

    /// The bundle holds the .lproj of exactly the offered languages, each with its words; the extensions hold none of
    /// their own and read the app's, so they speak the same languages.
    func testTheBundleHoldsExactlyTheOfferedLanguages() throws {
        let app = Bundle.main.bundleURL
        let folders = try FileManager.default.contentsOfDirectory(atPath: app.path)
            .filter { $0.hasSuffix(".lproj") }
            .map { String($0.dropLast(".lproj".count)) }
        XCTAssertEqual(Set(folders), Set(AppLanguageList.offered))
        for code in AppLanguageList.offered {
            let table = try XCTUnwrap(AppStrings.table(code), code)
            XCTAssertTrue(FileManager.default.fileExists(atPath: table.bundlePath + "/Localizable.strings"), code)
            XCTAssertNotEqual(AppStrings.string("alert_cancel", language: code), "alert_cancel", code)
        }
        XCTAssertEqual(PushPreviewText.languages, AppLanguage.supportedCodes)
        let plugIns = try XCTUnwrap(Bundle.main.builtInPlugInsURL)
        for name in ["pushextension.appex", "shareextension.appex"] {
            let appex = plugIns.appendingPathComponent(name)
            XCTAssertTrue(FileManager.default.fileExists(atPath: appex.path), name)
            let own = try FileManager.default.contentsOfDirectory(atPath: appex.path).filter { $0.hasSuffix(".lproj") }
            XCTAssertEqual(own, [], name)
            XCTAssertEqual(AppStrings.containingApp(of: appex)?.standardizedFileURL, app.standardizedFileURL, name)
        }
        XCTAssertNil(AppStrings.containingApp(of: app))
    }

    // MARK: - English for what a language lacks

    /// A key the language lacks reads English, in the app and the extensions alike; a language the app does not hold
    /// reads English whole; a key no table has reads as itself.
    func testAKeyALanguageLacksReadsEnglish() {
        XCTAssertEqual(AppStrings.string("alert_cancel", language: "en"), "Cancel")
        XCTAssertEqual(AppStrings.string("alert_cancel", language: "ru"), "Отмена")
        XCTAssertEqual(AppStrings.string("alert_cancel", language: "xx"), "Cancel")
        XCTAssertEqual(AppStrings.string("no_such_key_in_any_table", language: "ru"), "no_such_key_in_any_table")
        XCTAssertEqual(PushPreviewText.strings("xx").newMessage, "New message")
        // Swedish is no language of the set (so none of the bundle): its words are English, counted by its rules.
        XCTAssertEqual(PushPreviewText.albumTitle(count: 3, videos: 1, language: "sv"), "Album: 2 photos, 1 video")
    }

    // MARK: - Direction

    /// Arabic, Urdu, Persian, Pashto and, since 09.12.2026, Punjabi in Shahmukhi (pa-Arab), Sindhi and Uyghur are written
    /// right to left, the views laid out so and the window told so; the others left to right.
    func testTheRightToLeftLanguagesOfTheSetMirror() {
        for code in ["ar", "ur", "fa", "ps", "pa-Arab", "sd", "ug"] {
            XCTAssertTrue(AppLanguage.isRightToLeft(code), code)
            XCTAssertEqual(AppLanguage.semanticContentAttribute(for: code), .forceRightToLeft, code)
        }
        for code in ["en", "ru", "zh", "hi", "tr", "ku", "yo", "pa", "pnb", "xx"] {
            XCTAssertFalse(AppLanguage.isRightToLeft(code), code)
            XCTAssertEqual(AppLanguage.semanticContentAttribute(for: code), .forceLeftToRight, code)
        }
        XCTAssertEqual(Set(AppLanguageList.codes.filter { AppLanguage.isRightToLeft($0) }), AppLanguageList.rightToLeft)

        guard #available(iOS 17.0, *) else {
            return
        }
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 480))
        AppLanguage.applyDirection(to: window, language: "fa")
        XCTAssertEqual(window.traitOverrides.layoutDirection, .rightToLeft)
        AppLanguage.applyDirection(to: window, language: "ps")
        XCTAssertEqual(window.traitOverrides.layoutDirection, .rightToLeft)
        AppLanguage.applyDirection(to: window, language: "en")
        XCTAssertEqual(window.traitOverrides.layoutDirection, .leftToRight)
    }

    /// The label of a key on a screen in a language written right to left keeps "#A1B2C3" as written (it read
    /// "A1B2C3#"); the label that travels in a forward's line and the one of tools/names stay as they were.
    func testTheLabelOfAKeyKeepsItsSignOnAScreenWrittenRightToLeft() {
        let key = String(repeating: "C3", count: 29) + "A1B2C3"
        let isolated = "\u{2068}#A1B2C3\u{2069}"
        XCTAssertEqual(KhandaqNames.shownFallbackLabel(publicKey: key, role: .member, language: "ar"), "عضو " + isolated)
        XCTAssertEqual(KhandaqNames.shownFallbackLabel(publicKey: key, role: .contact, language: "fa"),
                       AppStrings.string("name_fallback_contact", language: "fa") + " " + isolated)
        XCTAssertEqual(KhandaqNames.shownFallbackLabel(publicKey: key, role: .member, language: "en"), "Member #A1B2C3")
        XCTAssertEqual(KhandaqNames.shownFallbackLabel(publicKey: key, role: .contact, language: "ru"), "Контакт #A1B2C3")
        XCTAssertEqual(KhandaqNames.fallbackLabel(publicKey: key, role: .member, language: "ar"), "عضو #A1B2C3")
        AppLanguage.set("ar")
        XCTAssertEqual(NameDisplay.member(raw: nil, publicKey: key), "عضو " + isolated)
        XCTAssertEqual(NameDisplay.contact(nickname: nil, name: nil, publicKey: key), "جهة اتصال " + isolated)
        XCTAssertEqual(AirSystemLine.shownName("", key: key), "عضو " + isolated)
        AppLanguage.set("en")
        XCTAssertEqual(NameDisplay.member(raw: nil, publicKey: key), "Member #A1B2C3")
    }

    // MARK: - Digits

    /// Every language of the set writes the digits of the table, in the app and in the push extension alike.
    func testEveryLanguageOfTheSetWritesTheDigitsOfTheTable() {
        for language in AppLanguageList.codes {
            let zero = AppLanguageList.zeroDigits[language] ?? "?"
            XCTAssertEqual(AppDigits.zero(forLanguage: language), zero, language)
            for count in [0, 7, 1234] {
                XCTAssertEqual(PushPreviewText.number(count, language: language), AppDigits.number(count, language: language),
                               "\(language) \(count)")
            }
            XCTAssertEqual(AppDigits.zero(of: AppDigits.numbersLocale(language)), zero, language)
        }
        XCTAssertEqual(AppDigits.zero(forLanguage: "xx"), "0")
    }

    // MARK: - Words on the wire

    /// A forward's line travels: a device in a language every client reads writes it in its own words; any other writes
    /// it in English, and shows it on its screen in its own (German words of its own here: they stay off the wire).
    func testAForwardLineIsWrittenInWordsEveryClientReads() throws {
        try withGermanWords {
            let amina = ForwardHeaders.Header.named(name: "Amina", group: nil)
            XCTAssertEqual(ForwardHeaders.headerLine(amina, label: "", language: "de"), ForwardHeaders.mark + "Forwarded from Amina")
            XCTAssertEqual(ForwardHeaders.headerLine(.named(name: "", group: nil), label: "", language: "de"),
                           ForwardHeaders.mark + "Forwarded")
        }
        let mark = ForwardHeaders.mark
        let amina = ForwardHeaders.Header.named(name: "Amina", group: nil)
        let nobody = ForwardHeaders.Header.named(name: "", group: "Lessons")
        for writer in ["de", "fa", "hi", "en"] {
            XCTAssertEqual(ForwardHeaders.headerLine(amina, label: "", language: writer), mark + "Forwarded from Amina", writer)
            XCTAssertEqual(ForwardHeaders.headerLine(nobody, label: "", language: writer),
                           mark + "Forwarded" + ForwardHeaders.dot + "Lessons", writer)
        }
        XCTAssertEqual(ForwardHeaders.headerLine(amina, label: "", language: "ru"), mark + "Переслано от Amina")
        XCTAssertEqual(ForwardHeaders.headerLine(amina, label: "", language: "ar"), mark + "معاد توجيهها من Amina")
        XCTAssertEqual(ForwardHeaders.headerLine(.label(group: nil), label: "Member #A1B2C3", language: "fa"),
                       mark + "Forwarded from Member #A1B2C3")
        XCTAssertEqual(AppStrings.wireLanguage("fa"), "en")
        XCTAssertEqual(AppStrings.wireLanguage("zh"), "zh")
        XCTAssertEqual(AppStrings.wireLanguages, ["en", "ru", "ar", "zh"])
    }

    /// The quote of a reply to a file says its kind in words every client reads: English from a device in any other
    /// language, one with words of its own too; and so does the quote of an album.
    func testTheQuoteOfAFileIsWrittenInWordsEveryClientReads() throws {
        try withGermanWords {
            for (name, uti, english) in [("IMG_0001.jpg", "public.jpeg", "Photo"), ("clip.mp4", "public.mpeg-4", "Video"),
                                         ("song.mp3", "public.mp3", "Audio"), ("voice_E4954286.file.m4a", nil, "Voice message")] {
                XCTAssertEqual(MessageReplyHelper.replyPreviewLabel(fileName: name, filePath: nil, uti: uti, language: "de"), english)
            }
            XCTAssertEqual(MediaAlbumActions.quote(count: 2, videos: 0, language: "de"), "Album: 2 photos")
            XCTAssertEqual(MediaAlbumActions.quote(count: 3, videos: 1, language: "de"), "Album: 2 photos, 1 video")
            // On the screen the device keeps its own words.
            XCTAssertEqual(MediaAlbum.title(count: 2, videos: 0, language: "de"), "Fotoalbum: 2 Fotos")
        }
        func quote(_ name: String, _ uti: String?, _ language: String) -> String? {
            return MessageReplyHelper.replyPreviewLabel(fileName: name, filePath: nil, uti: uti, language: language)
        }
        for writer in ["de", "fa", "ps", "hi"] {
            XCTAssertEqual(quote("IMG_0001.jpg", "public.jpeg", writer), "Photo", writer)
            XCTAssertEqual(quote("clip.mp4", "public.mpeg-4", writer), "Video", writer)
            XCTAssertEqual(quote("song.mp3", "public.mp3", writer), "Audio", writer)
            XCTAssertEqual(quote("voice_E4954286.file.m4a", nil, writer), "Voice message", writer)
            XCTAssertEqual(quote("report.pdf", "com.adobe.pdf", writer), "report.pdf", writer)
        }
        XCTAssertEqual(quote("IMG_0001.jpg", "public.jpeg", "ru"), "Фото")
        XCTAssertEqual(quote("IMG_0001.jpg", "public.jpeg", "ar"), "صورة")
        XCTAssertEqual(quote("clip.mp4", "public.mpeg-4", "zh"), "视频")
    }
}

extension XCTestCase {
    /// Runs `body` while German, a language the bundle does not hold, has words of its own for what travels in a message
    /// (AppStrings.setTable): a writer that took its own words would write these, not English.
    func withGermanWords(_ body: () throws -> Void) throws {
        let words = [
            "chat_forwarded_from_format": "Weitergeleitet von %@", "chat_forwarded_noname": "Weitergeleitet",
            "media_label_photo": "Foto", "media_label_video": "Filmchen", "media_label_audio": "Ton",
            "voice_message_label": "Sprachnachricht", "push_album_photos": "%d Fotos", "push_album_videos": "%d Filme",
            "push_album_holds_format": "%1$@ und %2$@", "push_album_title_format": "Fotoalbum: %@",
            "name_fallback_contact": "Kontakt", "name_fallback_member": "Mitglied",
        ]
        try withWords(words, for: "de") {
            XCTAssertEqual(AppStrings.string("media_label_photo", language: "de"), "Foto", "the German words are not read")
            try body()
        }
    }

    /// Runs `body` while `language`, which the bundle does not hold, has `words` of its own (AppStrings.setTable).
    func withWords(_ words: [String: String], for language: String, _ body: () throws -> Void) throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("\(language)-\(UUID().uuidString).lproj")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let table = words.map { "\"\($0.key)\" = \"\($0.value)\";" }.joined(separator: "\n") + "\n"
        try table.write(to: folder.appendingPathComponent("Localizable.strings"), atomically: true, encoding: .utf8)
        AppStrings.setTable(Bundle(path: folder.path), for: language)
        defer {
            AppStrings.setTable(nil, for: language)
            try? FileManager.default.removeItem(at: folder)
        }
        try body()
    }
}

/// A view whose class overrides nothing (AppLanguagesTests): UIKit calls didMoveToWindow only on a class that overrides
/// it, and the direction of the tests must reach such a view too.
private final class PlainView: UIView {}
