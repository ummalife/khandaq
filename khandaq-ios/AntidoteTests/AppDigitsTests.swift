// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (UX-1, CNT-10; design/DESIGN.md, Digits): the numbers the app writes, in the digits of its language: times,
 dates, lengths, counts and sizes in Arabic-Indic digits in Arabic, 0 to 9 in English and Russian, with the language
 switched while the app runs, as the picker in Settings does. What is a name, a key, a code or a field that takes a
 number stays in 0 to 9. The vectors of the desktop's airdigits_test, at the places of the iOS app.
 */
final class AppDigitsTests: XCTestCase {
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

    func testEachDigitIsWrittenInTheDigitsOfTheLanguage() {
        XCTAssertEqual(AppDigits.local("18:05", language: "ar"), "١٨:٠٥")
        // From the other digits of the Arabic script as well, and back to 0 to 9 after a switch.
        XCTAssertEqual(AppDigits.local("۱۸", language: "ar"), "١٨")
        XCTAssertEqual(AppDigits.local("١٨:٠٥", language: "ru"), "18:05")
        XCTAssertEqual(AppDigits.local("۱۸:۰۵", language: "en"), "18:05")
        // What is not a decimal digit stays: a letter, a superscript, a sign.
        XCTAssertEqual(AppDigits.local("x² +", language: "ar"), "x² +")
        // No separator of thousands: a count reads as one number.
        XCTAssertEqual(AppDigits.number(1234, language: "ar"), "١٢٣٤")
        XCTAssertEqual(AppDigits.number(1234, language: "en"), "1234")
        // A count written in either digits reads back; "99+" is not a count.
        XCTAssertEqual(AppDigits.integer("١٢٣٤"), 1234)
        XCTAssertEqual(AppDigits.integer("1234"), 1234)
        XCTAssertNil(AppDigits.integer("٩٩+"))
        XCTAssertNil(AppDigits.integer(nil))
    }

    func testCountsLengthsAndHoursFollowTheLanguageOfTheApp() {
        use("ar")

        XCTAssertEqual(AppDigits.number(6), "٦")
        XCTAssertEqual(MediaSeek.timeText(65), "١:٠٥")
        XCTAssertEqual(MediaSeek.timeText(3729), "١:٠٢:٠٩")
        XCTAssertEqual(MediaSeek.timeText(.nan), "٠:٠٠")
        XCTAssertEqual(AirCallText.duration(65), "١:٠٥")
        XCTAssertEqual(String(timeInterval: 65), "٠١:٠٥")
        XCTAssertEqual(badge(7), "٧")
        XCTAssertEqual(badge(120), "٩٩+")
        XCTAssertEqual(AirReactionChip(emoji: "\u{2764}\u{FE0F}", count: 3, own: false).text, "\u{2764}\u{FE0F} ٣")
        XCTAssertEqual(AirPinKey.numeral(7), "٧")

        let online = AirRowCell.reachText(.group(online: 6))
        XCTAssertTrue(holds(online, "٦") && !hasLatinDigit(online), online)
        let away = AirRowCell.reachText(.away(secondsAgo: 5 * 60))
        XCTAssertTrue(holds(away, "٥") && !hasLatinDigit(away), away)
        let header = AirGroupReach(peerCount: 7, knownMembers: 7, online: 6, connected: true).headerText
        XCTAssertTrue(holds(header, "٧") && holds(header, "٦") && !hasLatinDigit(header), header)
        let members = String(localized: "air_group_members_count", 7)
        XCTAssertTrue(holds(members, "٧") && !hasLatinDigit(members), members)
        let service = String(localized: "air_group_remove_system_format", 3)
        XCTAssertTrue(holds(service, "٣") && !hasLatinDigit(service), service)
        let album = String(localized: "media_album_counter_format", 2, 5)
        XCTAssertTrue(holds(album, "٢") && holds(album, "٥") && !hasLatinDigit(album), album)
        let transit = String(localized: "air_transit_format", 4)
        XCTAssertTrue(holds(transit, "٤") && !hasLatinDigit(transit), transit)

        let section = AirSectionHeaderView(reuseIdentifier: nil)
        section.configure(kind: .live, title: "Online", count: 12, animated: false)
        XCTAssertEqual(section.accessibilityLabel, "Online, ١٢")
    }

    /// What comes into our words as text stays as it is: a name, a file name, a code; a member's stand-in name keeps its
    /// number too.
    func testATextInOurWordsKeepsItsDigits() {
        use("ar")
        let file = String(localized: "air_tray_file_format", "Report 2026.pdf", AirByteSize.text(12_600_000))
        XCTAssertTrue(holds(file, "Report 2026.pdf") && holds(file, "١٢٫٦"), file)
        let header = String(localized: "air_group_header_format", "Group 1", 4)
        XCTAssertTrue(holds(header, "Group 1") && holds(header, "٤"), header)
        let code = String(localized: "error_details_format", "ProfileOpening 5")
        XCTAssertTrue(holds(code, "ProfileOpening 5"), code)

        let peer = NameDisplay.member(raw: nil, publicKey: nil, peerId: 7)
        XCTAssertTrue(holds(peer, "7") && !hasArabicDigit(peer), peer)
        XCTAssertEqual(KhandaqNames.fallbackLabel(publicKey: String(repeating: "A1", count: 32), role: .member, language: "ar"),
                       "عضو #A1A1A1")
    }

    /// KHANDAQ (task 25): a value put into our words in a language written right to left stands isolated (FSI, PDI) when
    /// the sentence could move it, so its signs and punctuation keep their place: "-30dB" did not read "30dB-", nor
    /// "#A1B2C3" "A1B2C3#", nor a file name "jpg.photo". Words of the language stay as they are; a value isolated already
    /// is not isolated twice; a language written left to right takes it as it is.
    func testAValueInARightToLeftSentenceStandsIsolated() {
        let fsi = "\u{2068}"
        let pdi = "\u{2069}"
        XCTAssertEqual(AppDigits.format("القيمة %@ والمفتاح %@", locale: nil, arguments: ["-30dB", "#A1B2C3"], language: "ar"),
                       "القيمة " + fsi + "-30dB" + pdi + " والمفتاح " + fsi + "#A1B2C3" + pdi)
        XCTAssertEqual(AppDigits.format("مقدار %2$@ برای %1$@", locale: nil, arguments: ["#A1B2C3", "-30dB"], language: "fa"),
                       "مقدار " + fsi + "-30dB" + pdi + " برای " + fsi + "#A1B2C3" + pdi)
        XCTAssertEqual(AppDigits.format("%@ (%d)", locale: nil, arguments: ["photo.jpg", 5], language: "ur"),
                       fsi + "photo.jpg" + pdi + " (5)")
        XCTAssertEqual(AppDigits.format("%@", locale: nil, arguments: [fsi + "Amina" + pdi], language: "ar"), fsi + "Amina" + pdi)
        // Words of the language and a number of its digits stay as they are: the sentence does not move them.
        XCTAssertEqual(AppDigits.format("%1$@، %2$@", locale: nil, arguments: ["المؤسس", "غير متصل"], language: "ar"),
                       "المؤسس، غير متصل")
        XCTAssertEqual(AppDigits.format("%@ م.ب", locale: nil, arguments: ["١٫٣"], language: "ar"), "١٫٣ م.ب")
        // A sentence whose letters were all in the text put in keeps the direction they gave it.
        XCTAssertEqual(AppDigits.format("%@", locale: nil, arguments: ["-٣٠ ديسيبل"], language: "ar"),
                       "\u{200F}" + fsi + "-٣٠ ديسيبل" + pdi)
        XCTAssertEqual(AppDigits.format("Value %@ of %@", locale: nil, arguments: ["-30dB", "#A1B2C3"], language: "en"),
                       "Value -30dB of #A1B2C3")
        use("ar")
        let file = String(localized: "air_tray_file_format", "photo.jpg", AirByteSize.text(12_600_000))
        XCTAssertTrue(holds(file, fsi + "photo.jpg" + pdi), file)
        use("en")
        XCTAssertFalse(String(localized: "air_tray_file_format", "photo.jpg", AirByteSize.text(12_600_000)).contains(fsi))
    }

    /// KHANDAQ (task 25, as the desktop's d05be5998): our words that start with a Latin word read right to left in a
    /// language written right to left: a right-to-left mark goes before them, as a label takes the direction of the first
    /// letter it meets ("PIN" first laid the sentence out left to right, its full stop at the right). A place of a text put
    /// in is not our words: a Latin name first is no reason; nor are a digit or words that start right to left; and a
    /// language written left to right gets no mark.
    func testOurWordsThatStartInLatinReadRightToLeft() {
        let rlm = "\u{200F}"
        XCTAssertEqual(AppDigits.format("PIN ناسم دی.", locale: nil, arguments: [], language: "ps"), rlm + "PIN ناسم دی.")
        XCTAssertEqual(AppDigits.format("Khandaq را باز کنید", locale: nil, arguments: [], language: "fa"),
                       rlm + "Khandaq را باز کنید")
        XCTAssertEqual(AppDigits.format("%d PIN کوډونه", locale: nil, arguments: [4], language: "ps"), rlm + "۴ PIN کوډونه")
        XCTAssertEqual(AppDigits.format("Plex %@", locale: nil, arguments: ["عربي"], language: "ar"), rlm + "Plex عربي")
        XCTAssertEqual(AppDigits.format("رمز PIN", locale: nil, arguments: [], language: "fa"), "رمز PIN")
        XCTAssertEqual(AppDigits.format("%@ گروه را ساخت", locale: nil, arguments: ["Bilal"], language: "fa"),
                       "\u{2068}Bilal\u{2069} گروه را ساخت")
        XCTAssertEqual(AppDigits.format("%d%%", locale: nil, arguments: [5], language: "fa"), "۵%")
        XCTAssertEqual(AppDigits.format("PIN code", locale: nil, arguments: [], language: "en"), "PIN code")
    }

    /// KHANDAQ (task 25, docs/APP-LANGUAGES.md 2.5, decided): Arabic in Arabic-Indic digits, Persian and Pashto in
    /// Extended Arabic-Indic, Bengali, Urdu, Hindi and English in 0 to 9; the extension's own count writes the same, and
    /// so do the dates of the app, whatever the phone and its region.
    func testTheDigitsOfEachLanguageAreThoseOfTheTable() {
        let zeros: [String: Unicode.Scalar] = ["ar": "\u{0660}", "fa": "\u{06F0}", "ps": "\u{06F0}", "bn": "0", "ur": "0",
                                               "hi": "0", "en": "0"]
        let counts = ["ar": "١٢٣٤", "fa": "۱۲۳۴", "ps": "۱۲۳۴", "bn": "1234", "ur": "1234", "hi": "1234", "en": "1234"]
        for (language, zero) in zeros {
            XCTAssertEqual(AppDigits.zero(forLanguage: language), zero, language)
            XCTAssertEqual(AppDigits.number(1234, language: language), counts[language], language)
            XCTAssertEqual(PushPreviewText.number(1234, language: language), counts[language], language)
        }
        XCTAssertEqual(AppDigits.local("18:05", language: "fa"), "۱۸:۰۵")
        XCTAssertEqual(AppDigits.local("١٨:٠٥", language: "ps"), "۱۸:۰۵")
        XCTAssertEqual(AppDigits.local("۱۸:۰۵", language: "ur"), "18:05")

        let year = Date(timeIntervalSince1970: 1_790_000_000)
        func written(_ language: String, on phone: String) -> String {
            let formatter = DateFormatter()
            formatter.locale = AppLanguage.locale(forLanguage: language, system: Locale(identifier: phone))
            formatter.calendar = Calendar(identifier: .gregorian)
            formatter.timeZone = TimeZone(identifier: "UTC")
            formatter.dateFormat = "yyyy"
            return formatter.string(from: year)
        }
        for phone in ["en_US", "fa_IR", "ur_IN", "ar_SA", "hi_IN", "uz_AF"] {
            XCTAssertEqual(written("fa", on: phone), "۲۰۲۶", phone)
            XCTAssertEqual(written("ps", on: phone), "۲۰۲۶", phone)
            XCTAssertEqual(written("ur", on: phone), "2026", phone)
            XCTAssertEqual(written("hi", on: phone), "2026", phone)
            XCTAssertEqual(written("bn", on: phone), "2026", phone)
        }
        // Uzbek on a phone in Afghanistan, whose region writes Extended Arabic-Indic: 0 to 9, as the table says.
        XCTAssertEqual(written("uz", on: "uz_AF"), "2026")
    }

    /// The words of an album, in the app and in the push the extension words, write its counts in the digits of the
    /// language, after a switch as well; the extension writes them itself, as AppDigits does in the app.
    func testTheWordsOfAnAlbumCountInTheDigitsOfTheLanguage() {
        for language in PushPreviewText.languages {
            for count in [0, 1, 7, 13, 20, 1234] {
                XCTAssertEqual(PushPreviewText.number(count, language: language),
                               AppDigits.number(count, language: language), "\(language) \(count)")
            }
        }
        use("ar")
        XCTAssertEqual(MediaAlbum.title(count: 20, videos: 7), "ألبوم: ١٣ صورة، ٧ فيديوهات")
        XCTAssertEqual(MediaAlbum.holds(count: 5, videos: 0), "٥ صور")
        use("en")
        XCTAssertEqual(MediaAlbum.title(count: 20, videos: 7), "Album: 13 photos, 7 videos")
        use("ru")
        XCTAssertEqual(MediaAlbum.holds(count: 5, videos: 2), "3 фото, 2 видео")
    }

    func testDatesTimesAndSizesFollowTheLanguageOfTheApp() {
        use("ar")
        let calendar = Calendar.current
        let evening = date(2026, 11, 11, 18, 5, in: calendar)

        XCTAssertEqual(DateFormatter(type: .time).string(from: evening), "١٨:٠٥")
        let mark = AirDayMark.text(for: date(2026, 11, 2, 9, 0, in: calendar), now: evening, locale: AppLanguage.locale,
                                   calendar: calendar)
        XCTAssertTrue(holds(mark, "٢") && !hasLatinDigit(mark), mark)
        let footer = ChatMessageMenuFooter.moment(date(2026, 11, 11, 18, 5, in: calendar), now: evening, calendar: calendar,
                                                  locale: AppLanguage.locale)
        XCTAssertFalse(footer.isEmpty || hasLatinDigit(footer), footer)
        let short = DateFormatter(type: .dateAndTime).string(from: evening)
        XCTAssertFalse(hasLatinDigit(short), short)

        // The digits and the decimal mark of the language, as Android and the desktop write a size.
        let size = AirByteSize.text(12_600_000)
        XCTAssertTrue(holds(size, "١٢٫٦") && !hasLatinDigit(size), size)
        let speed = VoicePlaybackSpeed.text(for: 1.5)
        XCTAssertTrue(holds(speed, "١٫٥") && !hasLatinDigit(speed), speed)
    }

    /// A switch of the language while the app runs: from Arabic to English and Russian, 0 to 9 again, and back.
    func testEnglishAndRussianKeepZeroToNineAfterArabic() {
        let evening = date(2026, 11, 11, 18, 5, in: Calendar.current)
        use("ar")
        XCTAssertEqual(DateFormatter(type: .time).string(from: evening), "١٨:٠٥")

        use("en")
        XCTAssertEqual(AppDigits.number(6), "6")
        XCTAssertEqual(MediaSeek.timeText(65), "1:05")
        XCTAssertEqual(AirCallText.duration(65), "1:05")
        XCTAssertEqual(badge(120), "99+")
        XCTAssertEqual(AirRowCell.reachText(.group(online: 6)), "6 online")
        XCTAssertEqual(DateFormatter(type: .time).string(from: evening), "18:05")
        XCTAssertFalse(hasArabicDigit(AirByteSize.text(12_600_000)))

        use("ru")
        XCTAssertEqual(String(localized: "group_member_count_format", 5), "5 участников")
        XCTAssertEqual(DateFormatter(type: .time).string(from: evening), "18:05")
        let size = AirByteSize.text(12_600_000)
        XCTAssertTrue(holds(size, "12,6") && !hasArabicDigit(size), size)

        use("ar")
        XCTAssertEqual(AppDigits.number(6), "٦")
        XCTAssertEqual(DateFormatter(type: .time).string(from: evening), "١٨:٠٥")
    }
}

// MARK: - Fixtures

private extension AppDigitsTests {
    func use(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    /// Whether `part` stands in `text` code point for code point. A plain search (contains, range(of:)) of a text that
    /// holds Arabic finds "٧" where "7" stands, and the reverse.
    func holds(_ text: String, _ part: String) -> Bool {
        return text.range(of: part, options: .literal) != nil
    }

    /// Whether the text holds a digit from 0 to 9.
    func hasLatinDigit(_ text: String) -> Bool {
        return text.unicodeScalars.contains { $0.value >= 0x30 && $0.value <= 0x39 }
    }

    /// Whether the text holds an Arabic-Indic or an Extended Arabic-Indic digit.
    func hasArabicDigit(_ text: String) -> Bool {
        return text.unicodeScalars.contains { (0x660...0x669).contains($0.value) || (0x6F0...0x6F9).contains($0.value) }
    }

    func date(_ year: Int, _ month: Int, _ day: Int, _ hour: Int, _ minute: Int, in calendar: Calendar) -> Date {
        return calendar.date(from: DateComponents(year: year, month: month, day: day, hour: hour, minute: minute))!
    }

    /// What the unread badge of a row shows for `count`.
    func badge(_ count: Int) -> String? {
        let badge = AirCountBadge()
        badge.setCount(count, animated: false)
        return badge.subviews.compactMap { $0 as? AirRollingLabel }.first?.text
    }
}
