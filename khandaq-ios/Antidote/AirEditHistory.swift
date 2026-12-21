// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

// KHANDAQ (inbox #185, 21.12.2026; design/DESIGN.md, "The history of an edit"): a tap on "edited" shows what the words of
// a message said before: the mark in the meta (AirEditedMark), what its sheet says (EditHistory) and the sheet
// (AirEditHistoryController). The words an edit replaced are kept in the row of their message as the edit is stored
// (OCTMessageAbstract.applyEdit(withText:editedAt:)), so they go with it, whichever way it goes.

// MARK: - What the sheet says

/// The history of the words of a message, line by line from the top: the words as they are now, then the versions this
/// device kept, the newest first.
struct EditHistory: Equatable {
    enum Line: Equatable {
        /// The words now, and when the last edit gave the message them.
        case now(words: String, written: Date)
        /// Words an edit replaced, and when they were written.
        case version(words: String, written: Date)
        /// The first words.
        case original(words: String, written: Date)
        /// Versions that stood here went past the bounds (kOCTMostEarlierVersions, kOCTMostEarlierVersionsBytes).
        case gap
        /// The first words were not kept on this device: the edit that replaced them came before this version of the
        /// app, or the message came back from a backup.
        case notKept

        /// The words the line shows; nil for a line that says something itself.
        var words: String? {
            switch self {
                case .now(let words, _), .version(let words, _), .original(let words, _):
                    return words
                case .gap, .notKept:
                    return nil
            }
        }
    }

    /// A version as its message keeps it (OCTMessageAbstract.earlierVersionsJSON).
    struct Version: Equatable {
        /// Its place among all the message had: 1, 2, 3 as they were kept.
        let place: Int
        /// The words as they were stored.
        let text: String
        let written: Date
        /// Whether these are the message's first words.
        let isFirst: Bool
    }

    let lines: [Line]

    /// The history of `message`; nil for one no edit changed, and for one that is gone.
    init?(of message: OCTMessageAbstract) {
        guard !message.isInvalidated, message.edited, let text = message.messageText?.text else {
            return nil
        }
        self.init(now: text, written: Date(timeIntervalSince1970: message.wordsDateInterval()),
                  versions: EditHistory.versions(in: message.earlierVersionsJSON))
    }

    /// The history of a message whose words are `now` since `written`; `versions`, the oldest first.
    init(now: String, written: Date, versions: [Version]) {
        var lines: [Line] = [.now(words: EditHistory.shownWords(now), written: written)]
        var above: Version?
        for version in versions.reversed() {
            if let above = above, version.place < above.place - 1 {
                lines.append(.gap)
            }
            let words = EditHistory.shownWords(version.text)
            lines.append(version.isFirst ? .original(words: words, written: version.written)
                             : .version(words: words, written: version.written))
            above = version
        }
        if above?.isFirst != true {
            lines.append(.notKept)
        }
        self.lines = lines
    }

    /// The versions `json` lists (OCTMessageAbstract.earlierVersionsJSON), the oldest first; none for a value that is no
    /// list of them.
    static func versions(in json: String?) -> [Version] {
        guard let data = json?.data(using: .utf8), !data.isEmpty,
              let stored = (try? JSONSerialization.jsonObject(with: data)) as? [Any] else {
            return []
        }
        return stored.compactMap { item in
            guard let version = item as? [String: Any], let place = version["n"] as? Int,
                  let text = version["t"] as? String else {
                return nil
            }
            return Version(place: place, text: text,
                           written: Date(timeIntervalSince1970: version["at"] as? TimeInterval ?? 0),
                           isFirst: version["o"] as? Bool ?? false)
        }
    }

    /// What the bubble shows of words stored as `text`: no header of a reply, no block of mentions, no line of a
    /// forward; a place, in its older form too, by its coordinates.
    static func shownWords(_ text: String) -> String {
        let words = MessageSearchHighlighter.shownWords(ofText: text)
        guard let place = LocationMessage.parse(words) else {
            return words
        }
        return LocationMessage.coordinatesText(latitude: place.latitude, longitude: place.longitude)
    }
}

// MARK: - The mark

/// "edited" in the meta of an entry (AirEntryMeta) as a button: a tap on it opens the history of the words it stands
/// under (ChatMovableDateCellDelegate.chatMovableDateCellEditedTapped), a text's or a caption's.
///
/// Nothing moves for it: a finger takes the word in a touch target's size around it, within the row (touchRect), and
/// what takes a tap of its own there keeps it: a link or a member the words name, a reaction, a quote, a picture, the
/// author. A long press there is the message's, as anywhere on the entry. While the log selects messages the mark does
/// nothing, and a tap on it selects the row. VoiceOver reaches it as a button of its own (element), and the taps it
/// makes in the middle of an entry, for the entry, never land on it, as with the author's name (AirAuthorLabel).
final class AirEditedMark: NSObject {
    private weak var entry: AirBubbleEntry?
    private weak var cell: ChatMovableDateCell?
    private let tap = UITapGestureRecognizer()
    private lazy var spoken = AirEditedMarkElement(mark: self, container: cell as Any)

    init(entry: AirBubbleEntry) {
        self.entry = entry
        super.init()
        tap.addTarget(self, action: #selector(tapped))
        tap.delegate = self
    }

    /// The entry stands in the content view of `cell`.
    func install(in cell: ChatMovableDateCell) {
        self.cell = cell
        cell.contentView.addGestureRecognizer(tap)
    }

    /// Whether the mark opens the history now: the entry says "edited", a screen takes its tap, and the log is not
    /// selecting.
    var opens: Bool {
        guard let entry = entry, let cell = cell else {
            return false
        }
        return entry.meta.saysEdited && cell.delegate != nil && !cell.isEditing
    }

    /// Where a finger takes the mark, in the content view of its row; nil while the entry does not say "edited".
    var touchRect: CGRect? {
        guard let entry = entry, let cell = cell, let word = entry.meta.editedFrame else {
            return nil
        }
        return AirEditedMark.grown(entry.meta.convert(word, to: cell.contentView), within: cell.contentView.bounds)
    }

    /// `word` grown around its middle to a touch target, then moved into `row`, and cut by it only where the row itself
    /// is smaller.
    static func grown(_ word: CGRect, within row: CGRect) -> CGRect {
        let width = max(word.width, KQSize.targetIos)
        let height = max(word.height, KQSize.targetIos)
        let x = max(row.minX, min(word.midX - width / 2, row.maxX - width))
        let y = max(row.minY, min(word.midY - height / 2, row.maxY - height))
        return CGRect(x: x, y: y, width: width, height: height).intersection(row)
    }

    /// Whether a touch at `point` of the row's content view, which came down on `view`, is the mark's.
    func takes(_ point: CGPoint, on view: UIView?) -> Bool {
        guard opens, !UIAccessibilityIsVoiceOverRunning(), let cell = cell, touchRect?.contains(point) == true else {
            return false
        }
        var piece = view
        while let current = piece, current !== cell.contentView {
            if takesTap(current, at: cell.contentView.convert(point, to: current)) {
                return false
            }
            piece = current.superview
        }
        return true
    }

    /// Whether `piece` of the row takes a tap at `point`, in its own coordinates.
    private func takesTap(_ piece: UIView, at point: CGPoint) -> Bool {
        if let control = piece as? UIControl {
            return control.isEnabled
        }
        if let chips = piece as? AirReactionChipsView {
            return chips.chip(at: point) != nil
        }
        if piece is UITextView, let bubble = entry?.bubble {
            return bubble.wordsTakeTap(at: piece.convert(point, to: bubble))
        }
        return (piece.gestureRecognizers ?? []).contains { $0 is UITapGestureRecognizer && $0.isEnabled }
    }

    @objc private func tapped() {
        open()
    }

    /// Opens the history; says whether it did.
    @discardableResult
    func open() -> Bool {
        guard opens, let cell = cell else {
            return false
        }
        cell.delegate?.chatMovableDateCellEditedTapped(cell)
        return true
    }

    /// The mark for VoiceOver: a button, "edited", with the hint Edit history, where a finger takes it.
    var element: UIAccessibilityElement {
        spoken.accessibilityLabel = String(localized: "message_edited_marker")
        spoken.accessibilityHint = String(localized: "air_edit_history_title")
        if let cell = cell, let rect = touchRect {
            spoken.accessibilityFrameInContainerSpace = cell.convert(rect, from: cell.contentView)
        }
        return spoken
    }
}

extension AirEditedMark: UIGestureRecognizerDelegate {
    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        guard let cell = cell else {
            return false
        }
        return takes(touch.location(in: cell.contentView), on: touch.view)
    }

    /// The text view of the words has taps of its own, whatever stands under them: they wait for this one, which takes a
    /// touch only where no word has a tap.
    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                           shouldBeRequiredToFailBy otherGestureRecognizer: UIGestureRecognizer) -> Bool {
        guard let bubble = entry?.bubble, let other = otherGestureRecognizer.view else {
            return false
        }
        return other.isDescendant(of: bubble)
    }
}

/// On a double tap VoiceOver asks the element, and it opens the history.
private final class AirEditedMarkElement: UIAccessibilityElement {
    private weak var mark: AirEditedMark?

    init(mark: AirEditedMark, container: Any) {
        self.mark = mark
        super.init(accessibilityContainer: container)
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityIdentifier = "air.entry.edited"
    }

    override func accessibilityActivate() -> Bool {
        return mark?.open() ?? false
    }
}

// MARK: - The sheet

/// What the words of a message said before: a sheet from below (the grabber, radius `sheet`, on `raised`) titled Edit
/// history, whose lines (EditHistory) stand straight on it and scroll under the title: each its moment, as the line
/// under the menu of a message writes one, in caption and ink-2, over the words as their bubble drew them, whole. A long
/// press on the words copies them. It closes as any sheet does, and when its message goes.
final class AirEditHistoryController: UIViewController {
    let history: EditHistory
    private let now: Date
    private let titleLabel = AirKit.heading(String(localized: "air_edit_history_title"))
    /// The lines, a row each, laid out only as they show.
    let list = UITableView(frame: .zero, style: .plain)
    /// Opens a link of the app's own (openHere). Replaced in tests.
    var openURL: (URL) -> Void = { UIApplication.shared.open($0) }
    /// The words of the lines as they are drawn, and where the pieces of their rows stand in rows `laidOutWidth` wide.
    private var drawn: [Int: NSAttributedString] = [:]
    private var layouts: [Int: AirEditHistoryCell.Layout] = [:]
    private var laidOutWidth: CGFloat = 0
    /// Says when the message goes.
    private var token: RLMNotificationToken?
    private var messageIsGone = false
    private var hasAppeared = false

    /// The history of `message`; nil for one no edit changed, and for one that is gone.
    convenience init?(message: OCTMessageAbstract) {
        guard let history = EditHistory(of: message) else {
            return nil
        }
        self.init(history: history)
        follow(message)
    }

    init(history: EditHistory, now: Date = Date()) {
        self.history = history
        self.now = now
        super.init(nibName: nil, bundle: nil)

        modalPresentationStyle = .pageSheet
        if let sheet = sheetPresentationController {
            sheet.prefersGrabberVisible = true
            sheet.preferredCornerRadius = KQRadius.sheet
            if #available(iOS 16.0, *) {
                // As tall as its lines, up to the large sheet; a longer list scrolls.
                sheet.detents = [.custom { [weak self] context in
                    return self?.fittingHeight(atMost: context.maximumDetentValue) ?? context.maximumDetentValue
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

    deinit {
        token?.invalidate()
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.raised
        view.accessibilityIdentifier = "air.editHistory"

        list.dataSource = self
        list.delegate = self
        list.register(AirEditHistoryCell.self, forCellReuseIdentifier: AirEditHistoryCell.reuseIdentifier)
        list.backgroundColor = .clear
        list.separatorStyle = .none
        list.allowsSelection = false
        list.alwaysBounceVertical = false
        list.contentInset.bottom = KQSpace.x24
        list.accessibilityIdentifier = "air.editHistory.list"
        // Shorter than the press the text view of the words selects with, as the log's (ChatPrivateController).
        let press = UILongPressGestureRecognizer(target: self, action: #selector(pressed(_:)))
        press.minimumPressDuration = 0.4
        list.addGestureRecognizer(press)

        view.addSubview(titleLabel)
        view.addSubview(list)
        titleLabel.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x24)
            $0.leading.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
        }
        list.snp.makeConstraints {
            $0.top.equalTo(titleLabel.snp.bottom).offset(KQSpace.x8)
            $0.leading.trailing.bottom.equalToSuperview()
        }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        hasAppeared = true
        closeIfGone()
    }

    override func viewWillLayoutSubviews() {
        super.viewWillLayoutSubviews()
        titleLabel.airAlignToStart()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        if laidOutWidth > 0, laidOutWidth != rowWidth {
            list.reloadData()
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        guard isViewLoaded, let before = previousTraitCollection,
              before.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory else {
            return
        }
        drawn = [:]
        layouts = [:]
        list.reloadData()
        if #available(iOS 16.0, *) {
            sheetPresentationController?.invalidateDetents()
        }
    }

    /// The title over the lines, for the tests.
    var shownTitle: String? {
        return titleLabel.text
    }

    // MARK: Lines

    /// What stands over the words of the line at `row`: when they were written; or what the line says itself.
    func said(at row: Int) -> String {
        switch history.lines[row] {
            case .now(_, let written), .version(_, let written):
                return moment(written)
            case .original(_, let written):
                return String(localized: "air_edit_history_original", moment(written))
            case .gap:
                return String(localized: "air_edit_history_gap")
            case .notKept:
                return String(localized: "air_edit_history_not_kept")
        }
    }

    /// "today at 07:00", as the line under the menu of a message writes it.
    private func moment(_ date: Date) -> String {
        return ChatMessageMenuFooter.moment(date, now: now, calendar: Calendar.current, locale: AppLanguage.locale)
    }

    /// The words of the line at `row` as the bubble drew them, without the emoji the rules hide (EmojiShown); nil for a
    /// line without words.
    private func words(at row: Int) -> NSAttributedString? {
        guard let words = history.lines[row].words else {
            return nil
        }
        if let known = drawn[row] {
            return known
        }
        let made = BubbleView.pageWords(EmojiShown.line(words), hiddenNote: EmojiShown.showsHiddenNote(words),
                                        traits: traitCollection, rightToLeftInterface: view.airRunsRightToLeft)
        drawn[row] = made
        return made
    }

    /// How wide the rows are: the list between the sides of the safe area.
    private var rowWidth: CGFloat {
        return list.bounds.width - list.safeAreaInsets.left - list.safeAreaInsets.right
    }

    private func layout(at row: Int, width: CGFloat) -> AirEditHistoryCell.Layout {
        if width != laidOutWidth {
            layouts = [:]
            laidOutWidth = width
        }
        if let known = layouts[row] {
            return known
        }
        let made = AirEditHistoryCell.Layout(said: said(at: row), words: words(at: row), width: width, isFirst: row == 0)
        layouts[row] = made
        return made
    }

    /// The height of the title and the lines with their margins, no more than `most`: the lines past it are not laid out.
    private func fittingHeight(atMost most: CGFloat) -> CGFloat {
        loadViewIfNeeded()
        let sheetWidth = view.bounds.width > 0 ? view.bounds.width : UIScreen.main.bounds.width
        let width = sheetWidth - view.safeAreaInsets.left - view.safeAreaInsets.right
        let title = titleLabel.sizeThatFits(CGSize(width: width - 2 * KQSpace.x16, height: .greatestFiniteMagnitude))
        var height = KQSpace.x24 + ceil(title.height) + KQSpace.x8 + KQSpace.x24
        for row in history.lines.indices where height < most {
            height += layout(at: row, width: width).height
        }
        return min(height, most)
    }

    // MARK: Copying

    @objc private func pressed(_ press: UILongPressGestureRecognizer) {
        let point = press.location(in: list)
        guard press.state == .began, let row = list.indexPathForRow(at: point)?.row,
              let cell = list.cellForRow(at: IndexPath(row: row, section: 0)) as? AirEditHistoryCell,
              !cell.wordsView.isHidden, cell.wordsView.bounds.contains(list.convert(point, to: cell.wordsView)) else {
            return
        }
        copyWords(at: row)
    }

    /// Copies the words of the line at `row` whole, as Copy of the menu of a message does: as they are written, without
    /// the emoji Khandaq hands to nobody (EmojiRules.typed).
    func copyWords(at row: Int) {
        let words = EmojiRules.typed(history.lines[row].words ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !words.isEmpty else {
            return
        }
        ChatMessageCopy.text(words).copyToPasteboard()
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        AirToast.show(String(localized: "air_edit_history_copied"), in: view)
    }

    // MARK: Closing

    /// The sheet closes once `message` is gone: deleted here or by its author, at the end of its auto-delete timer, or
    /// with its chat. On the next turn of the main loop: Realm may say so inside a write of objcTox.
    private func follow(_ message: OCTMessageAbstract) {
        guard message.realm != nil else {
            return
        }
        token = message.addNotificationBlock({ [weak self] deleted, _, _ in
            guard deleted else {
                return
            }
            DispatchQueue.main.async {
                self?.messageIsGone = true
                self?.closeIfGone()
            }
        })
    }

    /// Not while the sheet is still coming up, when it could not go (viewDidAppear asks again); with it goes what stands
    /// over it.
    private func closeIfGone() {
        guard messageIsGone, hasAppeared else {
            return
        }
        presentingViewController?.dismiss(animated: true, completion: nil)
    }
}

extension AirEditHistoryController: UITableViewDataSource, UITableViewDelegate {
    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return history.lines.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: AirEditHistoryCell.reuseIdentifier, for: indexPath)
        if let line = cell as? AirEditHistoryCell {
            line.wordsView.delegate = self
            line.show(said: said(at: indexPath.row), words: words(at: indexPath.row),
                      layout: layout(at: indexPath.row, width: rowWidth)) { [weak self] in
                self?.copyWords(at: indexPath.row)
            }
        }
        return cell
    }

    func tableView(_ tableView: UITableView, heightForRowAt indexPath: IndexPath) -> CGFloat {
        return layout(at: indexPath.row, width: rowWidth).height
    }

    /// The others are laid out as they come on the screen.
    func tableView(_ tableView: UITableView, estimatedHeightForRowAt indexPath: IndexPath) -> CGFloat {
        return layouts[indexPath.row]?.height ?? AirBubbleMetrics.estimatedRowHeight
    }
}

/// The links of the words open as those of a bubble (BubbleView); a long press is a copy, never the menu of a link.
extension AirEditHistoryController: UITextViewDelegate {
    @available(iOS 17.0, *)
    func textView(_ textView: UITextView, menuConfigurationFor textItem: UITextItem,
                  defaultMenu: UIMenu) -> UITextItem.MenuConfiguration? {
        return nil
    }

    @available(iOS 17.0, *)
    func textView(_ textView: UITextView, primaryActionFor textItem: UITextItem, defaultAction: UIAction) -> UIAction? {
        guard case .link(let url) = textItem.content else {
            return nil
        }
        return opensHere(url) ? UIAction { [weak self] _ in self?.openHere(url) } : defaultAction
    }

    func textView(_ textView: UITextView, shouldInteractWith URL: URL, in characterRange: NSRange,
                  interaction: UITextItemInteraction) -> Bool {
        guard interaction == .invokeDefaultAction else {
            return false
        }
        guard opensHere(URL) else {
            return true
        }
        openHere(URL)
        return false
    }

    /// Whether `url` is a link the app itself opens.
    private func opensHere(_ url: URL) -> Bool {
        return [KhandaqLink.appScheme, KhandaqLink.legacyScheme].contains(url.scheme?.lowercased() ?? "")
    }

    /// The sheet goes first, or it would stand over the chat the link opens.
    private func openHere(_ url: URL) {
        presentingViewController?.dismiss(animated: true) { [openURL] in
            openURL(url)
        }
    }
}

/// A line of the history: what it says in caption and ink-2, and under it the words, in a text view that opens their
/// links. VoiceOver reads the two apart, and offers Copy Text on the words.
final class AirEditHistoryCell: UITableViewCell {
    static let reuseIdentifier = "AirEditHistoryCell"

    /// Where the pieces of a row stand, and how tall it is.
    struct Layout: Equatable {
        let said: CGRect
        let words: CGRect
        let height: CGFloat

        /// Of a row `width` wide; the first one has no gap over it.
        init(said: String, words: NSAttributedString?, width: CGFloat, isFirst: Bool) {
            let room = max(0, width - 2 * KQSpace.x16)
            let label = AirEditHistoryCell.saidLabel()
            label.text = said
            let top = isFirst ? 0 : KQSpace.x16
            let saidHeight = ceil(label.sizeThatFits(CGSize(width: room, height: .greatestFiniteMagnitude)).height)
            self.said = CGRect(x: KQSpace.x16, y: top, width: room, height: saidHeight)
            let wordsHeight = words.map { AirBubbleTextMeter.shared.measure($0, width: room).height } ?? 0
            self.words = CGRect(x: KQSpace.x16, y: self.said.maxY + KQSpace.x4, width: room, height: wordsHeight)
            height = words == nil ? self.said.maxY : self.words.maxY
        }
    }

    let saidLabel = AirEditHistoryCell.saidLabel()
    let wordsView: UITextView
    private var layout: Layout?

    private static func saidLabel() -> UILabel {
        return AirKit.label(.caption, color: KQColor.ink2, lines: 0)
    }

    override init(style: UITableViewCellStyle, reuseIdentifier: String?) {
        // TextKit 1, as a bubble's, which AirBubbleTextMeter measures by.
        if #available(iOS 16.0, *) {
            wordsView = UITextView(usingTextLayoutManager: false)
        }
        else {
            wordsView = UITextView()
        }
        super.init(style: style, reuseIdentifier: reuseIdentifier)
        backgroundColor = .clear
        contentView.backgroundColor = .clear
        wordsView.backgroundColor = .clear
        wordsView.isEditable = false
        wordsView.isScrollEnabled = false
        wordsView.dataDetectorTypes = []
        wordsView.textContainerInset = .zero
        wordsView.textContainer.lineFragmentPadding = 0
        wordsView.tintColor = AirTextInks.page.link
        wordsView.linkTextAttributes = [
            NSAttributedStringKey.foregroundColor.rawValue: AirTextInks.page.link,
            NSAttributedStringKey.underlineStyle.rawValue: NSUnderlineStyle.styleSingle.rawValue,
        ]
        wordsView.accessibilityIdentifier = "air.editHistory.words"
        contentView.addSubview(saidLabel)
        contentView.addSubview(wordsView)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// `copy` runs for Copy Text of a screen reader.
    func show(said: String, words: NSAttributedString?, layout: Layout, copy: @escaping () -> Void) {
        self.layout = layout
        saidLabel.text = said
        wordsView.attributedText = words
        wordsView.isHidden = words == nil
        let action = UIAccessibilityCustomAction(name: String(localized: "chat_copy_text_action")) { _ in
            copy()
            return true
        }
        wordsView.accessibilityCustomActions = [action]
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard let layout = layout else {
            return
        }
        saidLabel.frame = layout.said
        wordsView.frame = layout.words
    }
}
