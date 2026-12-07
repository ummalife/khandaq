// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 3): the circles among the rows of a conversation. A row is read for
/// what it is whenever it is drawn: nothing of a circle is stored but its file and its id.
extension VideoMessage {
    /// The length of the circle `message` is: its file's name, size and id (the Tox file id to a person, the group
    /// file's id in a group) read by `circleDurationMs`; nil for any other row, shown as it was before circles.
    static func circleMs(of message: OCTMessageAbstract?, isGroup: Bool) -> Int? {
        guard let message = message, !message.isInvalidated, let file = message.messageFile else {
            return nil
        }
        return circleDurationMs(name: file.fileName, size: file.fileSize, idHex: isGroup ? file.groupMsgIdHashHex : file.fileIdHex)
    }

    /// The length of the circle `message` is, by the id its file has: a group file's id where it has one, else its Tox
    /// file id. For the places that read a row without its conversation (a quote).
    static func circleMs(of message: OCTMessageAbstract?) -> Int? {
        guard let message = message, !message.isInvalidated, let file = message.messageFile else {
            return nil
        }
        return circleMs(of: message, isGroup: !(file.groupMsgIdHashHex ?? "").isEmpty)
    }

    /// The tag of the circle `message` is (its length and side), by the id its file has; nil for any other row.
    static func circleTag(of message: OCTMessageAbstract?) -> Tag? {
        guard let file = message?.messageFile, circleMs(of: message) != nil else {
            return nil
        }
        let group = !(file.groupMsgIdHashHex ?? "").isEmpty
        return readTag(hex: group ? file.groupMsgIdHashHex : file.fileIdHex)
    }

    /// Whether `message` is a circle in a conversation with a person (its Tox file id) or in a group (its group id).
    static func isCircle(_ message: OCTMessageAbstract?, isGroup: Bool) -> Bool {
        return circleMs(of: message, isGroup: isGroup) != nil
    }

    /// The file of a circle that can play: ours from the start (it is on this device), theirs once it came whole; nil
    /// before, or when the file is not there.
    static func playablePath(of message: OCTMessageAbstract) -> String? {
        guard let file = message.messageFile, message.isOutgoing() || file.fileType == .ready,
              let path = file.filePath(), FileManager.default.fileExists(atPath: path) else {
            return nil
        }
        return path
    }
}

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a reply quotes a circle as a small circle, its first picture,
/// and "Video message". The header of a reply carries the quoted words in the language of whoever replied, and no id;
/// a quote that says "Video message" in a language of the contract is matched to the circle of this chat dated at its
/// time (the one whose local id it carries, when it was quoted here), whose file is here.
enum VideoMessageQuote {
    static let languages = ["en", "ru", "ar", "zh"]

    /// "Video message" in each language of the contract and in the app's own.
    static let words: Set<String> = {
        var found = Set<String>()
        for language in languages {
            if let path = Bundle.main.path(forResource: language, ofType: "lproj"), let bundle = Bundle(path: path) {
                found.insert(bundle.localizedString(forKey: "video_message_label", value: nil, table: nil))
            }
        }
        found.insert(String(localized: "video_message_label"))
        found.remove("video_message_label")
        return found
    }()

    /// The file of the circle `meta` quotes, when it is one and it is here; nil otherwise.
    static func circlePath(for meta: MessageReplyHelper.ReplyMeta, in messages: Results<OCTMessageAbstract>) -> String? {
        let quoted = meta.previewText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !meta.targetDeleted, meta.sortTimestampMs > 0, words.contains(quoted) else {
            return nil
        }
        let circles = ReplyTargetMatcher.messagesNear(meta.sortTimestampMs, in: messages)
            .filter { VideoMessage.circleMs(of: $0) != nil }
        let byId = circles.first { meta.localMessageId != 0 && MessageReplyHelper.stableLocalId($0.uniqueIdentifier) == meta.localMessageId }
        let nearest = circles.min { abs($0.dateInterval * 1_000 - Double(meta.sortTimestampMs)) < abs($1.dateInterval * 1_000 - Double(meta.sortTimestampMs)) }
        return (byId ?? nearest).flatMap(VideoMessage.playablePath(of:))
    }
}
