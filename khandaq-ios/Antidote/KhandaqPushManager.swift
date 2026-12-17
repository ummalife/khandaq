// Khandaq 0.2 — silent FCM token apply (mirrors Android HelperRelay.apply_notification_token_auto)

import Foundation
import Firebase

/// KHANDAQ (SEC-05): what the app asks of Firebase for its push token. The tests put their own in place: they run
/// inside the app, whose real token they must never touch.
struct PushTokenOps {
    /// Whether Firebase makes a token by itself (kept by Firebase across launches).
    var setAutoInit: (Bool) -> Void
    /// The token Firebase holds now, if any.
    var current: () -> String?
    /// Deletes it; says whether that went.
    var delete: (@escaping (Bool) -> Void) -> Void
    /// Asks for a token, a new one when the last was deleted.
    var fetch: (@escaping (String?) -> Void) -> Void

    static let firebase = PushTokenOps(
        setAutoInit: { on in
            guard FirebaseApp.app() != nil else {
                return
            }
            Messaging.messaging().isAutoInitEnabled = on
        },
        current: {
            return FirebaseApp.app() != nil ? Messaging.messaging().fcmToken : nil
        },
        delete: { done in
            guard FirebaseApp.app() != nil else {
                done(false)
                return
            }
            Messaging.messaging().deleteToken { error in
                done(error == nil)
            }
        },
        fetch: { done in
            guard FirebaseApp.app() != nil else {
                done(nil)
                return
            }
            Messaging.messaging().token { token, _ in
                done(token)
            }
        })
}

final class KhandaqPushManager {
    static let shared = KhandaqPushManager()
    static let appliedTokenKey = "khandaq/fcm-token-applied"

    private weak var toxManager: OCTManager?
    /// What Firebase is asked for the token; a test's own in its place.
    var tokenOps = PushTokenOps.firebase
    /// KHANDAQ (SEC-05): a deletion of the token under way, and a token asked for while it was (Off, then not Off,
    /// before the deletion came back): it is asked for once the deletion is done, so the token given out is never
    /// the one being deleted. On the main queue.
    private var deleting = false
    private var fetchAfterDelete = false

    private init() {
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleFCMToken(_:)),
            name: Notification.Name("FCMToken"),
            object: nil
        )
    }

    func bind(toxManager: OCTManager) {
        self.toxManager = toxManager
        guard FirebaseApp.app() != nil else {
            return
        }
        // KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P6): a start of the route id (at Off too: a revoke still due), by the
        // way of this profile's core.
        KhandaqPushRoutes.shared.started(route: KhandaqRelayRoute.route(of: toxManager.configuration()))
        // KHANDAQ (SEC-05): at Off a token a deletion missed before goes now, at the start of each session.
        guard !OCTPushPreview.ownPushOff else {
            deleteToken()
            return
        }
        DispatchQueue.global(qos: .utility).async { [weak self] in
            let token = Messaging.messaging().fcmToken
            guard let token = token, token.count >= 10 else {
                return
            }
            DispatchQueue.main.async {
                self?.applyNotificationTokenAuto(token)
            }
        }
    }

    func unbind() {
        toxManager = nil
    }

    @objc private func handleFCMToken(_ notification: Notification) {
        guard let token = notification.userInfo?["token"] as? String else {
            return
        }
        applyNotificationTokenAuto(token)
    }

    func applyNotificationTokenAuto(_ token: String) {
        // KHANDAQ (SEC-05): at Off no token is given out, and none is taken as given: leaving Off gives the next.
        guard token.count >= 10, !OCTPushPreview.ownPushOff else {
            return
        }

        let stored = UserDefaults.standard.string(forKey: KhandaqPushManager.appliedTokenKey)
        if token == stored {
            return
        }

        UserDefaults.standard.set(token, forKey: KhandaqPushManager.appliedTokenKey)

        guard let manager = toxManager else {
            return
        }

        // KHANDAQ (task 10, power P2): the push to our own device belongs to Longer Background Mode only.
        if UserDefaultsManager().LongerbgMode {
            manager.chats.sendOwnPush()
        }
        // KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P5): every friend online gets what P4 gives now, and the route id of
        // the old token is asked for anew.
        KhandaqPushRoutes.shared.tokenChanged()
    }

    // MARK: - The level Off (SEC-05)

    /**
     KHANDAQ (SEC-05; docs/DESIGN-spaces.md 9.2, 10; docs/WAKE.md 5.8): the main space at Off registers no push. Its
     contacts get no wake address (OCTPushPreview.ownWakeToken), and the token the address they hold names is deleted,
     so a wake to it reaches no device: iOS shows every push that arrives, and the notification extension cannot hide
     one. A call at Off rings only while the app is online. Leaving Off takes a new token and gives it to the contacts
     online, as a new token always goes. At launch, before Firebase: the main space's level, read before any space
     opens.
     */
    static func launched(mainLevel: NotifyLevel) {
        OCTPushPreview.ownPushOff = mainLevel == .off
    }

    /// Firebase configured: at Off it makes no token and one left from before is deleted; otherwise it makes them.
    func firebaseConfigured() {
        let off = OCTPushPreview.ownPushOff
        tokenOps.setAutoInit(!off)
        if off {
            deleteToken()
        }
    }

    /// The main space's level changed (UserDefaultsManager.notificationLevel; the second space's never comes here).
    func levelChanged(_ level: NotifyLevel) {
        let off = level == .off
        guard off != OCTPushPreview.ownPushOff else {
            return
        }
        OCTPushPreview.ownPushOff = off
        tokenOps.setAutoInit(!off)
        if off {
            // KHANDAQ (SEC-05, R2): no address goes, and the route id is revoked.
            KhandaqPushRoutes.shared.levelOff()
            deleteToken()
            return
        }
        KhandaqPushRoutes.shared.levelOn()
        fetchToken()
    }

    /// A token asked for and given out (applyNotificationTokenAuto), after a deletion under way.
    private func fetchToken() {
        guard !deleting else {
            fetchAfterDelete = true
            return
        }
        tokenOps.fetch { [weak self] token in
            DispatchQueue.main.async {
                guard let token = token else {
                    return
                }
                self?.applyNotificationTokenAuto(token)
            }
        }
    }

    /// The token goes, and with it the address contacts hold; a deletion that does not go is tried again at the next
    /// launch and the next session (the token is still there to be seen).
    private func deleteToken() {
        UserDefaults.standard.removeObject(forKey: KhandaqPushManager.appliedTokenKey)
        fetchAfterDelete = false
        guard !deleting, tokenOps.current() != nil else {
            return
        }
        deleting = true
        tokenOps.delete { [weak self] deleted in
            log(deleted ? "Push: level Off, the token deleted" : "Push: level Off, the token not deleted yet")
            DispatchQueue.main.async {
                guard let self = self else {
                    return
                }
                self.deleting = false
                if self.fetchAfterDelete && !OCTPushPreview.ownPushOff {
                    self.fetchAfterDelete = false
                    self.fetchToken()
                }
            }
        }
    }
}
