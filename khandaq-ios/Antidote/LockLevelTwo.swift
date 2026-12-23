// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import UIKit

/**
 KHANDAQ (task 18, I7; docs/DESIGN-spaces.md 5.1, 5.6, 14): level 2 of the main space on iOS, as Android's A7. The
 profile secret (the password of the profile, or the key a profile without a password keeps in this device's Keychain)
 lives only in key.bin beside the vault, under the main space's SK; every copy the app kept so that the profile opens
 without the PIN (the stored password of automatic sign-in, the device key) is removed and never written again. After a
 restart the PIN opens key.bin before the profile, which stays offline until then; while the profile is open the secret
 stays in memory, so that it keeps receiving while the lock is up and a restart of Tox finds it.

 The profile at level 2 carries a marker in its own folder, so that another profile of this device opens as before, and
 no name of a profile is written beside the vault.
 */
enum LockLevelTwo {
    /// The file in the profile's folder that says it is at level 2.
    static let markerFileName = "lock-level2"

    /// The secret of the open profile at level 2, held while it is open; nil otherwise.
    private static var held: Data?

    static func markerURL(profilePath: String) -> URL {
        return URL(fileURLWithPath: profilePath, isDirectory: true).appendingPathComponent(markerFileName)
    }

    /// Whether the profile in this folder is at level 2.
    static func isOn(profilePath: String) -> Bool {
        return FileManager.default.fileExists(atPath: markerURL(profilePath: profilePath).path)
    }

    /// The folder of the last active profile.
    static var lastProfilePath: String? {
        return UserDefaultsManager().lastActiveProfile.map { ProfileManager().pathForProfileWithName($0) }
    }

    /// The secret the start opened with the PIN, as the password Tox opens the profile with.
    static var heldPassword: String? {
        return held.flatMap { String(data: $0, encoding: .utf8) }
    }

    static func hold(_ secret: Data) {
        held = secret
    }

    /// The profile closed (log out, erase, another profile): the secret goes from memory.
    static func drop() {
        if var bytes = held.map({ [UInt8]($0) }) {
            LockVault.wipe(&bytes)
        }
        held = nil
    }

    /**
     The start waits for the PIN before the profile: the last profile at level 2 and no secret in memory. A profile with
     a password that was logged out is asked for its password, as before; one without a password has no other way in.
     */
    static func startWaitsForPin(session: LockSession, profilePath: String? = lastProfilePath,
                                 launch: SessionAutoLogin.Launch = .current) -> Bool {
        guard !launch.isTestHost, held == nil, session.levelTwo, let path = profilePath, isOn(profilePath: path) else {
            return false
        }
        return !launch.loggedOutByUser || ProfileDeviceKey.hasKey(profilePath: path)
    }

    /**
     Whether `password` opens the profile's save: the way by password at the start of a profile at level 2 (Forgot PIN,
     DESIGN-spaces.md 11), where nothing of the profile is open yet to compare it with.
     */
    static func passwordOpensSave(_ password: String, profilePath: String) -> Bool {
        guard !password.isEmpty,
              let configuration = OCTManagerConfiguration.configurationWithBaseDirectory(profilePath),
              let data = ProfileOpening.saveData(configuration), OCTToxEncryptSave.isDataEncrypted(data),
              data.count > ProfileOpenFailure.encryptionExtraLength else {
            return false
        }
        return (try? OCTToxEncryptSave.decryptData(data, withPassphrase: password)) != nil
    }

    /// The secret of the profile open now, as the app keeps it for automatic sign-in: its password, or its device key.
    static func currentSecret(profilePath: String, keychain: KeychainManager = KeychainManager()) -> Data? {
        if let held = held {
            return held
        }
        let secret = keychain.toxPasswordForActiveAccount ?? ProfileDeviceKey.key(profilePath: profilePath,
                                                                                  keychain: keychain)
        return secret.flatMap { $0.isEmpty ? nil : Data($0.utf8) }
    }

    /// Every device copy of the secret removed: the stored password and the device key (its marker file stays, so
    /// the profile is still known as one without a password). The marker of level 2 is written first.
    static func removeDeviceCopies(profilePath: String, keychain: KeychainManager = KeychainManager()) -> Bool {
        do {
            try Data().write(to: markerURL(profilePath: profilePath), options: [.atomic, .completeFileProtection])
        } catch {
            return false
        }
        keychain.toxPasswordForActiveAccount = nil
        if let identifier = ProfileDeviceKey.identifier(profilePath: profilePath) {
            keychain.setDeviceKey(nil, forIdentifier: identifier)
        }
        return keychain.toxPasswordForActiveAccount == nil
    }

    /**
     The way back to level 1: the device copies written again and read back, then the marker goes. False when one does
     not read back: then key.bin must stay, as the only way in.
     */
    static func restoreDeviceCopies(_ secret: Data, profilePath: String,
                                    keychain: KeychainManager = KeychainManager()) -> Bool {
        guard let text = String(data: secret, encoding: .utf8), !text.isEmpty else {
            return false
        }
        keychain.toxPasswordForActiveAccount = text
        guard keychain.toxPasswordForActiveAccount == text else {
            return false
        }
        if let identifier = ProfileDeviceKey.identifier(profilePath: profilePath) {
            guard keychain.setDeviceKey(text, forIdentifier: identifier),
                  keychain.deviceKey(forIdentifier: identifier) == text else {
                return false
            }
        }
        try? FileManager.default.removeItem(at: markerURL(profilePath: profilePath))
        return true
    }
}

/**
 KHANDAQ (task 18, I7; DESIGN-spaces.md 5.6, 7): the start of a profile at level 2. The lock screen comes before
 anything opens the profile: its PIN opens the main slot, whose SK opens key.bin, and the secret it holds opens the
 profile, which only then goes online. The waits of section 6 hold as at any lock, and the answer never comes before
 600 ms after the last key. Biometrics are offered only after this first PIN, as on Android. A link or a file handed
 over meanwhile waits for the profile.
 */
final class LevelTwoStartCoordinator: NSObject, TopCoordinatorProtocol {
    private let window: UIWindow
    private let session: LockSession
    /// The profile opened: the start goes on with the secret held, and the link that waited.
    private let onOpened: (URL?) -> Void
    /// KHANDAQ (task 18, I11): Erase everything was held here; the lock is gone already (LockErase.begin).
    var onErased: () -> Void = {}
    /// KHANDAQ (SEC-01; DESIGN-spaces.md 6): the erase that the tenth wrong try in a row begins with erasing on; a test
    /// gives one on folders of its own.
    var lockErase: () -> LockErase = { LockErase.app }
    /// KHANDAQ (task 18, I9; DESIGN-spaces.md 3.3): the second space's PIN opened its slot here: the second space opens
    /// with the secret of its key.bin, and the main space stays closed.
    var onSecond: (LockVault.Slot, Data) -> Void = { _, _ in }
    private var pendingURL: URL?
    private var waitTimer: Timer?
    /// KHANDAQ (task 18, I11; DESIGN-spaces.md 11): Forgot PIN at the start, as at the lock of the open profile.
    private(set) lazy var forgotFlow: LockForgotFlow = makeForgotFlow()
    /// KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): where the app leaving the screen is heard while Forgot PIN sets
    /// the new PIN or shows its key (watchLeaves); a test gives one of its own.
    var center: NotificationCenter = .default
    private var leaveWatch: NSObjectProtocol?
    /// KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): whether the app is in the background now; a test says it.
    var inBackground: () -> Bool = { UIApplication.shared.applicationState == .background }

    init(window: UIWindow, session: LockSession, onOpened: @escaping (URL?) -> Void) {
        self.window = window
        self.session = session
        self.onOpened = onOpened
        super.init()
    }

    deinit {
        waitTimer?.invalidate()
        if let watch = leaveWatch {
            center.removeObserver(watch)
        }
    }

    func startWithOptions(_ options: CoordinatorOptions?) {
        let format = session.format ?? LockVault.formatSix
        let controller = EnterPinController(theme: ThemeAppearance.systemTheme(), state: .unlock, lock: true,
                                            format: format)
        controller.showLogo = true
        controller.topText = String(localized: format == LockVault.formatPassword ? "air_lock_enter_password"
                                                                                  : "pin_enter_to_unlock")
        controller.delegate = self
        controller.onForgot = { [weak self, weak controller] in
            guard let controller = controller else {
                return
            }
            self?.forgotFlow.offer(over: controller)
        }
        PinAuthorizationCoordinator.followSystem(window)
        window.rootViewController = controller
        let session = self.session
        PinAuthorizationCoordinator.work.async { [weak self] in
            let left = session.waitLeft()
            DispatchQueue.main.async {
                if left > 0 {
                    self?.wait(left, controller: controller)
                }
            }
        }
    }

    func handleLocalNotification(_ notification: UILocalNotification) {
    }

    func handleNotificationUserInfo(_ userInfo: [AnyHashable: Any]) {
    }

    func handleInboxURL(_ url: URL) {
        pendingURL = url
    }

    /// The secret held: the start goes on, with the link that waited. KHANDAQ (DESIGN-spaces.md 13.1): the PIN answered
    /// the app leaving the screen while it asked.
    private func open() {
        PinAuthorizationCoordinator.answeredBeforeSession()
        let url = pendingURL
        pendingURL = nil
        onOpened(url)
    }

    /// The second space's PIN opened its slot here: it answered the app leaving the screen while it asked, as open().
    private func openSecond(_ slot: LockVault.Slot, secret: Data) {
        PinAuthorizationCoordinator.answeredBeforeSession()
        onSecond(slot, secret)
    }

    /**
     The way back here: the password is checked against the profile's save, as nothing of the profile is open, and once
     right it is the secret held; a recovery key goes on only when its slot opens key.bin, whose secret is held after
     the new PIN. A profile without a password has no way by password.
     */
    private func makeForgotFlow() -> LockForgotFlow {
        let session = self.session
        let flow = LockForgotFlow(window: window) {
            return session
        }
        flow.passwordCheck = {
            guard let path = LockLevelTwo.lastProfilePath, !ProfileDeviceKey.hasKey(profilePath: path) else {
                return nil
            }
            return { typed in
                return LockLevelTwo.passwordOpensSave(typed, profilePath: path)
            }
        }
        flow.recovered = { slot in
            // KHANDAQ (task 18, I9): a recovery key of the second space opens its own key.bin.
            if slot.index == 1 {
                return session.secondSecret(slot) != nil
            }
            return session.profileSecret(slot) != nil
        }
        flow.passwordAccepted = { typed in
            LockLevelTwo.hold(Data(typed.utf8))
        }
        flow.willSetNewPin = { [weak self] in
            self?.waitTimer?.invalidate()
            self?.waitTimer = nil
            self?.watchLeaves()
            self?.leftBeforeTheWatch()
        }
        flow.finished = { [weak self] opened in
            self?.forgotFinished(opened)
        }
        flow.erased = { [weak self] in
            self?.leaveForErase()
        }
        flow.wrongTry = { [weak self] result, words, controller in
            self?.answered(result, secret: nil, controller: controller, wrongWords: words)
        }
        return flow
    }

    /// The lock is gone already (LockErase.begin): the start leaves for a new one, which erases the rest.
    private func leaveForErase() {
        waitTimer?.invalidate()
        waitTimer = nil
        LockLevelTwo.drop()
        onErased()
    }

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): from the new PIN after Forgot PIN to its key seen, the app leaving
     the screen is heard here. Nothing of the profile is open at this start, nor its interval, so any leave counts as
     one past it (leftDuringForgot).
     */
    private func watchLeaves() {
        guard leaveWatch == nil else {
            return
        }
        leaveWatch = center.addObserver(forName: .UIApplicationDidEnterBackground, object: nil, queue: .main) {
            [weak self] _ in
            self?.leftDuringForgot()
        }
    }

    private func stopWatchingLeaves() {
        if let watch = leaveWatch {
            center.removeObserver(watch)
        }
        leaveWatch = nil
    }

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): the app already in the background as the new PIN comes left while
     the recovery key or the password was answered, before the watch began: a leave as one heard. It is answered after
     the new PIN's page took the place of the start's (LockForgotFlow.setNewPin goes on after willSetNewPin), and the
     start's page takes it back.
     */
    private func leftBeforeTheWatch() {
        guard inBackground() else {
            return
        }
        DispatchQueue.main.async { [weak self] in
            self?.leftDuringForgot()
        }
    }

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): the app left while Forgot PIN set the new PIN or showed its key:
     what the way back opened goes, with the password held and the new PIN typed so far, and the start asks the PIN
     again. A key written already stays kept unseen, and comes again after the PIN of its slot (answered).
     */
    private func leftDuringForgot() {
        stopWatchingLeaves()
        LockLevelTwo.drop()
        forgotFlow.abandon()
        window.rootViewController?.dismiss(animated: false)
        startWithOptions(nil)
    }

    /// The new PIN set after Forgot PIN: a recovery key's slot opens key.bin now; the password is held already.
    private func forgotFinished(_ opened: LockVault.Slot?) {
        stopWatchingLeaves()
        guard let opened = opened else {
            open()
            return
        }
        let session = self.session
        PinAuthorizationCoordinator.work.async { [weak self] in
            let secret = opened.index == 1 ? session.secondSecret(opened) : session.profileSecret(opened)
            DispatchQueue.main.async {
                guard let self = self else {
                    return
                }
                if let secret = secret, opened.index == 1, LockSession.spacesOn {
                    self.openSecond(opened, secret: secret)
                    return
                }
                guard let secret = secret else {
                    // Checked when the key was typed; should key.bin fail now, the lock asks for the new PIN again.
                    self.startWithOptions(nil)
                    (self.window.rootViewController as? EnterPinController)?
                        .refuse(String(localized: "air_lock_open_failed"))
                    return
                }
                LockLevelTwo.hold(secret)
                self.open()
            }
        }
    }

    /// A wait of section 6: said, counted down with the keys off, then the keys back. KHANDAQ (SEC-01; 7.3): the tries
    /// left before an erase, when there are any to say, stand after its words while it runs.
    private func wait(_ seconds: Int64, controller: EnterPinController, triesLeft: String? = nil) {
        var left = seconds
        let shown: (Int64) -> String = { seconds in
            PinAuthorizationCoordinator.withTriesLeft(PinAuthorizationCoordinator.waitWords(seconds), triesLeft)
        }
        controller.showWait(shown(left))
        waitTimer?.invalidate()
        waitTimer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self, weak controller] timer in
            left -= 1
            guard let controller = controller, left > 0 else {
                timer.invalidate()
                self?.waitTimer = nil
                controller?.showWait(nil)
                controller?.descriptionText = nil
                return
            }
            controller.descriptionText = shown(left)
        }
    }
}

extension LevelTwoStartCoordinator: EnterPinControllerDelegate {
    func enterPinController(_ controller: EnterPinController, successWithPin pin: String) {
    }

    func enterPinControllerFailure(_ controller: EnterPinController) {
    }

    func enterPinController(_ controller: EnterPinController, entered: String) {
        controller.inputEnabled = false
        let lastKey = ProcessInfo.processInfo.systemUptime
        let session = self.session
        PinAuthorizationCoordinator.work.async { [weak self] in
            let result = session.attempt(entered)
            // KHANDAQ (task 18, I9): the second space's PIN gives its own key.bin's secret.
            let secret = result.opened.flatMap { $0.index == 1 ? session.secondSecret($0) : session.profileSecret($0) }
            let early = lastKey + 0.6 - ProcessInfo.processInfo.systemUptime
            DispatchQueue.main.asyncAfter(deadline: .now() + max(0, early)) {
                self?.answered(result, secret: secret, controller: controller)
            }
        }
    }

    /// `wrongWords`: the words of a wrong try of Forgot PIN (the profile's password, a recovery key) in place of the
    /// lock's own.
    private func answered(_ result: LockSession.Result, secret: Data?, controller: EnterPinController,
                          wrongWords: String? = nil) {
        guard window.rootViewController === controller else {
            return
        }
        controller.inputEnabled = true
        // KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): the PIN of the slot whose new key was left unseen: the same
        // key again, heard leaving as before, then the start goes on as this PIN says.
        if result.right, let opened = result.opened, forgotFlow.keptKey?.slot == opened.index {
            watchLeaves()
            forgotFlow.showKept(over: controller) { [weak self, weak controller] in
                guard let self = self, let controller = controller else {
                    return
                }
                self.stopWatchingLeaves()
                self.answered(result, secret: secret, controller: controller)
            }
            return
        }
        if result.right, let opened = result.opened, opened.index == 1, LockSession.spacesOn, let secret = secret {
            openSecond(opened, secret: secret)
            return
        }
        if result.right {
            guard let secret = secret else {
                // The PIN was right and key.bin did not open: nothing opens the profile now; the words say so.
                controller.refuse(String(localized: "air_lock_open_failed"))
                return
            }
            LockLevelTwo.hold(secret)
            open()
            return
        }
        if result.noAnswer {
            controller.refuse(String(localized: "air_lock_no_answer"))
            return
        }
        if !result.refusedByWait {
            let password = controller.format == LockVault.formatPassword
            let triesLeft = result.remaining >= 0 ? PinAuthorizationCoordinator.remainingWords(result.remaining) : nil
            controller.refuse(wrongWords.map { PinAuthorizationCoordinator.withTriesLeft($0, triesLeft) }
                ?? PinAuthorizationCoordinator.wrongWords(password: password, remaining: result.remaining))
        }
        if result.erase {
            // KHANDAQ (SEC-01; DESIGN-spaces.md 6): the tenth wrong try in a row with erasing on: the lock goes first,
            // then the start leaves to erase the rest, as after Erase everything held here.
            guard lockErase().begin(session) else {
                controller.descriptionText = String(localized: "air_lock_erase_failed")
                return
            }
            leaveForErase()
            return
        }
        if result.wait > 0 {
            wait(result.wait, controller: controller,
                 triesLeft: result.remaining >= 0 ? PinAuthorizationCoordinator.remainingWords(result.remaining) : nil)
        }
    }
}
