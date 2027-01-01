// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the rows of a caption that came in the fields of the BEGIN of a member's
/// file, or in the tail of its record. objcTox writes them as texts of the file's author at the row of the file plus
/// 1 + j ms, each with the uniqueIdentifier of the row of its file (OCTMessageAbstract beginCaptionOf), and keeps the
/// hash of the tail they came in with the file (OCTMessageFile beginCaptionTail). They join their file as any caption
/// of a group does (ChatGroupController.isCaption); while the row of their file names nobody, those the author proved
/// go by the member that relayed it (MediaAlbumLog.author). They are no messages of their own: they count for no
/// unread and tell of nothing, the file does; a reply or a reaction to one goes to its file. A reply to such a file, or
/// to its album, quotes the label alone: the caption went only to the members the file went to, and a reply goes to
/// the whole group.
enum BeginCaptionRows {
    /// Whether `message` is a row of such a caption; false for nil and a message gone.
    static func isRow(_ message: OCTMessageAbstract?) -> Bool {
        guard let message = message, !message.isInvalidated else {
            return false
        }
        return !(message.beginCaptionOf ?? "").isEmpty
    }

    /// KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, Not sent): whether `message` is a row of a caption of ours that
    /// did not go with its file: a text of ours with the mark of a file of ours whose way is "" (the strict rule of
    /// Android, notSentWith). False for nil, a message gone, a member's row, a caption that went in the fields and one
    /// whose file is gone.
    static func didNotGo(_ message: OCTMessageAbstract?) -> Bool {
        guard let message = message, isRow(message), message.messageText != nil, message.isOutgoing(),
              let fileRow = file(of: message), fileRow.isOutgoing(), let tail = fileRow.messageFile?.beginCaptionTail else {
            return false
        }
        return tail.isEmpty
    }

    /// Whether `message` is a file that took such a caption; false for nil and a message gone.
    static func tookCaption(_ message: OCTMessageAbstract?) -> Bool {
        guard let message = message, !message.isInvalidated, let tail = message.messageFile?.beginCaptionTail else {
            return false
        }
        return !tail.isEmpty
    }

    /// The row of the file of `message`, a row of such a caption; nil for any other row and once the file is gone.
    static func file(of message: OCTMessageAbstract) -> OCTMessageAbstract? {
        guard isRow(message), let realm = message.realm, let fileRowId = message.beginCaptionOf else {
            return nil
        }
        let predicate = NSPredicate(format: "uniqueIdentifier == %@ AND chatUniqueIdentifier == %@"
                                        + " AND messageFile.beginCaptionTail != nil",
                                    fileRowId, message.chatUniqueIdentifier)
        guard let file = OCTMessageAbstract.objects(in: realm, with: predicate).firstObject() as? OCTMessageAbstract,
              !file.isInvalidated else {
            return nil
        }
        return file
    }

    /// The rows of the caption `message`, a file, took so, in the order of the log; none for any other row.
    static func rows(of message: OCTMessageAbstract) -> [OCTMessageAbstract] {
        guard tookCaption(message), let realm = message.realm, let fileRowId = message.uniqueIdentifier,
              !fileRowId.isEmpty else {
            return []
        }
        let predicate = NSPredicate(format: "beginCaptionOf == %@", fileRowId)
        let rows = OCTMessageAbstract.objects(in: realm, with: predicate)
            .sortedResults(using: OCTMessageAbstract.chatOrderSortDescriptors(ascending: true))
        return (0..<rows.count).compactMap { rows.object(at: $0) as? OCTMessageAbstract }.filter { !$0.isInvalidated }
    }

    /// The row a reply to `message` goes to and names: the file of a row of such a caption, `message` itself for any
    /// other row; nil for a row of such a caption whose file is gone, which takes no reply.
    static func replyTarget(of message: OCTMessageAbstract) -> OCTMessageAbstract? {
        return isRow(message) ? file(of: message) : message
    }

    /// What a reply to `target` (replyTarget) quotes when it is a file that took such a caption: the label of its album
    /// for an item of one ("Album: 2 photos"), else the label of its kind ("Photo"), in the words that travel
    /// (MediaAlbumActions.quote, MessageReplyHelper.previewText). Nil for any other row, which is quoted as before.
    static func quote(of target: OCTMessageAbstract, language: String = AppLanguage.current) -> String? {
        guard tookCaption(target) else {
            return nil
        }
        if let tag = MediaAlbum.readTag(target.messageFile?.groupMsgIdHashHex, at: .file), tag.index != nil {
            return MediaAlbumActions.quote(count: tag.count, videos: tag.videos, language: language)
        }
        return MessageReplyHelper.previewText(for: target)
    }
}
