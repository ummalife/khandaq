// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import UIKit
import UserNotifications

/// KHANDAQ (task 31, docs/AUTO-DELETE.md 6.8 and 7.3): when the messages whose end came go from this device, and what
/// goes with them that objcTox does not hold. objcTox deletes them at their end while the app runs (one timer for the
/// nearest end, OCTSubmanagerChats.sweepAutoDelete); here they go also at each start, before the chat list shows, and when
/// the app comes to the front, as iOS lets the app run only then. Their notifications go with them: the ones the app
/// posted (`khq_ad`) and the push previews the phone showed while the app was not running (`khq_ev`).
final class AutoDeleteSweeper {
    static let shared = AutoDeleteSweeper()

    /// The key of the event of a message in the notification the app posts for it (NotificationCoordinator).
    static let eventUserInfoKey = "khq_ad"

    private var observers: [NSObjectProtocol] = []
    /// The session's auto-delete, for the screens that have no chats submanager of their own (a group's settings).
    private(set) weak var book: OCTAutoDeleteBook?

    /// From the start of a session to its end: the messages due go now, and again whenever the app comes to the front.
    func start(chats: OCTSubmanagerChats, center: NotificationCenter = .default) {
        stop()
        book = chats.autoDelete
        observers.append(center.addObserver(forName: .octAutoDeleteDidRemoveMessages, object: nil, queue: .main) { note in
            let keys = note.userInfo?[kOCTAutoDeleteRemovedEventKeysKey] as? [String] ?? []
            AutoDeleteSweeper.withdrawNotifications(ofEvents: keys)
        })
        observers.append(center.addObserver(forName: .UIApplicationWillEnterForeground, object: nil, queue: .main) { [weak chats] _ in
            chats?.sweepAutoDelete?()
        })
        observers.append(center.addObserver(forName: .UIApplicationDidBecomeActive, object: nil, queue: .main) { [weak chats] _ in
            chats?.sweepAutoDelete?()
        })
        chats.sweepAutoDelete?()
    }

    func stop() {
        observers.forEach { NotificationCenter.default.removeObserver($0) }
        observers = []
        book = nil
    }

    /// The delivered notifications of these events: the push previews (`khq_ev`) and the app's own (`khq_ad`).
    static func withdrawnIdentifiers(ofEvents keys: Set<String>, delivered: [(identifier: String, userInfo: [AnyHashable: Any])]) -> [String] {
        guard !keys.isEmpty else {
            return []
        }
        return delivered.compactMap { item in
            let event = (item.userInfo["khq_ev"] as? String) ?? (item.userInfo[eventUserInfoKey] as? String)
            return event.map { keys.contains($0) } == true ? item.identifier : nil
        }
    }

    static func withdrawNotifications(ofEvents keys: [String], center: UNUserNotificationCenter = .current()) {
        let wanted = Set(keys)
        guard !wanted.isEmpty else {
            return
        }
        center.getDeliveredNotifications { delivered in
            let ids = withdrawnIdentifiers(ofEvents: wanted,
                                           delivered: delivered.map { ($0.request.identifier, $0.request.content.userInfo) })
            if !ids.isEmpty {
                center.removeDeliveredNotifications(withIdentifiers: ids)
            }
        }
    }

    /// Whether a message is past its end now: no screen, list, search, notification or count shows it, whether it went
    /// yet or not.
    static func isHidden(_ message: OCTMessageAbstract?, now: Date = Date()) -> Bool {
        return OCTAutoDeleteBook.isHidden(message, atMs: Int64(now.timeIntervalSince1970 * 1000))
    }

    /// `predicate`, less the messages past their end now.
    static func shown(_ predicate: NSPredicate, now: Date = Date()) -> NSPredicate {
        return NSCompoundPredicate(andPredicateWithSubpredicates: [
            predicate, OCTAutoDeleteBook.shownPredicate(atMs: Int64(now.timeIntervalSince1970 * 1000)),
        ])
    }
}

extension OCTSubmanagerChats {
    /// KHANDAQ (task 31): the chats submanager's auto-delete (an optional member of the protocol), nil without one.
    var autoDelete: OCTAutoDeleteBook? {
        return autoDeleteBook ?? nil
    }
}
