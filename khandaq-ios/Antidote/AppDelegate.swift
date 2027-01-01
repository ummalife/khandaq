// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import Firebase
import os

@UIApplicationMain
class AppDelegate: UIResponder, UIApplicationDelegate {
    var window: UIWindow?
    let gcmMessageIDKey = "gcm.message_id"
    var coordinator: AppCoordinator!
    private var pendingOpenURL: URL?
    // Launch options kept from didFinishLaunching until the window scene connects.
    private var pendingLaunchOptions: [UIApplicationLaunchOptionsKey: Any]?
    let callManager = CallManager()
    lazy var providerDelegate: ProviderDelegate = ProviderDelegate(callManager: self.callManager)
    // KHANDAQ (#164): when the app entered background, to decide if the DHT is stale on return.
    private var enteredBackgroundAt: Date?
    static var location_sharing_contact_pubkey: String = "-1"

    class var shared: AppDelegate {
      return UIApplication.shared.delegate as! AppDelegate
    }
    
    // KHANDAQ (SEC-01; DESIGN-spaces.md 7.4): the keys of a hardware keyboard go to the key window, the app's: the
    // lock's own window is not made the key window for them, or a toast or an alert of the app would show over the
    // lock. While a lock asks for its PIN, its PIN screen takes them from here, the end of every chain of responders
    // (where the screen is in the chain itself, its own commands come first).
    override var keyCommands: [UIKeyCommand]? {
        return PinAuthorizationCoordinator.askingPin?.keyCommands
    }

    override func target(forAction action: Selector, withSender sender: Any?) -> Any? {
        if let pin = PinAuthorizationCoordinator.askingPin, pin.takesKey(action) {
            return pin
        }
        return super.target(forAction: action, withSender: sender)
    }

    /// `callerKey` the caller's public key, `callerName` their cleaned local name (ProviderDelegate.incomingCallUpdate).
    func displayIncomingCall(uuid: UUID, callerKey: String?, callerName: String, hasVideo: Bool = false,
                             completion: ((NSError?) -> Void)?) {
      providerDelegate.reportIncomingCall(uuid: uuid, callerKey: callerKey, callerName: callerName, hasVideo: hasVideo,
                                          completion: completion)
    }
    
    func endIncomingCalls() {
        providerDelegate.endIncomingCalls()
    }

    /// The running session's manager, if a profile is open.
    var activeToxManager: OCTManager? {
        guard let runcoord = coordinator?.activeCoordinator as? RunningCoordinator else {
            return nil
        }
        return runcoord.activeSessionCoordinator?.toxManager
    }

    func applicationWillEnterForeground(_ application: UIApplication) {
        os_log("AppDelegate:applicationWillEnterForeground")
        BackgroundStay.shared.came()

        if ToxOptionsRestartScheduler.isRestartInProgress {
            ToxOptionsRestartScheduler.scheduleRestartAttempt()
            return
        }

        if !ToxOptionsRestartScheduler.isRestartInProgress,
           let runcoord = coordinator?.activeCoordinator as? RunningCoordinator,
           let session = runcoord.activeSessionCoordinator,
           let toxManager = session.toxManager {
            // KHANDAQ (task 10, power P5): in front, tox_iterate goes at toxcore's own pace.
            IdleIterationPolicy.apply(to: toxManager, inBackground: false)
            // KHANDAQ (#164): after a real suspension the DHT connections are dead but toxcore only
            // notices via slow timeouts (~2 min before the peer sees us online again). An urgent
            // re-bootstrap (debounced, same call the background-fetch path uses) reconnects in
            // seconds. Skip for quick app switches where the connection is still alive.
            // KHANDAQ (RU wave 1, C5): in front again, the passes go at full speed; slow before, one goes now.
            // docs/NETWORK.md rule 13: offline, coming to the front starts over at once, however short the time away.
            // docs/NETWORK.md rule 67: after more than 30 s away, the relays are checked first.
            let away = enteredBackgroundAt.map { Date().timeIntervalSince($0) }
            AppDelegate.reconnectForReturn(toxManager.bootstrap,
                                           status: toxManager.user.connectionStatus,
                                           away: away)
            toxManager.friends.refreshConnectionStatuses()
            // KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): after more than 30 s away, our node and the
            // contacts toxcore lists online read connecting until somebody is heard from.
            if AppDelegate.backgroundedLong(away) {
                session.checkPresenceAfterReturn()
            }
            // KHANDAQ (task 10, power P2): a push to our own device only serves Longer Background Mode; without it
            // the push woke the app again, for nothing, right after it came to the front.
            if UserDefaultsManager().LongerbgMode {
                toxManager.chats.sendOwnPush()
            }
            // KHANDAQ (re-audit 2026-08-22, K-01): make sure every connected contact has a
            // capability of its own before the URLs go out, then broadcast.
            //
            // Registration is a network round trip and a wait for the relay's challenge push, so it
            // cannot block coming to the foreground. The broadcast below therefore goes out with
            // whatever is ready — nothing at all on the very first run, which is exactly the
            // behaviour that existed before capabilities — and re-broadcasts once registration
            // lands. A contact never waits on the relay to hold a working push URL.
            ensurePushCapabilities(for: session, toxManager: toxManager)
            toxManager.chats.broadcastOwnPushURLToConnectedFriends()
            QaCommandHandler.consumePendingCommands(coordinator: session)
            // KHANDAQ (task 10, power P3): in front again, what waits to go is retried at once.
            MessageDeliveryWatchdog.shared.retryNow()
        }
        enteredBackgroundAt = nil

        coordinator?.processPendingShareIfNeeded()

        os_log("AppDelegate:applicationWillEnterForeground:DidEnterBackground:2:END")
    }

    func applicationDidBecomeActive(_ application: UIApplication) {
        coordinator?.processPendingShareIfNeeded()
    }

    func applicationProtectedDataDidBecomeAvailable(_ application: UIApplication) {
        // A launch before the first unlock could not read the Keychain: the move is done now.
        PushPreviewStore.moveIntoSharedGroup()
    }

    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplicationLaunchOptionsKey: Any]?) -> Bool {
        // KHANDAQ (#248): resolve the app language before a single view exists, so the first frame
        // is already in the right language and layout direction.
        AppLanguage.applyAtLaunch()
        // KHANDAQ (0.2.64): a push preview carries a message as the chat shows it, without the reply and
        // mention markup.
        OCTPushPreview.previewTextSanitizer = { GroupMentionHelper.notificationPreviewText($0) }
        // KHANDAQ (task 19 B): objcTox asks the app whether a group message names our key, before any message comes.
        ChatBadgeBook.installRules()
        // KHANDAQ (GRP-16): objcTox asks the app where a row of a group stands, by the rules of its chat, before a
        // profile opens.
        ForumTopicPlacer.install()
        // KHANDAQ (MSG-47): objcTox asks the app which message a late text of a person quotes, before a profile opens.
        PersonTextQuoteFinder.install()
        // KHANDAQ (names, docs/NAMES.md §3.3): objcTox refuses an own name that breaks a rule of names.
        OwnNameCheck.install()
        // KHANDAQ (task 18, X2): the preview items an earlier version kept in the app's own Keychain group move into
        // the group the push extension reads.
        PushPreviewStore.moveIntoSharedGroup()

        // KHANDAQ (App Review 2.1(a), 2026-10-21): iOS 27 terminates an app built with the current SDK
        // at launch unless it adopts the scene lifecycle (EXC_BREAKPOINT in
        // _UIApplicationEvaluateRuntimeIssueForNoSceneLifecycleAdoption). The window is therefore
        // created on the window scene, in attachWindow(to:connectionOptions:) called by SceneDelegate.
        pendingLaunchOptions = launchOptions
        return true
    }

    /// Creates the app window on its window scene and finishes the launch, as didFinishLaunching
    /// did before the scene lifecycle. Under scenes the URL and the notification of a cold launch
    /// arrive in the connection options, so they are handed to the same code paths as before.
    func attachWindow(to windowScene: UIWindowScene, connectionOptions: UIScene.ConnectionOptions) {
        // KHANDAQ (02.12.2026, inbox #104): AirWindow tells a conversation of what is presented over it.
        let window = AirWindow(windowScene: windowScene)
        // KHANDAQ (inbox #108): the style the app forces on its windows (AppCoordinator) is on the window before its
        // first frame, so the placeholder, its logo and its colors are in the theme chosen in the app from the start.
        window.overrideUserInterfaceStyle = ThemeAppearance.windowInterfaceStyle
        window.backgroundColor = ThemeAppearance.placeholderBackgroundColor
        AppLanguage.applyDirection(to: window)

        let launchPlaceholder = UIStoryboard(name: "LaunchPlaceholderBoard", bundle: Bundle.main)
            .instantiateViewController(withIdentifier: "LaunchPlaceholderController")
        window.rootViewController = launchPlaceholder
        window.makeKeyAndVisible()
        self.window = window

        var launchOptions = pendingLaunchOptions ?? [:]
        pendingLaunchOptions = nil
        // KHANDAQ (links, task 11): a Universal Link that launched the app comes as a user activity.
        if let url = connectionOptions.urlContexts.first?.url ?? KhandaqLinkRouter.webpageURL(in: connectionOptions.userActivities) {
            pendingOpenURL = url
        }
        if let response = connectionOptions.notificationResponse {
            launchOptions[.remoteNotification] = response.notification.request.content.userInfo
        }

        // iOS keeps the launch screen until the scene connects — defer heavy init
        // so the placeholder (logo + spinner) appears immediately.
        let application = UIApplication.shared
        DispatchQueue.main.async { [weak self] in
            self?.finishApplicationLaunch(application, launchOptions: launchOptions)
        }
    }

    private func finishApplicationLaunch(_ application: UIApplication,
                                         launchOptions: [UIApplicationLaunchOptionsKey: Any]?) {
        LaunchRecovery.prepareForLaunch()
        // KHANDAQ (task 18, I8; DESIGN-spaces.md 3.1, 3.3): no space is open at a cold start; what the second space
        // left in the temporary folders when the app ended with it open goes before anything reads them.
        if LockSession.spacesOn {
            SpaceFolders.app.cleanAtStart()
            // KHANDAQ (task 18, I10; DESIGN-spaces.md 9.2, 9.6): the second space's notifications left by an app that
            // ended with it open go; the share inbox is sealed for this app's key from now on.
            SpaceNotifications.removeDelivered()
            SpaceNotifications.registerCategory()
            if let container = ShareInboxStorage.containerURL() {
                ShareInboxSeal.publish(in: container)
            }
        } else if let container = ShareInboxStorage.containerURL() {
            // A key a build with spaces left there would have the extension seal shares this build cannot open.
            ShareInboxSeal.withdraw(in: container)
        }
        log("didFinishLaunchingWithOptions")
        os_log("AppDelegate:didFinishLaunchingWithOptions:start")

        configureLoggingStuff()

        // KHANDAQ (0.2.57): before AppCoordinator, whose session's AutomationCoordinator reads the setting.
        if UserDefaultsManager().applyAutoDownloadDefaultOnce() {
            os_log("AppDelegate:autoDownloadDefault:applied")
        }

        if ProcessInfo.processInfo.arguments.contains("UI_TESTING") {
            // Speeding up animations for UI tests.
            window?.layer.speed = 1000
        }
        #if DEBUG
        ProfileDeviceKey.forgetKeysIfAsked()
        #endif

        coordinator = AppCoordinator(window: window!)
        coordinator.startWithOptions(nil)

        if let url = pendingOpenURL {
            pendingOpenURL = nil
            coordinator.handleInboxURL(url)
        }

        if let notification = launchOptions?[UIApplicationLaunchOptionsKey.localNotification] as? UILocalNotification {
            coordinator.handleLocalNotification(notification)
        }

        if let remoteNotification = launchOptions?[UIApplicationLaunchOptionsKey.remoteNotification] as? [AnyHashable: Any] {
            coordinator.handleNotificationUserInfo(remoteNotification)
        }

        // KHANDAQ (SEC-05): whether contacts get an address, by the main space's level, before anything gives one.
        KhandaqPushManager.launched(mainLevel: UserDefaultsManager().notificationLevel)
        // Firebase + push registration block the main thread; defer until login UI is up.
        DispatchQueue.main.async { [weak self] in
            self?.configureFirebaseAndNotifications(application)
        }
        // HINT: try to go online every 47 minutes
        let bgfetchInterval: TimeInterval = 47 * 60
        application.setMinimumBackgroundFetchInterval(bgfetchInterval)
        os_log("AppDelegate:didFinishLaunchingWithOptions:end")
    }

    func applicationWillTerminate(_ application: UIApplication) {
        log("WillTerminate")
        os_log("AppDelegate:applicationWillTerminate")
    }

    func applicationDidReceiveMemoryWarning(_ application: UIApplication) {
        log("DidReceiveMemoryWarning")
        os_log("AppDelegate:applicationDidReceiveMemoryWarning")
    }

    func applicationDidEnterBackground(_ application: UIApplication) {
        log("DidEnterBackground")
        os_log("AppDelegate:applicationDidEnterBackground:start")
        enteredBackgroundAt = Date()

        if ToxOptionsRestartScheduler.isRestartInProgress {
            os_log("AppDelegate:applicationDidEnterBackground:skip:tox_restart")
            BackgroundStay.shared.left()
            return
        }

        // KHANDAQ (task 10, power P5): in the background, with no call and no file transfer, tox_iterate goes at the idle
        // pace, at toxcore's for 30 s after each event of the core.
        if let toxManager = activeToxManager {
            IdleIterationPolicy.apply(to: toxManager, inBackground: true)
        }

        BackgroundStay.shared.left()

        DispatchQueue.main.asyncAfter(wallDeadline: DispatchWallTime.now() + 15) {
            if ToxOptionsRestartScheduler.isRestartInProgress {
                os_log("AppDelegate:applicationDidEnterBackground:PushSelf:skip:tox_restart")
                return
            }
            if (UserDefaultsManager().LongerbgMode == true) {
                guard let runcoord = self.coordinator?.activeCoordinator as? RunningCoordinator else {
                    os_log("AppDelegate:applicationDidEnterBackground:PushSelf:skip:not_running")
                    return
                }
                guard let toxManager = runcoord.activeSessionCoordinator?.toxManager else {
                    os_log("AppDelegate:applicationDidEnterBackground:PushSelf:skip:no_tox")
                    return
                }
                toxManager.chats.sendOwnPush()
            } else {
                os_log("AppDelegate:applicationDidEnterBackground:PushSelf:longer-bg-mode not active in settings")
            }
        }

        // KHANDAQ (App Review 2.5.4, 2026-09-17): upstream Antidote kept the app alive here by running
        // background location updates for three minutes. App Review rejects "location" in
        // UIBackgroundModes for anything that is not a persistent-location feature, so that keepalive
        // is gone for good; Longer Background Mode relies on the self-push above.
    }

    func application(_ application: UIApplication, performFetchWithCompletionHandler completionHandler: @escaping (UIBackgroundFetchResult) -> Void) {

        log("performFetchWithCompletionHandler:start")
        os_log("AppDelegate:performFetchWithCompletionHandler:start")

        if let runcoord = coordinator?.activeCoordinator as? RunningCoordinator,
           let session = runcoord.activeSessionCoordinator {
            NetworkDiagnosticsLog.log("background_fetch", detail: "rebootstrap")
            IdleIterationPolicy.apply(to: session.toxManager,
                                      inBackground: IdleIterationPolicy.inBackground(application.applicationState))
            ConnectionQualityMonitor.shared.onBootstrapStarted()
            // KHANDAQ (RU wave 1, docs/NETWORK.md rule 13): offline, the fetch starts over at full speed.
            if !ReconnectBackoffCoordinator.shared.startOverIfOffline(.backgroundFetch,
                                                                      status: session.toxManager.user.connectionStatus,
                                                                      bootstrap: session.toxManager.bootstrap) {
                session.toxManager.bootstrap.rebootstrapOnNetworkChange()
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 5) {
                completionHandler(.newData)
                log("performFetchWithCompletionHandler:end")
                os_log("AppDelegate:performFetchWithCompletionHandler:end")
            }
            return
        }

        completionHandler(.noData)
    }

    func application(_ application: UIApplication, didReceive notification: UILocalNotification) {
        coordinator.handleLocalNotification(notification)
    }

    func application(_ app: UIApplication, open url: URL, options: [UIApplicationOpenURLOptionsKey : Any]) -> Bool {
        handleIncomingURL(url)
        return true
    }

    func application(_ application: UIApplication, open url: URL, sourceApplication: String?, annotation: Any) -> Bool {
        handleIncomingURL(url)
        return true
    }

    private func handleIncomingURL(_ url: URL) {
        guard let coordinator = coordinator else {
            pendingOpenURL = url
            return
        }
        coordinator.handleInboxURL(url)
    }

  // Device received notification (legacy callback)
  //
  func application(_ application: UIApplication,
                   didReceiveRemoteNotification userInfo: [AnyHashable: Any]) {
    if let messageID = userInfo[gcmMessageIDKey] {
      log("Message ID: \(messageID)")
    }
  }

  // tells the app that a remote notification arrived that indicates there is data to be fetched.
  // ios 7+
  //
  func application(_ application: UIApplication,
                   didReceiveRemoteNotification userInfo: [AnyHashable: Any],
                   fetchCompletionHandler completionHandler: @escaping (UIBackgroundFetchResult)
                     -> Void) {
    // KHANDAQ (re-audit 2026-08-22, K-01): a push-capability registration challenge, not a wake.
    //
    // This is the proof that makes per-contact capabilities registrable at all: the relay pushes a
    // nonce to the FCM token, and only the device that owns that registration receives it. It is
    // data-only and must stay invisible — returning immediately keeps it from waking the Tox
    // service or spending the 25-second background budget below on a message that does not exist.
    if KhandaqPush.handleRegistrationChallenge(userInfo: userInfo) {
      os_log("AppDelegate:push capability challenge received")
      completionHandler(.noData)
      return
    }

    if let messageID = userInfo[gcmMessageIDKey] {
      log("Message ID: \(messageID)")
    }

    os_log("AppDelegate:didReceiveRemoteNotification:start")
    // KHANDAQ (task 10, power P5): a wake in the background takes the idle pace, unless a call or a file transfer
    // is on; each event of the core holds toxcore's own pace 30 s.
    if !ToxOptionsRestartScheduler.isRestartInProgress, let toxManager = activeToxManager {
        IdleIterationPolicy.apply(to: toxManager,
                                  inBackground: IdleIterationPolicy.inBackground(application.applicationState))
    }
    // KHANDAQ (push wake): reconnect first. After a long sleep the old connections are dead, and
    // toxcore notices only through timeouts far longer than this handler has, so waiting alone rarely
    // got the message. In the foreground the reconnect watchdogs already look after the connection,
    // unless a restricted network slowed them (RU wave 1, C5). KHANDAQ (task 10, power P1): only when our
    // node is offline or slept more than 2 minutes (reconnectForWake).
    if application.applicationState != .active || RestrictedNetworkMode.shared.isSlow,
       !ToxOptionsRestartScheduler.isRestartInProgress,
       let toxManager = activeToxManager {
        AppDelegate.reconnectForWake(toxManager.bootstrap, status: toxManager.user.connectionStatus)
    }
    // KHANDAQ (task 10, power P3): a push wake retries at once what waits to go.
    if !ToxOptionsRestartScheduler.isRestartInProgress, activeToxManager != nil {
        MessageDeliveryWatchdog.shared.retryNow()
    }
    // KHANDAQ (task 10, power P1): the wake ends once the sender's message is in and all is quiet for 3 s, or after 25
    // of the 30 s iOS gives, as before (PushWakeRule).
    if !ToxOptionsRestartScheduler.isRestartInProgress, let toxManager = activeToxManager {
        // KHANDAQ (task 57): the text the push tells of stands in its chat before it comes over Tox; with the app in
        // front, where no notification shows, its row is heard as a message that comes (PushRowRings).
        PushRowImport.shared.take(userInfo: userInfo, front: application.applicationState == .active)
        PushWakeWatch.begin(manager: toxManager, userInfo: userInfo, completion: completionHandler)
        return
    }
    DispatchQueue.main.asyncAfter(deadline: .now() + PushWakeRule.cap) {
        completionHandler(UIBackgroundFetchResult.newData)
        os_log("AppDelegate:didReceiveRemoteNotification:end")
    }
  }

  /// KHANDAQ (push wake): the urgent re-bootstrap a background fetch and the return from the background
  /// use (debounced in objcTox), logged as a wake. KHANDAQ (RU wave 1, C5): on a restricted network the
  /// passes go at full speed again first, or the slow pace would skip this one. docs/NETWORK.md rule 13:
  /// with our node offline (`status`), the wake starts over: the backoff counts from nothing, and no relay
  /// rests unless the rests were cleared less than 5 minutes ago. KHANDAQ (task 10, power P1): online, the
  /// wake reconnects only after a sleep of more than 2 minutes, which the iterate times tell
  /// (PushWakeRule.reconnects); after a shorter one the connections still hold.
  static func reconnectForWake(_ bootstrap: OCTSubmanagerBootstrap,
                               status: OCTToxConnectionStatus,
                               restricted: RestrictedNetworkMode = .shared,
                               coordinator: ReconnectBackoffCoordinator = .shared) {
    let offline = status == .none
    bootstrap.collectWakeDiagnostics { relays, iterate in
      NetworkDiagnosticsLog.log("push_wake", detail: AppDelegate.wakeDetail(status: status, relays: relays, iterate: iterate))
      guard !offline else {
        return
      }
      restricted.resume(.pushWake)
      let slept = PushWakeRule.sleep(before: iterate)
      guard PushWakeRule.reconnects(status: status, slept: slept) else {
        NetworkDiagnosticsLog.log("push_wake_reconnect", detail: "skipped: online, slept less than 2 minutes")
        return
      }
      ConnectionQualityMonitor.shared.onBootstrapStarted()
      bootstrap.rebootstrapOnNetworkChange()
    }
    guard offline else {
      return
    }
    ConnectionQualityMonitor.shared.onBootstrapStarted()
    coordinator.startOverIfOffline(.pushWake, status: status, bootstrap: bootstrap, restricted: restricted)
  }

  /// More than 30 s away from the screen (`away`; nil: not known): what toxcore lists connected may have died while the
  /// app was suspended or the device slept. The relays are checked (docs/NETWORK.md rule 67), and our node and the
  /// contacts read connecting until somebody is heard from (rule 69).
  static func backgroundedLong(_ away: TimeInterval?) -> Bool {
    return away.map { $0 > 30 } ?? false
  }

  /// The return to the screen from the background, `away` seconds after the app went there (nil: not known).
  /// docs/NETWORK.md rule 67: after more than 30 s away, our node online or not, the relays are checked first: toxcore
  /// forgets their stalls and pings each connected one, and for 15 s a pass takes no word of toxcore's that our node is
  /// online, as the relays it lists connected may have died while the app was suspended or the device slept.
  /// docs/NETWORK.md rule 13: offline, the passes start over at once, however short the time away. Online, they go at
  /// full speed again (RU wave 1, C5), and a pass runs now after more than 30 s away or when they went slow (#164).
  static func reconnectForReturn(_ bootstrap: OCTSubmanagerBootstrap,
                                 status: OCTToxConnectionStatus,
                                 away: TimeInterval?,
                                 restricted: RestrictedNetworkMode = .shared,
                                 coordinator: ReconnectBackoffCoordinator = .shared) {
    let backgroundedLong = AppDelegate.backgroundedLong(away)
    if backgroundedLong {
      bootstrap.checkRelaysAfterReturn()
    }
    let startedOver = coordinator.startOverIfOffline(.foreground, status: status, bootstrap: bootstrap,
                                                     restricted: restricted)
    guard !startedOver else {
      return
    }
    let wasSlow = restricted.resume(.foreground)
    if backgroundedLong || wasSlow {
      bootstrap.rebootstrapOnNetworkChange()
    }
  }

  /// KHANDAQ (RU wave 1): how a wake found our node, no address: its status, which chose the wake's path, the relays
  /// toxcore lists for our own connections, and how tox_iterate ran. After a long sleep toxcore can still say online:
  /// its clock counts the sleep (docs/NETWORK.md rule 65), but a relay that died meanwhile goes only once its next ping
  /// is unanswered. The wake then takes the online path, where 3 relays listed let no pass add one (rule 10). The loop
  /// runs again as the app thaws, before the wake gets to look, so the pause it came out of tells the sleep, and how
  /// much of it the device was awake.
  static func wakeDetail(status: OCTToxConnectionStatus, relays: Int, iterate: OCTToxIterateTimes) -> String {
    let duration = NetworkDiagnosticsReport.duration
    let sinceIterate = iterate.sinceLast < 0 ? "never" : duration(iterate.sinceLast)
    var detail = "status=\(NetworkDiagnosticsReport.connectionName(status)) relays=\(relays) since_iterate=\(sinceIterate)"
    if iterate.lastPause > 0 {
      detail += " last_pause=\(duration(iterate.lastPause))"
        + " last_pause_awake=\(duration(iterate.lastPauseAwake))"
        + " last_pause_ago=\(duration(iterate.sinceLastPause))"
    } else {
      detail += " last_pause=none"
    }
    return detail
  }

  // APNs failed to register the device for push notifications
  //
  func application(_ application: UIApplication,
                   didFailToRegisterForRemoteNotificationsWithError error: Error) {
    log("Unable to register for remote notifications: \(error.localizedDescription)")
  }

  func application(_ application: UIApplication,
                   didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
    log(PushTokenLog.apnsTokenReceived(deviceToken))
    os_log("AppDelegate:didRegisterForRemoteNotificationsWithDeviceToken")
  }
}

@available(iOS 10, *)
extension AppDelegate: UNUserNotificationCenterDelegate {

  // determine what to do if app is in foreground when a notification is coming
  // ios 10+ UNUserNotificationCenterDelegate method
  //
  func userNotificationCenter(_ center: UNUserNotificationCenter,
                              willPresent notification: UNNotification,
                              withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions)
                                -> Void) {
    let userInfo = notification.request.content.userInfo
    // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a text a push tells of stands in its chat
    // at once, with the app in front too; there, where this notification does not show, its row is heard as a message
    // that comes, once (PushRowRings, docs/SOUNDS.md rules 1 and 3).
    PushRowImport.shared.take(userInfo: userInfo, front: UIApplication.shared.applicationState == .active)

    if let messageID = userInfo[gcmMessageIDKey] {
      log("Message ID: \(messageID)")
    }
    if UIApplication.shared.applicationState == .active {
      // KHANDAQ (sounds, 29.11.2026): in front the app rings itself, once, as the message comes over Tox: the
      // push of the same message would ring a second time, in the chat open on screen too, and past the burst
      // limit and a call (docs/SOUNDS.md, rules 3, 4 and 6). KHANDAQ (SEC-05, 30.12.2026; docs/WAKE.md 2.1 P9):
      // with the second space open, a wake it places as the main space's posts that space's generic
      // notification, which shows here; nothing else of a push does (SpaceWake.front).
      completionHandler(SpaceWake.front(userInfo))
    } else if #available(iOS 14.0, *) {
      completionHandler([.banner, .sound, .badge])
    } else {
      completionHandler([.alert, .sound, .badge])
    }
  }

  // Process and handle the user's response to a delivered notification.
  // ios 10+ UNUserNotificationCenterDelegate method
  //
  func userNotificationCenter(_ center: UNUserNotificationCenter,
                              didReceive response: UNNotificationResponse,
                              withCompletionHandler completionHandler: @escaping () -> Void) {
    let userInfo = response.notification.request.content.userInfo

    if let messageID = userInfo[gcmMessageIDKey] {
      log("Message ID: \(messageID)")
    }
    coordinator.handleNotificationUserInfo(userInfo)
    completionHandler()
  }

}

private extension AppDelegate {
    func configureLoggingStuff() {
        DDLog.add(DDASLLogger.sharedInstance())
        // DDLog.add(DDTTYLogger.sharedInstance())
    }

    func configureFirebaseAndNotifications(_ application: UIApplication) {
        guard FirebaseApp.app() == nil else {
            return
        }

        guard Bundle.main.path(forResource: "GoogleService-Info", ofType: "plist") != nil else {
            log("Firebase: GoogleService-Info.plist missing, skipping")
            return
        }

        FirebaseApp.configure()
        // KHANDAQ (SEC-05): at Off Firebase makes no token, and one left from before is deleted.
        KhandaqPushManager.shared.firebaseConfigured()
        Messaging.messaging().delegate = self

        if #available(iOS 10.0, *) {
            UNUserNotificationCenter.current().delegate = self

            let authOptions: UNAuthorizationOptions = [.alert, .badge, .sound]
            // KHANDAQ (10.12.2026, SYS-06): the window of a new version does not follow the system's question.
            NotificationCoordinator.whenTheSystemAsks {
                UNUserNotificationCenter.current().requestAuthorization(
                    options: authOptions,
                    completionHandler: { _, _ in }
                )
            }
        } else {
            let settings: UIUserNotificationSettings =
                UIUserNotificationSettings(types: [.alert, .badge, .sound], categories: nil)
            application.registerUserNotificationSettings(settings)
        }

        application.registerForRemoteNotifications()
    }
}

extension AppDelegate: MessagingDelegate {
  func messaging(_ messaging: Messaging, didReceiveRegistrationToken fcmToken: String?) {
    log(PushTokenLog.fcmTokenReceived(fcmToken))

    let dataDict: [String: String] = ["token": fcmToken ?? ""]
    NotificationCenter.default.post(
      name: Notification.Name("FCMToken"),
      object: nil,
      userInfo: dataDict
    )
  }
}

extension AppDelegate {
    /// Issue and register one capability per connected contact, then re-publish.
    ///
    /// Deliberately limited to CONNECTED contacts: a capability is only useful once the contact can
    /// receive the URL carrying it, and registering for a contact who has been offline for months
    /// would put a row in the relay for a relationship nothing is using. Offline contacts pick one
    /// up the next time both sides are up.
    func ensurePushCapabilities(for session: ActiveSessionCoordinator, toxManager: OCTManager) {
        // KHANDAQ (task 18, I8; DESIGN-spaces.md 10): the second space registers no push until R2.
        // KHANDAQ (SEC-05): nor the main space at Off.
        guard let ownToken = OCTPushPreview.ownWakeToken(Messaging.messaging().fcmToken), !ownToken.isEmpty else {
            return
        }
        // Indexed, not filter/map: Results is this app's own thin wrapper over RLMResults and is
        // not a Swift Sequence, so the functional forms do not exist on it. The predicate does the
        // filtering in Realm, which is also where it belongs.
        guard let objects = session.toxManager?.objects else { return }
        let results = objects.friends(predicate: NSPredicate(format: "isConnected == YES"))
        var connected: [String] = []
        for i in 0..<results.count {
            connected.append(results[i].publicKey)
        }
        guard !connected.isEmpty else { return }

        // The way of this profile's core (KHANDAQ NET-02): through its proxy, or nowhere while its network is held.
        let route = KhandaqRelayRoute.route(of: toxManager.configuration())
        let group = DispatchGroup()
        var issuedAny = false
        for publicKey in connected {
            if KhandaqPush.capability(forFriend: publicKey, ownToken: ownToken) != nil {
                continue
            }
            group.enter()
            KhandaqPush.issueCapability(forFriend: publicKey, ownToken: ownToken, route: route) { cap in
                if cap != nil { issuedAny = true }
                group.leave()
            }
        }
        group.notify(queue: .main) {
            guard issuedAny else { return }
            // Now that the URLs would carry a capability, send them again.
            toxManager.chats.broadcastOwnPushURLToConnectedFriends()
        }
    }
}

// Convenience AppWide Simple Alert
extension AppDelegate {
    func alert(_ title: String, _ msg: String? = nil) {
        os_log("AppDelegate:alert")
        let cnt = UIAlertController(title: title, message: msg, preferredStyle: .alert)
        cnt.addAction(UIAlertAction(title: "Ok", style: .default, handler: { [weak cnt] act in
            cnt?.dismiss(animated: true, completion: nil)
        }))

        // guard let vc = AppDelegate.topViewController() else { return }
        // vc.present(cnt, animated: true, completion: nil)
    }
}

extension Date {
    var millisecondsSince1970: Int64 {
        Int64((self.timeIntervalSince1970 * 1000.0).rounded())
    }

    init(milliseconds: Int64) {
        self = Date(timeIntervalSince1970: TimeInterval(milliseconds) / 1000)
    }
}

/// KHANDAQ (App Review 2.1(a), 2026-10-21): the app's single window scene (declared in the
/// UIApplicationSceneManifest of Antidote-Info.plist). Once scenes are adopted UIKit stops calling
/// the UIApplicationDelegate lifecycle and open-URL callbacks, so they are forwarded to AppDelegate
/// unchanged.
class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?
    // The pre-scene lifecycle never called applicationWillEnterForeground on a cold launch,
    // while sceneWillEnterForeground also fires for the first appearance.
    private var hasEnteredBackground = false

    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options connectionOptions: UIScene.ConnectionOptions) {
        guard let windowScene = scene as? UIWindowScene else { return }
        AppDelegate.shared.attachWindow(to: windowScene, connectionOptions: connectionOptions)
        window = AppDelegate.shared.window
    }

    func sceneWillEnterForeground(_ scene: UIScene) {
        // KHANDAQ (iOS return to the network, docs/NETWORK.md rule 66): every return to the screen, the first of a run
        // too, with toxcore's status of our node as it comes.
        let manager = ActiveSessionCoordinator.sharedToxManagerForReconnect()
        ReturnMeter.shared.cameToFront(status: manager?.user.connectionStatus ?? OCTToxConnectionStatus.none)
        // KHANDAQ (task 15): the update check, after the launch's own work (docs/UPDATES.md section 6). When one is due
        // it is scheduled 60 to 180 s on the first time in a run, 3 to 10 s on after a return from the background.
        DispatchQueue.main.async {
            UpdateFlow.shared.foreground()
        }
        guard hasEnteredBackground else { return }
        hasEnteredBackground = false
        AppDelegate.shared.applicationWillEnterForeground(UIApplication.shared)
    }

    func sceneDidBecomeActive(_ scene: UIScene) {
        AppDelegate.shared.applicationDidBecomeActive(UIApplication.shared)
    }

    func sceneDidEnterBackground(_ scene: UIScene) {
        hasEnteredBackground = true
        ReturnMeter.shared.wentToBackground()
        // KHANDAQ (10.12.2026, SYS-06): the next return is a new visit of the window of a new version.
        UpdateFlow.shared.background()
        AppDelegate.shared.applicationDidEnterBackground(UIApplication.shared)
    }

    func scene(_ scene: UIScene, openURLContexts URLContexts: Set<UIOpenURLContext>) {
        for context in URLContexts {
            _ = AppDelegate.shared.application(UIApplication.shared, open: context.url, options: [:])
        }
    }

    /// KHANDAQ (links, task 11): a Universal Link (https://khandaq.org/<kind>#<body>) to a running app.
    func scene(_ scene: UIScene, continue userActivity: NSUserActivity) {
        if let url = KhandaqLinkRouter.webpageURL(in: [userActivity]) {
            _ = AppDelegate.shared.application(UIApplication.shared, open: url, options: [:])
        }
    }
}
