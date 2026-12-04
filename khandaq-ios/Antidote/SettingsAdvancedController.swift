// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

protocol SettingsAdvancedControllerDelegate: class {
    func settingsAdvancedControllerToxOptionsChanged(_ controller: SettingsAdvancedController)
}

/// Settings > Network (redesign stage 3, E18): UDP, the connection log and, in debug builds, the longer background
/// mode with its cost in one phrase; Restore default network settings. A change to UDP restarts the network after a
/// confirmation, as before. KHANDAQ (task 19C, SET-06): Download attachments stands in Data and storage and the call
/// audio engine in Calls, as on Android and the desktop.
class SettingsAdvancedController: AirScrollController {
    weak var delegate: SettingsAdvancedControllerDelegate?
    weak var sessionCoordinator: ActiveSessionCoordinator?

    fileprivate let theme: Theme
    fileprivate let userDefaults = UserDefaultsManager()

    fileprivate let udpSwitch = UISwitch()
    /// KHANDAQ (task 19C, NET-02): Connect through your own proxy, On or Off, opening its screen.
    private(set) lazy var proxyRow = AirSettingRow(title: String(localized: "air_settings_own_proxy"))

    init(theme: Theme) {
        self.theme = theme
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "air_settings_network")
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "settings.network.screen"

        let udpTitle = String(localized: "settings_udp_enabled")
        let udp = AirSettingRow(title: udpTitle, opens: false)
        udpSwitch.isOn = userDefaults.UDPEnabled
        udpSwitch.onTintColor = KQColor.switchOn
        udpSwitch.accessibilityIdentifier = "settings.udp"
        udpSwitch.accessibilityLabel = udpTitle
        udpSwitch.addTarget(self, action: #selector(udpChanged), for: .valueChanged)
        udp.setAccessory(udpSwitch)
        let connections = AirSettingRow(title: String(localized: "network_connections_title"))
        connections.accessibilityIdentifier = "settings.connections"
        connections.addTarget(self, action: #selector(showNetworkDiagnostics), for: .touchUpInside)
        addSection(nil, rows: [udp, connections])
        proxyRow.accessibilityIdentifier = "settings.proxy"
        proxyRow.addTarget(self, action: #selector(showProxy), for: .touchUpInside)
        addSection(nil, rows: [proxyRow])

        #if DEBUG
        let longer = AirSettingRow.toggle(title: String(localized: "settings_longer_bg_mode"), isOn: userDefaults.LongerbgMode,
                                          identifier: "settings.longer-background") { [weak self] on in
            self?.userDefaults.LongerbgMode = on
        }
        addSection(nil, rows: [longer], note: String(localized: "settings_longer_bg_mode_description"))
        #endif

        // KHANDAQ (task 19C, G-31): named for what it restores, as on the desktop.
        let restore = AirSettingRow(title: String(localized: "air_settings_restore_network"), opens: false, danger: true)
        restore.accessibilityIdentifier = "settings.restore"
        restore.addTarget(self, action: #selector(restoreDefaultsSettings), for: .touchUpInside)
        addSection(nil, rows: [restore])
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        proxyRow.setValue(userDefaults.ownProxyEnabled ? String(localized: "air_settings_system_on")
                                                       : String(localized: "air_settings_system_off"))
    }
}

private extension SettingsAdvancedController {
    @objc func showProxy() {
        let controller = AirProxyController()
        controller.onSaved = { [weak self] in
            guard let self = self, let delegate = self.delegate else {
                return
            }
            self.navigationController?.popViewController(animated: true)
            ToxOptionsRestartScheduler.requestRestart(from: self, delegate: delegate)
        }
        navigationController?.pushViewController(controller, animated: true)
    }

    @objc func showNetworkDiagnostics() {
        let controller = NetworkDiagnosticsDetailController(theme: theme)
        navigationController?.pushViewController(controller, animated: true)
    }

    @objc func udpChanged() {
        let on = udpSwitch.isOn
        // The switch shows the stored value until the restart is confirmed.
        udpSwitch.setOn(userDefaults.UDPEnabled, animated: true)

        let title = String(localized: "settings_udp_restart_title")
        let message = on
            ? String(localized: "settings_udp_restart_enable_message")
            : String(localized: "settings_udp_restart_disable_message")

        // E21: a confirmation comes from below, with the verb on its button.
        let sheet = AirConfirm.sheet(title: title,
                                     message: message,
                                     verb: String(localized: "settings_udp_restart_confirm"),
                                     style: .default,
                                     source: udpSwitch) { [weak self] in
            guard let self = self, let delegate = self.delegate else {
                return
            }
            self.userDefaults.UDPEnabled = on
            self.udpSwitch.setOn(on, animated: true)
            ToxOptionsRestartScheduler.requestRestart(from: self, delegate: delegate)
        }
        present(sheet, animated: true, completion: nil)
    }

    /// KHANDAQ (task 19C, NET-06): the network settings back to a new profile's: UDP on. The guard was written when
    /// UDP was off by default, so with UDP on it asked, restarted the network for nothing and showed the switch off
    /// while UDP stayed on; with UDP off it turned UDP on without the restart that applies it. Now UDP already on is
    /// the default, said in a toast; UDP off asks, and turns on with the restart.
    @objc func restoreDefaultsSettings() {
        // KHANDAQ (task 19C, NET-02): the own proxy goes back too; one that was on needs the restart as UDP off does.
        guard !userDefaults.UDPEnabled || userDefaults.ownProxyEnabled else {
            userDefaults.resetUDPEnabled()
            userDefaults.resetOwnProxy()
            udpSwitch.setOn(true, animated: true)
            AirToast.show(String(localized: "air_settings_network_restored"), in: view)
            return
        }

        let sheet = AirConfirm.sheet(title: String(localized: "settings_udp_restart_title"),
                                     message: String(localized: "settings_udp_restart_disable_message"),
                                     verb: String(localized: "settings_udp_restart_confirm"),
                                     style: .default,
                                     source: udpSwitch) { [weak self] in
            guard let self = self, let delegate = self.delegate else {
                return
            }
            self.userDefaults.resetUDPEnabled()
            self.userDefaults.resetOwnProxy()
            self.udpSwitch.setOn(self.userDefaults.UDPEnabled, animated: true)
            self.proxyRow.setValue(String(localized: "air_settings_system_off"))
            ToxOptionsRestartScheduler.requestRestart(from: self, delegate: delegate)
        }
        present(sheet, animated: true, completion: nil)
    }
}
