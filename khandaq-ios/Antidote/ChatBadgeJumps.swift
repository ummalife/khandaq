// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// KHANDAQ (task 19 B, docs/DESIGN-chatlist-badges.md §5): a button over the foot of a conversation that goes to the
/// first unread mention of us (`@`) or the first message of ours with a new reaction (the newest emoji), with the count
/// of its kind over its top end corner. The plate of AirJumpButton.
final class ChatBadgeJumpButton: UIControl {
    let kind: ChatBadgeMark.Kind
    private let glyph = UILabel()
    let countBadge = AirCountBadge()

    init(kind: ChatBadgeMark.Kind) {
        self.kind = kind
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityIdentifier = kind == .mention ? "air.chat.badge.mention" : "air.chat.badge.reaction"

        // KHANDAQ (redesign v2, C03): the round plate of the jump button, its count on the action colour.
        layer.cornerRadius = KQSize.targetIos / 2
        layer.borderWidth = KQStroke.hairline
        glyph.font = kind == .mention ? KQFont.font(.body, weight: 600) : KQFont.font(.body)
        glyph.textAlignment = .center
        glyph.text = kind == .mention ? "@" : nil
        glyph.isUserInteractionEnabled = false
        addSubview(glyph)
        glyph.snp.makeConstraints {
            $0.center.equalToSuperview()
        }
        countBadge.isUserInteractionEnabled = false
        addSubview(countBadge)
        countBadge.snp.makeConstraints {
            $0.centerY.equalTo(self.snp.top).offset(KQSpace.x2)
            $0.centerX.equalTo(self.snp.trailing).offset(-KQSpace.x2)
        }
        snp.makeConstraints {
            $0.size.equalTo(KQSize.targetIos)
        }
        applyColors()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    var glyphText: String? {
        return glyph.text
    }

    func configure(count: Int, emoji: String?) {
        if kind == .reaction {
            glyph.text = emoji
        }
        countBadge.apply(.counter)
        countBadge.setCount(count, animated: false)
        let format = kind == .mention ? "air_badge_next_mention" : "air_badge_next_reaction"
        accessibilityLabel = String(localized: format, count)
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
        glyph.textColor = isHighlighted ? KQColor.ink : KQColor.ink2
        layer.borderColor = airCGColor(KQColor.line)
    }
}

/// KHANDAQ (task 19 B, docs/DESIGN-chatlist-badges.md §1, §5): the marks of one open conversation: the two jump buttons
/// (the reaction button above the `@`, both above the conversation's own button to the end of the log), and what is seen
/// on the screen, written in one batch at most every 250 ms and when the conversation leaves the screen.
final class ChatBadgeJumps: NSObject, UIContextMenuInteractionDelegate {
    /// The pause between a move of the log and the look at what it shows.
    static let seenDelay: TimeInterval = 0.25
    /// Whether the app is in front; tests set their own.
    static var appIsActive: () -> Bool = {
        return UIApplication.shared.applicationState == .active
    }

    let chatId: String
    let book: ChatBadgeBook
    let stack = UIStackView()
    let reactionButton = ChatBadgeJumpButton(kind: .reaction)
    let mentionButton = ChatBadgeJumpButton(kind: .mention)

    /// Between viewDidAppear and viewWillDisappear of the conversation.
    var isOnScreen = false {
        didSet {
            if isOnScreen {
                scheduleSeenCheck()
            }
            refresh()
        }
    }

    private weak var tableView: UITableView?
    /// The uniqueIdentifiers of the messages a row of the log shows (an album, a caption merged into it: several).
    private let messageIds: (IndexPath) -> [String]
    /// Brings a message to the middle and lights it; false when the log cannot show it.
    private let jump: (String) -> Bool
    /// Select, the log of a search or of the files alone: the buttons hide.
    private let suspended: () -> Bool
    /// KHANDAQ (GRP-16 stage 3, rule 46): the messages whose marks the buttons go to: on General or a topic, those of
    /// the place; nil for every message of the chat.
    private let keeps: ((String) -> Bool)?
    private var seenTimer: Timer?
    private var observers: [NSObjectProtocol] = []

    init(chatId: String,
         book: ChatBadgeBook,
         tableView: UITableView,
         messageIds: @escaping (IndexPath) -> [String],
         jump: @escaping (String) -> Bool,
         suspended: @escaping () -> Bool,
         keeps: ((String) -> Bool)? = nil) {
        self.chatId = chatId
        self.book = book
        self.tableView = tableView
        self.messageIds = messageIds
        self.jump = jump
        self.suspended = suspended
        self.keeps = keeps
        super.init()

        stack.axis = .vertical
        stack.alignment = .trailing
        stack.spacing = KQSpace.x12
        stack.addArrangedSubview(reactionButton)
        stack.addArrangedSubview(mentionButton)
        for button in [reactionButton, mentionButton] {
            button.isHidden = true
            button.addTarget(self, action: #selector(buttonPressed(_:)), for: .touchUpInside)
            button.addInteraction(UIContextMenuInteraction(delegate: self))
        }

        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: ChatBadgeBook.didChange, object: book, queue: .main) { [weak self] _ in
            // A mark that came for a message already on the screen is seen there: its button waits for the look.
            self?.scheduleSeenCheck()
            self?.refresh()
        })
        observers.append(center.addObserver(forName: .UIApplicationDidBecomeActive, object: nil, queue: .main) { [weak self] _ in
            self?.scheduleSeenCheck()
        })
        refresh()
    }

    deinit {
        seenTimer?.invalidate()
        observers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    /// Puts the buttons at the end edge of `container`, their foot `spacing` above the top of `anchor`.
    func install(in container: UIView, above anchor: UIView, spacing: CGFloat = KQSpace.x12) {
        container.addSubview(stack)
        stack.snp.makeConstraints {
            $0.trailing.equalTo(anchor)
            $0.bottom.equalTo(anchor.snp.top).offset(-spacing)
        }
    }

    // MARK: - Seen

    /// The log moved, the conversation came in front, a mark came: a look in `seenDelay`.
    func scheduleSeenCheck() {
        guard seenTimer == nil else {
            return
        }
        seenTimer = Timer.scheduledTimer(withTimeInterval: ChatBadgeJumps.seenDelay, repeats: false) { [weak self] _ in
            self?.checkSeen()
        }
    }

    var isSeenCheckDue: Bool {
        return seenTimer != nil
    }

    /// Writes what stands seen now (§1): the rows on the screen that hold a mark, half of each in the visible part of the
    /// log while the conversation is in front.
    func checkSeen() {
        seenTimer?.invalidate()
        seenTimer = nil
        defer {
            refresh()
        }
        // A chat without marks has nothing to see: the table is not asked.
        let badges = book.badges(of: chatId)
        guard !badges.marks.isEmpty else {
            return
        }
        guard let tableView = tableView, let visible = tableView.indexPathsForVisibleRows, !visible.isEmpty else {
            return
        }
        // KHANDAQ (inbox #181): a log under the list of what a search found is not drawn: nothing on it is seen.
        let onScreen = isOnScreen && tableView.window != nil && !tableView.isHidden && ChatBadgeJumps.appIsActive()
        guard onScreen else {
            return
        }
        let inset = tableView.adjustedContentInset
        let viewTop = tableView.bounds.minY + inset.top
        let viewBottom = tableView.bounds.maxY - inset.bottom
        var seen: [String] = []
        for indexPath in visible {
            let ids = messageIds(indexPath).filter { badges.hasMark(on: $0) }
            guard !ids.isEmpty else {
                continue
            }
            let rect = tableView.rectForRow(at: indexPath)
            if ChatBadgeRows.rowSeen(rowTop: rect.minY, rowBottom: rect.maxY, viewTop: viewTop, viewBottom: viewBottom,
                                     onScreen: onScreen) {
                seen.append(contentsOf: ids)
            }
        }
        book.seen(messages: seen, in: chatId)
    }

    // MARK: - Buttons

    /// Shows the buttons with their counts; one hidden stays hidden while a look is due, so that a mark seen at once
    /// does not flash a button.
    func refresh() {
        let summary = keeps == nil ? book.summary(of: chatId) : badges.summary
        let hide = suspended()
        let holdNew = isSeenCheckDue
        reactionButton.configure(count: summary.reactions, emoji: summary.reactionEmoji)
        mentionButton.configure(count: summary.mentions, emoji: nil)
        reactionButton.isHidden = summary.reactions <= 0 || hide || (holdNew && reactionButton.isHidden)
        mentionButton.isHidden = summary.mentions <= 0 || hide || (holdNew && mentionButton.isHidden)
        stack.isHidden = reactionButton.isHidden && mentionButton.isHidden
    }

    /// The first message of `kind` in the log; the button goes there.
    func target(of kind: ChatBadgeMark.Kind) -> String? {
        return badges.messages(of: kind).first
    }

    /// The marks the buttons go to: the chat's, or those of the messages of its place (`keeps`).
    private var badges: ChatBadges {
        let all = book.badges(of: chatId)
        guard let keeps = keeps else {
            return all
        }
        return ChatBadges(marks: all.marks.filter { keeps($0.message) })
    }

    @discardableResult
    func goToNext(_ kind: ChatBadgeMark.Kind) -> Bool {
        // A mark whose message the log no longer shows is passed over, and goes.
        var tried = Set<String>()
        while let message = target(of: kind), !tried.contains(message) {
            tried.insert(message)
            if jump(message) {
                scheduleSeenCheck()
                return true
            }
            book.seen(messages: [message], in: chatId)
        }
        refresh()
        return false
    }

    func markAllRead(_ kind: ChatBadgeMark.Kind) {
        if keeps == nil {
            book.markAllRead(kind, in: chatId)
        }
        else {
            book.markAllRead(kind, in: chatId, messages: badges.messages(of: kind))
        }
        refresh()
    }

    @objc private func buttonPressed(_ sender: ChatBadgeJumpButton) {
        goToNext(sender.kind)
    }

    // MARK: - UIContextMenuInteractionDelegate

    func contextMenuInteraction(_ interaction: UIContextMenuInteraction,
                                configurationForMenuAtLocation location: CGPoint) -> UIContextMenuConfiguration? {
        guard let button = interaction.view as? ChatBadgeJumpButton else {
            return nil
        }
        let kind = button.kind
        return UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { [weak self] _ in
            let action = UIAction(title: String(localized: "air_badge_mark_all_read"),
                                  image: AirIcon.image("check-double")) { _ in
                self?.markAllRead(kind)
            }
            return UIMenu(title: "", children: [action])
        }
    }
}

/// KHANDAQ (task 19 B): which messages a row of a conversation shows, and which row shows a message: an album draws its
/// items, copies and caption in the row of its anchor, and a caption merged into its file has no row of its own. The log
/// of both conversations is newest first, so the caption of the file at `index` stands at `index - 1`. KHANDAQ
/// (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): with a person, a caption the log stood over its file stands at
/// `index + 1`; `foldingRow` gives the row that draws a row of none of its own, for all of them, when the conversation
/// knows it, and nil for a row of its own.
enum ChatBadgeLogRows {
    static func messageIds(ofRowAt storageIndex: Int,
                           message: OCTMessageAbstract,
                           albumLog: MediaAlbumLog,
                           messageAt: (Int) -> OCTMessageAbstract?,
                           isMergedCaption: (Int) -> Bool,
                           foldingRow: ((Int) -> Int?)? = nil) -> [String] {
        guard !message.isInvalidated, let id = message.uniqueIdentifier else {
            return []
        }
        var ids = [id]
        if let album = albumLog.album(anchoredAt: message) {
            ids += album.allRows.compactMap { $0.isInvalidated ? nil : $0.uniqueIdentifier }
        }
        for neighbour in foldingRow == nil ? [storageIndex - 1] : [storageIndex - 1, storageIndex + 1] {
            let folding = foldingRow.map { $0(neighbour) } ?? (isMergedCaption(neighbour) ? neighbour + 1 : nil)
            if folding == storageIndex, let caption = messageAt(neighbour), !caption.isInvalidated,
               let captionId = caption.uniqueIdentifier {
                ids.append(captionId)
            }
        }
        return ids
    }

    /// The uniqueIdentifier of the message whose row shows the message at `storageIndex`.
    static func rowMessageId(ofMessageAt storageIndex: Int,
                             albumLog: MediaAlbumLog,
                             messageAt: (Int) -> OCTMessageAbstract?,
                             isMergedCaption: (Int) -> Bool,
                             foldingRow: ((Int) -> Int?)? = nil) -> String? {
        guard let message = messageAt(storageIndex), !message.isInvalidated else {
            return nil
        }
        if let album = albumLog.album(containing: message), !album.anchor.isInvalidated {
            return album.anchor.uniqueIdentifier
        }
        let folding = foldingRow.map { $0(storageIndex) } ?? (isMergedCaption(storageIndex) ? storageIndex + 1 : nil)
        if let folding = folding, let file = messageAt(folding), !file.isInvalidated {
            return file.uniqueIdentifier
        }
        return message.uniqueIdentifier
    }
}
