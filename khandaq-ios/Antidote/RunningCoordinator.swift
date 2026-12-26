// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

protocol RunningCoordinatorDelegate: class {
    func runningCoordinatorDidLogout(_ coordinator: RunningCoordinator, importToxProfileFromURL: URL?)
    func runningCoordinatorDeleteProfile(_ coordinator: RunningCoordinator)
    func runningCoordinatorRecreateCoordinatorsStack(_ coordinator: RunningCoordinator, options: CoordinatorOptions)
    /// KHANDAQ (task 18, I11): Erase everything was held at the lock; the lock is gone, the rest goes now.
    func runningCoordinatorEraseEverything(_ coordinator: RunningCoordinator)
    /// KHANDAQ (task 18, I9; DESIGN-spaces.md 3.3): the second space's PIN opened its slot: the switch.
    func runningCoordinator(_ coordinator: RunningCoordinator, openSecond slot: LockVault.Slot, secret: Data)
    /// KHANDAQ (task 18, I9): the open second space locked, or was deleted (`deleted`): it closes, the main space
    /// starts again, locked.
    func runningCoordinatorCloseSecond(_ coordinator: RunningCoordinator, deleted: Bool)
}

class RunningCoordinator {
    weak var delegate: RunningCoordinatorDelegate?

    fileprivate var theme: Theme
    fileprivate let window: UIWindow

    fileprivate var toxManager: OCTManager!
    fileprivate var options: CoordinatorOptions?

    var activeSessionCoordinator: ActiveSessionCoordinator?
    /// The lock of this session; a test gives it a vault of its own.
    let pinAuthorizationCoordinator: PinAuthorizationCoordinator

    init(theme: Theme, window: UIWindow, toxManager: OCTManager, skipAuthorizationChallenge: Bool) {
        self.theme = theme
        self.window = window
        self.toxManager = toxManager
        // KHANDAQ (task 19 B): the marks of the chat list read from the profile once, for the list and the chats.
        _ = ChatBadgeBook.of(toxManager.objects)
        // KHANDAQ (C04, 22.12.2026): the emoji panels keep the recents of this profile, in its own database.
        EmojiRecents.open(toxManager.objects)
        self.pinAuthorizationCoordinator = PinAuthorizationCoordinator(submanagerObjects: toxManager.objects,
                                                                       lockOnStartup: !skipAuthorizationChallenge)

        pinAuthorizationCoordinator.delegate = self
        // KHANDAQ (task 18, I11): Erase everything held in Settings > Privacy > Lock; the lock is gone already.
        NotificationCenter.default.addObserver(forName: .khandaqEraseEverything, object: nil, queue: .main) {
            [weak self] _ in
            guard let self = self else {
                return
            }
            self.delegate?.runningCoordinatorEraseEverything(self)
        }
        // KHANDAQ (task 18, I9; DESIGN-spaces.md 13.3): Delete this space, from the second space's Lock screen; its
        // slots are gone already.
        NotificationCenter.default.addObserver(forName: .khandaqDeleteSecondSpace, object: nil, queue: .main) {
            [weak self] _ in
            guard let self = self, OpenSpace.current != nil else {
                return
            }
            self.delegate?.runningCoordinatorCloseSecond(self, deleted: true)
        }
    }
}

extension RunningCoordinator: TopCoordinatorProtocol {
    func startWithOptions(_ options: CoordinatorOptions?) {
        self.options = options

        activeSessionCoordinator = ActiveSessionCoordinator(theme: theme, window: window, toxManager: toxManager)
        activeSessionCoordinator?.delegate = self
        activeSessionCoordinator?.startWithOptions(options)

        pinAuthorizationCoordinator.startWithOptions(nil)
    }

    func handleLocalNotification(_ notification: UILocalNotification) {
        activeSessionCoordinator?.handleLocalNotification(notification)
    }

    func handleNotificationUserInfo(_ userInfo: [AnyHashable: Any]) {
        activeSessionCoordinator?.handleNotificationUserInfo(userInfo)
    }

    func handleInboxURL(_ url: URL) {
        activeSessionCoordinator?.handleInboxURL(url)
    }

    func processPendingShareIfNeeded() {
        activeSessionCoordinator?.processPendingShareIfNeeded()
    }
}

extension RunningCoordinator: ActiveSessionCoordinatorDelegate {
    func activeSessionCoordinatorDidLogout(_ coordinator: ActiveSessionCoordinator, importToxProfileFromURL url: URL?) {
        logoutUser(importToxProfileFromURL: url)
    }

    func activeSessionCoordinatorDeleteProfile(_ coordinator: ActiveSessionCoordinator) {
        // KHANDAQ (QA live, F11): the groups whose leave still waits for the notice's resends are left first.
        toxManager?.groups.leavePendingGroupsNow()
        // KHANDAQ (task 19 B): the marks of the chat list let go of the profile's Realm before it goes.
        ChatBadgeBook.forget()
        // KHANDAQ (task 48): and the search of the list lets go of its own.
        GlobalChatSearch.cancelSearch()
        delegate?.runningCoordinatorDeleteProfile(self)
    }

    func activeSessionCoordinatorRecreateCoordinatorsStack(_ coordinator: ActiveSessionCoordinator, options: CoordinatorOptions) {
        delegate?.runningCoordinatorRecreateCoordinatorsStack(self, options: options)
    }

    func activeSessionCoordinatorDidStartCall(_ coordinator: ActiveSessionCoordinator) {
        pinAuthorizationCoordinator.preventFromLocking = true
    }

    func activeSessionCoordinatorDidFinishCall(_ coordinator: ActiveSessionCoordinator) {
        pinAuthorizationCoordinator.preventFromLocking = false
    }
}

extension RunningCoordinator: PinAuthorizationCoordinatorDelegate {
    func pinAuthorizationCoordinatorDidLogout(_ coordinator: PinAuthorizationCoordinator) {
        logoutUser()
    }

    func pinAuthorizationCoordinatorEraseEverything(_ coordinator: PinAuthorizationCoordinator) {
        delegate?.runningCoordinatorEraseEverything(self)
    }

    func pinAuthorizationCoordinator(_ coordinator: PinAuthorizationCoordinator, openSecond slot: LockVault.Slot,
                                     secret: Data) {
        delegate?.runningCoordinator(self, openSecond: slot, secret: secret)
    }

    func pinAuthorizationCoordinatorCloseSecond(_ coordinator: PinAuthorizationCoordinator) {
        delegate?.runningCoordinatorCloseSecond(self, deleted: false)
    }
}

extension RunningCoordinator {
    /// KHANDAQ (task 18, I9): the lock of this session goes, before a switch of spaces tears the session down.
    func leaveLock() {
        pinAuthorizationCoordinator.leave()
    }

    func shutdownForToxRestart() {
        // KHANDAQ (DESIGN-spaces.md 7.1): the lock's window goes with the session; a lock up is owed to the next one.
        pinAuthorizationCoordinator.goWithSession()
        KhandaqPushManager.shared.unbind()
        let session = activeSessionCoordinator
        activeSessionCoordinator = nil
        session?.shutdownForToxRestart()
        ChatBadgeBook.forget()
        GlobalChatSearch.cancelSearch()
        toxManager = nil
    }

    /// Rebuilds the logged-in UI shell with a new theme while keeping the same Tox session.
    func reloadTheme(_ newTheme: Theme) {
        guard let manager = toxManager else {
            return
        }

        theme = newTheme
        let preservedOptions = options ?? [:]
        var reloadOptions = preservedOptions
        reloadOptions["ThemeReloadOnly"] = true
        // KHANDAQ (#98): preserve the tab the user is currently on across the theme rebuild.
        if let tabIndex = activeSessionCoordinator?.currentTabIndex {
            reloadOptions["SelectedTabIndex"] = tabIndex
        }
        // KHANDAQ (redesign v2, the tabs): and the chat open in Chats.
        if let chat = activeSessionCoordinator?.openChatIdentifier {
            reloadOptions["OpenChat"] = chat
        }

        let oldSession = activeSessionCoordinator

        let newSession = ActiveSessionCoordinator(theme: newTheme, window: window, toxManager: manager)
        newSession.delegate = self
        activeSessionCoordinator = newSession
        newSession.startWithOptions(reloadOptions)

        oldSession?.shutdownForThemeReload()

        window.rootViewController?.view.setNeedsLayout()
        window.rootViewController?.view.layoutIfNeeded()
    }
}

private extension RunningCoordinator {
    func logoutUser(importToxProfileFromURL url: URL? = nil) {
        // KHANDAQ (task 18, I7): the secret of a profile at level 2 leaves memory with the profile.
        LockLevelTwo.drop()
        // KHANDAQ (#11 Fix B): a plain logout must NOT wipe the keychain password: wiping it broke
        // auto-login for the encrypted profile and dropped the user into the create/import onboarding
        // even though the profile still exists. Keeping it lets AppCoordinator auto-login back into the
        // same profile after a PIN lockout; Log out on "You" sets SessionAutoLogin.isLoggedOutByUser
        // first, so that one opens the login form instead (E17). Import-on-logout still wipes so it can
        // go through the login flow.
        // KHANDAQ (task 18, S2): the stored password is the main space's: an import never starts in the second space.
        if url != nil && OpenSpace.offersProfileActions {
            KeychainManager().deleteActiveAccountData()
        }

        // KHANDAQ (QA live, F11): a logout (also the way to another profile) leaves the groups whose leave still
        // waits for the notice's resends and saves the profile without them.
        toxManager?.groups.leavePendingGroupsNow()
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): and the maps of wholes that wait end as at their 60 s.
        toxManager?.groups.endGroupWholeMapsNow()
        ChatBadgeBook.forget()
        GlobalChatSearch.cancelSearch()
        delegate?.runningCoordinatorDidLogout(self, importToxProfileFromURL: url)
    }
}
