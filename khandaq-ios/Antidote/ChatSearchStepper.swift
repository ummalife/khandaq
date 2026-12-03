// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// KHANDAQ (inbox #53, 29.11.2026): the search in a conversation, as in Telegram: its field at the top, in the header,
/// and the steps through what it found at the bottom, over the keyboard, where the thumbs are. The field of the message
/// gives the steps its place while the search is open and comes back once it closes. In the design of iOS 26, which
/// iOS 27 gives an app built with its SDK whatever UIDesignRequiresCompatibility says, the system took the field of a
/// search in the header down into the toolbar of an iPhone, under the field of the message (TestFlight 143021).
enum ChatMessageSearch {
    /// Keeps the field of the search of `item` in the header, under the title, and out of the toolbar at the bottom.
    static func keepFieldInHeader(of item: UINavigationItem) {
        if #available(iOS 16.0, *) {
            item.preferredSearchBarPlacement = .stacked
        }
        if #available(iOS 26.0, *) {
            item.searchBarPlacementAllowsToolbarIntegration = false
        }
    }

    /// The storage index of the newest message of `messages`, the newest first, past the first `loaded` of them, that
    /// matches `query` as the log of a search does (MessageSearchHighlighter); nil when none of them does.
    static func olderMatch(in messages: Results<OCTMessageAbstract>, past loaded: Int, query: String) -> Int? {
        guard !query.isEmpty else {
            return nil
        }
        var index = max(0, loaded)
        while index < messages.count {
            if MessageSearchHighlighter.messageMatches(messages[index], query: query) {
                return index
            }
            index += 1
        }
        return nil
    }
}

/// Where the steps through the matches of a search stand. The log of a search shows the matches alone, the newest at
/// the bottom: row 0 is the newest match, and the counter counts from it, as Telegram does ("1 of 12" is the newest).
struct ChatSearchSteps: Equatable {
    /// The matches the log shows.
    let count: Int
    /// The row of the match the steps stand at; nil while the log shows none.
    let current: Int?
    /// History the log has not loaded may hold older matches.
    let mayFindOlder: Bool
    /// A query was typed. KHANDAQ (inbox #114): the field open and still empty, or emptied, filters nothing out and has
    /// found nothing yet; it said Nothing found over the whole log.
    let hasQuery: Bool

    /// The steps of a search whose field is empty: no counter, and nowhere to step.
    static let noQuery = ChatSearchSteps(count: 0, current: nil, mayFindOlder: false, hasQuery: false)

    init(count: Int, current: Int?, mayFindOlder: Bool, hasQuery: Bool = true) {
        self.count = hasQuery ? max(0, count) : 0
        self.current = self.count > 0 ? min(max(0, current ?? 0), self.count - 1) : nil
        self.mayFindOlder = hasQuery && mayFindOlder
        self.hasQuery = hasQuery
    }

    /// "3 of 12": the place of the current match, counted from the newest one; that nothing was found while the log
    /// shows no match and no history is left to look through.
    var counterText: String {
        guard let current = current else {
            return (mayFindOlder || !hasQuery) ? "" : String(localized: "global_search_no_results")
        }
        return String(localized: "chat_search_counter_format", current + 1, count)
    }

    /// The row of the next older match, up the log; nil when the log shows no older one.
    var olderRow: Int? {
        guard let current = current, current + 1 < count else {
            return nil
        }
        return current + 1
    }

    /// The row of the next newer match, down the log; nil at the newest one.
    var newerRow: Int? {
        guard let current = current, current > 0 else {
            return nil
        }
        return current - 1
    }

    var canGoOlder: Bool {
        return olderRow != nil || mayFindOlder
    }

    var canGoNewer: Bool {
        return newerRow != nil
    }
}

/// What the steps of a search ask of the conversation whose log they move.
protocol ChatSearchStepperHost: AnyObject {
    /// The messages of the conversation, the newest first.
    var searchMessages: Results<OCTMessageAbstract> { get }
    /// How many of them, the newest first, the log has loaded.
    var searchLoadedCount: Int { get }
    /// What the search looks for; empty while it looks for nothing.
    var searchQuery: String { get }
    /// The rows of the log: while a search is on, the loaded messages that match it, the newest first.
    func displayableRowCount() -> Int
    func messageEntry(atDisplayIndex index: Int) -> (message: OCTMessageAbstract, storageIndex: Int)
    /// The row that shows the message at `storageIndex`; nil when the log leaves it out.
    func displayIndex(forStorageIndex storageIndex: Int) -> Int?
    /// Brings `message`, at `storageIndex` of the messages, to the middle of the log, loading the history down to it,
    /// and it glows (ChatReplyController.bringUp).
    func bringUpSearchMatch(_ message: OCTMessageAbstract, at storageIndex: Int)
}

/// KHANDAQ (inbox #53, 29.11.2026): the steps through the matches of a search in a conversation, on the bar that takes
/// the place of the field of the message while the search is open. Up goes to an older match, loading the history the
/// log has not loaded yet when the log shows no older one; down goes to a newer one; each match is brought to the
/// middle of the log and glows, as the message a tap on a quote brings up.
final class ChatSearchStepper {
    let bar = ChatSearchStepperBar()
    weak var host: ChatSearchStepperHost?

    /// The search is open: the bar stands where the field of the message was.
    private(set) var isOpen = false
    /// The match the steps stand at; nil for the newest one.
    private var stepped: OCTMessageAbstract?
    /// The query no message past those the log has loaded matches: up has nothing more to find for it.
    private var exhaustedQuery: String?
    /// The query the history past the loaded messages was looked through for while the log showed no match of it, and
    /// something there matched it: up finds it (lookThroughHistory).
    private var olderMatchQuery: String?
    private var isRefreshPending = false

    init() {
        bar.onOlder = { [weak self] in
            self?.stepOlder()
        }
        bar.onNewer = { [weak self] in
            self?.stepNewer()
        }
    }

    func open() {
        isOpen = true
        stepped = nil
        exhaustedQuery = nil
        olderMatchQuery = nil
        refresh()
    }

    func close() {
        isOpen = false
        stepped = nil
        exhaustedQuery = nil
        olderMatchQuery = nil
    }

    /// The query changed: the steps start again at the newest match.
    func queryChanged() {
        stepped = nil
        olderMatchQuery = nil
        setNeedsRefresh()
    }

    /// The log read its rows again: the counter follows them on the next turn of the main loop. A search loads more
    /// history as the log scrolls, and messages come in while it is open.
    func setNeedsRefresh() {
        guard isOpen, !isRefreshPending else {
            return
        }
        isRefreshPending = true
        DispatchQueue.main.async { [weak self] in
            guard let self = self else {
                return
            }
            self.isRefreshPending = false
            self.refresh()
        }
    }

    /// KHANDAQ (inbox #114): nothing past the messages the log has loaded matches the query of the open search: more of
    /// the history, loaded as the log stands at its end, shows nothing more.
    var findsNothingOlder: Bool {
        guard isOpen, let host = host, !host.searchQuery.isEmpty else {
            return false
        }
        return exhaustedQuery == host.searchQuery
    }

    var steps: ChatSearchSteps {
        guard let host = host, !host.searchQuery.isEmpty else {
            return .noQuery
        }
        var current: Int?
        if let message = stepped, !message.isInvalidated {
            let storageIndex = host.searchMessages.indexOfObject(message)
            if storageIndex >= 0 {
                current = host.displayIndex(forStorageIndex: storageIndex)
            }
        }
        let mayFindOlder = host.searchLoadedCount < host.searchMessages.count && exhaustedQuery != host.searchQuery
        return ChatSearchSteps(count: host.displayableRowCount(), current: current, mayFindOlder: mayFindOlder)
    }

    func refresh() {
        guard isOpen else {
            return
        }
        lookThroughHistory()
        bar.show(steps)
    }

    /// KHANDAQ (inbox #114): a log that shows no match of the query looks through the history it has not loaded, once
    /// for the query, so that Nothing found is said at once when nothing there matches either. It was said only once the
    /// log had loaded the whole history, a portion at each turn while the empty log stood at its end: seconds in a long
    /// chat, with the log empty and nothing said.
    private func lookThroughHistory() {
        guard let host = host else {
            return
        }
        let query = host.searchQuery
        guard !query.isEmpty, exhaustedQuery != query, olderMatchQuery != query,
              host.searchLoadedCount < host.searchMessages.count, host.displayableRowCount() == 0 else {
            return
        }
        if ChatMessageSearch.olderMatch(in: host.searchMessages, past: host.searchLoadedCount, query: query) == nil {
            exhaustedQuery = query
        }
        else {
            olderMatchQuery = query
        }
    }

    func stepOlder() {
        guard let host = host else {
            return
        }
        let steps = self.steps
        if let row = steps.olderRow {
            let entry = host.messageEntry(atDisplayIndex: row)
            go(to: entry.message, at: entry.storageIndex, of: host)
            return
        }
        guard steps.mayFindOlder else {
            return
        }
        let messages = host.searchMessages
        if let index = ChatMessageSearch.olderMatch(in: messages, past: host.searchLoadedCount, query: host.searchQuery),
           let message = messages.object(at: index) {
            go(to: message, at: index, of: host)
        }
        else {
            exhaustedQuery = host.searchQuery
            refresh()
        }
    }

    func stepNewer() {
        guard let host = host, let row = steps.newerRow else {
            return
        }
        let entry = host.messageEntry(atDisplayIndex: row)
        go(to: entry.message, at: entry.storageIndex, of: host)
    }

    private func go(to message: OCTMessageAbstract, at storageIndex: Int, of host: ChatSearchStepperHost) {
        stepped = message
        host.bringUpSearchMatch(message, at: storageIndex)
        refresh()
    }

    /// Gives the bar the place of `field`, the views of the field of the message, or gives the place back: `pinLog`
    /// pins the bottom of the log to the bar or to the field, `view` lays them out.
    func place(showing shows: Bool, over field: [UIView], in view: UIView, animated: Bool, pinLog: () -> Void) {
        pinLog()
        field.forEach { $0.accessibilityElementsHidden = shows }
        bar.accessibilityElementsHidden = !shows
        bar.isHidden = false
        let changes: () -> Void = {
            self.bar.alpha = shows ? 1 : 0
            field.forEach { $0.alpha = shows ? 0 : 1 }
            view.layoutIfNeeded()
        }
        let finish: () -> Void = { [weak self] in
            guard let self = self else {
                return
            }
            self.bar.isHidden = self.bar.alpha < 0.5
        }
        guard animated, view.window != nil, UIView.areAnimationsEnabled else {
            changes()
            finish()
            return
        }
        UIView.animate(withDuration: KQMotion.duration(KQMotion.state), delay: 0, options: [.beginFromCurrentState],
                       animations: changes, completion: { _ in finish() })
    }
}

/// The bar of the steps through the matches of a search, in the place of the field of the message: the counter, and the
/// buttons up to an older match and down to a newer one at the end where the thumb is.
final class ChatSearchStepperBar: UIView {
    let counterLabel = UILabel()
    let olderButton = AirIconButton(icon: "chevron-down", label: String(localized: "chat_search_older"))
    let newerButton = AirIconButton(icon: "chevron-down", label: String(localized: "chat_search_newer"))
    var onOlder: (() -> Void)?
    var onNewer: (() -> Void)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.surface
        accessibilityIdentifier = "chat.search.steps"

        let line = UIView()
        line.backgroundColor = KQColor.line
        line.isUserInteractionEnabled = false
        addSubview(line)
        line.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            $0.height.equalTo(KQStroke.hairline)
        }

        counterLabel.font = KQFont.tabular(KQFont.font(.label))
        counterLabel.textColor = KQColor.ink2
        counterLabel.numberOfLines = 0
        counterLabel.accessibilityIdentifier = "chat.search.counter"
        addSubview(counterLabel)

        // The sprite has no chevron up: the chevron down, turned.
        olderButton.setIcon(image: ChatSearchStepperBar.upward(AirIcon.image("chevron-down")))
        olderButton.accessibilityIdentifier = "chat.search.older"
        olderButton.addTarget(self, action: #selector(ChatSearchStepperBar.olderTapped), for: .touchUpInside)
        newerButton.accessibilityIdentifier = "chat.search.newer"
        newerButton.addTarget(self, action: #selector(ChatSearchStepperBar.newerTapped), for: .touchUpInside)
        let buttons = UIStackView(arrangedSubviews: [olderButton, newerButton])
        buttons.axis = .horizontal
        buttons.spacing = KQSpace.x4
        addSubview(buttons)

        buttons.snp.makeConstraints {
            $0.trailing.equalToSuperview().offset(-KQSpace.x8)
            $0.centerY.equalToSuperview()
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x4)
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x4)
        }
        counterLabel.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x16)
            $0.trailing.lessThanOrEqualTo(buttons.snp.leading).offset(-KQSpace.x8)
            $0.centerY.equalToSuperview()
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x8)
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x8)
        }
        // As tall as its content asks, and no taller.
        snp.makeConstraints {
            $0.height.equalTo(0).priority(UILayoutPriority.defaultLow.rawValue - 1)
        }

        show(.noQuery)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        guard previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory else {
            return
        }
        // A tabular font has a fixed size, so it is made again for the new text size.
        counterLabel.font = KQFont.tabular(KQFont.font(.label))
    }

    func show(_ steps: ChatSearchSteps) {
        counterLabel.text = steps.counterText
        counterLabel.isHidden = steps.counterText.isEmpty
        olderButton.isEnabled = steps.canGoOlder
        newerButton.isEnabled = steps.canGoNewer
        // VoiceOver says where the steps stand on either button.
        olderButton.accessibilityValue = steps.counterText
        newerButton.accessibilityValue = steps.counterText
    }

    @objc private func olderTapped() {
        onOlder?()
    }

    @objc private func newerTapped() {
        onNewer?()
    }

    /// `image` turned upside down, still tinted by the view that shows it.
    static func upward(_ image: UIImage?) -> UIImage? {
        guard let image = image else {
            return nil
        }
        return UIGraphicsImageRenderer(size: image.size).image { context in
            context.cgContext.translateBy(x: image.size.width, y: image.size.height)
            context.cgContext.rotate(by: .pi)
            image.draw(at: .zero)
        }.withRenderingMode(.alwaysTemplate)
    }
}
