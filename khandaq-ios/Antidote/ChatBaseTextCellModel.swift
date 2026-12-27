// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

struct LocationMessage {
    private static let prefix = "khandaq-location:"
    private static let legacyPattern = #"my\s+Location:\s*([-\d.]+)\s*,\s*([-\d.]+)"#

    static func payload(latitude: Double, longitude: Double) -> String {
        String(format: "\(prefix)%.5f,%.5f", latitude, longitude)
    }

    /// KHANDAQ (owner, 28.11): what a place sent as a message is called on screen: over its coordinates in the
    /// conversation, in the quote of a reply to it, in the list of chats and in Maps.
    static var title: String {
        String(localized: "chat_location_title")
    }

    /// The coordinates as every client shows them: five decimals, a point for the decimal mark in any language.
    static func coordinatesText(latitude: Double, longitude: Double) -> String {
        String(format: "%.5f, %.5f", latitude, longitude)
    }

    /// The quote of a reply to a place, and anything else that names one in a line: "Location · 41.00824, 28.97836".
    /// The header of a reply carries the wire text from every client, and each reader words it in its own language.
    static func caption(latitude: Double, longitude: Double) -> String {
        title + " · " + coordinatesText(latitude: latitude, longitude: longitude)
    }

    static func parse(_ text: String) -> (latitude: Double, longitude: Double)? {
        if text.hasPrefix(prefix) {
            return parseSent(text)
        }

        if let regex = try? NSRegularExpression(pattern: legacyPattern, options: [.caseInsensitive]),
           let match = regex.firstMatch(in: text, options: [], range: NSRange(text.startIndex..., in: text)),
           match.numberOfRanges == 3,
           let latRange = Range(match.range(at: 1), in: text),
           let lonRange = Range(match.range(at: 2), in: text) {
            return coordinatesFromPair("\(text[latRange]),\(text[lonRange])")
        }

        return nil
    }

    /// KHANDAQ (21.12.2026): the place `text` is in the form every client sends (payload), nil for any other text: the
    /// start of the words alone, no regular expression (MessageSearchHighlighter.shownWords reads every message).
    static func parseSent(_ text: String) -> (latitude: Double, longitude: Double)? {
        guard text.hasPrefix(prefix) else {
            return nil
        }
        return coordinatesFromPair(String(text.dropFirst(prefix.count)))
    }

    private static func coordinatesFromPair(_ pair: String) -> (latitude: Double, longitude: Double)? {
        let parts = pair.split(separator: ",", maxSplits: 1).map(String.init)
        guard parts.count == 2,
              let latitude = Double(parts[0].trimmingCharacters(in: .whitespaces)),
              let longitude = Double(parts[1].trimmingCharacters(in: .whitespaces)) else {
            return nil
        }
        return (latitude, longitude)
    }
}

/// KHANDAQ (0.2.61): one reaction under an entry as its chip shows it: the emoji, how many people chose
/// it, and whether we are one of them.
struct AirReactionChip: Equatable {
    let emoji: String
    let count: Int
    let own: Bool
    /// KHANDAQ (inbox #172): who chose it, in the order they did (ChatReactionsFormat.ownActor for us, a member's key in a
    /// group, the person's in a chat with them), as reactionsJSON keeps them, without those the rules hide here.
    var actors: [String]
    /// KHANDAQ (inbox #172): in a group, the faces of those who chose it while they are at most
    /// ChatReactionsFormat.facesAtMost (ChatGroupController.facedChips); none in a chat with a person.
    var faces: [AirReactionFace]

    init(emoji: String, count: Int, own: Bool, actors: [String] = [], faces: [AirReactionFace] = []) {
        self.emoji = emoji
        self.count = count
        self.own = own
        self.actors = actors
        self.faces = faces
    }

    /// What the chip says: the emoji, with the count once more than one person chose it, in the digits of the app's
    /// language (UX-1, CNT-10).
    var text: String {
        return count > 1 ? "\(emoji) \(AppDigits.number(count))" : emoji
    }

    /// KHANDAQ (inbox #172): what a screen reader hears of the chip: its words, or with faces the emoji and the names of
    /// the faces in their order, "You" for yours: "👍, You, Amina".
    var spokenText: String {
        guard !faces.isEmpty else {
            return text
        }
        let names = faces.map { $0.isYou ? String(localized: "air_you") : NameDisplay.spokenName($0.name) }
        return ([emoji] + names).joined(separator: SpokenJoin.current.parts)
    }

    /// KHANDAQ (inbox #172): the words on the chip: the emoji alone where the faces stand in place of the count.
    var shownText: String {
        return faces.isEmpty ? text : emoji
    }
}

/// KHANDAQ (#192): reads OCTMessageAbstract.reactionsJSON ([{"e":emoji,"p":[actors]}]) for the chips under
/// an entry (AirReactionChipsView), and says them in words, e.g. "❤️ 2  👍".
enum ChatReactionsFormat {
    /// The actor that stands for us in reactionsJSON.
    static let ownActor = "-OWN-"

    /// The reactions in their order, each with the people who chose it; none for none. KHANDAQ (task 27): a reaction
    /// whose emoji the rules hide is not drawn, nor counted (EmojiShown). KHANDAQ (GRP-09,
    /// docs/DESIGN-group-mentions-hidden.md 3.3 rule 4): nor one of a member in `hiding`, whose reactions are kept.
    static func chips(from reactionsJSON: String?, hiding: [String] = []) -> [AirReactionChip] {
        guard let json = reactionsJSON, !json.isEmpty,
              let data = json.data(using: .utf8),
              let arr = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
            return []
        }
        return arr.compactMap { entry in
            guard let emoji = entry["e"] as? String, !emoji.isEmpty, EmojiShown.offered(emoji),
                  let all = entry["p"] as? [String] else {
                return nil
            }
            let actors = shown(all, hiding: hiding)
            guard !actors.isEmpty else {
                return nil
            }
            return AirReactionChip(emoji: emoji, count: actors.count, own: actors.contains(ownActor), actors: actors)
        }
    }

    /// KHANDAQ (inbox #172; design/DESIGN.md, "Who reacted, in a group"): a chip of a group shows the faces of those who
    /// chose it while they are this many at most; from one more on it shows its count.
    static let facesAtMost = 3

    /// KHANDAQ (inbox #172): who reacted with what, one pair a person and emoji, as the list of who reacted shows them:
    /// you first (`isYou`: ownActor, or your key in the group), then the others in the order of the chips and, within a
    /// chip, in the order they chose it. One person twice under one emoji (you by the marker and by your key) is one pair.
    static func whoReacted(_ chips: [AirReactionChip], isYou: (String) -> Bool) -> [(actor: String, emoji: String)] {
        var yours: [(actor: String, emoji: String)] = []
        var others: [(actor: String, emoji: String)] = []
        for chip in chips {
            var seen = Set<String>()
            for actor in chip.actors {
                let you = isYou(actor)
                guard seen.insert(you ? ownActor : actor.uppercased()).inserted else {
                    continue
                }
                if you {
                    yours.append((actor, chip.emoji))
                }
                else {
                    others.append((actor, chip.emoji))
                }
            }
        }
        return yours + others
    }

    /// KHANDAQ (MSG-46; design/DESIGN.md, "Who reacted"): who reacted with what (whoReacted), each with when it was
    /// given, in seconds, as `times` keep it (AirReactionTimes.givenAt): 0 where none was kept.
    static func whoReacted(_ chips: [AirReactionChip], times: AirReactionTimes, nowSec: Int64,
                           isYou: (String) -> Bool) -> [(actor: String, emoji: String, at: Int64)] {
        return whoReacted(chips, isYou: isYou).map {
            (actor: $0.actor, emoji: $0.emoji, at: times.givenAt($0.actor, nowSec: nowSec))
        }
    }

    /// KHANDAQ (GRP-09): `actors` without the members in `hiding` (keys in any case).
    static func shown(_ actors: [String], hiding: [String]) -> [String] {
        guard !hiding.isEmpty else {
            return actors
        }
        return actors.filter { actor in !hiding.contains { $0.caseInsensitiveCompare(actor) == .orderedSame } }
    }

    /// The chips in words, "❤️ 2  👍"; nil for none. KHANDAQ (inbox #172): a chip with faces says their names
    /// (AirReactionChip.spokenText).
    static func display(of chips: [AirReactionChip]) -> String? {
        return chips.isEmpty ? nil : chips.map { $0.spokenText }.joined(separator: "  ")
    }

    static func display(from reactionsJSON: String?) -> String? {
        return display(of: chips(from: reactionsJSON))
    }

    /// The emoji the local user currently reacted with (the "-OWN-" actor), or nil; nil for one the rules hide.
    static func ownEmoji(from reactionsJSON: String?) -> String? {
        return keptOwnEmoji(from: reactionsJSON).flatMap { EmojiShown.offered($0) ? $0 : nil }
    }

    /// KHANDAQ (MSG-45, task 52): our emoji as the message keeps it, one the rules hide too; nil for none. Whether a
    /// double tap changed ours is read by it (QuickReactionTaps).
    static func keptOwnEmoji(from reactionsJSON: String?) -> String? {
        guard let json = reactionsJSON, !json.isEmpty,
              let data = json.data(using: .utf8),
              let arr = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
            return nil
        }
        for entry in arr {
            if let actors = entry["p"] as? [String], actors.contains(ownActor) {
                return entry["e"] as? String
            }
        }
        return nil
    }
}

/// KHANDAQ (MSG-46, 26.12.2026; design/DESIGN.md, "Who reacted"): when the reactions of a group's message were given,
/// as reactionsJSON keeps them in its entry of the times (OCTSubmanagerGroupsImpl): "t" the time of each member's
/// newest packet and "s" when their reaction as it stands now was given, in seconds by the member's key, ours under
/// ChatReactionsFormat.ownActor. An album's are those of its rows and its caption, each person's from the first row
/// that keeps one, as Android merges them (MediaAlbum.mergedReactions).
struct AirReactionTimes: Equatable {
    private var sent: [String: Int64] = [:]
    private var given: [String: Int64] = [:]

    /// The times kept in `reactionsJSONs`: a message's own, or an album's rows and caption in their order.
    init(_ reactionsJSONs: [String?]) {
        for json in reactionsJSONs {
            guard let json = json, !json.isEmpty, let data = json.data(using: .utf8),
                  let entries = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
                continue
            }
            for entry in entries {
                guard let packets = entry["t"] as? [String: Any] else {
                    continue
                }
                AirReactionTimes.add(packets, to: &sent)
                if let picked = entry["s"] as? [String: Any] {
                    AirReactionTimes.add(picked, to: &given)
                }
            }
        }
    }

    /// When the reaction of `actor` was given, in seconds: the time kept for it; for a reaction kept before that was
    /// kept, the time of the member's newest packet, never later than `nowSec`; 0 for none, never a guess (a build
    /// before 01.12.2026 sends no time; a profile restored from a backup keeps none, docs/PROFILE-BACKUP.md 4.7).
    func givenAt(_ actor: String, nowSec: Int64) -> Int64 {
        if let at = AirReactionTimes.time(of: actor, in: given) {
            return at
        }
        if let at = AirReactionTimes.time(of: actor, in: sent) {
            return min(at, nowSec)
        }
        return 0
    }

    /// The times of `times` into `kept`, of each person who has none there yet; a time no packet can carry is none.
    private static func add(_ times: [String: Any], to kept: inout [String: Int64]) {
        for (actor, value) in times where kept[actor] == nil {
            if let seconds = (value as? NSNumber)?.int64Value, seconds > 0, seconds <= Int64(UInt32.max) {
                kept[actor] = seconds
            }
        }
    }

    /// The time `times` keep for `actor`, a key in any case.
    private static func time(of actor: String, in times: [String: Int64]) -> Int64? {
        return times[actor] ?? times.first { $0.key.caseInsensitiveCompare(actor) == .orderedSame }?.value
    }
}

/// KHANDAQ (MSG-46, docs/MESSAGE-MENU.md 3.6): the line of reactions at the bottom of the menu of a group's message: as
/// many reactions as the list of who reacted has rows, their emoji (three at most, each once, in the order of the
/// chips) and the faces of the members of its first rows (three at most, each once: you first). Android:
/// AirReactionWho.Line.
struct AirReactionLine: Equatable {
    /// The rows of Who reacted, one a reaction: a member twice in an album that holds two of theirs.
    let count: Int
    let emoji: [String]
    /// Whose faces it shows, as the rows of Who reacted name them (ChatReactionsFormat.ownActor for yours).
    let faces: [String]

    /// The most emoji and faces the line shows, as many as a chip shows faces.
    static let most = ChatReactionsFormat.facesAtMost

    /// The line of the menu of a message whose chips are `chips` (an album's of all its rows and its caption, as its
    /// chips merge them): in a group only, and never for a private message of one, which takes no reactions; nil for
    /// no line, so none in a chat with a person and none in Saved Messages.
    static func menuLine(_ chips: [AirReactionChip], inGroup: Bool, privateMessage: Bool,
                         isYou: (String) -> Bool) -> AirReactionLine? {
        guard inGroup, !privateMessage else {
            return nil
        }
        let rows = ChatReactionsFormat.whoReacted(chips, isYou: isYou)
        guard !rows.isEmpty else {
            return nil
        }
        // Each person once, you by the marker or by your key alike, a key in any case.
        var faces: [String] = []
        var seen = Set<String>()
        for row in rows where faces.count < most {
            if seen.insert(isYou(row.actor) ? ChatReactionsFormat.ownActor : row.actor.uppercased()).inserted {
                faces.append(row.actor)
            }
        }
        var emoji: [String] = []
        for chip in chips where emoji.count < most && !emoji.contains(chip.emoji) {
            emoji.append(chip.emoji)
        }
        return AirReactionLine(count: rows.count, emoji: emoji, faces: faces)
    }

    /// The count in the words of the app's language, a plural: "3 reactions".
    var words: String {
        return String(localized: "air_reactions_count", count)
    }

    /// What a screen reader hears of the line: its emoji, its words and the names of its faces (`names`, "You" for
    /// yours), between the parts of the app's language: "👍 ❤️ 3 reactions, You, <name>".
    func spoken(names: [String]) -> String {
        return ([(emoji + [words]).joined(separator: " ")] + names).joined(separator: SpokenJoin.current.parts)
    }
}

class ChatBaseTextCellModel: ChatMovableDateCellModel {
    var message: String = ""
    var searchHighlight: String?
    var locationLatitude: Double?
    var locationLongitude: Double?
    var replyMeta: MessageReplyHelper.ReplyMeta?
    var onReplyQuoteTap: (() -> Void)?
    /// KHANDAQ (#192, 0.2.61): the reactions under the text, as chips; none for none.
    var reactionChips: [AirReactionChip] = []
    /// The reactions in words ("❤️ 2  👍"), nil for none: what VoiceOver says of the chips.
    var reactionsDisplay: String? {
        return ChatReactionsFormat.display(of: reactionChips)
    }
    /// KHANDAQ (#208): own outgoing text message that can be edited (ChatMessageEditRules); a reply keeps its quote.
    var canEdit: Bool = false
    /// KHANDAQ (#208): message was edited — render an «изменено» marker after the text.
    var edited: Bool = false

    var hasLocation: Bool {
        locationLatitude != nil && locationLongitude != nil
    }
}
