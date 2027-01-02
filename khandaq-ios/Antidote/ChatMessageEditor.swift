// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (28.11.2026): which of your messages may be edited (groups-2811 SPEC, item 1, the rules of Android
/// HelperMessageEdit). KHANDAQ (13.12.2026, docs/MESSAGE-TIME-AND-EDITS.md section 3.1, MSG-03): and how, by the rule
/// of the 23 edit cases of tools/message-time-edit: a note of Saved Messages on this device at any age (`local`); a
/// text that never left, to a person or a group, changed where it waits at any age (`inPlace`); a text that reached
/// them as the edit packet within 48 hours (`packet`); a text that left without its receipt yet, never.
/// A reply, or a message that mentions members, is edited too: its markup stays as it is (ChatMessageEditor).
/// KHANDAQ (14.12.2026, inbox #154, version 3 of the rule): a forwarded text never, a note of Saved Messages too.
enum ChatMessageEditRules {
    /// How long after it went a message may still be edited.
    static let window: TimeInterval = 48 * 60 * 60

    /// How an edit goes (section 3.1).
    enum How: String, Equatable {
        /// A note of Saved Messages: it changes on this device only.
        case local
        /// A text that never left: its words change where it waits, and it goes with them later, no packet, no mark.
        case inPlace
        /// A text that reached them: the edit packet, within 48 hours.
        case packet
    }

    enum Chat: String {
        case person, group, saved
    }

    enum Kind: String {
        case text, caption, location, call
    }

    /// Where a text of ours stands: to a person queued, left (no receipt yet), delivered, read or failed; in a group
    /// queued, sent or failed; a note of Saved Messages, saved.
    enum State: String {
        case queued, left, delivered, read, failed, sent, saved
    }

    /// What the rule reads of a message (the facts of the edit cases).
    struct Facts {
        var chat: Chat
        var ours = true
        var kind: Kind = .text
        var state: State
        var groupPrivate = false
        /// A long text that went whole in chunks (the packets 182); since version 9 of the rule (task 50) it is edited
        /// as any other.
        var chunked = false
        /// Whether this client tells the words from the markup before them; iOS keeps markup it cannot read as markup.
        var wordsApart = true
        /// Its words open with the header lines of a forward (ForwardHeaders.parse): they came from someone.
        var forwarded = false
        /// A row of a group's whole whose map went, its first part, a part after it or a part that waits as its rest
        /// (version 10 of the rule, docs/LONG-TEXTS.md 7.6 rule 1): none is edited, at any age.
        var whole = false
        var age: TimeInterval
    }

    /// The rule of section 3.1.
    static func how(_ facts: Facts) -> How? {
        // Ours first, a note too: a message kept in Saved Messages from someone else is not ours to change. A forwarded
        // text never, ours too: its words are those of whom its line names (inbox #154).
        guard facts.ours, facts.kind == .text || facts.kind == .caption, facts.wordsApart, !facts.forwarded else {
            return nil
        }
        if facts.chat == .saved {
            return .local
        }
        guard !(facts.chat == .group && facts.groupPrivate) else {
            return nil
        }
        // KHANDAQ (task 50, version 10): nor a row of a group's whole whose map went: the edit 0x41 names one message,
        // and the map that went the bytes of each part. A text that waits whole is no whole yet, and changes in place.
        guard !(facts.chat == .group && facts.whole) else {
            return nil
        }
        switch facts.state {
            case .queued:
                return .inPlace
            case .delivered, .read, .sent:
                // KHANDAQ (task 50, docs/MESSAGE-TIME-AND-EDITS.md version 9): a text that went whole in chunks is one
                // message with one hash, edited as any other.
                return facts.age < window ? .packet : nil
            case .left, .failed, .saved:
                return nil
        }
    }

    /// How a message of a chat with one person, or a note of Saved Messages, may be edited; nil for none. A text that
    /// reached the person is found by its msgV3 hash, so one without a whole hash takes no packet.
    static func how(of message: OCTMessageAbstract, inSavedMessages isSaved: Bool, now: Date = Date()) -> How? {
        guard let kind = kind(of: message), let text = message.messageText else {
            return nil
        }
        let age = now.timeIntervalSince1970 - message.outgoingSentDateInterval()
        let forwarded = isForwarded(message)
        if isSaved {
            return how(Facts(chat: .saved, ours: message.isOutgoing(), kind: kind, state: .saved, forwarded: forwarded,
                             age: age))
        }
        let state: State = text.isDelivered ? .delivered : text.messageId == -1 ? .queued : .left
        if state == .delivered && (text.msgv3HashHex ?? "").count != 64 {
            return nil
        }
        return how(Facts(chat: .person, ours: message.isOutgoing(), kind: kind, state: state, forwarded: forwarded,
                         age: age))
    }

    /// How a group message may be edited; nil for none. One waiting for the group is queued, one with the message id
    /// toxcore gave it went; a private message to one member of the group is not edited. KHANDAQ (GRP-37,
    /// docs/LARGE-FILES.md 11.4): nor a row of a caption that came in the fields of its file's BEGIN: an edit goes to
    /// the whole group, the caption only to the members the file went to.
    static func howInGroup(of message: OCTMessageAbstract, now: Date = Date()) -> How? {
        guard let kind = kind(of: message), let text = message.messageText, !message.groupSystemMessage,
              !BeginCaptionRows.isRow(message) else {
            return nil
        }
        let state: State = message.groupPendingSend ? .queued : text.messageId != 0 ? .sent : .failed
        return how(Facts(chat: .group, ours: message.isOutgoing() && message.groupSenderPeerId == 0, kind: kind,
                         state: state, groupPrivate: message.groupPrivateMessage, forwarded: isForwarded(message),
                         whole: isGroupWholeRow(message),
                         age: now.timeIntervalSince1970 - message.outgoingSentDateInterval()))
    }

    static func canEdit(_ message: OCTMessageAbstract, inSavedMessages isSaved: Bool, now: Date = Date()) -> Bool {
        return how(of: message, inSavedMessages: isSaved, now: now) != nil
    }

    static func canEditGroupMessage(_ message: OCTMessageAbstract, now: Date = Date()) -> Bool {
        return howInGroup(of: message, now: now) != nil
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.9): whether a message is a row of a group's whole, its first part, a
    /// part after it or a part that waits as its rest: the uniqueIdentifier of its first part is on it.
    static func isGroupWholeRow(_ message: OCTMessageAbstract) -> Bool {
        return !message.isInvalidated && !(message.groupWholeFirst ?? "").isEmpty
    }

    /// KHANDAQ (14.12.2026, inbox #154): whether the words of a text, after the markup of a reply and a mention block,
    /// open with the header lines of a forward, as the chat reads them for the line "Forwarded from" over the words.
    static func isForwarded(_ message: OCTMessageAbstract) -> Bool {
        guard !message.isInvalidated, let text = message.messageText?.text else {
            return false
        }
        return ForwardHeaders.parse(GroupMentionHelper.parse(text).bodyText) != nil
    }

    /// A text (a place is a text that parses as one); nil for anything without words.
    private static func kind(of message: OCTMessageAbstract) -> Kind? {
        guard !message.isInvalidated, let text = message.messageText?.text else {
            return nil
        }
        return LocationMessage.parse(GroupMentionHelper.parse(text).bodyText) == nil ? .text : .location
    }
}

/// KHANDAQ (28.11.2026): a message of yours edited in the field of the conversation, as in other messengers (groups-2811
/// SPEC, item 1). It was a one-line alert. The bar over the field says "Editing" with the words of the message, the
/// field holds its body on as many lines as it has, the send button saves, and the cross gives the field back the
/// draft it held before. The markup in front of the body (a reply's header, the block of the members it mentions)
/// stays byte for byte: the text saved is that markup and the new body.
final class ChatMessageEditor {
    struct Session {
        let messageId: String
        let parts: MessageReplyHelper.EditableParts
        /// What the field held before the edit, given back after it.
        let draft: String
        /// A note of Saved Messages stays on this device and takes any length.
        let isSaved: Bool
        /// KHANDAQ (task 24): the caption of a photo, a video, a file or an album, which goes when it is saved empty.
        let isCaption: Bool
    }

    enum SubmitResult: Equatable {
        case saved
        /// KHANDAQ (task 24): a caption saved empty went, for everyone (`remove`).
        case removed
        /// An empty or unchanged body: nothing to save, and the edit ends.
        case unchanged
        /// Longer than an edit carries: the field keeps the words, to shorten.
        case tooLong
        /// The message was deleted meanwhile: the edit ends, and the field keeps the words to send as a new message.
        case gone
        /// The 48 hours ran out meanwhile: the edit ends, and the field keeps the words to send as a new message.
        case expired
        /// KHANDAQ (13.12.2026, MSG-03): no way now (it left and waits for its receipt): the edit ends, the field keeps
        /// the words to send as a new message.
        case notNow
        /// KHANDAQ (13.12.2026, MSG-03): a text that never left is being changed where it waits; the edit ends once the
        /// queue has taken the change, or takes the way the text has then (section 3.2).
        case changingInPlace
        case notEditing
    }

    /// KHANDAQ (review of PR #283): the rules an edit is asked again at Save (ChatMessageEditRules): those of a chat
    /// between two people or of Saved Messages, or those of a group.
    enum Rules {
        case direct
        case group
    }

    private(set) var session: Session?

    var isEditing: Bool {
        return session != nil
    }

    /// The draft of the chat while an edit holds the field: what the field held before it.
    var draftWhileEditing: String? {
        return session?.draft
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2): whether the edit changes a text of ours that never left where
    /// it waits, by the way it has now: its words count as those of a new text, 4096 characters of them, its markup not
    /// counted (the counter under the field), and it goes later as any text does; a caption in a group keeps the room
    /// of one message (changesACaptionInPlace).
    var changesInPlace: Bool {
        guard let session = session, inPlace != nil, let message = message(session.messageId),
              !message.isInvalidated else {
            return false
        }
        return way(of: message, session: session) == .inPlace
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): whether the edit changes in place a caption that waits for
    /// its group (isCaption). A caption goes with its file in messages of the group of its own and is never a whole:
    /// it keeps the room of one message, 1334 bytes of text with its markup (AirComposeLimit.bytes), as before, and the
    /// counter under the field counts its bytes.
    var changesACaptionInPlace: Bool {
        guard rules == .group, changesInPlace, let session = session, let message = message(session.messageId) else {
            return false
        }
        return ChatMessageEditor.isCaption(message, session: session)
    }

    private weak var inputView: ChatInputView?
    private weak var replyController: ChatReplyController?
    private let theme: Theme
    private let message: (String) -> OCTMessageAbstract?
    private let rules: Rules
    private let now: () -> Date
    private let save: (OCTMessageAbstract, String) -> Void
    /// KHANDAQ (13.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 3.1, MSG-03): changes the words of a text that never left
    /// where it waits, in one step with its queue, and says whether it still waited there (true) or had left (false).
    private let inPlace: ((OCTMessageAbstract, String, @escaping (Bool) -> Void) -> Void)?
    /// A change in place under way: the send button waits for it.
    private var changing = false
    /// Says why an edit was not saved; the field keeps the words.
    var onRefused: ((String) -> Void)?
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): why the edit of a message cannot be saved now, past the
    /// rules of its chat, in the words the refusal says (onRefused); nil while nothing stops it. A group's: the topic of
    /// the message closed to us since the edit began. The edit ends, and the field keeps the words.
    var refusal: ((OCTMessageAbstract) -> String?)?
    /// KHANDAQ (task 24): deletes a caption saved empty, for everyone, as Delete does: an edit carries words, and Android
    /// and the desktop drop an empty one (the owner's decision D3, 06.12.2026).
    var remove: ((OCTMessageAbstract) -> Void)?
    /// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): whether the new text of the message changed in place, its
    /// markup with it, leaves the caption it is a row of no room in the fields of the first BEGIN of its file, where
    /// the caption takes them (OCTSubmanagerGroups ownCaptionRow(_:editHasNoRoomWithText:)); nil where no such room
    /// is weighed.
    var captionHasNoRoom: ((OCTMessageAbstract, String) -> Bool)?

    /// `message` finds a message by its unique identifier, nil once it is gone; `rules` are asked again at Save, by
    /// `now`; `save` sends the whole new text of one.
    init(inputView: ChatInputView,
         replyController: ChatReplyController,
         theme: Theme,
         message: @escaping (String) -> OCTMessageAbstract?,
         rules: Rules,
         now: @escaping () -> Date = Date.init,
         inPlace: ((OCTMessageAbstract, String, @escaping (Bool) -> Void) -> Void)? = nil,
         save: @escaping (OCTMessageAbstract, String) -> Void) {
        self.inputView = inputView
        self.replyController = replyController
        self.theme = theme
        self.message = message
        self.rules = rules
        self.now = now
        self.inPlace = inPlace
        self.save = save
        replyController.onCloseEditing = { [weak self] in
            self?.cancel()
        }
    }

    /// The field takes the body of `message`, split from its markup as `parts`; the draft waits until the edit ends.
    /// `isCaption`: the message is the caption of a photo, a video, a file or an album (task 24).
    func begin(_ message: OCTMessageAbstract, parts: MessageReplyHelper.EditableParts, isSaved: Bool, isCaption: Bool = false) {
        guard let inputView = inputView, !message.isInvalidated else {
            return
        }
        // A second edit started over the first keeps the draft of the first.
        let draft = session?.draft ?? inputView.text
        session = Session(messageId: message.uniqueIdentifier, parts: parts, draft: draft, isSaved: isSaved,
                          isCaption: isCaption)
        replyController?.showEditing(excerpt: parts.body, theme: theme)
        inputView.editsMessage = true
        inputView.savesEmpty = isCaption && remove != nil
        inputView.text = parts.body
        _ = inputView.becomeFirstResponder()
    }

    /// The send button while the field holds an edit.
    @discardableResult
    func submit() -> SubmitResult {
        guard let session = session, let inputView = inputView else {
            return .notEditing
        }
        guard !changing else {
            return .changingInPlace
        }
        let body = inputView.text.trimmingCharacters(in: .whitespacesAndNewlines)
        // KHANDAQ (task 27): the field keeps the words without the removed emoji (EmojiRules.typed); so is the original.
        let original = EmojiRules.typed(session.parts.body).trimmingCharacters(in: .whitespacesAndNewlines)
        // KHANDAQ (task 24): a caption saved empty goes (remove); its words, if any, go through the same filter.
        let removes = body.isEmpty && !original.isEmpty && session.isCaption && remove != nil
        guard removes || (!body.isEmpty && body != original) else {
            end()
            return .unchanged
        }
        // KHANDAQ (review of PR #283): the rules were asked only when the edit opened, so an edit opened a minute before
        // the 48 hours ran out still went after them, and the words of an edit whose message was deleted meanwhile gave
        // way to the old draft. They are asked again now; the new words stay in the field, to send as a new message.
        guard let message = message(session.messageId), !message.isInvalidated else {
            end(keepingWords: true)
            onRefused?(String(localized: "chat_edit_gone"))
            return .gone
        }
        if let words = refusal?(message) {
            end(keepingWords: true)
            onRefused?(words)
            return .notNow
        }
        // KHANDAQ (13.12.2026, MSG-03): the way it has now (section 3.2).
        guard let how = way(of: message, session: session) else {
            end(keepingWords: true)
            if now().timeIntervalSince1970 - message.outgoingSentDateInterval() >= ChatMessageEditRules.window {
                onRefused?(String(localized: "chat_edit_expired"))
                return .expired
            }
            onRefused?(String(localized: "air_tray_edit_unavailable"))
            return .notNow
        }
        if removes, let remove = remove {
            remove(message)
            end()
            return .removed
        }
        let text = session.parts.markup + body
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1): an edit of a text to a person holds 4096 characters of words, its
        // markup not counted, whether it changes a text that never left or goes as the packet; past them it says by how
        // many, as the counter under the field. A group keeps its limits below.
        let refusal = rules == .direct && how != .local
            ? ChatMessageEditor.refusalOfAPersonsEdit(text: text, body: body) : nil
        let packetCarriesIt = rules == .direct ? refusal == nil : text.utf8.count <= Int(kOCTMaxEditTextBytes)
        // KHANDAQ (13.12.2026, MSG-03): a text changed in place goes later as a message, by the limit of one; it never
        // left, so nobody has its words to change.
        if how == .inPlace {
            guard let inPlace = inPlace else {
                // No queue to change here: never an edit packet for a text nobody has.
                end(keepingWords: true)
                onRefused?(String(localized: "air_tray_edit_unavailable"))
                return .notNow
            }
            // KHANDAQ (19.12.2026, MSG-03; docs/MESSAGE-TIME-AND-EDITS.md 3.1 rule 3): by the room of a new message, 1334
            // bytes of text (AirComposeLimit.bytes: toxcore keeps 38 of its 1372 for the id and the time of msgV3), as
            // Android counts it; 1372 let a text through that could not go whole as one message.
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1): to a person by the limit of an edit, 4096 characters of words
            // (`refusal`): a text that waits goes as any long text does, whole in chunks or in parts. KHANDAQ (task 50,
            // MSG-44, 7.6 rule 2): in a group by the same 4096 characters of words, its markup not counted: a text that
            // waits for its group goes as a whole of more than one message of the group. KHANDAQ (task 50, MSG-44,
            // 7.1): never a caption, which keeps the room of one message, as before (changesACaptionInPlace).
            var tooLong: String?
            if rules == .direct {
                tooLong = refusal
            }
            else if ChatMessageEditor.isCaption(message, session: session) {
                tooLong = text.utf8.count > AirComposeLimit.bytes ? String(localized: "chat_edit_too_long") : nil
            }
            else {
                tooLong = ChatMessageEditor.refusalOfAWaitingText(body: body)
            }
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): nor words that leave the caption of a file of ours,
            // of which the text is a row, the first or one after it, no room in the fields of the first BEGIN of that
            // file, still to go, where the caption takes them there, as Android refuses them (HelperMessageEdit).
            if tooLong == nil, rules == .group, captionHasNoRoom?(message, text) == true {
                tooLong = String(localized: "chat_edit_too_long")
            }
            if let tooLong = tooLong {
                onRefused?(tooLong)
                return .tooLong
            }
            changing = true
            let id = session.messageId
            inPlace(message, text) { [weak self] changed in
                guard let self = self else {
                    return
                }
                self.changing = false
                guard self.session?.messageId == id else {
                    return
                }
                if changed {
                    self.end()
                }
                else if let left = self.message(id), !left.isInvalidated, let current = self.session,
                        self.way(of: left, session: current) == .packet, packetCarriesIt {
                    // It left and its receipt came meanwhile: the packet in place of the change in place.
                    self.save(left, text)
                    self.end()
                }
                else {
                    self.end(keepingWords: true)
                    self.onRefused?(String(localized: "air_tray_edit_unavailable"))
                }
            }
            return .changingInPlace
        }
        // The edit goes in one packet, its markup counted with it; a note of Saved Messages goes nowhere. KHANDAQ (task
        // 50): to a person in the packets 186 its words fit, up to 16 of version 2.
        if how == .packet, !packetCarriesIt {
            onRefused?(refusal ?? String(localized: "chat_edit_too_long"))
            return .tooLong
        }
        save(message, text)
        end()
        return .saved
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1, rule 1): why the edit of a text to a person cannot be saved, in the words
    /// of the counter under the field; nil while it fits: 4096 characters of words (`body`), and with its markup
    /// (`text`) the bytes the packets of version 2 carry.
    static func refusalOfAPersonsEdit(text: String, body: String) -> String? {
        if let counter = AirTextLimit.counter(of: body, edit: true), counter.isOver {
            return AirTextLimit.words(of: counter)
        }
        return text.utf8.count > Int(kOCTFriendEditTextBytesMax) ? String(localized: "chat_edit_too_long") : nil
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2): why the change in place of a text that waits for its group
    /// cannot be saved, in the words of the counter under the field; nil while its words (`body`) hold 4096 characters.
    static func refusalOfAWaitingText(body: String) -> String? {
        guard let counter = AirTextLimit.counter(of: body, edit: true), counter.isOver else {
            return nil
        }
        return AirTextLimit.words(of: counter)
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): whether the message edited is a caption: the edit opened on
    /// it as one, or its row is the caption of a file of ours (objcTox marks the first row of the caption so), its
    /// edit opened from that row.
    private static func isCaption(_ message: OCTMessageAbstract, session: Session) -> Bool {
        return session.isCaption || (!message.isInvalidated && message.isCaption)
    }

    /// The cross of the bar, leaving the chat, or a reply chosen meanwhile: nothing is saved.
    func cancel() {
        end()
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6; the audit of MSG-34, 2l): the message being edited went at
    /// its end (its row among `identifiers`): the edit ends, and the field keeps the words.
    func messagesGone(_ identifiers: [String]) {
        guard let session = session, identifiers.contains(session.messageId) else {
            return
        }
        end(keepingWords: true)
    }

    private func way(of message: OCTMessageAbstract, session: Session) -> ChatMessageEditRules.How? {
        switch rules {
            case .direct:
                return ChatMessageEditRules.how(of: message, inSavedMessages: session.isSaved, now: now())
            case .group:
                return ChatMessageEditRules.howInGroup(of: message, now: now())
        }
    }

    /// The field gets back the draft it held before the edit, or keeps the words of an edit that could not be saved.
    private func end(keepingWords: Bool = false) {
        guard let session = session else {
            return
        }
        self.session = nil
        inputView?.editsMessage = false
        inputView?.savesEmpty = false
        if !keepingWords {
            inputView?.text = session.draft
        }
        replyController?.hideEditing(theme: theme)
    }
}
