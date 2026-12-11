// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

protocol ChatListTableManagerDelegate: class {
    func chatListTableManager(_ manager: ChatListTableManager, didSelectChat chat: OCTChat)
    func chatListTableManager(_ manager: ChatListTableManager, presentAlertController controller: UIAlertController)
    func chatListTableManagerWasUpdated(_ manager: ChatListTableManager)
    func chatListTableManager(_ manager: ChatListTableManager, didRequestGroupInfo chat: OCTChat)
    // KHANDAQ (Figma): multi-select edit mode — row (de)selection changed while editing.
    func chatListTableManagerSelectionDidChange(_ manager: ChatListTableManager)
}

class ChatListTableManager: NSObject {
    weak var delegate: ChatListTableManagerDelegate?

    let tableView: UITableView

    var filterTab: ChatListFilterTab = UserDefaultsManager().chatListFilterTab {
        didSet {
            UserDefaultsManager().chatListFilterTab = filterTab
        }
    }

    var isEmpty: Bool {
        get {
            return visibleRowCount() == 0
        }
    }

    fileprivate let theme: Theme
    fileprivate let avatarManager: AvatarManager
    fileprivate let dateFormatter: DateFormatter
    fileprivate let timeFormatter: DateFormatter

    fileprivate weak var submanagerChats: OCTSubmanagerChats!
    fileprivate weak var submanagerGroups: OCTSubmanagerGroups!
    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!

    fileprivate let chats: Results<OCTChat>
    fileprivate var chatsToken: RLMNotificationToken?
    /// KHANDAQ (wave 1, 30.11.2026): the chats of the last update, so that one deleted since drops out of the pinned.
    fileprivate var knownChatIds = Set<String>()
    fileprivate let friends: Results<OCTFriend>
    fileprivate var friendsToken: RLMNotificationToken?
    fileprivate var presenceRefreshTimer: Timer?
    fileprivate var groupConnectionObserver: NSObjectProtocol?
    fileprivate var groupPeersObserver: NSObjectProtocol?
    fileprivate var badgesObserver: NSObjectProtocol?

    init(theme: Theme, tableView: UITableView, submanagerChats: OCTSubmanagerChats, submanagerGroups: OCTSubmanagerGroups, submanagerObjects: OCTSubmanagerObjects) {
        self.tableView = tableView

        self.theme = theme
        self.avatarManager = AvatarManager(theme: theme)
        self.dateFormatter = DateFormatter(type: .relativeDate)
        self.timeFormatter = DateFormatter(type: .time)

        self.submanagerChats = submanagerChats
        self.submanagerGroups = submanagerGroups
        self.submanagerObjects = submanagerObjects

        self.chats = submanagerObjects.chats().sortedResultsUsingProperty("lastActivityDateInterval", ascending: false)
        self.friends = submanagerObjects.friends()

        super.init()

        tableView.delegate = self
        tableView.dataSource = self

        addNotificationBlocks()
        startPresenceRefreshTimer()
        startGroupObservers()
    }

    deinit {
        chatsToken?.invalidate()
        friendsToken?.invalidate()
        presenceRefreshTimer?.invalidate()
        if let observer = groupConnectionObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        if let observer = groupPeersObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        if let observer = badgesObserver {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    func refreshGroupPeerCounts() {
        guard !shouldDeferListUpdates else {
            return
        }

        for index in 0..<chats.count {
            let chat = chats[index]
            if chat.isGroup {
                submanagerGroups.refreshPeers(for: chat)
            }
        }
    }

    func setFilterTab(_ tab: ChatListFilterTab) {
        guard filterTab != tab else {
            return
        }

        filterTab = tab
        tableView.reloadData()
        delegate?.chatListTableManagerWasUpdated(self)
    }

    func unreadCountsForFilterTabs() -> ChatListFilterUnreadCounts {
        var counts = ChatListFilterUnreadCounts()

        for index in 0..<chats.count {
            let chat = chats[index]
            let unread = unreadMessageCount(for: chat)
            guard unread > 0 else {
                continue
            }

            // KHANDAQ (#65): the filter-tab badge counts CHATS with unread (Telegram-style, consistent
            // with the bottom Чаты tab), not the sum of unread messages — so one group with 7 unread
            // shows "1", not "7".
            if !chat.isGroup {
                counts.direct += 1
            }
            else {
                counts.groups += 1
            }

            if ChatFavoritesStore.isFavorite(chat: chat) {
                counts.favorites += 1
            }
        }

        return counts
    }

    func toggleFavorite(at indexPath: IndexPath) {
        toggleFavorite(chatAtFilteredRow(indexPath.row))
    }

    // KHANDAQ (audit #33): toggle a chat resolved AT menu/swipe-creation time, not re-derived from a
    // stale indexPath inside a deferred closure — an incoming message can reorder the list meanwhile,
    // making indexPath.row point at a different chat (or falling through to chats.firstObject).
    func toggleFavorite(_ chat: OCTChat) {
        ChatFavoritesStore.toggle(chat: chat)
        tableView.reloadData()
        delegate?.chatListTableManagerWasUpdated(self)
    }

    /// KHANDAQ (wave 1, 30.11.2026): Pin or Unpin from the row's swipe or menu (ChatPinsStore); a chat over the limit
    /// is not pinned, and a toast says why.
    func togglePin(_ chat: OCTChat) {
        guard !chat.isInvalidated, ChatPinsStore.canToggle(chat: chat) else {
            return
        }
        var liveChatKeys = Set<String>()
        for index in 0..<chats.count {
            liveChatKeys.insert(ChatFavoritesStore.favoriteKey(for: chats[index]))
        }
        guard ChatPinsStore.toggle(chat: chat, liveChatKeys: liveChatKeys) != .limitReached else {
            AirToast.show(ChatPinsStore.limitText, in: tableView.superview ?? tableView)
            return
        }
        tableView.reloadData()
        delegate?.chatListTableManagerWasUpdated(self)
    }
}

extension ChatListTableManager: UITableViewDataSource {
    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        var avatarData: Data?
        var nickname = String(localized: "contact_deleted")
        var connectionStatus = OCTToxConnectionStatus.none
        var userStatus = OCTToxUserStatus.none

        let chat = chatAtFilteredRow(indexPath.row)

        if chat.isGroup {
            let nickname = ChatListContent.groupTitle(for: chat)
            let model = ChatListCellModel()
            model.avatar = avatarManager.avatarFromString(
                    nickname,
                    diameter: CGFloat(ChatListCell.Constants.AvatarSize))
            model.nickname = nickname
            let preview = lastMessagePreview(in: chat, friend: nil)
            model.message = preview.text
            model.isDraft = preview.isDraft
            if let date = chat.lastActivityDate() {
                model.dateText = dateTextFromDate(date)
            }
            model.isUnread = chatShowsUnreadIndicator(for: chat,
                                                      privateUnreadCount: AirHiddenMembers.privateUnread(in: chat, groups: submanagerGroups,
                                                                                                         objects: submanagerObjects))
            model.unreadCount = unreadMessageCount(for: chat)   // KHANDAQ (#30): numeric badge
            var presenceParts: [String] = []
            if chat.groupPrivacyState == Int32(OCTToxGroupPrivacyState.private.rawValue) {
                presenceParts.append(String(localized: "group_chat_list_private"))
            }
            if !submanagerGroups.isGroupConnected(for: chat) {
                presenceParts.append(String(localized: "group_chat_list_disconnected"))
            }
            let memberCount = groupMemberCount(for: chat)
            if memberCount > 0 {
                let onlineCount = Int(submanagerGroups.onlineGroupPeerCount(for: chat))
                if submanagerGroups.isGroupConnected(for: chat) {
                    presenceParts.append(String(localized: "group_member_online_count_format", memberCount, onlineCount))
                    model.presenceIsOnline = onlineCount > 0
                }
                else {
                    presenceParts.append(String(localized: "group_member_count_format", memberCount))
                    model.presenceIsOnline = false
                }
            }
            else if presenceParts.isEmpty {
                presenceParts.append(String(localized: "group_chat_list_subtitle"))
            }
            model.presenceText = presenceParts.joined(separator: " · ")
            if !submanagerGroups.isGroupConnected(for: chat) {
                model.presenceIsOnline = false
            }
            let privateUnread = submanagerGroups.totalUnreadPrivateMessageCount(for: chat)
            if privateUnread > 0 {
                let privateHint = String(localized: "group_chat_list_private_unread_format", privateUnread)
                if model.presenceText.isEmpty {
                    model.presenceText = privateHint
                }
                else {
                    model.presenceText += " · " + privateHint
                }
            }

            model.isFavorite = ChatFavoritesStore.isFavorite(chat: chat)
            model.isPinned = ChatPinsStore.isPinned(chat: chat)
            showBadges(on: model, of: chat)

            let cell = tableView.dequeueReusableCell(withIdentifier: ChatListCell.staticReuseIdentifier) as! ChatListCell
            cell.setupWithTheme(theme, model: model)
            return cell
        }

        if chat.isSavedMessages {
            let model = ChatListCellModel()
            let title = String(localized: "saved_messages_title")
            // KHANDAQ (#118): render the bookmark on a filled circle at the standard avatar size, so it
            // matches the other (circular) avatars instead of a bare, oversized glyph.
            let diameter = CGFloat(ChatListCell.Constants.AvatarSize)
            if #available(iOS 13.0, *) {
                let renderer = UIGraphicsImageRenderer(size: CGSize(width: diameter, height: diameter))
                model.avatar = renderer.image { ctx in
                    theme.colorForType(.LinkText).setFill()
                    ctx.cgContext.fillEllipse(in: CGRect(x: 0, y: 0, width: diameter, height: diameter))
                    let glyph = diameter * 0.5
                    UIImage(systemName: "bookmark.fill")?
                        .withTintColor(.white, renderingMode: .alwaysOriginal)
                        .draw(in: CGRect(x: (diameter - glyph) / 2, y: (diameter - glyph) / 2, width: glyph, height: glyph))
                }
            }
            else {
                model.avatar = avatarManager.avatarFromString(title, diameter: diameter)
            }
            model.nickname = title
            let preview = lastMessagePreview(in: chat, friend: nil)
            model.message = preview.text
            model.isDraft = preview.isDraft
            if let date = chat.lastActivityDate() {
                model.dateText = dateTextFromDate(date)
            }
            // KHANDAQ (#41): keep the row dot consistent with the numeric badge / tab badge — both
            // ignore outgoing & system messages (the core hasUnreadMessages() is date-only).
            model.unreadCount = unreadMessageCount(for: chat)   // KHANDAQ (#30): numeric badge
            model.isUnread = model.unreadCount > 0
            model.isPinned = ChatPinsStore.isPinned(chat: chat)
            showBadges(on: model, of: chat)
            let cell = tableView.dequeueReusableCell(withIdentifier: ChatListCell.staticReuseIdentifier) as! ChatListCell
            cell.setupWithTheme(theme, model: model)
            return cell
        }

        let friend = chat.friends.lastObject() as? OCTFriend

        if let friend = friend {
            avatarData = friend.avatarData
            nickname = friend.displayName
            connectionStatus = friend.connectionStatus
            userStatus = friend.status
        }

        let model = ChatListCellModel()
        if let data = avatarData {
            model.avatar = UIImage(data: data)
        }
        else {
            model.avatar = avatarManager.avatarFromString(
                    nickname,
                    diameter: CGFloat(ChatListCell.Constants.AvatarSize))
        }

        model.nickname = nickname
        let preview = lastMessagePreview(in: chat, friend: friend)
        model.message = preview.text
        model.isDraft = preview.isDraft
        if let date = chat.lastActivityDate() {
            model.dateText = dateTextFromDate(date)
        }

        model.status = UserStatus(connectionStatus: connectionStatus, userStatus: userStatus)
        model.connectionstatus = ConnectionStatus(connectionStatus: connectionStatus)

        if let friend = friend {
            let presence = FriendPresenceFormatter.presence(for: friend)
            model.presenceText = presence.text
            model.presenceIsOnline = presence.isOnline
        }

        model.isUnread = chatShowsUnreadIndicator(for: chat)
        model.unreadCount = unreadMessageCount(for: chat)   // KHANDAQ (#30): numeric badge
        model.isFavorite = ChatFavoritesStore.isFavorite(chat: chat)
        model.isPinned = ChatPinsStore.isPinned(chat: chat)
        showBadges(on: model, of: chat)

        let cell = tableView.dequeueReusableCell(withIdentifier: ChatListCell.staticReuseIdentifier) as! ChatListCell
        cell.setupWithTheme(theme, model: model)

        return cell
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return visibleRowCount()
    }

    func tableView(_ tableView: UITableView, commit editingStyle: UITableViewCellEditingStyle, forRowAt indexPath: IndexPath) {
        if editingStyle == .delete {
            let chat = chatAtFilteredRow(indexPath.row)

            if chat.isGroup {
                presentGroupDeleteOptions(for: chat)
                return
            }

            let alert = UIAlertController(title: String(localized:"delete_chat_title"), message: nil, preferredStyle: .alert)

            alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .default, handler: nil))
            alert.addAction(UIAlertAction(title: String(localized: "alert_delete"), style: .destructive) { [unowned self] _ -> Void in
                // KHANDAQ (a chat's own sound, 30.11.2026): its sound goes with it.
                ChatNotifications.chatWillBeDeleted(chat)
                self.submanagerChats.removeAllMessages(in: chat, removeChat: true)
            })

            delegate?.chatListTableManager(self, presentAlertController: alert)
        }
    }
}

extension ChatListTableManager: UITableViewDelegate {
    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        // KHANDAQ (Figma): in multi-select edit mode a tap toggles the selection circle instead of
        // opening the chat.
        if tableView.isEditing {
            delegate?.chatListTableManagerSelectionDidChange(self)
            return
        }

        tableView.deselectRow(at: indexPath, animated: true)

        let chat = chatAtFilteredRow(indexPath.row)
        delegate?.chatListTableManager(self, didSelectChat: chat)
    }

    func tableView(_ tableView: UITableView, didDeselectRowAt indexPath: IndexPath) {
        if tableView.isEditing {
            delegate?.chatListTableManagerSelectionDidChange(self)
        }
    }

    @available(iOS 11.0, *)
    func tableView(_ tableView: UITableView, trailingSwipeActionsConfigurationForRowAt indexPath: IndexPath) -> UISwipeActionsConfiguration? {
        let chat = chatAtFilteredRow(indexPath.row)

        let favoriteTitle = ChatFavoritesStore.isFavorite(chat: chat)
            ? String(localized: "chat_filter_remove_favorite")
            : String(localized: "chat_filter_add_favorite")
        let favoriteAction = UIContextualAction(style: .normal, title: favoriteTitle) { [unowned self] _, _, completion in
            self.toggleFavorite(chat)
            completion(true)
        }
        // KHANDAQ (29.11.2026): UIKit draws an action's icon and title white; switchOn is the ground for white in both themes.
        favoriteAction.backgroundColor = KQColor.switchOn

        // KHANDAQ (wave 1, 30.11.2026): Pin or Unpin, next to Favorites; Khandaq Community has neither.
        var pinActions: [UIContextualAction] = []
        if ChatPinsStore.canToggle(chat: chat) {
            let pinTitle = String(localized: ChatPinsStore.isPinned(chat: chat) ? "air_pin_remove" : "chat_pin_action")
            let pinAction = UIContextualAction(style: .normal, title: pinTitle) { [unowned self] _, _, completion in
                self.togglePin(chat)
                completion(true)
            }
            pinAction.image = AirIcon.image("pin")
            pinAction.backgroundColor = KQColor.switchOn
            pinActions.append(pinAction)
        }

        if chat.isGroup {
            let deleteAction = UIContextualAction(style: .destructive, title: String(localized: "alert_delete")) { [unowned self] _, _, completion in
                self.presentGroupDeleteOptions(for: chat)
                completion(true)
            }

            let infoAction = UIContextualAction(style: .normal, title: String(localized: "group_info_button")) { [unowned self] _, _, completion in
                self.delegate?.chatListTableManager(self, didRequestGroupInfo: chat)
                completion(true)
            }
            infoAction.backgroundColor = KQColor.switchOn

            let config = UISwipeActionsConfiguration(actions: [deleteAction, infoAction, favoriteAction] + pinActions)
            config.performsFirstActionWithFullSwipe = false
            return config
        }

        // KHANDAQ (#62): 1:1 chats can be deleted by swipe too (previously only "В избранное"). Removes
        // the chat + its message history but keeps the contact. Confirmed first (irreversible) and no
        // full-swipe, so it can't fire accidentally.
        let deleteAction = UIContextualAction(style: .destructive, title: String(localized: "alert_delete")) { [unowned self] _, _, completion in
            let alert = UIAlertController(title: String(localized: "alert_delete"), message: nil, preferredStyle: .actionSheet)
            alert.addAction(UIAlertAction(title: String(localized: "alert_delete"), style: .destructive) { [unowned self] _ in
                // KHANDAQ (a chat's own sound, 30.11.2026): its sound goes with it.
                ChatNotifications.chatWillBeDeleted(chat)
                self.submanagerChats.removeAllMessages(in: chat, removeChat: true)
                self.delegate?.chatListTableManagerWasUpdated(self)
            })
            alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
            self.delegate?.chatListTableManager(self, presentAlertController: alert)
            completion(true)
        }

        let config = UISwipeActionsConfiguration(actions: [deleteAction, favoriteAction] + pinActions)
        config.performsFirstActionWithFullSwipe = false
        return config
    }

    @available(iOS 13.0, *)
    func tableView(_ tableView: UITableView, contextMenuConfigurationForRowAt indexPath: IndexPath, point: CGPoint) -> UIContextMenuConfiguration? {
        let chat = chatAtFilteredRow(indexPath.row)
        let isFavorite = ChatFavoritesStore.isFavorite(chat: chat)
        let favoriteTitle = isFavorite
            ? String(localized: "chat_filter_remove_favorite")
            : String(localized: "chat_filter_add_favorite")
        let canPin = ChatPinsStore.canToggle(chat: chat)
        let pinTitle = String(localized: ChatPinsStore.isPinned(chat: chat) ? "air_pin_remove" : "chat_pin_action")

        // KHANDAQ (#13): show a read-only preview of the conversation when peeking a chat row.
        // ChatPreviewController is self-contained and has no side effects (does not mark read).
        return UIContextMenuConfiguration(
            identifier: chat.uniqueIdentifier as NSString,
            previewProvider: { [weak self] in
                return self?.makeChatPreviewController(for: chat)
            }
        ) { [weak self] _ in
            let favoriteAction = UIAction(title: favoriteTitle, image: UIImage(systemName: isFavorite ? "star.slash" : "star")) { _ in
                self?.toggleFavorite(chat)
            }
            var children: [UIMenuElement] = []
            // KHANDAQ (wave 1, 30.11.2026): Pin or Unpin first, then "Mute notifications", as Telegram has it; Khandaq
            // Community has no Pin.
            if canPin {
                children.append(UIAction(title: pinTitle, image: AirIcon.image("pin")) { _ in
                    self?.togglePin(chat)
                })
            }
            // KHANDAQ (task 16, stage 3, part 2): "Wallpaper", a person's or a group's own, before "Mute notifications".
            if let wallpaper = ChatWallpaperMenu.action(for: chat, from: tableView) {
                children.append(wallpaper)
            }
            // KHANDAQ (mute for a time, 30.11.2026): "Mute notifications" (docs/SOUNDS.md, rule 11).
            if let self = self, let mute = ChatMuteMenu.submenu(for: chat, groups: self.submanagerGroups,
                                                                present: ChatMuteMenu.presenter(from: tableView)) {
                children.append(mute)
            }
            children.append(favoriteAction)
            return UIMenu(children: children)
        }
    }

    @available(iOS 13.0, *)
    func tableView(_ tableView: UITableView, willPerformPreviewActionForMenuWith configuration: UIContextMenuConfiguration, animator: UIContextMenuInteractionCommitAnimating) {
        guard let identifier = configuration.identifier as? String else {
            return
        }
        // Tapping the peek preview opens the real chat.
        animator.addCompletion { [weak self] in
            guard let self = self else {
                return
            }
            for index in 0..<self.chats.count {
                let chat = self.chats[index]
                if chat.uniqueIdentifier == identifier {
                    self.delegate?.chatListTableManager(self, didSelectChat: chat)
                    break
                }
            }
        }
    }

    @available(iOS 13.0, *)
    private func makeChatPreviewController(for chat: OCTChat) -> ChatPreviewController {
        return ChatListContent.previewController(for: chat, theme: theme, submanagerChats: submanagerChats, submanagerGroups: submanagerGroups, submanagerObjects: submanagerObjects)
    }
}

extension ChatListTableManager {
    // KHANDAQ (Figma): mass delete from the multi-select edit mode, with the semantics of the row-level
    // destructive actions (ChatListContent.removeChats).
    func deleteChats(atVisibleRows rows: [Int]) {
        let chats = rows.sorted().compactMap { $0 < visibleRowCount() ? chatAtFilteredRow($0) : nil }
        ChatListContent.removeChats(chats, submanagerChats: submanagerChats, submanagerGroups: submanagerGroups)
    }
}

extension ChatListTableManager {
    /// The chat at `row` of a filter tab: `count` chats in their order, read through `chatAt`, of which
    /// `matches` tells those in the tab. The pinned stand at the top (within whatever filter tab they qualify
    /// for) in the order `pinOrder` gives them: Saved Messages, then KHANDAQ (wave 1, 30.11.2026) the chats the person
    /// pinned (ChatPinsStore), then KHANDAQ (0.2.57, owner 2026-11-16) Khandaq Community; the other chats keep their
    /// order, and Saved Messages unpinned stands last. Past the end: Saved Messages, or nil.
    static func chat(atRow row: Int,
                     count: Int,
                     chatAt: (Int) -> OCTChat,
                     matches: (OCTChat) -> Bool,
                     pinOrder: (OCTChat) -> Int? = { $0.isSavedMessages ? 0 : nil }) -> OCTChat? {
        var saved: OCTChat?
        var community: OCTChat?
        var pinnedByPlace: [(place: Int, chat: OCTChat)] = []

        for index in 0..<count {
            let chat = chatAt(index)
            guard matches(chat) else {
                continue
            }
            if chat.isSavedMessages {
                saved = chat
            }
            if community == nil && !chat.isSavedMessages && KhandaqCommunity.isCommunity(chat) {
                community = chat
            }
            else if let place = pinOrder(chat) {
                pinnedByPlace.append((place: place, chat: chat))
            }
        }

        let pinned = pinnedByPlace.sorted { $0.place < $1.place }.map { $0.chat } + [community].compactMap { $0 }
        if row < pinned.count {
            return pinned[row]
        }

        let pinnedIds = Set(pinned.map { $0.uniqueIdentifier })
        var visible = pinned.count
        for index in 0..<count {
            let chat = chatAt(index)
            guard matches(chat), !chat.isSavedMessages, !pinnedIds.contains(chat.uniqueIdentifier) else {
                continue
            }
            if visible == row {
                return chat
            }
            visible += 1
        }
        return saved
    }
}

private extension ChatListTableManager {
    func addNotificationBlocks() {
        chatsToken = chats.addNotificationBlock { [weak self] change in
            guard let self = self else {
                return
            }

            switch change {
                case .initial:
                    self.forgetPinsOfDeletedChats()
                case .update(_, _, _, _):
                    // KHANDAQ (wave 1, 30.11.2026): before the rows are drawn, so a deleted chat's pin is gone from them.
                    self.forgetPinsOfDeletedChats()
                    DispatchQueue.main.async { [weak self] in
                        guard let self = self, self.tableView.window != nil, !self.shouldDeferListUpdates else {
                            return
                        }
                        self.tableView.reloadData()
                        self.delegate?.chatListTableManagerWasUpdated(self)
                    }
                case .error(let error):
                    NSLog("ChatListTableManager chats update error: \(error)")
            }
        }

        friendsToken = friends.addNotificationBlock { [weak self] change in
            guard let self = self else {
                return
            }

            switch change {
                case .initial:
                    break
                case .update(_, _, _, let modifications):
                    guard !modifications.isEmpty else {
                        break
                    }

                    self.reloadChatRowsForFriendModifications(modifications)
                case .error(let error):
                    NSLog("ChatListTableManager friends update error: \(error)")
            }
        }
    }

    func reloadChatRowsForFriendModifications(_ friendIndices: [Int]) {
        guard !friendIndices.isEmpty else {
            return
        }

        DispatchQueue.main.async { [weak self] in
            guard let self = self, self.tableView.window != nil, !self.shouldDeferListUpdates else {
                return
            }

            // Friend accept can insert a new chat row while friends update fires — partial reloadRows races with chats.reloadData.
            self.tableView.reloadData()
        }
    }

    func startPresenceRefreshTimer() {
        presenceRefreshTimer?.invalidate()
        presenceRefreshTimer = Timer.scheduledTimer(withTimeInterval: 60, repeats: true) { [weak self] _ in
            guard let self = self, self.tableView.window != nil, !self.shouldDeferListUpdates else {
                return
            }

            self.refreshGroupPeerCounts()
            self.tableView.reloadData()
        }
    }

    var shouldDeferListUpdates: Bool {
        var responder: UIResponder? = tableView

        while let current = responder {
            if let controller = current as? UIViewController, controller.presentedViewController != nil {
                return true
            }

            responder = current.next
        }

        return false
    }

    /// KHANDAQ (task 19 B): the marks of the chat from the summary in memory, as the iPhone list shows them.
    fileprivate func showBadges(on model: ChatListCellModel, of chat: OCTChat) {
        guard let objects = submanagerObjects else {
            return
        }
        let summary = ChatBadgeBook.of(objects).summary(of: chat.uniqueIdentifier)
        model.reactionCount = summary.reactions
        model.reactionEmoji = summary.reactionEmoji
        model.mentionCount = summary.mentions
    }

    func startGroupObservers() {
        // KHANDAQ (task 19 B): a mark came or went (a reaction to an older message too): the rows redraw.
        badgesObserver = NotificationCenter.default.addObserver(forName: ChatBadgeBook.didChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, !self.shouldDeferListUpdates else {
                return
            }
            self.tableView.reloadData()
        }

        groupConnectionObserver = NotificationCenter.default.addObserver(
            forName: .octGroupConnectionStatusChange,
            object: nil,
            queue: .main) { [weak self] notification in
            guard let self = self,
                  let chatId = notification.userInfo?[kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey] as? String else {
                return
            }

            self.refreshPeers(forChatUniqueIdentifier: chatId)
        }

        groupPeersObserver = NotificationCenter.default.addObserver(
            forName: .octGroupPeersUpdated,
            object: nil,
            queue: .main) { [weak self] notification in
            guard let self = self,
                  let chatId = notification.userInfo?[kOCTGroupPeersUpdatedChatUniqueIdentifierKey] as? String else {
                return
            }

            self.reloadRow(forChatUniqueIdentifier: chatId)
        }
    }

    func refreshPeers(forChatUniqueIdentifier chatUniqueIdentifier: String) {
        for index in 0..<chats.count {
            let chat = chats[index]
            if chat.isGroup && chat.uniqueIdentifier == chatUniqueIdentifier {
                submanagerGroups.refreshPeers(for: chat)
                // KHANDAQ (audit #2): `index` is a position in the UNFILTERED chats Results; the table
                // shows a filtered + pinned subset, so it is NOT a valid table row — reloadRows(row:index)
                // can crash (out-of-range) or reload the wrong chat. Reload the whole guarded table.
                guard tableView.window != nil else { return }
                tableView.reloadData()
                return
            }
        }
    }

    func reloadRow(forChatUniqueIdentifier chatUniqueIdentifier: String) {
        for index in 0..<chats.count {
            if chats[index].uniqueIdentifier == chatUniqueIdentifier {
                guard tableView.window != nil else {
                    return
                }

                // KHANDAQ (audit #2): unfiltered index is not a table row — reload the whole table.
                tableView.reloadData()
                return
            }
        }
    }

    func presentGroupDeleteOptions(for chat: OCTChat) {
        delegate?.chatListTableManager(self, presentAlertController: ChatListContent.groupDeleteAlert(for: chat, submanagerGroups: submanagerGroups))
    }

    func lastMessage(in chat: OCTChat, friend: OCTFriend?) -> String {
        return lastMessagePreview(in: chat, friend: friend).text
    }

    func lastMessagePreview(in chat: OCTChat, friend: OCTFriend?) -> (text: String, isDraft: Bool) {
        let preview = ChatListContent.preview(in: chat, friend: friend)
        return (preview.text, preview.kind == .draft)
    }

    func dateTextFromDate(_ date: Date) -> String {
        return ChatListContent.timeText(for: date, timeFormatter: timeFormatter, dateFormatter: dateFormatter)
    }

    func groupMemberCount(for chat: OCTChat) -> Int {
        let stored = Int(chat.groupPeerCount)
        let fromApi = Int(submanagerGroups.peerCount(for: chat))
        var count = max(stored, fromApi)
        if count <= 0 && (chat.groupNumber >= 0 || (chat.groupChatIdHex?.count ?? 0) == 64) {
            count = 1
        }
        return count
    }

    func chatShowsUnreadIndicator(for chat: OCTChat, privateUnreadCount: Int = 0) -> Bool {
        if privateUnreadCount > 0 {
            return true
        }

        guard chat.hasUnreadMessages(), let lastMessage = chat.lastMessage else {
            return false
        }

        return messageCountsAsUnread(lastMessage)
    }

    func messageCountsAsUnread(_ message: OCTMessageAbstract) -> Bool {
        return ChatListContent.countsAsUnread(message)
    }

    func visibleRowCount() -> Int {
        var count = 0
        for index in 0..<chats.count {
            if chatMatchesFilter(chats[index]) {
                count += 1
            }
        }
        return count
    }

    func chatAtFilteredRow(_ row: Int) -> OCTChat {
        let pins = ChatPinsStore.current
        return ChatListTableManager.chat(atRow: row,
                                         count: chats.count,
                                         chatAt: { self.chats[$0] },
                                         matches: { self.chatMatchesFilter($0) },
                                         pinOrder: { pins.order(of: $0) }) ?? chats.firstObject
    }

    /// KHANDAQ (wave 1, 30.11.2026): a chat deleted since the last update drops out of the pinned (ChatPinsStore).
    func forgetPinsOfDeletedChats() {
        var ids = Set<String>()
        for index in 0..<chats.count {
            ids.insert(chats[index].uniqueIdentifier)
        }
        ChatPinsStore.forgetChats(withIdentifiers: knownChatIds.subtracting(ids))
        knownChatIds = ids
    }

    func chatMatchesFilter(_ chat: OCTChat) -> Bool {
        switch filterTab {
            case .direct:
                return !chat.isGroup
            case .groups:
                return chat.isGroup
            case .favorites:
                return ChatFavoritesStore.isFavorite(chat: chat)
        }
    }

    func unreadMessageCount(for chat: OCTChat) -> Int {
        return ChatListContent.unreadCount(for: chat, submanagerGroups: submanagerGroups, submanagerObjects: submanagerObjects)
    }
}
