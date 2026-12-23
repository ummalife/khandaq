// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (accessibility B, APP-12, docs/SPOKEN.md): what VoiceOver hears between the parts of one text is the
/// punctuation of the app's language, the comma, the colon and the full stop its own lines already show, as Android's
/// SpokenJoinTest holds it there. That no place writes a separator of its own is held by
/// scripts/check-ios-spoken-joins.py.
final class SpokenJoinTests: XCTestCase {
    /// A separator, then a line of the same language that already shows it between its two places.
    private static let same: [(KeyPath<SpokenJoin, String>, String)] = [
        (\SpokenJoin.parts, "air_group_member_status_format"),
        (\SpokenJoin.afterLabel, "settings_colours_warning"),
        (\SpokenJoin.sentences, "air_signin_screen_title"),
    ]

    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testEveryLanguageHasTheThreeSeparatorsItsOwnLinesShow() {
        XCTAssertTrue(Set(AppLanguage.supportedCodes).isSuperset(of: ["en", "ar", "fa", "ur", "ja", "zh", "am", "bn"]))
        for language in AppLanguage.supportedCodes {
            speak(language)
            let join = SpokenJoin.current
            for (separator, line) in Self.same {
                let said = join[keyPath: separator]
                XCTAssertFalse(said.isEmpty || said.contains("%"), "\(language) \(line)")
                // The line's format as the language writes it, filled plainly: String(localized:) would isolate the
                // parts in a language written right to left.
                let format = NSLocalizedString(line, tableName: nil, bundle: Bundle.main, value: "", comment: "")
                XCTAssertEqual("A" + said + "B", String(format: format, "A", "B"), "\(language) \(line)")
            }
        }
    }

    func testTheLanguageOfTheAppGivesItsCommaColonAndFullStop() {
        said("en", ", ", ": ", ". ")
        said("ru", ", ", ": ", ". ")
        said("ar", "\u{060C} ", ": ", ". ")
        said("fa", "\u{060C} ", ": ", ". ")
        said("ur", "\u{060C} ", ": ", "\u{06D4} ")
        said("pa-Arab", "\u{060C} ", ": ", "\u{06D4} ")
        said("ja", "\u{3001}", "\u{FF1A}", "\u{3002}")
        said("zh", "\u{FF0C}", "\u{FF1A}", "\u{3002}")
        said("am", "\u{1363} ", "\u{1366} ", "\u{1362} ")
        said("bn", ", ", ": ", "\u{0964} ")
        said("fr", ", ", "\u{00A0}: ", ". ")
    }

    func testAChangeOfTheLanguageIsHeardAtOnce() {
        speak("en")
        XCTAssertEqual(SpokenJoin.current, SpokenJoin.english)
        speak("ja")
        XCTAssertEqual(SpokenJoin.current, SpokenJoin(parts: "\u{3001}", afterLabel: "\u{FF1A}", sentences: "\u{3002}"))
        speak("en")
        XCTAssertEqual(SpokenJoin.current, SpokenJoin.english)
    }

    func testAFormatThatIsNotTwoPlacesAroundASeparatorLeavesTheEnglishOne() {
        XCTAssertEqual(SpokenJoin.english, SpokenJoin(parts: ", ", afterLabel: ": ", sentences: ". "))
        // "|" stands for the English separator, so that a format read anyway shows.
        XCTAssertEqual(SpokenJoin.between("%1$@\u{060C} %2$@", otherwise: "|"), "\u{060C} ")
        XCTAssertEqual(SpokenJoin.between("%1$@\u{3001}%2$@", otherwise: "|"), "\u{3001}")
        XCTAssertEqual(SpokenJoin.between(nil, otherwise: "|"), "|")
        XCTAssertEqual(SpokenJoin.between("", otherwise: "|"), "|")
        XCTAssertEqual(SpokenJoin.between("%1$@%2$@", otherwise: "|"), "|")
        XCTAssertEqual(SpokenJoin.between("%2$@, %1$@", otherwise: "|"), "|")
        XCTAssertEqual(SpokenJoin.between("%1$@, %2$@.", otherwise: "|"), "|")
        XCTAssertEqual(SpokenJoin.between("(%1$@, %2$@", otherwise: "|"), "|")
        XCTAssertEqual(SpokenJoin.between("%1$@, %3$@, %2$@", otherwise: "|"), "|")
        XCTAssertEqual(SpokenJoin.between("%1$@ %% %2$@", otherwise: "|"), "|")
        XCTAssertEqual(SpokenJoin.between("%@, %@", otherwise: "|"), "|")
        // A key a language lacks reads as the key itself.
        XCTAssertEqual(SpokenJoin.between("air_spoken_parts_format", otherwise: "|"), "|")
    }

    /// A helper says its parts with the separators it is given, those of the app's language unless a caller gives
    /// others (docs/SPOKEN.md, rule 3).
    func testAHelperTakesTheSeparatorsItIsGiven() {
        speak("en")
        let bar = SpokenJoin(parts: "|", afterLabel: "|", sentences: "|")
        let amina = NameDisplay.isolate("Amina")
        XCTAssertEqual(AirBubbleEntry.spokenLabel(author: "Amina", time: "9:41", join: bar), amina + "|9:41")
        XCTAssertEqual(AirSelfView.spokenYou("Amina", join: bar), String(localized: "air_you") + "|" + amina)
        XCTAssertEqual(AirCallsHistoryRows.spoken(name: "Amina", words: "Missed call", length: "0:42", time: "9:41",
                                                  join: bar),
                       amina + "|Missed call|0:42|9:41")
        let row = AirEntry(id: "g1", kind: .group, title: "Amina", reach: .direct, preview: "Are we on?",
                           previewStyle: .message, lastDelivery: nil, timeText: "07:55", activity: 1,
                           transitCount: 0, unreadCount: 0, isFavorite: false, avatarData: nil, tone: 0)
        XCTAssertEqual(AirRowCell.accessibilityText(for: row, reach: "6 online", join: bar),
                       amina + "|6 online|Are we on?|07:55")
        let hit = AirMessageHit(id: "m1", chatId: "c1", title: "Amina", snippet: "See you at five", timeText: "07:55")
        XCTAssertEqual(AirMessageCell.spokenText(for: hit, join: bar), amina + "|See you at five|07:55")
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "Amina"
        meta.previewText = "See you at five"
        XCTAssertEqual(MessageReplyHelper.spokenQuote(meta, join: bar),
                       String(localized: "chat_reply_header", amina) + "|See you at five")
        let member = AirInviteCandidate(friendNumber: 1, publicKey: "A", name: "Amina", isOnline: true, isMember: true)
        XCTAssertEqual(AirInviteList.spokenNote(for: member, join: bar),
                       String(localized: "air_invite_already_member") + "|" + String(localized: "air_reach_live"))
    }

    // MARK: - Helpers

    private func speak(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    /// What SpokenJoin reads in `language`.
    private func said(_ language: String, _ parts: String, _ label: String, _ sentences: String,
                      line: UInt = #line) {
        speak(language)
        let join = SpokenJoin.current
        XCTAssertEqual(join.parts, parts, language, line: line)
        XCTAssertEqual(join.afterLabel, label, language, line: line)
        XCTAssertEqual(join.sentences, sentences, language, line: line)
    }
}
