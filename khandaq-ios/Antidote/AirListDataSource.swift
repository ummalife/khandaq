// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

protocol AirListDataSourceDelegate: class {
    func airList(_ list: AirListDataSource, didSelectChat chat: OCTChat)
    func airList(_ list: AirListDataSource, didRequestGroupInfo chat: OCTChat)
    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5.1): Info of a person's row: the chat with its dossier open.
    func airList(_ list: AirListDataSource, didRequestPersonInfo chat: OCTChat)
    /// KHANDAQ (X-1, section 5.1): Invite to group > To new group: New group with the contact chosen on it.
    func airList(_ list: AirListDataSource, didRequestNewGroupWith friend: OCTFriend)
    func airList(_ list: AirListDataSource, present controller: UIViewController)
    /// The counts, the empty state or what can be selected changed.
    func airListDidUpdate(_ list: AirListDataSource)
    func airListSelectionDidChange(_ list: AirListDataSource)
    /// "Select" in a row's menu: start choosing chats, with this row already chosen.
    func airList(_ list: AirListDataSource, didRequestSelectionStartingAt indexPath: IndexPath)
}

/**
 Feeds the Air list from the database: chats, contacts without a chat, incoming requests and the
 messages still on their way, turned into AirEntry values and handed to AirListBuilder, so every number
 on the screen comes from one snapshot.

 Database changes are coalesced into one rebuild per run loop turn. A rebuild while the list is on
 screen is applied as a batch update (AirListDiff), so a person who comes online is the one row that
 moves; with Reduce Motion the change cross-fades instead. Nothing is applied while the list is off
 screen, while chats are being selected, while a row's actions are open or its menu is up: the list
 catches up as soon as that ends.
 */
final class AirListDataSource: NSObject {
    weak var delegate: AirListDataSourceDelegate?

    let tableView: UITableView
    private(set) var snapshot = AirSnapshot.empty
    private(set) var filter = AirFilter.current
    private(set) var query = ""

    private let theme: Theme
    private let timeFormatter = DateFormatter(type: .time)
    private let dateFormatter = DateFormatter(type: .relativeDate)

    private weak var submanagerChats: OCTSubmanagerChats!
    private weak var submanagerGroups: OCTSubmanagerGroups!
    private weak var submanagerObjects: OCTSubmanagerObjects!
    private weak var submanagerFriends: OCTSubmanagerFriends!

    private let chats: Results<OCTChat>
    private let friends: Results<OCTFriend>
    private let requests: Results<OCTFriendRequest>
    private let transitMessages: Results<OCTMessageAbstract>
    /// KHANDAQ (task 48): what the builds take of our messages in transit, from one read of them to the next: the count
    /// of each chat's (transitCounts). Read again once their notifier told of a change. Counts, not the rows: a row of
    /// ours deleted on the main thread before the notifier tells of it would be gone under the next build.
    private var keptTransit: [String: TransitCount]?
    /// KHANDAQ (task 48): how many times the builds read our messages in transit; the tests read it.
    private(set) var transitReads = 0
    /// The count of our messages in transit of one chat as a person's chat counts them and as a group's.
    fileprivate struct TransitCount {
        let person: Int
        let group: Int
    }
    /// KHANDAQ (task 19 B): the marks of the chat list, in memory.
    private let badgeBook: ChatBadgeBook
    private var tokens: [RLMNotificationToken] = []
    private var observers: [NSObjectProtocol] = []
    // KHANDAQ (task 10, power P3): stops while the app is in the background.
    private var presenceTimer: ForegroundTimer?

    private var chatsById: [String: OCTChat] = [:]
    private var friendsByKey: [String: OCTFriend] = [:]
    private var requestsById: [String: OCTFriendRequest] = [:]
    /// Cards declined a moment ago: hidden while the toast offers "Undo", removed for good when it goes.
    private var declining = Set<String>()
    private var messageHits: [AirMessageHit] = []
    /// KHANDAQ (task 48): the look for the messages the command line's query finds, from the query until what it found
    /// is shown; a newer query, one that looks for nothing and the profile's close cancel it.
    private var searching: SearchLook?
    /// KHANDAQ (task 48): told off the main thread as a look begins to read the messages, with its query and whether it
    /// runs on the main thread; the tests listen here and may hold the look.
    var searchBegins: ((_ query: String, _ onMainThread: Bool) -> Void)?
    private var photos: [String: (data: Data, image: UIImage)] = [:]

    private var rebuildScheduled = false
    /// KHANDAQ (task 19A, inbox #124): when the list was last built (system uptime), and whether a build for the presence
    /// of contacts and members waits for its second to pass (setNeedsPresenceRebuild).
    private var lastRebuild: TimeInterval = -.greatestFiniteMagnitude
    private var presenceRebuildScheduled = false
    /// The least time between two builds for presence alone.
    static let presenceRebuildInterval: TimeInterval = 1
    /// KHANDAQ (task 48): a build for what the database tells of (a chat, a message, a request, a mark) takes a storm
    /// as one: the first change after a quiet while builds at once, those that come within this time of that build
    /// are one build at its end, of the state then (setNeedsCalmRebuild). The tests lengthen it, to tell one storm
    /// from two.
    static var calmRebuildInterval: TimeInterval = 0.4
    private var calmRebuildScheduled = false
    /// When the while of the last build for the database began (system uptime).
    private var lastCalmRebuild: TimeInterval = -.greatestFiniteMagnitude
    /// KHANDAQ (task 48): the unread count of each chat, kept from one build to the next until the chat changes.
    private var unreadCounts = AirUnreadCounts()
    /// KHANDAQ (PRS-03, the owner's task 36): our own node as the list last heard of it, and the hold of the first
    /// seconds after it came online (AirPresenceSettling), while the contacts come up one after another.
    private var heardOwnNode = AirSelfNetwork.state
    private var settling: AirPresenceSettling?
    private var settlingCheckScheduled = false
    private var pendingRebuild = false
    private var hasLoaded = false
    private var hasRevealed = false
    private var openMenus = 0
    private var isSwipingRow = false
    /// KHANDAQ (wave 1, 30.11.2026): a row was pinned or unpinned: the next update moves it with the layout motion.
    private var movesPinnedRow = false
    /// KHANDAQ (accessibility I-56, 23.12.2026): a card answered by Accept, until the list shows it gone: its item's id
    /// and where a screen reader's focus stood in it, its place among what the list reads (AirSnapshot.stops); nil for
    /// none.
    private var accepted: (row: String, place: Int?)?

    /// KHANDAQ (accessibility I-56, 23.12.2026; docs/SPOKEN.md section 4): where a card answered by Accept gives a
    /// screen reader's focus; the tests listen here, as for ChatInputView.post.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }
    /// Whether a screen reader's focus stands on `view`; the tests say where it stands.
    static var isFocused: (UIView) -> Bool = { view in
        return view.accessibilityElementIsFocused()
    }

    init(theme: Theme,
         tableView: UITableView,
         submanagerChats: OCTSubmanagerChats,
         submanagerGroups: OCTSubmanagerGroups,
         submanagerObjects: OCTSubmanagerObjects,
         submanagerFriends: OCTSubmanagerFriends) {
        self.theme = theme
        self.tableView = tableView
        self.submanagerChats = submanagerChats
        self.submanagerGroups = submanagerGroups
        self.submanagerObjects = submanagerObjects
        self.submanagerFriends = submanagerFriends

        chats = submanagerObjects.chats().sortedResultsUsingProperty("lastActivityDateInterval", ascending: false)
        friends = submanagerObjects.friends()
        requests = submanagerObjects.friendRequests()
        transitMessages = submanagerObjects.messages(predicate: AirListDataSource.transitPredicate)
        badgeBook = ChatBadgeBook.of(submanagerObjects)

        super.init()

        configureTable()
        observeChanges()
        rebuild(animated: false)
    }

    deinit {
        tokens.forEach { $0.invalidate() }
        observers.forEach { NotificationCenter.default.removeObserver($0) }
        presenceTimer?.invalidate()
        searching?.cancel()
    }

    // MARK: - What the controller drives

    func setFilter(_ filter: AirFilter) {
        guard self.filter != filter else {
            return
        }
        self.filter = filter
        AirFilter.current = filter
        // The person asked for another list, so it shows now instead of being held like a background
        // change. A sideways swipe that changes the filter also opens the actions of the row under the
        // finger: close them first.
        if isSwipingRow {
            tableView.setEditing(false, animated: false)
            isSwipingRow = false
        }
        rebuild(animated: true, force: openMenus == 0)
    }

    /// The command line's search. KHANDAQ (task 48): the chats it names narrow the list at once; the messages it finds
    /// are looked for once its typing rests (ChatSearchStepper.typingRest), off the main thread, and come in a build of
    /// their own. Until then the list keeps those of the query before, as the steps through a conversation keep their
    /// rows; a query that looks for nothing empties them at once. Each letter read the whole history on the main thread.
    func setQuery(_ query: String) {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed != self.query else {
            return
        }
        self.query = trimmed
        searching?.cancel()
        searching = nil
        if trimmed.isEmpty {
            messageHits = []
        }
        else {
            lookForMessages(matching: trimmed)
        }
        // Typing narrows the list at once; sliding rows on every keystroke would only be noise.
        rebuild(animated: false)
    }

    func willAppear() {
        // KHANDAQ (accessibility I-56): a card accepted just before the list was left says nothing when it comes back.
        accepted = nil
        refreshGroupPeers()
        // Not in the window yet at this point, so the usual hold would keep the list as it was.
        if pendingRebuild || !hasLoaded {
            rebuild(animated: false, force: true)
        }
        if !hasRevealed {
            hideRowsForReveal()
        }
    }

    func didAppear() {
        if !hasRevealed {
            hasRevealed = true
            revealRows()
        }
        if pendingRebuild {
            setNeedsRebuild()
        }
    }

    /// Call when choosing chats ends, so the updates held back meanwhile arrive.
    func editingDidEnd() {
        if pendingRebuild {
            setNeedsRebuild()
        }
    }

    /// KHANDAQ (04.12.2026): whether the managers the list holds weakly are still there. A logout or a switch of profile
    /// lets them go while the list may stay a moment longer; a notification heard then read one that was gone.
    var managersAreThere: Bool {
        return submanagerChats != nil && submanagerGroups != nil && submanagerObjects != nil && submanagerFriends != nil
    }

    /// True while the list may act on what it hears; once its managers went it stops listening for good, and false.
    private func mayHear() -> Bool {
        guard managersAreThere else {
            observers.forEach { NotificationCenter.default.removeObserver($0) }
            observers.removeAll()
            presenceTimer?.invalidate()
            presenceTimer = nil
            return false
        }
        return true
    }

    func refreshGroupPeers() {
        guard managersAreThere else {
            return
        }
        for index in 0..<chats.count {
            let chat = chats[index]
            if chat.isGroup {
                submanagerGroups.refreshPeers(for: chat)
            }
        }
    }

    /// Chats picked in selection mode, in list order.
    var selectedChats: [OCTChat] {
        let paths = (tableView.indexPathsForSelectedRows ?? []).sorted()
        return paths.compactMap { snapshot.entry(at: $0) }.compactMap { liveChat($0.id) }
    }

    var hasSelectableRows: Bool {
        return snapshot.sections.contains { section in
            section.items.contains { item in
                if case .entry(let entry) = item {
                    return liveChat(entry.id) != nil
                }
                return false
            }
        }
    }

    func deleteSelectedChats() {
        ChatListContent.removeChats(selectedChats, submanagerChats: submanagerChats, submanagerGroups: submanagerGroups)
    }

    func canSelect(at indexPath: IndexPath) -> Bool {
        guard let entry = snapshot.entry(at: indexPath) else {
            return false
        }
        return liveChat(entry.id) != nil
    }
}

// MARK: - Lookups

private extension AirListDataSource {
    // Updates can be held back (selection, an open menu or swipe), so the snapshot may still show an
    // object the database has just deleted. Realm raises on any access to such an object; every action
    // goes through these lookups and simply finds nothing.

    func liveChat(_ id: String) -> OCTChat? {
        guard let chat = chatsById[id], !chat.isInvalidated else {
            return nil
        }
        return chat
    }

    func liveFriend(_ publicKey: String) -> OCTFriend? {
        guard let friend = friendsByKey[publicKey], !friend.isInvalidated else {
            return nil
        }
        return friend
    }

    func liveRequest(_ id: String) -> OCTFriendRequest? {
        guard let request = requestsById[id], !request.isInvalidated else {
            return nil
        }
        return request
    }
}

// MARK: - Building

private extension AirListDataSource {
    /// Our own messages that have not reached anyone yet: 1:1 texts without a receipt, files queued for
    /// an offline friend, group messages queued while the group was disconnected. A 1:1 row counts them
    /// only while the person is away (AirReach.messagesInTransit), as the conversation's tray does. Group
    /// rows match only through groupPendingSend: a sent group text is marked delivered when it is sent.
    static var transitPredicate: NSPredicate {
        return NSPredicate(
            format: "senderUniqueIdentifier == nil AND groupSystemMessage == NO AND groupHistorySync == NO AND groupSenderPeerId == 0 AND (groupPendingSend == YES OR (messageText != nil AND messageText.isDelivered == NO) OR (messageFile != nil AND messageFile.fileType == %d AND messageFile.internalFileNumber == %d))",
            OCTMessageFileType.waitingConfirmation.rawValue,
            Int32(bitPattern: kOCTToxFileNumberFailure))
    }

    func configureTable() {
        tableView.dataSource = self
        tableView.delegate = self
        tableView.backgroundColor = KQColor.surface
        tableView.separatorStyle = .none
        tableView.rowHeight = UITableViewAutomaticDimension
        tableView.estimatedRowHeight = KQSize.rowPhone
        tableView.sectionHeaderHeight = UITableViewAutomaticDimension
        tableView.estimatedSectionHeaderHeight = KQSpace.x32
        tableView.sectionFooterHeight = 0
        tableView.sectionHeaderTopPadding = 0
        tableView.allowsMultipleSelectionDuringEditing = true
        tableView.keyboardDismissMode = .onDrag
        tableView.tintColor = KQColor.ink
        tableView.accessibilityIdentifier = "air.list"

        tableView.register(AirRowCell.self, forCellReuseIdentifier: AirRowCell.reuseIdentifier)
        tableView.register(AirRequestCell.self, forCellReuseIdentifier: AirRequestCell.reuseIdentifier)
        tableView.register(AirMessageCell.self, forCellReuseIdentifier: AirMessageCell.reuseIdentifier)
        tableView.register(AirSectionHeaderView.self, forHeaderFooterViewReuseIdentifier: AirSectionHeaderView.reuseIdentifier)
    }

    func observeChanges() {
        tokens.append(chats.addNotificationBlock { [weak self] change in
            self?.handle(change, source: "chats")
        })
        tokens.append(friends.addNotificationBlock { [weak self] change in
            // A contact who comes or goes: presence, gathered (inbox #124).
            self?.handle(change, source: "friends", presence: true)
        })
        tokens.append(requests.addNotificationBlock { [weak self] change in
            self?.handle(change, source: "requests")
        })
        tokens.append(transitMessages.addNotificationBlock { [weak self] change in
            // KHANDAQ (task 48): whatever the notifier tells, the next build reads them again.
            self?.keptTransit = nil
            self?.handle(change, source: "transit")
        })
        // KHANDAQ (task 48): the messages and the members of the groups, as far as an unread count is made of them: the
        // chats whose kept counts a change leaves stale (AirUnreadCounts). Read in Realm's own call, where the places
        // of the change are those of the results it hands over: Results.addNotificationBlock reads them a turn later,
        // when the database may have moved on. The build they ask for waits for a turn of its own, as Realm may call
        // this inside a write of objcTox.
        if let messages = submanagerObjects.objects(for: .messageAbstract, predicate: nil) {
            tokens.append(messages.addNotificationBlock({ [weak self] results, change, error in
                self?.messagesChanged(change, in: results, error: error)
            }, keyPaths: AirUnreadCounts.messageKeyPaths))
        }
        if let peers = submanagerObjects.objects(for: .groupPeer, predicate: nil) {
            tokens.append(peers.addNotificationBlock({ [weak self] results, change, error in
                self?.peersChanged(change, in: results, error: error)
            }, keyPaths: AirUnreadCounts.peerKeyPaths))
        }

        let center = NotificationCenter.default
        // KHANDAQ (04.12.2026): every notification first asks whether the managers are still there (mayHear).
        observers.append(center.addObserver(forName: .octGroupConnectionStatusChange, object: nil, queue: .main) { [weak self] notification in
            guard let self = self, self.mayHear() else {
                return
            }
            if let chatId = notification.userInfo?[kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey] as? String,
               let chat = self.liveChat(chatId) {
                self.submanagerGroups.refreshPeers(for: chat)
            }
            self.setNeedsPresenceRebuild()
        })
        // Members who come and go: the online counts of the groups, gathered (inbox #124).
        observers.append(center.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.setNeedsPresenceRebuild()
        })
        observers.append(center.addObserver(forName: .airGroupInvitesDidChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.setNeedsRebuild()
        })
        // KHANDAQ (task 19 B): a mark came or went, a reaction to an older message included: its row redraws.
        // KHANDAQ (task 48): within the while of the builds for the database, as the marks are of its rows.
        observers.append(center.addObserver(forName: ChatBadgeBook.didChange, object: badgeBook, queue: .main) { [weak self] _ in
            self?.setNeedsCalmRebuild()
        })
        // KHANDAQ (GRP-09): a member hidden or shown again: the rows of groups show their last lines and counts anew.
        var hiddenKeys = AirHiddenMembers.keys()
        observers.append(center.addObserver(forName: .airLocalStoreDidChange, object: AirLocalStore.shared, queue: .main) { [weak self] _ in
            let now = AirHiddenMembers.keys()
            guard let self = self, self.mayHear(), now != hiddenKeys else {
                return
            }
            hiddenKeys = now
            // KHANDAQ (task 48): what a hidden member wrote counts for nothing, in every group.
            self.unreadCounts.forgetAll()
            self.setNeedsRebuild()
        })
        // KHANDAQ (redesign v2, C02): a chat muted or unmuted, or a mute that ran out (ChatNotifications.Clock): the
        // rows show the bell off anew.
        observers.append(center.addObserver(forName: .chatNotificationsDidChange, object: nil,
                                            queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.setNeedsRebuild()
        })
        // KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4): a chat pinned or in favorites from the menu of a person on the
        // Contacts page: the rows show it, as after the list's own menu.
        observers.append(center.addObserver(forName: .chatPinsDidChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.setNeedsRebuild()
        })
        // KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rule 46): a place of a group with topics was read: the
        // group's row counts anew (its count is kept by the marks too, AirUnreadCounts.Stamp).
        observers.append(center.addObserver(forName: .forumTopicReadsDidChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.setNeedsRebuild()
        })
        // KHANDAQ (GRP-16 stage 3, rule 48): the topics of a group changed: its row names the topic of its last message
        // by its title now.
        observers.append(center.addObserver(forName: .octGroupForumTopicsChanged, object: nil, queue: .main) { [weak self] note in
            ForumTopicScreens.heldChanged(groupId: note.userInfo?[kOCTGroupForumTopicsChangedGroupIdKey] as? String)
            guard let self = self, self.mayHear() else {
                return
            }
            self.setNeedsRebuild()
        })
        // KHANDAQ (UX-1, NET-01): our own node went off: presence goes from the rows at once. KHANDAQ (PRS-03, the
        // owner's task 36): it came back: the list shows it once the first reports of the contacts settle, their dots
        // together.
        observers.append(center.addObserver(forName: AirSelfNetwork.didChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            if self.ownNodeChanged(to: AirSelfNetwork.state, at: ProcessInfo.processInfo.systemUptime) {
                self.setNeedsRebuild()
            }
        })
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): your setting changed (here, by a restore or on another
        // screen): the rows show presence the new way. A contact who asks comes with the contacts' own notifications.
        observers.append(center.addObserver(forName: OnlineSeenNow.didChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.setNeedsRebuild()
        })

        // "3 min ago" has to age, and group peers only report when asked.
        presenceTimer = ForegroundTimer(interval: 60) { [weak self] in
            guard let self = self, self.tableView.window != nil, self.mayHear() else {
                return
            }
            self.refreshGroupPeers()
            // KHANDAQ (task 48): the counts are made anew once a minute, for what no change tells of (AirUnreadCounts).
            self.unreadCounts.forgetAll()
            self.setNeedsRebuild()
        }
    }

    func handle<T: OCTObject>(_ change: ResultsChange<T>, source: String, presence: Bool = false) {
        switch change {
            case .initial:
                break
            case .update:
                if presence {
                    setNeedsPresenceRebuild()
                }
                else {
                    setNeedsCalmRebuild()
                }
            case .error(let error):
                NSLog("AirListDataSource \(source) update error: \(error)")
        }
    }

    /// KHANDAQ (task 19A, inbox #124): presence builds the list at most once a second. Every contact or member who came
    /// or went built it again and sorted it ("online now" first), and a group of 128 coming online stalled the list: a
    /// tester saw the app hang a little at each one. The first in a second builds at once, the rest are one build at
    /// its end, of the state then; a build for anything else (a message, a chat, a request) is not held by it
    /// (setNeedsCalmRebuild).
    func setNeedsPresenceRebuild() {
        let now = ProcessInfo.processInfo.systemUptime
        if settling?.holds(at: now) == true {
            // KHANDAQ (PRS-03, the owner's task 36): one more report of the first seconds: the build waits for all.
            settling?.presenceChanged(at: now)
            return
        }
        guard !presenceRebuildScheduled else {
            return
        }
        let wait = lastRebuild + AirListDataSource.presenceRebuildInterval - ProcessInfo.processInfo.systemUptime
        guard wait > 0 else {
            setNeedsRebuild()
            return
        }
        presenceRebuildScheduled = true
        DispatchQueue.main.asyncAfter(deadline: .now() + wait) { [weak self] in
            guard let self = self else {
                return
            }
            self.presenceRebuildScheduled = false
            self.setNeedsRebuild()
        }
    }

    func setNeedsRebuild() {
        guard !rebuildScheduled else {
            return
        }
        rebuildScheduled = true
        DispatchQueue.main.async { [weak self] in
            guard let self = self else {
                return
            }
            self.rebuildScheduled = false
            self.rebuild(animated: true)
        }
    }

    /// KHANDAQ (task 48): a build for what the database tells of. Every change it told of built the whole list on the
    /// next turn and made the unread count of every chat anew, which reads the chat's messages (in a group, those of
    /// each member too) on the main thread: a storm of requests or of messages kept the main thread building the list
    /// one change after another. The first change after a quiet while builds at once, as before; those that come
    /// within calmRebuildInterval of that build are one build at its end, of the state then, so the last of them
    /// always shows. A build asked for and not made yet shows the change too.
    func setNeedsCalmRebuild() {
        guard !rebuildScheduled, !calmRebuildScheduled else {
            return
        }
        let now = ProcessInfo.processInfo.systemUptime
        let wait = lastCalmRebuild + AirListDataSource.calmRebuildInterval - now
        guard wait > 0 else {
            lastCalmRebuild = now
            setNeedsRebuild()
            return
        }
        calmRebuildScheduled = true
        DispatchQueue.main.asyncAfter(deadline: .now() + wait) { [weak self] in
            guard let self = self else {
                return
            }
            self.calmRebuildScheduled = false
            self.lastCalmRebuild = ProcessInfo.processInfo.systemUptime
            self.setNeedsRebuild()
        }
    }

    /// KHANDAQ (task 48): the messages changed (AirUnreadCounts.messageKeyPaths), in Realm's own call. The chats of the
    /// messages that came or changed count anew; every chat does when some went, as a message gone no longer tells
    /// which chat it was of. Then a build, for a message that changed no chat: a member's private one, an older one a
    /// history brought.
    func messagesChanged(_ change: RLMCollectionChange?, in results: RLMResults<AnyObject>?, error: Error?) {
        if let error = error {
            NSLog("AirListDataSource messages update error: \(error)")
            return
        }
        guard let change = change, let results = results else {
            return
        }
        if !change.deletions.isEmpty {
            unreadCounts.forgetAll()
        }
        else {
            for place in change.insertions + change.modifications where place.uintValue < results.count {
                if let message = results.object(at: place.uintValue) as? OCTMessageAbstract, !message.isInvalidated {
                    unreadCounts.chatChanged(message.chatUniqueIdentifier)
                }
            }
        }
        DispatchQueue.main.async { [weak self] in
            self?.setNeedsCalmRebuild()
        }
    }

    /// KHANDAQ (task 48): the members of the groups changed (AirUnreadCounts.peerKeyPaths), in Realm's own call. A
    /// group counts the private messages of the members it lists, each from the member's own read date: the groups of
    /// the members who came or whose private messages were read count anew, every group when some went. A read date
    /// asks for a build; members who come and go build with their presence, within its second
    /// (setNeedsPresenceRebuild).
    func peersChanged(_ change: RLMCollectionChange?, in results: RLMResults<AnyObject>?, error: Error?) {
        if let error = error {
            NSLog("AirListDataSource peers update error: \(error)")
            return
        }
        guard let change = change, let results = results else {
            return
        }
        if !change.deletions.isEmpty {
            unreadCounts.groupsChanged()
        }
        for place in change.insertions + change.modifications where place.uintValue < results.count {
            if let peer = results.object(at: place.uintValue) as? OCTGroupPeer, !peer.isInvalidated {
                unreadCounts.chatChanged(peer.chatUniqueIdentifier)
            }
        }
        guard !change.modifications.isEmpty else {
            return
        }
        DispatchQueue.main.async { [weak self] in
            self?.setNeedsCalmRebuild()
        }
    }

    /// KHANDAQ (PRS-03, the owner's task 36): our own node changed to `state` at `now`; true when the list is to build
    /// at once. Online from not online, after the list was shown: the list holds what it showed of our node while the
    /// contacts come up (AirPresenceSettling), and builds when that settles. Not online: at once, the hold gone.
    func ownNodeChanged(to state: AirNetworkState, at now: TimeInterval) -> Bool {
        let before = heardOwnNode
        heardOwnNode = state
        guard state.isOnline else {
            settling = nil
            return true
        }
        guard !before.isOnline, hasLoaded else {
            return settling == nil
        }
        settling = AirPresenceSettling(shown: before, at: now)
        checkSettlingLater()
        return false
    }

    /// Builds once the hold of the first seconds online is over, later again while reports keep coming.
    private func checkSettlingLater() {
        guard !settlingCheckScheduled, let ends = settling?.ends else {
            return
        }
        settlingCheckScheduled = true
        let wait = max(0, ends - ProcessInfo.processInfo.systemUptime)
        DispatchQueue.main.asyncAfter(deadline: .now() + wait) { [weak self] in
            guard let self = self else {
                return
            }
            self.settlingCheckScheduled = false
            guard let settling = self.settling else {
                return
            }
            if settling.holds(at: ProcessInfo.processInfo.systemUptime) {
                self.checkSettlingLater()
                return
            }
            self.settling = nil
            guard self.mayHear() else {
                return
            }
            self.setNeedsRebuild()
        }
    }

    var shouldHoldUpdates: Bool {
        return tableView.window == nil || tableView.isEditing || openMenus > 0 || isSwipingRow
    }

    func rebuild(animated: Bool, force: Bool = false) {
        // The rows read the managers (a group's online members): none once they went.
        guard managersAreThere else {
            return
        }
        if hasLoaded && !force && shouldHoldUpdates {
            pendingRebuild = true
            return
        }
        pendingRebuild = false
        let now = ProcessInfo.processInfo.systemUptime
        lastRebuild = now

        // KHANDAQ (UX-1, NET-01): our own node, read at every build: the list follows it (AirSelfNetwork.didChange), as
        // it was while the first seconds online settle (PRS-03).
        let ownNode = settling?.ownNode(AirSelfNetwork.state, at: now) ?? AirSelfNetwork.state
        let (entries, airRequests) = makeEntries(ownNode: ownNode)
        let next = AirListBuilder.build(entries: entries,
                                        requests: airRequests,
                                        messageHits: messageHits,
                                        filter: filter,
                                        query: query,
                                        ownNode: ownNode,
                                        onlineSeenBy: OnlineSeenNow.setting)
        apply(next, animated: animated)
    }

    /// `ownNode`: our own node now; while it is not online the rows say nothing of presence (NET-01).
    func makeEntries(ownNode: AirNetworkState) -> ([AirEntry], [AirRequest]) {
        let now = Date().timeIntervalSince1970
        let favoriteKeys = UserDefaultsManager().favoriteChatKeys
        let pins = ChatPinsStore.current
        let linkSettling = SelfConnectionTracker.friendLinksMayStillBeConnecting

        var nextChats: [String: OCTChat] = [:]
        var nextFriends: [String: OCTFriend] = [:]
        var friendsWithChat = Set<String>()
        for index in 0..<chats.count {
            let chat = chats[index]
            nextChats[chat.uniqueIdentifier] = chat
            if !chat.isGroup, !chat.isSavedMessages, let friend = chat.friends.lastObject() as? OCTFriend {
                friendsWithChat.insert(friend.publicKey)
            }
        }

        let transit = transitCounts(chats: nextChats)
        let names = contactNames()
        var entries: [AirEntry] = []

        for index in 0..<chats.count {
            let chat = chats[index]
            let favorite = favoriteKeys.contains(ChatFavoritesStore.favoriteKey(for: chat))
            var entry: AirEntry
            if chat.isSavedMessages {
                entry = savedEntry(for: chat, isFavorite: favorite)
            }
            else if chat.isGroup {
                entry = groupEntry(for: chat, ownNode: ownNode, transitCount: transit[chat.uniqueIdentifier] ?? 0, isFavorite: favorite)
            }
            else {
                let friend = chat.friends.lastObject() as? OCTFriend
                if let friend = friend {
                    nextFriends[friend.publicKey] = friend
                }
                entry = directEntry(for: chat,
                                    friend: friend,
                                    names: names,
                                    transitCount: transit[chat.uniqueIdentifier] ?? 0,
                                    isFavorite: favorite,
                                    now: now,
                                    linkSettling: linkSettling,
                                    ownNode: ownNode)
            }
            entry.pinOrder = pins.order(of: chat)
            // KHANDAQ (task 19 B): the marks from the summary in memory; no query (docs/DESIGN-chatlist-badges.md §8).
            badgeBook.show(on: &entry)
            entries.append(entry)
        }

        // Contacts nobody has written to yet: the row starts the conversation.
        for index in 0..<friends.count {
            let friend = friends[index]
            nextFriends[friend.publicKey] = friend
            guard !friendsWithChat.contains(friend.publicKey) else {
                continue
            }
            // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): approximate when they or we ask.
            let reach = AirReach.friend(connection: friend.connectionStatus,
                                        lastSeenOnlineInterval: friend.lastSeenOnlineInterval,
                                        now: now,
                                        selfLinkSettling: linkSettling,
                                        askedAt: AirLocalStore.shared.askedAt(publicKey: friend.publicKey),
                                        approximate: OnlineSeenNow.contact(friend),
                                        checkingAfterReturn: ReturnCheck.shared.friendChecking(friend.friendNumber))
                .known(ownNode: ownNode)
            entries.append(AirEntry(id: friend.publicKey,
                                    kind: .contact,
                                    title: names[friend.publicKey] ?? friend.displayName,
                                    reach: reach,
                                    preview: String(localized: reach == .pending ? "air_hint_request_sent" : "air_hint_no_messages"),
                                    previewStyle: .hint,
                                    lastDelivery: nil,
                                    timeText: "",
                                    activity: 0,
                                    transitCount: 0,
                                    unreadCount: 0,
                                    isFavorite: false,
                                    avatarData: friend.avatarData,
                                    tone: AirTone.index(for: friend.publicKey)))
        }

        var nextRequests: [String: OCTFriendRequest] = [:]
        var airRequests: [AirRequest] = []
        for index in 0..<requests.count {
            let request = requests[index]
            // A blocked key never shows; AirBlockGuard drops the request a moment later.
            guard !AirLocalStore.shared.isBlocked(publicKey: request.publicKey) else {
                continue
            }
            nextRequests[request.uniqueIdentifier] = request
            guard !declining.contains(request.uniqueIdentifier) else {
                continue
            }
            let date = Date(timeIntervalSince1970: request.dateInterval)
            // A member who asked from a group is shown by their name there and the group's.
            var kind = AirRequestKind.contact
            if let offer = submanagerFriends?.groupContactOffer(for: request) {
                let group = NameDisplay.text(offer.groupName) ?? String(localized: "group_chat_default_title")
                // KHANDAQ (inbox #141): a name that came later, else the label of their key, not "Group member".
                kind = .member(name: AirGroupContactOffer.requesterName(of: offer,
                                                                        submanagerGroups: submanagerGroups,
                                                                        submanagerObjects: submanagerObjects),
                               group: group)
            }
            airRequests.append(AirRequest(id: request.uniqueIdentifier,
                                          publicKey: request.publicKey,
                                          message: (request.message ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                                          timeText: ChatListContent.timeText(for: date, timeFormatter: timeFormatter, dateFormatter: dateFormatter),
                                          date: request.dateInterval,
                                          kind: kind))
        }

        // Invitations to groups wait as cards too, while the contact who sent them is still a contact.
        for invite in AirGroupInvites.shared.items where !declining.contains(invite.id) {
            guard let inviter = nextFriends[invite.inviterKey], !inviter.isInvalidated else {
                continue
            }
            let name = KhandaqCommunity.displayName(forInviteData: invite.data)
                ?? NameDisplay.text(invite.groupName) ?? String(localized: "group_chat_default_title")
            airRequests.append(AirRequest(id: invite.id,
                                          publicKey: invite.inviterKey,
                                          message: "",
                                          timeText: ChatListContent.timeText(for: invite.date, timeFormatter: timeFormatter, dateFormatter: dateFormatter),
                                          date: invite.date.timeIntervalSince1970,
                                          // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): the card does
                                          // not tell that an inviter whose presence shows approximately is away; Join
                                          // says it when they are not there.
                                          kind: .group(name: name,
                                                       inviter: inviter.displayName,
                                                       inviterOnline: OnlineSeenRules.offeredAsOnline(
                                                           online: inviter.connectionStatus != .none,
                                                           approximate: OnlineSeenNow.contact(inviter)))))
        }

        // KHANDAQ (wave 1, 30.11.2026): a chat deleted since the last build drops out of the pinned.
        ChatPinsStore.forgetChats(withIdentifiers: Set(chatsById.keys).subtracting(nextChats.keys))
        // KHANDAQ (task 48): and its kept count.
        unreadCounts.keepOnly(Set(nextChats.keys))
        chatsById = nextChats
        friendsByKey = nextFriends
        requestsById = nextRequests
        return (entries, airRequests)
    }

    /// The count of our messages in transit of each chat of `chats` (transitEntries): a person's chat counts all of
    /// them, a group's those waiting to be sent alone (see transitPredicate), the saved messages none.
    /// KHANDAQ (task 48): read when the notifier of the transit told of a change since the last read (keptTransit), and
    /// as rows, never counted. Realm counts results nobody read by running their query again, on this thread: every
    /// build counted every message of ours in the profile, at every letter of a search, every message that came and
    /// every change of presence, some 65 ms on a computer at 200,000 texts. Read as rows, the results take what their
    /// notifier ran in the background.
    func transitCounts(chats: [String: OCTChat]) -> [String: Int] {
        let kept = keptTransit ?? readTransit()
        keptTransit = kept
        var counts: [String: Int] = [:]
        for (chatId, count) in kept {
            guard let chat = chats[chatId], !chat.isSavedMessages else {
                continue
            }
            let entries = chat.isGroup ? count.group : count.person
            if entries > 0 {
                counts[chatId] = entries
            }
        }
        return counts
    }

    /// Our messages in transit by chat, read in one traversal of the results, counted as a person's chat and as a
    /// group's would count them.
    func readTransit() -> [String: TransitCount] {
        transitReads += 1
        var rows: [String: [OCTMessageAbstract]] = [:]
        for message in transitMessages.allObjects() where !message.isInvalidated {
            rows[message.chatUniqueIdentifier, default: []].append(message)
        }
        return rows.mapValues { waiting in
            TransitCount(person: AirListDataSource.transitEntries(waiting, isGroup: false),
                         group: AirListDataSource.transitEntries(waiting.filter { $0.groupPendingSend }, isGroup: true))
        }
    }

    /// KHANDAQ (task 48): the unread count of `chat` as its row shows it (ChatListContent.unreadCount), the one kept
    /// while the chat did not change (AirUnreadCounts). A count made while something changed is not kept: the next
    /// build makes it again.
    func unreadCount(of chat: OCTChat) -> Int {
        let stamp = AirUnreadCounts.Stamp(of: chat)
        if let kept = unreadCounts.kept(chat.uniqueIdentifier, stamp: stamp) {
            return kept
        }
        let era = unreadCounts.era
        let count = ChatListContent.unreadCount(for: chat, submanagerGroups: submanagerGroups,
                                                submanagerObjects: submanagerObjects)
        unreadCounts.keep(count, of: chat.uniqueIdentifier, stamp: stamp, isGroup: chat.isGroup, madeIn: era)
        return count
    }

    /// The contacts by key, each with a name of their own as the list shows it: one whose name is another's, or looks
    /// like it, with the end of their key (docs/NAMES.md §5.5).
    private func contactNames() -> [String: String] {
        var names: [String: String] = [:]
        for index in 0..<friends.count {
            let friend = friends[index]
            let name = friend.cleanName
            if !name.isEmpty {
                names[friend.publicKey] = name
            }
        }
        return NameDisplay.disambiguated(names)
    }

    func directEntry(for chat: OCTChat,
                     friend: OCTFriend?,
                     names: [String: String],
                     transitCount: Int,
                     isFavorite: Bool,
                     now: TimeInterval,
                     linkSettling: Bool,
                     ownNode: AirNetworkState) -> AirEntry {
        let reach: AirReach
        let title: String
        if let friend = friend {
            reach = AirReach.friend(connection: friend.connectionStatus,
                                    lastSeenOnlineInterval: friend.lastSeenOnlineInterval,
                                    now: now,
                                    selfLinkSettling: linkSettling,
                                    askedAt: AirLocalStore.shared.askedAt(publicKey: friend.publicKey),
                                    approximate: OnlineSeenNow.contact(friend),
                                    checkingAfterReturn: ReturnCheck.shared.friendChecking(friend.friendNumber))
                .known(ownNode: ownNode)
            title = names[friend.publicKey] ?? friend.displayName
        }
        else {
            // The contact was removed and only the conversation is left: nobody to reach.
            reach = .away(secondsAgo: .greatestFiniteMagnitude)
            title = String(localized: "contact_deleted")
        }

        let line = previewLine(for: chat, friend: friend)
        var preview = line.text
        // KHANDAQ (task 54): a chat with no message to show says "no messages yet" (ChatListContent), a request still
        // waiting for an answer that it was sent.
        if line.style == .hint && reach == .pending {
            preview = String(localized: "air_hint_request_sent")
        }
        // KHANDAQ (inbox #285, docs/CHATLIST-LINE.md rule 8): the mark of the message the line shows, as for a group.
        let shown = ChatListContent.shownLastMessage(in: chat)

        return AirEntry(id: chat.uniqueIdentifier,
                        kind: .direct,
                        title: title,
                        reach: reach,
                        preview: preview,
                        previewStyle: line.style,
                        lastDelivery: delivery(of: shown, isGroup: false, personOnline: reach.isLive, seenBy: friend),
                        timeText: timeText(for: chat),
                        activity: chat.lastActivityDateInterval,
                        transitCount: reach.messagesInTransit(undelivered: transitCount),
                        unreadCount: unreadCount(of: chat),
                        isFavorite: isFavorite,
                        avatarData: friend?.avatarData,
                        tone: AirTone.index(for: friend?.publicKey ?? chat.uniqueIdentifier),
                        isMuted: ChatNotifications.isMuted(chat),
                        previewGlyph: line.glyph,
                        previewKind: line.kind)
    }

    func groupEntry(for chat: OCTChat, ownNode: AirNetworkState, transitCount: Int, isFavorite: Bool) -> AirEntry {
        // KHANDAQ (GRP-11, docs/MEMBERS.md v2): as the header counts them, an automated test client left out.
        let online = AirGroupMembers.onlineNow(chat: chat, submanagerGroups: submanagerGroups)
        let line = previewLine(for: chat, friend: nil)
        let (preview, style) = (line.text, line.style)
        let last = ChatListContent.shownLastMessage(in: chat)
        let shownAsMessage = style == .message && !preview.isEmpty
        let member = ChatListContent.previewAuthor(of: last, shownAsMessage: shownAsMessage) {
            submanagerGroups.isGroupMessageAttributable($0, in: chat)
        }
        // KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rule 48): a message of a topic as "Topic › Author".
        let author = shownAsMessage
            ? ForumTopicScreens.previewAuthor(of: last, author: member, in: chat, groups: submanagerGroups)
            : member
        return AirEntry(id: chat.uniqueIdentifier,
                        kind: .group,
                        title: ChatListContent.groupTitle(for: chat),
                        reach: AirReach.group(online: max(0, online)).known(ownNode: ownNode),
                        preview: preview,
                        previewStyle: style,
                        lastDelivery: delivery(of: last, isGroup: true, personOnline: false),
                        timeText: timeText(for: chat),
                        activity: chat.lastActivityDateInterval,
                        transitCount: transitCount,
                        unreadCount: unreadCount(of: chat),
                        isFavorite: isFavorite,
                        // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): the group's photo over its initials; Khandaq
                        // Community keeps its logo.
                        avatarData: KhandaqCommunity.isCommunity(chat) ? nil : chat.groupPhotoData,
                        tone: AirTone.index(for: chat.uniqueIdentifier),
                        isPinned: KhandaqCommunity.isCommunity(chat),
                        isMuted: ChatNotifications.isMuted(chat),
                        previewAuthor: author,
                        previewGlyph: line.glyph,
                        previewKind: line.kind)
    }

    func savedEntry(for chat: OCTChat, isFavorite: Bool) -> AirEntry {
        let line = previewLine(for: chat, friend: nil)
        var preview = line.text
        // KHANDAQ (task 54): with nothing saved, Saved Messages keeps its own words, in place of "no messages yet".
        if line.style == .hint {
            preview = String(localized: "air_hint_saved")
        }
        return AirEntry(id: chat.uniqueIdentifier,
                        kind: .saved,
                        title: String(localized: "saved_messages_title"),
                        reach: .local,
                        preview: preview,
                        previewStyle: line.style,
                        lastDelivery: nil,
                        timeText: timeText(for: chat),
                        activity: chat.lastActivityDateInterval,
                        transitCount: 0,
                        unreadCount: 0,
                        isFavorite: isFavorite,
                        avatarData: nil,
                        tone: 0,
                        previewGlyph: line.glyph,
                        previewKind: line.kind)
    }

    /// The line under the name of `chat`: its words on one line, its style, and KHANDAQ (inbox #256,
    /// docs/CHATLIST-LINE.md rules 9 and 12) the glyph it opens with and what its message is when it says the words of
    /// a caption (ChatListMedia).
    func previewLine(for chat: OCTChat, friend: OCTFriend?)
        -> (text: String, style: AirEntry.PreviewStyle, glyph: ChatListMedia.Glyph?, kind: String?) {
        let preview = ChatListContent.preview(in: chat, friend: friend, groups: submanagerGroups)
        let text = preview.text.replacingOccurrences(of: "\n", with: " ")
        let style: AirEntry.PreviewStyle
        switch preview.kind {
            case .message:
                style = .message
            case .draft:
                style = .draft
            case .typing:
                style = .typing
            case .hint:
                style = .hint
        }
        return (text, style, preview.glyph, preview.spokenKind)
    }

    func timeText(for chat: OCTChat) -> String {
        guard let date = AirListDataSource.shownDate(of: chat) else {
            return ""
        }
        return ChatListContent.timeText(for: date, timeFormatter: timeFormatter, dateFormatter: dateFormatter)
    }

    /// The mark in front of our own last message: on its way, sent, delivered, seen. The same rules as the
    /// marks in the conversation; `personOnline` matters only for a 1:1 text, and `friend`, whose read
    /// receipts say what they have seen, only for a 1:1 message (groups have no seen).
    func delivery(of message: OCTMessageAbstract?, isGroup: Bool, personOnline: Bool, seenBy friend: OCTFriend? = nil) -> AirDelivery? {
        guard let message = message, message.isOutgoing() else {
            return nil
        }

        if isGroup {
            return AirListDataSource.groupDelivery(of: message)
        }

        // KHANDAQ (0.2.57): the person's read receipt reached past it.
        let seen = friend.map { !$0.isInvalidated && $0.hasSeenOutgoingMessage(message) } ?? false

        if let text = message.messageText {
            return AirDelivery.ofOutgoingText(isDelivered: text.isDelivered, messageId: text.messageId, personOnline: personOnline, seen: seen)
        }
        if let file = message.messageFile {
            switch file.fileType {
                case .waitingConfirmation where file.internalFileNumber == Int32(bitPattern: kOCTToxFileNumberFailure):
                    return .transit
                case .ready:
                    // Only a file that has gone all the way turns seen, as in the conversation.
                    return seen ? .seen : .delivered
                case .canceled:
                    return nil
                default:
                    return .sent
            }
        }
        return nil
    }

    /// KHANDAQ (task 48): looks for the messages `trimmed` finds once its typing rests, off the main thread.
    func lookForMessages(matching trimmed: String) {
        let look = SearchLook()
        searching = look
        GlobalChatSearch.lookUnderWay = look
        DispatchQueue.main.asyncAfter(deadline: .now() + ChatSearchStepper.typingRest) { [weak self] in
            guard let self = self, self.searching === look, !look.isCancelled, self.managersAreThere,
                  let request = GlobalChatSearch.request(trimmed, submanagerObjects: self.submanagerObjects) else {
                GlobalChatSearch.ended(look)
                return
            }
            let begins = self.searchBegins
            GlobalChatSearch.queue.async { [weak self] in
                begins?(trimmed, Thread.isMainThread)
                let rows = GlobalChatSearch.messageRows(request, isCancelled: { look.isCancelled })
                DispatchQueue.main.async {
                    GlobalChatSearch.ended(look)
                    self?.found(rows, by: look)
                }
            }
        }
    }

    /// What a look found, back on the main thread: shown unless a newer query, one that looks for nothing or the
    /// profile's close cancelled the look.
    func found(_ rows: [GlobalChatSearch.MessageRow]?, by look: SearchLook) {
        guard searching === look, !look.isCancelled, let rows = rows, managersAreThere else {
            return
        }
        searching = nil
        messageHits = airHits(of: GlobalChatSearch.messageHits(of: rows, submanagerObjects: submanagerObjects,
                                                               submanagerGroups: submanagerGroups))
        rebuild(animated: false)
    }

    /// The rows of the list for the messages found, each with an id of its own.
    func airHits(of found: [GlobalChatSearch.MessageHit]) -> [AirMessageHit] {
        var seen = Set<String>()
        var hits: [AirMessageHit] = []
        for (index, hit) in found.enumerated() {
            var id = hit.messageId.isEmpty ? "\(hit.chat.uniqueIdentifier ?? "")#\(index)" : hit.messageId
            if seen.contains(id) {
                id += "#\(index)"
            }
            seen.insert(id)
            hits.append(AirMessageHit(id: id,
                                      chatId: hit.chat.uniqueIdentifier,
                                      title: hit.title,
                                      snippet: hit.snippet,
                                      timeText: ChatListContent.timeText(for: hit.date, timeFormatter: timeFormatter, dateFormatter: dateFormatter),
                                      author: hit.author))
        }
        return hits
    }
}

// MARK: - The mark of our own message of a group

extension AirListDataSource {
    /// The mark of our own `message` of a group, as the row of the group shows it; a row of the list of its topics shows
    /// the last message of its place so (GRP-16 stage 3).
    static func groupDelivery(of message: OCTMessageAbstract,
                              captionFieldsOn: Bool = LargeFileRules.groupCaptionFieldsSend) -> AirDelivery? {
        if message.groupPendingSend {
            return .transit
        }
        if message.messageText != nil {
            // KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, Not sent): a row of a caption of ours that did not go
            // with its file shows no mark here while the switch of the fields is on, as on Android.
            if captionFieldsOn, BeginCaptionRows.didNotGo(message) {
                return nil
            }
            return AirGroupTranscript.status(ofOwnText: message) == .delivered ? .delivered : .sent
        }
        if let file = message.messageFile {
            return file.isDelivered || file.groupSyncConfirmations > 0 ? .delivered : .sent
        }
        return nil
    }
}

// MARK: - Applying

private extension AirListDataSource {
    func apply(_ next: AirSnapshot, animated: Bool) {
        // KHANDAQ (accessibility I-56): once the rows are in place, however they came.
        defer {
            sayAccepted()
        }
        let previous = snapshot
        // KHANDAQ (wave 1, 30.11.2026): only the update that follows a pin moves its row with the layout motion.
        let movesPinnedRow = self.movesPinnedRow
        self.movesPinnedRow = false
        let wasLoaded = hasLoaded
        hasLoaded = true

        guard wasLoaded, animated, tableView.window != nil, !tableView.isEditing else {
            snapshot = next
            tableView.reloadData()
            delegate?.airListDidUpdate(self)
            return
        }

        // KHANDAQ (PRS-03, the owner's task 36): every row where it stood, as after a change of presence: the rows in
        // view take what is new in place, with Reduce Motion too. Nothing reloads, nothing moves, no row changes its
        // height.
        if AirListDiff.sameRows(previous, next) {
            snapshot = next
            refreshVisibleContent()
            delegate?.airListDidUpdate(self)
            return
        }

        if UIAccessibilityIsReduceMotionEnabled() {
            snapshot = next
            UIView.transition(with: tableView,
                              duration: KQMotion.duration(KQMotion.state),
                              options: [.transitionCrossDissolve, .allowUserInteraction],
                              animations: { self.tableView.reloadData() },
                              completion: nil)
            delegate?.airListDidUpdate(self)
            return
        }

        guard let changes = AirListDiff.changes(from: previous, to: next) else {
            snapshot = next
            tableView.reloadData()
            delegate?.airListDidUpdate(self)
            return
        }

        snapshot = next
        if !changes.isEmpty {
            let updates = {
                self.tableView.performBatchUpdates({
                    self.tableView.deleteSections(changes.deletedSections, with: .fade)
                    self.tableView.insertSections(changes.insertedSections, with: .fade)
                    self.tableView.deleteRows(at: changes.deletedRows, with: .fade)
                    self.tableView.insertRows(at: changes.insertedRows, with: .fade)
                    for move in changes.movedRows {
                        self.tableView.moveRow(at: move.from, to: move.to)
                    }
                }, completion: nil)
            }
            if movesPinnedRow {
                // KHANDAQ (wave 1, 30.11.2026): the row pinned or unpinned moves to its place in the layout time of
                // the tokens (with Reduce Motion the list crossfades above instead, without a move).
                UIView.animate(withDuration: KQMotion.layout,
                               delay: 0,
                               options: [.curveEaseInOut, .allowUserInteraction, .beginFromCurrentState],
                               animations: updates,
                               completion: nil)
            }
            else {
                updates()
            }
        }
        refreshVisibleContent()
        delegate?.airListDidUpdate(self)
    }

    /// KHANDAQ (accessibility I-56, 23.12.2026; docs/SPOKEN.md sections 4 and 5): a card answered by Accept, once the
    /// list shows it gone: a screen reader's focus, where it stood in the card, on what the list reads in its place
    /// (firstElement(atStop:)), then "Request accepted" as a toast, queued after what the screen reader says of it. The
    /// card went with nothing said before, and the focus with it. A focus that stood elsewhere stays, and the toast
    /// speaks as Decline's does; off the screen nothing is said.
    func sayAccepted() {
        guard let answer = accepted,
              !snapshot.sections.contains(where: { $0.items.contains { $0.id == answer.row } }) else {
            return
        }
        accepted = nil
        guard tableView.window != nil else {
            return
        }
        let moved = answer.place.map { focus(atStop: $0) } ?? false
        AirToast.show(String(localized: "air_nc_accepted_title"), in: tableView.superview ?? tableView, queued: moved)
    }

    /// KHANDAQ (accessibility I-56 and I-64): a screen reader's focus, by a layout change, on what the list reads at
    /// the stop `place` (firstElement(atStop:)) once the table is laid out; whether it moved.
    @discardableResult
    func focus(atStop place: Int) -> Bool {
        tableView.layoutIfNeeded()
        guard let element = firstElement(atStop: place) else {
            return false
        }
        AirListDataSource.post(UIAccessibilityLayoutChangedNotification, element)
        return true
    }

    /// KHANDAQ (accessibility I-64): a screen reader's focus on the row of the item `id` where the list shows it, read
    /// as the list reads it (focus(atStop:)).
    func focus(onRow id: String) {
        guard tableView.window != nil else {
            return
        }
        for (place, stop) in snapshot.stops.enumerated() {
            if case .row(let indexPath) = stop, snapshot.item(at: indexPath)?.id == id {
                focus(atStop: place)
                return
            }
        }
    }

    /// KHANDAQ (accessibility I-56): what a screen reader comes to first at the stop `place` of the list, or at the
    /// next stop shown, else at the last one shown before it, as Android's list gives TalkBack's focus
    /// (AirFocusKeep.readAt): a section's heading, or the first element of a row, the row itself where it reads as one.
    func firstElement(atStop place: Int) -> NSObject? {
        let stops = snapshot.stops
        guard !stops.isEmpty else {
            return nil
        }
        let after = place < stops.count ? Array(stops[place...]) : []
        let before = stops[..<min(place, stops.count)].reversed()
        for stop in after + before {
            if let view = shownView(of: stop), let element = AirListDataSource.firstElement(in: view) {
                return element
            }
        }
        return nil
    }

    /// The heading or the row of `stop`, where the table shows it.
    func shownView(of stop: AirListStop) -> UIView? {
        switch stop {
            case .heading(let section):
                return tableView.headerView(forSection: section)
            case .row(let indexPath):
                return tableView.cellForRow(at: indexPath)
        }
    }

    /// Where a screen reader's focus stands in the row of the item `id`: its place among the list's stops; nil when it
    /// stands elsewhere or there is none (a finger's tap, no screen reader).
    func spokenPlace(of id: String) -> Int? {
        for (place, stop) in snapshot.stops.enumerated() {
            guard case .row(let indexPath) = stop, snapshot.item(at: indexPath)?.id == id else {
                continue
            }
            guard let cell = tableView.cellForRow(at: indexPath) else {
                return nil
            }
            return AirListDataSource.spokenIn(cell) ? place : nil
        }
        return nil
    }

    /// Whether a screen reader's focus stands on `view` or on a view in it.
    static func spokenIn(_ view: UIView) -> Bool {
        return isFocused(view) || view.subviews.contains { spokenIn($0) }
    }

    /// Rows that kept or changed their place still show the newest text, marks and counts.
    func refreshVisibleContent() {
        for indexPath in tableView.indexPathsForVisibleRows ?? [] {
            guard let cell = tableView.cellForRow(at: indexPath), let item = snapshot.item(at: indexPath) else {
                continue
            }
            configure(cell, with: item)
        }
        for (index, section) in snapshot.sections.enumerated() where section.kind.hasHeading {
            if let header = tableView.headerView(forSection: index) as? AirSectionHeaderView {
                header.configure(kind: section.kind, title: AirListDataSource.title(of: section.kind), count: section.items.count, animated: true)
            }
        }
    }

    func hideRowsForReveal() {
        guard !UIAccessibilityIsReduceMotionEnabled(), snapshot.itemCount > 0 else {
            return
        }
        tableView.layoutIfNeeded()
        for cell in tableView.visibleCells {
            cell.alpha = 0
            cell.transform = CGAffineTransform(translationX: 0, y: KQSpace.x8)
        }
    }

    /// Only the first time the list appears: rows come in one after another, then never again.
    func revealRows() {
        let cells = tableView.visibleCells.sorted { $0.frame.minY < $1.frame.minY }
        guard !UIAccessibilityIsReduceMotionEnabled() else {
            cells.forEach { $0.alpha = 1; $0.transform = .identity }
            return
        }
        for (index, cell) in cells.enumerated() {
            let animator = UIViewPropertyAnimator(duration: KQMotion.state, timingParameters: KQMotion.easeOut)
            animator.addAnimations {
                cell.alpha = 1
                cell.transform = .identity
            }
            // Past the sixth row everything arrives together, so a long list does not trickle in.
            animator.startAnimation(afterDelay: Double(min(index, 5)) * KQMotion.stagger)
        }
    }

    func configure(_ cell: UITableViewCell, with item: AirItem) {
        switch item {
            case .request(let request):
                guard let cell = cell as? AirRequestCell else {
                    return
                }
                cell.configure(with: request)
                cell.onAccept = { [weak self] in
                    self?.accept(request)
                }
                cell.onDecline = { [weak self] in
                    self?.decline(request)
                }
                cell.onJoinWithPassword = { [weak self] in
                    self?.joinGroupWithPassword(inviteId: request.id)
                }
            case .entry(let entry):
                (cell as? AirRowCell)?.configure(with: entry, photo: photo(for: entry.id, data: entry.avatarData))
            case .message(let hit):
                guard let cell = cell as? AirMessageCell else {
                    return
                }
                let tile = tileStyle(forChatId: hit.chatId, title: hit.title)
                cell.configure(with: hit, query: query, tile: tile.style, photo: tile.photo)
        }
    }

    func tileStyle(forChatId chatId: String, title: String) -> (style: AirTileView.Style, photo: UIImage?) {
        guard let chat = liveChat(chatId) else {
            return (.person(initials: AirInitials.from(title), tone: AirTone.index(for: chatId)), nil)
        }
        let style = ChatListContent.tileStyle(for: chat, title: title)
        if chat.isSavedMessages {
            return (style, nil)
        }
        if chat.isGroup {
            // KHANDAQ (GRP-25, rule 34): a found message of a group stands under the group's photo.
            return (style, AirGroupPhoto.image(of: chat))
        }
        let friend = chat.friends.lastObject() as? OCTFriend
        return (style, photo(for: chat.uniqueIdentifier, data: friend?.avatarData))
    }

    /// Decoded photos, kept while the bytes stay the same.
    func photo(for id: String, data: Data?) -> UIImage? {
        guard let data = data else {
            photos[id] = nil
            return nil
        }
        if let cached = photos[id], cached.data == data {
            return cached.image
        }
        guard let image = UIImage(data: data) else {
            photos[id] = nil
            return nil
        }
        photos[id] = (data, image)
        return image
    }

    static func title(of kind: AirSectionKind) -> String {
        switch kind {
            case .requests:
                return String(localized: "air_request_tag")
            case .pinned:
                // No heading: the rows say what they are, with their pins.
                return ""
            case .live:
                return String(localized: "air_section_live")
            case .chats:
                return String(localized: "chats_title")
            case .saved:
                return String(localized: "air_section_saved")
            case .messages:
                return String(localized: "air_section_messages")
        }
    }
}

// MARK: - Actions

private extension AirListDataSource {
    func accept(_ card: AirRequest) {
        if case .group = card.kind {
            joinGroup(inviteId: card.id)
            return
        }
        guard let request = liveRequest(card.id) else {
            return
        }
        // KHANDAQ (accessibility I-56, 23.12.2026): a screen reader's focus in the card, where it stands, before the
        // card goes; kept before the request goes, so that any build of the list without it answers.
        accepted = (AirItem.request(card).id, spokenPlace(of: AirItem.request(card).id))
        do {
            try submanagerFriends.approveKeepingItsTime(request)
        }
        catch let error as NSError {
            accepted = nil
            handleErrorWithType(.toxAddFriend, error: error)
        }
    }

    /// KHANDAQ (GRP-10, section 4, rule 9.1): the field, then the invitation taken with what was typed.
    func joinGroupWithPassword(inviteId: String) {
        guard AirGroupInvites.shared.item(id: inviteId) != nil else {
            return
        }
        let alert = AirGroupPasswordPrompt.make(kind: .invitation) { [weak self] typed in
            self?.joinGroup(inviteId: inviteId, typedPassword: typed)
        }
        delegate?.airList(self, present: alert)
    }

    /// toxcore joins through the contact who sent the invitation: it fails while they are offline,
    /// and then the card stays for another try. KHANDAQ (GRP-10, rule 8): with what was typed, else the password
    /// objcTox keeps for the group, else none.
    func joinGroup(inviteId: String, typedPassword: String? = nil) {
        guard let invite = AirGroupInvites.shared.item(id: inviteId) else {
            return
        }
        guard let inviter = liveFriend(invite.inviterKey) else {
            AirGroupInvites.shared.remove(id: inviteId)
            return
        }
        do {
            let chat = try submanagerGroups.joinGroupInvite(fromFriendNumber: inviter.friendNumber,
                                                            invite: invite.data,
                                                            groupName: invite.groupName.isEmpty ? nil : invite.groupName,
                                                            typedPassword: typedPassword)
            AirGroupInvites.shared.remove(id: inviteId)
            DispatchQueue.main.async { [weak self] in
                guard let self = self, !chat.isInvalidated else {
                    return
                }
                self.delegate?.airList(self, didSelectChat: chat)
            }
        }
        catch let error as NSError {
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 40): a group that banned us here says so by a toast, as
            // Android's card does, and the card stays; any other refusal as before.
            if let line = AirGroupJoinError.invitationBanned(error) {
                AirToast.show(line, in: tableView.superview ?? tableView)
            }
            else {
                handleErrorWithType(.acceptGroupInvite, error: error)
            }
        }
    }

    /// No question first (E12): the card leaves at once and a toast offers "Undo" for five seconds.
    /// The request or invitation is removed only when the toast goes without it. KHANDAQ (accessibility I-64,
    /// 23.12.2026; docs/SPOKEN.md sections 4 and 5): a screen reader's focus, where it stood in the card, goes to what
    /// the list reads in the card's place once the list is built without it, and the toast's words wait for what is
    /// said there, as Accept's answer (I-56); Undo taken with the focus on it gives the focus to the card back. The
    /// focus went with the card, and with the toast at Undo.
    func decline(_ card: AirRequest) {
        let isInvite: Bool
        if case .group = card.kind {
            isInvite = true
        }
        else {
            isInvite = false
            guard liveRequest(card.id) != nil else {
                return
            }
        }
        let id = card.id
        let row = AirItem.request(card).id
        // Where a screen reader's focus stands in the card, before the card goes.
        let place = spokenPlace(of: row)
        declining.insert(id)
        rebuild(animated: true, force: true)
        var moved = false
        if let place = place, tableView.window != nil,
           !snapshot.sections.contains(where: { $0.items.contains { $0.id == row } }) {
            moved = focus(atStop: place)
        }
        let host: UIView = tableView.superview ?? tableView
        weak var shown: AirToast?
        shown = AirToast.show(String(localized: isInvite ? "air_invite_declined" : "air_request_declined"),
                              actionTitle: String(localized: "air_undo"),
                              seconds: 5,
                              in: host,
                              action: { [weak self] in
                                  guard let self = self else {
                                      return
                                  }
                                  // Where the focus stood as Undo was taken, before the card is back.
                                  let spoken = shown.map { AirListDataSource.spokenIn($0) } ?? false
                                  self.declining.remove(id)
                                  self.rebuild(animated: true, force: true)
                                  if spoken {
                                      self.focus(onRow: row)
                                  }
                              },
                              expired: { [weak self] in
                                  self?.finishDecline(id: id, isInvite: isInvite)
                              },
                              queued: moved)
    }

    func finishDecline(id: String, isInvite: Bool) {
        declining.remove(id)
        if isInvite {
            AirGroupInvites.shared.remove(id: id)
        }
        else if let request = liveRequest(id) {
            submanagerFriends.remove(request)
        }
        setNeedsRebuild()
    }

    func open(_ entry: AirEntry) {
        if let chat = liveChat(entry.id) {
            // KHANDAQ (task 19 B, docs/DESIGN-chatlist-badges.md §4, D1): nothing unread: the first unread mention, else
            // the first message with a new reaction, comes to the middle and takes the light, as a found message does.
            // KHANDAQ (GRP-16 stage 3, rule 42): not for a group that opens on the list of its topics, where no message
            // is gone to.
            let opensOnList = chat.isGroup && ForumTopicScreens.openingPlace(of: chat, groups: submanagerGroups) == nil
            if !opensOnList {
                ChatBadgeRows.pendOpen(of: entry, chatId: chat.uniqueIdentifier)
            }
            delegate?.airList(self, didSelectChat: chat)
        }
        else if entry.kind == .contact,
                let friend = liveFriend(entry.id),
                let chat = submanagerChats.getOrCreateChat(with: friend) {
            delegate?.airList(self, didSelectChat: chat)
        }
    }

    func open(_ hit: AirMessageHit) {
        let chat = liveChat(hit.chatId)
            ?? submanagerObjects.object(withUniqueIdentifier: hit.chatId, for: .chat) as? OCTChat
        guard let found = chat, !found.isInvalidated else {
            return
        }
        if !hit.id.contains("#") {
            // KHANDAQ (#64): jump to the matched message once the chat opens.
            GlobalSearchScrollTarget.pending = (found.uniqueIdentifier, hit.id)
        }
        delegate?.airList(self, didSelectChat: found)
    }

    func friend(of entry: AirEntry) -> OCTFriend? {
        if entry.kind == .contact {
            return liveFriend(entry.id)
        }
        guard entry.kind == .direct, let chat = liveChat(entry.id) else {
            return nil
        }
        return chat.friends.lastObject() as? OCTFriend
    }

    func toggleFavorite(_ chat: OCTChat) {
        guard !chat.isInvalidated else {
            return
        }
        ChatFavoritesStore.toggle(chat: chat)
        setNeedsRebuild()
    }

    /// KHANDAQ (wave 1, 30.11.2026): Pin or Unpin from the row's menu or swipe. The row moves to its new place; a
    /// chat over the limit is not pinned, and a toast says why.
    func togglePin(_ chat: OCTChat) {
        guard !chat.isInvalidated, ChatPinsStore.canToggle(chat: chat) else {
            return
        }
        let liveChatKeys = Set(chatsById.values.filter { !$0.isInvalidated }.map { ChatFavoritesStore.favoriteKey(for: $0) })
        guard ChatPinsStore.toggle(chat: chat, liveChatKeys: liveChatKeys) != .limitReached else {
            AirToast.show(ChatPinsStore.limitText, in: tableView.superview ?? tableView)
            return
        }
        movesPinnedRow = true
        setNeedsRebuild()
    }

    /// The title and the icon of Pin or Unpin for a row.
    static func pinAction(pinned: Bool) -> (title: String, icon: UIImage?) {
        return (String(localized: pinned ? "air_pin_remove" : "chat_pin_action"), AirIcon.image("pin"))
    }

    /// `source`: the row, which the question points at on an iPad (task 23).
    func confirmDeleteChat(_ chat: OCTChat, from source: UIView? = nil) {
        guard let question = ChatRowMenu.deleteQuestion(for: chat, submanagerChats: submanagerChats,
                                                        submanagerGroups: submanagerGroups, source: source) else {
            return
        }
        delegate?.airList(self, present: question)
    }

    /// The contact goes, and with them the conversation (as on the old contacts screen).
    /// `source`: the row, which the question points at on an iPad (task 23).
    func confirmRemoveContact(_ friend: OCTFriend, from source: UIView? = nil) {
        guard let question = ChatRowMenu.removeContactQuestion(for: friend, submanagerChats: submanagerChats,
                                                               submanagerFriends: submanagerFriends, source: source) else {
            return
        }
        delegate?.airList(self, present: question)
    }
}

// MARK: - The menu of a row

/// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5): the menu of a row of the chat list, as each kind of row has it:
/// Pin, Mute notifications, Add to favorites, Wallpaper, Info, Select, Invite to group or Copy Group ID, Rename, then
/// Leave the group, Delete and Remove contact. Pure, so the tests read the cases of tools/message-menu against it.
enum ChatRowMenuItem: String {
    case pin
    case unpin
    case mute
    case favorite
    case unfavorite
    case wallpaper
    case info
    case select
    case inviteToGroup
    case copyGroupId
    case rename
    case leaveGroup
    case delete
    case removeContact

    /// Leave the group, Delete and Remove contact stand last, after a line, in the danger colour.
    var isDestructive: Bool {
        return self == .leaveGroup || self == .delete || self == .removeContact
    }
}

/// What the menu of a row knows of it.
struct ChatRowMenuFacts: Equatable {
    enum Kind: String {
        case person
        /// A contact with no conversation yet.
        case contact
        case group
        case community
        case saved
    }

    var kind: Kind
    var pinned = false
    var favorite = false
    /// We are a member of the group (a group left with its history stays listed, docs/GROUP-SETTINGS.md section 8).
    var joined = true
    /// Our role may change the group's name.
    var renames = false
    /// The group shares its key: it is not by invitation only.
    var sharesKey = false

    init(kind: Kind) {
        self.kind = kind
    }
}

enum ChatRowMenu {
    static func items(for facts: ChatRowMenuFacts) -> [ChatRowMenuItem] {
        let kind = facts.kind
        if kind == .contact {
            return [.inviteToGroup, .rename, .removeContact]
        }
        var items: [ChatRowMenuItem] = []
        // Khandaq Community is pinned by the product: no Pin, no Unpin.
        if kind != .community {
            items.append(facts.pinned ? .unpin : .pin)
        }
        if kind == .saved {
            return items + [.select, .delete]
        }
        let present = kind == .person || facts.joined
        if present {
            items.append(.mute)
        }
        items.append(facts.favorite ? .unfavorite : .favorite)
        if present {
            items.append(.wallpaper)
        }
        items += [.info, .select]
        if kind == .person {
            items.append(.inviteToGroup)
        }
        if (kind == .group || kind == .community) && present && facts.sharesKey {
            items.append(.copyGroupId)
        }
        if kind == .person || (kind == .group && present && facts.renames) {
            items.append(.rename)
        }
        if (kind == .group || kind == .community) && present {
            items.append(.leaveGroup)
        }
        items.append(.delete)
        if kind == .person {
            items.append(.removeContact)
        }
        return items
    }
}

/// KHANDAQ (X-1): what a list of chats gives the menu of its rows (ChatRowMenu.menu): the list of the iPhone
/// (AirListDataSource) and the one of the iPad (ChatListTableManager). KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4):
/// and the Contacts page (AirContactsPage), whose people have the menu of their rows in the chat list.
protocol ChatRowMenuHost: AnyObject {
    var rowMenuTheme: Theme { get }
    var rowMenuGroups: OCTSubmanagerGroups? { get }
    var rowMenuObjects: OCTSubmanagerObjects? { get }
    /// The list: the screen of a wallpaper is pushed over its screen, a toast stands in the view that holds it.
    var rowMenuView: UIView { get }
    /// Whether the list can start choosing several chats (Select, CNT-07).
    var rowMenuSelects: Bool { get }
    /// Whether the list can remove a contact.
    var rowMenuRemovesContacts: Bool { get }
    func rowMenuPresent(_ controller: UIViewController)
    func rowMenuTogglePin(_ chat: OCTChat)
    func rowMenuToggleFavorite(_ chat: OCTChat)
    /// Info: a group's dossier, or a person's chat with its dossier open.
    func rowMenuShowInfo(_ chat: OCTChat)
    func rowMenuSelect(entryId: String)
    /// To new group: New group with the contact chosen on it.
    func rowMenuNewGroup(with friend: OCTFriend)
    func rowMenuDelete(_ chat: OCTChat, from source: UIView?)
    func rowMenuRemoveContact(_ friend: OCTFriend, from source: UIView?)
}

extension ChatRowMenu {
    /// What the menu of the row of `chat` (nil for a contact with no conversation) knows of it.
    static func facts(for chat: OCTChat?, pinned: Bool, favorite: Bool, groups: OCTSubmanagerGroups?) -> ChatRowMenuFacts {
        guard let chat = chat else {
            return ChatRowMenuFacts(kind: .contact)
        }
        var facts: ChatRowMenuFacts
        if chat.isSavedMessages {
            facts = ChatRowMenuFacts(kind: .saved)
        }
        else if chat.isGroup {
            let community = KhandaqCommunity.isCommunity(chat)
            facts = ChatRowMenuFacts(kind: community ? .community : .group)
            // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8): a group left with its history stays listed; its row offers
            // neither Mute, Wallpaper, Copy Group ID, Rename nor Leave, only what still is there.
            facts.joined = !(groups?.isGroupLeft(for: chat) ?? false)
            if let groups = groups {
                facts.renames = chat.groupNumber >= 0 && !community && groups.canEditGroupTopic(in: chat)
                var error: NSError?
                facts.sharesKey = !(chat.groupChatIdHex ?? "").isEmpty
                    && AirGroupPrivacy(state: groups.groupPrivacyState(for: chat, error: &error)) == .openById
            }
        }
        else {
            facts = ChatRowMenuFacts(kind: .person)
        }
        facts.pinned = pinned
        facts.favorite = favorite
        return facts
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5): the menu of a row, in the order of `items(for:)`; an item the list
    /// or the chat has nothing for (a mute or a wallpaper it cannot take, Select on a list that chooses none) is left
    /// out. What cannot be undone stands last, after a line: Leave the group, Delete, then Remove contact.
    static func menu(for facts: ChatRowMenuFacts, entryId: String, chat: OCTChat?, friend: OCTFriend?,
                     host: ChatRowMenuHost, source: @escaping () -> UIView?) -> UIMenu {
        var children: [UIMenuElement] = []
        var destructive: [UIMenuElement] = []
        for item in items(for: facts) {
            guard let element = element(item, entryId: entryId, chat: chat, friend: friend, host: host, source: source) else {
                continue
            }
            if item.isDestructive {
                destructive.append(element)
            }
            else {
                children.append(element)
            }
        }
        guard !destructive.isEmpty else {
            return UIMenu(children: children)
        }
        return UIMenu(children: children + [UIMenu(title: "", options: .displayInline, children: destructive)])
    }

    private static func element(_ item: ChatRowMenuItem, entryId: String, chat: OCTChat?, friend: OCTFriend?,
                                host: ChatRowMenuHost, source: @escaping () -> UIView?) -> UIMenuElement? {
        switch item {
            case .pin, .unpin:
                guard let chat = chat, ChatPinsStore.canToggle(chat: chat) else {
                    return nil
                }
                let look = AirListDataSource.pinAction(pinned: item == .unpin)
                return UIAction(title: look.title, image: look.icon) { [weak host] _ in
                    host?.rowMenuTogglePin(chat)
                }
            case .mute:
                // KHANDAQ (mute for a time, 30.11.2026): "Mute notifications" (docs/SOUNDS.md, rule 11).
                guard let chat = chat else {
                    return nil
                }
                return ChatMuteMenu.submenu(for: chat, groups: host.rowMenuGroups, present: { [weak host] controller in
                    host?.rowMenuPresent(controller)
                })
            case .favorite, .unfavorite:
                guard let chat = chat else {
                    return nil
                }
                let title = String(localized: item == .unfavorite ? "chat_filter_remove_favorite" : "chat_filter_add_favorite")
                return UIAction(title: title, image: AirIcon.image("bookmark")) { [weak host] _ in
                    host?.rowMenuToggleFavorite(chat)
                }
            case .wallpaper:
                // KHANDAQ (task 16, stage 3, part 2): a person's or a group's own wallpaper.
                return chat.flatMap { ChatWallpaperMenu.action(for: $0, from: host.rowMenuView) }
            case .info:
                guard let chat = chat else {
                    return nil
                }
                return UIAction(title: String(localized: "group_info_button"), image: AirIcon.image("users")) { [weak host] _ in
                    guard !chat.isInvalidated else {
                        return
                    }
                    host?.rowMenuShowInfo(chat)
                }
            case .select:
                guard host.rowMenuSelects else {
                    return nil
                }
                return UIAction(title: String(localized: "air_menu_select"), image: AirIcon.image("check")) { [weak host] _ in
                    host?.rowMenuSelect(entryId: entryId)
                }
            case .inviteToGroup:
                return friend.map { inviteMenu(for: $0, host: host) }
            case .copyGroupId:
                guard let chat = chat else {
                    return nil
                }
                return UIAction(title: String(localized: "air_menu_copy_group_id"), image: AirIcon.image("copy")) { [weak host] _ in
                    guard let host = host, !chat.isInvalidated, let key = chat.groupChatIdHex, !key.isEmpty else {
                        return
                    }
                    AppPasteboard.current.string = key
                    AirToast.show(String(localized: "air_group_key_copied"), in: host.rowMenuView.superview ?? host.rowMenuView)
                }
            case .rename:
                let image = UIImage(systemName: "pencil")
                if let chat = chat, chat.isGroup {
                    return UIAction(title: String(localized: "air_dossier_rename"), image: image) { [weak host] _ in
                        if let host = host {
                            ChatRowMenu.presentRename(ofGroup: chat, host: host)
                        }
                    }
                }
                guard let friend = friend else {
                    return nil
                }
                return UIAction(title: String(localized: "air_dossier_rename"), image: image) { [weak host] _ in
                    if let host = host {
                        ChatRowMenu.presentRename(of: friend, host: host)
                    }
                }
            case .leaveGroup:
                guard let chat = chat else {
                    return nil
                }
                return UIAction(title: String(localized: "air_group_leave"),
                                image: UIImage(systemName: "rectangle.portrait.and.arrow.right"),
                                attributes: .destructive) { [weak host] _ in
                    if let host = host {
                        ChatRowMenu.confirmLeaveGroup(chat, host: host, from: source())
                    }
                }
            case .delete:
                guard let chat = chat else {
                    return nil
                }
                // KHANDAQ (0.2.65, tester feedback): a sideways swipe on the list changes the folder, which also closes
                // the row's swipe actions it opened, so deleting a chat has a place in this menu too.
                return UIAction(title: String(localized: "alert_delete"), image: AirIcon.image("trash"),
                                attributes: .destructive) { [weak host] _ in
                    host?.rowMenuDelete(chat, from: source())
                }
            case .removeContact:
                guard let friend = friend, host.rowMenuRemovesContacts else {
                    return nil
                }
                return UIAction(title: String(localized: "air_menu_remove_contact"), image: AirIcon.image("trash"),
                                attributes: .destructive) { [weak host] _ in
                    host?.rowMenuRemoveContact(friend, from: source())
                }
        }
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5.1): Invite to group: To new group, then each group, as the desktop
    /// has it; a group the contact is in already is shown and cannot be chosen. The invitation goes as the dossier's
    /// Invite sends it, offline too (AirOutgoingInvites).
    private static func inviteMenu(for friend: OCTFriend, host: ChatRowMenuHost) -> UIMenu {
        var children: [UIMenuElement] = [
            UIAction(title: String(localized: "air_menu_invite_new_group"), image: AirIcon.image("user-plus")) { [weak host] _ in
                guard !friend.isInvalidated else {
                    return
                }
                host?.rowMenuNewGroup(with: friend)
            },
        ]
        var groups: [UIMenuElement] = []
        if let submanagerGroups = host.rowMenuGroups, let objects = host.rowMenuObjects {
            let key = friend.publicKey.uppercased()
            let chats = objects.chats()
            for index in 0..<chats.count {
                let group = chats[index]
                guard !group.isInvalidated, group.isGroup, !group.isSavedMessages else {
                    continue
                }
                let member = AirInviteCandidates.load(for: group, submanagerGroups: submanagerGroups, submanagerObjects: objects)
                    .first { $0.publicKey.uppercased() == key }?.isMember ?? false
                let name = NameDisplay.isolate(ChatListContent.groupTitle(for: group))
                let title = String(localized: "air_menu_invite_to_group_format", name)
                let shown = member ? String(localized: "air_menu_invite_already_member_format", title) : title
                groups.append(UIAction(title: shown, attributes: member ? .disabled : []) { [weak host] _ in
                    if let host = host {
                        ChatRowMenu.invite(friend, to: group, host: host)
                    }
                })
            }
        }
        if !groups.isEmpty {
            children.append(UIMenu(title: "", options: .displayInline, children: groups))
        }
        return UIMenu(title: String(localized: "air_menu_invite_to_group"), image: AirIcon.image("user-plus"),
                      children: children)
    }

    private static func invite(_ friend: OCTFriend, to group: OCTChat, host: ChatRowMenuHost) {
        guard !friend.isInvalidated, !group.isInvalidated, let groups = host.rowMenuGroups else {
            return
        }
        let tally = AirOutgoingInvites.invite([friend], to: group, submanagerGroups: groups)
        if let text = tally.toastText {
            AirToast.show(text, in: host.rowMenuView.superview ?? host.rowMenuView)
        }
    }

    /// KHANDAQ (0.2.60): "Rename" in the menu of a contact's row: users looked for it there, not in the dossier of the
    /// chat. The dossier's own screen, as a sheet: Done, Return or swiping it away keeps what was typed.
    static func presentRename(of friend: OCTFriend, host: ChatRowMenuHost) {
        guard !friend.isInvalidated else {
            return
        }
        weak var navigation: UINavigationController?
        let controller = TextEditController(theme: host.rowMenuTheme, title: String(localized: "nickname"),
                                            defaultValue: friend.cleanName, validatesName: true,
                                            changeTextHandler: { [weak host] newValue in
            guard !friend.isInvalidated else {
                return
            }
            host?.rowMenuObjects?.change(friend, nickname: newValue)
        }, userFinishedEditing: {
            navigation?.dismiss(animated: true, completion: nil)
        })
        let sheet = PortraitNavigationController(rootViewController: controller)
        navigation = sheet
        host.rowMenuPresent(sheet)
    }

    /// Rename of a group's row: the group's name as its settings change it (the topic of NGC), on a sheet.
    static func presentRename(ofGroup chat: OCTChat, host: ChatRowMenuHost) {
        guard !chat.isInvalidated, chat.groupNumber >= 0, let groups = host.rowMenuGroups, groups.canEditGroupTopic(in: chat) else {
            return
        }
        let words = AirGroupTopicWords(chat: chat)
        let topic = (try? groups.groupTopic(for: chat)) ?? chat.groupTopic ?? ""
        let field = AirGroupFieldController(kind: words.fieldKind, value: words.initialValue(topic: topic, chat: chat),
                                            chat: chat, submanagerGroups: groups)
        let sheet = PortraitNavigationController(rootViewController: field)
        field.onSaved = { [weak host, weak sheet] text in
            sheet?.dismiss(animated: true) {
                guard let host = host else {
                    return
                }
                AirToast.show(text, in: host.rowMenuView.superview ?? host.rowMenuView)
            }
        }
        host.rowMenuPresent(sheet)
    }

    /// Leave the group of a row: the question of Leave the group in the dossier, then the group is left and goes from
    /// this device, as there.
    /// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 1): the question of the dossier, Leave and keep the history or
    /// Leave and delete the history; kept, the group stays in the list as one we left.
    static func confirmLeaveGroup(_ chat: OCTChat, host: ChatRowMenuHost, from source: UIView? = nil) {
        guard let groups = host.rowMenuGroups,
              let sheet = AirGroupLeave.sheet(chat, groups: groups, source: source, done: { _ in }) else {
            return
        }
        host.rowMenuPresent(sheet)
    }

    /// Delete of a row: the question, then the conversation goes from this device and the contact stays; a group's is
    /// ChatListContent.groupDeleteQuestion. nil for a chat that went, or whose managers did. KHANDAQ (inbox #242): the
    /// chat list's and the Contacts page's (AirContactsPage), one question.
    /// `source`: the row, which the question points at on an iPad (task 23).
    static func deleteQuestion(for chat: OCTChat, submanagerChats: OCTSubmanagerChats?,
                               submanagerGroups: OCTSubmanagerGroups?, source: UIView?) -> UIViewController? {
        guard !chat.isInvalidated else {
            return nil
        }
        if chat.isGroup {
            guard let groups = submanagerGroups else {
                return nil
            }
            return ChatListContent.groupDeleteQuestion(for: chat, submanagerGroups: groups, source: source)
        }
        // E21: a sheet from below, what happens in one sentence, the verb on the button.
        return AirConfirm.sheet(title: String(localized: "air_delete_chat_title"),
                                message: String(localized: "air_delete_chat_message"),
                                verb: String(localized: "alert_delete"),
                                source: source) { [weak submanagerChats] in
            guard !chat.isInvalidated else {
                return
            }
            // KHANDAQ (a chat's own sound, 30.11.2026): its sound goes with it.
            ChatNotifications.chatWillBeDeleted(chat)
            submanagerChats?.removeAllMessages(in: chat, removeChat: true)
        }
    }

    /// Remove contact of a row: the question, then the contact goes, and with them the conversation (AirContactRemoval).
    /// nil for a contact who went. KHANDAQ (inbox #242): the chat list's and the Contacts page's, one question.
    /// `source`: the row, which the question points at on an iPad (task 23).
    static func removeContactQuestion(for friend: OCTFriend, submanagerChats: OCTSubmanagerChats?,
                                      submanagerFriends: OCTSubmanagerFriends?, source: UIView?) -> UIViewController? {
        guard !friend.isInvalidated else {
            return nil
        }
        // The same words as "Remove" in the dossier (E21).
        let name = friend.displayName
        return AirConfirm.sheet(title: String(localized: "air_dossier_remove_title_format", NameDisplay.isolate(name)),
                                message: String(localized: "air_dossier_remove_message"),
                                verb: String(localized: "alert_delete"),
                                source: source) { [weak submanagerChats, weak submanagerFriends] in
            guard let chats = submanagerChats, let friends = submanagerFriends else {
                return
            }
            AirContactRemoval.remove(friend, submanagerChats: chats, submanagerFriends: friends)
        }
    }

    /// KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4): the conversation with `friend` that is their row in the chat list
    /// (AirListDataSource.makeEntries): their chat, neither a group nor Saved Messages; nil for a contact with no
    /// conversation yet, whose row is a contact's.
    static func personChat(of friend: OCTFriend, in objects: OCTSubmanagerObjects) -> OCTChat? {
        guard !friend.isInvalidated else {
            return nil
        }
        let key = friend.publicKey
        let chats = objects.chats()
        for index in 0..<chats.count {
            let chat = chats[index]
            if !chat.isInvalidated, !chat.isGroup, !chat.isSavedMessages,
               (chat.friends.lastObject() as? OCTFriend)?.publicKey == key {
                return chat
            }
        }
        return nil
    }
}

extension AirListDataSource: ChatRowMenuHost {
    var rowMenuTheme: Theme {
        return theme
    }

    var rowMenuGroups: OCTSubmanagerGroups? {
        return submanagerGroups
    }

    var rowMenuObjects: OCTSubmanagerObjects? {
        return submanagerObjects
    }

    var rowMenuView: UIView {
        return tableView
    }

    var rowMenuSelects: Bool {
        return true
    }

    var rowMenuRemovesContacts: Bool {
        return true
    }

    func rowMenuPresent(_ controller: UIViewController) {
        delegate?.airList(self, present: controller)
    }

    func rowMenuTogglePin(_ chat: OCTChat) {
        togglePin(chat)
    }

    func rowMenuToggleFavorite(_ chat: OCTChat) {
        toggleFavorite(chat)
    }

    func rowMenuShowInfo(_ chat: OCTChat) {
        if chat.isGroup {
            delegate?.airList(self, didRequestGroupInfo: chat)
        }
        else {
            delegate?.airList(self, didRequestPersonInfo: chat)
        }
    }

    func rowMenuSelect(entryId: String) {
        guard let path = indexPath(ofEntryId: entryId) else {
            return
        }
        delegate?.airList(self, didRequestSelectionStartingAt: path)
    }

    func rowMenuNewGroup(with friend: OCTFriend) {
        delegate?.airList(self, didRequestNewGroupWith: friend)
    }

    func rowMenuDelete(_ chat: OCTChat, from source: UIView?) {
        confirmDeleteChat(chat, from: source)
    }

    func rowMenuRemoveContact(_ friend: OCTFriend, from source: UIView?) {
        confirmRemoveContact(friend, from: source)
    }

    /// The menu of the row at `indexPath` (ChatRowMenu).
    func rowMenu(for entry: AirEntry, chat: OCTChat?, friend: OCTFriend?, at indexPath: IndexPath) -> UIMenu {
        let facts = ChatRowMenu.facts(for: chat, pinned: entry.pinOrder != nil, favorite: entry.isFavorite,
                                      groups: submanagerGroups)
        return ChatRowMenu.menu(for: facts, entryId: entry.id, chat: chat, friend: friend, host: self) { [weak self] in
            self?.tableView.cellForRow(at: indexPath)
        }
    }

    /// KHANDAQ (0.2.60): "Rename" in the menu of a contact's row (ChatRowMenu.presentRename).
    func presentRename(of friend: OCTFriend) {
        ChatRowMenu.presentRename(of: friend, host: self)
    }
}

// MARK: - UITableViewDataSource

extension AirListDataSource: UITableViewDataSource {
    func numberOfSections(in tableView: UITableView) -> Int {
        return snapshot.sections.count
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        guard section < snapshot.sections.count else {
            return 0
        }
        return snapshot.sections[section].items.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        guard let item = snapshot.item(at: indexPath) else {
            return tableView.dequeueReusableCell(withIdentifier: AirRowCell.reuseIdentifier, for: indexPath)
        }

        let identifier: String
        switch item {
            case .request:
                identifier = AirRequestCell.reuseIdentifier
            case .entry:
                identifier = AirRowCell.reuseIdentifier
            case .message:
                identifier = AirMessageCell.reuseIdentifier
        }
        let cell = tableView.dequeueReusableCell(withIdentifier: identifier, for: indexPath)
        // A cell taken back mid-reveal starts from rest.
        cell.alpha = 1
        cell.transform = .identity
        configure(cell, with: item)
        return cell
    }

    func tableView(_ tableView: UITableView, canEditRowAt indexPath: IndexPath) -> Bool {
        guard let entry = snapshot.entry(at: indexPath) else {
            return false
        }
        return liveChat(entry.id) != nil || entry.kind == .contact
    }
}

// MARK: - UITableViewDelegate

extension AirListDataSource: UITableViewDelegate {
    func tableView(_ tableView: UITableView, viewForHeaderInSection section: Int) -> UIView? {
        guard section < snapshot.sections.count else {
            return nil
        }
        let block = snapshot.sections[section]
        guard block.kind.hasHeading,
              let header = tableView.dequeueReusableHeaderFooterView(withIdentifier: AirSectionHeaderView.reuseIdentifier) as? AirSectionHeaderView else {
            return nil
        }
        header.configure(kind: block.kind, title: AirListDataSource.title(of: block.kind), count: block.items.count, animated: false)
        return header
    }

    func tableView(_ tableView: UITableView, heightForHeaderInSection section: Int) -> CGFloat {
        guard section < snapshot.sections.count, snapshot.sections[section].kind.hasHeading else {
            return CGFloat.leastNormalMagnitude
        }
        return UITableViewAutomaticDimension
    }

    func tableView(_ tableView: UITableView, heightForFooterInSection section: Int) -> CGFloat {
        return CGFloat.leastNormalMagnitude
    }

    func tableView(_ tableView: UITableView, viewForFooterInSection section: Int) -> UIView? {
        return nil
    }

    func tableView(_ tableView: UITableView, shouldHighlightRowAt indexPath: IndexPath) -> Bool {
        if case .request? = snapshot.item(at: indexPath) {
            return false
        }
        return !tableView.isEditing || canSelect(at: indexPath)
    }

    func tableView(_ tableView: UITableView, willSelectRowAt indexPath: IndexPath) -> IndexPath? {
        if tableView.isEditing {
            return canSelect(at: indexPath) ? indexPath : nil
        }
        if case .request? = snapshot.item(at: indexPath) {
            return nil
        }
        return indexPath
    }

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        if tableView.isEditing {
            delegate?.airListSelectionDidChange(self)
            return
        }
        tableView.deselectRow(at: indexPath, animated: true)

        switch snapshot.item(at: indexPath) {
            case .entry(let entry)?:
                open(entry)
            case .message(let hit)?:
                open(hit)
            case .request?, nil:
                break
        }
    }

    func tableView(_ tableView: UITableView, didDeselectRowAt indexPath: IndexPath) {
        if tableView.isEditing {
            delegate?.airListSelectionDidChange(self)
        }
    }

    func tableView(_ tableView: UITableView, willBeginEditingRowAt indexPath: IndexPath) {
        isSwipingRow = true
    }

    /// KHANDAQ (tester 8250): a row shows its swipe actions now.
    var rowActionsAreOpen: Bool {
        return isSwipingRow
    }

    /// KHANDAQ (tester 8250): whether a swipe on this row opens actions (delete, favourite, group info).
    func offersRowActions(at indexPath: IndexPath) -> Bool {
        guard self.tableView(tableView, canEditRowAt: indexPath),
              let actions = self.tableView(tableView, trailingSwipeActionsConfigurationForRowAt: indexPath)?.actions else {
            return false
        }
        return !actions.isEmpty
    }

    func tableView(_ tableView: UITableView, didEndEditingRowAt indexPath: IndexPath?) {
        isSwipingRow = false
        if pendingRebuild {
            setNeedsRebuild()
        }
    }

    func tableView(_ tableView: UITableView, trailingSwipeActionsConfigurationForRowAt indexPath: IndexPath) -> UISwipeActionsConfiguration? {
        guard let entry = snapshot.entry(at: indexPath) else {
            return nil
        }

        var actions: [UIContextualAction] = []
        // KHANDAQ (29.11.2026): UIKit draws an action's icon and title white; switchOn is the ground for white in both themes.

        if let chat = liveChat(entry.id) {
            let delete = UIContextualAction(style: .destructive, title: String(localized: "alert_delete")) { [weak self] _, _, completion in
                self?.confirmDeleteChat(chat, from: tableView.cellForRow(at: indexPath))
                completion(true)
            }
            delete.image = AirIcon.image("trash")
            actions.append(delete)

            if chat.isGroup {
                let info = UIContextualAction(style: .normal, title: String(localized: "group_info_button")) { [weak self] _, _, completion in
                    guard let self = self else {
                        completion(false)
                        return
                    }
                    self.delegate?.airList(self, didRequestGroupInfo: chat)
                    completion(true)
                }
                info.image = AirIcon.image("users")
                info.backgroundColor = KQColor.switchOn
                actions.append(info)
            }

            if !chat.isSavedMessages {
                let title = entry.isFavorite ? String(localized: "chat_filter_remove_favorite") : String(localized: "chat_filter_add_favorite")
                let favorite = UIContextualAction(style: .normal, title: title) { [weak self] _, _, completion in
                    self?.toggleFavorite(chat)
                    completion(true)
                }
                favorite.image = AirIcon.image("bookmark")
                favorite.backgroundColor = KQColor.switchOn
                actions.append(favorite)
            }

            // KHANDAQ (wave 1, 30.11.2026): Pin or Unpin, next to Favorites; Khandaq Community has neither.
            if ChatPinsStore.canToggle(chat: chat) {
                let look = AirListDataSource.pinAction(pinned: entry.pinOrder != nil)
                let pin = UIContextualAction(style: .normal, title: look.title) { [weak self] _, _, completion in
                    self?.togglePin(chat)
                    completion(true)
                }
                pin.image = look.icon
                pin.backgroundColor = KQColor.switchOn
                actions.append(pin)
            }
        }
        else if let friend = friend(of: entry) {
            let remove = UIContextualAction(style: .destructive, title: String(localized: "air_menu_remove_contact")) { [weak self] _, _, completion in
                self?.confirmRemoveContact(friend, from: tableView.cellForRow(at: indexPath))
                completion(true)
            }
            remove.image = AirIcon.image("trash")
            actions.append(remove)
        }

        guard !actions.isEmpty else {
            return nil
        }
        let configuration = UISwipeActionsConfiguration(actions: actions)
        // Irreversible actions are confirmed, and a full swipe never fires one by accident.
        configuration.performsFirstActionWithFullSwipe = false
        return configuration
    }

    func tableView(_ tableView: UITableView, contextMenuConfigurationForRowAt indexPath: IndexPath, point: CGPoint) -> UIContextMenuConfiguration? {
        guard !tableView.isEditing, let entry = snapshot.entry(at: indexPath) else {
            return nil
        }
        let chat = liveChat(entry.id)
        let friend = self.friend(of: entry)
        guard chat != nil || friend != nil else {
            return nil
        }

        var previewProvider: UIContextMenuContentPreviewProvider?
        if let chat = chat {
            previewProvider = { [weak self] in
                guard let self = self, !chat.isInvalidated else {
                    return nil
                }
                return ChatListContent.previewController(for: chat, theme: self.theme, submanagerChats: self.submanagerChats, submanagerGroups: self.submanagerGroups, submanagerObjects: self.submanagerObjects)
            }
        }

        return UIContextMenuConfiguration(identifier: entry.id as NSString, previewProvider: previewProvider) { [weak self] _ in
            guard let self = self else {
                return nil
            }
            return self.rowMenu(for: entry, chat: chat, friend: friend, at: indexPath)
        }
    }

    func tableView(_ tableView: UITableView, willPerformPreviewActionForMenuWith configuration: UIContextMenuConfiguration, animator: UIContextMenuInteractionCommitAnimating) {
        guard let id = configuration.identifier as? String else {
            return
        }
        // Tapping the preview opens the real conversation.
        animator.addCompletion { [weak self] in
            guard let self = self, let chat = self.liveChat(id) else {
                return
            }
            self.delegate?.airList(self, didSelectChat: chat)
        }
    }

    func tableView(_ tableView: UITableView, willDisplayContextMenu configuration: UIContextMenuConfiguration, animator: UIContextMenuInteractionAnimating?) {
        openMenus += 1
    }

    func tableView(_ tableView: UITableView, willEndContextMenuInteraction configuration: UIContextMenuConfiguration, animator: UIContextMenuInteractionAnimating?) {
        openMenus = max(0, openMenus - 1)
        let resume = { [weak self] in
            guard let self = self, self.pendingRebuild else {
                return
            }
            self.setNeedsRebuild()
        }
        if let animator = animator {
            animator.addCompletion(resume)
        }
        else {
            resume()
        }
    }

    private func indexPath(ofEntryId id: String) -> IndexPath? {
        for (sectionIndex, section) in snapshot.sections.enumerated() {
            for (row, item) in section.items.enumerated() where item.id == "entry:" + id {
                return IndexPath(row: row, section: sectionIndex)
            }
        }
        return nil
    }
}

// MARK: - In transit

extension AirListDataSource {
    /// KHANDAQ (14.12.2026, inbox #163, design/DESIGN.md "In transit"): how many messages `rows`, ours in transit in one
    /// chat, are as its conversation shows them: a photo or a video with the caption under it is one, an album is one
    /// with its items and its caption, any other row is one. A caption is its own text right after the picture, marked
    /// as a caption when it went or dated 0 to 5 s after it (ChatPrivateController.isCaption). KHANDAQ (15.12.2026, inbox
    /// #171): a forwarded file is one with its line (ForwardLine), however late the line goes to a person.
    static func transitEntries(_ rows: [OCTMessageAbstract], isGroup: Bool) -> Int {
        return transitMessages(rows, isGroup: isGroup).count
    }

    /// KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): the messages `rows` are, by the rule of
    /// transitEntries, oldest first, each with every row it is kept in: the tray of the conversation shows one entry
    /// for each.
    static func transitMessages(_ rows: [OCTMessageAbstract], isGroup: Bool) -> [AirTransitMessage] {
        let ordered = rows.filter { !$0.isInvalidated }.sorted {
            ($0.dateInterval, $0.sortTimestamp) < ($1.dateInterval, $1.sortTimestamp)
        }
        let lineRows = ordered.map { ForwardLineLog.row(of: $0, isGroup: isGroup, withheld: { _ in false }) }
        // A line belongs to the first file that names it.
        var fileOfLine: [Int: Int] = [:]
        for (index, line) in ForwardLine.linesOf(lineRows, isGroup: isGroup).enumerated() {
            if let line = line, fileOfLine[line] == nil {
                fileOfLine[line] = index
            }
        }
        var messages: [AirTransitMessage] = []
        var messageOfAlbum: [String: Int] = [:]
        var messageOfFile: [Int: Int] = [:]
        for (index, message) in ordered.enumerated() {
            if fileOfLine[index] != nil {
                continue
            }
            if let file = message.messageFile {
                let tag = MediaAlbum.readTag(isGroup ? file.groupMsgIdHashHex : file.fileIdHex, at: .file)
                if let tag = tag, let at = messageOfAlbum[tag.album] {
                    messages[at].files.append(message)
                    messageOfFile[index] = at
                    continue
                }
                if let tag = tag {
                    messageOfAlbum[tag.album] = messages.count
                }
                messageOfFile[index] = messages.count
                messages.append(AirTransitMessage(files: [message], album: tag))
                continue
            }
            // The caption of an album between two people carries the album's tag.
            if !isGroup, let tag = MediaAlbum.readTag(message.messageText?.msgv3HashHex, at: .text),
               let at = messageOfAlbum[tag.album] {
                messages[at].take(message)
                continue
            }
            if index > 0, let at = messageOfFile[index - 1],
               isTransitCaption(message, of: ordered[index - 1], isGroup: isGroup) {
                messages[at].take(message)
                continue
            }
            messages.append(AirTransitMessage(text: message))
        }
        for (line, file) in fileOfLine.sorted(by: { $0.key < $1.key }) {
            if let at = messageOfFile[file] {
                messages[at].others.append(ordered[line])
            }
        }
        return messages
    }

    /// Whether `file` is a photo or a video the conversation draws as a picture, the kind of file a caption goes under.
    static func isTransitPicture(_ file: OCTMessageAbstract, isGroup: Bool) -> Bool {
        guard let messageFile = file.messageFile, !VideoMessage.isCircle(file, isGroup: isGroup),
              !VoiceMessageHelper.isVoiceMessage(fileName: messageFile.fileName, filePath: nil) else {
            return false
        }
        let uti = ChatFileMediaLoader.inferredUTI(for: messageFile)
        return ChatFileMediaLoader.isDrawnImage(uti: uti, fileName: messageFile.fileName)
            || ChatFileMediaLoader.isVideoFile(uti: uti, fileName: messageFile.fileName)
    }

    /// Whether the text `caption` is drawn under the photo or the video `file` that waits before it.
    fileprivate static func isTransitCaption(_ caption: OCTMessageAbstract, of file: OCTMessageAbstract,
                                             isGroup: Bool) -> Bool {
        guard let messageFile = file.messageFile, caption.messageFile == nil, let words = caption.messageText?.text,
              !words.isEmpty, LocationMessage.parse(words) == nil, isTransitPicture(file, isGroup: isGroup) else {
            return false
        }
        // KHANDAQ (15.12.2026, inbox #171): a file that says a line follows takes no other caption (its line is counted
        // with it, transitEntries), and the line of a forwarded file is no other picture's caption.
        if ForwardLine.saysALineFollows(isGroup ? messageFile.groupMsgIdHashHex : messageFile.fileIdHex)
            || ForwardLine.isLineTag(caption.messageText?.msgv3HashHex) {
            return false
        }
        if caption.isCaption {
            return true
        }
        // KHANDAQ (inbox #153, docs/DESIGN-forward-multi.md section 5): a text forwarded right after a picture stands
        // under its own line "Forwarded from", never as its caption, as the chat draws it (ChatPrivateController.isCaption).
        guard ForwardHeaders.parse(MessageReplyHelper.plainBody(for: caption) ?? words) == nil else {
            return false
        }
        let delta = caption.dateInterval - file.dateInterval
        return delta >= 0 && delta <= 5.0
    }
}

/// KHANDAQ (task 48): the unread counts of the chat list (ChatListContent.unreadCount), each kept from one build to the
/// next until something it is made of changes. A count reads the chat's messages after its read date, in a group the
/// private ones of each member it lists too, and every build made every count anew on the main thread. A kept count
/// goes stale when the chat's read date or last message changes (Stamp), a message of the chat comes or changes, a
/// member's private one included, or a member of its group comes or reads; all of them go when a message goes (it no
/// longer tells which chat it was of), when a member is hidden or shown again, and once a minute, for what no change
/// tells of: an author confirmed later, a message past its end before objcTox takes it.
struct AirUnreadCounts {
    /// What a chat holds of itself that its count is made of.
    struct Stamp: Equatable {
        let lastRead: TimeInterval
        let lastMessage: String?
        /// KHANDAQ (GRP-16 stage 3, rule 46): the marks of the places of a group, which leave rows out of its count.
        let marks: [String: TimeInterval]

        init(of chat: OCTChat) {
            lastRead = chat.lastReadDateInterval
            lastMessage = chat.lastMessage?.uniqueIdentifier
            marks = chat.isGroup ? ForumTopicReadStore.marks(forChat: chat.uniqueIdentifier) : [:]
        }
    }

    /// What of a message a count reads (ChatListContent.countsAsUnread, the private messages of a group,
    /// AutoDeleteSweeper.isHidden): a change of a message is heard by these. Realm tells of a message that came or went
    /// whatever they are.
    static let messageKeyPaths = ["dateInterval", "senderUniqueIdentifier", "groupSenderPeerId", "groupHistorySync",
                                  "groupSystemMessage", "groupPrivateMessage", "groupPrivatePeerId",
                                  "autoDeleteExpires"]
    /// What of a member of a group a count reads: the read date of their private messages. Their number is in their
    /// key, never changed.
    static let peerKeyPaths = ["privateLastReadDateInterval"]

    private struct Kept {
        let stamp: Stamp
        let count: Int
        let isGroup: Bool
    }

    private var entries: [String: Kept] = [:]
    private var stale = Set<String>()
    /// Grows with every change heard: a count made across one is not kept.
    private(set) var era = 0

    /// The count kept for the chat `id`, or nil when it is to be made anew.
    mutating func kept(_ id: String, stamp: Stamp) -> Int? {
        guard stale.remove(id) == nil, let entry = entries[id], entry.stamp == stamp else {
            return nil
        }
        return entry.count
    }

    /// Keeps a count made from `era` on, unless something changed while it was made.
    mutating func keep(_ count: Int, of id: String, stamp: Stamp, isGroup: Bool, madeIn era: Int) {
        guard era == self.era else {
            entries[id] = nil
            return
        }
        entries[id] = Kept(stamp: stamp, count: count, isGroup: isGroup)
    }

    mutating func chatChanged(_ id: String) {
        stale.insert(id)
        era += 1
    }

    mutating func groupsChanged() {
        stale.formUnion(entries.filter { $0.value.isGroup }.keys)
        era += 1
    }

    mutating func forgetAll() {
        entries.removeAll()
        stale.removeAll()
        era += 1
    }

    /// Lets go of the chats the list no longer shows.
    mutating func keepOnly(_ ids: Set<String>) {
        entries = entries.filter { ids.contains($0.key) }
        stale.formIntersection(ids)
    }
}

/// KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): one message of ours in transit as the conversation shows
/// it (AirListDataSource.transitMessages), with every row it is kept in.
struct AirTransitMessage {
    /// Its files, oldest first: the items of an album, a photo, a video, any other file.
    fileprivate(set) var files: [OCTMessageAbstract] = []
    /// Its words: a text of its own, or the caption of its picture or of its album.
    fileprivate(set) var text: OCTMessageAbstract?
    /// The rows it holds besides: the line "Forwarded from" of a forwarded file, a second caption.
    fileprivate(set) var others: [OCTMessageAbstract] = []
    /// The tag of its album; nil for any other message.
    fileprivate(set) var album: MediaAlbum.Tag?

    fileprivate init(files: [OCTMessageAbstract] = [], text: OCTMessageAbstract? = nil, album: MediaAlbum.Tag? = nil) {
        self.files = files
        self.text = text
        self.album = album
    }

    /// The row the tray names it by: its first file, or its text.
    var head: OCTMessageAbstract? {
        return files.first ?? text
    }

    /// Every row it is kept in: the log leaves them all out while it waits in the tray, Cancel takes them all.
    var rows: [OCTMessageAbstract] {
        return files + [text].compactMap { $0 } + others
    }

    fileprivate mutating func take(_ caption: OCTMessageAbstract) {
        if text == nil {
            text = caption
        }
        else {
            others.append(caption)
        }
    }

    /// Its entry in the tray of a conversation with one person (design/DESIGN.md "In transit tray"): a text as its
    /// words; a photo or a video as its picture with its caption, or with its name and size when it has none; an album
    /// as what it holds with its caption on a second line; any other file as its name and size. `words` makes a text
    /// the line the tray shows; nil for a message with nothing to show.
    func trayItem(time: String, words: (String) -> String) -> AirQueueItem? {
        guard let head = head, let id = head.uniqueIdentifier else {
            return nil
        }
        let caption = text?.messageText?.text.flatMap { $0.isEmpty ? nil : words($0) }
        if let album = album {
            let shown = [MediaAlbum.title(count: album.count, videos: album.videos), caption].compactMap { $0 }
            return AirQueueItem(id: id, text: shown.joined(separator: "\n"), time: time, status: .transit,
                                spoken: shown.joined(separator: SpokenJoin.current.parts))
        }
        guard let file = head.messageFile else {
            return caption.map { AirQueueItem(id: id, text: $0, time: time, status: .transit) }
        }
        let isVoice = VoiceMessageHelper.isVoiceMessage(fileName: file.fileName, filePath: file.filePath())
        let name = isVoice ? String(localized: "air_voice_spoken") : NameDisplay.fileName(file.fileName)
        let named = String(localized: "air_tray_file_format", NameDisplay.isolate(name),
                           AirByteSize.text(file.fileSize))
        guard AirListDataSource.isTransitPicture(head, isGroup: false), let path = file.filePath() else {
            return AirQueueItem(id: id, text: named, time: time, status: .transit)
        }
        let uti = ChatFileMediaLoader.inferredUTI(for: file)
        let isVideo = ChatFileMediaLoader.isVideoFile(uti: uti, fileName: file.fileName)
        let shown = caption ?? named
        let kind = String(localized: isVideo ? "media_label_video" : "media_label_photo")
        return AirQueueItem(id: id, text: shown, time: time, status: .transit,
                            spoken: kind + SpokenJoin.current.parts + shown,
                            picture: AirTrayPicture(path: path, isVideo: isVideo))
    }
}

// MARK: - The moment a row says

extension AirListDataSource {
    /// KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): the moment the row of `chat` says, the one the bubble of
    /// its last message shows (a text of the person by when it was sent); nil for a chat without activity. The row keeps
    /// its place by when that message came (lastActivityDate). It said 16:30 over a message whose bubble said 15:19.
    /// KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 8): the moment of the message the row shows, as its line does
    /// (ChatListContent shownLastMessage); none when it shows none: every message past its end before the sweep took
    /// them, as after it, or a history cleared. It said the moment of a message past its end, and of the clearing.
    static func shownDate(of chat: OCTChat) -> Date? {
        guard chat.lastActivityDateInterval > 0, chat.lastActivityDate() != nil,
              let shown = ChatListContent.shownLastMessage(in: chat), !shown.isInvalidated else {
            return nil
        }
        return shown.shownDate()
    }
}

// MARK: - What a screen reader comes to first

extension AirListDataSource {
    /// KHANDAQ (accessibility I-56, 23.12.2026): the first element a screen reader reads in `view`: the view itself
    /// when it is one and says something, else the first in it, in the order of its elements where it gives one, else
    /// of its subviews; nil when it reads nothing. Hidden views and what hides its elements are not read.
    static func firstElement(in view: UIView) -> NSObject? {
        guard !view.isHidden, !view.accessibilityElementsHidden else {
            return nil
        }
        if view.isAccessibilityElement {
            return (view.accessibilityLabel ?? "").isEmpty ? nil : view
        }
        if let elements = view.accessibilityElements {
            for element in elements {
                if let inside = element as? UIView {
                    if let found = firstElement(in: inside) {
                        return found
                    }
                }
                else if let object = element as? NSObject, object.isAccessibilityElement,
                        !(object.accessibilityLabel ?? "").isEmpty {
                    return object
                }
            }
            return nil
        }
        for inside in view.subviews {
            if let found = firstElement(in: inside) {
                return found
            }
        }
        return nil
    }
}
