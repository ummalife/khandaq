// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (accessibility B, APP-12, docs/SPOKEN.md): places VoiceOver reads, each in languages whose comma, colon or
/// full stop is not the English one, as Android's SpokenPunctuationTest reads its own: an entry, a message not sent and
/// a row of the list with the comma of Arabic, Persian and Urdu; the band of no network, the hints under the field and
/// a toast with its action with the full stop of Japanese, Chinese, Urdu, Bengali and Amharic; the pinned message after
/// its title with the colon of French, Japanese, Chinese and Amharic; the title and the message of a failure of a
/// group's settings and of a profile that did not open with the full stop of the same five (APP-13 i10).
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
    /// says its text alone. What a toast tells a screen reader is heard through AirToast.post. KHANDAQ (APP-13 i7): a
    /// toast on a screen says them once it has shown, after what VoiceOver says; each stays until then.
    func testAToastSaysItsTextAndItsActionWithTheFullStopOfTheLanguage() {
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown, "a lock of another test is still up")
        var heard: [String] = []
        let postBefore = AirToast.post
        AirToast.post = { notification, argument in
            if notification == UIAccessibilityAnnouncementNotification {
                let words = argument as? NSAttributedString
                let queued = words.map { $0.isEqual(to: TheirVideosAskedFor.queued($0.string)) } ?? false
                heard.append((queued ? "queued: " : "") + (words?.string ?? (argument as? String) ?? ""))
            }
        }
        let screen = UIViewController()
        host(screen)
        defer {
            AirToast.post = postBefore
            window?.isHidden = true
            window = nil
        }
        let shown = KQMotion.state + 0.3
        for (language, stop) in Self.stops {
            speak(language)
            heard = []
            let retry = AirToast.show("Message not sent", actionTitle: "Retry", seconds: 60, in: screen.view)
            XCTAssertEqual(heard, [], "a toast spoke as it began to come, " + language)
            RunLoop.main.run(until: Date(timeIntervalSinceNow: shown))
            retry.dismiss(animated: false)
            let copied = AirToast.show("Copied", in: screen.view)
            RunLoop.main.run(until: Date(timeIntervalSinceNow: shown))
            copied.dismiss(animated: false)
            XCTAssertEqual(heard, ["queued: Message not sent" + stop + "Retry", "queued: Copied"], language)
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

    /// A failure of a group's settings shows its title and its message as one line of two sentences, and VoiceOver
    /// hears them so, with the full stop of the language (APP-12, A-59): the line under Who can write, said through
    /// the lock's gate, and the note under a field of the settings. The group's submanager refuses with a code
    /// toxcore has not, which gives the settings' own title and the words of a retry.
    func testAFailureOfAGroupsSettingsIsHeardAsTwoSentencesWithTheFullStopOfTheLanguage() throws {
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown, "a lock of another test is still up")
        var gate: [String] = []
        var note: [String] = []
        let gateBefore = SpokenGate.post
        let noteBefore = AirFieldNote.post
        let motionBefore = AirFieldNote.reduceMotion
        SpokenGate.post = { notification, argument in
            if notification == UIAccessibilityAnnouncementNotification {
                gate.append((argument as? String) ?? (argument as? NSAttributedString)?.string ?? "")
            }
        }
        AirFieldNote.post = { notification, argument in
            if notification == UIAccessibilityAnnouncementNotification {
                note.append((argument as? String) ?? (argument as? NSAttributedString)?.string ?? "")
            }
        }
        AirFieldNote.reduceMotion = { true }
        defer {
            SpokenGate.post = gateBefore
            AirFieldNote.post = noteBefore
            AirFieldNote.reduceMotion = motionBefore
            window?.isHidden = true
            window = nil
        }
        for (language, stop) in Self.stops {
            speak(language)
            let title = String(localized: "error_failed_group_settings")
            let message = String(localized: "error_try_again_support_message")
            // The settings hold their submanager weakly: the test keeps it.
            let groups = RefusingGroups()
            groups.selfRoles[9] = .founder

            let settings = GroupInfoController(chat: try groupChat(), submanagerGroups: groups)
            host(UINavigationController(rootViewController: settings))
            settings.loadViewIfNeeded()
            settings.viewWillAppear(false)
            settings.view.layoutIfNeeded()
            let write = try XCTUnwrap(view("air.group.settings.voice", in: settings.view) as? AirOptionRow, language)
            gate = []
            write.pick(1)
            let line = try XCTUnwrap(views(in: settings.view).compactMap { $0 as? UILabel }
                                         .first { $0.text == title + stop + message },
                                     "\(language): the line does not show the failure as two sentences")
            XCTAssertEqual(line.accessibilityLabel, title + stop + message, language)
            XCTAssertEqual(gate, [title + stop + message], language)

            // The password as it is, none, saved: the group refuses it.
            let editor = AirGroupFieldController(kind: .password, value: "", chat: try groupChat(),
                                                 submanagerGroups: groups)
            host(editor)
            let save = try XCTUnwrap(view("air.group.field.save", in: editor.view) as? UIControl, language)
            note = []
            save.sendActions(for: .touchUpInside)
            let words = try XCTUnwrap(failureNote(title + stop + message, in: editor.view),
                                      "\(language): the note does not show the failure as two sentences")
            XCTAssertEqual(words.accessibilityLabel, title + stop + message, language)
            XCTAssertEqual(note.count, 1, "\(language): \(note)")
            XCTAssertTrue(note.first?.hasPrefix(title + stop + message) == true, "\(language): \(note)")
        }
    }

    /// A profile that did not open for another reason shows the title and the message under the field as one line of
    /// two sentences, and VoiceOver hears them so, with the full stop of the language: on the sign-in, on the password
    /// and the preview of a profile moved in, and on the page of a password of a profile made or moved (APP-12,
    /// A-59). Other words, as a wrong password, are heard as they show; an empty part leaves the other alone, and
    /// after a part with a stop of its own comes a space.
    func testAProfileThatDidNotOpenIsHeardAsTwoSentencesWithTheFullStopOfTheLanguage() throws {
        for (language, stop) in Self.stops {
            speak(language)
            let title = String(localized: "air_signin_failed_title")
            let message = String(localized: "error_try_again_support_message")
            let failure = ProfileOpenFailure.other(title: title, message: message, details: "test 1")
            XCTAssertEqual(failure.text, title + stop + message, language)
            XCTAssertEqual(failure.said, title + stop + message, language)

            let profile = AirSignInProfile(name: "Samir", needsPassword: true)
            let signIn = AirSignInController(profiles: [profile], selected: 0)
            signIn.loadViewIfNeeded()
            signIn.showFailure(failure)
            let signInNote = try XCTUnwrap(failureNote(title + stop + message, in: signIn.view),
                                           "\(language): the sign-in does not show the failure as two sentences")
            XCTAssertEqual(signInNote.accessibilityLabel, title + stop + message, language)

            let file = AirImportPasswordController(fileName: "Samir.tox")
            file.loadViewIfNeeded()
            file.showFailure(failure)
            let fileNote = try XCTUnwrap(failureNote(title + stop + message, in: file.view),
                                         "\(language): moving a profile in does not show the failure as two sentences")
            XCTAssertEqual(fileNote.accessibilityLabel, title + stop + message, language)
            // A wrong password shows the page's own words, heard as they show.
            file.showFailure(.wrongPassword)
            XCTAssertEqual(fileNote.text, String(localized: "air_import_wrong_password"), language)
            XCTAssertEqual(heard(fileNote), fileNote.text, language)

            let card = ProfileFilePreview(name: "Samir", address: String(repeating: "C0DE", count: 19))
            let preview = AirImportPreviewController(preview: card, mainTitle: String(localized: "air_import_confirm"))
            preview.loadViewIfNeeded()
            preview.showFailure(failure)
            let previewNote = try XCTUnwrap(failureNote(title + stop + message, in: preview.view),
                                            "\(language): the preview does not show the failure as two sentences")
            XCTAssertEqual(previewNote.accessibilityLabel, title + stop + message, language)

            let page = AirPasswordChoiceController(step: 2, mainTitle: String(localized: "air_first_create"))
            page.loadViewIfNeeded()
            page.showFailure(failure.text, details: failure.details, said: failure.said)
            let pageNote = try XCTUnwrap(failureNote(title + stop + message, in: page.view),
                                         "\(language): the page does not show the failure as two sentences")
            XCTAssertEqual(pageNote.accessibilityLabel, title + stop + message, language)
            // Other words after it are heard as they show.
            let keychain = String(localized: "air_first_keychain_failed")
            page.showFailure(keychain, details: nil)
            XCTAssertEqual(pageNote.text, keychain, language)
            XCTAssertEqual(heard(pageNote), pageNote.text, language)
        }
        XCTAssertEqual(ProfileOpenFailure.wrongPassword.said, ProfileOpenFailure.wrongPassword.text)
        XCTAssertEqual(ProfileOpenFailure.other(title: "The profile did not open", message: nil, details: "x").said,
                       "The profile did not open")
        XCTAssertEqual(ProfileOpenFailure.other(title: "The profile did not open", message: nil, details: "x").text,
                       "The profile did not open")
        XCTAssertEqual(AirFieldNote.sentences("Saved", "Details", join: .english), "Saved. Details")
        XCTAssertEqual(AirFieldNote.sentences("Saved!", "Details", join: .english), "Saved! Details")
        XCTAssertEqual(AirFieldNote.sentences("", "Details", join: .english), "Details")
        XCTAssertEqual(AirFieldNote.sentences("Saved", "", join: .english), "Saved")
    }

    /// A failure's title and its message show as one line of two sentences (ErrorAlert.line, A-59), as Android shows a
    /// failure in one text: in every language of the app with the full stop its own line of two sentences shows
    /// (air_signin_screen_title), written out where the test knows it; after a title with a stop of its own, a space,
    /// and a title without a message alone.
    func testAFailuresLineShowsItsTitleAndMessageAsTwoSentencesWithTheFullStopOfEachLanguage() throws {
        for language in AppLanguage.supportedCodes {
            speak(language)
            // The language's own line of two sentences, filled plainly: String(localized:) would isolate the parts
            // in a language written right to left.
            let format = NSLocalizedString("air_signin_screen_title", tableName: nil, bundle: Bundle.main, value: "",
                                           comment: "")
            XCTAssertEqual(ErrorAlert.line("A", "B"), String(format: format, "A", "B"), language)
        }
        for (language, stop) in Self.stops + [("en", ". ")] {
            speak(language)
            XCTAssertEqual(ErrorAlert.line("A", "B"), "A" + stop + "B", language)
        }
        speak("en")
        XCTAssertEqual(ErrorAlert.line("Saved", "Try again"), "Saved. Try again")
        XCTAssertEqual(ErrorAlert.line("Saved!", "Try again"), "Saved! Try again")
        XCTAssertEqual(ErrorAlert.line("Saved", nil), "Saved")
        XCTAssertEqual(ErrorAlert.line("Saved", ""), "Saved")
        let tooLong = NSError(domain: kOCTToxErrorDomain, code: OCTToxErrorGroupTopicSet.tooLong.rawValue,
                              userInfo: nil)
        let topic = try XCTUnwrap(errorAlert(for: .setGroupTopic, error: tooLong))
        XCTAssertEqual(ErrorAlert.line(topic.title, topic.message), "Could not update group topic. Topic is too long.")
        // A full-width stop of the title's own takes no space after it, as Japanese and Chinese write.
        speak("ja")
        let japanese = try XCTUnwrap(errorAlert(for: .setGroupTopic, error: tooLong))
        XCTAssertEqual(japanese.title.last, "\u{3002}")
        XCTAssertEqual(ErrorAlert.line(japanese.title, japanese.message), japanese.title + (japanese.message ?? ""))
        XCTAssertEqual(ErrorAlert.line("\u{4FDD}\u{5B58}\u{FF01}", "B"), "\u{4FDD}\u{5B58}\u{FF01}B")
        XCTAssertEqual(AirFieldNote.sentences("\u{4FDD}\u{5B58}\u{3002}", "B", join: .english),
                       "\u{4FDD}\u{5B58}\u{3002}B")
    }

    // MARK: - Helpers

    /// The window a test of a screen shows it in.
    private var window: UIWindow?

    private func speak(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    /// A group of the founder's, number 9, as the settings read it.
    private func groupChat() throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 9
        chat.groupChatIdHex = String(repeating: "B", count: 64)
        chat.groupName = "Reading circle"
        chat.groupPassword = ""
        chat.groupPeerLimit = 50
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.private.rawValue)
        return chat
    }

    private func host(_ controller: UIViewController) {
        window?.isHidden = true
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        self.window = window
    }

    /// Every view under `view`, depth first.
    private func views(in view: UIView) -> [UIView] {
        return view.subviews.flatMap { [$0] + views(in: $0) }
    }

    /// The view under `root` named `identifier`, the first depth first.
    private func view(_ identifier: String, in root: UIView) -> UIView? {
        return views(in: root).first { $0.accessibilityIdentifier == identifier }
    }

    /// What VoiceOver hears of `label`: its words of its own, else its text. Where the accessibility of the device
    /// is on, UIKit gives a label with no words of its own its text as its label, so a check of words heard as
    /// they show takes either (A-59); words of its own left from before still differ.
    private func heard(_ label: UILabel) -> String? {
        return label.accessibilityLabel ?? label.text
    }

    /// The words of a field's note under `root` that show `text`.
    private func failureNote(_ text: String, in root: UIView) -> UILabel? {
        return views(in: root).compactMap { $0 as? UILabel }
            .first { $0.accessibilityIdentifier == "air.field.note" && $0.text == text }
    }

    /// The rows of the list of messages not sent, depth first.
    private func rows(in view: UIView) -> [AirEntryRowView] {
        return view.subviews.flatMap { [$0 as? AirEntryRowView].compactMap { $0 } + rows(in: $0) }
    }
}

/// A group's submanager that refuses who can write and the password with a code toxcore has not, as a change that
/// failed (APP-13 i10).
private final class RefusingGroups: OCTSubmanagerGroupsMock {
    static let refusal = NSError(domain: "SpokenPunctuationTests", code: 999, userInfo: nil)

    override func setGroupVoiceState(_ voiceState: OCTToxGroupVoiceState, for chat: OCTChat!) throws {
        throw RefusingGroups.refusal
    }

    override func setGroupPassword(_ password: String!, for chat: OCTChat!) throws {
        throw RefusingGroups.refusal
    }
}
