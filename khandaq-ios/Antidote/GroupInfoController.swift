// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// "Group settings", opened from the group dossier (E14), as the screens of Settings are drawn: your
/// name in this group and the group's name (Khandaq Community: its topic, AirGroupTopicWords), then who
/// can join (with the password and the member limit) and who can write (with who changes the name).
/// The founder changes the last two; everyone else sees what they are and who changes them. The dossier
/// keeps the members, the key, notifications, the history and "Leave the group". The calls to objcTox
/// are the ones the old screen made.
final class GroupInfoController: AirScrollController {
    let chat: OCTChat

    private weak var submanagerGroups: OCTSubmanagerGroups!
    /// KHANDAQ (GRP-10): the contacts, for the name in the line of 9.4.
    private weak var submanagerObjects: OCTSubmanagerObjects?

    private var selfName = ""
    private var topic = ""
    private var canEditTopic = false
    private var isFounder = false
    private var privacy: AirGroupPrivacy = .inviteOnly
    private var voice: OCTToxGroupVoiceState = .all
    private var topicLocked = false
    private var hasPassword = false
    /// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 3, rule 2): 0 while toxcore does not know the limit.
    private var peerLimit: Int32 = 0
    private var peers = 0
    private var connected = false
    /// KHANDAQ (X-3, section 6, rule 6): toxcore holds its own defaults, not the group's, before the group synced here.
    private var synced = true

    /// KHANDAQ (redesign v2, C06): the founder's choices as the kit's option rows (AirOptionRow), each with what the
    /// value shown means under it; nil where the founder does not choose.
    private var joinRow: AirOptionRow?
    private var writeRow: AirOptionRow?
    private let joinNote = AirKit.note("")
    private let writeNote = AirKit.note("")
    private let joinFailure = AirKit.note("")
    private let writeFailure = AirKit.note("")
    /// KHANDAQ (inbox #137): History for new members, the founder's alone (AirNewMemberHistory).
    private var canChooseHistory = false
    private var historyVisible = false
    private var historyRow: AirOptionRow?
    private let historyNote = AirKit.note("")
    private let historyFailure = AirKit.note("")
    /// KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rules 1 to 3 and 25): whether we may hide or show the member list now,
    /// whether the state held says it is hidden, and why it did not change.
    private var hiddenListCheck: OCTGroupHiddenListResult = .notAllowed
    private var listHidden = false
    private let hiddenListFailure = AirKit.note("")
    /// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 44 and 45): how many keys the row Banned shows; 0: no row.
    private var bans = 0
    private var peersObserver: NSObjectProtocol?
    private var privacyToken: RLMNotificationToken?
    /// KHANDAQ (task 31, docs/AUTO-DELETE.md 2.2 and 9.1): our own timer here, for every member who may write.
    private let autoDelete: OCTAutoDeleteBook?
    private var offersAutoDelete = false
    let autoDeleteRow = AirSettingRow(title: String(localized: "air_autodelete_title_own"))

    init(chat: OCTChat, submanagerGroups: OCTSubmanagerGroups, submanagerObjects: OCTSubmanagerObjects? = nil,
         autoDelete: OCTAutoDeleteBook? = AutoDeleteSweeper.shared.book) {
        self.chat = chat
        self.submanagerGroups = submanagerGroups
        self.submanagerObjects = submanagerObjects
        self.autoDelete = autoDelete
        super.init(nibName: nil, bundle: nil)
        hidesBottomBarWhenPushed = true
        title = String(localized: "air_group_settings")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        privacyToken?.invalidate()
        if let observer = peersObserver {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.group.settings"
        for failure in [joinFailure, writeFailure, historyFailure, hiddenListFailure] {
            failure.textColor = KQColor.danger
            failure.isHidden = true
        }
        observePrivacy()
        observeHiddenList()
    }

    /// KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 25): the switch follows the state another founder or moderator
    /// sends, our role and the group's connection while the screen is open; it is built again only when one of them
    /// changed what it shows. The answer waits for the next turn of the main loop, as privacyMayHaveChanged's: reload()
    /// writes, and whoever posted may be inside a write. KHANDAQ (GRP-33, rule 44): the row Banned follows a change of
    /// the moderation the same way, which objcTox tells by the same word.
    private func observeHiddenList() {
        let chatId = chat.uniqueIdentifier
        peersObserver = NotificationCenter.default.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: .main) { [weak self] note in
            if let id = note.userInfo?[kOCTGroupPeersUpdatedChatUniqueIdentifierKey] as? String, id != chatId {
                return
            }
            DispatchQueue.main.async {
                self?.hiddenListMayHaveChanged()
            }
        }
    }

    private func hiddenListMayHaveChanged() {
        guard isViewLoaded, !chat.isInvalidated, let groups = submanagerGroups else {
            return
        }
        guard groups.groupMemberListEditCheck(in: chat) != hiddenListCheck
                || groups.groupMemberListHidden(in: chat) != listHidden || bansShown(groups) != bans else {
            return
        }
        reload()
        build()
    }

    /// Rules 44 and 45: the number of keys banned here, for a founder or a moderator; 0 for anyone else.
    private func bansShown(_ groups: OCTSubmanagerGroups) -> Int {
        return OCTGroupModeration.banListRow(ourRole: groups.selfRole(in: chat).rawValue,
                                             banned: groups.groupModerationBans(in: chat).count)
    }

    /// Who can join changes in the profile when the founder changes it (here or in the dossier) and when
    /// the group's state arrives from its members (toxcore's privacy callback): the screen follows it
    /// while it is open. A write of the same value notifies too, so nothing is rebuilt then.
    ///
    /// The answer waits for the next turn of the main loop. Realm calls this block inside the writes that
    /// reload() itself makes (a write first delivers what is pending for this thread), on the queue of the
    /// realm manager, and reload() writing again from there stopped the app: a dispatch_sync onto the queue
    /// the thread already holds. That was every opening of the settings of a group open by its key, Khandaq
    /// Community among them, as `privacy` still holds its default (invitation only) when that first
    /// notification comes.
    private func observePrivacy() {
        guard !chat.isInvalidated, chat.realm != nil else {
            return
        }
        privacyToken = chat.addNotificationBlock({ [weak self] deleted, _, _ in
            guard !deleted else {
                return
            }
            DispatchQueue.main.async {
                self?.privacyMayHaveChanged()
            }
        }, keyPaths: ["groupPrivacyState"])
    }

    private func privacyMayHaveChanged() {
        guard isViewLoaded, !chat.isInvalidated, let groups = submanagerGroups else {
            return
        }
        var error: NSError?
        guard AirGroupPrivacy(state: groups.groupPrivacyState(for: chat, error: &error)) != privacy else {
            return
        }
        reload()
        build()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        guard !chat.isInvalidated else {
            navigationController?.popToRootViewController(animated: false)
            return
        }
        reload()
        build()
    }

    // MARK: State

    private var isLive: Bool {
        return chat.groupNumber >= 0
    }

    /// What toxcore holds now, with what the profile stored as the fallback while it does not answer.
    private func reload() {
        submanagerGroups.refreshGroupMetadata(for: chat)
        let role = submanagerGroups.selfRole(in: chat)
        isFounder = role == .founder
        canEditTopic = isLive && submanagerGroups.canEditGroupTopic(in: chat)
        topic = (try? submanagerGroups.groupTopic(for: chat)) ?? chat.groupTopic ?? ""
        selfName = isLive ? ((try? submanagerGroups.groupSelfPeerName(for: chat)) ?? "") : ""
        hasPassword = !(((try? submanagerGroups.groupPassword(for: chat)) ?? chat.groupPassword) ?? "").isEmpty
        var error: NSError?
        privacy = AirGroupPrivacy(state: submanagerGroups.groupPrivacyState(for: chat, error: &error))
        voice = submanagerGroups.groupVoiceState(for: chat, error: &error)
        topicLocked = submanagerGroups.groupTopicLock(for: chat, error: &error) == .enabled
        // KHANDAQ (X-3, section 3, rule 2, and section 6, rule 6): no number for a limit toxcore does not know, nor
        // before the group synced here (it showed toxcore's default of 100 then).
        synced = submanagerGroups.isGroupSynced(for: chat)
        peerLimit = submanagerGroups.knownGroupPeerLimit(for: chat)
        peers = Int(submanagerGroups.peerCount(for: chat))
        connected = submanagerGroups.isGroupConnected(for: chat)
        canChooseHistory = submanagerGroups.canChooseNewMemberHistory(in: chat)
        historyVisible = submanagerGroups.isNewMemberHistoryVisible(in: chat)
        hiddenListCheck = submanagerGroups.groupMemberListEditCheck(in: chat)
        listHidden = submanagerGroups.groupMemberListHidden(in: chat)
        bans = bansShown(submanagerGroups)
        // KHANDAQ (task 31, section 2.2): every member who may write (an observer cannot), never Khandaq Community, not a
        // group we left.
        offersAutoDelete = autoDelete?.groupKey(of: chat) != nil
            && OCTAutoDelete.offersTimer(person: false, saved: false, community: false, contact: false, blocked: false,
                                         member: isLive, role: role == .observer ? "observer" : "member")
    }

    // MARK: Building

    private func build() {
        column.arrangedSubviews.forEach { $0.removeFromSuperview() }
        joinFailure.isHidden = true
        writeFailure.isHidden = true
        historyFailure.isHidden = true
        hiddenListFailure.isHidden = true

        // Your name here, then the group's.
        let nameRow = AirSettingRow(title: String(localized: "air_group_settings_self_name"),
                                    value: selfName.isEmpty ? nil : selfName,
                                    opens: isLive)
        nameRow.accessibilityIdentifier = "air.group.settings.name"
        nameRow.isEnabled = isLive
        if !isLive {
            nameRow.accessibilityTraits = UIAccessibilityTraitStaticText
        }
        nameRow.addTarget(self, action: #selector(nameTapped), for: .touchUpInside)
        addSection(nil, rows: [nameRow], note: String(localized: "air_group_settings_self_name_note"))

        // KHANDAQ (inbox #13, 27.11): the topic is the group's name here, and the row shows the title the
        // group goes by; Khandaq Community keeps its topic.
        let words = AirGroupTopicWords(chat: chat)
        let topicRow = AirSettingRow(title: words.title,
                                     value: words.value(topic: topic, chat: chat),
                                     opens: canEditTopic)
        topicRow.accessibilityIdentifier = "air.group.settings.topic"
        topicRow.isEnabled = canEditTopic
        if !canEditTopic {
            topicRow.accessibilityTraits = UIAccessibilityTraitStaticText
        }
        topicRow.addTarget(self, action: #selector(topicTapped), for: .touchUpInside)
        addSection(nil, rows: [topicRow], note: words.note(canEdit: canEditTopic, locked: topicLocked))

        // Who can join, as the kit's option row with no heading over it (redesign v2, C06); under it what the value
        // shown means. KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6, rule 6): before the group synced here toxcore
        // holds its own default (public), which is no privacy of the group: Connecting, without a note.
        joinRow = nil
        writeRow = nil
        historyRow = nil
        let joinQuestion = String(localized: "air_group_settings_join")
        if !synced {
            let row = AirOptionRow(title: joinQuestion, value: String(localized: "air_network_title_connecting"), opens: false)
            row.accessibilityIdentifier = "air.group.settings.join"
            addSection(nil, rows: [row])
        }
        else if isFounder {
            let row = AirOptionRow(title: joinQuestion, opens: true)
            row.accessibilityIdentifier = "air.group.settings.join"
            row.setChoices(GroupInfoController.privacyOptions.map { option in
                AirOptionRow.Choice(title: option.title,
                                    identifier: option == .inviteOnly ? "air.group.settings.inviteOnly" : "air.group.settings.open")
            }, chosen: nil)
            row.onPick = { [weak self] index in
                self?.choosePrivacy(GroupInfoController.privacyOptions[index])
            }
            joinRow = row
            joinNote.accessibilityIdentifier = "air.group.settings.join.note"
            let join = addSection(nil, rows: [row])
            join.addArrangedSubview(joinNote)
            join.addArrangedSubview(joinFailure)
            updateChoices()
        }
        else {
            let row = AirOptionRow(title: joinQuestion, value: privacy.title, opens: false)
            row.accessibilityIdentifier = "air.group.settings.join"
            addSection(nil, rows: [row], note: privacy.consequence)
        }
        buildPasswordAndLimit()

        // Who can write, as Who can join.
        let writeQuestion = String(localized: "air_group_settings_write")
        if isFounder {
            let row = AirOptionRow(title: writeQuestion, opens: true)
            row.accessibilityIdentifier = "air.group.settings.voice"
            row.setChoices(GroupInfoController.voiceStates.map { state in
                AirOptionRow.Choice(title: AirGroupSettingsText.voiceTitle(state),
                                    identifier: "air.group.settings.voice.\(state.rawValue)")
            }, chosen: nil)
            row.onPick = { [weak self] index in
                self?.chooseVoice(GroupInfoController.voiceStates[index])
            }
            writeRow = row
            writeNote.accessibilityIdentifier = "air.group.settings.voice.note"
            let write = addSection(nil, rows: [row])
            write.addArrangedSubview(writeNote)
            write.addArrangedSubview(writeFailure)
            updateChoices()

            let lock = AirSettingRow.toggle(title: words.lockTitle,
                                            isOn: topicLocked,
                                            identifier: "air.group.settings.topicLock") { [weak self] on in
                self?.topicLockChanged(on)
            }
            addSection(nil, rows: [lock])
        }
        else {
            let row = AirOptionRow(title: writeQuestion, value: AirGroupSettingsText.voiceTitle(voice), opens: false)
            row.accessibilityIdentifier = "air.group.settings.voice"
            let notes = [AirGroupSettingsText.voiceDetail(voice), String(localized: "air_group_settings_founder_only")]
            addSection(nil, rows: [row], note: notes.compactMap { $0 }.joined(separator: " "))
        }

        // KHANDAQ (inbox #137, docs/DESIGN-history-new-members.md section 1): History for new members, offered to the
        // founder alone and never for Khandaq Community, as the kit's option row; the note under it is the one of the
        // value shown.
        if canChooseHistory {
            let row = AirOptionRow(title: AirNewMemberHistory.title, opens: true)
            row.accessibilityIdentifier = "air.group.settings.history"
            row.setChoices([true, false].map { visible in
                AirOptionRow.Choice(title: AirNewMemberHistory.choiceTitle(visible: visible),
                                    identifier: visible ? "air.group.settings.history.visible" : "air.group.settings.history.hidden")
            }, chosen: nil)
            row.onPick = { [weak self] index in
                self?.chooseHistory(visible: index == 0)
            }
            historyRow = row
            let history = addSection(nil, rows: [row])
            historyNote.accessibilityIdentifier = "air.group.settings.history.note"
            history.addArrangedSubview(historyNote)
            history.addArrangedSubview(historyFailure)
            updateChoices()
        }

        buildHiddenList()
        buildBans()

        // KHANDAQ (task 31, docs/AUTO-DELETE.md 9 rule 1): Auto-delete my messages, after History for new members.
        if offersAutoDelete, let autoDelete = autoDelete {
            autoDeleteRow.accessibilityIdentifier = "air.group.settings.autodelete"
            autoDeleteRow.setValue(AutoDeleteWords.name(autoDelete.ownPeriod(in: chat)))
            autoDeleteRow.removeTarget(self, action: nil, for: .touchUpInside)
            autoDeleteRow.addTarget(self, action: #selector(autoDeleteTapped), for: .touchUpInside)
            addSection(nil, rows: [autoDeleteRow])
        }
    }

    /// KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 25): Hide the member list, after History for new members, to the
    /// founder and the moderators and never for Khandaq Community, on while the state held says hidden, with what it does
    /// and does not do under it; off, with why, while the group is not connected (rule 2).
    private func buildHiddenList() {
        guard hiddenListCheck != .notAllowed else {
            return
        }
        let enabled = hiddenListCheck == .done
        let row = AirSettingRow.toggle(title: String(localized: "air_hidden_list_switch"),
                                       isOn: listHidden,
                                       identifier: "air.group.settings.hiddenList") { [weak self] on in
            self?.hiddenListChanged(on)
        }
        row.accessorySwitch?.isEnabled = enabled
        var notes = [String(localized: "air_hidden_list_note")]
        if !enabled {
            notes.append(String(localized: "air_hidden_list_offline"))
        }
        let section = addSection(nil, rows: [row])
        let note = AirKit.note(notes.joined(separator: " "))
        note.accessibilityIdentifier = "air.group.settings.hiddenList.note"
        section.addArrangedSubview(note)
        section.addArrangedSubview(hiddenListFailure)
    }

    /// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 44 and 45): Banned, with how many keys are banned here, for a
    /// founder or a moderator while one is, right after Hide the member list; it opens their list.
    private func buildBans() {
        guard bans > 0 else {
            return
        }
        let row = AirSettingRow(title: String(localized: "air_group_moderation_banned_list"),
                                value: AirGroupSettingsText.number(bans), opens: true)
        row.accessibilityIdentifier = "air.group.settings.banned"
        row.addTarget(self, action: #selector(bansTapped), for: .touchUpInside)
        addSection(nil, rows: [row])
    }

    @objc private func bansTapped() {
        guard !chat.isInvalidated, let groups = submanagerGroups else {
            return
        }
        navigationController?.pushViewController(AirGroupBansController(chat: chat, submanagerGroups: groups),
                                                 animated: true)
    }

    /// Hide the member list switched: kept here and sent to the group; refused, the switch goes back to what the
    /// device holds and says why.
    private func hiddenListChanged(_ hidden: Bool) {
        guard !chat.isInvalidated else {
            return
        }
        // What the switch shows already: objcTox tells the screens of the change while it keeps it, and the screen is not
        // built again for that.
        listHidden = hidden
        let result = submanagerGroups.setGroupMemberListHidden(hidden, in: chat)
        guard result != .done else {
            hiddenListFailure.isHidden = true
            saved()
            return
        }
        reload()
        build()
        if result == .failed {
            show(nil, in: hiddenListFailure)
        }
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md 9 rule 2): the choices of our own timer here, with its notes.
    @objc private func autoDeleteTapped() {
        guard let autoDelete = autoDelete, !chat.isInvalidated else {
            return
        }
        let choices = AutoDeleteChoicesController(title: String(localized: "air_autodelete_title_own"),
                                                  held: autoDelete.ownPeriod(in: chat),
                                                  notes: [String(localized: "air_autodelete_note_own"),
                                                          String(localized: "air_autodelete_note_old")])
        choices.onChoose = { [weak self] period in
            guard let self = self, !self.chat.isInvalidated else {
                return
            }
            _ = self.autoDelete?.setOwn(period: period, in: self.chat, byDefault: false)
            self.autoDeleteRow.setValue(AutoDeleteWords.name(period))
        }
        choices.show(from: self)
    }

    /// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6): Group password and Member limit right after Who can join, to
    /// everyone (AirGroupSettingsView, the `view` cases). The founder's rows open the place of the password and the field
    /// of the limit, off while the group is disconnected (section 1, rule 3); a member's say what toxcore holds. KHANDAQ
    /// (GRP-10, section 6, rule 4, and section 4, rule 9.4): a group that refused our password says so as the value of
    /// Group password, with Enter password; while the join by its ID that took another waits, the line under it asks the
    /// inviter.
    private func buildPasswordAndLimit() {
        let line = isFounder ? nil : AirGroupPasswordJoinLine.text(for: chat, submanagerGroups: submanagerGroups,
                                                                  submanagerObjects: submanagerObjects)
        let view = AirGroupSettingsView.make(founder: isFounder, connected: connected, hasPassword: hasPassword,
                                             peerLimit: Int(peerLimit), peers: peers,
                                             asksPassword: submanagerGroups.groupOffersPasswordEntry(for: chat))
        // The founder's rows open while toxcore takes a change; off, they still say what it holds.
        let opens = view.opens && view.enabled
        let passwordRow = AirSettingRow(title: String(localized: "group_password_header"), value: view.passwordValue,
                                        opens: opens || view.enterPassword)
        passwordRow.accessibilityIdentifier = "air.group.settings.password"
        if view.enterPassword {
            passwordRow.accessibilityHint = String(localized: "air_group_enter_password")
            passwordRow.addTarget(self, action: #selector(enterPasswordTapped), for: .touchUpInside)
        }
        else if opens {
            passwordRow.addTarget(self, action: #selector(passwordTapped), for: .touchUpInside)
        }
        else {
            stand(passwordRow, off: view.opens)
        }
        var rows: [UIView] = [passwordRow]
        if view.limitRow {
            let limitRow = AirSettingRow(title: String(localized: "air_group_settings_limit"), value: view.limitValue,
                                         opens: opens)
            limitRow.accessibilityIdentifier = "air.group.settings.limit"
            if opens {
                limitRow.addTarget(self, action: #selector(limitTapped), for: .touchUpInside)
            }
            else {
                stand(limitRow, off: view.opens)
            }
            rows.append(limitRow)
        }
        var notes = view.notes
        if let line = line, !view.enterPassword {
            notes.append(line)
        }
        addSection(nil, rows: rows, note: notes.isEmpty ? nil : notes.joined(separator: " "))
    }

    /// A row that only says its value: a member's, or the founder's while the group is disconnected (`off`).
    private func stand(_ row: AirSettingRow, off: Bool) {
        row.isUserInteractionEnabled = false
        row.isEnabled = !off
        row.accessibilityTraits = off ? UIAccessibilityTraitStaticText | UIAccessibilityTraitNotEnabled : UIAccessibilityTraitStaticText
    }

    /// The answers of Who can join and of Who can write, in the order their menus offer them.
    private static let privacyOptions: [AirGroupPrivacy] = [.inviteOnly, .openById]
    private static let voiceStates: [OCTToxGroupVoiceState] = [.all, .moderator, .founder]

    /// The values the option rows hold, and under each what the value shown means.
    private func updateChoices() {
        joinRow?.choose(GroupInfoController.privacyOptions.firstIndex(of: privacy))
        joinNote.text = privacy.consequence
        writeRow?.choose(GroupInfoController.voiceStates.firstIndex(of: voice))
        let voiceNote = AirGroupSettingsText.voiceDetail(voice)
        writeNote.text = voiceNote
        writeNote.isHidden = voiceNote == nil
        historyRow?.choose(historyVisible ? 0 : 1)
        historyNote.text = AirNewMemberHistory.note(visible: historyVisible, publicGroup: privacy == .openById)
    }

    // MARK: Changes on this screen

    /// Who can join picked in its menu.
    private func choosePrivacy(_ choice: AirGroupPrivacy) {
        guard choice != privacy else {
            return
        }
        do {
            try submanagerGroups.setGroupPrivacyState(choice == .inviteOnly ? .private : .public, for: chat)
            privacy = choice
            updateChoices()
            joinFailure.isHidden = true
            saved()
        }
        catch let error as NSError {
            show(errorAlert(for: .setGroupPrivacy, error: error), in: joinFailure)
        }
    }

    /// Who can write picked in its menu.
    private func chooseVoice(_ state: OCTToxGroupVoiceState) {
        guard state != voice else {
            return
        }
        do {
            try submanagerGroups.setGroupVoiceState(state, for: chat)
            voice = state
            updateChoices()
            writeFailure.isHidden = true
            saved()
        }
        catch let error as NSError {
            show(errorAlert(for: .setGroupVoice, error: error), in: writeFailure)
        }
    }

    /// History for new members picked in its menu.
    private func chooseHistory(visible: Bool) {
        guard visible != historyVisible else {
            return
        }
        do {
            try submanagerGroups.setNewMemberHistoryVisible(visible, in: chat)
            historyVisible = visible
            updateChoices()
            historyFailure.isHidden = true
            saved()
        }
        catch {
            // toxcore must be connected for the change, as for the other settings (GROUP-SETTINGS.md rule 3).
            show(nil, in: historyFailure)
        }
    }

    private func topicLockChanged(_ on: Bool) {
        do {
            try submanagerGroups.setGroupTopicLock(on ? .enabled : .disabled, for: chat)
            topicLocked = on
            writeFailure.isHidden = true
            saved()
        }
        catch let error as NSError {
            // The switch goes back to what the group keeps.
            reload()
            build()
            show(errorAlert(for: AirGroupTopicWords(chat: chat).lockErrorType, error: error), in: writeFailure)
        }
    }

    /// A failure in red under the section it happened in (E21), its code under "Details" in the words. VoiceOver hears
    /// its title and its message as two sentences (APP-12).
    private func show(_ words: ErrorAlert?, in label: UILabel) {
        let text = words?.shown ?? ""
        label.text = text.isEmpty ? String(localized: "error_failed_group_settings") : text
        label.accessibilityLabel = text.isEmpty ? nil : words?.spoken
        label.isHidden = false
        // KHANDAQ (APP-13 i3, DESIGN-spaces.md 7.1): under a lock the words wait for it to go, and are said then only
        // while the line still shows them (SpokenGate).
        let shown = label.text
        SpokenGate.say(label.accessibilityLabel ?? shown, from: label, still: { [weak label] in label?.text == shown })
    }

    private func saved() {
        AirToast.show(String(localized: "air_group_settings_saved"), in: navigationController?.view ?? view)
    }

    // MARK: The values with a screen of their own

    @objc private func nameTapped() {
        open(.selfName, value: selfName)
    }

    @objc private func topicTapped() {
        guard canEditTopic else {
            return
        }
        let words = AirGroupTopicWords(chat: chat)
        open(words.fieldKind, value: words.initialValue(topic: topic, chat: chat))
    }

    /// The row says the line of 9.4 once the join by its ID began.
    @objc private func enterPasswordTapped() {
        AirGroupPasswordEntry.present(on: self, chat: chat, submanagerGroups: submanagerGroups) { [weak self] in
            guard let self = self, self.isViewLoaded, !self.chat.isInvalidated else {
                return
            }
            self.reload()
            self.build()
        }
    }

    @objc private func passwordTapped() {
        let current = ((try? submanagerGroups.groupPassword(for: chat)) ?? chat.groupPassword) ?? ""
        open(.password, value: current)
    }

    @objc private func limitTapped() {
        open(.peerLimit, value: peerLimit > 0 ? String(peerLimit) : "")
    }

    private func open(_ kind: AirGroupFieldController.Kind, value: String) {
        let controller = AirGroupFieldController(kind: kind, value: value, chat: chat, submanagerGroups: submanagerGroups)
        controller.onSaved = { [weak self] words in
            guard let self = self else {
                return
            }
            self.navigationController?.popToViewController(self, animated: true)
            AirToast.show(words, in: self.navigationController?.view ?? self.view)
        }
        navigationController?.pushViewController(controller, animated: true)
    }
}

/// KHANDAQ (inbox #137): the words of the founder's choice History for new members (docs/DESIGN-history-new-members.md,
/// section 6). The numbers of the visible note are those of the contract, held to objcTox's by a test, in the digits
/// of the app's language.
enum AirNewMemberHistory {
    /// The most messages a new member gets.
    static let mostMessages = 500
    /// The days they come from.
    static let days = 7

    static var title: String {
        return String(localized: "air_group_settings_history")
    }

    static func choiceTitle(visible: Bool) -> String {
        return String(localized: visible ? "air_group_settings_history_visible" : "air_group_settings_history_hidden")
    }

    /// The note under the choices, of the value shown: a public group keeps the 2 hours of today when Hidden.
    static func note(visible: Bool, publicGroup: Bool) -> String {
        if visible {
            return String(localized: "air_group_settings_history_visible_note", mostMessages, days)
        }
        return String(localized: publicGroup ? "air_group_settings_history_hidden_note_public"
                                             : "air_group_settings_history_hidden_note_private")
    }

    /// What a picture a new member got as a preview says, on its bubble and in the viewer (rule 31).
    static var previewOnly: String {
        return String(localized: "air_history_preview_only")
    }
}

/// The words the group settings use for what toxcore keeps as numbers.
enum AirGroupSettingsText {
    static func voiceTitle(_ state: OCTToxGroupVoiceState) -> String {
        switch state {
            case .all:
                return String(localized: "group_voice_all")
            case .moderator:
                return String(localized: "group_voice_moderator")
            case .founder:
                return String(localized: "group_voice_founder")
        }
    }

    static func voiceDetail(_ state: OCTToxGroupVoiceState) -> String? {
        switch state {
            case .all:
                return String(localized: "air_group_voice_all_note")
            case .moderator, .founder:
                return nil
        }
    }

    /// A count as the person's region writes it ("65 535", "65,535").
    static func number(_ value: Int) -> String {
        let formatter = NumberFormatter()
        formatter.locale = AppLanguage.locale
        formatter.numberStyle = .decimal
        return formatter.string(from: NSNumber(value: value)) ?? String(value)
    }

    /// The member limit as typed: digits in any script the keyboard gives, nil for anything else or a
    /// number outside 1...65535 (NGC keeps the limit in 16 bits).
    static func peerLimit(from text: String) -> Int32? {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed.count <= 6 else {
            return nil
        }
        var value = 0
        for character in trimmed {
            // A decimal digit of any script (the Arabic keyboard gives Arabic-Indic ones).
            guard character.unicodeScalars.count == 1, let scalar = character.unicodeScalars.first,
                  CharacterSet.decimalDigits.contains(scalar), let digit = character.wholeNumberValue else {
                return nil
            }
            value = value * 10 + digit
        }
        return (1...65535).contains(value) ? Int32(value) : nil
    }
}

/// KHANDAQ (inbox #13, 27.11): what the group screens call the topic of NGC. A group keeps the name it was made
/// with, and every client shows the topic as its title once there is one (#46): so the topic is the group's
/// name, the one name its members may change, and saving it still sets the topic. Khandaq Community keeps
/// "Topic": its title is pinned and its topic is its description.
enum AirGroupTopicWords {
    /// Any group but Khandaq Community: the topic is called the group's name.
    case groupName
    /// Khandaq Community: the topic, as before.
    case topic

    init(chat: OCTChat?) {
        self = KhandaqCommunity.isCommunity(chat) ? .topic : .groupName
    }

    /// The row's title, which is also the title and the placeholder of its screen.
    var title: String {
        switch self {
            case .groupName:
                return String(localized: "air_group_settings_group_name")
            case .topic:
                return String(localized: "air_group_settings_topic")
        }
    }

    /// The line under the row: who sees the value while you may change it, otherwise who may. An observer
    /// never changes it; with the lock off everyone else may.
    func note(canEdit: Bool, locked: Bool) -> String {
        switch self {
            case .groupName:
                if canEdit {
                    return String(localized: "air_group_settings_group_name_note")
                }
                return String(localized: locked ? "air_group_settings_group_name_locked" : "air_group_settings_group_name_not_observers")
            case .topic:
                if canEdit {
                    return String(localized: "air_group_settings_topic_note")
                }
                return String(localized: locked ? "air_group_settings_topic_locked" : "air_group_settings_topic_not_observers")
        }
    }

    /// The founder's switch of who changes it.
    var lockTitle: String {
        switch self {
            case .groupName:
                return String(localized: "air_group_settings_group_name_lock")
            case .topic:
                return String(localized: "air_group_settings_topic_lock")
        }
    }

    /// What "Group settings" in the dossier says it holds.
    var settingsDetail: String {
        switch self {
            case .groupName:
                return String(localized: "air_group_settings_detail_group_name")
            case .topic:
                return String(localized: "air_group_settings_detail")
        }
    }

    /// The row's value: the title the group goes by in the list and at its top, never "No topic"; Khandaq
    /// Community's topic (`topic`, as toxcore holds it), as before.
    func value(topic: String, chat: OCTChat) -> String {
        switch self {
            case .groupName:
                return AirGroupTopicWords.currentName(of: chat) ?? String(localized: "group_chat_default_title")
            case .topic:
                return topic.isEmpty ? String(localized: "air_group_settings_topic_none") : topic
        }
    }

    /// What the screen of the value opens with: that same title, nothing while the group has no name yet.
    func initialValue(topic: String, chat: OCTChat) -> String {
        switch self {
            case .groupName:
                return AirGroupTopicWords.currentName(of: chat) ?? ""
            case .topic:
                return topic
        }
    }

    var fieldKind: AirGroupFieldController.Kind {
        switch self {
            case .groupName:
                return .groupName
            case .topic:
                return .topic
        }
    }

    var lockErrorType: ErrorHandlerType {
        switch self {
            case .groupName:
                return .setGroupNameLock
            case .topic:
                return .setGroupTopicLock
        }
    }

    /// The group's title (ChatListContent.groupTitle: the topic, else the name it was made with); nil while it
    /// has neither and goes by the default title.
    static func currentName(of chat: OCTChat) -> String? {
        guard !(chat.groupTopic ?? "").isEmpty || !(chat.groupName ?? "").isEmpty else {
            return nil
        }
        return ChatListContent.groupTitle(for: chat)
    }

    /// The line under the title of the dossier once the title is not the name the group was made with:
    /// "Originally “Book club”". Nil while it is that name, and always for Khandaq Community.
    static func originalNameLine(for chat: OCTChat) -> String? {
        guard !KhandaqCommunity.isCommunity(chat), let original = chat.groupName, !original.isEmpty,
              original != ChatListContent.groupTitle(for: chat) else {
            return nil
        }
        return String(localized: "air_group_dossier_original_name_format", NameDisplay.isolate(NameDisplay.text(original) ?? ""))
    }
}

/// One value of the group settings on a screen of its own: the field, what the value does under it
/// and "Save". A refusal or a failure takes the place of that line, a failure with "Details".
final class AirGroupFieldController: AirScrollController {
    enum Kind {
        case selfName
        /// KHANDAQ (inbox #13, 27.11): the topic of a group other than Khandaq Community, which is its name
        /// (AirGroupTopicWords); saved as the topic.
        case groupName
        /// Khandaq Community's topic.
        case topic
        case password
        case peerLimit

        var title: String {
            switch self {
                case .selfName:
                    return String(localized: "air_group_settings_self_name")
                case .groupName:
                    return AirGroupTopicWords.groupName.title
                case .topic:
                    return AirGroupTopicWords.topic.title
                case .password:
                    return String(localized: "group_password_header")
                case .peerLimit:
                    return String(localized: "air_group_settings_limit")
            }
        }

        var hint: String {
            switch self {
                case .selfName:
                    return String(localized: "air_group_settings_self_name_note")
                case .groupName:
                    return AirGroupTopicWords.groupName.note(canEdit: true, locked: false)
                case .topic:
                    return AirGroupTopicWords.topic.note(canEdit: true, locked: false)
                case .password:
                    return String(localized: "air_group_settings_password_note")
                case .peerLimit:
                    return String(localized: "air_group_limit_range")
            }
        }

        /// What toxcore takes at most, in bytes of UTF-8.
        var maxBytes: Int? {
            switch self {
                case .selfName:
                    return 128
                case .groupName, .topic:
                    return 512
                case .password:
                    return 32
                case .peerLimit:
                    return nil
            }
        }

        var errorType: ErrorHandlerType {
            switch self {
                case .selfName:
                    return .setGroupSelfPeerName
                case .groupName:
                    return .renameGroup
                case .topic:
                    return .setGroupTopic
                case .password:
                    return .setGroupPassword
                case .peerLimit:
                    return .setGroupPeerLimit
            }
        }

        var identifier: String {
            switch self {
                case .selfName:
                    return "name"
                case .groupName, .topic:
                    // The same value of NGC, under the identifier the screen had.
                    return "topic"
                case .password:
                    return "password"
                case .peerLimit:
                    return "limit"
            }
        }
    }

    /// The confirmation to show once the value is kept.
    var onSaved: ((String) -> Void)?

    private let kind: Kind
    private let initial: String
    private let chat: OCTChat
    private weak var submanagerGroups: OCTSubmanagerGroups?
    private let field: AirLineField
    private let note: AirFieldNote
    private let saveButton = AirButton(style: .ink, title: String(localized: "message_edit_save"))
    /// KHANDAQ (names, docs/NAMES.md §3.3): your name in the group is an own name.
    private let nameCheck = OwnNameCheck()

    init(kind: Kind, value: String, chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) {
        self.kind = kind
        self.initial = value
        self.chat = chat
        self.submanagerGroups = submanagerGroups
        self.field = AirLineField(placeholder: kind.title, secret: kind == .password)
        self.note = AirFieldNote(hint: kind.hint)
        super.init(nibName: nil, bundle: nil)
        title = kind.title
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.group.field." + kind.identifier
        field.text = initial
        field.maxBytes = kind.maxBytes
        field.field.accessibilityIdentifier = "air.group.field.input"
        field.field.returnKeyType = .done
        switch kind {
            case .selfName:
                field.field.textContentType = .nickname
                field.field.autocapitalizationType = .words
            case .groupName, .topic:
                field.field.autocapitalizationType = .sentences
            case .password:
                field.field.textContentType = .newPassword
            case .peerLimit:
                field.field.keyboardType = .numberPad
        }
        field.onChange = { [weak self] in
            guard let self = self else {
                return
            }
            self.note.clear()
            self.field.hasError = false
            // KHANDAQ (names, docs/NAMES.md §3.3): Save waits for a name that breaks no rule; what is wrong shows once
            // typing pauses.
            if self.kind == .selfName {
                self.saveButton.isEnabled = self.nameCheck.textChanged(self.field.text).isValid
            }
        }
        field.onReturn = { [weak self] in
            self?.save()
        }
        if kind == .selfName {
            nameCheck.onWords = { [weak self] words in
                guard let self = self, let words = words else {
                    return
                }
                self.field.hasError = true
                self.note.showRefusal(words)
            }
        }
        addSection(nil, views: [field, note])

        saveButton.accessibilityIdentifier = "air.group.field.save"
        saveButton.addTarget(self, action: #selector(saveTapped), for: .touchUpInside)
        var buttons: [UIView] = [saveButton]
        if kind == .password && !initial.isEmpty {
            let remove = AirButton(style: .normal, title: String(localized: "air_group_password_remove"))
            remove.accessibilityIdentifier = "air.group.field.remove"
            remove.addTarget(self, action: #selector(removeTapped), for: .touchUpInside)
            buttons.append(remove)
        }
        addSection(nil, views: buttons)
        // KHANDAQ (names, docs/NAMES.md §3.5): a name kept from before the rules says what is wrong with it.
        if kind == .selfName, !initial.isEmpty {
            let verdict = OwnNameCheck.verdict(initial)
            saveButton.isEnabled = verdict.isValid
            if let words = OwnNameCheck.words(of: verdict) {
                field.hasError = true
                note.showRefusal(words)
            }
        }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        _ = field.field.becomeFirstResponder()
    }

    @objc private func saveTapped() {
        save()
    }

    @objc private func removeTapped() {
        field.text = ""
        apply("", confirmation: String(localized: "air_group_password_removed"))
    }

    private func save() {
        let text = field.text
        switch kind {
            case .selfName:
                let name = AirGroupName.clean(text)
                guard !name.isEmpty else {
                    refuse(String(localized: "air_group_name_empty"))
                    return
                }
                // KHANDAQ (names, docs/NAMES.md §3.3): the normalized name; one that breaks a rule is not sent.
                let verdict = OwnNameCheck.verdict(text)
                guard let valid = verdict.normalized else {
                    refuse(OwnNameCheck.words(of: verdict) ?? String(localized: "air_group_name_empty"))
                    return
                }
                apply(valid, confirmation: String(localized: "air_group_settings_saved"))
            case .groupName:
                // KHANDAQ (inbox #13, 27.11): objcTox refuses an empty topic as one too long; here the refusal
                // says why, in the words of a name.
                let name = AirGroupName.clean(text)
                guard !name.isEmpty else {
                    refuse(String(localized: "air_group_settings_group_name_empty"))
                    return
                }
                apply(name, confirmation: String(localized: "air_group_settings_saved"))
            case .topic:
                apply(AirGroupName.clean(text), confirmation: String(localized: "air_group_settings_saved"))
            case .password:
                apply(text, confirmation: String(localized: text.isEmpty ? "air_group_password_removed" : "air_group_settings_saved"))
            case .peerLimit:
                guard AirGroupSettingsText.peerLimit(from: text) != nil else {
                    refuse(String(localized: "air_group_limit_range"))
                    return
                }
                apply(text, confirmation: String(localized: "air_group_settings_saved"))
        }
    }

    private func refuse(_ words: String) {
        field.hasError = true
        field.shake()
        // The answer to Save: said again at the next tap (APP-13 i1).
        note.showRefusal(words, again: true)
    }

    private func apply(_ value: String, confirmation: String) {
        guard let submanagerGroups = submanagerGroups, !chat.isInvalidated else {
            return
        }
        do {
            switch kind {
                case .selfName:
                    try submanagerGroups.setGroupSelfPeerName(value, for: chat)
                    submanagerGroups.refreshPeers(for: chat)
                case .groupName, .topic:
                    try submanagerGroups.setGroupTopic(value, for: chat)
                case .password:
                    try submanagerGroups.setGroupPassword(value.isEmpty ? nil : value, for: chat)
                case .peerLimit:
                    try submanagerGroups.setGroupPeerLimit(AirGroupSettingsText.peerLimit(from: value) ?? kOCTDefaultGroupPeerLimit, for: chat)
            }
        }
        catch let error as NSError {
            let words = errorAlert(for: kind.errorType, error: error)
            note.onDetails = words?.details.map { code in
                { UIAlertController.showDetails(code) }
            }
            field.hasError = true
            note.showError(words?.shown ?? "", details: words?.details != nil, said: words?.spoken)
            return
        }
        _ = field.field.resignFirstResponder()
        onSaved?(confirmation)
    }
}

/// KHANDAQ (APP-12, docs/SPOKEN.md): a failure of the group's settings, under its section and under a field.
private extension ErrorAlert {
    /// Its title and its message as the line shows them: one line of two sentences, with the full stop of the
    /// language (ErrorAlert.line, A-59).
    var shown: String {
        return ErrorAlert.line(title, message)
    }

    /// Its title and its message as VoiceOver hears them: two sentences, with the full stop of the language.
    var spoken: String {
        return AirFieldNote.sentences(title, message ?? "", join: SpokenJoin.current)
    }
}
