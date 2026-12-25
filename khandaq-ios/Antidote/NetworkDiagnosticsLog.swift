// Network event ring buffer, connection quality, debug screen support.

import Foundation
import UIKit

enum ConnectionQualityLevel: String {
    case strong
    case medium
    case weak
    case offline

    /// Localized short name for the connecting indicator (falls back to the raw key per language).
    var localizedName: String {
        switch self {
            case .strong: return String(localized: "conn_quality_strong")
            case .medium: return String(localized: "conn_quality_medium")
            case .weak: return String(localized: "conn_quality_weak")
            case .offline: return String(localized: "conn_quality_offline")
        }
    }
}

extension Notification.Name {
    /// Posted (on main) whenever the connection-quality level transitions. userInfo: "level", "old".
    static let connectionQualityDidChange = Notification.Name("ConnectionQualityDidChange")
}

final class ConnectionQualityMonitor {
    static let shared = ConnectionQualityMonitor()

    private(set) var level: ConnectionQualityLevel = .strong {
        didSet {
            guard oldValue != level else {
                return
            }
            let old = oldValue
            let new = level
            DispatchQueue.main.async {
                NotificationCenter.default.post(
                    name: .connectionQualityDidChange,
                    object: ConnectionQualityMonitor.shared,
                    userInfo: ["level": new.rawValue, "old": old.rawValue])
            }
        }
    }
    private(set) var estimatedRttMs: Int = 80
    private var bootstrapStart: Date?

    func onBootstrapStarted() {
        bootstrapStart = Date()
    }

    func onBootstrapFinished(connected: Bool) {
        if let start = bootstrapStart {
            let elapsed = Int(Date().timeIntervalSince(start) * 1000)
            estimatedRttMs = (estimatedRttMs * 3 + elapsed) / 4
            bootstrapStart = nil
        }

        if !connected {
            level = .offline
            return
        }

        if estimatedRttMs < 300 {
            level = .strong
        } else if estimatedRttMs < 1500 {
            level = .medium
        } else {
            level = .weak
        }

        NetworkDiagnosticsLog.log("connection_quality", detail: "\(level.rawValue) rtt_ms=\(estimatedRttMs)")
    }

    func onInternetLost() {
        level = .offline
    }

    var adaptiveChunkPayloadBytes: Int {
        switch level {
        case .weak: return 256
        case .medium: return 512
        case .strong, .offline: return 1024
        }
    }
}

final class NetworkDiagnosticsLog {
    private static let maxLines = 500
    private static var lines: [String] = []
    private static let lock = NSLock()

    static func log(_ event: String, detail: String = "") {
        let ts = ISO8601DateFormatter().string(from: Date())
        let line = "\(ts) [\(event)] \(detail)"
        lock.lock()
        lines.append(line)
        if lines.count > maxLines {
            lines.removeFirst(lines.count - maxLines)
        }
        lock.unlock()
    }

    static func snapshot() -> String {
        lock.lock()
        defer { lock.unlock() }
        return lines.joined(separator: "\n")
    }
}

/// KHANDAQ (RU wave 1, C10): the text "Copy diagnostics" on the Network screen puts on this phone's clipboard, for
/// support: the app and the system, how the device reaches the internet and whether Tox uses UDP or TCP only, the
/// proxy, the restricted-network mode (C5), every relay toxcore reports connected with its tier and port, and the last
/// bootstrap passes with their gaps and how long they took. Sections of key=value lines in English, as Android's NetworkDiagnosticsReport writes them,
/// with "ios=" for "android=" and "udp=" beside the transport. Nothing is sent anywhere: the person copies it and
/// passes it on. As on Android and the desktop it holds states and counts, never an address, a key, a name or a message.
enum NetworkDiagnosticsReport {
    /// A relay toxcore reports connected: its tier and port, not its address (OCTBootstrapRelayDiagnostics).
    struct Relay: Equatable {
        var tier: String
        var port: Int
        var fast: Bool
        /// Our node's own connections go through it.
        var node: Bool
        /// Group chats go through it.
        var groups: Bool
    }

    /// One bootstrap pass (OCTBootstrapPassDiagnostics).
    struct Pass: Equatable {
        var date: Date
        /// Seconds on a clock that only goes forward, for the gap from the pass before.
        var clock: TimeInterval
        var fastOnly: Bool
        var took: TimeInterval
        var udpAccepted: Int
        var udpTotal: Int
        var relaysAdded: Int
        var connected: Int
        var settling: Int
        var resting: Int
        /// KHANDAQ (wave 2, C2): the relays toxcore dropped for stalling as the pass began; -1: no drop was asked, our
        /// node being online.
        var dropped = -1
        /// The first 8 digits of the key of each.
        var droppedKeys: [String] = []
    }

    /// What the report says.
    struct Snapshot {
        var now = Date()
        var app = ""
        var ios = ""
        var device = ""
        var toxcore = ""
        var selfConnection = OCTToxConnectionStatus.none
        /// Whether the system reports a usable network; nil when it cannot say.
        var internet: Bool?
        /// "wifi" or "cellular", "none" without a network, "unknown" when the system cannot say.
        var transport = "unknown"
        /// Tox may use UDP; false: TCP only.
        var udp = true
        var proxy = "none"
        /// KHANDAQ (task 45, docs/NETWORK.md rule 59): the person's own bootstrap nodes, as their count and Only my
        /// nodes alone.
        var ownNodes = OwnNodesKept.empty
        /// RestrictedNetworkMode.summary().
        var restricted = "no"
        var reconnectAttempt = 0
        var relays: [Relay] = []
        var passes: [Pass] = []
        /// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 66): the last returns to the screen (ReturnMeter).
        var returns: [ReturnRecord] = []
    }

    /// The report of the node and the app now; `completion` runs on the main queue.
    static func collect(_ completion: @escaping (String) -> Void) {
        var snapshot = Snapshot()
        let info = Bundle.main.infoDictionary
        let version = info?["CFBundleShortVersionString"] as? String ?? ""
        let build = info?["CFBundleVersion"] as? String ?? ""
        snapshot.app = build.isEmpty ? version : "\(version) (\(build))"
        snapshot.ios = UIDevice.current.systemVersion
        snapshot.device = deviceModel
        snapshot.toxcore = OCTTox.version() ?? ""
        switch Reach().connectionStatus() {
            case .online(.wiFi):
                snapshot.internet = true
                snapshot.transport = "wifi"
            case .online(.wwan):
                snapshot.internet = true
                snapshot.transport = "cellular"
            case .offline:
                snapshot.internet = false
                snapshot.transport = "none"
            case .unknown:
                break
        }
        snapshot.restricted = RestrictedNetworkMode.shared.summary()
        snapshot.reconnectAttempt = ReconnectBackoffCoordinator.shared.attempt
        snapshot.ownNodes = OwnNodesStore.app.load()
        snapshot.returns = ReturnMeter.shared.records()

        guard let manager = ActiveSessionCoordinator.sharedToxManagerForReconnect() else {
            completion(format(snapshot))
            return
        }
        snapshot.selfConnection = manager.user.connectionStatus
        let options = manager.configuration().options
        snapshot.udp = options.udpEnabled
        snapshot.proxy = proxyName(options.proxyType)
        manager.bootstrap.collectDiagnostics { relays, passes in
            snapshot.relays = relays.map {
                Relay(tier: $0.tier, port: Int($0.port), fast: $0.fast, node: $0.node, groups: $0.groups)
            }
            snapshot.passes = passes.map {
                Pass(date: $0.date, clock: $0.clock, fastOnly: $0.fastOnly, took: $0.took,
                     udpAccepted: Int($0.udpAccepted), udpTotal: Int($0.udpTotal), relaysAdded: Int($0.relaysAdded),
                     connected: Int($0.connected), settling: Int($0.settling), resting: Int($0.resting),
                     dropped: $0.dropped, droppedKeys: $0.droppedKeys)
            }
            snapshot.now = Date()
            completion(format(snapshot))
        }
    }

    static func format(_ snapshot: Snapshot, timeZone: TimeZone = .current) -> String {
        let day = formatter("yyyy-MM-dd HH:mm:ss Z", timeZone: timeZone)
        let time = formatter("HH:mm:ss", timeZone: timeZone)

        var out = "--- khandaq network diagnostics ---\n"
        line(&out, "time", day.string(from: snapshot.now))
        line(&out, "app", snapshot.app)
        line(&out, "ios", snapshot.ios)
        line(&out, "device", snapshot.device)
        line(&out, "toxcore", snapshot.toxcore)

        out += "--- network ---\n"
        line(&out, "self_connection", connectionName(snapshot.selfConnection))
        line(&out, "internet", snapshot.internet.map(yesNo) ?? "unknown")
        line(&out, "transport", snapshot.transport)
        line(&out, "udp", yesNo(snapshot.udp))
        line(&out, "proxy", snapshot.proxy)
        out += snapshot.ownNodes.diagnostics + "\n"
        line(&out, "restricted", snapshot.restricted)
        line(&out, "reconnect_attempt", String(snapshot.reconnectAttempt))

        out += "--- relays ---\n"
        line(&out, "relays", String(snapshot.relays.count))
        for relay in snapshot.relays {
            let use = relay.node ? (relay.groups ? "node+groups" : "node") : "groups"
            out += "relay tier=\(text(relay.tier)) port=\(relay.port) fast=\(yesNo(relay.fast)) use=\(use)\n"
        }

        out += "--- passes, the last \(snapshot.passes.count) ---\n"
        var previous: TimeInterval?
        for pass in snapshot.passes {
            out += "pass=\(time.string(from: pass.date))"
                + " gap=\(previous.map { duration(pass.clock - $0) } ?? "-")"
                + " kind=\(pass.fastOnly ? "fast" : "full")"
                + " took_ms=\(Int(max(0, pass.took) * 1000))"
                + " udp=\(pass.udpAccepted)/\(pass.udpTotal)"
                + " relays_added=\(pass.relaysAdded)"
                + " connected=\(pass.connected)"
                + " settling=\(pass.settling)"
                + " resting=\(pass.resting)"
                + dropped(pass) + "\n"
            previous = pass.clock
        }

        // KHANDAQ (iOS return to the network, docs/NETWORK.md rule 66): iOS alone, and only once there is one.
        if !snapshot.returns.isEmpty {
            out += "--- returns, the last \(snapshot.returns.count) ---\n"
            for record in snapshot.returns {
                out += returnLine(record, now: snapshot.now) + "\n"
            }
        }
        return out
    }

    /// A return to the screen: how long ago, and its times in milliseconds after it, "-" for none.
    static func returnLine(_ record: ReturnRecord, now: Date) -> String {
        func ms(_ value: Int?) -> String {
            return value.map { String($0) } ?? "-"
        }
        return "return ago=\(duration(now.timeIntervalSince(record.returnedAt)))"
            + " start=\(record.cold ? "cold" : "warm")"
            + " away=\(record.awaySeconds.map(duration) ?? "-")"
            + " slept=\(record.sleptSeconds.map(duration) ?? "-")"
            + " status=\(record.status)"
            + " offline_ms=\(ms(record.offlineMs))"
            + " online_ms=\(ms(record.onlineMs))"
            + " friend_drop_ms=\(ms(record.friendDropMs))"
            + " friend_up_ms=\(ms(record.friendUpMs))"
            + " friend_packet_ms=\(ms(record.friendPacketMs))"
            + " udp_read_errors=\(record.udpReadErrors)"
            + (record.udpReadErrno != 0 ? " udp_read_errno=\(record.udpReadErrno)" : "")
            + " watched=\(duration(record.watchedSeconds))"
    }

    /// KHANDAQ (wave 2, C2): " dropped=N dropped_keys=<8 digits>,…" as the desktop ends a pass line; nothing for a pass
    /// that asked for no drop, and no keys for a drop of none.
    static func dropped(_ pass: Pass) -> String {
        guard pass.dropped >= 0 else {
            return ""
        }
        return " dropped=\(pass.dropped)"
            + (pass.droppedKeys.isEmpty ? "" : " dropped_keys=" + pass.droppedKeys.joined(separator: ","))
    }

    /// "45s", "3m10s", "1h02m", "2d03h"; "unknown" for a negative span. As Android's.
    static func duration(_ interval: TimeInterval) -> String {
        guard interval >= 0 else {
            return "unknown"
        }
        let seconds = Int(interval)
        if seconds < 60 {
            return "\(seconds)s"
        }
        if seconds < 3600 {
            return "\(seconds / 60)m" + two(seconds % 60) + "s"
        }
        if seconds < 86400 {
            return "\(seconds / 3600)h" + two((seconds / 60) % 60) + "m"
        }
        return "\(seconds / 86400)d" + two((seconds / 3600) % 24) + "h"
    }

    /// TOX_CONNECTION_NONE, TOX_CONNECTION_TCP and TOX_CONNECTION_UDP, as Android and the desktop name them.
    static func connectionName(_ status: OCTToxConnectionStatus) -> String {
        switch status {
            case .TCP:
                return "tcp"
            case .UDP:
                return "udp"
            case .none:
                return "none"
        }
    }

    static func proxyName(_ type: OCTToxProxyType) -> String {
        switch type {
            case .none:
                return "none"
            case .socks5:
                return "socks5"
            case .HTTP:
                return "http"
        }
    }

    /// The model, such as "iPhone15,2"; on a simulator the model it stands for.
    private static var deviceModel: String {
        if let simulated = ProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] {
            return simulated + " simulator"
        }
        var system = utsname()
        uname(&system)
        return withUnsafeBytes(of: &system.machine) { raw in
            String(decoding: raw.prefix(while: { $0 != 0 }), as: UTF8.self)
        }
    }

    private static func formatter(_ format: String, timeZone: TimeZone) -> DateFormatter {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = timeZone
        formatter.dateFormat = format
        return formatter
    }

    private static func line(_ out: inout String, _ key: String, _ value: String) {
        out += key + "=" + text(value) + "\n"
    }

    /// One line, whatever a library or the system wrote.
    private static func text(_ value: String) -> String {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return "unknown"
        }
        return trimmed.replacingOccurrences(of: "\n", with: " ").replacingOccurrences(of: "\r", with: " ")
    }

    private static func yesNo(_ value: Bool) -> String {
        return value ? "yes" : "no"
    }

    private static func two(_ number: Int) -> String {
        return number < 10 ? "0\(number)" : String(number)
    }
}
