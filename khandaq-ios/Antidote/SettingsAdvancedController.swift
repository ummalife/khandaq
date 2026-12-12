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
/// audio engine in Calls, as on Android and the desktop. KHANDAQ (X-2, docs/PARITY-settings.md, "Network"): the rows in
/// the order and the words of every client: Connection (the state of our node, opening its screen), Use UDP, the own
/// proxy on this screen (the switch, then Proxy type, the address and the port while it is on, each kept once the field
/// is left, with the question of a restart), Log for support with its line, Restore default network settings.
class SettingsAdvancedController: AirScrollController {
    weak var delegate: SettingsAdvancedControllerDelegate?
    weak var sessionCoordinator: ActiveSessionCoordinator?

    fileprivate let theme: Theme
    fileprivate let userDefaults = UserDefaultsManager()

    fileprivate let udpSwitch = UISwitch()
    /// KHANDAQ (X-2): the state of our own node, opening the screen of the network (AirNetworkController).
    private(set) lazy var connectionRow = AirSettingRow(title: String(localized: "air_settings_connection"))
    /// KHANDAQ (task 19C, NET-02; X-2): Connect through your own proxy, the switch on this screen.
    private(set) lazy var proxyRow = AirSettingRow.toggle(title: String(localized: "air_settings_own_proxy"),
                                                           isOn: userDefaults.ownProxyEnabled,
                                                           identifier: "settings.proxy.use") { [weak self] on in
        self?.proxySwitched(on)
    }
    /// KHANDAQ (X-2, main's decision of 10.12.2026): SOCKS5 or HTTP, both of which toxcore takes.
    private(set) lazy var proxyTypeRow = AirSettingRow(title: String(localized: "air_settings_proxy_type"))
    let hostField = AirLineField(placeholder: String(localized: "air_settings_proxy_host"), secret: false)
    let portField = AirLineField(placeholder: String(localized: "air_settings_proxy_port"), secret: false)
    let proxyNote = AirFieldNote(hint: String(localized: "air_settings_proxy_note"))
    private var proxyPlace: [UIView] = []
    /// The switch was turned on and no proxy that works was given yet: the rows wait for one.
    private(set) var proxyPending = false
    /// The question before the restart: a sheet from below, or a test's own.
    var confirm: (UIViewController, UIView, @escaping () -> Void) -> Void = SettingsAdvancedController.askRestart
    /// After a change is kept: the network restarts with it (a test's own instead).
    var onProxySaved: (() -> Void)?
    private var networkObserver: NSObjectProtocol?

    init(theme: Theme) {
        self.theme = theme
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "air_settings_network")
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        if let observer = networkObserver {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "settings.network.screen"

        connectionRow.accessibilityIdentifier = "settings.connection"
        connectionRow.addTarget(self, action: #selector(showConnection), for: .touchUpInside)
        addSection(nil, rows: [connectionRow])
        updateConnection()
        networkObserver = NotificationCenter.default.addObserver(forName: AirSelfNetwork.didChange, object: nil,
                                                                 queue: .main) { [weak self] _ in
            self?.updateConnection()
        }

        let udpTitle = String(localized: "settings_udp_enabled")
        let udp = AirSettingRow(title: udpTitle, opens: false)
        udpSwitch.isOn = userDefaults.UDPEnabled
        udpSwitch.onTintColor = KQColor.switchOn
        udpSwitch.accessibilityIdentifier = "settings.udp"
        udpSwitch.accessibilityLabel = udpTitle
        udpSwitch.addTarget(self, action: #selector(udpChanged), for: .valueChanged)
        udp.setAccessory(udpSwitch)
        addSection(nil, rows: [udp])

        buildProxy()

        let connections = AirSettingRow(title: String(localized: "network_connections_title"))
        connections.accessibilityIdentifier = "settings.connections"
        connections.addTarget(self, action: #selector(showNetworkDiagnostics), for: .touchUpInside)
        addSection(nil, rows: [connections], note: String(localized: "air_settings_log_note"))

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
        updateConnection()
        showStoredProxy()
    }

    /// The restart question of a change of UDP, in its words.
    static func askRestart(from controller: UIViewController, source: UIView, perform: @escaping () -> Void) {
        let sheet = AirConfirm.sheet(title: String(localized: "settings_udp_restart_title"),
                                     message: String(localized: "settings_udp_restart_disable_message"),
                                     verb: String(localized: "settings_udp_restart_confirm"),
                                     style: .default,
                                     source: source,
                                     perform: perform)
        controller.present(sheet, animated: true, completion: nil)
    }
}

private extension SettingsAdvancedController {
    func updateConnection() {
        connectionRow.setValue(AirNetworkReport(state: AirSelfNetwork.state).title)
    }

    @objc func showConnection() {
        navigationController?.pushViewController(AirNetworkController(theme: theme), animated: true)
    }

    // MARK: The own proxy (X-2: its rows on this screen)

    func buildProxy() {
        proxyRow.accessibilityIdentifier = "settings.proxy"
        proxyTypeRow.accessibilityIdentifier = "settings.proxy.type"
        proxyTypeRow.addTarget(self, action: #selector(proxyTypeTapped), for: .touchUpInside)
        hostField.field.keyboardType = .numbersAndPunctuation
        hostField.field.autocorrectionType = .no
        hostField.field.autocapitalizationType = .none
        hostField.field.accessibilityIdentifier = "settings.proxy.host"
        portField.field.keyboardType = .numberPad
        portField.field.accessibilityIdentifier = "settings.proxy.port"
        for field in [hostField, portField] {
            field.onChange = { [weak self, weak field] in
                field?.hasError = false
                self?.proxyNote.clear()
            }
            field.onReturn = { [weak field] in
                _ = field?.field.resignFirstResponder()
            }
            field.field.addTarget(self, action: #selector(proxyFieldLeft), for: .editingDidEnd)
        }
        let section = addSection(nil, rows: [proxyRow, proxyTypeRow])
        let fields = AirKit.column([hostField, portField, proxyNote], spacing: KQSpace.x8)
        section.addArrangedSubview(fields)
        proxyPlace = [proxyTypeRow, fields]
        showStoredProxy()
    }

    /// The switch, the type and the fields as the settings hold them; the rows under the switch while it is on.
    func showStoredProxy() {
        let on = userDefaults.ownProxyEnabled
        proxyRow.accessorySwitch?.setOn(on || proxyPending, animated: false)
        proxyTypeRow.setValue(userDefaults.ownProxyKind.name)
        if !hostField.field.isFirstResponder && !portField.field.isFirstResponder {
            hostField.text = userDefaults.ownProxyHost
            portField.text = userDefaults.ownProxyPort
        }
        let shown = on || proxyPending
        for view in proxyPlace where view.isHidden == shown {
            view.isHidden = !shown
        }
    }

    /// On: with a stored address that works the proxy is kept at once, after the question; without one the address
    /// is asked for and the proxy is kept once it is given. Off: kept after the question.
    func proxySwitched(_ on: Bool) {
        if on {
            if case .proxy = OwnProxy.make(host: hostField.text, port: portField.text) {
                proxyPending = true
                keepProxy(enabled: true)
            }
            else {
                proxyPending = true
                showStoredProxy()
                _ = hostField.field.becomeFirstResponder()
            }
            return
        }
        if proxyPending && !userDefaults.ownProxyEnabled {
            proxyPending = false
            proxyNote.clear()
            showStoredProxy()
            return
        }
        // The switch shows the stored value until the restart is confirmed.
        showStoredProxy()
        confirm(self, proxyRow) { [weak self] in
            guard let self = self else {
                return
            }
            self.proxyPending = false
            self.userDefaults.ownProxyEnabled = false
            self.showStoredProxy()
            self.proxySaved()
        }
    }

    /// A field left: what was typed is kept once it makes a proxy that works and differs from what is kept.
    @objc func proxyFieldLeft() {
        guard userDefaults.ownProxyEnabled || proxyPending else {
            return
        }
        let host = hostField.text.trimmingCharacters(in: .whitespacesAndNewlines)
        let port = portField.text.trimmingCharacters(in: .whitespacesAndNewlines)
        let changed = proxyPending || host != userDefaults.ownProxyHost || port != userDefaults.ownProxyPort
        guard changed else {
            return
        }
        keepProxy(enabled: true)
    }

    /// Refuses what cannot work under the fields and keeps nothing; asks, then keeps what can and restarts the network.
    func keepProxy(enabled: Bool) {
        let host = hostField.text.trimmingCharacters(in: .whitespacesAndNewlines)
        let port = portField.text.trimmingCharacters(in: .whitespacesAndNewlines)
        if case .refused(let refusal) = OwnProxy.make(host: host, port: port) {
            switch refusal {
                case .badHost:
                    hostField.hasError = true
                    proxyNote.showRefusal(String(localized: "air_settings_proxy_bad_host"))
                case .badPort:
                    portField.hasError = true
                    proxyNote.showRefusal(String(localized: "air_settings_proxy_bad_port"))
            }
            return
        }
        // The rows show what is kept until the restart is confirmed, as the switch of UDP does.
        proxyPending = false
        showStoredProxy()
        confirm(self, proxyRow) { [weak self] in
            guard let self = self else {
                return
            }
            self.userDefaults.ownProxyEnabled = enabled
            self.userDefaults.ownProxyHost = host
            self.userDefaults.ownProxyPort = port.isEmpty ? OwnProxy.defaultPort : port
            self.showStoredProxy()
            self.proxySaved()
        }
    }

    @objc func proxyTypeTapped() {
        let sheet = UIAlertController(title: String(localized: "air_settings_proxy_type"), message: nil, preferredStyle: .actionSheet)
        for kind in OwnProxy.Kind.allCases {
            let action = UIAlertAction(title: kind.name, style: .default) { [weak self] _ in
                self?.proxyKindChosen(kind)
            }
            sheet.addAction(action)
        }
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        AirConfirm.place(sheet, at: proxyTypeRow, rect: proxyTypeRow.bounds)
        present(sheet, animated: true, completion: nil)
    }

    /// A type kept at once while the proxy is off; while it is on, after the question, with the restart.
    func proxyKindChosen(_ kind: OwnProxy.Kind) {
        guard kind != userDefaults.ownProxyKind else {
            return
        }
        guard userDefaults.ownProxyEnabled else {
            userDefaults.ownProxyKind = kind
            showStoredProxy()
            return
        }
        confirm(self, proxyTypeRow) { [weak self] in
            guard let self = self else {
                return
            }
            self.userDefaults.ownProxyKind = kind
            self.showStoredProxy()
            self.proxySaved()
        }
    }

    func proxySaved() {
        if let saved = onProxySaved {
            saved()
            return
        }
        guard let delegate = delegate else {
            return
        }
        ToxOptionsRestartScheduler.requestRestart(from: self, delegate: delegate)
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
            self.proxyPending = false
            self.showStoredProxy()
            ToxOptionsRestartScheduler.requestRestart(from: self, delegate: delegate)
        }
        present(sheet, animated: true, completion: nil)
    }
}
