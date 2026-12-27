// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// The group dossier (E14): your role and what it allows, one plate of Attachments, the group settings and Members, the
/// group key with Copy, Invite and the QR code (or, in a group by invitation only, how members join, with Invite),
/// notifications, the history and "Leave the group".
///
/// KHANDAQ (redesign v2, C06 `members`; a tester of TestFlight 1.4.43, 19.12.2026, and inbox #184): the members stand on
/// a screen of their own, as the kit's Members and Android's (W4): the dossier's row Members, with how many there are,
/// opens this controller again with `membersOnly`, which shows the members alone, under the bar's title Members and the
/// line of the counts, with Invite and Group settings in the bar: the search, the rows (who gets a message now, by
/// role), the note of who they are under them. The founder and the moderators change roles and remove members from a
/// member's sheet there; every change is confirmed, and a role change can be taken back from the toast. In the dossier
/// the 267 rows of Khandaq Community stood above the key, Attachments and the settings.
final class AirGroupDossierController: AirScrollController {
    var onOpenFriend: ((OCTFriend) -> Void)?
    /// KHANDAQ (redesign v2, MED-29): opens the group's conversation, for Show in chat of its gallery where none stands
    /// under the dossier.
    var onOpenChat: ((OCTChat) -> Void)?
    /// The members' screen (redesign v2, C06 `members`), not the dossier.
    let membersOnly: Bool

    private let theme: Theme
    private let chat: OCTChat
    private let submanagerGroups: OCTSubmanagerGroups
    private let submanagerObjects: OCTSubmanagerObjects
    private let submanagerChats: OCTSubmanagerChats
    private let submanagerFiles: OCTSubmanagerFiles
    private let submanagerFriends: OCTSubmanagerFriends

    private var members: [AirGroupMember] = []
    private var query = ""
    private var observers: [NSObjectProtocol] = []
    private let membersHolder = UIStackView()
    private let membersNote = AirKit.note("")
    private var search: AirSearchField?
    /// Whether the screen has offered the search by name (AirGroupRoster.offersSearch).
    private var offersSearch = false
    /// KHANDAQ (mute for a time, 30.11.2026): the row Notifications, in place of the switch "Mute" (docs/SOUNDS.md,
    /// rule 11).
    let notifyRow = AirNotifyRow(inset: KQSpacing.rowInline)
    /// KHANDAQ (task 16, stage 3, part 2): the row Wallpaper, on the plate of Notifications right under its row
    /// (design/DESIGN.md, "Where Wallpaper is"): the group's own wallpaper by its name, or "Same as all chats".
    let wallpaperRow = AirSettingRow(title: String(localized: "chat_wallpaper_item"))
    private let muteNote = AirKit.note("")
    private var memberRows: [AirGroupMemberRow] = []
    /// KHANDAQ (inbox #81): the photos of the members known as contacts, read with the members (reloadMembers).
    private let memberPhotos = AirMemberPhotos()
    /// The rows of the members on their plate, kept from one update of the members to the next (inbox #52).
    private let memberList = UIStackView()
    private let memberPlate = UIView()
    /// KHANDAQ (inbox #105): the members not seen for a long time, under a heading of their own, shown only with
    /// somebody under it.
    private let oldHeading = AirKit.heading(String(localized: "air_group_members_old"))
    private let oldList = UIStackView()
    private let oldPlate = UIView()
    /// KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 18): under the rows, while the member list hidden from us leaves
    /// some out.
    private let othersHidden = AirKit.note(AirGroupHiddenList.othersHiddenText)
    /// The animation that moves the rows to their places after an update of the members.
    private var memberAnimator: UIViewPropertyAnimator?
    /// Who can join as the key section was last built for, and the watch on the stored privacy that
    /// rebuilds it once that changes. KHANDAQ (02.12.2026, GRP-05): the same watch follows who writes.
    private var shownPrivacy: AirGroupPrivacy?
    /// KHANDAQ (X-3, docs/GROUP-SETTINGS.md sections 6 and 8): whether the group had synced here and whether it was left,
    /// as the screen was last built.
    private var shownSynced: Bool?
    private var shownLeft: Bool?
    /// KHANDAQ (task 46): whether the line on the group's password stood under Share link as the screen was last built;
    /// nil while the screen shows no link of a group we are in.
    private var shownPassword: Bool?
    private var privacyToken: RLMNotificationToken?
    /// KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rules 1 to 4, 34 and 35; redesign v2, C06): the group's tile at the head, its
    /// photo or its initials; under the head the rows of the photo for its founder and moderators (AirGroupPhoto.rows),
    /// with the line of what did not go under them. The watch on the chat's photo follows a change made here or by
    /// another founder or moderator.
    let headTile = AirGroupHeadTile()
    private let photoSection = AirKit.column([], spacing: KQSpace.x8)
    private let photoNote = AirKit.note("")
    /// The rows of the photo as last built, and whether the group had a picture then.
    private var shownPhoto: (rows: AirGroupPhoto.Rows, has: Bool)?
    /// A change of the photo on its way to objcTox: further taps on its rows wait for it, as on Android.
    private(set) var photoBusy = false
    private var photoPicker: AirGroupPhotoPicker?
    private let photoWatch = AirGroupPhotoWatch()
    /// Who writes as the line of your role, the heading of the members and the note under it were last drawn for.
    private var shownVoice: OCTToxGroupVoiceState?
    private weak var roleLabel: UILabel?
    private weak var membersHeading: UILabel?
    /// The dossier's row that opens the members' screen, with how many there are; nil on that screen.
    private weak var membersRow: AirSettingRow?
    /// The bar's title of the members' screen: Members, and the line of the counts under it.
    private let membersTitle = ChatGalleryTitleView()
    /// The actions on a member, from the member's row.
    private lazy var memberSheet: AirGroupMemberSheet = {
        let sheet = AirGroupMemberSheet(host: self,
                                        theme: theme,
                                        chat: chat,
                                        submanagerGroups: submanagerGroups,
                                        submanagerObjects: submanagerObjects,
                                        submanagerFriends: submanagerFriends)
        sheet.onMembersChanged = { [weak self] in
            self?.reloadMembers(animated: true)
        }
        return sheet
    }()

    init(theme: Theme,
         chat: OCTChat,
         submanagerGroups: OCTSubmanagerGroups,
         submanagerObjects: OCTSubmanagerObjects,
         submanagerChats: OCTSubmanagerChats,
         submanagerFiles: OCTSubmanagerFiles,
         submanagerFriends: OCTSubmanagerFriends,
         membersOnly: Bool = false) {
        self.membersOnly = membersOnly
        self.theme = theme
        self.chat = chat
        self.submanagerGroups = submanagerGroups
        self.submanagerObjects = submanagerObjects
        self.submanagerChats = submanagerChats
        self.submanagerFiles = submanagerFiles
        self.submanagerFriends = submanagerFriends
        super.init(nibName: nil, bundle: nil)
        hidesBottomBarWhenPushed = true
        title = String(localized: membersOnly ? "air_group_members" : "air_group_dossier_title")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        observers.forEach { NotificationCenter.default.removeObserver($0) }
        privacyToken?.invalidate()
        AirGroupPhoto.forgetViewerFile()
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = membersOnly ? "air.group.members" : "air.group.dossier"
        if membersOnly {
            membersTitle.title.text = title
            membersTitle.subtitle.accessibilityIdentifier = "air.group.members.counts"
            navigationItem.titleView = membersTitle
        }
        membersHolder.axis = .vertical
        membersHolder.spacing = KQSpace.x8
        memberList.axis = .vertical
        memberPlate.backgroundColor = KQColor.surface
        memberPlate.layer.cornerRadius = KQRadius.cardPhone
        memberPlate.layer.cornerCurve = .continuous
        memberPlate.clipsToBounds = true
        memberPlate.isHidden = true
        memberPlate.addSubview(memberList)
        memberList.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        membersHolder.addArrangedSubview(memberPlate)
        oldHeading.accessibilityIdentifier = "air.group.dossier.membersOld"
        oldHeading.isHidden = true
        oldList.axis = .vertical
        oldPlate.backgroundColor = KQColor.surface
        oldPlate.layer.cornerRadius = KQRadius.cardPhone
        oldPlate.layer.cornerCurve = .continuous
        oldPlate.clipsToBounds = true
        oldPlate.isHidden = true
        oldPlate.addSubview(oldList)
        oldList.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        membersHolder.addArrangedSubview(oldHeading)
        membersHolder.addArrangedSubview(oldPlate)
        othersHidden.accessibilityIdentifier = "air.group.dossier.othersHidden"
        othersHidden.isHidden = true
        membersHolder.addArrangedSubview(othersHidden)
        notifyRow.accessibilityIdentifier = "air.group.dossier.notify"
        notifyRow.menuProvider = { [weak self] in
            guard let self = self, !self.chat.isInvalidated else {
                return nil
            }
            return ChatMuteMenu.menu(for: self.chat, groups: self.submanagerGroups, present: { [weak self] controller in
                self?.present(controller, animated: true, completion: nil)
            })
        }

        wallpaperRow.accessibilityIdentifier = "air.group.dossier.wallpaper"
        wallpaperRow.addTarget(self, action: #selector(wallpaperTapped), for: .touchUpInside)

        headTile.addTarget(self, action: #selector(headTileTapped), for: .touchUpInside)
        photoSection.accessibilityIdentifier = "air.group.dossier.photo"
        photoNote.accessibilityIdentifier = "air.group.dossier.photo.note"

        let center = NotificationCenter.default
        let chatId = chat.uniqueIdentifier
        // KHANDAQ (mute for a time, 30.11.2026): muted or unmuted here or in the list, or a mute ran out.
        for name in [Notification.Name.airLocalStoreDidChange, .chatNotificationsDidChange] {
            observers.append(center.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                self?.updateMute()
            })
        }
        // KHANDAQ (task 16, stage 3, part 2): the group's own wallpaper applied or reset on its screen.
        observers.append(center.addObserver(forName: ThemeAppearance.chatWallpaperDidChangeNotification, object: nil,
                                            queue: .main) { [weak self] _ in
            self?.updateWallpaper()
        })
        observers.append(center.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: .main) { [weak self] note in
            if let id = note.userInfo?[kOCTGroupPeersUpdatedChatUniqueIdentifierKey] as? String, id != chatId {
                return
            }
            self?.reloadMembers(animated: true)
        })
        observers.append(center.addObserver(forName: .octGroupConnectionStatusChange, object: nil, queue: .main) { [weak self] note in
            if let id = note.userInfo?[kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey] as? String, id != chatId {
                return
            }
            self?.reloadMembers(animated: false)
            // KHANDAQ (X-3, section 6, rule 6): the group may have synced: who can join is known now.
            self?.privacyMayHaveChanged()
        })
        // KHANDAQ (UX-1, NET-01): our own node went off or came back: the head and the marks of the members lose their
        // presence, or have it back at once.
        observers.append(center.addObserver(forName: AirSelfNetwork.didChange, object: nil, queue: .main) { [weak self] _ in
            self?.reloadMembers(animated: false)
        })
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): your setting changed: the members show the new way.
        observers.append(center.addObserver(forName: OnlineSeenNow.didChange, object: nil, queue: .main) { [weak self] _ in
            self?.reloadMembers(animated: false)
        })
        // KHANDAQ (inbox #81): a contact changed their photo, or came or went: the rows of the members known as them follow.
        memberPhotos.watchContacts(in: submanagerObjects) { [weak self] in
            self?.reloadMembers(animated: false)
        }
        build()
        observePrivacy()
        observePhoto()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        guard !chat.isInvalidated else {
            navigationController?.popToRootViewController(animated: false)
            return
        }
        submanagerGroups.refreshPeers(for: chat)
        reloadMembers(animated: false)
        privacyMayHaveChanged()
    }

    // MARK: Building

    private var selfRole: OCTToxGroupRole {
        return submanagerGroups.selfRole(in: chat)
    }

    private var groupName: String {
        let name = ChatListContent.groupTitle(for: chat)
        return name.isEmpty ? String(localized: "group_chat_default_title") : name
    }

    private var chatIdHex: String {
        return ((try? submanagerGroups.chatIdHex(for: chat)) ?? chat.groupChatIdHex ?? "").uppercased()
    }

    /// KHANDAQ (task 46, docs/LINKS.md section 5): the group's link, with the name it goes by (none for a group without
    /// one, never the word that stands in for it); nil without a key.
    private var groupLink: String? {
        let key = chatIdHex
        return key.isEmpty ? nil : KhandaqLink.groupLink(chatId: key, name: ChatListContent.namedGroupTitle(for: chat))
    }

    /// KHANDAQ (task 46): whether the group has a password, as its settings say it (GroupInfoController): what toxcore
    /// holds, else what the profile stored.
    private var hasPassword: Bool {
        return !(((try? submanagerGroups.groupPassword(for: chat)) ?? chat.groupPassword) ?? "").isEmpty
    }

    private var privacy: AirGroupPrivacy {
        var error: NSError?
        return AirGroupPrivacy(state: submanagerGroups.groupPrivacyState(for: chat, error: &error))
    }

    /// Who may write in the group, as the founder left it: everyone, the moderators and the founder, or the founder.
    private var voiceState: OCTToxGroupVoiceState {
        var error: NSError?
        return submanagerGroups.groupVoiceState(for: chat, error: &error)
    }

    private var composeRight: AirGroupComposeRight {
        return AirGroupComposeRight.make(selfRole: selfRole, voiceState: voiceState)
    }

    /// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8): a group left with its history.
    private var isLeft: Bool {
        return submanagerGroups.isGroupLeft(for: chat)
    }

    private func build() {
        column.arrangedSubviews.forEach { $0.removeFromSuperview() }
        let left = isLeft
        shownLeft = left
        shownPassword = nil
        if membersOnly {
            buildMembers(left: left)
            return
        }
        if left {
            buildLeft()
            return
        }
        let role = selfRole

        // The group, and how many are here.
        let name = AirKit.label(.display, color: KQColor.ink, lines: 0)
        name.text = groupName
        name.accessibilityTraits = UIAccessibilityTraitHeader
        name.accessibilityIdentifier = "air.group.dossier.name"
        var head: [UIView] = [name]
        // KHANDAQ (inbox #13, 27.11): the name the group was made with, under the name it goes by now, says
        // what it is ("Originally “Book club”"); Khandaq Community has one name only.
        if let original = AirGroupTopicWords.originalNameLine(for: chat) {
            let line = AirKit.body(original)
            line.accessibilityIdentifier = "air.group.dossier.originalName"
            head.append(line)
        }
        let counts = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)
        counts.font = KQFont.tabular(KQFont.font(.label, weight: 400))
        counts.accessibilityIdentifier = "air.group.dossier.counts"
        head.append(counts)
        column.addArrangedSubview(headColumn(head))

        // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rules 1 to 3 and 35; redesign v2, C06): the group's photo first, for its
        // founder and moderators only, as Android's group settings have it under the group's card.
        column.addArrangedSubview(photoSection)
        shownPhoto = nil
        updatePhoto()

        // KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 2): Khandaq Community says what it is, why the person is in
        // it and what they can do, under its name, while we are in it (a group left is built by buildLeft); there whether
        // the card of its chat was dismissed or not.
        if KhandaqCommunity.hint(explains: KhandaqCommunity.explainsItself(chat), member: true, seen: true).section {
            let words = AirKit.body(KhandaqCommunity.infoWords)
            words.accessibilityIdentifier = "air.group.dossier.communityHint"
            addSection(String(localized: "air_community_hint_title"), views: [AirGroupCard.padded([words])])
        }

        // KHANDAQ (redesign v2, C06): the sections without a mockup of their own (what this group is, your role, who can
        // join, the key) stand on padded cards of the kit under their headings (AirGroupCard), as Android's dossier.

        // Your role, a member's by who writes (GRP-05).
        let roleText = AirKit.body(AirGroupRoles.explanation(role, voiceState: voiceState))
        roleText.accessibilityIdentifier = "air.group.dossier.role"
        roleLabel = roleText
        addSection(String(localized: "air_group_your_role"), views: [AirGroupCard.padded([roleText])])

        // KHANDAQ (inbox #184, 21.12.2026; design/DESIGN.md, "The dossier"): what a member opens most stands above the
        // members, as on Android: one plate right under Your role holds Attachments, Group settings and Members, in that
        // order, each with its glyph; Attachments and the settings stood under the members, the key and Notifications.
        // The settings hold everything else the group has: your name in it, its name (Khandaq Community: its topic),
        // password, limits, who may write. The members are on a screen of their own: here the row that opens it.
        let settings = AirSettingRow(title: String(localized: "air_group_settings"),
                                     detail: AirGroupTopicWords(chat: chat).settingsDetail, icon: "settings")
        settings.accessibilityIdentifier = "air.group.dossier.settings"
        settings.addTarget(self, action: #selector(settingsTapped), for: .touchUpInside)
        addSection(nil, rows: [attachmentsRow(), settings, makeMembersRow()])

        // The key. It is shown, copied and put in a QR code only while anyone with it can join: a group
        // by invitation only cannot be joined by its key, so instead it says how members join, with
        // Invite, and its founder can open it to anyone with the key from here.
        let key = chatIdHex
        let privacy = self.privacy
        shownPrivacy = privacy
        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6, rule 6): before the group synced here toxcore holds its own
        // default (public), which is no privacy of the group: its key is neither shown nor copied nor shared as a QR
        // code, and Who can join says Connecting, without a note; Invite stays.
        let synced = submanagerGroups.isGroupSynced(for: chat)
        shownSynced = synced
        if !key.isEmpty {
            let invite = AirButton(style: .normal, title: String(localized: "air_group_invite"), icon: "user-plus")
            invite.accessibilityIdentifier = "air.group.dossier.invite"
            invite.addTarget(self, action: #selector(inviteTapped), for: .touchUpInside)
            if !synced {
                let line = AirKit.body(String(localized: "air_network_title_connecting"))
                line.accessibilityIdentifier = "air.group.dossier.joinUnknown"
                addSection(String(localized: "air_group_settings_join"), views: [AirGroupCard.padded([line, AirKit.leading(invite)])])
            }
            else if privacy == .inviteOnly {
                let line = AirKit.body(privacy.consequence)
                line.accessibilityIdentifier = "air.group.dossier.inviteOnly"
                var rows: [UIView] = []
                if role == .founder {
                    let open = AirGroupPrivacy.openById
                    rows.append(AirSettingRow.toggle(title: open.title,
                                                     detail: open.consequence,
                                                     isOn: false,
                                                     identifier: "air.group.dossier.openByKey") { [weak self] on in
                        self?.openByKeyChanged(on)
                    })
                }
                addSection(String(localized: "air_group_settings_join"), views: [AirGroupCard.padded([line, AirKit.leading(invite)])],
                           rows: rows)
            }
            else {
                let keyLabel = AirKit.label(.mono, color: KQColor.ink, lines: 0)
                keyLabel.text = AirKeyFormat.lines(key)
                keyLabel.accessibilityLabel = String(localized: "air_group_key")
                keyLabel.accessibilityValue = AirKeyFormat.groups(key).joined(separator: " ")
                keyLabel.accessibilityIdentifier = "air.group.dossier.key"
                let copy = AirButton(style: .normal, title: String(localized: "air_group_copy_key"), icon: "copy")
                copy.accessibilityIdentifier = "air.group.dossier.copy"
                copy.addTarget(self, action: #selector(copyKey), for: .touchUpInside)
                let qr = AirButton(style: .normal, title: String(localized: "air_dossier_qr"), icon: "scan")
                qr.accessibilityIdentifier = "air.group.dossier.qr"
                qr.addTarget(self, action: #selector(qrTapped), for: .touchUpInside)
                let buttons = AirKit.buttonRow([copy, invite], traits: traitCollection)
                // KHANDAQ (task 46, docs/LINKS.md section 5): the group's link, copied or shared as one's own is, under
                // them; that its password is not in it, under Share link.
                var parts: [UIView] = [keyLabel, AirKit.note(privacy.consequence), buttons, linkButtons()]
                let password = hasPassword
                shownPassword = password
                if password {
                    let note = AirKit.note(String(localized: "link_group_password_note"))
                    note.accessibilityIdentifier = "air.group.dossier.passwordNote"
                    parts.append(note)
                }
                parts.append(AirKit.leading(qr))
                addSection(String(localized: "air_group_key"), views: [AirGroupCard.padded(parts)])
            }
        }

        // Notifications, and Wallpaper under it.
        var notificationRows: [UIView] = [notifyRow]
        if ChatWallpaperTarget.key(of: chat) != nil {
            notificationRows.append(wallpaperRow)
        }
        let notifications = addSection(String(localized: "air_dossier_notifications_title"), rows: notificationRows)
        updateMute()
        updateWallpaper()
        notifications.addArrangedSubview(muteNote)

        // The history on this device; its Attachments stand above the members (inbox #184).
        var historyRows: [UIView] = []
        let systemCount = Int(submanagerGroups.groupSystemMessageCount(for: chat))
        if systemCount > 0 {
            let system = AirSettingRow(title: String(localized: "air_group_remove_system_format", systemCount), opens: false)
            system.accessibilityIdentifier = "air.group.dossier.system"
            system.addTarget(self, action: #selector(removeSystemTapped(_:)), for: .touchUpInside)
            historyRows.append(system)
        }
        let clear = AirSettingRow(title: String(localized: "air_group_clear_history"), opens: false, danger: true)
        clear.accessibilityIdentifier = "air.group.dossier.clear"
        clear.addTarget(self, action: #selector(clearTapped(_:)), for: .touchUpInside)
        historyRows.append(clear)
        addSection(String(localized: "air_group_history"), rows: historyRows, note: String(localized: "air_group_history_note"))

        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rules 1 and 6): Leave the group asks whether its history stays.
        let leave = AirButton(style: .danger, title: String(localized: "air_group_leave"))
        leave.accessibilityIdentifier = "air.group.dossier.leave"
        leave.addTarget(self, action: #selector(leaveTapped(_:)), for: .touchUpInside)
        addSection(nil, views: [leave], note: String(localized: "air_group_leave_choice_note"))

        reloadMembers(animated: false)
        counts.text = reach.headerText
        countsLabel = counts
    }

    /// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 2): the dossier of a group left with its history: its name,
    /// its files (Attachments), the members this device saw last, whose rows open nothing, its key while anyone with it
    /// can join, and Delete in place of Leave the group.
    private func buildLeft() {
        shownPrivacy = privacy
        shownSynced = false
        let name = AirKit.label(.display, color: KQColor.ink, lines: 0)
        name.text = groupName
        name.accessibilityTraits = UIAccessibilityTraitHeader
        name.accessibilityIdentifier = "air.group.dossier.name"
        var head: [UIView] = [name]
        if let original = AirGroupTopicWords.originalNameLine(for: chat) {
            let line = AirKit.body(original)
            line.accessibilityIdentifier = "air.group.dossier.originalName"
            head.append(line)
        }
        let leftLine = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 39 and 40): the line of the field, of the removal or the ban
        // that took us out, as Android's dossier says it.
        leftLine.text = AirGroupLeftLine.text(for: chat, submanagerGroups: submanagerGroups)
        leftLine.accessibilityIdentifier = "air.group.dossier.left"
        head.append(leftLine)
        // KHANDAQ (GRP-25, rule 4): the photo it had stays, with no rows of it.
        column.addArrangedSubview(headColumn(head))
        shownPhoto = nil
        updatePhoto()

        // Attachments above the members this device saw last, on one plate, as in the dossier of a group we are in
        // (inbox #184); a group we left has no settings.
        addSection(nil, rows: [attachmentsRow(), makeMembersRow()])
        roleLabel = nil

        let key = chatIdHex
        if !key.isEmpty && privacy == .openById {
            let keyLabel = AirKit.label(.mono, color: KQColor.ink, lines: 0)
            keyLabel.text = AirKeyFormat.lines(key)
            keyLabel.accessibilityLabel = String(localized: "air_group_key")
            keyLabel.accessibilityValue = AirKeyFormat.groups(key).joined(separator: " ")
            keyLabel.accessibilityIdentifier = "air.group.dossier.key"
            let copy = AirButton(style: .normal, title: String(localized: "air_group_copy_key"), icon: "copy")
            copy.accessibilityIdentifier = "air.group.dossier.copy"
            copy.addTarget(self, action: #selector(copyKey), for: .touchUpInside)
            let qr = AirButton(style: .normal, title: String(localized: "air_dossier_qr"), icon: "scan")
            qr.accessibilityIdentifier = "air.group.dossier.qr"
            qr.addTarget(self, action: #selector(qrTapped), for: .touchUpInside)
            addSection(String(localized: "air_group_key"),
                       views: [AirGroupCard.padded([keyLabel, AirKit.buttonRow([copy, qr], traits: traitCollection),
                                                    linkButtons()])])
        }

        let delete = AirButton(style: .danger, title: String(localized: "air_group_delete"))
        delete.accessibilityIdentifier = "air.group.dossier.delete"
        delete.addTarget(self, action: #selector(deleteTapped(_:)), for: .touchUpInside)
        addSection(nil, views: [delete])

        reloadMembers(animated: false)
    }

    private weak var countsLabel: UILabel?

    /// KHANDAQ (task 46): Copy link and Share link, side by side, under the key.
    private func linkButtons() -> UIStackView {
        let copyLink = AirButton(style: .normal, title: String(localized: "air_you_copy_link"), icon: "link")
        copyLink.accessibilityIdentifier = "air.group.dossier.copyLink"
        copyLink.addTarget(self, action: #selector(copyLinkTapped), for: .touchUpInside)
        let shareLink = AirButton(style: .normal, title: String(localized: "link_group_share"), icon: "share")
        shareLink.accessibilityIdentifier = "air.group.dossier.shareLink"
        shareLink.addTarget(self, action: #selector(shareLinkTapped(_:)), for: .touchUpInside)
        return AirKit.buttonRow([copyLink, shareLink], traits: traitCollection)
    }

    /// The row Attachments, with the files glyph, which opens the chat's gallery. KHANDAQ (redesign v2, MED-29;
    /// docs/CHAT-GALLERY.md section 11, item 8): the word of the person's dossier and of the gallery it opens; it said
    /// Files.
    private func attachmentsRow() -> AirSettingRow {
        let files = AirSettingRow(title: String(localized: "attachments_title"), icon: "files")
        files.accessibilityIdentifier = "air.group.dossier.files"
        files.addTarget(self, action: #selector(filesTapped), for: .touchUpInside)
        return files
    }

    /// The dossier's row Members, with how many there are (reloadMembers), which opens the members' screen; it stands
    /// last on the plate of Attachments (inbox #184).
    private func makeMembersRow() -> AirSettingRow {
        let row = AirSettingRow(title: String(localized: "air_group_members"), icon: "users")
        row.accessibilityIdentifier = "air.group.dossier.members"
        row.addTarget(self, action: #selector(membersTapped), for: .touchUpInside)
        membersRow = row
        return row
    }

    /// The members' screen (C06 `members`): the search from 20 members, the rows on their plates, and under them who
    /// they are (the heading of the list as the kit's note: who gets a message now, or the members this device has
    /// seen) and the note of who gets it now. A group left with its history: the members this device saw last, whose
    /// rows open nothing, with no search; nothing in the bar.
    private func buildMembers(left: Bool) {
        // As the dossier, the screen is built again once the group synced, was left, or who can join changed
        // (privacyMayHaveChanged).
        shownPrivacy = privacy
        shownSynced = left ? false : submanagerGroups.isGroupSynced(for: chat)
        var views: [UIView] = []
        if left {
            search = nil
        }
        else {
            let field = AirSearchField(placeholder: String(localized: "air_group_search_members"))
            field.accessibilityIdentifier = "air.group.dossier.search"
            field.onChange = { [weak self] text in
                self?.query = text
                self?.reloadMembers(animated: false)
            }
            search = field
            views.append(field)
        }
        views.append(membersHolder)
        let heading = AirKit.note("")
        heading.accessibilityIdentifier = "air.group.dossier.membersHeading"
        membersHeading = heading
        views.append(heading)
        views.append(membersNote)
        roleLabel = nil
        addSection(nil, views: views)
        // As the kit's bar: Invite, then Group settings at its end; neither in a group we left.
        if left {
            navigationItem.rightBarButtonItems = nil
        }
        else {
            let settings = AirBarItem.make(icon: "settings", label: String(localized: "air_group_settings"),
                                           identifier: "air.group.members.settings", target: self,
                                           action: #selector(settingsTapped))
            let invite = AirBarItem.make(icon: "user-plus", label: String(localized: "air_group_invite"),
                                         identifier: "air.group.members.invite", target: self, action: #selector(inviteTapped))
            navigationItem.rightBarButtonItems = [settings, invite]
        }
        reloadMembers(animated: false)
    }

    @objc private func membersTapped() {
        let members = AirGroupDossierController(theme: theme,
                                                chat: chat,
                                                submanagerGroups: submanagerGroups,
                                                submanagerObjects: submanagerObjects,
                                                submanagerChats: submanagerChats,
                                                submanagerFiles: submanagerFiles,
                                                submanagerFriends: submanagerFriends,
                                                membersOnly: true)
        members.onOpenFriend = onOpenFriend
        members.onOpenChat = onOpenChat
        navigationController?.pushViewController(members, animated: true)
    }

    // MARK: Photo

    /// The head: the group's tile on the leading side, 12 over the name, then the name and the lines under it.
    private func headColumn(_ head: [UIView]) -> UIStackView {
        headTile.removeFromSuperview()
        let tile = AirKit.leading(headTile)
        let stack = AirKit.column([tile] + head, spacing: KQSpace.x4)
        stack.setCustomSpacing(KQSpace.x12, after: tile)
        return stack
    }

    /// The tile at the head and the rows of the photo as the chat and objcTox have them now: the rows made again only
    /// when what they offer changed (on or off, a picture or none), the tile told each time (it keeps a picture that
    /// stayed the same).
    func updatePhoto() {
        guard isViewLoaded, !membersOnly, !chat.isInvalidated else {
            return
        }
        let picture = AirGroupPhoto.image(of: chat)
        let style = ChatListContent.tileStyle(for: chat, title: groupName)
        headTile.show(style: style, photo: picture)
        let rows = AirGroupPhoto.rows(check: submanagerGroups.groupPhotoEditCheck(in: chat), selfRole: selfRole,
                                      left: shownLeft == true)
        let has = picture != nil
        if let shown = shownPhoto, shown.rows == rows, shown.has == has {
            return
        }
        shownPhoto = (rows, has)
        buildPhotoRows(rows, has: has)
    }

    /// Set a photo when the group has none, else Change photo and Remove the photo (rule 35), with the line under them:
    /// why they are off (rule 2), or what did not go.
    private func buildPhotoRows(_ rows: AirGroupPhoto.Rows, has: Bool) {
        photoSection.arrangedSubviews.forEach { $0.removeFromSuperview() }
        photoSection.isHidden = rows == .none
        guard rows != .none else {
            return
        }
        let on = rows == .on
        let choose = AirSettingRow(title: String(localized: has ? "air_you_change_photo" : "air_first_photo_add"),
                                   opens: false, icon: has ? "image" : "image-plus")
        choose.accessibilityIdentifier = "air.group.dossier.photo.choose"
        choose.addTarget(self, action: #selector(photoChooseTapped), for: .touchUpInside)
        var photoRows: [UIView] = [choose]
        if has {
            let remove = AirSettingRow(title: String(localized: "air_first_photo_remove"), opens: false, danger: true,
                                       icon: "image-minus")
            remove.accessibilityIdentifier = "air.group.dossier.photo.remove"
            remove.addTarget(self, action: #selector(photoRemoveTapped), for: .touchUpInside)
            photoRows.append(remove)
        }
        if !on {
            for case let row as AirSettingRow in photoRows {
                row.isEnabled = false
                row.isUserInteractionEnabled = false
                row.alpha = AirGroupPhoto.offAlpha
                row.accessibilityTraits = UIAccessibilityTraitStaticText | UIAccessibilityTraitNotEnabled
            }
        }
        let list = AirKit.column(photoRows, spacing: 0)
        list.backgroundColor = KQColor.surface
        AirKit.addRowHairlines(photoRows)
        let plate = AirKit.card()
        plate.addSubview(list)
        list.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        photoSection.addArrangedSubview(plate)
        photoNote.textColor = KQColor.ink2
        photoNote.text = on ? nil : String(localized: "air_group_photo_offline")
        photoNote.isHidden = on
        photoSection.addArrangedSubview(photoNote)
    }

    /// What did not go, in red under the rows, and said at once to VoiceOver (E21).
    private func sayPhoto(_ words: String) {
        photoNote.textColor = KQColor.danger
        photoNote.text = words
        photoNote.isHidden = false
        // KHANDAQ (APP-13 i3, DESIGN-spaces.md 7.1): under a lock the words wait for it to go, and are said then only
        // while the line still shows them (SpokenGate).
        SpokenGate.say(words, from: photoNote, still: { [weak self] in self?.photoNote.text == words })
    }

    /// The line under the rows goes back to what the rows say on their own: nothing while they are on.
    private func endPhotoLine() {
        guard shownPhoto?.rows == .on else {
            return
        }
        photoNote.text = nil
        photoNote.isHidden = true
    }

    /// The photo is the chat's, written by objcTox when it is taken, changed here or removed: the head and the rows
    /// follow it.
    private func observePhoto() {
        photoWatch.watch(chat) { [weak self] in
            self?.updatePhoto()
        }
    }

    @objc private func headTileTapped() {
        guard !chat.isInvalidated, headTile.opens else {
            return
        }
        AirGroupPhoto.open(chat, title: groupName, from: self)
    }

    /// The picker, then the crop, then objcTox: Done shows the new photo (through the watch); anything else is said
    /// under the rows.
    @objc private func photoChooseTapped() {
        guard !photoBusy, !chat.isInvalidated else {
            return
        }
        endPhotoLine()
        let picker = AirGroupPhotoPicker()
        photoPicker = picker
        photoBusy = true
        picker.start(from: self) { [weak self] outcome in
            guard let self = self else {
                return
            }
            self.photoPicker = nil
            switch outcome {
                case .cancelled:
                    self.photoBusy = false
                case .unusable:
                    self.photoBusy = false
                    self.sayPhoto(String(localized: "air_group_photo_unusable"))
                case .square(let square):
                    self.setPhoto(square)
            }
        }
    }

    /// The square goes to objcTox, which makes its JPEG off the main thread and answers on it.
    func setPhoto(_ square: UIImage) {
        guard !chat.isInvalidated else {
            photoBusy = false
            return
        }
        photoBusy = true
        submanagerGroups.setGroupPhoto(square, in: chat) { [weak self] result in
            self?.photoChanged(result)
        }
    }

    @objc private func photoRemoveTapped() {
        guard !photoBusy, !chat.isInvalidated else {
            return
        }
        endPhotoLine()
        photoChanged(submanagerGroups.removeGroupPhoto(in: chat))
    }

    private func photoChanged(_ result: OCTGroupPhotoResult) {
        photoBusy = false
        guard isViewLoaded, !chat.isInvalidated else {
            return
        }
        // The rows may offer something else now (a picture or none, the group gone off, another role): they follow
        // first, then the line says what did not go.
        updatePhoto()
        guard let words = AirGroupPhoto.failure(result, selfRole: selfRole) else {
            return
        }
        // Rows that went (our role is no founder's or moderator's any more) leave no line to say it on: a toast says it.
        if photoSection.isHidden || photoSection.superview == nil {
            toast(words)
        }
        else {
            sayPhoto(words)
        }
    }

    /// KHANDAQ (inbox #105): the members and the numbers by the rule of every client, as the list was last read.
    private var memberCounts: AirGroupMemberCounts?

    private var reach: AirGroupReach {
        return (memberCounts ?? loadCounts()).reach
    }

    // MARK: Members

    private func loadCounts() -> AirGroupMemberCounts {
        return AirGroupMembers.counts(chat: chat, submanagerGroups: submanagerGroups)
    }

    private func reloadMembers(animated: Bool) {
        guard isViewLoaded, !chat.isInvalidated else {
            return
        }
        // KHANDAQ (inbox #52, 29.11.2026): an update of the members changes the rows in place, adds and takes away only
        // the rows of the members who came and went, and keeps the list where you scrolled it. Every update made all the
        // rows again, every few seconds in a big group, and while you scrolled the list with the keyboard open the screen
        // went back up to the search field.
        let onScreen = view.window != nil
        if onScreen {
            view.layoutIfNeeded()
        }
        let counted = loadCounts()
        memberCounts = counted
        members = counted.members
        memberPhotos.reload(chat: chat, submanagerGroups: submanagerGroups, submanagerObjects: submanagerObjects)
        // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rules 18 to 20): while the member list is hidden from us, both parts
        // list the founder, the moderators and you, and the search finds those alone; every number stays.
        let listHidden = submanagerGroups.groupMemberListHiddenFromUs(in: chat)
        let listedCurrent = AirGroupHiddenList.listed(counted.current, hidden: listHidden)
        let listedOld = AirGroupHiddenList.listed(counted.old, hidden: listHidden)
        // KHANDAQ (inbox #105): the current members, then those not seen for a long time; the search covers both.
        let shownCurrent = AirGroupRoster.filtered(listedCurrent, query: query)
        let shownOld = AirGroupRoster.filtered(listedOld, query: query)
        let shown = shownCurrent + shownOld
        let now = Date().timeIntervalSince1970
        let reachNow = counted.reach
        let place = onScreen ? memberListPlace(keeping: shown) : nil

        // FLIP: where each member's row stood on the screen, so after a change of role it moves to the place of its new
        // role (a row made anew for a member, once their row opens or no longer does, moves from where the old one stood).
        if let animator = memberAnimator, animator.state == .active {
            animator.stopAnimation(true)
        }
        memberAnimator = nil
        let moves = animated && !UIAccessibilityIsReduceMotionEnabled() && onScreen
        var before: [String: CGFloat] = [:]
        if moves {
            for row in memberRows {
                before[row.member.identity] = row.convert(row.bounds, to: view).minY
            }
        }
        for row in memberRows {
            row.transform = .identity
            row.alpha = 1
        }

        let header = reachNow.headerText
        if let counts = countsLabel, counts.text != header {
            counts.text = header
        }
        // KHANDAQ (02.12.2026, GRP-05): who writes, and your role, as they are now: the line of your role and the
        // heading of the members follow them in place, and the note under the heading below.
        let voice = voiceState
        let role = selfRole
        let right = AirGroupComposeRight.make(selfRole: role, voiceState: voice)
        shownVoice = voice
        let roleLine = AirGroupRoles.explanation(role, voiceState: voice)
        if let label = roleLabel, label.text != roleLine {
            label.text = roleLine
        }
        // KHANDAQ (GRP-25, rules 1 and 2): our role and the group's connection decide the rows of the photo.
        updatePhoto()
        // KHANDAQ (redesign v2, C06 `members`): the dossier says how many there are on its row Members; the rest is the
        // members' screen's, whose bar says the counts.
        guard membersOnly else {
            membersRow?.setValue(AppDigits.number(members.count))
            return
        }
        if membersTitle.subtitle.text != header {
            membersTitle.subtitle.text = header
        }
        let left = shownLeft == true
        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 2): a group we left: the members this device saw last,
        // under the bar's Members, with no note of who gets a message.
        let heading = left ? ""
            : AirGroupDossierController.membersHeading(right, seen: counted.seenHeadingCount, ownNode: reachNow.ownNode)
        if let label = membersHeading, label.text != heading {
            label.text = heading
            label.isHidden = heading.isEmpty
        }
        // KHANDAQ (inbox #55, 29.11.2026): every member counts, the ones offline too, and the field stays once offered;
        // it is shown or hidden only when that changes.
        // KHANDAQ (GRP-31, rule 20): its threshold counts the rows the list shows.
        offersSearch = AirGroupRoster.offersSearch(memberCount: listedCurrent.count + listedOld.count, offeredBefore: offersSearch)
        if let search = search, search.isHidden == offersSearch {
            search.isHidden = !offersSearch
        }
        let note: String?
        if shown.isEmpty {
            // A group we left with nobody kept says nothing of a search it does not offer.
            note = left && query.isEmpty ? nil : String(localized: "air_group_nobody_found")
        }
        else if right == .write && !left {
            note = reachNow.noteText
        }
        else {
            note = nil
        }
        if membersNote.text != note {
            membersNote.text = note
        }
        let noteHidden = (note ?? "").isEmpty
        if membersNote.isHidden != noteHidden {
            membersNote.isHidden = noteHidden
        }
        // KHANDAQ (GRP-31, rule 18): "The other members are hidden" while the list leaves a row out.
        let leftOut = listedCurrent.count + listedOld.count < members.count
        if othersHidden.isHidden == leftOut {
            othersHidden.isHidden = !leftOut
        }
        // A group we left before this device saw any member: no heading over nothing.
        let sectionHidden = left && members.isEmpty
        if let section = membersHeading?.superview, section.isHidden != sectionHidden {
            section.isHidden = sectionHidden
        }

        if animated && onScreen && (!moves || before.isEmpty) {
            // Reduce Motion, or nothing to move from: no travel, a short cross-fade.
            UIView.transition(with: membersHolder,
                              duration: KQMotion.duration(KQMotion.state),
                              options: [.transitionCrossDissolve, .allowUserInteraction],
                              animations: { self.updateMemberRows(current: shownCurrent, old: shownOld, now: now) },
                              completion: nil)
        }
        else {
            updateMemberRows(current: shownCurrent, old: shownOld, now: now)
        }
        guard let place = place else {
            return
        }
        view.layoutIfNeeded()
        keep(place)

        guard moves && !before.isEmpty else {
            return
        }
        var moving: [AirGroupMemberRow] = []
        for row in memberRows {
            if let old = before[row.member.identity] {
                let offset = old - row.convert(row.bounds, to: view).minY
                if abs(offset) > 0.5 {
                    row.superview?.bringSubview(toFront: row)
                    row.transform = CGAffineTransform(translationX: 0, y: offset)
                    moving.append(row)
                }
            }
            else {
                row.alpha = 0
                moving.append(row)
            }
        }
        guard !moving.isEmpty else {
            return
        }
        let animator = UIViewPropertyAnimator(duration: KQMotion.layout, timingParameters: KQMotion.easeStandard)
        animator.addAnimations {
            moving.forEach {
                $0.transform = .identity
                $0.alpha = 1
            }
        }
        animator.startAnimation()
        memberAnimator = animator
    }

    /// The rows for the members shown, in their order (inbox #52): the row a member has stays and shows their new state,
    /// a member without one gets one, and the rows of the members not shown any more go. KHANDAQ (inbox #105): the
    /// current members on one plate, those not seen for a long time on another under their heading.
    private func updateMemberRows(current shownCurrent: [AirGroupMember], old shownOld: [AirGroupMember], now: TimeInterval) {
        var current: [String: AirGroupMemberRow] = [:]
        for row in memberRows where current[row.member.identity] == nil {
            current[row.member.identity] = row
        }
        var rows: [AirGroupMemberRow] = []
        for member in shownCurrent + shownOld {
            if let row = current.removeValue(forKey: member.identity),
               row.member.isSelf == member.isSelf,
               row.opens == opensActions(member) {
                row.update(member: member, status: AirGroupRoster.statusLine(for: member, now: now),
                           presence: AirGroupRoster.presenceLine(for: member, now: now),
                           photo: memberPhotos.photo(forMember: member.publicKey))
                rows.append(row)
            }
            else {
                rows.append(makeMemberRow(member, now: now))
            }
        }
        let staying = Set(rows.map { ObjectIdentifier($0) })
        for row in memberRows where !staying.contains(ObjectIdentifier(row)) {
            row.removeFromSuperview()
        }
        let currentRows = Array(rows.prefix(shownCurrent.count))
        let oldRows = Array(rows.suffix(shownOld.count))
        place(currentRows, in: memberList)
        place(oldRows, in: oldList)
        memberRows = rows
        if memberPlate.isHidden != currentRows.isEmpty {
            memberPlate.isHidden = currentRows.isEmpty
        }
        if oldPlate.isHidden != oldRows.isEmpty {
            oldPlate.isHidden = oldRows.isEmpty
            oldHeading.isHidden = oldRows.isEmpty
        }
    }

    /// `rows` in `list`, in their order; a row that stood in the other list moves. KHANDAQ (redesign v2, C06): the kit's
    /// rule between the rows of one plate (.row+.row), over every row but the first, the whole width.
    private func place(_ rows: [AirGroupMemberRow], in list: UIStackView) {
        for (index, row) in rows.enumerated() {
            if row.superview !== list {
                row.removeFromSuperview()
            }
            let arranged = list.arrangedSubviews
            if index >= arranged.count || arranged[index] !== row {
                list.insertArrangedSubview(row, at: index)
            }
            AirRowHairline.rule(row).show(at: index)
        }
    }

    /// Where you are in the list of the members (inbox #52): how far the screen is scrolled and, once the list starts
    /// above what is on the screen, the first row on the screen whose member keeps their place in the order (still
    /// shown, with the same role and presence), and where that row stands.
    private struct MemberListPlace {
        let offset: CGFloat
        let anchor: AirGroupMemberRow?
        let anchorTop: CGFloat
    }

    private func memberListPlace(keeping shown: [AirGroupMember]) -> MemberListPlace {
        let offset = scroll.contentOffset.y
        let visibleTop = offset + scroll.adjustedContentInset.top
        let visibleBottom = offset + scroll.bounds.height - scroll.adjustedContentInset.bottom
        guard let first = memberRows.first, let listTop = contentTop(of: first), listTop < visibleTop else {
            return MemberListPlace(offset: offset, anchor: nil, anchorTop: 0)
        }
        var next: [String: AirGroupMember] = [:]
        for member in shown where next[member.identity] == nil {
            next[member.identity] = member
        }
        for row in memberRows {
            guard let top = contentTop(of: row), top + row.bounds.height > visibleTop, top < visibleBottom,
                  let member = next[row.member.identity],
                  member.role == row.member.role, member.showsOnline == row.member.showsOnline else {
                continue
            }
            return MemberListPlace(offset: offset, anchor: row, anchorTop: top)
        }
        return MemberListPlace(offset: offset, anchor: nil, anchorTop: 0)
    }

    /// The screen where `place` had it after an update of the members: the anchor row where it stood, or, without one,
    /// scrolled as far as it was.
    private func keep(_ place: MemberListPlace) {
        var target = place.offset
        if let anchor = place.anchor, let top = contentTop(of: anchor) {
            let inset = scroll.adjustedContentInset
            let lowest = -inset.top
            let highest = max(lowest, scroll.contentSize.height + inset.bottom - scroll.bounds.height)
            target = min(max(place.offset + top - place.anchorTop, lowest), highest)
        }
        if abs(scroll.contentOffset.y - target) > 0.5 {
            scroll.setContentOffset(CGPoint(x: scroll.contentOffset.x, y: target), animated: false)
        }
    }

    /// The top of a view in the scroll view, by its place in the layout, whatever an animation that moves it does.
    private func contentTop(of view: UIView) -> CGFloat? {
        guard let superview = view.superview else {
            return nil
        }
        return superview.convert(CGPoint(x: view.center.x, y: view.center.y - view.bounds.height / 2), to: scroll).y
    }

    /// Whether the row of a member opens the actions on them: yours only says who you are. A member toxcore does not
    /// list now (inbox #50) has no peer id to act on; KHANDAQ (GRP-09): their key still takes Hide their messages.
    private func opensActions(_ member: AirGroupMember) -> Bool {
        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 1): every row of a group we left opens nothing.
        return !member.isSelf && (member.isListed || !member.publicKey.isEmpty) && shownLeft != true
    }

    /// A member row: yours only says who you are, any other opens the actions on a tap or a long press.
    private func makeMemberRow(_ member: AirGroupMember, now: TimeInterval) -> AirGroupMemberRow {
        let opens = opensActions(member)
        let row = AirGroupMemberRow(member: member, status: AirGroupRoster.statusLine(for: member, now: now),
                                    presence: AirGroupRoster.presenceLine(for: member, now: now), opens: opens,
                                    photo: memberPhotos.photo(forMember: member.publicKey))
        guard opens else {
            return row
        }
        row.addTarget(self, action: #selector(memberTapped(_:)), for: .touchUpInside)
        row.onLongPress = { [weak self, weak row] in
            guard let row = row else {
                return
            }
            self?.presentActions(for: row.member, from: row)
        }
        return row
    }

    @objc private func memberTapped(_ row: AirGroupMemberRow) {
        presentActions(for: row.member, from: row)
    }

    // MARK: Member actions

    private func presentActions(for member: AirGroupMember, from source: UIView) {
        memberSheet.onOpenFriend = onOpenFriend
        memberSheet.present(for: member, from: source)
    }

    private func toast(_ text: String) {
        AirToast.show(text, in: navigationController?.view ?? view)
    }

    // MARK: Actions

    /// The row's value and the note under it, as the group's muted_until stands now.
    private func updateMute() {
        guard !chat.isInvalidated else {
            return
        }
        let now = Date()
        let state = ChatNotifications.state(of: chat, now: now)
        notifyRow.setValue(ChatNotifications.valueText(state, now: now))
        let notified = state == .on || state == .soundOff
        muteNote.text = String(localized: notified ? "air_group_unmuted_note" : "air_group_muted_note")
    }

    /// KHANDAQ (task 16, stage 3, part 2): the row Wallpaper's value, as the group's own entry stands now.
    private func updateWallpaper() {
        guard !chat.isInvalidated, let key = ChatWallpaperTarget.key(of: chat) else {
            return
        }
        wallpaperRow.setValue(ChatWallpaperTarget.rowValue(chat: key))
    }

    /// KHANDAQ (task 16, stage 3, part 2): the group's screen of Wallpaper, pushed over the dossier, so Back returns to
    /// it. Nothing once the group went; the screen itself writes nothing after that.
    @objc private func wallpaperTapped() {
        guard !chat.isInvalidated, let target = ChatWallpaperTarget.of(chat) else {
            return
        }
        navigationController?.pushViewController(AirChatWallpaperController(chat: target), animated: true)
    }

    @objc private func copyKey() {
        // The founder may have closed the group a moment ago: its key is not handed out then. KHANDAQ (X-3, section 6,
        // rule 6): nor before the group synced here (a left group keeps what the profile has of it).
        guard privacy == .openById, isLeft || submanagerGroups.isGroupSynced(for: chat) else {
            privacyMayHaveChanged()
            return
        }
        AppPasteboard.current.string = chatIdHex
        toast(String(localized: "air_group_key_copied"))
    }

    /// KHANDAQ (task 46): the group's link, as Copy link copies one's own; given out only while the key is.
    @objc private func copyLinkTapped() {
        guard privacy == .openById, isLeft || submanagerGroups.isGroupSynced(for: chat), let link = groupLink else {
            privacyMayHaveChanged()
            return
        }
        AppPasteboard.current.string = link
        toast(String(localized: "air_you_link_copied"))
    }

    /// KHANDAQ (task 46): the group's link to another app, "Join «G» on Khandaq: <link>", with the preview of its name
    /// and its tile (KhandaqLinkShare).
    @objc private func shareLinkTapped(_ sender: UIView) {
        guard privacy == .openById, isLeft || submanagerGroups.isGroupSynced(for: chat), let link = groupLink else {
            privacyMayHaveChanged()
            return
        }
        let item = KhandaqLinkShare.group(link: link, name: ChatListContent.namedGroupTitle(for: chat),
                                          style: ChatListContent.tileStyle(for: chat, title: groupName),
                                          traits: traitCollection)
        present(KhandaqLinkShare.sheet(item, from: sender), animated: true, completion: nil)
    }

    @objc private func qrTapped() {
        let key = chatIdHex
        guard !key.isEmpty, privacy == .openById, isLeft || submanagerGroups.isGroupSynced(for: chat) else {
            privacyMayHaveChanged()
            return
        }
        // KHANDAQ (task 46): the group's link of today (docs/LINKS.md), which a camera, a scanner of the app and the
        // page open alike; the link of before only for a key that makes none.
        // KHANDAQ (tester #9700, 24.12.2026): titled by the row QR code that opens it, not "My QR code".
        let controller = QRViewerController(theme: theme,
                                            text: groupLink ?? "khandaq:group:\(key)",
                                            heading: String(localized: "air_group_qr_heading_format", NameDisplay.isolate(groupName)),
                                            subtitle: String(localized: "air_group_qr_subtitle"),
                                            screenTitle: String(localized: "air_dossier_qr"))
        navigationController?.pushViewController(controller, animated: true)
    }

    /// The founder's switch in a group by invitation only: on, anyone with the group key can join, and
    /// the key section shows the key with Copy and the QR code. A refusal puts the switch back.
    private func openByKeyChanged(_ on: Bool) {
        guard on, !chat.isInvalidated else {
            return
        }
        do {
            try submanagerGroups.setGroupPrivacyState(.public, for: chat)
            build()
            toast(String(localized: "air_group_settings_saved"))
        }
        catch let error as NSError {
            build()
            handleErrorWithType(.setGroupPrivacy, error: error)
        }
    }

    /// Watches who can join as the profile keeps it: objcTox writes it there when the founder changes it,
    /// here or in the group settings, and when the group's state arrives from its members (toxcore's
    /// privacy callback). Only a managed chat can be watched. KHANDAQ (02.12.2026, GRP-05): and who writes,
    /// which objcTox stores the same ways (toxcore's voice state callback), so what says it follows while the
    /// dossier is open, as the bar of the chat and the dossier on Android do.
    ///
    /// The answer waits for the next turn of the main loop: Realm may call this block inside objcTox's next
    /// write (the privacy callback stores the state, then the system line that says so), on the queue of
    /// the realm manager, and the rebuild reads through that queue (the count of system lines), which
    /// would be a dispatch_sync onto the queue the thread already holds.
    private func observePrivacy() {
        guard privacyToken == nil, !chat.isInvalidated, chat.realm != nil else {
            return
        }
        privacyToken = chat.addNotificationBlock({ [weak self] deleted, _, _ in
            guard !deleted else {
                return
            }
            DispatchQueue.main.async {
                self?.privacyMayHaveChanged()
                self?.voiceMayHaveChanged()
            }
        }, keyPaths: ["groupPrivacyState", "groupVoiceState"])
    }

    /// Rebuilds the screen once who can join is not what the key section shows. A write of the same
    /// value notifies too, so nothing is rebuilt then.
    private func privacyMayHaveChanged() {
        guard isViewLoaded, !chat.isInvalidated, let shown = shownPrivacy else {
            return
        }
        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md sections 6 and 8): and once the group synced here, or was left or joined
        // again.
        let left = isLeft
        let synced = left ? false : submanagerGroups.isGroupSynced(for: chat)
        // KHANDAQ (task 46): and once the group got a password or lost it: the line under Share link follows.
        let passwordChanged = shownPassword.map { $0 != hasPassword } ?? false
        guard shown != privacy || shownSynced != synced || shownLeft != left || passwordChanged else {
            return
        }
        build()
    }

    /// Redraws what says who writes once that is not what the dossier shows: the line of your role, the heading of the
    /// members and the note under it, in place, the list where you scrolled it. A write of the same value notifies
    /// too, so nothing is redrawn then.
    private func voiceMayHaveChanged() {
        guard isViewLoaded, !chat.isInvalidated, let shown = shownVoice, shown != voiceState else {
            return
        }
        reloadMembers(animated: false)
    }

    /// The heading of the members: who gets a message now while you write, the members while you read only.
    /// KHANDAQ (inbox #105): a public group heads its list "Members this device has seen: N" (`seen`), you and those
    /// not seen for a long time among them; an invite-only one keeps its heading. KHANDAQ (UX-1, NET-01): the members
    /// while our own node (`ownNode`) is not online, when nobody gets a message, as on every client (docs/MEMBERS.md).
    static func membersHeading(_ right: AirGroupComposeRight, seen: Int? = nil, ownNode: AirNetworkState = .direct) -> String {
        if let seen = seen {
            return String(localized: "air_group_members_seen_format", seen)
        }
        return right == .write && ownNode.isOnline ? String(localized: "air_group_who_gets_now")
            : String(localized: "air_group_members")
    }

    @objc private func inviteTapped() {
        let controller = AirGroupInviteController(chat: chat,
                                                  submanagerGroups: submanagerGroups,
                                                  submanagerObjects: submanagerObjects)
        controller.onInvited = { [weak self] tally in
            guard let self = self else {
                return
            }
            self.navigationController?.popToViewController(self, animated: true)
            if let text = tally.toastText {
                self.toast(text)
            }
        }
        navigationController?.pushViewController(controller, animated: true)
    }

    @objc private func filesTapped() {
        let attachments = ChatAttachmentsController(theme: theme, chat: chat, submanagerObjects: submanagerObjects)
        // KHANDAQ (redesign v2, MED-29): a picture a new member got as a preview says so; Show in chat goes back to the
        // conversation under the dossier, or opens it.
        let groups = submanagerGroups
        attachments.isPreviewOnly = { groups.isNewMemberHistoryPreview($0) }
        attachments.onOpenChat = onOpenChat
        // A file of a member that is not here starts coming from its item (docs/CHAT-GALLERY.md section 6, item 5).
        attachments.submanagerGroups = groups
        navigationController?.pushViewController(attachments, animated: true)
    }

    @objc private func removeSystemTapped(_ sender: UIView) {
        let sheet = UIAlertController(title: String(localized: "group_delete_system_msgs_title"),
                                      message: String(localized: "air_group_remove_system_message"),
                                      preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: String(localized: "air_group_remove_system_action"), style: .destructive) { [weak self] _ in
            guard let self = self else {
                return
            }
            _ = self.submanagerGroups.removeGroupSystemMessages(in: self.chat)
            self.build()
        })
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        anchor(sheet, at: sender)
        present(sheet, animated: true, completion: nil)
    }

    @objc private func clearTapped(_ sender: UIView) {
        let sheet = UIAlertController(title: String(localized: "air_group_clear_history_title"),
                                      message: String(localized: "air_group_clear_history_message"),
                                      preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: String(localized: "air_group_clear_history"), style: .destructive) { [weak self] _ in
            guard let self = self else {
                return
            }
            ResumePlaceStore.chatGone(self.chat.uniqueIdentifier) // KHANDAQ (inbox #123): and its place
            self.submanagerGroups.removeAllMessages(in: self.chat, removeChat: false, leaveGroup: false)
            self.navigationController?.popViewController(animated: true)
        })
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        anchor(sheet, at: sender)
        present(sheet, animated: true, completion: nil)
    }

    /// A question of the dossier comes up from below with its Cancel on a phone, and points at the row or the button it
    /// is about on an iPad (AirConfirm.place). KHANDAQ (inbox #51, 29.11.2026): with the whole screen for its source it
    /// stood squeezed in the navigation bar of iOS 27, over the title; at its row (TF 143033), a see-through popover.
    private func anchor(_ sheet: UIAlertController, at source: UIView) {
        AirConfirm.place(sheet, at: source, rect: source.bounds)
    }

    @objc private func settingsTapped() {
        let controller = GroupInfoController(chat: chat, submanagerGroups: submanagerGroups, submanagerObjects: submanagerObjects)
        navigationController?.pushViewController(controller, animated: true)
    }

    /// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 1): Leave and keep the history, Leave and delete the history,
    /// Cancel. Kept, the group stays as one we left and the conversation shows it so; deleted, it goes from this device.
    @objc private func leaveTapped(_ sender: UIView) {
        AirGroupLeave.ask(chat, groups: submanagerGroups, on: self, source: sender) { [weak self] choice in
            guard let self = self else {
                return
            }
            switch choice {
                case .keep:
                    // KHANDAQ (GRP-16 stage 3, rule 50): the list of the group's topics closes too, back to the list
                    // of chats.
                    if !ForumTopicListController.close(for: self.chat, in: self.navigationController) {
                        self.navigationController?.popViewController(animated: true)
                    }
                case .delete:
                    self.navigationController?.popToRootViewController(animated: true)
            }
        }
    }

    /// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 5): Delete of a group we left.
    @objc private func deleteTapped(_ sender: UIView) {
        AirGroupLeave.askDelete(chat, groups: submanagerGroups, on: self, source: sender) { [weak self] in
            self?.navigationController?.popToRootViewController(animated: true)
        }
    }
}

/// KHANDAQ (23.12.2026): a group's dossier, and the screen of its members, are pushed once while a change of their
/// stack runs its course (StackScreenSubject).
extension AirGroupDossierController: StackScreenSubject {
    var stackSubject: String? {
        return chat.isInvalidated ? nil : (membersOnly ? "group-members:" : "group:") + chat.uniqueIdentifier
    }
}

/// The actions on another member of a group: write privately, open the conversation or add the contact,
/// copy the ID of a member who is a contact, mute, and the roles and removal the founder and the moderators may
/// give, each confirmed, a role change taken back from its toast. KHANDAQ (0.2.58): one sheet for the member's row
/// in the dossier and for the name over the member's entry in the conversation (ChatGroupController.openAuthor).
final class AirGroupMemberSheet {
    /// Opens the conversation with a member who is a contact; without it the sheet does not offer one.
    var onOpenFriend: ((OCTFriend) -> Void)?
    /// After a role changed or a member was removed here.
    var onMembersChanged: (() -> Void)?
    /// The view the toasts stand above, inside the host's view: the field of a conversation. Without one they
    /// go over the host's navigation, where they stay over a screen the sheet opened.
    var toastAnchor: (() -> UIView?)?

    private weak var host: UIViewController?
    private let theme: Theme
    private let chat: OCTChat
    private let submanagerGroups: OCTSubmanagerGroups
    private let submanagerObjects: OCTSubmanagerObjects
    private let submanagerFriends: OCTSubmanagerFriends

    init(host: UIViewController,
         theme: Theme,
         chat: OCTChat,
         submanagerGroups: OCTSubmanagerGroups,
         submanagerObjects: OCTSubmanagerObjects,
         submanagerFriends: OCTSubmanagerFriends) {
        self.host = host
        self.theme = theme
        self.chat = chat
        self.submanagerGroups = submanagerGroups
        self.submanagerObjects = submanagerObjects
        self.submanagerFriends = submanagerFriends
    }

    /// The sheet on `member`; where it shows as a popover it points at `rect` of `source`, its bounds unless
    /// given. KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7): the items of rule 2 in their order (AirGroupMemberMenu),
    /// for a member toxcore does not list now too: what their key allows. Nothing for you, a row without a key nobody
    /// lists, or a member of a group we left: a menu with no item does not open.
    func present(for member: AirGroupMember, from source: UIView, rect: CGRect? = nil) {
        guard let host = host, !chat.isInvalidated else {
            return
        }
        let items = offered(for: member)
        guard !items.isEmpty else {
            return
        }
        let sheet = UIAlertController(title: member.name,
                                      message: AirGroupRoster.statusLine(for: member, now: Date().timeIntervalSince1970),
                                      preferredStyle: .actionSheet)
        for item in items {
            let style: UIAlertActionStyle = item == .remove || item == .ban ? .destructive : .default
            let action = UIAlertAction(title: item.title, style: style) { [weak self] _ in
                self?.run(item, on: member, from: source, rect: rect)
            }
            action.accessibilityIdentifier = "air.group.member.item." + item.rawValue
            sheet.addAction(action)
        }
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        point(sheet, at: source, rect: rect)
        host.present(sheet, animated: true, completion: nil)
    }

    /// What the menu of rule 2 knows of the member now.
    func facts(of member: AirGroupMember) -> AirGroupMemberFacts {
        var facts = AirGroupMemberFacts()
        facts.isSelf = member.isSelf
        facts.groupLeft = submanagerGroups.isGroupLeft(for: chat)
        let peer = facts.groupLeft ? nil : currentPeer(of: member)
        let key = member.publicKey
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): the menu of somebody whose presence shows
        // approximately does not tell that they are away: it has what a member toxcore lists has, and an item chosen
        // finds them again by their key (rule 4, "not in the group now").
        facts.listed = OnlineSeenRules.offeredAsOnline(online: peer != nil, approximate: member.approximate)
        facts.key = !key.isEmpty
        // KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): the contact behind a member is the one the
        // two of them exchanged IDs for; their key in the group is theirs there only and makes no contact.
        let contact = key.isEmpty ? nil : AirGroupContactOffer.contact(ofMemberKey: key, in: chat,
                                                                       submanagerGroups: submanagerGroups,
                                                                       submanagerObjects: submanagerObjects)
        facts.contact = contact != nil
        facts.id = contact != nil && submanagerGroups.contactAddress(forMemberPublicKeyHex: key, in: chat) != nil
        facts.muted = key.isEmpty ? (peer?.peerNotificationsSilent ?? false)
            : submanagerGroups.isGroupMemberMuted(withPublicKeyHex: key, in: chat)
        facts.hidden = !key.isEmpty && AirLocalStore.shared.isHidden(memberKey: key)
        // The name toxcore gives them, without the end of a key another member's same name adds (NAMES.md 5.5).
        facts.name = (member.cleanName ?? "").isEmpty ? member.name : (member.cleanName ?? member.name)
        facts.role = peer.map { submanagerGroups.peerRole(withId: UInt32(bitPattern: $0.peerId), in: chat) } ?? member.role
        facts.selfRole = submanagerGroups.selfRole(in: chat)
        // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): wherever the menu or the page is opened from.
        facts.listHides = !key.isEmpty && submanagerGroups.groupMemberListHidesMember(publicKey: key, in: chat)
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 43 and 52): the connection, the ban of their key here and the
        // founder's word, as the moderation reads them.
        facts.connected = !facts.groupLeft && submanagerGroups.isGroupConnected(for: chat)
        facts.banned = !key.isEmpty && submanagerGroups.groupModerationBanned(member: key, in: chat)
        facts.founderWord = !facts.groupLeft && submanagerGroups.groupFounderWordStands(in: chat)
        return facts
    }

    /// The items of rule 2 this sheet offers: those of the contract, but Open the conversation where the host opens
    /// none, and a change of role or Remove that toxcore would refuse (it has the last word).
    func offered(for member: AirGroupMember, excluding excluded: Set<AirGroupMemberItem> = []) -> [AirGroupMemberItem] {
        let facts = self.facts(of: member)
        return AirGroupMemberMenu.items(facts).filter { item in
            if excluded.contains(item) || (item == .open && onOpenFriend == nil) {
                return false
            }
            guard let action = item.action, let peer = currentPeer(of: member) else {
                return true
            }
            return allowed(action, onPeerId: UInt32(bitPattern: peer.peerId))
        }
    }

    /// What an item does, on the member as the group lists them when it is chosen (rule 4).
    func run(_ item: AirGroupMemberItem, on member: AirGroupMember, from source: UIView, rect: CGRect?) {
        guard !chat.isInvalidated else {
            return
        }
        let key = member.publicKey
        switch item {
            case .write:
                openPrivate(with: member)
            case .open:
                if let friend = AirGroupContactOffer.contact(ofMemberKey: key, in: chat, submanagerGroups: submanagerGroups,
                                                             submanagerObjects: submanagerObjects) {
                    onOpenFriend?(friend)
                }
            case .add:
                addContact(member)
            case .copyId:
                if let address = submanagerGroups.contactAddress(forMemberPublicKeyHex: key, in: chat) {
                    AppPasteboard.current.string = address
                    toast(String(localized: "group_member_action_copy_done"))
                }
            case .mute, .unmute:
                // KHANDAQ (X-3, section 7, rule 2): kept by their key, listed or not.
                let mute = item == .mute
                submanagerGroups.setGroupMemberMuted(mute, publicKeyHex: key, for: chat)
                toast(String(localized: mute ? "air_group_member_muted_format" : "air_group_member_unmuted_format",
                             NameDisplay.isolate(member.name)))
                onMembersChanged?()
            case .hide, .show:
                let hide = item == .hide
                AirLocalStore.shared.setHidden(hide, memberKey: key)
                toast(String(localized: hide ? "air_group_member_hidden_format" : "air_group_member_shown_format",
                             NameDisplay.isolate(member.name)))
            case .details:
                guard let host = host else {
                    return
                }
                let page = AirGroupMemberPageController(theme: theme, chat: chat, member: member,
                                                        submanagerGroups: submanagerGroups,
                                                        submanagerObjects: submanagerObjects,
                                                        submanagerFriends: submanagerFriends)
                page.onOpenFriend = onOpenFriend
                host.navigationController?.pushViewController(page, animated: true)
            case .botInfo:
                guard let host = host else {
                    return
                }
                AirAutomatedClient.present(on: host, key: key, source: source) { [weak self] text in
                    self?.toast(text)
                }
            case .makeModerator, .makeMember, .makeObserver, .remove:
                if let action = item.action {
                    confirm(action, on: member, from: source, rect: rect)
                }
            case .ban, .unban:
                confirmBan(item == .ban, on: member, from: source, rect: rect)
            case .founderMakeModerator, .founderMakeMember:
                if let role = item.founderRole {
                    askFounder(role, on: member, from: source, rect: rect)
                }
        }
    }

    /// A toast of the sheet: over the host's navigation, or above the anchor in the host's view.
    func toast(_ text: String, actionTitle: String? = nil, seconds: TimeInterval = 3, action: (() -> Void)? = nil) {
        guard let host = host else {
            return
        }
        let anchor = toastAnchor?()
        let place: UIView = anchor != nil ? host.view : (host.navigationController?.view ?? host.view)
        AirToast.show(text, actionTitle: actionTitle, seconds: seconds, in: place, above: anchor, action: action)
    }

    /// KHANDAQ (29.11.2026, P0): the member as the group lists them now, by their key: the number the sheet was opened
    /// with can be another member's by the time an action runs, as toxcore gives a freed number to the next one who
    /// joins.
    private func currentPeer(of member: AirGroupMember) -> OCTGroupPeer? {
        return AirGroupMembers.peer(key: member.publicKey, peerId: member.peerId, in: chat, submanagerGroups: submanagerGroups)
    }

    /// The member's peer number now; nil, with a toast that says so, when they are not in the group now.
    private func currentPeerId(of member: AirGroupMember) -> UInt32? {
        guard let peer = currentPeer(of: member) else {
            toast(String(localized: "air_group_author_not_here_format", NameDisplay.isolate(member.name)))
            return nil
        }
        return UInt32(bitPattern: peer.peerId)
    }

    /// Where a sheet that shows as a popover points: at the source while it is on the screen; else, as the
    /// row or the entry has gone since, at the middle of the host's view.
    private func point(_ sheet: UIAlertController, at source: UIView, rect: CGRect?) {
        guard let popover = sheet.popoverPresentationController else {
            return
        }
        if source.window == nil, let view = host?.view {
            popover.sourceView = view
            popover.sourceRect = CGRect(x: view.bounds.midX, y: view.bounds.midY, width: 0, height: 0)
            popover.permittedArrowDirections = []
        }
        else {
            popover.sourceView = source
            popover.sourceRect = rect ?? source.bounds
        }
    }

    /// The rules say what may be offered; toxcore has the last word.
    private func allowed(_ action: AirGroupMemberAction, onPeerId peerId: UInt32) -> Bool {
        if let role = action.role {
            return submanagerGroups.canSetPeerRole(role, peerId: peerId, in: chat)
        }
        return submanagerGroups.canKickPeer(withId: peerId, in: chat)
    }

    private func confirm(_ action: AirGroupMemberAction, on member: AirGroupMember, from source: UIView, rect: CGRect?) {
        guard let host = host else {
            return
        }
        let words = action.confirmation(name: member.name)
        let sheet = UIAlertController(title: words.title, message: words.message, preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: action.title, style: action == .kick ? .destructive : .default) { [weak self] _ in
            self?.perform(action, on: member)
        })
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        // A question comes up from below with its Cancel on a phone, and points at the member on an iPad (TF 143033).
        if AirConfirm.pointsAtSource() {
            point(sheet, at: source, rect: rect)
        }
        host.present(sheet, animated: true, completion: nil)
    }

    private func perform(_ action: AirGroupMemberAction, on member: AirGroupMember) {
        guard !chat.isInvalidated, let peerId = currentPeerId(of: member) else {
            return
        }
        do {
            if let role = action.role {
                let previous = member.role
                try submanagerGroups.setPeerRole(role, peerId: peerId, in: chat)
                onMembersChanged?()
                toast(action.doneText(name: member.name), actionTitle: String(localized: "air_undo"), seconds: 5) { [weak self] in
                    self?.undoRole(previous, of: member)
                }
            }
            else {
                try submanagerGroups.kickPeer(withId: peerId, in: chat)
                onMembersChanged?()
                toast(action.doneText(name: member.name))
            }
        }
        catch let error as NSError {
            handleErrorWithType(action == .kick ? .kickGroupPeer : .setGroupPeerRole, error: error)
        }
    }

    private func undoRole(_ role: OCTToxGroupRole, of member: AirGroupMember) {
        guard !chat.isInvalidated, let peerId = currentPeerId(of: member) else {
            return
        }
        do {
            try submanagerGroups.setPeerRole(role, peerId: peerId, in: chat)
            onMembersChanged?()
        }
        catch let error as NSError {
            handleErrorWithType(.setGroupPeerRole, error: error)
        }
    }

    /// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 43 and 44): Ban, asked once from below in the danger colour with
    /// what it does, or Unban, asked once with no message. By their key: a ban needs no peer number.
    private func confirmBan(_ ban: Bool, on member: AirGroupMember, from source: UIView, rect: CGRect?) {
        guard let host = host, !member.publicKey.isEmpty else {
            return
        }
        let name = NameDisplay.isolate(member.name)
        let sheet = UIAlertController(title: String(localized: ban ? "air_group_moderation_ban_question"
                                                        : "air_group_moderation_unban_question", name),
                                      message: ban ? String(localized: "air_group_moderation_ban_message") : nil,
                                      preferredStyle: .actionSheet)
        let verb = String(localized: ban ? "air_group_moderation_ban" : "air_group_moderation_unban")
        sheet.addAction(UIAlertAction(title: verb, style: ban ? .destructive : .default) { [weak self] _ in
            self?.moderate(ban, of: member)
        })
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        if AirConfirm.pointsAtSource() {
            point(sheet, at: source, rect: rect)
        }
        host.present(sheet, animated: true, completion: nil)
    }

    /// The ban or the unban made, the member of a ban removed while toxcore lists them (rule 8, step 3), then a toast
    /// says it, or why not; the screen is read again either way, so that an item no longer allowed goes (Q18).
    private func moderate(_ ban: Bool, of member: AirGroupMember) {
        let key = member.publicKey.uppercased()
        let action = OCTGroupModerationAction()
        if ban {
            action.ban(author: key)
        }
        else {
            action.unban(author: key)
        }
        let result: OCTGroupModerationActionResult = chat.isInvalidated ? .notAllowed
            : submanagerGroups.groupModerate(action, in: chat)
        if result == .done, ban, !chat.isInvalidated {
            submanagerGroups.groupModerationRemoveBanned(action, in: chat)
        }
        toast(GroupModerationSheet.banWords(result, ban: ban, name: member.name))
        onMembersChanged?()
    }

    /// KHANDAQ (GRP-33, rule 52): the founder's Make moderator or Make member, asked once as a change of role is, then
    /// of the founder's contact for the member as the group lists them by then (rule 4). Done is told by today's toast
    /// of a change of role without its Undo, which would be another ask, and the screen is read again; otherwise why
    /// not.
    private func askFounder(_ role: OCTToxGroupRole, on member: AirGroupMember, from source: UIView, rect: CGRect?) {
        guard let host = host else {
            return
        }
        let change: AirGroupMemberAction = role == .moderator ? .makeModerator : .makeUser
        let words = change.confirmation(name: member.name)
        let sheet = UIAlertController(title: words.title, message: words.message, preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: change.title, style: .default) { [weak self] _ in
            guard let self = self, !self.chat.isInvalidated, self.currentPeerId(of: member) != nil else {
                return
            }
            let groups = self.submanagerGroups
            groups.groupAskFounder(toGive: role, member: member.publicKey, in: self.chat) { [weak self] outcome in
                self?.founderAnswered(outcome, change: change, of: member)
            }
        })
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        if AirConfirm.pointsAtSource() {
            point(sheet, at: source, rect: rect)
        }
        host.present(sheet, animated: true, completion: nil)
    }

    private func founderAnswered(_ outcome: OCTGroupFounderWordOutcome, change: AirGroupMemberAction,
                                 of member: AirGroupMember) {
        switch outcome {
            case .done:
                toast(change.doneText(name: member.name))
                onMembersChanged?()
            case .notHere:
                toast(String(localized: "air_group_author_not_here_format", NameDisplay.isolate(member.name)))
            case .noAnswer:
                toast(String(localized: "air_group_moderation_founder_no_answer"))
            case .failed:
                toast(String(localized: "group_role_set_failed"))
            @unknown default:
                toast(String(localized: "group_role_set_failed"))
        }
    }

    private func openPrivate(with member: AirGroupMember) {
        guard !chat.isInvalidated else {
            return
        }
        guard let peer = currentPeer(of: member) else {
            toast(String(localized: "air_group_author_not_here_format", NameDisplay.isolate(member.name)))
            return
        }
        let controller = GroupPeerPrivateController(theme: theme,
                                                    chat: chat,
                                                    peer: peer,
                                                    submanagerGroups: submanagerGroups,
                                                    submanagerObjects: submanagerObjects)
        host?.navigationController?.pushViewController(controller, animated: true)
    }

    /// The member is asked over the group to exchange IDs; they become a contact once they accept.
    private func addContact(_ member: AirGroupMember) {
        AirGroupContactOffer.send(toMemberKey: member.publicKey, name: member.name, in: chat, submanagerGroups: submanagerGroups) { [weak self] text in
            self?.toast(text)
        }
    }
}

/// "Invite" from the group dossier: the contacts, online first, and the button on a bar above the
/// keyboard. The invitation goes over the connection with the contact: KHANDAQ (0.2.60) that of a contact
/// offline now waits on this device and goes once they are online (AirOutgoingInvites).
final class AirGroupInviteController: AirScrollController {
    /// After a round in which some went or wait: the toast says how many of each.
    var onInvited: ((AirInviteTally) -> Void)?

    private let chat: OCTChat
    private let submanagerGroups: OCTSubmanagerGroups
    private let submanagerObjects: OCTSubmanagerObjects
    private let store: AirLocalStore
    private let listView = AirInviteListView()
    /// KHANDAQ (PRS-01): who of the contacts is online, while the screen shows.
    private let presence: AirContactsOnline
    private let bar = UIView()
    private let inviteButton = AirButton(style: .ink, title: String(localized: "air_group_invite"))
    private let whyLabel = AirKit.note("")
    /// What the list was last loaded with; nil until it is first loaded.
    private var candidates: [AirInviteCandidate]?
    private var observers: [NSObjectProtocol] = []

    init(chat: OCTChat,
         submanagerGroups: OCTSubmanagerGroups,
         submanagerObjects: OCTSubmanagerObjects,
         store: AirLocalStore = AirLocalStore.shared) {
        self.chat = chat
        self.submanagerGroups = submanagerGroups
        self.submanagerObjects = submanagerObjects
        self.store = store
        presence = AirContactsOnline(submanagerObjects: submanagerObjects)
        super.init(nibName: nil, bundle: nil)
        hidesBottomBarWhenPushed = true
        title = String(localized: "air_group_invite_title")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        observers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    override func viewDidLoad() {
        adjustsForKeyboard = false
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.group.invite"
        reloadCandidates()
        listView.onChange = { [weak self] in
            self?.updateButton()
        }
        presence.onChange = { [weak self] _ in
            guard let self = self else {
                return
            }
            self.listView.show(online: self.presence.keys, approximate: self.presence.approximate)
        }
        // KHANDAQ (29.11.2026, inbox #70, DESIGN-group-invite-members.md §3): an open list shows at once a contact who
        // said which member they are, and a member who joined or is not listed any more.
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: .airGroupInviteMembersDidChange, object: nil, queue: .main) { [weak self] note in
            guard let self = self, !self.chat.isInvalidated,
                  (note.userInfo?["groupKey"] as? String)?.caseInsensitiveCompare(self.chat.groupChatIdHex ?? "") == .orderedSame else {
                return
            }
            self.reloadCandidates()
        })
        observers.append(center.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: .main) { [weak self] note in
            guard let self = self, !self.chat.isInvalidated,
                  note.userInfo?[kOCTGroupPeersUpdatedChatUniqueIdentifierKey] as? String == self.chat.uniqueIdentifier else {
                return
            }
            self.reloadCandidates()
        })
        addSection(nil, views: [listView], note: String(localized: "air_invite_online_note"))

        bar.backgroundColor = KQColor.surface
        let rule = UIView()
        rule.backgroundColor = KQColor.line
        bar.addSubview(rule)
        inviteButton.accessibilityIdentifier = "air.group.invite.send"
        inviteButton.addTarget(self, action: #selector(inviteTapped), for: .touchUpInside)
        let barColumn = AirKit.column([inviteButton, whyLabel], spacing: KQSpace.x6)
        bar.addSubview(barColumn)
        view.addSubview(bar)
        rule.snp.makeConstraints {
            $0.leading.trailing.top.equalToSuperview()
            $0.height.equalTo(KQStroke.hairline)
        }
        barColumn.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x8)
            $0.bottom.equalToSuperview().offset(-KQSpace.x8)
            $0.leading.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
        }
        inviteButton.snp.makeConstraints {
            $0.height.equalTo(KQSize.targetIos).priority(.medium)
        }
        bar.snp.makeConstraints {
            $0.leading.trailing.equalToSuperview()
            $0.bottom.equalTo(view.keyboardLayoutGuide.snp.top)
        }
        scroll.snp.remakeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            $0.bottom.equalTo(bar.snp.top)
        }
        updateButton()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        presence.start()
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        presence.stop()
    }

    /// The contacts with who of them is in the group now; a contact chosen who is in it now is chosen no more.
    private func reloadCandidates() {
        let loaded = AirInviteCandidates.load(for: chat, submanagerGroups: submanagerGroups, submanagerObjects: submanagerObjects,
                                              store: store)
        guard loaded != candidates else {
            return
        }
        candidates = loaded
        listView.configure(candidates: loaded)
        updateButton()
    }

    private func updateButton() {
        let count = listView.selected.count
        inviteButton.isEnabled = count > 0
        inviteButton.setTitle(count > 0 ? String(localized: "air_invite_send_format", count) : String(localized: "air_group_invite"))
        whyLabel.text = count > 0 ? nil : String(localized: "air_invite_choose_first")
        whyLabel.isHidden = count > 0
    }

    @objc private func inviteTapped() {
        guard chat.groupNumber >= 0 else {
            return
        }
        let tally = AirOutgoingInvites.invite(listView.chosen, to: chat, submanagerGroups: submanagerGroups, store: store)
        if let error = tally.firstRefusal {
            // One alert for the lot: the ones that went out or wait are still reported by the toast.
            handleErrorWithType(.inviteFriendToGroup, error: error)
        }
        if tally.sent + tally.later > 0 {
            onInvited?(tally)
        }
    }
}

/// The contacts as invitation candidates: whether each is online now and whether they are already a
/// member of the group. KHANDAQ (29.11.2026, inbox #70, DESIGN-group-invite-members.md §3): a contact's own key is
/// never the key of a member (toxcore makes a key pair for every group), so comparing the two marked nobody. A contact
/// is a member when the key they said is theirs in the group (packet 162) is the key of a member listed there now, or
/// when the group exchange links a member listed there now to them. A member not listed any more can be invited again.
/// KHANDAQ (PRS-01): while our own node (`ownNode`) is not online no contact is.
enum AirInviteCandidates {
    /// The contacts for the group of `chat`, whose members are those the dossier lists: online or offline, with the
    /// ones this device keeps by key (inbox #50).
    static func load(for chat: OCTChat,
                     submanagerGroups: OCTSubmanagerGroups,
                     submanagerObjects: OCTSubmanagerObjects,
                     store: AirLocalStore = AirLocalStore.shared,
                     ownNode: AirNetworkState = AirSelfNetwork.state) -> [AirInviteCandidate] {
        guard !chat.isInvalidated else {
            return load(from: submanagerObjects, memberKeys: [], ownNode: ownNode)
        }
        let members = AirGroupMembers.load(chat: chat, submanagerGroups: submanagerGroups).filter { !$0.isSelf }
        let memberKeys = Set(members.map { $0.publicKey.uppercased() }.filter { !$0.isEmpty })
        var linked = Set<String>()
        for key in memberKeys {
            if let contact = submanagerGroups.contactPublicKey(forMemberPublicKeyHex: key, in: chat) {
                linked.insert(contact.uppercased())
            }
        }
        return load(from: submanagerObjects,
                    memberKeys: memberKeys,
                    keptMemberKeys: store.inviteMemberKeys(groupKey: chat.groupChatIdHex ?? ""),
                    linkedContactKeys: linked,
                    ownNode: ownNode)
    }

    /// - memberKeys: the keys of the members listed in the group now; none for a group not made yet.
    /// - keptMemberKeys: by the key of a contact, the key they said is theirs in the group.
    /// - linkedContactKeys: the keys of the contacts the group exchange links to a member listed now.
    static func load(from submanagerObjects: OCTSubmanagerObjects,
                     memberKeys: Set<String>,
                     keptMemberKeys: [String: String] = [:],
                     linkedContactKeys: Set<String> = [],
                     ownNode: AirNetworkState = AirSelfNetwork.state) -> [AirInviteCandidate] {
        let friends = submanagerObjects.friends()
        let members = Set(memberKeys.map { $0.uppercased() })
        let kept = Dictionary(keptMemberKeys.map { ($0.key.uppercased(), $0.value.uppercased()) }, uniquingKeysWith: { _, last in last })
        let linked = Set(linkedContactKeys.map { $0.uppercased() })
        var list: [AirInviteCandidate] = []
        for index in 0..<friends.count {
            let friend = friends[index]
            guard !friend.isInvalidated else {
                continue
            }
            let key = friend.publicKey.uppercased()
            let saidMember = kept[key].map { members.contains($0) } ?? false
            // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): somebody whose presence shows approximately is not
            // online for the list, and their row says nothing of what the invitation waits for.
            let approximate = OnlineSeenNow.words(of: friend, ownNode: ownNode)
            // KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): nothing of them heard since a return.
            let checking = ReturnCheck.shared.friendChecking(friend.friendNumber)
            list.append(AirInviteCandidate(friendNumber: friend.friendNumber,
                                           publicKey: friend.publicKey,
                                           name: name(of: friend),
                                           isOnline: approximate == nil
                                               && AirReach.isOnline(connection: friend.connectionStatus,
                                                                    ownNode: ownNode,
                                                                    checkingAfterReturn: checking),
                                           isMember: saidMember || linked.contains(key),
                                           approximate: approximate))
        }
        return list
    }

    /// A contact as the list names them: their alias or name, cleaned, else "Contact #A1B2C3" (docs/NAMES.md §5).
    static func name(of friend: OCTFriend) -> String {
        return friend.displayName
    }
}

/// The members of a group as the group screens show them, read from the submanager: the peers it lists,
/// with their roles and presence, and your own row whether or not toxcore lists you among them.
enum AirGroupMembers {
    /// The members of the group, the current ones first, then those not seen for a long time (counts), and the test
    /// clients after them (GRP-11): to find an author, a mention or a member's page by. The list and the numbers leave the
    /// test clients out (`counts`).
    static func load(chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) -> [AirGroupMember] {
        return counts(chat: chat, submanagerGroups: submanagerGroups).everyone
    }

    /// KHANDAQ (inbox #105, docs/MEMBERS.md): the members by the rule of every client: you, the members toxcore lists
    /// and those this device saw within 30 days, then the others it knows; and the numbers the header, the hint and the
    /// note say. objcTox keeps out of both what toxcore lists of a member who is leaving, one we removed and a key we had
    /// in the group before, and its count of the peers leaves them out too; a member who left is not kept. KHANDAQ (UX-1,
    /// NET-01): while our own node (`ownNode`) is not online nobody is online in the group and the header says its state.
    static func counts(chat: OCTChat,
                       submanagerGroups: OCTSubmanagerGroups,
                       now: TimeInterval = Date().timeIntervalSince1970,
                       ownNode: AirNetworkState = AirSelfNetwork.state) -> AirGroupMemberCounts {
        let connected = !chat.isInvalidated && submanagerGroups.isGroupConnected(for: chat)
        var privacyError: NSError?
        let privacy = chat.isInvalidated ? .public : submanagerGroups.groupPrivacyState(for: chat, error: &privacyError)
        // Privacy not known yet is public: better no number than a wrong one. KHANDAQ (X-3, docs/GROUP-SETTINGS.md section
        // 6, rule 6): so is a group that has not synced here.
        let isPublic = privacyError != nil || privacy != .private
            || (!chat.isInvalidated && chat.groupNumber >= 0 && !submanagerGroups.isGroupSynced(for: chat))
        // KHANDAQ (X-3, section 8, rule 2): toxcore lists nobody of a group we left, nor us: the members it saw last.
        let left = !chat.isInvalidated && submanagerGroups.isGroupLeft(for: chat)
        let listed = chat.isInvalidated || left ? [] : listedMembers(chat: chat, submanagerGroups: submanagerGroups)
        let known = chat.isInvalidated ? [] : knownMembers(chat: chat, submanagerGroups: submanagerGroups)
        // KHANDAQ (names, docs/NAMES.md §5.5): the same names apart among everyone the list shows: a key toxcore lists
        // is shown by its listed row, and the name kept of it is not one more name.
        let listedKeys = Set(listed.map { $0.publicKey }.filter { !$0.isEmpty })
        let unlisted = known.filter { !listedKeys.contains($0.publicKey) }
        let apart = sameNamesApart(listed + unlisted)
        let shownListed = apart.prefix(listed.count)
        // The kept rows of the listed keys give their date only.
        let dated = known.filter { listedKeys.contains($0.publicKey) } + apart.suffix(unlisted.count)
        // KHANDAQ (GRP-11, docs/MEMBERS.md v2): a member the group exchange links to a contact is never a test client.
        var contacts = Set<String>()
        if !chat.isInvalidated {
            for key in Set((listed + known).map { $0.publicKey.uppercased() }.filter { !$0.isEmpty })
                where submanagerGroups.contactPublicKey(forMemberPublicKeyHex: key, in: chat) != nil {
                contacts.insert(key)
            }
        }
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 2): whose presence shows approximately, by what objcTox
        // read of the group in one go; your own row never.
        let seen = chat.isInvalidated ? [:] : submanagerGroups.onlineSeenOfMembers(in: chat)
        let shown: (AirGroupMember) -> AirGroupMember = { member in
            member.shown(approximately: OnlineSeenNow.member(seen[member.publicKey.uppercased()]))
        }
        return AirGroupMemberCounts.make(isPublic: isPublic,
                                         connected: connected,
                                         now: now,
                                         you: shownListed.first { $0.isSelf },
                                         live: shownListed.filter { !$0.isSelf }.map(shown),
                                         known: dated.map(shown),
                                         peerCount: chat.isInvalidated ? 1 : Int(submanagerGroups.peerCount(for: chat)),
                                         ownNode: ownNode,
                                         contacts: contacts)
    }

    /// KHANDAQ (GRP-11, docs/MEMBERS.md v2, "Automated test clients", rule 1): the members online now besides you, as
    /// the header counts them, for the row of the group in the chat list and its place there: toxcore's count less the
    /// test clients it lists online. The row said "3 online" under a header of "2 online" in a public group with tt2 4711
    /// in it (the walk of GRP-11 on iOS, 16.12.2026). Only a peer listed with the name of an automated client is read
    /// further, so the list costs no more for a group without one.
    static func onlineNow(chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) -> Int {
        guard !chat.isInvalidated, submanagerGroups.isGroupConnected(for: chat) else {
            return 0
        }
        let online = max(0, Int(submanagerGroups.onlineGroupPeerCount(for: chat)))
        guard online > 0, let peers = submanagerGroups.peers(for: chat) else {
            return online
        }
        let selfId = submanagerGroups.groupSelfPeerId(for: chat)
        var testClients = Set<String>()
        for index in 0..<peers.count {
            guard let peer = peers.object(at: index) as? OCTGroupPeer, !peer.isInvalidated,
                  AirAutomatedClient.isName(NameDisplay.memberCleanName(peer.peerName)) else {
                continue
            }
            let id = UInt32(bitPattern: peer.peerId)
            let key = (peer.peerPublicKeyHex ?? "").uppercased()
            guard !key.isEmpty, !isSelfPeer(id, selfPeerId: selfId, groupNumber: chat.groupNumber),
                  submanagerGroups.isGroupPeerOnline(withId: id, in: chat),
                  submanagerGroups.contactPublicKey(forMemberPublicKeyHex: key, in: chat) == nil else {
                continue
            }
            testClients.insert(key)
        }
        return max(0, online - testClients.count)
    }

    /// You and the members toxcore lists now, one row per key; you when toxcore does not list you yet too.
    private static func listedMembers(chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) -> [AirGroupMember] {
        let selfId = submanagerGroups.groupSelfPeerId(for: chat)
        let selfRole = submanagerGroups.selfRole(in: chat)
        let connected = submanagerGroups.isGroupConnected(for: chat)
        var list: [AirGroupMember] = []
        // KHANDAQ (names, docs/NAMES.md §5.5): a member is one row per key, never one per name; a key toxcore lists
        // twice (an old peer number not dropped yet) keeps the row of the peer that is online.
        var rowOfKey: [String: Int] = [:]
        var sawSelf = false
        if let peers = submanagerGroups.peers(for: chat) {
            for index in 0..<peers.count {
                guard let peer = peers.object(at: index) as? OCTGroupPeer, !peer.isInvalidated else {
                    continue
                }
                let id = UInt32(bitPattern: peer.peerId)
                let isSelf = isSelfPeer(id, selfPeerId: selfId, groupNumber: chat.groupNumber)
                sawSelf = sawSelf || isSelf
                let key = (peer.peerPublicKeyHex ?? "").uppercased()
                // Your own name through the same display path as everyone's (§7), cleaned.
                let clean = NameDisplay.memberCleanName(peer.peerName)
                let member = AirGroupMember(peerId: id,
                                            name: clean.isEmpty ? (isSelf ? String(localized: "air_you") : peer.displayName) : clean,
                                            publicKey: key,
                                            role: isSelf ? selfRole : submanagerGroups.peerRole(withId: id, in: chat),
                                            isOnline: isSelf ? connected : submanagerGroups.isGroupPeerOnline(withId: id, in: chat),
                                            lastSeen: submanagerGroups.groupPeerLastSeenDateInterval(forPeerId: id, in: chat),
                                            isSelf: isSelf,
                                            cleanName: clean)
                if !key.isEmpty, let row = rowOfKey[key] {
                    if member.isSelf || (member.isOnline && !list[row].isOnline && !list[row].isSelf) {
                        list[row] = member
                    }
                    continue
                }
                if !key.isEmpty {
                    rowOfKey[key] = list.count
                }
                list.append(member)
            }
        }
        if !sawSelf {
            let own = (try? submanagerGroups.groupSelfPeerName(for: chat)) ?? ""
            list.append(AirGroupMember(peerId: selfId,
                                       name: NameDisplay.own(own),
                                       publicKey: "",
                                       role: selfRole,
                                       isOnline: connected,
                                       lastSeen: 0,
                                       isSelf: true,
                                       cleanName: NameDisplay.clean(own)))
        }
        return list
    }

    /// KHANDAQ (names, docs/NAMES.md §5.5): members two or more of whom have the same cleaned name, or names that look
    /// alike, each with the suffix of their key after it, "Isa #A1B2C3": a name is anyone's to take.
    /// Their handles still come from the name alone (cleanName).
    static func sameNamesApart(_ members: [AirGroupMember]) -> [AirGroupMember] {
        var names: [String: String] = [:]
        for member in members {
            if let clean = member.cleanName, !clean.isEmpty {
                names[member.identity] = clean
            }
        }
        let apart = NameDisplay.disambiguated(names)
        return members.map { member in
            guard let shown = apart[member.identity], shown != member.name, let clean = member.cleanName, !clean.isEmpty else {
                return member
            }
            return AirGroupMember(peerId: member.peerId, name: shown, publicKey: member.publicKey, role: member.role,
                                  isOnline: member.isOnline, lastSeen: member.lastSeen, isSelf: member.isSelf,
                                  cleanName: clean)
        }
    }

    /// KHANDAQ (inbox #50, 29.11.2026): the members this device knew in the group, by key, with when it last saw each
    /// online, offline. After a start toxcore lists only the members that have reconnected, and a group of 19 read 7 and
    /// grew back slowly; now it has its 19 at once, and the ones online grow as they reconnect. A member that left is
    /// not kept. KHANDAQ (inbox #105): the ones toxcore lists as well, whose date is kept here; the rule takes each key
    /// once, the listed row first (AirGroupMemberCounts).
    private static func knownMembers(chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) -> [AirGroupMember] {
        guard let known = submanagerGroups.knownMembers(for: chat), known.count > 0 else {
            return []
        }
        var keys = Set<String>()
        var members: [AirGroupMember] = []
        for index in 0..<known.count {
            guard let member = known.object(at: index) as? OCTGroupMember, !member.isInvalidated else {
                continue
            }
            let key = member.publicKeyHex.uppercased()
            guard !key.isEmpty, keys.insert(key).inserted else {
                continue
            }
            members.append(AirGroupMember(peerId: AirGroupMember.unlistedPeerId,
                                          name: member.displayName,
                                          publicKey: key,
                                          role: OCTToxGroupRole(rawValue: Int(member.role)) ?? .user,
                                          isOnline: false,
                                          lastSeen: member.lastSeenDateInterval,
                                          isSelf: false,
                                          cleanName: NameDisplay.memberCleanName(member.name)))
        }
        return members
    }

    /// Whether a peer of the group is you. toxcore numbers you first in every group, so your peer id is
    /// 0 there (900 in the demo world); the submanager answers 0 as well when it cannot tell, for a chat
    /// without a group number, and then nobody is taken for you.
    static func isSelfPeer(_ peerId: UInt32, selfPeerId: UInt32, groupNumber: Int32) -> Bool {
        return groupNumber >= 0 && peerId == selfPeerId
    }

    /// KHANDAQ (29.11.2026, P0): the row of another member as the group lists them now. toxcore gives a freed peer
    /// number to the next member who joins and objcTox rewrites the row of that number with them, so a member is found
    /// by their key in the group; by the number only when their key is not known, as on an older row. Nil when they
    /// are not in the group now, and for you.
    static func peer(key: String, peerId: UInt32, in chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) -> OCTGroupPeer? {
        guard !chat.isInvalidated, let peers = submanagerGroups.peers(for: chat) else {
            return nil
        }
        let wanted = key.lowercased()
        let selfPeerId = submanagerGroups.groupSelfPeerId(for: chat)
        for index in 0..<peers.count {
            guard let peer = peers.object(at: index) as? OCTGroupPeer, !peer.isInvalidated else {
                continue
            }
            let id = UInt32(bitPattern: peer.peerId)
            guard !isSelfPeer(id, selfPeerId: selfPeerId, groupNumber: chat.groupNumber) else {
                continue
            }
            let same = wanted.isEmpty ? id == peerId : (peer.peerPublicKeyHex ?? "").lowercased() == wanted
            if same {
                return peer
            }
        }
        return nil
    }

    /// Your own key in this group, for telling the messages that name you; nil while toxcore has not
    /// listed you among the peers.
    static func selfKey(in members: [AirGroupMember]) -> String? {
        let key = members.first(where: { $0.isSelf })?.publicKey ?? ""
        return key.isEmpty ? nil : key
    }
}
