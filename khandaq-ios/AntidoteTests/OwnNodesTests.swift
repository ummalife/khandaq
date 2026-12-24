// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 53 to 59): a person's own bootstrap nodes on iOS beyond the shared
 vectors (OwnNodesVectorsTests). The file they are kept in, out of the backups, read again by the rules of the fields
 and removed by Erase everything; the core started with Only my nodes; the list handed to objcTox; what Copy
 diagnostics says of them. objcTox's passes on a stand-in for toxcore: their nodes first in every pass, the built-in
 list left out under Only my nodes, a changed list taken from the next pass, a name looked up for a later pass and
 never through the own proxy, the planner's count of the passes a relay did not answer, the logs that name a node by
 its port alone. The screens: row 6 and the row of the network screen, Only my nodes and its restart, Add a node, a
 node's sheet with its refusals, Delete and the question of the last node, Restore default network settings. Every
 file is the test's own: nothing here reads or writes the app's list.
 */
final class OwnNodesTests: XCTestCase {
    private static let keyA = String(repeating: "00112233445566778899AABBCCDDEEFF", count: 2)
    private static let keyB = String(repeating: "FFEEDDCCBBAA99887766554433221100", count: 2)

    private var folder: URL!
    /// The windows of the tests that push and pop (inWindow).
    private var windows: [UIWindow] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("own-nodes-\(UUID().uuidString)",
                                                                                isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
    }

    override func tearDown() {
        for window in windows {
            window.rootViewController = nil
            window.isHidden = true
        }
        windows = []
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    private func node(_ address: String, _ kind: OwnNodeKind = .ipv4, port: Int = 33445,
                      key: String = OwnNodesTests.keyA, tcpPort: Int = 0) -> OwnNode {
        return OwnNode(address: address, kind: kind, port: port, key: key, tcpPort: tcpPort)
    }

    /// The test's own Application Support.
    private var support: URL {
        return folder.appendingPathComponent("support", isDirectory: true)
    }

    private func store() -> OwnNodesStore {
        return OwnNodesStore(support: support)
    }

    // MARK: - Rule 59: where the list is kept

    /// The list and Only my nodes come back as kept, from own-nodes.json in Application Support, kept out of the
    /// backups of the system; nothing kept reads as no node.
    func testTheListIsKeptInApplicationSupportOutOfTheBackups() throws {
        let store = self.store()
        XCTAssertEqual(store.load(), .empty, "nothing kept yet")
        let kept = OwnNodesKept(nodes: [node("203.0.113.5", tcpPort: 443), node("2001:db8::7", .ipv6),
                                        node("node.example.org", .name, key: OwnNodesTests.keyB)], onlyMine: true)
        XCTAssertTrue(store.save(kept))
        XCTAssertEqual(store.load(), kept)
        XCTAssertEqual(store.url.lastPathComponent, "own-nodes.json")
        XCTAssertEqual(try store.url.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)
        let file = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(contentsOf: store.url)) as? [String: Any])
        XCTAssertEqual(Set(file.keys), ["onlyMine", "nodes"], "the switch and the four fields of each node alone")

        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        XCTAssertEqual(OwnNodesStore.app.url.path, appSupport.appendingPathComponent("own-nodes.json").path)
    }

    /// What the file holds is read again by the rules of the fields: a node that is none by them, a second of the same
    /// node and one past 8 are left out, and Only my nodes without a node is off. A file that cannot be read is none.
    func testWhatTheFileHoldsIsReadAgainByTheRulesOfTheFields() throws {
        let store = self.store()
        func entry(_ address: String, key: String = OwnNodesTests.keyA, tcpPort: Int = 0) -> [String: Any] {
            return ["address": address, "port": 33445, "key": key, "tcpPort": tcpPort]
        }
        func write(_ object: [String: Any]) throws {
            try FileManager.default.createDirectory(at: support, withIntermediateDirectories: true, attributes: nil)
            try JSONSerialization.data(withJSONObject: object).write(to: store.url)
        }
        let first = [entry("0.0.0.0"), entry("203.0.113.1", key: OwnNodesTests.keyA.lowercased(), tcpPort: 33445)]
        try write(["onlyMine": true, "nodes": first + (1...9).map { entry("203.0.113.\($0)") }])
        XCTAssertEqual(store.load(), OwnNodesKept(nodes: (1...8).map { node("203.0.113.\($0)") }, onlyMine: true))

        try write(["onlyMine": true, "nodes": [entry("0.0.0.0")]])
        XCTAssertEqual(store.load(), .empty, "no node: Only my nodes off")

        try Data("{\"onlyMine\":".utf8).write(to: store.url)
        XCTAssertEqual(store.load(), .empty, "a file cut short")
        try write(["nodes": "203.0.113.5"])
        XCTAssertEqual(store.load(), .empty, "a file of another shape")

        XCTAssertTrue(store.save(OwnNodesKept(nodes: [], onlyMine: true)))
        XCTAssertEqual(store.load(), .empty, "Only my nodes is kept off without a node")
    }

    /// Erase everything removes the list with the rest of Application Support: the address of one's own server can
    /// tell who one is.
    func testEraseEverythingRemovesTheList() throws {
        let store = self.store()
        XCTAssertTrue(store.save(OwnNodesKept(nodes: [node("203.0.113.5")], onlyMine: true)))
        XCTAssertTrue(FileManager.default.fileExists(atPath: store.url.path))
        let erase = LockErase(documents: folder.appendingPathComponent("documents"), support: support,
                              caches: folder.appendingPathComponent("caches"),
                              temporary: folder.appendingPathComponent("tmp"), shared: nil, defaultsDomain: nil,
                              keychain: MemoryKeychain(), resetsPush: false)
        XCTAssertTrue(erase.finish())
        XCTAssertFalse(FileManager.default.fileExists(atPath: store.url.path))
        XCTAssertEqual(store.load(), .empty)
    }

    // MARK: - Rules 54, 55 and 59: the core, objcTox and the diagnostics

    /// The core starts with Only my nodes, which leaves the built-in list and the save's nodes of the last run out,
    /// while the list holds a node and the switch is on; not otherwise.
    func testTheCoreStartsWithOnlyMyNodesWhileTheListHoldsANode() {
        let store = self.store()
        func onlyMine() -> Bool? {
            return OCTManagerConfiguration.configurationWithBaseDirectory(folder.path, ownNodes: store)?.ownNodesOnly
        }
        XCTAssertEqual(onlyMine(), false, "no list")
        store.save(OwnNodesKept(nodes: [node("203.0.113.5")], onlyMine: false))
        XCTAssertEqual(onlyMine(), false)
        store.save(OwnNodesKept(nodes: [node("203.0.113.5")], onlyMine: true))
        XCTAssertEqual(onlyMine(), true)
        store.save(OwnNodesKept(nodes: [], onlyMine: true))
        XCTAssertEqual(onlyMine(), false)
        XCTAssertFalse(OCTManagerConfiguration.default().ownNodesOnly, "off in objcTox's own configuration")
    }

    /// A change goes to objcTox for its next pass, in place of the list it had: an IPv6 address as one, an IPv4
    /// address or a name as the other, the relay on its TCP port, or on the port while it has none.
    func testTheListGoesToObjcToxInPlaceOfTheOneItHad() {
        let bootstrap = OCTSubmanagerBootstrapMock()
        OwnNodesKept(nodes: [node("198.51.100.1")], onlyMine: false).hand(to: bootstrap)
        OwnNodesKept(nodes: [node("203.0.113.5", tcpPort: 443), node("2001:db8::7", .ipv6),
                             node("node.example.org", .name, port: 3389, key: OwnNodesTests.keyB)],
                     onlyMine: true).hand(to: bootstrap)
        XCTAssertEqual(bootstrap.addedNodes.map { $0.ipv4Host }, ["203.0.113.5", nil, "node.example.org"])
        XCTAssertEqual(bootstrap.addedNodes.map { $0.ipv6Host }, [nil, "2001:db8::7", nil])
        XCTAssertEqual(bootstrap.addedNodes.map { $0.udpPort }, [33445, 33445, 3389])
        XCTAssertEqual(bootstrap.addedNodes.map { $0.tcpPorts.map { $0.intValue } }, [[443], [33445], [3389]])
        XCTAssertEqual(bootstrap.addedNodes.map { $0.publicKey },
                       [OwnNodesTests.keyA, OwnNodesTests.keyA, OwnNodesTests.keyB])
        OwnNodesKept.empty.hand(to: bootstrap)
        XCTAssertTrue(bootstrap.addedNodes.isEmpty, "no node: objcTox has none of them")
    }

    /// Copy diagnostics says how many nodes there are and whether Only my nodes is on, as Android writes it, and never
    /// an address or a key; the options a core starts with say the same in their own way.
    func testDiagnosticsSayTheCountAndOnlyMyNodesAlone() {
        var snapshot = NetworkDiagnosticsReport.Snapshot()
        snapshot.ownNodes = OwnNodesKept(nodes: [node("203.0.113.5"), node("node.example.org", .name)], onlyMine: true)
        let report = NetworkDiagnosticsReport.format(snapshot)
        XCTAssertTrue(report.contains("\nproxy=none\nown_nodes=2 only_mine=on\nrestricted="), report)
        for secret in ["203.0.113.5", "node.example.org", "00112233"] {
            XCTAssertFalse(report.contains(secret), secret)
        }
        XCTAssertEqual(OwnNodesKept(nodes: [node("203.0.113.5")], onlyMine: false).diagnostics,
                       "own_nodes=1 only_mine=off")
        XCTAssertEqual(OwnNodesKept(nodes: [], onlyMine: true).diagnostics, "own_nodes=0 only_mine=off")
        XCTAssertEqual(OwnNodesKept.optionsSummary(count: 2, onlyMine: true), "own_nodes=2 only_mine=1")
        XCTAssertEqual(OwnNodesKept.optionsSummary(count: 0, onlyMine: false), "own_nodes=0 only_mine=0")
    }

    /// Rule 58: the state of each node comes from what the passes report of it, with the switches as they are; with
    /// Only my nodes on, our node offline and every node silent the line of none answering stands. Reports of another
    /// list give no state; no session, our node online or Only my nodes off give no line, at once.
    func testTheStatesComeFromThePassesAndTheLineOfNoneAnsweringFromThem() {
        typealias Report = OwnNodesKept.Report
        let kept = OwnNodesKept(nodes: [node("203.0.113.5"), node("2001:db8::7", .ipv6),
                                        node("node.example.org", .name)], onlyMine: true)
        let off = NetworkSwitches(udp: false, ipv6: false, localNetwork: false)
        let silent = [Report(lookup: .found, connected: false, unanswered: 2),
                      Report(lookup: .found, connected: false, unanswered: 0),
                      Report(lookup: .notFound, connected: false, unanswered: 0)]
        let states = kept.states(from: silent, switches: off, ownProxy: false)
        XCTAssertEqual(states, [.noAnswer, .ipv6Off, .nameNotFound])
        XCTAssertTrue(OwnNodes.noneAnswers(onlyMine: kept.onlyMineInEffect, online: false, states: states ?? []))
        XCTAssertNil(kept.states(from: Array(silent.prefix(2)), switches: off, ownProxy: false), "another list")

        let on = NetworkSwitches(udp: true, ipv6: true, localNetwork: false)
        let proxied = kept.states(from: [Report(lookup: .found, connected: true, unanswered: 0),
                                         Report(lookup: .found, connected: false, unanswered: 1),
                                         Report(lookup: .pending, connected: false, unanswered: 0)],
                                  switches: on, ownProxy: true)
        XCTAssertEqual(proxied, [.connected, .trying, .nameThroughProxy])
        XCTAssertFalse(OwnNodes.noneAnswers(onlyMine: true, online: false, states: proxied ?? []))

        XCTAssertEqual(OwnNodeLookup(OCTOwnNodeLookup.found), .found)
        XCTAssertEqual(OwnNodeLookup(OCTOwnNodeLookup.pending), .pending)
        XCTAssertEqual(OwnNodeLookup(OCTOwnNodeLookup.notFound), .notFound)

        // objcTox holds no node yet, no session, our node online, Only my nodes off.
        let bootstrap = OCTSubmanagerBootstrapMock()
        let defaults = UserDefaultsManager()
        var answers: [Bool] = []
        kept.noneAnswer(from: bootstrap, defaults: defaults, online: false) { answers.append($0) }
        kept.noneAnswer(from: nil, defaults: defaults, online: false) { answers.append($0) }
        kept.noneAnswer(from: bootstrap, defaults: defaults, online: true) { answers.append($0) }
        OwnNodesKept(nodes: kept.nodes, onlyMine: false).noneAnswer(from: bootstrap, defaults: defaults,
                                                                    online: false) { answers.append($0) }
        XCTAssertEqual(answers, [false, false, false, false])
    }

    // MARK: - objcTox's passes (rules 54, 56, 57 and 59)

    private func builtIn(_ number: Int) -> OCTNode {
        return OCTNode(ipv4Host: "203.0.113.\(number)", ipv6Host: nil, udpPort: 33445, tcpPorts: [NSNumber(value: 443)],
                       publicKey: String(format: "B0%062X", number), tier: "ru", asn: "\(number)", fast: true)
    }

    /// The bootstrap submanager on `toxcore`, two nodes of the fast set for its built-in list, IPv4 alone whatever
    /// the network of the computer the tests run on (rule 7).
    private func makeBootstrap(_ toxcore: PassToxcore) -> OCTSubmanagerBootstrapImpl {
        let bootstrap = OCTSubmanagerBootstrapImpl()
        bootstrap.setValue(toxcore.profile, forKey: "dataSource")
        bootstrap.setValue(true, forKey: "predefinedNodesRead")
        bootstrap.setValue([builtIn(1), builtIn(2)], forKey: "predefinedNodes")
        bootstrap.setValue(false, forKey: "ipv6Enabled")
        return bootstrap
    }

    private func addOwnNode(_ bootstrap: OCTSubmanagerBootstrapImpl, _ host: String, key: String = OwnNodesTests.keyA) {
        bootstrap.addNode(withIpv4Host: host, ipv6Host: nil, udpPort: 33445, tcpPorts: [NSNumber(value: 3389)],
                          publicKey: key)
    }

    /// A full pass at once, as another network asks for one: the 2 seconds between two such do not hold it back.
    private func pass(_ bootstrap: OCTSubmanagerBootstrapImpl) {
        bootstrap.setValue(0, forKey: "lastUrgentRebootstrapTime")
        bootstrap.rebootstrapOnNetworkChange()
    }

    /// What the passes report of each node of the person's, in order (OCTOwnNodeReport), read by key: the test bundle
    /// has a copy of objcTox of its own.
    private func reports(_ bootstrap: OCTSubmanagerBootstrapImpl,
                         _ toxcore: PassToxcore) -> [(lookup: Int, connected: Bool, unanswered: Int)] {
        let made = bootstrap.perform(NSSelectorFromString("ownNodeReportsWithRelaysReport:"),
                                     with: toxcore.connectedTCPRelaysReport())
        let reports = made?.takeUnretainedValue() as? [NSObject] ?? []
        return reports.map {
            (lookup: ($0.value(forKey: "lookup") as? NSNumber)?.intValue ?? -1,
             connected: ($0.value(forKey: "connected") as? NSNumber)?.boolValue ?? false,
             unanswered: ($0.value(forKey: "unanswered") as? NSNumber)?.intValue ?? -1)
        }
    }

    /// Rule 54: the person's nodes come first in every pass, before the built-in list, for UDP and as relays: a full
    /// pass and the fast set of a start alike.
    func testTheirNodesComeFirstInEveryPass() {
        let toxcore = PassToxcore()
        let bootstrap = makeBootstrap(toxcore)
        addOwnNode(bootstrap, "198.51.100.7")
        pass(bootstrap)
        XCTAssertEqual(toxcore.udpHosts, ["198.51.100.7", "203.0.113.1", "203.0.113.2"])
        XCTAssertEqual(toxcore.relays, ["198.51.100.7:3389", "203.0.113.1:443", "203.0.113.2:443"])

        let burstToxcore = PassToxcore()
        let burst = makeBootstrap(burstToxcore)
        addOwnNode(burst, "198.51.100.7")
        burst.performKhandaqBootstrapBurst()
        XCTAssertEqual(burstToxcore.udpHosts.first, "198.51.100.7")
        XCTAssertEqual(burstToxcore.relays.first, "198.51.100.7:3389")
    }

    /// Rule 54: under Only my nodes no node of the built-in list reaches toxcore, in a full pass, the fast set of a
    /// start or a pass of the offline timer, and nodes.json is not read; without a node of the person's, no pass
    /// gives toxcore anything.
    func testOnlyMyNodesLeavesTheBuiltInListOutOfEveryPass() {
        let toxcore = PassToxcore()
        let bootstrap = makeBootstrap(toxcore)
        bootstrap.configure()
        bootstrap.setValue(true, forKey: "ownNodesOnly")
        addOwnNode(bootstrap, "198.51.100.7")
        pass(bootstrap)
        toxcore.offlineRebootstrapHandler?()
        bootstrap.performKhandaqBootstrapBurst()
        XCTAssertFalse(toxcore.udpHosts.isEmpty)
        XCTAssertEqual(Set(toxcore.udpHosts), ["198.51.100.7"])
        XCTAssertEqual(Set(toxcore.relays), ["198.51.100.7:3389"])

        bootstrap.removeAddedNodes()
        toxcore.clear()
        pass(bootstrap)
        toxcore.offlineRebootstrapHandler?()
        XCTAssertEqual(toxcore.udpHosts, [])
        XCTAssertEqual(toxcore.relays, [])

        let unread = OCTSubmanagerBootstrapImpl()
        unread.setValue(true, forKey: "ownNodesOnly")
        unread.addPredefinedNodes()
        XCTAssertEqual(unread.value(forKey: "predefinedNodesRead") as? Bool, false, "nodes.json is not read")
    }

    /// Rule 54: a changed list is taken from the next pass: objcTox forgets the nodes it had and takes the new ones,
    /// an address without the spaces around it.
    func testAChangedListIsTakenFromTheNextPass() {
        let toxcore = PassToxcore()
        let bootstrap = makeBootstrap(toxcore)
        addOwnNode(bootstrap, "198.51.100.7")
        pass(bootstrap)
        XCTAssertEqual(toxcore.udpHosts.first, "198.51.100.7")

        bootstrap.removeAddedNodes()
        addOwnNode(bootstrap, " 198.51.100.8 ", key: OwnNodesTests.keyB)
        toxcore.clear()
        pass(bootstrap)
        XCTAssertEqual(toxcore.udpHosts, ["198.51.100.8", "203.0.113.1", "203.0.113.2"])
        XCTAssertEqual(reports(bootstrap, toxcore).count, 1, "the new list alone")
    }

    /// Rule 57: a name is looked up when a pass needs it, on the resolver's queue, and a pass never waits: the first
    /// pass leaves the node out, a later one takes the first IPv4 address found. What was found is used without a new
    /// lookup, and forgotten on another network; through the own proxy a name is neither looked up nor used. Rule 58:
    /// the passes report the lookup, and whether toxcore lists the node's relay connected.
    func testANameIsLookedUpForALaterPassAndNeverThroughTheOwnProxy() {
        let queue = DispatchQueue(label: "own-nodes-tests.lookups")
        let lookups = Lookups(answer: ["2001:db8::9", "198.51.100.9", "198.51.100.10"])
        let toxcore = PassToxcore()
        let bootstrap = makeBootstrap(toxcore)
        bootstrap.setValue(OCTBootstrapNameResolver(queue: queue) { lookups.lookUp($0) }, forKey: "nameResolver")
        addOwnNode(bootstrap, " Node.Example.ORG. ")

        queue.suspend()
        pass(bootstrap)
        XCTAssertEqual(toxcore.udpHosts, ["203.0.113.1", "203.0.113.2"], "nothing found yet: the pass goes on")
        XCTAssertEqual(reports(bootstrap, toxcore).map { $0.lookup }, [OCTOwnNodeLookup.pending.rawValue])
        queue.resume()
        queue.sync {}
        XCTAssertEqual(lookups.names, ["node.example.org"])

        toxcore.clear()
        pass(bootstrap)
        XCTAssertEqual(toxcore.udpHosts, ["198.51.100.9", "203.0.113.1", "203.0.113.2"])
        XCTAssertEqual(toxcore.relays.first, "198.51.100.9:3389")
        queue.sync {}
        XCTAssertEqual(lookups.names.count, 1, "found less than 30 minutes ago: not looked up again")
        toxcore.connectedHosts = ["198.51.100.9"]
        let found = reports(bootstrap, toxcore)
        XCTAssertEqual(found.map { $0.lookup }, [OCTOwnNodeLookup.found.rawValue])
        XCTAssertEqual(found.map { $0.connected }, [true])

        bootstrap.startRelaysOver(onNewNetwork: true)
        XCTAssertEqual(reports(bootstrap, toxcore).map { $0.lookup }, [OCTOwnNodeLookup.pending.rawValue],
                       "another network forgets what was found")
        pass(bootstrap)
        queue.sync {}
        XCTAssertEqual(lookups.names.count, 2)

        let proxiedToxcore = PassToxcore()
        let proxied = makeBootstrap(proxiedToxcore)
        let proxiedLookups = Lookups(answer: ["198.51.100.9"])
        proxied.setValue(OCTBootstrapNameResolver(queue: queue) { proxiedLookups.lookUp($0) }, forKey: "nameResolver")
        proxied.setValue(true, forKey: "proxied")
        addOwnNode(proxied, "node.example.org")
        pass(proxied)
        queue.sync {}
        pass(proxied)
        queue.sync {}
        XCTAssertEqual(proxiedLookups.names, [], "through the own proxy no name is looked up")
        XCTAssertEqual(proxiedToxcore.udpHosts, ["203.0.113.1", "203.0.113.2", "203.0.113.1", "203.0.113.2"])
        XCTAssertFalse(proxiedToxcore.relays.contains { $0.hasPrefix("198.51.100.9") })
    }

    /// Rule 57: the resolver keeps what a lookup found for 30 minutes, one lookup at a time for a name; a lookup that
    /// finds nothing says so and leaves what was found before in use, and the next ask looks again; another network
    /// forgets everything, and drops what a lookup out across it finds.
    func testTheResolverKeepsWhatItFoundForThirtyMinutesAndForgetsItOnAnotherNetwork() {
        XCTAssertEqual(OCTBootstrapNameResolver.freshTime, 30 * 60)
        let name = "node.example.org"
        let queue = DispatchQueue(label: "own-nodes-tests.resolver")
        let lookups = Lookups(answer: ["2001:db8::9", "198.51.100.9", "198.51.100.10", "not an address"])
        let resolver = OCTBootstrapNameResolver(queue: queue) { lookups.lookUp($0) }
        XCTAssertEqual(resolver.addresses(ofName: name, at: 0, lookUp: false), [])
        XCTAssertEqual(resolver.lookup(ofName: name), .pending)
        XCTAssertEqual(lookups.names.count, 0, "asked for nothing: no lookup")

        queue.suspend()
        XCTAssertEqual(resolver.addresses(ofName: name, at: 0, lookUp: true), [])
        XCTAssertEqual(resolver.addresses(ofName: name, at: 0, lookUp: true), [])
        queue.resume()
        queue.sync {}
        XCTAssertEqual(lookups.names.count, 1, "one lookup at a time")
        XCTAssertEqual(resolver.addresses(ofName: "Node.Example.ORG", at: 1, lookUp: true),
                       ["198.51.100.9", "2001:db8::9"])
        XCTAssertEqual(resolver.lookup(ofName: name), .found)
        queue.sync {}
        XCTAssertEqual(lookups.names.count, 1, "fresh")

        _ = resolver.addresses(ofName: name, at: 30 * 60, lookUp: true)
        queue.sync {}
        XCTAssertEqual(lookups.names.count, 2, "30 minutes on: looked up again")

        lookups.answer = []
        _ = resolver.addresses(ofName: name, at: 60 * 60, lookUp: true)
        queue.sync {}
        XCTAssertEqual(resolver.lookup(ofName: name), .notFound)
        XCTAssertEqual(resolver.addresses(ofName: name, at: 60 * 60 + 1, lookUp: false),
                       ["198.51.100.9", "2001:db8::9"])
        _ = resolver.addresses(ofName: name, at: 60 * 60 + 2, lookUp: true)
        queue.sync {}
        XCTAssertEqual(lookups.names.count, 4, "after a lookup that found nothing, the next ask looks again")

        lookups.answer = ["198.51.100.11"]
        queue.suspend()
        _ = resolver.addresses(ofName: name, at: 60 * 60 + 3, lookUp: true)
        resolver.forget()
        queue.resume()
        queue.sync {}
        XCTAssertEqual(lookups.names.count, 5)
        XCTAssertEqual(resolver.addresses(ofName: name, at: 60 * 60 + 4, lookUp: false), [], "dropped")
        XCTAssertEqual(resolver.lookup(ofName: name), .pending)
        _ = resolver.addresses(ofName: name, at: 60 * 60 + 5, lookUp: true)
        queue.sync {}
        XCTAssertEqual(resolver.addresses(ofName: name, at: 60 * 60 + 6, lookUp: false), ["198.51.100.11"])
    }

    /// Rule 58: how many passes in a row took the relay of a node without its connecting: none before the first and
    /// while its handshake lasts, one after a pass it failed, 2 once it rests (Does not answer), none again once it
    /// connects or the passes start over. A key in any case.
    func testThePlannerCountsThePassesARelayDidNotAnswer() {
        let planner = OCTBootstrapPlanner()
        let own = OCTNode(ipv4Host: "198.51.100.7", ipv6Host: nil, udpPort: 33445, tcpPorts: [NSNumber(value: 3389)],
                          publicKey: OwnNodesTests.keyA.lowercased(), tier: nil, asn: nil, fast: false)
        func relays(_ now: TimeInterval, connected: [String] = []) -> [String] {
            let lines = connected.map { "port= 3389 ip=\($0)" }
            let report = (["FRS:================="] + lines + ["FRS:NUM:\(lines.count)", "GRP:=================",
                                                                "GRP:NUM:0", "END:================="])
                .joined(separator: "\n") + "\n"
            let planned: OCTBootstrapPass = planner.planPass(withNodes: [own], relaysReport: report, at: now,
                                                             fastOnly: false, families: .both, online: true)
            return planned.relayAddresses
        }
        let key = OwnNodesTests.keyA
        XCTAssertEqual(planner.unansweredPasses(ofKey: key), 0, "no pass took it yet")
        XCTAssertEqual(relays(0), ["198.51.100.7:3389"])
        XCTAssertEqual(planner.unansweredPasses(ofKey: key), 0, "in its handshake")
        XCTAssertEqual(relays(16), ["198.51.100.7:3389"])
        XCTAssertEqual(planner.unansweredPasses(ofKey: key), 1)
        XCTAssertEqual(relays(32), [], "it rests")
        XCTAssertEqual(planner.unansweredPasses(ofKey: key), 2)
        _ = relays(33, connected: ["198.51.100.7"])
        XCTAssertEqual(planner.unansweredPasses(ofKey: key.lowercased()), 0, "it connected")

        _ = relays(49)
        _ = relays(65)
        XCTAssertEqual(planner.unansweredPasses(ofKey: key), 1)
        planner.forgetFailures()
        XCTAssertEqual(planner.unansweredPasses(ofKey: key), 0, "the passes started over")
    }

    /// Rule 59: the logs never name a node of the person's: its UDP and its relay go by custom:<port>, while the
    /// built-in nodes keep their addresses. Rule 54: theirs come first whatever the order they are given in.
    func testTheLogsNameANodeOfThePersonsByItsPortAlone() {
        let planner = OCTBootstrapPlanner()
        let own = OCTNode(ipv4Host: "198.51.100.7", ipv6Host: nil, udpPort: 33445, tcpPorts: [NSNumber(value: 3389)],
                          publicKey: OwnNodesTests.keyA, tier: nil, asn: nil, fast: false)
        let planned: OCTBootstrapPass = planner.planPass(withNodes: [builtIn(1), own], relaysReport: nil, at: 0,
                                                         fastOnly: false, families: .onlyV4, online: true)
        let udp: [Any] = planned.udpEndpoints
        let relays: [Any] = planned.relayEndpoints
        func logged(_ endpoints: [Any]) -> [String] {
            return endpoints.map { (($0 as AnyObject).value(forKey: "logAddress") as? String) ?? "?" }
        }
        XCTAssertEqual(planned.udpAddresses, ["198.51.100.7:33445", "203.0.113.1:33445"])
        XCTAssertEqual(logged(udp), ["custom:33445", "203.0.113.1:33445"])
        XCTAssertEqual(logged(relays), ["custom:3389", "203.0.113.1:443"])
        XCTAssertEqual(relays.map { String(describing: $0) }, ["custom:3389", "ru 203.0.113.1:443"])
    }

    // MARK: - The screens (docs/PARITY-settings.md "Network", row 6)

    /// What the screens of a test asked: the questions, in their words, the restarts of the network, and the rows
    /// VoiceOver was taken to.
    private final class Asked {
        var questions: [String] = []
        var restarts = 0
        /// The answer to the question of the restart.
        var yes = true
        /// Each row the list took VoiceOver to as it came back in front, in order.
        var focused: [UIView] = []
    }

    /// The screen of the nodes on the test's own file and objcTox, in a navigation of its own; its questions,
    /// restarts and moves of VoiceOver are the test's.
    private func nodesScreen(_ kept: OwnNodesKept, _ asked: Asked,
                             bootstrap: OCTSubmanagerBootstrapMock = OCTSubmanagerBootstrapMock())
        -> (screen: AirOwnNodesController, navigation: UINavigationController) {
        let store = self.store()
        XCTAssertTrue(store.save(kept))
        let screen = AirOwnNodesController(store: store, bootstrap: { bootstrap })
        screen.confirm = { _, _, perform in
            asked.questions.append("restart")
            if asked.yes {
                perform()
            }
        }
        screen.restart = {
            asked.restarts += 1
        }
        screen.focusVoiceOver = { row in
            asked.focused.append(row)
        }
        let navigation = UINavigationController(rootViewController: screen)
        screen.loadViewIfNeeded()
        return (screen: screen, navigation: navigation)
    }

    /// The navigation in a window of its own in the app's scene, where a push and a pop end as in the app: in no
    /// window, or one of no scene, a push never ends and a pop asked after it never comes
    /// (AutoDeleteScreensSnapshotTest).
    private func inWindow(_ navigation: UINavigationController) throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no window scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = navigation
        window.isHidden = false
        window.layoutIfNeeded()
        windows.append(window)
        // The list appears on the next turns of the loop, as the app's first screen does.
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
    }

    /// The turns of the main loop until `left`, the screen a push or a pop left, is out of the window and nothing
    /// moves, five seconds at most: as a person waits for a sheet to slide in or out before the next tap.
    private func settle(_ navigation: UINavigationController, leaving left: UIViewController) {
        let deadline = Date().addingTimeInterval(5)
        while (left.viewIfLoaded?.window != nil || navigation.transitionCoordinator != nil) && Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
    }

    /// The sheet a tap opened, its question of Delete the test's.
    private func openedSheet(_ navigation: UINavigationController, _ asked: Asked) throws -> AirOwnNodeController {
        let sheet = try XCTUnwrap(navigation.topViewController as? AirOwnNodeController)
        sheet.ask = { question, _, perform in
            asked.questions.append(question)
            perform()
        }
        sheet.loadViewIfNeeded()
        return sheet
    }

    private func views(_ root: UIView) -> [UIView] {
        return root.subviews + root.subviews.flatMap { views($0) }
    }

    /// The words under a field; nil while there are none.
    private func words(_ note: AirFieldNote) -> String? {
        let label = views(note).compactMap { $0 as? UILabel }.first { $0.accessibilityIdentifier == "air.field.note" }
        return label?.isHidden == false ? label?.text : nil
    }

    /// Only my nodes stands while the list holds a node; each node is a row titled by its address and port, read
    /// left to right in every language; Add a node is last.
    func testOnlyMyNodesStandsWhileTheListHoldsANode() throws {
        let asked = Asked()
        let empty = nodesScreen(.empty, asked).screen
        XCTAssertEqual(empty.title, String(localized: "air_own_nodes_title"))
        XCTAssertEqual(empty.onlyMineSection?.isHidden, true)
        XCTAssertTrue(empty.nodeRows.isEmpty)
        XCTAssertEqual(empty.addRow?.isEnabled, true)
        XCTAssertEqual(empty.addRow?.accessibilityIdentifier, "settings.own-nodes.add")

        let screen = nodesScreen(OwnNodesKept(nodes: [node("203.0.113.5"), node("2001:db8::7", .ipv6)],
                                              onlyMine: false), asked).screen
        XCTAssertEqual(screen.onlyMineSection?.isHidden, false)
        let toggle = try XCTUnwrap(screen.onlyMineRow.accessorySwitch)
        XCTAssertFalse(toggle.isOn)
        XCTAssertEqual(toggle.accessibilityIdentifier, "settings.own-nodes.only-mine")
        XCTAssertEqual(toggle.accessibilityLabel, String(localized: "air_own_nodes_only_mine"))
        let line = String(localized: "air_own_nodes_only_mine_detail")
        XCTAssertEqual(toggle.accessibilityHint, line)
        let section = try XCTUnwrap(screen.onlyMineSection)
        XCTAssertTrue(views(section).contains { ($0 as? UILabel)?.text == line }, "the line under the card")
        // The line says no time, as Use UDP's: the question before the restart says it, and the network starts again
        // at once; Android's line adds that it applies at the next start.
        let english = try XCTUnwrap(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
        XCTAssertEqual(english.localizedString(forKey: "air_own_nodes_only_mine_detail", value: nil, table: nil),
                       "Khandaq enters the network only through your nodes, never through the built-in ones. "
                           + "If none of yours answers, Khandaq stays offline.")
        XCTAssertEqual(screen.nodeRows.map { $0.titleLabel.text },
                       ["\u{2066}203.0.113.5:33445\u{2069}", "\u{2066}[2001:db8::7]:33445\u{2069}"])
        XCTAssertEqual(screen.nodeRows.map { $0.accessibilityIdentifier ?? "" },
                       ["settings.own-nodes.node.0", "settings.own-nodes.node.1"])
        XCTAssertTrue(asked.questions.isEmpty)
    }

    /// Rule 58: a screen in front reads the states of the nodes at once, then every few seconds.
    func testAScreenInFrontReadsTheStatesAtOnce() {
        var reads = 0
        let watch = OwnNodesWatch {
            reads += 1
        }
        watch.start()
        XCTAssertEqual(reads, 1)
        watch.stop()
        watch.start()
        XCTAssertEqual(reads, 2, "in front again")
        watch.stop()
        XCTAssertEqual(OwnNodesWatch.interval, 5)
    }

    /// As Use UDP: the switch shows what is kept until the question of the restart is answered; answered, Only my
    /// nodes is kept and the network restarts with it.
    func testOnlyMyNodesAsksThenIsKeptAndTheNetworkRestarts() throws {
        let asked = Asked()
        let screen = nodesScreen(OwnNodesKept(nodes: [node("203.0.113.5")], onlyMine: false), asked).screen
        let toggle = try XCTUnwrap(screen.onlyMineRow.accessorySwitch)

        asked.yes = false
        toggle.isOn = true
        toggle.sendActions(for: .valueChanged)
        XCTAssertEqual(asked.questions, ["restart"])
        XCTAssertFalse(toggle.isOn, "not answered: nothing changes")
        XCTAssertEqual(store().load().onlyMine, false)
        XCTAssertEqual(asked.restarts, 0)

        asked.yes = true
        toggle.isOn = true
        toggle.sendActions(for: .valueChanged)
        XCTAssertTrue(toggle.isOn)
        XCTAssertEqual(store().load().onlyMine, true)
        XCTAssertEqual(screen.kept.row, .yoursOnly)
        XCTAssertEqual(asked.restarts, 1)
    }

    /// Add a node opens a sheet titled so, without Delete; Save puts the node last, objcTox takes the list, and
    /// VoiceOver goes to the new row. "[IPv6]:port" typed as the address fills both fields.
    func testAddANodePutsItLastAndVoiceOverGoesToIt() throws {
        let asked = Asked()
        let bootstrap = OCTSubmanagerBootstrapMock()
        let (screen, navigation) = nodesScreen(OwnNodesKept(nodes: [node("203.0.113.5")], onlyMine: false), asked,
                                               bootstrap: bootstrap)
        try inWindow(navigation)
        try XCTUnwrap(screen.addRow).sendActions(for: .touchUpInside)
        let sheet = try openedSheet(navigation, asked)
        settle(navigation, leaving: screen)
        XCTAssertEqual(sheet.titleLabel.text, String(localized: "air_own_nodes_add"))
        XCTAssertFalse(sheet.deleteRow.isDescendant(of: sheet.view), "a new node has no Delete")
        sheet.addressField.text = " [2001:DB8::7]:33445 "
        sheet.keyField.text = OwnNodesTests.keyB.lowercased()
        sheet.mainTapped()

        let added = node("2001:db8::7", .ipv6, key: OwnNodesTests.keyB)
        XCTAssertEqual(screen.kept.nodes, [node("203.0.113.5"), added])
        XCTAssertEqual(store().load().nodes, [node("203.0.113.5"), added])
        XCTAssertEqual(bootstrap.addedNodes.map { $0.ipv6Host }, [nil, "2001:db8::7"])
        settle(navigation, leaving: sheet)
        XCTAssertTrue(navigation.topViewController === screen)
        XCTAssertEqual(screen.nodeRows.count, 2)
        XCTAssertEqual(asked.focused.count, 1, "VoiceOver is taken once, as the list comes back")
        XCTAssertTrue(asked.focused.last === screen.nodeRows[1], "VoiceOver goes to the node added")
        XCTAssertEqual(asked.restarts, 0, "a node added is used from the next pass")
    }

    /// A node's sheet is titled by its address and port and holds what was kept; a change keeps its place in the
    /// list, and VoiceOver goes back to its row.
    func testANodeChangedKeepsItsPlace() throws {
        let asked = Asked()
        let kept = OwnNodesKept(nodes: [node("203.0.113.5"), node("203.0.113.6", tcpPort: 443)], onlyMine: true)
        let (screen, navigation) = nodesScreen(kept, asked)
        screen.nodeRows[1].sendActions(for: .touchUpInside)
        let sheet = try openedSheet(navigation, asked)
        XCTAssertEqual(sheet.titleLabel.text, "\u{2066}203.0.113.6:33445\u{2069}")
        XCTAssertEqual([sheet.addressField.text, sheet.portField.text, sheet.keyField.text, sheet.tcpPortField.text],
                       ["203.0.113.6", "33445", OwnNodesTests.keyA, "443"])
        XCTAssertTrue(sheet.deleteRow.isDescendant(of: sheet.view))
        sheet.tcpPortField.text = ""
        sheet.mainTapped()
        XCTAssertEqual(screen.kept, OwnNodesKept(nodes: [node("203.0.113.5"), node("203.0.113.6")], onlyMine: true))
        XCTAssertTrue(screen.focusAfterChange === screen.nodeRows[1])
        XCTAssertEqual(asked.restarts, 0)
        XCTAssertNil(AirOwnNodesController.changedIndex(from: [node("203.0.113.5")], to: [node("203.0.113.5")]))
        XCTAssertNil(AirOwnNodesController.changedIndex(from: [node("203.0.113.5"), node("203.0.113.6")],
                                                        to: [node("203.0.113.5")]))
    }

    /// Rule 53: each field at fault says why under it, in the ordinary colour, and VoiceOver reads the words with the
    /// field, which is named by its label; typing in a field takes its words away. Every field is written left to
    /// right, a port in the digits 0 to 9 alone.
    func testEachFieldAtFaultSaysWhyUnderItAndVoiceOverReadsItWithTheField() throws {
        let sheet = AirOwnNodeController(kept: .empty, index: nil, ownProxy: false)
        var kept: [OwnNodesKept] = []
        sheet.onKeep = {
            kept.append($0)
        }
        sheet.loadViewIfNeeded()
        let fields = [sheet.addressField, sheet.portField, sheet.keyField, sheet.tcpPortField]
        XCTAssertEqual(fields.map { $0.field.accessibilityLabel ?? "" },
                       ["air_own_nodes_address", "air_own_nodes_port", "air_own_nodes_key", "air_own_nodes_tcp_port"]
                           .map { String(localized: $0) })
        for field in fields {
            XCTAssertEqual(field.field.semanticContentAttribute, .forceLeftToRight)
            XCTAssertEqual(field.field.textAlignment, .left)
            XCTAssertEqual(field.field.autocorrectionType, .no)
        }
        XCTAssertEqual(sheet.portField.field.keyboardType, .asciiCapableNumberPad)
        XCTAssertEqual(sheet.tcpPortField.field.keyboardType, .asciiCapableNumberPad)

        sheet.addressField.text = "0.0.0.0"
        sheet.portField.text = "65536"
        sheet.keyField.text = "00112233"
        sheet.mainTapped()
        XCTAssertTrue(kept.isEmpty)
        let refused: [(AirLineField, AirFieldNote, OwnNodeRefusal)] = [
            (sheet.addressField, sheet.addressNote, .address), (sheet.portField, sheet.portNote, .port),
            (sheet.keyField, sheet.keyNote, .key),
        ]
        for (field, note, refusal) in refused {
            XCTAssertTrue(field.hasError, "\(refusal)")
            XCTAssertEqual(field.field.accessibilityHint, refusal.words)
            XCTAssertEqual(words(note), refusal.words)
        }
        XCTAssertFalse(sheet.tcpPortField.hasError, "an empty TCP port is the port")
        XCTAssertNil(sheet.tcpPortField.field.accessibilityHint)
        XCTAssertNil(words(sheet.tcpPortNote))

        sheet.addressField.text = "203.0.113.5"
        sheet.addressField.field.sendActions(for: .editingChanged)
        XCTAssertFalse(sheet.addressField.hasError)
        XCTAssertNil(sheet.addressField.field.accessibilityHint)
        XCTAssertNil(words(sheet.addressNote))
        XCTAssertEqual(sheet.portField.field.accessibilityHint, OwnNodeRefusal.port.words, "the others stay")

        let proxied = AirOwnNodeController(kept: .empty, index: nil, ownProxy: true)
        proxied.loadViewIfNeeded()
        proxied.addressField.text = "node.example.org"
        proxied.portField.text = "33445"
        proxied.keyField.text = OwnNodesTests.keyA
        proxied.mainTapped()
        XCTAssertEqual(proxied.addressField.field.accessibilityHint, OwnNodeRefusal.addressName.words)
    }

    /// Rule 53: a node already in the list, or a ninth, is said under Save, which waits until a field changes.
    func testANodeTheListRefusesIsSaidUnderSave() throws {
        let sheet = AirOwnNodeController(kept: OwnNodesKept(nodes: [node("203.0.113.5")], onlyMine: false), index: nil,
                                         ownProxy: false)
        var kept: [OwnNodesKept] = []
        sheet.onKeep = {
            kept.append($0)
        }
        sheet.loadViewIfNeeded()
        sheet.addressField.text = "203.0.113.5:33445"
        sheet.keyField.text = OwnNodesTests.keyA.lowercased()
        sheet.tcpPortField.text = "443"
        sheet.mainTapped()
        XCTAssertTrue(kept.isEmpty)
        XCTAssertFalse(sheet.mainButton.isEnabled)
        XCTAssertEqual(sheet.whyLabel.text, OwnNodeRefusal.same.words)
        XCTAssertNil(sheet.addressField.field.accessibilityHint, "no field is at fault")
        sheet.tcpPortField.field.sendActions(for: .editingChanged)
        XCTAssertTrue(sheet.mainButton.isEnabled)

        let eight = OwnNodesKept(nodes: (1...8).map { node("203.0.113.\($0)") }, onlyMine: false)
        let ninth = AirOwnNodeController(kept: eight, index: nil, ownProxy: false)
        ninth.loadViewIfNeeded()
        ninth.addressField.text = "198.51.100.9"
        ninth.portField.text = "33445"
        ninth.keyField.text = OwnNodesTests.keyA
        ninth.mainTapped()
        XCTAssertFalse(ninth.mainButton.isEnabled)
        XCTAssertEqual(ninth.whyLabel.text, OwnNodeRefusal.full.words)
    }

    /// KHANDAQ (APP-13 i12, docs/SPOKEN.md section 5): at Save, VoiceOver's focus goes to the first field at fault,
    /// which it reads with its words, and nothing is said over it; a node the list refuses whole is said after what
    /// VoiceOver says of the tap, where it was said over it.
    func testSaveTakesTheFocusToTheFirstFieldAtFaultAndSaysANodeRefusedWholeAfterVoiceOver() throws {
        var told: [(UIAccessibilityNotifications, Any?)] = []
        let before = AirStepController.post
        AirStepController.post = { told.append(($0, $1)) }
        defer {
            AirStepController.post = before
        }
        let sheet = AirOwnNodeController(kept: .empty, index: nil, ownProxy: false)
        sheet.loadViewIfNeeded()
        sheet.addressField.text = "203.0.113.5"
        sheet.portField.text = "65536"
        sheet.keyField.text = "00112233"
        sheet.mainTapped()
        XCTAssertEqual(told.map { $0.0 }, [UIAccessibilityLayoutChangedNotification], "more than the focus moved")
        XCTAssertTrue((told.first?.1 as? UIView) === sheet.portField.field,
                      "the focus went past the first field at fault")

        told = []
        let same = AirOwnNodeController(kept: OwnNodesKept(nodes: [node("203.0.113.5")], onlyMine: false), index: nil,
                                        ownProxy: false)
        same.loadViewIfNeeded()
        same.addressField.text = "203.0.113.5:33445"
        same.keyField.text = OwnNodesTests.keyA.lowercased()
        same.tcpPortField.text = "443"
        same.mainTapped()
        XCTAssertEqual(same.whyLabel.text, OwnNodeRefusal.same.words)
        XCTAssertEqual(told.map { $0.0 }, [UIAccessibilityAnnouncementNotification])
        let words = TheirVideosAskedFor.queued(OwnNodeRefusal.same.words)
        XCTAssertTrue((told.first?.1 as? NSAttributedString)?.isEqual(to: words) ?? false,
                      "a node refused whole was said over what VoiceOver was saying")
    }

    /// Add a node waits while the list holds 8, says why in its hint and under the card, and opens nothing; with
    /// room again it acts.
    func testAddANodeWaitsWhileTheListHoldsEight() throws {
        let asked = Asked()
        let eight = OwnNodesKept(nodes: (1...8).map { node("203.0.113.\($0)") }, onlyMine: false)
        let (screen, navigation) = nodesScreen(eight, asked)
        let add = try XCTUnwrap(screen.addRow)
        XCTAssertFalse(add.isEnabled)
        XCTAssertNotEqual(add.accessibilityTraits & UIAccessibilityTraitNotEnabled, 0)
        XCTAssertEqual(add.accessibilityHint, OwnNodeRefusal.full.words)
        XCTAssertEqual(screen.fullLine?.text, OwnNodeRefusal.full.words)
        add.sendActions(for: .touchUpInside)
        XCTAssertTrue(navigation.topViewController === screen, "nothing opens")

        screen.keep(OwnNodesKept(nodes: Array(eight.nodes.prefix(7)), onlyMine: false))
        let again = try XCTUnwrap(screen.addRow)
        XCTAssertTrue(again.isEnabled)
        XCTAssertEqual(again.accessibilityTraits & UIAccessibilityTraitNotEnabled, 0)
        XCTAssertNil(again.accessibilityHint)
        XCTAssertNil(screen.fullLine)
    }

    /// Rule 54: Delete asks first; the last node, with Only my nodes on, asks its own question, takes Only my nodes
    /// with it and restarts the network without another question. VoiceOver goes to Add a node.
    func testDeletingTheLastNodeAsksItsOwnQuestionAndTurnsOnlyMyNodesOff() throws {
        let asked = Asked()
        let bootstrap = OCTSubmanagerBootstrapMock()
        let (screen, navigation) = nodesScreen(OwnNodesKept(nodes: [node("203.0.113.5"), node("203.0.113.6")],
                                                            onlyMine: true), asked, bootstrap: bootstrap)
        try inWindow(navigation)
        screen.nodeRows[1].sendActions(for: .touchUpInside)
        let sheet = try openedSheet(navigation, asked)
        settle(navigation, leaving: screen)
        sheet.deleteRow.sendActions(for: .touchUpInside)
        XCTAssertEqual(asked.questions, [String(localized: "air_own_nodes_delete_question")])
        XCTAssertEqual(store().load(), OwnNodesKept(nodes: [node("203.0.113.5")], onlyMine: true))
        XCTAssertEqual(asked.restarts, 0)
        settle(navigation, leaving: sheet)
        XCTAssertTrue(navigation.topViewController === screen)

        screen.nodeRows[0].sendActions(for: .touchUpInside)
        let last = try openedSheet(navigation, asked)
        settle(navigation, leaving: screen)
        last.deleteRow.sendActions(for: .touchUpInside)
        XCTAssertEqual(asked.questions.last, String(localized: "air_own_nodes_delete_last_question"))
        XCTAssertEqual(asked.questions.count, 2, "no question of the restart besides")
        XCTAssertEqual(store().load(), .empty)
        XCTAssertEqual(asked.restarts, 1)
        XCTAssertEqual(screen.onlyMineSection?.isHidden, true)
        XCTAssertTrue(bootstrap.addedNodes.isEmpty)
        settle(navigation, leaving: last)
        XCTAssertTrue(navigation.topViewController === screen)
        XCTAssertEqual(asked.focused.count, 2, "VoiceOver is taken as the list comes back, after each delete")
        XCTAssertTrue(asked.focused.last === screen.addRow, "VoiceOver goes to Add a node")
    }

    /// Rule 58: row 6 of Settings > Network says whose nodes the passes take; the network screen has the row while
    /// the list holds a node, as on Android; each opens the screen of the nodes.
    func testRowSixAndTheNetworkScreenSayWhoseNodesThePassesTake() throws {
        let store = self.store()
        func settings() -> SettingsAdvancedController {
            let controller = SettingsAdvancedController(theme: ThemeAppearance.resolvedTheme())
            controller.ownNodesStore = store
            controller.loadViewIfNeeded()
            return controller
        }
        XCTAssertEqual(settings().ownNodesRow.valueLabel.text, String(localized: "air_own_nodes_value_built_in"))
        let network = AirNetworkController(theme: ThemeAppearance.resolvedTheme(), state: { .direct }, reconnect: {},
                                           ownNodes: store)
        network.loadViewIfNeeded()
        XCTAssertTrue(network.ownNodesRow.isHidden, "no node of the person's: no row")

        store.save(OwnNodesKept(nodes: [node("203.0.113.5")], onlyMine: false))
        let row = settings().ownNodesRow
        XCTAssertEqual(row.accessibilityIdentifier, "settings.own-nodes")
        XCTAssertEqual(row.titleLabel.text, String(localized: "air_own_nodes_title"))
        XCTAssertEqual(row.valueLabel.text, String(localized: "air_own_nodes_value_yours_first"))
        store.save(OwnNodesKept(nodes: [node("203.0.113.5")], onlyMine: true))
        XCTAssertEqual(settings().ownNodesRow.valueLabel.text, String(localized: "air_own_nodes_value_yours_only"))
        network.showOwnNodes()
        XCTAssertFalse(network.ownNodesRow.isHidden)
        XCTAssertEqual(network.ownNodesRow.accessibilityIdentifier, "air.network.own-nodes")
        XCTAssertEqual(network.ownNodesRow.valueLabel.text, String(localized: "air_own_nodes_value_yours_only"))
        XCTAssertNil(network.ownNodesRow.detailLabel.text, "our node online: no line of none answering")

        let networkNavigation = UINavigationController(rootViewController: network)
        network.ownNodesRow.sendActions(for: .touchUpInside)
        XCTAssertTrue(networkNavigation.topViewController is AirOwnNodesController)
        let controller = settings()
        let settingsNavigation = UINavigationController(rootViewController: controller)
        controller.ownNodesRow.sendActions(for: .touchUpInside)
        XCTAssertTrue(settingsNavigation.topViewController is AirOwnNodesController)
    }

    /// Rule 54: Restore default network settings turns Only my nodes off and keeps the list; Only my nodes on is
    /// reason enough for its question and the restart, the switches being a new profile's.
    func testRestoreTurnsOnlyMyNodesOffAndKeepsTheList() throws {
        let keys = ["user-info/udp-enabled", "user-info/ipv6-enabled", "user-info/local-discovery-enabled",
                    "user-info/own-proxy-enabled", "user-info/own-proxy-host", "user-info/own-proxy-port",
                    "user-info/own-proxy-type"]
        let saved = keys.map { UserDefaults.standard.object(forKey: $0) }
        defer {
            for (key, value) in zip(keys, saved) {
                UserDefaults.standard.set(value, forKey: key)
            }
        }
        for key in keys {
            UserDefaults.standard.removeObject(forKey: key)
        }
        let store = self.store()
        let nodes = [node("203.0.113.5"), node("node.example.org", .name)]
        store.save(OwnNodesKept(nodes: nodes, onlyMine: true))
        let controller = SettingsAdvancedController(theme: ThemeAppearance.resolvedTheme())
        controller.ownNodesStore = store
        var questions = 0
        var restarts = 0
        controller.confirmRestore = { _, _, perform in
            questions += 1
            perform()
        }
        controller.onProxySaved = {
            restarts += 1
        }
        controller.loadViewIfNeeded()
        controller.restoreRow.sendActions(for: .touchUpInside)
        XCTAssertEqual(questions, 1)
        XCTAssertEqual(restarts, 1)
        XCTAssertEqual(store.load(), OwnNodesKept(nodes: nodes, onlyMine: false), "the list stays")
        XCTAssertEqual(controller.ownNodesRow.valueLabel.text, String(localized: "air_own_nodes_value_yours_first"))
    }
}

/// A keychain in memory: the erase of a test never touches the keychain of the app it runs in.
private final class MemoryKeychain: KeychainManager {
    private var password: String?
    private var failed: Int?
    private var lockedUntil: Int?

    override var toxPasswordForActiveAccount: String? {
        get { return password }
        set { password = newValue }
    }

    override var failedPinAttemptsNumber: Int? {
        get { return failed }
        set { failed = newValue }
    }

    override var pinLockedUntil: Int? {
        get { return lockedUntil }
        set { lockedUntil = newValue }
    }

    override func deviceKey(forIdentifier identifier: String) -> String? {
        return nil
    }

    override func setDeviceKey(_ key: String?, forIdentifier identifier: String) -> Bool {
        return true
    }
}

/// The system's resolver as a test gives it: what it answers, and the names it was asked, from any queue.
private final class Lookups {
    private let lock = NSLock()
    private var answered: [String]
    private var asked: [String] = []

    init(answer: [String]) {
        answered = answer
    }

    var answer: [String] {
        get {
            lock.lock()
            defer {
                lock.unlock()
            }
            return answered
        }
        set {
            lock.lock()
            answered = newValue
            lock.unlock()
        }
    }

    var names: [String] {
        lock.lock()
        defer {
            lock.unlock()
        }
        return asked
    }

    func lookUp(_ name: String) -> [String] {
        lock.lock()
        defer {
            lock.unlock()
        }
        asked.append(name)
        return answered
    }
}

/// toxcore as the passes of the bootstrap submanager see it: the hosts of the UDP bootstraps and the relays it was
/// given, in order, and the relays it lists connected.
private final class PassToxcore: NSObject {
    private(set) var udpHosts: [String] = []
    /// "host:port" of each relay.
    private(set) var relays: [String] = []
    var connectedHosts: [String] = []
    @objc var connectionStatus: OCTToxConnectionStatus = .none
    @objc var offlineRebootstrapHandler: (() -> Void)?
    private(set) lazy var profile = PassProfile(tox: self)
    private var running = false
    private var waiting: [() -> Void] = []

    /// Forgets what it was given so far.
    func clear() {
        udpHosts = []
        relays = []
    }

    /// As OCTTox runs a block on its tox queue: one after the other, a block queued meanwhile after it.
    @objc(performBlockOnToxQueue:)
    func performBlock(onToxQueue block: @escaping () -> Void) {
        waiting.append(block)
        guard !running else {
            return
        }
        running = true
        while !waiting.isEmpty {
            let next = waiting.removeFirst()
            next()
        }
        running = false
    }

    @objc func resetOfflineRebootstrapTimer() {}

    @objc func connectedTCPRelaysReport() -> String {
        let lines = connectedHosts.map { "port= 3389 ip=\($0)" }
        return (["FRS:================="] + lines + ["FRS:NUM:\(lines.count)", "GRP:=================", "GRP:NUM:0",
                                                    "END:================="]).joined(separator: "\n") + "\n"
    }

    @objc func dropStalledTCPRelays() -> [String] {
        return []
    }

    @objc func forgetTCPRelayStalls() {}

    @objc(bootstrapFromHost:port:publicKey:error:)
    func bootstrap(fromHost host: String, port: OCTToxPort, publicKey: String, error: NSErrorPointer) -> Bool {
        udpHosts.append(host)
        return true
    }

    @objc(addTCPRelayWithHost:port:publicKey:error:)
    func addTCPRelay(withHost host: String, port: OCTToxPort, publicKey: String, error: NSErrorPointer) -> Bool {
        relays.append("\(host):\(port)")
        return true
    }
}

/// What the bootstrap submanager asks its manager for (OCTSubmanagerDataSource): the stand-in for toxcore.
private final class PassProfile: NSObject {
    private unowned let tox: PassToxcore
    private let center = NotificationCenter()

    init(tox: PassToxcore) {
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
