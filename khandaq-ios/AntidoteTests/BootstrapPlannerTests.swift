// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest

/**
 KHANDAQ (RU wave 1): the bootstrap passes follow docs/NETWORK.md, "Bootstrap list, tiers and the fast
 set". A relay takes the next of its ports on each pass that adds it, at most 6 new relays a pass and 2 of
 one ASN, a relay that failed 2 passes rests 5 minutes, the fast set comes first and then the list in its
 order, UDP goes to the ru and other nodes and to 2 hosting nodes a pass, the ru and other nodes use both
 families, and a node without TCP ports is never a relay. Liveness (rules 10 to 12): offline, connected
 relays do not stop new ones, and a pass never ends without a relay to try; a relay is in its handshake
 for 15 s. The clock is the test's own: a pass 15 s or more after the one that added a relay that did not
 connect finds it failed. Unless a test says otherwise our node is online and the network has both families.
 */
class BootstrapPlannerTests: XCTestCase {
    private func key(_ number: Int) -> String {
        return String(format: "%064X", number)
    }

    private func node(_ ipv4: String?,
                      _ ipv6: String? = nil,
                      udp: OCTToxPort = 33445,
                      tcp: [Int] = [3389, 33445],
                      key number: Int,
                      tier: String?,
                      asn: String = "",
                      fast: Bool = false) -> OCTNode {
        return OCTNode(ipv4Host: ipv4,
                       ipv6Host: ipv6,
                       udpPort: udp,
                       tcpPorts: tcp.map { NSNumber(value: $0) },
                       publicKey: key(number),
                       tier: tier,
                       asn: asn,
                       fast: fast)
    }

    private func pass(_ planner: OCTBootstrapPlanner,
                      _ nodes: [Any],
                      at now: TimeInterval,
                      report: String? = nil,
                      fastOnly: Bool = false,
                      families: OCTBootstrapFamilies = .both,
                      online: Bool = true) -> OCTBootstrapPass {
        return planner.planPass(withNodes: nodes, relaysReport: report, at: now, fastOnly: fastOnly, families: families,
                                online: online)
    }

    private func values(_ objects: [Any], _ key: String) -> [String] {
        return objects.map { (($0 as AnyObject).value(forKey: key) as? NSObject)?.description ?? "?" }
    }

    /// A report as tox_get_all_tcp_relays() writes it.
    private func report(own: [String], groups: [String] = []) -> String {
        let lines = own.map { "port= 3389 ip=\($0)" }
        let groupLines = groups.map { "port=33445 ip=\($0)" }
        return (["FRS:================="] + lines + ["FRS:NUM:\(own.count)", "GRP:================="] + groupLines +
                ["GRP:NUM:\(groups.count)", "END:================="]).joined(separator: "\n") + "\n"
    }

    // MARK: - Rule 2: the ports in turn

    func testARelayTakesTheNextOfItsPortsOnEachPassThatAddsIt() {
        let planner = OCTBootstrapPlanner()
        let nodes = [node("203.0.113.1", tcp: [443, 3389, 33445], key: 1, tier: "hosting", asn: "1")]

        XCTAssertEqual(pass(planner, nodes, at: 0).relayAddresses, ["203.0.113.1:443"])
        XCTAssertEqual(pass(planner, nodes, at: 16).relayAddresses, ["203.0.113.1:3389"], "it failed once: the next port")
        XCTAssertEqual(pass(planner, nodes, at: 32).relayAddresses, [], "it failed twice: it rests")

        planner.forgetFailures()
        XCTAssertEqual(pass(planner, nodes, at: 33).relayAddresses, ["203.0.113.1:33445"], "forgetting keeps its place")
        XCTAssertEqual(pass(planner, nodes, at: 49).relayAddresses, ["203.0.113.1:443"], "and the ports go round")
    }

    func testAConnectedRelayIsNotAddedAgainAndTakesItsNextPortOnceItDrops() {
        let planner = OCTBootstrapPlanner()
        let nodes = [node("203.0.113.1", tcp: [443, 3389], key: 1, tier: "hosting", asn: "1")]

        XCTAssertEqual(pass(planner, nodes, at: 0).relayAddresses, ["203.0.113.1:443"])

        let connected = pass(planner, nodes, at: 11, report: report(own: ["203.0.113.1"]))
        XCTAssertEqual(connected.relayAddresses, [])
        XCTAssertEqual(connected.connectedRelays, 1)
        XCTAssertEqual(connected.restingRelays, 0)

        // toxcore would reconnect a dropped relay to the same address; the next pass gives it the next port.
        XCTAssertEqual(pass(planner, nodes, at: 40).relayAddresses, ["203.0.113.1:3389"])
        XCTAssertEqual(pass(planner, nodes, at: 56).restingRelays, 0, "a relay that connected starts its failures afresh")
    }

    // MARK: - Rule 3: the caps

    func testAtMostSixNewRelaysAPassAndRelaysInTheirHandshakeCountAgainstThem() {
        let planner = OCTBootstrapPlanner()
        let nodes = (1...8).map { node("203.0.113.\($0)", tcp: [443, 3389], key: $0, tier: "hosting", asn: "\($0)") }
        let first = (1...6).map { "203.0.113.\($0):443" }

        XCTAssertEqual(pass(planner, nodes, at: 0).relayAddresses, first)

        let handshaking = pass(planner, nodes, at: 3)
        XCTAssertEqual(handshaking.relayAddresses, [], "six handshakes are going")
        XCTAssertEqual(handshaking.settlingRelays, 6)
        XCTAssertEqual(handshaking.udpAddresses.count, 2, "UDP goes on meanwhile")

        // The six failed once: in list order they come again, each on its next port.
        XCTAssertEqual(pass(planner, nodes, at: 15).relayAddresses, (1...6).map { "203.0.113.\($0):3389" })

        // Failed twice, they rest: the two after them get their turn.
        let resting = pass(planner, nodes, at: 30)
        XCTAssertEqual(resting.relayAddresses, ["203.0.113.7:443", "203.0.113.8:443"])
        XCTAssertEqual(resting.restingRelays, 6)
    }

    func testAtMostTwoNewRelaysOfOneASNAndANodeWithoutOneIsAnASNOfItsOwn() {
        let planner = OCTBootstrapPlanner()
        let nodes = [
            node("198.51.100.1", key: 1, tier: "other", asn: "100"),
            node("198.51.100.2", key: 2, tier: "other", asn: "100"),
            node("198.51.100.3", key: 3, tier: "other", asn: "100"),
            node("198.51.100.4", key: 4, tier: "other", asn: "200"),
            node("192.0.2.1", key: 5, tier: nil),
            node("192.0.2.2", key: 6, tier: nil),
        ]

        XCTAssertEqual(pass(planner, nodes, at: 0).relayAddresses,
                       ["192.0.2.1:3389", "192.0.2.2:3389", "198.51.100.1:3389", "198.51.100.2:3389", "198.51.100.4:3389"],
                       "a caller's nodes first, and the third of ASN 100 left out")
        XCTAssertEqual(pass(planner, nodes, at: 3).relayAddresses, [], "ASN 100 still has two handshakes going")
    }

    func testNoNewRelayWhileToxcoreHasThreeConnectedOfItsOwn() {
        let nodes = [node("203.0.113.1", key: 1, tier: "hosting", asn: "1")]
        let elsewhere = ["192.0.2.10", "192.0.2.11", "2001:db8::12"]

        let full = pass(OCTBootstrapPlanner(), nodes, at: 0, report: report(own: elsewhere))
        XCTAssertEqual(full.relayAddresses, [])
        XCTAssertEqual(full.connectedRelays, 3)

        XCTAssertEqual(pass(OCTBootstrapPlanner(), nodes, at: 0, report: report(own: Array(elsewhere.prefix(2)))).relayAddresses,
                       ["203.0.113.1:3389"])
        XCTAssertEqual(pass(OCTBootstrapPlanner(), nodes, at: 0, report: report(own: [], groups: elsewhere)).relayAddresses,
                       ["203.0.113.1:3389"], "the group chats' own relays do not count")
    }

    // MARK: - Rules 10 to 12: liveness

    /// Rule 10: offline, connected relays prove nothing. A relay can finish its handshake and freeze after some 16 KB,
    /// and toxcore reconnects it to the same address, so three such relays used to stop every new one for good. Every
    /// pass still adds up to 2, and none of an ASN a connected relay is in.
    func testOfflineEveryPassStillAddsUpToTwoRelaysOfASNsNoConnectedRelayIsIn() {
        let nodes = [
            node("198.51.100.1", key: 1, tier: "ru", asn: "10"),
            node("198.51.100.2", key: 2, tier: "ru", asn: "10"),
            node("198.51.100.3", key: 3, tier: "other", asn: "20"),
            node("198.51.100.4", key: 4, tier: "other", asn: "30"),
            node("203.0.113.5", key: 5, tier: "hosting", asn: "40"),
            node("203.0.113.6", key: 6, tier: "hosting", asn: "50"),
            node("203.0.113.7", key: 7, tier: "hosting", asn: "60"),
        ]
        let frozen = report(own: ["198.51.100.1", "198.51.100.3", "198.51.100.4"])

        XCTAssertEqual(pass(OCTBootstrapPlanner(), nodes, at: 0, report: frozen).relayAddresses, [], "online, three are enough")

        let planner = OCTBootstrapPlanner()
        let offline = pass(planner, nodes, at: 0, report: frozen, online: false)
        XCTAssertEqual(offline.connectedRelays, 3)
        XCTAssertEqual(offline.relayAddresses, ["203.0.113.5:3389", "203.0.113.6:3389"],
                       "two a pass, and none of ASN 10, where a relay is connected")
        XCTAssertEqual(pass(planner, nodes, at: 3, report: frozen, online: false).relayAddresses, ["203.0.113.7:3389"],
                       "the next pass adds again")
    }

    /// Rule 67: back on the screen after more than 30 s, toxcore's word that our node is online is as old as the time
    /// away, and the relays it lists connected may have died with their connections while the app was suspended or the
    /// device slept; toxcore pings each of them at the return. For 15 s on toxcore's clock a pass plans as offline
    /// (rules 10 and 11): 3 connected relays let it add up to 2, of ASNs none of them is in. Then online counts again.
    func testAfterAReturnConnectedRelaysProveNothingForFifteenSeconds() {
        let nodes = [
            node("198.51.100.1", key: 1, tier: "ru", asn: "10"),
            node("198.51.100.2", key: 2, tier: "ru", asn: "10"),
            node("198.51.100.3", key: 3, tier: "other", asn: "20"),
            node("198.51.100.4", key: 4, tier: "other", asn: "30"),
            node("203.0.113.5", key: 5, tier: "hosting", asn: "40"),
            node("203.0.113.6", key: 6, tier: "hosting", asn: "50"),
            node("203.0.113.7", key: 7, tier: "hosting", asn: "60"),
        ]
        let connected = report(own: ["198.51.100.1", "198.51.100.3", "198.51.100.4"])
        let planner = OCTBootstrapPlanner()

        XCTAssertEqual(pass(planner, nodes, at: 100, report: connected).relayAddresses, [], "online, three are enough")

        planner.doubtConnectedRelays(at: 100)
        let doubted = pass(planner, nodes, at: 100, report: connected)
        XCTAssertEqual(doubted.relayAddresses, ["203.0.113.5:3389", "203.0.113.6:3389"],
                       "two a pass, and none of ASN 10, where a relay is connected")
        XCTAssertEqual(pass(planner, nodes, at: 103, report: connected).relayAddresses, ["203.0.113.7:3389"],
                       "the next pass adds again")
        XCTAssertEqual(pass(planner, nodes, at: 115, report: connected).relayAddresses, [],
                       "15 s after the return, online counts again")
    }

    /// Rule 11: offline, a pass never ends without a relay to try. When every relay rests, it takes the 1 or 2 whose
    /// rest ends first; online, a resting relay waits its rest out.
    func testOfflineWithEveryRelayRestingAPassTakesTheOnesWhoseRestEndsFirst() {
        let planner = OCTBootstrapPlanner()
        let nodes = (1...3).map { node("198.51.100.\($0)", tcp: [3389], key: $0, tier: "other", asn: "\($0)") }

        XCTAssertEqual(pass(planner, nodes, at: 0).relayAddresses.count, 3)
        // The first two connect for a while; the third fails twice and rests first, until 332.
        XCTAssertEqual(pass(planner, nodes, at: 16, report: report(own: ["198.51.100.1", "198.51.100.2"])).relayAddresses,
                       ["198.51.100.3:3389"])
        XCTAssertEqual(pass(planner, nodes, at: 32).relayAddresses, ["198.51.100.1:3389", "198.51.100.2:3389"])
        XCTAssertEqual(pass(planner, nodes, at: 48).relayAddresses, ["198.51.100.1:3389", "198.51.100.2:3389"])

        let online = pass(planner, nodes, at: 64)
        XCTAssertEqual(online.relayAddresses, [], "online, every relay waits its rest out")
        XCTAssertEqual(online.restingRelays, 3)

        let offline = pass(planner, nodes, at: 65, online: false)
        XCTAssertEqual(offline.relayAddresses, ["198.51.100.3:3389", "198.51.100.1:3389"],
                       "the two whose rest ends first, in that order")
        XCTAssertEqual(offline.restingRelays, 3, "they keep their rest")
        XCTAssertEqual(pass(planner, nodes, at: 66, online: false).relayAddresses, [], "while their handshakes go")
    }

    /// Rule 12: toxcore gives a relay that never connected 10 s, in whole seconds and on a later iteration, and drops
    /// an add of a key it still holds without a word. A relay is therefore in its handshake for 15 s: an add before
    /// that would only spend its next port.
    func testARelayIsInItsHandshakeForFifteenSecondsAfterItWasAdded() {
        let planner = OCTBootstrapPlanner()
        let nodes = [node("203.0.113.1", tcp: [443, 3389], key: 1, tier: "hosting", asn: "1")]

        XCTAssertEqual(pass(planner, nodes, at: 0).relayAddresses, ["203.0.113.1:443"])
        let waiting = pass(planner, nodes, at: 14)
        XCTAssertEqual(waiting.relayAddresses, [])
        XCTAssertEqual(waiting.settlingRelays, 1)
        XCTAssertEqual(pass(planner, nodes, at: 15).relayAddresses, ["203.0.113.1:3389"])
    }

    /// Rule 12: forgetting failures clears the rests and the failed passes, and leaves a relay in its handshake.
    func testForgettingFailuresLeavesARelayInItsHandshake() {
        let planner = OCTBootstrapPlanner()
        let nodes = [node("203.0.113.1", tcp: [443, 3389], key: 1, tier: "hosting", asn: "1")]

        XCTAssertEqual(pass(planner, nodes, at: 0).relayAddresses, ["203.0.113.1:443"])
        planner.forgetFailures()
        XCTAssertEqual(pass(planner, nodes, at: 5).relayAddresses, [], "toxcore still holds its key")
        XCTAssertEqual(pass(planner, nodes, at: 15).relayAddresses, ["203.0.113.1:3389"], "its next port, not the one after")
    }

    /// After another network the handshakes begun on the one before hold no pass back: the next pass adds 6 relays at
    /// once, where it added none for up to 15 s. They are not added again before their 15 s are over (rule 12), and
    /// they end without a failure. "Connect again", on the same network, keeps them counting.
    func testAfterAnotherNetworkTheHandshakesBegunOnTheOldOneHoldNoPassBack() {
        let nodes = (1...12).map { node("203.0.113.\($0)", tcp: [443, 3389], key: $0, tier: "hosting", asn: "\($0)") }
        let head = (1...6).map { "203.0.113.\($0):443" }

        let sameNetwork = OCTBootstrapPlanner()
        XCTAssertEqual(pass(sameNetwork, nodes, at: 0, online: false).relayAddresses, head)
        sameNetwork.startOver(onNewNetwork: false)
        XCTAssertEqual(pass(sameNetwork, nodes, at: 5, online: false).relayAddresses, [], "six handshakes are going")

        let planner = OCTBootstrapPlanner()
        XCTAssertEqual(pass(planner, nodes, at: 0, online: false).relayAddresses, head)
        planner.startOver(onNewNetwork: true)
        let next = pass(planner, nodes, at: 5, online: false)
        XCTAssertEqual(next.relayAddresses, (7...12).map { "203.0.113.\($0):443" }, "and the old six are not added again")
        XCTAssertEqual(next.settlingRelays, 0)

        XCTAssertEqual(pass(planner, nodes, at: 15, online: false).relayAddresses, [], "the new six are in their handshake")
        XCTAssertEqual(pass(planner, nodes, at: 20, online: false).relayAddresses, (1...6).map { "203.0.113.\($0):3389" })
        // Their handshakes of the old network counted, the old six would have failed twice by now, and rest.
        XCTAssertEqual(pass(planner, nodes, at: 35, online: false).restingRelays, 0)
    }

    /// Offline beside 3 connected relays, a relay a pass adds counts no failure: toxcore closes a connected relay no
    /// friend uses 10 s after it connects (kill_nonused_tcp), working or not, so such a relay rested after two passes.
    /// Its failures count again once fewer relays are connected.
    func testOfflineBesideThreeConnectedRelaysARelayAPassAddsCountsNoFailure() {
        let nodes = [
            node("198.51.100.1", key: 1, tier: "other", asn: "1"),
            node("198.51.100.2", key: 2, tier: "other", asn: "2"),
            node("203.0.113.4", tcp: [443], key: 4, tier: "hosting", asn: "4"),
        ]
        let three = report(own: ["198.51.100.1", "198.51.100.2", "192.0.2.10"])
        let planner = OCTBootstrapPlanner()

        for second in stride(from: 0, through: 64, by: 16) {
            let next = pass(planner, nodes, at: TimeInterval(second), report: three, online: false)
            XCTAssertEqual(next.relayAddresses, ["203.0.113.4:443"], "at \(second) s")
            XCTAssertEqual(next.restingRelays, 0, "at \(second) s")
        }

        let two = report(own: ["198.51.100.1", "198.51.100.2"])
        XCTAssertEqual(pass(planner, nodes, at: 80, report: two, online: false).relayAddresses, ["203.0.113.4:443"])
        XCTAssertEqual(pass(planner, nodes, at: 96, report: two, online: false).restingRelays, 0, "one failure")
        XCTAssertEqual(pass(planner, nodes, at: 112, report: two, online: false).restingRelays, 1, "two failures rest it")
    }

    /// Offline beside 3 connected relays, frozen after their handshake say, the relays a pass adds never rest, so such
    /// passes take them in turn, each from after the last one the pass before took that way. Every such pass took the
    /// same first 2 before, and when those were blocked no other relay was ever tried. A wake's clear keeps the turn;
    /// another network or "Connect again" starts it at the head again.
    func testOfflineBesideThreeFrozenRelaysThePassesTakeTheOthersInTurn() {
        let frozen = (1...3).map { node("198.51.100.\($0)", key: $0, tier: "ru", asn: "\($0)") }
        let candidates = (4...9).map { node("203.0.113.\($0)", tcp: [443, 3389], key: $0, tier: "hosting", asn: "\($0)") }
        let nodes = frozen + candidates
        let three = report(own: ["198.51.100.1", "198.51.100.2", "198.51.100.3"])
        let planner = OCTBootstrapPlanner()
        let next = { (second: TimeInterval) -> [String] in
            return self.pass(planner, nodes, at: second, report: three, online: false).relayAddresses
        }

        // A pass every 16 s, as on a restricted network: each finds the relays of the one before out of their handshake.
        XCTAssertEqual(next(0), ["203.0.113.4:443", "203.0.113.5:443"])
        XCTAssertEqual(next(16), ["203.0.113.6:443", "203.0.113.7:443"], "the first two did not connect: the next two")
        XCTAssertEqual(next(32), ["203.0.113.8:443", "203.0.113.9:443"])
        XCTAssertEqual(next(48), ["203.0.113.4:3389", "203.0.113.5:3389"], "round the list, each on its next port")

        planner.forgetFailures()
        XCTAssertEqual(next(64), ["203.0.113.6:3389", "203.0.113.7:3389"], "a wake keeps the turn")

        planner.startOver(onNewNetwork: false)
        XCTAssertEqual(next(80), ["203.0.113.4:443", "203.0.113.5:443"], "Connect again starts it at the head")
    }

    /// Rule 11 beside 3 frozen relays: a relay the fallback takes that ends without connecting rests again from then,
    /// whatever the connected count, so consecutive fallback passes take every resting relay, a pair at a time. Such a
    /// relay counted no failure there and kept its old rest, the one that ends first: every fallback pass took the same
    /// pair until that rest was over, and the others waited up to 5 minutes.
    func testBesideThreeFrozenRelaysTheFallbackTakesEveryRestingRelayAPairAtATime() {
        let frozen = (1...3).map { node("198.51.100.\($0)", key: $0, tier: "ru", asn: "\($0)") }
        let candidates = (4...11).map { node("203.0.113.\($0)", tcp: [443, 3389], key: $0, tier: "hosting", asn: "\($0)") }
        let nodes = frozen + candidates
        let planner = OCTBootstrapPlanner()

        // Nothing connected yet: every relay fails twice and rests, 1 to 6 until 332 and 7 to 11 until 364.
        for second in stride(from: 0, through: 32, by: 16) {
            _ = pass(planner, nodes, at: TimeInterval(second), online: false)
        }
        XCTAssertEqual(pass(planner, nodes, at: 48, online: false).relayAddresses,
                       (7...11).map { "203.0.113.\($0):3389" }, "the last five fail a second time")

        let three = report(own: ["198.51.100.1", "198.51.100.2", "198.51.100.3"])
        let next = { (second: TimeInterval) -> OCTBootstrapPass in
            return self.pass(planner, nodes, at: second, report: three, online: false)
        }
        let first = next(64)
        XCTAssertEqual(first.relayAddresses, ["203.0.113.4:443", "203.0.113.5:443"], "the two whose rest ends first")
        XCTAssertEqual(first.restingRelays, 8, "every relay but the three connected rests")
        XCTAssertEqual(next(80).relayAddresses, ["203.0.113.6:443", "203.0.113.7:443"],
                       "the pair before did not connect and rests again: the next pair")
        XCTAssertEqual(next(96).relayAddresses, ["203.0.113.8:443", "203.0.113.9:443"])
        XCTAssertEqual(next(112).relayAddresses, ["203.0.113.10:443", "203.0.113.11:443"])
        XCTAssertEqual(next(128).relayAddresses, ["203.0.113.4:3389", "203.0.113.5:3389"],
                       "round them again, each on its next port")
    }

    // MARK: - Rule 5: the rest

    func testARelayThatFailedTwoPassesRestsFiveMinutes() {
        let planner = OCTBootstrapPlanner()
        let nodes = [node("203.0.113.1", tcp: [443], key: 1, tier: "hosting", asn: "1")]

        XCTAssertEqual(pass(planner, nodes, at: 0).relayAddresses.count, 1)
        XCTAssertEqual(pass(planner, nodes, at: 5).relayAddresses.count, 0, "still in its handshake")
        XCTAssertEqual(pass(planner, nodes, at: 15).relayAddresses.count, 1)

        let resting = pass(planner, nodes, at: 30)
        XCTAssertEqual(resting.relayAddresses.count, 0)
        XCTAssertEqual(resting.restingRelays, 1)
        XCTAssertEqual(pass(planner, nodes, at: 329).relayAddresses.count, 0)
        XCTAssertEqual(pass(planner, nodes, at: 330).relayAddresses, ["203.0.113.1:443"], "five minutes after the second failure")
    }

    // MARK: - Rule 17: a relay toxcore dropped

    /// KHANDAQ (wave 2, C2): offline, toxcore drops a relay that kept stalling, here one still in its handshake. No
    /// pass waits for it, as toxcore holds it no more; it rests 5 minutes from the drop, as one that failed 2 passes;
    /// and the add after its rest takes its next port. A key of no node, a relay toxcore took from a friend, rests not.
    func testADroppedRelayRestsFiveMinutesAndIsNotWaitedFor() {
        let nodes = (1...7).map { node("203.0.113.\($0)", tcp: [443, 3389], key: $0, tier: "hosting", asn: "\($0)") }

        // Six relays added at 0, the first dropped at 5 with a relay of a friend's.
        func droppedAtFive() -> (OCTBootstrapPlanner, OCTBootstrapPass) {
            let planner = OCTBootstrapPlanner()
            XCTAssertEqual(pass(planner, nodes, at: 0, online: false).relayAddresses, (1...6).map { "203.0.113.\($0):443" })
            planner.dropped([key(1), key(99)], ofNodes: nodes, at: 5, startOversBefore: planner.startOvers())
            return (planner, pass(planner, nodes, at: 5, online: false))
        }

        let (planner, afterDrop) = droppedAtFive()
        XCTAssertEqual(afterDrop.settlingRelays, 5, "the dropped relay holds no pass back")
        XCTAssertEqual(afterDrop.relayAddresses, ["203.0.113.7:443"], "its room goes to the next relay")
        XCTAssertEqual(afterDrop.restingRelays, 1, "the friend's relay rests not")

        let beforeItsEnd = pass(planner, nodes, at: 304.9, online: false)
        XCTAssertEqual(beforeItsEnd.relayAddresses, (2...7).map { "203.0.113.\($0):3389" }, "the dropped relay rests")
        XCTAssertEqual(beforeItsEnd.restingRelays, 1)

        let atItsEnd = pass(droppedAtFive().0, nodes, at: 305, online: false)
        XCTAssertEqual(atItsEnd.relayAddresses.first, "203.0.113.1:3389", "five minutes after the drop, on its next port")
        XCTAssertEqual(atItsEnd.restingRelays, 0)
    }

    /// KHANDAQ (wave 2, C2, rule 19): each start over is counted once. One that comes while toxcore drops, on the main
    /// thread, lifts every rest, those of that drop too: a drop from before it rests nothing, one from after it rests.
    func testADropThatAStartOverOvertakesRestsNothing() {
        let nodes = (1...3).map { node("203.0.113.\($0)", tcp: [443, 3389], key: $0, tier: "hosting", asn: "\($0)") }
        let startOvers: [(String, (OCTBootstrapPlanner) -> Void)] = [
            ("another network", { $0.startOver(onNewNetwork: true) }),
            ("Reconnect", { $0.startOver(onNewNetwork: false) }),
            ("a wake", { $0.forgetFailures() }),
        ]

        for (name, startOver) in startOvers {
            let planner = OCTBootstrapPlanner()
            XCTAssertEqual(pass(planner, nodes, at: 0, online: false).relayAddresses.count, 3, name)
            let before = planner.startOvers()

            startOver(planner)
            XCTAssertEqual(planner.startOvers(), before + 1, name)

            planner.dropped([key(1)], ofNodes: nodes, at: 5, startOversBefore: before)
            XCTAssertEqual(pass(planner, nodes, at: 5, online: false).restingRelays, 0, "\(name) lifted that rest too")

            planner.dropped([key(2)], ofNodes: nodes, at: 6, startOversBefore: planner.startOvers())
            XCTAssertEqual(pass(planner, nodes, at: 6, online: false).restingRelays, 1, "a drop after \(name) rests")
        }
    }

    // MARK: - Rules 1, 6 and 9: the order

    func testTheFastSetComesFirstThenTheListInItsOrder() {
        let planner = OCTBootstrapPlanner()
        let nodes = [
            node("198.51.100.1", key: 1, tier: "ru", asn: "1", fast: true),
            node("198.51.100.2", key: 2, tier: "other", asn: "2"),
            node("203.0.113.3", key: 3, tier: "hosting", asn: "3", fast: true),
            node("203.0.113.4", key: 4, tier: "hosting", asn: "4"),
            node("192.0.2.5", key: 5, tier: nil),
        ]

        XCTAssertEqual(pass(planner, nodes, at: 0).relayAddresses,
                       ["192.0.2.5:3389", "198.51.100.1:3389", "203.0.113.3:3389", "198.51.100.2:3389", "203.0.113.4:3389"])

        let fast = pass(OCTBootstrapPlanner(), nodes, at: 0, fastOnly: true)
        XCTAssertTrue(fast.fastOnly)
        XCTAssertEqual(fast.relayAddresses, ["192.0.2.5:3389", "198.51.100.1:3389", "203.0.113.3:3389"])
        XCTAssertEqual(fast.udpAddresses, ["192.0.2.5:33445", "198.51.100.1:33445", "203.0.113.3:33445"])
    }

    /// Rule 9: a list without a fast set, an older or a user-supplied file, takes its first 8 relays as one, 2 of an ASN
    /// at most. A fast pass took nothing from it before.
    func testAListWithoutAFastSetTakesItsFirstEightRelaysTwoOfAnASNAsOne() {
        let asns = ["1", "1", "1", "2", "3", "4", "5", "6", "7", "8", "9"]
        var nodes = asns.enumerated().map { node("198.51.100.\($0.offset + 1)", key: $0.offset + 1, tier: "other", asn: $0.element) }
        nodes[3] = node("198.51.100.4", tcp: [], key: 4, tier: "other", asn: "2")

        let fast = pass(OCTBootstrapPlanner(), nodes, at: 0, fastOnly: true)
        XCTAssertEqual(fast.udpAddresses, [1, 2, 5, 6, 7, 8, 9, 10].map { "198.51.100.\($0):33445" },
                       "the third of ASN 1 and a node without TCP ports are not of it")
        XCTAssertEqual(fast.relayAddresses, [1, 2, 5, 6, 7, 8].map { "198.51.100.\($0):3389" }, "6 new relays a pass")
    }

    func testUDPGoesToRuAndOtherFirstAndToAtMostTwoHostingNodesInTurn() {
        let planner = OCTBootstrapPlanner()
        let nodes = [
            node("203.0.113.1", key: 1, tier: "hosting", asn: "1"),
            node("198.51.100.2", key: 2, tier: "ru", asn: "2"),
            node("203.0.113.3", key: 3, tier: "hosting", asn: "3"),
            node("198.51.100.4", key: 4, tier: "other", asn: "4"),
            node("203.0.113.5", key: 5, tier: "hosting", asn: "5"),
        ]

        XCTAssertEqual(pass(planner, nodes, at: 0).udpAddresses,
                       ["198.51.100.2:33445", "198.51.100.4:33445", "203.0.113.1:33445", "203.0.113.3:33445"])
        XCTAssertEqual(pass(planner, nodes, at: 3).udpAddresses,
                       ["198.51.100.2:33445", "198.51.100.4:33445", "203.0.113.5:33445", "203.0.113.1:33445"])
        XCTAssertEqual(pass(planner, nodes, at: 6).udpAddresses,
                       ["198.51.100.2:33445", "198.51.100.4:33445", "203.0.113.3:33445", "203.0.113.5:33445"])
    }

    func testANodeWithoutTCPPortsIsNeverARelay() {
        let planner = OCTBootstrapPlanner()
        let nodes = [node("198.51.100.1", tcp: [], key: 1, tier: "other", asn: "1")]

        for second in stride(from: 0, to: 400, by: 11) {
            let next = pass(planner, nodes, at: TimeInterval(second))
            XCTAssertEqual(next.relayAddresses, [])
            XCTAssertEqual(next.udpAddresses, ["198.51.100.1:33445"])
        }
    }

    // MARK: - Rule 7: both families

    func testRuAndOtherNodesUseBothFamiliesAndHostingNodesIPv4() {
        let ru = node("198.51.100.1", "2001:db8::1", tcp: [3389, 33445], key: 1, tier: "ru", asn: "1")
        let hosting = node("203.0.113.2", "2001:db8::2", tcp: [443], key: 2, tier: "hosting", asn: "2")
        let planner = OCTBootstrapPlanner()
        let first = pass(planner, [ru, hosting], at: 0, families: .both)

        XCTAssertEqual(first.udpAddresses, ["198.51.100.1:33445", "[2001:db8::1]:33445", "203.0.113.2:33445"])

        // Each family takes each port in four adds; forgetting the failures keeps both relays coming.
        var relays: [String] = first.relayAddresses
        for add in 1..<4 {
            planner.forgetFailures()
            relays += pass(planner, [ru, hosting], at: TimeInterval(16 * add), families: .both).relayAddresses
        }
        XCTAssertEqual(relays, ["198.51.100.1:3389", "203.0.113.2:443",
                                "[2001:db8::1]:33445", "203.0.113.2:443",
                                "[2001:db8::1]:3389", "203.0.113.2:443",
                                "198.51.100.1:33445", "203.0.113.2:443"])
    }

    func testWithoutIPv6ANodeKeepsItsIPv4AndAnIPv6OnlyNodeWaits() {
        let ru = node("198.51.100.1", "2001:db8::1", key: 1, tier: "ru", asn: "1")
        let onlyIPv6 = node(nil, "2001:db8::3", key: 3, tier: "other", asn: "3")

        let without = pass(OCTBootstrapPlanner(), [ru, onlyIPv6], at: 0, families: .onlyV4)
        XCTAssertEqual(without.udpAddresses, ["198.51.100.1:33445"])
        XCTAssertEqual(without.relayAddresses, ["198.51.100.1:3389"])

        let with = pass(OCTBootstrapPlanner(), [ru, onlyIPv6], at: 0, families: .both)
        XCTAssertEqual(with.udpAddresses, ["198.51.100.1:33445", "[2001:db8::1]:33445", "[2001:db8::3]:33445"])
        XCTAssertEqual(with.relayAddresses, ["198.51.100.1:3389", "[2001:db8::3]:3389"])
    }

    /// Amended rule 7: on a network with IPv6 and no IPv4 route (NAT64, as App Review uses) every node takes its IPv6
    /// address, hosting ones too: toxcore makes no NAT64 address of an IPv4 literal. Only the ru and other nodes did,
    /// some 4 of the 17 shipped.
    func testOnAnIPv6OnlyNetworkEveryNodeTakesItsIPv6AddressHostingOnesToo() {
        let ru = node("198.51.100.1", "2001:db8::1", tcp: [3389, 33445], key: 1, tier: "ru", asn: "1")
        let hosting = node("203.0.113.2", "2001:db8::2", tcp: [443], key: 2, tier: "hosting", asn: "2")
        let onlyIPv4 = node("203.0.113.3", key: 3, tier: "hosting", asn: "3")
        let nodes = [ru, hosting, onlyIPv4]
        let planner = OCTBootstrapPlanner()

        let first = pass(planner, nodes, at: 0, families: .onlyV6)
        XCTAssertEqual(first.udpAddresses, ["[2001:db8::1]:33445", "[2001:db8::2]:33445"], "an IPv4 address has no route")
        XCTAssertEqual(first.relayAddresses, ["[2001:db8::1]:3389", "[2001:db8::2]:443"])

        planner.forgetFailures()
        XCTAssertEqual(pass(planner, nodes, at: 16, families: .onlyV6).relayAddresses,
                       ["[2001:db8::1]:33445", "[2001:db8::2]:443"], "every add on IPv6, the ports in turn")
    }

    /// Rule 7 through a proxy, SOCKS5 or HTTP, as on the desktop (bootstrapplanner_test.cpp) and Android: each node takes
    /// its IPv4 address, and its IPv6 one only when it has no IPv4, whatever the network (an IPv6-only one too): toxcore
    /// writes an IPv6 target into an HTTP CONNECT without brackets, and a SOCKS5 proxy reaches IPv6 only when it has it.
    func testThroughAProxyEveryNodeTakesItsIPv4AddressAndIPv6OnlyWithoutOne() {
        let ru = node("198.51.100.1", "2001:db8::1", tcp: [443, 3389], key: 1, tier: "ru", asn: "64500")
        let onlyIPv6 = node(nil, "2001:db8::2", tcp: [443], key: 2, tier: "other", asn: "64501")
        let hosting = node("198.51.100.3", "2001:db8::3", tcp: [443], key: 3, tier: "hosting", asn: "64502")
        let nodes = [ru, onlyIPv6, hosting]
        let planner = OCTBootstrapPlanner()

        let first = pass(planner, nodes, at: 0, families: .proxied)
        XCTAssertEqual(first.relayAddresses, ["198.51.100.1:443", "[2001:db8::2]:443", "198.51.100.3:443"])
        XCTAssertEqual(first.udpAddresses, ["198.51.100.1:33445", "[2001:db8::2]:33445", "198.51.100.3:33445"])

        // The ports go round on IPv4 alone.
        planner.forgetFailures()
        XCTAssertEqual(pass(planner, nodes, at: 16, families: .proxied).relayAddresses,
                       ["198.51.100.1:3389", "[2001:db8::2]:443", "198.51.100.3:443"])
    }

    func testAnIPv6RelayIsKnownInToxcoresSpellingOfItsAddress() {
        let planner = OCTBootstrapPlanner()
        let nodes = [node(nil, "2a03:c980:db:5d::", key: 1, tier: "ru", asn: "1")]

        XCTAssertEqual(pass(planner, nodes, at: 0).relayAddresses, ["[2a03:c980:db:5d::]:3389"])
        XCTAssertEqual(pass(planner, nodes, at: 11, report: report(own: ["2a03:c980:db:5d:0:0:0:0"])).relayAddresses, [])

        XCTAssertEqual(OCTBootstrapPlanner.canonicalIPLiteral("[2A03:C980:00DB:005D:0:0:0:0]"), "2a03:c980:db:5d::")
        XCTAssertEqual(OCTBootstrapPlanner.canonicalIPLiteral(" 95.181.230.108 "), "95.181.230.108")
        XCTAssertNil(OCTBootstrapPlanner.canonicalIPLiteral("tox.abilinski.com"), "a name would need DNS")
        XCTAssertNil(OCTBootstrapPlanner.canonicalIPLiteral("1.2.3"))
        XCTAssertNil(OCTBootstrapPlanner.canonicalIPLiteral("-"))
    }

    // MARK: - Rule 4: the jitter

    func testAPassComesWithinThirtyPercentOfItsInterval() {
        XCTAssertEqual(OCTBootstrapPlanner.jitteredInterval(3, unit: 0), 2.1, accuracy: 0.0001)
        XCTAssertEqual(OCTBootstrapPlanner.jitteredInterval(3, unit: 0.5), 3, accuracy: 0.0001)
        XCTAssertEqual(OCTBootstrapPlanner.jitteredInterval(3, unit: 1), 3.9, accuracy: 0.0001)
        XCTAssertEqual(OCTBootstrapPlanner.jitteredInterval(3, unit: 7), 3.9, accuracy: 0.0001)

        var drawn = Set<Int>()
        for _ in 0..<500 {
            let interval = OCTBootstrapPlanner.jitteredInterval(3)
            // A draw of exactly 0 or 1 gives 3 * 0.7 = 2.0999999999999996 or 3 * 1.3 = 3.9000000000000004 in doubles.
            XCTAssertGreaterThanOrEqual(interval, 2.1 - 1e-9)
            XCTAssertLessThanOrEqual(interval, 3.9 + 1e-9)
            drawn.insert(Int(interval * 10))
        }
        XCTAssertGreaterThan(drawn.count, 10, "the intervals vary")
    }

    // MARK: - Rule 8 and the list

    func testTheListKeepsIPLiteralsAndTheUDPAndTCPItAnswered() throws {
        let k = (1...6).map { key($0) }
        let json = """
        {"nodes": [
         {"ipv4": "95.181.230.108", "ipv6": "2a03:c980:db:5d::", "port": 33445, "tcp_ports": [3389, 33445],
          "public_key": "\(k[0])", "status_udp": true, "status_tcp": true, "last_ping": 1, "tier": "ru", "asn": "210079", "fast": true},
         {"ipv4": "5.19.249.240", "ipv6": "-", "port": 38296, "tcp_ports": [3389, 38296],
          "public_key": "\(k[1])", "status_udp": false, "status_tcp": true, "last_ping": 1, "tier": "ru", "asn": "41733", "fast": true},
         {"ipv4": "91.146.66.26", "ipv6": "-", "port": 33445, "tcp_ports": [],
          "public_key": "\(k[2])", "status_udp": true, "status_tcp": false, "last_ping": 1, "tier": "other", "asn": "198966", "fast": false},
         {"ipv4": "tox.example.org", "ipv6": "-", "port": 33445, "tcp_ports": [443],
          "public_key": "\(k[3])", "status_udp": true, "status_tcp": true, "last_ping": 1, "tier": "other", "asn": "1", "fast": false},
         {"ipv4": "192.0.2.9", "ipv6": "-", "port": 33445, "tcp_ports": [443],
          "public_key": "\(k[4])", "status_udp": true, "status_tcp": true, "last_ping": 0, "tier": "other", "asn": "2", "fast": false},
         {"ipv4": "192.0.2.10", "ipv6": "-", "port": 33445, "tcp_ports": [443],
          "public_key": "not a key", "status_udp": true, "status_tcp": true, "last_ping": 1, "tier": "other", "asn": "3", "fast": false}
        ]}
        """
        let nodes = try XCTUnwrap(OCTBootstrapPlanner.nodes(fromJSONData: Data(json.utf8)))

        XCTAssertEqual(values(nodes, "ipv4Host"), ["95.181.230.108", "5.19.249.240", "91.146.66.26"],
                       "a name, a node never seen online and a broken key are left out")
        XCTAssertEqual(values(nodes, "udpPort"), ["33445", "0", "33445"], "no UDP where it did not answer")
        XCTAssertEqual(values(nodes, "tier"), ["ru", "ru", "other"])
        XCTAssertEqual(values(nodes, "asn"), ["210079", "41733", "198966"])

        let first = pass(OCTBootstrapPlanner(), nodes, at: 0)
        XCTAssertEqual(first.udpAddresses, ["95.181.230.108:33445", "[2a03:c980:db:5d::]:33445", "91.146.66.26:33445"])
        XCTAssertEqual(first.relayAddresses, ["95.181.230.108:3389", "5.19.249.240:3389"])

        XCTAssertNil(OCTBootstrapPlanner.nodes(fromJSONData: Data("[1, 2]".utf8)))
        XCTAssertNil(OCTBootstrapPlanner.nodes(fromJSONData: Data("not json".utf8)))
    }

    func testTheShippedListGivesTheFastSetFirstAndNoNames() throws {
        let nodes = try XCTUnwrap(OCTBootstrapPlanner.nodes(fromJSONData: try shippedList()))
        XCTAssertGreaterThan(nodes.count, 8)

        let keys = values(nodes, "publicKey")
        let fastKeys = Set(zip(keys, nodes).filter { (($0.1 as AnyObject).value(forKey: "fast") as? Bool) == true }.map { $0.0 })
        let relayKeys = Set(zip(keys, nodes).filter { (($0.1 as AnyObject).value(forKey: "tcpPorts") as? [Any])?.isEmpty == false }.map { $0.0 })
        XCTAssertEqual(fastKeys.count, 8, "the fast set of docs/NETWORK.md")

        let planner = OCTBootstrapPlanner()
        let burst = pass(planner, nodes, at: 0, fastOnly: true)

        let relayEndpoints: [Any] = burst.relayEndpoints ?? []
        XCTAssertEqual(relayEndpoints.count, 6)
        XCTAssertTrue(values(relayEndpoints, "publicKey").allSatisfy { fastKeys.contains($0) })
        let asnOfKey = Dictionary(uniqueKeysWithValues: zip(keys, values(nodes, "asn")))
        let perASN = Dictionary(grouping: values(relayEndpoints, "publicKey"), by: { asnOfKey[$0] ?? "?" })
        XCTAssertTrue(perASN.values.allSatisfy { $0.count <= 2 }, "\(perASN)")

        let udpTiers = values(burst.udpEndpoints ?? [], "tier")
        XCTAssertLessThanOrEqual(udpTiers.filter { $0 == "hosting" }.count, 2)
        XCTAssertEqual(udpTiers.drop(while: { $0 != "hosting" }).filter { $0 != "hosting" }, [], "ru and other first")

        // Pass after pass, every address is a literal and only nodes with TCP ports are relays.
        for second in stride(from: 16, to: 2_000, by: 16) {
            planner.forgetFailures()
            let next = pass(planner, nodes, at: TimeInterval(second))
            for endpoint in (next.udpEndpoints ?? []) + (next.relayEndpoints ?? []) {
                let host = (endpoint as AnyObject).value(forKey: "host") as? String ?? ""
                XCTAssertEqual(OCTBootstrapPlanner.canonicalIPLiteral(host), host)
            }
            XCTAssertTrue(values(next.relayEndpoints ?? [], "publicKey").allSatisfy { relayKeys.contains($0) })
        }
    }

    /// nodes.json as objcTox ships it, from its resource bundle.
    private func shippedList() throws -> Data {
        for bundle in [Bundle(for: BootstrapPlannerTests.self), Bundle.main] {
            if let resources = bundle.url(forResource: "objcTox", withExtension: "bundle").flatMap(Bundle.init(url:)),
               let url = resources.url(forResource: "nodes", withExtension: "json") {
                return try Data(contentsOf: url)
            }
        }
        XCTFail("no nodes.json in the objcTox bundle")
        return Data()
    }
}
