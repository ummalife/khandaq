// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the rows of a caption that came in the fields of the BEGIN of a member's
/// file, or in the tail of its record. Declared as the app had them: none, every row a message of its own, a reply
/// quoting as before.
enum BeginCaptionRows {
    /// Whether `message` is a row of such a caption; false for nil and a message gone.
    static func isRow(_ message: OCTMessageAbstract?) -> Bool {
        return false
    }

    /// Whether `message` is a file that took such a caption; false for nil and a message gone.
    static func tookCaption(_ message: OCTMessageAbstract?) -> Bool {
        return false
    }

    /// The row of the file of `message`, a row of such a caption; nil for any other row and once the file is gone.
    static func file(of message: OCTMessageAbstract) -> OCTMessageAbstract? {
        return nil
    }

    /// The rows of the caption `message`, a file, took so, in the order of the log; none for any other row.
    static func rows(of message: OCTMessageAbstract) -> [OCTMessageAbstract] {
        return []
    }

    /// The row a reply to `message` goes to and names: the file of a row of such a caption, `message` itself for any
    /// other row; nil for a row of such a caption whose file is gone, which takes no reply.
    static func replyTarget(of message: OCTMessageAbstract) -> OCTMessageAbstract? {
        return message
    }

    /// What a reply to `target` (replyTarget) quotes when it is a file that took such a caption; nil for any other row,
    /// which is quoted as before.
    static func quote(of target: OCTMessageAbstract, language: String = AppLanguage.current) -> String? {
        return nil
    }
}
