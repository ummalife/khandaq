// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// The header of a conversation, next to the back button: the tile and the name on one line with the presence line
/// under it; no chevron after the name since the kit's header (redesign v2). The whole view is one button that opens
/// and closes the dossier. Task 19A: the presence of a person ("online", "typing", "offline for 25 minutes") and the
/// counts of a group ("128 members, 37 online") are said here and nowhere else; no band under the bar.
final class ChatPrivateTitleView: UIControl {
    /// A navigation bar measures a custom bar item once; the controller re-installs the item when the
    /// size of this view changes.
    var onSizeChanged: (() -> Void)?

    /// False for "For yourself" and for a removed contact: nothing to unfold, so no button (the way back in the title
    /// still takes taps).
    var opensDossier = true {
        didSet {
            isUserInteractionEnabled = opensDossier || showsBack
            updateAccessibility()
            updateMenuRepresentation()
            reportSizeIfChanged()
        }
    }

    /// The line under the name: a person's presence, a group's counts, a member's status; read with the name. Empty,
    /// the name stands alone in the middle of the bar.
    var presence = "" {
        didSet {
            guard presence != oldValue else {
                return
            }
            applyPresenceStyle()
            presenceLabel.isHidden = presence.isEmpty || isCompact
            updateAccessibility()
            reportSizeIfChanged()
        }
    }

    /// KHANDAQ (redesign v2, C03, the kit's chat header; on Android PRS-01): the person is online, directly or through
    /// a relay: the line under the name in the live colour and the dot on the photo's bottom end corner, from the same
    /// reach as the words. Never so for a group, Saved Messages or a person whose link is down.
    var presenceIsLive = false {
        didSet {
            guard presenceIsLive != oldValue else {
                return
            }
            applyPresenceStyle()
            onlineDot.show(presenceIsLive, animated: true)
        }
    }

    /// KHANDAQ (redesign v2, C06): the part of the line under the name drawn in the live colour, the rest in ink-2: a
    /// member's presence after their role ("founder, online"), the online part of a group's counts. It does not show
    /// the dot, which stays presenceIsLive's (a person or a member online, never a group). Nil: the whole line follows
    /// presenceIsLive. A part the line does not hold leaves the whole line in ink-2.
    var presenceLivePart: String? {
        didSet {
            guard presenceLivePart != oldValue else {
                return
            }
            applyPresenceStyle()
        }
    }

    /// The widest the name may run before it is cut short, so the buttons on the right keep their room.
    var maximumNameWidth: CGFloat = 160 {
        didSet {
            guard abs(maximumNameWidth - oldValue) > 0.5 else {
                return
            }
            nameWidthConstraint?.update(offset: maximumNameWidth)
            presenceWidthConstraint?.update(offset: maximumNameWidth)
            fillConstraint?.update(offset: maximumNameWidth)
            // The live part is kept whole within the new room.
            if presenceLivePart != nil {
                applyPresenceStyle()
            }
            reportSizeIfChanged()
        }
    }

    private(set) var isExpanded = false
    private(set) var name = ""

    /// KHANDAQ (redesign v2, C03): the kit's photo of the header, 40 at the corners of a face (avatar-corner).
    private let tile = AirTileView(side: KQSize.tileHeader, initialsFont: KQFont.font(.label, weight: 600),
                                   cornerRadius: KQSize.tileHeader * KQRatio.avatarCorner)
    /// The dot of the person online (presenceIsLive), ringed in the bar's ground. KHANDAQ (task 56, APP-15 level 2b):
    /// on a person's bars the bar's live colour cut into the bar.
    private let onlineDot = AirOnlineDot(ring: KQColor.bar(.bar, or: KQColor.surface),
                                         fill: KQColor.bar(.barLive, or: KQColor.liveDot))
    /// KHANDAQ (task 31, docs/AUTO-DELETE.md 9 rule 3): the small timer at the picture while the chat's timer is on;
    /// at its top end corner since the redesign v2, the bottom end one being the presence dot's (as on Android).
    private let autoDeleteMark = UIView()
    private let autoDeleteIcon = UIImageView(image: AirIcon.image("clock"))
    /// The chat's timer, seconds; 0 is off.
    private(set) var autoDeletePeriod: Int64 = 0
    private let nameLabel = UILabel()
    private let presenceLabel = UILabel()
    private let texts = UIStackView()
    private var nameWidthConstraint: Constraint?
    private var presenceWidthConstraint: Constraint?
    /// While the bar is measured (fitName): the name and the line under it as wide as they may run.
    private var fillConstraint: Constraint?
    private var lastReportedSize: CGSize = .zero
    /// KHANDAQ (iOS 27, 19.12.2026; as on Android): the way back drawn in the title itself, before the photo (DrawsStackBack):
    /// the kit's chevron-left at 27 in a target as tall as the bar. The bar's own back item, separate, took 72 points
    /// before the photo on iOS 27 (16 of margin, 44, 12 of gap) where the system's back button had left 49 on iOS 26.5.
    private let backButton = UIButton(type: .custom)
    /// The stack the way back goes back in, while the title shows it.
    private weak var backStack: KhandaqNavigationController?
    /// Which way the way back's chevron points (pointBack): right to left or not; nil before it is drawn.
    private var backPointsRightToLeft: Bool?
    /// The name, the line under it and the dossier for VoiceOver while the way back stands beside them: the title is then
    /// two elements, "Back" and the name.
    private lazy var nameElement = TitleNameElement(title: self)
    private var stackLeading: Constraint?
    /// Whether the title shows the way back now.
    var showsBack: Bool {
        return !backButton.isHidden
    }
    /// The bar item that shows this view (makeBarItem), whose menu representation follows the name and the tile.
    private weak var barItem: UIBarButtonItem?
    private var tileStyle: AirTileView.Style = .person(initials: "", tone: 0)
    private var tilePhoto: UIImage?
    /// The picture of the menu representation, made again when the tile changes.
    private var menuImage: UIImage?
    /// The widest the name may run on the bar it was last fitted to (fitName), and for what.
    private var fitted: (key: FitKey, width: CGFloat, compact: Bool)?
    /// The tile alone, without the name, where the bar has no room for a letter of the name.
    private(set) var isCompact = false

    private struct FitKey: Equatable {
        let barWidth: CGFloat
        let buttons: Int
        let textSize: UIContentSizeCategory
        let name: String
        /// The way back in the title takes room before the photo.
        let back: Bool
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        layer.cornerRadius = KQRadius.control
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityIdentifier = ChatPrivateTitleView.identifier

        // KHANDAQ (task 56, APP-15 level 2b): on a person's bars the title takes their roles: the name bar-ink, the
        // line under it bar-ink-2 and online bar-live, the timer bar-ink-2 on a disc of bar, the plate of a press
        // bar-selected; without bars the theme's own colours.
        nameLabel.font = ChatPrivateTitleView.nameFont()
        nameLabel.textColor = KQColor.bar(.barInk, or: KQColor.ink)
        nameLabel.numberOfLines = 1
        nameLabel.lineBreakMode = .byTruncatingTail
        nameLabel.textAlignment = .natural

        presenceLabel.font = ChatPrivateTitleView.presenceFont()
        presenceLabel.textColor = KQColor.bar(.barInk2, or: KQColor.ink2)
        presenceLabel.numberOfLines = 1
        presenceLabel.lineBreakMode = .byTruncatingTail
        presenceLabel.textAlignment = .natural
        presenceLabel.isHidden = true
        presenceLabel.accessibilityIdentifier = "air.chat.title.presence"

        texts.addArrangedSubview(nameLabel)
        texts.addArrangedSubview(presenceLabel)
        texts.axis = .vertical
        texts.alignment = .leading
        texts.spacing = 0

        let stack = UIStackView(arrangedSubviews: [tile, texts])
        stack.axis = .horizontal
        stack.alignment = .center
        stack.spacing = KQSpace.x8
        stack.isUserInteractionEnabled = false
        addSubview(stack)

        stack.snp.makeConstraints {
            $0.top.bottom.equalToSuperview()
            stackLeading = $0.leading.equalToSuperview().offset(KQSpace.x4).constraint
            $0.trailing.equalToSuperview().offset(-KQSpace.x4)
        }
        pointBack()
        // At the start of its target, where the stack's back item draws the chevron on the other screens.
        backButton.contentHorizontalAlignment = .leading
        backButton.tintColor = ThemeChrome.barTint
        backButton.accessibilityLabel = String(localized: "air_back")
        backButton.accessibilityIdentifier = StackBack.identifier
        backButton.isHidden = true
        backButton.addTarget(self, action: #selector(backTapped), for: .touchUpInside)
        addSubview(backButton)
        backButton.snp.makeConstraints {
            $0.top.bottom.leading.equalToSuperview()
            $0.width.equalTo(ChatPrivateTitleView.backWidth)
        }
        tile.snp.makeConstraints {
            $0.size.equalTo(KQSize.tileHeader)
        }
        onlineDot.isHidden = true
        addSubview(onlineDot)
        onlineDot.snp.makeConstraints {
            $0.size.equalTo(onlineDot.outerSide)
            $0.trailing.bottom.equalTo(tile).offset(KQStroke.focus)
        }
        // A plate of the bar's ground with the timer on it, over the bottom end corner of the picture.
        let markSide = KQSize.iconSmall
        autoDeleteMark.backgroundColor = KQColor.bar(.bar, or: KQColor.surface)
        autoDeleteMark.layer.cornerRadius = markSide / 2
        autoDeleteMark.isUserInteractionEnabled = false
        autoDeleteMark.isHidden = true
        autoDeleteMark.accessibilityIdentifier = "air.chat.title.autodelete"
        autoDeleteIcon.tintColor = KQColor.bar(.barInk2, or: KQColor.ink2)
        autoDeleteIcon.contentMode = .scaleAspectFit
        autoDeleteMark.addSubview(autoDeleteIcon)
        addSubview(autoDeleteMark)
        autoDeleteMark.snp.makeConstraints {
            $0.size.equalTo(markSide)
            $0.trailing.equalTo(tile.snp.trailing).offset(KQSpace.x4)
            $0.top.equalTo(tile.snp.top).offset(-KQSpace.x2)
        }
        autoDeleteIcon.snp.makeConstraints {
            $0.edges.equalToSuperview().inset(KQSpace.x2)
        }
        nameLabel.snp.makeConstraints {
            nameWidthConstraint = $0.width.lessThanOrEqualTo(maximumNameWidth).constraint
        }
        presenceLabel.snp.makeConstraints {
            presenceWidthConstraint = $0.width.lessThanOrEqualTo(maximumNameWidth).constraint
        }
        texts.snp.makeConstraints {
            fillConstraint = $0.width.equalTo(maximumNameWidth).constraint
        }
        fillConstraint?.deactivate()
        snp.makeConstraints {
            $0.height.equalTo(KQSize.targetIos)
        }
        // The name grows only as far as the bar has room for and is cut short with "...": at the
        // accessibility text sizes a long press shows it whole (the Large Content Viewer). A tap still opens
        // the dossier.
        AirLargeContent.show(on: self, title: nil, image: nil)
        updateAccessibility()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The view of a bar item: the bar shows the viewer from the properties of the view.
    override func didMoveToSuperview() {
        super.didMoveToSuperview()
        AirLargeContent.placeInteraction(on: self)
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        AirLargeContent.placeInteraction(on: self)
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.bar(.barSelected, or: KQColor.selected) : .clear
        }
    }

    func configure(name: String, style: AirTileView.Style, photo: UIImage?) {
        let nameChanged = name != self.name
        if style != tileStyle || photo !== tilePhoto {
            menuImage = nil
        }
        self.name = name
        nameLabel.text = name
        largeContentTitle = name
        tileStyle = style
        tilePhoto = photo
        tile.configure(style: style, photo: photo)
        updateAccessibility()
        if nameChanged || menuImage == nil {
            updateMenuRepresentation()
        }
        reportSizeIfChanged()
    }

    /// KHANDAQ (TF 143033): the bar item of this view, next to the back button. From iOS 26 a navigation bar moves the
    /// items it has no room for into a menu behind "⋯", which shows an item by its title and image and cannot show a
    /// custom view. The title keeps its view in the bar, the tile and the name are what the chat is, and the item
    /// stands in such a menu as its menu representation: the name with a picture of the tile, which opens the
    /// dossier as a tap on the title does. Where there is no dossier ("For yourself", a removed contact, a member's
    /// private messages) the name stands there dimmed and promises nothing.
    func makeBarItem() -> UIBarButtonItem {
        let item = UIBarButtonItem(customView: self)
        barItem = item
        updateMenuRepresentation()
        return item
    }

    /// The width the way back takes at the start of the title, its chevron at the start of it.
    static let backWidth: CGFloat = 36
    /// The identifier of the title, or of its name while the way back stands beside it (TitleNameElement).
    static let identifier = "air.chat.title"
    /// The identifier of the title while it holds the way back and the name.
    static let containerIdentifier = "air.chat.header"
    /// What the name is for VoiceOver: a button that opens the dossier, or a heading where there is none.
    private(set) var nameTraits = UIAccessibilityTraitButton

    /// The room a classic bar of `barWidth` leaves the name beside `buttons` buttons at its end: the estimate fitName
    /// starts from. The stack's back item takes a slot before the title; a title that draws the way back itself starts
    /// at the bar's margin (16 on iOS 26.5 and 27). The estimate stays under the room the bar really leaves, which
    /// fitName then grows to where the first button stands less the bar's gap: a title that asked for more was laid out
    /// narrower than it asked (5 points on 320, iOS 26.5, 19.12.2026), its label cut at the end of the live part.
    func estimatedRoom(barWidth: CGFloat, buttons: Int) -> CGFloat {
        let slot = KQSize.targetIos + KQSpace.x8
        let back = showsBack ? KQSpace.x16 : slot
        let chrome = KQSize.tileHeader + KQSpace.x8 + (showsBack ? ChatPrivateTitleView.backWidth : KQSpace.x4) + KQSpace.x4
        return barWidth - back - CGFloat(buttons) * slot - chrome - KQSpace.x16
    }

    /// KHANDAQ (iOS 27, 19.12.2026, main): the room the name has beside actions drawn on the bar (AirHeaderActions,
    /// `actions` points wide, the last 6 from the bar's end edge within its safe area): the title starts at the bar's
    /// margin (16 on iOS 27) and ends 8 before the first action.
    func estimatedRoom(barWidth: CGFloat, safeArea: UIEdgeInsets, drawnActions actions: CGFloat) -> CGFloat {
        let chrome = KQSize.tileHeader + KQSpace.x8 + (showsBack ? ChatPrivateTitleView.backWidth : KQSpace.x4) + KQSpace.x4
        return barWidth - safeArea.left - safeArea.right - KQSpace.x16 - chrome - KQSpace.x8 - KQSpace.x6 - actions
    }

    @objc private func backTapped() {
        backStack?.goBackFromTheBar()
    }

    /// A title without a dossier takes touches only for its way back: a touch on the name tracks nothing.
    override func beginTracking(_ touch: UITouch, with event: UIEvent?) -> Bool {
        return opensDossier && super.beginTracking(touch, with: event)
    }

    /// While the way back stands the title is a container of two elements for VoiceOver, "Back" and the name (which
    /// opens the dossier); without it, one element as before.
    private func updateAccessibilityElements() {
        if showsBack {
            isAccessibilityElement = false
            accessibilityElements = [backButton, nameElement]
        }
        else {
            accessibilityElements = nil
            isAccessibilityElement = true
        }
        updateAccessibility()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        pointBack()
        nameElement.follow()
    }

    /// KHANDAQ (20.12.2026): the way back's chevron points back the way this title lays the way back, the photo and the
    /// name out (StackBack.glyph): drawn again only when it pointed the other way.
    private func pointBack() {
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        guard backPointsRightToLeft != rightToLeft else {
            return
        }
        backPointsRightToLeft = rightToLeft
        backButton.setImage(StackBack.glyph(rightToLeft: rightToLeft), for: .normal)
    }

    /// The tap on the title, for the menu representation and for the tests.
    func openFromBar() {
        guard opensDossier else {
            return
        }
        sendActions(for: .touchUpInside)
    }

    private func updateMenuRepresentation() {
        guard let item = barItem else {
            return
        }
        if #available(iOS 16.0, *) {
            let open = UIAction(title: name, image: menuPicture(), attributes: opensDossier ? [] : [.disabled]) { [weak self] _ in
                self?.openFromBar()
            }
            item.menuRepresentation = open
        }
    }

    /// The person's photo in a round 24 point picture, or the glyph of the tile: a person, a group, the bookmark of
    /// "For yourself".
    private func menuPicture() -> UIImage? {
        if let made = menuImage {
            return made
        }
        let picture: UIImage?
        if let photo = tilePhoto {
            let side = KQSize.icon + KQSpace.x4
            let bounds = CGRect(x: 0, y: 0, width: side, height: side)
            picture = UIGraphicsImageRenderer(bounds: bounds).image { _ in
                UIBezierPath(ovalIn: bounds).addClip()
                let scale = max(side / max(photo.size.width, 1), side / max(photo.size.height, 1))
                let size = CGSize(width: photo.size.width * scale, height: photo.size.height * scale)
                photo.draw(in: CGRect(x: (side - size.width) / 2, y: (side - size.height) / 2, width: size.width, height: size.height))
            }.withRenderingMode(.alwaysOriginal)
        }
        else {
            switch tileStyle {
                case .group, .pendingGroup, .community:
                    picture = AirIcon.image("users")
                case .saved:
                    picture = AirIcon.image("bookmark")
                case .person, .pending, .me, .unconfirmed:
                    picture = UIImage(systemName: "person.crop.circle")
            }
        }
        menuImage = picture
        return picture
    }

    /// KHANDAQ (TF 143033): sets the widest the name may run: `estimate`, the room a classic bar leaves it (reckoned from
    /// the width of the screen), or less, as `bar` shows it next to `trailing`. A bar of iOS 26 moves the buttons it has
    /// no room for into its "⋯" menu; the name gives way instead, as wide as it can be with every button on the bar,
    /// found on the bar itself (AirTitleRoom.fits) a few points at a time, before the bar is drawn. Where not even the
    /// first letters fit, the title is its tile alone (isCompact); the name stays its spoken label and its large-text
    /// title. Measured once for a width of the bar, a number of buttons, a text size and a name; until the bar shows the
    /// title (a screen still on its way in) only the estimate is set, and the caller asks again once it has appeared.
    func fitName(estimate: CGFloat, trailing: [UIBarButtonItem], navigationItem: UINavigationItem, bar: UINavigationBar?) {
        let key = FitKey(barWidth: bar?.bounds.width ?? 0, buttons: trailing.count,
                         textSize: traitCollection.preferredContentSizeCategory, name: name, back: showsBack)
        if let fitted = fitted, fitted.key == key {
            setNameRoom(fitted.width, compact: fitted.compact)
            return
        }
        var widest = max(AirTitleRoom.shortestName, floor(estimate))
        setNameRoom(widest, compact: false)
        guard let bar = bar, AirTitleRoom.canMeasure(self, trailing: trailing, bar: bar) else {
            fitted = nil
            return
        }
        // Measured as wide as the name and the line under it may run, so a longer presence line later ("offline for
        // 25 minutes" after "online") or a longer name stays clear of the buttons too.
        fillConstraint?.update(offset: maximumNameWidth)
        fillConstraint?.activate()
        defer {
            fillConstraint?.deactivate()
            reportSizeIfChanged()
        }
        func fits() -> Bool {
            bar.layoutIfNeeded()
            return AirTitleRoom.fits(self, trailing: trailing, navigationItem: navigationItem, bar: bar)
        }
        // KHANDAQ (redesign v2, C06): the estimate reckons slots wider than the bar's, so a group's counts were cut with
        // room to spare ("5 members, 3 o..." on 402 points): the name and the line under it run as far as the first of
        // the buttons really stands, and are narrowed below only where the bar has no room for that.
        bar.layoutIfNeeded()
        if let spare = AirTitleRoom.spare(self, trailing: trailing, navigationItem: navigationItem, bar: bar), spare >= 1 {
            // The bar's own gap before its buttons is kept, on every phone: a title that came nearer was laid out narrower
            // than it asked (KHANDAQ 19.12.2026: with the way back in the title, by 5 points on 320, where the line had
            // been allowed to run to the first button itself for its live part), and its label lost the end of the live
            // part. Where the estimate already came nearer, the room shrinks by that much.
            let grown = spare - AirTitleRoom.barGap
            if abs(grown) >= 1 {
                widest = max(AirTitleRoom.shortestName, floor(widest + grown))
                setNameRoom(widest, compact: false)
            }
        }
        var width = widest
        var compact = false
        if !fits() {
            // The widest name that leaves every button on the bar, to within 4 points.
            var low = AirTitleRoom.shortestName
            var high = widest
            while high - low > KQSpace.x4 {
                let middle = floor((low + high) / 2)
                setNameRoom(middle, compact: false)
                if fits() {
                    low = middle
                }
                else {
                    high = middle
                }
            }
            width = low
            setNameRoom(width, compact: false)
            // A bar gives a button back from its menu only with room to spare: shorter until it does.
            while !fits() && width > AirTitleRoom.shortestName {
                width = max(AirTitleRoom.shortestName, width - KQSpace.x8)
                setNameRoom(width, compact: false)
            }
            if !fits() {
                compact = true
                setNameRoom(width, compact: true)
                bar.layoutIfNeeded()
            }
        }
        fitted = (key, width, compact)
    }

    private func setNameRoom(_ width: CGFloat, compact: Bool) {
        let compactChanged = compact != isCompact
        if compactChanged {
            isCompact = compact
            texts.isHidden = compact
            presenceLabel.isHidden = presence.isEmpty || compact
        }
        if compactChanged && compact {
            fillConstraint?.deactivate()
        }
        if abs(maximumNameWidth - width) > 0.5 {
            maximumNameWidth = width
        }
        else if compactChanged {
            reportSizeIfChanged()
        }
    }

    /// The dossier opened or closed: VoiceOver's hint says what a tap does now.
    func setExpanded(_ expanded: Bool) {
        guard expanded != isExpanded else {
            return
        }
        isExpanded = expanded
        updateAccessibility()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            nameLabel.font = ChatPrivateTitleView.nameFont()
            presenceLabel.font = ChatPrivateTitleView.presenceFont()
            applyPresenceStyle()
            reportSizeIfChanged()
        }
    }

    /// The heading role, grown with the text size only as far as the 44 point bar has room for it over the presence
    /// line: 18 points and a line of 13 take 41 of the 44 (task 19A).
    private static func nameFont() -> UIFont {
        let font = KQFont.font(.heading)
        return font.pointSize > 18 ? font.withSize(18) : font
    }

    /// The words of the line under the name in their colours: presenceLivePart alone in the live colour where it is
    /// given, else the whole line in it while presenceIsLive.
    private func applyPresenceStyle() {
        let live = presenceLivePart.flatMap { part -> NSRange? in
            let range = (presence as NSString).range(of: part, options: .backwards)
            return part.isEmpty || range.location == NSNotFound ? nil : range
        }
        guard let range = live else {
            presenceLabel.attributedText = nil
            presenceLabel.text = presence
            let liveColour = KQColor.bar(.barLive, or: KQColor.live)
            let lineColour = KQColor.bar(.barInk2, or: KQColor.ink2)
            presenceLabel.textColor = presenceIsLive && presenceLivePart == nil ? liveColour : lineColour
            presenceLabel.lineBreakMode = .byTruncatingTail
            presenceLabel.adjustsFontSizeToFitWidth = false
            return
        }
        // KHANDAQ (redesign v2, C06): the live part ends the line ("9 members, 4 online"); where the line has no room on the
        // bar, the words before it give way ("9 memb..., 4 online") and who is online stays whole (AirPresenceFit).
        let font = presenceLabel.font ?? ChatPrivateTitleView.presenceFont()
        let shown = AirPresenceFit.fitted(presence, livePart: (presence as NSString).substring(with: range), font: font,
                                          width: maximumNameWidth)
        presenceLabel.lineBreakMode = .byTruncatingTail
        // The live part alone wider than the room (the narrowest phone) shrinks a little rather than be cut; any other
        // line keeps its size, as without a live part.
        presenceLabel.adjustsFontSizeToFitWidth = shown.text != presence && shown.live.location == 0
        presenceLabel.minimumScaleFactor = AirPresenceFit.smallest
        let text = NSMutableAttributedString(string: shown.text, attributes: [
            .font: font,
            .foregroundColor: KQColor.bar(.barInk2, or: KQColor.ink2),
        ])
        text.addAttribute(.foregroundColor, value: KQColor.bar(.barLive, or: KQColor.live), range: shown.live)
        presenceLabel.attributedText = text
    }

    /// The caption role, at most 13 points (nameFont).
    private static func presenceFont() -> UIFont {
        let font = KQFont.font(.caption)
        return font.pointSize > 13 ? font.withSize(13) : font
    }

    /// KHANDAQ (task 31): the timer of the chat: the small timer shows while it is on, and a screen reader says it.
    func setAutoDelete(period: Int64) {
        guard period != autoDeletePeriod else {
            return
        }
        autoDeletePeriod = period
        autoDeleteMark.isHidden = period <= 0
        updateAccessibility()
    }

    private func updateAccessibility() {
        defer {
            nameElement.follow()
        }
        accessibilityLabel = name
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 9 rule 3): "Auto-delete: 1 week" after the presence.
        let spoken = autoDeletePeriod > 0 ? AutoDeleteWords.spoken(autoDeletePeriod) : ""
        let value = [presence, spoken].filter { !$0.isEmpty }.joined(separator: SpokenJoin.current.parts)
        accessibilityValue = value.isEmpty ? nil : value
        nameTraits = opensDossier ? UIAccessibilityTraitButton : UIAccessibilityTraitHeader
        // While the way back stands the title is only the container of "Back" and the name (TitleNameElement), which has
        // the name's traits and identifier: one button "air.chat.title" for the UI walks, not two.
        accessibilityTraits = showsBack ? UIAccessibilityTraitNone : nameTraits
        accessibilityIdentifier = showsBack ? ChatPrivateTitleView.containerIdentifier : ChatPrivateTitleView.identifier
        if opensDossier {
            accessibilityHint = String(localized: isExpanded ? "air_dossier_close_hint" : "air_chat_dossier_hint")
        }
        else {
            accessibilityHint = nil
        }
    }

    private func reportSizeIfChanged() {
        invalidateIntrinsicContentSize()
        setNeedsLayout()
        layoutIfNeeded()

        let newSize = systemLayoutSizeFitting(UILayoutFittingCompressedSize)
        if abs(newSize.width - lastReportedSize.width) > 0.5 || abs(newSize.height - lastReportedSize.height) > 0.5 {
            lastReportedSize = newSize
            onSizeChanged?()
        }
    }
}

extension ChatPrivateTitleView: DrawsStackBack {
    /// The bar (StackBack.keep): show the way back in `navigation`, or none at the root of a stack or while the screen
    /// has no way back.
    func setStackBack(_ navigation: KhandaqNavigationController?) {
        backStack = navigation
        let shows = navigation != nil
        guard shows != showsBack else {
            return
        }
        backButton.isHidden = !shows
        isUserInteractionEnabled = opensDossier || shows
        stackLeading?.update(offset: shows ? ChatPrivateTitleView.backWidth : KQSpace.x4)
        updateAccessibilityElements()
        reportSizeIfChanged()
    }
}

/// The name, the line under it and the opening of the dossier as one element for VoiceOver, beside "Back" in the title
/// (ChatPrivateTitleView): it says what the title says, stands where the name stands and opens what a tap opens, with the
/// title's identifier, which the UI walks tap.
final class TitleNameElement: UIAccessibilityElement {
    private weak var title: ChatPrivateTitleView?

    init(title: ChatPrivateTitleView) {
        self.title = title
        super.init(accessibilityContainer: title)
        follow()
    }

    /// The words, the traits and the place of the title.
    func follow() {
        guard let title = title else {
            return
        }
        accessibilityLabel = title.accessibilityLabel
        accessibilityValue = title.accessibilityValue
        accessibilityHint = title.accessibilityHint
        accessibilityTraits = title.nameTraits
        accessibilityIdentifier = ChatPrivateTitleView.identifier
        let start = title.showsBack ? ChatPrivateTitleView.backWidth : 0
        let width = max(0, title.bounds.width - start)
        let rightToLeft = title.effectiveUserInterfaceLayoutDirection == .rightToLeft
        accessibilityFrameInContainerSpace = CGRect(x: rightToLeft ? 0 : start, y: 0, width: width, height: title.bounds.height)
    }

    override func accessibilityActivate() -> Bool {
        guard let title = title, title.opensDossier else {
            return false
        }
        title.openFromBar()
        return true
    }
}

/// KHANDAQ (redesign v2, C06): the line under a name with its live part kept whole in the room the bar leaves it. The live
/// part ends the line ("9 members, 4 online"); where the whole line has no room, the words before it are cut at their end
/// and keep their separator ("9 memb..., 4 online"); only where the live part alone has no room is it cut too (the
/// label's tail). A screen reader still reads the whole line (ChatPrivateTitleView.accessibilityValue).
enum AirPresenceFit {
    static let ellipsis = "\u{2026}"
    /// The smallest the live part alone shrinks to where even it has no room (Russian on a phone of 320).
    static let smallest: CGFloat = 0.85

    /// The words shown and the range of the live part in them.
    static func fitted(_ line: String, livePart: String, font: UIFont, width: CGFloat) -> (text: String, live: NSRange) {
        let whole = (line as NSString).range(of: livePart, options: .backwards)
        // Only a live part that ends the line is kept so; any other line is cut at its end as before.
        guard whole.location != NSNotFound, !livePart.isEmpty, NSMaxRange(whole) == (line as NSString).length else {
            return (line, whole)
        }
        func measure(_ text: String) -> CGFloat {
            return ceil((text as NSString).size(withAttributes: [NSAttributedStringKey.font: font]).width)
        }
        if measure(line) <= width {
            return (line, whole)
        }
        let head = (line as NSString).substring(to: whole.location)
        // The separator between the words before and the live part (", ", "، ") stays with the live part.
        let words = head.reversed().drop { $0.isWhitespace || listSeparators.contains($0) }
        let core = Array(String(words.reversed()))
        let separator = String(head.dropFirst(core.count))
        var kept = core.count - 1
        while kept > 0 {
            let start = String(core[0..<kept]).trimmingCharacters(in: .whitespaces)
            let text = start + ellipsis + separator + livePart
            if measure(text) <= width {
                return (text, NSRange(location: (text as NSString).length - (livePart as NSString).length,
                                      length: (livePart as NSString).length))
            }
            kept -= 1
        }
        // No room for even the first letter before it: the live part alone.
        return (livePart, NSRange(location: 0, length: (livePart as NSString).length))
    }

    /// The comma of a list in the app's languages: Latin, Arabic, Ethiopic, Chinese and Japanese (AirGroupReach too).
    static let listSeparators: Set<Character> = [",", "\u{060C}", "\u{1363}", "\u{3001}", "\u{FF0C}"]
}

/// KHANDAQ (TF 143033): whether a navigation bar has room for the title next to the back button and the buttons. A
/// classic bar gives each button a slot of 44 points with 8 between, and the title's room is reckoned from the width of
/// the screen. The bar of iOS 26 sets the buttons in capsules of glass of its own measure, and what it had no room for
/// went into its "⋯" menu while a long name kept its width: on a phone of 375 points the call and the video call of a
/// person, the live audio and video of a group. So the room is seen on the bar itself once it has laid its items out
/// (UIBarButtonItem.frame(in:), iOS 17; on iOS 15 and 16 a bar is classic and the reckoning holds).
enum AirTitleRoom {
    /// The shortest the name is cut to: its first letter and "...".
    static let shortestName: CGFloat = KQSize.tileDesk
    /// KHANDAQ (redesign v2, C06): the gap a bar keeps between a title that reaches its buttons and the first of them: a
    /// title grown to the button itself was squeezed back by 12 on iOS 26 (measured 18.12 on 402 points), its line cut at
    /// the end; on 320 points it was not. A classic bar keeps less, and the title only stands a few points short of it.
    static let barGap: CGFloat = KQSpace.x12

    /// The bar shows `title` and has buttons to measure.
    static func canMeasure(_ title: UIView, trailing: [UIBarButtonItem], bar: UINavigationBar) -> Bool {
        guard #available(iOS 17.0, *) else {
            return false
        }
        return !trailing.isEmpty && bar.window != nil && title.window != nil && title.isDescendant(of: bar) && bar.bounds.width > 0
    }

    /// KHANDAQ (redesign v2, C06): how far `title` may grow toward the nearest of `trailing` on `bar`, in points: from the
    /// title's end to where the first button starts. Nil while a button is not on the bar (the "⋯" menu) or the title
    /// already reaches past one; fits says the last word once the title has grown.
    static func spare(_ title: UIView, trailing: [UIBarButtonItem], navigationItem: UINavigationItem, bar: UINavigationBar) -> CGFloat? {
        guard #available(iOS 17.0, *), navigationItem.overflowPresentationSource == nil else {
            return nil
        }
        let width = bar.bounds.width
        let rightToLeft = bar.effectiveUserInterfaceLayoutDirection == .rightToLeft
        func leading(_ frame: CGRect) -> CGFloat {
            return rightToLeft ? width - frame.maxX : frame.minX
        }
        let titleFrame = title.convert(title.bounds, to: bar)
        let titleEnd = rightToLeft ? width - titleFrame.minX : titleFrame.maxX
        var nearest = CGFloat.greatestFiniteMagnitude
        for item in trailing {
            guard let frame = item.frame(in: bar), !frame.isNull, !frame.isInfinite, frame.width > 0, frame.height > 0,
                  frame.intersects(bar.bounds), leading(frame) >= titleEnd else {
                return nil
            }
            nearest = min(nearest, leading(frame))
        }
        return nearest == .greatestFiniteMagnitude ? nil : nearest - titleEnd
    }

    /// Every one of `trailing` stands on `bar` past `title`, none under it, and the bar has no "⋯" menu. A button in
    /// the menu has an empty frame, or a frame of the menu's own that stands before the title.
    static func fits(_ title: UIView, trailing: [UIBarButtonItem], navigationItem: UINavigationItem, bar: UINavigationBar) -> Bool {
        guard #available(iOS 17.0, *) else {
            return true
        }
        if navigationItem.overflowPresentationSource != nil {
            return false
        }
        let width = bar.bounds.width
        let rightToLeft = bar.effectiveUserInterfaceLayoutDirection == .rightToLeft
        func leading(_ frame: CGRect) -> CGFloat {
            return rightToLeft ? width - frame.maxX : frame.minX
        }
        let titleFrame = title.convert(title.bounds, to: bar)
        let titleStart = leading(titleFrame)
        let titleEnd = rightToLeft ? width - titleFrame.minX : titleFrame.maxX
        for item in trailing {
            guard let frame = item.frame(in: bar), !frame.isNull, !frame.isInfinite, frame.width > 0, frame.height > 0,
                  frame.intersects(bar.bounds), leading(frame) > titleStart, leading(frame) >= titleEnd else {
                return false
            }
        }
        return true
    }
}
