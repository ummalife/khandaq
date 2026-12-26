// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import Darwin
import LocalAuthentication

fileprivate struct Constants {
    /// No answer to a try comes before this long after its last key (DESIGN-spaces.md 7.3).
    static let answerFloor: TimeInterval = 0.6
    /// The running clock is written about once a minute while the lock is up (section 6).
    static let clockWrite: TimeInterval = 60
}

protocol PinAuthorizationCoordinatorDelegate: class {
    func pinAuthorizationCoordinatorDidLogout(_ coordinator: PinAuthorizationCoordinator)
    /// KHANDAQ (task 18, I11): Erase everything was held at the lock; the lock is gone already (LockErase.begin).
    func pinAuthorizationCoordinatorEraseEverything(_ coordinator: PinAuthorizationCoordinator)
    /// KHANDAQ (task 18, I9; DESIGN-spaces.md 3.3): a right PIN of the second space at the main space's lock: the main
    /// space stops and the second space opens with its secret. The lock still covers the app.
    func pinAuthorizationCoordinator(_ coordinator: PinAuthorizationCoordinator, openSecond slot: LockVault.Slot,
                                     secret: Data)
    /// KHANDAQ (task 18, I9; DESIGN-spaces.md 3.3, D3): the open second space's lock came: it closes, and the main
    /// space starts again, locked.
    func pinAuthorizationCoordinatorCloseSecond(_ coordinator: PinAuthorizationCoordinator)
}

extension Notification.Name {
    /// KHANDAQ (0.2.57): the PIN lock screen went away, and what it covered is in front of the person again.
    static let khandaqLockScreenDidHide = Notification.Name("KhandaqLockScreenDidHide")
    /// KHANDAQ (task 18, I4; DESIGN-spaces.md 13.1): Lock, by hand (the chat list header): the lock comes at once.
    static let khandaqLockNow = Notification.Name("KhandaqLockNow")
    /// KHANDAQ (redesign v2, MED-29; docs/CHAT-GALLERY.md section 7, item 2): the lock asks for the PIN now, by hand or
    /// once its interval passed: what must not stand there after the PIN (the gallery of a chat, the viewer and the
    /// reader it opened) closes under the cover. Never for the cover alone: the app leaving the screen within the
    /// interval, the cover of a call.
    static let khandaqLockDidEngage = Notification.Name("KhandaqLockDidEngage")
    /// KHANDAQ (DESIGN-spaces.md 7.1): a lock's window came up over the app, or the last one up went
    /// (PinAuthorizationCoordinator.isLockScreenShown): the cover of the app included.
    static let khandaqLockCoverDidChange = Notification.Name("KhandaqLockCoverDidChange")
}

class PinAuthorizationCoordinator: NSObject {
    weak var delegate: PinAuthorizationCoordinatorDelegate?

    /// KHANDAQ (0.2.57): the lock windows of the coordinators alive (one per running profile). A read
    /// receipt leaves only for a conversation the person can see, never from behind this screen.
    private static let lockWindows = NSHashTable<UIWindow>.weakObjects()

    /// KHANDAQ (task 53, I1): the coordinators alive, beside their windows (lockWindows), for whether a lock is up.
    private static let locks = NSHashTable<PinAuthorizationCoordinator>.weakObjects()

    /// KHANDAQ (0.2.57): whether the PIN lock screen covers the app right now.
    static var isLockScreenShown: Bool {
        return lockWindows.allObjects.contains { !$0.isHidden }
    }

    /// KHANDAQ (task 53, I1; CALL-ON-TOP.md 8.1): whether a lock is up: its window shows while it is locked, asks for
    /// the PIN or reads biometrics. The cover of a call (DESIGN-spaces.md 9.7) is a lock's window with nothing locked
    /// (showsCallCover): isLockScreenShown counts it, this does not, and the call stays in picture in picture under it.
    static var isLockUp: Bool {
        return locks.allObjects.contains { $0.isUp }
    }

    /// KHANDAQ (DESIGN-spaces.md 7.1): whether `view` is under a lock that is up, in a window that is not a lock's:
    /// what the app shows or says there stays under the lock.
    static func isUnderLock(_ view: UIView) -> Bool {
        guard isLockScreenShown else {
            return false
        }
        guard let window = (view as? UIWindow) ?? view.window else {
            return true
        }
        return !lockWindows.contains(window)
    }

    /// Whether a lock's window was up when the last one showed or hid.
    private static var wasCovering = false

    /**
     KHANDAQ (DESIGN-spaces.md 7.1): a lock's window showed or hid. While any is up, a screen reader reaches nothing of
     the app's own windows under it (the app's window, the in-app band's), and the app hears when the first one comes
     and when the last one goes (khandaqLockCoverDidChange).
     */
    fileprivate static func lockWindowShownOrHidden() {
        let covering = isLockScreenShown
        for window in windowsUnderLock() {
            window.accessibilityElementsHidden = covering
        }
        guard covering != wasCovering else {
            return
        }
        wasCovering = covering
        NotificationCenter.default.post(name: .khandaqLockCoverDidChange, object: nil)
    }

    /// The app's own windows a lock covers: the app's window and the in-app band's, never the keyboard's or a lock's.
    static func windowsUnderLock() -> [UIWindow] {
        let bands = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            .flatMap { $0.windows }
            .filter { $0 is NotificationWindow }
        return (AppDelegate.shared.window.map { [$0] } ?? []) + bands
    }

    /// KHANDAQ (SEC-01; DESIGN-spaces.md 7.4): the PIN screen a lock shows now, which the keys of a hardware keyboard
    /// type into (AppDelegate.keyCommands); nil while no lock asks for its PIN.
    static var askingPin: EnterPinController? {
        for window in lockWindows.allObjects where !window.isHidden {
            if let pin = window.rootViewController as? EnterPinController {
                return pin
            }
        }
        return nil
    }

    /// KHANDAQ (DESIGN-spaces.md 7.1, 13.1): the moment of a lock owed to the next session, which starts without
    /// asking: the lock a session left up as it went at a restart of the network (goWithSession), or the app leaving
    /// the screen while no session's lock watched it (appLeftBetweenSessions); the first moment stays. A profile
    /// opened at the sign-in by its key on this phone owes a lock of long ago (LoginCoordinator.signIn; Password and
    /// PIN, 26.12.2026). Nil when none is owed. A test clears it.
    static var owedLock: PinLockMoment?

    /// KHANDAQ (DESIGN-spaces.md 13.1): the lock of the session that runs, which sees the app leave the screen itself;
    /// nil between sessions, from the moment a lock leaves (leave) to the start of the next one. A test lets go of it.
    static weak var watching: PinAuthorizationCoordinator?

    /// KHANDAQ (DESIGN-spaces.md 13.1): the app leaving the screen, for the moments no session's lock watches it.
    private static let leavingWatch: NSObjectProtocol = NotificationCenter.default.addObserver(
        forName: NSNotification.Name.UIApplicationWillResignActive, object: nil, queue: nil) { _ in
        PinAuthorizationCoordinator.appLeftBetweenSessions(at: PinLockMoment.now())
    }

    /**
     KHANDAQ (DESIGN-spaces.md 13.1): the app left the screen. Between two sessions no lock sees it: a restart of the
     network, the second space opening, a profile opening at a start at level 2 or at the sign-in start the next session
     without asking, once the app is back or its profile opened. The moment is owed to that session, which asks for the
     PIN as its interval says, as a lock that saw it would (startWithOptions). Before, it started open however long the
     app was away.
     */
    private static func appLeftBetweenSessions(at moment: PinLockMoment) {
        guard watching == nil else {
            return
        }
        owedLock = owedLock ?? moment
    }

    /**
     KHANDAQ (DESIGN-spaces.md 13.1): the PIN of a start at level 2 opened the profile's secret, or the password typed
     at the sign-in opened the profile (LoginCoordinator.signIn): the app leaving the screen before it is answered by
     it, and the session it opens starts open. Leaving after it, while the profile opens, is owed to that session. The
     watch is on from here at a start with no lock before it.
     */
    static func answeredBeforeSession() {
        _ = leavingWatch
        owedLock = nil
    }

    fileprivate enum State {
        case unlocked
        case locked(lockTime: PinLockMoment)
        case validatingPin
    }

    /// KHANDAQ (security, 05.12.2026): the clocks the lock reads (PinLockMoment.now); a test gives its own.
    var clock: () -> PinLockMoment = PinLockMoment.now

    /// KHANDAQ (task 18, I4): the lock of this phone with the open profile's PIN record (LockSession.app); a test gives
    /// one on folders of its own, so that it never reads or writes the lock of the app it runs in.
    var makeSession: ((OCTSubmanagerObjects?) -> LockSession) = { objects in
        LockSession.app(oldPin: ProfileOldPin(objects: objects))
    }

    /// KHANDAQ (task 18, I5): whether the phone can use Face ID or Touch ID now; a test says it.
    var biometricsUsable: () -> Bool = { LockBiometric.canUseBiometrics }

    /// KHANDAQ (task 18, I9): where the second space's folder (its key.bin) is; a test gives folders of its own.
    var spaceFolders = SpaceFolders.app

    /// KHANDAQ (SEC-01; DESIGN-spaces.md 6): the erase that the tenth wrong try in a row begins with erasing on; a test
    /// gives one on folders of its own.
    var lockErase: () -> LockErase = { LockErase.app }

    /// KHANDAQ (SEC-01; DESIGN-spaces.md 7.4): the clock the wait on the screen counts down by; a test gives its own.
    var uptime: () -> TimeInterval = { ProcessInfo.processInfo.systemUptime }

    /// KHANDAQ (task 18, I4): Lock was pressed during a call; the lock comes when the call ends.
    fileprivate var lockAfterCall = false

    /// The window of the lock, over every other window of the app.
    let window: UIWindow

    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!

    fileprivate var state: State

    /// KHANDAQ (task 18, I3; DESIGN-spaces.md 6, 7): the lock's work, one at a time and off the main thread: Argon2id,
    /// the Secure Enclave, lock/state. The wrong tries and their waits are lock/state's (LockSession), on the phone's
    /// running time; the lockout of audit #11, on the wall clock with a log out after ten, is replaced by them, and its
    /// counters are carried into lock/state once (LockStateStore.app).
    static let work = DispatchQueue(label: "org.khandaq.lock")

    /// KHANDAQ (task 18, I11; DESIGN-spaces.md 11): Forgot PIN at this lock.
    private(set) lazy var forgotFlow: LockForgotFlow = makeForgotFlow()

    /// Ticks the wait on the lock screen and gives the keys back when it ends.
    fileprivate var waitTimer: Timer?
    /// When the wait ends, on `uptime`; nil without a wait.
    fileprivate var waitEnds: TimeInterval?
    /// KHANDAQ (SEC-01; DESIGN-spaces.md 6, 7.3): with erasing on, from the seventh wrong try in a row the tries left,
    /// which stand after the wait's words for as long as it runs; nil when there is nothing to say of them.
    fileprivate var triesLeft: String?
    /// Writes the running clock about once a minute while the lock is up.
    fileprivate var clockTimer: Timer?
    /// KHANDAQ (task 18, I9): the second space's interval counted while the app runs in the background.
    fileprivate var spaceTimer: Timer?

    /// True during a call: the call stays in front, so the PIN is not asked; with a lock on, the cover still hides the
    /// app in the app switcher (DESIGN-spaces.md 9.7).
    var preventFromLocking: Bool = false {
        didSet {
            guard !preventFromLocking else {
                return
            }
            if lockAfterCall {
                lockAfterCall = false
                lockNow()
            } else if UIApplication.shared.applicationState != .active {
                // In case if locking option change in background we want to lock app when user comes back.
                lockIfNeeded(clock())
            }
        }
    }

    init(submanagerObjects: OCTSubmanagerObjects, lockOnStartup: Bool) {
        self.window = PinAuthorizationCoordinator.makeLockWindow()
        self.submanagerObjects = submanagerObjects
        self.state = .unlocked

        super.init()

        // Showing window on top of all other windows.
        window.windowLevel = CGFloat(2000 + 1000)
        PinAuthorizationCoordinator.lockWindows.add(window)
        PinAuthorizationCoordinator.locks.add(self)
        PinAuthorizationCoordinator.followSystem(window)
        // KHANDAQ (DESIGN-spaces.md 13.1): from the first lock on, the app leaving the screen between sessions is owed.
        _ = PinAuthorizationCoordinator.leavingWatch

        if lockOnStartup {
            lockIfNeeded(.longAgo)
        }

        NotificationCenter.default.addObserver(
            self,
            selector: #selector(PinAuthorizationCoordinator.appWillResignActiveNotification),
            name: NSNotification.Name.UIApplicationWillResignActive,
            object: nil
        )

        NotificationCenter.default.addObserver(
            self,
            selector: #selector(PinAuthorizationCoordinator.appDidBecomeActiveNotification),
            name: NSNotification.Name.UIApplicationDidBecomeActive,
            object: nil
        )

        NotificationCenter.default.addObserver(
            self,
            selector: #selector(PinAuthorizationCoordinator.lockNowNotification),
            name: .khandaqLockNow,
            object: nil
        )

        NotificationCenter.default.addObserver(
            self,
            selector: #selector(PinAuthorizationCoordinator.appDidEnterBackgroundNotification),
            name: NSNotification.Name.UIApplicationDidEnterBackground,
            object: nil
        )
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
        waitTimer?.invalidate()
        clockTimer?.invalidate()
        spaceTimer?.invalidate()
    }

    /// The lock of this phone with the PIN record of this profile, read here on the main thread: the background work
    /// gets a copy of it, and taking it away (the move into a vault, 14) goes back to the main thread.
    func lockSession() -> LockSession {
        return makeSession(submanagerObjects)
    }

    /// KHANDAQ (App Review 2.1(a), 2026-10-21): under the scene lifecycle a window built from a frame
    /// belongs to no scene and is never shown, which would leave the chats on screen without the PIN.
    /// The lock window joins the app's window scene.
    private static func makeLockWindow() -> UIWindow {
        let scene = AppDelegate.shared.window?.windowScene
            ?? UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        let window = scene.map { LockWindow(windowScene: $0) } ?? LockWindow(frame: UIScreen.main.bounds)
        AppLanguage.applyDirection(to: window)
        // KHANDAQ (DESIGN-spaces.md 7.1): a screen reader stays in the lock while it is up, as the eye does.
        window.accessibilityViewIsModal = true
        return window
    }

    /// KHANDAQ (task 18, I3; DESIGN-spaces.md 7.1): the lock shows nothing of the open profile, its theme included.
    /// Its window follows the phone's own light or dark, in the default palette, and a theme chosen in the app does
    /// not reach it.
    static func followSystem(_ window: UIWindow) {
        window.overrideUserInterfaceStyle = .unspecified
        // The placeholder's colors follow the traits they are drawn with (inbox #108): here the phone's.
        window.backgroundColor = ThemeAppearance.placeholderBackgroundColor
    }

    @objc func appWillResignActiveNotification() {
        lockIfNeeded(clock())
    }

    @objc func appDidBecomeActiveNotification() {
        presentLockChallengeIfApplicationActive()
    }

    @objc func lockNowNotification() {
        lockNow()
    }

    /**
     KHANDAQ (task 18, I9; DESIGN-spaces.md 3.3, 13.1, D3): the second space is offline when locked. Leaving the screen
     starts its interval: with Immediately it closes now; else when the interval passes while the app still runs, or as
     the app comes back after it. iOS suspends an app in the background, and a suspended space neither sends nor receives;
     it closes at the first moment the app runs again. During a call the lock waits for the call's end.
     */
    @objc func appDidEnterBackgroundNotification() {
        spaceTimer?.invalidate()
        spaceTimer = nil
        guard OpenSpace.current != nil, lockSession().hasLock, let objects = submanagerObjects else {
            return
        }
        guard !preventFromLocking else {
            lockAfterCall = true
            return
        }
        let timeout = objects.getProfileSettings().lockTimeout
        guard let seconds = PinLockMoment.seconds(of: timeout), seconds > 0 else {
            closeSecond()
            return
        }
        let left = clock()
        spaceTimer = Timer.scheduledTimer(withTimeInterval: seconds, repeats: false) { [weak self] _ in
            guard let self = self, UIApplication.shared.applicationState != .active,
                  PinLockMoment.hasIntervalPassed(timeout, since: left, now: self.clock()) else {
                return
            }
            self.closeSecond()
        }
    }

    /**
     KHANDAQ (task 18, I4; DESIGN-spaces.md 13.1): Lock, by hand: whatever the interval, the lock comes now, with the PIN
     screen at once when the app is in front. Face ID is not asked by itself here: it would open the lock that was just
     closed. Nothing happens without a lock. During a call the call stays in front, and the lock comes when it ends.
     */
    func lockNow() {
        guard lockSession().hasLock else {
            return
        }
        guard !preventFromLocking else {
            lockAfterCall = true
            return
        }
        // KHANDAQ (task 18, I9; DESIGN-spaces.md 3.3): Lock by hand in the second space closes it.
        if OpenSpace.current != nil {
            showCover()
            closeSecond()
            return
        }
        if case .locked = state {
            state = .locked(lockTime: .longAgo)
        }
        lockIfNeeded(.longAgo)
        guard UIApplication.shared.applicationState == .active, !(window.rootViewController is EnterPinController),
              case .locked = state else {
            return
        }
        // KHANDAQ (redesign v2, MED-29): Lock by hand, and the lock asks now (khandaqLockDidEngage).
        NotificationCenter.default.post(name: .khandaqLockDidEngage, object: self)
        showValidatePinController()
    }

    /// Whether the window shows the cover of a call (the app switcher sees it), with nothing locked.
    var showsCallCover: Bool {
        if case .unlocked = state {
            return !window.isHidden
        }
        return false
    }

    /// KHANDAQ (task 53, I1): whether this lock is up (isLockUp): its window shows, and not as the cover of a call.
    private var isUp: Bool {
        return !window.isHidden && !showsCallCover
    }
}

extension PinAuthorizationCoordinator: CoordinatorProtocol {
    func startWithOptions(_ options: CoordinatorOptions?) {
        // KHANDAQ (DESIGN-spaces.md 7.1, 13.1): this lock sees the app leave the screen from now on. What is owed comes
        // up again, once: the lock the session before this one left up as it went, the app leaving between the two.
        PinAuthorizationCoordinator.watching = self
        if let owed = PinAuthorizationCoordinator.owedLock {
            PinAuthorizationCoordinator.owedLock = nil
            lockIfNeeded(owed)
        }
        // Cold start: applicationDidBecomeActive often fires before this coordinator exists.
        presentLockChallengeIfApplicationActive()
    }
}

extension PinAuthorizationCoordinator: EnterPinControllerDelegate {
    func enterPinController(_ controller: EnterPinController, successWithPin pin: String) {
        // Only the states of setting a PIN answer here; the lock answers through `entered`, and the new PIN after
        // Forgot PIN through LockForgotFlow (I11).
    }

    func enterPinControllerFailure(_ controller: EnterPinController) {
    }

    /// One try at the lock, off the main thread; its answer not before 600 ms after the last key (7.3).
    func enterPinController(_ controller: EnterPinController, entered: String) {
        controller.inputEnabled = false
        let lastKey = ProcessInfo.processInfo.systemUptime
        let session = lockSession()
        let folders = spaceFolders
        PinAuthorizationCoordinator.work.async { [weak self] in
            // KHANDAQ (task 18, I11): whether this right PIN is the one that moves the PIN of the builds before into a
            // vault (14): the vault is new, and its recovery key is offered once.
            let hadVault = session.vault() != nil
            let result = session.attempt(entered)
            var recoveryKey: Data?
            if !hadVault, result.right, let made = result.opened {
                recoveryKey = session.newRecoveryKey(made)
            }
            // KHANDAQ (task 18, I9): the second space's secret, from key.bin in its folder, for the switch.
            let secret = result.opened.flatMap { $0.index == 1 ? session.secondSecret($0, folders: folders) : nil }
            let early = lastKey + Constants.answerFloor - ProcessInfo.processInfo.systemUptime
            DispatchQueue.main.asyncAfter(deadline: .now() + max(0, early)) {
                self?.answered(result, secret: secret, controller: controller)
                if let key = recoveryKey {
                    PinAuthorizationCoordinator.offerRecoveryKey(key)
                }
            }
        }
    }

    /// KHANDAQ (task 18, I11; DESIGN-spaces.md 11, 14): the recovery key of a vault the old PIN moved into, shown once over
    /// the app once the lock opened.
    static func offerRecoveryKey(_ key: Data) {
        var top = AppDelegate.shared.window?.rootViewController
        while let next = top?.presentedViewController {
            top = next
        }
        guard let presenter = top else {
            return
        }
        AirRecoveryKeyController.present(key, over: presenter)
    }
}

private extension PinAuthorizationCoordinator {
    func presentLockChallengeIfApplicationActive() {
        guard UIApplication.shared.applicationState == .active else {
            return
        }

        switch state {
            case .unlocked:
                if !window.isHidden {
                    // The cover of a call goes when the app is back in front: nothing was locked (9.7).
                    window.isHidden = true
                    NotificationCenter.default.post(name: .khandaqLockScreenDidHide, object: self)
                }
            case .validatingPin:
                break
            case .locked(let lockTime):
                isPinDateExpired(lockTime) ? challengeUserToAuthorize(lockTime) : unlock()
        }
    }

    func lockIfNeeded(_ lockTime: PinLockMoment) {
        guard lockSession().hasLock else {
            return
        }

        if preventFromLocking {
            // KHANDAQ (task 18, I4; DESIGN-spaces.md 9.7): during a call the PIN is not asked, but the app switcher
            // still sees the cover, not the chats behind the call. It goes when the app is back in front.
            if case .unlocked = state {
                showCover()
            }
            return
        }

        showCover()

        switch state {
            case .unlocked:
                state = .locked(lockTime: lockTime)
            case .locked:
                // In case of Locked state don't want to update lockTime.
                break
            case .validatingPin:
                // In case of ValidatingPin state we also don't want to do anything.
                break
        }
    }

    /// The cover over the app: the launch placeholder, in the phone's own light or dark.
    func showCover() {
        for window in UIApplication.shared.windows {
            window.endEditing(true)
        }
        // KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): the cover takes the place of Forgot PIN's steps too: what
        // they set so far goes, a new key on its page is kept unseen for the PIN of its slot, and nothing presented
        // over the lock stays behind the cover, the key's page included.
        forgotFlow.abandon()
        window.rootViewController?.dismiss(animated: false)

        let storyboard = UIStoryboard(name: "LaunchPlaceholderBoard", bundle: Bundle.main)
        // The cover's colors follow the traits of this window, which follows the phone.
        window.rootViewController = storyboard.instantiateViewController(withIdentifier: "LaunchPlaceholderController")
        window.isHidden = false
    }

    func unlock() {
        if window.rootViewController is EnterPinController {
            // Section 6: the running clock written as the lock leaves the screen.
            let session = lockSession()
            PinAuthorizationCoordinator.work.async {
                _ = session.waitLeft()
            }
        }
        stopWaitTimer()
        clockTimer?.invalidate()
        clockTimer = nil
        state = .unlocked
        window.isHidden = true
        NotificationCenter.default.post(name: .khandaqLockScreenDidHide, object: self)
    }

    func challengeUserToAuthorize(_ lockTime: PinLockMoment) {
        if window.rootViewController is EnterPinController {
            // already showing pin controller
            return
        }
        // KHANDAQ (redesign v2, MED-29): the interval passed, and the lock asks now (khandaqLockDidEngage).
        NotificationCenter.default.post(name: .khandaqLockDidEngage, object: self)

        // KHANDAQ (task 18, I9; DESIGN-spaces.md 3.3, D3): the second space is offline when locked: its lock closes it,
        // under the cover, and the main space starts again with its own lock screen.
        if OpenSpace.current != nil {
            closeSecond()
            return
        }

        if LockSession.vaultOn {
            // KHANDAQ (task 18, I5; DESIGN-spaces.md 9.1): Face ID or Touch ID through the Keychain item of the vault,
            // offered on the lock screen and asked once by itself when there is no wait. No boolean opens anything.
            showValidatePinController(askBiometric: true)
            return
        }

        // The builds before the vault: the PIN record guards the screen, and Face ID with it.
        if shouldUseTouchID() {
            let context = LAContext()
            var error: NSError?
            guard context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: &error) else {
                showValidatePinController()
                return
            }

            state = .validatingPin
            context.evaluatePolicy(
                .deviceOwnerAuthenticationWithBiometrics,
                localizedReason: String(localized: "pin_touch_id_description")
            ) { [weak self] success, _ in
                DispatchQueue.main.async {
                    guard let self = self else { return }
                    self.state = .locked(lockTime: lockTime)
                    success ? self.unlock() : self.showValidatePinController()
                }
            }
        }
        else {
            showValidatePinController()
        }
    }

    func showValidatePinController(askBiometric: Bool = false) {
        let session = lockSession()
        guard let format = session.format else {
            let settings = submanagerObjects.getProfileSettings()
            if settings.useTouchID {
                settings.useTouchID = false
                submanagerObjects.saveProfileSettings(settings)
            }
            unlock()
            return
        }

        let controller = EnterPinController(theme: ThemeAppearance.systemTheme(), state: .unlock, lock: true,
                                            format: format)
        // KHANDAQ (Figma): the unlock screen shows the Khandaq wordmark on top.
        controller.showLogo = true
        controller.topText = String(localized: format == LockVault.formatPassword ? "air_lock_enter_password"
                                                                                  : "pin_enter_to_unlock")
        controller.delegate = self
        if LockSession.vaultOn {
            // KHANDAQ (task 18, I11; DESIGN-spaces.md 11): a recovery key, the profile's password where it has one,
            // or Erase everything; the same offer whatever the device holds.
            controller.onForgot = { [weak self, weak controller] in
                guard let controller = controller else {
                    return
                }
                self?.forgot(over: controller)
            }
        }
        // KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): while a new key is kept unseen, the PIN of its slot shows
        // it, and Face ID waits until it is seen.
        let offersBiometric = session.hasBiometric && biometricsUsable() && forgotFlow.keptKey == nil
        if offersBiometric {
            controller.biometric = (AirBiometrics.isFaceID, AirBiometrics.unlockLabel)
            controller.onBiometric = { [weak self] in
                self?.promptBiometric()
            }
        }
        window.rootViewController = controller

        // Section 6: the running clock written each time the lock is shown, and about once a minute while it is up;
        // a wait still running shows at once. Face ID is asked by itself only when there is no wait.
        checkWait(controller) { [weak self] left in
            if askBiometric && offersBiometric && left == 0 {
                self?.promptBiometric()
            }
        }
        clockTimer?.invalidate()
        clockTimer = Timer.scheduledTimer(withTimeInterval: Constants.clockWrite, repeats: true) { [weak self] _ in
            guard let self = self, self.window.rootViewController is EnterPinController else {
                return
            }
            let session = self.lockSession()
            PinAuthorizationCoordinator.work.async {
                _ = session.waitLeft()
            }
        }
    }

    /// The answer of a try: the lock opens, or the same refusal for every wrong PIN, with the wait of section 6.
    /// `wrongWords`: the words of a wrong try of Forgot PIN (the profile's password, a recovery key) in place of the
    /// lock's own.
    func answered(_ result: LockSession.Result, secret: Data? = nil, controller: EnterPinController,
                  wrongWords: String? = nil) {
        guard window.rootViewController === controller else {
            return
        }
        controller.inputEnabled = waitEnds == nil
        // KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): the PIN of the slot whose new key was left unseen as the
        // cover came: the same key again over the lock, then the lock opens as this PIN says.
        if result.right, forgotFlow.keepsKey(of: result.opened) {
            forgotFlow.showKept(over: controller) { [weak self, weak controller] in
                guard let self = self, let controller = controller else {
                    return
                }
                self.answered(result, secret: secret, controller: controller)
            }
            return
        }
        if result.right, let opened = result.opened, opened.index == 1 {
            // KHANDAQ (task 18, I9): the second space's PIN: the switch, under the cover.
            openSecond(opened, secret: secret, controller: controller)
            return
        }
        if result.right {
            bindOldBiometrics(result.opened)
            unlock()
            return
        }
        if result.noAnswer {
            controller.refuse(String(localized: "air_lock_no_answer"))
            return
        }
        if result.refusedByWait {
            startWait(result.wait, controller: controller)
            return
        }
        let password = controller.format == LockVault.formatPassword
        let left = result.remaining >= 0 ? PinAuthorizationCoordinator.remainingWords(result.remaining) : nil
        controller.refuse(wrongWords.map { PinAuthorizationCoordinator.withTriesLeft($0, left) }
            ?? PinAuthorizationCoordinator.wrongWords(password: password, remaining: result.remaining))
        if result.erase {
            eraseAfterTen(controller)
            return
        }
        if result.wait > 0 {
            triesLeft = left
            startWait(result.wait, controller: controller)
        }
    }

    /**
     KHANDAQ (SEC-01; DESIGN-spaces.md 6, 11): the tenth wrong try in a row with erasing on. The lock goes first
     (LockErase.begin), then the session leaves for the rest of the erase, as after Erase everything held at Forgot PIN.
     A marker that cannot be written leaves everything as it was, and the lock says that the erase did not start.
     */
    func eraseAfterTen(_ controller: EnterPinController) {
        guard lockErase().begin(lockSession()) else {
            controller.descriptionText = String(localized: "air_lock_erase_failed")
            UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification,
                                            String(localized: "air_lock_erase_failed"))
            return
        }
        leaveForErase()
    }

    /// The lock is gone already (LockErase.begin): the session leaves for a new start, which erases the rest.
    func leaveForErase() {
        stopWaitTimer()
        clockTimer?.invalidate()
        clockTimer = nil
        state = .unlocked
        window.isHidden = true
        delegate?.pinAuthorizationCoordinatorEraseEverything(self)
    }

    // MARK: The second space (task 18, I9)

    /**
     A right PIN (or biometrics, or a recovery key) of the second space: the lock keeps covering the app while the main
     space stops and the second one starts (3.3), so nothing of the main space shows on the way. Its key.bin not opening
     leaves the lock up, saying the space did not open.
     */
    func openSecond(_ slot: LockVault.Slot, secret: Data?, controller: EnterPinController?) {
        guard LockSession.spacesOn, let secret = secret else {
            if let controller = controller ?? window.rootViewController as? EnterPinController {
                controller.refuse(String(localized: "air_lock_open_failed"))
            } else {
                showValidatePinController()
            }
            return
        }
        stopWaitTimer()
        clockTimer?.invalidate()
        clockTimer = nil
        showCover()
        state = .unlocked
        delegate?.pinAuthorizationCoordinator(self, openSecond: slot, secret: secret)
    }

    /// The open second space's lock: under the cover it closes, and the main space starts again, locked.
    func closeSecond() {
        guard OpenSpace.current != nil else {
            return
        }
        showCover()
        delegate?.pinAuthorizationCoordinatorCloseSecond(self)
    }

    // MARK: Forgot PIN (task 18, I11)

    func forgot(over controller: EnterPinController) {
        forgotFlow.offer(over: controller)
    }

    /**
     The way back at the lock of the open profile: its password is checked against the copy the app keeps (the stored
     password of automatic sign-in, or at level 2 the secret held), read when it is asked for; a profile without a
     password has no such way. Opened, the lock goes; erased, the app starts again.
     */
    private func makeForgotFlow() -> LockForgotFlow {
        let flow = LockForgotFlow(window: window) { [weak self] in
            return self?.lockSession() ?? LockSession.app(oldPin: LockNoOldPin())
        }
        flow.passwordCheck = {
            guard !ProfileDeviceKey.activeProfileHasKey else {
                return nil
            }
            let known = LockLevelTwo.heldPassword ?? KeychainManager().toxPasswordForActiveAccount
            return { typed in
                return known.map { LockForgotFlow.same(typed, $0) } ?? false
            }
        }
        flow.willSetNewPin = { [weak self] in
            self?.stopWaitTimer()
        }
        flow.finished = { [weak self] opened in
            // KHANDAQ (task 18, I9): a recovery key of the second space opens it, once its new PIN is set.
            if let opened = opened, opened.index == 1, let self = self {
                let session = self.lockSession()
                let folders = self.spaceFolders
                PinAuthorizationCoordinator.work.async {
                    let secret = session.secondSecret(opened, folders: folders)
                    DispatchQueue.main.async {
                        self.openSecond(opened, secret: secret, controller: nil)
                    }
                }
                return
            }
            self?.unlock()
        }
        flow.erased = { [weak self] in
            self?.leaveForErase()
        }
        flow.wrongTry = { [weak self] result, words, controller in
            self?.answered(result, controller: controller, wrongWords: words)
        }
        return flow
    }

    /// The lock asked what is left of a wait, which also writes its running clock; `then` hears what was left.
    func checkWait(_ controller: EnterPinController, then: ((Int64) -> Void)? = nil) {
        let session = lockSession()
        PinAuthorizationCoordinator.work.async { [weak self] in
            let left = session.waitLeft()
            DispatchQueue.main.async {
                guard let self = self, self.window.rootViewController === controller else {
                    return
                }
                if left > 0 {
                    self.startWait(left, controller: controller)
                } else if self.waitEnds != nil {
                    self.endWait(controller)
                }
                then?(left)
            }
        }
    }

    /**
     KHANDAQ (task 18, I5; DESIGN-spaces.md 9.1): the system's prompt over the Keychain item, off the main thread. What
     opens the lock is the slot the item gives back, counted as a right PIN (section 6); during a wait it is refused as a
     PIN is. A cancel leaves the keypad. An item a new enrolment made unreadable goes, and the lock says so and asks for
     the PIN. The prompt makes the app inactive and the cover takes the window meanwhile, so the lock screen is made again
     after it, as for Touch ID before the vault.
     */
    func promptBiometric() {
        guard case .locked(let lockTime) = state else {
            return
        }
        state = .validatingPin
        let session = lockSession()
        let reason = String(localized: "air_lock_biometric_title")
        let folders = spaceFolders
        PinAuthorizationCoordinator.work.async { [weak self] in
            let read = session.biometric?.read(reason: reason) ?? .failed
            var result: LockSession.Result?
            if case .opened(let record) = read {
                result = session.biometricOpened(record)
            } else if read == .gone {
                session.dropBiometrics()
            }
            // KHANDAQ (task 18, I9; DESIGN-spaces.md 9.1): biometrics may open the second space, when it took them.
            let secret = result?.opened.flatMap { $0.index == 1 ? session.secondSecret($0, folders: folders) : nil }
            DispatchQueue.main.async {
                self?.biometricAnswered(read, result: result, secret: secret, lockTime: lockTime)
            }
        }
    }

    func biometricAnswered(_ read: LockBiometric.Read, result: LockSession.Result?, secret: Data? = nil,
                           lockTime: PinLockMoment) {
        guard case .validatingPin = state else {
            return
        }
        state = .locked(lockTime: lockTime)
        if result?.right == true, let opened = result?.opened, opened.index == 1 {
            openSecond(opened, secret: secret, controller: nil)
            return
        }
        if result?.right == true {
            unlock()
            return
        }
        if !(window.rootViewController is EnterPinController) {
            showValidatePinController()
        }
        guard let controller = window.rootViewController as? EnterPinController else {
            return
        }
        if read == .gone {
            controller.biometric = nil
            controller.descriptionText = String(localized: "air_lock_biometric_invalidated")
        } else if let result = result, result.refusedByWait {
            startWait(result.wait, controller: controller)
        }
    }

    /**
     KHANDAQ (task 18, I5; DESIGN-spaces.md 14): Face ID of the builds before the vault (a setting the app checked) is
     bound once to the slot the first right PIN opened, then the setting goes. Nothing else checks it from then on.
     */
    func bindOldBiometrics(_ opened: LockVault.Slot?) {
        guard let opened = opened, let objects = submanagerObjects else {
            return
        }
        let settings = objects.getProfileSettings()
        guard settings.useTouchID else {
            return
        }
        settings.useTouchID = false
        objects.saveProfileSettings(settings)
        guard biometricsUsable() else {
            return
        }
        let session = lockSession()
        PinAuthorizationCoordinator.work.async {
            _ = session.keepForBiometrics(opened)
        }
    }

    /// A wait: said once (EnterPinController.showWait), then counted down under the input with the keys off until it
    /// ends.
    func startWait(_ seconds: Int64, controller: EnterPinController) {
        waitEnds = uptime() + TimeInterval(seconds)
        controller.showWait(waitShown(seconds))
        guard waitTimer == nil else {
            return
        }
        waitTimer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
            guard let self = self, let ends = self.waitEnds,
                  let controller = self.window.rootViewController as? EnterPinController else {
                self?.stopWaitTimer()
                return
            }
            let left = Int64((ends - self.uptime()).rounded(.up))
            if left > 0 {
                controller.descriptionText = self.waitShown(left)
            } else {
                // The lock has the last word on whether the wait is over; waitEnds stays until it says so.
                self.waitTimer?.invalidate()
                self.waitTimer = nil
                self.checkWait(controller)
            }
        }
    }

    func stopWaitTimer() {
        waitTimer?.invalidate()
        waitTimer = nil
        waitEnds = nil
        triesLeft = nil
    }

    /// The words of a wait, then the tries left when there are any to say (7.3): "Too many tries. Try again in 4:59.
    /// Tries left before everything on this device is erased: 3."
    func waitShown(_ seconds: Int64) -> String {
        return PinAuthorizationCoordinator.withTriesLeft(PinAuthorizationCoordinator.waitWords(seconds), triesLeft)
    }

    /// The wait over: the keys back, the words gone.
    func endWait(_ controller: EnterPinController) {
        stopWaitTimer()
        controller.showWait(nil)
        controller.descriptionText = nil
        controller.inputEnabled = true
    }

    func shouldUseTouchID() -> Bool {
        guard submanagerObjects.getProfileSettings().useTouchID else {
            return false
        }

        guard LAContext().canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil) else {
            return false
        }

        return true
    }
}

extension PinAuthorizationCoordinator {
    /// "Too many tries. Try again in 4:59." in the app's numerals (section 6).
    static func waitWords(_ seconds: Int64) -> String {
        let time = AppDigits.local(String(format: "%lld:%02lld", seconds / 60, seconds % 60))
        return String(localized: "air_lock_wait", time)
    }

    /// KHANDAQ (SEC-01; DESIGN-spaces.md 6): "Tries left before everything on this device is erased: 3." in the app's
    /// numerals, said from the seventh wrong try in a row when erasing after ten is on.
    static func remainingWords(_ remaining: Int) -> String {
        return String(localized: "air_lock_remaining", remaining)
    }

    /// The words of a wrong try, the same for every wrong PIN or password (7.3), and the tries left when there are any
    /// to say (`remaining` of LockSession.Result, -1 when there are none): "Wrong PIN. Tries left before everything on
    /// this device is erased: 3."
    static func wrongWords(password: Bool, remaining: Int) -> String {
        let wrong = String(localized: password ? "air_lock_wrong_password" : "pin_incorrect")
        return withTriesLeft(wrong, remaining >= 0 ? remainingWords(remaining) : nil)
    }

    /// The words, and the tries left after them as a sentence of their own when there are any (7.3).
    static func withTriesLeft(_ words: String, _ triesLeft: String?) -> String {
        return triesLeft.map { words + " " + $0 } ?? words
    }

    /**
     KHANDAQ (task 18, I9; DESIGN-spaces.md 3.3): the space this lock belongs to is torn down for a switch, the app's
     window holding the placeholder: the lock's own window goes with it. A window that is shown stays on screen until it
     is hidden, so the cover of the switch stayed over every space opened after it. A lock that left watches nothing
     more, even while something still holds it: the app leaving the screen from here on is the next session's
     (appLeftBetweenSessions), and no Lock or return of the app puts its window up again.
     */
    func leave() {
        NotificationCenter.default.removeObserver(self)
        if PinAuthorizationCoordinator.watching === self {
            PinAuthorizationCoordinator.watching = nil
        }
        stopWaitTimer()
        clockTimer?.invalidate()
        clockTimer = nil
        spaceTimer?.invalidate()
        spaceTimer = nil
        window.isHidden = true
        window.rootViewController = nil
    }

    /**
     KHANDAQ (DESIGN-spaces.md 7.1): a restart of the network tears the session this lock belongs to down while the app
     goes on, and starts the next one without asking. The lock's window is hidden with the session, as leave() hides it,
     so what it covered is counted again: nothing else would hide it. A lock that was up is owed to the next session,
     which puts it up again as it was (startWithOptions): it asks for the PIN if its interval passed. A lock left before
     (leave, a switch of spaces) owes nothing.
     */
    func goWithSession() {
        if !window.isHidden {
            switch state {
                case .unlocked:
                    break
                case .locked(let lockTime):
                    PinAuthorizationCoordinator.owedLock = lockTime
                case .validatingPin:
                    // A lock validates only while it asks for its PIN: its interval had passed.
                    PinAuthorizationCoordinator.owedLock = .longAgo
            }
        }
        leave()
    }

    /// Whether the profile's auto-lock interval passed since lockTime, by the clocks of `clock` (the tests ask it too).
    func isPinDateExpired(_ lockTime: PinLockMoment) -> Bool {
        return PinLockMoment.hasIntervalPassed(submanagerObjects.getProfileSettings().lockTimeout, since: lockTime,
                                               now: clock())
    }
}

/// KHANDAQ (DESIGN-spaces.md 7.1): the window of a lock, which tells the app each time it shows or hides, on every way
/// (the cover, the PIN, a switch of spaces, an erase, a restart of the network).
private final class LockWindow: UIWindow {
    override var isHidden: Bool {
        didSet {
            if isHidden != oldValue {
                PinAuthorizationCoordinator.lockWindowShownOrHidden()
            }
        }
    }
}

/**
 KHANDAQ (security, 05.12.2026): the moment the app left the screen, by two clocks. The interval of the auto-lock was
 measured with CACurrentMediaTime, which stops while the phone sleeps: a phone whose screen was off for an hour counted
 only the minutes it was awake, and with an interval of 5 minutes it opened without the PIN. `continuous` counts the
 sleep (mach_continuous_time); `wall` is the time of day. The lock comes once either says the interval passed, as the
 desktop locks (D3): a wall clock set back does not open the app early, nor a clock that stopped.
 */
struct PinLockMoment: Equatable {
    /// Seconds since the phone started, its sleep counted.
    let continuous: TimeInterval
    /// Seconds since 1970, as the phone's clock says.
    let wall: TimeInterval

    /// A lock at the start of the app: any interval passed since.
    static let longAgo = PinLockMoment(continuous: 0, wall: 0)

    /// Now, by the phone's clocks.
    static func now() -> PinLockMoment {
        return PinLockMoment(continuous: continuousSeconds(), wall: Date().timeIntervalSince1970)
    }

    /// mach_continuous_time in seconds: the time since the phone started, the time it slept included.
    static func continuousSeconds() -> TimeInterval {
        var timebase = mach_timebase_info_data_t()
        mach_timebase_info(&timebase)
        let nanoseconds = Double(mach_continuous_time()) * Double(timebase.numer) / Double(timebase.denom)
        return nanoseconds / 1_000_000_000
    }

    /// Whether the auto-lock interval `timeout` passed between `lockTime` and `now`, by either clock.
    static func hasIntervalPassed(_ timeout: ProfileSettings.LockTimeout, since lockTime: PinLockMoment,
                                  now: PinLockMoment) -> Bool {
        guard let interval = seconds(of: timeout) else {
            return true
        }
        return now.continuous - lockTime.continuous > interval || now.wall - lockTime.wall > interval
    }

    /// The interval in seconds; nil for Immediately.
    static func seconds(of timeout: ProfileSettings.LockTimeout) -> TimeInterval? {
        switch timeout {
            case .Immediately:
                return nil
            case .Minute1:
                return 60
            case .Minute5:
                return 60 * 5
            case .Minute15:
                return 60 * 15
            case .Minute30:
                return 60 * 30
            case .Hour1:
                return 60 * 60
        }
    }
}

/**
 KHANDAQ (task 18, I3; DESIGN-spaces.md 14): the PIN record of the builds before the vault, ProfileSettings.unlockPinCode
 of the open profile, as LockSession reads it. It is read when this is made, on the main thread, since the profile's
 settings live in its database; the lock's work off the main thread reads that copy. Taking it away, at the move into
 a vault, goes back to the main thread. The intervals the new list has not (30 seconds and 2 minutes) are read as the
 nearest shorter one (immediately and 1 minute) by ProfileSettings itself, with or without the vault (I4).
 */
final class ProfileOldPin: LockOldPin {
    private weak var objects: OCTSubmanagerObjects?
    private var pin: String?

    init(objects: OCTSubmanagerObjects?) {
        self.objects = objects
        self.pin = objects?.getProfileSettings().unlockPinCode
    }

    var has: Bool {
        return pin != nil
    }

    func verify(_ typed: String) -> Bool {
        guard let pin = pin else {
            return false
        }
        let a = Array(pin.utf8), b = Array(typed.utf8)
        guard a.count == b.count else {
            return false
        }
        return zip(a, b).reduce(UInt8(0)) { $0 | ($1.0 ^ $1.1) } == 0
    }

    func clear() {
        pin = nil
        let objects = self.objects
        let take = {
            guard let objects = objects else {
                return
            }
            let settings = objects.getProfileSettings()
            guard settings.unlockPinCode != nil else {
                return
            }
            settings.unlockPinCode = nil
            objects.saveProfileSettings(settings)
        }
        if Thread.isMainThread {
            take()
        } else {
            DispatchQueue.main.async(execute: take)
        }
    }
}
