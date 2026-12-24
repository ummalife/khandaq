// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

extension Notification.Name {
    /// KHANDAQ (task 45, NET-08): Bootstrap nodes asks for the restart of the network that applies Only my nodes;
    /// Settings (SettingsTabCoordinator) runs it as it runs the restart of Use UDP, wherever the screen was opened.
    static let khandaqOwnNodesRestart = Notification.Name("KhandaqOwnNodesRestart")
}

extension OwnNodes {
    /// The bootstrap of the session open now, which the person's nodes go to; nil without one.
    static var sessionBootstrap: OCTSubmanagerBootstrap? {
        return ActiveSessionCoordinator.sharedToxManagerForReconnect()?.bootstrap
    }

    /// The restart of the network, asked of Settings (khandaqOwnNodesRestart).
    static func askForRestart() {
        NotificationCenter.default.post(name: .khandaqOwnNodesRestart, object: nil)
    }

    /// An address or a node read left to right in a sentence of any direction, as Android's LRI and PDI do.
    static func leftToRight(_ text: String) -> String {
        return "\u{2066}" + text + "\u{2069}"
    }
}

extension OwnNodesKept {
    /// The value of row 6 in the words of the interface (docs/NETWORK.md rule 58).
    var rowWords: String {
        return String(localized: row.wordKey)
    }

    /// Whether the line of none answering stands now (rule 58): Only my nodes on, our node offline and every node
    /// silent. `completion` runs on the main queue, at once with false while it cannot stand.
    func noneAnswer(from bootstrap: OCTSubmanagerBootstrap?, defaults: UserDefaultsManager, online: Bool,
                    completion: @escaping (Bool) -> Void) {
        guard onlyMineInEffect, !online, let bootstrap = bootstrap else {
            completion(false)
            return
        }
        collectStates(from: bootstrap, defaults: defaults) { states in
            completion(states.map { OwnNodes.noneAnswers(onlyMine: true, online: online, states: $0) } ?? false)
        }
    }
}

/// KHANDAQ (task 45, docs/NETWORK.md rule 58): what a screen says of the person's nodes, read again while it is in
/// front, at once and then every few seconds as the passes come and go; nothing while it is away.
final class OwnNodesWatch {
    static let interval: TimeInterval = 5

    private let read: () -> Void
    private var timer: Timer?

    init(read: @escaping () -> Void) {
        self.read = read
    }

    deinit {
        timer?.invalidate()
    }

    func start() {
        stop()
        read()
        timer = Timer.scheduledTimer(withTimeInterval: OwnNodesWatch.interval, repeats: true) { [weak self] _ in
            self?.read()
        }
    }

    func stop() {
        timer?.invalidate()
        timer = nil
    }
}

/**
 KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 53 to 58; docs/PARITY-settings.md "Network", row 6): Bootstrap nodes,
 as Android's: the note; Only my nodes with its line under it, while the list holds a node; the nodes, each with its
 state under it, and Add a node under them, which waits with the words of the limit under it while the list holds 8. A
 node opens its sheet (AirOwnNodeController). A change of the list goes to objcTox for its next pass. Only my nodes
 applies with a restart of the network after the question of Use UDP, and so does the delete of the last node, which
 turns it off after its own question.
 */
final class AirOwnNodesController: AirScrollController {
    private let store: OwnNodesStore
    private let defaults = UserDefaultsManager()
    private let bootstrap: () -> OCTSubmanagerBootstrap?
    /// The question before the restart, Use UDP's (SettingsAdvancedController.askRestart), or a test's own.
    var confirm: (UIViewController, UIView, @escaping () -> Void) -> Void = SettingsAdvancedController.askRestart
    /// The restart of the network that applies Only my nodes (OwnNodes.askForRestart), or a test's own.
    var restart: () -> Void = OwnNodes.askForRestart
    /// Takes VoiceOver to a row once the list is in front again; the tests write it down instead.
    var focusVoiceOver: (UIView) -> Void = { row in
        UIAccessibilityPostNotification(UIAccessibilityLayoutChangedNotification, row)
    }
    private(set) var kept: OwnNodesKept
    /// The state of each node as last read; nil before a read, or while objcTox holds another list.
    private(set) var states: [OwnNodeState]?

    /// Only my nodes, with its line for VoiceOver's hint. The line of iOS says no time, as its Use UDP: the question
    /// before the restart says it, and the network starts again at once (Android's applies at the next start).
    private(set) lazy var onlyMineRow: AirSettingRow = {
        let line = String(localized: "air_own_nodes_only_mine_detail")
        return AirSettingRow.toggle(title: String(localized: "air_own_nodes_only_mine"),
                                    isOn: self.kept.onlyMineInEffect,
                                    identifier: "settings.own-nodes.only-mine",
                                    hint: line) { [weak self] on in
            self?.onlyMineSwitched(on)
        }
    }()
    /// Add a node, made again with the card that holds it.
    private(set) var addRow: AirSettingRow?
    private(set) var nodeRows: [AirSettingRow] = []
    /// The words of the limit under the card while the list holds 8; nil under a list with room.
    private(set) weak var fullLine: UILabel?
    private(set) var onlyMineSection: UIStackView?
    private var nodesSection: UIStackView?
    /// Where VoiceOver goes once the screen is in front again after a change of the list, whose rows are made anew: the
    /// node added or changed, or Add a node after a delete.
    private(set) weak var focusAfterChange: UIView?
    private lazy var watch = OwnNodesWatch { [weak self] in
        self?.readStates()
    }

    /// `store` keeps the list; `bootstrap` is objcTox's of the session open now, which takes it.
    init(store: OwnNodesStore = .app,
         bootstrap: @escaping () -> OCTSubmanagerBootstrap? = { OwnNodes.sessionBootstrap }) {
        self.store = store
        self.bootstrap = bootstrap
        kept = store.load()
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "air_own_nodes_title")
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "settings.own-nodes.screen"

        column.addArrangedSubview(AirKit.note(String(localized: "air_own_nodes_note")))
        onlyMineSection = addSection(nil, rows: [onlyMineRow],
                                     note: String(localized: "air_own_nodes_only_mine_detail"))
        showList()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        watch.start()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        if let row = focusAfterChange {
            focusAfterChange = nil
            focusVoiceOver(row)
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        watch.stop()
    }

    // MARK: The list

    /// The rows as the list is now: Only my nodes while it holds a node, a row for each node, Add a node last.
    private func showList() {
        onlyMineSection?.isHidden = kept.nodes.isEmpty
        if let toggle = onlyMineRow.accessorySwitch, toggle.isOn != kept.onlyMineInEffect {
            toggle.setOn(kept.onlyMineInEffect, animated: false)
        }

        if let section = nodesSection {
            column.removeArrangedSubview(section)
            section.removeFromSuperview()
        }
        nodeRows = kept.nodes.enumerated().map { index, node in
            let row = AirSettingRow(title: OwnNodes.leftToRight(node.title))
            row.accessibilityIdentifier = "settings.own-nodes.node.\(index)"
            row.addTarget(self, action: #selector(nodeTapped(_:)), for: .touchUpInside)
            return row
        }
        let full = kept.nodes.count >= OwnNodes.maxNodes
        let add = AirSettingRow(title: String(localized: "air_own_nodes_add"), icon: "plus")
        add.accessibilityIdentifier = "settings.own-nodes.add"
        add.addTarget(self, action: #selector(addTapped), for: .touchUpInside)
        if full {
            // It waits, and says so: the row sets its traits by hand, so UIKit adds no "dimmed" itself.
            add.isEnabled = false
            add.titleLabel.textColor = KQColor.ink3
            add.iconView?.tintColor = KQColor.ink3
            add.accessibilityTraits = UIAccessibilityTraitButton | UIAccessibilityTraitNotEnabled
            add.accessibilityHint = OwnNodeRefusal.full.words
        }
        addRow = add
        // The last section of the column: a new one stands where the old one stood.
        let section = addSection(nil, rows: nodeRows + [add], note: full ? OwnNodeRefusal.full.words : nil)
        let line = full ? section.arrangedSubviews.last as? UILabel : nil
        line?.accessibilityIdentifier = "settings.own-nodes.full"
        fullLine = line
        nodesSection = section
        showStates()
    }

    /// The state under each node, as last read.
    private func showStates() {
        for (index, row) in nodeRows.enumerated() {
            let state = states.flatMap { index < $0.count ? $0[index] : nil }
            row.setDetail(state?.words)
        }
    }

    private func readStates() {
        guard !kept.nodes.isEmpty, let bootstrap = bootstrap() else {
            states = nil
            showStates()
            return
        }
        let asked = kept
        asked.collectStates(from: bootstrap, defaults: defaults) { [weak self] states in
            // A change of the list on the way: the next read is of the new one.
            guard let self = self, self.kept == asked else {
                return
            }
            self.states = states
            self.showStates()
        }
    }

    /// Keeps `next`, gives objcTox its nodes for the next pass and shows them; `editing` is the node whose sheet kept
    /// it. The end of Only my nodes that the delete of the last node brings restarts the network without another
    /// question: its own said so.
    func keep(_ next: OwnNodesKept, editing: Int? = nil) {
        let restarts = kept.onlyMineInEffect && !next.onlyMineInEffect
        let sameCount = next.nodes.count == kept.nodes.count
        let changed = AirOwnNodesController.changedIndex(from: kept.nodes, to: next.nodes)
            ?? (sameCount ? editing : nil)
        kept = next
        states = nil
        store.save(next)
        if let bootstrap = bootstrap() {
            next.hand(to: bootstrap)
        }
        showList()
        focusAfterChange = changed.flatMap { nodeRows.indices.contains($0) ? nodeRows[$0] : nil } ?? addRow
        readStates()
        if restarts {
            restart()
        }
    }

    /// The node a change added or changed: the last one added, the first one that differs; nil after a delete.
    static func changedIndex(from old: [OwnNode], to new: [OwnNode]) -> Int? {
        if new.count > old.count {
            return new.count - 1
        }
        guard new.count == old.count else {
            return nil
        }
        return zip(old, new).enumerated().first { $0.element.0 != $0.element.1 }?.offset
    }

    // MARK: Actions

    /// As Use UDP: the switch shows what is kept until the question of the restart is answered; then Only my nodes is
    /// kept and the network restarts with it.
    private func onlyMineSwitched(_ on: Bool) {
        onlyMineRow.accessorySwitch?.setOn(kept.onlyMineInEffect, animated: false)
        guard on != kept.onlyMineInEffect else {
            return
        }
        confirm(self, onlyMineRow) { [weak self] in
            guard let self = self else {
                return
            }
            self.kept.onlyMine = on
            self.store.save(self.kept)
            self.showList()
            self.restart()
        }
    }

    @objc private func addTapped() {
        guard kept.nodes.count < OwnNodes.maxNodes else {
            return
        }
        open(nil)
    }

    @objc private func nodeTapped(_ row: AirSettingRow) {
        guard let index = nodeRows.firstIndex(where: { $0 === row }) else {
            return
        }
        open(index)
    }

    /// The sheet of a node of the list, or of a new one with `index` nil.
    func open(_ index: Int?) {
        let sheet = AirOwnNodeController(kept: kept, index: index, ownProxy: defaults.ownProxyEnabled)
        sheet.onKeep = { [weak self] next in
            guard let self = self else {
                return
            }
            self.navigationController?.popToViewController(self, animated: true)
            self.keep(next, editing: index)
        }
        navigationController?.pushViewController(sheet, animated: true)
    }
}

/**
 KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 53): the sheet of a node, a new one's (titled Add a node) or one of the
 list's (titled by its address and port), as Android's: Address, Port, Public key and TCP port, each under its label and
 written left to right in every language; the words of a refusal under each field at fault, the first such field taken
 to, where VoiceOver reads them with it; Save on the bar above the keyboard, with the words of a node already in the
 list under it; for a node of the list, Delete, after its question, which says so when the last node takes Only my
 nodes with it.
 */
final class AirOwnNodeController: AirStepController {
    /// The list with the change: the node added, changed or deleted.
    var onKeep: ((OwnNodesKept) -> Void)?
    /// The question of Delete, from below at `source` (a test's own instead).
    var ask: (_ question: String, _ source: UIView, _ perform: @escaping () -> Void) -> Void

    private let kept: OwnNodesKept
    private let index: Int?
    private let ownProxy: Bool

    let addressField = AirLineField(placeholder: String(localizedKeepingDigits: "air_own_nodes_address_hint"),
                                    secret: false)
    let portField = AirLineField(placeholder: "", secret: false)
    let keyField = AirLineField(placeholder: String(localizedKeepingDigits: "air_own_nodes_key_hint"), secret: false)
    let tcpPortField = AirLineField(placeholder: String(localized: "air_own_nodes_tcp_port_hint"), secret: false)
    let addressNote = AirFieldNote(hint: nil)
    let portNote = AirFieldNote(hint: nil)
    let keyNote = AirFieldNote(hint: nil)
    let tcpPortNote = AirFieldNote(hint: nil)
    private(set) lazy var deleteRow = AirSettingRow(title: String(localized: "alert_delete"), opens: false,
                                                    danger: true, icon: "trash-2")

    /// `index`: the node of `kept` the sheet is for; nil for a new one. `ownProxy`: the own proxy is on, and a name is
    /// refused (rule 53).
    init(kept: OwnNodesKept, index: Int?, ownProxy: Bool) {
        let node = index.flatMap { kept.nodes.indices.contains($0) ? kept.nodes[$0] : nil }
        self.kept = kept
        self.index = node == nil ? nil : index
        self.ownProxy = ownProxy
        ask = { _, _, _ in }
        super.init(title: node.map { OwnNodes.leftToRight($0.title) } ?? String(localized: "air_own_nodes_add"),
                   body: nil,
                   mainTitle: String(localized: "message_edit_save"))
        ask = { [weak self] question, source, perform in
            let sheet = AirConfirm.sheet(title: question, message: nil, verb: String(localized: "alert_delete"),
                                         style: .destructive, source: source, perform: perform)
            self?.present(sheet, animated: true, completion: nil)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "settings.own-node.screen"
        setHeroTop(AirHeroTile.small(icon: "network"))

        let fields: [(AirLineField, String, String)] = [
            (addressField, String(localized: "air_own_nodes_address"), "settings.own-node.address"),
            (portField, String(localized: "air_own_nodes_port"), "settings.own-node.port"),
            (keyField, String(localized: "air_own_nodes_key"), "settings.own-node.key"),
            (tcpPortField, String(localized: "air_own_nodes_tcp_port"), "settings.own-node.tcp-port"),
        ]
        for (field, label, identifier) in fields {
            // Named by its label, which VoiceOver then does not read twice (AirLabelledField).
            field.field.accessibilityLabel = label
            field.field.accessibilityIdentifier = identifier
            field.field.autocorrectionType = .no
            field.field.spellCheckingType = .no
            field.field.smartDashesType = .no
            field.field.smartQuotesType = .no
            field.field.smartInsertDeleteType = .no
            // An address, a port and a key are written left to right in every language, as on Android.
            field.field.semanticContentAttribute = .forceLeftToRight
            field.field.textAlignment = .left
            let note = self.note(of: field)
            // KHANDAQ (APP-13 i1, docs/SPOKEN.md section 5): a refusal goes to its field's hint and VoiceOver's focus
            // to the first field refused (show), which reads it: the note says nothing, or the words would be heard
            // twice.
            note.speaks = false
            field.onChange = { [weak self, weak field, weak note] in
                field?.hasError = false
                field?.field.accessibilityHint = nil
                note?.clear()
                self?.setWaiting(nil)
            }
            column.addArrangedSubview(AirKit.column([AirLabelledField(label: label, field: field), note],
                                                    spacing: KQSpace.x6))
        }
        addressField.field.keyboardType = .URL
        addressField.field.autocapitalizationType = .none
        // The digits 0 to 9 alone, which the rules take, as Android's number fields type them; a number pad of
        // another script would type digits the port refuses.
        portField.field.keyboardType = .asciiCapableNumberPad
        keyField.field.keyboardType = .asciiCapable
        keyField.field.autocapitalizationType = .allCharacters
        keyField.field.font = KQFont.font(.monoEntry)
        tcpPortField.field.keyboardType = .asciiCapableNumberPad
        for (field, next) in [(addressField, portField), (keyField, tcpPortField)] {
            field.field.returnKeyType = .next
            field.onReturn = { [weak next] in
                _ = next?.field.becomeFirstResponder()
            }
        }

        if let index = index {
            let node = kept.nodes[index]
            addressField.text = node.address
            portField.text = String(node.port)
            keyField.text = node.key
            tcpPortField.text = node.tcpPort == 0 ? "" : String(node.tcpPort)
            deleteRow.accessibilityIdentifier = "settings.own-node.delete"
            deleteRow.addTarget(self, action: #selector(deleteTapped), for: .touchUpInside)
            addSection(nil, rows: [deleteRow])
        }
    }

    // KHANDAQ (redesign v2, W1): no keyboard by itself; a tap on a field brings it.

    private func note(of field: AirLineField) -> AirFieldNote {
        if field === portField {
            return portNote
        }
        if field === keyField {
            return keyNote
        }
        if field === tcpPortField {
            return tcpPortNote
        }
        return addressNote
    }

    private func field(of refusal: OwnNodeRefusal) -> AirLineField? {
        switch refusal {
            case .address, .addressName:
                return addressField
            case .port:
                return portField
            case .key:
                return keyField
            case .tcpPort:
                return tcpPortField
            case .same, .full:
                return nil
        }
    }

    /// Rule 53: the words of each refusal under its field, the field marked and its words its hint, and the first such
    /// field taken to, where VoiceOver reads them with it; a node the list refuses whole is said under Save.
    func show(_ refusals: [OwnNodeRefusal]) {
        var first: AirLineField?
        for refusal in refusals {
            guard let field = self.field(of: refusal) else {
                setWaiting(refusal.words)
                // KHANDAQ (APP-13 i12, docs/SPOKEN.md section 5): after what VoiceOver says of the tap on Save, where
                // it was said over it.
                AirStepController.post(UIAccessibilityAnnouncementNotification,
                                       TheirVideosAskedFor.queued(refusal.words))
                continue
            }
            field.hasError = true
            field.field.accessibilityHint = refusal.words
            note(of: field).showRefusal(refusal.words)
            first = first ?? field
        }
        if let field = first {
            _ = field.field.becomeFirstResponder()
            AirStepController.post(UIAccessibilityLayoutChangedNotification, field.field)
        }
    }

    override func mainTapped() {
        let input = OwnNodes.node(address: addressField.text, port: portField.text, key: keyField.text,
                                  tcpPort: tcpPortField.text, ownProxy: ownProxy)
        switch input {
            case .refused(let refusals):
                show(refusals)
            case .node(let node):
                switch OwnNodes.put(node, in: kept.nodes, replacing: index) {
                    case .refused(let refusal):
                        show([refusal])
                    case .list(let list):
                        view.endEditing(true)
                        onKeep?(OwnNodesKept(nodes: list, onlyMine: kept.onlyMine))
                }
        }
    }

    @objc private func deleteTapped() {
        guard let index = index else {
            return
        }
        view.endEditing(true)
        let deleted = OwnNodes.delete(at: index, from: kept.nodes, onlyMine: kept.onlyMineInEffect)
        ask(String(localized: deleted.asks.wordKey), deleteRow) { [weak self] in
            self?.onKeep?(OwnNodesKept(nodes: deleted.list, onlyMine: deleted.onlyMine))
        }
    }
}
