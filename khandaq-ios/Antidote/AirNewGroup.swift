// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// "New group" (E15), a sheet the height of the screen: the name first, then who can join, said with
/// its consequence, then the contacts to invite (online first), and "Create group" at the bottom with
/// the reason when it waits. The group is named and closed as the founder chose before it exists.
final class AirNewGroupController: AirScrollController, UIAdaptivePresentationControllerDelegate {
    /// The name, whether the group is by invitation only, and the contacts to invite.
    var onCreate: ((String, Bool, [AirInviteCandidate]) -> Void)?
    var onCancel: (() -> Void)?

    private let candidates: [AirInviteCandidate]
    /// The keys of the contacts chosen when the sheet opens.
    private let chosenAtStart: [String]
    private let nameField = AirFramedTextView(role: .body, placeholder: String(localized: "air_new_group_name_placeholder"), minHeight: KQSize.targetIos)
    private let nameNote = AirKit.note(String(localized: "air_new_group_name_note"))
    private var privacy: AirGroupPrivacy
    private var choiceRows: [AirChoiceRow] = []
    private let listView = AirInviteListView()
    private let bar = UIView()
    private let createButton = AirButton(style: .ink, title: String(localized: "air_new_group_create"))
    private let whyLabel = AirKit.note("")

    /// The answers in the order the sheet lists them: open by the group key first, as a new group is
    /// unless the founder closes it.
    private static let privacyOptions: [AirGroupPrivacy] = [.openById, .inviteOnly]

    /// `inviteOnly` is the answer chosen when the sheet opens; `chosen`, the keys of the contacts chosen then.
    init(candidates: [AirInviteCandidate], inviteOnly: Bool = false, chosen: [String] = []) {
        self.candidates = candidates
        self.chosenAtStart = chosen
        self.privacy = inviteOnly ? .inviteOnly : .openById
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "air_new_group_title")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        adjustsForKeyboard = false
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.newGroup.screen"

        let cancel = UIBarButtonItem(title: String(localized: "alert_cancel"), style: .plain, target: self, action: #selector(cancelTapped))
        cancel.accessibilityIdentifier = "air.newGroup.cancel"
        cancel.tintColor = KQColor.ink
        navigationItem.leftBarButtonItem = cancel

        // The name.
        nameField.textView.accessibilityIdentifier = "air.newGroup.name"
        nameField.textView.accessibilityLabel = String(localized: "air_new_group_name")
        nameField.textView.returnKeyType = .done
        nameField.textView.autocapitalizationType = .sentences
        // A name is written as the founder means it: no correction of a word the dictionary lacks.
        nameField.textView.autocorrectionType = .no
        nameField.onReturn = { [weak self] in
            _ = self?.nameField.textView.resignFirstResponder()
        }
        nameField.onChange = { [weak self] in
            self?.updateButton()
        }
        addSection(String(localized: "air_new_group_name"), views: [nameField, nameNote])

        // Who can join.
        choiceRows = AirNewGroupController.privacyOptions.map { option in
            let row = AirChoiceRow(title: option.title, detail: option.consequence)
            row.accessibilityIdentifier = option == .inviteOnly ? "air.newGroup.privacy.inviteOnly" : "air.newGroup.privacy.open"
            row.addTarget(self, action: #selector(choiceTapped(_:)), for: .touchUpInside)
            return row
        }
        addSection(String(localized: "air_new_group_privacy"), rows: choiceRows)
        updateChoice()

        // Whom to invite.
        listView.configure(candidates: candidates)
        listView.choose(keys: chosenAtStart)
        listView.onChange = { [weak self] in
            self?.updateButton()
        }
        addSection(String(localized: "air_group_invite"), views: [listView], note: String(localized: "air_new_group_invite_note"))

        // The main action, on a bar above the keyboard.
        bar.backgroundColor = KQColor.surface
        let rule = UIView()
        rule.backgroundColor = KQColor.line
        bar.addSubview(rule)
        createButton.accessibilityIdentifier = "air.newGroup.create"
        createButton.addTarget(self, action: #selector(createTapped), for: .touchUpInside)
        whyLabel.accessibilityIdentifier = "air.newGroup.why"
        let barColumn = AirKit.column([createButton, whyLabel], spacing: KQSpace.x6)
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
        createButton.snp.makeConstraints {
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

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        if nameField.text.isEmpty {
            _ = nameField.textView.becomeFirstResponder()
        }
    }

    // MARK: State

    private var cleanName: String {
        return AirGroupName.clean(nameField.text)
    }

    private func updateChoice() {
        for (row, option) in zip(choiceRows, AirNewGroupController.privacyOptions) {
            row.isSelected = option == privacy
        }
    }

    /// "Create group" waits for a name that fits; the line under it says why.
    private func updateButton() {
        let name = cleanName
        let why: String?
        if name.isEmpty {
            why = String(localized: "air_new_group_name_first")
        }
        else if AirGroupName.overflow(name) != nil {
            why = String(localized: "air_new_group_name_too_long")
        }
        else {
            why = nil
        }
        createButton.isEnabled = why == nil
        let count = listView.chosen.count
        createButton.setTitle(count > 0 ? String(localized: "air_new_group_create_invite_format", count) : String(localized: "air_new_group_create"))
        whyLabel.text = why
        whyLabel.isHidden = why == nil
    }

    // MARK: Actions

    @objc private func choiceTapped(_ row: AirChoiceRow) {
        guard let index = choiceRows.firstIndex(where: { $0 === row }), index < AirNewGroupController.privacyOptions.count else {
            return
        }
        privacy = AirNewGroupController.privacyOptions[index]
        updateChoice()
    }

    @objc private func createTapped() {
        let name = cleanName
        guard !name.isEmpty, AirGroupName.overflow(name) == nil else {
            updateButton()
            return
        }
        _ = nameField.textView.resignFirstResponder()
        onCreate?(name, privacy == .inviteOnly, listView.chosen.filter { $0.canInvite })
    }

    @objc private func cancelTapped() {
        onCancel?()
    }

    /// Swiped away: the same as "Cancel", the sheet is already gone.
    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        onCancel?()
    }
}

/// One answer of a choice: the title, the consequence under it when there is one, and a check at the trailing side
/// while chosen.
final class AirChoiceRow: UIControl {
    private let titleLabel = AirKit.label(.body, color: KQColor.ink, lines: 0)
    private let detailLabel = AirKit.label(.caption, color: KQColor.ink3, lines: 0)
    /// KHANDAQ (redesign v2): the kit's check row: a check in the action colour at the trailing side of the chosen
    /// row, its title strong in the action colour; the others show no mark.
    private let check = UIImageView(image: AirIcon.image("check"))

    init(title: String, detail: String? = nil) {
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityLabel = title
        accessibilityValue = detail
        titleLabel.text = title
        detailLabel.text = detail
        detailLabel.isHidden = (detail ?? "").isEmpty

        check.isUserInteractionEnabled = false
        check.isAccessibilityElement = false
        check.contentMode = .scaleAspectFit
        check.tintColor = KQColor.accent

        let texts = AirKit.column([titleLabel, detailLabel], spacing: KQSpace.x2)
        texts.isUserInteractionEnabled = false
        addSubview(check)
        addSubview(texts)
        check.snp.makeConstraints {
            $0.trailing.equalToSuperview().offset(-KQSpacing.rowInline)
            $0.top.equalTo(texts).offset(max(0, (ceil(KQFont.lineHeight(.body)) - KQSize.icon) / 2))
            $0.size.equalTo(KQSize.icon)
        }
        // A title alone is shorter than the row: it stands in the middle at its own height instead of
        // being stretched (which pushed its words below the check), and the check keeps to its first line
        // either way. The row is as tall as the words and their margins, or the row height if that is more.
        for label in [titleLabel, detailLabel] {
            label.setContentHuggingPriority(.defaultHigh, for: .vertical)
        }
        texts.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpacing.rowInline)
            $0.trailing.equalTo(check.snp.leading).offset(-KQSpace.x12)
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpacing.rowBlock)
            $0.top.equalToSuperview().offset(KQSpacing.rowBlock).priority(.low)
            $0.centerY.equalToSuperview()
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(AirSettingRow.minHeight)
        }
        apply()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The words under the title, changed once the answer means something else.
    func setDetail(_ detail: String?) {
        accessibilityValue = detail
        detailLabel.text = detail
        detailLabel.isHidden = (detail ?? "").isEmpty
    }

    override var isSelected: Bool {
        didSet {
            apply()
        }
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.selected : .clear
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        apply()
    }

    private func apply() {
        check.isHidden = !isSelected
        titleLabel.font = isSelected ? KQFont.font(.body, weight: 600) : KQFont.font(.body)
        titleLabel.textColor = isSelected ? KQColor.accent : KQColor.ink
        accessibilityTraits = isSelected ? UIAccessibilityTraitButton | UIAccessibilityTraitSelected : UIAccessibilityTraitButton
    }
}

/// "Join a group" (E15) by its key, a sheet the height of the screen like "New group": the key typed,
/// pasted or scanned from the dossier's QR code, the password if the founder set one, how joining works,
/// and "Join" on a bar above the keyboard with the reason when it waits. The group is found once one of
/// its members is online; a contact of yours among them is asked for the invitation (objcTox). A key
/// of a group already on this device opens that group instead.
final class AirJoinGroupController: AirScrollController, UIAdaptivePresentationControllerDelegate {
    /// The key and the password, nil without one. Returns the words of a refusal, nil once joined.
    var onJoin: ((String, String?) -> String?)?
    var onCancel: (() -> Void)?
    /// Scans a QR code and hands back what it says.
    var onScan: ((@escaping (String) -> Void) -> Void)?
    /// The group of a key, when it is already on this device.
    var existingGroup: ((String) -> OCTChat?)?
    var onOpenExisting: ((OCTChat) -> Void)?

    private let keyField = AirFramedTextView(role: .monoEntry, placeholder: String(localized: "air_join_key_placeholder"), minHeight: KQSize.targetIos)
    private let keyNote = AirFieldNote(hint: String(localized: "air_join_key_hint"))
    private let openButton = AirQuietButton(title: String(localized: "air_join_open_group"))
    private let scanButton = AirButton(style: .normal, title: String(localized: "air_nc_scan"), icon: "scan")
    private let passwordField = AirLineField(placeholder: String(localized: "air_join_password_placeholder"), secret: true)
    private let bar = UIView()
    private let joinButton = AirButton(style: .ink, title: String(localized: "air_invite_join"))
    private let failureNote = AirFieldNote(hint: nil)
    private var verdict: AirGroupKeyVerdict = .empty

    init(key: String? = nil) {
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "air_join_title")
        if let key = key {
            keyField.text = AirKeyFormat.lines(key)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        adjustsForKeyboard = false
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.joinGroup.screen"

        let cancel = UIBarButtonItem(title: String(localized: "alert_cancel"), style: .plain, target: self, action: #selector(cancelTapped))
        cancel.accessibilityIdentifier = "air.joinGroup.cancel"
        cancel.tintColor = KQColor.ink
        navigationItem.leftBarButtonItem = cancel

        // The key.
        let tv = keyField.textView
        tv.autocapitalizationType = .allCharacters
        tv.autocorrectionType = .no
        tv.spellCheckingType = .no
        tv.keyboardType = .asciiCapable
        tv.returnKeyType = .done
        tv.accessibilityIdentifier = "air.joinGroup.key"
        tv.accessibilityLabel = String(localized: "air_group_key")
        keyField.onReturn = { [weak self] in
            _ = self?.keyField.textView.resignFirstResponder()
        }
        keyField.onChange = { [weak self] in
            self?.refresh()
        }
        openButton.accessibilityIdentifier = "air.joinGroup.open"
        openButton.addTarget(self, action: #selector(openTapped), for: .touchUpInside)
        scanButton.accessibilityIdentifier = "air.joinGroup.scan"
        scanButton.addTarget(self, action: #selector(scanTapped), for: .touchUpInside)
        keyNote.accessibilityIdentifier = "air.joinGroup.keyNote"
        addSection(String(localized: "air_group_key"), views: [keyField, keyNote, AirKit.leading(openButton), AirKit.leading(scanButton)])

        // The password.
        passwordField.field.accessibilityIdentifier = "air.joinGroup.password"
        passwordField.maxBytes = 32
        passwordField.field.returnKeyType = .done
        passwordField.onReturn = { [weak self] in
            _ = self?.passwordField.field.resignFirstResponder()
        }
        passwordField.onChange = { [weak self] in
            self?.failureNote.clear()
        }
        addSection(String(localized: "group_password_header"), views: [passwordField],
                   note: String(localized: "air_join_password_note"))

        // How it works.
        let how = AirKit.body(String(localized: "air_join_how"))
        how.accessibilityIdentifier = "air.joinGroup.how"
        addSection(nil, views: [how])

        // The main action, on a bar above the keyboard.
        bar.backgroundColor = KQColor.surface
        let rule = UIView()
        rule.backgroundColor = KQColor.line
        bar.addSubview(rule)
        joinButton.accessibilityIdentifier = "air.joinGroup.join"
        joinButton.addTarget(self, action: #selector(joinTapped), for: .touchUpInside)
        failureNote.accessibilityIdentifier = "air.joinGroup.why"
        let barColumn = AirKit.column([joinButton, failureNote], spacing: KQSpace.x6)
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
        joinButton.snp.makeConstraints {
            $0.height.equalTo(KQSize.targetIos).priority(.medium)
        }
        // The line under "Join" keeps its room for two lines and grows only with its text; the form above
        // takes the rest of the sheet (without this the bar could take all of it).
        failureNote.snp.makeConstraints {
            $0.height.equalTo(0).priority(.low)
        }
        bar.snp.makeConstraints {
            $0.leading.trailing.equalToSuperview()
            $0.bottom.equalTo(view.keyboardLayoutGuide.snp.top)
        }
        scroll.snp.remakeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            $0.bottom.equalTo(bar.snp.top)
        }
        refresh()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        if keyField.text.isEmpty {
            _ = keyField.textView.becomeFirstResponder()
        }
    }

    // MARK: State

    private func refresh() {
        verdict = AirGroupKeyVerdict.of(keyField.text) { [weak self] key in
            self?.existingGroup?(key) != nil
        }
        if let note = verdict.note {
            keyNote.showRefusal(note)
        }
        else {
            keyNote.clear()
        }
        if case .member = verdict {
            openButton.isHidden = false
        }
        else {
            openButton.isHidden = true
        }
        failureNote.clear()
        joinButton.isEnabled = verdict.key != nil
        if verdict.key == nil {
            // "Join" waits for a key; the line under it says so, once something is there to say it about.
            failureNote.showHint(verdict == .empty ? String(localized: "air_join_why_key") : nil)
        }
    }

    // MARK: Actions

    @objc private func scanTapped() {
        view.endEditing(true)
        onScan? { [weak self] text in
            guard let self = self else {
                return
            }
            let key = GroupJoinHelper.normalizedGroupChatIdHex(from: text) ?? AirGroupKey.clean(text).text
            self.keyField.text = AirKeyFormat.lines(key)
            self.refresh()
        }
    }

    @objc private func openTapped() {
        guard case .member(let key) = verdict, let chat = existingGroup?(key) else {
            return
        }
        onOpenExisting?(chat)
    }

    @objc private func joinTapped() {
        refresh()
        guard let key = verdict.key else {
            return
        }
        view.endEditing(true)
        let password = passwordField.text.isEmpty ? nil : passwordField.text
        if let refusal = onJoin?(key, password) {
            // Said where the action is (E21).
            failureNote.showError(refusal, details: false)
        }
    }

    @objc private func cancelTapped() {
        onCancel?()
    }

    /// Swiped away: the same as "Cancel", the sheet is already gone.
    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        onCancel?()
    }
}

// MARK: - GRP-10: an invitation to a group with a password

/// KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 4, rules 6 and 9): the field of a group's password, asked on an
/// invitation (Join with a password) and after the members refused the group for its password (Enter password): Group
/// password, its placeholder "If the founder set one", refused as it is typed past 32 bytes (the white space around it
/// does not count, section 2), and Join. objcTox takes the white space off.
enum AirGroupPasswordPrompt {
    enum Kind: Equatable {
        /// Join with a password on an invitation: an empty field is Join.
        case invitation
        /// Enter password: Join stays off while the field is empty, the group has a password as it refused ours;
        /// `newMember`: the person is told first that the group is joined as a new member (rule 6).
        case enter(newMember: Bool)
    }

    /// Whether the field takes `typed`: at most 32 bytes once the white space around it is off.
    static func takes(_ typed: String) -> Bool {
        var fits: ObjCBool = false
        _ = OCTGroupPasswordJoin.cleanPassword(typed, fits: &fits)
        return fits.boolValue
    }

    /// Whether Join is on for what the field holds.
    static func canJoin(_ typed: String, kind: Kind) -> Bool {
        guard takes(typed) else {
            return false
        }
        if kind == .invitation {
            return true
        }
        return !OCTGroupPasswordJoin.cleanPassword(typed, fits: nil).isEmpty
    }

    static func title(for kind: Kind) -> String {
        return String(localized: kind == .invitation ? "air_invite_join_password" : "air_group_enter_password")
    }

    static func message(for kind: Kind) -> String? {
        return kind == .enter(newMember: true) ? String(localized: "air_group_rejoin_new_member") : nil
    }

    /// The question with the field: `onJoin` gets what was typed.
    static func make(kind: Kind, onJoin: @escaping (String) -> Void) -> UIAlertController {
        let alert = UIAlertController(title: title(for: kind), message: message(for: kind), preferredStyle: .alert)
        let guardian = FieldGuard(kind: kind)
        alert.addTextField { field in
            field.isSecureTextEntry = true
            field.placeholder = String(localized: "air_group_password_if_set")
            field.accessibilityLabel = String(localized: "group_password_header")
            field.accessibilityIdentifier = "air.groupPassword.field"
            field.autocapitalizationType = .none
            field.autocorrectionType = .no
            field.spellCheckingType = .no
            field.returnKeyType = .join
            field.delegate = guardian
            field.addTarget(guardian, action: #selector(FieldGuard.changed(_:)), for: .editingChanged)
        }
        let join = UIAlertAction(title: String(localized: "air_invite_join"), style: .default) { [weak alert] _ in
            // The field's delegate lives as long as the answers do.
            _ = guardian
            onJoin(alert?.textFields?.first?.text ?? "")
        }
        join.isEnabled = canJoin("", kind: kind)
        guardian.join = join
        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel) { _ in
            _ = guardian
        })
        alert.addAction(join)
        alert.preferredAction = join
        return alert
    }

    /// Refuses a keystroke that would take the password past 32 bytes, and turns Join on and off.
    private final class FieldGuard: NSObject, UITextFieldDelegate {
        let kind: Kind
        weak var join: UIAlertAction?

        init(kind: Kind) {
            self.kind = kind
            super.init()
        }

        func textField(_ textField: UITextField, shouldChangeCharactersIn range: NSRange, replacementString string: String) -> Bool {
            let current = textField.text ?? ""
            guard let swiftRange = Range(range, in: current) else {
                return false
            }
            return AirGroupPasswordPrompt.takes(current.replacingCharacters(in: swiftRange, with: string))
        }

        @objc func changed(_ field: UITextField) {
            join?.isEnabled = AirGroupPasswordPrompt.canJoin(field.text ?? "", kind: kind)
        }
    }
}

/// KHANDAQ (GRP-10, section 4, rules 6 and 9.3): Enter password for the chat's group where objcTox offers it: the
/// field, then objcTox leaves the instance and joins the group by its ID with the password.
enum AirGroupPasswordEntry {
    /// `presenter` nil: over what is on screen; `onEntered`: after objcTox began the join by the group's ID.
    static func present(on presenter: UIViewController?, chat: OCTChat, submanagerGroups: OCTSubmanagerGroups,
                        onEntered: (() -> Void)? = nil) {
        guard !chat.isInvalidated, submanagerGroups.groupOffersPasswordEntry(for: chat) else {
            return
        }
        let kind = AirGroupPasswordPrompt.Kind.enter(newMember: submanagerGroups.groupPasswordEntryRejoinsAsNewMember(for: chat))
        let alert = AirGroupPasswordPrompt.make(kind: kind) { [weak chat] typed in
            guard let chat = chat, !chat.isInvalidated else {
                return
            }
            do {
                try submanagerGroups.enterGroupPassword(typed, for: chat)
                onEntered?()
            }
            catch let error as NSError {
                handleErrorWithType(.acceptGroupInvite, error: error)
            }
        }
        if let presenter = presenter {
            presenter.present(alert, animated: true, completion: nil)
        }
        else {
            UIAlertController.presentOverVisible(alert)
        }
    }
}

extension AirGroupPasswordEntry {
    /// The refusal for the password (told once, section 4, rule 4) with Enter password where objcTox offers it; nil
    /// where it does not, and the refusal is told without it.
    static func refusal(message: String, chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) -> UIAlertController? {
        guard !chat.isInvalidated, submanagerGroups.groupOffersPasswordEntry(for: chat) else {
            return nil
        }
        let alert = UIAlertController(title: message, message: nil, preferredStyle: .alert)
        let enter = UIAlertAction(title: String(localized: "air_group_enter_password"), style: .default) { [weak chat] _ in
            guard let chat = chat else {
                return
            }
            present(on: nil, chat: chat, submanagerGroups: submanagerGroups)
        }
        alert.addAction(enter)
        alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .cancel, handler: nil))
        alert.preferredAction = enter
        return alert
    }
}

/// KHANDAQ (GRP-10, section 4, rule 9.4): while a join of the group by its ID after Enter password waits for an
/// invitation (a group by invitation only answers no request for one), what the chat says in place of the words of
/// `offline` (docs/MEMBERS.md) and what its settings say under Group password; nil while no such join waits.
enum AirGroupPasswordJoinLine {
    /// `inviterKey`: what objcTox says (nil: no join waits; "": no invitation was taken); `contactName`: the name of the
    /// contact of that key while they are one.
    static func text(inviterKey: String?, contactName: String?) -> String? {
        guard inviterKey != nil else {
            return nil
        }
        if let name = contactName, !name.isEmpty {
            return String(localized: "air_group_ask_inviter_format", NameDisplay.isolate(name))
        }
        return String(localized: "air_group_ask_member")
    }

    static func text(for chat: OCTChat, submanagerGroups: OCTSubmanagerGroups, submanagerObjects: OCTSubmanagerObjects?) -> String? {
        guard !chat.isInvalidated, let key = submanagerGroups.groupPasswordJoinInviterKey(for: chat) else {
            return nil
        }
        var name: String?
        if !key.isEmpty, let objects = submanagerObjects {
            let found = objects.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", key))
            name = found.count > 0 ? found.firstObject.displayName : nil
        }
        return text(inviterKey: key, contactName: name)
    }
}
