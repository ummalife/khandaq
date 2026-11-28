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

    private(set) var attempt = 0
    private var pendingWork: DispatchWorkItem?

    /// A reconnect waits for its delay; another request would only push it back.
    var isReconnectPending: Bool {
        return pendingWork != nil
    }

    private init() {}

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
/// KHANDAQ (RU wave 1): the 15 seconds have ±30 % jitter, drawn again each time the clock starts.
final class OfflineReconnectWatchdog {
    static let interval: TimeInterval = 15
    /// How often the watchdog looks: often enough for the jitter of the interval to show.
    static let tick: TimeInterval = 1

    private let isOnline: () -> Bool
    private let isReachable: () -> Bool
    private let isReconnectPending: () -> Bool
    private let requestReconnect: () -> Void
    private let nextInterval: () -> TimeInterval
    private var timer: Timer?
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
         }) {
        self.isOnline = isOnline
        self.isReachable = isReachable
        self.isReconnectPending = isReconnectPending
        self.requestReconnect = requestReconnect
        self.nextInterval = nextInterval
        self.currentInterval = nextInterval()
    }

    deinit {
        timer?.invalidate()
    }

    func start() {
        stop()
        let timer = Timer(timeInterval: OfflineReconnectWatchdog.tick, repeats: true) { [weak self] _ in
            self?.check(now: Date())
        }
        timer.tolerance = OfflineReconnectWatchdog.tick / 4
        RunLoop.main.add(timer, forMode: .commonModes)
        self.timer = timer
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        offlineSince = nil
    }

    /// One look at the node; true when it asked for a reconnect. The clock starts when the node is
    /// first seen offline with a network, and starts again after each request.
    @discardableResult
    func check(now: Date) -> Bool {
        guard !isOnline(), isReachable() else {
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
            toxManager.bootstrap.forgetRelayFailures()
        }
        toxManager.bootstrap.rebootstrapOnNetworkChange()
    }
}
