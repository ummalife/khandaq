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
/// KHANDAQ (NET-03, NET-04): Use IPv6 and Find contacts on the local network under Use UDP, in the desktop's order, on
/// by default, each kept after the question of a restart as Use UDP is; Use UDP takes no taps while the own proxy is
/// on, and the local network needs UDP, as on the desktop and Android.
class SettingsAdvancedController: AirScrollController {
    weak var delegate: SettingsAdvancedControllerDelegate?
    weak var sessionCoordinator: ActiveSessionCoordinator?

    fileprivate let theme: Theme
    fileprivate let userDefaults = UserDefaultsManager()

    fileprivate let udpSwitch = UISwitch()
    /// KHANDAQ (NET-03): the row of Use UDP, whose line says why it is off while a proxy is set.
    private(set) lazy var udpRow = AirSettingRow(title: String(localized: "settings_udp_enabled"), opens: false)
    /// KHANDAQ (NET-04): Use IPv6. Its 6 is a name: it stays 6 in Arabic.
    private(set) lazy var ipv6Row = AirSettingRow.toggle(title: String(localizedKeepingDigits: "air_settings_ipv6"),
                                                          isOn: userDefaults.IPv6Enabled,
                                                          identifier: "settings.ipv6") { [weak self] on in
        self?.ipv6Switched(on)
    }
    /// KHANDAQ (NET-04): Find contacts on the local network, which needs UDP.
    private(set) lazy var localNetworkRow = AirSettingRow.toggle(title: String(localized: "air_settings_local_network"),
                                                                  isOn: userDefaults.localDiscoveryEnabled,
                                                                  identifier: "settings.local-network") { [weak self] on in
        self?.localNetworkSwitched(on)
    }
    private(set) lazy var restoreRow = AirSettingRow(title: String(localized: "air_settings_restore_network"), opens: false,
                                                      danger: true)
    /// KHANDAQ (X-2): the state of our own node, opening the screen of the network (AirNetworkController).
    private(set) lazy var connectionRow = AirSettingRow(title: String(localized: "air_settings_connection"), icon: "network")
    /// KHANDAQ (redesign v2, C11 `networkPrefs`): the kit's header, the state of our node in the words of the Network
    /// screen's title under the network's tile; it follows the state as Connection does.
    private(set) lazy var stateHero = AirHeroView(top: AirHeroTile(icon: "network"),
                                                  title: AirNetworkReport(state: AirSelfNetwork.state).title, message: nil)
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
    /// The question of Restore default network settings, naming what goes back: a sheet from below, or a test's own.
    var confirmRestore: (UIViewController, UIView, @escaping () -> Void) -> Void = SettingsAdvancedController.askRestore
    /// After a change is kept: the network restarts with it (a test's own instead).
    var onProxySaved: (() -> Void)?
    private var networkObserver: NSObjectProtocol?
    /// KHANDAQ (task 45, NET-08; docs/PARITY-settings.md "Network", row 6): Bootstrap nodes, whose value says whose
    /// nodes the passes take, with the line of none answering under it while it is due (docs/NETWORK.md rule 58); it
    /// opens their screen (AirOwnNodesController).
    private(set) lazy var ownNodesRow = AirSettingRow(title: String(localized: "air_own_nodes_title"))
    /// Where the person's nodes are kept (a test's own instead).
    var ownNodesStore = OwnNodesStore.app
    private lazy var ownNodesWatch = OwnNodesWatch { [weak self] in
        self?.showOwnNodes()
    }
    /// The last read of the line of none answering: the answer of an older one is let go.
    private var ownNodesRead = 0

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

        stateHero.titleLabel.accessibilityIdentifier = "settings.network.state"
        column.addArrangedSubview(stateHero)
        connectionRow.accessibilityIdentifier = "settings.connection"
        connectionRow.addTarget(self, action: #selector(showConnection), for: .touchUpInside)
        addSection(nil, rows: [connectionRow])
        updateConnection()
        networkObserver = NotificationCenter.default.addObserver(forName: AirSelfNetwork.didChange, object: nil,
                                                                 queue: .main) { [weak self] _ in
            self?.updateConnection()
            self?.showOwnNodes()
        }

        udpSwitch.isOn = userDefaults.UDPEnabled
        udpSwitch.onTintColor = KQColor.switchOn
        udpSwitch.accessibilityIdentifier = "settings.udp"
        udpSwitch.accessibilityLabel = String(localized: "settings_udp_enabled")
        udpSwitch.addTarget(self, action: #selector(udpChanged), for: .valueChanged)
        udpRow.setAccessory(udpSwitch)
        addSection(nil, rows: [udpRow, ipv6Row, localNetworkRow])
        showSwitches()

        buildProxy()

        ownNodesRow.accessibilityIdentifier = "settings.own-nodes"
        ownNodesRow.addTarget(self, action: #selector(showOwnNodesScreen), for: .touchUpInside)
        addSection(nil, rows: [ownNodesRow])
        showOwnNodes()

        let connections = AirSettingRow(title: String(localized: "network_connections_title"), icon: "notebook-text")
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
        restoreRow.accessibilityIdentifier = "settings.restore"
        restoreRow.addTarget(self, action: #selector(restoreDefaultsSettings), for: .touchUpInside)
        addSection(nil, rows: [restoreRow])
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        updateConnection()
        showStoredProxy()
        showSwitches()
        ownNodesWatch.start()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        ownNodesWatch.stop()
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

    /// KHANDAQ (NET-06, NET-03, NET-04): the question of Restore default network settings, naming what goes back, as
    /// Android's and the desktop's do, and the restart that applies it.
    static func askRestore(from controller: UIViewController, source: UIView, perform: @escaping () -> Void) {
        let sheet = AirConfirm.sheet(title: String(localized: "air_settings_restore_network_question"),
                                     // IPv6 is a name: its 6 stays 6 in Arabic.
                                     message: String(localizedKeepingDigits: "air_settings_restore_network_note"),
                                     verb: String(localized: "air_settings_restore_network_verb"),
                                     style: .default,
                                     source: source,
                                     perform: perform)
        controller.present(sheet, animated: true, completion: nil)
    }
}

private extension SettingsAdvancedController {
    func updateConnection() {
        let title = AirNetworkReport(state: AirSelfNetwork.state).title
        connectionRow.setValue(title)
        stateHero.titleLabel.text = title
    }

    @objc func showConnection() {
        navigationController?.pushViewController(AirNetworkController(theme: theme), animated: true)
    }

    // MARK: Bootstrap nodes (task 45, NET-08)

    /// Row 6 as the list is now: its value, and the line of none answering while it is due.
    func showOwnNodes() {
        let kept = ownNodesStore.load()
        ownNodesRow.setValue(kept.rowWords)
        ownNodesRead += 1
        let read = ownNodesRead
        let online = AirSelfNetwork.state.isOnline
        kept.noneAnswer(from: OwnNodes.sessionBootstrap, defaults: userDefaults, online: online) { [weak self] due in
            guard let self = self, read == self.ownNodesRead else {
                return
            }
            self.ownNodesRow.setDetail(due ? String(localized: OwnNodes.noneAnswersWordKey) : nil)
        }
    }

    @objc func showOwnNodesScreen() {
        navigationController?.pushViewController(AirOwnNodesController(store: ownNodesStore), animated: true)
    }

    /// Restore default network settings turns Only my nodes off and keeps the list (docs/NETWORK.md rule 54).
    func restoreOwnNodes() {
        var kept = ownNodesStore.load()
        guard kept.onlyMine else {
            return
        }
        kept.onlyMine = false
        ownNodesStore.save(kept)
        showOwnNodes()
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
            // KHANDAQ (NET-02, docs/NETWORK.md rule 50): kept on with an address or a port that cannot work, the proxy
            // holds the network; the fields say why, as they do when such a value is typed.
            if let refusal = OwnProxy.unusable(userDefaults) {
                showRefusal(refusal)
            }
        }
        let shown = on || proxyPending
        for view in proxyPlace where view.isHidden == shown {
            view.isHidden = !shown
        }
        showSwitches()
    }

    // MARK: Use UDP, Use IPv6, the local network (NET-03, NET-04)

    /// The switches as the settings hold them, as the desktop's Network page and Android's show them: Use UDP takes no
    /// taps while the own proxy is on, shows off and says why; the local network needs UDP and shows off without it.
    /// The choices stay for when what they need is back.
    func showSwitches() {
        let throughProxy = OwnProxy.stored(userDefaults) != nil
        let udpTakesTaps = !throughProxy
        udpSwitch.isEnabled = udpTakesTaps
        show(udpSwitch, on: userDefaults.UDPEnabled && udpTakesTaps)
        udpRow.setDetail(throughProxy ? String(localized: "air_settings_udp_proxy") : nil)
        if let ipv6 = ipv6Row.accessorySwitch {
            show(ipv6, on: userDefaults.IPv6Enabled)
        }
        if let localNetwork = localNetworkRow.accessorySwitch {
            let takesTaps = NetworkSwitches.udp(userDefaults.UDPEnabled, throughProxy: throughProxy)
            localNetwork.isEnabled = takesTaps
            show(localNetwork, on: userDefaults.localDiscoveryEnabled && takesTaps)
        }
    }

    /// Only a change moves the knob.
    func show(_ toggle: UISwitch, on: Bool) {
        if toggle.isOn != on {
            toggle.setOn(on, animated: false)
        }
    }

    func ipv6Switched(_ on: Bool) {
        networkSwitched(ipv6Row, on: on) { defaults, on in
            defaults.IPv6Enabled = on
        }
    }

    func localNetworkSwitched(_ on: Bool) {
        networkSwitched(localNetworkRow, on: on) { defaults, on in
            defaults.localDiscoveryEnabled = on
        }
    }

    /// As Use UDP: the switch shows the stored value until the restart is confirmed, then the choice is kept and the
    /// network restarts with it.
    func networkSwitched(_ row: AirSettingRow, on: Bool, keep: @escaping (UserDefaultsManager, Bool) -> Void) {
        showSwitches()
        confirm(self, row) { [weak self] in
            guard let self = self else {
                return
            }
            keep(self.userDefaults, on)
            self.showSwitches()
            self.restartNetwork()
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
            self.restartNetwork()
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

    /// The field that cannot work marked, and why under the fields. `again`: the answer to the person's keeping the
    /// proxy, said again each time (APP-13 i1).
    func showRefusal(_ refusal: OwnProxy.Refusal, again: Bool = false) {
        switch refusal {
            case .badHost:
                hostField.hasError = true
                // Its examples are addresses to type: their digits stay 0 to 9 in Arabic, as IPv6's 6 does.
                proxyNote.showRefusal(String(localizedKeepingDigits: "air_settings_proxy_bad_host"), again: again)
            case .badPort:
                portField.hasError = true
                proxyNote.showRefusal(String(localized: "air_settings_proxy_bad_port"), again: again)
        }
    }

    /// Refuses what cannot work under the fields and keeps nothing; asks, then keeps what can and restarts the network.
    func keepProxy(enabled: Bool) {
        let host = hostField.text.trimmingCharacters(in: .whitespacesAndNewlines)
        let port = portField.text.trimmingCharacters(in: .whitespacesAndNewlines)
        if case .refused(let refusal) = OwnProxy.make(host: host, port: port) {
            showRefusal(refusal, again: true)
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
            self.restartNetwork()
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
            self.restartNetwork()
        }
    }

    func restartNetwork() {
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
            self.showSwitches()
            ToxOptionsRestartScheduler.requestRestart(from: self, delegate: delegate)
        }
        present(sheet, animated: true, completion: nil)
    }

    /// KHANDAQ (task 19C, NET-06): the network settings back to a new profile's. Settings that already are a new
    /// profile's are said to be so in a toast, with no restart; otherwise it asks, and the restart applies them.
    /// KHANDAQ (NET-03, NET-04): Use UDP, Use IPv6 and Find contacts on the local network go back on, and the question
    /// names them, as on Android and the desktop.
    @objc func restoreDefaultsSettings() {
        // KHANDAQ (task 19C, NET-02): the own proxy goes back too; one that was on needs the restart as UDP off does.
        // KHANDAQ (task 45, NET-08): and so does Only my nodes, which goes off while the list stays.
        let onlyMine = ownNodesStore.load().onlyMineInEffect
        guard NetworkSwitches.stored(userDefaults) != .newProfile || userDefaults.ownProxyEnabled || onlyMine else {
            userDefaults.resetNetworkSwitches()
            userDefaults.resetOwnProxy()
            showSwitches()
            AirToast.show(String(localized: "air_settings_network_restored"), in: view)
            return
        }

        confirmRestore(self, restoreRow) { [weak self] in
            guard let self = self else {
                return
            }
            self.userDefaults.resetNetworkSwitches()
            self.userDefaults.resetOwnProxy()
            self.restoreOwnNodes()
            self.proxyPending = false
            self.showStoredProxy()
            self.restartNetwork()
        }
    }
}
