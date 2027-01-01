// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import os
import UIKit

/**
 KHANDAQ (task 15): when the window of a new version shows on the iPhone, and what Update does (docs/UPDATES.md
 sections 7 and 9), as Android's UpdateFlow. Main thread only.

 The window (AirUpdateWindowController) shows over the main screen only (ChatListController, between its
 viewDidAppear and viewWillDisappear), at most once a run, with nothing presented over the app (a link's card, a
 sheet or an alert: it looks again every 2 s), and not during a call, a voice recording, a file transfer, the PIN
 screen or before a profile is open. Nor in a visit where the system asked about notifications (KHANDAQ 10.12.2026,
 docs/PARITY.md SYS-06, one question a visit): that alert is not presented by the app, so the window would follow it;
 it waits for the next return from the background. The required screen (AirUpdateRequiredController) covers any
 screen when nothing else is presented, never the PIN screen or the first launch; Continue for now on it holds until
 the app starts again.
 The dot on Settings is any decision but none. A check that the person asked for shows its window over the screen in
 front, busy or not (Update waits for it).

 Update opens the App Store page of Khandaq on the appstore channel and the TestFlight app on the testflight channel;
 both addresses are compiled in, never taken from the manifest. KHANDAQ (docs/KEEP-HISTORY.md, D10): the testflight
 channel never opens the App Store, whose version may be older and not open a profile a build of TestFlight wrote:
 when TestFlight does not open, the words say to open it.
 */
final class UpdateFlow {
    static let shared = UpdateFlow()
    /// Posted on the main thread when the dot on Settings or the status in About may have changed.
    static let didChange = Notification.Name("KhandaqUpdateDidChange")

    static let appStoreName = "App Store"
    /// KHANDAQ (docs/KEEP-HISTORY.md, D10): the store the TestFlight channel names when it does not open.
    static let testFlightName = "TestFlight"

    let check: UpdateCheck
    /// What holds the window and Update (UpdateBusy); the tests put their own.
    var busy: () -> Bool = UpdateBusy.busy
    /// Opens a store's address and says whether it opened; the tests put their own.
    var opener: (URL, @escaping (Bool) -> Void) -> Void = UpdateFlow.open
    /// The main screen is in front: between ChatListController's viewDidAppear and viewWillDisappear.
    private var mainVisible = false
    private weak var windowCard: AirUpdateWindowController?
    private weak var requiredScreen: AirUpdateRequiredController?
    /// Continue for now on the required screen, until the app starts again.
    private var continued = false
    private var pollItem: DispatchWorkItem?
    /// The system asked about notifications in this visit (NotificationCoordinator.whenTheSystemAsks): the window of
    /// a new version waits for the next return from the background.
    private(set) var systemQuestionThisVisit = false

    init(check: UpdateCheck) {
        self.check = check
        check.addListener { [weak self] manualConcluded in
            self?.changed(manualConcluded)
        }
    }

    private convenience init() {
        self.init(check: UpdateCheck(state: UpdateState.standard(), setup: UpdateFlow.appSetup()))
    }

    // MARK: - The check of this copy

    /// The check of the app: the release key, this copy's channel and build, a serial queue of its own.
    static func appSetup() -> UpdateCheck.Setup {
        var setup = UpdateCheck.Setup()
        setup.keys = [SshSig.ed25519Key(UpdateCheck.releaseKey)].compactMap { $0 }
        let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String
        setup.channel = channel(debug: isDevelopmentBuild, receiptURL: Bundle.main.appStoreReceiptURL,
                                receiptExists: { FileManager.default.fileExists(atPath: $0.path) }, build: build)
        setup.running = build ?? ""
        let system = ProcessInfo.processInfo.operatingSystemVersion
        setup.os = "\(system.majorVersion).\(system.minorVersion).\(system.patchVersion)"
        let queue = DispatchQueue(label: "org.khandaq.update-check", qos: .utility)
        setup.work = { block in
            queue.async(execute: block)
        }
        setup.online = {
            if case .offline = Reach().connectionStatus() {
                return false
            }
            return true
        }
        // KHANDAQ (NET-02, docs/NETWORK.md rule 49): the proxy of the settings as they are when a check starts.
        setup.route = {
            return UpdateFetch.Route.of(UserDefaultsManager())
        }
        setup.inFront = {
            return UIApplication.shared.applicationState != .background
        }
        return setup
    }

    /// A debug build or one that runs in the Simulator: it never checks (docs/UPDATES.md section 2.2).
    private static var isDevelopmentBuild: Bool {
        #if DEBUG || targetEnvironment(simulator)
        return true
        #else
        return false
        #endif
    }

    /**
     The channel of this copy (docs/UPDATES.md section 2.2): testflight when its receipt is the sandbox one
     ("sandboxReceipt"), appstore when it is the production one ("receipt"); none for a debug or Simulator build, a
     copy without a receipt on the disk (Xcode, ad hoc) or one whose CFBundleVersion is not a build number. A copy with
     no channel never checks.
     */
    static func channel(debug: Bool, receiptURL: URL?, receiptExists: (URL) -> Bool, build: String?) -> String? {
        guard !debug, let receipt = receiptURL, UpdatePolicy.parseBuild(build) != nil, receiptExists(receipt) else {
            return nil
        }
        switch receipt.lastPathComponent {
            case "sandboxReceipt":
                return UpdatePolicy.testFlight
            case "receipt":
                return UpdatePolicy.appStore
            default:
                return nil
        }
    }

    /// The version people read, CFBundleShortVersionString.
    static var shortVersion: String {
        return Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    }

    // MARK: - From the app

    /**
     The scene came to the front (SceneDelegate.sceneWillEnterForeground): the first time in this run or back from
     the background. A check that is due follows later; the required screen comes back.
     */
    func foreground() {
        guard check.supported else {
            return
        }
        check.foreground()
        evaluate()
    }

    /// The system's question of notifications comes up now (it does only while iOS has no answer).
    func systemQuestionCame() {
        systemQuestionThisVisit = true
    }

    /// The scene went to the background (SceneDelegate.sceneDidEnterBackground): the next return is a new visit.
    func background() {
        systemQuestionThisVisit = false
    }

    /// The main screen is in front (ChatListController.viewDidAppear).
    func mainAppeared() {
        mainVisible = true
        evaluate()
    }

    /// The main screen goes (ChatListController.viewWillDisappear).
    func mainDisappeared() {
        mainVisible = false
    }

    /// Check for updates in About.
    func checkByHand() {
        check.checkNow()
    }

    /// The dot on Settings: a version is out for this copy, whatever became of its window.
    var showsDot: Bool {
        return check.supported && check.decide(busy: false, manual: false).action != .none
    }

    /// "Version 1.4.35 is available" for the version on offer; nil when there is none.
    var availableWords: String? {
        guard check.hasOffer, let entry = check.entry() else {
            return nil
        }
        return String(localized: "update_available", AirUpdateWords.leftToRight(entry.version))
    }

    /// What About says under Check for updates.
    var statusWords: String? {
        switch check.status {
            case .checking:
                return String(localized: "update_checking")
            case .latest:
                return String(localized: "update_latest")
            case .failed:
                return String(localized: "update_failed")
            case .offline:
                return String(localized: "update_offline")
            case .available, .idle:
                return availableWords
        }
    }

    // MARK: - Deciding

    private func changed(_ manualConcluded: Bool) {
        NotificationCenter.default.post(name: UpdateFlow.didChange, object: self)
        if let screen = requiredScreen {
            screen.changed()
            return
        }
        if manualConcluded {
            showByHand()
            return
        }
        evaluate()
    }

    private var root: UIViewController? {
        return AppDelegate.shared.window?.rootViewController
    }

    /// What the person asked for: the window of the version on offer over the screen in front, busy or not.
    private func showByHand() {
        guard let root = root else {
            return
        }
        let decision = check.decide(busy: false, manual: true)
        if decision.action == .required && !continued {
            if requiredScreen == nil && root.presentedViewController == nil {
                showRequired(over: root)
            }
        }
        else if decision.action == .prompt && windowCard == nil {
            showWindow(decision, over: AirLinkSheets.presenter(over: root))
        }
    }

    /// What is presented over the root of the app.
    enum Presented {
        case nothing
        /// The window of an offer, ours.
        case window
        /// A link's card, a sheet or an alert of the app.
        case other
    }

    /// What evaluate does next.
    enum Step: Equatable {
        case nothing
        /// The required screen, over the root.
        case required
        /// The window of an offer gives way to the required screen; that is not Later.
        case requiredOverWindow
        /// Look again in a while (AirUpdateWindowController.pollSeconds).
        case wait
        /// The window of the version on offer, over the main screen.
        case window
    }

    /**
     What a decision for the screen in front comes to. The required screen covers any screen, unless Continue for now
     was pressed in this run; the window of an offer shows over the main screen alone, once; while the copy is busy
     both wait (the window only while the main screen is in front), and so they do while something else is presented.
     The window does not come in a visit where the system asked about notifications (systemQuestion): one question a
     visit; the required screen still covers any screen.
     */
    static func step(_ decision: UpdateDecision, mainVisible: Bool, continued: Bool, presented: Presented,
                     windowOpen: Bool, systemQuestion: Bool = false) -> Step {
        if decision.action == .required {
            if continued {
                return .nothing
            }
            switch presented {
                case .nothing:
                    return .required
                case .window:
                    return .requiredOverWindow
                case .other:
                    return .wait
            }
        }
        if decision.why == "busy" || decision.why == "required-busy" {
            return mainVisible || (decision.why == "required-busy" && !continued) ? .wait : .nothing
        }
        guard decision.action == .prompt, mainVisible, !windowOpen, !systemQuestion else {
            return .nothing
        }
        return presented == .nothing ? .window : .wait
    }

    /// The decision for the screen in front; nil with nothing on offer. Busy only ever turns an offer into a dot: with
    /// nothing on offer there is nothing to ask the screens.
    func decisionForTheScreen() -> UpdateDecision? {
        guard check.decide(busy: false, manual: false).action != .none else {
            return nil
        }
        return check.decide(busy: busy(), manual: false)
    }

    /// Decides for the screen in front, and shows what is due.
    func evaluate() {
        guard check.supported, UIApplication.shared.applicationState != .background, let root = root,
              requiredScreen == nil, let decision = decisionForTheScreen() else {
            return
        }
        let presented: Presented
        if let navigation = windowCard?.navigationController, root.presentedViewController === navigation {
            presented = .window
        }
        else {
            presented = root.presentedViewController == nil ? .nothing : .other
        }
        switch UpdateFlow.step(decision, mainVisible: mainVisible, continued: continued, presented: presented,
                               windowOpen: windowCard != nil, systemQuestion: systemQuestionThisVisit) {
            case .nothing:
                return
            case .required:
                showRequired(over: root)
            case .requiredOverWindow:
                root.dismiss(animated: false) { [weak self] in
                    self?.showRequired(over: root)
                }
            case .wait:
                pollLater()
            case .window:
                showWindow(decision, over: root)
        }
    }

    private func pollLater() {
        guard pollItem == nil else {
            return
        }
        let item = DispatchWorkItem { [weak self] in
            self?.pollItem = nil
            self?.evaluate()
        }
        pollItem = item
        DispatchQueue.main.asyncAfter(deadline: .now() + AirUpdateWindowController.pollSeconds, execute: item)
    }

    // MARK: - The screens

    private func words(_ entry: UpdateEntry, _ decision: UpdateDecision) -> AirUpdateWords {
        return AirUpdateWords(entry: entry, decision: decision, shortVersion: UpdateFlow.shortVersion,
                              running: check.running, language: AppLanguage.current)
    }

    private func showWindow(_ decision: UpdateDecision, over host: UIViewController) {
        guard let entry = check.entry() else {
            return
        }
        let kind = decision.kind ?? UpdatePolicy.regular
        let channel = check.channel
        present(words(entry, decision), over: host, later: { [weak self] in
            self?.check.later(kind: kind)
        }, update: { [weak self] in
            self?.update(channel: channel, failed: nil)
        })
        check.markShown()
        os_log("UpdateFlow: the window of %{public}@ shows (%{public}@)", entry.version, decision.why)
    }

    private func present(_ words: AirUpdateWords, over host: UIViewController, later: @escaping () -> Void,
                         update: @escaping () -> Void) {
        let controller = AirUpdateWindowController(words: words)
        controller.isBusy = busy
        controller.onLater = later
        controller.onUpdate = update
        let navigation = PortraitNavigationController(rootViewController: controller)
        navigation.modalPresentationStyle = .formSheet
        if let sheet = navigation.sheetPresentationController {
            sheet.detents = [.medium(), .large()]
            sheet.prefersGrabberVisible = true
        }
        // A swipe down is Later.
        navigation.presentationController?.delegate = controller
        host.present(navigation, animated: true, completion: nil)
        windowCard = controller
    }

    private func showRequired(over host: UIViewController) {
        guard let entry = check.entry() else {
            return
        }
        let decision = check.decide(busy: false, manual: false)
        let channel = check.channel
        presentRequired(words(entry, decision), over: host, stillRequired: { [weak self] in
            return self?.check.decide(busy: false, manual: false).action == .required
        }, channel: channel)
        os_log("UpdateFlow: the required screen of %{public}@ shows", entry.version)
    }

    private func presentRequired(_ words: AirUpdateWords, over host: UIViewController,
                                 stillRequired: @escaping () -> Bool, channel: String?) {
        let controller = AirUpdateRequiredController(words: words)
        controller.isBusy = busy
        controller.stillRequired = stillRequired
        controller.onUpdate = { [weak self] failed in
            self?.update(channel: channel, failed: failed)
        }
        controller.onContinue = { [weak self] in
            self?.continued = true
            os_log("UpdateFlow: Continue for now, until the next start")
        }
        host.present(controller, animated: true, completion: nil)
        requiredScreen = controller
    }

    // MARK: - Update

    /**
     Update for channel: the App Store page, or the TestFlight app only (D10). failed hears, on the required screen,
     the store that did not open; from the window a toast says it.
     */
    func update(channel: String?, failed: ((String) -> Void)?) {
        guard !busy() else {
            return
        }
        openStore(channel: channel, failed: failed)
    }

    /**
     KHANDAQ (docs/KEEP-HISTORY.md, D1): the store of channel opened as Update opens it, with nothing to wait for: the
     screen of a database a newer version wrote stands where no profile is open, which holds Update everywhere else
     (UpdateBusy).
     */
    func openStore(channel: String?, failed: ((String) -> Void)?) {
        let open = opener
        if channel == UpdatePolicy.testFlight {
            open(UpdateCheck.testFlightURL) { opened in
                if !opened {
                    UpdateFlow.storeFailed(UpdateFlow.testFlightName, failed)
                }
            }
            return
        }
        open(UpdateCheck.appStoreURL) { opened in
            if !opened {
                UpdateFlow.storeFailed(UpdateFlow.appStoreName, failed)
            }
        }
    }

    private static func open(_ url: URL, _ done: @escaping (Bool) -> Void) {
        UIApplication.shared.open(url, options: [:]) { opened in
            done(opened)
        }
    }

    private static func storeFailed(_ store: String, _ failed: ((String) -> Void)?) {
        os_log("UpdateFlow: %{public}@ did not open", store)
        if let failed = failed {
            failed(store)
            return
        }
        if let host = AppDelegate.shared.window {
            AirToast.show(String(localized: "update_store_failed", store), in: host)
        }
    }

    #if DEBUG
    /**
     Shell QA in a debug build (khandaq://qa/update_window): the window or the required screen of a made-up version
     above this one, over the screen in front, for the channel given, with no manifest and no request. kind is
     regular, important or required; reason is security or compatibility.
     */
    func qaShow(kind: String, channel: String, reason: String) -> Bool {
        guard let root = root else {
            return false
        }
        let running = UpdatePolicy.parseBuild(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String)
        var entry = UpdateEntry()
        entry.axis = [(running?.first ?? 0) + 1]
        entry.version = UpdateFlow.shortVersion
        entry.kind = kind == UpdatePolicy.important ? UpdatePolicy.important : UpdatePolicy.regular
        entry.rollout = 100
        entry.remindHours = 72
        entry.notes = ["en": "QA notes of a made-up version.\nA second line, kept as it is."]
        entry.notesUrl = "https://khandaq.org/#download"
        let required = kind == "required"
        if required {
            entry.minimum = UpdateMinimum(axis: entry.axis, reason: reason, detail: ["en": "QA detail of the minimum."])
        }
        let decision = required ? UpdateDecision(.required, "required", kind: entry.kind, reason: reason)
                                : UpdateDecision(.prompt, "prompt", kind: entry.kind)
        let words = AirUpdateWords(entry: entry, decision: decision, shortVersion: UpdateFlow.shortVersion,
                                   running: String(running?.first ?? 0), language: AppLanguage.current)
        let host = AirLinkSheets.presenter(over: root)
        if required {
            presentRequired(words, over: host, stillRequired: { true }, channel: channel)
        }
        else {
            present(words, over: host, later: {}, update: { [weak self] in
                self?.update(channel: channel, failed: nil)
            })
        }
        return true
    }
    #endif
}
