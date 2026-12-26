// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

// Pieces of the conversation with one person, drawn as design/system/index.html draws them: the link
// mark, the status mark of a message, the pinned strip, the "On its way" tray, the messages the network
// refused, the hint under the field, the path picture and the contact dossier. Every colour, size, radius, stroke and duration comes from
// DesignTokens.swift; nothing here moves without end, and with Reduce Motion every move becomes a fade
// of at most 120 ms (KQMotion.duration).

private extension UIView {
    var airIsRightToLeft: Bool {
        return effectiveUserInterfaceLayoutDirection == .rightToLeft
    }
}

private func airLabel(_ role: KQFontRole, weight: Int? = nil, color: UIColor, lines: Int = 1) -> UILabel {
    let label = UILabel()
    label.font = weight.map { KQFont.font(role, weight: $0) } ?? KQFont.font(role)
    label.adjustsFontForContentSizeCategory = true
    label.textColor = color
    label.numberOfLines = lines
    return label
}

// MARK: - Link mark

/// The 30 by 10 picture of the link beside the presence line: a solid green line straight to the
/// person, a green line through a small square for a relay, a dashed grey line to an empty circle when
/// there is no link. Your end is the leading one.
final class AirLinkMarkView: UIView {
    private let nearDot = CAShapeLayer()
    private let line = CAShapeLayer()
    private let relayBox = CAShapeLayer()
    private let farDot = CAShapeLayer()
    private(set) var state: AirLinkState = .none

    /// KHANDAQ (redesign v2, C07): the colours of the mark while there is a link and while there is none; the call
    /// screens draw it in their own (call-link, call-ink-2).
    var liveColor = KQColor.live {
        didSet {
            apply()
        }
    }

    var noneColor = KQColor.ink3 {
        didSet {
            apply()
        }
    }

    /// The colour the mark is drawn in now, for words written beside it in the same colour.
    var color: UIColor {
        return state != .none ? liveColor : noneColor
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = false
        isUserInteractionEnabled = false
        for shape in [line, relayBox, nearDot, farDot] {
            shape.lineWidth = KQStroke.mark
            shape.lineCap = kCALineCapRound
            layer.addSublayer(shape)
        }
        snp.makeConstraints {
            $0.width.equalTo(KQSize.linkMark)
            $0.height.equalTo(KQSize.linkMark / 3)
        }
        apply()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(_ state: AirLinkState) {
        self.state = state
        apply()
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let scale = bounds.width / 30
        let midY = bounds.midY
        func x(_ value: CGFloat) -> CGFloat {
            let scaled = value * scale
            return airIsRightToLeft ? bounds.width - scaled : scaled
        }
        let radius = 3 * scale
        nearDot.path = UIBezierPath(arcCenter: CGPoint(x: x(4), y: midY), radius: radius, startAngle: 0, endAngle: 2 * .pi, clockwise: true).cgPath
        farDot.path = UIBezierPath(arcCenter: CGPoint(x: x(26), y: midY), radius: radius, startAngle: 0, endAngle: 2 * .pi, clockwise: true).cgPath

        let path = UIBezierPath()
        switch state {
            case .direct:
                path.move(to: CGPoint(x: x(7), y: midY))
                path.addLine(to: CGPoint(x: x(23), y: midY))
                relayBox.path = nil
            case .relay:
                path.move(to: CGPoint(x: x(7), y: midY))
                path.addLine(to: CGPoint(x: x(12.5), y: midY))
                path.move(to: CGPoint(x: x(17.5), y: midY))
                path.addLine(to: CGPoint(x: x(23), y: midY))
                let side = 5 * scale
                let boxX = min(x(12.5), x(17.5))
                relayBox.path = UIBezierPath(roundedRect: CGRect(x: boxX, y: midY - side / 2, width: side, height: side), cornerRadius: scale).cgPath
            case .none:
                path.move(to: CGPoint(x: x(10), y: midY))
                path.addLine(to: CGPoint(x: x(20), y: midY))
                relayBox.path = nil
        }
        line.path = path.cgPath
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        apply()
    }

    private func apply() {
        let live = state != .none
        let color = airCGColor(self.color)
        nearDot.fillColor = color
        nearDot.strokeColor = UIColor.clear.cgColor
        line.strokeColor = color
        line.fillColor = UIColor.clear.cgColor
        line.lineDashPattern = live ? nil : [NSNumber(value: 2), NSNumber(value: 3)]
        relayBox.strokeColor = color
        relayBox.fillColor = UIColor.clear.cgColor
        farDot.strokeColor = color
        farDot.fillColor = live ? color : UIColor.clear.cgColor
    }
}

// MARK: - Status mark

/// What the mark of a message stands on: it keeps its meaning and takes the inks of its ground.
enum AirMarkGround: Equatable {
    /// A row outside the log: the tray, a refused message.
    case row
    /// A bubble.
    case bubble(AirBubbleFill)
    /// The service plate under a large emoji.
    case service
    /// The plate over a picture.
    case picture
}

/// The mark after one of our own messages: an amber clock in the tray, a faint clock while it leaves, one check when
/// sent, two when delivered, two in teal once seen, a red alert when refused. A change cross-fades. In a bubble the marks
/// are the same in every conversation, with a person and in a group (owner, 01.12.2026, bubbles): until then a group's
/// were in ink.
final class AirStatusMarkView: UIView {
    private let imageView = UIImageView()
    private(set) var status: AirEntryStatus = .none
    var ground = AirMarkGround.row {
        didSet {
            if ground != oldValue {
                imageView.tintColor = AirStatusMarkView.color(for: status, on: ground)
            }
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = false
        isUserInteractionEnabled = false
        imageView.contentMode = .scaleAspectFit
        addSubview(imageView)
        for axis in [UILayoutConstraintAxis.horizontal, .vertical] {
            setContentHuggingPriority(.required, for: axis)
            setContentCompressionResistancePriority(.required, for: axis)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var intrinsicContentSize: CGSize {
        return CGSize(width: KQSize.mark, height: KQSize.mark)
    }

    /// The meta keeps room for the mark only while it shows.
    override var isHidden: Bool {
        didSet {
            if isHidden != oldValue {
                superview?.invalidateIntrinsicContentSize()
                superview?.setNeedsLayout()
            }
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let side = KQSize.iconSmall
        imageView.frame = CGRect(x: (bounds.width - side) / 2, y: (bounds.height - side) / 2, width: side, height: side)
    }

    func set(_ status: AirEntryStatus, animated: Bool) {
        let changed = status != self.status
        self.status = status
        let update = {
            self.imageView.image = status.iconName.flatMap { AirIcon.image($0) }
            self.imageView.alpha = status == .sending ? 0.45 : 1
            self.imageView.tintColor = AirStatusMarkView.color(for: status, on: self.ground)
        }
        if animated && changed && window != nil {
            UIView.transition(with: imageView,
                              duration: KQMotion.duration(KQMotion.state),
                              options: [.transitionCrossDissolve, .beginFromCurrentState, .allowUserInteraction],
                              animations: update,
                              completion: nil)
        }
        else {
            update()
        }
        isHidden = status == .none
    }

    static func color(for status: AirEntryStatus, on ground: AirMarkGround) -> UIColor {
        switch status {
            case .transit:
                return ground == .picture ? KQColor.mediaTransit : KQColor.transit
            case .failed:
                return ground == .picture ? KQColor.mediaDanger : KQColor.danger
            case .seen:
                return ground == .picture ? KQColor.mediaSeen : KQColor.markSeen
            case .sending, .none:
                return AirStatusMarkView.metaInk(on: ground)
            case .sent, .delivered:
                // A row outside the log shows a message that has just left: its check is in ink.
                return ground == .row ? KQColor.ink : AirStatusMarkView.metaInk(on: ground)
        }
    }

    /// The ink of the time beside the mark.
    static func metaInk(on ground: AirMarkGround) -> UIColor {
        switch ground {
            case .row:
                return KQColor.ink3
            case .bubble(let fill):
                return fill.meta
            case .service:
                return KQColor.ink2
            case .picture:
                return KQColor.fixedWhite
        }
    }
}

// MARK: - Pinned strip

/// The pinned message under the header. KHANDAQ (redesign v2, C03/C06, the kit's pinned line `.km-pin`; Android
/// air_pinned_message_bar since 81d464f9e): the pin glyph and the title (at 500) in the action colour, the start of the
/// message after the title on the same line in the second ink, the cross kept at its end; 12 in, at least a touch target
/// high, a hairline under it. At the accessibility text sizes the words stand under the title, as the kit's line wraps.
final class AirPinnedStripView: UIControl {
    let textLabel = airLabel(.caption, weight: 400, color: KQColor.ink2)
    let closeButton = AirIconButton(icon: "x", label: String(localized: "air_pin_remove"))
    private let titleLabel = airLabel(.caption, weight: 500, color: KQColor.accent)
    private let icon = UIImageView(image: AirIcon.image("pin"))
    private let words = UIStackView()
    private let rule = UIView()

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.surface
        isAccessibilityElement = false
        accessibilityIdentifier = "air.chat.pinned"

        icon.tintColor = KQColor.accent
        icon.contentMode = .scaleAspectFit
        titleLabel.text = String(localized: "chat_pinned_banner_title")
        titleLabel.lineBreakMode = .byTruncatingTail
        textLabel.lineBreakMode = .byTruncatingTail
        // On one line the title keeps its words and the message gives way.
        titleLabel.setContentHuggingPriority(.required, for: .horizontal)
        titleLabel.setContentCompressionResistancePriority(.defaultHigh + 1, for: .horizontal)
        textLabel.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        rule.backgroundColor = KQColor.line

        words.addArrangedSubview(titleLabel)
        words.addArrangedSubview(textLabel)
        words.isUserInteractionEnabled = false
        arrangeForTextSize()
        addSubview(icon)
        addSubview(words)
        addSubview(closeButton)
        addSubview(rule)

        icon.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x12)
            // Level with the title, on one line and over the words alike.
            $0.centerY.equalTo(titleLabel)
            $0.size.equalTo(KQSize.iconSmall)
        }
        words.snp.makeConstraints {
            $0.leading.equalTo(icon.snp.trailing).offset(KQSpace.x6)
            $0.top.equalToSuperview().offset(KQSpace.x6)
            $0.bottom.equalToSuperview().offset(-KQSpace.x6)
            $0.trailing.lessThanOrEqualTo(closeButton.snp.leading).offset(-KQSpace.x4)
        }
        closeButton.snp.makeConstraints {
            $0.trailing.equalToSuperview().offset(-KQSpace.x4)
            $0.centerY.equalToSuperview()
        }
        rule.snp.makeConstraints {
            $0.leading.trailing.bottom.equalToSuperview()
            $0.height.equalTo(KQStroke.hairline)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            arrangeForTextSize()
        }
    }

    /// The title and the words on one line, 6 apart (one size, so one baseline); one under the other at the accessibility
    /// text sizes, where a line of both would leave the message no room.
    private func arrangeForTextSize() {
        let stacked = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        words.axis = stacked ? .vertical : .horizontal
        words.alignment = stacked ? .leading : .center
        words.spacing = stacked ? KQSpace.x2 : KQSpace.x6
        textLabel.numberOfLines = stacked ? 2 : 1
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.selected : KQColor.surface
        }
    }

    /// KHANDAQ (inbox #110): `title` says which of the pins of the chat this is, "Pinned Message 2 of 3" (ChatPins.title).
    func configure(title: String, text: String) {
        titleLabel.text = title
        textLabel.text = text
    }

    /// The strip reads as one button, the close button stays a second element.
    override var accessibilityElements: [Any]? {
        get {
            let strip = UIAccessibilityElement(accessibilityContainer: self)
            strip.accessibilityLabel = (titleLabel.text ?? "") + SpokenJoin.current.afterLabel + (textLabel.text ?? "")
            strip.accessibilityTraits = UIAccessibilityTraitButton
            strip.accessibilityHint = String(localized: "air_pin_jump_hint")
            strip.accessibilityFrameInContainerSpace = bounds
            return [strip, closeButton]
        }
        set {}
    }

    override func accessibilityActivate() -> Bool {
        sendActions(for: .touchUpInside)
        return true
    }
}

// MARK: - Entry rows outside the log

/// One message of the In transit tray: time column, text, status mark. At the accessibility text sizes the
/// time stands above the text (AirEntryMetrics.stacksTime).
final class AirEntryRowView: UIControl {
    let timeLabel = airLabel(.caption, color: KQColor.ink3)
    let textLabel = airLabel(.body, color: KQColor.ink, lines: 2)
    let mark = AirStatusMarkView()
    /// KHANDAQ (redesign v2, C03 queue): the pencil at the end of an entry of the tray that can be edited
    /// (showsTrayLook); a tap edits it as the sheet's Edit does.
    let editButton = AirIconButton(icon: "pencil", label: String(localized: "chat_edit_action"))
    var onEdit: (() -> Void)?
    private var textTrailingToMark: Constraint?
    private var textTrailingToEdit: Constraint?
    private var textTrailingToEdge: Constraint?
    /// KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): the photo or the video of the entry, small before its
    /// words; only an entry of a picture has it.
    let pictureView = UIImageView()
    private var timeWidth: Constraint?
    private var textLeadingToTime: Constraint?
    private var textLeadingToEdge: Constraint?
    private var textTopToEdge: Constraint?
    private var textTopToTime: Constraint?
    private var textBottom: Constraint?
    private var pictureConstraints: [Constraint] = []
    private var picturePath: String?

    override init(frame: CGRect) {
        super.init(frame: frame)
        timeLabel.font = KQFont.tabular(KQFont.font(.caption))
        textLabel.lineBreakMode = .byTruncatingTail
        pictureView.contentMode = .scaleAspectFill
        pictureView.clipsToBounds = true
        pictureView.layer.cornerRadius = KQRadius.small
        pictureView.backgroundColor = KQColor.sunken
        pictureView.isHidden = true
        for view in [timeLabel, textLabel, mark, pictureView] as [UIView] {
            view.isUserInteractionEnabled = false
            addSubview(view)
        }
        editButton.restingTint = KQColor.transit
        editButton.isHidden = true
        editButton.accessibilityIdentifier = "air.chat.tray.edit"
        editButton.addTarget(self, action: #selector(editTapped), for: .touchUpInside)
        addSubview(editButton)
        editButton.snp.makeConstraints {
            // The glyph at the end of the words' column, its target reaching past it.
            $0.trailing.equalToSuperview().offset((KQSize.targetIos - KQSize.icon) / 2)
            $0.centerY.equalToSuperview()
        }
        timeLabel.snp.makeConstraints {
            $0.leading.equalToSuperview()
            $0.top.equalToSuperview().offset(KQSpace.x4 + KQSpace.x2)
            // The column of the transcript, so the text lines up with the log at every text size.
            timeWidth = $0.width.equalTo(AirEntryMetrics.timeColumnWidth()).constraint
        }
        textLabel.snp.makeConstraints {
            textLeadingToTime = $0.leading.equalTo(timeLabel.snp.trailing).offset(KQSpace.x10).constraint
            textLeadingToEdge = $0.leading.equalToSuperview().constraint
            textTopToEdge = $0.top.equalToSuperview().offset(KQSpace.x4).constraint
            textTopToTime = $0.top.equalTo(timeLabel.snp.bottom).offset(KQSpace.x2).constraint
            textBottom = $0.bottom.equalToSuperview().offset(-KQSpace.x4).constraint
            textTrailingToMark = $0.trailing.equalTo(mark.snp.leading).offset(-KQSpace.x10).constraint
            textTrailingToEdit = $0.trailing.equalTo(editButton.snp.leading).constraint
            textTrailingToEdge = $0.trailing.equalToSuperview().constraint
        }
        textTrailingToEdit?.deactivate()
        textTrailingToEdge?.deactivate()
        mark.snp.makeConstraints {
            $0.trailing.equalToSuperview()
            $0.top.equalToSuperview().offset(KQSpace.x4 + KQSpace.x2)
        }
        timeLabel.setContentHuggingPriority(.required, for: .horizontal)
        timeLabel.adjustsFontSizeToFitWidth = true
        timeLabel.minimumScaleFactor = 0.7
        applyTimePlacement()
    }

    /// KHANDAQ (redesign v2, C03 queue; the kit's tray): an entry of the tray: the time in the colour of waiting, the
    /// words in ink, no mark of its own (the heading says once that they wait; VoiceOver still hears it of each), and
    /// the pencil at the end when it can be edited.
    func showsTrayLook(editable: Bool) {
        timeLabel.textColor = KQColor.transit
        mark.isHidden = true
        editButton.isHidden = !editable
        textTrailingToMark?.deactivate()
        if editable {
            textTrailingToEdge?.deactivate()
            textTrailingToEdit?.activate()
        }
        else {
            textTrailingToEdit?.deactivate()
            textTrailingToEdge?.activate()
        }
    }

    @objc private func editTapped() {
        onEdit?()
    }

    /// The time beside the text, or above it at the accessibility text sizes.
    private func applyTimePlacement() {
        if AirEntryMetrics.stacksTime() {
            textLeadingToTime?.deactivate()
            textTopToEdge?.deactivate()
            textLeadingToEdge?.activate()
            textTopToTime?.activate()
        }
        else {
            textLeadingToEdge?.deactivate()
            textTopToTime?.deactivate()
            textLeadingToTime?.activate()
            textTopToEdge?.activate()
        }
    }

    /// The picture of an entry of a photo or a video, read small off the main thread; nil for any other entry.
    func setPicture(_ picture: AirTrayPicture?) {
        showPicture(picture != nil)
        guard let picture = picture else {
            picturePath = nil
            pictureView.image = nil
            return
        }
        guard picture.path != picturePath else {
            return
        }
        picturePath = picture.path
        pictureView.image = nil
        AirTrayPictures.load(picture) { [weak self] image in
            guard let self = self, self.picturePath == picture.path else {
                return
            }
            self.pictureView.image = image
        }
    }

    /// The picture stands where the words began and the words move after it; the entry is as tall as the taller.
    private func showPicture(_ shows: Bool) {
        guard shows == pictureView.isHidden else {
            return
        }
        let room = shows ? KQSize.tilePhone + KQSpace.x8 : 0
        textLeadingToTime?.update(offset: KQSpace.x10 + room)
        textLeadingToEdge?.update(offset: room)
        pictureView.isHidden = !shows
        guard shows else {
            pictureConstraints.forEach { $0.deactivate() }
            textBottom?.activate()
            return
        }
        textBottom?.deactivate()
        guard pictureConstraints.isEmpty else {
            pictureConstraints.forEach { $0.activate() }
            return
        }
        var made: [Constraint] = []
        pictureView.snp.makeConstraints {
            made.append($0.size.equalTo(KQSize.tilePhone).constraint)
            made.append($0.trailing.equalTo(textLabel.snp.leading).offset(-KQSpace.x8).constraint)
            made.append($0.top.equalTo(textLabel.snp.top).constraint)
            made.append($0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x4).constraint)
            made.append($0.bottom.equalToSuperview().offset(-KQSpace.x4).priority(.low).constraint)
        }
        textLabel.snp.makeConstraints {
            made.append($0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x4).constraint)
            made.append($0.bottom.equalToSuperview().offset(-KQSpace.x4).priority(.low).constraint)
        }
        pictureConstraints = made
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? 0.6 : 1
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        guard previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory else {
            return
        }
        // A tabular font has a fixed size, so it is made again for the new text size.
        timeLabel.font = KQFont.tabular(KQFont.font(.caption))
        timeWidth?.update(offset: AirEntryMetrics.timeColumnWidth())
        applyTimePlacement()
    }
}

/// An item of the tray or of the refused list.
struct AirQueueItem: Equatable {
    let id: String
    let text: String
    let time: String
    let status: AirEntryStatus
    /// What VoiceOver reads for it when its words alone do not say what it is: "Photo, Dunes at noon".
    var spoken: String? = nil
    /// KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): the photo or the video it shows small before its
    /// words.
    var picture: AirTrayPicture? = nil
    /// KHANDAQ (redesign v2, C03 queue): the entry can be edited where it waits (ChatMessageEditRules, asked when the
    /// tray is made, never in the row): its row shows the pencil.
    var editable = false
}

/// The file of a photo or a video an entry of the tray shows.
struct AirTrayPicture: Equatable {
    let path: String
    let isVideo: Bool
}

/// The pictures of the tray's photos and videos, read small off the main thread and kept until another space opens.
enum AirTrayPictures {
    private static let cache: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.countLimit = 60
        return cache
    }()

    static func load(_ picture: AirTrayPicture, completion: @escaping (UIImage?) -> Void) {
        let key = picture.path as NSString
        if let cached = cache.object(forKey: key) {
            completion(cached)
            return
        }
        let done: (UIImage?) -> Void = { image in
            if let image = image {
                cache.setObject(image, forKey: key)
            }
            completion(image)
        }
        if picture.isVideo {
            ChatFileMediaLoader.loadPreview(at: picture.path) { preview in
                done(preview?.image)
            }
            return
        }
        // Cut to a square: the shorter side of the picture fills the tile.
        let side = KQSize.tilePhone * UIScreen.main.scale * 2
        DispatchQueue.global(qos: .userInitiated).async {
            let image = ChatFileMediaLoader.downsampledImage(at: picture.path, maxPixelSide: side)
            DispatchQueue.main.async {
                done(image)
            }
        }
    }

    /// KHANDAQ (task 18, I9): another space opens: the pictures of its files go.
    static func forget() {
        cache.removeAllObjects()
    }
}

// MARK: - The "On its way" tray

/// Messages waiting for the person, between the log and the field, on the pale amber of transit. On a
/// phone it rests as one line ("3 on their way") and opens with a tap; each message can then be edited
/// or cancelled until it leaves. When the person comes online the messages leave one by one, 90 ms
/// apart, and the tray folds away.
final class AirTrayView: UIView {
    var onToggle: ((Bool) -> Void)?
    var onItemTap: ((String, UIView) -> Void)?
    var onItemAction: ((String, AirTrayAction) -> Void)?
    /// Called inside animations so the screen around the tray moves with it.
    var layoutHost: (() -> Void)?

    private(set) var isExpanded = false
    private(set) var items: [AirQueueItem] = []
    /// While the keyboard is up the hint under the field already says that the messages wait, so the
    /// open tray drops its explanation and leaves the room to the log; VoiceOver still reads it.
    var hidesDetail = false {
        didSet {
            if hidesDetail != oldValue {
                applyExpanded()
            }
        }
    }
    /// At the accessibility text sizes the whole tray folds away while the keyboard is up: the hint under
    /// the field says that the messages wait, and its two lines of title left the log no room at AX5.
    var foldsAway = false {
        didSet {
            if foldsAway != oldValue {
                isHidden = items.isEmpty || foldsAway
            }
        }
    }

    private let box = UIView()
    private let header = UIControl()
    private let headRow = UIStackView()
    private let clock = UIImageView(image: AirIcon.image("clock-3"))
    /// Wraps at its words: at the large text sizes "In transit: 5 messages" lost its end on one line.
    private let titleLabel = airLabel(.label, color: KQColor.transit, lines: 0)
    private let chevron = UIImageView(image: AirIcon.image("chevron-down"))
    /// KHANDAQ (redesign v2, C03 queue; the kit's tray): why they wait, on the heading's line in the colour of waiting,
    /// folded and open; under the messages, scrolling with them, at the accessibility text sizes.
    private let subLabel = airLabel(.caption, color: KQColor.transit, lines: 0)
    private let itemsScroll = UIScrollView()
    private let itemsStack = UIStackView()
    private let column = UIStackView()
    private var rows: [String: AirEntryRowView] = [:]
    private var collapsedTitle = ""
    private var expandedTitle = ""

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "air.chat.tray"

        // KHANDAQ (redesign v2, C03 queue; the kit's .tray): on honey (transit-tray) at the corners of a card of the
        // phone, the clock and the heading (tray-title) in the colour of waiting with the reason after them on one
        // line, the chevron at the end.
        box.backgroundColor = KQColor.transitTray
        box.layer.cornerRadius = KQRadius.cardPhone
        box.layer.cornerCurve = .continuous
        box.clipsToBounds = true
        addSubview(box)

        clock.tintColor = KQColor.transit
        clock.contentMode = .scaleAspectFit
        chevron.tintColor = KQColor.transit
        chevron.contentMode = .scaleAspectFit
        titleLabel.font = KQFont.tabular(KQFont.font(.trayTitle))
        titleLabel.setContentHuggingPriority(.required, for: .horizontal)
        titleLabel.setContentCompressionResistancePriority(.defaultHigh, for: .horizontal)
        subLabel.setContentHuggingPriority(.defaultLow, for: .horizontal)
        subLabel.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)

        // The room left goes to a spacer before the chevron, so the reason keeps its width and the chevron its end
        // also while the reason is hidden.
        let spacer = UIView()
        spacer.setContentHuggingPriority(.defaultLow - 1, for: .horizontal)
        [clock, titleLabel, subLabel, spacer, chevron].forEach { headRow.addArrangedSubview($0) }
        headRow.axis = .horizontal
        headRow.alignment = .center
        headRow.spacing = KQSpace.x8
        headRow.isUserInteractionEnabled = false
        header.addSubview(headRow)
        header.addTarget(self, action: #selector(headerTapped), for: .touchUpInside)
        header.isAccessibilityElement = true
        header.accessibilityTraits = UIAccessibilityTraitButton
        header.accessibilityIdentifier = "air.chat.tray.header"
        headRow.snp.makeConstraints {
            $0.leading.trailing.equalToSuperview()
            $0.centerY.equalToSuperview()
            $0.top.greaterThanOrEqualToSuperview()
            $0.bottom.lessThanOrEqualToSuperview()
            // The header hugs its row above the minimum height, so the log keeps the rest of the screen.
            $0.top.equalToSuperview().priority(.low)
        }
        header.snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.targetIos - 2 * KQSpace.x6)
        }
        clock.snp.makeConstraints {
            $0.size.equalTo(KQSize.iconSmall)
        }
        chevron.snp.makeConstraints {
            $0.size.equalTo(KQSize.iconSmall)
        }

        itemsStack.axis = .vertical
        itemsStack.spacing = 0
        itemsScroll.addSubview(itemsStack)
        itemsScroll.showsVerticalScrollIndicator = true
        itemsScroll.alwaysBounceVertical = false
        itemsStack.snp.makeConstraints {
            $0.edges.equalToSuperview()
            $0.width.equalToSuperview()
        }
        itemsScroll.snp.makeConstraints {
            $0.height.equalTo(itemsStack).priority(.low)
            $0.height.lessThanOrEqualTo(UIScreen.main.bounds.height * 0.28)
        }

        column.axis = .vertical
        column.spacing = KQSpace.x2
        column.addArrangedSubview(header)
        column.addArrangedSubview(itemsScroll)
        box.addSubview(column)

        box.snp.makeConstraints {
            $0.top.equalToSuperview()
            $0.leading.equalToSuperview().offset(KQSpace.x12)
            $0.trailing.equalToSuperview().offset(-KQSpace.x12)
            $0.bottom.equalToSuperview().offset(-KQSpace.x10)
        }
        column.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x8)
            $0.leading.equalToSuperview().offset(KQSpace.x12)
            $0.trailing.equalToSuperview().offset(-KQSpace.x12)
            $0.bottom.equalToSuperview().offset(-KQSpace.x6)
        }

        arrangeForTextSize()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        box.backgroundColor = KQColor.transitTray
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            arrangeForTextSize()
        }
    }

    /// At the accessibility text sizes the explanation scrolls with the messages: open, it took six lines
    /// at AX5, the screen had no room left for the messages and the title lost its end. On a full screen
    /// the scroll gives way first; the title and the words of the field stay whole.
    private func arrangeForTextSize() {
        let scrolls = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        if scrolls, subLabel.superview !== itemsStack {
            itemsStack.insertArrangedSubview(subLabel, at: 0)
            itemsStack.setCustomSpacing(KQSpace.x4, after: subLabel)
        }
        else if !scrolls, subLabel.superview !== headRow {
            headRow.insertArrangedSubview(subLabel, at: 2)
        }
        applyExpanded()
    }

    /// `collapsed` is the one line at rest, `expanded` the heading when open, `detail` the line under it.
    func configure(items: [AirQueueItem], collapsed: String, expanded: String, detail: String) {
        self.items = items
        collapsedTitle = collapsed
        expandedTitle = expanded
        subLabel.text = detail

        var kept: [String: AirEntryRowView] = [:]
        itemsStack.arrangedSubviews.filter { $0 !== subLabel }.forEach { $0.removeFromSuperview() }
        let join = SpokenJoin.current
        for item in items {
            let row = rows[item.id] ?? makeRow(id: item.id)
            row.timeLabel.text = item.time
            row.textLabel.text = item.text
            row.setPicture(item.picture)
            row.mark.set(item.status, animated: rows[item.id] != nil)
            row.alpha = 1
            row.transform = .identity
            row.accessibilityLabel = item.spoken ?? item.text
            row.accessibilityValue = [item.time, item.status.spokenText].compactMap { $0 }.joined(separator: join.parts)
            row.accessibilityHint = String(localized: "air_tray_item_hint")
            row.accessibilityCustomActions = [
                UIAccessibilityCustomAction(name: String(localized: "chat_edit_action"), target: self, selector: #selector(editAction(_:))),
                UIAccessibilityCustomAction(name: String(localized: "air_tray_cancel"), target: self, selector: #selector(cancelAction(_:))),
            ]
            row.accessibilityIdentifier = "air.chat.tray.item"
            row.showsTrayLook(editable: item.editable)
            let id = item.id
            row.onEdit = { [weak self] in
                self?.onItemAction?(id, .edit)
            }
            kept[item.id] = row
            itemsStack.addArrangedSubview(row)
        }
        rows = kept
        isHidden = items.isEmpty || foldsAway
        applyExpanded()
    }

    func setExpanded(_ expanded: Bool, animated: Bool) {
        guard expanded != isExpanded else {
            return
        }
        isExpanded = expanded
        let changes = {
            self.applyExpanded()
            self.layoutHost?()
        }
        if animated {
            UIView.animate(withDuration: KQMotion.duration(KQMotion.layout), delay: 0, options: [.beginFromCurrentState, .curveEaseOut], animations: changes, completion: nil)
        }
        else {
            changes()
        }
        UIAccessibilityPostNotification(UIAccessibilityLayoutChangedNotification, header)
    }

    /// The messages that just left: each fades up and away, 90 ms after the one before; then the tray
    /// folds. With Reduce Motion they fade together.
    func depart(ids: [String], completion: @escaping () -> Void) {
        let leaving = ids.compactMap { rows[$0] }
        guard !isHidden, !leaving.isEmpty else {
            completion()
            return
        }
        let reduce = UIAccessibilityIsReduceMotionEnabled()
        let step = reduce ? 0 : KQMotion.stagger
        let duration = KQMotion.duration(KQMotion.state)
        for (index, row) in leaving.enumerated() {
            UIView.animate(withDuration: duration, delay: step * Double(index), options: [.curveEaseOut], animations: {
                row.alpha = 0
                if !reduce {
                    row.transform = CGAffineTransform(translationX: 0, y: -KQSpace.x8)
                }
            }, completion: nil)
        }
        let total = step * Double(max(0, leaving.count - 1)) + duration
        DispatchQueue.main.asyncAfter(deadline: .now() + total) {
            completion()
        }
    }

    /// Folds the tray away: its height closes over the layout duration, or it fades with Reduce Motion.
    func fold(completion: (() -> Void)? = nil) {
        guard !isHidden else {
            completion?()
            return
        }
        UIView.animate(withDuration: KQMotion.duration(KQMotion.layout), delay: 0, options: [.curveEaseOut], animations: {
            self.alpha = 0
            self.isHidden = true
            self.layoutHost?()
        }, completion: { _ in
            self.alpha = 1
            completion?()
        })
    }

    private func applyExpanded() {
        let count = items.count
        titleLabel.text = isExpanded ? expandedTitle : collapsedTitle
        // The reason stands on the heading's line folded and open; under the messages (the accessibility sizes) only
        // while they show.
        let inHeading = subLabel.superview === headRow
        subLabel.isHidden = hidesDetail || (subLabel.text ?? "").isEmpty || (!inHeading && !isExpanded)
        let detailScrolls = subLabel.superview === itemsStack && !subLabel.isHidden
        itemsScroll.isHidden = !isExpanded || (count == 0 && !detailScrolls)
        chevron.transform = isExpanded ? CGAffineTransform(rotationAngle: .pi) : .identity
        header.accessibilityLabel = titleLabel.text
        header.accessibilityValue = subLabel.isHidden ? nil : subLabel.text
        header.accessibilityHint = String(localized: isExpanded ? "air_tray_collapse_hint" : "air_tray_expand_hint")
    }

    /// KHANDAQ (APP-13 i17, docs/SPOKEN.md section 4, the third way): where the entry `id` shows: its row while the
    /// tray is open, the heading while it is folded, which says how many wait and why; nil when the tray has no such
    /// entry.
    func place(of id: String) -> UIView? {
        guard let row = rows[id] else {
            return nil
        }
        return isExpanded ? row : header
    }

    private func makeRow(id: String) -> AirEntryRowView {
        let row = AirEntryRowView()
        row.accessibilityIdentifier = id
        row.isAccessibilityElement = true
        row.accessibilityTraits = UIAccessibilityTraitButton
        row.addTarget(self, action: #selector(rowTapped(_:)), for: .touchUpInside)
        row.snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.targetIos - KQSpace.x12)
        }
        return row
    }

    private func id(of row: UIView) -> String? {
        return rows.first(where: { $0.value === row })?.key
    }

    @objc private func headerTapped() {
        setExpanded(!isExpanded, animated: true)
        onToggle?(isExpanded)
    }

    @objc private func rowTapped(_ sender: AirEntryRowView) {
        guard let id = id(of: sender) else {
            return
        }
        onItemTap?(id, sender)
    }

    @objc private func editAction(_ action: UIAccessibilityCustomAction) -> Bool {
        return performAction(.edit)
    }

    @objc private func cancelAction(_ action: UIAccessibilityCustomAction) -> Bool {
        return performAction(.cancel)
    }

    private func performAction(_ action: AirTrayAction) -> Bool {
        guard let focused = UIAccessibilityFocusedElement(UIAccessibilityNotificationVoiceOverIdentifier) as? UIView,
              let id = id(of: focused) else {
            return false
        }
        onItemAction?(id, action)
        return true
    }
}

enum AirTrayAction {
    case edit
    case cancel
}

// MARK: - Refused messages

/// Messages the network refused, at the foot of the log: each with its red mark and "Not sent. Retry"
/// under the text. They take their own height; where the screen gives them less (at the accessibility
/// text sizes the log keeps half the room, ChatPrivateController), they scroll. KHANDAQ (redesign v2, C03 delivery;
/// mockup delivery-light): each on the kit's refused bubble, the failure fill (danger-soft) in the shape of a bubble
/// of ours, the tail corner at its author's end, 12 from the sides as the log's bubbles.
final class AirFailedListView: UIView {
    /// Retry of the text with the id, pressed: its button.
    var onRetry: ((String, UIView) -> Void)?
    var onItemTap: ((String, UIView) -> Void)?

    private let scroll = UIScrollView()
    private let stack = UIStackView()
    /// The bubble of a refused text: its entry and its Retry on the failure fill.
    private struct Refused {
        let bubble: UIView
        let fill: AirBubbleFillView
        let row: AirEntryRowView
        let retry: AirQuietButton
    }
    /// KHANDAQ (APP-13 i17): the bubbles by the id of their text, kept while the text waits here.
    private var shown: [String: Refused] = [:]

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "air.chat.failed"
        backgroundColor = KQColor.surface
        stack.axis = .vertical
        stack.spacing = 0
        scroll.showsVerticalScrollIndicator = true
        scroll.alwaysBounceVertical = false
        scroll.addSubview(stack)
        addSubview(scroll)
        stack.snp.makeConstraints {
            $0.edges.equalToSuperview()
            $0.width.equalToSuperview()
        }
        stack.spacing = AirBubbleMetrics.gapInRun
        scroll.snp.makeConstraints {
            $0.top.equalToSuperview()
            $0.bottom.equalToSuperview().offset(-KQSpace.x6)
            $0.leading.equalToSuperview().offset(KQSpacing.chat)
            $0.trailing.equalToSuperview().offset(-KQSpacing.chat)
            $0.height.equalTo(stack).priority(.low)
        }
        isHidden = true
    }

    /// The corners of a refused bubble: round, the bottom one at its author's end the tail's, as the last bubble of a
    /// run of ours (AirBubbleCorners.of).
    static func refusedCorners(rightToLeft: Bool) -> AirBubbleCorners {
        let round = KQRadius.bubble
        let tail = KQRadius.tail
        return rightToLeft ? AirBubbleCorners(topLeft: round, topRight: round, bottomLeft: tail, bottomRight: round)
                           : AirBubbleCorners(topLeft: round, topRight: round, bottomLeft: round, bottomRight: tail)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// KHANDAQ (APP-13 i17, docs/SPOKEN.md section 4, the third way; as the tray keeps its entries): the bubble of a
    /// text that stays is kept by its id, VoiceOver's focus in it with it, as another comes or goes; its time, words
    /// and the words of the language are set anew. Every bubble was made again at each change, and a focus in one that
    /// stayed was lost with it.
    func configure(items: [AirQueueItem]) {
        let ids = Set(items.map { $0.id })
        for (id, gone) in shown where !ids.contains(id) {
            gone.bubble.removeFromSuperview()
        }
        shown = shown.filter { ids.contains($0.key) }
        let join = SpokenJoin.current
        for (index, item) in items.enumerated() {
            let refused = shown[item.id] ?? makeRefused()
            shown[item.id] = refused
            refused.row.timeLabel.text = item.time
            refused.row.textLabel.text = item.text
            refused.row.accessibilityLabel = item.text
            refused.row.accessibilityValue = [item.time, AirEntryStatus.failed.spokenText].compactMap { $0 }
                .joined(separator: join.parts)
            refused.row.accessibilityHint = String(localized: "air_failed_item_hint")
            refused.retry.setTitle(String(localized: "air_failed_retry"))
            refused.retry.accessibilityHint = String(localized: "air_failed_retry_hint")
            refused.fill.show(KQColor.dangerSoft, corners: AirFailedListView.refusedCorners(
                rightToLeft: effectiveUserInterfaceLayoutDirection == .rightToLeft))
            // A bubble kept moves to its place among the arranged ones and stays a subview all along.
            if let at = stack.arrangedSubviews.firstIndex(of: refused.bubble) {
                if at != index {
                    stack.removeArrangedSubview(refused.bubble)
                    stack.insertArrangedSubview(refused.bubble, at: index)
                }
            }
            else {
                stack.insertArrangedSubview(refused.bubble, at: index)
            }
        }
        isHidden = items.isEmpty
    }

    /// KHANDAQ (APP-13 i17): Retry of the text `id`, nil when it does not wait here.
    func retry(of id: String) -> UIView? {
        return shown[id]?.retry
    }

    /// A refused bubble: the entry, its Retry under the words, on the failure fill.
    private func makeRefused() -> Refused {
        let row = AirEntryRowView()
        row.mark.set(.failed, animated: false)
        row.isAccessibilityElement = true
        row.accessibilityTraits = UIAccessibilityTraitButton
        row.accessibilityIdentifier = "air.chat.failed.item"
        row.addTarget(self, action: #selector(rowTapped(_:)), for: .touchUpInside)

        let retry = AirQuietButton(title: String(localized: "air_failed_retry"), color: KQColor.danger)
        retry.accessibilityIdentifier = "air.chat.failed.retry"
        retry.addTarget(self, action: #selector(retryTapped(_:)), for: .touchUpInside)
        let retryRow = UIView()
        retryRow.addSubview(retry)
        // The words on the failure fill: ink, the second ink and danger have their contrast on it (tokens.json).
        row.timeLabel.textColor = KQColor.ink2

        // The refused bubble under the entry and its Retry.
        let bubble = UIView()
        bubble.accessibilityIdentifier = "air.chat.failed.bubble"
        let fill = AirBubbleFillView()
        bubble.addSubview(fill)
        bubble.addSubview(row)
        bubble.addSubview(retryRow)
        fill.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        row.snp.makeConstraints {
            $0.top.equalToSuperview().offset(AirBubbleMetrics.paddingY)
            $0.leading.equalToSuperview().offset(AirBubbleMetrics.paddingX)
            $0.trailing.equalToSuperview().offset(-AirBubbleMetrics.paddingX)
        }
        retryRow.snp.makeConstraints {
            $0.top.equalTo(row.snp.bottom)
            $0.leading.trailing.equalTo(row)
            $0.bottom.equalToSuperview().offset(-KQSpace.x4)
        }
        // Retry under the words, the quiet button's own inset before them.
        retry.snp.makeConstraints {
            $0.top.bottom.equalToSuperview()
            $0.leading.equalTo(row.textLabel).offset(-KQSpace.x4)
            $0.trailing.lessThanOrEqualToSuperview()
        }
        return Refused(bubble: bubble, fill: fill, row: row, retry: retry)
    }

    @objc private func rowTapped(_ sender: UIView) {
        guard let id = shown.first(where: { $0.value.row === sender })?.key else {
            return
        }
        onItemTap?(id, sender)
    }

    @objc private func retryTapped(_ sender: UIView) {
        guard let id = shown.first(where: { $0.value.retry === sender })?.key else {
            return
        }
        onRetry?(id, sender)
    }
}

// MARK: - Retry's focus

/**
 KHANDAQ (APP-13 i17, docs/SPOKEN.md section 4, the third way; Android's AirRetryFocus, APP-13 a9): Retry of a text of
 ours not sent sends it again, and its bubble over the field goes at the press: VoiceOver's focus that stood on Retry
 went with it, to wherever VoiceOver put it then. It follows the text to where the text shows again, as the person stays
 with the message the choice was about: refused again, to Retry of the bubble it comes back as; waiting for the person,
 to its entry in the tray, or to the tray's heading while the tray is folded, which says how many wait and why; gone to
 the person, to its entry in the log. Once, within `follow` of the press, and with the conversation in front (its
 `open`, AirChatSpeech.isOpen): later, or under a lock or another screen, the focus moves nowhere. A press with no focus
 of VoiceOver on Retry, a finger's, moves none. Main thread.
 */
final class AirRetryFocus {
    /// How long a press of Retry waits for its text to show again: past it, no focus moves (Android's FOLLOW_MS).
    static let follow: TimeInterval = 2

    /// Whether VoiceOver's focus stands on `view`; the tests say where it stands.
    static var isFocused: (UIView) -> Bool = { view in
        return view.accessibilityElementIsFocused()
    }
    /// What gives VoiceOver's focus to an element; the tests listen here.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }
    /// The clock of the wait, in seconds; the tests put their own.
    static var now: () -> TimeInterval = {
        return ProcessInfo.processInfo.systemUptime
    }

    /// Counts the presses: what an earlier one told moves nothing.
    private var presses = 0
    /// The press whose focus waits, nil when none waits.
    private var waiting: Int?
    /// When the wait of that press ends.
    private var until: TimeInterval = 0
    /// What the focus waits for, once the send told it: the message toxcore took, or the bubble the text came back as.
    private var followed: String?

    /// Retry `retry` is pressed: VoiceOver's focus on it, if it stands there, waits for the text. Returns the press, by
    /// which its send tells where the text shows (`became`).
    func pressed(_ retry: UIView?) -> Int {
        presses += 1
        let focused = retry.map { AirRetryFocus.isFocused($0) } ?? false
        waiting = focused ? presses : nil
        until = AirRetryFocus.now() + AirRetryFocus.follow
        followed = nil
        return presses
    }

    /// The text of `press` shows again as `id`: the message toxcore took, or the bubble of its refusal.
    func became(_ id: String, press: Int) {
        guard waiting == press else {
            return
        }
        followed = id
    }

    /// What the focus waits for now: nil when nothing does, or once `follow` went by.
    func awaited() -> String? {
        guard waiting != nil, let id = followed else {
            return nil
        }
        guard AirRetryFocus.now() <= until else {
            stop()
            return nil
        }
        return id
    }

    /// `id` shows at `place`: the focus that waits for it goes there, if `open` says the conversation is in front with
    /// `place` on its screen; then nothing waits, whether it went or not.
    func cameTo(_ id: String, place: UIView, open: (UIView) -> Bool) {
        guard awaited() == id else {
            return
        }
        stop()
        guard open(place) else {
            return
        }
        AirRetryFocus.post(UIAccessibilityLayoutChangedNotification, place)
    }

    /// Nothing waits any more.
    func stop() {
        waiting = nil
        followed = nil
    }
}

/// The quiet button of the design system (.kq-btn-quiet): underlined words without a plate, drawn 28
/// high and taking a touch 44 high. Grey words darken to ink when pressed; red words stay red.
final class AirQuietButton: UIControl {
    private let titleLabel = UILabel()
    private let color: UIColor
    private var title: String

    /// KHANDAQ (redesign v2): a link of the kit by default, in the action colour and without a line under it; a caller's
    /// own colour (ink, ink-2, danger) keeps the line, which tells it from plain words.
    init(title: String, color: UIColor = KQColor.accent) {
        self.color = color
        self.title = title
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = title
        titleLabel.adjustsFontForContentSizeCategory = true
        titleLabel.numberOfLines = 0
        titleLabel.isUserInteractionEnabled = false
        addSubview(titleLabel)
        titleLabel.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x4)
            $0.trailing.equalToSuperview().offset(-KQSpace.x4)
            $0.top.greaterThanOrEqualToSuperview()
            $0.bottom.lessThanOrEqualToSuperview()
            $0.centerY.equalToSuperview()
            // Hugs the words above the minimum height instead of taking whatever room is left.
            $0.top.equalToSuperview().priority(.low)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.controlSmall)
        }
        apply()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            apply()
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        apply()
    }

    func setTitle(_ title: String) {
        self.title = title
        accessibilityLabel = title
        apply()
    }

    private func apply() {
        let words = isHighlighted && color == KQColor.ink2 ? KQColor.ink : color
        let link = color == KQColor.accent
        alpha = link && isHighlighted ? AirButton.pressedAlpha : 1
        var attributes: [NSAttributedStringKey: Any] = [
            NSAttributedStringKey.font: KQFont.font(.label),
            NSAttributedStringKey.foregroundColor: words,
        ]
        if !link {
            attributes[NSAttributedStringKey.underlineStyle] = NSUnderlineStyle.styleSingle.rawValue
            attributes[NSAttributedStringKey.underlineColor] = words
        }
        titleLabel.attributedText = NSAttributedString(string: title, attributes: attributes)
    }

    /// For a row placed by frames: the words and the room around them, at most `size` wide.
    override func sizeThatFits(_ size: CGSize) -> CGSize {
        let words = titleLabel.sizeThatFits(CGSize(width: max(0, size.width - 2 * KQSpace.x4), height: size.height))
        return CGSize(width: min(size.width, ceil(words.width) + 2 * KQSpace.x4), height: max(KQSize.controlSmall, ceil(words.height)))
    }

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        let grow = max(0, (KQSize.targetIos - bounds.height) / 2)
        return bounds.insetBy(dx: 0, dy: -grow).contains(point)
    }
}

// MARK: - Hint under the field

/// One line under the message field about what happens to a message sent now, with a green or amber
/// dot, and the length counter at the end once only a tenth of the room is left. A new hint
/// cross-fades in place: the line keeps its height. At the accessibility text sizes the counter takes
/// a line of its own under the words, so a long name keeps the width of the line.
/// KHANDAQ (task 42, the compact composer): it takes room only while it says something, its line and 6 under it;
/// saying nothing, it is 0 high and the composer's row is the whole composer.
/// KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): for a while it says a failure in place of the hint, as Android's
/// AirComposerNotice does under the field (showNotice).
final class AirComposeHintView: UIView {
    /// How long the words of a notice stand in place of the hint, as Android's AirComposerNotice.SHOW_MS; the tests
    /// shorten it.
    static var noticeSeconds: TimeInterval = 6

    private let dot = UIView()
    private let label = airLabel(.caption, color: KQColor.ink2)
    private let counter = airLabel(.caption, color: KQColor.ink3)
    private let line = UIStackView()
    private let row = UIStackView()
    private var labelHeight: Constraint?
    private var lineFillsRow: Constraint?
    /// The room of the words while they show: the line's height at least, and 6 under it.
    private var rowBottom: Constraint?
    private var rowLine: Constraint?
    /// No room while the hint says nothing: just under required, so a composer held taller than it asks (a test's frame)
    /// gives the room it has over to the empty hint, under the row, rather than break the row; the selection bar that
    /// lies over the composer at its default priorities does not make it taller.
    private var silent: Constraint?
    private(set) var hint = AirComposeHint(text: "", dot: .none)
    /// Whether the line says something now, its words or the length counter, and so takes its room.
    private(set) var saysSomething = true
    /// The words that stand in place of the hint now (showNotice); nil while the hint shows.
    private(set) var notice: String?
    /// The end of the time of the words of the notice.
    private var noticeEnd: DispatchWorkItem?

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "air.chat.hint"
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitStaticText

        dot.layer.cornerRadius = KQSize.dot / 2
        // A hint longer than the line wraps rather than being cut (a long translation, a large text size).
        label.numberOfLines = 0
        label.lineBreakMode = .byWordWrapping
        counter.font = KQFont.tabular(KQFont.font(.caption))
        counter.isHidden = true

        line.addArrangedSubview(dot)
        line.addArrangedSubview(label)
        line.axis = .horizontal
        line.alignment = .center
        line.spacing = KQSpace.x8
        row.addArrangedSubview(line)
        row.addArrangedSubview(counter)
        row.spacing = KQSpace.x8
        addSubview(row)
        row.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            rowBottom = $0.bottom.equalToSuperview().offset(-KQSpace.x6).constraint
            rowLine = $0.height.greaterThanOrEqualTo(ceil(KQFont.lineHeight(.caption))).constraint
        }
        snp.makeConstraints {
            silent = $0.height.equalTo(0).priority(999).constraint
        }
        silent?.deactivate()
        line.snp.makeConstraints {
            lineFillsRow = $0.width.equalTo(row).constraint
        }
        dot.snp.makeConstraints {
            $0.size.equalTo(KQSize.dot)
        }
        label.snp.makeConstraints {
            labelHeight = $0.height.greaterThanOrEqualTo(0).constraint
        }
        counter.setContentCompressionResistancePriority(.required, for: .horizontal)
        counter.setContentHuggingPriority(.required, for: .horizontal)
        label.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        // The words keep their height above the default: anything hugging the composer at the default
        // priority (the selection toolbar lies over it, edge to edge) pressed a long hint to its kept
        // room, one line of three at AX5. The tray (750) still gives way first on a full screen.
        label.setContentCompressionResistancePriority(UILayoutPriority(rawValue: 850), for: .vertical)
        updateLineCount()
        updateRoom()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        updateLineCount()
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        updateLineCount()
    }

    func setHint(_ newHint: AirComposeHint, animated: Bool) {
        guard newHint != hint else {
            return
        }
        hint = newHint
        // KHANDAQ (SYS-01): the words of a notice keep the line; the newest hint comes back after them (endNotice).
        guard notice == nil else {
            return
        }
        showHint(animated: animated)
    }

    /// The line says `hint`.
    private func showHint(animated: Bool) {
        let newHint = hint
        let apply = {
            self.write(newHint.text, failure: false)
            switch newHint.dot {
                case .live:
                    self.dot.backgroundColor = KQColor.live
                    self.dot.isHidden = false
                case .transit:
                    self.dot.backgroundColor = KQColor.transit
                    self.dot.isHidden = false
                case .none:
                    self.dot.isHidden = true
            }
        }
        // Words that come or change cross-fade; a hint that goes leaves with its room at once.
        if animated && window != nil && !(newHint.text.isEmpty && counter.isHidden) {
            UIView.transition(with: self, duration: KQMotion.duration(KQMotion.state), options: [.transitionCrossDissolve, .allowUserInteraction], animations: apply, completion: nil)
        }
        else {
            apply()
        }
        updateRoom()
        updateAccessibility()
    }

    /// KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): `words` in place of the hint for noticeSeconds, in the
    /// colour of a failure and without the dot, as Android's AirComposerNotice says a failure under the field ("The
    /// file was not sent. Try again"). They cross-fade in as a hint does, and the line says them to VoiceOver once they
    /// show, after what VoiceOver says, through the lock's gate (docs/SPOKEN.md); their time, or typing in the field
    /// (endNotice), gives the line back to the newest hint.
    func showNotice(_ words: String) {
        guard !words.isEmpty else {
            return
        }
        noticeEnd?.cancel()
        notice = words
        let apply = {
            self.write(words, failure: true)
            self.dot.isHidden = true
        }
        let shown: (Bool) -> Void = { [weak self] _ in
            guard let self = self, self.notice == words, self.window != nil else {
                return
            }
            SpokenGate.say(words, from: self, queued: true) { [weak self] in
                self?.notice == words
            }
        }
        if window != nil {
            UIView.transition(with: self, duration: KQMotion.duration(KQMotion.state),
                              options: [.transitionCrossDissolve, .allowUserInteraction], animations: apply,
                              completion: shown)
        }
        else {
            apply()
        }
        updateRoom()
        updateAccessibility()
        let end = DispatchWorkItem { [weak self] in
            self?.endNotice()
        }
        noticeEnd = end
        DispatchQueue.main.asyncAfter(deadline: .now() + AirComposeHintView.noticeSeconds, execute: end)
    }

    /// The words of the notice end now, and the line gives the newest hint back; nothing while none stands.
    func endNotice() {
        guard notice != nil else {
            return
        }
        noticeEnd?.cancel()
        noticeEnd = nil
        notice = nil
        showHint(animated: true)
    }

    /// The words of the line: a hint in the second ink, a notice in the colour of a failure.
    private func write(_ words: String, failure: Bool) {
        label.text = words
        label.textColor = failure ? KQColor.danger : KQColor.ink2
    }

    /// `remaining` from AirComposeLimit; nil hides the counter.
    func setCounter(remaining: Int?) {
        setCounter(text: remaining.map { AirComposeLimit.counterText(remaining: $0) }, warning: (remaining ?? 0) < 0)
    }

    /// The words of the counter, from AirComposeLimit.counterText(for:); nil hides it. A warning is red.
    func setCounter(text: String?, warning: Bool = false) {
        guard let text = text else {
            counter.isHidden = true
            updateRoom()
            updateAccessibility()
            return
        }
        counter.text = text
        counter.textColor = warning ? KQColor.danger : KQColor.ink3
        counter.isHidden = false
        updateRoom()
        updateAccessibility()
    }

    /// The line's room while it says something; none, and the words' row hidden, while it says nothing. The screen's
    /// log stands on the composer, so it moves with it and its last message stays right over the composer.
    private func updateRoom() {
        let says = notice != nil || !hint.text.isEmpty || !counter.isHidden
        guard says != saysSomething else {
            return
        }
        saysSomething = says
        row.isHidden = !says
        if says {
            silent?.deactivate()
            rowBottom?.activate()
            rowLine?.activate()
            labelHeight?.activate()
        }
        else {
            rowBottom?.deactivate()
            rowLine?.deactivate()
            labelHeight?.deactivate()
            silent?.activate()
        }
        invalidateIntrinsicContentSize()
    }

    /// The room of one line, two at the accessibility text sizes, is kept whatever the hint says while it says
    /// something, so a shorter hint does not move the field; only a hint longer than that room moves it up, whole.
    private func updateLineCount() {
        let stacked = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        row.axis = stacked ? .vertical : .horizontal
        row.alignment = stacked ? .trailing : .center
        if stacked {
            lineFillsRow?.activate()
        }
        else {
            lineFillsRow?.deactivate()
        }
        labelHeight?.update(offset: CGFloat(stacked ? 2 : 1) * ceil(KQFont.lineHeight(.caption)))
    }

    private func updateAccessibility() {
        var parts = [notice ?? hint.text]
        if !counter.isHidden, let text = counter.text {
            parts.append(text)
        }
        accessibilityLabel = parts.filter { !$0.isEmpty }.joined(separator: SpokenJoin.current.sentences)
    }
}

// MARK: - Path picture

/// "You, relay, person": two circles with the link between them, solid and green when they are
/// online, through a small square for a relay, dashed and grey when there is no link.
final class AirPathView: UIView {
    private let line = CAShapeLayer()
    private let ends = [CAShapeLayer(), CAShapeLayer()]
    private let relayNode = CAShapeLayer()
    private let youLabel = airLabel(.caption, weight: 600, color: KQColor.ink2)
    private let initialsLabel = airLabel(.caption, weight: 600, color: KQColor.ink2)
    private let nameLabel = airLabel(.caption, color: KQColor.ink2)
    private let relayLabel = airLabel(.caption, color: KQColor.ink3)
    private var state: AirLinkState = .none
    private var heightConstraint: Constraint!
    /// The two ends are circles the size of a control; the link runs between them at their centre.
    private static let radius: CGFloat = KQSize.control / 2
    private static let centerY: CGFloat = KQSpace.x12 + radius
    private static let endInset: CGFloat = radius + KQSpace.x8
    /// The relay is a small square in the middle of the link.
    private static let relayHalf: CGFloat = KQSpace.x6
    /// One caption line under a circle; the name under the far end is at most four tiles wide.
    private static let labelHeight: CGFloat = KQSpace.x16
    private static let nameMaxWidth: CGFloat = 4 * KQSize.tilePhone
    /// "You" and the initials keep this far inside their circle and shrink to fit at large text sizes.
    private static let glyphInset: CGFloat = KQSpace.x6

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = false
        line.lineWidth = KQStroke.strong
        line.fillColor = UIColor.clear.cgColor
        layer.addSublayer(line)
        for end in ends {
            end.lineWidth = KQStroke.hairline
            layer.addSublayer(end)
        }
        relayNode.lineWidth = KQStroke.strong
        layer.addSublayer(relayNode)
        youLabel.text = String(localized: "air_you")
        youLabel.textAlignment = .center
        initialsLabel.textAlignment = .center
        nameLabel.textAlignment = .center
        relayLabel.textAlignment = .center
        relayLabel.text = String(localized: "air_path_relay")
        for label in [youLabel, initialsLabel] {
            label.adjustsFontSizeToFitWidth = true
            label.minimumScaleFactor = 0.5
        }
        // The words under the link and the far end wrap at their words rather than being cut: at the
        // large text sizes "relay" and the name lost their ends on one line.
        for label in [nameLabel, relayLabel] {
            label.numberOfLines = 0
            label.lineBreakMode = .byWordWrapping
        }
        for label in [youLabel, initialsLabel, nameLabel, relayLabel] {
            addSubview(label)
        }
        snp.makeConstraints {
            heightConstraint = $0.height.equalTo(AirPathView.centerY + AirPathView.radius + KQSpace.x4 + AirPathView.labelHeight + KQSpace.x8).constraint
        }
        apply()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(state: AirLinkState, initials: String, name: String) {
        self.state = state
        initialsLabel.text = initials
        nameLabel.text = name
        relayLabel.isHidden = state != .relay
        apply()
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let r = AirPathView.radius
        let y = AirPathView.centerY
        let inset = AirPathView.endInset
        let near = airIsRightToLeft ? bounds.width - inset : inset
        let far = airIsRightToLeft ? inset : bounds.width - inset
        ends[0].path = UIBezierPath(arcCenter: CGPoint(x: near, y: y), radius: r, startAngle: 0, endAngle: 2 * .pi, clockwise: true).cgPath
        ends[1].path = UIBezierPath(arcCenter: CGPoint(x: far, y: y), radius: r, startAngle: 0, endAngle: 2 * .pi, clockwise: true).cgPath
        let start = min(near, far) + r + KQSpace.x2
        let end = max(near, far) - r - KQSpace.x2
        let path = UIBezierPath()
        let mid = (start + end) / 2
        if state == .relay {
            let half = AirPathView.relayHalf
            path.move(to: CGPoint(x: start, y: y))
            path.addLine(to: CGPoint(x: mid - half - KQSpace.x4, y: y))
            path.move(to: CGPoint(x: mid + half + KQSpace.x4, y: y))
            path.addLine(to: CGPoint(x: end, y: y))
            relayNode.path = UIBezierPath(roundedRect: CGRect(x: mid - half, y: y - half, width: 2 * half, height: 2 * half), cornerRadius: KQRadius.tick).cgPath
        }
        else {
            path.move(to: CGPoint(x: start, y: y))
            path.addLine(to: CGPoint(x: end, y: y))
            relayNode.path = nil
        }
        line.path = path.cgPath
        let glyph = AirPathView.glyphInset
        youLabel.frame = CGRect(x: near - r + glyph, y: y - r, width: 2 * (r - glyph), height: 2 * r)
        initialsLabel.frame = CGRect(x: far - r + glyph, y: y - r, width: 2 * (r - glyph), height: 2 * r)

        let captionLine = max(AirPathView.labelHeight, ceil(KQFont.lineHeight(.caption)))
        // Half the link, or as much of the width as the word needs (a large text size), kept on screen.
        let relayWidth = min(max((end - start) / 2, ceil(relayLabel.intrinsicContentSize.width)), bounds.width)
        let relayX = min(max(0, mid - relayWidth / 2), bounds.width - relayWidth)
        relayLabel.frame = CGRect(x: relayX, y: y + KQSpace.x12, width: relayWidth,
                                  height: AirPathView.height(of: relayLabel, width: relayWidth, line: captionLine))

        let nameWidth = min(bounds.width / 2, AirPathView.nameMaxWidth)
        let nameX = min(max(0, far - nameWidth / 2), bounds.width - nameWidth)
        var nameTop = y + r + KQSpace.x4
        if state == .relay {
            // The relay word under the middle and the name under the far end share a line while their
            // texts keep apart; a large text size moves the name to the line below.
            let relayHalfText = min(relayLabel.intrinsicContentSize.width, relayWidth) / 2
            let nameHalfText = min(nameLabel.intrinsicContentSize.width, nameWidth) / 2
            let apart = abs(nameX + nameWidth / 2 - mid) - relayHalfText - nameHalfText
            if apart < KQSpace.x8 {
                nameTop = max(nameTop, relayLabel.frame.maxY + KQSpace.x2)
            }
        }
        nameLabel.frame = CGRect(x: nameX, y: nameTop, width: nameWidth,
                                 height: AirPathView.height(of: nameLabel, width: nameWidth, line: captionLine))

        let height = max(nameLabel.frame.maxY, relayLabel.isHidden ? 0 : relayLabel.frame.maxY) + KQSpace.x8
        if abs(height - bounds.height) > 0.5 {
            heightConstraint.update(offset: height)
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        apply()
        setNeedsLayout()
    }

    /// The height of a label's wrapped words at `width`, at least one caption line.
    private static func height(of label: UILabel, width: CGFloat, line: CGFloat) -> CGFloat {
        let needed = label.sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude)).height
        return max(line, ceil(needed))
    }

    /// While a request waits and its screen is open, the dashes run from you towards the other end;
    /// they stand still with reduced motion and once the link is there.
    func setRunning(_ running: Bool) {
        line.removeAnimation(forKey: "run")
        guard running, state == .none, !UIAccessibilityIsReduceMotionEnabled() else {
            return
        }
        let step = 2 * KQSpace.x4
        let run = CABasicAnimation(keyPath: "lineDashPhase")
        run.fromValue = 0
        run.toValue = airIsRightToLeft ? step : -step
        run.duration = KQMotion.reveal * 2
        run.repeatCount = .infinity
        line.add(run, forKey: "run")
    }

    private func apply() {
        let live = state != .none
        line.strokeColor = airCGColor(live ? KQColor.live : KQColor.ink3)
        line.lineDashPattern = live ? nil : [NSNumber(value: Double(KQSpace.x4)), NSNumber(value: Double(KQSpace.x4))]
        for end in ends {
            end.fillColor = airCGColor(KQColor.sunken)
            end.strokeColor = airCGColor(KQColor.lineStrong)
        }
        relayNode.strokeColor = airCGColor(KQColor.live)
        relayNode.fillColor = airCGColor(KQColor.surface)
    }
}

// MARK: - Dossier

/// Everything the dossier shows, prepared by the conversation screen.
struct AirDossierContent {
    let name: String
    let statusMessage: String
    let tile: AirTileView.Style
    let photo: UIImage?
    let initials: String
    let link: AirLinkState
    let linkText: String
    let notifications: String
    /// KHANDAQ (mute for a time, 30.11.2026): the value of the row Notifications (ChatNotifications.valueText).
    let notifyValue: String
    let verification: String
    let isVerified: Bool
    let key: String
    /// KHANDAQ (29.11.2026, DESIGN-contact-ids.md §2): the contact's whole ID once it is known (OCTFriend.address).
    var address: String? = nil
    /// KHANDAQ (task 16, stage 3, part 2): the value of the row Wallpaper (ChatWallpaperTarget.rowValue); nil: no row.
    var wallpaper: String? = nil
    /// KHANDAQ (task 31, docs/AUTO-DELETE.md 9 rule 1): the value of the row Auto-delete messages ("Off", "1 week");
    /// nil: no row (Saved Messages, a blocked contact).
    var autoDelete: String? = nil
    /// The note under it while our change is not confirmed (section 11 rule 3): waiting, or not supported.
    var autoDeleteNote: String? = nil
    /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): the words in place of Online and Offline while the person's
    /// presence shows approximately, empty while our own node is not online; nil while it is exact. No link is said then.
    var approximately: String? = nil

    /// What Copy puts: the ID once it is known, else the key with the line that says the ID is to come.
    var copy: AirContactCopy {
        return AirContactCopy.of(address: address, publicKey: key)
    }
}

/// The contact dossier: the link, the notifications, the key check and the key itself, then "Clear history", "Block"
/// and "Remove".
///
/// KHANDAQ (redesign v2, C08 `contact`, W1; Android 55b7b43e1): the kit's contact profile, a page over the whole
/// conversation, log and composer included, and the chat's bar takes the page's: the way back, "Contact profile" and
/// Rename as the pencil (takeBar). It slides in from the end of the line, and appears at once with Reduce Motion. The
/// way back, Open chat, a swipe from the leading edge and Escape close it; VoiceOver cannot reach the conversation
/// under it. In the kit's order:
/// - the person: the photo or the initials at the portrait's size, the name, their own words in full, and Online with
///   the live dot (Offline otherwise);
/// - Open chat (filled), Call, Video call and Files, two by two;
/// - Link on its card, in words: direct, through a relay, or none;
/// - Notifications, Auto-delete and Wallpaper as rows of a card, the push note and the auto-delete notice under it;
/// - Key on its card: the key in groups of four, its check, Copy key or Copy ID and Verify (Undo verification in its
///   place), the note that the whole ID comes later, and the key's QR code;
/// - Clear history, Block and Remove as rows in the danger colour.
/// The pairs of buttons stand one above the other at the accessibility text sizes. Every action goes to the same
/// handler of the conversation as before.
final class AirDossierView: UIView, UIGestureRecognizerDelegate {
    var onClose: (() -> Void)?
    var onVerify: (() -> Void)?
    var onUnverify: (() -> Void)?
    var onCopyKey: (() -> Void)?
    var onShowQR: (() -> Void)?
    var onRename: (() -> Void)?
    var onAttachments: (() -> Void)?
    /// KHANDAQ (task 16, stage 3, part 2): the row Wallpaper, which opens the chat's screen.
    var onWallpaper: (() -> Void)?
    /// KHANDAQ (task 31): the row Auto-delete messages, which opens its choices.
    var onAutoDelete: (() -> Void)?
    /// KHANDAQ (task 19C, CNT-12): Clear history, which asks first.
    var onClearHistory: (() -> Void)?
    var onRemove: (() -> Void)?
    var onBlock: (() -> Void)?
    /// KHANDAQ (redesign v2): Call and Video call, the header's own calls.
    var onCall: (() -> Void)?
    var onVideoCall: (() -> Void)?

    private let scroll = UIScrollView()
    private let content = UIStackView()
    /// KHANDAQ (mute for a time, 30.11.2026): the row Notifications, in place of the switch "Mute"; its owner gives
    /// the items of its menu (menuProvider).
    let notifyRow = AirNotifyRow(inset: KQSpacing.rowInline)
    /// KHANDAQ (task 16, stage 3, part 2): the row Wallpaper: the chat's own wallpaper by its name, or "Same as all
    /// chats".
    /// KHANDAQ (redesign v2): the image, the glyph of the wallpaper's row everywhere in the app (Settings > Appearance).
    let wallpaperRow = AirSettingRow(title: String(localized: "chat_wallpaper_item"), icon: "image")
    /// KHANDAQ (task 31, docs/AUTO-DELETE.md 9 rule 1): the row Auto-delete messages.
    let autoDeleteRow = AirSettingRow(title: String(localized: "air_autodelete_title"), icon: "timer")
    private var actionRows: [UIStackView] = []
    private(set) var isOpen = false
    /// The chat's bar while the page stands over it, given back on close.
    private var keptBar: (left: [UIBarButtonItem]?, right: [UIBarButtonItem]?, titleView: UIView?, hidesBack: Bool,
                          drawn: AirHeaderActions?)?
    private weak var barItem: UINavigationItem?
    private let edgePan = UIScreenEdgePanGestureRecognizer()
    /// Whether the stack's own swipe back was on before the page turned it off.
    private var stackSwipeWasOn: Bool?

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "air.chat.dossier"
        accessibilityViewIsModal = true
        backgroundColor = KQColor.bg

        scroll.alwaysBounceVertical = true
        scroll.showsVerticalScrollIndicator = true
        addSubview(scroll)
        content.axis = .vertical
        content.spacing = KQSpace.x14
        content.isLayoutMarginsRelativeArrangement = true
        content.layoutMargins = UIEdgeInsets(top: 0, left: KQSpace.x16, bottom: KQSpace.x24, right: KQSpace.x16)
        scroll.addSubview(content)
        scroll.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        content.snp.makeConstraints {
            $0.edges.equalToSuperview()
            $0.width.equalToSuperview()
        }

        // A swipe from the leading edge closes the page, as the way back does.
        edgePan.addTarget(self, action: #selector(edgePanned(_:)))
        edgePan.delegate = self
        addGestureRecognizer(edgePan)

        notifyRow.accessibilityIdentifier = "air.chat.dossier.notify"
        wallpaperRow.accessibilityIdentifier = "air.chat.dossier.wallpaper"
        wallpaperRow.addTarget(self, action: #selector(wallpaperTapped), for: .touchUpInside)
        autoDeleteRow.accessibilityIdentifier = "air.chat.dossier.autodelete"
        autoDeleteRow.addTarget(self, action: #selector(autoDeleteTapped), for: .touchUpInside)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        edgePan.edges = effectiveUserInterfaceLayoutDirection == .rightToLeft ? .right : .left
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        backgroundColor = KQColor.bg
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            arrangeActions()
        }
    }

    override func accessibilityPerformEscape() -> Bool {
        onClose?()
        return true
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        holdStackSwipe(window != nil && isOpen)
    }

    // MARK: Content

    func configure(_ model: AirDossierContent) {
        content.arrangedSubviews.forEach { $0.removeFromSuperview() }
        actionRows = []

        content.addArrangedSubview(personBlock(model))
        content.setCustomSpacing(KQSpace.x16, after: content.arrangedSubviews[0])
        content.addArrangedSubview(actionsBlock())

        // Link, in words. KHANDAQ (PRS-02): not of somebody whose presence shows approximately, up or not.
        if model.approximately == nil {
            let linkWords = bodyLabel(model.linkText)
            linkWords.accessibilityIdentifier = "air.chat.dossier.link"
            content.addArrangedSubview(card(title: String(localized: "air_dossier_link_title"), views: [linkWords]))
        }

        // Notifications, Auto-delete and Wallpaper as rows of one card; the notes under it.
        notifyRow.setValue(model.notifyValue)
        var rows: [UIView] = [notifyRow]
        if let autoDelete = model.autoDelete {
            autoDeleteRow.setValue(autoDelete)
            autoDeleteRow.setDetail(nil)
            rows.append(autoDeleteRow)
        }
        if let wallpaper = model.wallpaper {
            wallpaperRow.setValue(wallpaper)
            rows.append(wallpaperRow)
        }
        let list = AirKit.column(rows, spacing: 0)
        AirKit.addRowHairlines(rows)
        let rowsCard = AirKit.card()
        rowsCard.addSubview(list)
        list.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        var notes: [UIView] = [rowsCard, noteLabel(model.notifications)]
        if let notice = model.autoDeleteNote, !notice.isEmpty, model.autoDelete != nil {
            let line = noteLabel(notice)
            line.accessibilityIdentifier = "air.chat.dossier.autodelete.note"
            notes.append(line)
        }
        content.addArrangedSubview(AirKit.column(notes, spacing: KQSpace.x6))

        content.addArrangedSubview(keyBlock(model))

        // KHANDAQ (task 19C, CNT-12): Clear history, as a group's dossier has it: this device's messages of the
        // conversation go, the contact stays and the other person keeps theirs. It asks first.
        let clear = AirSettingRow(title: String(localized: "air_dossier_clear_history"), opens: false, danger: true, icon: "message-square")
        clear.accessibilityIdentifier = "air.chat.dossier.clear"
        clear.addTarget(self, action: #selector(clearHistoryTapped), for: .touchUpInside)
        // Block is this device's own: the contact goes the way "Remove" takes it and requests from the key
        // stop showing (AirBlockGuard); nothing is sent to the other side.
        let block = AirSettingRow(title: String(localized: "air_dossier_block"), opens: false, danger: true, icon: "ban")
        block.accessibilityIdentifier = "air.chat.dossier.block"
        block.accessibilityHint = String(localized: "air_dossier_block_hint")
        block.addTarget(self, action: #selector(blockTapped), for: .touchUpInside)
        let remove = AirSettingRow(title: String(localized: "air_dossier_remove"), opens: false, danger: true, icon: "trash-2")
        remove.accessibilityIdentifier = "air.chat.dossier.remove"
        remove.addTarget(self, action: #selector(removeTapped), for: .touchUpInside)
        let dangerRows: [UIView] = [clear, block, remove]
        let dangerList = AirKit.column(dangerRows, spacing: 0)
        AirKit.addRowHairlines(dangerRows)
        let dangerCard = AirKit.card()
        dangerCard.addSubview(dangerList)
        dangerList.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        content.addArrangedSubview(dangerCard)
        arrangeActions()
        setNeedsLayout()
    }

    /// The person: their tile at the portrait's size, the name, their own words in full, and whether they are online.
    private func personBlock(_ model: AirDossierContent) -> UIView {
        let tile = AirTileView(side: KQSize.signinPortrait, initialsFont: KQFont.font(.display),
                               cornerRadius: KQSize.signinPortrait * KQRatio.avatarCorner)
        tile.configure(style: model.tile, photo: model.photo)
        tile.accessibilityIdentifier = "air.chat.dossier.tile"
        // KHANDAQ (inbox #62): the person's own words in full, on as many lines as they take.
        let hero = AirHeroView(top: tile, title: model.name, message: model.statusMessage)
        hero.titleLabel.accessibilityIdentifier = "air.chat.dossier.name"
        hero.messageLabel.accessibilityIdentifier = "air.chat.dossier.status"
        let online = model.link != .none
        let presence = AirReachView()
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): the approximate words in the second ink, without the dot.
        let words = model.approximately ?? String(localized: online ? "air_you_presence_online" : "air_you_presence_offline")
        presence.configure(text: words, isLive: model.approximately == nil && online)
        presence.wraps = true
        presence.isAccessibilityElement = true
        presence.accessibilityLabel = words
        presence.accessibilityIdentifier = "air.chat.dossier.presence"
        let column = AirKit.column([hero, AirKit.centred(presence)], spacing: 0)
        return column
    }

    /// Open chat (filled), Call, Video call and Files, two by two.
    private func actionsBlock() -> UIView {
        let openChat = AirButton(style: .ink, title: String(localized: "air_nc_open_chat"), icon: "message-circle")
        openChat.accessibilityIdentifier = "air.chat.dossier.openChat"
        openChat.addTarget(self, action: #selector(closeTapped), for: .touchUpInside)
        let call = AirButton(style: .normal, title: String(localized: "air_chat_call"), icon: "phone")
        call.accessibilityIdentifier = "air.chat.dossier.call"
        call.addTarget(self, action: #selector(callTapped), for: .touchUpInside)
        let video = AirButton(style: .normal, title: String(localized: "air_chat_video"), icon: "video")
        video.accessibilityIdentifier = "air.chat.dossier.video"
        video.addTarget(self, action: #selector(videoCallTapped), for: .touchUpInside)
        let attachments = AirButton(style: .normal, title: String(localized: "attachments_title"), icon: "paperclip")
        attachments.accessibilityIdentifier = "air.chat.dossier.attachments"
        attachments.addTarget(self, action: #selector(attachmentsTapped), for: .touchUpInside)
        actionRows = [buttonRow([openChat, call]), buttonRow([video, attachments])]
        return AirKit.column(actionRows, spacing: KQSpace.x10)
    }

    /// Key on its card: the key, its check, Copy and Verify, the note of the ID to come, the key's QR code.
    private func keyBlock(_ model: AirDossierContent) -> UIView {
        let keyLabel = airLabel(.monoEntry, color: KQColor.ink, lines: 0)
        keyLabel.text = AirKeyFormat.lines(model.key)
        keyLabel.semanticContentAttribute = .forceLeftToRight
        keyLabel.textAlignment = .left
        keyLabel.accessibilityLabel = String(localized: "air_dossier_key_title")
        keyLabel.accessibilityValue = AirKeyFormat.groups(model.key).joined(separator: " ")
        keyLabel.accessibilityIdentifier = "air.chat.dossier.key"
        let check = bodyLabel(model.verification)
        check.accessibilityIdentifier = "air.chat.dossier.check"
        // "Copy ID" once the contact's whole ID is known, else "Copy key" with the line below; the QR code stays on
        // the key (DESIGN-contact-ids.md §2).
        let copyModel = model.copy
        let copy = AirButton(style: .normal, title: copyModel.button, icon: "copy")
        copy.accessibilityIdentifier = "air.chat.dossier.copy"
        copy.addTarget(self, action: #selector(copyTapped), for: .touchUpInside)
        let verify: AirButton
        if model.isVerified {
            verify = AirButton(style: .normal, title: String(localized: "air_dossier_unverify"))
            verify.accessibilityIdentifier = "air.chat.dossier.unverify"
            verify.addTarget(self, action: #selector(unverifyTapped), for: .touchUpInside)
        }
        else {
            verify = AirButton(style: .normal, title: String(localized: "air_dossier_verify"), icon: "eye")
            verify.accessibilityIdentifier = "air.chat.dossier.verify"
            verify.addTarget(self, action: #selector(verifyTapped), for: .touchUpInside)
        }
        let pair = buttonRow([copy, verify])
        actionRows.append(pair)
        var views: [UIView] = [keyLabel, check, pair]
        if let note = copyModel.note {
            let line = noteLabel(note)
            line.accessibilityIdentifier = "air.chat.dossier.copy.note"
            views.append(line)
        }
        let qr = AirGlyphLink(title: String(localized: "air_dossier_qr"), icon: "qr-code")
        qr.accessibilityIdentifier = "air.chat.dossier.qr"
        qr.addTarget(self, action: #selector(qrTapped), for: .touchUpInside)
        views.append(AirKit.centred(qr))
        return card(title: String(localized: "air_dossier_key_title"), views: views)
    }

    /// A card of the kit with its heading.
    private func card(title: String, views: [UIView]) -> UIView {
        let heading = airLabel(.heading, color: KQColor.ink, lines: 0)
        heading.text = title
        heading.accessibilityTraits = UIAccessibilityTraitHeader
        let stack = UIStackView(arrangedSubviews: [heading] + views)
        stack.axis = .vertical
        stack.spacing = KQSpace.x10
        let plate = AirKit.card()
        plate.addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview().inset(KQSpace.x14)
            $0.bottom.equalToSuperview().inset(KQSpace.x14)
        }
        return plate
    }

    private func bodyLabel(_ text: String) -> UILabel {
        let label = airLabel(.label, weight: 400, color: KQColor.ink2, lines: 0)
        label.text = text
        return label
    }

    private func noteLabel(_ text: String) -> UILabel {
        let label = airLabel(.caption, color: KQColor.ink2, lines: 0)
        label.text = text
        label.isHidden = text.isEmpty
        return label
    }

    private func buttonRow(_ buttons: [UIView]) -> UIStackView {
        let row = UIStackView(arrangedSubviews: buttons)
        row.distribution = .fillEqually
        row.spacing = KQSpace.x10
        return row
    }

    /// The pairs side by side, one above the other at the accessibility text sizes.
    private func arrangeActions() {
        let stacked = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        for row in actionRows {
            row.axis = stacked ? .vertical : .horizontal
        }
    }

    // MARK: The bar of the page

    /// The chat's bar becomes the page's: the way back, "Contact profile" at the leading side and Rename as the pencil.
    /// The chat's own items are kept and given back by `giveBarBack`.
    func takeBar(of item: UINavigationItem) {
        guard keptBar == nil else {
            return
        }
        // The chat's own leading items: the stack's back item comes back by itself (StackBack).
        keptBar = (Optional(item.ownLeftItems), item.rightBarButtonItems, item.titleView, item.hidesStackBack,
                   item.drawnTrailingActions)
        barItem = item
        // KHANDAQ (iOS 27, 19.12.2026): the kit's back chevron, as the stack's way back (StackBack), closing the page.
        let back = StackBack.makeItem(target: self, action: #selector(closeTapped))
        back.accessibilityIdentifier = "air.chat.dossier.close"
        let rename = UIBarButtonItem(image: AirIcon.image("pencil"), style: .plain, target: self, action: #selector(renameTapped))
        rename.accessibilityLabel = String(localized: "air_dossier_rename")
        rename.accessibilityIdentifier = "air.chat.dossier.rename"
        let title = AirBarTitle()
        title.text = String(localized: "air_dossier_page_title")
        item.hidesStackBack = true
        item.leftBarButtonItems = [back]
        item.titleView = title
        // KHANDAQ (iOS 27, 20.12.2026): the chat's actions drawn on the bar (the call, "⋯") give way to Rename too.
        item.drawnTrailingActions = nil
        item.rightBarButtonItems = [rename]
    }

    /// The chat's own bar again.
    func giveBarBack() {
        guard let kept = keptBar, let item = barItem else {
            return
        }
        keptBar = nil
        item.leftBarButtonItems = kept.left
        item.rightBarButtonItems = kept.right
        item.drawnTrailingActions = kept.drawn
        item.titleView = kept.titleView
        item.hidesStackBack = kept.hidesBack
    }

    /// While the page stands on the screen the stack's own swipe back is off: from the leading edge it closes the
    /// page, not the conversation.
    ///
    /// KHANDAQ (tester #9700, 24.12.2026): not while the stack changes. A swipe back from a screen pushed over the
    /// conversation (the code of a key) brings the conversation, and the page in it, back into the window: the page
    /// turned off the very swipe that drove the way back, and UIKit left the transition at its start with every touch
    /// off, Back and Done too. Once the change has ended, the page holds the swipe if it still stands on the screen.
    private func holdStackSwipe(_ hold: Bool) {
        var responder: UIResponder? = self
        while let next = responder, !(next is UIViewController) {
            responder = next.next
        }
        guard let stack = (responder as? UIViewController)?.navigationController,
              let swipe = stack.interactivePopGestureRecognizer else {
            return
        }
        if hold, let changing = stack as? KhandaqNavigationController, changing.isChangingStack {
            changing.afterChanges { [weak self] in
                guard let self = self else {
                    return
                }
                self.holdStackSwipe(self.window != nil && self.isOpen)
            }
            return
        }
        if hold {
            if stackSwipeWasOn == nil {
                stackSwipeWasOn = swipe.isEnabled
            }
            swipe.isEnabled = false
        }
        else if let was = stackSwipeWasOn {
            swipe.isEnabled = was
            stackSwipeWasOn = nil
        }
    }

    // MARK: Opening and closing

    /// New content while the page is open (a key just verified, a new name): it keeps its scroll position.
    func update(_ model: AirDossierContent) {
        let offset = scroll.contentOffset
        configure(model)
        layoutIfNeeded()
        let maxOffset = max(0, scroll.contentSize.height - scroll.bounds.height)
        scroll.contentOffset = CGPoint(x: 0, y: min(max(0, offset.y), maxOffset))
    }

    /// Slides in from the end of the line; at once with Reduce Motion.
    func open() {
        isOpen = true
        holdStackSwipe(window != nil)
        layoutIfNeeded()
        if !UIAccessibilityIsReduceMotionEnabled() && window != nil {
            transform = CGAffineTransform(translationX: travel, y: 0)
            UIView.animate(withDuration: KQMotion.reveal, delay: 0, options: [.curveEaseOut], animations: {
                self.transform = .identity
            }, completion: nil)
        }
        UIAccessibilityPostNotification(UIAccessibilityScreenChangedNotification, content.arrangedSubviews.first)
    }

    /// Slides back out the same way (at once with Reduce Motion), then calls `completion` to remove the view.
    func close(completion: @escaping () -> Void) {
        isOpen = false
        holdStackSwipe(false)
        giveBarBack()
        guard !UIAccessibilityIsReduceMotionEnabled() && window != nil else {
            completion()
            return
        }
        UIView.animate(withDuration: KQMotion.layout, delay: 0, options: [.curveEaseIn], animations: {
            self.transform = CGAffineTransform(translationX: self.travel, y: 0)
        }, completion: { _ in
            completion()
        })
    }

    /// From the end of the line: the right edge, or the left one right to left.
    private var travel: CGFloat {
        let width = max(bounds.width, UIScreen.main.bounds.width)
        return effectiveUserInterfaceLayoutDirection == .rightToLeft ? -width : width
    }

    // MARK: Actions

    @objc private func closeTapped() {
        onClose?()
    }

    @objc private func edgePanned(_ gesture: UIScreenEdgePanGestureRecognizer) {
        guard gesture.state == .ended else {
            return
        }
        let movement = gesture.translation(in: self).x
        let forward = effectiveUserInterfaceLayoutDirection == .rightToLeft ? -movement : movement
        if forward > KQSpace.x48 || abs(gesture.velocity(in: self).x) > 500 {
            onClose?()
        }
    }

    @objc private func callTapped() {
        onCall?()
    }

    @objc private func videoCallTapped() {
        onVideoCall?()
    }

    @objc private func verifyTapped() {
        onVerify?()
    }

    @objc private func unverifyTapped() {
        onUnverify?()
    }

    @objc private func copyTapped() {
        onCopyKey?()
    }

    @objc private func qrTapped() {
        onShowQR?()
    }

    @objc private func renameTapped() {
        onRename?()
    }

    @objc private func attachmentsTapped() {
        onAttachments?()
    }

    @objc private func wallpaperTapped() {
        onWallpaper?()
    }

    @objc private func autoDeleteTapped() {
        onAutoDelete?()
    }

    @objc private func clearHistoryTapped() {
        onClearHistory?()
    }

    @objc private func removeTapped() {
        onRemove?()
    }

    @objc private func blockTapped() {
        onBlock?()
    }
}

// MARK: - Jump to the latest messages

/// The button over the foot of the log that brings back the newest messages: the chevron on a round plate of 44.
/// KHANDAQ (redesign v2, C03, client only): the kit's nearest, a round plate on the surface with a hairline.
final class AirJumpButton: UIControl {
    private let icon = UIImageView(image: AirIcon.image("chevron-down"))

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = String(localized: "air_chat_jump_latest")
        accessibilityIdentifier = "air.chat.jump"

        backgroundColor = KQColor.surface
        layer.cornerRadius = KQSize.targetIos / 2
        layer.borderWidth = KQStroke.hairline
        icon.tintColor = KQColor.ink2
        icon.contentMode = .scaleAspectFit
        icon.isUserInteractionEnabled = false
        addSubview(icon)
        icon.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(KQSize.icon)
        }
        snp.makeConstraints {
            $0.size.equalTo(KQSize.targetIos)
        }
        applyColors()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            applyColors()
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyColors()
    }

    private func applyColors() {
        backgroundColor = isHighlighted ? KQColor.selected : KQColor.surface
        icon.tintColor = isHighlighted ? KQColor.ink : KQColor.ink2
        layer.borderColor = airCGColor(KQColor.line)
    }
}

// MARK: - Select

/// KHANDAQ (redesign v2, C03, client only: no mockup; the registry's ios-C03 Select): the bar of the messages picked in a
/// chat, in the place of the field. It stands as the composer it covers does: on the surface with no rule over it (task
/// 42, the compact composer; a hairline of line before it). Forward, Copy and Delete have the glyphs of the message
/// menu (ChatReactionPopup.sharedGlyph, Android's chat_select_bar), Forward and Copy in ink and Delete in danger as the
/// menu has them, and between them the count of the messages picked in the words of the list's Select
/// (air_selected_format), as Android's bar counts them.
/// Its buttons stand on the bar itself, without the glass plates iOS 26 gives the items of a bar, as the header's do
/// (KhandaqNavigationBar). KHANDAQ (21.12.2026): the bar is the same in a chat with a person and in a group, as on
/// Android; a person's had no Copy (ChatSelectCopy says what it takes).
final class ChatSelectBar: UIToolbar {
    let forwardItem: UIBarButtonItem
    let deleteItem: UIBarButtonItem
    /// Copy, after Forward. A button of a target's size in its item, so that the blank of balanceItem is as wide.
    let copyButton = UIButton(type: .system)
    let copyItem: UIBarButtonItem
    /// At the end edge, before Delete, as wide as Copy and drawing nothing, so the count stands in the middle of the
    /// bar: a plain view, no button, which VoiceOver passes by.
    let balanceItem: UIBarButtonItem
    let countLabel = AirKit.label(.label, weight: 600, color: KQColor.ink, lines: 1)
    private let countItem: UIBarButtonItem
    /// Which way Forward points (pointForward): right to left or not.
    private var forwardPointsRightToLeft: Bool

    /// `identifiers` begins the identifiers of the bar's parts: "chat.select" in a person's chat, "group.select" in a
    /// group.
    init(target: AnyObject, forward: Selector, copy: Selector, delete: Selector, identifiers: String) {
        // Pointing the way the app's language reads until the bar points it its own way (pointForward).
        forwardPointsRightToLeft = AppLanguage.isRightToLeft(AppLanguage.inEffect)
        forwardItem = UIBarButtonItem(image: ChatSelectBar.forwardGlyph(rightToLeft: forwardPointsRightToLeft),
                                      style: .plain, target: target, action: forward)
        deleteItem = UIBarButtonItem(image: ChatSelectBar.glyph("trash"), style: .plain, target: target, action: delete)
        copyButton.setImage(ChatSelectBar.glyph("doc.on.doc"), for: .normal)
        copyButton.addTarget(target, action: copy, for: .touchUpInside)
        copyItem = UIBarButtonItem(customView: ChatSelectBar.sized(copyButton))
        let blank = UIView()
        balanceItem = UIBarButtonItem(customView: ChatSelectBar.sized(blank))
        countItem = UIBarButtonItem(customView: countLabel)
        super.init(frame: CGRect(x: 0, y: 0, width: 320, height: KQSize.targetIos))

        // Named in our words: the glyph alone gives VoiceOver nothing to read, and a walk of the app no button to find
        // (16.12.2026).
        forwardItem.accessibilityLabel = String(localized: "chat_forward_action")
        forwardItem.accessibilityIdentifier = identifiers + ".forward"
        forwardItem.tintColor = KQColor.ink
        deleteItem.accessibilityLabel = String(localized: "alert_delete")
        deleteItem.accessibilityIdentifier = identifiers + ".delete"
        deleteItem.tintColor = KQColor.danger
        copyButton.accessibilityLabel = String(localized: "group_messages_copy_action")
        copyButton.accessibilityIdentifier = identifiers + ".copy"
        copyButton.tintColor = KQColor.ink
        blank.isAccessibilityElement = false
        blank.isUserInteractionEnabled = false
        countLabel.translatesAutoresizingMaskIntoConstraints = false
        countLabel.textAlignment = .center
        countLabel.accessibilityIdentifier = identifiers + ".count"
        countLabel.accessibilityTraits = UIAccessibilityTraitStaticText | UIAccessibilityTraitUpdatesFrequently
        let start = [forwardItem, copyItem]
        let end = [balanceItem, deleteItem]
        if #available(iOS 26.0, *) {
            for item in start + [countItem] + end {
                item.hidesSharedBackground = true
            }
        }
        items = start + [
            UIBarButtonItem(barButtonSystemItem: .flexibleSpace, target: nil, action: nil),
            countItem,
            UIBarButtonItem(barButtonSystemItem: .flexibleSpace, target: nil, action: nil),
        ] + end

        tintColor = KQColor.ink
        let look = UIToolbarAppearance()
        look.configureWithOpaqueBackground()
        look.backgroundColor = KQColor.surface
        look.shadowColor = nil
        standardAppearance = look
        compactAppearance = look
        scrollEdgeAppearance = look
        compactScrollEdgeAppearance = look
        // iOS 27 draws a toolbar on glass whatever its appearance asks: the composer under the bar showed through it
        // (27.2, 19.12.2026). The ground is a view of its own, under the items.
        let ground = UIView(frame: bounds)
        ground.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        ground.backgroundColor = KQColor.surface
        ground.isUserInteractionEnabled = false
        ground.accessibilityIdentifier = ChatSelectBar.groundIdentifier
        insertSubview(ground, at: 0)
        setCount(0)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The view the bar's ground is drawn by.
    static let groundIdentifier = "chat.select.ground"

    /// How many messages are picked: the count says it, and Forward, Copy and Delete wait for one.
    private(set) var count = 0

    func setCount(_ count: Int) {
        self.count = count
        countLabel.text = count > 0 ? String(localized: "air_selected_format", count) : nil
        forwardItem.isEnabled = count > 0
        copyButton.isEnabled = count > 0
        deleteItem.isEnabled = count > 0
    }

    /// `view` the size of a target (44), the custom view of an item: Copy and the blank that balances it are as wide.
    private static func sized(_ view: UIView) -> UIView {
        view.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            view.widthAnchor.constraint(equalToConstant: KQSize.targetIos),
            view.heightAnchor.constraint(equalToConstant: KQSize.targetIos),
        ])
        return view
    }

    /// The glyph of the message menu at the size of an icon of a bar (AirBarItem), in the colour of its item.
    private static func glyph(_ symbol: String) -> UIImage? {
        return ChatReactionPopup.sharedGlyph(for: symbol, side: KQSize.icon) ?? UIImage(systemName: symbol)
    }

    /// Forward, the glyph of the message menu's, pointing the way a message goes on in a layout `rightToLeft` or not,
    /// as in the menu (19.12.2026, the RTL audit). KHANDAQ (20.12.2026): mirrored as it is drawn
    /// (AirIcon.image(_:side:rightToLeft:)): marked to mirror in its view, it pointed the way of the language the app
    /// started in, as the ways back of the navigation bars did (StackBack.glyph).
    private static func forwardGlyph(rightToLeft: Bool) -> UIImage? {
        let symbol = "arrowshape.turn.up.right"
        return ChatReactionPopup.sharedGlyph(for: symbol, side: KQSize.icon, rightToLeft: rightToLeft)
            ?? UIImage(systemName: symbol)
    }

    override func layoutSubviews() {
        pointForward()
        super.layoutSubviews()
    }

    /// Forward points the way this bar lays its items out: drawn again only when it pointed the other way.
    private func pointForward() {
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        guard forwardPointsRightToLeft != rightToLeft else {
            return
        }
        forwardPointsRightToLeft = rightToLeft
        forwardItem.image = ChatSelectBar.forwardGlyph(rightToLeft: rightToLeft)
    }
}
