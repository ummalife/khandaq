// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import UIKit
import SnapKit
import QuickLook

/**
 KHANDAQ (redesign v2, MED-29, docs/CHAT-GALLERY.md): the gallery of a chat, Attachments with the chat's name under it, in
 three tabs: Photos and videos (a grid by day), Files and Voice messages (rows by day). It shows what this device holds
 for the chat as its log shows it, reads on a worker as the chat's files change, and never asks the network for
 anything. A tap opens an item that is here as its entry opens it (the viewer paging through the tab's photos and videos
 that are here, with Share only; a file in QuickLook; a voice note or an audio file plays in its row); on an item that
 is not here it starts there what its entry offers (its download, or Show in Khandaq Community). Show in chat, on a long
 press and among the screen reader's actions, goes to the message in the conversation. It closes when the lock asks for
 the PIN, and when the chat goes.

 It replaced the folders Files, Audio and Voice of user request 17.08: an audio file stands in Files.
 */
final class ChatAttachmentsController: UIViewController {
    static let tabsIdentifier = "chat.gallery.tabs"
    /// Changes within this time make one read (section 2, item 4).
    static let quietTime: TimeInterval = 0.3
    /// At most one read in this time while the chat's files keep changing (a transfer under way).
    static let readEvery: TimeInterval = 2

    fileprivate let theme: Theme
    let chat: OCTChat
    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!
    private let chatId: String
    private let isGroup: Bool

    /// The rows the In transit tray of the person's conversation holds now (ChatPrivateController.trayHeldIds).
    var trayIds: () -> Set<String> = { [] }
    /// Whether a message is a picture a new member got as a preview (a group's, OCTSubmanagerGroups).
    var isPreviewOnly: (OCTMessageAbstract) -> Bool = { _ in false }
    /// Opens the conversation of the chat where none stands under the gallery (the group dossier opened from the list).
    var onOpenChat: ((OCTChat) -> Void)?
    /// What starts the download of a person's file and of a member's, as their entries start it (section 6, item 5),
    /// set by the screen that opens the gallery; without the one of its chat, a tap on an item that is not here goes to
    /// its message.
    weak var submanagerFiles: OCTSubmanagerFiles?
    weak var submanagerGroups: OCTSubmanagerGroups?
    /// Our name as others see it, over our own items in the viewer.
    var ownName = ""
    /// The clock the days are marked by; tests put their own.
    var now: () -> Date = { Date() }

    private var messages: Results<OCTMessageAbstract>?
    private var messagesToken: RLMNotificationToken?
    private var observers: [NSObjectProtocol] = []

    /// The tab shown (UIViewController's own `tab` is UIKit's, iOS 18).
    private(set) var shownTab: ChatGallery.Tab = .media
    /// Every item the last read found, the oldest first.
    private(set) var entries: [ChatGalleryEntry] = []
    /// The items of the tab by day, as drawn.
    private(set) var shown: [(day: ChatGallery.Section<String>, items: [ChatGalleryEntry])] = []
    /// Whether the first read came back.
    private(set) var hasRead = false

    private let worker = DispatchQueue(label: "khandaq.chat.gallery.read", qos: .userInitiated)
    private var generation = 0
    private var pendingRead: DispatchWorkItem?
    private var lastReadAt: Date?
    private var endTimer: Timer?
    /// The items of the viewer the gallery opened, while it shows.
    private(set) weak var viewer: MediaGalleryViewController?
    private var viewerIds = Set<String>()

    private(set) var tabs: AirSegmentedControl!
    private(set) var collectionView: UICollectionView!
    private let emptyLabel = UILabel()
    private let titleView = ChatGalleryTitleView()

    fileprivate var previewController: QuickLookPreviewController?
    fileprivate var previewDataSource: AttachmentPreviewDataSource?

    init(theme: Theme, chat: OCTChat, submanagerObjects: OCTSubmanagerObjects) {
        self.theme = theme
        self.chat = chat
        self.submanagerObjects = submanagerObjects
        self.chatId = chat.uniqueIdentifier
        self.isGroup = chat.isGroup

        super.init(nibName: nil, bundle: nil)

        title = String(localized: "attachments_title")
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        messagesToken?.invalidate()
        endTimer?.invalidate()
        pendingRead?.cancel()
        observers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.bg
        navigationItem.backButtonDisplayMode = .minimal
        if #available(iOS 16.0, *) {
            navigationItem.style = .editor
        }
        titleView.title.text = title
        titleView.subtitle.text = chatName()
        navigationItem.titleView = titleView

        createTabs()
        createCollectionView()
        createEmptyLabel()
        installConstraints()
        observe()
        follow()
        read()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            collectionView?.reloadData()
        }
    }

    /// Shows `tab`, as a tap on it does.
    func show(_ tab: ChatGallery.Tab) {
        guard let index = ChatGallery.Tab.allCases.firstIndex(of: tab) else {
            return
        }
        tabs.select(index)
        choose(tab)
    }
}

// MARK: - Views

private extension ChatAttachmentsController {
    func chatName() -> String {
        if chat.isGroup {
            return NameDisplay.text(chat.groupName) ?? ""
        }
        if chat.isSavedMessages {
            return String(localized: "saved_messages_title")
        }
        return (chat.friends.lastObject() as? OCTFriend)?.displayName ?? ""
    }

    func createTabs() {
        let titles = [String(localized: "chat_gallery_tab_media"), String(localized: "attachments_documents"),
                      String(localized: "chat_gallery_tab_voice")]
        tabs = AirSegmentedControl(label: String(localized: "attachments_title"), titles: titles,
                                   identifiers: ChatGallery.Tab.allCases.map { "chat.gallery.tab.\($0.rawValue)" },
                                   selectedIndex: 0)
        tabs.accessibilityIdentifier = ChatAttachmentsController.tabsIdentifier
        tabs.addTarget(self, action: #selector(tabChanged), for: .valueChanged)
        view.addSubview(tabs)
    }

    func createCollectionView() {
        collectionView = UICollectionView(frame: .zero, collectionViewLayout: makeLayout())
        collectionView.backgroundColor = KQColor.bg
        collectionView.alwaysBounceVertical = true
        collectionView.dataSource = self
        collectionView.delegate = self
        collectionView.register(ChatGalleryTileCell.self, forCellWithReuseIdentifier: ChatGalleryTileCell.reuseIdentifier)
        collectionView.register(ChatGalleryRowCell.self, forCellWithReuseIdentifier: ChatGalleryRowCell.reuseIdentifier)
        collectionView.register(ChatGalleryDayHeader.self,
                                forSupplementaryViewOfKind: UICollectionElementKindSectionHeader,
                                withReuseIdentifier: ChatGalleryDayHeader.reuseIdentifier)
        collectionView.accessibilityIdentifier = "chat.gallery.items"
        view.addSubview(collectionView)
    }

    func createEmptyLabel() {
        emptyLabel.text = String(localized: "attachments_empty")
        emptyLabel.font = KQFont.font(.body)
        emptyLabel.adjustsFontForContentSizeCategory = true
        emptyLabel.textColor = KQColor.ink2
        emptyLabel.textAlignment = .center
        emptyLabel.numberOfLines = 0
        emptyLabel.isHidden = true
        emptyLabel.accessibilityIdentifier = "chat.gallery.empty"
        view.addSubview(emptyLabel)
    }

    func installConstraints() {
        tabs.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x8)
            $0.leading.trailing.equalTo(view.safeAreaLayoutGuide).inset(KQSpace.x16)
            // As tall as its options, the list taking the rest of the screen.
            $0.height.equalTo(0).priority(1)
        }
        collectionView.snp.makeConstraints {
            $0.top.equalTo(tabs.snp.bottom).offset(KQSpace.x4)
            $0.leading.trailing.bottom.equalToSuperview()
        }
        emptyLabel.snp.makeConstraints {
            $0.centerY.equalTo(collectionView)
            $0.leading.trailing.equalTo(view.safeAreaLayoutGuide).inset(KQSpace.x24)
        }
    }

    /// Three tiles to a row, 3 apart, for Photos and videos, the newest day the kit's mosaic; one row the width of the
    /// column for the others; each day under its mark.
    func makeLayout() -> UICollectionViewLayout {
        return UICollectionViewCompositionalLayout { [weak self] day, environment in
            let header = NSCollectionLayoutBoundarySupplementaryItem(
                layoutSize: NSCollectionLayoutSize(widthDimension: .fractionalWidth(1), heightDimension: .estimated(44)),
                elementKind: UICollectionElementKindSectionHeader, alignment: .top)
            let width = max(1, environment.container.effectiveContentSize.width - 2 * KQSpace.x16)
            let section: NSCollectionLayoutSection
            if let mosaic = self?.mosaic(ofDay: day, width: width, scale: environment.traitCollection.displayScale) {
                section = NSCollectionLayoutSection(group: mosaic)
            }
            else if (self?.shownTab ?? .media) == .media {
                let gap = KQSpacing.mediaGap
                let columns = CGFloat(ChatGalleryLayout.columns)
                let side = ((width - gap * (columns - 1)) / columns).rounded(.down)
                let item = NSCollectionLayoutItem(layoutSize: NSCollectionLayoutSize(widthDimension: .absolute(side),
                                                                                     heightDimension: .absolute(side)))
                let group = NSCollectionLayoutGroup.horizontal(
                    layoutSize: NSCollectionLayoutSize(widthDimension: .fractionalWidth(1), heightDimension: .absolute(side)),
                    subitem: item, count: ChatGalleryLayout.columns)
                group.interItemSpacing = .fixed(gap)
                section = NSCollectionLayoutSection(group: group)
                section.interGroupSpacing = gap
            }
            else {
                let size = NSCollectionLayoutSize(widthDimension: .fractionalWidth(1), heightDimension: .estimated(64))
                let group = NSCollectionLayoutGroup.vertical(layoutSize: size, subitems: [NSCollectionLayoutItem(layoutSize: size)])
                section = NSCollectionLayoutSection(group: group)
            }
            section.contentInsets = NSDirectionalEdgeInsets(top: 0, leading: KQSpace.x16, bottom: KQSpace.x8,
                                                            trailing: KQSpace.x16)
            section.boundarySupplementaryItems = [header]
            return section
        }
    }

    /// KHANDAQ (redesign v2, C05): the newest day of Photos and videos as one group, each tile in its place of the
    /// mosaic; nil for a day that is a plain grid and for the rows of the other tabs.
    func mosaic(ofDay day: Int, width: CGFloat, scale: CGFloat) -> NSCollectionLayoutGroup? {
        let places = self.places(ofDay: day)
        guard shownTab == .media, places.contains(where: { $0.rows > 1 }) else {
            return nil
        }
        let frames = ChatGalleryLayout.frames(of: places, width: width, scale: scale)
        let size = NSCollectionLayoutSize(widthDimension: .fractionalWidth(1),
                                          heightDimension: .absolute(frames.map { $0.maxY }.max() ?? 0))
        return NSCollectionLayoutGroup.custom(layoutSize: size) { _ in
            frames.map { NSCollectionLayoutGroupCustomItem(frame: $0) }
        }
    }

    /// Where the tiles of a day stand; the days go newest first.
    func places(ofDay day: Int) -> [ChatGalleryLayout.Place] {
        return shown.indices.contains(day) ? ChatGalleryLayout.places(count: shown[day].items.count, newest: day == 0) : []
    }

    @objc func tabChanged() {
        let all = ChatGallery.Tab.allCases
        choose(all.indices.contains(tabs.selectedIndex) ? all[tabs.selectedIndex] : .media)
    }

    func choose(_ tab: ChatGallery.Tab) {
        guard tab != shownTab else {
            return
        }
        shownTab = tab
        arrange()
        collectionView.collectionViewLayout.invalidateLayout()
        collectionView.setContentOffset(CGPoint(x: 0, y: -collectionView.adjustedContentInset.top), animated: false)
    }
}

// MARK: - Reading

private extension ChatAttachmentsController {
    /// The chat's file messages, followed: what comes, changes or goes reads again.
    func follow() {
        messagesToken?.invalidate()
        let messages = submanagerObjects.messages(predicate: ChatGalleryReading.predicate(chatId: chatId, isGroup: isGroup))
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: true))
        self.messages = messages
        messagesToken = messages.addNotificationBlock { [weak self] _ in
            self?.readSoon()
        }
    }

    func observe() {
        let center = NotificationCenter.default
        // A member hidden or shown again (GRP-09): the rows the group's log shows change.
        observers.append(center.addObserver(forName: .airLocalStoreDidChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.isGroup else {
                return
            }
            self.follow()
            self.readSoon()
        })
        // Section 7, item 2: the lock asks for the PIN: the gallery and what it opened close.
        observers.append(center.addObserver(forName: .khandaqLockDidEngage, object: nil, queue: .main) { [weak self] _ in
            self?.closeForTheLock()
        })
        observers.append(center.addObserver(forName: .chatVoiceMessagePlayerStateDidChange, object: nil,
                                            queue: .main) { [weak self] _ in
            self?.refreshPlaying()
        })
    }

    /// One read for changes that come together, at most one every readEvery.
    func readSoon() {
        pendingRead?.cancel()
        var delay = ChatAttachmentsController.quietTime
        if let last = lastReadAt {
            delay = max(delay, ChatAttachmentsController.readEvery - Date().timeIntervalSince(last))
        }
        let work = DispatchWorkItem { [weak self] in
            self?.read()
        }
        pendingRead = work
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
    }

    /// Reads the chat's files: their rows here, the files on this device on the worker.
    func read() {
        pendingRead = nil
        guard !chat.isInvalidated else {
            closeForTheChat()
            return
        }
        guard let messages = messages else {
            return
        }
        let now = Date()
        let nowMs = Int64((now.timeIntervalSince1970 * 1000).rounded(.down))
        lastReadAt = now
        let chat = self.chat
        let groups = submanagerGroups
        let rows = ChatGalleryReading.rows(messages, isGroup: isGroup, tray: trayIds(),
                                           hold: { KhandaqCommunity.fileHold(of: $0, in: chat) },
                                           previewOnly: isPreviewOnly,
                                           namesNobody: { ChatAttachmentsController.namesNobody($0, in: chat,
                                                                                                groups: groups) })
            .filter { $0.endMs == 0 || $0.endMs > nowMs }
        planEnd(ChatGalleryReading.nextEndMs(rows, nowMs: nowMs), nowMs: nowMs)
        generation += 1
        let generation = self.generation
        worker.async { [weak self] in
            let read = rows.map { ChatGalleryReading.entry($0) }
            DispatchQueue.main.async {
                guard let self = self, self.generation == generation else {
                    return
                }
                self.apply(read)
            }
        }
    }

    /// Section 2, item 2: the next end of an auto-delete among what is shown reads again at that moment.
    func planEnd(_ endMs: Int64?, nowMs: Int64) {
        endTimer?.invalidate()
        endTimer = nil
        guard let endMs = endMs else {
            return
        }
        let delay = TimeInterval(endMs - nowMs) / 1000 + 0.05
        let timer = Timer(timeInterval: max(0.05, delay), repeats: false) { [weak self] _ in
            guard let self = self else {
                return
            }
            self.follow()
            self.read()
        }
        RunLoop.main.add(timer, forMode: .commonModes)
        endTimer = timer
    }

    func apply(_ read: [ChatGalleryEntry]) {
        entries = read
        hasRead = true
        // A viewer or a player of an item that went closes with it (section 2, item 2).
        let ids = Set(read.map { $0.messageId })
        if let viewer = viewer, viewer.presentingViewController != nil, !viewerIds.isSubset(of: ids) {
            viewer.dismiss(animated: false)
        }
        arrange()
    }

    func arrange() {
        shown = ChatGalleryReading.sections(entries, tab: shownTab, now: now(), calendar: Calendar.current)
        collectionView.reloadData()
        emptyLabel.isHidden = !hasRead || !shown.isEmpty
    }

    func dayText(_ section: Int) -> String {
        guard shown.indices.contains(section),
              let date = Calendar.current.date(from: shown[section].day.day) else {
            return ""
        }
        return AirDayMark.text(for: date, now: now(), locale: AppLanguage.locale)
    }

    func entry(at indexPath: IndexPath) -> ChatGalleryEntry? {
        guard shown.indices.contains(indexPath.section),
              shown[indexPath.section].items.indices.contains(indexPath.item) else {
            return nil
        }
        return shown[indexPath.section].items[indexPath.item]
    }

    func refreshPlaying() {
        for cell in collectionView.visibleCells {
            guard let row = cell as? ChatGalleryRowCell, let id = row.messageId else {
                continue
            }
            let playing = ChatVoiceMessagePlayer.shared.state(for: id)?.isPlaying ?? false
            row.playButton.isPlaying = playing
            // KHANDAQ (APP-13 i4): said again under VoiceOver's focus, as in the conversation.
            ChatVoiceMessageView.relabel(row.playButton,
                                         String(localized: playing ? "air_voice_pause" : "air_voice_listen"))
        }
    }
}

// MARK: - A tap, and Show in chat

extension ChatAttachmentsController {
    /// What a tap on `entry` does (section 6).
    func act(on entry: ChatGalleryEntry) {
        switch entry.tap {
            case .view:
                openViewer(at: entry)
            case .open:
                openFile(entry)
            case .play:
                play(entry)
            case .message:
                guard let action = ChatGallery.inPlace(entry.state) else {
                    showInChat(entry.messageId)
                    return
                }
                act(action, on: entry)
        }
    }

    /// Section 6, item 5 (version 2): an item that is not here: its download starts where it stands, a file of Khandaq
    /// Community held here is shown, one on its way goes on; only Show in chat goes to its message.
    private func act(_ action: ChatGallery.InPlace, on entry: ChatGalleryEntry) {
        guard let message = submanagerObjects.object(withUniqueIdentifier: entry.messageId,
                                                     for: .messageAbstract) as? OCTMessageAbstract,
              !message.isInvalidated, !message.isOutgoing(), let file = message.messageFile else {
            return
        }
        switch action {
            case .wait:
                return
            case .show:
                // As its entry's Show (ChatGroupController.takeCommunityFile): the store does not change, so read now.
                KhandaqCommunity.take(message)
                read()
            case .download:
                download(message, file: file, entry: entry)
        }
    }

    /// The download its entry's Download or Download again starts, only with room for it here (docs/LARGE-FILES.md
    /// section 2): a person's file is accepted (ChatPrivateController.acceptIncomingFile; it waits for the person while
    /// they are away, and goes on by itself when they are back), a member's asked of its sender
    /// (ChatGroupController.memberFileFetch), not while its sender is away: its sender alone can send it, and the gallery
    /// says so. The item stands coming at once, its ring drawn, until the next read tells where it is.
    private func download(_ message: OCTMessageAbstract, file: OCTMessageFile, entry: ChatGalleryEntry) {
        if let words = AirFileLimits.noRoomText(name: file.fileName, sizeBytes: file.fileSize) {
            say(words)
            return
        }
        if isGroup {
            guard let groups = submanagerGroups else {
                showInChat(entry.messageId)
                return
            }
            guard ChatAttachmentsController.senderOnline(of: file, in: chat, groups: groups) else {
                // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): of a sender whose presence shows
                // approximately it does not say that they are offline: it waits for the connection.
                if ChatAttachmentsController.senderApproximate(of: file, in: chat, groups: groups) {
                    say(String(localized: "air_file_waits_connection"))
                    return
                }
                say(ChatAttachmentsController.senderOfflineWords(of: message, author: entry.author, in: chat,
                                                                 groups: groups))
                return
            }
            ChatGroupController.memberFileFetch(message, groups: groups, community: KhandaqCommunity.isCommunity(chat))()
            guard !message.isInvalidated, message.messageFile?.fileType == .loading else {
                // Not asked for (the core refused it): the item stands as the store has it.
                readSoon()
                return
            }
        }
        else {
            guard let files = submanagerFiles else {
                showInChat(entry.messageId)
                return
            }
            files.acceptFileTransfer(message) { [weak self] error in
                handleErrorWithType(.acceptIncomingFile, error: error as NSError)
                self?.readSoon()
            }
            if !personOnline() {
                say(String(localized: "air_file_waits_connection"))
            }
        }
        showComing(entry.messageId)
    }

    /// KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): whether `message` is a row of a
    /// group's history whose author nobody confirmed, which names nobody outside its bubble
    /// (AirGroupTranscript.withholdsAuthor). Without the group's manager nothing confirms a row the history brought.
    static func namesNobody(_ message: OCTMessageAbstract, in chat: OCTChat, groups: OCTSubmanagerGroups?) -> Bool {
        guard let groups = groups else {
            return message.groupHistorySync
        }
        return AirGroupTranscript.withholdsAuthor(of: message, in: chat, groups: groups)
    }

    /// What a tap on a member's file says while its sender is offline: the note of its entry
    /// (LargeFileRules.stoppedText), by `author`, the member as its item names them, or by "its sender" for a row
    /// nobody confirmed (namesNobody).
    static func senderOfflineWords(of message: OCTMessageAbstract, author: String?, in chat: OCTChat,
                                   groups: OCTSubmanagerGroups) -> String {
        guard !namesNobody(message, in: chat, groups: groups) else {
            return LargeFileRules.stoppedText(.senderOffline, sender: nil)
        }
        return LargeFileRules.stoppedText(.senderOffline,
                                          sender: author ?? String(localized: "air_group_author_unknown"))
    }

    /// KHANDAQ (PRS-02): whether the presence of the member who sent `file` shows approximately (OnlineSeenNow.member).
    static func senderApproximate(of file: OCTMessageFile, in chat: OCTChat, groups: OCTSubmanagerGroups) -> Bool {
        guard let key = file.groupSenderPubkey, !key.isEmpty, !chat.isInvalidated else {
            return false
        }
        return OnlineSeenNow.member(groups.onlineSeenOfMembers(in: chat)[key.uppercased()])
    }

    /// Whether the member who sent `file` is online in the group now, as the entry's note reads it.
    static func senderOnline(of file: OCTMessageFile, in chat: OCTChat, groups: OCTSubmanagerGroups) -> Bool {
        guard let key = file.groupSenderPubkey, !key.isEmpty,
              let peer = AirGroupMembers.peer(key: key, peerId: 0, in: chat, submanagerGroups: groups) else {
            return false
        }
        return groups.isGroupPeerOnline(withId: UInt32(bitPattern: peer.peerId), in: chat)
    }

    /// Whether a message to the person would arrive now (ChatPrivateController.isFriendOnline).
    private func personOnline() -> Bool {
        guard let friend = chat.friends.lastObject() as? OCTFriend, !friend.isInvalidated else {
            return false
        }
        return AirReach.friend(connection: friend.connectionStatus,
                               lastSeenOnlineInterval: friend.lastSeenOnlineInterval,
                               now: Date().timeIntervalSince1970,
                               selfLinkSettling: SelfConnectionTracker.friendLinksMayStillBeConnecting,
                               askedAt: AirLocalStore.shared.askedAt(publicKey: friend.publicKey),
                               checkingAfterReturn: ReturnCheck.shared.friendChecking(friend.friendNumber))
            .known(ownNode: AirSelfNetwork.state).isLive
    }

    /// The item of `messageId` drawn as coming from now, with what of it came, until the next read.
    private func showComing(_ messageId: String) {
        guard let index = entries.firstIndex(where: { $0.messageId == messageId }) else {
            return
        }
        entries[index] = entries[index].coming()
        arrange()
    }

    /// Words over the gallery, where the person is (a toast, as the conversation says them).
    private func say(_ words: String) {
        AirToast.show(words, in: view)
    }

    /// Section 6, item 7: the message in the conversation, brought up to the middle of the log and lit, as a hit of the
    /// global search: back to the conversation that stands under the gallery, or the conversation opens.
    func showInChat(_ messageId: String) {
        GlobalSearchScrollTarget.pending = (chatId, messageId)
        if let conversation = conversationUnder() {
            navigationController?.popToViewController(conversation, animated: true)
            return
        }
        guard let open = onOpenChat else {
            GlobalSearchScrollTarget.pending = nil
            return
        }
        open(chat)
    }

    /// The conversation of this chat under the gallery in its stack, if one stands there.
    func conversationUnder() -> UIViewController? {
        return navigationController?.viewControllers.last { controller in
            (controller as? ChatGalleryConversation)?.chat == chat
        }
    }

    /// What the viewer pages through (section 6, item 1): every photo and video of Photos and videos that is here, in
    /// the gallery's order (the newest day first, an album's items together in the album's order), an album's copies
    /// out.
    func viewerItems() -> [ChatGalleryEntry] {
        let media = shownTab == .media
            ? shown : ChatGalleryReading.sections(entries, tab: .media, now: now(), calendar: Calendar.current)
        var seen = Set<String>()
        return media.flatMap { $0.items }.filter { item in
            guard item.state == .here, item.path != nil, item.kind == .photo || item.kind == .video else {
                return false
            }
            guard let key = item.albumKey else {
                return true
            }
            return seen.insert("\(key)#\(item.albumIndex)").inserted
        }
    }

    private func openViewer(at entry: ChatGalleryEntry) {
        let all = viewerItems()
        // A copy of an album's item opens the item it copies.
        guard let start = all.firstIndex(where: { $0.messageId == entry.messageId })
                ?? all.firstIndex(where: { entry.albumKey != nil && $0.albumKey == entry.albumKey
                                      && $0.albumIndex == entry.albumIndex }) else {
            return
        }
        // "2 of 5" among the items of each album that are here, with the album's caption.
        var albumCounts: [String: Int] = [:]
        for item in all {
            if let key = item.albumKey {
                albumCounts[key, default: 0] += 1
            }
        }
        let albums = albumCounts.values.contains { $0 > 1 } ? albumLog() : .empty
        var albumPlaces: [String: Int] = [:]
        let friendName = (chat.friends.lastObject() as? OCTFriend)?.displayName ?? ""
        let items = all.compactMap { item -> GalleryItem? in
            guard let path = item.path else {
                return nil
            }
            var place: GalleryAlbumPlace?
            if let key = item.albumKey, let count = albumCounts[key], count > 1 {
                let number = (albumPlaces[key] ?? 0) + 1
                albumPlaces[key] = number
                place = GalleryAlbumPlace(place: number, count: count,
                                          caption: albums.album(containingRowWithId: item.messageId)?.captionText)
            }
            var shown = GalleryItem(url: URL(fileURLWithPath: path),
                                    isVideo: item.kind == .video,
                                    senderName: item.ours ? NameDisplay.clean(ownName) : (item.author ?? friendName),
                                    date: item.date,
                                    album: place,
                                    previewOnlyNote: item.previewOnly ? AirNewMemberHistory.previewOnly : nil)
            shown.messageId = item.messageId
            return shown
        }
        guard !items.isEmpty else {
            return
        }
        // Section 6, item 1: Share and nothing that acts on the message: no delegate, so no Forward and no Delete.
        let viewer = MediaGalleryViewController(items: items, startIndex: min(start, items.count - 1))
        self.viewer = viewer
        viewerIds = Set(items.compactMap { $0.messageId })
        present(viewer, animated: true, completion: nil)
    }

    /// The albums of the chat as the log reads them (MediaAlbumLog), for their captions.
    private func albumLog() -> MediaAlbumLog {
        let all = submanagerObjects.messages(predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chatId))
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
        return MediaAlbumLog.build(messages: all, isGroup: isGroup, nowMs: MediaAlbumMotion.shared.now(),
                                   withheld: { _ in false })
    }

    /// Section 6, item 2: a file opens in QuickLook, as from the log; a file of the open second space as a copy made now
    /// and removed with the viewer.
    private func openFile(_ entry: ChatGalleryEntry) {
        guard let path = entry.path else {
            showInChat(entry.messageId)
            return
        }
        let controller = QuickLookPreviewController()
        guard let opened = SpaceMedia.openCopy(path, holder: controller) else {
            return
        }
        let dataSource = AttachmentPreviewDataSource(url: URL(fileURLWithPath: opened), title: entry.name)
        controller.dataSourceStorage = dataSource
        controller.dataSource = dataSource
        previewDataSource = dataSource
        previewController = controller
        QuickLookPreviewController.present(controller, from: self)
    }

    /// Section 6, item 3: a voice note or an audio file plays in its row with the one player of the app; an audio file at
    /// its own speed.
    func play(_ entry: ChatGalleryEntry) {
        guard let path = entry.path else {
            showInChat(entry.messageId)
            return
        }
        ChatVoiceMessagePlayer.shared.togglePlayback(messageId: entry.messageId, filePath: path,
                                                     atOwnSpeed: entry.playsInRow)
        refreshPlaying()
    }

    /// Section 7, item 2: what the gallery opened closes, and the gallery with it: back to the conversation, or to the
    /// screen it was opened from where no conversation stands under it.
    func closeForTheLock() {
        presentedViewController?.dismiss(animated: false)
        guard let navigation = navigationController, navigation.viewControllers.contains(self) else {
            return
        }
        if let conversation = conversationUnder() {
            navigation.popToViewController(conversation, animated: false)
            return
        }
        guard let index = navigation.viewControllers.firstIndex(of: self), index > 0 else {
            return
        }
        navigation.popToViewController(navigation.viewControllers[index - 1], animated: false)
    }

    /// Section 2, item 5: the chat went (deleted, its contact removed, the group deleted).
    func closeForTheChat() {
        messagesToken?.invalidate()
        messagesToken = nil
        presentedViewController?.dismiss(animated: false)
        guard let navigation = navigationController, let index = navigation.viewControllers.firstIndex(of: self),
              index > 0 else {
            return
        }
        navigation.popToViewController(navigation.viewControllers[index - 1], animated: true)
    }

    /// Show in chat for the screen reader (section 6, item 6).
    func showInChatAction(for entry: ChatGalleryEntry) -> UIAccessibilityCustomAction {
        let messageId = entry.messageId
        return UIAccessibilityCustomAction(name: String(localized: "chat_gallery_show_in_chat")) { [weak self] _ in
            self?.showInChat(messageId)
            return true
        }
    }
}

// MARK: - The items

extension ChatAttachmentsController: UICollectionViewDataSource, UICollectionViewDelegate {
    func numberOfSections(in collectionView: UICollectionView) -> Int {
        return shown.count
    }

    func collectionView(_ collectionView: UICollectionView, numberOfItemsInSection section: Int) -> Int {
        return shown.indices.contains(section) ? shown[section].items.count : 0
    }

    func collectionView(_ collectionView: UICollectionView, cellForItemAt indexPath: IndexPath) -> UICollectionViewCell {
        let day = dayText(indexPath.section)
        let items = shown[indexPath.section].items
        let entry = items[indexPath.item]
        if shownTab == .media {
            let cell = collectionView.dequeueReusableCell(withReuseIdentifier: ChatGalleryTileCell.reuseIdentifier,
                                                          for: indexPath) as! ChatGalleryTileCell
            let corners = ChatGalleryLayout.corners(
                index: indexPath.item, in: places(ofDay: indexPath.section),
                rightToLeft: collectionView.effectiveUserInterfaceLayoutDirection == .rightToLeft)
            cell.configure(entry, corners: corners, day: day)
            cell.accessibilityCustomActions = [showInChatAction(for: entry)]
            return cell
        }
        let cell = collectionView.dequeueReusableCell(withReuseIdentifier: ChatGalleryRowCell.reuseIdentifier,
                                                      for: indexPath) as! ChatGalleryRowCell
        let playing = ChatVoiceMessagePlayer.shared.state(for: entry.messageId)?.isPlaying ?? false
        cell.configure(entry, first: indexPath.item == 0, last: indexPath.item == items.count - 1, day: day,
                       playing: playing)
        cell.onPlay = { [weak self] in
            self?.play(entry)
        }
        cell.accessibilityCustomActions = [showInChatAction(for: entry)]
        return cell
    }

    func collectionView(_ collectionView: UICollectionView, viewForSupplementaryElementOfKind kind: String,
                        at indexPath: IndexPath) -> UICollectionReusableView {
        let header = collectionView.dequeueReusableSupplementaryView(ofKind: kind,
                                                                     withReuseIdentifier: ChatGalleryDayHeader.reuseIdentifier,
                                                                     for: indexPath) as! ChatGalleryDayHeader
        header.dayLabel.text = dayText(indexPath.section)
        return header
    }

    func collectionView(_ collectionView: UICollectionView, didSelectItemAt indexPath: IndexPath) {
        collectionView.deselectItem(at: indexPath, animated: true)
        guard let entry = entry(at: indexPath) else {
            return
        }
        act(on: entry)
    }

    /// Section 6, item 6: a long press, and the context menu of a keyboard, offer Show in chat, and nothing else.
    func collectionView(_ collectionView: UICollectionView, contextMenuConfigurationForItemAt indexPath: IndexPath,
                        point: CGPoint) -> UIContextMenuConfiguration? {
        guard let entry = entry(at: indexPath) else {
            return nil
        }
        let messageId = entry.messageId
        return UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { [weak self] _ in
            let show = UIAction(title: String(localized: "chat_gallery_show_in_chat"),
                                image: UIImage(systemName: "text.bubble")) { _ in
                self?.showInChat(messageId)
            }
            return UIMenu(title: "", children: [show])
        }
    }
}

/// KHANDAQ (MED-29): a conversation the gallery goes back to for Show in chat: that of a person and that of a group.
protocol ChatGalleryConversation: AnyObject {
    var chat: OCTChat { get }
}

extension ChatPrivateController: ChatGalleryConversation {}
extension ChatGroupController: ChatGalleryConversation {}

/// KHANDAQ (MED-29): the title of the gallery at the bar's leading side, Attachments with the chat's name under it, in
/// the look of the bar's title (AirBarTitle). The group's Members has it too, with the line of the counts under it
/// (AirGroupDossierController.membersOnly).
final class ChatGalleryTitleView: UIView {
    let title = UILabel()
    let subtitle = UILabel()

    init() {
        super.init(frame: .zero)
        // KHANDAQ (task 56, APP-15 level 2b): on a person's bars the title bar-ink over bar-ink-2.
        title.font = KQFont.unscaled(.title)
        title.textColor = KQColor.bar(.barInk, or: KQColor.ink)
        subtitle.font = KQFont.unscaled(.caption)
        subtitle.textColor = KQColor.bar(.barInk2, or: KQColor.ink2)
        subtitle.accessibilityIdentifier = "chat.gallery.chat.name"
        for label in [title, subtitle] {
            label.textAlignment = .natural
            label.numberOfLines = 1
            label.lineBreakMode = .byTruncatingTail
            label.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        }
        let stack = UIStackView(arrangedSubviews: [title, subtitle])
        stack.axis = .vertical
        stack.alignment = .leading
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.leading.centerY.equalToSuperview()
            $0.trailing.lessThanOrEqualToSuperview()
        }
        // The bar's items come before the title: it gives way to them and takes the room left (AirBarTitle).
        setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        setContentHuggingPriority(.defaultLow, for: .horizontal)
        // One header for VoiceOver, its two lines read together: "Members, 9 members, 4 online", by the identifier of
        // the bar's titles (AirBarTitle).
        isAccessibilityElement = true
        accessibilityIdentifier = AirBarTitle.identifier
    }

    /// A header, as the system's title is, whatever is set on the view after (AirBarTitle's label).
    override var accessibilityTraits: UIAccessibilityTraits {
        get {
            return super.accessibilityTraits | UIAccessibilityTraitHeader
        }
        set {
            super.accessibilityTraits = newValue
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var accessibilityLabel: String? {
        get {
            let lines = [title.text, subtitle.text].compactMap { $0 }.filter { !$0.isEmpty }
            return lines.isEmpty ? nil : lines.joined(separator: SpokenJoin.current.parts)
        }
        set {}
    }

    /// All the width the bar can give between its items: as wide as the bar it stands in, as AirBarTitle asks it (a
    /// number of the bar's own size, not UILayoutFittingExpandedSize, whose millions of points went into the bar's
    /// layout engine; the members' screen has items at the bar's end); out of a bar, as wide as its words.
    /// As tall as its two lines (BarTitleHeight): with no height the bar gave it 0 points, and VoiceOver did not reach it.
    override var intrinsicContentSize: CGSize {
        let words = max(title.intrinsicContentSize.width, subtitle.intrinsicContentSize.width)
        return CGSize(width: max(barWidth, ceil(words)), height: lineHeight)
    }

    /// The width of the bar the title stands in, 0 out of a bar.
    private var barWidth: CGFloat = 0
    /// The height of its two lines (BarTitleHeight), by their fonts, reckoned once (AirBarTitle).
    private let lineHeight = BarTitleHeight.of(fonts: [KQFont.unscaled(.title), KQFont.unscaled(.caption)])

    override func didMoveToWindow() {
        super.didMoveToWindow()
        followBarWidth()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        followBarWidth()
    }

    private func followBarWidth() {
        var view = superview
        while let current = view, !(current is UINavigationBar) {
            view = current.superview
        }
        let width = window == nil ? 0 : ceil((view as? UINavigationBar)?.bounds.width ?? 0)
        guard width != barWidth else {
            return
        }
        barWidth = width
        invalidateIntrinsicContentSize()
    }
}

/// A one-item QuickLook source: the gallery opens exactly what was tapped.
private final class AttachmentPreviewDataSource: NSObject, QuickLookPreviewControllerDataSource {
    // Required by the protocol so the controller can be reached back from its source.
    weak var previewController: QuickLookPreviewController?

    private let item: AttachmentPreviewItem

    init(url: URL, title: String) {
        item = AttachmentPreviewItem(url: url, title: title)
        super.init()
    }

    func numberOfPreviewItems(in controller: QLPreviewController) -> Int {
        return 1
    }

    func previewController(_ controller: QLPreviewController, previewItemAt index: Int) -> QLPreviewItem {
        return item
    }
}

private final class AttachmentPreviewItem: NSObject, QLPreviewItem {
    @objc var previewItemURL: URL?
    @objc var previewItemTitle: String?

    init(url: URL, title: String?) {
        previewItemURL = url
        previewItemTitle = title
    }
}
