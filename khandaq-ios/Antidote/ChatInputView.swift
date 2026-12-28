// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit
import UniformTypeIdentifiers

private struct Constants {
    static let TopBorderHeight = 0.5
    static let PlusCircleSize: CGFloat = 32.0
    static let Offset: CGFloat = 5.0
    static let CameraHorizontalOffset: CGFloat = 10.0
    static let CameraBottomOffset: CGFloat = -10.0
    static let TextViewMinHeight: CGFloat = 35.0
    static let MIN_MYHEIGHT: CGFloat = 45
    static let MAX_MYHEIGHT: CGFloat = 90
    static let MARGIN_MYHEIGHT: CGFloat = 5
}

/// KHANDAQ (redesign v2, C04): the plate of a voice note's Send in the recording bar, of the classic bar or of Air
/// (useAirStyle). A circle's Stop leaves it for the kit's icon button (applyRecordingKind), and a voice note gets it
/// back.
private struct RecordingSendPlate {
    let ground: UIColor
    let radius: CGFloat
    let tint: UIColor
    let side: CGFloat
}

protocol ChatInputViewDelegate: class {
    func chatInputViewCameraButtonPressed(_ view: ChatInputView, cameraView: UIView)
    func chatInputViewSendButtonPressed(_ view: ChatInputView)
    func chatInputViewTextDidChange(_ view: ChatInputView)
    func chatInputViewVoiceRecordDidStart(_ view: ChatInputView)
    func chatInputViewVoiceRecordDidEnd(_ view: ChatInputView, cancelled: Bool)
    func chatInputViewVoiceRecordDidPause(_ view: ChatInputView)
    func chatInputViewVoiceRecordDidResume(_ view: ChatInputView)
    /// KHANDAQ (task 26): the recording that runs was locked by a slide up.
    func chatInputViewRecordingDidLock(_ view: ChatInputView)
}

extension ChatInputViewDelegate {
    func chatInputViewVoiceRecordDidStart(_ view: ChatInputView) {}
    func chatInputViewVoiceRecordDidEnd(_ view: ChatInputView, cancelled: Bool) {}
    func chatInputViewVoiceRecordDidPause(_ view: ChatInputView) {}
    func chatInputViewVoiceRecordDidResume(_ view: ChatInputView) {}
    func chatInputViewRecordingDidLock(_ view: ChatInputView) {}
}

/// KHANDAQ (UX-1, MED-05): the numbers of the microphone's gesture, one gesture in a person's and in a group's
/// conversation on every client (design/DESIGN.md, "Recording"; Android's AirVoiceHold has the same). The long press
/// begins at 0.25 s: a press lifted sooner is a tap, which records hands-free, locked. Held and lifted, the recording
/// is sent, or dropped with a hint when it is shorter than 0.7 s. Slid 90 points toward the start edge, the left one
/// or, in a right-to-left interface, the right one, it is armed to cancel, and lifting the finger then drops it; slid
/// 80 points up, it is locked, the axis the finger went further along winning.
enum VoiceHoldGeometry {
    /// A press shorter than this is a tap; the hold begins here.
    static let tapDuration: TimeInterval = 0.25
    /// A held recording shorter than this is dropped, with the hint.
    static let shortest: TimeInterval = 0.7
    /// The slide toward the start edge that cancels, in points.
    static let cancelDistance: CGFloat = 90.0
    /// The slide up that locks, in points.
    static let lockDistance: CGFloat = 80.0

    /// What a slide does while the microphone is held.
    enum Step {
        /// Nothing: the finger holds where it went down, or near.
        case hold
        /// Toward the start edge: lifting the finger drops the recording.
        case cancel
        /// Up: the recording goes on hands-free.
        case lock
    }

    /// What a slide of `dx`, `dy` points from where the finger went down does, right and down positive.
    static func slide(dx: CGFloat, dy: CGFloat, isRightToLeft: Bool) -> Step {
        let up = -dy
        if up > lockDistance, up > abs(dx) {
            return .lock
        }
        return cancels(dx: dx, isRightToLeft: isRightToLeft) ? .cancel : .hold
    }

    /// Whether `dx` points went past the threshold toward the start edge.
    static func cancels(dx: CGFloat, isRightToLeft: Bool) -> Bool {
        let towardStart = isRightToLeft ? dx : -dx
        return towardStart > cancelDistance
    }
}

/// KHANDAQ (0.2.60): the field of a message takes a photo pasted into it (users pasted photos, as in other
/// messengers, and nothing happened): it goes through onPasteImages, to the preview a photo from the library goes
/// through. Text pastes as before, and so does a copy that holds text besides a picture. The pasteboard is read
/// through the three blocks, which the tests replace. KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): an SVG is a
/// file, never words: a photo copied with one pastes as the photo (holdsWords).
final class ChatInputTextView: UITextView {
    var onPasteImages: (([UIImage]) -> Void)?
    var pasteboardHasImages: () -> Bool = { AppPasteboard.current.hasImages }
    var pasteboardHasStrings: () -> Bool = { ChatInputTextView.holdsWords(AppPasteboard.current) }
    var pasteboardImages: () -> [UIImage] = { AppPasteboard.current.images ?? [] }

    override func canPerformAction(_ action: Selector, withSender sender: Any?) -> Bool {
        if action == #selector(paste(_:)), onPasteImages != nil, pasteboardHasImages() {
            return true
        }
        return super.canPerformAction(action, withSender: sender)
    }

    /// Whether a paste now takes the pictures copied as photos: pictures alone, in a chat that sends photos.
    var pastesPhotos: Bool {
        return onPasteImages != nil && pasteboardHasImages() && !pasteboardHasStrings()
    }

    /// Whether the copy holds words, told as hasStrings tells, by the types of its items and without reading them. A
    /// copy whose types of text are all an SVG's holds none; when no type is text, the pasteboard's own answer stands.
    static func holdsWords(_ pasteboard: UIPasteboard) -> Bool {
        guard pasteboard.hasStrings else { return false }
        let text = (pasteboard.types(forItemSet: nil) ?? []).joined().compactMap { UTType($0) }
            .filter { $0.conforms(to: .text) }
        return text.isEmpty || text.contains { !$0.conforms(to: .svg) }
    }

    override func paste(_ sender: Any?) {
        if pastesPhotos, let onPasteImages = onPasteImages {
            let images = pasteboardImages()
            if !images.isEmpty {
                onPasteImages(images)
                return
            }
        }
        super.paste(sender)
    }
}

class ChatInputView: UIView {
    weak var delegate: ChatInputViewDelegate?

    /// KHANDAQ (accessibility I-09, 23.12.2026; docs/SPOKEN.md section 4): where the field takes a screen reader's
    /// focus as a recording comes, locks and goes; the tests listen here, as for EnterPinController.post.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }
    /// Whether a screen reader's focus stands on `view`; the tests say where it stands.
    static var isFocused: (UIView) -> Bool = { view in
        return view.accessibilityElementIsFocused()
    }
    /// KHANDAQ (APP-13 i22): the element VoiceOver's focus stands on, a view or an element a view holds, nil for none;
    /// the tests say where it stands.
    static var focusedElement: () -> Any? = {
        return UIAccessibilityFocusedElement(UIAccessibilityNotificationVoiceOverIdentifier)
    }

    /// KHANDAQ (0.2.60): photos pasted into the field (ChatInputTextView). Nil where a chat sends no photos: the
    /// field then pastes text alone.
    var onPasteImages: (([UIImage]) -> Void)? {
        get {
            return (textView as? ChatInputTextView)?.onPasteImages
        }
        set {
            (textView as? ChatInputTextView)?.onPasteImages = newValue
        }
    }

    /// KHANDAQ (task 27, docs/DESIGN-emoji.md): the field never holds a removed emoji (EmojiRules.typed): a draft, an
    /// edit or a shared text comes in without them.
    var text: String {
        get {
            return textView.text
        }
        set {
            textView.text = EmojiRules.typed(newValue)
            updateViews()
            if isAirStyle {
                updateTextviewHeight(textView)
            }
            onTextChanged?(newValue)
        }
    }

    var maxHeight: CGFloat {
        didSet {
            updateViews()
        }
    }

    var cameraButtonEnabled: Bool = true{
        didSet {
            updateViews()
        }
    }

    var voiceButtonEnabled: Bool = false {
        didSet {
            updateViews()
        }
    }

    /// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1): circles can be recorded here, to a person or into a group. The
    /// button at the end of the field is then two-way: a short tap switches it between the microphone and the camera,
    /// and it records what it shows with the voice note's gesture. Where they cannot (Saved Messages) the tap records a
    /// voice note hands-free, as before.
    var videoMessagesEnabled = false {
        didSet {
            if videoMessagesEnabled != oldValue {
                updateVoiceButtonKind()
            }
        }
    }

    /// What the button records now: a circle, or a voice note.
    var recordsVideo: Bool {
        return videoMessagesEnabled && VideoMessageButtonChoice.recordsVideo
    }

    /// Whether the recording that runs is a circle.
    private(set) var recordingIsVideo = false
    /// Whether the recording that ended last was locked (ended by Stop or Send, or the minute) rather than held.
    private(set) var lastRecordingWasLocked = false

    /// Whether the recording that runs is locked, its hands free.
    var isRecordingLocked: Bool {
        return isVoiceRecording && recordingLocked
    }

    /// Whether a recording runs.
    var isRecording: Bool {
        return isVoiceRecording
    }

    /// KHANDAQ (APP-13 i22): Stop of a circle's bar, which takes a focus the conversation under the circle's overlay
    /// held as the circle locks (VideoMessageSession.hideUnder).
    var stopOfTheBar: UIView? {
        return recordingSendButton
    }

    /// KHANDAQ (APP-13 i23, docs/SPOKEN.md section 5): VoiceOver's escape while the overlay of a circle stands, on
    /// Stop, Cancel or the time of the bar: the way back (VideoMessageSession.goBack), as TalkBack's Back leaves the
    /// conversation on Android; nil while none stands.
    var escapeOfTheOverlay: (() -> Bool)?

    override func accessibilityPerformEscape() -> Bool {
        if let escape = escapeOfTheOverlay, escape() {
            return true
        }
        return super.accessibilityPerformEscape()
    }

    /// KHANDAQ (task 26): the minute of a circle came: the recording ends as a lifted finger or Stop ends it.
    func endRecordingAtTheMinute() {
        finishVoiceRecording(cancelled: false)
    }

    // KHANDAQ (#113): hide the "+" attach button entirely for chats that can't attach (NGC group-peer
    // private messages are text-only). Default false → identical layout for normal chats.
    var attachmentButtonHidden: Bool = false {
        didSet {
            // The Air composer lays its text out again itself (layoutAirText), without that constraint.
            guard attachmentButtonHidden != oldValue, !editsMessage, isAirStyle || textViewLeadingConstraint != nil else {
                return
            }
            applyAttachmentButtonHidden()
        }
    }
    fileprivate var textViewLeadingConstraint: Constraint?

    /// KHANDAQ (28.11.2026): a message of yours is edited in the field (ChatMessageEditor): nothing is attached,
    /// recorded or pasted as a photo meanwhile, and the send button saves the edit.
    var editsMessage = false {
        didSet {
            guard editsMessage != oldValue else {
                return
            }
            applyEditsMessage()
        }
    }
    /// KHANDAQ (task 24): the edit is of a caption, which may be saved empty: the caption then goes (ChatMessageEditor).
    /// The send button stays while the field is empty.
    var savesEmpty = false {
        didSet {
            guard savesEmpty != oldValue else {
                return
            }
            updateViews()
        }
    }
    /// The photos a paste takes outside an edit (onPasteImages), kept while the field holds one.
    private var pasteImagesOutsideEdit: (([UIImage]) -> Void)?
    /// The paperclip is hidden: the chat attaches nothing, or a message is edited.
    fileprivate var hidesAttachment: Bool {
        return attachmentButtonHidden || editsMessage
    }

    fileprivate var topBorder: UIView!
    fileprivate var emojiButton: UIButton!
    fileprivate var cameraButton: UIButton!
    fileprivate var voiceButton: ChatVoiceButton!
    fileprivate var textView: UITextView!
    fileprivate var sendButton: UIButton!
    fileprivate var recordingBar: UIView!
    fileprivate var recordingDot: UIView!
    fileprivate var recordingTimerLabel: UILabel!
    // KHANDAQ (redesign v2, C04): the kit's icon buttons while a circle records (applyRecordingKind); a voice note's
    // Cancel and Send as before. Their sides change with them.
    fileprivate var recordingCancelButton: VideoMessageIconButton!
    fileprivate var recordingSendButton: VideoMessageIconButton!
    fileprivate var recordingCancelSide: Constraint?
    fileprivate var recordingSendSide: Constraint?
    fileprivate var recordingSendPlate: RecordingSendPlate!
    // KHANDAQ (tester 8249): a hands-free recording can be paused and resumed, as in Telegram.
    fileprivate var recordingPauseButton: UIButton!
    fileprivate var recordingPaused = false
    fileprivate var theme: Theme!
    fileprivate var recordingTimer: Timer?
    fileprivate var recordingClock = VoiceRecordingClock()
    fileprivate var isVoiceRecording = false
    fileprivate var recordingEndedByControl = false
    // KHANDAQ (#35): Telegram-style slide-to-cancel. While holding the mic, drag toward the start edge past
    // the threshold to arm cancellation; releasing then discards instead of sending (VoiceHoldGeometry).
    fileprivate var slideHintLabel: UILabel!
    fileprivate var recordingTouchStartX: CGFloat = 0
    fileprivate var recordingWillCancel = false
    // KHANDAQ (#G7): a hold released sooner than VoiceHoldGeometry.shortest is dropped with a hint, not sent
    // as a 0.x s clip. Nil for a recording begun hands-free.
    fileprivate var recordingStartTime: Date?
    /// The time a hold is measured by; a test sets its own.
    var holdClock: () -> Date = { Date() }
    // KHANDAQ (#G7-lock): Telegram-style slide-UP-to-lock. While holding the mic, drag up past the
    // threshold to lock hands-free — the finger can lift and recording continues; the bar's send/cancel
    // buttons then finish it. Coexists with the slide that cancels: the dominant axis wins.
    fileprivate var recordingTouchStartY: CGFloat = 0
    fileprivate var recordingLocked = false
    /// KHANDAQ (redesign v2, C04; the owner, 16.12.2026): the live wave of a voice recording in the composer's bar,
    /// between the timer and the controls; nil until useAirStyle().
    fileprivate var recordingWave: VoiceRecordingWaveView?
    /// KHANDAQ (redesign v2, C04, as Android's 556a2757e): the row over the composer while a voice note is held,
    /// Cancel at the start edge and Lock at the end; nil until useAirStyle().
    fileprivate var recordingHints: AirRecordingHints?
    /// The top of the composer's row of targets, which the field's words fill (the drawn field stands 4 inside it): 2
    /// under the composer's top, and under the row of a held voice note while it shows.
    fileprivate var airRowTop: Constraint?
    /// The start of the field: after the paperclip, or at the start of the row while there is nothing to attach.
    fileprivate var airBoxLeading: Constraint?
    /// The recorder's level on the timer's tick (GroupVoiceMessageRecorder.currentLevel), given by the screen's input
    /// manager; nil, or a nil level, adds nothing to the wave.
    var recordingLevel: (() -> Float?)?
    fileprivate var myHeight: Constraint!
    fileprivate var didconstraint = 0
    fileprivate var isEmojiActive = false

    // KHANDAQ (redesign stage 2): the composer of design/system/index.html for the conversation with one
    // person: one framed field with the paperclip, the text that grows to five lines and the send button
    // of the same height, then the line about what happens to the message. Opt-in through useAirStyle();
    // the group screens keep the old bar.
    private(set) var isAirStyle = false
    /// The line under the field; nil until useAirStyle().
    private(set) var hintView: AirComposeHintView?
    /// KHANDAQ (26.11.2026): the caret moved without the text changing (the members of a group that "@" offers
    /// close once it leaves the word).
    var onSelectionChanged: (() -> Void)?

    /// Where the caret is, in UTF-16 as the text counts; its length is that of the selection.
    var selectedRange: NSRange {
        return textView.selectedRange
    }

    /// Whether the field has the keyboard.
    var isEditingText: Bool {
        return textView.isFirstResponder
    }

    /// Puts `replacement` in place of `range` of the text, the caret after it, as typing it would.
    func replaceText(in range: NSRange, with replacement: String) {
        let current = textView.text as NSString
        guard range.location != NSNotFound, NSMaxRange(range) <= current.length else {
            return
        }
        textView.text = current.replacingCharacters(in: range, with: replacement)
        textView.selectedRange = NSRange(location: range.location + (replacement as NSString).length, length: 0)
        textViewDidChange(textView)
    }
    /// Called after every change of the text, typed or set.
    var onTextChanged: ((String) -> Void)?
    /// True while nothing can be sent from here now (the person is away): the send button stays
    /// disabled, and the line under the field says why. A long text never blocks it: it goes in parts.
    var sendBlocked = false {
        didSet {
            if sendBlocked != oldValue {
                updateViews()
            }
        }
    }
    /// False while nothing may be written here (an observer in the private messages of a group): the
    /// field takes neither text nor focus and goes quiet, and nothing can be sent or attached. The line
    /// under it says why. The composer of the redesign only.
    var fieldEnabled = true {
        didSet {
            if fieldEnabled != oldValue {
                applyFieldEnabled()
            }
        }
    }
    fileprivate var airBox: UIView?
    fileprivate var airAttachButton: AirIconButton?
    /// KHANDAQ (redesign v2, C04, the kit's emoji button; on Android insert_emoji): inside the field at its end, the
    /// smile opens the emoji panel (EmojiKeyboardView), the keyboard while the panel is open brings the system's back.
    fileprivate var airEmojiButton: AirIconButton?
    /// The hold on the microphone that records a voice message.
    fileprivate weak var voiceHold: UILongPressGestureRecognizer?
    fileprivate let voiceHoldWithLargeContent = AirHoldWithLargeContent()
    fileprivate var airPlaceholder: UILabel?
    /// KHANDAQ (task 42): the round plate of the action colour under the arrow of a locked voice note's Send, 36 across
    /// inside its 44 point target, hidden under a circle's Stop; nil until useAirStyle().
    fileprivate var airRecordingSendPlate: AirSendPlateView?
    fileprivate var airTextHeight: Constraint?
    fileprivate var airMeasuredWidth: CGFloat = 0
    fileprivate var airMeasuredLine: CGFloat = 0
    fileprivate lazy var emojiKeyboard: EmojiKeyboardView = {
        let keyboard = EmojiKeyboardView(theme: theme)
        keyboard.onPick = { [weak self] emoji in
            guard let self = self else { return }
            self.textView.insertText(emoji)
            self.textViewDidChange(self.textView)
        }
        keyboard.onBackspace = { [weak self] in
            guard let self = self else { return }
            self.textView.deleteBackward()
            self.textViewDidChange(self.textView)
        }
        return keyboard
    }()

    init(theme: Theme) {
        self.maxHeight = 0.0
        self.theme = theme

        super.init(frame: CGRect.zero)

        backgroundColor = theme.colorForType(.ChatInputBackground)

        createViews(theme)
        installConstraints()
        updateViews()

        NotificationCenter.default.addObserver(self, selector: #selector(applicationDidEnterBackground),
                                               name: .UIApplicationDidEnterBackground, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(callScreenWillShow),
                                               name: CallScreen.willShow, object: nil)
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    // KHANDAQ (leak): this view had no deinit — a mid-recording teardown left the 0.2s repeating
    // recordingTimer firing forever on the run loop. Invalidate it on dealloc (block already [weak self]).
    deinit {
        recordingTimer?.invalidate()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        // The field's height depends on its width, known only after layout, and on its font, which the system's text
        // size changes after the composer hears of it.
        let fontLine = textView.font?.lineHeight ?? 0
        if isAirStyle, abs(textView.bounds.width - airMeasuredWidth) > 0.5 || fontLine != airMeasuredLine {
            airMeasuredWidth = textView.bounds.width
            airMeasuredLine = fontLine
            updateTextviewHeight(textView)
        }
        if let box = airBox {
            let corner = ChatInputView.airFieldCorner(height: box.bounds.height)
            if box.layer.cornerRadius != corner.radius {
                box.layer.cornerRadius = corner.radius
            }
            if box.layer.cornerCurve != corner.curve {
                box.layer.cornerCurve = corner.curve
            }
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if isAirStyle {
            applyAirFocus(textView.isFirstResponder)
            if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
                updateAirGlyphs()
                updateTextviewHeight(textView)
            }
        }
    }

    override func becomeFirstResponder() -> Bool {
        return textView.becomeFirstResponder()
    }

    override func resignFirstResponder() -> Bool {
        let result = textView.resignFirstResponder()
        if isEmojiActive {
            isEmojiActive = false
            textView.inputView = nil
            updateEmojiButtonIcon()
        }
        return result
    }
}

// MARK: Actions
extension ChatInputView {
    @objc func cameraButtonPressed() {
        // Anchor the attachment menu to the visible "+" (emojiButton), not the hidden paperclip.
        delegate?.chatInputViewCameraButtonPressed(self, cameraView: emojiButton)
    }

    @objc func emojiButtonPressed() {
        if isEmojiActive {
            showSystemKeyboard()
        }
        else {
            isEmojiActive = true
            textView.inputView = emojiKeyboard
            textView.reloadInputViews()
            _ = textView.becomeFirstResponder()
            updateEmojiButtonIcon()
        }
    }

    func showSystemKeyboard() {
        isEmojiActive = false
        textView.inputView = nil
        textView.reloadInputViews()
        _ = textView.becomeFirstResponder()
        updateEmojiButtonIcon()
    }

    func updateEmojiButtonIcon() {
        // KHANDAQ design (Figma): the old bar's "+" opens attachments and has no emoji glyph to swap. The Air field's
        // emoji button shows the keyboard while the panel is open, the smile otherwise (redesign v2, C04).
        guard let emoji = airEmojiButton else {
            return
        }
        emoji.setIcon(isEmojiActive ? "keyboard" : "smile")
        if isEmojiActive {
            emoji.accessibilityTraits |= UIAccessibilityTraitSelected
        }
        else {
            emoji.accessibilityTraits &= ~UIAccessibilityTraitSelected
        }
    }

    @objc fileprivate func airEmojiPressed() {
        emojiButtonPressed()
    }

    @objc func sendButtonPressed() {
        delegate?.chatInputViewSendButtonPressed(self)
        updateTextviewHeight(textView)
    }

    /// KHANDAQ (UX-1, MED-05): a tap on the microphone, shorter than the hold, records hands-free, as a slide up
    /// does: the bar's Send, Pause and Cancel finish it. It used to say only that the button is to be held.
    /// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1): where circles can be recorded, the tap switches the button
    /// between the microphone and the camera, with a light tick. KHANDAQ (accessibility I-01, 23.12.2026): this is a
    /// touch, a finger's or one a tool makes; an activation through accessibility, no touch, records
    /// (recordByActivation).
    @objc func voiceButtonTapped() {
        guard videoMessagesEnabled else {
            beginLockedRecording()
            return
        }
        switchRecordingKind()
    }

    /// KHANDAQ (accessibility I-01, 23.12.2026; docs/VIDEO-MESSAGES.md section 1): an activation of the button through
    /// accessibility, no touch (accessibilityActivate: VoiceOver's double tap, and the assistive technologies that
    /// activate a control through it), records at once, locked, what the button shows, as a click that is no touch
    /// does on Android and Enter, Space and a screen reader do on the desktop; an action of the button records the
    /// kind it names (`video`). Before, only VoiceOver's double tap recorded: another activation switched the button
    /// and recorded nothing without a hold. A button that is hidden or takes nothing records nothing: false.
    fileprivate func recordByActivation(video: Bool? = nil) -> Bool {
        guard voiceButton.isEnabled, !voiceButton.isHidden else {
            return false
        }
        beginLockedRecording(video: video)
        return true
    }

    /// The button records the other kind now, and keeps it on this device.
    func switchRecordingKind() {
        guard videoMessagesEnabled, !isVoiceRecording else {
            return
        }
        VideoMessageButtonChoice.recordsVideo = !VideoMessageButtonChoice.recordsVideo
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        updateVoiceButtonKind()
    }

    @objc fileprivate func switchRecordingKindAction() -> Bool {
        switchRecordingKind()
        return true
    }

    /// The glyph, the label and the screen reader's action of the button for what it records.
    func updateVoiceButtonKind() {
        if isAirStyle {
            updateAirGlyphs()
        }
        else {
            voiceButton.setImage(UIImage(systemName: recordsVideo ? "video.fill" : "mic.fill"), for: .normal)
        }
        guard videoMessagesEnabled else {
            voiceButton.accessibilityCustomActions = nil
            if isAirStyle {
                voiceButton.accessibilityLabel = voiceButtonLabel
            }
            return
        }
        voiceButton.accessibilityLabel = voiceButtonLabel
        let switchName = String(localized: recordsVideo ? "video_message_switch_to_voice" : "video_message_switch_to_video")
        // KHANDAQ (accessibility I-01, 23.12.2026): each kind is recorded at once, locked, by an action of its own,
        // whatever the button shows, for the assistive technologies that offer a control's actions (VoiceOver's
        // Actions rotor among them); the last switches the button.
        voiceButton.accessibilityCustomActions = [
            UIAccessibilityCustomAction(name: String(localized: "voice_message_record")) { [weak self] _ in
                return self?.recordByActivation(video: false) ?? false
            },
            UIAccessibilityCustomAction(name: String(localized: "video_message_record")) { [weak self] _ in
                return self?.recordByActivation(video: true) ?? false
            },
            UIAccessibilityCustomAction(name: switchName, target: self, selector: #selector(ChatInputView.switchRecordingKindAction)),
        ]
        if voiceButton.showsLargeContentViewer {
            voiceButton.largeContentTitle = voiceButton.accessibilityLabel
            voiceButton.largeContentImage = AirIcon.image(voiceGlyph)
        }
    }

    /// The glyph of the button: the camera or the microphone.
    fileprivate var voiceGlyph: String {
        return recordsVideo ? "video" : "mic"
    }

    /// What the button records, as a screen reader says it; "Voice message" where circles cannot go, as before.
    fileprivate var voiceButtonLabel: String {
        guard videoMessagesEnabled else {
            return String(localized: "air_compose_voice")
        }
        return String(localized: recordsVideo ? "video_message_record" : "voice_message_record")
    }

    /// The bar of a circle: no Pause (v1 has none), Stop in place of Send, the trash for Cancel, "Slide to cancel".
    /// KHANDAQ (redesign v2, C04; Android b0be0b1a4): a circle's Cancel and Stop are the kit's icon buttons, 44 square,
    /// their glyphs in ink-2 on nothing (Stop the line square of Android's circle_ic_stop; it was a filled square on
    /// the plate of Send); a voice note's Cancel and Send keep their words and their plate (the composer of the
    /// redesign: the round plate of 36 inside the target since task 42, airRecordingSendPlate).
    fileprivate func applyRecordingKind() {
        if recordingIsVideo {
            airRecordingSendPlate?.isHidden = true
            recordingSendButton.iconLook = true
            recordingSendButton.setImage(VideoMessageIconButton.stopGlyph(), for: .normal)
            recordingSendButton.accessibilityLabel = String(localized: "video_message_stop")
            recordingSendSide?.update(offset: KQSize.targetIos)
            recordingCancelButton.setTitle(nil, for: .normal)
            recordingCancelButton.setImage(AirIcon.image("trash", side: KQSize.icon), for: .normal)
            recordingCancelButton.iconLook = true
            recordingCancelButton.accessibilityLabel = String(localized: "voice_recording_cancel")
            recordingCancelSide?.activate()
            recordingPauseButton.isHidden = true
        }
        else {
            recordingSendButton.iconLook = false
            airRecordingSendPlate?.isHidden = false
            recordingSendButton.backgroundColor = recordingSendPlate.ground
            recordingSendButton.layer.cornerRadius = recordingSendPlate.radius
            recordingSendButton.tintColor = recordingSendPlate.tint
            recordingSendButton.alpha = 1
            recordingSendButton.setImage(isAirStyle ? AirIcon.image("arrow-up", side: KQSize.iconComposer)
                                                    : UIImage(systemName: "arrow.up"), for: .normal)
            recordingSendButton.accessibilityLabel = String(localized: "voice_recording_send")
            recordingSendSide?.update(offset: recordingSendPlate.side)
            recordingCancelButton.iconLook = false
            recordingCancelButton.backgroundColor = nil
            recordingCancelButton.alpha = 1
            recordingCancelSide?.deactivate()
            recordingCancelButton.setImage(nil, for: .normal)
            recordingCancelButton.setTitle(String(localized: "voice_recording_cancel"), for: .normal)
            recordingCancelButton.accessibilityLabel = nil
        }
    }

    @objc func voiceLongPress(_ gesture: UILongPressGestureRecognizer) {
        switch gesture.state {
            case .began:
                guard !isVoiceRecording else { return }
                isVoiceRecording = true
                recordingIsVideo = recordsVideo
                recordingEndedByControl = false
                recordingWillCancel = false
                recordingLocked = false
                recordingStartTime = holdClock()
                recordingTouchStartX = gesture.location(in: self).x
                recordingTouchStartY = gesture.location(in: self).y
                showRecordingBar(showControls: false)
                delegate?.chatInputViewVoiceRecordDidStart(self)
            case .changed:
                guard isVoiceRecording, !recordingEndedByControl, !recordingLocked else { return }
                let dx = gesture.location(in: self).x - recordingTouchStartX
                let dy = gesture.location(in: self).y - recordingTouchStartY
                // KHANDAQ (UX-1, MED-05): up locks hands-free; toward the start edge arms the cancel, to the right in
                // a right-to-left interface, where the microphone stands at the left edge. It was to the left in
                // every language.
                let step = VoiceHoldGeometry.slide(dx: dx, dy: dy,
                                                   isRightToLeft: effectiveUserInterfaceLayoutDirection == .rightToLeft)
                if step == .lock {
                    lockRecording()
                    return
                }
                let willCancel = step == .cancel
                if willCancel != recordingWillCancel {
                    recordingWillCancel = willCancel
                    updateSlideToCancelHint()
                }
            case .ended:
                // KHANDAQ (#G7-lock): once locked, lifting the finger must NOT end the recording — the
                // bar's send/cancel buttons finish it (hands-free).
                guard isVoiceRecording, !recordingEndedByControl, !recordingLocked else { return }
                finishVoiceRecording(cancelled: recordingWillCancel)
            case .cancelled, .failed:
                guard isVoiceRecording, !recordingEndedByControl, !recordingLocked else { return }
                finishVoiceRecording(cancelled: true)
            default:
                break
        }
    }

    /// KHANDAQ (#35): reflect the armed/disarmed slide-to-cancel state — red "release to cancel" plus a
    /// dimmed timer once armed, the neutral "slide to cancel" hint otherwise.
    func updateSlideToCancelHint() {
        if recordingWillCancel {
            slideHintLabel.text = String(localized: "voice_recording_release_to_cancel")
            // KHANDAQ (redesign v2, C04): the danger of the design system, not a red of its own.
            slideHintLabel.textColor = KQColor.danger
            recordingTimerLabel.alpha = 0.4
            recordingHints?.showsRelease(true)
        }
        else {
            // KHANDAQ (#G7-lock): advertise both gestures — slide left to cancel, up to lock hands-free.
            // KHANDAQ (task 26): a circle says the words of the contract.
            slideHintLabel.text = String(localized: recordingIsVideo ? "video_message_slide_to_cancel" : "voice_recording_slide_hint")
            slideHintLabel.textColor = theme.colorForType(.ChatInformationText)
            recordingTimerLabel.alpha = 1.0
            recordingHints?.showsRelease(false)
        }
    }

    /// KHANDAQ (#G7-lock): switch the in-progress hold recording to hands-free — reveal the send/cancel
    /// buttons and drop the slide hint WITHOUT restarting the timer/recorder (unlike showRecordingBar).
    func lockRecording() {
        guard isVoiceRecording, !recordingLocked else { return }
        // KHANDAQ (accessibility I-09, 23.12.2026): the row over a held voice note goes; a screen reader's focus on its
        // Lock goes to Pause, which takes Lock's place as Android's does, and one on its Cancel to the bar's Cancel.
        // KHANDAQ (APP-13 i18): a circle has no Pause: its Lock gives the focus to Stop, as Android's.
        let focusFromLock = recordingHints.map { ChatInputView.isFocused($0.lockButton) } ?? false
        let focusFromCancel = recordingHints.map { ChatInputView.isFocused($0.cancelButton) } ?? false
        // KHANDAQ (APP-13 i21): the time of a held circle took the camera button's focus as the hold began
        // (showRecordingBar); Stop takes it as the circle locks, as Android's Stop takes the camera button's.
        let focusFromTime = recordingIsVideo && ChatInputView.isFocused(recordingTimerLabel)
        recordingLocked = true
        recordingWillCancel = false
        slideHintLabel.isHidden = true
        showAirRecordingParts(held: false)
        recordingCancelButton.isHidden = false
        recordingSendButton.isHidden = false
        // KHANDAQ (task 26): a circle has no pause in v1.
        recordingPauseButton.isHidden = recordingIsVideo
        recordingTimerLabel.alpha = 1.0
        updateRecordingWords()
        if focusFromLock {
            let lockGoesTo: UIView? = recordingIsVideo ? recordingSendButton : recordingPauseButton
            ChatInputView.post(UIAccessibilityLayoutChangedNotification, lockGoesTo)
        }
        else if focusFromCancel {
            ChatInputView.post(UIAccessibilityLayoutChangedNotification, recordingCancelButton)
        }
        else if focusFromTime {
            focusStop()
        }
        delegate?.chatInputViewRecordingDidLock(self)
        // Haptic confirm the lock engaged (matches Telegram).
        if #available(iOS 10.0, *) {
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        }
    }

    @objc func recordingCancelTapped() {
        guard isVoiceRecording else { return }
        recordingEndedByControl = true
        finishVoiceRecording(cancelled: true)
    }

    @objc func recordingSendTapped() {
        guard isVoiceRecording else { return }
        recordingEndedByControl = true
        finishVoiceRecording(cancelled: false)
    }

    /// KHANDAQ (tester 8249): pause a hands-free recording and go on with it later, into the same note.
    /// The timer stops while paused; Send and Cancel work in both states.
    @objc func recordingPauseTapped() {
        guard isVoiceRecording, !recordingEndedByControl, recordingPauseButton.isHidden == false else { return }
        // KHANDAQ (task 10, power P9): a recording paused at its cap goes no further; Send and Cancel still work.
        if recordingPaused, recordingClock.reachedHandsFreeCap(at: Date()) {
            return
        }
        recordingPaused = !recordingPaused
        if recordingPaused {
            recordingClock.pause(at: Date())
            delegate?.chatInputViewVoiceRecordDidPause(self)
        }
        else {
            recordingClock.resume(at: Date())
            delegate?.chatInputViewVoiceRecordDidResume(self)
        }
        updateRecordingPauseButton()
        updateRecordingTimerLabel()
    }

    /// KHANDAQ (tester 8249): the timer of a recording runs in the common modes. A timer scheduled the
    /// default way fires only in the default mode, and while a finger drags or holds the chat the main
    /// loop runs in the tracking mode: the shown time stood still while the recording went on.
    static func scheduleRecordingTimer(interval: TimeInterval, block: @escaping (Timer) -> Void) -> Timer {
        let timer = Timer(timeInterval: interval, repeats: true, block: block)
        RunLoop.main.add(timer, forMode: .commonModes)
        return timer
    }

    /// Pause while recording, the microphone while paused (it resumes); the dot dims while nothing is
    /// being recorded.
    fileprivate func updateRecordingPauseButton() {
        let symbol = recordingPaused ? "mic.fill" : "pause.fill"
        if #available(iOS 13.0, *) {
            let config = UIImage.SymbolConfiguration(pointSize: 20.0, weight: .regular)
            recordingPauseButton.setImage(UIImage(systemName: symbol, withConfiguration: config), for: .normal)
        }
        else {
            recordingPauseButton.setTitle(recordingPaused ? "●" : "❚❚", for: .normal)
        }
        recordingPauseButton.accessibilityLabel = String(localized: recordingPaused ? "voice_recording_resume" : "voice_recording_pause")
        recordingDot?.alpha = recordingPaused ? 0.3 : 1.0
    }

    /// KHANDAQ (task 10, power P9): a recording a finger holds ends as the app goes to the background, as a hold the
    /// system cancels does. A hands-free one goes on in the background, up to its cap.
    @objc fileprivate func applicationDidEnterBackground() {
        guard isVoiceRecording, !recordingEndedByControl, recordingPauseButton.isHidden else { return }
        finishVoiceRecording(cancelled: true)
    }

    /// KHANDAQ (APP-13 i25, docs/SPOKEN.md section 5): as a call's screen comes over the app, a live recording, a
    /// circle's or a voice note's, held or hands-free, is dropped with nothing said and nothing sent: the finger lifted
    /// to answer finds no recording, and the call takes the microphone and the camera.
    @objc fileprivate func callScreenWillShow() {
        abortActiveRecordingIfNeeded()
    }

    /// KHANDAQ (#G7-lock, review): abort an in-progress recording when the chat is torn down. Slide-up
    /// lock lets a recording survive a finger-lift, so leaving the chat (Back, push profile, etc.) would
    /// otherwise orphan the AVAudioSession + temp file with no way to stop it. Controllers call this
    /// from viewDidDisappear, once the chat is gone (APP-13 i24: a swipe back given up keeps the recording). Safe no-op
    /// when nothing is recording.
    func abortActiveRecordingIfNeeded() {
        guard isVoiceRecording else { return }
        recordingEndedByControl = true
        finishVoiceRecording(cancelled: true)
    }

    /// KHANDAQ (APP-13 i18, docs/SPOKEN.md section 5): a screen reader's focus in the overlay of a circle comes back to
    /// the camera button as the overlay goes (VideoMessageSession.takeDown), as Android's does.
    func focusTheRecordButton() {
        guard !voiceButton.isHidden else {
            return
        }
        ChatInputView.post(UIAccessibilityLayoutChangedNotification, voiceButton)
    }

    /// KHANDAQ (APP-13 i21, docs/SPOKEN.md section 5): Stop of a circle takes the camera button's focus as the circle
    /// locks, as Android's does: at once as VoiceOver's double tap or the button's action begins it locked
    /// (showRecordingBar), and from the time of the bar, which took it from the camera button as the hold began, as a
    /// held one locks (lockRecording).
    fileprivate func focusStop() {
        ChatInputView.post(UIAccessibilityLayoutChangedNotification, recordingSendButton)
    }

    /// KHANDAQ (APP-13 i21, docs/SPOKEN.md section 5): a screen reader's focus on the camera button, where the bar and
    /// the live circle gave it back as a locked circle ended, at Stop or at the minute, goes to `view`, Send of the
    /// circle's preview, as the preview comes (VideoMessageSession.showPreview), as Android's Stop hands its focus to
    /// Send; a focus elsewhere stays.
    func giveTheRecordButtonsFocus(to view: UIView) {
        guard ChatInputView.isFocused(voiceButton) else {
            return
        }
        ChatInputView.post(UIAccessibilityLayoutChangedNotification, view)
    }

    /// KHANDAQ design (Figma): start a voice recording from the "+" attachment menu (tap to start;
    /// the recording bar's send/cancel controls finish it — no hold required).
    func beginVoiceRecordingFromMenu() {
        beginLockedRecording(video: false)
    }

    /// A recording hands-free: the bar's Send, Pause and Cancel finish it, and no hold measures it. `video` names the kind
    /// (the menu's Audio a voice note); nil records what the button shows.
    func beginLockedRecording(video: Bool? = nil) {
        guard !isVoiceRecording else { return }
        isVoiceRecording = true
        recordingIsVideo = video ?? recordsVideo
        recordingEndedByControl = false
        recordingWillCancel = false
        recordingLocked = true
        recordingStartTime = nil
        showRecordingBar(showControls: true)
        delegate?.chatInputViewVoiceRecordDidStart(self)
    }
}

extension ChatInputView: UITextViewDelegate {
    func textViewDidChange(_ textView: UITextView) {
        // KHANDAQ (SYS-01): typing gives the line under the field back to the conversation, as on Android.
        hintView?.endNotice()
        ChatInputView.keepTypedEmoji(in: textView)
        updateViews()
        updateTextviewHeight(textView)
        delegate?.chatInputViewTextDidChange(self)
        onTextChanged?(textView.text)
    }

    func textViewDidBeginEditing(_ textView: UITextView) {
        applyAirFocus(true)
        onSelectionChanged?()
    }

    func textViewDidChangeSelection(_ textView: UITextView) {
        onSelectionChanged?()
    }

    func textViewDidEndEditing(_ textView: UITextView) {
        applyAirFocus(false)
        onSelectionChanged?()
    }

    override func didMoveToWindow() {
        updateTextviewHeight(textView)
    }

    /// KHANDAQ (task 27, docs/DESIGN-emoji.md): a removed emoji typed with the system keyboard (which no app can filter)
    /// or pasted does not stay in the field: the text becomes EmojiRules.typed of it, the caret where it was. Not while
    /// an input method composes (marked text), which a change of the text would break.
    static func keepTypedEmoji(in textView: UITextView) {
        guard textView.markedTextRange == nil, let text = textView.text else {
            return
        }
        let kept = EmojiRules.typed(text)
        guard kept != text else {
            return
        }
        let whole = text as NSString
        let caret = min(textView.selectedRange.location, whole.length)
        let before = EmojiRules.typed(whole.substring(to: caret)) as NSString
        textView.text = kept
        textView.selectedRange = NSRange(location: min(before.length, (kept as NSString).length), length: 0)
    }

    // KHANDAQ (long texts): the field takes a text of any length. It used to cut a typed or pasted text
    // to 1000 characters without a word; a text longer than one message now goes as several, and the
    // counter under the field says how many.
}

private extension ChatInputView {

    func createViews(_ theme: Theme) {
        topBorder = UIView()
        topBorder.backgroundColor = theme.colorForType(.SeparatorsAndBorders)
        // KHANDAQ (#155): hide the hard separator above the input bar — it sat right at the table's
        // bottom edge and clipped the last message (e.g. a call-log row with no bottom padding). The
        // input field's own border + the background contrast give enough separation (Telegram-style).
        topBorder.isHidden = true
        addSubview(topBorder)

        // KHANDAQ (#15): input bar laid out like the Android/Telegram build:
        // [emoji] [text…] [attach 📎] [mic 🎤 ⇄ send ➤]. Emoji just focuses the field (the system
        // keyboard provides the emoji panel); attach opens the camera/library/file menu.
        // KHANDAQ design (Figma): the left button is a grey circle with a "+" glyph that opens the
        // attachment menu (was a smiling-face that just focused the field).
        emojiButton = UIButton(type: .system)
        if #available(iOS 13.0, *) {
            let plusConfig = UIImage.SymbolConfiguration(pointSize: 18.0, weight: .semibold)
            emojiButton.setImage(UIImage(systemName: "plus", withConfiguration: plusConfig), for: .normal)
        } else {
            emojiButton.setTitle("+", for: .normal)
        }
        emojiButton.tintColor = theme.colorForType(.NormalText)
        emojiButton.backgroundColor = theme.colorForType(.TabSelection)
        emojiButton.layer.cornerRadius = Constants.PlusCircleSize / 2.0
        emojiButton.layer.masksToBounds = true
        emojiButton.addTarget(self, action: #selector(ChatInputView.cameraButtonPressed), for: .touchUpInside)
        emojiButton.setContentCompressionResistancePriority(UILayoutPriority.required, for: .horizontal)
        addSubview(emojiButton)

        cameraButton = UIButton()
        if #available(iOS 13.0, *) {
            cameraButton.setImage(UIImage(systemName: "paperclip"), for: .normal)
        } else {
            cameraButton.setImage(UIImage.templateNamed("chat-camera"), for: UIControlState())
        }
        cameraButton.tintColor = theme.colorForType(.LinkText)
        cameraButton.addTarget(self, action: #selector(ChatInputView.cameraButtonPressed), for: .touchUpInside)
        cameraButton.setContentCompressionResistancePriority(UILayoutPriority.required, for: .horizontal)
        // KHANDAQ design (Figma): attachments are reached via the left "+", so the separate paperclip
        // on the right is hidden.
        cameraButton.isHidden = true
        addSubview(cameraButton)

        voiceButton = ChatVoiceButton()
        voiceButton.activates = { [weak self] in
            return self?.recordByActivation() ?? false
        }
        if #available(iOS 13.0, *) {
            voiceButton.setImage(UIImage(systemName: "mic.fill"), for: .normal)
        } else {
            voiceButton.setTitle("🎤", for: .normal)
        }
        voiceButton.tintColor = theme.colorForType(.LinkText)
        voiceButton.addTarget(self, action: #selector(ChatInputView.voiceButtonTapped), for: .touchUpInside)
        voiceButton.setContentCompressionResistancePriority(UILayoutPriority.required, for: .horizontal)
        let longPress = UILongPressGestureRecognizer(target: self, action: #selector(ChatInputView.voiceLongPress(_:)))
        longPress.minimumPressDuration = VoiceHoldGeometry.tapDuration
        voiceButton.addGestureRecognizer(longPress)
        voiceHold = longPress
        addSubview(voiceButton)

        textView = ChatInputTextView()
        textView.delegate = self
        textView.font = KQTypeScale.font(.composer)
        textView.backgroundColor = theme.colorForType(.NormalBackground)
        // KHANDAQ: bind the input text + caret colors to the theme. Without an explicit textColor the
        // UITextView used the default system .label color, which on the dark theme's dark input field
        // rendered (near-)invisible while typing. NormalText flips correctly per light/dark theme.
        textView.textColor = theme.colorForType(.NormalText)
        textView.tintColor = theme.colorForType(.LinkText)
        // KHANDAQ design (Figma): rounded pill input field.
        textView.layer.cornerRadius = 18.0
        textView.layer.borderWidth = 0.5
        textView.layer.borderColor = theme.colorForType(.SeparatorsAndBorders).cgColor
        textView.layer.masksToBounds = true
        textView.setContentHuggingPriority(UILayoutPriority(rawValue: 0.0), for: .horizontal)
        textView.autocapitalizationType = .sentences

        addSubview(textView)

        sendButton = UIButton(type: .system)
        if #available(iOS 13.0, *) {
            let config = UIImage.SymbolConfiguration(pointSize: 30.0, weight: .regular)
            // KHANDAQ design (Figma): Telegram-style paper-plane on a green circle.
            sendButton.setImage(UIImage(systemName: "paperplane.circle.fill", withConfiguration: config), for: .normal)
        } else {
            sendButton.setTitle(String(localized: "chat_send_button"), for: UIControlState())
            sendButton.titleLabel?.font = KQFont.font(.body, weight: 600)
        }
        sendButton.tintColor = theme.colorForType(.LinkText)
        sendButton.accessibilityLabel = String(localized: "chat_send_button")
        sendButton.addTarget(self, action: #selector(ChatInputView.sendButtonPressed), for: .touchUpInside)
        sendButton.setContentCompressionResistancePriority(UILayoutPriority.required, for: .horizontal)
        addSubview(sendButton)

        recordingBar = UIView()
        recordingBar.isHidden = true
        // KHANDAQ (#116): opaque background so the chat wallpaper doesn't show through the recording UI.
        recordingBar.backgroundColor = theme.colorForType(.ChatInputBackground)
        addSubview(recordingBar)

        recordingDot = UIView()
        recordingDot.backgroundColor = UIColor(red: 1.0, green: 0.23, blue: 0.19, alpha: 1.0)
        recordingDot.layer.cornerRadius = 4.0
        recordingBar.addSubview(recordingDot)

        recordingTimerLabel = UILabel()
        recordingTimerLabel.font = KQFont.tabular(KQFont.font(.body))
        recordingTimerLabel.textColor = theme.colorForType(.NormalText)
        recordingTimerLabel.text = AppDigits.local("0:00")
        // KHANDAQ (accessibility I-37, 23.12.2026): the time says the words of the bar before it (updateRecordingWords)
        // and is read again as it goes.
        recordingTimerLabel.accessibilityTraits = UIAccessibilityTraitStaticText | UIAccessibilityTraitUpdatesFrequently
        recordingTimerLabel.accessibilityIdentifier = "air.chat.recording.time"
        recordingBar.addSubview(recordingTimerLabel)

        // KHANDAQ (#35): slide-to-cancel hint, centered in the recording bar during a hold.
        slideHintLabel = UILabel()
        slideHintLabel.font = KQFont.font(.body)
        slideHintLabel.textColor = theme.colorForType(.ChatInformationText)
        slideHintLabel.textAlignment = .center
        slideHintLabel.text = String(localized: "voice_recording_slide_hint")
        recordingBar.addSubview(slideHintLabel)

        recordingCancelButton = VideoMessageIconButton(type: .system)
        recordingCancelButton.setTitle(String(localized: "voice_recording_cancel"), for: .normal)
        recordingCancelButton.setTitleColor(theme.colorForType(.LinkText), for: .normal)
        recordingCancelButton.titleLabel?.font = KQFont.font(.body)
        recordingCancelButton.accessibilityIdentifier = "air.chat.recording.cancel"
        recordingCancelButton.addTarget(self, action: #selector(ChatInputView.recordingCancelTapped), for: .touchUpInside)
        recordingBar.addSubview(recordingCancelButton)

        recordingPauseButton = UIButton(type: .system)
        recordingPauseButton.tintColor = theme.colorForType(.LinkText)
        recordingPauseButton.isHidden = true
        recordingPauseButton.accessibilityIdentifier = "air.chat.recording.pause"
        recordingPauseButton.addTarget(self, action: #selector(ChatInputView.recordingPauseTapped), for: .touchUpInside)
        recordingBar.addSubview(recordingPauseButton)
        updateRecordingPauseButton()

        recordingSendButton = VideoMessageIconButton(type: .system)
        recordingSendPlate = RecordingSendPlate(ground: theme.colorForType(.LinkText), radius: 20.0, tint: .white,
                                                side: 40.0)
        recordingSendButton.backgroundColor = recordingSendPlate.ground
        recordingSendButton.layer.cornerRadius = recordingSendPlate.radius
        recordingSendButton.clipsToBounds = true
        recordingSendButton.tintColor = recordingSendPlate.tint
        recordingSendButton.accessibilityLabel = String(localized: "voice_recording_send")
        if #available(iOS 13.0, *) {
            recordingSendButton.setImage(UIImage(systemName: "arrow.up"), for: .normal)
        } else {
            recordingSendButton.setTitle("↑", for: .normal)
        }
        recordingSendButton.accessibilityIdentifier = "air.chat.recording.send"
        recordingSendButton.addTarget(self, action: #selector(ChatInputView.recordingSendTapped), for: .touchUpInside)
        recordingBar.addSubview(recordingSendButton)
    }

    func installConstraints() {
        topBorder.snp.makeConstraints {
            $0.top.leading.trailing.equalTo(self)
            $0.height.equalTo(Constants.TopBorderHeight)
        }

        // [emoji] [text…] [attach] [mic ⇄ send]
        emojiButton.snp.makeConstraints {
            $0.leading.equalTo(self).offset(Constants.CameraHorizontalOffset)
            $0.bottom.equalTo(self).offset(Constants.CameraBottomOffset)
            $0.size.equalTo(Constants.PlusCircleSize)
        }

        voiceButton.snp.makeConstraints {
            $0.trailing.equalTo(self).offset(-Constants.CameraHorizontalOffset)
            $0.bottom.equalTo(self).offset(Constants.CameraBottomOffset)
            $0.width.height.equalTo(34.0)
        }

        // Send shares the mic's slot; only one is visible at a time (toggled by text emptiness).
        sendButton.snp.makeConstraints {
            $0.center.equalTo(voiceButton)
            $0.width.height.equalTo(voiceButton)
        }

        cameraButton.snp.makeConstraints {
            $0.trailing.equalTo(voiceButton.snp.leading).offset(-Constants.Offset)
            $0.bottom.equalTo(self).offset(Constants.CameraBottomOffset)
        }

        textView.snp.makeConstraints {
            textViewLeadingConstraint = $0.leading.equalTo(emojiButton.snp.trailing).offset(Constants.Offset).constraint
            // KHANDAQ design: field runs to the mic (the paperclip is hidden; "+" handles attachments).
            $0.trailing.equalTo(voiceButton.snp.leading).offset(-Constants.Offset)
            $0.top.equalTo(self).offset(Constants.Offset)
            $0.bottom.equalTo(self).offset(-Constants.Offset)
            $0.height.greaterThanOrEqualTo(Constants.TextViewMinHeight)
        }

        recordingBar.snp.makeConstraints {
            $0.leading.trailing.equalTo(self)
            $0.top.equalTo(self).offset(Constants.Offset)
            $0.bottom.equalTo(self).offset(-Constants.Offset)
            $0.height.greaterThanOrEqualTo(Constants.TextViewMinHeight)
        }

        recordingDot.snp.makeConstraints {
            $0.leading.equalTo(recordingBar).offset(Constants.CameraHorizontalOffset)
            $0.centerY.equalTo(recordingBar)
            $0.width.height.equalTo(8.0)
        }

        recordingTimerLabel.snp.makeConstraints {
            $0.leading.equalTo(recordingDot.snp.trailing).offset(8.0)
            $0.centerY.equalTo(recordingBar)
        }

        recordingSendButton.snp.makeConstraints {
            $0.trailing.equalTo(recordingBar).offset(-Constants.Offset)
            $0.centerY.equalTo(recordingBar)
            recordingSendSide = $0.width.height.equalTo(recordingSendPlate.side).constraint
        }

        recordingCancelButton.snp.makeConstraints {
            $0.trailing.equalTo(recordingSendButton.snp.leading).offset(-12.0)
            $0.centerY.equalTo(recordingBar)
            recordingCancelSide = $0.width.height.equalTo(KQSize.targetIos).constraint
        }
        recordingCancelSide?.deactivate()

        recordingPauseButton.snp.makeConstraints {
            $0.trailing.equalTo(recordingCancelButton.snp.leading).offset(-8.0)
            $0.leading.greaterThanOrEqualTo(recordingTimerLabel.snp.trailing).offset(8.0)
            $0.centerY.equalTo(recordingBar)
            $0.width.height.equalTo(40.0)
        }

        slideHintLabel.snp.makeConstraints {
            $0.centerY.equalTo(recordingBar)
            $0.trailing.equalTo(recordingBar).offset(-16.0)
            $0.leading.greaterThanOrEqualTo(recordingTimerLabel.snp.trailing).offset(8.0)
        }
    }

    func updateTextviewHeight(_ t : UITextView)
    {
        if isAirStyle {
            updateAirTextHeight(t)
            return
        }
        if (self.didconstraint == 1)
        {
            self.myHeight.uninstall()
            self.didconstraint = 0
        }

        let text_needs_size  = t.sizeThatFits(
            CGSize(width: t.frame.size.width,
                   height: CGFloat.greatestFiniteMagnitude))
        var new_height = text_needs_size.height + Constants.MARGIN_MYHEIGHT
        if (text_needs_size.height > Constants.MAX_MYHEIGHT)
        {
            new_height = Constants.MAX_MYHEIGHT
        }
        else if (text_needs_size.height < Constants.MIN_MYHEIGHT) {
            new_height = Constants.MIN_MYHEIGHT
        }

        if (self.didconstraint == 0) {
            self.didconstraint = 1
            self.snp.makeConstraints {
                self.myHeight = $0.height.equalTo(new_height).constraint
            }
        }
    }

    func applyAttachmentButtonHidden() {
        if isAirStyle {
            airAttachButton?.isHidden = hidesAttachment
            layoutAirText()
            return
        }
        emojiButton.isHidden = hidesAttachment
        textViewLeadingConstraint?.deactivate()
        textView.snp.makeConstraints {
            if hidesAttachment {
                textViewLeadingConstraint = $0.leading.equalTo(self).offset(Constants.CameraHorizontalOffset).constraint
            } else {
                textViewLeadingConstraint = $0.leading.equalTo(emojiButton.snp.trailing).offset(Constants.Offset).constraint
            }
        }
    }

    func updateViews() {
        textView.isScrollEnabled = true
        textView.autocapitalizationType = .sentences

        // While recording, the recording bar owns the layout — don't let a stray updateViews() re-show
        // the input buttons over it (that caused emoji/attach to overlap the timer).
        guard !isVoiceRecording else {
            return
        }

        // Always visible outside the recording state (showRecordingBar hides them, this restores them).
        textView.isHidden = false
        if isAirStyle {
            emojiButton.isHidden = true
            airAttachButton?.isHidden = hidesAttachment || !fieldEnabled
            airEmojiButton?.isHidden = !fieldEnabled
            airPlaceholder?.isHidden = !textView.text.isEmpty
        }
        else {
            emojiButton.isHidden = hidesAttachment
        }

        let hasText = !textView.text.isEmpty
        // The composer of the redesign has its own paperclip in the field; the old one stays hidden.
        cameraButton.isHidden = isAirStyle || !cameraButtonEnabled
        cameraButton.isEnabled = cameraButtonEnabled
        // Typing turns the mic into the send button (Telegram/Android behaviour); empty text shows
        // the mic (when voice is available for this chat).
        // KHANDAQ (task 24): an empty caption is saved too.
        let saves = hasText || (editsMessage && savesEmpty)
        sendButton.isHidden = !saves
        sendButton.isEnabled = saves && !sendBlocked && fieldEnabled
        if isAirStyle {
            sendButton.alpha = sendButton.isEnabled ? 1 : 0.4
            if saves {
                sendButton.accessibilityHint = sendBlocked ? String(localized: "air_compose_send_blocked") : nil
            }
        }
        voiceButton.isHidden = hasText || !voiceButtonEnabled || !fieldEnabled || editsMessage
        voiceButton.isEnabled = voiceButtonEnabled && !hasText && fieldEnabled && !editsMessage
    }

    /// KHANDAQ (28.11.2026): into an edit and out of it (editsMessage).
    private func applyEditsMessage() {
        if editsMessage {
            pasteImagesOutsideEdit = onPasteImages
            onPasteImages = nil
        }
        else {
            onPasteImages = pasteImagesOutsideEdit
            pasteImagesOutsideEdit = nil
        }
        // The arrow saves while the field holds an edit.
        let sendKey = editsMessage ? "message_edit_save" : (isAirStyle ? "air_compose_send" : "chat_send_button")
        sendButton.accessibilityLabel = String(localized: sendKey)
        if sendButton.showsLargeContentViewer {
            sendButton.largeContentTitle = sendButton.accessibilityLabel
        }
        if isAirStyle || textViewLeadingConstraint != nil {
            applyAttachmentButtonHidden()
        }
        updateViews()
    }

    func showRecordingBar(showControls: Bool = false) {
        // KHANDAQ (accessibility I-09, 23.12.2026; docs/SPOKEN.md section 4): the microphone goes from under a screen
        // reader's focus as the person starts the recording; the bar takes the focus on its time, which says its words.
        let focusFromMicrophone = ChatInputView.isFocused(voiceButton)
        airAttachButton?.isHidden = true
        airEmojiButton?.isHidden = true
        airPlaceholder?.isHidden = true
        emojiButton.isHidden = true
        cameraButton.isHidden = true
        voiceButton.isHidden = true
        textView.isHidden = true
        sendButton.isHidden = true
        recordingBar.isHidden = false
        // KHANDAQ (#35/#116): hold-to-record uses slide-to-cancel (the finger holds the mic, so the tap
        // buttons are unreachable); tap-to-record from the "+" menu shows explicit cancel/send buttons
        // instead (you can't slide a tap). The two control sets are mutually exclusive → never overlap.
        recordingCancelButton.isHidden = !showControls
        recordingSendButton.isHidden = !showControls
        recordingPauseButton.isHidden = !showControls || recordingIsVideo
        recordingPaused = false
        applyRecordingKind()
        updateRecordingPauseButton()
        slideHintLabel.isHidden = showControls
        recordingTimerLabel.alpha = 1.0
        updateSlideToCancelHint()
        recordingClock.start(at: Date())
        recordingTimerLabel.text = AppDigits.local("0:00")
        recordingTimer?.invalidate()
        recordingTimer = ChatInputView.scheduleRecordingTimer(interval: 0.2) { [weak self] _ in
            self?.updateRecordingTimerLabel()
            self?.readRecordingLevel()
        }
        recordingWave?.clear()
        showAirRecordingParts(held: !showControls)
        updateRecordingWords()
        if focusFromMicrophone {
            // KHANDAQ (APP-13 i21): a circle begun locked, at VoiceOver's double tap or its action, gives it to Stop.
            if recordingIsVideo && showControls {
                focusStop()
            }
            else {
                ChatInputView.post(UIAccessibilityLayoutChangedNotification, recordingTimerLabel)
            }
        }
    }

    func hideRecordingBar() {
        // KHANDAQ (accessibility I-09, 23.12.2026): a screen reader's focus in the bar or in the row over the field
        // goes back to the microphone as they go; a focus elsewhere stays.
        let focusInBar = recordingFocusViews.contains { ChatInputView.isFocused($0) }
        recordingTimer?.invalidate()
        recordingTimer = nil
        showAirRecordingParts(held: false, recording: false)
        recordingClock.reset()
        recordingPaused = false
        updateRecordingPauseButton()
        recordingPauseButton.isHidden = true
        recordingBar.isHidden = true
        // KHANDAQ (#35): reset slide-to-cancel visuals for the next recording.
        recordingWillCancel = false
        recordingTimerLabel.alpha = 1.0
        updateViews()
        if focusInBar, !voiceButton.isHidden {
            ChatInputView.post(UIAccessibilityLayoutChangedNotification, voiceButton)
        }
    }

    /// The views of a recording a screen reader's focus can stand on: those of the bar and of the row over the field.
    var recordingFocusViews: [UIView] {
        var views: [UIView] = [recordingTimerLabel, slideHintLabel, recordingCancelButton, recordingPauseButton,
                               recordingSendButton]
        if let hints = recordingHints {
            views += [hints.cancelButton, hints.lockButton]
        }
        return views
    }

    /// KHANDAQ (accessibility I-37, 23.12.2026; docs/SPOKEN.md section 7): the time of a recording says the words of
    /// its bar before the time, as the title of Android's bar does: "Recording a voice message", "Recording locked: tap
    /// the button to send" once it records hands-free, "Video message" for a circle. It said the time alone.
    func updateRecordingWords() {
        let words = recordingIsVideo ? "video_message_label"
            : (recordingLocked ? "voice_recording_locked" : "voice_recording_title")
        recordingTimerLabel.accessibilityLabel = String(localized: words)
        recordingTimerLabel.accessibilityValue = recordingTimerLabel.text
    }

    func finishVoiceRecording(cancelled: Bool) {
        guard isVoiceRecording else { return }
        isVoiceRecording = false
        lastRecordingWasLocked = recordingLocked
        recordingLocked = false
        hideRecordingBar()

        // KHANDAQ (#G7; UX-1, MED-05): a hold released sooner than VoiceHoldGeometry.shortest is dropped
        // instead of sending a 0.x s note, and a hint says how to record: hold longer, or tap. Only the hold
        // is measured (recordingStartTime set); a recording begun hands-free is not.
        var effectiveCancel = cancelled
        if !cancelled, let start = recordingStartTime,
           holdClock().timeIntervalSince(start) < VoiceHoldGeometry.shortest {
            effectiveCancel = true
            showTooShortHint()
        }
        recordingStartTime = nil

        delegate?.chatInputViewVoiceRecordDidEnd(self, cancelled: effectiveCancel)
    }

    /// The hint over the field after a hold too short to send, in the words every client has.
    private func showTooShortHint() {
        guard let host = superview else {
            return
        }
        AirToast.show(String(localized: "voice_recording_too_short"), in: host, above: self)
    }

    func updateRecordingTimerLabel() {
        let now = Date()
        // KHANDAQ (task 10, power P9): a hands-free recording pauses at its cap (VoiceRecordingClock.handsFreeCap).
        if isVoiceRecording, !recordingEndedByControl, !recordingPaused, recordingPauseButton.isHidden == false,
           recordingClock.reachedHandsFreeCap(at: now) {
            recordingPaused = true
            recordingClock.pause(at: now)
            delegate?.chatInputViewVoiceRecordDidPause(self)
            updateRecordingPauseButton()
        }
        guard let elapsed = recordingClock.elapsed(at: now) else { return }
        let total = Int(elapsed)
        // In the digits of the app's language (UX-1, CNT-10).
        recordingTimerLabel.text = AppDigits.local(String(format: "%d:%02d", total / 60, total % 60))
        recordingTimerLabel.accessibilityValue = recordingTimerLabel.text
    }
}

// MARK: KHANDAQ (redesign stage 2) composer

extension ChatInputView {
    /// How far the row of the composer stands in from the sides (task 42, the compact row: 4; the kit's .compose had 10).
    static let airRowInset: CGFloat = KQSpace.x4
    /// The room over and under the row's 44 point targets: the row is 48 high (task 42).
    static let airRowPad: CGFloat = KQSpace.x2
    /// How far the drawn field stands inside the row's 44 points, over and under it: one line's field is control 36.
    static let airFieldInset: CGFloat = KQSpace.x4
    /// The least room over and under one line inside the drawn field: a line of a taller face (Arabic, an emoji) keeps
    /// the field of one line 36 high as long as it leaves this much.
    static let airLineRoom: CGFloat = KQSpace.x4
    /// The room over and under the words inside the drawn field once they make it taller than one line's 36.
    static let airLinesRoom: CGFloat = KQSpace.x8

    /// The height of the row of the field's words and their room over and under them, for words `words` high (their
    /// lines without the room): a line stands in the middle of the row of 44, the field's 36 inside it, as long as it
    /// leaves 4 over and under it in the field, so a taller face does not make the bar taller; words taller than that
    /// make the row taller, 8 over and under them inside the field. Whole points, so one line never measures a hair over
    /// the row and never scrolls.
    static func airTextRoom(words: CGFloat) -> (height: CGFloat, inset: CGFloat) {
        let row = KQSize.targetIos
        let line = ceil(words)
        if line <= KQSize.control - 2 * airLineRoom {
            return (row, floor((row - line) / 2))
        }
        let inset = airFieldInset + airLinesRoom
        return (max(row, ceil(words + 2 * inset)), inset)
    }

    /// The corners of the field `height` high: the composer's radius, at most half the height. A field of one line is
    /// then a clean capsule, drawn with circular corners: a radius past half the height, drawn continuous, is not one.
    static func airFieldCorner(height: CGFloat) -> (radius: CGFloat, curve: CALayerCornerCurve) {
        let half = height / 2
        guard half > 0, KQRadius.composer >= half else {
            return (KQRadius.composer, .continuous)
        }
        return (half, .circular)
    }

    /// Switches the bar to the composer of the redesign. Call once, right after init.
    func useAirStyle() {
        guard !isAirStyle else {
            return
        }
        isAirStyle = true

        backgroundColor = KQColor.surface
        // KHANDAQ (task 42, the compact row): no rule over the composer.
        topBorder.isHidden = true

        // KHANDAQ (redesign v2, C03, the kit's .compose; on Android activity_message_list, C04; task 42, the compact
        // row): the write field on the kit's subtle ground (field-fill), 36 high (control) inside the row's 44, at the
        // composer's radius and a capsule while it holds one line (airFieldCorner), with no frame; the paperclip outside
        // it at the start and the microphone, or Send on its round plate of the action colour, at the end, each its 44
        // point target touching the field, the row 48 high and 4 in from the sides.
        let box = UIView()
        box.backgroundColor = KQColor.fieldFill
        box.layer.cornerRadius = KQRadius.composer
        box.layer.cornerCurve = .continuous
        box.isUserInteractionEnabled = false
        box.accessibilityIdentifier = "air.chat.compose.field"
        insertSubview(box, at: 0)
        airBox = box

        // The glyphs of the row are the kit's 22 (icon-composer) in ink-2 on nothing, each in its 44 point target.
        let attach = AirIconButton(icon: "paperclip", label: String(localized: "air_compose_attach"))
        attach.glyphSide = KQSize.iconComposer
        attach.accessibilityIdentifier = "air.chat.attach"
        attach.addTarget(self, action: #selector(ChatInputView.airAttachPressed), for: .touchUpInside)
        addSubview(attach)
        airAttachButton = attach

        emojiButton.isHidden = true
        cameraButton.isHidden = true

        let emoji = AirIconButton(icon: "smile", label: String(localized: "air_compose_emoji"))
        emoji.glyphSide = KQSize.iconComposer
        emoji.accessibilityIdentifier = "air.chat.emoji"
        emoji.addTarget(self, action: #selector(ChatInputView.airEmojiPressed), for: .touchUpInside)
        emoji.growsWithText = true
        addSubview(emoji)
        airEmojiButton = emoji

        // KHANDAQ (task 16): what you type looks like what you send, at the message size (use composer).
        textView.font = KQTypeScale.font(.composer)
        textView.adjustsFontForContentSizeCategory = true
        textView.textColor = KQColor.ink
        textView.tintColor = KQColor.ink
        textView.backgroundColor = .clear
        textView.layer.cornerRadius = 0
        textView.layer.borderWidth = 0
        let inset = ChatInputView.airTextRoom(words: textView.font?.lineHeight ?? KQFont.lineHeight(.body)).inset
        textView.textContainerInset = UIEdgeInsets(top: inset, left: KQSpace.x4, bottom: inset, right: KQSpace.x4)
        textView.textContainer.lineFragmentPadding = 0
        textView.accessibilityLabel = String(localized: "air_compose_placeholder")
        textView.accessibilityIdentifier = "air.chat.field"

        let placeholder = UILabel()
        placeholder.font = KQTypeScale.font(.composer)
        placeholder.adjustsFontForContentSizeCategory = true
        placeholder.textColor = KQColor.ink3
        placeholder.text = String(localized: "air_compose_placeholder")
        placeholder.isAccessibilityElement = false
        placeholder.isUserInteractionEnabled = false
        addSubview(placeholder)
        airPlaceholder = placeholder

        // KHANDAQ (task 42): Send is the one round plate of the action colour in the row, 36 across (control) in its 44
        // point target; the microphone is a glyph like the paperclip's.
        sendButton.setTitle(nil, for: .normal)
        sendButton.setImage(AirIcon.image("arrow-up", side: KQSize.iconComposer), for: .normal)
        sendButton.tintColor = KQColor.onAccent
        AirSendPlateView.install(in: sendButton, ground: KQColor.accent)
        sendButton.accessibilityLabel = String(localized: "air_compose_send")
        sendButton.accessibilityIdentifier = "air.chat.send"
        sendButton.addTarget(self, action: #selector(ChatInputView.airPressDown(_:)), for: [.touchDown, .touchDragEnter])
        sendButton.addTarget(self, action: #selector(ChatInputView.airPressUp(_:)), for: [.touchUpInside, .touchUpOutside, .touchCancel, .touchDragExit])

        voiceButton.setTitle(nil, for: .normal)
        voiceButton.setImage(AirIcon.image(voiceGlyph, side: KQSize.iconComposer), for: .normal)
        voiceButton.tintColor = KQColor.ink2
        voiceButton.accessibilityLabel = voiceButtonLabel
        // KHANDAQ (UX-1, MED-05): both ways, as Android says them: a hold records and sends when lifted, a tap
        // records hands-free.
        voiceButton.accessibilityHint = String(localized: "air_compose_voice_hint")
        voiceButton.accessibilityIdentifier = "air.chat.voice"
        voiceButton.addTarget(self, action: #selector(ChatInputView.airPressDown(_:)), for: [.touchDown, .touchDragEnter])
        voiceButton.addTarget(self, action: #selector(ChatInputView.airPressUp(_:)), for: [.touchUpInside, .touchUpOutside, .touchCancel, .touchDragExit])

        // At the accessibility text sizes the arrow and the microphone show large on a long press, as the
        // paperclip does. The microphone records while it is held: the viewer opens with the hold, not in
        // its place, and lifting the finger ends the recording only.
        AirLargeContent.show(on: sendButton, title: sendButton.accessibilityLabel, image: AirIcon.image("arrow-up"))
        AirLargeContent.show(on: voiceButton, title: voiceButton.accessibilityLabel, image: AirIcon.image(voiceGlyph),
                             delegate: voiceHoldWithLargeContent)
        voiceHoldWithLargeContent.interaction = voiceButton.interactions.compactMap { $0 as? UILargeContentViewerInteraction }.first
        voiceHold?.delegate = voiceHoldWithLargeContent
        attach.growsWithText = true

        recordingBar.backgroundColor = KQColor.surface
        recordingDot.backgroundColor = KQColor.danger
        recordingDot.layer.cornerRadius = KQSize.dot / 2
        recordingTimerLabel.font = KQFont.tabular(KQFont.font(.body))
        // KHANDAQ (redesign v2, C04): the timer in the action colour, as the kit's record.
        recordingTimerLabel.textColor = KQColor.accent
        slideHintLabel.font = KQFont.font(.label, weight: 400)
        slideHintLabel.textColor = KQColor.ink3
        recordingCancelButton.setTitleColor(KQColor.ink2, for: .normal)
        recordingCancelButton.titleLabel?.font = KQFont.font(.label)
        recordingPauseButton.tintColor = KQColor.ink2
        // The Send of a locked voice note: the round plate of the action colour, as Send's in the field (task 42: 36
        // across, control, in its 44 point target, which itself has no ground).
        recordingSendPlate = RecordingSendPlate(ground: .clear, radius: 0, tint: KQColor.onAccent, side: KQSize.targetIos)
        recordingSendButton.backgroundColor = recordingSendPlate.ground
        recordingSendButton.layer.cornerRadius = recordingSendPlate.radius
        recordingSendButton.tintColor = recordingSendPlate.tint
        recordingSendButton.setTitle(nil, for: .normal)
        recordingSendButton.setImage(AirIcon.image("arrow-up", side: KQSize.iconComposer), for: .normal)
        let recordingPlate = AirSendPlateView.install(in: recordingSendButton, ground: KQColor.accent)
        recordingPlate.accessibilityIdentifier = "air.chat.recording.send.plate"
        airRecordingSendPlate = recordingPlate

        let wave = VoiceRecordingWaveView()
        wave.accessibilityIdentifier = "air.chat.recording.wave"
        recordingBar.addSubview(wave)
        recordingWave = wave
        let held = AirRecordingHints()
        held.isHidden = true
        held.cancelButton.addTarget(self, action: #selector(ChatInputView.recordingCancelTapped), for: .touchUpInside)
        held.lockButton.addTarget(self, action: #selector(ChatInputView.recordingLockTapped), for: .touchUpInside)
        addSubview(held)
        recordingHints = held

        let hint = AirComposeHintView()
        addSubview(hint)
        hintView = hint

        // The old bar sizes itself through one height constraint on the whole view; the composer sizes
        // itself from the height of the field.
        if didconstraint == 1 {
            myHeight.deactivate()
            didconstraint = 0
        }

        // KHANDAQ (task 42, the compact row): 2, the row of 44 point targets, 2; the field's words fill the row between
        // the paperclip and the microphone, the drawn field stands 4 inside it (layoutAirText), and the buttons keep to
        // its last line as it grows.
        held.snp.makeConstraints {
            $0.top.equalTo(self).offset(ChatInputView.airRowPad)
            $0.leading.equalTo(attach)
            $0.trailing.equalTo(voiceButton)
            $0.height.equalTo(KQSize.targetIos)
        }
        box.snp.makeConstraints {
            $0.top.equalTo(textView).offset(ChatInputView.airFieldInset)
            $0.bottom.equalTo(textView).offset(-ChatInputView.airFieldInset)
            $0.trailing.equalTo(voiceButton.snp.leading)
        }
        attach.snp.makeConstraints {
            $0.leading.equalTo(safeAreaLayoutGuide).offset(ChatInputView.airRowInset)
            $0.bottom.equalTo(textView)
        }
        voiceButton.snp.remakeConstraints {
            $0.trailing.equalTo(safeAreaLayoutGuide).offset(-ChatInputView.airRowInset)
            $0.bottom.equalTo(textView)
            $0.width.height.equalTo(KQSize.targetIos)
        }
        sendButton.snp.remakeConstraints {
            $0.center.equalTo(voiceButton)
            $0.width.height.equalTo(KQSize.targetIos)
        }
        emoji.snp.makeConstraints {
            $0.trailing.equalTo(box)
            $0.bottom.equalTo(textView)
        }
        // The hint right under the row, 16 in from the sides; it takes room only while it says something
        // (AirComposeHintView: its line and 6 under it), so the row is the whole composer otherwise.
        hint.snp.makeConstraints {
            $0.top.equalTo(textView.snp.bottom).offset(ChatInputView.airRowPad)
            $0.leading.equalTo(safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(safeAreaLayoutGuide).offset(-KQSpace.x16)
            $0.bottom.equalTo(self)
        }
        // A voice note takes the whole row on the bar's own ground, as the kit's record: the timer at the start, the
        // wave, Send's plate at the end where the microphone stood.
        recordingBar.snp.remakeConstraints {
            $0.top.bottom.equalTo(textView)
            $0.leading.equalTo(attach)
            $0.trailing.equalTo(voiceButton)
        }
        recordingDot.snp.remakeConstraints {
            $0.leading.equalTo(recordingBar).offset(KQSpace.x16)
            $0.centerY.equalTo(recordingBar)
            $0.width.height.equalTo(KQSize.dot)
        }
        recordingSendButton.snp.remakeConstraints {
            $0.trailing.equalTo(recordingBar)
            $0.centerY.equalTo(recordingBar)
            recordingSendSide = $0.width.height.equalTo(recordingSendPlate.side).constraint
        }
        wave.snp.makeConstraints {
            $0.leading.equalTo(recordingTimerLabel.snp.trailing).offset(KQSpace.x12)
            $0.trailing.equalTo(recordingPauseButton.snp.leading).offset(-KQSpace.x8)
            $0.centerY.equalTo(recordingBar)
            $0.height.equalTo(KQSize.controlSmall)
        }
        layoutAirText()

        applyAirFocus(false)
        updateAirGlyphs()
        updateViews()
        updateTextviewHeight(textView)
    }

    /// At the accessibility text sizes the glyphs of the field grow to 28 points in their 44 point targets,
    /// beside text many times their size; at the other sizes they keep the size of the design, so nothing
    /// moves. The paperclip follows its own traits (AirIconButton.growsWithText).
    fileprivate func updateAirGlyphs() {
        let grown = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        let glyph = { (name: String) -> UIImage? in
            return AirIcon.image(name, side: grown ? AirLargeContent.grownGlyph : KQSize.iconComposer)
        }
        voiceButton.setImage(glyph(voiceGlyph), for: .normal)
        sendButton.setImage(glyph("arrow-up"), for: .normal)
    }

    /// The field runs from the paperclip (or from the start of the row, when there is nothing to attach) to the button,
    /// right against both (task 42); its words fill the row of targets, the drawn field 4 inside them, stand 12 in from
    /// its start (the text container keeps 4 of them) and end at the emoji button inside it.
    fileprivate func layoutAirText() {
        guard let box = airBox else {
            return
        }
        airBoxLeading?.deactivate()
        box.snp.makeConstraints {
            // KHANDAQ (28.11.2026): the field of an edit starts where the hidden paperclip was (hidesAttachment).
            if hidesAttachment || airAttachButton == nil {
                airBoxLeading = $0.leading.equalTo(safeAreaLayoutGuide).offset(ChatInputView.airRowInset).constraint
            }
            else if let attach = airAttachButton {
                airBoxLeading = $0.leading.equalTo(attach.snp.trailing).constraint
            }
        }
        let top = airRowTop?.layoutConstraints.first?.constant ?? ChatInputView.airRowPad
        let height = airTextHeight?.layoutConstraints.first?.constant ?? KQSize.targetIos
        textView.snp.remakeConstraints {
            $0.leading.equalTo(box).offset(KQSpace.x8)
            if let emoji = airEmojiButton {
                $0.trailing.equalTo(emoji.snp.leading)
            }
            else {
                $0.trailing.equalTo(box).offset(-KQSpace.x8)
            }
            airRowTop = $0.top.equalTo(self).offset(top).constraint
            airTextHeight = $0.height.equalTo(height).constraint
        }
        textViewLeadingConstraint = nil
        // The placeholder shows while the field is empty, one line in the middle of its row as the words would stand,
        // whatever face its own words take.
        airPlaceholder?.snp.remakeConstraints {
            $0.leading.equalTo(textView).offset(KQSpace.x4)
            $0.trailing.lessThanOrEqualTo(textView)
            $0.centerY.equalTo(textView)
        }
    }

    /// From one line (the row's 44 points, the field 36 inside them) up to five, then the text scrolls inside the field.
    fileprivate func updateAirTextHeight(_ t: UITextView) {
        // The body's line at the composer's size (the message size), as the system's text size scales it.
        let body = KQFont.font(.body).pointSize
        let line = ceil(KQFont.lineHeight(.body) * (t.font?.pointSize ?? body) / body)
        // The drawn field holds five lines at most (at least compose-max); the row is it and its 4 over and under it.
        let maxHeight = max(KQSize.composeMax, 5 * line + 2 * ChatInputView.airLinesRoom) + 2 * ChatInputView.airFieldInset
        // The words' own height, their lines without the room over and under them; one line of the font before the
        // field has its width. Their room keeps one line in the middle of the field whatever its face and text size.
        let measured = t.bounds.width > 0
        let words: CGFloat
        if measured {
            let fitting = t.sizeThatFits(CGSize(width: t.bounds.width, height: .greatestFiniteMagnitude)).height
            words = fitting - t.textContainerInset.top - t.textContainerInset.bottom
        }
        else {
            words = t.font?.lineHeight ?? line
        }
        let room = ChatInputView.airTextRoom(words: words)
        if t.textContainerInset.top != room.inset || t.textContainerInset.bottom != room.inset {
            t.textContainerInset = UIEdgeInsets(top: room.inset, left: KQSpace.x4, bottom: room.inset, right: KQSpace.x4)
        }
        let height = min(room.height, maxHeight)
        if airTextHeight?.layoutConstraints.first?.constant != height {
            airTextHeight?.update(offset: height)
        }
        guard measured else {
            return
        }
        t.isScrollEnabled = true
        t.showsVerticalScrollIndicator = room.height > maxHeight
        airPlaceholder?.isHidden = !t.text.isEmpty || isVoiceRecording
    }

    /// KHANDAQ (redesign v2, C03): the kit's field has no frame and no ring while it has the focus (as Android's since
    /// W1): the caret says where the words go. Kept as the one place a focus would show.
    fileprivate func applyAirFocus(_ focused: Bool) {
        airBox?.layer.borderWidth = 0
    }

    /// `fieldEnabled` applied: off, the field gives up the focus and takes no touch, it and its frame
    /// fade as a disabled control does, and VoiceOver says it is dimmed.
    fileprivate func applyFieldEnabled() {
        if !fieldEnabled {
            _ = resignFirstResponder()
        }
        textView.isEditable = fieldEnabled
        textView.isSelectable = fieldEnabled
        if fieldEnabled {
            textView.accessibilityTraits &= ~UIAccessibilityTraitNotEnabled
        }
        else {
            textView.accessibilityTraits |= UIAccessibilityTraitNotEnabled
        }
        let alpha: CGFloat = fieldEnabled ? 1 : 0.4
        airBox?.alpha = alpha
        airPlaceholder?.alpha = alpha
        textView.alpha = alpha
        updateViews()
    }

    @objc fileprivate func airAttachPressed() {
        guard let attach = airAttachButton else {
            return
        }
        delegate?.chatInputViewCameraButtonPressed(self, cameraView: attach)
    }

    @objc fileprivate func airPressDown(_ sender: UIView) {
        UIView.animate(withDuration: KQMotion.duration(KQMotion.tap), delay: 0, options: [.beginFromCurrentState, .allowUserInteraction], animations: {
            sender.transform = UIAccessibilityIsReduceMotionEnabled() ? .identity : CGAffineTransform(scaleX: 0.97, y: 0.97)
        }, completion: nil)
    }

    @objc fileprivate func airPressUp(_ sender: UIView) {
        UIView.animate(withDuration: KQMotion.duration(KQMotion.tap), delay: 0, options: [.beginFromCurrentState, .allowUserInteraction], animations: {
            sender.transform = .identity
        }, completion: nil)
    }
}

/// The microphone records while it is held, and the Large Content Viewer opens on a long press of the same
/// button: the two run together, so at the accessibility text sizes the microphone shows large while it
/// records, and the hold is never taken away by the viewer. Lifting the finger ends the recording, so the
/// viewer does not act on the button as well: its tap would start another recording, hands-free.
final class AirHoldWithLargeContent: NSObject, UIGestureRecognizerDelegate, UILargeContentViewerInteractionDelegate {
    weak var interaction: UILargeContentViewerInteraction?

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                           shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer) -> Bool {
        if let viewer = interaction?.gestureRecognizerForExclusionRelationship, otherGestureRecognizer === viewer {
            return true
        }
        return otherGestureRecognizer.view === gestureRecognizer.view
    }

    /// KHANDAQ (UX-1, MED-05): the system's swipe back, from the edge and, on iOS 26 and later, from anywhere on
    /// the content, waits for the hold of the microphone, and once the hold records it does not start: the slide
    /// that cancels the recording, or the one back over the button that takes the cancel back, never leaves the
    /// conversation. On Android the system's Back took that slide and closed the chat.
    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                           shouldBeRequiredToFailBy otherGestureRecognizer: UIGestureRecognizer) -> Bool {
        return AirHoldWithLargeContent.isSwipeBack(otherGestureRecognizer, over: gestureRecognizer.view)
    }

    /// Whether `recognizer` is a swipe back of a navigation controller that holds `view`.
    static func isSwipeBack(_ recognizer: UIGestureRecognizer, over view: UIView?) -> Bool {
        var responder: UIResponder? = view
        while let current = responder {
            if let navigation = current as? UINavigationController {
                if recognizer === navigation.interactivePopGestureRecognizer {
                    return true
                }
                if #available(iOS 26.0, *), recognizer === navigation.interactiveContentPopGestureRecognizer {
                    return true
                }
            }
            responder = current.next
        }
        return false
    }

    func largeContentViewerInteraction(_ interaction: UILargeContentViewerInteraction,
                                       didEndOn item: UILargeContentViewerItem?, at point: CGPoint) {
        // The hold that ran with the viewer has sent or cancelled the recording when the finger lifted.
    }
}

// MARK: KHANDAQ (redesign v2, C04) the live wave and the row of a held voice note

extension ChatInputView {
    /// The level of the recorder on the timer's tick: one bar more at the end of the wave; nothing while paused. The
    /// still dot stands in for the wave where it has no room, and for a circle.
    fileprivate func readRecordingLevel() {
        guard let wave = recordingWave, isVoiceRecording, !recordingIsVideo else {
            return
        }
        if !recordingPaused {
            wave.add(recordingLevel?())
        }
        recordingDot.isHidden = wave.hasRoom
    }

    /// The parts of the redesign around a recording: the wave of a voice note, and while it is held the row over the
    /// composer with Cancel and Lock, the bar's own hint then hidden. A circle keeps its dot and its hint.
    fileprivate func showAirRecordingParts(held: Bool, recording: Bool = true) {
        guard isAirStyle else {
            return
        }
        let voice = recording && !recordingIsVideo
        recordingWave?.isHidden = !voice
        recordingDot.isHidden = voice && (recordingWave?.hasRoom ?? false)
        let rowShows = voice && held
        if rowShows {
            slideHintLabel.isHidden = true
            recordingHints?.showsRelease(recordingWillCancel)
        }
        guard recordingHints?.isHidden != !rowShows else {
            return
        }
        recordingHints?.isHidden = !rowShows
        airRowTop?.update(offset: ChatInputView.airRowPad + (rowShows ? KQSize.targetIos : 0))
        invalidateIntrinsicContentSize()
        superview?.setNeedsLayout()
    }

    /// KHANDAQ (redesign v2, C04, as Android's AirVoiceHold.lock): Lock in the row does what the slide up does; with
    /// nothing held it does nothing.
    @objc func recordingLockTapped() {
        guard isVoiceRecording, !recordingEndedByControl, !recordingLocked else {
            return
        }
        lockRecording()
    }
}

/// KHANDAQ (redesign v2, C04, the kit's record; Android's chat_voice_recording_hints): the row over the composer while
/// a voice note is held, outside the field, so that the microphone under the finger does not move: Cancel with the
/// kit's chevrons at the start edge ("Release to cancel" in red once the slide arms it), and Lock with the chevron up
/// and the lock at the end edge, what the slide up does, for a touch and for VoiceOver. Both mirror right to left.
final class AirRecordingHints: UIView {
    let cancelButton = UIButton(type: .system)
    let lockButton = UIButton(type: .system)

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.surface

        var cancel = UIButton.Configuration.plain()
        cancel.image = AirIcon.image("chevrons-left")?.imageFlippedForRightToLeftLayoutDirection()
        cancel.imagePadding = KQSpace.x4
        cancel.contentInsets = NSDirectionalEdgeInsets(top: 0, leading: KQSpace.x8, bottom: 0, trailing: KQSpace.x8)
        cancelButton.configuration = cancel
        cancelButton.accessibilityIdentifier = "air.chat.recording.hint.cancel"
        addSubview(cancelButton)

        var lock = UIButton.Configuration.plain()
        lock.image = AirIcon.image("lock")
        lock.imagePlacement = .trailing
        lock.imagePadding = KQSpace.x4
        lock.contentInsets = NSDirectionalEdgeInsets(top: 0, leading: KQSpace.x8, bottom: 0, trailing: KQSpace.x8)
        lockButton.configuration = lock
        lockButton.accessibilityIdentifier = "air.chat.recording.lock"
        lockButton.accessibilityLabel = String(localized: "voice_recording_lock")
        addSubview(lockButton)
        let up = UIImageView(image: AirIcon.image("chevron-up"))
        up.tintColor = KQColor.ink2
        up.isAccessibilityElement = false
        addSubview(up)

        cancelButton.snp.makeConstraints {
            $0.leading.centerY.equalToSuperview()
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        lockButton.snp.makeConstraints {
            $0.trailing.centerY.equalToSuperview()
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        up.snp.makeConstraints {
            $0.trailing.equalTo(lockButton.snp.leading)
            $0.centerY.equalToSuperview()
            $0.size.equalTo(KQSize.iconSmall)
        }
        showsRelease(false)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Cancel says "Release to cancel" in red once the slide toward the start edge arms it, "Cancel" otherwise.
    func showsRelease(_ armed: Bool) {
        let words = String(localized: armed ? "voice_recording_release_to_cancel" : "voice_recording_cancel")
        let colour = armed ? KQColor.danger : KQColor.ink2
        var cancel = cancelButton.configuration ?? UIButton.Configuration.plain()
        var title = AttributedString(words)
        title.font = KQFont.font(.label)
        cancel.attributedTitle = title
        cancel.baseForegroundColor = colour
        cancelButton.configuration = cancel
        cancelButton.accessibilityLabel = words

        var lock = lockButton.configuration ?? UIButton.Configuration.plain()
        var lockWords = AttributedString(String(localized: "voice_recording_lock"))
        lockWords.font = KQFont.font(.label)
        lock.attributedTitle = lockWords
        lock.baseForegroundColor = KQColor.ink2
        lockButton.configuration = lock
    }
}

/// KHANDAQ (task 42, the compact composer): the round plate of the action colour under the arrow of Send and of a
/// locked voice note's Send, `control` 36 across in the middle of its 44 point target. The target itself has no ground,
/// so the plate is the one round shape of the row; it takes no touch, which goes to its button.
final class AirSendPlateView: UIView {
    /// Puts a plate of `ground` under the glyph of `button`, in its middle.
    @discardableResult
    static func install(in button: UIButton, ground: UIColor) -> AirSendPlateView {
        let plate = AirSendPlateView()
        plate.backgroundColor = ground
        plate.layer.cornerRadius = KQSize.control / 2
        plate.isUserInteractionEnabled = false
        plate.isAccessibilityElement = false
        plate.accessibilityIdentifier = "air.chat.send.plate"
        // The arrow is the button's image view, which the button makes late and puts at the bottom of its views: a
        // plate put in before it covered the arrow (the first pictures of task 42, a round of accent with nothing on
        // it). Asked for now, the image view is made and the plate goes under it; the plate's layer also stands behind
        // its siblings, should the button put its image view in again.
        if let glyph = button.imageView, glyph.superview === button {
            button.insertSubview(plate, belowSubview: glyph)
        }
        else {
            button.insertSubview(plate, at: 0)
        }
        plate.layer.zPosition = -1
        plate.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(KQSize.control)
        }
        return plate
    }
}

/// KHANDAQ (accessibility I-01, 23.12.2026): the microphone of the field, whose activation through accessibility, no
/// touch, is the field's to answer (ChatInputView.recordByActivation); a touch stays the button's own.
final class ChatVoiceButton: UIButton {
    /// What an activation through accessibility does; true when it was done. Otherwise, or without it, UIKit's.
    var activates: (() -> Bool)?

    override func accessibilityActivate() -> Bool {
        if let activates = activates, activates() {
            return true
        }
        return super.accessibilityActivate()
    }
}
