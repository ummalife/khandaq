// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CallKit
import Foundation
import UserNotifications

/**
 KHANDAQ (task 18, I10; docs/DESIGN-spaces.md 9.2, 9.3, 9.6): the notifications of the second space. They exist only
 while it is open (no push until R2), by its own level (Off at first, its settings), under a category whose hidden
 preview is "Khandaq", "New message", so that where the phone hides previews on its lock screen (the system's default,
 When Unlocked) nothing of it shows there; with the system set to always show previews, iOS shows them, and the app
 cannot mark one notification private. Each carries the tag of the open space: it opens a chat only in that space, a
 notification of the main space opens nothing in it, and they are removed when it closes, and at the next start if the
 app ended with it open. The icon's badge stays the main space's (9.3).
 */
enum SpaceNotifications {
    /// The key of the tag in a notification's userInfo; the main space's notifications have none.
    static let tagKey = PushSpaceKeys.tagKey
    /// The tag of a push the extension found the second space's (no session to name).
    static let pushTag = PushSpaceKeys.pushTag
    static let categoryIdentifier = PushSpaceKeys.categoryIdentifier

    /// The category of the second space's notifications: their preview hidden as "New message" where the phone hides
    /// previews. Added to those the app has, once.
    static func registerCategory(center: UNUserNotificationCenter = .current()) {
        center.getNotificationCategories { categories in
            guard !categories.contains(where: { $0.identifier == categoryIdentifier }) else {
                return
            }
            let category = UNNotificationCategory(identifier: categoryIdentifier, actions: [], intentIdentifiers: [],
                                                  hiddenPreviewsBodyPlaceholder: String(localized: "push_preview_new_message"),
                                                  options: [])
            center.setNotificationCategories(categories.union([category]))
        }
    }

    /// The content of a notification of the open second space: the body the level gave, its sound, its tag.
    static func content(body: String, userInfo: [String: String], soundName: String?, tag: String) -> UNMutableNotificationContent {
        let content = UNMutableNotificationContent()
        content.body = body
        var info: [AnyHashable: Any] = userInfo
        info[tagKey] = tag
        content.userInfo = info
        content.categoryIdentifier = categoryIdentifier
        content.threadIdentifier = tag
        if let soundName = soundName {
            content.sound = UNNotificationSound(named: soundName)
        }
        return content
    }

    /// A notification of the open second space, posted now.
    static func post(body: String, userInfo: [String: String], soundName: String?) {
        guard let open = OpenSpace.current else {
            return
        }
        let request = UNNotificationRequest(identifier: UUID().uuidString,
                                            content: content(body: body, userInfo: userInfo, soundName: soundName,
                                                             tag: open.tag),
                                            trigger: nil)
        UNUserNotificationCenter.current().add(request, withCompletionHandler: nil)
    }

    /// Whether a notification tapped belongs to the space open now: an untagged one to the main space, a tagged one to
    /// the second space's session that posted it (or the second space's push).
    static func belongsToLive(_ userInfo: [AnyHashable: Any], open: OpenSpace? = OpenSpace.current) -> Bool {
        let tag = userInfo[tagKey] as? String
        guard let open = open else {
            return tag == nil
        }
        return tag == open.tag || tag == pushTag
    }

    /// The identifiers of the delivered notifications of a second space, whatever its session.
    static func taggedIdentifiers(_ delivered: [(identifier: String, userInfo: [AnyHashable: Any])]) -> [String] {
        return delivered.filter { $0.userInfo[tagKey] != nil }.map { $0.identifier }
    }

    /// The second space's delivered notifications removed (its close; a start after the app ended with it open), from
    /// the app's notification center, or from a test's own.
    static func removeDelivered(center: DeliveredCenter = UNUserNotificationCenter.current()) {
        center.listDelivered { delivered in
            let identifiers = taggedIdentifiers(delivered)
            if !identifiers.isEmpty {
                center.removeDeliveredNotifications(withIdentifiers: identifiers)
            }
        }
    }
}

/// KHANDAQ (SEC-05, I5, 26.12.2026): what SpaceNotifications.removeDelivered asks of a notification center: the
/// delivered notifications, each by its identifier and userInfo, and their removal. The app's center gives them as it
/// did; a test hands one of its own, as the simulator delivers nothing to an app the test gave no permission.
protocol DeliveredCenter {
    func listDelivered(_ done: @escaping ([(identifier: String, userInfo: [AnyHashable: Any])]) -> Void)
    func removeDeliveredNotifications(withIdentifiers identifiers: [String])
}

extension UNUserNotificationCenter: DeliveredCenter {
    func listDelivered(_ done: @escaping ([(identifier: String, userInfo: [AnyHashable: Any])]) -> Void) {
        getDeliveredNotifications { delivered in
            done(delivered.map { ($0.request.identifier, $0.request.content.userInfo) })
        }
    }
}

/// KHANDAQ (SEC-05, 30.12.2026; docs/WAKE.md 2.1 P9): where SpaceWake posts a notification: the app's notification
/// center, or a test's own, as the simulator delivers nothing to an app the test gave no permission.
protocol PostingCenter {
    func post(_ request: UNNotificationRequest)
}

extension UNUserNotificationCenter: PostingCenter {
    func post(_ request: UNNotificationRequest) {
        add(request, withCompletionHandler: nil)
    }
}

/// KHANDAQ (SEC-05, 30.12.2026; docs/WAKE.md 2.1 P9): what a phone shows of a wake, by the levels of its spaces and the
/// space whose key M opened the wake's preview. The step of the tests: nothing, whatever the wake.
enum WakePlacing {
    /// The space whose M opened a wake's preview.
    enum Space {
        case main
        case second
    }

    /// Whose notification a wake becomes, if any, by the names of the vectors.
    enum Shows: String {
        case nothing
        case main
        case second
        case genericMain = "generic-main"
        case genericSecond = "generic-second"
    }

    static func place(main: NotifyLevel, second: NotifyLevel?, opensUnder: Space?) -> Shows {
        return .nothing
    }
}

/// KHANDAQ (SEC-05, 30.12.2026; docs/WAKE.md 2.1 P9): what a push that comes while the app is active shows with the
/// second space open. The step of the tests: nothing, and nothing is posted, as before.
enum SpaceWake {
    static let markKey = "khq_wk"
    static let mainIdentifier = "org.khandaq.wake.main"

    static func front(_ userInfo: [AnyHashable: Any], center: PostingCenter = UNUserNotificationCenter.current(),
                      sounds: AlertAudioPlayer = .shared) -> UNNotificationPresentationOptions {
        return []
    }

    static func mainSound(record: PushNotifyRecord?, inCall: Bool, busyQuiet: Bool, lastChatSoundAt: Date?,
                          now: Date = Date()) -> ChatSoundDecision {
        return ChatSoundDecision()
    }
}

/// KHANDAQ (SEC-05; DESIGN-spaces.md 9.4): where a call that came in keeps who calls to itself (SpaceCalls.kept).
enum CallerKept: Equatable {
    /// Named on CallKit and on the call screen: No text and Normal.
    case nowhere
    /// "Incoming call" on CallKit, and on the call screen while the app's lock is up; named past the lock: the main
    /// space at No sender name, and at Off, which never shows more.
    case overLock
    /// "Incoming call" on CallKit and on the call screen, lock or not: the second space at No sender name.
    case everywhere

    /// Whether CallKit names who calls.
    var callKitNames: Bool {
        return self == .nowhere
    }

    /// Whether the call screen names who calls, `lockUp` whether the app's lock is up over it.
    func screenNames(lockUp: Bool) -> Bool {
        switch self {
            case .nowhere:
                return true
            case .overLock:
                return !lockUp
            case .everywhere:
                return false
        }
    }
}

/**
 KHANDAQ (task 18, I10; DESIGN-spaces.md 9.4): calls of the second space while it is open. CallKit keeps them out of
 the phone's Recents; what CallKit and the call screen show of a caller follows its level: at Off no ring (a missed call
 in its log), at No text the name, at No sender name "Incoming call" without a name, at Normal the name. The main
 space's calls ring as before. KHANDAQ (SEC-05): at its No sender name, and at Off, which never shows more, CallKit
 says "Incoming call", and so does the call screen while the app's lock is up; past the lock it names the caller as
 before.
 */
enum SpaceCalls {
    /// CallKit set for the space open now.
    static func configure() {
        AppDelegate.shared.providerDelegate.configure(inRecents: OpenSpace.current == nil)
    }

    /// KHANDAQ (SEC-05; DESIGN-spaces.md 9.4): where a call that comes now keeps who calls to itself, at `level`, the
    /// level of the space it comes to, `secondSpace` whether that is the open second space; nil where it does not
    /// ring: the second space at Off. The main space rings at every level, and its Off shows no more than its No
    /// sender name.
    static func kept(level: NotifyLevel, secondSpace: Bool) -> CallerKept? {
        guard secondSpace else {
            let shown = (level == .off ? NotifyLevel.noSender : level).shown(.call)
            return shown?.title == .khandaq ? .overLock : .nowhere
        }
        guard let shown = level.shown(.call, secondSpace: true) else {
            return nil
        }
        return shown.title == .khandaq ? .everywhere : .nowhere
    }

    /// What a call of the open second space shows of its caller at `level`; nil at Off: it does not ring.
    static func callerShown(name: String, level: NotifyLevel) -> String? {
        guard let kept = kept(level: level, secondSpace: true) else {
            return nil
        }
        return kept.callKitNames ? name : String(localized: "air_call_incoming")
    }

    /// KHANDAQ (CALL-04): what CallKit shows of the person our call goes to: their name, but in the open second space
    /// (`secondSpaceLevel` its level, nil in the main space) only where the level shows a caller's name, else the
    /// app's name, as its call bar and the lock screen show it.
    static func calleeShown(name: String, secondSpaceLevel level: NotifyLevel?) -> String {
        guard let level = level else {
            return name
        }
        guard let shown = level.shown(.call, secondSpace: true), shown.title != .khandaq else {
            return "Khandaq"
        }
        return name
    }
}
