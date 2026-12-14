// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// Periodic retry for stale outgoing direct/group messages (Android MessageDeliveryWatchdog parity).
///
/// KHANDAQ (task 10, power P3): the retries back off: 5, 10, 20 and 40 s apart, then every 60 s. Something new of ours
/// written starts the backoff over, and the next retry then comes 5 s later at the latest, as every retry did before.
/// Our node coming online, a push wake and the app coming to the front retry at once and start the backoff over. A
/// contact coming online is retried by objcTox itself (friendConnectionStatusChangeNotification).
///
/// A retry goes to the friends known to take msgV3 alone (OCTSubmanagerChats tickDeliveryWatchdogForMsgV3Friends): their
/// client keeps a text it already has once, by its hash, and a client without msgV3 would show a text sent again twice.
/// A friend without it keeps the retries it had before: when they come online, and once a bootstrap has found the
/// network (ActiveSessionCoordinator networkRebootstrapCompleted).
///
/// It used to tick every 5 s with nothing to do: start() called stop(), which forgot the manager bind(toxManager:) had
/// just given it, so every tick returned at once.
final class MessageDeliveryWatchdog {
    static let shared = MessageDeliveryWatchdog()

    /// The gaps between the retries since the backoff started over; the last one repeats.
    static let intervals: [TimeInterval] = [5, 10, 20, 40, 60]

    /// The gap after `retries` retries since the backoff started over.
    static func interval(afterRetries retries: Int) -> TimeInterval {
        return intervals[min(max(retries, 0), intervals.count - 1)]
    }

    /// When the next retry comes once something new is written at `now`: 5 s later at the latest, and never later than
    /// the retry set before (`scheduled`), so that a run of new messages cannot push it back.
    static func nextRetry(scheduled: Date?, now: Date) -> Date {
        let soonest = now.addingTimeInterval(intervals[0])
        guard let scheduled = scheduled else {
            return soonest
        }
        return min(scheduled, soonest)
    }

    private weak var toxManager: OCTManager?
    private var timer: Timer?
    private var retries = 0

    private init() {}

    func bind(toxManager: OCTManager) {
        self.toxManager = toxManager
    }

    func start() {
        retries = 0
        schedule(at: Date().addingTimeInterval(MessageDeliveryWatchdog.interval(afterRetries: 0)))
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        toxManager = nil
    }

    /// Something new of ours was written: the backoff starts over.
    func noteOutgoing() {
        guard toxManager != nil else {
            return
        }
        retries = 0
        schedule(at: MessageDeliveryWatchdog.nextRetry(scheduled: timer?.fireDate, now: Date()))
    }

    /// Our node came online, a push woke the app or the app came to the front: a retry now, and the backoff starts
    /// over.
    func retryNow() {
        guard toxManager != nil else {
            return
        }
        retries = 0
        tick()
    }

    private func schedule(at date: Date) {
        timer?.invalidate()
        let timer = Timer(fire: date, interval: 0, repeats: false) { [weak self] _ in
            self?.fire()
        }
        timer.tolerance = 0.5
        RunLoop.main.add(timer, forMode: .commonModes)
        self.timer = timer
    }

    private func fire() {
        retries += 1
        tick()
    }

    private func tick() {
        guard let toxManager = toxManager else {
            timer?.invalidate()
            timer = nil
            return
        }

        // Texts and files, to the friends known to take msgV3 alone (see the type's comment).
        toxManager.chats.tickDeliveryWatchdogForMsgV3Friends()
        toxManager.groups.flushAllPendingGroupMessagesIfNeeded()

        schedule(at: Date().addingTimeInterval(MessageDeliveryWatchdog.interval(afterRetries: retries)))
    }
}
