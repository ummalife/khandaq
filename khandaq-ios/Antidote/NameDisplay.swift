// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/**
 KHANDAQ (names, docs/NAMES.md §5.4): store raw, show clean. Realm keeps every name as it came; whatever shows,
 notifies, matches or derives a handle reads it here, cleaned (KhandaqNames.sanitizeIncomingName), with the label of
 the key ("Contact #A1B2C3", "Member #A1B2C3") when nothing is left. The raw values stay for storage, reports and
 diagnostics only, and scripts/check-names-ios.py keeps the screens off them.
 */
enum NameDisplay {
    private static let cleaned: NSCache<NSString, NSString> = {
        let cache = NSCache<NSString, NSString>()
        cache.countLimit = 4096
        return cache
    }()

    private static let shownText: NSCache<NSString, NSString> = {
        let cache = NSCache<NSString, NSString>()
        cache.countLimit = 1024
        return cache
    }()

    static var language: String {
        return AppLanguage.current
    }

    /// KHANDAQ (task 18, I9): another space opens: the names and texts of the closed one, as they came and cleaned,
    /// leave memory.
    static func forget() {
        cleaned.removeAllObjects()
        shownText.removeAllObjects()
    }

    /// sanitize_incoming_name of `raw`, cached by the raw value (NSString keys compare code unit by code unit): the
    /// lists redraw often.
    static func clean(_ raw: String?) -> String {
        guard let raw = raw, !raw.isEmpty else {
            return ""
        }
        if let hit = cleaned.object(forKey: raw as NSString) {
            return hit as String
        }
        let result = KhandaqNames.sanitizeIncomingName(raw)
        cleaned.setObject(result as NSString, forKey: raw as NSString)
        return result
    }

    /// The stand-in objcTox writes for a member it has no name for ("Peer 7"): no name. The number is not theirs.
    static func isPeerStandIn(_ raw: String) -> Bool {
        guard raw.hasPrefix("Peer ") else {
            return false
        }
        let digits = raw.dropFirst(5)
        return !digits.isEmpty && digits.allSatisfy { $0.isASCII && $0.isNumber }
    }

    /// The defaults the clients name a profile with ("Khandaq", "TRIfA…"), on the cleaned name: no name of its own.
    static func isDefaultName(_ clean: String) -> Bool {
        if clean.caseInsensitiveCompare("Khandaq") == .orderedSame {
            return true
        }
        return clean.count >= 5 && clean.prefix(5).caseInsensitiveCompare("TRIfA") == .orderedSame
    }

    /// A contact's cleaned name: their alias or name ("" when it cleans to nothing or is a default).
    static func contactCleanName(nickname: String?, name: String?, publicKey: String) -> String {
        for raw in [nickname, name] {
            guard let raw = raw, !raw.isEmpty,
                  raw.caseInsensitiveCompare(publicKey) != .orderedSame,
                  raw != KhandaqNames.keySuffix(publicKey) else {
                continue
            }
            let clean = clean(raw)
            if !clean.isEmpty, !isDefaultName(clean) {
                return clean
            }
        }
        return ""
    }

    /// A contact as every screen names them; "Contact #A1B2C3" when nothing is left.
    static func contact(nickname: String?, name: String?, publicKey: String) -> String {
        let clean = contactCleanName(nickname: nickname, name: name, publicKey: publicKey)
        return clean.isEmpty ? KhandaqNames.shownFallbackLabel(publicKey: publicKey, role: .contact, language: language) : clean
    }

    /// A member's cleaned name ("" for none, for the stand-in "Peer N" too).
    static func memberCleanName(_ raw: String?) -> String {
        guard let raw = raw, !isPeerStandIn(raw) else {
            return ""
        }
        return clean(raw)
    }

    /// A member of a group as every screen names them: "Member #A1B2C3" when nothing is left; without a key, the
    /// label of the peer number the screens had ("Member 7"), or "Member" alone.
    static func member(raw: String?, publicKey: String?, peerId: UInt32? = nil) -> String {
        let clean = memberCleanName(raw)
        if !clean.isEmpty {
            return clean
        }
        if let key = publicKey, key.count == 64 {
            return KhandaqNames.shownFallbackLabel(publicKey: key, role: .member, language: language)
        }
        if let peerId = peerId, peerId != UInt32.max {
            // A name: its number stays in 0 to 9 in every language (UX-1, CNT-10).
            return String(localizedKeepingDigits: "group_peer_fallback_format", Int(peerId))
        }
        return String(localized: "air_group_author_unknown")
    }

    /// Your own name as you see it: the same display path as everyone's (§7), "You" when nothing is left.
    static func own(_ raw: String?) -> String {
        let clean = clean(raw)
        return clean.isEmpty ? String(localized: "air_you") : clean
    }

    /// A group name, a topic or a file name as shown (§8): sanitize_display_text, cached; nil when nothing is left.
    static func text(_ raw: String?) -> String? {
        guard let raw = raw, !raw.isEmpty else {
            return nil
        }
        if let hit = shownText.object(forKey: raw as NSString) {
            return hit.length > 0 ? hit as String : nil
        }
        let result = KhandaqNames.sanitizeDisplayText(raw)
        shownText.setObject(result as NSString, forKey: raw as NSString)
        return result.isEmpty ? nil : result
    }

    /// A file's name as it is shown, typed and opened (§8): display-safe, "" when nothing is left.
    static func fileName(_ raw: String?) -> String {
        return text(raw) ?? ""
    }

    /// FSI … PDI around a name, group name or file name put into a sentence (§6.2).
    static func isolate(_ text: String) -> String {
        return KhandaqNames.isolate(text)
    }

    /// KHANDAQ (UX-1, CNT-09): a name said as one part of a longer line for a screen reader ("Amina, 9:41, See you"),
    /// isolated (§6.2) so that an Arabic name does not turn an English or a Russian line, nor a Latin name an Arabic
    /// one; "" for no name. A part that carries its isolation already (an author and their role, "Amina, moderator")
    /// is not wrapped again.
    static func spokenName(_ name: String?) -> String {
        guard let name = name, !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return ""
        }
        return name.unicodeScalars.contains(KhandaqNames.fsi) ? name : isolate(name)
    }

    /// The names of `keys` with " #A1B2C3" after each name that is another's or looks like it (§5.5): people are told
    /// apart by key, never by name. `names` is by key; the result too.
    static func disambiguated(_ names: [String: String]) -> [String: String] {
        let compared = names.mapValues { KhandaqNames.sharedNameKey($0) }
        var uses: [String: Int] = [:]
        for name in compared.values {
            uses[name, default: 0] += 1
        }
        var result = names
        for (key, name) in names where (compared[key].flatMap { uses[$0] } ?? 0) > 1 && key.count == 64 {
            result[key] = name + " #" + KhandaqNames.keySuffix(key)
        }
        return result
    }

    /// A name with the key suffix `disambiguated` added taken off again: what its handle is made from. "#" never
    /// occurs in a cleaned name.
    static func withoutKeySuffix(_ name: String) -> String {
        guard let hash = name.range(of: " #", options: .backwards),
              name[hash.upperBound...].count == KhandaqNames.fallbackKeyHexCharacters,
              name[hash.upperBound...].allSatisfy({ $0.isHexDigit }) else {
            return name
        }
        return String(name[..<hash.lowerBound])
    }
}

extension OCTFriend {
    /// The contact's name as every screen shows it: their alias or name, cleaned (docs/NAMES.md §5), else
    /// "Contact #A1B2C3".
    var displayName: String {
        return NameDisplay.contact(nickname: nickname, name: name, publicKey: publicKey)
    }

    /// The cleaned alias or name, "" when there is none of their own: the text an alias editor starts from, and what
    /// matching by name reads.
    var cleanName: String {
        return NameDisplay.contactCleanName(nickname: nickname, name: name, publicKey: publicKey)
    }
}

extension OCTGroupPeer {
    /// The member's name as every screen shows it: cleaned, else "Member #A1B2C3".
    var displayName: String {
        return NameDisplay.member(raw: peerName, publicKey: peerPublicKeyHex, peerId: UInt32(bitPattern: peerId))
    }
}

extension OCTGroupMember {
    /// The member's name as every screen shows it: cleaned, else "Member #A1B2C3".
    var displayName: String {
        return NameDisplay.member(raw: name, publicKey: publicKeyHex)
    }
}
