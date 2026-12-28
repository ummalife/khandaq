// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/**
 Settings (redesign stage 3, E18): the sections by task with the profile file in a section of its own,
 the theme as a segment with the system first that says only a real change, and the attachment choice
 that stores what it shows. Files download by themselves from 0.2.57: on a new profile, once on an
 existing one, and the person's own choice after that, also for a file offered again.
 */
class AirSettingsTests: XCTestCase {
    private var attachmentsBefore = UserDefaultsManager.AutodownloadImages.Never

    override func setUp() {
        super.setUp()
        attachmentsBefore = UserDefaultsManager().autodownloadImages
    }

    override func tearDown() {
        UserDefaultsManager().autodownloadImages = attachmentsBefore
        super.tearDown()
    }

    /// KHANDAQ (task 19C, SET-06): the sections of every client in their order (design/DESIGN.md), Startup left out as
    /// iOS starts no app by itself.
    func testSettingsListsTheSectionsInTheOrderOfEveryClient() {
        let settings = SettingsMainController(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: nil)
        settings.loadViewIfNeeded()
        let rows = settings.view.allSubviews.compactMap { $0 as? AirSettingRow }.map { $0.accessibilityIdentifier ?? "" }
        XCTAssertEqual(Array(rows.prefix(12)), ["settings.appearance", "settings.main.language", "settings.notifications",
                                                "settings.sounds", "settings.privacy", "settings.chats", "settings.data",
                                                "settings.calls", "settings.transfer", "settings.network", "settings.help",
                                                "settings.about"])
        // Debugging is the one more row, last, and only in a debug build.
        XCTAssertTrue(rows.count == 12 || (rows.count == 13 && rows.last == "settings.debug"), "\(rows)")
        let titles = settings.view.allSubviews.compactMap { $0 as? AirSettingRow }.map { $0.titleLabel.text ?? "" }
        XCTAssertEqual(Array(titles.prefix(12)).filter { $0 != String(localized: "settings_language") },
                       ["air_settings_appearance", "air_settings_notifications", "air_settings_sounds", "air_privacy_title",
                        "air_settings_chats", "air_settings_data_storage", "air_settings_calls", "air_settings_transfer",
                        "air_settings_network", "air_settings_help", "settings_about"].map { String(localized: $0) })

        let transfer = AirTransferController()
        transfer.loadViewIfNeeded()
        let transferRows = transfer.view.allSubviews.compactMap { $0 as? AirSettingRow }.map { $0.accessibilityIdentifier ?? "" }
        XCTAssertEqual(transferRows, ["settings.export", "settings.import"])
    }

    /// KHANDAQ (redesign v2, C11 `settings`): every row of Settings has the kit's glyph of its section, and the rows
    /// stand in the mockup's five groups (Debugging, in a debug build, in a sixth of its own).
    func testSettingsRowsHaveTheirGlyphsInTheMockupsFiveGroups() {
        let settings = SettingsMainController(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: nil)
        settings.loadViewIfNeeded()
        let rows = settings.view.allSubviews.compactMap { $0 as? AirSettingRow }
        XCTAssertTrue(rows.allSatisfy { $0.iconView != nil }, "a row without its glyph")
        var groups: [[String]] = []
        var lists: [UIView] = []
        for row in rows {
            guard let list = row.superview else {
                continue
            }
            if let index = lists.firstIndex(where: { $0 === list }) {
                groups[index].append(row.accessibilityIdentifier ?? "")
            }
            else {
                lists.append(list)
                groups.append([row.accessibilityIdentifier ?? ""])
            }
        }
        XCTAssertEqual(Array(groups.prefix(5)), [["settings.appearance", "settings.main.language"],
                                                 ["settings.notifications", "settings.sounds"],
                                                 ["settings.privacy", "settings.chats", "settings.data", "settings.calls"],
                                                 ["settings.transfer", "settings.network"],
                                                 ["settings.help", "settings.about"]])
        XCTAssertTrue(groups.count == 5 || (groups.count == 6 && groups.last == ["settings.debug"]), "\(groups)")
    }

    /// KHANDAQ (redesign v2, C11 `settings`; Android 81cd6619a, e05271d85): the Settings tab opens with your profile
    /// card, then the groups lie flat on the page, no card and no rule under their rows, 12 apart. The card opens My
    /// profile anywhere but on its QR code, which rests until your ID is there; VoiceOver hears "You", your name and
    /// the state of your node (Online for a relay too), with the Network screen as an action.
    func testTheSettingsTabOpensWithYourCardAndTheGroupsFlatOnThePage() throws {
        let user = OCTSubmanagerUserMock()
        try user.setUserName("Amina")
        let settings = SettingsMainController(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: nil,
                                              submanagerUser: user)
        settings.networkState = { .relay }
        let spy = SettingsSectionsSpy()
        settings.delegate = spy
        settings.loadViewIfNeeded()
        settings.beginAppearanceTransition(true, animated: false)
        settings.endAppearanceTransition()

        let card = settings.profileCard
        XCTAssertTrue(settings.column.arrangedSubviews.first?.subviews.contains(card) ?? false, "the card is not first")
        XCTAssertEqual(card.nameLabel.text, "Amina")
        XCTAssertEqual(card.stateLabel.text, String(localized: "air_you_presence_online"))
        XCTAssertEqual(card.owner.accessibilityLabel,
                       [AirSelfView.spokenYou("Amina"), String(localized: "air_you_presence_online")].joined(separator: ", "))
        XCTAssertEqual(card.owner.accessibilityHint, String(localized: "air_you_hint"))
        XCTAssertEqual(card.owner.accessibilityCustomActions?.map { $0.name }, [String(localized: "air_settings_network")])
        XCTAssertEqual(card.accessibilityElements?.count, 2, "the words inside the card are heard again")
        XCTAssertFalse(card.qrButton.isEnabled, "the QR code before the ID is there")
        XCTAssertEqual(card.qrButton.accessibilityLabel, String(localized: "air_you_show_qr"))

        card.owner.sendActions(for: .touchUpInside)
        if let action = card.owner.accessibilityCustomActions?.first {
            _ = (action.target as? NSObject)?.perform(action.selector)
        }
        XCTAssertEqual(spy.shown, ["profile", "network-state"])

        card.setNetwork(.offline, animated: false)
        XCTAssertEqual(card.stateLabel.text, String(localized: "air_net_offline"))
        XCTAssertEqual(card.stateLabel.textColor, KQColor.danger)

        user.userAddress = OCTManagerMock.demoOwnAddress
        settings.refreshProfileCard()
        XCTAssertTrue(card.qrButton.isEnabled, "the QR code with the ID there")

        let groups = settings.column.arrangedSubviews.filter { $0.accessibilityIdentifier == SettingsMainController.groupIdentifier }
        XCTAssertGreaterThanOrEqual(groups.count, 5)
        for group in groups {
            XCTAssertNil(group.backgroundColor, "a group stands on a card")
            XCTAssertFalse(group.allSubviews.contains { $0.accessibilityIdentifier == AirKit.rowHairlineIdentifier },
                           "a rule between the rows of a flat group")
            XCTAssertEqual(settings.column.customSpacing(after: settings.column.arrangedSubviews[
                (settings.column.arrangedSubviews.firstIndex(of: group) ?? 1) - 1]), KQSpace.x12)
        }
    }

    /// KHANDAQ (task 19C, SET-06): each section holds its own rows, as on Android and the desktop: Sounds out of
    /// Notifications, Group system messages in Chats, Download attachments in Data and storage, the call audio in Calls,
    /// the questions and answers in Help; Network keeps the network.
    func testEachSectionHoldsItsOwnRows() throws {
        func identifiers(_ controller: UIViewController) -> Set<String> {
            controller.loadViewIfNeeded()
            return Set(controller.view.allSubviews.compactMap { $0.accessibilityIdentifier })
        }
        let notifications = identifiers(AirNotificationsController())
        XCTAssertTrue(notifications.contains("settings.preview"))
        XCTAssertFalse(notifications.contains("settings.sound-set"))
        XCTAssertFalse(notifications.contains("settings.chat-sounds"))
        XCTAssertTrue(identifiers(AirSoundsController()).isSuperset(of: ["settings.sound-set", "settings.chat-sounds"]))
        let appearance = identifiers(AirAppearanceController())
        XCTAssertTrue(appearance.contains("settings.theme"))
        XCTAssertFalse(appearance.contains("settings.group-events"))
        // The language is a row of Settings itself, after Appearance, as on every client: no section has one.
        let sections: [UIViewController] = [AirAppearanceController(), AirNotificationsController(), AirSoundsController(),
                                             AirPrivacyController(), AirChatsController(submanagerObjects: nil),
                                             AirDataStorageController(), AirCallsController(), AirTransferController(),
                                             SettingsAdvancedController(theme: ThemeAppearance.resolvedTheme()),
                                             AirHelpController()]
        for section in sections {
            XCTAssertTrue(identifiers(section).filter { $0.contains("language") }.isEmpty, "\(type(of: section))")
        }
        XCTAssertTrue(identifiers(AirChatsController(submanagerObjects: nil)).contains("settings.group-events"))
        XCTAssertTrue(identifiers(AirDataStorageController()).isSuperset(of: ["settings.attachments.never",
                                                                             "settings.attachments.wifi",
                                                                             "settings.attachments.always"]))
        XCTAssertTrue(identifiers(AirCallsController()).contains("settings.call-audio"))
        XCTAssertTrue(identifiers(AirHelpController()).contains("settings.faq"))

        let network = SettingsAdvancedController(theme: ThemeAppearance.resolvedTheme())
        let onNetwork = identifiers(network)
        XCTAssertTrue(onNetwork.isSuperset(of: ["settings.connection", "settings.udp", "settings.connections", "settings.proxy",
                                                "settings.proxy.type", "settings.proxy.host", "settings.proxy.port",
                                                "settings.restore"]))
        XCTAssertTrue(onNetwork.isDisjoint(with: ["settings.attachments.never", "settings.call-audio"]))
        let restore = try XCTUnwrap(network.view.allSubviews.compactMap { $0 as? AirSettingRow }
                                        .first { $0.accessibilityIdentifier == "settings.restore" })
        XCTAssertEqual(restore.titleLabel.text, String(localized: "air_settings_restore_network"))
        // KHANDAQ (redesign v2, C11 `networkPrefs`): the header says the state in the words Connection shows, above it.
        let state = try XCTUnwrap(network.view.allSubviews.first { $0.accessibilityIdentifier == "settings.network.state" } as? UILabel)
        XCTAssertEqual(state.text, AirNetworkReport(state: AirSelfNetwork.state).title)
        XCTAssertEqual(state.text, network.connectionRow.valueLabel.text)
        XCTAssertNotNil(network.connectionRow.iconView)
        network.view.frame = CGRect(x: 0, y: 0, width: 390, height: 1400)
        network.view.layoutIfNeeded()
        XCTAssertLessThan(state.convert(state.bounds, to: network.view).maxY,
                          network.connectionRow.convert(network.connectionRow.bounds, to: network.view).minY)
        assertTranslated(["air_settings_chats", "air_settings_data_storage", "air_settings_help",
                          "air_settings_restore_network", "air_settings_calls", "air_settings_sounds"])
    }

    /// KHANDAQ (task 19C, SET-14): the licences are Licenses on every client, in the words of the four languages;
    /// iOS said Acknowledgements, Android Open source licenses and the desktop License.
    func testTheLicencesAreLicensesInEveryLanguage() throws {
        let expected = ["en": "Licenses", "ru": "Лицензии", "ar": "التراخيص", "zh": "许可证"]
        for language in AppLanguage.supportedCodes {
            let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                                      forLocalization: language), language)
            let table = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String], language)
            if let words = expected[language] {
                XCTAssertEqual(table["settings_acknowledgements"], words, language)
            } else {
                // KHANDAQ (task 25): every other language offered has words of its own for them.
                XCTAssertFalse((table["settings_acknowledgements"] ?? "").isEmpty, language)
            }
        }
        let about = SettingsAboutController(theme: ThemeAppearance.resolvedTheme())
        about.loadViewIfNeeded()
        let licences = try XCTUnwrap(about.view.allSubviews.compactMap { $0 as? AirSettingRow }
                                         .first { $0.accessibilityIdentifier == "settings.about.licences" })
        XCTAssertEqual(licences.titleLabel.text, String(localized: "settings_acknowledgements"))

        // KHANDAQ (redesign v2, C11 `about`): the header with the app's own icon over its name, first; every row with
        // its glyph.
        let name = try XCTUnwrap(about.view.allSubviews.first { $0.accessibilityIdentifier == "settings.about.name" } as? UILabel)
        XCTAssertFalse((name.text ?? "").isEmpty)
        let icon = try XCTUnwrap(about.view.allSubviews.first { $0.accessibilityIdentifier == "settings.about.icon" } as? UIImageView)
        XCTAssertNotNil(icon.image, "the app's icon is not read from the bundle")
        XCTAssertTrue(about.view.allSubviews.compactMap { $0 as? AirSettingRow }.allSatisfy { $0.iconView != nil })
    }

    /// KHANDAQ (task 19C, G-20): Help > Report a problem is a mail to support with the system and the versions, the
    /// same mail Android and the desktop write, nothing of the person. When no app takes it, the address and those
    /// lines are copied.
    func testHelpReportsAProblemByMailToSupport() throws {
        let help = AirHelpController()
        var delivered: [SupportMail] = []
        var copied: [String] = []
        help.mail = { SupportMail(system: "iOS 18.2", version: "1.4.35", build: "143033", toxcore: "0.2.21") }
        help.deliverMail = { mail, _, taken in
            delivered.append(mail)
            taken(false)
        }
        help.copyText = { copied.append($0) }
        help.loadViewIfNeeded()
        let rows = help.view.allSubviews.compactMap { $0 as? AirSettingRow }
        XCTAssertEqual(rows.map { $0.accessibilityIdentifier ?? "" },
                       ["settings.faq", "settings.report", "settings.copy-diagnostics"])
        XCTAssertEqual(rows[1].titleLabel.text, String(localized: "air_settings_report_problem"))
        rows[1].sendActions(for: .touchUpInside)

        let mail = try XCTUnwrap(delivered.first)
        XCTAssertEqual(mail.subject, "Khandaq 1.4.35 (iOS 18.2)")
        XCTAssertEqual(mail.body, "OS: iOS 18.2\nKhandaq version: 1.4.35 (143033)\ntoxcore: 0.2.21\n\n")
        XCTAssertEqual(mail.mailtoURL?.absoluteString,
                       "mailto:support@khandaq.org?subject=Khandaq%201.4.35%20%28iOS%2018.2%29"
                           + "&body=OS%3A%20iOS%2018.2%0D%0AKhandaq%20version%3A%201.4.35%20%28143033%29"
                           + "%0D%0Atoxcore%3A%200.2.21%0D%0A%0D%0A")
        XCTAssertEqual(copied, ["support@khandaq.org\n\nOS: iOS 18.2\nKhandaq version: 1.4.35 (143033)\ntoxcore: 0.2.21\n\n"])

        let current = SupportMail.current()
        XCTAssertEqual(current.system, "\(UIDevice.current.systemName) \(UIDevice.current.systemVersion)")
        XCTAssertEqual(current.toxcore, OCTTox.version() ?? "?")
        assertTranslated(["air_settings_report_problem", "air_report_no_mail_app"])
    }

    /// KHANDAQ (task 19C, NOT-05): Notify about new messages and Sound, as on Android and the desktop, show what iOS
    /// allows Khandaq now: the system owns them. A tap opens their page in the settings (the app's notifications from
    /// iOS 16, else the app's page), and the rows are read again when the screen comes back.
    func testNotificationsShowTheSystemStateAndOpenItsPage() throws {
        let allowed = SystemNotificationState(authorization: .authorized, sound: .enabled)
        XCTAssertTrue(allowed.notify)
        XCTAssertTrue(allowed.sound)
        let quiet = SystemNotificationState(authorization: .authorized, sound: .disabled)
        XCTAssertTrue(quiet.notify)
        XCTAssertFalse(quiet.sound)
        XCTAssertTrue(SystemNotificationState(authorization: .provisional, sound: .enabled).notify)
        XCTAssertTrue(SystemNotificationState(authorization: .ephemeral, sound: .enabled).notify)
        let denied = SystemNotificationState(authorization: .denied, sound: .enabled)
        XCTAssertFalse(denied.notify)
        XCTAssertFalse(denied.sound)
        XCTAssertFalse(SystemNotificationState(authorization: .notDetermined, sound: .enabled).notify)

        XCTAssertEqual(SystemNotificationState.settingsURLString(notificationPageExists: false),
                       UIApplicationOpenSettingsURLString)
        if #available(iOS 16.0, *) {
            XCTAssertEqual(SystemNotificationState.settingsURLString(notificationPageExists: true),
                           UIApplicationOpenNotificationSettingsURLString)
            XCTAssertEqual(SystemNotificationState.settingsURL().absoluteString,
                           UIApplicationOpenNotificationSettingsURLString)
        }

        let screen = AirNotificationsController()
        var state = SystemNotificationState(authorization: .denied, sound: .enabled)
        var opened: [URL] = []
        screen.readSystemState = { done in done(state) }
        screen.openURL = { opened.append($0) }
        screen.loadViewIfNeeded()
        screen.refreshSystemState()
        let off = String(localized: "air_settings_system_off")
        let on = String(localized: "air_settings_system_on")
        XCTAssertEqual(screen.notifyRow.valueLabel.text, off)
        XCTAssertEqual(screen.soundRow.valueLabel.text, off)
        XCTAssertEqual(screen.notifyRow.titleLabel.text, String(localized: "air_settings_notify"))
        screen.notifyRow.sendActions(for: .touchUpInside)
        screen.soundRow.sendActions(for: .touchUpInside)
        XCTAssertEqual(opened, [SystemNotificationState.settingsURL(), SystemNotificationState.settingsURL()])
        // Back from the settings, the rows say the new state.
        state = SystemNotificationState(authorization: .authorized, sound: .disabled)
        NotificationCenter.default.post(name: NSNotification.Name.UIApplicationDidBecomeActive, object: nil)
        RunLoop.main.run(until: Date().addingTimeInterval(0.1))
        XCTAssertEqual(screen.notifyRow.valueLabel.text, on)
        XCTAssertEqual(screen.soundRow.valueLabel.text, off)
        assertTranslated(["air_settings_notify", "air_settings_notification_sound", "air_settings_system_on",
                          "air_settings_system_off", "air_settings_notify_system_note"])
    }

    /// KHANDAQ (task 19C, NOT-09): while our status is Busy, with Sound while Busy off, no chat sound plays, as on the
    /// desktop: not message_in, not the notification's, not message_out, here or in the push extension; with the
    /// switch on, or another status, they play as before.
    func testBusyKeepsTheChatSoundsQuietUnlessSoundWhileBusy() {
        XCTAssertTrue(AirOwnStatus.quiet(status: .busy, busySound: false))
        XCTAssertFalse(AirOwnStatus.quiet(status: .busy, busySound: true))
        XCTAssertFalse(AirOwnStatus.quiet(status: .away, busySound: false))
        XCTAssertFalse(AirOwnStatus.quiet(status: OCTToxUserStatus.none, busySound: false))

        var open = ChatSoundFacts(event: .message)
        open.chatIsOpen = true
        var other = ChatSoundFacts(event: .message)
        other.appIsActive = false
        let sent = ChatSoundFacts(event: .sent)
        XCTAssertEqual(ChatSoundPolicy.sound(for: open), .messageIn)
        XCTAssertEqual(ChatSoundPolicy.sound(for: other), .notification)
        XCTAssertEqual(ChatSoundPolicy.sound(for: sent), .messageOut)
        for var facts in [open, other, sent] {
            facts.busyQuiet = true
            XCTAssertNil(ChatSoundPolicy.sound(for: facts))
        }
        // A push shows, without its sound.
        let push = PushSound.facts(eventKey: nil, chatKey: nil, record: nil, inCall: false, lastChatSoundAt: nil,
                                   now: Date(), busyQuiet: true)
        let decision = ChatSoundPolicy.decision(for: push)
        XCTAssertEqual(decision.presentation, .shown)
        XCTAssertNil(decision.sound)
        XCTAssertEqual(ChatSoundPolicy.sound(for: PushSound.facts(eventKey: nil, chatKey: nil, record: nil, inCall: false,
                                                                  lastChatSoundAt: nil, now: Date())), .notification)
    }

    /// KHANDAQ (task 19C, NOT-09): Settings > Notifications > Sound while Busy, as on Android and the desktop, off at
    /// first; the switch keeps its choice.
    func testNotificationsHaveSoundWhileBusy() throws {
        let defaults = UserDefaultsManager()
        let before = defaults.busySound
        defer {
            defaults.busySound = before
        }
        defaults.busySound = false
        let screen = AirNotificationsController()
        screen.readSystemState = { _ in }
        screen.loadViewIfNeeded()
        let toggle = try XCTUnwrap(screen.view.allSubviews.compactMap { $0 as? UISwitch }
            .first { $0.accessibilityIdentifier == "settings.busy-sound" })
        XCTAssertEqual(toggle.accessibilityLabel, String(localized: "air_settings_busy_sound"))
        XCTAssertFalse(toggle.isOn)
        toggle.isOn = true
        toggle.sendActions(for: .valueChanged)
        XCTAssertTrue(defaults.busySound)
        assertTranslated(["air_settings_busy_sound", "air_settings_busy_sound_note", "air_you_own_status",
                          "air_you_own_status_online", "air_you_own_status_away", "air_you_own_status_busy"])
    }

    /// KHANDAQ (task 19C, SET-03): Settings > Chats > Hide emoji of living beings, as on Android and the desktop, off
    /// at first. The emoji keyboard is the system's, so on iOS it takes the faces out of the quick reactions; the
    /// heart, the hands and the fire stay, as on the other clients.
    func testHideEmojiOfLivingBeingsTakesTheFacesOutOfTheQuickReactions() throws {
        XCTAssertEqual(ChatReactionBar.quickReactions(hidingLivingBeings: false), ["❤️", "👍", "👎", "😂", "😮", "😢", "🔥"])
        XCTAssertEqual(ChatReactionBar.quickReactions(hidingLivingBeings: true), ["❤️", "👍", "👎", "🔥"])
        let defaults = UserDefaultsManager()
        let before = defaults.hideLivingEmoji
        defer {
            defaults.hideLivingEmoji = before
        }
        defaults.hideLivingEmoji = false
        let wide = ChatReactionBar.barWidth()
        let screen = AirChatsController(submanagerObjects: nil)
        screen.loadViewIfNeeded()
        let toggle = try XCTUnwrap(screen.view.allSubviews.compactMap { $0 as? UISwitch }
            .first { $0.accessibilityIdentifier == "settings.hide-living-emoji" })
        XCTAssertEqual(toggle.accessibilityLabel, String(localized: "air_settings_hide_living_emoji"))
        // KHANDAQ (redesign v2, C11 `chatPrefs`): its line is the note under its card, and still the switch's hint.
        XCTAssertEqual(toggle.accessibilityHint, String(localized: "air_settings_hide_living_emoji_detail"))
        XCTAssertTrue(screen.view.allSubviews.contains { ($0 as? UILabel)?.text == String(localized: "air_settings_hide_living_emoji_detail") })
        XCTAssertFalse(toggle.isOn)
        toggle.isOn = true
        toggle.sendActions(for: .valueChanged)
        XCTAssertTrue(defaults.hideLivingEmoji)
        XCTAssertEqual(ChatReactionBar.quickReactions, ["❤️", "👍", "👎", "🔥"])
        XCTAssertLessThan(ChatReactionBar.barWidth(), wide)
        assertTranslated(["air_settings_hide_living_emoji", "air_settings_hide_living_emoji_detail"])
    }

    /// KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1, MSG-32): Settings > Chats, after Hide emoji of living beings:
    /// Text formatting, a segment of Off, Keep the marks and Hide the marks, Keep the marks at first; then Colored names
    /// in groups, a switch, on at first. A new choice is kept and makes the app again (the text settings' notice), so
    /// every message is drawn in it, and the app comes back to this screen.
    func testChatsHasTextFormattingAndColoredNamesAfterHideEmoji() throws {
        let suiteName = "khandaq.tests.chat-words-look"
        UserDefaults().removePersistentDomain(forName: suiteName)
        let saved = ChatWordsLook.defaults
        ChatWordsLook.defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer {
            ChatWordsLook.defaults = saved
            UserDefaults().removePersistentDomain(forName: suiteName)
        }
        let screen = AirChatsController(submanagerObjects: nil)
        screen.loadViewIfNeeded()
        let order = screen.view.allSubviews.compactMap { $0.accessibilityIdentifier }
            .filter { ["settings.group-events", "settings.hide-living-emoji", "settings.text-formatting",
                       "settings.colored-names"].contains($0) }
        XCTAssertEqual(order, ["settings.group-events", "settings.hide-living-emoji", "settings.text-formatting",
                               "settings.colored-names"])

        let control = screen.textFormattingControl
        XCTAssertEqual(control.accessibilityLabel, String(localized: "air_text_formatting"))
        let options = control.allSubviews.compactMap { $0 as? UIControl }.filter { $0.accessibilityIdentifier != nil }
        XCTAssertEqual(options.map { $0.accessibilityIdentifier ?? "" },
                       ["settings.text-formatting.off", "settings.text-formatting.keep", "settings.text-formatting.hide"])
        XCTAssertEqual(control.selectedIndex, TextFormat.Mode.keep.rawValue)
        let redrawn = expectation(forNotification: ThemeAppearance.textDidChangeNotification, object: nil)
        options[2].sendActions(for: .touchUpInside)
        wait(for: [redrawn], timeout: 1)
        XCTAssertEqual(ChatWordsLook.textFormatting, .hide)
        var notices = 0
        let observer = NotificationCenter.default.addObserver(forName: ThemeAppearance.textDidChangeNotification,
                                                              object: nil, queue: nil) { _ in notices += 1 }
        defer {
            NotificationCenter.default.removeObserver(observer)
        }
        options[2].sendActions(for: .touchUpInside)
        XCTAssertEqual(notices, 0, "the choice already made changes nothing")

        let toggle = try XCTUnwrap(screen.view.allSubviews.compactMap { $0 as? UISwitch }
            .first { $0.accessibilityIdentifier == "settings.colored-names" })
        XCTAssertEqual(toggle.accessibilityLabel, String(localized: "air_colored_names_in_groups"))
        XCTAssertTrue(toggle.isOn)
        toggle.isOn = false
        toggle.sendActions(for: .valueChanged)
        XCTAssertFalse(ChatWordsLook.coloredNamesInGroups)
        XCTAssertEqual(notices, 1)
        assertTranslated(["air_text_formatting", "air_text_formatting_off", "air_text_formatting_keep",
                          "air_text_formatting_hide", "air_colored_names_in_groups"])

        // A rebuild of the app for a new choice comes back to Settings > Chats, as it does to Appearance.
        let app = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("Antidote")
        let session = try String(contentsOf: app.appendingPathComponent("ActiveSessionCoordinator.swift"), encoding: .utf8)
        XCTAssertTrue(session.contains("if controller is AirChatsController {\n                return .chats"))
        XCTAssertTrue(session.contains("case .chats:\n                showSettings(options: SettingsTabCoordinator.chatsOptions"))
        let settings = try String(contentsOf: app.appendingPathComponent("SettingsTabCoordinator.swift"), encoding: .utf8)
        XCTAssertTrue(settings.contains("case .chats:\n                navigationController.pushViewController(AirChatsController("))
    }

    /// KHANDAQ (task 43, SET-16, docs/VIDEO-MESSAGES.md section 2 "Mirror video messages"): Settings > Chats ends with
    /// Mirror video messages, after Colored names in groups, on a card of its own with its line as the note under it and
    /// the switch's hint, off at first; turned on, a recording to come mirrors the front camera's circle.
    func testChatsEndsWithMirrorVideoMessagesOffAtFirst() throws {
        let defaults = UserDefaultsManager()
        let before = defaults.mirrorVideoMessages
        defer {
            defaults.mirrorVideoMessages = before
        }
        defaults.mirrorVideoMessages = false
        let screen = AirChatsController(submanagerObjects: nil)
        screen.loadViewIfNeeded()
        let order = screen.view.allSubviews.compactMap { $0.accessibilityIdentifier }
            .filter { ["settings.colored-names", "settings.mirror-video-messages"].contains($0) }
        XCTAssertEqual(order, ["settings.colored-names", "settings.mirror-video-messages"])
        let toggle = try XCTUnwrap(screen.view.allSubviews.compactMap { $0 as? UISwitch }
            .first { $0.accessibilityIdentifier == "settings.mirror-video-messages" })
        XCTAssertEqual(toggle.accessibilityLabel, String(localized: "video_message_mirror_setting"))
        XCTAssertEqual(toggle.accessibilityHint, String(localized: "video_message_mirror_setting_note"))
        XCTAssertTrue(screen.view.allSubviews.contains { ($0 as? UILabel)?.text == String(localized: "video_message_mirror_setting_note") })
        XCTAssertFalse(toggle.isOn)
        toggle.isOn = true
        toggle.sendActions(for: .valueChanged)
        XCTAssertTrue(UserDefaultsManager().mirrorVideoMessages)
        toggle.isOn = false
        toggle.sendActions(for: .valueChanged)
        XCTAssertFalse(UserDefaultsManager().mirrorVideoMessages)
        assertTranslated(["video_message_mirror_setting", "video_message_mirror_setting_note"])
    }

    /// KHANDAQ (task 19C, SET-13): Help > Copy diagnostics, as on Android and the desktop: the text the Network
    /// screen copies goes to the clipboard, and nowhere else.
    func testHelpCopiesTheDiagnostics() throws {
        let help = AirHelpController()
        var copied: [String] = []
        help.collectDiagnostics = { done in done("version=1.4.35\ntoxcore=0.2.21") }
        help.copyText = { copied.append($0) }
        help.loadViewIfNeeded()
        let row = try XCTUnwrap(help.view.allSubviews.compactMap { $0 as? AirSettingRow }
            .first { $0.accessibilityIdentifier == "settings.copy-diagnostics" })
        XCTAssertEqual(row.titleLabel.text, String(localized: "air_network_copy_diagnostics"))
        row.sendActions(for: .touchUpInside)
        XCTAssertEqual(copied, ["version=1.4.35\ntoxcore=0.2.21"])
        assertTranslated(["air_network_copy_diagnostics", "air_network_diagnostics_copied"])
    }

    /// KHANDAQ (task 19C, G-20): Help > FAQ opens the questions of the site, as Android and the desktop do.
    func testTheFaqOpensTheQuestionsOfTheSite() {
        XCTAssertEqual(FAQController.url.absoluteString, "https://khandaq.org/#questions")
    }

    /// KHANDAQ (ideas 1): the language on the first screen of Settings, the one in effect beside it. Redesign v2 (C11
    /// `language`): the row opens Settings > Language, whose check rows are each language in its own words and read
    /// in it; KHANDAQ (task 19C, SET-07): "Match system" first, as on Android and the desktop, chosen while the app
    /// follows the phone. The check follows a pick that rebuilds nothing (the phone of the tests speaks English).
    func testSettingsHasTheLanguageWithItsScreen() throws {
        try withStoredLanguage {
            UserDefaults.standard.removeObject(forKey: AppLanguage.storageKey)
            let settings = SettingsMainController(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: nil)
            let sections = SettingsSectionsSpy()
            settings.delegate = sections
            settings.loadViewIfNeeded()
            settings.viewWillAppear(false)
            let row = try XCTUnwrap(settings.view.allSubviews.compactMap { $0 as? AirSettingRow }
                                        .first { $0.accessibilityIdentifier == "settings.main.language" })
            let system = String(localized: "settings_language_system")
            XCTAssertEqual(row.accessibilityLabel, String(localized: "settings_language"))
            XCTAssertEqual(row.accessibilityValue, system)
            row.sendActions(for: .touchUpInside)
            XCTAssertEqual(sections.shown, ["language"], "the row opened no Language screen")

            let language = AirLanguageController()
            language.loadViewIfNeeded()
            XCTAssertEqual(language.title, String(localized: "settings_language_title"))
            XCTAssertEqual(language.view.accessibilityIdentifier, "settings.language.screen")
            XCTAssertEqual(language.choiceRows.map { $0.accessibilityLabel ?? "" },
                           [system] + AppLanguage.supportedCodes.map { AppLanguage.nativeName(for: $0) })
            XCTAssertEqual(language.choiceRows.map { $0.accessibilityIdentifier ?? "" },
                           ["settings.language.system"] + AppLanguage.supportedCodes.map { "settings.language." + $0 })
            XCTAssertEqual(language.choiceRows.dropFirst().map { $0.accessibilityLanguage ?? "" }, AppLanguage.supportedCodes)
            XCTAssertEqual(language.choiceRows.filter { $0.isSelected }, [language.choiceRows[0]])
            assertTranslated(["settings_language_title", "settings_language_system"])

            let english = try XCTUnwrap(language.choiceRows.first { $0.accessibilityIdentifier == "settings.language.en" })
            english.sendActions(for: .touchUpInside)
            XCTAssertEqual(UserDefaults.standard.string(forKey: AppLanguage.storageKey), "en")
            XCTAssertEqual(language.choiceRows.filter { $0.isSelected }, [english])
            language.choiceRows[0].sendActions(for: .touchUpInside)
            XCTAssertTrue(AppLanguage.followsSystem)
            XCTAssertEqual(language.choiceRows.filter { $0.isSelected }, [language.choiceRows[0]])
        }
    }

    /// KHANDAQ (task 19C, SET-07): a pick is kept and named; "Match system" forgets it and the app's own list of
    /// languages, so the phone's language is in effect and followed. A stored language the app no longer speaks
    /// follows the phone too. The phone of the tests speaks English, so no choice here rebuilds the interface.
    func testMatchSystemForgetsThePickAndFollowsThePhone() throws {
        try withStoredLanguage {
            let domain = try XCTUnwrap(Bundle.main.bundleIdentifier)
            func ownList() -> Any? {
                return UserDefaults.standard.persistentDomain(forName: domain)?[AppLanguage.systemLanguagesKey]
            }
            UserDefaults.standard.removeObject(forKey: AppLanguage.storageKey)
            XCTAssertTrue(AppLanguage.followsSystem)
            XCTAssertEqual(AppLanguage.choiceName, String(localized: "settings_language_system"))
            var chosen = 0

            AirLanguageSheet.pick("en", window: nil) { chosen += 1 }
            XCTAssertEqual(UserDefaults.standard.string(forKey: AppLanguage.storageKey), "en")
            XCTAssertFalse(AppLanguage.followsSystem)
            XCTAssertEqual(AppLanguage.choiceName, "English")
            XCTAssertEqual(ownList() as? [String], ["en"])
            XCTAssertEqual(chosen, 1)
            AirLanguageSheet.pick("en", window: nil) { chosen += 1 }
            XCTAssertEqual(chosen, 1, "the same pick again changes nothing")

            AirLanguageSheet.pick(nil, window: nil) { chosen += 1 }
            XCTAssertNil(UserDefaults.standard.object(forKey: AppLanguage.storageKey))
            XCTAssertNil(ownList())
            XCTAssertTrue(AppLanguage.followsSystem)
            XCTAssertEqual(AppLanguage.current, "en")
            XCTAssertEqual(chosen, 2)
            AirLanguageSheet.pick(nil, window: nil) { chosen += 1 }
            XCTAssertEqual(chosen, 2, "following already, Match system changes nothing")

            // A stored language outside the set (Hebrew) reads as Match system, whichever languages are offered.
            UserDefaults.standard.set("he", forKey: AppLanguage.storageKey)
            XCTAssertTrue(AppLanguage.followsSystem)
            XCTAssertEqual(AppLanguage.current, "en")
        }
    }

    /// Runs `body`, then puts back the stored language and the app's own list of languages, and their bundle.
    private func withStoredLanguage(_ body: () throws -> Void) throws {
        let domain = try XCTUnwrap(Bundle.main.bundleIdentifier)
        let stored = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        let ownList = UserDefaults.standard.persistentDomain(forName: domain)?[AppLanguage.systemLanguagesKey]
        defer {
            UserDefaults.standard.set(stored, forKey: AppLanguage.storageKey)
            UserDefaults.standard.set(ownList, forKey: AppLanguage.systemLanguagesKey)
            AppLanguage.applyAtLaunch()
        }
        try body()
    }

    /// KHANDAQ (ideas 1): the app ships the tables of the languages it speaks, and its Info.plist names
    /// those four; the old Antidote translations are no longer in the build.
    func testEveryLanguageOfTheSheetShipsItsTables() {
        for language in AppLanguage.supportedCodes {
            for table in ["Localizable", "InfoPlist"] {
                XCTAssertNotNil(Bundle.main.path(forResource: table, ofType: "strings", inDirectory: nil, forLocalization: language),
                                "\(language) has no \(table).strings")
            }
        }
        let declared = Bundle.main.object(forInfoDictionaryKey: "CFBundleLocalizations") as? [String]
        XCTAssertEqual(declared.map { Set($0) }, Set(AppLanguage.supportedCodes))
    }

    func testTheThemeIsASegmentWithTheSystemFirstShowingTheStoredChoice() {
        let appearance = AirAppearanceController()
        appearance.loadViewIfNeeded()
        let options = appearance.themeControl.allSubviews.compactMap { $0.accessibilityIdentifier }
        XCTAssertEqual(options, ["settings.theme.system", "settings.theme.light", "settings.theme.dark"])
        XCTAssertEqual(appearance.themeControl.selectedIndex, ThemePreference.allCases.firstIndex(of: ThemeAppearance.preference))
    }

    /// KHANDAQ (redesign v2, C11 `appearance`; Android d70cd6e33): the kit's reset glyph at the end of the bar, named
    /// as the Restore row, asking the row's question; the row stays.
    func testAppearanceHasTheResetGlyphInItsBarAndKeepsTheRow() throws {
        let appearance = AirAppearanceController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = UINavigationController(rootViewController: appearance)
        window.isHidden = false
        defer {
            window.rootViewController?.dismiss(animated: false, completion: nil)
            window.isHidden = true
        }
        window.layoutIfNeeded()
        let item = try XCTUnwrap(appearance.navigationItem.rightBarButtonItem)
        XCTAssertEqual(item.accessibilityIdentifier, "settings.restore-appearance.bar")
        XCTAssertEqual(item.accessibilityLabel, String(localized: "settings_restore_appearance"))
        XCTAssertNotNil(item.image)
        XCTAssertTrue(appearance.view.allSubviews.contains { $0.accessibilityIdentifier == "settings.restore-appearance" },
                      "the Restore row went")
        let action = try XCTUnwrap(item.action)
        XCTAssertTrue(item.target === appearance)
        _ = appearance.perform(action)
        let question = try XCTUnwrap(appearance.presentedViewController as? UIAlertController, "the glyph asks nothing")
        XCTAssertEqual(question.title, String(localized: "settings_restore_appearance_question"))
    }

    func testTheSegmentSaysOnlyAChoiceThatChanges() {
        let segment = AirSegmentedControl(label: "Theme", titles: ["System", "Light", "Dark"],
                                          identifiers: ["system", "light", "dark"], selectedIndex: 0)
        var changes = 0
        segment.onValueChange {
            changes += 1
        }
        let options = segment.allSubviews.compactMap { $0 as? UIControl }.filter { $0.accessibilityIdentifier != nil }
        XCTAssertEqual(options.count, 3)

        options[1].sendActions(for: .touchUpInside)
        XCTAssertEqual(segment.selectedIndex, 1)
        XCTAssertEqual(changes, 1)
        XCTAssertTrue(options[1].accessibilityTraits & UIAccessibilityTraitSelected != 0)
        XCTAssertTrue(options[0].accessibilityTraits & UIAccessibilityTraitSelected == 0)

        options[1].sendActions(for: .touchUpInside)
        XCTAssertEqual(changes, 1, "the option already chosen is no change")

        segment.select(2)
        XCTAssertEqual(segment.selectedIndex, 2)
        XCTAssertEqual(changes, 1, "a choice shown from the stored value is not sent back")
    }

    func testTheSegmentStandsInAColumnWhenItsWordsDoNotFit() {
        XCTAssertFalse(laidOutSegment(width: 320, titles: ["System", "Light", "Dark"]).isStacked)
        XCTAssertTrue(laidOutSegment(width: 140, titles: ["As in the system", "Light", "Dark"]).isStacked)
    }

    func testAnAttachmentChoiceIsStoredAndMarked() {
        UserDefaultsManager().autodownloadImages = .Never
        let data = AirDataStorageController()
        data.loadViewIfNeeded()
        let rows = data.view.allSubviews.compactMap { $0 as? AirChoiceRow }
        XCTAssertEqual(rows.map { $0.accessibilityIdentifier ?? "" },
                       ["settings.attachments.never", "settings.attachments.wifi", "settings.attachments.always"])
        XCTAssertEqual(rows.map { $0.isSelected }, [true, false, false])

        rows[1].sendActions(for: .touchUpInside)
        XCTAssertEqual(UserDefaultsManager().autodownloadImages, .UsingWiFi)
        XCTAssertEqual(rows.map { $0.isSelected }, [false, true, false])
    }

    func testAValueStandsOnTheTrailingSideNextToTheChevron() {
        let row = AirSettingRow(title: "Appearance", value: "Match system")
        laidOut(row, width: 390)
        let value = row.valueLabel.convert(row.valueLabel.bounds, to: row)
        let chevron = row.allSubviews.first(where: { $0 is UIImageView })!
        let chevronFrame = chevron.convert(chevron.bounds, to: row)
        XCTAssertEqual(row.valueLabel.textAlignment, .right)
        XCTAssertEqual(value.maxX, chevronFrame.minX - KQSpace.x8, accuracy: 0.5, "the value does not end at the chevron")
        XCTAssertEqual(atan2(chevron.transform.b, chevron.transform.a), -.pi / 2, accuracy: 0.01, "the chevron does not point right")

        // Read right to left (a view turned after it was laid out, as the snapshot tests do): the value
        // keeps to the left side and the chevron points left.
        ([row] + row.allSubviews).forEach { $0.semanticContentAttribute = .forceRightToLeft }
        XCTAssertEqual(row.valueLabel.textAlignment, .left)
        XCTAssertEqual(atan2(chevron.transform.b, chevron.transform.a), .pi / 2, accuracy: 0.01, "the chevron does not point left")
    }

    func testALongTitleBesideASwitchWrapsInsteadOfBeingCut() {
        let title = "Подавление эха и выравнивание громкости в звонках с плохой связью"
        let row = AirSettingRow.toggle(title: title, isOn: true, identifier: "settings.test") { _ in }
        laidOut(row, width: 320)
        let label = row.titleLabel
        let needed = label.sizeThatFits(CGSize(width: label.bounds.width, height: .greatestFiniteMagnitude)).height
        XCTAssertGreaterThan(label.bounds.height, label.font.lineHeight * 1.5, "the title stays on one line")
        XCTAssertGreaterThanOrEqual(label.bounds.height + 0.5, needed, "the title is cut")
    }

    func testAChoiceAloneInItsRowStandsLevelWithItsMark() throws {
        let row = AirChoiceRow(title: "Using Wi-Fi")
        laidOut(row, width: 390)
        // KHANDAQ (redesign v2, b9362f27f): the mark is the kit's check at the trailing side, no longer a ringed radio.
        let mark = try XCTUnwrap(row.subviews.first { $0 is UIImageView }, "no check in the row")
        let title = try XCTUnwrap(row.allSubviews.compactMap { $0 as? UILabel }.first)
        let titleFrame = title.convert(title.bounds, to: row)
        XCTAssertEqual(mark.frame.midY, titleFrame.midY, accuracy: 1.5, "the mark is not level with the words")
        XCTAssertEqual(row.bounds.height, AirSettingRow.minHeight, accuracy: 0.5,
                       "a one-line choice is not one row high")
        XCTAssertEqual(titleFrame.height, ceil(title.intrinsicContentSize.height), accuracy: 1, "the title is stretched")
    }

    // MARK: - Privacy switches (ideas 1)

    private static let receiptsKey = "user-info/send-read-receipts"
    private static let typingKey = "user-info/send-typing-indicator"

    func testReadReceiptsAndTypingAreOnUntilTurnedOff() {
        withStoredPrivacy(receipts: nil, typing: nil) {
            XCTAssertTrue(UserDefaultsManager().sendReadReceipts)
            XCTAssertTrue(UserDefaultsManager().sendTypingIndicator)
        }
        withStoredPrivacy(receipts: false, typing: false) {
            XCTAssertFalse(UserDefaultsManager().sendReadReceipts)
            XCTAssertFalse(UserDefaultsManager().sendTypingIndicator)
        }
    }

    func testPrivacyHasBothSwitchesAboveBlockedAndAppliesThem() throws {
        try withStoredPrivacy(receipts: nil, typing: nil) {
            let privacy = AirPrivacyController()
            var applied: [Bool] = []
            privacy.onReadReceiptsChange = { applied.append($0) }
            privacy.loadViewIfNeeded()
            let switches = privacy.view.allSubviews.compactMap { $0 as? UISwitch }
            XCTAssertEqual(switches.map { $0.accessibilityIdentifier ?? "" }, ["settings.read-receipts", "settings.typing"])
            XCTAssertEqual(switches.map { $0.isOn }, [true, true])
            let blocked = try XCTUnwrap(privacy.view.allSubviews.first { $0.accessibilityIdentifier == "air.settings.privacy.blocked" })
            privacy.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            privacy.view.layoutIfNeeded()
            XCTAssertLessThan(switches[1].convert(switches[1].bounds, to: privacy.view).minY,
                              blocked.convert(blocked.bounds, to: privacy.view).minY, "the switches are not above Blocked")

            switches[0].isOn = false
            switches[0].sendActions(for: .valueChanged)
            XCTAssertFalse(UserDefaultsManager().sendReadReceipts)
            XCTAssertEqual(applied, [false], "the running session was not told")

            switches[1].isOn = false
            switches[1].sendActions(for: .valueChanged)
            XCTAssertFalse(UserDefaultsManager().sendTypingIndicator)
            XCTAssertEqual(applied, [false], "typing is not a receipts change")
        }
    }

    /// KHANDAQ (redesign v2, C11 `privacy`, `help`): the rows with the kit's glyphs; what read receipts mean is the note
    /// under the switches' card, said once; Blocked and Hidden in groups have no heading repeating their titles; Copy
    /// diagnostics stands in a card of its own.
    func testPrivacyAndHelpHaveTheKitsGlyphsAndNotes() throws {
        let privacy = AirPrivacyController()
        privacy.loadViewIfNeeded()
        let rows = privacy.view.allSubviews.compactMap { $0 as? AirSettingRow }
        for identifier in ["air.settings.privacy.lock", "air.settings.privacy.blocked", "air.settings.privacy.hidden"] {
            let row = try XCTUnwrap(rows.first { $0.accessibilityIdentifier == identifier }, identifier)
            XCTAssertNotNil(row.iconView, identifier)
        }
        let texts = privacy.view.allSubviews.compactMap { ($0 as? UILabel)?.text }
        XCTAssertEqual(texts.filter { $0 == String(localized: "air_privacy_read_receipts_detail") }.count, 1)
        XCTAssertEqual(texts.filter { $0 == String(localized: "air_blocked_title") }.count, 1)
        XCTAssertEqual(texts.filter { $0 == String(localized: "air_hidden_title") }.count, 1)

        let help = AirHelpController()
        help.loadViewIfNeeded()
        let helpRows = help.view.allSubviews.compactMap { $0 as? AirSettingRow }
        XCTAssertTrue(helpRows.allSatisfy { $0.iconView != nil })
        XCTAssertTrue(helpRows[0].superview === helpRows[1].superview)
        XCTAssertFalse(helpRows[1].superview === helpRows[2].superview)
    }

    /// KHANDAQ (redesign v2, C11 `blocked`): Unblock is the kit's link with its glyph, one button of a target's height;
    /// with no key blocked the page is the kit's empty state with its words.
    func testBlockedIsTheKitsCardsAndEmptyState() throws {
        let link = AirGlyphLink(title: String(localized: "air_blocked_unblock"), icon: "lock-open")
        link.frame = CGRect(x: 0, y: 0, width: 300, height: 100)
        let size = link.systemLayoutSizeFitting(UILayoutFittingCompressedSize)
        XCTAssertGreaterThanOrEqual(size.height, KQSize.targetIos)
        XCTAssertTrue(link.isAccessibilityElement)
        XCTAssertEqual(link.accessibilityLabel, String(localized: "air_blocked_unblock"))

        guard AirLocalStore.shared.blockedKeys.isEmpty else {
            throw XCTSkip("this simulator's profile has blocked keys")
        }
        let blocked = AirBlockedKeysController()
        blocked.loadViewIfNeeded()
        let empty = try XCTUnwrap(blocked.view.allSubviews.first { $0.accessibilityIdentifier == "air.settings.blocked.empty" } as? UILabel)
        XCTAssertEqual(empty.text, String(localized: "air_blocked_empty"))
        XCTAssertTrue(blocked.view.allSubviews.contains { $0 is AirHeroTile })
    }

    /// KHANDAQ (redesign v2, C11): Hidden in groups has Blocked's pieces: with nobody hidden, the kit's empty state with
    /// the eye over its words.
    func testHiddenInGroupsHasTheKitsEmptyState() throws {
        guard AirLocalStore.shared.hiddenMemberKeys.isEmpty else {
            throw XCTSkip("this simulator's profile hides members")
        }
        let hidden = AirHiddenMembersController(submanagerObjects: nil)
        hidden.loadViewIfNeeded()
        let empty = try XCTUnwrap(hidden.view.allSubviews.first { $0.accessibilityIdentifier == "air.settings.hidden.empty" } as? UILabel)
        XCTAssertEqual(empty.text, String(localized: "air_hidden_empty"))
        XCTAssertTrue(hidden.view.allSubviews.contains { $0 is AirHeroTile })
    }

    /// KHANDAQ (redesign v2, C11 `appearance`): the rows that open a page or a file have the kit's glyphs.
    func testAppearanceRowsThatOpenHaveTheirGlyphs() {
        let appearance = AirAppearanceController()
        appearance.loadViewIfNeeded()
        for row in [appearance.yourColoursRow, appearance.wallpaperRow, appearance.exportRow, appearance.importRow] {
            XCTAssertNotNil(row.iconView, row.titleLabel.text ?? "")
        }
        XCTAssertNil(appearance.restoreRow.iconView)
    }

    /// KHANDAQ (19.12.2026, the RTL audit): the times of the text preview are written as the log writes the time of a
    /// message, on the system's clock in the app's language and digits: Arabic-Indic digits in Arabic, as Android's
    /// preview. They were "10:02", "10:03" and "10:04" in every language.
    func testTheTimesOfThePreviewAreWrittenAsTheLogWritesThem() {
        let saved = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        let savedSystem = UserDefaults.standard.object(forKey: AppLanguage.systemLanguagesKey)
        defer {
            UserDefaults.standard.set(saved, forKey: AppLanguage.storageKey)
            UserDefaults.standard.set(savedSystem, forKey: AppLanguage.systemLanguagesKey)
            AppLanguage.applyAtLaunch()
        }
        let tenTwo = Calendar.current.date(bySettingHour: 10, minute: 2, second: 0, of: Date()) ?? Date()
        for language in ["en", "ru", "ar"] {
            AppLanguage.set(language)
            let written = AirTypePreview.time(10, 2)
            XCTAssertEqual(written, DateFormatter(type: .time).string(from: tenTwo), language)
            XCTAssertLessThanOrEqual(written.filter { $0 == ":" }.count, 1, "\(language): \(written) has its seconds")
        }
        AppLanguage.set("ar")
        let arabic = AirTypePreview.time(10, 4)
        XCTAssertTrue(arabic.unicodeScalars.contains { (0x0660...0x0669).contains($0.value) }, "\(arabic) has no Arabic-Indic digit")
        XCTAssertFalse(arabic.unicodeScalars.contains { (0x30...0x39).contains($0.value) }, "\(arabic) has a digit 0 to 9")
    }

    /// KHANDAQ (redesign v2, C11 `appearance`): the theme cards stand in the kit's grid: three to a row on a phone of the
    /// kit (3 x 2), two on a narrow one; the first at the start, the last of a row at its end, the rows apart; mirrored
    /// right to left.
    func testTheThemeCardsStandInTheKitsGrid() {
        func grid(width: CGFloat, rightToLeft: Bool = false) -> AirThemeCardRow {
            let row = AirThemeCardRow()
            row.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
            row.frame = CGRect(x: 0, y: 0, width: width, height: 400)
            row.layoutIfNeeded()
            return row
        }
        let phone = grid(width: 390 - 2 * KQSpace.x16)
        XCTAssertEqual(phone.columns, 3)
        let cards = phone.cards
        XCTAssertEqual(cards.count, 6)
        XCTAssertEqual(cards[0].frame.minX, 0, accuracy: 0.5)
        XCTAssertEqual(cards[2].frame.maxX, phone.bounds.width, accuracy: 0.5)
        XCTAssertEqual(cards[0].frame.minY, cards[2].frame.minY, accuracy: 0.5)
        XCTAssertGreaterThanOrEqual(cards[3].frame.minY, cards[0].frame.maxY + KQSpace.x8 - 0.5)
        XCTAssertEqual(cards[3].frame.minX, cards[0].frame.minX, accuracy: 0.5)
        XCTAssertGreaterThan(phone.intrinsicContentSize.height, cards[3].frame.maxY - 0.5)

        XCTAssertEqual(grid(width: 320 - 2 * KQSpace.x16).columns, 2)
        let mirrored = grid(width: 390 - 2 * KQSpace.x16, rightToLeft: true)
        XCTAssertEqual(mirrored.cards[0].frame.maxX, mirrored.bounds.width, accuracy: 0.5)
        XCTAssertEqual(AirThemeCardRow.columns(width: 100, count: 6), 1)
    }

    /// KHANDAQ (redesign v2, C11 `wallpaper`): the sliders have the kit's minus and plus at their ends, pictures only;
    /// Your photo is a row: its chevron before a photo, its check while the photo is chosen, the ring of the work.
    func testTheWallpaperSlidersHaveTheirEndsAndYourPhotoIsARow() {
        let slider = AirWallpaperSlider(setting: .brightness)
        XCTAssertNotNil(slider.slider.minimumValueImage)
        XCTAssertNotNil(slider.slider.maximumValueImage)
        XCTAssertEqual(slider.slider.accessibilityLabel, AirWallpaperSetting.brightness.title)

        let row = AirWallpaperPhotoRow()
        XCTAssertEqual(row.accessibilityLabel, String(localized: "settings_wallpaper_photo"))
        XCTAssertFalse(row.hasPhoto)
        XCTAssertEqual(row.accessibilityTraits & UIAccessibilityTraitSelected, 0)
        row.show(hasPhoto: true, chosen: true, working: false)
        XCTAssertTrue(row.isChosen)
        XCTAssertNotEqual(row.accessibilityTraits & UIAccessibilityTraitSelected, 0)
        row.show(hasPhoto: true, chosen: false, working: true)
        XCTAssertFalse(row.isChosen)
        XCTAssertTrue(row.progress.isAnimating)
    }

    /// Your photo's chevron points to the end of its row: right, left to right; left, right to left. The glyph is
    /// directional, so its image view mirrors it right to left by itself; the row, shown again as the screen does
    /// whenever its choice changes, turns it no further (it did, and the chevron pointed right in Arabic). The
    /// pictures are SettingsScreensSnapshotTest's Arabic wallpaper screens.
    func testYourPhotosChevronIsMirroredOnceRightToLeft() throws {
        for rightToLeft in [false, true] {
            let side = rightToLeft ? "right to left" : "left to right"
            let row = AirWallpaperPhotoRow()
            laidOut(row, width: 390)
            // Turned after it was laid out, as the snapshot tests do, then shown again as the screen does.
            ([row] + row.allSubviews).forEach {
                $0.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
            }
            row.show(hasPhoto: false, chosen: false, working: false)
            let chevron = try XCTUnwrap(row.allSubviews.compactMap { $0 as? UIImageView }
                .first { $0.image?.flipsForRightToLeftLayoutDirection == true }, "\(side): no directional glyph")
            XCTAssertFalse(chevron.isHidden, side)
            XCTAssertEqual(chevron.effectiveUserInterfaceLayoutDirection == .rightToLeft, rightToLeft,
                           "\(side): the image view does not mirror its glyph")
            XCTAssertTrue(chevron.transform.isIdentity, "\(side): the row turns its chevron besides its image view")
        }
    }

    func testThePrivacyWordsAreInEveryLanguage() {
        assertTranslated(["air_privacy_read_receipts", "air_privacy_read_receipts_detail", "air_privacy_typing"])
    }

    /// Runs `body` over the stored privacy switches as given (nil: nothing stored), then puts back what
    /// was stored.
    private func withStoredPrivacy(receipts: Bool?, typing: Bool?, _ body: () throws -> Void) rethrows {
        let defaults = UserDefaults.standard
        let keys = [AirSettingsTests.receiptsKey, AirSettingsTests.typingKey]
        let saved = keys.map { defaults.object(forKey: $0) }
        defer {
            for (key, value) in zip(keys, saved) {
                defaults.set(value, forKey: key)
            }
        }
        defaults.set(receipts, forKey: AirSettingsTests.receiptsKey)
        defaults.set(typing, forKey: AirSettingsTests.typingKey)
        try body()
    }

    /// Lays `row` out at `width` the way a column does: pinned at the top and the sides, as tall as it
    /// asks to be. The second pass is the one a label that wraps gets in the app on the next frame.
    // MARK: - Files download by themselves (0.2.57)

    private static let attachmentsKey = "user-info/autodownload-images"
    private static let appliedKey = "user-info/auto_download_default_v0257_applied"

    func testANewProfileDownloadsFilesByThemselves() {
        withStoredDownloads(attachments: nil, applied: nil) {
            XCTAssertEqual(UserDefaultsManager().autodownloadImages, .Always)
        }
    }

    func testTheFirstStartOf0257TurnsDownloadsOnOnceAndThePersonsChoiceStays() {
        withStoredDownloads(attachments: "Never", applied: nil) {
            // An existing profile with everything off.
            XCTAssertEqual(UserDefaultsManager().autodownloadImages, .Never)
            XCTAssertTrue(UserDefaultsManager().applyAutoDownloadDefaultOnce())
            XCTAssertEqual(UserDefaultsManager().autodownloadImages, .Always)

            // The person switches it off again: every later start keeps it off.
            UserDefaultsManager().autodownloadImages = .Never
            XCTAssertFalse(UserDefaultsManager().applyAutoDownloadDefaultOnce())
            XCTAssertFalse(UserDefaultsManager().applyAutoDownloadDefaultOnce())
            XCTAssertEqual(UserDefaultsManager().autodownloadImages, .Never)
        }
        withStoredDownloads(attachments: "UsingWiFi", applied: nil) {
            XCTAssertTrue(UserDefaultsManager().applyAutoDownloadDefaultOnce())
            XCTAssertEqual(UserDefaultsManager().autodownloadImages, .Always)
        }
    }

    func testTheSettingsShowTheNewStateAndSwitchItOff() {
        withStoredDownloads(attachments: nil, applied: nil) {
            UserDefaultsManager().applyAutoDownloadDefaultOnce()
            let data = AirDataStorageController()
            data.loadViewIfNeeded()
            let rows = data.view.allSubviews.compactMap { $0 as? AirChoiceRow }
            XCTAssertEqual(rows.map { $0.isSelected }, [false, false, true])

            rows[0].sendActions(for: .touchUpInside)
            XCTAssertFalse(UserDefaultsManager().applyAutoDownloadDefaultOnce())
            XCTAssertEqual(UserDefaultsManager().autodownloadImages, .Never)
        }
    }

    /// A file of theirs offered again after the connection went makes no new message, so the rule reaches it
    /// through objcTox: up to 200 MB with Always, voice notes only with Never. KHANDAQ (MED-17, parity audit 10.12): a
    /// voice note comes with Wi-Fi only on any network, and an empty file never by itself, as the rule of a phone says.
    func testAFileOfferedAgainGoesByThePersonsRule() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("auto-download-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        defer {
            try? FileManager.default.removeItem(at: directory)
        }
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let files = OCTSubmanagerFilesMock()
        let automation = AutomationCoordinator(submanagerObjects: OCTSubmanagerObjectsMock(realm: realmManager.realm),
                                               submanagerFiles: files)
        let policy = try XCTUnwrap(files.reofferAutoAcceptPolicy)
        let messageClass = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let fileClass = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self)
        func offered(_ name: String, bytes: OCTToxFileSize) -> OCTMessageAbstract {
            let file = fileClass.init()
            file.fileName = name
            file.fileSize = bytes
            let message = messageClass.init()
            message.messageFile = file
            return message
        }
        let cap: OCTToxFileSize = 200 * 1024 * 1024

        withStoredDownloads(attachments: "Always", applied: true) {
            XCTAssertTrue(policy(offered("trip.mov", bytes: cap)))
            XCTAssertFalse(policy(offered("trip.mov", bytes: cap + 1)), "a bigger file waits for a tap")
        }
        withStoredDownloads(attachments: "Never", applied: true) {
            XCTAssertFalse(policy(offered("trip.mov", bytes: 1_000)))
            XCTAssertTrue(policy(offered("note.file.m4a", bytes: 90_000)), "voice notes keep their exemption")
        }
        withStoredDownloads(attachments: "UsingWiFi", applied: true) {
            XCTAssertTrue(policy(offered("note.file.m4a", bytes: 90_000)), "a voice note comes on any network")
        }
        withStoredDownloads(attachments: "Always", applied: true) {
            XCTAssertFalse(policy(offered("empty.txt", bytes: 0)), "an empty file waits for a tap")
        }
        withExtendedLifetime(automation) {}
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 2): a file of a person or of a member that would come by itself
    /// needs the room of any other (its size and max(5 %, 100 MB)); without, it waits for a tap.
    func testAFileThatWouldComeByItselfWaitsWithoutRoomForIt() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("auto-room-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        let keptFree = AirFileLimits.freeBytes
        defer {
            AirFileLimits.freeBytes = keptFree
            try? FileManager.default.removeItem(at: directory)
        }
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let database = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: database, encryptionKey: nil))
        let files = OCTSubmanagerFilesMock()
        let groups = OCTSubmanagerGroupsMock()
        let automation = AutomationCoordinator(submanagerObjects: OCTSubmanagerObjectsMock(realm: realmManager.realm),
                                               submanagerFiles: files, submanagerGroups: groups)
        let policy = try XCTUnwrap(files.reofferAutoAcceptPolicy)
        let groupComes = try XCTUnwrap(groups.groupFileComesByItself)
        let messageClass = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let fileClass = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self)
        let file = fileClass.init()
        file.fileName = "trip.mov"
        file.fileSize = 1_000_000
        let message = messageClass.init()
        message.messageFile = file
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        let need = LargeFileRules.freeSpaceNeeded(1_000_000)

        withStoredDownloads(attachments: "Always", applied: true) {
            AirFileLimits.freeBytes = { need }
            XCTAssertTrue(policy(message))
            XCTAssertTrue(groupComes(chat, "trip.mov", 1_000_000))
            AirFileLimits.freeBytes = { need - 1 }
            XCTAssertFalse(policy(message), "a person's file waits for a tap")
            XCTAssertFalse(groupComes(chat, "trip.mov", 1_000_000), "a member's file waits for a tap")
            AirFileLimits.freeBytes = { nil }
            XCTAssertTrue(policy(message), "a room not known lets it come")
        }
        withExtendedLifetime(automation) {}
    }

    /// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): a file of another member this phone holds
    /// goes to a member that asks it alone by the downloads rule alone: the rule asks nothing of the room here, so it
    /// says nothing of it, and a choice that takes no such file by itself sends none.
    func testAFileThisPhoneHoldsGoesByTheDownloadsRuleWithoutTheRoom() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("holder-rule-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        let keptFree = AirFileLimits.freeBytes
        defer {
            AirFileLimits.freeBytes = keptFree
            try? FileManager.default.removeItem(at: directory)
        }
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let database = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: database, encryptionKey: nil))
        let groups = OCTSubmanagerGroupsMock()
        let automation = AutomationCoordinator(submanagerObjects: OCTSubmanagerObjectsMock(realm: realmManager.realm),
                                               submanagerFiles: OCTSubmanagerFilesMock(), submanagerGroups: groups)
        let wouldCome = try XCTUnwrap(groups.groupFileWouldComeByItself)
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        AirFileLimits.freeBytes = {
            XCTFail("the rule of a file this phone holds asked for the room")
            return 0
        }

        withStoredDownloads(attachments: "Always", applied: true) {
            XCTAssertTrue(wouldCome(chat, "trip.mov", 1_000_000), "a file the rule takes did not go")
        }
        withStoredDownloads(attachments: "Never", applied: true) {
            XCTAssertFalse(wouldCome(chat, "trip.mov", 1_000_000), "a file the rule does not take went")
        }
        withExtendedLifetime(automation) {}
    }

    /// Runs `body` over the stored download choice and the 0.2.57 marker as given (nil: nothing stored), then
    /// puts back what was stored.
    /// KHANDAQ (task 19C, NET-06): Restore default network settings with UDP on, the default, changes nothing and
    /// says so: no question, no restart, the switch stays on. It used to ask, restart the network and show it off.
    func testRestoringTheNetworkWithUDPOnAsksNothingAndKeepsTheSwitchOn() throws {
        try withNetworkScreen(udp: true) { controller, udpSwitch in
            let restore = try XCTUnwrap(controller.view.allSubviews.compactMap { $0 as? AirSettingRow }
                                            .first { $0.accessibilityIdentifier == "settings.restore" })
            restore.sendActions(for: .touchUpInside)
            XCTAssertNil(controller.presentedViewController, "nothing to restore, nothing to ask")
            XCTAssertTrue(UserDefaultsManager().UDPEnabled)
            XCTAssertTrue(udpSwitch.isOn)
            let toast = try XCTUnwrap(controller.view.allSubviews.compactMap { $0 as? AirToast }.first)
            XCTAssertTrue(toast.allSubviews.compactMap { ($0 as? UILabel)?.text }
                              .contains(String(localized: "air_settings_network_restored")))
        }
        assertTranslated(["air_settings_network_restored"])
    }

    /// KHANDAQ (NET-04, 14.12.2026): Use IPv6 and the local network left stored on by a run before (a full run stopped
    /// half way left them so) change nothing here: the screen of these tests stands on a new profile's switches, and
    /// puts back what was stored.
    func testTheNetworkScreenOfTheseTestsStandsOnANewProfilesSwitches() throws {
        let keys = ["user-info/ipv6-enabled", "user-info/local-discovery-enabled"]
        let saved = keys.map { UserDefaults.standard.object(forKey: $0) }
        defer {
            for (key, value) in zip(keys, saved) {
                UserDefaults.standard.set(value, forKey: key)
            }
        }
        for key in keys {
            UserDefaults.standard.set(true, forKey: key)
        }
        try withNetworkScreen(udp: true) { controller, _ in
            let restore = try XCTUnwrap(controller.view.allSubviews.compactMap { $0 as? AirSettingRow }
                                            .first { $0.accessibilityIdentifier == "settings.restore" })
            restore.sendActions(for: .touchUpInside)
            XCTAssertNil(controller.presentedViewController, "a new profile's switches: nothing to ask")
        }
        for key in keys {
            XCTAssertEqual(UserDefaults.standard.object(forKey: key) as? Bool, true, "put back")
        }
    }

    /// With UDP off it asks first: UDP turns on only with the restart that applies it. It used to turn UDP on
    /// at once, with no restart, and leave the switch off.
    func testRestoringTheNetworkWithUDPOffAsksBeforeTurningItOn() throws {
        try withNetworkScreen(udp: false) { controller, udpSwitch in
            let restore = try XCTUnwrap(controller.view.allSubviews.compactMap { $0 as? AirSettingRow }
                                            .first { $0.accessibilityIdentifier == "settings.restore" })
            restore.sendActions(for: .touchUpInside)
            XCTAssertNotNil(controller.presentedViewController, "the restart is asked for")
            XCTAssertFalse(UserDefaultsManager().UDPEnabled, "nothing changes before the answer")
            XCTAssertFalse(udpSwitch.isOn)
        }
    }

    /// KHANDAQ (task 19C, NET-02): the own proxy is a SOCKS5 proxy at an IP address, never a name, and a port from 1 to
    /// 65535, as on Android; toxcore then goes through it over TCP only, as on the desktop.
    func testTheOwnProxyIsAnIPAddressAndAPort() {
        XCTAssertEqual(OwnProxy.make(host: " 127.0.0.1 ", port: "1080"), .proxy(OwnProxy(host: "127.0.0.1", port: 1080)))
        XCTAssertEqual(OwnProxy.make(host: "::1", port: "9050"), .proxy(OwnProxy(host: "::1", port: 9050)))
        XCTAssertEqual(OwnProxy.make(host: "proxy.example.org", port: "1080"), .refused(.badHost))
        XCTAssertEqual(OwnProxy.make(host: "", port: "1080"), .refused(.badHost))
        XCTAssertEqual(OwnProxy.make(host: "10.0.0.1", port: "0"), .refused(.badPort))
        XCTAssertEqual(OwnProxy.make(host: "10.0.0.1", port: "70000"), .refused(.badPort))
        XCTAssertEqual(OwnProxy.make(host: "10.0.0.1", port: "x"), .refused(.badPort))

        let options = OCTToxOptions()
        options.udpEnabled = true
        OwnProxy(host: "127.0.0.1", port: 1080).apply(to: options)
        XCTAssertEqual(options.proxyType, .socks5)
        XCTAssertEqual(options.proxyHost, "127.0.0.1")
        XCTAssertEqual(options.proxyPort, 1080)
        XCTAssertFalse(options.udpEnabled, "through a proxy, TCP only")
    }

    /// KHANDAQ (X-2, docs/PARITY-settings.md "Network"): the proxy's rows on the Network screen. Turned on without an
    /// address that works, the switch waits for one: a field left with what cannot work is refused under the fields
    /// and nothing is kept; one that can work asks before the restart and is kept; Restore default network settings
    /// takes it back to a new profile's.
    func testTheProxyRowsRefuseWhatCannotWorkAndAskBeforeTheRestart() throws {
        let defaults = UserDefaultsManager()
        let before = (defaults.ownProxyEnabled, defaults.ownProxyHost, defaults.ownProxyPort, defaults.ownProxyKind)
        defer {
            defaults.ownProxyEnabled = before.0
            defaults.ownProxyHost = before.1
            defaults.ownProxyPort = before.2
            defaults.ownProxyKind = before.3
        }
        defaults.resetOwnProxy()
        try withNetworkScreen(udp: true) { screen, _ in
            var asked = 0
            var saved = 0
            screen.confirm = { _, _, perform in
                asked += 1
                perform()
            }
            screen.onProxySaved = { saved += 1 }
            screen.beginAppearanceTransition(true, animated: false)
            screen.endAppearanceTransition()
            XCTAssertEqual(screen.portField.text, "1080")
            XCTAssertTrue(screen.proxyTypeRow.isHidden, "Proxy type while the proxy is off")
            let toggle = try XCTUnwrap(screen.proxyRow.accessorySwitch)
            toggle.isOn = true
            toggle.sendActions(for: .valueChanged)
            XCTAssertTrue(screen.proxyPending)
            XCTAssertFalse(screen.proxyTypeRow.isHidden, "the rows of the proxy wait for its address")
            XCTAssertEqual(asked, 0, "nothing to ask before there is an address")
            XCTAssertFalse(screen.hostField.hasError || screen.portField.hasError, "no refusal before an address is typed")

            screen.hostField.text = "proxy.example.org"
            screen.hostField.field.sendActions(for: .editingDidEnd)
            XCTAssertTrue(screen.hostField.hasError)
            screen.hostField.text = "127.0.0.1"
            screen.portField.text = "0"
            screen.portField.field.sendActions(for: .editingDidEnd)
            XCTAssertTrue(screen.portField.hasError)
            XCTAssertEqual(asked, 0)
            XCTAssertFalse(defaults.ownProxyEnabled, "nothing is kept before it can work")

            screen.hostField.text = "127.0.0.1"
            screen.portField.text = "9050"
            screen.portField.field.sendActions(for: .editingDidEnd)
            XCTAssertEqual(asked, 1)
            XCTAssertEqual(saved, 1)
            XCTAssertEqual(OwnProxy.stored(defaults), OwnProxy(host: "127.0.0.1", port: 9050))
            XCTAssertTrue(toggle.isOn)
            XCTAssertEqual(screen.proxyTypeRow.valueLabel.text, "SOCKS5")

            // Off: asked, then kept.
            toggle.isOn = false
            toggle.sendActions(for: .valueChanged)
            XCTAssertEqual(asked, 2)
            XCTAssertFalse(defaults.ownProxyEnabled)
            XCTAssertTrue(screen.proxyTypeRow.isHidden)
        }
        defaults.resetOwnProxy()
        XCTAssertNil(OwnProxy.stored(defaults))
        XCTAssertEqual(defaults.ownProxyPort, OwnProxy.defaultPort)
        XCTAssertEqual(defaults.ownProxyKind, .socks5)
        assertTranslated(["air_settings_own_proxy", "air_settings_proxy_host", "air_settings_proxy_port",
                          "air_settings_proxy_note", "air_settings_proxy_bad_host", "air_settings_proxy_bad_port",
                          "air_settings_proxy_type", "air_settings_connection", "air_settings_log_note"])
    }

    /// KHANDAQ (X-2, main's decision of 10.12.2026): Proxy type, SOCKS5 or HTTP, reaches toxcore; a proxy kept before the
    /// type existed is SOCKS5, as it was, with the keys it had.
    func testTheProxyTypeReachesToxcoreAndAProxyKeptBeforeStaysSocks5() throws {
        let defaults = UserDefaultsManager()
        let keys = ["user-info/own-proxy-enabled", "user-info/own-proxy-host", "user-info/own-proxy-port",
                    "user-info/own-proxy-type"]
        let saved = keys.map { UserDefaults.standard.object(forKey: $0) }
        defer {
            for (key, value) in zip(keys, saved) {
                UserDefaults.standard.set(value, forKey: key)
            }
        }
        // As 0.2.108 and 1.4.39 kept it: the three keys, no type.
        UserDefaults.standard.set(true, forKey: keys[0])
        UserDefaults.standard.set("10.0.0.2", forKey: keys[1])
        UserDefaults.standard.set("9050", forKey: keys[2])
        UserDefaults.standard.removeObject(forKey: keys[3])
        let kept = try XCTUnwrap(OwnProxy.stored(defaults))
        XCTAssertEqual(kept, OwnProxy(host: "10.0.0.2", port: 9050, kind: .socks5))
        let options = try appClass("OCTToxOptions", as: OCTToxOptions.Type.self).init()
        kept.apply(to: options)
        XCTAssertEqual(options.proxyType, .socks5)

        defaults.ownProxyKind = .http
        XCTAssertEqual(UserDefaults.standard.string(forKey: keys[3]), "http")
        let http = try XCTUnwrap(OwnProxy.stored(defaults))
        http.apply(to: options)
        XCTAssertEqual(options.proxyType, .HTTP)
        XCTAssertEqual(options.proxyHost, "10.0.0.2")
        XCTAssertEqual(options.proxyPort, 9050)
        XCTAssertFalse(options.udpEnabled)
    }

    /// KHANDAQ (X-2, decision X-7): Notifications in the order of every client: Notify about new messages, Notification
    /// content, then Sound beside Sound while Busy, then Groups.
    func testNotificationsInTheOrderOfEveryClient() {
        let controller = AirNotificationsController()
        controller.readSystemState = { $0(SystemNotificationState(authorization: .authorized, sound: .enabled)) }
        controller.loadViewIfNeeded()
        let wanted = ["settings.notify", "settings.preview", "settings.notification-sound", "settings.busy-sound",
                      "settings.groups"]
        var seen: [String] = []
        for identifier in controller.view.allSubviews.compactMap({ $0.accessibilityIdentifier })
            where wanted.contains(identifier) && !seen.contains(identifier) {
            seen.append(identifier)
        }
        XCTAssertEqual(seen, wanted)
    }

    /// KHANDAQ (X-2): Network in the order of every client: Connection, Use UDP, the own proxy, Log for support, Restore.
    func testNetworkInTheOrderOfEveryClient() throws {
        try withNetworkScreen(udp: true) { screen, _ in
            let wanted = ["settings.connection", "settings.udp", "settings.proxy", "settings.connections", "settings.restore"]
            var seen: [String] = []
            for identifier in screen.view.allSubviews.compactMap({ $0.accessibilityIdentifier })
                where wanted.contains(identifier) && !seen.contains(identifier) {
                seen.append(identifier)
            }
            XCTAssertEqual(seen, wanted)
            XCTAssertEqual(screen.connectionRow.valueLabel.text, AirNetworkReport(state: AirSelfNetwork.state).title)
        }
    }

    /// With the own proxy on, Restore default network settings asks first, as with UDP off: the proxy goes only
    /// with the restart. Network names the proxy with its state.
    func testRestoringTheNetworkWithTheProxyOnAsksFirst() throws {
        let key = "user-info/own-proxy-enabled"
        let before = UserDefaults.standard.object(forKey: key)
        UserDefaults.standard.set(true, forKey: key)
        defer {
            UserDefaults.standard.set(before, forKey: key)
        }
        try withNetworkScreen(udp: true) { controller, _ in
            controller.beginAppearanceTransition(true, animated: false)
            controller.endAppearanceTransition()
            XCTAssertEqual(controller.proxyRow.accessorySwitch?.isOn, true)
            let restore = try XCTUnwrap(controller.view.allSubviews.compactMap { $0 as? AirSettingRow }
                                            .first { $0.accessibilityIdentifier == "settings.restore" })
            restore.sendActions(for: .touchUpInside)
            XCTAssertNotNil(controller.presentedViewController, "the restart is asked for")
            XCTAssertTrue(UserDefaultsManager().ownProxyEnabled, "nothing changes before the answer")
        }
    }

    /// Settings, Network in a window, with UDP stored as `udp` and Use IPv6 and the local network as a new profile has
    /// them (NET-04: Restore looks at the three, and a run before may have left them stored); the stored values are put
    /// back afterwards.
    private func withNetworkScreen(udp: Bool, _ body: (SettingsAdvancedController, UISwitch) throws -> Void) throws {
        let key = "user-info/udp-enabled"
        let before = UserDefaults.standard.object(forKey: key)
        UserDefaults.standard.set(udp, forKey: key)
        let switchKeys = ["user-info/ipv6-enabled", "user-info/local-discovery-enabled"]
        let switchesBefore = switchKeys.map { UserDefaults.standard.object(forKey: $0) }
        for switchKey in switchKeys {
            UserDefaults.standard.removeObject(forKey: switchKey)
        }
        let controller = SettingsAdvancedController(theme: ThemeAppearance.resolvedTheme())
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = controller
        window.isHidden = false
        defer {
            controller.presentedViewController?.dismiss(animated: false, completion: nil)
            window.isHidden = true
            UserDefaults.standard.set(before, forKey: key)
            for (switchKey, value) in zip(switchKeys, switchesBefore) {
                UserDefaults.standard.set(value, forKey: switchKey)
            }
        }
        controller.loadViewIfNeeded()
        let udpSwitch = try XCTUnwrap(controller.view.allSubviews.compactMap { $0 as? UISwitch }
                                          .first { $0.accessibilityIdentifier == "settings.udp" })
        XCTAssertEqual(udpSwitch.isOn, udp)
        try body(controller, udpSwitch)
    }

    private func withStoredDownloads(attachments: String?, applied: Bool?, _ body: () throws -> Void) rethrows {
        let defaults = UserDefaults.standard
        let keys = [AirSettingsTests.attachmentsKey, AirSettingsTests.appliedKey]
        let saved = keys.map { defaults.object(forKey: $0) }
        defer {
            for (key, value) in zip(keys, saved) {
                defaults.set(value, forKey: key)
            }
        }
        defaults.set(attachments, forKey: AirSettingsTests.attachmentsKey)
        defaults.set(applied, forKey: AirSettingsTests.appliedKey)
        try body()
    }

    /// The app's own class of objcTox by its name: the test bundle links a copy of its own.
    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    @discardableResult
    private func laidOut(_ row: UIView, width: CGFloat) -> UIView {
        let column = UIView(frame: CGRect(x: 0, y: 0, width: width, height: 800))
        column.addSubview(row)
        row.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            row.topAnchor.constraint(equalTo: column.topAnchor),
            row.leadingAnchor.constraint(equalTo: column.leadingAnchor),
            row.trailingAnchor.constraint(equalTo: column.trailingAnchor),
        ])
        column.layoutIfNeeded()
        column.layoutIfNeeded()
        return column
    }

    private func laidOutSegment(width: CGFloat, titles: [String]) -> AirSegmentedControl {
        let segment = AirSegmentedControl(label: "Theme", titles: titles, identifiers: titles, selectedIndex: 0)
        segment.frame = CGRect(x: 0, y: 0, width: width, height: KQSize.targetIos)
        segment.setNeedsLayout()
        segment.layoutIfNeeded()
        return segment
    }
}

/// Counts the changes a control sends (testAnOptionOfASegmentCanStandOff).
final class SegmentChangeCounter: NSObject {
    private let count: () -> Void

    init(_ count: @escaping () -> Void) {
        self.count = count
    }

    @objc func changed() {
        count()
    }
}

/**
 KHANDAQ (calls, CALL-05, docs/DESIGN-call-quality.md): Settings > Calls has the rows every client has where iOS allows
 them, and objcTox starts a call as they say. The screen writes into a defaults of the test; objcTox reads the standard
 defaults, whose keys the tests set and put back.
 */
class CallSettingsTests: XCTestCase {
    private let keys = [AirCallsController.callAudioBitRateKey, AirCallsController.callAudioAGCDisabledKey,
                        AirCallsController.callVideoResolutionKey, AirCallsController.callAudioVPIODisabledKey]
    private var saved: [String: Any] = [:]
    private var suite: UserDefaults!
    private let suiteName = "khandaq.tests.call-settings"

    override func setUp() {
        super.setUp()
        for key in keys {
            saved[key] = UserDefaults.standard.object(forKey: key)
            UserDefaults.standard.removeObject(forKey: key)
        }
        UserDefaults().removePersistentDomain(forName: suiteName)
        suite = UserDefaults(suiteName: suiteName)
    }

    override func tearDown() {
        for key in keys {
            if let value = saved[key] {
                UserDefaults.standard.set(value, forKey: key)
            } else {
                UserDefaults.standard.removeObject(forKey: key)
            }
        }
        UserDefaults().removePersistentDomain(forName: suiteName)
        super.tearDown()
    }

    /// `fullHd`: whether the camera of calls gives Full HD, as the screen is told before it loads.
    private func screen(fullHd: Bool = true) -> AirCallsController {
        let controller = AirCallsController()
        controller.defaults = suite
        controller.fullHdAvailable = { fullHd }
        controller.loadViewIfNeeded()
        return controller
    }

    /// The rows in their order: Audio quality, echo and noise, the level, Camera quality (a segment, task 55); High and
    /// HD first.
    func testTheCallsScreenHasTheRowsOfEveryClient() throws {
        let controller = screen()
        let ids = controller.view.allSubviews.compactMap { $0.accessibilityIdentifier }
        let order = ["settings.call-quality.high", "settings.call-quality.medium", "settings.call-quality.low",
                     "settings.call-audio", "settings.call-level", "settings.call-camera.hd",
                     "settings.call-camera.full-hd"]
        let found = order.compactMap { ids.firstIndex(of: $0) }
        XCTAssertEqual(found.count, order.count, "\(ids)")
        XCTAssertEqual(found, found.sorted())
        XCTAssertFalse(ids.contains("settings.call-camera.standard"), "Standard went")
        XCTAssertFalse(ids.contains("settings.call-camera.full-hd-off"), "Full HD is available here")
        XCTAssertEqual(controller.qualityRows.filter { $0.row.isSelected }.map { $0.kbps }, [64])
        XCTAssertEqual(controller.cameraControl.selectedIndex, 0, "HD is the camera quality until Full HD is picked")
        XCTAssertTrue(controller.cameraControl.isOptionEnabled(1))
        assertTranslated(["settings_call_quality", "settings_call_quality_high", "settings_call_quality_medium",
                          "settings_call_quality_low", "settings_call_quality_note", "settings_call_audio_vpio",
                          "settings_call_audio_vpio_detail", "settings_call_agc", "settings_call_agc_detail",
                          "settings_call_camera", "settings_call_camera_hd", "settings_call_camera_full_hd",
                          "settings_call_camera_full_hd_off", "settings_call_camera_note"])
        XCTAssertEqual(String(localized: "settings_call_audio_vpio"), "Echo and noise reduction")
        XCTAssertEqual(String(localized: "settings_call_camera"), "Camera quality")
        XCTAssertEqual(String(localized: "settings_call_camera_hd"), "HD")
        XCTAssertEqual(String(localized: "settings_call_camera_full_hd"), "Full HD")
        XCTAssertEqual(String(localized: "settings_call_camera_note"),
                       "For calls and for videos you record in Khandaq. Full HD is sharper and takes more data; a call "
                       + "still sends what the network carries. Applies from the next call.")
    }

    func testPickingARowKeepsItForTheNextCall() {
        let controller = screen()
        controller.qualityRows[1].row.sendActions(for: .touchUpInside)
        XCTAssertEqual(suite.integer(forKey: AirCallsController.callAudioBitRateKey), 32)
        XCTAssertEqual(controller.qualityRows.filter { $0.row.isSelected }.map { $0.kbps }, [32])
        let fullHd = controller.view.allSubviews.compactMap { $0 as? UIControl }
            .first { $0.accessibilityIdentifier == "settings.call-camera.full-hd" }
        fullHd?.sendActions(for: .touchUpInside)
        XCTAssertEqual(suite.string(forKey: AirCallsController.callVideoResolutionKey), "fullhd")
        XCTAssertEqual(controller.cameraControl.selectedIndex, 1)
        XCTAssertEqual(screen().cameraControl.selectedIndex, 1, "Full HD is shown chosen when the screen opens again")
        let hd = controller.view.allSubviews.compactMap { $0 as? UIControl }
            .first { $0.accessibilityIdentifier == "settings.call-camera.hd" }
        hd?.sendActions(for: .touchUpInside)
        XCTAssertEqual(suite.string(forKey: AirCallsController.callVideoResolutionKey), "hd")
        XCTAssertEqual(controller.cameraControl.selectedIndex, 0)
        let level = controller.view.allSubviews.compactMap { $0 as? UISwitch }
            .first { $0.accessibilityIdentifier == "settings.call-level" }
        XCTAssertEqual(level?.isOn, true)
        level?.isOn = false
        level?.sendActions(for: .valueChanged)
        XCTAssertTrue(suite.bool(forKey: AirCallsController.callAudioAGCDisabledKey))
    }

    /// AU5 and F1: a call starts at High 64 kbit/s unless Medium 32 or Low 16 is chosen; it sent 48 with no row.
    func testACallStartsAtTheChosenAudioQuality() {
        XCTAssertEqual(OCTSubmanagerCallsImpl.callAudioBitRate(), 64)
        for (chosen, sent) in [(64, 64), (32, 32), (16, 16), (48, 64), (24, 32), (8, 16)] {
            UserDefaults.standard.set(chosen, forKey: AirCallsController.callAudioBitRateKey)
            XCTAssertEqual(OCTSubmanagerCallsImpl.callAudioBitRate(), sent, "\(chosen)")
        }
    }

    /// The voice processing unit's AGC follows Automatic microphone level, on until turned off.
    func testTheUnitsLevelFollowsItsRow() {
        XCTAssertEqual(OCTVoiceUnitIO.automaticLevel(), 1)
        UserDefaults.standard.set(true, forKey: AirCallsController.callAudioAGCDisabledKey)
        XCTAssertEqual(OCTVoiceUnitIO.automaticLevel(), 0)
    }

    /// Task 55: HD asks the camera for 1280x720 first, by default and for a Standard kept from before; Full HD for
    /// 1920x1080 first where the camera of calls gives it (CameraQualityTests).
    func testTheCameraIsAskedForTheChosenQuality() {
        let hd = [AVCaptureSession.Preset.hd1280x720.rawValue, AVCaptureSession.Preset.vga640x480.rawValue]
        XCTAssertEqual(OCTVideoEngine.capturePresetsInOrder(), hd)
        for kept in ["standard", "hd"] {
            UserDefaults.standard.set(kept, forKey: AirCallsController.callVideoResolutionKey)
            XCTAssertEqual(OCTVideoEngine.capturePresetsInOrder(), hd, kept)
        }
        UserDefaults.standard.set("fullhd", forKey: AirCallsController.callVideoResolutionKey)
        let chosen = OCTCameraQuality.effective(.fullHD, fullHdAvailable: OCTCameraQuality.fullHdAvailable())
        XCTAssertEqual(OCTVideoEngine.capturePresetsInOrder(), OCTCameraQuality.capturePresets(for: chosen))
    }

    /// Task 55: a Standard kept from before reads as HD, and stays as it was until another is picked.
    func testAStandardKeptFromBeforeIsHd() {
        suite.set("standard", forKey: AirCallsController.callVideoResolutionKey)
        XCTAssertEqual(screen().cameraControl.selectedIndex, 0)
        XCTAssertEqual(suite.string(forKey: AirCallsController.callVideoResolutionKey), "standard")
    }

    /// Task 55: where the camera of calls cannot give 1920 by 1080, Full HD stands greyed in the segment, takes no tap
    /// and is said dimmed; the line under the segment says why, before the line of the row; a Full HD kept from before
    /// is shown as HD, and stays kept.
    func testWhereFullHdIsNotAvailableTheSegmentSaysSo() throws {
        suite.set("fullhd", forKey: AirCallsController.callVideoResolutionKey)
        let controller = screen(fullHd: false)
        XCTAssertEqual(controller.cameraControl.selectedIndex, 0, "a Full HD kept acts as HD")
        XCTAssertTrue(controller.cameraControl.isOptionEnabled(0))
        XCTAssertFalse(controller.cameraControl.isOptionEnabled(1))
        let controls = controller.view.allSubviews.compactMap { $0 as? UIControl }
        let fullHd = try XCTUnwrap(controls.first { $0.accessibilityIdentifier == "settings.call-camera.full-hd" })
        XCTAssertFalse(fullHd.isEnabled)
        XCTAssertNotEqual(fullHd.accessibilityTraits & UIAccessibilityTraitNotEnabled, 0, "said dimmed")
        fullHd.sendActions(for: .touchUpInside)
        XCTAssertEqual(controller.cameraControl.selectedIndex, 0, "no tap")
        XCTAssertEqual(suite.string(forKey: AirCallsController.callVideoResolutionKey), "fullhd", "kept as it was")
        let ids = controller.view.allSubviews.compactMap { $0.accessibilityIdentifier }
        let off = try XCTUnwrap(controller.view.allSubviews.first {
            $0.accessibilityIdentifier == "settings.call-camera.full-hd-off"
        } as? UILabel)
        XCTAssertEqual(off.text, "Full HD is not available on this device.")
        XCTAssertGreaterThan(try XCTUnwrap(ids.firstIndex(of: "settings.call-camera.full-hd-off")),
                             try XCTUnwrap(ids.firstIndex(of: "settings.call-camera.full-hd")))
        let texts = controller.view.allSubviews.compactMap { ($0 as? UILabel)?.text }
        let offAt = try XCTUnwrap(texts.firstIndex(of: "Full HD is not available on this device."))
        let noteAt = try XCTUnwrap(texts.firstIndex(of: String(localized: "settings_call_camera_note")))
        XCTAssertLessThan(offAt, noteAt, "the line of the segment, then the line of the row")
        // HD stays a tap away.
        controls.first { $0.accessibilityIdentifier == "settings.call-camera.hd" }?.sendActions(for: .touchUpInside)
        XCTAssertEqual(controller.cameraControl.selectedIndex, 0)
    }

    /// Task 55: an option of a segment can stand off: ink-3, no tap, said dimmed; on again, it takes taps again.
    func testAnOptionOfASegmentCanStandOff() throws {
        let segment = AirSegmentedControl(label: "Camera quality", titles: ["HD", "Full HD"],
                                          identifiers: ["one", "two"], selectedIndex: 0)
        var changes = 0
        let counter = SegmentChangeCounter { changes += 1 }
        segment.addTarget(counter, action: #selector(SegmentChangeCounter.changed), for: .valueChanged)
        segment.setOption(1, enabled: false)
        XCTAssertFalse(segment.isOptionEnabled(1))
        XCTAssertFalse(segment.isOptionEnabled(5), "no such option")
        let two = try XCTUnwrap(segment.allSubviews.compactMap { $0 as? UIControl }.first { $0.accessibilityIdentifier == "two" })
        let label = try XCTUnwrap(two.allSubviews.compactMap { $0 as? UILabel }.first)
        XCTAssertEqual(label.textColor, KQColor.ink3)
        two.sendActions(for: .touchUpInside)
        XCTAssertEqual(segment.selectedIndex, 0)
        XCTAssertEqual(changes, 0)
        segment.setOption(1, enabled: true)
        XCTAssertTrue(segment.isOptionEnabled(1))
        XCTAssertEqual(two.accessibilityTraits & UIAccessibilityTraitNotEnabled, 0)
        two.sendActions(for: .touchUpInside)
        XCTAssertEqual(segment.selectedIndex, 1)
        XCTAssertEqual(changes, 1)
        withExtendedLifetime(counter) {}
    }

    /// KHANDAQ (CALL-04, docs/CALL-ON-TOP.md section 8.4): Keep the call on top heads the page where the device has
    /// picture in picture, on until turned off, kept on the phone; a device without it has no such row.
    func testKeepTheCallOnTopHeadsThePageWhereTheDeviceHasPictureInPicture() throws {
        AirCallOnTop.systemCanForTests = false
        defer {
            AirCallOnTop.systemCanForTests = nil
        }
        XCTAssertFalse(screen().view.allSubviews.contains { $0.accessibilityIdentifier == "settings.call-on-top" })

        AirCallOnTop.systemCanForTests = true
        let controller = screen()
        let ids = controller.view.allSubviews.compactMap { $0.accessibilityIdentifier }
        let onTop = try XCTUnwrap(ids.firstIndex(of: "settings.call-on-top"), "\(ids)")
        let quality = try XCTUnwrap(ids.firstIndex(of: "settings.call-quality.high"), "\(ids)")
        XCTAssertLessThan(onTop, quality, "at the head of the page")
        let toggle = try XCTUnwrap(controller.view.allSubviews.compactMap { $0 as? UISwitch }
            .first { $0.accessibilityIdentifier == "settings.call-on-top" })
        XCTAssertTrue(toggle.isOn, "on until turned off")
        let appsBefore = UserDefaults.standard.object(forKey: AirCallOnTop.enabledKey) as? Bool
        toggle.isOn = false
        toggle.sendActions(for: .valueChanged)
        XCTAssertFalse(AirCallOnTop.enabled(suite))
        XCTAssertEqual(UserDefaults.standard.object(forKey: AirCallOnTop.enabledKey) as? Bool, appsBefore,
                       "the screen's defaults, not the app's")
        assertTranslated(["settings_call_on_top", "settings_call_on_top_detail"])
    }
}

/// The sections Settings asked its coordinator to open, by name.
private final class SettingsSectionsSpy: SettingsMainControllerDelegate {
    private(set) var shown: [String] = []

    func settingsMainControllerShowAppearance(_ controller: SettingsMainController) { shown.append("appearance") }
    func settingsMainControllerShowLanguage(_ controller: SettingsMainController) { shown.append("language") }
    func settingsMainControllerShowNotifications(_ controller: SettingsMainController) { shown.append("notifications") }
    func settingsMainControllerShowSounds(_ controller: SettingsMainController) { shown.append("sounds") }
    func settingsMainControllerShowPrivacy(_ controller: SettingsMainController) { shown.append("privacy") }
    func settingsMainControllerShowChats(_ controller: SettingsMainController) { shown.append("chats") }
    func settingsMainControllerShowDataAndStorage(_ controller: SettingsMainController) { shown.append("data") }
    func settingsMainControllerShowCalls(_ controller: SettingsMainController) { shown.append("calls") }
    func settingsMainControllerShowTransfer(_ controller: SettingsMainController) { shown.append("transfer") }
    func settingsMainControllerShowAdvancedSettings(_ controller: SettingsMainController) { shown.append("network") }
    func settingsMainControllerShowHelp(_ controller: SettingsMainController) { shown.append("help") }
    func settingsMainControllerShowAboutScreen(_ controller: SettingsMainController) { shown.append("about") }
    func settingsMainControllerShowProfile(_ controller: SettingsMainController) { shown.append("profile") }
    func settingsMainControllerShowNetworkState(_ controller: SettingsMainController) { shown.append("network-state") }
    // Not under DEBUG here: the app is built with it and the tests are not; a build without the row ignores it.
    func settingsMainControllerShowDebug(_ controller: SettingsMainController) { shown.append("debug") }
}

private extension UIView {
    /// Every view under this one, depth first, in the order they were added.
    var allSubviews: [UIView] {
        return subviews.flatMap { [$0] + $0.allSubviews }
    }
}

extension XCTestCase {
    /// KHANDAQ (ideas 1): every one of `keys` has its own words in each language the app ships, read from
    /// that language's table rather than through the app's language switch.
    func assertTranslated(_ keys: [String], file: StaticString = #file, line: UInt = #line) {
        for language in AppLanguage.supportedCodes {
            guard let path = Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil, forLocalization: language),
                  let table = NSDictionary(contentsOfFile: path) as? [String: String] else {
                XCTFail("no Localizable.strings for \(language)", file: file, line: line)
                continue
            }
            for key in keys {
                let words = table[key] ?? ""
                XCTAssertFalse(words.isEmpty, "\(language): no \(key)", file: file, line: line)
                XCTAssertNotEqual(words, key, "\(language): \(key) is its own key", file: file, line: line)
            }
        }
    }
}
