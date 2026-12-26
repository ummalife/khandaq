// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6): the rows of the password and the member limit in the settings of a
/// group, right after Who can join, to everyone in it (the `view` cases of tools/groups/group_settings_v2_vectors.json,
/// the desktop's Air::groupSettingsView): Set or None as toxcore holds it, the founder's controls off while the group is
/// disconnected, no number for a limit toxcore does not know, and that the group is full.
struct AirGroupSettingsView: Equatable {
    enum Password: Equatable {
        case none
        case set
        /// The members refused ours, and the group takes another: Enter password (rule 4).
        case refused
    }

    let password: Password
    /// The rows open the place of the password and the field of the limit: the founder's.
    let opens: Bool
    /// The founder's controls take a change: the group is connected (section 1, rule 3).
    let enabled: Bool
    /// Enter password stands with the value.
    let enterPassword: Bool
    /// The row of the limit is there: for the founder, or while there is a number.
    let limitRow: Bool
    /// 0: no number, toxcore does not know it (section 3, rule 2).
    let limit: Int
    /// The notes under the rows, in order: "New members will need the password...", then the full group's.
    let passwordNote: Bool
    let full: Bool

    /// - asksPassword: the members refused our password and the group takes another.
    static func make(founder: Bool, connected: Bool, hasPassword: Bool, peerLimit: Int, peers: Int,
                     asksPassword: Bool) -> AirGroupSettingsView {
        // The founder is refused by nobody (rule 4).
        let refused = asksPassword && !founder
        let limit = max(0, peerLimit)
        return AirGroupSettingsView(password: refused ? .refused : (hasPassword ? .set : .none),
                                    opens: founder,
                                    enabled: founder && connected,
                                    enterPassword: refused,
                                    limitRow: founder || limit > 0,
                                    limit: limit,
                                    passwordNote: founder,
                                    full: isFull(peers: peers, limit: limit))
    }

    /// Section 3, rule 2: as many peers as the limit says, or more; a limit not known is never full.
    static func isFull(peers: Int, limit: Int) -> Bool {
        return limit > 0 && peers >= limit
    }

    /// The value of Group password.
    var passwordValue: String {
        switch password {
            case .none:
                return String(localized: "air_group_settings_password_none")
            case .set:
                return String(localized: "air_group_settings_password_set")
            case .refused:
                return String(localized: "group_join_fail_invalid_password")
        }
    }

    /// The value of Member limit, in the app's digits; nil without a number.
    var limitValue: String? {
        return limit > 0 ? AirGroupSettingsText.number(limit) : nil
    }

    /// The notes under the two rows, in their order.
    var notes: [String] {
        var notes: [String] = []
        if passwordNote {
            notes.append(String(localized: "air_group_settings_password_note"))
        }
        if full {
            notes.append(String(localized: "air_group_settings_limit_full"))
        }
        return notes
    }
}

/// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 2): the items of the menu of a member, in this order, each while
/// its condition holds. KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 43 and 52): the founder's Make moderator and
/// Make member, asked of its contact, first among the changes of role; Ban, or Unban for a key banned here, right after
/// Remove.
enum AirGroupMemberItem: String, CaseIterable {
    case write
    case open
    case add
    case copyId
    case mute
    case unmute
    case hide
    case show
    case details
    case botInfo
    case founderMakeModerator
    case founderMakeMember
    case makeModerator
    case makeMember
    case makeObserver
    case remove
    case ban
    case unban

    /// The words of the item.
    var title: String {
        switch self {
            case .write:
                return String(localized: "air_group_write_privately")
            case .open:
                return String(localized: "air_group_open_chat")
            case .add:
                return String(localized: "air_group_add_contact")
            case .copyId:
                return String(localized: "group_member_action_copy_id")
            case .mute:
                return String(localized: "air_group_member_mute")
            case .unmute:
                return String(localized: "air_group_member_unmute")
            case .hide:
                return String(localized: "air_group_member_hide")
            case .show:
                return String(localized: "air_group_member_show")
            case .details:
                return String(localized: "air_group_member_details")
            case .botInfo:
                return String(localized: "air_group_member_bot_info")
            // The founder's items in the words of the changes of role toxcore makes here.
            case .founderMakeModerator, .makeModerator:
                return AirGroupMemberAction.makeModerator.title
            case .founderMakeMember, .makeMember:
                return AirGroupMemberAction.makeUser.title
            case .makeObserver:
                return AirGroupMemberAction.makeObserver.title
            case .remove:
                return AirGroupMemberAction.kick.title
            case .ban:
                return String(localized: "air_group_moderation_ban")
            case .unban:
                return String(localized: "air_group_moderation_unban")
        }
    }

    /// The change of role or the removal it asks for, which needs the member listed. Ban, Unban and the founder's
    /// items are none: toxcore does not make them here.
    var action: AirGroupMemberAction? {
        switch self {
            case .makeModerator:
                return .makeModerator
            case .makeMember:
                return .makeUser
            case .makeObserver:
                return .makeObserver
            case .remove:
                return .kick
            default:
                return nil
        }
    }

    /// KHANDAQ (GRP-33, rule 52): the role the founder is asked to give, which needs the member listed; nil for every
    /// other item.
    var founderRole: OCTToxGroupRole? {
        switch self {
            case .founderMakeModerator:
                return .moderator
            case .founderMakeMember:
                return .user
            default:
                return nil
        }
    }
}

/// What the menu of a member knows of them (the `member` of the `menu` cases).
struct AirGroupMemberFacts: Equatable {
    var isSelf = false
    /// A row of a group we left (section 8): it opens nothing.
    var groupLeft = false
    /// toxcore lists the member now, with a peer number.
    var listed = true
    /// Their key in the group is known.
    var key = true
    /// The member is one of our contacts (DESIGN-contact-ids.md).
    var contact = false
    /// An ID of theirs is known.
    var id = false
    var muted = false
    var hidden = false
    var name = ""
    var role: OCTToxGroupRole = .user
    var selfRole: OCTToxGroupRole = .user
    /// KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): the group's member list is hidden from us and the member is
    /// neither founder nor moderator (OCTSubmanagerGroups.groupMemberListHidesMember): no Add to contacts.
    var listHides = false
    /// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 43): the group is connected here.
    var connected = false
    /// Their key is banned in the group here.
    var banned = false
    /// KHANDAQ (GRP-33, rule 52): the founder's word stands for the group (OCTSubmanagerGroups.groupFounderWordStands).
    var founderWord = false
}

enum AirGroupMemberMenu {
    /// Section 7, rules 1 to 3 and 6: the items, in order. A menu with no item does not open.
    static func items(_ member: AirGroupMemberFacts) -> [AirGroupMemberItem] {
        if member.isSelf || member.groupLeft {
            return []
        }
        var items: [AirGroupMemberItem] = []
        // toxcore refuses an observer's private message (gc_send_private_message).
        if member.listed && member.selfRole != .observer {
            items.append(.write)
        }
        if member.contact {
            items.append(.open)
        }
        else if member.key && !member.listHides {
            items.append(.add)
        }
        if member.contact && member.id {
            items.append(.copyId)
        }
        if member.key {
            items.append(member.muted ? .unmute : .mute)
            items.append(member.hidden ? .show : .hide)
            items.append(.details)
        }
        if AirAutomatedClient.isName(member.name) && !member.contact {
            items.append(.botInfo)
        }
        if member.listed {
            // KHANDAQ (GRP-33, rule 52): the founder's item first among the changes of role while its word stands.
            let founder = OCTGroupModeration.founderItem(admin: member.founderWord, checked: member.founderWord,
                                                         ourRole: member.selfRole.rawValue, isSelf: member.isSelf,
                                                         listed: true, targetRole: member.role.rawValue)
            if founder == kOCTGroupModerationItemMakeModerator {
                items.append(.founderMakeModerator)
            }
            else if founder == kOCTGroupModerationItemMakeMember {
                items.append(.founderMakeMember)
            }
            for item in [AirGroupMemberItem.makeModerator, .makeMember, .makeObserver] {
                if let role = item.action?.role, AirGroupRoles.canSet(role, on: member.role, by: member.selfRole) {
                    items.append(item)
                }
            }
            if AirGroupRoles.canKick(member.role, by: member.selfRole) {
                items.append(.remove)
            }
        }
        // KHANDAQ (GRP-33, rule 43): Ban, or Unban for a key banned here, by their key, listed or not; for a member
        // toxcore does not list, their role is the one kept here, else member.
        let ban = OCTGroupModeration.menu(isSelf: false, banned: member.banned, connected: member.connected,
                                          keyKnown: member.key, ourRole: member.selfRole.rawValue,
                                          targetRole: member.role.rawValue)
        if ban == kOCTGroupModerationItemBan {
            items.append(.ban)
        }
        else if ban == kOCTGroupModerationItemUnban {
            items.append(.unban)
        }
        return items
    }

    /// Section 7, rule 5: whether the member's own page shows their key in this group with its sentence and Copy key:
    /// while they are not a contact, a contact being a confirmed link (DESIGN-contact-ids.md section 2,
    /// docs/DESIGN-group-member-proof.md section 6), whose page has Open the conversation and Copy ID of rule 2 in its
    /// place. A row with no Key and link (rule 1, or no key) has no page.
    static func pageShowsKey(_ member: AirGroupMemberFacts) -> Bool {
        return items(member).contains(.details) && !member.contact
    }
}

/// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 6): the name of an automated test client in a public group
/// (Android's HelperGroup.is_automated_test_name, the `bot` cases), and what What is this bot? says of one.
enum AirAutomatedClient {
    /// With the characters up to U+0020 taken off both ends: `tt2` or `uh2` (any case), white space and ASCII digits; or
    /// `TrifaMaterial` or `envsh` anywhere; or `zzzzzoffline` at the start; or `0seid0` (any case) and a hyphen or an
    /// underscore at the start; or `venom-ngc` (any case) at the start.
    static func isName(_ text: String) -> Bool {
        let scalars = Array(text.unicodeScalars)
        var start = 0
        var end = scalars.count
        while start < end && scalars[start].value <= 0x20 {
            start += 1
        }
        while end > start && scalars[end - 1].value <= 0x20 {
            end -= 1
        }
        let name = Array(scalars[start..<end])
        let string = String(String.UnicodeScalarView(name))
        if numbered(name) || string.contains("TrifaMaterial") || string.contains("envsh") || string.hasPrefix("zzzzzoffline") {
            return true
        }
        // `.*` of the reference takes no line break.
        let restHasNoBreak: (Int) -> Bool = { from in
            !name[from...].contains { $0 == "\n" || $0 == "\r" }
        }
        if name.count >= 7, lowerAscii(Array(name[0..<6])) == "0seid0", name[6] == "-" || name[6] == "_", restHasNoBreak(7) {
            return true
        }
        return name.count >= 9 && lowerAscii(Array(name[0..<9])) == "venom-ngc" && restHasNoBreak(9)
    }

    /// `(tt2|uh2)\s+\d+` of the reference, ASCII only, any case.
    private static func numbered(_ name: [Unicode.Scalar]) -> Bool {
        guard name.count >= 5, ["tt2", "uh2"].contains(lowerAscii(Array(name[0..<3]))) else {
            return false
        }
        var index = 3
        let space: Set<UInt32> = [0x20, 0x09, 0x0A, 0x0B, 0x0C, 0x0D]
        while index < name.count && space.contains(name[index].value) {
            index += 1
        }
        guard index > 3, index < name.count else {
            return false
        }
        for scalar in name[index...] where !(0x30...0x39).contains(scalar.value) {
            return false
        }
        return true
    }

    private static func lowerAscii(_ scalars: [Unicode.Scalar]) -> String {
        return String(String.UnicodeScalarView(scalars.map { scalar in
            (0x41...0x5A).contains(scalar.value) ? Unicode.Scalar(scalar.value + 0x20) ?? scalar : scalar
        }))
    }

    /// What is this bot? from below: Automated client, its sentence with the member's key in the group, and Copy key.
    static func present(on host: UIViewController, key: String, source: UIView?, toast: @escaping (String) -> Void) {
        let sheet = UIAlertController(title: String(localized: "air_group_bot_title"),
                                      message: String(localized: "air_group_bot_body_format", key.uppercased()),
                                      preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: String(localized: "air_group_member_copy_key"), style: .default) { _ in
            AppPasteboard.current.string = key.uppercased()
            toast(String(localized: "air_group_member_key_copied"))
        })
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        if let source = source {
            AirConfirm.place(sheet, at: source, rect: source.bounds)
        }
        host.present(sheet, animated: true, completion: nil)
    }
}

/// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8): leaving a group, with its history kept or deleted as the person
/// chooses, and Delete of a group (the `leave` cases).
enum AirGroupLeave {
    enum Choice: Equatable {
        case keep
        case delete
    }

    /// What the dossier of a group offers last: Leave the group while we are a member, Delete once we left it.
    enum DossierAction: Equatable {
        case leave
        case delete
    }

    /// Rule 1: "Leave %1?", with the message of an open group or of one by invitation only.
    static func question(groupName: String, inviteOnly: Bool) -> (title: String, message: String) {
        return (String(localized: "air_group_leave_title_format", NameDisplay.isolate(groupName)),
                String(localized: inviteOnly ? "air_group_leave_message_invite_only" : "air_group_leave_message"))
    }

    /// Rule 5: "Delete %1?" and what goes.
    static func deleteQuestion(groupName: String) -> (title: String, message: String) {
        return (String(localized: "air_group_delete_title_format", NameDisplay.isolate(groupName)),
                String(localized: "air_group_delete_message"))
    }

    static func dossierAction(left: Bool) -> DossierAction {
        return left ? .delete : .leave
    }

    /// The question of rule 1 from below: Leave and keep the history, Leave and delete the history in the danger colour,
    /// then Cancel. `done` runs once the group was left (or went), with the choice.
    static func ask(_ chat: OCTChat, groups: OCTSubmanagerGroups, on host: UIViewController, source: UIView?,
                    done: @escaping (Choice) -> Void) {
        guard let sheet = sheet(chat, groups: groups, source: source, rect: source?.bounds, done: done) else {
            return
        }
        host.present(sheet, animated: true, completion: nil)
    }

    /// The question of rule 1 for whoever presents it (the dossier, the menu of the group's row in the list); nil for a
    /// chat that went.
    static func sheet(_ chat: OCTChat, groups: OCTSubmanagerGroups, source: UIView?, rect: CGRect? = nil,
                      done: @escaping (Choice) -> Void) -> UIAlertController? {
        guard !chat.isInvalidated else {
            return nil
        }
        var error: NSError?
        let inviteOnly = AirGroupPrivacy(state: groups.groupPrivacyState(for: chat, error: &error)) == .inviteOnly
        let words = question(groupName: name(of: chat), inviteOnly: inviteOnly)
        let sheet = UIAlertController(title: words.title, message: words.message, preferredStyle: .actionSheet)
        for (choice, key, identifier) in [(Choice.keep, "air_group_leave_keep", "air.group.leave.keep"),
                                          (Choice.delete, "air_group_leave_delete", "air.group.leave.delete")] {
            let action = UIAlertAction(title: String(localized: key), style: .destructive) { _ in
                guard !chat.isInvalidated else {
                    return
                }
                if perform(choice, chat: chat, groups: groups) {
                    done(choice)
                }
            }
            action.accessibilityIdentifier = identifier
            sheet.addAction(action)
        }
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        AirConfirm.place(sheet, at: source, rect: rect)
        return sheet
    }

    /// Rule 5 for a group we left: "Delete %1?", Delete in the danger colour, then Cancel.
    static func askDelete(_ chat: OCTChat, groups: OCTSubmanagerGroups, on host: UIViewController, source: UIView?,
                          done: @escaping () -> Void) {
        guard !chat.isInvalidated else {
            return
        }
        let words = deleteQuestion(groupName: name(of: chat))
        let sheet = UIAlertController(title: words.title, message: words.message, preferredStyle: .actionSheet)
        let delete = UIAlertAction(title: String(localized: "air_group_delete"), style: .destructive) { _ in
            guard !chat.isInvalidated else {
                return
            }
            if perform(.delete, chat: chat, groups: groups) {
                done()
            }
        }
        delete.accessibilityIdentifier = "air.group.delete.confirm"
        sheet.addAction(delete)
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        if let source = source {
            AirConfirm.place(sheet, at: source, rect: source.bounds)
        }
        host.present(sheet, animated: true, completion: nil)
    }

    /// Rules 2, 3, 5 and 7: the group is left while we are a member (the leave notice, then toxcore's leave); kept, its
    /// chat stays as one we left; deleted, its chat, its history and its files go from this device. What the group
    /// takes with it (its mute, its wallpaper, our invitations to it, the members each contact said they are, the place
    /// it was read at) goes either way. False, with the error told, when toxcore did not leave it.
    @discardableResult
    static func perform(_ choice: Choice, chat: OCTChat, groups: OCTSubmanagerGroups) -> Bool {
        let member = chat.groupNumber >= 0 && !groups.isGroupLeft(for: chat)
        if member {
            KhandaqCommunity.willLeave(chat)
        }
        let groupKey = chat.groupChatIdHex ?? ""
        switch choice {
            case .keep:
                do {
                    try groups.leaveGroupKeepingHistory(in: chat)
                }
                catch let error as NSError {
                    handleErrorWithType(.leaveGroup, error: error)
                    return false
                }
            case .delete:
                if member {
                    do {
                        try groups.leaveGroup(withNumber: OCTToxGroupNumber(chat.groupNumber), partMessage: nil)
                    }
                    catch let error as NSError {
                        handleErrorWithType(.leaveGroup, error: error)
                        return false
                    }
                }
        }
        // KHANDAQ (mute for a time, 30.11.2026): its muted_until and sound on this device.
        ChatNotifications.forget(chat)
        // KHANDAQ (task 16, stage 3, part 2): its own wallpaper.
        ThemeAppearance.resetChatBackground(chat: ChatWallpaperTarget.key(of: chat))
        // KHANDAQ (0.2.60): our invitations to it that wait for their contacts.
        AirLocalStore.shared.dropOutgoingInvites(groupKey: groupKey)
        // KHANDAQ (29.11.2026, inbox #70): which of its members each contact said they are.
        AirLocalStore.shared.dropInviteMembers(groupKey: groupKey)
        if choice == .delete {
            // KHANDAQ (inbox #123): the place it was read at. KHANDAQ (GRP-16 stage 3): and what its places kept.
            ResumePlaceStore.chatGone(chat.uniqueIdentifier)
            ForumTopicScreens.groupGone(chat.uniqueIdentifier)
            groups.removeAllMessages(in: chat, removeChat: true, leaveGroup: false)
        }
        return true
    }

    private static func name(of chat: OCTChat) -> String {
        let name = ChatListContent.groupTitle(for: chat)
        return name.isEmpty ? String(localized: "group_chat_default_title") : name
    }
}
