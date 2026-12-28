// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import UIKit
import SnapKit

protocol CallActiveControllerDelegate: class {
    func callActiveController(_ controller: CallActiveController, mute: Bool)
    func callActiveController(_ controller: CallActiveController, speaker: Bool)
    func callActiveController(_ controller: CallActiveController, outgoingVideo: Bool)
    func callActiveControllerDecline(_ controller: CallActiveController)
    func callActiveControllerSwitchCamera(_ controller: CallActiveController)
    /// KHANDAQ (redesign v2, C07; W6): the minimise of the top bar: the call goes on in picture in picture.
    func callActiveControllerMinimise(_ controller: CallActiveController)
}

private struct Constants {
    static let BigCenterContainerTopOffset = 50.0
    static let BigButtonOffset = 30.0

    static let SmallBottomOffset: CGFloat = -KQSpace.x32
}

/// A call that is ringing out or going on (redesign stage 3, E9): the person, "Calling" or the timer in
/// tabular figures, the link, and the row of controls at the bottom with their words: microphone,
/// speaker, camera and end (60 pt circles, redesign v2, C07).
///
/// KHANDAQ (calls stage, 26.11): the video of the other person fills the stage in the shape of its frame
/// (R1); yours stands in a box of the shape of your camera in a corner clear of the head and the row
/// (R2 to R5), which you drag to another corner or tap to swap the two (R6). A call without video
/// gathers the person's tile, the name, the state and the link in the middle (R9).
///
/// KHANDAQ (redesign v2, C07): while the controls show, the stage is a card between the top bar and the
/// row, 10 in from the sides, with the call-tile corners and ground; the head at its top start over a
/// gradient of call-ground; your box inside it with the call-self corners; the switch of the camera at
/// the end of the top bar. Hidden, the stage takes the whole screen as before.
class CallActiveController: CallBaseController {
    /// KHANDAQ (APP-13 i6): what tells VoiceOver where its focus goes after the pictures swap; the tests listen here.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }

    enum State {
        case none
        case reaching
        case active(duration: TimeInterval)
    }

    weak var delegate: CallActiveControllerDelegate?

    var state: State = .none {
        didSet {
            // load view
            _ = view

            switch state {
                case .none:
                    setInfo(nil, isTimer: false)
                    stopCallDurationTimer()
                case .reaching:
                    setInfo(String(localized: "air_call_calling"), isTimer: false)
                    stopCallDurationTimer()
                    notUpShown = true

                    bigVideoButton?.isEnabled = false
                    smallVideoButton?.isEnabled = false
                case .active(let duration):
                    bigVideoButton?.isEnabled = true
                    smallVideoButton?.isEnabled = true

                    // KHANDAQ (#121): drive the on-screen timer from a local 1s tick, synced once to
                    // toxav's callDuration. Previously the label updated only when callDuration changed,
                    // so it froze for a moment whenever a camera (video) toggle made toxav briefly stall
                    // its duration updates. The monotonic systemUptime base keeps it accurate (no drift)
                    // while ticking smoothly through such stalls.
                    if callDurationTimer == nil {
                        callDurationBase = duration
                        callDurationBaseTime = ProcessInfo.processInfo.systemUptime
                        setInfo(AirCallText.duration(duration), isTimer: true)
                        startCallDurationTimer()
                    }
                    callCameUp()
            }
            updatePicture()
        }
    }

    /// KHANDAQ (accessibility A-16, docs/CALL-SPEECH.md, rule 1): this screen comes in the place of `screen`, before
    /// the state of the call (CallCoordinator, as a call that rang is answered). A screen that rang in its window
    /// showed "Incoming call": the call coming up here after it is said, "Connected".
    func takeThePlace(of screen: UIViewController?) {
        if screen is CallIncomingController, screen?.viewIfLoaded?.window != nil {
            notUpShown = true
        }
    }

    // KHANDAQ (CALL-04): the system's picture in picture of this call (AirCallPicture, iOS 15 and later, where the
    // device has it).
    fileprivate var picture: AnyObject?

    /// KHANDAQ (redesign v2, C07; W6, parity with Android): the kit's minimise at the start of the top bar: the call goes
    /// on in picture in picture and the app shows under it (CallCoordinator). No button where picture in picture would
    /// not show the call (a call without video, the setting off, a device without it).
    fileprivate var minimiseButton: UIButton!

    // KHANDAQ (#121): local smooth call-duration timer (see the .active state case).
    fileprivate var callDurationTimer: Timer?
    fileprivate var callDurationBase: TimeInterval = 0
    fileprivate var callDurationBaseTime: TimeInterval = 0

    /// KHANDAQ (accessibility A-16, docs/CALL-SPEECH.md, rule 1): the words of a call not yet up stood on the screen
    /// since the call was last up: "Calling" here, or "Incoming call" on the screen this one took the place of. The
    /// call coming up after them is said once, "Connected"; a screen opened with the call already up says nothing.
    fileprivate var notUpShown = false
    /// UIKit has told this screen it came on the screen (viewDidAppear).
    fileprivate var appeared = false
    /// "Connected" waits for this screen to come, as it takes the place of the screen that rang (rule 6: it goes as
    /// the screen ends).
    fileprivate var connectedWaits = false
    /// The screen ends (prepareForRemoval): it says nothing more.
    fileprivate var ended = false

    /// KHANDAQ (CALL-04): picture in picture shows the person as the call screen does.
    override var person: AirCallPerson? {
        didSet {
            updatePicture()
        }
    }

    /// KHANDAQ (SEC-05): and the name the screen shows.
    override var callerName: String {
        didSet {
            updatePicture()
        }
    }

    var mute: Bool = false {
        didSet {
            bigMuteButton?.isSelected = mute
            smallMuteButton?.isSelected = mute
        }
    }

    var speaker: Bool = false {
        didSet {
            bigSpeakerButton?.isSelected = speaker
            smallSpeakerButton?.isSelected = speaker
        }
    }

    var outgoingVideo: Bool = false {
        didSet {
            bigVideoButton?.isSelected = outgoingVideo
            smallVideoButton?.isSelected = outgoingVideo
            // KHANDAQ (calls stage, 26.11): the coordinator sets this with every update of the call, which
            // is also when the camera may have told its format or its turn.
            refreshOwnFrame()
            if outgoingVideo != oldValue {
                updateStage()
                updatePicture()
            }
        }
    }

    var videoFeed: UIView? {
        didSet {
            if oldValue === videoFeed {
                return
            }

            // KHANDAQ (calls stage, 26.11): the feed takes its place in a slot that keeps the shape of its
            // frames (R1); it was pinned to the edges of the screen and drew them aspect-fit. CALL-04: while
            // picture in picture shows the call, the feed is its.
            if !showFeedInPicture(videoFeed) {
                remoteSlot.show(videoFeed)
            }
            updateStage()
            updatePicture()
            if isViewLoaded {
                updateViewsWithTraitCollection(self.traitCollection)
            }
        }
    }

    var videoPreviewLayer: CALayer? {
        didSet {
            if oldValue === videoPreviewLayer {
                return
            }

            // KHANDAQ (calls stage, 26.11): your camera covers its box, cropped, never stretched (R2);
            // the preview's own gravity put bars inside the box.
            (videoPreviewLayer as? AVCaptureVideoPreviewLayer)?.videoGravity = .resizeAspectFill
            ownSlot.show(layer: videoPreviewLayer)
            refreshOwnFrame()
            updateStage()
            if isViewLoaded {
                updateViewsWithTraitCollection(self.traitCollection)
            }
        }
    }

    fileprivate var showControls = true {
        didSet {
            applyControlsOffset()

            toggleTopContainer(hidden: !showControls)

            UIView.animate(withDuration: KQMotion.duration(KQMotion.layout), animations: { [unowned self] in
                self.view.layoutIfNeeded()
            })
        }
    }

    // KHANDAQ (calls stage, 26.11): the two videos, each in its slot; which one is the stage and which
    // the box follows `swapped` (R6).
    fileprivate let remoteSlot = AirCallVideoSlot()
    fileprivate let ownSlot = AirCallVideoSlot()
    /// Task 55: the level of your camera's preview (AirCallPreviewLevel), with the camera and layer it was made for.
    fileprivate var previewLevel: (camera: String, layer: CALayer, level: AirCallPreviewLevel)?
    fileprivate var swapped = false
    /// The corner the box was last let go in; nil until then, bottom trailing.
    fileprivate var ownCorner: AirCallStage.Corner?
    fileprivate var draggingBox = false
    fileprivate var snapAnimator: UIViewPropertyAnimator?
    fileprivate var controlsTap: UITapGestureRecognizer!
    fileprivate var switchCameraButton: UIButton!
    /// C07: the ground of the video card, under the videos, and the gradient under the head on it.
    fileprivate let cardGround = UIView()
    fileprivate let headGround = AirCallHeadGround()

    fileprivate var bigContainerView: UIView!
    fileprivate var bigCenterContainer: UIView!
    fileprivate var bigMuteButton: CallButton?
    fileprivate var bigSpeakerButton: CallButton?
    fileprivate var bigVideoButton: CallButton?
    fileprivate var bigDeclineButton: CallButton?

    fileprivate var smallContainerViewBottomConstraint: Constraint!

    // KHANDAQ (remote-video diagnostic): tiny line under the timer showing incoming-frame count and
    // the video flags, so a screenshot of a broken video call pinpoints where the chain breaks.
    fileprivate var debugLabel: UILabel!
    var debugVideoInfo: String = "" {
        didSet {
            _ = view
            // KHANDAQ (calls stage, 26.11): never on the screen of a release build, whatever it is sent
            // (R10); UserDefaultsManager.DebugMode already keeps it empty there.
            #if DEBUG
            debugLabel?.text = debugVideoInfo
            #endif
            debugLabel?.isHidden = debugLabel?.text?.isEmpty ?? true
        }
    }

    fileprivate var smallContainerView: UIView!
    /// C07: the controls of the row in their order, and its two lines: all on the first, or two to a line at the
    /// large text sizes (AirCallStage.controlsInTwoRows).
    fileprivate var rowControls: [AirCallControl] = []
    fileprivate var controlLines: [UIStackView] = []
    fileprivate(set) var controlsInTwoRows = false
    fileprivate var smallMuteButton: CallButton?
    fileprivate var smallSpeakerButton: CallButton?
    fileprivate var smallVideoButton: CallButton?
    fileprivate var smallDeclineButton: CallButton?

    override init(theme: Theme, callerName: String) {
        super.init(theme: theme, callerName: callerName)

        // KHANDAQ (calls stage, 26.11): the camera says its format once it runs and when it changes;
        // the box takes the new shape (R2). Task 23: the preview is turned again as the screen stands
        // whenever its camera may have started over or something may have turned it: back from the
        // background, after an interruption, a new camera.
        let center = NotificationCenter.default
        for name in [NSNotification.Name.AVCaptureSessionDidStartRunning,
                     NSNotification.Name.AVCaptureSessionInterruptionEnded,
                     NSNotification.Name.AVCaptureInputPortFormatDescriptionDidChange,
                     NSNotification.Name.UIDeviceOrientationDidChange,
                     NSNotification.Name.UIApplicationDidBecomeActive] {
            center.addObserver(self, selector: #selector(CallActiveController.cameraMayHaveChanged), name: name, object: nil)
        }
        // KHANDAQ (CALL-04): the lock and the setting read again as Khandaq leaves the screen.
        center.addObserver(self, selector: #selector(CallActiveController.updatePicture),
                           name: NSNotification.Name.UIApplicationWillResignActive, object: nil)
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        callDurationTimer?.invalidate()
        NotificationCenter.default.removeObserver(self)
    }

    override func loadView() {
        super.loadView()

        createStage()
        createGestureRecognizers()
        createBigViews()
        createSmallViews()
        installConstraints()
        createDebugLabel()

        view.bringSubview(toFront: topContainer)
        view.bringSubview(toFront: debugLabel)

        setButtonsInitValues()

        updateViewsWithTraitCollection(self.traitCollection)
        updateStage()
        createPicture()
    }

    override func willTransition(to newCollection: UITraitCollection, with coordinator: UIViewControllerTransitionCoordinator) {
        updateViewsWithTraitCollection(newCollection)
        showControls = true
    }

    override func viewWillTransition(to size: CGSize, with coordinator: UIViewControllerTransitionCoordinator) {
        super.viewWillTransition(to: size, with: coordinator)
        // Task 23: the screen turned; once it stands, the preview and the box stand with it.
        coordinator.animate(alongsideTransition: nil) { [weak self] _ in
            self?.refreshOwnFrame()
        }
    }

    override func viewSafeAreaInsetsDidChange() {
        super.viewSafeAreaInsetsDidChange()
        // Hidden, the row and the head stay just past the safe edges, wherever those are now.
        if !showControls {
            applyControlsOffset()
            toggleTopContainer(hidden: true)
        }
    }

    override func viewWillLayoutSubviews() {
        super.viewWillLayoutSubviews()
        applyControlsArrangement()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        layoutStage()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        appeared = true
        // KHANDAQ (accessibility A-16, docs/CALL-SPEECH.md): the screen in the place of the one that rang has come:
        // "Connected", after what VoiceOver says of it.
        if connectedWaits {
            connectedWaits = false
            sayConnected()
        }
    }

    override func prepareForRemoval() {
        super.prepareForRemoval()

        // KHANDAQ (accessibility A-16, docs/CALL-SPEECH.md, rule 6): nothing of "Connected" outlives the screen.
        ended = true
        connectedWaits = false
        stopCallDurationTimer()
        endPicture()
        bigMuteButton?.isEnabled = false
        bigSpeakerButton?.isEnabled = false
        bigVideoButton?.isEnabled = false
        bigDeclineButton?.isEnabled = false

        smallMuteButton?.isEnabled = false
        smallSpeakerButton?.isEnabled = false
        smallVideoButton?.isEnabled = false
        smallDeclineButton?.isEnabled = false
    }
}

// MARK: Picture in picture (CALL-04)
extension CallActiveController {
    /// The call as the rule of docs/CALL-ON-TOP.md section 2 reads it: ours rings while it reaches them.
    var pictureCall: AirCallOnTop.Call {
        switch state {
            case .none:
                return .none
            case .reaching:
                return .ours
            case .active:
                return .on
        }
    }

    /// What the rule reads now, Khandaq out of the screen: picture in picture only starts from the background.
    var pictureScene: AirCallOnTop.Scene {
        return AirCallOnTop.Scene(call: pictureCall,
                                  video: videoFeed != nil || outgoingVideo,
                                  appInFront: false,
                                  locked: AirCallOnTop.locked,
                                  enabled: AirCallOnTop.enabled(),
                                  systemCan: AirCallOnTop.systemCan)
    }

    /// The call screen's picture in picture: nil where the device has none.
    @available(iOS 15.0, *)
    var callPicture: AirCallPicture? {
        return picture as? AirCallPicture
    }

    /// Whether picture in picture shows the call now.
    var pictureShown: Bool {
        if #available(iOS 15.0, *) {
            return (picture as? AirCallPicture)?.isActive ?? false
        }
        return false
    }

    fileprivate func createPicture() {
        guard #available(iOS 15.0, *), picture == nil, AirCallOnTop.systemCan else {
            return
        }
        let source: UIView = view
        let callPicture = AirCallPicture(makeController: { AirCallPicture.makeController(source, $0) })
        callPicture.takeFeed = { [weak self] in
            guard let strongSelf = self, let feed = strongSelf.videoFeed else {
                return nil
            }
            strongSelf.remoteSlot.show(nil)
            return feed
        }
        callPicture.giveFeedBack = { [weak self] _ in
            guard let strongSelf = self else {
                return
            }
            // The feed of now: it may have gone or come while picture in picture showed the call.
            strongSelf.remoteSlot.show(strongSelf.videoFeed)
            strongSelf.updateStage()
        }
        picture = callPicture
        updatePicture()
    }

    @objc func updatePicture() {
        guard #available(iOS 15.0, *), let callPicture = picture as? AirCallPicture else {
            minimiseButton?.isHidden = true
            return
        }
        callPicture.content.show(person: person, name: callerName, calling: pictureCall == .ours)
        callPicture.scene = pictureScene
        // The minimise only where picture in picture would show the call.
        minimiseButton?.isHidden = !callPicture.shownWhenLeaving
    }

    /// While picture in picture shows the call, a feed that comes or goes is its: true then.
    fileprivate func showFeedInPicture(_ feed: UIView?) -> Bool {
        guard #available(iOS 15.0, *), let callPicture = picture as? AirCallPicture, callPicture.isActive else {
            return false
        }
        callPicture.content.show(feed: feed)
        return true
    }

    fileprivate func endPicture() {
        guard #available(iOS 15.0, *), let callPicture = picture as? AirCallPicture else {
            return
        }
        callPicture.end()
        picture = nil
    }
}

// MARK: Video card (C07)
extension CallActiveController {
    /// The video card: the room between the top bar and the row, inside the safe edges, 10 in from the
    /// sides and 20 above the row; nil in the middle of a call without video. It shows while the controls
    /// do; hidden, the big picture takes the whole screen.
    var videoCard: CGRect? {
        guard isViewLoaded else {
            return nil
        }
        let safe = UIEdgeInsetsInsetRect(view.bounds, view.safeAreaInsets)
        return AirCallStage.videoCard(personInMiddle: centresHead,
                                      zoneLeft: safe.minX,
                                      zoneTop: topBar.frame.maxY,
                                      zoneRight: safe.maxX,
                                      zoneBottom: smallContainerView.frame.minY - AirCallStage.cardGapAboveRow,
                                      inset: AirCallStage.cardInset)
    }
}

// MARK: Actions
extension CallActiveController {
    @objc func tapOnView() {
        // KHANDAQ: the bottom row is now the ONLY layout, so tap-to-hide must stay a video-call
        // feature; otherwise any stray tap during an audio call hides the controls.
        guard videoFeed != nil || videoPreviewLayer != nil else {
            return
        }

        showControls = !showControls
    }

    @objc func muteButtonPressed(_ button: CallButton) {
        mute = !button.isSelected
        delegate?.callActiveController(self, mute: mute)
    }

    @objc func speakerButtonPressed(_ button: CallButton) {
        speaker = !button.isSelected
        delegate?.callActiveController(self, speaker: speaker)
    }

    @objc func videoButtonPressed(_ button: CallButton) {
        outgoingVideo = !button.isSelected
        delegate?.callActiveController(self, outgoingVideo: outgoingVideo)
    }

    @objc func declineButtonPressed() {
        delegate?.callActiveControllerDecline(self)
    }

    @objc func switchCameraButtonPressed() {
        delegate?.callActiveControllerSwitchCamera(self)
        // Task 23: the other camera comes with a new connection to the preview, at its own turn.
        refreshOwnFrame()
    }

    /// R6: a tap on the box swaps the big and the small video; a tap again swaps them back.
    @objc func boxTapped() {
        guard videoFeed != nil, videoPreviewLayer != nil else {
            return
        }
        swapped = !swapped
        updateStage()
    }

    /// KHANDAQ (APP-13 i6, docs/SPOKEN.md section 5, as Android's AirCallStageController.swap): VoiceOver's double tap
    /// on the box swaps the pictures as a tap does, and its focus goes to the box, the other picture now, which says
    /// what it is; the picture tapped is the big one, which VoiceOver does not see. Their video coming or going moves
    /// no focus: only the person's own double tap does.
    func swapForVoiceOver() {
        guard videoFeed != nil, videoPreviewLayer != nil else {
            return
        }
        boxTapped()
        view.layoutIfNeeded()
        if let box = currentBox {
            CallActiveController.post(UIAccessibilityLayoutChangedNotification, box)
        }
    }

    /// R6: the box follows the finger anywhere on the stage and, let go, snaps to the corner nearest to
    /// where its speed carries it.
    @objc func boxPanned(_ pan: UIPanGestureRecognizer) {
        guard let box = pan.view else {
            return
        }
        switch pan.state {
            case .began:
                draggingBox = true
                snapAnimator?.stopAnimation(true)
                snapAnimator = nil
            case .changed:
                let translation = pan.translation(in: view)
                pan.setTranslation(.zero, in: view)
                var frame = box.frame.offsetBy(dx: translation.x, dy: translation.y)
                frame.origin.x = max(view.bounds.minX, min(frame.origin.x, view.bounds.maxX - frame.width))
                frame.origin.y = max(view.bounds.minY, min(frame.origin.y, view.bounds.maxY - frame.height))
                box.frame = frame
            case .ended:
                draggingBox = false
                let corner = AirCallStage.snapCorner(center: box.center, velocity: pan.velocity(in: view), size: box.bounds.size,
                                                     area: ownArea(), obstacles: ownObstacles())
                ownCorner = corner
                settle(box, in: corner)
            case .cancelled, .failed:
                // Task 23: the system took the touch. The swipe home from the bottom edge starts on the box
                // while the controls are hidden; let go there, it threw the box to the top corner of the
                // swipe before the app went to the background. The box goes back to the corner it had.
                draggingBox = false
                settle(box, in: ownCorner ?? .bottomTrailing(rightToLeft: view.effectiveUserInterfaceLayoutDirection == .rightToLeft))
            default:
                break
        }
    }

    /// R6: the box moves to its place in `corner`, with the layout motion unless motion is reduced.
    private func settle(_ box: UIView, in corner: AirCallStage.Corner) {
        let target = AirCallStage.ownRect(size: box.bounds.size, corner: corner, area: ownArea(), obstacles: ownObstacles())
        guard !UIAccessibilityIsReduceMotionEnabled() else {
            box.frame = target
            return
        }
        let animator = UIViewPropertyAnimator(duration: KQMotion.layout, timingParameters: KQMotion.easeOut)
        animator.addAnimations {
            box.frame = target
        }
        animator.startAnimation()
        snapAnimator = animator
    }

    @objc func cameraMayHaveChanged() {
        DispatchQueue.main.async { [weak self] in
            self?.refreshOwnFrame()
        }
    }
}

// MARK: Gestures
extension CallActiveController: UIGestureRecognizerDelegate {
    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        guard let touched = touch.view else {
            return true
        }
        // A tap on a button (the switch of the camera, a control of the row) is the button's.
        if gestureRecognizer is UITapGestureRecognizer && touched is UIControl {
            return false
        }
        // A touch on the box is the box's: it swaps or drags the videos rather than hiding the controls.
        if gestureRecognizer === controlsTap, let box = currentBox {
            return !touched.isDescendant(of: box)
        }
        return true
    }

    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard let slot = gestureRecognizer.view as? AirCallVideoSlot else {
            return true
        }
        // The slot on the stage has nothing to drag or swap.
        return slot === currentBox
    }
}

private extension CallActiveController {
    // KHANDAQ (#121): smooth, drift-free call-duration ticking (see the .active state case).
    func startCallDurationTimer() {
        callDurationTimer?.invalidate()
        callDurationTimer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
            guard let self = self else {
                return
            }
            let elapsed = self.callDurationBase + (ProcessInfo.processInfo.systemUptime - self.callDurationBaseTime)
            self.setInfo(AirCallText.duration(elapsed), isTimer: true)
        }
    }

    func stopCallDurationTimer() {
        callDurationTimer?.invalidate()
        callDurationTimer = nil
    }

    /// KHANDAQ (accessibility A-16, docs/CALL-SPEECH.md): the call is up on this screen. After the words of a call not
    /// yet up it says "Connected" once: at once on a screen in its window; on a screen that has not come yet (the one
    /// in the place of the screen that rang), as it comes. A screen away from its window, as minimised, says it
    /// neither then nor on the return to it.
    func callCameUp() {
        guard notUpShown, !ended else {
            return
        }
        notUpShown = false
        if viewIfLoaded?.window != nil {
            sayConnected()
        }
        else if !appeared {
            connectedWaits = true
        }
    }

    /// "Connected" to VoiceOver, after what it says and never over it, as of a screen that has just come. With a lock
    /// up too: the call screen comes over the lock (docs/DESIGN-spaces.md 9.4).
    func sayConnected() {
        CallActiveController.post(UIAccessibilityAnnouncementNotification,
                                  TheirVideosAskedFor.queued(String(localized: "air_call_connected")))
    }

    func createGestureRecognizers() {
        let tapGR = UITapGestureRecognizer(target: self, action: #selector(CallActiveController.tapOnView))
        tapGR.delegate = self
        view.addGestureRecognizer(tapGR)
        controlsTap = tapGR

        // Either slot can be the box, so both listen; only the box's recognizers begin.
        for slot in [remoteSlot, ownSlot] {
            let pan = UIPanGestureRecognizer(target: self, action: #selector(CallActiveController.boxPanned(_:)))
            pan.delegate = self
            slot.addGestureRecognizer(pan)

            let tap = UITapGestureRecognizer(target: self, action: #selector(CallActiveController.boxTapped))
            tap.delegate = self
            slot.addGestureRecognizer(tap)
        }
    }

    /// KHANDAQ (calls stage, 26.11): the two slots of video, under the head and the controls, and the
    /// switch of the camera. KHANDAQ (redesign v2, C07): on the ground of the video card, the gradient
    /// under the head above them; the switch of the camera at the end of the top bar, the glyph alone in
    /// call-ink, its word to VoiceOver and on a long press at the large text sizes.
    func createStage() {
        remoteSlot.isHidden = true
        ownSlot.isHidden = true
        remoteSlot.accessibilityIdentifier = "air.call.video.remote"
        ownSlot.accessibilityIdentifier = "air.call.video.own"
        // KHANDAQ (APP-13 i6): the box is named to VoiceOver, and its double tap swaps the pictures.
        remoteSlot.spokenName = String(localized: "air_call_their_view")
        ownSlot.spokenName = String(localized: "air_call_self_view")
        for slot in [remoteSlot, ownSlot] {
            slot.onSwap = { [weak self] in
                self?.swapForVoiceOver()
            }
        }
        cardGround.isUserInteractionEnabled = false
        cardGround.backgroundColor = KQColor.callTile
        cardGround.isHidden = true
        headGround.isHidden = true
        view.insertSubview(ownSlot, at: 0)
        view.insertSubview(remoteSlot, at: 0)
        view.insertSubview(cardGround, at: 0)
        view.insertSubview(headGround, aboveSubview: ownSlot)

        let title = String(localized: "air_call_switch_camera")
        let glyph = AirIcon.image("switch-camera", side: KQSize.iconBar)
        switchCameraButton = UIButton(type: .custom)
        switchCameraButton.tintColor = KQColor.callInk
        switchCameraButton.setImage(glyph, for: UIControlState())
        switchCameraButton.accessibilityLabel = title
        switchCameraButton.accessibilityIdentifier = "air.call.switch.camera"
        switchCameraButton.addTarget(self, action: #selector(CallActiveController.switchCameraButtonPressed), for: .touchUpInside)
        switchCameraButton.isHidden = true
        AirLargeContent.show(on: switchCameraButton, title: title, image: glyph)
        topBar.endControl = switchCameraButton

        let minimiseTitle = String(localized: "air_call_minimize")
        let minimiseGlyph = AirIcon.image("chevron-down", side: KQSize.iconBar)
        minimiseButton = UIButton(type: .custom)
        minimiseButton.tintColor = KQColor.callInk2
        minimiseButton.setImage(minimiseGlyph, for: UIControlState())
        minimiseButton.accessibilityLabel = minimiseTitle
        minimiseButton.accessibilityIdentifier = "air.call.minimize"
        minimiseButton.addTarget(self, action: #selector(CallActiveController.minimiseButtonPressed), for: .touchUpInside)
        minimiseButton.isHidden = true
        AirLargeContent.show(on: minimiseButton, title: minimiseTitle, image: minimiseGlyph)
        topBar.startControl = minimiseButton
    }

    @objc func minimiseButtonPressed() {
        delegate?.callActiveControllerMinimise(self)
    }

    /// The slot that is the box right now, if any.
    var currentBox: AirCallVideoSlot? {
        return slot(for: placement.box)
    }

    var placement: (stage: AirCallStage.Video?, box: AirCallStage.Video?) {
        return AirCallStage.placement(remote: videoFeed != nil, own: videoPreviewLayer != nil, swapped: swapped)
    }

    func slot(for video: AirCallStage.Video?) -> AirCallVideoSlot? {
        switch video {
            case .some(.remote):
                return remoteSlot
            case .some(.own):
                return ownSlot
            case .none:
                return nil
        }
    }

    /// KHANDAQ (calls stage, 26.11): which video is where, and what the head does about it: over video
    /// it gets its shadow (R8); with no video either way it gathers in the middle with the tile (R9),
    /// and the controls, which only a video call hides, come back.
    func updateStage() {
        guard isViewLoaded else {
            return
        }
        let remote = videoFeed != nil
        let own = videoPreviewLayer != nil
        if !(remote && own) {
            swapped = false
        }
        let noVideo = !remote && !own && !outgoingVideo
        centresHead = noVideo
        headOverVideo = placement.stage != nil
        if !remote && !own && !showControls {
            showControls = true
        }
        view.setNeedsLayout()
    }

    /// R2: the shape of your camera as its preview shows it, read again whenever it may have changed.
    func refreshOwnFrame() {
        if updateOwnFrame(), isViewLoaded {
            view.setNeedsLayout()
        }
    }

    /// Task 23: your preview turned as the screen stands, whatever turned it since (objcTox turned it by the phone
    /// until task 23), and the shape of the box read from that same turn, so the two never disagree. True when the
    /// shape changed. Task 55: as its camera's level says, where the system gives one (ownPreviewAngle).
    @discardableResult
    func updateOwnFrame() -> Bool {
        var frame: CGSize?
        if let layer = videoPreviewLayer {
            let angle = ownPreviewAngle(of: layer)
            if let preview = layer as? AirCallCameraPreview, let shown = preview.shownRotationAngle, shown != angle {
                preview.turnPreview(to: angle)
                // Task 33: a preview its layer turned stands with its sides swapped (AirCallCamera.place).
                ownSlot.setNeedsLayout()
            }
            frame = AirCallCamera.shownFrame(of: layer, angle: angle)
        }
        else {
            previewLevel = nil
        }
        guard frame != ownSlot.layerFrame else {
            return false
        }
        ownSlot.layerFrame = frame
        return true
    }

    /// Task 55 (28.12.2026): the turn your preview takes: the level of its camera where the system gives one
    /// (AirCallPreviewLevel), which knows how that camera is mounted, else as the screen stands (task 23). A level is
    /// made once for a camera and a layer, while the screen is in a window, and read again each time it tells a change.
    func ownPreviewAngle(of layer: CALayer) -> CGFloat {
        let byScreen = AirCallCamera.previewRotationAngle(for: screenOrientation())
        guard let preview = layer as? AirCallCameraPreview, let camera = preview.cameraID, isViewLoaded,
              view.window != nil else {
            previewLevel = nil
            return byScreen
        }
        if let kept = previewLevel, kept.camera == camera, kept.layer === layer {
            return kept.level.previewAngle
        }
        previewLevel = preview.makeLevel(changed: { [weak self] in
            self?.cameraMayHaveChanged()
        }).map { (camera: camera, layer: layer, level: $0) }
        return previewLevel?.level.previewAngle ?? byScreen
    }

    /// How the call screen stands now.
    func screenOrientation() -> UIInterfaceOrientation {
        guard isViewLoaded else {
            return .portrait
        }
        return AirCallCamera.interfaceOrientation(scene: view.window?.windowScene?.interfaceOrientation, stage: view.bounds.size)
    }

    /// R5: the stage within its safe edges, 16 in; C07: the video card, 16 in, while it shows.
    func ownArea() -> CGRect {
        if showControls, let card = videoCard {
            return AirCallStage.ownArea(stage: card, safeInsets: .zero)
        }
        return AirCallStage.ownArea(stage: view.bounds, safeInsets: view.safeAreaInsets)
    }

    /// R5: the row and what shows of the head and of the top bar (C07), while they show.
    func ownObstacles() -> [CGRect] {
        guard showControls else {
            return []
        }
        return [smallContainerView.frame, headContentFrame(), topBarContentFrame()]
    }

    /// R1 to R5: the stage takes the video card (C07) while the controls show, else the whole screen
    /// behind the head and the controls; the box its size and corner, above them, unless a finger holds it.
    func layoutStage() {
        // Task 23: every layout of the stage turns your preview as the screen stands and takes the box's shape
        // from it: a screen turned, a window resized or a return from the background lays the stage out.
        updateOwnFrame()
        let current = placement
        remoteSlot.isHidden = videoFeed == nil
        ownSlot.isHidden = videoPreviewLayer == nil

        // C07: the card's ground and the gradient under the head while the card shows; they fade as the
        // controls hide and the stage takes the whole screen.
        let card = showControls ? videoCard : nil
        let stageFrame = card ?? view.bounds
        cardGround.isHidden = centresHead
        cardGround.alpha = card == nil ? 0 : 1
        cardGround.frame = stageFrame
        cardGround.layer.cornerRadius = card == nil ? 0 : KQRadius.callTile
        headGround.isHidden = centresHead
        headGround.alpha = card == nil ? 0 : 1
        if let card = card {
            let headBottom = headContentFrame().maxY + KQSpace.x40
            headGround.frame = CGRect(x: card.minX, y: card.minY, width: card.width, height: max(0, min(card.maxY, headBottom) - card.minY))
        }

        if let stage = slot(for: current.stage) {
            stage.isBox = false
            stage.isCard = card != nil
            stage.frame = stageFrame
            if view.subviews.first !== cardGround || view.subviews.dropFirst().first !== stage {
                view.sendSubview(toBack: stage)
                view.sendSubview(toBack: cardGround)
                view.insertSubview(headGround, aboveSubview: stage)
            }
        }

        // The switch of the camera shows while your camera is on, so there is a box.
        guard let box = slot(for: current.box) else {
            switchCameraButton.isHidden = true
            return
        }
        switchCameraButton.isHidden = false
        box.isBox = true
        box.swaps = current.stage != nil
        box.isCard = false
        let rightToLeft = view.effectiveUserInterfaceLayoutDirection == .rightToLeft
        let area = ownArea()
        let size = AirCallStage.fitInside(AirCallStage.ownSize(frame: ownSlot.layerFrame, stage: stageFrame.size), room: area.size)
        if draggingBox {
            let center = box.center
            box.bounds.size = size
            box.center = center
        }
        else if snapAnimator?.isRunning != true {
            let corner = ownCorner ?? .bottomTrailing(rightToLeft: rightToLeft)
            box.frame = AirCallStage.ownRect(size: size, corner: corner, area: area, obstacles: ownObstacles())
        }
        if view.subviews.last !== debugLabel || view.subviews.dropLast().last !== box {
            view.bringSubview(toFront: box)
            view.bringSubview(toFront: debugLabel)
        }
    }

    /// The row at the bottom while the controls show; hidden, just past the safe bottom, so no part of
    /// it peeks over the home indicator.
    func applyControlsOffset() {
        let offset = showControls ? Constants.SmallBottomOffset : smallContainerView.frame.size.height + view.safeAreaInsets.bottom
        smallContainerViewBottomConstraint.update(offset: offset)
    }

    func createBigViews() {
        bigContainerView = UIView()
        bigContainerView.backgroundColor = .clear
        view.addSubview(bigContainerView)

        bigCenterContainer = UIView()
        bigCenterContainer.backgroundColor = .clear
        bigContainerView.addSubview(bigCenterContainer)

        bigMuteButton = addButtonWithType(.mute, buttonSize: .big, action: #selector(CallActiveController.muteButtonPressed(_:)), container: bigCenterContainer)
        bigSpeakerButton = addButtonWithType(.speaker, buttonSize: .big, action: #selector(CallActiveController.speakerButtonPressed(_:)), container: bigCenterContainer)
        bigVideoButton = addButtonWithType(.video, buttonSize: .big, action: #selector(CallActiveController.videoButtonPressed(_:)), container: bigCenterContainer)
        bigDeclineButton = addButtonWithType(.decline, buttonSize: .small, action: #selector(CallActiveController.declineButtonPressed), container: bigContainerView)
    }

    /// The row at the bottom, in the thumb zone: microphone, speaker, camera, end, each with its word.
    /// C07: two lines of it, the second empty and hidden until the words of large text need two to a line.
    func createSmallViews() {
        controlLines = (0..<2).map { _ in
            let line = UIStackView()
            line.axis = .horizontal
            line.alignment = .top
            // Equal columns: four words under the circles fit on the narrowest phone.
            line.distribution = .fillEqually
            return line
        }
        controlLines[1].isHidden = true
        let rows = UIStackView(arrangedSubviews: controlLines)
        rows.axis = .vertical
        rows.alignment = .fill
        rows.spacing = AirCallStage.controlsRowGap
        smallContainerView = rows
        view.addSubview(smallContainerView)
        let row = controlLines[0]

        smallMuteButton = addControl(.mute, action: #selector(CallActiveController.muteButtonPressed(_:)), to: row,
                                     identifier: "air.call.mic")
        smallSpeakerButton = addControl(.speaker, action: #selector(CallActiveController.speakerButtonPressed(_:)), to: row,
                                        identifier: "air.call.speaker")
        smallVideoButton = addControl(.video, action: #selector(CallActiveController.videoButtonPressed(_:)), to: row,
                                      identifier: "air.call.camera")
        smallDeclineButton = addControl(.decline, action: #selector(CallActiveController.declineButtonPressed), to: row,
                                        identifier: "air.call.end")
    }

    func addControl(_ type: CallButton.ButtonType, action: Selector, to row: UIStackView, identifier: String) -> CallButton {
        let button = CallButton(theme: theme, type: type, buttonSize: .small)
        button.accessibilityIdentifier = identifier
        button.addTarget(self, action: action, for: .touchUpInside)
        let control = AirCallControl(button: button, title: CallButton.title(for: type))
        row.addArrangedSubview(control)
        rowControls.append(control)
        return button
    }

    /// C07 (the kit's large text): all the controls on one line, or two to a line with each circle at the tap size
    /// and its words beside it once the widest words, shrunk as far as R7 lets them, outgrow the column each has on
    /// one line. Changes only what differs; the order stays, VoiceOver's too.
    func applyControlsArrangement() {
        guard controlLines.count == 2, !rowControls.isEmpty else {
            return
        }
        let safeWidth = view.bounds.width - view.safeAreaInsets.left - view.safeAreaInsets.right
        let rowWidth = min(AirCallStage.rowMaxWidth, safeWidth - 2 * KQSpace.x16)
        let widest = rowControls.map { $0.wordsWidth }.max() ?? 0
        let two = AirCallStage.controlsInTwoRows(ringing: false, widestWords: widest,
                                                  minShare: AirCallControl.captionMinShare,
                                                  columnRoom: rowWidth / CGFloat(rowControls.count))
        guard two != controlsInTwoRows else {
            return
        }
        controlsInTwoRows = two
        let perLine = two ? (rowControls.count + 1) / 2 : rowControls.count
        for (index, control) in rowControls.enumerated() {
            let line = controlLines[index < perLine ? 0 : 1]
            if control.superview !== line {
                line.addArrangedSubview(control)
            }
            control.wordsBeside = two
        }
        controlLines[1].isHidden = !two
        for line in controlLines {
            line.alignment = two ? .center : .top
            line.spacing = two ? AirCallStage.controlsColumnGap : 0
        }
    }

    func createDebugLabel() {
        debugLabel = UILabel()
        debugLabel.isHidden = true
        debugLabel.font = KQFont.tabular(KQFont.unscaled(.caption, weight: 500))
        debugLabel.textColor = .systemYellow
        debugLabel.textAlignment = .center
        debugLabel.numberOfLines = 0
        debugLabel.text = debugVideoInfo
        view.addSubview(debugLabel)
        debugLabel.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide.snp.top).offset(60.0)
            $0.centerX.equalTo(view)
            $0.leading.greaterThanOrEqualTo(view).offset(8.0)
            $0.trailing.lessThanOrEqualTo(view).offset(-8.0)
        }
    }

    func addButtonWithType(_ type: CallButton.ButtonType, buttonSize: CallButton.ButtonSize, action: Selector, container: UIView) -> CallButton {
        let button = CallButton(theme: theme, type: type, buttonSize: buttonSize)
        button.addTarget(self, action: action, for: .touchUpInside)
        container.addSubview(button)

        return button
    }

    func installConstraints() {
        bigContainerView.snp.makeConstraints {
            $0.top.equalTo(topContainer.snp.bottom)
            $0.leading.trailing.bottom.equalTo(view)
        }

        bigCenterContainer.snp.makeConstraints {
            $0.centerX.equalTo(bigContainerView)
            $0.centerY.equalTo(view)
        }

        bigMuteButton!.snp.makeConstraints {
            $0.top.equalTo(bigCenterContainer)
            $0.leading.equalTo(bigCenterContainer)
        }

        bigSpeakerButton!.snp.makeConstraints {
            $0.top.equalTo(bigCenterContainer)
            $0.trailing.equalTo(bigCenterContainer)
            $0.leading.equalTo(bigMuteButton!.snp.trailing).offset(Constants.BigButtonOffset)
        }

        bigVideoButton!.snp.makeConstraints {
            $0.top.equalTo(bigMuteButton!.snp.bottom).offset(Constants.BigButtonOffset)
            $0.leading.equalTo(bigCenterContainer)
            $0.bottom.equalTo(bigCenterContainer)
        }

        bigDeclineButton!.snp.makeConstraints {
            $0.centerX.equalTo(bigContainerView)
            $0.top.greaterThanOrEqualTo(bigCenterContainer).offset(Constants.BigButtonOffset)
            $0.bottom.equalTo(bigContainerView).offset(-Constants.BigButtonOffset)
        }

        smallContainerView.snp.makeConstraints {
            // KHANDAQ: pin the control row above the home indicator (safe area), not the raw
            // screen bottom; on notch devices the row used to sit under the gesture bar.
            smallContainerViewBottomConstraint = $0.bottom.equalTo(view.safeAreaLayoutGuide.snp.bottom).offset(Constants.SmallBottomOffset).constraint
            // KHANDAQ (calls stage, 26.11): four columns of 96 at most, in the middle of a wide stage
            // (R7); on a phone the full width less 16 each side, as before.
            $0.centerX.equalTo(view.safeAreaLayoutGuide)
            $0.leading.greaterThanOrEqualTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.lessThanOrEqualTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
            $0.width.lessThanOrEqualTo(AirCallStage.rowMaxWidth)
            $0.width.equalTo(view.safeAreaLayoutGuide).offset(-2 * KQSpace.x16).priority(999)
        }

        // R9: a call without video centres its head between the safe top and the row.
        pinHeadArea(above: smallContainerView.snp.top)
    }

    func setButtonsInitValues() {
        bigMuteButton?.isSelected = mute
        smallMuteButton?.isSelected = mute

        bigSpeakerButton?.isSelected = speaker
        smallSpeakerButton?.isSelected = speaker

        bigVideoButton?.isSelected = outgoingVideo
        smallVideoButton?.isSelected = outgoingVideo
    }

    func updateViewsWithTraitCollection(_ traitCollection: UITraitCollection) {
        // KHANDAQ: one uniform bottom-row control layout (mic/speaker/video/hangup) on all devices
        // and orientations. The old size-class switch picked a scattered mid-screen layout on
        // hRegular phones, and stale .unspecified traits at loadView made the choice
        // device/timing-dependent (iPhone 13 got the scattered layout, iPhone 11 the row).
        bigContainerView.isHidden = true
        smallContainerView.isHidden = false
    }
}
