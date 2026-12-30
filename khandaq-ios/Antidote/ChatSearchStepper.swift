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

    /// KHANDAQ (task 56, APP-15 level 2b, decided 30.12.2026): the field of the search of `searchBar` beside a person's
    /// bars stands on a plate of the screens, as Android's AirQueryField: the fill of a field, its words in ink and its
    /// caret in the action colour, the glass in ink-2 and the hint in ink-3; its Cancel in the bar's accent. The
    /// system's field, see-through, wrote dark words on a dark bar of the light side. With bars on neither side the
    /// field stays the system's.
    static func standFieldOnAPlate(of searchBar: UISearchBar) {
        let palette = KQPalette.current
        guard palette.lightBars != nil || palette.darkBars != nil else {
            return
        }
        let field = searchBar.searchTextField
        field.backgroundColor = KQColor.fieldFill
        field.textColor = KQColor.ink
        field.tintColor = KQColor.accent
        field.leftView?.tintColor = KQColor.ink2
        let hint = field.attributedPlaceholder?.string ?? searchBar.placeholder ?? ""
        field.attributedPlaceholder = NSAttributedString(string: hint, attributes: [.foregroundColor: KQColor.ink3])
        searchBar.tintColor = KQColor.bar(.barAccent, or: KQColor.accent)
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
    /// and it glows (ChatReplyController.bringUp). KHANDAQ (APP-13 i20, docs/SPOKEN.md section 4): VoiceOver's focus
    /// goes to it only at the person's step (`movesFocus`): Up, Down or a row of the list, not as the query is typed.
    func bringUpSearchMatch(_ message: OCTMessageAbstract, at storageIndex: Int, movesFocus: Bool)
    /// KHANDAQ (inbox #181): who wrote `message`, as its row in the list of what the search found shows them.
    func searchAuthor(of message: OCTMessageAbstract) -> ChatSearchAuthor
    /// KHANDAQ (inbox #181): the list of what the search found shows in the place of the log, or goes. While it shows,
    /// the log is not drawn and the screen reader does not reach it; the log keeps its place.
    func searchListShown(_ shown: Bool)
}

/// KHANDAQ (inbox #181): who wrote a message found, as its row in the list shows them: the name ("You" for ours), the
/// tile and the photo.
struct ChatSearchAuthor {
    let name: String
    let tile: AirTileView.Style
    let photo: UIImage?
}

/// KHANDAQ (inbox #181, 21.12.2026; design/DESIGN.md, "The list of what a search found"; Android's
/// ChatSearchList.line): the line of a row of the list of what a search found. The words on one line, their line breaks
/// spaces, from their first character that is no white space; when the first place of the query starts more than
/// `leadFrom` UTF-16 units after that, the line starts at the first word that begins in the `lead` units before the
/// place (at the place itself when none does), after an ellipsis, so the place is in view. A word begins after white
/// space. The places that stand whole on the line move with it; the line holds at most `most` units after its start and
/// never ends in half a pair.
struct ChatSearchLine: Equatable {
    /// A first place that starts more than this many UTF-16 units after the start of the words moves the line.
    static let leadFrom = 24
    /// The line then starts at the first word that begins in this many units before the place.
    static let lead = 16
    /// The line holds at most this many units after its start: the row cuts it at its end anyway.
    static let most = 240
    /// What stands before a line that does not start where the words do.
    static let cut = "\u{2026}"

    let text: String
    /// The places of the query on the line, in its UTF-16 units.
    let places: [NSRange]
    /// The line starts after the start of the words, behind `cut`.
    let isCut: Bool

    /// The words of the line as the screen reader hears them: without the ellipsis before a cut line.
    var spoken: String {
        // By its UTF-16 unit: a mark that combines with what follows the ellipsis stays.
        return isCut ? (text as NSString).substring(from: (ChatSearchLine.cut as NSString).length) : text
    }

    init(text: String, places: [NSRange], isCut: Bool) {
        self.text = text
        self.places = places
        self.isCut = isCut
    }

    /// The line of `words` with `places`, the places of the query in them (MessageSearchHighlighter.places), in order.
    init(words: String?, places: [NSRange]?) {
        guard let words = words else {
            self.init(text: "", places: [], isCut: false)
            return
        }
        let units = words.utf16.map { ChatSearchLine.isLineBreak($0) ? 0x20 : $0 }
        var begin = 0
        while begin < units.count, ChatSearchLine.isWhiteSpace(units[begin]) {
            begin += 1
        }
        var start = begin
        var isCut = false
        let places = places ?? []
        if let first = places.first, first.location - begin > ChatSearchLine.leadFrom {
            start = first.location
            var at = max(begin + 1, first.location - ChatSearchLine.lead)
            while at < first.location {
                if ChatSearchLine.wordBegins(in: units, at: at) {
                    start = at
                    break
                }
                at += 1
            }
            isCut = true
        }
        start = min(start, units.count)
        var end = min(units.count, start + ChatSearchLine.most)
        if end < units.count, end > start, UTF16.isLeadSurrogate(units[end - 1]) {
            end -= 1
        }
        let prefix = isCut ? ChatSearchLine.cut : ""
        let shift = prefix.utf16.count - start
        let shown = places.filter { $0.length > 0 && $0.location >= start && $0.location + $0.length <= end }
            .map { NSRange(location: $0.location + shift, length: $0.length) }
        // An unpaired surrogate decodes to one replacement character, one unit: the places keep their units.
        self.init(text: prefix + String(decoding: units[start..<end], as: UTF16.self), places: shown, isCut: isCut)
    }

    /// A white space of the contract (MessageSearchHighlighter.whiteSpace): every one is a unit of its own.
    private static func isWhiteSpace(_ unit: UInt16) -> Bool {
        return !UTF16.isLeadSurrogate(unit) && !UTF16.isTrailSurrogate(unit)
            && MessageSearchHighlighter.whiteSpace.contains(UInt32(unit))
    }

    /// A word begins at `at`: after white space, with no white space at it, and not in the middle of a pair.
    private static func wordBegins(in units: [UInt16], at: Int) -> Bool {
        guard at > 0, at < units.count, !UTF16.isTrailSurrogate(units[at]) else {
            return false
        }
        return isWhiteSpace(units[at - 1]) && !isWhiteSpace(units[at])
    }

    private static func isLineBreak(_ unit: UInt16) -> Bool {
        return unit == 0x0A || unit == 0x0D || unit == 0x0B || unit == 0x0C || unit == 0x85 || unit == 0x2028
            || unit == 0x2029
    }
}

/// KHANDAQ (task 48): a look of a query, cancelled by a newer one, on the main thread and off it: the steps through a
/// conversation's matches (ChatSearchStepper) and the search of the list of chats (GlobalChatSearch). It was a work item
/// that held itself through its own block, and that block held what every message is searched by: each look kept such a
/// copy of the conversation for good, one more at each message that came while the search was open.
final class SearchLook {
    private let lock = NSLock()
    private var cancelled = false

    var isCancelled: Bool {
        lock.lock()
        defer {
            lock.unlock()
        }
        return cancelled
    }

    func cancel() {
        lock.lock()
        cancelled = true
        lock.unlock()
    }
}

/// KHANDAQ (inbox #53, 29.11.2026): the steps through the matches of a search in a conversation, on the bar that takes
/// the place of the field of the message while the search is open. Up goes to an older match, loading the history the
/// log has not loaded yet when the log shows no older one; down goes to a newer one; each match is brought to the
/// middle of the log and glows, as the message a tap on a quote brings up.
/// KHANDAQ (inbox #181, 21.12.2026; design/DESIGN.md, "The list of what a search found"): the button at the start of
/// the bar shows what the query finds as a list in the place of the log, the newest first (`list`). A tap on a row, a
/// step, the button again (Show in chat) and the search closing take it away; VoiceOver's escape takes it away first.
/// iOS has no Back while the search is open: Cancel in its field closes the search and the list together.
final class ChatSearchStepper {
    let bar = ChatSearchStepperBar()
    /// KHANDAQ (inbox #181): the messages found as a list, in the place of the log while it shows.
    let list = ChatSearchList()
    weak var host: ChatSearchStepperHost?

    /// The search is open: the bar stands where the field of the message was.
    private(set) var isOpen = false
    /// KHANDAQ (inbox #181): the list shows in the place of the log.
    private(set) var listShown = false
    /// KHANDAQ (inbox #181): what the list shows: the storage indices of the messages a query found, the newest first,
    /// for that query and the messages they were found among. Kept while a newer query is looked through, as Android
    /// keeps its rows; emptied at once by a query that looks for nothing. KHANDAQ (task 48): a row takes the words of
    /// its message as it shows (listRow); the list keeps none.
    private var listed: Found?
    /// The query of the rows the list showed last: a new one lists anew from the row the steps stand at.
    private var listedQueryShown: String?
    private lazy var timeFormatter = DateFormatter(type: .time)
    private lazy var dateFormatter = DateFormatter(type: .relativeDate)
    /// The message found the steps stand at; nil for the newest one.
    private var stepped: OCTMessageAbstract?
    /// KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): the storage indices of the messages the query finds in the
    /// whole conversation, the newest first, for the query and the messages they were looked through among.
    private var found: Found?
    private var isRefreshPending = false
    /// KHANDAQ (task 48): the messages whose words `matcher` holds once the work given to it is done; nil while it
    /// holds none. What a message is searched by (MessageSearchHighlighter.searched) is read on the main thread once:
    /// the messages that come on top of the newest of them later are read alone; any other change reads them whole
    /// again, at most once in wholeReadRest while they keep changing. They were read whole at each message that came,
    /// and kept three times: as stored on the main thread, and their words and the same folded off it.
    private var indexed: Marker?
    /// When the messages were last read whole.
    private var wholeReadAt: CFAbsoluteTime = 0
    /// How long a whole read waits after the last one while the messages keep changing.
    static let wholeReadRest: TimeInterval = 1
    /// How many messages the steps read to look through them; read by the tests.
    private(set) var messagesRead = 0
    private let matcher = DispatchQueue(label: "khandaq.chat.search", qos: .userInitiated)
    /// The query being looked through: waiting for its typing to rest, or for a whole read, on the main thread, then
    /// looked for off it; a newer query cancels it.
    private var pending: Look?
    /// How long the typing of a query rests before it is looked through.
    static let typingRest: TimeInterval = 0.25
    /// The words each message is found by (MessageSearchHighlighter.words) folded (ChatSearchFolding), the newest first
    /// as the messages are, nil for a line of the service, and the messages they stand for: the one copy of the words
    /// the steps keep (KHANDAQ, task 48). Read and written on `matcher` only.
    private var foldedOnMatcher: (messages: Marker, folded: [NSString?])?

    /// KHANDAQ (task 48): the messages of the conversation as the steps looked through them: how many there were and
    /// the newest of them. Those that come on top later leave that newest as many places down as came.
    private struct Marker: Equatable {
        let count: Int
        let newest: String?
    }

    /// What a query found: the storage indices of the messages it finds, the newest first, among `messages`.
    private typealias Found = (query: String, messages: Marker, indices: [Int])

    private typealias Look = SearchLook

    init() {
        bar.onOlder = { [weak self] in
            self?.stepOlder()
        }
        bar.onNewer = { [weak self] in
            self?.stepNewer()
        }
        bar.onList = { [weak self] in
            self?.toggleList()
        }
        bar.onEscape = { [weak self] in
            return self?.escapeList() ?? false
        }
        list.row = { [weak self] place in
            return self?.listRow(at: place)
        }
        list.onTap = { [weak self] place in
            self?.goTo(listPlace: place)
        }
        list.onEscape = { [weak self] in
            return self?.escapeList() ?? false
        }
    }

    /// KHANDAQ (task 48): a search that opens with its field empty reads nothing: its first query reads the messages.
    func open() {
        isOpen = true
        stepped = nil
        found = nil
        listed = nil
        takeListAway()
        refresh()
    }

    /// KHANDAQ (task 48): the words the steps keep go with the search; the next one reads the messages anew.
    func close() {
        isOpen = false
        stepped = nil
        found = nil
        listed = nil
        cancelPending()
        takeListAway()
        indexed = nil
        wholeReadAt = 0
        matcher.async { [weak self] in
            self?.foldedOnMatcher = nil
        }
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
            // KHANDAQ (inbox #181): a query that looks for nothing lists nothing, at once.
            listed = nil
            showListAgain()
            refresh()
            return
        }
        pending?.cancel()
        let look = Look()
        pending = look
        bar.show(steps)
        if listShown {
            list.markCurrent(listCurrent())
        }
        // KHANDAQ (task 48): what the matcher lacks of the messages is read once the typing rests, not at each letter.
        DispatchQueue.main.asyncAfter(deadline: .now() + delay) { [weak self] in
            self?.start(look, of: query, bringingUpTheNewest: bringUp)
        }
    }

    /// The look of `query` once its typing rested: what `matcher` lacks of the messages is read on the main thread and
    /// handed to it, then the query is looked for off that thread. KHANDAQ (task 48): the messages that came on top of
    /// the newest it holds are read alone, and what the query found among the others moves down by as many places;
    /// any other change reads the messages whole, at most once in wholeReadRest while they keep changing.
    private func start(_ look: Look, of query: String, bringingUpTheNewest bringUp: Bool) {
        guard pending === look, !look.isCancelled, isOpen, let host = host, host.searchQuery == query else {
            return
        }
        let messages = host.searchMessages
        let now = ChatSearchStepper.marker(of: messages)
        // How many messages came on top of those the query was looked for among, and what it found there.
        var moved: (came: Int, indices: [Int])?
        if indexed != now {
            let before = indexed
            if let came = ChatSearchStepper.cameOnTop(of: before, now: now, in: messages) {
                let searched = read(messages, upTo: came)
                if let found = found, found.query == query, found.messages == before {
                    moved = (came, found.indices)
                }
                matcher.async { [weak self] in
                    self?.foldOnMatcher(searched, onTopOf: before, making: now)
                }
            }
            else {
                let rest = wholeReadAt + ChatSearchStepper.wholeReadRest - CFAbsoluteTimeGetCurrent()
                guard rest <= 0 else {
                    DispatchQueue.main.asyncAfter(deadline: .now() + rest) { [weak self] in
                        self?.start(look, of: query, bringingUpTheNewest: bringUp)
                    }
                    return
                }
                wholeReadAt = CFAbsoluteTimeGetCurrent()
                let searched = read(messages, upTo: now.count)
                matcher.async { [weak self] in
                    self?.foldOnMatcher(searched, onTopOf: nil, making: now)
                }
            }
            indexed = now
        }
        matcher.async { [weak self, moved] in
            guard !look.isCancelled else {
                return
            }
            let result = self?.lookThroughOnMatcher(query: query, among: now, moved: moved,
                                                    cancelled: { look.isCancelled })
            DispatchQueue.main.async {
                self?.lookedThrough(look, of: query, result, bringingUpTheNewest: bringUp)
            }
        }
    }

    /// What the look of `query` found off the main thread, back on it; nil when the matcher held no words for it.
    private func lookedThrough(_ look: Look, of query: String, _ result: (messages: Marker, indices: [Int])?,
                               bringingUpTheNewest bringUp: Bool) {
        guard pending === look, !look.isCancelled, isOpen, let host = host, host.searchQuery == query else {
            return
        }
        pending = nil
        guard let result = result else {
            // The words went with an earlier search: the messages are read anew.
            indexed = nil
            refresh()
            return
        }
        found = (query, result.messages, result.indices)
        // KHANDAQ (inbox #181): the list, while it shows, follows what the query finds among the messages there are
        // now; the newest is brought up behind it.
        let isCurrent = result.messages == ChatSearchStepper.marker(of: host.searchMessages)
        if isCurrent {
            listed = (query, result.messages, result.indices)
            showListAgain()
        }
        guard bringUp, stepped == nil else {
            refresh()
            return
        }
        guard isCurrent else {
            // Messages came while it was looked through: the newest found among them is brought up.
            lookThrough(after: 0, bringingUpTheNewest: true)
            return
        }
        if let newest = result.indices.first, let message = host.searchMessages.object(at: newest) {
            // KHANDAQ (APP-13 i20): the query as typed brings its newest match up, and VoiceOver's focus stays in the
            // field, where the person types.
            go(to: message, at: newest, of: host, movesFocus: false)
        }
        else {
            refresh()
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
    }

    /// The messages of the conversation now: how many there are and the newest of them.
    private static func marker(of messages: Results<OCTMessageAbstract>) -> Marker {
        return Marker(count: messages.count, newest: messages.object(at: 0)?.uniqueIdentifier)
    }

    /// How many messages came on top of those `before` stands for: as many as there are more now, when the newest of
    /// them stands that many places down. nil when the messages changed otherwise (some went, or came under the
    /// newest), and when there were none read.
    private static func cameOnTop(of before: Marker?, now: Marker,
                                  in messages: Results<OCTMessageAbstract>) -> Int? {
        guard let before = before, now.count > before.count else {
            return nil
        }
        let came = now.count - before.count
        guard before.count == 0 || messages.object(at: came)?.uniqueIdentifier == before.newest else {
            return nil
        }
        return came
    }

    /// What the `count` newest messages are searched by as stored (MessageSearchHighlighter.searched), the newest
    /// first, read on the main thread.
    private func read(_ messages: Results<OCTMessageAbstract>,
                      upTo count: Int) -> [MessageSearchHighlighter.Searched?] {
        var searched: [MessageSearchHighlighter.Searched?] = []
        searched.reserveCapacity(count)
        for index in 0..<count {
            searched.append(MessageSearchHighlighter.searched(of: messages[index]))
        }
        messagesRead += count
        return searched
    }

    /// On `matcher`: the words of `searched`, the newest messages first, taken out and folded, go on top of those of
    /// the messages `before` stands for, or, with no `before`, take the place of all.
    private func foldOnMatcher(_ searched: [MessageSearchHighlighter.Searched?], onTopOf before: Marker?,
                               making now: Marker) {
        guard let before = before else {
            // The words of the messages before go first: a whole read holds no second copy of them.
            foldedOnMatcher = nil
            foldedOnMatcher = (now, ChatSearchStepper.folded(searched))
            return
        }
        guard var folded = foldedOnMatcher?.folded, foldedOnMatcher?.messages == before else {
            // Not the messages they came on top of: the next look reads them anew (lookedThrough).
            foldedOnMatcher = nil
            return
        }
        // Let go of first, so that the words held are not copied: those that came go in at the start.
        foldedOnMatcher = nil
        folded.insert(contentsOf: ChatSearchStepper.folded(searched), at: 0)
        foldedOnMatcher = (now, folded)
    }

    /// The words of each of `searched` (MessageSearchHighlighter.words) folded (ChatSearchFolding), as strings of
    /// Foundation's own, their UTF-16 kept, not Swift strings bridged at each look; nil for a line of the service.
    private static func folded(_ searched: [MessageSearchHighlighter.Searched?]) -> [NSString?] {
        var folded: [NSString?] = []
        folded.reserveCapacity(searched.count)
        for one in searched {
            guard let one = one else {
                folded.append(nil)
                continue
            }
            folded.append(NSString(string: ChatSearchFolding.fold(MessageSearchHighlighter.words(of: one))))
        }
        return folded
    }

    /// On `matcher`: the messages `query` finds among those whose folded words it holds, `now` among them, the newest
    /// first; nil when it holds none, an empty list when cancelled on the way (no one waits for it then). With `moved`
    /// (the messages that came on top since the query was looked for, and what it found then) only those that came
    /// are looked through, and what it found moves down by as many places.
    private func lookThroughOnMatcher(query: String, among now: Marker, moved: (came: Int, indices: [Int])?,
                                      cancelled: () -> Bool) -> (messages: Marker, indices: [Int])? {
        guard let held = foldedOnMatcher else {
            return nil
        }
        if let moved = moved, held.messages == now, moved.came <= held.folded.count {
            let came = ChatSearchStepper.found(inFolded: Array(held.folded[0..<moved.came]), query: query,
                                               cancelled: cancelled) ?? []
            return (held.messages, came + moved.indices.map { $0 + moved.came })
        }
        return (held.messages, ChatSearchStepper.found(inFolded: held.folded, query: query, cancelled: cancelled) ?? [])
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

    /// `found` is what the query of the search finds among the messages of the conversation now.
    private func isCurrent(_ found: Found?, of host: ChatSearchStepperHost) -> Bool {
        guard let found = found else {
            return false
        }
        return found.query == host.searchQuery && found.messages == ChatSearchStepper.marker(of: host.searchMessages)
    }

    /// The messages found for the query now, the newest first; empty while they are being looked through.
    private func foundIndices(of host: ChatSearchStepperHost) -> [Int] {
        guard let found = found, isCurrent(found, of: host) else {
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
        let looking = !isCurrent(found, of: host)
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
           !isCurrent(found, of: host) {
            lookThrough(after: 0, bringingUpTheNewest: false)
            return
        }
        bar.show(steps)
        if listShown {
            list.markCurrent(listCurrent())
        }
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
        // KHANDAQ (inbox #181): a step shows its message in the log: the list goes.
        takeListAway()
        go(to: message, at: indices[place], of: host, movesFocus: true)
    }

    private func go(to message: OCTMessageAbstract, at storageIndex: Int, of host: ChatSearchStepperHost,
                    movesFocus: Bool) {
        stepped = message
        host.bringUpSearchMatch(message, at: storageIndex, movesFocus: movesFocus)
        refresh()
    }

    // MARK: - The list of what the search found (inbox #181)

    /// The button at the start of the bar: the list while the log shows, the log while the list does.
    func toggleList() {
        if listShown {
            takeListAway()
        }
        else {
            showList()
        }
    }

    /// The messages the query finds take the place of the log as a list, with the row the steps stand at in view.
    func showList() {
        guard isOpen, !listShown, let host = host else {
            return
        }
        listShown = true
        bar.showsList(true)
        list.isHidden = false
        host.searchListShown(true)
        showListAgain(scrollingToCurrent: true)
    }

    /// The list goes and the log shows where the steps stand; true when it was showing.
    @discardableResult
    func hideList() -> Bool {
        guard listShown else {
            return false
        }
        takeListAway()
        return true
    }

    /// The list goes, the log shows, and the button offers the list again.
    private func takeListAway() {
        bar.showsList(false)
        guard listShown else {
            return
        }
        listShown = false
        list.isHidden = true
        host?.searchListShown(false)
    }

    /// VoiceOver's escape: the list goes first, and the button that brings it back holds the focus; false while the
    /// list does not show, so the escape goes on as it did.
    private func escapeList() -> Bool {
        guard hideList() else {
            return false
        }
        UIAccessibilityPostNotification(UIAccessibilityLayoutChangedNotification, bar.listButton)
        return true
    }

    /// The list, while it shows, lists what the query finds now: a new query from the row the steps stand at.
    private func showListAgain(scrollingToCurrent: Bool = false) {
        guard listShown else {
            return
        }
        let query = listed?.query
        let newQuery = query != listedQueryShown
        listedQueryShown = query
        list.reload(count: listed?.indices.count ?? 0, query: query ?? "", current: listCurrent(),
                    scrollingToCurrent: scrollingToCurrent || newQuery)
    }

    /// The listed messages are those of the conversation now: the places of the list point at them.
    private func listedIsCurrent(_ listed: Found, of host: ChatSearchStepperHost) -> Bool {
        return listed.messages == ChatSearchStepper.marker(of: host.searchMessages)
    }

    /// The row the steps stand at among those listed; nil while the list is not what the steps count.
    private func listCurrent() -> Int? {
        guard let host = host, let listed = listed, listedIsCurrent(listed, of: host), let found = found,
              found.query == listed.query, found.messages == listed.messages else {
            return nil
        }
        return steps.current
    }

    /// The row of the list at `place`: who wrote its message, the moment its bubble shows (as the list of chats writes
    /// the time of a row), and the words it is found by; nil while the messages changed under the list. KHANDAQ (task
    /// 48): the words of its message are taken as the row shows, as its bubble takes them.
    private func listRow(at place: Int) -> ChatSearchList.Row? {
        guard let host = host, let listed = listed, listedIsCurrent(listed, of: host), place >= 0,
              place < listed.indices.count, let message = host.searchMessages.object(at: listed.indices[place]),
              !message.isInvalidated else {
            return nil
        }
        let author = host.searchAuthor(of: message)
        let time = ChatListContent.timeText(for: message.shownDate(), timeFormatter: timeFormatter,
                                            dateFormatter: dateFormatter)
        return ChatSearchList.Row(name: author.name, tile: author.tile, photo: author.photo, time: time,
                                  words: MessageSearchHighlighter.searchedWords(of: message))
    }

    /// A tap on the row at `place`: the list goes, the steps stand at its message, and the log brings it up and it
    /// glows, as a step does. A row of a query still being looked through, or of messages since changed, is no step.
    private func goTo(listPlace place: Int) {
        guard let host = host, let listed = listed, listedIsCurrent(listed, of: host), let found = found,
              found.query == listed.query, found.messages == listed.messages, place >= 0,
              place < listed.indices.count, let message = host.searchMessages.object(at: listed.indices[place]) else {
            return
        }
        takeListAway()
        go(to: message, at: listed.indices[place], of: host, movesFocus: true)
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
/// buttons up to an older match and down to a newer one at the end where the thumb is. KHANDAQ (inbox #181): at its
/// start, before the counter, the button that shows what the search found as a list (Show as list) or takes the list
/// away (Show in chat).
final class ChatSearchStepperBar: UIView {
    let listButton = AirIconButton(icon: "list", label: String(localized: "chat_search_show_list"))
    let counterLabel = UILabel()
    let olderButton = AirIconButton(icon: "chevron-down", label: String(localized: "chat_search_older"))
    let newerButton = AirIconButton(icon: "chevron-down", label: String(localized: "chat_search_newer"))
    var onOlder: (() -> Void)?
    var onNewer: (() -> Void)?
    var onList: (() -> Void)?
    /// VoiceOver's escape on the bar; true when it was handled (the list taken away).
    var onEscape: (() -> Bool)?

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

        // KHANDAQ (inbox #181): the kit's list glyph in the second ink on its 44 point target, 4 from the start.
        listButton.accessibilityIdentifier = "chat.search.list.toggle"
        listButton.addTarget(self, action: #selector(ChatSearchStepperBar.listTapped), for: .touchUpInside)
        addSubview(listButton)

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
        listButton.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x4)
            $0.centerY.equalToSuperview()
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x4)
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x4)
        }
        counterLabel.snp.makeConstraints {
            $0.leading.equalTo(listButton.snp.trailing).offset(KQSpace.x4)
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

    /// KHANDAQ (inbox #181): the button says what a tap does: the list (its glyph) while the log shows, the log (the
    /// kit's message-square) while the list does.
    func showsList(_ shown: Bool) {
        listButton.setIcon(shown ? "message-square" : "list")
        listButton.accessibilityLabel = shown
            ? String(localized: "chat_search_show_chat") : String(localized: "chat_search_show_list")
        // The name the glyph shows large at the accessibility text sizes, as VoiceOver hears it.
        listButton.largeContentTitle = listButton.accessibilityLabel
    }

    override func accessibilityPerformEscape() -> Bool {
        return onEscape?() ?? false
    }

    @objc private func listTapped() {
        onList?()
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

/// KHANDAQ (inbox #181, 21.12.2026; design/DESIGN.md, "The list of what a search found"; Android's ChatSearchList): the
/// messages a search in a conversation found, as a list in the place of the log, the newest first, on `surface`. A row
/// is the kit's row of a message found, as the search of the list of chats draws one (AirMessageCell): the tile and the
/// name of who wrote it, the moment its bubble shows, and one line of the words it is found by (ChatSearchLine), each
/// place of the query in the kit's mark. The row the steps stand at is on `selected`. A tap on a row hands its place to
/// the search (ChatSearchStepper), which takes the list away and shows the message in the log.
final class ChatSearchList: UIView, UITableViewDataSource, UITableViewDelegate {
    /// What a row shows: who wrote the message, when its bubble says it was, and the words it is found by.
    struct Row {
        let name: String
        let tile: AirTileView.Style
        let photo: UIImage?
        let time: String
        let words: String?
    }

    let table = UITableView(frame: .zero, style: .plain)
    /// The row at a place of the list, made as it comes into view; nil while the messages changed under the list.
    var row: ((Int) -> Row?)?
    /// A tap on a row, by its place.
    var onTap: ((Int) -> Void)?
    /// VoiceOver's escape in the list; true when it was handled (the list taken away).
    var onEscape: (() -> Bool)?

    /// The rows, the query they mark and the row the steps stand at.
    private(set) var count = 0
    private(set) var query = ""
    private(set) var current: Int?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isHidden = true
        backgroundColor = KQColor.surface
        accessibilityIdentifier = "chat.search.list"

        table.dataSource = self
        table.delegate = self
        table.backgroundColor = KQColor.surface
        table.separatorStyle = .none
        table.rowHeight = UITableViewAutomaticDimension
        table.estimatedRowHeight = KQSize.rowPhone
        // 4 over the first row and under the last, as Android's list: the rows scroll through it.
        table.contentInsetAdjustmentBehavior = .never
        table.contentInset = UIEdgeInsets(top: KQSpace.x4, left: 0, bottom: KQSpace.x4, right: 0)
        // As the log in its place: a drag puts the keyboard away with the finger.
        table.keyboardDismissMode = .interactive
        table.accessibilityIdentifier = "chat.search.list.rows"
        table.register(AirMessageCell.self, forCellReuseIdentifier: AirMessageCell.reuseIdentifier)
        addSubview(table)
        table.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The list stands in the place of `log`, over it at the front of `view`, laid out for its first rows. It is there
    /// only while it shows: a screen whose log shows has no other table in it.
    func place(over log: UIView?, in view: UIView) {
        guard let log = log else {
            return
        }
        view.addSubview(self)
        snp.remakeConstraints {
            $0.edges.equalTo(log)
        }
        view.layoutIfNeeded()
    }

    /// Lists `count` rows found by `query`, `current` the row the steps stand at; `scrollingToCurrent` brings that row
    /// into view (the first when none), as the list opens and as a new query lists anew.
    func reload(count: Int, query: String, current: Int?, scrollingToCurrent: Bool) {
        self.count = max(0, count)
        self.query = query
        self.current = current.flatMap { $0 >= 0 && $0 < self.count ? $0 : nil }
        table.reloadData()
        guard scrollingToCurrent else {
            return
        }
        table.layoutIfNeeded()
        table.setContentOffset(CGPoint(x: 0, y: -table.contentInset.top), animated: false)
        if let current = self.current, current > 0 {
            table.scrollToRow(at: IndexPath(row: current, section: 0), at: .middle, animated: false)
        }
    }

    /// The steps stand at another row: only the rows that change are drawn again.
    func markCurrent(_ current: Int?) {
        let next = current.flatMap { $0 >= 0 && $0 < count ? $0 : nil }
        guard next != self.current else {
            return
        }
        let changed = [self.current, next].compactMap { $0 }.map { IndexPath(row: $0, section: 0) }
        self.current = next
        let shown = Set(table.indexPathsForVisibleRows ?? [])
        let redraw = changed.filter { shown.contains($0) }
        guard !redraw.isEmpty else {
            return
        }
        UIView.performWithoutAnimation {
            table.reloadRows(at: redraw, with: .none)
        }
    }

    override func accessibilityPerformEscape() -> Bool {
        return onEscape?() ?? false
    }

    // MARK: - UITableViewDataSource

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: AirMessageCell.reuseIdentifier, for: indexPath)
        guard let row = row?(indexPath.row) else {
            // The messages changed under the list: the row waits for the list of the new answer, which comes next.
            let waiting = Row(name: "", tile: .unconfirmed, photo: nil, time: "", words: nil)
            (cell as? AirMessageCell)?.configure(found: waiting, line: ChatSearchLine(words: nil, places: nil),
                                                 current: false)
            return cell
        }
        let line = ChatSearchLine(words: row.words,
                                  places: row.words.flatMap { MessageSearchHighlighter.places(of: query, in: $0) })
        (cell as? AirMessageCell)?.configure(found: row, line: line, current: indexPath.row == current)
        return cell
    }

    // MARK: - UITableViewDelegate

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: false)
        onTap?(indexPath.row)
    }
}
