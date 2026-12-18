// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import UIKit

enum GroupJoinHelper {
    /// The group key in a scanned or pasted text: a group link of any form through the one link parser (docs/LINKS.md;
    /// a person's link and a damaged link are no group), else the bare 64 hex digits of a key, spaces and line breaks
    /// aside.
    static func normalizedGroupChatIdHex(from string: String) -> String? {
        // KHANDAQ (links, task 11): the links are KhandaqLink's (khandaq:group:, khandaq://group/, tox:<64 hex> and
        // https://khandaq.org/g#...), no longer read here by hand.
        switch KhandaqLink.find(string) {
            case .link(let target):
                return target.kind == "g" ? target.ident : nil
            case .refused(let refusal, _) where refusal.isOurs:
                // One of our links, damaged or too new: no key is dug out of it.
                return nil
            case .refused:
                break
        }
        let candidate = string.trimmingCharacters(in: .whitespacesAndNewlines)
        let hex = candidate.filter { character in
            guard let scalar = character.unicodeScalars.first else {
                return false
            }
            return CharacterSet(charactersIn: "0123456789ABCDEFabcdef").contains(scalar)
        }

        guard hex.count == 64 else {
            return nil
        }

        return hex.uppercased()
    }

    /// The name a profile has in a group it joins: its Tox name, else the name of the profile, the app's
    /// name only when both are empty. KHANDAQ (#15): the Tox name can be empty (an account made without
    /// one), and every member then saw "Khandaq", the name of the founder of Khandaq Community too.
    static func peerName(userName: String?, profileName: String?) -> String {
        if let name = userName, !name.isEmpty {
            return name
        }
        // KHANDAQ (names, docs/NAMES.md §3.4): the profile's folder name, cleaned, only when that leaves a valid name.
        if let profile = OwnNameCheck.implicitName(fromProfile: profileName) {
            return profile
        }
        return "Khandaq"
    }

    /// Read clipboard only from an explicit user action (e.g. Join by ID). iOS 16+ prompts on pasteboard access.
    static func readGroupIdFromClipboard() -> String? {
        guard let raw = AppPasteboard.current.string else {
            return nil
        }

        return normalizedGroupChatIdHex(from: raw)
    }
}
