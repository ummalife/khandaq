// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import AVKit
import MobileCoreServices
import Photos
import PhotosUI
import QuickLook
import SnapKit
import TOCropViewController
import UIKit
import UniformTypeIdentifiers

enum MediaSendPreviewItem {
    case image(UIImage, fileName: String?)
    // KHANDAQ (#204-B): carry the picked video's ORIGINAL name (PHPicker suggestedName /
    // PHAssetResource.originalFilename): the staged URL is a UUID temp, so lastPathComponent
    // would surface a UUID in Saved Messages instead of the real filename.
    case video(URL, fileName: String?)
}

/// KHANDAQ (task 14, DESIGN-media-albums.md 1.1): photos and videos shared from another app on their way to the send
/// preview of the chat they were shared to, as from the attach sheet: the chat takes them as it comes on screen, or at
/// once when it is there already. Main queue only.
final class SharedMediaHandoff {
    static let shared = SharedMediaHandoff()
    static let didChange = Notification.Name("KhandaqSharedMediaHandoffDidChange")

    /// What waits for a chat: the items of its preview, and why a shared video was refused (MED-14), said over the
    /// preview, or alone when nothing else came.
    struct Handed {
        var items: [MediaSendPreviewItem]
        var problem: Error?
        /// KHANDAQ (task 24, D2): the caption the preview starts with (Send in a personal chat of a group's send).
        var caption = ""
    }

    private var waiting: [String: Handed] = [:]
    /// KHANDAQ (SYS-01): the words each chat says under its field as it comes on screen (handNotice).
    private var notices: [String: String] = [:]
    /// A look again, for each chat, at whether what stands over it went: an alert or a sheet over a chat that stays on
    /// screen brings no viewDidAppear as it goes.
    private var noticeLooks: [String: DispatchWorkItem] = [:]
    /// KHANDAQ (SYS-01, PWR-01): for each chat whose words look again no more, what tells that what stood over it
    /// closed.
    private var noticeEnds: [String: PresentationEndWatch] = [:]

    /// KHANDAQ (SYS-01, PWR-01): how often the words look again while something stands over their chat, and for how
    /// long at most from the event that brought them; the tests shorten both.
    var lookEvery: TimeInterval = 0.5
    var lookFor: TimeInterval = 60
    /// Whether the app is in front; tests set their own.
    var appIsActive: () -> Bool = {
        return UIApplication.shared.applicationState == .active
    }
    /// Whether `view` is under a lock that is up (PinAuthorizationCoordinator.isUnderLock); tests set their own.
    var underLock: (UIView) -> Bool = { view in
        return PinAuthorizationCoordinator.isUnderLock(view)
    }
    /// Where the app coming to the front and a lock going are heard; a test gives one of its own.
    private let center: NotificationCenter
    private var events: [NSObjectProtocol] = []

    init(center: NotificationCenter = .default) {
        self.center = center
        // KHANDAQ (SYS-01, PWR-01): words that wait for their chat may come as the app comes to the front and as a lock
        // goes: the chats look again (didChange).
        for name in [Notification.Name.UIApplicationDidBecomeActive, .khandaqLockCoverDidChange] {
            events.append(center.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                self?.wordsMayCome()
            })
        }
    }

    deinit {
        events.forEach { center.removeObserver($0) }
    }

    /// `problem`: the first refusal of what was shared; one that waits already stays. `caption`: the caption of the
    /// preview, kept when one waits already.
    func hand(_ items: [MediaSendPreviewItem], problem: Error? = nil, caption: String = "", toChat chatId: String) {
        guard !items.isEmpty || problem != nil else {
            return
        }
        var handed = waiting[chatId] ?? Handed(items: [], problem: nil)
        handed.items += items
        handed.problem = handed.problem ?? problem
        if handed.caption.isEmpty {
            handed.caption = caption
        }
        waiting[chatId] = handed
        NotificationCenter.default.post(name: Self.didChange, object: self)
    }

    func take(forChat chatId: String) -> Handed? {
        return waiting.removeValue(forKey: chatId)
    }

    /// KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): `words` for the chat a share went to, said under its field
    /// once it is on screen with nothing over it, after the preview of the share's photos, as Android's
    /// AirComposerNotice says them once the conversation is back: "The file was not sent. Try again". Newer words take
    /// the place of those that wait.
    func handNotice(_ words: String, toChat chatId: String) {
        guard !words.isEmpty else {
            return
        }
        notices[chatId] = words
        NotificationCenter.default.post(name: Self.didChange, object: self)
    }

    func takeNotice(forChat chatId: String) -> String? {
        stopLooking(forChat: chatId)
        return notices.removeValue(forKey: chatId)
    }

    /// Whether the words for `chatId` look again by themselves now (the tests ask).
    func isLooking(forChat chatId: String) -> Bool {
        return noticeLooks[chatId] != nil
    }

    /// KHANDAQ (task 18, I9): another space opens: nothing waits for a chat of the closed one, and the copies of its
    /// videos (previewItems), which no preview will take now, go.
    func forgetAll() {
        let gone = waiting.values.flatMap { $0.items }
        waiting = [:]
        notices = [:]
        Set(noticeLooks.keys).union(noticeEnds.keys).forEach { stopLooking(forChat: $0) }
        for case .video(let url, _) in gone {
            try? FileManager.default.removeItem(at: url)
        }
    }

    /// Hands what waits for `chatId` to `open` once `host` is on screen with nothing over it; a question still going
    /// away (the share's own) lets it come after.
    func deliver(toChat chatId: String, over host: UIViewController?, open: @escaping (Handed) -> Void) {
        guard waiting[chatId] != nil, let host = host, host.isViewLoaded, host.view.window != nil else {
            return
        }
        if let presented = host.presentedViewController {
            if presented.isBeingDismissed, let transition = presented.transitionCoordinator {
                transition.animate(alongsideTransition: nil) { [weak self, weak host] _ in
                    self?.deliver(toChat: chatId, over: host, open: open)
                }
            }
            return
        }
        if let handed = take(forChat: chatId) {
            open(handed)
        }
    }

    /// KHANDAQ (SYS-01): hands the words that wait for `chatId` to `show` once `host` is on screen with nothing over
    /// it and no lock up, once. What the share put over the chat goes first: its question going away, the preview of
    /// its photos, an alert of a file refused. KHANDAQ (PWR-01): while something stays over a chat on screen the words
    /// look again every half second, while the app is in front and for a minute at most; then they wait, in memory, for
    /// an event: the chat coming on screen (its viewDidAppear), the app coming to the front, a lock going (didChange),
    /// what stood over the chat closing.
    func deliverNotice(toChat chatId: String, over host: UIViewController?, show: @escaping (String) -> Void) {
        look(forChat: chatId, over: host, since: Date(), show: show)
    }

    /// One look of the words of `chatId` at their chat, looking again since the event at `since`.
    private func look(forChat chatId: String, over host: UIViewController?, since: Date,
                      show: @escaping (String) -> Void) {
        stopLooking(forChat: chatId)
        guard notices[chatId] != nil, let host = host, host.isViewLoaded, host.view.window != nil,
              !underLock(host.view) else {
            return
        }
        guard let presented = host.presentedViewController else {
            if let words = takeNotice(forChat: chatId) {
                show(words)
            }
            return
        }
        if presented.isBeingDismissed, let transition = presented.transitionCoordinator {
            let gone = DispatchWorkItem { [weak self, weak host] in
                self?.look(forChat: chatId, over: host, since: Date(), show: show)
            }
            if transition.animate(alongsideTransition: nil, completion: { _ in
                if !gone.isCancelled {
                    gone.perform()
                }
            }) {
                noticeLooks[chatId] = gone
                return
            }
        }
        guard appIsActive(), Date().timeIntervalSince(since) < lookFor else {
            watchEnd(of: presented, forChat: chatId, over: host, show: show)
            return
        }
        let again = DispatchWorkItem { [weak self, weak host] in
            self?.look(forChat: chatId, over: host, since: since, show: show)
        }
        noticeLooks[chatId] = again
        DispatchQueue.main.asyncAfter(deadline: .now() + lookEvery, execute: again)
    }

    /// The words of `chatId` wait for `presented` to close: the container of its presentation leaving the window tells
    /// it. A presentation with no container gives no such event; the others still come.
    private func watchEnd(of presented: UIViewController, forChat chatId: String, over host: UIViewController,
                          show: @escaping (String) -> Void) {
        guard let container = presented.presentationController?.containerView, container.window != nil else {
            return
        }
        let watch = PresentationEndWatch { [weak self, weak host] in
            self?.look(forChat: chatId, over: host, since: Date(), show: show)
        }
        container.addSubview(watch)
        noticeEnds[chatId] = watch
    }

    /// The words of `chatId` look again no more, and wait for nothing to close.
    private func stopLooking(forChat chatId: String) {
        noticeLooks.removeValue(forKey: chatId)?.cancel()
        if let watch = noticeEnds.removeValue(forKey: chatId) {
            watch.disarm()
            watch.removeFromSuperview()
        }
    }

    /// An event that may let words that wait come: the chats look again (didChange).
    private func wordsMayCome() {
        guard !notices.isEmpty else {
            return
        }
        NotificationCenter.default.post(name: Self.didChange, object: self)
    }

    /// The items of the preview, read out of the share's inbox before it is cleared: a photo's bytes (the image would
    /// read its file again later), a video copied to a file of its own, which the preview removes with an item it
    /// drops. `unread`: what could not be read, which goes as a file, as before. `refusal`: the first video over the
    /// limit, weighed as a picked one is (MED-14) and so refused before Send; it is not sent at all.
    static func previewItems(of shared: [ShareInboxItem], at path: (ShareInboxItem) -> String?)
        -> (items: [MediaSendPreviewItem], unread: [ShareInboxItem], refusal: VideoSendError?) {
        var items: [MediaSendPreviewItem] = []
        var unread: [ShareInboxItem] = []
        var refusal: VideoSendError?
        for item in shared {
            guard let source = path(item) else {
                unread.append(item)
                continue
            }
            let url = URL(fileURLWithPath: source)
            let name = item.fileName ?? url.lastPathComponent
            if let type = UTType(filenameExtension: url.pathExtension), type.conforms(to: .movie) {
                if let tooLarge = VideoSendPreprocessor.shared.refusal(forPickedVideoAt: url, name: name) {
                    refusal = refusal ?? tooLarge
                    continue
                }
                let copy = FileManager.default.temporaryDirectory
                    .appendingPathComponent("shared-\(UUID().uuidString)").appendingPathExtension(url.pathExtension)
                if (try? FileManager.default.copyItem(at: url, to: copy)) != nil {
                    items.append(.video(copy, fileName: name))
                }
                else {
                    unread.append(item)
                }
                continue
            }
            if let data = try? Data(contentsOf: url), let image = UIImage(data: data) {
                items.append(.image(image, fileName: name))
            }
            else {
                unread.append(item)
            }
        }
        return (items, unread, refusal)
    }
}

/// KHANDAQ (SYS-01, PWR-01): a view of no size, hidden, in the container of a presentation, that tells once when it
/// leaves the window with that container: what stood over a chat closed. Then it takes itself out of that container.
/// Nothing of it is seen, touched or read.
final class PresentationEndWatch: UIView {
    private var ended: (() -> Void)?

    init(ended: @escaping () -> Void) {
        self.ended = ended
        super.init(frame: .zero)
        isHidden = true
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        accessibilityElementsHidden = true
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// It tells nothing more: it is taken away while the presentation stays.
    func disarm() {
        ended = nil
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        guard window == nil, let ended = ended else {
            return
        }
        self.ended = nil
        // After the end of the presentation, which is still under way here: out of the container first, so that it
        // goes whether or not the look it tells takes it out.
        DispatchQueue.main.async {
            self.removeFromSuperview()
            ended()
        }
    }
}

protocol MediaSendPreviewControllerDelegate: AnyObject {
    func mediaSendPreviewControllerDidCancel(_ controller: MediaSendPreviewController)
    func mediaSendPreviewController(_ controller: MediaSendPreviewController,
                                    didConfirm items: [MediaSendPreviewItem],
                                    caption: String)
}

final class MediaSendPreviewController: KeyboardNotificationController, UITextViewDelegate {
    weak var delegate: MediaSendPreviewControllerDelegate?

    // KHANDAQ (iOS photo editor): `var` so the crop editor can write the edited image back in place.
    // Readable from outside (ideas 1): what a picker handed over is checked in the tests.
    private(set) var items: [MediaSendPreviewItem]
    /// KHANDAQ (tester 8265): the most items one send takes; "Add" picks more until there are this many. One
    /// where a send takes one item at a time, as in a group: "Add" is not shown there.
    let maxItemCount: Int
    private(set) var currentIndex = 0
    private var previewRequestToken = UUID()

    private static let previewQueue = DispatchQueue(label: "khandaq.media.preview", qos: .userInitiated)
    private static let captionMinHeight: CGFloat = 44
    private static let captionMaxHeight: CGFloat = 120

    private let closeButton = UIButton(type: .system)
    /// KHANDAQ (tester 8265): more photos and videos for the same send, top right, where the crop button was.
    private let addButton = UIButton(type: .system)
    /// KHANDAQ (task 14): "Chosen: 7 of 20" where the send offers an album, the page shown ("2 / 5") where it does not.
    private let counterLabel = MediaSendCounterLabel()
    private let imageView = UIImageView()
    /// KHANDAQ (inbox #58, #83): plays the video shown in place, as the gallery does, so it can be watched before
    /// it is sent. The play mark over the first frame was a picture that took no tap.
    private let playButton = UIButton(type: .system)
    /// KHANDAQ (inbox #83): where the video shown plays, under the top buttons, over a black backdrop that hides its
    /// first frame. Both are in the picture: its swipes still turn the pages and its tap still puts the keyboard away.
    private let playerBackdrop = UIView()
    private let playerContainer = UIView()
    /// The player of the video shown, once its play mark was tapped; it stops and goes with its page.
    private var inlinePlayer: InlineVideoPlayer?
    private let captionField = UITextView()
    /// KHANDAQ (tester 8264): the pencil by the caption, in place of the smiley that only opened the keyboard
    /// (whose own emoji key stays): its menu crops and rotates a photo (TOCropViewController, parity with
    /// Android's uCrop) or draws and writes on it (MediaMarkupEditor). A video has no editing here.
    private let editButton = UIButton(type: .system)
    private let sendButton = UIButton(type: .system)
    private let bottomBar = UIView()
    /// The markup of the photo shown, while QuickLook has it.
    private(set) var markupEditor: MediaMarkupEditor?
    /// An edit QuickLook saved that could not be read while QuickLook still showed: said once it has closed.
    private var editFailedOwed = false
    /// One more at each failed edit shown: the counter comes back only after the last.
    private var editFailedShown = 0
    /// The 24 points of the plate of the counter; off while the words of an edit that failed show, which may take more
    /// lines.
    private var counterHeight: Constraint?

    private var captionHeightConstraint: Constraint?
    /// KHANDAQ (ideas 1): Send hands the items over once. A second tap while the screen was going away
    /// could hand them over again.
    private var didConfirm = false
    /// KHANDAQ (tester 8265): Close was tapped; what "Add" was still loading is not wanted any more.
    private var didCancel = false

    // KHANDAQ (media albums, DESIGN-media-albums.md 1.1): two to twenty photos and videos may go as one album.
    /// The send offers the album: the strip that reorders, the remove control, the "Group" switch and the caption limit.
    let offersAlbum: Bool
    private let stripLayout = UICollectionViewFlowLayout()
    private lazy var strip = UICollectionView(frame: .zero, collectionViewLayout: stripLayout)
    /// KHANDAQ (accessibility A-14, WCAG 2.5.7 and 2.1.1, as Android's #2130): Move earlier and Move later
    /// at the sides of the strip, in its row: they move the item on screen one place, as a drag moves its thumbnail,
    /// for a finger that does not drag, a switch, a voice and a keyboard.
    private let earlierButton = UIButton(type: .system)
    private let laterButton = UIButton(type: .system)
    /// Whether the arrows of Move earlier and Move later point right to left now; nil before they are drawn.
    private var moveGlyphsRightToLeft: Bool?
    private let removeButton = UIButton(type: .system)
    /// Over the caption: what goes ("Album: 5 photos, 12.4 MB"), or why Send is off, and the "Group" switch.
    private let albumBar = UIView()
    private let summaryLabel = UILabel()
    /// Whether the line over Send says that the caption is too long for the album (APP-13 i5): its words are said as
    /// the line comes, not at the keys that leave it as it is.
    fileprivate var captionTooLongShows = false
    private let groupLabel = UILabel()
    let groupSwitch = UISwitch()
    private var albumBarHeight: Constraint?
    /// More were handed over than one send takes: said once the screen is up.
    private var refusedOnOpen = false
    /// The bytes each item goes with, once counted, by itemKey.
    private var itemBytes: [String: Int64] = [:]
    /// The items being counted: a key typed in the caption never has them counted again.
    private var itemsBeingCounted = Set<String>()
    private var stripThumbnails: [String: UIImage] = [:]
    /// How many bytes a photo goes with; the group's input encodes its photos its own way.
    var imageByteCount: (UIImage) -> Int64? = { image in
        return UIImageJPEGRepresentation(image, 0.9).map { Int64($0.count) }
    }
    /// KHANDAQ (task 24, D2): the caption the screen opens with (Send in a personal chat of a group's send).
    var initialCaption = ""
    /// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): where the caption goes in the fields of the first BEGIN of
    /// the last item, whether a caption, trimmed, has room in them, as the group's preview weighs it
    /// (ChatGroupInputViewManager.mediaPreview(items:)); nil where it goes as before.
    var captionRoom: ((String) -> Bool)?

    /// KHANDAQ (accessibility A-14): what tells VoiceOver where a thumbnail moved by its action stands now, and the new
    /// place of the item on screen moved by Move earlier or Move later; the tests listen here, as for
    /// ChatVoiceMessageView.post.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }
    /// Whether VoiceOver's focus stands on `view`; the tests say where it stands.
    static var isFocused: (UIView) -> Bool = { view in
        return view.accessibilityElementIsFocused()
    }
    /// Whether VoiceOver runs; the tests say whether it does.
    static var voiceOverRunning: () -> Bool = {
        return UIAccessibilityIsVoiceOverRunning()
    }
    /// How long the words of an edit that failed stay on the plate of the counter, in seconds (Android's
    /// AirComposerNotice.SHOW_MS).
    static let editFailedStay: TimeInterval = 6
    /// Runs a block on the main queue after a time in seconds; the tests run it when they choose.
    static var runAfter: (TimeInterval, @escaping () -> Void) -> Void = { seconds, block in
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds, execute: block)
    }

    init(items: [MediaSendPreviewItem], maxItemCount: Int = 1, offersAlbum: Bool = false) {
        self.items = Array(items.prefix(maxItemCount))
        self.maxItemCount = maxItemCount
        self.offersAlbum = offersAlbum
        super.init()
        modalPresentationStyle = .fullScreen
        // KHANDAQ (redesign v2, DESIGN.md "Media screens", c3b08921a): drawn in the dark side of the theme in force,
        // black with the black background, with the person's dark colours.
        overrideUserInterfaceStyle = .dark
        // The 21st is refused (section 1.1); the copy of a video made for it goes.
        refusedOnOpen = items.count > maxItemCount
        for case .video(let url, _) in items.dropFirst(maxItemCount) {
            try? FileManager.default.removeItem(at: url)
        }
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Whether the paper plane of Send is drawn mirrored now.
    private var sendGlyphMirrored = false

    /// KHANDAQ (redesign v2, C05 preview): the paper plane points the way a line is read, mirrored right to left, as
    /// Android's air_media_send.
    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        let rightToLeft = view.effectiveUserInterfaceLayoutDirection == .rightToLeft
        pointMoveButtons(rightToLeft: rightToLeft)
        guard rightToLeft != sendGlyphMirrored else {
            return
        }
        sendGlyphMirrored = rightToLeft
        let glyph = AirIcon.image("send-horizontal")
        sendButton.setImage(rightToLeft ? glyph?.withHorizontallyFlippedOrientation().withRenderingMode(.alwaysTemplate) : glyph,
                            for: .normal)
    }

    override func viewDidLoad() {
        super.viewDidLoad()

        view.backgroundColor = .black
        installViews()
        installConstraints()
        wireActions()
        installAlbumControls()
        if !initialCaption.isEmpty {
            captionField.text = initialCaption
            updateCaptionHeight()
        }
        showItem(at: currentIndex)
    }

    /// KHANDAQ (task 24, D2): the bytes `item` goes with as this screen counted them for its summary, nil when it did
    /// not count it (a send not as an album, or one still being counted).
    func countedBytes(of item: MediaSendPreviewItem) -> Int64? {
        return itemBytes[Self.itemKey(item)]
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        if refusedOnOpen {
            refusedOnOpen = false
            showLimitNotice()
        }
    }

    private func installViews() {
        imageView.contentMode = .scaleAspectFit
        imageView.clipsToBounds = true
        imageView.isUserInteractionEnabled = true

        // The marks on this screen are icons, not text glyphs (redesign stage 3: no arrows, check marks
        // or triangles typed into the interface). The play button is the gallery's (MediaPageCell).
        playButton.setImage(UIImage(systemName: "play.fill",
                                    withConfiguration: UIImage.SymbolConfiguration(pointSize: 30, weight: .bold)), for: .normal)
        playButton.tintColor = .white
        playButton.accessibilityLabel = String(localized: "air_media_play_video")
        playButton.accessibilityIdentifier = "media.preview.play"
        playButton.backgroundColor = UIColor.black.withAlphaComponent(0.4)
        playButton.layer.cornerRadius = 36
        playButton.isHidden = true

        playerBackdrop.backgroundColor = .black
        playerBackdrop.isHidden = true

        // "Backward" turns with the layout in Arabic; a typed angle mark had no name for VoiceOver.
        closeButton.setImage(UIImage(systemName: "chevron.backward",
                                     withConfiguration: UIImage.SymbolConfiguration(pointSize: 18, weight: .semibold)), for: .normal)
        closeButton.tintColor = .white
        closeButton.accessibilityLabel = String(localized: "alert_cancel")
        closeButton.backgroundColor = UIColor.black.withAlphaComponent(0.35)
        closeButton.layer.cornerRadius = 22

        // KHANDAQ (ideas 1): Send is only the arrow by the caption. The round check at the top right
        // (Figma, 04.07) sent the same, and sat where the photo picker has its own button to finish
        // the choice: one tap too many on the picker sent the photos before a caption could be written.

        // KHANDAQ (tester 8265): a round dark "add" button, top right, as the close button is top left.
        addButton.setImage(UIImage(systemName: "plus",
                                   withConfiguration: UIImage.SymbolConfiguration(pointSize: 18, weight: .semibold)), for: .normal)
        addButton.tintColor = .white
        addButton.accessibilityLabel = String(localized: "media_send_add_more")
        addButton.accessibilityIdentifier = "media.preview.add"
        addButton.backgroundColor = UIColor.black.withAlphaComponent(0.35)
        addButton.layer.cornerRadius = 22
        addButton.isHidden = true

        counterLabel.textColor = .white
        counterLabel.font = KQFont.unscaled(.label)
        counterLabel.textAlignment = .center
        counterLabel.backgroundColor = UIColor.black.withAlphaComponent(0.45)
        counterLabel.layer.cornerRadius = 12
        counterLabel.clipsToBounds = true
        counterLabel.adjustsFontSizeToFitWidth = true
        counterLabel.minimumScaleFactor = 0.7
        counterLabel.accessibilityIdentifier = "media.preview.counter"
        // KHANDAQ (redesign v2, C05 preview, as Android's f7d03dd9e): "1 / N" for one item too.
        counterLabel.isHidden = false

        captionField.backgroundColor = UIColor(white: 0.15, alpha: 1)
        captionField.textColor = .white
        captionField.font = KQFont.font(.body)
        captionField.layer.cornerRadius = 10
        captionField.textContainerInset = UIEdgeInsets(top: 10, left: 8, bottom: 10, right: 8)
        captionField.isScrollEnabled = true
        captionField.delegate = self
        captionField.keyboardAppearance = .dark
        // KHANDAQ (inbox #49): the keyboard's own Done key, the check, puts the keyboard away and keeps the
        // caption (textView(_:shouldChangeTextIn:replacementText:)). The bar over the keyboard had a second Done
        // that did the same, and iOS 26 drew it as a white capsule floating over the keyboard; it is gone.
        captionField.returnKeyType = .done
        // KHANDAQ (accessibility): the caption field had no accessibility label. It is named by the hint
        // every shipped language already has; the field still shows no placeholder.
        captionField.accessibilityLabel = String(localized: "media_send_caption_hint")

        bottomBar.backgroundColor = UIColor(white: 0.08, alpha: 0.95)

        // KHANDAQ (tester 8264): the pencil opens its menu at once; round teal send arrow.
        editButton.setImage(UIImage(systemName: "pencil",
                                    withConfiguration: UIImage.SymbolConfiguration(pointSize: 20, weight: .regular)), for: .normal)
        editButton.tintColor = .white
        editButton.accessibilityLabel = String(localized: "chat_edit_action")
        editButton.accessibilityIdentifier = "media.preview.edit"
        editButton.menu = makeEditMenu()
        editButton.showsMenuAsPrimaryAction = true

        // KHANDAQ (redesign v2, C05 preview, as Android's f7d03dd9e): the kit's Send, the paper plane on the accent
        // plate of the dark side, mirrored right to left with its glyph.
        sendButton.setImage(AirIcon.image("send-horizontal"), for: .normal)
        sendButton.tintColor = KQColor.onAccent
        sendButton.accessibilityLabel = String(localized: "air_compose_send")
        sendButton.accessibilityIdentifier = "media.preview.send"
        sendButton.backgroundColor = KQColor.accent
        sendButton.layer.cornerRadius = 24

        view.addSubview(imageView)
        imageView.addSubview(playerBackdrop)
        playerBackdrop.addSubview(playerContainer)
        view.addSubview(playButton)
        view.addSubview(closeButton)
        view.addSubview(addButton)
        view.addSubview(counterLabel)
        view.addSubview(bottomBar)
        bottomBar.addSubview(editButton)
        bottomBar.addSubview(captionField)
        bottomBar.addSubview(sendButton)

        let swipeLeft = UISwipeGestureRecognizer(target: self, action: #selector(showNextItem))
        swipeLeft.direction = .left
        imageView.addGestureRecognizer(swipeLeft)

        let swipeRight = UISwipeGestureRecognizer(target: self, action: #selector(showPreviousItem))
        swipeRight.direction = .right
        imageView.addGestureRecognizer(swipeRight)

        let tapToDismiss = UITapGestureRecognizer(target: self, action: #selector(dismissKeyboard))
        tapToDismiss.cancelsTouchesInView = false
        imageView.addGestureRecognizer(tapToDismiss)

        let swipeDown = UISwipeGestureRecognizer(target: self, action: #selector(dismissKeyboard))
        swipeDown.direction = .down
        bottomBar.addGestureRecognizer(swipeDown)
    }

    private func installConstraints() {
        closeButton.snp.makeConstraints { make in
            make.top.equalTo(view.safeAreaLayoutGuide.snp.top).offset(8)
            make.leading.equalToSuperview().offset(8)
            make.width.height.equalTo(44)
        }

        addButton.snp.makeConstraints { make in
            make.top.equalTo(view.safeAreaLayoutGuide.snp.top).offset(8)
            make.trailing.equalToSuperview().offset(-8)
            make.width.height.equalTo(44)
        }

        counterLabel.snp.makeConstraints { make in
            make.top.equalTo(view.safeAreaLayoutGuide.snp.top).offset(16)
            make.centerX.equalToSuperview()
            counterHeight = make.height.equalTo(24).constraint
            make.height.greaterThanOrEqualTo(24)
            make.width.greaterThanOrEqualTo(56)
            // Clear of Close on one side and of Remove and Add on the other.
            make.width.lessThanOrEqualToSuperview().offset(-224)
        }

        // The bar reaches the bottom of the screen, under the home indicator; with the keyboard up the rest of it is
        // under the keyboard.
        bottomBar.snp.makeConstraints { make in
            make.leading.trailing.bottom.equalToSuperview()
        }

        editButton.snp.makeConstraints { make in
            make.leading.equalToSuperview().offset(6)
            make.bottom.equalTo(captionField.snp.bottom)
            make.width.height.equalTo(44)
        }

        sendButton.snp.makeConstraints { make in
            make.trailing.equalToSuperview().offset(-8)
            make.bottom.equalTo(captionField.snp.bottom)
            make.width.height.equalTo(48)
        }

        // KHANDAQ (media albums): the bar of the album over the caption, without height while it shows nothing.
        bottomBar.addSubview(albumBar)
        albumBar.snp.makeConstraints { make in
            make.top.equalToSuperview().offset(8)
            make.leading.equalToSuperview().offset(12)
            make.trailing.equalToSuperview().offset(-12)
            albumBarHeight = make.height.equalTo(0).constraint
        }

        captionField.snp.makeConstraints { make in
            make.top.equalTo(albumBar.snp.bottom).offset(4)
            make.leading.equalTo(editButton.snp.trailing).offset(6)
            make.trailing.equalTo(sendButton.snp.leading).offset(-8)
            captionHeightConstraint = make.height.equalTo(Self.captionMinHeight).constraint
            // KHANDAQ (inbox #49): the caption stands on the keyboard layout guide, as the field of a chat does: 12 pt
            // over the keyboard while it is up, over the home indicator while it is down. The bar was moved by the
            // keyboard notifications and kept the room of the home indicator under the caption, a dark band of
            // 46 pt between the caption and the keyboard.
            make.bottom.equalTo(view.keyboardLayoutGuide.snp.top).offset(-12)
        }

        imageView.snp.makeConstraints { make in
            make.top.equalTo(view.safeAreaLayoutGuide.snp.top)
            make.leading.trailing.equalToSuperview()
            make.bottom.equalTo(bottomBar.snp.top)
        }

        playButton.snp.makeConstraints { make in
            make.center.equalTo(imageView)
            make.width.height.equalTo(72)
        }

        playerBackdrop.snp.makeConstraints { make in
            make.edges.equalTo(imageView)
        }

        // Under the close and add buttons, so they never cover the player's own controls.
        playerContainer.snp.makeConstraints { make in
            make.top.equalTo(closeButton.snp.bottom).offset(8)
            make.leading.trailing.bottom.equalTo(playerBackdrop)
        }
    }

    private func wireActions() {
        closeButton.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        sendButton.addTarget(self, action: #selector(sendTapped), for: .touchUpInside)
        addButton.addTarget(self, action: #selector(addMoreTapped), for: .touchUpInside)
        playButton.addTarget(self, action: #selector(playTapped), for: .touchUpInside)
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        if isBeingDismissed || isMovingFromParentViewController || presentingViewController?.isBeingDismissed == true {
            stopInlinePlayer()
        }
    }

    /// KHANDAQ (inbox #58, #83): the video shown plays here, in its picture, with the controls of the system (pause,
    /// the time bar, the sound, full screen), as the gallery plays one; the player screen presented over the preview
    /// was a step too many. Nothing for a photo, or a video whose copy is not on the disk.
    @objc private func playTapped() {
        guard inlinePlayer == nil, presentedViewController == nil, items.indices.contains(currentIndex),
              case .video(let url, _) = items[currentIndex], let player = InlineVideoPlayer(url: url) else {
            return
        }
        dismissKeyboard()
        playButton.isHidden = true
        playerBackdrop.isHidden = false
        // Its play mark was tapped: it plays, during a call too.
        player.attach(to: self, in: playerContainer, playing: true)
        inlinePlayer = player
    }

    private func stopInlinePlayer() {
        guard let player = inlinePlayer else {
            return
        }
        player.detach()
        inlinePlayer = nil
        playerBackdrop.isHidden = true
    }

    /// KHANDAQ (tester 8264): what the pencil offers for a photo.
    private func makeEditMenu() -> UIMenu {
        let crop = UIAction(title: String(localized: "media_edit_crop"),
                            image: UIImage(systemName: "crop.rotate")) { [weak self] _ in
            self?.openCropEditor()
        }
        let markup = UIAction(title: String(localized: "media_edit_markup"),
                              image: UIImage(systemName: "pencil.tip.crop.circle")) { [weak self] _ in
            self?.openMarkupEditor()
        }
        return UIMenu(title: "", children: [crop, markup])
    }

    /// Crop, rotate and the aspect ratios (uCrop parity: the default toolbar has the presets, rotate and reset).
    func openCropEditor() {
        guard items.indices.contains(currentIndex), case .image(let image, _) = items[currentIndex] else {
            return
        }
        dismissKeyboard()
        let cropController = KhandaqCropViewController(image: image)
        cropController.delegate = self
        cropController.modalPresentationStyle = .fullScreen
        present(cropController, animated: true)
    }

    /// KHANDAQ (tester 8264): drawing, text and shapes on the photo shown, in the markup of QuickLook. Its
    /// edit replaces the photo of this send; the photo it was made from, in the library, stays as it was.
    func openMarkupEditor() {
        guard items.indices.contains(currentIndex), case .image(let image, _) = items[currentIndex] else {
            return
        }
        dismissKeyboard()
        let index = currentIndex
        guard let editor = MediaMarkupEditor(image: image, onEdited: { [weak self] edited in
            self?.editSaved(edited, at: index)
        }) else {
            // KHANDAQ (accessibility, as Android's sayEditFailed): said on the plate of the counter, not in the
            // general alert.
            showEditFailed()
            return
        }
        editor.onFailed = { [weak self, weak editor] in
            self?.editLost(in: editor)
        }
        editor.onFinished = { [weak self, weak editor] in
            if let editor = editor, self?.markupEditor === editor {
                self?.markupEditor = nil
            }
            self?.coverClosed()
        }
        markupEditor = editor
        present(editor.makePreviewController(), animated: true)
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.1): where the send offers an album the counter says how many are
    /// chosen of how many one send takes; the ring in the strip shows the one on screen.
    private var counterText: String {
        return offersAlbum
            ? String(localized: "media_send_chosen_format", items.count, maxItemCount)
            : String(localized: "media_send_counter_format", currentIndex + 1, items.count)
    }

    /// An edit QuickLook saved, in place of the photo at `index`: an edit before it that could not be read is not lost
    /// any more.
    private func editSaved(_ image: UIImage, at index: Int) {
        editFailedOwed = false
        replaceImage(at: index, with: image)
    }

    /// An edit QuickLook saved that could not be read (MediaMarkupEditor.onFailed): said once QuickLook has closed,
    /// at once when it already has.
    private func editLost(in editor: MediaMarkupEditor?) {
        guard let editor = editor, markupEditor === editor else {
            showEditFailed()
            return
        }
        editFailedOwed = true
    }

    /// QuickLook has closed: an edit lost under it is shown and said now.
    private func coverClosed() {
        guard editFailedOwed else {
            return
        }
        editFailedOwed = false
        showEditFailed()
    }

    /**
     KHANDAQ (accessibility, as Android's sayEditFailed, docs/SPOKEN.md section 5): an edit of a photo that failed,
     the markup that could not start or an edit QuickLook saved that could not be read. The plate of the counter at the
     top shows Android's words, "Couldn't edit photo", in place of the general alert that came before, and an
     announcement says them once, after what VoiceOver says: the answer to the person's own choice. The counter comes
     back after editFailedStay, counted from the last failure, or at once with another page.
     */
    private func showEditFailed() {
        let words = String(localized: "media_send_edit_failed")
        editFailedShown += 1
        let shown = editFailedShown
        // KHANDAQ (step i9): the words take the lines they need, as on Android's plate, and the plate grows to them;
        // the counter keeps its one line.
        counterHeight?.deactivate()
        counterLabel.numberOfLines = 0
        counterLabel.text = words
        counterLabel.isHidden = false
        Self.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(words))
        Self.runAfter(Self.editFailedStay) { [weak self] in
            guard let self = self, self.editFailedShown == shown else {
                return
            }
            self.showCounter()
        }
    }

    /// The counter on its plate, one line of 24 points.
    private func showCounter() {
        counterLabel.numberOfLines = 1
        counterHeight?.activate()
        counterLabel.text = counterText
    }

    /// An edited photo in place of the one at `index`, under the same name.
    func replaceImage(at index: Int, with image: UIImage) {
        guard items.indices.contains(index), case .image(_, let fileName) = items[index] else {
            return
        }
        items[index] = .image(image, fileName: fileName)
        if index == currentIndex {
            showItem(at: index)
        }
    }

    /// KHANDAQ (tester 8265): the chat's own library picker, for as many more as this send still takes.
    @objc private func addMoreTapped() {
        let room = maxItemCount - items.count
        guard room > 0, !didConfirm, !didCancel else {
            return
        }
        dismissKeyboard()
        // KHANDAQ (inbox #83): a video playing here does not go on under the picker.
        stopInlinePlayer()
        present(PickedMediaLoader.libraryPicker(selectionLimit: room, delegate: self), animated: true)
    }

    /// KHANDAQ (tester 8265): items picked with "Add", after those already here, and the first of them shown.
    /// Past the limit, or once Send or Close was tapped, they are left out, and a video copied for one of
    /// them is removed.
    func appendItems(_ newItems: [MediaSendPreviewItem]) {
        let room = (didConfirm || didCancel) ? 0 : max(0, maxItemCount - items.count)
        let taken = Array(newItems.prefix(room))
        for case .video(let url, _) in newItems.dropFirst(taken.count) {
            try? FileManager.default.removeItem(at: url)
        }
        // KHANDAQ (media albums): the 21st is refused with a word, not left out silently.
        if newItems.count > taken.count, !didConfirm, !didCancel {
            showLimitNotice()
        }
        guard !taken.isEmpty else {
            return
        }
        let first = items.count
        items.append(contentsOf: taken)
        showItem(at: first)
    }

    private func updateCaptionHeight() {
        let width = captionField.bounds.width > 0 ? captionField.bounds.width : view.bounds.width - 24
        let fittingSize = CGSize(width: width, height: .greatestFiniteMagnitude)
        let measured = captionField.sizeThatFits(fittingSize).height
        let clamped = min(max(measured, Self.captionMinHeight), Self.captionMaxHeight)
        captionHeightConstraint?.update(offset: clamped)
        captionField.isScrollEnabled = measured > Self.captionMaxHeight
    }

    func textViewDidChange(_ textView: UITextView) {
        updateCaptionHeight()
        refreshAlbumSummary()
        view.layoutIfNeeded()
    }

    func textView(_ textView: UITextView, shouldChangeTextIn range: NSRange, replacementText text: String) -> Bool {
        if text == "\n" {
            dismissKeyboard()
            return false
        }
        return true
    }

    private func showItem(at index: Int) {
        guard items.indices.contains(index) else {
            return
        }

        // KHANDAQ (inbox #83): the video of the page left stops and its player goes.
        stopInlinePlayer()
        currentIndex = index
        let requestToken = UUID()
        previewRequestToken = requestToken

        showCounter()
        counterLabel.isHidden = false
        addButton.isHidden = items.count >= maxItemCount
        refreshAlbumControls()

        // KHANDAQ (inbox #83): a video has nothing for the pencil, and shows none, as on Android; a grey one took a
        // tap that did nothing. Hidden, not taken out: its room stays, so the caption keeps its place and its lines
        // as the pages of photos and videos turn, and a tap on that room reaches no control.
        switch items[index] {
        case .image(let image, _):
            imageView.image = image
            playButton.isHidden = true
            editButton.isHidden = false
        case .video(let url, _):
            playButton.isHidden = false
            editButton.isHidden = true
            imageView.image = nil
            Self.previewQueue.async {
                let frame = Self.previewFrame(for: url)
                DispatchQueue.main.async { [weak self] in
                    guard let self = self,
                          self.previewRequestToken == requestToken,
                          self.currentIndex == index else {
                        return
                    }
                    self.imageView.image = frame
                }
            }
        }
    }

    @objc private func showNextItem() {
        guard currentIndex + 1 < items.count else {
            return
        }
        showItem(at: currentIndex + 1)
    }

    @objc private func showPreviousItem() {
        guard currentIndex > 0 else {
            return
        }
        showItem(at: currentIndex - 1)
    }

    @objc private func dismissKeyboard() {
        view.endEditing(true)
    }

    @objc private func cancelTapped() {
        didCancel = true
        dismissKeyboard()
        delegate?.mediaSendPreviewControllerDidCancel(self)
    }

    @objc private func sendTapped() {
        guard !didConfirm, sendAllowed else {
            return
        }
        didConfirm = true
        dismissKeyboard()
        let caption = captionField.text.trimmingCharacters(in: .whitespacesAndNewlines)
        delegate?.mediaSendPreviewController(self, didConfirm: items, caption: caption)
    }

    private static func previewFrame(for url: URL) -> UIImage? {
        guard FileManager.default.fileExists(atPath: url.path) else {
            return nil
        }

        let asset = AVURLAsset(url: url, options: [AVURLAssetPreferPreciseDurationAndTimingKey: false])
        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        generator.maximumSize = CGSize(width: 720, height: 720)
        generator.requestedTimeToleranceBefore = kCMTimePositiveInfinity
        generator.requestedTimeToleranceAfter = kCMTimePositiveInfinity

        do {
            let cgImage = try generator.copyCGImage(at: kCMTimeZero, actualTime: nil)
            return UIImage(cgImage: cgImage)
        } catch {
            return nil
        }
    }
}

// MARK: - Albums

/// KHANDAQ (media albums, DESIGN-media-albums.md 1.1): the strip under the picture, where a thumbnail is dragged to a new
/// place; the remove control of the item shown; the "Group" switch, on each time; the caption limit of an album; and the
/// line that says what goes.
extension MediaSendPreviewController: UICollectionViewDataSource, UICollectionViewDelegateFlowLayout {
    /// The items go as one album: two to twenty, offered, with "Group" on.
    var sendsAsAlbum: Bool {
        return offersAlbum && groupSwitch.isOn && (MediaAlbum.minCount...MediaAlbum.maxCount).contains(items.count)
    }

    /// The caption of an album fits its one message; any other caption goes in parts, as before. KHANDAQ (GRP-37,
    /// docs/LARGE-FILES.md 11.4, Too long): and one that goes in the fields of a BEGIN has room in them.
    var captionFits: Bool {
        guard captionHasRoom else {
            return false
        }
        return !sendsAsAlbum || MediaAlbum.captionFits(captionField.text.trimmingCharacters(in: .whitespacesAndNewlines))
    }

    /// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): whether the caption, trimmed, has room in the fields of
    /// the first BEGIN of the last item, where it goes there (captionRoom); an empty one takes none.
    var captionHasRoom: Bool {
        let caption = captionField.text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let room = captionRoom, !caption.isEmpty else {
            return true
        }
        return room(caption)
    }

    fileprivate var sendAllowed: Bool {
        return captionFits && !items.isEmpty
    }

    /// What the line over Send says: "Album: 5 photos, 12.4 MB", the size once every item is counted; the caption's
    /// warning past its limit; nil when it says nothing. KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): a
    /// caption with no room in the fields of a BEGIN says so over one item too, and with Group off.
    var albumSummary: String? {
        guard captionHasRoom else {
            return String(localized: "media_album_caption_too_long")
        }
        guard sendsAsAlbum else {
            return nil
        }
        guard captionFits else {
            return String(localized: "media_album_caption_too_long")
        }
        let videos = items.filter { if case .video = $0 { return true } else { return false } }.count
        let title = MediaAlbum.title(count: items.count, videos: videos)
        let counted = items.compactMap { itemBytes[Self.itemKey($0)] }
        guard counted.count == items.count else {
            return title
        }
        return String(localized: "media_send_summary_format", title, AirByteSize.text(counted.reduce(0, +)))
    }

    fileprivate func installAlbumControls() {
        guard offersAlbum else {
            return
        }
        removeButton.setImage(UIImage(systemName: "trash",
                                      withConfiguration: UIImage.SymbolConfiguration(pointSize: 17, weight: .semibold)), for: .normal)
        removeButton.tintColor = .white
        removeButton.accessibilityLabel = String(localized: "media_send_remove")
        removeButton.accessibilityIdentifier = "media.preview.remove"
        removeButton.backgroundColor = UIColor.black.withAlphaComponent(0.35)
        removeButton.layer.cornerRadius = 22
        removeButton.addTarget(self, action: #selector(removeTapped), for: .touchUpInside)
        view.addSubview(removeButton)
        removeButton.snp.makeConstraints { make in
            make.top.equalTo(view.safeAreaLayoutGuide.snp.top).offset(8)
            make.trailing.equalTo(addButton.snp.leading).offset(-8)
            make.width.height.equalTo(44)
        }

        stripLayout.scrollDirection = .horizontal
        // KHANDAQ (redesign v2, C05 preview): the kit's strip thumbnail; the strip stands in the middle
        // (insetForSectionAt).
        stripLayout.itemSize = CGSize(width: KQSize.stripThumb, height: KQSize.stripThumb)
        stripLayout.minimumLineSpacing = 6
        strip.backgroundColor = .clear
        strip.showsHorizontalScrollIndicator = false
        strip.dataSource = self
        strip.delegate = self
        strip.register(MediaSendStripCell.self, forCellWithReuseIdentifier: MediaSendStripCell.reuseId)
        strip.accessibilityIdentifier = "media.preview.strip"
        let drag = UILongPressGestureRecognizer(target: self, action: #selector(stripDragged(_:)))
        drag.minimumPressDuration = 0.2
        strip.addGestureRecognizer(drag)
        view.addSubview(strip)
        // KHANDAQ (accessibility A-14, WCAG 2.5.7): Move earlier and Move later at the sides of the strip,
        // in its row, which is no higher than the strip: the bottom of the screen grows by nothing. The kit's arrows,
        // fixed-white on round plates of the dark shade over media, which holds them at 4.5:1 over any picture; named
        // with the words of the thumbnails' actions.
        for (button, words, identifier, action) in [
            (earlierButton, "media_album_move_earlier", "media.preview.earlier", #selector(moveShownEarlier)),
            (laterButton, "media_album_move_later", "media.preview.later", #selector(moveShownLater)),
        ] {
            button.tintColor = KQColor.fixedWhite
            button.accessibilityLabel = String(localized: words)
            button.accessibilityIdentifier = identifier
            // UIKit makes a button an element only while an assistive technology runs (MenuAccessibilityTests).
            button.isAccessibilityElement = true
            button.backgroundColor = KQColor.mediaShade
            button.layer.cornerRadius = KQSize.targetIos / 2
            button.addTarget(self, action: action, for: .touchUpInside)
            button.isHidden = true
            view.addSubview(button)
            button.snp.makeConstraints { make in
                make.centerY.equalTo(strip)
                make.width.height.equalTo(KQSize.targetIos)
            }
        }
        earlierButton.snp.makeConstraints { make in
            make.leading.equalToSuperview().offset(8)
        }
        laterButton.snp.makeConstraints { make in
            make.trailing.equalToSuperview().offset(-8)
        }
        pointMoveButtons(rightToLeft: view.effectiveUserInterfaceLayoutDirection == .rightToLeft)
        strip.snp.makeConstraints { make in
            make.leading.equalTo(earlierButton.snp.trailing)
            make.trailing.equalTo(laterButton.snp.leading)
            make.bottom.equalTo(bottomBar.snp.top).offset(-8)
            make.height.equalTo(KQSize.stripThumb + 2 * KQSpace.x2)
        }

        summaryLabel.font = KQFont.font(.label)
        // KHANDAQ (redesign v2, C05 preview, cb85e04ce): the second line on the media ground.
        summaryLabel.textColor = KQColor.mediaInk2
        summaryLabel.adjustsFontSizeToFitWidth = true
        summaryLabel.minimumScaleFactor = 0.8
        summaryLabel.accessibilityIdentifier = "media.preview.summary"
        groupLabel.text = String(localized: "media_album_group_switch")
        groupLabel.font = KQFont.font(.label)
        groupLabel.textColor = .white
        groupLabel.isAccessibilityElement = false
        groupSwitch.isOn = true
        groupSwitch.onTintColor = UIColor(red: 0.01, green: 0.61, blue: 0.49, alpha: 1)
        groupSwitch.accessibilityLabel = String(localized: "media_album_group_switch")
        groupSwitch.accessibilityIdentifier = "media.preview.group"
        groupSwitch.addTarget(self, action: #selector(groupSwitched), for: .valueChanged)
        [summaryLabel, groupLabel, groupSwitch].forEach { albumBar.addSubview($0) }
        groupSwitch.transform = CGAffineTransform(scaleX: 0.8, y: 0.8)
        groupSwitch.snp.makeConstraints { make in
            make.trailing.centerY.equalToSuperview()
        }
        groupLabel.snp.makeConstraints { make in
            make.trailing.equalTo(groupSwitch.snp.leading).offset(-4)
            make.centerY.equalToSuperview()
        }
        summaryLabel.snp.makeConstraints { make in
            make.leading.centerY.equalToSuperview()
            make.trailing.lessThanOrEqualTo(groupLabel.snp.leading).offset(-8)
        }
    }

    /// Shows what the album controls say for the items and the caption now.
    func refreshAlbumControls() {
        guard offersAlbum, isViewLoaded else {
            return
        }
        let several = items.count >= MediaAlbum.minCount
        strip.isHidden = !several
        showMoveButtons(shown: several)
        strip.reloadData()
        if several, items.indices.contains(currentIndex) {
            strip.scrollToItem(at: IndexPath(item: currentIndex, section: 0), at: .centeredHorizontally, animated: false)
        }
        groupLabel.isHidden = !several
        groupSwitch.isHidden = !several
        refreshAlbumSummary()
        countItemBytes()
    }

    /// Shows what the caption changes: the line over Send, and whether Send is on.
    ///
    /// KHANDAQ (APP-13 i5, accessibility A-13, docs/SPOKEN.md section 5, as Android's refreshCaptionLimit): a caption
    /// too long for the album is said by the line that shows it, once as the line comes, after what VoiceOver says
    /// (the key typed), not again at the next keys while it stays; under a lock it waits, as what a screen says by
    /// itself (SpokenGate). The field reads the words as its hint while they stay, as Android's field its error.
    private func refreshAlbumSummary() {
        guard offersAlbum, isViewLoaded else {
            return
        }
        let tooLong = !captionFits
        let comes = tooLong && !captionTooLongShows
        captionTooLongShows = tooLong
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): the bar shows over one item too while it says why Send
        // is held, without the "Group" switch.
        let barShown = items.count >= MediaAlbum.minCount || !captionHasRoom
        albumBarHeight?.update(offset: barShown ? 32 : 0)
        albumBar.isHidden = !barShown
        summaryLabel.text = albumSummary
        summaryLabel.textColor = captionFits ? KQColor.mediaInk2 : UIColor(red: 1, green: 0.55, blue: 0.49, alpha: 1)
        sendButton.isEnabled = sendAllowed
        sendButton.alpha = sendAllowed ? 1 : 0.4
        let words = String(localized: "media_album_caption_too_long")
        captionField.accessibilityHint = tooLong ? words : nil
        if comes {
            SpokenGate.say(words, from: summaryLabel, queued: true, still: { [weak self] in
                self?.captionTooLongShows == true
            })
        }
    }

    @objc private func groupSwitched() {
        refreshAlbumControls()
    }

    @objc private func removeTapped() {
        removeItem(at: currentIndex)
    }

    /// Takes item `index` out of the send; with none left the preview closes and nothing goes.
    func removeItem(at index: Int) {
        guard items.indices.contains(index), !didConfirm else {
            return
        }
        let removed = items.remove(at: index)
        if case .video(let url, _) = removed {
            try? FileManager.default.removeItem(at: url)
        }
        guard !items.isEmpty else {
            cancelTapped()
            return
        }
        showItem(at: min(index, items.count - 1))
    }

    /// Moves item `source` to `destination`, the item shown staying shown; `redraw` false leaves the screen to the
    /// strip that moved it.
    func moveItem(from source: Int, to destination: Int, redraw: Bool = true) {
        guard items.indices.contains(source), items.indices.contains(destination), source != destination else {
            return
        }
        let shown = currentIndex
        let item = items.remove(at: source)
        items.insert(item, at: destination)
        if shown == source {
            currentIndex = destination
        }
        else if source < shown, destination >= shown {
            currentIndex = shown - 1
        }
        else if source > shown, destination <= shown {
            currentIndex = shown + 1
        }
        if redraw {
            showItem(at: currentIndex)
        }
    }

    /// Whether the item at `index` moves `step` places and stays among the `count` that go (Android's movable).
    static func movable(_ index: Int, by step: Int, count: Int) -> Bool {
        return index >= 0 && index < count && index + step >= 0 && index + step < count
    }

    @objc private func moveShownEarlier() {
        moveShown(by: -1)
    }

    @objc private func moveShownLater() {
        moveShown(by: 1)
    }

    /**
     KHANDAQ (accessibility A-14, WCAG 2.5.7 and 2.1.1; Android's moveShown): the item on screen moved one
     place by Move earlier or Move later, by the code a drag moves it with (moveItem). It stays on screen; the strip's
     ring, the places its thumbnails say and the buttons follow it. VoiceOver's focus stays on the button, at an end
     too, where the button is off. With VoiceOver on, the new place is said once, after what VoiceOver says, in the
     words a thumbnail says its place with ("3 of 5"): the ring that shows it is no element of its own
     (docs/SPOKEN.md section 5). Nothing is said without VoiceOver: the strip shows it.
     */
    func moveShown(by step: Int) {
        let from = currentIndex
        guard Self.movable(from, by: step, count: items.count) else {
            return
        }
        moveItem(from: from, to: from + step)
        if Self.voiceOverRunning() {
            let place = String(localized: "media_album_counter_format", from + step + 1, items.count)
            Self.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(place))
        }
    }

    /// KHANDAQ (accessibility A-14, WCAG 2.5.7; Android's showMoves): Move earlier and Move later for the
    /// item on screen: none for one item; each off at its end, in its place, and dimmed, which tells the end.
    /// VoiceOver's focus stays on one that goes off, which reads as dimmed.
    private func showMoveButtons(shown: Bool) {
        for (button, step) in [(earlierButton, -1), (laterButton, 1)] {
            let on = Self.movable(currentIndex, by: step, count: items.count)
            button.isHidden = !shown
            button.isEnabled = on
            button.alpha = on ? 1 : 0.4
        }
    }

    /// KHANDAQ (accessibility A-14): the arrows of Move earlier and Move later point the way the strip runs, mirrored
    /// right to left as the strip is, drawn once for each way (AirIcon.image(_:side:rightToLeft:), as the way back of a
    /// stack).
    private func pointMoveButtons(rightToLeft: Bool) {
        guard offersAlbum, moveGlyphsRightToLeft != rightToLeft else {
            return
        }
        moveGlyphsRightToLeft = rightToLeft
        earlierButton.setImage(AirIcon.image("arrow-left", side: KQSize.icon, rightToLeft: rightToLeft), for: .normal)
        laterButton.setImage(AirIcon.image("arrow-right", side: KQSize.icon, rightToLeft: rightToLeft), for: .normal)
    }

    /// KHANDAQ (accessibility A-14): Move earlier and Move later of the thumbnail at `index`, none past an
    /// end, as Android's thumbnails have them; VoiceOver offers them in place of the words of a drag.
    private func moveActions(at index: Int) -> [UIAccessibilityCustomAction] {
        var actions: [UIAccessibilityCustomAction] = []
        for (step, words) in [(-1, "media_album_move_earlier"), (1, "media_album_move_later")]
            where Self.movable(index, by: step, count: items.count) {
            actions.append(UIAccessibilityCustomAction(name: String(localized: words)) { [weak self] _ in
                return self?.moveThumbnail(at: index, by: step) ?? false
            })
        }
        return actions
    }

    /**
     KHANDAQ (accessibility A-14; Android's moveByAction): the thumbnail at `index` moved one place by its
     action, as a drag moves it (moveItem): the item on screen stays on screen, and every thumbnail says its new place.
     VoiceOver's focus on the thumbnail goes with it to its new place, by a layout change that names it there, where it
     says its words ("Photo, 3 of 5"; docs/SPOKEN.md section 4, the third way); a focus elsewhere stays.
     */
    @discardableResult
    func moveThumbnail(at index: Int, by step: Int) -> Bool {
        guard Self.movable(index, by: step, count: items.count) else {
            return false
        }
        let focused = strip.cellForItem(at: IndexPath(item: index, section: 0)).map { Self.isFocused($0) } ?? false
        moveItem(from: index, to: index + step)
        guard focused else {
            return true
        }
        let moved = IndexPath(item: index + step, section: 0)
        strip.scrollToItem(at: moved, at: .centeredHorizontally, animated: false)
        strip.layoutIfNeeded()
        if let cell = strip.cellForItem(at: moved) {
            Self.post(UIAccessibilityLayoutChangedNotification, cell)
        }
        return true
    }

    fileprivate func showLimitNotice() {
        _ = AirToast.show(String(localized: "media_album_limit"), in: view, above: bottomBar)
    }

    @objc private func stripDragged(_ recognizer: UILongPressGestureRecognizer) {
        switch recognizer.state {
            case .began:
                guard let indexPath = strip.indexPathForItem(at: recognizer.location(in: strip)) else {
                    return
                }
                strip.beginInteractiveMovementForItem(at: indexPath)
            case .changed:
                strip.updateInteractiveMovementTargetPosition(recognizer.location(in: strip))
            case .ended:
                strip.endInteractiveMovement()
            default:
                strip.cancelInteractiveMovement()
        }
    }

    /// Counts the bytes of the items not counted yet, off the main queue, for the summary.
    private func countItemBytes() {
        guard sendsAsAlbum else {
            return
        }
        let pending = items.filter { itemBytes[Self.itemKey($0)] == nil && !itemsBeingCounted.contains(Self.itemKey($0)) }
        guard !pending.isEmpty else {
            return
        }
        itemsBeingCounted.formUnion(pending.map { Self.itemKey($0) })
        let count = imageByteCount
        Self.previewQueue.async { [weak self] in
            var counted: [String: Int64] = [:]
            for item in pending {
                switch item {
                    case .image(let image, _):
                        counted[Self.itemKey(item)] = autoreleasepool { count(image) } ?? 0
                    case .video(let url, _):
                        let size = ((try? FileManager.default.attributesOfItem(atPath: url.path))?[.size] as? NSNumber)?.int64Value
                        counted[Self.itemKey(item)] = size ?? 0
                }
            }
            DispatchQueue.main.async {
                guard let self = self else {
                    return
                }
                self.itemBytes.merge(counted) { first, _ in first }
                self.itemsBeingCounted.subtract(counted.keys)
                self.summaryLabel.text = self.albumSummary
            }
        }
    }

    fileprivate static func itemKey(_ item: MediaSendPreviewItem) -> String {
        switch item {
            case .image(let image, _):
                return "image:\(ObjectIdentifier(image).hashValue)"
            case .video(let url, _):
                return "video:" + url.path
        }
    }

    /// KHANDAQ (redesign v2, C05 preview, as Android's f7d03dd9e): a strip narrower than the screen stands in its
    /// middle; a longer one fills the width and scrolls.
    func collectionView(_ collectionView: UICollectionView, layout collectionViewLayout: UICollectionViewLayout,
                        insetForSectionAt section: Int) -> UIEdgeInsets {
        let count = CGFloat(collectionView.numberOfItems(inSection: section))
        let content = count * stripLayout.itemSize.width + max(0, count - 1) * stripLayout.minimumLineSpacing
        let side = max(0, ((collectionView.bounds.width - content) / 2).rounded(.down))
        return UIEdgeInsets(top: 0, left: side, bottom: 0, right: side)
    }

    func collectionView(_ collectionView: UICollectionView, numberOfItemsInSection section: Int) -> Int {
        return items.count
    }

    func collectionView(_ collectionView: UICollectionView, cellForItemAt indexPath: IndexPath) -> UICollectionViewCell {
        let cell = collectionView.dequeueReusableCell(withReuseIdentifier: MediaSendStripCell.reuseId, for: indexPath) as! MediaSendStripCell
        guard items.indices.contains(indexPath.item) else {
            return cell
        }
        let item = items[indexPath.item]
        let key = Self.itemKey(item)
        cell.key = key
        cell.isCurrent = indexPath.item == currentIndex
        // KHANDAQ (accessibility A-14, as Android's thumbnails): its kind and its place in the order they go
        // in, "Photo, 2 of 5", the one on screen selected; Move earlier and Move later in place of the words of a drag.
        let kind: String
        switch item {
            case .image:
                kind = String(localized: "media_label_photo")
            case .video:
                kind = String(localized: "media_label_video")
        }
        let place = String(localized: "media_album_counter_format", indexPath.item + 1, items.count)
        cell.accessibilityLabel = [kind, place].joined(separator: SpokenJoin.current.parts)
        cell.accessibilityCustomActions = moveActions(at: indexPath.item)
        switch item {
            case .image(let image, _):
                cell.imageView.image = image
            case .video(let url, _):
                cell.imageView.image = stripThumbnails[key]
                if stripThumbnails[key] == nil {
                    Self.previewQueue.async { [weak self, weak cell] in
                        let frame = Self.previewFrame(for: url)
                        DispatchQueue.main.async {
                            self?.stripThumbnails[key] = frame
                            if let cell = cell, cell.key == key {
                                cell.imageView.image = frame
                            }
                        }
                    }
                }
        }
        return cell
    }

    func collectionView(_ collectionView: UICollectionView, didSelectItemAt indexPath: IndexPath) {
        showItem(at: indexPath.item)
    }

    func collectionView(_ collectionView: UICollectionView, canMoveItemAt indexPath: IndexPath) -> Bool {
        return true
    }

    func collectionView(_ collectionView: UICollectionView, moveItemAt sourceIndexPath: IndexPath, to destinationIndexPath: IndexPath) {
        moveItem(from: sourceIndexPath.item, to: destinationIndexPath.item, redraw: false)
        // The strip ends its move first; then the page, the counter and the rings follow the new order.
        DispatchQueue.main.async { [weak self] in
            guard let self = self else {
                return
            }
            self.showItem(at: self.currentIndex)
        }
    }
}

/// KHANDAQ (task 14): the counter over the preview, its words clear of its rounded ends.
private final class MediaSendCounterLabel: UILabel {
    private static let inset: CGFloat = 10
    /// Over and under words that may take more lines; one line stands as it always did.
    private static let lineInset: CGFloat = 2

    override func textRect(forBounds bounds: CGRect, limitedToNumberOfLines numberOfLines: Int) -> CGRect {
        let dy = numberOfLines == 1 ? 0 : Self.lineInset
        let text = super.textRect(forBounds: bounds.insetBy(dx: Self.inset, dy: dy),
                                  limitedToNumberOfLines: numberOfLines)
        return text.insetBy(dx: -Self.inset, dy: -dy)
    }

    override func drawText(in rect: CGRect) {
        super.drawText(in: rect.insetBy(dx: Self.inset, dy: numberOfLines == 1 ? 0 : Self.lineInset))
    }
}

/// A thumbnail of the strip; the item shown has a ring.
private final class MediaSendStripCell: UICollectionViewCell {
    static let reuseId = "MediaSendStripCell"
    let imageView = UIImageView()
    var key = ""

    var isCurrent = false {
        didSet {
            contentView.layer.borderWidth = isCurrent ? KQStroke.rule : 0
            // KHANDAQ (accessibility A-14): the thumbnail of the item on screen, which its ring shows, is
            // selected to VoiceOver too.
            accessibilityTraits = isCurrent
                ? UIAccessibilityTraitButton | UIAccessibilityTraitSelected : UIAccessibilityTraitButton
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        imageView.contentMode = .scaleAspectFill
        imageView.clipsToBounds = true
        contentView.addSubview(imageView)
        contentView.layer.cornerRadius = KQRadius.stripThumb
        contentView.layer.cornerCurve = .continuous
        contentView.layer.borderColor = UIColor.white.cgColor
        contentView.clipsToBounds = true
        contentView.backgroundColor = UIColor(white: 0.2, alpha: 1)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        imageView.frame = contentView.bounds
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        imageView.image = nil
        key = ""
    }
}

// KHANDAQ (iOS photo editor): TOCropViewController parity with Android's uCrop: crop/rotate/aspect ratios
// on a photo before sending. The edited image is written back into the (now var) items array and flows out
// through the existing confirm path, so both 1:1 and group send get it with no send-path changes.
extension MediaSendPreviewController: TOCropViewControllerDelegate {
    func cropViewController(_ cropViewController: TOCropViewController,
                            didCropTo image: UIImage,
                            with cropRect: CGRect,
                            angle: Int) {
        if case .image(_, let fileName) = items[currentIndex] {
            items[currentIndex] = .image(image, fileName: fileName)
        }
        cropViewController.dismiss(animated: true) { [weak self] in
            guard let self = self else {
                return
            }
            self.showItem(at: self.currentIndex)
        }
    }

    func cropViewController(_ cropViewController: TOCropViewController, didFinishCancelled cancelled: Bool) {
        cropViewController.dismiss(animated: true)
    }
}

/// KHANDAQ (09.12.2026; design/DESIGN.md, "Our words, not the system's"): the crop editor in our words.
/// TOCropViewController reads its words from its own resource bundle, which the language picked in the app does not
/// reach (only Bundle.main follows it) and which has none in 21 of our 37 languages: there it said Done, Cancel, Reset,
/// Original and Square in English, whatever the app's language. Done and Cancel take ours through its titles, the reset
/// button our name, and its sheet of aspect ratios is ours: the library's choices in its order, the photo's own
/// proportions in our word and Square as 1:1, as Android's crop writes it.
final class KhandaqCropViewController: TOCropViewController {
    override func viewDidLoad() {
        super.viewDidLoad()
        // KHANDAQ (redesign v2, DESIGN.md "Media screens"): the edit of a photo in the dark side, as the preview.
        overrideUserInterfaceStyle = .dark
        doneButtonTitle = String(localized: "nav_edit_done")
        cancelButtonTitle = String(localized: "alert_cancel")
        // KHANDAQ (09.12.2026): Cancel in the ink of media screens, fixed-white, as Android's crop bar (#1154). The
        // library leaves it a system button of no colour of its own, which took the tint every button of the app has,
        // ink: near black on the bar's dark ground in the light theme of the app.
        cancelButtonColor = KQColor.fixedWhite
        toolbar.resetButton.accessibilityLabel = String(localized: "media_crop_set_back")
        toolbar.clampButtonTapped = { [weak self] in
            guard let self = self, let sheet = self.aspectRatioSheet() else {
                return
            }
            self.present(sheet, animated: true)
        }
    }

    /// The titles of the library's presets (TOCropViewControllerAspectRatioPreset, Original to 16:9), turned with the
    /// crop box as the library turns them.
    static func aspectRatioTitles(portrait: Bool) -> [String] {
        let ratios = portrait
            ? ["1:1", "2:3", "3:5", "3:4", "4:5", "5:7", "9:16"]
            : ["1:1", "3:2", "5:3", "4:3", "5:4", "7:5", "16:9"]
        return [String(localized: "media_crop_original")] + ratios
    }

    /// What the library's aspect ratio button does, in our words: a ratio in force is let go, else the sheet of
    /// ratios (nil then); a choice locks the crop box to it.
    func aspectRatioSheet() -> UIAlertController? {
        if cropView.aspectRatioLockEnabled {
            cropView.aspectRatioLockEnabled = false
            toolbar.clampButtonGlowing = false
            return nil
        }
        let sheet = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel))
        let titles = Self.aspectRatioTitles(portrait: cropView.cropBoxAspectRatioIsPortrait)
        for (index, title) in titles.enumerated() {
            guard let preset = TOCropViewControllerAspectRatioPreset(rawValue: index) else {
                continue
            }
            sheet.addAction(UIAlertAction(title: title, style: .default) { [weak self] _ in
                self?.setAspectRatioPreset(preset, animated: true)
                self?.aspectRatioLockEnabled = true
            })
        }
        sheet.modalPresentationStyle = .popover
        sheet.popoverPresentationController?.sourceView = toolbar
        sheet.popoverPresentationController?.sourceRect = toolbar.clampButtonFrame
        return sheet
    }
}

// KHANDAQ (tester 8265): "Add" loads what was picked as the chat's Gallery does (PickedMediaLoader), with the
// banner while it takes long, unless the banner of a video being prepared is up.
extension MediaSendPreviewController: PHPickerViewControllerDelegate {
    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        picker.dismiss(animated: true, completion: nil)

        guard !results.isEmpty else {
            return
        }

        PickedMediaLoader.load(results,
                               movieTypes: PickedMediaLoader.movieTypes,
                               bannerHost: VideoSendProgressOverlay.shared.isShown ? nil : self,
                               message: String(localized: "media_pick_loading")) { [weak self] loaded in
            guard let self = self else {
                // The preview is gone: what was copied for it goes too.
                for case .video(let url, _) in loaded.items {
                    try? FileManager.default.removeItem(at: url)
                }
                return
            }
            // KHANDAQ (task 14): what was not taken is named, why too, also when others came.
            if loaded.items.isEmpty {
                PickedMediaLoader.showProblem(loaded.problem)
                return
            }
            self.appendItems(loaded.items)
            if let problem = loaded.problem {
                PickedMediaLoader.showProblem(problem)
            }
        }
    }
}

/**
 KHANDAQ (tester 8264): drawing, text, shapes and a signature on a photo before it is sent, in the markup of
 QuickLook (iOS 13 and later, no library). Crop and rotate stay with TOCropViewController, as the markup of
 QuickLook has no crop on every iOS the app runs on.

 The photo goes to QuickLook as a JPEG in a folder of its own in the temporary directory, which QuickLook
 overwrites when the markup is saved (or hands over as a copy when it cannot), and the edit comes back to
 the send in place of the photo. The photo in the library is never touched: the picker handed over a copy,
 and this is a copy of that copy. The folder goes when QuickLook closes.
 */
final class MediaMarkupEditor: NSObject {
    /// The photo as QuickLook marks it up.
    let fileURL: URL
    /// Called when QuickLook has closed and the folder is gone.
    var onFinished: (() -> Void)?
    /// KHANDAQ (accessibility, as Android's markup that failed): called on the main queue for an edit QuickLook saved
    /// that could not be read, which is lost.
    var onFailed: (() -> Void)?

    private let directory: URL
    private let onEdited: (UIImage) -> Void

    /// `onEdited` gets each edit QuickLook saves, on the main queue. Nil when the photo could not be written.
    init?(image: UIImage, onEdited: @escaping (UIImage) -> Void) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("media-markup-\(UUID().uuidString)", isDirectory: true)
        let fileURL = directory.appendingPathComponent("photo.jpg")
        guard let data = UIImageJPEGRepresentation(image, 0.95) else {
            return nil
        }
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
            try data.write(to: fileURL, options: .atomic)
        }
        catch {
            try? FileManager.default.removeItem(at: directory)
            return nil
        }
        self.directory = directory
        self.fileURL = fileURL
        self.onEdited = onEdited
        super.init()
    }

    deinit {
        try? FileManager.default.removeItem(at: directory)
    }

    func makePreviewController() -> QLPreviewController {
        let controller = QLPreviewController()
        controller.dataSource = self
        controller.delegate = self
        // KHANDAQ (redesign v2, DESIGN.md "Media screens"): the markup of a photo in the dark side, as the preview.
        controller.overrideUserInterfaceStyle = .dark
        return controller
    }

    /// The edit at `url`, read at once: QuickLook may remove a copy as soon as its call returns.
    private func takeEdit(at url: URL) {
        guard let data = try? Data(contentsOf: url), let image = UIImage(data: data) else {
            let failed = onFailed
            if Thread.isMainThread {
                failed?()
            }
            else {
                DispatchQueue.main.async {
                    failed?()
                }
            }
            return
        }
        if Thread.isMainThread {
            onEdited(image)
        }
        else {
            DispatchQueue.main.async { [onEdited] in
                onEdited(image)
            }
        }
    }

    private func finish() {
        try? FileManager.default.removeItem(at: directory)
        onFinished?()
    }
}

/// The photo as QuickLook shows it: titled by what is done to it, not by the name of the temporary copy.
private final class MarkupItem: NSObject, QLPreviewItem {
    let previewItemURL: URL?
    let previewItemTitle: String? = String(localized: "media_edit_markup")

    init(url: URL) {
        previewItemURL = url
        super.init()
    }
}

extension MediaMarkupEditor: QLPreviewControllerDataSource, QLPreviewControllerDelegate {
    func numberOfPreviewItems(in controller: QLPreviewController) -> Int {
        return 1
    }

    func previewController(_ controller: QLPreviewController, previewItemAt index: Int) -> QLPreviewItem {
        return MarkupItem(url: fileURL)
    }

    func previewController(_ controller: QLPreviewController, editingModeFor previewItem: QLPreviewItem) -> QLPreviewItemEditingMode {
        return .updateContents
    }

    func previewController(_ controller: QLPreviewController, didUpdateContentsOf previewItem: QLPreviewItem) {
        takeEdit(at: fileURL)
    }

    func previewController(_ controller: QLPreviewController, didSaveEditedCopyOf previewItem: QLPreviewItem, at modifiedContentsURL: URL) {
        takeEdit(at: modifiedContentsURL)
    }

    func previewControllerDidDismiss(_ controller: QLPreviewController) {
        finish()
    }
}
