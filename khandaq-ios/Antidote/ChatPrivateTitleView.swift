// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// The header of the conversation with one person, next to the back button: the person's tile, the
/// name on one line and a chevron that turns over while the dossier is open. The whole view is one
/// button that opens and closes the dossier; the presence line lives in the band under the bar.
final class ChatPrivateTitleView: UIControl {
    /// A navigation bar measures a custom bar item once; the controller re-installs the item when the
    /// size of this view changes.
    var onSizeChanged: (() -> Void)?

    /// False for "For yourself" and for a removed contact: nothing to unfold, so no chevron and no
    /// button.
    var opensDossier = true {
        didSet {
            chevron.isHidden = !opensDossier || isCompact
            isUserInteractionEnabled = opensDossier
            updateAccessibility()
            updateMenuRepresentation()
            reportSizeIfChanged()
        }
    }

    /// What the band under the header says, read with the name.
    var spokenPresence = "" {
        didSet {
            updateAccessibility()
        }
    }

    /// The widest the name may run before it is cut short, so the buttons on the right keep their room.
    var maximumNameWidth: CGFloat = 160 {
        didSet {
            guard abs(maximumNameWidth - oldValue) > 0.5 else {
                return
            }
            nameWidthConstraint?.update(offset: maximumNameWidth)
            reportSizeIfChanged()
        }
    }

    private(set) var isExpanded = false
    private(set) var name = ""

    private let tile = AirTileView(side: KQSize.tileDesk)
    private let nameLabel = UILabel()
    private let chevron = UIImageView(image: AirIcon.image("chevron-down"))
    private var nameWidthConstraint: Constraint?
    private var lastReportedSize: CGSize = .zero
    /// The bar item that shows this view (makeBarItem), whose menu representation follows the name and the tile.
    private weak var barItem: UIBarButtonItem?
    private var tileStyle: AirTileView.Style = .person(initials: "", tone: 0)
    private var tilePhoto: UIImage?
    /// The picture of the menu representation, made again when the tile changes.
    private var menuImage: UIImage?
    /// The widest the name may run on the bar it was last fitted to (fitName), and for what.
    private var fitted: (key: FitKey, width: CGFloat, compact: Bool)?
    /// The tile alone, without the name and the chevron, where the bar has no room for a letter of the name.
    private(set) var isCompact = false

    private struct FitKey: Equatable {
        let barWidth: CGFloat
        let buttons: Int
        let textSize: UIContentSizeCategory
        let name: String
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        layer.cornerRadius = KQRadius.control
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityIdentifier = "air.chat.title"

        nameLabel.font = ChatPrivateTitleView.nameFont()
        nameLabel.textColor = KQColor.ink
        nameLabel.numberOfLines = 1
        nameLabel.lineBreakMode = .byTruncatingTail
        nameLabel.textAlignment = .natural

        chevron.tintColor = KQColor.ink3
        chevron.contentMode = .scaleAspectFit

        let stack = UIStackView(arrangedSubviews: [tile, nameLabel, chevron])
        stack.axis = .horizontal
        stack.alignment = .center
        stack.spacing = KQSpace.x8
        stack.setCustomSpacing(KQSpace.x4, after: nameLabel)
        stack.isUserInteractionEnabled = false
        addSubview(stack)

        stack.snp.makeConstraints {
            $0.top.bottom.equalToSuperview()
            $0.leading.equalToSuperview().offset(KQSpace.x4)
            $0.trailing.equalToSuperview().offset(-KQSpace.x4)
        }
        tile.snp.makeConstraints {
            $0.size.equalTo(KQSize.tileDesk)
        }
        chevron.snp.makeConstraints {
            $0.size.equalTo(KQSize.iconSmall)
        }
        nameLabel.snp.makeConstraints {
            nameWidthConstraint = $0.width.lessThanOrEqualTo(maximumNameWidth).constraint
        }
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
            backgroundColor = isHighlighted ? KQColor.selected : .clear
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
                         textSize: traitCollection.preferredContentSizeCategory, name: name)
        if let fitted = fitted, fitted.key == key {
            setNameRoom(fitted.width, compact: fitted.compact)
            return
        }
        let widest = max(AirTitleRoom.shortestName, floor(estimate))
        setNameRoom(widest, compact: false)
        guard let bar = bar, AirTitleRoom.canMeasure(self, trailing: trailing, bar: bar) else {
            fitted = nil
            return
        }
        func fits() -> Bool {
            bar.layoutIfNeeded()
            return AirTitleRoom.fits(self, trailing: trailing, navigationItem: navigationItem, bar: bar)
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
            nameLabel.isHidden = compact
            chevron.isHidden = compact || !opensDossier
        }
        if abs(maximumNameWidth - width) > 0.5 {
            maximumNameWidth = width
        }
        else if compactChanged {
            reportSizeIfChanged()
        }
    }

    /// The chevron turns over with the dossier, over the same 440 ms (a fade of 120 ms with Reduce Motion).
    func setExpanded(_ expanded: Bool, animated: Bool) {
        guard expanded != isExpanded else {
            return
        }
        isExpanded = expanded
        let turn = {
            self.chevron.transform = expanded ? CGAffineTransform(rotationAngle: .pi) : .identity
        }
        if animated {
            if UIAccessibilityIsReduceMotionEnabled() {
                UIView.transition(with: chevron, duration: KQMotion.duration(KQMotion.reveal), options: [.transitionCrossDissolve], animations: turn, completion: nil)
            }
            else {
                UIView.animate(withDuration: KQMotion.reveal, delay: 0, options: [.curveEaseOut, .beginFromCurrentState], animations: turn, completion: nil)
            }
        }
        else {
            turn()
        }
        updateAccessibility()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            nameLabel.font = ChatPrivateTitleView.nameFont()
            reportSizeIfChanged()
        }
    }

    /// The heading role, grown with the text size only as far as the 44 point bar has room for.
    private static func nameFont() -> UIFont {
        let font = KQFont.font(.heading)
        return font.pointSize > 22 ? font.withSize(22) : font
    }

    private func updateAccessibility() {
        accessibilityLabel = name
        accessibilityValue = spokenPresence.isEmpty ? nil : spokenPresence
        accessibilityTraits = opensDossier ? UIAccessibilityTraitButton : UIAccessibilityTraitHeader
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

/// KHANDAQ (TF 143033): whether a navigation bar has room for the title next to the back button and the buttons. A
/// classic bar gives each button a slot of 44 points with 8 between, and the title's room is reckoned from the width of
/// the screen. The bar of iOS 26 sets the buttons in capsules of glass of its own measure, and what it had no room for
/// went into its "⋯" menu while a long name kept its width: on a phone of 375 points the call and the video call of a
/// person, the live audio and video of a group. So the room is seen on the bar itself once it has laid its items out
/// (UIBarButtonItem.frame(in:), iOS 17; on iOS 15 and 16 a bar is classic and the reckoning holds).
enum AirTitleRoom {
    /// The shortest the name is cut to: its first letter and "...".
    static let shortestName: CGFloat = KQSize.tileDesk

    /// The bar shows `title` and has buttons to measure.
    static func canMeasure(_ title: UIView, trailing: [UIBarButtonItem], bar: UINavigationBar) -> Bool {
        guard #available(iOS 17.0, *) else {
            return false
        }
        return !trailing.isEmpty && bar.window != nil && title.window != nil && title.isDescendant(of: bar) && bar.bounds.width > 0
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
