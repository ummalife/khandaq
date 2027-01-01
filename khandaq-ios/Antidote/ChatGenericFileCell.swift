// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// A file, a photo or a video, or a voice note as an entry of the log (redesign stage 3, E8): a bubble as that of a text
/// (AirBubbleEntry) with the attachment in it. The preview of a photo or a video fills the bubble with the caption under
/// it; a file shows its name and size, and while it moves the bar, what is left and the actions (AirFileRowView); a voice
/// note shows its play button, its wave and its length. The time, and the status mark of our own entries, end the caption,
/// stand over a picture that has nothing under it, or beside the lowest line of a file. ChatIncomingFileCell and
/// ChatOutgoingFileCell only say which way the file goes.
class ChatGenericFileCell: ChatMovableDateCell {
    /// The preview of a photo or a video.
    var loadingView: LoadingImageView!
    /// The name, the size and the transfer of a file; under a preview, the transfer alone.
    var fileRow: AirFileRowView!
    var voiceMessageView: ChatVoiceMessageView!

    /// The bubble, its meta, its reactions and its author's tile.
    let entry = AirBubbleEntry()
    /// The player and the file row, between the paddings of the bubble.
    private var fileBody: AirFileBodyView!
    private var showsPreview = false
    private var shownCaption: String?
    /// KHANDAQ (redesign v2, C05): a video's length with the play glyph before it (AirMediaLengthView).
    private let videoBadge = AirMediaLengthView()
    private lazy var summaryElement = ChatFileEntryElement(cell: self)
    /// The delegate of the tap of the file row (the recognizer keeps its delegate weakly).
    private let fileRowTapFilter = ChatFileRowTapFilter()
    private var fileModel: ChatGenericFileCellModel?
    private var personName: String?
    private var personOnline = true
    private var notSentAgain = false
    private var senderNamesNobody = false
    private var ownNodeWait: AirNetworkState?
    /// KHANDAQ (task 24): the mark of a photo or a video of theirs before its bytes (model.placeholder).
    private var placeholder: LargeFileRules.TheirFileKind?
    private var stoppedNote: LargeFileRules.StoppedNote?
    private var preparingNote: String?
    /// KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): the one mark in the middle of the box of a photo or a video
    /// (refreshBoxMark), light on the media shade as the marks of an album's cells and of the gallery's tiles.
    private let boxMark = ChatGalleryMarkView(onMedia: true)
    /// The box is of a video that is here: Play stands over its frame, or on its plate where none could be read.
    private var playsVideo = false

    /// The way the file goes; ChatOutgoingFileCell says false.
    var isIncoming: Bool {
        return true
    }

    /// KHANDAQ (media albums): what VoiceOver says of an attachment a subclass draws itself as the picture of the bubble
    /// (ChatAlbumCell), which then hides the preview and the file row of one file; nil for the cell's own.
    var ownAttachmentSpokenText: String? {
        return nil
    }

    /// The elements VoiceOver reaches in the attachment, in the order they stand: the voice note and the transfer; the
    /// tiles of an album.
    var attachmentElements: [Any] {
        // An audio file's row stands over its player (AirFileBodyView.rowFirst).
        let parts: [UIView] = fileBody.rowFirst ? [fileRow, voiceMessageView] : [voiceMessageView, fileRow]
        return parts.filter { !$0.isHidden }
    }

    // KHANDAQ (#36): remembered after a full voice configure, so a refresh driven by the player (timer
    // or notification) changes the button and the wave without building the model again, which would
    // drop `onPlayTapped` after the first tick.
    private var voicePlaybackMessageId: String?
    private var voicePlaybackDuration: TimeInterval = 0
    private var voicePlaybackEnabled = false

    var bubbleView: BubbleView {
        return entry.bubble
    }

    /// KHANDAQ (28.11.2026): the quote of the message a file sent as a reply answers, over the attachment, as over a
    /// text reply.
    var replyQuoteView: ChatReplyQuoteView {
        return entry.bubble.replyQuoteView
    }

    // KHANDAQ (#192, 0.2.61): the reactions under the attachment, as chips.
    var reactionsView: AirReactionChipsView {
        return entry.bubble.reactionsView
    }

    var progressObject: ChatProgressProtocol? {
        didSet {
            progressObject?.updateProgress = { [weak self] (progress: Float) -> Void in
                self?.updateProgress(CGFloat(progress))
            }

            progressObject?.updateEta = { [weak self] (eta: CFTimeInterval, bytesPerSecond: OCTToxFileSize) -> Void in
                self?.updateEta(String(timeInterval: eta))
                self?.updateBytesPerSecond(bytesPerSecond)
            }
        }
    }

    var state: ChatGenericFileCellModel.State = .waitingConfirmation
    private var transferBytesTotal: Int64 = 0
    /// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 6): the line of the file while it moves, and whether the
    /// table shows the cell (displayChanged): on screen is shown there and in a window.
    private var transferLine: AirTransferLine?
    private var displayed = false

    var startLoadingHandle: (() -> Void)?
    /// KHANDAQ (02.12.2026, inbox #106): `startLoadingHandle` shows a file that is here already (Show, not Accept).
    var showsOnTap = false
    var cancelHandle: (() -> Void)?
    var retryHandle: (() -> Void)?
    var pauseOrResumeHandle: (() -> Void)?
    var openHandle: (() -> Void)?

    /// The preview has come: the photo or the first frame of the video, filling its box. Call it after
    /// setupWithTheme(_:model:).
    func setButtonImage(_ image: UIImage) {
        canBeCopied = true

        // KHANDAQ (#15): aspect-filled in a box of the media's own shape, neither stretched nor squashed.
        loadingView.imageButton.setBackgroundImage(nil, for: UIControlState())
        loadingView.imageButton.imageView?.contentMode = .scaleAspectFill
        loadingView.imageButton.imageView?.clipsToBounds = true
        loadingView.imageButton.contentHorizontalAlignment = .fill
        loadingView.imageButton.contentVerticalAlignment = .fill
        loadingView.imageButton.setImage(image, for: UIControlState())
        loadingView.centerImageView.image = nil
        loadingView.progressView.isHidden = true
        loadingView.topLabel.isHidden = true
        loadingView.bottomLabel.isHidden = true

        // The box was sized from the file before the image came; an image of another shape (a photo
        // turned by its EXIF orientation) reshapes it only when no size was known.
        if fileModel?.previewSize == nil {
            loadingView.setPreviewSize(image.size)
        }
        showsPreview = true
        if fileModel?.isVoiceMessage == false, state == .done {
            fileRow.isHidden = true
        }
        showAttachment()
    }

    /// A video that is here: Play in the middle of its box, over its frame, or on its plate where no frame can be read
    /// (KHANDAQ 35b; it was an outline drawn in white alone, which a light frame hid).
    func setVideoPlayOverlay() {
        loadingView.centerImageView.image = nil
        playsVideo = true
        refreshBoxMark()
    }

    /// What the mark in the middle of the box shows, for the tests: its symbol and the share of its ring, nil for none.
    var boxMarkShown: (symbol: String?, ring: Float?) {
        return boxMark.isHidden ? (nil, nil) : (boxMark.symbol, boxMark.ring)
    }

    /// A video: its length in the corner of its preview.
    func setVideoDurationLabel(_ text: String) {
        videoBadge.text = text
        videoBadge.isHidden = text.isEmpty
        setNeedsLayout()
        refreshSpokenText()
    }

    override func setupWithTheme(_ theme: Theme, model: BaseCellModel) {
        super.setupWithTheme(theme, model: model)

        guard let fileModel = model as? ChatGenericFileCellModel else {
            assert(false, "Wrong model \(model) passed to cell \(self)")
            return
        }
        self.fileModel = fileModel

        state = fileModel.state
        transferBytesTotal = fileModel.fileSizeBytes
        bindTransferLine(fileModel)
        startLoadingHandle = fileModel.startLoadingHandle
        showsOnTap = fileModel.showsOnTap
        cancelHandle = fileModel.cancelHandle
        retryHandle = fileModel.retryHandle
        pauseOrResumeHandle = fileModel.pauseOrResumeHandle
        openHandle = fileModel.openHandle
        personName = fileModel.personName
        personOnline = fileModel.personOnline
        notSentAgain = fileModel.notSentAgain
        senderNamesNobody = fileModel.senderNamesNobody
        ownNodeWait = fileModel.ownNodeWait
        placeholder = fileModel.placeholder
        stoppedNote = fileModel.stoppedNote
        preparingNote = fileModel.preparingNote

        let isVoice = fileModel.isVoiceMessage
        // KHANDAQ (tester 8263): a voice note, or an audio file, which keeps its name row under the player.
        let playsInline = fileModel.playsInline
        let previewSize = playsInline ? nil : fileModel.previewSize

        // The preview: sized now, the image comes with setButtonImage.
        loadingView.imageButton.setImage(nil, for: UIControlState())
        loadingView.imageButton.setBackgroundImage(nil, for: UIControlState())
        loadingView.centerImageView.image = nil
        loadingView.progressView.isHidden = true
        loadingView.topLabel.isHidden = true
        loadingView.bottomLabel.isHidden = true
        loadingView.backgroundColor = KQColor.sunken
        videoBadge.text = nil
        videoBadge.isHidden = true
        showsPreview = false
        if let size = previewSize {
            loadingView.setPreviewSize(size)
        }
        else {
            loadingView.resetPreviewSize()
        }
        // KHANDAQ (media albums): a subclass that draws its own attachment (ChatAlbumCell) shows no preview and no
        // file row of one file; its picture is its own.
        let drawsOwnAttachment = ownAttachmentSpokenText != nil
        showsPreview = previewSize != nil && !drawsOwnAttachment
        // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.1): a photo or a video of theirs before its bytes: its box on
        // the ground of a picture, with the mark of where its bytes are (refreshBoxMark), and nothing of the file.
        if showsPreview, placeholder != nil {
            // KHANDAQ (task 24, D1, section 11.3): the poster its BEGIN sent, blurred under the mark, and the length of a
            // video in its corner.
            if let poster = fileModel.beforePoster {
                loadingView.imageButton.imageView?.contentMode = .scaleAspectFill
                loadingView.imageButton.imageView?.clipsToBounds = true
                loadingView.imageButton.contentHorizontalAlignment = .fill
                loadingView.imageButton.contentVerticalAlignment = .fill
                // As drawn, never tinted as a template by the button.
                loadingView.imageButton.setImage(poster.withRenderingMode(.alwaysOriginal), for: UIControlState())
            }
            setVideoDurationLabel(fileModel.beforeLength ?? "")
        }
        // A video's Play comes with its box once the chat knows it is one (setVideoPlayOverlay).
        playsVideo = false
        refreshBoxMark()

        // The file row: the whole row for a file, the transfer alone under a preview or a voice note.
        let showsHead = previewSize == nil && !isVoice
        let text = entryText(progress: fileModel.transferProgress)
        let saysSomething = text.progress != nil || !(text.note ?? "").isEmpty || !text.actions.isEmpty
        fileRow.isHidden = drawsOwnAttachment || (!showsHead && (state == .done || !saysSomething))
        fileRow.underPicture = previewSize != nil
        fileRow.configure(name: fileModel.fileName ?? "",
                          size: fileModel.fileSize ?? "",
                          text: text,
                          incoming: isIncoming,
                          showsHead: showsHead,
                          searched: fileModel.searchHighlight)

        voiceMessageView.isHidden = !playsInline
        // An audio file: the line of its name over its player (MED-06).
        fileBody.rowFirst = showsHead && playsInline
        configureVoiceMessagePresentation(fileModel: fileModel, theme: theme)

        entry.show(fileModel, fill: AirBubbleFill.of(side: fileModel.side, isPrivate: false, mentionsYou: false))
        bubbleView.bindReplyQuote(fileModel.replyMeta, theme: theme, inGroup: fileModel.inGroup)
        bubbleView.onReplyQuoteTap = fileModel.onReplyQuoteTap
        // KHANDAQ (15.12.2026, inbox #171): whom a forwarded file came from, over it as over a forwarded text.
        bubbleView.showForwarded(fileModel.forwardedLine)

        // KHANDAQ: the caption sent with a photo, under it in the same bubble; none for a voice note.
        // KHANDAQ (task 27): as drawn, without the emoji the rules hide; a caption with nothing left goes.
        shownCaption = isVoice ? nil : fileModel.caption.flatMap { caption in
            let drawn = EmojiShown.drawn(caption)
            return EmojiRules.isBlank(drawn) ? nil : drawn
        }
        // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 2): a caption is formatted as a text is.
        bubbleView.showText(shownCaption ?? "", searched: fileModel.searchHighlight, formatted: true)
        // KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, Not sent): and "not sent" under a caption of ours that did
        // not go with its file.
        bubbleView.showsCaptionNotSent = shownCaption != nil && fileModel.captionNotSent

        canBeCopied = false
        // KHANDAQ (#192): files, photos and voice notes take reactions too.
        canBeReacted = true
        bindReactions(fileModel.reactionChips)
        // KHANDAQ (21.12.2026): a tap on a chip toggles ours with its emoji (the delegate).
        bubbleView.onReactionTap = { [weak self] emoji in
            guard let cell = self else {
                return
            }
            cell.delegate?.chatMovableDateCellReactionTapped(cell, emoji: emoji)
        }

        let status = entryStatus()
        entry.mark.set(status, animated: false)
        entry.mark.isHidden = isIncoming || status == .none
        showAttachment()

        refreshSpokenText()
        transferLine?.shown(isOnScreen)
    }

    /// KHANDAQ (task 14, part 2): the line of the file while it moves, the one of its message across the cells that show
    /// it; a file that moves no more lets its line go, so its next bytes start a new pass.
    private func bindTransferLine(_ model: ChatGenericFileCellModel) {
        releaseTransferLine()
        guard let id = model.transferId else {
            return
        }
        guard state == .loading else {
            AirTransferLines.stopped(id)
            return
        }
        let line = AirTransferLines.line(for: id)
        line.outgoing = !isIncoming
        line.draw = { [weak self] share, note in
            self?.drawTransfer(share: share, note: note)
        }
        transferLine = line
    }

    private func releaseTransferLine() {
        transferLine?.draw = nil
        transferLine?.shown(false)
        transferLine = nil
    }

    private var isOnScreen: Bool {
        return displayed && window != nil
    }

    /// KHANDAQ (task 14, part 2): the table shows the cell, or no longer does; its line's clock runs only on screen.
    func displayChanged(_ shown: Bool) {
        displayed = shown
        transferLine?.shown(isOnScreen)
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        transferLine?.shown(isOnScreen)
    }

    private func drawTransfer(share: Float, note: String?) {
        guard state == .loading else {
            return
        }
        fileModel?.transferProgress = share
        let shown = note ?? AirFileEntryText.leftText(bytesTotal: transferBytesTotal, progress: share)
        if fileRow.updateProgress(share, note: shown) {
            measureRowAgain()
        }
        // KHANDAQ (35b): the ring of the box of one of theirs before its bytes follows the bar.
        if placeholder != nil {
            refreshBoxMark()
        }
        refreshSpokenText()
    }

    /// KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): the one mark in the middle of the box of a photo or a video.
    /// Before its bytes: Play for a video and a picture for a photo while it waits for a tap (to be accepted, or to go on
    /// after a pause), the ring of the share that came while it comes or waits for its connection to go on, Download
    /// again once it stopped. A video that is here: Play, over its frame or on its plate. Nothing on a photo that is
    /// here, nor on what is not shown as a picture.
    private func refreshBoxMark() {
        guard showsPreview else {
            boxMark.show(symbol: nil, ring: nil)
            return
        }
        if let kind = placeholder, state != .done {
            switch state {
                case .loading, .waitingConnection:
                    boxMark.show(symbol: nil, ring: fileModel?.transferProgress ?? 0)
                case .cancelled where retryHandle != nil:
                    boxMark.show(.stopped, progress: 0)
                default:
                    boxMark.show(symbol: kind == .video ? ChatGenericFileCell.playSymbol : "photo", ring: nil)
            }
            return
        }
        boxMark.show(symbol: playsVideo ? ChatGenericFileCell.playSymbol : nil, ring: nil)
    }

    /// The symbol of Play in the box of a video, as an album's cell has it.
    static let playSymbol = "play.fill"

    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the line "Keep Khandaq open until the file is sent" came
    /// under the file or went: the table measures the row again, without animation, and only while it holds the rows
    /// of its source (UIKit throws on an update that leaves a row out; the change that tells it measures the rows
    /// then).
    private func measureRowAgain() {
        var view = superview
        while let current = view, !(current is UITableView) {
            view = current.superview
        }
        guard let table = view as? UITableView, table.window != nil, table.holdsTheRowsOfItsSource else {
            setNeedsLayout()
            return
        }
        UIView.performWithoutAnimation {
            table.performBatchUpdates(nil)
        }
    }

    /// What fills the bubble: the preview of a photo or a video where the entry has one; a kind of entry that draws its
    /// own says what it is and how large.
    var picture: (view: UIView, size: CGSize)? {
        return showsPreview ? (loadingView, loadingView.box) : nil
    }

    /// Puts the picture and what stands under it in the bubble, and the time where they leave it its place.
    func showAttachment() {
        guard let model = fileModel else {
            return
        }
        let picture = self.picture
        bubbleView.showPicture(picture?.view, size: picture?.size ?? .zero)
        fileBody.setNeedsLayout()
        bubbleView.showBody(fileBody.isEmpty ? nil : fileBody)
        // KHANDAQ (task 24): an edited caption says so, as an edited text does.
        entry.showMeta(time: model.timeText.isEmpty ? model.dateString : model.timeText,
                       edited: model.captionEdited && !(model.caption ?? "").isEmpty)
    }

    override func createViews() {
        revealsTime = false
        super.createViews()

        loadingView = LoadingImageView()
        loadingView.pressedHandle = { [weak self] in
            self?.loadingViewPressed()
        }
        loadingView.onBoxChange = { [weak self] in
            guard let self = self, self.showsPreview else {
                return
            }
            self.showAttachment()
        }
        // For the UI tests only: VoiceOver reaches the preview through the entry.
        loadingView.imageButton.accessibilityIdentifier = "air.file.preview"

        // The length of a video, on the plate the time of a picture has, in its top start corner.
        videoBadge.isHidden = true
        loadingView.addSubview(videoBadge)
        // KHANDAQ (35b): the mark in the middle of the box; the tap goes through it to the box.
        boxMark.isHidden = true
        loadingView.addSubview(boxMark)
        boxMark.snp.makeConstraints {
            $0.center.equalTo(loadingView)
            $0.size.equalTo(KQSize.control)
        }

        fileRow = AirFileRowView()
        fileRow.onAction = { [weak self] action in
            self?.perform(action)
        }
        // A file without a preview opens with a tap on its row, as a photo does with a tap on its preview
        // (0.2.61): the row had only the buttons of the transfer, so a file that was here opened nothing.
        // KHANDAQ (inbox #59, #60): UIKit keeps the tap of a UIButton from a tap recognizer of a view above it, but
        // not the tap of a control of another kind, such as the actions of this row (AirQuietButton): the recognizer
        // took their tap and cancelled the touch in the control, so Pause, Cancel and Send again did nothing. It
        // takes no touch on a control now (ChatFileRowTapFilter).
        let rowTap = UITapGestureRecognizer(target: self, action: #selector(ChatGenericFileCell.fileRowTapped))
        rowTap.delegate = fileRowTapFilter
        // KHANDAQ (MSG-45, task 52): on a line that takes the double tap it waits for it (QuickReactionTaps).
        rowTap.name = QuickReactionTaps.waitsName
        fileRow.addGestureRecognizer(rowTap)

        voiceMessageView = ChatVoiceMessageView()
        voiceMessageView.isHidden = true
        voiceMessageView.onPlayTapped = { [weak self] in
            self?.voicePlayTogglePressed()
        }
        // KHANDAQ (ideas 1): the speed is the app's, not the note's: the player keeps it and applies it.
        voiceMessageView.onSpeedTapped = {
            ChatVoiceMessagePlayer.shared.cycleSpeed()
        }

        fileBody = AirFileBodyView(player: voiceMessageView, row: fileRow)
        entry.install(in: self)
        // The entry says the reactions (refreshSpokenText).
        reactionsView.isAccessibilityElement = false
    }

    override func move(to place: AirBubbleRunPlace) -> Bool {
        return entry.move(to: place)
    }

    override func systemLayoutSizeFitting(_ targetSize: CGSize,
                                          withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
                                          verticalFittingPriority: UILayoutPriority) -> CGSize {
        return CGSize(width: targetSize.width, height: entry.height(rowWidth: targetSize.width))
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        entry.place()
        placeVideoBadge()
    }

    private func placeVideoBadge() {
        guard !videoBadge.isHidden else {
            return
        }
        let inset = AirBubbleMetrics.mediaInset
        let size = videoBadge.sizeThatFits(.zero)
        let x = bubbleView.interfaceRunsRightToLeft ? loadingView.bounds.width - inset - size.width : inset
        videoBadge.frame = CGRect(origin: CGPoint(x: x, y: inset), size: size)
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        progressObject = nil
        fileModel = nil
        releaseTransferLine()
        displayed = false
    }

    // KHANDAQ (0.2.56): a drag on the wave of a voice note scrubs it and never answers the message.
    override var replySwipeExcludedViews: [UIView] {
        return [voiceMessageView.scrubArea]
    }

    override var bubble: BubbleView? {
        return bubbleView
    }

    override var bubbleEntry: AirBubbleEntry? {
        return entry
    }

    override func setEditing(_ editing: Bool, animated: Bool) {
        super.setEditing(editing, animated: animated)

        bubbleView.isUserInteractionEnabled = !editing
    }

    func updateProgress(_ progress: CGFloat) {
        guard state == .loading else {
            return
        }
        let share = Float(progress)
        // KHANDAQ (task 14, part 2, section 6): its line draws it, at most twice a second, with the speed and the time
        // left; an entry without one draws what is left at once, as before.
        if let line = transferLine {
            fileModel?.transferProgress = share
            line.bytes(share: share, total: transferBytesTotal)
            return
        }
        drawTransfer(share: share, note: preparingNote)
    }

    // The note says what is left; the time left and the speed would change it every second.
    func updateEta(_ eta: String) {}

    func updateBytesPerSecond(_ bytesPerSecond: OCTToxFileSize) {}

    // KHANDAQ (#192): the reactions under the attachment, or none.
    func bindReactions(_ chips: [AirReactionChip]) {
        bubbleView.bindReactions(chips)
        entry.contentChanged()
    }

    /// A tap on the preview: open it once it is here.
    func loadingViewPressed() {
        guard state == .done else {
            // KHANDAQ (task 24, 35b, docs/LARGE-FILES.md section 11.1): the box of one of theirs not here starts it, goes
            // on with it or asks for it again, as its entry's Accept (Show), Resume or Download again does; it never
            // pauses, cancels or declines it, which its row's buttons do.
            guard let kind = placeholder else {
                return
            }
            let actions = entryText(progress: fileModel?.transferProgress ?? 0).actions
            if let start = actions.first(where: ChatGenericFileCell.boxTapActions.contains) {
                perform(start)
            }
            else if kind == .video, state == .loading || state == .waitingConnection {
                // A tap on a video on its way asks for it too: a screen reader hears when it is here.
                fileModel?.askedForHandle?()
            }
            return
        }
        openHandle?()
    }

    /// What a tap on the box of a photo or a video of theirs before its bytes may do (section 11.1).
    static let boxTapActions: Set<AirFileAction> = [.show, .accept, .resume, .retry]

    /// The actions that ask for a video of theirs before its bytes (section 11.1): a screen reader hears once it is here.
    static let askActions: Set<AirFileAction> = [.accept, .resume, .retry]

    /// A tap on the row of a file: open it once it is here; a voice note plays from its own button.
    @objc func fileRowTapped() {
        guard fileModel?.isVoiceMessage == false else {
            return
        }
        loadingViewPressed()
    }

    func voicePlayTogglePressed() {
        guard state == .done else {
            return
        }
        fileModel?.voicePlayToggleHandle?()
    }

    func configureVoiceMessagePresentation(fileModel: ChatGenericFileCellModel, theme: Theme) {
        guard fileModel.playsInline else {
            return
        }

        let enabled = fileModel.state == .done
        voiceMessageView.unknownLengthText = fileModel.fileSize
        voiceMessageView.onPlayTapped = { [weak self] in
            self?.voicePlayTogglePressed()
        }
        // KHANDAQ (Android parity): scrub only a note that is here.
        voiceMessageView.onSeek = enabled ? fileModel.voiceSeekHandle : nil

        // KHANDAQ (#36): remembered for the refresh that keeps the handles.
        voicePlaybackMessageId = fileModel.voiceMessageId
        voicePlaybackDuration = fileModel.voiceDuration
        voicePlaybackEnabled = enabled

        if let messageId = fileModel.voiceMessageId,
           let state = ChatVoiceMessagePlayer.shared.state(for: messageId) {
            voiceMessageView.update(isPlaying: state.isPlaying,
                                    progress: state.progress,
                                    currentTime: state.currentTime,
                                    duration: state.duration,
                                    enabled: enabled)
        }
        else {
            voiceMessageView.update(isPlaying: false,
                                    progress: 0,
                                    currentTime: 0,
                                    duration: fileModel.voiceDuration,
                                    enabled: enabled)
        }
        voiceMessageView.showSpeed(fileModel.voiceMessageId.flatMap { ChatVoiceMessagePlayer.shared.speedShown(for: $0) })
    }

    func refreshVoiceMessagePresentation(theme: Theme, fileModel: ChatGenericFileCellModel) {
        guard fileModel.playsInline else {
            return
        }

        configureVoiceMessagePresentation(fileModel: fileModel, theme: theme)
        refreshSpokenText()
    }

    /// KHANDAQ (#36): only the button and the wave, from the shared player, keeping `onPlayTapped`.
    /// Driven by the player's timer and notifications.
    func refreshVoicePlaybackState(theme: Theme) {
        guard !voiceMessageView.isHidden, let messageId = voicePlaybackMessageId else {
            return
        }

        if let state = ChatVoiceMessagePlayer.shared.state(for: messageId) {
            voiceMessageView.update(isPlaying: state.isPlaying,
                                    progress: state.progress,
                                    currentTime: state.currentTime,
                                    duration: state.duration,
                                    enabled: voicePlaybackEnabled)
        }
        else {
            voiceMessageView.update(isPlaying: false,
                                    progress: 0,
                                    currentTime: 0,
                                    duration: voicePlaybackDuration,
                                    enabled: voicePlaybackEnabled)
        }
        voiceMessageView.showSpeed(ChatVoiceMessagePlayer.shared.speedShown(for: messageId))
        refreshSpokenText()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        // The fixed-size fonts of the time and of a video's length are made again for a new text size.
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            videoBadge.refreshFont()
            showAttachment()
        }
        setNeedsLayout()
    }
}

// The transfer.
extension ChatGenericFileCell {
    /// KHANDAQ (wave 1, 30.11.2026): the mark of an outgoing file as its entry shows it, for the footer of its menu
    /// (ChatPrivateController.menuFooter).
    var shownStatus: AirEntryStatus {
        return entryStatus()
    }

    /// KHANDAQ (task 26): what a kind of entry that draws its own transfer needs (ChatCircleCell): the actions of its state
    /// as a file row would offer them, doing one, and saying the entry again.
    var transferActions: [AirFileAction] {
        return entryText(progress: 0).actions
    }

    func performTransferAction(_ action: AirFileAction) {
        perform(action)
    }

    func respeak() {
        refreshSpokenText()
    }
}

private extension ChatGenericFileCell {
    func availableActions() -> Set<AirFileAction> {
        var actions = Set<AirFileAction>()
        if startLoadingHandle != nil {
            actions.insert(showsOnTap ? .show : .accept)
        }
        if cancelHandle != nil {
            actions.formUnion([.decline, .cancel])
        }
        if pauseOrResumeHandle != nil {
            actions.formUnion([.pause, .resume])
        }
        if retryHandle != nil {
            actions.insert(.retry)
        }
        return actions
    }

    func entryText(progress: Float) -> AirFileEntryText {
        return AirFileEntryText.make(state: state,
                                     incoming: isIncoming,
                                     bytesTotal: transferBytesTotal,
                                     progress: progress,
                                     available: availableActions(),
                                     personName: personName,
                                     personOnline: personOnline,
                                     ownNodeWait: ownNodeWait,
                                     notSentAgain: notSentAgain,
                                     movingNote: preparingNote ?? transferLine?.note,
                                     stopped: stoppedNote,
                                     sizeInNote: placeholder != nil,
                                     senderNamesNobody: senderNamesNobody)
    }

    func entryStatus() -> AirEntryStatus {
        let outgoingModel = fileModel as? ChatOutgoingFileCellModel
        guard !isIncoming, outgoingModel?.isSaved != true else {
            return .none
        }
        let delivered = outgoingModel?.delivered ?? false
        return AirFileEntryText.status(state: state, delivered: delivered, personOnline: personOnline)
            .applyingSeen(outgoingModel?.seen ?? false)
    }

    func perform(_ action: AirFileAction) {
        // KHANDAQ (35b, section 11.1): from the box, the row or a screen reader's action alike.
        if placeholder == .video, ChatGenericFileCell.askActions.contains(action) {
            fileModel?.askedForHandle?()
        }
        switch action {
            case .accept, .show:
                startLoadingHandle?()
            case .decline, .cancel:
                cancelHandle?()
            case .pause, .resume:
                pauseOrResumeHandle?()
            case .retry:
                retryHandle?()
        }
    }

    /// One entry for VoiceOver: who and when, then what the file is and how it goes; the voice note's
    /// button and the actions of the transfer follow as their own buttons, in the order they are seen.
    func refreshSpokenText() {
        guard let model = fileModel else {
            return
        }
        var value: [String] = []
        if let marks = transcriptMarksSpoken {
            value.append(marks)
        }
        // KHANDAQ (15.12.2026, inbox #171): whom a forwarded file came from, as over a forwarded text.
        if let line = model.forwardedLine {
            value.append(line)
        }
        // KHANDAQ (28.11.2026): a file sent as a reply says whom and what it answers first, as a text reply does.
        if let quote = MessageReplyHelper.spokenQuote(model.replyMeta) {
            value.append(quote)
        }
        if let own = ownAttachmentSpokenText {
            value.append(own)
        }
        else if model.isVoiceMessage {
            value.append(String(localized: "air_voice_spoken"))
            value.append(voiceMessageView.spokenText)
        }
        else if showsPreview {
            value.append(model.fileName ?? "")
            if let length = videoBadge.text, !videoBadge.isHidden {
                value.append(length)
            }
        }
        // KHANDAQ (inbox #137, rule 31): a picture a new member got as a preview says so.
        if let previewOnly = model.previewOnlyNote {
            value.append(previewOnly)
        }
        let row = fileRow.isHidden ? "" : fileRow.spokenText
        if !row.isEmpty {
            value.append(row)
        }
        // KHANDAQ (tester 8263): an audio file: its name and size, then its length or how far it has played.
        if model.isAudioFile {
            value.append(voiceMessageView.spokenText)
        }
        if let caption = shownCaption {
            value.append(caption)
            // KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, Not sent): as the line under it says.
            if model.captionNotSent {
                value.append(String(localized: "air_delivery_failed"))
            }
        }
        if !reactionsView.isHidden {
            value.append(reactionsView.spokenText)
        }
        if !isIncoming, let spoken = entryStatus().spokenText {
            value.append(spoken)
        }
        summaryElement.accessibilityLabel = AirBubbleEntry.spokenLabel(model)
        summaryElement.accessibilityValue = value.filter { !$0.isEmpty }.joined(separator: SpokenJoin.current.parts)
        summaryElement.accessibilityTraits = state == .done && !model.isVoiceMessage ? UIAccessibilityTraitButton : UIAccessibilityTraitNone
    }
}

// Accessibility: the entry, the author's button while it opens the member (AirAuthorLabel), then the
// buttons of the voice note and of the transfer, then "edited" of the caption under them (AirEditedMark).
extension ChatGenericFileCell {
    override var isAccessibilityElement: Bool {
        get {
            return false
        }
        set {}
    }

    override var accessibilityElements: [Any]? {
        get {
            summaryElement.accessibilityFrameInContainerSpace = bounds
            // KHANDAQ (inbox #172): the entry offers what the row does (ChatMovableDateCell.whoReactedAction).
            summaryElement.accessibilityCustomActions = accessibilityCustomActions
            let author: [Any] = entry.authorLabel.opensMember ? [entry.authorLabel] : []
            let edited: [Any] = entry.editedMark.opens ? [entry.editedMark.element] : []
            return [summaryElement] + author + attachmentElements + edited
        }
        set {}
    }

    override func accessibilityActivate() -> Bool {
        guard state == .done, fileModel?.isVoiceMessage == false else {
            return false
        }
        openHandle?()
        return true
    }

    /// Where a tap on the entry acts, on the screen: the middle of the preview, or of the attachment. The
    /// entry is the whole row, so its own middle could fall beside the preview (at the large text sizes).
    /// A voice note keeps the middle of the row: its button is an element of its own.
    fileprivate var entryActivationPoint: CGPoint? {
        guard let window = window, voiceMessageView.isHidden else {
            return nil
        }
        let target: UIView = picture?.view ?? fileBody
        let frame = window.convert(target.convert(target.bounds, to: nil), to: window.screen.coordinateSpace)
        return CGPoint(x: frame.midX, y: frame.midY)
    }
}

/// KHANDAQ (inbox #59, #60): the tap of a file row takes no touch that lands on a control of the row (an action
/// of the transfer), so the control has its tap. A touch elsewhere on the row still opens the file, and a long
/// press on the message still opens its menu.
private final class ChatFileRowTapFilter: NSObject, UIGestureRecognizerDelegate {
    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        var view = touch.view
        while let current = view, current !== gestureRecognizer.view {
            if current is UIControl {
                return false
            }
            view = current.superview
        }
        return true
    }
}

/// The spoken entry of a file. On a double tap VoiceOver asks the focused element, this one, to act, not
/// the cell: unanswered, it tapped the middle of the row, which opened nothing where that middle fell
/// beside the preview (at the large text sizes). The entry now gives the cell's own answer.
private final class ChatFileEntryElement: UIAccessibilityElement {
    private weak var cell: ChatGenericFileCell?

    init(cell: ChatGenericFileCell) {
        self.cell = cell
        super.init(accessibilityContainer: cell)
    }

    override var accessibilityActivationPoint: CGPoint {
        get {
            return cell?.entryActivationPoint ?? super.accessibilityActivationPoint
        }
        set {
            super.accessibilityActivationPoint = newValue
        }
    }

    override func accessibilityActivate() -> Bool {
        return cell?.accessibilityActivate() ?? false
    }
}

extension ChatGenericFileCell: ChatPressedLinkFinding {
    /// KHANDAQ (MSG-17): the address of the link of the caption under `point`, in the cell's coordinates, as a text's
    /// (BubbleView.link(at:)); nil off a link and for a file without words.
    func link(at point: CGPoint) -> String? {
        return bubbleView.link(at: convert(point, to: bubbleView))
    }
}

// ChatEditable
extension ChatGenericFileCell {
    override func shouldShowMenu() -> Bool {
        return true
    }

    override func menuTargetRect() -> CGRect {
        return bubbleView.frame
    }

    override func willShowMenu() {
        super.willShowMenu()

        bubbleView.selectable = false
    }

    override func willHideMenu() {
        super.willHideMenu()

        bubbleView.selectable = true
    }
}
