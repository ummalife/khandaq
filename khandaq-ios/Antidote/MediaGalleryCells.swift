// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// KHANDAQ (Figma): cells for the custom media gallery: a zoomable photo /
// tap-to-play AVPlayer video page, and a thumbnail cell for the strip.

import AVFoundation
import SnapKit
import UIKit

final class MediaPageCell: UICollectionViewCell, UIScrollViewDelegate {
    static let reuseId = "MediaPageCell"

    private let scrollView = UIScrollView()
    private let imageView = MediaPagePhotoView()
    private let playButton = UIButton(type: .system)
    private let unavailableLabel = UILabel()
    private var player: AVPlayer?
    private var playerLayer: AVPlayerLayer?

    private(set) var isVideoCell = false
    private var videoURL: URL?
    /// The video is on this device: the play button is shown while the page has no player.
    private var videoAvailable = false
    private var currentPhotoURL: URL?   // KHANDAQ (audit #14): drop stale async photo loads on reuse

    /// KHANDAQ (inbox #83): where the gallery puts the player of this page, inside `playerInsets`, clear of the
    /// gallery's bars. The page around it is black: the first frame of the video does not stand out above and
    /// below the playing video.
    let playerContainer = UIView()
    private let playerBackdrop = UIView()
    var playerInsets: UIEdgeInsets = .zero {
        didSet {
            if playerInsets != oldValue {
                setNeedsLayout()
            }
        }
    }
    /// The gallery's player is in this page: the play button gives way to it, unless the player waits for a tap.
    var showsInlinePlayer = false {
        didSet {
            playerBackdrop.isHidden = !showsInlinePlayer
            updatePlayButton()
        }
    }
    /// The player of this page stands paused, its controls off, until the play button over it is tapped (during a
    /// call the video does not start by itself).
    var inlinePlayerWaits = false {
        didSet {
            updatePlayButton()
        }
    }

    // KHANDAQ (#207): single tap toggles the gallery chrome (top bar + action row) so a photo
    // can be viewed edge-to-edge; the owning gallery VC supplies the toggle.
    var onSingleTap: (() -> Void)?
    /// KHANDAQ (tester 8263): the play button hands the video to the gallery, which plays it with controls;
    /// without a handler the page plays it itself, as before.
    var onPlayVideo: ((URL) -> Void)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        contentView.backgroundColor = .black

        scrollView.delegate = self
        scrollView.minimumZoomScale = 1
        scrollView.maximumZoomScale = 4
        scrollView.showsHorizontalScrollIndicator = false
        scrollView.showsVerticalScrollIndicator = false
        if #available(iOS 11.0, *) {
            scrollView.contentInsetAdjustmentBehavior = .never
        }
        contentView.addSubview(scrollView)
        scrollView.snp.makeConstraints { $0.edges.equalToSuperview() }

        imageView.contentMode = .scaleAspectFit
        imageView.isUserInteractionEnabled = true
        scrollView.addSubview(imageView)
        imageView.snp.makeConstraints { $0.edges.equalToSuperview(); $0.size.equalTo(scrollView) }

        let doubleTap = UITapGestureRecognizer(target: self, action: #selector(handleDoubleTap(_:)))
        doubleTap.numberOfTapsRequired = 2
        scrollView.addGestureRecognizer(doubleTap)

        // KHANDAQ (#207): a single tap toggles the chrome; it must wait out the double-tap-to-zoom.
        let singleTap = UITapGestureRecognizer(target: self, action: #selector(handleSingleTap(_:)))
        singleTap.numberOfTapsRequired = 1
        singleTap.require(toFail: doubleTap)
        scrollView.addGestureRecognizer(singleTap)

        playerBackdrop.backgroundColor = .black
        playerBackdrop.isHidden = true
        playerBackdrop.addSubview(playerContainer)
        contentView.addSubview(playerBackdrop)

        // An icon, not a typed triangle (redesign stage 3), with a name for VoiceOver.
        playButton.setImage(UIImage(systemName: "play.fill",
                                    withConfiguration: UIImage.SymbolConfiguration(pointSize: 30, weight: .bold)), for: .normal)
        playButton.tintColor = .white
        playButton.accessibilityLabel = String(localized: "air_media_play_video")
        playButton.backgroundColor = UIColor.black.withAlphaComponent(0.4)
        playButton.layer.cornerRadius = 36
        playButton.isHidden = true
        playButton.addTarget(self, action: #selector(playTapped), for: .touchUpInside)
        contentView.addSubview(playButton)
        playButton.snp.makeConstraints { make in
            make.center.equalToSuperview()
            make.width.height.equalTo(72)
        }

        unavailableLabel.text = String(localized: "media_file_unavailable")
        unavailableLabel.textColor = UIColor.white.withAlphaComponent(0.6)
        unavailableLabel.font = KQFont.font(.body)
        unavailableLabel.textAlignment = .center
        unavailableLabel.numberOfLines = 0
        unavailableLabel.isHidden = true
        contentView.addSubview(unavailableLabel)
        unavailableLabel.snp.makeConstraints { make in
            make.center.equalToSuperview()
            make.leading.greaterThanOrEqualToSuperview().offset(24)
            make.trailing.lessThanOrEqualToSuperview().offset(-24)
        }
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    override func layoutSubviews() {
        super.layoutSubviews()
        playerLayer?.frame = contentView.bounds
        playerBackdrop.frame = contentView.bounds
        playerContainer.frame = UIEdgeInsetsInsetRect(playerBackdrop.bounds, playerInsets)
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        teardownVideo()
        imageView.image = nil
        scrollView.zoomScale = 1
        isVideoCell = false
        videoURL = nil
        videoAvailable = false
        currentPhotoURL = nil
        // The gallery takes its player out when the page leaves the screen; nothing of it is kept for another page.
        playerContainer.subviews.forEach { $0.removeFromSuperview() }
        inlinePlayerWaits = false
        showsInlinePlayer = false
        playButton.isHidden = true
        unavailableLabel.isHidden = true
    }

    func configure(with item: GalleryItem) {
        isVideoCell = item.isVideo
        videoURL = item.url
        unavailableLabel.isHidden = true
        // KHANDAQ (inbox #137, docs/DESIGN-history-new-members.md rule 31; accessibility I-14, WCAG 1.1.1): VoiceOver
        // comes to the photo of a page, "Photo", an image it can describe, and a preview says so after it. The frame of
        // a video is an element only for a preview's words: its page has its own controls.
        if item.isVideo {
            imageView.isAccessibilityElement = item.previewOnlyNote != nil
            imageView.accessibilityLabel = item.previewOnlyNote
            imageView.accessibilityValue = nil
        } else {
            imageView.isAccessibilityElement = true
            imageView.accessibilityLabel = String(localized: "media_label_photo")
            imageView.accessibilityValue = item.previewOnlyNote
        }
        imageView.accessibilityTraits = imageView.isAccessibilityElement ? UIAccessibilityTraitImage
                                                                         : UIAccessibilityTraitNone
        if item.isVideo {
            let frame = Self.videoFrame(for: item.url)
            imageView.image = frame
            let missing = (frame == nil) && !FileManager.default.fileExists(atPath: item.url.path)
            videoAvailable = !missing
            updatePlayButton()
            unavailableLabel.isHidden = !missing
            scrollView.maximumZoomScale = 1
        } else {
            scrollView.maximumZoomScale = 4
            playButton.isHidden = true
            let photoURL = item.url
            currentPhotoURL = photoURL
            DispatchQueue.global(qos: .userInitiated).async { [weak self] in
                // KHANDAQ (task 18, I8): a photo of the open second space is read in memory.
                let img = SpaceMedia.image(photoURL.path)
                DispatchQueue.main.async {
                    // KHANDAQ (audit #14): the cell may have been reused for another item while this
                    // decode was in flight: only paint if it's still bound to the same photo.
                    guard let self = self, !self.isVideoCell, self.currentPhotoURL == photoURL else { return }
                    self.imageView.image = img
                    self.unavailableLabel.isHidden = (img != nil)
                }
            }
        }
    }

    private func updatePlayButton() {
        playButton.isHidden = !(isVideoCell && videoAvailable) || (showsInlinePlayer && !inlinePlayerWaits)
    }

    @objc private func playTapped() {
        guard let url = videoURL else { return }
        if let onPlayVideo = onPlayVideo {
            onPlayVideo(url)
            return
        }
        teardownVideo()
        // KHANDAQ (task 18, I8): a video of the open second space plays through its resource loader.
        let p = AVPlayer(playerItem: AVPlayerItem(asset: SpaceMedia.asset(url.path)))
        let layer = AVPlayerLayer(player: p)
        layer.frame = contentView.bounds
        layer.videoGravity = .resizeAspect
        contentView.layer.insertSublayer(layer, above: scrollView.layer)
        player = p
        playerLayer = layer
        playButton.isHidden = true
        imageView.isHidden = true
        p.play()
    }

    func pauseVideo() {
        player?.pause()
    }

    private func teardownVideo() {
        player?.pause()
        playerLayer?.removeFromSuperlayer()
        player = nil
        playerLayer = nil
        imageView.isHidden = false
    }

    func viewForZooming(in scrollView: UIScrollView) -> UIView? {
        return isVideoCell ? nil : imageView
    }

    /// KHANDAQ (inbox #92): how far the photo is zoomed, and its smallest: the gallery's swipe to close starts only on
    /// a photo at its smallest, so a drag on a zoomed-in photo moves the photo.
    var zoomScales: (current: CGFloat, minimum: CGFloat) {
        return (scrollView.zoomScale, scrollView.minimumZoomScale)
    }

    /// KHANDAQ (inbox #92): the page follows the gallery's swipe to close. The black around its photo or video clears,
    /// so that the black behind the pages, fading, shows through; the first frame under a player hides with it, or it
    /// would stand out around the smaller video.
    var isFollowingSwipe = false {
        didSet {
            let backdrop: UIColor = isFollowingSwipe ? .clear : .black
            contentView.backgroundColor = backdrop
            playerBackdrop.backgroundColor = backdrop
            imageView.alpha = isFollowingSwipe && showsInlinePlayer ? 0 : 1
        }
    }

    @objc private func handleDoubleTap(_ gesture: UITapGestureRecognizer) {
        guard !isVideoCell else { return }
        scrollView.setZoomScale(scrollView.zoomScale > 1 ? 1 : 2.5, animated: true)
    }

    @objc private func handleSingleTap(_ gesture: UITapGestureRecognizer) {
        onSingleTap?()
    }

    static func videoFrame(for url: URL) -> UIImage? {
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        let asset = SpaceMedia.asset(url.path, options: [AVURLAssetPreferPreciseDurationAndTimingKey: false])
        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        generator.maximumSize = CGSize(width: 1280, height: 1280)
        generator.requestedTimeToleranceBefore = kCMTimePositiveInfinity
        generator.requestedTimeToleranceAfter = kCMTimePositiveInfinity
        return (try? generator.copyCGImage(at: kCMTimeZero, actualTime: nil)).map(UIImage.init)
    }
}

/// KHANDAQ (accessibility I-14): the photo of a page. VoiceOver's double tap on it does nothing: its tap would hide the
/// bars and the buttons of the viewer (onSingleTap), where VoiceOver no longer finds them.
private final class MediaPagePhotoView: UIImageView {
    override func accessibilityActivate() -> Bool {
        return true
    }
}

final class ThumbCell: UICollectionViewCell {
    static let reuseId = "ThumbCell"

    private let imageView = UIImageView()
    private var currentURL: URL?   // KHANDAQ (audit #14): drop stale async thumb loads on reuse
    private let videoBadge = UILabel()

    override init(frame: CGRect) {
        super.init(frame: frame)
        imageView.contentMode = .scaleAspectFill
        imageView.clipsToBounds = true
        // KHANDAQ (redesign v2, C05 viewer): the kit's strip thumbnail, its corners and the line of the one shown.
        imageView.layer.cornerRadius = KQRadius.stripThumb
        imageView.layer.cornerCurve = .continuous
        contentView.addSubview(imageView)
        imageView.snp.makeConstraints { $0.edges.equalToSuperview() }

        let play = NSTextAttachment()
        play.image = UIImage(systemName: "play.fill", withConfiguration: UIImage.SymbolConfiguration(pointSize: 12, weight: .bold))?
            .withTintColor(.white, renderingMode: .alwaysOriginal)
        videoBadge.attributedText = NSAttributedString(attachment: play)
        videoBadge.textAlignment = .center
        videoBadge.isHidden = true
        contentView.addSubview(videoBadge)
        videoBadge.snp.makeConstraints { $0.center.equalToSuperview() }
        // KHANDAQ (accessibility I-41): one element, a button that shows its item; the glyph of a video says nothing
        // of its own.
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    override func prepareForReuse() {
        super.prepareForReuse()
        imageView.image = nil
        currentURL = nil
    }

    func configure(with item: GalleryItem, selected: Bool, place: Int, count: Int) {
        imageView.layer.borderWidth = selected ? KQStroke.rule : 0
        imageView.layer.borderColor = KQColor.accent.resolvedColor(with: traitCollection).cgColor
        videoBadge.isHidden = !item.isVideo
        // KHANDAQ (accessibility I-41, as the preview's strip, A-14): its kind and its place among the items,
        // "Photo, 2 of 5", the one shown, which its line marks, selected.
        let kind = item.isVideo ? String(localized: "media_label_video") : String(localized: "media_label_photo")
        accessibilityLabel = [kind, String(localized: "media_album_counter_format", place, count)]
            .joined(separator: SpokenJoin.current.parts)
        accessibilityTraits = selected ? UIAccessibilityTraitButton | UIAccessibilityTraitSelected
                                       : UIAccessibilityTraitButton
        let url = item.url
        let isVideo = item.isVideo
        currentURL = url
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            let img = isVideo ? MediaPageCell.videoFrame(for: url) : SpaceMedia.image(url.path)
            // KHANDAQ (audit #14): only paint if the cell is still bound to this url (not reused).
            DispatchQueue.main.async {
                guard let self = self, self.currentURL == url else { return }
                self.imageView.image = img
            }
        }
    }
}
