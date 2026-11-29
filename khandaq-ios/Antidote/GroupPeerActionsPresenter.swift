// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

enum GroupMemberStatusFormatter {
    static func onlineStatusLine(for peer: OCTGroupPeer, chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) -> String {
        if submanagerGroups.isGroupPeerOnline(withId: UInt32(peer.peerId), in: chat) {
            return String(localized: "group_info_member_online")
        }

        let lastSeen = submanagerGroups.groupPeerLastSeenDateInterval(forPeerId: UInt32(peer.peerId), in: chat)
        if lastSeen > 0 {
            return formatLastSeen(lastSeen)
        }

        return String(localized: "group_member_status_offline")
    }

    static func detailSubtitle(for peer: OCTGroupPeer, chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) -> String {
        let role = submanagerGroups.peerRole(withId: UInt32(peer.peerId), in: chat)
        var parts = [role.groupLocalizedName, onlineStatusLine(for: peer, chat: chat, submanagerGroups: submanagerGroups)]

        let unread = submanagerGroups.unreadPrivateMessageCount(forPeerId: UInt32(peer.peerId), in: chat)
        if unread > 0 {
            parts.append(String(localized: "group_peer_private_unread_format", unread))
        }

        if peer.peerNotificationsSilent {
            parts.append(String(localized: "group_peer_notifications_muted"))
        }

        // A comma, not a middle dot: the brief bans pseudo-graphics in the interface (E21 pass).
        return parts.joined(separator: ", ")
    }

    static func formatLastSeen(_ dateInterval: TimeInterval) -> String {
        let delta = Date().timeIntervalSince1970 - dateInterval

        if delta < 60 {
            return String(localized: "group_member_last_seen_just_now")
        }
        if delta < 3600 {
            let minutes = max(1, Int(delta / 60))
            return String(localized: "group_member_last_seen_minutes_format", minutes)
        }
        if delta < 86400 {
            let hours = max(1, Int(delta / 3600))
            return String(localized: "group_member_last_seen_hours_format", hours)
        }
        return String(localized: "group_member_last_seen_long_ago")
    }
}

enum GroupPeerActionsPresenter {
    static func presentActions(from viewController: UIViewController,
                               theme: Theme,
                               chat: OCTChat,
                               peer: OCTGroupPeer,
                               submanagerGroups: OCTSubmanagerGroups,
                               submanagerObjects: OCTSubmanagerObjects,
                               submanagerFriends: OCTSubmanagerFriends?,
                               popoverSourceView: UIView?,
                               popoverSourceRect: CGRect,
                               onOpenFriend: ((OCTFriend) -> Void)?,
                               onPeersChanged: (() -> Void)?) {
        let selfPeerId = submanagerGroups.groupSelfPeerId(for: chat)
        if selfPeerId > 0 && UInt32(peer.peerId) == selfPeerId {
            return
        }

        // KHANDAQ (29.11.2026, P0): the sheet is on the member the row names now. objcTox keeps the row by the peer
        // number and toxcore gives a freed number to the next member who joins, so the row can turn into theirs while
        // the sheet is up: the member's key is taken now, and each action finds their number again when it runs.
        let memberKey = peer.peerPublicKeyHex ?? ""
        let memberPeerId = UInt32(bitPattern: peer.peerId)
        let peerName = peer.peerName ?? String(localized: "group_peer_fallback_format", peer.peerId)
        let currentPeer: () -> OCTGroupPeer? = {
            guard let current = AirGroupMembers.peer(key: memberKey, peerId: memberPeerId, in: chat, submanagerGroups: submanagerGroups) else {
                AirToast.show(String(localized: "air_group_author_not_here_format", peerName), in: viewController.view)
                return nil
            }
            return current
        }
        let alert = UIAlertController(title: peerName, message: nil, preferredStyle: .actionSheet)

        let unread = submanagerGroups.unreadPrivateMessageCount(forPeerId: memberPeerId, in: chat)
        let privateTitle = unread > 0
            ? String(localized: "group_private_message_unread_action_format", unread)
            : String(localized: "group_private_message_action")
        alert.addAction(UIAlertAction(title: privateTitle, style: .default) { _ in
            guard let member = currentPeer() else {
                return
            }
            let controller = GroupPeerPrivateController(theme: theme,
                                                        chat: chat,
                                                        peer: member,
                                                        submanagerGroups: submanagerGroups,
                                                        submanagerObjects: submanagerObjects)
            viewController.navigationController?.pushViewController(controller, animated: true)
        })

        if !memberKey.isEmpty {
            let pubkey = memberKey
            // KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): a member's key is theirs in this group
            // only, so adding it as a contact without a request (#15) made a contact that never came online. The
            // contact behind a member is the one the two of them exchanged IDs for over the group; the ID copied is
            // that contact's, never the key of the group.
            let contact = AirGroupContactOffer.contact(ofMemberKey: pubkey, in: chat,
                                                       submanagerGroups: submanagerGroups, submanagerObjects: submanagerObjects)
            if let friend = contact {
                if let onOpenFriend = onOpenFriend {
                    alert.addAction(UIAlertAction(title: String(localized: "air_group_open_chat"), style: .default) { _ in
                        onOpenFriend(friend)
                    })
                }
                if let address = submanagerGroups.contactAddress(forMemberPublicKeyHex: pubkey, in: chat) {
                    alert.addAction(UIAlertAction(title: String(localized: "group_member_action_copy_id"), style: .default) { _ in
                        UIPasteboard.general.string = address
                        AirToast.show(String(localized: "group_member_action_copy_done"), in: viewController.view)
                    })
                }
            }
            else {
                alert.addAction(UIAlertAction(title: String(localized: "air_group_add_contact"), style: .default) { _ in
                    // E21: what came of it is a toast, not a dialog to dismiss.
                    AirGroupContactOffer.send(toMemberKey: pubkey, name: peerName, in: chat, submanagerGroups: submanagerGroups) { text in
                        AirToast.show(text, in: viewController.view)
                    }
                })
            }
        }

        let silent = peer.peerNotificationsSilent
        alert.addAction(UIAlertAction(title: String(localized: silent ? "group_peer_notifications_unmute" : "group_peer_notifications_mute"),
                                      style: .default) { _ in
            guard let member = currentPeer() else {
                return
            }
            submanagerGroups.setPeerNotificationsSilent(!silent, peerId: UInt32(bitPattern: member.peerId), for: chat)
            onPeersChanged?()
        })

        if submanagerGroups.canKickPeer(withId: memberPeerId, in: chat) {
            alert.addAction(UIAlertAction(title: String(localized: "group_peer_kick"), style: .destructive) { _ in
                confirmKick(from: viewController,
                            currentPeer: currentPeer,
                            displayName: peerName,
                            chat: chat,
                            submanagerGroups: submanagerGroups,
                            onPeersChanged: onPeersChanged)
            })
        }

        addRoleChangeActions(to: alert,
                             peerId: memberPeerId,
                             currentPeer: currentPeer,
                             chat: chat,
                             submanagerGroups: submanagerGroups,
                             onPeersChanged: onPeersChanged)

        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))

        if let popover = alert.popoverPresentationController, let sourceView = popoverSourceView {
            popover.sourceView = sourceView
            popover.sourceRect = popoverSourceRect
        }

        viewController.present(alert, animated: true, completion: nil)
    }

    /// The roles that may be given to the member with `peerId` when the sheet opens; each sets the role of the member
    /// `currentPeer` finds when it runs.
    private static func addRoleChangeActions(to alert: UIAlertController,
                                             peerId: UInt32,
                                             currentPeer: @escaping () -> OCTGroupPeer?,
                                             chat: OCTChat,
                                             submanagerGroups: OCTSubmanagerGroups,
                                             onPeersChanged: (() -> Void)?) {
        let currentRole = submanagerGroups.peerRole(withId: peerId, in: chat)
        let options: [(OCTToxGroupRole, String)] = [
            (.moderator, String(localized: "group_role_make_moderator")),
            (.user, String(localized: "group_role_make_user")),
            (.observer, String(localized: "group_role_make_observer")),
        ]

        for (role, title) in options {
            guard role != currentRole, submanagerGroups.canSetPeerRole(role, peerId: peerId, in: chat) else {
                continue
            }

            alert.addAction(UIAlertAction(title: title, style: .default) { _ in
                guard let member = currentPeer() else {
                    return
                }
                do {
                    try submanagerGroups.setPeerRole(role, peerId: UInt32(bitPattern: member.peerId), in: chat)
                    onPeersChanged?()
                }
                catch let error as NSError {
                    handleErrorWithType(.setGroupPeerRole, error: error)
                }
            })
        }
    }

    private static func confirmKick(from viewController: UIViewController,
                                    currentPeer: @escaping () -> OCTGroupPeer?,
                                    displayName: String,
                                    chat: OCTChat,
                                    submanagerGroups: OCTSubmanagerGroups,
                                    onPeersChanged: (() -> Void)?) {
        // E21: from below, what happens in one sentence, the verb on the button; the words of the
        // group dossier (E14).
        let words = AirGroupMemberAction.kick.confirmation(name: displayName)
        let sheet = AirConfirm.sheet(title: words.title,
                                     message: words.message,
                                     verb: AirGroupMemberAction.kick.title,
                                     source: viewController.view) {
            guard let member = currentPeer() else {
                return
            }
            do {
                try submanagerGroups.kickPeer(withId: UInt32(bitPattern: member.peerId), in: chat)
                onPeersChanged?()
            }
            catch let error as NSError {
                handleErrorWithType(.kickGroupPeer, error: error)
            }
        }

        viewController.present(sheet, animated: true, completion: nil)
    }
}

extension OCTToxGroupRole {
    var groupLocalizedName: String {
        switch self {
            case .founder:
                return String(localized: "group_role_founder")
            case .moderator:
                return String(localized: "group_role_moderator")
            case .user:
                return String(localized: "group_role_user")
            case .observer:
                return String(localized: "group_role_observer")
        }
    }
}
