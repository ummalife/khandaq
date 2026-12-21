// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 Counted nouns and dates in the language picked inside the app.

 The group header showed "3 members" with the noun in the wrong form in Russian and Arabic: each string
 had a single form, while both languages change the noun with the number. The strings go through
 String(localized:), the path the screens use, after switching the language the way the in-app picker
 does, without a restart, so the process language stays whatever the test host started with.
 */
class LocalizationTest: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
    }

    override func tearDown() {
        // Put back the test host's own language, stored and applied.
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    private func use(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    func testRussianMemberCountAgreesWithTheNumber() {
        use("ru")
        XCTAssertEqual(String(localized: "group_member_count_format", 1), "1 участник")
        XCTAssertEqual(String(localized: "group_member_count_format", 3), "3 участника")
        XCTAssertEqual(String(localized: "group_member_count_format", 5), "5 участников")
        XCTAssertEqual(String(localized: "group_member_count_format", 11), "11 участников")
        XCTAssertEqual(String(localized: "group_member_count_format", 21), "21 участник")
        XCTAssertEqual(String(localized: "group_member_count_format", 22), "22 участника")
    }

    /// KHANDAQ (UX-1, CNT-10): in Arabic-Indic digits, as every number of ours in Arabic.
    func testArabicMemberCountAgreesWithTheNumber() {
        use("ar")
        XCTAssertEqual(String(localized: "group_member_count_format", 1), "١ عضو")
        XCTAssertEqual(String(localized: "group_member_count_format", 2), "٢ عضوان")
        XCTAssertEqual(String(localized: "group_member_count_format", 3), "٣ أعضاء")
        XCTAssertEqual(String(localized: "group_member_count_format", 11), "١١ عضوًا")
        XCTAssertEqual(String(localized: "group_member_count_format", 100), "١٠٠ عضو")
    }

    func testEnglishSingularIsNotPlural() {
        use("en")
        XCTAssertEqual(String(localized: "group_member_count_format", 1), "1 member")
        XCTAssertEqual(String(localized: "group_member_count_format", 2), "2 members")
        XCTAssertEqual(String(localized: "group_delete_system_msgs_count_format", 1), "1 message")
    }

    func testTwoNumbersKeepTheirOrder() {
        use("ru")
        XCTAssertEqual(String(localized: "group_member_online_count_format", 3, 1), "3 участника, 1 в сети")
        XCTAssertEqual(String(localized: "group_member_online_count_format", 5, 2), "5 участников, 2 в сети")
        use("ar")
        XCTAssertEqual(String(localized: "group_member_online_count_format", 5, 2), "٥ أعضاء، ٢ متصل")
    }

    func testPluralInsideASentence() {
        use("ru")
        XCTAssertEqual(String(localized: "group_danger_footer_with_system_format", 2),
                       "Очистка истории удаляет сообщения локально. Можно отдельно удалить 2 системных сообщения.")
        use("ar")
        XCTAssertEqual(String(localized: "status_last_seen_minutes_ago", 5), "آخر اتصال قبل ٥ دقائق")
    }

    func testChineseStillReadsThePlainStrings() {
        // Chinese has no stringsdict: the .strings entry must keep working.
        use("zh")
        XCTAssertEqual(String(localized: "group_member_count_format", 3), "3名成员")
    }

    func testDatesFollowTheAppLanguageNotThePhone() {
        let phone = Locale(identifier: "en_US")
        XCTAssertEqual(AppLanguage.locale(forLanguage: "ru", system: phone).identifier, "ru_US")

        let formatter = DateFormatter()
        formatter.locale = AppLanguage.locale(forLanguage: "ru", system: phone)
        formatter.dateStyle = .medium
        formatter.timeStyle = .none
        formatter.doesRelativeDateFormatting = true
        XCTAssertEqual(formatter.string(from: Date()).lowercased(), "сегодня")
    }

    /// The forward header travels inside the message text, and the other clients look for its mark, so
    /// its mark and words come out as before (the name isolated on screen); the strings carry only the words
    /// (stage 3, item 9).
    func testForwardHeaderKeepsItsMarkInTheMessageText() {
        use("ru")
        // KHANDAQ (names, docs/NAMES.md §6.2): the name is isolated where it is shown; the text sent is not touched.
        XCTAssertEqual(MessageReplyHelper.normalizeForwardedHeader("\u{21AA} Переслано от Амина\nсалам"),
                       "\u{21AA} Переслано от \u{2068}Амина\u{2069}\nсалам")
        use("en")
        XCTAssertEqual(MessageReplyHelper.normalizeForwardedHeader("\u{21AA} Forwarded from (null)\nhi"),
                       "\u{21AA} Forwarded\nhi")
        XCTAssertEqual(ForwardHeaders.parse("\u{21AA} Forwarded from Amina\nhi")?.words, "hi")
    }

    /// The group video line formatted String(localized:)'s output a second time and lost the count and
    /// the name; it now hands both to String(localized:) the way ChatGroupController does.
    func testGroupVideoLineNamesTheCountAndThePerson() {
        use("ru")
        XCTAssertEqual(String(localized: "group_live_video_streams_format", UInt64(2), "Амина" as NSString), "Видео: 2\nАмина")
        use("zh")
        XCTAssertEqual(String(localized: "group_live_video_streams_format", UInt64(1), "Amina" as NSString), "视频：1\nAmina")
    }

    func testPhoneLocaleIsKeptWhenItSpeaksTheAppLanguage() {
        let phone = Locale(identifier: "en_GB")
        XCTAssertEqual(AppLanguage.locale(forLanguage: "en", system: phone), phone)
    }

    /// KHANDAQ (UX-1, CNT-10; DESIGN.md, Digits): Arabic writes its dates in Arabic-Indic digits whatever the phone and
    /// its region, and the other languages in 0 to 9, on an Arabic phone too.
    func testArabicDatesUseArabicIndicDigits() {
        let year = Date(timeIntervalSince1970: 1_790_000_000)
        func written(_ language: String, on phone: String) -> String {
            let formatter = DateFormatter()
            formatter.locale = AppLanguage.locale(forLanguage: language, system: Locale(identifier: phone))
            formatter.timeZone = TimeZone(identifier: "UTC")
            formatter.dateFormat = "yyyy"
            return formatter.string(from: year)
        }
        // An English phone; an Arabic one on the Gregorian calendar, in its own digits and set to 0 to 9; and Arabic ones
        // whose region writes 0 to 9.
        for phone in ["en_US", "ar_SA@calendar=gregorian", "ar_SA@calendar=gregorian;numbers=latn", "ar_MA", "ar_AE",
                      "ar_EG@numbers=latn"] {
            XCTAssertEqual(written("ar", on: phone), "٢٠٢٦", phone)
            XCTAssertEqual(written("en", on: phone), "2026", phone)
            XCTAssertEqual(written("ru", on: phone), "2026", phone)
        }
        // The phone's settings stay: its region, its calendar and its clock; only the digits are the language's.
        XCTAssertEqual(AppLanguage.locale(forLanguage: "ar", system: Locale(identifier: "en_US")).regionCode, "US")
        let phone = Locale(identifier: "ar_SA@calendar=islamic-umalqura;hours=h12;numbers=latn")
        for language in ["ar", "en"] {
            let locale = AppLanguage.locale(forLanguage: language, system: phone)
            let components = NSLocale.components(fromLocaleIdentifier: locale.identifier)
            XCTAssertEqual(locale.regionCode, "SA", language)
            XCTAssertEqual(locale.calendar.identifier, .islamicUmmAlQura, language)
            XCTAssertEqual(components["hours"], "h12", language)
            XCTAssertEqual(components["numbers"], language == "ar" ? "arab" : nil, language)
        }
        XCTAssertEqual(AppLanguage.locale(forLanguage: "ru", system: Locale(identifier: "en_US")).identifier, "ru_US")
    }

    /// KHANDAQ (task 25, docs/APP-LANGUAGES.md 3): a key the language in use lacks reads English, never the key, a
    /// count in English's forms. The language here is a table the test makes, with one key.
    func testAKeyTheLanguageLacksReadsEnglish() throws {
        use("en")
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("lacks-\(UUID().uuidString).lproj")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer {
            try? FileManager.default.removeItem(at: folder)
        }
        try "\"alert_cancel\" = \"Abbrechen\";\n".write(to: folder.appendingPathComponent("Localizable.strings"),
                                                        atomically: true, encoding: .utf8)
        Bundle.setLanguageBundle(Bundle(path: folder.path))
        XCTAssertEqual(String(localized: "alert_cancel"), "Abbrechen")
        XCTAssertEqual(String(localized: "error_ok_button"), "OK")
        XCTAssertEqual(String(localized: "group_member_count_format", 1), "1 member")
        XCTAssertEqual(String(localized: "group_member_count_format", 3), "3 members")
        XCTAssertEqual(String(localized: "no_such_key_in_any_table"), "no_such_key_in_any_table")
    }

    /// KHANDAQ (task 25): through String(localized:), the way every screen takes our words: in Arabic a text of ours that
    /// starts with a Latin word gets a right-to-left mark before it, one that starts in Arabic does not; in English none.
    func testOurWordsThatStartInLatinGetTheMarkOnTheirWayToTheScreen() throws {
        use("ar")
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("latin-\(UUID().uuidString).lproj")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer {
            try? FileManager.default.removeItem(at: folder)
        }
        try "\"latin\" = \"PIN %@\";\n\"arabic\" = \"رمز PIN\";\n".write(to: folder.appendingPathComponent("Localizable.strings"),
                                                                             atomically: true, encoding: .utf8)
        Bundle.setLanguageBundle(Bundle(path: folder.path))
        XCTAssertEqual(String(localized: "latin", "١٢٣٤"), "\u{200F}PIN ١٢٣٤")
        XCTAssertEqual(String(localized: "arabic"), "رمز PIN")
        use("en")
        XCTAssertEqual(String(localized: "chat_reply_self_name"), "You")
    }

    /// KHANDAQ (task 25): how long ago a contact was here, in the list, is a count with its forms in each language, as
    /// "last seen" is, so a language whose words change with the number can say so; English, Russian and Arabic keep
    /// their short units, the words of Android and the desktop, and Chinese its one form.
    func testHowLongAgoAContactWasHereIsACount() throws {
        for language in ["en", "ru", "ar"] {
            let path = try XCTUnwrap(Bundle.main.path(forResource: language, ofType: "lproj"), language)
            let table = try XCTUnwrap(NSDictionary(contentsOfFile: path + "/Localizable.stringsdict") as? [String: Any], language)
            for key in ["air_reach_minutes", "air_reach_hours", "air_reach_days"] {
                let entry = table[key] as? [String: Any]
                XCTAssertTrue((entry?["NSStringLocalizedFormatKey"] as? String)?.contains("%#@") == true, "\(language) \(key)")
            }
        }
        use("ru")
        XCTAssertEqual(String(localized: "air_reach_days", 1), "1 дн назад")
        XCTAssertEqual(String(localized: "air_reach_days", 5), "5 дн назад")
        XCTAssertEqual(String(localized: "air_reach_minutes", 21), "21 мин назад")
        XCTAssertEqual(AirRowCell.reachText(.away(secondsAgo: 2 * 86400)), "2 дн назад")
        use("ar")
        XCTAssertEqual(String(localized: "air_reach_minutes", 2), "منذ ٢ د")
        use("en")
        XCTAssertEqual(String(localized: "air_reach_hours", 1), "1 h ago")
        XCTAssertEqual(String(localized: "air_reach_days", 3), "3 d ago")
        use("zh")
        XCTAssertEqual(String(localized: "air_reach_days", 3), "3 天前")
    }

    /// KHANDAQ (task 25, docs/APP-LANGUAGES.md 2.6): the private messages a group holds unread agree with their number
    /// in Russian (one form for every number before, the plural of five for one).
    func testRussianPrivateUnreadAgreesWithTheNumber() {
        use("ru")
        XCTAssertEqual(String(localized: "group_chat_list_private_unread_format", 1), "1 личное непрочит.")
        XCTAssertEqual(String(localized: "group_chat_list_private_unread_format", 3), "3 личных непрочит.")
        XCTAssertEqual(String(localized: "group_chat_list_private_unread_format", 5), "5 личных непрочит.")
        XCTAssertEqual(String(localized: "group_chat_list_private_unread_format", 21), "21 личное непрочит.")
    }

    /// KHANDAQ (task 25, docs/APP-LANGUAGES.md 2.6): the bytes left and over the limit take Arabic's six forms (one
    /// form for every number before).
    func testArabicBytesLeftAndOverTakeTheirSixForms() {
        use("ar")
        let left = [0: "المتبقي: ٠ بايت", 1: "المتبقي: بايت واحد", 2: "المتبقي: بايتان", 5: "المتبقي: ٥ بايتات",
                    11: "المتبقي: ١١ بايت", 100: "المتبقي: ١٠٠ بايت"]
        for (count, words) in left {
            XCTAssertEqual(String(localized: "air_compose_bytes_left", count), words, "\(count)")
        }
        let over = [1: "أكثر من الحد ببايت واحد", 2: "أكثر من الحد ببايتين", 7: "أكثر من الحد بـ ٧ بايتات",
                    40: "أكثر من الحد بـ ٤٠ بايت"]
        for (count, words) in over {
            XCTAssertEqual(String(localized: "air_compose_bytes_over", count), words, "\(count)")
        }
    }

    // KHANDAQ (0.2.57, SPEC-community item 5): Report is in every language the actions of a message are in.
    func testReportIsInTheLanguagesOfTheOtherMessageActions() {
        let expected = ["en": "Report", "ru": "Пожаловаться", "ar": "إبلاغ", "zh": "举报"]
        for (language, word) in expected {
            use(language)
            XCTAssertEqual(String(localized: "chat_report_action"), word, language)
            XCTAssertNotEqual(String(localized: "chat_forward_action"), "chat_forward_action", language)
        }
    }

    // KHANDAQ (inbox #53, 29.11.2026): the counter of the steps of a search and the names of their buttons are in every
    // language of the app. KHANDAQ (inbox #181): with the button of the list of what the search found, in its two words.
    func testTheStepsOfASearchAreInEveryLanguage() {
        let expected = ["en": "2 of 12", "ru": "2 из 12", "ar": "٢ من ١٢", "zh": "第 2 条，共 12 条"]
        for (language, counter) in expected {
            use(language)
            XCTAssertEqual(ChatSearchSteps(count: 12, current: 1, mayFindOlder: false).counterText, counter, language)
            for key in ["chat_search_older", "chat_search_newer", "global_search_no_results", "chat_search_show_list",
                        "chat_search_show_chat"] {
                XCTAssertNotEqual(String(localized: key), key, "\(key) in \(language)")
            }
        }
        use("ru")
        XCTAssertEqual(String(localized: "chat_search_show_list"), "Показать списком")
        XCTAssertEqual(String(localized: "chat_search_show_chat"), "Показать в чате")
        use("en")
        XCTAssertEqual(String(localized: "chat_search_show_list"), "Show as list")
        XCTAssertEqual(String(localized: "chat_search_show_chat"), "Show in chat")
    }
}
