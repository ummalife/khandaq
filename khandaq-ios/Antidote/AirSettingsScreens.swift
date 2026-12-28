// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit
import UniformTypeIdentifiers
import UserNotifications

// Settings screens of the redesign (E18): Settings lists its sections by task and each opens a screen
// of its own. KHANDAQ (task 19C, SET-06): Appearance, Notifications, Sounds, Privacy, Chats, Data and storage, Calls,
// Profile transfer, Network (SettingsAdvancedController), Help and About, the order of every client, with debugging
// behind the build flag. Settings > Privacy > Blocked lists the keys this device blocked,
// each with "Unblock" (design/DESIGN.md, "Screen decisions", block contract).

/// Settings > Appearance: the mode as a segment, as in the system by default. A new mode rebuilds the interface
/// under a cross-fade of the whole window and comes back to this screen (ActiveSessionCoordinator). KHANDAQ (task 19C,
/// SET-08): Group system messages moved to Chats; SET-06: the language is a row of Settings itself, on every client.
/// KHANDAQ (task 16, stage 2b, design/DESIGN.md "Themes on the clients"): Mode, then Theme, the six cards and Black
/// background in the dark theme under them, the text settings, and Restore default appearance at the bottom. A tap on
/// a card previews its theme on the whole app with a bar of Cancel and Apply; nothing is written until Apply. KHANDAQ
/// (task 16, stage 2b, part 3): Your colours under the black switch, "On" while a person's colours are the theme. KHANDAQ
/// (task 16, stage 3): Chat wallpaper under Your colours, its value the wallpaper of every chat.
final class AirAppearanceController: AirScrollController {
    private let typeSettings = AirTypeSettings()
    /// The mode: Match system, Light, Dark (named Mode since the themes came).
    private(set) lazy var themeControl: AirSegmentedControl = AirSegmentedControl(
        label: String(localized: "settings_mode"),
        titles: ThemePreference.allCases.map { $0.localizedName },
        identifiers: ThemePreference.allCases.map { "settings.theme.\($0.rawValue)" },
        selectedIndex: ThemePreference.allCases.firstIndex(of: ThemeAppearance.preference) ?? 0)
    let themeCards = AirThemeCardRow()
    private(set) lazy var blackRow = AirSettingRow.toggle(
        title: String(localized: "settings_black"), isOn: ThemeAppearance.black, identifier: "settings.black") { on in
            ThemeAppearance.chooseBlack(on)
        }
    // KHANDAQ (redesign v2, C11 `appearance`): the rows that open a page or a file have the kit's glyphs, as the mockup:
    // Your colours the palette, Chat wallpaper the image (as Android).
    let yourColoursRow = AirSettingRow(title: String(localized: "settings_your_colours"), icon: "palette")
    let wallpaperRow = AirSettingRow(title: String(localized: "settings_chat_wallpaper"), icon: "image")
    /// KHANDAQ (task 16, stage 5): Export appearance and Import appearance, above Restore default appearance.
    let exportRow = AirSettingRow(title: String(localized: "settings_appearance_export"), icon: "upload")
    let importRow = AirSettingRow(title: String(localized: "settings_appearance_import"), icon: "download")
    let restoreRow = AirSettingRow(title: String(localized: "settings_restore_appearance"), opens: false, danger: true)
    let previewBar = AirThemePreviewBar()
    /// Choose a file: the system's picker of any data; a test stands in.
    lazy var chooseFile: () -> Void = { [weak self] in
        self?.presentFilePicker()
    }
    /// Scan a code: the scanner of IDs, its code handed to the router; a test stands in.
    lazy var scanCode: () -> Void = { [weak self] in
        self?.presentScanner()
    }

    init() {
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "air_settings_appearance")
        view.accessibilityIdentifier = "settings.appearance.screen"
        // Nothing here is typed: the bottom of the scroll is the preview bar's.
        adjustsForKeyboard = false

        themeControl.accessibilityIdentifier = "settings.theme"
        themeControl.addTarget(self, action: #selector(themeChanged), for: .valueChanged)
        addSection(String(localized: "settings_mode"), views: [themeControl])
        themeCards.onChoose = { theme in
            ThemeAppearance.preview(theme)
        }
        yourColoursRow.accessibilityIdentifier = "settings.your-colours"
        yourColoursRow.addTarget(self, action: #selector(yourColoursChosen), for: .touchUpInside)
        wallpaperRow.accessibilityIdentifier = "settings.chat-wallpaper"
        wallpaperRow.addTarget(self, action: #selector(wallpaperChosen), for: .touchUpInside)
        addSection(String(localized: "settings_theme"), views: [themeCards], rows: [blackRow, yourColoursRow, wallpaperRow])
        // KHANDAQ (task 16, stage 4): the text settings over their preview.
        for section in typeSettings.sections {
            addSection(section.title, views: section.views)
        }
        exportRow.accessibilityIdentifier = "settings.appearance-export"
        exportRow.addTarget(self, action: #selector(exportChosen), for: .touchUpInside)
        importRow.accessibilityIdentifier = "settings.appearance-import"
        importRow.addTarget(self, action: #selector(importChosen), for: .touchUpInside)
        addSection(nil, rows: [exportRow, importRow])
        restoreRow.accessibilityIdentifier = "settings.restore-appearance"
        restoreRow.addTarget(self, action: #selector(restoreChosen), for: .touchUpInside)
        addSection(nil, rows: [restoreRow])
        // KHANDAQ (redesign v2, C11 `appearance`; Android d70cd6e33): the kit's reset glyph at the end of the bar, the
        // same question as the Restore row, which stays (PARITY-settings.md, Appearance row 9).
        navigationItem.rightBarButtonItem = AirBarItem.make(icon: "rotate-ccw",
                                                            label: String(localized: "settings_restore_appearance"),
                                                            identifier: "settings.restore-appearance.bar",
                                                            target: self, action: #selector(restoreChosen))

        view.addSubview(previewBar)
        previewBar.snp.makeConstraints {
            $0.leading.trailing.bottom.equalToSuperview()
        }
        previewBar.cancelButton.addTarget(self, action: #selector(previewCancelled), for: .touchUpInside)
        previewBar.applyButton.addTarget(self, action: #selector(previewApplied), for: .touchUpInside)
        NotificationCenter.default.addObserver(self, selector: #selector(appearanceChanged),
                                               name: ThemeAppearance.didChangeNotification, object: nil)
        showThemes()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        // Following the system, the stored choice stays the same while the phone changes; a choice
        // made elsewhere (the QA command) shows here too.
        themeControl.select(ThemePreference.allCases.firstIndex(of: ThemeAppearance.preference) ?? 0)
        showThemes()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        themeCards.reveal(ThemeAppearance.shownTheme)
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        // Back, or another tab: leaving the screen cancels a preview. The screen made again under a new theme goes
        // without either, and keeps it.
        let otherTab = navigationController.map { navigation in
            navigation.tabBarController.map { $0.selectedViewController !== navigation } ?? false
        } ?? false
        if isMovingFromParentViewController || otherTab {
            ThemeAppearance.cancelPreview()
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        // The last row stays above the bar.
        let room = previewBar.isHidden ? 0 : previewBar.bounds.height - view.safeAreaInsets.bottom
        if scroll.contentInset.bottom != max(0, room) {
            scroll.contentInset.bottom = max(0, room)
            scroll.scrollIndicatorInsets.bottom = max(0, room)
        }
    }

    /// The cards with the ring on the theme on the screen and the bar of a preview, as they stand.
    func showThemes() {
        themeCards.showMarks()
        yourColoursRow.setValue(ThemeAppearance.isCustom ? String(localized: "settings_your_colours_on") : nil)
        wallpaperRow.setValue(AirWallpaperTileKind.rowValue(ThemeAppearance.drawnBackground(forChat: nil)))
        previewBar.isHidden = ThemeAppearance.previewTheme == nil
        view.setNeedsLayout()
    }

    @objc private func appearanceChanged() {
        guard isViewLoaded else {
            return
        }
        showThemes()
    }

    @objc private func themeChanged() {
        let choice = ThemePreference.allCases[themeControl.selectedIndex]
        // A different palette rebuilds the interface at once; the same palette only restyles the window.
        ThemeAppearance.preference = choice
    }

    /// Your colours open on the theme in force: a preview open here is cancelled once the screen is pushed, and the app
    /// made again in the theme in force comes back to it.
    @objc private func yourColoursChosen() {
        let previewing = ThemeAppearance.previewTheme != nil
        navigationController?.pushViewController(AirYourColoursController(), animated: !previewing)
        if previewing {
            ThemeAppearance.cancelPreview()
        }
    }

    /// Chat wallpaper opens on the theme in force, as Your colours does.
    @objc private func wallpaperChosen() {
        let previewing = ThemeAppearance.previewTheme != nil
        navigationController?.pushViewController(AirChatWallpaperController(), animated: !previewing)
        if previewing {
            ThemeAppearance.cancelPreview()
        }
    }

    @objc private func previewCancelled() {
        ThemeAppearance.cancelPreview()
    }

    @objc private func previewApplied() {
        ThemeAppearance.applyPreview()
    }

    /// KHANDAQ (task 16, stage 5): Export appearance, its sheet; a preview open here is cancelled first.
    @objc func exportChosen() {
        guard ThemeAppearance.isProfileOpen, presentedViewController == nil else {
            return
        }
        ThemeAppearance.cancelPreview()
        AirAppearanceExportController.present(from: self)
    }

    /// KHANDAQ (task 16, stage 5): Import appearance: Choose a file or Scan a code.
    @objc func importChosen() {
        guard ThemeAppearance.isProfileOpen, presentedViewController == nil else {
            return
        }
        ThemeAppearance.cancelPreview()
        let sheet = AirAppearanceImport.sheet(from: self, row: importRow, chooseFile: { [weak self] in
            self?.chooseFile()
        }, scan: { [weak self] in
            self?.scanCode()
        })
        present(sheet, animated: true, completion: nil)
    }

    private func presentFilePicker() {
        guard ThemeAppearance.isProfileOpen else {
            return
        }
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.data])
        picker.allowsMultipleSelection = false
        picker.delegate = self
        present(picker, animated: true, completion: nil)
    }

    /// The preview of a chosen file, which reads it.
    func showPreview(of url: URL) {
        // #893: nothing once the profile went or the screen left.
        guard ThemeAppearance.isProfileOpen, viewIfLoaded?.window != nil else {
            return
        }
        // After the picker has gone.
        guard presentedViewController == nil else {
            dismiss(animated: true) { [weak self] in
                self?.showPreview(of: url)
            }
            return
        }
        AirAppearanceImportController.present(.file(url), over: self)
    }

    private func presentScanner() {
        guard ThemeAppearance.isProfileOpen else {
            return
        }
        let scanner = QRScannerController(theme: ThemeAppearance.resolvedTheme())
        scanner.didScanStringsBlock = { [weak self, weak scanner] codes in
            guard let scanner = scanner else {
                return
            }
            guard let code = AirAppearanceImport.scanned(codes) else {
                scanner.pauseScanning = true
                let alert = UIAlertController(title: nil, message: KhandaqLink.Message.notKhandaq.text, preferredStyle: .alert)
                alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .default) { [weak scanner] _ in
                    scanner?.pauseScanning = false
                })
                scanner.present(alert, animated: true, completion: nil)
                return
            }
            scanner.pauseScanning = true
            self?.dismiss(animated: true) {
                guard ThemeAppearance.isProfileOpen else {
                    return
                }
                // Through the router, as every scan: a look opens its preview, a person's or a group's link its card.
                KhandaqLinkRouter.shared.receive(code)
            }
        }
        scanner.cancelBlock = { [weak self] in
            self?.dismiss(animated: true, completion: nil)
        }
        present(KhandaqNavigationController(rootViewController: scanner), animated: true, completion: nil)
    }

    /// Restore default appearance asks first (design/DESIGN.md, "Restore, in detail").
    @objc private func restoreChosen() {
        let sheet = AirConfirm.sheet(title: String(localized: "settings_restore_appearance_question"),
                                     message: String(localized: "settings_restore_appearance_message"),
                                     verb: String(localized: "settings_restore_appearance_verb"),
                                     style: .destructive,
                                     source: restoreRow) {
            ThemeAppearance.restore()
        }
        present(sheet, animated: true, completion: nil)
    }
}

extension AirAppearanceController: UIDocumentPickerDelegate {
    /// KHANDAQ (task 16, stage 5): a file chosen for Import appearance: its preview, which reads it off the main thread.
    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        guard let url = urls.first else {
            return
        }
        showPreview(of: url)
    }
}

/// Settings > Language (redesign v2, C11 `language`): Match system first, then every language the app speaks, each
/// written in its own language (#248), as check rows with the one in effect chosen. It stands where the action sheet of
/// the Language row was (task 19C, SET-06, SET-07); the choice, what is stored and the rebuild are AirLanguageSheet's,
/// unchanged. A language that changes rebuilds the whole session, which comes back to Settings (ActiveSessionCoordinator).
final class AirLanguageController: AirScrollController {
    /// The languages of `choiceRows`, in their order: nil for Match system, then AppLanguage.supportedCodes.
    static let choices: [String?] = [nil] + AppLanguage.supportedCodes.map { Optional($0) }
    private(set) var choiceRows: [AirChoiceRow] = []

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "settings_language_title")
        view.accessibilityIdentifier = "settings.language.screen"
        choiceRows = AirLanguageController.choices.map { code in
            guard let code = code else {
                let row = AirChoiceRow(title: String(localized: "settings_language_system"))
                row.accessibilityIdentifier = "settings.language.system"
                return row
            }
            let row = AirChoiceRow(title: AppLanguage.nativeName(for: code))
            row.accessibilityIdentifier = "settings.language." + code
            // Each name is read aloud in its own language, as it is written.
            row.accessibilityLanguage = code
            return row
        }
        for row in choiceRows {
            row.addTarget(self, action: #selector(choiceTapped(_:)), for: .touchUpInside)
        }
        markChoice()
        addSection(nil, rows: choiceRows)
    }

    /// Whether `code` (nil: Match system) is the choice in effect.
    static func isChosen(_ code: String?) -> Bool {
        guard let code = code else {
            return AppLanguage.followsSystem
        }
        return !AppLanguage.followsSystem && AppLanguage.inEffect == code
    }

    private func markChoice() {
        for (row, code) in zip(choiceRows, AirLanguageController.choices) {
            row.isSelected = AirLanguageController.isChosen(code)
        }
    }

    @objc private func choiceTapped(_ row: AirChoiceRow) {
        guard let index = choiceRows.firstIndex(where: { $0 === row }) else {
            return
        }
        // The check moves in `chosen`, before a language that changes rebuilds the session; a pick that changes
        // nothing leaves it where it is.
        AirLanguageSheet.pick(AirLanguageController.choices[index], window: view.window) { [weak self] in
            self?.markChoice()
        }
    }
}

/// The choice of Settings > Language, kept apart from its screen (AirLanguageController): what is stored, and the
/// interface rebuilt for a language that changed, so the change shows without restarting the app (#248).
enum AirLanguageSheet {
    /// Takes `code`, or the phone's language for nil. A choice that keeps the language in effect (English picked
    /// while following an English phone, or the reverse) is stored and named, and nothing is rebuilt.
    static func pick(_ code: String?, window: UIWindow?, chosen: () -> Void) {
        let changes = code == nil ? !AppLanguage.followsSystem
            : (AppLanguage.followsSystem || code != AppLanguage.inEffect)
        guard changes else {
            return
        }
        // What the words speak before and after (AppLanguage.applied): a language passed at launch holds `current`
        // whatever is picked, and the interface stayed in the old language's layout under the new words.
        let before = AppLanguage.inEffect
        if let code = code {
            AppLanguage.set(code)
        }
        else {
            AppLanguage.followSystem()
        }
        chosen()
        if AppLanguage.inEffect != before {
            rebuildInterface(window: window)
        }
    }

    /// Titles, the bars and the layout direction are decided when views are made, so the whole session
    /// is rebuilt (AppCoordinator listens for this) rather than one screen alone. `window` is read before
    /// the rebuild takes the screen out of it.
    private static func rebuildInterface(window: UIWindow?) {
        NotificationCenter.default.post(name: Notification.Name("KhandaqAppLanguageChanged"), object: nil)
        guard let window = window else {
            return
        }
        UIView.transition(with: window, duration: KQMotion.duration(KQMotion.state), options: .transitionCrossDissolve, animations: {
            window.rootViewController?.view.setNeedsLayout()
        }, completion: nil)
    }
}

/// Settings > Notifications: what a notification shows, with what that means. KHANDAQ (task 19C, G-29): Sounds is a
/// section of its own, as on Android and the desktop. KHANDAQ (task 18, I6; docs/DESIGN-spaces.md 9.2, F9): the four
/// levels in place of "Show message text", in the words of every client. KHANDAQ (GRP-08,
/// docs/DESIGN-group-mentions-hidden.md section 2): Groups, Only when someone mentions you, last.
final class AirNotificationsController: AirScrollController {
    private let userDefaults = UserDefaultsManager()
    /// Off, No text, No sender name, Normal: the levels in the order every client shows them.
    static let levels: [NotifyLevel] = [.off, .noText, .noSender, .normal]
    private(set) var levelRows: [AirChoiceRow] = []
    /// KHANDAQ (task 19C, NOT-05): the system's state of Khandaq's notifications, read now; and how its page of
    /// the settings opens. This phone's, or a test's own.
    var readSystemState: (@escaping (SystemNotificationState) -> Void) -> Void = SystemNotificationState.read
    var openURL: (URL) -> Void = { UIApplication.shared.open($0) }
    // KHANDAQ (redesign v2, C11 `notify`): the kit's bell on the row that opens the system's page.
    private(set) lazy var notifyRow = AirSettingRow(title: String(localized: "air_settings_notify"), icon: "bell")
    private(set) lazy var soundRow = AirSettingRow(title: String(localized: "air_settings_notification_sound"))
    /// KHANDAQ (GRP-08): the switch of Groups, Only when someone mentions you.
    private(set) var mentionsOnlySwitch: UISwitch?
    /// Whether the system lets Khandaq notify, as last read.
    private var systemNotifies = true
    private var activeObserver: NSObjectProtocol?

    deinit {
        if let activeObserver = activeObserver {
            NotificationCenter.default.removeObserver(activeObserver)
        }
    }

    static func title(of level: NotifyLevel) -> String {
        switch level {
            case .off:
                return String(localized: "air_notify_level_off")
            case .noText:
                return String(localized: "air_notify_level_no_text")
            case .noSender:
                return String(localized: "air_notify_level_no_sender")
            case .normal:
                return String(localized: "air_notify_level_normal")
        }
    }

    @objc private func levelTapped(_ row: AirChoiceRow) {
        guard let index = levelRows.firstIndex(where: { $0 === row }) else {
            return
        }
        for other in levelRows {
            other.isSelected = other === row
        }
        userDefaults.notificationLevel = AirNotificationsController.levels[index]
        updateMentionsOnly()
    }

    /// KHANDAQ (GRP-08, docs/DESIGN-group-mentions-hidden.md 2.1): shown disabled, with the value it keeps, while
    /// notifications are off: the system lets Khandaq notify nothing, or the level is Off.
    private func updateMentionsOnly() {
        mentionsOnlySwitch?.isEnabled = systemNotifies && userDefaults.notificationLevel != .off
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "air_settings_notifications")
        view.accessibilityIdentifier = "settings.notifications.screen"
        // KHANDAQ (task 19C, NOT-05): Notify about new messages and Sound, as on Android and the desktop. On iOS the
        // system owns them: the rows say what it allows Khandaq now and open its page of the settings, and they are
        // read again when the app comes back from there. KHANDAQ (X-2, decision X-7): the order of every client,
        // Notify about new messages, Notification content, then Sound beside Sound while Busy; the note on the system
        // stays under Notify about new messages.
        notifyRow.accessibilityIdentifier = "settings.notify"
        soundRow.accessibilityIdentifier = "settings.notification-sound"
        for row in [notifyRow, soundRow] {
            row.onTap { [weak self] in
                self?.openURL(SystemNotificationState.settingsURL())
            }
        }
        addSection(nil, rows: [notifyRow], note: String(localized: "air_settings_notify_system_note"))
        let current = userDefaults.notificationLevel
        levelRows = AirNotificationsController.levels.map { level in
            let row = AirChoiceRow(title: AirNotificationsController.title(of: level))
            row.accessibilityIdentifier = "settings.level." + String(level.rawValue)
            row.isSelected = level == current
            row.addTarget(self, action: #selector(levelTapped(_:)), for: .touchUpInside)
            return row
        }
        let levels = addSection(String(localized: "air_settings_notify_level"), rows: levelRows,
                                note: String(localized: "air_settings_notify_level_note"))
        levels.accessibilityIdentifier = "settings.preview"
        // KHANDAQ (task 19C, NOT-09): Sound while Busy, as on Android and the desktop; Busy is picked on My profile.
        let busySound = AirSettingRow.toggle(title: String(localized: "air_settings_busy_sound"),
                                             isOn: userDefaults.busySound,
                                             identifier: "settings.busy-sound") { [weak self] on in
            self?.userDefaults.busySound = on
            AirOwnStatus.mirror()
        }
        addSection(nil, rows: [soundRow, busySound], note: String(localized: "air_settings_busy_sound_note"))
        // KHANDAQ (GRP-08): Groups, Only when someone mentions you, as on the desktop.
        let mentionsOnly = AirSettingRow.toggle(title: String(localized: "air_settings_mentions_only"),
                                                detail: String(localized: "air_settings_mentions_only_detail"),
                                                isOn: userDefaults.groupMentionsOnly,
                                                identifier: "settings.mentions-only") { [weak self] on in
            self?.userDefaults.groupMentionsOnly = on
        }
        mentionsOnly.accessibilityIdentifier = "settings.groups"
        mentionsOnlySwitch = mentionsOnly.accessorySwitch
        updateMentionsOnly()
        addSection(String(localized: "air_settings_groups_title"), rows: [mentionsOnly])
        activeObserver = NotificationCenter.default.addObserver(forName: .UIApplicationDidBecomeActive,
                                                                object: nil, queue: .main) { [weak self] _ in
            self?.refreshSystemState()
        }
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        refreshSystemState()
    }

    func refreshSystemState() {
        readSystemState { [weak self] state in
            self?.show(state)
        }
    }

    private func show(_ state: SystemNotificationState) {
        notifyRow.setValue(String(localized: state.notify ? "air_settings_system_on" : "air_settings_system_off"))
        soundRow.setValue(String(localized: state.sound ? "air_settings_system_on" : "air_settings_system_off"))
        systemNotifies = state.notify
        updateMentionsOnly()
    }
}

/// KHANDAQ (task 19C, NOT-05): what the system allows Khandaq's notifications now. iOS owns the switches: an app can
/// read them and open its own page of the settings, but not change them.
struct SystemNotificationState: Equatable {
    let notify: Bool
    let sound: Bool

    /// Notifications are on while the system lets the app notify at all; their sound only then.
    init(authorization: UNAuthorizationStatus, sound: UNNotificationSetting) {
        switch authorization {
        case .authorized, .provisional, .ephemeral:
            notify = true
        case .denied, .notDetermined:
            notify = false
        @unknown default:
            notify = false
        }
        self.sound = notify && sound == .enabled
    }

    /// The state now, read from the notification center and handed on the main queue.
    static func read(_ done: @escaping (SystemNotificationState) -> Void) {
        UNUserNotificationCenter.current().getNotificationSettings { settings in
            let state = SystemNotificationState(authorization: settings.authorizationStatus, sound: settings.soundSetting)
            DispatchQueue.main.async {
                done(state)
            }
        }
    }

    /// The page of the settings to open: the app's notifications from iOS 16, else the app's own page.
    static func settingsURLString(notificationPageExists: Bool) -> String {
        guard notificationPageExists else {
            return UIApplicationOpenSettingsURLString
        }
        if #available(iOS 16.0, *) {
            return UIApplicationOpenNotificationSettingsURLString
        }
        return UIApplicationOpenSettingsURLString
    }

    static func settingsURL() -> URL {
        let exists: Bool
        if #available(iOS 16.0, *) {
            exists = true
        }
        else {
            exists = false
        }
        return URL(string: settingsURLString(notificationPageExists: exists))!
    }
}

/// Settings > Sounds (docs/SOUNDS.md, rule 9): the sound set, and "Sounds in chat" (message_in and message_out,
/// rule 7), which keeps its stored key. KHANDAQ (task 19C, G-29): a section of its own, as on Android and the desktop.
final class AirSoundsController: AirScrollController {
    private let userDefaults = UserDefaultsManager()
    private(set) lazy var soundSetRow = AirSettingRow(title: String(localized: "air_settings_sound_set"))

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "air_settings_sounds")
        view.accessibilityIdentifier = "settings.sounds.screen"
        soundSetRow.accessibilityIdentifier = "settings.sound-set"
        soundSetRow.setValue(userDefaults.soundSet.localizedName)
        soundSetRow.onTap { [weak self] in
            self?.navigationController?.pushViewController(AirSoundChoiceController.soundSetList(), animated: true)
        }
        let chatSounds = AirSettingRow.toggle(title: String(localized: "air_settings_chat_sounds"),
                                              isOn: userDefaults.chatSoundsEnabled,
                                              identifier: "settings.chat-sounds") { [weak self] on in
            self?.userDefaults.chatSoundsEnabled = on
        }
        // KHANDAQ (redesign v2, C11 `sounds`; as Android): the set on its card, Sounds in chat on its own with its line as
        // the footnote, in the order of the contract.
        addSection(nil, rows: [soundSetRow])
        addSection(nil, rows: [chatSounds], note: String(localized: "air_settings_chat_sounds_note"))
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        // Back from the list, the row names the set picked there.
        soundSetRow.setValue(userDefaults.soundSet.localizedName)
    }
}

/// Settings > Chats (task 19C, SET-06 and SET-08): whether group chats say who joined, left or changed their name, as
/// on Android and the desktop.
final class AirChatsController: AirScrollController {
    private let userDefaults = UserDefaultsManager()
    private weak var submanagerObjects: OCTSubmanagerObjects?

    init(submanagerObjects: OCTSubmanagerObjects?) {
        self.submanagerObjects = submanagerObjects
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "air_settings_chats")
        view.accessibilityIdentifier = "settings.chats.screen"
        // KHANDAQ (redesign v2, C11 `chatPrefs`): each switch's line is the note under its own card.
        let groupEventsLine = String(localized: "air_settings_group_events_detail")
        let groupEvents = AirSettingRow.toggle(title: String(localized: "settings_group_system_messages"),
                                               isOn: userDefaults.groupShowSystemMessages,
                                               identifier: "settings.group-events",
                                               hint: groupEventsLine) { [weak self] on in
            self?.userDefaults.groupShowSystemMessages = on
            self?.submanagerObjects?.setGroupShowSystemMessages(on)
        }
        // KHANDAQ (task 19C, SET-03): Hide emoji of living beings, as on Android and the desktop; here it can only take
        // the faces out of the quick reactions, since the emoji keyboard is the system's.
        let hideLivingLine = String(localized: "air_settings_hide_living_emoji_detail")
        let hideLiving = AirSettingRow.toggle(title: String(localized: "air_settings_hide_living_emoji"),
                                              isOn: userDefaults.hideLivingEmoji,
                                              identifier: "settings.hide-living-emoji",
                                              hint: hideLivingLine) { [weak self] on in
            self?.userDefaults.hideLivingEmoji = on
            // KHANDAQ (MSG-45, task 52): the double-tap reaction it hides now gives way to a thumbs up, and comes back.
            self?.quickReactionRow.setValue(QuickReaction.shownValue)
        }
        addSection(nil, rows: [groupEvents], note: groupEventsLine)
        addSection(nil, rows: [hideLiving], note: hideLivingLine)
        // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1, MSG-32): after Hide emoji of living beings, with no line
        // under either, as on the desktop and Android. A new choice makes the session again, so every message is drawn
        // in it (ThemeAppearance.textDidChangeNotification).
        textFormattingControl.accessibilityIdentifier = "settings.text-formatting"
        textFormattingControl.addTarget(self, action: #selector(textFormattingChanged), for: .valueChanged)
        addSection(String(localized: "air_text_formatting"), views: [textFormattingControl])
        let coloredNames = AirSettingRow.toggle(title: String(localized: "air_colored_names_in_groups"),
                                                isOn: ChatWordsLook.coloredNamesInGroups,
                                                identifier: "settings.colored-names") { on in
            ChatWordsLook.setColoredNamesInGroups(on) {
                NotificationCenter.default.post(name: ThemeAppearance.textDidChangeNotification, object: nil)
            }
        }
        addSection(nil, rows: [coloredNames])
        // KHANDAQ (task 43, SET-16; docs/VIDEO-MESSAGES.md section 2 "Mirror video messages"): last, on a card of its
        // own with its line as the note, as on Android; off at first. A recording reads it as it starts.
        let mirrorLine = String(localized: "video_message_mirror_setting_note")
        let mirror = AirSettingRow.toggle(title: String(localized: "video_message_mirror_setting"),
                                          isOn: userDefaults.mirrorVideoMessages,
                                          identifier: "settings.mirror-video-messages",
                                          hint: mirrorLine) { [weak self] on in
            self?.userDefaults.mirrorVideoMessages = on
        }
        addSection(nil, rows: [mirror], note: mirrorLine)
        // KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 4.1): row 6, after Mirror video messages, on a card of its own
        // with its line as the note, as on Android: the reaction a double tap on a message puts, or Off.
        let quickReactionLine = String(localized: "quick_reaction_setting_note")
        quickReactionRow.accessibilityIdentifier = "settings.double-tap-reaction"
        quickReactionRow.accessibilityHint = quickReactionLine
        quickReactionRow.setValue(QuickReaction.shownValue)
        quickReactionRow.onTap { [weak self] in
            self?.chooseQuickReaction()
        }
        addSection(nil, rows: [quickReactionRow], note: quickReactionLine)
    }

    /// KHANDAQ (MSG-45, task 52): Settings > Chats > Double-tap reaction; its end shows the reaction, or Off.
    private(set) lazy var quickReactionRow = AirSettingRow(title: String(localized: "quick_reaction_setting"), opens: false)
    /// The bar of the menu, over the row while the reaction is chosen.
    private(set) lazy var quickReactionPopup = ChatReactionPopup()

    /// KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 4.3): the bar of the menu over the row, the quick reactions the
    /// rules offer now with the one chosen marked as ours and the button of the full list at their end, and under it one
    /// item, Off. A pick is kept at once and closes it; a tap off it closes it and keeps what was.
    func chooseQuickReaction() {
        let off = ChatContextMenuAction(title: String(localized: "quick_reaction_off"), systemImageName: "nosign",
                                        selected: QuickReaction.now() == nil) { [weak self] in
            self?.keepQuickReaction(QuickReaction.off)
        }
        quickReactionPopup.presentMenu(in: view, aroundRect: quickReactionRow.convert(quickReactionRow.bounds, to: view),
                                       currentEmoji: QuickReaction.now(), dark: ThemeAppearance.isDarkMode,
                                       actions: [off], onPick: { [weak self] emoji in
                                           self?.keepQuickReaction(emoji)
                                       })
    }

    private func keepQuickReaction(_ picked: String) {
        QuickReaction.keep(picked)
        quickReactionRow.setValue(QuickReaction.shownValue)
    }

    /// Off, Keep the marks, Hide the marks, in the order of TextFormat.Mode.
    private(set) lazy var textFormattingControl = AirSegmentedControl(
        label: String(localized: "air_text_formatting"),
        titles: [String(localized: "air_text_formatting_off"), String(localized: "air_text_formatting_keep"),
                 String(localized: "air_text_formatting_hide")],
        identifiers: ["settings.text-formatting.off", "settings.text-formatting.keep", "settings.text-formatting.hide"],
        selectedIndex: ChatWordsLook.textFormatting.rawValue)

    @objc private func textFormattingChanged() {
        guard let mode = TextFormat.Mode(rawValue: textFormattingControl.selectedIndex) else {
            return
        }
        ChatWordsLook.setTextFormatting(mode) {
            NotificationCenter.default.post(name: ThemeAppearance.textDidChangeNotification, object: nil)
        }
    }
}

/// Settings > Data and storage (task 19C, SET-06): when attachments download by themselves, as on Android and the
/// desktop; it stood under Network.
final class AirDataStorageController: AirScrollController {
    private let userDefaults = UserDefaultsManager()
    private(set) var attachmentRows: [(choice: UserDefaultsManager.AutodownloadImages, row: AirChoiceRow)] = []

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "air_settings_data_storage")
        view.accessibilityIdentifier = "settings.data.screen"
        // KHANDAQ (SET-10): the choices of a phone from least to most (AutodownloadImages.inOrder, vectors downloadChoice).
        let words: [UserDefaultsManager.AutodownloadImages: (String, String)] = [
            .Never: ("settings_never", "never"),
            .UsingWiFi: ("settings_using_wifi", "wifi"),
            .Always: ("settings_always", "always"),
        ]
        let choices = UserDefaultsManager.AutodownloadImages.inOrder.compactMap { choice in
            words[choice].map { (choice, $0.0, $0.1) }
        }
        attachmentRows = choices.map { choice, key, name in
            let row = AirChoiceRow(title: String(localized: key))
            row.accessibilityIdentifier = "settings.attachments.\(name)"
            row.addTarget(self, action: #selector(attachmentChoiceTapped(_:)), for: .touchUpInside)
            return (choice: choice, row: row)
        }
        addSection(String(localized: "settings_autodownload_images"), rows: attachmentRows.map { $0.row },
                   note: String(localized: "air_settings_attachments_note"))
        markAttachmentChoice()
    }

    @objc private func attachmentChoiceTapped(_ sender: AirChoiceRow) {
        guard let picked = attachmentRows.first(where: { $0.row === sender }) else {
            return
        }
        userDefaults.autodownloadImages = picked.choice
        markAttachmentChoice()
    }

    private func markAttachmentChoice() {
        let current = userDefaults.autodownloadImages
        for item in attachmentRows {
            item.row.isSelected = item.choice == current
        }
    }
}

/// Settings > Calls (task 19C, SET-06; CALL-05 of docs/DESIGN-call-quality.md): the rows every client has, where iOS
/// allows them: Audio quality, Echo and noise reduction (Apple's voice processing, which does both and
/// cannot drop the noise reduction alone), Automatic microphone level, Camera quality (task 55, section 8). objcTox
/// reads each as a call starts, so a change takes effect at the next call.
final class AirCallsController: AirScrollController {
    /// KHANDAQ (#112/#166): escape hatch for the VoiceProcessingIO call-audio engine, read by OCTAudioEngine.
    static let callAudioVPIODisabledKey = "KhandaqCallAudioVPIODisabled"
    /// The unit's AGC, read by OCTAudioEngine (kOCTCallAudioAGCDisabledKey).
    static let callAudioAGCDisabledKey = "KhandaqCallAudioAGCDisabled"
    /// Audio quality in kbit/s, read by OCTSubmanagerCallsImpl (kOCTCallAudioBitRateKey); 64 when none is chosen.
    static let callAudioBitRateKey = "KhandaqCallAudioBitRate"
    /// Camera quality, "hd" or "fullhd", read by objcTox (OCTCameraQuality.defaultsKey); a "standard" kept reads as HD.
    static let callVideoResolutionKey = "KhandaqCallVideoResolution"
    static let audioQualities: [(kbps: Int, key: String, name: String)] = [
        (64, "settings_call_quality_high", "high"),
        (32, "settings_call_quality_medium", "medium"),
        (16, "settings_call_quality_low", "low"),
    ]

    var defaults = UserDefaults.standard
    /// KHANDAQ (task 55): whether the camera of calls gives Full HD, asked of objcTox as the screen loads (no question
    /// to the person); the tests tell their own.
    var fullHdAvailable: () -> Bool = { OCTCameraQuality.fullHdAvailable() }
    private(set) var qualityRows: [(kbps: Int, row: AirChoiceRow)] = []
    /// Whether the camera of calls gives Full HD, asked once as the screen loads.
    private lazy var fullHd = fullHdAvailable()
    /// Camera quality, HD then Full HD (task 55; redesign v2, C11 `audioPrefs`): a segment under its heading. Full HD
    /// stands off where the camera of calls cannot give it, and a Full HD kept there shows as HD, as it acts.
    private(set) lazy var cameraControl = AirSegmentedControl(
        label: String(localized: "settings_call_camera"),
        titles: [String(localized: "settings_call_camera_hd"), String(localized: "settings_call_camera_full_hd")],
        identifiers: ["settings.call-camera.hd", "settings.call-camera.full-hd"],
        selectedIndex: cameraQuality == .fullHD ? 1 : 0)

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "air_settings_calls")
        view.accessibilityIdentifier = "settings.calls.screen"
        // KHANDAQ (CALL-04, docs/CALL-ON-TOP.md section 8.4): at the head of the page, on a device with picture in
        // picture (every one that runs iOS 15 has it).
        if AirCallOnTop.systemCan {
            let onTop = AirSettingRow.toggle(title: String(localized: "settings_call_on_top"),
                                             detail: String(localized: "settings_call_on_top_detail"),
                                             isOn: AirCallOnTop.enabled(defaults),
                                             identifier: "settings.call-on-top") { [weak self] on in
                self?.defaults.set(on, forKey: AirCallOnTop.enabledKey)
            }
            addSection(nil, rows: [onTop])
        }
        qualityRows = AirCallsController.audioQualities.map { quality in
            let row = AirChoiceRow(title: String(localized: quality.key))
            row.accessibilityIdentifier = "settings.call-quality.\(quality.name)"
            row.addTarget(self, action: #selector(qualityTapped(_:)), for: .touchUpInside)
            return (kbps: quality.kbps, row: row)
        }
        addSection(String(localized: "settings_call_quality"), rows: qualityRows.map { $0.row },
                   note: String(localized: "settings_call_quality_note"))
        let callAudio = AirSettingRow.toggle(title: String(localized: "settings_call_audio_vpio"),
                                             detail: String(localized: "settings_call_audio_vpio_detail"),
                                             isOn: !defaults.bool(forKey: AirCallsController.callAudioVPIODisabledKey),
                                             identifier: "settings.call-audio") { [weak self] on in
            // Takes effect on the next call: the engine reads the flag when call audio starts.
            self?.defaults.set(!on, forKey: AirCallsController.callAudioVPIODisabledKey)
        }
        let level = AirSettingRow.toggle(title: String(localized: "settings_call_agc"),
                                         detail: String(localized: "settings_call_agc_detail"),
                                         isOn: !defaults.bool(forKey: AirCallsController.callAudioAGCDisabledKey),
                                         identifier: "settings.call-level") { [weak self] on in
            self?.defaults.set(!on, forKey: AirCallsController.callAudioAGCDisabledKey)
        }
        addSection(nil, rows: [callAudio, level])
        cameraControl.accessibilityIdentifier = "settings.call-camera"
        cameraControl.addTarget(self, action: #selector(cameraChanged), for: .valueChanged)
        var cameraViews: [UIView] = [cameraControl]
        if !fullHd {
            cameraControl.setOption(1, enabled: false)
            let off = AirKit.note(String(localized: "settings_call_camera_full_hd_off"))
            off.accessibilityIdentifier = "settings.call-camera.full-hd-off"
            cameraViews.append(off)
        }
        addSection(String(localized: "settings_call_camera"), views: cameraViews,
                   note: String(localized: "settings_call_camera_note"))
        markChoices()
    }

    /// The audio quality chosen, as objcTox reads it (OCTSubmanagerCallsImpl.callAudioBitRate): High 64 until another
    /// is picked.
    var audioQuality: Int {
        let chosen = defaults.integer(forKey: AirCallsController.callAudioBitRateKey)
        if chosen == 0 || chosen >= 48 {
            return 64
        }
        return chosen >= 24 ? 32 : 16
    }

    /// The camera quality in force, as objcTox takes it: Full HD only where the camera of calls gives it.
    var cameraQuality: OCTCameraQualityChoice {
        return OCTCameraQuality.effective(OCTCameraQuality.choice(in: defaults), fullHdAvailable: fullHd)
    }

    @objc private func qualityTapped(_ sender: AirChoiceRow) {
        guard let picked = qualityRows.first(where: { $0.row === sender }) else {
            return
        }
        defaults.set(picked.kbps, forKey: AirCallsController.callAudioBitRateKey)
        markChoices()
    }

    @objc private func cameraChanged() {
        let chosen: OCTCameraQualityChoice = cameraControl.selectedIndex == 1 ? .fullHD : .hd
        defaults.set(OCTCameraQuality.value(for: chosen), forKey: AirCallsController.callVideoResolutionKey)
    }

    private func markChoices() {
        for item in qualityRows {
            item.row.isSelected = item.kbps == audioQuality
        }
    }
}

/// Settings > Help (task 19C, SET-06): the questions and answers, as on Android and the desktop.
final class AirHelpController: AirScrollController {
    var onShowFaq: (() -> Void)?
    /// The mail Report a problem writes, how it goes out and where its words go when no app takes it: this phone's,
    /// or a test's own.
    var mail: () -> SupportMail = SupportMail.current
    var deliverMail: (SupportMail, UIViewController, @escaping (Bool) -> Void) -> Void = SupportMail.deliver
    var copyText: (String) -> Void = { AppPasteboard.current.string = $0 }
    /// What Copy diagnostics copies, read as the Network screen reads it.
    var collectDiagnostics: (@escaping (String) -> Void) -> Void = NetworkDiagnosticsReport.collect

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "air_settings_help")
        view.accessibilityIdentifier = "settings.help.screen"
        // KHANDAQ (redesign v2, C11 `help`): FAQ and Report a problem with their glyphs in one card, Copy diagnostics,
        // which acts in place, in a card of its own.
        let faq = AirSettingRow(title: String(localized: "settings_faq"), icon: "circle-help")
        faq.accessibilityIdentifier = "settings.faq"
        faq.onTap { [weak self] in
            self?.onShowFaq?()
        }
        // KHANDAQ (task 19C, G-20): Report a problem is a mail to support with the system and the versions, as on
        // Android and the desktop. Without a mail app the address and those lines are copied, and a toast says so.
        // iOS keeps no log file, so it has no Send logs by mail.
        let report = AirSettingRow(title: String(localized: "air_settings_report_problem"), icon: "mail")
        report.accessibilityIdentifier = "settings.report"
        report.onTap { [weak self] in
            guard let self = self else {
                return
            }
            let mail = self.mail()
            self.deliverMail(mail, self) { [weak self] taken in
                guard !taken, let self = self else {
                    return
                }
                self.copyText(mail.copied)
                AirToast.show(String(localized: "air_report_no_mail_app"), in: self.view)
            }
        }
        // KHANDAQ (task 19C, SET-13): Copy diagnostics in Help too, as on Android and the desktop; the Network screen
        // keeps its own. Nothing is sent anywhere: the text goes to this phone's clipboard.
        let diagnostics = AirSettingRow(title: String(localized: "air_network_copy_diagnostics"), opens: false, icon: "copy")
        diagnostics.accessibilityIdentifier = "settings.copy-diagnostics"
        diagnostics.onTap { [weak self] in
            guard let self = self else {
                return
            }
            let copy = self.copyText
            self.collectDiagnostics { [weak self] text in
                copy(text)
                guard let view = self?.viewIfLoaded, view.window != nil else {
                    return
                }
                _ = AirToast.show(String(localized: "air_network_diagnostics_copied"), in: view)
            }
        }
        addSection(nil, rows: [faq, report])
        addSection(nil, rows: [diagnostics])
    }
}

/// Settings > Profile transfer: export and import of the profile file, and what the file carries.
final class AirTransferController: AirScrollController {
    var onExport: ((AirTransferController) -> Void)?
    var onImport: ((AirTransferController) -> Void)?

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "air_settings_transfer")
        view.accessibilityIdentifier = "settings.transfer.screen"
        // KHANDAQ (redesign v2, C01 `transfer`): Export and Import with their glyphs, the note under the card.
        let export = AirSettingRow(title: String(localized: "export_profile"), icon: "upload")
        export.accessibilityIdentifier = "settings.export"
        export.onTap { [weak self] in
            if let self = self {
                self.onExport?(self)
            }
        }
        let importRow = AirSettingRow(title: String(localized: "import_profile"), icon: "download")
        importRow.accessibilityIdentifier = "settings.import"
        importRow.onTap { [weak self] in
            if let self = self {
                self.onImport?(self)
            }
        }
        // KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md section 8, W2): the backup carries the history, the .tox file does not.
        addSection(nil, rows: [export, importRow], note: String(localized: "air_backup_export_line"))
    }
}

#if DEBUG
/// Settings > Debugging, in debug builds only: the switches and tools a developer uses, kept out of
/// the sections people use.
final class AirDebugController: AirScrollController {
    weak var sessionCoordinator: ActiveSessionCoordinator?
    private let theme: Theme
    private let userDefaults = UserDefaultsManager()

    init(theme: Theme) {
        self.theme = theme
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "air_settings_debug")
        view.accessibilityIdentifier = "settings.debug.screen"
        let debugMode = AirSettingRow.toggle(title: "Debug Mode", isOn: userDefaults.DebugMode,
                                             identifier: "settings.debug-mode") { [weak self] on in
            self?.userDefaults.DebugMode = on
        }
        let dates = AirSettingRow.toggle(title: "Always show date on Messages", isOn: userDefaults.DateonmessageMode,
                                         identifier: "settings.date-on-messages") { [weak self] on in
            self?.userDefaults.DateonmessageMode = on
        }
        let automation = AirSettingRow(title: "QA Automation", detail: "Cross-platform test commands")
        automation.accessibilityIdentifier = "settings.qa-automation"
        automation.onTap { [weak self] in
            guard let self = self, let sessionCoordinator = self.sessionCoordinator else {
                return
            }
            let controller = QaDebugController(theme: self.theme, sessionCoordinator: sessionCoordinator)
            self.navigationController?.pushViewController(controller, animated: true)
        }
        addSection(nil, rows: [debugMode, dates, automation])
    }
}
#endif

extension AirSettingRow {
    /// A row with a switch on its trailing side. VoiceOver reads the switch under the row's title and
    /// the quiet line as its hint. `icon`: the kit's glyph at the leading side, in a card whose rows have one.
    /// `hint`: what the switch means when it is said in the note under the card instead of a line in the row, so
    /// VoiceOver still hears it on the switch.
    static func toggle(title: String, detail: String? = nil, isOn: Bool, identifier: String, icon: String? = nil,
                       hint: String? = nil, changed: @escaping (Bool) -> Void) -> AirSettingRow {
        let row = AirSettingRow(title: title, detail: detail, opens: false, icon: icon)
        let toggle = UISwitch()
        toggle.isOn = isOn
        toggle.onTintColor = KQColor.switchOn
        toggle.accessibilityIdentifier = identifier
        toggle.accessibilityLabel = title
        toggle.accessibilityHint = detail ?? hint
        toggle.onValueChange { [unowned toggle] in
            changed(toggle.isOn)
        }
        row.setAccessory(toggle)
        return row
    }
}

/// Settings > Privacy: whether read receipts leave and whether the other side sees that you type (both on
/// until turned off; the receipts of other people show either way), the lock (task 18, I4; docs/DESIGN-spaces.md
/// 13.2, F15), then the blocked keys.
final class AirPrivacyController: AirScrollController {
    var onShowBlocked: (() -> Void)?
    /// KHANDAQ (GRP-09): Settings > Privacy > Hidden in groups, after Blocked.
    var onShowHidden: (() -> Void)?
    /// KHANDAQ (task 18, I4): Settings > Privacy > Lock, as on every client.
    var onShowLock: (() -> Void)?
    /// KHANDAQ (ideas 1): the running session applies a new receipts choice at once (objcTox drops a
    /// receipt that waited for a friend who was offline).
    var onReadReceiptsChange: ((Bool) -> Void)?
    /// KHANDAQ (task 31, docs/AUTO-DELETE.md 10): the default timer of new chats is kept by objcTox with the profile.
    var autoDeleteBook: OCTAutoDeleteBook?
    /// KHANDAQ (task 31, section 10 rule 3): Apply to chats, the picker of forwards for the chats to take the default.
    var onApplyAutoDelete: (() -> Void)?
    /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md section 6): Who sees that I'm online, chosen: the session keeps it
    /// with the profile and sends what it asks for. The row shows what the profile open has (OnlineSeenNow.setting).
    var onOnlineSeenChoose: ((OnlineSeenBy) -> Void)?

    private let userDefaults = UserDefaultsManager()
    // KHANDAQ (redesign v2, C11 `privacy`): the rows with the kit's glyphs, the notes under their cards.
    private let autoDeleteRow = AirSettingRow(title: String(localized: "air_autodelete_title"), icon: "timer")
    private let applyAutoDeleteRow = AirSettingRow(title: String(localized: "air_autodelete_apply"))
    private let blockedRow = AirSettingRow(title: String(localized: "air_blocked_title"), icon: "ban")
    private let hiddenRow = AirSettingRow(title: String(localized: "air_hidden_title"), icon: "eye")
    private(set) lazy var onlineSeenRow = AirSettingRow(title: String(localized: "air_privacy_online_seen"), icon: "circle-dot")
    private var observer: NSObjectProtocol?
    private var onlineSeenObserver: NSObjectProtocol?

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "air_privacy_title")
        view.accessibilityIdentifier = "settings.privacy.screen"
        let receipts = AirSettingRow.toggle(title: String(localized: "air_privacy_read_receipts"),
                                            isOn: userDefaults.sendReadReceipts,
                                            identifier: "settings.read-receipts",
                                            hint: String(localized: "air_privacy_read_receipts_detail")) { [weak self] on in
            self?.userDefaults.sendReadReceipts = on
            self?.onReadReceiptsChange?(on)
        }
        let typing = AirSettingRow.toggle(title: String(localized: "air_privacy_typing"),
                                          isOn: userDefaults.sendTypingIndicator,
                                          identifier: "settings.typing") { [weak self] on in
            self?.userDefaults.sendTypingIndicator = on
        }
        addSection(nil, rows: [receipts, typing], note: String(localized: "air_privacy_read_receipts_detail"))
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md section 6): after Show that I'm typing, on a card of its own for its
        // note: what the setting cannot hide, whatever is chosen, and that it is mutual.
        onlineSeenRow.accessibilityIdentifier = "air.settings.privacy.onlineSeen"
        onlineSeenRow.addTarget(self, action: #selector(onlineSeenTapped), for: .touchUpInside)
        addSection(nil, rows: [onlineSeenRow], note: String(localized: "air_privacy_online_seen_note"))
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 10 rules 1 and 3): the default timer of new chats, after "Show that I'm
        // typing", and Apply to chats under it.
        if autoDeleteBook != nil {
            autoDeleteRow.accessibilityIdentifier = "air.settings.privacy.autodelete"
            autoDeleteRow.addTarget(self, action: #selector(autoDeleteTapped), for: .touchUpInside)
            applyAutoDeleteRow.accessibilityIdentifier = "air.settings.privacy.autodelete.apply"
            applyAutoDeleteRow.addTarget(self, action: #selector(applyAutoDeleteTapped), for: .touchUpInside)
            addSection(nil, rows: [autoDeleteRow, applyAutoDeleteRow], note: String(localized: "air_autodelete_default_note"))
        }
        let lockRow = AirSettingRow(title: String(localized: "air_security_lock"), icon: "key-round")
        lockRow.accessibilityIdentifier = "air.settings.privacy.lock"
        lockRow.addTarget(self, action: #selector(lockTapped), for: .touchUpInside)
        addSection(nil, rows: [lockRow])
        blockedRow.accessibilityIdentifier = "air.settings.privacy.blocked"
        blockedRow.addTarget(self, action: #selector(blockedTapped), for: .touchUpInside)
        // The row says what it is: no heading over it repeats its title (the kit's Privacy).
        addSection(nil, rows: [blockedRow], note: String(localized: "air_blocked_section_note"))
        // KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md 3.2): the members whose messages this device hides.
        hiddenRow.accessibilityIdentifier = "air.settings.privacy.hidden"
        hiddenRow.addTarget(self, action: #selector(hiddenTapped), for: .touchUpInside)
        addSection(nil, rows: [hiddenRow], note: String(localized: "air_hidden_section_note"))
        observer = NotificationCenter.default.addObserver(forName: .airLocalStoreDidChange, object: AirLocalStore.shared, queue: .main) { [weak self] _ in
            self?.refresh()
        }
        onlineSeenObserver = NotificationCenter.default.addObserver(forName: OnlineSeenNow.didChange, object: nil, queue: .main) { [weak self] _ in
            self?.refresh()
        }
        refresh()
    }

    deinit {
        if let observer = observer {
            NotificationCenter.default.removeObserver(observer)
        }
        if let observer = onlineSeenObserver {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    private func refresh() {
        onlineSeenRow.setValue(AirOnlineSeenChoicesController.name(of: OnlineSeenNow.setting))
        autoDeleteRow.setValue(AutoDeleteWords.name(autoDeleteBook?.defaultPeriod ?? 0))
        let count = AirLocalStore.shared.blockedKeys.count
        blockedRow.setValue(count == 0 ? String(localized: "air_blocked_none") : String(localized: "air_blocked_count_format", count))
        let hidden = AirLocalStore.shared.hiddenMemberKeys.count
        hiddenRow.setValue(hidden == 0 ? String(localized: "air_blocked_none") : String(localized: "air_blocked_count_format", hidden))
    }

    @objc private func blockedTapped() {
        onShowBlocked?()
    }

    @objc private func hiddenTapped() {
        onShowHidden?()
    }

    @objc private func lockTapped() {
        onShowLock?()
    }

    @objc private func autoDeleteTapped() {
        guard let book = autoDeleteBook else {
            return
        }
        let choices = AutoDeleteChoicesController(title: String(localized: "air_autodelete_title"), held: book.defaultPeriod,
                                                  notes: [String(localized: "air_autodelete_default_note"),
                                                          String(localized: "air_autodelete_note_old")])
        choices.onChoose = { [weak self] period in
            self?.autoDeleteBook?.defaultPeriod = period
            self?.refresh()
        }
        choices.show(from: self)
    }

    @objc private func applyAutoDeleteTapped() {
        onApplyAutoDelete?()
    }

    @objc private func onlineSeenTapped() {
        let choices = AirOnlineSeenChoicesController(held: OnlineSeenNow.setting)
        choices.onChoose = { [weak self] setting in
            self?.onOnlineSeenChoose?(setting)
            self?.refresh()
        }
        navigationController?.pushViewController(choices, animated: true)
    }
}

/// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md section 6): Settings > Privacy > Who sees that I'm online: Everyone (as
/// long as nothing else is chosen), My contacts or Nobody. A choice goes back to Privacy, where the note under the row
/// says what the setting cannot hide.
final class AirOnlineSeenChoicesController: AirScrollController {
    static let choices: [OnlineSeenBy] = [.everyone, .contacts, .nobody]

    /// Another setting picked, once, as the page closes.
    var onChoose: ((OnlineSeenBy) -> Void)?

    let held: OnlineSeenBy
    private(set) var rows: [AirChoiceRow] = []

    init(held: OnlineSeenBy) {
        self.held = held
        super.init(nibName: nil, bundle: nil)
        hidesBottomBarWhenPushed = true
        title = String(localized: "air_privacy_online_seen")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The words of a setting, in the row of Privacy and on this page.
    static func name(of setting: OnlineSeenBy) -> String {
        switch setting {
            case .everyone:
                return String(localized: "air_privacy_online_seen_everyone")
            case .contacts:
                return String(localized: "air_privacy_online_seen_contacts")
            case .nobody:
                return String(localized: "air_privacy_online_seen_nobody")
        }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.settings.privacy.onlineSeen.choices"
        rows = AirOnlineSeenChoicesController.choices.map { choice in
            let row = AirChoiceRow(title: AirOnlineSeenChoicesController.name(of: choice))
            row.accessibilityIdentifier = "air.settings.privacy.onlineSeen." + choice.rawValue
            row.isSelected = choice == held
            row.addTarget(self, action: #selector(rowTapped(_:)), for: .touchUpInside)
            return row
        }
        addSection(nil, rows: rows)
    }

    @objc private func rowTapped(_ row: AirChoiceRow) {
        guard let index = rows.firstIndex(where: { $0 === row }) else {
            return
        }
        pick(AirOnlineSeenChoicesController.choices[index])
    }

    /// The setting picked: told once it is another, and the page goes back to Privacy.
    func pick(_ setting: OnlineSeenBy) {
        for (index, row) in rows.enumerated() {
            row.isSelected = AirOnlineSeenChoicesController.choices[index] == setting
        }
        if setting != held {
            onChoose?(setting)
        }
        navigationController?.popViewController(animated: true)
    }
}

/// Settings > Privacy > Blocked: every blocked key in groups of four, each with "Unblock". Unblocking
/// only lets requests from the key show again; the contact itself comes back with a new request.
final class AirBlockedKeysController: AirScrollController {
    private var observer: NSObjectProtocol?

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "air_blocked_title")
        view.accessibilityIdentifier = "air.settings.blocked"
        observer = NotificationCenter.default.addObserver(forName: .airLocalStoreDidChange, object: AirLocalStore.shared, queue: .main) { [weak self] _ in
            self?.rebuild()
        }
        rebuild()
    }

    deinit {
        if let observer = observer {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    /// KHANDAQ (redesign v2, C11 `blocked`): a kit card per key (its Key heading, the key in mono, Unblock as the link in
    /// the middle with its glyph), what blocking means under the cards; with none, the kit's empty state.
    private func rebuild() {
        column.arrangedSubviews.forEach { $0.removeFromSuperview() }
        let keys = AirLocalStore.shared.blockedKeys
        guard !keys.isEmpty else {
            let empty = AirHeroView(top: AirHeroTile(icon: "ban"), title: nil, message: String(localized: "air_blocked_empty"))
            empty.messageLabel.accessibilityIdentifier = "air.settings.blocked.empty"
            column.addArrangedSubview(empty)
            return
        }
        let cards = keys.enumerated().map { index, key in card(for: key, index: index) }
        addSection(nil, views: cards, note: String(localized: "air_blocked_note"))
    }

    private func card(for key: String, index: Int) -> UIView {
        let heading = AirKit.label(.heading, color: KQColor.ink, lines: 0)
        heading.text = String(localized: "air_dossier_key_title")
        heading.isAccessibilityElement = false
        // Four groups a line, so the key keeps its lines at the large text sizes.
        let keyLabel = AirKit.label(.monoEntry, color: KQColor.ink, lines: 0)
        keyLabel.text = AirKeyFormat.lines(key)
        keyLabel.semanticContentAttribute = .forceLeftToRight
        keyLabel.textAlignment = .left
        keyLabel.accessibilityLabel = String(localized: "air_dossier_key_title")
        keyLabel.accessibilityValue = AirKeyFormat.groups(key).joined(separator: " ")
        let unblock = AirGlyphLink(title: String(localized: "air_blocked_unblock"), icon: "lock-open")
        unblock.accessibilityIdentifier = "air.settings.blocked.unblock.\(index)"
        unblock.onTap { [weak self] in
            self?.unblock(key)
        }
        let stack = AirKit.column([heading, keyLabel, AirKit.centred(unblock)], spacing: KQSpace.x10)
        stack.setCustomSpacing(KQSpace.x4, after: keyLabel)
        let card = AirKit.card()
        card.addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview().inset(KQSpace.x14)
            $0.bottom.equalToSuperview().inset(KQSpace.x8)
        }
        return card
    }


    private func unblock(_ key: String) {
        AirLocalStore.shared.unblock(publicKey: key)
        AirToast.show(String(localized: "air_blocked_unblocked"), in: view)
    }
}

/// KHANDAQ (redesign v2): the kit's link with its glyph before the words (.id-link with an icon), in the action colour,
/// one button for VoiceOver, at least the 44 of a target; pressed, it fades as the kit's press.
final class AirGlyphLink: UIControl {
    private let glyph = UIImageView()
    private let label = AirKit.label(.label, weight: 500, color: KQColor.accent, lines: 0)

    init(title: String, icon: String) {
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = title
        glyph.image = AirIcon.image(icon)
        glyph.tintColor = KQColor.accent
        glyph.contentMode = .scaleAspectFit
        label.text = title
        let row = UIStackView(arrangedSubviews: [glyph, label])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = KQSpace.x8
        row.isUserInteractionEnabled = false
        addSubview(row)
        glyph.snp.makeConstraints {
            $0.size.equalTo(KQSize.icon)
        }
        row.snp.makeConstraints {
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x4)
            $0.top.bottom.equalToSuperview().inset(KQSpace.x4).priority(.high)
            $0.centerY.equalToSuperview()
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? AirButton.pressedAlpha : 1
        }
    }
}

/// KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md 3.2): Settings > Privacy > Hidden in groups: each member whose
/// messages this device hides, by the name and the group this device knows them by and the start of their key, with
/// Show their messages, which shows them again at once.
final class AirHiddenMembersController: AirScrollController {
    /// What a card says of a hidden member.
    struct Entry: Equatable {
        let key: String
        let name: String?
        let group: String?
    }

    private weak var submanagerObjects: OCTSubmanagerObjects?
    private var observer: NSObjectProtocol?

    init(submanagerObjects: OCTSubmanagerObjects?) {
        self.submanagerObjects = submanagerObjects
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        if let observer = observer {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "air_hidden_title")
        view.accessibilityIdentifier = "air.settings.hidden"
        observer = NotificationCenter.default.addObserver(forName: .airLocalStoreDidChange, object: AirLocalStore.shared, queue: .main) { [weak self] _ in
            self?.rebuild()
        }
        rebuild()
    }

    /// The hidden members, oldest first, each with the name and the group of the newest member row this device keeps
    /// for the key; neither for a key it keeps none for.
    static func entries(keys: [String], objects: OCTSubmanagerObjects?) -> [Entry] {
        return keys.map { key in
            guard let objects = objects,
                  let peers = objects.objects(for: .groupPeer, predicate: NSPredicate(format: "peerPublicKeyHex ==[c] %@", key)) else {
                return Entry(key: key, name: nil, group: nil)
            }
            var name: String?
            var group: String?
            for index in 0..<peers.count {
                guard let peer = peers.object(at: index) as? OCTGroupPeer, !peer.isInvalidated else {
                    continue
                }
                let cleaned = NameDisplay.memberCleanName(peer.peerName)
                if name == nil, !cleaned.isEmpty {
                    name = cleaned
                }
                if group == nil, let chat = objects.object(withUniqueIdentifier: peer.chatUniqueIdentifier, for: .chat) as? OCTChat,
                   !chat.isInvalidated {
                    group = ChatListContent.groupTitle(for: chat)
                }
            }
            return Entry(key: key, name: name, group: group)
        }
    }

    /// KHANDAQ (redesign v2, C11; Android 6840b9744): the members' rows of a group's dossier (.km-person) on one card,
    /// a hairline between two: the tile of a row in the tone of the member's key, beside it the name, the group, the
    /// start of the key and Show their messages; the note under the card; with nobody hidden, the kit's empty state.
    private func rebuild() {
        column.arrangedSubviews.forEach { $0.removeFromSuperview() }
        let entries = AirHiddenMembersController.entries(keys: AirLocalStore.shared.hiddenMemberKeys, objects: submanagerObjects)
        guard !entries.isEmpty else {
            let empty = AirHeroView(top: AirHeroTile(icon: "eye"), title: nil, message: String(localized: "air_hidden_empty"))
            empty.messageLabel.accessibilityIdentifier = "air.settings.hidden.empty"
            column.addArrangedSubview(empty)
            return
        }
        let rows = entries.enumerated().map { index, entry in row(for: entry, index: index) }
        addSection(nil, rows: rows, note: String(localized: "air_hidden_section_note"))
    }

    private func row(for entry: Entry, index: Int) -> UIView {
        let tile = AirTileView(side: KQSize.tileRow, initialsFont: KQFont.font(.label, weight: 600),
                               cornerRadius: KQSize.tileRow * KQRatio.avatarCorner)
        tile.configure(style: .person(initials: AirInitials.from(entry.name ?? entry.key), tone: AirTone.index(for: entry.key)),
                       photo: nil)
        var parts: [UIView] = []
        if let name = entry.name {
            let nameLabel = AirKit.label(.body, weight: 600, color: KQColor.ink, lines: 0)
            nameLabel.text = name
            parts.append(nameLabel)
        }
        if let group = entry.group {
            let groupLabel = AirKit.label(.caption, color: KQColor.ink2, lines: 0)
            groupLabel.text = group
            parts.append(groupLabel)
        }
        let keyLabel = AirKit.label(.mono, color: KQColor.ink3, lines: 1)
        // The start of the key, in its groups of four, as the dossier shows a key.
        keyLabel.text = AirKeyFormat.groups(entry.key).prefix(4).joined(separator: " ")
        keyLabel.semanticContentAttribute = .forceLeftToRight
        keyLabel.textAlignment = .natural
        keyLabel.accessibilityLabel = String(localized: "air_dossier_key_title")
        keyLabel.accessibilityValue = AirKeyFormat.groups(entry.key).prefix(4).joined(separator: " ")
        parts.append(keyLabel)
        let show = AirQuietButton(title: String(localized: "air_group_member_show"))
        show.accessibilityIdentifier = "air.settings.hidden.show.\(index)"
        show.onTap { [weak self] in
            self?.show(entry.key)
        }
        parts.append(AirKit.leading(show))
        let texts = AirKit.column(parts, spacing: KQSpace.x2)
        texts.setCustomSpacing(KQSpace.x4, after: keyLabel)
        let line = UIStackView(arrangedSubviews: [tile, texts])
        line.axis = .horizontal
        line.alignment = .top
        line.spacing = KQSpace.x12
        tile.setContentHuggingPriority(.required, for: .horizontal)
        tile.setContentCompressionResistancePriority(.required, for: .horizontal)
        let row = UIView()
        row.accessibilityIdentifier = "air.settings.hidden.member"
        row.addSubview(line)
        line.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpacing.rowBlock)
            $0.leading.trailing.equalToSuperview().inset(KQSpacing.rowInline)
        }
        return row
    }

    private func show(_ key: String) {
        AirLocalStore.shared.setHidden(false, memberKey: key)
        AirToast.show(String(localized: "air_hidden_shown"), in: view)
    }
}

extension UIControl {
    /// A tap handler without a selector; the closure lives as long as the control.
    func onTap(_ handler: @escaping () -> Void) {
        let target = AirClosureTarget(handler)
        objc_setAssociatedObject(self, &AirClosureTarget.key, target, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        addTarget(target, action: #selector(AirClosureTarget.fire), for: .touchUpInside)
    }

    /// A handler for a new value (a switch), kept apart from the tap handler.
    func onValueChange(_ handler: @escaping () -> Void) {
        let target = AirClosureTarget(handler)
        objc_setAssociatedObject(self, &AirClosureTarget.valueKey, target, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        addTarget(target, action: #selector(AirClosureTarget.fire), for: .valueChanged)
    }
}

private final class AirClosureTarget: NSObject {
    static var key = 0
    static var valueKey = 0
    private let handler: () -> Void

    init(_ handler: @escaping () -> Void) {
        self.handler = handler
    }

    @objc func fire() {
        handler()
    }
}
