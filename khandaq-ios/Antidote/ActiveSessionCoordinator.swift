// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

protocol ActiveSessionCoordinatorDelegate: class {
    func activeSessionCoordinatorDidLogout(_ coordinator: ActiveSessionCoordinator, importToxProfileFromURL: URL?)
    func activeSessionCoordinatorDeleteProfile(_ coordinator: ActiveSessionCoordinator)
    func activeSessionCoordinatorRecreateCoordinatorsStack(_ coordinator: ActiveSessionCoordinator, options: CoordinatorOptions)
    func activeSessionCoordinatorDidStartCall(_ coordinator: ActiveSessionCoordinator)
    func activeSessionCoordinatorDidFinishCall(_ coordinator: ActiveSessionCoordinator)
}

private struct Options {
    static let ToShowKey = "ToShowKey"
    static let StoredOptions = "StoredOptions"
    static let ThemeReloadOnlyKey = "ThemeReloadOnly"
    static let SelectedTabIndexKey = "SelectedTabIndex"
    /// KHANDAQ (redesign v2, the tabs): the chat open in the stack of Chats, brought back after a rebuild.
    static let OpenChatKey = "OpenChat"

    enum Coordinator {
        case none
        case settings
    }
}

private struct IpadObjects {
    let splitController: UISplitViewController

    let primaryController: PrimaryIpadController
    let chatsCoordinator: ChatsTabCoordinator

    let keyboardObserver = KeyboardObserver()
}

private struct IphoneObjects {
    /// The screen the phone shows above the Air screen. The raw values are the old tab indexes, so a
    /// theme reload keeps bringing the person back to the same place (RunningCoordinator stores the
    /// value as SelectedTabIndex).
    enum Screen: Int {
        case air = 1
        case settings = 2
        case profile = 3
        /// Settings > Appearance, where the theme changes (E18); the language changes on Settings itself.
        case appearance = 4
        /// KHANDAQ (task 16, stage 2b, part 3): Settings > Appearance > Your colours, whose Apply makes the app again.
        case yourColours = 5
        /// KHANDAQ (task 16, stage 3): Settings > Appearance > Chat wallpaper, whose Apply makes the app again.
        case chatWallpaper = 6
        /// KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1): Settings > Chats, whose Text formatting and Colored names
        /// in groups make the app again.
        case chats = 7
        /// KHANDAQ (redesign v2, the tabs): the tab of Contacts, and of Calls, in front.
        case contacts = 8
        case calls = 9
    }

    let chatsCoordinator: ChatsTabCoordinator

    /// The stack of the tab Chats: the Air screen at its root, a chat, My profile and New contact pushed above it.
    let navigationController: UINavigationController
    /// KHANDAQ (redesign v2, COORDINATION 13a): the tabs, the root of the window; Settings is a stack of its own.
    let tabs: AirTabsController
    let settingsNavigation: UINavigationController

    /// The stack of Chats in front, as a chat, a request or a new contact opens.
    @discardableResult
    func chatsInFront() -> UINavigationController {
        tabs.bringToFront(.chats)
        return navigationController
    }

    /// The screens of the tab in front, the root first.
    private var screensInFront: [UIViewController] {
        let inFront = tabs.selectedViewController as? UINavigationController
        return inFront?.viewControllers ?? navigationController.viewControllers
    }

    /// The chat open in the stack of Chats, whichever tab is in front.
    var openChat: OCTChat? {
        for controller in navigationController.viewControllers.reversed() {
            if let group = controller as? ChatGroupController {
                return group.chat
            }
            if let person = controller as? ChatPrivateController {
                return person.chat
            }
        }
        return nil
    }

    var currentScreen: Screen {
        for controller in screensInFront.reversed() {
            if controller is AirYourColoursController {
                return .yourColours
            }
            if controller is AirChatWallpaperController {
                return .chatWallpaper
            }
            if controller is AirAppearanceController {
                return .appearance
            }
            if controller is AirChatsController {
                return .chats
            }
            if controller is SettingsMainController {
                return .settings
            }
            if controller is ProfileMainController {
                return .profile
            }
        }
        switch tabs.chosenTab {
            case .contacts?:
                return .contacts
            case .calls?:
                return .calls
            default:
                return .air
        }
    }
}

class ActiveSessionCoordinator: NSObject {
    /// An option of `startWithOptions`: the session starts with the command line focused. First launch
    /// ends with it ("Add the first person", stage 4, E19).
    static let focusCommandLineKey = "FocusCommandLine"

    weak var delegate: ActiveSessionCoordinatorDelegate?

    fileprivate let theme: Theme
    fileprivate let window: UIWindow

    // Tox manager is stored here
    var toxManager: OCTManager!

    fileprivate let friendsCoordinator: FriendsTabCoordinator
    fileprivate let settingsCoordinator: SettingsTabCoordinator
    fileprivate let profileCoordinator: ProfileTabCoordinator

    fileprivate let notificationCoordinator: NotificationCoordinator
    fileprivate let automationCoordinator: AutomationCoordinator
    var callCoordinator: CallCoordinator!

    /**
        One of following properties will be non-empty, depending on running device.
     */
    fileprivate var iPhone: IphoneObjects!
    fileprivate var iPad: IpadObjects!

    /// KHANDAQ (#98): the phone screen to bring back after a theme reload (nil on iPad).
    var currentTabIndex: Int? {
        guard case .iPhone = InterfaceIdiom.current(), let iPhone = iPhone else { return nil }
        return iPhone.currentScreen.rawValue
    }

    /// KHANDAQ (redesign v2, the tabs): the identifier of the chat open in the stack of Chats, for a rebuild to bring
    /// it back (nil on iPad).
    var openChatIdentifier: String? {
        guard case .iPhone = InterfaceIdiom.current(), let iPhone = iPhone else { return nil }
        return iPhone.openChat?.uniqueIdentifier
    }

    /// The phone's stack of Chats, created before the coordinators that push onto it.
    fileprivate let phoneNavigationController: UINavigationController?
    /// KHANDAQ (redesign v2, the tabs): the phone's stack of Settings, a tab of its own.
    fileprivate let settingsNavigationController: UINavigationController?
    /// "You" growing out of the "you" block (E17); the stack's delegate, which holds it weakly.
    fileprivate let youTransition = AirYouTransition()

    fileprivate var isPresentingSharePicker = false
    fileprivate var pendingSharePayload: ShareInboxPayload?

    fileprivate let networkReachabilityMonitor = ToxNetworkReachabilityMonitor()
    fileprivate var qualityObserver: NSObjectProtocol?
    // KHANDAQ (#iOS connect-pill): the connecting pill clears via the connectionStatusUpdate delegate,
    // which fires only on a TRANSITION. A fast cold connect (fresh live DHT nodes) can flip 0 to UDP before
    // the delegate is observing, so the transition is lost and the pill hangs even though tox is online.
    // This one-shot reconcile timer polls the LIVE status for the first seconds and clears the pill if we
    // never saw the connected transition. `didReportConnectedPill` makes it idempotent (no green re-flash).
    fileprivate var connectPillReconcileTimer: Timer?
    fileprivate var didReportConnectedPill = false
    fileprivate var blockGuard: AirBlockGuard?
    fileprivate var outgoingInviteSender: AirOutgoingInviteSender?
    fileprivate var communityFileKeeper: KhandaqCommunityFileKeeper?
    fileprivate var offlineWatchdog: OfflineReconnectWatchdog?

    init(theme: Theme, window: UIWindow, toxManager: OCTManager) {
        self.theme = theme
        self.window = window
        self.toxManager = toxManager
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6 and 12.9): what this profile chose of who sees it online, and
        // when it was last restored, before any screen shows somebody's presence. Each session sets it as it starts: the
        // one before may go only after this one came.
        OnlineSeenNow.update(from: toxManager.user)

        // KHANDAQ (redesign v2, the tabs): the phone's tabs Chats and Settings are stacks of their own; New contact and
        // My profile push onto the stack of Chats, the Air screen at its root.
        let phoneNavigation: UINavigationController?
        let settingsNavigation: UINavigationController?
        switch InterfaceIdiom.current() {
            case .iPhone:
                phoneNavigation = KhandaqNavigationController(navigationBarClass: nil, toolbarClass: nil)
                settingsNavigation = KhandaqNavigationController(navigationBarClass: nil, toolbarClass: nil)
            case .iPad:
                phoneNavigation = nil
                settingsNavigation = nil
        }
        self.phoneNavigationController = phoneNavigation
        self.settingsNavigationController = settingsNavigation

        self.friendsCoordinator = FriendsTabCoordinator(theme: theme, toxManager: toxManager, navigationController: phoneNavigation)
        self.settingsCoordinator = SettingsTabCoordinator(theme: theme, submanagerObjects: toxManager.objects, toxManager: toxManager, navigationController: settingsNavigation)
        self.profileCoordinator = ProfileTabCoordinator(theme: theme, toxManager: toxManager, navigationController: phoneNavigation)
        self.notificationCoordinator = NotificationCoordinator(theme: theme, submanagerObjects: toxManager.objects)
        self.automationCoordinator = AutomationCoordinator(submanagerObjects: toxManager.objects,
                                                           submanagerFiles: toxManager.files,
                                                           submanagerGroups: toxManager.groups,
                                                           submanagerChats: toxManager.chats)

        super.init()

        settingsCoordinator.sessionCoordinator = self
        phoneNavigationController?.delegate = youTransition

        QaCommandHandler.consumePendingCommands(coordinator: self)
        QaCommandHandler.schedulePendingCommandRetry(coordinator: self)

        // order matters
        createDeviceSpecificObjects()
        createCallCoordinator()

        toxManager.user.delegate = self
        // KHANDAQ (GRP-16): the rules that place a row of a group ask the groups of the session whether the author of a
        // row of the history is proved here, before the news of the groups comes.
        ForumTopicPlacer.shared.groups = toxManager.groups
        toxManager.groups.delegate = self

        toxManager.objects.setGroupShowSystemMessages(UserDefaultsManager().groupShowSystemMessages)
        // KHANDAQ (ideas 1): before any friend connects, so a receipt kept from before the switch went
        // off (in this profile or another) does not leave.
        toxManager.chats.setSendsSeenReceipts(UserDefaultsManager().sendReadReceipts)
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): a text longer than one Tox message goes to a friend who does not put
        // chunks together in parts of one Tox message each, cut as before at a line break or a space, the header of a
        // reply or a forward whole on the first.
        toxManager.chats.partsOfLongText = { AirComposeLimit.parts(ofMessage: $0) }

        // KHANDAQ: ensure the local-only "Saved Messages" chat exists so it's always reachable.
        _ = toxManager.objects.getOrCreateSavedMessagesChat()

        // KHANDAQ (redesign stage 2): the marks of the conversation (mute, verification, refused messages, blocked keys)
        // are kept next to the profile, outside Realm, and never leave the device (AirLocalStore). Task 19A: no hours a
        // contact is seen online are recorded any more.
        // KHANDAQ (task 18, I8): the folder of the profile open, the second space's too, from its own configuration.
        if let open = OpenSpace.current {
            AirLocalStore.shared.attach(directory: open.folder, spaceSealing: AirSpaceSealing(key: open.localKey))
        } else if let profile = UserDefaultsManager().lastActiveProfile {
            AirLocalStore.shared.attach(directory: URL(fileURLWithPath: ProfileManager().pathForProfileWithName(profile), isDirectory: true))
        }
        // KHANDAQ (redesign stage 3): requests from a blocked key are dropped as they land.
        let guardian = AirBlockGuard(submanagerObjects: toxManager.objects, submanagerFriends: toxManager.friends)
        guardian.start()
        blockGuard = guardian
        // KHANDAQ (0.2.60): our invitations kept for contacts who were offline go once they are online. The demo
        // world of the UI tests invites nobody.
        if !(toxManager is OCTManagerMock) {
            let sender = AirOutgoingInviteSender(submanagerObjects: toxManager.objects, submanagerGroups: toxManager.groups)
            sender.start()
            outgoingInviteSender = sender
        }
        // KHANDAQ (0.2.57, SPEC-community item 6): the room of the files that wait in Khandaq Community.
        let keeper = KhandaqCommunityFileKeeper(submanagerObjects: toxManager.objects, submanagerGroups: toxManager.groups)
        keeper.start()
        communityFileKeeper = keeper

        friendsCoordinator.delegate = self
        settingsCoordinator.delegate = self
        profileCoordinator.delegate = self
        notificationCoordinator.delegate = self

        NotificationCenter.default.addObserver(
            self,
            selector: #selector(ActiveSessionCoordinator.networkRebootstrapCompleted),
            name: NSNotification.Name("kOCTNetworkRebootstrapCompletedNotification"),
            object: nil)

        NotificationCenter.default.addObserver(self, selector: #selector(ActiveSessionCoordinator.applicationWillTerminate), name: NSNotification.Name.UIApplicationWillTerminate, object: nil)
        // KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): a member we asked in a group accepted.
        NotificationCenter.default.addObserver(self, selector: #selector(ActiveSessionCoordinator.groupContactAdded(_:)), name: .octGroupContactAdded, object: nil)
        // KHANDAQ (29.11.2026, inbox #70, DESIGN-group-invite-members.md): a contact told which member of a group they are.
        NotificationCenter.default.addObserver(self, selector: #selector(ActiveSessionCoordinator.groupInviteMember(_:)), name: .octGroupInviteMember, object: nil)
        // KHANDAQ (task 14, docs/LARGE-FILES.md section 8): an earlier Android refused a file of ours for its size.
        NotificationCenter.default.addObserver(self,
                                               selector: #selector(ActiveSessionCoordinator.fileOverTheirLimit(_:)),
                                               name: .octFileOverTheirLimit, object: nil)
        notificationCoordinator.groupSelfIdentity = { [weak self] chat in
            guard let groups = self?.toxManager?.groups, !chat.isInvalidated else {
                return (nil, nil)
            }
            let members = AirGroupMembers.load(chat: chat, submanagerGroups: groups)
            let name = members.first(where: { $0.isSelf })?.name
            return (AirGroupMembers.selfKey(in: members), name)
        }
        // KHANDAQ (GRP-08, docs/DESIGN-group-mentions-hidden.md section 1): the keys we had in a group before a rejoin.
        notificationCoordinator.groupEarlierSelfKeys = { [weak self] chat in
            guard let groups = self?.toxManager?.groups, !chat.isInvalidated else {
                return []
            }
            return groups.groupEarlierSelfPublicKeys(for: chat)
        }
        notificationCoordinator.groupPrivateUnread = { [weak self] chat in
            guard let groups = self?.toxManager?.groups, !chat.isInvalidated else {
                return 0
            }
            return AirHiddenMembers.privateUnread(in: chat, groups: groups, objects: self?.toxManager?.objects)
        }
        notificationCoordinator.groupContactOffer = { [weak self] request in
            return self?.toxManager?.friends.groupContactOffer(for: request)
        }
        notificationCoordinator.groupContactRequesterName = { [weak self] offer in
            return AirGroupContactOffer.requesterName(of: offer,
                                                      submanagerGroups: self?.toxManager?.groups,
                                                      submanagerObjects: self?.toxManager?.objects)
        }
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): a text a map of a whole took notifies when the whole is
        // made or the map ends, not as it comes.
        notificationCoordinator.groupWholeHolds = { [weak self] message in
            return self?.toxManager?.groups.groupWholeHolds(message) ?? false
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 61 to 65): a message of a group with topics notifies in its
        // place, titled by the topics the groups hold.
        notificationCoordinator.submanagerGroups = toxManager.groups

        MessageDeliveryWatchdog.shared.bind(toxManager: toxManager)
        MessageDeliveryWatchdog.shared.start()
        registerForReconnectBackoff()
        let watchdog = OfflineReconnectWatchdog(isOnline: { [weak self] in
            guard let manager = self?.toxManager else {
                return true
            }
            return manager.user.connectionStatus != .none
        }, isReachable: { [weak self] in
            return self?.networkReachabilityMonitor.isReachable ?? false
        }, restricted: .shared)
        watchdog.start()
        offlineWatchdog = watchdog
        // KHANDAQ (RU wave 1, C5): the watchdog feeds the restricted-network mode, every bootstrap pass asks it how it
        // goes (on the tox queue), and the line under the name and the Network screen say when it comes and goes.
        // KHANDAQ (task 10, power P8): offline, the one backoff of the passes lets them through first.
        BootstrapPassBackoff.shared.noteOnline(toxManager.user.connectionStatus != .none)
        toxManager.bootstrap.passPace = { connectedRelays in
            return BootstrapPassBackoff.shared.pace {
                RestrictedNetworkMode.shared.pace(connectedRelays: connectedRelays)
            }
        }
        // KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 54): the person's own nodes, first in every pass from the
        // first one on; under Only my nodes the passes take them alone (OCTManagerConfiguration ownNodesOnly).
        OwnNodesStore.app.load().hand(to: toxManager.bootstrap)
        NotificationCenter.default.addObserver(self,
                                               selector: #selector(ActiveSessionCoordinator.restrictedNetworkModeChanged),
                                               name: RestrictedNetworkMode.didChange,
                                               object: RestrictedNetworkMode.shared)
        // KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): the first packet of a contact after a return,
        // or the drop of their link, ends what reads connecting of them.
        NotificationCenter.default.addObserver(self,
                                               selector: #selector(ActiveSessionCoordinator.friendAfterReturn(_:)),
                                               name: NSNotification.Name.octToxFriendAfterReturn,
                                               object: nil)

        // Surface connection-quality changes so the user can watch their link stability: yellow nag while
        // weak, a one-shot green "stable" when it recovers.
        qualityObserver = NotificationCenter.default.addObserver(
            forName: .connectionQualityDidChange, object: nil, queue: .main) { [weak self] note in
            self?.handleConnectionQualityChange(note)
        }
    }

    deinit {
        blockGuard?.stop()
        outgoingInviteSender?.stop()
        communityFileKeeper?.stop()
        offlineWatchdog?.stop()
        MessageDeliveryWatchdog.shared.stop()
        NotificationCenter.default.removeObserver(self, name: .khandaqManualReconnectRequested, object: nil)
        networkReachabilityMonitor.stop()
        connectPillReconcileTimer?.invalidate()
        if let qualityObserver = qualityObserver {
            NotificationCenter.default.removeObserver(qualityObserver)
        }
        NotificationCenter.default.removeObserver(self)
    }

    fileprivate func handleConnectionQualityChange(_ note: Notification) {
        guard let newRaw = note.userInfo?["level"] as? String,
              let new = ConnectionQualityLevel(rawValue: newRaw) else {
            return
        }
        let old = (note.userInfo?["old"] as? String).flatMap(ConnectionQualityLevel.init)

        switch new {
            case .weak, .medium:
                // Show the yellow warning. KHANDAQ (task 10, power P3): it was also repeated every 30 s while the
                // link stayed weak, which it always did after a rebootstrap, and setConnectionState draws nothing.
                notificationCoordinator.setConnectionState(.degraded, animated: true)

            case .strong:
                // Only announce recovery if we were actually degraded/offline before.
                if let old = old, old != .strong {
                    notificationCoordinator.setConnectionState(.stable, animated: true)
                }

            case .offline:
                // Red offline pill is driven by the tox connection-status path.
                break
        }
    }

    /// KHANDAQ (0.2.57, SPEC-community part B): Khandaq Community, joined once per profile by itself while
    /// the node is online, and tried again at every start and connection until the group is here. The demo
    /// world of the UI tests joins nothing. KHANDAQ (0.2.60): the sound an earlier join turned off is on again.
    /// KHANDAQ (ideas 1): neither does a UI test of the real messenger (UI_TESTING_REAL): its first launch
    /// makes a real profile on a simulator with a network, which would otherwise join the real Community.
    fileprivate func joinCommunityIfDue() {
        guard !(toxManager is OCTManagerMock), !ProcessInfo.processInfo.arguments.contains("UI_TESTING_REAL") else {
            return
        }
        // KHANDAQ (task 18, I9; DESIGN-spaces.md 8): the second space joins no public group by itself: its ID beside the
        // main space's in Khandaq Community, from the same address, would tie the two together. The person may join by
        // hand.
        guard OpenSpace.current == nil else {
            return
        }
        KhandaqCommunity.restoreSoundIfDue(manager: toxManager)
        KhandaqCommunity.autoJoinIfDue(manager: toxManager)
    }

    // KHANDAQ (#iOS connect-pill): poll the live tox status about once a second for the first ~12s after launch. If we
    // reach online but never got the connected transition (it flipped before the delegate observed it),
    // clear the pill here. Idempotent via didReportConnectedPill; self-cancels once online or on timeout.
    fileprivate func startConnectPillReconcile() {
        connectPillReconcileTimer?.invalidate()
        var ticks = 0
        connectPillReconcileTimer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] timer in
            guard let self = self else {
                timer.invalidate()
                return
            }
            ticks += 1
            let online = self.toxManager.user.connectionStatus != .none
            if online && !self.didReportConnectedPill {
                self.didReportConnectedPill = true
                SelfConnectionTracker.update(isOnline: true)
                BootstrapPassBackoff.shared.noteOnline(true)
                self.notificationCoordinator.setConnectionState(.connected, animated: true)
                self.updatePhoneNetworkState()
                // The connection the delegate did not tell of is a connection for the Community too.
                self.joinCommunityIfDue()
            }
            if self.didReportConnectedPill || ticks >= 40 {
                timer.invalidate()
                self.connectPillReconcileTimer = nil
            }
        }
    }

    fileprivate func handleNetworkPathChange() {
        // KHANDAQ (task 10, power P8): another network, the passes start over.
        BootstrapPassBackoff.shared.restart()
        updatePhoneNetworkState()
        NetworkDiagnosticsLog.log("network_path_change", detail: "reachability")
        ConnectionQualityMonitor.shared.onBootstrapStarted()
        ReconnectBackoffCoordinator.shared.scheduleReconnect(reason: .networkChange, urgent: true)
        toxManager.chats.broadcastOwnPushURLToConnectedFriends()
        offlineWatchdog?.poke()
    }

    fileprivate func startNetworkMonitoringAndPushBinding() {
        KhandaqPushManager.shared.bind(toxManager: toxManager)

        // KHANDAQ (0.2.57): the band of no network hears the system's network both ways (SPEC-network part 2).
        networkReachabilityMonitor.start(onReachabilityChange: { [weak self] usable in
            AirNetworkNotice.shared.networkChanged(available: usable)
            // KHANDAQ (task 10, power P8): with no network there is no pass; its return starts the passes over.
            BootstrapPassBackoff.shared.noteNetwork(usable)
            // KHANDAQ (task 10, power P3): the offline watchdog looks when the network comes or goes.
            self?.offlineWatchdog?.poke()
        }) { [weak self] in
            self?.handleNetworkPathChange()
        }
    }

    #if DEBUG
    /// QA only (khandaq://qa/net_notice): feeds the reachability monitor "no network", or gives it the
    /// system's own state back, so the band of no network shows on a simulator.
    func qaFeedNetwork(noNetwork: Bool) {
        networkReachabilityMonitor.qaFeed(noNetwork: noNetwork)
    }
    #endif

    @objc func networkRebootstrapCompleted() {
        let connected = toxManager.user.connectionStatus != .none
        ConnectionQualityMonitor.shared.onBootstrapFinished(connected: connected)
        NetworkDiagnosticsLog.log("rebootstrap_completed", detail: "connected=\(connected)")
        if connected {
            ReconnectBackoffCoordinator.shared.onConnectionRestored()
            toxManager.chats.tickDeliveryWatchdog()
            toxManager.groups.flushAllPendingGroupMessagesIfNeeded()
        } else {
            ReconnectBackoffCoordinator.shared.scheduleRetryIfStillOffline(reason: .offlinePeriodic)
        }
    }

    @objc func applicationWillTerminate() {
        shutdownForToxRestart()
    }

    @objc func restrictedNetworkModeChanged() {
        updatePhoneNetworkState()
    }

    /// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): back on the screen after more than 30 s
    /// (AppDelegate), right after the contacts' links were read again from toxcore. OCTTox watches the contacts from
    /// now on and tells the first packet of each and each drop of a link (friendAfterReturn); until somebody is heard
    /// from, our node and the contacts toxcore lists online read connecting (ReturnCheck). The screens read again at
    /// once, and half a second after the relays' check of the return and toxcore's time for a quiet link are over:
    /// the wall clock of the wait and the clock of the check may drift apart a little.
    func checkPresenceAfterReturn() {
        let watch = toxManager.friends.watchAfterReturn()
        let connected = toxManager.objects.friends().allObjects()
            .filter { !$0.isInvalidated && $0.connectionStatus != .none }
            .map { $0.friendNumber }
        ReturnCheck.shared.returned(selfOnline: toxManager.user.connectionStatus != .none,
                                    connected: Set(connected),
                                    watch: watch)
        updatePhoneNetworkState(contactsChanged: true)
        for wait in [ReturnCheck.relaysCheckTime, ReturnCheck.longestFriendWait] {
            DispatchQueue.main.asyncAfter(wallDeadline: DispatchWallTime.now() + wait + 0.5) { [weak self] in
                guard let self = self, self.toxManager != nil else {
                    return
                }
                self.updatePhoneNetworkState(contactsChanged: true)
            }
        }
    }

    /// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): OCTTox told the first packet of a contact since
    /// its watch of a return, or the drop of their link (kOCTToxFriendAfterReturnNotification, on the main queue).
    @objc func friendAfterReturn(_ notification: Notification) {
        guard let info = notification.userInfo,
              let friendNumber = (info[kOCTToxAfterReturnFriendNumberKey] as? NSNumber)?.int32Value,
              let watch = (info[kOCTToxAfterReturnWatchKey] as? NSNumber)?.uintValue,
              toxManager != nil else {
            return
        }
        let dropped = (info[kOCTToxAfterReturnDroppedKey] as? NSNumber)?.boolValue ?? false
        if ReturnCheck.shared.friend(friendNumber, dropped: dropped, watch: watch) {
            updatePhoneNetworkState(contactsChanged: true)
        }
    }

    /// A member we offered to add from a group accepted and is a contact now: said over whatever is open.
    @objc func groupContactAdded(_ notification: Notification) {
        // KHANDAQ (names, docs/NAMES.md §5): the member's name cleaned, isolated in the sentence.
        let name = NameDisplay.memberCleanName(notification.userInfo?[kOCTGroupContactAddedNameKey] as? String)
        DispatchQueue.main.async { [weak self] in
            guard let window = self?.window else {
                return
            }
            let shown = name.isEmpty ? String(localized: "air_group_author_unknown") : name
            AirToast.show(String(localized: "air_group_contact_now_format", NameDisplay.isolate(shown)), in: window)
        }
    }

    /// KHANDAQ (29.11.2026, inbox #70): kept for the invite list; when they were in the group already and we invited
    /// them less than two minutes ago, the toast of the invite screen says so.
    @objc func groupInviteMember(_ notification: Notification) {
        guard let info = notification.userInfo,
              let reason = (info[kOCTGroupInviteMemberReasonKey] as? NSNumber)?.uint8Value,
              let groupKey = info[kOCTGroupInviteMemberGroupChatIdKey] as? String,
              let memberKey = info[kOCTGroupInviteMemberPublicKeyKey] as? String,
              let friendKey = info[kOCTGroupInviteMemberContactPublicKeyKey] as? String else {
            return
        }
        DispatchQueue.main.async { [weak self] in
            guard AirInviteMembers.receive(reason: reason, groupKey: groupKey, friendKey: friendKey, memberKey: memberKey),
                  let self = self, let objects = self.toxManager?.objects else {
                return
            }
            let found = objects.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", friendKey))
            guard found.count > 0, !found.firstObject.isInvalidated else {
                return
            }
            AirToast.show(String(localized: "air_invite_already_member_format", NameDisplay.isolate(AirInviteCandidates.name(of: found.firstObject))),
                          in: self.window)
        }
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 8): a file of ours to a person that their earlier Android called
    /// off at its offer for its size; its entry says it was cancelled, this says why, as the desktop's toast does.
    @objc func fileOverTheirLimit(_ notification: Notification) {
        guard notification.userInfo?[kOCTFileOverTheirLimitPublicKeyKey] is String else {
            return
        }
        DispatchQueue.main.async { [weak self] in
            guard let self = self else {
                return
            }
            AirToast.show(AirFileLimits.theirLimitText, in: self.window)
        }
    }

    func shutdownForToxRestart() {
        // KHANDAQ (QA live, F11): on quit and before a tox restart, the groups whose leave still waits for the
        // notice's resends are left and the profile is saved without them.
        toxManager?.groups.leavePendingGroupsNow()
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the maps of wholes that wait end as at their 60 s, the
        // texts they took notifying now; none waits into the next session.
        toxManager?.groups.endGroupWholeMapsNow()
        MessageDeliveryWatchdog.shared.stop()
        offlineWatchdog?.stop()
        networkReachabilityMonitor.stop()
        KhandaqPushManager.shared.unbind()
        blockGuard?.stop()
        blockGuard = nil
        outgoingInviteSender?.stop()
        outgoingInviteSender = nil
        communityFileKeeper?.stop()
        communityFileKeeper = nil
        ChatNotifications.Clock.shared.stop()
        ChatNotifications.PushMirror.shared.stop()
        AutoDeleteSweeper.shared.stop()
        PushRowImport.shared.stop()
        // KHANDAQ (task 19C, NOT-09): no session, no Busy: a push rings again.
        AirOwnStatus.current = OCTToxUserStatus.none
        PushNameMirror.shared.stop()
        AirLocalStore.shared.detach()
        ForumTopicPlacer.shared.giveHiddenMembers()
        ActiveSessionCoordinator.releaseDelegates(user: toxManager?.user, groups: toxManager?.groups, heldBy: self)
        callCoordinator = nil
    }

    func shutdownForThemeReload() {
        // The new session already watches the same profile.
        blockGuard?.stop()
        blockGuard = nil
        outgoingInviteSender?.stop()
        outgoingInviteSender = nil
        communityFileKeeper?.stop()
        communityFileKeeper = nil
        offlineWatchdog?.stop()
        networkReachabilityMonitor.stop()
        ActiveSessionCoordinator.releaseDelegates(user: toxManager?.user, groups: toxManager?.groups, heldBy: self)
        callCoordinator = nil
    }

    /// Lets go of the manager's user and groups delegates only while they are still this session's.
    /// A theme or language switch builds the new session for the same manager first; clearing them
    /// after that left group invitations and the node's own status with nobody to receive them.
    static func releaseDelegates(user: OCTSubmanagerUser?, groups: OCTSubmanagerGroups?, heldBy owner: AnyObject) {
        if let user = user, user.delegate === owner {
            user.delegate = nil
        }
        if let groups = groups, groups.delegate === owner {
            groups.delegate = nil
        }
    }
}

extension ActiveSessionCoordinator: TopCoordinatorProtocol {
    func startWithOptions(_ options: CoordinatorOptions?) {
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.8): the messages whose end came go before the chat list or any
        // notification shows, and again whenever the app comes to the front.
        AutoDeleteSweeper.shared.start(chats: toxManager.chats)
        // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): the texts pushes showed stand in their
        // chats before the chat list shows, and again whenever the app comes to the front.
        PushRowImport.shared.start(chats: toxManager.chats)

        switch InterfaceIdiom.current() {
            case .iPhone:
                window.rootViewController = iPhone.tabs
            case .iPad:
                primaryIpadControllerShowFriends(iPad.primaryController)
                window.rootViewController = iPad.splitController
        }

        var settingsOptions: CoordinatorOptions?

        let toShow = options?[Options.ToShowKey] as? Options.Coordinator ?? .none
        switch toShow {
            case .none:
                break
            case .settings:
                settingsOptions = options?[Options.StoredOptions] as? CoordinatorOptions
        }

        switch InterfaceIdiom.current() {
            case .iPhone:
                // The Air screen and Settings start, each at the root of its tab; Contacts and Profile push onto
                // the stack of Chats when asked (starting them would replace its root).
                iPhone.chatsCoordinator.startWithOptions(nil)
                settingsCoordinator.startWithOptions(nil)
                iPhone.tabs.preloadPages()
            case .iPad:
                friendsCoordinator.startWithOptions(nil)
                settingsCoordinator.startWithOptions(settingsOptions)
                profileCoordinator.startWithOptions(nil)
        }
        notificationCoordinator.startWithOptions(nil)
        automationCoordinator.startWithOptions(nil)
        callCoordinator.startWithOptions(nil)

        // Show the connecting pill immediately on launch: connectionStatusUpdate only fires on a
        // *change*, so the initial offline-to-connecting period would otherwise have no indicator.
        SelfConnectionTracker.update(isOnline: toxManager.user.connectionStatus != .none)
        if toxManager.user.connectionStatus != .none {
            // Already online at startup (e.g. warm relaunch): reflect it now; the transition delegate
            // won't fire because there's no change to observe.
            didReportConnectedPill = true
            notificationCoordinator.setConnectionState(.connected, animated: false)
        }
        else {
            notificationCoordinator.setConnectionState(
                networkReachabilityMonitor.isReachable ? .connecting : .offline, animated: false)
            // KHANDAQ (#iOS connect-pill): catch a fast connect whose 0-to-UDP transition lands before the
            // delegate observes it; reconcile the pill against the live status until we go online.
            startConnectPillReconcile()
        }
        // KHANDAQ (0.2.57): Khandaq Community, at once when the node is online already; otherwise when it
        // comes online.
        joinCommunityIfDue()
        // KHANDAQ (mute for a time, 30.11.2026, docs/SOUNDS.md rule 11): the old switches become muted_until once per
        // profile, after Community's restoreSound; the screens follow a mute that runs out.
        ChatNotifications.convertOldMutes(objects: toxManager.objects)
        ChatNotifications.Clock.shared.start()
        // KHANDAQ (push sounds, 30.11.2026): the push extension plays the chats' sets and keeps muted chats passive.
        ChatNotifications.PushMirror.shared.start()
        // KHANDAQ (task 19C, CNT-11, NOT-09): the status the profile keeps, for the sounds and the push extension.
        AirOwnStatus.current = toxManager.user.userStatus
        // KHANDAQ (names, docs/NAMES.md §9): and titles a preview with the names this device gives its contacts and groups.
        PushNameMirror.shared.start(objects: toxManager.objects)

        if case .iPhone = InterfaceIdiom.current() {
            iPhone.tabs.view.setNeedsLayout()
            iPhone.tabs.view.layoutIfNeeded()
        }

        let themeReloadOnly = options?[Options.ThemeReloadOnlyKey] as? Bool ?? false
        if !themeReloadOnly {
            DispatchQueue.main.async { [weak self] in
                guard let self = self else {
                    return
                }
                self.toxManager.bootstrap.addPredefinedNodes()
                // KHANDAQ (#H4): burst the proven TCP relays at cold launch (every app update forces a
                // cold start) so first-connect doesn't wait ~20s for the offline-fallback re-seed.
                self.toxManager.bootstrap.performKhandaqBootstrapBurst()
                self.toxManager.bootstrap.bootstrap()
                self.startNetworkMonitoringAndPushBinding()
            }
        } else {
            startNetworkMonitoringAndPushBinding()
        }

        updateUserAvatar()
        updateUserName()
        updatePhoneNetworkState()

        switch toShow {
            case .none:
                // KHANDAQ (#98): on a theme reload come back to the screen the person was on (the
                // toggle lives in Settings); a fresh session starts on the Air screen.
                let isThemeReload = options?[Options.ThemeReloadOnlyKey] as? Bool ?? false
                if case .iPhone = InterfaceIdiom.current(), isThemeReload {
                    // KHANDAQ (redesign v2, the tabs): the chat open in Chats comes back too, whichever tab is in
                    // front, then the tab and its screen.
                    if let identifier = options?[Options.OpenChatKey] as? String,
                       let chat = toxManager.objects.object(withUniqueIdentifier: identifier, for: .chat) as? OCTChat {
                        iPhone.chatsCoordinator.showChat(chat, animated: false)
                    }
                    if let index = options?[Options.SelectedTabIndexKey] as? Int,
                       let screen = IphoneObjects.Screen(rawValue: index) {
                        showPhoneScreen(screen)
                    }
                }
            case .settings:
                showSettings(options: settingsOptions, animated: false)
        }

        // A rebuild for the theme carries the first options again: it must not take the keyboard.
        if !themeReloadOnly, options?[ActiveSessionCoordinator.focusCommandLineKey] as? Bool == true {
            switch InterfaceIdiom.current() {
                case .iPhone:
                    iPhone.chatsCoordinator.listController?.focusesCommandLineOnAppear = true
                case .iPad:
                    iPad.chatsCoordinator.listController?.focusesCommandLineOnAppear = true
            }
        }

        if !themeReloadOnly {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { [weak self] in
                self?.processPendingShareIfNeeded()
                // KHANDAQ (21.12.2026): the copies of files opened in Khandaq that nobody needs any more.
                if let objects = self?.toxManager?.objects {
                    OpenedFileCopies.clean(objects: objects)
                }
            }
        }

        LaunchRecovery.markLaunchCompleted()
    }
    func handleLocalNotification(_ notification: UILocalNotification) {
        notificationCoordinator.handleLocalNotification(notification)
    }

    func handleNotificationUserInfo(_ userInfo: [AnyHashable: Any]) {
        if let stringUserInfo = userInfo as? [String: String],
           let action = NotificationAction(dictionary: stringUserInfo) {
            switch action {
            case .openChat(let identifier):
                openChatWithUniqueIdentifier(identifier)
            case .openGroupPlace(let identifier, let topic):
                openGroupPlace(identifier, topic: topic)
            case .openRequest(let identifier):
                if let request = toxManager.objects.object(withUniqueIdentifier: identifier, for: .friendRequest) as? OCTFriendRequest {
                    showFriendRequest(request)
                }
            case .openGroupInvite:
                notificationCoordinatorShowGroupInvites(notificationCoordinator)
            case .answerIncomingCall(let userInfo):
                callCoordinator.answerIncomingCallWithUserInfo(userInfo)
            }
            return
        }

        // KHANDAQ (0.2.64): a push about a group (a reaction in it) opens the group, not the chat with the
        // contact who sent the wake. KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 64 and 68): at the place of
        // its preview, a topic's by `khq_tid`, else General's.
        if let groupId = userInfo["khq_gid"] as? String,
           openGroupChatWithChatIdHex(groupId, topic: ForumTopicNotify.topic(ofPush: userInfo)) {
            return
        }

        if let sender = (userInfo["sender_pubkey"] as? String) ?? (userInfo["from"] as? String) {
            openChatWithSenderPublicKey(sender)
            return
        }

        if let chatId = userInfo["chat_id"] as? String {
            openChatWithUniqueIdentifier(chatId)
        }
    }

    func handleInboxURL(_ url: URL) {
        // KHANDAQ (links, task 11): links (https, khandaq:, tox:) go to KhandaqLinkRouter in AppCoordinator; files and
        // the platform routes khandaq://share and khandaq://qa/... come here.
        guard url.scheme?.lowercased() == "khandaq" else {
            handleNonKhandaqInboxURL(url)
            return
        }

        if url.host?.lowercased() == "share" {
            processPendingShareIfNeeded()
            return
        }

        if QaCommandHandler.handle(url: url, coordinator: self) {
            return
        }

        NSLog("Khandaq: ignored deep link %@", url.absoluteString)
    }

    /// KHANDAQ (21.12.2026): a file opened in Khandaq from another app: its question, the steps after it and the end of
    /// its copy are OpenedFileQuestion's.
    private func handleNonKhandaqInboxURL(_ url: URL) {
        // KHANDAQ (task 18, S2): the second space imports no profile (OpenSpace.offersProfileActions); the file can
        // still be sent.
        var moveIn: ((URL) -> Void)?
        if ActiveSessionCoordinator.offersImport(isToxFile: url.isProfileURL()) {
            moveIn = { [weak self] file in
                self?.logout(importToxProfileFromURL: file)
            }
        }
        let answers = OpenedFileQuestion.Answers(moveIn: moveIn, toPerson: { [weak self] file, friend in
            guard let self = self, let chat = self.toxManager.chats.getOrCreateChat(with: friend) else {
                return
            }
            self.sendFile(file.path, toChat: chat)
            self.askAgainOfShare()
        }, toGroup: { [weak self] file, chat, place in
            self?.sendOpenedFile(file.path, toGroup: chat, at: place)
            self?.askAgainOfShare()
        })
        OpenedFileQuestion(file: url, objects: toxManager.objects, groups: toxManager.groups, theme: theme,
                           root: { [weak self] in self?.rootViewController() }, answers: answers).ask()
    }

    /// Whether a file opened in the app is offered as a profile to import: a Tox save, in the main space.
    static func offersImport(isToxFile: Bool) -> Bool {
        return isToxFile && OpenSpace.offersProfileActions
    }

    /// KHANDAQ (redesign stage 5): what another app shared through the extension waits in the app group's
    /// inbox, and the app asks where it goes as it comes up. The choice is the one of Forward: Saved
    /// Messages, then the people and groups of the latest chats. Before, only groups were offered.
    func processPendingShareIfNeeded() {
        guard !isPresentingSharePicker else {
            return
        }

        guard let payload = ShareInboxStorage.loadPendingShare() else {
            return
        }

        pendingSharePayload = payload
        isPresentingSharePicker = true
        presentShareQuestion { source in self.shareTargetsSheet(for: payload, source: source) }
    }

    /// Puts a step of the share question over whatever is on screen. A screen still coming or going
    /// refuses it; the share then stays in the inbox, and the next time the app is active asks again.
    ///
    /// KHANDAQ (QA 2026-11-14): a step asked for by an answer to the step before waits until that one has
    /// left the screen. UIKit holds back a presentation asked for while another is still going away, and the
    /// check below took that for a refusal: on the owner's phone (iOS 27.2, build 142995) "Choose a chat" put
    /// the list up, but the chat picked in it got nothing and the list came back.
    private func presentShareQuestion(_ makeController: @escaping (UIView) -> UIViewController) {
        var presenter = rootViewController()
        while let presented = presenter.presentedViewController {
            if presented.isBeingDismissed {
                if let transition = presented.transitionCoordinator,
                   transition.animate(alongsideTransition: nil, completion: { [weak self] _ in
                       self?.presentShareQuestion(makeController)
                   }) {
                    return
                }
                break
            }
            presenter = presented
        }
        let controller = makeController(presenter.view)
        presenter.present(controller, animated: true, completion: nil)
        if controller.presentingViewController == nil {
            pendingSharePayload = nil
            isPresentingSharePicker = false
        }
    }

    /// The chats a share can go to: the picker of a forward (inbox #122, DESIGN-forward-multi.md section 7), with what
    /// is shared under its title. One chat goes as before, the comment first; several each get the comment and the
    /// share, with one sound and a toast that counts them.
    private func shareTargetsSheet(for payload: ShareInboxPayload, source: UIView) -> UIViewController {
        let chosen: ShareChosen = { [weak self] chats, comment, targets in
            self?.deliverShare(payload, to: chats, comment: comment, targets: targets)
        }
        let left: () -> Void = { [weak self] in
            self?.confirmDroppingShare(payload)
        }
        return ActiveSessionCoordinator.sharePicker(for: payload, manager: toxManager, chosen: chosen, left: left)
    }

    /// What Send of the picker of a share hands on: the chats marked, the comment, the targets by their id.
    typealias ShareChosen = (_ chats: [ForwardTargets.Chat], _ comment: String,
                             _ targets: [String: MessageForwarder.Target]) -> Void

    /// The picker of a share over the chats of `manager`, as MessageForwarder.targets lists them; a group with topics
    /// asks for its place (GRP-16, docs/DESIGN-forward-multi.md section 8).
    static func sharePicker(for payload: ShareInboxPayload, manager: OCTManager, chosen: @escaping ShareChosen,
                            left: @escaping () -> Void) -> ForwardPicker {
        let targets = MessageForwarder.targets(manager: manager)
        var byId: [String: MessageForwarder.Target] = [:]
        var tiles: [String: (style: AirTileView.Style, photo: UIImage?)] = [:]
        for target in targets {
            byId[target.chat.id] = target
            tiles[target.chat.id] = target.tile
        }
        return ForwardPicker(title: String(localized: "air_share_in_title"),
                             summary: ShareInboxStorage.summary(of: payload),
                             chats: targets.map { $0.chat },
                             tiles: tiles,
                             people: MessageForwarder.people(of: targets),
                             submanagerObjects: manager.objects,
                             privateOf: nil,
                             asksPlace: { MessageForwarder.asksPlace($0, targets: byId, groups: manager.groups) },
                             placesOf: { MessageForwarder.places(of: $0, targets: byId, manager: manager) },
                             chosen: { chats, comment in
                                 chosen(chats, comment, byId)
                             },
                             left: left)
    }

    private func deliverShare(_ payload: ShareInboxPayload,
                              to chosen: [ForwardTargets.Chat],
                              comment: String,
                              targets: [String: MessageForwarder.Target]) {
        let words = comment.trimmingCharacters(in: .whitespacesAndNewlines)
        // KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): each chat as it was marked, a group with topics
        // with the place chosen for it.
        let chats = chosen.compactMap { one -> (ForwardTargets.Chat, OCTChat)? in
            targets[one.id].flatMap { MessageForwarder.resolve($0, manager: toxManager) }.map { (one, $0) }
        }
        guard chats.count > 1 else {
            if let only = chats.first {
                let (one, chat) = only
                // KHANDAQ (GRP-16, section 8, rule 60): into the place chosen for a group with topics. A topic closed
                // to us since it was chosen takes nothing: the comment and the text of the share are kept as the draft
                // of its place, which opens with its bar "The topic is closed"; its files go nowhere.
                let place = chat.isGroup ? one.place : nil
                if let place = place, ForumTopicScreens.closedToUs(place.topicId, in: chat, groups: toxManager.groups) {
                    ActiveSessionCoordinator.keepShare(payload, comment: words, asDraftOf: place, in: chat,
                                                       objects: toxManager.objects)
                    finishShare(payload)
                    showChat(chat, for: ForumTopicOpening.shared(chat, into: place, groups: toxManager.groups))
                    return
                }
                if !words.isEmpty {
                    MessageForwarder.sendComment(words, to: chat, manager: toxManager, topic: place?.topicId)
                }
                deliverShare(payload, to: chat, at: place)
            }
            else {
                finishShare(payload)
            }
            return
        }
        // KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): a file of the share that was not read goes to none of
        // them, and the toast of the result says so once, until it is closed; the rest goes to each in its order.
        let notRead = ShareInboxStorage.filesNotRead(payload.items, at: ShareInboxStorage.absolutePath(for:)) > 0
        // KHANDAQ (GRP-16, section 8): each into the place chosen for it; a topic closed to us since takes nothing, and
        // the toast names its group with why.
        let outcomes = ActiveSessionCoordinator.shareOutcomes(chats, groups: toxManager.groups) { chat, topic in
            if !words.isEmpty {
                MessageForwarder.sendComment(words, to: chat, manager: self.toxManager, topic: topic)
            }
            self.sendSharePayload(payload, to: chat, playsSound: false, topic: topic)
        }
        finishShare(payload)
        MessageForwarder.told(ForwardTargets.result(outcomes, deleted: 0, notRead: notRead), opening: nil,
                              in: rootViewController().view.window)
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8, rule 60): what a share to several chats did in each, in
    /// the order they were marked. `send` hands it to the chat with the topic of the place chosen for it, nil for
    /// General, a group without topics and a person; a topic closed to us since it was chosen takes nothing, and the
    /// toast names its group with why, as after a forward.
    static func shareOutcomes(_ chats: [(ForwardTargets.Chat, OCTChat)], groups: OCTSubmanagerGroups,
                              send: (OCTChat, String?) -> Void) -> [ForwardTargets.Outcome] {
        var outcomes: [ForwardTargets.Outcome] = []
        for (one, chat) in chats {
            let topic = chat.isGroup ? one.place?.topicId : nil
            guard !ForumTopicScreens.closedToUs(topic, in: chat, groups: groups) else {
                outcomes.append(ForwardTargets.Outcome(id: one.id, title: one.title, went: false,
                                                       refusal: String(localized: "air_forum_topic_closed")))
                continue
            }
            send(chat, topic)
            outcomes.append(ForwardTargets.Outcome(id: one.id, title: one.title, went: true, refusal: ""))
        }
        return outcomes
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): a file opened in Khandaq handed to the group of `chat`
    /// with `place`, the place chosen for a group with topics: `send` sends it with the topic it goes into, nil for
    /// General and a group without topics; what comes back is why the chat opens after it: on that place alone, as
    /// after a share. A topic closed to us since it was chosen takes nothing (rule 60), and its place opens all the
    /// same, its bar saying "The topic is closed"; a founder and a moderator still write there. With no place, a group
    /// without topics, the file goes and the group opens as before.
    static func openedFile(to chat: OCTChat, at place: ForumTopicPlace?, groups: OCTSubmanagerGroups,
                           send: (String?) -> Void) -> ForumTopicOpening.Reason {
        guard let place = place else {
            send(nil)
            return .open
        }
        if !ForumTopicScreens.closedToUs(place.topicId, in: chat, groups: groups) {
            send(place.topicId)
        }
        return ForumTopicOpening.shared(chat, into: place, groups: groups)
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8, rule 60): the comment and the texts of a share to a
    /// topic closed to us since it was chosen, kept as the draft of its place `place` of the group of `chat`, each on a
    /// line of its own after the draft it had, so that none of them is lost; the place takes nothing now.
    static func keepShare(_ payload: ShareInboxPayload, comment: String, asDraftOf place: ForumTopicPlace,
                          in chat: OCTChat, objects: OCTSubmanagerObjects,
                          defaults: ProfileKeyValues = SpaceDefaults.current) {
        let texts = payload.items.compactMap { item -> String? in
            guard item.type == .text else {
                return nil
            }
            return item.text?.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        let words = ([comment.trimmingCharacters(in: .whitespacesAndNewlines)] + texts).filter { !$0.isEmpty }
        guard !words.isEmpty else {
            return
        }
        let kept = ForumTopicScreens.draft(of: place, in: chat, defaults: defaults) ?? ""
        ForumTopicScreens.keepDraft(((kept.isEmpty ? [] : [kept]) + words).joined(separator: "\n"), of: place,
                                    in: chat, objects: objects, defaults: defaults)
    }

    /// KHANDAQ (QA 2026-11-13): on an iPhone the list's Cancel also answers a tap beside the list, and it
    /// used to drop the share from the inbox at once. On the owner's phone a link shared from Chrome
    /// reached nobody, and nothing said so. Dropping it now takes a second answer, in an alert that a
    /// stray tap cannot close; "Choose a chat" brings the list back.
    private func confirmDroppingShare(_ payload: ShareInboxPayload) {
        presentShareQuestion { _ in
            let alert = UIAlertController(title: String(localized: "air_share_drop_title"),
                                          message: ShareInboxStorage.summary(of: payload),
                                          preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: String(localized: "air_share_drop_verb"), style: .destructive) { [weak self] _ in
                self?.finishShare(payload)
            })
            let chooseChat = UIAlertAction(title: String(localized: "air_share_choose_chat"), style: .cancel) { [weak self] _ in
                guard let self = self else {
                    return
                }
                self.presentShareQuestion { source in self.shareTargetsSheet(for: payload, source: source) }
            }
            alert.addAction(chooseChat)
            alert.preferredAction = chooseChat
            return alert
        }
    }

    /// KHANDAQ (inbox #122): the one chat a forward went to opens, as a chat opens from the list. KHANDAQ (GRP-16,
    /// docs/DESIGN-forward-multi.md section 8): a group with topics on `place`, the place the forward went into, over
    /// the list of its topics (its feed alone with Show as messages on); on General, where it went, with no place.
    func showChatAfterForward(_ chat: OCTChat, at place: ForumTopicPlace? = nil) {
        showChat(chat, for: ForumTopicOpening.forwarded(chat, into: place, groups: toxManager.groups))
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): `place`, the place chosen for a group with topics,
    /// which the share goes into and which opens alone; nil for none.
    private func deliverShare(_ payload: ShareInboxPayload, to chat: OCTChat, at place: ForumTopicPlace? = nil) {
        let topic = place?.topicId
        // KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): a file of the share that was not read does not go, and
        // the chat says so under its field once, as Android does; the rest goes in its order. Counted before anything
        // goes: a file sent leaves the inbox.
        let notRead = ShareInboxStorage.filesNotRead(payload.items, at: ShareInboxStorage.absolutePath(for:)) > 0
        // KHANDAQ (GRP-16, section 8): what waits for the screen of the place the share went into goes by the key of
        // that place (ForumTopicPlace.chatKey): a topic's own; General's, and that of a group without topics, the
        // chat's id.
        let placeKey = { (chatId: String) in place?.chatKey(chatId) ?? chatId }
        let tellNotRead = { (chatId: String?) in
            if notRead, let chatId = chatId {
                SharedMediaHandoff.shared.handNotice(String(localized: "air_file_prepare_failed"),
                                                     toChat: placeKey(chatId))
            }
        }
        // KHANDAQ (task 14, DESIGN-media-albums.md 1.1): the photos and videos shared to a person or a group go through
        // the chat's send preview, as from the attach sheet, and from there as one album; the rest goes as before.
        // Saved Messages keeps every file as it came.
        let toPreview = ShareInboxStorage.throughPreview(payload.items, toSavedMessages: chat.isSavedMessages,
                                                         at: ShareInboxStorage.absolutePath(for:))
        // A chat with no id (none is stored so) sends everything as files, as before.
        guard toPreview.contains(true), let chatId = chat.uniqueIdentifier else {
            sendSharePayload(payload, to: chat, topic: topic)
            finishShare(payload)
            tellNotRead(chat.uniqueIdentifier)
            // KHANDAQ (GRP-16 stage 3, decision 6; section 8): a group with topics on the place chosen for it, alone,
            // where the share went; on General with none.
            showChat(chat, for: ForumTopicOpening.shared(chat, into: place, groups: toxManager.groups))
            return
        }
        var rest = payload
        rest.items = zip(payload.items, toPreview).filter { !$0.1 }.map { $0.0 }
        let media = zip(payload.items, toPreview).filter { $0.1 }.map { $0.0 }
        sendSharePayload(rest, to: chat, topic: topic)
        showChat(chat, for: ForumTopicOpening.shared(chat, into: place, groups: toxManager.groups))
        // The photos are read off the main queue; the inbox is cleared once they were.
        DispatchQueue.global(qos: .userInitiated).async {
            let read = SharedMediaHandoff.previewItems(of: media, at: ShareInboxStorage.absolutePath(for:))
            DispatchQueue.main.async { [weak self] in
                guard let self = self else {
                    return
                }
                SharedMediaHandoff.shared.hand(read.items, problem: read.refusal, toChat: placeKey(chatId))
                // After the photos: their preview comes first, and the words under the field once it is gone.
                tellNotRead(chatId)
                if !read.unread.isEmpty, let chat = self.toxManager.objects.object(withUniqueIdentifier: chatId, for: .chat) as? OCTChat {
                    var unread = payload
                    unread.items = read.unread
                    self.sendSharePayload(unread, to: chat, topic: topic)
                }
                self.finishShare(payload)
            }
        }
    }

    /// The question is answered: what it was about leaves the inbox, and a share that came in while it
    /// waited gets its own question. Each step carries the share it asks about, so an answer still acts
    /// on it when the step was put up after the question's state was let go.
    private func finishShare(_ payload: ShareInboxPayload) {
        ShareInboxStorage.clearPendingShare(payload)
        shareQuestionClosed()
    }

    private func shareQuestionClosed() {
        pendingSharePayload = nil
        isPresentingSharePicker = false
        DispatchQueue.main.async { [weak self] in
            self?.processPendingShareIfNeeded()
        }
    }

    /// KHANDAQ (21.12.2026): a file opened in Khandaq went to a chat, and all that stood over the tabs was closed for it.
    /// Where the question of a share was among it, the share waits in the inbox still and gets its question again.
    private func askAgainOfShare() {
        if isPresentingSharePicker {
            shareQuestionClosed()
        }
    }

    /// KHANDAQ (links, task 11): the join sheet of a group link, over `presenter` (what is on screen).
    func presentGroupJoin(chatIdHex: String, from presenter: UIViewController? = nil) {
        switch InterfaceIdiom.current() {
            case .iPhone:
                iPhone.chatsInFront()
                iPhone.chatsCoordinator.joinGroupFromExternal(chatIdHex: chatIdHex, from: presenter)
            case .iPad:
                iPad.chatsCoordinator.joinGroupFromExternal(chatIdHex: chatIdHex, from: presenter)
        }
    }

    /// KHANDAQ (links, task 11): what the card of a link and its alerts are shown over.
    func linkHost() -> UIViewController {
        return rootViewController()
    }

    /// KHANDAQ (links, task 11): "Open the chat" on the card of a contact.
    func openLinkChat(publicKey: String) {
        openChatWithSenderPublicKey(publicKey)
    }

    /// KHANDAQ (ideas 1): New contact with the ID of a link from another app, right over the Air list (the
    /// contacts on the iPad), as a chat opened from a notification is over the list. KHANDAQ (links, task 11): empty
    /// for "Enter an ID yourself" under a damaged link.
    func showNewContact(prefilledAddress address: String?) {
        switch InterfaceIdiom.current() {
            case .iPhone:
                iPhone.chatsInFront().popToRootViewController(animated: false)
            case .iPad:
                primaryIpadControllerShowFriends(iPad.primaryController)
                friendsCoordinator.navigationController.popToRootViewController(animated: false)
        }
        friendsCoordinator.showAddFriend(prefilledAddress: address, animated: false)
    }
}

extension ActiveSessionCoordinator: OCTSubmanagerUserDelegate {
    func submanagerUser(_ submanager: OCTSubmanagerUser, connectionStatusUpdate connectionStatus: OCTToxConnectionStatus) {
        SelfConnectionTracker.update(isOnline: connectionStatus != .none)
        // KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): offline, our node reads as toxcore says, and
        // online after that is new.
        if connectionStatus == .none {
            ReturnCheck.shared.selfWentOffline()
        }
        // KHANDAQ (task 10, power P8): connecting or dropping starts the passes' backoff over.
        BootstrapPassBackoff.shared.noteOnline(connectionStatus != .none)
        updateUserStatusView()

        if connectionStatus == .none {
            // Distinguish "no network" (red) from "still connecting" (blue).
            let state: NotificationWindow.ConnectionPillState =
                networkReachabilityMonitor.isReachable ? .connecting : .offline
            notificationCoordinator.setConnectionState(state, animated: true)

            // KHANDAQ (#iOS connect-pill): went offline: allow the reconcile poll to clear the pill again
            // if the next reconnect's transition is also missed.
            didReportConnectedPill = false
            startConnectPillReconcile()

            NetworkDiagnosticsLog.log("self_offline", detail: "rebootstrap")
            ConnectionQualityMonitor.shared.onBootstrapStarted()
            toxManager.bootstrap.rebootstrapOnNetworkChange()
        } else {
            // Connected: flash green "Online", then auto-hide.
            didReportConnectedPill = true
            connectPillReconcileTimer?.invalidate()
            connectPillReconcileTimer = nil
            notificationCoordinator.setConnectionState(.connected, animated: true)
            ConnectionQualityMonitor.shared.onBootstrapFinished(connected: true)
            joinCommunityIfDue()
            // KHANDAQ (task 10, power P3): online again, what waits to go is retried at once.
            MessageDeliveryWatchdog.shared.retryNow()
        }
        // KHANDAQ (task 10, power P3): the offline watchdog looks when our node's status changes.
        offlineWatchdog?.poke()
    }
}

extension ActiveSessionCoordinator: OCTSubmanagerGroupsDelegate {
    func submanagerGroups(_ submanager: OCTSubmanagerGroups,
                          didReceiveInviteFromFriendNumber friendNumber: OCTToxFriendNumber,
                          invite inviteData: Data,
                          groupName: String?) {
        // E12: the invitation waits as a card in Requests until it is answered, and survives a restart.
        // Only one from someone who is not a contact (nothing to join through later) still asks at once.
        guard let inviterKey = friendPublicKey(for: friendNumber) else {
            showGroupInviteAlert(friendNumber: friendNumber, inviteData: inviteData, groupName: groupName)
            return
        }
        let cleanName = (groupName?.isEmpty == false && groupName != "(null)") ? (groupName ?? "") : ""
        let invite = AirGroupInvites.shared.add(inviterKey: inviterKey, groupName: cleanName, data: inviteData)
        // E22: it also comes as a notification of its own kind, so it is not found only by chance.
        notificationCoordinator.notifyGroupInvite(invite)
    }

    func submanagerGroups(_ submanager: OCTSubmanagerGroups,
                          groupJoinDidFail failType: OCTToxGroupJoinFail,
                          for chat: OCTChat) {
        guard KhandaqCommunity.tellsJoinFailure(of: chat) else {
            log("Community: the join it made by itself failed (\(failType.rawValue)); toxcore tries again")
            return
        }
        let message: String
        switch failType {
            case .peerLimit:
                message = String(localized: "group_join_fail_peer_limit")
            case .invalidPassword:
                message = String(localized: "group_join_fail_invalid_password")
            case .unknown:
                message = String(localized: "group_join_failed")
        }

        // KHANDAQ (GRP-10, section 4, rules 6 and 9.2): a refusal for the password, told once, with a way to give
        // another where objcTox offers it.
        if failType == .invalidPassword,
           let alert = AirGroupPasswordEntry.refusal(message: message, chat: chat, submanagerGroups: submanager) {
            UIAlertController.presentOverVisible(alert)
            return
        }

        UIAlertController.showErrorWithMessage(message, retryBlock: nil)
    }
}

extension ActiveSessionCoordinator: NotificationCoordinatorDelegate {
    func notificationCoordinator(_ coordinator: NotificationCoordinator, showChat chat: OCTChat) {
        showChat(chat)
    }

    func notificationCoordinator(_ coordinator: NotificationCoordinator, showPlaceOf chat: OCTChat, topic: String?) {
        showChat(chat, for: ForumTopicNotify.opening(of: chat, topic: topic, groups: toxManager.groups))
    }

    func notificationCoordinatorShowFriendRequest(_ coordinator: NotificationCoordinator, showRequest request: OCTFriendRequest) {
        showFriendRequest(request)
    }

    func notificationCoordinatorShowGroupInvites(_ coordinator: NotificationCoordinator) {
        switch InterfaceIdiom.current() {
            case .iPhone:
                // Invitations are answered right in the Air list, with the requests.
                showRequestsInChats(animated: false)
            case .iPad:
                primaryIpadControllerShowFriends(iPad.primaryController)
        }
    }

    func notificationCoordinatorAnswerIncomingCall(_ coordinator: NotificationCoordinator, userInfo: String) {
        callCoordinator.answerIncomingCallWithUserInfo(userInfo)
    }

    func notificationCoordinator(_ coordinator: NotificationCoordinator, updateFriendsBadge badge: Int) {
        let text: String? = (badge > 0) ? AppDigits.number(badge) : nil

        switch InterfaceIdiom.current() {
            case .iPhone:
                // The Air screen counts requests in its own header; there is no tab to badge.
                break
            case .iPad:
                iPad.primaryController.friendsBadgeText = text
                break
        }
    }

    func notificationCoordinator(_ coordinator: NotificationCoordinator, updateChatsBadge badge: Int) {
        switch InterfaceIdiom.current() {
            case .iPhone, .iPad:
                // The Air screen shows unread counts on its rows; the kit draws no count on the tab of Chats.
                break
        }
    }
}

extension ActiveSessionCoordinator: CallCoordinatorDelegate {
    func callCoordinator(_ coordinator: CallCoordinator, notifyAboutBackgroundCallFrom caller: String, userInfo: String,
                         ringtone: KhandaqSound?) {
        notificationCoordinator.showCallNotificationWithCaller(caller, userInfo: userInfo, ringtone: ringtone)
    }

    func callCoordinatorDidStartCall(_ coordinator: CallCoordinator) {
        delegate?.activeSessionCoordinatorDidStartCall(self)
        // KHANDAQ (PWR-01, inbox #87): a call is toxcore's pace at once, on the calm list too.
        IdleIterationPolicy.screensChanged(force: true)
    }

    func callCoordinatorDidFinishCall(_ coordinator: CallCoordinator) {
        delegate?.activeSessionCoordinatorDidFinishCall(self)
        IdleIterationPolicy.screensChanged(force: true)
    }
}

extension ActiveSessionCoordinator: FriendsTabCoordinatorDelegate {
    func friendsTabCoordinatorOpenChat(_ coordinator: FriendsTabCoordinator, forFriend friend: OCTFriend) {
        let chat = toxManager.chats.getOrCreateChat(with: friend)

        showChat(chat!)
    }

    func friendsTabCoordinatorCall(_ coordinator: FriendsTabCoordinator, toFriend friend: OCTFriend) {
        let chat = toxManager.chats.getOrCreateChat(with: friend)!

        callCoordinator.callToChat(chat, enableVideo: false)
    }

    func friendsTabCoordinatorVideoCall(_ coordinator: FriendsTabCoordinator, toFriend friend: OCTFriend) {
        let chat = toxManager.chats.getOrCreateChat(with: friend)!

        callCoordinator.callToChat(chat, enableVideo: true)
    }

    func friendsTabCoordinatorShowRequests(_ coordinator: FriendsTabCoordinator) {
        switch InterfaceIdiom.current() {
            case .iPhone:
                showRequestsInChats(animated: true)
            case .iPad:
                primaryIpadControllerShowFriends(iPad.primaryController)
                friendsCoordinator.navigationController.popToRootViewController(animated: true)
        }
    }
}

extension ActiveSessionCoordinator: ChatsTabCoordinatorDelegate {
    func chatsTabCoordinator(_ coordinator: ChatsTabCoordinator, chatWillAppear chat: OCTChat) {
        notificationCoordinator.banNotificationsForChat(chat)
        IdleIterationPolicy.chatShown(chat.uniqueIdentifier, true)
    }

    func chatsTabCoordinator(_ coordinator: ChatsTabCoordinator, chatWillDisapper chat: OCTChat) {
        notificationCoordinator.unbanNotificationsForChat(chat)
        IdleIterationPolicy.chatShown(chat.uniqueIdentifier, false)
    }

    func chatsTabCoordinator(_ coordinator: ChatsTabCoordinator, placeWillAppear place: ForumTopicPlace, of chat: OCTChat) {
        notificationCoordinator.placeOpened(place, of: chat)
    }

    func chatsTabCoordinator(_ coordinator: ChatsTabCoordinator, callToChat chat: OCTChat, enableVideo: Bool) {
        callCoordinator.callToChat(chat, enableVideo: enableVideo)
    }

    func chatsTabCoordinatorShowProfile(_ coordinator: ChatsTabCoordinator) {
        showProfile(animated: true)
    }

    func chatsTabCoordinatorShowSettings(_ coordinator: ChatsTabCoordinator) {
        showSettings(options: nil, animated: true)
    }

    func chatsTabCoordinatorShowPrivacySettings(_ coordinator: ChatsTabCoordinator) {
        showSettings(options: SettingsTabCoordinator.privacyOptions, animated: true)
    }

    func chatsTabCoordinator(_ coordinator: ChatsTabCoordinator, showAddContactWithAddress address: String?) {
        if case .iPad = InterfaceIdiom.current() {
            primaryIpadControllerShowFriends(iPad.primaryController)
        }
        friendsCoordinator.showAddFriend(prefilledAddress: address, animated: true)
    }
}

extension ActiveSessionCoordinator: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {
        notificationCoordinator.banNotificationsForChat(controller.chat)
        IdleIterationPolicy.chatShown(controller.chat.uniqueIdentifier, true)
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 65): its place takes away its own notifications.
        notificationCoordinator.placeOpened(controller.place, of: controller.chat)
    }

    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {
        notificationCoordinator.unbanNotificationsForChat(controller.chat)
        IdleIterationPolicy.chatShown(controller.chat.uniqueIdentifier, false)
    }

    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {
        showGroupInfo(controller.chat)
    }

    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {
        openChatWithSenderPublicKey(friend.publicKey)
    }

    func chatGroupController(_ controller: ChatGroupController, opens place: ForumTopicPlace) -> Bool {
        guard controller.navigationController != nil, !controller.chat.isInvalidated else {
            return false
        }
        ForumTopicOpening.replace(controller, with: iPadGroupScreen(of: controller.chat, at: place))
        return true
    }

    func chatGroupControllerShowsTopics(_ controller: ChatGroupController) -> Bool {
        guard controller.navigationController != nil, !controller.chat.isInvalidated else {
            return false
        }
        ForumTopicOpening.replace(controller, with: iPadGroupScreen(of: controller.chat, at: nil))
        return true
    }
}

extension ActiveSessionCoordinator: ForumTopicListControllerDelegate {
    func forumTopicList(_ list: ForumTopicListController, didOpen place: ForumTopicPlace) {
        list.navigationController?.pushViewController(iPadGroupScreen(of: list.chat, at: place), animated: true)
    }

    func forumTopicListDidShowAsMessages(_ list: ForumTopicListController) {
        ForumTopicOpening.replace(list, with: iPadGroupScreen(of: list.chat, at: .feed))
    }
}

extension ActiveSessionCoordinator: SettingsTabCoordinatorDelegate {
    func settingsTabCoordinatorRecreateCoordinatorsStack(_ coordinator: SettingsTabCoordinator, options settingsOptions: CoordinatorOptions) {
        delegate?.activeSessionCoordinatorRecreateCoordinatorsStack(self, options: [
            Options.ToShowKey: Options.Coordinator.settings,
            Options.StoredOptions: settingsOptions,
        ])
    }

    func logout(importToxProfileFromURL profileURL: URL? = nil) {
        delegate?.activeSessionCoordinatorDidLogout(self, importToxProfileFromURL: profileURL)
    }
}

extension ActiveSessionCoordinator: ProfileTabCoordinatorDelegate {
    func profileTabCoordinatorDelegateLogout(_ coordinator: ProfileTabCoordinator) {
        // KHANDAQ (task 18, S2): never from the second space, whose You has no Log out: the mark below is the device's,
        // and the main space would then open only with its password.
        guard OpenSpace.offersProfileActions else {
            return
        }
        // Log out on "You" asks for the profile password next time (E17); see SessionAutoLogin.
        SessionAutoLogin.isLoggedOutByUser = true
        logout()
    }

    func profileTabCoordinatorDelegateDeleteProfile(_ coordinator: ProfileTabCoordinator) {
        delegate?.activeSessionCoordinatorDeleteProfile(self)
    }

    func profileTabCoordinatorDelegateDidChangeAvatar(_ coordinator: ProfileTabCoordinator) {
        updateUserAvatar()
    }

    func profileTabCoordinatorDelegateDidChangeUserName(_ coordinator: ProfileTabCoordinator) {
        updateUserName()
    }
}

extension ActiveSessionCoordinator: PrimaryIpadControllerDelegate {
    func primaryIpadController(_ controller: PrimaryIpadController, didSelectChat chat: OCTChat) {
        showChat(chat)
    }

    func primaryIpadController(_ controller: PrimaryIpadController, didRequestGroupInfo chat: OCTChat) {
        showGroupInfo(chat)
    }

    func primaryIpadController(_ controller: PrimaryIpadController, didRequestPersonInfo chat: OCTChat) {
        showChat(chat)
        (iPadDetailController() as? ChatPrivateController)?.opensDossierOnAppear()
    }

    func primaryIpadController(_ controller: PrimaryIpadController, didRequestNewGroupWith friend: OCTFriend) {
        guard !friend.isInvalidated else {
            return
        }
        iPad.chatsCoordinator.presentCreateGroupAlert(from: controller, isPrivate: false, chosen: [friend.publicKey])
    }

    func primaryIpadControllerShowFriends(_ controller: PrimaryIpadController) {
        iPad.splitController.showDetailViewController(friendsCoordinator.navigationController, sender: nil)
    }

    func primaryIpadControllerShowSettings(_ controller: PrimaryIpadController) {
        iPad.splitController.showDetailViewController(settingsCoordinator.navigationController, sender: nil)
    }

    func primaryIpadControllerShowProfile(_ controller: PrimaryIpadController) {
        iPad.splitController.showDetailViewController(profileCoordinator.navigationController, sender: nil)
    }
}

extension ActiveSessionCoordinator: ChatPrivateControllerDelegate {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {
        notificationCoordinator.banNotificationsForChat(controller.chat)
        IdleIterationPolicy.chatShown(controller.chat.uniqueIdentifier, true)
    }

    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {
        notificationCoordinator.unbanNotificationsForChat(controller.chat)
        IdleIterationPolicy.chatShown(controller.chat.uniqueIdentifier, false)
    }

    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {
        callCoordinator.callToChat(controller.chat, enableVideo: enableVideo)
    }

    func chatPrivateControllerShowQuickLookController(
            _ controller: ChatPrivateController,
            dataSource: QuickLookPreviewControllerDataSource,
            selectedIndex: Int)
    {
        // KHANDAQ (Figma / #204-C): custom media gallery for image/video; a non-media tap
        // (PDF, doc...) has no gallery index, so fall through to QuickLook, which previews everything.
        if let fp = dataSource as? FilePreviewControllerDataSource,
           let start = fp.galleryStartIndex(forMessageIndex: selectedIndex) {
            // KHANDAQ (names, docs/NAMES.md §7): your name as others see it.
            let items = fp.galleryItems(myName: NameDisplay.clean(toxManager?.user.userName()))
            if !items.isEmpty {
                let gallery = MediaGalleryViewController(items: items, startIndex: start)
                iPad.splitController.present(gallery, animated: true, completion: nil)
                return
            }
        }

        let controller = QuickLookPreviewController()
        controller.dataSource = dataSource
        controller.dataSourceStorage = dataSource
        controller.currentPreviewItemIndex = selectedIndex

        QuickLookPreviewController.present(controller, from: iPad.splitController)
    }

    // KHANDAQ (user request 17.08): the chat's attachments, split into files / audio / voice.
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {
        let attachments = ChatAttachmentsController(theme: theme, chat: chat,
                                                    submanagerObjects: toxManager.objects)
        // KHANDAQ (redesign v2, MED-29): the gallery leaves out the rows of the tray, and names us in its viewer.
        attachments.trayIds = { [weak controller] in controller?.trayHeldIds ?? [] }
        attachments.ownName = NameDisplay.clean(toxManager?.user.userName())
        // A file of the person's that is not here starts coming from its item (docs/CHAT-GALLERY.md section 6, item 5).
        attachments.submanagerFiles = toxManager?.files
        // Push onto whatever stack is showing the chat: on iPad that is the detail column, and in the
        // group-info preview it is that screen's own navigation controller.
        controller.navigationController?.pushViewController(attachments, animated: true)
    }

    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {
        // iPad detail flow keeps the friend card reachable from the primary column instead.
    }

    // KHANDAQ (redesign stage 2): "Remove" in the dossier. On iPad the conversation is the root of the
    // detail column, so the column shows the contacts instead; the contact goes once it is off screen.
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {
        guard let toxManager = toxManager else {
            return
        }
        let navigation = controller.navigationController
        if let navigation = navigation, let index = navigation.viewControllers.firstIndex(of: controller), index > 0 {
            navigation.popToViewController(navigation.viewControllers[index - 1], animated: true)
        }
        else if InterfaceIdiom.current() == .iPad {
            primaryIpadControllerShowFriends(iPad.primaryController)
        }
        AirContactRemoval.afterTransition(of: navigation) {
            AirContactRemoval.remove(friend, submanagerChats: toxManager.chats, submanagerFriends: toxManager.friends)
        }
    }
}

extension ActiveSessionCoordinator {
    /// The person chosen for New call: their conversation, which places an audio call once it is shown.
    func callFromCallsTab(_ friend: OCTFriend) {
        guard !friend.isInvalidated, let chat = toxManager.chats.getOrCreateChat(with: friend) else {
            return
        }
        showChat(chat)
        guard case .iPhone = InterfaceIdiom.current() else {
            return
        }
        iPhone.chatsCoordinator.activeChatController()?.startAudioCallWhenShown()
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): a text shared to a group (sendSharePayload) is a text of ours with no
    /// file, handed to the group whole (GroupWholeSend); a refusal says why. KHANDAQ (GRP-16, docs/DESIGN-forward-
    /// multi.md section 8): into `topic`, that of the place chosen, whose block opens every part; nil for General.
    static func sendSharedText(_ text: String, toGroup chat: OCTChat, groups: OCTSubmanagerGroups,
                               topic: String? = nil) {
        GroupWholeSend.send(text, to: chat, with: groups, topic: topic, refused: { _, error in
            DispatchQueue.main.async {
                handleErrorWithType(.sendMessageToFriend, error: error as NSError?)
            }
        })
    }

    /// The files of a share to a group, handed to the core as its composer hands a file. KHANDAQ (GRP-16, docs/DESIGN-
    /// forward-multi.md section 8, 12.4): into `topic`, which each carries in its id (ForumTopicWriting.fileId); nil
    /// for General, where the core gives each an id of its own, as before topics.
    static func sendGroupFiles(_ paths: [String], to chat: OCTChat, groups: OCTSubmanagerGroups, topic: String? = nil) {
        for path in paths {
            groups.sendFile(atPath: path, to: chat, moveToUploads: true, replyHeader: nil,
                            msgIdHex: ForumTopicWriting.fileId(nil, in: topic), offeredBlock: nil, successBlock: { _ in
            }, failureBlock: { error in
                DispatchQueue.main.async {
                    handleErrorWithType(.sendFileToFriend, error: error as NSError?)
                }
            })
        }
    }
}

/// The contacts New call opens (pickPersonToCall).
extension ActiveSessionCoordinator: FriendSelectControllerDelegate {
    func friendSelectController(_ controller: FriendSelectController, didSelectFriend friend: OCTFriend) {
        rootViewController().dismiss(animated: true) { [weak self] in
            self?.callFromCallsTab(friend)
        }
    }

    func friendSelectControllerCancel(_ controller: FriendSelectController) {
        // Swiped away, the list is gone already.
        if controller.presentingViewController != nil {
            controller.dismiss(animated: true, completion: nil)
        }
    }
}

private extension ActiveSessionCoordinator {
    /// KHANDAQ (redesign v2, COORDINATION 13a): the page of a tab the session does not build itself, nil while its
    /// screen gives none: Contacts (dsg-ios-onboard) and Calls (dsg-ios-media) give theirs here, each the root of a
    /// stack of its own. A tab with no page is not shown, as on Android.
    func tabPage(_ tab: AirTab) -> UIViewController? {
        switch tab {
            case .contacts:
                // The page of dsg-ios-onboard (C08): New contact opens on the tab's own stack, Requests and a person
                // on Chats, where they are answered and talked to.
                let page = AirContactsPage(objects: toxManager.objects, chats: toxManager.chats, friends: toxManager.friends,
                                           groups: toxManager.groups, theme: theme)
                page.onNewContact = { [weak self, weak page] in
                    guard let self = self, let navigation = page?.navigationController else {
                        return
                    }
                    self.friendsCoordinator.showAddFriend(prefilledAddress: nil, animated: true, on: navigation)
                }
                page.onRequests = { [weak self] in
                    self?.showRequestsInChats(animated: true)
                }
                page.onOpenPerson = { [weak self] publicKey in
                    self?.openChatWithSenderPublicKey(publicKey)
                }
                // KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4): the menu of a person, the chat list's: Info opens the
                // conversation with its dossier on Chats, once (ChatsTabCoordinator.showPersonInfo, the chat list's
                // Info), and To new group New group there, as from the chat list.
                page.onPersonInfo = { [weak self] chat in
                    guard let self = self, !chat.isInvalidated else {
                        return
                    }
                    self.iPhone.chatsInFront()
                    self.iPhone.chatsCoordinator.showPersonInfo(chat, animated: false)
                }
                page.onNewGroup = { [weak self] friend in
                    guard let self = self, !friend.isInvalidated else {
                        return
                    }
                    self.iPhone.chatsCoordinator.presentCreateGroupAlert(from: self.iPhone.chatsInFront(), isPrivate: false,
                                                                         chosen: [friend.publicKey])
                }
                return page
            case .calls:
                // KHANDAQ (redesign v2, C07 `calls`): the calls with people; a row opens the person's conversation.
                let page = AirCallsPage(objects: toxManager.objects)
                page.onOpenChat = { [weak self] publicKey in
                    self?.openChatWithSenderPublicKey(publicKey)
                }
                page.onNewCall = { [weak self] in
                    self?.pickPersonToCall()
                }
                return page
            case .chats, .settings:
                // Built by their coordinators.
                return nil
        }
    }

    func createDeviceSpecificObjects() {
        switch InterfaceIdiom.current() {
            case .iPhone:
                guard let navigationController = phoneNavigationController,
                      let settingsNavigation = settingsNavigationController else {
                    preconditionFailure("The phone stacks are created in init")
                }
                let chatsCoordinator = ChatsTabCoordinator(theme: theme, submanagerObjects: toxManager.objects, submanagerChats: toxManager.chats, submanagerGroups: toxManager.groups, submanagerFiles: toxManager.files, submanagerUser: toxManager.user, submanagerFriends: toxManager.friends, navigationController: navigationController)
                chatsCoordinator.delegate = self

                var pages: [AirTab: UINavigationController] = [.chats: navigationController,
                                                               .settings: settingsNavigation]
                for tab in [AirTab.contacts, .calls] {
                    if let page = tabPage(tab) {
                        pages[tab] = KhandaqNavigationController(rootViewController: page)
                    }
                }
                let tabs = AirTabsController(theme: theme, pages: pages)
                tabs.onReselect = { [weak chatsCoordinator, weak tabs] tab in
                    if tab == .chats {
                        chatsCoordinator?.listController?.scrollToTop()
                    }
                    if tab == .calls {
                        (tabs?.navigation(for: .calls)?.viewControllers.first as? AirCallsPage)?.scrollToTop()
                    }
                }
                iPhone = IphoneObjects(chatsCoordinator: chatsCoordinator, navigationController: navigationController,
                                       tabs: tabs, settingsNavigation: settingsNavigation)

            case .iPad:
                let splitController = KhandaqSplitViewController()
                splitController.preferredDisplayMode = .allVisible

                let chatsCoordinator = ChatsTabCoordinator(theme: theme, submanagerObjects: toxManager.objects, submanagerChats: toxManager.chats, submanagerGroups: toxManager.groups, submanagerFiles: toxManager.files, submanagerUser: toxManager.user, submanagerFriends: toxManager.friends)
                chatsCoordinator.delegate = self
                chatsCoordinator.externalPresentingController = splitController
                chatsCoordinator.chatDisplayHandler = { [weak self] chat, reason, _ in
                    self?.showChat(chat, for: reason)
                }

                let primaryController = PrimaryIpadController(theme: theme, submanagerChats: toxManager.chats, submanagerGroups: toxManager.groups, submanagerObjects: toxManager.objects,
                                                              submanagerFriends: toxManager.friends)
                primaryController.delegate = self
                splitController.viewControllers = [KhandaqNavigationController(rootViewController: primaryController)]

                iPad = IpadObjects(splitController: splitController, primaryController: primaryController, chatsCoordinator: chatsCoordinator)
        }
    }

    func createCallCoordinator() {
        let presentingController: UIViewController

        switch InterfaceIdiom.current() {
            case .iPhone:
                presentingController = iPhone.tabs
            case .iPad:
                presentingController = iPad.splitController
        }

        self.callCoordinator = CallCoordinator(
                theme: theme,
                presentingController: presentingController,
                submanagerCalls: toxManager.calls,
                submanagerObjects: toxManager.objects)
        callCoordinator.delegate = self
        let chats = toxManager.chats
        callCoordinator.callStarted = { [weak chats] chat in
            chats?.wakeForCall(in: chat)
        }
    }

    /// KHANDAQ (redesign v2, the tabs): the requests on the phone, answered right in the Air list: Chats in front, at
    /// its root, showing them.
    func showRequestsInChats(animated: Bool) {
        iPhone.chatsInFront().popToRootViewController(animated: animated)
        iPhone.chatsCoordinator.listController?.showRequests()
    }

    func showFriendRequest(_ request: OCTFriendRequest) {
        switch InterfaceIdiom.current() {
            case .iPhone:
                // Requests are answered right in the Air list.
                showRequestsInChats(animated: false)
            case .iPad:
                primaryIpadControllerShowFriends(iPad.primaryController)
                friendsCoordinator.showRequest(request, animated: false)
        }
    }

    /**
        Returns active chat controller if it is visible, nil otherwise.
     */
    func activeChatController() -> ChatPrivateController? {
        switch InterfaceIdiom.current() {
            case .iPhone:
                return iPhone.chatsCoordinator.activeChatController()
            case .iPad:
                return iPadDetailController() as? ChatPrivateController
        }
    }

    func openChatWithUniqueIdentifier(_ identifier: String) {
        guard let chat = toxManager.objects.object(withUniqueIdentifier: identifier, for: .chat) as? OCTChat else {
            return
        }
        showChat(chat)
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 64): the place of a group that a notification names, General's
    /// for a nil `topic`, over the list of its topics; the feed with Show as messages on; the group as before when it is
    /// not known here to have topics.
    func openGroupPlace(_ identifier: String, topic: String?) {
        guard let chat = toxManager.objects.object(withUniqueIdentifier: identifier, for: .chat) as? OCTChat else {
            return
        }
        showChat(chat, for: ForumTopicNotify.opening(of: chat, topic: topic, groups: toxManager.groups))
    }

    /// Opens the group with this chat id when this profile is in it; false otherwise. KHANDAQ (GRP-16,
    /// docs/DESIGN-group-topics.md rule 64): a group with topics at the place of the push, the topic `topic` or
    /// General, over the list of its topics (ForumTopicNotify.opening); a group without topics as before.
    @discardableResult
    func openGroupChatWithChatIdHex(_ chatIdHex: String, topic: String?) -> Bool {
        guard chatIdHex.count == 64 else {
            return false
        }
        let groups = toxManager.objects.chats(predicate: NSPredicate(format: "isGroup == YES AND groupChatIdHex ==[c] %@", chatIdHex))
        guard groups.count > 0 else {
            return false
        }
        let chat = groups[0]
        showChat(chat, for: ForumTopicNotify.opening(of: chat, topic: topic, groups: toxManager.groups))
        return true
    }

    func openChatWithSenderPublicKey(_ publicKey: String) {
        let normalized = publicKey.uppercased()
        let friends = toxManager.objects.friends()
        for index in 0..<friends.count {
            guard let friend = friends[index] as? OCTFriend else {
                continue
            }
            if friend.publicKey.uppercased() == normalized,
               let chat = toxManager.chats.getOrCreateChat(with: friend) {
                showChat(chat)
                return
            }
        }
    }

    func showChat(_ chat: OCTChat) {
        showChat(chat, for: .open)
    }

    /// KHANDAQ (GRP-16 stage 3, rules 42 and 51): a group with topics opens on the list of its topics, its feed, or a
    /// place over the list (ForumTopicOpening); one without topics and a person's chat as before.
    func showChat(_ chat: OCTChat, for asked: ForumTopicOpening.Reason) {
        switch InterfaceIdiom.current() {
            case .iPhone:
                iPhone.chatsInFront()
                iPhone.chatsCoordinator.showChat(chat, for: asked, animated: false)
            case .iPad:
                var groupScreens: [UIViewController] = []
                if chat.isGroup {
                    let reason = ForumTopicOpening.reason(for: chat, asked: asked, objects: toxManager.objects,
                                                          groups: toxManager.groups)
                    let places = ForumTopicOpening.places(of: chat, for: reason, groups: toxManager.groups)
                    if ForumTopicOpening.isShown(chat, as: places, for: reason, on: iPadDetailController()) {
                        return
                    }
                    groupScreens = places.map { iPadGroupScreen(of: chat, at: $0) }
                }
                else if let chatVC = iPadDetailController() as? ChatPrivateController, chatVC.chat == chat {
                    return
                }

                let rootController: UIViewController
                if let first = groupScreens.first {
                    rootController = first
                }
                else {
                    rootController = ChatPrivateController(
                            theme: theme,
                            chat: chat,
                            submanagerChats: toxManager.chats,
                            submanagerObjects: toxManager.objects,
                            submanagerFiles: toxManager.files,
                            submanagerUser: toxManager.user,
                            submanagerGroups: toxManager.groups,
                            delegate: self,
                            showKeyboardOnAppear: iPad.keyboardObserver.keyboardVisible)
                }
                let navigation = KhandaqNavigationController(rootViewController: rootController)
                if groupScreens.count > 1 {
                    navigation.setViewControllers(groupScreens, animated: false)
                }

                iPad.splitController.showDetailViewController(navigation, sender: nil)
        }
    }

    /// The screen of the group of `chat` at `place` in the detail column of the iPad: the list of its topics for nil.
    func iPadGroupScreen(of chat: OCTChat, at place: ForumTopicPlace?) -> UIViewController {
        guard let place = place else {
            let list = ForumTopicListController(theme: theme, chat: chat, submanagerGroups: toxManager.groups,
                                                submanagerObjects: toxManager.objects)
            list.delegate = self
            return list
        }
        return ChatGroupController(
                theme: theme,
                chat: chat,
                submanagerGroups: toxManager.groups,
                submanagerObjects: toxManager.objects,
                submanagerFriends: toxManager.friends,
                submanagerChats: toxManager.chats,
                submanagerUser: toxManager.user,
                delegate: self,
                place: place)
    }

    /// KHANDAQ (redesign stage 3, E14): the group dossier; the old settings screen opens from its
    /// "Group settings" row.
    func showGroupInfo(_ chat: OCTChat) {
        let infoController = AirGroupDossierController(
                theme: theme,
                chat: chat,
                submanagerGroups: toxManager.groups,
                submanagerObjects: toxManager.objects,
                submanagerChats: toxManager.chats,
                submanagerFiles: toxManager.files,
                submanagerFriends: toxManager.friends)
        infoController.onOpenFriend = { [weak self] friend in
            self?.openChatWithSenderPublicKey(friend.publicKey)
        }
        // KHANDAQ (redesign v2, MED-29): Show in chat of the gallery opened from the dossier.
        infoController.onOpenChat = { [weak self] chat in
            self?.showChat(chat)
        }

        switch InterfaceIdiom.current() {
            case .iPhone:
                iPhone.chatsInFront().pushViewController(infoController, animated: true)
            case .iPad:
                if let navigation = iPadDetailController()?.navigationController {
                    navigation.pushViewController(infoController, animated: true)
                }
                else {
                    let navigation = KhandaqNavigationController(rootViewController: infoController)
                    iPad.splitController.showDetailViewController(navigation, sender: nil)
                }
        }
    }

    func showGroupInviteAlert(friendNumber: OCTToxFriendNumber, inviteData: Data, groupName: String?) {
        let friendDisplayName = friendDisplayName(for: friendNumber)
        // KHANDAQ (#15): the invited group name can arrive nil or as the literal "(null)"; fall
        // back to the default title instead of showing "(null)" in the alert.
        // KHANDAQ (names, docs/NAMES.md §8): and display-safe.
        let cleanGroupName = groupName != "(null)" ? NameDisplay.text(groupName) : nil
        let resolvedGroupName = KhandaqCommunity.displayName(forInviteData: inviteData) ?? cleanGroupName ?? String(localized: "group_chat_default_title")
        let title = String(localized: "group_invite_alert_title")
        // KHANDAQ (#15): String(localized:) is a custom initializer that ALREADY runs String(format:)
        // on the localized string with the given arguments. The old code called String(localized:)
        // with NO arguments, so its internal format ran "%@ ... %@" with zero args and gave "(null) ... (null)",
        // and the outer String(format:) then had nothing left to fill. Pass the args straight to
        // String(localized:) instead.
        let message = String(localized: "group_invite_alert_message_format", NameDisplay.isolate(friendDisplayName) as NSString,
                                 NameDisplay.isolate(resolvedGroupName) as NSString)

        let alert = UIAlertController(title: title, message: message, preferredStyle: .alert)
        // KHANDAQ (GRP-10, section 4, rules 8 and 9.1): taken with the password objcTox keeps for the group, or with
        // the one typed.
        let take: (String?) -> Void = { [unowned self] typed in
            do {
                let chat = try self.toxManager.groups.joinGroupInvite(fromFriendNumber: friendNumber,
                                                                      invite: inviteData,
                                                                      groupName: groupName,
                                                                      typedPassword: typed)
                DispatchQueue.main.async {
                    self.showChat(chat)
                }
            }
            catch let error as NSError {
                // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 40): a group that banned us here says so by a toast,
                // as the card of an invitation does; any other refusal as before.
                if let line = AirGroupJoinError.invitationBanned(error) {
                    AirToast.show(line, in: self.window)
                }
                else {
                    handleErrorWithType(.acceptGroupInvite, error: error)
                }
            }
        }
        alert.addAction(UIAlertAction(title: String(localized: "group_invite_accept"), style: .default) { _ in
            take(nil)
        })
        alert.addAction(UIAlertAction(title: String(localized: "air_invite_join_password"), style: .default) { _ in
            UIAlertController.presentOverVisible(AirGroupPasswordPrompt.make(kind: .invitation) { typed in
                take(typed)
            })
        })
        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))

        // KHANDAQ (#15): present on the TOP-MOST controller. Presenting directly on the tab bar /
        // split controller silently fails when something is already presented (e.g. an open chat or
        // another sheet), which made invites arrive but show no alert ("просто тишина").
        let base: UIViewController
        switch InterfaceIdiom.current() {
            case .iPhone:
                base = iPhone.tabs
            case .iPad:
                base = iPad.splitController
        }
        var presenter = base
        while let presented = presenter.presentedViewController, !presented.isBeingDismissed {
            presenter = presented
        }
        presenter.present(alert, animated: true, completion: nil)
    }

    func friendPublicKey(for friendNumber: OCTToxFriendNumber) -> String? {
        let friends = toxManager.objects.friends()
        for index in 0..<friends.count {
            if let friend = friends[index] as? OCTFriend, !friend.isInvalidated, friend.friendNumber == friendNumber {
                return friend.publicKey
            }
        }
        return nil
    }

    func friendDisplayName(for friendNumber: OCTToxFriendNumber) -> String {
        let friends = toxManager.objects.friends()
        for index in 0..<friends.count {
            guard let friend = friends[index] as? OCTFriend else {
                continue
            }
            if friend.friendNumber == friendNumber {
                // KHANDAQ (names, docs/NAMES.md §5): cleaned, else "Contact #A1B2C3".
                let name = NameDisplay.contactCleanName(nickname: nil, name: friend.name, publicKey: friend.publicKey)
                return name.isEmpty || name.lowercased() == "null" ? friend.displayName : name
            }
        }
        return String(localized: "group_invite_unknown_friend")
    }

    /// `options`: what Settings should open with after a rebuild (the advanced screen, for one).
    func showSettings(options settingsOptions: CoordinatorOptions?, animated: Bool) {
        switch InterfaceIdiom.current() {
            case .iPhone:
                iPhone.tabs.bringToFront(.settings)
                settingsCoordinator.pushSettings(options: settingsOptions, animated: animated)
            case .iPad:
                primaryIpadControllerShowFriends(iPad.primaryController)
        }
    }

    func showProfile(animated: Bool) {
        switch InterfaceIdiom.current() {
            case .iPhone:
                iPhone.chatsInFront()
                profileCoordinator.pushProfile(animated: animated)
            case .iPad:
                primaryIpadControllerShowProfile(iPad.primaryController)
        }
    }

    /// Brings back a phone screen after a theme reload, without animation.
    func showPhoneScreen(_ screen: IphoneObjects.Screen) {
        switch screen {
            case .air:
                break
            case .contacts:
                iPhone.tabs.bringToFront(.contacts)
            case .calls:
                iPhone.tabs.bringToFront(.calls)
            case .settings:
                showSettings(options: nil, animated: false)
            case .profile:
                showProfile(animated: false)
            case .appearance:
                showSettings(options: SettingsTabCoordinator.appearanceOptions, animated: false)
            case .yourColours:
                showSettings(options: SettingsTabCoordinator.yourColoursOptions, animated: false)
            case .chatWallpaper:
                showSettings(options: SettingsTabCoordinator.chatWallpaperOptions, animated: false)
            case .chats:
                showSettings(options: SettingsTabCoordinator.chatsOptions, animated: false)
        }
    }

    /// The phone's "you" block says how this device is connected. KHANDAQ (iOS return to the network,
    /// docs/NETWORK.md rule 69): online reads connecting while a return is checked (ReturnCheck); `contactsChanged`:
    /// what reads connecting of the contacts changed, and the screens read their rows again.
    func updatePhoneNetworkState(contactsChanged: Bool = false) {
        let state = AirNetworkState(connection: toxManager.user.connectionStatus,
                                    networkReachable: networkReachabilityMonitor.isReachable,
                                    restricted: RestrictedNetworkMode.shared.isRestricted,
                                    checkingAfterReturn: ReturnCheck.shared.selfChecking)
        // Conversations and the Network screen follow it on every device (E4).
        AirSelfNetwork.update(state, contactsChanged: contactsChanged)
        // KHANDAQ (0.2.57): "Connecting" on the band of no network lasts until our node is online.
        AirNetworkNotice.shared.nodeChanged(online: toxManager.user.connectionStatus != .none)
        guard case .iPhone = InterfaceIdiom.current(), let iPhone = iPhone else {
            return
        }
        iPhone.chatsCoordinator.listController?.setNetworkState(state)
    }

    func updateUserStatusView() {
        switch InterfaceIdiom.current() {
            case .iPhone:
                updatePhoneNetworkState()
            case .iPad:
                // Conversations follow our node here too (E4); the iPad keeps its own status view.
                updatePhoneNetworkState()
                iPad.primaryController.userStatus = UserStatus(connectionStatus: toxManager.user.connectionStatus,
                                                               userStatus: toxManager.user.userStatus)
        }
    }

    func updateUserAvatar() {
        switch InterfaceIdiom.current() {
            case .iPhone:
                iPhone.chatsCoordinator.listController?.refreshSelf()
            case .iPad:
                var avatar: UIImage?

                if let avatarData = toxManager.user.userAvatar() {
                    avatar = UIImage(data: avatarData)
                }

                iPad.primaryController.userAvatar = avatar
        }
    }

    func updateUserName() {
        switch InterfaceIdiom.current() {
            case .iPhone:
                iPhone.chatsCoordinator.listController?.refreshSelf()
            case .iPad:
                iPad.primaryController.userName = NameDisplay.clean(toxManager.user.userName())
        }
    }

    func iPadDetailController() -> UIViewController? {
        guard iPad.splitController.viewControllers.count == 2 else {
            return nil
        }

        let controller = iPad.splitController.viewControllers[1]

        if let navigation = controller as? UINavigationController {
            return navigation.topViewController
        }

        return controller
    }

    func rootViewController() -> UIViewController {
        switch InterfaceIdiom.current() {
            case .iPhone:
                return iPhone.tabs
            case .iPad:
                return iPad.splitController
        }
    }

    /// KHANDAQ (redesign v2, C07, as Android's 145651cb5): New call of the Calls tab: the contact picker of the app (the
    /// people offline too, no groups, no Saved Messages); the one chosen opens their conversation, which places the call
    /// (ChatPrivateController.startAudioCallWhenShown). Nothing is called before a person is chosen.
    func pickPersonToCall() {
        let controller = FriendSelectController(submanagerObjects: toxManager.objects)
        controller.delegate = self
        controller.title = String(localized: "air_call_new")
        rootViewController().present(AirPickSheet.around(controller), animated: true, completion: nil)
    }

    /// A file opened in Khandaq goes to a group as a share of one file: refused over the group's cap, asked about when it
    /// would take long, else as it is. KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): into `place`, the
    /// place chosen for a group with topics, nil for a group without; the chat opens as openedFile says.
    func sendOpenedFile(_ filePath: String, toGroup chat: OCTChat, at place: ForumTopicPlace? = nil) {
        let item = ShareInboxItem(type: .file, text: nil, fileName: (filePath as NSString).lastPathComponent, relativePath: nil)
        let payload = ShareInboxPayload(version: 1, createdAt: Date().timeIntervalSince1970, items: [item])
        let opening = ActiveSessionCoordinator.openedFile(to: chat, at: place, groups: toxManager.groups) { topic in
            self.sendSharePayload(payload, to: chat, openedFile: filePath, topic: topic)
        }
        showChat(chat, for: opening)
    }

    /// Sends what was shared into `chat`: a group and a person through the calls of their composers,
    /// Saved Messages kept on this device, as its composer keeps it.
    /// `playsSound`: false when a share goes to several chats, which play one sound for all of them. `openedFile`: the
    /// file of an item that has no place in the inbox (sendOpenedFile). KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md
    /// section 8): `topic`, that of the place chosen for a group with topics, whose block opens its text and which each
    /// of its files carries in its id; nil for General and any other chat.
    func sendSharePayload(_ payload: ShareInboxPayload, to chat: OCTChat, playsSound: Bool = true,
                          openedFile: String? = nil, topic: String? = nil) {
        // KHANDAQ (sounds, 29.11.2026): one message_out for what was shared, however many items it holds.
        var handed = false
        var refusals: [String] = []
        // KHANDAQ (task 24, D2): the files of a share to one group wait for the question of a long send.
        var groupFiles: [String] = []
        // KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 6): copies of the photos and videos that could not be
        // cleaned, and their names, for the question of sending them as files (the share's inbox is cleared before).
        var unprepared: [(copy: URL, name: String, video: Bool)] = []
        for item in payload.items {
            switch item.type {
                case .text:
                    guard let text = item.text?.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty else {
                        continue
                    }
                    handed = true

                    if chat.isSavedMessages {
                        toxManager.objects.addSavedNotes(text, to: chat)
                    }
                    else if chat.isGroup {
                        ActiveSessionCoordinator.sendSharedText(text, toGroup: chat, groups: toxManager.groups,
                                                                topic: topic)
                    }
                    else {
                        sendSharedText(AirTextLimit.messages(of: text), toPerson: chat)
                    }

                case .file:
                    let path = ShareInboxStorage.absolutePath(for: item) ?? openedFile
                    // KHANDAQ (SYS-01): a file the share extension could not read has nothing here; the chat it went
                    // to says so (deliverShare).
                    guard var filePath = path else {
                        continue
                    }
                    // KHANDAQ (task 14, MED-14): a file over the cap of a group is refused before the core takes it,
                    // named, as one from File is; it went to the core, which moved it out of the inbox and refused it.
                    if chat.isGroup, !chat.isSavedMessages,
                       let refusal = AirFileLimits.groupRefusal(forFileAt: filePath, name: item.fileName) {
                        refusals.append(refusal)
                        continue
                    }
                    // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): and one over the cap of a person's file.
                    if !chat.isGroup, !chat.isSavedMessages,
                       let refusal = AirFileLimits.personRefusal(forFileAt: filePath, name: item.fileName) {
                        refusals.append(refusal)
                        continue
                    }
                    // KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 1): a photo or a video shared from another app
                    // goes as media, a clean copy under a name of its own; one that cannot be made does not go. A file
                    // opened in Khandaq ("Open in", no place in the inbox), a document and one whose bytes hold no photo
                    // or video (section 7) go as they are.
                    if !chat.isSavedMessages, item.relativePath != nil,
                       let isVideo = OutgoingMedia.sharedMediaIsVideo(fileName: item.fileName ?? filePath) {
                        // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): its clean copy needs room for it first;
                        // without, it is refused at once with the room it needs.
                        let sharedName = item.fileName ?? (filePath as NSString).lastPathComponent
                        if let size = AirFileLimits.byteCount(atPath: filePath),
                           let words = AirFileLimits.noRoomText(name: sharedName, sizeBytes: size) {
                            refusals.append(words)
                            continue
                        }
                        let prepared = OutgoingMedia.cleanCopy(of: .file(filePath), isVideo: isVideo)
                        if case .ready(let clean) = prepared {
                            filePath = clean.path
                        }
                        else if prepared != .notMedia {
                            let name = item.fileName ?? (filePath as NSString).lastPathComponent
                            if let copy = OutgoingMedia.heldCopy(ofFileAt: filePath, name: item.fileName) {
                                unprepared.append((copy: copy, name: name, video: isVideo))
                            }
                            else {
                                let words = isVideo ? "video_send_preparation_failed" : "error_failed_pick_media"
                                refusals.append(String(localized: words))
                            }
                            continue
                        }
                    }
                    handed = true

                    if chat.isSavedMessages {
                        keepSharedFileInSaved(filePath, fileName: item.fileName ?? (filePath as NSString).lastPathComponent, chat: chat)
                    }
                    else if chat.isGroup {
                        groupFiles.append(filePath)
                    }
                    else {
                        // objcTox may answer from its own queue; the alert belongs on the main one.
                        toxManager.files.sendFile(atPath: filePath, moveToUploads: true, to: chat, failureBlock: { error in
                            DispatchQueue.main.async {
                                handleErrorWithType(.sendFileToFriend, error: error as NSError)
                            }
                        })
                    }
            }
        }

        if !groupFiles.isEmpty {
            // KHANDAQ (task 24, D2, docs/LARGE-FILES.md section 3): to one group they ask first when they would take
            // more than 15 minutes to reach everyone, and the sound of the send comes when they go; a share to several
            // chats sends them at once, as Forward does.
            let send: ([String]) -> Void = { [weak self] paths in
                guard let self = self, !chat.isInvalidated else {
                    return
                }
                // KHANDAQ (GRP-16, rule 60): a topic closed to us while the question waited takes none of them.
                guard !self.closedSince(topic, in: chat) else {
                    AirLongSend.release(paths)
                    return
                }
                ActiveSessionCoordinator.sendGroupFiles(paths, to: chat, groups: self.toxManager.groups, topic: topic)
                if playsSound {
                    AlertAudioPlayer.shared.playMessageSent()
                }
            }
            if playsSound {
                AirLongSend.sendShared(groupFiles, to: chat, groups: toxManager.groups,
                                       root: { [weak self] in self?.rootViewController() }, send: send)
            }
            else {
                send(groupFiles)
            }
            handed = false
        }
        if handed && playsSound {
            AlertAudioPlayer.shared.playMessageSent()
        }
        if !refusals.isEmpty {
            UIAlertController.showWithTitle(String(localized: "error_failed_send_file"), message: refusals.joined(separator: "\n"),
                                            retryBlock: nil)
        }
        if !unprepared.isEmpty {
            offerSharedAsFiles(unprepared, to: chat, topic: topic)
        }
    }

    /// KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 6): the photos and videos of a share that could not be
    /// cleaned: Send sends their copies as files, as they are, as a share's files go to that chat; Cancel removes them.
    /// KHANDAQ (GRP-16, section 8): into `topic` of a group, unless it closed to us meanwhile (rule 60).
    private func offerSharedAsFiles(_ unprepared: [(copy: URL, name: String, video: Bool)], to chat: OCTChat,
                                    topic: String? = nil) {
        let copies = unprepared.map { $0.copy }
        let words = unprepared.contains { $0.video } ? "video_send_preparation_failed" : "error_failed_pick_media"
        let reason = String(localized: words)
        let drop = {
            copies.forEach { try? FileManager.default.removeItem(at: $0.deletingLastPathComponent()) }
        }
        OutgoingMedia.offerAsFiles(copies, names: unprepared.map { $0.name }, reason: reason, send: { [weak self] in
            guard let self = self, !chat.isInvalidated else {
                drop()
                return
            }
            if chat.isGroup {
                guard !self.closedSince(topic, in: chat) else {
                    drop()
                    return
                }
                ActiveSessionCoordinator.sendGroupFiles(copies.map { $0.path }, to: chat,
                                                        groups: self.toxManager.groups, topic: topic)
            }
            else {
                for copy in copies {
                    self.toxManager.files.sendFile(atPath: copy.path, moveToUploads: true, to: chat, failureBlock: { error in
                        DispatchQueue.main.async {
                            handleErrorWithType(.sendFileToFriend, error: error as NSError)
                        }
                    })
                }
            }
            AlertAudioPlayer.shared.playMessageSent()
        }, cancel: drop)
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8, rule 60): whether `topic` of the group of `chat` is
    /// closed to us now, since a share chose it; if so, the files it was to take after a question go nowhere, said as a
    /// file of a share that did not go is.
    private func closedSince(_ topic: String?, in chat: OCTChat) -> Bool {
        guard ForumTopicScreens.closedToUs(topic, in: chat, groups: toxManager.groups) else {
            return false
        }
        UIAlertController.showWithTitle(String(localized: "error_failed_send_file"),
                                        message: String(localized: "air_forum_topic_closed"), retryBlock: nil)
        return true
    }

    /// A text to a person, as its composer sends one, in the parts that each fit a message: with the
    /// wake-up signal ten seconds after the last part, and a part toxcore refuses kept in the chat with
    /// "Retry", as the composer keeps one. Only the first part wakes a person who is offline.
    private func sendSharedText(_ parts: [String], toPerson chat: OCTChat) {
        // Read while the chat is surely valid: the refusal may come after the contact is gone.
        let chatId: String = chat.uniqueIdentifier
        toxManager.chats.sendMessageParts(to: chat, parts: parts, type: .normal, successBlock: { [weak self] _, index in
            guard index == parts.count - 1 else {
                return
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 10) {
                // The contact (and with it the chat) may have been removed in the meantime.
                guard let self = self, !chat.isInvalidated else {
                    return
                }
                self.toxManager.chats.sendMessagePush(to: chat)
            }
        }, failureBlock: { error, index in
            DispatchQueue.main.async {
                guard parts.indices.contains(index) else {
                    return
                }
                let hasPerson = !chat.isInvalidated && chat.friends.firstObject() is OCTFriend
                if !AirFailedSends.shared.keepRefusedShare(parts[index], toChat: chatId, hasPerson: hasPerson) {
                    handleErrorWithType(.sendMessageToFriend, error: error as NSError?)
                }
            }
        })
    }

    /// A shared file kept in Saved Messages: moved out of the inbox into the folder of Saved files.
    private func keepSharedFileInSaved(_ path: String, fileName: String, chat: OCTChat) {
        guard let directory = ChatInputViewManager.savedFilesDirectory() else {
            return
        }
        let destination = directory.appendingPathComponent("\(UUID().uuidString)_\(fileName)")
        guard (try? FileManager.default.moveItem(atPath: path, toPath: destination.path)) != nil else {
            handleErrorWithType(.sendFileToFriend)
            return
        }
        ChatInputViewManager.recordSavedFile(atPath: destination.path, fileName: fileName, to: chat, objects: toxManager.objects)
    }

    func sendFile(_ filePath: String, toChat chat: OCTChat) {
        showChat(chat)

        var refused = false
        toxManager.files.sendFile(atPath: filePath, moveToUploads: true, to: chat, failureBlock: { (error: Error) in
            refused = true
            handleErrorWithType(.sendFileToFriend, error: error as NSError)

        })
        if !refused {
            AlertAudioPlayer.shared.playMessageSent()
        }
    }
}
