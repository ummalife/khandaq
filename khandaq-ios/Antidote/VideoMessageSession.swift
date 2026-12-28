// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import UIKit

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1): what the button at the end of the field records, kept on this
/// device until it is switched again.
enum VideoMessageButtonChoice {
    static let storageKey = "khandaq.videoMessages.buttonRecordsVideo"

    static var recordsVideo: Bool {
        get {
            return UserDefaults.standard.bool(forKey: storageKey)
        }
        set {
            UserDefaults.standard.set(newValue, forKey: storageKey)
        }
    }
}

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1): the camera and the microphone a circle needs. The first hold asks
/// for what is missing, the camera first, then the microphone; the answer comes after the finger left, so the recording
/// starts only for a hold still on (VoiceHoldGate). Denied, a hold says why with Open Settings and records nothing.
enum VideoMessageAccess {
    enum Status: Equatable {
        case allowed
        case denied
        case notAsked
    }

    /// The camera's status and the microphone's; the tests put their own, so nothing asks the system in them.
    static var statuses: () -> (camera: Status, microphone: Status) = {
        return (status(AVCaptureDevice.authorizationStatus(for: .video)), status(AVCaptureDevice.authorizationStatus(for: .audio)))
    }

    /// Asks the system for the camera, then for the microphone; the tests put their own.
    static var askCamera: (@escaping (Bool) -> Void) -> Void = { done in
        AVCaptureDevice.requestAccess(for: .video) { granted in
            DispatchQueue.main.async {
                done(granted)
            }
        }
    }

    static var askMicrophone: (@escaping (Bool) -> Void) -> Void = { done in
        AVAudioSession.sharedInstance().requestRecordPermission { granted in
            DispatchQueue.main.async {
                done(granted)
            }
        }
    }

    private static func status(_ status: AVAuthorizationStatus) -> Status {
        switch status {
            case .authorized:
                return .allowed
            case .notDetermined:
                return .notAsked
            default:
                return .denied
        }
    }

    /// `done(true)` at once when both are allowed; after the questions otherwise, with the words shown on `presenter`
    /// when one is denied.
    static func ask(from presenter: UIViewController?, done: @escaping (Bool) -> Void) {
        let now = statuses()
        if now.camera == .allowed && now.microphone == .allowed {
            done(true)
            return
        }
        if now.camera == .denied || now.microphone == .denied {
            showDenied(on: presenter)
            done(false)
            return
        }
        let thenMicrophone = {
            guard statuses().microphone != .allowed else {
                done(true)
                return
            }
            askMicrophone { granted in
                if !granted {
                    showDenied(on: presenter)
                }
                done(granted)
            }
        }
        guard now.camera == .notAsked else {
            thenMicrophone()
            return
        }
        askCamera { granted in
            guard granted else {
                showDenied(on: presenter)
                done(false)
                return
            }
            thenMicrophone()
        }
    }

    /// "Khandaq needs the camera and the microphone to record a video message." with Open Settings.
    static func showDenied(on presenter: UIViewController?) {
        guard let presenter = presenter, presenter.presentedViewController == nil else {
            return
        }
        MediaPermission.showPermissionDeniedAlert(from: presenter, message: String(localized: "video_message_access"))
    }
}

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md sections 1 and 2): the circles of one conversation, for its input manager
/// (a person or a group): a hold or a locked recording on the button, the live circle over the dimmed conversation, the
/// minute, the end (dropped under a second, sent when held, the preview when locked), the encode once more over the cap,
/// and the preview's Send and Delete. What goes out goes through `send`, the file under its circle's name and its tag.
final class VideoMessageSession {
    /// The file and its tag go to the person or the group, with the reply the field holds.
    typealias Send = (VideoMessageOutgoing) -> Void

    private weak var host: UIView?
    private weak var presenter: UIViewController?
    private let send: Send
    /// The view above which the live circle stops (the field), so the time and the dot of its row stay seen.
    private weak var field: UIView?
    /// The minute came: the field ends the recording as a lifted finger or Stop would.
    var onMinute: (() -> Void)?
    /// A recording could not start: the field ends its recording state.
    var onCannotRecord: (() -> Void)?

    private var gate = VoiceHoldGate()
    private(set) var recorder: VideoMessageRecorder?
    private(set) var recordingView: VideoMessageRecordingView?
    private(set) var previewView: VideoMessagePreviewView?
    private(set) var pending: VideoMessageOutgoing?
    /// What the last ending did: for the tests and the screen reader.
    private(set) var lastEnd: VideoMessage.After?
    /// KHANDAQ (APP-13 i22, docs/SPOKEN.md section 5): the views of the conversation under the overlay of a locked
    /// circle, out of what VoiceOver reads while it stands, each with the value it had; none while they are read.
    private var hiddenUnder: [(view: UIView, wasHidden: Bool)] = []
    /// KHANDAQ (APP-13 i23, docs/SPOKEN.md section 5): the screen round the overlay as the overlay found it, given back
    /// as it goes (uncover); nil while none stands.
    private var covered: Covered?
    /// KHANDAQ (APP-13 i25): what hears a call's screen coming (CallScreen.willShow).
    private var callObserver: NSObjectProtocol?
    /// KHANDAQ (APP-10, 16.12.2026): the ring of the recording, once a frame of the screen, reading the time recorded
    /// once a frame, where each picture of the camera stepped it.
    private(set) lazy var recordingFrames = CircleFrames { [weak self] in
        guard let self = self, let recorder = self.recorder, let view = self.recordingView else {
            return
        }
        view.progress = CGFloat(recorder.recordedMs()) / CGFloat(VideoMessage.Limits.maxMs)
    }

    init(host: UIView?, presenter: UIViewController?, field: UIView?, send: @escaping Send) {
        self.host = host
        self.presenter = presenter
        self.field = field
        self.send = send
        // KHANDAQ (APP-13 i25, docs/SPOKEN.md section 5): a call's screen coming over the app pauses the preview, with
        // no sound, and leaves it standing; the field drops a live circle itself (ChatInputView.callScreenWillShow).
        callObserver = NotificationCenter.default.addObserver(forName: CallScreen.willShow, object: nil,
                                                              queue: nil) { [weak self] _ in
            self?.previewView?.holdForCall()
        }
    }

    deinit {
        if let observer = callObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        recorder?.cancel()
        pending?.discard()
        uncoverTheBar()
    }

    // MARK: - Recording

    /// A hold began, or a locked recording (a screen reader's double tap): ask, then record while it is still on.
    func recordingBegan() {
        let hold = gate.begin()
        VideoMessageAccess.ask(from: presenter) { [weak self] granted in
            guard let self = self else {
                return
            }
            guard granted else {
                self.onCannotRecord?()
                return
            }
            guard self.gate.mayRecord(for: hold) else {
                // The answer came after the hold ended: the next hold records.
                return
            }
            self.startRecording()
        }
    }

    private func startRecording() {
        dismissPreview(discard: true)
        // KHANDAQ (task 29, docs/PLAY-NEXT.md section 9): a circle's recording pauses what plays, as a voice note's does,
        // and nothing follows it.
        PlayNext.recordingStarts()
        let recorder: VideoMessageRecorder
        do {
            recorder = try VideoMessageRecorder()
        }
        catch {
            sayFailed()
            onCannotRecord?()
            return
        }
        self.recorder = recorder
        let view = VideoMessageRecordingView(source: recorder.source.previewLayer)
        view.onSwitchCamera = { [weak recorder] in
            recorder?.switchCamera()
        }
        show(view)
        recordingView = view
        // KHANDAQ (APP-13 i22): a circle begun locked, by VoiceOver's double tap or the button's action, hides the
        // conversation under its overlay as it comes.
        if let input = field as? ChatInputView, input.isRecordingLocked {
            hideUnder(view, focusGoesTo: input.stopOfTheBar)
        }
        recorder.onMinute = { [weak self] in
            self?.onMinute?()
        }
        recorder.onFailure = { [weak self] in
            guard let self = self, self.recorder === recorder else {
                return
            }
            self.recorder = nil
            self.recordingFrames.stop()
            self.takeDown(self.recordingView)
            self.recordingView = nil
            self.sayFailed()
            self.onCannotRecord?()
        }
        recorder.start()
        recordingFrames.start()
    }

    /// The recording is locked: Stop, Switch camera and Cancel stand ready. KHANDAQ (APP-13 i22): the conversation
    /// under the live circle leaves what VoiceOver reads (hideUnder).
    func recordingLocked() {
        guard let view = recordingView else {
            return
        }
        view.locked = true
        hideUnder(view, focusGoesTo: (field as? ChatInputView)?.stopOfTheBar)
    }

    func switchCamera() {
        recorder?.switchCamera()
    }

    /// The recording ended: the finger lifted (`locked` false), Stop on a locked one, the minute, or a cancel.
    func recordingEnded(cancelled: Bool, locked: Bool, done: ((VideoMessage.After?) -> Void)? = nil) {
        gate.end()
        recordingFrames.stop()
        takeDown(recordingView)
        recordingView = nil
        guard let recorder = recorder else {
            done?(nil)
            return
        }
        self.recorder = nil
        if cancelled {
            recorder.cancel()
            lastEnd = .drop
            done?(.drop)
            return
        }
        recorder.stop { [weak self] result in
            guard let self = self else {
                if case .success(let written) = result {
                    try? FileManager.default.removeItem(at: written.url)
                }
                return
            }
            switch result {
                case .failure(.noPictures):
                    self.lastEnd = .drop
                    done?(.drop)
                case .failure:
                    self.sayFailed()
                    done?(nil)
                case .success(let written):
                    self.finish(written, locked: locked, done: done)
            }
        }
    }

    /// Under a second: nothing; held: sent; locked: the preview. Over the cap it is made once more first.
    private func finish(_ written: VideoMessageWriter.Written, locked: Bool, done: ((VideoMessage.After?) -> Void)?) {
        let after = VideoMessage.afterRecording(elapsedMs: written.durationMs, locked: locked)
        guard after != .drop else {
            try? FileManager.default.removeItem(at: written.url)
            lastEnd = .drop
            done?(.drop)
            return
        }
        let again = VideoMessageRecorder.directory().appendingPathComponent(UUID().uuidString + ".mp4")
        VideoMessageRetry.underCap(written, cap: VideoMessageSession.cap, into: again) { [weak self] result in
            guard let self = self else {
                return
            }
            guard case .success(let file) = result, let outgoing = VideoMessageOutgoing.make(from: file) else {
                if case .success(let file) = result {
                    try? FileManager.default.removeItem(at: file.url)
                }
                self.sayFailed()
                done?(nil)
                return
            }
            self.lastEnd = after
            if after == .send {
                self.send(outgoing)
            }
            else {
                self.showPreview(outgoing)
            }
            done?(after)
        }
    }

    /// The cap a circle is made under; the tests put a lower one to reach the encode once more.
    static var cap: Int64 = VideoMessage.Limits.capBytes

    /// Leaving the conversation: a recording is cancelled and a preview deleted; nothing goes, and no focus moves.
    func tearDown() {
        recordingFrames.stop()
        recorder?.cancel()
        recorder = nil
        takeDown(recordingView, leaving: true)
        recordingView = nil
        dismissPreview(discard: true, leaving: true)
    }

    // MARK: - The preview

    private func showPreview(_ outgoing: VideoMessageOutgoing) {
        dismissPreview(discard: true)
        pending = outgoing
        let view = VideoMessagePreviewView(path: outgoing.path)
        view.onSend = { [weak self] in
            self?.sendPreview()
        }
        view.onDelete = { [weak self] in
            self?.dismissPreview(discard: true)
        }
        show(view)
        previewView = view
        view.play()
        // KHANDAQ (APP-13 i22): the preview of a locked circle hides the conversation under it too, a focus in it going
        // to Send.
        hideUnder(view, focusGoesTo: view.sendButton)
        // KHANDAQ (APP-13 i21, docs/SPOKEN.md section 5): Send takes the focus Stop held, which the bar gave back to
        // the camera button as it went (ChatInputView.giveTheRecordButtonsFocus).
        (field as? ChatInputView)?.giveTheRecordButtonsFocus(to: view.sendButton)
    }

    /// Send on the preview.
    func sendPreview() {
        guard let outgoing = pending else {
            return
        }
        pending = nil
        dismissPreview(discard: false)
        send(outgoing)
    }

    /// Delete on the preview asks nothing: recording again is as easy.
    func dismissPreview(discard: Bool, leaving: Bool = false) {
        previewView?.stop()
        takeDown(previewView, leaving: leaving)
        previewView = nil
        if discard {
            pending?.discard()
            pending = nil
        }
    }

    // MARK: - Words and views

    private func sayFailed() {
        guard let host = host else {
            return
        }
        AirToast.show(String(localized: "video_message_failed"), in: host, above: field)
    }

    /// The live circle or the preview over the conversation, above the field. KHANDAQ (APP-13 i21, docs/SPOKEN.md
    /// section 5): with no change of the screen, which took VoiceOver's focus into the view from where the person's
    /// action had put it: the field gives Stop the camera button's focus as the circle locks, and Send as the preview
    /// comes (ChatInputView.focusStop, giveTheRecordButtonsFocus), as Android's overlay does. KHANDAQ (APP-13 i23): the
    /// screen round it as Android's, all of the content under the overlay but the field (cover).
    private func show(_ view: UIView) {
        guard let host = host else {
            return
        }
        var frame = host.bounds
        if let field = field, field.window != nil, field.isDescendant(of: host) {
            frame.size.height = max(0, field.convert(field.bounds, to: host).minY)
        }
        view.frame = frame
        view.autoresizingMask = [.flexibleWidth]
        if let field = field, field.superview === host {
            host.insertSubview(view, belowSubview: field)
        }
        else {
            host.addSubview(view)
        }
        cover(view, in: host)
    }

    /// KHANDAQ (APP-13 i23, docs/SPOKEN.md section 5): the screen round `overlay`, just put into `host`, as all of the
    /// content goes under Android's overlay (CircleOverlay, APP-13 a7). The field rises over the whole conversation and
    /// the overlay comes right under it, so that the field alone stands over the dimming: what the conversation draws
    /// over the field's place, its strips, its tray, its reply and its jumps, goes under it with the log (and, from the
    /// lock, out of the reading, hideUnder). No scroll view under it scrolls to its top at a tap of the status bar, as
    /// Android has no such tap. The header's bar goes under a dimming of its own while the conversation is on the
    /// screen (coverTheBar). VoiceOver's escape on the field, the live circle or the preview goes back (goBack). Each
    /// as it was is kept and given back as the overlay goes (uncover).
    private func cover(_ overlay: UIView, in host: UIView) {
        let first = covered == nil
        if first {
            var cover = Covered()
            if let navigation = presenter?.navigationController, !navigation.isNavigationBarHidden {
                cover.bar = navigation.navigationBar
            }
            if let field = field, field.superview === host,
               let index = host.subviews.firstIndex(where: { $0 === field }) {
                cover.field = field
                cover.overField = host.subviews[(index + 1)...].map { view -> () -> UIView? in
                    return { [weak view] in view }
                }
            }
            covered = cover
        }
        if let field = covered?.field, field.superview === host {
            host.bringSubview(toFront: overlay)
            host.bringSubview(toFront: field)
        }
        if first, let index = host.subviews.firstIndex(where: { $0 === overlay }) {
            for case let scroll as UIScrollView in host.subviews[..<index] {
                covered?.scrollsToTop.append((view: scroll, was: scroll.scrollsToTop))
                scroll.scrollsToTop = false
            }
        }
        let escape = { [weak self] () -> Bool in
            return self?.goBack() ?? false
        }
        (field as? ChatInputView)?.escapeOfTheOverlay = escape
        if let view = overlay as? VideoMessageOverlayView {
            view.onEscape = escape
            view.onWindow = { [weak self] onScreen in
                self?.barOnTheScreen(onScreen)
            }
        }
        if overlay.window != nil {
            coverTheBar()
        }
    }

    /// KHANDAQ (APP-13 i23): the screen round an overlay as the overlay found it.
    private struct Covered {
        /// The field raised over the conversation, and the views that stood over it, nearest first.
        weak var field: UIView?
        var overField: [() -> UIView?] = []
        /// Each scroll view under the overlay, with its scroll to the top at a tap of the status bar.
        var scrollsToTop: [(view: UIScrollView, was: Bool)] = []
        /// The header's bar of the conversation's navigation, under `barDimming` while the conversation is on the
        /// screen, its touch held by the dimming (KhandaqNavigationBar.holdTouch).
        weak var bar: UINavigationBar?
        var barDimming: UIView?
        /// The conversation under the overlay left the reading (hideUnder): the bar under its dimming leaves it too,
        /// its own value kept in `barWasHidden` while it is out (readTheBar).
        var barOutOfReading = false
        var barWasHidden: Bool?
    }

    /// The overlay came onto the window or left it, with the conversation's screen: the bar of the navigation, which
    /// every screen of it shares, is under the dimming only while the conversation is on the screen, so that a screen
    /// the conversation goes back to, or one that comes over it, has its own bar as ever.
    private func barOnTheScreen(_ onScreen: Bool) {
        if onScreen {
            coverTheBar()
        }
        else {
            uncoverTheBar()
        }
    }

    /// The header's bar under a dimming of the overlay's colour, its frame the bar's as the bar turns or changes its
    /// height, with no touch, as Android's toolbar stands under its overlay; out of the reading once the conversation
    /// is (hideUnder). The dimming takes a touch over the bar and holds the bar's own (KhandaqNavigationBar.holdTouch),
    /// whatever order the views of the navigation stand in; the bar's isUserInteractionEnabled is UIKit's, which had
    /// given it back after a swipe back given up, the dimming still standing.
    private func coverTheBar() {
        guard let bar = covered?.bar, covered?.barDimming == nil, let container = bar.superview else {
            return
        }
        let dimming = UIView()
        dimming.backgroundColor = KQColor.scrim
        dimming.accessibilityIdentifier = "air.chat.circle.header-dimming"
        dimming.translatesAutoresizingMaskIntoConstraints = false
        container.insertSubview(dimming, aboveSubview: bar)
        NSLayoutConstraint.activate([
            dimming.leadingAnchor.constraint(equalTo: bar.leadingAnchor),
            dimming.trailingAnchor.constraint(equalTo: bar.trailingAnchor),
            dimming.topAnchor.constraint(equalTo: bar.topAnchor),
            dimming.bottomAnchor.constraint(equalTo: bar.bottomAnchor),
        ])
        covered?.barDimming = dimming
        (bar as? KhandaqNavigationBar)?.holdTouch(by: dimming)
        if covered?.barOutOfReading == true {
            readTheBar(false)
        }
    }

    /// The header's bar as it was: no dimming, its touch and its reading back.
    private func uncoverTheBar() {
        guard let dimming = covered?.barDimming else {
            return
        }
        (covered?.bar as? KhandaqNavigationBar)?.letTouch(by: dimming)
        dimming.removeFromSuperview()
        covered?.barDimming = nil
        readTheBar(true)
    }

    /// The header's bar out of what VoiceOver reads, its own value kept, or back with it.
    private func readTheBar(_ read: Bool) {
        guard let bar = covered?.bar else {
            return
        }
        if !read, covered?.barWasHidden == nil {
            covered?.barWasHidden = bar.accessibilityElementsHidden
            bar.accessibilityElementsHidden = true
        }
        else if read, let was = covered?.barWasHidden {
            bar.accessibilityElementsHidden = was
            covered?.barWasHidden = nil
        }
    }

    /// The screen round the overlay as it was, as the overlay goes: the bar, the scroll to the top of each scroll view,
    /// the field in its place among the conversation's views, and no escape of the overlay.
    private func uncover() {
        uncoverTheBar()
        guard let cover = covered else {
            return
        }
        covered = nil
        cover.scrollsToTop.forEach { $0.view.scrollsToTop = $0.was }
        if let field = cover.field, let host = field.superview,
           let over = cover.overField.lazy.compactMap({ $0() }).first(where: { $0.superview === host }) {
            host.insertSubview(field, belowSubview: over)
        }
        (field as? ChatInputView)?.escapeOfTheOverlay = nil
    }

    /// KHANDAQ (APP-13 i23, docs/SPOKEN.md section 5): VoiceOver's escape while an overlay stands does what the way
    /// back does, as TalkBack's Back does on Android: the conversation goes, and the circle with it (its
    /// viewDidDisappear ends a recording, APP-13 i24; a preview goes with its session). Nothing, and false, where there
    /// is no way back.
    private func goBack() -> Bool {
        guard let presenter = presenter, let navigation = presenter.navigationController,
              navigation.topViewController === presenter, navigation.viewControllers.count > 1 else {
            return false
        }
        _ = navigation.popViewController(animated: true)
        return true
    }

    /// KHANDAQ (APP-13 i18, docs/SPOKEN.md section 5): a screen reader's focus in the overlay, on the live circle's
    /// Switch camera or on the preview, comes back to the camera button of the field as the overlay goes, as Android's
    /// does; a focus elsewhere stays, and the session's tearDown (`leaving`) moves none.
    private func takeDown(_ view: UIView?, leaving: Bool = false) {
        guard let view = view else {
            return
        }
        let focused = !leaving && view.superview != nil && VideoMessageSession.holdsFocus(view)
        view.removeFromSuperview()
        // KHANDAQ (APP-13 i22): the conversation under it is read again as it goes, before a focus moves.
        showUnder()
        // KHANDAQ (APP-13 i23): and the screen round it is as it was.
        uncover()
        if focused {
            (field as? ChatInputView)?.focusTheRecordButton()
        }
    }

    /// KHANDAQ (APP-13 i22, docs/SPOKEN.md section 5): as a circle locks, the conversation under its overlay leaves
    /// what VoiceOver reads while the overlay stands, as it leaves the eye under the overlay's dimming, as Android's
    /// does from the lock (APP-13 a7): each view under `overlay` in the conversation's view, the log and what is drawn
    /// with it there, is accessibilityElementsHidden, with the value it had kept. A focus in it goes to `target` first,
    /// Stop of the field's bar or Send of the preview, as a view out of the reading holds no focus. Only the field
    /// stands over the overlay (show, APP-13 i23), and stays read as it stays seen; the header's bar under its dimming
    /// leaves the reading with the conversation, and a focus on it goes to `target` too. A second call changes nothing;
    /// a held circle leaves the conversation read: the finger holds the camera button.
    private func hideUnder(_ overlay: UIView, focusGoesTo target: UIView?) {
        guard hiddenUnder.isEmpty, let host = overlay.superview,
              let index = host.subviews.firstIndex(where: { $0 === overlay }) else {
            return
        }
        let under = Array(host.subviews[..<index])
        var covers: [UIView] = under
        if let bar = covered?.bar {
            covers.append(bar)
        }
        let focusWasUnder = VideoMessageSession.focusStands(in: covers)
        hiddenUnder = under.map { (view: $0, wasHidden: $0.accessibilityElementsHidden) }
        under.forEach { $0.accessibilityElementsHidden = true }
        covered?.barOutOfReading = true
        if covered?.barDimming != nil {
            readTheBar(false)
        }
        if focusWasUnder, let target = target {
            ChatInputView.post(UIAccessibilityLayoutChangedNotification, target)
        }
    }

    /// The conversation under the overlay back in what VoiceOver reads, each view with the value it had (APP-13 i22).
    private func showUnder() {
        hiddenUnder.forEach { $0.view.accessibilityElementsHidden = $0.wasHidden }
        hiddenUnder.removeAll()
    }

    /// Whether VoiceOver's focus stands in one of `views`: on one, on a view in one, or on an element a view in one
    /// holds (UIAccessibilityElement, as a row of the log read as several parts has), by its containers.
    private static func focusStands(in views: [UIView]) -> Bool {
        var element = ChatInputView.focusedElement()
        for _ in 0..<8 {
            guard let next = element else {
                return false
            }
            if let view = next as? UIView {
                return views.contains { view.isDescendant(of: $0) }
            }
            element = (next as? UIAccessibilityElement)?.accessibilityContainer
        }
        return false
    }

    /// Whether a screen reader's focus stands on `view` or on a view in it (ChatInputView.isFocused).
    private static func holdsFocus(_ view: UIView) -> Bool {
        return ChatInputView.isFocused(view) || view.subviews.contains { holdsFocus($0) }
    }
}

/// KHANDAQ (redesign v2, C04; Android b0be0b1a4): a button of a circle's recording in the look of the kit's icon button
/// (.ib; AirIconButton, Android's Widget.KQ.Air.IconButton), as no mockup draws a circle's recording: its glyph in the
/// button's ink and nothing under it at rest, the selected ground and the ink while pressed, at 40 percent while it
/// waits. Over the dimmed conversation (`onMedia`, the circle's own buttons) it is the kit's icon button over media
/// (.km-pop .ib): white, on the media control's ground while pressed. A UIButton, as the bar's and the circle's buttons
/// were, so what they do and what a screen reader says of them stay. `iconLook` off (as it starts) leaves it as its
/// owner draws it: the bar's Send and Cancel of a voice note keep their plate and their words.
final class VideoMessageIconButton: UIButton {
    var iconLook = false {
        didSet {
            refresh()
        }
    }

    var onMedia = false {
        didSet {
            refresh()
        }
    }

    override var isHighlighted: Bool {
        didSet {
            refresh()
        }
    }

    override var isEnabled: Bool {
        didSet {
            refresh()
        }
    }

    /// Stop of a circle, the glyph Android draws (circle_ic_stop): a rounded square of the line icons' weight, 12 of
    /// the 24 of an icon with its corners at 2.5, drawn at `side`, tinted where it is shown.
    static func stopGlyph(side: CGFloat = KQSize.icon) -> UIImage {
        let scale = side / 24
        return UIGraphicsImageRenderer(size: CGSize(width: side, height: side)).image { _ in
            let box = CGRect(x: 6 * scale, y: 6 * scale, width: 12 * scale, height: 12 * scale)
            let square = UIBezierPath(roundedRect: box, cornerRadius: 2.5 * scale)
            square.lineWidth = KQStroke.icon * scale
            square.lineCapStyle = .round
            square.lineJoinStyle = .round
            KQColor.ink.setStroke()
            square.stroke()
        }.withRenderingMode(.alwaysTemplate)
    }

    private func refresh() {
        guard iconLook else {
            return
        }
        layer.cornerRadius = KQRadius.control
        if onMedia {
            backgroundColor = isHighlighted ? KQColor.mediaControl : .clear
            tintColor = KQColor.fixedWhite
        }
        else {
            backgroundColor = isHighlighted ? KQColor.selected : .clear
            tintColor = isHighlighted ? KQColor.ink : KQColor.ink2
        }
        alpha = isEnabled ? 1 : 0.4
    }
}

/// KHANDAQ (APP-13 i23, docs/SPOKEN.md section 5): the live circle or the preview as an overlay of the session, which
/// tells it what VoiceOver's escape on it does and hears when it comes onto the window or leaves it (cover).
protocol VideoMessageOverlayView: AnyObject {
    var onEscape: (() -> Bool)? { get set }
    var onWindow: ((Bool) -> Void)? { get set }
}

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1): the live circle while a circle records: the picture in a circle
/// in the middle, as large as fits (at most 320 across) over the dimmed conversation, the ring that fills in a minute in
/// `accent`, 3 wide, and Switch camera. The front camera's picture is mirrored, as a mirror is (the source's layer).
/// KHANDAQ (redesign v2, C04): Switch camera is the kit's icon button over media, the glyph of the call's switch.
final class VideoMessageRecordingView: UIView, VideoMessageOverlayView {
    static let largest: CGFloat = 320

    let circle = UIView()
    let ring = CAShapeLayer()
    let switchButton = VideoMessageIconButton(type: .custom)
    private let source: CALayer
    var onSwitchCamera: (() -> Void)?

    /// How much of the minute is recorded, 0 to 1.
    var progress: CGFloat = 0 {
        didSet {
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            ring.strokeEnd = max(0, min(1, progress))
            CATransaction.commit()
        }
    }

    /// Locked: the hands are free; Switch camera stays.
    var locked = false
    /// KHANDAQ (APP-13 i23): VoiceOver's escape on the live circle, on Switch camera: the way back of the session.
    var onEscape: (() -> Bool)?
    /// KHANDAQ (APP-13 i23): the view came onto the window or left it, with the conversation's screen.
    var onWindow: ((Bool) -> Void)?

    init(source: CALayer) {
        self.source = source
        super.init(frame: .zero)
        backgroundColor = KQColor.scrim
        circle.clipsToBounds = true
        circle.backgroundColor = KQColor.fixedBlack
        circle.isAccessibilityElement = false
        circle.layer.addSublayer(source)
        addSubview(circle)
        ring.fillColor = nil
        ring.strokeColor = KQColor.accent.cgColor
        ring.lineWidth = 3
        ring.lineCap = kCALineCapRound
        ring.strokeEnd = 0
        layer.addSublayer(ring)
        switchButton.setImage(AirIcon.image("switch-camera", side: KQSize.icon), for: .normal)
        switchButton.onMedia = true
        switchButton.iconLook = true
        switchButton.accessibilityLabel = String(localized: "video_message_switch_camera")
        switchButton.addTarget(self, action: #selector(VideoMessageRecordingView.switchTapped), for: .touchUpInside)
        addSubview(switchButton)
        accessibilityViewIsModal = false
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The side of the circle in a room of `size`: as large as fits with the margins and Switch camera, at most 320.
    static func side(in size: CGSize) -> CGFloat {
        let margin = KQSpace.x24
        let below = KQSize.targetIos + KQSpace.x16
        return max(0, min(largest, size.width - 2 * margin, size.height - 2 * margin - below))
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let side = VideoMessageRecordingView.side(in: bounds.size)
        let below = KQSize.targetIos + KQSpace.x16
        let top = max(KQSpace.x24, (bounds.height - side - below) / 2)
        circle.frame = CGRect(x: (bounds.width - side) / 2, y: top, width: side, height: side)
        circle.layer.cornerRadius = side / 2
        source.frame = circle.bounds
        let gap: CGFloat = KQSpace.x4
        ring.frame = circle.frame.insetBy(dx: -gap - ring.lineWidth, dy: -gap - ring.lineWidth)
        let radius = ring.frame.width / 2 - ring.lineWidth / 2
        ring.path = UIBezierPath(arcCenter: CGPoint(x: ring.frame.width / 2, y: ring.frame.height / 2), radius: radius,
                                 startAngle: -CGFloat.pi / 2, endAngle: 3 * CGFloat.pi / 2, clockwise: true).cgPath
        let button = KQSize.targetIos
        switchButton.frame = CGRect(x: (bounds.width - button) / 2, y: circle.frame.maxY + KQSpace.x16, width: button, height: button)
    }

    @objc private func switchTapped() {
        onSwitchCamera?()
    }

    override func accessibilityPerformEscape() -> Bool {
        if let escape = onEscape, escape() {
            return true
        }
        return super.accessibilityPerformEscape()
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        onWindow?(window != nil)
    }
}

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1): the preview of a locked recording: the circle plays with sound,
/// looping, in the middle of the screen; Send and Delete. Nothing goes until Send. KHANDAQ (redesign v2, C04; Android
/// b0be0b1a4): Delete is the kit's icon button over media (it was white on the danger fill); Send keeps its plate.
/// KHANDAQ (task 47): a tap on the circle pauses it where it stands, and the next plays it on from there.
final class VideoMessagePreviewView: UIView, VideoMessageOverlayView {
    let circle = VideoMessagePreviewCircle()
    let sendButton = UIButton(type: .custom)
    let deleteButton = VideoMessageIconButton(type: .custom)
    private let playerLayer = AVPlayerLayer()
    private(set) var player: AVQueuePlayer?
    private var looper: AVPlayerLooper?
    /// KHANDAQ (APP-13 i25): the player's rate, which the circle's name follows (sayCircle).
    private var rateObservation: NSKeyValueObservation?
    private let path: String
    /// Paused by a tap on the circle: back on the screen it stays paused until the next tap.
    private(set) var pausedByTap = false
    var onSend: (() -> Void)?
    var onDelete: (() -> Void)?
    /// KHANDAQ (APP-13 i23): VoiceOver's escape on the preview: the way back of the session.
    var onEscape: (() -> Bool)?
    /// KHANDAQ (APP-13 i23): the view came onto the window or left it, with the conversation's screen.
    var onWindow: ((Bool) -> Void)?

    init(path: String) {
        self.path = path
        super.init(frame: .zero)
        backgroundColor = KQColor.scrim
        circle.clipsToBounds = true
        circle.backgroundColor = KQColor.fixedBlack
        playerLayer.videoGravity = .resizeAspectFill
        circle.layer.addSublayer(playerLayer)
        addSubview(circle)
        // To VoiceOver the circle is a button that says what it does, in the words of a circle in the log: Pause, or
        // Play the video; its double tap is the tap.
        circle.isAccessibilityElement = true
        circle.accessibilityTraits = UIAccessibilityTraitButton
        circle.accessibilityIdentifier = "air.chat.recording.preview.circle"
        circle.onActivate = { [weak self] in
            self?.togglePause()
        }
        circle.addGestureRecognizer(UITapGestureRecognizer(target: self,
                                                           action: #selector(VideoMessagePreviewView.circleTapped)))
        sayCircle()

        deleteButton.setImage(AirIcon.image("trash", side: KQSize.icon), for: .normal)
        deleteButton.onMedia = true
        deleteButton.iconLook = true
        deleteButton.accessibilityLabel = String(localized: "alert_delete")
        deleteButton.addTarget(self, action: #selector(VideoMessagePreviewView.deleteTapped), for: .touchUpInside)
        addSubview(deleteButton)

        sendButton.setImage(AirIcon.image("arrow-up", side: KQSize.icon), for: .normal)
        sendButton.tintColor = KQColor.onInk
        sendButton.backgroundColor = KQColor.accent
        sendButton.accessibilityLabel = String(localized: "chat_send_button")
        sendButton.addTarget(self, action: #selector(VideoMessagePreviewView.sendTapped), for: .touchUpInside)
        addSubview(sendButton)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// With sound, looping, as the voice note's player plays.
    func play() {
        let session = AVAudioSession.sharedInstance()
        if (try? session.setCategory(AVAudioSessionCategoryPlayback, with: [.allowBluetoothA2DP])) == nil {
            try? session.setCategory(AVAudioSessionCategoryPlayback)
        }
        try? session.setActive(true)
        let player = AVQueuePlayer()
        player.isMuted = false
        player.volume = VideoCirclePlayer.soundVolume
        looper = AVPlayerLooper(player: player, templateItem: AVPlayerItem(url: URL(fileURLWithPath: path)))
        playerLayer.player = player
        self.player = player
        pausedByTap = false
        // KHANDAQ (APP-13 i25, docs/SPOKEN.md section 5): the circle's name says what the player does, whoever paused
        // it: iOS pauses a video seen on the screen as the app goes to the background, where it said Pause still.
        rateObservation = player.observe(\.rate) { [weak self] _, _ in
            DispatchQueue.main.async {
                self?.sayCircle()
            }
        }
        player.play()
        sayCircle()
    }

    func stop() {
        rateObservation?.invalidate()
        rateObservation = nil
        player?.pause()
        looper?.disableLooping()
        looper = nil
        playerLayer.player = nil
        player = nil
        pausedByTap = false
        sayCircle()
    }

    /// A tap on the circle: it pauses where it stands, or plays on from there. KHANDAQ (APP-13 i25): by what the player
    /// does, so that a player iOS paused plays at the first tap.
    func togglePause() {
        guard let player = player else {
            return
        }
        pausedByTap = isPlaying
        if pausedByTap {
            player.pause()
        }
        else {
            player.play()
        }
        sayCircle()
    }

    /// KHANDAQ (APP-13 i25, docs/SPOKEN.md section 5): a call's screen came over the app: the preview pauses as a tap
    /// pauses it, its sound off from then on, and stays with its Send and Delete; the file keeps its sound.
    func holdForCall() {
        guard let player = player else {
            return
        }
        pausedByTap = true
        player.pause()
        player.isMuted = true
        sayCircle()
    }

    /// Whether the player plays, or waits to play on: its rate, which a pause sets to 0 at once, whoever paused it.
    private var isPlaying: Bool {
        return (player?.rate ?? 0) != 0
    }

    private func sayCircle() {
        circle.accessibilityLabel = String(localized: isPlaying ? "air_voice_pause" : "air_media_play_video")
    }

    /// The tap on the circle.
    @objc func circleTapped() {
        togglePause()
    }

    /// Off the screen (another screen over the conversation) it is silent; back on it, it plays on, unless a tap paused
    /// it.
    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window == nil {
            player?.pause()
        }
        else if !pausedByTap {
            player?.play()
        }
        onWindow?(window != nil)
    }

    override func accessibilityPerformEscape() -> Bool {
        if let escape = onEscape, escape() {
            return true
        }
        return super.accessibilityPerformEscape()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let side = VideoMessageRecordingView.side(in: bounds.size)
        let below = KQSize.targetIos + KQSpace.x16
        let top = max(KQSpace.x24, (bounds.height - side - below) / 2)
        circle.frame = CGRect(x: (bounds.width - side) / 2, y: top, width: side, height: side)
        circle.layer.cornerRadius = side / 2
        playerLayer.frame = circle.bounds
        let button = KQSize.targetIos
        let y = circle.frame.maxY + KQSpace.x16
        // Delete at the start, Send at the end, as the field has them.
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        let start = CGRect(x: circle.frame.minX, y: y, width: button, height: button)
        let end = CGRect(x: circle.frame.maxX - button, y: y, width: button, height: button)
        deleteButton.frame = rightToLeft ? end : start
        sendButton.frame = rightToLeft ? start : end
        sendButton.layer.cornerRadius = button / 2
    }

    @objc private func sendTapped() {
        onSend?()
    }

    @objc private func deleteTapped() {
        onDelete?()
    }
}

/// KHANDAQ (task 47): the circle of the preview, which VoiceOver activates as a tap does.
final class VideoMessagePreviewCircle: UIView {
    var onActivate: (() -> Void)?

    override func accessibilityActivate() -> Bool {
        guard let onActivate = onActivate else {
            return false
        }
        onActivate()
        return true
    }
}
