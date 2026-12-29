// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

protocol ForumTopicListControllerDelegate: AnyObject {
    /// A row was chosen: its place of the group opens over the list.
    func forumTopicList(_ list: ForumTopicListController, didOpen place: ForumTopicPlace)
    /// Show as messages was turned on: the feed of the group takes the place of the list.
    func forumTopicListDidShowAsMessages(_ list: ForumTopicListController)
}

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md §5, 12.9 and 12.15, rules 42 and 43): the list of the topics of
/// a group, which a group with topics opens on, as Android's ForumTopicListActivity. General first, then the topics by
/// their latest message here (rule 35); each row as a chat's row in the list of chats, with the glyph of its place in
/// the tone of its id, the lock of a closed topic, its last message with its author, its time, its unread, the marks
/// of task 19 B, General's draft and the mute of the group, a topic's own too (rule 67). A row opens its place over the
/// list; Show as messages (the menu of the bar) shows the group as one feed from now on, for this group on this device.
///
/// The rows are read on the main thread as the screen comes and after a change of the group's messages, of its topics,
/// of the marks of its places or of a mute: changes that come together make one read.
final class ForumTopicListController: UIViewController {
    let chat: OCTChat
    weak var delegate: ForumTopicListControllerDelegate?

    /// What the rows show now, and the place of each.
    private(set) var entries: [AirEntry] = []
    private(set) var places: [ForumTopicPlace] = []

    private let theme: Theme
    private weak var submanagerGroups: OCTSubmanagerGroups?
    private weak var submanagerObjects: OCTSubmanagerObjects?
    private let chatId: String
    private let tableView = UITableView(frame: .zero, style: .plain)
    private let titleView = ChatGalleryTitleView()
    private var messages: Results<OCTMessageAbstract>?
    private var messagesToken: RLMNotificationToken?
    private var observers: [NSObjectProtocol] = []
    private var pendingRead: DispatchWorkItem?
    private let timeFormatter = DateFormatter(type: .time)
    private let dateFormatter = DateFormatter(type: .relativeDate)

    /// How long changes that come together are waited for before the rows are read again.
    static let quietTime: TimeInterval = 0.25

    init(theme: Theme, chat: OCTChat, submanagerGroups: OCTSubmanagerGroups, submanagerObjects: OCTSubmanagerObjects) {
        self.theme = theme
        self.chat = chat
        self.chatId = chat.uniqueIdentifier
        self.submanagerGroups = submanagerGroups
        self.submanagerObjects = submanagerObjects
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "air_forum_topic_topics")
        hidesBottomBarWhenPushed = true
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        messagesToken?.invalidate()
        pendingRead?.cancel()
        observers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.surface
        navigationItem.backButtonDisplayMode = .minimal
        // The two lines of the title at the start of the bar, as the gallery of a chat stands its own.
        if #available(iOS 16.0, *) {
            navigationItem.style = .editor
        }
        titleView.title.text = title
        navigationItem.titleView = titleView
        navigationItem.rightBarButtonItem = AirBarItem.more(identifier: "forum.topics.more") { [weak self] in
            self?.menuEntries() ?? []
        }

        tableView.dataSource = self
        tableView.delegate = self
        tableView.backgroundColor = KQColor.surface
        tableView.separatorStyle = .none
        tableView.rowHeight = UITableViewAutomaticDimension
        tableView.estimatedRowHeight = KQSize.rowPhone
        tableView.sectionHeaderTopPadding = 0
        tableView.accessibilityIdentifier = "forum.topics.list"
        tableView.register(AirRowCell.self, forCellReuseIdentifier: AirRowCell.reuseIdentifier)
        view.addSubview(tableView)
        tableView.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }

        observe()
        follow()
        read()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        // What changed while a place stood over the list: its reading, a draft, a mute.
        read()
    }

    // MARK: - The menu of the bar

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 19, 54 and 55): New topic, while we manage the topics of the
    /// group and fewer than 100 are held (ForumTopicManage.offersNew); then Show as messages, off here (decision 2).
    func menuEntries() -> [UIMenuElement] {
        var entries: [UIMenuElement] = []
        if ForumTopicManage.offersNew(in: chat, groups: submanagerGroups) {
            let new = UIAction(title: String(localized: "air_forum_topic_new"),
                               image: AirIcon.image("plus")) { [weak self] _ in
                self?.askNewTopic()
            }
            new.accessibilityIdentifier = "forum.topics.new"
            entries.append(new)
        }
        let feed = UIAction(title: String(localized: "air_forum_topic_show_as_messages"),
                            image: AirIcon.image("message-square"), state: .off) { [weak self] _ in
            self?.showAsMessages()
        }
        feed.accessibilityIdentifier = "forum.topics.show.as.messages"
        entries.append(feed)
        return entries
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 54): the sheet of New topic; Create opens the new topic over
    /// the list, as its row opens it.
    func askNewTopic() {
        guard !chat.isInvalidated else {
            return
        }
        ForumTopicManage.askNew(on: self, chat: chat, groups: submanagerGroups) { [weak self] topicId in
            guard let self = self, !self.chat.isInvalidated else {
                return
            }
            self.delegate?.forumTopicList(self, didOpen: .topic(topicId))
        }
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 54, 55 and 66): the menu of the row `row` on a long press,
    /// for the row of a topic: its Mute notifications, for every member of a group not left
    /// (ChatMuteMenu.topicSubmenu); then Rename topic, and Close topic or Reopen topic as it is held, while we manage
    /// the topics of the group (ForumTopicManage.topicActions). Nil for General's row, whose mute is the group's.
    func rowMenu(at row: Int) -> UIMenu? {
        guard row >= 0, row < places.count, let topic = places[row].topicId, !chat.isInvalidated else {
            return nil
        }
        var children: [UIMenuElement] = []
        if let mute = ChatMuteMenu.topicSubmenu(topic, of: chat, groups: submanagerGroups,
                                                present: { [weak self] controller in
            self?.present(controller, animated: true, completion: nil)
        }) {
            children.append(mute)
        }
        children += ForumTopicManage.topicActions(topic, chat: chat, groups: submanagerGroups, presenter: self)
        return children.isEmpty ? nil : UIMenu(title: "", children: children)
    }

    /// Kept for the group on this device; the feed takes the place of the list.
    func showAsMessages() {
        guard !chat.isInvalidated else {
            return
        }
        ForumTopicScreens.setShowsAsMessages(true, chatId: chatId)
        delegate?.forumTopicListDidShowAsMessages(self)
    }

    // MARK: - Reading the rows

    private func follow() {
        guard let objects = submanagerObjects, !chat.isInvalidated else {
            return
        }
        let results = objects.messages(predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chatId))
        messages = results
        messagesToken = results.addNotificationBlock { [weak self] _ in
            self?.readSoon()
        }
    }

    private func observe() {
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: .octGroupForumTopicsChanged, object: nil, queue: .main) { [weak self] note in
            let groupId = note.userInfo?[kOCTGroupForumTopicsChangedGroupIdKey] as? String
            ForumTopicScreens.heldChanged(groupId: groupId)
            self?.readSoon()
        })
        for name in [Notification.Name.forumTopicReadsDidChange, .chatNotificationsDidChange, .airLocalStoreDidChange,
                     ChatBadgeBook.didChange] {
            observers.append(center.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                self?.readSoon()
            })
        }
    }

    /// One read for changes that come together.
    func readSoon() {
        pendingRead?.cancel()
        let work = DispatchWorkItem { [weak self] in
            self?.read()
        }
        pendingRead = work
        DispatchQueue.main.asyncAfter(deadline: .now() + ForumTopicListController.quietTime, execute: work)
    }

    /// The rows read now, and shown.
    func read() {
        pendingRead?.cancel()
        pendingRead = nil
        guard !chat.isInvalidated, let groups = submanagerGroups, let objects = submanagerObjects else {
            return
        }
        let read = ForumTopicListController.rows(of: chat, groups: groups, objects: objects,
                                                 timeFormatter: timeFormatter, dateFormatter: dateFormatter)
        titleView.subtitle.text = ChatListContent.groupTitle(for: chat)
        titleView.invalidateIntrinsicContentSize()
        guard read.entries != entries || read.places != places else {
            return
        }
        entries = read.entries
        places = read.places
        tableView.reloadData()
    }

    /// The rows of the list of the topics of the group of `chat` (rule 35): General, then the topics held by their
    /// latest message here, then the ids of the messages here that no topic held names; each with the newest message
    /// shown in it, its time, its unread, the marks of task 19 B, the bell off while its mute holds (rule 67: a topic's
    /// own or the group's, General's the group's), and its draft: General's, a topic's own (decision 5).
    static func rows(of chat: OCTChat, groups: OCTSubmanagerGroups, objects: OCTSubmanagerObjects,
                     timeFormatter: DateFormatter, dateFormatter: DateFormatter)
        -> (entries: [AirEntry], places: [ForumTopicPlace]) {
        guard !chat.isInvalidated, let realm = chat.realm else {
            return ([], [])
        }
        let chatId: String = chat.uniqueIdentifier
        let held = ForumTopicScreens.held(of: chat, groups: groups)
        var opened = [String: UInt64]()
        for (id, topic) in held {
            opened[id] = topic.openedAt
        }
        // General first, by the key of its place, "" (ForumTopicReads.key).
        let order = [""] + ForumTopicRows.order(held: opened, latest: latestOfTopics(in: chat, realm: realm))
        let reads = ForumTopicReadStore.reads(of: chat)
        let badges = ChatBadgeBook.of(objects).badges(of: chatId)
        let now = Date()
        var entries = [AirEntry]()
        var places = [ForumTopicPlace]()
        for id in order {
            let place: ForumTopicPlace = id.isEmpty ? .general : .topic(id)
            let topic = id.isEmpty ? nil : held[id]
            let title = ForumTopicScreens.title(of: place, in: chat, groups: groups) ?? ""
            let last = newest(of: place, in: chat, realm: realm)
            var preview = ChatListContent.Preview(text: "", kind: .message)
            var style = AirEntry.PreviewStyle.message
            if let draft = ChatListContent.draftPreview(of: ForumTopicScreens.draft(of: place, in: chat)) {
                preview = draft
                style = .draft
            }
            else {
                preview = ChatListContent.preview(of: last, in: chat, groups: groups)
                // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 7): a place with no message to show says so, as a hint.
                if preview.kind == .hint {
                    style = .hint
                }
            }
            let text = preview.text.replacingOccurrences(of: "\n", with: " ")
            let shownAsMessage = style == .message && !text.isEmpty
            let author = ChatListContent.previewAuthor(of: last, shownAsMessage: shownAsMessage) {
                groups.isGroupMessageAttributable($0, in: chat)
            }
            let date = last.flatMap { $0.isInvalidated ? nil : $0.shownDate() }
            var entry = AirEntry(id: place.viewKey(chatId),
                                 kind: .group,
                                 title: title,
                                 reach: .local,
                                 preview: text,
                                 previewStyle: style,
                                 lastDelivery: delivery(of: last),
                                 timeText: date.map {
                                     ChatListContent.timeText(for: $0, timeFormatter: timeFormatter,
                                                              dateFormatter: dateFormatter)
                                 } ?? "",
                                 activity: last?.dateInterval ?? 0,
                                 transitCount: 0,
                                 unreadCount: ForumTopicUnread.count(of: place, in: chat, reads: reads, groups: groups,
                                                                     objects: objects),
                                 isFavorite: false,
                                 avatarData: nil,
                                 tone: ForumTopicScreens.tone(of: place, chatId: chatId),
                                 isMuted: ChatNotifications.isMuted(place, of: chat, now: now),
                                 previewAuthor: author)
            entry.topicGlyph = place == .general ? ForumTopicScreens.generalGlyph
                                                 : ForumTopicScreens.glyph(of: topic, shownTitle: title)
            entry.isClosedTopic = topic?.closed ?? false
            // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rules 9 and 12): the glyph of a photo, a video, a voice message
            // or an album, and what it is when the line says the words of its caption; a draft has none.
            entry.previewGlyph = preview.glyph
            entry.previewKind = preview.spokenKind
            let summary = ChatBadges(marks: badges.marks.filter { standsIn(place, message: $0.message, realm: realm) })
                .summary
            entry.reactionCount = summary.reactions
            entry.reactionEmoji = summary.reactionEmoji
            entry.reactionTarget = summary.reactionTarget
            entry.mentionCount = summary.mentions
            entry.mentionTarget = summary.mentionTarget
            entries.append(entry)
            places.append(place)
        }
        return (entries, places)
    }

    /// The time of the latest message here of each topic of the group, in milliseconds, as the chat orders its messages
    /// (sortTimestamp, rule 35). Realm keeps the newest row of each topic (a distinct after the sort keeps the first of
    /// each id in that order), so no more objects are read than there are topics.
    static func latestOfTopics(in chat: OCTChat, realm: RLMRealm) -> [String: Int64] {
        let rows = OCTMessageAbstract.objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@ AND forumTopic != nil",
                                                                            chat.uniqueIdentifier))
            .sortedResults(using: OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
            .distinctResults(usingKeyPaths: ["forumTopic"])
        var latest = [String: Int64]()
        var iterator = NSFastEnumerationIterator(rows)
        while let next = iterator.next() {
            guard let row = next as? OCTMessageAbstract, !row.isInvalidated, let topic = ForumTopicScreens.topicOfRow(row),
                  latest[topic] == nil else {
                continue
            }
            let ms = (row.sortTimestamp * 1000).rounded()
            latest[topic] = ms.isFinite && abs(ms) < 9.2e18 ? Int64(ms) : 0
        }
        return latest
    }

    /// The newest message `place` of the group of `chat` shows: General's is the group's newest shown when it stands
    /// in General, else the newest of General's own rows; a topic's the newest of its rows, by the index of the topic.
    /// The rows of the members hidden here and those past their end are passed over, as the row of the group passes
    /// them (ChatListContent.shownLastMessage), and so are the parts of a whole after its first: a whole stands at its
    /// first part (docs/LONG-TEXTS.md 7.4, GroupWholeShown), in the place of that part's row.
    static func newest(of place: ForumTopicPlace, in chat: OCTChat, realm: RLMRealm) -> OCTMessageAbstract? {
        if place == .general, let last = ChatListContent.shownLastMessage(in: chat), !last.isInvalidated,
           ForumTopicScreens.topicOfRow(last) == nil {
            return last
        }
        let own: NSPredicate
        if let topic = place.topicId {
            // The topic first: its index finds its rows; the chat after it, so another group's topic of the same id
            // stays its own.
            own = NSPredicate(format: "forumTopic == %@ AND chatUniqueIdentifier == %@", topic, chat.uniqueIdentifier)
        }
        else {
            own = NSPredicate(format: "chatUniqueIdentifier == %@ AND forumTopic == nil", chat.uniqueIdentifier)
        }
        let shown = GroupWholeShown.shown(AutoDeleteSweeper.shown(AirHiddenMembers.shown(own)))
        return OCTMessageAbstract.objects(in: realm, with: shown)
            .sortedResults(using: OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
            .firstObject() as? OCTMessageAbstract
    }

    /// Whether the message `messageId` of a mark stands in `place`; a message not here stands nowhere.
    static func standsIn(_ place: ForumTopicPlace, message messageId: String, realm: RLMRealm) -> Bool {
        guard let message = OCTMessageAbstract.object(in: realm, forPrimaryKey: messageId), !message.isInvalidated else {
            return false
        }
        return place.shows(rowTopic: ForumTopicScreens.topicOfRow(message))
    }

    /// The mark in front of our own last message of a place, as the row of the group shows it.
    static func delivery(of message: OCTMessageAbstract?) -> AirDelivery? {
        guard let message = message, !message.isInvalidated, message.isOutgoing() else {
            return nil
        }
        return AirListDataSource.groupDelivery(of: message)
    }

    // MARK: - A group gone (rule 50)

    /// The group of `chat` was left or deleted from the dossier over its list, General, a topic or the feed: the list of
    /// topics closes too and the list of chats comes back, as for a group without topics. Whether it closed one.
    @discardableResult
    static func close(for chat: OCTChat, in navigation: UINavigationController?) -> Bool {
        guard let navigation = navigation, !chat.isInvalidated else {
            return false
        }
        let chatId: String = chat.uniqueIdentifier
        let holdsList = navigation.viewControllers.contains {
            guard let list = $0 as? ForumTopicListController else {
                return false
            }
            return list.chatId == chatId
        }
        guard holdsList else {
            return false
        }
        navigation.popToRootViewController(animated: true)
        return true
    }
}

extension ForumTopicListController: UITableViewDataSource, UITableViewDelegate {
    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return entries.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: AirRowCell.reuseIdentifier, for: indexPath)
        if let row = cell as? AirRowCell, indexPath.row < entries.count {
            row.configure(with: entries[indexPath.row], photo: nil)
            row.accessibilityIdentifier = "forum.topics.row"
        }
        return cell
    }

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: true)
        guard indexPath.row < places.count, !chat.isInvalidated else {
            return
        }
        delegate?.forumTopicList(self, didOpen: places[indexPath.row])
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 54): a long press on the row of a topic offers its menu
    /// (rowMenu); General's row, and a member, get none.
    func tableView(_ tableView: UITableView, contextMenuConfigurationForRowAt indexPath: IndexPath,
                   point: CGPoint) -> UIContextMenuConfiguration? {
        guard let menu = rowMenu(at: indexPath.row) else {
            return nil
        }
        return UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { _ in
            return menu
        }
    }
}

/// The list of a group's topics is pushed once while a change of its stack runs its course (StackScreenSubject).
extension ForumTopicListController: StackScreenSubject {
    var stackSubject: String? {
        return chat.isInvalidated ? nil : "topics:" + chat.uniqueIdentifier
    }
}
