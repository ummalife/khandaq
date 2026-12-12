// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

extension OCTManagerConfiguration {
    /// KHANDAQ (task 18, I8): `temporaryDirectory` is the second space's own; the app's temporary folder for the rest.
    static func configurationWithBaseDirectory(_ baseDirectory: String,
                                               temporaryDirectory: String = NSTemporaryDirectory()) -> OCTManagerConfiguration? {
        var isDirectory: ObjCBool = false
        let exists = FileManager.default.fileExists(atPath: baseDirectory, isDirectory:&isDirectory)

        guard exists && isDirectory.boolValue else {
            return nil
        }

        let configuration = OCTManagerConfiguration.default()

        let userDefaultsManager = UserDefaultsManager()

        configuration.options.ipv6Enabled = true
        configuration.options.udpEnabled = userDefaultsManager.UDPEnabled
        // KHANDAQ (task 19C, NET-02): the person's own proxy, when it is on and its address and port can work.
        OwnProxy.stored(userDefaultsManager)?.apply(to: configuration.options)

        configuration.fileStorage = OCTDefaultFileStorage(baseDirectory: baseDirectory, temporaryDirectory: temporaryDirectory)

        return configuration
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

    /// The options of toxcore with this proxy: its type, its address and port, and TCP only.
    func apply(to options: OCTToxOptions) {
        options.proxyType = kind.toxType
        options.proxyHost = host
        options.proxyPort = port
        options.udpEnabled = false
    }

    /// An IPv4 or IPv6 address written as one, never a name.
    static func isIPAddress(_ text: String) -> Bool {
        guard !text.isEmpty else {
            return false
        }
        var v4 = in_addr()
        var v6 = in6_addr()
        return text.withCString { inet_pton(AF_INET, $0, &v4) == 1 || inet_pton(AF_INET6, $0, &v6) == 1 }
    }
}
