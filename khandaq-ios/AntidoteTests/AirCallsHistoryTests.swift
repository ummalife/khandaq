// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import XCTest
@testable import Antidote

/**
 The rows of the Calls tab (redesign v2, C07) as plain values, by the rules of Android's AirCallHistory: what an entry
 of a conversation says of a call, the order of the rows and their days, the words and the length apart, the glyph,
 what VoiceOver hears and what the empty tab says.
 */
class AirCallsHistoryTests: XCTestCase {
    private typealias Rows = AirCallsHistoryRows

    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    /// A zone three hours east of UTC with no summer time: a day of the tab is a day there, not in UTC.
    private let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Europe/Istanbul")!
        return calendar
    }()

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        use("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - An entry

    func testAnEntrySaysWhatItsCallWasAndWhoCalled() {
        let theirs = entry(answered: true, duration: 252, outgoing: false)
        XCTAssertEqual(theirs.outcome, .answered)
        XCTAssertFalse(theirs.outgoing)
        XCTAssertEqual(theirs.duration, 252)

        let ours = entry(answered: true, duration: 1473, outgoing: true)
        XCTAssertEqual(ours.outcome, .answered)
        XCTAssertTrue(ours.outgoing)

        // Theirs that nobody answered here is missed; ours that nobody answered there had no answer.
        XCTAssertEqual(entry(answered: false, outgoing: false).outcome, .missed)
        XCTAssertEqual(entry(answered: false, outgoing: true).outcome, .noAnswer)
        // A call nobody answered has no length, whatever the store holds.
        XCTAssertEqual(entry(answered: false, duration: 12, outgoing: true).duration, 0)
    }

    func testAnEntryWithNoPersonToNameIsLeftOut() {
        let call = OCTMessageCall()
        call.callEvent = .answered
        call.callDuration = 60
        for key in [nil, "", "  "] as [String?] {
            XCTAssertNil(Rows.entry(id: "m", chatId: "c", personKey: key, date: Date(), call: call, outgoing: true))
        }
        let kept = Rows.entry(id: "m", chatId: "c", personKey: "A1B2", date: Date(), call: call, outgoing: true)
        XCTAssertEqual(kept?.personKey, "A1B2")
        XCTAssertEqual(kept?.chatId, "c")
    }

    // MARK: - Order and days

    func testTheRowsAreNewestFirstInAnOrderThatHolds() {
        let older = entry(id: "a", date: at(15, 9, 0))
        let newer = entry(id: "b", date: at(16, 11, 0))
        let sameMomentLow = entry(id: "c", date: at(16, 10, 0))
        let sameMomentHigh = entry(id: "d", date: at(16, 10, 0))
        let rows = Rows.rows([older, sameMomentLow, newer, sameMomentHigh])
        XCTAssertEqual(rows.map { $0.id }, ["b", "d", "c", "a"])
        XCTAssertEqual(Rows.rows(rows.reversed()).map { $0.id }, ["b", "d", "c", "a"])
        XCTAssertEqual(Rows.rows([]), [])
    }

    func testTheTabReadsAtMostItsRows() {
        let start = at(1, 0, 0)
        let many = (0...Rows.maxRows).map { entry(id: String(format: "%04d", $0), date: start.addingTimeInterval(Double($0))) }
        let rows = Rows.rows(many)
        XCTAssertEqual(rows.count, Rows.maxRows)
        XCTAssertEqual(rows.first?.id, String(format: "%04d", Rows.maxRows))
        // The oldest is the one left out.
        XCTAssertFalse(rows.contains { $0.id == "0000" })
    }

    func testADayIsACalendarDayOfThePhonesZone() {
        let lateToday = entry(id: "1", date: at(16, 0, 10))
        let lastNight = entry(id: "2", date: at(15, 23, 50))
        let morning = entry(id: "3", date: at(15, 8, 0))
        let lastWeek = entry(id: "4", date: at(9, 12, 0))
        let days = Rows.days(Rows.rows([morning, lastWeek, lastNight, lateToday]), calendar: calendar)
        XCTAssertEqual(days.map { $0.entries.map { $0.id } }, [["1"], ["2", "3"], ["4"]])
        XCTAssertEqual(days.map { $0.date }, [lateToday.date, lastNight.date, lastWeek.date])
        // Ten to midnight and ten past it there are one evening in UTC: the zone of the phone splits them.
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(identifier: "UTC")!
        XCTAssertEqual(Rows.days([lateToday, lastNight], calendar: utc).count, 1)
        XCTAssertEqual(Rows.days([lateToday, lastNight], calendar: calendar).count, 2)
        XCTAssertEqual(Rows.days([], calendar: calendar), [])
    }

    func testADayIsHeadedTodayYesterdayOrItsDate() {
        let now = at(16, 12, 0)
        let english = Locale(identifier: "en_US")
        func title(_ date: Date) -> String {
            return Rows.title(of: Rows.Day(date: date, entries: []), now: now, locale: english, calendar: calendar)
        }
        XCTAssertEqual(title(at(16, 0, 10)), "Today")
        XCTAssertEqual(title(at(15, 23, 50)), "Yesterday")
        XCTAssertEqual(title(at(9, 12, 0)), "December 9")
        XCTAssertEqual(title(at(30, 12, 0, month: 11, year: 2025)), "November 30, 2025")

        use("ru")
        XCTAssertEqual(title(at(16, 9, 0)), "Сегодня")
        XCTAssertEqual(title(at(15, 9, 0)), "Вчера")
    }

    // MARK: - What a row shows

    func testTheGlyphTellsAMissedCallApartThenTheWay() {
        XCTAssertEqual(Rows.glyph(entry(answered: false, outgoing: false)), .missed)
        XCTAssertEqual(Rows.glyph(entry(answered: false, outgoing: true)), .outgoing)
        XCTAssertEqual(Rows.glyph(entry(answered: true, outgoing: false)), .incoming)
        XCTAssertEqual(Rows.glyph(entry(answered: true, outgoing: true)), .outgoing)
        // Only a missed call takes the danger colour, and its words say it too.
        XCTAssertTrue(Rows.danger(entry(answered: false, outgoing: false)))
        XCTAssertFalse(Rows.danger(entry(answered: false, outgoing: true)))
        XCTAssertFalse(Rows.danger(entry(answered: true, outgoing: false)))
    }

    func testTheWordsOfARow() {
        XCTAssertEqual(Rows.words(entry(answered: false, outgoing: false)), "Missed call")
        XCTAssertEqual(Rows.words(entry(answered: false, outgoing: true)), "No answer")
        XCTAssertEqual(Rows.words(entry(answered: true, outgoing: false)), "Incoming call")
        XCTAssertEqual(Rows.words(entry(answered: true, outgoing: true)), "Outgoing call")

        use("ru")
        XCTAssertEqual(Rows.words(entry(answered: true, outgoing: true)), "Исходящий звонок")
        XCTAssertEqual(Rows.words(entry(answered: false, outgoing: false)), "Пропущенный звонок")
        use("ar")
        XCTAssertEqual(Rows.words(entry(answered: true, outgoing: true)), "مكالمة صادرة")
        use("zh")
        XCTAssertEqual(Rows.words(entry(answered: true, outgoing: true)), "呼出通话")
    }

    func testTheLengthStandsApartInTheAppsDigits() {
        XCTAssertEqual(Rows.length(entry(answered: true, duration: 252, outgoing: false)), "4:12")
        XCTAssertEqual(Rows.length(entry(answered: true, duration: 3729, outgoing: true)), "1:02:09")
        XCTAssertNil(Rows.length(entry(answered: false, outgoing: false)))
        XCTAssertNil(Rows.length(entry(answered: false, outgoing: true)))

        use("ar")
        XCTAssertEqual(Rows.length(entry(answered: true, duration: 252, outgoing: false)), "٤:١٢")

        // The words never carry the length nor a joining glyph; the row shows the length after the app's separator
        // (redesign v2, W6, as Android's d9edd7003), and VoiceOver hears it alone.
        use("en")
        let answered = entry(answered: true, duration: 252, outgoing: true)
        XCTAssertFalse(Rows.words(answered).contains("4:12"))
        for glyph in ["\u{00B7}", "\u{2022}", "\u{2013}", "\u{2014}", "\u{2026}"] {
            XCTAssertFalse(Rows.words(answered).contains(glyph))
        }
        XCTAssertEqual(Rows.lengthShown(answered), ForwardHeaders.dot + "4:12")
        XCTAssertEqual(ForwardHeaders.dot, " \u{00B7} ", "the app's separator")
        XCTAssertNil(Rows.lengthShown(entry(answered: false, outgoing: false)))
    }

    /// KHANDAQ (19.12.2026, the RTL audit): in a language written right to left the length runs right to left as the
    /// row does: the dot stands next to the words and the digits at the far end, read from the right. Without a letter
    /// its label ran left to right: the dot at the far end and the digits against the words.
    func testTheLengthRunsAsTheRowDoesRightToLeft() throws {
        use("ar")
        let answered = entry(answered: true, duration: 725, outgoing: false)
        let shown = try XCTUnwrap(Rows.lengthShown(answered))
        XCTAssertEqual(shown, "\u{200F}" + ForwardHeaders.dot + "١٢:٠٥")
        XCTAssertEqual(Rows.lengthShown(answered, rightToLeft: false), ForwardHeaders.dot + "١٢:٠٥")
        // Laid out on its own, as the row's label lays it: the runs of the line in the order they are drawn, from the
        // left, the digits first and the dot after them, at the right, next to the words.
        XCTAssertEqual(try drawnOrder(of: shown), ["١٢:٠٥", "\u{00B7}"], "the dot does not stand between the words and the digits")
        XCTAssertEqual(try drawnOrder(of: ForwardHeaders.dot + "١٢:٠٥"), ["\u{00B7}", "١٢:٠٥"],
                       "without the mark the dot stood at the far end")
        use("en")
        XCTAssertEqual(Rows.lengthShown(answered), ForwardHeaders.dot + "12:05", "left to right, as before")
    }

    func testVoiceOverHearsTheNameTheWordsTheLengthAndTheTime() {
        let answered = entry(answered: true, duration: 252, outgoing: false)
        XCTAssertEqual(Rows.spoken(name: "Amina", words: Rows.words(answered), length: Rows.length(answered), time: "14:05"),
                       "\u{2068}Amina\u{2069}, Incoming call, 4:12, 14:05")
        let missed = entry(answered: false, outgoing: false)
        XCTAssertEqual(Rows.spoken(name: "Amina", words: Rows.words(missed), length: Rows.length(missed), time: "9:41"),
                       "\u{2068}Amina\u{2069}, Missed call, 9:41")
        // No name, and no time: the parts left are said without empty commas.
        XCTAssertEqual(Rows.spoken(name: nil, words: "No answer", length: nil, time: ""), "No answer")
        XCTAssertEqual(Rows.spoken(name: " ", words: "No answer", length: "", time: "9:41"), "No answer, 9:41")
    }

    func testTheEmptyTabSaysSo() {
        XCTAssertEqual(Rows.emptyText(), "No calls yet")
        use("ru")
        XCTAssertEqual(Rows.emptyText(), "Звонков пока нет")
        use("ar")
        XCTAssertEqual(Rows.emptyText(), "لا توجد مكالمات بعد")
        use("zh")
        XCTAssertEqual(Rows.emptyText(), "暂无通话")
    }

    // MARK: - Helpers

    /// The dot and the digits of a length in the order CoreText draws them from the left (its runs are in visual order).
    private func drawnOrder(of shown: String) throws -> [String] {
        let line = CTLineCreateWithAttributedString(NSAttributedString(string: shown, attributes: [.font: UIFont.systemFont(ofSize: 15)]))
        let runs = CTLineGetGlyphRuns(line) as? [CTRun] ?? []
        let text = shown as NSString
        let parts = ["\u{00B7}", "١٢:٠٥"]
        let firstRun: [String: Int] = Dictionary(uniqueKeysWithValues: try parts.map { part in
            let at = text.range(of: part).location
            let run = try XCTUnwrap(runs.firstIndex { run in
                let range = CTRunGetStringRange(run)
                return at >= range.location && at < range.location + range.length
            }, "no run holds \(part)")
            return (part, run)
        })
        return parts.sorted { firstRun[$0, default: 0] < firstRun[$1, default: 0] }
    }

    private func entry(id: String = "m", date: Date = Date(timeIntervalSince1970: 1_800_000_000), answered: Bool = true,
                       duration: TimeInterval = 60, outgoing: Bool = true) -> Rows.Entry {
        let call = OCTMessageCall()
        call.callEvent = answered ? .answered : .unanswered
        call.callDuration = duration
        return Rows.entry(id: id, chatId: "chat-" + id, personKey: "KEY", date: date, call: call, outgoing: outgoing)!
    }

    /// A moment of the test's zone.
    private func at(_ day: Int, _ hour: Int, _ minute: Int, month: Int = 12, year: Int = 2026) -> Date {
        return calendar.date(from: DateComponents(year: year, month: month, day: day, hour: hour, minute: minute))!
    }

    private func use(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }
}
