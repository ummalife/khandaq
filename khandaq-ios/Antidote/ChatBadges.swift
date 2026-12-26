// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (task 19 B, 04.12.2026): the marks of the chat list, docs/DESIGN-chatlist-badges.md. A new reaction of someone
/// else to a message of ours, or an unread mention of us in a group, from the moment it came until its message is seen
/// on this device. objcTox writes them (OCTChatBadge, by the rules of OCTChatBadgeRules) where it stores the reaction or
/// the message; the book below keeps a summary of each chat in memory, so a row of the list is drawn without a query.
struct ChatBadgeMark: Equatable {
    enum Kind: Int {
        case reaction = 1
        case mention = 2
    }

    let kind: Kind
    /// The uniqueIdentifier of the message.
    let message: String
    /// Who reacted, or who wrote the mention: their key.
    let actor: String
    /// The emoji of a reaction; empty for a mention.
    let emoji: String
    /// The place of the message in the log: the first in the log leads.
    let order: TimeInterval
    /// When the mark came: the newest reaction gives the emoji of the row.
    let came: TimeInterval
}

/// What a row and the jump buttons of a chat show (`state()` of the reference).
struct ChatBadgeSummary: Equatable {
    /// New reactions, one per person and message.
    var reactions = 0
    /// The messages that have them.
    var reactedMessages = 0
    /// The emoji of the newest.
    var reactionEmoji: String?
    /// The first message with a new reaction in the log.
    var reactionTarget: String?
    var mentions = 0
    /// The first unread mention in the log.
    var mentionTarget: String?

    var isEmpty: Bool {
        return reactions == 0 && mentions == 0
    }
}

/// The marks of one chat, in the order they came; pure.
struct ChatBadges: Equatable {
    private(set) var marks: [ChatBadgeMark] = []

    init(marks: [ChatBadgeMark] = []) {
        self.marks = marks
    }

    /// §2.1: the reaction of `actor` to `message` becomes `emoji`; nil takes the mark away (a reaction taken back, or one
    /// that does not count, OCTChatBadgeRules).
    mutating func setReaction(message: String, order: TimeInterval, actor: String, emoji: String?, came: TimeInterval) {
        marks.removeAll { $0.kind == .reaction && $0.message == message && $0.actor == actor }
        if let emoji = emoji, !emoji.isEmpty {
            marks.append(ChatBadgeMark(kind: .reaction, message: message, actor: actor, emoji: emoji, order: order, came: came))
        }
    }

    /// §2.2: one mention mark per message.
    mutating func addMention(message: String, order: TimeInterval, author: String, came: TimeInterval) {
        guard !marks.contains(where: { $0.kind == .mention && $0.message == message }) else {
            return
        }
        marks.append(ChatBadgeMark(kind: .mention, message: message, actor: author, emoji: "", order: order, came: came))
    }

    /// §2.3: seen, or gone from the log.
    mutating func drop(messages: Set<String>) {
        marks.removeAll { messages.contains($0.message) }
    }

    /// §2.3: a key blocked.
    mutating func drop(actor: String) {
        marks.removeAll { $0.actor.caseInsensitiveCompare(actor) == .orderedSame }
    }

    /// Mark all as read of one jump button (D4).
    mutating func drop(kind: ChatBadgeMark.Kind) {
        marks.removeAll { $0.kind == kind }
    }

    mutating func clear() {
        marks.removeAll()
    }

    func hasMark(on message: String) -> Bool {
        return marks.contains { $0.message == message }
    }

    /// The messages that hold a mark of `kind`, first in the log first.
    func messages(of kind: ChatBadgeMark.Kind) -> [String] {
        var seen = Set<String>()
        var first: [(order: TimeInterval, message: String)] = []
        for mark in marks where mark.kind == kind && !seen.contains(mark.message) {
            seen.insert(mark.message)
            first.append((mark.order, mark.message))
        }
        return first.sorted { $0.order < $1.order }.map { $0.message }
    }

    var summary: ChatBadgeSummary {
        var summary = ChatBadgeSummary()
        var reacted = Set<String>()
        var newest: ChatBadgeMark?
        var firstReaction: ChatBadgeMark?
        var firstMention: ChatBadgeMark?
        for mark in marks {
            switch mark.kind {
                case .reaction:
                    summary.reactions += 1
                    reacted.insert(mark.message)
                    if newest == nil || mark.came >= newest!.came {
                        newest = mark
                    }
                    if firstReaction == nil || mark.order < firstReaction!.order {
                        firstReaction = mark
                    }
                case .mention:
                    summary.mentions += 1
                    if firstMention == nil || mark.order < firstMention!.order {
                        firstMention = mark
                    }
            }
        }
        summary.reactedMessages = reacted.count
        summary.reactionEmoji = newest?.emoji
        summary.reactionTarget = firstReaction?.message
        summary.mentionTarget = firstMention?.message
        return summary
    }
}

/// The rules of the row and the log (`is_seen()`, `flags()`, `open_at()` of the reference); pure.
enum ChatBadgeRows {
    enum Flag: String {
        case transit
        case reaction
        case mention
        case unread
        case pin
    }

    enum OpenAt: Equatable {
        /// The unread line, as before (MSG-16).
        case unread
        case mention(String)
        case reaction(String)
        case end
    }

    /// §1: seen while the chat is on the screen and at least half of the row, or of the log when the row is taller than
    /// the log, stands in the visible part of the log.
    static func rowSeen(rowTop: CGFloat, rowBottom: CGFloat, viewTop: CGFloat, viewBottom: CGFloat, onScreen: Bool) -> Bool {
        guard onScreen, rowBottom > rowTop, viewBottom > viewTop else {
            return false
        }
        let inside = min(rowBottom, viewBottom) - max(rowTop, viewTop)
        return inside * 2 >= min(rowBottom - rowTop, viewBottom - viewTop)
    }

    /// §3: the flags at the end of the second line, from the start edge; the pin only where no mark and no count stand
    /// (D7). A muted chat shows the same.
    static func flags(transit: Int, reactions: Int, mentions: Int, unread: Int, pinned: Bool) -> [Flag] {
        var flags: [Flag] = []
        if transit > 0 {
            flags.append(.transit)
        }
        if reactions > 0 {
            flags.append(.reaction)
        }
        if mentions > 0 {
            flags.append(.mention)
        }
        if unread > 0 {
            flags.append(.unread)
        }
        if pinned && reactions <= 0 && mentions <= 0 && unread <= 0 {
            flags.append(.pin)
        }
        return flags
    }

    /// §4 (D1): where a chat opened from its row stands.
    static func openAt(unread: Int, mentionTarget: String?, reactionTarget: String?) -> OpenAt {
        if unread > 0 {
            return .unread
        }
        if let target = mentionTarget, !target.isEmpty {
            return .mention(target)
        }
        if let target = reactionTarget, !target.isEmpty {
            return .reaction(target)
        }
        return .end
    }

    /// §4: the chat of `entry`, opened from its row, goes to the message of `openAt` once it shows (the way a found
    /// message is reached, GlobalSearchScrollTarget); the unread line and the end need nothing.
    static func pendOpen(of entry: AirEntry, chatId: String) {
        switch openAt(unread: entry.unreadCount, mentionTarget: entry.mentionTarget, reactionTarget: entry.reactionTarget) {
            case .mention(let message), .reaction(let message):
                GlobalSearchScrollTarget.pending = (chatId, message)
            case .unread, .end:
                break
        }
    }

    /// Whether the words of a group message name one of our keys in its mention block, or reply to a message of ours by
    /// the tail of the key its reply head carries (D2). The name is never asked: by key only (GRP-15).
    static func text(_ text: String, namesOneOf ourKeys: [String]) -> Bool {
        let keys = ourKeys.map { $0.uppercased() }.filter { !$0.isEmpty }
        guard !keys.isEmpty else {
            return false
        }
        let parsed = GroupMentionHelper.parse(text)
        for mention in parsed.mentions where !mention.pubkey.isEmpty {
            if keys.contains(mention.pubkey.uppercased()) {
                return true
            }
        }
        if let tail = parsed.reply?.senderPubkeyTail.uppercased(), tail.count >= 8 {
            return keys.contains { $0.hasSuffix(tail) }
        }
        return false
    }
}

/// The marks of every chat of the profile, read from Realm into memory and kept up to date by its notifications; the
/// list and the conversations read a chat's summary from here.
final class ChatBadgeBook {
    /// Posted on the main thread when a summary changed; userInfo has none.
    static let didChange = Notification.Name("ChatBadgeBook.didChange")

    private static weak var lastObjects: OCTSubmanagerObjects?
    private static var last: ChatBadgeBook?

    /// The book of the profile `objects` belongs to.
    static func of(_ objects: OCTSubmanagerObjects) -> ChatBadgeBook {
        if let book = last, lastObjects === objects {
            return book
        }
        let book = ChatBadgeBook(objects: objects)
        last = book
        lastObjects = objects
        return book
    }

    /// A logout, another profile, the profile deleted: the book lets go of its Realm.
    static func forget() {
        last = nil
        lastObjects = nil
    }

    /// Whether this device blocks a key (§2.1.5, §2.2): the block list of the app; tests put their own. KHANDAQ (GRP-09,
    /// docs/DESIGN-group-mentions-hidden.md 3.3 rule 2): a member whose messages are hidden here makes no mark either.
    static var blockedKey: (String) -> Bool = { key in
        return AirLocalStore.shared.isBlocked(publicKey: key) || AirHiddenMembers.isHidden(key)
    }

    /// The rules objcTox asks when it stores a reaction or a group message (OCTChatBadgeRules): set once.
    static func installRules() {
        if OCTChatBadgeRules.namesUs == nil {
            OCTChatBadgeRules.namesUs = { text, ourKeys in
                return ChatBadgeRows.text(text, namesOneOf: ourKeys)
            }
        }
        if OCTChatBadgeRules.isBlocked == nil {
            OCTChatBadgeRules.isBlocked = { key in
                return ChatBadgeBook.blockedKey(key)
            }
        }
    }

    private weak var objects: OCTSubmanagerObjects?
    private let results: Results<OCTChatBadge>
    private var token: RLMNotificationToken?
    private var blockObserver: NSObjectProtocol?
    private(set) var chats: [String: ChatBadges] = [:]
    private var summaries: [String: ChatBadgeSummary] = [:]

    init(objects: OCTSubmanagerObjects) {
        ChatBadgeBook.installRules()
        self.objects = objects
        results = Results<OCTChatBadge>(results: objects.objects(for: .chatBadge, predicate: nil))
            .sortedResultsUsingProperty("cameDateInterval", ascending: true)
        reload()
        token = results.addNotificationBlock { [weak self] _ in
            self?.reload()
        }
        // §2.3: a key blocked takes its marks in every chat; KHANDAQ (GRP-09): and a member hidden, theirs in the group.
        blockObserver = NotificationCenter.default.addObserver(forName: .airLocalStoreDidChange, object: AirLocalStore.shared,
                                                               queue: .main) { [weak self] _ in
            (AirLocalStore.shared.blockedKeys + AirLocalStore.shared.hiddenMemberKeys).forEach { self?.dropMarks(of: $0) }
        }
    }

    deinit {
        token?.invalidate()
        if let observer = blockObserver {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    /// Reads the marks again (the start, every change Realm tells of): one pass over the marks, none over the messages.
    func reload() {
        var next: [String: ChatBadges] = [:]
        for index in 0..<results.count {
            let row = results[index]
            guard !row.isInvalidated, let kind = ChatBadgeMark.Kind(rawValue: row.kind) else {
                continue
            }
            var badges = next[row.chatUniqueIdentifier] ?? ChatBadges()
            switch kind {
                case .reaction:
                    badges.setReaction(message: row.messageUniqueIdentifier, order: row.messageOrder, actor: row.actor,
                                       emoji: row.emoji, came: row.cameDateInterval)
                case .mention:
                    badges.addMention(message: row.messageUniqueIdentifier, order: row.messageOrder, author: row.actor,
                                      came: row.cameDateInterval)
            }
            next[row.chatUniqueIdentifier] = badges
        }
        apply(next)
    }

    func summary(of chatId: String) -> ChatBadgeSummary {
        return summaries[chatId] ?? ChatBadgeSummary()
    }

    func badges(of chatId: String) -> ChatBadges {
        return chats[chatId] ?? ChatBadges()
    }

    /// The marks of the row (§3); the summary only, from memory.
    func show(on entry: inout AirEntry) {
        let summary = self.summary(of: entry.id)
        entry.reactionCount = summary.reactions
        entry.reactionEmoji = summary.reactionEmoji
        entry.reactionTarget = summary.reactionTarget
        entry.mentionCount = summary.mentions
        entry.mentionTarget = summary.mentionTarget
    }

    /// §1: the messages of `chatId` seen on the screen leave the marks; the others are not written.
    func seen(messages: [String], in chatId: String) {
        guard var badges = chats[chatId] else {
            return
        }
        let marked = messages.filter { badges.hasMark(on: $0) }
        guard !marked.isEmpty else {
            return
        }
        badges.drop(messages: Set(marked))
        var next = chats
        next[chatId] = badges
        apply(next)
        objects?.removeChatBadgesInChat(withUniqueIdentifier: chatId, messageUniqueIdentifiers: marked, kind: 0)
    }

    /// §2.3: the marks of `actor`, reactions and mentions, in every chat.
    func dropMarks(of actor: String) {
        guard !actor.isEmpty else {
            return
        }
        var next = chats
        var changed = false
        for (chatId, badges) in chats where badges.marks.contains(where: { $0.actor.caseInsensitiveCompare(actor) == .orderedSame }) {
            var kept = badges
            kept.drop(actor: actor)
            next[chatId] = kept
            changed = true
        }
        guard changed else {
            return
        }
        apply(next)
        objects?.removeChatBadges(ofActor: actor.uppercased())
    }

    /// Mark all as read of a jump button (D4): the marks of one kind of the chat.
    func markAllRead(_ kind: ChatBadgeMark.Kind, in chatId: String) {
        guard var badges = chats[chatId], !badges.messages(of: kind).isEmpty else {
            return
        }
        badges.drop(kind: kind)
        var next = chats
        next[chatId] = badges
        apply(next)
        objects?.removeChatBadgesInChat(withUniqueIdentifier: chatId, messageUniqueIdentifiers: nil, kind: kind.rawValue)
    }

    /// KHANDAQ (GRP-16 stage 3, rule 46): Mark all as read on a place of a group with topics: the marks of `kind` of
    /// the messages of that place alone.
    func markAllRead(_ kind: ChatBadgeMark.Kind, in chatId: String, messages: [String]) {
        let wanted = Set(messages)
        guard let badges = chats[chatId], !wanted.isEmpty,
              badges.marks.contains(where: { $0.kind == kind && wanted.contains($0.message) }) else {
            return
        }
        var next = chats
        next[chatId] = ChatBadges(marks: badges.marks.filter { !($0.kind == kind && wanted.contains($0.message)) })
        apply(next)
        objects?.removeChatBadgesInChat(withUniqueIdentifier: chatId, messageUniqueIdentifiers: Array(wanted),
                                        kind: kind.rawValue)
    }

    private func apply(_ next: [String: ChatBadges]) {
        var nextSummaries: [String: ChatBadgeSummary] = [:]
        var nextChats: [String: ChatBadges] = [:]
        for (chatId, badges) in next where !badges.marks.isEmpty {
            nextChats[chatId] = badges
            nextSummaries[chatId] = badges.summary
        }
        let changed = nextSummaries != summaries || nextChats != chats
        chats = nextChats
        summaries = nextSummaries
        if changed {
            NotificationCenter.default.post(name: ChatBadgeBook.didChange, object: self)
        }
    }
}
