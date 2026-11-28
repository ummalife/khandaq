// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (RU wave 1, C5): restricted-network mode. Three minutes with a network and no way through begin an episode;
 the passes then come every 2 to 5 minutes with the fast set only, and never stop; another network, the app in front,
 a push wake, a background fetch or "Connect again" bring full speed back; another network also ends the episode.
 Only our node connecting ends it: relays connected do not (docs/NETWORK.md rule 14). The clock and the draw
 of each gap are the test's own, and so is the mode: RestrictedNetworkMode.shared is not touched.
 */
final class RestrictedNetworkModeTests: XCTestCase {
    private var now: TimeInterval = 1_000
    private var draw = 0.5
    private var mode: RestrictedNetworkMode!

    override func setUp() {
        super.setUp()
        now = 1_000
        draw = 0.5
        mode = RestrictedNetworkMode(clock: { [unowned self] in self.now }, random: { [unowned self] in self.draw })
    }

    override func tearDown() {
        mode = nil
        super.tearDown()
    }

    /// The watchdog's looks for `seconds`, the first now and then every 5 s: the network as given, our node offline
    /// unless `reached`. The seconds from the start of the test at which the mode came or went.
    @discardableResult
    private func watch(_ seconds: TimeInterval, network: Bool = true, reached: Bool = false) -> [TimeInterval] {
        var changes: [TimeInterval] = []
        let end = now + seconds
        while true {
            if mode.update(network: network, reached: reached) {
                changes.append(now - 1_000)
            }
            if now >= end {
                return changes
            }
            now = min(now + 5, end)
        }
    }

    func testThreeMinutesWithANetworkAndNoWayThroughBeginAnEpisode() {
        XCTAssertFalse(mode.update(network: true, reached: false), "the first look only starts the clock")
        watch(175)
        XCTAssertFalse(mode.isRestricted, "175 s is not yet 3 minutes")

        var posted = 0
        let observer = NotificationCenter.default.addObserver(forName: RestrictedNetworkMode.didChange, object: mode,
                                                              queue: nil) { _ in posted += 1 }
        defer {
            NotificationCenter.default.removeObserver(observer)
        }
        XCTAssertEqual(watch(5), [180])
        XCTAssertTrue(mode.isRestricted)
        XCTAssertTrue(mode.isSlow)
        XCTAssertEqual(posted, 1, "the screens hear the change once")
        XCTAssertEqual(mode.summary(), "yes for=0s episodes=1 pace=slow next_pass_in=0s")
    }

    func testTheEpisodeEndsWhenTheNodeConnectsOrTheNetworkGoes() {
        watch(180)
        XCTAssertTrue(mode.isRestricted)
        XCTAssertTrue(mode.update(network: true, reached: true), "online through a relay or the DHT")
        XCTAssertFalse(mode.isRestricted)

        watch(180)
        XCTAssertTrue(mode.isRestricted, "a second episode")
        XCTAssertTrue(mode.update(network: false, reached: false), "no network at all is another state")
        XCTAssertFalse(mode.isRestricted)
        XCTAssertEqual(mode.summary(), "no episodes=2")

        // Without a network, or online, no clock runs.
        watch(600, network: false)
        watch(600, reached: true)
        XCTAssertFalse(mode.isRestricted)
    }

    /// docs/NETWORK.md rule 14: a relay can finish its handshake and then freeze, and toxcore reconnects it to the same
    /// address about every 40 s. Relays connected while our node stays offline do not put the episode off, or the hint
    /// came and went with every reconnect and the passes never slowed; only our node connecting does.
    func testRelaysConnectedWhileOurNodeStaysOfflineDoNotPutTheEpisodeOff() {
        watch(150)
        XCTAssertEqual(mode.pace(connectedRelays: 2), .full, "two relays finished their handshake")
        watch(30)
        XCTAssertTrue(mode.isRestricted, "3 minutes with our node offline")
        XCTAssertEqual(mode.pace(connectedRelays: 3), .wait, "the slow pace holds")
        watch(5)
        XCTAssertTrue(mode.isRestricted, "relays connected say nothing of our node")
        XCTAssertTrue(mode.update(network: true, reached: true))
        XCTAssertFalse(mode.isRestricted, "our node connected")
    }

    func testRestrictedThePassesComeEveryTwoToFiveMinutesWithTheFastSetOnlyAndNeverStop() {
        watch(175)
        XCTAssertEqual(mode.pace(connectedRelays: 0), .full, "not restricted yet")
        watch(5)
        XCTAssertTrue(mode.isRestricted)

        // The last pass, 5 s ago, set the next one 3.5 minutes after it (a draw of 0.5).
        XCTAssertEqual(mode.pace(connectedRelays: 0), .wait)
        watch(200)
        XCTAssertEqual(mode.pace(connectedRelays: 0), .wait, "205 s after the last pass")
        watch(5)
        XCTAssertEqual(mode.pace(connectedRelays: 0), .slow, "210 s after it")
        XCTAssertEqual(mode.pace(connectedRelays: 0), .wait, "one pass, then the next gap")

        // The gap is drawn afresh for each pass, between 2 and 5 minutes.
        draw = 0
        watch(210)
        XCTAssertEqual(mode.pace(connectedRelays: 0), .slow)
        watch(115)
        XCTAssertEqual(mode.pace(connectedRelays: 0), .wait)
        draw = 1
        watch(5)
        XCTAssertEqual(mode.pace(connectedRelays: 0), .slow, "2 minutes")
        watch(295)
        XCTAssertEqual(mode.pace(connectedRelays: 0), .wait)
        watch(5)
        XCTAssertEqual(mode.pace(connectedRelays: 0), .slow, "5 minutes")

        // An hour later the passes still come.
        for _ in 0..<12 {
            watch(300)
            XCTAssertEqual(mode.pace(connectedRelays: 0), .slow)
        }
        XCTAssertTrue(mode.isRestricted)
    }

    func testTheAppInFrontAPushWakeOrConnectAgainBringFullSpeedForThreeMinutes() {
        watch(180)
        XCTAssertEqual(mode.pace(connectedRelays: 0), .slow)

        for why in [RestrictedNetworkMode.Resume.foreground, .pushWake, .backgroundFetch, .manual] {
            XCTAssertTrue(mode.resume(why), "the passes were slow: a pass now (\(why))")
            XCTAssertFalse(mode.isSlow)
            XCTAssertEqual(mode.pace(connectedRelays: 0), .full)
            XCTAssertEqual(mode.pace(connectedRelays: 0), .full, "at full speed nothing waits")
            XCTAssertTrue(mode.isRestricted, "the same network: the episode goes on")
            XCTAssertTrue(mode.summary().hasSuffix(" pace=full for=3m00s"), mode.summary())

            XCTAssertFalse(mode.resume(why), "already at full speed")
            watch(180)
            XCTAssertTrue(mode.isSlow, "3 more minutes without a way through")
            watch(300)
            XCTAssertEqual(mode.pace(connectedRelays: 0), .slow)
        }
    }

    func testAnotherNetworkEndsTheEpisodeAndGetsItsOwnThreeMinutes() {
        watch(180)
        XCTAssertTrue(mode.resume(.networkChange))
        XCTAssertEqual(watch(5), [180], "the episode ends at the next look")
        XCTAssertFalse(mode.isRestricted)
        XCTAssertEqual(watch(175), [360], "the new network's own 3 minutes, from the change")
        XCTAssertEqual(mode.summary(), "yes for=0s episodes=2 pace=slow next_pass_in=0s")
    }

    /// iOS runs no Tox while the app is suspended: that time is no failure of the network.
    func testTimeTheAppWasNotWatchingDoesNotCount() {
        watch(60)
        now += 600
        XCTAssertFalse(mode.update(network: true, reached: false))
        XCTAssertFalse(mode.isRestricted, "ten minutes suspended")
        watch(175)
        XCTAssertFalse(mode.isRestricted)
        watch(5)
        XCTAssertTrue(mode.isRestricted, "3 minutes watched after the return")

        // Suspended during an episode, the app keeps it: the network had its 3 minutes.
        now += 600
        mode.update(network: true, reached: false)
        XCTAssertTrue(mode.isRestricted)
    }

    func testTheBootstrapTakesThePaceInItsOwnTerms() {
        XCTAssertEqual(RestrictedNetworkMode.bootstrapPace(.full), .full)
        XCTAssertEqual(RestrictedNetworkMode.bootstrapPace(.slow), .fastOnly)
        XCTAssertEqual(RestrictedNetworkMode.bootstrapPace(.wait), .skip)
    }
}
