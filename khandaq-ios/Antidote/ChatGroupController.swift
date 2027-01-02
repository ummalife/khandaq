// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit
import MobileCoreServices
import QuickLook
import ImageIO
import AVFoundation

private struct Constants {
    static let MessagesPortionSize = 50
    static let MaxInlineImageSide: CGFloat = LoadingImageView.Constants.ImageButtonSize * UIScreen.main.scale
}

protocol ChatGroupControllerDelegate: class {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController)
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController)
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController)
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend)
    /// KHANDAQ (GRP-16 stage 3, rule 51): `place` of the group opens in place of the screen, at the message waiting to
    /// be gone to; false when nothing opened it.
    func chatGroupController(_ controller: ChatGroupController, opens place: ForumTopicPlace) -> Bool
    /// KHANDAQ (GRP-16 stage 3, decision 2): Show as messages was turned off on the feed: the list of the group's topics
    /// takes its place; false when nothing did.
    func chatGroupControllerShowsTopics(_ controller: ChatGroupController) -> Bool
}

extension ChatGroupControllerDelegate {
    func chatGroupController(_ controller: ChatGroupController, opens place: ForumTopicPlace) -> Bool {
        return false
    }

    func chatGroupControllerShowsTopics(_ controller: ChatGroupController) -> Bool {
        return false
    }
}

class ChatGroupController: PortraitChatController {
    let chat: OCTChat
    /// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 44 to 47): the place of the group the screen shows: the
    /// whole group as before (.group), General, a topic, or the feed of a group with topics (Show as messages).
    let place: ForumTopicPlace
    /// KHANDAQ (task 24, D1): the tail objcTox kept for a file id as its BEGIN came. A test gives its own: the test
    /// bundle links a copy of objcTox of its own, whose store this app's code does not read.
    var beginTailOf: (String?) -> OCTBeginTail? = { OCTBeginTail.theirs(fileId: $0) }

    fileprivate weak var delegate: ChatGroupControllerDelegate?
    let theme: Theme
    /// KHANDAQ (#192): Telegram-style floating reaction bar shown above a group message on long-press.
    let reactionPopup = ChatReactionPopup()
    /// KHANDAQ (01.12.2026): where Copy Link of the menu puts the link; a test gives a pasteboard of its own.
    var menuPasteboard = AppPasteboard.current
    weak var submanagerGroups: OCTSubmanagerGroups!
    weak var submanagerObjects: OCTSubmanagerObjects!
    fileprivate weak var submanagerFriends: OCTSubmanagerFriends!
    weak var submanagerUser: OCTSubmanagerUser!
    weak var submanagerChats: OCTSubmanagerChats!

    var messages: Results<OCTMessageAbstract>
    /// KHANDAQ (TF 143033): where the rows' messages are found again by id (drawnEntry(of:), pickedEntries()).
    override var logMessages: Results<OCTMessageAbstract>? {
        return messages
    }
    /// KHANDAQ (media albums): the albums of the feed (refreshAlbumLog), the check of the moment one turns quiet, and the
    /// rows of albums the feed had when last read (nil before the first reading).
    var albumLog = MediaAlbumLog.empty
    /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the lines of the forwarded files of the feed.
    var lineLog = ForwardLineLog.empty
    var albumQuietTimer: Timer?
    var albumRowsSeen: Set<String>?
    /// KHANDAQ (task 48 A): whether the changes of the feed heard since its albums and lines were last read may have
    /// changed them (refreshAlbumLogIfChanged), and how many times they were read (refreshAlbumLog).
    var albumGate = AlbumLogGate()
    var albumReadings = 0
    /// KHANDAQ (inbox #10, 27.11): a reply to a message deleted here says so.
    lazy var deletedReplyTargets = ChatDeletedReplyTargets(chat: chat, submanagerChats: submanagerChats)
    fileprivate var messagesToken: RLMNotificationToken?
    /// KHANDAQ (inbox #118): the changes of the log that come within a frame go on the screen together, at the next
    /// frame (applyLogChanges). A burst of members joining, each its own write and its own notification, reloaded the
    /// log and moved it as many times, and the screen jumped.
    fileprivate var logFrame: CADisplayLink?
    fileprivate var logChangesTookADeletion = false
    /// How many times the log was put on the screen (applyLogChanges): once a frame at most.
    private(set) var logApplications = 0
    /// How many times the log was read again as its changes went on the screen (applyLogChanges).
    private(set) var logReadings = 0
    /// The count of the log (logRows) when the table last read its rows: the first list of the log, when it is the one
    /// the table read as the screen loaded, is not read again (handleMessagesChange), as in a person's chat.
    fileprivate var logReadMessageCount: Int?
    /// KHANDAQ (task 48 D1): the rows that came at the top of the log since it last went on the screen, counted as
    /// their changes are heard: the frame reads them once (applyLogChanges). Each text that came into a group read the
    /// whole query of its log again as it was heard, and the frame read it once more to put it on the screen.
    fileprivate var topArrivals = LogTopArrivals()
    /// KHANDAQ (task 48 D1): the newest row of the table that stands for itself (isFoldedRow), as the table last read
    /// its rows or the log last went on the screen: whether the end of the log is in view is told from the table's
    /// rows, the log not read (isNewestRowShown).
    fileprivate var newestStandingRow = 0
    /// KHANDAQ (task 48 D1): how many changes of the log read it as they were heard (handleMessagesChange), and how
    /// many messages were noted as coming in while the end of the log was in view (arrivals).
    private(set) var changeReadings = 0
    private(set) var arrivalsNoted = 0
    /// KHANDAQ (task 48): the log as the screen holds it: as the notification of the last change heard gave it, read in
    /// that notification (Results.addNotificationBlock(heard:)). The table's rows are read from it, and so is what
    /// came. Read a turn of the loop later, a log that a write on this thread had moved on ran its whole query again on
    /// this thread, at each message that came; the write's own notification tells of what it moved.
    private(set) var logRows = GroupLogRows.none
    /// KHANDAQ (task 48): how many times the screen read its log as it is now, its query run if a write had moved it on
    /// (readLogAsItIsNow).
    private(set) var logQueries = 0
    /// The log was put on its newest message, the gap under it shown, once its table had a size.
    fileprivate var logOpenedAtItsNewest = false
    // KHANDAQ (#119): id of the newest own-outgoing message we already auto-scrolled to (so status-only
    // updates don't re-scroll the list).
    fileprivate var lastAutoScrolledOutgoingId: String?
    /// The messages that rise into the log as their rows appear.
    let arrivals = AirArrivals()
    /// KHANDAQ (ideas 1): the "Unread messages" band and the jump to it on open, as in the conversation with
    /// one person (AirUnreadBand); taken in viewDidLoad, before viewWillAppear marks the group read. Read where the
    /// transcript decides which entry closes a run (configureGroupEntry).
    fileprivate(set) var unreadBand = AirUnreadBand.none
    /// KHANDAQ (02.12.2026, inbox #104): the band again once the group was off the screen and is back.
    lazy var absenceMark = AirAbsenceMark(host: self)
    /// KHANDAQ (APP-13 i14): what VoiceOver is told of a member's message that comes while the group is in front
    /// (sayWhatCame).
    fileprivate lazy var speech = AirChatSpeech { [weak self] in
        return self?.speechInFront ?? false
    }
    /// KHANDAQ (02.12.2026, inbox #104): the group is on screen, from viewDidAppear to viewWillDisappear.
    fileprivate var isConversationOnScreen = false
    /// KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): the videos of members asked for before their bytes; a screen reader
    /// hears when one is all here, while its bubble is on the screen. None opens by itself.
    fileprivate let videosAskedFor = TheirVideosAskedFor()
    /// KHANDAQ (task 48): the heights the log guesses for its rows, as they were shown or as their words take them.
    fileprivate let rowHeights = AirRowHeights(tiles: true)
    var visibleMessages: Int {
        didSet {
            // KHANDAQ (task 48): more of the log is loaded than its rows held: they are read again, as it is now.
            if visibleMessages > oldValue {
                readLogAsItIsNow()
            }
        }
    }
    fileprivate var showsSystemMessages: Bool
    /// KHANDAQ (GRP-09): the members whose rows the log leaves out now (AirHiddenMembers).
    fileprivate var hiddenKeys: [String]

    fileprivate let timeFormatter: DateFormatter
    fileprivate var inputViewManager: ChatGroupInputViewManager?

    // KHANDAQ (#99): locale-aware "Today"/"Yesterday"/full-date for the day separators, and since inbox #178 for the
    // floating day (dayWords).
    fileprivate lazy var daySeparatorFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = AppLanguage.locale
        formatter.dateStyle = .medium
        formatter.timeStyle = .none
        formatter.doesRelativeDateFormatting = true
        return formatter
    }()

    var editMessagesToolbar: ChatSelectBar!
    var messageSearchQuery = "" {
        didSet {
            // KHANDAQ (inbox #123): a search that filters the log hides the down button, and gives it back.
            if messageSearchQuery.isEmpty != oldValue.isEmpty {
                downButtonStateChanged()
            }
        }
    }
    var messageSearchController: UISearchController?
    /// KHANDAQ (inbox #53, 29.11.2026): the steps through the matches, in the place of the field while the search is open.
    let searchStepper = ChatSearchStepper()

    var tableView: UITableView!
    /// KHANDAQ (MSG-45, task 52): the double tap that puts the double-tap reaction on a message (QuickReactionTaps).
    var quickReactionTaps: QuickReactionTaps?
    var chatInputView: ChatInputView!
    // KHANDAQ (#93-task): floating "jump to latest" button, shown when scrolled up.
    fileprivate var scrollDownButton: AirJumpButton!
    /// KHANDAQ (task 19 B): the jump buttons of the marks of the chat list, and what is seen of them.
    var badgeJumps: ChatBadgeJumps?
    /// KHANDAQ (29.11.2026, the way back from a quote, as in Telegram): the replies whose quote was tapped; the button
    /// down takes the feed back to them first, and is named so (scrollDownButtonGoesBack).
    let replyReturns = ReplyReturnStack()
    fileprivate var scrollDownButtonGoesBack = false
    /// KHANDAQ (inbox #123): opened now, the group goes back where it was left once nothing else leads it (one shot,
    /// ResumePlaceTable); nil once done.
    fileprivate var resumePlacePending: ResumePlace.Place? = nil
    /// KHANDAQ (inbox #123): the place put back, held a moment against the layout that follows it (the rows measured
    /// after a load move the log under them, as settleOnNewestRow says of the end); nil once the person moves the log.
    fileprivate var resumeHeld: ResumePlace.Place? = nil
    /// KHANDAQ (inbox #123): the messages of others that came below while the end was not in view, by id.
    fileprivate(set) var newBelow = Set<String>()
    /// KHANDAQ (inbox #123): their count over the down button.
    fileprivate var newBelowBadge: AirCountBadge?
    /// KHANDAQ (inbox #178, design/DESIGN.md "The floating day"): the day of the topmost message over the top of the log
    /// while the person moves it, as in a conversation with one person.
    let floatingDay = AirFloatingDay()
    fileprivate var tableViewToChatInputConstraint: Constraint!
    /// The log down to the steps of an open search, instead of the field or the bar of a group you may only read.
    fileprivate var tableViewToSearchStepsConstraint: Constraint!
    fileprivate let imageCache = NSCache<AnyObject, AnyObject>()
    // KHANDAQ (#15): cached pixel dimensions (cheap header read) so the preview bubble is sized to the
    // media's aspect ratio synchronously at display time — avoids a height "jump" when the heavy
    // preview finishes loading async.
    fileprivate let mediaPixelSizeCache = NSCache<NSString, NSValue>()
    fileprivate var connectionStatusObserver: NSObjectProtocol?
    fileprivate var voicePlayerObserver: NSObjectProtocol?
    /// KHANDAQ (task 29, docs/PLAY-NEXT.md): voice notes and circles of this log play one after another.
    fileprivate var playNext: PlayNextChain?
    /// KHANDAQ (audit#2 finding 1): fires when a signature proves a row that is already on screen.
    fileprivate var signedHistoryVerdictObserver: NSObjectProtocol?
    let ngcVideoOverlay = GroupNgcVideoOverlayView()
    /// KHANDAQ (redesign v2, C07; W6): the group's live video as the kit's group call, presented over the chat.
    fileprivate lazy var groupCall = AirGroupCallController(panel: ngcVideoOverlay)
    // KHANDAQ (task 10, power P3): stops while the app is in the background.
    fileprivate var incomingVideoPollTimer: ForegroundTimer?
    fileprivate var incomingVideoActivityObserver: NSObjectProtocol?
    let replyController = ChatReplyController()
    /// KHANDAQ (28.11.2026): a message of yours edited in the field (viewDidLoad).
    var messageEditor: ChatMessageEditor!
    /// KHANDAQ (0.2.65): the flick toward the end edge that leaves the conversation from anywhere on it.
    fileprivate var flickBack: ChatFlickBack?

    // KHANDAQ (redesign stage 3, E13): the header with the group's name and its counts under it (task 19A), the pinned
    // strip, and the bar that takes the field's place when you may only read.
    var groupTitleView: ChatPrivateTitleView!
    /// KHANDAQ (0.2.57): over the pinned strip, the band of no network (AirNetworkNotice).
    var networkBand: AirNetworkBandView!
    var pinnedStrip: AirPinnedStripView!
    /// KHANDAQ (inbox #110): the pins of the group and the one the strip shows, the latest when the group opens.
    var pins = ChatPins()
    var groupTopStack: UIStackView!
    /// KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 1): the card of Khandaq Community, under the pinned strip.
    var communityCard: AirCommunityCardView!
    /// Where the card's Got it is kept: the profile's own store; a test gives its own.
    var communityHintMarks: CommunityHintMarks = AirLocalStore.shared
    var readOnlyBar: AirGroupReadOnlyBar!
    fileprivate var tableToReadOnlyConstraint: Constraint!
    var groupSearchItem: UIBarButtonItem?
    var groupVideoItem: UIBarButtonItem?
    var groupAudioItem: UIBarButtonItem?
    /// KHANDAQ (redesign v2, the kit's group header): "⋯" next to the live video, with Search and the live audio.
    var groupMoreItem: UIBarButtonItem?
    /// KHANDAQ (task 56, APP-15 level 2b): the tints of the live media in the header, made once with the screen: ours
    /// on `bar-live`, a member's video coming in `bar-ink` (a state with no role of its own on a bar,
    /// design/DESIGN.md), the rest the bar's tint; the theme's live, transit and ink-2 without bars. The 2 second poll
    /// compares them, and colours made again for each poll would never be the same objects.
    private lazy var liveMediaTints = (live: KQColor.bar(.barLive, or: KQColor.live),
                                       incoming: KQColor.bar(.barInk, or: KQColor.transit),
                                       rest: ThemeChrome.barTint)
    /// What the header, the band and the field were last drawn from.
    var groupMembers: [AirGroupMember] = []
    /// KHANDAQ (GRP-11): the keys of the test clients among `groupMembers`, upper case: not in the list of @mentions.
    var groupTestClientKeys: Set<String> = []
    /// KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 17): the group's member list is hidden from us, as read with
    /// `groupMembers`.
    var groupMemberListHidden = false
    /// KHANDAQ (task 48, 24.12.2026): your name in this group as it was read with `groupMembers` (selfGroupName), or as
    /// you renamed yourself since: what a row tells a mention of you by name with. A row reads no name of toxcore while
    /// it is drawn.
    var groupSelfNameRead: String?
    /// KHANDAQ (GRP-08, docs/DESIGN-group-mentions-hidden.md section 1): the keys you had in this group before a
    /// rejoin, read with `groupMembers`: a row tells a mention of you by them too, and reads nothing while it is drawn.
    var groupEarlierSelfKeys: [String] = []
    /// KHANDAQ (GRP-31, rule 21): the authors of the group's log as "@" last read them, and when (groupLogAuthorKeys).
    var groupLogAuthors: (readAt: TimeInterval, keys: Set<String>)?
    /// KHANDAQ (names, docs/NAMES.md §9): who a quote here can name, by the names the members list gives them.
    /// KHANDAQ (02.12.2026, inbox #115): every member by their key, "" for one known by the label of the key alone.
    var replyAuthorNames: ReplyAuthorNames {
        return ReplyAuthorNames(people: groupMembers.map { (key: $0.publicKey, name: $0.cleanName == "" ? "" : $0.name, alias: "") },
                                role: .member)
    }
    /// KHANDAQ (inbox #81): the photos of the members known as contacts, read with the members (refreshGroupAir).
    let groupMemberPhotos = AirMemberPhotos()
    /// KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): the group's photo, for the tile of the header (refreshGroupAir).
    let groupPhotoWatch = AirGroupPhotoWatch()
    var groupComposeRight: AirGroupComposeRight = .write {
        didSet {
            // KHANDAQ (MSG-45, task 52): our role read again, the double tap reads whether ours can go again too.
            quickReactionRightOfTheTurn = nil
        }
    }
    /// KHANDAQ (MSG-45, task 52): mayReactInGroup as the double tap read it in this turn of the main loop; nil before it
    /// reads it (quickReactionRight).
    var quickReactionRightOfTheTurn: Bool?
    var groupAirObservers: [NSObjectProtocol] = []
    /// KHANDAQ (MED-14): the entry of a video of ours being made smaller, and the note of the connection, at the end of
    /// the log (ChatLogEnd).
    let preparationEntry = VideoPreparationEntryView()
    var connectionNote: UIView?
    private var logEndParts: [ObjectIdentifier] = []
    /// The mark each of our messages showed when last drawn, so a change cross-fades.
    var groupStatusMemory: [String: AirEntryStatus] = [:]
    /// KHANDAQ (26.11.2026): the members "@" offers above the field (AirMentionPicker.swift).
    let mentionPicker = AirMentionPickerView()
    /// KHANDAQ (0.2.58): the actions on the member whose name over an entry was tapped (openAuthor): the
    /// sheet of the member's row in the dossier, its toasts above the field.
    lazy var authorSheet: AirGroupMemberSheet = {
        let sheet = AirGroupMemberSheet(host: self,
                                        theme: theme,
                                        chat: chat,
                                        submanagerGroups: submanagerGroups,
                                        submanagerObjects: submanagerObjects,
                                        submanagerFriends: submanagerFriends)
        sheet.onOpenFriend = { [weak self] friend in
            guard let self = self else {
                return
            }
            self.delegate?.chatGroupController(self, didRequestOpenFriend: friend)
        }
        sheet.onMembersChanged = { [weak self] in
            self?.refreshGroupAir(animated: true)
        }
        sheet.toastAnchor = { [weak self] in
            self?.groupToastAnchor
        }
        return sheet
    }()

    init(theme: Theme,
         chat: OCTChat,
         submanagerGroups: OCTSubmanagerGroups,
         submanagerObjects: OCTSubmanagerObjects,
         submanagerFriends: OCTSubmanagerFriends,
         submanagerChats: OCTSubmanagerChats,
         submanagerUser: OCTSubmanagerUser,
         delegate: ChatGroupControllerDelegate,
         place: ForumTopicPlace = .group) {

        self.theme = theme
        self.chat = chat
        self.place = place
        self.submanagerGroups = submanagerGroups
        self.submanagerObjects = submanagerObjects
        self.submanagerFriends = submanagerFriends
        self.submanagerChats = submanagerChats
        self.submanagerUser = submanagerUser
        self.delegate = delegate

        self.showsSystemMessages = UserDefaultsManager().groupShowSystemMessages
        self.hiddenKeys = AirHiddenMembers.keys()
        self.messages = Self.makeMessagesResults(for: chat, submanagerObjects: submanagerObjects, showSystemMessages: self.showsSystemMessages,
                                                 hiddenKeys: self.hiddenKeys, place: place)
        self.visibleMessages = Constants.MessagesPortionSize
        self.timeFormatter = DateFormatter(type: .time)

        super.init()

        readLogAsItIsNow()
        edgesForExtendedLayout = UIRectEdge()
        hidesBottomBarWhenPushed = true
        // KHANDAQ (#46): prefer the owner-changeable TOPIC (NGC group name is immutable; a "rename"
        // updates the topic), falling back to the immutable name; Khandaq Community by its own name.
        title = ChatListContent.groupTitle(for: chat)
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        messagesToken?.invalidate()
        logFrame?.invalidate()
        // KHANDAQ (leak): stop the 2s incoming-video poll on teardown; without this a mid-poll dealloc
        // left a repeating timer firing into a nil weak self on the main run loop.
        incomingVideoPollTimer?.invalidate()
        if let observer = incomingVideoActivityObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        if let observer = connectionStatusObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        if let observer = voicePlayerObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        if let observer = signedHistoryVerdictObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        groupAirObservers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    override func loadView() {
        loadViewWithBackgroundColor(KQColor.surface)

        tableView = UITableView()
        tableView.estimatedRowHeight = AirBubbleMetrics.estimatedRowHeight
        // KHANDAQ (owner, 01.12.2026, bubbles): the ground of the log, as in the conversation with one person
        // (`chat-ground`, task 16), drawn by the wallpaper under it (task 16, stage 3).
        tableView.separatorStyle = .none
        // KHANDAQ (#37): Telegram-style — drag the message list toward the keyboard to dismiss it
        // (works on the y-flipped table; the interactive dismiss tracks the finger in window coords).
        tableView.keyboardDismissMode = .interactive
        tableView.delegate = self
        tableView.dataSource = self
        // KHANDAQ (#15): show newest messages at the BOTTOM (standard messenger order). Messages are
        // sorted newest-first; flip the table vertically (like ChatPrivateController) so row 0 sits at
        // the bottom and new messages grow upward from there. Cells are flipped back in willDisplay.
        tableView.transform = CGAffineTransform(a: 1, b: 0, c: 0, d: -1, tx: 0, ty: 0)
        // KHANDAQ (#37): y-flipped table → contentInset.top renders at the VISUAL bottom; a small gap
        // so the newest message clears the input bar (parity with the 1:1 controller).
        tableView.contentInset.top = 6.0
        tableView.scrollIndicatorInsets.top = 6.0
        tableView.register(AirEntryTextCell.self, forCellReuseIdentifier: AirEntryTextCell.staticReuseIdentifier)
        tableView.register(ChatIncomingFileCell.self, forCellReuseIdentifier: ChatIncomingFileCell.staticReuseIdentifier)
        tableView.register(ChatOutgoingFileCell.self, forCellReuseIdentifier: ChatOutgoingFileCell.staticReuseIdentifier)
        tableView.register(ChatAlbumCell.self, forCellReuseIdentifier: ChatAlbumCell.staticReuseIdentifier)
        tableView.register(ChatCircleCell.self, forCellReuseIdentifier: ChatCircleCell.staticReuseIdentifier)
        tableView.register(AirSystemLineCell.self, forCellReuseIdentifier: AirSystemLineCell.reuseIdentifier)
        view.addSubview(tableView)
        // KHANDAQ (task 16, stage 3, part 2): the group's own wallpaper, else that of every chat.
        ChatWallpaperView.install(under: tableView, in: view, chat: ChatWallpaperTarget.key(of: chat))

        // KHANDAQ (#G5 reaction-row): custom Telegram-style long-press popup (reaction bar + action menu
        // together) for groups too — parity with 1:1. Replaces the system context menu (see
        // contextMenuConfigurationForRowAt → nil). minimumPressDuration 0.4 beats UITextView's ~0.5s
        // selection press so it wins over text selection.
        let longPressGR = UILongPressGestureRecognizer(target: self, action: #selector(ChatGroupController.longPressOnGroupTable(_:)))
        longPressGR.minimumPressDuration = 0.4
        tableView.addGestureRecognizer(longPressGR)
        // KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md): a double tap on a message puts the double-tap reaction.
        quickReactionTaps = QuickReactionTaps(screen: self, log: tableView)

        chatInputView = ChatInputView(theme: theme)
        // KHANDAQ (redesign stage 3, E13): the composer of the design system, with the line under the
        // field saying who gets the message now and the length counter.
        chatInputView.useAirStyle()
        view.addSubview(chatInputView)

        // KHANDAQ (#93-task): floating "jump to latest" button (mirrors the 1:1 chat).
        // KHANDAQ (redesign v2, C03): the person's button (AirJumpButton), the round plate of 44 on the surface with a
        // hairline; it was a raised plate of 40 of its own.
        scrollDownButton = AirJumpButton()
        scrollDownButton.accessibilityLabel = String(localized: "air_chat_jump_latest")
        scrollDownButton.alpha = 0.0
        scrollDownButton.addTarget(self, action: #selector(ChatGroupController.scrollDownButtonPressed), for: .touchUpInside)
        view.addSubview(scrollDownButton)
        // KHANDAQ (inbox #123): the count of the new messages below, over its top end corner, outside its clipped
        // round: on the view, pinned to the button.
        newBelowBadge = ResumePlaceTable.addCountBadge(to: scrollDownButton, in: view)

        // KHANDAQ: install the reply preview (which adds previewView into `view`) BEFORE constraining
        // the table's bottom to previewView.top. Doing the constraint first crashed with
        // "Unable to activate constraint ... no common ancestor" because previewView had no superview
        // yet — that crash fired when opening a (just-created) group chat. ChatPrivateController already
        // installs before constraining; this matches that order.
        replyController.install(in: view, above: chatInputView, theme: theme)
        createAirGroupViews()

        // Under the header the band and the pinned strip take only the height of their content; the log
        // gets the rest. Weaker than any content hugging, so it only settles what nothing else decides.
        let shrinkToContent = UILayoutPriority.defaultLow.rawValue - 1
        groupTopStack.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide.snp.top)
            $0.leading.trailing.equalTo(view)
            $0.height.equalTo(0).priority(shrinkToContent)
        }
        readOnlyBar.snp.makeConstraints {
            $0.leading.trailing.equalTo(view)
            $0.bottom.equalTo(view.safeAreaLayoutGuide.snp.bottom)
            // At the largest text sizes the bar's text scrolls inside it past its share of the conversation.
            $0.height.lessThanOrEqualTo(view).multipliedBy(AirGroupReadOnlyBar.screenShare)
        }
        // KHANDAQ (task 32): and so do the words of the card of Khandaq Community.
        communityCard.snp.makeConstraints {
            $0.height.lessThanOrEqualTo(view).multipliedBy(AirGroupReadOnlyBar.screenShare)
        }

        tableView.snp.makeConstraints {
            $0.top.equalTo(groupTopStack.snp.bottom)
            $0.leading.trailing.equalTo(view)
            tableViewToChatInputConstraint = $0.bottom.equalTo(replyController.previewView.snp.top).constraint
            tableToReadOnlyConstraint = $0.bottom.equalTo(readOnlyBar.snp.top).constraint
        }
        tableToReadOnlyConstraint.deactivate()
        // KHANDAQ (inbox #178): the floating day in the log's own frame, under the pinned strip and the card of Khandaq
        // Community; the search in the header and the bar of Select, in the field's place, stay clear of it.
        floatingDay.install(over: tableView, in: view)

        chatInputView.snp.makeConstraints {
            $0.leading.trailing.equalTo(view)
            // KHANDAQ (beta 8251): on the keyboard layout guide, as in the conversation with one person: the
            // field follows the keyboard while a drag of the log puts it away (ChatPrivateController).
            $0.bottom.equalTo(view.keyboardLayoutGuide.snp.top)
        }

        // KHANDAQ (#115): fill the home-indicator gap beneath the input bar with the bar's own
        // background (the bar is pushed up by the safe area, exposing the chat doodle otherwise).
        let inputBottomFiller = UIView()
        inputBottomFiller.backgroundColor = KQColor.surface
        inputBottomFiller.isUserInteractionEnabled = false
        view.insertSubview(inputBottomFiller, belowSubview: chatInputView)
        inputBottomFiller.snp.makeConstraints {
            $0.leading.trailing.equalTo(view)
            $0.top.equalTo(chatInputView.snp.bottom)
            $0.bottom.equalTo(view)
        }

        scrollDownButton.snp.makeConstraints {
            $0.trailing.equalTo(view).offset(-12.0)
            $0.bottom.equalTo(chatInputView.snp.top).offset(-10.0)
            $0.width.height.equalTo(KQSize.targetIos)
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
        tableViewToSearchStepsConstraint = tableView.snp.prepareConstraints {
            $0.bottom.equalTo(steps.snp.top)
        }.first
    }

    override func viewDidLoad() {
        super.viewDidLoad()

        // KHANDAQ (ideas 1): the band, before viewWillAppear's updateLastReadDate marks the group read.
        // KHANDAQ (GRP-16 stage 3, rules 46 and 47): General and a topic from where they are read.
        unreadBand = AirUnreadBand(messages: messages, lastRead: readUntil)
        // KHANDAQ (inbox #123, DESIGN-resume-position.md sections 3 and 4): open again, the group keeps the place it is
        // left at, the app going to the background too; with nothing unread and no message to go to, it opens there.
        // KHANDAQ (GRP-16 stage 3, rule 47): each place of a group with topics by the key of its own view.
        ResumePlaceStore.opened(chat: placeViewKey)
        let kept = ResumePlaceStore.place(forChat: placeViewKey)
        resumePlacePending = kept.atEnd ? nil : kept
        groupAirObservers.append(NotificationCenter.default.addObserver(forName: .UIApplicationDidEnterBackground,
                                                                        object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.isConversationOnScreen, self.mayHear() else {
                return
            }
            self.keepReadingPlace()
        })
        playNext = PlayNextChain(screen: self)
        // When the newest message is ours it counts as scrolled to already, band or not: only a message sent once the
        // group is open brings the log down to it (scrollToNewestIfOwnOutgoing). The first notification of the list
        // ran an animated scroll at every open, took the log from the band, a search hit or a quote back down to the
        // newest message, and on a short log loaded the rest of the history (KHANDAQ, inbox #118, 04.12.2026).
        if let newest = messages.object(at: 0), newest.isOutgoing() {
            lastAutoScrolledOutgoingId = newest.uniqueIdentifier
        }

        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 47): the reply begun that the place keeps, by its key: a
        // topic's own, General's on General and the feed.
        replyController.restorePending(forChatId: replyKey, theme: theme)
        // KHANDAQ (inbox #109, MSG-20): a reply to a picture quotes the caption the log shows under it.
        replyController.captionOf = { [weak self] message in
            return self?.captionShown(under: message)
        }
        inputViewManager = ChatGroupInputViewManager(inputView: chatInputView,
                                                     chat: chat,
                                                     submanagerGroups: submanagerGroups,
                                                     submanagerObjects: submanagerObjects,
                                                     presentingViewController: self,
                                                     place: place)
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): a text goes into the topic of the message its reply
        // answers, else into the place's; the location pin into the place's.
        inputViewManager?.outgoingTopic = { [weak self] in
            guard let self = self else {
                return nil
            }
            return self.place.sendsInto(self.replyController.pendingMeta)
        }
        inputViewManager?.placeTopic = { [weak self] in
            return self?.place.topicId
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 57 and 58): the feed keeps the reply over its field with
        // its text, in the draft of one place, and a text of it that did not go comes back with its reply.
        inputViewManager?.pendingReply = { [weak self] in
            return self?.replyController.pendingMeta
        }
        inputViewManager?.replyBack = { [weak self] reply in
            guard let self = self else {
                return
            }
            self.replyController.resumeReply(reply, theme: self.theme)
        }
        inputViewManager?.outgoingTextComposer = { [weak self] text in
            guard let self = self else {
                return text
            }
            // KHANDAQ (26.11.2026): the members it mentions go in the block before the text, after a reply's header.
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): while that head leaves the first part room for words.
            let composed = self.replyController.composeOutgoingText(self.sentMentionBlock(for: text) + text)
            // KHANDAQ (dup fix): purge the PERSISTED reply too — see ChatPrivateController
            self.replyController.savePending(forChatId: self.replyKey)
            return composed
        }
        // KHANDAQ (28.11.2026): the caption of media names the members it mentions and goes without a reply's header:
        // a reply chosen for the send went with its first file (packet 0x45).
        inputViewManager?.captionTextComposer = { [weak self] text in
            return self?.textWithMentionBlock(text) ?? text
        }
        inputViewManager?.fileReplyHeaderTaker = { [weak self] in
            guard let self = self else {
                return nil
            }
            let header = self.replyController.takeFileReplyHeader()
            self.replyController.savePending(forChatId: self.replyKey)
            self.updateGroupComposeLimit()
            return header
        }
        // KHANDAQ (28.11.2026): an own message is edited in the field; the send button saves it there.
        messageEditor = ChatMessageEditor(inputView: chatInputView,
                                          replyController: replyController,
                                          theme: theme,
                                          message: { [weak self] id in
                                              self?.submanagerObjects.object(withUniqueIdentifier: id, for: .messageAbstract) as? OCTMessageAbstract
                                          },
                                          rules: .group,
                                          // KHANDAQ (13.12.2026, MSG-03): a text waiting for the group changes where it
                                          // waits.
                                          inPlace: { [weak self] message, text, done in
                                              let groups = self?.submanagerGroups
                                              done(groups?.changeQueuedGroupMessage(message, toText: text) ?? false)
                                          },
                                          save: { [weak self] message, text in
                                              // KHANDAQ (GRP-19): a Save of an edit begun before we left the group
                                              // sends nothing.
                                              guard let self = self, self.groupTakesOurMessages else {
                                                  return
                                              }
                                              self.submanagerGroups.editGroupMessage(message, in: self.chat, newText: text)
                                          })
        messageEditor.onRefused = { [weak self] notice in
            guard let self = self else {
                return
            }
            AirToast.show(notice, in: self.view, above: self.replyController.previewView)
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): an edit begun before its topic closed to us saves
        // nothing, and says so.
        messageEditor.refusal = { [weak self] message in
            guard let self = self, self.closedToUs(rowOf: message) else {
                return nil
            }
            return String(localized: "air_forum_topic_closed")
        }
        // KHANDAQ (task 24): a caption saved empty goes for everyone, as Delete takes a text of ours.
        messageEditor.remove = { [weak self] caption in
            guard let self = self, !caption.isInvalidated, self.groupTakesOurMessages else {
                return
            }
            self.submanagerGroups.deleteGroupMessage(forBoth: caption, in: self.chat)
        }
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): a row of the caption of a file of ours changes in place
        // only within the room of the fields of its first BEGIN, where the caption takes them, as objcTox weighs it.
        messageEditor.captionHasNoRoom = { [weak self] message, text in
            return self?.submanagerGroups?.ownCaptionRow(message, editHasNoRoomWithText: text) ?? false
        }
        inputViewManager?.messageEditor = messageEditor

        ngcVideoOverlay.onQualityToggle = { [weak self] in
            guard let self = self, self.submanagerGroups.isGroupLiveVideoActive() else {
                return
            }

            let nextQuality = !self.submanagerGroups.isGroupLiveVideoHighQuality()
            self.submanagerGroups.setGroupLiveVideoHighQuality(nextQuality, for: self.chat)
            self.ngcVideoOverlay.setHighQuality(nextQuality)
        }
        // KHANDAQ (redesign v2, C07): the panel's Microphone is the group's live audio; its Stop stops your group
        // video while it is on, and you stay in the group.
        ngcVideoOverlay.onMicrophone = { [weak self] in
            self?.toggleLiveAudio()
        }
        // KHANDAQ (redesign v2, C07; W6): Minimise gives the chat back while the video goes on; Speaker moves the
        // group's sound between the loudspeaker and the receiver.
        ngcVideoOverlay.onMinimize = { [weak self] in
            self?.hideGroupCall()
        }
        ngcVideoOverlay.onSpeaker = { [weak self] in
            self?.toggleGroupCallSpeaker()
        }
        // KHANDAQ (W6, parity with Android): Flip, our camera to the other side (the engine turns it on its queue).
        ngcVideoOverlay.onFlip = { [weak self] in
            self?.submanagerGroups.switchGroupLiveVideoCamera()
        }
        // KHANDAQ (W6, parity with Android): Next, the next member who sends video, their name with them.
        ngcVideoOverlay.onNext = { [weak self] in
            guard let self = self else {
                return
            }
            self.submanagerGroups.showNextGroupLiveVideoSender(for: self.chat)
            self.ngcVideoOverlay.updateRemoteFrame(nil)
            self.updateNgcVideoStreamInfo()
        }
        // KHANDAQ (W6, parity with Android): Camera, ours off while we keep watching, or on again.
        ngcVideoOverlay.onCamera = { [weak self] in
            guard let self = self else {
                return
            }
            let on = !self.submanagerGroups.isGroupLiveVideoCameraEnabled()
            self.submanagerGroups.setGroupLiveVideoCameraEnabled(on)
            self.ngcVideoOverlay.setCamera(on)
        }
        ngcVideoOverlay.onStopVideo = { [weak self] in
            guard let self = self, self.submanagerGroups.isGroupLiveVideoActive() else {
                return
            }
            self.toggleLiveVideo()
        }

        // KHANDAQ (redesign stage 3, E13): the members, the files and the settings are in the group dossier,
        // opened from the header; search waits behind its button.
        updateGroupInfoBarButton()
        installMessageToolsUI()
        createBadgeJumps()
        let flickBack = ChatFlickBack(controller: self, view: tableView)
        flickBack.isCovered = { [weak self] in self?.reactionPopup.isVisible == true }
        self.flickBack = flickBack
        chatInputView.onTextChanged = { [weak self] _ in
            self?.updateGroupComposeLimit()
            self?.updateMentionPicker()
            self?.absenceMark.touched()
        }
        installMentionPicker()

        refreshAlbumLog()
        messagesToken = messages.addNotificationBlock(heard: { [weak self] results in
            GroupLogRows(of: results, loading: self?.visibleMessages ?? Constants.MessagesPortionSize)
        }) { [weak self] change, rows in
            guard let self = self, self.mayHear() else {
                return
            }
            self.handleMessagesChange(change, heard: rows)
        }
        // KHANDAQ (02.12.2026, inbox #104): made now, to hear the app go to the background; a touch anywhere in the
        // group is the person at work in it.
        let absenceMark = self.absenceMark
        view.addGestureRecognizer(AirTouchWatch { [weak absenceMark] in
            absenceMark?.touched()
        })

        connectionStatusObserver = NotificationCenter.default.addObserver(
                forName: .octGroupConnectionStatusChange,
                object: nil,
                queue: .main) { [weak self] notification in
            guard let self = self, self.mayHear(),
                  let chatId = notification.userInfo?[kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey] as? String,
                  chatId == self.chat.uniqueIdentifier else {
                return
            }

            self.prepareGroupLiveMediaMonitoringIfNeeded()
            self.updateConnectionBanner()
            self.refreshGroupAir(animated: true)
        }

        voicePlayerObserver = NotificationCenter.default.addObserver(
            forName: .chatVoiceMessagePlayerStateDidChange,
            object: nil,
            queue: .main) { [weak self] notification in
            guard let self = self, self.mayHear() else {
                return
            }
            self.handleVoicePlayerStateChange(notification)
        }

        // KHANDAQ (MED-14): a video of ours being made smaller stands at the end of the log.
        groupAirObservers.append(NotificationCenter.default.addObserver(forName: VideoPreparationBoard.didChange, object: nil,
                                                                        queue: .main) { [weak self] note in
            guard let self = self, self.mayHear(), !self.chat.isInvalidated,
                  (note.userInfo?["chatId"] as? String) == self.chat.uniqueIdentifier else {
                return
            }
            self.refreshLogEnd()
        })

        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6; the audit of MSG-34, 2l): a message of this group went
        // at its end: a reply being written to it loses its bar, an edit of it ends; the field keeps the words; the
        // choice of Select lets it go.
        groupAirObservers.append(NotificationCenter.default.addObserver(forName: .octAutoDeleteDidRemoveMessages, object: nil,
                                                                        queue: .main) { [weak self] note in
            let gone = note.userInfo?[kOCTAutoDeleteRemovedIdentifiersKey] as? [String] ?? []
            guard let self = self, !gone.isEmpty, self.mayHear() else {
                return
            }
            self.replyController.targetsGone(gone)
            self.messageEditor?.messagesGone(gone)
            self.forgetPicked(gone)
        })

        // KHANDAQ (GRP-09): a member hidden or shown again from the menu of an author here: their entries go or come back
        // at once, in their places.
        groupAirObservers.append(NotificationCenter.default.addObserver(forName: .airLocalStoreDidChange, object: AirLocalStore.shared,
                                                                        queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.reloadMessagesIfNeeded()
        })

        // KHANDAQ (task 14, DESIGN-media-albums.md 1.1): photos and videos shared to this group from another app open its
        // send preview.
        groupAirObservers.append(NotificationCenter.default.addObserver(forName: SharedMediaHandoff.didChange, object: nil,
                                                                        queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.inputViewManager?.presentHandedMedia()
        })

        // KHANDAQ (audit#2 finding 1): a signature arrives a moment AFTER the row it proves, and the
        // verdict lives outside the message object — no Realm notification fires for it. Without this
        // the "sender not verified" note would sit there, now wrong, until the chat was reopened.
        signedHistoryVerdictObserver = NotificationCenter.default.addObserver(
            // Swift imports an NSString constant whose name ends in "Notification" as a member of
            // NSNotification.Name, dropping the k-prefix and the suffix — the ObjC spelling is not
            // available here at all.
            forName: .octNgcSignedHistoryVerdictStored,
            object: nil,
            queue: .main) { [weak self] notification in
            guard let self = self, self.mayHear(),
                  let groupIdHex = notification.object as? String,
                  groupIdHex.caseInsensitiveCompare(self.chat.groupChatIdHex ?? "") == .orderedSame else {
                return
            }
            // KHANDAQ (01.12.2026): which album a row is of, and whose caption a text is, go by the author as well.
            let albums = self.albumLog.signature
            self.refreshAlbumLog()
            guard self.albumLog.signature == albums else {
                self.tableView.reloadDataKeepingSelection()
                return
            }
            // Only the visible rows, and only their decoration: reloading the whole table here would
            // fight the scroll position every time a sync burst lands.
            self.tableView.reloadVisibleRowsKeepingSelection()
        }

        startAirGroup()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        // KHANDAQ (04.12.2026, iOS batch 6): shown again once its managers went (a viewer taken down over it after a
        // logout), the screen reads none of them and stops listening for good (mayHear): everything below reads them.
        guard mayHear() else {
            return
        }
        // KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): a video asked for that came while the group was away is not
        // said later.
        videosAskedFor.shownAgain(submanagerObjects)
        reloadMessagesIfNeeded()
        updateGroupInfoBarButton()
        startIncomingVideoMonitoring()
        prepareGroupLiveMediaMonitoringIfNeeded()
        // KHANDAQ (#25): force an immediate reconnect of a stalled group on open instead of waiting
        // up to 90s for the maintenance tick.
        submanagerGroups.foregroundReconnect(for: chat)
        submanagerGroups.refreshPeers(for: chat)
        updateLastReadDate()
        updateConnectionBanner()
        // KHANDAQ (MED-14): a video of ours still being made smaller stands at the end of the log again.
        refreshLogEnd()
        refreshGroupAir(animated: false)
        // The screens pushed from here show only the chevron, and so does this one over the list: a long
        // title would make UIKit fall back to the system "Back", which does not follow the in-app language.
        navigationItem.backButtonDisplayMode = .minimal
        let stack = navigationController?.viewControllers ?? []
        if stack.count >= 2 {
            stack[stack.count - 2].navigationItem.backButtonDisplayMode = .minimal
        }
        delegate?.chatGroupControllerWillAppear(self)
        // KHANDAQ (inbox #123): a placement before the screen shows, not a scroll after (section 4).
        restoreReadingPlaceIfDue(settling: false)
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        // KHANDAQ (04.12.2026): as viewWillAppear, nothing once the managers went.
        guard managersAreThere else {
            return
        }
        // The bar shows the title now: the name is fitted to it (TF 143033).
        updateGroupTitleWidth()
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
        absenceMark.backIfShown()
        inputViewManager?.presentHandedMedia()
        badgeJumps?.isOnScreen = true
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
                                           || !self.messageSearchQuery.isEmpty
                                   },
                                   keeps: place.showsEveryRow ? nil : { [weak self] id in
                                       return self?.standsHere(messageId: id) ?? false
                                   })
        jumps.install(in: view, above: scrollDownButton)
        badgeJumps = jumps
    }

    private func badgeMessageIds(at indexPath: IndexPath) -> [String] {
        guard let entry = messageEntryIfPresent(atDisplayIndex: indexPath.row) else {
            return []
        }
        // KHANDAQ (task 48): the rows round it as the table holds them.
        return ChatBadgeLogRows.messageIds(ofRowAt: entry.storageIndex, message: entry.message, albumLog: albumLog,
                                           messageAt: { [weak self] in self?.logRow($0) },
                                           isMergedCaption: { [weak self] in
                                               self?.isMergedCaptionEntry(atRow: $0) ?? false
                                           })
    }

    /// KHANDAQ (ideas 1): on open, the log stands at the first unread message, the one under the band, as in
    /// the conversation with one person. Once per screen; a jump to a search hit goes first and cancels it.
    func scrollToFirstUnreadIfNeeded() {
        guard let tableView = tableView, let index = unreadBand.takeJump() else {
            return
        }

        if index >= visibleMessages {
            visibleMessages = min(messages.count, index + Constants.MessagesPortionSize)
            tableView.reloadData()
        }
        tableView.layoutIfNeeded()

        // After the layout pass of viewDidAppear, as the search jump does (#126). A message that came in
        // meanwhile moves the rows by one; the check keeps a list that shrank from a row it no longer has.
        DispatchQueue.main.async { [weak self] in
            guard index < tableView.numberOfRows(inSection: 0) else {
                return
            }
            tableView.scrollToRow(at: IndexPath(row: index, section: 0), at: .middle, animated: false)
            // KHANDAQ (APP-13 i13, docs/SPOKEN.md section 5; Android's AirUnreadMark.openAt): as in the conversation
            // with one person, "Unread messages" once the log stands at the band, after what VoiceOver says
            // (SpokenGate).
            SpokenGate.say(String(localized: "unread_messages_separator"), from: tableView, queued: true,
                           still: { self?.unreadBand.messageId != nil })
        }
    }

    // KHANDAQ (#G5): the pinned message of the group (mirrors ChatPrivateController).
    // KHANDAQ (redesign stage 3, E13): a quiet strip under the band, in the stack above the log, so the
    // log no longer keeps room free under a floating card.
    // KHANDAQ (inbox #110, 04.12.2026): several pins, the strip shows one of them, "N of M"; a pin whose message is gone,
    // deleted here or by its author, goes with it.
    func refreshPinnedBanner() {
        guard let message = pins.refresh(inChat: pinsKey, messages: pinnedAmong), let title = pins.title else {
            setPinnedStripVisible(false)
            return
        }
        // KHANDAQ (inbox #153): a picture by the caption under it, its album's for an item.
        pinnedStrip.configure(title: title, text: ChatGroupController.pinnedPreview(for: message,
                                                                                    caption: captionShown(under: message)))
        setPinnedStripVisible(true)
    }

    /// KHANDAQ (inbox #110): Pin adds the message to the pins of the group, after the others, and the strip shows it;
    /// Unpin in its menu takes only its pin away.
    func pinMessage(id: String?) {
        guard let id = id else {
            return
        }
        changePins(of: id) { $0.pin(id) }
    }

    func unpinMessage(id: String?) {
        guard let id = id else {
            return
        }
        changePins(of: id) { $0.unpin(id) }
    }

    /// KHANDAQ (GRP-16 stage 3, rule 47, decision 7): under the key of the place the message stands in; from the feed,
    /// a message of a topic is pinned in its topic, and the strip, which shows General's pins, stays as it was.
    private func changePins(of id: String, _ change: (inout ChatPins) -> Void) {
        let key = pinsKey(of: id)
        guard key != pinsKey else {
            changePins(change)
            return
        }
        var theirs = ChatPins()
        theirs.change(inChat: key, change)
        ForumTopicScreens.keeps(placeOfRow(id: id), ofChat: chat.uniqueIdentifier)
        refreshPinnedBanner()
    }

    private func changePins(_ change: (inout ChatPins) -> Void) {
        pins.change(inChat: pinsKey, change)
        if place.topicId != nil {
            ForumTopicScreens.keeps(place, ofChat: chat.uniqueIdentifier)
        }
        refreshPinnedBanner()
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
        if let caption = caption, !caption.isInvalidated, message.messageFile != nil,
           let words = MessageReplyHelper.plainBody(for: caption), !words.isEmpty {
            return EmojiShown.line(words)
        }
        if let text = message.messageText?.text, !text.isEmpty {
            return EmojiShown.line(MessageReplyHelper.plainBody(for: message) ?? GroupMentionHelper.parse(text).bodyText)
        }
        if let file = message.messageFile {
            if VoiceMessageHelper.isVoiceMessage(fileName: file.fileName, filePath: nil) {
                return String(localized: "voice_message_label")
            }
            // KHANDAQ (task 26): a circle by its length.
            if let ms = VideoMessage.circleMs(of: message, isGroup: true) {
                return VideoMessageWords.line(lengthMs: ms)
            }
            return NameDisplay.text(file.fileName) ?? String(localized: "chat_pinned_banner_title")
        }
        return String(localized: "chat_pinned_banner_title")
    }

    /// KHANDAQ (inbox #110): a tap brings up the message the strip shows, and the strip moves on to the pin before it.
    @objc func pinnedBannerTapped() {
        guard let id = pins.moveOn() else { return }
        // KHANDAQ (inbox #181): the strip stands over the list of what a search found: the log it moves shows again.
        searchStepper.hideList()
        refreshPinnedBanner()
        guard let tableView = tableView else { return }
        var storageIndex: Int?
        for i in 0..<messages.count where messages[i].uniqueIdentifier == id { storageIndex = i; break }
        guard let target = storageIndex else { return }
        if target >= visibleMessages {
            visibleMessages = min(messages.count, target + Constants.MessagesPortionSize)
            tableView.reloadData(); tableView.layoutIfNeeded()
        }
        let rows = tableView.numberOfRows(inSection: 0)
        for row in 0..<rows where messageEntryIfPresent(atDisplayIndex: row)?.message.uniqueIdentifier == id {
            let ip = IndexPath(row: row, section: 0)
            // KHANDAQ (inbox #110): as the jump to a quoted message (ChatReplyController.bringUp), without animation
            // under Reduce Motion.
            let animated = !UIAccessibilityIsReduceMotionEnabled() && UIView.areAnimationsEnabled
            DispatchQueue.main.async {
                tableView.scrollToRow(at: ip, at: .middle, animated: animated)
                // KHANDAQ (owner, 01.12.2026, bubbles): the pinned message lights up, as the message of a tapped quote does.
                DispatchQueue.main.asyncAfter(deadline: .now() + (animated ? 0.35 : 0)) {
                    if let cell = tableView.cellForRow(at: ip) {
                        AirBubbleLight.glow(on: cell)
                    }
                }
            }
            break
        }
    }

    /// KHANDAQ (inbox #110): the cross unpins the message the strip shows; the strip shows the pin before it.
    @objc func pinnedBannerClosePressed() {
        changePins { $0.unpinShown() }
    }

    /// KHANDAQ (#64): if this group was opened from a global-search message hit, scroll to + briefly
    /// highlight that message.
    func scrollToGlobalSearchTargetIfNeeded() {
        // KHANDAQ (GRP-16 stage 3, rule 51): a message of another place of the group, chosen in the gallery from General
        // or a topic: the place it stands in opens at it, in place of this one, and takes the message to go to.
        if let pending = GlobalSearchScrollTarget.pending, pending.chatId == chat.uniqueIdentifier, tableView != nil,
           let there = placeElsewhere(ofMessage: pending.messageId), delegate?.chatGroupController(self, opens: there) == true {
            return
        }
        guard let messageId = GlobalSearchScrollTarget.take(forChatId: chat.uniqueIdentifier), tableView != nil else {
            return
        }

        // KHANDAQ (ideas 1): the search jump takes priority over the first-unread jump.
        unreadBand.takeJump()
        // KHANDAQ (redesign v2, MED-29; docs/CHAT-GALLERY.md section 6, item 7): Show in chat of the chat's gallery
        // comes this way too, back to a group that may have a search open: it closes, and the whole log shows. A
        // message the log no longer holds (it went meanwhile) says so, as a quote does.
        _ = closeMessageSearch()
        if !scrollToMessageAndLight(messageId) {
            AirToast.show(String(localized: "chat_reply_target_missing"), in: view, above: groupToastAnchor)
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
        // KHANDAQ (#7): the target may be older than the loaded window — expand `visibleMessages` to
        // include its storage index before looking up the display row, otherwise the scroll no-ops.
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
            guard messageEntryIfPresent(atDisplayIndex: row)?.message.uniqueIdentifier == messageId else {
                continue
            }
            let indexPath = IndexPath(row: row, section: 0)
            // KHANDAQ (#126): defer the scroll one runloop so it runs AFTER viewDidAppear's layout pass
            // settles the table's content size (scrolling inline landed short or no-opped).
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

    /// KHANDAQ (redesign stage 3, E13): the icon buttons of the design system, as in the conversation with
    /// one person. Redesign v2 (the kit's group header): the live video and "⋯" with Search and the live audio
    /// (rightBarButtonItems[0] is the slot at the trailing edge). Android (W4) puts Search in the header from 380 dp;
    /// here it stays in "⋯" at every width, so the name and the counts under it keep their room on 402 and 375 points.
    /// The members, the files and the settings are in the dossier, opened from the header. The buttons are made once;
    /// the 2 second video poll only recolours them, and "⋯" reads the search and the live audio as it opens.
    func updateGroupInfoBarButton() {
        // While messages are being selected the right side holds their Cancel button; the 2-second
        // video poll calls this too and used to swap it back for the header icons at once. KHANDAQ (04.12.2026): the
        // bar is drawn from the groups manager, so nothing is done once the managers went.
        guard managersAreThere, tableView?.isEditing != true else {
            return
        }

        if groupAudioItem == nil {
            // KHANDAQ (TF 143033): plain bar items (AirBarItem), which a bar of iOS 26 can move into its "⋯" menu.
            groupAudioItem = AirBarItem.make(icon: "mic", label: String(localized: "group_live_audio_toggle"),
                                             identifier: "air.group.liveAudio", target: self,
                                             action: #selector(ChatGroupController.toggleLiveAudio))
            groupVideoItem = AirBarItem.make(icon: "video", label: String(localized: "group_live_video_toggle"),
                                             identifier: "air.group.liveVideo", target: self,
                                             action: #selector(ChatGroupController.toggleLiveVideo))
            groupSearchItem = AirBarItem.make(icon: "search", label: String(localized: "air_chat_search"),
                                              identifier: "air.group.search", target: self,
                                              action: #selector(ChatGroupController.groupSearchButtonPressed))
            groupMoreItem = AirBarItem.more(identifier: "air.group.more") { [weak self] in
                self?.groupMoreEntries() ?? []
            }
        }
        // The 2 second video poll calls this: an item is touched only when its state changed.
        if let audio = groupAudioItem {
            let active = submanagerGroups.isGroupLiveAudioActive()
            ngcVideoOverlay.setLiveAudio(active)
            let tint = active ? liveMediaTints.live : liveMediaTints.rest
            if audio.tintColor !== tint {
                audio.tintColor = tint
            }
            audio.accessibilityValue = active ? String(localized: "air_group_live_on") : nil
        }
        if let video = groupVideoItem {
            let state = submanagerGroups.groupLiveVideoIconState(for: chat)
            let tint: UIColor
            switch state {
                case .active:
                    tint = liveMediaTints.live
                case .incoming:
                    tint = liveMediaTints.incoming
                default:
                    tint = liveMediaTints.rest
            }
            if video.tintColor !== tint {
                video.tintColor = tint
            }
            // The menu behind "⋯" names the state as VoiceOver does.
            let label = liveVideoToolbarAccessibilityLabel(for: state)
            if video.title != label {
                video.title = label
                video.accessibilityLabel = label
            }
        }

        let items = [groupMoreItem, groupVideoItem].compactMap { $0 }
        // KHANDAQ (iOS 27, 19.12.2026): drawn on the bar there (UINavigationItem.setHeaderActions).
        let current = navigationItem.headerActions
        if current.count != items.count || zip(current, items).contains(where: { $0 !== $1 }) {
            navigationItem.setHeaderActions(items)
            installGroupTitleItem()
        }
    }

    /// KHANDAQ (redesign v2, the kit's group header): what "⋯" offers when it opens: Search and the live audio, checked
    /// while it is on. Nothing once the managers went (a logout under an open screen).
    func groupMoreEntries() -> [UIMenuElement] {
        guard managersAreThere, let search = groupSearchItem, let audio = groupAudioItem else {
            return []
        }
        var entries: [UIMenuElement] = [AirBarItem.menuAction(for: search),
                                        AirBarItem.menuAction(for: audio, isOn: submanagerGroups.isGroupLiveAudioActive())]
        // KHANDAQ (GRP-16 stage 3, decision 2): the feed says Show as messages, on; off, the list of topics comes back.
        if place == .feed {
            entries.append(showAsMessagesAction())
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 54 and 55): a topic's Rename topic, and Close topic or
        // Reopen topic as it is held, while we manage the topics of the group.
        if let topic = place.topicId {
            // KHANDAQ (GRP-16, rule 66): first the topic's own Mute notifications, for every member.
            if let mute = ChatMuteMenu.topicSubmenu(topic, of: chat, groups: submanagerGroups,
                                                    present: { [weak self] controller in
                self?.present(controller, animated: true, completion: nil)
            }) {
                entries.append(mute)
            }
            let actions: [UIMenuElement] = ForumTopicManage.topicActions(topic, chat: chat, groups: submanagerGroups,
                                                                         presenter: self)
            entries.append(contentsOf: actions)
        }
        return entries
    }

    /// KHANDAQ (GRP-16 stage 3, decision 2): Show as messages in the menu of the feed, on: off, it is kept off for the
    /// group on this device, and the list of its topics takes the place of the feed.
    func showAsMessagesAction() -> UIAction {
        let action = UIAction(title: String(localized: "air_forum_topic_show_as_messages"),
                              image: AirIcon.image("message-square"), state: .on) { [weak self] _ in
            guard let self = self, !self.chat.isInvalidated else {
                return
            }
            ForumTopicScreens.setShowsAsMessages(false, chatId: self.chat.uniqueIdentifier)
            _ = self.delegate?.chatGroupControllerShowsTopics(self)
        }
        action.accessibilityIdentifier = "air.group.show.as.messages"
        return action
    }

    private func liveVideoToolbarAccessibilityLabel(for state: OCTGroupLiveVideoIconState) -> String {
        switch state {
        case .active:
            return String(localized: "group_live_video_toggle_active")
        case .incoming:
            return String(localized: "group_live_video_toggle_incoming")
        default:
            return String(localized: "group_live_video_toggle")
        }
    }

    /// KHANDAQ (04.12.2026): whether the 2 second poll of the live video may read the managers and draw the header. Not
    /// once they went (a logout, a switch of profile), nor once the view left its window without viewWillDisappear (the
    /// root replaced under it): a tick then unwrapped a manager that was gone.
    var incomingVideoPollMayRun: Bool {
        return submanagerGroups != nil && isViewLoaded && view.window != nil
    }

    /// KHANDAQ (04.12.2026): whether the managers the screen holds weakly are still there. A logout or a switch of
    /// profile lets them go while the screen may stay a moment longer; a notification heard then read one that was gone.
    var managersAreThere: Bool {
        return submanagerGroups != nil && submanagerObjects != nil && submanagerChats != nil
    }

    /// True while the screen may act on what it hears; once its managers went it stops listening for good, and false.
    /// KHANDAQ (task 48): so too once its chat is no longer valid: a screen that outlived its profile read it.
    func mayHear() -> Bool {
        guard managersAreThere, !chat.isInvalidated else {
            stopListening()
            return false
        }
        return true
    }

    private func stopListening() {
        groupAirObservers.forEach { NotificationCenter.default.removeObserver($0) }
        groupAirObservers.removeAll()
        for observer in [connectionStatusObserver, voicePlayerObserver, signedHistoryVerdictObserver].compactMap({ $0 }) {
            NotificationCenter.default.removeObserver(observer)
        }
        connectionStatusObserver = nil
        voicePlayerObserver = nil
        signedHistoryVerdictObserver = nil
        messagesToken?.invalidate()
        messagesToken = nil
        groupPhotoWatch.stop()
        logFrame?.invalidate()
        logFrame = nil
        stopIncomingVideoMonitoring()
        speech.stop()
    }

    /// One tick of the poll: the header drawn again, or the poll stopped when it may no longer run.
    /// KHANDAQ (task 48): nor once the screen may hear nothing more (mayHear): a tick on a screen that outlived its
    /// profile read its chat for the icon of the live video.
    func pollIncomingVideo() {
        guard incomingVideoPollMayRun, mayHear() else {
            stopIncomingVideoMonitoring()
            return
        }
        refreshIncomingVideoUI()
    }

    private func startIncomingVideoMonitoring() {
        incomingVideoPollTimer?.invalidate()
        incomingVideoPollTimer = ForegroundTimer(interval: 2.0, commonModes: true) { [weak self] in
            self?.pollIncomingVideo()
        }

        incomingVideoActivityObserver = NotificationCenter.default.addObserver(
                forName: .octGroupLiveVideoActivity,
                object: nil,
                queue: .main) { [weak self] notification in
            guard let self = self, self.incomingVideoPollMayRun, self.mayHear() else {
                return
            }

            guard let groupNumber = notification.userInfo?[kOCTGroupLiveVideoActivityGroupNumberKey] as? NSNumber else {
                return
            }

            if groupNumber.int32Value == self.chat.groupNumber {
                self.refreshIncomingVideoUI()
            }
        }
    }

    private func stopIncomingVideoMonitoring() {
        incomingVideoPollTimer?.invalidate()
        incomingVideoPollTimer = nil

        if let observer = incomingVideoActivityObserver {
            NotificationCenter.default.removeObserver(observer)
            incomingVideoActivityObserver = nil
        }
    }

    private func refreshIncomingVideoUI() {
        updateGroupInfoBarButton()
        updateNgcVideoStreamInfo()
    }

    private func prepareGroupLiveMediaMonitoringIfNeeded() {
        guard chat.groupNumber >= 0 else {
            return
        }

        submanagerGroups.prepareGroupLiveMediaMonitoring(for: chat)
    }

    /// KHANDAQ (redesign v2, C07): the faces of the panel's tiles without a picture, as Android's bind_ngc_faces: the
    /// group's tile as its header draws it, its photo over its initials (GRP-25, docs/GROUP-PHOTO.md rule 34), and
    /// yours by your name. Bound as the video starts, and again whenever the group's photo is set, changed or removed
    /// (startAirGroup), the call going on or not (main, 22.12.2026).
    func bindNgcVideoFaces() {
        guard !chat.isInvalidated else {
            return
        }
        let stored = ChatListContent.groupTitle(for: chat)
        let name = stored.isEmpty ? String(localized: "group_chat_default_title") : stored
        let group: AirTileView.Style = KhandaqCommunity.isCommunity(chat)
            ? .community
            : .group(initials: AirInitials.from(name), tone: AirTone.index(for: chat.uniqueIdentifier))
        ngcVideoOverlay.setFaces(group: group,
                                 photo: AirGroupPhoto.image(of: chat),
                                 own: .me(initials: AirInitials.from(NameDisplay.own(submanagerUser?.userName()))))
    }

    private func updateNgcVideoStreamInfo() {
        guard submanagerGroups.isGroupLiveVideoActive() else {
            ngcVideoOverlay.setStreamInfo(nil)
            ngcVideoOverlay.setSenders(0)
            return
        }

        let streamCount = submanagerGroups.recentIncomingGroupLiveVideoPeerCount(for: chat)
        // KHANDAQ (redesign v2, C07): nobody sending shows the group's face on the sender's tile, as on Android.
        ngcVideoOverlay.setSenders(Int(clamping: streamCount))

        if streamCount == 0 {
            ngcVideoOverlay.setStreamInfo(String(localized: "group_live_video_streams_empty"))
            return
        }

        // String(localized:) formats by itself: the count and the name go to it once (formatting its
        // result again had already lost both).
        // KHANDAQ (names, docs/NAMES.md §5, §6.2): the member's name cleaned, isolated in the sentence.
        let peerName = NameDisplay.memberCleanName(submanagerGroups.primaryRecentIncomingGroupLiveVideoPeerName(for: chat))
        let shownName = peerName.isEmpty ? String(localized: "group_live_video_stream_unknown_peer") : peerName
        ngcVideoOverlay.setStreamInfo(String(localized: "group_live_video_streams_format", UInt64(streamCount),
                                             NameDisplay.isolate(shownName) as NSString))
    }

    @objc func toggleLiveVideo() {
        if submanagerGroups.isGroupLiveVideoActive(), !groupCall.isShown {
            // KHANDAQ (redesign v2, C07; W6): the video goes on behind the chat; its item brings the call back.
            showGroupCall()
            return
        }
        if submanagerGroups.isGroupLiveVideoActive() {
            submanagerGroups.stopGroupLiveVideo()
            ngcVideoOverlay.clearFrames()
            ngcVideoOverlay.setVisible(false)
            ngcVideoOverlay.setStarted(nil)
            hideGroupCall()
            updateGroupInfoBarButton()
            return
        }

        guard canStartGroupLiveMedia() else {
            return
        }

        // KHANDAQ (redesign v2, C07; W6): the question as the kit's card from below, in place of the system's alert:
        // the same words, the same start; Cancel or a swipe leave everything as it was.
        let card = AirConfirm.card(title: String(localized: "group_video_join_title"),
                                   message: String(localized: "group_video_join_message"),
                                   verb: String(localized: "group_video_join_confirm"),
                                   icon: "video",
                                   style: .ink) { [weak self] in
            self?.startGroupLiveVideoAfterConfirm()
        }
        present(card, animated: true)
    }

    /// KHANDAQ (redesign v2, C07; W6): the call over the chat, the group's name over its tiles.
    func showGroupCall() {
        ngcVideoOverlay.setGroupName(groupCallTitle())
        ngcVideoOverlay.setSpeaker(AirGroupCallSound.isOnSpeaker())
        guard !groupCall.isShown, presentedViewController == nil else {
            return
        }
        present(groupCall, animated: true)
    }

    /// The chat again; the video, if it goes on, goes on behind it.
    func hideGroupCall() {
        guard groupCall.isShown else {
            return
        }
        groupCall.dismiss(animated: true)
    }

    private func groupCallTitle() -> String {
        let stored = ChatListContent.groupTitle(for: chat)
        return stored.isEmpty ? String(localized: "group_chat_default_title") : stored
    }

    /// Speaker, as on a call: the group's sound from the loudspeaker, or from the receiver.
    private func toggleGroupCallSpeaker() {
        AirGroupCallSound.setOnSpeaker(!AirGroupCallSound.isOnSpeaker())
        ngcVideoOverlay.setSpeaker(AirGroupCallSound.isOnSpeaker())
    }

    private func startGroupLiveVideoAfterConfirm() {
        if GroupLiveMediaErrorPresenter.isSimulator {
            GroupLiveMediaErrorPresenter.presentSimulatorUnavailable(forAudio: false)
            return
        }

        prepareGroupLiveMediaMonitoringIfNeeded()

        MediaPermission.requestCameraAccess(from: self) { [weak self] granted in
            guard granted, let self = self else {
                return
            }

            MediaPermission.requestMicrophoneAccess(from: self) { [weak self] granted in
                guard granted, let self = self else {
                    return
                }

                do {
                    try self.submanagerGroups.startGroupLiveVideo(for: self.chat,
                                                                  remoteFrameBlock: { [weak self] image in
                                                                      self?.ngcVideoOverlay.updateRemoteFrame(image)
                                                                  },
                                                                  localFrameBlock: { [weak self] image in
                                                                      self?.ngcVideoOverlay.updateLocalFrame(image)
                                                                  })
                    self.ngcVideoOverlay.setHighQuality(self.submanagerGroups.isGroupLiveVideoHighQuality())
                    self.bindNgcVideoFaces()
                    self.ngcVideoOverlay.setVisible(true)
                    self.ngcVideoOverlay.setStarted(Date())
                    self.ngcVideoOverlay.setCamera(self.submanagerGroups.isGroupLiveVideoCameraEnabled())
                    self.showGroupCall()
                    self.ngcVideoOverlay.updateRemoteFrame(nil)
                    self.refreshIncomingVideoUI()
                    self.updateGroupInfoBarButton()
                } catch let error as NSError {
                    GroupLiveMediaErrorPresenter.present(error)
                }
            }
        }
    }

    @objc func toggleLiveAudio() {
        if submanagerGroups.isGroupLiveAudioActive() {
            submanagerGroups.stopGroupLiveAudio()
            updateGroupInfoBarButton()
            return
        }

        guard canStartGroupLiveMedia() else {
            return
        }

        if GroupLiveMediaErrorPresenter.isSimulator {
            GroupLiveMediaErrorPresenter.presentSimulatorUnavailable(forAudio: true)
            return
        }

        prepareGroupLiveMediaMonitoringIfNeeded()

        MediaPermission.requestMicrophoneAccess(from: self) { [weak self] granted in
            guard granted, let self = self else {
                return
            }

            do {
                try self.submanagerGroups.startGroupLiveAudio(for: self.chat)
                self.updateGroupInfoBarButton()
            } catch let error as NSError {
                GroupLiveMediaErrorPresenter.present(error)
            }
        }
    }

    private func canStartGroupLiveMedia() -> Bool {
        guard chat.groupNumber >= 0, submanagerGroups.isGroupConnected(for: chat) else {
            UIAlertController.showWithTitle(
                String(localized: "error_title"),
                message: String(localized: "group_live_media_not_connected"),
                retryBlock: nil)
            return false
        }

        return true
    }

    @objc func attachmentsButtonPressed() {
        let attachments = ChatAttachmentsController(theme: theme, chat: chat,
                                                    submanagerObjects: submanagerObjects)
        // KHANDAQ (redesign v2, MED-29): a picture a new member got as a preview says so.
        attachments.isPreviewOnly = { [weak self] in
            self?.submanagerGroups?.isNewMemberHistoryPreview($0) == true
        }
        attachments.ownName = NameDisplay.clean(submanagerUser?.userName())
        // A file of a member that is not here starts coming from its item (docs/CHAT-GALLERY.md section 6, item 5).
        attachments.submanagerGroups = submanagerGroups
        navigationController?.pushViewController(attachments, animated: true)
    }

    @objc func infoButtonPressed() {
        delegate?.chatGroupControllerDidRequestGroupInfo(self)
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        // KHANDAQ (04.12.2026, iOS batch 6): leaving once its managers went, the screen only stops its poll: the mark of
        // what was read, the live audio and video and the draft below read the managers. mayHear() stopped listening,
        // and with it the frame of the log that waited (stopListening): nothing is put on the log.
        // KHANDAQ (task 29): leaving ends a wait for the next voice note or circle.
        playNext?.stop()
        // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): what plays at the ear pauses as the chat goes.
        EarPlayback.shared.chatLeft(self)
        // KHANDAQ (APP-13 i14): a message that waits to be told is not, now or once the group is back.
        speech.stop()
        guard mayHear() else {
            stopIncomingVideoMonitoring()
            isConversationOnScreen = false
            return
        }
        // KHANDAQ (inbox #123): the place the group is left at (DESIGN-resume-position.md section 3), as the person saw
        // it, before what leaving does to the log (the changes it was told of, put on it below).
        keepReadingPlace()
        // KHANDAQ (inbox #118): what the log was told of goes on it now, and no frame waits for a screen that went.
        if logFrame != nil {
            applyLogChanges()
        }
        // KHANDAQ (02.12.2026, inbox #104): off the screen, while it still counts as in front.
        absenceMark.left()
        isConversationOnScreen = false
        // KHANDAQ (task 19 B): what stands seen now is written before the chat leaves the screen.
        badgeJumps?.checkSeen()
        badgeJumps?.isOnScreen = false
        // KHANDAQ: mark read on EXIT too — viewWillAppear alone misses messages that arrived while the
        // chat was open, leaving the unread badge stuck after the user has actually read everything.
        updateLastReadDate()
        // KHANDAQ (Android parity): voice playback keeps going when the user leaves the group —
        // the shared player is app-scoped and must only stop on explicit pause/displacement.
        stopIncomingVideoMonitoring()
        submanagerGroups.stopGroupLiveAudio()
        submanagerGroups.stopGroupLiveVideo()
        ngcVideoOverlay.clearFrames()
        ngcVideoOverlay.setVisible(false)
        ngcVideoOverlay.setStarted(nil)
        // KHANDAQ (task 48): the draft typed since the field last rested is written as the group leaves the screen.
        inputViewManager?.saveEnteredText()
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 47): by the key of the place; the feed's went with its
        // text, into the draft of one place (rule 57, ForumTopicFeedDraft).
        if place != .feed {
            replyController.savePending(forChatId: replyKey)
        }
        // KHANDAQ (29.11.2026, the way back from a quote): leaving the chat ends the way back.
        if isMovingFromParentViewController || isBeingDismissed || navigationController?.isBeingDismissed == true {
            replyReturns.clear()
        }
        delegate?.chatGroupControllerWillDisappear(self)
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        // As viewWillDisappear: once its managers went, the screen reads none of them.
        guard mayHear() else {
            return
        }
        // KHANDAQ (#G7-lock, review): abort an in-progress (esp. slide-up-locked) RECORDING on leave:
        // it survives a finger-lift, so it would otherwise run off-screen, holding the audio session and
        // its temp file. (Distinct from voice PLAYBACK, which is intentionally app-scoped.)
        // KHANDAQ (APP-13 i24, docs/SPOKEN.md section 5): once the group is gone, not as the way back begins: a swipe
        // back given up keeps it, a circle's live overlay too, as Android's circle lives till its Back is done.
        chatInputView?.abortActiveRecordingIfNeeded()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        let maxHeight = view.bounds.height * 0.4
        chatInputView.maxHeight = maxHeight
        // KHANDAQ (05.12.2026): the log opens on its newest message with the gap under it that clears the field, as a
        // person's chat and Android do; it stood at the start of its content, the newest message against the field,
        // until it was scrolled. Once, at once, and only a log nothing has moved yet: the jumps of the open come after.
        if !logOpenedAtItsNewest, let tableView = tableView, tableView.bounds.height > 0 {
            logOpenedAtItsNewest = true
            if tableView.contentOffset.y == 0 {
                tableView.contentOffset = CGPoint(x: tableView.contentOffset.x, y: -tableView.adjustedContentInset.top)
            }
        }
        updateGroupTitleWidth()

        // KHANDAQ (beta 8251): the keyboard follows a drag of the log from the moment the finger leaves the
        // log, not only once it reaches the keyboard under the reply preview and the field (ChatPrivateController).
        // While a search is open, the steps of the search stand between the log and the keyboard.
        if #available(iOS 17.0, *) {
            let padding = showsSearchSteps ? searchStepper.bar.frame.height
                : max(0, chatInputView.frame.maxY - replyController.previewView.frame.minY)
            if view.keyboardLayoutGuide.keyboardDismissPadding != padding {
                view.keyboardLayoutGuide.keyboardDismissPadding = padding
            }
        }
    }

    /// KHANDAQ (redesign stage 3, E13): when you may only read, the bar that says so takes the place of the
    /// field, the reply preview and the keyboard; the log reaches down to it.
    func setGroupReadOnly(_ readOnly: Bool) {
        guard readOnlyBar.isHidden == readOnly else {
            return
        }
        if readOnly {
            _ = chatInputView.resignFirstResponder()
            // KHANDAQ (28.11.2026): an edit cannot be saved from here now; the field gets its draft back.
            messageEditor?.cancel()
            replyController.clear()
        }
        pinLogBottom(readOnly: readOnly)
        chatInputView.isHidden = readOnly
        readOnlyBar.isHidden = !readOnly
        view.setNeedsLayout()
    }

    /// KHANDAQ (inbox #53, 29.11.2026): the steps of a search stand in the place of the field while the search is open,
    /// and give it back while messages are picked: the bar of the picked ones stands over the field then.
    var showsSearchSteps: Bool {
        return searchStepper.isOpen && tableView?.isEditing != true
    }

    /// The log reaches down to the steps of an open search, else to the bar of a group you may only read, else to the
    /// reply preview over the field.
    fileprivate func pinLogBottom(readOnly: Bool) {
        tableViewToChatInputConstraint.deactivate()
        tableToReadOnlyConstraint.deactivate()
        tableViewToSearchStepsConstraint.deactivate()
        if showsSearchSteps {
            tableViewToSearchStepsConstraint.activate()
        }
        else if readOnly {
            tableToReadOnlyConstraint.activate()
        }
        else {
            tableViewToChatInputConstraint.activate()
        }
    }

    /// The field, the reply over it and the bar of a group you may only read give their place to the steps, or take it
    /// back.
    func placeSearchSteps(animated: Bool) {
        searchStepper.place(showing: showsSearchSteps,
                            over: [chatInputView, replyController.previewView, readOnlyBar],
                            in: view,
                            animated: animated,
                            pinLog: { pinLogBottom(readOnly: !readOnlyBar.isHidden) })
    }

    /// KHANDAQ (redesign v2, C06-group Select): the bar counts the messages picked.
    override func pickedMessagesChanged() {
        editMessagesToolbar?.setCount(pickedMessageIds.count)
    }
}

extension ChatGroupController {
    /// KHANDAQ (15.12.2026, inbox #171): whether `line` is the line of a forwarded photo or video with words, which
    /// stand under it as its caption.
    func isPictureLine(_ line: OCTMessageAbstract) -> Bool {
        guard let file = lineLog.file(ofLine: line), let name = file.messageFile?.fileName,
              !VideoMessage.isCircle(file, isGroup: true),
              [.photo, .video].contains(VideoMessage.kindOfName(name)),
              let text = MessageReplyHelper.plainBody(for: line) ?? line.messageText?.text,
              let words = ForwardHeaders.parseLine(text)?.words else {
            return false
        }
        return !words.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// KHANDAQ (15.12.2026, inbox #171): how the group shows the line `line` of the file `file`: the line over the file
    /// and the words of its caption, its author named as over a forward (shownForward).
    func shownLine(_ line: OCTMessageAbstract,
                   of file: OCTMessageAbstract) -> (line: String?, side: ForwardHeaders.Side, words: String) {
        let text = MessageReplyHelper.plainBody(for: line) ?? line.messageText?.text ?? ""
        let authorKey = AirGroupTranscript.authorKey(of: file).uppercased()
        return ForwardHeaders.shownLine(
            text,
            inSavedMessages: false,
            outgoing: file.isOutgoing(),
            authorName: AirGroupTranscript.authorName(of: file),
            authorLabel: authorKey.count == 64
                ? KhandaqNames.shownFallbackLabel(publicKey: authorKey, role: .member, language: NameDisplay.language) : "",
            withholdsAuthor: withholdsAuthor(of: file))
    }

    /// KHANDAQ (#iOS forward): one forwarded line at display. KHANDAQ (02.12.2026, inbox #113): by the rule of every
    /// client; a member by the name they gave themselves, or the label of their key when nobody confirmed them or they
    /// gave none, where an older client wrote its word for them over a message of their own; whom a header names in
    /// words, as it says, whoever's message it is (it named nobody, review of inbox #65). What the conversation and the
    /// preview of a long press in the list draw alike (PARITY MSG-19).
    static func shownForward(_ body: String, of message: OCTMessageAbstract, in chat: OCTChat,
                             groups: OCTSubmanagerGroups) -> String {
        let authorKey = AirGroupTranscript.authorKey(of: message).uppercased()
        return ForwardHeaders.shown(
            body,
            inSavedMessages: false,
            outgoing: message.isOutgoing(),
            authorName: AirGroupTranscript.authorName(of: message),
            authorLabel: authorKey.count == 64
                ? KhandaqNames.shownFallbackLabel(publicKey: authorKey, role: .member, language: NameDisplay.language) : "",
            withholdsAuthor: AirGroupTranscript.withholdsAuthor(of: message, in: chat, groups: groups))
    }
}

extension ChatGroupController: UITableViewDataSource {
    /// KHANDAQ (inbox #111): a row that stands for nothing of its own (a caption folded into its photo, the items of an
    /// album drawn by its entry) takes no part in Select: it has no height, and the mark of the row stood out of it,
    /// half a circle under the photo. Its message is picked with the one that draws it.
    func tableView(_ tableView: UITableView, canEditRowAt indexPath: IndexPath) -> Bool {
        // KHANDAQ (20.12.2026, main): nor does a system line of the group (who came, who left, the timer of
        // auto-delete), as a service line in a chat with a person: no menu, no Select, nothing to reply to. Android
        // picks none either. It took the mark of Select, and a tap on it picked it with the messages.
        // KHANDAQ (GRP-16 stage 3, rule 10): nor an event of a topic taken, a service line too.
        if let entry = messageEntryIfPresent(atDisplayIndex: indexPath.row), ForumTopicScreens.isServiceLine(entry.message) {
            return false
        }
        return !isFoldedRow(indexPath.row)
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        // KHANDAQ (inbox #53, 29.11.2026): the counter of an open search follows the rows the log shows.
        searchStepper.setNeedsRefresh()
        logReadMessageCount = logRows.count
        let rows = displayableRowCount()
        // KHANDAQ (task 48 D1): the rows the table takes now, and the newest of them that stands for itself. A row is
        // drawn from the managers, and so is a fold told (isFoldedRow): none is told once they went (cellForRowAt).
        if managersAreThere {
            rememberNewestStandingRow(of: rows)
        }
        return rows
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        // KHANDAQ (05.12.2026): a row is drawn from the managers (the author's name, whom a quote names), which the
        // screen holds weakly. A screen whose managers went (a logout, or one a test left behind) and that is laid out
        // all the same, by a notification of the keyboard, trapped on the groups manager: it draws no message then, as
        // it reads nothing else of them (mayHear, managersAreThere).
        guard managersAreThere else {
            return PortraitChatController.emptyRow()
        }
        guard let entry = messageEntryIfPresent(atDisplayIndex: indexPath.row) else {
            return rowGoneFromTheSource(of: tableView)
        }
        let cell = entryCell(entry, at: indexPath, in: tableView)
        // KHANDAQ (TF 143033): an action on the row finds its message again by this id (drawnEntry(of:)).
        noteDrawn(cell, as: entry.message.uniqueIdentifier)
        // KHANDAQ (inbox #172): a screen reader offers Who reacted where the row shows reactions.
        offerWhoReacted(on: cell)
        quickReactionRowDrawn(cell, drawn: entry.message)
        return cell
    }

    private func entryCell(_ entry: (message: OCTMessageAbstract, storageIndex: Int), at indexPath: IndexPath,
                           in tableView: UITableView) -> UITableViewCell {
        let message = entry.message
        // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a file of a member says when it was sent (shownDate), and
        // stands where it came; any other entry of a group says its dateInterval, as before.
        let dateText = timeFormatter.string(from: message.shownDate())
        let highlight = messageSearchQuery.isEmpty ? nil : messageSearchQuery

        // Telegram-style: a caption text merged into its file bubble has no row of its own.
        if isMergedCaptionEntry(atRow: indexPath.row) {
            return PortraitChatController.emptyRow()
        }

        if message.groupSystemMessage {
            // KHANDAQ (redesign stage 3, E13): a quiet line of the log, centred, in the third ink. KHANDAQ (owner,
            // 30.11.2026): the members it names open as the name over their entries does (AirSystemLineCell).
            return systemLineCell(for: message, at: indexPath, in: tableView)
        }
        // KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rule 10): an event of a topic taken is a service line in
        // the words of this device's language.
        if let line = ForumTopicScreens.eventLine(of: message, in: chat, groups: submanagerGroups) {
            return serviceLineCell(saying: line, at: indexPath, in: tableView)
        }

        if let messageFile = message.messageFile {
            // KHANDAQ (media albums): an album is one entry, at the row of its earliest item.
            if let album = albumLog.album(anchoredAt: message) {
                return albumCell(for: album, dateText: dateText, indexPath: indexPath)
            }
            let cell = fileCell(for: message, messageFile: messageFile, dateText: dateText, indexPath: indexPath)
            maybeLoadImageForCellAtPath(cell, indexPath: indexPath)
            return cell
        }

        // KHANDAQ (owner, 01.12.2026, bubbles): a bubble as in the conversation with one person, with the author in the
        // first one of a run, their tile at the last, and a fill of its own where it names you or is private.
        let cell = tableView.dequeueReusableCell(withIdentifier: AirEntryTextCell.staticReuseIdentifier, for: indexPath) as! AirEntryTextCell
        let model = AirEntryTextCellModel()
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the first part of a whole shows the words of the whole.
        let parsed = GroupMentionHelper.parse(GroupWholeShown.words(of: message))
        let body = parsed.bodyText
        // KHANDAQ (names, docs/NAMES.md §4): only a mention whose handle is the one this device makes for that key is
        // drawn and opens a member; any other "@…" stays plain text.
        let mentions = parsed.mentions.isEmpty ? [] : GroupMentionHelper.verified(parsed.mentions, handles: groupMentionHandles)
        model.mentions = mentions
        model.onMentionTap = { [weak self] key, source in
            self?.openMentioned(key: key, mentions: mentions, from: source)
        }
        model.privateNote = message.groupPrivateMessage ? privateNote(for: message) : nil
        if let location = LocationMessage.parse(body) {
            // Cross-platform: matches the Android "khandaq-location:" format.
            model.locationLatitude = location.latitude
            model.locationLongitude = location.longitude
            model.message = String(format: "%.5f, %.5f", location.latitude, location.longitude)
        }
        else {
            model.message = ChatGroupController.shownForward(body, of: message, in: chat, groups: submanagerGroups)
        }
        // KHANDAQ (wave 1, 30.11.2026, inbox #89): a quote of a message of ours names us "You"; another author is named
        // as this device names them (names, docs/NAMES.md §9).
        // KHANDAQ (01.12.2026): ours as found here, not by the tail.
        model.replyMeta = MessageReplyHelper.namedHere(deletedReplyTargets.marked(parsed.reply, of: message, in: messages),
                                                       in: replyHeadsChat(for: message),
                                                       ourReply: message.isOutgoing())
        attachReplyQuoteHandler(to: model, of: message, messages: messages)
        model.searchHighlight = highlight
        model.dateString = dateText
        model.dateSeparator = daySeparatorString(forDisplayIndex: indexPath.row)
        model.placeTitle = feedTitle(forDisplayIndex: indexPath.row)
        // KHANDAQ (ideas 1): the "Unread messages" band over the first unread message.
        model.unreadSeparator = unreadBand.marks(message.uniqueIdentifier)
        // KHANDAQ (inbox #172): with the faces of up to three who chose a reaction (facedChips).
        model.reactionChips = facedChips(ChatReactionsFormat.chips(from: message.reactionsJSON, hiding: hiddenKeys))
        // KHANDAQ (#208/#H2): «edited» is a small dim suffix drawn by the cell, not appended text.
        model.edited = message.edited
        model.timeText = dateText

        if message.isOutgoing() {
            model.isOutgoing = true
            // KHANDAQ (#208): own group text with a shared message_id is editable, not a location. KHANDAQ (28.11.2026): a
            // reply or a message that mentions members too, its markup kept (ChatMessageEditor), within 48 hours of
            // sending, and not a private message to one member (ChatMessageEditRules).
            model.canEdit = ChatMessageEditRules.canEditGroupMessage(message)
                && ForumTopicScreens.topicOfRow(message) == nil
            // KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, Not sent): a row of a caption of ours that did not go
            // with its file takes the mark of a message that failed while the switch of the fields is on.
            model.status = AirGroupTranscript.status(ofOwnText: message,
                                                     captionFieldsOn: submanagerGroups?.groupCaptionFieldsSend == true)
            if let id = message.uniqueIdentifier {
                model.previousStatus = groupStatusMemory[id]
                groupStatusMemory[id] = model.status
            }
        }
        // KHANDAQ (owner, 28.11.2026): a row the history brought without a signature over it is drawn as any other
        // row of its author: the line "Relayed from history, sender not verified" under it is gone, as every row
        // from a client that does not sign (the desktop) carried it. It still never notifies, and an author whose
        // signing key went stale is still not named (configureGroupEntry, KQ-03).
        configureGroupEntry(model, message: message, row: indexPath.row)

        // KHANDAQ (26.11.2026): a private message has a fill of its own, whatever it names.
        model.mentionsYou = !message.isOutgoing() && !message.groupPrivateMessage && groupMessageMentionsMe(parsed)

        cell.delegate = self
        cell.replySwipeDelegate = self
        cell.setupWithTheme(theme, model: model)
        cell.accessibilityHint = model.mentionsYou ? String(localized: "air_group_mentions_you") : nil
        return cell
    }
}

extension ChatGroupController: UITableViewDelegate {
    func scrollViewDidScroll(_ scrollView: UIScrollView) {
        // KHANDAQ (task 19 B): a look at what is seen once the log stands still for a moment.
        if scrollView === tableView {
            badgeJumps?.scheduleSeenCheck()
        }
        let offset = scrollView.contentOffset.y
        if offset > scrollView.contentSize.height - scrollView.frame.size.height * 2 {
            // KHANDAQ (task 48): told by the log as the screen holds it; more of it loaded is read as it is now.
            if visibleMessages < logRows.count {
                visibleMessages = min(visibleMessages + Constants.MessagesPortionSize, logRows.count)
                tableView.reloadData()
            }
        }

        // KHANDAQ (inbox #123): what came below and now stands seen is new no more; a place put back is the person's
        // to move from now on.
        seeNewBelow()
        if scrollView.isTracking {
            resumeHeld = nil
        }
        updateScrollDownButton()

        // KHANDAQ (inbox #178): the day of the topmost message, only while the person moves the log: opening the group,
        // a new message, a jump or a layout pass move it as well, and the plate would flash for nothing.
        if scrollView === tableView {
            floatingDay.logMoved(day: floatingDayWords(), byThePerson: scrollView.isDragging || scrollView.isDecelerating)
        }
    }

    /// KHANDAQ (inbox #178): the words of the day of the topmost message on screen, as its day mark in the log writes
    /// them (dayWords); nil while the log shows none. A row the table still holds after its message went reads nothing
    /// (TF 143032).
    func floatingDayWords() -> String? {
        guard let row = AirFloatingDay.topmostRow(of: tableView, in: view),
              let entry = messageEntryIfPresent(atDisplayIndex: row) else {
            return nil
        }
        return dayWords(of: entry.message)
    }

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

    /// KHANDAQ (#93-task): show the jump-to-latest button whenever the newest row is off-screen.
    /// Treat an empty chat (no rows) as already-at-bottom so the button stays hidden and can't crash.
    /// KHANDAQ (29.11.2026, the way back from a quote): and while there is a reply to go back to, under its name.
    func updateScrollDownButton() {
        let returns = !replyReturns.isEmpty
        if returns != scrollDownButtonGoesBack {
            scrollDownButtonGoesBack = returns
            scrollDownButton.accessibilityLabel = String(localized: returns ? "air_chat_back_to_reply" : "air_chat_jump_latest")
        }
        // KHANDAQ (inbox #123): not while the log shows something else than the group: Select, a search that filters
        // it (DESIGN-resume-position.md section 6). Its count follows it.
        let target: CGFloat = (isNewestRowShown && !returns) || downButtonHidden ? 0.0 : 1.0
        if scrollDownButton.alpha != target {
            UIView.animate(withDuration: 0.2) { self.scrollDownButton.alpha = target }
        }
        showNewBelow(buttonShown: target > 0)
    }

    fileprivate var isNewestRowShown: Bool {
        // KHANDAQ (task 48 D1): told from the table's rows alone (newestStandingRow, taken again as the table reads its
        // rows anew, at its count of them), the log not read. Read here, a log that a write had moved on ran its whole
        // query again: at each text that came into a group, as it was heard.
        return tableView.showsNewestRow { $0 < newestStandingRow }
    }

    /// KHANDAQ (task 48 D1): the table holds `rows` rows of the log: the newest of them that stands for itself, the
    /// rows before it folded into the entry under them (an album's items, a caption, the line of a forwarded file).
    fileprivate func rememberNewestStandingRow(of rows: Int) {
        var newest = 0
        while newest < rows - 1, isFoldedRow(newest) {
            newest += 1
        }
        newestStandingRow = newest
    }

    /// KHANDAQ (media albums): the row stands for nothing of its own: an album's entry or a photo's draws it.
    fileprivate func isFoldedRow(_ row: Int) -> Bool {
        // KHANDAQ (TF 143032): the rows are the table's, which may be told of a change of the source a turn later.
        return isMergedCaptionEntry(atRow: row)
    }

    /// KHANDAQ (29.11.2026, the way back from a quote): the person scrolled to the newest message: nothing to go back to.
    fileprivate func letReplyReturnsGoAtTheNewest() {
        guard !replyReturns.isEmpty, isNewestRowShown else {
            return
        }
        replyReturns.clear()
        updateScrollDownButton()
    }

    // KHANDAQ (#119): reload + jump to the newest message when WE just sent it (Telegram-style).
    /// A change of the log, as its notification gives it: noted now, put on the screen at the next frame with every
    /// other change that comes before it (KHANDAQ, inbox #118).
    func handleMessagesChange(_ change: ResultsChange<OCTMessageAbstract>, heard rows: GroupLogRows? = nil) {
        // KHANDAQ (GRP-16, task 48): a change with no row deleted, put in or changed leaves the log and its screen as
        // they are: its frame read the log again, reloaded the table and drew each row again, which reads the log. A
        // write of the profile that touched no row of the log, as each of the walk of the rows of a group stored before
        // its label, tells the screen nothing today; none such may cost it a frame.
        if case .update(_, let deletions, let insertions, let modifications) = change,
           deletions.isEmpty, insertions.isEmpty, modifications.isEmpty {
            return
        }
        // KHANDAQ (task 48): the log as `change` left it: as its notification gave it (`rows`), read in it; read now
        // when none did, as for a change handed here alone.
        if let rows = rows {
            logRows = rows
        }
        else {
            readLogAsItIsNow()
        }
        // KHANDAQ (task 48 A): what it may do to the albums and lines of the feed, no row read.
        albumGate.note(change)
        // KHANDAQ (inbox #110): a message deleted, here or by its author, takes its pin with it.
        if case .update(_, let deletions, _, _) = change, !deletions.isEmpty {
            logChangesTookADeletion = true
        }
        noteWhatCame(change)
        sayWhatCame(change)
        // The first list of the log goes on the screen as it is heard: nothing moves yet, and what opens the screen
        // (the band of what was not read, a search) stands on it. So does a message of ours that just came into it:
        // a send answers at once, the log brought down to it.
        if case .initial = change {
            // The table read this list as the screen loaded, unless a message came or went since: it is read again only
            // then. A reload as the list came undid a jump made meanwhile, to a quoted message or a search hit: its
            // scroll ended short, the rows on its way back at their estimated heights (KHANDAQ, inbox #118).
            applyLogChanges(readAgain: logReadMessageCount != logRows.count)
            return
        }
        if case .update(_, _, let insertions, _) = change, insertions.contains(0), hasOwnMessageToBringDown() {
            applyLogChanges()
            return
        }
        guard logFrame == nil else {
            return
        }
        let frame = CADisplayLink(target: LogFrameTarget(self), selector: #selector(LogFrameTarget.step))
        frame.add(to: .main, forMode: .commonModes)
        logFrame = frame
    }

    /// The changes of the log noted since it was last put on the screen, on it at once: the log read again and moved
    /// once, your own message brought up, the band of what was missed. KHANDAQ (inbox #118).
    func applyLogChanges(readAgain: Bool = true) {
        logFrame?.invalidate()
        logFrame = nil
        // KHANDAQ (task 48 D1): the rows that came at the top since the log last went on the screen, read once, before
        // the table takes them: the end of the log was in view or not as the person saw it.
        noteTopArrivals()
        // KHANDAQ (inbox #10, 27.11): a removal among them may be quoted by a reply on screen.
        deletedReplyTargets.reset()
        if logChangesTookADeletion {
            logChangesTookADeletion = false
            refreshPinnedBanner()
        }
        refreshAlbumLogIfChanged()
        if readAgain {
            tableView?.reloadData()
            logReadings += 1
        }
        // KHANDAQ (task 48 D1): the rows of the table may be others now, and so may the albums and lines that fold
        // them, read again without the rows (readAgain false).
        rememberNewestStandingRow(of: displayableRowCount())
        logApplications += 1
        scrollToNewestIfOwnOutgoing()
        arrivals.moveLog(tableView, flipped: true) { [weak self] row in
            self?.messageEntryIfPresent(atDisplayIndex: row)?.message.uniqueIdentifier
        }
        // KHANDAQ (02.12.2026, inbox #104): what came while the group was off the screen, or comes while what was
        // missed may, takes the line.
        absenceMark.messagesChanged()
        // KHANDAQ (35b): last of all, a video asked for that is all here now is said to be.
        videosAskedFor.heard(submanagerObjects, from: tableView) { bubbleIsOnScreen($0) }
    }

    /// KHANDAQ (task 48 D1): what `change` brought, as it is heard. Rows that only came at the top of the log are
    /// counted, the log not read: their frame reads them (topArrivals, applyLogChanges). A change that removed rows, or
    /// brought one at the top with others lower down, or among the rows that wait, is noted at once with them, the log
    /// read, as before; one lower down than they are leaves them where they are.
    private func noteWhatCame(_ change: ResultsChange<OCTMessageAbstract>) {
        guard case .update(_, let deletions, let insertions, _) = change else {
            return
        }
        // Off the screen nothing is noted, as before.
        guard view.window != nil else {
            topArrivals = LogTopArrivals()
            return
        }
        if deletions.isEmpty, let run = LogTopArrivals.run(of: insertions) {
            topArrivals.add(run)
            return
        }
        if deletions.isEmpty, !insertions.contains(where: { $0 < max(1, topArrivals.count) }) {
            return
        }
        let waiting = topArrivals.rows(after: deletions, insertions: insertions)
        topArrivals = LogTopArrivals()
        guard !waiting.isEmpty || insertions.contains(0) else {
            return
        }
        changeReadings += 1
        noteArrived(waiting)
        noteArrival(change)
        noteNewBelow(change)
    }

    /// KHANDAQ (APP-13 i14): the group is in front for what VoiceOver is told of it by itself: on the screen in its
    /// window, with no other screen over it (absenceCovered).
    fileprivate var speechInFront: Bool {
        return managersAreThere && !chat.isInvalidated && isConversationOnScreen && isViewLoaded && view.window != nil
            && !absenceCovered
    }

    /**
     KHANDAQ (APP-13 i14, docs/SPOKEN.md section 6; Android's GroupMessageListFragment.add_message and AirChatSpeech,
     A-10): a member's message that came into the group in front is told to VoiceOver, the newest of `change` that
     speaks, after what VoiceOver says: who wrote it and the start of its words, as the group's row in the list says
     them, found in the log as its notification gave it (logRow). What was missed is told by its line ("Unread
     messages"), and the words are read only while VoiceOver runs. It came in silence.
     */
    private func sayWhatCame(_ change: ResultsChange<OCTMessageAbstract>) {
        guard case .update(_, _, let insertions, _) = change, !insertions.isEmpty, AirChatSpeech.listening(),
              let tableView = tableView, speech.isOpen(tableView), !absenceMark.holdsWhatComes else {
            return
        }
        for index in insertions {
            guard let message = logRow(index), AirChatSpeech.speaks(message, in: chat) else {
                continue
            }
            let author = ChatListContent.previewAuthor(of: message, shownAsMessage: true) {
                submanagerGroups?.isGroupMessageAttributable($0, in: chat) ?? false
            }
            speech.came(AirChatSpeech.words(author: author, line: ChatListContent.line(of: message, in: chat)),
                        from: tableView)
            return
        }
    }

    /// KHANDAQ (task 48 D1): the rows that came at the top and waited for the frame, read now.
    private func noteTopArrivals() {
        guard !topArrivals.isEmpty else {
            return
        }
        let waiting = topArrivals.rows()
        topArrivals = LogTopArrivals()
        guard view.window != nil else {
            return
        }
        noteArrived(waiting)
    }

    /// KHANDAQ (task 48 D1): the rows that came at the top, read where `rows` puts them, as when each was heard: while
    /// the end of the log is in view the newest each change brought comes in (noteArrival), and while it is not, those
    /// of others are new below (noteNewBelow).
    private func noteArrived(_ rows: [LogTopArrivals.Row]) {
        guard !rows.isEmpty else {
            return
        }
        guard isNewestRowShown else {
            for row in rows {
                if let message = logRow(row.index), !message.isOutgoing(), !ForumTopicScreens.isServiceLine(message),
                   let id = message.uniqueIdentifier {
                    newBelow.insert(id)
                }
            }
            updateScrollDownButton()
            return
        }
        for row in rows where row.isNewestOfItsChange {
            if let message = logRow(row.index), let id = message.uniqueIdentifier {
                arrivals.add(id: id, fromField: message.isOutgoing())
                arrivalsNoted += 1
            }
        }
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): the newest message of `change` comes in, while the end of the log is in view.
    private func noteArrival(_ change: ResultsChange<OCTMessageAbstract>) {
        guard case .update(_, _, let insertions, _) = change, insertions.contains(0), view.window != nil, isNewestRowShown,
              let newest = logRow(0), let id = newest.uniqueIdentifier else {
            return
        }
        arrivals.add(id: id, fromField: newest.isOutgoing())
        arrivalsNoted += 1
    }

    /// The newest message is ours and the log has not been brought down to it yet (scrollToNewestIfOwnOutgoing).
    /// KHANDAQ (task 48 D1): the chat's last message, a link of it and no query, says first whether the newest may be
    /// ours: the log is read only for one of ours not brought down to yet. A chat that knows no last message is read,
    /// as before.
    private func hasOwnMessageToBringDown() -> Bool {
        if !chat.isInvalidated, let last = chat.lastMessage,
           !last.isOutgoing() || last.uniqueIdentifier == lastAutoScrolledOutgoingId {
            return false
        }
        changeReadings += 1
        guard let newest = logRow(0), newest.isOutgoing() else {
            return false
        }
        return newest.uniqueIdentifier != lastAutoScrolledOutgoingId
    }

    func scrollToNewestIfOwnOutgoing() {
        // KHANDAQ (task 48): the newest row of the log as the screen holds it.
        guard let newest = logRow(0) else {
            return
        }
        guard newest.isOutgoing() else {
            return
        }
        let id = newest.uniqueIdentifier
        guard id != lastAutoScrolledOutgoingId else {
            return
        }
        lastAutoScrolledOutgoingId = id
        // KHANDAQ (29.11.2026, the way back from a quote): a message sent ends the way back.
        replyReturns.clear()
        // KHANDAQ (02.12.2026, inbox #104): and what was missed: from here on what comes is seen as it comes.
        absenceMark.touched()
        updateScrollDownButton()
        scrollToNewestMessage()
    }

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

    @objc func scrollDownButtonPressed() {
        // KHANDAQ (inbox #123): the log is moved on purpose: a place put back is held no more.
        resumeHeld = nil
        // KHANDAQ (29.11.2026, the way back from a quote, as in Telegram): back to the last reply whose quote was
        // tapped first, then to the newest message.
        let returned = replyController.returnToReply(from: replyReturns,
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
        if !returned {
            scrollToNewestMessage()
        }
        updateScrollDownButton()
    }

    // KHANDAQ (#15): file/media cells don't self-size in height (the movable-content cell hierarchy
    // breaks automatic-dimension for them — the row stays at the estimate and the square preview box
    // is squashed to a strip). Give inline image/video bubbles an explicit aspect-ratio height; let
    // everything else keep automatic sizing.
    /// KHANDAQ (#99): day-separator label for the row that begins a calendar day's block (its oldest
    /// message). nil mid-day or while searching. Mirrors ChatPrivateController.daySeparatorString.
    func daySeparatorString(forDisplayIndex row: Int) -> String? {
        // KHANDAQ (task 48): a row that went since the log was heard has none.
        guard row >= 0, row < displayableRowCount(),
              let message = messageEntryIfPresent(atDisplayIndex: row)?.message else {
            return nil
        }
        let calendar = Calendar.current
        // System messages don't carry a ChatMovableDateCell, so never anchor a separator on them. KHANDAQ (GRP-16 stage 3):
        // nor the events of topics taken, drawn as they are.
        if ForumTopicScreens.isServiceLine(message) {
            return nil
        }
        let day = calendar.startOfDay(for: message.date())
        let nextRow = row + 1
        if nextRow < displayableRowCount(), let older = messageEntryIfPresent(atDisplayIndex: nextRow)?.message {
            if calendar.startOfDay(for: older.date()) == day {
                return nil
            }
        }
        return dayWords(of: message)
    }

    /// The words of the day `message` was written on, as the day marks of the log and the floating day (inbox #178)
    /// write them. KHANDAQ (09.12.2026): our words for today and yesterday where the locale has none (relativeString).
    func dayWords(of message: OCTMessageAbstract) -> String {
        return daySeparatorFormatter.relativeString(from: message.date())
    }

    /// KHANDAQ (task 48): a row's height as it was shown, or as its words take it (AirRowHeights), so the log lays out
    /// the rows its screen holds and not those one guess for all puts there.
    func tableView(_ tableView: UITableView, estimatedHeightForRowAt indexPath: IndexPath) -> CGFloat {
        return rowHeights.height(ofRow: indexPath.row, in: tableView) {
            self.messageEntryIfPresent(atDisplayIndex: indexPath.row)?.message
        }
    }

    func tableView(_ tableView: UITableView, heightForRowAt indexPath: IndexPath) -> CGFloat {
        // KHANDAQ (TF 143032): a row the source no longer has takes no room until the table is told (cellForRowAt).
        guard messageEntryIfPresent(atDisplayIndex: indexPath.row) != nil else {
            return 0.0
        }
        if isMergedCaptionEntry(atRow: indexPath.row) {
            return 0.0
        }

        // KHANDAQ (redesign stage 3, E8): a photo or video entry sizes itself like every other row; its
        // preview box has its size from the file before the image loads (prepareGroupFileCell).
        return UITableViewAutomaticDimension
    }

    /// The size of the preview of a photo or a video that can be shown inline: ours, or theirs once it
    /// is here. Of any size (0.2.61): the preview reads one frame or a downsampled photo, never the whole
    /// file, and a video of 20 MB or more had been a bare file row instead.
    func inlinePreviewSize(for message: OCTMessageAbstract) -> CGSize? {
        guard let messageFile = message.messageFile,
              message.isOutgoing() || messageFile.fileType == .ready,
              KhandaqCommunity.fileHold(of: message, in: chat) == .none,
              let file = messageFile.filePath() else {
            return nil
        }
        return inlineMediaSize(forFileAt: file, messageFile: messageFile)
    }

    /// Pixel size of an inline photo/video, or nil if the file isn't displayable media. Falls back to a
    /// direct header read when the UTI/extension is missing (e.g. a received file with no extension), so a
    /// downloaded video on the RECEIVER side gets the same aspect-ratio bubble as the sender's.
    func inlineMediaSize(forFileAt file: String, messageFile: OCTMessageFile) -> CGSize? {
        let uti = inferredFileUTI(for: messageFile)

        // CRITICAL (real-device crash): voice/audio is never inline pixel media — bail before any probe.
        // heightForRowAt runs on the MAIN thread; the old fallback ran AVURLAsset.tracks per voice (.m4a)
        // cell, which blocks/hangs on iOS 26 → watchdog kill in any chat with voice notes.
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
    /// where isCaption is never set, so the caption used to render as a standalone text bubble under the
    /// media — inferred by adjacency: a plain text immediately newer than the file, same sender &
    /// direction, within 5s, that is not a system or shared-location message. KHANDAQ (01.12.2026): in both cases
    /// the author of the file wrote it, and somebody confirmed that author (captionAuthor(of:)). It went by the number of
    /// the author and the time, so a line the history brought with another member's key and the second of their photo
    /// stood under that photo as theirs, without "Author not confirmed". KHANDAQ (GRP-29, rule 6): or both name nobody
    /// and claim one key through the member that relayed both.
    func isCaption(_ caption: OCTMessageAbstract, forFile file: OCTMessageAbstract) -> Bool {
        // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a file forwarded with its line takes its
        // caption from the line, never from another text after it, and the line of a file is no other picture's.
        if ForwardLine.saysALineFollows(file.messageFile?.groupMsgIdHashHex) {
            return lineLog.line(of: file)?.uniqueIdentifier == caption.uniqueIdentifier && isPictureLine(caption)
        }
        if lineLog.hides(caption) {
            return false
        }
        // Set on a text of ours alone, as it goes out (markMessageAsCaption:): its photo is ours.
        if caption.isCaption {
            return isByTheAuthor(of: file, caption: caption)
        }
        guard caption.messageFile == nil,
              !ForumTopicScreens.isServiceLine(caption),
              // KHANDAQ (26.11.2026): a private message is never the caption of a file sent to the group.
              !caption.groupPrivateMessage,
              let text = caption.messageText?.text, !text.isEmpty,
              caption.isOutgoing() == file.isOutgoing(),
              LocationMessage.parse(GroupMentionHelper.parse(text).bodyText) == nil,
              // KHANDAQ (inbox #153, docs/DESIGN-forward-multi.md section 5): nor is a text forwarded right after a
              // picture its caption.
              ForwardHeaders.parse(MessageReplyHelper.plainBody(for: caption) ?? text) == nil else {
            return false
        }
        let delta = caption.dateInterval - file.dateInterval
        return delta >= 0 && delta <= 5.0 && isByTheAuthor(of: file, caption: caption)
    }

    /// Whether the author of `file` wrote `caption`, and nothing leaves that author unconfirmed.
    private func isByTheAuthor(of file: OCTMessageAbstract, caption: OCTMessageAbstract) -> Bool {
        guard let author = captionAuthor(of: file) else {
            return false
        }
        return captionAuthor(of: caption) == author
    }

    /// KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 6): a picture and words that both name
    /// nobody go by the key they claim through the member that relayed both (MediaAlbumLog.captionAuthor), as an album
    /// groups its items; a row that names its author and one that names nobody never are one.
    private func captionAuthor(of message: OCTMessageAbstract) -> String? {
        return MediaAlbumLog.captionAuthor(of: message, withheld: withholdsAuthor)
    }

    /// Whether `message` names nobody in this group where it would name a member.
    func withholdsAuthor(of message: OCTMessageAbstract) -> Bool {
        return AirGroupTranscript.withholdsAuthor(of: message, in: chat, groups: submanagerGroups)
    }

    /// KHANDAQ (#122): true only if the file message is actually rendered inline (downloaded/ready,
    /// recognized media) — mirrors the heightForRowAt gate. A caption is
    /// merged into its file ONLY when this holds; otherwise it would vanish behind a failed/generic-file
    /// bubble.
    func isFileDisplayedInline(_ fileMessage: OCTMessageAbstract) -> Bool {
        // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.1): a photo or a video of theirs before its bytes stands in
        // its box, and its caption under it, as under a picture.
        if let messageFile = fileMessage.messageFile, !fileMessage.isOutgoing(), messageFile.fileType != .ready,
           KhandaqCommunity.fileHold(of: fileMessage, in: chat) == .none,
           !VoiceMessageHelper.isVoiceMessage(fileName: messageFile.fileName, filePath: nil),
           LargeFileRules.boxBeforeShape(of: LargeFileRules.kindBeforeBytes(of: messageFile.fileName)) != nil {
            return true
        }
        guard let messageFile = fileMessage.messageFile,
              fileMessage.isOutgoing() || messageFile.fileType == .ready,
              KhandaqCommunity.fileHold(of: fileMessage, in: chat) == .none,
              let path = messageFile.filePath(),
              inlineMediaSize(forFileAt: path, messageFile: messageFile) != nil else {
            return false
        }
        return true
    }

    func captionMessage(forFileAtStorageIndex storageIndex: Int) -> OCTMessageAbstract? {
        let messages = self.messages
        return captionMessage(forFileAt: storageIndex, of: messages.count) { messages.object(at: $0) }
    }

    /// KHANDAQ (task 48): the caption of the file at the row `row` of the log as the screen holds it (logRows), its
    /// rows found by their ids.
    func captionMessage(forFileAtRow row: Int) -> OCTMessageAbstract? {
        return captionMessage(forFileAt: row, of: logRows.count) { self.logRow($0) }
    }

    /// The caption of the file at `index` of a log of `count` rows, `row` giving each of them.
    private func captionMessage(forFileAt index: Int, of count: Int,
                                row: (Int) -> OCTMessageAbstract?) -> OCTMessageAbstract? {
        guard index >= 0, index < count, let file = row(index) else {
            return nil
        }
        // KHANDAQ (media albums): the caption of an album is the album's (MediaAlbumLog), at its anchor.
        if let album = albumLog.album(containing: file) {
            return album.anchor.uniqueIdentifier == file.uniqueIdentifier ? album.caption : nil
        }
        // KHANDAQ (15.12.2026, inbox #171): a forwarded photo or video, the words of its line.
        if let line = lineLog.line(of: file) {
            return isPictureLine(line) ? line : nil
        }
        // KHANDAQ (task 26): a circle has no caption; the text after it is a message of its own.
        guard file.messageFile != nil, !VideoMessage.isCircle(file, isGroup: true), isFileDisplayedInline(file) else {
            return nil
        }
        let captionIndex = index - 1
        guard captionIndex >= 0, let caption = row(captionIndex) else {
            return nil
        }
        guard let text = caption.messageText?.text, !text.isEmpty,
              isCaption(caption, forFile: file) else {
            return nil
        }
        return caption
    }

    /// True if the message at `storageIndex` is a caption merged into its file (no own row).
    func isMergedCaptionRow(storageIndex: Int) -> Bool {
        let messages = self.messages
        return isMergedCaption(at: storageIndex, of: messages.count) { messages.object(at: $0) }
    }

    /// KHANDAQ (task 48): whether the row `row` of the log as the screen holds it (logRows) is a caption merged into
    /// its file, its rows found by their ids: the table's rows are told by it, no query of the log run for them.
    func isMergedCaptionEntry(atRow row: Int) -> Bool {
        return isMergedCaption(at: row, of: logRows.count) { self.logRow($0) }
    }

    /// Whether the message at `index` of a log of `count` rows, `row` giving each of them, is a caption merged into its
    /// file.
    private func isMergedCaption(at index: Int, of count: Int, row: (Int) -> OCTMessageAbstract?) -> Bool {
        guard index >= 0, index < count, let message = row(index) else {
            return false
        }
        // KHANDAQ (media albums): the rows an album draws in its entry have none of their own.
        // KHANDAQ (15.12.2026, inbox #171): nor does the line of a forwarded file, which its file draws.
        if albumLog.hides(message) || lineLog.hides(message) {
            return true
        }
        guard message.messageText?.text?.isEmpty == false else {
            return false
        }
        let fileIndex = index + 1
        guard fileIndex < count, let file = row(fileIndex) else {
            return false
        }
        // An album's item is captioned by the album's caption alone.
        if albumLog.takes(file) {
            return false
        }
        // KHANDAQ (task 26): a circle has no caption.
        if VideoMessage.isCircle(file, isGroup: true) {
            return false
        }
        // KHANDAQ (#122): merge only if the file is actually shown inline; otherwise show the caption as
        // a normal message instead of hiding it behind a failed/generic-file bubble.
        return file.messageFile != nil && isCaption(message, forFile: file) && isFileDisplayedInline(file)
    }

    func tableView(_ tableView: UITableView, willDisplay cell: UITableViewCell, forRowAt indexPath: IndexPath) {
        // KHANDAQ (#15): the table is vertically flipped to put newest at the bottom; flip each cell
        // back so its content is upright.
        cell.transform = tableView.transform
        markIfPicked(cell, at: indexPath, in: tableView)
        guard let entry = messageEntryIfPresent(atDisplayIndex: indexPath.row) else {
            return
        }
        arrivals.show(cell, in: tableView, flipped: true, id: entry.message.uniqueIdentifier)
        rowHeights.note(cell.bounds.height, of: entry.message.uniqueIdentifier, in: tableView)
        maybeLoadImageForCellAtPath(cell, indexPath: indexPath)
        (cell as? ChatGenericFileCell)?.displayChanged(true)
    }

    /// KHANDAQ (task 14, part 2): a file under way off screen runs no clock (AirTransferLine). KHANDAQ (task 48): the
    /// row keeps the height it goes off the screen at.
    func tableView(_ tableView: UITableView, didEndDisplaying cell: UITableViewCell, forRowAt indexPath: IndexPath) {
        rowHeights.note(cell.bounds.height, of: drawnMessageId(of: cell), in: tableView)
        (cell as? ChatGenericFileCell)?.displayChanged(false)
    }

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        if tableView.isEditing {
            // KHANDAQ (TF 143033): Delete and Copy act on the messages picked, not on the rows marked.
            pickRow(at: indexPath, of: tableView)
            return
        }

        tableView.deselectRow(at: indexPath, animated: true)
    }

    func tableView(_ tableView: UITableView, didDeselectRowAt indexPath: IndexPath) {
        unpickRow(at: indexPath, of: tableView)
        // KHANDAQ (redesign v2, C06-group Select): taking back the last message picked ends Select, as in a person's
        // chat, the list (CNT-07) and Android's action mode.
        if tableView.isEditing && pickedMessageIds.isEmpty {
            toggleTableViewEditing(false, animated: true)
        }
    }

    func tableView(_ tableView: UITableView, shouldShowMenuForRowAt indexPath: IndexPath) -> Bool {
        // KHANDAQ (#iOS longpress): on iOS 13+ the unified Telegram popup (reaction bar + action card in
        // ONE presentation, via the long-press recognizer) is the only menu — suppress the legacy
        // horizontal UIMenuController here so reactions never surface separately from the actions.
        if #available(iOS 13.0, *) {
            return false
        }
        guard !tableView.isEditing else {
            return false
        }

        let message = messageEntry(atDisplayIndex: indexPath.row).message
        guard !ForumTopicScreens.isServiceLine(message) else {
            return false
        }
        guard message.messageText != nil || message.messageFile != nil else {
            return false
        }

        guard let editable = tableView.cellForRow(at: indexPath) as? ChatEditable else {
            return false
        }

        return editable.shouldShowMenu()
    }

    func tableView(_ tableView: UITableView, canPerformAction action: Selector, forRowAt indexPath: IndexPath, withSender sender: Any?) -> Bool {
        guard let cell = tableView.cellForRow(at: indexPath) as? ChatMovableDateCell else {
            return false
        }

        return cell.isMenuActionSupportedByCell(action)
    }

    func tableView(_ tableView: UITableView, performAction action: Selector, forRowAt indexPath: IndexPath, withSender sender: Any?) {
    }

    // KHANDAQ (#G5 reaction-row): groups use the custom unified popup (longPressOnGroupTable →
    // presentGroupContextPopup: reaction bar + action list together), same as 1:1. The system menu
    // can't host a reaction row, so return nil here to avoid a double menu on the same long-press.
    @available(iOS 13.0, *)
    func tableView(_ tableView: UITableView, contextMenuConfigurationForRowAt indexPath: IndexPath, point: CGPoint) -> UIContextMenuConfiguration? {
        return nil
    }

}

// KHANDAQ (inbox #106, task 14; decision X-5): the actions of a file of a member, which its entry and the cells of an
// album take, and which the tests drive.
extension ChatGroupController {
    /// Download again of a file of a member: its sender is asked for it (docs/LARGE-FILES.md section 5, Retry). KHANDAQ
    /// (decision X-5): in Khandaq Community (`community`) the tap makes the file the person's, so it never waits for Show.
    static func memberFileFetch(_ message: OCTMessageAbstract, groups: OCTSubmanagerGroups,
                                community: Bool = false) -> () -> Void {
        return { [weak groups] in
            // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): only with room for it here; without, it waits and says
            // the room it needs.
            if let file = message.messageFile,
               let words = AirFileLimits.noRoomText(name: file.fileName, sizeBytes: file.fileSize) {
                AirFileLimits.sayOverTheScreen(words)
                return
            }
            if community {
                KhandaqCommunity.markAsked(message)
            }
            do {
                try groups?.fetchGroupFile(forMessage: message)
            }
            catch let error as NSError {
                handleErrorWithType(.acceptIncomingFile, error: error)
            }
        }
    }

    /// KHANDAQ (inbox #106, task 14): Accept and Decline on a file of a member that waits for a tap, Cancel on one that
    /// comes, Download again on one that stopped, was declined or was cancelled.
    static func offerMemberFileActions(_ model: ChatGenericFileCellModel,
                                       message: OCTMessageAbstract,
                                       groups: OCTSubmanagerGroups,
                                       community: Bool = false) {
        guard let file = message.messageFile else {
            return
        }
        let fetch = memberFileFetch(message, groups: groups, community: community)
        let stop: () -> Void = { [weak groups] in
            do {
                try groups?.stopGroupFile(forMessage: message)
            }
            catch let error as NSError {
                handleErrorWithType(.cancelFileTransfer, error: error)
            }
        }
        switch file.fileType {
            case .waitingConfirmation:
                model.startLoadingHandle = fetch
                model.cancelHandle = stop
            case .loading:
                model.cancelHandle = stop
            case .canceled:
                model.retryHandle = fetch
            default:
                break
        }
    }
}

private extension ChatGroupController {
    func fileCell(for message: OCTMessageAbstract,
                  messageFile: OCTMessageFile,
                  dateText: String,
                  indexPath: IndexPath) -> UITableViewCell {
        let incoming = !message.isOutgoing()
        let cell: ChatGenericFileCell
        // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a circle is a round tile of its own.
        let circleMs = VideoMessage.circleMs(of: message, isGroup: true)

        if circleMs != nil {
            cell = tableView.dequeueReusableCell(withIdentifier: ChatCircleCell.staticReuseIdentifier, for: indexPath) as! ChatCircleCell
        }
        else if incoming {
            cell = tableView.dequeueReusableCell(withIdentifier: ChatIncomingFileCell.staticReuseIdentifier, for: indexPath) as! ChatIncomingFileCell
        }
        else {
            cell = tableView.dequeueReusableCell(withIdentifier: ChatOutgoingFileCell.staticReuseIdentifier, for: indexPath) as! ChatOutgoingFileCell
        }

        let model: ChatGenericFileCellModel
        if incoming {
            model = ChatIncomingFileCellModel()
        }
        else {
            let outgoingModel = ChatOutgoingFileCellModel()
            outgoingModel.delivered = messageFile.isDelivered || messageFile.groupSyncConfirmations > 0
            model = outgoingModel
        }

        prepareGroupFileCell(cell, andModel: model, withMessage: message, atRow: indexPath.row)
        if let ms = circleMs {
            model.circleMs = ms
            // Khandaq Community: a file of another member waits for the tap before anything of it is read.
            model.circlePath = KhandaqCommunity.fileHold(of: message, in: chat) == .none ? VideoMessage.playablePath(of: message) : nil
            model.caption = nil
            // KHANDAQ (#820): nothing acts once the group's managers went.
            model.guardHandles { [weak self] in
                self?.managersAreThere == true
            }
        }
        if ChatGroupController.waitsHere(message) {
            ChatGroupController.waitForOwnNode(model, ownNode: AirSelfNetwork.state)
        }

        // KHANDAQ (inbox #185): a tap on "edited" under the caption and one on a chip of a reaction go through it.
        cell.delegate = self
        // KHANDAQ (#209): swipe-to-reply on group media/voice bubbles (delegate was text-only).
        cell.replySwipeDelegate = self

        // KHANDAQ (redesign stage 3, E8): the author goes over the entry as over a text, by the same
        // rule (KQ-03): a file record never carries a signature, so a stale-key author's file is named
        // as unconfirmed, never as somebody.
        model.dateString = dateText
        model.timeText = dateText
        model.dateSeparator = daySeparatorString(forDisplayIndex: indexPath.row)
        model.placeTitle = feedTitle(forDisplayIndex: indexPath.row)
        model.unreadSeparator = unreadBand.marks(message.uniqueIdentifier)
        configureGroupEntry(model, message: message, row: indexPath.row)

        cell.setupWithTheme(theme, model: model)

        // KHANDAQ (0.2.57, SPEC-community item 6): a file that waits for Accept has no bar; one still coming has
        // (task 24).
        let waits = KhandaqCommunity.fileHold(of: message, in: chat).hidesTransfer

        if !waits && messageFile.fileType == .loading && messageFile.groupTransferProgress > 0 {
            cell.updateProgress(CGFloat(messageFile.groupTransferProgress))
        }

        if !waits && messageFile.fileType == .loading {
            let bridge = ChatGroupProgressBridge()
            cell.progressObject = bridge
            bridge.observe(message)
        }

        return cell
    }

    /// KHANDAQ (task 48): `row`, the row of the log as the screen holds it (logRows) that the file stands at; a tile
    /// of an album gives none, and its row is found there by the id of its message.
    func prepareGroupFileCell(_ cell: ChatGenericFileCell,
                              andModel model: ChatGenericFileCellModel,
                              withMessage message: OCTMessageAbstract,
                              atRow row: Int? = nil) {
        cell.progressObject = nil

        guard let messageFile = message.messageFile else {
            return
        }
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a member's row of the history drawn,
        // in its own entry, an album or a voice message, may come by itself now (groupFileRowDrawn:).
        if !message.isOutgoing() {
            submanagerGroups?.groupFileRowDrawn(message)
        }
        // KHANDAQ (0.2.57, SPEC-community item 6): a file of someone else in Khandaq Community that waits for
        // Accept is not opened by any parser before the tap, the player that reads a voice's length included.
        let hold = KhandaqCommunity.fileHold(of: message, in: chat)

        // KHANDAQ (names, docs/NAMES.md §8): the name shown is display-safe.
        model.fileName = NameDisplay.fileName(messageFile.fileName)
        model.fileSizeBytes = messageFile.fileSize
        // KHANDAQ (redesign stage 3, E8): in the language chosen in the app, which ByteCountFormatter ignores.
        model.fileSize = AirByteSize.text(messageFile.fileSize)
        model.fileUTI = inferredFileUTI(for: messageFile)
        model.reactionChips = facedChips(ChatReactionsFormat.chips(from: message.reactionsJSON, hiding: hiddenKeys))
        // KHANDAQ (redesign stage 3, E8): the preview box takes its size before the image loads, so the
        // row sizes itself once; the bar starts where the transfer is.
        model.previewSize = inlinePreviewSize(for: message)
        model.transferProgress = messageFile.groupTransferProgress
        model.transferId = message.uniqueIdentifier
        // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 10): a file a tap asked for that came to nothing says its
        // sender did not send it again, by their name, as a person's file does (nameTheSender).
        if !message.isOutgoing(), submanagerGroups?.groupFileWasNotSentAgain(message) == true {
            model.notSentAgain = true
            nameTheSender(model, of: message)
        }
        // KHANDAQ (inbox #137, docs/DESIGN-history-new-members.md rule 31): a picture this device got as a preview when it
        // joined the group says so to VoiceOver.
        model.previewOnlyNote = submanagerGroups?.isNewMemberHistoryPreview(message) == true ? AirNewMemberHistory.previewOnly : nil

        // Telegram-style merged caption (the text message sent right after this file), a search open or not
        // (inbox #114).
        do {
            // KHANDAQ (task 48): the caption round the row of the file as the table holds it, no query of the log run.
            let fileRow = row ?? message.uniqueIdentifier.flatMap { logRows.ids.firstIndex(of: $0) } ?? -1
            let captionMsg = captionMessage(forFileAtRow: fileRow)
            // KHANDAQ (#52): strip reply/mention wire markup so a reply sent as a media caption shows
            // its clean body, not the raw "[KQ|…][KQ/end]" header.
            // KHANDAQ (15.12.2026, inbox #171): the line's words, without its header, which stands over the file.
            // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): a whole that is the caption says all its words, its
            // later parts standing nowhere.
            model.caption = captionMsg.flatMap { caption in
                lineLog.hides(caption) ? shownLine(caption, of: message).words : GroupWholeShown.plainBody(of: caption)
            }
            model.captionEdited = captionMsg?.edited ?? false
            // KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, Not sent): a caption of ours that did not go with its
            // file says so under its words while the switch of the fields is on.
            model.captionNotSent = submanagerGroups?.groupCaptionFieldsSend == true
                && BeginCaptionRows.didNotGo(captionMsg)
            model.searchHighlight = messageSearchQuery.isEmpty ? nil : messageSearchQuery
        }

        // KHANDAQ (28.11.2026): a file sent as a reply quotes the message it answers, as a text reply does.
        // KHANDAQ (wave 1, 30.11.2026, inbox #89): and names us "You" when it quotes a message of ours; another author
        // as this device names them (names, docs/NAMES.md §9).
        model.replyMeta = MessageReplyHelper.namedHere(
            deletedReplyTargets.marked(MessageReplyHelper.parse(messageFile.replyHeader).reply,
                                       of: message,
                                       in: messages),
            in: replyHeadsChat(for: message),
            ourReply: message.isOutgoing())
        attachReplyQuoteHandler(to: model, of: message, messages: messages)
        // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): whom a forwarded file came from.
        model.forwardedLine = lineLog.line(of: message).flatMap { shownLine($0, of: message).line }

        let isVoice = VoiceMessageHelper.isVoiceMessage(fileName: messageFile.fileName,
                                                        filePath: messageFile.filePath())
        model.isVoiceMessage = isVoice
        model.voiceMessageId = message.uniqueIdentifier
        model.voiceTransferProgress = messageFile.groupTransferProgress

        if isVoice {
            model.fileName = VoiceMessageHelper.displayFileName(for: NameDisplay.fileName(messageFile.fileName))
            if hold == .none, messageFile.fileType == .ready, let path = messageFile.filePath() {
                model.voiceDuration = VoiceMessageHelper.audioDuration(at: path)
            }
        }
        // KHANDAQ (tester 8263): an audio file that is here plays in its entry, as in a chat with a person.
        model.isAudioFile = hold == .none && messageFile.fileType == .ready
            && VoiceMessageHelper.isInlineAudioFile(fileName: messageFile.fileName, filePath: messageFile.filePath())
        if model.isAudioFile, let path = messageFile.filePath() {
            model.voiceDuration = VoiceMessageHelper.cachedAudioDuration(at: path)
        }

        switch messageFile.fileType {
            case .loading:
                // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member's file whose sender is not in the group,
                // and ours whose members all left, wait with their bar and Cancel, and go on by themselves.
                model.state = ChatGenericFileCellModel.groupLoadingState(
                    cutByConnection: (messageFile.pausedBy.rawValue & OCTMessageFilePausedBy.connection.rawValue) != 0)
            case .ready:
                model.state = .done
            case .canceled:
                model.state = .cancelled
            case .waitingConfirmation where !message.isOutgoing():
                // KHANDAQ (inbox #106, task 14): a file of a member the downloads rule leaves to a tap.
                model.state = .waitingConfirmation
            default:
                model.state = .loading
        }

        // KHANDAQ (inbox #106, task 14): a file of a member is accepted or declined while it waits for a tap, cancelled
        // here while it comes, and asked for again once it stopped; nothing of it is said to the group. A file of
        // Khandaq Community held here has its own entry (KhandaqCommunity.shapeEntry).
        // KHANDAQ (task 24): one of Khandaq Community still coming has the actions of any other under way.
        // KHANDAQ (decision X-5): one of Khandaq Community that waits for its tap has those of any other that waits, and
        // the tap makes it the person's (KhandaqCommunity.markAsked).
        if !message.isOutgoing() && (hold == .none || hold == .coming || hold == .waits) {
            ChatGroupController.offerMemberFileActions(model, message: message, groups: submanagerGroups,
                                                       community: KhandaqCommunity.isCommunity(chat))
        }

        if message.isOutgoing() && messageFile.fileType == .loading {
            model.cancelHandle = { [weak self] in
                guard let self = self else {
                    return
                }

                do {
                    try self.submanagerGroups.cancelGroupFileTransfer(forMessage: message)
                }
                catch let error as NSError {
                    handleErrorWithType(.cancelFileTransfer, error: error)
                }
            }
        }

        if message.isOutgoing() && messageFile.fileType == .canceled {
            model.retryHandle = { [weak self] in
                guard let self = self else {
                    return
                }
                ChatGroupController.sendFileAgain(message, groups: self.submanagerGroups)
            }
        }

        model.openHandle = { [weak self] in
            self?.presentFilePreview(for: message)
        }

        if model.isAudioFile {
            // KHANDAQ (tester 8263): the play button of an audio file plays it here; one the player does not
            // read opens as before, in QuickLook.
            model.voicePlayToggleHandle = { [weak self] in
                guard let self = self,
                      let path = message.messageFile?.filePath(),
                      message.messageFile?.fileType == .ready else {
                    return
                }
                if ChatVoiceMessagePlayer.shared.togglePlayback(messageId: message.uniqueIdentifier, filePath: path, atOwnSpeed: true) {
                    self.refreshVisibleVoiceCells(for: message.uniqueIdentifier)
                }
                else {
                    self.presentFilePreview(for: message)
                }
            }
            model.voiceSeekHandle = { fraction in
                guard let path = message.messageFile?.filePath(),
                      message.messageFile?.fileType == .ready else {
                    return
                }
                ChatVoiceMessagePlayer.shared.seek(
                    messageId: message.uniqueIdentifier, filePath: path, fraction: fraction)
            }
        }

        if isVoice {
            model.voicePlayToggleHandle = { [weak self] in
                guard let self = self,
                      let path = message.messageFile?.filePath(),
                      message.messageFile?.fileType == .ready else {
                    return
                }

                ChatVoiceMessagePlayer.shared.togglePlayback(messageId: message.uniqueIdentifier, filePath: path)
                self.refreshVisibleVoiceCells(for: message.uniqueIdentifier)
            }
            // KHANDAQ (Android parity): scrub the waveform
            model.voiceSeekHandle = { fraction in
                guard let path = message.messageFile?.filePath(),
                      message.messageFile?.fileType == .ready else {
                    return
                }
                ChatVoiceMessagePlayer.shared.seek(
                    messageId: message.uniqueIdentifier, filePath: path, fraction: fraction)
            }
        }

        // KHANDAQ (0.2.57, SPEC-community item 6): in Khandaq Community a file of someone else waits for
        // Accept: its name and size, nothing to see or play until the tap.
        // KHANDAQ (task 24): one that stopped before it was whole is asked for again, as in any other group.
        let retry = hold == .dropped && messageFile.fileType == .canceled
            ? ChatGroupController.memberFileFetch(message, groups: submanagerGroups, community: true) : nil
        KhandaqCommunity.shapeEntry(model, hold: hold, retry: retry) { [weak self] in
            self?.takeCommunityFile(message)
        }
        // KHANDAQ (task 24, docs/LARGE-FILES.md section 11): a photo or a video of theirs before its bytes is drawn as
        // media, and one that stopped says why.
        if !message.isOutgoing() && !isVoice {
            dressTheirFile(model, message: message)
        }
    }

    /// KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): what the BEGIN of a member's photo or video said of it,
    /// kept by objcTox as it came or by its row (GRP-28, tailBeforeBytes): the shape of the original, a poster drawn
    /// blurred (in Khandaq Community only after Show, as nothing of a file of another member shows there before), the
    /// length of a video.
    func dressBeforeBytes(_ model: ChatGenericFileCellModel, kind: LargeFileRules.TheirFileKind, file: OCTMessageFile,
                          posterShown: Bool) {
        guard let tail = ChatGroupController.tailBeforeBytes(of: file, kept: beginTailOf),
              tail.kind == (kind == .video ? .video : .photo) else {
            return
        }
        if tail.width > 0 && tail.height > 0 {
            model.previewSize = CGSize(width: tail.width, height: tail.height)
        }
        if posterShown, let poster = tail.poster {
            model.beforePoster = BeginTailPictures.blurred(poster: poster)
        }
        if tail.durationMs > 0 {
            model.beforeLength = String(timeInterval: TimeInterval(tail.durationMs) / 1000)
        }
    }

    /// KHANDAQ (task 24, docs/LARGE-FILES.md section 11): a photo or a video of a member whose bytes are not here (or
    /// that waits for Show in Khandaq Community) stands in the box of its kind with a mark (11.1); one that stopped
    /// coming says why, by the first that holds (11.2).
    func dressTheirFile(_ model: ChatGenericFileCellModel, message: OCTMessageAbstract) {
        guard let file = message.messageFile, !message.isInvalidated else {
            return
        }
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
                // In Khandaq Community nothing of a file of another member shows before its tap (held or gone).
                let waitsForTap = model.showsOnTap || KhandaqCommunity.fileHold(of: message, in: chat).hidesTransfer
                dressBeforeBytes(model, kind: kind, file: file, posterShown: !waitsForTap)
            }
        }
        guard file.fileType == .canceled, !model.notSentAgain else {
            return
        }
        nameTheSender(model, of: message)
        var senderOnline = false
        if let key = file.groupSenderPubkey, !key.isEmpty, let groups = submanagerGroups {
            if let peer = AirGroupMembers.peer(key: key, peerId: 0, in: chat, submanagerGroups: groups) {
                senderOnline = groups.isGroupPeerOnline(withId: UInt32(bitPattern: peer.peerId), in: chat)
            }
            // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): before a tap it does not tell that somebody
            // whose presence shows approximately is away.
            senderOnline = OnlineSeenRules.offeredAsOnline(
                online: senderOnline,
                approximate: OnlineSeenNow.member(groups.onlineSeenOfMembers(in: chat)[key.uppercased()]))
        }
        let marks = file.pausedBy.rawValue
        model.stoppedNote = LargeFileRules.stoppedNote(byYou: marks & OCTMessageFilePausedBy.userCancel.rawValue != 0,
                                                       appClosed: marks & OCTMessageFilePausedBy.appClosed.rawValue != 0,
                                                       senderOnline: senderOnline)
    }

    /// Whom the notes of the file `message` name: its member, by the name the screen gives them. KHANDAQ (GRP-29,
    /// DESIGN-ngc-signed-history-sync.md section 13, rule 5): nobody for a row of the history whose author nobody
    /// confirmed, which names nobody outside its bubble: its notes say "its sender".
    func nameTheSender(_ model: ChatGenericFileCellModel, of message: OCTMessageAbstract) {
        model.senderNamesNobody = withholdsAuthor(of: message)
        model.personName = model.senderNamesNobody
            ? nil : peerName(for: message) ?? String(localized: "air_group_author_unknown")
    }

    /// Accept on a file of Khandaq Community that waited: from now on it is a file like any other, with its
    /// picture, its caption and its bar.
    func takeCommunityFile(_ message: OCTMessageAbstract) {
        guard !message.isInvalidated else {
            return
        }
        KhandaqCommunity.take(message)
        tableView.reloadVisibleRowsKeepingSelection()
    }

    /// KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): the bubble of `message` stands on the screen: the group is in
    /// front with nothing over it, and the row of the message in view.
    func bubbleIsOnScreen(_ message: OCTMessageAbstract) -> Bool {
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

    func presentFilePreview(for message: OCTMessageAbstract) {
        guard let messageFile = message.messageFile,
              KhandaqCommunity.fileHold(of: message, in: chat) == .none,
              !VoiceMessageHelper.isVoiceMessage(fileName: messageFile.fileName, filePath: messageFile.filePath()) else {
            return
        }

        guard let path = messageFile.filePath(),
              FileManager.default.fileExists(atPath: path) else {
            return
        }

        // KHANDAQ (0.2.57, SPEC-community item 6): the gallery and QuickLook pass over files that wait.
        let qlDataSource = FilePreviewControllerDataSource(chat: chat,
                                                          submanagerObjects: submanagerObjects,
                                                          excludingMessageIds: KhandaqCommunity.heldMessageIds(in: chat, objects: submanagerObjects),
                                                          albums: albumLog,
                                                          previewOnly: { [weak self] in
                                                              self?.submanagerGroups?.isNewMemberHistoryPreview($0) == true
                                                          })
        // KHANDAQ (task 14, DESIGN-media-albums.md 1.4): Send again in the viewer, on an item of ours that failed, under
        // its id, while it is still one that failed (its cell may have sent it meanwhile).
        qlDataSource.sendAgainHandle = { [weak self] messageId in
            guard let self = self, let groups = self.submanagerGroups,
                  let message = self.submanagerObjects.object(withUniqueIdentifier: messageId,
                                                              for: .messageAbstract) as? OCTMessageAbstract,
                  message.isFailedOutgoingFile else {
                return
            }
            ChatGroupController.sendFileAgain(message, groups: groups)
        }
        guard let index = qlDataSource.indexOfMessage(message), index >= 0 else {
            return
        }

        // KHANDAQ (Figma / #204-C): media gallery for image/video; non-media (PDF, doc…) → QuickLook.
        if let start = qlDataSource.galleryStartIndex(forMessageIndex: index) {
            let galleryItems = qlDataSource.galleryItems(myName: "")
            if !galleryItems.isEmpty {
                let gallery = MediaGalleryViewController(items: galleryItems, startIndex: start)
                present(gallery, animated: true, completion: nil)
                return
            }
        }

        let preview = QuickLookPreviewController()
        preview.dataSource = qlDataSource
        preview.dataSourceStorage = qlDataSource
        preview.currentPreviewItemIndex = index
        QuickLookPreviewController.present(preview, from: self)
    }

    func handleVoicePlayerStateChange(_ notification: Notification) {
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
}

// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the tail a member's file is drawn with before
// its bytes. Internal: its tests call it.
extension ChatGroupController {
    /// A row that keeps the hash of its tail (`OCTMessageFile.fileTailSha256`), which its author's signature covers or
    /// a record that proved nothing said (rule 5), has the tail of that hash it keeps (`fileTail`) alone, read as its
    /// record's: after the app starts again, after a change of space and past the 512 tails a run keeps too, and never
    /// a tail this run keeps for its file's id, which a BEGIN of the file from any member may have brought with another
    /// tail; none while it keeps none (its record withheld it, until a BEGIN with that hash brings it). It keeps
    /// nothing for the run. Any other row has the tail this run keeps for the file's id (`kept`: objcTox's store,
    /// filled as its BEGIN or its record came). nil when there is none, or when the row's does not read by the rules
    /// of docs/LARGE-FILES.md section 11.3.
    static func tailBeforeBytes(of file: OCTMessageFile, kept: (String?) -> OCTBeginTail?) -> OCTBeginTail? {
        let fileIdHex = file.groupMsgIdHashHex
        guard file.fileTailSha256?.isEmpty == false else {
            return kept(fileIdHex)
        }
        guard let rowTail = file.fileTail, !rowTail.isEmpty,
              let idHex = fileIdHex, let fileId = MediaAlbum.bytes(fromHex: idHex),
              let name = file.fileName else {
            return nil
        }
        return OCTBeginTail.tail(recordFileId: Data(fileId), name: Data(name.utf8), tail: rowTail)
    }
}

// Internal: the transcript entries in ChatGroupController+Air.swift name authors with it too.
extension ChatGroupController {
    func peerName(for message: OCTMessageAbstract) -> String? {
        // KHANDAQ (#42): prefer the name FROZEN on the message at receipt (resolved then by the STABLE
        // sender pubkey). The live peerId lookup after it is unreliable after an app restart (the group
        // roster has not re-synced yet → the generic "Member N" fallback) and whenever the volatile peerId has
        // since been reused by another peer. That made stored messages change sender/name on relaunch.
        // KHANDAQ (#82): FILE messages freeze their sender name separately (OCTMessageFile.groupPeerName).
        return AirGroupTranscript.peerName(of: message, in: chat, groups: submanagerGroups)
    }

    /// KHANDAQ (UX-1, NET-01): whether `message` is our file that waits on this device for the group (objcTox keeps it
    /// with groupPendingSend until somebody in the group can get it, and our own node lets it go).
    static func waitsHere(_ message: OCTMessageAbstract) -> Bool {
        return message.isOutgoing() && message.groupPendingSend && message.messageFile?.fileType == .loading
    }

    /// KHANDAQ (UX-1, NET-01, head-and-field "Our own node is off or connecting"): our file that waits here (waitsHere)
    /// while our own node is not online moves nothing and waits for our node, in transit, as a text does: its entry has
    /// no bar and says so in the words of the line under the field, as on Android and the desktop; nothing is known of
    /// the members then. It drew a bar at the start and the size left. Once our node is online it is as it was.
    static func waitForOwnNode(_ model: ChatGenericFileCellModel, ownNode: AirNetworkState) {
        guard !ownNode.isOnline else {
            return
        }
        model.state = .waitingConfirmation
        model.ownNodeWait = ownNode
    }

    /// KHANDAQ (media albums): a cell of an album's grid is filled as the item's own file entry would be
    /// (ChatGroupController+Albums.swift).
    func prepareAlbumTile(_ cell: ChatGenericFileCell, andModel model: ChatGenericFileCellModel, withMessage message: OCTMessageAbstract) {
        prepareGroupFileCell(cell, andModel: model, withMessage: message)
    }

    /// "Send again" on a file of yours that was cancelled, or failed. KHANDAQ (02.12.2026, MED-13): the same entry goes
    /// again with the same id, as on Android, with the reply it went as: a new row and msg_id left a member with a part
    /// of the old file next to a whole new one.
    static func sendFileAgain(_ message: OCTMessageAbstract, groups: OCTSubmanagerGroups) {
        do {
            try groups.sendGroupFileAgain(forMessage: message)
        }
        catch let error as NSError {
            handleErrorWithType(.sendFileToFriend, error: error)
        }
    }
}

// MARK: - The group left and back (KHANDAQ, 02.12.2026, inbox #104)

extension ChatGroupController: AirAbsenceHost {
    var absenceMessages: Results<OCTMessageAbstract> {
        return messages
    }

    var absenceOnScreen: Bool {
        return isConversationOnScreen
    }

    var absenceCovered: Bool {
        return AirAbsenceMark.isCovered(self)
    }

    var absenceLogTakesLine: Bool {
        return true
    }

    var absenceAtEnd: Bool {
        return tableView == nil || isNewestRowShown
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

    /// The band moves there, the rows round it drawn again; at the return the view goes to it as the group opens at
    /// its band (scrollToFirstUnreadIfNeeded).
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

// MARK: - The note of the connection with the header (KHANDAQ, 16.12.2026)

extension ChatGroupController {
    /// The note of the connection follows the header (refreshGroupAir), as both read the group's connection. toxcore
    /// does not tell every change of it: it compares the state over one pass of its loop of the groups, and the answer
    /// that connects us, read before that pass, changes it unseen. Heard only from that word, the note said "Connecting
    /// to the group" for four minutes under a header of "2 online" (a walk of MSG-35 on iOS), until the chat was opened
    /// again. Made again only when it is wrong: an unchanged note keeps its place at the end of the log.
    func updateConnectionNoteIfWrong() {
        guard (connectionNote != nil) != saysItConnects else {
            return
        }
        updateConnectionBanner()
    }
}

private extension ChatGroupController {
    /// The chat says it connects: the group is not connected, and not left with its history.
    var saysItConnects: Bool {
        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8): a group left with its history joins nothing, so it says nothing
        // of connecting; its field says "You left this group.".
        return !submanagerGroups.isGroupConnected(for: chat) && !submanagerGroups.isGroupLeft(for: chat)
    }

    func updateLastReadDate() {
        // KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rule 46): General and a topic read their own rows, the
        // feed every place (ForumTopicUnread); a group without topics as before.
        if place == .group {
            submanagerObjects.change(chat, lastReadDateInterval: Date().timeIntervalSince1970)
        }
        else {
            ForumTopicUnread.read(place, of: chat, objects: submanagerObjects)
        }
        // KHANDAQ (#54): opening the group also clears the separate in-group private-message unread
        // badge ("N личных непрочит."), which a volatile peer id otherwise stranded under an old id.
        // KHANDAQ (GRP-16 stage 3): not from a topic: a private message stands in General.
        if place.topicId == nil {
            submanagerGroups.markAllPrivateThreadsRead(for: chat)
        }
    }

    func reloadMessagesIfNeeded() {
        let showSystemMessages = UserDefaultsManager().groupShowSystemMessages
        let hidden = AirHiddenMembers.keys()

        guard showSystemMessages != showsSystemMessages || hidden != hiddenKeys, !chat.isInvalidated else {
            return
        }

        showsSystemMessages = showSystemMessages
        hiddenKeys = hidden
        // KHANDAQ (task 48 D1): what came at the top is read in the log it came into, before the log is made anew.
        noteTopArrivals()
        messagesToken?.invalidate()
        messages = ChatGroupController.makeMessagesResults(for: chat,
                                                           submanagerObjects: submanagerObjects,
                                                           showSystemMessages: showSystemMessages,
                                                           hiddenKeys: hidden,
                                                           place: place)
        readLogAsItIsNow()
        albumRowsSeen = nil
        refreshAlbumLog()
        messagesToken = messages.addNotificationBlock(heard: { [weak self] results in
            GroupLogRows(of: results, loading: self?.visibleMessages ?? Constants.MessagesPortionSize)
        }) { [weak self] change, rows in
            guard let self = self, self.mayHear() else {
                return
            }
            self.handleMessagesChange(change, heard: rows)
        }
        tableView?.reloadData()
    }

    /// KHANDAQ (MED-14): the end of the log: the entry of a video of ours being made smaller, then the note of the
    /// connection. Only the bar moves while the entry stays.
    func refreshLogEnd() {
        guard let tableView = tableView, !chat.isInvalidated else {
            return
        }
        var parts: [UIView] = []
        if let entry = VideoPreparationBoard.shared.entry(chatId: chat.uniqueIdentifier) {
            preparationEntry.show(entry, theme: theme, width: tableView.bounds.width) {
                VideoPreparationBoard.shared.cancel(entry.number)
            }
            parts.append(preparationEntry)
        }
        else {
            preparationEntry.clear()
        }
        if let note = connectionNote {
            parts.append(note)
        }
        let installed = parts.map { ObjectIdentifier($0) }
        guard installed != logEndParts || (parts.isEmpty && tableView.tableHeaderView != nil) else {
            return
        }
        logEndParts = installed
        ChatLogEnd.install(parts, in: tableView)
    }

    func updateConnectionBanner() {
        guard saysItConnects else {
            if connectionNote != nil {
                connectionNote = nil
                refreshLogEnd()
            }
            return
        }

        let bannerText: String
        let attempt = submanagerGroups.groupJoinAttempt(for: chat)
        if attempt > 0 || submanagerGroups.isGroupJoinRetryRunning(for: chat) {
            bannerText = String(localized: "group_connecting_banner_format", max(attempt, 1))
        }
        else {
            bannerText = String(localized: "group_disconnected_banner")
        }

        // KHANDAQ (#iOS group-connecting note): a subtle centered rounded chip, measured at a capped width
        // so a long note wraps instead of being cut off.
        // KHANDAQ (redesign stage 3, E13): in the tokens of the design system, sunken with the second ink.
        let maxLabelWidth: CGFloat = 290
        let hInset: CGFloat = KQSpace.x12, vInset: CGFloat = KQSpace.x6, sideMargin: CGFloat = KQSpace.x16, topGap: CGFloat = KQSpace.x10

        let container = UIView()
        let chip = UIView()
        chip.backgroundColor = KQColor.sunken
        chip.layer.cornerRadius = KQRadius.card
        chip.layer.masksToBounds = true

        let label = UILabel()
        label.font = KQFont.font(.caption)
        label.textColor = KQColor.ink2
        label.textAlignment = .center
        label.numberOfLines = 0
        label.preferredMaxLayoutWidth = maxLabelWidth
        label.text = bannerText

        container.addSubview(chip)
        chip.addSubview(label)
        label.snp.makeConstraints {
            $0.edges.equalTo(chip).inset(UIEdgeInsets(top: vInset, left: hInset, bottom: vInset, right: hInset))
            $0.width.lessThanOrEqualTo(maxLabelWidth)
        }
        chip.snp.makeConstraints {
            $0.top.equalTo(container).offset(topGap)
            $0.bottom.equalTo(container).offset(-topGap)
            $0.centerX.equalTo(container)
            $0.leading.greaterThanOrEqualTo(container).offset(sideMargin)
            $0.trailing.lessThanOrEqualTo(container).offset(-sideMargin)
        }

        // Size the header from the label measured at the capped width — never clipped.
        let labelSize = label.sizeThatFits(CGSize(width: maxLabelWidth, height: .greatestFiniteMagnitude))
        let height = ceil(labelSize.height) + vInset * 2 + topGap * 2
        container.snp.makeConstraints {
            $0.height.equalTo(max(height, 36))
        }
        // KHANDAQ (#15): the table is vertically flipped; ChatLogEnd flips the header back to keep it upright, under the
        // entry of a video being prepared (MED-14).
        connectionNote = container
        refreshLogEnd()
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

        // KHANDAQ (#15): only show the inline preview once the file is fully on disk. While an
        // incoming transfer is still arriving, decoding the partial file renders a half image (top
        // strip + grey) — keep the clean loading box until it's Ready. Outgoing files are complete.
        guard message.isOutgoing() || messageFile.fileType == .ready else {
            return
        }

        // KHANDAQ (0.2.57, SPEC-community item 6): nothing of a file that waits for Accept is decoded.
        guard KhandaqCommunity.fileHold(of: message, in: chat) == .none else {
            return
        }

        guard let file = messageFile.filePath() else {
            return
        }

        let uti = inferredFileUTI(for: messageFile)
        let fileName = messageFile.fileName
        let fileCell = (cell as? ChatIncomingFileCell) ?? (cell as? ChatOutgoingFileCell)

        if ChatFileMediaLoader.isDrawnImage(uti: uti, fileName: fileName) {
            // KHANDAQ (#15): size the bubble synchronously from a cheap header read, so the heavy
            // decode (async) just fills the already-correct box instead of resizing the row later.
            if let pixelSize = mediaPixelSize(forFileAt: file, isVideo: false) {
                fileCell?.loadingView.setPreviewSize(pixelSize)
            }

            if let image = imageCache.object(forKey: file as AnyObject) as? UIImage {
                applyInlinePreview(image, durationText: nil, isVideo: false, to: cell)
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

    /// KHANDAQ (#15): cheap pixel-dimensions read (image header / video track) for aspect sizing.
    /// Cached per file path. Returns nil if it cannot be determined (cell keeps the square box).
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

        // Only cache a real measurement; a transient failure (e.g. file still downloading) must not
        // poison the cache permanently.
        guard result.width > 0, result.height > 0 else {
            return nil
        }
        mediaPixelSizeCache.setObject(NSValue(cgSize: result), forKey: path as NSString)
        return result
    }

    func applyInlinePreview(_ image: UIImage, durationText: String?, isVideo: Bool, to cell: UITableViewCell) {
        let fileCell = (cell as? ChatIncomingFileCell) ?? (cell as? ChatOutgoingFileCell)
        fileCell?.setButtonImage(image)

        if isVideo {
            if let incoming = fileCell as? ChatIncomingFileCell {
                incoming.setVideoPlayOverlay()
            }
            if let outgoing = fileCell as? ChatOutgoingFileCell {
                outgoing.setVideoPlayOverlay()
            }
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

    func inferredFileUTI(for messageFile: OCTMessageFile) -> String? {
        return ChatFileMediaLoader.inferredUTI(for: messageFile)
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

                self?.applyInlinePreview(image, durationText: nil, isVideo: false, to: cell)
            }
        }
    }
}

// KHANDAQ (task 29, docs/PLAY-NEXT.md): what the chain of voice notes and circles reads of this group.
extension ChatGroupController: PlayNextScreen {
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
        return true
    }

    /// In Khandaq Community a file of another member is fetched on a tap and shown on Show (LARGE-FILES.md section 2).
    func playNextWaitsForTap(_ message: OCTMessageAbstract) -> Bool {
        return KhandaqCommunity.fileHold(of: message, in: chat) != .none
    }
}

// KHANDAQ (GRP-16 stage 3): not private, so that the test of the cost of the places (ForumTopicListCostTests) reads the
// log of General and of a topic as the screen reads it.
/// KHANDAQ (task 50, MSG-44): the query of the log, which the tests read as the screen does.
extension ChatGroupController {
    static func makeMessagesResults(for chat: OCTChat,
                                    submanagerObjects: OCTSubmanagerObjects,
                                    showSystemMessages: Bool,
                                    hiddenKeys: [String],
                                    place: ForumTopicPlace = .group) -> Results<OCTMessageAbstract> {
        // KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): a private message stands in the feed too, in
        // its place among the others, for the two who have it: toxcore gives it to nobody else.
        // KHANDAQ (GRP-16, task 48): Realm runs this query again at each message stored anywhere in the profile while
        // the screen is open. The chat is named as ChatListContent.namesByLike says, as its unread count names it: by
        // == Realm takes the rows of the chat from the index and tests every other term row by row, which in a group of
        // 120 000 rows took most of the time of each run. And a row's payload is read through its text only for a
        // notice: the same rows, where the OR read the text of every row of the group.
        let chatTerm = ChatListContent.namesByLike(chat.uniqueIdentifier, submanagerObjects: submanagerObjects)
            ? "chatUniqueIdentifier LIKE %@"
            : "chatUniqueIdentifier == %@"
        let notices = "groupSystemMessage == NO OR (groupSystemMessage == YES AND \(AutoDeleteWords.lineFormat))"
        let predicateFormat = showSystemMessages ? chatTerm : "\(chatTerm) AND (\(notices))"
        // KHANDAQ (GRP-09): without the rows of the members hidden here. KHANDAQ (task 31, docs/AUTO-DELETE.md 6.8): nor
        // those past their end, whether they went yet or not; the lines of our own timer show with the notices hidden.
        var rows = NSPredicate(format: predicateFormat, chat.uniqueIdentifier)
        // KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rule 44): General shows the rows that stand in no topic, a
        // topic its own (OCTMessageAbstract.forumTopic, by its index); the feed and a group without topics every row.
        if let own = place.logPredicate {
            rows = NSCompoundPredicate(andPredicateWithSubpredicates: [rows, own])
        }
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): nor the parts of a whole after its first, which shows
        // their words.
        let predicate = GroupWholeShown.shown(AutoDeleteSweeper.shown(AirHiddenMembers.shown(rows, keys: hiddenKeys)))
        // KHANDAQ (#H5): sort by sortTimestamp (group live == arrival, sync == clamped original) for a
        // stable order that matches displayed times. (Group LIVE cross-device order still depends on
        // per-device arrival — no sender wire ts on the NGC live path — but 1:1 + sync are now stable.)
        // KHANDAQ (0.2.56): then by arrival: synced rows carry whole seconds.
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): a row of a member the history brings stands where
        // it came, as a live one does and as on Android and the desktop; a row of the history stored before keeps the
        // clamped original.
        return submanagerObjects.messages(predicate: predicate)
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
    }
}

/// KHANDAQ (inbox #118): the frame that puts the changes of a group's log on its screen holds the screen weakly: a
/// display link keeps its target, and the screen keeps the link.
private final class LogFrameTarget: NSObject {
    private weak var screen: ChatGroupController?

    init(_ screen: ChatGroupController) {
        self.screen = screen
    }

    @objc func step() {
        // A frame after the managers went (a logout) puts nothing on the log: mayHear() stops listening, and lets this
        // frame go with it (stopListening).
        guard let screen = screen, screen.mayHear() else {
            return
        }
        screen.applyLogChanges()
    }
}

/// KHANDAQ (task 48 D1): the rows that came at the top of a group's log since it last went on the screen, as their
/// changes told of them, none of them read: the run of rows each change brought, the oldest change first.
private struct LogTopArrivals {
    /// A row that came: where it is in the log now, and whether it is the newest its change brought.
    struct Row {
        let index: Int
        let isNewestOfItsChange: Bool
    }

    private var runs: [Int] = []

    var isEmpty: Bool {
        return runs.isEmpty
    }

    /// How many rows came: they are the top of the log, down to the last of them.
    var count: Int {
        return runs.reduce(0, +)
    }

    /// The rows a change brought, when it brought them all at the top of the log and together (0, 1, ... r - 1): r.
    static func run(of insertions: [Int]) -> Int? {
        guard !insertions.isEmpty, insertions.sorted() == Array(0 ..< insertions.count) else {
            return nil
        }
        return insertions.count
    }

    mutating func add(_ run: Int) {
        runs.append(run)
    }

    /// The rows that came, the newest first, where a change that removed `deletions` (rows of the log before it) and
    /// brought `insertions` (rows of the log after it) leaves them; one that it removed is not among them.
    func rows(after deletions: [Int] = [], insertions: [Int] = []) -> [Row] {
        let removed = Set(deletions)
        let brought = insertions.sorted()
        var rows: [Row] = []
        var top = 0
        for run in runs.reversed() {
            for offset in 0 ..< run where !removed.contains(top + offset) {
                var index = top + offset - deletions.filter { $0 < top + offset }.count
                for inserted in brought {
                    guard inserted <= index else {
                        break
                    }
                    index += 1
                }
                rows.append(Row(index: index, isNewestOfItsChange: offset == 0))
            }
            top += run
        }
        return rows
    }
}

/// KHANDAQ (task 48): a group's log as one reading of it gave it: how many rows it has, and the ids of the rows its
/// screen loads, newest first, with the one after them, which a caption among them may be merged into. Its rows are
/// found by their ids (Results.object(forPrimaryKey:)), no query of the log run for them; one that went since is found
/// no more.
struct GroupLogRows {
    static let none = GroupLogRows()

    let count: Int
    let ids: [String]

    private init() {
        count = 0
        ids = []
    }

    /// `messages` as they are read now: their count, and the ids of the first `loading` rows and the one after them.
    init(of messages: Results<OCTMessageAbstract>, loading: Int) {
        let count = messages.count
        self.count = count
        ids = (0 ..< min(count, max(loading, 0) + 1)).map { messages[$0].uniqueIdentifier ?? "" }
    }

    /// The row `index`, found in `messages` by its id; nil past the rows read, or for one that went.
    func row(_ index: Int, in messages: Results<OCTMessageAbstract>) -> OCTMessageAbstract? {
        guard index >= 0, index < ids.count else {
            return nil
        }
        return messages.object(forPrimaryKey: ids[index])
    }
}

extension ChatGroupController {
    /// KHANDAQ (task 48): the row `index` of the log as the screen holds it, found by its id; nil past the rows it
    /// holds, or for one that went since.
    func logRow(_ index: Int) -> OCTMessageAbstract? {
        return logRows.row(index, in: messages)
    }

    /// KHANDAQ (task 48): the log read as it is now, its query run if a write had moved it on: as the screen opens and
    /// its log is made anew, as more of it is loaded, and for a change no notification gave.
    func readLogAsItIsNow() {
        logRows = GroupLogRows(of: messages, loading: visibleMessages)
        logQueries += 1
    }
}

// MARK: - KHANDAQ (inbox #123): where the group opens again

extension ChatGroupController {
    /// The down button hides while the log shows something else than the group: Select, a search that filters it.
    fileprivate var downButtonHidden: Bool {
        return tableView?.isEditing == true || !messageSearchQuery.isEmpty
    }

    /// The row of the log as ResumePlaceTable reads it, its time that of the log's order; a service line is no anchor.
    fileprivate func resumeEntry(atRow row: Int) -> ResumePlaceTable.Entry? {
        guard let entry = messageEntryIfPresent(atDisplayIndex: row), !entry.message.isInvalidated else {
            return nil
        }
        return ResumePlaceTable.Entry(id: entry.message.uniqueIdentifier, time: entry.message.sortTimestamp,
                                      service: ForumTopicScreens.isServiceLine(entry.message))
    }

    /// The reading place of the log as it stands now (section 2); the end while it shows something else than the group.
    func readingPlace() -> ResumePlace.Place {
        guard managersAreThere, !chat.isInvalidated, let tableView = tableView, messageSearchQuery.isEmpty else {
            return .end
        }
        return ResumePlaceTable.place(of: tableView) { [weak self] in self?.resumeEntry(atRow: $0) }
    }

    /// The place the group is left at (section 3): written while the log shows the group, the end forgets it. Not
    /// while a search filters the log; Select ends and the place of the log under it is written. Once the managers or
    /// the chat went, nothing.
    func keepReadingPlace() {
        guard managersAreThere, !chat.isInvalidated, tableView != nil, messageSearchQuery.isEmpty else {
            return
        }
        ResumePlaceStore.save(readingPlace(), forChat: placeViewKey)
        ForumTopicScreens.keeps(place, ofChat: chat.uniqueIdentifier)
    }

    /// Opened with nothing unread and no message to go to (a search hit, a mention, a reaction, a quote of another
    /// chat: GlobalSearchScrollTarget), the log stands where the group was left (sections 4 and 5), as a placement:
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
        if GlobalSearchScrollTarget.pending?.chatId == chat.uniqueIdentifier || unreadBand.jumpIndex != nil
            || !messageSearchQuery.isEmpty {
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
            ResumePlaceStore.save(.end, forChat: placeViewKey)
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
        updateScrollDownButton()
        return true
    }

    /// What of theirs comes as the newest (the run of messages from index 0) while the end is not in view: new below
    /// until it is seen. A message that comes older than the newest, ours or a line of the group is no news below.
    fileprivate func noteNewBelow(_ change: ResultsChange<OCTMessageAbstract>) {
        guard case .update(_, _, let insertions, _) = change, insertions.contains(0), view.window != nil,
              !isNewestRowShown else {
            return
        }
        let inserted = Set(insertions)
        var index = 0
        while inserted.contains(index), let message = logRow(index) {
            if !message.isOutgoing(), !ForumTopicScreens.isServiceLine(message), let id = message.uniqueIdentifier {
                newBelow.insert(id)
            }
            index += 1
        }
        updateScrollDownButton()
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
    fileprivate func showNewBelow(buttonShown: Bool) {
        let count = replyReturns.isEmpty && buttonShown
            ? lineLog.countedWithTheirFiles(albumLog.onePerAlbum(newBelow)) : 0
        newBelowBadge?.setCount(count, animated: false)
        guard replyReturns.isEmpty, let button = scrollDownButton else {
            return
        }
        button.accessibilityLabel = count > 0
            ? String(localized: "air_chat_jump_latest_new", AirCountBadge.countText(count))
            : String(localized: "air_chat_jump_latest")
    }

    /// Select begins or ends, a search opens or closes: the down button follows.
    func downButtonStateChanged() {
        guard isViewLoaded, tableView != nil, scrollDownButton != nil else {
            return
        }
        updateScrollDownButton()
    }
}

/// KHANDAQ (23.12.2026): a chat's screen is pushed once while a change of its stack runs its course
/// (StackScreenSubject).
extension ChatGroupController: StackScreenSubject {
    var stackSubject: String? {
        // KHANDAQ (GRP-16 stage 3): each place of a group with topics is a screen of its own.
        return chat.isInvalidated ? nil : "chat:" + placeViewKey
    }
}
