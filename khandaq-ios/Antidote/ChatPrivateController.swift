
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import AVFoundation
import CoreLocation
import ImageIO
import SnapKit
import MobileCoreServices
import os

private struct Constants {
    static let MessagesPortionSize = 50

    static let InputViewTopOffset: CGFloat = 50.0

    static let NewMessageViewAllowedDelta: CGFloat = 20.0
    static let NewMessageViewEdgesOffset: CGFloat = 5.0
    static let NewMessageViewTopOffset: CGFloat = -KQSpace.x12
    static let NewMessageViewAnimationDuration = 0.2

    static let ResetPanAnimationDuration = 0.3

    static let MaxInlineImageSide: CGFloat = LoadingImageView.Constants.ImageButtonSize * UIScreen.main.scale
}

protocol ChatPrivateControllerDelegate: class {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController)
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController)
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool)
    func chatPrivateControllerShowQuickLookController(
            _ controller: ChatPrivateController,
            dataSource: QuickLookPreviewControllerDataSource,
            selectedIndex: Int)
    // KHANDAQ (Figma): tapping the chat header opens the friend profile.
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend)
    // KHANDAQ (user request 17.08): everything sent in this chat, split into files / audio / voice.
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat)
    // KHANDAQ (redesign stage 2): "Remove" in the dossier, confirmed. The coordinator closes the
    // conversation first and removes the contact once it is off screen (AirContactRemoval).
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend)
}

class ChatPrivateController: PortraitChatController {
    /// KHANDAQ (APP-13 i12, docs/SPOKEN.md section 5): what the tray's actions tell a screen reader goes through here;
    /// the tests listen.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }

    let chat: OCTChat

    fileprivate weak var delegate: ChatPrivateControllerDelegate?

    var isActiveLocationSharingChat: Bool {
        AppDelegate.location_sharing_contact_pubkey == friend?.publicKey
    }
    fileprivate let theme: Theme
    /// KHANDAQ (17.12.2026): optional, never unwrapped. The screen can outlive the profile's manager (a space closed,
    /// a log out), and a redraw then read a submanager of chats that had gone: the tray, "Unexpectedly found nil".
    fileprivate weak var submanagerChats: OCTSubmanagerChats?
    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!
    fileprivate weak var submanagerFiles: OCTSubmanagerFiles!
    fileprivate weak var submanagerUser: OCTSubmanagerUser!
    /// KHANDAQ (inbox #81): the groups, for where the person is online while their own link is down.
    fileprivate weak var submanagerGroups: OCTSubmanagerGroups?

    fileprivate let messages: Results<OCTMessageAbstract>
    /// KHANDAQ (TF 143033): where the rows' messages are found again by id (drawnEntry(of:), pickedEntries()).
    override var logMessages: Results<OCTMessageAbstract>? {
        return messages
    }
    /// KHANDAQ (inbox #10, 27.11): a reply to a message deleted here says so.
    fileprivate lazy var deletedReplyTargets = ChatDeletedReplyTargets(chat: chat, submanagerChats: submanagerChats)
    fileprivate var messagesToken: RLMNotificationToken?
    /// KHANDAQ (task 19 B): the jump buttons of the marks of the chat list, and what is seen of them.
    var badgeJumps: ChatBadgeJumps?
    fileprivate var visibleMessages: Int {
        didSet {
            displayMapCache = nil
        }
    }
    // KHANDAQ (Figma): first unread incoming message captured on open (before updateLastReadDate
    // marks everything read) — its cell shows the "Непрочитанные сообщения" band and the chat opens
    // scrolled to it. Shared with groups since ideas 1 (AirUnreadBand).
    fileprivate var unreadBand = AirUnreadBand.none
    /// KHANDAQ (inbox #123): opened now, the chat goes back where it was left once nothing else leads it (one shot,
    /// ResumePlaceTable); nil once done.
    fileprivate var resumePlacePending: ResumePlace.Place? = nil
    /// KHANDAQ (inbox #123): the place put back, held a moment against the layout that follows it (the rows measured
    /// after a load move the log under them, as settleOnNewestRow says of the end); nil once the person moves the log.
    fileprivate var resumeHeld: ResumePlace.Place? = nil
    /// KHANDAQ (inbox #123): the messages of others that came below while the end was not in view, by id.
    fileprivate var newBelow = Set<String>()
    /// KHANDAQ (inbox #123): their count over the down button.
    fileprivate var newBelowBadge: AirCountBadge?
    /// KHANDAQ (02.12.2026, inbox #104): the band again once the conversation was off the screen and is back.
    fileprivate lazy var absenceMark = AirAbsenceMark(host: self)
    /// KHANDAQ (APP-13 i14): what VoiceOver is told of a message of the person's that comes while the conversation is
    /// in front (sayWhatCame).
    fileprivate lazy var speech = AirChatSpeech { [weak self] in
        return self?.speechInFront ?? false
    }
    /// KHANDAQ (APP-13 i17): VoiceOver's focus on Retry of a text not sent, waiting for the text to show again
    /// (followRetryFocus).
    fileprivate let retryFocus = AirRetryFocus()
    // KHANDAQ: message search in 1:1 chats (parity with groups) — filters the list to matches.
    fileprivate var messageSearchQuery = "" {
        didSet {
            // KHANDAQ (inbox #123): a search that filters the log hides the down button, and gives it back.
            if messageSearchQuery.isEmpty != oldValue.isEmpty {
                downButtonStateChanged()
            }
        }
    }
    fileprivate var messageSearchController: UISearchController?
    /// KHANDAQ (inbox #53, 29.11.2026): the steps through the matches, in the place of the field while the search is open.
    fileprivate let searchStepper = ChatSearchStepper()

    fileprivate let friend: OCTFriend?
    fileprivate var friendToken: RLMNotificationToken?
    /// KHANDAQ (inbox #81): the group where the person is online while their own link is down (AirContactInGroup), read
    /// when they, the groups or our own node change; nil when there is none.
    fileprivate var onlineInGroupName: String?
    /// KHANDAQ (task 19A, PWR-02): the person's photo as last decoded, and the bytes it came from: a change of the person
    /// (typing, a link up or down) decodes it no more (personPhoto).
    fileprivate var decodedPhoto: (data: Data, image: UIImage)?

    fileprivate let imageCache = NSCache<AnyObject, AnyObject>()
    fileprivate let mediaPixelSizeCache = NSCache<NSString, NSValue>()
    /// KHANDAQ (media albums): the albums of the log (refreshAlbumLog), and the check of the moment one turns quiet.
    fileprivate var albumLog = MediaAlbumLog.empty
    /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the lines of the forwarded files of the log.
    fileprivate var lineLog = ForwardLineLog.empty
    fileprivate var albumQuietTimer: Timer?
    /// KHANDAQ (task 48 A): whether the changes of the log heard since its albums and lines were last read may have
    /// changed them (albumsMayHaveChanged), and how many times they were read (refreshAlbumLog).
    fileprivate var albumGate = AlbumLogGate()
    private(set) var albumReadings = 0
    fileprivate var voicePlayerObserver: NSObjectProtocol?
    /// KHANDAQ (task 29, docs/PLAY-NEXT.md): voice notes and circles of this log play one after another.
    fileprivate var playNext: PlayNextChain?

    fileprivate let timeFormatter: DateFormatter
    fileprivate let dateFormatter: DateFormatter

    fileprivate var audioButton: UIBarButtonItem!
    fileprivate var videoButton: UIBarButtonItem!
    // KHANDAQ (redesign stage 3, E9): waiting for an offline person before a call (requestCall).
    fileprivate var callWaiting: AirCallWaitingController?
    fileprivate var callWaitingVideo = false
    fileprivate var callWaitingTimer: Timer?

    fileprivate var titleView: ChatPrivateTitleView!
    fileprivate var tableView: UITableView?
    fileprivate var typingHeaderView: ChatTypingHeaderView!
    // KHANDAQ design (Figma): end-to-end encryption notice card shown at the top of an empty chat.
    fileprivate var encryptionBanner: UIView!
    fileprivate var newMessagesView: UIView!
    // KHANDAQ design (Figma): Telegram-style floating day chip ("Today", "Yesterday" or the date) that
    // surfaces while scrolling and reflects the date of the topmost visible message, then fades out.
    // KHANDAQ (inbox #178): the one a group has too (AirFloatingDay).
    let floatingDay = AirFloatingDay()
    // KHANDAQ (#178): while the subtitle shows an offline state ("connecting…"/"last seen…"), no
    // Realm update fires if the friend stays offline — refresh it periodically so the
    // post-reconnect grace window lapses back to "last seen" and relative times stay fresh.
    // KHANDAQ (task 10, power P3): stops while the app is in the background.
    fileprivate var presenceRefreshTimer: ForegroundTimer?
    fileprivate var chatInputView: ChatInputView!
    fileprivate(set) var editMessagesToolbar: ChatSelectBar!

    // KHANDAQ (redesign stage 2): the parts of the conversation in the "Air conversation" extension at
    // the end of this file. Under the header: the pinned strip; between the log and the field: the refused messages
    // and the "On its way" tray; over everything: the dossier. The person's presence is the line under the name in
    // the title (task 19A).
    fileprivate var topStack: UIStackView!
    /// KHANDAQ (0.2.57): over the pinned strip, the band of no network (AirNetworkNotice).
    fileprivate var networkBand: AirNetworkBandView!
    fileprivate var pinnedStrip: AirPinnedStripView!
    /// KHANDAQ (inbox #110): the pins of this chat and the one the strip shows, the latest when the chat opens.
    fileprivate var pins = ChatPins()
    fileprivate var bottomStack: UIStackView!
    fileprivate var failedList: AirFailedListView!
    fileprivate var trayView: AirTrayView!
    /// The room between the strips under the header and the field, shared by the log and the strips under it.
    fileprivate let stripsRoom = UILayoutGuide()
    /// At the accessibility text sizes the strips under the log take at most half of `stripsRoom`.
    fileprivate var stripsHalfConstraint: Constraint?
    fileprivate var isKeyboardUp = false
    fileprivate var dossierView: AirDossierView?
    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5.1): Info of the row of the chat opened it: the dossier opens as it
    /// shows.
    fileprivate var openDossierOnAppear = false
    /// KHANDAQ (redesign v2, C07): New call of the Calls tab places an audio call once the conversation is shown.
    fileprivate var startsAudioCallOnAppear = false
    fileprivate var searchButton: UIBarButtonItem!
    fileprivate var filesButton: UIBarButtonItem?
    /// The entries of the tray, oldest first, by the id of each message's first row.
    fileprivate var trayIds: [String] = []
    /// KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): every row of each entry's message, by the entry's id.
    fileprivate var trayMembers: [String: [String]] = [:]
    /// The rows of the messages in the tray; the log leaves them out.
    fileprivate var trayHiddenIds = Set<String>()
    /// KHANDAQ (redesign v2, MED-29): the rows of the tray, which the chat's gallery leaves out as the log does.
    var trayHeldIds: Set<String> {
        return trayHiddenIds
    }
    fileprivate var isTrayDeparting = false
    fileprivate var needsTrayRefresh = false
    /// Changes of the messages that came while the tray was emptying into the log; applied once it folded.
    fileprivate var needsLogReload = false
    /// A progress listener for each transfer the stall watcher follows, besides the bridge of its row: a
    /// row scrolled out of sight lets its bridge go, and the silence after that is no stall.
    fileprivate var stallListeners: [String: ChatProgressBridge] = [:]
    /// KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): the videos of the person asked for before their bytes; a screen
    /// reader hears when one is all here, while its bubble is on the screen. None opens by itself.
    fileprivate let videosAskedFor = TheirVideosAskedFor()
    /// What the open dossier shows, so it is rebuilt only when that changes.
    fileprivate var dossierSignature = ""
    /// KHANDAQ (the audit of MSG-34, 2e): the read of the dossier once the minute of our waiting change is over.
    fileprivate var autoDeleteMinute: DispatchWorkItem?
    /// Bumped whenever the rows of the log change without the loaded window changing.
    fileprivate var displayGeneration = 0
    /// Storage index of every row of the log; a nil map means each loaded message has its own row.
    fileprivate var displayMapCache: (key: DisplayMapKey, map: [Int]?)?
    /// KHANDAQ (QA 2026-11-13): `messages.count` when the table last read its rows, a row or a height.
    /// The Results are live, so the table can draw a message before Realm delivers the change that adds
    /// it; inserting that row again then draws the message twice. On a phone with TestFlight 1.4.33
    /// (142994) a link shared to a long chat stood twice: a stale copy with one tick above the delivered
    /// one, until the next reload.
    fileprivate var tableReadMessageCount: Int?
    /// What each of our messages showed the last time it was drawn, so a change of state cross-fades.
    fileprivate var statusMemory: [String: AirEntryStatus] = [:]
    /// The messages that rise into the log as their rows appear.
    fileprivate let arrivals = AirArrivals()
    /// KHANDAQ (task 48): the heights the log guesses for its rows, as they were shown or as their words take them.
    fileprivate let rowHeights = AirRowHeights(tiles: false)
    fileprivate var wasFriendOnline: Bool?
    /// KHANDAQ (0.2.57): the person's seen watermark the marks were last drawn with.
    fileprivate var shownSeenWatermark: TimeInterval?
    /// KHANDAQ (0.2.57): the conversation is on screen, from viewDidAppear to viewWillDisappear.
    fileprivate var isConversationOnScreen = false
    fileprivate var airObservers: [NSObjectProtocol] = []
    /// KHANDAQ (MED-14): the entry of a video of ours being made smaller, at the end of the log (ChatLogEnd).
    let preparationEntry = VideoPreparationEntryView()

    fileprivate struct DisplayMapKey: Equatable {
        let loaded: Int
        let total: Int
        let query: String
        let generation: Int
    }

    fileprivate var chatInputViewManager: ChatInputViewManager!
    let replyController = ChatReplyController()
    /// KHANDAQ (28.11.2026): a message of yours edited in the field (createInputView).
    fileprivate var messageEditor: ChatMessageEditor!

    fileprivate var tableViewTapGestureRecognizer: UITapGestureRecognizer!
    /// KHANDAQ (MSG-45, task 52): the double tap that puts the double-tap reaction on a message (QuickReactionTaps).
    fileprivate var quickReactionTaps: QuickReactionTaps?
    /// KHANDAQ (0.2.65): the flick toward the end edge that leaves the conversation from anywhere on it.
    fileprivate var flickBack: ChatFlickBack?

    fileprivate var tableViewToChatInputConstraint: Constraint!
    /// The log down to the steps of an open search, instead of tableViewToChatInputConstraint (pinLogBottom).
    fileprivate var tableViewToSearchStepsConstraint: Constraint!
    fileprivate var typingViewToChatInputConstraint: Constraint!

    fileprivate var newMessageViewTopConstraint: Constraint?

    fileprivate var newMessagesViewVisible = false
    /// KHANDAQ (29.11.2026, the way back from a quote, as in Telegram): the replies whose quote was tapped; the button
    /// down takes the log back to them first, and is named so (newMessagesViewGoesBack).
    fileprivate let replyReturns = ReplyReturnStack()
    fileprivate var newMessagesViewGoesBack = false

    /// Index path for cell with UIMenu presented.
    fileprivate var selectedMenuIndexPath: IndexPath?

    /// KHANDAQ (#192): Telegram-style floating reaction bar shown above the message on long-press.
    fileprivate let reactionPopup = ChatReactionPopup()
    /// KHANDAQ (01.12.2026): where Copy Link of the menu puts the link; a test gives a pasteboard of its own.
    var menuPasteboard = AppPasteboard.current

    fileprivate let showKeyboardOnAppear: Bool
    fileprivate var disableNextInputViewAnimation = false

    init(theme: Theme, chat: OCTChat, submanagerChats: OCTSubmanagerChats, submanagerObjects: OCTSubmanagerObjects, submanagerFiles: OCTSubmanagerFiles, submanagerUser: OCTSubmanagerUser, submanagerGroups: OCTSubmanagerGroups? = nil, delegate: ChatPrivateControllerDelegate, showKeyboardOnAppear: Bool = false) {
        self.theme = theme
        self.chat = chat
        self.friend = chat.friends.lastObject() as? OCTFriend
        self.submanagerChats = submanagerChats
        self.submanagerObjects = submanagerObjects
        self.submanagerFiles = submanagerFiles
        self.submanagerUser = submanagerUser
        self.submanagerGroups = submanagerGroups
        self.delegate = delegate
        self.showKeyboardOnAppear = showKeyboardOnAppear

        // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.8): without the messages past their end, whether they went yet or not.
        let predicate = AutoDeleteSweeper.shown(NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
        // KHANDAQ (#H5): sort by sortTimestamp (sender send-time, clamped), NOT dateInterval (local
        // arrival). A late/offline-flushed message then lands in its true chronological slot — matching
        // its displayed time — and the order is identical across devices.
        // KHANDAQ (0.2.56): then by arrival: the parts of a long text share their whole-second send time.
        self.messages = submanagerObjects.messages(predicate: predicate)
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
        self.visibleMessages = Constants.MessagesPortionSize

        self.timeFormatter = DateFormatter(type: .time)
        self.dateFormatter = DateFormatter()
        dateFormatter.dateFormat = "MMMdd"

        super.init()

        edgesForExtendedLayout = UIRectEdge()
        hidesBottomBarWhenPushed = true

        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6; the audit of MSG-34, 2l): a message of this chat went
        // at its end: a reply being written to it loses its bar, an edit of it ends; the field keeps the words; the
        // choice of Select lets it go.
        NotificationCenter.default.addObserver(
                self,
                selector: #selector(ChatPrivateController.autoDeleteRemovedMessages(_:)),
                name: .octAutoDeleteDidRemoveMessages,
                object: nil)
        NotificationCenter.default.addObserver(
                self,
                selector: #selector(ChatPrivateController.applicationDidBecomeActive),
                name: NSNotification.Name.UIApplicationDidBecomeActive,
                object: nil)
        // KHANDAQ (0.2.57): the PIN lock screen went away from over the conversation: it is seen now.
        NotificationCenter.default.addObserver(
                self,
                selector: #selector(ChatPrivateController.lockScreenDidHide),
                name: .khandaqLockScreenDidHide,
                object: nil)
        // KHANDAQ (task 14): photos and videos shared to this chat from another app open its send preview.
        NotificationCenter.default.addObserver(
                self,
                selector: #selector(ChatPrivateController.sharedMediaHanded),
                name: SharedMediaHandoff.didChange,
                object: nil)
        // KHANDAQ (the audit of MSG-34, 2e): what the book holds for this chat changed (our change taken, sent back,
        // waiting again): the row of the dossier and the header say it at once.
        NotificationCenter.default.addObserver(
                self,
                selector: #selector(ChatPrivateController.autoDeleteHeldChanged(_:)),
                name: .octAutoDeleteHeldDidChange,
                object: nil)

        NotificationCenter.default.addObserver(
                self,
                selector: #selector(ChatPrivateController.willShowMenuNotification(_:)),
                name: NSNotification.Name.UIMenuControllerWillShowMenu,
                object: nil)
        NotificationCenter.default.addObserver(
                self,
                selector: #selector(ChatPrivateController.willHideMenuNotification),
                name: NSNotification.Name.UIMenuControllerWillHideMenu,
                object: nil)

        // KHANDAQ: keep the voice player UI (play/pause icon + progress) in sync — without this the
        // 1:1 / Saved Messages voice cells never refreshed, so tapping play looked like it did nothing.
        voicePlayerObserver = NotificationCenter.default.addObserver(
                forName: .chatVoiceMessagePlayerStateDidChange,
                object: nil,
                queue: .main) { [weak self] notification in
            guard let self = self, self.mayHear() else {
                return
            }
            self.handleVoicePlayerStateChange(notification)
        }
    }

    /// KHANDAQ (task 31, the audit of MSG-34, 2l): what goes with a message of this chat at its end (section 7 rule 6).
    @objc fileprivate func autoDeleteRemovedMessages(_ note: Notification) {
        guard mayHear() else {
            return
        }
        messagesLeft(note.userInfo?[kOCTAutoDeleteRemovedIdentifiersKey] as? [String] ?? [])
    }

    /// KHANDAQ (task 31; 19.12.2026, the tray's Cancel sending): what goes with messages that left this chat, at their
    /// end or called off from the tray: a reply to one, the edit of one, which ends at once with the field keeping its
    /// words, and the choice of one.
    fileprivate func messagesLeft(_ gone: [String]) {
        guard !gone.isEmpty else {
            return
        }
        replyController.targetsGone(gone)
        messageEditor?.messagesGone(gone)
        forgetPicked(gone)
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
        autoDeleteMinute?.cancel()
        if let voicePlayerObserver = voicePlayerObserver {
            NotificationCenter.default.removeObserver(voicePlayerObserver)
        }
        LocationSharingCoordinator.shared.detach(controller: self)

        messagesToken?.invalidate()
        friendToken?.invalidate()
        presenceRefreshTimer?.invalidate()
        callWaitingTimer?.invalidate()
        // KHANDAQ (NOT-03): a wait that goes with this screen ends its wakes too (docs/WAKE.md W6).
        if callWaiting != nil {
            submanagerChats?.stopWakingForCall(in: chat)
        }
        airObservers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func loadView() {
        loadViewWithBackgroundColor(KQColor.surface)

        createTableView()
        createTableHeaderViews()
        createNewMessagesView()
        createFloatingDateView()
        createInputView()
        createEditMessageToolbar()
        createAirConversationViews()
        createEncryptionBanner()
        installConstraints()
        createBadgeJumps()
    }

    /// KHANDAQ (task 19 B, docs/DESIGN-chatlist-badges.md §5): the `@` and reaction buttons above the button to the end.
    private func createBadgeJumps() {
        guard let tableView = tableView, let objects = submanagerObjects else {
            return
        }
        let jumps = ChatBadgeJumps(chatId: chat.uniqueIdentifier,
                                   book: ChatBadgeBook.of(objects),
                                   tableView: tableView,
                                   messageIds: { [weak self] indexPath in
                                       return self?.badgeMessageIds(at: indexPath) ?? []
                                   },
                                   jump: { [weak self] message in
                                       return self?.scrollToMessageAndLight(message) ?? false
                                   },
                                   suspended: { [weak self] in
                                       guard let self = self else {
                                           return true
                                       }
                                       return self.tableView?.isEditing == true || self.searchStepper.isOpen
                                   })
        jumps.install(in: view, above: newMessagesView)
        badgeJumps = jumps
    }

    private func badgeMessageIds(at indexPath: IndexPath) -> [String] {
        guard let entry = messageEntryIfPresent(atDisplayIndex: indexPath.row) else {
            return []
        }
        let messages = self.messages
        return ChatBadgeLogRows.messageIds(ofRowAt: entry.storageIndex, message: entry.message, albumLog: albumLog,
                                           messageAt: { $0 >= 0 && $0 < messages.count ? messages[$0] : nil },
                                           isMergedCaption: { [weak self] in self?.isMergedCaptionRow(storageIndex: $0) ?? false },
                                           foldingRow: { [weak self] in self?.foldingRowStorageIndex(ofRowAt: $0) })
    }

    // KHANDAQ design (Figma): encryption-info card pinned to the top of an empty chat.
    // KHANDAQ (redesign stage 2): a quiet sunken note under the header, in the tokens of the system.
    // KHANDAQ (redesign v2, C03, client only): the kit's base card (AirKit.card: the paper at the corners of a card of
    // the phone, 16) on the log's ground, the nearest component.
    private func createEncryptionBanner() {
        let card = AirKit.card()
        card.isAccessibilityElement = true
        card.accessibilityIdentifier = "air.chat.encryption"

        let badgeLabel = UILabel()
        badgeLabel.text = String(localized: "chat_encryption_badge")
        badgeLabel.font = KQFont.font(.label, weight: 600)
        badgeLabel.adjustsFontForContentSizeCategory = true
        badgeLabel.textColor = KQColor.ink
        badgeLabel.numberOfLines = 0
        card.addSubview(badgeLabel)

        let info = UILabel()
        info.text = String(localized: "chat_encryption_info")
        info.font = KQFont.font(.caption)
        info.adjustsFontForContentSizeCategory = true
        info.textColor = KQColor.ink2
        info.numberOfLines = 0
        card.addSubview(info)

        card.accessibilityLabel = [badgeLabel.text, info.text].compactMap { $0 }
            .joined(separator: SpokenJoin.current.sentences)

        view.addSubview(card)
        encryptionBanner = card

        badgeLabel.snp.makeConstraints {
            $0.top.equalTo(card).offset(KQSpace.x12)
            $0.leading.trailing.equalTo(card).inset(KQSpace.x12)
        }
        info.snp.makeConstraints {
            $0.top.equalTo(badgeLabel.snp.bottom).offset(KQSpace.x4)
            $0.leading.trailing.equalTo(card).inset(KQSpace.x12)
            $0.bottom.equalTo(card).offset(-KQSpace.x12)
        }
        card.snp.makeConstraints {
            $0.top.equalTo(topStack.snp.bottom).offset(KQSpace.x8)
            $0.leading.trailing.equalTo(view).inset(KQSpace.x16)
        }
    }

    private func updateEncryptionBannerVisibility() {
        encryptionBanner?.isHidden = messages.count > 0
    }

    override func viewDidLoad() {
        super.viewDidLoad()

        // KHANDAQ (Figma): capture the first unread incoming message BEFORE viewWillAppear's
        // updateLastReadDate marks the chat read (AirUnreadBand, with the 2 s lead for a new chat).
        unreadBand = AirUnreadBand(messages: messages, lastRead: chat.lastReadDateInterval)
        // KHANDAQ (inbox #123, DESIGN-resume-position.md sections 3 and 4): open again, the chat keeps the place it is
        // left at, the app going to the background too; with nothing unread and no message to go to, it opens there.
        ResumePlaceStore.opened(chat: chat.uniqueIdentifier)
        let kept = ResumePlaceStore.place(forChat: chat.uniqueIdentifier)
        resumePlacePending = kept.atEnd ? nil : kept
        airObservers.append(NotificationCenter.default.addObserver(forName: .UIApplicationDidEnterBackground, object: nil,
                                                                   queue: .main) { [weak self] _ in
            guard let self = self, self.isConversationOnScreen, self.mayHear() else {
                return
            }
            self.keepReadingPlace()
        })
        playNext = PlayNextChain(screen: self)

        replyController.restorePending(forChatId: chat.uniqueIdentifier, theme: theme)
        // KHANDAQ (inbox #109, MSG-20): a reply to a picture quotes the caption the log shows under it.
        replyController.captionOf = { [weak self] message in
            return self?.captionShown(under: message)
        }
        addMessagesNotification()
        updateEncryptionBannerVisibility()
        // KHANDAQ (02.12.2026, inbox #104): made now, to hear the app go to the background; a touch anywhere in the
        // conversation is the person at work in it.
        let absenceMark = self.absenceMark
        view.addGestureRecognizer(AirTouchWatch { [weak absenceMark] in
            absenceMark?.touched()
        })

        createNavigationViews()
        addFriendNotification()
        if let tableView = tableView {
            let flickBack = ChatFlickBack(controller: self, view: tableView)
            flickBack.isCovered = { [weak self] in self?.reactionPopup.isVisible == true }
            self.flickBack = flickBack
        }
        // KHANDAQ (redesign stage 2): search waits behind the button in the header (searchButtonPressed).
        startAirConversation()
    }

    fileprivate func setupMessageSearch() {
        let searchController = UISearchController(searchResultsController: nil)
        searchController.obscuresBackgroundDuringPresentation = false
        searchController.searchResultsUpdater = self
        searchController.delegate = self
        searchController.searchBar.placeholder = String(localized: "group_messages_search_placeholder")
        // KHANDAQ (task 56, APP-15 level 2b): beside a person's bars the field stands on a plate of the screens.
        ChatMessageSearch.standFieldOnAPlate(of: searchController.searchBar)
        // KHANDAQ (inbox #53, 29.11.2026): the field in the header, the steps over the keyboard (ChatSearchStepper).
        ChatMessageSearch.keepFieldInHeader(of: navigationItem)
        navigationItem.searchController = searchController
        // The message table is vertically flipped, which inverts the pull-to-reveal gesture. Keep the
        // search bar always visible so reaching search no longer depends on scroll direction.
        navigationItem.hidesSearchBarWhenScrolling = false
        definesPresentationContext = true
        messageSearchController = searchController
        searchStepper.host = self
    }

    func sendLocationMessage(_ payload: String) {
        // KHANDAQ (#T2): don't gate on isActiveLocationSharingChat. The "+" menu shares location ONCE
        // via the coordinator's one-shot path (like groups), which never sets the continuous-sharing
        // pubkey — the old guard silently dropped every one-shot 1:1 location so nothing was sent. The
        // continuous path already checks the pubkey in didUpdateLocations before calling this.
        submanagerChats?.sendMessage(to: chat, text: payload, type: .normal, successBlock: nil, failureBlock: nil)
    }

    fileprivate func startLocationSharing(sendImmediately: Bool) {
        guard friend != nil else {
            return
        }

        guard LocationManager.shared.hasUsableAuthorization() else {
            LocationManager.shared.requestAccessForUserInitiatedSharing { [weak self] granted in
                guard granted, let self = self else {
                    return
                }

                LocationSharingCoordinator.shared.start(for: self, sendImmediately: sendImmediately)
            }
            return
        }

        LocationSharingCoordinator.shared.start(for: self, sendImmediately: sendImmediately)
    }

    /// KHANDAQ (names, docs/NAMES.md §9): who a quote here can name, by the names this device gives them: you and the
    /// person.
    /// KHANDAQ (02.12.2026, inbox #115): the person by their name here, "" for the label of their key, and their alias.
    fileprivate var replyAuthorNames: ReplyAuthorNames {
        let person = friend.flatMap { $0.isInvalidated ? nil : $0 }
        return ReplyAuthorNames(people: [(key: person?.publicKey, name: person?.cleanName ?? "",
                                          alias: NameDisplay.clean(person?.nickname))],
                                role: .contact)
    }

    /// KHANDAQ (02.12.2026, inbox #113): the words of a text of this chat under its forwarded line (ForwardHeaders.shown):
    /// the person by the name they gave themselves, or the label of their key, where an older client wrote its word for
    /// them over a message of their own.
    fileprivate func shownForward(_ body: String, of message: OCTMessageAbstract) -> String {
        return ChatPrivateController.shownForward(body, of: message, person: friend, inSavedMessages: chat.isSavedMessages)
    }

    /// The same for any chat with one person, or Saved Messages, given its person (nil for Saved Messages): what the
    /// conversation and the preview of a long press in the list draw alike (PARITY MSG-19).
    static func shownForward(_ body: String, of message: OCTMessageAbstract, person: OCTFriend?,
                             inSavedMessages: Bool) -> String {
        let person = person.flatMap { $0.isInvalidated ? nil : $0 }
        return ForwardHeaders.shown(body,
                                    inSavedMessages: inSavedMessages,
                                    outgoing: message.isOutgoing(),
                                    authorName: person.map { NameDisplay.contactCleanName(nickname: nil, name: $0.name, publicKey: $0.publicKey) },
                                    authorLabel: person.map {
                                        KhandaqNames.shownFallbackLabel(publicKey: $0.publicKey, role: .contact, language: NameDisplay.language)
                                    } ?? "")
    }

    /// KHANDAQ (02.12.2026, inbox #115): this chat as the line over the quote of `reply` reads it (ReplyHeads.Chat).
    fileprivate func replyHeadsChat(for reply: OCTMessageAbstract?) -> ReplyHeads.Chat {
        let messages = self.messages
        return ReplyHeads.chat(near: { ReplyTargetMatcher.messagesNear($0, in: messages) },
                               reply: reply,
                               authors: replyTargetAuthors,
                               names: replyAuthorNames,
                               ownTail: ownReplyTail,
                               isGroup: false,
                               withholds: { _ in false },
                               // KHANDAQ (B1): a picture says its caption, and a caption saved empty is told.
                               captionOf: replyController.captionOf,
                               deletedWithin: { [deletedReplyTargets] in deletedReplyTargets.deleted(fromMs: $0, toMs: $1) })
    }

    fileprivate func stopLocationSharing() {
        LocationSharingCoordinator.shared.stop()
    }

    /// KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a row from a push says what its push said,
    /// with a clock beside its time; the start of a longer text ends with an ellipsis, over a line that says the rest
    /// comes when the person is online.
    fileprivate func showPushRow(_ model: AirEntryTextCellModel, of messageText: OCTMessageText) {
        guard messageText.pushRow != 0 else {
            return
        }
        model.fromPush = true
        guard messageText.pushRow == OCTPushRowState.cut.rawValue, model.locationLatitude == nil else {
            return
        }
        // The person as every screen names them (docs/NAMES.md 5.4), as Android's AirTranscript does.
        let name = friend?.displayName ?? ""
        model.message += "\u{2026}\n" + String(localized: "chat_push_row_rest_comes", NameDisplay.isolate(name))
    }

    fileprivate func populateTextModel(_ model: ChatBaseTextCellModel, text: String, of message: OCTMessageAbstract) {
        let parsed = MessageReplyHelper.parse(text)
        // KHANDAQ (wave 1, 30.11.2026, inbox #89): a quote of a message of ours names us "You"; the contact is named
        // as this device names them (names, docs/NAMES.md §9). KHANDAQ (01.12.2026): ours as found here, not by the tail.
        model.replyMeta = MessageReplyHelper.namedHere(deletedReplyTargets.marked(parsed.reply, of: message, in: messages),
                                                       in: replyHeadsChat(for: message),
                                                       ourReply: message.isOutgoing())
        model.searchHighlight = messageSearchQuery.isEmpty ? nil : messageSearchQuery
        let body = parsed.bodyText

        if let location = LocationMessage.parse(body) {
            model.locationLatitude = location.latitude
            model.locationLongitude = location.longitude
            model.message = String(format: "%.5f, %.5f", location.latitude, location.longitude)
        }
        else {
            model.locationLatitude = nil
            model.locationLongitude = nil
            // KHANDAQ (#iOS forward): one forwarded line at display time. KHANDAQ (02.12.2026, inbox #113): by the rule
            // of every client, and in Saved Messages a row with a header is of whom it names.
            model.message = shownForward(body, of: message)
        }
    }

    fileprivate func attachReplyQuoteHandler(to model: ChatReplyQuoting, of reply: OCTMessageAbstract) {
        // KHANDAQ (inbox #10, 27.11): a quote of a deleted message leads nowhere; the nearest one of its time is another.
        guard let meta = model.replyMeta, !meta.targetDeleted else {
            model.onReplyQuoteTap = nil
            return
        }
        let replyId = reply.uniqueIdentifier
        model.onReplyQuoteTap = { [weak self] in
            guard let self = self, let tableView = self.tableView else {
                return
            }
            self.replyController.scrollToReplyTarget(meta,
                                                     messages: self.messages,
                                                     authors: self.replyTargetAuthors,
                                                     tableView: tableView,
                                                     theme: self.theme,
                                                     displayRow: { [weak self] storageIndex in
                                                         self?.replyTargetRow(forStorageIndex: storageIndex)
                                                     },
                                                     ensureLoaded: { [weak self] targetIndex in
                                                         self?.loadHistory(through: targetIndex)
                                                     },
                                                     closeSearch: { [weak self] in
                                                         self?.closeMessageSearch() ?? false
                                                     },
                                                     returns: self.replyReturns,
                                                     replyId: replyId,
                                                     notInChat: { [weak self] in
                                                         guard let self = self else { return }
                                                         AirToast.show(String(localized: "chat_reply_target_missing"),
                                                                       in: self.view,
                                                                       above: self.replyController.previewView)
                                                     })
            // KHANDAQ (29.11.2026, the way back from a quote, as in Telegram): the button down comes back here.
            self.toggleNewMessageView(show: !self.isNewestRowShown)
        }
    }

    /// KHANDAQ (28.11.2026, the tap on a quote): who wrote the messages of this chat, as a reply's header names them:
    /// the person what came in, we what we sent.
    fileprivate var replyTargetAuthors: ReplyTargetMatcher.Authors {
        let person = friend.flatMap { $0.isInvalidated ? nil : $0.publicKey }
        return .direct(ownTail: ownReplyTail, personTail: MessageReplyHelper.pubkeyTail(person))
    }

    /// KHANDAQ (wave 1, 30.11.2026, inbox #89): the tail of our key, as a reply's header names us.
    fileprivate var ownReplyTail: String {
        return MessageReplyHelper.pubkeyTail(submanagerUser?.publicKey)
    }

    /// KHANDAQ (02.12.2026, inbox #115): a reply of ours that did not go, as it comes back to the field: the bar says "In
    /// reply to yourself" when the line over its quote would say "You" (ReplyHeads.quotedAuthor), and its head stays as
    /// it was written. nil for none.
    func resumedReply(_ meta: MessageReplyHelper.ReplyMeta?) -> MessageReplyHelper.ReplyMeta? {
        guard var meta = meta else {
            return nil
        }
        let ours = ReplyHeads.quotedAuthor(meta, in: replyHeadsChat(for: nil), ourReply: true) == .you
        meta.localSenderName = ours ? String(localized: "chat_reply_self_name") : nil
        return meta
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)

        // KHANDAQ (Figma): Telegram-style header — the back button is a bare "‹" chevron (no "Чаты"
        // text), so the left-aligned avatar+name has room. Set on the previous view controller (the
        // one that pushed us) so its title collapses to just the chevron here.
        if #available(iOS 14.0, *) {
            let stack = navigationController?.viewControllers ?? []
            if stack.count >= 2 {
                stack[stack.count - 2].navigationItem.backButtonDisplayMode = .minimal
            }
            // The screens pushed from here (Attachments, the dossier) show only the chevron too: the
            // conversation has no title of its own, so UIKit put the system "Back" there, which does
            // not follow the in-app language.
            navigationItem.backButtonDisplayMode = .minimal
        }

        updateLastReadDate()
        // KHANDAQ (MED-14): a video of ours still being made smaller stands at the end of the log again.
        if managersAreThere {
            refreshPreparationEntry()
            // KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): a video asked for that came while the chat was away is
            // not said later.
            videosAskedFor.shownAgain(submanagerObjects)
        }
        delegate?.chatPrivateControllerWillAppear(self)
        // KHANDAQ (inbox #123): a placement before the screen shows, not a scroll after (section 4).
        restoreReadingPlaceIfDue(settling: false)
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        // KHANDAQ (inbox #123): the place the chat is left at (DESIGN-resume-position.md section 3), as the person saw
        // it, before what leaving does to the log.
        keepReadingPlace()
        // KHANDAQ (02.12.2026, inbox #104): off the screen, while it still counts as in front.
        absenceMark.left()
        isConversationOnScreen = false
        // KHANDAQ (APP-13 i14): a message that waits to be told is not, now or once the conversation is back.
        speech.stop()
        // KHANDAQ (task 29): leaving ends a wait for the next voice note or circle.
        playNext?.stop()
        // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): what plays at the ear pauses as the chat goes.
        EarPlayback.shared.chatLeft(self)
        // KHANDAQ (task 19 B): what stands seen now is written before the chat leaves the screen.
        badgeJumps?.checkSeen()
        badgeJumps?.isOnScreen = false

        // KHANDAQ: mark read on EXIT too — viewWillAppear alone misses messages that arrived while the
        // chat was open, leaving the unread badge stuck after the user has actually read everything.
        updateLastReadDate()
        chatInputViewManager?.endUserInteraction()
        replyController.savePending(forChatId: chat.uniqueIdentifier)
        // KHANDAQ (29.11.2026, the way back from a quote): leaving the chat ends the way back.
        if isMovingFromParentViewController || isBeingDismissed || navigationController?.isBeingDismissed == true {
            replyReturns.clear()
        }
        delegate?.chatPrivateControllerWillDisappear(self)
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        // KHANDAQ (#G7-lock, review): a slide-up-locked recording survives a finger-lift, so leaving the
        // chat would otherwise leave it running off-screen (AVAudioSession held + temp file orphaned).
        // KHANDAQ (APP-13 i24, docs/SPOKEN.md section 5): it ends once the chat is gone, not as the way back begins: a
        // swipe back given up keeps it, a circle's live overlay too, as Android's circle lives till its Back is done.
        chatInputView?.abortActiveRecordingIfNeeded()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        // The bar shows the title now: the name is fitted to it (TF 143033).
        updateTitleWidth()

        if isActiveLocationSharingChat {
            LocationSharingCoordinator.shared.resume(for: self)
        }

        if showKeyboardOnAppear {
            disableNextInputViewAnimation = true
            _ = chatInputView.becomeFirstResponder()
        }

        if openDossierOnAppear {
            openDossierOnAppear = false
            openDossier()
        }
        if startsAudioCallOnAppear {
            startsAudioCallOnAppear = false
            audioCallButtonPressed()
        }

        scrollToGlobalSearchTargetIfNeeded()
        scrollToFirstUnreadIfNeeded()
        // KHANDAQ (inbox #123): the place put back as the screen showed, set again where the layout moved it since.
        restoreReadingPlaceIfDue(settling: true)
        refreshPinnedBanner()   // KHANDAQ (#G5): restore the pinned-message banner if any.

        isConversationOnScreen = true
        // KHANDAQ (redesign v2, MED-29): a voice note started away (the chat's gallery) starts no chain here.
        playNext?.shown()
        // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): a voice note or a circle with sound may go to the earpiece.
        EarPlayback.shared.chatAppeared(self)
        reportSeenIfVisible()
        absenceMark.backIfShown()
        sharedMediaHanded()
        badgeJumps?.isOnScreen = true
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.1): what was shared to this chat from another app opens its send
    /// preview.
    @objc fileprivate func sharedMediaHanded() {
        guard mayHear() else {
            return
        }
        chatInputViewManager?.presentHandedMedia()
    }

    /// KHANDAQ (Figma): on open, jump to the first unread incoming message (its cell carries the
    /// "Непрочитанные сообщения" band). One-shot per controller; a global-search jump wins.
    func scrollToFirstUnreadIfNeeded() {
        guard let tableView = tableView, let index = unreadBand.takeJump() else {
            return
        }

        if index >= visibleMessages {
            visibleMessages = min(messages.count, index + Constants.MessagesPortionSize)
            tableView.reloadData()
        }
        tableView.layoutIfNeeded()

        // KHANDAQ (redesign stage 2): the index is a storage index; the log can leave messages out.
        guard let row = displayIndex(forStorageIndex: index) else {
            return
        }

        DispatchQueue.main.async { [weak self] in
            tableView.scrollToRow(at: IndexPath(row: row, section: 0), at: .middle, animated: false)
            // KHANDAQ (APP-13 i13, docs/SPOKEN.md section 5; Android's AirUnreadMark.openAt): the log stands at the
            // band now, as the conversation opens or comes back from an absence: "Unread messages" is said once, after
            // what VoiceOver says of the screen; under a lock once it goes, while the band still stands (SpokenGate).
            SpokenGate.say(String(localized: "unread_messages_separator"), from: tableView, queued: true,
                           still: { self?.unreadBand.messageId != nil })
        }
    }

    /// KHANDAQ (#64): if this chat was opened from a global-search message hit, scroll to + briefly
    /// highlight that message.
    func scrollToGlobalSearchTargetIfNeeded() {
        guard let messageId = GlobalSearchScrollTarget.take(forChatId: chat.uniqueIdentifier), tableView != nil else {
            return
        }

        // KHANDAQ (Figma): the search jump takes priority over the first-unread jump.
        unreadBand.takeJump()
        // KHANDAQ (redesign v2, MED-29; docs/CHAT-GALLERY.md section 6, item 7): Show in chat of the chat's gallery
        // comes this way too, back to a conversation that may have a search open: it closes, and the whole log
        // shows. A message the log no longer holds (it went meanwhile) says so, as a quote does; one the tray
        // holds is left alone.
        _ = closeMessageSearch()
        if !scrollToMessageAndLight(messageId), !trayHiddenIds.contains(messageId) {
            AirToast.show(String(localized: "chat_reply_target_missing"), in: view, above: replyController.previewView)
        }
    }

    /// KHANDAQ (#64; task 19 B, the jump buttons and the open at a mark): brings the row that shows `messageId` to the
    /// middle and lights it, as a found message; false when the log does not hold it.
    @discardableResult
    func scrollToMessageAndLight(_ wantedId: String) -> Bool {
        // KHANDAQ (inbox #123): the log is moved on purpose: a place put back is held no more.
        resumeHeld = nil
        guard let tableView = tableView else {
            return false
        }
        // KHANDAQ (#7): the target may be older than the currently loaded window — the chat paginates
        // and only `visibleMessages` rows are loaded. Find its storage index and expand the window to
        // include it before looking up the display row, otherwise the scroll silently no-ops.
        let messages = self.messages
        var storageIndex: Int?
        for i in 0..<messages.count where messages[i].uniqueIdentifier == wantedId {
            storageIndex = i
            break
        }
        guard let targetStorageIndex = storageIndex,
              let messageId = ChatBadgeLogRows.rowMessageId(ofMessageAt: targetStorageIndex, albumLog: albumLog,
                                                            messageAt: { $0 >= 0 && $0 < messages.count ? messages[$0] : nil },
                                                            isMergedCaption: { [weak self] in
                                                                self?.isMergedCaptionRow(storageIndex: $0) ?? false
                                                            },
                                                            foldingRow: { [weak self] in
                                                                self?.foldingRowStorageIndex(ofRowAt: $0)
                                                            }) else {
            return false
        }
        if targetStorageIndex >= visibleMessages {
            visibleMessages = min(messages.count, targetStorageIndex + Constants.MessagesPortionSize)
            tableView.reloadData()
            tableView.layoutIfNeeded()
        }

        tableView.layoutIfNeeded()

        let rows = tableView.numberOfRows(inSection: 0)
        for row in 0..<rows {
            guard messageEntry(atDisplayIndex: row).message.uniqueIdentifier == messageId else {
                continue
            }
            let indexPath = IndexPath(row: row, section: 0)
            // KHANDAQ (#126): defer the scroll one runloop so it runs AFTER viewDidAppear's layout pass
            // settles the table's content size. Scrolling inline here computed offsets against a
            // not-yet-final layout, so the jump silently landed short or no-opped.
            DispatchQueue.main.async {
                // A row far off is put in place at once and measured (AirLogJump.bring); one near is scrolled to.
                AirLogJump.bring(tableView, to: indexPath, animated: true)
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
                    // Whatever moved the rows meanwhile, the row stands in sight before it glows.
                    AirLogJump.settle(tableView, on: indexPath)
                    if let cell = tableView.cellForRow(at: indexPath) {
                        AirBubbleLight.glow(on: cell)
                    }
                }
            }
            return true
        }
        return false
    }

    override func keyboardWillShowAnimated(keyboardFrame frame: CGRect) {
        super.keyboardWillShowAnimated(keyboardFrame: frame)
        trayView?.hidesDetail = true
        // At the accessibility text sizes the tray folds away while the keyboard is up, and the log keeps some room
        // (at AX5 it had none).
        isKeyboardUp = true
        keepRoomForLog()

        // The field follows the keyboard by the keyboard layout guide (installConstraints).
        if disableNextInputViewAnimation {
            disableNextInputViewAnimation = false
            suppressNextKeyboardAnimation = true
        }
    }

    override func keyboardWillHideAnimated(keyboardFrame frame: CGRect) {
        super.keyboardWillHideAnimated(keyboardFrame: frame)
        trayView?.hidesDetail = false
        isKeyboardUp = false
        keepRoomForLog()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()

        updateInputViewMaxHeight()
        updateTitleWidth()
        keepRoomForLog()

        // KHANDAQ (beta 8251): dragging the log down hands the keyboard to the finger as soon as the finger
        // leaves the log, as in Telegram. Without the padding the keyboard waited until the finger had
        // crossed the tray, the reply preview and the field, so a drag that ended on the field put nothing
        // away. While a search is open, the steps of the search stand between the log and the keyboard.
        if #available(iOS 17.0, *) {
            let padding = showsSearchSteps ? searchStepper.bar.frame.height : max(0, chatInputView.frame.maxY - bottomStack.frame.minY)
            if view.keyboardLayoutGuide.keyboardDismissPadding != padding {
                view.keyboardLayoutGuide.keyboardDismissPadding = padding
            }
        }
    }

    /// KHANDAQ (redesign v2, C03 Select): the bar counts the messages picked.
    override func pickedMessagesChanged() {
        editMessagesToolbar?.setCount(pickedMessageIds.count)
    }
}

// MARK: Actions
extension ChatPrivateController {
    @objc func tapOnTableView() {
        _ = chatInputView.resignFirstResponder()
    }

    @objc func panOnTableView(_ recognizer: UIPanGestureRecognizer) {
        guard let tableView = tableView else {
            return
        }

        if (UserDefaultsManager().DateonmessageMode == true) {
            return
        }

        let translation = recognizer.translation(in: recognizer.view)
        recognizer.setTranslation(CGPoint.zero, in: recognizer.view)

        _ = tableView.visibleCells.filter {
            $0 is ChatMovableDateCell
        }.map {
            $0 as! ChatMovableDateCell
        }.map {
            switch recognizer.state {
                case .possible:
                    fallthrough
                case .began:
                    // nop
                    break
                case .changed:
                    $0.movableOffset += translation.x
                case .ended:
                    fallthrough
                case .cancelled:
                    fallthrough
                case .failed:
                    let cell = $0
                    UIView.animate(withDuration: Constants.ResetPanAnimationDuration, animations: {
                        cell.movableOffset = 0.0
                    }) 
            }
        }
    }

    @objc func newMessagesViewPressed() {
        // KHANDAQ (inbox #123): the log is moved on purpose: a place put back is held no more.
        resumeHeld = nil
        // KHANDAQ (29.11.2026, the way back from a quote, as in Telegram): back to the last reply whose quote was
        // tapped first, then to the newest message.
        var returned = false
        if let tableView = tableView {
            returned = replyController.returnToReply(from: replyReturns,
                                                     messages: messages,
                                                     tableView: tableView,
                                                     theme: theme,
                                                     displayRow: { [weak self] storageIndex in
                                                         self?.replyTargetRow(forStorageIndex: storageIndex)
                                                     },
                                                     ensureLoaded: { [weak self] storageIndex in
                                                         self?.loadHistory(through: storageIndex)
                                                     },
                                                     closeSearch: { [weak self] in
                                                         self?.closeMessageSearch() ?? false
                                                     })
        }
        if !returned {
            scrollToNewestMessage()
        }
        // The button says where it goes now: back to another reply, or to the newest message.
        toggleNewMessageView(show: !isNewestRowShown)
    }

    // KHANDAQ (#119): jump to the newest message (row 0 in the inverted table).
    func scrollToNewestMessage(animated: Bool = true) {
        // KHANDAQ (inbox #123): the log is moved on purpose: a place put back is held no more.
        resumeHeld = nil
        guard let tableView = tableView else {
            return
        }
        // KHANDAQ (#57): at once when far, with no stop on the way (UITableView.scrollToNewestRow); an empty chat has
        // no row 0, and nothing moves.
        tableView.scrollToNewestRow(animated: animated)
    }

    func messageBox(messageTitle: String, messageAlert: String, messageBoxStyle: UIAlertControllerStyle, alertActionStyle: UIAlertActionStyle, completionHandler: @escaping () -> Void)
        {
            let alert = UIAlertController(title: messageTitle, message: messageAlert, preferredStyle: messageBoxStyle)

            let okAction = UIAlertAction(title: String(localized: "alert_cancel"), style: alertActionStyle) { _ in
                completionHandler() // This will only get called after okay is tapped in the alert
            }

            alert.addAction(okAction)
            present(alert, animated: true, completion: nil)
        }

    @objc func attachmentsButtonPressed() {
        delegate?.chatPrivateControllerShowAttachments(self, forChat: chat)
    }

    @objc func audioCallButtonPressed() {
        requestCall(video: false)
    }

    /// KHANDAQ (redesign v2, C07, as Android's MessageListActivity.EXTRA_START_CALL): New call of the Calls tab. The
    /// conversation places an audio call as its own call button does (the permissions, the question for someone
    /// offline), once: at once while it is on the screen, else as it comes on it; never for Saved Messages.
    func startAudioCallWhenShown() {
        guard !chat.isSavedMessages, friend != nil else {
            return
        }
        if isConversationOnScreen {
            startsAudioCallOnAppear = false
            audioCallButtonPressed()
        }
        else {
            startsAudioCallOnAppear = true
        }
    }
    
    @objc func videoCallButtonPressed() {
        requestCall(video: true)
    }

    @objc func editMessagesDeleteButtonPressed(_ barButtonItem: UIBarButtonItem) {
        // KHANDAQ (TF 143033): the messages picked that are still here, wherever their rows are now (pickedEntries()).
        // They were read at the rows marked (audit #3: through the display→storage translation), and a change of the
        // messages the table had not heard of yet moved the rows under the marks.
        let entries = pickedEntries()
        guard !entries.isEmpty else {
            return
        }

        // KHANDAQ (media albums, DESIGN-media-albums.md 5.3): an album picked goes whole. KHANDAQ (inbox #146): a photo or
        // a video with the caption under it.
        let toRemove = rowsDeleted(with: entries)
        let hasOwn = toRemove.contains { $0.isOutgoing() }
        // KHANDAQ (TF 143033): those retracted while the question was open are left alone (audit #11).
        let stillHere = { toRemove.filter { !$0.isInvalidated } }

        // KHANDAQ (#205): scope choice for the multi-select delete (mirrors the single-message path).
        showDeleteScopeConfirmation(messagesCount: entries.count,
                                    canDeleteForEveryone: hasOwn,
                                    barButtonItem: barButtonItem,
                                    sourceView: nil,
                                    deleteForMe: { [unowned self] in
            self.toggleTableViewEditing(false, animated: true)
            self.submanagerChats?.removeMessages(stillHere())
        }, deleteForEveryone: { [unowned self] in
            self.toggleTableViewEditing(false, animated: true)
            // Own messages are retracted on the peer (KQ delete packet); incoming ones fall back to
            // plain local removal inside deleteMessageForBoth.
            for message in stillHere() {
                self.submanagerChats?.deleteMessage(forBoth: message)
            }
        })
    }

    // KHANDAQ (#G3, inbox #122): every selected message, oldest first, to the chats chosen in the picker.
    @objc func editMessagesForwardButtonPressed(_ barButtonItem: UIBarButtonItem) {
        // KHANDAQ (TF 143033): the messages picked that are still here. KHANDAQ (inbox #153, DESIGN-forward-multi.md 5,
        // G9): oldest first, in the order of the log: the newest is at storage index 0, and the choice went the newest
        // first.
        let entries = Self.oldestFirst(pickedEntries())
        guard !entries.isEmpty else {
            return
        }
        // KHANDAQ (media albums, DESIGN-media-albums.md 5.2): an album picked goes whole, as a new album. KHANDAQ (inbox
        // #153): a photo or a video with the caption under it.
        let ordered = pickedForForward(entries)
        // KHANDAQ (inbox #168, DESIGN-forward-multi.md 9): Select stays while the picker is open: Cancel and a swipe down
        // bring the choice back as it was, and Send ends it. Files not here yet keep the picker shut, and the toast says
        // why.
        _ = presentsForwardPicker(ordered, self) { [weak self] in
            self?.toggleTableViewEditing(false, animated: true)
        }
    }

    /// KHANDAQ (21.12.2026): the words of the messages picked, as a group's Select and Android take them
    /// (ChatSelectCopy). Where none has words the clipboard keeps what it holds.
    @objc func editMessagesCopyButtonPressed() {
        // The messages picked that are still here, wherever their rows are now (pickedEntries()).
        let picked = pickedEntries()
        guard !picked.isEmpty else {
            return
        }
        if let text = ChatSelectCopy.text(of: picked, albums: albumLog,
                                          caption: { self.captionMessage(forFileAtStorageIndex: $0) }) {
            menuPasteboard.string = text
        }
        toggleTableViewEditing(false, animated: true)
    }

    @objc func deleteAllMessagesButtonPressed(_ barButtonItem: UIBarButtonItem) {
        toggleTableViewEditing(false, animated: true)

        showMessageDeletionConfirmation(messagesCount: messages.count,
                                        showFromItem: barButtonItem,
                                        deleteClosure: { [unowned self] in
            ResumePlaceStore.chatGone(self.chat.uniqueIdentifier) // KHANDAQ (inbox #123): and its place
            self.submanagerChats?.removeAllMessages(in: self.chat, removeChat: false)
        })
    }

    @objc func cancelEditingButtonPressed() {
        toggleTableViewEditing(false, animated: true)
    }
}

// MARK: Notifications
extension ChatPrivateController {
    @objc func applicationDidBecomeActive() {
        guard mayHear() else {
            return
        }
        updateLastReadDate()
        reportSeenIfVisible()
    }

    @objc func lockScreenDidHide() {
        guard mayHear() else {
            return
        }
        reportSeenIfVisible()
    }

    @objc func willShowMenuNotification(_ notification: Notification) {
        guard let indexPath = selectedMenuIndexPath else {
            return
        }
        guard let cell = tableView?.cellForRow(at: indexPath) else {
            return
        }
        guard let editable = cell as? ChatEditable else {
            return
        }
        guard let menu = notification.object as? UIMenuController else {
            return
        }

        NotificationCenter.default.removeObserver(self, name: NSNotification.Name.UIMenuControllerWillShowMenu, object: nil)

        menu.setMenuVisible(false, animated: false)

        let rect = cell.convert(editable.menuTargetRect(), to: view)

        menu.setTargetRect(rect, in: view)
        menu.setMenuVisible(true, animated: true)

        NotificationCenter.default.addObserver(
                self,
                selector: #selector(ChatPrivateController.willShowMenuNotification(_:)),
                name: NSNotification.Name.UIMenuControllerWillShowMenu,
                object: nil)
    }

    @objc func willHideMenuNotification() {
        // KHANDAQ (#192): keep the floating reaction bar in sync with the action menu.
        if reactionPopup.isVisible {
            reactionPopup.dismiss(animated: true)
        }
        guard let indexPath = selectedMenuIndexPath else {
            return
        }
        selectedMenuIndexPath = nil

        guard let editable = tableView?.cellForRow(at: indexPath) as? ChatEditable else {
            return
        }

        editable.willHideMenu()
    }
}

// MARK: - Media albums

/// KHANDAQ (media albums, DESIGN-media-albums.md 1.2 and 4.2): the albums of the log, drawn as one entry each.
extension ChatPrivateController {
    /// A file entry filled once for the cells of a grid; prepareFileCell hands its live progress to the cell.
    /// KHANDAQ (task 18, I9): made anew when another space opens (forgetAlbumScratchCell).
    private static var albumScratchCell = ChatIncomingFileCell()

    /// KHANDAQ (task 18, I9): another space opens: the entry last filled for a grid, with the names and the handles of
    /// a file of the closed one, goes. Main thread.
    static func forgetAlbumScratchCell() {
        albumScratchCell = ChatIncomingFileCell()
    }

    /// Reads the albums of the log again; true when what they are made of changed, so the rows they draw or hide
    /// changed and the table is loaded again.
    @discardableResult
    fileprivate func refreshAlbumLog() -> Bool {
        albumReadings += 1
        albumGate.read(newest: messages.object(at: 0)?.uniqueIdentifier)
        let fresh = MediaAlbumLog.build(messages: messages, isGroup: false, nowMs: MediaAlbumMotion.shared.now(),
                                        withheld: { _ in false })
        // KHANDAQ (15.12.2026, inbox #171): and the lines of the forwarded files, read with them.
        let lines = ForwardLineLog.build(messages: messages, isGroup: false, byTime: chat.isSavedMessages,
                                         withheld: { _ in false })
        let changed = fresh.signature != albumLog.signature || lines.signature != lineLog.signature
        albumLog = fresh
        lineLog = lines
        albumQuietTimer?.invalidate()
        albumQuietTimer = nil
        if let quietAtMs = fresh.quietAtMs {
            // The empty cells of an album that turned quiet go (section 2.6).
            let delay = max(0.5, TimeInterval(quietAtMs - MediaAlbumMotion.shared.now()) / 1000 + 0.1)
            albumQuietTimer = Timer.scheduledTimer(withTimeInterval: delay, repeats: false) { [weak self] _ in
                guard let self = self, self.refreshAlbumLog() else {
                    return
                }
                self.tableView?.reloadData()
            }
        }
        return changed
    }

    /// KHANDAQ (task 48 A): whether the changes of the log heard since its albums and lines were last read may have
    /// changed them (AlbumLogGate): a file that came may be an album's item or have a line; a text with the tag of an
    /// album or of a line its caption or that line; in Saved Messages, whose lines go by time, a text within 5 s after
    /// the newest file a line may follow too. Any other text changes neither.
    fileprivate func albumsMayHaveChanged() -> Bool {
        let tags = [MediaAlbum.tagPrefixHex, ForwardLine.tagPrefixHex]
        let newestLineFile = chat.isSavedMessages ? lineLog.newestFileDate : nil
        let window = TimeInterval(ForwardLine.lineMs) / 1000
        return albumGate.needsReading(messages) { row in
            if row.messageFile != nil {
                return true
            }
            let id = row.messageText?.msgv3HashHex ?? ""
            if tags.contains(where: { id.range(of: $0, options: [.anchored, .caseInsensitive]) != nil }) {
                return true
            }
            return newestLineFile.map { row.dateInterval <= $0 + window } ?? false
        }
    }

    /// The rows of albums that came or changed in this change of the log moved now.
    fileprivate func noteAlbumMotion(insertions: [Int], modifications: [Int]) {
        for index in insertions + modifications where index >= 0 && index < messages.count {
            let message = messages[index]
            if let file = message.messageFile, MediaAlbum.readTag(file.fileIdHex, at: .file) != nil {
                MediaAlbumMotion.shared.touch(message.uniqueIdentifier)
            }
        }
    }

    fileprivate func albumCellWithAlbum(_ album: MediaAlbumLog.Album) -> (ChatMovableDateCellModel, ChatMovableDateCell) {
        let cell = tableView!.dequeueReusableCell(withIdentifier: ChatAlbumCell.staticReuseIdentifier) as! ChatAlbumCell
        cell.replySwipeDelegate = self
        return (albumModel(album), cell)
    }

    fileprivate func albumModel(_ album: MediaAlbumLog.Album) -> ChatAlbumCellModel {
        let model = ChatAlbumCellModel()
        let anchor = album.anchor
        model.incoming = !anchor.isOutgoing()
        model.tiles = album.cells.map { $0.map(albumTile(for:)) ?? .empty }
        model.state = ChatAlbumCellModel.entryState(model.tiles.filter { !$0.isEmpty }.map { $0.state })
        model.holds = MediaAlbum.title(count: album.grid.shape.count, videos: album.grid.shape.videos)
        model.count = album.grid.shape.count
        model.caption = album.captionText
        // KHANDAQ (15.12.2026, inbox #171): a forwarded album's caption is its line: its words under it, the line over it.
        if let line = lineOver(anchor) {
            let shown = shownLine(line, of: anchor)
            model.caption = shown.words.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : shown.words
            model.forwardedLine = shown.line
        }
        // KHANDAQ (task 24): an edited caption says so.
        model.captionEdited = album.caption?.edited ?? false
        model.reactionChips = MediaAlbum.mergedChips((album.itemsHere + (album.caption.map { [$0] } ?? [])).map { $0.reactionsJSON })
        if let friend = friend, !friend.isInvalidated {
            model.personName = AirTranscript.shortName(personName(friend))
        }
        model.personOnline = isFriendOnline
        // An album sent as a reply carries the reply on item 0 (section 5.1).
        let first = album.replyTarget
        model.replyMeta = MessageReplyHelper.namedHere(
            deletedReplyTargets.marked(MessageReplyHelper.parse(first.messageFile?.replyHeader).reply, of: first, in: messages),
            in: replyHeadsChat(for: first),
            ourReply: first.isOutgoing())
        attachReplyQuoteHandler(to: model, of: first)
        if !model.incoming {
            model.delivered = album.itemsHere.allSatisfy { $0.messageFile?.isDelivered == true || $0.messageFile?.fileType == .ready }
            model.seen = album.itemsHere.allSatisfy { hasFriendSeen($0) }
            // KHANDAQ (15.12.2026): an album kept in Saved Messages has no mark, as a file kept there.
            model.isSaved = chat.isSavedMessages
        }
        model.openHandle = model.tiles.first { $0.state == .done }?.openHandle
        return model
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 2): Accept, Download again or a voice note's play on a file of
    /// theirs: it is taken only with room for it here; without, it waits and says the room it needs.
    fileprivate func acceptIncomingFile(_ message: OCTMessageAbstract) {
        if let file = message.messageFile,
           let words = AirFileLimits.noRoomText(name: file.fileName, sizeBytes: file.fileSize) {
            AirToast.show(words, in: view, above: chatInputView)
            return
        }
        submanagerFiles.acceptFileTransfer(message) { (error: Error) -> Void in
            handleErrorWithType(.acceptIncomingFile, error: error as NSError)
        }
    }

    /// One cell of a grid: the item's file as its own entry would show it.
    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.4): the viewer's Send again: the row of ours by its id, sent alone again
    /// under its id as its cell sends it, while it is still one that failed (its cell may have sent it meanwhile).
    fileprivate func sendFileAgain(withId messageId: String) {
        guard let message = submanagerObjects.object(withUniqueIdentifier: messageId, for: .messageAbstract) as? OCTMessageAbstract,
              message.isFailedOutgoingFile else {
            return
        }
        submanagerFiles.retrySendingFile(message) { (error: Error) in
            handleErrorWithType(.sendFileToFriend, error: error as NSError)
        }
    }

    /// KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): the bubble of `message` stands on the screen: the conversation is
    /// in front with nothing over it, and the row of the message in view.
    fileprivate func bubbleIsOnScreen(_ message: OCTMessageAbstract) -> Bool {
        guard managersAreThere, isConversationOnScreen, let window = view.window, let tableView = tableView,
              UIApplication.shared.applicationState != .background,
              presentedViewController == nil, window.rootViewController?.presentedViewController == nil,
              !message.isInvalidated, let id = message.uniqueIdentifier else {
            return false
        }
        return (tableView.indexPathsForVisibleRows ?? []).contains {
            messageEntryIfPresent(atDisplayIndex: $0.row)?.message.uniqueIdentifier == id
        }
    }

    private func albumTile(for item: OCTMessageAbstract) -> MediaAlbumTileModel {
        guard !item.isInvalidated, let file = item.messageFile else {
            return .empty
        }
        let incoming = !item.isOutgoing()
        let filled: ChatGenericFileCellModel = incoming ? ChatIncomingFileCellModel() : ChatOutgoingFileCellModel()
        let scratch = ChatPrivateController.albumScratchCell
        prepareFileCell(scratch, andModel: filled, withMessage: item)
        let path = (item.isOutgoing() || file.fileType == .ready) ? file.filePath() : nil
        var tile = MediaAlbumTileModel(file: filled,
                                       messageId: item.uniqueIdentifier,
                                       path: path.flatMap { FileManager.default.fileExists(atPath: $0) ? $0 : nil },
                                       isVideo: ChatFileMediaLoader.isVideoFile(uti: inferredFileUTI(for: file), fileName: file.fileName),
                                       incoming: incoming)
        tile.progressObject = scratch.progressObject
        scratch.progressObject = nil
        // KHANDAQ (task 14, DESIGN-media-albums.md 4.3): the shape of its picture, once it is here.
        tile.shape = tile.path.flatMap { MediaAlbumShapes.shape(ofFileAt: $0, isVideo: tile.isVideo) }
        // KHANDAQ (task 14): only an item of ours that failed goes again from its cell; one called off does not.
        if !incoming && !item.isFailedOutgoingFile {
            tile.retryHandle = nil
        }
        return tile
    }

    /// Draws the entry of `album` again in place, as a file entry is (updateTableViewWithModifications).
    fileprivate func redrawAlbumEntry(_ album: MediaAlbumLog.Album) {
        let index = messages.indexOfObject(album.anchor)
        guard let tableView = tableView, index >= 0, index < messages.count,
              let row = displayIndex(forStorageIndex: index),
              let cell = tableView.cellForRow(at: IndexPath(row: row, section: 0)) as? ChatAlbumCell else {
            return
        }
        let model = albumModel(album)
        model.dateString = timeFormatter.string(from: album.anchor.date())
        markTranscriptEntry(model, message: album.anchor, row: row)
        cell.setupWithTheme(theme, model: model)
        quickReactionRowDrawn(cell, drawn: album.anchor)
        UIView.performWithoutAnimation {
            tableView.performBatchUpdates(nil)
        }
    }

    /// KHANDAQ (media albums, DESIGN-media-albums.md 1.4 and 5): the items of an album's menu that act on all of it;
    /// false for one the message's own handler takes (Reply, React, Pin, Select).
    fileprivate func performAlbumMenuItem(_ item: ChatMessageMenuItem,
                                          album: MediaAlbumLog.Album,
                                          tiles: [MediaAlbumTileModel],
                                          cell: ChatMovableDateCell) -> Bool {
        switch item {
            case .copyCaption:
                // KHANDAQ (task 27): without the removed emoji.
                self.menuPasteboard.string = album.captionText.map(EmojiRules.typed)
            case .saveAll:
                MediaAlbumActions.presentSaveAll(tiles: tiles, from: self, sourceView: cell)
            case .downloadAll:
                MediaAlbumActions.downloadAll(tiles: tiles)
            case .showAll:
                MediaAlbumActions.showAll(tiles: tiles)
            case .sendAgain:
                MediaAlbumActions.sendAgainAll(tiles: tiles)
            case .cancelSending:
                MediaAlbumActions.cancelSendingAll(tiles: tiles)
            case .translate:
                // KHANDAQ (X-1, docs/MESSAGE-MENU.md section 2.1, item 7): the album's caption.
                if let caption = album.captionText {
                    ChatMessageTranslation.present(EmojiRules.typed(caption), from: self)
                }
            case .forward:
                MessageForwarder.presentForwardPicker(forAlbum: album, from: self, sourceView: cell)
            case .saveToSaved:
                // KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2, section 2.3): the whole album with its caption.
                MessageForwarder.saveToSaved([.album(album)], from: self)
            case .delete:
                let rows = album.allRows
                // One entry: it is asked about as one message.
                showDeleteScopeConfirmation(messagesCount: 1,
                                            canDeleteForEveryone: album.anchor.isOutgoing(),
                                            barButtonItem: nil,
                                            sourceView: cell,
                                            deleteForMe: { [weak self] in
                    self?.submanagerChats?.removeMessages(rows.filter { !$0.isInvalidated })
                }, deleteForEveryone: { [weak self] in
                    // The delete packet of each item and of the caption (section 5.3).
                    for row in rows where !row.isInvalidated {
                        self?.submanagerChats?.deleteMessage(forBoth: row)
                    }
                })
            default:
                return false
        }
        return true
    }

    /// What the entries picked stand for: a message, or an album whole.
    func picked(_ entries: [(message: OCTMessageAbstract, storageIndex: Int)]) -> [MessageForwarder.Picked] {
        return entries.map { entry in
            album(anchoredAt: entry.message).map { .album($0) } ?? .message(entry.message)
        }
    }

    /// KHANDAQ (14.12.2026, inbox #146, docs/MESSAGE-MENU.md 2.2): the rows a Delete of `entries` takes: an album whole
    /// (DESIGN-media-albums.md 5.3), a photo or a video with the caption the log draws under it, each row once. A caption
    /// that stands as an entry of its own goes alone, as one picked. KHANDAQ (15.12.2026, inbox #171): a forwarded file
    /// goes with its line, which its row draws, whatever the file is.
    func rowsDeleted(with entries: [(message: OCTMessageAbstract, storageIndex: Int)]) -> [OCTMessageAbstract] {
        var seen = Set<String>()
        var rows: [OCTMessageAbstract] = []
        for item in picked(entries) {
            var taken = item.rows
            if case .message(let message) = item, !message.isInvalidated,
               let entry = entries.first(where: { $0.message.uniqueIdentifier == message.uniqueIdentifier }),
               entry.storageIndex >= 0, entry.storageIndex < messages.count,
               messages[entry.storageIndex].uniqueIdentifier == message.uniqueIdentifier,
               let caption = lineLog.line(of: message) ?? captionMessage(forFileAtStorageIndex: entry.storageIndex) {
                taken.append(caption)
            }
            for row in taken where !row.isInvalidated {
                guard let id = row.uniqueIdentifier, seen.insert(id).inserted else {
                    continue
                }
                rows.append(row)
            }
        }
        return rows
    }

    /// KHANDAQ (inbox #153, DESIGN-forward-multi.md 5, G9): the entries picked in the order of the log, oldest first:
    /// the messages are kept newest first, so the highest storage index first.
    static func oldestFirst(_ entries: [(message: OCTMessageAbstract, storageIndex: Int)])
        -> [(message: OCTMessageAbstract, storageIndex: Int)] {
        return entries.sorted { $0.storageIndex > $1.storageIndex }
    }

    /// KHANDAQ (inbox #153, DESIGN-forward-multi.md 5): what a forward of `entries` takes, as `picked` does, a photo or
    /// a video with the caption the log shows under it; that caption, picked too, is not forwarded apart.
    func pickedForForward(_ entries: [(message: OCTMessageAbstract, storageIndex: Int)]) -> [MessageForwarder.Picked] {
        let forward = entries.map { entry -> MessageForwarder.Picked in
            if let album = album(anchoredAt: entry.message) {
                return .album(album)
            }
            return MessageForwarder.picked(entry.message, caption: pictureCaption(of: entry.message),
                                           line: lineLog.line(of: entry.message))
        }
        var captions = Set<String>()
        for case .picture(_, let caption) in forward {
            captions.insert(caption.uniqueIdentifier ?? "")
        }
        // KHANDAQ (15.12.2026, inbox #171): nor the line of a file, which goes with it.
        for case .lined(_, let line) in forward {
            captions.insert(line.uniqueIdentifier ?? "")
        }
        return forward.filter { entry in
            guard case .message(let message) = entry else {
                return true
            }
            return message.isInvalidated || !captions.contains(message.uniqueIdentifier ?? "")
        }
    }

    /// KHANDAQ (inbox #153): the caption the log shows under the photo or the video `message`, which goes with it; nil for
    /// none and for an item of an album, whose caption is the album's.
    func pictureCaption(of message: OCTMessageAbstract) -> OCTMessageAbstract? {
        // KHANDAQ (15.12.2026, inbox #171): a forwarded file goes with its line instead (lineLog).
        guard !message.isInvalidated, albumLog.album(containing: message) == nil, lineLog.line(of: message) == nil else {
            return nil
        }
        return captionShown(under: message)
    }

    /// The album whose entry `message` stands at, as the log draws it; nil for any other entry.
    fileprivate func album(anchoredAt message: OCTMessageAbstract) -> MediaAlbumLog.Album? {
        return albumLog.album(anchoredAt: message)
    }
}

// KHANDAQ (#T2): conform to LocationSharingChat so the "+" menu can share once via the coordinator's
// one-shot path (like groups). sendLocationMessage(_:) is implemented in the main class body above.
extension ChatPrivateController: LocationSharingChat {
    /// KHANDAQ (owner, 28.11): no fix of where you are came in time, so nothing was sent; said above the field.
    func locationSharingFailed() {
        AirToast.show(String(localized: "chat_location_failed"), in: view, above: chatInputView)
    }
}

extension ChatPrivateController: UITableViewDataSource {
    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        tableReadMessageCount = messages.count
        // KHANDAQ (06.12.2026): a row is drawn from the managers (a file's state), which the screen holds weakly; once
        // they went, it draws no message, as the group screen (#820).
        guard managersAreThere else {
            return PortraitChatController.emptyRow()
        }
        guard let entry = messageEntryIfPresent(atDisplayIndex: indexPath.row) else {
            return rowGoneFromTheSource(of: tableView)
        }
        let message = entry.message

        // Telegram-style: a caption text merged into its file bubble has no row of its own.
        if isMergedCaptionRow(storageIndex: entry.storageIndex) {
            return PortraitChatController.emptyRow()
        }

        // KHANDAQ (task 31, docs/AUTO-DELETE.md 5.1 rule 8): a service line of the chat's timer, a quiet line of the log as
        // a group's system line is: no menu, no Select, nothing to reply to.
        if message.groupSystemMessage {
            let line = tableView.dequeueReusableCell(withIdentifier: AirSystemLineCell.reuseIdentifier, for: indexPath) as! AirSystemLineCell
            line.show(AirSystemLine.of(message), selfKey: nil,
                      insets: AirSystemLineMetrics.insets(systemAbove: false, systemBelow: false), onOpen: nil)
            // The log is flipped, each of its rows with it (found by hand: the line stood upside down).
            line.transform = tableView.transform
            return line
        }

        // setting default values to avoid crash
        var model: ChatMovableDateCellModel  = ChatMovableDateCellModel()
        var cell: ChatMovableDateCell  = tableView.dequeueReusableCell(withIdentifier: ChatMovableDateCell.staticReuseIdentifier) as! ChatMovableDateCell

        // KHANDAQ (media albums): an album is one entry, at the row of its earliest item.
        if let album = albumLog.album(anchoredAt: message) {
            (model, cell) = albumCellWithAlbum(album)
        }
        else if message.isOutgoing() {
            if let messageText = message.messageText {
                // KHANDAQ (redesign stage 2): a transcript entry (AirEntryTextCell), not a bubble.
                let outgoingModel = AirEntryTextCellModel()

                if (UserDefaultsManager().DebugMode == false) {
                    populateTextModel(outgoingModel, text: messageText.text ?? "", of: message)
                } else {
                    let s1 = (messageText.text ?? "")
                    let s2 = (messageText.msgv3HashHex ?? "")
                    let s3 = (message.senderUniqueIdentifier ?? "")
                    let s4 = (message.chatUniqueIdentifier )
                    let s5 = String(messageText.isDelivered)
                    let s6 = String(messageText.sentPush)
                    let s7 = String(message.tssent)
                    let s8 = String(message.tsrcvd)
                    let s9 = String(message.dateInterval)
                    outgoingModel.message =  s1 + "\n"
                                               + "msgv3HashHex:\n" + s2 + "\n"
                                               + "senderUniqueIdentifier:\n" + s3 + "\n"
                                               + "chatUniqueIdentifier:\n" + s4 + "\n"
                                               + "isDelivered:\n" + s5 + "\n"
                                               + "sentPush:\n" + s6 + "\n"
                                               + "tssent:\n" + s7 + "\n"
                                               + "tsrcvd:\n" + s8 + "\n"
                                               + "dateInterval:\n" + s9 + "\n"
                }

                outgoingModel.isOutgoing = true
                outgoingModel.status = AirEntryStatus.ofOutgoingText(isSaved: chat.isSavedMessages,
                                                                     isDelivered: messageText.isDelivered,
                                                                     messageId: messageText.messageId,
                                                                     personOnline: isFriendOnline)
                    .applyingSeen(hasFriendSeen(message))
                if let id = message.uniqueIdentifier {
                    outgoingModel.previousStatus = statusMemory[id]
                    statusMemory[id] = outgoingModel.status
                }
                outgoingModel.reactionChips = ChatReactionsFormat.chips(from: message.reactionsJSON)
                attachReplyQuoteHandler(to: outgoingModel, of: message)

                // KHANDAQ (#208): own text with a msgV3 hash is editable, not a location. KHANDAQ (28.11.2026): a reply
                // too, its header kept as it is (ChatMessageEditor), within 48 hours of sending (ChatMessageEditRules).
                // KHANDAQ: Saved Messages rows never get a msgV3 hash (no peer to ACK), so gating Edit on a
                // 64-char hash hid the Edit action there. Saved edits are local-only, so allow them regardless.
                outgoingModel.canEdit = ChatMessageEditRules.canEdit(message, inSavedMessages: chat.isSavedMessages)
                // KHANDAQ (#H2): the «изменено» marker is rendered as a small dim suffix by the cell
                // (see ChatBaseTextCell), NOT appended to the text — so it reads as a system note, not
                // as if the sender typed it.
                outgoingModel.edited = message.edited

                model = outgoingModel

                cell = tableView.dequeueReusableCell(withIdentifier: AirEntryTextCell.staticReuseIdentifier) as! AirEntryTextCell
            }
            else if let messageCall = message.messageCall {
                let outgoingModel = ChatOutgoingCallCellModel()
                outgoingModel.callDuration = messageCall.callDuration
                outgoingModel.answered = (messageCall.callEvent == .answered)
                model = outgoingModel

                cell = tableView.dequeueReusableCell(withIdentifier: ChatOutgoingCallCell.staticReuseIdentifier) as! ChatOutgoingCallCell
            }
            else if let _ = message.messageFile {
                (model, cell) = imageCellWithMessage(message, incoming: false)
            }
        }
        else {
            if let messageText = message.messageText {
                let incomingModel = AirEntryTextCellModel()

                if (UserDefaultsManager().DebugMode == false) {
                    populateTextModel(incomingModel, text: messageText.text ?? "", of: message)
                    showPushRow(incomingModel, of: messageText)
                } else {
                    let s1 = (messageText.text ?? "")
                    let s2 = (messageText.msgv3HashHex ?? "")
                    let s3 = (message.senderUniqueIdentifier ?? "")
                    let s4 = (message.chatUniqueIdentifier)
                    let s5 = String(messageText.isDelivered)
                    let s6 = String(message.tssent)
                    let s7 = String(message.tsrcvd)
                    let s8 = String(message.dateInterval)
                    incomingModel.message = "" + s1 + "\n"
                                               + "msgv3HashHex:\n" + s2 + "\n"
                                               + "senderUniqueIdentifier:\n" + s3 + "\n"
                                               + "chatUniqueIdentifier:\n" + s4 + "\n"
                                               + "isDelivered:\n" + s5 + "\n"
                                               + "tssent:\n" + s6 + "\n"
                                               + "tsrcvd:\n" + s7 + "\n"
                                               + "dateInterval:\n" + s8 + "\n"
                }

                incomingModel.reactionChips = ChatReactionsFormat.chips(from: message.reactionsJSON)
                attachReplyQuoteHandler(to: incomingModel, of: message)

                // KHANDAQ (#208/#H2): the peer can edit their own message → the cell renders a small dim
                // «изменено» marker (never editable by us; not appended to the text).
                incomingModel.edited = message.edited

                model = incomingModel

                cell = tableView.dequeueReusableCell(withIdentifier: AirEntryTextCell.staticReuseIdentifier) as! AirEntryTextCell
            }
            else if let messageCall = message.messageCall {
                let incomingModel = ChatIncomingCallCellModel()
                incomingModel.callDuration = messageCall.callDuration
                incomingModel.answered = (messageCall.callEvent == .answered)
                model = incomingModel

                cell = tableView.dequeueReusableCell(withIdentifier: ChatIncomingCallCell.staticReuseIdentifier) as! ChatIncomingCallCell
            }
            else if let _ = message.messageFile {
                (model, cell) = imageCellWithMessage(message, incoming: true)
            }
        }

        // KHANDAQ design (Figma): message timestamps show the time only (no per-message date stamp,
        // which rendered as a cramped second line like "июня22").
        // KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): the one moment of the message, the row of the list's
        // and the head of a reply's too: a text of the person by when its trailer says it was sent, never later than it
        // came. It said the trailer's time even later than that, and the list said when it came.
        model.dateString = timeFormatter.string(from: message.shownDate())

        markTranscriptEntry(model, message: message, row: indexPath.row)

        cell.delegate = self
        cell.replySwipeDelegate = self
        cell.setupWithTheme(theme, model: model)
        cell.transform = tableView.transform;
        retryFocusMayCome(to: message)
        // KHANDAQ (TF 143033): an action on the row finds its message again by this id (drawnEntry(of:)).
        noteDrawn(cell, as: message.uniqueIdentifier)
        quickReactionRowDrawn(cell, drawn: message)

        return cell
    }

    /// KHANDAQ (inbox #111): a row that stands for nothing of its own (a caption folded into its photo, the items of an
    /// album drawn by its entry) takes no part in Select: it has no height, and the mark of the row stood out of it,
    /// half a circle under the photo. Its message is picked with the one that draws it.
    func tableView(_ tableView: UITableView, canEditRowAt indexPath: IndexPath) -> Bool {
        // KHANDAQ (task 31): nor does a service line of the chat's timer.
        if let entry = messageEntryIfPresent(atDisplayIndex: indexPath.row), entry.message.groupSystemMessage {
            return false
        }
        return !isFoldedRow(indexPath.row)
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        tableReadMessageCount = messages.count
        // KHANDAQ (inbox #53, 29.11.2026): the counter of an open search follows the rows the log shows.
        searchStepper.setNeedsRefresh()
        return displayableRowCount()
    }
}

extension ChatPrivateController: UITableViewDelegate {
    /// KHANDAQ (#99): day-separator label for the row that begins a calendar day's block — its OLDEST
    /// message, i.e. the one whose next-older neighbour (display index + 1, newest-first order) falls on
    /// a different day, or the very oldest row. nil mid-day or while searching (filtered subset).
    func daySeparatorString(forDisplayIndex row: Int) -> String? {
        guard row >= 0, row < displayableRowCount() else {
            return nil
        }
        let message = messageEntry(atDisplayIndex: row).message
        let nextRow = row + 1
        let older = nextRow < displayableRowCount() ? messageEntry(atDisplayIndex: nextRow).message : nil
        return Self.dayMark(of: message, after: older)
    }

    /// KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): the mark of the day `message` begins in the log, after
    /// the message before it (`older`, nil for the oldest): the day of the moment its bubble says (shownDate), a text of
    /// the person that came late by the day it was written; nil when `older` is of that day too. It went by when the
    /// message came, and said "Today" over a bubble of 23:46 written yesterday. KHANDAQ (redesign stage 2): "Today",
    /// "Yesterday" or the date, as the transcript marks a day.
    static func dayMark(of message: OCTMessageAbstract, after older: OCTMessageAbstract?, now: Date = Date(),
                        calendar: Calendar = Calendar.current) -> String? {
        let shown = message.shownDate()
        if let older = older, calendar.isDate(older.shownDate(), inSameDayAs: shown) {
            return nil
        }
        return AirDayMark.text(for: shown, now: now, locale: AppLanguage.locale, calendar: calendar)
    }

    /// KHANDAQ (task 48): a row's height as it was shown, or as its words take it (AirRowHeights), so the log lays out
    /// the rows its screen holds and not those one guess for all puts there.
    func tableView(_ tableView: UITableView, estimatedHeightForRowAt indexPath: IndexPath) -> CGFloat {
        return rowHeights.height(ofRow: indexPath.row, in: tableView) {
            self.messageEntryIfPresent(atDisplayIndex: indexPath.row)?.message
        }
    }

    func tableView(_ tableView: UITableView, heightForRowAt indexPath: IndexPath) -> CGFloat {
        tableReadMessageCount = messages.count
        // KHANDAQ (TF 143032): a row the log no longer has takes no room until the table is told (cellForRowAt).
        guard let entry = messageEntryIfPresent(atDisplayIndex: indexPath.row) else {
            return 0.0
        }

        // Merged caption rows are not shown on their own.
        if isMergedCaptionRow(storageIndex: entry.storageIndex) {
            return 0.0
        }

        // KHANDAQ (redesign stage 3, E8): a photo or video entry sizes itself like every other row; its
        // preview box has its size from the file before the image loads (prepareFileCell).
        return UITableViewAutomaticDimension
    }

    @objc func handleVoicePlayerStateChange(_ notification: Notification) {
        guard let state = notification.userInfo?["state"] as? ChatVoiceMessagePlayerState else {
            return
        }
        refreshVisibleVoiceCells(for: state.messageId)
    }

    func refreshVisibleVoiceCells(for messageId: String) {
        guard let tableView = tableView else {
            return
        }

        for cell in tableView.visibleCells {
            guard let fileCell = cell as? ChatGenericFileCell,
                  let indexPath = tableView.indexPath(for: cell),
                  let message = messageEntryIfPresent(atDisplayIndex: indexPath.row)?.message else {
                continue
            }

            guard message.uniqueIdentifier == messageId,
                  message.messageFile != nil else {
                continue
            }

            // KHANDAQ (#36): handle-preserving refresh (see refreshVoicePlaybackState).
            fileCell.refreshVoicePlaybackState(theme: theme)
        }
    }

    /// The size of the preview of a photo or a video that can be shown inline: ours, or theirs once it
    /// is here. Of any size (0.2.61): the preview reads one frame or a downsampled photo, never the whole
    /// file, and a video of 20 MB or more had been a bare file row instead.
    func inlinePreviewSize(for message: OCTMessageAbstract) -> CGSize? {
        guard let messageFile = message.messageFile,
              message.isOutgoing() || messageFile.fileType == .ready,
              let file = messageFile.filePath() else {
            return nil
        }
        return inlineMediaSize(forFileAt: file, messageFile: messageFile)
    }

    /// Pixel size of an inline photo/video, or nil if not displayable media. Probes the file directly
    /// when the UTI/extension is missing so a downloaded video on the receiver gets the right aspect.
    func inlineMediaSize(forFileAt file: String, messageFile: OCTMessageFile) -> CGSize? {
        let uti = inferredFileUTI(for: messageFile)

        // CRITICAL (real-device crash): voice/audio is never inline pixel media. Bail BEFORE any probe.
        // This runs in heightForRowAt on the MAIN thread; the old fallback ran the deprecated synchronous
        // AVURLAsset.tracks for every voice (.m4a) cell, which blocks (and on iOS 26 hangs → watchdog
        // kill) — so any chat containing voice notes crashed on a real device (sims rarely have voice).
        if UTTypeConformsTo(uti as CFString? ?? "" as CFString, kUTTypeAudio)
            || VoiceMessageHelper.isVoiceMessage(fileName: messageFile.fileName, filePath: file) {
            return nil
        }

        // KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): an AVIF only where the device decodes it.
        let isImage = ChatFileMediaLoader.isDrawnImage(uti: uti, fileName: messageFile.fileName)
        let isVideo = ChatFileMediaLoader.isVideoFile(uti: uti, fileName: messageFile.fileName)

        if isImage {
            return mediaPixelSize(forFileAt: file, isVideo: false) ?? CGSize(width: 4, height: 3)
        }
        if isVideo {
            return mediaPixelSize(forFileAt: file, isVideo: true) ?? CGSize(width: 4, height: 3)
        }
        // Cheap, safe header read (CGImageSource on a non-image just returns nil).
        if let imageSize = mediaPixelSize(forFileAt: file, isVideo: false) {
            return imageSize
        }
        // Video probe only for a genuinely unknown type (received video with no extension).
        if uti == nil, let videoSize = mediaPixelSize(forFileAt: file, isVideo: true) {
            return videoSize
        }
        return nil
    }

    // MARK: - Telegram-style media captions

    /// The caption text paired with the file at `storageIndex` (the message sent right after it).
    /// KHANDAQ (#45): a caption is either flagged by the sender (isCaption) OR — for a RECEIVED message,
    /// where isCaption is never set, so the caption used to render as a standalone bubble under the
    /// media — inferred by adjacency: a plain text immediately newer than the file, same direction,
    /// within 5s, that is not a system or shared-location message. (Same chat is implicit: both rows
    /// come from this chat's `messages`.)
    func isCaption(_ caption: OCTMessageAbstract, forFile file: OCTMessageAbstract) -> Bool {
        // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a file forwarded with its line takes its
        // caption from the line, never from the text after it, and the line of a file is no other picture's caption.
        if ForwardLine.saysALineFollows(file.messageFile?.fileIdHex) {
            return lineLog.line(of: file)?.uniqueIdentifier == caption.uniqueIdentifier && isPictureLine(caption)
        }
        if ForwardLine.isLineTag(caption.messageText?.msgv3HashHex) {
            return false
        }
        // KHANDAQ (23.12.2026, MSG-20): a caption is its sender's, flagged or not. Ours is flagged as it goes, also
        // when it went without its file (an album none of whose items went), and a person's by a backup of Android,
        // which marks the captions it pairs: the flag made such words the caption of a picture of the other side.
        guard caption.isOutgoing() == file.isOutgoing() else {
            return false
        }
        if caption.isCaption {
            return true
        }
        guard caption.messageFile == nil,
              !caption.groupSystemMessage,
              let text = caption.messageText?.text, !text.isEmpty,
              LocationMessage.parse(text) == nil,
              // KHANDAQ (inbox #153, docs/DESIGN-forward-multi.md section 5): a text forwarded right after a picture
              // stands under its own line "Forwarded from", never as the picture's caption.
              ForwardHeaders.parse(MessageReplyHelper.plainBody(for: caption) ?? text) == nil else {
            return false
        }
        let delta = caption.dateInterval - file.dateInterval
        return delta >= 0 && delta <= 5.0
    }

    /// KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): whether `caption`, a person's words the log stands right
    /// before their file, is its caption all the same: it came 0 to 5 s after the file came, and no later than 5 s after
    /// the second it says, so it did not wait, and is a caption by isCaption otherwise. objcTox stands a person's text that
    /// came more than 2 s after the start of its second at that second (OCTRealmManager
    /// sortTimestampOfTextWrittenInSecond), so a caption that came a moment after its photo stood over it, a message of
    /// its own. Words that came before the file never are its caption; nor are ours, which stand where we sent them.
    func isLateCaption(_ caption: OCTMessageAbstract, forFile file: OCTMessageAbstract) -> Bool {
        guard !file.isOutgoing(), !caption.isOutgoing(), caption.tssent > 0, caption.dateInterval - caption.tssent <= 5.0,
              !ForwardLine.saysALineFollows(file.messageFile?.fileIdHex) else {
            return false
        }
        return isCaption(caption, forFile: file)
    }

    /// KHANDAQ (#122): true only if the file message is actually rendered inline (downloaded/ready,
    /// recognized media), as inlinePreviewSize decides. A caption is
    /// merged into its file ONLY when this holds; otherwise the caption would vanish behind a failed /
    /// generic-file bubble.
    func isFileDisplayedInline(_ fileMessage: OCTMessageAbstract) -> Bool {
        // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.1): a photo or a video of the person before its bytes stands
        // in its box, and its caption under it, as under a picture.
        if let messageFile = fileMessage.messageFile, !fileMessage.isOutgoing(), messageFile.fileType != .ready,
           !VoiceMessageHelper.isVoiceMessage(fileName: messageFile.fileName, filePath: nil),
           LargeFileRules.boxBeforeShape(of: LargeFileRules.kindBeforeBytes(of: messageFile.fileName)) != nil {
            return true
        }
        guard let messageFile = fileMessage.messageFile,
              fileMessage.isOutgoing() || messageFile.fileType == .ready,
              let path = messageFile.filePath(),
              inlineMediaSize(forFileAt: path, messageFile: messageFile) != nil else {
            return false
        }
        return true
    }

    func captionMessage(forFileAtStorageIndex storageIndex: Int) -> OCTMessageAbstract? {
        guard storageIndex >= 0, storageIndex < messages.count else {
            return nil
        }
        let file = messages[storageIndex]
        // KHANDAQ (media albums): the caption of an album is the album's (MediaAlbumLog), at its anchor.
        if let album = albumLog.album(containing: file) {
            return album.anchor.uniqueIdentifier == file.uniqueIdentifier ? album.caption : nil
        }
        // KHANDAQ (15.12.2026, inbox #171): a forwarded photo or video, the words of its line, wherever it stands.
        if let line = lineLog.line(of: file) {
            return isPictureLine(line) ? line : nil
        }
        return captionStorageIndex(forFileAtStorageIndex: storageIndex).map { messages[$0] }
    }

    /// KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): the storage index of the text the photo or the video at
    /// `storageIndex` shows as its caption by where it stands: the newer message (DESC order), sent just after the file
    /// (isCaption), or a person's words the log stood right before it (isLateCaption), never words that may be the
    /// caption of the picture older than them; of the two, the one that came first, the newer one when they came at once.
    /// nil for none. An album's item takes the album's caption alone (captionMessage), and a circle none (task 26).
    func captionStorageIndex(forFileAtStorageIndex storageIndex: Int) -> Int? {
        guard storageIndex >= 0, storageIndex < messages.count else {
            return nil
        }
        let file = messages[storageIndex]
        guard file.messageFile != nil, !albumLog.takes(file), !VideoMessage.isCircle(file, isGroup: false) else {
            return nil
        }
        let after = storageIndex > 0 ? messages[storageIndex - 1] : nil
        let before = storageIndex + 1 < messages.count ? messages[storageIndex + 1] : nil
        let forward = after.map { $0.messageText?.text?.isEmpty == false && isCaption($0, forFile: file) } ?? false
        let late = before.map {
            $0.messageText?.text?.isEmpty == false && !albumLog.takes($0) && !lineLog.hides($0)
                && isLateCaption($0, forFile: file)
        } ?? false
        // KHANDAQ (#122): merged ONLY if the file is actually shown inline.
        guard forward || late, isFileDisplayedInline(file) else {
            return nil
        }
        if late, let before = before, !forward || before.dateInterval < (after?.dateInterval ?? 0),
           !mayBeCaption(before, ofPictureAtStorageIndex: storageIndex + 2) {
            return storageIndex + 1
        }
        return forward ? storageIndex - 1 : nil
    }

    /// KHANDAQ (23.12.2026): whether `text` may be the caption of the photo or the video at `storageIndex`, the text
    /// standing just after it.
    private func mayBeCaption(_ text: OCTMessageAbstract, ofPictureAtStorageIndex storageIndex: Int) -> Bool {
        guard storageIndex >= 0, storageIndex < messages.count else {
            return false
        }
        let picture = messages[storageIndex]
        return picture.messageFile != nil && !VideoMessage.isCircle(picture, isGroup: false)
            && isCaption(text, forFile: picture) && isFileDisplayedInline(picture)
    }

    /// KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): the storage index of the photo or the video that shows
    /// the text at `storageIndex` as its caption (captionStorageIndex): the older message, or the newer one the log stood
    /// the text over; nil for none.
    func captionFileStorageIndex(ofTextAt storageIndex: Int) -> Int? {
        if captionStorageIndex(forFileAtStorageIndex: storageIndex + 1) == storageIndex {
            return storageIndex + 1
        }
        return captionStorageIndex(forFileAtStorageIndex: storageIndex - 1) == storageIndex ? storageIndex - 1 : nil
    }

    /// KHANDAQ (23.12.2026): the storage index of the row that draws the row at `storageIndex`, which has none of its
    /// own (isMergedCaptionRow): the file of a caption, before it or after it, else the next older row, as before; nil
    /// for a row of its own.
    func foldingRowStorageIndex(ofRowAt storageIndex: Int) -> Int? {
        if let file = captionFileStorageIndex(ofTextAt: storageIndex) {
            return file
        }
        return isMergedCaptionRow(storageIndex: storageIndex) ? storageIndex + 1 : nil
    }

    /// True if an incremental change touches a media caption (file row whose height depends on a
    /// separate caption message), so the table should reload rather than animate.
    func changeInvolvesCaption(insertions: [Int], modifications: [Int]) -> Bool {
        for index in insertions + modifications {
            guard index >= 0, index < messages.count else {
                continue
            }
            let message = messages[index]
            // KHANDAQ (media albums): a change of an album reloads when the album changed (refreshAlbumLog), and
            // redraws its entry in place otherwise.
            if albumLog.takes(message) {
                continue
            }
            if message.isCaption {
                return true
            }
            // KHANDAQ (#45): a receiver-inferred caption carries no isCaption flag — detect it so the
            // table reloads (rather than animates) and the neighbouring file row's height updates to
            // embed the caption instead of leaving it stale until the next scroll.
            if isMergedCaptionRow(storageIndex: index) {
                return true
            }
            if message.messageFile != nil, captionMessage(forFileAtStorageIndex: index) != nil {
                return true
            }
        }
        return false
    }

    /// True if the message at `storageIndex` is a caption that is merged into its file (no own row).
    func isMergedCaptionRow(storageIndex: Int) -> Bool {
        guard storageIndex >= 0, storageIndex < messages.count else {
            return false
        }
        let message = messages[storageIndex]
        // KHANDAQ (media albums): the rows an album draws in its entry have none of their own.
        // KHANDAQ (15.12.2026, inbox #171): nor does the line of a forwarded file, which its file draws.
        if albumLog.hides(message) || lineLog.hides(message) {
            return true
        }
        // The older message (DESC order) is the file it captions, or, KHANDAQ (23.12.2026, 2.4.4), the newer one the log
        // stood it over. An album's item, a circle and a file not shown inline take none (captionStorageIndex).
        return captionFileStorageIndex(ofTextAt: storageIndex) != nil
    }

    /// KHANDAQ (15.12.2026, inbox #171): whether `line` is the line of a forwarded photo or video with words, which
    /// stand under it as its caption.
    func isPictureLine(_ line: OCTMessageAbstract) -> Bool {
        guard let file = lineLog.file(ofLine: line), let name = file.messageFile?.fileName,
              !VideoMessage.isCircle(file, isGroup: false),
              [.photo, .video].contains(VideoMessage.kindOfName(name)),
              let text = MessageReplyHelper.plainBody(for: line) ?? line.messageText?.text,
              let words = ForwardHeaders.parseLine(text)?.words else {
            return false
        }
        return !words.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// KHANDAQ (15.12.2026, inbox #171): how this chat shows the line `line` of the file `file`: the line over the file,
    /// its side and the words of its caption (ForwardHeaders.shownLine).
    func shownLine(_ line: OCTMessageAbstract,
                   of file: OCTMessageAbstract) -> (line: String?, side: ForwardHeaders.Side, words: String) {
        let text = MessageReplyHelper.plainBody(for: line) ?? line.messageText?.text ?? ""
        let person = friend.flatMap { $0.isInvalidated ? nil : $0 }
        let name = person.map { NameDisplay.contactCleanName(nickname: nil, name: $0.name, publicKey: $0.publicKey) }
        let label = person.map {
            KhandaqNames.shownFallbackLabel(publicKey: $0.publicKey, role: .contact, language: NameDisplay.language)
        } ?? ""
        return ForwardHeaders.shownLine(text, inSavedMessages: chat.isSavedMessages, outgoing: file.isOutgoing(),
                                        authorName: name, authorLabel: label)
    }

    /// KHANDAQ (inbox #171): the line of the file `file`, or of the album it draws (its caption is its line); nil for
    /// none.
    func lineOver(_ file: OCTMessageAbstract) -> OCTMessageAbstract? {
        if let line = lineLog.line(of: file) {
            return line
        }
        guard let album = albumLog.album(anchoredAt: file), let caption = album.caption, album.isForwarded else {
            return nil
        }
        return caption
    }

    func inferredFileUTI(for messageFile: OCTMessageFile) -> String? {
        return ChatFileMediaLoader.inferredUTI(for: messageFile)
    }

    func mediaPixelSize(forFileAt path: String, isVideo: Bool) -> CGSize? {
        if let cached = mediaPixelSizeCache.object(forKey: path as NSString) {
            let size = cached.cgSizeValue
            return size.width > 0 && size.height > 0 ? size : nil
        }

        var result: CGSize = .zero
        let url = URL(fileURLWithPath: path)

        if isVideo {
            // KHANDAQ (task 18, I8): a video of the open second space is read through its resource loader.
            let asset = SpaceMedia.asset(url.path)
            if let track = asset.tracks(withMediaType: .video).first {
                let transformed = track.naturalSize.applying(track.preferredTransform)
                result = CGSize(width: abs(transformed.width), height: abs(transformed.height))
            }
        }
        else if let size = ChatFileMediaLoader.imagePixelSize(at: path) {
            result = size
        }

        guard result.width > 0, result.height > 0 else {
            return nil
        }
        mediaPixelSizeCache.setObject(NSValue(cgSize: result), forKey: path as NSString)
        return result
    }

    /// KHANDAQ (task 14, part 2): a file under way off screen runs no clock (AirTransferLine). KHANDAQ (task 48): the
    /// row keeps the height it goes off the screen at.
    func tableView(_ tableView: UITableView, didEndDisplaying cell: UITableViewCell, forRowAt indexPath: IndexPath) {
        rowHeights.note(cell.bounds.height, of: drawnMessageId(of: cell), in: tableView)
        (cell as? ChatGenericFileCell)?.displayChanged(false)
    }

    func tableView(_ tableView: UITableView, willDisplay cell: UITableViewCell, forRowAt indexPath: IndexPath) {
        if indexPath.row == 0 {
            toggleNewMessageView(show: false)
        }
        markIfPicked(cell, at: indexPath, in: tableView)

        // KHANDAQ (redesign stage 2): a message that just arrived or just left the tray rises into place.
        guard let entry = messageEntryIfPresent(atDisplayIndex: indexPath.row) else {
            return
        }
        arrivals.show(cell, in: tableView, flipped: true, id: entry.message.uniqueIdentifier)
        rowHeights.note(cell.bounds.height, of: entry.message.uniqueIdentifier, in: tableView)

        maybeLoadImageForCellAtPath(cell, indexPath: indexPath)
        (cell as? ChatGenericFileCell)?.displayChanged(true)
    }

    /// KHANDAQ (TF 143033): Delete and Forward act on the messages picked, not on the rows marked.
    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        pickRow(at: indexPath, of: tableView)
    }

    func tableView(_ tableView: UITableView, didDeselectRowAt indexPath: IndexPath) {
        unpickRow(at: indexPath, of: tableView)
        // KHANDAQ (redesign v2, C03 Select): taking back the last message picked ends Select, as in the list (CNT-07)
        // and in Android's action mode.
        if tableView.isEditing && pickedMessageIds.isEmpty {
            toggleTableViewEditing(false, animated: true)
        }
    }

    func tableView(_ tableView: UITableView, shouldShowMenuForRowAt indexPath: IndexPath) -> Bool {
        // KHANDAQ (#G5): iOS 13+ uses the native vertical context menu (contextMenuConfigurationForRowAt,
        // Telegram-style) — suppress the legacy horizontal UIMenuController there.
        if #available(iOS 13.0, *) {
            return false
        }
        guard !tableView.isEditing else {
            return false
        }
        guard let editable = tableView.cellForRow(at: indexPath) as? ChatEditable else {
            return false
        }

        if !editable.shouldShowMenu() {
            return false
        }

        selectedMenuIndexPath = indexPath
        editable.willShowMenu()

        return true
    }

    func tableView(_ tableView: UITableView, canPerformAction action: Selector, forRowAt indexPath: IndexPath, withSender sender: Any?) -> Bool {
        guard let cell = tableView.cellForRow(at: indexPath) as? ChatMovableDateCell else {
            return false
        }

        return cell.isMenuActionSupportedByCell(action)
    }

    func tableView(_ tableView: UITableView, performAction action: Selector, forRowAt indexPath: IndexPath, withSender sender: Any?) {
        // Dummy method to make tableView:shouldShowMenuForRowAtIndexPath: work.
    }

    // KHANDAQ (#G5 reaction-row): the system context menu can't host a floating reaction row, so 1:1
    // long-press is served by the custom unified popup (longPressOnTableView → presentContextPopup:
    // reaction bar + action list together). Returning nil here disables the system menu so the two
    // don't both fire on the same long-press. iOS 12 still uses the legacy UIMenuController path.
    @available(iOS 13.0, *)
    func tableView(_ tableView: UITableView, contextMenuConfigurationForRowAt indexPath: IndexPath, point: CGPoint) -> UIContextMenuConfiguration? {
        return nil
    }
}

extension ChatPrivateController: UIScrollViewDelegate {
    func scrollViewDidEndDragging(_ scrollView: UIScrollView, willDecelerate decelerate: Bool) {
        if scrollView === tableView, !decelerate {
            letReplyReturnsGoAtTheNewest()
        }
    }

    func scrollViewDidEndDecelerating(_ scrollView: UIScrollView) {
        if scrollView === tableView {
            letReplyReturnsGoAtTheNewest()
        }
    }

    /// KHANDAQ (#93-task): an empty chat has no rows, so indexPathsForVisibleRows is [] (contains == false) — treat
    /// "no rows" as already-at-bottom so the button stays hidden (and can't crash on tap).
    fileprivate var isNewestRowShown: Bool {
        guard let tableView = tableView else {
            return true
        }
        return tableView.showsNewestRow { isFoldedRow($0) }
    }

    /// KHANDAQ (media albums): the row stands for nothing of its own: an album's entry or a photo's draws it.
    fileprivate func isFoldedRow(_ row: Int) -> Bool {
        // KHANDAQ (TF 143032): the rows are the table's, which may be told of a change of the log a turn later.
        guard let entry = messageEntryIfPresent(atDisplayIndex: row) else {
            return false
        }
        return isMergedCaptionRow(storageIndex: entry.storageIndex)
    }

    /// KHANDAQ (29.11.2026, the way back from a quote): the person scrolled to the newest message: nothing to go back to.
    fileprivate func letReplyReturnsGoAtTheNewest() {
        guard !replyReturns.isEmpty, isNewestRowShown else {
            return
        }
        replyReturns.clear()
        toggleNewMessageView(show: false)
    }

    func scrollViewDidScroll(_ scrollView: UIScrollView) {
        guard let tableView = tableView else {
            return
        }
        guard scrollView === tableView else {
            return
        }
        // KHANDAQ (task 19 B): a look at what is seen once the log stands still for a moment.
        badgeJumps?.scheduleSeenCheck()

        // The window only grows, as in a group: capped at the messages there are now, it shrank when a message went
        // before the log heard of it, and the deletion then took one row more off it.
        if tableView.contentOffset.y > (tableView.contentSize.height - tableView.frame.size.height),
           visibleMessages < messages.count {
            let previous = visibleMessages

            visibleMessages = min(visibleMessages + Constants.MessagesPortionSize, messages.count)

            if visibleMessages != previous {
                // KHANDAQ (overlap fix): never reloadData synchronously from a scroll callback —
                // it can fire reentrantly inside endUpdates' own contentOffset adjustment.
                DispatchQueue.main.async { [weak self] in
                    self?.tableView?.reloadData()
                }
            }
        }

        // KHANDAQ (inbox #123): what came below and now stands seen is new no more; a place put back is the person's
        // to move from now on.
        seeNewBelow()
        if tableView.isTracking {
            resumeHeld = nil
        }
        // KHANDAQ (#93-task): show the jump-to-latest button whenever the newest row is off-screen.
        toggleNewMessageView(show: !isNewestRowShown)

        // Only while the person scrolls: opening the conversation, a new message or a layout pass
        // move the log as well, and the chip would flash for nothing.
        floatingDay.logMoved(day: floatingDayWords(), byThePerson: scrollView.isDragging || scrollView.isDecelerating)
    }
}

extension ChatPrivateController: ChatMovableDateCellDelegate {
    func chatMovableDateCellCopyPressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let entry = drawnEntry(of: cell) else {
            return
        }

        // KHANDAQ (#38, #154): the visible body of a text, the caption of a media bubble, else the photo
        // (ChatMessageCopy).
        copiedContent(of: entry.message, storageIndex: entry.storageIndex).copyToPasteboard(menuPasteboard)
    }

    func chatMovableDateCellDeletePressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let entry = drawnEntry(of: cell) else {
            return
        }
        let message = entry.message
        // KHANDAQ (inbox #146, docs/MESSAGE-MENU.md 2.2): a photo or a video goes with the caption under it.
        let rows = rowsDeleted(with: [entry])

        // KHANDAQ (#205): let the user pick the scope. Own message → «у меня»/«у всех»; an incoming
        // message can only be removed locally so we skip straight to a single «Удалить».
        showDeleteScopeConfirmation(messagesCount: 1,
                                    canDeleteForEveryone: message.isOutgoing(),
                                    barButtonItem: nil,
                                    sourceView: cell,
                                    deleteForMe: { [unowned self] in
            // KHANDAQ (audit #11): the peer may retract this message (incoming KQ delete invalidates the
            // Realm row) while the scope sheet is open; touching an invalidated object throws an
            // uncatchable RLMException. Bail if it's gone.
            let here = rows.filter { !$0.isInvalidated }
            guard !here.isEmpty else { return }
            self.submanagerChats?.removeMessages(here)
        }, deleteForEveryone: { [unowned self] in
            // KHANDAQ (#179): own message is also retracted on the peer (KQ delete packet).
            for row in rows where !row.isInvalidated {
                self.submanagerChats?.deleteMessage(forBoth: row)
            }
        })
    }

    func chatMovableDateCellMorePressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): nothing for a message gone meanwhile.
        guard let tableView = tableView, drawnEntry(of: cell) != nil else {
            return
        }
        toggleTableViewEditing(true, animated: true)

        // "Select" starts with the message it was picked on already checked.
        pickMessage(drawnBy: cell, in: tableView)
    }

    func chatMovableDateCellReplyPressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let shown = drawnEntry(of: cell)?.message else {
            return
        }
        // KHANDAQ (media albums, DESIGN-media-albums.md 5.1): a reply to an album names its item 0 and quotes the album.
        let album = cell is ChatAlbumCell ? album(anchoredAt: shown) : nil
        let message = album?.replyTarget ?? shown
        closeSearchForTheField()
        // KHANDAQ (0.2.56): your friend knows you by your profile name and your key.
        // The reply header travels with the name toxcore announces (docs/NAMES.md §3.5).
        let own = ChatReplyController.OwnAuthor(name: submanagerUser?.userName(), publicKey: submanagerUser?.publicKey) // names: raw
        replyController.startReply(to: message, submanagerObjects: submanagerObjects, own: own, theme: theme,
                                   quoting: album.map(MediaAlbumActions.quote(of:)))
        // The reply header travels in the same message, so it counts against the length limit.
        updateComposeLimit()
        _ = chatInputView.becomeFirstResponder()
    }

    func chatMovableDateCellForwardPressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let message = drawnEntry(of: cell)?.message else {
            return
        }
        // KHANDAQ (inbox #153): a photo or a video goes with the caption under it.
        MessageForwarder.presentForwardPicker(for: message, caption: pictureCaption(of: message),
                                              line: lineLog.line(of: message), from: self, sourceView: cell)
    }

    /// KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2, section 2.2): Save to Saved Messages of the menu: the
    /// message as Forward takes it (a photo or a video with the caption under it, a file with its line), kept at once.
    func saveToSavedPressed(_ cell: ChatMovableDateCell) {
        guard let message = drawnEntry(of: cell)?.message else {
            return
        }
        MessageForwarder.saveToSaved([MessageForwarder.picked(message, caption: pictureCaption(of: message),
                                                              line: lineLog.line(of: message))], from: self)
    }

    /// KHANDAQ (17.12.2026, docs/MESSAGE-MENU.md version 3, section 2.2): Save to phone of the photo or the video of
    /// `cell`: asked first, then into the gallery as Save all does.
    func saveToPhonePressed(_ cell: ChatMovableDateCell) {
        guard let message = drawnEntry(of: cell)?.message, !message.isInvalidated,
              let path = message.messageFile?.filePath() else {
            return
        }
        MediaAlbumActions.presentSaveToPhone(path: path, from: self, sourceView: cell)
    }

    // KHANDAQ (#G5): pin the message for this chat and show the tap-to-jump banner atop the chat.
    func chatMovableDateCellPinPressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let message = drawnEntry(of: cell)?.message else {
            return
        }
        pinMessage(id: message.uniqueIdentifier)
    }

    /// KHANDAQ (inbox #110, 04.12.2026): Pin adds the message to the pins of the chat, after the others, and the strip
    /// shows it.
    fileprivate func pinMessage(id: String?) {
        guard let id = id else {
            return
        }
        changePins { $0.pin(id) }
    }

    /// KHANDAQ (inbox #110): Unpin in the menu of a message takes only its pin away.
    fileprivate func unpinMessage(id: String?) {
        guard let id = id else {
            return
        }
        changePins { $0.unpin(id) }
    }

    private func changePins(_ change: (inout ChatPins) -> Void) {
        pins.change(inChat: chat.uniqueIdentifier, change)
        refreshPinnedBanner()
    }

    /// Show/refresh (or hide) the pinned-message banner based on the stored pins for this chat. KHANDAQ (inbox #110,
    /// 04.12.2026): it shows one of several pins, "N of M"; a pin whose message is gone, deleted here or by its author,
    /// goes with it.
    func refreshPinnedBanner() {
        guard let message = pins.refresh(inChat: chat.uniqueIdentifier, messages: messages), let title = pins.title else {
            setPinnedStripVisible(false)
            return
        }

        // KHANDAQ (redesign stage 2): the pinned message lies as a quiet strip under the header, in the
        // stack above the log, so the log no longer needs room kept free under a floating card.
        // KHANDAQ (inbox #153): a picture by the caption under it, its album's for an item.
        pinnedStrip.configure(title: title, text: ChatPrivateController.pinnedPreview(for: message,
                                                                                      caption: captionShown(under: message)))
        setPinnedStripVisible(true)
    }

    private func setPinnedStripVisible(_ visible: Bool) {
        guard pinnedStrip.isHidden == visible else {
            return
        }
        let changes = {
            self.pinnedStrip.isHidden = !visible
            self.view.layoutIfNeeded()
        }
        if view.window != nil {
            UIView.animate(withDuration: KQMotion.duration(KQMotion.layout), delay: 0, options: [.curveEaseOut, .beginFromCurrentState], animations: changes, completion: nil)
        }
        else {
            changes()
        }
    }

    /// KHANDAQ (task 27): the words as drawn, without the emoji the rules hide. KHANDAQ (inbox #153, design/DESIGN.md
    /// "Pinned messages"): a photo or a video with a caption, the start of its caption, as its bubble shows it; it named
    /// the file of the photo.
    static func pinnedPreview(for message: OCTMessageAbstract, caption: OCTMessageAbstract? = nil) -> String {
        // KHANDAQ (15.12.2026, inbox #171): of the line of a forwarded picture, the words under it.
        if let caption = caption, !caption.isInvalidated, message.messageFile != nil,
           let words = MessageReplyHelper.plainBody(for: caption).map({ ForwardHeaders.lineWords($0) }), !words.isEmpty {
            return EmojiShown.line(words)
        }
        if let text = message.messageText?.text, !text.isEmpty {
            return EmojiShown.line(MessageReplyHelper.plainBody(for: message) ?? text)
        }
        if let file = message.messageFile {
            if VoiceMessageHelper.isVoiceMessage(fileName: file.fileName, filePath: nil) {
                return String(localized: "voice_message_label")
            }
            // KHANDAQ (task 26): a circle by its length.
            if let ms = VideoMessage.circleMs(of: message, isGroup: false) {
                return VideoMessageWords.line(lengthMs: ms)
            }
            return NameDisplay.text(file.fileName) ?? String(localized: "chat_pinned_banner_title")
        }
        return String(localized: "chat_pinned_banner_title")
    }

    /// KHANDAQ (inbox #110): a tap brings up the message the strip shows, and the strip moves on to the pin before it.
    @objc private func pinnedBannerTapped() {
        guard let id = pins.moveOn() else {
            return
        }
        // KHANDAQ (inbox #181): the strip stands over the list of what a search found: the log it moves shows again.
        searchStepper.hideList()
        refreshPinnedBanner()
        jumpToPinnedMessage(id: id)
    }

    /// KHANDAQ (inbox #110): the cross unpins the message the strip shows; the strip shows the pin before it.
    @objc private func pinnedBannerClosePressed() {
        changePins { $0.unpinShown() }
    }

    /// Scroll to the pinned message (mirrors the global-search jump: expand the paging window first).
    private func jumpToPinnedMessage(id: String) {
        guard let tableView = tableView else {
            return
        }
        var storageIndex: Int?
        for i in 0..<messages.count where messages[i].uniqueIdentifier == id {
            storageIndex = i
            break
        }
        guard let targetStorageIndex = storageIndex else {
            return
        }
        if targetStorageIndex >= visibleMessages {
            visibleMessages = min(messages.count, targetStorageIndex + Constants.MessagesPortionSize)
            tableView.reloadData()
            tableView.layoutIfNeeded()
        }
        let rows = tableView.numberOfRows(inSection: 0)
        for row in 0..<rows where messageEntry(atDisplayIndex: row).message.uniqueIdentifier == id {
            let indexPath = IndexPath(row: row, section: 0)
            // KHANDAQ (inbox #110): as the jump to a quoted message (ChatReplyController.bringUp), without animation
            // under Reduce Motion.
            let animated = !UIAccessibilityIsReduceMotionEnabled() && UIView.areAnimationsEnabled
            DispatchQueue.main.async {
                tableView.scrollToRow(at: indexPath, at: .middle, animated: animated)
                // KHANDAQ (owner, 01.12.2026, bubbles): the pinned message lights up, as the message of a tapped quote does.
                DispatchQueue.main.asyncAfter(deadline: .now() + (animated ? 0.35 : 0)) {
                    if let cell = tableView.cellForRow(at: indexPath) {
                        AirBubbleLight.glow(on: cell)
                    }
                }
            }
            break
        }
    }

    // KHANDAQ (#208): edit an own text message via an inline editor, then push the change (packet 186).
    func chatMovableDateCellEditPressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let message = drawnEntry(of: cell)?.message else {
            return
        }
        presentMessageEditor(for: message)
    }

    /// The editor of an own text, for the log and for a message waiting in the tray. KHANDAQ (28.11.2026): in the field,
    /// with the "Editing" bar over it (ChatMessageEditor); it was a one-line alert. The rules are asked again here: the
    /// 48 hours may have run out since the menu was drawn.
    /// KHANDAQ (task 24): `isCaption`, the message is the caption of a photo, a video, a file or an album, edited from the
    /// menu of its picture; saved empty, it goes.
    fileprivate func presentMessageEditor(for message: OCTMessageAbstract, isCaption: Bool = false) {
        guard ChatMessageEditRules.canEdit(message, inSavedMessages: chat.isSavedMessages),
              let text = message.messageText?.text else {
            AirToast.show(String(localized: "air_tray_edit_unavailable"), in: view, above: replyController.previewView)
            return
        }
        closeSearchForTheField()
        messageEditor.begin(message, parts: MessageReplyHelper.editableParts(text), isSaved: chat.isSavedMessages,
                            isCaption: isCaption)
        updateEditInTransit()
    }

    /// KHANDAQ (redesign v2, C03 editPending): the plate of an edit says In transit, with Cancel sending under it,
    /// while the message edited still waits in the tray (the tray's own check, trayMessage); once it leaves, the plate
    /// of an edit again, and what the editor does with a message that left applies (no second copy, no receipt made
    /// up).
    fileprivate func updateEditInTransit() {
        guard let id = messageEditor?.session?.messageId else {
            return
        }
        replyController.previewView.setEditInTransit(trayMessage(id: id) != nil)
    }

    /// Cancel sending under the plate: the edit ends first with nothing of it saved, then the message is called off as
    /// the tray's Cancel sending calls it off (performTrayAction).
    fileprivate func cancelSendingOfTheEdit() {
        guard let id = messageEditor?.session?.messageId else {
            return
        }
        messageEditor.cancel()
        performTrayAction(.cancel, id: id)
    }

    /// KHANDAQ (task 24): the caption Edit in the menu of `message` changes: the one under the picture of a photo, a video
    /// or a file of ours, or the one of its album, when the rules of editing a text let it (ChatMessageEditRules).
    func editableCaption(under message: OCTMessageAbstract, cell: ChatMovableDateCell) -> OCTMessageAbstract? {
        // KHANDAQ (15.12.2026, inbox #171): never the line of a forwarded file or album, which no edit changes.
        guard !(cell is ChatBaseTextCell), let caption = captionShown(under: message),
              lineLog.file(ofLine: caption) == nil, albumLog.album(containing: message)?.isForwarded != true,
              ChatMessageEditRules.canEdit(caption, inSavedMessages: chat.isSavedMessages) else {
            return nil
        }
        return caption
    }

    // KHANDAQ (#192): quick reaction bar — one tap toggles the own reaction on the message
    func chatMovableDateCellReactPressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let shown = drawnEntry(of: cell)?.message else {
            return
        }
        // KHANDAQ (media albums, DESIGN-media-albums.md 5.4): an album's reaction anchors on its item 0.
        let album = cell is ChatAlbumCell ? album(anchoredAt: shown) : nil
        let message = album?.replyTarget ?? shown
        // KHANDAQ (MSG-45, task 52): no bar where a reaction cannot go (QuickReaction.takes, D10).
        guard quickReactionTakes(message) else {
            return
        }
        presentReactionPicker(for: message, sourceView: cell)
    }

    /// KHANDAQ (21.12.2026; design/DESIGN.md, "Reactions inside the bubble"): a tap on a chip toggles ours with its
    /// emoji, as a pick in the bar does: ours with that emoji, or none where the chip holds ours. An album's reaction
    /// anchors on its item 0.
    func chatMovableDateCellReactionTapped(_ cell: ChatMovableDateCell, emoji: String) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let shown = drawnEntry(of: cell)?.message else {
            return
        }
        let message = (cell is ChatAlbumCell ? album(anchoredAt: shown)?.replyTarget : nil) ?? shown
        // KHANDAQ (MSG-45, task 52): only where the bar of the menu goes (QuickReaction.takes, D10).
        guard !message.isInvalidated, quickReactionTakes(message) else {
            return
        }
        submanagerChats?.toggleReaction(onMessage: message, emoji: emoji)
    }

    /// KHANDAQ (inbox #185; design/DESIGN.md, "The history of an edit"): what the text of the row, or the caption under
    /// its picture, an album's too, said before.
    func chatMovableDateCellEditedTapped(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let shown = drawnEntry(of: cell)?.message,
              let edited = cell is ChatBaseTextCell ? shown : captionShown(under: shown),
              let sheet = AirEditHistoryController(message: edited) else {
            return
        }
        presentOverLog(sheet)
    }

    func presentReactionPicker(for message: OCTMessageAbstract, sourceView: UIView) {
        showReactionBar(for: message, cell: sourceView)
    }

    /// KHANDAQ (#192): Telegram-style horizontal reaction bar floating above the message bubble.
    func showReactionBar(for message: OCTMessageAbstract, cell: UIView) {
        let rect: CGRect
        if let editable = cell as? ChatEditable {
            rect = cell.convert(editable.menuTargetRect(), to: view)
        } else {
            rect = cell.convert(cell.bounds, to: view)
        }
        reactionPopup.present(in: view, aboveRect: rect,
                              currentEmoji: ChatReactionsFormat.ownEmoji(from: message.reactionsJSON),
                              dark: ThemeAppearance.isDarkMode) { [weak self] emoji in
            // KHANDAQ (audit #11): the message can be retracted by the peer while the reaction bar is open.
            guard let self = self, !message.isInvalidated else { return }
            self.submanagerChats?.toggleReaction(onMessage: message, emoji: emoji)
        }
    }
}

/// KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md): the double tap on the messages of a chat with a person and of Saved
/// Messages, through the function the bar of the menu calls.
extension ChatPrivateController: QuickReactionScreen {
    var quickReactionLog: UITableView? {
        return tableView
    }

    func quickReactionMessage(of cell: ChatMovableDateCell) -> OCTMessageAbstract? {
        guard let shown = drawnEntry(of: cell)?.message else {
            return nil
        }
        return quickReactionTarget(drawn: shown, in: cell)
    }

    /// The message a reaction on the row of `cell`, drawn with `shown`, goes to: an album's on its item 0
    /// (DESIGN-media-albums.md 5.4).
    fileprivate func quickReactionTarget(drawn shown: OCTMessageAbstract, in cell: ChatMovableDateCell) -> OCTMessageAbstract {
        return (cell is ChatAlbumCell ? album(anchoredAt: shown)?.replyTarget : nil) ?? shown
    }

    func quickReactionTakes(_ message: OCTMessageAbstract) -> Bool {
        return QuickReaction.takes(message, in: chat.isSavedMessages ? .saved : .person, groupMayReact: false,
                                   choosing: tableView?.isEditing == true)
    }

    func quickReactionToggle(_ message: OCTMessageAbstract, emoji: String) {
        submanagerChats?.toggleReaction(onMessage: message, emoji: emoji)
    }

    /// The row of `cell` is drawn again with `shown`: its action of a screen reader, and the chip of a double tap coming
    /// in, for the message a reaction on the row goes to, which the row keeps; nothing of the log is looked up for it.
    fileprivate func quickReactionRowDrawn(_ cell: ChatMovableDateCell, drawn shown: OCTMessageAbstract) {
        let target = quickReactionTarget(drawn: shown, in: cell)
        quickReactionTaps?.offerAction(on: cell, target: target)
        QuickReactionFeedback.arrive(in: cell, messageId: target.isInvalidated ? nil : target.uniqueIdentifier)
    }
}

extension ChatPrivateController: ChatReplySwipeDelegate {
    func chatCellCanReply(_ cell: ChatMovableDateCell) -> Bool {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id (drawnEntry(of:)).
        guard let tableView = tableView, !tableView.isEditing, let message = drawnEntry(of: cell)?.message else {
            return false
        }
        // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a row from a push is not yet a text to
        // quote: its text has not come.
        if (message.messageText?.pushRow ?? 0) != 0 {
            return false
        }
        // As on Android: a message there is something to quote from (a text or a file), not a call.
        return MessageReplyHelper.previewText(for: message) != nil
    }

    func chatCellDidRequestReply(_ cell: ChatMovableDateCell) {
        chatMovableDateCellReplyPressed(cell)
    }
}

extension ChatPrivateController: UIGestureRecognizerDelegate {
    /// KHANDAQ (0.2.56): the row a sideways drag starts on decides what the drag is. Toward the start edge
    /// on a message that can be answered, it is the swipe to reply (ChatReplySwipe). This pan, which slides
    /// the rows aside to show their time, begins only where a time is hidden: on a row that reveals its
    /// time (revealsTime; transcript entries, files and calls show theirs in their own column), and only
    /// while "Always show date on Messages" is off, as panOnTableView moves nothing otherwise. It used to
    /// begin on any sideways drag, with nothing to show, and so took the drag from the swipe to reply.
    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard let panGR = gestureRecognizer as? UIPanGestureRecognizer else {
            return false
        }

        guard UserDefaultsManager().DateonmessageMode == false,
              let tableView = tableView,
              let indexPath = tableView.indexPathForRow(at: panGR.location(in: tableView)),
              let cell = tableView.cellForRow(at: indexPath) as? ChatMovableDateCell,
              cell.revealsTime else {
            return false
        }

        let translation = panGR.translation(in: panGR.view)

        return fabsf(Float(translation.x)) > fabsf(Float(translation.y))
    }
}

private extension ChatPrivateController {
    func createNavigationViews() {
        titleView = ChatPrivateTitleView()
        // KHANDAQ (Figma): Telegram-style, the tile and the name are LEFT-aligned next to the back
        // button, so the title view is installed as a left bar item (see installTitleLeftItem) and the
        // centered titleView slot is left empty. A nav bar only measures a custom bar-item view once, so
        // when the title's size changes we re-install it to force a re-measure.
        titleView.onSizeChanged = { [weak self] in
            self?.installTitleLeftItem()
        }

        // KHANDAQ (redesign stage 2): the header opens and closes the dossier. "For yourself" and a
        // removed contact have none (opensDossier is false there).
        titleView.addTarget(self, action: #selector(ChatPrivateController.titleViewTapped), for: .touchUpInside)

        // create correct navigation buttons
        toggleTableViewEditing(false, animated: false)
    }

    /// KHANDAQ (Figma): install the Telegram-style avatar+name as a left bar item (supplementing the
    /// back button). Skipped while the multi-select edit toolbar owns the left items.
    func installTitleLeftItem() {
        guard tableView?.isEditing != true else {
            return
        }
        navigationItem.leftItemsSupplementBackButton = true
        // KHANDAQ (iOS 27, 19.12.2026; as on Android): the arrow, the photo and the name in one item: the title draws the
        // way back (DrawsStackBack).
        navigationItem.drawsOwnBack = true
        navigationItem.leftBarButtonItems = [titleView.makeBarItem()]
    }

    @objc func titleViewTapped() {
        toggleDossier()
    }

    func createTableView() {
        let tableView = UITableView()
        self.tableView = tableView
        tableView.dataSource = self
        tableView.delegate = self
        tableView.transform = CGAffineTransform(a: 1, b: 0, c: 0, d: -1, tx: 0, ty: 0)
        // KHANDAQ (#37): the table is y-flipped (d:-1), so contentInset.top renders at the VISUAL
        // bottom — a small gap so the newest message clears the input bar instead of touching it.
        tableView.contentInset.top = 10.0
        tableView.scrollIndicatorInsets.top = 10.0
        tableView.scrollsToTop = false
        tableView.allowsSelection = false
        tableView.estimatedRowHeight = AirBubbleMetrics.estimatedRowHeight
        // KHANDAQ (owner, 01.12.2026, bubbles): the log stands on the ground the bubbles are told by; the bars around it
        // keep the surface of the screen. KHANDAQ (task 16, part 3): that ground is `chat-ground`, the theme's or the
        // person's Chat background (Air's is `bg`). KHANDAQ (task 16, stage 3): the wallpaper under the log draws it
        // (ChatWallpaperView, installed below once the log is in the view), and the log itself is clear.
        tableView.allowsMultipleSelectionDuringEditing = true
        // KHANDAQ (redesign v2, C03 Select): the check of a row in Select on the switch's action colour, as the list's
        // (AirListDataSource); it was the system's blue.
        tableView.tintColor = KQColor.switchOn
        tableView.separatorStyle = .none
        // KHANDAQ (#37): Telegram-style — drag the message list toward the keyboard to dismiss it
        // (works on the y-flipped table; the interactive dismiss tracks the finger in window coords).
        tableView.keyboardDismissMode = .interactive

        view.addSubview(tableView)
        // KHANDAQ (task 16, stage 3, part 2): the person's own wallpaper for this chat, else that of every chat; Saved
        // Messages and a removed contact have no key and draw that of every chat.
        ChatWallpaperView.install(under: tableView, in: view, chat: ChatWallpaperTarget.key(of: chat))
        NotificationCenter.default.addObserver(self, selector: #selector(ChatPrivateController.chatWallpaperChanged),
                                               name: ThemeAppearance.chatWallpaperDidChangeNotification, object: nil)

        tableView.register(ChatMovableDateCell.self, forCellReuseIdentifier: ChatMovableDateCell.staticReuseIdentifier)
        tableView.register(AirEntryTextCell.self, forCellReuseIdentifier: AirEntryTextCell.staticReuseIdentifier)
        tableView.register(ChatIncomingCallCell.self, forCellReuseIdentifier: ChatIncomingCallCell.staticReuseIdentifier)
        tableView.register(ChatOutgoingCallCell.self, forCellReuseIdentifier: ChatOutgoingCallCell.staticReuseIdentifier)
        tableView.register(ChatIncomingFileCell.self, forCellReuseIdentifier: ChatIncomingFileCell.staticReuseIdentifier)
        tableView.register(ChatOutgoingFileCell.self, forCellReuseIdentifier: ChatOutgoingFileCell.staticReuseIdentifier)
        tableView.register(ChatAlbumCell.self, forCellReuseIdentifier: ChatAlbumCell.staticReuseIdentifier)
        tableView.register(ChatCircleCell.self, forCellReuseIdentifier: ChatCircleCell.staticReuseIdentifier)
        tableView.register(AirSystemLineCell.self, forCellReuseIdentifier: AirSystemLineCell.reuseIdentifier)

        tableViewTapGestureRecognizer = UITapGestureRecognizer(target: self, action: #selector(ChatPrivateController.tapOnTableView))
        // KHANDAQ: don't cancel touches in the table. This keyboard-dismiss tap defaults to
        // cancelsTouchesInView=true, which swallowed taps on the reply-quote control (a custom
        // UIControl — UIKit doesn't auto-prioritise it the way it does a UIButton), so tapping a
        // reply quote in 1:1 chats never jumped to the original message. Group chats have no such
        // table tap gesture, which is exactly why reply-tap worked there but not in 1:1.
        tableViewTapGestureRecognizer.cancelsTouchesInView = false
        tableView.addGestureRecognizer(tableViewTapGestureRecognizer)

        let panGR = UIPanGestureRecognizer(target: self, action: #selector(ChatPrivateController.panOnTableView(_:)))
        panGR.delegate = self
        tableView.addGestureRecognizer(panGR)

        // KHANDAQ (#G5 reaction-row): custom Telegram-style long-press popup (reaction bar + action menu
        // together). Replaces the system context menu on iOS 13+ (which can't host a reaction row). No
        // delegate — gestureRecognizerShouldBegin returns false for non-pan recognizers, which would
        // block it; the default delegate lets it coexist with scroll (movement cancels the press).
        let longPressGR = UILongPressGestureRecognizer(target: self, action: #selector(ChatPrivateController.longPressOnTableView(_:)))
        longPressGR.minimumPressDuration = 0.4
        tableView.addGestureRecognizer(longPressGR)

        // KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md): a double tap on a message puts the double-tap reaction.
        quickReactionTaps = QuickReactionTaps(screen: self, log: tableView)
    }

    @objc func longPressOnTableView(_ gesture: UILongPressGestureRecognizer) {
        guard gesture.state == .began, let tableView = tableView, !tableView.isEditing else {
            return
        }
        let point = gesture.location(in: tableView)
        guard let indexPath = tableView.indexPathForRow(at: point),
              let cell = tableView.cellForRow(at: indexPath) as? ChatMovableDateCell else {
            return
        }
        if let editable = cell as? ChatEditable, !editable.shouldShowMenu() {
            return
        }
        // KHANDAQ (01.12.2026): the link under the finger, for Copy Link, before the keyboard moves the log.
        // KHANDAQ (MSG-17): of a text, and of the caption of a photo, a video, a file or an album
        // (ChatGenericFileCell).
        let pressedLink = (cell as? ChatPressedLinkFinding)?.link(at: gesture.location(in: cell))
        if #available(iOS 10.0, *) {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        }
        // KHANDAQ (beta 8251): the popup is laid out over the whole screen, so with the keyboard up its lower
        // rows (all of them, for a message near the field) stood under the keyboard and could not be reached.
        // The keyboard goes down first, and the popup opens around the message where the log then shows it.
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard drawnEntry(of: cell) != nil else {
            return
        }
        guard isKeyboardShown, let messageId = drawnMessageId(of: cell) else {
            presentContextPopup(for: cell, indexPath: indexPath, pressedLink: pressedLink)
            return
        }
        putKeyboardAway { [weak self] in
            // KHANDAQ (TF 143033): the row that shows the message now, which is still here.
            guard let self = self, self.view.window != nil, let tableView = self.tableView, !tableView.isEditing,
                  let cell = self.shownCell(drawing: messageId, preferring: cell, in: tableView),
                  let indexPath = tableView.indexPath(for: cell), self.drawnEntry(of: cell) != nil else {
                return
            }
            self.presentContextPopup(for: cell, indexPath: indexPath, pressedLink: pressedLink)
        }
    }

    // KHANDAQ (#G5 reaction-row): the unified Telegram popup — reaction bar above + action list below,
    // one dimmed backdrop. Reuses the exact per-cell handlers the system menu used, minus "React"
    // (the bar handles it). Reactions and actions are gated by the cell exactly as before.
    fileprivate func presentContextPopup(for cell: ChatMovableDateCell, indexPath: IndexPath, pressedLink: String?) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let shown = drawnEntry(of: cell)?.message else {
            return
        }
        // KHANDAQ (media albums, DESIGN-media-albums.md 5.4): the menu of an album reacts on its item 0.
        let message = (cell is ChatAlbumCell ? album(anchoredAt: shown)?.replyTarget : nil) ?? shown
        let actions = contextActions(for: cell, indexPath: indexPath, pressedLink: pressedLink)

        let editable = cell as? ChatEditable
        let bubbleRectInCell = editable?.menuTargetRect() ?? cell.bounds
        let rect = cell.convert(bubbleRectInCell, to: view)
        // KHANDAQ (#G5): lifted-bubble snapshot (Telegram-style) — taken before willShowMenu so it captures
        // the pristine bubble; nil-safe (falls back to the dimmed real bubble).
        // KHANDAQ (inbox #56, 29.11.2026): the beginning of the message, drawn whole even out of sight (messageSnapshot),
        // and the menu over the bottom of the log: the field, what is over it and the keyboard stay clear.
        let snapshot = ChatReactionPopup.messageSnapshot(of: cell, rect: bubbleRectInCell, maxHeight: view.bounds.height)
        let logBottom = tableView.map { view.convert($0.bounds, from: $0).maxY }
        // KHANDAQ (#G5 reaction-row): suppress the bubble's own text-selection/loupe while the popup is
        // up (mirrors the legacy UIMenuController willShow/Hide), then restore it (keeps links tappable).
        editable?.willShowMenu()
        reactionPopup.presentMenu(in: view, aroundRect: rect,
                                  currentEmoji: ChatReactionsFormat.ownEmoji(from: message.reactionsJSON),
                                  dark: ThemeAppearance.isDarkMode, actions: actions,
                                  bubbleSnapshot: snapshot,
                                  keepingAbove: logBottom,
                                  // KHANDAQ (MSG-45, task 52, D10): the bar only where a reaction can go, the lines a
                                  // double tap reacts on: no call line, no message of the person without its id.
                                  showsReactions: quickReactionTakes(message),
                                  footer: menuFooter(for: message, cell: cell),
                                  deletesIn: AutoDeleteWords.menuLine(of: message),
                                  onPick: { [weak self] emoji in
                                      // KHANDAQ (audit #11): guard against a peer-retracted (invalidated) message.
                                      guard let self = self, !message.isInvalidated else { return }
                                      self.submanagerChats?.toggleReaction(onMessage: message, emoji: emoji)
                                  },
                                  onDismiss: { editable?.willHideMenu() })
    }

}

/// KHANDAQ (01.12.2026): the actions of the menu, open to the tests as the group's are (groupContextActions).
extension ChatPrivateController {
    /// KHANDAQ (wave 1, 30.11.2026): the actions of the long-press menu of the message at `indexPath`, in the order of
    /// ChatMessageMenu, each on the handler the system menu used. `pressedLink` is the link the long press was on.
    /// KHANDAQ (TF 143033): the message is the one `cell` was drawn with, found by its id, not by the row.
    func contextActions(for cell: ChatMovableDateCell, indexPath: IndexPath, pressedLink: String? = nil) -> [ChatContextMenuAction] {
        // KHANDAQ (TF 143033): the row as it was drawn, found again by the id of its message; no menu once it is gone.
        guard let entry = drawnEntry(of: cell) else {
            return []
        }
        let message = entry.message
        let shownId = message.uniqueIdentifier
        let isPinned = ChatPinStore.isPinned(messageId: shownId, inChat: chat.uniqueIdentifier)
        let copied = copiedContent(of: message, storageIndex: entry.storageIndex)
        var facts = ChatMessageMenuFacts()
        facts.canReply = cell.isMenuActionSupportedByCell(#selector(ChatMovableDateCell.replyAction))
        // KHANDAQ (task 57): a row from a push offers Copy only.
        facts.fromPush = (message.messageText?.pushRow ?? 0) != 0
        facts.canEdit = cell.isMenuActionSupportedByCell(#selector(ChatMovableDateCell.editMessageAction))
        // KHANDAQ (task 24): the menu of a photo, a video, a file or an album edits its caption (an album's, under any of
        // its items: captionShown).
        let caption = editableCaption(under: message, cell: cell)
        facts.canEdit = facts.canEdit || caption != nil
        facts.isPinned = isPinned
        facts.copied = copied
        facts.link = copied.link(pressed: pressedLink)
        facts.canTranslate = ChatMessageTranslation.isAvailable
        // KHANDAQ (X-1, docs/MESSAGE-MENU.md section 2.1): Forward only for a file that is here.
        facts.isFile = message.messageFile != nil
        facts.isHere = ChatMessageMenu.isHere(message)
        // KHANDAQ (17.12.2026, docs/MESSAGE-MENU.md version 3): a photo or a video that is here goes to the phone.
        facts.isPicture = ChatMessageMenu.isPicture(message)
        // KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2): no Save to Saved Messages where the message is kept.
        facts.inSavedMessages = chat.isSavedMessages
        // KHANDAQ (media albums, DESIGN-media-albums.md 1.4): the menu of an album acts on all of it.
        let album = cell is ChatAlbumCell ? album(anchoredAt: message) : nil
        let tiles = (cell as? ChatAlbumCell)?.gridView.tiles.filter { !$0.isHidden }.map { $0.model } ?? []
        if let album = album {
            MediaAlbumActions.fill(&facts, with: album, tiles: tiles, pressedLink: pressedLink)
        }
        let link = facts.link
        return ChatMessageMenu.actions(for: ChatMessageMenu.items(for: facts)) { [weak self] item in
            // KHANDAQ (TF 143033): the actions take the message the menu was opened on, from the row that shows it now;
            // a reload of the log while the menu was open may have given its cell another one.
            guard let self = self, let cell = self.shownCell(drawing: shownId, preferring: cell, in: self.tableView) else {
                return
            }
            if let album = album, self.performAlbumMenuItem(item, album: album, tiles: tiles, cell: cell) {
                return
            }
            switch item {
                case .reply:
                    self.chatMovableDateCellReplyPressed(cell)
                case .edit:
                    if let caption = caption {
                        self.presentMessageEditor(for: caption, isCaption: true)
                        return
                    }
                    self.chatMovableDateCellEditPressed(cell)
                case .pin:
                    self.pinMessage(id: shownId)
                case .unpin:
                    // KHANDAQ (0.2.65, tester feedback): the pinned message offers to unpin it. KHANDAQ (inbox #110): only
                    // its own pin goes; the cross on the strip unpins the message the strip shows.
                    self.unpinMessage(id: shownId)
                case .copyText, .copyPhoto:
                    self.chatMovableDateCellCopyPressed(cell)
                case .copyLink:
                    if let link = link {
                        self.menuPasteboard.string = link
                    }
                case .translate:
                    if case .text(let words) = copied {
                        ChatMessageTranslation.present(words, from: self)
                    }
                case .forward:
                    self.chatMovableDateCellForwardPressed(cell)
                case .saveToSaved:
                    self.saveToSavedPressed(cell)
                case .saveToPhone:
                    self.saveToPhonePressed(cell)
                case .delete:
                    self.chatMovableDateCellDeletePressed(cell)
                case .report:
                    break
                case .select:
                    self.chatMovableDateCellMorePressed(cell)
                case .copyCaption, .saveAll, .downloadAll, .showAll, .sendAgain, .cancelSending:
                    break
            }
        }
    }
}

private extension ChatPrivateController {
    /// What Copy takes from the message at `storageIndex`: its words, the caption of its file, or its photo.
    func copiedContent(of message: OCTMessageAbstract, storageIndex: Int) -> ChatMessageCopy {
        guard !message.isInvalidated else {
            return .nothing
        }
        let fileUTI = message.messageFile.flatMap { inferredFileUTI(for: $0) }
        return ChatMessageCopy.of(message, caption: captionMessage(forFileAtStorageIndex: storageIndex), fileUTI: fileUTI)
    }

    /// KHANDAQ (wave 1, 30.11.2026): the footer of the menu of our own message: when the person read it or it reached
    /// them, as the mark of the message in the log says (ChatMessageMenuFooter). None in the Saved chat.
    func menuFooter(for message: OCTMessageAbstract, cell: ChatMovableDateCell) -> ChatMessageMenuFooter? {
        guard !message.isInvalidated,
              ChatMessageMenuFooter.isShown(ours: message.isOutgoing(), inGroup: false, inSavedMessages: chat.isSavedMessages) else {
            return nil
        }
        let status: AirEntryStatus
        if let messageText = message.messageText {
            status = AirEntryStatus.ofOutgoingText(isSaved: false,
                                                   isDelivered: messageText.isDelivered,
                                                   messageId: messageText.messageId,
                                                   personOnline: isFriendOnline)
                .applyingSeen(hasFriendSeen(message))
        }
        else if let fileCell = cell as? ChatGenericFileCell {
            status = fileCell.shownStatus
        }
        else {
            return nil
        }
        return ChatMessageMenuFooter.make(status: status,
                                          seenAt: submanagerChats?.seenDate(ofMessage: message),
                                          deliveredAt: submanagerChats?.deliveredDate(ofMessage: message))
    }

    func createTableHeaderViews() {
        typingHeaderView = ChatTypingHeaderView(theme: theme)
        typingHeaderView.transform = tableView!.transform
        // Hidden until someone is actually typing. Otherwise it lingers as a stray grey pill — notably
        // in friend-less chats (Saved Messages), where updateTableHeaderView() bails out early.
        typingHeaderView.isHidden = true
        view.addSubview(typingHeaderView)
    }

    func createNewMessagesView() {
        // KHANDAQ (#93-task): a Telegram-style "jump to latest" button, shown whenever the newest
        // message is scrolled off-screen (and on a new incoming message while scrolled up).
        // KHANDAQ (redesign stage 2): the plate of the design system with the chevron, at the end edge.
        let button = AirJumpButton()
        button.isHidden = true
        button.addTarget(self, action: #selector(ChatPrivateController.newMessagesViewPressed), for: .touchUpInside)
        view.addSubview(button)
        newMessagesView = button
        // KHANDAQ (inbox #123): the count of the new messages below, over its top end corner.
        newBelowBadge = ResumePlaceTable.addCountBadge(to: button)
    }

    func createFloatingDateView() {
        // KHANDAQ (owner, 01.12.2026, bubbles): the plate of a day in the log. KHANDAQ (inbox #178): in the log's own
        // frame, 6 under its top edge, under the pinned message (AirFloatingDay).
        floatingDay.install(over: tableView!, in: view)
    }

    /// The words of the day of the topmost message on screen (the table is y-flipped, so "topmost" is the visible row
    /// that starts highest once converted to view coordinates), as its day mark writes them; nil while the log shows
    /// none (KHANDAQ, inbox #178: an emptied log takes the chip away). KHANDAQ (TF 143032): a row the table still holds
    /// after its message went reads nothing.
    func floatingDayWords() -> String? {
        guard let tableView = tableView, let row = AirFloatingDay.topmostRow(of: tableView, in: view),
              let entry = messageEntryIfPresent(atDisplayIndex: row) else {
            return nil
        }
        // KHANDAQ (inbox #198): the day of the moment its bubble shows.
        return AirDayMark.text(for: entry.message.shownDate(), locale: AppLanguage.locale)
    }

    func createInputView() {
        chatInputView = ChatInputView(theme: theme)
        view.addSubview(chatInputView)

        chatInputViewManager = ChatInputViewManager(inputView: chatInputView,
                                                    theme: theme,
                                                    chat: chat,
                                                    submanagerChats: submanagerChats,
                                                    submanagerFiles: submanagerFiles,
                                                    submanagerObjects: submanagerObjects,
                                                    presentingViewController: self)
        chatInputViewManager.outgoingTextComposer = { [weak self] text in
            guard let self = self else {
                return text
            }
            let composed = self.replyController.composeOutgoingText(text)
            // KHANDAQ (dup fix): purge the PERSISTED reply too (savePending with cleared meta
            // removes the key) — a stale UserDefaults copy resurrected the reply bar after a
            // relaunch, leading users to re-send the same reply → duplicate bubbles.
            self.replyController.savePending(forChatId: self.chat.uniqueIdentifier)
            return composed
        }
        // KHANDAQ design (Figma): the "+" attachment menu's "Геолокация" shares the current location once.
        // KHANDAQ (#T2): use the coordinator's one-shot path (same as groups) instead of the continuous
        // toggle — the continuous path required location_sharing_contact_pubkey to be set first, which the
        // menu never did, so the location was never actually sent in 1:1.
        chatInputViewManager.onShareLocation = { [weak self] in
            guard let self = self else { return }
            LocationSharingCoordinator.shared.shareCurrentLocationOnce(to: self)
        }
        replyController.install(in: view, above: chatInputView, theme: theme)
        // KHANDAQ (28.11.2026): an own message is edited in the field; the send button saves it there.
        messageEditor = ChatMessageEditor(inputView: chatInputView,
                                          replyController: replyController,
                                          theme: theme,
                                          message: { [weak self] id in
                                              self?.submanagerObjects.object(withUniqueIdentifier: id, for: .messageAbstract) as? OCTMessageAbstract
                                          },
                                          rules: .direct,
                                          // KHANDAQ (13.12.2026, MSG-03): a text that never left changes where it
                                          // waits.
                                          inPlace: { [weak self] message, text, done in
                                              // KHANDAQ (14.12.2026): nothing changes once the profile's manager went.
                                              guard let self = self, let chats = self.submanagerChats else {
                                                  done(false)
                                                  return
                                              }
                                              chats.changeQueuedText(message, toText: text, completion: done)
                                          },
                                          save: { [weak self] message, text in
                                              self?.submanagerChats?.editMessage(message, newText: text)
                                          })
        // KHANDAQ (redesign v2, C03 editPending): Cancel sending under the plate of an edit in transit.
        replyController.previewView.onCancelSending = { [weak self] in
            self?.cancelSendingOfTheEdit()
        }
        messageEditor.onRefused = { [weak self] notice in
            guard let self = self else {
                return
            }
            AirToast.show(notice, in: self.view, above: self.replyController.previewView)
        }
        // KHANDAQ (task 24): a caption saved empty goes for both, as Delete for everyone takes a text of ours; a note of
        // Saved Messages goes from this device.
        messageEditor.remove = { [weak self] caption in
            guard let self = self, !caption.isInvalidated else {
                return
            }
            if self.chat.isSavedMessages {
                self.submanagerChats?.removeMessages([caption])
            }
            else {
                self.submanagerChats?.deleteMessage(forBoth: caption)
            }
        }
        chatInputViewManager.messageEditor = messageEditor
        // KHANDAQ (28.11.2026): a file sent with the reply bar open carries the reply (objcTox packet 191).
        chatInputViewManager.fileReplyHeaderTaker = { [weak self] in
            guard let self = self else {
                return nil
            }
            let header = self.replyController.takeFileReplyHeader()
            // As for a text: the kept reply goes too, or it would come back with the next visit.
            self.replyController.savePending(forChatId: self.chat.uniqueIdentifier)
            self.updateComposeLimit()
            return header
        }

        // KHANDAQ (redesign stage 2): the composer of the design system (one framed field, the send
        // button of the same height, the line about what happens to the message), and refused texts
        // kept on screen with "Retry" instead of an alert. A removed contact keeps the alert: nobody is
        // there to send to again.
        chatInputView.useAirStyle()
        chatInputView.onTextChanged = { [weak self] _ in
            self?.updateComposeLimit()
            self?.absenceMark.touched()
        }
        chatInputViewManager.onSendFailed = { [weak self] text, _ in
            guard let self = self, self.friend != nil, !self.chat.isSavedMessages else {
                return false
            }
            let item = AirFailedSends.shared.add(text: text, toChat: self.chat.uniqueIdentifier)
            self.sayNotSent(item)
            return true
        }
    }

    func createEditMessageToolbar() {
        // KHANDAQ (#G3): Forward for the selected messages besides Delete. KHANDAQ (redesign v2, C03 Select): the kit's
        // nearest, the count of the picked between them (ChatSelectBar). KHANDAQ (21.12.2026): with Copy, as a group's
        // bar and Android's.
        editMessagesToolbar = ChatSelectBar(target: self,
                                            forward: #selector(ChatPrivateController.editMessagesForwardButtonPressed(_:)),
                                            copy: #selector(ChatPrivateController.editMessagesCopyButtonPressed),
                                            delete: #selector(ChatPrivateController.editMessagesDeleteButtonPressed(_:)),
                                            identifiers: "chat.select")
        editMessagesToolbar.isHidden = true
        // It lies over the composer, edge to edge (installConstraints): it takes the composer's height and
        // never sets it. Hugging its 44 points at the default priority, it pressed the hint under the
        // field to the room it keeps (one line of three at AX5, two of three at AX3).
        editMessagesToolbar.setContentHuggingPriority(.defaultLow, for: .vertical)
        view.addSubview(editMessagesToolbar)
    }

    func installConstraints() {
        // KHANDAQ (redesign stage 2): under the header the presence band and the pinned strip, then the
        // log, then the refused messages and the tray, then the reply preview and the field.
        // The strips above and under the log take only the height of their content; the log gets the
        // rest. Weaker than any content hugging, so it only settles what nothing else decides.
        let shrinkToContent = UILayoutPriority.defaultLow.rawValue - 1
        topStack.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide.snp.top)
            $0.leading.trailing.equalTo(view)
            $0.height.equalTo(0).priority(shrinkToContent)
        }

        tableView!.snp.makeConstraints {
            $0.top.equalTo(topStack.snp.bottom)
            $0.leading.trailing.equalTo(view)

            tableViewToChatInputConstraint = $0.bottom.equalTo(bottomStack.snp.top).constraint
        }

        bottomStack.snp.makeConstraints {
            $0.leading.trailing.equalTo(view)
            $0.bottom.equalTo(replyController.previewView.snp.top)
            $0.height.equalTo(0).priority(shrinkToContent)
        }

        // At the accessibility text sizes the refused messages and the tray take at most half of the room
        // between the band and the field, and their messages scroll in it (keepRoomForLog). Below the
        // compression resistance of words, so a title is never cut to keep the half.
        view.addLayoutGuide(stripsRoom)
        stripsRoom.snp.makeConstraints {
            $0.top.equalTo(topStack.snp.bottom)
            $0.bottom.equalTo(replyController.previewView.snp.top)
            $0.leading.trailing.equalTo(view)
        }
        bottomStack.snp.makeConstraints {
            stripsHalfConstraint = $0.height.lessThanOrEqualTo(stripsRoom.snp.height).multipliedBy(0.5)
                .priority(UILayoutPriority.defaultHigh.rawValue - 10).constraint
        }
        stripsHalfConstraint?.isActive = traitCollection.preferredContentSizeCategory.isAccessibilityCategory

        typingHeaderView.snp.makeConstraints {
            $0.leading.trailing.equalTo(view)
            $0.top.equalTo(tableView!.snp.bottom)
            typingViewToChatInputConstraint = $0.bottom.equalTo(bottomStack.snp.top).constraint
        }

        typingViewToChatInputConstraint.deactivate()

        newMessagesView.snp.makeConstraints {
            $0.trailing.equalTo(view).offset(-KQSpace.x16)
            newMessageViewTopConstraint = $0.top.equalTo(bottomStack.snp.top).constraint
        }

        chatInputView.snp.makeConstraints {
            $0.leading.trailing.equalTo(view)
            $0.top.greaterThanOrEqualTo(view).offset(Constants.InputViewTopOffset)
            // KHANDAQ (beta 8251): the field stands on the keyboard layout guide: on the keyboard while it is
            // up, over the home indicator while it is down, and in between while a drag of the log puts the
            // keyboard away. Moved only by the keyboard notifications, the field stayed where it was for the
            // whole drag, a blank band opened between it and the sinking keyboard, and it dropped only once
            // the keyboard had gone.
            $0.bottom.equalTo(view.keyboardLayoutGuide.snp.top)
        }

        // KHANDAQ (#115): the input bar is pushed up by the home-indicator safe area (see above), which
        // left the chat doodle showing through the gap beneath it. Fill that gap with the bar's own
        // background so the input bar reads as reaching the screen edge. Pinned bar-bottom → view-bottom,
        // so it also covers the hidden area behind the keyboard when it's raised (no visible effect there).
        let inputBottomFiller = UIView()
        inputBottomFiller.backgroundColor = KQColor.surface
        inputBottomFiller.isUserInteractionEnabled = false
        view.insertSubview(inputBottomFiller, belowSubview: chatInputView)
        inputBottomFiller.snp.makeConstraints {
            $0.leading.trailing.equalTo(view)
            $0.top.equalTo(chatInputView.snp.bottom)
            $0.bottom.equalTo(view)
        }

        editMessagesToolbar.snp.makeConstraints {
            $0.edges.equalTo(chatInputView)
        }

        // KHANDAQ (inbox #53, 29.11.2026): the steps of an open search stand where the field was, on the keyboard
        // layout guide as the field does, and the log reaches down to them (pinLogBottom).
        let steps = searchStepper.bar
        steps.isHidden = true
        steps.alpha = 0
        view.addSubview(steps)
        steps.snp.makeConstraints {
            $0.leading.trailing.equalTo(view)
            $0.bottom.equalTo(view.keyboardLayoutGuide.snp.top)
        }
        // Made, not put in place: it stands in for the other bottom of the log only while a search is open.
        tableViewToSearchStepsConstraint = tableView!.snp.prepareConstraints {
            $0.bottom.equalTo(steps.snp.top)
        }.first
    }

    func addMessagesNotification() {
        refreshAlbumLog()
        self.messagesToken = messages.addNotificationBlock { [weak self] change in
            guard let self = self, let tableView = self.tableView else {
                return
            }
            switch change {
                case .initial:
                    if self.refreshAlbumLog() {
                        tableView.reloadData()
                    }
                    // KHANDAQ (QA 2026-11-13): the changes Realm delivers from here on start at this
                    // version; a table that loaded another one is brought to it (see tableReadMessageCount).
                    if let readCount = self.tableReadMessageCount, readCount != self.messages.count {
                        tableView.reloadData()
                    }
                    self.reportSeenAfterThisChange()
                case .update(_, let deletions, let insertions, let modifications):
                    // KHANDAQ (35b): last of all, a video asked for that is all here now is said to be.
                    defer {
                        self.videosAskedFor.heard(self.submanagerObjects, from: self.tableView) {
                            self.bubbleIsOnScreen($0)
                        }
                    }
                    // KHANDAQ (02.12.2026, inbox #104): once the log is through with the change, what came while it
                    // was off the screen, or comes while what was missed may, takes the line.
                    defer {
                        self.absenceMark.messagesChanged()
                    }
                    // KHANDAQ (APP-13 i14): and before that, a message of the person's that came is told to VoiceOver.
                    defer {
                        self.sayWhatCame(insertions: insertions)
                    }
                    // KHANDAQ (media albums): an album whose rows came, went or changed is drawn again.
                    self.noteAlbumMotion(insertions: insertions, modifications: modifications)
                    // KHANDAQ (task 48 A): its albums and lines are read again only when the change may have changed
                    // them, no longer for every text that came.
                    self.albumGate.note(change)
                    let albumsChanged = self.albumsMayHaveChanged() && self.refreshAlbumLog()
                    // KHANDAQ (inbox #10, 27.11): a removal among them may be quoted by a reply on screen.
                    self.deletedReplyTargets.reset()
                    // KHANDAQ (inbox #110): a message deleted, here or by its author, takes its pin with it.
                    if !deletions.isEmpty {
                        self.refreshPinnedBanner()
                    }
                    // KHANDAQ (0.2.57): what came in while the person looks at the conversation is seen.
                    self.reportSeenAfterThisChange()
                    // KHANDAQ (task 31): a change of the timer comes with its service line.
                    if !insertions.isEmpty {
                        self.autoDeleteChanged()
                    }
                    // KHANDAQ (redesign stage 2): the rows of the log change with the messages; the
                    // tray takes what waits for the person, a new message rises into the log.
                    self.displayGeneration += 1
                    let hadTray = !self.trayIds.isEmpty
                    let endWasInSight = self.isNewestRowShown
                    // KHANDAQ (inbox #123): what of theirs comes below while the end is not in view counts on the button.
                    if !endWasInSight, self.view.window != nil {
                        self.noteNewBelow(insertions: insertions)
                    }
                    self.refreshTray(animated: true)
                    self.refreshComposeState(animated: true)
                    // KHANDAQ (owner, 01.12.2026, bubbles): whatever it is, and only while the end of the log is in view.
                    if insertions.contains(0), endWasInSight, self.view.window != nil, let newest = self.messages.object(at: 0),
                       let id = newest.uniqueIdentifier {
                        self.arrivals.add(id: id, fromField: newest.isOutgoing())
                    }
                    defer {
                        self.arrivals.moveLog(tableView, flipped: true) { [weak self] row in
                            self?.messageEntry(atDisplayIndex: row).message.uniqueIdentifier
                        }
                    }
                    // The tray is emptying into the log right now; the log is reloaded once it folded,
                    // so the rising rows are not replaced halfway.
                    if self.isTrayDeparting {
                        self.visibleMessages = max(0, self.visibleMessages + insertions.count - deletions.count)
                        self.needsLogReload = true
                        return
                    }
                    // While searching, or while the tray keeps messages out of the log, the table
                    // shows a subset, so storage-index granular updates don't line up: keep the
                    // storage window in sync and reload.
                    if !self.messageSearchQuery.isEmpty || hadTray || !self.trayIds.isEmpty {
                        self.visibleMessages = max(0, self.visibleMessages + insertions.count - deletions.count)
                        tableView.reloadData()
                        self.updateTableHeaderView()
                        self.updateEncryptionBannerVisibility()
                        if insertions.contains(0) {
                            self.handleNewMessage()
                        }
                        return
                    }
                    // A Telegram-style caption changes the height of a *separate* (file) row, which an
                    // animated incremental update can't express — and sending photo+caption inserts two
                    // rows in quick succession. Fall back to a full reload whenever a caption is involved
                    // to avoid the "invalid number of rows" batch-update assertion.
                    if albumsChanged || self.changeInvolvesCaption(insertions: insertions, modifications: modifications) {
                        self.visibleMessages = max(0, self.visibleMessages + insertions.count - deletions.count)
                        tableView.reloadData()
                        self.updateTableHeaderView()
                        if insertions.contains(0) {
                            self.handleNewMessage()
                        }
                        return
                    }
                    if deletions.isEmpty && insertions.isEmpty {
                        self.updateTableViewWithModifications(modifications + self.repliesQuotingNear(modifications))
                        self.refreshRunPlaces()
                    }
                    // KHANDAQ (#179): deleted rows leave their neighbours stale — bubble grouping,
                    // corner rounding and the shared timestamp are computed from adjacent messages,
                    // and an animated deleteRows repaints only the removed row (tester video: two
                    // timestamps drawn on top of each other after a delete). Deletions are rare and
                    // user-initiated, so take the artifact-free full reload instead of the batch.
                    else if !deletions.isEmpty {
                        self.visibleMessages = max(0, self.visibleMessages + insertions.count - deletions.count)
                        tableView.reloadData()
                    }
                    else if deletions.count + insertions.count <= 5 {
                        // KHANDAQ (#86/#90): an animated begin/endUpdates batch is only valid if its row
                        // arithmetic exactly matches what the table reports afterwards. A Realm change can
                        // be delivered against an already-advanced collection (coalesced/async delivery, or
                        // an offline-message flood), and the insertion/deletion helpers clamp indices to the
                        // visible window — so the indices in `changes` may not reconcile with the live count.
                        // Applying them then trips UITableView's "invalid batch updates" abort. Reconcile up
                        // front and fall back to a crash-proof reloadData on ANY inconsistency.
                        let oldRows = tableView.numberOfRows(inSection: 0)
                        let newVisible = max(0, self.visibleMessages + insertions.count - deletions.count)
                        let projectedRows = min(newVisible, self.messages.count)
                        let animatedDeletions = deletions.filter { $0 < self.visibleMessages }
                        let animatedInsertions = insertions.filter { $0 < self.visibleMessages }
                        let indicesInBounds = animatedDeletions.allSatisfy { $0 >= 0 && $0 < oldRows }
                            && animatedInsertions.allSatisfy { $0 >= 0 && $0 <= projectedRows }
                        let countReconciles = (oldRows + animatedInsertions.count - animatedDeletions.count) == projectedRows
                        // KHANDAQ (QA 2026-11-13): the table already read the messages after this change
                        // (see tableReadMessageCount), so its rows may show the new messages. On a chat
                        // longer than the loaded window the row count still reconciles, and the batch
                        // would push a row that already shows the new message one place up and draw it
                        // again below. Read after numberOfRows(inSection:), which itself loads the rows
                        // again when a reload is pending.
                        let tableReadThisChange = self.tableReadMessageCount
                            != self.messages.count - insertions.count + deletions.count

                        if indicesInBounds && countReconciles && !tableReadThisChange {
                            // KHANDAQ (#86/#90/crash): apply EXACTLY the reconciled (window-clamped) index
                            // paths — not the clamping helpers, which would re-clamp against the just-
                            // advanced window and insert an extra row at the pagination boundary.
                            let deletePaths = animatedDeletions.map { IndexPath(row: $0, section: 0) }
                            let insertPaths = animatedInsertions.map { IndexPath(row: $0, section: 0) }
                            // Advance the visible window BEFORE endUpdates so the data source reports the
                            // post-update count during the batch. Updating it afterwards left
                            // displayableRowCount() = min(old visibleMessages, new messages.count), which on
                            // a paginated chat is one short of what the table expects → invalid-batch abort.
                            self.visibleMessages = newVisible
                            // KHANDAQ (overlap fix): apply the batch UN-animated. An in-flight .top row
                            // animation collided with the reloadRows/reloadData that routinely land
                            // 50-200ms later (delivered/tssent updates, pagination), leaving ghost
                            // cells drawn over their neighbours and rows stuck at estimated height
                            // (tester: «слиплись сообщения», clipped bubbles).
                            UIView.performWithoutAnimation {
                                tableView.beginUpdates()
                                if !deletePaths.isEmpty {
                                    tableView.deleteRows(at: deletePaths, with: .none)
                                }
                                if !insertPaths.isEmpty {
                                    tableView.insertRows(at: insertPaths, with: .none)
                                }
                                tableView.endUpdates()
                            }
                            // KHANDAQ (02.12.2026, inbox #115): and the replies on screen that may quote what came.
                            let redrawn = modifications + self.repliesQuotingNear(insertions + modifications)
                            if !redrawn.isEmpty {
                                self.updateTableViewWithModifications(redrawn)
                            }
                            self.refreshRunPlaces()
                        }
                        else {
                            self.visibleMessages = newVisible
                            tableView.reloadData()
                        }
                    }
                    else {
                        self.visibleMessages = max(0, self.visibleMessages + insertions.count - deletions.count)
                        tableView.reloadData()
                    }

                    self.updateTableHeaderView()
                    self.updateEncryptionBannerVisibility()

                    if insertions.contains(0) {
                        self.handleNewMessage()
                    }
                case .error(let error):
                    log("ChatPrivateController messages notification error: \(error)")
            }
        }
    }

    /// KHANDAQ (02.12.2026, inbox #115): the replies on screen whose heads are dated near a message of `changed`, storage
    /// indices of messages that came or changed: it may be the message they quote, and whose it is may be told otherwise
    /// now (ReplyHeads.quotedAuthor), so their quotes are drawn again, and no other row, as the desktop's forgetQuotesNear
    /// and Android's notify_replies_near do. Storage indices, those of `changed` left out; a row off the screen is drawn
    /// as it comes.
    func repliesQuotingNear(_ changed: [Int]) -> [Int] {
        guard let tableView = tableView else {
            return []
        }
        let came = changed.compactMap { index -> OCTMessageAbstract? in
            guard index >= 0, index < messages.count else {
                return nil
            }
            let message = messages[index]
            return message.isInvalidated ? nil : message
        }
        guard !came.isEmpty else {
            return []
        }
        let drawn = Set(changed)
        var found: [Int] = []
        for path in tableView.indexPathsForVisibleRows ?? [] where path.row < displayableRowCount() {
            let entry = messageEntry(atDisplayIndex: path.row)
            guard !drawn.contains(entry.storageIndex), let headMs = quotedHead(of: entry.message)?.sortTimestampMs,
                  came.contains(where: { ReplyTargetMatcher.isNear($0, headMs) }) else {
                continue
            }
            found.append(entry.storageIndex)
        }
        return found
    }

    /// The head the quote over the entry of `message` is drawn from: a text's, a file's, or that of item 0 of its album.
    func quotedHead(of message: OCTMessageAbstract) -> MessageReplyHelper.ReplyMeta? {
        guard !message.isInvalidated else {
            return nil
        }
        if let album = albumLog.album(containing: message) {
            return MessageReplyHelper.parse(album.replyTarget.messageFile?.replyHeader).reply
        }
        if let file = message.messageFile {
            return MessageReplyHelper.parse(file.replyHeader).reply
        }
        return MessageReplyHelper.parse(message.messageText?.text).reply
    }

    func updateTableViewWithDeletions(_ deletions: [Int]) {
        guard let tableView = tableView else {
            return
        }

        for index in deletions {
            if index >= visibleMessages {
                continue
            }
            let indexPath = IndexPath(row: index, section: 0)
            tableView.deleteRows(at: [indexPath], with: .top)
        }
    }

    func updateTableViewWithInsertions(_ insertions: [Int]) {
        guard let tableView = tableView else {
            return
        }

        for index in insertions {
            if index >= visibleMessages {
                continue
            }
            let indexPath = IndexPath(row: index, section: 0)
            tableView.insertRows(at: [indexPath], with: .top)
        }
    }

    func updateTableViewWithModifications(_ modifications: [Int]) {
        guard let tableView = tableView else {
            return
        }
        var redrawnAlbums = Set<String>()

        for index in modifications {
            if index >= visibleMessages {
                continue
            }
            // KHANDAQ (redesign stage 2): a storage index; the log may leave messages out (the tray).
            guard index < messages.count, let row = displayIndex(forStorageIndex: index) else {
                continue
            }
            let message = messages[index]
            let indexPath = IndexPath(row: row, section: 0)

            // KHANDAQ (media albums): a row of an album redraws the album's entry.
            if let album = albumLog.album(containing: message) {
                if let anchorId = album.anchor.uniqueIdentifier, redrawnAlbums.insert(anchorId).inserted {
                    redrawAlbumEntry(album)
                }
                continue
            }

            if message.messageFile == nil {
                // KHANDAQ (overlap fix): atomic, un-animated — see the insert batch above
                UIView.performWithoutAnimation {
                    tableView.reloadRows(at: [indexPath], with: .none)
                }
                continue
            }

            guard let cell = tableView.cellForRow(at: indexPath) as? ChatGenericFileCell else {
                continue
            }

            // KHANDAQ (#206 H/J): reconfigure in place (no reloadRows) to avoid re-flashing the
            // image/progress — but the row height must be re-measured or a newly-added reaction
            // chip gets zero vertical space and paints as a clipped/garbled fragment. Also pick the
            // correct direction model so an outgoing media cell keeps its right-alignment + checkmark.
            let model: ChatGenericFileCellModel = message.isOutgoing() ? ChatOutgoingFileCellModel()
                                                                       : ChatIncomingFileCellModel()
            prepareFileCell(cell, andModel: model, withMessage: message)
            // KHANDAQ (task 26): a circle keeps its length and its file.
            if cell is ChatCircleCell, let ms = VideoMessage.circleMs(of: message, isGroup: false) {
                model.circleMs = ms
                model.circlePath = VideoMessage.playablePath(of: message)
                model.caption = nil
                model.guardHandles { [weak self] in
                    self?.managersAreThere == true
                }
            }
            // The time and the marks of the entry, as tableView(_:cellForRowAt:) gives a file.
            model.dateString = timeFormatter.string(from: message.date())
            markTranscriptEntry(model, message: message, row: row)
            cell.setupWithTheme(theme, model: model)
            quickReactionRowDrawn(cell, drawn: message)

            maybeLoadImageForCellAtPath(cell, indexPath: indexPath)

            // Empty batch update forces the table to re-query the self-sizing cell's fitting height
            // (so the reaction chips lay out) WITHOUT calling cellForRowAt again (no image reload).
            UIView.performWithoutAnimation {
                tableView.performBatchUpdates(nil)
            }
        }
    }

    func addFriendNotification() {
        guard let friend = self.friend else {
            // KHANDAQ (redesign stage 2): "For yourself" and a removed contact have no dossier and no
            // calls in the header (see toggleTableViewEditing).
            titleView.opensDossier = false
            if chat.isSavedMessages {
                titleView.configure(name: String(localized: "saved_messages_title"), style: .saved, photo: nil)
                // KHANDAQ (redesign v2, C09; Android 73e5da23e): no presence here; the line under the name says where
                // they are kept, in the words of their row in the list.
                titleView.presence = String(localized: "air_hint_saved")
                setBarItem(audioButton, enabled: false)
                setBarItem(videoButton, enabled: false)
                chatInputView.cameraButtonEnabled = true
                return
            }
            titleView.configure(name: String(localized: "contact_deleted"), style: .person(initials: "", tone: 0), photo: nil)
            setBarItem(audioButton, enabled: true)
            setBarItem(videoButton, enabled: false)
            chatInputView.cameraButtonEnabled = false
            return
        }

        // KHANDAQ design (Figma): contact avatar in the chat header.
        updateTitleAvatar(for: friend)
        refreshOnlineInGroup()
        updateTitlePresence(for: friend)

        let predicate = NSPredicate(format: "uniqueIdentifier == %@", friend.uniqueIdentifier)
        let results = submanagerObjects.friends(predicate: predicate)

        friendToken = results.addNotificationBlock { [weak self] change in
            guard let self = self, let friend = self.friend, !friend.isInvalidated else {
                return
            }

            switch change {
                case .initial:
                    fallthrough
                case .update:
                    self.updateTitleAvatar(for: friend)
                    self.refreshOnlineInGroup()
                    self.updateTitlePresence(for: friend)

                    let isConnected = friend.isConnected

                    // KHANDAQ (redesign stage 3, E9): both stay enabled; for someone offline they say
                    // the call will not get through and offer to wait (requestCall).
                    self.setBarItem(self.audioButton, enabled: true)
                    self.setBarItem(self.videoButton, enabled: true)
                    if isConnected {
                        self.checkCallWaiting()
                    }
                    self.chatInputView.cameraButtonEnabled = true

                    self.updateTableHeaderView()
                    self.friendReachabilityChanged()
                case .error(let error):
                    log("ChatPrivateController friend notification error: \(error)")
            }
        }
    }

    fileprivate func updateTitleAvatar(for friend: OCTFriend) {
        // KHANDAQ (#95): show the contact's real avatar in the chat header (mirrors FriendCardController).
        // KHANDAQ (redesign stage 2): in the tile of the design system; initials in the person's tone
        // when the contact has no avatar.
        let name = personName(friend)
        titleView.configure(name: name,
                            style: .person(initials: AirInitials.from(name), tone: AirTone.index(for: friend.publicKey)),
                            photo: personPhoto(friend))
        // KHANDAQ (task 31): the small timer at the picture while the chat's timer is on.
        titleView.setAutoDelete(period: autoDeleteState(of: friend)?.held.timer.period ?? 0)
    }

    /// The person's photo, decoded once for its bytes (task 19A, PWR-02): every change of the person, a flip of typing
    /// too, decoded it again for the header, and for the dossier when it was open.
    fileprivate func personPhoto(_ friend: OCTFriend) -> UIImage? {
        guard let data = friend.avatarData, !data.isEmpty else {
            decodedPhoto = nil
            return nil
        }
        if let decoded = decodedPhoto, decoded.data == data {
            return decoded.image
        }
        guard let image = UIImage(data: data) else {
            decodedPhoto = nil
            return nil
        }
        decodedPhoto = (data, image)
        return image
    }

    func updateTitlePresence(for friend: OCTFriend) {
        // KHANDAQ (#43): typing shows in the presence line under the header instead of a bottom bubble
        // that overlapped the last message. Resolved here (not just in the typing callback) so any
        // presence refresh while the peer is typing keeps showing it.
        // Task 19A: the line under the name in the title, the one place of the person's presence (updatePresence).
        guard !friend.isInvalidated else {
            return
        }
        updatePresence(for: friend)

        if friend.isConnected {
            presenceRefreshTimer?.invalidate()
            presenceRefreshTimer = nil
        } else if presenceRefreshTimer == nil {
            presenceRefreshTimer = ForegroundTimer(interval: 15) { [weak self] in
                guard let self = self, let friend = self.friend, !friend.isInvalidated else {
                    return
                }
                self.updateTitlePresence(for: friend)
            }
        }
    }

    func updateTableHeaderView() {
        guard let tableView = tableView else {
            return
        }

        guard let friend = friend else {
            return
        }

        // KHANDAQ: flush any pending table layout (e.g. the reloadData() a message deletion just
        // issued in the notification block) OUTSIDE the animation. Otherwise the layoutIfNeeded()
        // inside UIView.animate below re-lays-out the freshly reloaded cells within the animation
        // context, animating their frames from scratch — the transparent message list flashed over
        // the doodle background once per delete (tester: «фон подмигивает» при удалении).
        UIView.performWithoutAnimation {
            tableView.layoutIfNeeded()
        }

        guard !friend.isInvalidated else {
            return
        }
        // KHANDAQ (#43): typing shows in the presence line under the name, which the change of the person that brought
        // it here has set already (updateTitlePresence): once per change (task 19A, PWR-02), not three times.

        // Task 19A: no note over the log while the person is offline ("Messages and files will be delivered when your
        // contact comes online"): the tray and the amber clocks of the messages say it.
        UIView.animate(withDuration: Constants.NewMessageViewAnimationDuration, animations: {
            // Keep the table anchored to the input bar and the old bottom typing bubble permanently hidden.
            self.pinLogBottom()
            self.typingViewToChatInputConstraint.deactivate()
            self.typingHeaderView.isHidden = true
            self.typingHeaderView.stopAnimation()
            if friend.isConnected {
                self.view.layoutIfNeeded()
            }
        })

        updateTableHeaderViewLayout()
    }

    func updateTableHeaderViewLayout() {
        guard let headerView = tableView?.tableHeaderView else {
            return
        }
        
        // KHANDAQ (#iOS offline-note): measure the wrapped label at the TRUE table width and ceil the
        // fractional height, otherwise the multi-line note lost its last line ("…Ему" truncation).
        let width = tableView?.bounds.width ?? headerView.frame.width
        headerView.setNeedsLayout()
        headerView.layoutIfNeeded()
        let target = CGSize(width: width, height: 0)
        let height = ceil(headerView.systemLayoutSizeFitting(target,
                                                             withHorizontalFittingPriority: .required,
                                                             verticalFittingPriority: .fittingSizeLevel).height)
        headerView.frame = CGRect(x: 0, y: 0, width: width, height: height)
        tableView?.tableHeaderView = headerView
    }

    func updateInputViewMaxHeight() {
        chatInputView.maxHeight = chatInputView.frame.maxY - Constants.InputViewTopOffset
    }

    func handleNewMessage() {
        if UIApplication.isActive {
            updateLastReadDate()
        }

        guard let tableView = tableView else {
            return
        }

        // KHANDAQ (#119): when WE just sent the newest message, always jump straight to it
        // (Telegram-style) instead of surfacing the "new messages" pill.
        if messages.count > 0, messages[0].isOutgoing() {
            // KHANDAQ (29.11.2026, the way back from a quote): a message sent ends the way back.
            replyReturns.clear()
            // KHANDAQ (02.12.2026, inbox #104): and what was missed: from here on what comes is seen as it comes.
            absenceMark.touched()
            toggleNewMessageView(show: false)
            scrollToNewestMessage()
            return
        }

        if !tableView.showsNewestRow({ isFoldedRow($0) }) {
            toggleNewMessageView(show: true)
        }
    }

    func toggleNewMessageView(show: Bool) {
        // KHANDAQ (29.11.2026, the way back from a quote): the button stays while there is a reply to go back to, and
        // says so.
        let returns = !replyReturns.isEmpty
        if returns != newMessagesViewGoesBack, let button = newMessagesView {
            newMessagesViewGoesBack = returns
            button.accessibilityLabel = String(localized: returns ? "air_chat_back_to_reply" : "air_chat_jump_latest")
        }
        // KHANDAQ (inbox #123): not while the log shows something else than the chat: Select, a search that filters it
        // (DESIGN-resume-position.md section 6). Its count follows it.
        let show = (show || returns) && !downButtonHidden
        showNewBelow()
        guard show != newMessagesViewVisible else {
            return
        }
        newMessagesViewVisible = show

        if show {
            newMessagesView.isHidden = false
        }

        UIView.animate(withDuration: Constants.NewMessageViewAnimationDuration, animations: {
            if show {
                self.newMessageViewTopConstraint?.update(offset: Constants.NewMessageViewTopOffset - self.newMessagesView.frame.size.height)
            }
            else {
                self.newMessageViewTopConstraint?.update(offset: 0.0)
            }

            self.view.layoutIfNeeded()

        }, completion: { finished in
            if !show {
                self.newMessagesView.isHidden = true
            }
        })
    }

    func updateLastReadDate() {
        // KHANDAQ (06.12.2026): nothing to write to once the managers went (managersAreThere).
        guard managersAreThere, let objects = submanagerObjects else {
            return
        }
        objects.change(chat, lastReadDateInterval: Date().timeIntervalSince1970)
    }

    /// KHANDAQ (06.12.2026): whether the managers the screen holds weakly are still there. A logout, or a test that let
    /// its managers go, leaves the screen alive a moment longer, and what it hears then (the app becoming active, a
    /// change of the Realm, a timer, a reload of the log) unwrapped a manager that was gone (iOS batch 20, a run of the
    /// unit tests), as on the group screen (#820): then it writes nothing, reports nothing and draws no message.
    var managersAreThere: Bool {
        return submanagerObjects != nil && submanagerChats != nil && submanagerFiles != nil
    }

    /// KHANDAQ (task 48): whether the screen may act on what it hears: its managers are there and its chat is still
    /// valid. A conversation that outlived its profile hears on until it goes; what it heard then (our own node, the
    /// setting of presence, the members of a group) read a chat and a person that were no longer valid.
    func mayHear() -> Bool {
        return managersAreThere && !chat.isInvalidated
    }

    func imageCellWithMessage(_ message: OCTMessageAbstract, incoming: Bool) -> (ChatMovableDateCellModel, ChatMovableDateCell) {
        let cell: ChatGenericFileCell
        // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a circle is a round tile of its own.
        let circleMs = VideoMessage.circleMs(of: message, isGroup: false)

        if circleMs != nil {
            cell = tableView!.dequeueReusableCell(withIdentifier: ChatCircleCell.staticReuseIdentifier) as! ChatCircleCell
        }
        else if incoming {
            cell = tableView!.dequeueReusableCell(withIdentifier: ChatIncomingFileCell.staticReuseIdentifier) as! ChatIncomingFileCell
        }
        else {
            cell = tableView!.dequeueReusableCell(withIdentifier: ChatOutgoingFileCell.staticReuseIdentifier) as! ChatOutgoingFileCell
        }
        // KHANDAQ (#23): outgoing files must use the outgoing model so the delivery checkmark
        // renders — previously even outgoing file cells got a ChatIncomingFileCellModel, so the
        // status indicator was always hidden (ChatOutgoingFileCell's `as? ChatOutgoingFileCellModel`
        // cast silently failed).
        let model: ChatGenericFileCellModel = incoming ? ChatIncomingFileCellModel() : ChatOutgoingFileCellModel()

        prepareFileCell(cell, andModel: model, withMessage: message)
        if let ms = circleMs {
            model.circleMs = ms
            model.circlePath = VideoMessage.playablePath(of: message)
            model.caption = nil
            // KHANDAQ (#893): nothing acts once the chat's managers went.
            model.guardHandles { [weak self] in
                self?.managersAreThere == true
            }
        }

        // KHANDAQ (#209): swipe-to-reply is inherited from ChatMovableDateCell but only worked on
        // text/call cells because the delegate was never assigned on media/voice cells.
        cell.replySwipeDelegate = self

        return (model, cell)
    }

    func prepareFileCell(_ cell: ChatGenericFileCell, andModel model: ChatGenericFileCellModel, withMessage message: OCTMessageAbstract) {
        cell.progressObject = nil

        // KHANDAQ (names, docs/NAMES.md §8): the name shown is display-safe.
        model.fileName = NameDisplay.fileName(message.messageFile!.fileName)
        model.fileSizeBytes = message.messageFile!.fileSize
        model.transferId = message.uniqueIdentifier
        // KHANDAQ (redesign stage 3, E8): in the language chosen in the app, which ByteCountFormatter ignores.
        model.fileSize = AirByteSize.text(message.messageFile!.fileSize)
        model.fileUTI = message.messageFile!.fileUTI
        model.reactionChips = ChatReactionsFormat.chips(from: message.reactionsJSON)
        // KHANDAQ (redesign stage 3, E8): the preview box takes its size before the image loads, so the
        // row sizes itself once; the person's name and presence say what a file of ours waits for.
        model.previewSize = inlinePreviewSize(for: message)
        if let friend = friend, !friend.isInvalidated {
            model.personName = AirTranscript.shortName(personName(friend))
        }
        model.personOnline = isFriendOnline
        // KHANDAQ (inbox #106, task 14): asked for it again, the person did not offer it in time.
        model.notSentAgain = submanagerFiles?.fileWasNotSentAgain(message) ?? false

        // Telegram-style merged caption (the text message sent right after this file), a search open or not
        // (inbox #114).
        do {
            let idx = messages.indexOfObject(message)
            let captionMsg = (idx >= 0 && idx < messages.count) ? captionMessage(forFileAtStorageIndex: idx) : nil
            // KHANDAQ (#52): strip reply/mention wire markup from a media caption (parity with groups).
            // KHANDAQ (15.12.2026, inbox #171): the line's words, without its header, which stands over the file.
            model.caption = captionMsg.flatMap { caption in
                lineLog.hides(caption) ? shownLine(caption, of: message).words : MessageReplyHelper.plainBody(for: caption)
            }
            model.captionEdited = captionMsg?.edited ?? false
            model.searchHighlight = messageSearchQuery.isEmpty ? nil : messageSearchQuery
        }

        // KHANDAQ (28.11.2026): a file sent as a reply quotes the message it answers, as a text reply does.
        // KHANDAQ (wave 1, 30.11.2026, inbox #89): and names us "You" when it quotes a message of ours; the contact as
        // this device names them (names, docs/NAMES.md §9).
        model.replyMeta = MessageReplyHelper.namedHere(
            deletedReplyTargets.marked(MessageReplyHelper.parse(message.messageFile?.replyHeader).reply,
                                       of: message,
                                       in: messages),
            in: replyHeadsChat(for: message),
            ourReply: message.isOutgoing())
        attachReplyQuoteHandler(to: model, of: message)
        // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): whom a forwarded file came from.
        model.forwardedLine = lineLog.line(of: message).flatMap { shownLine($0, of: message).line }

        // KHANDAQ (#15): render 1:1 voice notes as a player (parity with groups).
        let isVoice = VoiceMessageHelper.isVoiceMessage(fileName: message.messageFile?.fileName,
                                                        filePath: message.messageFile?.filePath())
        model.isVoiceMessage = isVoice
        model.voiceMessageId = message.uniqueIdentifier

        // KHANDAQ (#23): outgoing delivery checkmark (parity with text + group files). A finished
        // outgoing transfer means the peer pulled the whole file, so treat it as delivered.
        if let outgoingModel = model as? ChatOutgoingFileCellModel {
            outgoingModel.delivered = (message.messageFile?.isDelivered ?? false)
                || (message.messageFile?.fileType == .ready)
            outgoingModel.seen = hasFriendSeen(message)
            // KHANDAQ (15.12.2026): none in Saved Messages, a copy kept at the side of whom its line names too.
            outgoingModel.isSaved = chat.isSavedMessages
        }
        if isVoice {
            model.fileName = VoiceMessageHelper.displayFileName(for: NameDisplay.fileName(message.messageFile?.fileName))
            if message.messageFile?.fileType == .ready, let path = message.messageFile?.filePath() {
                model.voiceDuration = VoiceMessageHelper.audioDuration(at: path)
            }
        }
        // KHANDAQ (tester 8263): an audio file that is here plays in its entry; until then it is a file with
        // its download.
        model.isAudioFile = message.messageFile?.fileType == .ready
            && VoiceMessageHelper.isInlineAudioFile(fileName: message.messageFile?.fileName,
                                                    filePath: message.messageFile?.filePath())
        if model.isAudioFile, let path = message.messageFile?.filePath() {
            model.voiceDuration = VoiceMessageHelper.cachedAudioDuration(at: path)
        }

        switch message.messageFile!.fileType {
            case .waitingConfirmation:
                // KHANDAQ (0.2.57): a transfer the connection cut keeps its bar and goes on by itself; ours, once
                // offered again while the person is online, waits for their accept.
                let file = message.messageFile!
                model.state = ChatGenericFileCellModel.waitingState(
                    cutByConnection: (file.pausedBy.rawValue & OCTMessageFilePausedBy.connection.rawValue) != 0,
                    outgoing: message.isOutgoing(),
                    offered: file.internalFileNumber != Int32(bitPattern: kOCTToxFileNumberFailure))
                if model.state == .waitingConnection {
                    model.transferProgress = file.fileSize > 0 ? Float(Double(file.transferredBytes) / Double(file.fileSize)) : 0
                }
                if let messageId = message.uniqueIdentifier {
                    self.stopWatchingStall(of: messageId)
                }
            case .loading:
                model.state = .loading

                let bridge = ChatProgressBridge()
                cell.progressObject = bridge
                _ = try? self.submanagerFiles.add(bridge, forFileTransfer: message)
                self.trackFileTransferStall(for: message)
            case .paused:
                model.state = .paused
                if let messageId = message.uniqueIdentifier {
                    self.stopWatchingStall(of: messageId)
                }
            case .canceled:
                model.state = .cancelled
                if let messageId = message.uniqueIdentifier {
                    self.stopWatchingStall(of: messageId)
                }
            case .ready:
                model.state = .done
                if let messageId = message.uniqueIdentifier {
                    self.stopWatchingStall(of: messageId)
                }
        }

        model.cancelHandle = { [weak self] in
            do {
                try self?.submanagerFiles.cancelFileTransfer(message)
            }
            catch let error as NSError {
                handleErrorWithType(.cancelFileTransfer, error: error)
            }
        }

        model.pauseOrResumeHandle = { [weak self] in
            // KHANDAQ (task 14): Pause and Resume are for a file on its way. One that has ended, cancelled or here
            // whole, keeps its state whatever bits of pausedBy it carries (the person's no to a file of theirs).
            guard let file = message.messageFile, file.fileType != .canceled && file.fileType != .ready else {
                return
            }
            let isPaused = (file.pausedBy.rawValue & OCTMessageFilePausedBy.user.rawValue) != 0

            do {
                try self?.submanagerFiles.pauseFileTransfer(!isPaused, message: message)
            }
            catch let error as NSError {
                handleErrorWithType(.cancelFileTransfer, error: error)
            }
        }

        if !message.isOutgoing() {
            model.startLoadingHandle = { [weak self] in
                self?.acceptIncomingFile(message)
            }

            model.retryHandle = { [weak self] in
                self?.acceptIncomingFile(message)
            }
        }
        else {
            model.retryHandle = { [weak self] in
                self?.submanagerFiles.retrySendingFile(message) { (error: Error) in
                    handleErrorWithType(.sendFileToFriend, error: error as NSError)
                }
            }
        }

        let open: () -> Void = { [weak self] in
            guard let sself = self else {
                return
            }
            let qlDataSource = FilePreviewControllerDataSource(chat: sself.chat, submanagerObjects: sself.submanagerObjects,
                                                               albums: sself.albumLog)
            // KHANDAQ (task 14, DESIGN-media-albums.md 1.4): Send again in the viewer, on an item of ours that failed.
            qlDataSource.sendAgainHandle = { [weak self] messageId in
                self?.sendFileAgain(withId: messageId)
            }
            guard let index = qlDataSource.indexOfMessage(message) else {
                return
            }

            sself.delegate?.chatPrivateControllerShowQuickLookController(sself, dataSource: qlDataSource, selectedIndex: index)
        }
        model.openHandle = open

        if model.isAudioFile {
            // KHANDAQ (tester 8263): the play button of an audio file plays it here; one the player does not
            // read opens as before, in QuickLook.
            model.voicePlayToggleHandle = {
                guard message.messageFile?.fileType == .ready,
                      let path = message.messageFile?.filePath(),
                      let messageId = message.uniqueIdentifier else {
                    return
                }
                if !ChatVoiceMessagePlayer.shared.togglePlayback(messageId: messageId, filePath: path, atOwnSpeed: true) {
                    open()
                }
            }
            model.voiceSeekHandle = { fraction in
                guard message.messageFile?.fileType == .ready,
                      let path = message.messageFile?.filePath(),
                      let messageId = message.uniqueIdentifier else {
                    return
                }
                ChatVoiceMessagePlayer.shared.seek(messageId: messageId, filePath: path, fraction: fraction)
            }
        }

        if isVoice {
            model.voicePlayToggleHandle = { [weak self] in
                let file = message.messageFile

                if file?.fileType == .ready,
                   let path = file?.filePath(),
                   let messageId = message.uniqueIdentifier {
                    ChatVoiceMessagePlayer.shared.togglePlayback(messageId: messageId, filePath: path)
                    return
                }

                // KHANDAQ (#156): autodownload can be Never (the default until 0.2.57) and the voice bubble hides the
                // file-box download/retry buttons, so an incoming voice note could never be
                // fetched at all. Tapping play on a not-yet-downloaded note starts the transfer.
                if !message.isOutgoing(),
                   (file?.fileType == .waitingConfirmation || file?.fileType == .paused) {
                    self?.acceptIncomingFile(message)
                }
            }
            // KHANDAQ (Android parity): scrub the waveform
            model.voiceSeekHandle = { fraction in
                guard message.messageFile?.fileType == .ready,
                      let path = message.messageFile?.filePath(),
                      let messageId = message.uniqueIdentifier else {
                    return
                }
                ChatVoiceMessagePlayer.shared.seek(
                    messageId: messageId, filePath: path, fraction: fraction)
            }
        }

        // KHANDAQ (task 24, docs/LARGE-FILES.md section 11): a photo or a video of the person before its bytes stands in
        // the box of its kind with a mark; one that stopped coming says why.
        if !message.isOutgoing() && !isVoice, let file = message.messageFile {
            if model.previewSize == nil && model.state != .done {
                let kind = LargeFileRules.kindBeforeBytes(of: file.fileName)
                if let box = LargeFileRules.boxBeforeShape(of: kind) {
                    model.placeholder = kind
                    model.previewSize = box
                    // KHANDAQ (35b, section 11.1): a video asked for is said to be here once it is.
                    if kind == .video {
                        model.askedForHandle = { [weak self] in
                            self?.videosAskedFor.add(message)
                        }
                    }
                }
            }
            if file.fileType == .canceled && !model.notSentAgain {
                // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): before a tap it does not tell that somebody
                // whose presence shows approximately is away.
                model.stoppedNote = LargeFileRules.stoppedNote(
                    byYou: (file.pausedBy.rawValue & OCTMessageFilePausedBy.userCancel.rawValue) != 0,
                    appClosed: false,
                    senderOnline: OnlineSeenRules.offeredAsOnline(online: isFriendOnline,
                                                                  approximate: friend.map(OnlineSeenNow.contact) ?? false))
            }
        }
    }

    func maybeLoadImageForCellAtPath(_ cell: UITableViewCell, indexPath: IndexPath) {
        // KHANDAQ (media albums): the cells of an album's grid load their own pictures; a circle its own (task 26).
        guard !(cell is ChatAlbumCell), !(cell is ChatCircleCell),
              let message = messageEntryIfPresent(atDisplayIndex: indexPath.row)?.message else {
            return
        }

        guard let messageFile = message.messageFile else {
            return
        }

        // Only a file that is all here, as in a group (KHANDAQ #15): a photo or a video still arriving
        // would show a part of itself, and inlinePreviewSize gave it no box.
        guard message.isOutgoing() || messageFile.fileType == .ready else {
            return
        }

        guard let file = messageFile.filePath() else {
            return
        }

        // KHANDAQ (#120): infer the UTI from the extension — outgoing files often have no stored fileUTI,
        // so a sent video (especially .mpg) fell through to the generic-file bubble. Matches the group.
        let uti = inferredFileUTI(for: messageFile)
        let fileName = messageFile.fileName
        let fileCell = (cell as? ChatIncomingFileCell) ?? (cell as? ChatOutgoingFileCell)

        if ChatFileMediaLoader.isDrawnImage(uti: uti, fileName: fileName) {
            if let pixelSize = mediaPixelSize(forFileAt: file, isVideo: false) {
                fileCell?.loadingView.setPreviewSize(pixelSize)
            }
            if let image = imageCache.object(forKey: file as AnyObject) as? UIImage {
                applyInlinePreview(image, durationText: nil, to: cell)
            }
            else {
                loadImageForCellAtIndexPath(indexPath, fromFile: file)
            }
            return
        }

        if ChatFileMediaLoader.isVideoFile(uti: uti, fileName: fileName) {
            if let pixelSize = mediaPixelSize(forFileAt: file, isVideo: true) {
                fileCell?.loadingView.setPreviewSize(pixelSize)
            }
            // KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): Play on its plate at once, over its frame once it is
            // read, and alone where none can be; the tap opens the player either way.
            fileCell?.setVideoPlayOverlay()
            if let preview = ChatFileMediaLoader.cachedPreview(for: file) {
                applyInlinePreview(preview.image, durationText: preview.durationText, isVideo: true, to: cell)
            }
            else {
                loadVideoPreviewForCellAtIndexPath(indexPath, fromFile: file)
            }
        }
    }

    func applyInlinePreview(_ image: UIImage, durationText: String?, isVideo: Bool = false, to cell: UITableViewCell) {
        let fileCell = (cell as? ChatIncomingFileCell) ?? (cell as? ChatOutgoingFileCell)
        fileCell?.setButtonImage(image)

        if isVideo {
            // KHANDAQ (#120): video gets a play overlay + duration on both incoming and outgoing cells.
            // The 1:1 path previously set neither, so a sent video rendered as a plain file bubble.
            (fileCell as? ChatIncomingFileCell)?.setVideoPlayOverlay()
            (fileCell as? ChatOutgoingFileCell)?.setVideoPlayOverlay()
            if let durationText = durationText {
                (fileCell as? ChatIncomingFileCell)?.setVideoDurationLabel(durationText)
                (fileCell as? ChatOutgoingFileCell)?.setVideoDurationLabel(durationText)
            }
        }
    }

    func loadVideoPreviewForCellAtIndexPath(_ indexPath: IndexPath, fromFile: String) {
        ChatFileMediaLoader.loadPreview(at: fromFile) { [weak self] preview in
            guard let preview = preview else {
                return
            }

            self?.imageCache.setObject(preview.image, forKey: fromFile as AnyObject)

            DispatchQueue.main.async {
                let optionalCell = self?.tableView?.cellForRow(at: indexPath)
                guard let cell = optionalCell else {
                    return
                }
                self?.applyInlinePreview(preview.image, durationText: preview.durationText, isVideo: true, to: cell)
            }
        }
    }

    func loadImageForCellAtIndexPath(_ indexPath: IndexPath, fromFile: String) {
        DispatchQueue.global(qos: .default).async { [weak self] in
            guard let image = ChatFileMediaLoader.downsampledImage(at: fromFile,
                                                                   maxPixelSide: Constants.MaxInlineImageSide) else {
                return
            }
            self?.imageCache.setObject(image, forKey: fromFile as AnyObject)

            DispatchQueue.main.async {
                let optionalCell = self?.tableView?.cellForRow(at: indexPath)
                guard let cell = optionalCell else {
                    return
                }

                self?.applyInlinePreview(image, durationText: nil, to: cell)
            }
        }
    }

    func trackFileTransferStall(for message: OCTMessageAbstract) {
        guard let messageId = message.uniqueIdentifier else {
            return
        }

        // The watcher hears the transfer through a listener of its own as well, not only through the
        // bridge of a row on screen.
        let listener = ChatProgressBridge()
        stallListeners[messageId] = listener
        _ = try? submanagerFiles?.add(listener, forFileTransfer: message)

        FileTransferStallWatcher.shared.track(messageId: messageId) { [weak self] in
            guard let self = self else {
                return
            }
            self.stallListeners.removeValue(forKey: messageId)
            // Only a transfer still running in the conversation on screen: one that ended meanwhile, or a
            // conversation left or covered by another screen, is no stall to tell about (and to cancel).
            guard self.isViewLoaded, self.view.window != nil, !message.isInvalidated,
                  message.messageFile?.fileType == .loading else {
                return
            }
            UIAlertController.showErrorWithMessage(String(localized: "file_transfer_stalled"), retryBlock: nil)
            _ = try? self.submanagerFiles?.cancelFileTransfer(message)
        }
    }

    func stopWatchingStall(of messageId: String) {
        FileTransferStallWatcher.shared.stop(messageId: messageId)
        stallListeners.removeValue(forKey: messageId)
    }

    func toggleTableViewEditing(_ editing: Bool, animated: Bool) {
        // KHANDAQ (TF 143033): what was picked goes with the editing it was picked in.
        forgetPickedMessages()
        tableView?.airSetEditing(editing, animated: animated)
        // KHANDAQ (task 19 B): Select hides the jump buttons of the marks.
        badgeJumps?.refresh()
        // KHANDAQ (inbox #123): and the down button (DESIGN-resume-position.md section 6).
        downButtonStateChanged()

        tableViewTapGestureRecognizer.isEnabled = !editing
        editMessagesToolbar.isHidden = !editing
        editMessagesToolbar.setCount(pickedMessageIds.count)
        // KHANDAQ (inbox #53, 29.11.2026): the bar of the picked messages takes the place of the steps of a search.
        if searchStepper.isOpen {
            placeSearchSteps(animated: animated)
        }

        if editing {
            _ = chatInputView.resignFirstResponder()

            // The title gives way to Delete all, and the stack's back item stands before it, as the system's did.
            navigationItem.drawsOwnBack = false
            navigationItem.leftBarButtonItems = [UIBarButtonItem(
                title: String(localized: "delete_all_messages"),
                style: .plain,
                target: self,
                action: #selector(ChatPrivateController.deleteAllMessagesButtonPressed(_:)))]

            // KHANDAQ (iOS 27, 19.12.2026): the actions drawn on the bar give way to Cancel too.
            navigationItem.drawnTrailingActions = nil
            navigationItem.rightBarButtonItems = [UIBarButtonItem(
                    title: String(localized: "alert_cancel"),
                    style: .plain,
                    target: self,
                    action: #selector(ChatPrivateController.cancelEditingButtonPressed))]
        }
        else {
            // KHANDAQ (redesign stage 2): the icon buttons of the design system (a 20 point glyph in a
            // 44 point target, grey until pressed). A person: the call and "⋯" with Search and the video call (redesign
            // v2, the kit's chat header, as Android's W1); their files are in the dossier. "For yourself" and a removed
            // contact: files and search. rightBarButtonItems[0] is the slot at the trailing edge.
            audioButton = airBarButton(icon: "phone", label: String(localized: "air_chat_call"),
                                       identifier: "air.chat.call", action: #selector(ChatPrivateController.audioCallButtonPressed))
            videoButton = airBarButton(icon: "video", label: String(localized: "air_chat_video"),
                                       identifier: "air.chat.video", action: #selector(ChatPrivateController.videoCallButtonPressed))
            searchButton = airBarButton(icon: "search", label: String(localized: "air_chat_search"),
                                        identifier: "air.chat.search", action: #selector(ChatPrivateController.searchButtonPressed))

            // KHANDAQ (Figma): the tile and the name, left-aligned next to the back button.
            installTitleLeftItem()

            if friend != nil {
                filesButton = nil
                // Video follows the call (task 19A): both stay enabled, and for someone offline they say the call will not
                // get through and offer to wait (requestCall). Search and the video call stand in "⋯" by the state their
                // buttons hold when it opens.
                let more = AirBarItem.more(identifier: "air.chat.more") { [weak self] in
                    self?.headerMoreEntries() ?? []
                }
                navigationItem.setHeaderActions([more, audioButton])
            }
            else {
                let files = airBarButton(icon: "file", label: String(localized: "attachments_title"),
                                         identifier: "air.chat.files", action: #selector(ChatPrivateController.attachmentsButtonPressed))
                filesButton = files
                navigationItem.setHeaderActions([files, searchButton])
            }
            updateTitleWidth()
        }
    }

    func showMessageDeletionConfirmation(messagesCount: Int,
                                         showFromItem barButtonItem: UIBarButtonItem,
                                         deleteClosure: @escaping () -> Void) {
        let deleteButtonText = messagesCount > 1 ?
            String(localized: "delete_multiple_messages") + " (\(AppDigits.number(messagesCount)))" :
            String(localized: "delete_single_message")

        let alert = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)
        AirConfirm.place(alert, at: nil, barButtonItem: barButtonItem)

        alert.addAction(UIAlertAction(title: deleteButtonText, style: .destructive) { _ -> Void in
            deleteClosure()
        })

        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))

        present(alert, animated: true, completion: nil)
    }

    // KHANDAQ (#205): Telegram-style delete scope. When the selection contains at least one OWN
    // (outgoing) message in a real 1:1 chat, offer «Удалить у всех» (retract on the peer) vs
    // «Удалить у меня» (local only) so it's clear where the message is removed. Otherwise (only
    // incoming, or Saved Messages self-chat) just a single local «Удалить».
    func showDeleteScopeConfirmation(messagesCount: Int,
                                     canDeleteForEveryone: Bool,
                                     barButtonItem: UIBarButtonItem?,
                                     sourceView: UIView?,
                                     deleteForMe: @escaping () -> Void,
                                     deleteForEveryone: @escaping () -> Void) {
        let alert = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)
        AirConfirm.place(alert, at: sourceView, rect: sourceView?.bounds, barButtonItem: barButtonItem)

        if canDeleteForEveryone && !chat.isSavedMessages {
            alert.addAction(UIAlertAction(title: String(localized: "delete_for_everyone"), style: .destructive) { _ in
                deleteForEveryone()
            })
            alert.addAction(UIAlertAction(title: String(localized: "delete_for_me"), style: .destructive) { _ in
                deleteForMe()
            })
        } else {
            let title = messagesCount > 1 ?
                String(localized: "delete_multiple_messages") + " (\(AppDigits.number(messagesCount)))" :
                String(localized: "delete_single_message")
            alert.addAction(UIAlertAction(title: title, style: .destructive) { _ in
                deleteForMe()
            })
        }

        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        present(alert, animated: true, completion: nil)
    }
}

// KHANDAQ: 1:1 message search (mirrors the group implementation — filter the list to matches).
extension ChatPrivateController: UISearchResultsUpdating {
    func updateSearchResults(for searchController: UISearchController) {
        absenceMark.touched()
        let newQuery = searchController.searchBar.text ?? ""
        guard newQuery != messageSearchQuery else {
            return
        }
        messageSearchQuery = newQuery
        tableView?.reloadData()
        searchStepper.queryChanged()
    }

    func displayableRowCount() -> Int {
        return displayMap()?.count ?? min(visibleMessages, messages.count)
    }

    func messageEntry(atDisplayIndex index: Int) -> (message: OCTMessageAbstract, storageIndex: Int) {
        if let entry = messageEntryIfPresent(atDisplayIndex: index) {
            return entry
        }

        // A row the table still holds after its message went (the chat was just emptied): an empty
        // message draws an empty row instead of reading past the end.
        guard messages.count > 0 else {
            return (OCTMessageAbstract(), 0)
        }
        let safeIndex = min(max(0, index), messages.count - 1)
        return (messages[safeIndex], safeIndex)
    }

    /// KHANDAQ (TF 143032): the entry at the row `index` as the table asks for it, nil where the log has no such row now.
    /// The table may still hold rows its messages lost a turn of the loop ago (rowGoneFromTheSource(of:));
    /// messageEntry(atDisplayIndex:) drew the nearest message at such a row, the oldest loaded one a second time. What the
    /// table asks for as it lays out its rows reads them here.
    func messageEntryIfPresent(atDisplayIndex index: Int) -> (message: OCTMessageAbstract, storageIndex: Int)? {
        guard index >= 0 else {
            return nil
        }
        if let map = displayMap() {
            guard index < map.count, map[index] < messages.count else {
                return nil
            }
            return (messages[map[index]], map[index])
        }
        guard index < min(visibleMessages, messages.count) else {
            return nil
        }
        return (messages[index], index)
    }

    /// KHANDAQ (redesign stage 2): the storage index of every row of the log, newest first. The log
    /// leaves out the messages in the tray and, while searching, what does not match; nil when it shows
    /// every loaded message, so a row is its storage index.
    fileprivate func displayMap() -> [Int]? {
        let loaded = min(visibleMessages, messages.count)
        let key = DisplayMapKey(loaded: loaded, total: messages.count, query: messageSearchQuery, generation: displayGeneration)
        if let cache = displayMapCache, cache.key == key {
            return cache.map
        }

        var map: [Int]?
        // KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 3): a search leaves no message out; what waits in the
        // tray does.
        if !trayHiddenIds.isEmpty {
            let hidden = trayHiddenIds
            var rows: [Int] = []
            rows.reserveCapacity(loaded)
            for index in 0..<loaded {
                let message = messages[index]
                if !hidden.isEmpty, let id = message.uniqueIdentifier, hidden.contains(id) {
                    continue
                }
                rows.append(index)
            }
            map = rows
        }
        displayMapCache = (key: key, map: map)
        return map
    }

    /// The row of the log that shows the message at `storageIndex`; nil when it is not loaded or left out.
    func displayIndex(forStorageIndex storageIndex: Int) -> Int? {
        guard storageIndex >= 0, storageIndex < min(visibleMessages, messages.count) else {
            return nil
        }
        guard let map = displayMap() else {
            return storageIndex
        }
        var low = 0
        var high = map.count - 1
        while low <= high {
            let middle = (low + high) / 2
            if map[middle] == storageIndex {
                return middle
            }
            if map[middle] < storageIndex {
                low = middle + 1
            }
            else {
                high = middle - 1
            }
        }
        return nil
    }

    /// KHANDAQ (29.11.2026, review of the tap on a quote): the row that shows the message at `storageIndex`. A caption
    /// merged into the bubble of its file has no row of its own (isMergedCaptionRow): the row of the file, the next
    /// older message, shows it. KHANDAQ (inbox #109, MSG-20): an album shows its items, their copies and its caption in
    /// its entry, at its anchor, and a quote of any of them leads there; the row after one was the next item, or
    /// another message. nil when the log leaves the message out.
    func replyTargetRow(forStorageIndex storageIndex: Int) -> Int? {
        if storageIndex >= 0, storageIndex < messages.count,
           let album = albumLog.album(containing: messages[storageIndex]) {
            let anchor = messages.indexOfObject(album.anchor)
            return anchor >= 0 ? displayIndex(forStorageIndex: anchor) : nil
        }
        // KHANDAQ (15.12.2026, inbox #171): the line of a forwarded file leads to its file, wherever the line stands.
        if storageIndex >= 0, storageIndex < messages.count,
           let file = lineLog.file(ofLine: messages[storageIndex]) {
            let at = messages.indexOfObject(file)
            return at >= 0 ? displayIndex(forStorageIndex: at) : nil
        }
        // KHANDAQ (23.12.2026, 2.4.4): the file of a caption, older or newer than it.
        return displayIndex(forStorageIndex: foldingRowStorageIndex(ofRowAt: storageIndex) ?? storageIndex)
    }

    /// KHANDAQ (inbox #109, MSG-20): the caption the log shows under `message`, a picture: its album's under any item
    /// of an album, else the text merged into its bubble (captionMessage); nil for none (ChatReplyController.captionOf).
    func captionShown(under message: OCTMessageAbstract) -> OCTMessageAbstract? {
        guard !message.isInvalidated, message.messageFile != nil else {
            return nil
        }
        if let album = albumLog.album(containing: message) {
            return album.caption
        }
        let index = messages.indexOfObject(message)
        return index >= 0 ? captionMessage(forFileAtStorageIndex: index) : nil
    }

    /// KHANDAQ (29.11.2026, review of the tap on a quote): loads the history down to the message at `storageIndex` and
    /// the file before it, which a caption there is merged into, with a portion more. What is loaded stays loaded.
    fileprivate func loadHistory(through storageIndex: Int) {
        guard storageIndex + 2 > visibleMessages, visibleMessages < messages.count else {
            return
        }
        visibleMessages = min(messages.count, max(visibleMessages, storageIndex + 30))
        tableView?.reloadData()
    }

    /// KHANDAQ (MSG-13, the owner's word of 15.12.2026, as Telegram): Reply or Edit chosen while the search is open
    /// closes it, and the field comes back at once with the bar over it. Under the steps of the search the bar stood
    /// out of sight and the field took the keyboard unseen (ChatSearchStepper.place): the one who chose it saw
    /// nothing happen. As Cancel closes it: the steps give the field its place back, and the query goes with it.
    fileprivate func closeSearchForTheField() {
        guard let search = messageSearchController, search.isActive else {
            return
        }
        search.isActive = false
    }

    /// KHANDAQ (29.11.2026, review of the tap on a quote): closes the search, so that the log shows every message it
    /// loaded again; false when no search filters the log.
    fileprivate func closeMessageSearch() -> Bool {
        guard !messageSearchQuery.isEmpty else {
            return false
        }
        messageSearchQuery = ""
        if let search = messageSearchController {
            search.searchBar.text = ""
            search.isActive = false
        }
        tableView?.reloadData()
        return true
    }
}

// MARK: - The conversation left and back (KHANDAQ, 02.12.2026, inbox #104)

extension ChatPrivateController: AirAbsenceHost {
    var absenceMessages: Results<OCTMessageAbstract> {
        return messages
    }

    var absenceOnScreen: Bool {
        return isConversationOnScreen
    }

    var absenceCovered: Bool {
        return dossierView != nil || AirAbsenceMark.isCovered(self)
    }

    var absenceLogTakesLine: Bool {
        return true
    }

    var absenceAtEnd: Bool {
        return tableView?.showsNewestRow({ isFoldedRow($0) }) ?? true
    }

    func absenceEntry(of message: OCTMessageAbstract) -> OCTMessageAbstract {
        if let album = albumLog.album(containing: message) {
            return album.anchor
        }
        if message.isCaption {
            let index = messages.indexOfObject(message)
            if index >= 0, isMergedCaptionRow(storageIndex: index), let file = messages.object(at: index + 1) {
                return file
            }
        }
        return message
    }

    /// The band moves there, the rows round it drawn again; at the return the view goes to it as the conversation
    /// opens at its band (scrollToFirstUnreadIfNeeded).
    func absencePut(over entry: OCTMessageAbstract, moves: Bool, returning: Bool) {
        guard let tableView = tableView, let id = entry.uniqueIdentifier else {
            return
        }
        let index = messages.indexOfObject(entry)
        if !unreadBand.marks(id) {
            unreadBand = AirUnreadBand(placedOver: id, jumpIndex: nil)
            tableView.reloadData()
        }
        guard moves, index >= 0 else {
            return
        }
        if returning {
            unreadBand = AirUnreadBand(placedOver: id, jumpIndex: index)
            scrollToFirstUnreadIfNeeded()
        }
        else if let row = displayIndex(forStorageIndex: index) {
            tableView.keepTopInView(row: row)
        }
    }
}

// MARK: - Air conversation (redesign stage 2)

// The conversation as design/redesign/02-plan.md draws it (screens 5, 6, 7, 10 and 16): the band under
// the header with the link and the day strip, the transcript, the "On its way" tray and the refused
// messages between the log and the field, the hint under the field, and the dossier unfolded from the
// header. The words come from AirConversationModel, the views from AirConversationViews.
extension ChatPrivateController {
    /// The person's name as the header, the tray and the hints show it.
    fileprivate func personName(_ friend: OCTFriend) -> String {
        return friend.displayName
    }

    /// KHANDAQ (UX-1, NET-01): while our own node is not online nothing of the person's presence is known (AirReach.known):
    /// the band says the state of our node, the marks of our messages wait in transit and the dossier shows no link.
    /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): shown approximately when they or we ask (OnlineSeenNow); the
    /// tray, the marks and sending go by the link inside it (AirReach.isLive). KHANDAQ (iOS return to the network,
    /// docs/NETWORK.md rule 69): connecting while nothing of them was heard since a return to the screen.
    fileprivate func currentReach(for friend: OCTFriend) -> AirReach {
        return AirReach.friend(connection: friend.connectionStatus,
                               lastSeenOnlineInterval: friend.lastSeenOnlineInterval,
                               now: Date().timeIntervalSince1970,
                               selfLinkSettling: SelfConnectionTracker.friendLinksMayStillBeConnecting,
                               askedAt: AirLocalStore.shared.askedAt(publicKey: friend.publicKey),
                               approximate: OnlineSeenNow.contact(friend),
                               checkingAfterReturn: ReturnCheck.shared.friendChecking(friend.friendNumber))
            .known(ownNode: AirSelfNetwork.state)
    }

    /// A message sent now would arrive now.
    fileprivate var isFriendOnline: Bool {
        guard let friend = friend, !friend.isInvalidated else {
            return false
        }
        return currentReach(for: friend).isLive
    }

    /// KHANDAQ (0.2.57): whether the person's read receipt reached past our `message`.
    fileprivate func hasFriendSeen(_ message: OCTMessageAbstract) -> Bool {
        guard !chat.isSavedMessages, let friend = friend, !friend.isInvalidated else {
            return false
        }
        return friend.hasSeenOutgoingMessage(message)
    }

    /// KHANDAQ (0.2.57): tells the person that what they sent is seen, while the conversation is on screen
    /// in the foreground and no lock is over it (AirSeenGate). objcTox sends a receipt only for something
    /// newer than the last one, at most once a second, and keeps it while the person is offline.
    fileprivate func reportSeenIfVisible() {
        let window = isViewLoaded ? view.window : nil
        let sceneActive = window?.windowScene.map { $0.activationState == .foregroundActive } ?? false
        guard AirSeenGate.allowsReport(onScreen: isConversationOnScreen && window != nil,
                                       appActive: UIApplication.shared.applicationState == .active,
                                       sceneActive: sceneActive,
                                       lockScreenShown: PinAuthorizationCoordinator.isLockScreenShown,
                                       isSaved: chat.isSavedMessages,
                                       receiptsOn: UserDefaultsManager().sendReadReceipts),
              managersAreThere, let chats = submanagerChats else {
            return
        }
        chats.reportSeen(in: chat)
    }

    /// KHANDAQ (0.2.57): reportSeenIfVisible once the Realm change being handled is through. The report
    /// writes to the profile, and a write begun inside a notification callback moves the Realm to its
    /// newest version while the callback still applies the changes it was handed to the table.
    fileprivate func reportSeenAfterThisChange() {
        DispatchQueue.main.async { [weak self] in
            self?.reportSeenIfVisible()
        }
    }

    // MARK: Building

    fileprivate func createAirConversationViews() {
        pinnedStrip = AirPinnedStripView()
        pinnedStrip.isHidden = true
        pinnedStrip.addTarget(self, action: #selector(ChatPrivateController.pinnedBannerTapped), for: .touchUpInside)
        pinnedStrip.closeButton.addTarget(self, action: #selector(ChatPrivateController.pinnedBannerClosePressed), for: .touchUpInside)

        networkBand = AirNetworkBandView()
        networkBand.layoutHost = { [weak self] in
            self?.view.layoutIfNeeded()
        }
        // KHANDAQ (QA 20.12.2026): in Saved Messages the band of no network says the notes need no network.
        networkBand.savedNotes = chat.isSavedMessages
        topStack = UIStackView(arrangedSubviews: [networkBand, pinnedStrip])
        topStack.axis = .vertical
        view.addSubview(topStack)

        failedList = AirFailedListView()
        failedList.onRetry = { [weak self] id, retry in
            self?.retryFailedSend(id: id, from: retry)
        }
        failedList.onItemTap = { [weak self] id, source in
            self?.presentFailedSendActions(id: id, source: source)
        }

        trayView = AirTrayView()
        trayView.isHidden = true
        trayView.layoutHost = { [weak self] in
            self?.view.layoutIfNeeded()
        }
        trayView.onItemTap = { [weak self] id, source in
            self?.presentTrayActions(id: id, source: source)
        }
        trayView.onItemAction = { [weak self] id, action in
            self?.performTrayAction(action, id: id)
        }

        bottomStack = UIStackView(arrangedSubviews: [failedList, trayView])
        bottomStack.axis = .vertical
        view.addSubview(bottomStack)
    }

    fileprivate func startAirConversation() {
        let center = NotificationCenter.default
        // KHANDAQ (task 48): every notification first asks whether the managers and the chat are still there (mayHear).
        airObservers.append(center.addObserver(forName: .airLocalStoreDidChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.localMarksChanged()
        })
        // KHANDAQ (mute for a time, 30.11.2026): a mute ran out, or the app came back: the row Notifications reads it.
        airObservers.append(center.addObserver(forName: .chatNotificationsDidChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.refreshDossierIfNeeded()
        })
        // KHANDAQ (MED-14): a video of ours being made smaller stands at the end of the log.
        airObservers.append(center.addObserver(forName: VideoPreparationBoard.didChange, object: nil, queue: .main) { [weak self] note in
            guard let self = self, self.managersAreThere, !self.chat.isInvalidated,
                  (note.userInfo?["chatId"] as? String) == self.chat.uniqueIdentifier else {
                return
            }
            self.refreshPreparationEntry()
        })
        airObservers.append(center.addObserver(forName: .airFailedSendsDidChange, object: nil, queue: .main) { [weak self] note in
            guard let self = self, self.mayHear(),
                  (note.userInfo?["chatId"] as? String) == self.chat.uniqueIdentifier else {
                return
            }
            self.refreshFailedSends(animated: true)
        })
        airObservers.append(center.addObserver(forName: AirSelfNetwork.didChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            // Our own node went off or came back (E4): the hint under the field says which. KHANDAQ (UX-1, NET-01): and
            // the band, the marks of our messages and the dossier lose the person's presence, or have it back at once.
            self.ownNodeChanged()
        })
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): your setting changed: the person's presence shows the new
        // way, and so do the notes of their files.
        airObservers.append(center.addObserver(forName: OnlineSeenNow.didChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.ownNodeChanged()
            self.tableView?.reloadData()
        })
        // KHANDAQ (inbox #81): where the person is online while their own link is down follows the members of the groups
        // and their links.
        airObservers.append(center.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.onlineInGroupMayHaveChanged()
        })
        airObservers.append(center.addObserver(forName: .octGroupConnectionStatusChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.onlineInGroupMayHaveChanged()
        })
        airObservers.append(center.addObserver(forName: AirNetworkNotice.didChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.networkBand.follow(AirNetworkNotice.shared, animated: true)
        })
        airObservers.append(center.addObserver(forName: .UIContentSizeCategoryDidChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            // The time column and the fonts of the entries follow the text size; the refused messages
            // are laid out again so "Retry" stays at the text column.
            self.tableView?.reloadData()
            self.refreshFailedSends(animated: false)
            self.updateTitleWidth()
        })

        wasFriendOnline = isFriendOnline
        networkBand.follow(AirNetworkNotice.shared, animated: false)
        refreshTray(animated: false)
        refreshFailedSends(animated: false)
        refreshComposeState(animated: false)
        updateComposeLimit()
        tableView?.reloadData()
    }

    /// The header buttons: the glyph of the design system as a plain bar item (AirBarItem, TF 143033), which a bar of
    /// iOS 26 can move into its "⋯" menu.
    fileprivate func airBarButton(icon: String, label: String, identifier: String, action: Selector) -> UIBarButtonItem {
        return AirBarItem.make(icon: icon, label: label, identifier: identifier, target: self, action: action)
    }

    fileprivate func setBarItem(_ item: UIBarButtonItem?, enabled: Bool) {
        item?.isEnabled = enabled
    }

    /// KHANDAQ (redesign v2, the kit's chat header): what "⋯" of a person's header offers when it opens: Search and the
    /// video call, as Android's menu (W1), each as its button stands (the video call dimmed while it is disabled).
    func headerMoreEntries() -> [UIMenuElement] {
        return [searchButton, videoButton].compactMap { $0 }.map { AirBarItem.menuAction(for: $0) }
    }

    /// At the accessibility text sizes the log keeps its room: the tray folds away while the keyboard is up, and the
    /// refused messages and the tray keep to half of the room between the strips under the header and the field.
    /// Task 19A: the presence band that folded away here too is gone; its line is the one under the name.
    fileprivate func keepRoomForLog() {
        let accessible = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        if let half = stripsHalfConstraint, half.isActive != accessible {
            half.isActive = accessible
        }
        trayView?.foldsAway = accessible && isKeyboardUp
    }

    /// The name in the header runs as wide as the bar leaves it next to the back button and the buttons, measured on
    /// the bar once it has laid them out (ChatPrivateTitleView.fitName, TF 143033).
    fileprivate func updateTitleWidth() {
        guard titleView != nil else {
            return
        }
        let buttons = navigationItem.rightBarButtonItems ?? []
        // KHANDAQ (redesign v2): the photo of the title is the kit's 40 (tile-header) since C03; no chevron after the name;
        // the way back drawn in the title since 19.12.2026 (estimatedRoom). KHANDAQ (iOS 27, 19.12.2026): beside the
        // actions drawn on the bar, the room is what they leave (no bar item to measure).
        let bar = navigationController?.navigationBar
        let available: CGFloat
        if let drawn = navigationItem.drawnTrailingActions {
            let barWidth = (bar?.bounds.width ?? 0) > 0 ? (bar?.bounds.width ?? 0) : view.bounds.width
            available = titleView.estimatedRoom(barWidth: barWidth, safeArea: bar?.safeAreaInsets ?? .zero,
                                                drawnActions: drawn.preferredWidth)
        }
        else {
            available = titleView.estimatedRoom(barWidth: view.bounds.width, buttons: buttons.count)
        }
        titleView.fitName(estimate: available, trailing: buttons, navigationItem: navigationItem, bar: bar)
    }

    // MARK: Presence

    /// Task 19A: the person's presence in one place, the line under the name in the title: "online", "typing",
    /// "offline for 25 minutes", "online in «Book club»", "waiting for a reply to the request" or the state of our own
    /// node. No time they came online and no words of the link: how the link goes is the dossier's (Link).
    fileprivate func updatePresence(for friend: OCTFriend) {
        guard !friend.isInvalidated else {
            return
        }
        // KHANDAQ (inbox #81): offline here and online in a group of yours: the line says where, not since when offline.
        let inGroup = AirContactInGroup.linkIsDown(friend) ? onlineInGroupName : nil
        let reach = currentReach(for: friend)
        titleView.presence = inGroup.map { AirPresenceLine.inGroupText(groupName: $0) }
            ?? AirPresenceLine.text(reach: reach, isTyping: friend.isTyping)
        // KHANDAQ (redesign v2, C03, onlineChat): online, the words in the live colour and the dot on the photo.
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): neither for somebody whose presence shows approximately,
        // typing or not.
        titleView.presenceIsLive = inGroup == nil && reach.showsOnline
    }

    /// KHANDAQ (inbox #81): reads again where the person is online while their own link is down; true when that changed.
    @discardableResult
    fileprivate func refreshOnlineInGroup() -> Bool {
        // KHANDAQ (UX-1, NET-01): with our own node not online nobody is known to be online in a group either.
        let name = AirSelfNetwork.state.isOnline ? friend.flatMap {
            AirContactInGroup.groupName(for: $0, submanagerGroups: submanagerGroups, submanagerObjects: submanagerObjects)
        } : nil
        guard name != onlineInGroupName else {
            return false
        }
        onlineInGroupName = name
        return true
    }

    /// KHANDAQ (UX-1, NET-01): our own node went off or came back, while the person's link may still read as it was.
    fileprivate func ownNodeChanged() {
        refreshOnlineInGroup()
        if let friend = friend, !friend.isInvalidated {
            updatePresence(for: friend)
        }
        friendReachabilityChanged()
    }

    /// A group's members or its link changed, or our own node did: the line under the name says where the person is
    /// online now.
    fileprivate func onlineInGroupMayHaveChanged() {
        guard refreshOnlineInGroup(), let friend = friend, !friend.isInvalidated else {
            return
        }
        updatePresence(for: friend)
    }

    /// The person came online or went away, or something about them changed: the hint, the tray, the
    /// marks of our messages and the open dossier follow.
    fileprivate func friendReachabilityChanged() {
        let online = isFriendOnline
        let onlineChanged = wasFriendOnline != nil && wasFriendOnline != online
        wasFriendOnline = online
        // KHANDAQ (0.2.57): their read receipt moved: the marks of what they have seen turn teal.
        let seenWatermark = friend.map { $0.isInvalidated ? 0 : $0.seenWatermark } ?? 0
        let seenChanged = shownSeenWatermark != nil && shownSeenWatermark != seenWatermark
        shownSeenWatermark = seenWatermark
        refreshComposeState(animated: true)
        let trayChanged = refreshTray(animated: true)
        if (trayChanged || onlineChanged || seenChanged) && !isTrayDeparting {
            tableView?.reloadData()
        }
        else if seenChanged {
            needsLogReload = true
        }
        refreshDossierIfNeeded()
    }

    /// The marks this device keeps changed (a request asked, a mute, a verification): the line under the name ("waiting
    /// for a reply to the request") and the open dossier follow.
    fileprivate func localMarksChanged() {
        guard let friend = friend, !friend.isInvalidated else {
            return
        }
        updatePresence(for: friend)
        refreshDossierIfNeeded()
    }

    // MARK: Transcript

    /// The marks of an entry in the transcript: its day, the unread band, the time column and the author.
    /// A file drawn again in place takes them too: a fresh model without them hung a file that had just
    /// been delivered under the run before it, with no time and no day, and VoiceOver read it without who
    /// sent it and when (redesign stage 5).
    fileprivate func markTranscriptEntry(_ model: ChatMovableDateCellModel, message: OCTMessageAbstract, row: Int) {
        // KHANDAQ (#99): tag the row with a day separator when it begins a new calendar day.
        model.dateSeparator = daySeparatorString(forDisplayIndex: row)
        // KHANDAQ (Figma): the "Unread messages" band on the first unread incoming message.
        model.unreadSeparator = unreadBand.marks(message.uniqueIdentifier)
            || (model is ChatAlbumCellModel && albumLog.album(anchoredAt: message)?.allRows.contains { unreadBand.marks($0.uniqueIdentifier) } == true)
        // Texts, files and calls alike (redesign stage 3, E8 and E9).
        configureTranscriptEntry(model, message: message, row: row)
        model.decidedSide = rowSide(of: message)
        model.runPlace = runPlace(forDisplayIndex: row)
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): whose the row of `message` is: the side its bubble stands on, the fill it
    /// takes and the run it joins. The one place a conversation with one person, and Saved Messages, decide it for a
    /// text, a file, a call and an album alike. KHANDAQ (02.12.2026, inbox #113): by ForwardHeaders.rowSide, which
    /// shownForward draws the line by: every row of Saved Messages is yours, but a text kept there under a line that
    /// names somebody else is of whom it names, at the start edge in their fill. Elsewhere the rule is whoever sent it.
    fileprivate func rowSide(of message: OCTMessageAbstract) -> AirBubbleSide {
        // KHANDAQ (15.12.2026, inbox #171): a file kept in Saved Messages with its line stands at the side of whom it
        // names, as a text kept there does.
        if chat.isSavedMessages, message.messageFile != nil, let line = lineOver(message) {
            return shownLine(line, of: message).side == .own ? .own : .other
        }
        return ChatPrivateController.rowSide(of: message, inSavedMessages: chat.isSavedMessages)
    }

    /// The same for any chat with one person, or Saved Messages: the side the conversation and the preview of a long
    /// press in the list stand a row on alike (PARITY MSG-19).
    static func rowSide(of message: OCTMessageAbstract, inSavedMessages: Bool) -> AirBubbleSide {
        guard inSavedMessages else {
            return message.isOutgoing() ? .own : .other
        }
        // Only a text carries the line of a forward; the rest of Saved Messages is yours.
        guard let text = message.messageText?.text else {
            return .own
        }
        let row = ForwardHeaders.rowSide(text: MessageReplyHelper.parse(text).bodyText,
                                         inSavedMessages: true,
                                         outgoing: message.isOutgoing())
        return row.side == .own ? .own : .other
    }

    /// KHANDAQ (17.12.2026, docs/DESIGN-forward-multi.md 5.1, "shown" of tools/forwards): whose run the row of
    /// `message` is in: ours, the person's, or in Saved Messages the run of whom its line names, a file kept there with
    /// its line as a text kept there, so that what Saved Messages keep of one person stands in one run and of two people
    /// in two, as on Android (AirTranscript.runAuthor) and the desktop. Every row there of somebody else was in one run.
    fileprivate func runAuthor(of message: OCTMessageAbstract) -> String {
        if chat.isSavedMessages, message.messageFile != nil, let line = lineOver(message) {
            let text = MessageReplyHelper.plainBody(for: line) ?? line.messageText?.text ?? ""
            let row = ForwardHeaders.lineSide(text: text, inSavedMessages: true, outgoing: message.isOutgoing())
            return ChatPrivateController.keptRunAuthor(of: row)
        }
        return ChatPrivateController.runAuthor(of: message, inSavedMessages: chat.isSavedMessages)
    }

    /// The same for any chat with one person, or Saved Messages, by the text of a row alone: the runs the conversation
    /// and the preview of a long press in the list draw alike (PARITY MSG-19).
    static func runAuthor(of message: OCTMessageAbstract, inSavedMessages: Bool) -> String {
        guard inSavedMessages, let text = message.messageText?.text else {
            return rowSide(of: message, inSavedMessages: inSavedMessages) == .own ? "" : "peer"
        }
        return keptRunAuthor(of: ForwardHeaders.rowSide(text: MessageReplyHelper.parse(text).bodyText,
                                                        inSavedMessages: true,
                                                        outgoing: message.isOutgoing()))
    }

    /// The run of a row of Saved Messages as it stands: ours (""), or of whom its line names, with the group it names.
    fileprivate static func keptRunAuthor(of row: ForwardHeaders.RowSide) -> String {
        guard row.side == .other else {
            return ""
        }
        guard case let .said(name, group)? = row.line else {
            return "peer"
        }
        return "said:" + name + "\n" + (group ?? "")
    }

    /// The time, and who wrote the entry for VoiceOver. KHANDAQ (owner, 01.12.2026, bubbles): with one person no name is
    /// drawn, the side says whose a bubble is.
    fileprivate func configureTranscriptEntry(_ entry: ChatMovableDateCellModel, message: OCTMessageAbstract, row: Int) {
        entry.timeText = entry.dateString
        entry.authorText = nil
        if chat.isSavedMessages {
            // Notes to yourself: no author.
            entry.spokenAuthor = ""
        }
        else if message.isOutgoing() {
            entry.spokenAuthor = String(localized: "air_you")
        }
        else if let friend = friend, !friend.isInvalidated {
            entry.spokenAuthor = personName(friend)
        }
        else {
            entry.spokenAuthor = String(localized: "contact_deleted")
        }
    }

    /// Where the bubble of the row at `row` stands in its run. The row after it in reading order is the one above it in
    /// the list.
    fileprivate func runPlace(forDisplayIndex row: Int) -> AirBubbleRunPlace {
        let older = shownRow(from: row, by: 1)
        let newer = shownRow(from: row, by: -1)
        return AirTranscript.place(of: runKey(forDisplayIndex: row),
                                   after: older.map { runKey(forDisplayIndex: $0) },
                                   before: newer.map { runKey(forDisplayIndex: $0) },
                                   marked: hasMark(atDisplayIndex: row),
                                   nextMarked: newer.map { hasMark(atDisplayIndex: $0) } ?? false)
    }

    /// The nearest row in the direction of `step` that is drawn: a caption inside its photo has no row of its own.
    fileprivate func shownRow(from row: Int, by step: Int) -> Int? {
        let count = displayableRowCount()
        var next = row + step
        while next >= 0 && next < count {
            guard isMergedCaptionRow(storageIndex: messageEntry(atDisplayIndex: next).storageIndex) else {
                return next
            }
            next += step
        }
        return nil
    }

    /// Whether a day or the unread mark stands over the row at `row`.
    fileprivate func hasMark(atDisplayIndex row: Int) -> Bool {
        return unreadBand.marks(messageEntry(atDisplayIndex: row).message.uniqueIdentifier) || daySeparatorString(forDisplayIndex: row) != nil
    }

    fileprivate func runKey(forDisplayIndex row: Int) -> AirRunKey {
        let message = messageEntry(atDisplayIndex: row).message
        // KHANDAQ (inbox #198): the moment its bubble shows (docs/MESSAGE-TIME-AND-EDITS.md 2.4).
        let date = message.shownDate()
        return AirRunKey(author: runAuthor(of: message), date: date, standsAlone: AirLargeEmoji.stands(in: message))
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): a message that came, went or changed takes the bubbles beside it into its run
    /// or out of it: the corners and the gaps of the rows in view, in the same frame and without motion.
    fileprivate func refreshRunPlaces() {
        guard let tableView = tableView else {
            return
        }
        var moved = false
        for case let cell as ChatMovableDateCell in tableView.visibleCells {
            guard let row = tableView.indexPath(for: cell)?.row, row < displayableRowCount() else {
                continue
            }
            moved = cell.move(to: runPlace(forDisplayIndex: row)) || moved
        }
        guard moved else {
            return
        }
        UIView.performWithoutAnimation {
            tableView.performBatchUpdates(nil)
        }
    }

    /// The words of a text without the reply header, as one line of the tray shows them.
    fileprivate func plainEntryText(_ raw: String) -> String {
        let body = MessageReplyHelper.parse(raw).bodyText
        if let location = LocationMessage.parse(body) {
            return String(format: "%.5f, %.5f", location.latitude, location.longitude)
        }
        return MessageReplyHelper.normalizeForwardedHeader(body)
    }

    // MARK: Tray

    /// Our messages waiting for the person, oldest first. Only while they are not online: once they are,
    /// objcTox sends every undelivered text again and the messages belong to the log. KHANDAQ (16.12.2026,
    /// design/DESIGN.md "In transit tray"): one entry a message, as the row of the list and its pill count them
    /// (AirListDataSource.transitMessages): a picture with its caption, an album with its items and its caption.
    fileprivate func trayMessages() -> [AirTransitMessage] {
        guard let friend = friend, !friend.isInvalidated, !chat.isSavedMessages, !isFriendOnline else {
            return []
        }
        // KHANDAQ (redesign stage 3, E8): a file that could not be offered while the person is away waits
        // in the tray too, as the list's "In transit" counts it (AirListDataSource.transitPredicate).
        // KHANDAQ (0.2.57): not one the connection cut on its way: that one keeps its card and its bar in the
        // log ("Waiting for the connection"); pausedBy is OCTMessageFilePausedByConnection or nothing here.
        let waiting = messages.objects(with: NSPredicate(
            format: "senderUniqueIdentifier == nil AND ((messageText != nil AND messageText.isDelivered == NO) OR (messageFile != nil AND messageFile.fileType == %d AND messageFile.internalFileNumber == %d AND messageFile.pausedBy == 0))",
            OCTMessageFileType.waitingConfirmation.rawValue,
            Int32(bitPattern: kOCTToxFileNumberFailure)))
        var rows: [OCTMessageAbstract] = []
        for index in 0..<waiting.count {
            if let message = waiting.object(at: index), !message.isInvalidated, message.uniqueIdentifier != nil {
                rows.append(message)
            }
        }
        return AirListDataSource.transitMessages(rows, isGroup: false)
    }

    /// Brings the tray in line with the messages. Returns true when the log has to show other rows.
    @discardableResult
    fileprivate func refreshTray(animated: Bool) -> Bool {
        guard trayView != nil else {
            return false
        }
        if isTrayDeparting {
            needsTrayRefresh = true
            return false
        }
        var items: [AirQueueItem] = []
        var members: [String: [String]] = [:]
        for message in trayMessages() {
            guard let head = message.head,
                  var item = message.trayItem(time: timeFormatter.string(from: head.date()),
                                              words: { self.plainEntryText($0) }) else {
                continue
            }
            // KHANDAQ (redesign v2, C03 queue): the pencil of the entry, by the rules the sheet's Edit asks.
            item.editable = canEditTrayMessage(head)
            items.append(item)
            members[item.id] = message.rows.compactMap { $0.uniqueIdentifier }
        }
        let ids = items.map { $0.id }
        let hidden = Set(members.values.joined())
        if animated, ids.isEmpty, !trayIds.isEmpty, isFriendOnline, !trayView.isHidden, view.window != nil {
            departTray()
            return false
        }

        let changed = ids != trayIds || hidden != trayHiddenIds
        if changed {
            // A message that left the tray without the person coming online (a late receipt) rises too.
            for id in trayHiddenIds where !hidden.contains(id) {
                arrivals.add(id: id, fromField: false)
            }
            trayIds = ids
            trayHiddenIds = hidden
            displayGeneration += 1
            updateEditInTransit()
        }
        trayMembers = members

        var detail = ""
        if let friend = friend, !friend.isInvalidated {
            let name = AirTranscript.shortName(personName(friend))
            // KHANDAQ (NOT-03, D5): a signal is said only when one can go (docs/WAKE.md W3, 5.6).
            let hasPush = submanagerChats?.canWake(friend) ?? false
            detail = String(localized: hasPush ? "air_tray_wait_push_format" : "air_tray_wait_format", name)
        }
        let wasHidden = trayView.isHidden
        trayView.configure(items: items,
                           collapsed: String(localized: "air_transit_format", items.count),
                           expanded: String(localized: "air_tray_head_format", items.count),
                           detail: detail)
        if items.isEmpty {
            trayView.setExpanded(false, animated: false)
        }
        if animated, wasHidden != trayView.isHidden, view.window != nil {
            UIView.animate(withDuration: KQMotion.duration(KQMotion.layout), delay: 0, options: [.curveEaseOut, .beginFromCurrentState], animations: {
                self.view.layoutIfNeeded()
            }, completion: nil)
        }
        updateTableHeaderView()
        followRetryFocus()
        return changed
    }

    /// The person came online: the messages leave the tray one by one, 90 ms apart, and rise into the
    /// log in the same order; then the tray folds. With Reduce Motion they fade together.
    fileprivate func departTray() {
        let leaving = trayIds
        let members = trayMembers
        isTrayDeparting = true
        trayIds = []
        trayMembers = [:]
        trayHiddenIds = []
        displayGeneration += 1

        let step = UIAccessibilityIsReduceMotionEnabled() ? 0 : KQMotion.stagger
        for (index, id) in leaving.enumerated() {
            // The clock they had in the tray turns into the mark of the log, on every row of the message.
            for row in members[id] ?? [id] {
                statusMemory[row] = .transit
                arrivals.add(id: row, fromField: false, delay: step * Double(index))
            }
        }
        tableView?.reloadData()

        trayView.depart(ids: leaving) { [weak self] in
            self?.trayView.fold { [weak self] in
                guard let self = self else {
                    return
                }
                self.isTrayDeparting = false
                self.trayView.setExpanded(false, animated: false)
                var reload = self.needsLogReload
                self.needsLogReload = false
                if self.needsTrayRefresh {
                    self.needsTrayRefresh = false
                    reload = self.refreshTray(animated: true) || reload
                }
                if reload {
                    self.tableView?.reloadData()
                    self.updateEncryptionBannerVisibility()
                }
                self.updateTableHeaderView()
            }
        }
        // KHANDAQ (APP-13 i3, DESIGN-spaces.md 7.1): it comes by itself, so under a lock it waits for the lock to go.
        SpokenGate.say(String(localized: "air_tray_departed"), from: view)
    }

    fileprivate func trayMessage(id: String) -> OCTMessageAbstract? {
        guard trayIds.contains(id) else {
            return nil
        }
        return waitingTrayRow(id: id)
    }

    /// KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): the rows of the entry's message that still wait, its
    /// files and its caption: Cancel takes them all, never a part.
    fileprivate func trayRows(id: String) -> [OCTMessageAbstract] {
        guard trayIds.contains(id) else {
            return []
        }
        return (trayMembers[id] ?? [id]).compactMap { waitingTrayRow(id: $0) }
    }

    private func waitingTrayRow(id: String) -> OCTMessageAbstract? {
        // The managers may have gone (managersAreThere): a change of the failed sends is heard all the same.
        guard managersAreThere, let objects = submanagerObjects,
              let message = objects.object(withUniqueIdentifier: id, for: .messageAbstract) as? OCTMessageAbstract,
              !message.isInvalidated,
              message.messageText?.isDelivered == false || message.messageFile?.fileType == .waitingConfirmation else {
            return nil
        }
        return message
    }

    /// Same rule as in the log (ChatMessageEditRules, docs/MESSAGE-TIME-AND-EDITS.md §3.1): a text of ours, a reply too,
    /// not a location; one still waiting is changed where it waits, one that left without its receipt has no Edit.
    fileprivate func canEditTrayMessage(_ message: OCTMessageAbstract) -> Bool {
        return ChatMessageEditRules.canEdit(message, inSavedMessages: chat.isSavedMessages)
    }

    fileprivate func presentTrayActions(id: String, source: UIView) {
        guard let message = trayMessage(id: id) else {
            return
        }
        let sheet = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)
        sheet.popoverPresentationController?.sourceView = source
        sheet.popoverPresentationController?.sourceRect = source.bounds
        if canEditTrayMessage(message) {
            sheet.addAction(UIAlertAction(title: String(localized: "chat_edit_action"), style: .default) { [weak self] _ in
                self?.performTrayAction(.edit, id: id)
            })
        }
        sheet.addAction(UIAlertAction(title: String(localized: "air_tray_cancel"), style: .destructive) { [weak self] _ in
            self?.performTrayAction(.cancel, id: id)
        })
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        present(sheet, animated: true, completion: nil)
    }

    fileprivate func performTrayAction(_ action: AirTrayAction, id: String) {
        guard let message = trayMessage(id: id) else {
            return
        }
        switch action {
            case .edit:
                guard canEditTrayMessage(message) else {
                    // KHANDAQ (APP-13 i12): VoiceOver's action Edit is on every entry; the answer comes after what
                    // VoiceOver says of the action, in its queue, where it was said over it.
                    let words = TheirVideosAskedFor.queued(String(localized: "air_tray_edit_unavailable"))
                    ChatPrivateController.post(UIAccessibilityAnnouncementNotification, words)
                    return
                }
                presentMessageEditor(for: message)
            case .cancel:
                // KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): the whole message, as it went: every file
                // of an album or of a picture, and its caption.
                var failure: NSError?
                // The texts it takes away, named before they go (their rows are then invalid).
                var gone: [String] = []
                for row in trayRows(id: id) {
                    if row.messageFile != nil {
                        // A file never left: the transfer is called off and the entry says "Not sent" with
                        // "Send again" in the log.
                        do {
                            try submanagerFiles.cancelFileTransfer(row)
                        }
                        catch let error as NSError {
                            failure = failure ?? error
                        }
                        continue
                    }
                    // Gone here, and retracted on the person's device if a copy ever reached it.
                    if let identifier = row.uniqueIdentifier {
                        gone.append(identifier)
                    }
                    submanagerChats?.deleteMessage(forBoth: row)
                }
                if let failure = failure {
                    handleErrorWithType(.cancelFileTransfer, error: failure)
                }
                // KHANDAQ (19.12.2026): the edit of a text called off here ends at once and the field keeps its words;
                // before, the plate of the edit stood until Save said the message was gone.
                messagesLeft(gone)
        }
    }

    // MARK: A video being prepared (KHANDAQ, MED-14)

    /// The entry of a video of ours being made smaller, under the newest entry of the log; only its bar moves while it
    /// stays.
    func refreshPreparationEntry() {
        guard let tableView = tableView, !chat.isInvalidated else {
            return
        }
        guard let entry = VideoPreparationBoard.shared.entry(chatId: chat.uniqueIdentifier) else {
            if preparationEntry.entry != nil {
                preparationEntry.clear()
                ChatLogEnd.install([], in: tableView)
            }
            return
        }
        let shownBefore = preparationEntry.entry?.number == entry.number && preparationEntry.superview != nil
        preparationEntry.show(entry, theme: theme, width: tableView.bounds.width) {
            VideoPreparationBoard.shared.cancel(entry.number)
        }
        if !shownBefore {
            ChatLogEnd.install([preparationEntry], in: tableView)
        }
    }

    // MARK: Refused messages

    fileprivate func refreshFailedSends(animated: Bool) {
        guard failedList != nil else {
            return
        }
        let items = AirFailedSends.shared.items(forChat: chat.uniqueIdentifier).map {
            AirQueueItem(id: $0.id, text: plainEntryText($0.text), time: timeFormatter.string(from: $0.date), status: .failed)
        }
        let wasHidden = failedList.isHidden
        failedList.configure(items: items)
        if animated, wasHidden != failedList.isHidden, view.window != nil {
            UIView.animate(withDuration: KQMotion.duration(KQMotion.layout), delay: 0, options: [.curveEaseOut, .beginFromCurrentState], animations: {
                self.view.layoutIfNeeded()
            }, completion: nil)
        }
        followRetryFocus()
    }

    /**
     KHANDAQ (APP-13 i13, docs/SPOKEN.md section 5; Android's AirChatSpeech.notSent, A-06): a text refused as it goes,
     which waits with Retry over the field from now on, is said so with the start of its words, once, after what
     VoiceOver says; under a lock once it goes, while the text still waits (SpokenGate). It changed in silence: only a
     Retry that failed said "not sent".
     */
    fileprivate func sayNotSent(_ item: AirFailedSend) {
        let chatId: String = chat.uniqueIdentifier
        SpokenGate.say(AirFailedSends.notSentWords(plainEntryText(item.text)), from: failedList, queued: true,
                       still: { AirFailedSends.shared.items(forChat: chatId).contains { $0.id == item.id } })
    }

    /// KHANDAQ (APP-13 i14): the conversation is in front for what VoiceOver is told of it by itself: on the screen in
    /// its window, its dossier closed and no other screen over it (absenceCovered).
    fileprivate var speechInFront: Bool {
        return managersAreThere && isConversationOnScreen && isViewLoaded && view.window != nil && !absenceCovered
    }

    /**
     KHANDAQ (APP-13 i14, docs/SPOKEN.md section 6; Android's MessageListFragment.add_message and AirChatSpeech, A-10):
     a message of the person's that came into the conversation in front is told to VoiceOver, the newest of the change
     that speaks, after what VoiceOver says: their name and the start of its words, as the row of the chat in the list
     says them. What was missed is told by its line ("Unread messages"), and the words are read only while VoiceOver
     runs. It came in silence.
     */
    fileprivate func sayWhatCame(insertions: [Int]) {
        guard !insertions.isEmpty, AirChatSpeech.listening(), let tableView = tableView, speech.isOpen(tableView),
              !absenceMark.holdsWhatComes else {
            return
        }
        for index in insertions {
            guard let message = messages.object(at: index), AirChatSpeech.speaks(message, in: chat) else {
                continue
            }
            let author = friend.map { $0.isInvalidated ? "" : personName($0) } ?? ""
            speech.came(AirChatSpeech.words(author: author, line: ChatListContent.line(of: message, in: chat)),
                        from: tableView)
            return
        }
    }

    /// "Retry": the same text through the same call as the send button. KHANDAQ (APP-13 i17): VoiceOver's focus on
    /// `retry`, the button pressed, follows the text to where it shows again (AirRetryFocus).
    fileprivate func retryFailedSend(id: String, from retry: UIView? = nil) {
        let chatId: String = chat.uniqueIdentifier
        guard let item = AirFailedSends.shared.items(forChat: chatId).first(where: { $0.id == id }) else {
            return
        }
        let press = retryFocus.pressed(retry)
        AirFailedSends.shared.remove(id: id, fromChat: chatId)
        chatInputViewManager.resend(item.text, completion: { [weak self] sent in
            guard !sent else {
                return
            }
            let back = AirFailedSends.shared.add(text: item.text, date: item.date, toChat: chatId)
            // KHANDAQ (APP-13 i17): its bubble shows first, then the focus goes to its Retry, then "not sent" is said.
            self?.refreshFailedSends(animated: true)
            self?.retryFocus.became(back.id, press: press)
            self?.followRetryFocus()
            // KHANDAQ (APP-13 i3): the answer comes later than the tap, so a lock can be up by then (SpokenGate).
            // KHANDAQ (APP-13 i17): after what VoiceOver says of the Retry its focus came to; it was said over it.
            SpokenGate.say(String(localized: "air_delivery_failed"), from: self?.view, queued: true)
        }, taken: { [weak self] messageId in
            self?.retryFocus.became(messageId, press: press)
            self?.followRetryFocus()
        })
    }

    /**
     KHANDAQ (APP-13 i17, docs/SPOKEN.md section 4, the third way; Android's AirChatPanel.followRetry, APP-13 a9):
     the text VoiceOver's focus on Retry waits for, where it shows now, takes the focus, once (AirRetryFocus): Retry
     of the bubble it came back as refused; its entry in the tray, or the tray's heading while the tray is folded;
     its row in the log. Asked as the refused texts, the tray or a row of the log change, and as the send tells where
     the text went; the log by the rows it drew, not the table, which would lay its rows out before it heard of a
     change.
     */
    fileprivate func followRetryFocus() {
        guard let id = retryFocus.awaited() else {
            return
        }
        var place: UIView? = failedList?.retry(of: id)
        if place == nil, trayView != nil,
           let entry = trayMembers.first(where: { $0.key == id || $0.value.contains(id) })?.key {
            place = trayView.place(of: entry)
        }
        if place == nil {
            place = cellOnScreen(drawing: id)
        }
        guard let shown = place else {
            return
        }
        retryFocus.cameTo(id, place: shown) { [weak self] place in
            return self?.speech.isOpen(place) ?? false
        }
    }

    /// KHANDAQ (APP-13 i17): the row of `message` is drawn in the log; if VoiceOver's focus on Retry waits for it, the
    /// focus comes once the row stands in the table.
    fileprivate func retryFocusMayCome(to message: OCTMessageAbstract) {
        guard let id = message.uniqueIdentifier, retryFocus.awaited() == id else {
            return
        }
        DispatchQueue.main.async { [weak self] in
            self?.followRetryFocus()
        }
    }

    fileprivate func presentFailedSendActions(id: String, source: UIView) {
        let chatId: String = chat.uniqueIdentifier
        guard let item = AirFailedSends.shared.items(forChat: chatId).first(where: { $0.id == id }) else {
            return
        }
        let parsed = MessageReplyHelper.parse(item.text)
        let sheet = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)
        sheet.popoverPresentationController?.sourceView = source
        sheet.popoverPresentationController?.sourceRect = source.bounds
        sheet.addAction(UIAlertAction(title: String(localized: "air_retry"), style: .default) { [weak self] _ in
            self?.retryFailedSend(id: id)
        })
        // KHANDAQ (28.11.2026): a reply goes back to the field with its quote back in the bar.
        sheet.addAction(UIAlertAction(title: String(localized: "chat_edit_action"), style: .default) { [weak self] _ in
            guard let self = self else {
                return
            }
            AirFailedSends.shared.remove(id: id, fromChat: chatId)
            self.messageEditor.cancel()
            // The header names you as the others know you; the bar says "yourself" (ChatReplyController).
            if let reply = self.resumedReply(parsed.reply) {
                self.replyController.resumeReply(reply, theme: self.theme)
            }
            self.chatInputView.text = parsed.bodyText
            _ = self.chatInputView.becomeFirstResponder()
        })
        sheet.addAction(UIAlertAction(title: String(localized: "air_tray_cancel"), style: .destructive) { _ in
            AirFailedSends.shared.remove(id: id, fromChat: chatId)
        })
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        present(sheet, animated: true, completion: nil)
    }

    // MARK: Composer

    /// The line under the field says nothing of the person's presence, which the line under the name says (task 19A):
    /// only what our own node does to a message, and that a note of "For yourself" stays on this device. Before task 19A
    /// it said "Goes right away: Amina is online" and "Waits in transit: Yusuf is offline".
    fileprivate func refreshComposeState(animated: Bool) {
        guard let hintView = chatInputView?.hintView else {
            return
        }
        // Saved messages never leave the phone, so our own node has nothing to say there.
        let ownNode = chat.isSavedMessages ? nil : AirComposeHint.ownNode(AirSelfNetwork.state)
        hintView.setHint(ownNode ?? AirComposeHint.make(isSaved: chat.isSavedMessages), animated: animated)
    }

    /// The length counter once a tenth of the room is left, then how many messages a longer text goes
    /// as. Nothing waits for its length: ChatInputViewManager sends a long text in parts.
    /// KHANDAQ (task 50, docs/LONG-TEXTS.md section 3): it counts characters, the 4096 of one message, in Saved Messages
    /// too, whose notes are cut the same way.
    fileprivate func updateComposeLimit() {
        guard let hintView = chatInputView?.hintView else {
            return
        }
        let text = chatInputView.text.trimmingCharacters(in: .whitespacesAndNewlines)
        // KHANDAQ (28.11.2026): an edit goes whole, in one packet with the markup it keeps; a note of Saved Messages
        // takes any length.
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 3 and 6.1): the characters of its words against 4096, the markup it keeps
        // not counted; past them by how many, in the colour of a fault, and Save saves nothing (ChatMessageEditor).
        if let edit = messageEditor?.session {
            let said = edit.isSaved || text.isEmpty ? nil : AirTextLimit.counter(of: text, edit: true)
            hintView.setCounter(text: said.map { AirTextLimit.words(of: $0) }, warning: said?.isOver ?? false)
            chatInputView.sendBlocked = false
            return
        }
        guard friend != nil || chat.isSavedMessages, !text.isEmpty else {
            hintView.setCounter(remaining: nil)
            chatInputView.sendBlocked = false
            return
        }
        // The reply header travels in the first message and is not counted.
        let head = MessageReplyHelper.encode(replyController.pendingMeta, bodyText: "")
        hintView.setCounter(text: AirTextLimit.counterText(of: head + text, headUnits: head.utf16.count))
        chatInputView.sendBlocked = false
    }

    // MARK: Search

    @objc fileprivate func searchButtonPressed() {
        if dossierView != nil {
            closeDossier()
        }
        if messageSearchController == nil {
            setupMessageSearch()
            navigationController?.navigationBar.setNeedsLayout()
            navigationController?.view.layoutIfNeeded()
        }
        // The bar has to be in the navigation bar before it can take the keyboard.
        DispatchQueue.main.async { [weak self] in
            guard let controller = self?.messageSearchController else {
                return
            }
            controller.isActive = true
            DispatchQueue.main.async {
                controller.searchBar.becomeFirstResponder()
            }
        }
    }

    /// KHANDAQ (inbox #53, 29.11.2026): the steps of a search stand in the place of the field while the search is open,
    /// and give it back while messages are picked: the bar of the picked ones stands over the field then.
    fileprivate var showsSearchSteps: Bool {
        return searchStepper.isOpen && tableView?.isEditing != true
    }

    /// The log reaches down to the steps of an open search, else to the strips over the field.
    fileprivate func pinLogBottom() {
        if showsSearchSteps {
            tableViewToChatInputConstraint.deactivate()
            tableViewToSearchStepsConstraint.activate()
        }
        else {
            tableViewToSearchStepsConstraint.deactivate()
            tableViewToChatInputConstraint.activate()
        }
    }

    /// The field, the reply over it and the strips between it and the log give their place to the steps, or take it back.
    fileprivate func placeSearchSteps(animated: Bool) {
        searchStepper.place(showing: showsSearchSteps,
                            over: [chatInputView, replyController.previewView, bottomStack],
                            in: view,
                            animated: animated,
                            pinLog: pinLogBottom)
    }

    // MARK: Dossier

    fileprivate func toggleDossier() {
        if dossierView != nil {
            closeDossier()
        }
        else {
            openDossier()
        }
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5.1): the dossier of the person opens with the chat (Info of its row),
    /// at once when the chat is on the screen already.
    func opensDossierOnAppear() {
        guard isViewLoaded, view.window != nil else {
            openDossierOnAppear = true
            return
        }
        openDossier()
    }

    fileprivate func openDossier() {
        guard dossierView == nil, let friend = friend, !friend.isInvalidated else {
            return
        }
        _ = chatInputView.resignFirstResponder()
        if reactionPopup.isVisible {
            reactionPopup.dismiss(animated: false)
        }
        if let search = messageSearchController, search.isActive {
            search.isActive = false
        }

        let dossier = AirDossierView()
        let content = dossierContent(for: friend)
        dossierSignature = signature(of: content)
        dossier.configure(content)
        wireDossier(dossier)
        view.addSubview(dossier)
        dossier.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide.snp.top)
            $0.leading.trailing.bottom.equalTo(view)
        }
        view.layoutIfNeeded()
        dossierView = dossier
        // KHANDAQ (02.12.2026, inbox #104): the dossier stands over the whole log, another screen over the
        // conversation.
        absenceMark.coverChanged()
        // KHANDAQ (APP-13 i14): a message that waits to be told is not.
        speech.stop()
        // KHANDAQ (redesign v2, C08 `contact`): the kit's contact profile, a page over the conversation that takes the
        // chat's bar while it stands (AirDossierView.takeBar); closing gives the bar back.
        dossier.takeBar(of: navigationItem)
        dossier.open()
        titleView.setExpanded(true)
    }

    fileprivate func closeDossier(completion: (() -> Void)? = nil) {
        guard let dossier = dossierView else {
            completion?()
            return
        }
        dossierView = nil
        absenceMark.coverChanged()
        titleView.setExpanded(false)
        dossier.close { [weak dossier] in
            dossier?.removeFromSuperview()
            completion?()
        }
        UIAccessibilityPostNotification(UIAccessibilityScreenChangedNotification, titleView)
    }

    fileprivate func refreshDossierIfNeeded() {
        guard let dossier = dossierView, let friend = friend, !friend.isInvalidated else {
            return
        }
        let content = dossierContent(for: friend)
        let next = signature(of: content)
        guard next != dossierSignature else {
            return
        }
        dossierSignature = next
        dossier.update(content)
    }

    /// Everything the dossier shows that can change while it is open.
    fileprivate func signature(of content: AirDossierContent) -> String {
        // Apart, so the type checker has a short literal to solve.
        let approximately: String = content.approximately.map { "~" + $0 } ?? ""
        return [content.name, content.statusMessage, content.linkText, content.notifications, content.notifyValue,
                content.verification, String(content.photo != nil), content.copy.text, content.wallpaper ?? "",
                content.autoDelete ?? "", content.autoDeleteNote ?? "", approximately]
            .joined(separator: "|")
    }

    fileprivate func dossierContent(for friend: OCTFriend) -> AirDossierContent {
        let name = personName(friend)
        let shortName = AirTranscript.shortName(name)
        let reach = currentReach(for: friend)
        let link = AirLinkState(reach: reach)
        let now = Date()

        let linkText: String
        switch link {
            case .direct:
                linkText = String(localized: "air_dossier_link_direct")
            case .relay:
                linkText = String(localized: "air_dossier_link_relay")
            case .none:
                linkText = String(localized: "air_dossier_link_none")
        }

        var statusLines: [String] = []
        // KHANDAQ (names, docs/NAMES.md §5): their own name as they chose it, cleaned.
        let ownName = NameDisplay.clean(friend.name)
        if !ownName.isEmpty, ownName != name {
            statusLines.append(ownName)
        }
        // KHANDAQ (task 27): the status as drawn, without the emoji the rules hide.
        if let status = friend.statusMessage.map(EmojiShown.drawn), !EmojiRules.isBlank(status) {
            statusLines.append(status)
        }

        let verifiedAt = AirLocalStore.shared.verifiedAt(publicKey: friend.publicKey)
        let verification: String
        if let date = verifiedAt {
            // The month in words, as the day marks write it: a numeric date reads month-first or
            // day-first depending on the region, and "11/8/26" is ambiguous.
            let formatter = DateFormatter()
            formatter.locale = AppLanguage.locale
            formatter.setLocalizedDateFormatFromTemplate("dMMMMy")
            verification = String(localized: "air_dossier_verified_format", formatter.string(from: date))
        }
        else {
            verification = String(localized: "air_dossier_not_verified")
        }

        // KHANDAQ (NOT-03): their notifications are an address of the contract that is alive.
        let hasPush = submanagerChats?.friendHasWakeAddress(friend) ?? false
        let initials = AirInitials.from(name)
        var content = AirDossierContent(
                name: name,
                statusMessage: statusLines.joined(separator: "\n"),
                tile: .person(initials: initials, tone: AirTone.index(for: friend.publicKey)),
                photo: personPhoto(friend),
                initials: initials,
                link: link,
                linkText: linkText,
                notifications: hasPush ? String(localized: "air_dossier_push_on_format", NameDisplay.isolate(shortName)) : String(localized: "air_dossier_push_off"),
                notifyValue: ChatNotifications.valueText(ChatNotifications.state(of: chat, now: now), now: now),
                verification: verification,
                isVerified: verifiedAt != nil,
                key: friend.publicKey,
                address: friend.address)
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): the approximate words in place of Online and Offline, none
        // while our own node is not online, and no link.
        if reach.isApproximate {
            content.approximately = reach.approximateWords?.text ?? ""
        }
        else if case .ownNode = reach, OnlineSeenNow.contact(friend) {
            content.approximately = ""
        }
        // KHANDAQ (task 16, stage 3, part 2): the row Wallpaper, under Notifications.
        content.wallpaper = ChatWallpaperTarget.key(of: chat).map { ChatWallpaperTarget.rowValue(chat: $0) }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 9 rule 1 and 11 rule 3): the row Auto-delete messages, after them.
        if let state = autoDeleteState(of: friend) {
            content.autoDelete = AutoDeleteWords.name(state.held.timer.period)
            content.autoDeleteNote = AutoDeleteNotes.pending(state.notice, personName: shortName)
        }
        return content
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md 2.1): the timer of the chat and what is said of our change, for a contact
    /// who is not blocked; nil for any other chat (Saved Messages, a removed or blocked contact).
    /// KHANDAQ (14.12.2026, the release run of 1.4.41): nil too once the profile's manager went: the head and the dossier
    /// read it on each change of the friend's row, and the submanager of chats, held weakly, was unwrapped there.
    fileprivate func autoDeleteState(of friend: OCTFriend) -> (held: OCTAutoDeleteHeld, notice: OCTAutoDeleteNotice, key: String)? {
        guard !friend.isInvalidated, !chat.isInvalidated, let book = submanagerChats?.autoDelete,
              let key = book.friendKey(of: chat),
              OCTAutoDelete.offersTimer(person: true, saved: chat.isSavedMessages, community: false, contact: true,
                                        blocked: AirLocalStore.shared.isBlocked(publicKey: key), member: false, role: nil) else {
            return nil
        }
        return (book.held(friendKey: key), book.notice(friendKey: key), key)
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md 9 rule 2): the choices of the chat's timer; a period picked becomes the
    /// chat's timer, for both of them (OCTAutoDeleteBook change), and the dossier and the header follow.
    fileprivate func openAutoDeleteChoices() {
        guard managersAreThere, let friend = friend, let state = autoDeleteState(of: friend) else {
            return
        }
        let name = AirTranscript.shortName(personName(friend))
        let choices = AutoDeleteChoicesController(title: String(localized: "air_autodelete_title"),
                                                  held: state.held.timer.period,
                                                  notes: AutoDeleteNotes.person(state.notice, personName: name))
        choices.onChoose = { [weak self] period in
            guard let self = self, self.managersAreThere, !self.chat.isInvalidated else {
                return
            }
            _ = self.submanagerChats?.autoDelete?.change(period: period, in: self.chat, byDefault: false)
            self.autoDeleteChanged()
        }
        choices.show(from: self)
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md 9 rule 3): the timer of the chat changed, or may have (a change taken, our
    /// own, its confirmation): the small timer of the header and the open dossier say it. While our change waits
    /// with its minute running, the dossier is read again once the minute is over, to say `unsupported` (the audit of
    /// MSG-34, 2e; section 11, rule 3).
    fileprivate func autoDeleteChanged() {
        autoDeleteMinute?.cancel()
        autoDeleteMinute = nil
        guard let friend = friend, !friend.isInvalidated, titleView != nil else {
            return
        }
        let state = autoDeleteState(of: friend)
        titleView.setAutoDelete(period: state?.held.timer.period ?? 0)
        refreshDossierIfNeeded()
        if let state = state, state.notice == .waiting, state.held.sentAtMs > 0, let book = submanagerChats?.autoDelete {
            let left = max(0, state.held.sentAtMs + kOCTAutoDeleteUnconfirmedAfterMs - book.nowMs()) + 1000
            let work = DispatchWorkItem { [weak self] in
                self?.autoDeleteChanged()
            }
            autoDeleteMinute = work
            DispatchQueue.main.asyncAfter(deadline: .now() + .milliseconds(Int(left)), execute: work)
        }
    }

    /// KHANDAQ (the audit of MSG-34, 2e): the book kept something for a chat with a person; this one's says it.
    @objc fileprivate func autoDeleteHeldChanged(_ note: Notification) {
        guard managersAreThere, !chat.isInvalidated, let book = submanagerChats?.autoDelete,
              let key = book.friendKey(of: chat),
              (note.userInfo?[kOCTAutoDeleteFriendKeyKey] as? String) == key else {
            return
        }
        autoDeleteChanged()
    }

    fileprivate func wireDossier(_ dossier: AirDossierView) {
        dossier.onClose = { [weak self] in
            self?.closeDossier()
        }
        // KHANDAQ (redesign v2, C08 `contact`): Call and Video call on the page are the header's own calls, with their
        // permission and offline paths.
        dossier.onCall = { [weak self] in
            self?.audioCallButtonPressed()
        }
        dossier.onVideoCall = { [weak self] in
            self?.videoCallButtonPressed()
        }
        // KHANDAQ (mute for a time, 30.11.2026): the row Notifications opens the items of "Mute notifications".
        dossier.notifyRow.menuProvider = { [weak self] in
            guard let self = self, !self.chat.isInvalidated else {
                return nil
            }
            return ChatMuteMenu.menu(for: self.chat, groups: nil, present: { [weak self] controller in
                self?.present(controller, animated: true, completion: nil)
            })
        }
        dossier.onVerify = { [weak self] in
            self?.presentKeyCheck()
        }
        dossier.onUnverify = { [weak self] in
            guard let friend = self?.friend, !friend.isInvalidated else {
                return
            }
            AirLocalStore.shared.setVerified(nil, publicKey: friend.publicKey)
        }
        dossier.onCopyKey = { [weak self] in
            guard let friend = self?.friend, !friend.isInvalidated else {
                return
            }
            // KHANDAQ (29.11.2026, DESIGN-contact-ids.md §2): their whole ID once it is known, else their key.
            let copy = AirContactCopy.of(address: friend.address, publicKey: friend.publicKey)
            AppPasteboard.current.string = copy.text
            UINotificationFeedbackGenerator().notificationOccurred(.success)
            UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, copy.done)
        }
        dossier.onShowQR = { [weak self] in
            self?.showKeyQR()
        }
        dossier.onRename = { [weak self] in
            self?.presentRename()
        }
        dossier.onAttachments = { [weak self] in
            guard let self = self else {
                return
            }
            self.delegate?.chatPrivateControllerShowAttachments(self, forChat: self.chat)
        }
        dossier.onWallpaper = { [weak self] in
            self?.openWallpaper()
        }
        dossier.onAutoDelete = { [weak self] in
            self?.openAutoDeleteChoices()
        }
        dossier.onClearHistory = { [weak self] in
            self?.confirmClearHistory()
        }
        dossier.onRemove = { [weak self] in
            self?.confirmContactRemoval()
        }
        dossier.onBlock = { [weak self] in
            self?.confirmBlock()
        }
    }

    /// KHANDAQ (task 16, stage 3, part 2): the row Wallpaper of the dossier: the chat's screen, pushed over the
    /// conversation with the dossier open, so Back returns to it. Nothing once the chat or the managers went; the screen
    /// itself writes nothing after that (ChatWallpaperTarget.isThere).
    fileprivate func openWallpaper() {
        guard managersAreThere, !chat.isInvalidated,
              let target = ChatWallpaperTarget.of(chat, alsoThere: { [weak self] in self?.managersAreThere ?? false }),
              let navigation = navigationController else {
            return
        }
        navigation.pushViewController(AirChatWallpaperController(chat: target), animated: true)
    }

    /// A chat's own wallpaper changed (applied, reset, gone with its chat): the open dossier's row says it. The
    /// wallpaper under the log follows by itself (ChatWallpaperView).
    @objc fileprivate func chatWallpaperChanged() {
        refreshDossierIfNeeded()
    }

    /// "Check key": the person reads the first 64 characters of their ID, which is the key in the dossier.
    fileprivate func presentKeyCheck() {
        guard let friend = friend, !friend.isInvalidated else {
            return
        }
        let message = String(localized: "air_verify_message") + "\n\n" + AirKeyFormat.lines(friend.publicKey)
        let alert = UIAlertController(title: String(localized: "air_verify_title"), message: message, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        alert.addAction(UIAlertAction(title: String(localized: "air_verify_match"), style: .default) { [weak self] _ in
            guard let friend = self?.friend, !friend.isInvalidated else {
                return
            }
            AirLocalStore.shared.setVerified(Date(), publicKey: friend.publicKey)
        })
        present(alert, animated: true, completion: nil)
    }

    fileprivate func showKeyQR() {
        guard let friend = friend, !friend.isInvalidated else {
            return
        }
        // KHANDAQ (tester #9700, 24.12.2026): titled by the row QR code that opens it; "My QR code" said the key
        // under it was your own.
        let controller = QRViewerController(theme: theme,
                                            text: friend.publicKey,
                                            heading: String(localized: "air_qr_key_heading_format", NameDisplay.isolate(AirTranscript.shortName(personName(friend)))),
                                            subtitle: String(localized: "air_qr_key_subtitle"),
                                            screenTitle: String(localized: "air_dossier_qr"))
        navigationController?.pushViewController(controller, animated: true)
    }

    fileprivate func presentRename() {
        guard let friend = friend, !friend.isInvalidated else {
            return
        }
        let controller = TextEditController(theme: theme, title: String(localized: "nickname"), defaultValue: friend.cleanName, validatesName: true, changeTextHandler: { [weak self] newValue in
            guard let self = self, let friend = self.friend, !friend.isInvalidated else {
                return
            }
            self.submanagerObjects.change(friend, nickname: newValue)
        }, userFinishedEditing: { [weak self] in
            _ = self?.navigationController?.popViewController(animated: true)
        })
        navigationController?.pushViewController(controller, animated: true)
    }

    /// KHANDAQ (task 19C, CNT-12): Clear history, as in a group's dossier: asked from below, the verb in the danger
    /// colour; then the messages of the conversation and their files go from this device, as Delete all messages
    /// takes them. The contact stays and nothing is sent: the other person keeps theirs.
    fileprivate func confirmClearHistory() {
        let sheet = AirConfirm.sheet(title: String(localized: "air_dossier_clear_history_title"),
                                     message: String(localized: "air_dossier_clear_history_message"),
                                     verb: String(localized: "air_dossier_clear_history"),
                                     source: view) { [weak self] in
            guard let self = self, !self.chat.isInvalidated else {
                return
            }
            self.closeDossier()
            ResumePlaceStore.chatGone(self.chat.uniqueIdentifier) // KHANDAQ (inbox #123): and its place
            self.submanagerChats?.removeAllMessages(in: self.chat, removeChat: false)
        }
        present(sheet, animated: true, completion: nil)
    }

    fileprivate func confirmContactRemoval() {
        guard let friend = friend, !friend.isInvalidated else {
            return
        }
        // E21: from below, as "Block" next to it.
        let sheet = AirConfirm.sheet(title: String(localized: "air_dossier_remove_title_format", NameDisplay.isolate(personName(friend))),
                                     message: String(localized: "air_dossier_remove_message"),
                                     verb: String(localized: "alert_delete"),
                                     source: view) { [weak self] in
            guard let self = self, let friend = self.friend, !friend.isInvalidated else {
                return
            }
            self.prepareForContactRemoval()
            self.delegate?.chatPrivateControllerRemoveContact(self, friend: friend)
        }
        present(sheet, animated: true, completion: nil)
    }

    /// "Block": one sentence says what happens, the button is the verb. The key goes into this device's
    /// block list first, then the contact leaves through the same path as "Remove".
    fileprivate func confirmBlock() {
        guard let friend = friend, !friend.isInvalidated else {
            return
        }
        // KHANDAQ (redesign v2, C08 `block`, COORDINATION 12): the kit's confirmation card from below: the person's face,
        // the question with the name, what follows, Block filled in red with the ban sign, Cancel apart, and where the
        // blocked keys are kept as the note under the card. The block itself is as before.
        let model = dossierContent(for: friend)
        let side = AirConfirm.faceSide
        let face = AirTileView(side: side, initialsFont: KQFont.font(.display), cornerRadius: side * KQRatio.avatarCorner)
        face.configure(style: model.tile, photo: model.photo)
        face.accessibilityIdentifier = "air.confirm.face"
        let card = AirConfirm.card(title: String(localized: "air_dossier_block_title_format", NameDisplay.isolate(personName(friend))),
                                   message: String(localized: "air_dossier_block_message"),
                                   verb: String(localized: "air_dossier_block"),
                                   verbIcon: "ban",
                                   face: face,
                                   note: String(localized: "air_blocked_section_note")) { [weak self] in
            guard let self = self, let friend = self.friend, !friend.isInvalidated else {
                return
            }
            AirLocalStore.shared.block(publicKey: friend.publicKey)
            self.prepareForContactRemoval()
            self.delegate?.chatPrivateControllerRemoveContact(self, friend: friend)
        }
        present(card, animated: true, completion: nil)
    }

    /// The conversation stops reading Realm before the coordinator removes the contact and the chat:
    /// nothing here may touch them once they are gone.
    fileprivate func prepareForContactRemoval() {
        messagesToken?.invalidate()
        messagesToken = nil
        friendToken?.invalidate()
        friendToken = nil
        presenceRefreshTimer?.invalidate()
        presenceRefreshTimer = nil
        airObservers.forEach { NotificationCenter.default.removeObserver($0) }
        airObservers = []
        NotificationCenter.default.removeObserver(self, name: NSNotification.Name.UIApplicationDidBecomeActive, object: nil)
        absenceMark.stop()
        speech.stop()
        if isActiveLocationSharingChat {
            AppDelegate.location_sharing_contact_pubkey = "-1"
            stopLocationSharing()
        }
        chatInputViewManager.endUserInteraction()
        if let dossier = dossierView {
            dossierView = nil
            dossier.removeFromSuperview()
        }
    }
}

extension ChatPrivateController: UISearchControllerDelegate {
    /// KHANDAQ (inbox #53, 29.11.2026): the steps through the matches take the place of the field.
    func willPresentSearchController(_ searchController: UISearchController) {
        searchStepper.host = self
        searchStepper.open()
        placeSearchSteps(animated: true)
    }

    /// KHANDAQ (task 56, APP-15 level 2b): as a search opens, the system sets the words of the field in its own
    /// colour, over the plate's (iOS 26.5, 30.12.2026): the plate is laid again once the search has opened.
    func didPresentSearchController(_ searchController: UISearchController) {
        ChatMessageSearch.standFieldOnAPlate(of: searchController.searchBar)
    }

    /// Cancel: the field comes back.
    func willDismissSearchController(_ searchController: UISearchController) {
        searchStepper.close()
        placeSearchSteps(animated: true)
    }

    /// Search goes back behind its button once it is closed.
    func didDismissSearchController(_ searchController: UISearchController) {
        navigationItem.searchController = nil
        messageSearchController = nil
        guard !messageSearchQuery.isEmpty else {
            return
        }
        messageSearchQuery = ""
        tableView?.reloadData()
    }
}

/// KHANDAQ (inbox #53, 29.11.2026): what the steps of a search move through: the log of the matches.
// KHANDAQ (task 29, docs/PLAY-NEXT.md): what the chain of voice notes and circles reads of this conversation.
extension ChatPrivateController: PlayNextScreen {
    var playNextTable: UITableView? {
        return isViewLoaded ? tableView : nil
    }

    var playNextShown: Bool {
        return managersAreThere && isConversationOnScreen && view.window != nil
            && UIApplication.shared.applicationState != .background
    }

    var playNextHeld: PlayNext.How? {
        if tableView?.isEditing == true || searchStepper.isOpen || !messageSearchQuery.isEmpty {
            return .filtered
        }
        return chatInputView?.isRecording == true ? .record : nil
    }

    /// The next one the chain waits for the bytes of; read by the tests.
    var playNextWaits: String? {
        return playNext?.waitsFor
    }

    var playNextIsGroup: Bool {
        return false
    }

    func playNextWaitsForTap(_ message: OCTMessageAbstract) -> Bool {
        return false
    }
}

extension ChatPrivateController: ChatSearchStepperHost {
    var searchMessages: Results<OCTMessageAbstract> {
        return messages
    }

    var searchLoadedCount: Int {
        return min(visibleMessages, messages.count)
    }

    var searchQuery: String {
        return messageSearchQuery
    }

    func bringUpSearchMatch(_ message: OCTMessageAbstract, at storageIndex: Int, movesFocus: Bool) {
        guard let tableView = tableView else {
            return
        }
        // Only the match the steps stand at glows: the row that draws it (searchRow).
        tableView.visibleCells.forEach { AirBubbleLight.endGlow(on: $0) }
        let row = searchRow(of: message, at: storageIndex)
        _ = replyController.bringUp(row.message, at: row.storageIndex, of: messages, tableView: tableView, theme: theme,
                                    displayRow: { [weak self] storageIndex in
                                        self?.displayIndex(forStorageIndex: storageIndex)
                                    },
                                    ensureLoaded: { [weak self] storageIndex in
                                        self?.loadHistory(through: storageIndex)
                                    },
                                    closeSearch: nil,
                                    movesFocus: movesFocus)
    }

    /// KHANDAQ (inbox #181): you by your own tile and "You" (every row of Saved Messages is yours), the person by their
    /// name and their photo, else their initials in their tone; a contact removed as the header names it.
    func searchAuthor(of message: OCTMessageAbstract) -> ChatSearchAuthor {
        if chat.isSavedMessages || message.isOutgoing() {
            return ChatSearchAuthor(name: String(localized: "air_you"),
                                    tile: .me(initials: AirInitials.from(NameDisplay.own(submanagerUser?.userName()))),
                                    photo: nil)
        }
        guard let friend = friend, !friend.isInvalidated else {
            return ChatSearchAuthor(name: String(localized: "contact_deleted"), tile: .person(initials: "", tone: 0),
                                    photo: nil)
        }
        let name = personName(friend)
        return ChatSearchAuthor(name: name,
                                tile: .person(initials: AirInitials.from(name), tone: AirTone.index(for: friend.publicKey)),
                                photo: personPhoto(friend))
    }

    /// KHANDAQ (inbox #181): while the list shows, the log under it is not drawn and the screen reader reaches the band
    /// and the pinned strip, the list and the steps alone; once it goes, what the log shows counts as seen again.
    func searchListShown(_ shown: Bool) {
        let list = searchStepper.list
        tableView?.isHidden = shown
        if shown {
            list.place(over: tableView, in: view)
            let reached: [UIView?] = [topStack, list, searchStepper.bar]
            view.accessibilityElements = reached.compactMap { $0 }
        }
        else {
            list.removeFromSuperview()
            view.accessibilityElements = nil
            badgeJumps?.scheduleSeenCheck()
        }
        UIAccessibilityPostNotification(UIAccessibilityLayoutChangedNotification, nil)
    }

    /// KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 3): the row that draws `message`, found by a search: its own;
    /// a caption merged into its file, its file's; an item or the caption of an album, the album's; the line of a
    /// forwarded file, the file's.
    fileprivate func searchRow(of message: OCTMessageAbstract, at storageIndex: Int)
        -> (message: OCTMessageAbstract, storageIndex: Int) {
        guard !message.isInvalidated else {
            return (message, storageIndex)
        }
        if let album = albumLog.album(containing: message) {
            let index = messages.indexOfObject(album.anchor)
            return index >= 0 ? (album.anchor, index) : (message, storageIndex)
        }
        if let file = lineLog.file(ofLine: message) {
            let index = messages.indexOfObject(file)
            return index >= 0 ? (file, index) : (message, storageIndex)
        }
        // KHANDAQ (23.12.2026, 2.4.4): the file of a caption, older or newer than it.
        if let folding = foldingRowStorageIndex(ofRowAt: storageIndex), folding < messages.count {
            return (messages[folding], folding)
        }
        return (message, storageIndex)
    }
}

/// KHANDAQ (inbox #110, 04.12.2026; design/DESIGN.md, Pinned messages): the pins of one chat, in the order they were
/// made (the first is the earliest), and the one the plate over the log shows. Pure: ChatPinStore keeps the list, the
/// screen keeps the shown pin while the chat is open.
struct ChatPins {
    /// A chat keeps up to 100 pins: the 101st takes the place of the pin made earliest.
    static let limit = 100

    private(set) var ids: [String]
    /// The pin the plate shows; nil only when the chat has none.
    private(set) var shownId: String?

    /// The pins of a chat as it opens: the plate shows the latest.
    init(ids: [String] = []) {
        self.ids = ChatPins.normalized(ids)
        shownId = self.ids.last
    }

    var isEmpty: Bool {
        return ids.isEmpty
    }

    /// Where the shown pin stands: N of M, 1 the earliest and M the latest.
    var shownPosition: (number: Int, count: Int)? {
        guard let shownId = shownId, let index = ids.firstIndex(of: shownId) else {
            return nil
        }
        return (index + 1, ids.count)
    }

    /// The title of the plate: "Pinned Message" with one pin, "Pinned Message N of M" with several, the numbers in the
    /// digits of the app's language (UX-1, CNT-10); nil without a pin.
    var title: String? {
        guard let position = shownPosition else {
            return nil
        }
        if position.count == 1 {
            return String(localized: "chat_pinned_banner_title")
        }
        return String(localized: "chat_pinned_banner_title_format", position.number, position.count)
    }

    /// Pin: the message joins the pins after the others and the plate shows it. A message that is pinned already
    /// changes nothing (its menu offers Unpin, not Pin).
    mutating func pin(_ id: String) {
        guard !ids.contains(id) else {
            return
        }
        ids.append(id)
        if ids.count > ChatPins.limit {
            ids.removeFirst(ids.count - ChatPins.limit)
        }
        shownId = id
    }

    /// Unpin in the menu of a message: only its pin goes; the plate keeps the pin it showed, or shows the latest when
    /// that one went.
    mutating func unpin(_ id: String) {
        keep { $0 != id }
    }

    /// The cross of the plate: the pin it shows goes, and the plate shows the one before it (the latest, when it was the
    /// earliest); it goes with the last pin.
    mutating func unpinShown() {
        guard let shownId = shownId, let index = ids.firstIndex(of: shownId) else {
            return
        }
        ids.remove(at: index)
        self.shownId = ids.isEmpty ? nil : ids[index > 0 ? index - 1 : ids.count - 1]
    }

    /// A tap on the plate: returns the pin it showed, whose message the log brings up, and moves on to the pin before it;
    /// after the earliest it shows the latest again.
    mutating func moveOn() -> String? {
        guard let shownId = shownId, let index = ids.firstIndex(of: shownId) else {
            return nil
        }
        self.shownId = ids[index > 0 ? index - 1 : ids.count - 1]
        return shownId
    }

    /// Keeps the pins `isKept` says, as when their messages were deleted, here or by their author: the plate keeps the
    /// pin it showed, or shows the latest when that one went.
    mutating func keep(where isKept: (String) -> Bool) {
        ids = ids.filter(isKept)
        followIds()
    }

    /// The list as the store holds it now: the plate keeps the pin it showed while the list has it, and shows the latest
    /// otherwise (and when the chat has just opened).
    mutating func reload(_ stored: [String]) {
        ids = ChatPins.normalized(stored)
        followIds()
    }

    private mutating func followIds() {
        if let shownId = shownId, ids.contains(shownId) {
            return
        }
        shownId = ids.last
    }

    /// Each message once, where it was pinned first, and only the latest `limit`.
    private static func normalized(_ ids: [String]) -> [String] {
        var seen = Set<String>()
        let once = ids.filter { seen.insert($0).inserted }
        return once.count > limit ? Array(once.suffix(limit)) : once
    }
}

/// KHANDAQ (#G5; inbox #110, 04.12.2026): the pins of each chat, on this device only (UserDefaults): nobody else learns
/// of a pin. The list of a chat is kept in the order the pins were made. Every version before #110 kept one pin per chat
/// under `khandaq_pinned_msg_<chat id>`, and an earlier version reads it after a downgrade, so the latest pin is kept
/// there as well, and the key goes when no pin is left; a pin found there that the list does not hold (made by an
/// earlier version) joins the list as the latest.
enum ChatPinStore {
    private static func listKey(_ chatId: String) -> String { "khandaq_pinned_msgs_\(chatId)" }
    private static func latestKey(_ chatId: String) -> String { "khandaq_pinned_msg_\(chatId)" }

    /// The pins of the chat, the earliest first.
    static func pins(forChat chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) -> [String] {
        var ids = defaults.stringArray(forKey: listKey(chatId)) ?? []
        if let latest = defaults.string(forKey: latestKey(chatId)), !ids.contains(latest) {
            ids.append(latest)
        }
        return ChatPins(ids: ids).ids
    }

    /// Keeps `ids` as the pins of the chat, and the latest of them where an earlier version looks for its one pin.
    static func save(_ ids: [String], forChat chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) {
        let ids = ChatPins(ids: ids).ids
        guard let latest = ids.last else {
            defaults.removeObject(forKey: listKey(chatId))
            defaults.removeObject(forKey: latestKey(chatId))
            return
        }
        defaults.set(ids, forKey: listKey(chatId))
        defaults.set(latest, forKey: latestKey(chatId))
    }

    /// Whether this message is pinned in its chat: its menu then offers "Unpin" instead of "Pin".
    static func isPinned(messageId: String?, inChat chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) -> Bool {
        guard let messageId = messageId else {
            return false
        }
        return pins(forChat: chatId, in: defaults).contains(messageId)
    }

    /// Every pin of the chat goes, as when the chat itself went.
    static func clearPins(forChat chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) {
        save([], forChat: chatId, in: defaults)
    }

    /// The messages of `ids` that `messages` holds, by their ID: one query, however long the log is.
    static func messages(withIds ids: [String], in messages: Results<OCTMessageAbstract>) -> [String: OCTMessageAbstract] {
        guard !ids.isEmpty else {
            return [:]
        }
        var found: [String: OCTMessageAbstract] = [:]
        for message in messages.objects(with: NSPredicate(format: "uniqueIdentifier IN %@", ids)).allObjects() {
            if let id = message.uniqueIdentifier {
                found[id] = message
            }
        }
        return found
    }
}

extension ChatPins {
    /// Reads the pins of `chatId` from the store again, applies `change` and keeps the result there.
    mutating func change(inChat chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current, _ body: (inout ChatPins) -> Void) {
        reload(ChatPinStore.pins(forChat: chatId, in: defaults))
        body(&self)
        ChatPinStore.save(ids, forChat: chatId, in: defaults)
    }

    /// Reads the pins of `chatId` from the store again, less those whose message `messages` no longer holds: a message
    /// deleted here or by its author takes its pin with it, in the store as well. Returns the message the plate shows,
    /// nil when there is none.
    mutating func refresh(inChat chatId: String, messages: Results<OCTMessageAbstract>,
                          in defaults: ProfileKeyValues = SpaceDefaults.current) -> OCTMessageAbstract? {
        reload(ChatPinStore.pins(forChat: chatId, in: defaults))
        guard !ids.isEmpty else {
            return nil
        }
        let found = ChatPinStore.messages(withIds: ids, in: messages)
        let stored = ids
        keep { found[$0] != nil }
        if ids != stored {
            ChatPinStore.save(ids, forChat: chatId, in: defaults)
        }
        return shownId.flatMap { found[$0] }
    }
}

// MARK: - Calls (redesign stage 3, E9)

private extension ChatPrivateController {
    /// A call to someone online starts at once. For someone offline the button says the call will not
    /// get through and offers to wait for them: their phone gets a signal without text (KHANDAQ #152),
    /// and the call starts by itself once they are online.
    func requestCall(video: Bool) {
        guard let friend = friend, !friend.isInvalidated else {
            log("Call_ERROR:no friend?")
            return
        }
        if friend.isConnected {
            stopCallWaiting(dismiss: true)
            delegate?.chatPrivateControllerCallToChat(self, enableVideo: video)
            return
        }
        let name = AirTranscript.shortName(personName(friend))
        let hasPush = submanagerChats?.canWake(friend) ?? false
        let alert = UIAlertController(title: AirCallText.offlineTitle(name: name),
                                      message: AirCallText.offlineDetail(hasPush: hasPush),
                                      preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: String(localized: "air_call_wait_action"), style: .default) { [weak self] _ in
            self?.startCallWaiting(video: video)
        })
        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        present(alert, animated: true, completion: nil)
    }

    func startCallWaiting(video: Bool) {
        guard callWaiting == nil, let friend = friend, !friend.isInvalidated else {
            return
        }
        let hasPush = submanagerChats?.canWake(friend) ?? false
        // KHANDAQ (redesign v2, C07): the person's tile on the waiting screen, their photo or their initials in their tone.
        let waiting = AirCallWaitingController(name: personName(friend),
                                               shortName: AirTranscript.shortName(personName(friend)),
                                               hasPush: hasPush,
                                               person: AirCallPerson(name: personName(friend), friend: friend))
        waiting.onCancel = { [weak self] in
            self?.stopCallWaiting(dismiss: true)
        }
        callWaiting = waiting
        callWaitingVideo = video
        present(waiting, animated: true, completion: nil)

        // KHANDAQ (NOT-03, CALL-02; docs/WAKE.md W1, W4, W6): their phone is woken by the slots of the contract while the
        // wait goes on, a silent wake (never a visible "calling you" text); it ends with the wait. It went 9 times 21 s
        // apart and on after the wait ended.
        submanagerChats?.startWakingForCall(in: chat)
        // The friend notification calls checkCallWaiting too; the timer is the safety net it was before.
        callWaitingTimer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            self?.checkCallWaiting()
        }
    }

    /// The person came online while we wait: the waiting screen goes, then the call starts.
    func checkCallWaiting() {
        guard let waiting = callWaiting else {
            return
        }
        guard let friend = friend, !friend.isInvalidated else {
            stopCallWaiting(dismiss: true)
            return
        }
        guard friend.isConnected else {
            return
        }
        let video = callWaitingVideo
        stopCallWaiting(dismiss: false)
        waiting.dismiss(animated: true) { [weak self] in
            guard let self = self else {
                return
            }
            self.delegate?.chatPrivateControllerCallToChat(self, enableVideo: video)
        }
    }

    func stopCallWaiting(dismiss: Bool) {
        if callWaiting != nil {
            submanagerChats?.stopWakingForCall(in: chat)
        }
        callWaitingTimer?.invalidate()
        callWaitingTimer = nil
        if dismiss {
            callWaiting?.dismiss(animated: true, completion: nil)
        }
        callWaiting = nil
    }
}

// MARK: - KHANDAQ (inbox #123): where the chat opens again

extension ChatPrivateController {
    /// The down button hides while the log shows something else than the chat: Select, a search that filters it. The
    /// files alone are a screen of their own here (Attachments), not a state of the log.
    fileprivate var downButtonHidden: Bool {
        return tableView?.isEditing == true || !messageSearchQuery.isEmpty
    }

    /// The row of the log as ResumePlaceTable reads it, its time that of the log's order.
    fileprivate func resumeEntry(atRow row: Int) -> ResumePlaceTable.Entry? {
        guard let entry = messageEntryIfPresent(atDisplayIndex: row), !entry.message.isInvalidated else {
            return nil
        }
        return ResumePlaceTable.Entry(id: entry.message.uniqueIdentifier, time: entry.message.sortTimestamp,
                                      service: false)
    }

    /// The reading place of the log as it stands now (section 2); the end while it shows something else than the chat.
    func readingPlace() -> ResumePlace.Place {
        guard managersAreThere, !chat.isInvalidated, let tableView = tableView, messageSearchQuery.isEmpty else {
            return .end
        }
        return ResumePlaceTable.place(of: tableView) { [weak self] in self?.resumeEntry(atRow: $0) }
    }

    /// The place the chat is left at (section 3): written while the log shows the chat, the end forgets it. Not while
    /// a search filters the log; Select ends and the place of the log under it is written. Once the managers or the
    /// chat went, nothing.
    func keepReadingPlace() {
        guard managersAreThere, !chat.isInvalidated, tableView != nil, messageSearchQuery.isEmpty else {
            return
        }
        ResumePlaceStore.save(readingPlace(), forChat: chat.uniqueIdentifier)
    }

    /// Opened with nothing unread and no message to go to (a search hit, a mention, a reaction, a quote of another
    /// chat: GlobalSearchScrollTarget), the log stands where the chat was left (sections 4 and 5), as a placement:
    /// before the screen shows, then once more as it has shown (`settling`), where the layout moved it since.
    fileprivate func restoreReadingPlaceIfDue(settling: Bool) {
        guard let kept = resumePlacePending else {
            return
        }
        if settling {
            resumePlacePending = nil
        }
        guard managersAreThere, !chat.isInvalidated, tableView != nil else {
            resumePlacePending = nil
            return
        }
        if GlobalSearchScrollTarget.pending?.chatId == chat.uniqueIdentifier || unreadBand.jumpIndex != nil {
            resumePlacePending = nil
            return
        }
        if settling, let target = target(of: kept) {
            let now = readingPlace()
            if now.anchor != target.message.uniqueIdentifier || abs(now.offset - target.offset) >= 1 {
                restoreReadingPlace(kept)
            }
            for delay in [0.3, 0.8] {
                DispatchQueue.main.asyncAfter(deadline: .now() + delay) { [weak self] in
                    self?.holdReadingPlace()
                }
            }
            return
        }
        restoreReadingPlace(kept)
    }

    /// The place put back, set again where the layout moved the log since, until the person moves it.
    fileprivate func holdReadingPlace() {
        guard let held = resumeHeld, managersAreThere, !chat.isInvalidated, let tableView = tableView,
              view.window != nil, !tableView.isTracking, !tableView.isDragging, !tableView.isDecelerating else {
            return
        }
        let now = readingPlace()
        if now.anchor == held.anchor && abs(now.offset - held.offset) < 1 {
            return
        }
        restoreReadingPlace(held)
    }

    /// Where `kept` opens now (section 5): its message, or the newest one not later than it in the log's order, at
    /// the offset kept; nil at the end.
    private func target(of kept: ResumePlace.Place) -> (message: OCTMessageAbstract, offset: Double)? {
        guard !kept.atEnd, let anchor = kept.anchor else {
            return nil
        }
        let messages = self.messages
        var found = messages.objects(with: NSPredicate(format: "uniqueIdentifier == %@", anchor)).object(at: 0)
        if found == nil {
            found = messages.objects(with: NSPredicate(format: "sortTimestamp <= %lf", kept.time)).object(at: 0)
        }
        let held = found.map { [ResumePlace.Held(id: $0.uniqueIdentifier, time: $0.sortTimestamp)] } ?? []
        let open = ResumePlace.openAt(row: ResumePlace.RowFacts(unread: 0, mentionTarget: nil, reactionTarget: nil),
                                      kept: kept, messages: held, cleared: false)
        guard open.at == .place, let message = found, message.uniqueIdentifier == open.message else {
            return nil
        }
        return (message, open.offset)
    }

    /// Puts the log at `kept` with no motion, the window of the log reaching it as a jump to a quote does; a place
    /// nothing of which is left forgets it. False at the end.
    @discardableResult
    func restoreReadingPlace(_ kept: ResumePlace.Place) -> Bool {
        guard let tableView = tableView else {
            return false
        }
        guard let target = target(of: kept) else {
            ResumePlaceStore.save(.end, forChat: chat.uniqueIdentifier)
            return false
        }
        let storageIndex = messages.indexOfObject(target.message)
        guard storageIndex >= 0 else {
            return false
        }
        view.layoutIfNeeded()
        // The anchor and 60 more, two screens and some above it: a placement near the top of what is loaded would
        // load more as it moves, and the rows read again under it move it.
        loadHistory(through: storageIndex + 30)
        tableView.layoutIfNeeded()
        // A caption folded into its picture, or an album's item, is drawn by the row of its bubble.
        guard let row = replyTargetRow(forStorageIndex: storageIndex) else {
            return false
        }
        ResumePlaceTable.put(row: row, offset: target.offset, in: tableView)
        resumeHeld = ResumePlace.Place.at(target.message.uniqueIdentifier, offset: target.offset,
                                          time: target.message.sortTimestamp)
        toggleNewMessageView(show: !isNewestRowShown)
        return true
    }

    /// The messages of others among `insertions` that come as the newest (the run of them from index 0), while the end
    /// is not in view: new below until they are seen. A message that comes older than the newest is no news below.
    fileprivate func noteNewBelow(insertions: [Int]) {
        let inserted = Set(insertions)
        var index = 0
        while inserted.contains(index), let message = messages.object(at: index) {
            if !message.isOutgoing(), let id = message.uniqueIdentifier {
                newBelow.insert(id)
            }
            index += 1
        }
    }

    /// The new messages below now at least half in view are no more; at the end, none is.
    fileprivate func seeNewBelow() {
        guard !newBelow.isEmpty, let tableView = tableView else {
            return
        }
        if isNewestRowShown {
            newBelow.removeAll()
            return
        }
        let view = ResumePlaceTable.visibleRect(of: tableView)
        for path in tableView.indexPathsForVisibleRows ?? [] {
            guard let entry = messageEntryIfPresent(atDisplayIndex: path.row) else {
                continue
            }
            // KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): the row of a forwarded file shows its line, which
            // has none of its own: seen with it. KHANDAQ (16.12.2026, DESIGN-media-albums.md 5.5): so are the items
            // and the caption of the album a row draws.
            let line = lineLog.line(of: entry.message)?.uniqueIdentifier
            let album = albumLog.rowIds(shownWith: entry.message)
            let shown = [entry.message.uniqueIdentifier, line].compactMap { $0 } + album
            guard shown.contains(where: { newBelow.contains($0) }),
                  let rect = ResumePlaceTable.messageRect(ofRow: path.row, in: tableView) else {
                continue
            }
            if ResumePlace.isSeen(rowTop: Double(rect.minY), rowBottom: Double(rect.maxY), viewTop: Double(view.minY),
                                  viewBottom: Double(view.maxY)) {
                shown.forEach { newBelow.remove($0) }
            }
        }
    }

    /// The count over the down button and what it says (section 6); none on the way back to a reply. KHANDAQ
    /// (16.12.2026, docs/DESIGN-forward-multi.md 5.1): a forwarded file with its line counts once, and so does an album
    /// with its caption (DESIGN-media-albums.md 5.5).
    fileprivate func showNewBelow() {
        let count = replyReturns.isEmpty && !downButtonHidden
            ? lineLog.countedWithTheirFiles(albumLog.onePerAlbum(newBelow)) : 0
        newBelowBadge?.setCount(count, animated: false)
        guard replyReturns.isEmpty, let button = newMessagesView else {
            return
        }
        button.accessibilityLabel = count > 0
            ? String(localized: "air_chat_jump_latest_new", AirCountBadge.countText(count))
            : String(localized: "air_chat_jump_latest")
    }

    /// Select begins or ends, a search opens or closes: the down button follows.
    func downButtonStateChanged() {
        guard isViewLoaded, tableView != nil, newMessagesView != nil else {
            return
        }
        toggleNewMessageView(show: !isNewestRowShown)
    }
}

/// KHANDAQ (23.12.2026): a chat's screen is pushed once while a change of its stack runs its course
/// (StackScreenSubject).
extension ChatPrivateController: StackScreenSubject {
    var stackSubject: String? {
        return chat.isInvalidated ? nil : "chat:" + chat.uniqueIdentifier
    }
}
