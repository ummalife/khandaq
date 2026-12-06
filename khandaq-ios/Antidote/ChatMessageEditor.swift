// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (28.11.2026): which of your messages may be edited (groups-2811 SPEC, item 1, the rules of Android
/// HelperMessageEdit): your own text, not a place, within 48 hours of sending, once the others can find it by its id.
/// A reply, or a message that mentions members, is edited too: its markup stays as it is (ChatMessageEditor).
enum ChatMessageEditRules {
    /// How long after it went a message may still be edited.
    static let window: TimeInterval = 48 * 60 * 60

    /// A message to one person carries its msgV3 hash, by which the person finds it; iOS never sends a text to one
    /// person in chunks (a long one goes as several messages, each with its own hash). A note of Saved Messages stays
    /// on this device and is edited at any age.
    static func canEdit(_ message: OCTMessageAbstract, inSavedMessages isSaved: Bool, now: Date = Date()) -> Bool {
        guard isOwnText(message) else {
            return false
        }
        if isSaved {
            return true
        }
        return (message.messageText?.msgv3HashHex ?? "").count == 64 && isRecent(message, now: now)
    }

    /// A group message has the message id toxcore gave it; a private message to one member of the group is not edited.
    static func canEditGroupMessage(_ message: OCTMessageAbstract, now: Date = Date()) -> Bool {
        guard isOwnText(message),
              message.groupSenderPeerId == 0,
              !message.groupPrivateMessage,
              (message.messageText?.messageId ?? 0) != 0 else {
            return false
        }
        return isRecent(message, now: now)
    }

    private static func isOwnText(_ message: OCTMessageAbstract) -> Bool {
        guard !message.isInvalidated, message.isOutgoing(), let text = message.messageText?.text else {
            return false
        }
        return LocationMessage.parse(GroupMentionHelper.parse(text).bodyText) == nil
    }

    private static func isRecent(_ message: OCTMessageAbstract, now: Date) -> Bool {
        return now.timeIntervalSince1970 - message.outgoingSentDateInterval() < window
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

    private weak var inputView: ChatInputView?
    private weak var replyController: ChatReplyController?
    private let theme: Theme
    private let message: (String) -> OCTMessageAbstract?
    private let rules: Rules
    private let now: () -> Date
    private let save: (OCTMessageAbstract, String) -> Void
    /// Says why an edit was not saved; the field keeps the words.
    var onRefused: ((String) -> Void)?
    /// KHANDAQ (task 24): deletes a caption saved empty, for everyone, as Delete does: an edit carries words, and Android
    /// and the desktop drop an empty one (the owner's decision D3, 06.12.2026).
    var remove: ((OCTMessageAbstract) -> Void)?

    /// `message` finds a message by its unique identifier, nil once it is gone; `rules` are asked again at Save, by
    /// `now`; `save` sends the whole new text of one.
    init(inputView: ChatInputView,
         replyController: ChatReplyController,
         theme: Theme,
         message: @escaping (String) -> OCTMessageAbstract?,
         rules: Rules,
         now: @escaping () -> Date = Date.init,
         save: @escaping (OCTMessageAbstract, String) -> Void) {
        self.inputView = inputView
        self.replyController = replyController
        self.theme = theme
        self.message = message
        self.rules = rules
        self.now = now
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
        guard isStillEditable(message, session: session) else {
            end(keepingWords: true)
            onRefused?(String(localized: "chat_edit_expired"))
            return .expired
        }
        if removes, let remove = remove {
            remove(message)
            end()
            return .removed
        }
        let text = session.parts.markup + body
        // The edit goes in one packet, its markup counted with it; a note of Saved Messages goes nowhere.
        if !session.isSaved, text.utf8.count > Int(kOCTMaxEditTextBytes) {
            onRefused?(String(localized: "chat_edit_too_long"))
            return .tooLong
        }
        save(message, text)
        end()
        return .saved
    }

    /// The cross of the bar, leaving the chat, or a reply chosen meanwhile: nothing is saved.
    func cancel() {
        end()
    }

    private func isStillEditable(_ message: OCTMessageAbstract, session: Session) -> Bool {
        switch rules {
            case .direct:
                return ChatMessageEditRules.canEdit(message, inSavedMessages: session.isSaved, now: now())
            case .group:
                return ChatMessageEditRules.canEditGroupMessage(message, now: now())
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
