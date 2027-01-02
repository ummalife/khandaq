// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

class AppCoordinator {
    fileprivate let window: UIWindow
    var activeCoordinator: TopCoordinatorProtocol? {
        didSet {
            deliverPendingInboxURL()
            deliverPendingLink()
        }
    }
    /// A file or link handed over while no coordinator is up yet: at launch the profile opens in the
    /// background, so a file opened in Khandaq from another app waits for it instead of being dropped.
    fileprivate var pendingInboxURL: URL?
    fileprivate var theme: Theme
    fileprivate var pendingToxRestartOptions: CoordinatorOptions?
    fileprivate var toxRestartWorkItem: DispatchWorkItem?
    fileprivate var isReloadingAppearance = false
    /// The palette the interface was last built with, so a change of choice that keeps the same
    /// palette (dark to "as the system" on a dark phone) only restyles the window.
    fileprivate var appliedDarkMode: Bool
    /// KHANDAQ (task 16, stage 2b): and the palette (a theme, a preview, black), so another theme is made again too.
    fileprivate var appliedPalette = KQPalette.current
    fileprivate let systemAppearanceWatcher = ThemeSystemAppearanceWatcher(frame: .zero)

    init(window: UIWindow) {
        self.window = window

        theme = ThemeAppearance.resolvedTheme()
        appliedDarkMode = ThemeAppearance.isDarkMode
        ThemeChrome.applyWindowStyle(window, theme: theme)
        ThemeChrome.applyGlobalAppearance(theme)

        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleThemePreferenceChange),
            name: ThemeAppearance.didChangeNotification,
            object: nil
        )
        // KHANDAQ (task 16, stage 4): new text settings make the session again, as a new theme does, so every message
        // is laid out in them.
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleTextSettingsChange),
            name: ThemeAppearance.textDidChangeNotification,
            object: nil
        )
        // KHANDAQ (task 16, stage 3): so does a new wallpaper of every chat, so every conversation stands on it.
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleTextSettingsChange),
            name: ThemeAppearance.wallpaperDidChangeNotification,
            object: nil
        )
        // KHANDAQ (task 16): off M the uses of the message size are of a fixed size (KQTypeScale.font); a new text
        // size of the system makes the session again in it.
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleContentSizeChange),
            name: NSNotification.Name.UIContentSizeCategoryDidChange,
            object: nil
        )
        // The system's Bold Text turns Heavier on by itself (KQTypeScale.messageFont), the saved choice as it was.
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleTextSettingsChange),
            name: NSNotification.Name.UIAccessibilityBoldTextStatusDidChange,
            object: nil
        )

        // Following the system: the phone can switch appearance at any moment (the scheduled dark
        // mode at sunset, Control Centre). While the app is in the background iOS flips the traits
        // back and forth to take snapshots, so the check waits until the app is in front again.
        window.addSubview(systemAppearanceWatcher)
        systemAppearanceWatcher.onChange = { [weak self] in
            guard UIApplication.shared.applicationState != .background else {
                return
            }
            self?.reloadAppearanceIfPaletteChanged()
        }
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleWillEnterForeground),
            name: NSNotification.Name.UIApplicationWillEnterForeground,
            object: nil
        )
        // KHANDAQ (task 16, stage 2b): the app going to the background puts the theme in force back over a preview
        // (design/DESIGN.md, "Themes on the clients"); the notification of the change makes the app again in it.
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleDidEnterBackground),
            name: NSNotification.Name.UIApplicationDidEnterBackground,
            object: nil
        )

        // KHANDAQ (iPhone 11 Pro report, 17 Aug): switching the in-app language only changed PART of
        // the UI: the chat name went Arabic while the tab labels, the bottom bar, the search
        // placeholder and "Править" stayed Russian. The bundle swap works; the problem is that every
        // one of those strings is read ONCE when its view is built (tab bar items in
        // ActiveSessionCoordinator.createDeviceSpecificObjects, the filter tabs in
        // ChatListFilterBar.setupTabs, the placeholder in setupGlobalSearch), so nothing re-reads it.
        // SettingsMainController already posted this notification; it just had no subscriber
        // anywhere in the project. Rebuilding the session is exactly what the theme switch does, and
        // a rebuilt session reads every string again from the swapped bundle.
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleAppearanceChange),
            name: Notification.Name("KhandaqAppLanguageChanged"),
            object: nil
        )

        ToxOptionsRestartScheduler.setContinueRecreateHandler { [weak self] in
            self?.performToxRecreateIfReady()
        }

        // KHANDAQ (links, task 11): a link waits for a profile that is open with nothing over it (docs/LINKS.md §8):
        // one opened on the first-launch or sign-in pages opens its card once the person is in, one opened behind the
        // PIN screen once it goes. It waits on disk, so a restart on the sign-in pages keeps it.
        let router = KhandaqLinkRouter.shared
        router.appState = { [weak self] in
            guard let running = self?.activeCoordinator as? RunningCoordinator, running.activeSessionCoordinator != nil else {
                return .noProfile
            }
            return PinAuthorizationCoordinator.isLockScreenShown ? .locked : .ready
        }
        router.session = { [weak self] in
            return (self?.activeCoordinator as? RunningCoordinator)?.activeSessionCoordinator
        }

        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleLockScreenDidHide),
            name: .khandaqLockScreenDidHide,
            object: nil
        )
    }

    @objc func handleAppearanceChange() {
        reloadAppearance()
    }

    @objc func handleLockScreenDidHide() {
        deliverPendingLink()
    }

    @objc func handleThemePreferenceChange() {
        reloadAppearanceIfPaletteChanged()
    }

    @objc func handleTextSettingsChange() {
        reloadAppearance()
    }

    @objc func handleContentSizeChange() {
        if KQTypeScale.sizesAreFixed() {
            reloadAppearance()
        }
    }

    @objc func handleDidEnterBackground() {
        ThemeAppearance.cancelPreview()
    }

    @objc func handleWillEnterForeground() {
        guard ThemeAppearance.preference == .system else {
            return
        }
        reloadAppearanceIfPaletteChanged()
    }

    /// Rebuilds the interface only when the palette really changes. Otherwise the window style is
    /// all that differs, and rebuilding the session for it would flash the whole screen for nothing.
    func reloadAppearanceIfPaletteChanged() {
        guard AppCoordinator.makesAgain(dark: ThemeAppearance.isDarkMode, appliedDark: appliedDarkMode,
                                        palette: KQPalette.current, applied: appliedPalette) else {
            ThemeChrome.applyWindowStyle(window, theme: theme)
            return
        }
        reloadAppearance()
    }

    /// KHANDAQ (task 56, APP-15 level 2a): whether the interface is made again: another side on the screen, or a
    /// palette that draws the side on the screen otherwise than `applied`, the one the interface was built with, its
    /// table or the roles of a bar there (KQPalette.drawsSide): a change of a person's bars alone makes it again.
    static func makesAgain(dark: Bool, appliedDark: Bool, palette: KQPalette, applied: KQPalette) -> Bool {
        // Black on the light side draws nothing new: only the side on the screen counts.
        return dark != appliedDark || !palette.drawsSide(dark: dark, like: applied)
    }

    /// KHANDAQ (task 16): the theme of what opens next, a profile or the sign-in, taken before its first screen is
    /// made; nothing is rebuilt, so nothing flashes.
    func takeThemeInForce() {
        let newTheme = takeResolvedTheme()
        ThemeChrome.applyGlobalAppearance(newTheme)
        ThemeChrome.applyWindowStyle(window, theme: newTheme)
    }

    /// The theme ThemeAppearance resolves, kept as the one applied, with the window's ground in it.
    fileprivate func takeResolvedTheme() -> Theme {
        let newTheme = ThemeAppearance.resolvedTheme()
        theme = newTheme
        appliedDarkMode = ThemeAppearance.isDarkMode
        appliedPalette = KQPalette.current
        window.backgroundColor = newTheme.colorForType(.NormalBackground)
        return newTheme
    }

    func reloadAppearance() {
        guard !isReloadingAppearance else {
            return
        }

        isReloadingAppearance = true

        let newTheme = takeResolvedTheme()

        guard let running = activeCoordinator as? RunningCoordinator else {
            // No running session yet (login / create-account / import screens). There is no session
            // UI to rebuild, but the already-instantiated view hierarchy must still be recolored:
            // UIAppearance proxies only affect views created AFTER they are set, so without this the
            // login screen stayed white on toggle. Re-theme the live hierarchy in place, animated with
            // the same cross-dissolve as the running path so the switch is smooth.
            let transitionWindow = window
            UIView.transition(with: transitionWindow,
                              duration: ThemeChrome.transitionDuration,
                              options: [.transitionCrossDissolve, .allowAnimatedContent],
                              animations: {
                // KHANDAQ: flip the window interface style BEFORE re-theming: the search field
                // (.minimal) and tab-bar material are system-drawn from overrideUserInterfaceStyle.
                ThemeChrome.applyGlobalAppearance(newTheme)
                ThemeChrome.applyWindowStyle(transitionWindow, theme: newTheme)
                // The sign-in and first-launch pages (stage 4) draw with design tokens, which follow
                // the window style by themselves; painting them would put a background behind every
                // label on a plate.
                if !(self.activeCoordinator is LoginCoordinator) {
                    ThemeChrome.apply(to: transitionWindow.rootViewController, theme: newTheme)
                }
                transitionWindow.layoutIfNeeded()
            }, completion: { [weak self] _ in
                self?.isReloadingAppearance = false
            })
            return
        }

        let transitionWindow = window
        UIView.transition(with: transitionWindow,
                          duration: ThemeChrome.transitionDuration,
                          options: [.transitionCrossDissolve, .allowAnimatedContent],
                          animations: {
            // KHANDAQ: reloadTheme rebuilds the whole session from scratch, exactly like a fresh
            // launch / app restart, which the user confirms renders the theme correctly everywhere.
            // We must NOT then run ThemeChrome.apply over that freshly-built hierarchy: its generic
            // recursion clobbers system controls' private subviews (blank search pill, dark square box
            // behind UISwitch knobs, mis-tinted cell chevrons): every theme-toggle glitch traced back
            // to this. Set the window style + global appearance proxies first, rebuild, and stop.
            ThemeChrome.applyGlobalAppearance(newTheme)
            ThemeChrome.applyWindowStyle(transitionWindow, theme: newTheme)
            running.reloadTheme(newTheme)
            transitionWindow.layoutIfNeeded()
        }, completion: { [weak self] _ in
            self?.isReloadingAppearance = false
        })
    }
}

// MARK: CoordinatorProtocol
extension AppCoordinator: TopCoordinatorProtocol {
    func startWithOptions(_ options: CoordinatorOptions?) {
        showRestartPlaceholder()
        recreateActiveCoordinator(options: options)
    }

    func handleLocalNotification(_ notification: UILocalNotification) {
        // KHANDAQ (task 18, I10; DESIGN-spaces.md 9.2): a notification of the main space opens nothing in the second.
        guard SpaceNotifications.belongsToLive(notification.userInfo ?? [:]) else {
            return
        }
        activeCoordinator?.handleLocalNotification(notification)
    }

    func handleNotificationUserInfo(_ userInfo: [AnyHashable: Any]) {
        // KHANDAQ (task 18, I10; DESIGN-spaces.md 9.2): only the space that was unlocked opens its own notification.
        guard SpaceNotifications.belongsToLive(userInfo) else {
            return
        }
        activeCoordinator?.handleNotificationUserInfo(userInfo)
    }

    func handleInboxURL(_ url: URL) {
        // KHANDAQ (links, task 11): every link goes to the one router, as the raw text it came as.
        if KhandaqLinkRouter.claims(url) {
            KhandaqLinkRouter.shared.receive(url.absoluteString)
            return
        }
        guard let coordinator = activeCoordinator else {
            pendingInboxURL = url
            return
        }
        coordinator.handleInboxURL(url)
    }

    /// Hands the waiting link to the open profile once nothing covers it, on the next turn of the main loop, so its
    /// screens are in the window. The router checks again then, and delivers it once.
    fileprivate func deliverPendingLink() {
        guard activeCoordinator is RunningCoordinator, KhandaqLinkRouter.shared.store.pending != nil else {
            return
        }
        DispatchQueue.main.async {
            KhandaqLinkRouter.shared.deliverPending()
        }
    }

    /// Hands a waiting file to the coordinator that has just come up, once its screens are in the
    /// window.
    fileprivate func deliverPendingInboxURL() {
        guard pendingInboxURL != nil, activeCoordinator != nil else {
            return
        }
        DispatchQueue.main.async { [weak self] in
            guard let self = self, let url = self.pendingInboxURL, let coordinator = self.activeCoordinator else {
                return
            }
            self.pendingInboxURL = nil
            coordinator.handleInboxURL(url)
        }
    }

    func processPendingShareIfNeeded() {
        if let runningCoordinator = activeCoordinator as? RunningCoordinator {
            runningCoordinator.processPendingShareIfNeeded()
        }
    }
}

extension AppCoordinator: RunningCoordinatorDelegate {
    func runningCoordinatorDidLogout(_ coordinator: RunningCoordinator, importToxProfileFromURL: URL?) {
        // KHANDAQ (task 18, I9): Log out of the second space closes it; the main space starts again, locked.
        if OpenSpace.current != nil {
            closeSecondSpace(deleted: false)
            return
        }
        // KHANDAQ (#11 Fix B): keep the keychain on a plain logout so recreateActiveCoordinator
        // auto-logs back into the existing profile instead of onboarding (after Log out on "You" it
        // opens the login form, see SessionAutoLogin). Only wipe for import-on-logout.
        if let url = importToxProfileFromURL {
            KeychainManager().deleteActiveAccountData()
            // The file goes to the sign-in pages straight away. Recreating would sign back in to the
            // profile being left whenever it opens without the stored password: a profile made
            // without a password keeps its key in the keychain (stage 4), and an old unencrypted one
            // needs nothing, so the import was dropped for both.
            let coordinator = createLoginCoordinator(nil)
            activeCoordinator = coordinator
            coordinator.handleInboxURL(url)
            return
        }

        recreateActiveCoordinator()
    }

    func runningCoordinatorDeleteProfile(_ coordinator: RunningCoordinator) {
        let userDefaults = UserDefaultsManager()
        let profileManager = ProfileManager()

        // KHANDAQ (task 18, I9): the second space offers no Delete profile (its Lock screen has Delete this space); it
        // never deletes the main space's profile.
        guard OpenSpace.current == nil, let name = userDefaults.lastActiveProfile else {
            return
        }
        // KHANDAQ (task 18, I7): a profile at level 2 takes its key.bin and its secret in memory with it.
        let atLevelTwo = LockLevelTwo.isOn(profilePath: profileManager.pathForProfileWithName(name))

        do {
            try profileManager.deleteProfileWithName(name)
            if atLevelTwo {
                LockSession.app(oldPin: LockNoOldPin()).removeProfileSecret()
            }
            LockLevelTwo.drop()

            // KHANDAQ (0.2.64): the push previews go with the profile (LoginCoordinator.deleteProfile).
            OCTPushPreview.resetAll()
            KeychainManager().deleteActiveAccountData()
            userDefaults.lastActiveProfile = nil

            recreateActiveCoordinator()
        }
        catch let error as NSError {
            handleErrorWithType(.deleteProfile, error: error)
        }
    }

    /// KHANDAQ (task 18, I11; DESIGN-spaces.md 11, 13.3): the session closed first, so that nothing writes the profile
    /// again, then everything goes, and the app starts as on a new device.
    func runningCoordinatorEraseEverything(_ coordinator: RunningCoordinator) {
        coordinator.shutdownForToxRestart()
        activeCoordinator = nil
        LockErase.app.finish()
        recreateActiveCoordinator()
    }

    func runningCoordinatorRecreateCoordinatorsStack(_ coordinator: RunningCoordinator, options: CoordinatorOptions) {
        pendingToxRestartOptions = options
        beginToxOptionsRestart()
    }

    func runningCoordinator(_ coordinator: RunningCoordinator, openSecond slot: LockVault.Slot, secret: Data) {
        openSecondSpace(slot, secret: secret)
    }

    func runningCoordinatorCloseSecond(_ coordinator: RunningCoordinator, deleted: Bool) {
        closeSecondSpace(deleted: deleted)
    }
}

// MARK: The second space (task 18, I9)
extension AppCoordinator {
    /**
     KHANDAQ (task 18, I9; DESIGN-spaces.md 3.3, D3): the switch by teardown, without a restart. The live space's session
     ends as Log out ends it (its OCTManager and coordinators go), every app-wide singleton that held something of it is
     emptied (SpaceSingletons), and the second space opens with its key: its folder, its settings and its files
     (OpenSpace), then its own OCTManager over its folder with the secret key.bin gave. The cover stays until its first
     screen is made.
     */
    func openSecondSpace(_ slot: LockVault.Slot, secret: Data) {
        guard LockSession.spacesOn, slot.index == 1 else {
            return
        }
        showRestartPlaceholder()
        // The cover of the lock that asked for the switch goes: the placeholder hides the app from here on.
        (activeCoordinator as? RunningCoordinator)?.leaveLock()
        teardownActiveRunningCoordinator()
        LockLevelTwo.drop()
        SpaceSingletons.reset()
        guard let space = OpenSpace.open(id: slot.spaceId, sk: slot.sk),
              let password = String(data: secret, encoding: .utf8),
              let configuration = OCTManagerConfiguration.configurationWithBaseDirectory(
                  space.folder.path, temporaryDirectory: space.temporaryFolder.path) else {
            closeSecondSpace(deleted: false)
            return
        }
        SpaceCalls.configure()
        SpaceNotifications.registerCategory()
        // The OCTManager of the space that closed lets go of its Tox first, as at a restart of Tox.
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { [weak self] in
            guard OpenSpace.current === space else {
                return
            }
            ToxFactory.createToxWithConfiguration(configuration, encryptPassword: password, successBlock: { manager in
                guard let self = self, OpenSpace.current === space else {
                    return
                }
                // Its interval starts at 1 minute, as a lock turned on for the first time (13.1), until one is picked.
                let settings = manager.objects.getProfileSettings()
                if !settings.lockTimeoutChosen && settings.lockTimeout != .Minute1 {
                    settings.lockTurnedOn()
                    manager.objects.saveProfileSettings(settings)
                }
                self.activeCoordinator = self.createRunningCoordinatorWithManager(manager, options: nil,
                                                                                    skipAuthorizationChallenge: true)
            }, failureBlock: { error in
                log("The second space did not open")
                guard let self = self else {
                    return
                }
                // KHANDAQ (docs/KEEP-HISTORY.md, D1): a database of the space a newer version wrote: the one who gave
                // its PIN sees the screen of it, the space sealed under it, and the main space starts once it closes.
                guard AirKeepNewerController.isNewerDatabase(error) else {
                    self.closeSecondSpace(deleted: false)
                    return
                }
                self.sealSecondSpace(deleted: false)
                self.presentKeepNewer { [weak self] in
                    self?.startMainSpaceAgain()
                }
            })
        }
    }

    /**
     KHANDAQ (task 18, I9; DESIGN-spaces.md 3.3, 5.7, 13.3): the second space closes (its lock, Delete this space): its
     session ends, the singletons are emptied, what it left plain is sealed and its keys, plain copies and temporary
     files go; deleted, its folder goes too. The main space starts again, locked.
     */
    func closeSecondSpace(deleted: Bool) {
        sealSecondSpace(deleted: deleted)
        startMainSpaceAgain()
    }

    /// What closing the second space does before the main space starts again (closeSecondSpace).
    func sealSecondSpace(deleted: Bool) {
        showRestartPlaceholder()
        (activeCoordinator as? RunningCoordinator)?.leaveLock()
        teardownActiveRunningCoordinator()
        SpaceSingletons.reset()
        // KHANDAQ (task 18, I10; DESIGN-spaces.md 5.7, 9.2): its delivered notifications go with it.
        SpaceNotifications.removeDelivered()
        OpenSpace.current?.close()
        if deleted {
            SpaceFolders.app.removeAll()
        }
        SpaceCalls.configure()
    }

    /// The main space starts again, locked, once the second space is sealed.
    func startMainSpaceAgain() {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { [weak self] in
            self?.recreateActiveCoordinator()
        }
    }

    /// KHANDAQ (docs/KEEP-HISTORY.md, D1): the screen of a database a newer version wrote, over what the window shows
    /// once it has shown it; `closed` runs once Close took it away. With nothing in the window, `closed` runs at once.
    func presentKeepNewer(closed: (() -> Void)? = nil) {
        DispatchQueue.main.async { [weak self] in
            guard let root = self?.window.rootViewController else {
                closed?()
                return
            }
            var host = root
            while let presented = host.presentedViewController, !presented.isBeingDismissed {
                host = presented
            }
            AirKeepNewerController.present(over: host, closed: closed)
        }
    }
}

extension AppCoordinator: LoginCoordinatorDelegate {
    func loginCoordinatorDidLogin(_ coordinator: LoginCoordinator, manager: OCTManager, password: String, options: CoordinatorOptions?) {
        let keychainManager = KeychainManager()
        // KHANDAQ (task 18, I7; DESIGN-spaces.md 5.1): a profile at level 2 keeps no copy that opens it without the PIN;
        // the password typed is held in memory while it is open.
        if let name = UserDefaultsManager().lastActiveProfile,
           LockLevelTwo.isOn(profilePath: ProfileManager().pathForProfileWithName(name)) {
            LockLevelTwo.hold(Data(password.utf8))
        } else {
            keychainManager.toxPasswordForActiveAccount = password
        }
        // KHANDAQ (audit #11): the profile password is strictly stronger than the 4-digit pin, so a
        // successful password login is proof the owner is here, so drop any running pin lockout, else the
        // owner can be refused for up to an hour with no way out.
        keychainManager.failedPinAttemptsNumber = nil
        keychainManager.pinLockedUntil = nil
        // The password was typed: from now on the profile opens by itself again.
        SessionAutoLogin.isLoggedOutByUser = false

        let leaving = window.snapshotView(afterScreenUpdates: false)
        recreateActiveCoordinator(options: options, manager: manager, skipAuthorizationChallenge: true)
        if let leaving = leaving {
            revealSession(from: leaving)
        }
    }

    /// A successful sign-in opens into Air (E20): the page parts towards the person and fades, and
    /// the session is under it. With reduced motion it only fades. The session's own view is not
    /// moved: the window lays it out.
    func revealSession(from leaving: UIView) {
        leaving.frame = window.bounds
        window.addSubview(leaving)
        let opens = !UIAccessibilityIsReduceMotionEnabled()
        let animator = UIViewPropertyAnimator(duration: KQMotion.duration(KQMotion.reveal), timingParameters: KQMotion.easeOut)
        animator.addAnimations {
            leaving.alpha = 0
            if opens {
                leaving.transform = CGAffineTransform(scaleX: 1.04, y: 1.04)
            }
        }
        animator.addCompletion { _ in
            leaving.removeFromSuperview()
        }
        animator.startAnimation()
    }
}

// MARK: Private
private extension AppCoordinator {
    func showRestartPlaceholder() {
        let storyboard = UIStoryboard(name: "LaunchPlaceholderBoard", bundle: Bundle.main)
        window.rootViewController = storyboard.instantiateViewController(withIdentifier: "LaunchPlaceholderController")
    }

    func teardownActiveRunningCoordinator() {
        toxRestartWorkItem?.cancel()
        toxRestartWorkItem = nil

        if let running = activeCoordinator as? RunningCoordinator {
            running.shutdownForToxRestart()
        }
        activeCoordinator = nil
    }

    func beginToxOptionsRestart() {
        toxRestartWorkItem?.cancel()
        showRestartPlaceholder()
        teardownActiveRunningCoordinator()
        scheduleToxRecreateAttempt()
    }

    func scheduleToxRecreateAttempt() {
        guard pendingToxRestartOptions != nil else {
            return
        }

        let work = DispatchWorkItem { [weak self] in
            self?.performToxRecreateIfReady()
        }
        toxRestartWorkItem = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5, execute: work)
    }

    func performToxRecreateIfReady() {
        guard let options = pendingToxRestartOptions else {
            return
        }
        guard ToxOptionsRestartScheduler.isRestartInProgress else {
            return
        }
        guard UIApplication.shared.applicationState == .active else {
            ToxOptionsRestartScheduler.deferRecreate()
            return
        }

        toxRestartWorkItem = nil

        recreateActiveCoordinator(options: options,
                                   skipAuthorizationChallenge: true,
                                   onToxOptionsRestartComplete: { [weak self] success in
            guard let self = self else {
                ToxOptionsRestartScheduler.restartFailed()
                return
            }

            self.pendingToxRestartOptions = nil

            if success {
                ToxOptionsRestartScheduler.restartCompleted()
            } else {
                ToxOptionsRestartScheduler.restartFailed()
                self.presentToxRestartFailedAlert()
            }
        })
    }

    func recreateActiveCoordinator(options: CoordinatorOptions? = nil,
                                   manager: OCTManager? = nil,
                                   skipAuthorizationChallenge: Bool = false,
                                   onToxOptionsRestartComplete: ((Bool) -> Void)? = nil) {
        // Fresh login passes manager directly and must not depend on keychain (unsigned sim builds fail with errSecMissingEntitlement).
        if let manager = manager {
            activeCoordinator = createRunningCoordinatorWithManager(manager,
                                                                    options: options,
                                                                    skipAuthorizationChallenge: skipAuthorizationChallenge)
            onToxOptionsRestartComplete?(true)
            return
        }

        // KHANDAQ (task 18, I11): an erase begun and not finished is finished before anything reads a profile.
        if manager == nil, LockErase.app.pending {
            LockErase.app.finish()
        }

        // KHANDAQ (task 18, I7; DESIGN-spaces.md 5.6): at level 2 the PIN opens the profile's secret before anything
        // opens the profile; then the start goes on with the secret held in memory.
        if LockLevelTwo.startWaitsForPin(session: LockSession.app(oldPin: LockNoOldPin())) {
            ThemeAppearance.closeProfile()
            takeThemeInForce()
            let start = LevelTwoStartCoordinator(window: window, session: LockSession.app(oldPin: LockNoOldPin())) {
                [weak self] url in
                guard let self = self else {
                    return
                }
                if let url = url {
                    self.pendingInboxURL = url
                }
                self.recreateActiveCoordinator(options: options, skipAuthorizationChallenge: true,
                                               onToxOptionsRestartComplete: onToxOptionsRestartComplete)
            }
            // KHANDAQ (task 18, I9): the second space's PIN at that start opens the second space.
            start.onSecond = { [weak self] slot, secret in
                self?.openSecondSpace(slot, secret: secret)
            }
            // KHANDAQ (task 18, I11): Erase everything at the start: the rest goes, and the app starts with no profile.
            start.onErased = { [weak self] in
                guard let self = self else {
                    return
                }
                self.activeCoordinator = nil
                LockErase.app.finish()
                self.recreateActiveCoordinator(options: options, onToxOptionsRestartComplete: onToxOptionsRestartComplete)
            }
            start.startWithOptions(options)
            activeCoordinator = start
            return
        }

        // Restore the last active Tox profile from Documents/saves + keychain password.
        if SessionAutoLogin.canAttemptAutoLogin() {
            let password = SessionAutoLogin.passwordForAutoLogin() ?? ""
            let successBlock: (OCTManager) -> Void = { [weak self] manager -> Void in
                guard let self = self else {
                    onToxOptionsRestartComplete?(false)
                    return
                }
                // KHANDAQ (#15): seed the Tox self-name from the profile name on auto-login too
                // (mirrors the manual-login heal), so existing profiles with an empty self-name stop
                // publishing "Khandaq" as their NGC peer name / showing "(null)" in invites.
                // KHANDAQ (names, docs/NAMES.md §3.4): cleaned, and only when that leaves a valid name.
                if (manager.user.userName() ?? "").isEmpty, // names: raw (only whether there is one)
                   let profileName = OwnNameCheck.implicitName(fromProfile: UserDefaultsManager().lastActiveProfile) {
                    _ = try? manager.user.setUserName(profileName)
                }
                self.activeCoordinator = self.createRunningCoordinatorWithManager(manager,
                                                                                  options: options,
                                                                                  skipAuthorizationChallenge: skipAuthorizationChallenge)
                onToxOptionsRestartComplete?(true)
            }

            let deleteActiveAccountAndRetry: () -> Void = { [weak self] in
                    guard let self = self else {
                        onToxOptionsRestartComplete?(false)
                        return
                    }
                    KeychainManager().deleteActiveAccountData()
                    self.recreateActiveCoordinator(options: options,
                                                   manager: manager,
                                                   skipAuthorizationChallenge: skipAuthorizationChallenge,
                                                   onToxOptionsRestartComplete: onToxOptionsRestartComplete)
                }

                guard let profileName = UserDefaultsManager().lastActiveProfile else {
                    if onToxOptionsRestartComplete != nil {
                        onToxOptionsRestartComplete?(false)
                    } else {
                        deleteActiveAccountAndRetry()
                    }
                    return
                }

                let path = ProfileManager().pathForProfileWithName(profileName)

                guard let configuration = OCTManagerConfiguration.configurationWithBaseDirectory(path) else {
                    if onToxOptionsRestartComplete != nil {
                        onToxOptionsRestartComplete?(false)
                    } else {
                        deleteActiveAccountAndRetry()
                    }
                    return
                }

                ToxFactory.createToxWithConfiguration(configuration,
                                                      encryptPassword: password,
                                                      successBlock: successBlock,
                                                      failureBlock: { [weak self] error in
                    log("Cannot create tox with configuration \(configuration)")
                    if let onToxOptionsRestartComplete = onToxOptionsRestartComplete {
                        onToxOptionsRestartComplete(false)
                    } else {
                        self?.activeCoordinator = self?.createLoginCoordinator(options)
                        // KHANDAQ (docs/KEEP-HISTORY.md, D1): a database a newer version wrote says so at once, over
                        // the sign-in page.
                        if AirKeepNewerController.isNewerDatabase(error) {
                            self?.presentKeepNewer()
                        }
                    }
                })
        }
        else {
            activeCoordinator = createLoginCoordinator(options)
            onToxOptionsRestartComplete?(true)
        }
    }

    func presentToxRestartFailedAlert() {
        DispatchQueue.main.async { [weak self] in
            guard let root = self?.window.rootViewController else {
                return
            }
            let alert = UIAlertController(
                title: String(localized: "settings_udp_restart_title"),
                message: String(localized: "settings_udp_restart_failed_message"),
                preferredStyle: .alert
            )
            alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .default) { _ in
                self?.recreateActiveCoordinator(skipAuthorizationChallenge: true)
            })
            root.present(alert, animated: true, completion: nil)
        }
    }

    func createRunningCoordinatorWithManager(_ manager: OCTManager,
                                             options: CoordinatorOptions?,
                                             skipAuthorizationChallenge: Bool) -> RunningCoordinator {
        // Both manual login and auto-login end up here.
        KhandaqBranding.clearLegacyDefaultStatus(of: manager.user)
        // KHANDAQ (task 16): the profile's own theme, before its first screen is made.
        // KHANDAQ (task 16, stage 3, part 3): and its folder, which holds its photos.
        let profileFolder = (manager.configuration().fileStorage.pathForToxSaveFile as NSString).deletingLastPathComponent
        ThemeAppearance.openProfile(manager.objects, profileFolder: profileFolder)
        takeThemeInForce()

        let coordinator = RunningCoordinator(theme: theme,
                                             window: window,
                                             toxManager: manager,
                                             skipAuthorizationChallenge: skipAuthorizationChallenge)
        coordinator.delegate = self
        coordinator.startWithOptions(options)

        return coordinator
    }

    func createLoginCoordinator(_ options: CoordinatorOptions?) -> LoginCoordinator {
        // KHANDAQ (task 16): the sign-in follows the system, whatever the profile that closed chose.
        ThemeAppearance.closeProfile()
        takeThemeInForce()
        let coordinator = LoginCoordinator(theme: theme, window: window)
        coordinator.delegate = self
        coordinator.startWithOptions(options)

        return coordinator
    }
}
