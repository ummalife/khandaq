// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// A button of the call screens (redesign stage 3, E9): a circle for the thumb. Answer is filled green
/// and decline or end filled red, both with a white icon, With video call-control; the switches (microphone, speaker, camera) are
/// call-control at rest with a white icon and call-control-on with an icon of the ground while they are
/// on (redesign v2, C07). AirCallControl puts its word under it. KHANDAQ (redesign v2, C07): the glyphs are
/// the kit's line glyphs at 24 pt, as on Android: phone-off to end, phone to answer, video, mic and mic-off,
/// volume-2, video and video-off.
class CallButton: UIButton {
    /// The side of the glyph in the circle (the kit's .km-act, ic(icon, 24)).
    static let glyphSide: CGFloat = 24

    /// KHANDAQ (redesign v2, C07): `small` is a control of a call that is on (60 pt), `big` one of a call
    /// that rings (64 pt), as the kit sizes them.
    enum ButtonSize {
        case small
        case big
    }

    enum ButtonType {
        case decline
        case answerAudio
        case answerVideo
        case mute
        case speaker
        case video
    }

    let type: ButtonType

    /// The side of the circle.
    let side: CGFloat

    override var isSelected: Bool {
        didSet {
            applyState()
        }
    }

    override var isHighlighted: Bool {
        didSet {
            applyState()
        }
    }

    override var isEnabled: Bool {
        didSet {
            applyState()
        }
    }

    /// `theme` is no longer read: the colours come from the design tokens.
    init(theme: Theme?, type: ButtonType, buttonSize: ButtonSize) {
        self.type = type
        switch buttonSize {
            case .small:
                side = KQSize.callButton
            case .big:
                side = KQSize.callButtonIncoming
        }
        super.init(frame: .zero)

        layer.cornerRadius = side / 2
        layer.masksToBounds = true

        switch type {
            case .decline:
                setImage(CallButton.glyph("phone-off"), for: .normal)
            case .answerAudio:
                setImage(CallButton.glyph("phone"), for: .normal)
            case .answerVideo:
                setImage(CallButton.glyph("video"), for: .normal)
            case .video:
                // KHANDAQ (calls stage, 26.11): the camera off is the camera crossed out, as the muted
                // microphone is (R7); on, the plain camera on the call-control-on fill.
                setImage(CallButton.glyph("video-off"), for: .normal)
                setSelectedImage(CallButton.glyph("video"))
            case .mute:
                setImage(CallButton.glyph("mic"), for: .normal)
                setSelectedImage(CallButton.glyph("mic-off"))
            case .speaker:
                setImage(CallButton.glyph("volume-2"), for: .normal)
        }
        accessibilityLabel = CallButton.title(for: type)
        applyState()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var intrinsicContentSize: CGSize {
        return CGSize(width: side, height: side)
    }

    /// C07: a circle at the side it is given, the tap size too when its words stand beside it at the large text
    /// sizes (AirCallControl.wordsBeside).
    override func layoutSubviews() {
        super.layoutSubviews()
        let radius = min(bounds.width, bounds.height) / 2
        if radius > 0, layer.cornerRadius != radius {
            layer.cornerRadius = radius
        }
    }

    /// The word for the button where nothing more particular is said.
    static func title(for type: ButtonType) -> String {
        switch type {
            case .decline:
                return String(localized: "air_call_end")
            case .answerAudio:
                return String(localized: "air_call_answer")
            case .answerVideo:
                return String(localized: "air_call_answer_video")
            case .mute:
                return String(localized: "air_call_mic")
            case .speaker:
                return String(localized: "air_call_speaker")
            case .video:
                return String(localized: "air_call_camera")
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyState()
    }

    /// KHANDAQ (calls stage, 26.11): a switch that is on keeps the glyph of its state while pressed and
    /// while disabled at the end of a call; UIButton takes the normal image for those mixed states.
    private func setSelectedImage(_ image: UIImage?) {
        setImage(image, for: .selected)
        setImage(image, for: [.selected, .highlighted])
        setImage(image, for: [.selected, .disabled])
    }

    /// A glyph of the kit at the side of the circle's glyph.
    static func glyph(_ name: String) -> UIImage? {
        return AirIcon.image(name, side: glyphSide)
    }

    private var isSwitch: Bool {
        switch type {
            case .mute, .speaker, .video:
                return true
            case .decline, .answerAudio, .answerVideo:
                return false
        }
    }

    private func applyState() {
        switch type {
            case .decline:
                backgroundColor = KQColor.dangerFill
                tintColor = KQColor.fixedWhite
            case .answerAudio:
                backgroundColor = KQColor.liveFill
                tintColor = KQColor.fixedWhite
            case .answerVideo:
                // KHANDAQ (redesign v2, C07): a neutral control, so the camera is never turned on by mistake.
                backgroundColor = KQColor.callControl
                tintColor = KQColor.fixedWhite
            case .mute, .speaker, .video:
                backgroundColor = isSelected ? KQColor.callControlOn : KQColor.callControl
                tintColor = isSelected ? KQColor.callGround : KQColor.fixedWhite
        }
        alpha = isEnabled ? 1 : 0.4
        transform = isHighlighted ? CGAffineTransform(scaleX: 0.97, y: 0.97) : .identity

        if isSwitch {
            accessibilityValue = switchValue()
        }
    }

    /// The microphone switch is on while the microphone is off (muted); the others while they work.
    private func switchValue() -> String {
        switch type {
            case .mute:
                return String(localized: isSelected ? "air_call_mic_off" : "air_call_mic_on")
            case .speaker:
                return String(localized: isSelected ? "air_call_speaker_on" : "air_call_speaker_off")
            case .video:
                return String(localized: isSelected ? "air_call_camera_on" : "air_call_camera_off")
            case .decline, .answerAudio, .answerVideo:
                return ""
        }
    }
}
