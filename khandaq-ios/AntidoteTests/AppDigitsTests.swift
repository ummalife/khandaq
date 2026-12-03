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

        // The ":00" of the words too, or one hour reads "١٨:00"; and the "24" of the words.
        let hours = String(localized: "air_day_range_format", 18, 21)
        XCTAssertTrue(holds(hours, "١٨:٠٠") && holds(hours, "٢١:٠٠") && !hasLatinDigit(hours), hours)
        let best = String(localized: "air_dossier_best_format", 18, 21)
        XCTAssertTrue(holds(best, "١٨:٠٠") && !hasLatinDigit(best), best)
        let day = String(localized: "air_day_title")
        XCTAssertTrue(holds(day, "٢٤") && !hasLatinDigit(day), day)
        var online18to21 = [Bool](repeating: false, count: 24)
        online18to21[18] = true
        online18to21[19] = true
        online18to21[20] = true
        let spoken = AirDayStrip(online: online18to21, nowHour: 21).spokenText(locale: AppLanguage.locale, nowOnline: false)
        XCTAssertTrue(holds(spoken, "١٨:٠٠") && !hasLatinDigit(spoken), spoken)
        XCTAssertEqual(axis(), ["٠", "٦", "١٢", "١٨", "٢٤"])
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
        let since = AirPresenceLine.text(reach: .direct, onlineSince: evening, isTyping: false,
                                         time: DateFormatter(type: .time).string(from:))
        XCTAssertTrue(holds(since, "١٨:٠٥") && !hasLatinDigit(since), since)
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
        XCTAssertEqual(axis(), ["0", "6", "12", "18", "24"])
        XCTAssertFalse(hasArabicDigit(AirByteSize.text(12_600_000)))

        use("ru")
        XCTAssertEqual(String(localized: "group_member_count_format", 5), "5 участников")
        XCTAssertEqual(DateFormatter(type: .time).string(from: evening), "18:05")
        let hours = String(localized: "air_day_range_format", 18, 21)
        XCTAssertTrue(holds(hours, "18") && holds(hours, "21") && !hasArabicDigit(hours), hours)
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

    /// The hours under the tall day strip, from the left.
    func axis() -> [String] {
        let axis = AirDayAxisView()
        return axis.subviews.compactMap { ($0 as? UILabel)?.text }
    }
}
