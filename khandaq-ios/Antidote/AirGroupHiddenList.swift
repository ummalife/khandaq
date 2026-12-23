// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/**
 KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md sections 5 and 6): what a member sees of a group whose member list is hidden
 from them (OCTSubmanagerGroups.groupMemberListHiddenFromUs), over the rules of OCTGroupHiddenList: the rows of Members
 and its search, the members "@" offers, and Add to contacts. The founder and the moderators are known by the role the
 list gives each (AirGroupMember.role: toxcore's while it lists them, else the one kept). The numbers do not come
 here: they stay counted over every member (rule 19).
 */
enum AirGroupHiddenList {
    /// The founder or a moderator, by the role the list knows them by.
    static func isManager(_ member: AirGroupMember) -> Bool {
        return OCTGroupPhoto.isManager(role: member.role.rawValue)
    }

    /// Rule 18: of the rows, in their order, the founder, the moderators and you while the list is hidden from us; every
    /// row otherwise. The search finds what this gives (rule 20).
    static func listed(_ members: [AirGroupMember], hidden: Bool) -> [AirGroupMember] {
        guard hidden else {
            return members
        }
        return members.filter { OCTGroupHiddenList.shows(hiddenView: true, manager: isManager($0), you: $0.isSelf) }
    }

    /// Rule 21: of the members "@" offers today, in their order, the founder, the moderators and the authors of a message
    /// this device keeps in the group's log (`authors`, keys in upper case) while the list is hidden from us; every one
    /// otherwise.
    static func mentionable(_ members: [AirGroupMember], hidden: Bool, authors: Set<String>) -> [AirGroupMember] {
        guard hidden else {
            return members
        }
        return members.filter {
            OCTGroupHiddenList.mentionable(hiddenView: true, manager: isManager($0), author: authors.contains($0.publicKey.uppercased()))
        }
    }

    /// The authors of the messages this device keeps in the group's log, by the key each entry kept of its author
    /// (AirGroupTranscript.authorKey(of:)), in upper case; service lines name nobody here.
    ///
    /// KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): nor does a row of the history nobody
    /// confirmed (`withheld`, AirGroupTranscript.withholdsAuthor): the key it names is what the member who relayed it
    /// put there. `withheld` is asked only of a row the history brought, and only while no other row names its key: a
    /// live row withholds nothing, and the question reads the proofs this device keeps.
    static func authors(of messages: [OCTMessageAbstract], withheld: (OCTMessageAbstract) -> Bool) -> Set<String> {
        var keys = Set<String>()
        var relayed: [(key: String, message: OCTMessageAbstract)] = []
        for message in messages where !message.isInvalidated && !message.groupSystemMessage {
            let key = AirGroupTranscript.authorKey(of: message).uppercased()
            if key.isEmpty {
                continue
            }
            if message.groupHistorySync {
                relayed.append((key, message))
            }
            else {
                keys.insert(key)
            }
        }
        for (key, message) in relayed where !keys.contains(key) && !withheld(message) {
            keys.insert(key)
        }
        return keys
    }

    /// The same for a chat, read from the profile; `submanagerGroups` says which rows of its history nobody confirmed.
    static func authors(in chat: OCTChat, submanagerObjects: OCTSubmanagerObjects,
                        submanagerGroups: OCTSubmanagerGroups) -> Set<String> {
        guard !chat.isInvalidated else {
            return []
        }
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO", chat.uniqueIdentifier)
        return authors(of: submanagerObjects.messages(predicate: predicate).allObjects()) { message in
            AirGroupTranscript.withholdsAuthor(of: message, in: chat, groups: submanagerGroups)
        }
    }

    /// The words under the rows while the list leaves some out (rule 18).
    static var othersHiddenText: String {
        return String(localized: "air_hidden_list_others")
    }
}
