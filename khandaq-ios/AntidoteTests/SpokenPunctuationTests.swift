// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (accessibility B, APP-12, docs/SPOKEN.md): places VoiceOver reads, each in languages whose comma, colon or
/// full stop is not the English one, as Android's SpokenPunctuationTest reads its own: an entry, a message not sent and
/// a row of the list with the comma of Arabic, Persian and Urdu; the band of no network, the hints under the field and
/// a toast with its action with the full stop of Japanese, Chinese, Urdu, Bengali and Amharic; the pinned message after
/// its title with the colon of French, Japanese, Chinese and Amharic.
final class SpokenPunctuationTests: XCTestCase {
    /// The language, then its comma, as docs/SPOKEN.md section 1 writes it.
    private static let commas = [("ar", "\u{060C} "), ("fa", "\u{060C} "), ("ur", "\u{060C} ")]
    /// The language, then its full stop.
    private static let stops = [("ja", "\u{3002}"), ("zh", "\u{3002}"), ("ur", "\u{06D4} "), ("bn", "\u{0964} "),
                                ("am", "\u{1362} ")]
    /// The language, then its colon.
    private static let colons = [("fr", "\u{00A0}: "), ("ja", "\u{FF1A}"), ("zh", "\u{FF1A}"), ("am", "\u{1366} ")]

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

    func testAnEntrySaysItsAuthorAndItsTimeWithTheCommaOfTheLanguage() {
        for (language, comma) in Self.commas {
            speak(language)
            XCTAssertEqual(AirBubbleEntry.spokenLabel(author: "Bilal", time: "9:41"),
                           NameDisplay.isolate("Bilal") + comma + "9:41", language)
            let entry = ChatMovableDateCellModel()
            entry.spokenAuthor = "Bilal"
            entry.timeText = "9:41"
            XCTAssertEqual(AirBubbleEntry.spokenLabel(entry), NameDisplay.isolate("Bilal") + comma + "9:41", language)
        }
    }

    func testAMessageNotSentSaysItsTimeAndItsStateWithTheCommaOfTheLanguage() throws {
        for (language, comma) in Self.commas {
            speak(language)
            let list = AirFailedListView()
            list.frame = CGRect(x: 0, y: 0, width: 390, height: 200)
            list.configure(items: [AirQueueItem(id: "f1", text: "I will pick you up", time: "12:04", status: .failed)])
            let row = try XCTUnwrap(rows(in: list).first { $0.accessibilityIdentifier == "air.chat.failed.item" },
                                    language)
            XCTAssertEqual(row.accessibilityValue, "12:04" + comma + String(localized: "air_delivery_failed"), language)
        }
    }

    func testARowOfTheListSaysItsPartsWithTheCommaOfTheLanguage() {
        for (language, comma) in Self.commas {
            speak(language)
            let row = AirEntry(id: "g1", kind: .group, title: "Bilal", reach: .direct, preview: "Are we on?",
                               previewStyle: .message, lastDelivery: nil, timeText: "07:55", activity: 1,
                               transitCount: 0, unreadCount: 0, isFavorite: false, avatarData: nil, tone: 0)
            XCTAssertEqual(AirRowCell.accessibilityText(for: row, reach: "6 online"),
                           [NameDisplay.isolate("Bilal"), "6 online", "Are we on?", "07:55"].joined(separator: comma),
                           language)
        }
    }

    func testTheBandOfNoNetworkSaysItsTwoSentencesWithTheFullStopOfTheLanguage() {
        for (language, stop) in Self.stops {
            speak(language)
            let band = AirNetworkBandView()
            band.show(.offline, animated: false)
            let title = String(localized: "air_net_band_offline")
            let line = String(localized: "air_net_band_offline_line")
            XCTAssertEqual(band.accessibilityLabel, title + stop + line, language)
        }
    }

    func testTheHintAndTheCounterUnderTheFieldAreSaidWithTheFullStopOfTheLanguage() {
        for (language, stop) in Self.stops {
            speak(language)
            let hint = AirComposeHintView()
            hint.setHint(AirComposeHint(text: "Amina is offline", dot: .none), animated: false)
            hint.setCounter(text: "12")
            XCTAssertEqual(hint.accessibilityLabel, "Amina is offline" + stop + "12", language)
        }
    }

    /// A toast says its text and its action as two sentences, with the full stop of the language; one without an action
    /// says its text alone. What a toast tells a screen reader is heard through AirToast.post.
    func testAToastSaysItsTextAndItsActionWithTheFullStopOfTheLanguage() {
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown, "a lock of another test is still up")
        var heard: [String] = []
        let postBefore = AirToast.post
        AirToast.post = { notification, argument in
            if notification == UIAccessibilityAnnouncementNotification {
                heard.append((argument as? String) ?? String(describing: argument))
            }
        }
        defer {
            AirToast.post = postBefore
        }
        let host = UIView(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        for (language, stop) in Self.stops {
            speak(language)
            heard = []
            AirToast.show("Message not sent", actionTitle: "Retry", seconds: 60, in: host).dismiss(animated: false)
            AirToast.show("Copied", in: host).dismiss(animated: false)
            XCTAssertEqual(heard, ["Message not sent" + stop + "Retry", "Copied"], language)
        }
    }

    func testThePinnedMessageIsSaidAfterItsTitleWithTheColonOfTheLanguage() throws {
        for (language, colon) in Self.colons {
            speak(language)
            let strip = AirPinnedStripView()
            strip.configure(title: "Pinned Message", text: "See you at five")
            let element = try XCTUnwrap(strip.accessibilityElements?.first as? UIAccessibilityElement, language)
            XCTAssertEqual(element.accessibilityLabel, "Pinned Message" + colon + "See you at five", language)
        }
    }

    // MARK: - Helpers

    private func speak(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    /// The rows of the list of messages not sent, depth first.
    private func rows(in view: UIView) -> [AirEntryRowView] {
        return view.subviews.flatMap { [$0 as? AirEntryRowView].compactMap { $0 } + rows(in: $0) }
    }
}
