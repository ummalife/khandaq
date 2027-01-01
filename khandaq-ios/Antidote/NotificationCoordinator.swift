// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import os
import UserNotifications

private enum NotificationType {
    case newMessage(OCTMessageAbstract)
    case friendRequest(OCTFriendRequest)
    case groupInvite(AirGroupInvite)
    case reaction(ReactionNotice)
}

/// KHANDAQ (0.2.64): somebody reacted to one of our messages (kOCTMessageReactionNotification).
private struct ReactionNotice {
    let message: OCTMessageAbstract
    let emoji: String
    /// The member who reacted, in a group.
    let reactorName: String?
    /// `r:<anchor>:<emoji>`: the same event a push preview names in `khq_ev`.
    let eventKey: String?
}

private struct Constants {
    static let NotificationVisibleDuration = 3.0
}

protocol NotificationCoordinatorDelegate: class {
    func notificationCoordinator(_ coordinator: NotificationCoordinator, showChat chat: OCTChat)
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 64): a tap on the band of a place of a group with topics opens
    /// that place, General's for a nil `topic`, over the list of topics (ForumTopicNotify.opening).
    func notificationCoordinator(_ coordinator: NotificationCoordinator, showPlaceOf chat: OCTChat, topic: String?)
    func notificationCoordinatorShowFriendRequest(_ coordinator: NotificationCoordinator, showRequest request: OCTFriendRequest)
    /// Requests, where the invitations to groups wait.
    func notificationCoordinatorShowGroupInvites(_ coordinator: NotificationCoordinator)
    func notificationCoordinatorAnswerIncomingCall(_ coordinator: NotificationCoordinator, userInfo: String)

    func notificationCoordinator(_ coordinator: NotificationCoordinator, updateFriendsBadge badge: Int)
    func notificationCoordinator(_ coordinator: NotificationCoordinator, updateChatsBadge badge: Int)
}

/// What was notified while away neither rings nor comes as a band (E22): only a message that arrived
/// just now does.
enum NotificationFreshness {
    /// KHANDAQ (#H3): the backlog Realm flushes right after the app comes to the foreground arrived
    /// while away (already push-notified); it rang "on entry with nothing new visible". A message
    /// arriving while the app is already open, past this short grace window, rings normally.
    static let entryGrace: TimeInterval = 3

    /// KHANDAQ (#H3): a row new to the messages (NotificationCoordinator.freshRows: dated after every one
    /// known) is not enough for the sound: a 1:1 message offline-QUEUED and flushed on reconnect (old
    /// send time, stored now) is new and rang with no visible new message ("a sound on entry, no messages"). A
    /// genuinely-live message has tssent ≈ now; a flushed/backfilled one has an old tssent. 45s absorbs
    /// sender clock skew. Non-msgv3 peers have tssent==0 (can't be offline-queued) and ring normally.
    static let lateDelivery: TimeInterval = 45

    static func isPastEntryGrace(becameActive: Date, now: Date) -> Bool {
        return now.timeIntervalSince(becameActive) >= entryGrace
    }

    /// KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): the send time `message` is judged by: its tssent, but none (0)
    /// for a file of a group, which is told as it came, as before; the time it says it was sent dates its row only.
    /// KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): nor for a text of a group, whose tssent is the time
    /// its author's 02 69 said it was written: it is told as it came, as before.
    static func sentAt(of message: OCTMessageAbstract) -> TimeInterval {
        let groupFile = !(message.messageFile?.groupMsgIdHashHex ?? "").isEmpty
        let groupText = message.messageText != nil && !(message.groupPrivatePeerPubkey ?? "").isEmpty
        return groupFile || groupText ? 0 : message.tssent
    }

    /// `tssent` is the sender's send time (0 without msgV3).
    static func arrivedJustNow(sentAt tssent: TimeInterval, becameActive: Date, now: Date) -> Bool {
        if tssent > 0, now.timeIntervalSince1970 - tssent > lateDelivery {
            return false
        }
        return isPastEntryGrace(becameActive: becameActive, now: now)
    }
}

/// KHANDAQ (notification parity, 2026-11-20): the generic banner of #G6, which the notification service extension
/// leaves in the relay's own words ("Khandaq", "New message"; "New activity" for an empty one) when no preview opens,
/// and which a local notification about the same message takes the place of.
enum WakeBanners {
    static func isGeneric(title: String, body: String) -> Bool {
        return title == "Khandaq" || body == "New activity" || body == "New message" || body.isEmpty
    }

    /// Whom a delivered banner is about, uppercased: the group of a preview that opened (`khq_gid`), else the contact
    /// whose wake it was (`sender_pubkey`, or `from` from the legacy FCM API, as ActiveSessionCoordinator reads them),
    /// else its thread, which the extension sets to one of the two; nil for a banner that names nobody.
    static func owner(of content: UNNotificationContent) -> String? {
        for key in ["khq_gid", "sender_pubkey", "from"] {
            if let value = content.userInfo[key] as? String, !value.isEmpty {
                return value.uppercased()
            }
        }
        return content.threadIdentifier.isEmpty ? nil : content.threadIdentifier.uppercased()
    }

    /// KHANDAQ (notification parity, 2026-11-20): every local notification removed every generic banner, so a
    /// Community message took away the only trace of a 1:1 message whose wake had shown one, before that message
    /// itself came in. A generic banner now goes only for a local notification about its own conversation, `owner`
    /// being a contact's public key or a group's chat id. One that names nobody (our own wake, sendOwnPush, or the wake
    /// of a relay that gave no sender) cannot be told apart from any conversation's: any local notification takes its
    /// place, as every one did before, or the banner of our own wake would stay until swiped.
    static func isReplaced(_ content: UNNotificationContent, byNotificationAbout owner: String?) -> Bool {
        guard isGeneric(title: content.title, body: content.body) else {
            return false
        }
        guard let named = self.owner(of: content) else {
            return true
        }
        guard let owner = owner, !owner.isEmpty else {
            return false
        }
        return named == owner.uppercased()
    }

    /// KHANDAQ (sounds, 29.11.2026): how long the sound of a wake banner stands for the message it woke us for. A
    /// message that comes later than NotificationFreshness.lateDelivery after it was sent is backlog and silent
    /// anyway; this covers that and the time the wake takes.
    static let soundCoverage: TimeInterval = 60

    /// Whether one of the banners delivered at `deliveredAt`, which a local notification takes the place of
    /// (isReplaced), rang for its message: the local notification then does not ring again (docs/SOUNDS.md,
    /// rule 3).
    static func rang(deliveredAt dates: [Date], now: Date) -> Bool {
        return dates.contains { now.timeIntervalSince($0) < soundCoverage }
    }
}

/// KHANDAQ (0.2.69, group message wakes): the delivered notifications that already stood for a group text that came
/// over Tox. A push of a text that had to wait knows it by what it says, its mark in `khq_tm`, not by an event key
/// (docs/PUSH_PREVIEWS.md, "Group message wakes"), so a match uses the notification up: the next text that says the
/// same alerts. Kept in memory, on the main queue.
struct PushTextMarkMatches {
    /// At most this many matches are kept; the oldest goes first.
    static let capacity = 128

    private(set) var matchedIdentifiers = [String]()

    /// True when one of `delivered` (its request identifier and its `khq_tm`) carries one of `marks` and has not been
    /// matched before; that one is matched now.
    mutating func match(_ marks: [String], in delivered: [(identifier: String, mark: String?)]) -> Bool {
        guard !marks.isEmpty,
              let hit = delivered.first(where: { entry in
                  entry.mark.map { marks.contains($0) } == true && !matchedIdentifiers.contains(entry.identifier)
              }) else {
            return false
        }
        matchedIdentifiers.append(hit.identifier)
        if matchedIdentifiers.count > PushTextMarkMatches.capacity {
            matchedIdentifiers.removeFirst(matchedIdentifiers.count - PushTextMarkMatches.capacity)
        }
        return true
    }
}

class NotificationCoordinator: NSObject {
    weak var delegate: NotificationCoordinatorDelegate?
    /// KHANDAQ (26.11.2026): your key and your name in a group, to tell the messages that mention you
    /// (ActiveSessionCoordinator reads them from the group's members).
    var groupSelfIdentity: ((OCTChat) -> (key: String?, name: String?))?
    /// KHANDAQ (GRP-08, docs/DESIGN-group-mentions-hidden.md section 1): the keys we had in a group before a rejoin
    /// (OCTSubmanagerGroups.groupEarlierSelfPublicKeys(for:)), read without the members.
    var groupEarlierSelfKeys: ((OCTChat) -> [String])?
    /// KHANDAQ (26.11.2026): the member of a group behind a contact request, when one asked from a group.
    var groupContactOffer: ((OCTFriendRequest) -> OCTGroupContactOffer?)?
    /// KHANDAQ (inbox #141): the name of the member behind such a request, as its card says it
    /// (AirGroupContactOffer.requesterName); the name they had when they asked while it is not set.
    var groupContactRequesterName: ((OCTGroupContactOffer) -> String)?
    /// KHANDAQ (GRP-08): how many private messages of its members a group holds unread
    /// (OCTSubmanagerGroups.totalUnreadPrivateMessageCount), for the app icon's badge.
    var groupPrivateUnread: ((OCTChat) -> Int)?
    /// KHANDAQ (task 48): what the coordinator made of each change of the messages, for the tests (MessagesHeard).
    var messagesHeard: ((MessagesHeard) -> Void)?
    /// KHANDAQ (task 57, docs/SOUNDS.md rules 1 and 3): the rows a push put in with the app in front, heard as messages
    /// that come (ringsAsItGoesIn); the tests set their own.
    var pushRowRings = PushRowRings.shared
    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): whether a map of a whole that waits took a text of a group:
    /// its notification waits for the notice that names it (OCTSubmanagerGroups.groupWholeHolds).
    var groupWholeHolds: ((OCTMessageAbstract) -> Bool)?
    /// KHANDAQ (task 50): what the coordinator made of each notice of the wholes, for the tests (WholeNoticeHeard).
    var wholeNoticesHeard: ((WholeNoticeHeard) -> Void)?
    /// KHANDAQ (GRP-08, DESIGN-media-albums.md 5.5): whether the app is in front, as isOpenOnScreen asks it for the
    /// chat on the screen; the tests set it.
    var inFront: () -> Bool = { UIApplication.isActive }
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 61 to 65): the groups of the session, which tell whether a
    /// group is one with topics here and hold the titles of its topics, for the place a message notifies in.
    weak var submanagerGroups: OCTSubmanagerGroups?

    fileprivate let theme: Theme
    fileprivate let userDefaults = UserDefaultsManager()

    fileprivate let notificationWindow: NotificationWindow

    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!

    fileprivate var messagesToken: RLMNotificationToken?
    /// KHANDAQ (task 48): the newest date of a message the coordinator knows (dateInterval): the moment it began to
    /// listen, then the newest row a change inserted. A row a change inserts after it is new (freshRows).
    fileprivate var newestKnown: TimeInterval = 0
    fileprivate var chats: Results<OCTChat>
    fileprivate var chatsToken: RLMNotificationToken?
    fileprivate var requests: Results<OCTFriendRequest>
    fileprivate var requestsToken: RLMNotificationToken?

    fileprivate let avatarManager: AvatarManager
    fileprivate let audioPlayer = AlertAudioPlayer.shared

    fileprivate var notificationQueue = [NotificationType]()
    fileprivate var inAppNotificationAppIdsRegistered = [String: Bool]()
    fileprivate var bannedChatIdentifiers = Set<String>()

    // KHANDAQ (#G6): last contentful local notification, to suppress rapid duplicates.
    fileprivate var lastLocalNotificationBody: String = ""
    fileprivate var lastLocalNotificationTime: TimeInterval = 0

    // KHANDAQ (0.2.69, group message wakes): the pushes of group texts that had to wait which a text from Tox matched.
    fileprivate var pushTextMarkMatches = PushTextMarkMatches()
    /// KHANDAQ (media albums, DESIGN-media-albums.md 5.6): one alert for an album, and what it says, by message id.
    fileprivate let albumGate = MediaAlbumAlertGate()
    /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1): one alert for a forwarded file and its line.
    fileprivate let lineGate = ForwardLineAlertGate()
    fileprivate var albumVerdicts = [String: MediaAlbumAlertGate.Verdict]()
    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the new rows hear(inserted:fresh:) passed over as a map of a
    /// whole held them, by id: the notice that gives one back notifies it then, as hear would have.
    fileprivate var heldByWholes = Set<String>()

    // KHANDAQ (#H3): when the app last became active. On foreground Realm flushes the backlog of
    // messages that arrived while away as a single insertion batch; those must not ring on entry
    // (the user was already push-notified). We suppress the new-message sound briefly after this.
    fileprivate var lastBecameActiveDate: Date = .distantPast

    // KHANDAQ: the number last put on the app icon. Every change to an unread chat lands in
    // updateBadges(), and setting the icon to the number it already shows is still a request to
    // SpringBoard each time: a simulator set the same number up to 28 times in a quarter of a second,
    // in bursts every 30 s or so.
    fileprivate var appIconBadgeNumber: Int?

    // KHANDAQ (#41): a chat is "unread" for the tab/app badge only when its last message is a
    // genuine INCOMING, non-system message newer than lastRead. The old date-only predicate also
    // counted our own outgoing messages (badge stuck after you send) and "X joined" system notes.
    // For groups both incoming & outgoing have senderUniqueIdentifier == nil, so incoming is
    // distinguished by groupSenderPeerId > 0 (mirrors OCTMessageAbstract.isOutgoing).
    // KHANDAQ (0.2.57): a group whose notifications are off, muted by hand (Khandaq Community too: since 0.2.60
    // its join no longer mutes it), adds nothing to the tab or the app icon; its row in the list keeps its own counter.
    // KHANDAQ (notification parity, 2026-11-20): a row the history sync brought from a member who is not in the group
    // at that moment has peer id 0, and in Khandaq Community, where members come and go all day, so did most of them:
    // new messages added nothing. Such a row names its author by the public key frozen on it at insert, and counts
    // as the message of a member who is there does (ChatListContent.countsAsUnread); a legacy synced row with no key
    // still does not.
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): a group whose last message is a row of the history
    // that came after the read date too, whatever time it says and whoever it names: it stands where it came, over rows
    // that may have come unread, and holdsShownUnread tells by them (ChatListContent.lastMayHideUnread).
    static let unreadChatsPredicate = NSPredicate(format:
        "((lastMessage.dateInterval > lastReadDateInterval"
        + " AND lastMessage.groupSystemMessage == NO"
        + " AND (lastMessage.groupSenderPeerId > 0 OR lastMessage.senderUniqueIdentifier != nil"
        + " OR (lastMessage.groupHistorySync == YES"
        + " AND (lastMessage.messageText.groupSenderPubkey != nil"
        + " OR lastMessage.messageFile.groupSenderPubkey != nil))))"
        + " OR (isGroup == YES AND lastMessage.groupHistorySync == YES AND lastMessage.tsrcvd > lastReadDateInterval))"
        + " AND NOT (isGroup == YES AND groupNotificationsSilent == YES)")

    init(theme: Theme, submanagerObjects: OCTSubmanagerObjects) {
        self.theme = theme
        self.notificationWindow = NotificationWindow()

        self.submanagerObjects = submanagerObjects
        self.avatarManager = AvatarManager(theme: theme)

        self.chats = submanagerObjects.chats(predicate: NotificationCoordinator.unreadChatsPredicate)
        self.requests = submanagerObjects.friendRequests()

        super.init()

        addNotificationBlocks()

        NotificationCenter.default.addObserver(self, selector: #selector(NotificationCoordinator.applicationDidBecomeActive), name: NSNotification.Name.UIApplicationDidBecomeActive, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(NotificationCoordinator.messageReactionReceived(_:)), name: .octMessageReaction, object: nil)
        // KHANDAQ (mute for a time, 30.11.2026): a chat muted, unmuted or heard again counts on the badges again.
        NotificationCenter.default.addObserver(self, selector: #selector(NotificationCoordinator.chatNotificationsChanged), name: .chatNotificationsDidChange, object: nil)
        // KHANDAQ (GRP-08): a mention or a reaction seen, or a new one, changes what a group held back counts.
        NotificationCenter.default.addObserver(self, selector: #selector(NotificationCoordinator.chatBadgesChanged), name: ChatBadgeBook.didChange, object: nil)
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): a whole made, or a text a map took given back.
        NotificationCenter.default.addObserver(self, selector: #selector(NotificationCoordinator.groupWholeNoticed(_:)),
                                               name: .octGroupWholeNotice, object: nil)
    }

    deinit {
        NotificationCenter.default.removeObserver(self)

        messagesToken?.invalidate()
        chatsToken?.invalidate()
        requestsToken?.invalidate()
    }

    /// The connection pill is retired (redesign stage 3, E4): our own node is told by the quiet line
    /// under the name on the Air screen and by the hint under the message field, without colour
    /// flashes. The pill never showed anyway (its window had no scene), so nothing visible goes away.
    func toggleConnectingView(show: Bool, animated: Bool) {
    }

    func setConnectionState(_ state: NotificationWindow.ConnectionPillState, animated: Bool) {
    }

    /**
        Stops showing notifications for given chat.
        Also removes all related to that chat notifications from queue.
     */
    func banNotificationsForChat(_ chat: OCTChat) {
        bannedChatIdentifiers.insert(chat.uniqueIdentifier)

        notificationQueue = notificationQueue.filter {
            switch $0 {
                case .newMessage(let messageAbstract):
                    return messageAbstract.chatUniqueIdentifier != chat.uniqueIdentifier
                case .reaction(let notice):
                    return notice.message.chatUniqueIdentifier != chat.uniqueIdentifier
                case .friendRequest, .groupInvite:
                    return true
            }
        }
        
        LNNotificationCenter.default().clearPendingNotifications(forApplicationIdentifier: chat.uniqueIdentifier);
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 65): `place` of the group of `chat` comes on screen: General
    /// or a topic takes away its own notifications, the feed those of every place of the group, the push extension's
    /// too (ForumTopicNotify.placeOpened). A group without topics and a chat with a person take away none, as before.
    func placeOpened(_ place: ForumTopicPlace, of chat: OCTChat) {
        ForumTopicNotify.placeOpened(place, of: chat)
    }

    /**
        Unban notifications for given chat (if they were banned before).
     */
    func unbanNotificationsForChat(_ chat: OCTChat) {
        bannedChatIdentifiers.remove(chat.uniqueIdentifier)
    }

    func handleLocalNotification(_ notification: UILocalNotification) {
        guard let userInfo = notification.userInfo as? [String: String] else {
            return
        }

        guard let action = NotificationAction(dictionary: userInfo) else {
            return
        }

        performAction(action)
    }

    /// An invitation to a group came from a contact (E22): it rings and comes as a band of its own, or as
    /// a system notification while the app is away; its card waits in Requests either way. The
    /// invitation of a muted contact waits there without a sound or a band.
    func notifyGroupInvite(_ invite: AirGroupInvite) {
        guard !ChatMute.isMuted(AirLocalStore.shared.mutedUntil(contactKey: invite.inviterKey), at: Date()),
              !AirLocalStore.shared.isBlocked(publicKey: invite.inviterKey) else {
            return
        }
        // As for a request: what Realm flushes on the way back in was notified while away. The sound goes
        // with the band or the notification (chatSoundFacts(of:)).
        enqueueNotification(.groupInvite(invite))
    }

    /// `ringtone`: what the notification rings with, where the app rings the call itself (CallCoordinator).
    func showCallNotificationWithCaller(_ caller: String, userInfo: String, ringtone: KhandaqSound?) {
        guard let object = callNotificationObject(caller: caller, userInfo: userInfo) else {
            return
        }

        // KHANDAQ (notification parity, 2026-11-20): it stands in for the wake banner of the caller alone.
        let call = submanagerObjects.object(withUniqueIdentifier: userInfo, for: .call) as? OCTCall
        showLocalNotificationObject(object, owner: call?.caller?.publicKey, sound: ChatSoundDecision(sound: ringtone))
    }

    /// What the notification of a call from `caller` shows at the level kept, nil at Off; the tests read the rule
    /// of DESIGN-spaces.md 9.2 through it.
    func callNotificationObject(caller: String, userInfo: String) -> NotificationObject? {
        // KHANDAQ (task 18, I6; DESIGN-spaces.md 9.2): a call says "Incoming call" at every level but Off, under who
        // calls with their picture at No text and Normal, under "Khandaq" at No sender name. The call itself rings
        // as before (CallCoordinator).
        let level = userDefaults.notificationLevel
        guard let shown = level.shown(.call) else {
            return nil
        }
        let named = shown.title != .khandaq
        return NotificationObject(
                title: named ? caller : "Khandaq",
                body: String(localized: "air_call_incoming"),
                action: .answerIncomingCall(userInfo: userInfo),
                icon: named ? avatarManager.avatarFromString(caller, diameter: 44, type: .Call) : nil,
                tile: nil)
    }

    func registerInAppNotificationAppId(_ appId: String, icon: UIImage? = nil) {
        let iconToUse = icon ?? UIImage(named: "notification-app-icon") ?? UIImage()
        LNNotificationCenter.default().registerApplication(
            withIdentifier: appId,
            name: Bundle.main.infoDictionary?["CFBundleDisplayName"] as? String,
            icon: iconToUse,
            defaultSettings: LNNotificationAppSettings.default())
        inAppNotificationAppIdsRegistered[appId] = true
    }
}

extension NotificationCoordinator: CoordinatorProtocol {
    func startWithOptions(_ options: CoordinatorOptions?) {
        let application = UIApplication.shared
        NotificationCoordinator.askForNotifications(application)
        application.cancelAllLocalNotifications()

        updateBadges()
    }
}

extension NotificationCoordinator {
    /**
     The permission for notifications, asked as a session starts. KHANDAQ (task 18, I10; DESIGN-spaces.md 9.6): the
     registration of the builds before iOS 10 replaces the app's notification categories with none, the second space's
     with them (its hidden preview "New message" on the lock screen); with spaces the same permission is asked without
     it, and the category stays.
     */
    static func askForNotifications(_ application: UIApplication) {
        whenTheSystemAsks {
            guard LockSession.spacesOn else {
                application.registerUserNotificationSettings(UIUserNotificationSettings(types: [.alert, .badge, .sound],
                                                                                        categories: nil))
                return
            }
            UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .badge, .sound]) { _, _ in }
        }
    }

    /**
     KHANDAQ (10.12.2026, docs/PARITY.md SYS-06): one question a visit. iOS shows its question of notifications only
     while it has no answer (.notDetermined), so only at a first start; then the window of a new version waits for the
     next return from the background (UpdateFlow.systemQuestionCame), since it does not see a system alert. `ask` makes
     the request on the main thread, after the mark. The tests give their own status and flow.
     */
    static func whenTheSystemAsks(status: @escaping (@escaping (UNAuthorizationStatus) -> Void) -> Void
                                      = NotificationCoordinator.authorizationStatus,
                                  flow: @escaping () -> UpdateFlow = { UpdateFlow.shared },
                                  ask: @escaping () -> Void) {
        status { value in
            DispatchQueue.main.async {
                if value == .notDetermined {
                    flow().systemQuestionCame()
                }
                ask()
            }
        }
    }

    static func authorizationStatus(_ done: @escaping (UNAuthorizationStatus) -> Void) {
        UNUserNotificationCenter.current().getNotificationSettings { settings in
            #if DEBUG
            let process = ProcessInfo.processInfo
            let testHost = SessionAutoLogin.isTestHost(arguments: process.arguments, environment: process.environment)
            guard putsTheQuestion(settings.authorizationStatus, testHost: testHost) else {
                return
            }
            #endif
            done(settings.authorizationStatus)
        }
    }

    #if DEBUG
    /// KHANDAQ (21.12.2026, main: the unit tests on any simulator): whether a request of the app goes on to the system
    /// (whenTheSystemAsks with the system's status). Not in the host of the unit tests while the question has no
    /// answer: nobody answers it in a run, and iOS's alert keeps the app out of front for the rest of it, where the
    /// lock, which asks only in front, never shows (the tests of the lock on a simulator the app was never asked on).
    /// Where the question has an answer, the host goes on as a person's start does.
    static func putsTheQuestion(_ status: UNAuthorizationStatus, testHost: Bool) -> Bool {
        return !(testHost && status == .notDetermined)
    }
    #endif
}

// MARK: Notifications
extension NotificationCoordinator {
    @objc func applicationDidBecomeActive() {
        lastBecameActiveDate = Date()
        UIApplication.shared.cancelAllLocalNotifications()
        // KHANDAQ (push sounds, 30.11.2026): and the passive pushes of muted chats (docs/SOUNDS.md, rule 14).
        ChatNotifications.removeMutedPushes()
    }

    @objc func chatNotificationsChanged() {
        updateBadges()
    }

    @objc func chatBadgesChanged() {
        updateBadges()
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): texts of a group notify now as one message
    /// (kOCTGroupWholeNoticeNotification). A whole notifies once, as its first part with its words, when any of its
    /// parts would have notified as a message of its own, and rings once in the chat open on screen as any of them
    /// would have; a text a map gave back notifies as hear(inserted:fresh:) would have when it came, if hear passed it
    /// over: one hear has not heard yet is told of by hear itself, the map holding it no more.
    @objc func groupWholeNoticed(_ notification: Notification) {
        let rows = notification.userInfo?[kOCTGroupWholeNoticeRowsKey] as? [String] ?? []
        let whole = (notification.userInfo?[kOCTGroupWholeNoticeWholeKey] as? NSNumber)?.boolValue ?? false
        let heard = whole ? rows : rows.filter { heldByWholes.contains($0) }
        for row in rows {
            heldByWholes.remove(row)
        }
        let messages = heard.compactMap {
            submanagerObjects.object(withUniqueIdentifier: $0, for: .messageAbstract) as? OCTMessageAbstract
        }.filter { !$0.isInvalidated }
        // A whole whose rows are not all there is none (OCTGroupWholeReceive binds no such whole).
        guard let first = messages.first, !whole || messages.count == rows.count else {
            wholeNoticesHeard?(WholeNoticeHeard(rows: rows, whole: whole, notified: nil, rung: nil))
            return
        }
        var notified: OCTMessageAbstract?
        var rung: OCTMessageAbstract?
        if whole {
            notified = messages.contains { shouldEnqueueMessage($0) } ? first : nil
            rung = messages.contains { ringsInOpenChat($0) } ? first : nil
        }
        else {
            notified = shouldEnqueueMessage(first) ? first : nil
            rung = ringsInOpenChat(first) ? first : nil
        }
        if let message = notified {
            enqueueNotification(.newMessage(message))
        }
        if let message = rung {
            playChatSound(of: .newMessage(message))
        }
        wholeNoticesHeard?(WholeNoticeHeard(rows: rows, whole: whole, notified: notified, rung: rung))
    }

    /// KHANDAQ (GRP-08, GRP-09): what a chat holds that the badges may count for: an unread message it shows, and of a
    /// group an unread mention of us, an unread private message to us and a new reaction to ours.
    struct BadgeNews: Equatable {
        var shownUnread = true
        var unreadMention = false
        var privateUnread = false
        var newReaction = false
    }

    /// KHANDAQ (mute for a time, 30.11.2026): whether a chat counts on the tab's and the app icon's badges: a chat muted
    /// at `now` does not (docs/SOUNDS.md, rule 11). Its row keeps its own counter. unreadChatsPredicate already leaves
    /// out the groups muted for good.
    static func countsOnBadges(_ chat: OCTChat, now: Date, store: AirLocalStore = .shared, mentionsOnly: Bool = false,
                               news: BadgeNews = BadgeNews()) -> Bool {
        return countsOnBadges(isGroup: chat.isGroup, muted: ChatNotifications.isMuted(chat, now: now, store: store),
                              community: KhandaqCommunity.isCommunity(chat), mentionsOnly: mentionsOnly, news: news)
    }

    /// KHANDAQ (GRP-08, GRP-09; docs/DESIGN-group-mentions-hidden.md 2.8 and 3.3): the badges count a chat for what in
    /// it would notify. A muted group counts only for an unread mention of us, which breaks its mute outside Khandaq
    /// Community; any other group for an unread mention, a private message or a new reaction to ours, and, unless Only
    /// when someone mentions you is on, for any unread message it shows (none of a member hidden here). A contact's
    /// chat counts for an unread message while it is not muted.
    static func countsOnBadges(isGroup: Bool, muted: Bool, community: Bool, mentionsOnly: Bool, news: BadgeNews) -> Bool {
        guard isGroup else {
            return !muted && news.shownUnread
        }
        if muted {
            return news.unreadMention && !community
        }
        if news.unreadMention || news.privateUnread || news.newReaction {
            return true
        }
        return news.shownUnread && !mentionsOnly
    }

    /// What `chat` holds for the badges now; `listedUnread` says whether unreadChatsPredicate lists it.
    func badgeNews(of chat: OCTChat, listedUnread: Bool, book: ChatBadgeBook?) -> BadgeNews {
        var news = BadgeNews(shownUnread: listedUnread && holdsShownUnread(chat))
        guard chat.isGroup, !chat.isInvalidated else {
            return news
        }
        let summary = book?.summary(of: chat.uniqueIdentifier) ?? ChatBadgeSummary()
        news.unreadMention = summary.mentions > 0
        news.newReaction = summary.reactions > 0
        news.privateUnread = (groupPrivateUnread?(chat) ?? 0) > 0
        return news
    }

    /// KHANDAQ (GRP-09): whether a chat that unreadChatsPredicate counts by its last message holds an unread message it
    /// shows: a last message that counts for nothing (a hidden member's, or one their hide made read) may stand over
    /// none. KHANDAQ (task 31, docs/AUTO-DELETE.md 7.4; the audit of MSG-34, 2k): so may a last message past its end,
    /// in a chat with a person too, before the sweep takes it. KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule
    /// 33): so may a last row of the history that came after the read date (ChatListContent.lastMayHideUnread).
    /// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): and a row of a caption that came in the fields of its file's BEGIN,
    /// which counts for nothing: its file does.
    func holdsShownUnread(_ chat: OCTChat) -> Bool {
        guard !chat.isInvalidated, let last = chat.lastMessage,
              (chat.isGroup && (AirHiddenMembers.countsForNothing(last) || BeginCaptionRows.isRow(last)))
                  || AutoDeleteSweeper.isHidden(last) || ChatListContent.lastMayHideUnread(chat) else {
            return true
        }
        guard let objects = submanagerObjects else {
            return false
        }
        return ChatListContent.holdsUnread(chat, submanagerObjects: objects)
    }

    /// KHANDAQ (0.2.64): a reaction to one of our messages notifies as a message does: a band in another
    /// chat while the app is open, a notification while it is away, both without a sound (docs/SOUNDS.md,
    /// rule 1). Muted chats and members, and the chat already open, stay quiet; what Realm flushes on the way
    /// back in was notified while away, by the push preview.
    @objc func messageReactionReceived(_ notification: Notification) {
        guard let info = notification.userInfo,
              let messageIdentifier = info[kOCTMessageReactionMessageUniqueIdentifierKey] as? String,
              let emoji = info[kOCTMessageReactionEmojiKey] as? String,
              // KHANDAQ (task 27): a reaction the rules hide is not drawn, and does not notify.
              EmojiShown.offered(emoji),
              let message = submanagerObjects.object(withUniqueIdentifier: messageIdentifier, for: .messageAbstract) as? OCTMessageAbstract,
              message.isOutgoing(),
              !areNotificationsMuted(for: message) else {
            return
        }
        if UIApplication.isActive && bannedChatIdentifiers.contains(message.chatUniqueIdentifier) {
            return
        }
        if let chat = submanagerObjects.object(withUniqueIdentifier: message.chatUniqueIdentifier, for: .chat) as? OCTChat,
           !chat.isGroup,
           let friend = chat.friends.lastObject() as? OCTFriend,
           AirLocalStore.shared.isBlocked(publicKey: friend.publicKey) {
            return
        }

        enqueueNotification(.reaction(ReactionNotice(message: message,
                                                     emoji: emoji,
                                                     reactorName: info[kOCTMessageReactionReactorNameKey] as? String,
                                                     eventKey: info[kOCTMessageReactionEventKeyKey] as? String)))
    }

    /// The name the notifications of a group give it: Khandaq Community by its own name, any other group by
    /// the name it was made with.
    static func groupName(of chat: OCTChat?) -> String {
        // KHANDAQ (names, docs/NAMES.md §8): display-safe text.
        return KhandaqCommunity.displayName(for: chat) ?? NameDisplay.text(chat?.groupName) ?? String(localized: "group_chat_default_title")
    }

    /// KHANDAQ (task 48): the rows a change of the messages inserted, by their dates (dateInterval), newest first; on a
    /// tie the one the change lists first, as Realm's sort keeps the order of the table. Places in `dates`.
    static func newestFirst(_ dates: [TimeInterval]) -> [Int] {
        return dates.indices.sorted { dates[$0] != dates[$1] ? dates[$0] > dates[$1] : $0 < $1 }
    }

    /// KHANDAQ (notification parity, 2026-11-20; task 48): the rows of a change that are new, newest first: those dated
    /// after `newest`, the newest date of a message known before the change. A row of an older date, a synced one or
    /// one restored, is not new, as before; a live row is dated when it came. Realm hands the rows written together
    /// over in one change, and the newest alone was looked at: a muted Community message, a synced row, a notice or our
    /// own message on top kept the message under it, a 1:1 one too, from notifying. Now it is the first of these that
    /// the filter passes (first(where:)), one at most, so a change never sets off a run of bands. They were the rows
    /// inserted above everything stored before in every message sorted by date, which sorted the whole history again
    /// at each write and kept the date of every message decrypted (task 48).
    static func freshRows(dates: [TimeInterval], after newest: TimeInterval) -> [Int] {
        return newestFirst(dates).filter { dates[$0] > newest }
    }

    /// KHANDAQ (0.2.69, group message wakes): the event a group message wake names in `khq_ev`: a text by its message
    /// id and its author's key in the group, a file by its 32-byte hash. None for a private message or a row from
    /// history sync, which no wake names, nor for a text whose author key the row did not keep.
    /// KHANDAQ (the audit of MSG-34, 2j): the event of a message by its row (objcTox's KQAutoDeleteEventKey says the same).
    static func rowEventKey(of message: OCTMessageAbstract) -> String? {
        return message.uniqueIdentifier.isEmpty ? nil : "row:" + message.uniqueIdentifier
    }

    static func groupEventKey(of message: OCTMessageAbstract) -> String? {
        guard !message.groupPrivateMessage, !message.groupHistorySync, !message.groupSystemMessage else {
            return nil
        }
        if let text = message.messageText {
            return OCTPushPreview.groupTextEventKey(withMessageId: UInt32(bitPattern: text.messageId),
                                                    senderPeerKeyHex: AirGroupTranscript.authorKey(of: message))
        }
        return OCTPushPreview.groupFileEventKey(withMsgIdHex: message.messageFile?.groupMsgIdHashHex)
    }

    /// KHANDAQ (0.2.69, group message wakes): how many characters of a text the `b` of a preview keeps
    /// (+[OCTPushPreview plaintextWithFields:]).
    static let previewTextCharacters: UInt = 140

    /// KHANDAQ (0.2.69, group message wakes): the marks a push of a group text that had to wait may carry in `khq_tm`,
    /// by its author's key in the group and its first 140 characters, as the chat shows them and as they came, since
    /// the sender may have put either into its preview; cut as the sender cuts them. None where groupEventKey(of:)
    /// gives none for what it is, nor for a row that kept no author key.
    static func groupTextMarks(of message: OCTMessageAbstract) -> [String] {
        guard !message.groupPrivateMessage, !message.groupHistorySync, !message.groupSystemMessage,
              let raw = message.messageText?.text else {
            return []
        }
        let author = AirGroupTranscript.authorKey(of: message)
        var marks = [String]()
        for said in [OCTPushPreview.previewText(fromMessageText: raw), raw] {
            let shown = OCTPushPreview.prefix(of: said, characters: previewTextCharacters)
            if let mark = PushPreviewCrypto.textMark(senderKey: author, text: shown), !marks.contains(mark) {
                marks.append(mark)
            }
        }
        return marks
    }
}

extension NotificationCoordinator {
    /// KHANDAQ (task 18, I6): what a message, a request or an invitation would show now, at the level kept; the tests
    /// read the rule of DESIGN-spaces.md 9.2 through it.
    func shownObject(message: OCTMessageAbstract) -> NotificationObject {
        return notificationObjectFromMessage(message)
    }

    func shownObject(request: OCTFriendRequest) -> NotificationObject {
        return notificationObjectFromRequest(request)
    }

    func shownObject(invite: AirGroupInvite) -> NotificationObject {
        return notificationObjectFromGroupInvite(invite)
    }

    /// KHANDAQ (SEC-05, I3): what a reaction with `emoji` to our `message` would show now; `reactorName`, the member
    /// who reacted, in a group.
    func shownObject(reactionTo message: OCTMessageAbstract, emoji: String,
                     reactorName: String?) -> NotificationObject {
        return notificationObjectFromReaction(ReactionNotice(message: message, emoji: emoji, reactorName: reactorName,
                                                             eventKey: nil))
    }

    /// KHANDAQ (SEC-05, I2; DESIGN-spaces.md 9.2): what a local notification says of an object's `title` and `body`,
    /// in the main space and in the open second space alike: the title, a colon and the words, or the title alone
    /// when there are none, as for a request at No text.
    static func localNotificationBody(title: String, body: String) -> String {
        return body.isEmpty ? title : "\(title): \(body)"
    }

    /// KHANDAQ (GRP-08, GRP-09): whether a new `message` makes a notification or a band (shouldEnqueueMessage).
    func tellsOf(message: OCTMessageAbstract) -> Bool {
        return shouldEnqueueMessage(message)
    }

    /// KHANDAQ (GRP-09): whether a new `message` plays message_in in the chat open on screen (ringsInOpenChat).
    func ringsInOpenChat(message: OCTMessageAbstract) -> Bool {
        return ringsInOpenChat(message)
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 61 and 63): the place of its group a message notifies in: a
    /// topic's or General's in a group with topics here; .group in a group without topics and a chat with a person,
    /// which notify as before.
    func notifiedPlace(of message: OCTMessageAbstract) -> ForumTopicPlace {
        guard !message.isInvalidated,
              let chat = submanagerObjects.object(withUniqueIdentifier: message.chatUniqueIdentifier, for: .chat) as? OCTChat,
              chat.isGroup else {
            return .group
        }
        return ForumTopicNotify.place(of: message, hasTopics: ForumTopicScreens.hasTopics(chat, groups: submanagerGroups))
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 67): whether a mute holds `message` back now, the mute of the
    /// topic it stands in among them (areNotificationsMuted).
    func heldByMute(message: OCTMessageAbstract) -> Bool {
        return areNotificationsMuted(for: message)
    }

    /// KHANDAQ (GRP-16, rule 62): what a new message is to the chat sounds: a text or a file a message; a line of the
    /// group, and an event taken (rule 9), which the screens draw as a service line, a line that plays nothing in the
    /// chat open on screen.
    static func soundEvent(of message: OCTMessageAbstract) -> ChatSoundEvent {
        let isMessage = message.messageText != nil || message.messageFile != nil
        return isMessage && !message.groupSystemMessage && !ForumTopicScreens.isEventLine(message) ? .message : .systemLine
    }
}

private extension NotificationCoordinator {
    func addNotificationBlocks() {
        // KHANDAQ (task 48): every message, unsorted, of which a change gives the rows it inserted, read in Realm's
        // own call, where their places are those of the change. Sorted by date, the results sorted the whole history
        // again at each write on Realm's thread, which every write of the main thread waited for, and again on the
        // main thread when read a turn later, the profile moved on, their places then another row's; and they kept
        // the date of every message decrypted while the profile was open. Only a change that inserts or deletes rows,
        // or changes a date, calls here.
        newestKnown = Date().timeIntervalSince1970
        if let messages = submanagerObjects.objects(for: .messageAbstract, predicate: nil) {
            messagesToken = messages.addNotificationBlock({ [weak self] results, change, error in
                if let error = error {
                    os_log("NotificationCoordinator:messages:realm:error:%{public}@", String(describing: error))
                    return
                }
                guard let self = self, let results = results, let change = change, !change.insertions.isEmpty else {
                    return
                }
                var rows: [OCTMessageAbstract] = []
                for place in change.insertions where place.uintValue < results.count {
                    // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a row from a push is
                    // what the push showed: no alert of its own, but for the row of a push that came with the app in
                    // front, which showed nothing (ringsAsItGoesIn). The text that takes a row changes it, inserting
                    // nothing.
                    if let message = results.object(at: place.uintValue) as? OCTMessageAbstract,
                       !message.isInvalidated,
                       (message.messageText?.pushRow ?? 0) == 0 || self.ringsAsItGoesIn(message) {
                        rows.append(message)
                    }
                }
                let taken = self.take(inserted: rows)
                // On a turn of its own, as the changes of the messages always came (Results.addNotificationBlock):
                // Realm may call this inside a write of objcTox.
                DispatchQueue.main.async { [weak self] in
                    self?.hear(inserted: taken.inserted, fresh: taken.fresh)
                }
            }, keyPaths: ["dateInterval"])
        }

        chatsToken = chats.addNotificationBlock { [weak self] change in
            guard let self = self else {
                return
            }

            switch change {
                case .initial:
                    break
                case .update:
                    self.updateBadges()
                case .error(let error):
                    os_log("NotificationCoordinator:chats:realm:error:%{public}@", String(describing: error))
            }
        }

        requestsToken = requests.addNotificationBlock { [weak self] change in
            guard let self = self else {
                return
            }

            switch change {
                case .initial:
                    break
                case .update(let requests, _, let insertions, _):
                    guard let requests = requests else {
                        break
                    }
                    for index in insertions {
                        let request = requests[index]
                        // KHANDAQ (redesign stage 3): a blocked key neither rings nor shows.
                        guard !AirLocalStore.shared.isBlocked(publicKey: request.publicKey) else {
                            continue
                        }

                        // KHANDAQ (#H3 parity): don't ring for friend-requests flushed from the Realm backlog
                        // during the first 3s after the app became active (was ringing "on entry"). The sound
                        // goes with the band or the notification (chatSoundFacts(of:)).
                        self.enqueueNotification(.friendRequest(request))
                    }
                    self.updateBadges()
                case .error(let error):
                    os_log("NotificationCoordinator:requests:realm:error:%{public}@", String(describing: error))
            }
        }
    }

    /// KHANDAQ (task 57, docs/SOUNDS.md rules 1 and 3): whether a row from a push that goes in is heard as a message
    /// that comes, by the rules of hear(inserted:fresh:): the row of a push that came with the app in front
    /// (PushRowRings), once. In Realm's call.
    func ringsAsItGoesIn(_ message: OCTMessageAbstract) -> Bool {
        guard !pushRowRings.isEmpty, let words = message.messageText?.text,
              let friend = submanagerObjects?.object(withUniqueIdentifier: message.senderUniqueIdentifier,
                                                     for: .friend) as? OCTFriend else {
            return false
        }
        return pushRowRings.take(PushRowRings.Row(sender: friend.publicKey.uppercased(),
                                                  timeMs: Int64((message.tssent * 1000).rounded()),
                                                  words: words))
    }

    /// KHANDAQ (task 48): the rows a change of the messages inserted, newest first, and the new ones of them
    /// (freshRows); the newest date known moves on to the newest of them. In Realm's call, at the version of the
    /// change.
    func take(inserted rows: [OCTMessageAbstract]) -> (inserted: [OCTMessageAbstract], fresh: [OCTMessageAbstract]) {
        let dates = rows.map { $0.dateInterval }
        let fresh = NotificationCoordinator.freshRows(dates: dates, after: newestKnown)
        if let newest = dates.max(), newest > newestKnown {
            newestKnown = newest
        }
        return (NotificationCoordinator.newestFirst(dates).map { rows[$0] }, fresh.map { rows[$0] })
    }

    /// KHANDAQ (task 48): what a change of the messages inserted, `inserted` and the new rows of it `fresh`, newest
    /// first, on a turn of its own: those a row deleted since has let go of left out.
    func hear(inserted: [OCTMessageAbstract], fresh: [OCTMessageAbstract]) {
        let inserted = inserted.filter { !$0.isInvalidated }
        let fresh = fresh.filter { !$0.isInvalidated }
        // KHANDAQ (task 10, power P1): a push wake on now hears of every message written, synced rows with their old
        // dates included, to tell when its sender's message is in and when all is quiet.
        if PushWakeWatch.isOn {
            for message in inserted {
                PushWakeWatch.noteInserted(message)
            }
        }
        // KHANDAQ (task 10, power P3): something new of ours starts the retries' backoff over.
        let anyOutgoing = inserted.contains { $0.isOutgoing() }
        if anyOutgoing {
            MessageDeliveryWatchdog.shared.noteOutgoing()
        }
        // KHANDAQ (media albums, DESIGN-media-albums.md 5.6): every new row passes the album gate first, so that an
        // album alerts once, for its first row to come.
        let silent = passAlbumGate(fresh)
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): a part of a whole, and a text a map that waits took, tell
        // of nothing as they come: the notice of the whole or of the map does (groupWholeNoticed).
        let passing = fresh.indices.filter { !silent.contains($0) }.map { fresh[$0] }.filter { !heldForWhole($0) }
        // KHANDAQ (notification parity, 2026-11-20): not only the newest row of the change (freshRows).
        let notified = passing.first { shouldEnqueueMessage($0) }
        if let message = notified {
            enqueueNotification(.newMessage(message))
        }
        // KHANDAQ (sounds, 29.11.2026): the chat open on screen notifies nothing (shouldEnqueueMessage) and rings
        // message_in, for the newest message of the change that rings at all.
        let rung = passing.first { ringsInOpenChat($0) }
        if let message = rung {
            playChatSound(of: .newMessage(message))
        }
        messagesHeard?(MessagesHeard(inserted: inserted, fresh: fresh, anyOutgoing: anyOutgoing, notified: notified,
                                     rung: rung))
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): whether a new `message` waits for a notice of the wholes: a
    /// part of a whole made already, which its whole told of, or a text a map that waits took, which the notice that
    /// gives it back tells of (groupWholeNoticed), kept here for it.
    func heldForWhole(_ message: OCTMessageAbstract) -> Bool {
        if message.groupWholeIndex > 0 {
            return true
        }
        guard let id = message.uniqueIdentifier, groupWholeHolds?(message) == true else {
            return false
        }
        heldByWholes.insert(id)
        return true
    }

    /// KHANDAQ (sounds, 29.11.2026): what decides the sound of `notification` now (ChatSoundPolicy). Incoming
    /// private (in-group direct) messages ring as any incoming message; isOutgoing() keeps ours quiet.
    func chatSoundFacts(of notification: NotificationType) -> ChatSoundFacts {
        var facts = ChatSoundFacts(event: .request)
        facts.appIsActive = UIApplication.isActive
        facts.inCall = audioPlayer.isInCall
        facts.chatSoundsEnabled = userDefaults.chatSoundsEnabled
        facts.busyQuiet = AirOwnStatus.quiet(busySound: userDefaults.busySound)
        facts.soundSet = userDefaults.soundSet
        facts.lastChatSoundAt = audioPlayer.lastChatSoundAt
        switch notification {
            case .newMessage(let message):
                facts.event = NotificationCoordinator.soundEvent(of: message)
                facts.isOwn = message.isOutgoing()
                facts.isBacklog = message.groupHistorySync || !arrivedJustNow(message)
                facts.chatIsOpen = isOpenOnScreen(message.chatUniqueIdentifier)
                fillMuteFacts(&facts, for: message)
                facts.heldByMentionsOnly = heldByMentionsOnly(message)
            case .reaction:
                facts.event = .reaction
            case .friendRequest, .groupInvite:
                facts.isBacklog = !isPastEntryGrace
        }
        return facts
    }

    /// Plays the sound `notification` rings with in the foreground, if any, from the file of its set.
    func playChatSound(of notification: NotificationType) {
        audioPlayer.play(ChatSoundPolicy.decision(for: chatSoundFacts(of: notification)))
    }

    func isOpenOnScreen(_ chatUniqueIdentifier: String) -> Bool {
        return inFront() && bannedChatIdentifiers.contains(chatUniqueIdentifier)
    }

    /// A message in the chat open on screen that rings message_in now.
    func ringsInOpenChat(_ message: OCTMessageAbstract) -> Bool {
        // KHANDAQ (GRP-09): a hidden member's message is not on the screen to ring for. KHANDAQ (GRP-37,
        // docs/LARGE-FILES.md 11.4): a row of a caption that came in the fields of its file's BEGIN rings for nothing
        // of its own: its file does.
        guard isOpenOnScreen(message.chatUniqueIdentifier), !AirHiddenMembers.hides(message),
              !BeginCaptionRows.isRow(message) else {
            return false
        }
        return ChatSoundPolicy.sound(for: chatSoundFacts(of: .newMessage(message))) == .messageIn
    }

    var isPastEntryGrace: Bool {
        return NotificationFreshness.isPastEntryGrace(becameActive: lastBecameActiveDate, now: Date())
    }

    func arrivedJustNow(_ message: OCTMessageAbstract) -> Bool {
        return NotificationFreshness.arrivedJustNow(sentAt: NotificationFreshness.sentAt(of: message),
                                                    becameActive: lastBecameActiveDate, now: Date())
    }

}

// KHANDAQ (15.12.2026): what a change of the messages passes, which the tests take as the app does.
extension NotificationCoordinator {
    /// KHANDAQ (task 48): what the coordinator made of a change of the messages (messagesHeard).
    struct MessagesHeard {
        /// Every row the change inserted, newest first: a push wake hears of them all.
        let inserted: [OCTMessageAbstract]
        /// Those of them newer than every message known before the change, newest first (freshRows).
        let fresh: [OCTMessageAbstract]
        /// Whether one of them all is ours: the retries of the delivery watchdog start over.
        let anyOutgoing: Bool
        /// The row a notification or a band tells of, nil for none.
        let notified: OCTMessageAbstract?
        /// The row that rings in the chat open on screen, nil for none.
        let rung: OCTMessageAbstract?
    }

    /// KHANDAQ (task 50, MSG-44): what the coordinator made of a notice of the wholes (wholeNoticesHeard).
    struct WholeNoticeHeard {
        /// The rows the notice named: a whole's in the order of its parts, or a text given back alone.
        let rows: [String]
        /// Whether they are a whole.
        let whole: Bool
        /// The row a notification or a band tells of, nil for none: a whole's first part.
        let notified: OCTMessageAbstract?
        /// The row that rings in the chat open on screen, nil for none.
        let rung: OCTMessageAbstract?
    }

    /// KHANDAQ (media albums, DESIGN-media-albums.md 2.6 and 5.6): the new rows of a change, `newestFirst`: those of an
    /// album move, and those of someone else pass the album gate, oldest first, then the gate of the line of a
    /// forwarded file (docs/DESIGN-forward-multi.md 5.1); the places in `newestFirst` of the rows they keep silent come
    /// back.
    func passAlbumGate(_ newestFirst: [OCTMessageAbstract]) -> Set<Int> {
        var silent = Set<Int>()
        let nowMs = MediaAlbumMotion.shared.now()
        for row in newestFirst.indices.reversed() {
            let message = newestFirst[row]
            guard !message.isInvalidated else {
                continue
            }
            let chat = submanagerObjects.object(withUniqueIdentifier: message.chatUniqueIdentifier, for: .chat) as? OCTChat
            let isGroup = chat?.isGroup ?? false
            if let file = message.messageFile,
               MediaAlbum.readTag(isGroup ? file.groupMsgIdHashHex : file.fileIdHex, at: .file) != nil {
                MediaAlbumMotion.shared.touch(message.uniqueIdentifier)
            }
            guard !message.isOutgoing(), !message.groupHistorySync, !message.groupSystemMessage,
                  let id = message.uniqueIdentifier else {
                continue
            }
            // KHANDAQ (GRP-08, DESIGN-media-albums.md 5.5): a row Only when someone mentions you keeps quiet passes no
            // gate, so the first row of an album that mentions us posts its one notification. In the chat on the
            // screen, which the switch leaves as it is (docs/DESIGN-group-mentions-hidden.md section 2 rule 5), every
            // row passes them.
            if !isOpenOnScreen(message.chatUniqueIdentifier) && heldByMentionsOnly(message) {
                continue
            }
            let verdict = albumGate.verdict(for: message, isGroup: isGroup, nowMs: nowMs)
            if !verdict.alerts {
                silent.insert(row)
            }
            else if verdict.album != nil {
                if albumVerdicts.count >= 64 {
                    albumVerdicts.removeAll()
                }
                albumVerdicts[id] = verdict
            }
            // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1): a forwarded file and its line alert once, the
            // first of the two to come.
            else if !lineGate.alerts(for: message, isGroup: isGroup, nowMs: nowMs) {
                silent.insert(row)
            }
        }
        return silent
    }
}

private extension NotificationCoordinator {
    /// KHANDAQ (media albums): the album a message alerts for, as the gate saw it; nil for any other.
    func albumVerdict(of message: OCTMessageAbstract) -> MediaAlbumAlertGate.Verdict? {
        guard !message.isInvalidated, let id = message.uniqueIdentifier else {
            return nil
        }
        return albumVerdicts[id]
    }

    func shouldEnqueueMessage(_ message: OCTMessageAbstract) -> Bool {
        // KHANDAQ: private (in-group direct) messages are notified like any incoming message so the
        // recipient sees they were addressed personally (Android parity). Own sends stay filtered.
        if message.isOutgoing() || message.groupHistorySync || message.groupSystemMessage || areNotificationsMuted(for: message) {
            return false
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.8): a message past its end tells of nothing, whether it went yet or not.
        if AutoDeleteSweeper.isHidden(message) {
            return false
        }
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): a row of a caption that came in the fields of its file's BEGIN
        // tells of nothing of its own: its file does, as a mention when the caption mentions us (heldByMentionsOnly).
        if BeginCaptionRows.isRow(message) {
            return false
        }
        // KHANDAQ (GRP-09): a hidden member's message tells of nothing; KHANDAQ (GRP-08): Only when someone mentions you
        // holds back what does not mention us, which still counts on the group's row.
        if AirHiddenMembers.hides(message) || heldByMentionsOnly(message) {
            return false
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 62): an event taken is a service line and notifies nothing;
        // one not taken notifies as a text of the topic it names. The mark is read here, where none was looked at and an
        // event taken notified as a text. It is there in time: objcTox takes the event as it stores the row, in the same
        // call on the main thread, and hear reads the row on a turn of its own (main.async) after that call.
        if ForumTopicScreens.isEventLine(message) {
            return false
        }

        if UIApplication.isActive && bannedChatIdentifiers.contains(message.chatUniqueIdentifier) {
            return false
        }

        if message.messageText != nil || message.messageFile != nil {
            return true
        }

        return false
    }

    func enqueueNotification(_ notification: NotificationType) {
        // KHANDAQ (task 18, I6; DESIGN-spaces.md 9.2): at Off nothing is told: no notification, band or sound of one.
        // Notify about new messages stays the switch of the whole app, and the sounds of an open chat keep to it.
        guard userDefaults.notificationLevel != .off else {
            return
        }
        notificationQueue.append(notification)

        showNextNotification()
    }

    func showNextNotification() {
        if notificationQueue.isEmpty {
            return
        }

        let notification = notificationQueue.removeFirst()
        let object = notificationObjectFromNotification(notification)

        if UIApplication.isActive {
            switch notification {
                case .newMessage(let message):
                    // E22: a message from another chat comes as a band under the safe area (sender,
                    // then the text when previews are on); a tap opens the chat. The open chat sends
                    // none (shouldEnqueueMessage). The backlog and late deliveries were notified before
                    // and come without a band, as without a sound.
                    if arrivedJustNow(message) {
                        playChatSound(of: notification)
                        showInAppNotificationObject(object, chatUniqueIdentifier: message.chatUniqueIdentifier)
                    }
                    else {
                        showNextNotification()
                    }
                case .reaction(let notice):
                    if isPastEntryGrace {
                        playChatSound(of: notification)
                        showInAppNotificationObject(object, chatUniqueIdentifier: notice.message.chatUniqueIdentifier)
                    }
                    else {
                        showNextNotification()
                    }
                case .friendRequest, .groupInvite:
                    if isPastEntryGrace {
                        playChatSound(of: notification)
                        showInAppNotificationObject(object, chatUniqueIdentifier: nil)
                    }
                    else {
                        showNextNotification()
                    }
            }
        }
        else {
            // KHANDAQ (sounds, 29.11.2026): in the background the notification rings with its own sound, so that
            // Do Not Disturb, Focus and the system's settings of the app apply (docs/SOUNDS.md, rule 3).
            let sound = ChatSoundPolicy.decision(for: chatSoundFacts(of: notification))
            if sound.movesBurstClock {
                audioPlayer.noteChatSound()
            }
            showLocalNotificationObject(object, eventKey: eventKey(of: notification),
                                        textMarks: textMarks(of: notification), albumId: albumId(of: notification),
                                        owner: bannerOwner(of: notification), sound: sound)
        }
    }

    /// The event a push preview names in `khq_ev` (docs/PUSH_PREVIEWS.md): a text by its msgV3 hash, a file
    /// by its Tox file id, a reaction by its anchor and emoji, a group message as groupEventKey(of:) says.
    func eventKey(of notification: NotificationType) -> String? {
        switch notification {
            case .newMessage(let message):
                let chat = submanagerObjects.object(withUniqueIdentifier: message.chatUniqueIdentifier, for: .chat) as? OCTChat
                // KHANDAQ (0.2.69, group message wakes): the sender's device woke us with a preview of it.
                // KHANDAQ (task 31; the audit of MSG-34, 2j): a message no push preview names (a private message of a
                // group, a row of history, a text without a msgV3 id) by its row, as the sweep names it, so that its
                // notification goes at its end too (AutoDeleteSweeper).
                if chat?.isGroup == true {
                    return NotificationCoordinator.groupEventKey(of: message) ?? NotificationCoordinator.rowEventKey(of: message)
                }
                guard chat?.isGroup == false else {
                    return nil
                }
                if let hash = message.messageText?.msgv3HashHex, hash.count == 64 {
                    return "t:" + hash.uppercased()
                }
                if let fileId = message.messageFile?.fileIdHex, fileId.count == 64 {
                    return "f:" + fileId.uppercased()
                }
                return NotificationCoordinator.rowEventKey(of: message)
            case .reaction(let notice):
                return notice.eventKey
            case .friendRequest, .groupInvite:
                return nil
        }
    }

    /// KHANDAQ (notification parity, 2026-11-20): whom a notification is about, as a delivered banner names it
    /// (WakeBanners.owner): a group by its chat id, a contact by their public key.
    func bannerOwner(of notification: NotificationType) -> String? {
        switch notification {
            case .newMessage(let message):
                return bannerOwner(ofChat: message.chatUniqueIdentifier)
            case .reaction(let notice):
                return bannerOwner(ofChat: notice.message.chatUniqueIdentifier)
            case .friendRequest(let request):
                return request.publicKey
            case .groupInvite(let invite):
                return invite.inviterKey
        }
    }

    func bannerOwner(ofChat chatUniqueIdentifier: String) -> String? {
        guard let chat = submanagerObjects.object(withUniqueIdentifier: chatUniqueIdentifier, for: .chat) as? OCTChat else {
            return nil
        }
        if chat.isGroup {
            return chat.groupChatIdHex
        }
        return (chat.friends.lastObject() as? OCTFriend)?.publicKey
    }

    /// KHANDAQ (media albums, DESIGN-media-albums.md 5.6): the album a push of its item 0 names in `khq_al`.
    func albumId(of notification: NotificationType) -> String? {
        guard case .newMessage(let message) = notification else {
            return nil
        }
        return albumVerdict(of: message)?.album?.album
    }

    /// KHANDAQ (0.2.69, group message wakes): the marks a push names a group text by in `khq_tm` when the text had to
    /// wait on its sender's device (groupTextMarks(of:)); none for anything else.
    func textMarks(of notification: NotificationType) -> [String] {
        guard case .newMessage(let message) = notification,
              let chat = submanagerObjects.object(withUniqueIdentifier: message.chatUniqueIdentifier, for: .chat) as? OCTChat,
              chat.isGroup else {
            return []
        }
        return NotificationCoordinator.groupTextMarks(of: message)
    }

    func showInAppNotificationObject(_ object: NotificationObject, chatUniqueIdentifier: String?) {
        // KHANDAQ: custom safe-area banner instead of LNNotificationsUI (which rendered under the
        // Dynamic Island / notch and got clipped). Presented in the existing NotificationWindow.
        notificationWindow.showBanner(title: object.title, body: object.body, tile: object.tile, photo: object.icon,
                                      hint: object.action.bandHint) { [weak self] in
            self?.performAction(object.action)
        }

        showNextNotification()
    }

    /// `owner`: whom it is about (bannerOwner), the generic wake banners of whom it stands in for. `sound`: what
    /// it rings with, from the file of its set.
    func showLocalNotificationObject(_ object: NotificationObject, eventKey: String? = nil, textMarks: [String] = [],
                                     albumId: String? = nil, owner: String?, sound: ChatSoundDecision) {
        let body = NotificationCoordinator.localNotificationBody(title: object.title, body: object.body)

        // KHANDAQ (#G6): drop a duplicate of the SAME contentful notification fired within a short
        // window (Realm observer can re-emit) so "ISA: ..." doesn't show twice.
        let now = Date().timeIntervalSince1970
        if body == lastLocalNotificationBody, now - lastLocalNotificationTime < 4.0 {
            showNextNotification()
            return
        }
        lastLocalNotificationBody = body
        lastLocalNotificationTime = now

        guard eventKey != nil || !textMarks.isEmpty || albumId != nil else {
            presentLocalNotification(object, body: body, owner: owner, sound: sound, eventKey: eventKey)
            showNextNotification()
            return
        }

        // KHANDAQ (0.2.64): the push extension may have shown this very event already, from the preview
        // the sender's wake carried; its notification names the event in `khq_ev`, and this one would only
        // repeat it.
        // KHANDAQ (0.2.69, group message wakes): or, for a group text that had to wait, by what it says in
        // `khq_tm`; that notification then stands for this text and no other (PushTextMarkMatches).
        UNUserNotificationCenter.current().getDeliveredNotifications { [weak self] delivered in
            let shown = eventKey.map { key in
                delivered.contains { ($0.request.content.userInfo["khq_ev"] as? String) == key }
            } ?? false
            // KHANDAQ (media albums, DESIGN-media-albums.md 5.6): the push of the album's item 0 stood for all of it.
            || albumId.map { id in
                delivered.contains { ($0.request.content.userInfo[PushPreviewPresenter.albumKey] as? String) == id }
            } ?? false
            let marked: [(identifier: String, mark: String?)] = textMarks.isEmpty ? [] : delivered.map {
                (identifier: $0.request.identifier, mark: $0.request.content.userInfo["khq_tm"] as? String)
            }
            DispatchQueue.main.async {
                guard let self = self else {
                    return
                }
                // On the main queue, so that two texts saying the same never both take one notification.
                if !shown && !self.pushTextMarkMatches.match(textMarks, in: marked) {
                    self.presentLocalNotification(object, body: body, owner: owner, sound: sound, eventKey: eventKey)
                }
            }
        }
        showNextNotification()
    }

    /// `eventKey`: the event it tells of (eventKey(of:)), kept with it so that it goes when its message goes at its end
    /// (AutoDeleteSweeper, docs/AUTO-DELETE.md 7.3).
    func presentLocalNotification(_ object: NotificationObject, body: String, owner: String?, sound: ChatSoundDecision,
                                  eventKey: String? = nil) {
        // KHANDAQ (task 18, I10; DESIGN-spaces.md 9.2): the open second space's, under its category and tag.
        if OpenSpace.current != nil {
            SpaceNotifications.post(body: body, userInfo: object.action.archive(), soundName: sound.fileName)
            return
        }
        // KHANDAQ (#G6): the push-extension already delivered a GENERIC wake banner ("Khandaq" /
        // "New activity" / empty) for this same message; clear those so the contentful one posted here
        // isn't shadowed by a "New message" duplicate.
        // KHANDAQ (notification parity, 2026-11-20): only the banners of `owner` and those that name nobody
        // (WakeBanners.isReplaced).
        let center = UNUserNotificationCenter.current()
        center.getDeliveredNotifications { delivered in
            let generic = delivered.filter { n in
                return WakeBanners.isReplaced(n.request.content, byNotificationAbout: owner)
            }
            DispatchQueue.main.async {
                let local = UILocalNotification()
                local.alertBody = body
                var userInfo: [String: String] = object.action.archive()
                if let eventKey = eventKey {
                    userInfo[AutoDeleteSweeper.eventUserInfoKey] = eventKey
                }
                local.userInfo = userInfo
                // KHANDAQ (sounds, 29.11.2026): the banner of this message rang already; it does not ring twice.
                let rang = sound.sound == .notification && WakeBanners.rang(deliveredAt: generic.map { $0.date }, now: Date())
                local.soundName = rang ? nil : sound.fileName

                UIApplication.shared.presentLocalNotificationNow(local)

                if !generic.isEmpty {
                    center.removeDeliveredNotifications(withIdentifiers: generic.map { $0.request.identifier })
                }
            }
        }
    }

    func notificationObjectFromNotification(_ notification: NotificationType) -> NotificationObject {
        switch notification {
            case .friendRequest(let request):
                return notificationObjectFromRequest(request)
            case .newMessage(let message):
                return notificationObjectFromMessage(message)
            case .groupInvite(let invite):
                return notificationObjectFromGroupInvite(invite)
            case .reaction(let notice):
                return notificationObjectFromReaction(notice)
        }
    }

    /// The chat's name over who reacted with what to which message: "Amina", "Reacted ❤️ to "See you at
    /// six""; in a group, "Book club", "Amina: Reacted ❤️ to your photo". Worded as the push preview is.
    func notificationObjectFromReaction(_ notice: ReactionNotice) -> NotificationObject {
        let message = notice.message
        let language = AppLanguage.current
        let chat = submanagerObjects.object(withUniqueIdentifier: message.chatUniqueIdentifier, for: .chat) as? OCTChat
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 61): in the place of the message it is on.
        let place = notifiedPlace(of: message)
        let action = ForumTopicNotify.action(chatId: message.chatUniqueIdentifier, place: place)

        let level = userDefaults.notificationLevel
        let shown = level.shown(chat?.isGroup == true ? .groupReaction : .reaction)
        var title: String
        var icon: UIImage?
        var tile: AirTileView.Style?
        if let group = chat, group.isGroup {
            let groupName = NotificationCoordinator.groupName(of: chat)
            // KHANDAQ (GRP-16, rule 63): the group, then the place, in a group with topics here.
            title = PushPreview.titled(groupName, place: ForumTopicScreens.title(of: place, in: group,
                                                                                 groups: submanagerGroups))
            tile = KhandaqCommunity.isCommunity(chat)
                ? .community
                : .group(initials: AirInitials.from(groupName), tone: AirTone.index(for: message.chatUniqueIdentifier))
            // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 36): the group's photo where the band names the group.
            icon = AirGroupPhoto.image(of: chat)
        }
        else if let friend = chat?.friends.lastObject() as? OCTFriend {
            title = friend.displayName
            icon = friend.avatarData.flatMap { UIImage(data: $0) }
            tile = .person(initials: AirInitials.from(friend.displayName), tone: AirTone.index(for: friend.publicKey))
        }
        else {
            title = ""
            tile = nil
        }

        // KHANDAQ (task 18, I6): No sender name says it under "Khandaq", without the chat's name or photo.
        if shown?.title == .khandaq {
            title = "Khandaq"
            icon = nil
            tile = nil
        }
        let body: String
        if let shown = shown, shown.body == .reaction {
            var reactedKind: PushPreview.Kind?
            var reactedText: String?
            if let file = message.messageFile {
                reactedKind = PushPreview.Kind(rawValue: OCTPushPreview.kind(forFileName: file.fileName))
            }
            else {
                reactedKind = .text
                // KHANDAQ (task 27): the words as drawn, without the emoji the rules hide.
                let text = EmojiShown.drawn(GroupMentionHelper.notificationPreviewText(message.messageText?.text))
                reactedText = EmojiRules.isBlank(text) ? nil : String(text.prefix(80))
            }
            let line = PushPreviewText.reactionBody(emoji: notice.emoji, reactedKind: reactedKind, text: reactedText, language: language)
            let reactor = NameDisplay.memberCleanName(notice.reactorName)
            if shown.author, !reactor.isEmpty {
                // KHANDAQ (names, docs/NAMES.md §6.2): the name cleaned and isolated before the colon.
                body = NameDisplay.isolate(reactor) + ": " + line
            }
            else {
                body = line
            }
        }
        else {
            body = PushPreviewText.strings(language).newReaction
        }

        return NotificationObject(title: title, body: body, action: action, icon: icon, tile: tile)
    }

    /// The contact who invites, then what they invite to: "Amina Safina", "Invites you to the group
    /// Book club". The group's name is not a message, so it shows with the previews off too, as a
    /// group's name does in the title of its messages.
    func notificationObjectFromGroupInvite(_ invite: AirGroupInvite) -> NotificationObject {
        let friends = submanagerObjects.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", invite.inviterKey))
        let friend: OCTFriend? = friends.count > 0 ? friends[0] : nil
        let name = friend?.displayName ?? NameDisplay.contact(nickname: nil, name: nil, publicKey: invite.inviterKey)
        let groupName = KhandaqCommunity.displayName(forInviteData: invite.data) ?? NameDisplay.text(invite.groupName) ?? ""
        // KHANDAQ (task 18, I6; DESIGN-spaces.md 9.2): an invitation has no text, so No text shows it whole, and No
        // sender name says "Invites you to a group" without who or the group.
        guard userDefaults.notificationLevel != .noSender else {
            return NotificationObject(title: "Khandaq", body: String(localized: "notification_group_invite"),
                                      action: .openGroupInvite(inviteIdentifier: invite.id), icon: nil, tile: nil)
        }
        let body = groupName.isEmpty
            ? String(localized: "notification_group_invite")
            : String(localized: "notification_group_invite_format", NameDisplay.isolate(groupName))
        let tile = AirTileView.Style.person(initials: AirInitials.from(name), tone: AirTone.index(for: friend?.publicKey ?? invite.inviterKey))

        return NotificationObject(title: name,
                                  body: body,
                                  action: .openGroupInvite(inviteIdentifier: invite.id),
                                  icon: friend?.avatarData.flatMap { UIImage(data: $0) },
                                  tile: tile)
    }

    func notificationObjectFromRequest(_ request: OCTFriendRequest) -> NotificationObject {
        let title = String(localized: "notification_incoming_contact_request")
        // KHANDAQ (task 18, I6; DESIGN-spaces.md 9.2): a request names nobody: its words at No sender name, none at No
        // text; the name of a member who asked from a group only at Normal.
        let level = userDefaults.notificationLevel
        var body = level == .noText ? "" : (request.message ?? "")
        // A member who asked from a group: their name there over the group it came from.
        if level == .normal, let offer = groupContactOffer?(request) {
            let memberName = groupContactRequesterName?(offer) ?? NameDisplay.memberCleanName(offer.memberName)
            if !memberName.isEmpty {
                body = memberName + "\n" + body
            }
        }
        let action = NotificationAction.openRequest(requestUniqueIdentifier: request.uniqueIdentifier)

        return NotificationObject(title: title, body: body, action: action, icon: nil, tile: .pending)
    }

    func notificationObjectFromMessage(_ message: OCTMessageAbstract) -> NotificationObject {
        var title: String
        var icon: UIImage?
        var tile: AirTileView.Style?
        let chat = submanagerObjects.object(withUniqueIdentifier: message.chatUniqueIdentifier, for: .chat) as? OCTChat
        let isGroup = chat?.isGroup ?? false
        // KHANDAQ (task 18, I6; DESIGN-spaces.md 9.2): what the level shows of it.
        let event: NotifyLevel.Event = message.messageFile != nil ? (isGroup ? .groupFile : .file)
                                                                   : (isGroup ? .groupMessage : .message)
        let shown = userDefaults.notificationLevel.shown(event)
        let isGroupPrivate = isGroup && message.groupPrivateMessage
        let groupName = NotificationCoordinator.groupName(of: chat)
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 61 and 63): the place it notifies in; a private message to
        // us notifies in General's, under its own title, which names who wrote it.
        let place = notifiedPlace(of: message)
        // The band shows the tile the Air screen shows for this chat (E22).
        let groupTile: AirTileView.Style = KhandaqCommunity.isCommunity(chat)
            ? .community
            : .group(initials: AirInitials.from(groupName), tone: AirTone.index(for: message.chatUniqueIdentifier))

        // Sender display name for a group peer (used both for the private-message title and the
        // regular in-group peer prefix).
        // KHANDAQ (names, docs/NAMES.md §5): cleaned; "Member #A1B2C3" for an author whose name is gone.
        let groupPeerName: String = {
            if let peerName = AirGroupTranscript.authorName(of: message) {
                return peerName
            }
            let key = AirGroupTranscript.authorKey(of: message)
            if key.count == 64 || message.groupSenderPeerId > 0 {
                return NameDisplay.member(raw: nil, publicKey: key,
                                          peerId: message.groupSenderPeerId > 0 ? UInt32(bitPattern: message.groupSenderPeerId) : nil)
            }
            return ""
        }()

        if isGroupPrivate {
            // A direct (private) message sent to you inside a group: title it so it's unmistakably
            // addressed to you personally, not a normal group post (Android parity).
            let sender = groupPeerName.isEmpty ? groupName : groupPeerName
            title = String(localized: "group_private_message_notification_title_format", NameDisplay.isolate(sender))
            tile = groupTile
            icon = AirGroupPhoto.image(of: chat)
        }
        else if let group = chat, isGroup {
            // KHANDAQ (GRP-16, rule 63): the group, then the place, in a group with topics here.
            title = PushPreview.titled(groupName, place: ForumTopicScreens.title(of: place, in: group,
                                                                                 groups: submanagerGroups))
            tile = groupTile
            // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 36): the group's photo where the band names the group.
            icon = AirGroupPhoto.image(of: chat)
        }
        else if let friend = submanagerObjects.object(withUniqueIdentifier: message.senderUniqueIdentifier, for: .friend) as? OCTFriend {
            title = friend.displayName
            icon = friend.avatarData.flatMap { UIImage(data: $0) }
            tile = .person(initials: AirInitials.from(friend.displayName), tone: AirTone.index(for: friend.publicKey))
        }
        else {
            title = ""
        }
        // No sender name: under "Khandaq", without the contact, the group, who wrote or the photo.
        if shown?.title == .khandaq {
            title = "Khandaq"
            icon = nil
            tile = nil
        }

        var body: String = ""
        let action = ForumTopicNotify.action(chatId: message.chatUniqueIdentifier, place: place)
        let peerPrefix: String = {
            // Private messages already name the sender in the title, so no in-body peer prefix.
            guard shown?.author == true, !isGroupPrivate, !groupPeerName.isEmpty else {
                return ""
            }

            // KHANDAQ (names, docs/NAMES.md §6.2): isolated, so an RTL name does not turn the message around.
            return NameDisplay.isolate(groupPeerName) + ": "
        }()

        if let messageText = message.messageText {
            let defaultString = String(localized: "notification_new_message")

            if shown?.body == .text {
                // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): a whole tells of its words, as its first part.
                let words = messageText.groupWholeWords ?? messageText.text
                let preview = GroupMentionHelper.notificationPreviewText(words)
                // KHANDAQ (owner, 28.11): a place is named as the push names it, not shown as its wire text.
                // KHANDAQ (task 27): the words as drawn, "Emoji hidden" when nothing visible is left of them.
                let shown = PushPreviewText.isLocation(preview)
                    ? PushPreviewText.strings(AppLanguage.current).location
                    : EmojiShown.line(preview)
                body = peerPrefix + (shown.isEmpty ? defaultString : shown)
            }
            else {
                body = defaultString
            }
        }
        else if let messageFile = message.messageFile {
            // KHANDAQ (task 18, I6): at No text a file of any kind is a new file, as the push says it.
            let defaultString = shown?.body == .newFile ? PushPreviewText.strings(AppLanguage.current).newFile
                                                        : String(localized: "notification_incoming_file")

            if shown?.body == .fileKind, let album = albumVerdict(of: message)?.album {
                // KHANDAQ (media albums, DESIGN-media-albums.md 5.6): what the album holds, as the push says it.
                body = peerPrefix + MediaAlbum.body(count: album.count, videos: album.videos)
            }
            else if shown?.body == .fileKind {
                // KHANDAQ (0.2.64): a voice message, a video and a photo are named for what they are, as the
                // push preview names them; any other file by its name.
                let kindName = OCTPushPreview.kind(forFileName: messageFile.fileName)
                let kind = PushPreview.Kind(rawValue: kindName) ?? .file
                body = peerPrefix + PushPreviewText.messageBody(kind: kind, text: NameDisplay.text(messageFile.fileName),
                                                                language: AppLanguage.current)
            }
            else {
                body = defaultString
            }
        }

        return NotificationObject(title: title, body: body, action: action, icon: icon, tile: tile)
    }

    func performAction(_ action: NotificationAction) {
        switch action {
            case .openChat(let identifier):
                guard let chat = submanagerObjects.object(withUniqueIdentifier: identifier, for: .chat) as? OCTChat else {
                    return
                }

                delegate?.notificationCoordinator(self, showChat: chat)
                banNotificationsForChat(chat)
            case .openGroupPlace(let identifier, let topic):
                guard let chat = submanagerObjects.object(withUniqueIdentifier: identifier, for: .chat) as? OCTChat else {
                    return
                }

                delegate?.notificationCoordinator(self, showPlaceOf: chat, topic: topic)
                banNotificationsForChat(chat)
            case .openRequest(let identifier):
                guard let request = submanagerObjects.object(withUniqueIdentifier: identifier, for: .friendRequest) as? OCTFriendRequest else {
                    return
                }

                delegate?.notificationCoordinatorShowFriendRequest(self, showRequest: request)
            case .openGroupInvite:
                // The invitation may have been answered meanwhile; Requests shows what still waits.
                delegate?.notificationCoordinatorShowGroupInvites(self)
            case .answerIncomingCall(let userInfo):
                delegate?.notificationCoordinatorAnswerIncomingCall(self, userInfo: userInfo)
        }
    }

    func updateBadges() {
        let now = Date()
        let mentionsOnly = userDefaults.groupMentionsOnly
        let book = submanagerObjects.map { ChatBadgeBook.of($0) }
        var counted = Set<String>()
        for index in 0..<chats.count {
            let chat = chats[index]
            if NotificationCoordinator.countsOnBadges(chat, now: now, mentionsOnly: mentionsOnly,
                                                      news: badgeNews(of: chat, listedUnread: true, book: book)) {
                counted.insert(chat.uniqueIdentifier)
            }
        }
        // KHANDAQ (GRP-08): a group whose news is a mention or a reaction alone, with no unread last message (a muted
        // group's mention, a reaction to ours), counts too: it notified.
        for chatId in (book?.chats.keys).map(Array.init) ?? [] where !counted.contains(chatId) {
            guard let chat = submanagerObjects.object(withUniqueIdentifier: chatId, for: .chat) as? OCTChat, !chat.isInvalidated,
                  chat.isGroup else {
                continue
            }
            if NotificationCoordinator.countsOnBadges(chat, now: now, mentionsOnly: mentionsOnly,
                                                      news: badgeNews(of: chat, listedUnread: false, book: book)) {
                counted.insert(chatId)
            }
        }
        let chatsCount = counted.count
        var requestsCount = 0
        for index in 0..<requests.count where !AirLocalStore.shared.isBlocked(publicKey: requests[index].publicKey) {
            requestsCount += 1
        }

        delegate?.notificationCoordinator(self, updateChatsBadge: chatsCount)
        delegate?.notificationCoordinator(self, updateFriendsBadge: requestsCount)

        let badgeNumber = chatsCount + requestsCount
        // KHANDAQ (task 18, I10; DESIGN-spaces.md 9.3): the icon counts the main space only; the second space's counts
        // exist only inside it.
        if badgeNumber != appIconBadgeNumber && OpenSpace.current == nil {
            appIconBadgeNumber = badgeNumber
            UIApplication.shared.applicationIconBadgeNumber = badgeNumber
        }
    }

    /// KHANDAQ (mute for a time, 30.11.2026): whether `message` is held back by a mute now (ChatSoundPolicy.isMuted).
    func areNotificationsMuted(for message: OCTMessageAbstract) -> Bool {
        var facts = ChatSoundFacts(event: .message)
        fillMuteFacts(&facts, for: message)
        return ChatSoundPolicy.isMuted(facts)
    }

    /// What decides whether the chat of `message` is muted now (docs/SOUNDS.md, rule 11): its muted_until (a contact's
    /// "Mute" and a group's are kept on this device, ChatNotifications), whether the message mentions us and whether
    /// the chat is Khandaq Community, and a member muted in a group; and the chat's own sound (rule 10).
    func fillMuteFacts(_ facts: inout ChatSoundFacts, for message: OCTMessageAbstract) {
        guard let chat = submanagerObjects.object(withUniqueIdentifier: message.chatUniqueIdentifier, for: .chat) as? OCTChat else {
            return
        }
        facts.mutedUntil = ChatNotifications.mutedUntil(of: chat)
        facts.chatSound = ChatNotifications.sound(of: chat)
        guard chat.isGroup else {
            return
        }
        facts.isCommunity = KhandaqCommunity.isCommunity(chat)
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 67): the mute of the topic the message stands in holds it
        // back as the group's does: muted while either holds. A mention of us gets through both alike, but not in
        // Khandaq Community.
        if let topic = notifiedPlace(of: message).topicId {
            facts.mutedUntil = max(facts.mutedUntil, ChatNotifications.topicMutedUntil(topic, of: chat))
        }
        if message.groupSenderPeerId > 0 {
            // KHANDAQ (GRP-02, 26.12.2026): the member's row is under "<chat>:<peer>", as objcTox writes it ("%@:%u").
            // The chat's id is an implicitly unwrapped String: put into a string as it is, it reads "Optional(...)",
            // no row has that id, and a muted member's messages notified.
            let peerKey = "\(chat.uniqueIdentifier ?? ""):\(message.groupSenderPeerId)"

            if let peer = submanagerObjects.object(withUniqueIdentifier: peerKey, for: .groupPeer) as? OCTGroupPeer,
               peer.peerNotificationsSilent {
                facts.chatIsMuted = true
            }
        }
        // KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): a message that mentions you notifies in a
        // group set quiet too, except in Khandaq Community, where everyone can write to everyone. KHANDAQ (GRP-08,
        // docs/DESIGN-group-mentions-hidden.md, case a14): and from a member muted in the group, as on Android and the
        // desktop. Looked at only for a muted group or member: finding our own name in it reads the members.
        if facts.chatIsMuted || ChatMute.isMuted(facts.mutedUntil, at: facts.now) {
            facts.mentionsMe = mentionsSelf(message, in: chat)
        }
    }

    func mentionsSelf(_ message: OCTMessageAbstract, in chat: OCTChat) -> Bool {
        return !KhandaqCommunity.isCommunity(chat) && namesSelf(message, in: chat)
    }

    /// KHANDAQ (GRP-08): whether Only when someone mentions you holds `message` back (GroupMentionsOnly): a message of
    /// a group, not a private one to us, that does not mention us, Khandaq Community included.
    func heldByMentionsOnly(_ message: OCTMessageAbstract) -> Bool {
        guard userDefaults.groupMentionsOnly, !message.isOutgoing(),
              let chat = submanagerObjects.object(withUniqueIdentifier: message.chatUniqueIdentifier, for: .chat) as? OCTChat,
              chat.isGroup else {
            return false
        }
        return GroupMentionsOnly.holds(mentionsOnly: true, isGroup: true, mentionsMe: namesSelf(message, in: chat),
                                       isPrivate: message.groupPrivateMessage)
    }

    /// Whether `message`, of someone else, names us (docs/DESIGN-group-mentions-hidden.md section 1). KHANDAQ (GRP-38):
    /// by its block, our key in the group with a handle of ours, or by a whole "@" token of its own words that is one
    /// (AirGroupTranscript.mentionsMe(inText:)); while the group gives us no key, by our name in its block, from an
    /// older client. KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): a whole's first part by the whole's words.
    /// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): a file whose caption came in the fields of its BEGIN by the rows of
    /// that caption, which tell of nothing of their own: the file's notification is that of a mention. objcTox writes
    /// them in the call on the main thread that makes the row of the file, as it takes an event (shouldEnqueueMessage).
    func namesSelf(_ message: OCTMessageAbstract, in chat: OCTChat) -> Bool {
        if !message.isOutgoing(), BeginCaptionRows.tookCaption(message) {
            return BeginCaptionRows.rows(of: message).contains { namesSelf($0, in: chat) }
        }
        // A text with no "@" and no block asks for nobody's identity.
        guard !message.isOutgoing(), let text = message.messageText?.groupWholeWords ?? message.messageText?.text,
              AirGroupTranscript.mayMention(text), let identity = groupSelfIdentity?(chat) else {
            return false
        }
        // KHANDAQ (GRP-08): or by a key we had in the group before a rejoin (groupEarlierSelfKeys).
        return AirGroupTranscript.mentionsMe(inText: text, selfKey: identity.key, selfName: identity.name,
                                             earlierKeys: groupEarlierSelfKeys?(chat) ?? [])
    }

    // func chatsBadge() -> Int {
    //     // TODO update to new Realm and filter unread chats with predicate "lastMessage.dateInterval > lastReadDateInterval"
    //     var badge = 0

    //     for index in 0..<chats.count {
    //         guard let chat = chats[index] as? OCTChat else {
    //             continue
    //         }

    //         if chat.hasUnreadMessages() {
    //             badge += 1
    //         }
    //     }

    //     return badge
    // }
}
