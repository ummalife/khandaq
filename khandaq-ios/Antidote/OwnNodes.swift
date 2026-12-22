// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 53): what the address of a node of the person's own is.
enum OwnNodeKind: String {
    case ipv4
    case ipv6
    case name
}

/// KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 53): a bootstrap node of the person's own, as it is kept: the
/// address in its short form (an IPv6 address by RFC 5952, a name in lower case), the port for UDP, the key in upper
/// case and the port of its relay.
struct OwnNode: Equatable {
    let address: String
    let kind: OwnNodeKind
    let port: Int
    let key: String
    /// The port of its relay; 0: the same as `port`.
    let tcpPort: Int

    /// The port its relay is asked on.
    var relayPort: Int {
        return tcpPort == 0 ? port : tcpPort
    }

    /// Its address and port as they are typed, an IPv6 address in square brackets: the title of its row.
    var title: String {
        return (kind == .ipv6 ? "[\(address)]" : address) + ":\(port)"
    }

    /// One node with `other`: the same address, port and key, whatever the port of the relay (rule 53).
    func isSame(as other: OwnNode) -> Bool {
        return address == other.address && port == other.port && key == other.key
    }
}

/// KHANDAQ (task 45, docs/NETWORK.md rule 53): why the fields make no node, or the list takes none; the codes of the
/// vectors (tools/own-nodes/own_nodes_vectors.json, "refused").
enum OwnNodeRefusal: String {
    case address
    case addressName
    case port
    case key
    case tcpPort
    case same
    case full

    /// The key of its words (tools/settings/settings_words.json, network.own_nodes.refusal.*): the TCP port has the
    /// words of the port.
    var wordKey: String {
        switch self {
            case .address:
                return "air_own_nodes_bad_address"
            case .addressName:
                return "air_own_nodes_address_name"
            case .port, .tcpPort:
                return "air_own_nodes_bad_port"
            case .key:
                return "air_own_nodes_bad_key"
            case .same:
                return "air_own_nodes_same"
            case .full:
                return "air_own_nodes_full"
        }
    }

    /// Its words. The examples of an address and the digits of a key are typed as they stand: their digits stay 0 to 9
    /// in every language.
    var words: String {
        switch self {
            case .address, .key:
                return String(localizedKeepingDigits: wordKey)
            case .addressName, .port, .tcpPort, .same, .full:
                return String(localized: wordKey)
        }
    }
}

/// KHANDAQ (task 45, docs/NETWORK.md rule 53): the four fields as typed make a node, or the refusals of the fields at
/// fault, in the order of the fields.
enum OwnNodeInput: Equatable {
    case node(OwnNode)
    case refused([OwnNodeRefusal])
}

/// KHANDAQ (task 45, docs/NETWORK.md rule 53): the list with a node put in it, or why it takes none.
enum OwnNodesPut: Equatable {
    case list([OwnNode])
    case refused(OwnNodeRefusal)
}

/// KHANDAQ (task 45, docs/NETWORK.md rules 57 and 58): what the lookups of a node's address came to.
enum OwnNodeLookup: String {
    /// An IP address, or a name whose last lookup found an address.
    case found
    /// A name no lookup of which found anything yet.
    case pending
    /// A name whose last lookup found nothing.
    case notFound
}

/// KHANDAQ (task 45, docs/NETWORK.md rule 58): the state under a node; the codes of the vectors.
enum OwnNodeState: String {
    case connected
    case trying
    case noAnswer
    case nameNotFound
    case usedForUdp
    case ipv6Off
    case nameThroughProxy

    /// The key of its words (network.own_nodes.state.*).
    var wordKey: String {
        switch self {
            case .connected:
                return "air_own_nodes_state_connected"
            case .trying:
                return "air_own_nodes_state_trying"
            case .noAnswer:
                return "air_own_nodes_state_no_answer"
            case .nameNotFound:
                return "air_own_nodes_state_name_not_found"
            case .usedForUdp:
                return "air_own_nodes_state_udp"
            case .ipv6Off:
                return "air_own_nodes_state_ipv6_off"
            case .nameThroughProxy:
                return "air_own_nodes_state_name_proxy"
        }
    }

    /// Its words; IPv6 is a name, its 6 stays 6 in every language.
    var words: String {
        return self == .ipv6Off ? String(localizedKeepingDigits: wordKey) : String(localized: wordKey)
    }

    /// A state in which the node lets our node into nothing (rule 58, the line of none answering).
    var isSilent: Bool {
        switch self {
            case .noAnswer, .nameNotFound, .ipv6Off, .nameThroughProxy:
                return true
            case .connected, .trying, .usedForUdp:
                return false
        }
    }
}

/// KHANDAQ (task 45, docs/NETWORK.md rule 56): what a pass takes of a node.
enum OwnNodeUse: Equatable {
    /// `tox_bootstrap`, UDP from toxcore while `udp`, a relay on its TCP port while `relay`.
    case used(udp: Bool, relay: Bool)
    /// No pass takes it; the state says why.
    case notUsed(OwnNodeState)
}

/// KHANDAQ (task 45, docs/NETWORK.md rule 58): the value of row 6 of Settings > Network.
enum OwnNodesRow: String {
    case builtIn
    case yoursFirst
    case yoursOnly

    /// The key of its words (network.own_nodes.value.*).
    var wordKey: String {
        switch self {
            case .builtIn:
                return "air_own_nodes_value_built_in"
            case .yoursFirst:
                return "air_own_nodes_value_yours_first"
            case .yoursOnly:
                return "air_own_nodes_value_yours_only"
        }
    }
}

/// KHANDAQ (task 45, docs/NETWORK.md rule 54): the question of Delete.
enum OwnNodesQuestion: String {
    case delete
    case deleteLast

    /// The key of its words (network.own_nodes.delete.question, network.own_nodes.delete_last.question).
    var wordKey: String {
        switch self {
            case .delete:
                return "air_own_nodes_delete_question"
            case .deleteLast:
                return "air_own_nodes_delete_last_question"
        }
    }
}

/**
 KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 53 to 58): the rules of the bootstrap nodes a person gives in
 Settings > Network, row 6, as tools/own-nodes/build_own_nodes_vectors.py, the reference, makes them and Android's
 OwnBootstrapNodes keeps them: the four fields of a node, the list of 8, what a pass takes of a node, its state, the
 value of the row and the line of none answering. Every field is read by Unicode scalars, as the reference reads code
 points; an address is ASCII. objcTox makes the passes and cuts the save (OwnNodesKept.hand(to:),
 OCTManagerConfiguration ownNodesOnly).
 */
enum OwnNodes {
    static let maxNodes = 8
    /// The key of the line of none answering (network.own_nodes.none_answers).
    static let noneAnswersWordKey = "air_own_nodes_none_answers"

    // MARK: The fields (rule 53)

    /// The text without spaces, tabs and line ends around it, the only ones every platform drops alike.
    static func trim(_ text: String) -> String {
        let scalars = Array(text.unicodeScalars)
        var start = 0
        var end = scalars.count
        while start < end && isTrimmed(scalars[start]) {
            start += 1
        }
        while end > start && isTrimmed(scalars[end - 1]) {
            end -= 1
        }
        return string(scalars[start..<end])
    }

    /// The kind of an address and the address as it is kept; nil for one that is no address of a node.
    static func address(of text: String) -> (kind: OwnNodeKind, address: String)? {
        let trimmed = trim(text)
        let scalars = Array(trimmed.unicodeScalars)
        guard !scalars.isEmpty, scalars.count <= 255, scalars.allSatisfy({ $0.isASCII }) else {
            return nil
        }
        if scalars.first == "[" && scalars.last == "]" {
            return ipv6(string(scalars[1..<(scalars.count - 1)]))
        }
        if scalars.contains(":") {
            return ipv6(trimmed)
        }
        if scalars.allSatisfy({ isDigit($0) || $0 == "." }) {
            return ipv4(trimmed)
        }
        return name(trimmed)
    }

    /// A port from 1 to 65535 in 5 digits at most; nil for anything else.
    static func port(of text: String) -> Int? {
        let trimmed = trim(text)
        let scalars = Array(trimmed.unicodeScalars)
        guard (1...5).contains(scalars.count), scalars.allSatisfy(isDigit), let value = Int(trimmed),
              (1...65535).contains(value) else {
            return nil
        }
        return value
    }

    /// The key in upper case: 64 hexadecimal digits, the spaces, tabs, line ends, colons and hyphens among them
    /// dropped.
    static func key(of text: String) -> String? {
        var kept: [Unicode.Scalar] = []
        for scalar in text.unicodeScalars where !isKeySeparator(scalar) {
            kept.append(scalar)
        }
        guard kept.count == 64, kept.allSatisfy(isHexDigit) else {
            return nil
        }
        return string(kept[...]).uppercased()
    }

    /// The four fields as typed make a node, or each field at fault says so; a name is refused while the own proxy is
    /// on. "address:port" or "[IPv6]:port" typed as the address while the port is empty fills both.
    static func node(address: String, port: String, key: String, tcpPort: String, ownProxy: Bool) -> OwnNodeInput {
        var addressText = address
        var portText = port
        if trim(port).isEmpty, let split = addressAndPort(trim(address)) {
            addressText = split.address
            portText = split.port
        }
        var refused: [OwnNodeRefusal] = []
        let found = OwnNodes.address(of: addressText)
        if found == nil {
            refused.append(.address)
        }
        else if found?.kind == .name && ownProxy {
            refused.append(.addressName)
        }
        let udpPort = OwnNodes.port(of: portText)
        if udpPort == nil {
            refused.append(.port)
        }
        let publicKey = OwnNodes.key(of: key)
        if publicKey == nil {
            refused.append(.key)
        }
        let relayPort: Int? = trim(tcpPort).isEmpty ? 0 : OwnNodes.port(of: tcpPort)
        if relayPort == nil {
            refused.append(.tcpPort)
        }
        guard refused.isEmpty, let kept = found, let udp = udpPort, let hex = publicKey, let relay = relayPort else {
            return .refused(refused)
        }
        return .node(OwnNode(address: kept.address, kind: kept.kind, port: udp, key: hex,
                             tcpPort: relay == udp ? 0 : relay))
    }

    // MARK: The list (rules 53 and 54)

    /// The list with `node` added, or in place of the one at `replacing`: refused when another node of the list is the
    /// same, or when a ninth would be added.
    static func put(_ node: OwnNode, in nodes: [OwnNode], replacing: Int?) -> OwnNodesPut {
        let others = nodes.enumerated().filter { $0.offset != replacing }.map { $0.element }
        if others.contains(where: { $0.isSame(as: node) }) {
            return .refused(.same)
        }
        guard let index = replacing, nodes.indices.contains(index) else {
            if nodes.count >= maxNodes {
                return .refused(.full)
            }
            return .list(nodes + [node])
        }
        var out = nodes
        out[index] = node
        return .list(out)
    }

    /// Delete of the node at `index`: the question it asks, the list after it, and Only my nodes after it, which the
    /// last node takes with it.
    static func delete(at index: Int, from nodes: [OwnNode],
                       onlyMine: Bool) -> (asks: OwnNodesQuestion, list: [OwnNode], onlyMine: Bool) {
        let last = nodes.count == 1
        var out = nodes
        if out.indices.contains(index) {
            out.remove(at: index)
        }
        return (asks: onlyMine && last ? .deleteLast : .delete, list: out, onlyMine: onlyMine && !out.isEmpty)
    }

    // MARK: The passes and the states (rules 56 and 58)

    /// What a pass takes of a node of `kind` with Use UDP, Use IPv6 and the own proxy as they are. iOS has neither Tor
    /// nor Direct connections only: a node that is used always gives a relay.
    static func use(kind: OwnNodeKind, udp: Bool, ipv6: Bool, ownProxy: Bool) -> OwnNodeUse {
        if kind == .ipv6 && !ipv6 {
            return .notUsed(.ipv6Off)
        }
        if kind == .name && ownProxy {
            return .notUsed(.nameThroughProxy)
        }
        return .used(udp: NetworkSwitches.udp(udp, throughProxy: ownProxy), relay: true)
    }

    /// The state under a node: `connected`, its relay is connected in toxcore's report; `unanswered`, how many passes
    /// in a row took its relay without its connecting.
    static func state(use: OwnNodeUse, kind: OwnNodeKind, lookup: OwnNodeLookup, connected: Bool,
                      unanswered: Int) -> OwnNodeState {
        switch use {
            case .notUsed(let state):
                return state
            case let .used(udp, relay):
                if kind == .name && lookup == .notFound {
                    return .nameNotFound
                }
                if relay && connected {
                    return .connected
                }
                if !relay {
                    return .usedForUdp
                }
                if unanswered < 2 {
                    return .trying
                }
                return udp ? .usedForUdp : .noAnswer
        }
    }

    /// The value of row 6.
    static func row(count: Int, onlyMine: Bool) -> OwnNodesRow {
        if count == 0 {
            return .builtIn
        }
        return onlyMine ? .yoursOnly : .yoursFirst
    }

    /// Whether the line of none answering stands under row 6 and on the network screen: Only my nodes on, our node
    /// offline, and every node silent. It holds nothing back: the passes go on (rule 48).
    static func noneAnswers(onlyMine: Bool, online: Bool, states: [OwnNodeState]) -> Bool {
        return onlyMine && !online && !states.isEmpty && states.allSatisfy { $0.isSilent }
    }

    // MARK: Scalars

    private static func isTrimmed(_ scalar: Unicode.Scalar) -> Bool {
        return scalar == " " || scalar == "\t" || scalar == "\r" || scalar == "\n"
    }

    private static func isKeySeparator(_ scalar: Unicode.Scalar) -> Bool {
        return isTrimmed(scalar) || scalar == ":" || scalar == "-"
    }

    private static func isDigit(_ scalar: Unicode.Scalar) -> Bool {
        return ("0"..."9").contains(scalar)
    }

    private static func isHexDigit(_ scalar: Unicode.Scalar) -> Bool {
        return isDigit(scalar) || ("a"..."f").contains(scalar) || ("A"..."F").contains(scalar)
    }

    private static func isLabelScalar(_ scalar: Unicode.Scalar) -> Bool {
        return isDigit(scalar) || ("a"..."z").contains(scalar)
    }

    private static func string(_ scalars: ArraySlice<Unicode.Scalar>) -> String {
        var view = String.UnicodeScalarView()
        view.append(contentsOf: scalars)
        return String(view)
    }

    // MARK: Addresses

    /// "address:port" or "[IPv6]:port", whole: the address as it stands between them, and the port.
    private static func addressAndPort(_ text: String) -> (address: String, port: String)? {
        let scalars = Array(text.unicodeScalars)
        func portScalars(_ start: Int) -> String? {
            let digits = scalars[start...]
            guard (1...5).contains(digits.count), digits.allSatisfy(isDigit) else {
                return nil
            }
            return string(digits)
        }
        if scalars.first == "[", let close = scalars.firstIndex(of: "]"), close > 1,
           !scalars[1..<close].contains("["), close + 1 < scalars.count, scalars[close + 1] == ":",
           let port = portScalars(close + 2) {
            return (address: string(scalars[1..<close]), port: port)
        }
        guard let colon = scalars.firstIndex(of: ":"), colon > 0,
              !scalars[0..<colon].contains(where: { $0 == "[" || $0 == "]" }), let port = portScalars(colon + 1) else {
            return nil
        }
        return (address: string(scalars[0..<colon]), port: port)
    }

    /// Four numbers from 0 to 255 without a leading zero; not 0.0.0.0, multicast or 255.255.255.255.
    private static func ipv4(_ text: String) -> (kind: OwnNodeKind, address: String)? {
        let parts = text.split(separator: ".", omittingEmptySubsequences: false)
        var octets: [Int] = []
        for part in parts {
            let scalars = Array(part.unicodeScalars)
            guard (1...3).contains(scalars.count), scalars.allSatisfy(isDigit), scalars.count == 1 || scalars[0] != "0",
                  let value = Int(String(part)), value <= 255 else {
                return nil
            }
            octets.append(value)
        }
        guard octets.count == 4, octets != [0, 0, 0, 0], !(224...239).contains(octets[0]),
              octets != [255, 255, 255, 255] else {
            return nil
        }
        return (kind: .ipv4, address: text)
    }

    /// An IPv6 address of hexadecimal digits and colons, kept in its short form; not ::, multicast, ::/96 but ::1, or
    /// ::ffff:0:0/96 (the platforms write those two differently).
    private static func ipv6(_ text: String) -> (kind: OwnNodeKind, address: String)? {
        let scalars = Array(text.unicodeScalars)
        guard !scalars.isEmpty, scalars.allSatisfy({ isHexDigit($0) || $0 == ":" }),
              let groups = ipv6Groups(text) else {
            return nil
        }
        let top96Zero = groups[0..<6].allSatisfy { $0 == 0 }
        let mapped = groups[0..<5].allSatisfy { $0 == 0 } && groups[5] == 0xFFFF
        let multicast = groups[0] >> 8 == 0xFF
        guard !multicast, !mapped, !top96Zero || (groups[6] == 0 && groups[7] == 1) else {
            return nil
        }
        return (kind: .ipv6, address: shortForm(groups))
    }

    /// The 8 groups of an IPv6 address written with hexadecimal digits and colons, read as the reference's Python
    /// (ipaddress) reads them: one "::" at most, standing for one group or more; 1 to 4 digits a group.
    private static func ipv6Groups(_ text: String) -> [UInt16]? {
        let count = 8
        let parts = text.split(separator: ":", omittingEmptySubsequences: false).map(String.init)
        guard parts.count >= 3, parts.count <= count + 1 else {
            return nil
        }
        var skip: Int?
        for index in 1..<(parts.count - 1) where parts[index].isEmpty {
            if skip != nil {
                return nil
            }
            skip = index
        }
        var high = parts.count
        var low = 0
        var skipped = 0
        if let skip = skip {
            high = skip
            low = parts.count - skip - 1
            if parts[0].isEmpty {
                high -= 1
                if high != 0 {
                    return nil
                }
            }
            if parts[parts.count - 1].isEmpty {
                low -= 1
                if low != 0 {
                    return nil
                }
            }
            skipped = count - (high + low)
            if skipped < 1 {
                return nil
            }
        }
        else if parts.count != count || parts[0].isEmpty || parts[parts.count - 1].isEmpty {
            return nil
        }
        guard let first = hextets(parts[0..<high]), let rest = hextets(parts[(parts.count - low)...]) else {
            return nil
        }
        let groups = first + Array(repeating: 0, count: skipped) + rest
        return groups.count == count ? groups : nil
    }

    /// Groups of 1 to 4 hexadecimal digits; nil when one is not.
    private static func hextets(_ parts: ArraySlice<String>) -> [UInt16]? {
        var groups: [UInt16] = []
        for part in parts {
            guard (1...4).contains(part.unicodeScalars.count), let group = UInt16(part, radix: 16) else {
                return nil
            }
            groups.append(group)
        }
        return groups
    }

    /// RFC 5952: the groups in lower case without leading zeros, the longest run of two zero groups or more, the first
    /// of equal runs, as "::".
    private static func shortForm(_ groups: [UInt16]) -> String {
        var bestStart = -1
        var bestLength = 0
        var start = -1
        var length = 0
        for (index, group) in groups.enumerated() {
            if group == 0 {
                length += 1
                if start == -1 {
                    start = index
                }
                if length > bestLength {
                    bestLength = length
                    bestStart = start
                }
            }
            else {
                length = 0
                start = -1
            }
        }
        var hextets = groups.map { String($0, radix: 16) }
        if bestLength > 1 {
            let bestEnd = bestStart + bestLength
            if bestEnd == hextets.count {
                hextets.append("")
            }
            hextets.replaceSubrange(bestStart..<bestEnd, with: [""])
            if bestStart == 0 {
                hextets.insert("", at: 0)
            }
        }
        return hextets.joined(separator: ":")
    }

    /// Labels of 1 to 63 Latin letters, digits and hyphens, none starting or ending with a hyphen and the last not all
    /// digits, 253 characters at most; kept in lower case, a dot at the end dropped.
    private static func name(_ text: String) -> (kind: OwnNodeKind, address: String)? {
        var scalars = Array(text.lowercased().unicodeScalars)
        if scalars.last == "." {
            scalars.removeLast()
        }
        guard !scalars.isEmpty, scalars.count <= 253 else {
            return nil
        }
        let labels = scalars.split(separator: ".", omittingEmptySubsequences: false)
        func isLabel(_ label: ArraySlice<Unicode.Scalar>) -> Bool {
            guard let first = label.first, let last = label.last, label.count <= 63 else {
                return false
            }
            return isLabelScalar(first) && isLabelScalar(last) && label.allSatisfy { isLabelScalar($0) || $0 == "-" }
        }
        guard labels.allSatisfy(isLabel), let last = labels.last, !last.allSatisfy(isDigit) else {
            return nil
        }
        return (kind: .name, address: string(scalars[...]))
    }
}

extension OwnNodeLookup {
    /// What objcTox's passes report of a node (OCTOwnNodeReport).
    init(_ lookup: OCTOwnNodeLookup) {
        switch lookup {
            case .found:
                self = .found
            case .pending:
                self = .pending
            case .notFound:
                self = .notFound
        }
    }
}

/// KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 54 and 59): the person's nodes and Only my nodes, as kept.
struct OwnNodesKept: Equatable {
    var nodes: [OwnNode]
    var onlyMine: Bool

    static let empty = OwnNodesKept(nodes: [], onlyMine: false)

    /// Only my nodes as the passes and the save take it: on, while the list holds a node (rule 54).
    var onlyMineInEffect: Bool {
        return onlyMine && !nodes.isEmpty
    }

    /// The value of row 6 (rule 58).
    var row: OwnNodesRow {
        return OwnNodes.row(count: nodes.count, onlyMine: onlyMineInEffect)
    }

    /// What Copy diagnostics says of them, and nothing more (rule 59).
    var diagnostics: String {
        return "own_nodes=\(nodes.count) only_mine=\(onlyMineInEffect ? "on" : "off")"
    }

    /// What the line of the options a core starts with says of them, beside its switches (ToxFactory): the count and
    /// whether the core takes Only my nodes, never an address (rule 59).
    static func optionsSummary(count: Int, onlyMine: Bool) -> String {
        return "own_nodes=\(count) only_mine=\(onlyMine ? 1 : 0)"
    }

    /// objcTox takes these nodes from its next pass, in place of the ones it had (rule 54): an IPv6 address as one, an
    /// IPv4 address or a name as the other, which objcTox looks up for both families when a pass needs it (rule 57).
    func hand(to bootstrap: OCTSubmanagerBootstrap) {
        bootstrap.removeAddedNodes()
        for node in nodes {
            let ipv6 = node.kind == .ipv6
            bootstrap.addNode(withIpv4Host: ipv6 ? nil : node.address, ipv6Host: ipv6 ? node.address : nil,
                              udpPort: OCTToxPort(node.port), tcpPorts: [NSNumber(value: node.relayPort)],
                              publicKey: node.key)
        }
    }

    /// What objcTox's passes report of one node (OCTOwnNodeReport), as its state takes it.
    struct Report: Equatable {
        let lookup: OwnNodeLookup
        let connected: Bool
        let unanswered: Int
    }

    /// The state of each node, in order (rule 58), from what the passes report of each, with Use UDP and Use IPv6 as
    /// `switches` holds them and the own proxy on or off; nil when the reports are of another list than this one.
    func states(from reports: [Report], switches: NetworkSwitches, ownProxy: Bool) -> [OwnNodeState]? {
        guard reports.count == nodes.count else {
            return nil
        }
        return zip(nodes, reports).map { node, report in
            let use = OwnNodes.use(kind: node.kind, udp: switches.udp, ipv6: switches.ipv6, ownProxy: ownProxy)
            return OwnNodes.state(use: use, kind: node.kind, lookup: report.lookup, connected: report.connected,
                                  unanswered: report.unanswered)
        }
    }

    /// The state of each node now, in order (rule 58), from what objcTox's passes know of them, with Use UDP, Use IPv6
    /// and the own proxy as `defaults` holds them; nil while objcTox holds another list than this one, as a change is
    /// on its way. `completion` runs on the main queue.
    func collectStates(from bootstrap: OCTSubmanagerBootstrap, defaults: UserDefaultsManager,
                       completion: @escaping ([OwnNodeState]?) -> Void) {
        let switches = NetworkSwitches.stored(defaults)
        let ownProxy = defaults.ownProxyEnabled
        bootstrap.collectOwnNodeReports { reports in
            let read = reports.map {
                Report(lookup: OwnNodeLookup($0.lookup), connected: $0.connected, unanswered: Int($0.unanswered))
            }
            completion(self.states(from: read, switches: switches, ownProxy: ownProxy))
        }
    }
}

/**
 KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 59): where the nodes are kept: own-nodes.json in Application Support,
 a setting of the device, in no profile backup and in no backup of the system; Erase everything removes it with the
 rest of Application Support (LockErase). It opens from the first unlock on, as the profile's save does, so that a
 start in the background, a push wake's, keeps to Only my nodes too. What it holds is read again by the rules of the
 fields: a node that is none by them, or one too many, is left out.
 */
struct OwnNodesStore {
    static let fileName = "own-nodes.json"

    let url: URL

    init(support: URL) {
        url = support.appendingPathComponent(OwnNodesStore.fileName, isDirectory: false)
    }

    /// The app's own, in Application Support.
    static var app: OwnNodesStore {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return OwnNodesStore(support: support)
    }

    private struct File: Codable {
        var onlyMine: Bool
        var nodes: [Node]
    }

    private struct Node: Codable {
        var address: String
        var port: Int
        var key: String
        var tcpPort: Int
    }

    /// The nodes kept; none when nothing is kept or what is kept cannot be read.
    func load() -> OwnNodesKept {
        guard let data = try? Data(contentsOf: url), let file = try? JSONDecoder().decode(File.self, from: data) else {
            return .empty
        }
        var nodes: [OwnNode] = []
        for kept in file.nodes {
            let input = OwnNodes.node(address: kept.address, port: String(kept.port), key: kept.key,
                                      tcpPort: kept.tcpPort == 0 ? "" : String(kept.tcpPort), ownProxy: false)
            if case .node(let node) = input, case .list(let list) = OwnNodes.put(node, in: nodes, replacing: nil) {
                nodes = list
            }
        }
        return OwnNodesKept(nodes: nodes, onlyMine: file.onlyMine && !nodes.isEmpty)
    }

    /// Keeps `kept`, Only my nodes off with no node; false when the file could not be written whole, or kept out of
    /// the backups.
    @discardableResult
    func save(_ kept: OwnNodesKept) -> Bool {
        let file = File(onlyMine: kept.onlyMineInEffect, nodes: kept.nodes.map {
            Node(address: $0.address, port: $0.port, key: $0.key, tcpPort: $0.tcpPort)
        })
        do {
            let data = try JSONEncoder().encode(file)
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(),
                                                    withIntermediateDirectories: true, attributes: nil)
            try data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            var marked = url
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try marked.setResourceValues(values)
            return true
        }
        catch {
            return false
        }
    }
}
