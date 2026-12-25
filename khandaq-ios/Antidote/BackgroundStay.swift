// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import os.log

/**
 KHANDAQ (iOS return to the network, docs/NETWORK.md rule 68): the time the app keeps running after it leaves the
 screen. iOS gives a background task its time, and suspends the app once the task ends.

 Each departure has a task of its own, begun before the task of an earlier departure ends, and only that task ends: on
 the return, when iOS says its time is up, or 3 s before the time iOS gives runs out, as it stands 25 s after the
 departure. When iOS then names no time a task gets (more than 180 s, as in front), the task ends at 25 s, as before.
 Main thread only.
 */
final class BackgroundStay {
    /// What the stay asks of iOS: the device's, or a test's. A task is known by a token of the stay's, never 0.
    struct System {
        /// Begins a background task; iOS calls `expired` when its time is up.
        var begin: (_ expired: @escaping () -> Void) -> Int
        /// Ends a background task.
        var end: (_ task: Int) -> Void
        /// The time iOS still gives the app in the background (UIApplication.backgroundTimeRemaining).
        var remaining: () -> TimeInterval
        /// Runs `block` on the main queue `delay` seconds later on the wall clock, which goes on while the device
        /// sleeps.
        var after: (_ delay: TimeInterval, _ block: @escaping () -> Void) -> Void

        /// UIKit's: each token stands for the identifier UIKit gave its task. Main thread only.
        static func device() -> System {
            var tasks: [Int: UIBackgroundTaskIdentifier] = [:]
            var tokens = 0
            return System(begin: { expired in
                tokens += 1
                let token = tokens
                tasks[token] = UIApplication.shared.beginBackgroundTask(expirationHandler: expired)
                return token
            }, end: { task in
                if let identifier = tasks.removeValue(forKey: task) {
                    UIApplication.shared.endBackgroundTask(identifier)
                }
            }, remaining: {
                UIApplication.shared.backgroundTimeRemaining
            }, after: { delay, block in
                DispatchQueue.main.asyncAfter(wallDeadline: DispatchWallTime.now() + delay, execute: block)
            })
        }
    }

    /// A task runs this long after its departure, unless the app comes back or iOS ends its time first; its end is
    /// set then, from the time iOS still gives.
    static let setEndAfter: TimeInterval = 25
    /// A task ends this long before the time iOS gives runs out.
    static let margin: TimeInterval = 3
    /// More than this (3 min) is no time a task gets, as iOS names in front.
    static let longestTime: TimeInterval = 180

    static let shared = BackgroundStay()

    private let system: System
    /// The task of the latest departure while it runs; 0: none.
    private var task = 0

    init(system: System = .device()) {
        self.system = system
    }

    /// The app left the screen.
    func left() {
        let earlier = task
        var mine = 0
        mine = system.begin { [weak self] in
            self?.end(mine, "BackgroundStay: iOS ended the time of the task")
        }
        task = mine
        // The task of this departure runs before the earlier one ends: the app is never left without one.
        if earlier != 0 {
            system.end(earlier)
        }
        system.after(BackgroundStay.setEndAfter) { [weak self] in
            self?.setEnd(of: mine)
        }
    }

    /// The app is on the screen again.
    func came() {
        end(task, "BackgroundStay: the task ended on the return")
    }

    /// 25 s after the departure of `which`: it ends 3 s before the time iOS still gives runs out, or now.
    private func setEnd(of which: Int) {
        guard which != 0, which == task else { return }
        let remaining = system.remaining()
        if remaining <= BackgroundStay.longestTime, remaining > BackgroundStay.margin {
            os_log("BackgroundStay: the task ends in %.1f s", remaining - BackgroundStay.margin)
            system.after(remaining - BackgroundStay.margin) { [weak self] in
                self?.end(which, "BackgroundStay: the task ended 3 s before its time ran out")
            }
        } else {
            end(which, "BackgroundStay: the task ended 25 s after the departure")
        }
    }

    /// Ends `which` if it is the task of the latest departure and still runs.
    private func end(_ which: Int, _ why: StaticString) {
        guard which != 0, which == task else { return }
        system.end(which)
        task = 0
        os_log(why)
    }
}
