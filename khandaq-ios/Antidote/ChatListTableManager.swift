// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

protocol ChatListTableManagerDelegate: class {
    func chatListTableManager(_ manager: ChatListTableManager, didSelectChat chat: OCTChat)
    func chatListTableManager(_ manager: ChatListTableManager, presentAlertController controller: UIAlertController)
    func chatListTableManagerWasUpdated(_ manager: ChatListTableManager)
    func chatListTableManager(_ manager: ChatListTableManager, didRequestGroupInfo chat: OCTChat)
    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5.1): Info of a person's row: the chat with its dossier open.
    func chatListTableManager(_ manager: ChatListTableManager, didRequestPersonInfo chat: OCTChat)
    /// KHANDAQ (X-1): Invite to group > To new group: New group with the contact chosen on it.
    func chatListTableManager(_ manager: ChatListTableManager, didRequestNewGroupWith friend: OCTFriend)
    /// KHANDAQ (X-1): a question or a sheet of a row's menu.
    func chatListTableManager(_ manager: ChatListTableManager, present controller: UIViewController)
    // KHANDAQ (Figma): multi-select edit mode — row (de)selection changed while editing.
    func chatListTableManagerSelectionDidChange(_ manager: ChatListTableManager)
    /// KHANDAQ (CNT-07 and CNT-12 on the iPad, docs/MESSAGE-MENU.md 5.1): Select of a row's menu starts choosing several
    /// chats with that row.
    func chatListTableManager(_ manager: ChatListTableManager, didRequestSelectionStartingAt indexPath: IndexPath)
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
    /// KHANDAQ (X-1): Remove contact of a row's menu, once the screen gives it.
    weak var submanagerFriends: OCTSubmanagerFriends?

    fileprivate let chats: Results<OCTChat>
    fileprivate var chatsToken: RLMNotificationToken?
    /// KHANDAQ (wave 1, 30.11.2026): the chats of the last update, so that one deleted since drops out of the pinned.
    fileprivate var knownChatIds = Set<String>()
    fileprivate let friends: Results<OCTFriend>
    fileprivate var friendsToken: RLMNotificationToken?
    // KHANDAQ (task 10, power P3): stops while the app is in the background.
    fileprivate var presenceRefreshTimer: ForegroundTimer?
    fileprivate var groupConnectionObserver: NSObjectProtocol?
    fileprivate var groupPeersObserver: NSObjectProtocol?
    fileprivate var badgesObserver: NSObjectProtocol?
    /// KHANDAQ (CNT-07 and CNT-12 on the iPad, docs/MESSAGE-MENU.md 5.1): the chats chosen while choosing several, by id;
    /// they are chosen again after every reload, and one the list no longer shows leaves the choice.
    private(set) var chosenIds = Set<String>()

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
        tableView.allowsMultipleSelectionDuringEditing = true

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
        reloadRows()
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
        reloadRows()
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
        reloadRows()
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
            // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): the group's photo, else its letters.
            model.avatar = AirGroupPhoto.image(of: chat) ?? avatarManager.avatarFromString(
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

// KHANDAQ (CNT-07 and CNT-12 on the iPad, docs/MESSAGE-MENU.md 5.1): choosing several chats.
extension ChatListTableManager {
    /// The chats chosen, in the order the list shows them.
    var chosenChats: [OCTChat] {
        return (0..<visibleRowCount()).map { chatAtFilteredRow($0) }.filter { chosenIds.contains(chosenId(of: $0)) }
    }

    /// Starts the choice with the row at `indexPath`: the table is editing by then.
    func beginChoice(at indexPath: IndexPath) {
        guard indexPath.row < visibleRowCount() else {
            return
        }
        chosenIds = [chosenId(of: chatAtFilteredRow(indexPath.row))]
        tableView.selectRow(at: indexPath, animated: false, scrollPosition: .none)
    }

    /// How a chat stands in the choice: its id ("" for none, which no row of the list has).
    func chosenId(of chat: OCTChat) -> String {
        return chat.uniqueIdentifier ?? ""
    }

    /// The row of the chat whose id is `id`; nil when the list does not show it.
    func row(ofChat id: String) -> IndexPath? {
        return (0..<visibleRowCount()).first { chosenId(of: chatAtFilteredRow($0)) == id }.map { IndexPath(row: $0, section: 0) }
    }

    /// The chat of the row at `indexPath`; nil past the end.
    func chat(at indexPath: IndexPath) -> OCTChat? {
        return indexPath.row < visibleRowCount() ? chatAtFilteredRow(indexPath.row) : nil
    }

    /// The choice ended: nothing is chosen any more.
    func endChoice() {
        chosenIds.removeAll()
    }

    /// Deletes the chats chosen as the destructive actions of a row delete them (ChatListContent.removeChats).
    func deleteChosenChats() {
        ChatListContent.removeChats(chosenChats, submanagerChats: submanagerChats, submanagerGroups: submanagerGroups)
    }

    /// Reloads the rows; while choosing, the chats chosen that the list still shows are chosen again, and those it no
    /// longer shows (deleted, left, out of the filter) leave the choice, which the delegate hears.
    func reloadRows() {
        tableView.reloadData()
        guard tableView.isEditing, !chosenIds.isEmpty else {
            return
        }
        var still = Set<String>()
        for row in 0..<visibleRowCount() {
            let id = chosenId(of: chatAtFilteredRow(row))
            if chosenIds.contains(id) {
                tableView.selectRow(at: IndexPath(row: row, section: 0), animated: false, scrollPosition: .none)
                still.insert(id)
            }
        }
        if still != chosenIds {
            chosenIds = still
            delegate?.chatListTableManagerSelectionDidChange(self)
        }
    }
}

extension ChatListTableManager: UITableViewDelegate {
    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        // KHANDAQ (Figma): in multi-select edit mode a tap toggles the selection circle instead of
        // opening the chat.
        if tableView.isEditing {
            if indexPath.row < visibleRowCount() {
                chosenIds.insert(chosenId(of: chatAtFilteredRow(indexPath.row)))
            }
            delegate?.chatListTableManagerSelectionDidChange(self)
            return
        }

        tableView.deselectRow(at: indexPath, animated: true)

        let chat = chatAtFilteredRow(indexPath.row)
        delegate?.chatListTableManager(self, didSelectChat: chat)
    }

    func tableView(_ tableView: UITableView, didDeselectRowAt indexPath: IndexPath) {
        if tableView.isEditing {
            if indexPath.row < visibleRowCount() {
                chosenIds.remove(chosenId(of: chatAtFilteredRow(indexPath.row)))
            }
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

        // KHANDAQ (#13): show a read-only preview of the conversation when peeking a chat row.
        // ChatPreviewController is self-contained and has no side effects (does not mark read).
        return UIContextMenuConfiguration(
            identifier: chat.uniqueIdentifier as NSString,
            previewProvider: { [weak self] in
                return self?.makeChatPreviewController(for: chat)
            }
        ) { [weak self] _ in
            // KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5): the menu of the iPhone's list (ChatRowMenu), Select too
            // (CNT-07 and CNT-12 on the iPad).
            guard let self = self, !chat.isInvalidated else {
                return nil
            }
            let friend = chat.isGroup || chat.isSavedMessages ? nil : chat.friends.lastObject() as? OCTFriend
            let facts = ChatRowMenu.facts(for: chat, pinned: ChatPinsStore.isPinned(chat: chat), favorite: isFavorite,
                                          groups: self.submanagerGroups)
            return ChatRowMenu.menu(for: facts, entryId: chat.uniqueIdentifier, chat: chat, friend: friend, host: self) {
                [weak tableView] in
                tableView?.cellForRow(at: indexPath)
            }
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
                        self.reloadRows()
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
            self.reloadRows()
        }
    }

    func startPresenceRefreshTimer() {
        presenceRefreshTimer?.invalidate()
        presenceRefreshTimer = ForegroundTimer(interval: 60) { [weak self] in
            guard let self = self, self.tableView.window != nil, !self.shouldDeferListUpdates else {
                return
            }

            self.refreshGroupPeerCounts()
            self.reloadRows()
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
            self.reloadRows()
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
                reloadRows()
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
                reloadRows()
                return
            }
        }
    }

    func presentGroupDeleteOptions(for chat: OCTChat) {
        delegate?.chatListTableManager(self, presentAlertController: ChatListContent.groupDeleteQuestion(for: chat, submanagerGroups: submanagerGroups,
                                                                                                         source: nil))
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

// MARK: - The menu of a row

/// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5): what this list gives the menu of its rows (ChatRowMenu).
extension ChatListTableManager: ChatRowMenuHost {
    var rowMenuTheme: Theme {
        return theme
    }

    var rowMenuGroups: OCTSubmanagerGroups? {
        return submanagerGroups
    }

    var rowMenuObjects: OCTSubmanagerObjects? {
        return submanagerObjects
    }

    var rowMenuTable: UITableView {
        return tableView
    }

    var rowMenuSelects: Bool {
        return true
    }

    var rowMenuRemovesContacts: Bool {
        return submanagerFriends != nil
    }

    func rowMenuPresent(_ controller: UIViewController) {
        delegate?.chatListTableManager(self, present: controller)
    }

    func rowMenuTogglePin(_ chat: OCTChat) {
        togglePin(chat)
    }

    func rowMenuToggleFavorite(_ chat: OCTChat) {
        toggleFavorite(chat)
    }

    func rowMenuShowInfo(_ chat: OCTChat) {
        if chat.isGroup {
            delegate?.chatListTableManager(self, didRequestGroupInfo: chat)
        }
        else {
            delegate?.chatListTableManager(self, didRequestPersonInfo: chat)
        }
    }

    func rowMenuSelect(entryId: String) {
        guard let row = row(ofChat: entryId) else {
            return
        }
        delegate?.chatListTableManager(self, didRequestSelectionStartingAt: row)
    }

    func rowMenuNewGroup(with friend: OCTFriend) {
        delegate?.chatListTableManager(self, didRequestNewGroupWith: friend)
    }

    /// The questions of the iPhone's list: one for a group (ChatListContent.groupDeleteQuestion), the conversation's
    /// for a person and Saved Messages.
    func rowMenuDelete(_ chat: OCTChat, from source: UIView?) {
        guard !chat.isInvalidated else {
            return
        }
        if chat.isGroup {
            rowMenuPresent(ChatListContent.groupDeleteQuestion(for: chat, submanagerGroups: submanagerGroups, source: source))
            return
        }
        let sheet = AirConfirm.sheet(title: String(localized: "air_delete_chat_title"),
                                     message: String(localized: "air_delete_chat_message"),
                                     verb: String(localized: "alert_delete"),
                                     source: source) { [weak self] in
            guard let self = self, !chat.isInvalidated else {
                return
            }
            // KHANDAQ (a chat's own sound, 30.11.2026): its sound goes with it.
            ChatNotifications.chatWillBeDeleted(chat)
            self.submanagerChats.removeAllMessages(in: chat, removeChat: true)
            self.delegate?.chatListTableManagerWasUpdated(self)
        }
        rowMenuPresent(sheet)
    }

    /// The question of Remove in the dossier, as the iPhone's list asks it.
    func rowMenuRemoveContact(_ friend: OCTFriend, from source: UIView?) {
        guard !friend.isInvalidated, let friends = submanagerFriends else {
            return
        }
        let sheet = AirConfirm.sheet(title: String(localized: "air_dossier_remove_title_format", NameDisplay.isolate(friend.displayName)),
                                     message: String(localized: "air_dossier_remove_message"),
                                     verb: String(localized: "alert_delete"),
                                     source: source) { [weak self, weak friends] in
            guard let self = self, let friends = friends else {
                return
            }
            AirContactRemoval.remove(friend, submanagerChats: self.submanagerChats, submanagerFriends: friends)
            self.delegate?.chatListTableManagerWasUpdated(self)
        }
        rowMenuPresent(sheet)
    }
}
