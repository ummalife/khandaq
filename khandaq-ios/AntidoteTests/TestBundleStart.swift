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
        // KHANDAQ (18.12.2026): before any language is set, the views take a direction from the tests' own hand, not
        // through UIKit's appearance proxy (TestViewDirection).
        TestViewDirection.install()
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

/// KHANDAQ (18.12.2026): the direction the host of the unit tests gives each view as it comes into a window, as UIKit's
/// appearance proxy of semanticContentAttribute did: AppLanguage gives it while the language runs against the process
/// (givesViewsDirection), and tests that turn whole screens set it here as they set the proxy. A view takes the value
/// of its kind (`bars`, `tables`, `collections`, `.unspecified` for that of `views`) unless a direction of its own was
/// set on it; one it took from here follows a later value. The proxy made UIKit search each view's class for the setter
/// on every view that came into a window, from the first test that set it to the end of the run, and the windows of the
/// unit tests ran out of time (window dirtwo, 18.12.2026); this costs a comparison.
enum TestViewDirection {
    /// Each value goes to UIKit's appearance proxy of its kind as well where the hand could not be put in (`mode`), the
    /// proxy then giving it alone, and where the app gave the proxy a direction before the hand was put in
    /// (`proxyFollowsTheHand`).
    static var views: UISemanticContentAttribute = .unspecified {
        didSet {
            if proxyTakesEachValue {
                UIView.appearance().semanticContentAttribute = views
            }
        }
    }
    static var bars: UISemanticContentAttribute = .unspecified {
        didSet {
            if proxyTakesEachValue {
                UINavigationBar.appearance().semanticContentAttribute = bars
            }
        }
    }
    static var tables: UISemanticContentAttribute = .unspecified {
        didSet {
            if proxyTakesEachValue {
                UITableView.appearance().semanticContentAttribute = tables
            }
        }
    }
    static var collections: UISemanticContentAttribute = .unspecified {
        didSet {
            if proxyTakesEachValue {
                UICollectionView.appearance().semanticContentAttribute = collections
            }
        }
    }

    private static var proxyTakesEachValue: Bool {
        return mode == .proxy || proxyFollowsTheHand
    }

    /// Who gives the views the direction: the tests' hand, or UIKit's proxy where this iOS has no place for the hand.
    enum Mode {
        case hand
        case proxy
    }

    /// The method of UIKit the hand is put in: where it applies the appearance proxy.
    static let hookName = "_didMoveFromWindow:toWindow:"

    private(set) static var mode = Mode.hand

    /// Whether the app, started as the host of the tests, had left AppLanguage's hand empty: it is the tests' alone.
    private(set) static var appLeftTheHandEmpty = false

    /// KHANDAQ (20.12.2026): whether UIKit's proxy gives the views what the hand gives, the hand being in. The app came
    /// up in a language an earlier run of the tests on the simulator left stored (AppLanguage.set), running the other
    /// way than this process (a second run, in the other language), and AppLanguage gave the proxy its direction
    /// before the hand was put in. The proxy kept that direction while the hand gave the tests' own, and a view the
    /// proxy reached before the hand kept it too: on iOS 27 the title of a conversation, the custom view of an item
    /// of the bar, the way back standing after the name and pointing the other way in a bar laid out the right way
    /// (windows ihr7 and ihr8, 20.12.2026). The proxy is on in such a process from its start, so following the hand
    /// costs nothing more; a process that came up in its own direction leaves it off.
    private(set) static var proxyFollowsTheHand = false

    private static var installed = false
    private static var givenKey = 0

    /// The hand where UIView has `name`, the proxy where it has not (a later iOS without it).
    static func modeOfAHook(named name: String) -> Mode {
        return class_getInstanceMethod(UIView.self, NSSelectorFromString(name)) == nil ? .proxy : .hand
    }

    static func install() {
        guard !installed else {
            return
        }
        installed = true
        appLeftTheHandEmpty = AppLanguage.givesViewsDirection == nil
        // Where the proxy is applied: UIKit's -[UIView _didMoveFromWindow:toWindow:], which it calls on every view of a
        // subtree that moves, before the view's subviews. Hooked on didMoveToWindow, the hand missed views of classes
        // that do not override it, the body of a call among them (window dirdiagthree, 18.12.2026): UIKit seems to call
        // the public callbacks only where a class overrides them.
        let selector = NSSelectorFromString(hookName)
        guard modeOfAHook(named: hookName) == .hand, let method = class_getInstanceMethod(UIView.self, selector) else {
            // A later iOS without the method: the tests run on UIKit's proxy, as before the hand, slower but whole.
            mode = .proxy
            let words = "KHANDAQ: UIView has no \(hookName) on this iOS: the views of the unit tests take their "
                + "direction from UIKit's appearance proxy again, and the runs are slower (TestViewDirection)"
            print(words)
            NSLog("%@", words)
            return
        }
        // AppLanguage gives the four proxies together (giveViews); the getter tells what UIView's holds, nothing if
        // the app came up in the direction of the process.
        if UIView.appearance().semanticContentAttribute != .unspecified {
            proxyFollowsTheHand = true
            UIView.appearance().semanticContentAttribute = views
            UINavigationBar.appearance().semanticContentAttribute = bars
            UITableView.appearance().semanticContentAttribute = tables
            UICollectionView.appearance().semanticContentAttribute = collections
            let words = "KHANDAQ: the app came up in a language left stored by an earlier run, against the direction "
                + "of this process, and gave it to UIKit's appearance proxy: the proxy gives what the tests' hand "
                + "gives from here (TestViewDirection)"
            print(words)
            NSLog("%@", words)
        }
        AppLanguage.givesViewsDirection = { direction in
            views = direction
            bars = direction
            tables = direction
            collections = direction
        }
        typealias DidMove = @convention(c) (UIView, Selector, UIWindow?, UIWindow?) -> Void
        let original = unsafeBitCast(method_getImplementation(method), to: DidMove.self)
        let block: @convention(block) (UIView, UIWindow?, UIWindow?) -> Void = { view, from, to in
            if to != nil {
                give(to: view)
            }
            original(view, selector, from, to)
        }
        method_setImplementation(method, imp_implementationWithBlock(block))
    }

    /// The direction `view` is given as it comes into a window, as the proxy would give it.
    static func give(to view: UIView) {
        var wanted = UISemanticContentAttribute.unspecified
        if view is UINavigationBar {
            wanted = bars
        }
        else if view is UICollectionView {
            wanted = collections
        }
        else if view is UITableView {
            wanted = tables
        }
        if wanted == .unspecified {
            wanted = views
        }
        let given = objc_getAssociatedObject(view, &givenKey) != nil
        guard view.semanticContentAttribute != wanted, given || view.semanticContentAttribute == .unspecified,
              given || wanted != .unspecified else {
            return
        }
        view.semanticContentAttribute = wanted
        objc_setAssociatedObject(view, &givenKey, true, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
    }
}
