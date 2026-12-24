// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import UIKit

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a circle as an entry of the log: a round tile with no bubble,
/// 200 across, on the start side for theirs and the end side for ours; its meta on a service plate at its lower end
/// corner. Before it is here: the length from its tag in the middle, its size and its Download or the transfer's ring.
/// Once here: its first picture, autoplayed muted and looping by VideoCircleAutoplay; a tap plays it with sound from the
/// start, grown to 280, with a ring in `accent`; a second tap pauses. A circle of theirs not yet played with sound to its
/// end has the unread dot (this device only, VideoCirclePlayed).
final class ChatCircleCell: ChatGenericFileCell {
    static let side: CGFloat = 200
    static let grownSide: CGFloat = 280

    let circleView = VideoCircleView()
    private var incoming = true
    private var circleId: String?
    private var circlePath: String?
    private var lengthMs = 0
    private var spokenFrom = ""
    private var grown = false

    override var isIncoming: Bool {
        return incoming
    }

    /// "Video message, 0:12, from Amina", "Video message, 0:12" for ours, and "Not played yet" while it is not.
    override var ownAttachmentSpokenText: String? {
        var words = VideoMessageWords.spoken(lengthMs: lengthMs, from: incoming ? spokenFrom : nil)
        if circleView.unread {
            words += SpokenJoin.current.parts + String(localized: "video_message_not_played")
        }
        return words
    }

    override var picture: (view: UIView, size: CGSize)? {
        let side = grown ? ChatCircleCell.grownSide : ChatCircleCell.side
        return (circleView, CGSize(width: side, height: side))
    }

    /// The message the cell shows, for the player and the dot.
    var messageId: String? {
        return circleId
    }

    /// The file of the circle once it is here: theirs once it came whole, ours from the start.
    var playablePath: String? {
        return circlePath
    }

    override func createViews() {
        super.createViews()
        bubbleView.standsBare = true
        circleView.onTap = { [weak self] in
            self?.circleTapped()
        }
        circleView.onAction = { [weak self] action in
            self?.performTransferAction(action)
        }
        circleView.onPlayback = { [weak self] playing in
            self?.playbackChanged(playing)
        }
    }

    override func setupWithTheme(_ theme: Theme, model: BaseCellModel) {
        if let file = model as? ChatGenericFileCellModel {
            incoming = !(file is ChatOutgoingFileCellModel)
            let id = file.transferId
            if id != circleId {
                // Drawn for another message: the player's picture leaves it; the circle that played goes on in the cell
                // drawn for it (rebind), or stops once it is not on the screen (VideoCircleAutoplay).
                VideoCirclePlayer.shared.release(circleView)
            }
            circleId = id
            circlePath = file.circlePath
            lengthMs = file.circleMs ?? 0
            spokenFrom = file.spokenAuthor
            grown = id.map { VideoCirclePlayer.shared.playsWithSound(id: $0) } ?? false
        }
        super.setupWithTheme(theme, model: model)
        guard let file = model as? ChatGenericFileCellModel else {
            return
        }
        let unread = incoming && !(circleId.map(VideoCirclePlayed.shared.isPlayed) ?? true)
        circleView.show(VideoCircleView.Content(
            lengthMs: lengthMs,
            size: file.fileSize ?? "",
            here: circlePath != nil,
            action: middleAction(),
            actionTitle: middleAction().map { AirFileEntryText.title(for: $0, incoming: incoming) },
            progress: file.state == .loading ? CGFloat(file.transferProgress) : nil,
            unread: unread,
            rightToLeft: bubbleView.interfaceRunsRightToLeft))
        loadPoster()
        if let id = circleId {
            VideoCirclePlayer.shared.rebind(id: id, to: circleView)
        }
        respeak()
        tableNeedsAutoplay()
    }

    /// What the middle of a circle does: one that is not here, what the first action of a file of its state does (Accept,
    /// Resume, Download again), and Cancel while it moves; one of ours that failed, Send again.
    private func middleAction() -> AirFileAction? {
        let actions = transferActions
        if circlePath != nil {
            return !incoming && state == .cancelled && actions.contains(.retry) ? .retry : nil
        }
        if state == .loading {
            return actions.contains(.cancel) ? .cancel : nil
        }
        if state == .done {
            return nil
        }
        return actions.first { $0 != .decline } ?? actions.first
    }

    override func updateProgress(_ progress: CGFloat) {
        super.updateProgress(progress)
        if state == .loading {
            circleView.showProgress(progress)
        }
    }

    // The circle draws its own marks: no play mark and no length of a square video.
    override func setVideoPlayOverlay() {}

    override func setVideoDurationLabel(_ text: String) {}

    override func setButtonImage(_ image: UIImage) {
        circleView.showPoster(image, key: circlePath)
    }

    private func loadPoster() {
        guard let path = playablePath else {
            circleView.showPoster(nil, key: nil)
            return
        }
        // KHANDAQ (task 47, docs/VIDEO-MESSAGES.md section 5): its cover, not its first frame, which a camera that has
        // only just started gives dark.
        if let cached = ChatFileMediaLoader.cachedPreview(for: path, circle: true) {
            circleView.showPoster(cached.image, key: path)
            return
        }
        circleView.showPoster(nil, key: nil)
        ChatFileMediaLoader.loadPreview(at: path, circle: true) { [weak self] preview in
            guard let self = self, self.playablePath == path else {
                return
            }
            self.circleView.showPoster(preview?.image, key: path)
        }
    }

    // MARK: - Playing

    /// A tap: with sound from the start; on the one that plays with sound, pause and go on.
    private func circleTapped() {
        guard let id = circleId else {
            return
        }
        if let action = middleAction() {
            performTransferAction(action)
            return
        }
        guard let path = playablePath else {
            return
        }
        let player = VideoCirclePlayer.shared
        if player.playsWithSound(id: id) {
            player.togglePause()
        }
        else {
            player.playWithSound(id: id, path: path, in: circleView, theirs: incoming)
        }
    }

    /// The player began or ended playing this circle with sound: it grows to 280 or shrinks back, at once with reduced
    /// motion; played to its end, its dot goes (the player marks it played: KHANDAQ, task 29).
    private func playbackChanged(_ playing: VideoCircleView.Playback) {
        if case .ended = playing {
            circleView.unread = false
        }
        let grow = playing == .withSound || playing == .paused
        if grow != grown {
            grown = grow
            showAttachment()
            relayRow()
        }
        respeak()
        tableNeedsAutoplay()
    }

    private var table: UITableView? {
        var view = superview
        while let current = view {
            if let table = current as? UITableView {
                return table
            }
            view = current.superview
        }
        return nil
    }

    /// The table measures the row again, the size of the circle animated unless the system asks for reduced motion.
    /// KHANDAQ (the audit of MSG-34, 2l): not while the source has another count of rows than the table was told, as when
    /// a circle shrinks in the moment a row of the chat went or came and the table hears of it on a later turn of the
    /// loop: UIKit throws on an update that leaves them out, and the change that tells the table measures the rows then.
    private func relayRow() {
        guard let table = table, table.window != nil, table.holdsTheRowsOfItsSource else {
            setNeedsLayout()
            return
        }
        let measure = {
            table.performBatchUpdates(nil)
            self.layoutIfNeeded()
            // KHANDAQ (task 29): grown at an edge of the log, it is brought at least half into view, where it plays.
            if self.grown {
                VideoCircleAutoplay.keepHalfShown(self.circleView, in: table)
            }
        }
        if UIAccessibilityIsReduceMotionEnabled() {
            UIView.performWithoutAnimation(measure)
        }
        else {
            UIView.animate(withDuration: KQMotion.duration(KQMotion.layout), animations: measure)
        }
    }

    private func tableNeedsAutoplay() {
        if let table = table {
            VideoCircleAutoplay.of(table).schedule()
        }
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        guard window == nil else {
            tableNeedsAutoplay()
            return
        }
        // Leaving the conversation stops it. A table that loads its rows again takes a cell out for a moment: only a cell
        // still out on the next turn, whose circle the player still shows, stops it.
        DispatchQueue.main.async { [weak self] in
            guard let self = self, self.window == nil, let id = self.circleId,
                  VideoCirclePlayer.shared.view === self.circleView else {
                return
            }
            VideoCirclePlayer.shared.stop(id: id)
        }
    }

    override func displayChanged(_ shown: Bool) {
        super.displayChanged(shown)
        // Scrolled away, it stops and shrinks back: VideoCircleAutoplay sees how much of it is on screen.
        tableNeedsAutoplay()
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        VideoCirclePlayer.shared.release(circleView)
        circleView.showPoster(nil, key: nil)
        grown = false
    }

    override func setEditing(_ editing: Bool, animated: Bool) {
        super.setEditing(editing, animated: animated)
        circleView.isUserInteractionEnabled = !editing
    }

    override var replySwipeExcludedViews: [UIView] {
        return []
    }

    // MARK: - VoiceOver

    override func accessibilityActivate() -> Bool {
        circleTapped()
        return true
    }

    override var accessibilityElements: [Any]? {
        get {
            let elements = super.accessibilityElements ?? []
            if let first = elements.first as? UIAccessibilityElement {
                // KHANDAQ (inbox #172): and Who reacted where the row offers it (ChatMovableDateCell.whoReactedAction).
                // KHANDAQ (MSG-45, task 52): the double-tap reaction first, in place of the gesture, as it is now.
                refreshQuickReactionAction()
                first.accessibilityCustomActions = (quickReactionAction.map { [$0] } ?? []) + spokenActions()
                    + (whoReactedAction.map { [$0] } ?? [])
            }
            return elements
        }
        set {}
    }

    /// Play and Pause, as the buttons of the entry.
    private func spokenActions() -> [UIAccessibilityCustomAction] {
        guard let id = circleId, playablePath != nil else {
            return []
        }
        let playing = VideoCirclePlayer.shared.playsWithSound(id: id) && !VideoCirclePlayer.shared.isPaused
        let name = String(localized: playing ? "air_voice_pause" : "air_media_play_video")
        return [UIAccessibilityCustomAction(name: name, target: self, selector: #selector(ChatCircleCell.spokenPlayPause))]
    }

    @objc private func spokenPlayPause() -> Bool {
        circleTapped()
        return true
    }
}

/// KHANDAQ (task 26): the words of circles in one place (docs/VIDEO-MESSAGES.md section 8).
enum VideoMessageWords {
    /// "Video message, 0:12": the chat list, ours to a screen reader. In the digits of the app's language.
    static func line(lengthMs: Int) -> String {
        return String(localized: "video_message_list_format", AppDigits.local(VideoMessage.lengthText(durationMs: lengthMs)))
    }

    /// "Video message, 0:12, from Amina" of theirs, "Video message, 0:12" of ours.
    static func spoken(lengthMs: Int, from author: String?) -> String {
        let length = AppDigits.local(VideoMessage.lengthText(durationMs: lengthMs))
        guard let author = author, !author.isEmpty else {
            return String(localized: "video_message_list_format", length)
        }
        return String(localized: "video_message_spoken_from_format", length, NameDisplay.isolate(author))
    }
}

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): the round tile of a circle: its picture or the player in a round
/// mask, the ring of its playing or of its transfer, the length in the middle before it is here, the time on a plate at
/// its lower start corner with the unread dot after it, and its Download or Cancel in the middle.
final class VideoCircleView: UIView {
    enum Playback: Equatable {
        case none
        case muted
        case withSound
        case paused
        /// Played with sound to its end.
        case ended
    }

    struct Content: Equatable {
        var lengthMs: Int
        var size: String
        var here: Bool
        var action: AirFileAction?
        var actionTitle: String?
        var progress: CGFloat?
        var unread: Bool
        var rightToLeft: Bool
    }

    /// The sunken disc a circle stands on before its picture comes.
    let ground = CAShapeLayer()
    /// The first picture, drawn round once (VideoCircleImages.round): nothing of the tile is masked at rest.
    let poster = UIImageView()
    /// While a player shows its square frames: their corners painted in the flat ground of the log (no mask); over a
    /// wallpaper that is not one colour the player's layer is cut by a circle instead, only while it plays.
    let corners = UIImageView()
    let ring = CAShapeLayer()
    /// KHANDAQ (task 47, design/DESIGN.md "Play on a video"): Play in `fixed-white` on a disc of `media-shade` the size
    /// of a control, as on a video; the outline alone was lost on a light picture.
    let playMark = ChatGalleryMarkView(onMedia: true)
    let lengthLabel = UILabel()
    let sizeLabel = UILabel()
    let actionButton = UIButton(type: .custom)
    let timePlate = UIView()
    let timeLabel = UILabel()
    let unreadDot = UIView()
    private(set) var playerLayer: AVPlayerLayer?
    private(set) var content: Content?
    private(set) var playback = Playback.none

    var onTap: (() -> Void)?
    var onAction: ((AirFileAction) -> Void)?
    var onPlayback: ((Playback) -> Void)?

    /// The unread dot shows.
    var unread = false {
        didSet {
            unreadDot.isHidden = !unread
            setNeedsLayout()
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        layer.addSublayer(ground)
        poster.contentMode = .scaleToFill
        poster.isUserInteractionEnabled = false
        addSubview(poster)
        corners.isHidden = true
        corners.isUserInteractionEnabled = false
        addSubview(corners)

        ring.fillColor = nil
        ring.strokeColor = KQColor.accent.cgColor
        ring.lineWidth = 3
        ring.lineCap = kCALineCapRound
        ring.strokeEnd = 0
        layer.addSublayer(ring)

        playMark.show(symbol: ChatGenericFileCell.playSymbol, ring: nil)
        playMark.isHidden = true
        addSubview(playMark)

        lengthLabel.font = KQFont.tabular(KQFont.font(.heading))
        lengthLabel.textColor = KQColor.ink
        lengthLabel.textAlignment = .center
        sizeLabel.font = KQTypeScale.font(.messageMeta)
        sizeLabel.textColor = KQColor.ink2
        sizeLabel.textAlignment = .center
        addSubview(lengthLabel)
        addSubview(sizeLabel)

        actionButton.tintColor = KQColor.fixedWhite
        actionButton.backgroundColor = KQColor.mediaControl
        actionButton.addTarget(self, action: #selector(VideoCircleView.actionTapped), for: .touchUpInside)
        addSubview(actionButton)

        timePlate.backgroundColor = KQColor.mediaShade
        timePlate.isUserInteractionEnabled = false
        timeLabel.font = KQFont.tabular(KQFont.font(.caption))
        timeLabel.textColor = KQColor.fixedWhite
        timePlate.addSubview(timeLabel)
        addSubview(timePlate)

        unreadDot.backgroundColor = KQColor.accent
        unreadDot.isHidden = true
        unreadDot.isUserInteractionEnabled = false
        addSubview(unreadDot)

        let tap = UITapGestureRecognizer(target: self, action: #selector(VideoCircleView.tapped))
        // KHANDAQ (MSG-45, task 52): on a line that takes the double tap it waits for it (QuickReactionTaps).
        tap.name = QuickReactionTaps.waitsName
        addGestureRecognizer(tap)
        isAccessibilityElement = false
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func show(_ content: Content) {
        self.content = content
        unread = content.unread
        let notHere = !content.here
        lengthLabel.isHidden = !notHere
        sizeLabel.isHidden = !notHere
        lengthLabel.text = AppDigits.local(VideoMessage.lengthText(durationMs: content.lengthMs))
        sizeLabel.text = content.size
        actionButton.isHidden = content.action == nil
        actionButton.accessibilityLabel = content.actionTitle
        actionButton.setImage(VideoCircleView.glyph(for: content.action), for: .normal)
        if notHere {
            ring.strokeEnd = content.progress ?? 0
            ring.isHidden = content.progress == nil
        }
        showPlayback(playback)
    }

    func showProgress(_ share: CGFloat) {
        guard content?.here == false else {
            return
        }
        ring.isHidden = false
        ring.strokeEnd = max(0, min(1, share))
    }

    private static func glyph(for action: AirFileAction?) -> UIImage? {
        switch action {
            case .cancel?, .decline?:
                return AirIcon.image("x", side: KQSize.icon)
            case .retry?:
                return AirIcon.image("refresh", side: KQSize.icon)
            case .pause?:
                return UIImage(systemName: "pause.fill")
            case .accept?, .show?, .resume?:
                return UIImage(systemName: "arrow.down")
            case nil:
                return nil
        }
    }

    /// The player's layer goes into the round mask, under the marks; nil takes it out.
    func attach(_ player: AVPlayer?) {
        if let player = player {
            let layer = playerLayer ?? AVPlayerLayer()
            layer.player = player
            layer.videoGravity = .resizeAspectFill
            if playerLayer == nil {
                self.layer.insertSublayer(layer, above: poster.layer)
                playerLayer = layer
            }
            setNeedsLayout()
        }
        else {
            playerLayer?.player = nil
            playerLayer?.removeFromSuperlayer()
            playerLayer = nil
            corners.isHidden = true
        }
    }

    /// The first picture of the circle, or none: drawn round once, at the largest side a tile shows it.
    func showPoster(_ image: UIImage?, key: String?) {
        poster.image = image.map { VideoCircleImages.round($0, side: ChatCircleCell.grownSide, key: key) }
    }

    /// How it plays now: the play mark while it is here and nothing plays, the ring while it plays with sound.
    func showPlayback(_ playback: Playback) {
        let changed = playback != self.playback
        self.playback = playback
        let here = content?.here == true
        playMark.isHidden = !here || playback == .muted || playback == .withSound
        if here {
            ring.isHidden = !(playback == .withSound || playback == .paused)
            if ring.isHidden {
                ring.strokeEnd = 0
            }
        }
        showTime(left: nil)
        if changed {
            onPlayback?(playback)
        }
    }

    /// The player left it while it was drawn for another message: nothing plays here, and nobody is told.
    func forgetPlayback() {
        let told = onPlayback
        onPlayback = nil
        showPlayback(.none)
        onPlayback = told
    }

    /// The ring at `share` of the circle and the time left on its plate.
    func showPlaying(share: CGFloat, leftMs: Int) {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        ring.strokeEnd = max(0, min(1, share))
        CATransaction.commit()
        showTime(left: leftMs)
    }

    private func showTime(left: Int?) {
        guard let content = content else {
            return
        }
        let ms = left ?? content.lengthMs
        let words = AppDigits.local(VideoMessage.lengthText(durationMs: max(ms, 0)))
        // KHANDAQ (APP-10, 16.12.2026): told once a frame while it plays, the plate takes new words, and is laid out
        // again, only when its second changes.
        guard timeLabel.text != words || timePlate.isHidden == content.here else {
            return
        }
        timeLabel.text = words
        // Before it is here the length stands in the middle.
        timePlate.isHidden = !content.here
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let side = min(bounds.width, bounds.height)
        let square = CGRect(x: 0, y: 0, width: side, height: side)
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        ground.frame = square
        ground.path = UIBezierPath(ovalIn: square).cgPath
        ground.fillColor = KQColor.sunken.resolvedColor(with: traitCollection).cgColor
        poster.frame = square
        roundPlayer(in: square)
        CATransaction.commit()
        let inset = ring.lineWidth / 2
        ring.frame = square
        // From the top, clockwise.
        ring.path = UIBezierPath(arcCenter: CGPoint(x: side / 2, y: side / 2), radius: side / 2 - inset,
                                 startAngle: -CGFloat.pi / 2, endAngle: 3 * CGFloat.pi / 2, clockwise: true).cgPath
        playMark.frame = CGRect(x: (side - KQSize.control) / 2, y: (side - KQSize.control) / 2,
                                width: KQSize.control, height: KQSize.control)
        let button = KQSize.targetIos
        actionButton.frame = CGRect(x: (side - button) / 2, y: side / 2 - button - KQSpace.x4, width: button, height: button)
        actionButton.layer.cornerRadius = button / 2
        let length = lengthLabel.sizeThatFits(bounds.size)
        let size = sizeLabel.sizeThatFits(bounds.size)
        let lengthTop = actionButton.isHidden ? side / 2 - length.height : side / 2 + KQSpace.x4
        lengthLabel.frame = CGRect(x: 0, y: lengthTop, width: side, height: ceil(length.height))
        sizeLabel.frame = CGRect(x: 0, y: lengthLabel.frame.maxY, width: side, height: ceil(size.height))

        let words = timeLabel.sizeThatFits(CGSize(width: side, height: side))
        let padding = AirEntryMeta.mediaPadding
        let plate = CGSize(width: ceil(words.width) + 2 * padding.width, height: ceil(words.height) + 2 * padding.height)
        // At the lower start corner, inside the circle's square, where the meta at the end corner leaves it room.
        let rightToLeft = content?.rightToLeft ?? false
        let x = rightToLeft ? side - KQSpace.x8 - plate.width : KQSpace.x8
        timePlate.frame = CGRect(x: x, y: side - KQSpace.x8 - plate.height, width: plate.width, height: plate.height)
        timePlate.layer.cornerRadius = min(KQRadius.round, plate.height / 2)
        timeLabel.frame = CGRect(x: padding.width, y: padding.height, width: ceil(words.width), height: ceil(words.height))
        // The dot at the circle's end edge, beside it on the ground of the log, where `accent` is meant to stand.
        let dotX = rightToLeft ? -KQSpace.x6 - KQSize.dot : side + KQSpace.x6
        unreadDot.frame = CGRect(x: dotX, y: side / 2 - KQSize.dot / 2, width: KQSize.dot, height: KQSize.dot)
        unreadDot.layer.cornerRadius = KQSize.dot / 2
    }

    /// The square frames of the player round: their corners painted in the ground of the log where it is one flat colour,
    /// which costs nothing as the log scrolls; over a gradient, a pattern or a photo cut by a circle, a pass off screen for
    /// the one circle that plays, as a picture of a bubble is cut there (AirBubbleCoverView).
    private func roundPlayer(in square: CGRect) {
        guard let player = playerLayer else {
            corners.isHidden = true
            return
        }
        player.frame = square
        let flat = ChatWallpaperView.isFlat(around: self)
        corners.isHidden = !flat
        if flat {
            player.mask = nil
            let colour = ChatWallpaperView.logGround(around: self).resolvedColor(with: traitCollection)
            corners.frame = square
            corners.image = VideoCircleImages.corners(side: square.width, colour: colour)
        }
        else {
            let mask = player.mask as? CAShapeLayer ?? CAShapeLayer()
            mask.frame = player.bounds
            mask.path = UIBezierPath(ovalIn: player.bounds).cgPath
            player.mask = mask
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        setNeedsLayout()
    }

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        // The tile is round: a tap in its corners belongs to the row.
        let side = min(bounds.width, bounds.height)
        let centre = CGPoint(x: side / 2, y: side / 2)
        return hypot(point.x - centre.x, point.y - centre.y) <= side / 2 || actionButton.frame.contains(point)
    }

    @objc private func tapped() {
        onTap?()
    }

    @objc private func actionTapped() {
        if let action = content?.action {
            onAction?(action)
        }
    }
}

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): the one player of circles. At most one circle plays: muted and
/// looping when autoplayed, with sound from the start on a tap (the playback session the voice note's player uses).
/// Played with sound to its end, it says so and stops.
final class VideoCirclePlayer {
    static let shared = VideoCirclePlayer()

    /// The volume the player has when it plays with sound; the tests set 0, so nothing sounds on the machine that runs
    /// them, while the player is not muted.
    static var soundVolume: Float = 1

    private(set) var currentId: String?
    private(set) var withSound = false
    private(set) var isPaused = false
    /// The tile that shows the circle that plays.
    private(set) weak var view: VideoCircleView?
    private(set) var player: AVQueuePlayer?
    private var looper: AVPlayerLooper?
    private var lengthMs = 0
    /// KHANDAQ (APP-10, 16.12.2026): the ring and the time of the circle that plays with sound, once a frame of the
    /// screen, reading the player's time once a frame, where a time observer stepped them every 50 ms.
    private lazy var frames = CircleFrames { [weak self] in
        guard let self = self, self.withSound, !self.isPaused, let player = self.player else {
            return
        }
        self.tick(player.currentTime())
    }
    /// Whether its frames step it now: for the tests.
    var stepsOnceAFrame: Bool {
        return frames.isRunning
    }
    private var endObserver: NSObjectProtocol?
    private var statusObservation: NSKeyValueObservation?
    private var voiceObserver: NSObjectProtocol?
    /// KHANDAQ (task 29): the audio taken by another sound, or the headphones gone.
    private var audioObservers: [NSObjectProtocol] = []
    /// The circle that plays with sound is one of theirs: played to its end, it is marked played.
    private var theirs = false
    /// KHANDAQ (task 29): when the circle that plays with sound started or went on after a pause.
    private var playingSince: Date?
    /// The circles whose file did not play: autoplay does not ask for them again.
    private(set) var notPlayable = Set<String>()
    /// KHANDAQ (task 31): messages that went at their end (messagesGone(_:)).
    private var autoDeleteObserver: NSObjectProtocol?

    init() {
        autoDeleteObserver = NotificationCenter.default.addObserver(forName: .octAutoDeleteDidRemoveMessages, object: nil,
                                                                    queue: .main) { [weak self] note in
            self?.messagesGone(note.userInfo?[kOCTAutoDeleteRemovedIdentifiersKey] as? [String] ?? [])
        }
        // A voice note that starts stops a circle that plays with sound, as a circle stops a voice note.
        voiceObserver = NotificationCenter.default.addObserver(forName: .chatVoiceMessagePlayerStateDidChange, object: nil,
                                                               queue: .main) { [weak self] notification in
            guard let self = self, self.withSound,
                  let state = notification.userInfo?["state"] as? ChatVoiceMessagePlayerState, state.isPlaying else {
                return
            }
            self.stopAll()
        }
        // KHANDAQ (task 29, docs/PLAY-NEXT.md section 9): another sound takes the audio (a call of the phone, another app)
        // or the headphones go: the circle that plays with sound pauses, as a second tap pauses it, and nothing follows.
        audioObservers = PlayNext.observeAudioTakenAway { [weak self] in
            guard let self = self, self.withSound, !self.isPaused else {
                return
            }
            self.togglePause()
        }
    }

    func playsWithSound(id: String) -> Bool {
        return withSound && currentId == id
    }

    func autoplays(id: String) -> Bool {
        return !withSound && currentId == id
    }

    /// Muted and looping, until another plays or it is stopped. Nothing changes when it already plays.
    func autoplay(id: String, path: String, in view: VideoCircleView) {
        guard currentId != id else {
            // The same circle in a cell drawn again: the picture goes there.
            rebind(id: id, to: view)
            return
        }
        stopAll()
        // KHANDAQ (task 18, I8): a circle of the open second space plays through its resource loader.
        let item = AVPlayerItem(asset: SpaceMedia.asset(path))
        let player = AVQueuePlayer()
        player.isMuted = true
        player.actionAtItemEnd = .advance
        // A muted circle never takes the sound of another app.
        player.preventsDisplaySleepDuringVideoPlayback = false
        let looper = AVPlayerLooper(player: player, templateItem: item)
        self.looper = looper
        bind(id: id, player: player, view: view, withSound: false)
        // The looper plays copies of the item: its own status says when the file does not play.
        statusObservation = looper.observe(\.status) { [weak self] looper, _ in
            if looper.status == .failed {
                self?.giveUp(on: id)
            }
        }
        player.play()
        view.showPlayback(.muted)
    }

    /// From the start, with sound, once. One of `theirs` played to its end is marked played (VideoCirclePlayed).
    func playWithSound(id: String, path: String, in view: VideoCircleView, theirs: Bool = false) {
        stopAll()
        self.theirs = theirs
        // The voice note's way of playing (ChatVoiceMessagePlayer): the playback session; a voice note stops.
        // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): at the ear, the session of the ear (EarPlayback).
        ChatVoiceMessagePlayer.shared.stop()
        EarPlayback.shared.sessionForPlaying()
        // KHANDAQ (task 18, I8): a circle of the open second space plays through its resource loader.
        let item = AVPlayerItem(asset: SpaceMedia.asset(path))
        let player = AVQueuePlayer(items: [item])
        player.isMuted = false
        player.volume = VideoCirclePlayer.soundVolume
        player.actionAtItemEnd = .pause
        bind(id: id, player: player, view: view, withSound: true)
        watchStatus(of: item, id: id)
        let length = CMTimeGetSeconds(item.asset.duration)
        lengthMs = length.isFinite ? Int(length * 1_000) : 0
        frames.start()
        endObserver = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main) { [weak self] _ in
            self?.playedToTheEnd(id: id)
        }
        player.play()
        playingSince = Date()
        view.showPlayback(.withSound)
        // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): it plays with sound: the phone at the ear takes it there.
        EarPlayback.shared.soundMayHaveChanged()
    }

    /// A second tap: pause, and go on.
    func togglePause() {
        guard withSound, let player = player else {
            return
        }
        isPaused = !isPaused
        if isPaused {
            player.pause()
            frames.stop()
            view?.showPlayback(.paused)
        }
        else {
            player.play()
            playingSince = Date()
            frames.start()
            view?.showPlayback(.withSound)
        }
        // KHANDAQ (task 49): paused or played on, for the ear.
        EarPlayback.shared.soundMayHaveChanged()
    }

    /// The circle `id` stops, if it plays, and shows its first picture again.
    func stop(id: String) {
        if currentId == id {
            stopAll()
        }
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6; the audit of MSG-34, 2l): the messages with these ids went
    /// at their end. The circle of one that plays, with sound or muted, stops, and nothing follows it.
    func messagesGone(_ messageIds: [String]) {
        guard !messageIds.isEmpty else {
            return
        }
        if let current = currentId, messageIds.contains(current) {
            stopAll()
        }
        notPlayable.subtract(messageIds)
    }

    func stopAll() {
        let view = self.view
        let wasPlaying = currentId != nil
        frames.stop()
        if let observer = endObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        endObserver = nil
        statusObservation?.invalidate()
        statusObservation = nil
        player?.pause()
        looper?.disableLooping()
        looper = nil
        player = nil
        currentId = nil
        withSound = false
        isPaused = false
        theirs = false
        self.view = nil
        if wasPlaying {
            view?.attach(nil)
            view?.showPlayback(.none)
            // KHANDAQ (task 49): nothing of it plays any more, for the ear.
            EarPlayback.shared.soundMayHaveChanged()
        }
    }

    /// KHANDAQ (task 18, I9): another space opens: the circle that plays stops, and the circles of the closed one that
    /// did not play are forgotten.
    func reset() {
        stopAll()
        notPlayable.removeAll()
    }

    /// A tile drawn for another message lets the player's picture go; the circle goes on playing until it is drawn again
    /// (rebind) or found off the screen (VideoCircleAutoplay.update). Nothing is told: the tile is being drawn anew.
    func release(_ view: VideoCircleView) {
        guard self.view === view else {
            return
        }
        view.attach(nil)
        view.forgetPlayback()
        self.view = nil
    }

    /// A cell drawn again for the circle that plays takes the player's picture.
    func rebind(id: String, to view: VideoCircleView) {
        guard currentId == id, let player = player, self.view !== view else {
            return
        }
        self.view?.attach(nil)
        self.view = view
        view.attach(player)
        view.showPlayback(withSound ? (isPaused ? .paused : .withSound) : .muted)
    }

    private func watchStatus(of item: AVPlayerItem, id: String) {
        statusObservation = item.observe(\.status) { [weak self] item, _ in
            if item.status == .failed {
                self?.giveUp(on: id)
            }
        }
    }

    /// A file that does not play stops, and autoplay leaves it.
    private func giveUp(on id: String) {
        DispatchQueue.main.async {
            guard self.currentId == id else {
                return
            }
            self.notPlayable.insert(id)
            self.stopAll()
        }
    }

    private func bind(id: String, player: AVQueuePlayer, view: VideoCircleView, withSound: Bool) {
        self.player = player
        self.view = view
        currentId = id
        self.withSound = withSound
        isPaused = false
        view.attach(player)
    }

    private func tick(_ time: CMTime) {
        guard withSound, lengthMs > 0 else {
            return
        }
        let ms = Int(CMTimeGetSeconds(time) * 1_000)
        view?.showPlaying(share: CGFloat(ms) / CGFloat(lengthMs), leftMs: lengthMs - ms)
    }

    private func playedToTheEnd(id: String) {
        guard currentId == id, withSound else {
            return
        }
        // KHANDAQ (task 29, docs/PLAY-NEXT.md section 5): the player marks it played, not the cell, which may be gone by
        // then.
        if theirs {
            VideoCirclePlayed.shared.markPlayed(id)
        }
        let since = playingSince
        let view = self.view
        view?.showPlayback(.ended)
        stopAll()
        view?.showPlayback(.none)
        // KHANDAQ (task 29): played with sound to its end by itself; the conversation starts the next (PlayNext).
        PlayNext.tellPlayedToItsEnd(messageId: id, played: .circle, since: since, seekLeftMs: nil)
    }
}

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): the circles of theirs played with sound to their end on this
/// device; the rest have the unread dot. Nothing of it is sent.
final class VideoCirclePlayed {
    /// KHANDAQ (task 18, I9): made again for the space that opens (ProfileScoped).
    private(set) static var shared = VideoCirclePlayed()
    static let storageKey = "khandaq.videoMessages.played"
    /// The newest this many are kept.
    static let kept = 5_000

    private let defaults: ProfileKeyValues
    private var played: [String]
    private var set: Set<String>

    /// The played of the profile open now, read again: another space opened.
    static func reload() {
        shared = VideoCirclePlayed()
    }

    init(defaults: ProfileKeyValues = SpaceDefaults.current) {
        self.defaults = defaults
        played = defaults.stringArray(forKey: VideoCirclePlayed.storageKey) ?? []
        set = Set(played)
    }

    func isPlayed(_ id: String) -> Bool {
        return set.contains(id)
    }

    func markPlayed(_ id: String) {
        guard !set.contains(id) else {
            return
        }
        played.append(id)
        set.insert(id)
        if played.count > VideoCirclePlayed.kept {
            let gone = played.prefix(played.count - VideoCirclePlayed.kept)
            gone.forEach { set.remove($0) }
            played.removeFirst(gone.count)
        }
        defaults.set(played, forKey: VideoCirclePlayed.storageKey)
    }
}

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): which circle of a conversation autoplays: at most one, the one
/// nearest the end of the log among those here and at least half on screen; none with reduced motion, in Low Power Mode,
/// with the system's Auto-Play Video Previews off (task 47) or while the app is not active, nor while one plays with
/// sound. One per table, told of every scroll and every drawn circle; it checks again on the next turn of the run loop.
final class VideoCircleAutoplay {
    struct Candidate: Equatable {
        let id: String
        /// How much of it is on screen, 0 to 1.
        let shown: CGFloat
        /// How near the end of the log: the larger, the nearer (its lower edge on the screen).
        let nearEnd: CGFloat
        let here: Bool
    }

    struct Conditions: Equatable {
        var reduceMotion: Bool
        var lowPower: Bool
        var active: Bool
        var soundPlays: Bool
        /// KHANDAQ (task 47, docs/VIDEO-MESSAGES.md section 5): Settings > Accessibility > Motion > Auto-Play Video
        /// Previews; off, no circle plays by itself, as no video of the system does.
        var videoAutoplay = true

        static var now: Conditions {
            return Conditions(reduceMotion: UIAccessibilityIsReduceMotionEnabled(),
                              lowPower: ProcessInfo.processInfo.isLowPowerModeEnabled,
                              active: UIApplication.shared.applicationState == .active,
                              soundPlays: VideoCirclePlayer.shared.withSound,
                              videoAutoplay: UIAccessibility.isVideoAutoplayEnabled)
        }
    }

    /// The conditions the next check reads; the tests put their own.
    static var conditions: () -> Conditions = { Conditions.now }

    /// KHANDAQ (task 29, docs/PLAY-NEXT.md section 6, VIDEO-MESSAGES.md section 5): a circle plays with sound only while
    /// at least half of it is on the screen; scrolled further away, it stops (it stopped under a quarter).
    static let soundShown: CGFloat = 0.5

    /// The circle that autoplays among `candidates`, or none.
    static func choose(_ candidates: [Candidate], _ conditions: Conditions) -> String? {
        guard !conditions.reduceMotion, !conditions.lowPower, conditions.active, !conditions.soundPlays,
              conditions.videoAutoplay else {
            return nil
        }
        return candidates.filter { $0.here && $0.shown >= 0.5 }.max { $0.nearEnd < $1.nearEnd }?.id
    }

    private static let byTable = NSMapTable<UITableView, VideoCircleAutoplay>.weakToStrongObjects()

    static func of(_ table: UITableView) -> VideoCircleAutoplay {
        if let known = byTable.object(forKey: table) {
            return known
        }
        let made = VideoCircleAutoplay(table: table)
        byTable.setObject(made, forKey: table)
        return made
    }

    private weak var table: UITableView?
    private var scrolling: NSKeyValueObservation?
    private var observers: [NSObjectProtocol] = []
    private var scheduled = false

    private init(table: UITableView) {
        self.table = table
        scrolling = table.observe(\.contentOffset) { [weak self] _, _ in
            self?.schedule()
        }
        let center = NotificationCenter.default
        let names: [Notification.Name] = [.UIApplicationDidBecomeActive, .UIApplicationWillResignActive,
                                          .NSProcessInfoPowerStateDidChange, .UIAccessibilityReduceMotionStatusDidChange,
                                          UIAccessibility.videoAutoplayStatusDidChangeNotification]
        for name in names {
            observers.append(center.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                self?.schedule()
            })
        }
    }

    deinit {
        scrolling?.invalidate()
        observers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    func schedule() {
        guard !scheduled else {
            return
        }
        scheduled = true
        DispatchQueue.main.async { [weak self] in
            self?.scheduled = false
            self?.update()
        }
    }

    /// Looks at the circles on screen now: the chosen one autoplays, any other that did stops; one that plays with sound
    /// and was scrolled away stops.
    func update() {
        guard let table = table, let window = table.window else {
            return
        }
        let screen = VideoCircleAutoplay.visibleRect(of: table, in: window)
        var candidates: [Candidate] = []
        var cells: [String: ChatCircleCell] = [:]
        for case let cell as ChatCircleCell in table.visibleCells {
            guard let id = cell.messageId, cell.window != nil else {
                continue
            }
            let frame = cell.circleView.convert(cell.circleView.bounds, to: window)
            let area = frame.width * frame.height
            let shownArea = frame.intersection(screen)
            let shown = area > 0 && !shownArea.isNull ? (shownArea.width * shownArea.height) / area : 0
            let plays = cell.playablePath != nil && !VideoCirclePlayer.shared.notPlayable.contains(id)
            candidates.append(Candidate(id: id, shown: shown, nearEnd: frame.maxY, here: plays))
            cells[id] = cell
        }
        let player = VideoCirclePlayer.shared
        if player.withSound, let id = player.currentId,
           candidates.first(where: { $0.id == id }).map({ $0.shown < VideoCircleAutoplay.soundShown }) ?? true {
            // Scrolled away: it stops and shrinks back.
            player.stopAll()
        }
        let chosen = VideoCircleAutoplay.choose(candidates, VideoCircleAutoplay.conditions())
        if let id = chosen, let cell = cells[id], let path = cell.playablePath {
            player.autoplay(id: id, path: path, in: cell.circleView)
        }
        else if !player.withSound, player.currentId != nil {
            player.stopAll()
        }
    }

    /// KHANDAQ (task 29, docs/PLAY-NEXT.md section 6): a circle that grew as it started with sound (a tap or the chain)
    /// may stand under half on the screen at an edge of the log: a table turned upside down grows it upwards. The log
    /// moves the least that shows it at least half (by a point more), so it plays on; never while a finger moves the log.
    static func keepHalfShown(_ circle: VideoCircleView, in table: UITableView) {
        guard let window = table.window, !table.isTracking, !table.isDragging, !table.isDecelerating else {
            return
        }
        table.layoutIfNeeded()
        let frame = circle.convert(circle.bounds, to: window)
        let screen = visibleRect(of: table, in: window)
        guard frame.height > 0, screen.height > 0 else {
            return
        }
        let wanted = min(frame.height, screen.height) * soundShown + 1
        let shown = max(0, min(frame.maxY, screen.maxY) - max(frame.minY, screen.minY))
        guard shown < wanted else {
            return
        }
        // Down the screen when it is cut at the top, up when it is cut at the bottom.
        let down = frame.minY < screen.minY ? wanted - shown : shown - wanted
        let insets = table.adjustedContentInset
        let lowest = -insets.top
        let highest = max(lowest, table.contentSize.height - table.bounds.height + insets.bottom)
        // A table turned upside down moves its rows down the screen as its offset grows.
        let y = table.contentOffset.y + (table.transform.d < 0 ? down : -down)
        table.setContentOffset(CGPoint(x: table.contentOffset.x, y: min(max(y, lowest), highest)), animated: false)
    }

    /// The part of the screen the log shows: the table less what stands over it (the bars, the field).
    private static func visibleRect(of table: UITableView, in window: UIWindow) -> CGRect {
        let frame = table.convert(table.bounds, to: window)
        let insets = table.adjustedContentInset
        // An inverted log (the newest row at the bottom) has its insets the other way round on the screen.
        let inverted = table.transform.d < 0
        let top = inverted ? insets.bottom : insets.top
        let bottom = inverted ? insets.top : insets.bottom
        return CGRect(x: frame.minX, y: frame.minY + top, width: frame.width, height: max(0, frame.height - top - bottom))
    }
}

/// KHANDAQ (task 26): the pictures of a circle's tile drawn round once, so that nothing of a row is clipped to a round
/// shape as the log scrolls (AirBubbleTests.testNothingOfABubbleIsDrawnOffScreen).
enum VideoCircleImages {
    private static let rounded = NSCache<NSString, UIImage>()
    private static let covers = NSCache<NSString, UIImage>()

    /// KHANDAQ (task 18, I9): another space opens: the pictures of its circles, kept by file, go. The corners, kept by
    /// colour, are nobody's.
    static func forgetPictures() {
        rounded.removeAllObjects()
    }

    /// `image` aspect-filled into a circle `side` across, the rest clear. `key` (the file) keeps it for the next time.
    static func round(_ image: UIImage, side: CGFloat, key: String?) -> UIImage {
        let name = key.map { "\($0)|\(side)" as NSString }
        if let name = name, let kept = rounded.object(forKey: name) {
            return kept
        }
        let size = CGSize(width: side, height: side)
        let made = UIGraphicsImageRenderer(size: size).image { _ in
            UIBezierPath(ovalIn: CGRect(origin: .zero, size: size)).addClip()
            let scale = max(side / max(image.size.width, 1), side / max(image.size.height, 1))
            let drawn = CGSize(width: image.size.width * scale, height: image.size.height * scale)
            image.draw(in: CGRect(x: (side - drawn.width) / 2, y: (side - drawn.height) / 2, width: drawn.width, height: drawn.height))
        }
        if let name = name {
            rounded.setObject(made, forKey: name)
        }
        return made
    }

    /// A disc `side` across in `colour`: where a picture is still to come.
    static func disc(side: CGFloat, colour: UIColor) -> UIImage {
        let rect = CGRect(x: 0, y: 0, width: side, height: side)
        return UIGraphicsImageRenderer(size: rect.size).image { _ in
            colour.setFill()
            UIBezierPath(ovalIn: rect).fill()
        }
    }

    /// A square `side` across in `colour` with a round hole: the corners laid over square frames.
    static func corners(side: CGFloat, colour: UIColor) -> UIImage {
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        colour.getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        let name = "\(side)|\(red)|\(green)|\(blue)|\(alpha)" as NSString
        if let kept = covers.object(forKey: name) {
            return kept
        }
        let rect = CGRect(x: 0, y: 0, width: side, height: side)
        let made = UIGraphicsImageRenderer(size: rect.size).image { context in
            let shape = UIBezierPath(rect: rect)
            shape.append(UIBezierPath(ovalIn: rect))
            shape.usesEvenOddFillRule = true
            colour.setFill()
            shape.fill()
        }
        covers.setObject(made, forKey: name)
        return made
    }
}

/// KHANDAQ (APP-10, 16.12.2026): what sends CircleFrames its frames: a CADisplayLink in the app (DisplayLinkFrames),
/// the tests' own.
protocol CircleFrameSource: AnyObject {
    /// Calls `frame` once a frame of the screen, from the next one on, on the main thread, until stop().
    func start(_ frame: @escaping () -> Void)
    func stop()
}

/// KHANDAQ (APP-10, 16.12.2026): a step once a frame of the screen, from the frame after start() until stop(), at the
/// rate the screen draws at (120 Hz on a screen with ProMotion): the ring of a circle that plays with sound
/// (VideoCirclePlayer) and of one that records (VideoMessageSession), which a time observer of 50 ms and each picture
/// of the camera stepped. On the main thread, as Android's CircleFrames steps from the Choreographer.
final class CircleFrames {
    /// The source of the frames of a start; the tests put their own.
    static var makeSource: () -> CircleFrameSource = { DisplayLinkFrames() }

    private let step: () -> Void
    private var source: CircleFrameSource?

    init(step: @escaping () -> Void) {
        self.step = step
    }

    deinit {
        source?.stop()
    }

    var isRunning: Bool {
        return source != nil
    }

    /// Steps from the next frame on, once a frame; a start while it runs adds nothing.
    func start() {
        guard source == nil else {
            return
        }
        let source = CircleFrames.makeSource()
        self.source = source
        source.start { [weak self] in
            self?.frame()
        }
    }

    /// No step after this one, also when a step stops it.
    func stop() {
        source?.stop()
        source = nil
    }

    private func frame() {
        guard source != nil else {
            return
        }
        step()
    }
}

/// The frames of the screen: a CADisplayLink in the common modes of the main run loop, so it steps while the
/// conversation scrolls too, asking for the highest rate the screen has.
final class DisplayLinkFrames: NSObject, CircleFrameSource {
    private var link: CADisplayLink?
    private var frame: (() -> Void)?

    func start(_ frame: @escaping () -> Void) {
        stop()
        self.frame = frame
        let link = CADisplayLink(target: self, selector: #selector(onFrame))
        let fastest = Float(max(UIScreen.main.maximumFramesPerSecond, 30))
        link.preferredFrameRateRange = CAFrameRateRange(minimum: 30, maximum: fastest, preferred: fastest)
        link.add(to: .main, forMode: .commonModes)
        self.link = link
    }

    func stop() {
        link?.invalidate()
        link = nil
        frame = nil
    }

    @objc private func onFrame() {
        frame?()
    }
}
