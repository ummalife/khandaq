// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 Our own node (redesign stage 3, E4) and the in-app band (E22): the offline watchdog asks for a
 reconnect every 15 seconds while the node is offline on a phone with a network, the Network screen
 says what each state means, the hint under the field speaks for our node, the line under the name is
 a target of its own, and the band's window belongs to the app's scene and shows only with a band. An
 invitation to a group is a notification of its own kind. The band of no network (0.2.57) keeps its
 times: nothing for a drop under 3 s, then No network, Connecting, Back online and gone, and Connecting
 gives up after 30 s.
 */
class AirNetworkTests: XCTestCase {
    private final class Node {
        var online = false
        var reachable = true
        var pending = false
        var requests = 0
    }

    private func watchdog(_ node: Node, nextInterval: @escaping () -> TimeInterval = { 15 }) -> OfflineReconnectWatchdog {
        return OfflineReconnectWatchdog(isOnline: { node.online },
                                        isReachable: { node.reachable },
                                        isReconnectPending: { node.pending },
                                        requestReconnect: { node.requests += 1 },
                                        nextInterval: nextInterval)
    }

    func testTheWatchdogAsksForAReconnectEveryFifteenSecondsWhileOfflineWithANetwork() {
        let node = Node()
        let dog = watchdog(node)
        let start = Date(timeIntervalSince1970: 1_000)

        XCTAssertFalse(dog.check(now: start), "the first look only starts the clock")
        XCTAssertFalse(dog.check(now: start.addingTimeInterval(14)))
        XCTAssertTrue(dog.check(now: start.addingTimeInterval(15)))
        XCTAssertEqual(node.requests, 1)

        // The clock starts again after each request.
        XCTAssertFalse(dog.check(now: start.addingTimeInterval(20)))
        XCTAssertTrue(dog.check(now: start.addingTimeInterval(30)))
        XCTAssertEqual(node.requests, 2)
    }

    func testTheWatchdogLeavesAPendingReconnectAndAnOnlineNodeAlone() {
        let node = Node()
        let dog = watchdog(node)
        let start = Date(timeIntervalSince1970: 1_000)
        dog.check(now: start)

        node.pending = true
        XCTAssertFalse(dog.check(now: start.addingTimeInterval(16)), "a pending reconnect would only be pushed back")
        node.pending = false
        XCTAssertTrue(dog.check(now: start.addingTimeInterval(17)))

        node.online = true
        XCTAssertFalse(dog.check(now: start.addingTimeInterval(60)))
        XCTAssertNil(dog.offlineSince, "an online node keeps no offline clock")
        XCTAssertEqual(node.requests, 1)
    }

    func testTheWatchdogDrawsItsIntervalAgainEachTimeItsClockStarts() {
        let node = Node()
        // The first interval goes to the watchdog's creation, the next to each start of its clock.
        var intervals: [TimeInterval] = [99, 12, 18]
        let dog = watchdog(node, nextInterval: { intervals.isEmpty ? 15 : intervals.removeFirst() })
        let start = Date(timeIntervalSince1970: 1_000)

        dog.check(now: start)
        XCTAssertEqual(dog.currentInterval, 12)
        XCTAssertFalse(dog.check(now: start.addingTimeInterval(11)))
        XCTAssertTrue(dog.check(now: start.addingTimeInterval(12)))
        XCTAssertEqual(dog.currentInterval, 18)
        XCTAssertFalse(dog.check(now: start.addingTimeInterval(29)))
        XCTAssertTrue(dog.check(now: start.addingTimeInterval(30)))
        XCTAssertEqual(node.requests, 2)
    }

    func testTheWatchdogsIntervalKeepsWithinThirtyPercentOfFifteenSeconds() {
        XCTAssertEqual(ReconnectBackoffCoordinator.jittered(15, unit: 0), 10.5, accuracy: 0.0001)
        XCTAssertEqual(ReconnectBackoffCoordinator.jittered(15, unit: 0.5), 15, accuracy: 0.0001)
        XCTAssertEqual(ReconnectBackoffCoordinator.jittered(15, unit: 1), 19.5, accuracy: 0.0001)
        for _ in 0..<200 {
            let drawn = ReconnectBackoffCoordinator.jittered(OfflineReconnectWatchdog.interval)
            XCTAssertGreaterThanOrEqual(drawn, 10.5)
            XCTAssertLessThanOrEqual(drawn, 19.5)
        }
    }

    func testWithoutANetworkTheWatchdogWaitsForItsReturn() {
        let node = Node()
        node.reachable = false
        let dog = watchdog(node)
        let start = Date(timeIntervalSince1970: 1_000)
        dog.check(now: start)
        XCTAssertFalse(dog.check(now: start.addingTimeInterval(60)))
        XCTAssertEqual(node.requests, 0)

        // The network is back but the node is not: the clock starts then.
        node.reachable = true
        XCTAssertFalse(dog.check(now: start.addingTimeInterval(61)))
        XCTAssertTrue(dog.check(now: start.addingTimeInterval(76)))
    }

    /// RU wave 1 (C5): each look of the watchdog tells the restricted-network mode, and while its passes keep the slow
    /// pace the watchdog asks for nothing; "Connect again" brings its requests back.
    func testTheWatchdogAsksForNothingWhileARestrictedNetworkKeepsTheSlowPace() {
        let node = Node()
        var clock: TimeInterval = 0
        let restricted = RestrictedNetworkMode(clock: { clock }, random: { 0.5 })
        let dog = OfflineReconnectWatchdog(isOnline: { node.online },
                                           isReachable: { node.reachable },
                                           isReconnectPending: { node.pending },
                                           requestReconnect: { node.requests += 1 },
                                           nextInterval: { 15 },
                                           restricted: restricted)
        let start = Date(timeIntervalSince1970: 1_000)
        func look(through seconds: ClosedRange<Int>) {
            for second in seconds {
                clock = TimeInterval(second)
                dog.check(now: start.addingTimeInterval(clock))
            }
        }

        // A look every second, as its timer looks: a reconnect every 15 s for 3 minutes, then the episode.
        look(through: 0...180)
        XCTAssertTrue(restricted.isRestricted)
        XCTAssertEqual(node.requests, 11)

        // An hour of slow passes, asked by nobody here.
        look(through: 181...3780)
        XCTAssertEqual(node.requests, 11)
        XCTAssertNil(dog.offlineSince)

        XCTAssertTrue(restricted.resume(.manual))
        look(through: 3781...3796)
        XCTAssertEqual(node.requests, 12, "full speed: the watchdog asks again 15 s on")
    }

    /// RU wave 1 (C5): connecting on a network that let nothing through for 3 minutes is restricted, with its one hint
    /// on the Network screen and the line under the name; the hint under the field stays that of connecting.
    /// KHANDAQ (redesign v2, C11 `networkPrefs`): the state screen's header is the kit's hero: the network's tile in the
    /// colour of the state over its title and meaning, red without a network.
    func testTheStateScreenHasTheKitsHeader() throws {
        func views(_ root: UIView) -> [UIView] {
            return root.subviews + root.subviews.flatMap { views($0) }
        }
        for (state, tint) in [(AirNetworkState.direct, KQColor.live), (.connecting, KQColor.ink3), (.offline, KQColor.danger)] {
            let screen = AirNetworkController(theme: ThemeAppearance.resolvedTheme(), state: { state }, reconnect: {})
            screen.loadViewIfNeeded()
            let all = views(screen.view)
            let tile = try XCTUnwrap(all.first { $0.accessibilityIdentifier == "air.network.tile" } as? AirHeroTile)
            XCTAssertEqual(tile.iconView.tintColor, tint, "\(state)")
            let title = try XCTUnwrap(all.first { $0.accessibilityIdentifier == "air.network.title" } as? UILabel)
            XCTAssertEqual(title.text, AirNetworkReport(state: state).title)
            XCTAssertEqual(title.textColor, state == .offline ? KQColor.danger : KQColor.ink)
            let meaning = try XCTUnwrap(all.first { $0.accessibilityIdentifier == "air.network.meaning" } as? UILabel)
            XCTAssertEqual(meaning.text, AirNetworkReport(state: state).meaning)
        }
    }

    func testARestrictedNetworkSaysSoWhereConnectingWas() {
        XCTAssertEqual(AirNetworkState(connection: .none, networkReachable: true, restricted: true), .restricted)
        XCTAssertEqual(AirNetworkState(connection: .none, networkReachable: true), .connecting)
        XCTAssertEqual(AirNetworkState(connection: .none, networkReachable: false, restricted: true), .offline)
        XCTAssertEqual(AirNetworkState(connection: .TCP, networkReachable: true, restricted: true), .relay)
        XCTAssertEqual(AirNetworkState(connection: .UDP, networkReachable: true, restricted: true), .direct)

        let report = AirNetworkReport(state: .restricted)
        XCTAssertEqual(report.title, String(localized: "air_network_title_restricted"))
        XCTAssertEqual(report.meaning, String(localized: "air_network_meaning_restricted"))
        XCTAssertEqual(report.internet, String(localized: "air_network_internet_yes"))
        XCTAssertEqual(report.link, String(localized: "air_network_link_none"))
        XCTAssertTrue(report.offersReconnect, "Connect again also brings the passes back to full speed")
        XCTAssertFalse(report.isAlarm, "the phone has internet: not the red of no network")
        XCTAssertFalse(report.isLive)

        let block = AirSelfView()
        block.setNetwork(.restricted, animated: false)
        XCTAssertTrue(block.accessibilityLabel?.hasSuffix(String(localized: "air_net_restricted")) ?? false,
                      block.accessibilityLabel ?? "")
        XCTAssertEqual(AirComposeHint.ownNode(.restricted), AirComposeHint.ownNode(.connecting))
        assertTranslated(["air_net_restricted", "air_network_title_restricted", "air_network_meaning_restricted"])
    }

    func testTheNetworkScreenSaysWhatEachStateMeans() {
        let direct = AirNetworkReport(state: .direct)
        XCTAssertTrue(direct.isLive)
        XCTAssertFalse(direct.isAlarm)
        XCTAssertFalse(direct.offersReconnect)
        XCTAssertEqual(direct.link, String(localized: "air_network_link_direct"))

        let relay = AirNetworkReport(state: .relay)
        XCTAssertTrue(relay.isLive)
        XCTAssertEqual(relay.link, String(localized: "air_network_link_relay"))

        let connecting = AirNetworkReport(state: .connecting)
        XCTAssertFalse(connecting.isLive)
        XCTAssertFalse(connecting.isAlarm, "connecting is not an alarm")
        XCTAssertTrue(connecting.offersReconnect)
        XCTAssertEqual(connecting.internet, String(localized: "air_network_internet_yes"))

        let offline = AirNetworkReport(state: .offline)
        XCTAssertTrue(offline.isAlarm, "only no network at all is red")
        XCTAssertFalse(offline.offersReconnect, "without internet a reconnect cannot help")
        XCTAssertEqual(offline.internet, String(localized: "air_network_internet_no"))

        let restricted = AirNetworkReport(state: .restricted)
        for report in [direct, relay, connecting, restricted, offline] {
            for words in [report.title, report.meaning] {
                XCTAssertFalse(words.isEmpty)
                XCTAssertNil(words.range(of: "[0-9]+\\.[0-9]+\\.[0-9]+\\.[0-9]+", options: .regularExpression), "an address in \(words)")
                XCTAssertFalse(words.lowercased().contains("probe"), "a probe code in \(words)")
            }
        }
    }

    func testTheHintUnderTheFieldSpeaksForOurNodeOnlyWhileItIsNotConnected() {
        XCTAssertNil(AirComposeHint.ownNode(.direct))
        XCTAssertNil(AirComposeHint.ownNode(.relay))
        XCTAssertEqual(AirComposeHint.ownNode(.connecting),
                       AirComposeHint(text: String(localized: "air_compose_hint_self_connecting"), dot: .transit))
        XCTAssertEqual(AirComposeHint.ownNode(.offline),
                       AirComposeHint(text: String(localized: "air_compose_hint_self_offline"), dot: .transit))
    }

    func testTheNodeStateIsAnnouncedOnlyWhenItChanges() {
        let before = AirSelfNetwork.state
        defer {
            AirSelfNetwork.update(before)
        }
        let other: AirNetworkState = before == .offline ? .relay : .offline
        var posts = 0
        let observer = NotificationCenter.default.addObserver(forName: AirSelfNetwork.didChange, object: nil, queue: nil) { _ in
            posts += 1
        }
        defer {
            NotificationCenter.default.removeObserver(observer)
        }
        AirSelfNetwork.update(other)
        AirSelfNetwork.update(other)
        XCTAssertEqual(posts, 1)
        XCTAssertEqual(AirSelfNetwork.state, other)
    }

    /// KHANDAQ (redesign v2, C02, the kit's .word; on Android AirTopBarTest): your photo in the top bar is one target
    /// of 44 with the photo of 34 in its middle; VoiceOver hears "You", your name and the state of your node, and has
    /// the Network screen as an action of the photo (the line under your name left the bar). The dot of your node shows
    /// while it is online, directly or through a relay.
    func testYourPhotoIsOneTargetWithTheNetworkScreenAsItsAction() {
        let block = AirSelfView()
        block.configure(name: "Samir Valiev", photo: nil)
        block.setNetwork(.relay, animated: false)
        let host = UIWindow(frame: CGRect(x: 0, y: 0, width: 300, height: 200))
        host.isHidden = false
        defer {
            host.isHidden = true
        }
        host.addSubview(block)
        block.frame.origin = CGPoint(x: 10, y: 60)
        block.setNeedsLayout()
        block.layoutIfNeeded()
        host.layoutIfNeeded()

        XCTAssertTrue(block.isAccessibilityElement)
        XCTAssertEqual(block.accessibilityIdentifier, "air.you")
        XCTAssertNil(block.accessibilityElements, "the line under the name is gone from the bar")
        XCTAssertEqual(block.accessibilityLabel, String(localized: "air_you") + ", " + NameDisplay.isolate("Samir Valiev")
                       + ", " + String(localized: "air_net_relay"))
        XCTAssertEqual(block.bounds.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos))
        XCTAssertEqual(block.tileView.bounds.width, AirSelfView.photoSide, accuracy: 0.5)
        XCTAssertEqual(block.tileView.center.x, block.bounds.midX, accuracy: 0.5)
        XCTAssertTrue(block.showsOnlineDot, "no dot while our node is online through a relay")

        var opened = 0
        block.onNetworkTap = {
            opened += 1
        }
        let action = block.accessibilityCustomActions?.first
        XCTAssertEqual(action?.name, String(localized: "air_settings_network"))
        if let action = action {
            _ = action.actionHandler?(action)
        }
        XCTAssertEqual(opened, 1, "the action does not open the Network screen")

        for (state, live) in [(AirNetworkState.direct, true), (.relay, true), (.connecting, false), (.restricted, false),
                              (.offline, false)] {
            block.setNetwork(state, animated: false)
            XCTAssertEqual(block.showsOnlineDot, live, "the dot of our node while \(state)")
            XCTAssertTrue(block.accessibilityLabel?.hasSuffix(AirSelfView.networkWords(state)) ?? false, "\(state)")
        }
    }

    /// KHANDAQ (redesign v2, C02; on Android a tap on the connection banner): the band of no network opens the Network
    /// screen on a tap, and VoiceOver hears it as a button, since the line under your name left the top bar.
    func testATapOnTheBandOfNoNetworkOpensTheNetworkScreen() {
        let band = AirNetworkBandView()
        XCTAssertTrue(band.accessibilityTraits & UIAccessibilityTraitStaticText != 0)
        XCTAssertFalse(band.accessibilityActivate(), "a band with nothing to open acts")
        var opened = 0
        band.onTap = {
            opened += 1
        }
        XCTAssertTrue(band.accessibilityTraits & UIAccessibilityTraitButton != 0)
        XCTAssertEqual(band.accessibilityHint, String(localized: "air_net_hint"))
        XCTAssertTrue(band.accessibilityActivate())
        XCTAssertEqual(opened, 1)
        XCTAssertTrue(band.gestureRecognizers?.contains { $0 is UITapGestureRecognizer } ?? false, "no tap on the band")
    }

    func testOnlyAMessageThatArrivedJustNowComesAsABand() {
        let becameActive = Date(timeIntervalSince1970: 1_000_000)
        let later = becameActive.addingTimeInterval(60)
        let now = later.timeIntervalSince1970

        XCTAssertTrue(NotificationFreshness.arrivedJustNow(sentAt: now - 2, becameActive: becameActive, now: later))
        XCTAssertTrue(NotificationFreshness.arrivedJustNow(sentAt: 0, becameActive: becameActive, now: later),
                      "a peer without msgV3 sends no time")
        XCTAssertFalse(NotificationFreshness.arrivedJustNow(sentAt: now - 60, becameActive: becameActive, now: later),
                       "a message delivered late was notified while away")

        let justBack = becameActive.addingTimeInterval(1)
        XCTAssertFalse(NotificationFreshness.arrivedJustNow(sentAt: justBack.timeIntervalSince1970, becameActive: becameActive, now: justBack),
                       "the backlog of the first seconds back was notified while away")
        XCTAssertFalse(NotificationFreshness.isPastEntryGrace(becameActive: becameActive, now: justBack))
        XCTAssertTrue(NotificationFreshness.isPastEntryGrace(becameActive: becameActive, now: becameActive.addingTimeInterval(3)))
    }

    /// KHANDAQ (notification parity, 2026-11-20): Realm hands the rows written together over in one change. The newest
    /// new one the filter passes notifies, not the newest of all alone: a 1:1 message under a muted Community one, a
    /// synced row, a notice or our own message. One at most, and never a row older than the newest known before the
    /// change (task 48: NotificationCoordinator.freshRows, the first of them the filter passes, as the app takes it).
    func testAChangeNotifiesTheNewestInsertedRowTheFilterPasses() {
        let known: TimeInterval = 1_000
        func pick(_ dates: [TimeInterval], passing: Set<Int>) -> Int? {
            return NotificationCoordinator.freshRows(dates: dates, after: known).first { passing.contains($0) }
        }

        XCTAssertEqual(pick([1_001], passing: [0]), 0, "one new message, as before")
        XCTAssertEqual(pick([1_002, 1_001], passing: [1]), 1, "the 1:1 message under a muted Community one")
        XCTAssertEqual(pick([1_003, 1_002, 1_001], passing: [1, 2]), 1, "one band for the change, the newest")
        XCTAssertEqual(pick([1_001, 1_003, 1_002], passing: [0, 2]), 2, "in whatever order the change lists them")
        XCTAssertNil(pick([1_002, 1_001], passing: []), "nothing in it notifies")
        XCTAssertNil(pick([], passing: [0]))
        XCTAssertNil(pick([999, 998], passing: [0, 1]), "older than the newest known: a synced row with its old date")
        XCTAssertNil(pick([1_002, 999], passing: [1]), "row 1 is older than the newest known")
        XCTAssertNil(pick([known], passing: [0]), "a row of the date of the newest known is not newer than it")

        var asked: [Int] = []
        let picked = NotificationCoordinator.freshRows(dates: [1_004, 1_003, 1_002, 1_001], after: known).first { row in
            asked.append(row)
            return row >= 1
        }
        XCTAssertEqual(picked, 1)
        XCTAssertEqual(asked, [0, 1], "the rows under the one that notifies are not even looked at")
    }

    func testAnInvitationIsANotificationOfItsOwnKind() {
        let invitation = NotificationAction.openGroupInvite(inviteIdentifier: "F00D")
        // A system notification keeps its action in userInfo; a tap on it later opens Requests.
        guard case .openGroupInvite(let identifier)? = NotificationAction(dictionary: invitation.archive()) else {
            return XCTFail("the system notification of an invitation does not come back as one")
        }
        XCTAssertEqual(identifier, "F00D")

        let request = NotificationAction.openRequest(requestUniqueIdentifier: "request")
        let chat = NotificationAction.openChat(chatUniqueIdentifier: "chat")
        XCTAssertEqual(invitation.bandHint, String(localized: "air_banner_hint_invite"))
        XCTAssertEqual(request.bandHint, String(localized: "air_banner_hint_request"))
        XCTAssertEqual(chat.bandHint, String(localized: "air_banner_hint"))
        XCTAssertEqual(Set([invitation.bandHint, request.bandHint, chat.bandHint]).count, 3, "two kinds tell the same")
    }

    func testTheBandsWindowBelongsToTheSceneAndShowsOnlyWithABand() {
        let window = NotificationWindow()
        XCTAssertNotNil(window.windowScene, "a window without a scene never shows")
        XCTAssertTrue(window.isHidden, "the window is up without a band")

        let hint = NotificationAction.openChat(chatUniqueIdentifier: "chat").bandHint
        window.showBanner(title: "Amina Safina", body: "See you at the station at 5:45",
                          tile: .person(initials: "AS", tone: 2), photo: nil, hint: hint) {}
        XCTAssertFalse(window.isHidden)
        let band = window.subviews.compactMap { $0 as? NotificationBannerView }.first
        XCTAssertEqual(band?.accessibilityIdentifier, "air.banner")
        XCTAssertEqual(band?.accessibilityLabel, "Amina Safina, See you at the station at 5:45")
        XCTAssertEqual(band?.accessibilityHint, String(localized: "air_banner_hint"))

        window.dismissBanner(animated: false)
        XCTAssertTrue(window.isHidden, "the window stays up after its band left")
    }

    private final class Session: NSObject, OCTSubmanagerUserDelegate, OCTSubmanagerGroupsDelegate {
        func submanagerUser(_ submanager: OCTSubmanagerUser, connectionStatusUpdate connectionStatus: OCTToxConnectionStatus) {}
        func submanagerGroups(_ submanager: OCTSubmanagerGroups, didReceiveInviteFromFriendNumber friendNumber: OCTToxFriendNumber,
                              invite inviteData: Data, groupName: String?) {}
        func submanagerGroups(_ submanager: OCTSubmanagerGroups, groupJoinDidFail failType: OCTToxGroupJoinFail, for chat: OCTChat) {}
    }

    /// A theme or language switch builds a new session for the same manager before the old one shuts
    /// down. The old one used to clear the delegates the new one had just taken, so after every switch
    /// an invitation reached nobody (no card, no band) and neither did the node's own status.
    func testTheOldSessionLeavesTheNewSessionsDelegatesAlone() {
        let user = OCTSubmanagerUserMock()
        let groups = OCTSubmanagerGroupsMock()
        let old = Session()
        let new = Session()
        user.delegate = new
        groups.delegate = new

        ActiveSessionCoordinator.releaseDelegates(user: user, groups: groups, heldBy: old)
        XCTAssertTrue(user.delegate === new, "the old session took the node's status from the new one")
        XCTAssertTrue(groups.delegate === new, "the old session took the invitations from the new one")

        ActiveSessionCoordinator.releaseDelegates(user: user, groups: groups, heldBy: new)
        XCTAssertNil(user.delegate, "a session that shuts down keeps its own delegate")
        XCTAssertNil(groups.delegate, "a session that shuts down keeps its own delegate")
    }

    /// A wake push used to only wait 25 seconds on connections that died while the phone slept, so the
    /// message it announced rarely arrived in time. It reconnects first now.
    func testAWakePushReconnectsAtOnce() {
        // RU wave 1 (C5): on a restricted network the passes go at full speed first, or the slow pace would skip it.
        var clock: TimeInterval = 0
        let restricted = RestrictedNetworkMode(clock: { clock }, random: { 0.5 })
        // 3 minutes of looks with a network and no way through.
        for second in stride(from: 0, through: RestrictedNetworkMode.triggerTime, by: 5) {
            clock = second
            restricted.update(network: true, reached: false)
        }
        XCTAssertTrue(restricted.isSlow)

        let bootstrap = OCTSubmanagerBootstrapMock()
        // A coordinator of its own: the shared one may have cleared the rests within the last 5 minutes.
        let coordinator = ReconnectBackoffCoordinator(clock: { clock })
        AppDelegate.reconnectForWake(bootstrap, status: .none, restricted: restricted, coordinator: coordinator)
        XCTAssertEqual(bootstrap.rebootstrapCount, 1, "the wake did not ask for an urgent reconnect")
        XCTAssertFalse(restricted.isSlow, "the wake left the passes slow")
        // docs/NETWORK.md rule 13: offline, the wake starts over, and no relay rests.
        XCTAssertEqual(bootstrap.forgetCount, 1, "the wake left the relays resting")

        let online = OCTSubmanagerBootstrapMock()
        AppDelegate.reconnectForWake(online, status: .TCP, restricted: restricted, coordinator: coordinator)
        XCTAssertEqual(online.rebootstrapCount, 1)
        XCTAssertEqual(online.forgetCount, 0, "online, the rests stand")
    }

    /// docs/NETWORK.md rule 67: back on the screen after more than 30 s, the relays are checked, our node online or
    /// not: toxcore forgets their stalls and pings each connected one, and for 15 s a pass takes no word of toxcore's
    /// that our node is online. Online, the pass of the return runs at once, as before; offline, the passes start over
    /// (rule 13). A shorter time away, or none known, checks nothing.
    func testAReturnAfterMoreThanThirtySecondsChecksTheRelays() {
        let restricted = RestrictedNetworkMode(clock: { 0 }, random: { 0.5 })
        // A coordinator of its own: the shared one may have cleared the rests within the last 5 minutes.
        let coordinator = ReconnectBackoffCoordinator(clock: { 0 })

        let online = OCTSubmanagerBootstrapMock()
        AppDelegate.reconnectForReturn(online, status: .TCP, away: 31, restricted: restricted, coordinator: coordinator)
        XCTAssertEqual(online.checkRelaysCount, 1, "the relays went unchecked")
        XCTAssertEqual(online.rebootstrapCount, 1, "no pass now")
        XCTAssertEqual(online.forgetCount, 0, "online, the rests stand")

        let offline = OCTSubmanagerBootstrapMock()
        AppDelegate.reconnectForReturn(offline, status: .none, away: 600, restricted: restricted,
                                       coordinator: coordinator)
        XCTAssertEqual(offline.checkRelaysCount, 1, "offline, the relays went unchecked")
        XCTAssertEqual(offline.forgetCount, 1, "offline, the passes did not start over")
        XCTAssertEqual(offline.rebootstrapCount, 1)

        let short = OCTSubmanagerBootstrapMock()
        AppDelegate.reconnectForReturn(short, status: .UDP, away: 30, restricted: restricted, coordinator: coordinator)
        XCTAssertEqual(short.checkRelaysCount + short.rebootstrapCount, 0, "30 s away, the connections still hold")

        let unknown = OCTSubmanagerBootstrapMock()
        AppDelegate.reconnectForReturn(unknown, status: .UDP, away: nil, restricted: restricted,
                                       coordinator: coordinator)
        XCTAssertEqual(unknown.checkRelaysCount + unknown.rebootstrapCount, 0, "no time away known")
    }

    /// RU wave 1: the log of a wake push tells how the wake found our node, with no address. After a long sleep
    /// toxcore can still say online, as its timeouts run on a clock that stops while the device sleeps; the wake then
    /// takes the online path, where 3 relays listed let no pass add one.
    func testAWakePushLogsHowItFoundOurNode() {
        let bootstrap = OCTSubmanagerBootstrapMock()
        bootstrap.wakeRelays = 3
        bootstrap.wakeIterate = OCTToxIterateTimes(sinceLast: 0.04, lastPause: 3_725, lastPauseAwake: 4.5,
                                                   sinceLastPause: 0.3)
        AppDelegate.reconnectForWake(bootstrap, status: .TCP, restricted: RestrictedNetworkMode(clock: { 0 }),
                                     coordinator: ReconnectBackoffCoordinator(clock: { 0 }))

        let line = NetworkDiagnosticsLog.snapshot().components(separatedBy: "\n").last { $0.contains("[push_wake]") }
        XCTAssertEqual(line?.components(separatedBy: "[push_wake] ").last,
                       "status=tcp relays=3 since_iterate=0s last_pause=1h02m last_pause_awake=4s last_pause_ago=0s")

        let never = OCTToxIterateTimes(sinceLast: -1, lastPause: 0, lastPauseAwake: 0, sinceLastPause: 0)
        XCTAssertEqual(AppDelegate.wakeDetail(status: .none, relays: 0, iterate: never),
                       "status=none relays=0 since_iterate=never last_pause=none")
    }

    /// RU wave 1: OCTTox keeps when tox_iterate ran and its last pause, a second or more without a run (the app
    /// suspended, the device asleep), with how much of that toxcore's own clock counted.
    func testTheIterateClockKeepsTheLastPauseAndHowMuchOfItToxcoresClockCounted() {
        let iterate = OCTToxIterateClock()
        XCTAssertEqual(iterate.times(at: 5).sinceLast, -1, "it never ran")
        XCTAssertEqual(iterate.times(at: 5).lastPause, 0)

        // The loop runs every 50 ms: no pause.
        for step in 0...20 {
            iterate.iterate(at: 100 + 0.05 * Double(step), uptime: 50 + 0.05 * Double(step))
        }
        let running = iterate.times(at: 101.03)
        XCTAssertEqual(running.sinceLast, 0.03, accuracy: 0.0001)
        XCTAssertEqual(running.lastPause, 0)

        // An hour asleep, of which toxcore's clock counted 4 s; the loop runs again at once as the app thaws.
        iterate.iterate(at: 3_701, uptime: 55)
        iterate.iterate(at: 3_701.05, uptime: 55.05)
        let woken = iterate.times(at: 3_701.25)
        XCTAssertEqual(woken.sinceLast, 0.2, accuracy: 0.0001)
        XCTAssertEqual(woken.lastPause, 3_600, accuracy: 0.0001)
        XCTAssertEqual(woken.lastPauseAwake, 4, accuracy: 0.0001)
        XCTAssertEqual(woken.sinceLastPause, 0.25, accuracy: 0.0001)
    }

    // MARK: - KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): connecting until somebody is heard from

    /// Back on the screen after more than 30 s, and only then, our node and the contacts are checked.
    func testOnlyAReturnAfterMoreThanThirtySecondsIsChecked() {
        XCTAssertTrue(AppDelegate.backgroundedLong(31))
        XCTAssertFalse(AppDelegate.backgroundedLong(30), "30 s away, the connections still hold")
        XCTAssertFalse(AppDelegate.backgroundedLong(nil), "no time away known")
    }

    /// While a return is checked (ReturnCheck), our node online as toxcore says reads connecting; offline, a restricted
    /// network and no network read as before.
    func testOurNodeOnlineReadsConnectingWhileAReturnIsChecked() {
        XCTAssertEqual(AirNetworkState(connection: .UDP, networkReachable: true, checkingAfterReturn: true),
                       .connecting)
        XCTAssertEqual(AirNetworkState(connection: .TCP, networkReachable: true, checkingAfterReturn: true),
                       .connecting)
        XCTAssertEqual(AirNetworkState(connection: .UDP, networkReachable: true, checkingAfterReturn: false), .direct)
        XCTAssertEqual(AirNetworkState(connection: .TCP, networkReachable: true), .relay)
        XCTAssertEqual(AirNetworkState(connection: .none, networkReachable: true, restricted: true,
                                       checkingAfterReturn: true), .restricted)
        XCTAssertEqual(AirNetworkState(connection: .none, networkReachable: false, checkingAfterReturn: true), .offline)
    }

    /// A change of what reads connecting of the contacts is announced with our node as it was: the screens read their
    /// rows again.
    func testAChangeOfTheContactsIsAnnouncedWithOurNodeAsItWas() {
        let before = AirSelfNetwork.state
        var posts = 0
        let observer = NotificationCenter.default.addObserver(forName: AirSelfNetwork.didChange, object: nil,
                                                              queue: nil) { _ in
            posts += 1
        }
        defer {
            NotificationCenter.default.removeObserver(observer)
        }
        AirSelfNetwork.update(before, contactsChanged: true)
        XCTAssertEqual(posts, 1, "the screens did not hear that the contacts changed")
        XCTAssertEqual(AirSelfNetwork.state, before)
        AirSelfNetwork.update(before)
        XCTAssertEqual(posts, 1)
    }

    /// While a return is checked, a contact toxcore lists online reads connecting: in a row, in the title and in a
    /// list to pick from (AirReach), and in the words of the list of contacts (FriendPresenceFormatter). Nothing of a
    /// message sent now is known to arrive now. A contact offline reads as before.
    func testAContactOnlineReadsConnectingWhileAReturnIsChecked() throws {
        let checked = AirReach.friend(connection: .UDP, lastSeenOnlineInterval: 0, now: 0, checkingAfterReturn: true)
        XCTAssertEqual(checked, .connecting)
        XCTAssertFalse(checked.isLive)
        XCTAssertEqual(AirReach.friend(connection: .TCP, lastSeenOnlineInterval: 0, now: 0, checkingAfterReturn: true),
                       .connecting)
        XCTAssertEqual(AirReach.friend(connection: .UDP, lastSeenOnlineInterval: 0, now: 0), .direct)
        let away = AirReach.friend(connection: .none, lastSeenOnlineInterval: 100, now: 400, checkingAfterReturn: true)
        XCTAssertEqual(away, .away(secondsAgo: 300))
        // Approximately (PRS-02, 12.7): connecting shows as somebody here within the day.
        XCTAssertEqual(AirReach.friend(connection: .UDP, lastSeenOnlineInterval: 0, now: 0, approximate: true,
                                       checkingAfterReturn: true), .approximate(.connecting))
        XCTAssertFalse(AirReach.isOnline(connection: .UDP, ownNode: .direct, checkingAfterReturn: true))
        XCTAssertTrue(AirReach.isOnline(connection: .UDP, ownNode: .direct))

        let setting = (OnlineSeenNow.setting, OnlineSeenNow.restoredAt)
        defer {
            OnlineSeenNow.update(setting: setting.0, restoredAt: setting.1)
        }
        OnlineSeenNow.update(setting: .everyone, restoredAt: 0)
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.connectionStatus = .UDP
        friend.isConnected = true
        let words = FriendPresenceFormatter.presence(for: friend, checkingAfterReturn: true)
        XCTAssertEqual(words.text, String(localized: "connecting_label"))
        XCTAssertFalse(words.isOnline, "a dot on a contact not heard from since the return")
        let heard = FriendPresenceFormatter.presence(for: friend)
        XCTAssertEqual(heard.text, String(localized: "status_online"))
        XCTAssertTrue(heard.isOnline)
    }

    // MARK: - The band of no network (0.2.57)

    /// The time of a test: work runs when the test moves the clock past it, in the order it falls due.
    private final class Clock: AirNoticeScheduling {
        private var now: TimeInterval = 0
        private var pending: [(at: TimeInterval, id: Int, work: () -> Void)] = []
        private var lastId = 0

        func schedule(after delay: TimeInterval, _ work: @escaping () -> Void) -> AirNoticeTimer {
            lastId += 1
            let id = lastId
            pending.append((at: now + delay, id: id, work: work))
            return AirNoticeTimer { [weak self] in
                self?.pending.removeAll { $0.id == id }
            }
        }

        func advance(_ seconds: TimeInterval) {
            let end = now + seconds
            while let next = pending.filter({ $0.at <= end + 1e-9 }).min(by: { ($0.at, $0.id) < ($1.at, $1.id) }) {
                pending.removeAll { $0.id == next.id }
                now = next.at
                next.work()
            }
            now = end
        }
    }

    private final class Phases {
        var seen: [AirNetworkNoticePhase] = []
    }

    private func makeNotice(_ clock: Clock, _ phases: Phases) -> AirNetworkNotice {
        return AirNetworkNotice(scheduler: clock) { _, current in
            phases.seen.append(current)
        }
    }

    func testANetworkGoneForLessThanThreeSecondsShowsNothing() {
        let clock = Clock()
        let phases = Phases()
        let notice = makeNotice(clock, phases)
        notice.nodeChanged(online: true)

        // A handover from Wi-Fi to mobile data.
        notice.networkChanged(available: false)
        clock.advance(2.9)
        notice.networkChanged(available: true)
        clock.advance(60)
        XCTAssertEqual(notice.phase, .hidden)

        // Drops that add up to more than 3 s show nothing either: it takes 3 s in a row.
        for _ in 0..<5 {
            notice.networkChanged(available: false)
            clock.advance(2)
            notice.networkChanged(available: true)
            clock.advance(0.5)
        }
        XCTAssertEqual(phases.seen, [])
    }

    func testThreeSecondsWithoutANetworkShowTheBandForAsLongAsThereIsNone() {
        let clock = Clock()
        let phases = Phases()
        let notice = makeNotice(clock, phases)
        notice.nodeChanged(online: true)

        notice.networkChanged(available: false)
        clock.advance(2.99)
        XCTAssertEqual(notice.phase, .hidden)
        clock.advance(0.01)
        XCTAssertEqual(notice.phase, .offline)

        // Our node gives up in the meantime; the band keeps saying there is no network.
        notice.nodeChanged(online: false)
        clock.advance(600)
        XCTAssertEqual(notice.phase, .offline)
        XCTAssertEqual(phases.seen, [.offline])
    }

    func testTheNetworkBackSaysConnectingThenBackOnlineThenTheBandGoes() {
        let clock = Clock()
        let phases = Phases()
        let notice = makeNotice(clock, phases)
        notice.nodeChanged(online: true)
        notice.networkChanged(available: false)
        clock.advance(3)
        notice.nodeChanged(online: false)

        notice.networkChanged(available: true)
        XCTAssertEqual(notice.phase, .connecting)
        clock.advance(12)
        XCTAssertEqual(notice.phase, .connecting)

        notice.nodeChanged(online: true)
        XCTAssertEqual(notice.phase, .backOnline)
        clock.advance(1.49)
        XCTAssertEqual(notice.phase, .backOnline)
        clock.advance(0.01)
        XCTAssertEqual(notice.phase, .hidden)
        XCTAssertEqual(phases.seen, [.offline, .connecting, .backOnline, .hidden])
    }

    func testANodeThatStayedOnlineIsBackOnlineAtOnce() {
        let clock = Clock()
        let phases = Phases()
        let notice = makeNotice(clock, phases)
        notice.nodeChanged(online: true)
        notice.networkChanged(available: false)
        clock.advance(5)

        notice.networkChanged(available: true)
        XCTAssertEqual(notice.phase, .backOnline)
        clock.advance(1.5)
        XCTAssertEqual(phases.seen, [.offline, .backOnline, .hidden])
    }

    func testConnectingGivesUpThirtySecondsAfterTheNetworkCameBack() {
        let clock = Clock()
        let phases = Phases()
        let notice = makeNotice(clock, phases)
        notice.networkChanged(available: false)
        // The 30 s count from the network's return, not from the loss.
        clock.advance(40)

        notice.networkChanged(available: true)
        clock.advance(29.9)
        XCTAssertEqual(notice.phase, .connecting)
        clock.advance(0.1)
        XCTAssertEqual(notice.phase, .hidden)

        // The line under the name says the rest; our node online later brings no band.
        notice.nodeChanged(online: true)
        clock.advance(10)
        XCTAssertEqual(phases.seen, [.offline, .connecting, .hidden])
    }

    func testOurNodeConnectingWithANetworkIsNotThisNotice() {
        let clock = Clock()
        let phases = Phases()
        let notice = makeNotice(clock, phases)
        notice.networkChanged(available: true)
        notice.nodeChanged(online: false)
        clock.advance(60)
        notice.nodeChanged(online: true)
        notice.nodeChanged(online: false)
        clock.advance(60)
        XCTAssertEqual(notice.phase, .hidden)
        XCTAssertEqual(phases.seen, [])
    }

    func testTheNetworkGoneAgainWhileTheBandIsUpSaysNoNetworkAfterThreeSeconds() {
        let clock = Clock()
        let phases = Phases()
        let notice = makeNotice(clock, phases)
        notice.networkChanged(available: false)
        clock.advance(3)
        notice.networkChanged(available: true)
        XCTAssertEqual(notice.phase, .connecting)

        // A short drop while it connects changes nothing.
        notice.networkChanged(available: false)
        clock.advance(2.9)
        XCTAssertEqual(notice.phase, .connecting)
        clock.advance(0.1)
        XCTAssertEqual(notice.phase, .offline)

        // Gone again while it says Back online: the band leaves on time and comes back at 3 s.
        notice.nodeChanged(online: true)
        notice.networkChanged(available: true)
        XCTAssertEqual(notice.phase, .backOnline)
        notice.networkChanged(available: false)
        clock.advance(1.5)
        XCTAssertEqual(notice.phase, .hidden)
        clock.advance(1.5)
        XCTAssertEqual(notice.phase, .offline)
        XCTAssertEqual(phases.seen, [.offline, .connecting, .offline, .backOnline, .hidden, .offline])
    }

    func testAScreenReaderHearsTheTitleOnceEachTimeTheBandComes() {
        let clock = Clock()
        let notice = makeNotice(clock, Phases())
        XCTAssertFalse(notice.takeAnnouncement(), "nothing to say while the band is gone")

        notice.networkChanged(available: false)
        clock.advance(3)
        XCTAssertTrue(notice.takeAnnouncement())
        XCTAssertFalse(notice.takeAnnouncement(), "a second screen with the band heard it again")

        notice.networkChanged(available: true)
        XCTAssertEqual(notice.phase, .connecting)
        XCTAssertFalse(notice.takeAnnouncement(), "the band did not come again, its words changed")
        clock.advance(30)

        notice.networkChanged(available: false)
        clock.advance(3)
        XCTAssertTrue(notice.takeAnnouncement())
    }

    func testTheBandSaysEachPhaseAndGoesWhenHidden() {
        let band = AirNetworkBandView()
        XCTAssertTrue(band.isHidden)
        band.show(.offline, animated: false)
        XCTAssertFalse(band.isHidden)
        // A screen reader hears the line too, also where a large text size leaves it off the band.
        XCTAssertEqual(band.accessibilityLabel,
                       String(localized: "air_net_band_offline") + ". " + String(localized: "air_net_band_offline_line"))
        band.show(.connecting, animated: false)
        XCTAssertEqual(band.accessibilityLabel, String(localized: "air_net_band_connecting"))
        band.show(.backOnline, animated: false)
        XCTAssertEqual(band.accessibilityLabel, String(localized: "air_net_band_back"))
        band.show(.hidden, animated: false)
        XCTAssertTrue(band.isHidden)
    }

    /// KHANDAQ (QA 20.12.2026): in Saved Messages nothing waits for the network, so the band's line says the notes stay
    /// on this device; the words in sight change at once, and elsewhere the line is what the messages do.
    func testTheBandOfSavedMessagesSaysTheNotesNeedNoNetwork() {
        let title = String(localized: "air_net_band_offline")
        let saved = String(localized: "air_net_band_offline_line_saved")
        let messages = String(localized: "air_net_band_offline_line")
        XCTAssertNotEqual(saved, messages)
        XCTAssertNotEqual(saved, "air_net_band_offline_line_saved", "the key has no words")
        let band = AirNetworkBandView()
        band.savedNotes = true
        band.show(.offline, animated: false)
        XCTAssertEqual(band.accessibilityLabel, title + ". " + saved)
        band.savedNotes = false
        XCTAssertEqual(band.accessibilityLabel, title + ". " + messages)
        band.savedNotes = true
        XCTAssertEqual(band.accessibilityLabel, title + ". " + saved)
        band.show(.connecting, animated: false)
        XCTAssertEqual(band.accessibilityLabel, String(localized: "air_net_band_connecting"))
    }

    // MARK: - KHANDAQ (APP-13 i2, docs/SPOKEN.md section 5): the title of the band, once it is open

    /// The band says its title once it is open, after what VoiceOver is saying, not as it begins to open; nothing more
    /// while it shows, as its words change, nor as it goes.
    func testTheBandSaysItsTitleOnceItIsOpen() {
        let ear = listenToBands()
        let clock = Clock()
        let notice = offline(clock)
        let band = bandOnAScreen()
        ear.cameAt = Date()
        band.follow(notice, animated: true)
        XCTAssertEqual(ear.heard, [], "the band spoke as it began to open")

        waitUntil("the band said its title") { !ear.heard.isEmpty }
        XCTAssertEqual(ear.heard, [String(localized: "air_net_band_offline")])
        XCTAssertEqual(ear.queued, [true], "the band spoke over what VoiceOver was saying")
        XCTAssertGreaterThanOrEqual(ear.after.first ?? 0, KQMotion.duration(KQMotion.layout) - 0.01,
                                    "the band spoke before it was open")

        notice.networkChanged(available: true)
        band.follow(notice, animated: true)
        XCTAssertEqual(notice.phase, .connecting)
        settle(KQMotion.layout * 2)
        clock.advance(AirNetworkNotice.connectingCap)
        band.follow(notice, animated: true)
        XCTAssertEqual(notice.phase, .hidden)
        settle(KQMotion.layout * 2)
        XCTAssertEqual(ear.heard, [String(localized: "air_net_band_offline")], "the band spoke again")
    }

    /// With Reduce Motion the band is there at once, its words fading in, and so is its title; with no motion too.
    func testWithReduceMotionOrNoMotionTheBandSaysItsTitleAtOnce() {
        let ear = listenToBands(reduce: true)
        let clock = Clock()
        let notice = offline(clock)
        let band = bandOnAScreen()
        band.follow(notice, animated: true)
        XCTAssertEqual(ear.heard, [String(localized: "air_net_band_offline")], "with Reduce Motion the title waited")
        XCTAssertEqual(ear.queued, [true])

        notice.networkChanged(available: true)
        clock.advance(AirNetworkNotice.connectingCap)
        band.follow(notice, animated: false)
        AirNetworkBandView.reduceMotion = { false }
        notice.networkChanged(available: false)
        clock.advance(AirNetworkNotice.offlineDelay)
        band.follow(notice, animated: false)
        XCTAssertEqual(ear.heard.count, 2, "with no motion the title waited")
        settle(KQMotion.layout * 2)
        XCTAssertEqual(ear.heard.count, 2, "the title was said again")
    }

    /// A band that goes before it is open says nothing.
    func testABandThatGoesBeforeItIsOpenSaysNothing() {
        let ear = listenToBands()
        let clock = Clock()
        let notice = offline(clock)
        let band = bandOnAScreen()
        band.follow(notice, animated: true)
        notice.networkChanged(available: true)
        clock.advance(AirNetworkNotice.connectingCap)
        XCTAssertEqual(notice.phase, .hidden)
        band.follow(notice, animated: true)
        settle(KQMotion.layout * 3)
        XCTAssertEqual(ear.heard, [], "a band that went on its way in spoke")
    }

    /// Each time the band comes its title is said once, by the first screen with the band on it; another screen that
    /// shows the same band says nothing.
    func testEachTimeTheBandComesTheFirstScreenSaysItsTitleOnce() {
        let ear = listenToBands()
        let clock = Clock()
        let notice = offline(clock)
        let first = bandOnAScreen()
        let second = bandOnAScreen()
        for round in 1...2 {
            first.follow(notice, animated: true)
            second.follow(notice, animated: true)
            waitUntil("the title was said, round \(round)") { ear.heard.count >= round }
            settle(KQMotion.layout * 2)
            XCTAssertEqual(ear.heard.count, round, "another screen said the title too")
            notice.networkChanged(available: true)
            clock.advance(AirNetworkNotice.connectingCap)
            first.follow(notice, animated: false)
            second.follow(notice, animated: false)
            notice.networkChanged(available: false)
            clock.advance(AirNetworkNotice.offlineDelay)
        }
        XCTAssertEqual(ear.heard, Array(repeating: String(localized: "air_net_band_offline"), count: 2))
    }

    /// What the bands told a screen reader, in order: for each, whether it was to be said after what VoiceOver is
    /// saying, and the seconds since the band began to come.
    private final class BandEar {
        var heard: [String] = []
        var queued: [Bool] = []
        var after: [TimeInterval] = []
        var cameAt = Date.distantPast
    }

    /// Listens to the bands through AirNetworkBandView.post, Reduce Motion `reduce`, until the test ends.
    private func listenToBands(reduce: Bool = false) -> BandEar {
        let ear = BandEar()
        let postBefore = AirNetworkBandView.post
        let reduceBefore = AirNetworkBandView.reduceMotion
        AirNetworkBandView.post = { notification, argument in
            guard notification == UIAccessibilityAnnouncementNotification else {
                return
            }
            let words = argument as? NSAttributedString
            ear.heard.append(words?.string ?? (argument as? String) ?? String(describing: argument))
            ear.queued.append(words.map { $0.isEqual(to: TheirVideosAskedFor.queued($0.string)) } ?? false)
            ear.after.append(Date().timeIntervalSince(ear.cameAt))
        }
        AirNetworkBandView.reduceMotion = { reduce }
        addTeardownBlock {
            AirNetworkBandView.post = postBefore
            AirNetworkBandView.reduceMotion = reduceBefore
        }
        return ear
    }

    /// A notice of the test's own with the band up: no network for 3 s.
    private func offline(_ clock: Clock) -> AirNetworkNotice {
        let notice = makeNotice(clock, Phases())
        notice.networkChanged(available: false)
        clock.advance(AirNetworkNotice.offlineDelay)
        XCTAssertEqual(notice.phase, .offline)
        return notice
    }

    /// A band at the top of a screen of the test's own in the app's scene, as a conversation has it: over what it
    /// pushes down as it opens. The window goes at the end of the test.
    private func bandOnAScreen() -> AirNetworkBandView {
        let screen = UIViewController()
        let band = AirNetworkBandView()
        let column = UIStackView(arrangedSubviews: [band, UIView()])
        column.axis = .vertical
        screen.view.addSubview(column)
        column.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            column.topAnchor.constraint(equalTo: screen.view.safeAreaLayoutGuide.topAnchor),
            column.leadingAnchor.constraint(equalTo: screen.view.leadingAnchor),
            column.trailingAnchor.constraint(equalTo: screen.view.trailingAnchor),
            column.bottomAnchor.constraint(equalTo: screen.view.bottomAnchor),
        ])
        band.layoutHost = { [weak screen] in
            screen?.view.layoutIfNeeded()
        }
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.windowScene = AppDelegate.shared.window?.windowScene
        window.rootViewController = screen
        window.isHidden = false
        screen.view.layoutIfNeeded()
        addTeardownBlock {
            window.isHidden = true
            window.rootViewController = nil
        }
        return band
    }

    private func waitUntil(_ what: String, file: StaticString = #filePath, line: UInt = #line,
                           _ condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(3)
        while !condition() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
        XCTAssertTrue(condition(), "not in 3 s: \(what)", file: file, line: line)
    }

    private func settle(_ seconds: TimeInterval) {
        RunLoop.current.run(until: Date().addingTimeInterval(seconds))
    }

    // MARK: - KHANDAQ (13.12.2026): our own connection status, without the core's lock

    /// A real OCTTox with no network: it never connects by itself.
    private static func quietTox() throws -> OCTTox {
        let options = OCTToxOptions()
        options.udpEnabled = false
        options.ipv6Enabled = false
        options.localDiscoveryEnabled = false
        return try OCTTox(options: options, savedData: nil)
    }

    /// The status the core last reported through its callback is what the app reads, not a reading of the core: here
    /// the callback says UDP while the core, with no network, would say none.
    func testOurConnectionStatusIsWhatTheCoreLastReported() throws {
        let tox = try Self.quietTox()
        XCTAssertEqual(tox.connectionStatus, .none, "a new core is offline")

        typealias Callback = @convention(c) (OpaquePointer?, Int32, UnsafeMutableRawPointer?) -> Void
        let symbol = try XCTUnwrap(dlsym(UnsafeMutableRawPointer(bitPattern: -2), "connectionStatusCallback"),
                                   "the callback of objcTox")
        let callback = unsafeBitCast(symbol, to: Callback.self)
        let me = Unmanaged.passUnretained(tox).toOpaque()

        callback(nil, 2, me) // TOX_CONNECTION_UDP
        XCTAssertEqual(tox.connectionStatus, .UDP)
        callback(nil, 1, me) // TOX_CONNECTION_TCP
        XCTAssertEqual(tox.connectionStatus, .TCP)
        callback(nil, 0, me) // TOX_CONNECTION_NONE
        XCTAssertEqual(tox.connectionStatus, .none)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1)) // the callback's word to the delegate, on main
    }

    /// The offline watchdog looks at our node from a timer of the main thread. While the tox queue is held for 5 s (as
    /// a tox thread that gets no CPU in the background holds it), that look still takes no time.
    func testTheWatchdogsLookDoesNotWaitForABusyToxQueue() throws {
        let tox = try Self.quietTox()
        tox.start()
        defer { tox.stop() }
        let held = expectation(description: "the tox queue was held")
        let hold: @convention(block) () -> Void = {
            held.fulfill()
            Thread.sleep(forTimeInterval: 5)
        }
        let released = expectation(description: "the tox queue was let go")
        DispatchQueue.global(qos: .userInitiated).async {
            tox.perform(NSSelectorFromString("performSyncBlockOnToxQueue:"), with: hold)
            released.fulfill()
        }
        wait(for: [held], timeout: 5)

        var took: TimeInterval?
        var seen: OCTToxConnectionStatus?
        let looked = expectation(description: "the watchdog looked")
        let timer = Timer(timeInterval: 0.05, repeats: false) { _ in
            let start = ProcessInfo.processInfo.systemUptime
            seen = tox.connectionStatus
            took = ProcessInfo.processInfo.systemUptime - start
            looked.fulfill()
        }
        RunLoop.main.add(timer, forMode: .commonModes)
        wait(for: [looked], timeout: 8)
        XCTAssertEqual(seen, OCTToxConnectionStatus.none)
        XCTAssertLessThan(try XCTUnwrap(took), 0.2, "the main thread waited for the tox queue")
        wait(for: [released], timeout: 8)
    }
}
