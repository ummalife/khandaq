// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 27, docs/DESIGN-emoji.md): the emoji rules (EmojiRules) with this device's Settings > Chats > Hide
/// emoji of living beings, for everything the app draws, offers, copies and forwards.
enum EmojiShown {
    /// Settings > Chats > Hide emoji of living beings.
    static var hidesLivingBeings: Bool {
        return UserDefaultsManager().hideLivingEmoji
    }

    /// "Emoji hidden": what a message says when nothing visible is left of its text.
    static var hiddenNote: String {
        return String(localized: "air_emoji_hidden")
    }

    /// The text as it is drawn here: without the emoji the rules hide.
    static func drawn(_ text: String) -> String {
        return EmojiRules.drawn(text, hidingLivingBeings: hidesLivingBeings)
    }

    /// The text as drawn, or "Emoji hidden" when the text had something and nothing visible is left of it.
    static func line(_ text: String) -> String {
        let hide = hidesLivingBeings
        return EmojiRules.hiddenNote(text, hidingLivingBeings: hide) ? hiddenNote : EmojiRules.drawn(text, hidingLivingBeings: hide)
    }

    /// Whether the text is drawn as the line "Emoji hidden".
    static func showsHiddenNote(_ text: String) -> Bool {
        return EmojiRules.hiddenNote(text, hidingLivingBeings: hidesLivingBeings)
    }

    /// Whether a picker, the quick reactions or a reaction of ours may offer or use the emoji here.
    static func offered(_ emoji: String) -> Bool {
        return EmojiRules.offered(emoji, hidingLivingBeings: hidesLivingBeings)
    }

    /// The text as it is sent, copied or forwarded: without the removed emoji.
    static func typed(_ text: String) -> String {
        return EmojiRules.typed(text)
    }
}
