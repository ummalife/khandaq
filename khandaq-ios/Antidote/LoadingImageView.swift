// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import MobileCoreServices
import SnapKit

class LoadingImageView: UIView {
    struct Constants {
        static let ImageButtonSize: CGFloat = 180.0
        static let LabelHorizontalOffset = 12.0
        static let LabelBottomOffset = -6.0
        static let CenterImageSize = 50.0
        static let ProgressViewSize = 70.0
        // KHANDAQ (file bubble): compact Telegram-style row for non-preview file states —
        // action circle + progress ring on the LEFT, filename/size stacked on the right
        // (the old layout put a huge centered icon + ring on top of the labels).
        static let CompactWidth: CGFloat = 240.0
        static let CompactHeight: CGFloat = 64.0
        static let CompactIconSize: CGFloat = 26.0
        static let CompactRingSize: CGFloat = 44.0
    }

    private var isCompactLayout = false

    var imageButton: UIButton!
    var progressView: ProgressCircleView!
    var centerImageView: UIImageView!
    var topLabel: UILabel!
    var bottomLabel: UILabel!

    /// The size of the preview where its bubble has the room; the bubble places it by its frame (BubbleView.showPicture).
    private(set) var box = CGSize(width: Constants.ImageButtonSize, height: Constants.ImageButtonSize) {
        didSet {
            if box != oldValue {
                onBoxChange?()
            }
        }
    }
    var onBoxChange: (() -> Void)?

    var pressedHandle: (() -> Void)?

    /// KHANDAQ (#15): size the preview box to the media's shape (MediaBox, docs/MEDIA-BOX.md), so photos and videos
    /// render in their shape, the middle of one beyond 3:4 and 16:9. Falls back to the square file box.
    func setPreviewSize(_ imageSize: CGSize) {
        applyPreviewLayout()
        box = LoadingImageView.previewBox(for: imageSize)
    }

    /// Revert to the default box (non-image files, loading/placeholder, reused cells).
    func resetPreviewSize() {
        box = isCompactLayout ? CGSize(width: Constants.CompactWidth, height: Constants.CompactHeight)
            : CGSize(width: Constants.ImageButtonSize, height: Constants.ImageButtonSize)
    }

    // KHANDAQ (file bubble): compact row layout for file states without a visual preview —
    // switches automatically (setImageWithUti/setCancelledImage → compact, photo preview → full).
    private func applyCompactFileLayout() {
        guard !isCompactLayout else {
            return
        }
        isCompactLayout = true

        box = CGSize(width: Constants.CompactWidth, height: Constants.CompactHeight)

        centerImageView.snp.remakeConstraints {
            $0.leading.equalTo(self).offset(18)
            $0.centerY.equalTo(self)
            $0.size.equalTo(Constants.CompactIconSize)
        }
        progressView.snp.remakeConstraints {
            $0.center.equalTo(centerImageView)
            $0.size.equalTo(Constants.CompactRingSize)
        }
        topLabel.snp.remakeConstraints {
            $0.leading.equalTo(centerImageView.snp.trailing).offset(16)
            $0.trailing.lessThanOrEqualTo(self).offset(-Constants.LabelHorizontalOffset)
            $0.bottom.equalTo(self.snp.centerY).offset(1)
        }
        bottomLabel.snp.remakeConstraints {
            $0.leading.equalTo(topLabel)
            $0.trailing.lessThanOrEqualTo(self).offset(-Constants.LabelHorizontalOffset)
            $0.top.equalTo(self.snp.centerY).offset(1)
        }

        topLabel.font = KQFont.unscaled(.label, weight: 600)
        topLabel.lineBreakMode = .byTruncatingMiddle
        bottomLabel.font = KQFont.unscaled(.caption)
    }

    private func applyPreviewLayout() {
        guard isCompactLayout else {
            return
        }
        isCompactLayout = false

        box = CGSize(width: Constants.ImageButtonSize, height: Constants.ImageButtonSize)

        centerImageView.snp.remakeConstraints {
            $0.center.equalTo(self)
            $0.size.equalTo(Constants.CenterImageSize)
        }
        progressView.snp.remakeConstraints {
            $0.center.equalTo(self)
            $0.size.equalTo(Constants.ProgressViewSize)
        }
        topLabel.snp.remakeConstraints {
            $0.leading.equalTo(self).offset(Constants.LabelHorizontalOffset)
            $0.trailing.lessThanOrEqualTo(self).offset(-Constants.LabelHorizontalOffset)
            $0.bottom.equalTo(bottomLabel.snp.top)
        }
        bottomLabel.snp.remakeConstraints {
            $0.leading.equalTo(self).offset(Constants.LabelHorizontalOffset)
            $0.trailing.lessThanOrEqualTo(self).offset(-Constants.LabelHorizontalOffset)
            $0.bottom.equalTo(self).offset(Constants.LabelBottomOffset)
        }

        topLabel.font = KQFont.unscaled(.label, weight: 400)
        topLabel.lineBreakMode = .byTruncatingTail
        bottomLabel.font = KQFont.unscaled(.label, weight: 400)
    }

    static func previewBox(for imageSize: CGSize) -> CGSize {
        let fileBox = CGSize(width: Constants.ImageButtonSize, height: Constants.ImageButtonSize)
        return MediaBox.box(for: imageSize) ?? fileBox
    }

    override init(frame: CGRect) {
        super.init(frame: frame)

        backgroundColor = .clear
        createViews()
        installConstraints()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func setCancelledImage() {
        applyCompactFileLayout()
        centerImageView.image = UIImage.templateNamed("chat-file-type-canceled")
    }

    func setImageWithUti(_ uti: String?, fileExtension: String?) {
        applyCompactFileLayout()
        let imageName = imageNameWithUti(uti, fileExtension: fileExtension)
        centerImageView.image = UIImage.templateNamed(imageName)
    }
}

extension LoadingImageView {
    @objc func imageButtonPressed() {
        pressedHandle?()
    }
}

private extension LoadingImageView {
    func createViews() {
        // KHANDAQ (MSG-45, task 52): a finger opens it through a tap that waits for the double tap of the message.
        imageButton = AirWaitingTapButton()
        // The bubble paints the corners of its picture and its own over them (BubbleView.pictureCorners, pictureCover).
        imageButton.addTarget(self, action: #selector(LoadingImageView.imageButtonPressed), for: .touchUpInside)
        addSubview(imageButton)

        centerImageView = UIImageView()
        centerImageView.contentMode = .center
        addSubview(centerImageView)

        progressView = ProgressCircleView()
        progressView.isUserInteractionEnabled = false
        addSubview(progressView)

        topLabel = UILabel()
        topLabel.font = KQFont.unscaled(.label, weight: 400)
        addSubview(topLabel)

        bottomLabel = UILabel()
        bottomLabel.font = KQFont.unscaled(.label, weight: 400)
        addSubview(bottomLabel)
    }

    func installConstraints() {
        imageButton.snp.makeConstraints {
            $0.edges.equalTo(self)
        }

        centerImageView.snp.makeConstraints {
            $0.center.equalTo(self)
            $0.size.equalTo(Constants.CenterImageSize)
        }

        progressView.snp.makeConstraints {
            $0.center.equalTo(self)
            $0.size.equalTo(Constants.ProgressViewSize)
        }

        topLabel.snp.makeConstraints {
            $0.leading.equalTo(self).offset(Constants.LabelHorizontalOffset)
            $0.trailing.lessThanOrEqualTo(self).offset(-Constants.LabelHorizontalOffset)
            $0.bottom.equalTo(bottomLabel.snp.top)
        }

        bottomLabel.snp.makeConstraints {
            $0.leading.equalTo(self).offset(Constants.LabelHorizontalOffset)
            $0.trailing.lessThanOrEqualTo(self).offset(-Constants.LabelHorizontalOffset)
            $0.bottom.equalTo(self).offset(Constants.LabelBottomOffset)
        }
    }

    func imageNameWithUti(_ uti: String?, fileExtension: String?) -> String {
        guard let uti = uti else {
            return "chat-file-type-basic"
        }

        if UTTypeEqual(uti as CFString, kUTTypeGIF) {
            return "chat-file-type-gif"
        }
        else if UTTypeEqual(uti as CFString, kUTTypeHTML) {
            return "chat-file-type-html"
        }
        else if UTTypeEqual(uti as CFString, kUTTypeJPEG) {
            return "chat-file-type-jpg"
        }
        else if UTTypeEqual(uti as CFString, kUTTypeMP3) {
            return "chat-file-type-mp3"
        }
        else if UTTypeEqual(uti as CFString, kUTTypeMPEG) {
            return "chat-file-type-mpg"
        }
        else if UTTypeEqual(uti as CFString, kUTTypeMPEG4) {
            return "chat-file-type-mpg"
        }
        else if UTTypeEqual(uti as CFString, kUTTypePDF) {
            return "chat-file-type-pdf"
        }
        else if UTTypeEqual(uti as CFString, kUTTypePNG) {
            return "chat-file-type-png"
        }
        else if UTTypeEqual(uti as CFString, kUTTypeTIFF) {
            return "chat-file-type-tif"
        }
        else if UTTypeEqual(uti as CFString, kUTTypePlainText) {
            return "chat-file-type-txt"
        }

        guard let fileExtension = fileExtension else {
            return "chat-file-type-basic"
        }

        switch fileExtension {
            case "7z":
                return "chat-file-type-7zip"
            case "aac":
                return "chat-file-type-aac"
            case "avi":
                return "chat-file-type-avi"
            case "css":
                return "chat-file-type-css"
            case "csv":
                return "chat-file-type-csv"
            case "doc":
                return "chat-file-type-doc"
            case "ebup":
                return "chat-file-type-ebup"
            case "exe":
                return "chat-file-type-exe"
            case "fb2":
                return "chat-file-type-fb2"
            case "flv":
                return "chat-file-type-flv"
            case "mov":
                return "chat-file-type-mov"
            case "ogg":
                return "chat-file-type-ogg"
            case "otf":
                return "chat-file-type-otf"
            case "ppt":
                return "chat-file-type-ppt"
            case "psd":
                return "chat-file-type-psd"
            case "rar":
                return "chat-file-type-rar"
            case "tar":
                return "chat-file-type-tar"
            case "ttf":
                return "chat-file-type-ttf"
            case "wav":
                return "chat-file-type-wav"
            case "wma":
                return "chat-file-type-wma"
            case "xls":
                return "chat-file-type-xls"
            case "zip":
                return "chat-file-type-zip"
            default:
                return "chat-file-type-basic"
        }
    }
}

/// KHANDAQ (inbox #170 and #177, docs/MEDIA-BOX.md): the box of a photo or a video alone in its bubble, the same on
/// every client: 300 wide in the shape of the picture held between 3:4 and 16:9, a caption under it as wide as the box
/// between the bubble's paddings (AirBubbleLayout.inner). The picture fills it, aspect-filled, so one beyond those
/// shapes shows its middle (ChatGenericFileCell.setButtonImage); the viewer shows all of it. In points; tools/media-box
/// holds the vectors.
enum MediaBox {
    /// Section 2: the box at most this wide and this high.
    static let widest: CGFloat = 300
    static let highest: CGFloat = 400

    /// Sections 2 and 3: the box of a picture of that shape, upright (its size, or any multiple of it), rounded half
    /// up; nil for no shape. A picture smaller than the box takes the box all the same.
    static func box(for shape: CGSize) -> CGSize? {
        guard shape.width > 0, shape.height > 0 else {
            return nil
        }
        var width = shape.width
        var height = shape.height
        // Held between 3:4 and 16:9.
        if width * 4 < height * 3 {
            width = 3
            height = 4
        }
        else if width * 9 > height * 16 {
            width = 16
            height = 9
        }
        let high = (widest * height / width).rounded()
        if high > highest {
            // Not reached with the shapes held between 3:4 and 16:9 (300 by 3:4 is 400): as the rule says it.
            return CGSize(width: (highest * width / height).rounded(), height: highest)
        }
        return CGSize(width: widest, height: high)
    }

    /// Section 2, rule 4: the box in a bubble at most `room` wide, taken down in proportion.
    static func within(_ box: CGSize, room: CGFloat) -> CGSize {
        guard box.width > room, box.width > 0 else {
            return box
        }
        let wide = max(0, room)
        return CGSize(width: wide, height: (box.height * wide / box.width).rounded())
    }
}

/**
 KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 2.4, MEDIA-BOX.md 7.3): the button of a picture, whose tap can wait for
 the double tap of its message. A finger reaches its action through a tap of its own (`waitingTap`, named for
 QuickReactionTaps, which makes it wait on a line that takes the double tap), not through the button's own tracking,
 which still shows the press; a screen reader, a switch and a keyboard act on it at once, with the action the system
 sends it without a touch. It keeps its name and its role of a button.
 */
final class AirWaitingTapButton: UIButton {
    let waitingTap = UITapGestureRecognizer()

    override init(frame: CGRect) {
        super.init(frame: frame)
        waitingTap.name = QuickReactionTaps.waitsName
        // The press ends at the lift, whether the tap waits or not.
        waitingTap.delaysTouchesEnded = false
        waitingTap.addTarget(self, action: #selector(waitingTapped))
        addGestureRecognizer(waitingTap)
        // KHANDAQ (MSG-45, task 52): a button to VoiceOver, said here as the buttons of the bar say it; the system
        // gives a plain button that role only where its accessibility has loaded in the app.
        accessibilityTraits = UIAccessibilityTraitButton
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The button's own action of a touch is the tap's: dropped here, sent by the tap once it is a tap.
    override func sendAction(_ action: Selector, to target: Any?, for event: UIEvent?) {
        guard event?.type != .touches else {
            return
        }
        super.sendAction(action, to: target, for: event)
    }

    override func accessibilityActivate() -> Bool {
        sendActions(for: .touchUpInside)
        return true
    }

    @objc private func waitingTapped() {
        sendActions(for: .touchUpInside)
    }
}
