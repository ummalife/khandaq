// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

// KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): a member of a group to contacts. The key a group
// shows for a member is theirs in that group only (toxcore makes a key pair for every group), so it is not the key of
// their ID and no contact can be made of it. "Add to contacts" asks the member over the group instead
// (OCTSubmanagerGroups.sendContactOfferToMember), and they accept it as a contact request.

enum AirGroupContactOffer {
    /// Asks the member with `memberKey` (their key in the group) to exchange IDs; `toast` says what came of it. To a
    /// member who is not online in the group the offer waits, and goes once they are back (DESIGN-contact-ids.md §3).
    /// KHANDAQ (CNT-13): what came of it, for a place that says each outcome where it belongs, as Android's
    /// GroupContactExchange.offer gives it; nil when nothing was asked (the group went, or no key).
    @discardableResult
    static func send(toMemberKey memberKey: String,
                     name: String,
                     in chat: OCTChat,
                     submanagerGroups: OCTSubmanagerGroups,
                     toast: (String) -> Void) -> OCTGroupContactOfferResult? {
        guard !chat.isInvalidated, !memberKey.isEmpty else {
            return nil
        }
        let groupName = groupTitle(of: chat)
        let result = submanagerGroups.sendContactOfferToMember(withPublicKeyHex: memberKey, in: chat)
        toast(text(for: result, name: name, groupName: groupName))
        return result
    }

    /// What the place the offer was made from says about it.
    static func text(for result: OCTGroupContactOfferResult, name: String, groupName: String) -> String {
        switch result {
            case .sent:
                return String(localized: "air_group_contact_request_sent_format", NameDisplay.isolate(name))
            case .memberOffline:
                return waitingText(name: name, groupName: groupName)
            case .alreadyContact:
                return String(localized: "air_group_contact_now_format", NameDisplay.isolate(name))
            case .failed:
                return String(localized: "air_group_contact_failed")
        }
    }

    /// While an offer waits for its member: "The request goes when «B» is back in «G»."
    static func waitingText(name: String, groupName: String) -> String {
        return String(localized: "air_group_contact_waiting_format", NameDisplay.isolate(name), NameDisplay.isolate(groupName))
    }

    /// The group's name as the list shows it.
    static func groupTitle(of chat: OCTChat) -> String {
        let title = ChatListContent.groupTitle(for: chat)
        return title.isEmpty ? String(localized: "group_chat_default_title") : title
    }

    /// KHANDAQ (inbox #141): the member who asked from a group, where their request and its notification name them: by
    /// the name they had there when they asked, else by the one this device knows for their key in that group now (its
    /// members, those it keeps, its history: OCTSubmanagerGroups.knownMemberName), else by the label of their key
    /// ("Member #A1B2C3"), as Android and the desktop name them. An offer that came before toxcore had their name kept
    /// none, and its card said "Group member" for good.
    static func requesterName(of offer: OCTGroupContactOffer,
                              submanagerGroups: OCTSubmanagerGroups?,
                              submanagerObjects: OCTSubmanagerObjects?) -> String {
        let kept = NameDisplay.memberCleanName(offer.memberName)
        if !kept.isEmpty {
            return kept
        }
        let memberKey = offer.memberPublicKeyHex
        if memberKey.count == 64, let groups = submanagerGroups, let objects = submanagerObjects {
            let chats = objects.chats(predicate: NSPredicate(format: "isGroup == YES AND groupChatIdHex ==[c] %@",
                                                             offer.groupChatIdHex))
            if let chat = chats.count > 0 ? chats.firstObject : nil, !chat.isInvalidated {
                let known = NameDisplay.memberCleanName(groups.knownMemberName(forPublicKeyHex: memberKey, in: chat))
                if !known.isEmpty {
                    return known
                }
            }
        }
        return NameDisplay.member(raw: nil, publicKey: memberKey)
    }

    /// The contact behind a member, once the two of them exchanged their IDs.
    static func contact(ofMemberKey memberKey: String,
                        in chat: OCTChat,
                        submanagerGroups: OCTSubmanagerGroups,
                        submanagerObjects: OCTSubmanagerObjects) -> OCTFriend? {
        guard !memberKey.isEmpty, !chat.isInvalidated,
              let contactKey = submanagerGroups.contactPublicKey(forMemberPublicKeyHex: memberKey, in: chat) else {
            return nil
        }
        let found = submanagerObjects.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", contactKey))
        return found.count > 0 ? found.firstObject : nil
    }
}

/// KHANDAQ (inbox #81): the photo of each member of a group known as one of your contacts, for the tiles of one screen:
/// the contact's own photo, by the member's key in the group. A member you have not exchanged IDs with keeps the
/// initials, and so does one whose contact was removed since. The screen reads the map again with its members, and when
/// a contact changes their photo (watchContacts); each photo is decoded once, until its contact changes it.
final class AirMemberPhotos {
    /// The photos the tiles show, by the member's key in the group, upper case.
    private(set) var byMember: [String: UIImage] = [:]
    /// Each contact's photo as decoded, with the data it came from, by the contact's key in upper case.
    private var decoded: [String: (data: Data, image: UIImage)] = [:]
    /// KHANDAQ (task 60): your own photo as decoded, with the data it came from.
    private var ownDecoded: (data: Data, image: UIImage)?
    private var contactsToken: RLMNotificationToken?

    deinit {
        contactsToken?.invalidate()
    }

    /// The photo of the member with that key in the group, nil for the initials.
    func photo(forMember key: String) -> UIImage? {
        return key.isEmpty ? nil : byMember[key.uppercased()]
    }

    /// Reads the members of the group known as contacts, and the photos of those contacts, again: true when a tile
    /// shows another photo now.
    @discardableResult
    func reload(chat: OCTChat, submanagerGroups: OCTSubmanagerGroups?, submanagerObjects: OCTSubmanagerObjects?) -> Bool {
        var photos: [String: UIImage] = [:]
        var contactKeys = Set<String>()
        if !chat.isInvalidated, let groups = submanagerGroups, let objects = submanagerObjects {
            let links = groups.contactPublicKeysByMemberPublicKeyHex(in: chat)
            contactKeys = Set(links.values.map { $0.uppercased() })
            var images: [String: UIImage] = [:]
            if !contactKeys.isEmpty {
                // The contacts of all the links in one read.
                let predicate = NSCompoundPredicate(orPredicateWithSubpredicates: contactKeys.sorted().map {
                    NSPredicate(format: "publicKey ==[c] %@", $0)
                })
                let friends = objects.friends(predicate: predicate)
                for index in 0..<friends.count {
                    if let friend = friends.object(at: index), let image = photo(of: friend) {
                        images[friend.publicKey.uppercased()] = image
                    }
                }
            }
            for (member, contact) in links {
                if let image = images[contact.uppercased()] {
                    photos[member.uppercased()] = image
                }
            }
        }
        // The photo of a contact no member is known as any more is let go.
        decoded = decoded.filter { contactKeys.contains($0.key) }
        let changed = !AirMemberPhotos.same(photos, byMember)
        byMember = photos
        return changed
    }

    /// The contact's own photo, decoded once while its data stays the same; nil when they have none.
    func photo(of friend: OCTFriend) -> UIImage? {
        guard !friend.isInvalidated else {
            return nil
        }
        let key = friend.publicKey.uppercased()
        guard let data = friend.avatarData, !data.isEmpty else {
            decoded[key] = nil
            return nil
        }
        if let known = decoded[key], known.data == data {
            return known.image
        }
        guard let image = UIImage(data: data) else {
            decoded[key] = nil
            return nil
        }
        decoded[key] = (data, image)
        return image
    }

    /// KHANDAQ (task 60; design/DESIGN.md, Tiles): your own photo for your tile among the members' (the faces of a
    /// reaction, the list of who reacted, the line of the menu), from `data` as the profile keeps it (userAvatar):
    /// decoded once while the data stays the same, so each face is the very same image; nil for your initials.
    func ownPhoto(_ data: Data?) -> UIImage? {
        guard let data = data, !data.isEmpty else {
            ownDecoded = nil
            return nil
        }
        if let known = ownDecoded, known.data == data {
            return known.image
        }
        guard let image = UIImage(data: data) else {
            ownDecoded = nil
            return nil
        }
        ownDecoded = (data, image)
        return image
    }

    /// `onChange` runs once a contact changed their photo, or a contact came or went: the screen reads the map again.
    /// Once per screen; the watch ends with the map.
    func watchContacts(in submanagerObjects: OCTSubmanagerObjects?, onChange: @escaping () -> Void) {
        guard contactsToken == nil, let contacts = submanagerObjects?.objects(for: .friend, predicate: nil) else {
            return
        }
        contactsToken = contacts.addNotificationBlock({ _, change, _ in
            // The first call only reports the contacts as the screen has read them. The answer waits for the next turn of
            // the main loop: Realm may call this inside objcTox's next write, and the map reads through the queue of the
            // realm manager (as AirGroupDossierController.observePrivacy).
            guard change != nil else {
                return
            }
            DispatchQueue.main.async(execute: onChange)
        }, keyPaths: ["avatarData"])
    }

    /// Whether two maps show the same: the same members, each with the very same photo.
    static func same(_ first: [String: UIImage], _ second: [String: UIImage]) -> Bool {
        return first.count == second.count && first.allSatisfy { second[$0.key] === $0.value }
    }
}

/// KHANDAQ (inbox #81): a contact whose own link with you is down may be online in a group of yours all the same, as the
/// member you exchanged IDs with there. That is the group's link, not the link of the two of you, and a message to them
/// waits for theirs: the conversation says where they are, and why the message waits.
enum AirContactInGroup {
    /// Whether the contact's own link is down: only then does a group say where they are.
    static func linkIsDown(_ friend: OCTFriend) -> Bool {
        return friend.connectionStatus == .none
    }

    /// The name, as the chat list shows it, of the group where the contact is online while their own link is down
    /// (group(for:)); nil otherwise.
    static func groupName(for friend: OCTFriend,
                          submanagerGroups: OCTSubmanagerGroups?,
                          submanagerObjects: OCTSubmanagerObjects?) -> String? {
        return group(for: friend, submanagerGroups: submanagerGroups, submanagerObjects: submanagerObjects)
            .map { AirGroupContactOffer.groupTitle(of: $0) }
    }

    /// The first group in the order of the chat list, connected now, where a member known as the contact is online,
    /// while the contact's own link is down; nil when their link is up or no such group is. KHANDAQ (PRS-02,
    /// docs/DESIGN-online-badge.md 12.6, rule 4): only while neither the contact nor the member who stands for them there
    /// is approximate.
    static func group(for friend: OCTFriend,
                      submanagerGroups: OCTSubmanagerGroups?,
                      submanagerObjects: OCTSubmanagerObjects?) -> OCTChat? {
        guard !friend.isInvalidated, linkIsDown(friend), !OnlineSeenNow.contact(friend),
              let groups = submanagerGroups, let objects = submanagerObjects else {
            return nil
        }
        let linked = groups.memberPublicKeysByChatIdHex(forContactPublicKeyHex: friend.publicKey)
        guard !linked.isEmpty, let chats = objects.objects(for: .chat, predicate: NSPredicate(format: "isGroup == YES")) else {
            return nil
        }
        var found: [OCTChat] = []
        for index in 0..<chats.count {
            guard let chat = chats.object(at: index) as? OCTChat, !chat.isInvalidated else {
                continue
            }
            let chatIdHex = ((try? groups.chatIdHex(for: chat)) ?? chat.groupChatIdHex ?? "").uppercased()
            guard let members = linked[chatIdHex], groups.isGroupConnected(for: chat),
                  members.contains(where: {
                      OnlineSeenRules.named(setting: OnlineSeenNow.setting,
                                            contactAsks: friend.hidesOnline,
                                            memberAsks: groups.groupMemberHidesOnline(withPublicKeyHex: $0, in: chat))
                          && isOnline(memberKey: $0, in: chat, submanagerGroups: groups)
                  }) else {
                continue
            }
            found.append(chat)
        }
        return found.min { precedes($0, $1, submanagerGroups: groups) }
    }

    /// Whether the member with that key is online in the group now, as its members say (AirGroupMembers.load).
    private static func isOnline(memberKey: String, in chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) -> Bool {
        guard let peer = AirGroupMembers.peer(key: memberKey, peerId: 0, in: chat, submanagerGroups: submanagerGroups) else {
            return false
        }
        return submanagerGroups.isGroupPeerOnline(withId: UInt32(bitPattern: peer.peerId), in: chat)
    }

    /// The order of the chat list for two groups (AirListBuilder, groupEntry): Khandaq Community pinned above the rest, a
    /// group with members online above one without, then rowOrder.
    static func precedes(_ first: OCTChat, _ second: OCTChat, submanagerGroups: OCTSubmanagerGroups) -> Bool {
        let firstSection = section(of: first, submanagerGroups: submanagerGroups)
        let secondSection = section(of: second, submanagerGroups: submanagerGroups)
        if firstSection != secondSection {
            return firstSection < secondSection
        }
        return AirListBuilder.rowOrder(activity: first.lastActivityDateInterval,
                                       title: ChatListContent.groupTitle(for: first),
                                       id: first.uniqueIdentifier,
                                       before: second.lastActivityDateInterval,
                                       title: ChatListContent.groupTitle(for: second),
                                       id: second.uniqueIdentifier)
    }

    /// The place of the group's section in the list: pinned, live, away.
    private static func section(of chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) -> Int {
        if KhandaqCommunity.isCommunity(chat) {
            return 0
        }
        // KHANDAQ (GRP-11, docs/MEMBERS.md v2): a group where only a test client is online is not live.
        let online = AirGroupMembers.onlineNow(chat: chat, submanagerGroups: submanagerGroups)
        return AirReach.group(online: max(0, online)).isLive ? 1 : 2
    }
}

/// A member of one of our groups whose key in that group is the 64 characters on the New contact line.
struct AirGroupMemberMatch: Equatable {
    let memberKey: String
    let name: String
    let groupName: String
    let chat: OCTChat

    /// The member of a group of ours with the key `hex` there (64 hex characters), you left out; nil for any other
    /// text. Toxcore's list first, then every member the device knows of in each group, whether in it now or only a name
    /// in its history (DESIGN-contact-ids.md §3, OCTSubmanagerGroups.knownMemberName). KHANDAQ (GRP-31,
    /// docs/GROUP-HIDDEN-LIST.md rule 22): never in a group whose member list hides them from us, so no request through
    /// it is offered; the founder and the moderators are found as before.
    static func find(hex: String, submanagerObjects: OCTSubmanagerObjects, submanagerGroups: OCTSubmanagerGroups) -> AirGroupMemberMatch? {
        guard hex.count == AirGroupKey.length, hex.allSatisfy({ $0.isHexDigit }) else {
            return nil
        }
        guard let peers = submanagerObjects.objects(for: .groupPeer, predicate: NSPredicate(format: "peerPublicKeyHex ==[c] %@", hex)) else {
            return nil
        }
        for index in 0..<peers.count {
            guard let peer = peers.object(at: index) as? OCTGroupPeer, !peer.isInvalidated,
                  let chat = submanagerObjects.object(withUniqueIdentifier: peer.chatUniqueIdentifier, for: .chat) as? OCTChat,
                  !chat.isInvalidated, chat.isGroup,
                  !AirGroupMembers.isSelfPeer(UInt32(bitPattern: peer.peerId),
                                              selfPeerId: submanagerGroups.groupSelfPeerId(for: chat),
                                              groupNumber: chat.groupNumber),
                  !submanagerGroups.groupMemberListHidesMember(publicKey: hex, in: chat) else {
                continue
            }
            return AirGroupMemberMatch(memberKey: hex.uppercased(),
                                       name: peer.displayName,
                                       groupName: AirGroupContactOffer.groupTitle(of: chat),
                                       chat: chat)
        }
        guard let chats = submanagerObjects.objects(for: .chat, predicate: NSPredicate(format: "isGroup == YES")) else {
            return nil
        }
        for index in 0..<chats.count {
            guard let chat = chats.object(at: index) as? OCTChat, !chat.isInvalidated,
                  let known = submanagerGroups.knownMemberName(forPublicKeyHex: hex, in: chat),
                  !submanagerGroups.groupMemberListHidesMember(publicKey: hex, in: chat) else {
                continue
            }
            // A member known by their key alone (a private message of ours to them) is named by the label of their
            // key, "Member #A1B2C3"; every name is cleaned (docs/NAMES.md §5).
            let name = NameDisplay.member(raw: known, publicKey: hex)
            return AirGroupMemberMatch(memberKey: hex.uppercased(), name: name, groupName: AirGroupContactOffer.groupTitle(of: chat), chat: chat)
        }
        return nil
    }

    /// What the line says of the member: "«B» in the group «G»".
    var title: String {
        return String(localized: "air_cmd_member_format", NameDisplay.isolate(name), NameDisplay.isolate(groupName))
    }

    static func == (left: AirGroupMemberMatch, right: AirGroupMemberMatch) -> Bool {
        return left.memberKey == right.memberKey && left.name == right.name && left.groupName == right.groupName
            && left.chat.uniqueIdentifier == right.chat.uniqueIdentifier
    }
}

/// On a member's own screen, while they are not a contact: their key in this group with Copy, what it is not, and
/// Add to contacts.
final class AirGroupMemberKeyView: UIView {
    var onCopy: (() -> Void)?
    var onAdd: (() -> Void)?

    private let titleLabel = AirKit.label(.caption, color: KQColor.ink3, lines: 0)
    private let keyLabel = AirKit.label(.mono, color: KQColor.ink2, lines: 0)
    private let noteLabel = AirKit.label(.caption, color: KQColor.ink3, lines: 0)
    private let copyButton = AirButton(style: .normal, title: String(localized: "air_nc_copy"), icon: "copy")
    private let addButton = AirButton(style: .ink, title: String(localized: "air_group_add_contact"), icon: "user-plus")
    private var buttons: UIStackView!

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "air.group.private.memberKey"
        titleLabel.text = String(localized: "air_group_member_key_title")
        titleLabel.accessibilityTraits = UIAccessibilityTraitHeader
        noteLabel.text = String(localized: "air_group_member_key_note")
        keyLabel.accessibilityIdentifier = "air.group.private.memberKey.value"
        copyButton.accessibilityIdentifier = "air.group.private.memberKey.copy"
        copyButton.addTarget(self, action: #selector(copyTapped), for: .touchUpInside)
        addButton.accessibilityIdentifier = "air.group.private.addContact"
        addButton.addTarget(self, action: #selector(addTapped), for: .touchUpInside)
        buttons = AirKit.buttonRow([copyButton, addButton], traits: traitCollection)

        let column = AirKit.column([titleLabel, keyLabel, buttons, noteLabel], spacing: KQSpace.x8)
        addSubview(column)
        column.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        buttons.axis = traitCollection.preferredContentSizeCategory.isAccessibilityCategory ? .vertical : .horizontal
    }

    /// The key in groups of four, on lines of four groups. KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): without
    /// Add to contacts, and the note without its last sentence, unless `offersContact`.
    func configure(key: String, offersContact: Bool = true) {
        keyLabel.text = AirKeyFormat.lines(key)
        keyLabel.accessibilityLabel = String(localized: "air_group_member_key_title")
        keyLabel.accessibilityValue = AirKeyFormat.groups(key).joined(separator: " ")
        addButton.isHidden = !offersContact
        noteLabel.text = AirGroupMemberKeyView.noteText(offersContact: offersContact)
    }

    /// What the key of a member is not, under it: with "Use Add to contacts." while it is offered.
    static func noteText(offersContact: Bool) -> String {
        return String(localized: offersContact ? "air_group_member_key_note" : "air_group_member_key_note_alone")
    }

    @objc private func copyTapped() {
        onCopy?()
    }

    @objc private func addTapped() {
        onAdd?()
    }
}
