// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (18.12.2026): the pasteboard the app copies to and pastes from: the system's general pasteboard, except in
/// a process that hosts the unit tests or runs under the UI tests (UI_TESTING, UI_TESTING_REAL). There it is a
/// pasteboard of the app's own (`testsName`), so no test writes or reads the general one: the simulator can share the
/// general pasteboard with the Mac it runs on, and a read of what another app put there asks the person to allow the
/// paste, which holds the main thread of a run that nobody watches. A test may put its own in `current`.
enum AppPasteboard {
    static let testsName = UIPasteboard.Name("org.khandaq.messenger.tests")

    static var current: UIPasteboard = choose(arguments: ProcessInfo.processInfo.arguments,
                                              environment: ProcessInfo.processInfo.environment)

    /// The general pasteboard for a person's start; the app's own for a start under tests.
    static func choose(arguments: [String], environment: [String: String]) -> UIPasteboard {
        let underTests = SessionAutoLogin.isTestHost(arguments: arguments, environment: environment)
            || arguments.contains("UI_TESTING") || arguments.contains("UI_TESTING_REAL")
        guard underTests, let own = UIPasteboard(name: testsName, create: true) else {
            return UIPasteboard.general
        }
        return own
    }
}
