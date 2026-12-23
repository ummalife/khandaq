// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit
import AVFoundation

/// KHANDAQ (redesign v2, C07; W6, as on Android): the live video of a group, the kit's group call on the whole screen
/// (AirGroupCallController shows it over the chat) in its frame `single`: one sender shown at a time (the kit's grid
/// of several pictures is kit-only, P4). On call-ground: the kit's top bar (Minimise, the mark and the word, Flip), the
/// group's name and the time since the video started, the sender's tile over yours, call-tile with the call-tile
/// corners, each its words at its bottom start over a shade of call-ground; Next on the sender's tile with two senders
/// or more, the quality of your video on your tile;
/// under them the call's controls, 60 pt circles with their words: Microphone (the group's live audio), Speaker (the
/// sound from the loudspeaker or the receiver), Camera (ours off while we keep watching) and End (your group video
/// stops, you stay in the group). A tile without
/// a picture shows a face in its middle, as on Android (bind_ngc_faces): the group's while nobody sends, yours while
/// your camera sends nothing; while someone sends and their first frame is still on its way, the wait turns.
final class GroupNgcVideoOverlayView: UIView {
    var onQualityToggle: (() -> Void)?
    /// The Microphone control: the group's live audio on or off.
    var onMicrophone: (() -> Void)?
    /// Speaker: the group's sound from the loudspeaker, or from the receiver.
    var onSpeaker: (() -> Void)?
    /// Camera: our camera off while we keep watching, or on again.
    var onCamera: (() -> Void)?
    /// End: your group video stops; you stay in the group and in its chat.
    var onStopVideo: (() -> Void)?
    /// Minimise (the kit's chevron down): the chat again, the video going on.
    var onMinimize: (() -> Void)?
    /// Flip (at the end of the top bar, as the kit has it): our camera to the other side.
    var onFlip: (() -> Void)?
    /// Next (on the sender's tile, with two senders or more): the next member who sends video.
    var onNext: (() -> Void)?

    /// The gap between the two tiles.
    static let tileGap = KQSpace.x6

    let topBar = AirCallTopBar()
    private let minimizeButton = UIButton(type: .custom)
    private let flipButton = UIButton(type: .custom)
    private let groupNameLabel = UILabel()
    private let timerLabel = UILabel()
    private let theirTile = UIView()
    private let ownTile = UIView()
    /// The faces of the tiles without a picture, a row's tile at the size of a call's circle.
    private let theirFace = GroupNgcVideoOverlayView.face(identifier: "air.group.video.face.group")
    private let ownFace = GroupNgcVideoOverlayView.face(identifier: "air.group.video.face.own")
    /// How many members send video now, as the chat counts them.
    private var senders = 0
    private let remoteImageView = UIImageView()
    private let localPreviewView = UIImageView()
    private let theirShade = GroupVideoNameShade()
    private let ownShade = GroupVideoNameShade()
    private let ownNameLabel = UILabel()
    private let qualityButton = UIButton(type: .custom)
    private let nextButton = UIButton(type: .custom)
    private let waitingIndicator = UIActivityIndicatorView(activityIndicatorStyle: .large)
    private let streamInfoLabel = UILabel()
    private let microphone = AirCallControl(button: CallButton(theme: nil, type: .mute, buttonSize: .small),
                                            title: String(localized: "air_call_mic"))
    private let speaker = AirCallControl(button: CallButton(theme: nil, type: .speaker, buttonSize: .small),
                                         title: String(localized: "air_call_speaker"))
    private let camera = AirCallControl(button: CallButton(theme: nil, type: .video, buttonSize: .small),
                                        title: String(localized: "air_call_camera"))
    private let stop = AirCallControl(button: CallButton(theme: nil, type: .decline, buttonSize: .small),
                                      title: String(localized: "air_call_end"))
    /// The row of the call's controls, in the kit's order.
    let controls = UIStackView()
    private var highQuality = false
    /// When the video started, nil before it starts; the clock under the top bar counts from it.
    private var startedAt: Date?
    private var clockTimer: Timer?

    override init(frame: CGRect) {
        super.init(frame: frame)
        setupViews()
    }

    required init?(coder: NSCoder) {
        super.init(coder: coder)
        setupViews()
    }

    deinit {
        clockTimer?.invalidate()
    }

    private func setupViews() {
        // The call's own colours in either appearance, as the call screens have them: the faces too.
        overrideUserInterfaceStyle = .dark
        backgroundColor = KQColor.callGround
        isHidden = true
        clipsToBounds = true

        let minimizeGlyph = AirIcon.image("chevron-down", side: KQSize.iconBar)
        minimizeButton.setImage(minimizeGlyph, for: .normal)
        minimizeButton.tintColor = KQColor.callInk2
        minimizeButton.accessibilityIdentifier = "air.group.video.minimize"
        minimizeButton.accessibilityLabel = String(localized: "air_call_minimize")
        minimizeButton.addTarget(self, action: #selector(minimizeTapped), for: .touchUpInside)
        AirLargeContent.show(on: minimizeButton, title: String(localized: "air_call_minimize"), image: minimizeGlyph)
        topBar.startControl = minimizeButton
        let flipGlyph = AirIcon.image("switch-camera", side: KQSize.iconBar)
        flipButton.setImage(flipGlyph, for: .normal)
        flipButton.tintColor = KQColor.callInk
        flipButton.accessibilityIdentifier = "air.group.video.flip"
        flipButton.accessibilityLabel = String(localized: "air_call_switch_camera")
        flipButton.addTarget(self, action: #selector(flipTapped), for: .touchUpInside)
        AirLargeContent.show(on: flipButton, title: String(localized: "air_call_switch_camera"), image: flipGlyph)
        topBar.endControl = flipButton
        addSubview(topBar)

        groupNameLabel.font = KQFont.font(.heading)
        groupNameLabel.adjustsFontForContentSizeCategory = true
        groupNameLabel.textColor = KQColor.callInk
        groupNameLabel.numberOfLines = 1
        groupNameLabel.lineBreakMode = .byTruncatingTail
        groupNameLabel.textAlignment = .natural
        groupNameLabel.accessibilityTraits = UIAccessibilityTraitHeader
        groupNameLabel.accessibilityIdentifier = "air.group.video.name"
        timerLabel.font = KQFont.tabular(KQFont.font(.label))
        timerLabel.adjustsFontForContentSizeCategory = true
        timerLabel.textColor = KQColor.callInk2
        timerLabel.accessibilityIdentifier = "air.group.video.timer"
        timerLabel.setContentCompressionResistancePriority(.required, for: .horizontal)
        timerLabel.setContentHuggingPriority(.required, for: .horizontal)
        let titleRow = UIStackView(arrangedSubviews: [groupNameLabel, timerLabel])
        titleRow.axis = .horizontal
        titleRow.alignment = .firstBaseline
        titleRow.spacing = KQSpace.x10
        addSubview(titleRow)

        for tile in [theirTile, ownTile] {
            tile.backgroundColor = KQColor.callTile
            tile.layer.cornerRadius = KQRadius.callTile
            tile.layer.cornerCurve = .continuous
            tile.clipsToBounds = true
            addSubview(tile)
        }

        // A frame fits the tile, whatever its size: the size of a picture never pushes the controls off the screen.
        for imageView in [remoteImageView, localPreviewView] {
            for axis in [UILayoutConstraintAxis.horizontal, .vertical] {
                imageView.setContentCompressionResistancePriority(.fittingSizeLevel, for: axis)
                imageView.setContentHuggingPriority(.fittingSizeLevel, for: axis)
            }
        }
        remoteImageView.contentMode = .scaleAspectFit
        remoteImageView.accessibilityIdentifier = "air.group.video.remote"
        theirTile.addSubview(remoteImageView)

        waitingIndicator.color = KQColor.callInk2
        waitingIndicator.hidesWhenStopped = true
        theirTile.addSubview(waitingIndicator)
        theirTile.addSubview(theirFace)

        theirTile.addSubview(theirShade)
        let nextGlyph = AirIcon.image("refresh-cw", side: KQSize.icon)
        nextButton.setImage(nextGlyph, for: .normal)
        nextButton.backgroundColor = KQColor.callControl
        nextButton.tintColor = KQColor.fixedWhite
        nextButton.layer.cornerRadius = KQSize.targetIos / 2
        nextButton.accessibilityIdentifier = "air.group.video.next"
        nextButton.accessibilityLabel = String(localized: "air_group_video_next")
        nextButton.addTarget(self, action: #selector(nextTapped), for: .touchUpInside)
        AirLargeContent.show(on: nextButton, title: String(localized: "air_group_video_next"), image: nextGlyph)
        nextButton.isHidden = true
        theirTile.addSubview(nextButton)
        streamInfoLabel.font = KQFont.tabular(KQFont.font(.label, weight: 500))
        streamInfoLabel.adjustsFontForContentSizeCategory = true
        streamInfoLabel.textColor = KQColor.callInk
        streamInfoLabel.numberOfLines = 2
        streamInfoLabel.lineBreakMode = .byTruncatingTail
        streamInfoLabel.textAlignment = .natural
        theirTile.addSubview(streamInfoLabel)

        localPreviewView.contentMode = .scaleAspectFill
        localPreviewView.clipsToBounds = true
        localPreviewView.accessibilityIdentifier = "air.group.video.own"
        ownTile.addSubview(localPreviewView)
        ownTile.addSubview(ownFace)

        ownTile.addSubview(ownShade)
        ownNameLabel.text = String(localized: "air_you")
        ownNameLabel.font = KQFont.font(.label, weight: 500)
        ownNameLabel.adjustsFontForContentSizeCategory = true
        ownNameLabel.textColor = KQColor.callInk
        ownNameLabel.numberOfLines = 1
        ownNameLabel.lineBreakMode = .byTruncatingTail
        ownNameLabel.textAlignment = .natural
        ownNameLabel.isAccessibilityElement = false
        ownTile.addSubview(ownNameLabel)

        let qualityGlyph = AirIcon.image("sliders-horizontal", side: KQSize.icon)
        qualityButton.setImage(qualityGlyph, for: .normal)
        qualityButton.layer.cornerRadius = KQSize.targetIos / 2
        qualityButton.accessibilityIdentifier = "air.group.video.quality"
        qualityButton.addTarget(self, action: #selector(qualityButtonTapped), for: .touchUpInside)
        AirLargeContent.show(on: qualityButton, title: String(localized: "group_live_video_quality_toggle"), image: qualityGlyph)
        ownTile.addSubview(qualityButton)
        updateQualityButtonTitle()

        microphone.button.accessibilityIdentifier = "air.group.video.mic"
        microphone.button.addTarget(self, action: #selector(microphoneTapped), for: .touchUpInside)
        // Live audio is off until the chat says otherwise: the microphone switch is on while the microphone is off.
        microphone.button.isSelected = true
        speaker.button.accessibilityIdentifier = "air.group.video.speaker"
        speaker.button.addTarget(self, action: #selector(speakerTapped), for: .touchUpInside)
        // The group's sound starts on the loudspeaker (the live media's audio session), as the chat says.
        speaker.button.isSelected = true
        camera.button.accessibilityIdentifier = "air.group.video.camera"
        camera.button.addTarget(self, action: #selector(cameraTapped), for: .touchUpInside)
        // Our camera sends from the start of the video.
        camera.button.isSelected = true
        stop.button.accessibilityIdentifier = "air.group.video.stop"
        // The word under the circle is the call's End; VoiceOver says what it stops.
        stop.button.accessibilityLabel = String(localized: "air_group_video_stop_name")
        stop.button.addTarget(self, action: #selector(stopTapped), for: .touchUpInside)

        for control in [microphone, speaker, camera, stop] {
            controls.addArrangedSubview(control)
        }
        controls.axis = .horizontal
        controls.alignment = .top
        controls.distribution = .fillEqually
        addSubview(controls)

        topBar.snp.makeConstraints {
            $0.top.equalTo(safeAreaLayoutGuide.snp.top)
            $0.leading.trailing.equalTo(safeAreaLayoutGuide)
        }
        titleRow.snp.makeConstraints {
            $0.top.equalTo(topBar.snp.bottom)
            $0.leading.trailing.equalTo(safeAreaLayoutGuide).inset(KQSpace.x16)
        }
        theirTile.snp.makeConstraints {
            $0.top.equalTo(titleRow.snp.bottom).offset(KQSpace.x10)
            $0.leading.trailing.equalTo(safeAreaLayoutGuide).inset(KQSpace.x10)
        }
        ownTile.snp.makeConstraints {
            $0.top.equalTo(theirTile.snp.bottom).offset(GroupNgcVideoOverlayView.tileGap)
            $0.leading.trailing.height.equalTo(theirTile)
        }
        controls.snp.makeConstraints {
            $0.top.equalTo(ownTile.snp.bottom).offset(KQSpace.x12)
            $0.bottom.equalTo(safeAreaLayoutGuide.snp.bottom).offset(-KQSpace.x14)
            $0.leading.trailing.equalTo(safeAreaLayoutGuide).inset(KQSpace.x10)
        }

        remoteImageView.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        waitingIndicator.snp.makeConstraints {
            $0.center.equalToSuperview()
        }
        localPreviewView.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        for face in [theirFace, ownFace] {
            face.snp.makeConstraints {
                $0.center.equalToSuperview()
                $0.size.equalTo(KQSize.callButton)
            }
        }
        for (tile, shade, label) in [(theirTile, theirShade, streamInfoLabel), (ownTile, ownShade, ownNameLabel)] {
            label.snp.makeConstraints {
                $0.leading.trailing.equalToSuperview().inset(KQSpace.x12)
                $0.bottom.equalToSuperview().offset(-KQSpace.x10)
            }
            shade.snp.makeConstraints {
                $0.leading.trailing.bottom.equalTo(tile)
                $0.top.equalTo(label).offset(-KQSpace.x24)
            }
        }
        for corner in [qualityButton, nextButton] {
            corner.snp.makeConstraints {
                $0.top.equalToSuperview().offset(KQSpace.x4)
                $0.trailing.equalToSuperview().offset(-KQSpace.x4)
                $0.size.equalTo(KQSize.targetIos)
            }
        }
        setStreamInfo(nil)
        applyPictures()
    }

    private static func face(identifier: String) -> AirTileView {
        let face = AirTileView(side: KQSize.callButton)
        face.sideShares = (corner: KQRatio.avatarCorner, initials: AirCallStage.avatarInitialsShare)
        face.accessibilityIdentifier = identifier
        return face
    }

    @objc private func qualityButtonTapped() {
        onQualityToggle?()
    }

    @objc private func microphoneTapped() {
        onMicrophone?()
    }

    @objc private func speakerTapped() {
        onSpeaker?()
    }

    @objc private func cameraTapped() {
        onCamera?()
    }

    @objc private func stopTapped() {
        onStopVideo?()
    }

    @objc private func minimizeTapped() {
        onMinimize?()
    }

    @objc private func flipTapped() {
        onFlip?()
    }

    @objc private func nextTapped() {
        onNext?()
    }

    /// VoiceOver's escape (two fingers in a Z) is Minimise, as Back is on Android.
    override func accessibilityPerformEscape() -> Bool {
        guard let minimize = onMinimize else {
            return false
        }
        minimize()
        return true
    }

    func setVisible(_ visible: Bool) {
        isHidden = !visible
        applyPictures()
        applyClock()
    }

    /// The group's name over the tiles.
    func setGroupName(_ name: String) {
        groupNameLabel.text = name
    }

    /// The video starts: the clock counts from `date`; nil stops it and empties it.
    func setStarted(_ date: Date?) {
        startedAt = date
        applyClock()
    }

    func setHighQuality(_ enabled: Bool) {
        highQuality = enabled
        updateQualityButtonTitle()
    }

    /// The group's live audio as the chat has it: the Microphone switch is on while the microphone is off.
    func setLiveAudio(_ active: Bool) {
        if microphone.button.isSelected == active {
            microphone.button.isSelected = !active
        }
    }

    /// Where the group's sound goes: the Speaker switch is on while it comes from the loudspeaker.
    func setSpeaker(_ on: Bool) {
        if speaker.button.isSelected != on {
            speaker.button.isSelected = on
        }
    }

    /// Whether our camera sends: the Camera switch is on while it does.
    func setCamera(_ on: Bool) {
        if camera.button.isSelected != on {
            camera.button.isSelected = on
        }
    }

    /// The faces of the tiles: the group's on the sender's tile, its photo over its initials (GRP-25,
    /// docs/GROUP-PHOTO.md rule 34; nil for its initials), yours on your tile.
    func setFaces(group: AirTileView.Style, photo: UIImage?, own: AirTileView.Style) {
        theirFace.configure(style: group, photo: photo)
        ownFace.configure(style: own, photo: nil)
    }

    /// How many members send video now: none shows the group's face, one or more the wait for their frame.
    func setSenders(_ count: Int) {
        let count = max(0, count)
        guard count != senders else {
            return
        }
        senders = count
        // Next shows with two senders or more: with one, theirs is shown already (as on Android).
        nextButton.isHidden = count < 2
        applyPictures()
    }

    func updateRemoteFrame(_ image: UIImage?) {
        remoteImageView.image = image
        applyPictures()
    }

    func updateLocalFrame(_ image: UIImage?) {
        localPreviewView.image = image
        applyPictures()
    }

    func clearFrames() {
        remoteImageView.image = nil
        localPreviewView.image = nil
        senders = 0
        nextButton.isHidden = true
        setStreamInfo(nil)
        applyPictures()
    }

    func setStreamInfo(_ text: String?) {
        if let text = text, !text.isEmpty {
            streamInfoLabel.text = text
            streamInfoLabel.isHidden = false
        } else {
            streamInfoLabel.text = nil
            streamInfoLabel.isHidden = true
        }
        theirShade.isHidden = streamInfoLabel.isHidden
    }

    /// The time since the video started, "0:07", "4:12", "1:02:03" in the app's digits; "" before it starts.
    static func clock(since start: Date?, now: Date) -> String {
        guard let start = start else {
            return ""
        }
        return AirCallText.duration(max(0, now.timeIntervalSince(start)))
    }

    /// The clock turns while the screen shows and the video goes on, once a second; it stops otherwise.
    private func applyClock() {
        timerLabel.text = GroupNgcVideoOverlayView.clock(since: startedAt, now: Date())
        let turning = !isHidden && startedAt != nil
        if turning, clockTimer == nil {
            let timer = Timer(timeInterval: 1, repeats: true) { [weak self] _ in
                guard let self = self else {
                    return
                }
                self.timerLabel.text = GroupNgcVideoOverlayView.clock(since: self.startedAt, now: Date())
            }
            RunLoop.main.add(timer, forMode: .commonModes)
            clockTimer = timer
        }
        else if !turning {
            clockTimer?.invalidate()
            clockTimer = nil
        }
    }

    /// A tile shows its picture, else its face; the sender's tile shows the wait instead while someone sends and no
    /// frame of theirs is there yet. Nothing turns while the panel is hidden.
    private func applyPictures() {
        let theirPicture = remoteImageView.image != nil
        theirFace.isHidden = theirPicture || senders > 0
        ownFace.isHidden = localPreviewView.image != nil
        if !isHidden, !theirPicture, senders > 0 {
            if !waitingIndicator.isAnimating {
                waitingIndicator.startAnimating()
            }
        }
        else if waitingIndicator.isAnimating {
            waitingIndicator.stopAnimating()
        }
    }

    /// The quality is a switch on your tile: on (call-control-on, a glyph of the ground) while your video is sent
    /// in high quality; its word and its state to VoiceOver.
    private func updateQualityButtonTitle() {
        qualityButton.backgroundColor = highQuality ? KQColor.callControlOn : KQColor.callControl
        qualityButton.tintColor = highQuality ? KQColor.callGround : KQColor.fixedWhite
        qualityButton.accessibilityLabel = String(localized: "group_live_video_quality_toggle")
        qualityButton.accessibilityValue = String(localized: highQuality ? "group_live_video_quality_high" : "group_live_video_quality_low")
    }
}

/// KHANDAQ (redesign v2, C07): the shade under the words at the bottom of a tile of the group's video: call-ground,
/// clear at its top, at 87 % from its middle down (the kit's #0b151fdf, NAME_SHADE_ALPHA on Android). It takes no
/// touch.
final class GroupVideoNameShade: UIView {
    static let alphas: [CGFloat] = [0, 0.87, 0.87]

    override class var layerClass: AnyClass {
        return CAGradientLayer.self
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        applyColors()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyColors()
    }

    private func applyColors() {
        (layer as? CAGradientLayer)?.colors = GroupVideoNameShade.alphas.map { airCGColor(KQColor.callGround.withAlphaComponent($0)) }
    }
}

/// KHANDAQ (redesign v2, C07; W6, as on Android: AirGroupCallScreen): the group call over the whole chat, its own
/// screen presented over it: the chat stays as it is under it, VoiceOver and touches stay with the call while it
/// shows, the status bar's light words on the call's ground. Minimise, VoiceOver's escape and a swipe give the chat
/// back while the video goes on; the chat's video item brings the call again.
final class AirGroupCallController: UIViewController {
    let panel: GroupNgcVideoOverlayView

    init(panel: GroupNgcVideoOverlayView) {
        self.panel = panel
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .overFullScreen
        modalTransitionStyle = .crossDissolve
        overrideUserInterfaceStyle = .dark
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func loadView() {
        let ground = UIView()
        ground.backgroundColor = KQColor.callGround
        ground.accessibilityViewIsModal = true
        ground.addSubview(panel)
        panel.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        view = ground
    }

    override var preferredStatusBarStyle: UIStatusBarStyle {
        return .lightContent
    }

    /// Whether the call shows now, over its chat.
    var isShown: Bool {
        return presentingViewController != nil && !isBeingDismissed
    }
}

/// KHANDAQ (redesign v2, C07; W6, as on Android): where the group's sound goes, Speaker of the group call, the way a
/// call's speaker moves it (CallCoordinator): the loudspeaker, or the receiver. The live media's audio session plays
/// and records with the loudspeaker by default (OCTNgcGroupLiveVideo); headphones and Bluetooth keep the sound.
enum AirGroupCallSound {
    /// The options of the session for the loudspeaker or the receiver.
    static func options(onSpeaker: Bool) -> AVAudioSessionCategoryOptions {
        var options: AVAudioSessionCategoryOptions = [.allowBluetoothHFP]
        if onSpeaker {
            options.insert(.defaultToSpeaker)
        }
        return options
    }

    static func isOnSpeaker(_ session: AVAudioSession = AVAudioSession.sharedInstance()) -> Bool {
        return session.currentRoute.outputs.contains { $0.portType == AVAudioSessionPortBuiltInSpeaker }
    }

    static func setOnSpeaker(_ on: Bool, _ session: AVAudioSession = AVAudioSession.sharedInstance()) {
        do {
            try session.setCategory(AVAudioSessionCategoryPlayAndRecord, with: options(onSpeaker: on))
            try session.overrideOutputAudioPort(on ? .speaker : .none)
        } catch {
            print("group call: speaker \(on): \(error)")
        }
    }
}
