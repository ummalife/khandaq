// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

extension OCTManagerConfiguration {
    /// KHANDAQ (task 18, I8): `temporaryDirectory` is the second space's own; the app's temporary folder for the rest.
    /// KHANDAQ (task 45): `ownNodes`, where the person's own bootstrap nodes are kept.
    static func configurationWithBaseDirectory(_ baseDirectory: String,
                                               temporaryDirectory: String = NSTemporaryDirectory(),
                                               ownNodes: OwnNodesStore = .app) -> OCTManagerConfiguration? {
        var isDirectory: ObjCBool = false
        let exists = FileManager.default.fileExists(atPath: baseDirectory, isDirectory:&isDirectory)

        guard exists && isDirectory.boolValue else {
            return nil
        }

        let configuration = OCTManagerConfiguration.default()

        let userDefaultsManager = UserDefaultsManager()

        // KHANDAQ (task 19C, NET-02): the person's own proxy, when it is on and its address and port can work.
        let proxy = OwnProxy.stored(userDefaultsManager)
        // KHANDAQ (NET-02, docs/NETWORK.md rules 47 and 48): on, but its address or port cannot work: the core holds its
        // network, never a direct connection (it went direct until 14.12.2026).
        let held = OwnProxy.unusable(userDefaultsManager) != nil
        // KHANDAQ (NET-03, NET-04): Use UDP, Use IPv6 and Find contacts on the local network as Settings > Network holds
        // them. Until then IPv6 and the local network were always on, whatever a person wanted.
        NetworkSwitches.forTheCore(NetworkSwitches.stored(userDefaultsManager))
            .apply(to: configuration.options, throughProxy: proxy != nil || held)
        proxy?.apply(to: configuration.options)
        configuration.networkHeld = held
        // KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 54 and 55): Only my nodes, while the list holds a node: the
        // passes take the person's nodes alone, and toxcore starts without the nodes of the last run.
        configuration.ownNodesOnly = ownNodes.load().onlyMineInEffect

        configuration.fileStorage = OCTDefaultFileStorage(baseDirectory: baseDirectory, temporaryDirectory: temporaryDirectory)

        return configuration
    }
}

/// KHANDAQ (NET-03, NET-04, docs/PARITY-settings.md "Network"): Use UDP, Use IPv6 and Find contacts on the local network
/// of Settings > Network, as toxcore takes them when the core starts, by the rules of the desktop (toxoptions.cpp) and
/// Android (create_tox): UDP as set and never through a proxy, which carries TCP alone (UDP beside it would leave from
/// the real interface and give the real address away); the local network and hole punching only with UDP, a limit of
/// toxcore; IPv6 as set. Each is on for a new profile.
struct NetworkSwitches: Equatable {
    var udp: Bool
    var ipv6: Bool
    var localNetwork: Bool

    /// This process is a run of the tests (`isTestRun`).
    static let thisRunIsATest = isTestRun(arguments: ProcessInfo.processInfo.arguments,
                                          environment: ProcessInfo.processInfo.environment)

    /// The switches of a new profile, and of Restore default network settings: all on, as on the desktop and Android;
    /// in a run of the tests the local network is off (`isTestRun`).
    static let newProfile = newProfile(testRun: thisRunIsATest)

    /// KHANDAQ (main, 14.12.2026): a test of this run lets the core start with the local network, as the settings hold
    /// it; set in memory by the test alone. Without it a run of the tests starts the core without the local network
    /// whatever the settings hold: a run stopped half way once left it stored on in the simulator's preferences.
    static var testRunAllowsLocalNetwork = false

    /// The switches a start of the core takes: as the settings hold them, but the local network off in a run of the
    /// tests that does not allow it (`testRunAllowsLocalNetwork`).
    static func forTheCore(_ stored: NetworkSwitches, testRun: Bool = thisRunIsATest,
                           allowed: Bool = testRunAllowsLocalNetwork) -> NetworkSwitches {
        var switches = stored
        if testRun && !allowed {
            switches.localNetwork = false
        }
        return switches
    }

    static func newProfile(testRun: Bool) -> NetworkSwitches {
        return NetworkSwitches(udp: true, ipv6: true, localNetwork: !testRun)
    }

    /// KHANDAQ (main, 14.12.2026): a run of the tests starts the core with test profiles, often on a computer where a
    /// person's Khandaq runs too; there the local network is off unless the run turns it on, so a test profile never
    /// finds that Khandaq by LAN discovery. A run of the tests: the host of the unit tests (SessionAutoLogin) or the real
    /// app a UI test starts (UI_TESTING_REAL). The demo world of UI_TESTING starts no core. People keep it on.
    static func isTestRun(arguments: [String], environment: [String: String]) -> Bool {
        return SessionAutoLogin.isTestHost(arguments: arguments, environment: environment)
            || arguments.contains("UI_TESTING_REAL")
    }

    /// The switches as the settings hold them.
    static func stored(_ defaults: UserDefaultsManager) -> NetworkSwitches {
        return NetworkSwitches(udp: defaults.UDPEnabled, ipv6: defaults.IPv6Enabled,
                               localNetwork: defaults.localDiscoveryEnabled)
    }

    /// UDP as the core takes it: on, and no proxy.
    static func udp(_ udpSwitch: Bool, throughProxy: Bool) -> Bool {
        return udpSwitch && !throughProxy
    }

    /// The local network as the core takes it: on, with UDP in effect (`udp(_:throughProxy:)`).
    static func localNetwork(_ localNetworkSwitch: Bool, udp: Bool) -> Bool {
        return localNetworkSwitch && udp
    }

    /// The options of toxcore with these switches; `throughProxy`: the own proxy is in effect (`OwnProxy.stored`).
    func apply(to options: OCTToxOptions, throughProxy: Bool) {
        let udpInEffect = NetworkSwitches.udp(udp, throughProxy: throughProxy)
        options.udpEnabled = udpInEffect
        options.ipv6Enabled = ipv6
        options.localDiscoveryEnabled = NetworkSwitches.localNetwork(localNetwork, udp: udpInEffect)
        options.holePunchingEnabled = udpInEffect
    }

    /// The options as the core takes them, for the logs: the switches and the type of a proxy, never its address.
    static func summary(of options: OCTToxOptions) -> String {
        func flag(_ on: Bool) -> String {
            return on ? "1" : "0"
        }
        return "udp=\(flag(options.udpEnabled)) ipv6=\(flag(options.ipv6Enabled))"
            + " local_discovery=\(flag(options.localDiscoveryEnabled)) hole_punching=\(flag(options.holePunchingEnabled))"
            + " proxy=\(NetworkDiagnosticsReport.proxyName(options.proxyType))"
    }
}

/// KHANDAQ (task 19C, NET-02): Settings > Network > Connect through your own proxy, as on Android and the desktop: a
/// SOCKS5 or (X-2) an HTTP proxy at an IP address and a port. The address is an IP address and never a name, as on Android: looking a
/// name up would go past the proxy. Through a proxy Khandaq connects over TCP only, by relays, as the desktop does:
/// UDP cannot go through it.
struct OwnProxy: Equatable {
    static let defaultPort = "1080"

    /// KHANDAQ (X-2, main's decision of 10.12.2026): the type of the proxy; toxcore takes either (an HTTP proxy that
    /// answers CONNECT). Neither takes a password.
    enum Kind: String, CaseIterable {
        case socks5
        case http

        /// Its name, the same in every language.
        var name: String {
            switch self {
                case .socks5:
                    return "SOCKS5"
                case .http:
                    return "HTTP"
            }
        }

        var toxType: OCTToxProxyType {
            switch self {
                case .socks5:
                    return .socks5
                case .http:
                    return .HTTP
            }
        }
    }

    let host: String
    let port: UInt16
    var kind: Kind = .socks5

    enum Refusal: Equatable {
        case badHost
        case badPort
    }

    enum Outcome: Equatable {
        case proxy(OwnProxy)
        case refused(Refusal)
    }

    /// The proxy the words make, or why they cannot make one.
    static func make(host: String, port: String) -> Outcome {
        let address = host.trimmingCharacters(in: .whitespacesAndNewlines)
        guard isIPAddress(address) else {
            return .refused(.badHost)
        }
        guard let number = UInt16(port.trimmingCharacters(in: .whitespacesAndNewlines)), number > 0 else {
            return .refused(.badPort)
        }
        return .proxy(OwnProxy(host: address, port: number))
    }

    /// The proxy the settings hold, while it is on and can work, of the type they hold.
    static func stored(_ defaults: UserDefaultsManager) -> OwnProxy? {
        guard defaults.ownProxyEnabled,
              case .proxy(var proxy) = make(host: defaults.ownProxyHost, port: defaults.ownProxyPort) else {
            return nil
        }
        proxy.kind = defaults.ownProxyKind
        return proxy
    }

    /// KHANDAQ (NET-02, docs/NETWORK.md rule 47): why the proxy the settings hold cannot be used while it is on, or nil
    /// (off, or usable). With a reason the network is held (rule 48): no connection at all, never a direct one.
    static func unusable(_ defaults: UserDefaultsManager) -> Refusal? {
        guard defaults.ownProxyEnabled,
              case .refused(let refusal) = make(host: defaults.ownProxyHost, port: defaults.ownProxyPort) else {
            return nil
        }
        return refusal
    }

    /// The line of the log for a held network (rule 51): the type and the field at fault, never the address or the
    /// port.
    static func heldLine(_ defaults: UserDefaultsManager) -> String {
        let field: String
        switch unusable(defaults) {
            case .badHost?:
                field = " (address)"
            case .badPort?:
                field = " (port)"
            case nil:
                field = ""
        }
        return "network held: the \(defaults.ownProxyKind.name) proxy cannot be used\(field)"
    }

    /// The options of toxcore with this proxy: its type, its address and port, and TCP only.
    func apply(to options: OCTToxOptions) {
        options.proxyType = kind.toxType
        options.proxyHost = host
        options.proxyPort = port
        options.udpEnabled = false
    }

    /// KHANDAQ (NET-02, docs/NETWORK.md rule 49): this proxy as a URLSession takes it
    /// (URLSessionConfiguration.connectionProxyDictionary), for a request of the app that goes the way the core goes.
    /// SOCKS5 hands the proxy the name of the host, which the proxy looks up, never this device; HTTP asks for a CONNECT
    /// to the name, for https as for http. The HTTP and HTTPS keys are CFNetwork's by their names: iOS takes them,
    /// though it declares those of HTTPS for macOS alone.
    var connectionProxyDictionary: [AnyHashable: Any] {
        switch kind {
            case .socks5:
                return [kCFStreamPropertySOCKSProxyHost as String: host,
                        kCFStreamPropertySOCKSProxyPort as String: Int(port),
                        kCFStreamPropertySOCKSVersion as String: kCFStreamSocketSOCKSVersion5 as String]
            case .http:
                return ["HTTPEnable": 1, "HTTPProxy": host, "HTTPPort": Int(port),
                        "HTTPSEnable": 1, "HTTPSProxy": host, "HTTPSPort": Int(port)]
        }
    }

    /// An IPv4 or IPv6 address written as one, never a name; never the unspecified address (0.0.0.0, ::) or a multicast
    /// one, where no proxy can be (docs/NETWORK.md rule 47, as Android's SocksProxy.host).
    static func isIPAddress(_ text: String) -> Bool {
        guard !text.isEmpty else {
            return false
        }
        var v4 = in_addr()
        var v6 = in6_addr()
        if text.withCString({ inet_pton(AF_INET, $0, &v4) }) == 1 {
            let address = UInt32(bigEndian: v4.s_addr)
            return address != 0 && (address >> 28) != 0xE
        }
        if text.withCString({ inet_pton(AF_INET6, $0, &v6) }) == 1 {
            let bytes = withUnsafeBytes(of: &v6) { Array($0) }
            return bytes.contains { $0 != 0 } && bytes[0] != 0xFF
        }
        return false
    }
}
