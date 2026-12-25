// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (RU wave 1, C10): "Copy diagnostics" on the Network screen. The relays of toxcore's report go by the tier
 and port of their node, each once; the last passes are kept with their gaps; the text is the format Android writes,
 holds no address, and goes to the clipboard the screen is given. No test touches the real clipboard.
 */
final class NetworkDiagnosticsReportTests: XCTestCase {
    private func node(_ ipv4: String?, _ ipv6: String? = nil, key number: Int, tier: String?, fast: Bool = false) -> OCTNode {
        return OCTNode(ipv4Host: ipv4,
                       ipv6Host: ipv6,
                       udpPort: 33445,
                       tcpPorts: [NSNumber(value: 3389), NSNumber(value: 443)],
                       publicKey: String(format: "%064X", number),
                       tier: tier,
                       asn: "",
                       fast: fast)
    }

    private var nodes: [OCTNode] {
        return [
            node("198.51.100.7", key: 1, tier: nil),
            node("95.181.230.108", key: 2, tier: "ru", fast: true),
            node("46.4.1.1", "2a03:c980:db:5d::", key: 3, tier: "hosting"),
        ]
    }

    /// As tox_get_all_tcp_relays() writes it ("port=%5d ip=%s"): our node's relays, then the groups'.
    private let report = [
        "FRS:=================",
        "port= 3389 ip=95.181.230.108",
        "port=  443 ip=2a03:c980:db:5d::",
        "port=33445 ip=203.0.113.9",
        "port=  443 ip=<error in ipv6>",
        "FRS:NUM:4",
        "GRP:=================",
        "port= 3389 ip=95.181.230.108",
        "port=  443 ip=198.51.100.7",
        "GRP:NUM:2",
        "END:=================",
        "",
    ].joined(separator: "\n")

    /// Read by key: the test bundle has a copy of objcTox of its own, so an array typed by an objcTox class fails to
    /// bridge, as in BootstrapPlannerTests.
    private func value(_ object: Any, _ key: String) -> Any? {
        return (object as AnyObject).value(forKey: key)
    }

    private func describe(_ relays: [Any]) -> [String] {
        return relays.map { relay in
            let fields = ["tier", "port", "fast", "node", "groups"].map { key in
                (value(relay, key) as? NSObject)?.description ?? "?"
            }
            return "\(fields[0]) \(fields[1]) fast=\(fields[2]) node=\(fields[3]) groups=\(fields[4])"
        }
    }

    private func reportRelays(_ relays: [Any]) -> [NetworkDiagnosticsReport.Relay] {
        return relays.map { relay in
            NetworkDiagnosticsReport.Relay(tier: value(relay, "tier") as? String ?? "?",
                                           port: (value(relay, "port") as? NSNumber)?.intValue ?? 0,
                                           fast: (value(relay, "fast") as? NSNumber)?.boolValue ?? false,
                                           node: (value(relay, "node") as? NSNumber)?.boolValue ?? false,
                                           groups: (value(relay, "groups") as? NSNumber)?.boolValue ?? false)
        }
    }

    func testEveryRelayOfAReportComesOnceWithTheTierAndPortOfItsNode() {
        let relays = OCTBootstrapPlanner.relayDiagnostics(inReport: report, nodes: nodes)

        XCTAssertEqual(describe(relays), [
            "ru 3389 fast=1 node=1 groups=1",
            "hosting 443 fast=0 node=1 groups=0",
            "unlisted 33445 fast=0 node=1 groups=0",
            "unlisted 443 fast=0 node=1 groups=0",
            "own 443 fast=0 node=0 groups=1",
        ])
    }

    func testAReportWithoutRelaysHasNone() {
        XCTAssertEqual(OCTBootstrapPlanner.relayDiagnostics(inReport: nil, nodes: nodes).count, 0)
        let empty = "FRS:=================\nFRS:NUM:0\nGRP:=================\nGRP:NUM:0\nEND:=================\n"
        XCTAssertEqual(OCTBootstrapPlanner.relayDiagnostics(inReport: empty, nodes: nodes).count, 0)
    }

    func testThePassLogKeepsTheLastTwelveTheOldestFirst() {
        let log = OCTBootstrapPassLog()
        for number in 1...15 {
            log.recordPass(OCTBootstrapPassDiagnostics(date: Date(timeIntervalSince1970: TimeInterval(number)),
                                                   clock: TimeInterval(number),
                                                   fastOnly: false,
                                                   took: 0.001,
                                                   udpAccepted: 8,
                                                   udpTotal: 8,
                                                   relaysAdded: 6,
                                                   connected: 0,
                                                   settling: 0,
                                                   resting: 0))
        }

        XCTAssertEqual(OCTBootstrapPassLog.capacity, 12)
        XCTAssertEqual(log.passes().map { (value($0, "clock") as? NSNumber)?.doubleValue ?? -1 },
                       (4...15).map { TimeInterval($0) })
    }

    private func pass(_ time: String, clock: TimeInterval, fastOnly: Bool = false, took: TimeInterval,
                      udp: (Int, Int), added: Int, connected: Int = 0, settling: Int = 0,
                      resting: Int = 0, dropped: Int = -1, droppedKeys: [String] = []) -> NetworkDiagnosticsReport.Pass {
        return NetworkDiagnosticsReport.Pass(date: date(time), clock: clock, fastOnly: fastOnly, took: took,
                                             udpAccepted: udp.0, udpTotal: udp.1, relaysAdded: added,
                                             connected: connected, settling: settling, resting: resting,
                                             dropped: dropped, droppedKeys: droppedKeys)
    }

    private let zone = TimeZone(secondsFromGMT: 3 * 3600)!

    private func date(_ time: String) -> Date {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = zone
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return formatter.date(from: "2026-11-28 " + time)!
    }

    func testTheReportIsInTheFormatAndroidWrites() {
        var snapshot = NetworkDiagnosticsReport.Snapshot()
        snapshot.now = date("20:34:00")
        snapshot.app = "0.2.82 (290)"
        snapshot.ios = "18.2"
        snapshot.device = "iPhone15,2"
        snapshot.toxcore = "0.2.19"
        snapshot.selfConnection = .none
        snapshot.internet = true
        snapshot.transport = "cellular"
        snapshot.udp = false
        snapshot.proxy = "none"
        snapshot.restricted = "yes for=4m10s episodes=1 pace=slow next_pass_in=1m05s"
        snapshot.reconnectAttempt = 3
        snapshot.relays = [
            .init(tier: "ru", port: 3389, fast: true, node: true, groups: true),
            .init(tier: "unlisted", port: 443, fast: false, node: false, groups: true),
        ]
        snapshot.passes = [
            pass("20:29:50", clock: 1000, took: 0.0042, udp: (6, 8), added: 6),
            pass("20:29:53", clock: 1003, took: 0.0011, udp: (8, 8), added: 0, settling: 6),
            pass("20:33:13", clock: 1203, fastOnly: true, took: 0.0004, udp: (0, 0), added: 2, connected: 1, resting: 4),
        ]

        XCTAssertEqual(NetworkDiagnosticsReport.format(snapshot, timeZone: zone), """
            --- khandaq network diagnostics ---
            time=2026-11-28 20:34:00 +0300
            app=0.2.82 (290)
            ios=18.2
            device=iPhone15,2
            toxcore=0.2.19
            --- network ---
            self_connection=none
            internet=yes
            transport=cellular
            udp=no
            proxy=none
            own_nodes=0 only_mine=off
            restricted=yes for=4m10s episodes=1 pace=slow next_pass_in=1m05s
            reconnect_attempt=3
            --- relays ---
            relays=2
            relay tier=ru port=3389 fast=yes use=node+groups
            relay tier=unlisted port=443 fast=no use=groups
            --- passes, the last 3 ---
            pass=20:29:50 gap=- kind=full took_ms=4 udp=6/8 relays_added=6 connected=0 settling=0 resting=0
            pass=20:29:53 gap=3s kind=full took_ms=1 udp=8/8 relays_added=0 connected=0 settling=6 resting=0
            pass=20:33:13 gap=3m20s kind=fast took_ms=0 udp=0/0 relays_added=2 connected=1 settling=0 resting=4

            """)
    }

    /// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 66): once the app came back to the screen, the report
    /// ends with its last returns: how long ago, never the time of day, and the times and counts of each.
    func testTheReportEndsWithTheReturnsToTheScreen() {
        var snapshot = NetworkDiagnosticsReport.Snapshot()
        snapshot.now = date("20:34:00")
        snapshot.returns = [
            ReturnRecord(returnedAt: date("20:20:30"), cold: true, status: "none", onlineMs: 4_200, friendUpMs: 6_100,
                         friendPacketMs: 6_150, watchedSeconds: 180),
            ReturnRecord(returnedAt: date("20:33:10"), cold: false, awaySeconds: 725, sleptSeconds: 700, status: "udp",
                         offlineMs: 31_000, onlineMs: 33_500, friendDropMs: 30_900, udpReadErrors: 3, udpReadErrno: 9,
                         watchedSeconds: 50),
        ]

        let expected: String = "--- passes, the last 0 ---\n"
            + "--- returns, the last 2 ---\n"
            + "return ago=13m30s start=cold away=- slept=- status=none offline_ms=- online_ms=4200 friend_drop_ms=-"
            + " friend_up_ms=6100 friend_packet_ms=6150 udp_read_errors=0 watched=3m00s\n"
            + "return ago=50s start=warm away=12m05s slept=11m40s status=udp offline_ms=31000 online_ms=33500"
            + " friend_drop_ms=30900 friend_up_ms=- friend_packet_ms=- udp_read_errors=3 udp_read_errno=9 watched=50s\n"
        let text = NetworkDiagnosticsReport.format(snapshot, timeZone: zone)
        XCTAssertTrue(text.hasSuffix(expected), text)
    }

    /// KHANDAQ (wave 2, C2): a pass line ends with the relays toxcore dropped for stalling as the pass began, as the
    /// desktop writes it: how many, then the first 8 digits of each key. An online pass drops none and says nothing.
    func testAPassLineSaysTheRelaysItDropped() {
        var snapshot = NetworkDiagnosticsReport.Snapshot()
        snapshot.passes = [
            pass("20:29:50", clock: 1000, took: 0.0042, udp: (6, 8), added: 0, connected: 3),
            pass("20:29:53", clock: 1003, took: 0.0011, udp: (8, 8), added: 2, dropped: 0),
            pass("20:29:56", clock: 1006, fastOnly: true, took: 0.0011, udp: (2, 2), added: 2, resting: 2, dropped: 2,
                 droppedKeys: ["1A2B3C4D", "5E6F7A8B"]),
        ]
        let lines = NetworkDiagnosticsReport.format(snapshot, timeZone: zone).components(separatedBy: "\n")

        XCTAssertEqual(lines.filter { $0.hasPrefix("pass=") }, [
            "pass=20:29:50 gap=- kind=full took_ms=4 udp=6/8 relays_added=0 connected=3 settling=0 resting=0",
            "pass=20:29:53 gap=3s kind=full took_ms=1 udp=8/8 relays_added=2 connected=0 settling=0 resting=0 dropped=0",
            "pass=20:29:56 gap=3s kind=fast took_ms=1 udp=2/2 relays_added=2 connected=0 settling=0 resting=2 dropped=2"
                + " dropped_keys=1A2B3C4D,5E6F7A8B",
        ])
    }

    /// Support sees tiers and ports: neither the relays' addresses nor anything of the device's own.
    func testTheReportHoldsNoAddress() {
        var snapshot = NetworkDiagnosticsReport.Snapshot()
        snapshot.relays = reportRelays(OCTBootstrapPlanner.relayDiagnostics(inReport: report, nodes: nodes))
        let text = NetworkDiagnosticsReport.format(snapshot)

        XCTAssertTrue(text.contains("relays=5\n"), text)
        for address in ["95.181.230.108", "2a03:c980:db:5d", "203.0.113.9", "198.51.100.7", "error in ipv6", "ip="] {
            XCTAssertFalse(text.contains(address), "the report names \(address)")
        }
    }

    /// An empty value from a library or the system still makes one line.
    func testAnEmptyOrBrokenValueStaysOnItsLine() {
        var snapshot = NetworkDiagnosticsReport.Snapshot()
        snapshot.device = ""
        snapshot.toxcore = "0.2\n.19"
        let text = NetworkDiagnosticsReport.format(snapshot)

        XCTAssertTrue(text.contains("\ndevice=unknown\n"), text)
        XCTAssertTrue(text.contains("\ntoxcore=0.2 .19\n"), text)
        XCTAssertTrue(text.contains("\ninternet=unknown\n"), text)
    }

    func testSpansAreWrittenAsOnAndroid() {
        XCTAssertEqual(NetworkDiagnosticsReport.duration(0), "0s")
        XCTAssertEqual(NetworkDiagnosticsReport.duration(45.9), "45s")
        XCTAssertEqual(NetworkDiagnosticsReport.duration(190), "3m10s")
        XCTAssertEqual(NetworkDiagnosticsReport.duration(3720), "1h02m")
        XCTAssertEqual(NetworkDiagnosticsReport.duration(183_600), "2d03h")
        XCTAssertEqual(NetworkDiagnosticsReport.duration(-1), "unknown")
    }

    func testTheReportTellsTheAppTheSystemAndToxcore() {
        let collected = expectation(description: "the report came")
        var text = ""
        NetworkDiagnosticsReport.collect {
            text = $0
            collected.fulfill()
        }
        wait(for: [collected], timeout: 10)

        XCTAssertTrue(text.hasPrefix("--- khandaq network diagnostics ---\n"), text)
        XCTAssertTrue(text.contains("\nios=\(UIDevice.current.systemVersion)\n"), text)
        XCTAssertTrue(text.contains("\ntoxcore=\(OCTTox.version() ?? "")\n"), text)
        XCTAssertNotNil(text.range(of: "\nrestricted=(no episodes=|yes for=)", options: .regularExpression), text)
        XCTAssertTrue(text.contains("\n--- relays ---\n"), text)
        XCTAssertTrue(text.contains("\n--- passes, the last "), text)
    }

    // MARK: - The Network screen

    private func views(under view: UIView) -> [UIView] {
        return view.subviews.flatMap { [$0] + views(under: $0) }
    }

    func testCopyDiagnosticsPutsTheReportOnTheClipboardItIsGiven() throws {
        var copied: [String] = []
        let controller = AirNetworkController(theme: ThemeAppearance.resolvedTheme(),
                                              state: { .connecting },
                                              reconnect: {},
                                              diagnostics: { done in done("--- khandaq network diagnostics ---\n") },
                                              copy: { copied.append($0) })
        controller.loadViewIfNeeded()
        let row = try XCTUnwrap(views(under: controller.view).first {
            $0.accessibilityIdentifier == "air.network.copy-diagnostics"
        } as? UIControl)

        XCTAssertEqual(row.accessibilityLabel, String(localized: "air_network_copy_diagnostics"))
        row.sendActions(for: .touchUpInside)

        XCTAssertEqual(copied, ["--- khandaq network diagnostics ---\n"])
        assertTranslated(["air_network_copy_diagnostics", "air_network_diagnostics_copied"])
    }
}
