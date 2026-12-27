// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

// The parts of the group screens (design/redesign/02-plan.md, E13 to E15): the bar that replaces the field when you
// may only read, a member row of the group dossier and a contact row of an invitation list. The members and how many
// are online are the line under the name in the title (task 19A).

// MARK: - Read only

/// In place of the field when you may not write: why, and whom to ask; an observer, who cannot ask
/// inside the group, gets a line saying so instead of the button. The bar is as tall as its text up to
/// `screenShare` of the conversation under the header (ChatGroupController); past that, at the largest
/// text sizes, the text scrolls inside it and the log keeps its room. KHANDAQ (redesign v2, C06): it stands on the
/// composer's surface with no rule over it, as the kit draws no rule over the composer (Android 900a682da).
final class AirGroupReadOnlyBar: UIView {
    /// The most of the conversation under the header the bar takes. At AX5 the two lines of an observer
    /// had left the log 5 points in Russian; held to this share, the log keeps a third of the screen.
    static let screenShare: CGFloat = 0.4

    var onAsk: (() -> Void)?

    private let icon = UIImageView(image: AirIcon.image("eye"))
    private let textLabel = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)
    private let noteLabel = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)
    private let askButton = AirButton(style: .normal, title: "")
    /// Holds the text and the button: as tall as they are, until the share of the screen stops it.
    private let scroller = UIScrollView()
    /// Set when the text changes or the bar comes back; the next layout that finds the text taller than
    /// the bar flashes the scroll indicator once, so the rest below is not missed.
    private var flashWhenCut = false

    override var isHidden: Bool {
        didSet {
            if oldValue && !isHidden {
                flashWhenCut = true
                setNeedsLayout()
            }
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.surface
        accessibilityIdentifier = "air.group.readOnly"
        icon.tintColor = KQColor.ink3
        icon.contentMode = .scaleAspectFit
        icon.isAccessibilityElement = false
        textLabel.accessibilityIdentifier = "air.group.readOnly.text"
        noteLabel.accessibilityIdentifier = "air.group.readOnly.note"
        noteLabel.isHidden = true
        askButton.accessibilityIdentifier = "air.group.readOnly.ask"
        askButton.addTarget(self, action: #selector(askTapped), for: .touchUpInside)
        scroller.contentInsetAdjustmentBehavior = .never
        scroller.showsHorizontalScrollIndicator = false

        let texts = UIStackView(arrangedSubviews: [textLabel, noteLabel])
        texts.axis = .vertical
        texts.spacing = KQSpace.x6
        let line = UIStackView(arrangedSubviews: [icon, texts])
        line.axis = .horizontal
        line.alignment = .top
        line.spacing = KQSpace.x8
        let column = UIStackView(arrangedSubviews: [line, askButton])
        column.axis = .vertical
        column.spacing = KQSpace.x10
        addSubview(scroller)
        scroller.addSubview(column)

        scroller.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        column.snp.makeConstraints {
            $0.top.equalTo(scroller.contentLayoutGuide).offset(KQSpace.x12)
            $0.bottom.equalTo(scroller.contentLayoutGuide).offset(-KQSpace.x12)
            $0.leading.equalTo(safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(safeAreaLayoutGuide).offset(-KQSpace.x16)
        }
        // Nothing scrolls sideways. In height the bar takes what it holds, unless its share of the
        // screen, a required cap, stops it first. Just under the text's resistance to being squeezed
        // (750): where the cap stops the bar, the bar gives way and the text scrolls; at 750 the engine
        // squeezed the lines of an observer at AX5 instead.
        scroller.contentLayoutGuide.widthAnchor.constraint(equalTo: scroller.frameLayoutGuide.widthAnchor).isActive = true
        let fit = scroller.frameLayoutGuide.heightAnchor.constraint(equalTo: scroller.contentLayoutGuide.heightAnchor)
        fit.priority = UILayoutPriority(UILayoutPriority.defaultHigh.rawValue - 1)
        fit.isActive = true
        icon.snp.makeConstraints {
            $0.size.equalTo(KQSize.icon)
        }
        // The button has no height of its own above its minimum.
        askButton.snp.makeConstraints {
            $0.height.equalTo(KQSize.targetIos).priority(.medium)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard flashWhenCut, !isHidden, window != nil else {
            return
        }
        scroller.layoutIfNeeded()
        guard scroller.bounds.height > 0 else {
            return
        }
        flashWhenCut = false
        if scroller.contentSize.height > scroller.bounds.height + 1 {
            scroller.flashScrollIndicators()
        }
    }

    /// `note` says why there is nobody to ask inside the group; it stands in place of the button.
    func configure(text: String, askTitle: String?, canAsk: Bool, note: String? = nil) {
        if textLabel.text != text || noteLabel.text != note {
            flashWhenCut = true
            setNeedsLayout()
        }
        textLabel.text = text
        noteLabel.text = note
        noteLabel.isHidden = note == nil
        askButton.setTitle(askTitle ?? "")
        askButton.isHidden = askTitle == nil || note != nil
        askButton.isEnabled = canAsk
        askButton.accessibilityHint = canAsk ? nil : String(localized: "air_group_ask_nobody")
    }

    @objc private func askTapped() {
        onAsk?()
    }
}

// MARK: - Member row

/// A member of the group dossier: the tile with a dot while online, the name, the role and when this
/// phone last saw them. The whole row opens the member's actions; so does a long press. KHANDAQ (redesign v2, C06): the
/// kit's member row (.km-person): the tile of a row (44) 14 in, the name of a person, the presence alone under it (online
/// in the live colour) and the role at the end; at the accessibility text sizes the role goes under the name. VoiceOver
/// hears the name and the whole status line, as before.
final class AirGroupMemberRow: UIControl {
    var onLongPress: (() -> Void)?

    /// The member as of the last update of the members (update(member:status:)).
    private(set) var member: AirGroupMember
    /// Whether a tap or a long press opens the actions on the member.
    let opens: Bool
    /// KHANDAQ (inbox #81): the photo of the contact the member is known as, the tile shows it (AirMemberPhotos).
    private(set) var photo: UIImage?
    private let tile = AirTileView(side: KQSize.tileRow)
    /// KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 3): the dot of the chat list on the tile of a member online,
    /// ringed in the plate of the rows; none on your own tile, whose word stays.
    private let dot = AirOnlineDot(ring: KQColor.surface, dot: AirOnlineDot.side(onTile: KQSize.tileRow))
    private let nameLabel = AirKit.label(use: .personName, lines: 2)
    private let statusLabel = AirKit.label(.caption, color: KQColor.ink2, lines: 2)
    private let roleLabel = AirKit.label(.caption, weight: 500, color: KQColor.ink2, lines: 1)
    private let texts = UIStackView()
    private let line = UIStackView()

    /// `status`: what VoiceOver hears after the name (the role and the presence, AirGroupRoster.statusLine);
    /// `presence`: the second line (AirGroupRoster.presenceLine), the status where none is given.
    init(member: AirGroupMember, status: String, presence: String? = nil, opens: Bool, photo: UIImage? = nil) {
        self.member = member
        self.opens = opens
        self.photo = photo
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = opens ? UIAccessibilityTraitButton : UIAccessibilityTraitStaticText
        accessibilityIdentifier = member.isSelf ? "air.group.member.self" : "air.group.member"
        isUserInteractionEnabled = opens

        statusLabel.font = KQFont.tabular(KQFont.font(.caption))
        roleLabel.accessibilityIdentifier = "air.group.member.role"
        roleLabel.setContentHuggingPriority(.required, for: .horizontal)
        roleLabel.setContentCompressionResistancePriority(.required, for: .horizontal)
        show(member, status: status, presence: presence, after: nil, photoBefore: nil)

        texts.axis = .vertical
        texts.spacing = KQSpace.x2
        texts.addArrangedSubview(nameLabel)
        texts.addArrangedSubview(statusLabel)
        line.addArrangedSubview(tile)
        line.addArrangedSubview(texts)
        line.axis = .horizontal
        line.alignment = .center
        line.spacing = KQSpace.x12
        line.isUserInteractionEnabled = false
        addSubview(line)
        addSubview(dot)

        line.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpace.x10)
            $0.leading.trailing.equalToSuperview().inset(KQSpacing.rowInline)
        }
        tile.snp.makeConstraints {
            $0.size.equalTo(KQSize.tileRow)
        }
        dot.snp.makeConstraints {
            $0.size.equalTo(dot.outerSide)
            $0.trailing.bottom.equalTo(tile).offset(KQStroke.focus)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.rowDesk)
        }
        arrange()

        if opens {
            accessibilityHint = String(localized: "air_group_member_hint")
            let press = UILongPressGestureRecognizer(target: self, action: #selector(longPressed(_:)))
            addGestureRecognizer(press)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.selected : .clear
        }
    }

    /// KHANDAQ (inbox #52, 29.11.2026): the member's new name, role or presence in the row they have; an update of the
    /// members changes what the rows say, not the rows.
    func update(member: AirGroupMember, status: String, presence: String? = nil, photo: UIImage? = nil) {
        let previous = self.member
        let photoBefore = self.photo
        self.member = member
        self.photo = photo
        show(member, status: status, presence: presence, after: previous, photoBefore: photoBefore)
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            arrange()
        }
    }

    /// The role at the end of the row; at the accessibility text sizes under the name, where beside it the name would
    /// break in the middle of a word.
    private func arrange() {
        let under = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        roleLabel.removeFromSuperview()
        if under {
            texts.insertArrangedSubview(roleLabel, at: 1)
        }
        else {
            line.addArrangedSubview(roleLabel)
        }
    }

    /// What the row says of `member`; of what it said of `previous`, only what changed is set again.
    private func show(_ member: AirGroupMember, status: String, presence: String?, after previous: AirGroupMember?,
                      photoBefore: UIImage?) {
        if previous?.name != member.name || previous?.toneKey != member.toneKey || photoBefore !== photo {
            tile.configure(style: member.isSelf
                               ? .me(initials: AirInitials.from(member.name))
                               : .person(initials: AirInitials.from(member.name), tone: AirTone.index(for: member.toneKey)),
                           photo: photo)
        }
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): no dot on somebody whose presence shows approximately.
        dot.show(member.showsDot, animated: previous != nil)
        let name = member.isSelf ? String(localized: "air_group_member_you_format", NameDisplay.isolate(member.name)) : member.name
        if nameLabel.text != name {
            nameLabel.text = name
        }
        let second = presence ?? status
        if statusLabel.text != second {
            statusLabel.text = second
        }
        statusLabel.textColor = member.showsOnline && presence != nil ? KQColor.live : KQColor.ink2
        let role = member.role.groupLocalizedName
        if roleLabel.text != role {
            roleLabel.text = role
        }
        roleLabel.isHidden = presence == nil
        accessibilityLabel = name
        accessibilityValue = status
    }

    @objc private func longPressed(_ recognizer: UILongPressGestureRecognizer) {
        if recognizer.state == .began {
            onLongPress?()
        }
    }
}

// MARK: - Invitation row

/// A contact on an invitation list: the tile, the name, a note (already in the group, or the invitation
/// waits until they are online), and a round mark that fills when chosen. KHANDAQ (redesign v2, C06): the kit's invite
/// row: the tile of a row (44) 14 in, the name of a person, under it the note or "online" in the live colour, at the end
/// a round check in the action colour when chosen and a ring when not; a member of the group has the group's glyph there
/// in the second ink, no check, and the name in the second ink. KHANDAQ (PRS-01, docs/DESIGN-online-badge.md sections 3
/// and 4): the online dot on the tile; the row follows the contact in its place while the list is open.
final class AirInviteRow: UIControl {
    /// The contact as of the last update (update(candidate:)).
    private(set) var candidate: AirInviteCandidate
    private let tile = AirTileView(side: KQSize.tileRow)
    let onlineDot = AirOnlineDot(ring: KQColor.surface, dot: AirOnlineDot.side(onTile: KQSize.tileRow))
    private let nameLabel = AirKit.label(use: .personName, lines: 2)
    private let noteLabel = AirKit.label(.caption, color: KQColor.ink2, lines: 2)
    private let mark = AirRoundMark()
    private let memberGlyph = UIImageView(image: AirIcon.image("users"))

    init(candidate: AirInviteCandidate) {
        self.candidate = candidate
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityIdentifier = "air.invite.contact"

        memberGlyph.tintColor = KQColor.ink2
        memberGlyph.contentMode = .scaleAspectFit
        memberGlyph.isAccessibilityElement = false
        memberGlyph.accessibilityIdentifier = "air.invite.contact.member"

        let texts = AirKit.column([nameLabel, noteLabel], spacing: KQSpace.x2)
        let row = UIStackView(arrangedSubviews: [tile, texts, mark, memberGlyph])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = KQSpace.x12
        row.isUserInteractionEnabled = false
        addSubview(row)
        addSubview(onlineDot)

        row.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpace.x10)
            $0.leading.trailing.equalToSuperview().inset(KQSpacing.rowInline)
        }
        tile.snp.makeConstraints {
            $0.size.equalTo(KQSize.tileRow)
        }
        onlineDot.snp.makeConstraints {
            $0.size.equalTo(onlineDot.outerSide)
            $0.trailing.bottom.equalTo(tile).offset(KQStroke.focus)
        }
        mark.snp.makeConstraints {
            $0.size.equalTo(KQSize.icon)
        }
        memberGlyph.snp.makeConstraints {
            $0.size.equalTo(KQSize.icon)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.rowDesk)
        }
        showCandidate(animated: false)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isSelected: Bool {
        didSet {
            apply()
        }
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.selected : .clear
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        apply()
    }

    /// KHANDAQ (PRS-01): the same contact as they are now; a row whose contact did not change is not drawn again.
    func update(candidate: AirInviteCandidate) {
        guard candidate != self.candidate else {
            return
        }
        self.candidate = candidate
        showCandidate(animated: true)
    }

    /// What the row says of the contact: the name, the dot, and under the name why they are not offered, that the
    /// invitation waits for them, or "online".
    private func showCandidate(animated: Bool) {
        isEnabled = candidate.canInvite
        tile.configure(style: .person(initials: AirInitials.from(candidate.name), tone: AirTone.index(for: candidate.publicKey)), photo: nil)
        onlineDot.show(candidate.isOnline, animated: animated)
        nameLabel.text = candidate.name
        let reason = AirInviteList.note(for: candidate)
        let note = reason ?? (candidate.isOnline ? String(localized: "air_reach_live") : nil)
        noteLabel.text = note
        noteLabel.isHidden = (note ?? "").isEmpty
        noteLabel.textColor = reason == nil && candidate.isOnline ? KQColor.live : KQColor.ink2
        accessibilityLabel = candidate.name
        apply()
    }

    private func apply() {
        let enabled = candidate.canInvite
        mark.isHidden = !enabled
        memberGlyph.isHidden = enabled
        mark.isOn = isSelected
        nameLabel.textColor = enabled ? KQColor.ink : KQColor.ink2
        var traits = UIAccessibilityTraitButton
        if isSelected {
            traits |= UIAccessibilityTraitSelected
        }
        if !enabled {
            traits |= UIAccessibilityTraitNotEnabled
        }
        accessibilityTraits = traits
        accessibilityValue = AirInviteList.spokenNote(for: candidate)
    }
}

/// KHANDAQ (redesign v2, C06): the round mark of a row that can be chosen, drawn as a circle: a ring in the strong line
/// colour, or, when on, a disc of the switch's action colour (switch-on) under a white check (fixed-white), as the
/// check of a row in Select of chats (AirRowCell) and of messages (the tint of the log) has it. A layer with corners
/// of half its side drew a rounded square in the pictures of the screen. KHANDAQ (20.12.2026, main): it was the accent
/// under on-accent, a pale disc with a dark check in the dark theme, unlike every other check of a choice.
final class AirRoundMark: UIView {
    var isOn = false {
        didSet {
            guard oldValue != isOn else {
                return
            }
            check.isHidden = !isOn
            setNeedsDisplay()
        }
    }

    private let check = UIImageView(image: AirIcon.image("check"))

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        isOpaque = false
        contentMode = .redraw
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        check.tintColor = KQColor.fixedWhite
        check.contentMode = .scaleAspectFit
        check.isHidden = true
        addSubview(check)
        check.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(KQSize.iconSmall)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The circle of `bounds`: the square of its shorter side in its middle, so a frame that is not square still draws a
    /// circle, never an ellipse.
    static func circle(in bounds: CGRect) -> CGRect {
        let side = min(bounds.width, bounds.height)
        return CGRect(x: bounds.midX - side / 2, y: bounds.midY - side / 2, width: side, height: side)
    }

    override func draw(_ rect: CGRect) {
        let circle = AirRoundMark.circle(in: bounds)
        if isOn {
            KQColor.switchOn.setFill()
            UIBezierPath(ovalIn: circle).fill()
        }
        else {
            let line = KQStroke.strong
            let ring = UIBezierPath(ovalIn: circle.insetBy(dx: line / 2, dy: line / 2))
            ring.lineWidth = line
            KQColor.lineStrong.setStroke()
            ring.stroke()
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        setNeedsDisplay()
    }
}

// MARK: - Search field

/// KHANDAQ (redesign v2, shared): the kit's search field (.query, .km-find; on Android AirQueryField) for every screen
/// that searches a list: the search glyph, the words and the X that clears them, on a plate one step off its ground
/// (field-fill on paper, paper on the page) at the radius query-ios, never below the touch target; while the words are
/// typed, a ring in the action colour (.km-find:focus-within). It only draws the field and clears it: what the words
/// find stays the screen's, which listens to `onChange`.
///
/// The X shows while there are words and keeps its room while there are none, so the words do not move under the
/// finger; a tap on it empties the words (`onChange` then gets "", and the screen shows its whole list) and leaves the
/// focus in them. VoiceOver reads the hint as the field's name and the X as "Clear".
///
/// KHANDAQ (redesign v2, C02; on Android AirQueryField.action, 87fe7eca4): an action of the screen may stand at the end
/// of the empty field, as the list's Scan QR does (setAction): a target of 44 with the kit's glyph in the second ink,
/// named for VoiceOver; the X takes its place once there are words.
final class AirSearchField: UIView, UITextFieldDelegate {
    var onChange: ((String) -> Void)?
    /// Told the words on Return, the focus kept in the field; with none, Return closes the keyboard.
    var onReturn: ((String) -> Void)?
    /// Told when the words are taken up to be typed (true) and left (false).
    var onFocusChange: ((Bool) -> Void)?

    let textField = UITextField()
    /// The X that clears the words.
    let clearButton = UIButton(type: .custom)
    /// The action at the end of the empty field (setAction).
    let actionButton = UIButton(type: .custom)
    private var onAction: (() -> Void)?
    private let glyph = UIImageView(image: AirIcon.image("search"))

    init(placeholder: String) {
        super.init(frame: .zero)
        layer.cornerRadius = KQRadius.queryIos
        glyph.tintColor = KQColor.ink2
        glyph.contentMode = .scaleAspectFit
        glyph.isAccessibilityElement = false
        textField.font = KQFont.font(.body)
        textField.adjustsFontForContentSizeCategory = true
        textField.textColor = KQColor.ink
        textField.tintColor = KQColor.accent
        textField.attributedPlaceholder = NSAttributedString(string: placeholder,
                                                             attributes: [.foregroundColor: KQColor.ink2])
        textField.accessibilityLabel = placeholder
        textField.clearButtonMode = .never
        textField.returnKeyType = .search
        textField.autocorrectionType = .no
        textField.spellCheckingType = .no
        textField.delegate = self
        textField.addTarget(self, action: #selector(changed), for: .editingChanged)
        textField.addTarget(self, action: #selector(focusChanged), for: [.editingDidBegin, .editingDidEnd])
        clearButton.setImage(AirIcon.image("x", side: KQSize.iconSmall), for: .normal)
        clearButton.tintColor = KQColor.ink2
        clearButton.accessibilityLabel = String(localized: "air_nc_clear")
        clearButton.addTarget(self, action: #selector(clearTapped), for: .touchUpInside)
        actionButton.tintColor = KQColor.ink2
        actionButton.isHidden = true
        actionButton.addTarget(self, action: #selector(actionTapped), for: .touchUpInside)
        addSubview(glyph)
        addSubview(textField)
        addSubview(clearButton)
        addSubview(actionButton)
        glyph.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x12)
            $0.centerY.equalToSuperview()
            $0.size.equalTo(KQSize.icon)
        }
        textField.snp.makeConstraints {
            $0.leading.equalTo(glyph.snp.trailing).offset(KQSpace.x8)
            $0.trailing.equalTo(clearButton.snp.leading)
            $0.top.bottom.equalToSuperview().inset(KQSpace.x4)
        }
        clearButton.snp.makeConstraints {
            $0.trailing.centerY.equalToSuperview()
            $0.size.equalTo(KQSize.targetIos)
        }
        actionButton.snp.makeConstraints {
            $0.edges.equalTo(clearButton)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        apply()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// KHANDAQ (21.12.2026): the words begin at the search glyph. A field's natural side is the phone's, so with Arabic
    /// picked in the app on an English phone they stood at the other end of the field until the next start.
    override func layoutSubviews() {
        super.layoutSubviews()
        let start: NSTextAlignment = airRunsRightToLeft ? .right : .left
        if textField.textAlignment != start {
            textField.textAlignment = start
        }
    }

    /// The words; set by the screen, they tell no one (onChange is for what is typed).
    var text: String {
        get {
            return textField.text ?? ""
        }
        set {
            textField.text = newValue
            apply()
        }
    }

    /// The action at the end of the empty field: the kit's `glyph` at the bar's size, `label` for VoiceOver; nil takes
    /// it away.
    func setAction(glyph: String, label: String, identifier: String, onTap: @escaping () -> Void) {
        actionButton.setImage(AirIcon.image(glyph, side: KQSize.icon), for: .normal)
        actionButton.accessibilityLabel = label
        actionButton.accessibilityIdentifier = identifier
        onAction = onTap
        apply()
    }

    func removeAction() {
        onAction = nil
        apply()
    }

    func textFieldShouldReturn(_ textField: UITextField) -> Bool {
        guard let onReturn = onReturn else {
            textField.resignFirstResponder()
            return true
        }
        onReturn(text)
        return false
    }

    /// The plate takes its colour from the ground it stands on, known once it is placed.
    override func didMoveToWindow() {
        super.didMoveToWindow()
        apply()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        apply()
    }

    @objc private func changed() {
        apply()
        onChange?(text)
    }

    @objc private func focusChanged() {
        apply()
        onFocusChange?(textField.isEditing)
    }

    @objc private func actionTapped() {
        onAction?()
    }

    @objc private func clearTapped() {
        textField.text = ""
        if !textField.isFirstResponder {
            textField.becomeFirstResponder()
        }
        changed()
    }

    private func apply() {
        backgroundColor = AirKit.standsOnPaper(self) ? KQColor.fieldFill : KQColor.surface
        layer.borderWidth = textField.isEditing ? KQStroke.focus : 0
        layer.borderColor = airCGColor(KQColor.accent)
        clearButton.isHidden = text.isEmpty
        actionButton.isHidden = onAction == nil || !text.isEmpty
    }
}

// MARK: - Invitation list

/// The contacts to invite, online first, with a search from eight contacts on. Used by "New group" and
/// by "Invite" in the group dossier. KHANDAQ (PRS-01, docs/DESIGN-online-badge.md): the order is the one the list opened
/// with: who comes online or goes, or joins the group, changes their row where it stands.
final class AirInviteListView: UIView {
    var onChange: (() -> Void)?

    /// The chosen contacts by key: a friend number is only a slot of this session.
    private(set) var selected = Set<String>()
    /// In the order of the list.
    private var candidates: [AirInviteCandidate] = []
    /// The rows the search shows now.
    private var rows: [AirInviteRow] = []
    private let search = AirSearchField(placeholder: String(localized: "air_invite_search"))
    private let list = UIStackView()
    private let plate = UIView()
    private let emptyLabel = AirKit.note("")
    private static let searchFrom = 8

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "air.invite.list"
        list.axis = .vertical
        plate.backgroundColor = KQColor.surface
        plate.layer.cornerRadius = KQRadius.cardPhone
        plate.layer.cornerCurve = .continuous
        plate.clipsToBounds = true
        plate.addSubview(list)
        list.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        search.onChange = { [weak self] _ in
            self?.reload()
        }
        let column = AirKit.column([search, plate, emptyLabel], spacing: KQSpace.x8)
        addSubview(column)
        column.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(candidates: [AirInviteCandidate]) {
        let before = self.candidates
        self.candidates = AirInviteList.arranged(candidates, keeping: before)
        let invitable = Set(candidates.filter { $0.canInvite }.map { $0.publicKey })
        selected = selected.intersection(invitable)
        search.isHidden = candidates.count < AirInviteListView.searchFrom
        let samePeople = before.count == candidates.count && zip(before, self.candidates).allSatisfy {
            $0.publicKey == $1.publicKey && $0.name == $1.name
        }
        if samePeople && !candidates.isEmpty {
            updateRows()
        }
        else {
            reload()
        }
    }

    /// KHANDAQ (PRS-01): the contacts online now, by key in upper case: those who came online or went say it in their
    /// rows, and no other row is drawn again. KHANDAQ (PRS-02): `approximate`, the words of those whose presence shows
    /// approximately, by key in upper case (AirContactsOnline.approximate).
    func show(online keys: Set<String>, approximate: [String: OnlineSeenWords] = [:]) {
        candidates = candidates.map {
            let key = $0.publicKey.uppercased()
            return $0.with(isOnline: keys.contains(key), approximate: approximate[key])
        }
        updateRows()
    }

    /// The contacts as they are now in the rows they have.
    private func updateRows() {
        let now = Dictionary(candidates.map { ($0.publicKey, $0) }, uniquingKeysWith: { first, _ in first })
        for row in rows {
            guard let candidate = now[row.candidate.publicKey] else {
                continue
            }
            row.update(candidate: candidate)
            if row.isSelected != selected.contains(candidate.publicKey) {
                row.isSelected = !row.isSelected
            }
        }
    }

    var chosen: [AirInviteCandidate] {
        return candidates.filter { selected.contains($0.publicKey) }
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5.1): chooses the contacts of `keys` that can be invited, as a tap on
    /// their rows does (To new group of a contact's row).
    func choose(keys: [String]) {
        let wanted = Set(keys.map { $0.uppercased() })
        for candidate in candidates where candidate.canInvite && wanted.contains(candidate.publicKey.uppercased()) {
            selected.insert(candidate.publicKey)
        }
        reload()
        onChange?()
    }

    private func reload() {
        list.arrangedSubviews.forEach { $0.removeFromSuperview() }
        let shown = AirInviteList.matching(candidates, query: search.text)
        rows = []
        for candidate in shown {
            let row = AirInviteRow(candidate: candidate)
            row.isSelected = selected.contains(candidate.publicKey)
            row.addTarget(self, action: #selector(rowTapped(_:)), for: .touchUpInside)
            list.addArrangedSubview(row)
            rows.append(row)
        }
        // KHANDAQ (redesign v2, C06): the kit's rule between the rows of one card (.row+.row), the whole width.
        AirKit.addRowHairlines(rows)
        plate.isHidden = shown.isEmpty
        if candidates.isEmpty {
            emptyLabel.text = String(localized: "air_invite_no_contacts")
        }
        else if shown.isEmpty {
            emptyLabel.text = String(localized: "air_invite_nobody_found")
        }
        else {
            emptyLabel.text = nil
        }
        emptyLabel.isHidden = emptyLabel.text == nil
    }

    @objc private func rowTapped(_ row: AirInviteRow) {
        let key = row.candidate.publicKey
        if selected.contains(key) {
            selected.remove(key)
        }
        else {
            selected.insert(key)
        }
        row.isSelected = selected.contains(key)
        onChange?()
    }
}

// MARK: - Khandaq Community

/// KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 1): the card at the top of the chat of Khandaq Community, in the
/// group's top stack under the pinned strip, over the log: what the group is, why the person is in it and what they
/// can do, and Got it, which takes it away for good in the profile. The plate of the card of encryption
/// (ChatPrivateController): sunken, the radius of a card. At most `AirGroupReadOnlyBar.screenShare` of the
/// conversation (ChatGroupController); past that its words scroll inside it, the title and Got it in sight.
/// KHANDAQ (redesign v2, C06): no mockup of its own: the request card's inset of 16 (AirRequestCell) and its words in
/// the body's size, as the request card writes its message (Android 9e6263ad6).
final class AirCommunityCardView: UIView {
    var onGotIt: (() -> Void)?

    private let plate = UIView()
    private let titleLabel = AirKit.label(.label, weight: 600, color: KQColor.ink, lines: 0)
    private let wordsLabel = AirKit.label(.body, weight: 400, color: KQColor.ink2, lines: 0)
    private let scroller = UIScrollView()
    let gotItButton = AirButton(style: .ink, title: "")

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "air.group.communityHint"
        plate.backgroundColor = KQColor.sunken
        plate.layer.cornerRadius = KQRadius.card
        plate.clipsToBounds = true
        titleLabel.text = String(localized: "air_community_hint_title")
        titleLabel.accessibilityTraits = UIAccessibilityTraitHeader
        titleLabel.accessibilityIdentifier = "air.group.communityHint.title"
        wordsLabel.text = KhandaqCommunity.cardWords
        wordsLabel.accessibilityIdentifier = "air.group.communityHint.words"
        gotItButton.setTitle(String(localized: "air_community_hint_got_it"))
        gotItButton.accessibilityIdentifier = "air.group.communityHint.gotIt"
        gotItButton.addTarget(self, action: #selector(gotItTapped), for: .touchUpInside)
        scroller.contentInsetAdjustmentBehavior = .never
        scroller.showsHorizontalScrollIndicator = false

        addSubview(plate)
        plate.addSubview(titleLabel)
        plate.addSubview(scroller)
        scroller.addSubview(wordsLabel)
        plate.addSubview(gotItButton)

        plate.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x8)
            $0.bottom.equalToSuperview().offset(-KQSpace.x4)
            $0.leading.equalTo(safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(safeAreaLayoutGuide).offset(-KQSpace.x16)
        }
        titleLabel.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x16)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x16)
        }
        scroller.snp.makeConstraints {
            $0.top.equalTo(titleLabel.snp.bottom).offset(KQSpace.x4)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x16)
        }
        wordsLabel.snp.makeConstraints {
            $0.edges.equalTo(scroller.contentLayoutGuide)
        }
        gotItButton.snp.makeConstraints {
            $0.top.equalTo(scroller.snp.bottom).offset(KQSpace.x8)
            $0.trailing.equalToSuperview().offset(-KQSpace.x16)
            $0.bottom.equalToSuperview().offset(-KQSpace.x16)
            $0.leading.greaterThanOrEqualToSuperview().offset(KQSpace.x16)
            // As wide as its words, at the end edge (COMMUNITY-HINT.md rule 5): an AirButton has no width of its own.
            $0.width.equalTo(0).priority(1.0)
        }
        // Nothing scrolls sideways. In height the words take what they need, unless the card's share of the
        // conversation, a required cap (ChatGroupController), stops it first: then they scroll, as the read-only bar's.
        scroller.contentLayoutGuide.widthAnchor.constraint(equalTo: scroller.frameLayoutGuide.widthAnchor).isActive = true
        let fit = scroller.frameLayoutGuide.heightAnchor.constraint(equalTo: scroller.contentLayoutGuide.heightAnchor)
        fit.priority = UILayoutPriority(UILayoutPriority.defaultHigh.rawValue - 1)
        fit.isActive = true
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The words that scroll past the card's share: the tests read whether they are cut.
    var wordsAreCut: Bool {
        layoutIfNeeded()
        return scroller.contentSize.height > scroller.bounds.height + 1
    }

    var titleText: String? {
        return titleLabel.text
    }

    var wordsText: String? {
        return wordsLabel.text
    }

    @objc private func gotItTapped() {
        onGotIt?()
    }
}

// MARK: - Padded card

/// KHANDAQ (redesign v2, C06): a section of the group screens that has no mockup of its own, in the style of the kit's
/// cards: its parts on a card of the kit (AirKit.card) 16 in from its edges, 8 apart, under the section's heading (as
/// Android's AirGroupDossierActivity.card).
enum AirGroupCard {
    static func padded(_ parts: [UIView]) -> UIView {
        let card = AirKit.card()
        let column = AirKit.column(parts, spacing: KQSpace.x8)
        card.addSubview(column)
        column.snp.makeConstraints {
            $0.edges.equalToSuperview().inset(KQSpace.x16)
        }
        return card
    }
}

// MARK: - Option row

/// KHANDAQ (redesign v2, C06): the kit's option row (.km-option): the question, the value held and a chevron that points
/// down. A tap opens the choices as the system's menu, a check by the one held: the kit's select as iOS draws one, as the
/// dossier's Notifications open theirs. A pick goes to `onPick`; the screen applies it and shows what is held then with
/// `choose(_:)`. A row that only says its value (`opens` false) has no chevron and opens nothing.
final class AirOptionRow: UIControl {
    /// One answer: its words in the menu, and the identifier of its item there.
    struct Choice: Equatable {
        let title: String
        let identifier: String
    }

    /// The index of the answer picked in the menu, also the one held.
    var onPick: ((Int) -> Void)?

    let opens: Bool
    let titleLabel = AirKit.label(.body, color: KQColor.ink, lines: 0)
    let valueLabel = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 2)
    private(set) var choices: [Choice] = []
    /// The answer held, an index of `choices`; nil while none of them is.
    private(set) var chosen: Int?
    private let chevron = UIImageView(image: AirIcon.image("chevron-down"))
    private let texts = UIStackView()

    init(title: String, value: String? = nil, opens: Bool, inset: CGFloat = KQSpacing.rowInline) {
        self.opens = opens
        super.init(frame: .zero)
        titleLabel.text = title
        titleLabel.setContentHuggingPriority(UILayoutPriority(rawValue: UILayoutPriority.defaultLow.rawValue - 1), for: .horizontal)
        valueLabel.setContentHuggingPriority(.defaultHigh, for: .horizontal)
        valueLabel.setContentCompressionResistancePriority(.defaultHigh, for: .horizontal)
        chevron.tintColor = KQColor.ink2
        chevron.contentMode = .scaleAspectFit
        chevron.isHidden = !opens
        chevron.isAccessibilityElement = false
        texts.addArrangedSubview(titleLabel)
        texts.addArrangedSubview(valueLabel)
        texts.spacing = KQSpace.x8
        let stack = UIStackView(arrangedSubviews: [texts, chevron])
        stack.axis = .horizontal
        stack.alignment = .center
        stack.spacing = KQSpace.x8
        stack.isUserInteractionEnabled = false
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpacing.rowBlock)
            $0.leading.trailing.equalToSuperview().inset(inset)
        }
        chevron.snp.makeConstraints {
            $0.size.equalTo(KQSize.iconSmall)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(AirSettingRow.minHeight)
        }
        isAccessibilityElement = true
        accessibilityTraits = opens ? UIAccessibilityTraitButton : UIAccessibilityTraitStaticText
        accessibilityLabel = title
        isUserInteractionEnabled = opens
        isContextMenuInteractionEnabled = opens
        showsMenuAsPrimaryAction = opens
        setValue(value)
        arrange()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The answers the menu offers, `chosen` held among them.
    func setChoices(_ choices: [Choice], chosen: Int?) {
        self.choices = choices
        choose(chosen)
    }

    /// Holds the answer at `index`: the value says it, the menu checks it.
    func choose(_ index: Int?) {
        chosen = index.flatMap { choices.indices.contains($0) ? $0 : nil }
        if let chosen = chosen {
            setValue(choices[chosen].title)
        }
    }

    func setValue(_ value: String?) {
        valueLabel.text = value
        valueLabel.isHidden = (value ?? "").isEmpty
        accessibilityValue = value
    }

    /// The answer at `index` picked, as its item in the menu picks it.
    func pick(_ index: Int) {
        guard choices.indices.contains(index) else {
            return
        }
        onPick?(index)
    }

    /// The menu of the answers, read as it opens; nil for a row that opens nothing.
    func menu() -> UIMenu? {
        guard opens, !choices.isEmpty else {
            return nil
        }
        let actions = choices.enumerated().map { index, choice in
            UIAction(title: choice.title, identifier: UIAction.Identifier(choice.identifier),
                     state: index == chosen ? .on : .off) { [weak self] _ in
                self?.pick(index)
            }
        }
        return UIMenu(title: "", children: actions)
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.selected : .clear
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        arrange()
    }

    override func contextMenuInteraction(_ interaction: UIContextMenuInteraction,
                                         configurationForMenuAtLocation location: CGPoint) -> UIContextMenuConfiguration? {
        guard let menu = menu() else {
            return nil
        }
        return UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { _ in
            return menu
        }
    }

    /// At the accessibility text sizes the value goes under the question, as in the system Settings.
    private func arrange() {
        let under = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        texts.axis = under ? .vertical : .horizontal
        texts.alignment = under ? .leading : .center
        valueLabel.numberOfLines = under ? 0 : 2
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        valueLabel.textAlignment = under ? .natural : (rightToLeft ? .left : .right)
    }
}

// MARK: - Who reacted

/// KHANDAQ (inbox #172; design/DESIGN.md, "Who reacted, in a group"): who reacted to an entry of a group, and with what;
/// a long press on its chips opens it, and a screen reader's Who reacted on the entry. The app's sheet (the grabber,
/// radius `sheet`, on `raised`): the title "Who reacted", and under it one card with a row a reaction: yours first,
/// then the others in the order of the chips and, under one emoji, in the order they chose it. A row is the kit's
/// member row (the tile of a row, with their photo where the group shows one, else their initials in their tone; the
/// name, "You" for yours) with the emoji at its end. A long list scrolls under the title. Nothing in it opens or
/// changes anything; it closes as any sheet does. KHANDAQ (MSG-46, 26.12.2026): under the name, when the reaction was
/// given, where a time was kept.
final class AirWhoReactedController: UIViewController {
    struct Row: Equatable {
        let face: AirReactionFace
        let emoji: String
        /// KHANDAQ (MSG-46; design/DESIGN.md, "Who reacted"): when the reaction was given, as the line under the menu
        /// writes a moment ("today at 20:34", ChatMessageMenuFooter.moment); nil where no time was kept.
        let given: String?

        init(face: AirReactionFace, emoji: String, given: String? = nil) {
            self.face = face
            self.emoji = emoji
            self.given = given
        }

        /// KHANDAQ (MSG-46): when a reaction given at `at` seconds was given, in those words, seen from `now`; nil for
        /// 0, a reaction no time was kept for.
        static func given(at: Int64, now: Date = Date(), calendar: Calendar = Calendar.current,
                          locale: Locale = AppLanguage.locale,
                          twentyFourHours: Bool = MessageClock.twentyFourHours()) -> String? {
            guard at > 0 else {
                return nil
            }
            return ChatMessageMenuFooter.moment(Date(timeIntervalSince1970: TimeInterval(at)), now: now,
                                                calendar: calendar, locale: locale, twentyFourHours: twentyFourHours)
        }
    }

    let rows: [Row]
    /// The rows as the sheet shows them, in their order.
    private(set) var rowViews: [AirWhoReactedRow] = []
    private let titleLabel = AirKit.heading(String(localized: "air_reaction_who_reacted"))
    private let scroll = UIScrollView()
    private let card = AirKit.card()

    init(rows: [Row]) {
        self.rows = rows
        super.init(nibName: nil, bundle: nil)

        modalPresentationStyle = .pageSheet
        if let sheet = sheetPresentationController {
            sheet.prefersGrabberVisible = true
            sheet.preferredCornerRadius = KQRadius.sheet
            if #available(iOS 16.0, *) {
                // As tall as the list, up to the large sheet; a longer list scrolls.
                sheet.detents = [.custom { [weak self] context in
                    return min(self?.fittingHeight() ?? context.maximumDetentValue, context.maximumDetentValue)
                }, .large()]
            }
            else {
                sheet.detents = [.medium(), .large()]
            }
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.raised
        view.accessibilityIdentifier = "air.group.reactions"

        rowViews = rows.map { AirWhoReactedRow(row: $0) }
        AirKit.addRowHairlines(rowViews)
        let list = AirKit.column(rowViews, spacing: 0)
        card.addSubview(list)
        list.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }

        scroll.alwaysBounceVertical = false
        view.addSubview(titleLabel)
        view.addSubview(scroll)
        scroll.addSubview(card)
        titleLabel.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x24)
            $0.leading.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
        }
        scroll.snp.makeConstraints {
            $0.top.equalTo(titleLabel.snp.bottom).offset(KQSpace.x12)
            $0.leading.trailing.bottom.equalToSuperview()
        }
        card.snp.makeConstraints {
            $0.top.equalTo(scroll.contentLayoutGuide)
            $0.bottom.equalTo(scroll.contentLayoutGuide).offset(-KQSpace.x24)
            $0.leading.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
        }
        // Nothing scrolls sideways.
        scroll.contentLayoutGuide.widthAnchor.constraint(equalTo: scroll.frameLayoutGuide.widthAnchor).isActive = true
    }

    override func viewWillLayoutSubviews() {
        super.viewWillLayoutSubviews()
        titleLabel.airAlignToStart()
        rowViews.forEach {
            $0.nameLabel.airAlignToStart()
            $0.givenLabel.airAlignToStart()
        }
    }

    /// The title over the list, for the tests.
    var shownTitle: String? {
        return titleLabel.text
    }

    /// The height of the title and the whole list with their margins, at the width of the sheet.
    private func fittingHeight() -> CGFloat {
        loadViewIfNeeded()
        let sheetWidth = view.bounds.width > 0 ? view.bounds.width : UIScreen.main.bounds.width
        let width = sheetWidth - view.safeAreaInsets.left - view.safeAreaInsets.right - 2 * KQSpace.x16
        let fitting = CGSize(width: width, height: UILayoutFittingCompressedSize.height)
        let titleHeight = titleLabel.systemLayoutSizeFitting(fitting, withHorizontalFittingPriority: .required,
                                                             verticalFittingPriority: .fittingSizeLevel).height
        let cardHeight = card.systemLayoutSizeFitting(fitting, withHorizontalFittingPriority: .required,
                                                      verticalFittingPriority: .fittingSizeLevel).height
        return KQSpace.x24 + titleHeight + KQSpace.x12 + cardHeight + KQSpace.x24
    }
}

/// One reaction in the list of who reacted (AirWhoReactedController): the kit's member row, the row's 10 by 14, the tile
/// of a row (44), the name of a person ("You" for yours), and the emoji at the end. VoiceOver hears "name, emoji".
/// KHANDAQ (MSG-46; design/DESIGN.md, "Who reacted"): under the name a second line in `caption` and `ink-3`, one line
/// with an ellipsis, says when the reaction was given, where a time was kept; the name keeps one line then, and the row
/// grows with large text. VoiceOver hears it last: "name, emoji, today at 20:34".
final class AirWhoReactedRow: UIView {
    let row: AirWhoReactedController.Row
    private let tile = AirTileView(side: KQSize.tileRow, initialsFont: KQFont.font(.label, weight: 600),
                                   cornerRadius: KQSize.tileRow * KQRatio.avatarCorner)
    let nameLabel = AirKit.label(use: .personName, color: KQColor.ink, lines: 2)
    /// KHANDAQ (MSG-46): when the reaction was given; hidden where no time was kept.
    let givenLabel = AirKit.label(.caption, color: KQColor.ink3, lines: 1)
    private let emojiLabel = AirKit.label(.heading, lines: 1)

    init(row: AirWhoReactedController.Row) {
        self.row = row
        super.init(frame: .zero)
        let face = row.face
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitStaticText
        accessibilityIdentifier = face.isYou ? "air.group.reaction.self" : "air.group.reaction"

        tile.configure(style: face.style, photo: face.photo)
        nameLabel.text = face.isYou ? String(localized: "air_you") : face.name
        nameLabel.lineBreakMode = .byTruncatingTail
        nameLabel.setContentHuggingPriority(.defaultLow, for: .horizontal)
        nameLabel.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        emojiLabel.text = row.emoji
        emojiLabel.setContentHuggingPriority(.required, for: .horizontal)
        emojiLabel.setContentCompressionResistancePriority(.required, for: .horizontal)
        givenLabel.text = row.given
        givenLabel.lineBreakMode = .byTruncatingTail
        givenLabel.isHidden = row.given == nil
        givenLabel.setContentHuggingPriority(.defaultLow, for: .horizontal)
        givenLabel.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        if row.given != nil {
            nameLabel.numberOfLines = 1
        }
        accessibilityLabel = ([nameLabel.text ?? "", row.emoji] + (row.given.map { [$0] } ?? []))
            .joined(separator: SpokenJoin.current.parts)

        let words = UIStackView(arrangedSubviews: [nameLabel, givenLabel])
        words.axis = .vertical
        words.alignment = .fill
        words.spacing = KQSpace.x2
        let line = UIStackView(arrangedSubviews: [tile, words, emojiLabel])
        line.axis = .horizontal
        line.alignment = .center
        line.spacing = KQSpace.x12
        line.isUserInteractionEnabled = false
        addSubview(line)
        line.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpacing.rowBlock)
            $0.leading.trailing.equalToSuperview().inset(KQSpacing.rowInline)
        }
        tile.snp.makeConstraints {
            $0.size.equalTo(KQSize.tileRow)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The name as the row says it, for the tests.
    var shownName: String? {
        return nameLabel.text
    }

    /// KHANDAQ (MSG-46): when the reaction was given, as the row shows it; nil where it shows none. For the tests.
    var shownGiven: String? {
        return givenLabel.isHidden ? nil : givenLabel.text
    }
}
