// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// KHANDAQ (Figma): custom in-chat media viewer replacing QuickLook.
// Fullscreen swipe gallery across all chat media, pinch-zoom photos, AVPlayer
// video, and an overlay with back + sender/date, forward/delete, and a
// thumbnail strip for multi-item sets.

import AVFoundation
import AVKit
import MobileCoreServices
import SnapKit
import UIKit

struct GalleryItem {
    let url: URL
    let isVideo: Bool
    let senderName: String
    let date: Date
    /// KHANDAQ (media albums, DESIGN-media-albums.md 5.5): where the item stands in its album; nil out of one.
    var album: GalleryAlbumPlace? = nil
    /// KHANDAQ (inbox #137, docs/DESIGN-history-new-members.md rule 31): "Preview only: ..." for a picture a new member
    /// got as a preview; nil for any other.
    var previewOnlyNote: String? = nil
    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.4): sends this item of ours that failed alone again, under its id; nil
    /// for any other item.
    var sendAgain: (() -> Void)? = nil
    /// KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): the row of the message this item shows, for the viewer to
    /// close when it goes at its end; nil when the viewer does not know it.
    var messageId: String? = nil
}

/// KHANDAQ (media albums, DESIGN-media-albums.md 5.5): an item's place among the items of its album the viewer has, and
/// the album's caption.
struct GalleryAlbumPlace: Equatable {
    let place: Int
    let count: Int
    let caption: String?
}

protocol MediaGalleryViewControllerDelegate: AnyObject {
    func mediaGallery(_ controller: MediaGalleryViewController, didRequestForwardAt index: Int)
    func mediaGallery(_ controller: MediaGalleryViewController, didRequestDeleteAt index: Int)
}

final class MediaGalleryViewController: UIViewController {
    weak var delegate: MediaGalleryViewControllerDelegate?

    private let items: [GalleryItem]
    private var currentIndex: Int

    private static let brandTeal = UIColor(red: 0.01, green: 0.61, blue: 0.49, alpha: 1)
    /// KHANDAQ (redesign v2, C05 viewer): a thumbnail of the strip, the kit's strip-thumb.
    private static let thumbSize: CGFloat = KQSize.stripThumb

    private let collectionView: UICollectionView
    private let topBar = UIView()
    private let backButton = UIButton(type: .system)
    private let titleLabel = UILabel()
    private let dateLabel = UILabel()
    /// KHANDAQ (media albums): "2 of 5" over an item of an album, and the album's caption over the thumbnails.
    private let albumCounterLabel = UILabel()
    private let albumCaptionBox = UIView()
    private let albumCaptionLabel = UILabel()
    private let titleStack = UIStackView()
    /// KHANDAQ (tester 8263): the photo or the video shown, to another app, to Photos or to Files: the system
    /// share sheet, as QuickLook has it for the other files.
    private let shareButton = UIButton(type: .system)
    private let forwardButton = MediaViewerForwardButton.make()
    private let deleteButton = UIButton(type: .system)
    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.4): Send again on an item of ours that failed, over the caption, or
    /// over the thumbnails when there is none.
    private let sendAgainButton = UIButton(type: .system)
    private var sendAgainOverCaption: Constraint?
    private var sendAgainOverThumbs: Constraint?
    /// The items sent again from here: once each, while the viewer is open.
    private var sentAgain = Set<Int>()
    private let thumbsCollection: UICollectionView

    // KHANDAQ (#207): tap a photo to hide the top bar + action row for an edge-to-edge view.
    private var chromeHidden = false

    /// KHANDAQ (inbox #83): the player of the video page shown, playing in that page; nil on a photo, on a video
    /// that is not on this device, and once its page or the gallery is left. One at a time.
    private var inlinePlayer: InlineVideoPlayer?
    /// The page `inlinePlayer` is in.
    private weak var inlinePlayerPage: MediaPageCell?

    /// KHANDAQ (inbox #92): the black behind the pages, which fades as a page follows the swipe to close, and under it
    /// a still picture of the screen the gallery was opened over, which shows through.
    private let backdrop = UIView()
    private var underlay: UIView?
    /// The page following the swipe to close, from the start of the swipe until it is back in place.
    private weak var swipePage: MediaPageCell?
    /// Whether the bars were hidden when the swipe started: a page that goes back brings them back as they were.
    private var chromeHiddenBeforeSwipe = false
    /// The controls and the black of a video's player before the swipe hid and cleared them.
    private var playerLookBeforeSwipe: (showsControls: Bool, background: UIColor?)?
    /// A page going back to its place or leaving the screen: no swipe starts meanwhile.
    private var swipeAnimator: UIViewPropertyAnimator?
    /// Reduce Motion, as the system has it. A var so that the tests can stand in for the setting.
    static var isReduceMotionEnabled: () -> Bool = {
        return UIAccessibilityIsReduceMotionEnabled()
    }
    /// The system's still picture of the screen the gallery opens over, while that screen is in a window; nil when the
    /// system gives none. A var so that the tests can stand in for a system that gives none.
    static var systemSnapshot: (UIView) -> UIView? = { screen in
        return screen.window == nil ? nil : screen.snapshotView(afterScreenUpdates: false)
    }

    init(items: [GalleryItem], startIndex: Int) {
        self.items = items
        self.currentIndex = max(0, min(startIndex, max(0, items.count - 1)))

        let layout = UICollectionViewFlowLayout()
        layout.scrollDirection = .horizontal
        layout.minimumLineSpacing = 0
        layout.minimumInteritemSpacing = 0
        collectionView = UICollectionView(frame: .zero, collectionViewLayout: layout)

        let thumbLayout = UICollectionViewFlowLayout()
        thumbLayout.scrollDirection = .horizontal
        thumbLayout.itemSize = CGSize(width: MediaGalleryViewController.thumbSize,
                                      height: MediaGalleryViewController.thumbSize)
        thumbLayout.minimumLineSpacing = 6
        thumbsCollection = UICollectionView(frame: .zero, collectionViewLayout: thumbLayout)

        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .fullScreen
        // KHANDAQ (redesign v2, DESIGN.md "Media screens", c3b08921a): drawn in the dark side of the theme in force,
        // black with the black background, with the person's dark colours.
        overrideUserInterfaceStyle = .dark
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6; the audit of MSG-34, 2l): a message the viewer holds
        // went at its end, its file with it: the viewer closes (its video stops as it goes).
        NotificationCenter.default.addObserver(self, selector: #selector(autoDeleteRemoved(_:)),
                                               name: .octAutoDeleteDidRemoveMessages, object: nil)
        view.backgroundColor = .black
        installBackdrop()
        installPager()
        installOverlay()
        installDismissSwipe()
        DispatchQueue.main.async { [weak self] in
            guard let self = self, self.items.indices.contains(self.currentIndex) else { return }
            self.collectionView.scrollToItem(at: IndexPath(item: self.currentIndex, section: 0),
                                             at: .centeredHorizontally, animated: false)
            self.updateOverlayForCurrentItem()
            self.syncThumbStrip()
            // The page shown is laid out now: its video starts, unless the gallery is not on the screen yet: the pages
            // are laid out anew as it comes there, which took the player out, and viewDidAppear started it once more.
            self.collectionView.layoutIfNeeded()
            if self.view.window != nil {
                self.syncInlinePlayer()
            }
        }
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        // The first time the gallery comes up: while it is being presented, or later where the system put its appearance
        // off until the presentation ended. Once there, the picture stays (installUnderlay).
        installUnderlay()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        syncInlinePlayer()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        // Only when the gallery goes: the full screen of the player is presented over it too.
        if isGoing {
            stopInlinePlayer()
        }
    }

    /// The gallery is on its way out: dismissed, taken from its parent, or the screen under it is dismissed.
    private var isGoing: Bool {
        return isBeingDismissed || isMovingFromParentViewController || presentingViewController?.isBeingDismissed == true
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        inlinePlayerPage?.playerInsets = inlinePlayerInsets()
        if let underlay = underlay {
            // Turned to another orientation, the screen under the gallery is no longer the one pictured.
            underlay.isHidden = underlay.bounds.size != view.bounds.size
        }
    }

    override var prefersStatusBarHidden: Bool { true }

    private func installPager() {
        collectionView.isPagingEnabled = true
        collectionView.showsHorizontalScrollIndicator = false
        // Clear over the backdrop, black as before, which the swipe to close fades.
        collectionView.backgroundColor = .clear
        collectionView.dataSource = self
        collectionView.delegate = self
        collectionView.register(MediaPageCell.self, forCellWithReuseIdentifier: MediaPageCell.reuseId)
        if #available(iOS 11.0, *) {
            collectionView.contentInsetAdjustmentBehavior = .never
        }
        view.addSubview(collectionView)
        collectionView.snp.makeConstraints { make in
            make.edges.equalToSuperview()
        }
    }

    private func installOverlay() {
        // Top bar: back + (sender name / date)
        topBar.backgroundColor = .clear
        view.addSubview(topBar)
        topBar.snp.makeConstraints { make in
            make.top.leading.trailing.equalToSuperview()
        }

        // "Backward" turns with the layout in Arabic; a typed angle mark had no name for VoiceOver.
        backButton.setImage(UIImage(systemName: "chevron.backward",
                                    withConfiguration: UIImage.SymbolConfiguration(pointSize: 17, weight: .semibold)), for: .normal)
        backButton.tintColor = .white
        backButton.accessibilityLabel = String(localized: "qr_close_button")
        backButton.accessibilityIdentifier = "media.gallery.close"
        backButton.backgroundColor = UIColor.black.withAlphaComponent(0.35)
        backButton.layer.cornerRadius = 20
        backButton.addTarget(self, action: #selector(closeTapped), for: .touchUpInside)
        topBar.addSubview(backButton)
        backButton.snp.makeConstraints { make in
            make.top.equalTo(view.safeAreaLayoutGuide.snp.top).offset(6)
            make.leading.equalToSuperview().offset(10)
            make.width.height.equalTo(40)
            make.bottom.equalToSuperview().offset(-10)
        }

        titleLabel.textColor = .white
        titleLabel.font = KQFont.unscaled(.body, weight: 600)
        titleLabel.textAlignment = .center
        // KHANDAQ (redesign v2, C05 viewer, cb85e04ce): the second line on the media ground.
        dateLabel.textColor = KQColor.mediaInk2
        dateLabel.font = KQFont.unscaled(.caption)
        dateLabel.textAlignment = .center
        dateLabel.accessibilityIdentifier = "media.gallery.date"

        titleStack.axis = .vertical
        titleStack.alignment = .center
        titleStack.spacing = 1
        titleStack.addArrangedSubview(titleLabel)
        titleStack.addArrangedSubview(dateLabel)
        albumCounterLabel.textColor = KQColor.mediaInk2
        albumCounterLabel.font = KQFont.tabular(KQFont.unscaled(.caption, weight: 500))
        albumCounterLabel.textAlignment = .center
        albumCounterLabel.accessibilityIdentifier = "media.gallery.album.counter"
        albumCounterLabel.isHidden = true
        titleStack.addArrangedSubview(albumCounterLabel)
        titleStack.backgroundColor = UIColor.black.withAlphaComponent(0.35)
        titleStack.isLayoutMarginsRelativeArrangement = true
        titleStack.layoutMargins = UIEdgeInsets(top: 4, left: 14, bottom: 4, right: 14)
        titleStack.layer.cornerRadius = 16
        titleStack.clipsToBounds = true
        topBar.addSubview(titleStack)
        titleStack.snp.makeConstraints { make in
            make.centerX.equalToSuperview()
            make.centerY.equalTo(backButton)
        }

        shareButton.setImage(UIImage(systemName: "square.and.arrow.up",
                                     withConfiguration: UIImage.SymbolConfiguration(pointSize: 17, weight: .semibold)), for: .normal)
        shareButton.tintColor = .white
        shareButton.accessibilityLabel = String(localized: "air_first_share")
        shareButton.accessibilityIdentifier = "media.gallery.share"
        shareButton.backgroundColor = UIColor.black.withAlphaComponent(0.35)
        shareButton.layer.cornerRadius = 20
        shareButton.addTarget(self, action: #selector(shareTapped), for: .touchUpInside)
        topBar.addSubview(shareButton)
        shareButton.snp.makeConstraints { make in
            make.trailing.equalToSuperview().offset(-10)
            make.centerY.equalTo(backButton)
            make.width.height.equalTo(40)
        }

        // Bottom controls: forward (left) + delete (right), thumbnails above
        // Icons, not text glyphs (redesign stage 3: no arrows or emoji typed into the interface).
        // KHANDAQ (20.12.2026, main): Forward of the message menu (msg-action-forward), pointing the way the app's
        // language runs as the menu's does (#1898); the system's arrow pointed right in Arabic too. The button draws it
        // the way it lays itself out (MediaViewerForwardButton).
        forwardButton.tintColor = .white
        forwardButton.accessibilityLabel = String(localized: "chat_forward_action")
        forwardButton.accessibilityIdentifier = "media.gallery.forward"
        forwardButton.backgroundColor = UIColor.black.withAlphaComponent(0.35)
        forwardButton.layer.cornerRadius = 22
        forwardButton.addTarget(self, action: #selector(forwardTapped), for: .touchUpInside)
        view.addSubview(forwardButton)
        forwardButton.snp.makeConstraints { make in
            make.leading.equalToSuperview().offset(16)
            make.bottom.equalTo(view.safeAreaLayoutGuide.snp.bottom).offset(-14)
            make.width.height.equalTo(44)
        }

        deleteButton.setImage(AirIcon.image("trash"), for: .normal)
        deleteButton.tintColor = .white
        deleteButton.accessibilityLabel = String(localized: "alert_delete")
        deleteButton.backgroundColor = UIColor.black.withAlphaComponent(0.35)
        deleteButton.layer.cornerRadius = 22
        deleteButton.addTarget(self, action: #selector(deleteTapped), for: .touchUpInside)
        view.addSubview(deleteButton)
        deleteButton.snp.makeConstraints { make in
            make.trailing.equalToSuperview().offset(-16)
            make.centerY.equalTo(forwardButton)
            make.width.height.equalTo(44)
        }

        // forward/delete require message-level actions wired to the submanagers; hidden until
        // that logic is verified on-device (viewer replaces QuickLook's view/zoom/video meanwhile).
        forwardButton.isHidden = true
        deleteButton.isHidden = true

        // Thumbnail strip (only for multi-item sets)
        thumbsCollection.backgroundColor = .clear
        thumbsCollection.showsHorizontalScrollIndicator = false
        thumbsCollection.dataSource = self
        thumbsCollection.delegate = self
        thumbsCollection.register(ThumbCell.self, forCellWithReuseIdentifier: ThumbCell.reuseId)
        thumbsCollection.isHidden = items.count <= 1
        view.addSubview(thumbsCollection)
        thumbsCollection.snp.makeConstraints { make in
            make.leading.equalTo(forwardButton.snp.trailing).offset(10)
            make.trailing.equalTo(deleteButton.snp.leading).offset(-10)
            make.centerY.equalTo(forwardButton)
            make.height.equalTo(Self.thumbSize)
        }

        // KHANDAQ (media albums, DESIGN-media-albums.md 5.5): the caption of the album, over the thumbnails.
        albumCaptionBox.backgroundColor = UIColor.black.withAlphaComponent(0.45)
        albumCaptionBox.layer.cornerRadius = 12
        albumCaptionBox.isHidden = true
        view.addSubview(albumCaptionBox)
        albumCaptionBox.snp.makeConstraints { make in
            make.leading.equalToSuperview().offset(16)
            make.trailing.equalToSuperview().offset(-16)
            make.bottom.equalTo(thumbsCollection.snp.top).offset(-10)
        }
        albumCaptionLabel.textColor = .white
        albumCaptionLabel.font = KQFont.font(.label, weight: 400)
        albumCaptionLabel.adjustsFontForContentSizeCategory = true
        albumCaptionLabel.numberOfLines = 4
        albumCaptionLabel.textAlignment = .natural
        albumCaptionLabel.accessibilityIdentifier = "media.gallery.album.caption"
        albumCaptionBox.addSubview(albumCaptionLabel)
        albumCaptionLabel.snp.makeConstraints { make in
            make.edges.equalToSuperview().inset(UIEdgeInsets(top: 8, left: 12, bottom: 8, right: 12))
        }

        // KHANDAQ (task 14, DESIGN-media-albums.md 1.4): Send again, the words with the glyph of the cell that failed, on
        // the shade of the marks over a picture. Its words take the label role (APP-05) and the button grows with them.
        var look = UIButton.Configuration.filled()
        look.image = UIImage(systemName: "arrow.clockwise",
                             withConfiguration: UIImage.SymbolConfiguration(pointSize: 14, weight: .semibold))
        look.imagePadding = KQSpace.x6
        look.title = String(localized: "air_file_retry_outgoing")
        look.titleTextAttributesTransformer = UIConfigurationTextAttributesTransformer { attributes in
            var attributes = attributes
            attributes.font = KQFont.font(.label, weight: 600)
            return attributes
        }
        look.baseForegroundColor = KQColor.fixedWhite
        look.baseBackgroundColor = KQColor.mediaShade
        look.cornerStyle = .capsule
        look.contentInsets = NSDirectionalEdgeInsets(top: KQSpace.x8, leading: KQSpace.x16, bottom: KQSpace.x8,
                                                     trailing: KQSpace.x16)
        sendAgainButton.configuration = look
        sendAgainButton.accessibilityIdentifier = "media.gallery.sendAgain"
        sendAgainButton.isHidden = true
        sendAgainButton.addTarget(self, action: #selector(sendAgainTapped), for: .touchUpInside)
        view.addSubview(sendAgainButton)
        sendAgainButton.snp.makeConstraints { make in
            make.centerX.equalToSuperview()
            make.leading.greaterThanOrEqualToSuperview().offset(KQSpace.x16)
            sendAgainOverThumbs = make.bottom.equalTo(thumbsCollection.snp.top).offset(-KQSpace.x10).constraint
        }
        // Taken in place of the one over the thumbnails while a caption shows (updateOverlayForCurrentItem).
        sendAgainOverCaption = sendAgainButton.snp.prepareConstraints { make in
            make.bottom.equalTo(albumCaptionBox.snp.top).offset(-KQSpace.x10)
        }.first
    }

    private func updateOverlayForCurrentItem() {
        guard items.indices.contains(currentIndex) else { return }
        let item = items[currentIndex]
        titleLabel.text = item.senderName
        titleLabel.isHidden = item.senderName.isEmpty
        dateLabel.text = MediaGalleryViewController.when(item.date)
        if let album = item.album, album.count > 1 {
            albumCounterLabel.text = String(localized: "media_album_counter_format", album.place, album.count)
            albumCounterLabel.isHidden = false
        }
        else {
            albumCounterLabel.text = nil
            albumCounterLabel.isHidden = true
        }
        // KHANDAQ (inbox #137, rule 31): a picture a new member got as a preview says so over the caption.
        let caption = [item.previewOnlyNote ?? "", item.album?.caption ?? ""].filter { !$0.isEmpty }.joined(separator: "\n")
        albumCaptionLabel.text = caption.isEmpty ? nil : caption
        albumCaptionBox.isHidden = caption.isEmpty
        // KHANDAQ (task 14): Send again on an item of ours that failed, until it is sent again from here.
        sendAgainButton.isHidden = item.sendAgain == nil || sentAgain.contains(currentIndex)
        if albumCaptionBox.isHidden {
            sendAgainOverCaption?.deactivate()
            sendAgainOverThumbs?.activate()
        }
        else {
            sendAgainOverThumbs?.deactivate()
            sendAgainOverCaption?.activate()
        }
        view.setNeedsLayout()
    }

    @objc private func closeTapped() {
        closeGallery(animated: true)
    }

    @objc private func autoDeleteRemoved(_ note: Notification) {
        let gone = Set(note.userInfo?[kOCTAutoDeleteRemovedIdentifiersKey] as? [String] ?? [])
        guard !gone.isEmpty, items.contains(where: { $0.messageId.map(gone.contains) == true }) else {
            return
        }
        closeGallery(animated: true)
    }

    /// KHANDAQ (inbox #92): the one way the gallery closes: its back button, the swipe to close (once the page has left
    /// the screen, so with no animation of its own) and the escape of VoiceOver. The video stops as the gallery goes
    /// (viewWillDisappear).
    private func closeGallery(animated: Bool) {
        dismiss(animated: animated, completion: nil)
    }

    /// KHANDAQ (inbox #92): VoiceOver's escape, the two-finger Z, closes the gallery as its back button does.
    override func accessibilityPerformEscape() -> Bool {
        closeGallery(animated: true)
        return true
    }

    @objc private func shareTapped() {
        guard let sheet = makeShareSheet() else {
            return
        }
        present(sheet, animated: true, completion: nil)
    }

    /// KHANDAQ (tester 8263): the share sheet for the file shown: Save Image or Save Video, Save to Files,
    /// another app. Nil while that file is not on this device.
    func makeShareSheet() -> UIActivityViewController? {
        guard items.indices.contains(currentIndex) else {
            return nil
        }
        let url = items[currentIndex].url
        guard FileManager.default.fileExists(atPath: url.path) else {
            return nil
        }
        // KHANDAQ (task 18, I8): a file of the open second space is shared from a copy that goes with the sheet.
        // KHANDAQ (MED-29, 27.12.2026): a picture named without a known extension goes as a link to it under its
        // name with the extension of its bytes, removed with the sheet too, as Save to phone gives it
        // (MediaAlbumActions.sheetFiles), so that the sheet offers to save it as a picture.
        let links = SheetPictureLinks()
        guard let shared = MediaAlbumActions.sheetFiles([url.path], links: links).first else {
            return nil
        }
        let sheet = UIActivityViewController(activityItems: [URL(fileURLWithPath: shared)], applicationActivities: nil)
        SpaceCopyHolder.keep(url.path, by: sheet)
        links.keep(by: sheet)
        sheet.popoverPresentationController?.sourceView = shareButton
        sheet.popoverPresentationController?.sourceRect = shareButton.bounds
        return sheet
    }

    /// KHANDAQ (inbox #83): the video of the page shown plays in that page at once, with the controls of the system
    /// (pause, the time bar, the sound, full screen), as Android's viewer plays one; the page with a play button
    /// and the player screen presented over it were a step too many. The player of a page that is no longer shown
    /// stops and goes, so however fast the pages turn there is one. A video not on this device has none. During a
    /// call the video does not start by itself: its player stands paused under the play button of the page.
    private func syncInlinePlayer() {
        let page = collectionView.cellForItem(at: IndexPath(item: currentIndex, section: 0)) as? MediaPageCell
        if inlinePlayer != nil, let page = page, page === inlinePlayerPage {
            return
        }
        stopInlinePlayer()
        // KHANDAQ (iOS batch 10): a gallery on its way out, or off the screen, starts no player. A call that came late,
        // the end of an appearance put off until the gallery had begun to go, or a page that settled after it closed,
        // started one that played on with no gallery left to stop it.
        guard !isGoing, view.window != nil,
              items.indices.contains(currentIndex), items[currentIndex].isVideo, let videoPage = page,
              let player = InlineVideoPlayer(url: items[currentIndex].url) else {
            return
        }
        // A tap on the video shows and hides the player's controls, not the bars: they come back for it.
        setChromeHidden(false)
        videoPage.playerInsets = inlinePlayerInsets()
        let waitsForTap = InlineVideoPlayer.isCallActive()
        videoPage.inlinePlayerWaits = waitsForTap
        videoPage.showsInlinePlayer = true
        player.attach(to: self, in: videoPage.playerContainer, playing: !waitsForTap)
        inlinePlayer = player
        inlinePlayerPage = videoPage
    }

    private func stopInlinePlayer() {
        inlinePlayer?.detach()
        inlinePlayerPage?.inlinePlayerWaits = false
        inlinePlayerPage?.showsInlinePlayer = false
        inlinePlayer = nil
        inlinePlayerPage = nil
    }

    /// KHANDAQ (inbox #83): the room of the player in its page, under the top bar and over the thumbnails, so the
    /// controls of the player and the buttons of the gallery never cover each other.
    func inlinePlayerInsets() -> UIEdgeInsets {
        let top = topBar.frame.maxY
        var bottom = thumbsCollection.isHidden
            ? view.bounds.maxY - view.safeAreaInsets.bottom
            : thumbsCollection.frame.minY - 8
        // KHANDAQ (media albums): and over an album's caption.
        if !albumCaptionBox.isHidden {
            bottom = min(bottom, albumCaptionBox.frame.minY - 8)
        }
        // KHANDAQ (task 14): and over Send again.
        if !sendAgainButton.isHidden {
            bottom = min(bottom, sendAgainButton.frame.minY - 8)
        }
        return UIEdgeInsets(top: top, left: 0, bottom: max(0, view.bounds.maxY - bottom), right: 0)
    }

    // KHANDAQ (#207): fade the chrome in/out. Alpha (not isHidden) so already-hidden controls
    // (forward/delete when no delegate action, single-item thumb strip) stay hidden.
    private func toggleChrome() {
        // KHANDAQ (inbox #83): a tap by a playing video keeps the bars; the player has its own controls to show.
        guard inlinePlayer == nil else {
            return
        }
        setChromeHidden(!chromeHidden)
    }

    private func setChromeHidden(_ hidden: Bool) {
        guard hidden != chromeHidden else {
            return
        }
        chromeHidden = hidden
        let a: CGFloat = chromeHidden ? 0 : 1
        UIView.animate(withDuration: 0.22) {
            self.topBar.alpha = a
            self.forwardButton.alpha = a
            self.deleteButton.alpha = a
            self.thumbsCollection.alpha = a
            self.albumCaptionBox.alpha = a
            self.sendAgainButton.alpha = a
        }
    }

    @objc private func forwardTapped() {
        delegate?.mediaGallery(self, didRequestForwardAt: currentIndex)
    }

    @objc private func deleteTapped() {
        delegate?.mediaGallery(self, didRequestDeleteAt: currentIndex)
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.4): sends the item shown again, once; its cell in the chat shows it go.
    @objc private func sendAgainTapped() {
        guard items.indices.contains(currentIndex), let sendAgain = items[currentIndex].sendAgain,
              sentAgain.insert(currentIndex).inserted else {
            return
        }
        sendAgain()
        updateOverlayForCurrentItem()
    }

    static func isVideoFile(_ name: String) -> Bool {
        let ext = (name as NSString).pathExtension.lowercased()
        return ["mp4", "mov", "m4v", "3gp", "3gpp", "mkv", "webm", "avi"].contains(ext)
    }

    /// The side Forward's glyph is drawn at: the side of the menu's glyph in the catalog (msg-action-forward, 24).
    static let forwardGlyphSide: CGFloat = 24

    /// KHANDAQ (20.12.2026, main): the glyph of Forward, the message menu's (ChatReactionPopup.sharedGlyph), pointing
    /// the way a layout `rightToLeft` or not reads: mirrored once as it is drawn and not marked to mirror, so no view
    /// mirrors it again (AirIcon.catalogImage(_:side:rightToLeft:)), as Forward of Select (#1925). Marked to mirror, it
    /// pointed left in a button laid out left to right in a process started right to left (a phone in Arabic; window
    /// ihrk, 20.12.2026). The system's arrow, should the catalog lack the glyph, is mirrored so too.
    static func forwardGlyph(rightToLeft: Bool) -> UIImage? {
        let symbol = "arrowshape.turn.up.right"
        if let glyph = ChatReactionPopup.sharedGlyph(for: symbol, side: forwardGlyphSide, rightToLeft: rightToLeft) {
            return glyph
        }
        let arrow = UIImage(systemName: symbol)
        return rightToLeft ? arrow?.withHorizontallyFlippedOrientation() : arrow
    }
}

/// KHANDAQ (20.12.2026, main): Forward of the viewer, which points the way it lays itself out
/// (effectiveUserInterfaceLayoutDirection, the app's language through AppLanguage): its glyph drawn so as it is laid
/// out (MediaGalleryViewController.forwardGlyph(rightToLeft:)), and drawn again only when its direction turned.
final class MediaViewerForwardButton: UIButton {
    /// Which way the glyph points (pointGlyph(rightToLeft:)): right to left or not; nil before it is drawn.
    private var pointsRightToLeft: Bool?

    /// A button of the system's kind, as the viewer's others, its glyph pointing the way the app's language reads
    /// until the button is laid out.
    static func make() -> MediaViewerForwardButton {
        let button = MediaViewerForwardButton(type: .system)
        button.pointGlyph(rightToLeft: AppLanguage.isRightToLeft(AppLanguage.inEffect))
        return button
    }

    override func layoutSubviews() {
        pointGlyph(rightToLeft: effectiveUserInterfaceLayoutDirection == .rightToLeft)
        super.layoutSubviews()
    }

    private func pointGlyph(rightToLeft: Bool) {
        guard pointsRightToLeft != rightToLeft else {
            return
        }
        pointsRightToLeft = rightToLeft
        setImage(MediaGalleryViewController.forwardGlyph(rightToLeft: rightToLeft), for: .normal)
    }
}

extension MediaGalleryViewController: UICollectionViewDataSource, UICollectionViewDelegateFlowLayout {
    func collectionView(_ collectionView: UICollectionView, numberOfItemsInSection section: Int) -> Int {
        return items.count
    }

    func collectionView(_ collectionView: UICollectionView,
                        cellForItemAt indexPath: IndexPath) -> UICollectionViewCell {
        if collectionView == thumbsCollection {
            let cell = collectionView.dequeueReusableCell(withReuseIdentifier: ThumbCell.reuseId,
                                                          for: indexPath) as! ThumbCell
            cell.configure(with: items[indexPath.item], selected: indexPath.item == currentIndex,
                           place: indexPath.item + 1, count: items.count)
            return cell
        }
        let cell = collectionView.dequeueReusableCell(withReuseIdentifier: MediaPageCell.reuseId,
                                                      for: indexPath) as! MediaPageCell
        cell.configure(with: items[indexPath.item])
        cell.onSingleTap = { [weak self] in self?.toggleChrome() }
        // KHANDAQ (inbox #83): the play button, shown while the page has no player yet or while its player waits
        // (a call), plays the video in the page: a tap plays it during a call too.
        cell.onPlayVideo = { [weak self, weak cell] _ in
            guard let self = self else {
                return
            }
            self.syncInlinePlayer()
            guard let player = self.inlinePlayer, let page = cell, page === self.inlinePlayerPage else {
                return
            }
            page.inlinePlayerWaits = false
            player.play()
        }
        return cell
    }

    func collectionView(_ collectionView: UICollectionView,
                        didEndDisplaying cell: UICollectionViewCell,
                        forItemAt indexPath: IndexPath) {
        // KHANDAQ (inbox #83): a page that leaves the screen takes its player with it, before it is used again.
        if collectionView == self.collectionView, cell === inlinePlayerPage {
            stopInlinePlayer()
        }
    }

    func collectionView(_ collectionView: UICollectionView,
                        layout collectionViewLayout: UICollectionViewLayout,
                        sizeForItemAt indexPath: IndexPath) -> CGSize {
        if collectionView == thumbsCollection {
            return CGSize(width: Self.thumbSize, height: Self.thumbSize)
        }
        return collectionView.bounds.size
    }

    func collectionView(_ collectionView: UICollectionView, didSelectItemAt indexPath: IndexPath) {
        guard collectionView == thumbsCollection else { return }
        collectionView.deselectItem(at: indexPath, animated: false)
        self.collectionView.scrollToItem(at: IndexPath(item: indexPath.item, section: 0),
                                         at: .centeredHorizontally, animated: true)
        currentIndex = indexPath.item
        updateOverlayForCurrentItem()
        syncThumbStrip()
        // The video of the page left stops at once; that of the page chosen starts once it is there.
        syncInlinePlayer()
    }

    // Telegram-style: the strip follows the page: selection ring + keep the
    // current thumb centered/visible (reloadData alone never scrolls the strip).
    private func syncThumbStrip() {
        thumbsCollection.reloadData()
        guard items.indices.contains(currentIndex) else { return }
        thumbsCollection.performBatchUpdates(nil) { [weak self] _ in
            guard let self = self else { return }
            self.thumbsCollection.scrollToItem(at: IndexPath(item: self.currentIndex, section: 0),
                                               at: .centeredHorizontally, animated: true)
        }
    }

    func scrollViewDidEndDecelerating(_ scrollView: UIScrollView) {
        guard scrollView == collectionView else { return }
        followPage()
        // Pause any video that scrolled off-screen.
        for case let cell as MediaPageCell in collectionView.visibleCells where cell.isVideoCell {
            if collectionView.indexPath(for: cell)?.item != currentIndex { cell.pauseVideo() }
        }
        // KHANDAQ (inbox #83): the video of the page left stops and goes; that of the page shown starts.
        syncInlinePlayer()
    }

    /// KHANDAQ (inbox #83): the pages turned by a tap on a thumbnail, and by VoiceOver's scroll (APP-13 i5).
    func scrollViewDidEndScrollingAnimation(_ scrollView: UIScrollView) {
        guard scrollView == collectionView else { return }
        followPage()
        syncInlinePlayer()
    }

    /// The page the pager stands on, by its offset: the sender, the date, the counter of an album and the thumbnails
    /// follow it.
    fileprivate func followPage() {
        let page = Int(round(collectionView.contentOffset.x / max(1, collectionView.bounds.width)))
        if page != currentIndex, items.indices.contains(page) {
            currentIndex = page
            updateOverlayForCurrentItem()
            syncThumbStrip()
        }
    }
}

/**
 KHANDAQ (APP-13 i5, accessibility A-12, docs/SPOKEN.md section 5): VoiceOver turns the pages with three fingers and
 then says where it stands, "Page 2 of 5" in its own words. On a page of an album it says the place the counter shows,
 "2 of 5", as Android's line of the page says it; the page's sender, date and counter follow the page first, so what
 shows is what is said. Out of an album VoiceOver's own words stay, and so does the strip of thumbnails'.
 */
extension MediaGalleryViewController: UIScrollViewAccessibilityDelegate {
    func accessibilityScrollStatus(for scrollView: UIScrollView) -> String? {
        guard scrollView == collectionView else {
            return nil
        }
        followPage()
        guard items.indices.contains(currentIndex), let album = items[currentIndex].album, album.count > 1 else {
            return nil
        }
        return albumCounterLabel.text
    }
}

/**
 KHANDAQ (inbox #92): the swipe that closes the gallery, as in Telegram. The photo or the video follows a finger dragged
 up or down, the black behind it fades to the chat under the gallery and the bars hide; let go far enough, or thrown the
 way it was dragged, it leaves that way fading and the gallery closes as its back button closes it; short of that it
 springs back and the black and the bars come back. One pan on the gallery's view: a sideways drag stays with the pages,
 a zoomed-in photo with its own scrolling, the controls and the time bar of a video with its player. With Reduce Motion
 nothing flies: the page fades where it is. The numbers are MediaDismissSwipe's.
 */
extension MediaGalleryViewController: UIGestureRecognizerDelegate {
    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        return dismissSwipeMayStart(at: touch.location(in: view))
    }

    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard let pan = gestureRecognizer as? UIPanGestureRecognizer, swipeAnimator == nil, swipePage == nil,
              !collectionView.isDecelerating, let page = currentPage() else {
            return false
        }
        let zoom = page.zoomScales
        return MediaDismissSwipe.begins(velocity: pan.velocity(in: view), translation: pan.translation(in: view),
                                        zoomScale: zoom.current, minimumZoomScale: zoom.minimum)
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                           shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer) -> Bool {
        // The pages, a photo and a player keep their own drags until this one starts; the pages stop then.
        return otherGestureRecognizer.view?.isDescendant(of: collectionView) == true
    }

    /// Whether the swipe may start from `point` in the gallery's view: not on a control (a button of the gallery or of
    /// a player, a slider) and not on the time bar at the bottom of a video's player.
    func dismissSwipeMayStart(at point: CGPoint) -> Bool {
        var touched = view.hitTest(point, with: nil)
        while let current = touched, current !== view {
            if current is UIControl {
                return false
            }
            touched = current.superview
        }
        if let player = inlinePlayer, let page = inlinePlayerPage, page === currentPage() {
            let playerView: UIView = player.controller.view
            return !MediaDismissSwipe.isOnPlayerControls(point, playerFrame: playerView.convert(playerView.bounds, to: view))
        }
        return true
    }

    /// The action of the swipe; internal so that a test can play a drag through it.
    @objc func dismissPanned(_ recognizer: UIPanGestureRecognizer) {
        let offset = recognizer.translation(in: view).y
        switch recognizer.state {
            case .began:
                startFollowingSwipe()
                followSwipe(offset: offset)
            case .changed:
                followSwipe(offset: offset)
            case .ended:
                releaseSwipe(offset: offset, velocity: recognizer.velocity(in: view).y)
            case .cancelled, .failed:
                settleSwipe(offset: offset, velocity: 0)
            default:
                break
        }
    }

    private func installBackdrop() {
        backdrop.backgroundColor = .black
        backdrop.isUserInteractionEnabled = false
        backdrop.accessibilityIdentifier = "media.gallery.backdrop"
        view.addSubview(backdrop)
        backdrop.snp.makeConstraints { make in
            make.edges.equalToSuperview()
        }
    }

    private func installDismissSwipe() {
        let pan = UIPanGestureRecognizer(target: self, action: #selector(dismissPanned(_:)))
        // Two fingers pinch the photo.
        pan.maximumNumberOfTouches = 1
        pan.delegate = self
        view.addGestureRecognizer(pan)
    }

    /// A still picture of the screen the gallery opens over, under the backdrop. The gallery is shown full screen, which
    /// takes that screen out of the window as the gallery comes up (and keeps its appearance callbacks as they were);
    /// the picture is what the swipe fades the black to, as Telegram fades to the chat. Where the system gives no
    /// snapshot (the screen out of its window already, or a system short of pictures, as the full run of iOS batch 8
    /// met once in a while) the screen's layer is drawn instead.
    private func installUnderlay() {
        guard underlay == nil, let screen = presentingViewController?.view, !screen.bounds.isEmpty else {
            return
        }
        let picture = Self.systemSnapshot(screen) ?? UIImageView(image: UIGraphicsImageRenderer(bounds: screen.bounds).image { context in
            screen.layer.render(in: context.cgContext)
        })
        picture.frame = CGRect(origin: .zero, size: screen.bounds.size)
        picture.isUserInteractionEnabled = false
        picture.accessibilityElementsHidden = true
        view.insertSubview(picture, at: 0)
        underlay = picture
    }

    private func currentPage() -> MediaPageCell? {
        return collectionView.cellForItem(at: IndexPath(item: currentIndex, section: 0)) as? MediaPageCell
    }

    private func startFollowingSwipe() {
        guard swipePage == nil, let page = currentPage() else {
            return
        }
        swipePage = page
        chromeHiddenBeforeSwipe = chromeHidden
        setChromeHidden(true)
        // The pages stand still under the finger; a drag that moved them a little before this one took it goes back.
        collectionView.isScrollEnabled = false
        let width = collectionView.bounds.width
        if width > 0 {
            let x = (collectionView.contentOffset.x / width).rounded() * width
            collectionView.setContentOffset(CGPoint(x: x, y: collectionView.contentOffset.y), animated: false)
        }
        page.isFollowingSwipe = true
        if let player = inlinePlayer, page === inlinePlayerPage {
            playerLookBeforeSwipe = (player.controller.showsPlaybackControls, player.controller.view.backgroundColor)
            player.controller.showsPlaybackControls = false
            player.controller.view.backgroundColor = .clear
        }
    }

    private func followSwipe(offset: CGFloat) {
        guard let page = swipePage else {
            return
        }
        page.contentView.transform = CGAffineTransform(translationX: 0, y: offset)
        backdrop.alpha = MediaDismissSwipe.backdropAlpha(offset: offset, height: view.bounds.height)
    }

    private func releaseSwipe(offset: CGFloat, velocity: CGFloat) {
        switch MediaDismissSwipe.release(offset: offset, velocity: velocity, height: view.bounds.height) {
            case .closeDown:
                leaveBySwipe(offset: offset, velocity: velocity, direction: 1)
            case .closeUp:
                leaveBySwipe(offset: offset, velocity: velocity, direction: -1)
            case .settle:
                settleSwipe(offset: offset, velocity: velocity)
        }
    }

    /// The page springs back to its place; the black and the bars come back.
    private func settleSwipe(offset: CGFloat, velocity: CGFloat) {
        guard let page = swipePage else {
            return
        }
        let animator: UIViewPropertyAnimator
        if MediaGalleryViewController.isReduceMotionEnabled() {
            animator = UIViewPropertyAnimator(duration: KQMotion.tap, timingParameters: KQMotion.easeOut)
        } else {
            // The spring sets the duration itself.
            animator = UIViewPropertyAnimator(duration: KQMotion.layout,
                                              timingParameters: MediaDismissSwipe.springTiming(offset: offset, velocity: velocity))
        }
        let backdrop = self.backdrop
        animator.addAnimations {
            page.contentView.transform = .identity
            backdrop.alpha = 1
        }
        animator.addCompletion { [weak self] _ in
            self?.endFollowingSwipe()
        }
        swipeAnimator = animator
        setChromeHidden(chromeHiddenBeforeSwipe)
        animator.startAnimation()
    }

    private func endFollowingSwipe() {
        swipeAnimator = nil
        collectionView.isScrollEnabled = true
        swipePage?.isFollowingSwipe = false
        swipePage = nil
        if let player = inlinePlayer, let before = playerLookBeforeSwipe {
            player.controller.showsPlaybackControls = before.showsControls
            player.controller.view.backgroundColor = before.background
        }
        playerLookBeforeSwipe = nil
    }

    /// The page leaves through the edge it was dragged toward, fading with the black behind it, and the gallery closes.
    /// With Reduce Motion it only fades.
    private func leaveBySwipe(offset: CGFloat, velocity: CGFloat, direction: CGFloat) {
        guard let page = swipePage else {
            return
        }
        // The video stops at once, not once its page is gone; the gallery's closing lets its player go.
        inlinePlayer?.controller.player?.pause()
        let animator: UIViewPropertyAnimator
        if MediaGalleryViewController.isReduceMotionEnabled() {
            animator = UIViewPropertyAnimator(duration: KQMotion.tap, timingParameters: KQMotion.easeOut)
        } else {
            let height = view.bounds.height
            let duration = MediaDismissSwipe.flightDuration(offset: offset, velocity: velocity, height: height)
            animator = UIViewPropertyAnimator(duration: duration, curve: .linear, animations: nil)
            animator.addAnimations {
                page.contentView.transform = CGAffineTransform(translationX: 0, y: direction * height)
            }
        }
        let backdrop = self.backdrop
        animator.addAnimations {
            page.contentView.alpha = 0
            backdrop.alpha = 0
        }
        animator.addCompletion { [weak self] _ in
            // The animator lets go of the gallery; the page stays where it went, so no swipe starts again.
            self?.swipeAnimator = nil
            self?.closeGallery(animated: false)
        }
        swipeAnimator = animator
        animator.startAnimation()
    }
}

/**
 KHANDAQ (inbox #83): a video played in place, in the screen that shows it, as Android's viewer plays one in its
 PlayerView: the player of the system, AVPlayerViewController, as a child of that screen, with its controls (pause,
 the time bar, the sound, full screen) and its VoiceOver names. Picture in picture is off: the player stops and goes
 with its page and its screen, and a picture that died with them would be a trap. The audio session is the app's as
 it is: a video takes no category of its own, so the calls and the voice notes keep theirs.

 KHANDAQ (owner, 30.11.2026, task 7): a finger moves the video on the time bar of the system, which follows it, shows the
 time and the length, waits for what is not read yet, and leaves a paused video paused. VoiceOver has besides the scale
 of a voice note (positionElement): 5 seconds a swipe, by the scrub of every player of the app (MediaSeek). The speeds of
 the system (iOS 16 on) have 1.25x among them, and the voice keeps its pitch at each (VoicePlaybackSpeed).
 */
final class InlineVideoPlayer {
    /// A call is on: ours (CallCoordinator, with CallKit or without) or one of the phone (CXCallObserver), as the
    /// chat sounds see it. A video does not start by itself over a call. A var so that the tests can stand in for one.
    static var isCallActive: () -> Bool = {
        return AlertAudioPlayer.shared.isInCall
    }

    let controller: AVPlayerViewController
    /// KHANDAQ (task 7): VoiceOver's scale of the video, on the screen of the player while it is there.
    let positionElement = MediaPositionView()

    /// Nil while the file is not on this device (not received yet, or removed): there is nothing to play.
    init?(url: URL) {
        guard FileManager.default.fileExists(atPath: url.path) else {
            return nil
        }
        controller = AVPlayerViewController()
        controller.allowsPictureInPicturePlayback = false
        // KHANDAQ (task 18, I8): a video of the open second space plays through its resource loader.
        let item = AVPlayerItem(asset: SpaceMedia.asset(url.path))
        item.audioTimePitchAlgorithm = VoicePlaybackSpeed.pitchAlgorithm
        controller.player = AVPlayer(playerItem: item)
        if #available(iOS 16.0, *) {
            controller.speeds = VoicePlaybackSpeed.videoSpeeds(from: controller.speeds)
        }
        positionElement.player = controller.player
    }

    /// The player as a child of `parent`, filling `container`, started at once when `playing`. Else it stands paused
    /// with its controls off until `play()`: the system shows no controls over a video never played, so the play
    /// button of the page stands for them.
    func attach(to parent: UIViewController, in container: UIView, playing: Bool) {
        controller.showsPlaybackControls = playing
        parent.addChildViewController(controller)
        container.addSubview(controller.view)
        controller.view.snp.makeConstraints { make in
            make.edges.equalToSuperview()
        }
        // After the player, so VoiceOver comes to it after the controls of the system.
        container.addSubview(positionElement)
        positionElement.snp.makeConstraints { make in
            make.leading.trailing.bottom.equalToSuperview()
            make.height.equalTo(MediaPositionView.height)
        }
        controller.didMove(toParentViewController: parent)
        if playing {
            controller.player?.play()
        }
    }

    /// Plays the video, with the controls of the system.
    func play() {
        controller.showsPlaybackControls = true
        controller.player?.play()
    }

    /// Stops the video and takes the player out of its screen. The item goes with it, and so the file it read and
    /// its decoder.
    func detach() {
        controller.player?.pause()
        controller.player?.replaceCurrentItem(with: nil)
        controller.player = nil
        positionElement.player = nil
        positionElement.removeFromSuperview()
        controller.willMove(toParentViewController: nil)
        controller.view.removeFromSuperview()
        controller.removeFromParentViewController()
    }
}

/**
 KHANDAQ (owner, 30.11.2026, task 7): VoiceOver's scale of a video, as the wave of a voice note is one: "Playback
 position", "0:12 of 3:15", and a swipe up or down moves the video 5 seconds on or back (MediaSeek.step); a video that
 waits waits at the new place, one that plays plays on. The new place is said at once, before the player gets there. It
 is a line along the bottom edge of the player that takes no touch, so a finger and the controls of the system meet as
 before; VoiceOver comes to it after them.
 */
final class MediaPositionView: UIView {
    static let height: CGFloat = 1

    weak var player: AVPlayer?
    /// Where VoiceOver last moved the video, for the second the player takes to get there.
    private var stepped: (time: TimeInterval, at: Date)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        backgroundColor = .clear
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitAdjustable
        accessibilityLabel = String(localized: "air_voice_position")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Where the video is: where VoiceOver moved it, until the player is there.
    private var shownTime: TimeInterval {
        if let stepped = stepped, Date().timeIntervalSince(stepped.at) < 1 {
            return stepped.time
        }
        return player?.mediaPosition ?? 0
    }

    override var accessibilityValue: String? {
        get {
            let length = player?.mediaDuration.map { MediaSeek.timeText($0) } ?? MediaSeek.unknownTimeText
            return String(localized: "air_voice_position_format", MediaSeek.timeText(shownTime), length)
        }
        set {}
    }

    override func accessibilityIncrement() {
        step(1)
    }

    override func accessibilityDecrement() {
        step(-1)
    }

    /// The swipes move the video; a double tap does nothing here.
    override func accessibilityActivate() -> Bool {
        return true
    }

    private func step(_ steps: Int) {
        guard let player = player, let time = MediaSeek.step(player, by: steps, from: shownTime) else {
            return
        }
        stepped = (time, Date())
    }
}

extension MediaGalleryViewController {
    /// KHANDAQ (redesign v2, C05 viewer, as Android's fd3ab77a5): the line under the sender, the day as the log marks
    /// it (AirDayMark) and the time of day as the bubble writes it (MessageClock, the system's clock), apart by the app's
    /// dot (ForwardHeaders.dot): "Today", the dot, "08:12", in the digits of the language. Built per use: the app's
    /// language can change while the process lives.
    static func when(_ date: Date, now: Date = Date(), locale: Locale = AppLanguage.locale,
                     calendar: Calendar = Calendar.current,
                     twentyFourHours: Bool = MessageClock.twentyFourHours()) -> String {
        let day = AirDayMark.text(for: date, now: now, locale: locale, calendar: calendar)
        let clock = MessageClock.formatter(language: locale, twentyFourHours: twentyFourHours)
        clock.timeZone = calendar.timeZone
        let time = clock.string(from: date)
        return day.isEmpty ? time : day + ForwardHeaders.dot + time
    }
}
