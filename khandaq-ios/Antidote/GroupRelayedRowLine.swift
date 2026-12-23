// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (owner, D3 of 22.12.2026; GRP-29, DESIGN-ngc-signed-history-sync.md section 13): what stands over the bubble
/// of a group's row that names nobody, and what VoiceOver says for it. Such a row came through the history and nothing
/// proved its author (OCTSubmanagerGroups isGroupMessageAttributable). Its line names the author it claims with a
/// question mark and the member that relayed it, "Amina? (via Yusuf)"; "Author not confirmed (via Yusuf)" when this
/// device knows no name for the key it claims; "Author not confirmed" alone for a row kept without the member that
/// relayed it. Only its bubble says so, and the preview that draws the bubble. Outside them (rule 5) the list of chats
/// and a search say "Author not confirmed" over its words, it never notifies, and the head of a reply and a forward
/// name nobody. Android's GroupRelayedRowLine keeps the same rule.
///
/// `of` is the rule, held to tools/relayed-rows/relayed_row_vectors.json; `ofRow` applies it to a row of this device
/// with the members it knows.
struct GroupRelayedRowLine: Equatable {
    /// What the line is: the author's, to which none of this applies, or one of the three lines of rule 2.
    enum Shows: String {
        case author
        case claimedVia
        case notConfirmedVia
        case notConfirmed
    }

    /// What this device knows of a member by their key: the alias it gave them and the name they gave themselves.
    struct Known: Equatable {
        let alias: String?
        let name: String?
    }

    /// The words of rule 7 in one language, with the placeholders of the app's strings, and that language, whose
    /// labels of a key and whose digits and direction the line is written with.
    struct Words {
        let claimedVia: String
        let notConfirmedVia: String
        let notConfirmed: String
        let claimedViaSpoken: String
        let notConfirmedViaSpoken: String
        let language: String

        /// The words of `language` as the app's strings have them.
        static func of(language: String) -> Words {
            return Words(claimedVia: AppStrings.string("air_group_author_claimed_via", language: language),
                         notConfirmedVia: AppStrings.string("air_group_author_unconfirmed_via", language: language),
                         notConfirmed: AppStrings.string("air_group_author_unconfirmed", language: language),
                         claimedViaSpoken: AppStrings.string("air_group_author_claimed_via_spoken", language: language),
                         notConfirmedViaSpoken: AppStrings.string("air_group_author_unconfirmed_via_spoken",
                                                                  language: language),
                         language: language)
        }
    }

    let shows: Shows
    /// The name the line gives the author it claims, cleaned and not isolated; nil for none.
    let name: String?
    /// What stands over the bubble; nil for `.author`, whose line is the author's name as over any row.
    let line: String?
    /// What VoiceOver says for it, the question mark in words; nil for `.author`.
    let spoken: String?

    /// Rules 1 to 3 of section 13: the line of a row of a group that claims the author of `claims`.
    ///
    /// - Parameters:
    ///   - proved: whether its author is proved: by a signature (sections 4.4 and 11) or by the author's own copy.
    ///   - via: the key of the member whose packet stored it; nil when the row keeps none.
    ///   - ours: the key this device has in the group.
    ///   - members: what this device knows of the member of a key; nil for a key it does not know.
    static func of(proved: Bool, claims: String?, via: String?, ours: String?,
                   members: (String) -> Known?, words: Words) -> GroupRelayedRowLine {
        let claimed = (claims ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let relayedBy = (via ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        // Rule 1: a row its author relayed is theirs, as the transport authenticated that member (section 10).
        if proved || (!relayedBy.isEmpty && relayedBy.caseInsensitiveCompare(claimed) == .orderedSame) {
            return GroupRelayedRowLine(shows: .author, name: nil, line: nil, spoken: nil)
        }
        if relayedBy.isEmpty {
            return notConfirmed(words)
        }
        // Rule 3: each name isolated on its own; the question mark, "(via" and ")" stand outside.
        let relayer = KhandaqNames.isolate(memberName(of: relayedBy, ours: ours, members: members)
            ?? KhandaqNames.shownFallbackLabel(publicKey: relayedBy, role: .member, language: words.language))
        if let name = memberName(of: claimed, ours: ours, members: members) {
            let isolated = KhandaqNames.isolate(name)
            return GroupRelayedRowLine(shows: .claimedVia,
                                       name: name,
                                       line: format(words.claimedVia, [isolated, relayer], words),
                                       spoken: format(words.claimedViaSpoken, [isolated, relayer], words))
        }
        return GroupRelayedRowLine(shows: .notConfirmedVia,
                                   name: nil,
                                   line: format(words.notConfirmedVia, [relayer], words),
                                   spoken: format(words.notConfirmedViaSpoken, [relayer], words))
    }

    /// The line of a row this device keeps as naming nobody. A row its author relayed is named as it comes (inbox #88,
    /// K-01: the author's relayed copy proves it); one this device still keeps so says "Author not confirmed", without
    /// the member, as Android says it of such a row.
    static func ofStored(claims: String?, via: String?, ours: String?,
                         members: (String) -> Known?, words: Words) -> GroupRelayedRowLine {
        let line = of(proved: false, claims: claims, via: via, ours: ours, members: members, words: words)
        return line.shows == .author ? notConfirmed(words) : line
    }

    /// The line over a row of this device that names nobody, with the members it knows now, in the app's language. A
    /// member of a group has no alias of their own on iOS, as on Android: each name is the one the member gave
    /// themselves as the members list has it (AirGroupMember.cleanName, toxcore's, never a row's), and never the name
    /// the row came with. `ours`: the key this device has in the group.
    static func ofRow(_ message: OCTMessageAbstract, members list: [AirGroupMember],
                      ours: String?) -> GroupRelayedRowLine {
        return ofStored(claims: AirGroupTranscript.authorKey(of: message),
                        via: message.groupRelayerPubkey,
                        ours: ours,
                        members: { key in known(key, in: list) },
                        words: Words.of(language: NameDisplay.language))
    }

    // MARK: - Private

    private static func known(_ key: String, in list: [AirGroupMember]) -> Known? {
        guard let member = list.first(where: {
            !$0.isSelf && !$0.publicKey.isEmpty && $0.publicKey.caseInsensitiveCompare(key) == .orderedSame
        }) else {
            return nil
        }
        // A list made without the cleaned names has the name in `name` (AirGroupMember.cleanName).
        return Known(alias: nil, name: member.cleanName ?? member.name)
    }

    /// Rule 3: the name this device gives a member: the alias it gave them, else the name they gave themselves. A word
    /// for nobody or for whoever uses the device is no name, and our own key has none.
    private static func memberName(of key: String, ours: String?, members: (String) -> Known?) -> String? {
        let own = (ours ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty, own.isEmpty || key.caseInsensitiveCompare(own) != .orderedSame,
              let known = members(key) else {
            return nil
        }
        let alias = NameDisplay.clean(known.alias)
        if !alias.isEmpty {
            return alias
        }
        let name = ReplyHeads.carriedName(known.name)
        return name.isEmpty ? nil : name
    }

    private static func notConfirmed(_ words: Words) -> GroupRelayedRowLine {
        return GroupRelayedRowLine(shows: .notConfirmed, name: nil, line: words.notConfirmed,
                                   spoken: words.notConfirmed)
    }

    private static func format(_ text: String, _ names: [CVarArg], _ words: Words) -> String {
        return AppDigits.format(text, locale: nil, arguments: names, language: words.language)
    }
}
