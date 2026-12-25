// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import os.log

/**
 KHANDAQ (iOS return to the network): the time the app keeps running after it leaves the screen. iOS gives a background
 task its time, and suspends the app once the task ends.

 The app keeps one task: each departure begins it and ends it 25 s later, whichever task is running then; the return
 ends it, and so does iOS saying its time is up.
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

    static let shared = BackgroundStay()

    private let system: System
    /// The running task; 0: none.
    private var task = 0

    init(system: System = .device()) {
        self.system = system
    }

    /// The app left the screen.
    func left() {
        task = system.begin { [weak self] in
            guard let self = self else { return }
            self.system.end(self.task)
            self.task = 0
            os_log("BackgroundStay: iOS ended the time of the task")
        }
        system.after(25) { [weak self] in
            guard let self = self else { return }
            self.system.end(self.task)
            self.task = 0
            os_log("BackgroundStay: the task ended after 25 s")
        }
    }

    /// The app is on the screen again.
    func came() {
        system.end(task)
        task = 0
    }
}
