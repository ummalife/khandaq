// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

protocol ChatMovableDateCellDelegate: class {
    func chatMovableDateCellCopyPressed(_ cell: ChatMovableDateCell)
    func chatMovableDateCellDeletePressed(_ cell: ChatMovableDateCell)
    func chatMovableDateCellMorePressed(_ cell: ChatMovableDateCell)
    func chatMovableDateCellReplyPressed(_ cell: ChatMovableDateCell)
    func chatMovableDateCellForwardPressed(_ cell: ChatMovableDateCell)
    func chatMovableDateCellReactPressed(_ cell: ChatMovableDateCell)
    func chatMovableDateCellEditPressed(_ cell: ChatMovableDateCell)
    func chatMovableDateCellPinPressed(_ cell: ChatMovableDateCell)
    /// KHANDAQ (21.12.2026; design/DESIGN.md, "Reactions inside the bubble"): a tap on the chip of `emoji` of the
    /// entry: ours with that emoji, or none where the chip holds ours, as a pick in the bar of quick reactions.
    func chatMovableDateCellReactionTapped(_ cell: ChatMovableDateCell, emoji: String)
    /// KHANDAQ (inbox #185; design/DESIGN.md, "The history of an edit"): a tap on "edited" of the entry: what the words
    /// it stands under, a text's or a caption's, said before.
    func chatMovableDateCellEditedTapped(_ cell: ChatMovableDateCell)
}

extension ChatMovableDateCellDelegate {
    func chatMovableDateCellForwardPressed(_ cell: ChatMovableDateCell) {}
    // KHANDAQ (#192): default no-op so delegates without reactions keep compiling
    func chatMovableDateCellReactPressed(_ cell: ChatMovableDateCell) {}
    // KHANDAQ (#208): default no-op so delegates without edit keep compiling
    func chatMovableDateCellEditPressed(_ cell: ChatMovableDateCell) {}
    // KHANDAQ (#G5): default no-op so delegates without pin keep compiling
    func chatMovableDateCellPinPressed(_ cell: ChatMovableDateCell) {}
    // A screen without reactions takes no tap on a chip.
    func chatMovableDateCellReactionTapped(_ cell: ChatMovableDateCell, emoji: String) {}
    // A screen whose messages are never edited shows no "edited".
    func chatMovableDateCellEditedTapped(_ cell: ChatMovableDateCell) {}
}

class ChatMovableDateCell: BaseCell {
    private static var __once: () = {
            var items = UIMenuController.shared.menuItems ?? [UIMenuItem]()
            items += [
                // KHANDAQ (#192): "Реакция" opens the Telegram-style horizontal reaction bar.
                UIMenuItem(title: String(localized: "chat_react_action"), action: #selector(reactAction)),
                // KHANDAQ (#208): "Изменить" — own text messages only (gated by canBeEdited).
                UIMenuItem(title: String(localized: "chat_edit_action"), action: #selector(editMessageAction)),
                UIMenuItem(title: String(localized: "chat_reply_action"), action: #selector(replyAction)),
                UIMenuItem(title: String(localized: "chat_forward_action"), action: #selector(forwardAction)),
                // KHANDAQ (#G5): "Закрепить" — pin a message; a banner atop the chat shows it.
                UIMenuItem(title: String(localized: "chat_pin_action"), action: #selector(pinAction)),
                UIMenuItem(title: String(localized: "chat_more_menu_item"), action: #selector(moreAction))
            ]

            UIMenuController.shared.menuItems = items
        }()
    weak var delegate: ChatMovableDateCellDelegate?
    weak var replySwipeDelegate: ChatReplySwipeDelegate?

    var canBeCopied = false
    // KHANDAQ (#192): gates the "Реакция" menu item; text cells set it in setupWithTheme
    var canBeReacted = false
    // KHANDAQ (#208): gates the "Изменить" menu item; set for own outgoing text messages only
    var canBeEdited = false

    /// KHANDAQ (inbox #172; design/DESIGN.md, "Who reacted, in a group"): Who reacted, which a screen reader offers on
    /// an entry of a group with reactions, as a long press on its chips opens it (ChatGroupController.offerWhoReacted):
    /// to a screen reader the entry is one element, and its chips no element of their own. Nil elsewhere.
    var whoReactedAction: UIAccessibilityCustomAction? {
        didSet {
            // In place of the one before, beside any other action of the row; the actions as they are kept, not asked
            // again (accessibilityCustomActions below), as the row is being drawn.
            var actions = (super.accessibilityCustomActions ?? []).filter { $0 !== oldValue }
            if let action = whoReactedAction {
                actions.append(action)
            }
            accessibilityCustomActions = actions.isEmpty ? nil : actions
        }
    }

    /// KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 2.6): the double-tap reaction as an action of the entry, "React
    /// with E" or "Remove reaction E", which a screen reader offers first among the actions of the row, as its double
    /// tap is the activation (QuickReactionTaps.offerAction). Nil where the line takes none or the setting is Off.
    var quickReactionAction: UIAccessibilityCustomAction? {
        didSet {
            // In place of the one before, before any other action of the row; the actions as they are kept, not asked
            // again (accessibilityCustomActions below).
            var actions = (super.accessibilityCustomActions ?? []).filter { $0 !== oldValue }
            if let action = quickReactionAction {
                actions.insert(action, at: 0)
            }
            super.accessibilityCustomActions = actions.isEmpty ? nil : actions
        }
    }

    /// KHANDAQ (MSG-45, task 52): what offers quickReactionAction, the double tap of the log the row stands in.
    weak var quickReactionTaps: QuickReactionTaps?

    /// KHANDAQ (MSG-45, task 52): the message a reaction on the row goes to (an album's item 0), as the row was last drawn
    /// with it: what a touch and the action of a screen reader read, so that neither looks it up in the log. A double
    /// tap and the action find it again by its id, once (QuickReactionTaps.react). Nil for a row drawn with none, and
    /// once the cell is taken for another row.
    var quickReactionTarget: OCTMessageAbstract?

    /// KHANDAQ (MSG-45, task 52; 2.6): asks again for quickReactionAction, so a screen reader finds it as the setting,
    /// Off and Select are now, not as they were when the row was drawn.
    func refreshQuickReactionAction() {
        quickReactionTaps?.refreshAction(on: self)
    }

    override var accessibilityCustomActions: [UIAccessibilityCustomAction]? {
        get {
            refreshQuickReactionAction()
            return super.accessibilityCustomActions
        }
        set {
            super.accessibilityCustomActions = newValue
        }
    }

    /// KHANDAQ (redesign stage 2): false for a transcript entry, which shows its time in its own column,
    /// so the pan that reveals the time and the permanent shift of "time on every message" do nothing.
    /// Set it in createViews of the subclass, before the constraints are installed.
    var revealsTime = true

    /// KHANDAQ (0.2.56): views of the row that take a sideways drag themselves, which the swipe to reply
    /// leaves to them: the wave of a voice note scrubs (ChatGenericFileCell).
    var replySwipeExcludedViews: [UIView] {
        return []
    }

    /// KHANDAQ (0.2.56): the swipe toward the start edge that answers this message.
    fileprivate var replySwipe: ChatReplySwipe!

    /**
        Superview for content that should move while panning table to the left.
     */
    var movableContentView: UIView!

    var movableOffset: CGFloat = 0 {
        didSet {
            guard revealsTime else {
                return
            }
            var offset = movableOffset

            if (UserDefaultsManager().DateonmessageMode == true) {
                offset = 39
            }

            if #available(iOS 9.0, *) {
                if UIView.userInterfaceLayoutDirection(for: self.semanticContentAttribute) == .rightToLeft {
                    offset = -offset
                }
            }

            if offset > 0.0 {
                offset = 0.0
            }

            let minOffset = -dateLabel.frame.size.width - 5.0

            if offset < minOffset {
                offset = minOffset
            }

            movableContentViewLeftConstraint.update(offset: offset)
            layoutIfNeeded()
        }
    }

    fileprivate var movableContentViewLeftConstraint: Constraint!
    fileprivate var dateLabel: UILabel!

    /// The marks over the entry, in the content view and not in movableContentView, which stands under them: they stay
    /// where they are while the row slides aside. Made on first use: few rows have one.
    fileprivate var movableContentViewTopConstraint: Constraint!
    fileprivate var dayPlate: AirServicePlateView?
    fileprivate var unreadPlate: AirServicePlateView?
    /// KHANDAQ (GRP-16 stage 3): the title of the place over the first entry of a run in the feed of a group with topics.
    fileprivate var placePlate: AirServicePlateView?
    private var knownMarks: (logWidth: CGFloat, category: UIContentSizeCategory, marks: AirServiceMarks)?

    fileprivate var isShowingMenu: Bool = false
    /// The selected grounds of the row, which draw nothing (setupWithTheme).
    private let clearSelectedGround = ChatMovableDateCell.clearGround()
    private let clearPickedGround = ChatMovableDateCell.clearGround()
    fileprivate static var setupOnceToken: Int = 0

    override func setupWithTheme(_ theme: Theme, model: BaseCellModel) {
        super.setupWithTheme(theme, model: model)

        guard let movableModel = model as? ChatMovableDateCellModel else {
            assert(false, "Wrong model \(model) passed to cell \(self)")
            return
        }

        _ = ChatMovableDateCell.__once

        // KHANDAQ design (Figma): chat cells are transparent so the pale-green chat background
        // (tableView background) shows through — otherwise the opaque white cell fill covers it and
        // the white incoming bubble becomes invisible. On iOS 14+ the cell uses a background
        // configuration that overrides backgroundColor, so clear that too.
        backgroundColor = .clear
        contentView.backgroundColor = .clear
        if #available(iOS 14.0, *) {
            automaticallyUpdatesBackgroundConfiguration = false
            backgroundConfiguration = UIBackgroundConfiguration.clear()
        }
        // KHANDAQ (redesign v2, C06-group Select): nor a selected ground of the system's. Clear as the configuration
        // is, UIKit gave the rows of a group one of its own (UITableViewCellSelectedBackground, systemGray4 at a
        // touch), and in Select it stood under a message picked in systemGray6, a band across the row (19.12.2026); a
        // picked message is lit on its bubble only. Clear views of ours take its places, after the configuration,
        // which takes them away when it is set, and the cell keeps its clear ground without it.
        selectedBackgroundView = clearSelectedGround
        multipleSelectionBackgroundView = clearPickedGround
        backgroundColor = .clear

        dateLabel.text = movableModel.dateString
        dateLabel.numberOfLines = 0 // --> multiline label
        dateLabel.textColor = theme.colorForType(.ChatListCellMessage)
        dateLabel.isHidden = !revealsTime

        showMarks(movableModel)
    }

    override func createViews() {
        super.createViews()

        movableContentView = UIView()
        movableContentView.backgroundColor = .clear
        contentView.addSubview(movableContentView)

        dateLabel = UILabel()
        // Redesign v2: the kit's day words, use dayMark (the time role at 500; it was the caption at 500).
        dateLabel.font = AirServicePlateView.dayFont
        movableContentView.addSubview(dateLabel)

        // KHANDAQ (0.2.56): swipe toward the start edge to answer, as in Telegram. It replaces the swipe to
        // the right that answered from the other edge, so no drag answers twice.
        replySwipe = ChatReplySwipe(cell: self)

        // Using empty view for multiple selection background.
        multipleSelectionBackgroundView = UIView()
    }

    override func installConstraints() {
        super.installConstraints()

        movableContentView.snp.makeConstraints {
            // Under the marks of the row, which push it down by their room.
            movableContentViewTopConstraint = $0.top.equalTo(contentView).constraint
            if revealsTime && UserDefaultsManager().DateonmessageMode == true {
                movableContentViewLeftConstraint = $0.leading.equalTo(contentView).constraint.update(offset: -39)
            } else {
                movableContentViewLeftConstraint = $0.leading.equalTo(contentView).constraint
            }
            $0.width.equalTo(contentView)
            $0.bottom.equalTo(contentView)
        }

        dateLabel.snp.makeConstraints {
            $0.centerY.equalTo(movableContentView)
            $0.leading.equalTo(movableContentView.snp.trailing)
        }

    }

    // MARK: Marks

    /// The day ("Today", "Yesterday", "12 March") over the first message of it, and the unread mark: centred words on a
    /// plate (AirServicePlateView).
    private func showMarks(_ model: ChatMovableDateCellModel) {
        // KHANDAQ (GRP-16 stage 3, decision 3): over the day and the unread mark, as the words of a day, on one line.
        ChatMovableDateCell.show(model.placeTitle, ink: KQColor.ink2, on: &placePlate, in: contentView)
        placePlate?.keepOnOneLine()
        ChatMovableDateCell.show(model.dateSeparator, ink: KQColor.ink2, on: &dayPlate, in: contentView)
        ChatMovableDateCell.show(model.unreadSeparator ? String(localized: "unread_messages_separator") : nil,
                                 ink: KQColor.ink, on: &unreadPlate, in: contentView)
        knownMarks = nil
        if contentView.bounds.width > 0 {
            makeRoomForMarks(logWidth: contentView.bounds.width)
        }
        setNeedsLayout()
    }

    private static func show(_ text: String?, ink: UIColor, on plate: inout AirServicePlateView?, in content: UIView) {
        guard let text = text, !text.isEmpty else {
            plate?.isHidden = true
            return
        }
        let shown = plate ?? AirServicePlateView.day()
        if plate == nil {
            // KHANDAQ (redesign v2, C03 chat): the kit's plain words over a message, no plate.
            shown.showsPlate = false
            content.addSubview(shown)
            plate = shown
        }
        shown.isHidden = false
        shown.show(text, ink: ink)
    }

    /// Where the marks of the row stand in a log `logWidth` wide; worked out once for what they say.
    private func marks(logWidth: CGFloat) -> AirServiceMarks {
        let category = UIApplication.shared.preferredContentSizeCategory
        if let known = knownMarks, known.logWidth == logWidth, known.category == category {
            return known.marks
        }
        let widest = AirServicePlate.widest(logWidth: logWidth)
        func size(_ plate: AirServicePlateView?) -> CGSize? {
            guard let plate = plate, !plate.isHidden else {
                return nil
            }
            return plate.sizeThatFits(CGSize(width: widest, height: CGFloat.greatestFiniteMagnitude))
        }
        let made = AirServiceMarks(title: size(placePlate), day: size(dayPlate), unread: size(unreadPlate),
                                   logWidth: logWidth)
        knownMarks = (logWidth, category, made)
        return made
    }

    /// The room the marks of the row take over its entry in a log `logWidth` wide.
    func marksHeight(logWidth: CGFloat) -> CGFloat {
        return marks(logWidth: logWidth).height
    }

    private func placeMarks() {
        let width = contentView.bounds.width
        guard width > 0 else {
            return
        }
        makeRoomForMarks(logWidth: width)
        let placed = marks(logWidth: width)
        if let title = placed.title {
            placePlate?.frame = title
        }
        if let day = placed.day {
            dayPlate?.frame = day
        }
        if let unread = placed.unread {
            unreadPlate?.frame = unread
        }
    }

    private func makeRoomForMarks(logWidth: CGFloat) {
        movableContentViewTopConstraint.update(offset: marksHeight(logWidth: logWidth))
    }

    override func systemLayoutSizeFitting(_ targetSize: CGSize,
                                          withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
                                          verticalFittingPriority: UILayoutPriority) -> CGSize {
        // The marks wrap where the row is narrow.
        makeRoomForMarks(logWidth: logWidth(forRow: targetSize.width))
        return super.systemLayoutSizeFitting(targetSize,
                                             withHorizontalFittingPriority: horizontalFittingPriority,
                                             verticalFittingPriority: verticalFittingPriority)
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): the bubble of the row; nil for a row without one.
    var bubble: BubbleView? {
        return nil
    }

    /// KHANDAQ (MSG-45, task 52): the bubble with its meta, chips and tile, where the row has one: where a double tap
    /// finds "edited" (QuickReactionTaps.part). Nil for a row without.
    var bubbleEntry: AirBubbleEntry? {
        return nil
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): the bubble goes to `place` in its run; false when it stands there already, or
    /// the row has no bubble.
    func move(to place: AirBubbleRunPlace) -> Bool {
        return false
    }

    /// What the marks above the entry say, for VoiceOver.
    var transcriptMarksSpoken: String? {
        let parts = [placePlate, dayPlate, unreadPlate]
            .compactMap { $0 }
            .filter { !$0.isHidden }
            .compactMap { $0.label.text }
        return parts.isEmpty ? nil : parts.joined(separator: SpokenJoin.current.parts)
    }

    override func setSelected(_ selected: Bool, animated: Bool) {
        if !isEditing {
            // don't call super in case of editing to avoid background change
            return
        }

        super.setSelected(selected, animated: animated)
        // A chosen bubble is lit; the row has no ground (owner, 01.12.2026, bubbles).
        bubble?.light.showChosen(selected, animated: animated)
    }

    override func setEditing(_ editing: Bool, animated: Bool) {
        let changed = editing != isEditing
        super.setEditing(editing, animated: animated)
        // No message is chosen as Select opens, and none after it.
        if changed {
            bubble?.light.showChosen(false, animated: animated)
        }
    }

    /// A ground that draws nothing: the selected backgrounds of a row of the log (setupWithTheme).
    fileprivate static func clearGround() -> UIView {
        let ground = UIView()
        ground.backgroundColor = .clear
        ground.isUserInteractionEnabled = false
        return ground
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        // A swipe under way belongs to the message the row showed, not to the one it shows next.
        replySwipe.reset()
        // So does its light: of a quote's tap (28.11.2026), of a choice, of an open menu.
        bubble?.light.reset()
        // And the message a reaction on it went to (MSG-45).
        quickReactionTarget = nil
    }

    /// The day and unread marks above the message, which stay where they are while the swipe to reply
    /// moves the row.
    fileprivate var replySwipeStillViews: [UIView] {
        let marks: [UIView?] = [placePlate, dayPlate, unreadPlate]
        return marks.compactMap { $0 }
    }

    override func layoutSubviews() {
        super.layoutSubviews()

        placeMarks()

        // KHANDAQ (#iOS multi-select): the day-separator reserved band pushes the bubble
        // (movableContentView) DOWN inside the cell, but UIKit centers the multi-select checkmark on the
        // whole cell — so the FIRST message of a day rendered its checkmark too high, floating up into the
        // date-pill band, while every other row was fine (tester: «первая отметка высоко находится, а
        // последующие норм»). Re-center the system edit control on movableContentView so it lines up with
        // the bubble. For rows WITHOUT a separator movableContentView.frame == contentView.frame, so the
        // target equals the current (correct) position — a provable no-op, no regression. It also no-ops
        // safely if UIKit ever renames the control (nothing matches → nothing moves).
        guard isEditing, movableContentView != nil else {
            return
        }
        let targetY = movableContentView.frame.midY
        for sub in subviews where NSStringFromClass(type(of: sub)).contains("EditControl") {
            if abs(sub.center.y - targetY) > 0.5 {
                sub.center = CGPoint(x: sub.center.x, y: targetY)
            }
        }
    }
}

// Accessibility
extension ChatMovableDateCell {
    override var isAccessibilityElement: Bool {
        get {
            return true
        }
        set {}
    }

    override var accessibilityValue: String? {
        get {
            return dateLabel.text!
        }
        set {}
    }
}

extension ChatMovableDateCell: ChatEditable {
    // Override in subclass to enable menu
    @objc func shouldShowMenu() -> Bool {
        return false
    }

    // Override in subclass to enable menu
    @objc func menuTargetRect() -> CGRect {
        return CGRect.zero
    }

    @objc func willShowMenu() {
        isShowingMenu = true
        bubble?.light.showMenu(true, animated: true)
    }

    @objc func willHideMenu() {
        isShowingMenu = false
        bubble?.light.showMenu(false, animated: true)
    }
}

// Methods to make UIMenuController work.
extension ChatMovableDateCell {
    func isMenuActionSupportedByCell(_ action: Selector) -> Bool {
        switch action {
            case #selector(copy(_:)):
                return canBeCopied
            case #selector(delete(_:)):
                return true
            case #selector(replyAction):
                return true
            case #selector(reactAction):
                return canBeReacted
            case #selector(editMessageAction):
                return canBeEdited
            case #selector(forwardAction):
                return true
            case #selector(pinAction):
                return true
            case #selector(moreAction):
                return true
            default:
                return false
        }
    }

    override func copy(_ sender: Any?) {
        delegate?.chatMovableDateCellCopyPressed(self)
    }

    override func delete(_ sender: Any?) {
        delegate?.chatMovableDateCellDeletePressed(self)
    }

    @objc func moreAction() {
        delegate?.chatMovableDateCellMorePressed(self)
    }

    @objc func replyAction() {
        delegate?.chatMovableDateCellReplyPressed(self)
    }

    @objc func reactAction() {
        delegate?.chatMovableDateCellReactPressed(self)
    }

    @objc func editMessageAction() {
        delegate?.chatMovableDateCellEditPressed(self)
    }

    @objc func forwardAction() {
        delegate?.chatMovableDateCellForwardPressed(self)
    }

    @objc func pinAction() {
        delegate?.chatMovableDateCellPinPressed(self)
    }
}

/// KHANDAQ (0.2.56, owner decision 3): swipe a message toward the start edge to answer it, as in Telegram
/// and as ReplySwipeCallback does on Android: left, or right in a right-to-left layout; the other way does
/// nothing. The row follows the finger up to ChatReplySwipeGeometry.maxOffset while a reply badge in the
/// colours of the day plate grows in the strip it leaves; past the reply point the finger feels one light
/// tick and a release answers. The row springs back either way; the day and unread marks above the message
/// stay where they are.
///
/// Which sideways drag is which: a drag toward the start edge that starts on a message that can be
/// answered (ChatReplySwipeDelegate.chatCellCanReply) is this swipe; a drag on a view that takes drags
/// itself (replySwipeExcludedViews, the wave of a voice note) stays that view's; any other drag goes on to
/// the table. In the conversation with one person the table has a pan of its own that slides the rows
/// aside to show their time: it begins only on a row that still hides its time, which no message that
/// can be answered does (ChatPrivateController.gestureRecognizerShouldBegin), so the two never meet.
///
/// The row is moved by a transform on each view of its content rather than on the content view, whose
/// frame the cell sets on every layout and whose place the arrival of an entry animates
/// (AirArrivals): Auto Layout keeps a transform it did not set, so the row stays with the finger
/// through a layout pass.
fileprivate final class ChatReplySwipe: NSObject, UIGestureRecognizerDelegate {
    private weak var cell: ChatMovableDateCell?
    private let pan = UIPanGestureRecognizer()
    private let badge = UIView()
    private var feedback: UIImpactFeedbackGenerator?
    private var isRightToLeft = false
    private var isPastTrigger = false
    private var isSpringingBack = false
    /// Where the finger came down on the row, in the cell. The recognizer's own translation is still zero
    /// when it asks whether to begin (it starts counting there), so the drag is measured from here.
    private var touchDown: CGPoint?

    init(cell: ChatMovableDateCell) {
        self.cell = cell
        super.init()

        pan.addTarget(self, action: #selector(panned(_:)))
        pan.delegate = self
        pan.maximumNumberOfTouches = 1
        cell.contentView.addGestureRecognizer(pan)

        let diameter = ChatReplySwipeGeometry.badgeDiameter
        let iconSize = ChatReplySwipeGeometry.iconSize
        badge.bounds = CGRect(x: 0, y: 0, width: diameter, height: diameter)
        badge.layer.cornerRadius = diameter / 2
        // The colours of the day plate, which follow the light and the dark theme by themselves.
        badge.backgroundColor = KQColor.servicePlate
        badge.isUserInteractionEnabled = false
        badge.isAccessibilityElement = false
        badge.alpha = 0
        badge.isHidden = true

        // The reply arrow of the message menu, the glyph Android draws too.
        let icon = UIImageView(image: ChatReactionPopup.sharedGlyph(for: "arrowshape.turn.up.left")
                                      ?? UIImage(systemName: "arrowshape.turn.up.left.fill")?.withRenderingMode(.alwaysTemplate))
        icon.tintColor = KQColor.ink2
        icon.contentMode = .scaleAspectFit
        icon.frame = CGRect(x: (diameter - iconSize) / 2, y: (diameter - iconSize) / 2, width: iconSize, height: iconSize)
        badge.addSubview(icon)
        cell.contentView.addSubview(badge)
    }

    /// Puts the row back at rest at once and ends a swipe under way without answering.
    func reset() {
        if pan.state == .began || pan.state == .changed {
            pan.isEnabled = false
            pan.isEnabled = true
        }
        stopSpringBack()
        feedback = nil
        isPastTrigger = false
        touchDown = nil
        apply(offset: 0)
        badge.isHidden = true
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        guard let cell = cell else {
            return false
        }
        if let view = touch.view, cell.replySwipeExcludedViews.contains(where: { view.isDescendant(of: $0) }) {
            return false
        }
        // The day and unread marks above the message are not the message.
        guard cell.movableContentView.bounds.contains(touch.location(in: cell.movableContentView)) else {
            return false
        }
        if pan.numberOfTouches == 0 {
            touchDown = touch.location(in: cell)
        }
        return true
    }

    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard let cell = cell, !cell.isEditing, let delegate = cell.replySwipeDelegate, let touchDown = touchDown else {
            return false
        }
        let location = pan.location(in: cell)
        let movement = CGPoint(x: location.x - touchDown.x, y: location.y - touchDown.y)
        let isRightToLeft = cell.effectiveUserInterfaceLayoutDirection == .rightToLeft
        guard ChatReplySwipeGeometry.beginsSwipe(translation: movement, isRightToLeft: isRightToLeft) else {
            return false
        }
        return delegate.chatCellCanReply(cell)
    }

    @objc private func panned(_ recognizer: UIPanGestureRecognizer) {
        guard let cell = cell else {
            return
        }

        switch recognizer.state {
            case .began:
                // Caught again while it springs back: it follows the finger from rest at once.
                stopSpringBack()
                isRightToLeft = cell.effectiveUserInterfaceLayoutDirection == .rightToLeft
                isPastTrigger = false
                badge.isHidden = false
                feedback = UIImpactFeedbackGenerator(style: .light)
                feedback?.prepare()
                follow(recognizer, in: cell)
            case .changed:
                follow(recognizer, in: cell)
            case .ended:
                // What the finger felt decides, as on Android; the row must still be one to answer.
                let answers = isPastTrigger && cell.replySwipeDelegate?.chatCellCanReply(cell) == true
                springBack()
                if answers {
                    cell.replySwipeDelegate?.chatCellDidRequestReply(cell)
                }
            default:
                // Cancelled or failed: back to rest without answering.
                springBack()
        }
    }

    private func follow(_ recognizer: UIPanGestureRecognizer, in cell: ChatMovableDateCell) {
        let offset = ChatReplySwipeGeometry.offset(forTranslation: recognizer.translation(in: cell).x,
                                                    isRightToLeft: isRightToLeft)
        apply(offset: offset)
        let past = ChatReplySwipeGeometry.isPastTrigger(offset)
        if past && !isPastTrigger {
            // One light tick each time the finger goes past the reply point.
            feedback?.impactOccurred()
            feedback?.prepare()
        }
        isPastTrigger = past
    }

    /// The views of the row's content: all of the content view but the marks above the message and the badge.
    private func movingViews(of cell: ChatMovableDateCell) -> [UIView] {
        let still = cell.replySwipeStillViews + [badge]
        return cell.contentView.subviews.filter { view in !still.contains(where: { $0 === view }) }
    }

    private func apply(offset: CGFloat) {
        guard let cell = cell else {
            return
        }

        let moved = offset == 0 ? CGAffineTransform.identity : CGAffineTransform(translationX: offset, y: 0)
        movingViews(of: cell).forEach { $0.transform = moved }

        let progress = ChatReplySwipeGeometry.badgeProgress(forOffset: offset)
        let scale = max(progress, 0.01)
        badge.alpha = progress
        // Mirrored in a right-to-left layout, where the arrow points the other way.
        badge.transform = CGAffineTransform(scaleX: isRightToLeft ? -scale : scale, y: scale)
        // Level with the message, below the marks; the centre is the same whatever the transform.
        badge.center = CGPoint(x: ChatReplySwipeGeometry.badgeCenterX(rowWidth: cell.contentView.bounds.width,
                                                                      offset: offset,
                                                                      isRightToLeft: isRightToLeft),
                               y: cell.movableContentView.center.y)
    }

    private func stopSpringBack() {
        guard isSpringingBack, let cell = cell else {
            return
        }
        isSpringingBack = false
        (movingViews(of: cell) + [badge]).forEach { $0.layer.removeAllAnimations() }
    }

    private func springBack() {
        feedback = nil
        isPastTrigger = false
        isSpringingBack = true
        let back = {
            self.apply(offset: 0)
        }
        let done: (Bool) -> Void = { [weak self] finished in
            guard let self = self, finished, self.isSpringingBack else {
                return
            }
            self.isSpringingBack = false
            self.badge.isHidden = true
        }
        if UIAccessibilityIsReduceMotionEnabled() {
            UIView.animate(withDuration: KQMotion.duration(KQMotion.state), delay: 0,
                           options: [.curveEaseOut, .allowUserInteraction, .beginFromCurrentState],
                           animations: back, completion: done)
        }
        else {
            UIView.animate(withDuration: KQMotion.layout, delay: 0, usingSpringWithDamping: 0.8,
                           initialSpringVelocity: 0, options: [.allowUserInteraction, .beginFromCurrentState],
                           animations: back, completion: done)
        }
    }
}

// KHANDAQ: forward a message to any chat (friend or group). Resolves the full OCTManager via the app
// coordinator so it works from both 1:1 and group controllers (which each hold only a subset of
// submanagers). Wire format unchanged, so forwarded content stays cross-platform.
enum MessageForwarder {
    static var toxManager: OCTManager? {
        guard let appDelegate = UIApplication.shared.delegate as? AppDelegate,
              let running = appDelegate.coordinator?.activeCoordinator as? RunningCoordinator else {
            return nil
        }
        return running.activeSessionCoordinator?.toxManager
    }

    static func displayName(for chat: OCTChat) -> String {
        if chat.isSavedMessages {
            return String(localized: "saved_messages_title")
        }
        if chat.isGroup {
            let name = KhandaqCommunity.displayName(for: chat) ?? NameDisplay.text(chat.groupName) ?? ""
            return name.isEmpty ? "—" : name
        }
        if let friend = chat.friends.lastObject() as? OCTFriend {
            return friend.displayName
        }
        return "?"
    }

    /// KHANDAQ (29.11.2026, P0): whether `chat` is offered for forwarding `messages`. A private message of a group is
    /// never offered its own group, where every member would read it: the chats are listed by their last activity, so
    /// that group came first, one tap away.
    static func offersTarget(_ chat: OCTChat, forwarding messages: [OCTMessageAbstract]) -> Bool {
        return !messages.contains { $0.groupPrivateMessage && $0.chatUniqueIdentifier == chat.uniqueIdentifier }
    }

    /// KHANDAQ (inbox #122): Forward of one message: the picker of several chats (ForwardPicker). `sourceView` was the
    /// anchor of the old action sheet; the picker is a sheet of its own. KHANDAQ (inbox #153): `caption`, the caption
    /// the chat shows under a photo or a video, goes with it.
    static func presentForwardPicker(for message: OCTMessageAbstract, caption: OCTMessageAbstract? = nil,
                                     line: OCTMessageAbstract? = nil,
                                     from controller: UIViewController, sourceView: UIView) {
        present([picked(message, caption: caption, line: line)], from: controller)
    }

    /// One entry of a forward, in the order of the log: a message, or an album, which goes whole
    /// (DESIGN-media-albums.md 5.2), or (inbox #153) a photo or a video with the caption the chat shows under it, which
    /// goes with it (docs/DESIGN-forward-multi.md section 5).
    enum Picked {
        case message(OCTMessageAbstract)
        case album(MediaAlbumLog.Album)
        case picture(OCTMessageAbstract, caption: OCTMessageAbstract)
        /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a file with the line it came with, which
        /// the header of the forward is written from and which never goes apart from it.
        case lined(OCTMessageAbstract, line: OCTMessageAbstract)

        /// The rows it stands for.
        var rows: [OCTMessageAbstract] {
            switch self {
                case .message(let message):
                    return [message]
                case .album(let album):
                    return album.allRows
                case .picture(let message, let caption):
                    return [message, caption]
                case .lined(let message, let line):
                    return [message, line]
            }
        }
    }

    /// KHANDAQ (inbox #153): `message` as a forward takes it: with the caption the chat shows under it (nil for none),
    /// which is never forwarded apart from its picture. KHANDAQ (inbox #171): with `line`, the line it came with (nil for
    /// none), which holds the caption of a forwarded picture.
    static func picked(_ message: OCTMessageAbstract, caption: OCTMessageAbstract?,
                       line: OCTMessageAbstract? = nil) -> Picked {
        if let line = line, !line.isInvalidated, message.messageFile != nil {
            return .lined(message, line: line)
        }
        guard let caption = caption, !caption.isInvalidated, message.messageFile != nil else {
            return .message(message)
        }
        return .picture(message, caption: caption)
    }

    /// KHANDAQ (inbox #122): the picker of several chats for every entry picked, each going as a message of its own.
    @discardableResult
    static func presentForwardPicker(forPicked picked: [Picked], from controller: UIViewController, sourceView: UIView) -> Bool {
        return present(picked, from: controller)
    }

    /// KHANDAQ (02.12.2026, inbox #113): who and where a forwarded row is from, as the header of a forward names them.
    struct ForwardSource: Equatable {
        /// We sent the row: every row of Saved Messages is ours.
        var ours: Bool
        /// The name its author gave themselves, ours for ours; never the alias this device gives them. Ours, and a
        /// member's, as they were kept: ForwardHeaders.ownName cleans every one where a header writes or shows it.
        var authorName: String?
        /// Somebody confirmed the author (AirGroupTranscript.withholdsAuthor).
        var confirmed: Bool
        /// The row is a member's of a group, or ours there.
        var isGroup: Bool
        /// The title of that group, which a forward into Saved Messages names too.
        var groupTitle: String?
        /// The label of the author's key ("Member #A1B2C3", "Contact #A1B2C3"); "" when the key is not known.
        var authorLabel: String
    }

    /// The source of a row of the chat it is in (`chat`, nil when it is gone), as the managers know it.
    private static func forwardSource(of message: OCTMessageAbstract, manager: OCTManager) -> ForwardSource {
        let chat = manager.objects.object(withUniqueIdentifier: message.chatUniqueIdentifier, for: .chat) as? OCTChat
        let withholds = AirGroupTranscript.withholdsAuthor(of: message, in: chat, groups: manager.groups)
        let title = chat.flatMap { $0.isGroup ? KhandaqCommunity.displayName(for: $0) ?? NameDisplay.text($0.groupName) : nil }
        // Our name as the profile keeps it: the only reader of ForwardSource.authorName, ForwardHeaders.goes, cleans it
        // (ownName: sanitize_incoming_name, docs/NAMES.md §5.1 and §7) and writes nobody for a word for nobody or for
        // us, as the writes of tools/forwards ask (ForwardVectorsTests).
        return forwardSource(of: message,
                             ownName: manager.user.userName(), // names: raw (ForwardHeaders.ownName cleans it)
                             inSavedMessages: chat?.isSavedMessages ?? false,
                             isGroup: chat?.isGroup ?? false,
                             groupTitle: title,
                             withholdsAuthor: withholds) {
            manager.objects.object(withUniqueIdentifier: $0, for: .friend) as? OCTFriend
        }
    }

    /// KHANDAQ (02.12.2026, inbox #113): the source of `message`: ours (`ownName` is our name), of a member of a group by
    /// the name the row kept of them and the key it kept, or of a contact by their own name, which `friend` finds by
    /// their unique identifier. `withholdsAuthor`: nobody confirmed the author of a relayed row.
    static func forwardSource(of message: OCTMessageAbstract,
                              ownName: String?,
                              inSavedMessages: Bool,
                              isGroup: Bool,
                              groupTitle: String?,
                              withholdsAuthor: Bool,
                              language: String = NameDisplay.language,
                              friend: (String) -> OCTFriend?) -> ForwardSource {
        var source = ForwardSource(ours: inSavedMessages || message.isOutgoing(),
                                   authorName: nil,
                                   confirmed: !withholdsAuthor,
                                   isGroup: isGroup,
                                   groupTitle: groupTitle.flatMap { $0.isEmpty ? nil : $0 },
                                   authorLabel: "")
        // KHANDAQ (task 25): the label of a key goes into the header, which travels: in the words every client reads
        // (ForwardHeaders.headerLine), those of the device's `language` or English.
        let wireLanguage = AppStrings.wireLanguage(language)
        if source.ours {
            source.authorName = ownName
        }
        else if let senderId = message.senderUniqueIdentifier, let author = friend(senderId) {
            // KHANDAQ (01.12.2026): the header travels, so it has the name they give themselves: the alias you gave them
            // stays on this device (docs/NAMES.md §1).
            source.authorName = NameDisplay.contactCleanName(nickname: nil, name: author.name, publicKey: author.publicKey)
            source.authorLabel = KhandaqNames.fallbackLabel(publicKey: author.publicKey, role: .contact, language: wireLanguage)
        }
        else {
            // A member by the name and the key the row kept of them (#83: a file keeps them on its file).
            source.authorName = AirGroupTranscript.authorName(of: message)
            let key = AirGroupTranscript.authorKey(of: message).uppercased()
            if key.count == 64 {
                source.authorLabel = KhandaqNames.fallbackLabel(publicKey: key, role: .member, language: wireLanguage)
            }
        }
        return source
    }

    /// KHANDAQ (02.12.2026, inbox #113): what a forward of the text of `message` sends, to people or into Saved Messages
    /// (ForwardHeaders.goes): one header line in the words of this device, nil for none, and the words; nil when there is
    /// nothing to forward. KHANDAQ (#39/#32): the words as the bubble shows them, without the markup of a reply or a
    /// mention; every header line in front of them goes, and the header names the author of the row, never whom those
    /// lines name.
    static func forwardedText(_ message: OCTMessageAbstract,
                              source: ForwardSource,
                              toSaved: Bool,
                              language: String = AppLanguage.current) -> (header: String?, words: String)? {
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 4): a whole of a group by any of its parts, with the
        // words of the whole.
        let message = GroupWholeShown.whole(of: message)
        guard let raw = GroupWholeShown.words(of: message), !raw.isEmpty else {
            return nil
        }
        // KHANDAQ (task 27, docs/DESIGN-emoji.md): without the removed emoji; a text with nothing left is not forwarded.
        let text = EmojiRules.typed(GroupWholeShown.plainBody(of: message) ?? raw)
        guard !EmojiRules.isBlank(text), let goes = ForwardHeaders.goes(text: text,
                                             ours: source.ours,
                                             authorName: source.authorName,
                                             confirmed: source.confirmed,
                                             group: source.isGroup ? source.groupTitle : nil,
                                             toSaved: toSaved) else {
            return nil
        }
        return (goes.header.map { ForwardHeaders.headerLine($0, label: source.authorLabel, language: language) }, goes.words)
    }

    /// KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 6): what hears of a photo or a video of a forward that could
    /// not be cleaned, which did not go. KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): with the line it was
    /// to go with (nil for none), which goes with it should it go as a file.
    typealias Unprepared = (_ file: OCTMessageAbstract, _ line: String?) -> Void

    /// KHANDAQ (task 50, docs/DESIGN-forward-multi.md section 6): why a group refused a file of a forward, for the
    /// toast that names its chat: refused for its size, by its name, its size and the limit, in the words the field of
    /// a group refuses one with (AirFileLimits.groupRefusal), as Android names it (OutgoingFileLimit.refusal); for any
    /// other cause, as a file not sent. `name` and `bytes`: the copy's handed over, read before the core takes it.
    static func groupFileRefusal(_ error: Error?, name: String, bytes: Int64?) -> String {
        guard ChatGroupInputViewManager.isRefusedForItsSize(error as NSError?) else {
            return String(localized: "group_file_send_failed")
        }
        return AirFileLimits.tooLargeText(name: name, bytes: bytes, capBytes: AirFileLimits.groupCapBytes)
    }

    /// True when the message went: handed to the core, or kept in Saved Messages (KHANDAQ sounds, 29.11.2026).
    /// KHANDAQ (inbox #122, G4): `failed` hears, with why, of a part the core refused after it was handed over.
    /// KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 6): `unprepared` hears of a photo or a video that could not be
    /// cleaned, which did not go; `asFile`, the person's answer to the question that follows: it goes as it is.
    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): into `topic` of a group (nil: General), its block
    /// opening the text, its topic in the id of the file (docs/DESIGN-group-topics.md 12.2 rule 2 and 12.4).
    @discardableResult
    static func forward(_ message: OCTMessageAbstract, to chat: OCTChat, manager: OCTManager,
                        failed: ((String) -> Void)? = nil, unprepared: Unprepared? = nil,
                        asFile: Bool = false, topic: String? = nil) -> Bool {
        // KHANDAQ (0.2.57, SPEC-community item 6): a file of Khandaq Community that waits for Accept stays
        // where it is, in a selection too.
        if message.messageFile != nil,
           let source = manager.objects.object(withUniqueIdentifier: message.chatUniqueIdentifier, for: .chat) as? OCTChat,
           KhandaqCommunity.fileHold(of: message, in: source) != .none {
            return false
        }

        // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 4): kept in Saved Messages in its turn, a file copied
        // off the main thread.
        if chat.isSavedMessages {
            guard let steps = savedSteps(of: message, to: chat, manager: manager) else {
                return false
            }
            keepInSaved(steps)
            return true
        }

        if let raw = message.messageText?.text, !raw.isEmpty {
            // KHANDAQ (#39): a "Forwarded from" line over the words, Telegram-style; one line, never stacked (inbox #113).
            guard let text = forwardedText(message, source: forwardSource(of: message, manager: manager), toSaved: false),
                  let header = text.header else {
                return false
            }
            // KHANDAQ (task 50, docs/LONG-TEXTS.md section 2): to a person in messages of 4096 characters, the header
            // in the first and not counted.
            let forwarded = header + "\n" + text.words
            if chat.isGroup {
                // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): a text of ours as any other, handed to the group whole,
                // the header lines in the first part and counted in none (GroupWholeSend).
                GroupWholeSend.send(forwarded, headUnits: header.utf16.count + 1, to: chat, with: manager.groups,
                                    topic: topic, refused: { _, _ in
                    failed?(String(localized: "group_error_send_failed"))
                })
            }
            else {
                let parts = AirTextLimit.messages(of: forwarded, headUnits: header.utf16.count + 1)
                manager.chats.sendMessageParts(to: chat, parts: parts, type: .normal, successBlock: nil, failureBlock: nil)
            }
            return true
        }

        guard let prepared = preparedFile(of: message, asFile: asFile, unprepared: { unprepared?($0, nil) }) else {
            return false
        }
        let tempURL = prepared.url
        let circleTag = prepared.circleTag

        if chat.isGroup {
            // KHANDAQ (task 50): weighed before the core takes it, for the words of a refusal for its size.
            let bytes = AirFileLimits.byteCount(atPath: tempURL.path)
            manager.groups.sendFile(atPath: tempURL.path, to: chat, moveToUploads: true, replyHeader: nil,
                                    msgIdHex: ForumTopicWriting.fileId(circleTag, in: topic),
                                    offeredBlock: { _ in }, successBlock: { _ in }, failureBlock: { error in
                failed?(groupFileRefusal(error, name: tempURL.lastPathComponent, bytes: bytes))
            })
        }
        else {
            manager.files.sendFile(atPath: tempURL.path, moveToUploads: true, replyHeader: nil, fileIdHex: circleTag, to: chat) { _ in
                failed?(String(localized: "group_file_send_failed"))
            }
        }
        return true
    }

    /// The copy of the file of `message` a forward sends, and the tag of a circle; nil when its file is not here or, a
    /// photo or a video that could not be cleaned, it may not go (`unprepared` hears of it). `asFile`: it goes as it is.
    static func preparedFile(of message: OCTMessageAbstract, asFile: Bool = false,
                             unprepared: ((OCTMessageAbstract) -> Void)? = nil) -> (url: URL, circleTag: String?)? {
        guard let file = message.messageFile,
              let path = file.filePath(),
              FileManager.default.fileExists(atPath: path) else {
            return nil
        }

        // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 3): a circle forwarded is a new circle: a new tag of the same
        // length and side, under a new circle's name.
        let circleTag = VideoMessage.circleTag(of: message).flatMap { VideoMessage.newTagHex(durationMs: $0.durationMs, side: $0.side) }
        let name = circleTag != nil ? VideoMessage.newFileName() : forwardFileName(for: file, diskPath: path)

        // KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md sections 1 and 7): a photo or a video (a circle too) goes again as
        // media: a clean copy under a name of its own, so that what an older client left in it is not passed on; one that
        // cannot be cleaned does not go. Any other file, and one whose bytes hold no photo or video, goes as it came.
        let mediaIsVideo = asFile ? nil : circleTag != nil ? true
            : OutgoingMedia.forwardedMediaIsVideo(uti: ChatFileMediaLoader.inferredUTI(for: file), fileName: file.fileName)
        var prepared = OutgoingMedia.Prepared.notMedia
        if let isVideo = mediaIsVideo {
            // KHANDAQ (task 18, I8): a file of the open second space is read plain for the send only.
            let source: OutgoingMedia.Source? = SpaceMedia.isSealed(path)
                ? SpaceMedia.data(path).map { OutgoingMedia.Source.bytes($0) } : OutgoingMedia.Source.file(path)
            let keeping = circleTag != nil ? name : nil
            prepared = source.map { OutgoingMedia.cleanCopy(of: $0, isVideo: isVideo, keepingName: keeping) } ?? .refused
        }
        let tempURL: URL
        if case .ready(let clean) = prepared {
            tempURL = clean
        }
        else if prepared != .notMedia {
            unprepared?(message)
            return nil
        }
        else {
            // Copy to a temp path so sendFile(moveToUploads:) doesn't move the source message's file away.
            tempURL = FileManager.default.temporaryDirectory.appendingPathComponent(name)
            try? FileManager.default.removeItem(at: tempURL)
            // KHANDAQ (task 18, I8): a file of the open second space is written plain for the send only, from its bytes
            // in memory; its upload seals it again.
            let copied = SpaceMedia.isSealed(path)
                ? SpaceMedia.data(path).map { (try? $0.write(to: tempURL)) != nil } ?? false
                : (try? FileManager.default.copyItem(atPath: path, toPath: tempURL.path)) != nil
            guard copied else {
                return nil
            }
        }
        return (tempURL, circleTag)
    }

    /// KHANDAQ (inbox #153, docs/DESIGN-forward-multi.md section 5): a photo or a video with the caption the chat shows
    /// under it goes as one message, as the Send of a picture with a caption sends it: the file, then its caption right
    /// after it as a text without a header; to a group once the file's offer went (GroupMediaBatch, inbox #77), to a
    /// person marked as the caption of its file. True when the file went. `then` runs once, on the main queue, when the
    /// caption went or will not (in a group the rest of a forward waits for it, so that nothing comes between a picture
    /// and its caption, as the group sends what comes after a held caption first); at once elsewhere. KHANDAQ (GRP-16,
    /// docs/DESIGN-forward-multi.md section 8): into `topic` of a group (nil: General), in the id of the file and the
    /// block of each part of its caption.
    @discardableResult
    static func forward(_ picture: OCTMessageAbstract, caption: OCTMessageAbstract, to chat: OCTChat, manager: OCTManager,
                        failed: ((String) -> Void)? = nil, unprepared: Unprepared? = nil, topic: String? = nil,
                        then: (() -> Void)? = nil) -> Bool {
        var thenOnce = then
        let done = {
            let next = thenOnce
            thenOnce = nil
            next?()
        }
        guard let words = captionWords(of: caption), !chat.isSavedMessages,
              VideoMessage.circleTag(of: picture) == nil else {
            defer { done() }
            return forward(picture, to: chat, manager: manager, failed: failed, unprepared: unprepared, topic: topic)
        }
        if let source = manager.objects.object(withUniqueIdentifier: picture.chatUniqueIdentifier, for: .chat) as? OCTChat,
           KhandaqCommunity.fileHold(of: picture, in: source) != .none {
            done()
            return false
        }
        guard let prepared = preparedFile(of: picture, unprepared: { unprepared?($0, nil) }) else {
            done()
            return false
        }
        guard chat.isGroup else {
            defer { done() }
            manager.files.sendFile(atPath: prepared.url.path, moveToUploads: true, replyHeader: nil, fileIdHex: nil, to: chat) { _ in
                failed?(String(localized: "group_file_send_failed"))
            }
            manager.chats.sendMessageParts(to: chat, parts: AirTextLimit.messages(of: words), type: .normal,
                                           successBlock: { message, index in
                if index == 0, let message = message {
                    manager.objects.markMessage(asCaption: message)
                }
            }, failureBlock: { _, _ in })
            return true
        }
        let bytes = AirFileLimits.byteCount(atPath: prepared.url.path)
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): the id the core gave the
        // file as it took it: the file the caption goes with.
        var fileId: String?
        let steps = GroupMediaBatch.Steps(stage: { _, _, staged, settled in
            var settledOnce = false
            let settle = {
                DispatchQueue.main.async {
                    guard !settledOnce else {
                        return
                    }
                    settledOnce = true
                    settled()
                }
            }
            let handed = { (row: OCTMessageAbstract?) in
                if let id = fileIdHex(of: row) {
                    fileId = id
                }
                settle()
            }
            var refused = false
            manager.groups.sendFile(atPath: prepared.url.path, to: chat, moveToUploads: true, replyHeader: nil,
                                    msgIdHex: ForumTopicWriting.fileId(nil, in: topic),
                                    offeredBlock: handed,
                                    successBlock: handed,
                                    failureBlock: { error in
                                        refused = true
                                        failed?(groupFileRefusal(error, name: prepared.url.lastPathComponent,
                                                                 bytes: bytes))
                                        settle()
                                    })
            staged(refused ? .stopped : .staged)
            if refused {
                // Refused on the spot: neither the file nor its caption goes, and the rest of the forward may.
                DispatchQueue.main.async(execute: done)
            }
        }, holdCaption: { text in
            manager.groups.addHeldGroupCaption(withParts: groupCaptionParts(text, topic: topic), to: chat)
        }, releaseCaption: { identifiers in
            manager.groups.releaseHeldGroupMessages(withIdentifiers: identifiers, in: chat, wakeAway: false)
            done()
        }, sendCaption: { text in
            if !sendCaptionUnderRule7(text, ofFile: fileId, to: chat, manager: manager, topic: topic, wakeAway: false) {
                sendPlainCaption(text, to: chat, manager: manager, topic: topic)
            }
            done()
        }, playSent: {})
        GroupMediaBatch(count: 1, caption: words, replyHeader: nil, steps: steps).start()
        return true
    }

    // MARK: - The line of a forwarded file (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171)

    /// The line a forward of the file `file` sends with it, in the words of this device: the header a forward of a text
    /// of its row writes (ForwardHeaders.lineGoes), from `lineText`, the text of the line it came with here (nil for
    /// none), then `words`, the caption of a picture or an album (nil for none). Nil for no line: a file of ours goes into
    /// Saved Messages with its caption alone, as before.
    static func forwardedLine(of file: OCTMessageAbstract, lineText kept: String?, words: String?, toSaved: Bool,
                              manager: OCTManager, language: String = AppLanguage.current) -> String? {
        let source = forwardSource(of: file, manager: manager)
        guard let goes = ForwardHeaders.lineGoes(line: kept, words: words ?? "", ours: source.ours,
                                                 authorName: source.authorName, confirmed: source.confirmed,
                                                 group: source.isGroup ? source.groupTitle : nil, toSaved: toSaved) else {
            return nil
        }
        return ForwardHeaders.lineText(goes, label: source.authorLabel, language: language)
    }

    /// The text of the line `line`, without the markup of a reply or a mention; nil for none.
    static func lineText(of line: OCTMessageAbstract?) -> String? {
        return line.flatMap { $0.isInvalidated ? nil : (MessageReplyHelper.plainBody(for: $0) ?? $0.messageText?.text) }
    }

    /// The words of the caption a forward of the picture `file` takes: those of its line, or of the caption under it;
    /// nil for none, and for a file that is no photo or video, a circle too.
    static func pictureWords(of file: OCTMessageAbstract, line: OCTMessageAbstract?, caption: OCTMessageAbstract?) -> String? {
        guard let name = file.messageFile?.fileName, VideoMessage.circleTag(of: file) == nil,
              [.photo, .video].contains(VideoMessage.kindOfName(name)) else {
            return nil
        }
        if let line = line, !line.isInvalidated,
           let words = ForwardHeaders.parseLine(MessageReplyHelper.plainBody(for: line) ?? line.messageText?.text ?? "")?.words {
            let typed = EmojiRules.typed(words)
            return EmojiRules.isBlank(typed) ? nil : typed
        }
        return caption.flatMap { captionWords(of: $0) }
    }

    /// Forwards the file `file` with its line, tied to it by its id: the forward tag of a new forward id, a circle's new
    /// tag that says so, and the line after it, to a person with the tag of the line as its msgV3 id, in a group as the
    /// first text of ours after the file's offer (GroupMediaBatch), into Saved Messages as the note after its copy.
    /// `line`: the line it came with here; `caption`: the caption the chat shows under a picture; nil for none. Without a
    /// line to write (ours into Saved Messages), as before. True when the file went; `then` as `forward(_:caption:)`.
    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): into `topic` of a group (nil: General).
    @discardableResult
    static func forwardWithLine(_ file: OCTMessageAbstract, line: OCTMessageAbstract?, caption: OCTMessageAbstract?,
                                to chat: OCTChat, manager: OCTManager, failed: ((String) -> Void)? = nil,
                                unprepared: Unprepared? = nil, topic: String? = nil,
                                then: (() -> Void)? = nil) -> Bool {
        var thenOnce = then
        let done = {
            let next = thenOnce
            thenOnce = nil
            next?()
        }
        let words = pictureWords(of: file, line: line, caption: caption)
        guard file.messageFile != nil, !chat.isSavedMessages,
              let text = forwardedLine(of: file, lineText: lineText(of: line), words: words, toSaved: false, manager: manager),
              let forwardId = ForwardLine.newForwardId(),
              let lineTag = ForwardLine.tagHex(forwardId: forwardId, index: ForwardLine.lineIndex) else {
            if let caption = caption, line == nil {
                return forward(file, caption: caption, to: chat, manager: manager, failed: failed, unprepared: unprepared,
                               topic: topic, then: then)
            }
            defer { done() }
            return forward(file, to: chat, manager: manager, failed: failed, unprepared: unprepared, topic: topic)
        }
        return forward(file, line: text, forwardId: forwardId, lineTag: lineTag, to: chat, manager: manager,
                       failed: failed, unprepared: unprepared, topic: topic, then: done)
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): the file `file` with the line `text`, under the
    /// forward tag of `forwardId` (a circle under its new tag that says so), and the line after it under `lineTag`:
    /// to a person as the msgV3 text of that tag, in a group as the first text of ours after the file's offer. True
    /// when the file went; `then` runs once, on the main queue, when the line went or will not, as
    /// `forward(_:caption:)`'s. A photo or a video that cannot be cleaned does not go: `unprepared` hears of it with
    /// `text`; `asFile`, the person's answer to the question that follows: it goes as it is, with its line. KHANDAQ
    /// (GRP-16, docs/DESIGN-forward-multi.md section 8): into `topic` of a group (nil: General), in the id of the file,
    /// which keeps its tag, and the block of each part of its line.
    @discardableResult
    static func forward(_ file: OCTMessageAbstract, line text: String, forwardId: [UInt8], lineTag: String,
                        to chat: OCTChat, manager: OCTManager, failed: ((String) -> Void)?,
                        unprepared: Unprepared?, asFile: Bool = false, topic: String? = nil,
                        then done: @escaping () -> Void) -> Bool {
        if let source = manager.objects.object(withUniqueIdentifier: file.chatUniqueIdentifier, for: .chat) as? OCTChat,
           KhandaqCommunity.fileHold(of: file, in: source) != .none {
            done()
            return false
        }
        guard let prepared = preparedFile(of: file, asFile: asFile, unprepared: { unprepared?($0, text) }),
              let tag = prepared.circleTag.map({ ForwardLine.forwardedCircle($0, forwardId: forwardId) })
                ?? ForwardLine.tagHex(forwardId: forwardId, index: ForwardLine.fileIndex) else {
            done()
            return false
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.4 rule 13): into a topic of a group the id carries it.
        let fileTag = chat.isGroup ? (ForumTopicWriting.fileId(tag, in: topic) ?? tag) : tag
        // KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): a line that fits one message goes tied to its file and wakes
        // nobody; the wake of the file says whom it names and its words (fn, fc). KHANDAQ (16.12.2026): a longer one
        // wakes as any text, in a group too, and the wake of its file says nothing of it.
        let wakesAsText = !MediaAlbum.captionFits(text)
        if !wakesAsText, let said = ForwardHeaders.parseLine(text), let named = said.names.first {
            OCTPushPreview.setForwardedName(named.name, words: said.words, forIdHex: fileTag)
        }
        guard chat.isGroup else {
            defer { done() }
            manager.files.sendFile(atPath: prepared.url.path, moveToUploads: true, replyHeader: nil, fileIdHex: fileTag,
                                   to: chat) { _ in
                failed?(String(localized: "group_file_send_failed"))
            }
            if MediaAlbum.captionFits(text) {
                manager.chats.sendAlbumCaption(to: chat, text: text, messageIdHex: lineTag, successBlock: { _ in },
                                               failureBlock: { _ in })
            }
            else {
                // Longer than one message: its parts, the line no longer tied to the file.
                sendPlainCaption(text, to: chat, manager: manager)
            }
            return true
        }
        let bytes = AirFileLimits.byteCount(atPath: prepared.url.path)
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): the id the core gave the
        // file as it took it: the file the line goes with.
        var fileId: String?
        let steps = GroupMediaBatch.Steps(stage: { _, _, staged, settled in
            var settledOnce = false
            let settle = {
                DispatchQueue.main.async {
                    guard !settledOnce else {
                        return
                    }
                    settledOnce = true
                    settled()
                }
            }
            let handed = { (row: OCTMessageAbstract?) in
                if let id = fileIdHex(of: row) {
                    fileId = id
                }
                settle()
            }
            var refused = false
            manager.groups.sendFile(atPath: prepared.url.path, to: chat, moveToUploads: true, replyHeader: nil, msgIdHex: fileTag,
                                    offeredBlock: handed,
                                    successBlock: handed,
                                    failureBlock: { error in
                                        refused = true
                                        failed?(groupFileRefusal(error, name: prepared.url.lastPathComponent,
                                                                 bytes: bytes))
                                        settle()
                                    })
            staged(refused ? .stopped : .staged)
            if refused {
                DispatchQueue.main.async(execute: done)
            }
        }, holdCaption: { words in
            manager.groups.addHeldGroupCaption(withParts: groupCaptionParts(words, topic: topic), to: chat)
        }, releaseCaption: { identifiers in
            manager.groups.releaseHeldGroupMessages(withIdentifiers: identifiers, in: chat, wakeAway: wakesAsText)
            done()
        }, sendCaption: { words in
            if !sendCaptionUnderRule7(words, ofFile: fileId, to: chat, manager: manager, topic: topic,
                                      wakeAway: wakesAsText) {
                sendPlainCaption(words, to: chat, manager: manager, topic: topic)
            }
            done()
        }, playSent: {})
        GroupMediaBatch(count: 1, caption: text, replyHeader: nil, steps: steps).start()
        return true
    }

    /// The steps that keep the file `file` in Saved Messages with its line, the note after its copy, under the forward
    /// tag of a new forward id (a circle's new tag that says so); as savedSteps without a line to write (ours).
    static func savedStepsWithLine(of file: OCTMessageAbstract, line: OCTMessageAbstract?, caption: OCTMessageAbstract?,
                                   to chat: OCTChat, manager: OCTManager) -> [SavedMessagesQueue.Step]? {
        let words = pictureWords(of: file, line: line, caption: caption)
        guard let text = forwardedLine(of: file, lineText: lineText(of: line), words: words, toSaved: true, manager: manager),
              let forwardId = ForwardLine.newForwardId(),
              var steps = savedSteps(of: file, to: chat, manager: manager, forwardId: forwardId) else {
            if let caption = caption, line == nil {
                return savedSteps(of: file, caption: caption, to: chat, manager: manager)
            }
            return savedSteps(of: file, to: chat, manager: manager)
        }
        steps.append(.text {
            if !chat.isInvalidated {
                manager.objects.addSavedNotes(text, to: chat)
            }
        })
        return steps
    }

    /// KHANDAQ (inbox #153): the words of a caption as a forward sends it: as the chat shows them, without the markup of
    /// a reply and the removed emoji (task 27); nil when nothing is left.
    static func captionWords(of caption: OCTMessageAbstract) -> String? {
        guard !caption.isInvalidated, caption.messageText != nil, let body = MessageReplyHelper.plainBody(for: caption) else {
            return nil
        }
        let words = EmojiRules.typed(body)
        return EmojiRules.isBlank(words) ? nil : words
    }

    /// KHANDAQ (inbox #153): the steps that keep a photo or a video and its caption in Saved Messages: its copy, then the
    /// caption as a note right after it; nil when the file cannot be kept.
    static func savedSteps(of picture: OCTMessageAbstract, caption: OCTMessageAbstract, to chat: OCTChat,
                           manager: OCTManager) -> [SavedMessagesQueue.Step]? {
        guard var steps = savedSteps(of: picture, to: chat, manager: manager) else {
            return nil
        }
        if let words = captionWords(of: caption) {
            steps.append(.text {
                if !chat.isInvalidated {
                    manager.objects.addSavedNotes(words, to: chat)
                }
            })
        }
        return steps
    }

    /// The name a forwarded file goes out under: the one it was sent or received with, not the on-disk
    /// one. The file store appends " 2" to keep disk names unique, so a voice note stored as
    /// "voice.file 2.m4a" lost its ".file.m4a" marker and arrived as a plain file. That name came from
    /// a peer, so one that could step out of the temp directory falls back to the disk name.
    static func forwardFileName(for file: OCTMessageFile, diskPath: String) -> String {
        guard let name = file.fileName, !name.isEmpty, name != ".",
              !name.contains("/"), !name.contains("\\"), !name.contains("..") else {
            return (diskPath as NSString).lastPathComponent
        }
        return name
    }

    /// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 4): the steps that keep `message` in Saved Messages, in
    /// the turn of SavedMessagesQueue: its words, or a copy of its file made off the main thread; nil when nothing of
    /// it can be kept. KHANDAQ (02.12.2026, inbox #113): a row of somebody else keeps whose it is, by the header of a
    /// forward, and the group of a member's; one of ours goes without one and stays ours. `idHex`: the id a file is
    /// kept under, an item's of an album kept as one (MediaAlbumActions).
    static func savedSteps(of message: OCTMessageAbstract, to chat: OCTChat, manager: OCTManager,
                           forwardId: [UInt8]? = nil, idHex: String? = nil) -> [SavedMessagesQueue.Step]? {
        if let raw = message.messageText?.text, !raw.isEmpty {
            guard let text = forwardedText(message, source: forwardSource(of: message, manager: manager), toSaved: true) else {
                return nil
            }
            let words = text.header.map { $0 + "\n" + text.words } ?? text.words
            return [.text {
                if !chat.isInvalidated {
                    manager.objects.addSavedNotes(words, to: chat)
                }
            }]
        }
        guard let file = message.messageFile,
              let path = file.filePath(),
              FileManager.default.fileExists(atPath: path) else {
            return nil
        }
        // KHANDAQ (16.12.2026): the name it came with when that is a plain name of a file, as a forward takes it.
        let name = forwardFileName(for: file, diskPath: path)
        let size = file.fileSize
        let uti = file.fileUTI
        // KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 6): a circle forwarded into Saved Messages is a new circle
        // there, a new tag of its length and side, as a forward to anyone else.
        let newCircle = VideoMessage.circleTag(of: message).flatMap { VideoMessage.newTagHex(durationMs: $0.durationMs, side: $0.side) }
        // KHANDAQ (15.12.2026, inbox #171): kept with its line, under the tag of its forward (savedStepsWithLine).
        let circleTag = idHex ?? forwardId.map { id in
            newCircle.map { ForwardLine.forwardedCircle($0, forwardId: id) }
                ?? ForwardLine.tagHex(forwardId: id, index: ForwardLine.fileIndex)
        } ?? newCircle
        return [.file(.path(path, move: false), named: name) { copy in
            guard let copy = copy, !chat.isInvalidated else {
                return
            }
            if let tag = circleTag {
                manager.objects.addSavedFileMessage(withPath: copy, fileName: name, fileSize: size, fileUTI: uti,
                                                    fileIdHex: tag, to: chat)
            }
            else {
                manager.objects.addSavedFileMessage(withPath: copy, fileName: name, fileSize: size, fileUTI: uti, to: chat)
            }
        }]
    }

    /// Keeps `steps` in Saved Messages as one send: "Saving to Saved Messages" while it still copies after 1 s, and how
    /// many of its files failed, over the app's window (KHANDAQ, DESIGN-spaces.md 7.1: never a lock's, which can be the
    /// key window by then).
    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 2): a file without room for its copy is refused at once, with the
    /// room it needs.
    static func keepInSaved(_ steps: [SavedMessagesQueue.Step]) {
        let window = { AppDelegate.shared.window }
        let roomy = SavedMessagesQueue.withRoom(steps)
        if !roomy.refused.isEmpty, let shown = window() {
            _ = AirToast.show(roomy.refused.joined(separator: "\n"), in: shown)
        }
        SavedMessagesQueue.shared.run(roomy.kept, slow: {
            if let shown = window() {
                _ = AirToast.show(String(localized: "air_saved_saving"), in: shown)
            }
        }, done: { count, failed in
            if failed > 0, let shown = window() {
                _ = AirToast.show(SavedMessagesQueue.failedText(failed: failed, of: count), in: shown)
            }
        })
    }
}

extension UITableView {
    /// Select begins or ends in a conversation. Its check mark takes width from every row, or gives it back, and the table
    /// keeps the heights it measured in the width before: the rows are measured again in the width they get now, or a long
    /// text or a voice note would run past its row, or leave a gap under it.
    func airSetEditing(_ editing: Bool, animated: Bool) {
        let changed = editing != isEditing
        setEditing(editing, animated: animated)
        // KHANDAQ (TF 143033): not while the source has another count of rows than the table was told: UIKit throws on an
        // update that leaves them out. The reload that tells the table measures every row in its width then.
        guard changed, holdsTheRowsOfItsSource else {
            return
        }
        let measure = { self.performBatchUpdates(nil) }
        if animated {
            measure()
        }
        else {
            UIView.performWithoutAnimation(measure)
        }
    }
}

extension UITableViewCell {
    /// The width of the log in a row `width` wide: what the table's editing and the safe area leave the content view.
    /// UIKit gives the content view its width as it lays the cell out, so the cell is laid out in `width` first: a content
    /// view still as wide as another width left it (a new cell, a cell of another row, Select begun or ended, the device
    /// turned) gave the row the height of that width, taller or shorter than what it showed. The rows of bubbles and the
    /// system lines of a group are measured so (AirSystemLineCell).
    func logWidth(forRow width: CGFloat) -> CGFloat {
        guard width > 0 else {
            return 0
        }
        if bounds.width != width {
            bounds.size.width = width
        }
        layoutIfNeeded()
        return contentView.bounds.width
    }
}
