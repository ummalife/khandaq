// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// KHANDAQ (redesign v2, C07): the live video of a group, the kit's group call (its frame `single`: one sender shown
/// at a time) in the panel over the chat, as on Android (AirGroupVideoPanel): call-ground, 10 in; the sender's tile and
/// yours side by side, call-tile with the call-tile corners, each its words at its bottom start over a shade of
/// call-ground; the quality of your video on your tile; under them the call's controls, 60 pt circles with their words:
/// Microphone (the group's live audio) and Stop (your group video stops, you stay in the group). A tile without a
/// picture shows a face in its middle, as on Android (bind_ngc_faces): the group's while nobody sends, yours while your
/// camera sends nothing; while someone sends and their first frame is still on its way, the wait turns.
final class GroupNgcVideoOverlayView: UIView {
    var onQualityToggle: (() -> Void)?
    /// The Microphone control: the group's live audio on or off.
    var onMicrophone: (() -> Void)?
    /// Stop: your group video stops; you stay in the group and in its chat.
    var onStopVideo: (() -> Void)?

    /// The gap between the two tiles.
    static let tileGap = KQSpace.x6
    /// The row of controls at most this wide, its two controls a quarter of the kit's four columns each.
    static let controlsWidth: CGFloat = 192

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
    private let waitingIndicator = UIActivityIndicatorView(activityIndicatorStyle: .large)
    private let streamInfoLabel = UILabel()
    private let microphone = AirCallControl(button: CallButton(theme: nil, type: .mute, buttonSize: .small),
                                            title: String(localized: "air_call_mic"))
    private let stop = AirCallControl(button: CallButton(theme: nil, type: .decline, buttonSize: .small),
                                      title: String(localized: "air_group_video_stop"))
    private var highQuality = false

    override init(frame: CGRect) {
        super.init(frame: frame)
        setupViews()
    }

    required init?(coder: NSCoder) {
        super.init(coder: coder)
        setupViews()
    }

    private func setupViews() {
        // The call's own colours in either appearance, as the call screens have them: the faces too.
        overrideUserInterfaceStyle = .dark
        backgroundColor = KQColor.callGround
        isHidden = true
        clipsToBounds = true

        for tile in [theirTile, ownTile] {
            tile.backgroundColor = KQColor.callTile
            tile.layer.cornerRadius = KQRadius.callTile
            tile.layer.cornerCurve = .continuous
            tile.clipsToBounds = true
            addSubview(tile)
        }

        // A frame fits the tile, whatever its size: the size of a picture never pushes the controls off the panel.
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
        stop.button.accessibilityIdentifier = "air.group.video.stop"
        // The word under the circle is short; VoiceOver says what it stops.
        stop.button.accessibilityLabel = String(localized: "air_group_video_stop_name")
        stop.button.addTarget(self, action: #selector(stopTapped), for: .touchUpInside)

        let controls = UIStackView(arrangedSubviews: [microphone, stop])
        controls.axis = .horizontal
        controls.alignment = .top
        controls.distribution = .fillEqually
        addSubview(controls)

        theirTile.snp.makeConstraints {
            $0.top.equalTo(safeAreaLayoutGuide.snp.top).offset(KQSpace.x10)
            $0.leading.equalTo(safeAreaLayoutGuide.snp.leading).offset(KQSpace.x10)
        }
        ownTile.snp.makeConstraints {
            $0.top.bottom.width.equalTo(theirTile)
            $0.leading.equalTo(theirTile.snp.trailing).offset(GroupNgcVideoOverlayView.tileGap)
            $0.trailing.equalTo(safeAreaLayoutGuide.snp.trailing).offset(-KQSpace.x10)
        }
        controls.snp.makeConstraints {
            $0.top.equalTo(theirTile.snp.bottom).offset(KQSpace.x12)
            $0.bottom.equalTo(safeAreaLayoutGuide.snp.bottom).offset(-KQSpace.x10)
            $0.centerX.equalTo(safeAreaLayoutGuide.snp.centerX)
            $0.width.lessThanOrEqualTo(GroupNgcVideoOverlayView.controlsWidth)
            $0.width.lessThanOrEqualTo(safeAreaLayoutGuide.snp.width).offset(-2 * KQSpace.x10)
            $0.width.equalTo(GroupNgcVideoOverlayView.controlsWidth).priority(.high)
        }

        remoteImageView.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        waitingIndicator.snp.makeConstraints {
            $0.center.equalToSuperview()
        }
        for face in [theirFace, ownFace] {
            face.snp.makeConstraints {
                $0.center.equalToSuperview()
                $0.size.equalTo(KQSize.callButton)
            }
        }
        localPreviewView.snp.makeConstraints {
            $0.edges.equalToSuperview()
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
        qualityButton.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x4)
            $0.trailing.equalToSuperview().offset(-KQSpace.x4)
            $0.size.equalTo(KQSize.targetIos)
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

    @objc private func stopTapped() {
        onStopVideo?()
    }

    func setVisible(_ visible: Bool) {
        isHidden = !visible
        applyPictures()
    }

    /// The faces of the tiles: the group's on the sender's tile, yours on your tile.
    func setFaces(group: AirTileView.Style, own: AirTileView.Style) {
        theirFace.configure(style: group, photo: nil)
        ownFace.configure(style: own, photo: nil)
    }

    /// How many members send video now: none shows the group's face, one or more the wait for their frame.
    func setSenders(_ count: Int) {
        let count = max(0, count)
        guard count != senders else {
            return
        }
        senders = count
        applyPictures()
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
        setStreamInfo(nil)
        applyPictures()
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
