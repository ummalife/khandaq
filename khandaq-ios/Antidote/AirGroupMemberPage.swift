// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 5): Key and link, the member's own page (Android's
/// GroupPeerInfoActivity, which iOS takes as it is), titled Group member: their name; their role, presence and "muted" in
/// one line, as their row in the dossier says them; Link while toxcore lists them online, in the words of a contact's
/// dossier; the line of docs/DESIGN-group-member-proof.md section 8 while their link to a contact, kept before the
/// proof, waits for that contact (inbox #161); their key in this group in groups of four with its sentence and Copy key
/// while they are not a contact (AirGroupMemberMenu.pageShowsKey); then the items of rule 2 but Key and link, in their
/// order and on their conditions. It follows the member while it is open.
final class AirGroupMemberPageController: AirScrollController {
    var onOpenFriend: ((OCTFriend) -> Void)?

    private let theme: Theme
    private let chat: OCTChat
    private let submanagerGroups: OCTSubmanagerGroups
    private let submanagerObjects: OCTSubmanagerObjects
    private let submanagerFriends: OCTSubmanagerFriends
    /// The member as the page was opened on, whose key it follows.
    private let opened: AirGroupMember
    private var observers: [NSObjectProtocol] = []

    private lazy var sheet: AirGroupMemberSheet = {
        let sheet = AirGroupMemberSheet(host: self,
                                        theme: theme,
                                        chat: chat,
                                        submanagerGroups: submanagerGroups,
                                        submanagerObjects: submanagerObjects,
                                        submanagerFriends: submanagerFriends)
        sheet.onMembersChanged = { [weak self] in
            self?.build()
        }
        return sheet
    }()

    init(theme: Theme,
         chat: OCTChat,
         member: AirGroupMember,
         submanagerGroups: OCTSubmanagerGroups,
         submanagerObjects: OCTSubmanagerObjects,
         submanagerFriends: OCTSubmanagerFriends) {
        self.theme = theme
        self.chat = chat
        self.opened = member
        self.submanagerGroups = submanagerGroups
        self.submanagerObjects = submanagerObjects
        self.submanagerFriends = submanagerFriends
        super.init(nibName: nil, bundle: nil)
        hidesBottomBarWhenPushed = true
        title = String(localized: "air_group_member_title")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        observers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.group.memberPage"
        sheet.onOpenFriend = onOpenFriend
        let center = NotificationCenter.default
        let chatId = chat.uniqueIdentifier
        observers.append(center.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: .main) { [weak self] note in
            if let id = note.userInfo?[kOCTGroupPeersUpdatedChatUniqueIdentifierKey] as? String, id != chatId {
                return
            }
            self?.build()
        })
        observers.append(center.addObserver(forName: .airLocalStoreDidChange, object: nil, queue: .main) { [weak self] _ in
            self?.build()
        })
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): your setting changed: the member shows the new way.
        observers.append(center.addObserver(forName: OnlineSeenNow.didChange, object: nil, queue: .main) { [weak self] _ in
            self?.build()
        })
        build()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        guard !chat.isInvalidated else {
            navigationController?.popToRootViewController(animated: false)
            return
        }
        build()
    }

    /// The member now, by their key: listed, kept from before, or as the page was opened.
    private var member: AirGroupMember {
        guard !chat.isInvalidated else {
            return opened
        }
        let members = AirGroupMembers.load(chat: chat, submanagerGroups: submanagerGroups)
        return members.first { $0.identity == opened.identity && !$0.isSelf } ?? opened.with(isOnline: false, lastSeen: opened.lastSeen)
    }

    private func build() {
        guard isViewLoaded, !chat.isInvalidated else {
            return
        }
        column.arrangedSubviews.forEach { $0.removeFromSuperview() }
        let member = self.member
        let facts = sheet.facts(of: member)

        let name = AirKit.label(.display, color: KQColor.ink, lines: 0)
        name.text = member.name
        name.accessibilityTraits = UIAccessibilityTraitHeader
        name.accessibilityIdentifier = "air.group.memberPage.name"
        var line = AirGroupRoster.statusLine(for: member, now: Date().timeIntervalSince1970)
        if facts.muted {
            line = String(localized: "air_group_member_status_format", line, String(localized: "air_group_member_muted"))
        }
        let status = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)
        status.text = line
        status.accessibilityIdentifier = "air.group.memberPage.status"
        column.addArrangedSubview(AirKit.column([name, status], spacing: KQSpace.x4))

        // Link, while toxcore lists them online. KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): never of somebody
        // whose presence shows approximately.
        if facts.listed && member.showsOnline,
           let peer = AirGroupMembers.peer(key: member.publicKey, peerId: member.peerId, in: chat, submanagerGroups: submanagerGroups) {
            let link: String?
            switch submanagerGroups.groupPeerConnectionStatus(withId: UInt32(bitPattern: peer.peerId), in: chat) {
                case .UDP:
                    link = String(localized: "air_dossier_link_direct")
                case .TCP:
                    link = String(localized: "air_dossier_link_relay")
                case .none:
                    link = nil
            }
            if let link = link {
                let text = AirKit.body(link)
                text.accessibilityIdentifier = "air.group.memberPage.link"
                // KHANDAQ (redesign v2, C06): no mockup of its own: on a padded card under its heading.
                addSection(String(localized: "air_dossier_link_title"), views: [AirGroupCard.padded([text])])
            }
        }

        // KHANDAQ (inbox #161, docs/DESIGN-group-member-proof.md section 8): a link kept before the proof waits for its
        // contact: the page says so, naming nobody, and shows the key as for anyone who is not a contact.
        if !facts.contact, !member.publicKey.isEmpty,
           submanagerGroups.keptLinkWaits(forMemberPublicKeyHex: member.publicKey, in: chat) {
            let kept = AirKit.note(String(localized: "air_group_member_kept_link"))
            kept.accessibilityIdentifier = "air.group.memberPage.keptLink"
            addSection(nil, views: [kept])
        }

        // Their key in this group, with what it is not, and Copy key, on a padded card under its heading (redesign v2,
        // C06); KHANDAQ (GRP-02, rule 5): not for a contact, whose page has Open the conversation and Copy ID in its place.
        if !member.publicKey.isEmpty, AirGroupMemberMenu.pageShowsKey(facts) {
            let key = member.publicKey.uppercased()
            let keyLabel = AirKit.label(.mono, color: KQColor.ink, lines: 0)
            keyLabel.text = AirKeyFormat.lines(key)
            keyLabel.accessibilityLabel = String(localized: "air_group_member_key_title")
            keyLabel.accessibilityValue = AirKeyFormat.groups(key).joined(separator: " ")
            keyLabel.accessibilityIdentifier = "air.group.memberPage.key"
            let copy = AirButton(style: .normal, title: String(localized: "air_group_member_copy_key"), icon: "copy")
            copy.accessibilityIdentifier = "air.group.memberPage.copyKey"
            copy.addTarget(self, action: #selector(copyKeyTapped), for: .touchUpInside)
            // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): without its last sentence, "Use Add to contacts.", for
            // a member the list hidden from us leaves out.
            let note = AirKit.note(AirGroupMemberKeyView.noteText(offersContact: !facts.listHides))
            note.accessibilityIdentifier = "air.group.memberPage.keyNote"
            addSection(String(localized: "air_group_member_key_title"),
                       views: [AirGroupCard.padded([keyLabel, note, AirKit.leading(copy)])])
        }

        // The items of rule 2 but Key and link.
        let items = sheet.offered(for: member, excluding: [.details])
        guard !items.isEmpty else {
            return
        }
        var rows: [UIView] = []
        for item in items {
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 43): Ban in the danger colour, as Remove from the group.
            let row = AirSettingRow(title: item.title, opens: item == .write || item == .open,
                                    danger: item == .remove || item == .ban)
            row.accessibilityIdentifier = "air.group.memberPage.item." + item.rawValue
            row.addAction(UIAction { [weak self, weak row] _ in
                guard let self = self, let row = row else {
                    return
                }
                self.sheet.run(item, on: self.member, from: row, rect: nil)
            }, for: .touchUpInside)
            rows.append(row)
        }
        addSection(nil, rows: rows)
    }

    @objc private func copyKeyTapped() {
        let key = member.publicKey.uppercased()
        guard !key.isEmpty else {
            return
        }
        AppPasteboard.current.string = key
        AirToast.show(String(localized: "air_group_member_key_copied"), in: navigationController?.view ?? view)
    }
}

/// KHANDAQ (23.12.2026): a member's page is pushed once while a change of its stack runs its course
/// (StackScreenSubject): the member by key, or by number while the key is not known.
extension AirGroupMemberPageController: StackScreenSubject {
    var stackSubject: String? {
        guard !chat.isInvalidated else {
            return nil
        }
        let member = opened.publicKey.isEmpty ? "#\(opened.peerId)" : opened.publicKey
        return "group-member:" + chat.uniqueIdentifier + ":" + member
    }
}
