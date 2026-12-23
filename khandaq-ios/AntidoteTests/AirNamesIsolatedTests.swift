// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (UX-1, CNT-09): a name put into our words stands between FSI and PDI (docs/NAMES.md §6.2), on the screen and
/// in what VoiceOver says, so that an Arabic name does not turn the line of an English or a Russian interface, nor a
/// Latin name the line of an Arabic one. Each place is read in the three languages, as Android's AirNamesIsolatedTest
/// reads its own: the plate over the field, the quote of a reply, an entry (a text, a file, an album and a call say
/// their author alike), a row of the list, a hit of the search, the button of a name in a system line, a moderator to
/// ask in the sheet of the read-only bar, and your own name.
final class AirNamesIsolatedTests: XCTestCase {
    /// The language, then the name of somebody in another script, then a second member's.
    private static let cases = [
        ("en", "بلال رحمن", "يوسف"),
        ("ru", "بلال رحمن", "يوسف"),
        ("ar", "Bilal Rahman", "Yusuf"),
    ]
    /// What VoiceOver says between two parts in each language of `cases`: the comma of the language (docs/SPOKEN.md).
    private static let commas = ["en": ", ", "ru": ", ", "ar": "\u{060C} "]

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

    func testEachLanguageSaysItInWordsOfItsOwn() {
        speak("en")
        let english = String(localized: "chat_reply_header", "X")
        XCTAssertEqual(english, "In reply to X")
        speak("ru")
        XCTAssertNotEqual(String(localized: "chat_reply_header", "X"), english)
        speak("ar")
        XCTAssertNotEqual(String(localized: "chat_reply_header", "X"), english)
    }

    func testThePlateOverTheFieldNamesWhomItAnswersIsolated() {
        for (language, name, _) in Self.cases {
            speak(language)
            XCTAssertEqual(ChatReplyPreviewView.title(for: reply(name, "See you at five")),
                           String(localized: "chat_reply_header", NameDisplay.isolate(name)), language)
        }
    }

    func testTheQuoteOfAReplyNamesItsAuthorIsolated() {
        for (language, name, _) in Self.cases {
            speak(language)
            XCTAssertEqual(MessageReplyHelper.spokenQuote(reply(name, "See you at five")),
                           String(localized: "chat_reply_header", NameDisplay.isolate(name))
                               + Self.commas[language, default: "?"] + "See you at five",
                           language)
        }
    }

    func testAnEntrySaysWhoWroteItIsolatedBeforeItsTime() {
        for (language, name, other) in Self.cases {
            speak(language)
            let comma = Self.commas[language, default: "?"]
            let entry = ChatMovableDateCellModel()
            entry.spokenAuthor = name
            entry.timeText = "9:41"
            XCTAssertEqual(AirBubbleEntry.spokenLabel(entry), NameDisplay.isolate(name) + comma + "9:41", language)
            // A founder or a moderator: the name isolated inside the words of the role, and not wrapped again.
            let moderator = AirGroupTranscript.authorLabel(name: other, role: .moderator)
            XCTAssertEqual(AirBubbleEntry.spokenLabel(author: moderator, time: "9:41"), moderator + comma + "9:41",
                           language)
            XCTAssertTrue(moderator.contains(NameDisplay.isolate(other)), language)
        }
    }

    func testAnEntryWithoutAnAuthorSaysNoMarksOfOne() {
        speak("en")
        XCTAssertEqual(AirBubbleEntry.spokenLabel(author: "", time: "9:41"), "9:41")
        XCTAssertEqual(AirBubbleEntry.spokenLabel(author: "  ", time: "9:41"), "9:41")
    }

    func testANameSaidAsAPartHasMarksOnlyWhenThereIsOne() {
        XCTAssertEqual(NameDisplay.spokenName("بلال رحمن"), NameDisplay.isolate("بلال رحمن"))
        XCTAssertEqual(NameDisplay.spokenName("Bilal Rahman"), NameDisplay.isolate("Bilal Rahman"))
        XCTAssertEqual(NameDisplay.spokenName(""), "")
        XCTAssertEqual(NameDisplay.spokenName("  "), "")
        XCTAssertEqual(NameDisplay.spokenName(nil), "")
    }

    func testARowOfTheListSaysItsNameIsolatedBeforeTheWordsOfIt() {
        for (language, name, _) in Self.cases {
            speak(language)
            let row = AirEntry(id: "g1", kind: .group, title: name, reach: .direct, preview: "Are we on?",
                               previewStyle: .message, lastDelivery: nil, timeText: "07:55", activity: 1,
                               transitCount: 0, unreadCount: 0, isFavorite: false, avatarData: nil, tone: 0)
            XCTAssertEqual(AirRowCell.accessibilityText(for: row, reach: "6 online"),
                           [NameDisplay.isolate(name), "6 online", "Are we on?", "07:55"]
                               .joined(separator: Self.commas[language, default: "?"]),
                           language)
        }
    }

    func testAHitOfTheSearchSaysTheNameOfItsChatIsolated() {
        for (language, name, _) in Self.cases {
            speak(language)
            let hit = AirMessageHit(id: "m1", chatId: "c1", title: name, snippet: "See you at five", timeText: "07:55")
            XCTAssertEqual(AirMessageCell.spokenText(for: hit),
                           [NameDisplay.isolate(name), "See you at five", "07:55"]
                               .joined(separator: Self.commas[language, default: "?"]),
                           language)
        }
    }

    func testTheButtonOfANameInASystemLineIsolatesIt() {
        for (language, name, _) in Self.cases {
            speak(language)
            XCTAssertEqual(AirSystemLineCell.nameButtonLabel(name),
                           String(localized: "air_system_line_open_member_format", NameDisplay.isolate(name)), language)
        }
    }

    func testAModeratorToAskStandsIsolatedBeforeTheWordsOfTheirStatus() {
        for (language, name, _) in Self.cases {
            speak(language)
            let moderator = AirGroupMember(peerId: 3, name: name, publicKey: String(repeating: "A1", count: 32),
                                           role: .moderator, isOnline: true, lastSeen: 0, isSelf: false)
            XCTAssertEqual(AirGroupRoster.askLine(for: moderator, now: 1_764_604_800),
                           NameDisplay.isolate(name) + ", " + AirGroupRoster.statusLine(for: moderator, now: 1_764_604_800),
                           language)
        }
    }

    func testYourOwnNameIsSaidIsolatedAfterYou() {
        for (language, name, _) in Self.cases {
            speak(language)
            let you = String(localized: "air_you") + Self.commas[language, default: "?"]
            XCTAssertEqual(AirSelfView.spokenYou(name), you + NameDisplay.isolate(name), language)
        }
        XCTAssertEqual(AirSelfView.spokenYou(""), String(localized: "air_you"))
    }

    // MARK: - Helpers

    private func speak(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    private func reply(_ name: String, _ words: String) -> MessageReplyHelper.ReplyMeta {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = name
        meta.previewText = words
        return meta
    }
}
