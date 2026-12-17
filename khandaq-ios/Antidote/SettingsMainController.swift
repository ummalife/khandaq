// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

protocol SettingsMainControllerDelegate: class {
    func settingsMainControllerShowAppearance(_ controller: SettingsMainController)
    func settingsMainControllerShowLanguage(_ controller: SettingsMainController)
    func settingsMainControllerShowNotifications(_ controller: SettingsMainController)
    func settingsMainControllerShowSounds(_ controller: SettingsMainController)
    func settingsMainControllerShowPrivacy(_ controller: SettingsMainController)
    func settingsMainControllerShowChats(_ controller: SettingsMainController)
    func settingsMainControllerShowDataAndStorage(_ controller: SettingsMainController)
    func settingsMainControllerShowCalls(_ controller: SettingsMainController)
    func settingsMainControllerShowTransfer(_ controller: SettingsMainController)
    func settingsMainControllerShowAdvancedSettings(_ controller: SettingsMainController)
    func settingsMainControllerShowHelp(_ controller: SettingsMainController)
    func settingsMainControllerShowAboutScreen(_ controller: SettingsMainController)
    #if DEBUG
    func settingsMainControllerShowDebug(_ controller: SettingsMainController)
    #endif
}

/// Settings (redesign stage 3, E18): the sections by task, each opening a screen of its own. KHANDAQ (task 19C,
/// SET-06): the sections of every client in their order (design/DESIGN.md, "Settings on the phone"): Appearance,
/// Notifications, Sounds, Privacy, Chats, Data and storage, Calls, Profile transfer, Network, then Help and About;
/// Startup is left out, as iOS starts no app by itself. Debugging is there only in debug builds.
///
/// KHANDAQ (redesign v2, C11 `settings`): the same rows in the same order, each with the kit's glyph, in the mockup's five
/// groups: Appearance and Language; Notifications and Sounds; Privacy, Chats, Data and storage and Calls; Profile
/// transfer and Network; Help and About.
class SettingsMainController: AirScrollController {
    weak var delegate: SettingsMainControllerDelegate?

    fileprivate let userDefaults = UserDefaultsManager()
    fileprivate weak var submanagerObjects: OCTSubmanagerObjects?

    private let appearanceRow = AirSettingRow(title: String(localized: "air_settings_appearance"), icon: "palette")
    /// KHANDAQ (ideas 1, task 19C SET-06): the language on the first screen of Settings, where it is looked for first,
    /// with the one in effect beside it, as on every client; no section has it. Redesign v2 (C11 `language`): it opens
    /// Settings > Language (AirLanguageController) instead of an action sheet.
    private let languageRow = AirSettingRow(title: String(localized: "settings_language"), icon: "languages")

    init(theme: Theme, submanagerObjects: OCTSubmanagerObjects?) {
        self.submanagerObjects = submanagerObjects
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "settings_title")
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "settings.root"
        appearanceRow.accessibilityIdentifier = "settings.appearance"
        opens(appearanceRow) { $0.settingsMainControllerShowAppearance($1) }
        languageRow.accessibilityIdentifier = "settings.main.language"
        opens(languageRow) { $0.settingsMainControllerShowLanguage($1) }
        var reach = [
            row("air_settings_transfer", "settings.transfer", icon: "arrow-left-right") { $0.settingsMainControllerShowTransfer($1) },
            row("air_settings_network", "settings.network", icon: "network") { $0.settingsMainControllerShowAdvancedSettings($1) },
        ]
        // KHANDAQ (task 18, S2): no Profile transfer in the second space (OpenSpace.offersProfileActions).
        if !OpenSpace.offersProfileActions {
            reach.removeAll { $0.accessibilityIdentifier == "settings.transfer" }
        }
        addSection(nil, rows: [appearanceRow, languageRow])
        addSection(nil, rows: [
            row("air_settings_notifications", "settings.notifications", icon: "bell") { $0.settingsMainControllerShowNotifications($1) },
            row("air_settings_sounds", "settings.sounds", icon: "volume-2") { $0.settingsMainControllerShowSounds($1) },
        ])
        addSection(nil, rows: [
            row("air_privacy_title", "settings.privacy", icon: "lock") { $0.settingsMainControllerShowPrivacy($1) },
            row("air_settings_chats", "settings.chats", icon: "message-circle") { $0.settingsMainControllerShowChats($1) },
            row("air_settings_data_storage", "settings.data", icon: "hard-drive") { $0.settingsMainControllerShowDataAndStorage($1) },
            row("air_settings_calls", "settings.calls", icon: "phone") { $0.settingsMainControllerShowCalls($1) },
        ])
        addSection(nil, rows: reach)
        addSection(nil, rows: [
            row("air_settings_help", "settings.help", icon: "circle-help") { $0.settingsMainControllerShowHelp($1) },
            row("settings_about", "settings.about", icon: "info") { $0.settingsMainControllerShowAboutScreen($1) },
        ])
        #if DEBUG
        addSection(nil, rows: [row("air_settings_debug", "settings.debug", icon: "settings") { $0.settingsMainControllerShowDebug($1) }])
        #endif
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        // The switch lives in the defaults; the database reads its own copy of it.
        submanagerObjects?.setGroupShowSystemMessages(userDefaults.groupShowSystemMessages)
        // KHANDAQ (task 16, stage 2b): the name of the theme in use (design/DESIGN.md, "Settings > Appearance").
        appearanceRow.setValue(ThemeAppearance.isCustom ? String(localized: "settings_your_colours")
                                                        : KQPalette.name(ThemeAppearance.theme, language: AppLanguage.current))
        languageRow.setValue(AppLanguage.choiceName)
    }
}

private extension SettingsMainController {
    typealias Show = (SettingsMainControllerDelegate, SettingsMainController) -> Void

    /// A row that opens a section through the delegate, with the kit's glyph of the section.
    func row(_ titleKey: String, _ identifier: String, icon: String, show: @escaping Show) -> AirSettingRow {
        let row = AirSettingRow(title: String(localized: titleKey), icon: icon)
        row.accessibilityIdentifier = identifier
        opens(row, show: show)
        return row
    }

    func opens(_ row: AirSettingRow, show: @escaping Show) {
        row.onTap { [weak self] in
            guard let self = self, let delegate = self.delegate else {
                return
            }
            show(delegate, self)
        }
    }
}
