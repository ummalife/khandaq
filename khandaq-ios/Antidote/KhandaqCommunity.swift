// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// The marks a profile keeps about Khandaq Community (AirLocalStore, in air-local.json next to the profile).
/// They only ever become true.
protocol KhandaqCommunityMarks: AnyObject {
    var communityAutoJoinDone: Bool { get }
    var communityLeft: Bool { get }
    /// KHANDAQ (0.2.60): the sound the auto-join of 0.2.57 turned off is on again (restoreSound).
    var communitySoundRestored: Bool { get }
    func setCommunityAutoJoinDone()
    func setCommunitySoundRestored()
    /// True when the mark was not set before.
    @discardableResult
    func setCommunityLeft() -> Bool
}

/// KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 7): the mark of Got it on the card of Khandaq Community, kept with
/// the profile (AirLocalStore, in air-local.json). It only ever becomes true.
protocol CommunityHintMarks: AnyObject {
    var communityHintSeen: Bool { get }
    func setCommunityHintSeen()
}

/// KHANDAQ (0.2.57): Khandaq Community, the official group of the app (SPEC-community, part B). Every profile
/// joins it once by itself, and never again once the person has left it. Since 0.2.60 the group is heard like
/// any other (owner, 2026-11-18: people missed it); 0.2.57-0.2.59 muted it on the join. Wherever a group's name shows
/// it is "Khandaq Community", and its row stands at the top of the chat list (owner, 2026-11-16); otherwise it
/// is a group like any other: the dossier, the mute switch, leaving and moderation are those of every group.
/// Its founder is our bot on khandaq.org, whose state keeps the chat id, so the id is compiled in. The join
/// needs the toxcore that looks a group up by its chat id (e24bb519): without it the group stays in "joining".
enum KhandaqCommunity {
    /// The chat id of the group, 64 hexadecimal characters in upper case.
    static let chatIdHex = "CFF1995F235303B88C4EF1CE903DCEDC77CEAC82DD1323DAB2CACD2EF840646F"

    /// The group's name, the same in every language: a name, not a phrase to translate.
    static let displayName = "Khandaq Community"

    static func isCommunity(chatIdHex id: String?) -> Bool {
        return id?.uppercased() == chatIdHex
    }

    static func isCommunity(_ chat: OCTChat?) -> Bool {
        guard let chat = chat, !chat.isInvalidated, chat.isGroup else {
            return false
        }
        return isCommunity(chatIdHex: chat.groupChatIdHex)
    }

    /// `displayName` when `chat` is the group, else nil, and the caller names any other group as before. The
    /// name the group's state gives is not used: its topic said "Official Khandaq community · Be kind, no spam
    /// or ads · …", the list showed the topic, and the profile stores the topic as the name when the group
    /// gave none (OCTRealmManager updateGroupTopic).
    static func displayName(for chat: OCTChat?) -> String? {
        return isCommunity(chat) ? displayName : nil
    }

    /// `displayName` when a group invitation (toxcore's invite data, which starts with the group's chat id) is
    /// to the group, else nil.
    static func displayName(forInviteData data: Data) -> String? {
        guard data.count >= 32 else {
            return nil
        }
        let id = data.prefix(32).map { String(format: "%02X", $0) }.joined()
        return isCommunity(chatIdHex: id) ? displayName : nil
    }

    /// Whether to join it now (item 1): this profile's node is connected, the profile never joined it by
    /// itself before (autoJoinDone) nor left it (left), and it is not in it already, by hand or from an
    /// earlier join.
    static func shouldAutoJoin(connected: Bool, autoJoinDone: Bool, left: Bool, alreadyInGroup: Bool) -> Bool {
        return connected && !autoJoinDone && !left && !alreadyInGroup
    }

    /// Joins it through `join` when shouldAutoJoin says so. `join` gives the group once it exists here,
    /// toxcore having taken the join, and nil when it did not. Only then is the join marked done; a join that
    /// failed marks nothing, so the next start or connection tries again. The group keeps its sound (0.2.60).
    /// Returns the group it joined.
    @discardableResult
    static func autoJoin<Group>(marks: KhandaqCommunityMarks,
                                connected: Bool,
                                alreadyInGroup: Bool,
                                join: () -> Group?) -> Group? {
        guard shouldAutoJoin(connected: connected,
                             autoJoinDone: marks.communityAutoJoinDone,
                             left: marks.communityLeft,
                             alreadyInGroup: alreadyInGroup) else {
            return nil
        }
        guard let group = join() else {
            return nil
        }
        marks.setCommunityAutoJoinDone()
        return group
    }

    /// KHANDAQ (0.2.60): the auto-join of 0.2.57-0.2.59 muted the group; the owner turned its sound on for
    /// everybody (2026-11-18). Once per profile the group that join muted is heard again. A profile that never
    /// joined it by itself, or left it, keeps what it has: a group joined by hand was muted by hand. A mute the
    /// person turned on again after the join cannot be told from the join's own, and is lifted all the same.
    /// `chat` gives the group's chat when it is in this profile, and nil while it is not here yet: then nothing
    /// is marked, and the next start or connection looks again. True when it turned the sound on.
    @discardableResult
    static func restoreSound<Group>(marks: KhandaqCommunityMarks,
                                    chat: () -> Group?,
                                    isSilent: (Group) -> Bool,
                                    unmute: (Group) -> Void) -> Bool {
        guard !marks.communitySoundRestored else {
            return false
        }
        var unmuted = false
        if marks.communityAutoJoinDone && !marks.communityLeft {
            guard let group = chat() else {
                return false
            }
            if isSilent(group) {
                unmute(group)
                unmuted = true
            }
        }
        marks.setCommunitySoundRestored()
        return unmuted
    }

    /// restoreSound for this session's profile, at every start and connection until it is done.
    @discardableResult
    static func restoreSoundIfDue(manager: OCTManager, marks: KhandaqCommunityMarks = AirLocalStore.shared,
                                  store: AirLocalStore = .shared) -> Bool {
        let unmuted = restoreSound(marks: marks,
                                   chat: { () -> OCTChat? in
                                       let chats = manager.objects.chats(predicate: NSPredicate(format: "isGroup == YES AND groupChatIdHex ==[c] %@", chatIdHex))
                                       for index in 0..<chats.count where !chats[index].isInvalidated {
                                           return chats[index]
                                       }
                                       return nil
                                   },
                                   store: store,
                                   groups: manager.groups)
        if unmuted {
            log("Community: its sound is on again; the join of an earlier version had turned it off")
        }
        return unmuted
    }

    /// KHANDAQ (mute for a time, 30.11.2026): restoreSound over the group's muted_until (docs/SOUNDS.md, rule 11): it
    /// lifts only a mute for good (muted_until >= FOREVER, or the old switch where no muted_until was written yet),
    /// the kind the auto-join of 0.2.57 to 0.2.59 left, and never a mute for a time: only the person sets one.
    @discardableResult
    static func restoreSound(marks: KhandaqCommunityMarks, chat: () -> OCTChat?, store: AirLocalStore,
                             groups: OCTSubmanagerGroups?) -> Bool {
        return restoreSound(marks: marks,
                            chat: chat,
                            isSilent: { ChatMute.isForever(ChatNotifications.mutedUntil(of: $0, store: store)) },
                            unmute: { ChatNotifications.setMutedUntil(0, for: $0, groups: groups, store: store) })
    }

    /// A group was left (item 3): when it is Khandaq Community it is never joined by itself again, however it
    /// was joined, across restarts. True when that changed the marks.
    @discardableResult
    static func noteGroupLeft(chatIdHex id: String?, marks: KhandaqCommunityMarks) -> Bool {
        return isCommunity(chatIdHex: id) && marks.setCommunityLeft()
    }

    /// The person leaves `chat` and it is removed: called before it goes, while the chat can still be read.
    static func willLeave(_ chat: OCTChat, marks: KhandaqCommunityMarks = AirLocalStore.shared) {
        guard !chat.isInvalidated, chat.isGroup else {
            return
        }
        if noteGroupLeft(chatIdHex: chat.groupChatIdHex, marks: marks) {
            log("Community: left; it is not joined by itself again")
        }
    }

    /// The chat of the group when this profile is in it: in the list, with the number toxcore gave it.
    static func joinedChat(in objects: OCTSubmanagerObjects) -> OCTChat? {
        let chats = objects.chats(predicate: NSPredicate(format: "isGroup == YES AND groupChatIdHex ==[c] %@", chatIdHex))
        for index in 0..<chats.count {
            let chat = chats[index]
            if !chat.isInvalidated && chat.groupNumber >= 0 {
                return chat
            }
        }
        return nil
    }

    /// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 41): the chat of the group when this profile keeps it as left,
    /// with its history: the person left it, or objcTox left it once toxcore removed us or a ban of our key took us
    /// out.
    static func leftChat(in objects: OCTSubmanagerObjects, groups: OCTSubmanagerGroups) -> OCTChat? {
        let chats = objects.chats(predicate: NSPredicate(format: "isGroup == YES AND groupChatIdHex ==[c] %@",
                                                         chatIdHex))
        for index in 0..<chats.count {
            let chat = chats[index]
            if !chat.isInvalidated && groups.isGroupLeft(for: chat) {
                return chat
            }
        }
        return nil
    }

    /// One try of the join, from the session: at its start and whenever its node comes online. The name in
    /// the group is the profile's own, as for a join by hand; there is no password.
    @discardableResult
    static func autoJoinIfDue(manager: OCTManager, marks: KhandaqCommunityMarks = AirLocalStore.shared) -> OCTChat? {
        let groups = manager.groups
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 41): the group kept here as left once it removed us or banned
        // our key is not joined by itself again, as after a leave: it gets the mark a leave of the person gives it
        // (willLeave). A join by hand, by the group's ID or its link, reads no mark and goes as before.
        if leftChat(in: manager.objects, groups: groups) != nil, noteGroupLeft(chatIdHex: chatIdHex, marks: marks) {
            log("Community: kept here as left with no mark of it; it is not joined by itself again")
        }
        let peerName = GroupJoinHelper.peerName(userName: manager.user.userName(), // names: raw (announced as is, §3.5)
                                                profileName: UserDefaultsManager().lastActiveProfile)
        let joined = autoJoin(marks: marks,
                              connected: manager.user.connectionStatus != .none,
                              alreadyInGroup: joinedChat(in: manager.objects) != nil,
                              join: { () -> OCTChat? in
                                  var error: NSError?
                                  let number = groups.joinGroup(withChatIdHex: chatIdHex, peerName: peerName, password: nil, error: &error)
                                  guard error == nil, number != kOCTToxGroupNumberFailure else {
                                      log("Community: toxcore did not take the join (code \(error?.code ?? -1)); the next start or connection tries again")
                                      return nil
                                  }
                                  groups.syncGroupsWithTox()
                                  guard let chat = groups.chat(forGroupNumber: number) else {
                                      return nil
                                  }
                                  groups.refreshPeers(for: chat)
                                  return chat
                              })
        if joined != nil {
            log("Community: joined by itself")
        }
        return joined
    }

    // MARK: Khandaq Community explains itself (task 32, docs/COMMUNITY-HINT.md)

    /// The environment variable that names, in a Debug build, a group of a test (the QA Community) that the card at the
    /// top of a chat and the section of the dossier take for Khandaq Community, and nothing else does: its name, its
    /// pin, its files, the auto-join and the marks stay those of any group (rule 10). Its value is the group's chat id.
    static let qaCommunityVariable = "KHANDAQ_QA_COMMUNITY"

    /// The chat id a value of the hook names, in upper case: only in a Debug build (`debugBuild`), only 64 hexadecimal
    /// digits of ASCII in either case, with a space, a tab or a line break round them allowed; nil for anything else.
    static func qaCommunity(debugBuild: Bool, value: String?) -> String? {
        guard debugBuild, let value = value else {
            return nil
        }
        let space: Set<Unicode.Scalar> = [" ", "\t", "\r", "\n"]
        var scalars = Array(value.unicodeScalars)
        while let first = scalars.first, space.contains(first) {
            scalars.removeFirst()
        }
        while let last = scalars.last, space.contains(last) {
            scalars.removeLast()
        }
        let hex = Set("0123456789abcdefABCDEF".unicodeScalars)
        guard scalars.count == 64, scalars.allSatisfy({ hex.contains($0) }) else {
            return nil
        }
        var id = String.UnicodeScalarView()
        id.append(contentsOf: scalars)
        return String(id).uppercased()
    }

    /// qaCommunity for this build and the environment of this process: a Release build never reads it.
    static var qaCommunityHere: String? {
        #if DEBUG
        return qaCommunity(debugBuild: true, value: ProcessInfo.processInfo.environment[qaCommunityVariable])
        #else
        return nil
        #endif
    }

    /// Whether a group, by its chat id, explains itself with the card and the section: Khandaq Community, or the QA
    /// group `qa` (qaCommunity).
    static func explainsItself(chatIdHex id: String?, qa: String?) -> Bool {
        guard let id = id?.uppercased() else {
            return false
        }
        return id == chatIdHex || (qa != nil && id == qa)
    }

    /// explainsItself of a group's chat, for the group the hook of this run names.
    static func explainsItself(_ chat: OCTChat?) -> Bool {
        guard let chat = chat, !chat.isInvalidated, chat.isGroup else {
            return false
        }
        return explainsItself(chatIdHex: chat.groupChatIdHex, qa: qaCommunityHere)
    }

    /// What a group's chat and dossier show of the explanation (docs/COMMUNITY-HINT.md sections 1 and 2).
    struct Hint: Equatable {
        /// The card at the top of the chat, until Got it.
        let card: Bool
        /// The section of the dossier.
        let section: Bool
    }

    /// The section while the profile is a member of a group that explains itself (not left); the card as well until
    /// Got it set the mark (`seen`).
    static func hint(explains: Bool, member: Bool, seen: Bool) -> Hint {
        let section = explains && member
        return Hint(card: section && !seen, section: section)
    }

    /// The words of the card, the Community's name in them isolated; the card of the phones says "tap".
    static var cardWords: String {
        return String(localized: "air_community_hint_card", NameDisplay.isolate(displayName))
    }

    /// The words of the section of the dossier.
    static var infoWords: String {
        return String(localized: "air_community_hint_info", NameDisplay.isolate(displayName))
    }

    /// Whether a failed join of `chat` is the person's to hear of. A join of Khandaq Community the app made
    /// by itself says nothing: the person did not ask for it, and toxcore tries a full group again later
    /// (SPEC-community v1). After the person left it, a join by hand tells as for any group.
    static func tellsJoinFailure(of chat: OCTChat, marks: KhandaqCommunityMarks = AirLocalStore.shared) -> Bool {
        return !(isCommunity(chat) && marks.communityAutoJoinDone && !marks.communityLeft)
    }
}
