// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import os.log

/// KHANDAQ (task 10, power P1): when a push wake ends. A wake used to hold 25 s whatever came. The push names its
/// sender, a contact (`sender_pubkey`) or a group (the `gid` of its sealed preview); the wake now waits for that sender
/// to be online and for at least one new message or file offer from it, then for 3 s in which nothing comes in and
/// nothing of ours waits to go to a contact or a group that is online. A call or a file transfer, either way, holds
/// the wake. Nothing holds it past 25 s of the 30 s iOS gives: a sender that never comes ends it there, as before.
enum PushWakeRule {
    /// The longest a wake holds.
    static let cap: TimeInterval = 25
    /// Once the sender's message is in: how long nothing comes in and nothing waits to go before the wake ends.
    static let quiet: TimeInterval = 3
    /// A wake after a sleep longer than this reconnects even when toxcore still says online: a relay that died while
    /// the device slept stays connected for toxcore until its next ping goes unanswered.
    static let longSleep: TimeInterval = 2 * 60
    /// tox_iterate runs again as the app thaws, before the wake gets to look: a pause that ended this recently is the
    /// sleep the wake came out of.
    static let thawWindow: TimeInterval = 5

    /// How the sender the push names stands.
    enum Sender: String {
        /// The push names nobody we know: no key, or one of no contact or group here.
        case unknown
        /// Not online yet.
        case away
        /// Online, nothing new from it yet.
        case online
        /// At least one new message or file offer from it came during this wake.
        case heard
    }

    /// What holds a wake.
    enum Hold: String {
        case sender, incoming, call, file, outgoing
    }

    enum Decision: Equatable {
        case keepAwake(Hold)
        case finish(timedOut: Bool)
    }

    /// `elapsed`: since the wake began. `sinceActivity`: since the last message that came in, the sender's included, or
    /// the last time something of ours waited to go. The rest is read only when it can still matter.
    static func decide(elapsed: TimeInterval,
                       sender: Sender,
                       sinceActivity: TimeInterval,
                       callActive: @autoclosure () -> Bool,
                       fileTransferActive: @autoclosure () -> Bool,
                       outgoingPending: @autoclosure () -> Bool) -> Decision {
        if elapsed >= cap {
            return .finish(timedOut: true)
        }
        guard sender == .heard else {
            return .keepAwake(.sender)
        }
        if sinceActivity < quiet {
            return .keepAwake(.incoming)
        }
        if callActive() {
            return .keepAwake(.call)
        }
        if fileTransferActive() {
            return .keepAwake(.file)
        }
        if outgoingPending() {
            return .keepAwake(.outgoing)
        }
        return .finish(timedOut: false)
    }

    /// How long the app slept before this wake, from how tox_iterate ran: the pause that just ended, or the one still
    /// going on. Infinite when tox_iterate never ran.
    static func sleep(before iterate: OCTToxIterateTimes) -> TimeInterval {
        guard iterate.sinceLast >= 0 else {
            return .infinity
        }
        let thawedNow = iterate.lastPause > 0 && iterate.sinceLastPause <= thawWindow
        return max(iterate.sinceLast, thawedNow ? iterate.lastPause : 0)
    }

    /// A wake reconnects when our node is offline, or after a sleep of more than 2 minutes.
    static func reconnects(status: OCTToxConnectionStatus, slept: TimeInterval) -> Bool {
        return status == .none || slept > longSleep
    }

    /// Whom a push is for: the group of its preview, else the contact that sent it.
    enum Target: Equatable {
        case friend(publicKey: String)
        case group(chatIdHex: String)
    }

    /// `preview`: the push's sealed preview, opened (PushPreviewPresenter.open).
    static func target(of userInfo: [AnyHashable: Any], preview: PushPreview?) -> Target? {
        if let group = (userInfo["khq_gid"] as? String) ?? preview?.groupId, !group.isEmpty {
            return .group(chatIdHex: group.uppercased())
        }
        let publicKeyLength = 64
        if let sender = (userInfo["sender_pubkey"] as? String) ?? (userInfo["from"] as? String),
           sender.count >= publicKeyLength {
            return .friend(publicKey: String(sender.prefix(publicKeyLength)).uppercased())
        }
        return nil
    }
}

/// KHANDAQ (task 10, power P1): one push wake, from the push to its completion handler, ended by PushWakeRule. It looks
/// every half second, and hears of every message written meanwhile (noteInserted, from NotificationCoordinator). Main
/// thread.
final class PushWakeWatch {
    static let tick: TimeInterval = 0.5

    /// The wakes on now.
    private static var live = [PushWakeWatch]()

    static var isOn: Bool {
        return !live.isEmpty
    }

    private enum Resolved {
        case nobody
        /// The contact's uniqueIdentifier: its messages carry it as their sender.
        case friend(String)
        /// The group chat's uniqueIdentifier.
        case group(String)
    }

    private let manager: OCTManager
    private let resolved: Resolved
    private let startedAt: TimeInterval
    private var lastActivityAt: TimeInterval
    private var heard = false
    private var timer: Timer?
    private var completion: ((UIBackgroundFetchResult) -> Void)?

    /// Starts watching a wake; `completion` is the push's, called once, as the wake ends.
    static func begin(manager: OCTManager,
                      userInfo: [AnyHashable: Any],
                      completion: @escaping (UIBackgroundFetchResult) -> Void) {
        let target = PushWakeRule.target(of: userInfo, preview: PushPreviewPresenter.open(userInfo: userInfo))
        let watch = PushWakeWatch(manager: manager, target: target, completion: completion)
        live.append(watch)
        watch.start()
        // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a text that takes the row its push put
        // in changes that row, inserting nothing: objcTox tells of it (ToxNotificationBridge passes it on).
        if takenObserver == nil {
            takenObserver = NotificationCenter.default.addObserver(forName: .octPushRowTaken, object: nil,
                                                                   queue: .main) { note in
                guard let sender = note.userInfo?[kOCTPushRowTakenSenderKey] as? String,
                      let chat = note.userInfo?[kOCTPushRowTakenChatKey] as? String else {
                    return
                }
                PushWakeWatch.noteTaken(senderId: sender, chatId: chat)
            }
        }
    }

    /// The observer of the rows from a push that texts took, once for the process.
    private static var takenObserver: NSObjectProtocol?

    /// A message was written: a wake on now that waits for its sender, or for quiet, hears of it.
    static func noteInserted(_ message: OCTMessageAbstract) {
        // KHANDAQ (task 57): a row from a push is what the push said, not the message of the waking friend that came.
        guard !live.isEmpty, !message.isInvalidated, !message.isOutgoing(), !message.groupSystemMessage,
              (message.messageText?.pushRow ?? 0) == 0 else {
            return
        }
        for watch in live {
            watch.heardIncoming(message)
        }
    }

    /// KHANDAQ (task 57): a text of `senderId` in `chatId` came over Tox and took the row its push put in.
    static func noteTaken(senderId: String, chatId: String) {
        for watch in live {
            watch.heardTaken(senderId: senderId, chatId: chatId)
        }
    }

    private init(manager: OCTManager, target: PushWakeRule.Target?, completion: @escaping (UIBackgroundFetchResult) -> Void) {
        self.manager = manager
        self.completion = completion
        self.startedAt = ProcessInfo.processInfo.systemUptime
        self.lastActivityAt = startedAt
        switch target {
            case .friend(let publicKey)?:
                let friends = manager.objects.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", publicKey))
                resolved = friends.object(at: 0).map { .friend($0.uniqueIdentifier) } ?? .nobody
            case .group(let chatIdHex)?:
                let chats = manager.objects.chats(predicate: NSPredicate(format: "isGroup == YES AND groupChatIdHex ==[c] %@",
                                                                         chatIdHex))
                resolved = chats.object(at: 0).map { .group($0.uniqueIdentifier) } ?? .nobody
            case nil:
                resolved = .nobody
        }
    }

    private func start() {
        let timer = Timer(timeInterval: PushWakeWatch.tick, repeats: true) { [weak self] _ in
            self?.look()
        }
        timer.tolerance = PushWakeWatch.tick / 5
        RunLoop.main.add(timer, forMode: .commonModes)
        self.timer = timer
    }

    private func heardTaken(senderId: String, chatId: String) {
        lastActivityAt = ProcessInfo.processInfo.systemUptime
        switch resolved {
            case .friend(let friendId):
                heard = heard || senderId == friendId
            case .group(let groupChatId):
                heard = heard || chatId == groupChatId
            case .nobody:
                break
        }
    }

    private func heardIncoming(_ message: OCTMessageAbstract) {
        lastActivityAt = ProcessInfo.processInfo.systemUptime
        switch resolved {
            case .friend(let friendId):
                heard = heard || message.senderUniqueIdentifier == friendId
            case .group(let chatId):
                heard = heard || message.chatUniqueIdentifier == chatId
            case .nobody:
                break
        }
    }

    private func senderState() -> PushWakeRule.Sender {
        if heard {
            return .heard
        }
        switch resolved {
            case .nobody:
                return .unknown
            case .friend(let friendId):
                guard let friend = manager.objects.object(withUniqueIdentifier: friendId, for: .friend) as? OCTFriend,
                      !friend.isInvalidated else {
                    return .unknown
                }
                return friend.isConnected ? .online : .away
            case .group(let chatId):
                guard let chat = manager.objects.object(withUniqueIdentifier: chatId, for: .chat) as? OCTChat,
                      !chat.isInvalidated else {
                    return .unknown
                }
                return manager.groups.isGroupConnected(for: chat) ? .online : .away
        }
    }

    private func look() {
        let now = ProcessInfo.processInfo.systemUptime
        let sender = senderState()
        let manager = self.manager
        let decision = PushWakeRule.decide(elapsed: now - startedAt,
                                           sender: sender,
                                           sinceActivity: now - lastActivityAt,
                                           callActive: BackgroundActivity.callActive(manager),
                                           fileTransferActive: BackgroundActivity.fileTransferActive(manager),
                                           outgoingPending: BackgroundActivity.outgoingPending(manager))
        switch decision {
            case .keepAwake(.outgoing):
                // Quiet means nothing waits to go either: the 3 s count from when the queues are empty.
                lastActivityAt = now
            case .keepAwake:
                break
            case .finish(let timedOut):
                finish(after: now - startedAt, sender: sender, timedOut: timedOut)
        }
    }

    private func finish(after elapsed: TimeInterval, sender: PushWakeRule.Sender, timedOut: Bool) {
        timer?.invalidate()
        timer = nil
        PushWakeWatch.live.removeAll { $0 === self }
        let detail = String(format: "after=%.1fs sender=%@ end=%@", elapsed, sender.rawValue, timedOut ? "cap" : "quiet")
        NetworkDiagnosticsLog.log("push_wake_end", detail: detail)
        os_log("PushWake:end %{public}@", detail)
        completion?(.newData)
        completion = nil
    }
}

extension BackgroundActivity {
    /// Something of ours waits to go to a contact or a group that is online now: a 1:1 text with no receipt yet, a
    /// file queued for its contact, a group message queued while the group was away (the rows in transit of
    /// AirListDataSource). What waits for someone offline holds nothing: it cannot go now. KHANDAQ (GRP-28, rule 7,
    /// docs/POWER.md, 29.12.2026): nor does what waits in a private group under rule 7, as the groups' submanager last
    /// found it (groupMessageWaitsUnderRule7, read from its memory): a file of ours for a member it goes to, a caption
    /// for the offer of its file.
    static func outgoingPending(_ manager: OCTManager) -> Bool {
        let pending = manager.objects.messages(predicate: NSPredicate(
            format: "senderUniqueIdentifier == nil AND groupSystemMessage == NO AND groupHistorySync == NO AND groupSenderPeerId == 0 AND (groupPendingSend == YES OR (messageText != nil AND messageText.isDelivered == NO) OR (messageFile != nil AND messageFile.fileType == %d AND messageFile.internalFileNumber == %d))",
            OCTMessageFileType.waitingConfirmation.rawValue,
            Int32(bitPattern: kOCTToxFileNumberFailure)))
        var chatIds = Set<String>()
        for index in 0..<pending.count {
            if let message = pending.object(at: index), !message.isInvalidated,
               !manager.groups.groupMessageWaitsUnderRule7(message) {
                chatIds.insert(message.chatUniqueIdentifier)
            }
        }
        for chatId in chatIds {
            guard let chat = manager.objects.object(withUniqueIdentifier: chatId, for: .chat) as? OCTChat,
                  !chat.isInvalidated else {
                continue
            }
            if chat.isGroup {
                if manager.groups.isGroupConnected(for: chat) {
                    return true
                }
            } else if let friend = chat.friends.firstObject() as? OCTFriend, friend.isConnected {
                return true
            }
        }
        return false
    }
}
