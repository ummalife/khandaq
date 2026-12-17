// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import XCTest
@testable import Antidote

/// KHANDAQ (04.12.2026): the principal class of AntidoteTests (NSPrincipalClass in Info.plist). Every agent's runs
/// share one test app on one simulator, and a run stopped in the middle of a test that switched the language
/// (AppLanguage.set) left it stored: the next launch came up in that language and its direction, and every snapshot
/// after it was drawn right to left. Before the first test the stored choice goes and the app takes the simulator's
/// own language again, its strings and its direction, so no run depends on what another left behind; a clean app is
/// left as it is.
@objc(AntidoteTestsPrincipal)
final class AntidoteTestsPrincipal: NSObject, XCTestObservation {
    override init() {
        super.init()
        XCTestObservationCenter.shared.addTestObserver(self)
    }

    func testBundleWillStart(_ testBundle: Bundle) {
        AntidoteTestsPrincipal.takeTheSimulatorsLanguage()
        // KHANDAQ (18.12.2026): no test may change the system's general pasteboard (AppPasteboard).
        GeneralPasteboardGuard.shared.start()
    }

    /// The simulator's language, as if the app had never been told one. A clean app, with no language stored, is left
    /// exactly as its launch made it.
    static func takeTheSimulatorsLanguage() {
        let defaults = UserDefaults.standard
        guard defaults.object(forKey: AppLanguage.storageKey) != nil else {
            return
        }
        let global = defaults.persistentDomain(forName: UserDefaults.globalDomain)
        let tag = (global?["AppleLanguages"] as? [String])?.first ?? "en"
        let base = tag.split(separator: "-").first.map(String.init) ?? "en"
        // AppLanguage.set applies the strings and the direction (the appearance proxies, the windows); the keys it
        // stores go again, so nothing is kept.
        AppLanguage.set(AppLanguage.supportedCodes.contains(base) ? base : "en")
        defaults.removeObject(forKey: AppLanguage.storageKey)
        defaults.removeObject(forKey: "AppleLanguages")
    }
}
