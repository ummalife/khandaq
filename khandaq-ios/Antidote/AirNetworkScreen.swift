// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

// The state of our own node in words (redesign stage 3, E4), opened from the quiet line under the name
// on the Air screen: what the state means for messages, whether the phone has internet and how the
// link goes, and a way to connect again. No addresses and no probe codes; the technical log is one
// row further, for support, and beside it "Copy diagnostics" (RU wave 1, C10).

/// What the Network screen says for one state of our node.
struct AirNetworkReport: Equatable {
    let title: String
    let meaning: String
    let internet: String
    let link: String
    /// Messages leave at once: the dot is the live colour.
    let isLive: Bool
    /// "Connect again" helps only while the phone has internet and the node has not found the network.
    let offersReconnect: Bool
    /// Red only when there is no network at all, as the line on the Air screen.
    let isAlarm: Bool

    init(state: AirNetworkState) {
        switch state {
            case .direct:
                title = String(localized: "air_network_title_direct")
                meaning = String(localized: "air_network_meaning_direct")
                link = String(localized: "air_network_link_direct")
            case .relay:
                title = String(localized: "air_network_title_relay")
                meaning = String(localized: "air_network_meaning_relay")
                link = String(localized: "air_network_link_relay")
            case .connecting:
                title = String(localized: "air_network_title_connecting")
                meaning = String(localized: "air_network_meaning_connecting")
                link = String(localized: "air_network_link_none")
            case .restricted:
                // KHANDAQ (RU wave 1, C5): the one hint of the episode, for as long as it lasts.
                title = String(localized: "air_network_title_restricted")
                meaning = String(localized: "air_network_meaning_restricted")
                link = String(localized: "air_network_link_none")
            case .offline:
                title = String(localized: "air_network_title_offline")
                meaning = String(localized: "air_network_meaning_offline")
                link = String(localized: "air_network_link_none")
        }
        internet = String(localized: state == .offline ? "air_network_internet_no" : "air_network_internet_yes")
        isLive = state == .direct || state == .relay
        // On a restricted network "Connect again" also brings the passes back to full speed.
        offersReconnect = state == .connecting || state == .restricted
        isAlarm = state == .offline
    }
}

/// Settings-like screen of the node's state; it follows the state while it is open.
///
/// KHANDAQ (redesign v2, C11 `networkPrefs`, the state screen): the kit's header, as Settings > Network draws it: the
/// network's tile, its glyph in the colour of the state (live, quiet, or red without a network), over the state's
/// title (red without a network) and what it means.
final class AirNetworkController: AirScrollController {
    private let theme: Theme
    private let stateProvider: () -> AirNetworkState
    private let reconnect: () -> Void
    private let collectDiagnostics: (@escaping (String) -> Void) -> Void
    private let copyText: (String) -> Void

    private let stateTile = AirHeroTile(icon: "network")
    private var hero: AirHeroView!
    private var titleLabel: UILabel {
        return hero.titleLabel
    }
    private var meaningLabel: UILabel {
        return hero.messageLabel
    }
    private let internetRow = AirSettingRow(title: String(localized: "air_network_internet"), opens: false)
    private let linkRow = AirSettingRow(title: String(localized: "air_network_link"), opens: false)
    private let reconnectButton = AirButton(style: .normal, title: String(localized: "air_network_reconnect"))
    private var reconnectSection: UIStackView?
    private var observer: NSObjectProtocol?
    private(set) var report: AirNetworkReport?
    /// KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 58): Bootstrap nodes while the person's list holds a node, as on
    /// Android: the value of its row in Settings, the line of none answering under it while it is due; it opens their
    /// screen (AirOwnNodesController).
    private(set) lazy var ownNodesRow = AirSettingRow(title: String(localized: "air_own_nodes_title"))
    private let ownNodesStore: OwnNodesStore
    private lazy var ownNodesWatch = OwnNodesWatch { [weak self] in
        self?.showOwnNodes()
    }
    /// The last read of the line of none answering: the answer of an older one is let go.
    private var ownNodesRead = 0

    /// `state` reads our node now; `reconnect` asks for a reconnect at once; `diagnostics` reads the text of "Copy
    /// diagnostics" and hands it on; `copy` puts a text on this phone's clipboard; `ownNodes` keeps the person's
    /// bootstrap nodes.
    init(theme: Theme,
         state: @escaping () -> AirNetworkState = { AirSelfNetwork.state },
         reconnect: @escaping () -> Void = { ReconnectBackoffCoordinator.shared.scheduleReconnect(reason: .manual, urgent: true) },
         diagnostics: @escaping (@escaping (String) -> Void) -> Void = NetworkDiagnosticsReport.collect,
         copy: @escaping (String) -> Void = { AppPasteboard.current.string = $0 },
         ownNodes: OwnNodesStore = .app) {
        self.theme = theme
        self.stateProvider = state
        self.reconnect = reconnect
        self.collectDiagnostics = diagnostics
        self.copyText = copy
        self.ownNodesStore = ownNodes
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "air_settings_network")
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
        view.accessibilityIdentifier = "air.network.screen"

        let first = AirNetworkReport(state: stateProvider())
        hero = AirHeroView(top: stateTile, title: first.title, message: first.meaning)
        stateTile.accessibilityIdentifier = "air.network.tile"
        titleLabel.accessibilityIdentifier = "air.network.title"
        meaningLabel.accessibilityIdentifier = "air.network.meaning"
        column.addArrangedSubview(hero)

        internetRow.accessibilityIdentifier = "air.network.internet"
        linkRow.accessibilityIdentifier = "air.network.link"
        ownNodesRow.accessibilityIdentifier = "air.network.own-nodes"
        ownNodesRow.addTarget(self, action: #selector(showOwnNodesScreen), for: .touchUpInside)
        addSection(nil, rows: [internetRow, linkRow, ownNodesRow])
        showOwnNodes()

        reconnectButton.accessibilityIdentifier = "air.network.reconnect"
        reconnectButton.addTarget(self, action: #selector(reconnectTapped), for: .touchUpInside)
        // The whole section goes while the button does not help, so no gap is left in its place.
        reconnectSection = addSection(nil, views: [reconnectButton])

        let log = AirSettingRow(title: String(localized: "air_network_log"))
        log.accessibilityIdentifier = "air.network.log"
        log.addTarget(self, action: #selector(showLog), for: .touchUpInside)
        let copyDiagnostics = AirSettingRow(title: String(localized: "air_network_copy_diagnostics"), opens: false)
        copyDiagnostics.accessibilityIdentifier = "air.network.copy-diagnostics"
        copyDiagnostics.addTarget(self, action: #selector(copyDiagnosticsTapped), for: .touchUpInside)
        addSection(nil, rows: [log, copyDiagnostics], note: String(localized: "air_network_log_note"))

        observer = NotificationCenter.default.addObserver(forName: AirSelfNetwork.didChange, object: nil, queue: .main) { [weak self] _ in
            self?.refresh(animated: true)
            self?.showOwnNodes()
        }
        refresh(animated: false)
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        ownNodesWatch.start()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        ownNodesWatch.stop()
    }

    /// The row of Bootstrap nodes as the list is now, and the line of none answering while it is due.
    func showOwnNodes() {
        let kept = ownNodesStore.load()
        ownNodesRow.isHidden = kept.nodes.isEmpty
        ownNodesRow.setValue(kept.rowWords)
        ownNodesRead += 1
        let read = ownNodesRead
        let online = stateProvider().isOnline
        let defaults = UserDefaultsManager()
        kept.noneAnswer(from: OwnNodes.sessionBootstrap, defaults: defaults, online: online) { [weak self] due in
            guard let self = self, read == self.ownNodesRead else {
                return
            }
            self.ownNodesRow.setDetail(due ? String(localized: OwnNodes.noneAnswersWordKey) : nil)
        }
    }

    @objc private func showOwnNodesScreen() {
        navigationController?.pushViewController(AirOwnNodesController(store: ownNodesStore), animated: true)
    }

    /// Shows the state now; a change cross-fades the words while the tile stays where it is.
    func refresh(animated: Bool) {
        let next = AirNetworkReport(state: stateProvider())
        guard next != report else {
            return
        }
        report = next
        let apply = {
            self.titleLabel.text = next.title
            self.titleLabel.textColor = next.isAlarm ? KQColor.danger : KQColor.ink
            self.meaningLabel.text = next.meaning
            self.internetRow.setValue(next.internet)
            self.linkRow.setValue(next.link)
            self.reconnectSection?.isHidden = !next.offersReconnect
        }
        stateTile.iconView.tintColor = next.isAlarm ? KQColor.danger : (next.isLive ? KQColor.live : KQColor.ink3)
        if animated && view.window != nil {
            UIView.transition(with: view, duration: KQMotion.duration(KQMotion.state), options: .transitionCrossDissolve, animations: apply, completion: nil)
        }
        else {
            apply()
        }
    }

    @objc private func reconnectTapped() {
        reconnect()
        _ = AirToast.show(String(localized: "air_network_reconnect_toast"), in: view)
    }

    @objc private func showLog() {
        navigationController?.pushViewController(NetworkDiagnosticsDetailController(theme: theme), animated: true)
    }

    /// KHANDAQ (RU wave 1, C10): the diagnostics go to this phone's clipboard and nowhere else. They are copied even
    /// when the screen was closed while toxcore was read; the toast needs the screen.
    @objc private func copyDiagnosticsTapped() {
        let copy = copyText
        collectDiagnostics { [weak self] text in
            copy(text)
            guard let view = self?.viewIfLoaded, view.window != nil else {
                return
            }
            _ = AirToast.show(String(localized: "air_network_diagnostics_copied"), in: view)
        }
    }
}
