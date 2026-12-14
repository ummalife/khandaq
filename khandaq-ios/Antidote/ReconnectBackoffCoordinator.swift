// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// Exponential backoff for DHT rebootstrap (Android ReconnectBackoffCoordinator parity).
final class ReconnectBackoffCoordinator {
    static let shared = ReconnectBackoffCoordinator()

    enum Reason: String {
        case networkChange = "NETWORK_CHANGE"
        case offlinePeriodic = "OFFLINE_PERIODIC"
        case manual = "MANUAL"
    }

    private static let baseDelay: TimeInterval = 1
    private static let maxDelay: TimeInterval = 30
    private static let maxAttempts = 12
    /// KHANDAQ (RU wave 1, docs/NETWORK.md rule 4): every timer that starts a bootstrap pass is off by up to 30 %
    /// either way, so that passes do not keep a beat a network filter could follow.
    static let jitter = 0.30
    /// The attempt a reconnect request is for, in the userInfo of khandaqManualReconnectRequested.
    static let attemptKey = "attempt"
    /// KHANDAQ (RU wave 1, docs/NETWORK.md rule 13): the app in front, a push wake or a background fetch clear the
    /// relays' rests and failure counts this long after the last clear at the soonest. Rests are what moves a pass past
    /// the head of the list, and wakes come every 15 to 25 s while a message waits: clearing on each one kept every
    /// pass on the same first relays.
    static let relayClearInterval: TimeInterval = 5 * 60

    private(set) var attempt = 0
    private var pendingWork: DispatchWorkItem?
    private let clock: () -> TimeInterval
    /// When the relays' rests and failure counts were last cleared, on `clock`; nil before the first time.
    private var relaysClearedAt: TimeInterval?

    /// A reconnect waits for its delay; another request would only push it back.
    var isReconnectPending: Bool {
        return pendingWork != nil
    }

    /// `clock`: seconds on a clock that only goes forward, also while the device sleeps. The app has the one shared
    /// coordinator; a test makes its own, on a clock of its own.
    init(clock: @escaping () -> TimeInterval = RestrictedNetworkMode.monotonicClock) {
        self.clock = clock
    }

    /// KHANDAQ (RU wave 1, docs/NETWORK.md rule 13): starting over, the attempts count from the first again, and a
    /// retry still waiting for its delay goes: the pass that starts over takes its place.
    func restart() {
        pendingWork?.cancel()
        pendingWork = nil
        attempt = 0
    }

    /// KHANDAQ (RU wave 1, docs/NETWORK.md rule 13): the app came to the front, a push woke it, or the system gave it a
    /// background fetch. While our node is offline that starts over at full speed, however short the time away: the
    /// backoff counts from nothing, the restricted-network mode's passes go at full speed, and a pass runs now. The
    /// relays' rests and failure counts go too, unless they went less than 5 minutes ago (relayClearInterval). True
    /// when it started over; online, nothing changes.
    @discardableResult
    func startOverIfOffline(_ why: RestrictedNetworkMode.Resume,
                            status: OCTToxConnectionStatus,
                            bootstrap: OCTSubmanagerBootstrap,
                            restricted: RestrictedNetworkMode = .shared,
                            passBackoff: BootstrapPassBackoff = .shared) -> Bool {
        guard status == .none else {
            return false
        }
        // KHANDAQ (task 10, power P8): the pass that starts over runs at once.
        passBackoff.restart()
        let now = clock()
        let clear = relaysClearedAt.map { now - $0 >= Self.relayClearInterval } ?? true
        NetworkDiagnosticsLog.log("start_over",
                                  detail: "\(why.rawValue) attempts_reset=\(attempt) rests=\(clear ? "cleared" : "kept")")
        if clear {
            bootstrap.forgetRelayFailures()
            relaysClearedAt = now
        }
        restart()
        restricted.resume(why)
        bootstrap.rebootstrapOnNetworkChange()
        return true
    }

    /// KHANDAQ (RU wave 1, docs/NETWORK.md rule 13): another network, or the user asked to connect again. The relays
    /// start over every time: none rests, no failure counts, the passes beside 3 connected relays start their turn at
    /// the head of the list, and on another network the handshakes begun on the one before hold no pass back. The
    /// 5 minutes before a wake clears again count from now.
    func startRelaysOver(_ bootstrap: OCTSubmanagerBootstrap, newNetwork: Bool) {
        bootstrap.startRelaysOver(onNewNetwork: newNetwork)
        relaysClearedAt = clock()
    }

    func onConnectionRestored() {
        pendingWork?.cancel()
        pendingWork = nil
        if attempt > 0 {
            NetworkDiagnosticsLog.log("reconnect_ok", detail: "attempts_reset=\(attempt)")
        }
        attempt = 0
    }

    func scheduleReconnect(reason: Reason, urgent: Bool) {
        pendingWork?.cancel()

        if urgent {
            attempt = 0
        }

        let currentAttempt = attempt
        let delay = urgent ? 0 : Self.computeDelay(attemptIndex: currentAttempt)

        NetworkDiagnosticsLog.log("reconnect_scheduled",
                                  detail: "reason=\(reason.rawValue) urgent=\(urgent) attempt=\(currentAttempt) delay=\(delay)")

        let work = DispatchWorkItem { [weak self] in
            self?.executeReconnect(reason: reason, attempt: currentAttempt)
        }
        pendingWork = work

        if delay <= 0 {
            DispatchQueue.main.async(execute: work)
        } else {
            DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
        }
    }

    private func executeReconnect(reason: Reason, attempt currentAttempt: Int) {
        pendingWork = nil
        NetworkDiagnosticsLog.log("reconnect_attempt", detail: "\(reason.rawValue) attempt=\(currentAttempt)")

        NotificationCenter.default.post(name: .khandaqManualReconnectRequested,
                                        object: reason,
                                        userInfo: [Self.attemptKey: currentAttempt])

        DispatchQueue.main.asyncAfter(deadline: .now() + 4) { [weak self] in
            guard let self = self else { return }
            guard let toxManager = ActiveSessionCoordinator.sharedToxManagerForReconnect() else { return }

            if toxManager.user.connectionStatus == .none {
                NetworkDiagnosticsLog.log("reconnect_still_offline", detail: reason.rawValue)
                self.scheduleRetryIfStillOffline(reason: reason)
            }
        }
    }

    func scheduleRetryIfStillOffline(reason: Reason) {
        // KHANDAQ: a failed attempt is reported twice, by "rebootstrap completed" (posted 3 s into the
        // rebootstrap) and by the 4 s check in executeReconnect. A reconnect already scheduled answers
        // both. Each report used to count as an attempt and start a retry of its own, never cancelling
        // the one before, so the backoff gave up after half its attempts.
        if pendingWork != nil {
            return
        }
        // KHANDAQ (RU wave 1, C5): on a restricted network the passes keep their slow pace, which would only skip
        // the retry's pass.
        if RestrictedNetworkMode.shared.isSlow {
            return
        }

        attempt += 1
        if attempt >= Self.maxAttempts {
            NetworkDiagnosticsLog.log("reconnect_give_up", detail: "max=\(Self.maxAttempts)")
            return
        }

        // As on Android, the retry is the next reconnect, delayed once by the backoff. It used to wait
        // the backoff and then schedule a reconnect that waited it again.
        NetworkDiagnosticsLog.log("reconnect_retry_scheduled", detail: "next=\(attempt)")
        scheduleReconnect(reason: reason, urgent: false)
    }

    private static func computeDelay(attemptIndex: Int) -> TimeInterval {
        let exp = baseDelay * pow(2, Double(min(attemptIndex, 5)))
        let capped = min(exp, maxDelay)
        return jittered(capped)
    }

    /// `interval` with ±30 % jitter: `unit` 0 gives 70 % of it, 0.5 the interval itself, 1 gives 130 %.
    static func jittered(_ interval: TimeInterval, unit: Double = Double.random(in: 0...1)) -> TimeInterval {
        let clamped = min(max(unit, 0), 1)
        return interval * (1 - jitter + 2 * jitter * clamped)
    }
}

/// The offline watchdog (redesign stage 3, E4; TrifaToxService on Android): while our node stays
/// offline on a phone that has a network, a reconnect is asked for every 15 seconds. The backoff alone
/// only answered a network change or a rebootstrap that had just failed, and gave up after its twelve
/// attempts, so a node that dropped while the network stayed up waited for toxcore's own slow retry.
/// KHANDAQ (RU wave 1): the 15 seconds have ±30 % jitter, drawn again each time the clock starts. KHANDAQ (RU wave 1,
/// C5): each look also tells the restricted-network mode, and while its passes keep the slow pace the watchdog asks
/// for nothing: the bootstrap runs one every 2 to 5 minutes by itself.
/// KHANDAQ (task 10, power P3): it looked every second, online too. It looks now when told our node's status or the
/// network changed (poke), and while our node is offline with a network, when its clock is due, every 15 s at the
/// latest: often enough for the restricted-network mode, which takes looks more than 30 s apart for a suspension.
final class OfflineReconnectWatchdog {
    static let interval: TimeInterval = 15
    /// How soon the watchdog looks again when its clock is due but a reconnect is still pending.
    static let tick: TimeInterval = 1
    /// The longest the watchdog goes without a look while our node is offline with a network.
    static let offlineLook: TimeInterval = 15

    private let isOnline: () -> Bool
    private let isReachable: () -> Bool
    private let isReconnectPending: () -> Bool
    private let requestReconnect: () -> Void
    private let nextInterval: () -> TimeInterval
    private let restricted: RestrictedNetworkMode?
    private var timer: Timer?
    private var started = false
    private(set) var offlineSince: Date?
    /// How long the node is to stay offline from `offlineSince` before the watchdog asks.
    private(set) var currentInterval: TimeInterval

    init(isOnline: @escaping () -> Bool,
         isReachable: @escaping () -> Bool,
         isReconnectPending: @escaping () -> Bool = { ReconnectBackoffCoordinator.shared.isReconnectPending },
         requestReconnect: @escaping () -> Void = {
             ReconnectBackoffCoordinator.shared.scheduleReconnect(reason: .offlinePeriodic, urgent: false)
         },
         nextInterval: @escaping () -> TimeInterval = {
             ReconnectBackoffCoordinator.jittered(OfflineReconnectWatchdog.interval)
         },
         restricted: RestrictedNetworkMode? = nil) {
        self.isOnline = isOnline
        self.isReachable = isReachable
        self.isReconnectPending = isReconnectPending
        self.requestReconnect = requestReconnect
        self.nextInterval = nextInterval
        self.restricted = restricted
        self.currentInterval = nextInterval()
    }

    deinit {
        timer?.invalidate()
    }

    func start() {
        stop()
        started = true
        look()
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        started = false
        offlineSince = nil
    }

    /// Our node's status or the network changed: a look now.
    func poke() {
        guard started else {
            return
        }
        look()
    }

    private func look() {
        let now = Date()
        check(now: now)
        timer?.invalidate()
        timer = nil
        guard let delay = nextLookDelay(now: now) else {
            return
        }
        let timer = Timer(timeInterval: delay, repeats: false) { [weak self] _ in
            self?.look()
        }
        timer.tolerance = min(delay / 10, 1)
        RunLoop.main.add(timer, forMode: .commonModes)
        self.timer = timer
    }

    /// How long after a look at `now` the next one comes; nil: only when poked. Online or with no network, nothing
    /// changes until a poke says so. Offline with a network: when the clock is due, 1 s later if it is due already (a
    /// reconnect is pending), and 15 s at the latest.
    func nextLookDelay(now: Date) -> TimeInterval? {
        guard !isOnline(), isReachable() else {
            return nil
        }
        guard let since = offlineSince else {
            return OfflineReconnectWatchdog.offlineLook
        }
        let due = since.addingTimeInterval(currentInterval).timeIntervalSince(now)
        return due > 0 ? min(due, OfflineReconnectWatchdog.offlineLook) : OfflineReconnectWatchdog.tick
    }

    /// One look at the node; true when it asked for a reconnect. The clock starts when the node is
    /// first seen offline with a network, and starts again after each request.
    @discardableResult
    func check(now: Date) -> Bool {
        let online = isOnline()
        let reachable = isReachable()
        if let restricted = restricted {
            restricted.update(network: reachable, reached: online)
            if restricted.isSlow {
                offlineSince = nil
                return false
            }
        }
        guard !online, reachable else {
            // Online, or no network at all: the network's return is a path change of its own.
            offlineSince = nil
            return false
        }
        guard let since = offlineSince else {
            startClock(at: now)
            return false
        }
        guard now.timeIntervalSince(since) >= currentInterval, !isReconnectPending() else {
            return false
        }
        startClock(at: now)
        NetworkDiagnosticsLog.log("offline_watchdog", detail: "reconnect")
        requestReconnect()
        return true
    }

    private func startClock(at now: Date) {
        offlineSince = now
        currentInterval = nextInterval()
    }
}

/// KHANDAQ (RU wave 1, C5): restricted-network mode, for mobile internet under a whitelist or shut down, by the rules
/// of Android's RestrictedNetworkMode:
/// - It comes when the system reports a usable network, yet for 3 minutes our node stayed offline: neither a relay nor
///   the DHT got it through. Relays toxcore reports connected do not count (docs/NETWORK.md rule 14): a relay can
///   finish its handshake and then freeze, and toxcore reconnects it to the same address. The line under the name and
///   the Network screen then say that Khandaq gets no connection through this internet (AirNetworkState.restricted):
///   one hint, for as long as the episode lasts. The episode lasts until the node connects, the network goes, or
///   another network comes.
/// - The passes slow down: one every 2 to 5 minutes, drawn afresh each time, with the fast set only. The bootstrap asks
///   before each pass (OCTSubmanagerBootstrap passPace), and the offline watchdog and the backoff stop asking for
///   reconnects. The passes never stop, so a network that opens again is found within a pass.
/// - Another network, the app coming to the front, a push wake, a background fetch while our node is offline, or
///   "Connect again" bring the passes back to full speed; only another 3 minutes without a way through slows them
///   again. Another network also ends the episode: it gets its own 3 minutes.
/// A real outage looks the same from here, so the hint says "usually". iOS runs no Tox while the app is suspended, so
/// the time between two updates more than 30 s apart does not count toward the 3 minutes. Thread safe: the bootstrap
/// asks on the tox queue.
final class RestrictedNetworkMode {
    /// A network with no way through for this long is restricted.
    static let triggerTime: TimeInterval = 3 * 60
    /// Restricted, a pass runs this long after the one before at the soonest...
    static let slowMin: TimeInterval = 2 * 60
    /// ...and at the latest.
    static let slowMax: TimeInterval = 5 * 60
    /// Updates further apart than this: the app was suspended and tried nothing in between.
    static let unwatchedTime: TimeInterval = 30

    /// Posted, with the mode as its object, when the mode comes or goes; on the queue of update(network:reached:), the
    /// main one in the app.
    static let didChange = Notification.Name("KhandaqRestrictedNetworkModeDidChange")

    /// The app's one mode: the offline watchdog feeds it, the bootstrap paces by it, the screens read it.
    static let shared = RestrictedNetworkMode()

    /// How a pass that is asked for goes.
    enum Pace: Equatable {
        /// As asked: not restricted, or brought back to full speed.
        case full
        /// Restricted, and a pass is due: the fast set only.
        case slow
        /// Restricted, and the next pass is not due yet: none now.
        case wait
    }

    /// What brings the passes back to full speed.
    enum Resume: String {
        case networkChange = "NETWORK_CHANGE"
        case foreground = "FOREGROUND"
        case pushWake = "PUSH_WAKE"
        case backgroundFetch = "BACKGROUND_FETCH"
        case manual = "MANUAL"
    }

    private let clock: () -> TimeInterval
    private let random: () -> Double
    private let lock = NSLock()
    /// Since when the system has had a network and our node no way through; nil while it has one, or no network.
    private var failingSince: TimeInterval?
    private var lastUpdate: TimeInterval?
    /// Passes go at full speed until then, whatever the mode.
    private var fullSpeedUntil = -TimeInterval.infinity
    /// The soonest the next slow pass runs: 2 to 5 minutes after the last pass of any kind.
    private var nextSlowPassAt = -TimeInterval.infinity
    private var restrictedSince: TimeInterval?
    private var episodes = 0

    /// `clock`: seconds on a clock that only goes forward; `random`: in [0, 1), where the next slow pass falls.
    init(clock: @escaping () -> TimeInterval = RestrictedNetworkMode.monotonicClock,
         random: @escaping () -> Double = { Double.random(in: 0..<1) }) {
        self.clock = clock
        self.random = random
    }

    /// Seconds on a clock that only goes forward, also while the device sleeps: the 3 minutes are the network's, and
    /// the time the app was not watching is left out by the updates' gaps.
    static func monotonicClock() -> TimeInterval {
        return TimeInterval(clock_gettime_nsec_np(CLOCK_MONOTONIC)) / TimeInterval(NSEC_PER_SEC)
    }

    /// The episode is on: the screens say so.
    var isRestricted: Bool {
        lock.lock()
        defer { lock.unlock() }
        return restrictedSince != nil
    }

    /// Restricted and not brought back to full speed: the passes keep the slow pace.
    var isSlow: Bool {
        lock.lock()
        defer { lock.unlock() }
        return slow(at: clock())
    }

    /// The state now. `network`: the system reports a usable one; `reached`: our node is online, through a relay or
    /// the DHT. True when the mode came or went; the mode then posts didChange.
    @discardableResult
    func update(network: Bool, reached: Bool) -> Bool {
        lock.lock()
        let now = clock()
        if !network || reached {
            failingSince = nil
        }
        else if failingSince == nil {
            failingSince = now
        }
        else if restrictedSince == nil, let last = lastUpdate, now - last > RestrictedNetworkMode.unwatchedTime {
            // The app was suspended: nothing was tried in between.
            failingSince = now
        }
        lastUpdate = now
        let next = failingSince.map { now - $0 >= RestrictedNetworkMode.triggerTime } ?? false
        guard next != (restrictedSince != nil) else {
            lock.unlock()
            return false
        }
        if next {
            episodes += 1
            restrictedSince = now
        }
        else {
            restrictedSince = nil
            fullSpeedUntil = -TimeInterval.infinity
        }
        let detail = summary(at: now)
        lock.unlock()
        NetworkDiagnosticsLog.log("restricted", detail: detail)
        NotificationCenter.default.post(name: RestrictedNetworkMode.didChange, object: self)
        return true
    }

    /// Full speed again, for 3 minutes at least. True when the passes were slow, so that the caller asks for one now.
    @discardableResult
    func resume(_ why: Resume) -> Bool {
        lock.lock()
        let now = clock()
        let wasSlow = slow(at: now)
        fullSpeedUntil = now + RestrictedNetworkMode.triggerTime
        if why == .networkChange, failingSince != nil {
            // Another network: what the one before did says nothing of it.
            failingSince = now
        }
        lock.unlock()
        if wasSlow {
            NetworkDiagnosticsLog.log("restricted_resume", detail: why.rawValue)
        }
        return wasSlow
    }

    /// For a pass about to run, with the relays toxcore reports connected for our node: how it goes. Every pass that
    /// runs, of either kind, sets when the next slow one is due. The relays connected say nothing of this network
    /// (docs/NETWORK.md rule 14): they finished their handshake, and a relay can freeze after it while toxcore
    /// reconnects it to the same address, about every 40 s. Only our node connecting, update(network:reached:), ends
    /// the 3 minutes; when a relay's handshake ended them, the hint came and went with every reconnect and the passes
    /// never slowed.
    func pace(connectedRelays: Int) -> Pace {
        lock.lock()
        defer { lock.unlock() }
        let now = clock()
        let slowNow = slow(at: now)
        if slowNow && now < nextSlowPassAt {
            return .wait
        }
        let unit = min(max(random(), 0), 1)
        nextSlowPassAt = now + Self.slowMin + (Self.slowMax - Self.slowMin) * unit
        return slowNow ? .slow : .full
    }

    /// The pace as objcTox takes it (OCTSubmanagerBootstrap passPace).
    static func bootstrapPace(_ pace: Pace) -> OCTBootstrapPace {
        switch pace {
            case .full:
                return .full
            case .slow:
                return .fastOnly
            case .wait:
                return .skip
        }
    }

    /// For "Copy diagnostics": "no", or since when, how many episodes, the pace and the next pass. As Android's.
    func summary() -> String {
        lock.lock()
        defer { lock.unlock() }
        return summary(at: clock())
    }

    private func summary(at now: TimeInterval) -> String {
        guard let since = restrictedSince else {
            return "no episodes=\(episodes)"
        }
        let pace = slow(at: now)
            ? "slow next_pass_in=" + NetworkDiagnosticsReport.duration(max(0, nextSlowPassAt - now))
            : "full for=" + NetworkDiagnosticsReport.duration(fullSpeedUntil - now)
        return "yes for=\(NetworkDiagnosticsReport.duration(now - since)) episodes=\(episodes) pace=\(pace)"
    }

    private func slow(at now: TimeInterval) -> Bool {
        return restrictedSince != nil && now >= fullSpeedUntil
    }
}

/// KHANDAQ (task 10, power P8; docs/NETWORK.md, "Offline pass backoff", rules 41 to 46): one backoff for every
/// bootstrap pass while our node is offline. The objcTox loop (every 3 s), its offline timer (8 s), the offline
/// watchdog (15 s) and the reconnect retries each ran passes of their own; each pass now asks this backoff first
/// (OCTSubmanagerBootstrap passPace, on the tox queue), and runs 3, 6, 12, 30 s after the one before, then every 60 s,
/// each with ±30 % jitter (docs/NETWORK.md rule 4). With no network at all there is no pass: the network's return is a
/// path change, and that starts over. Starting over (another network, the app in front, a push wake, a background
/// fetch, "Connect again", our node connecting or dropping) lets the next pass run at once and the backoff count from
/// its start (rule 13). Online the passes go as before. The restricted-network mode still paces what the backoff lets
/// through. Thread safe.
final class BootstrapPassBackoff {
    /// The gaps after each pass of an outage; the last one repeats.
    static let intervals: [TimeInterval] = [3, 6, 12, 30, 60]

    static let shared = BootstrapPassBackoff()

    /// The gap after `passes` passes since the backoff started over, before jitter.
    static func interval(afterPasses passes: Int) -> TimeInterval {
        return intervals[min(max(passes, 0), intervals.count - 1)]
    }

    private let clock: () -> TimeInterval
    private let random: () -> Double
    private let lock = NSLock()
    private var online = false
    /// What the system says; a usable network until it says otherwise.
    private var network = true
    private var passes = 0
    private var nextPassAt = -TimeInterval.infinity

    /// `clock`: seconds on a clock that only goes forward; `random`: in [0, 1], where in the ±30 % a gap falls.
    init(clock: @escaping () -> TimeInterval = RestrictedNetworkMode.monotonicClock,
         random: @escaping () -> Double = { Double.random(in: 0...1) }) {
        self.clock = clock
        self.random = random
    }

    /// Passes since the backoff started over (tests, diagnostics).
    var passCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return passes
    }

    /// Starts over: the next pass runs at once, and the gaps count from 3 s again.
    func restart() {
        lock.lock()
        passes = 0
        nextPassAt = -TimeInterval.infinity
        lock.unlock()
    }

    /// Our node connected or dropped. Either way the backoff starts over: a new outage begins with quick passes.
    func noteOnline(_ isOnline: Bool) {
        lock.lock()
        let changed = online != isOnline
        online = isOnline
        lock.unlock()
        if changed {
            restart()
        }
    }

    /// The system reports a usable network or none. Its return starts over.
    func noteNetwork(_ usable: Bool) {
        lock.lock()
        let back = usable && !network
        network = usable
        lock.unlock()
        if back {
            restart()
        }
    }

    /// For a pass about to run: how it goes. `restricted` is the restricted-network mode's pace, asked only for a pass
    /// the backoff lets through; a pass it holds back does not count.
    func pace(restricted: () -> RestrictedNetworkMode.Pace) -> OCTBootstrapPace {
        lock.lock()
        defer { lock.unlock() }
        if online {
            return RestrictedNetworkMode.bootstrapPace(restricted())
        }
        let now = clock()
        guard network, now >= nextPassAt else {
            return .skip
        }
        let pace = restricted()
        guard pace != .wait else {
            return .skip
        }
        nextPassAt = now + ReconnectBackoffCoordinator.jittered(BootstrapPassBackoff.interval(afterPasses: passes),
                                                                 unit: random())
        passes += 1
        return RestrictedNetworkMode.bootstrapPace(pace)
    }
}

extension Notification.Name {
    static let khandaqManualReconnectRequested = Notification.Name("KhandaqManualReconnectRequested")
}

extension ActiveSessionCoordinator {
    private static weak var reconnectCoordinator: ActiveSessionCoordinator?

    static func sharedToxManagerForReconnect() -> OCTManager? {
        return reconnectCoordinator?.toxManager
    }

    func registerForReconnectBackoff() {
        ActiveSessionCoordinator.reconnectCoordinator = self

        NotificationCenter.default.addObserver(self,
                                               selector: #selector(handleManualReconnect(_:)),
                                               name: .khandaqManualReconnectRequested,
                                               object: nil)
    }

    @objc private func handleManualReconnect(_ notification: Notification) {
        // KHANDAQ (RU wave 1): another network, or the user asked: the relays that failed before are tried
        // again at once. A retry of either, and the watchdog's periodic attempts, leave the rests as they are.
        let reason = notification.object as? ReconnectBackoffCoordinator.Reason
        let attempt = notification.userInfo?[ReconnectBackoffCoordinator.attemptKey] as? Int
        if attempt == 0 && (reason == .networkChange || reason == .manual) {
            // KHANDAQ (task 10, power P8): and the pass that starts over runs at once.
            BootstrapPassBackoff.shared.restart()
            ReconnectBackoffCoordinator.shared.startRelaysOver(toxManager.bootstrap, newNetwork: reason == .networkChange)
            // C5: and the passes go at full speed again; another network gets 3 minutes of its own.
            RestrictedNetworkMode.shared.resume(reason == .networkChange ? .networkChange : .manual)
        }
        toxManager.bootstrap.rebootstrapOnNetworkChange()
    }
}
