// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import AudioToolbox
import Darwin
import LocalAuthentication

fileprivate struct Constants {
    static let pinAttemptsNumber = 10

    // KHANDAQ (audit #11): each batch of failed attempts blocks the pin screen for longer. The batch
    // number (1 after 10 wrong pins, 2 after 20, ...) picks the interval, anything past the list gets
    // the max one.
    //
    // The deadline is wall-clock and is deliberately NOT anchored to a monotonic/boot-relative clock:
    // this is brute-force friction for a 4-digit pin, not a security boundary. An attacker who can
    // move the device clock forward already holds an unlocked phone (Settings is right there), and a
    // boot anchor would still fall to a reboot while adding a new way to lock the owner out for real.
    static let pinLockoutIntervals: [TimeInterval] = [60.0, 300.0, 900.0]
    static let pinLockoutMaxInterval: TimeInterval = 3600.0
}

protocol PinAuthorizationCoordinatorDelegate: class {
    func pinAuthorizationCoordinatorDidLogout(_ coordinator: PinAuthorizationCoordinator)
}

extension Notification.Name {
    /// KHANDAQ (0.2.57): the PIN lock screen went away, and what it covered is in front of the person again.
    static let khandaqLockScreenDidHide = Notification.Name("KhandaqLockScreenDidHide")
}

class PinAuthorizationCoordinator: NSObject {
    weak var delegate: PinAuthorizationCoordinatorDelegate?

    /// KHANDAQ (0.2.57): the lock windows of the coordinators alive (one per running profile). A read
    /// receipt leaves only for a conversation the person can see, never from behind this screen.
    private static let lockWindows = NSHashTable<UIWindow>.weakObjects()

    /// KHANDAQ (0.2.57): whether the PIN lock screen covers the app right now.
    static var isLockScreenShown: Bool {
        return lockWindows.allObjects.contains { !$0.isHidden }
    }

    fileprivate enum State {
        case unlocked
        case locked(lockTime: PinLockMoment)
        case validatingPin
    }

    /// KHANDAQ (security, 05.12.2026): the clocks the lock reads (PinLockMoment.now); a test gives its own.
    var clock: () -> PinLockMoment = PinLockMoment.now

    /// The window of the lock, over every other window of the app.
    let window: UIWindow

    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!

    fileprivate var state: State

    // KHANDAQ (audit #11): ticks the remaining lockout time on the pin screen and re-enables it.
    fileprivate var lockoutTimer: Timer?

    // KHANDAQ (audit #11): the deadline is read from the keychain once, when the pin screen is
    // presented (and written when a new lockout starts) — the 1s tick must not hit the keychain on
    // the main thread.
    fileprivate var lockedUntil: TimeInterval?

    var preventFromLocking: Bool = false {
        didSet {
            if !preventFromLocking && UIApplication.shared.applicationState != .active {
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
        PinAuthorizationCoordinator.followSystem(window)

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
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
        lockoutTimer?.invalidate()
    }

    /// KHANDAQ (App Review 2.1(a), 2026-10-21): under the scene lifecycle a window built from a frame
    /// belongs to no scene and is never shown, which would leave the chats on screen without the PIN.
    /// The lock window joins the app's window scene.
    private static func makeLockWindow() -> UIWindow {
        let scene = AppDelegate.shared.window?.windowScene
            ?? UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        let window = scene.map { UIWindow(windowScene: $0) } ?? UIWindow(frame: UIScreen.main.bounds)
        AppLanguage.applyDirection(to: window)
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
}

extension PinAuthorizationCoordinator: CoordinatorProtocol {
    func startWithOptions(_ options: CoordinatorOptions?) {
        // Cold start: applicationDidBecomeActive often fires before this coordinator exists.
        presentLockChallengeIfApplicationActive()
    }
}

extension PinAuthorizationCoordinator: EnterPinControllerDelegate {
    func enterPinController(_ controller: EnterPinController, successWithPin pin: String) {
        unlock()
    }

    func enterPinControllerFailure(_ controller: EnterPinController) {
        let keychainManager = KeychainManager()

        var failedAttempts = keychainManager.failedPinAttemptsNumber ?? 0
        failedAttempts += 1

        keychainManager.failedPinAttemptsNumber = failedAttempts

        guard failedAttempts % Constants.pinAttemptsNumber != 0 else {
            // KHANDAQ (audit #11): keep the counter (it used to be dropped here) and block the pin
            // screen until the deadline — the log out below auto-logs the user back in from the
            // keychain, so without this an attacker just repeats batches of ten, unlimited.
            let deadline = Date().timeIntervalSince1970 + lockoutInterval(failedAttempts)
            lockedUntil = deadline
            keychainManager.pinLockedUntil = Int(deadline)

            // The log out below is asynchronous (profile teardown + recreate), so THIS controller stays
            // on screen for a while — lock it right now or the attacker keeps typing through the window.
            refreshLockoutState(controller)

            handleErrorWithType(.pinLogOut)

            delegate?.pinAuthorizationCoordinatorDidLogout(self)
            return
        }

        controller.resetEnteredPin()
        controller.topText = String(localized: "pin_incorrect")
        controller.descriptionText = failedAttemptsText(failedAttempts)
        AudioServicesPlayAlertSound(SystemSoundID(kSystemSoundID_Vibrate))
    }
}

private extension PinAuthorizationCoordinator {
    func presentLockChallengeIfApplicationActive() {
        guard UIApplication.shared.applicationState == .active else {
            return
        }

        switch state {
            case .unlocked, .validatingPin:
                break
            case .locked(let lockTime):
                isPinDateExpired(lockTime) ? challengeUserToAuthorize(lockTime) : unlock()
        }
    }

    func lockIfNeeded(_ lockTime: PinLockMoment) {
        guard submanagerObjects.getProfileSettings().unlockPinCode != nil else {
            return
        }

        if preventFromLocking {
            return
        }

        for window in UIApplication.shared.windows {
            window.endEditing(true)
        }

        let storyboard = UIStoryboard(name: "LaunchPlaceholderBoard", bundle: Bundle.main)
        // The cover's colors follow the traits of this window, which follows the phone.
        window.rootViewController = storyboard.instantiateViewController(withIdentifier: "LaunchPlaceholderController")
        window.isHidden = false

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

    func unlock() {
        let keychainManager = KeychainManager()
        keychainManager.failedPinAttemptsNumber = nil
        // KHANDAQ (audit #11): a successful unlock (pin or Touch ID) means the owner is here, drop the
        // lockout with the counter.
        keychainManager.pinLockedUntil = nil
        lockedUntil = nil

        stopLockoutTimer()
        state = .unlocked
        window.isHidden = true
        NotificationCenter.default.post(name: .khandaqLockScreenDidHide, object: self)
    }

    func challengeUserToAuthorize(_ lockTime: PinLockMoment) {
        if window.rootViewController is EnterPinController {
            // already showing pin controller
            return
        }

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

    func showValidatePinController() {
        let settings = submanagerObjects.getProfileSettings()
        guard let pin = settings.unlockPinCode else {
            if settings.useTouchID {
                settings.useTouchID = false
                submanagerObjects.saveProfileSettings(settings)
            }
            unlock()
            return
        }

        // KHANDAQ (audit #11): single keychain read per presentation, the tick uses the cached value.
        lockedUntil = KeychainManager().pinLockedUntil.map { TimeInterval($0) }

        let controller = EnterPinController(theme: ThemeAppearance.systemTheme(), state: .validatePin(validPin: pin),
                                            lock: true)
        // KHANDAQ (Figma): the unlock screen shows the Khandaq wordmark on top.
        controller.showLogo = true
        controller.delegate = self
        window.rootViewController = controller

        // KHANDAQ (audit #11): sets the normal texts, or the locked-out ones if a lockout is running
        // (it must show up on a freshly presented screen too).
        refreshLockoutState(controller)
    }

    /// KHANDAQ (audit #11): the stored counter is cumulative now (it drives the backoff), but the screen
    /// keeps showing the attempts within the current batch — 1...9, exactly like shipped builds — instead
    /// of a lifetime total that would read as broken.
    func failedAttemptsText(_ failedAttempts: Int) -> String? {
        let attemptsInBatch = failedAttempts % Constants.pinAttemptsNumber

        guard attemptsInBatch > 0 else {
            return nil
        }

        return String(localized: "pin_failed_attempts", AppDigits.number(attemptsInBatch))
    }

    /// KHANDAQ (audit #11): interval to block the pin screen for after `failedAttempts` wrong pins.
    func lockoutInterval(_ failedAttempts: Int) -> TimeInterval {
        let batch = max(failedAttempts / Constants.pinAttemptsNumber, 1)

        guard batch <= Constants.pinLockoutIntervals.count else {
            return Constants.pinLockoutMaxInterval
        }

        return Constants.pinLockoutIntervals[batch - 1]
    }

    func lockoutRemainingTime() -> TimeInterval {
        guard let lockedUntil = lockedUntil else {
            return 0.0
        }

        let remaining = lockedUntil - Date().timeIntervalSince1970

        // A deadline further out than the longest interval can only come from a clock moved BACKWARDS
        // after it was written — treat it as expired, otherwise the owner never gets the screen back
        // (clamping the remaining time would keep it pinned at the cap forever).
        guard remaining > 0.0 && remaining <= Constants.pinLockoutMaxInterval else {
            return 0.0
        }

        return remaining
    }

    /// KHANDAQ (audit #11): keeps the pin screen in its locked state (keypad ignored, remaining time
    /// shown) until the deadline passes, then hands it back to the user without a relaunch.
    func refreshLockoutState(_ controller: EnterPinController) {
        let remaining = lockoutRemainingTime()

        guard remaining > 0.0 else {
            let keychainManager = KeychainManager()

            if lockedUntil != nil {
                lockedUntil = nil
                keychainManager.pinLockedUntil = nil
            }

            stopLockoutTimer()

            controller.inputEnabled = true
            controller.topText = String(localized: "pin_enter_to_unlock")
            controller.descriptionText = failedAttemptsText(keychainManager.failedPinAttemptsNumber ?? 0)
            return
        }

        controller.inputEnabled = false
        controller.topText = String(localized: "pin_locked_out")
        controller.descriptionText = String(localized: "pin_locked_out_remaining", String(timeInterval: remaining))
        controller.resetEnteredPin()

        startLockoutTimer()
    }

    func startLockoutTimer() {
        guard lockoutTimer == nil else {
            return
        }

        lockoutTimer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] timer in
            guard let self = self else {
                timer.invalidate()
                return
            }

            guard let controller = self.window.rootViewController as? EnterPinController else {
                self.stopLockoutTimer()
                return
            }

            self.refreshLockoutState(controller)
        }
    }

    func stopLockoutTimer() {
        lockoutTimer?.invalidate()
        lockoutTimer = nil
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
    /// Whether the profile's auto-lock interval passed since lockTime, by the clocks of `clock` (the tests ask it too).
    func isPinDateExpired(_ lockTime: PinLockMoment) -> Bool {
        return PinLockMoment.hasIntervalPassed(submanagerObjects.getProfileSettings().lockTimeout, since: lockTime,
                                               now: clock())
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
        let interval: TimeInterval
        switch timeout {
            case .Immediately:
                return true
            case .Seconds30:
                interval = 30
            case .Minute1:
                interval = 60
            case .Minute2:
                interval = 60 * 2
            case .Minute5:
                interval = 60 * 5
        }
        return now.continuous - lockTime.continuous > interval || now.wall - lockTime.wall > interval
    }
}
