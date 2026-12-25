// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 A failed reconnect attempt is reported twice, by "rebootstrap completed" and by the 4 s check after
 the attempt. Each report used to count as an attempt and schedule a retry of its own, so the backoff
 gave up after half its attempts.
 */
class ReconnectBackoffCoordinatorTest: XCTestCase {
    private let coordinator = ReconnectBackoffCoordinator.shared

    override func setUp() {
        super.setUp()
        coordinator.onConnectionRestored()
    }

    override func tearDown() {
        coordinator.onConnectionRestored()
        super.tearDown()
    }

    func testTwoReportsOfOneFailedAttemptCountOnce() {
        coordinator.scheduleRetryIfStillOffline(reason: .offlinePeriodic)
        coordinator.scheduleRetryIfStillOffline(reason: .offlinePeriodic)

        XCTAssertEqual(coordinator.attempt, 1)
    }

    func testTheNextFailureCountsOnceTheRetryHasRun() {
        coordinator.scheduleRetryIfStillOffline(reason: .offlinePeriodic)

        // The first retry waits about 2 s: the 1 s base doubled, with ±30 % jitter (1.4 to 2.6 s).
        let ran = expectation(description: "the retry ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.8) {
            ran.fulfill()
        }
        wait(for: [ran], timeout: 5.0)

        coordinator.scheduleRetryIfStillOffline(reason: .offlinePeriodic)

        XCTAssertEqual(coordinator.attempt, 2)
    }

    /// docs/NETWORK.md rule 13: the app in front, a push wake or a background fetch while our node is offline start
    /// over at full speed, however short the time away: no relay rests, the backoff counts from its first attempt
    /// (it had given up after twelve), and the restricted-network mode's passes go at full speed. They used to wait for
    /// a network change or "Connect again".
    func testComingBackWhileOfflineStartsOverAtFullSpeed() {
        // A coordinator of its own: the shared one may have cleared the rests within the last 5 minutes.
        let coordinator = ReconnectBackoffCoordinator(clock: { 0 })
        coordinator.scheduleRetryIfStillOffline(reason: .offlinePeriodic)
        XCTAssertEqual(coordinator.attempt, 1)
        XCTAssertTrue(coordinator.isReconnectPending)

        var clock: TimeInterval = 0
        let restricted = RestrictedNetworkMode(clock: { clock }, random: { 0.5 })
        for second in stride(from: 0, through: RestrictedNetworkMode.triggerTime, by: 5) {
            clock = second
            restricted.update(network: true, reached: false)
        }
        XCTAssertTrue(restricted.isSlow)

        let bootstrap = OCTSubmanagerBootstrapMock()
        XCTAssertTrue(coordinator.startOverIfOffline(.foreground, status: .none, bootstrap: bootstrap, restricted: restricted))
        XCTAssertEqual(bootstrap.forgetCount, 1, "the relays kept their rests")
        XCTAssertEqual(bootstrap.rebootstrapCount, 1, "no pass now")
        XCTAssertEqual(coordinator.attempt, 0, "the backoff went on from where it was")
        XCTAssertFalse(coordinator.isReconnectPending, "the pass now takes the waiting retry's place")
        XCTAssertFalse(restricted.isSlow)

        let online = OCTSubmanagerBootstrapMock()
        XCTAssertFalse(coordinator.startOverIfOffline(.foreground, status: .UDP, bootstrap: online, restricted: restricted))
        XCTAssertEqual(online.forgetCount + online.rebootstrapCount, 0, "online, the caller goes its own way")
    }

    /// docs/NETWORK.md rule 13: every wake while our node is offline resets the backoff and runs a pass now, but clears
    /// the rests at most once per 5 minutes; another network and "Connect again" clear them every time, and the
    /// 5 minutes count from the last clear of either kind.
    func testAWakeClearsTheRestsAtMostOncePerFiveMinutes() {
        var now: TimeInterval = 1_000
        let coordinator = ReconnectBackoffCoordinator(clock: { now })
        let restricted = RestrictedNetworkMode(clock: { now }, random: { 0.5 })
        let bootstrap = OCTSubmanagerBootstrapMock()

        for wake in 0..<9 {
            now = 1_000 + TimeInterval(21 * wake)
            XCTAssertTrue(coordinator.startOverIfOffline(.pushWake, status: .none, bootstrap: bootstrap, restricted: restricted))
        }
        XCTAssertEqual(bootstrap.forgetCount, 1, "nine wakes 21 s apart clear once")
        XCTAssertEqual(bootstrap.rebootstrapCount, 9, "every wake runs a pass now")

        now = 1_300
        coordinator.startOverIfOffline(.foreground, status: .none, bootstrap: bootstrap, restricted: restricted)
        XCTAssertEqual(bootstrap.forgetCount, 2, "5 minutes after the clear before")

        now = 1_310
        coordinator.startRelaysOver(bootstrap, newNetwork: true)
        coordinator.startRelaysOver(bootstrap, newNetwork: false)
        XCTAssertEqual(bootstrap.startOverCount, 2, "another network and Connect again clear every time")
        XCTAssertEqual(bootstrap.newNetworkStartOverCount, 1)

        now = 1_609
        coordinator.startOverIfOffline(.backgroundFetch, status: .none, bootstrap: bootstrap, restricted: restricted)
        XCTAssertEqual(bootstrap.forgetCount, 2, "the 5 minutes count from Connect again")
        now = 1_610
        coordinator.startOverIfOffline(.backgroundFetch, status: .none, bootstrap: bootstrap, restricted: restricted)
        XCTAssertEqual(bootstrap.forgetCount, 3)
    }

    /// docs/NETWORK.md rule 13: while a message waits, a wake push comes every 15 to 25 s. Each wake cleared every rest,
    /// and rests are what moves a pass past the head of the list: pass after pass took the same first relays, and when
    /// those were blocked no wake ever got the message through.
    func testWakesTwentyOneSecondsApartWalkPastTheHeadOfTheList() {
        var now: TimeInterval = 0
        let coordinator = ReconnectBackoffCoordinator(clock: { now })
        let restricted = RestrictedNetworkMode(clock: { now }, random: { 0.5 })
        let bootstrap = PlannerBootstrap()
        // 18 relays, one ASN each, none of which ever connects.
        let nodes = (1...18).map {
            OCTNode(ipv4Host: "203.0.113.\($0)", ipv6Host: nil, udpPort: 33445,
                    tcpPorts: [NSNumber(value: 443), NSNumber(value: 3389)], publicKey: String(format: "%064X", $0),
                    tier: "hosting", asn: "\($0)", fast: false)
        }
        var tried = Set<String>()

        // Nine wakes 21 s apart, as a waiting message brings them, and a pass every 3 s, the wakes' own among them.
        for second in stride(from: 0, through: 8 * 21, by: 3) {
            now = TimeInterval(second)
            if second % 21 == 0 {
                XCTAssertTrue(coordinator.startOverIfOffline(.pushWake, status: .none, bootstrap: bootstrap,
                                                             restricted: restricted))
            }
            let pass: OCTBootstrapPass = bootstrap.planner.planPass(withNodes: nodes, relaysReport: nil, at: now,
                                                                    fastOnly: false, families: .both, online: false)
            tried.formUnion(pass.relayAddresses.map { $0.components(separatedBy: ":")[0] })
        }

        XCTAssertEqual(tried.count, 18, "the passes kept to the head of the list: \(tried.sorted())")
    }

    /// The bootstrap of the app as far as wakes go: its clears go to a planner the test runs the passes of.
    private final class PlannerBootstrap: NSObject, OCTSubmanagerBootstrap {
        let planner = OCTBootstrapPlanner()
        var passPace: ((Int) -> OCTBootstrapPace)?

        func addNode(withIpv4Host ipv4Host: String?, ipv6Host: String?, udpPort: OCTToxPort, tcpPorts: [NSNumber],
                     publicKey: String) {}

        func addPredefinedNodes() {}

        func removeAddedNodes() {}

        func bootstrap() {}

        func rebootstrapOnNetworkChange() {}

        func checkRelaysAfterReturn() {}

        func performKhandaqBootstrapBurst() {}

        func forgetRelayFailures() {
            planner.forgetFailures()
        }

        func startRelaysOver(onNewNetwork newNetwork: Bool) {
            planner.startOver(onNewNetwork: newNetwork)
        }

        func collectWakeDiagnostics(_ completion: @escaping (Int, OCTToxIterateTimes) -> Void) {}

        func collectDiagnostics(_ completion: @escaping ([OCTBootstrapRelayDiagnostics], [OCTBootstrapPassDiagnostics]) -> Void) {}

        func collectOwnNodeReports(_ completion: @escaping ([OCTOwnNodeReport]) -> Void) {}
    }
}
