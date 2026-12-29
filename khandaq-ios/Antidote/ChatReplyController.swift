// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

protocol ChatReplySwipeDelegate: class {
    /// Whether the message of the row can be answered now (a text or a file, while not choosing
    /// messages, where you may write); the swipe to reply does not start otherwise.
    func chatCellCanReply(_ cell: ChatMovableDateCell) -> Bool
    func chatCellDidRequestReply(_ cell: ChatMovableDateCell)
}

/// KHANDAQ (28.11.2026): an entry that shows the quote of the message it answers: a text reply, or a file sent as one
/// (OCTMessageFile.replyHeader), with the same look, the same tap to the message and the same deleted form.
protocol ChatReplyQuoting: AnyObject {
    var replyMeta: MessageReplyHelper.ReplyMeta? { get set }
    var onReplyQuoteTap: (() -> Void)? { get set }
}

extension ChatBaseTextCellModel: ChatReplyQuoting {}
extension ChatGenericFileCellModel: ChatReplyQuoting {}

/// Shared reply state + preview bar for chat screens.
final class ChatReplyController {
    /// KHANDAQ (0.2.56): you in the chat a reply goes to, for the header of a reply to your own message.
    struct OwnAuthor {
        /// Your name as the others in the chat see it.
        var name: String?
        /// Your public key in a 1:1 chat; in a group your key there (NGC keys are per group), as Android and the
        /// desktop name you in a reply (28.11.2026, the tap on a quote). nil while it is not known.
        var publicKey: String?
    }

    /// KHANDAQ (APP-13 i20, docs/SPOKEN.md section 4): where the message brought up takes VoiceOver's focus; the tests
    /// listen here, and say whether VoiceOver runs.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }
    static var voiceOverRunning: () -> Bool = {
        return UIAccessibilityIsVoiceOverRunning()
    }

    private(set) var pendingMeta: MessageReplyHelper.ReplyMeta?
    let previewView = ChatReplyPreviewView()
    /// KHANDAQ (28.11.2026): the bar says "Editing" while a message of yours is edited in the field
    /// (ChatMessageEditor). A reply chosen before waits under it and comes back after the edit.
    private(set) var isShowingEditing = false
    /// The cross of the bar while it says "Editing": the edit is cancelled.
    var onCloseEditing: (() -> Void)?

    func install(in hostView: UIView, above inputView: UIView, theme: Theme) {
        hostView.addSubview(previewView)
        previewView.apply(theme: theme)
        previewView.snp.makeConstraints {
            $0.leading.trailing.equalTo(hostView)
            $0.bottom.equalTo(inputView.snp.top)
        }
        previewView.onCancel = { [weak self] in
            guard let self = self else {
                return
            }
            if self.isShowingEditing {
                self.onCloseEditing?()
            }
            else {
                self.clear()
            }
        }
        previewView.hidePreview()
    }

    func clear() {
        pendingMeta = nil
        if !isShowingEditing {
            previewView.hidePreview()
        }
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6; the audit of MSG-34, 2l): the message the bar replies to
    /// went at its end (its row among `identifiers`): the bar goes, the words in the field stay.
    func targetsGone(_ identifiers: [String]) {
        guard let meta = pendingMeta, meta.localMessageId != 0,
              identifiers.contains(where: { MessageReplyHelper.stableLocalId($0) == meta.localMessageId }) else {
            return
        }
        clear()
    }

    /// KHANDAQ (28.11.2026): the bar over the field says "Editing" with `excerpt`, the words of the edited message.
    func showEditing(excerpt: String, theme: Theme) {
        isShowingEditing = true
        previewView.showEditing(excerpt: excerpt, theme: theme)
    }

    /// The edit is over: the reply chosen before it comes back to the bar, or the bar goes.
    func hideEditing(theme: Theme) {
        guard isShowingEditing else {
            return
        }
        isShowingEditing = false
        if let meta = pendingMeta {
            previewView.show(meta: meta, theme: theme)
        }
        else {
            previewView.hidePreview()
        }
    }

    /// KHANDAQ (28.11.2026): a reply that did not go comes back to the bar, its words back in the field ("Edit" of a
    /// text the network refused).
    func resumeReply(_ meta: MessageReplyHelper.ReplyMeta, theme: Theme) {
        if isShowingEditing {
            onCloseEditing?()
            isShowingEditing = false
        }
        // KHANDAQ (02.12.2026, inbox #115): as a kept reply goes out (restoredMeta).
        let sent = ReplyHeads.sentHead(meta)
        pendingMeta = sent
        previewView.show(meta: sent, theme: theme)
    }

    /// KHANDAQ (28.11.2026): the reply a file sent now carries, a voice note, a photo, a video or a document sent with
    /// the bar open: the header of the reply with an empty body (MessageReplyHelper.encode), as objcTox sends it
    /// beside the file (packets 191 and 0x45). The bar closes, so a caption sent with the file goes without it. nil
    /// while no reply is chosen, and while a message is edited.
    func takeFileReplyHeader() -> String? {
        guard !isShowingEditing, let meta = pendingMeta, let header = ChatReplyController.fileReplyHeader(for: meta) else {
            return nil
        }
        clear()
        return header
    }

    /// KHANDAQ (review of PR #283): the header of a file's reply, its quote shortened until objcTox takes the header
    /// (OCTMessageFile.isReplyHeader). encode keeps 200 characters of the quote, not bytes: a voice note answering 200
    /// flags or thumbs with a skin tone, 8 bytes each, had a header over the 1300 bytes of its packet, and went without
    /// its quote once the bar had closed. nil when no quote makes one.
    static func fileReplyHeader(for meta: MessageReplyHelper.ReplyMeta) -> String? {
        var shortened = meta
        var limit = MessageReplyHelper.previewForDisplay(meta.previewText, maxLen: 200).count
        while true {
            let header = MessageReplyHelper.encode(shortened, bodyText: "")
            if OCTMessageFile.isReplyHeader(header) {
                return header
            }
            guard !shortened.previewText.isEmpty else {
                return nil
            }
            // previewForDisplay ends a quote it cuts with "…", and cuts none below two characters.
            limit -= 1
            shortened.previewText = limit > 1 ? MessageReplyHelper.previewForDisplay(meta.previewText, maxLen: limit) : ""
        }
    }

    // KHANDAQ (#121): persist the pending reply per-chat so a reply selected, then abandoned by leaving
    // the chat without sending, survives re-entry (the controller — and its in-memory pendingMeta — is
    // gone on exit). Mirrors how the draft text is persisted on the chat.
    private static func persistKey(forChatId chatId: String) -> String {
        return "khandaqPendingReply_\(chatId)"
    }

    func savePending(forChatId chatId: String) {
        let key = ChatReplyController.persistKey(forChatId: chatId)
        guard let meta = pendingMeta, let data = try? JSONEncoder().encode(meta) else {
            SpaceDefaults.removeObject(forKey: key)
            return
        }
        SpaceDefaults.set(data, forKey: key)
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 50): forgets the reply kept for `chatId` (savePending) in
    /// `defaults`: a topic's goes with its group.
    static func forgetPending(forChatId chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) {
        defaults.removeObject(forKey: persistKey(forChatId: chatId))
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 57 and 58): keeps `meta` as the reply begun of `chatId` in
    /// `defaults`, as savePending keeps the bar's; none for nil. The feed keeps its reply with its text, in the draft
    /// of the place it saves to (ForumTopicFeedDraft).
    static func keepPending(_ meta: MessageReplyHelper.ReplyMeta?, forChatId chatId: String,
                            in defaults: ProfileKeyValues = SpaceDefaults.current) {
        guard let meta = meta, let data = try? JSONEncoder().encode(meta) else {
            forgetPending(forChatId: chatId, in: defaults)
            return
        }
        defaults.set(data, forKey: persistKey(forChatId: chatId))
    }

    func restorePending(forChatId chatId: String, theme: Theme) {
        guard pendingMeta == nil else {
            return
        }
        let key = ChatReplyController.persistKey(forChatId: chatId)
        guard let data = SpaceDefaults.data(forKey: key),
              let meta = ChatReplyController.restoredMeta(from: data) else {
            return
        }
        pendingMeta = meta
        previewView.show(meta: meta, theme: theme)
    }

    func composeOutgoingText(_ userText: String) -> String {
        let encoded = MessageReplyHelper.encode(pendingMeta, bodyText: userText)
        clear()
        return encoded
    }

    /// KHANDAQ (inbox #109, MSG-20, design/DESIGN.md "Replies, forwards, reactions"): the caption the log shows under a
    /// picture, a photo or a video: the text under it, or its album's under any item of an album; nil for none. The
    /// screen sets it. A reply to the picture quotes those words, and a quote of them names the picture
    /// (ReplyTargetMatcher.find), as on Android and the desktop: a reply to a photo with a caption said "Photo".
    var captionOf: ((OCTMessageAbstract) -> OCTMessageAbstract?)?

    /// `withholdsAuthor`: the message is a relayed entry of a group whose author nobody confirmed (replyMeta).
    /// KHANDAQ (media albums, DESIGN-media-albums.md 5.1): `quoting`, the words the quote says instead of those of
    /// `message`: an album's caption, or "Album: 5 photos", over a reply to its item 0. Without them a picture says the
    /// words of its caption (captionOf); the id, the time and the author stay the picture's.
    func startReply(to message: OCTMessageAbstract,
                    submanagerObjects: OCTSubmanagerObjects,
                    own: OwnAuthor,
                    theme: Theme,
                    withholdsAuthor: Bool = false,
                    quoting: String? = nil) {
        let friend = { (uniqueIdentifier: String) in
            submanagerObjects.object(withUniqueIdentifier: uniqueIdentifier, for: .friend) as? OCTFriend
        }
        guard var meta = ChatReplyController.replyMeta(for: message, own: own, friend: friend,
                                                       withholdsAuthor: withholdsAuthor) else {
            return
        }
        if let quoting = quoting ?? captionWords(of: message), !quoting.isEmpty {
            meta.previewText = quoting
        }

        // KHANDAQ (28.11.2026): a reply chosen while a message is edited ends the edit, as in other messengers.
        if isShowingEditing {
            onCloseEditing?()
            isShowingEditing = false
        }
        pendingMeta = meta
        previewView.show(meta: meta, theme: theme)
    }

    /// The words a reply to `message`, a picture, quotes of the caption the log shows under it: those a reply to the
    /// caption itself quotes. Nil for a message that is no picture, and for a picture without a caption.
    func captionWords(of message: OCTMessageAbstract) -> String? {
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): nor a caption that came in the fields of its file's BEGIN, which
        // went only to the members the file went to: the picture is quoted by its label.
        guard !message.isInvalidated, message.messageFile != nil,
              let caption = captionOf?(message), !caption.isInvalidated, !BeginCaptionRows.isRow(caption) else {
            return nil
        }
        // KHANDAQ (15.12.2026, inbox #171): of the line of a forwarded picture or album, the words under it.
        return MessageReplyHelper.previewText(for: caption).map {
            ForwardHeaders.lineWords($0).trimmingCharacters(in: .whitespacesAndNewlines)
        }
    }

    /// The reply to `message`: the header it puts before the text, and how the bar names the author.
    /// `friend` finds the contact who wrote a message by the contact's unique identifier. `withholdsAuthor`: the
    /// message is a relayed entry of a group whose author nobody confirmed (isGroupMessageAttributable), which the
    /// reply names as nobody.
    static func replyMeta(for message: OCTMessageAbstract,
                          own: OwnAuthor,
                          friend: (String) -> OCTFriend?,
                          withholdsAuthor: Bool = false) -> MessageReplyHelper.ReplyMeta? {
        guard let preview = MessageReplyHelper.previewText(for: message) else {
            return nil
        }

        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = MessageReplyHelper.stableLocalId(message.uniqueIdentifier)
        // KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): the moment its bubble shows, when a text of a person
        // says it was sent: the device of its author finds the message by it. It carried when the text came here.
        // KHANDAQ (MSG-47, version 11): a text of a person by the second its trailer says, though its bubble shows a
        // moment at most 2 s before it came, as a text that stands where it came does (objcTox replyDateInterval).
        meta.sortTimestampMs = Int64(message.replyDateInterval() * 1000)
        meta.previewText = preview
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): the topic the message stands in, which the reply goes
        // into; none for General.
        meta.quotedTopic = message.forumTopic.flatMap { OCTForumTopicRules.isTopicId($0) ? $0 : nil }

        // KHANDAQ (02.12.2026, inbox #115): the head carries the key of the author and the name they gave themselves,
        // cleaned (ReplyHeads.carriedName): never the alias they have here, the label of their key, a word for nobody
        // ("Unknown") or a word for us. Both are empty when nobody confirmed the author.
        if message.isOutgoing() {
            // KHANDAQ (0.2.56): the header travels, and every client shows the name it carries (Android
            // and the desktop as well), so it names you as the others know you. "You" there named the
            // reader on the other side. Only the bar above your field says "You".
            meta.senderName = ReplyHeads.carriedName(own.name)
            meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(own.publicKey)
            meta.localSenderName = String(localized: "chat_reply_self_name")
        }
        else if withholdsAuthor {
            // KHANDAQ (inbox #65, 29.11): the entry shows "Author not confirmed", and its reply named the author it
            // claims: the header travels and every client shows the name it carries, so that name went out under a
            // reply of yours. Its key neither: a quote with it named that author on the other clients.
            meta.senderPubkeyTail = ""
            meta.senderName = ""
        }
        else if let senderId = message.senderUniqueIdentifier, let author = friend(senderId) {
            meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(author.publicKey)
            // Their own name, as every screen cleans it (a default name such as "Khandaq" is none).
            meta.senderName = ReplyHeads.carriedName(NameDisplay.contactCleanName(nickname: nil, name: author.name,
                                                                                  publicKey: author.publicKey))
        }
        else {
            // KHANDAQ (28.11.2026, the tap on a quote): a member of a group by the tail of the key the entry kept of
            // them in that group, as Android and the desktop name them; "" when it kept none. The tail was left out,
            // and their quotes of the reply found the message by its time only.
            meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(AirGroupTranscript.authorKey(of: message))
            // KHANDAQ (#83): group FILE messages freeze the sender on messageFile, not messageText.
            meta.senderName = ReplyHeads.carriedName(AirGroupTranscript.authorName(of: message))
        }

        return meta
    }

    /// KHANDAQ (02.12.2026, inbox #115): a reply kept with a chat (savePending), as it comes back and goes out now: one
    /// kept by an older version with "Unknown" in place of a name names nobody (ReplyHeads.sentHead). Nil for none.
    static func restoredMeta(from data: Data) -> MessageReplyHelper.ReplyMeta? {
        guard let kept = try? JSONDecoder().decode(MessageReplyHelper.ReplyMeta.self, from: data) else {
            return nil
        }
        return ReplyHeads.sentHead(kept)
    }

    /// The tap on the quote over a reply: the message it quotes comes to the middle of the log and lights up
    /// (AirBubbleLight). KHANDAQ (28.11.2026, the tap on a quote): found by ReplyTargetMatcher, the rules of every
    /// client, by `authors` (who wrote the chat's messages). A quote of our own message, or of a member of a group,
    /// found nothing before, and a message dated by two devices more than 5 s apart neither. `notInChat` runs when
    /// the chat holds no such message. The screen gives the row that shows a message (`displayRow`, nil when the log
    /// leaves it out), loads its history down to one (`ensureLoaded`) and closes its search (`closeSearch`, true when
    /// a search was open). A message the log leaves out otherwise (the tray of a chat with one person) is left alone.
    /// KHANDAQ (29.11.2026, the way back from a quote, as in Telegram): once the log went to the message, `returns`
    /// keeps `replyId`, the reply whose quote was tapped, for the button down. KHANDAQ (inbox #109, MSG-20): a picture
    /// says the words of its caption (captionOf), and the screen gives the row that shows the picture and its caption,
    /// or an album, for any of them: that whole bubble lights.
    func scrollToReplyTarget(_ meta: MessageReplyHelper.ReplyMeta,
                             messages: Results<OCTMessageAbstract>,
                             authors: ReplyTargetMatcher.Authors,
                             tableView: UITableView,
                             theme: Theme,
                             displayRow: ((Int) -> Int?)? = nil,
                             ensureLoaded: (Int) -> Void,
                             closeSearch: (() -> Bool)? = nil,
                             returns: ReplyReturnStack? = nil,
                             replyId: String? = nil,
                             notInChat: () -> Void) {
        // KHANDAQ (#100): search the FULL history, not just the currently loaded window — replying to
        // an older (paginated-out) message must still jump to it.
        guard let index = ReplyTargetMatcher.find(meta, in: messages, authors: authors, captionOf: captionOf),
              let target = messages.object(at: index) else {
            notInChat()
            return
        }
        if bringUp(target, at: index, of: messages, tableView: tableView, theme: theme, displayRow: displayRow,
                   ensureLoaded: ensureLoaded, closeSearch: closeSearch),
           let replyId = replyId {
            returns?.push(replyId)
        }
    }

    /// KHANDAQ (29.11.2026, the way back from a quote, as in Telegram): takes the log back to the last reply of
    /// `returns`, the reply whose quote was tapped, as the tap brought up the message it quotes, and lets it go. A reply
    /// that is gone, or that the log leaves out, is passed over. False when there is none to go back to: the button
    /// down goes to the newest message then.
    func returnToReply(from returns: ReplyReturnStack,
                       messages: Results<OCTMessageAbstract>,
                       tableView: UITableView,
                       theme: Theme,
                       displayRow: ((Int) -> Int?)? = nil,
                       ensureLoaded: (Int) -> Void,
                       closeSearch: (() -> Bool)? = nil) -> Bool {
        while let replyId = returns.pop() {
            guard let reply = messages.objects(with: NSPredicate(format: "uniqueIdentifier == %@", replyId)).object(at: 0),
                  !reply.isInvalidated else {
                continue
            }
            let index = messages.indexOfObject(reply)
            if index >= 0, bringUp(reply, at: index, of: messages, tableView: tableView, theme: theme, displayRow: displayRow,
                                   ensureLoaded: ensureLoaded, closeSearch: closeSearch) {
                return true
            }
        }
        return false
    }

    /// Brings the message at `index` of `messages` to the middle of the log, and it glows; false when the log leaves it
    /// out (scrollToReplyTarget, and the steps of a search: ChatSearchStepper). KHANDAQ (APP-13 i20): VoiceOver's
    /// focus goes to it only when `movesFocus`, the person's own step: not as the query of a search is typed.
    func bringUp(_ target: OCTMessageAbstract,
                 at index: Int,
                 of messages: Results<OCTMessageAbstract>,
                 tableView: UITableView,
                 theme: Theme,
                 displayRow: ((Int) -> Int?)?,
                 ensureLoaded: (Int) -> Void,
                 closeSearch: (() -> Bool)?,
                 movesFocus: Bool = true) -> Bool {
        // KHANDAQ (#100): the screen loads its history down to the message when it has not loaded it yet. It goes by
        // what it loaded, not by the rows on screen: a search shows fewer, and the message was loaded again.
        ensureLoaded(index)
        tableView.layoutIfNeeded()
        // KHANDAQ (redesign stage 2): the log can leave rows out, so the screen maps the storage index to its row.
        let rowOf = { (storageIndex: Int) -> Int? in
            return displayRow.map { $0(storageIndex) } ?? storageIndex
        }
        var row = rowOf(index)
        // KHANDAQ (29.11.2026, review of the tap on a quote): the replies on screen match the search and the message
        // they quote mostly does not, so the tap did nothing, as in #48. The search closes and the whole log shows.
        if row == nil, closeSearch?() == true {
            tableView.layoutIfNeeded()
            row = rowOf(index)
        }
        guard let shown = row, shown < tableView.numberOfRows(inSection: 0) else {
            return false
        }

        let animated = !UIAccessibilityIsReduceMotionEnabled() && UIView.areAnimationsEnabled
        tableView.scrollToRow(at: IndexPath(row: shown, section: 0), at: .middle, animated: animated)

        // The row is laid out once the scroll is over; a scroll without animation lays it out on the next pass. A
        // message that comes in meanwhile moves the rows, so the row is found again by the message, and nothing glows
        // once the message is gone (29.11.2026, review of the tap on a quote).
        DispatchQueue.main.asyncAfter(deadline: .now() + (animated ? 0.35 : 0)) { [weak tableView] in
            guard let tableView = tableView, !target.isInvalidated else {
                return
            }
            let storageIndex = messages.indexOfObject(target)
            guard storageIndex >= 0, let row = rowOf(storageIndex), row < tableView.numberOfRows(inSection: 0) else {
                return
            }
            tableView.layoutIfNeeded()
            guard let cell = tableView.cellForRow(at: IndexPath(row: row, section: 0)) else {
                return
            }
            AirBubbleLight.glow(on: cell)
            // KHANDAQ (inbox #181): not from behind the list of what a search found, which keeps the screen reader.
            if movesFocus, ChatReplyController.voiceOverRunning(), !tableView.isHidden {
                ChatReplyController.post(UIAccessibilityLayoutChangedNotification, cell)
            }
        }
        return true
    }

}

/// KHANDAQ (29.11.2026, the way back from a quote, as in Telegram): the replies whose quote took the log to the message
/// it quotes, the last on top. The button down takes the log back to them one by one before it goes to the newest
/// message; a message sent, the newest message reached by hand and the chat left let them go.
final class ReplyReturnStack {
    /// The most kept: a reply further back than this is let go.
    static let limit = 100

    private(set) var replyIds: [String] = []

    var isEmpty: Bool {
        return replyIds.isEmpty
    }

    /// Keeps the reply whose quote was tapped; the same reply tapped again in a row is kept once.
    func push(_ replyId: String) {
        guard replyIds.last != replyId else {
            return
        }
        replyIds.append(replyId)
        if replyIds.count > ReplyReturnStack.limit {
            replyIds.removeFirst(replyIds.count - ReplyReturnStack.limit)
        }
    }

    func pop() -> String? {
        return replyIds.popLast()
    }

    func clear() {
        replyIds.removeAll()
    }
}

/// KHANDAQ (names, docs/NAMES.md §9): the names this device gives the authors a chat's replies can quote, by the key tail
/// a reply's header carries (MessageReplyHelper.pubkeyTail): you and the person, or the members of a group. A tail two
/// keys share names nobody: the header's own name, cleaned, shows then.
struct ReplyAuthorNames {
    private var byTail: [String: (key: String, name: String, alias: String)] = [:]
    private var sharedTails: Set<String> = []
    /// What the label of a key here says: a member of a group, or a contact.
    private let role: KhandaqNames.Role

    /// `name`: how this device shows them; an author without one is left out.
    init(_ authors: [(key: String?, name: String)]) {
        self.init(people: authors.filter { !$0.name.isEmpty }.map { (key: $0.key, name: $0.name, alias: "") }, role: .member)
    }

    /// KHANDAQ (02.12.2026, inbox #115): everybody whose key is known, `name` as this device shows them ("" for the
    /// label of their key) and `alias` the name this device gives them ("" for none): the alias may be any word.
    init(people: [(key: String?, name: String, alias: String)], role: KhandaqNames.Role) {
        self.role = role
        for author in people {
            guard let key = author.key?.uppercased(), key.count == 64 else {
                continue
            }
            let tail = MessageReplyHelper.pubkeyTail(key)
            if let known = byTail[tail], known.key != key {
                sharedTails.insert(tail)
            }
            byTail[tail] = (key, author.name, author.alias)
        }
    }

    func name(ofTail tail: String) -> String? {
        return author(ofTail: tail)?.name
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): the key of that author, for the tone of their name over a quote.
    func key(ofTail tail: String) -> String? {
        return author(ofTail: tail)?.key
    }

    private func author(ofTail tail: String) -> (key: String, name: String)? {
        let tail = tail.uppercased()
        guard !tail.isEmpty, !sharedTails.contains(tail), let known = byTail[tail], !known.name.isEmpty else {
            return nil
        }
        return (known.key, known.name)
    }

    /// KHANDAQ (02.12.2026, inbox #115): whom the line over a quote names by the tail of a key: the name this device shows
    /// them by, or the label of the key (name nil) for one without a name and for a name that looks like the word for us,
    /// unless it is the alias this device gives them. Nil for nobody known here.
    func person(ofTail tail: String) -> ReplyHeads.Quoted? {
        let tail = tail.uppercased()
        guard !tail.isEmpty, !sharedTails.contains(tail), let known = byTail[tail] else {
            return nil
        }
        let name = NameDisplay.withoutKeySuffix(known.name)
        let given = !known.alias.isEmpty && name == known.alias
        if name.isEmpty || (ReplyHeads.isSelfWord(name) && !given) {
            return .person(key: known.key, name: nil)
        }
        return .person(key: known.key, name: known.name)
    }

    /// The label of `key` here: "Member #A1B2C3" or "Contact #A1B2C3".
    func label(ofKey key: String) -> String {
        return KhandaqNames.shownFallbackLabel(publicKey: key, role: role, language: NameDisplay.language)
    }
}

/// KHANDAQ (inbox #10, 27.11): what the replies of one chat need to know of its deleted messages. A reply carries the
/// words it quotes, so a deleted message stayed readable in every reply to it; objcTox keeps a mark of each message it
/// removes (OCTSubmanagerChats.deletedReplyTargets), read here once until the chat's messages change (reset), and a
/// reply to one of them says it was deleted (MessageReplyHelper.isTargetDeleted).
final class ChatDeletedReplyTargets {
    /// The chat's marks as objcTox keeps them, "<date in ms> <uniqueIdentifier>" lines.
    private let readLines: () -> [String]
    private var marks: [MessageReplyHelper.ReplyTargetMark]?

    init(readLines: @escaping () -> [String]) {
        self.readLines = readLines
    }

    convenience init(chat: OCTChat, submanagerChats: OCTSubmanagerChats?) {
        self.init { [weak submanagerChats] in
            guard !chat.isInvalidated else {
                return []
            }
            return submanagerChats?.deletedReplyTargets(in: chat) ?? []
        }
    }

    /// The chat's messages changed: a removal among them is read again before the rows are drawn.
    func reset() {
        marks = nil
    }

    /// The reply of `message`, marked when the message it quotes was deleted here; `messages` are the chat's.
    func marked(_ reply: MessageReplyHelper.ReplyMeta?,
                of message: OCTMessageAbstract,
                in messages: Results<OCTMessageAbstract>) -> MessageReplyHelper.ReplyMeta? {
        guard var reply = reply else {
            return nil
        }
        // KHANDAQ (task 26): a quote of a circle shows its first picture, round.
        reply.circlePath = VideoMessageQuote.circlePath(for: reply, in: messages)
        let deleted = deletedMarks()
        guard !deleted.isEmpty, !message.isInvalidated else {
            return reply
        }
        reply.targetDeleted = MessageReplyHelper.isTargetDeleted(
            reply,
            deleted: deleted,
            replyLocalId: MessageReplyHelper.stableLocalId(message.uniqueIdentifier)) { dateMs in
                ChatDeletedReplyTargets.messages(near: dateMs, in: messages)
            }
        return reply
    }

    /// KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 6): whether a message of the chat dated from `fromMs` to
    /// `toMs` was deleted here: the caption of a picture saved empty, whose quote then names the picture.
    func deleted(fromMs: Int64, toMs: Int64) -> Bool {
        return deletedMarks().contains { $0.dateMs >= fromMs && $0.dateMs <= toMs }
    }

    /// The chat's messages dated within the window of `dateMs`, as replies name them: each by the time the head of a
    /// reply written here carries (replyMeta), which objcTox keeps a deletion by: the moment it is shown, a text of a
    /// person the second it says (replyDateInterval, MSG-47).
    /// KHANDAQ (27.12.2026, docs/MESSAGE-TIME-AND-EDITS.md section 2.4): one that came late is shown by when it was
    /// sent (tssent), hours before it came (dateInterval), so the store is asked by both; read by when it came, a late
    /// message still here was not near the head that names it, and a deletion beside it made the quote say "Deleted
    /// message".
    static func messages(near dateMs: Int64,
                         in messages: Results<OCTMessageAbstract>) -> [MessageReplyHelper.ReplyTargetMark] {
        let window = MessageReplyHelper.replyTargetWindowMs
        // A second wider; the window itself is kept to the millisecond below. NSNumber: with %f NSPredicate takes a
        // float, which dates today to 128 s.
        let from = NSNumber(value: (Double(dateMs) - Double(window)) / 1000 - 1)
        let to = NSNumber(value: (Double(dateMs) + Double(window)) / 1000 + 1)
        let near = messages.objects(with: NSPredicate(format: "(dateInterval >= %@ AND dateInterval <= %@) "
                                                          + "OR (tssent >= %@ AND tssent <= %@)",
                                                      from, to, from, to))
        var marks = [MessageReplyHelper.ReplyTargetMark]()
        for index in 0..<near.count {
            guard let row = near.object(at: index), !row.isInvalidated,
                  let rowMs = MessageReplyHelper.replyDateMs(row.replyDateInterval()) else {
                continue
            }
            let (apart, overflow) = rowMs.subtractingReportingOverflow(dateMs)
            guard !overflow, apart.magnitude <= window.magnitude else {
                continue
            }
            marks.append(MessageReplyHelper.ReplyTargetMark(localId: MessageReplyHelper.stableLocalId(row.uniqueIdentifier),
                                                            dateMs: rowMs))
        }
        return marks
    }

    private func deletedMarks() -> [MessageReplyHelper.ReplyTargetMark] {
        if let marks = marks {
            return marks
        }
        let read = MessageReplyHelper.replyTargetMarks(fromLines: readLines())
        marks = read
        return read
    }
}
