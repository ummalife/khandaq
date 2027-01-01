// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

// A text message of a conversation as a bubble (design/DESIGN.md, "Bubbles: the conversation on every client";
// AirBubble.swift has its rules, BubbleView draws it, AirBubbleEntry puts it in its row), and what the bubbles of every
// kind share: the meta, the author's name and the author's tile.

enum AirEntryMetrics {
    /// The 38 point time column of the rows of the In transit tray (AirConversationViews), widened with the
    /// person's text size so "12:22" stays whole. The log has none since 28.11.2026 (AirEntryMeta).
    static func timeColumnWidth(_ category: UIContentSizeCategory = UIApplication.shared.preferredContentSizeCategory) -> CGFloat {
        let traits = UITraitCollection(preferredContentSizeCategory: category)
        let scaled = UIFontMetrics(forTextStyle: .caption1).scaledValue(for: KQSize.timeColumnPhone, compatibleWith: traits)
        return min(max(KQSize.timeColumnPhone, ceil(scaled)), 2 * KQSize.timeColumnPhone)
    }

    /// At the accessibility text sizes a row of the tray puts its time on the line above its text, and the
    /// text runs from the leading margin: beside a 76 point column a word of ten letters no longer fits the
    /// line and broke inside itself.
    static func stacksTime(_ category: UIContentSizeCategory = UIApplication.shared.preferredContentSizeCategory) -> Bool {
        return category.isAccessibilityCategory
    }

    /// Where the text of a row of the tray starts from the leading edge of the row, after its time column.
    static func textStart(_ category: UIContentSizeCategory = UIApplication.shared.preferredContentSizeCategory) -> CGFloat {
        return stacksTime(category) ? KQSpace.x16 : KQSpace.x16 + timeColumnWidth(category) + KQSpace.x10
    }

    /// KHANDAQ (tester 21.11, 8255): the room before the text and the name of an entry that has a column for its
    /// author's tile (AirAuthorTile): the tile and a gap after it. None at the accessibility text sizes, where the
    /// text takes the whole width and the name over the first entry of the run says who wrote it.
    static func authorTileColumn(_ tile: AirAuthorTile?,
                                 category: UIContentSizeCategory = UIApplication.shared.preferredContentSizeCategory) -> CGFloat {
        return tile != nil && !category.isAccessibilityCategory ? KQSize.tileSender + KQSpace.x8 : 0
    }

    /// Puts the author on its label: two lines at most, as a role in a group can make it long; at the
    /// accessibility text sizes as many as its words need, so a long name goes whole to the next line
    /// instead of breaking inside itself.
    static func show(author: String, color: UIColor,
                     category: UIContentSizeCategory = UIApplication.shared.preferredContentSizeCategory,
                     in label: UILabel) {
        label.attributedText = nil
        label.font = KQTypeScale.font(.authorName, traits: UITraitCollection(preferredContentSizeCategory: category))
        label.textColor = color
        label.text = author
        label.numberOfLines = category.isAccessibilityCategory ? 0 : 2
    }
}

/// KHANDAQ (owner, 28.11.2026): the end of an entry, as Telegram ends a message: "edited" when it was, the time, and
/// the mark of our own entries, in the caption type with figures of one width and the inks of what it stands on
/// (AirMarkGround). It stands at the end edge of the text's last line, or on a line of its own under the text
/// (BubbleView.showTrailingMeta), and beside the lowest line of a file or a call. Under a large emoji and over a picture it
/// is on a plate of its own. KHANDAQ (redesign v2, C03): inside a bubble the reactions are its first piece (hold).
final class AirEntryMeta: UIView {
    /// Between two pieces of the meta: the chips, the time with "edited", the mark.
    static let gap = KQSpace.x4

    let timeLabel = UILabel()
    let mark = AirStatusMarkView()
    var ground = AirMarkGround.row {
        didSet {
            guard ground != oldValue else {
                return
            }
            mark.ground = ground
            timeLabel.textColor = AirStatusMarkView.metaInk(on: ground)
            switch ground {
                case .row, .bubble:
                    backgroundColor = nil
                case .service:
                    backgroundColor = KQColor.servicePlate
                case .picture:
                    backgroundColor = KQColor.mediaShade
            }
            invalidateIntrinsicContentSize()
            setNeedsLayout()
        }
    }
    /// KHANDAQ (redesign v2, C03; design/DESIGN.md, "Reactions inside the bubble"): the bubble's reactions while
    /// they stand in the meta (BubbleView.homeReactions), its first piece: the chips, "edited" and the time, our
    /// mark, 4 apart from the start edge, mirrored in a right-to-left row. Nil while they stand under the bubble.
    private(set) var reactions: AirReactionChipsView?
    /// The widest the meta may be: the room between the paddings of the widest bubble. Chips that leave the rest of the
    /// meta no room on one line wrap in the room left before it, 4 apart.
    var widest = CGFloat.greatestFiniteMagnitude {
        didSet {
            if widest != oldValue, shownReactions != nil {
                invalidateIntrinsicContentSize()
                setNeedsLayout()
            }
        }
    }
    private var fontCategory: UIContentSizeCategory?
    /// "edited" while the time says it, else nil.
    private var editedWord: String?
    /// The sizes of the pieces and of the whole, measured once for what the meta shows.
    private var known: Measure?

    private struct Measure {
        /// The time with "edited".
        var words: CGSize
        /// The chips, in as many lines as they take; zero without them.
        var chips: CGSize
        /// How tall the line of the time is: the lowest line of the meta, which the chips' last line is centred on.
        var line: CGFloat
        var whole: CGSize
    }

    init() {
        super.init(frame: .zero)
        isAccessibilityElement = false
        isUserInteractionEnabled = false
        timeLabel.textColor = AirStatusMarkView.metaInk(on: ground)
        timeLabel.isAccessibilityElement = false
        mark.isHidden = true
        addSubview(timeLabel)
        addSubview(mark)
    }

    required init(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// "edited 9:41", or "9:41". A tabular font has a fixed size: it is made again when the text size changed.
    func show(time: String, edited: Bool) {
        let category = UIApplication.shared.preferredContentSizeCategory
        let word = edited ? String(localized: "message_edited_marker") : nil
        let text = word.map { $0 + " " + time } ?? time
        editedWord = word
        guard category != fontCategory || text != timeLabel.text else {
            return
        }
        if category != fontCategory {
            fontCategory = category
            timeLabel.font = KQFont.tabular(KQTypeScale.font(.messageMeta))
        }
        timeLabel.text = text
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    /// KHANDAQ (inbox #185): whether the meta says "edited" (AirEditedMark).
    var saysEdited: Bool {
        return editedWord != nil
    }

    /// Where "edited" stands, in the coordinates of the meta: at the end its own letters start from, the time after it;
    /// nil while the meta does not say it.
    var editedFrame: CGRect? {
        guard let word = editedWord, let font = timeLabel.font else {
            return nil
        }
        layoutIfNeeded()
        let words = timeLabel.frame
        let drawn = NSAttributedString(string: word, attributes: [.font: font])
        let width = min(ceil(drawn.size().width), words.width)
        let rightToLeft = AirTextDirection.paragraphRunsRightToLeft(
            drawn, interfaceRightToLeft: effectiveUserInterfaceLayoutDirection == .rightToLeft)
        return CGRect(x: rightToLeft ? words.maxX - width : words.minX, y: words.minY, width: width, height: words.height)
    }

    /// Takes `chips` in as the first piece of the meta, or gives up the ones it holds (nil); the bubble puts them back
    /// under itself. The meta takes the touches of its chips and no other.
    func hold(_ chips: AirReactionChipsView?) {
        guard chips !== reactions else {
            return
        }
        if let held = reactions, held.superview === self {
            held.removeFromSuperview()
        }
        reactions = chips
        if let chips = chips {
            chips.transform = .identity
            // The chips run the way the meta does, which runs the way its row does.
            if semanticContentAttribute != .unspecified {
                chips.semanticContentAttribute = semanticContentAttribute
            }
            addSubview(chips)
        }
        isUserInteractionEnabled = chips != nil
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    /// The chips it holds, while they show.
    private var shownReactions: AirReactionChipsView? {
        guard let chips = reactions, !chips.isHidden, !chips.chips.isEmpty else {
            return nil
        }
        return chips
    }

    /// Whether its chips take more than one line: such a meta never shares a line with words (design/DESIGN.md,
    /// "Reactions inside the bubble"), as its lines over the time would climb into them.
    var spansLines: Bool {
        guard let chips = shownReactions else {
            return false
        }
        return measure().chips.height > chips.lineHeight + 0.5
    }

    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            reactions?.semanticContentAttribute = semanticContentAttribute
        }
    }

    /// From the sides and the top and the bottom of the plate to the words: none without one.
    private var padding: CGSize {
        switch ground {
            case .row, .bubble:
                return .zero
            case .service:
                return CGSize(width: AirServicePlate.paddingX, height: AirServicePlate.paddingY)
            case .picture:
                return AirEntryMeta.mediaPadding
        }
    }

    /// From the sides and the top and the bottom of a plate over a picture to its words.
    static let mediaPadding = CGSize(width: KQSpace.x6, height: KQSpace.x2)

    private func measure() -> Measure {
        if let known = known {
            return known
        }
        let text = timeLabel.intrinsicContentSize
        let words = CGSize(width: ceil(text.width), height: ceil(text.height))
        var rest = words
        if !mark.isHidden {
            rest.width += AirEntryMeta.gap + KQSize.mark
            rest.height = max(rest.height, KQSize.mark)
        }
        var made = Measure(words: words, chips: .zero, line: rest.height, whole: rest)
        if let chips = shownReactions {
            // On one line before the rest where the widest bubble has the room, else wrapped in the room it leaves; a
            // meta whose time alone fills the bubble lets them take its width.
            let unbounded = CGSize(width: CGFloat.greatestFiniteMagnitude, height: CGFloat.greatestFiniteMagnitude)
            let oneLine = chips.sizeThatFits(unbounded)
            let room = widest - rest.width - AirEntryMeta.gap
            made.chips = oneLine.width <= room + 0.01 ? oneLine
                : chips.sizeThatFits(CGSize(width: room > 0 ? room : widest, height: CGFloat.greatestFiniteMagnitude))
            let chipLine = chips.lineHeight
            made.line = max(rest.height, chipLine)
            made.whole = CGSize(width: made.chips.width + AirEntryMeta.gap + rest.width,
                                height: made.chips.height - chipLine + made.line)
        }
        made.whole.width += 2 * padding.width
        made.whole.height += 2 * padding.height
        known = made
        return made
    }

    override func invalidateIntrinsicContentSize() {
        known = nil
        super.invalidateIntrinsicContentSize()
    }

    override var intrinsicContentSize: CGSize {
        return measure().whole
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        return measure().whole
    }

    /// From the top of the meta to the baseline of its words, which stand on the baseline of the text's last line:
    /// the words are centred in the line of the time, which the mark and the chips can make taller than their line, and
    /// which chips wrapped over it push down.
    var firstBaselineOffset: CGFloat {
        let font = timeLabel.font ?? KQTypeScale.font(.messageMeta)
        let made = measure()
        return made.whole.height - padding.height - made.line + (made.line - font.lineHeight) / 2 + font.ascender
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let made = measure()
        let words = made.words
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        let markWidth = mark.isHidden ? 0 : KQSize.mark
        let lineTop = bounds.height - padding.height - made.line
        let chips = shownReactions
        let lead = chips == nil ? 0 : made.chips.width + AirEntryMeta.gap
        let wordsX = rightToLeft ? bounds.width - padding.width - lead - words.width : padding.width + lead
        timeLabel.frame = CGRect(x: wordsX, y: lineTop + (made.line - words.height) / 2,
                                 width: words.width, height: words.height)
        mark.frame = CGRect(x: rightToLeft ? padding.width : bounds.width - padding.width - markWidth,
                            y: lineTop + (made.line - KQSize.mark) / 2,
                            width: KQSize.mark,
                            height: KQSize.mark)
        if let chips = chips {
            // Their last line centred on the line of the time, the lines over it going up.
            let chipLine = chips.lineHeight
            chips.frame = CGRect(x: rightToLeft ? bounds.width - padding.width - made.chips.width : padding.width,
                                 y: lineTop + (made.line - chipLine) / 2 - (made.chips.height - chipLine),
                                 width: made.chips.width,
                                 height: made.chips.height)
        }
        // A plain fill with a radius and nothing to clip: drawn in one pass.
        switch ground {
            case .row, .bubble:
                layer.cornerRadius = 0
            case .service:
                layer.cornerRadius = AirServicePlate.radius(height: bounds.height)
            case .picture:
                layer.cornerRadius = min(KQRadius.round, bounds.height / 2)
        }
    }

    /// The meta takes no touch of its own: a tap on a chip it holds is the chip's, any other is the bubble's under it.
    override func hitTest(_ point: CGPoint, with event: UIEvent?) -> UIView? {
        guard let chips = shownReactions, isUserInteractionEnabled, !isHidden, alpha > 0.01 else {
            return nil
        }
        return chips.hitTest(convert(point, to: chips), with: event)
    }
}

/// KHANDAQ (0.2.58): the author over the first entry of a run. Where the model gives it a tap
/// (ChatMovableDateCellModel.onAuthorTap: the other members of a group), the name is a button: a tap on it,
/// or a double tap with VoiceOver, opens the member. Anywhere else it is a plain label, as before.
///
/// The touch takes the words of the name, a margin to each side, at least a touch target's width, and the
/// room of the entry above the name, so the layout stays as it is. It never reaches down into the message
/// under the name, whose quote, links, mentions and media keep their taps; a long press, the swipe to reply
/// and the scroll of the log win over it as over any tap. While the log selects messages it does nothing,
/// and a tap on it selects the row.
final class AirAuthorLabel: UILabel {
    /// The margin to each side of the words.
    static let touchMargin: CGFloat = KQSpace.x8
    /// The room above the name that takes its touch too: the padding of its bubble, the room of a file's row.
    var touchAbove: CGFloat = AirBubbleMetrics.paddingY

    private let tap = UITapGestureRecognizer()
    private var onTap: ((UIView) -> Void)?
    private var spokenName = ""

    override init(frame: CGRect) {
        super.init(frame: frame)
        tap.addTarget(self, action: #selector(tapped))
        addGestureRecognizer(tap)
        opens(nil, name: "")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Gives the name the tap of the entry it shows, or none; `name` is what VoiceOver says for the button,
    /// the author alone.
    func opens(_ handler: ((UIView) -> Void)?, name: String) {
        onTap = handler
        spokenName = name
        isUserInteractionEnabled = handler != nil
        accessibilityTraits = handler != nil ? UIAccessibilityTraitButton : UIAccessibilityTraitNone
        accessibilityHint = handler != nil ? String(localized: "air_group_member_hint") : nil
    }

    /// Whether the name opens the member now: it has a tap, it shows, and the log is not selecting.
    var opensMember: Bool {
        return onTap != nil && !isHidden && airEnclosingCell?.isEditing != true
    }

    /// Where the words of the name stand, in the label's coordinates: the label runs to the far end of the
    /// row, the name only as far as it is long.
    var nameRect: CGRect {
        let words = sizeThatFits(CGSize(width: bounds.width, height: CGFloat.greatestFiniteMagnitude))
        let width = min(ceil(words.width), bounds.width)
        let x: CGFloat
        switch resolvedAlignment {
            case .right:
                x = bounds.maxX - width
            case .center:
                x = bounds.midX - width / 2
            default:
                x = bounds.minX
        }
        return CGRect(x: x, y: bounds.minY, width: width, height: bounds.height)
    }

    /// Where a finger opens the member, in the label's coordinates.
    var touchRect: CGRect {
        var rect = nameRect.insetBy(dx: -AirAuthorLabel.touchMargin, dy: 0)
        if rect.width < KQSize.targetIos {
            rect = rect.insetBy(dx: -(KQSize.targetIos - rect.width) / 2, dy: 0)
        }
        rect.origin.y -= touchAbove
        rect.size.height += touchAbove
        return rect
    }

    /// Where the words stand: `.natural` puts them at the start of the layout's direction.
    private var resolvedAlignment: NSTextAlignment {
        guard textAlignment == .natural else {
            return textAlignment
        }
        return effectiveUserInterfaceLayoutDirection == .rightToLeft ? .right : .left
    }

    /// Not the member's button now, the name lets every touch through, as a label does. Nor while VoiceOver
    /// runs: it opens the member from the button's own element (accessibilityActivate), and the taps it makes
    /// in the middle of an entry, for the entry, must not land on the name.
    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        return opensMember && !UIAccessibilityIsVoiceOverRunning() && touchRect.contains(point)
    }

    @objc private func tapped() {
        guard opensMember else {
            return
        }
        onTap?(self)
    }

    // MARK: Accessibility

    /// An element of its own only while it opens the member: a plain name is said with its entry.
    override var isAccessibilityElement: Bool {
        get {
            return opensMember
        }
        set {}
    }

    override var accessibilityLabel: String? {
        get {
            return spokenName.isEmpty ? super.accessibilityLabel : spokenName
        }
        set {
            super.accessibilityLabel = newValue
        }
    }

    /// The button is where a finger opens the member, not the whole width of the row.
    override var accessibilityFrame: CGRect {
        get {
            guard let window = window else {
                return super.accessibilityFrame
            }
            return window.convert(convert(touchRect, to: nil), to: window.screen.coordinateSpace)
        }
        set {
            super.accessibilityFrame = newValue
        }
    }

    override func accessibilityActivate() -> Bool {
        guard opensMember, let onTap = onTap else {
            return false
        }
        onTap(self)
        return true
    }
}

private extension UIView {
    /// The row of the log the view is drawn in.
    var airEnclosingCell: UITableViewCell? {
        var view = superview
        while let current = view {
            if let cell = current as? UITableViewCell {
                return cell
            }
            view = current.superview
        }
        return nil
    }
}

/// KHANDAQ (tester 21.11, 8255): the tile of the member who wrote an entry of a group, as Telegram has it: every
/// entry of another member keeps a column for it before its text and its name, and the last entry of a run shows
/// it, level with the bottom of the entry, while the name stays over the first one. It is the member's tile of
/// the band and the dossier (initials in their tone), or the plain tile of an author nobody confirmed.
struct AirAuthorTile {
    let style: AirTileView.Style
    /// KHANDAQ (inbox #81): the photo of a member known as one of your contacts (AirMemberPhotos); nil for the initials.
    var photo: UIImage? = nil
    /// Whether this entry shows the tile: the last entry of its run does, the others keep its column empty.
    let shows: Bool
    /// What a tap on the tile does; nil leaves it a picture.
    let onTap: ((UIView) -> Void)?
}

/// KHANDAQ (tester 21.11, 8255): the author's tile beside a group entry (AirAuthorTile). A tap on the tile, or
/// around it to a touch target's size, does what the model says. Without a tap, while the log selects messages
/// and while VoiceOver runs, it lets every touch through, as the author's name does (AirAuthorLabel). VoiceOver
/// passes it by: every entry says who wrote it, and the name over the first entry of the run is the member's
/// button.
final class AirAuthorTileView: UIView {
    /// KHANDAQ (redesign v2, C06, the kit's `.km-line` tile; Android's tiles since #1822): the corners at 34 % of the side,
    /// as every tile of a face; it had the control's 7.
    private let tile = AirTileView(side: KQSize.tileSender, cornerRadius: KQSize.tileSender * KQRatio.avatarCorner)
    private let tap = UITapGestureRecognizer()
    private var onTap: ((UIView) -> Void)?
    /// What the tile shows while it shows.
    private(set) var style: AirTileView.Style?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = false
        addSubview(tile)
        tile.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        tap.addTarget(self, action: #selector(tapped))
        addGestureRecognizer(tap)
        show(nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Shows the tile of `model`, or hides it: nil, or an entry that keeps the column empty.
    func show(_ model: AirAuthorTile?) {
        guard let model = model, model.shows else {
            style = nil
            onTap = nil
            isHidden = true
            isUserInteractionEnabled = false
            return
        }
        style = model.style
        tile.configure(style: model.style, photo: model.photo)
        onTap = model.onTap
        isHidden = false
        isUserInteractionEnabled = model.onTap != nil
    }

    /// Whether a tap on the tile acts now: it has a tap, it shows, and the log is not selecting.
    var acts: Bool {
        return onTap != nil && !isHidden && airEnclosingCell?.isEditing != true
    }

    /// Where a finger takes the tile, in its own coordinates: the tile and the room around it to a touch target.
    var touchRect: CGRect {
        let dx = max(0, (KQSize.targetIos - bounds.width) / 2)
        let dy = max(0, (KQSize.targetIos - bounds.height) / 2)
        return bounds.insetBy(dx: -dx, dy: -dy)
    }

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        return acts && !UIAccessibilityIsVoiceOverRunning() && touchRect.contains(point)
    }

    @objc private func tapped() {
        guard acts else {
            return
        }
        onTap?(self)
    }
}

final class AirEntryTextCellModel: ChatBaseTextCellModel {
    var isOutgoing = false
    // The time, the author and who wrote it for VoiceOver are ChatMovableDateCellModel's: every entry has them.
    var status: AirEntryStatus = .none
    /// What the mark showed the last time this entry was drawn, so a change cross-fades.
    var previousStatus: AirEntryStatus?
    /// KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): the members a group message names, drawn
    /// bolder, and what a tap on one of them opens (the member's key, and the view tapped).
    var mentions: [GroupMentionHelper.MentionEntry] = []
    var onMentionTap: ((String, UIView) -> Void)?
    /// Who sees a private message of the group feed, over its text behind a lock; nil for any other entry.
    var privateNote: String?
    /// KHANDAQ (owner, 01.12.2026, bubbles): another member's message that names you has a fill of its own.
    var mentionsYou = false
    /// KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a row from a push: a clock beside its
    /// time until its text comes over Tox.
    var fromPush = false

    override var kindSide: AirBubbleSide {
        return isOutgoing ? .own : .other
    }

    var fill: AirBubbleFill {
        return AirBubbleFill.of(side: side, isPrivate: privateNote != nil, mentionsYou: mentionsYou)
    }

    /// What the entry shows of its text: the line of a forwarded message apart, and whether the rest is a large emoji,
    /// which stands without a bubble. A reply, a forwarded message and a private one keep their bubble, which carries the
    /// quote, the line and the note.
    /// KHANDAQ (task 27, docs/DESIGN-emoji.md): the text as drawn, without the emoji the rules hide; a text with nothing
    /// visible left of it is the line "Emoji hidden" (`hiddenNote`).
    var shownParts: (forwarded: String?, text: String, largeEmoji: Bool) {
        guard !hasLocation else {
            return (nil, "", false)
        }
        let parts = MessageReplyHelper.forwardedParts(message)
        if parts.line == nil, privateNote == nil, replyMeta == nil,
           let emoji = AirLargeEmoji.emoji(of: EmojiShown.drawn(message)) {
            return (nil, emoji, true)
        }
        return (parts.line, EmojiShown.line(parts.body), false)
    }

    /// Whether the text is the line "Emoji hidden", drawn in the meta ink.
    var hiddenNote: Bool {
        return !hasLocation && EmojiShown.showsHiddenNote(MessageReplyHelper.forwardedParts(message).body)
    }
}

final class AirEntryTextCell: ChatBaseTextCell {
    /// The bubble with its meta, at the end of the text's last line (BubbleView.showTrailingMeta), its reactions and its
    /// author's tile.
    private lazy var row = AirBubbleEntry(bubble: bubbleView)
    private var entry = AirEntryTextCellModel()
    private var pendingStatus: AirEntryStatus?
    private var spokenLabel = ""
    private var spokenValue = ""
    /// KHANDAQ (0.2.58): the entry for VoiceOver while the author, or "edited", is a button of its own.
    private lazy var entryElement = UIAccessibilityElement(accessibilityContainer: self)

    var meta: AirEntryMeta {
        return row.meta
    }

    /// The status mark of our own entries, in the meta.
    var mark: AirStatusMarkView {
        return row.mark
    }

    var authorTile: AirAuthorTileView {
        return row.authorTile
    }

    override var bubbleEntry: AirBubbleEntry? {
        return row
    }

    override func createViews() {
        revealsTime = false
        super.createViews()

        row.install(in: self)
    }

    override func showMessage(_ model: ChatBaseTextCellModel, theme: Theme) {
        guard let entry = model as? AirEntryTextCellModel else {
            assert(false, "Wrong model \(model) passed to cell \(self)")
            return
        }
        self.entry = entry

        row.show(entry, fill: entry.fill)
        bubbleView.bindPrivateNote(entry.privateNote)

        let parts = entry.shownParts
        bubbleView.showForwarded(parts.forwarded)
        if let latitude = entry.locationLatitude, let longitude = entry.locationLongitude {
            bubbleView.showLocationCoordinates(LocationMessage.coordinatesText(latitude: latitude, longitude: longitude))
            bubbleView.onMentionTap = nil
        }
        else {
            let mentions = entry.hiddenNote ? [] : GroupMentionHelper.mentionRanges(in: parts.text, mentions: entry.mentions)
            // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 2): the words of a message are formatted.
            bubbleView.showText(parts.text, mentions: mentions, searched: entry.searchHighlight, largeEmoji: parts.largeEmoji,
                                hiddenNote: entry.hiddenNote, formatted: true)
            if let open = entry.onMentionTap, !mentions.isEmpty {
                bubbleView.onMentionTap = { [weak self] key in
                    guard let self = self else {
                        return
                    }
                    open(key, self.bubbleView)
                }
            }
            else {
                bubbleView.onMentionTap = nil
            }
        }

        if entry.fromPush {
            // KHANDAQ (task 57): the faint clock of a message on its way, as the text of a row from a push is.
            mark.set(.sending, animated: false)
            mark.isHidden = false
            pendingStatus = nil
        }
        else {
            let shown = entry.previousStatus ?? entry.status
            mark.set(shown, animated: false)
            mark.isHidden = !entry.isOutgoing || entry.status == .none
            pendingStatus = shown != entry.status ? entry.status : nil
            if window != nil {
                applyPendingStatus()
            }
        }
        row.showMeta(time: entry.timeText, edited: entry.edited && !entry.hasLocation)
        setNeedsLayout()
    }

    override func setupWithTheme(_ theme: Theme, model: BaseCellModel) {
        super.setupWithTheme(theme, model: model)

        guard let entry = model as? AirEntryTextCellModel else {
            return
        }

        spokenLabel = AirBubbleEntry.spokenLabel(author: entry.spokenAuthor, time: entry.timeText)
        var value = [String]()
        if let marks = transcriptMarksSpoken {
            value.append(marks)
        }
        if let note = entry.privateNote {
            value.append(note)
        }
        // A reply says whom and what it answers before its own words, as the desktop reads it.
        if let quote = MessageReplyHelper.spokenQuote(entry.replyMeta) {
            value.append(quote)
        }
        // KHANDAQ (owner, 28.11): a place is said as what it is and where: its title and coordinates (LocationMessage.caption).
        if let latitude = entry.locationLatitude, let longitude = entry.locationLongitude {
            value.append(LocationMessage.caption(latitude: latitude, longitude: longitude))
        }
        else {
            value.append(entry.message)
        }
        // KHANDAQ (0.2.61): the reactions, as the entry of a file says them.
        if let reactions = entry.reactionsDisplay {
            value.append(reactions)
        }
        if entry.edited {
            value.append(String(localized: "message_edited_marker"))
        }
        if let spoken = entry.status.spokenText, entry.isOutgoing {
            value.append(spoken)
        }
        spokenValue = value.joined(separator: SpokenJoin.current.parts)
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        pendingStatus = nil
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window != nil {
            applyPendingStatus()
        }
    }

    private func applyPendingStatus() {
        guard let status = pendingStatus else {
            return
        }
        pendingStatus = nil
        mark.set(status, animated: true)
    }

    // MARK: Layout

    override func move(to place: AirBubbleRunPlace) -> Bool {
        return row.move(to: place)
    }

    override func systemLayoutSizeFitting(_ targetSize: CGSize,
                                          withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
                                          verticalFittingPriority: UILayoutPriority) -> CGSize {
        return CGSize(width: targetSize.width, height: row.height(rowWidth: targetSize.width))
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        row.place()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        setNeedsLayout()
    }

    override func menuTargetRect() -> CGRect {
        return bubbleView.frame
    }
}

// Accessibility: one entry; while the author opens the member (AirAuthorLabel) or "edited" the history (AirEditedMark),
// the entry, then their buttons.
extension AirEntryTextCell {
    override var accessibilityLabel: String? {
        get {
            return spokenLabel
        }
        set {}
    }

    override var accessibilityValue: String? {
        get {
            return spokenValue
        }
        set {}
    }

    override var isAccessibilityElement: Bool {
        get {
            return row.spokenButtons.isEmpty
        }
        set {}
    }

    override var accessibilityElements: [Any]? {
        get {
            let buttons = row.spokenButtons
            guard !buttons.isEmpty else {
                return nil
            }
            // Says what the row said as one element; a double tap taps its middle as it did (AirAuthorLabel and
            // AirEditedMark take no touch while VoiceOver runs).
            entryElement.accessibilityLabel = spokenLabel
            entryElement.accessibilityValue = spokenValue
            entryElement.accessibilityHint = accessibilityHint
            entryElement.accessibilityTraits = accessibilityTraits
            entryElement.accessibilityCustomActions = accessibilityCustomActions
            entryElement.accessibilityFrameInContainerSpace = bounds
            return [entryElement] + buttons
        }
        set {}
    }

}
