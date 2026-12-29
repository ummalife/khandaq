// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (task 10, power): what must not slow down or end while the app is in the background, read from the
/// database. Main thread.
enum BackgroundActivity {
    /// A call exists: being dialled, ringing or under way.
    static func callActive(_ manager: OCTManager) -> Bool {
        return manager.objects.calls().count > 0
    }

    /// A file goes either way now: one loading in a group, or in a 1:1 chat whose contact is online. A file that waits
    /// for Accept, or for its contact to come online, is not under way. KHANDAQ (GRP-28, rule 7, docs/POWER.md,
    /// 29.12.2026): nor is a file of ours that waits in a private group for a member it goes to, as the groups'
    /// submanager last found it (groupMessageWaitsUnderRule7, read from its memory).
    static func fileTransferActive(_ manager: OCTManager) -> Bool {
        let loading = manager.objects.messages(predicate: NSPredicate(
            format: "messageFile != nil AND messageFile.fileType == %d", OCTMessageFileType.loading.rawValue))
        for index in 0..<loading.count {
            guard let message = loading.object(at: index), !message.isInvalidated else {
                continue
            }
            let chats = manager.objects.chats(predicate: NSPredicate(format: "uniqueIdentifier == %@",
                                                                     message.chatUniqueIdentifier))
            guard let chat = chats.object(at: 0), !chat.isInvalidated else {
                continue
            }
            if chat.isGroup {
                if manager.groups.groupMessageWaitsUnderRule7(message) {
                    continue
                }
                return true
            }
            if let friend = chat.friends.firstObject() as? OCTFriend, friend.isConnected {
                return true
            }
        }
        return false
    }
}

/// KHANDAQ (task 10, power P5): the pace of tox_iterate. In front it is toxcore's own (tox_iteration_interval). In the
/// background with no call and no file transfer it is the idle one, 200 ms (OCTTox idleIterationAllowed), but
/// toxcore's own for 30 s after any event the core reports but a group's, and after a member's text for us
/// (kOCTToxEventHoldMs, PWR-01; GroupMessagePace, step 4).
///
/// KHANDAQ (PWR-01, inbox #87, 16.12.2026): the idle pace also while the chat list is the only screen:
/// ChatListController (the Air screen of a phone) shown, nothing presented over it, no chat's screen shown, the app not
/// in the background. Any other screen, sheet, alert or call is toxcore's pace at once; the list becoming the only
/// screen again, from any of them or from the background, holds toxcore's pace 30 s first. An iPad's list,
/// PrimaryIpadController, is calm the same way while no chat is open beside it in the split view (step 3b).
enum IdleIterationPolicy {
    static func allowed(inBackground: Bool, onlyTheList: Bool = false, callActive: Bool,
                        fileTransferActive: Bool) -> Bool {
        return (inBackground || onlyTheList) && !callActive && !fileTransferActive
    }

    /// The chat list alone on the screen.
    static func onlyTheList(inBackground: Bool, listShown: Bool, chatsShown: Int, presented: Bool) -> Bool {
        return !inBackground && listShown && chatsShown == 0 && !presented
    }

    /// What the pace becomes.
    struct Pace: Equatable {
        /// OCTManager setIdleIteration(allowed:).
        let allowed: Bool
        /// OCTManager holdToxcorePace first: the list has just become the only screen.
        let holdFirst: Bool
        let onlyTheList: Bool
    }

    /// The pace for the app now. The call and the file are read from the database only when the pace could be idle.
    static func pace(inBackground: Bool, listShown: Bool, chatsShown: Int, presented: Bool, wasOnlyTheList: Bool,
                     callActive: () -> Bool, fileTransferActive: () -> Bool) -> Pace {
        let only = onlyTheList(inBackground: inBackground, listShown: listShown, chatsShown: chatsShown,
                               presented: presented)
        let allowed = (inBackground || only) && self.allowed(inBackground: inBackground, onlyTheList: only,
                                                              callActive: callActive(),
                                                              fileTransferActive: fileTransferActive())
        return Pace(allowed: allowed, holdFirst: only && !wasOnlyTheList, onlyTheList: only)
    }

    /// An app that is inactive (the notification list over it, an alert of the system) is still on screen.
    static func inBackground(_ state: UIApplicationState) -> Bool {
        return state == .background
    }

    /// The chat list shown (ChatListController, or PrimaryIpadController on an iPad): from its viewDidAppear to its
    /// viewWillDisappear, or until it goes. Main thread.
    private static weak var shownList: UIViewController?
    static var listShown: Bool {
        return shownList != nil
    }
    /// The chats whose screen is shown, by their unique identifier. Main thread.
    private static var chatsShown = Set<String>()
    private static var wasOnlyTheList = false
    /// The manager whose pace was set last: another one (a new profile, a restart of the core) holds first again.
    private static weak var appliedTo: AnyObject?
    /// While the list is the only screen, its check sets the pace again this often whatever changed: a call or a file
    /// that ends does not say so.
    static let reapplySeconds: TimeInterval = 30
    private static var nextApply = Date.distantPast

    /// The chat list (ChatListController, or PrimaryIpadController on an iPad) appeared (true) or goes (false).
    static func listShown(_ list: UIViewController, _ shown: Bool) {
        if shown {
            shownList = list
        }
        else if shownList === list {
            shownList = nil
        }
        screensChanged(force: true)
    }

    /// The screens of a chat: a person's and a group's. An iPad shows one beside its list.
    static let chatScreens: [UIViewController.Type] = [ChatPrivateController.self, ChatGroupController.self]

    static func isChatScreen(_ controller: UIViewController) -> Bool {
        return chatScreens.contains { controller.isKind(of: $0) }
    }

    /// Whether the columns of `split` after the list's own hold a chat's screen, at any depth of their navigation: a
    /// screen pushed over a chat (its dossier) leaves the chat open. Nil: no split view (a phone).
    static func chatBeside(_ split: UISplitViewController?,
                           isChat: (UIViewController) -> Bool = isChatScreen) -> Bool {
        guard let split = split else {
            return false
        }
        return split.viewControllers.dropFirst().contains { column in
            ((column as? UINavigationController)?.viewControllers ?? [column]).contains(where: isChat)
        }
    }

    /// The chats on the screen: those whose screen is shown, and on an iPad a chat open beside the list.
    static func chatsOnScreen() -> Int {
        return chatsShown.count + (chatBeside(shownList?.splitViewController) ? 1 : 0)
    }

    /// A chat's screen appears (true) or goes (false), as its notifications are held back (ActiveSessionCoordinator).
    static func chatShown(_ chatId: String, _ shown: Bool) {
        if shown {
            chatsShown.insert(chatId)
        }
        else {
            chatsShown.remove(chatId)
        }
        screensChanged(force: true)
    }

    /// The screens changed, or the list's check came due: UIKit does not tell the list of a sheet, an alert or a call
    /// over it, so the list looks once a second while it shows (ChatListController, PrimaryIpadController). Sets the
    /// pace again when the
    /// list alone changed, and every reapplySeconds while it is alone; a call that starts or ends sets it again
    /// (ActiveSessionCoordinator). Main thread.
    static func screensChanged(force: Bool = false) {
        guard !ToxOptionsRestartScheduler.isRestartInProgress, let manager = AppDelegate.shared.activeToxManager else {
            return
        }
        let inBackground = self.inBackground(UIApplication.shared.applicationState)
        let only = onlyTheList(inBackground: inBackground, listShown: listShown, chatsShown: chatsOnScreen(),
                               presented: somethingPresented())
        guard force || only != wasOnlyTheList || appliedTo !== (manager as AnyObject)
              || (only && Date() >= nextApply) else {
            return
        }
        apply(to: manager, inBackground: inBackground)
    }

    /// Whether anything is presented over the list shown: a sheet, an alert, a call (presented over the current
    /// context of the screen that starts it). UIKit presents from the list, from one of its parents or from the
    /// window's root. The lock has a window of its own, and the list under it may go idle. Main thread.
    static func somethingPresented() -> Bool {
        var controller = shownList
        while let current = controller {
            if current.presentedViewController != nil {
                return true
            }
            controller = current.parent
        }
        return AppDelegate.shared.window?.rootViewController?.presentedViewController != nil
    }

    /// Sets the pace of `manager` for the app now: as it goes to the background, wakes there or comes to the front, and
    /// as the screens change. Main thread.
    static func apply(to manager: OCTManager, inBackground: Bool) {
        let sameManager = appliedTo === (manager as AnyObject)
        let pace = self.pace(inBackground: inBackground, listShown: listShown, chatsShown: chatsOnScreen(),
                             presented: somethingPresented(), wasOnlyTheList: wasOnlyTheList && sameManager,
                             callActive: { BackgroundActivity.callActive(manager) },
                             fileTransferActive: { BackgroundActivity.fileTransferActive(manager) })
        if pace.holdFirst {
            manager.holdToxcorePace()
        }
        appliedTo = manager as AnyObject
        wasOnlyTheList = pace.onlyTheList
        nextApply = Date().addingTimeInterval(reapplySeconds)
        manager.setIdleIteration(allowed: pace.allowed)
    }
}

/// KHANDAQ (task 10, power P3): a repeating timer of the main run loop that runs only while the app is not in the
/// background, for what only the screen shows. It stops as the app goes to the background and starts again as the app
/// comes back, firing at once then if a fire fell due meanwhile.
final class ForegroundTimer {
    private let interval: TimeInterval
    private let commonModes: Bool
    private let block: () -> Void
    private var timer: Timer?
    private var lastFire = Date()
    private var observers = [NSObjectProtocol]()
    /// Until invalidate: paused in the background it is still valid, and goes on in front.
    private(set) var isValid = true

    /// `commonModes`: fires while a scroll view tracks a touch too.
    init(interval: TimeInterval, commonModes: Bool = false, block: @escaping () -> Void) {
        self.interval = interval
        self.commonModes = commonModes
        self.block = block
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: .UIApplicationDidEnterBackground, object: nil, queue: .main) { [weak self] _ in
            self?.pause()
        })
        observers.append(center.addObserver(forName: .UIApplicationWillEnterForeground, object: nil, queue: .main) { [weak self] _ in
            self?.resume()
        })
        if UIApplication.shared.applicationState != .background {
            schedule()
        }
    }

    deinit {
        invalidate()
    }

    /// Stops it for good.
    func invalidate() {
        isValid = false
        timer?.invalidate()
        timer = nil
        observers.forEach { NotificationCenter.default.removeObserver($0) }
        observers.removeAll()
    }

    private func schedule() {
        let timer = Timer.scheduledTimer(withTimeInterval: interval, repeats: true) { [weak self] _ in
            self?.fire()
        }
        timer.tolerance = interval / 10
        if commonModes {
            RunLoop.main.add(timer, forMode: .commonModes)
        }
        self.timer = timer
    }

    private func fire() {
        lastFire = Date()
        block()
    }

    private func pause() {
        timer?.invalidate()
        timer = nil
    }

    private func resume() {
        guard timer == nil, isValid else {
            return
        }
        schedule()
        if Date().timeIntervalSince(lastFire) >= interval {
            fire()
        }
    }
}

/// KHANDAQ (PWR-01 step 4, inbox #87): whether a member's text holds toxcore's pace 30 s (OCTSubmanagerGroups
/// groupMessageHoldsPace, OCTTox holdToxcorePace), by Android's rule (IteratePacer.groupMessageHolds): a text of a
/// private group, one addressed to us (a mention of us, or a private text to us in the group) or a reply to ours. Any
/// other text of a public group (Khandaq Community and the others) comes at the idle pace on the calm list, with its
/// notification as always. No other event of a group holds the pace (OCTTox).
enum GroupMessagePace {
    static func holds(privateGroup: Bool, addressedToUs: Bool, repliesToUs: Bool) -> Bool {
        return privateGroup || addressedToUs || repliesToUs
    }

    /// The rule for a text that came: `selfKey` and `selfName` are ours in its group, nil when toxcore cannot say, and
    /// `privateGroup` is true for a group toxcore cannot say of. A blank text holds nothing, as on Android.
    /// KHANDAQ (GRP-08): `earlierKeys` are the keys we had in the group before `selfKey`.
    static func textHolds(_ text: String, selfKey: String?, earlierKeys: [String] = [], selfName: String?,
                          privateGroup: Bool, privateMessage: Bool) -> Bool {
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return false
        }
        return holds(privateGroup: privateGroup,
                     addressedToUs: privateMessage
                         || mentionsUs(text, selfKey: selfKey, selfName: selfName, earlierKeys: earlierKeys),
                     repliesToUs: MessageReplyHelper.repliesTo(text, pubkey: selfKey))
    }

    /// A mention of us as a notification reads one (NotificationCoordinator.namesSelf): by our key in the group, or by
    /// our name while toxcore cannot say our key; KHANDAQ (GRP-08): or by a key we had in the group before a rejoin.
    static func mentionsUs(_ text: String, selfKey: String?, selfName: String?, earlierKeys: [String] = []) -> Bool {
        guard text.contains(GroupMentionHelper.mentionBlockPrefix) else {
            return false
        }
        let mentions = GroupMentionHelper.parse(text).mentions
        return !mentions.isEmpty && AirGroupTranscript.mentionsMe(mentions, selfKey: selfKey, selfName: selfName,
                                                                  earlierKeys: earlierKeys)
    }
}
