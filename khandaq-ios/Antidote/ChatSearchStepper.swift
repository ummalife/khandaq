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
}

/// Where the steps through the messages a search finds stand (docs/CHAT-SEARCH.md section 4): every message of the
/// conversation it finds, loaded or not, the newest first; 0 is the newest, and the counter counts from it, as Telegram
/// does ("1 of 12" is the newest). KHANDAQ (inbox #114): the log is no longer cut down to them.
struct ChatSearchSteps: Equatable {
    /// The messages found.
    let count: Int
    /// The place, among them, of the one the steps stand at; nil while none is found.
    let current: Int?
    /// Kept for the bar: every message is looked through, so nothing older is left to look for.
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

    /// "3 of 12": the place of the current message found, counted from the newest one; Nothing found when none is.
    var counterText: String {
        guard let current = current else {
            return (mayFindOlder || !hasQuery) ? "" : String(localized: "global_search_no_results")
        }
        return String(localized: "chat_search_counter_format", current + 1, count)
    }

    /// The place of the next older message found; nil at the oldest.
    var olderRow: Int? {
        guard let current = current, current + 1 < count else {
            return nil
        }
        return current + 1
    }

    /// The place of the next newer message found; nil at the newest.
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
    /// The message found the steps stand at; nil for the newest one.
    private var stepped: OCTMessageAbstract?
    /// KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): the storage indices of the messages the query finds in the
    /// whole conversation, the newest first, for the query and the number of messages they were looked through for.
    private var found: (query: String, total: Int, indices: [Int])?
    private var isRefreshPending = false
    /// KHANDAQ (inbox #114): what each message is searched by, the newest first (nil for a line of the service), read
    /// on the main thread once for the number of messages; the queries are matched against it off that thread.
    /// KHANDAQ (21.12.2026): as stored (MessageSearchHighlighter.searched): the words the bubble shows are taken out of
    /// it off the main thread, with the folding; taken on it, those of 20 000 replies held it 178 ms (a Debug build).
    private var corpus: (total: Int, searched: [MessageSearchHighlighter.Searched?])?
    private let matcher = DispatchQueue(label: "khandaq.chat.search", qos: .userInitiated)
    /// The query being looked through, and the work doing it; a newer query cancels it.
    private var pending: DispatchWorkItem?
    private var ticket = 0
    /// How long the typing of a query rests before it is looked through.
    static let typingRest: TimeInterval = 0.25
    /// The words of `corpus` (MessageSearchHighlighter.words) folded (ChatSearchFolding), once for their number: read
    /// and written on `matcher` only.
    private var foldedOnMatcher: (total: Int, words: [NSString?])?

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
        found = nil
        corpus = nil
        refresh()
        // The words taken out and folded off the main thread as the search opens, so that the first query finds them
        // ready.
        if let host = host {
            let searched = corpusSearched(of: host)
            matcher.async { [weak self] in
                _ = self?.lookThroughOnMatcher(searched, query: "", cancelled: { false })
            }
        }
    }

    func close() {
        isOpen = false
        stepped = nil
        found = nil
        corpus = nil
        cancelPending()
    }

    /// The query changed: once the typing rests (typingRest), the messages it finds are looked through off the main
    /// thread, a newer query cancelling an older one still under way; then the steps start at the newest found, which
    /// is brought up.
    func queryChanged() {
        stepped = nil
        found = nil
        cancelPending()
        guard isOpen, let host = host else {
            return
        }
        lookThrough(after: ChatSearchStepper.typingRest, bringingUpTheNewest: true)
    }

    /// Looks through the messages for the query off the main thread after `delay`; a newer look cancels this one.
    private func lookThrough(after delay: TimeInterval, bringingUpTheNewest bringUp: Bool) {
        guard isOpen, let host = host else {
            return
        }
        let query = host.searchQuery
        guard MessageSearchHighlighter.query(of: query) != nil else {
            refresh()
            return
        }
        let searched = corpusSearched(of: host)
        ticket += 1
        let mine = ticket
        var work: DispatchWorkItem?
        work = DispatchWorkItem { [weak self] in
            guard let work = work else {
                return
            }
            let indices = self?.lookThroughOnMatcher(searched, query: query, cancelled: { work.isCancelled })
            DispatchQueue.main.async {
                guard let self = self, self.ticket == mine, !work.isCancelled, let indices = indices, self.isOpen,
                      let host = self.host, host.searchQuery == query else {
                    return
                }
                self.pending = nil
                self.found = (query, searched.count, indices)
                if bringUp, self.stepped == nil, let newest = indices.first,
                   let message = host.searchMessages.object(at: newest) {
                    self.go(to: message, at: newest, of: host)
                }
                else {
                    self.refresh()
                }
            }
        }
        pending = work
        bar.show(steps)
        if let work = work {
            matcher.asyncAfter(deadline: .now() + delay, execute: work)
        }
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

    private func cancelPending() {
        pending?.cancel()
        pending = nil
        ticket += 1
    }

    /// What each message of the conversation is searched by as stored, the newest first, read once for their number.
    private func corpusSearched(of host: ChatSearchStepperHost) -> [MessageSearchHighlighter.Searched?] {
        let messages = host.searchMessages
        if let corpus = corpus, corpus.total == messages.count {
            return corpus.searched
        }
        var searched: [MessageSearchHighlighter.Searched?] = []
        searched.reserveCapacity(messages.count)
        for index in 0..<messages.count {
            searched.append(MessageSearchHighlighter.searched(of: messages[index]))
        }
        corpus = (messages.count, searched)
        return searched
    }

    /// On `matcher`: the words of each message taken out and folded once for their number, then the query looked for
    /// in them; nil when cancelled.
    private func lookThroughOnMatcher(_ searched: [MessageSearchHighlighter.Searched?], query: String,
                                      cancelled: () -> Bool) -> [Int]? {
        if foldedOnMatcher?.total != searched.count {
            var folded: [NSString?] = []
            folded.reserveCapacity(searched.count)
            for (index, one) in searched.enumerated() {
                if index % 256 == 0, cancelled() {
                    return nil
                }
                // A string of Foundation's own, its UTF-16 kept, not a Swift string bridged at each look.
                let words = one.map(MessageSearchHighlighter.words(of:))
                folded.append(words.map { NSString(string: ChatSearchFolding.fold($0)) })
            }
            foldedOnMatcher = (searched.count, folded)
        }
        guard let folded = foldedOnMatcher?.words else {
            return nil
        }
        return ChatSearchStepper.found(inFolded: folded, query: query, cancelled: cancelled)
    }

    /// The messages `query` finds among words folded already, the newest first; nil when cancelled on the way. Each
    /// is found as places(of:in:) finds it: the folded query, literally, in the folded words.
    static func found(inFolded words: [NSString?], query: String, cancelled: () -> Bool) -> [Int]? {
        guard let typed = MessageSearchHighlighter.query(of: query) else {
            return []
        }
        // CFStringFind with no flags: code unit for code unit, the needle made once (no bridging at each word).
        let needle = NSString(string: ChatSearchFolding.fold(typed)) as CFString
        var indices: [Int] = []
        for (index, one) in words.enumerated() {
            if index % 256 == 0, cancelled() {
                return nil
            }
            if let one = one, CFStringFind(one as CFString, needle, []).location != kCFNotFound {
                indices.append(index)
            }
        }
        return indices
    }

    /// KHANDAQ (inbox #114, docs/CHAT-SEARCH.md sections 2 and 4): the places in `words`, the newest first, of the
    /// messages `query` finds; nil when `cancelled` says so on the way. No Realm here: any thread.
    static func found(in words: [String?], query: String, cancelled: () -> Bool) -> [Int]? {
        var indices: [Int] = []
        for (index, one) in words.enumerated() {
            if index % 256 == 0, cancelled() {
                return nil
            }
            if let one = one, !(MessageSearchHighlighter.places(of: query, in: one) ?? []).isEmpty {
                indices.append(index)
            }
        }
        return indices
    }

    /// The messages found for the query now, the newest first; empty while they are being looked through.
    private func foundIndices(of host: ChatSearchStepperHost) -> [Int] {
        guard let found = found, found.query == host.searchQuery, found.total == host.searchMessages.count else {
            return []
        }
        return found.indices
    }

    var steps: ChatSearchSteps {
        guard let host = host, MessageSearchHighlighter.query(of: host.searchQuery) != nil else {
            return .noQuery
        }
        let indices = foundIndices(of: host)
        // While the query is looked through, nothing is said yet (mayFindOlder): not Nothing found.
        let looking = found == nil || found?.query != host.searchQuery || found?.total != host.searchMessages.count
        var current: Int?
        if let message = stepped, !message.isInvalidated {
            let storageIndex = host.searchMessages.indexOfObject(message)
            if storageIndex >= 0 {
                current = indices.firstIndex(of: storageIndex)
            }
        }
        return ChatSearchSteps(count: indices.count, current: current, mayFindOlder: looking)
    }

    func refresh() {
        guard isOpen else {
            return
        }
        // Messages came or went while the search is open: the query is looked through again, at once.
        if let host = host, MessageSearchHighlighter.query(of: host.searchQuery) != nil, pending == nil,
           found?.query != host.searchQuery || found?.total != host.searchMessages.count {
            lookThrough(after: 0, bringingUpTheNewest: false)
            return
        }
        bar.show(steps)
    }

    func stepOlder() {
        step(to: steps.olderRow)
    }

    func stepNewer() {
        step(to: steps.newerRow)
    }

    /// To the message found at `place`, counted from the newest.
    private func step(to place: Int?) {
        guard let host = host, let place = place else {
            return
        }
        let indices = foundIndices(of: host)
        guard place < indices.count, let message = host.searchMessages.object(at: indices[place]) else {
            return
        }
        go(to: message, at: indices[place], of: host)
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
