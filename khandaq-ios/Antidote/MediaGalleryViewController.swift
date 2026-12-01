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
    private static let thumbSize: CGFloat = 48

    private let collectionView: UICollectionView
    private let topBar = UIView()
    private let backButton = UIButton(type: .system)
    private let titleLabel = UILabel()
    private let dateLabel = UILabel()
    private let titleStack = UIStackView()
    /// KHANDAQ (tester 8263): the photo or the video shown, to another app, to Photos or to Files: the system
    /// share sheet, as QuickLook has it for the other files.
    private let shareButton = UIButton(type: .system)
    private let forwardButton = UIButton(type: .system)
    private let deleteButton = UIButton(type: .system)
    private let thumbsCollection: UICollectionView

    // KHANDAQ (#207): tap a photo to hide the top bar + action row for an edge-to-edge view.
    private var chromeHidden = false

    /// KHANDAQ (inbox #83): the player of the video page shown, playing in that page; nil on a photo, on a video
    /// that is not on this device, and once its page or the gallery is left. One at a time.
    private var inlinePlayer: InlineVideoPlayer?
    /// The page `inlinePlayer` is in.
    private weak var inlinePlayerPage: MediaPageCell?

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
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        installPager()
        installOverlay()
        DispatchQueue.main.async { [weak self] in
            guard let self = self, self.items.indices.contains(self.currentIndex) else { return }
            self.collectionView.scrollToItem(at: IndexPath(item: self.currentIndex, section: 0),
                                             at: .centeredHorizontally, animated: false)
            self.updateOverlayForCurrentItem()
            self.syncThumbStrip()
            // The page shown is laid out now: its video starts.
            self.collectionView.layoutIfNeeded()
            self.syncInlinePlayer()
        }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        syncInlinePlayer()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        // Only when the gallery goes: the full screen of the player is presented over it too.
        if isBeingDismissed || isMovingFromParentViewController || presentingViewController?.isBeingDismissed == true {
            stopInlinePlayer()
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        inlinePlayerPage?.playerInsets = inlinePlayerInsets()
    }

    override var prefersStatusBarHidden: Bool { true }

    private func installPager() {
        collectionView.isPagingEnabled = true
        collectionView.showsHorizontalScrollIndicator = false
        collectionView.backgroundColor = .black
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
        titleLabel.font = .systemFont(ofSize: 15, weight: .semibold)
        titleLabel.textAlignment = .center
        dateLabel.textColor = UIColor.white.withAlphaComponent(0.8)
        dateLabel.font = .systemFont(ofSize: 12)
        dateLabel.textAlignment = .center

        titleStack.axis = .vertical
        titleStack.alignment = .center
        titleStack.spacing = 1
        titleStack.addArrangedSubview(titleLabel)
        titleStack.addArrangedSubview(dateLabel)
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
        forwardButton.setImage(UIImage(systemName: "arrowshape.turn.up.right"), for: .normal)
        forwardButton.tintColor = .white
        forwardButton.accessibilityLabel = String(localized: "chat_forward_action")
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
    }

    private func updateOverlayForCurrentItem() {
        guard items.indices.contains(currentIndex) else { return }
        let item = items[currentIndex]
        titleLabel.text = item.senderName
        titleLabel.isHidden = item.senderName.isEmpty
        dateLabel.text = DateFormatter.galleryFormatter.string(from: item.date)
    }

    @objc private func closeTapped() {
        dismiss(animated: true, completion: nil)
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
        let sheet = UIActivityViewController(activityItems: [url], applicationActivities: nil)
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
        guard items.indices.contains(currentIndex), items[currentIndex].isVideo, let videoPage = page,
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
    private func inlinePlayerInsets() -> UIEdgeInsets {
        let top = topBar.frame.maxY
        let bottom = thumbsCollection.isHidden
            ? view.bounds.maxY - view.safeAreaInsets.bottom
            : thumbsCollection.frame.minY - 8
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
        }
    }

    @objc private func forwardTapped() {
        delegate?.mediaGallery(self, didRequestForwardAt: currentIndex)
    }

    @objc private func deleteTapped() {
        delegate?.mediaGallery(self, didRequestDeleteAt: currentIndex)
    }

    static func isVideoFile(_ name: String) -> Bool {
        let ext = (name as NSString).pathExtension.lowercased()
        return ["mp4", "mov", "m4v", "3gp", "3gpp", "mkv", "webm", "avi"].contains(ext)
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
            cell.configure(with: items[indexPath.item], selected: indexPath.item == currentIndex)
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
        let page = Int(round(scrollView.contentOffset.x / max(1, scrollView.bounds.width)))
        if page != currentIndex, items.indices.contains(page) {
            currentIndex = page
            updateOverlayForCurrentItem()
            syncThumbStrip()
        }
        // Pause any video that scrolled off-screen.
        for case let cell as MediaPageCell in collectionView.visibleCells where cell.isVideoCell {
            if collectionView.indexPath(for: cell)?.item != currentIndex { cell.pauseVideo() }
        }
        // KHANDAQ (inbox #83): the video of the page left stops and goes; that of the page shown starts.
        syncInlinePlayer()
    }

    /// KHANDAQ (inbox #83): the pages turned by a tap on a thumbnail.
    func scrollViewDidEndScrollingAnimation(_ scrollView: UIScrollView) {
        guard scrollView == collectionView else { return }
        syncInlinePlayer()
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
        let item = AVPlayerItem(url: url)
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

private extension DateFormatter {
    // Built per use, not cached: the app language can change while the process lives.
    static var galleryFormatter: DateFormatter {
        let f = DateFormatter()
        f.locale = AppLanguage.locale
        f.dateStyle = .medium
        f.timeStyle = .short
        return f
    }
}
