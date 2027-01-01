// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// Where a line stands, for the one rule of the lines that take a reaction (docs/QUICK-REACTION.md 2.2).
@objc(KQQuickReactionPlace)
enum QuickReactionPlace: Int {
    /// A chat with a person.
    case person
    /// Saved Messages.
    case saved
    /// A group.
    case group
    /// The private chat with a member of a group.
    case memberPrivate
}

/// A part of a message under the finger, by the word the vectors name it with (docs/QUICK-REACTION.md 2.3).
enum QuickReactionPart: String, CaseIterable {
    /// The words.
    case words
    /// The time and the marks, and the bubble around the words.
    case meta
    /// A large emoji.
    case largeEmoji
    /// A link in the words.
    case link
    /// A mention in the words.
    case mention
    /// The name of the author over a member's message.
    case name
    /// The quote of a reply.
    case quote
    /// The mark "edited", which shows what the message said before.
    case edited
    /// Read more under the start of a long text.
    case readMore
    /// A reaction's chip.
    case chip
    /// A button of a file or of a voice note, the wave of a voice note, any control of its own.
    case button
    /// A photo or a video, an item of an album.
    case picture
    /// A video message.
    case circle
    /// The map of a location.
    case location
    /// The row of a file.
    case fileRow

    /// A double tap there reacts, on a line that takes it.
    var reacts: Bool {
        switch self {
            case .words, .meta, .largeEmoji, .picture, .circle, .location, .fileRow:
                return true
            case .link, .mention, .name, .quote, .edited, .readMore, .chip, .button:
                return false
        }
    }

    /// A tap there opens what it shows once the window of a double tap has passed, on a line that takes it.
    var waits: Bool {
        switch self {
            case .picture, .circle, .location, .fileRow:
                return true
            default:
                return false
        }
    }
}

/**
 KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md): the double-tap reaction. Settings > Chats > Double-tap reaction names
 the reaction a double tap on a message puts, a thumbs up at first, or Off; a second double tap takes it back, as a pick
 of it in the bar of the menu does. Here are its rules: what a double tap puts (section 4.2), what the setting offers
 (4.3), which lines take it (2.2) and what the parts of a message do with a double tap and a tap (2.3); the gesture is
 QuickReactionTaps'. A setting of this device, kept with the profile open (SpaceDefaults: each space keeps its own),
 never in a backup (4.4). The vectors are tools/quick-reaction/quick_reaction_vectors.json (QuickReactionVectorsTests),
 which reach it by its name in the runtime, KQQuickReaction.
 */
@objc(KQQuickReaction)
final class QuickReaction: NSObject {
    /// Where the setting is kept, with the profile open (UserDefaultsManager.doubleTapReaction).
    @objc static let key = "user-info/double-tap-reaction"
    /// The reaction of a profile that never chose one: a thumbs up.
    @objc static let thumbsUp = "\u{1F44D}"
    /// What the setting keeps for Off.
    @objc static let off = "off"
    /// Among the choices: the button at the end of the quick reactions that opens the full list.
    @objc static let every = "every"
    /// The most a reaction packet carries of an emoji, in UTF-8 (MSG-07; objcTox refuses more).
    @objc static let maxEmojiBytes = 16
    /// The window of a double tap: the second tap comes down at most this long after the first one went up. What opens
    /// on a tap waits as long after the lift (section 2.4), within the limit of 350 ms.
    @objc static let window: TimeInterval = 0.3

    // MARK: - What a double tap puts (section 4.2)

    /// The reaction a double tap puts, or nil for Off: what the setting keeps (`kept`, nil when it keeps nothing) when
    /// that is one emoji the rules offer now (`hidingLivingBeings`, Hide emoji of living beings) of at most 16 bytes in
    /// UTF-8; a thumbs up for anything else. What is kept is never rewritten here: an emoji the setting hides now comes
    /// back when it is turned off.
    @objc(valueWithKept:hidingLivingBeings:)
    static func value(kept: String?, hidingLivingBeings: Bool) -> String? {
        if kept == off {
            return nil
        }
        guard let kept = kept, isOne(kept, hidingLivingBeings: hidingLivingBeings) else {
            return thumbsUp
        }
        return kept
    }

    /// One emoji, a whole unit of the rules (docs/DESIGN-emoji.md 2.3), that they offer and a packet carries.
    @objc(isOne:hidingLivingBeings:)
    static func isOne(_ emoji: String, hidingLivingBeings: Bool) -> Bool {
        guard carried(emoji) else {
            return false
        }
        let points = EmojiRules.scalars(emoji)
        let units = EmojiRules.units(points)
        return units.count == 1 && units[0] == 0..<points.count
            && EmojiRules.offered(emoji, hidingLivingBeings: hidingLivingBeings)
    }

    /// Whether a reaction packet carries `emoji`: some text of at most 16 bytes in UTF-8. The full list of reactions
    /// offers no other (D13).
    @objc(carried:)
    static func carried(_ emoji: String?) -> Bool {
        guard let emoji = emoji else {
            return false
        }
        return !emoji.isEmpty && emoji.utf8.count <= maxEmojiBytes
    }

    /// What the setting keeps, nil when it keeps nothing.
    static var kept: String? {
        return UserDefaultsManager().doubleTapReaction
    }

    /// What a double tap puts now, with Hide emoji of living beings as it is now; nil for Off.
    @objc(now)
    static func now() -> String? {
        return value(kept: kept, hidingLivingBeings: EmojiShown.hidesLivingBeings)
    }

    /// Keeps a pick of the setting: an emoji, or `off`.
    @objc(keep:)
    static func keep(_ picked: String) {
        UserDefaultsManager().doubleTapReaction = picked
    }

    /// What the row of the setting shows: the reaction a double tap puts now, or "Off".
    static var shownValue: String {
        return now() ?? String(localized: "quick_reaction_off")
    }

    // MARK: - What the setting offers (section 4.3)

    /// The choices of the setting, in their order: the quick reactions the rules offer now, then `every`, the button of
    /// the full list, then `off`.
    @objc(choicesWithHidingLivingBeings:)
    static func choices(hidingLivingBeings: Bool) -> [String] {
        return EmojiRules.quickReactions(hidingLivingBeings: hidingLivingBeings) + [every, off]
    }

    // MARK: - Which lines take it (section 2.2)

    /// Whether a double tap may react on `message` where it stands (`place`), the same lines over which the menu offers
    /// the bar and a tap on a chip toggles: every note of Saved Messages; a text or a file of a person with its id (the
    /// msgV3 hash, the file's id), ours or theirs; a text or a file of a group with its id, ours or a member's, not a
    /// private message, while we may react there (`groupMayReact`: a member, neither an observer nor out of the group).
    /// A call line, a service line, the private chat with a member and any line while messages are being chosen
    /// (`choosing`) take none.
    @objc(takes:in:groupMayReact:choosing:)
    static func takes(_ message: OCTMessageAbstract?, in place: QuickReactionPlace, groupMayReact: Bool,
                      choosing: Bool) -> Bool {
        // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a row from a push takes no reaction:
        // its text has not come, and a reaction names the text.
        guard let message = message, !message.isInvalidated, !choosing, message.messageCall == nil,
              !message.groupSystemMessage, message.messageText != nil || message.messageFile != nil,
              (message.messageText?.pushRow ?? 0) == 0 else {
            return false
        }
        switch place {
            case .saved:
                return true
            case .person:
                let id = message.messageFile != nil ? message.messageFile?.fileIdHex : message.messageText?.msgv3HashHex
                return id?.count == 64
            case .group:
                guard groupMayReact, !message.groupPrivateMessage else {
                    return false
                }
                if let file = message.messageFile {
                    return file.groupMsgIdHashHex?.count == 64
                }
                return (message.messageText?.messageId ?? 0) != 0
            case .memberPrivate:
                return false
        }
    }

    // MARK: - The parts of a message (section 2.3)

    /// Whether a double tap on the part the vectors name `part` reacts: on an `active` line (it takes one, nothing
    /// chosen, not Off).
    @objc(reactsOnPart:active:)
    static func reacts(onPart part: String, active: Bool) -> Bool {
        return active && QuickReactionPart(rawValue: part)?.reacts == true
    }

    /// Whether a tap on the part the vectors name `part` waits for the window of a double tap before it acts: on an
    /// active line only.
    @objc(waitsOnPart:active:)
    static func waits(onPart part: String, active: Bool) -> Bool {
        return active && QuickReactionPart(rawValue: part)?.waits == true
    }

    // MARK: - A screen reader (section 2.6)

    /// The name of the action that does what a double tap does: "React with E", or "Remove reaction E" where ours is E
    /// already (`ours`, our reaction on the message now).
    @objc(actionNameWithEmoji:ours:)
    static func actionName(emoji: String, ours: String?) -> String {
        // The emoji goes in as the words' argument: the words alone would be formatted with none, "(null)".
        return String(localized: ours == emoji ? "quick_reaction_remove" : "quick_reaction_react_with", emoji)
    }
}
