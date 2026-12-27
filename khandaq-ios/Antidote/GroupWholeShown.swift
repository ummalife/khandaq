// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): how a whole of a group shows. It is one message where its first
/// part stands, with the words of the whole; its other parts stand nowhere: not in the log, the list of chats, the
/// count of unread or the search. objcTox binds its rows as its last part comes (OCTRealmManager bindGroupWholeRows):
/// each part its place from 1 (groupWholeIndex, 0 for a row of no whole), the first the words of the whole
/// (OCTMessageText.groupWholeWords), the block of its topic with them. An edit of a part unbinds the whole in the write
/// of the edit (7.6 rule 5), and its parts show again, each a message of its own. A whole of ours is bound as its map
/// goes, its places 0 while its rest waits, so that it shows as its parts until the last of them went (7.1).
enum GroupWholeShown {
    /// `predicate`, less the parts of a whole after its first. It goes with AutoDeleteSweeper.shown and
    /// AirHiddenMembers.shown in any order.
    static func shown(_ predicate: NSPredicate) -> NSPredicate {
        return NSCompoundPredicate(andPredicateWithSubpredicates: [
            predicate, NSPredicate(format: "groupWholeIndex <= 1"),
        ])
    }

    /// Whether `message` is a part of a whole after its first, which stands nowhere; false for nil and a message gone.
    static func isHidden(_ message: OCTMessageAbstract?) -> Bool {
        guard let message = message, !message.isInvalidated else {
            return false
        }
        return message.groupWholeIndex > 1
    }

    /// The words `message` shows, to be read as any text is (GroupMentionHelper.parse): at the first part of a whole
    /// those of the whole, the block of its topic with them, else its own text; nil for no text and a message gone.
    static func words(of message: OCTMessageAbstract) -> String? {
        guard !message.isInvalidated else {
            return nil
        }
        return wholeWords(of: message) ?? message.messageText?.text
    }

    /// The texts whose words hold `query` as CONTAINS[cd] reads them: by their own words, and the first part of a whole
    /// by the words of the whole too, so that a word of a later part, or one a cut went through, finds the whole there.
    static func matching(_ query: String) -> NSPredicate {
        return NSPredicate(format: "(messageText.text CONTAINS[cd] %@)"
                                   + " OR (messageText.groupWholeWords CONTAINS[cd] %@)", query, query)
    }

    /// What `message` shows without the markup of the wire, as MessageReplyHelper.plainBody gives it: at the first
    /// part of a whole, the words of the whole.
    static func plainBody(of message: OCTMessageAbstract) -> String? {
        if let words = wholeWords(of: message) {
            return MessageReplyHelper.plainBody(ofText: words)
        }
        return MessageReplyHelper.plainBody(for: message)
    }

    /// The words of the whole whose first part `message` is; nil for any other message.
    private static func wholeWords(of message: OCTMessageAbstract) -> String? {
        guard !message.isInvalidated, message.groupWholeIndex == 1,
              let words = message.messageText?.groupWholeWords, !words.isEmpty else {
            return nil
        }
        return words
    }
}

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 4): a reaction, a reply, a forward and a copy take a whole by
/// its first part, where the log shows it.
extension GroupWholeShown {
    /// The message `message` stands in: the first part of its whole for any part of one, else `message` itself, a part
    /// whose first is gone too.
    static func whole(of message: OCTMessageAbstract) -> OCTMessageAbstract {
        guard !message.isInvalidated, message.groupWholeIndex > 1, let first = message.groupWholeFirst, !first.isEmpty,
              let whole = message.realm.flatMap({ OCTMessageAbstract.object(in: $0, forPrimaryKey: first) }),
              !whole.isInvalidated, whole.groupWholeIndex == 1 else {
            return message
        }
        return whole
    }
}
