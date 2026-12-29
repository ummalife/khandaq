// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): what the line under a chat's name says of a photo, a video, a
/// voice message or an album it shows. The tests of the level before its code: the line says what it said, the line of
/// the message alone, with no glyph.
struct ChatListMedia {
    /// The kit's glyph of the kind (design/system/icons), by its name there.
    enum Glyph: String {
        case image
        case video
        case mic
        case images
    }

    let glyph: Glyph
    /// What the message is, in the language of the app.
    let kind: String
    /// The row the conversation shows as the caption of the picture or of the album; nil for none.
    let caption: OCTMessageAbstract?
    /// The words of the caption as the line shows the words of a text; nil for none.
    let words: String?

    /// None yet: every line is that of its message (ChatListContent.line).
    static func of(_ message: OCTMessageAbstract, in chat: OCTChat, groups: OCTSubmanagerGroups?) -> ChatListMedia? {
        return nil
    }

    /// The mark of the glyph a line opens with, by the kit's name of it (Glyph).
    static let glyphKey = NSAttributedString.Key("KQChatListGlyph")

    /// None yet: a row draws no glyph.
    static func drawn(_ glyph: Glyph, font: UIFont, color: UIColor, ink: UIColor) -> NSAttributedString {
        return NSAttributedString()
    }

    /// The second ink, whatever the appearance.
    static func ink(for traits: UITraitCollection?) -> UIColor {
        return KQColor.ink2
    }

    /// Nothing is kept yet.
    static func forgetAll() {
    }

    /// No search of the rows yet.
    static let searches = 0
}
