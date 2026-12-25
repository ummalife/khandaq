// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (wave 2, C2, docs/NETWORK.md rules 15 to 20): relays that stall. Offline, every pass that runs, a slow one of
 the restricted-network mode too, has toxcore drop the relays that keep stalling, and only then reads the report it is
 planned on; online no pass drops. Every start over has toxcore forget the stalls: another network and Connect again
 every time, the app in front and a push wake at most once per 5 minutes; a pass on the tox queue that meets a start
 over on the main thread makes the forget first, or rests nothing it drops. Every call to toxcore is made on the tox
 queue. objcTox's bootstrap submanager runs on a stand-in for toxcore; OCTTox reads the keys of a drop.
 */
final class BootstrapStalledRelaysTests: XCTestCase {
    /// A key whose first 8 digits are its own: those are what the diagnostics show.
    private func key(_ number: Int) -> String {
        return String(format: "A1B2%04X", number) + String(repeating: "0", count: 56)
    }

    private func nodes(_ count: Int) -> [OCTNode] {
        return (1...count).map {
            OCTNode(ipv4Host: "203.0.113.\($0)", ipv6Host: nil, udpPort: 33445,
                    tcpPorts: [NSNumber(value: 443), NSNumber(value: 3389)], publicKey: key($0), tier: "hosting",
                    asn: "\($0)", fast: true)
        }
    }

    /// The bootstrap submanager on `toxcore`, with `count` nodes of the fast set for its list.
    private func makeBootstrap(_ toxcore: StallingToxcore, nodes count: Int = 3) -> OCTSubmanagerBootstrapImpl {
        let bootstrap = OCTSubmanagerBootstrapImpl()
        bootstrap.setValue(toxcore.profile, forKey: "dataSource")
        bootstrap.setValue(true, forKey: "predefinedNodesRead")
        bootstrap.setValue(nodes(count), forKey: "predefinedNodes")
        return bootstrap
    }

    private func forgets(_ toxcore: StallingToxcore) -> Int {
        return toxcore.calls.filter { $0 == "forget" }.count
    }

    /// The last pass "Copy diagnostics" keeps, by key: the test bundle has a copy of objcTox of its own.
    private func lastPass(_ bootstrap: OCTSubmanagerBootstrapImpl, _ field: String) -> Any? {
        let log = bootstrap.value(forKey: "passLog") as? NSObject
        let passes = log?.perform(NSSelectorFromString("passes"))?.takeUnretainedValue() as? [NSObject]
        return passes?.last?.value(forKey: field)
    }

    // MARK: - Rule 7 and Use IPv6 (NET-04)

    /// KHANDAQ (NET-04, docs/NETWORK.md rule 7): with Use IPv6 off toxcore has an IPv4 socket, and a pass hands it the
    /// IPv4 address of each node alone, on a path without an IPv4 route and beside a global IPv6 address too, as the
    /// desktop and Android do; with it on, the families are as they were. The families are decided apart from the path
    /// monitor, whose first report would race a pass made at once.
    func testWithIPv6OffAPassHandsToxcoreIPv4Alone() {
        let families = { (ipv6: Bool, proxied: Bool, ipv6OnlyPath: Bool, globalIPv6: Bool) -> OCTBootstrapFamilies in
            OCTSubmanagerBootstrapImpl.families(ipv6: ipv6, proxied: proxied, ipv6OnlyPath: ipv6OnlyPath,
                                                globalIPv6: globalIPv6)
        }
        for proxied in [false, true] {
            for ipv6OnlyPath in [false, true] {
                for globalIPv6 in [false, true] {
                    XCTAssertEqual(families(false, proxied, ipv6OnlyPath, globalIPv6), .onlyV4, "IPv6 off: IPv4 alone")
                    // Rule 7: through a proxy IPv4 first, whatever the network.
                    XCTAssertEqual(families(true, true, ipv6OnlyPath, globalIPv6), .proxied)
                }
            }
        }
        XCTAssertEqual(families(true, false, true, false), .onlyV6)
        XCTAssertEqual(families(true, false, true, true), .onlyV6)
        XCTAssertEqual(families(true, false, false, true), .both)
        XCTAssertEqual(families(true, false, false, false), .onlyV4)

        // A pass with IPv6 off hands toxcore the IPv4 address alone, whatever the path says.
        let toxcore = StallingToxcore()
        let bootstrap = OCTSubmanagerBootstrapImpl()
        XCTAssertEqual(bootstrap.value(forKey: "ipv6Enabled") as? Bool, true, "on until the manager says")
        bootstrap.setValue(toxcore.profile, forKey: "dataSource")
        bootstrap.setValue(true, forKey: "predefinedNodesRead")
        bootstrap.setValue([OCTNode(ipv4Host: "203.0.113.7", ipv6Host: "2001:db8::7", udpPort: 33445,
                                    tcpPorts: [NSNumber(value: 443)], publicKey: key(7), tier: "ru", asn: "7",
                                    fast: true)], forKey: "predefinedNodes")
        // The path monitor reports on its queue once it starts: its report comes first, then the path is set by hand.
        let reported = expectation(description: "the first report of the path")
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) {
            reported.fulfill()
        }
        wait(for: [reported], timeout: 5)
        (bootstrap.value(forKey: "resolverQueue") as? DispatchQueue)?.sync {}
        bootstrap.setValue(false, forKey: "ipv6Enabled")
        bootstrap.setValue(true, forKey: "ipv6OnlyPath")

        bootstrap.performKhandaqBootstrapBurst()

        XCTAssertEqual(toxcore.udpHosts, ["203.0.113.7"])
        XCTAssertEqual(toxcore.calls.filter { $0.hasPrefix("relay ") }, ["relay 203.0.113.7:443"])
    }

    // MARK: - Rules 16 and 17: the drop of a pass

    /// Offline, a pass has toxcore drop first and only then reads the report it is planned on: a relay toxcore dropped
    /// while it still listed it connected is neither counted connected nor waited for, and it rests, while a relay
    /// toxcore took from a friend does not. The pass says what toxcore dropped.
    func testOfflineAPassDropsFirstAndIsPlannedOnTheReportAfterTheDrop() {
        let toxcore = StallingToxcore()
        let bootstrap = makeBootstrap(toxcore)
        toxcore.connectedHosts = ["203.0.113.1"]
        toxcore.stalled = [(key(1), "203.0.113.1"), ("C0FFEE01" + String(repeating: "0", count: 56), "198.51.100.9")]

        bootstrap.performKhandaqBootstrapBurst()

        XCTAssertEqual(Array(toxcore.calls.prefix(3)), ["report", "drop", "report"], "\(toxcore.calls)")
        XCTAssertFalse(toxcore.calls.contains { $0.hasPrefix("relay 203.0.113.1:") }, "the dropped relay rests")
        XCTAssertEqual(toxcore.calls.filter { $0.hasPrefix("relay ") }, ["relay 203.0.113.2:443", "relay 203.0.113.3:443"])
        XCTAssertEqual(lastPass(bootstrap, "connected") as? Int, 0)
        XCTAssertEqual(lastPass(bootstrap, "resting") as? Int, 1)
        XCTAssertEqual(lastPass(bootstrap, "dropped") as? Int, 2)
        XCTAssertEqual(lastPass(bootstrap, "droppedKeys") as? [String], ["A1B20001", "C0FFEE01"])
        XCTAssertEqual(toxcore.offQueue, [])
    }

    /// The slow passes of the restricted-network mode drop first too. A pass the slow pace skips is none: it reads the
    /// report for the pace, and drops nothing.
    func testTheSlowPassOfTheRestrictedNetworkDropsFirstAndASkippedOneDropsNothing() {
        let toxcore = StallingToxcore()
        let bootstrap = makeBootstrap(toxcore)
        toxcore.connectedHosts = ["203.0.113.1"]
        toxcore.stalled = [(key(1), "203.0.113.1")]

        bootstrap.passPace = { _ in .skip }
        bootstrap.performKhandaqBootstrapBurst()
        XCTAssertEqual(toxcore.calls, ["report"])

        bootstrap.passPace = { _ in .fastOnly }
        bootstrap.rebootstrapOnNetworkChange()
        XCTAssertEqual(Array(toxcore.calls.prefix(4)), ["report", "report", "drop", "report"], "\(toxcore.calls)")
        XCTAssertEqual(lastPass(bootstrap, "fastOnly") as? Bool, true)
        XCTAssertEqual(lastPass(bootstrap, "connected") as? Int, 0)
        XCTAssertEqual(lastPass(bootstrap, "resting") as? Int, 1)
        XCTAssertEqual(lastPass(bootstrap, "dropped") as? Int, 1)
        XCTAssertEqual(toxcore.offQueue, [])
    }

    /// Online no pass drops: a friend may be online through a relay that stalled. The pass reads the report once.
    func testOnlineNoPassDrops() {
        let toxcore = StallingToxcore()
        let bootstrap = makeBootstrap(toxcore)
        toxcore.connectedHosts = ["203.0.113.1"]
        toxcore.stalled = [(key(1), "203.0.113.1")]

        for status in [OCTToxConnectionStatus.TCP, .UDP] {
            toxcore.connectionStatus = status
            bootstrap.performKhandaqBootstrapBurst()
        }

        XCTAssertEqual(toxcore.calls.filter { !$0.hasPrefix("relay ") && $0 != "udp" }, ["report", "report"])
        XCTAssertEqual(lastPass(bootstrap, "connected") as? Int, 1)
        XCTAssertEqual(lastPass(bootstrap, "dropped") as? Int, -1)
        XCTAssertEqual(lastPass(bootstrap, "droppedKeys") as? [String], [])
    }

    /// Rule 20: the passes of the loop, of the offline timer and of the burst make every call to toxcore on the tox
    /// queue, the drop among them.
    func testEveryPassCallsToxcoreOnTheToxQueue() {
        let toxcore = StallingToxcore()
        let bootstrap = makeBootstrap(toxcore)
        bootstrap.configure()

        bootstrap.rebootstrapOnNetworkChange()
        toxcore.onToxQueue { toxcore.offlineRebootstrapHandler?() }
        bootstrap.performKhandaqBootstrapBurst()

        XCTAssertEqual(toxcore.calls.filter { $0 == "drop" }.count, 3, "\(toxcore.calls)")
        XCTAssertEqual(toxcore.offQueue, [])
    }

    // MARK: - Rule 19: the start overs

    /// Every start over has toxcore forget the stalls, on the tox queue, before the pass that comes with it: another
    /// network and Connect again every time, the app in front and a push wake at most once per 5 minutes, counted from
    /// the last start over of any kind (ReconnectBackoffCoordinator, rule 13).
    func testEveryStartOverForgetsTheStallsAWakeAtMostOncePerFiveMinutes() {
        var now: TimeInterval = 1_000
        let coordinator = ReconnectBackoffCoordinator(clock: { now })
        let restricted = RestrictedNetworkMode(clock: { now }, random: { 0.5 })
        let toxcore = StallingToxcore()
        let bootstrap = makeBootstrap(toxcore)
        var forgets: Int {
            return toxcore.calls.filter { $0 == "forget" }.count
        }

        XCTAssertTrue(coordinator.startOverIfOffline(.foreground, status: .none, bootstrap: bootstrap, restricted: restricted))
        XCTAssertEqual(Array(toxcore.calls.prefix(3)), ["forget", "report", "drop"], "the forget comes first")

        now = 1_100
        coordinator.startOverIfOffline(.pushWake, status: .none, bootstrap: bootstrap, restricted: restricted)
        coordinator.startOverIfOffline(.foreground, status: .none, bootstrap: bootstrap, restricted: restricted)
        XCTAssertEqual(forgets, 1, "less than 5 minutes after the app came to the front")

        coordinator.startRelaysOver(bootstrap, newNetwork: true)
        XCTAssertEqual(forgets, 2, "another network")
        now = 1_101
        coordinator.startRelaysOver(bootstrap, newNetwork: false)
        XCTAssertEqual(forgets, 3, "Connect again")

        now = 1_400
        coordinator.startOverIfOffline(.pushWake, status: .none, bootstrap: bootstrap, restricted: restricted)
        XCTAssertEqual(forgets, 3, "the 5 minutes count from Connect again")
        now = 1_401
        coordinator.startOverIfOffline(.pushWake, status: .none, bootstrap: bootstrap, restricted: restricted)
        XCTAssertEqual(forgets, 4, "a push wake 5 minutes after")
        now = 1_701
        coordinator.startOverIfOffline(.foreground, status: .none, bootstrap: bootstrap, restricted: restricted)
        XCTAssertEqual(forgets, 5, "the app in front 5 minutes after")

        XCTAssertFalse(coordinator.startOverIfOffline(.foreground, status: .UDP, bootstrap: bootstrap, restricted: restricted))
        XCTAssertEqual(forgets, 5, "online nothing starts over")
        XCTAssertEqual(toxcore.offQueue, [])
    }

    // MARK: - Rule 19: a start over and a pass that meet

    /// A start over on the main thread while toxcore drops on the tox queue, after the pass read the count of start
    /// overs: that start over lifted every rest, those of this drop too, so the dropped relay is tried again with the
    /// others. Its forget is made by its block, after the pass.
    func testAStartOverWhileToxcoreDropsRestsNothingOfThatDrop() {
        let toxcore = StallingToxcore()
        let bootstrap = makeBootstrap(toxcore)
        toxcore.connectedHosts = ["203.0.113.1"]
        toxcore.stalled = [(key(1), "203.0.113.1")]
        toxcore.meanwhile = { bootstrap.startRelaysOver(onNewNetwork: true) }

        bootstrap.performKhandaqBootstrapBurst()

        XCTAssertEqual(lastPass(bootstrap, "dropped") as? Int, 1)
        XCTAssertEqual(lastPass(bootstrap, "resting") as? Int, 0, "the start over lifted its rest")
        XCTAssertTrue(toxcore.calls.contains("relay 203.0.113.1:443"), "\(toxcore.calls)")
        XCTAssertEqual(forgets(toxcore), 1)
        XCTAssertEqual(toxcore.calls.last, "forget", "the block of the start over, after the pass")
        XCTAssertEqual(toxcore.offQueue, [])
    }

    /// A pass that waits on the serial tox queue when the passes start over runs before the forget block: it finds the
    /// forget due and makes it first, so it drops nothing by the stalls of the old network (toxcore counts no stall for
    /// 60 s after a forget). The block finds the forget made: one per start over, of either kind.
    func testAPassQueuedBeforeTheForgetOfAStartOverMakesItFirstAndDropsNothing() {
        let startOvers: [(String, (OCTSubmanagerBootstrapImpl) -> Void)] = [
            ("another network", { $0.startRelaysOver(onNewNetwork: true) }),
            ("a wake", { $0.forgetRelayFailures() }),
        ]

        for (name, startOver) in startOvers {
            let toxcore = StallingToxcore()
            let bootstrap = makeBootstrap(toxcore)
            toxcore.connectedHosts = ["203.0.113.1"]
            toxcore.stalled = [(key(1), "203.0.113.1")]
            toxcore.held = true

            bootstrap.performKhandaqBootstrapBurst()
            startOver(bootstrap)
            XCTAssertEqual(toxcore.calls, [], name)

            toxcore.runNext()
            XCTAssertEqual(Array(toxcore.calls.prefix(4)), ["report", "forget", "drop", "report"],
                           "\(name): \(toxcore.calls)")
            XCTAssertEqual(lastPass(bootstrap, "dropped") as? Int, 0, name)
            XCTAssertEqual(lastPass(bootstrap, "resting") as? Int, 0, name)

            toxcore.drain()
            XCTAssertEqual(forgets(toxcore), 1, "\(name): the block finds the forget made")
            XCTAssertEqual(toxcore.offQueue, [], name)
        }
    }

    /// The forget is due before the planner counts the start over: a pass the tox queue runs right after that count,
    /// one queued before the forget block, makes the forget first and drops nothing by the stalls of the old network.
    func testAPassRightAfterThePlannerCountedAStartOverFindsTheForgetDue() {
        let startOvers: [(String, (OCTSubmanagerBootstrapImpl) -> Void)] = [
            ("another network", { $0.startRelaysOver(onNewNetwork: true) }),
            ("Reconnect", { $0.startRelaysOver(onNewNetwork: false) }),
            ("a wake", { $0.forgetRelayFailures() }),
        ]

        for (name, startOver) in startOvers {
            let toxcore = StallingToxcore()
            let bootstrap = makeBootstrap(toxcore)
            let planner = MeetingPlanner()
            bootstrap.setValue(planner, forKey: "planner")
            toxcore.connectedHosts = ["203.0.113.1"]
            toxcore.stalled = [(key(1), "203.0.113.1")]
            toxcore.held = true
            bootstrap.performKhandaqBootstrapBurst()
            planner.afterStartOver = { toxcore.runNext() }

            startOver(bootstrap)

            XCTAssertEqual(Array(toxcore.calls.prefix(3)), ["report", "forget", "drop"], "\(name): \(toxcore.calls)")
            XCTAssertEqual(lastPass(bootstrap, "dropped") as? Int, 0, name)
            XCTAssertEqual(lastPass(bootstrap, "resting") as? Int, 0, name)
            toxcore.drain()
            XCTAssertEqual(forgets(toxcore), 1, name)
        }
    }

    /// A pass reads the count of start overs before it makes a due forget: a start over on the main thread right as it
    /// reads it has its forget made first in that pass, which drops nothing by the stalls of the old network.
    func testAStartOverRightAsAPassReadsTheCountIsForgottenFirst() {
        let toxcore = StallingToxcore()
        let bootstrap = makeBootstrap(toxcore)
        let planner = MeetingPlanner()
        bootstrap.setValue(planner, forKey: "planner")
        toxcore.connectedHosts = ["203.0.113.1"]
        toxcore.stalled = [(key(1), "203.0.113.1")]
        planner.beforeCount = { bootstrap.startRelaysOver(onNewNetwork: true) }

        bootstrap.performKhandaqBootstrapBurst()

        XCTAssertEqual(Array(toxcore.calls.prefix(3)), ["report", "forget", "drop"], "\(toxcore.calls)")
        XCTAssertEqual(lastPass(bootstrap, "dropped") as? Int, 0)
        XCTAssertEqual(lastPass(bootstrap, "resting") as? Int, 0)
        XCTAssertEqual(forgets(toxcore), 1, "the block finds it made")
    }

    /// Online a pass neither drops nor makes a due forget: friends ride on those relays. The forget stays due for its
    /// block, or for the next offline pass should that come first.
    func testAnOnlinePassNeitherDropsNorForgets() {
        let toxcore = StallingToxcore()
        let bootstrap = makeBootstrap(toxcore)
        toxcore.connectedHosts = ["203.0.113.1"]
        toxcore.stalled = [(key(1), "203.0.113.1")]
        toxcore.connectionStatus = .TCP
        toxcore.held = true

        bootstrap.performKhandaqBootstrapBurst()
        bootstrap.startRelaysOver(onNewNetwork: false)
        toxcore.runNext()
        XCTAssertFalse(toxcore.calls.contains("forget"), "\(toxcore.calls)")
        XCTAssertFalse(toxcore.calls.contains("drop"))
        toxcore.runNext()
        XCTAssertEqual(forgets(toxcore), 1, "its block")

        toxcore.stalled = [(key(2), "203.0.113.2")]
        bootstrap.performKhandaqBootstrapBurst()
        bootstrap.performKhandaqBootstrapBurst()
        bootstrap.forgetRelayFailures()
        toxcore.runNext()
        XCTAssertEqual(forgets(toxcore), 1, "online the forget stays due")
        toxcore.connectionStatus = .none
        toxcore.runNext()
        XCTAssertEqual(forgets(toxcore), 2, "the next offline pass")
        XCTAssertEqual(lastPass(bootstrap, "dropped") as? Int, 0, "after the forget")
        toxcore.drain()
        XCTAssertEqual(forgets(toxcore), 2, "the block finds it made")
        XCTAssertEqual(toxcore.calls.filter { $0 == "drop" }.count, 1)
        XCTAssertEqual(toxcore.offQueue, [])
    }

    // MARK: - Rule 67: the relays at a return to the screen

    /// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 67): back on the screen after more than 30 s,
    /// toxcore forgets the stalls, on the tox queue, before the pass of the return; and that pass no longer takes
    /// toxcore's word that our node is online: 3 connected relays let it add 2 others. It drops nothing: online
    /// friends ride on them.
    func testAReturnForgetsTheStallsAndThePassAddsTwoBesideThreeConnectedRelays() {
        let toxcore = StallingToxcore()
        let bootstrap = makeBootstrap(toxcore, nodes: 6)
        toxcore.connectedHosts = ["203.0.113.1", "203.0.113.2", "203.0.113.3"]
        toxcore.connectionStatus = .TCP

        bootstrap.performKhandaqBootstrapBurst()
        XCTAssertFalse(toxcore.calls.contains { $0.hasPrefix("relay ") }, "online, three are enough: \(toxcore.calls)")

        let before = toxcore.calls.count
        bootstrap.checkRelaysAfterReturn()
        bootstrap.performKhandaqBootstrapBurst()
        let calls = Array(toxcore.calls.dropFirst(before))
        XCTAssertEqual(calls.first, "forget", "the forget comes before the pass: \(calls)")
        XCTAssertEqual(calls.filter { $0.hasPrefix("relay ") }, ["relay 203.0.113.4:443", "relay 203.0.113.5:443"])
        XCTAssertFalse(calls.contains("drop"), "online no pass drops")
        XCTAssertEqual(toxcore.offQueue, [])
    }

    // MARK: - The keys of a drop

    /// OCTTox has room for the key of every relay toxcore's report of its relays can list, 1000, and reads each in
    /// toxcore's order in upper-case hex, as nodes.json and the passes give keys. A drop of more gives the keys toxcore
    /// wrote. A real toxcore that holds no relay drops none, and forgets.
    func testADropGivesTheKeyOfEveryRelayToxcoreDropped() throws {
        let options = OCTToxOptions()
        options.udpEnabled = false
        options.ipv6Enabled = false
        options.localDiscoveryEnabled = false

        let own = try OCTTox(options: options, savedData: nil)
        XCTAssertEqual(own.dropStalledTCPRelays(), [])
        own.forgetTCPRelayStalls()

        let stalling = try DroppingTox(options: options, savedData: nil)
        stalling.held = 3
        XCTAssertEqual(stalling.dropStalledTCPRelays(), (0..<3).map { DroppingTox.key($0) })

        stalling.held = 1000
        let keys = stalling.dropStalledTCPRelays()
        XCTAssertEqual(keys.count, 1000, "room for every relay the report can list")
        XCTAssertEqual(keys.last, DroppingTox.key(999))
        XCTAssertEqual(Set(keys).count, 1000)

        stalling.held = 1005
        XCTAssertEqual(stalling.dropStalledTCPRelays().count, Int(stalling.room))
    }
}

/// toxcore as the passes of the bootstrap submanager see it: what it was asked, in order, and what off the tox queue.
private final class StallingToxcore: NSObject {
    /// Each call, in order: "report", "drop", "forget", "udp", "relay <host>:<port>".
    private(set) var calls: [String] = []
    /// The hosts of the UDP bootstraps, in order.
    private(set) var udpHosts: [String] = []
    /// The calls made off the tox queue.
    private(set) var offQueue: [String] = []
    /// The relays toxcore lists for our own connections, by host.
    var connectedHosts: [String] = []
    /// What the next drop gives: the key of each relay, and its host, which leaves connectedHosts.
    var stalled: [(key: String, host: String)] = []
    @objc var connectionStatus: OCTToxConnectionStatus = .none
    @objc var offlineRebootstrapHandler: (() -> Void)?
    /// What the main thread does while toxcore drops, once.
    var meanwhile: (() -> Void)?
    /// The tox queue is busy: what is queued on it waits for runNext() or drain().
    var held = false
    private(set) lazy var profile = StallingProfile(tox: self)
    private var onQueue = false
    /// The blocks that wait for the tox queue, in order: a serial queue runs one after the other.
    private var waiting: [() -> Void] = []

    /// Runs `block` as OCTTox runs one on its tox queue; what it queues there runs after it, unless the queue is held.
    func onToxQueue(_ block: () -> Void) {
        let was = onQueue
        onQueue = true
        block()
        onQueue = was
        if !was && !held {
            drain()
        }
    }

    /// Runs the block that waited longest on the tox queue.
    func runNext() {
        guard !waiting.isEmpty else {
            return
        }
        let block = waiting.removeFirst()
        let was = onQueue
        onQueue = true
        block()
        onQueue = was
    }

    /// Runs every block that waits on the tox queue, those queued meanwhile too.
    func drain() {
        while !waiting.isEmpty {
            runNext()
        }
    }

    private func record(_ call: String) {
        calls.append(call)
        if !onQueue {
            offQueue.append(call)
        }
    }

    @objc(performBlockOnToxQueue:)
    func performBlock(onToxQueue block: @escaping () -> Void) {
        waiting.append(block)
        if !held && !onQueue {
            drain()
        }
    }

    @objc func resetOfflineRebootstrapTimer() {}

    @objc func connectedTCPRelaysReport() -> String {
        record("report")
        let lines = connectedHosts.map { "port=  443 ip=\($0)" }
        return (["FRS:================="] + lines + ["FRS:NUM:\(lines.count)", "GRP:=================", "GRP:NUM:0",
                                                    "END:================="]).joined(separator: "\n") + "\n"
    }

    @objc func dropStalledTCPRelays() -> [String] {
        record("drop")
        let dropped = stalled
        stalled = []
        connectedHosts.removeAll { host in dropped.contains { $0.host == host } }
        let then = meanwhile
        meanwhile = nil
        then?()
        return dropped.map { $0.key }
    }

    /// toxcore counts no stall for 60 s after a forget: the next drop drops none of those it counted before.
    @objc func forgetTCPRelayStalls() {
        record("forget")
        stalled = []
    }

    @objc(bootstrapFromHost:port:publicKey:error:)
    func bootstrap(fromHost host: String, port: OCTToxPort, publicKey: String, error: NSErrorPointer) -> Bool {
        record("udp")
        udpHosts.append(host)
        return true
    }

    @objc(addTCPRelayWithHost:port:publicKey:error:)
    func addTCPRelay(withHost host: String, port: OCTToxPort, publicKey: String, error: NSErrorPointer) -> Bool {
        record("relay \(host):\(port)")
        return true
    }
}

/// What the bootstrap submanager asks its manager for (OCTSubmanagerDataSource): the stand-in for toxcore.
private final class StallingProfile: NSObject {
    private unowned let tox: StallingToxcore
    private let center = NotificationCenter()

    init(tox: StallingToxcore) {
        self.tox = tox
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return tox.connectionStatus != .none
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return center
    }
}

/// The planner of the passes, with what the main thread and the tox queue do where a start over and a pass meet.
private final class MeetingPlanner: OCTBootstrapPlanner {
    /// Once, right after the planner counted a start over (forgetFailures, which startOver(onNewNetwork:) runs).
    var afterStartOver: (() -> Void)?
    /// Once, right before a pass reads the count of start overs.
    var beforeCount: (() -> Void)?

    override func forgetFailures() {
        super.forgetFailures()
        let then = afterStartOver
        afterStartOver = nil
        then?()
    }

    override func startOvers() -> UInt {
        let then = beforeCount
        beforeCount = nil
        then?()
        return super.startOvers()
    }
}

/// OCTTox on a toxcore that holds `held` relays that stalled and drops them all: it writes as many keys as it has room
/// for, and says how many it dropped.
private final class DroppingTox: OCTTox {
    var held: UInt32 = 0
    private(set) var room: UInt32 = 0

    static func key(_ index: Int) -> String {
        return String(format: "%02X", index % 256) + String(repeating: "AB", count: 29) + String(format: "%04X", index)
    }

    override func dropStalledTCPRelays(intoKeys keys: UnsafeMutablePointer<UInt8>, room: UInt32) -> UInt32 {
        self.room = room
        for index in 0..<Int(min(held, room)) {
            let bytes = (0..<32).map { UInt8(DroppingTox.key(index).dropFirst($0 * 2).prefix(2), radix: 16)! }
            for (offset, byte) in bytes.enumerated() {
                keys[index * 32 + offset] = byte
            }
        }
        return held
    }
}
