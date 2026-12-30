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
    /// KHANDAQ (redesign v2, C06): Who can join as the kit's option row, what the answer held means under it.
    private let privacyRow = AirOptionRow(title: String(localized: "air_new_group_privacy"), opens: true)
    private let privacyNote = AirKit.note("")
    private let listView = AirInviteListView()
    /// KHANDAQ (PRS-01): who of the contacts is online, while the sheet shows.
    private let presence: AirContactsOnline
    private let bar = UIView()
    private let createButton = AirButton(style: .ink, title: String(localized: "air_new_group_create"))
    private let whyLabel = AirKit.note("")

    /// The answers in the order the sheet lists them: open by the group key first, as a new group is
    /// unless the founder closes it.
    private static let privacyOptions: [AirGroupPrivacy] = [.openById, .inviteOnly]

    /// `inviteOnly` is the answer chosen when the sheet opens; `chosen`, the keys of the contacts chosen then;
    /// `submanagerObjects`, the profile whose contacts the candidates are: the rows follow their presence.
    init(candidates: [AirInviteCandidate], inviteOnly: Bool = false, chosen: [String] = [],
         submanagerObjects: OCTSubmanagerObjects? = nil) {
        self.candidates = candidates
        self.chosenAtStart = chosen
        self.privacy = inviteOnly ? .inviteOnly : .openById
        presence = AirContactsOnline(submanagerObjects: submanagerObjects)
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
        cancel.tintColor = KQColor.bar(.barInk, or: KQColor.ink)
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
        // KHANDAQ (redesign v2, C06): the words over the name are the field's label, not a section's heading; the field
        // says the same to VoiceOver, so the label is not read twice (AirLabelledField compares the two).
        nameField.accessibilityLabel = String(localized: "air_new_group_name")
        addSection(nil, views: [AirLabelledField(label: String(localized: "air_new_group_name"), field: nameField), nameNote])

        // Who can join, the kit's option row under no heading (as Group settings).
        privacyRow.accessibilityIdentifier = "air.newGroup.privacy"
        privacyRow.setChoices(AirNewGroupController.privacyOptions.map { option in
            AirOptionRow.Choice(title: option.title,
                                identifier: option == .inviteOnly ? "air.newGroup.privacy.inviteOnly" : "air.newGroup.privacy.open")
        }, chosen: nil)
        privacyRow.onPick = { [weak self] index in
            self?.choose(AirNewGroupController.privacyOptions[index])
        }
        privacyNote.accessibilityIdentifier = "air.newGroup.privacy.note"
        addSection(nil, rows: [privacyRow]).addArrangedSubview(privacyNote)
        updateChoice()

        // Whom to invite.
        listView.configure(candidates: candidates)
        listView.choose(keys: chosenAtStart)
        listView.onChange = { [weak self] in
            self?.updateButton()
        }
        presence.onChange = { [weak self] _ in
            guard let self = self else {
                return
            }
            self.listView.show(online: self.presence.keys, approximate: self.presence.approximate)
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

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        presence.start()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        if nameField.text.isEmpty {
            _ = nameField.textView.becomeFirstResponder()
        }
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        presence.stop()
    }

    // MARK: State

    private var cleanName: String {
        return AirGroupName.clean(nameField.text)
    }

    private func updateChoice() {
        privacyRow.choose(AirNewGroupController.privacyOptions.firstIndex(of: privacy))
        privacyNote.text = privacy.consequence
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

    /// Who can join picked in its menu.
    private func choose(_ option: AirGroupPrivacy) {
        privacy = option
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
/// pasted or read from the dossier's QR code, by the camera or from a photo (redesign v2, C02, as Android
/// 174ff36d5 and New contact), the password if the founder set one, how joining works,
/// and "Join" on a bar above the keyboard with the reason when it waits. The group is found once one of
/// its members is online; a contact of yours among them is asked for the invitation (objcTox). A key
/// of a group already on this device opens that group instead.
final class AirJoinGroupController: AirScrollController, UIAdaptivePresentationControllerDelegate {
    /// The key and the password, nil without one. Returns the words of a refusal, nil once joined.
    var onJoin: ((String, String?) -> String?)?
    var onCancel: (() -> Void)?
    /// Opens the camera; `take` gets the codes of each picture it reads until it takes them (takeCodes), and the camera
    /// closes then.
    var onScan: ((@escaping ([String]) -> Bool) -> Void)?
    /// The group of a key, when it is already on this device.
    var existingGroup: ((String) -> OCTChat?)?
    var onOpenExisting: ((OCTChat) -> Void)?

    private let keyField = AirFramedTextView(role: .monoEntry, placeholder: String(localized: "air_join_key_placeholder"), minHeight: KQSize.targetIos)
    private let keyNote = AirFieldNote(hint: String(localized: "air_join_key_hint"))
    private let openButton = AirQuietButton(title: String(localized: "air_join_open_group"))
    private let scanButton = AirButton(style: .normal, title: String(localized: "air_nc_scan"), icon: "scan")
    /// KHANDAQ (redesign v2, C02; Android 174ff36d5): the code of a group in a photo, as New contact reads a person's.
    private let photoButton = AirButton(style: .normal, title: String(localized: "air_nc_scan_photo"), icon: "image")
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
        cancel.tintColor = KQColor.bar(.barInk, or: KQColor.ink)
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
        photoButton.accessibilityIdentifier = "air.joinGroup.photo"
        photoButton.addTarget(self, action: #selector(photoTapped), for: .touchUpInside)
        photoButton.isHidden = !UIImagePickerController.isSourceTypeAvailable(.photoLibrary)
        let scanRow = AirKit.buttonRow([scanButton, photoButton], traits: traitCollection)
        keyNote.accessibilityIdentifier = "air.joinGroup.keyNote"
        addSection(String(localized: "air_group_key"), views: [keyField, keyNote, AirKit.leading(openButton), scanRow])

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
        onScan? { [weak self] codes in
            return self?.takeCodes(codes) ?? false
        }
    }

    @objc private func photoTapped() {
        view.endEditing(true)
        let picker = UIImagePickerController()
        picker.sourceType = .photoLibrary
        picker.delegate = self
        present(picker, animated: true, completion: nil)
    }

    /// KHANDAQ (parity CNT-03): the codes of one picture, by the camera or from a photo, read as docs/LINKS.md
    /// section 7 says (AirQrCodes): a group's link gives its key and a person's its ID, a bare key or ID goes in as if
    /// pasted, and the note under the field then says what it is; a link of ours that does not open says why (section
    /// 4.1). True when the codes said one of these, and the camera closes then; anything else holds no key, and the
    /// camera reads on. A key in other words is not taken out.
    @discardableResult
    func takeCodes(_ codes: [String]) -> Bool {
        let outcome = AirQrCodes.read(codes)
        if let hex = outcome.hex {
            keyField.text = AirKeyFormat.lines(hex)
            refresh()
            return true
        }
        if let message = outcome.message {
            AirToast.show(message.text, in: view)
            return true
        }
        return false
    }

    /// KHANDAQ (redesign v2, C02; Android 174ff36d5): the codes of a photo picked, read as New contact reads them, from
    /// its file when the picker gives one (AirQrCodes.photoCodes), and taken as the camera's are; a photo of nothing
    /// Join a group takes says the words of a key that is none, as Android says them, in a toast as New contact says
    /// its own.
    func takeQrPhoto(_ decoded: UIImage?, file: URL? = nil) {
        if !takeCodes(AirQrCodes.photoCodes(file: file, decoded: decoded)) {
            AirToast.show(String(localized: "air_join_key_not_key"), in: view)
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

extension AirJoinGroupController: UIImagePickerControllerDelegate, UINavigationControllerDelegate {
    func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [String: Any]) {
        picker.dismiss(animated: true) { [weak self] in
            guard let self = self else {
                return
            }
            self.takeQrPhoto(info[UIImagePickerControllerOriginalImage] as? UIImage,
                             file: info[UIImagePickerControllerImageURL] as? URL)
        }
    }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
        picker.dismiss(animated: true, completion: nil)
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

    /// The question with the field: `onJoin` gets what was typed. KHANDAQ (redesign v2, C06): from below, as the app's
    /// questions come (AirGroupPasswordSheet), not a system alert; the same as Android 830b76171.
    static func make(kind: Kind, onJoin: @escaping (String) -> Void) -> AirGroupPasswordSheet {
        return AirGroupPasswordSheet(kind: kind, onJoin: onJoin)
    }

    /// Refuses a keystroke that would take the password past 32 bytes, and turns Join on and off. It stands as the
    /// field's delegate in place of the base field (AirLineField), to which it hands the rest: the focus line and Return.
    final class FieldGuard: NSObject, UITextFieldDelegate {
        let kind: Kind
        weak var line: AirLineField?
        weak var join: AirButton?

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

        func textFieldDidBeginEditing(_ textField: UITextField) {
            line?.textFieldDidBeginEditing(textField)
        }

        func textFieldDidEndEditing(_ textField: UITextField) {
            line?.textFieldDidEndEditing(textField)
        }

        func textFieldShouldReturn(_ textField: UITextField) -> Bool {
            return line?.textFieldShouldReturn(textField) ?? false
        }

        @objc func changed(_ field: UITextField) {
            join?.isEnabled = AirGroupPasswordPrompt.canJoin(field.text ?? "", kind: kind)
        }
    }
}

/// KHANDAQ (redesign v2, C06): Join with a password and Enter password, a sheet from below on the card of the app's
/// questions (AirConfirmCardController's sheet): the title, the words of rule 6 where they belong, the base field
/// (AirLineField, secret, its eye), Join in the action colour, off while what is typed may not go, and Cancel as a link.
/// Join closes the sheet and then hands over what was typed; Cancel or a swipe only closes it. What the field takes and
/// when Join goes are AirGroupPasswordPrompt's.
final class AirGroupPasswordSheet: UIViewController {
    let kind: AirGroupPasswordPrompt.Kind
    let line = AirLineField(placeholder: String(localized: "air_group_password_if_set"), secret: true)
    let joinButton = AirButton(style: .ink, title: String(localized: "air_invite_join"))
    let cancelButton = AirQuietButton(title: String(localized: "alert_cancel"))
    private let onJoin: (String) -> Void
    private let guardian: AirGroupPasswordPrompt.FieldGuard
    private let scroll = UIScrollView()
    private let stack = AirKit.column([], spacing: KQSpace.x14)
    private var joined = false

    init(kind: AirGroupPasswordPrompt.Kind, onJoin: @escaping (String) -> Void) {
        self.kind = kind
        self.onJoin = onJoin
        guardian = AirGroupPasswordPrompt.FieldGuard(kind: kind)
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .pageSheet
        if let sheet = sheetPresentationController {
            sheet.prefersGrabberVisible = true
            sheet.preferredCornerRadius = KQRadius.sheetPhone
            if #available(iOS 16.0, *) {
                sheet.detents = [.custom { [weak self] context in
                    return min(self?.fittingHeight() ?? context.maximumDetentValue, context.maximumDetentValue)
                }]
            }
            else {
                sheet.detents = [.medium(), .large()]
            }
        }
        let field = line.field
        field.accessibilityLabel = String(localized: "group_password_header")
        field.accessibilityIdentifier = "air.groupPassword.field"
        field.returnKeyType = .join
        guardian.line = line
        guardian.join = joinButton
        field.delegate = guardian
        field.addTarget(guardian, action: #selector(AirGroupPasswordPrompt.FieldGuard.changed(_:)), for: .editingChanged)
        line.onReturn = { [weak self] in
            guard let self = self, self.joinButton.isEnabled else {
                return
            }
            self.joinTapped()
        }
        joinButton.accessibilityIdentifier = "air.groupPassword.join"
        joinButton.isEnabled = AirGroupPasswordPrompt.canJoin("", kind: kind)
        joinButton.addTarget(self, action: #selector(joinTapped), for: .touchUpInside)
        cancelButton.accessibilityIdentifier = "air.groupPassword.cancel"
        cancelButton.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    var titleText: String {
        return AirGroupPasswordPrompt.title(for: kind)
    }

    var messageText: String? {
        return AirGroupPasswordPrompt.message(for: kind)
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.bg
        view.accessibilityIdentifier = "air.groupPassword.sheet"

        let card = AirKit.card()
        let inner = AirKit.column([], spacing: KQSpace.x14)
        inner.alignment = .fill
        inner.addArrangedSubview(AirHeroView(top: nil, title: titleText, message: messageText))
        inner.addArrangedSubview(line)
        inner.addArrangedSubview(joinButton)
        let cancelRow = UIView()
        cancelRow.addSubview(cancelButton)
        cancelButton.snp.makeConstraints {
            $0.centerX.equalToSuperview()
            $0.top.bottom.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview()
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        inner.addArrangedSubview(cancelRow)
        card.addSubview(inner)
        inner.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpace.x16 + KQSpace.x2)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x16)
        }
        stack.addArrangedSubview(card)

        view.addSubview(scroll)
        scroll.alwaysBounceVertical = false
        scroll.keyboardDismissMode = .none
        scroll.snp.makeConstraints {
            $0.edges.equalTo(view.safeAreaLayoutGuide)
        }
        scroll.addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x24)
            $0.bottom.equalToSuperview().offset(-KQSpace.x16)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x16)
            $0.width.equalTo(scroll.frameLayoutGuide).offset(-2 * KQSpace.x16)
        }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        _ = line.field.becomeFirstResponder()
    }

    /// The height the sheet asks for: the card with its margins (a detent leaves out the bottom of the safe area).
    func fittingHeight() -> CGFloat {
        loadViewIfNeeded()
        let width = view.bounds.width > 0 ? view.bounds.width : UIScreen.main.bounds.width
        let size = stack.systemLayoutSizeFitting(CGSize(width: width - 2 * KQSpace.x16, height: UILayoutFittingCompressedSize.height),
                                                 withHorizontalFittingPriority: .required,
                                                 verticalFittingPriority: .fittingSizeLevel)
        return KQSpace.x24 + ceil(size.height) + KQSpace.x16
    }

    /// Join: the sheet closes, then what was typed goes, once.
    @objc func joinTapped() {
        guard !joined, AirGroupPasswordPrompt.canJoin(line.text, kind: kind) else {
            return
        }
        joined = true
        let typed = line.text
        let onJoin = self.onJoin
        guard presentingViewController != nil else {
            onJoin(typed)
            return
        }
        line.field.resignFirstResponder()
        dismiss(animated: true) {
            onJoin(typed)
        }
    }

    @objc private func cancelTapped() {
        line.field.resignFirstResponder()
        dismiss(animated: true)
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
        let sheet = AirGroupPasswordPrompt.make(kind: kind) { [weak chat] typed in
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
            presenter.present(sheet, animated: true, completion: nil)
        }
        else {
            UIAlertController.presentOverVisible(sheet)
        }
    }
}

extension AirGroupPasswordEntry {
    /// The refusal for the password (told once, section 4, rule 4) with Enter password where objcTox offers it; nil
    /// where it does not, and the refusal is told without it. KHANDAQ (redesign v2, C06): from below on the card of the
    /// app's questions (AirConfirm.card), Enter password in the action colour and Cancel, as Android 830b76171.
    static func refusal(message: String, chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) -> AirConfirmCardController? {
        guard !chat.isInvalidated, submanagerGroups.groupOffersPasswordEntry(for: chat) else {
            return nil
        }
        return AirConfirm.card(title: message, message: nil, verb: String(localized: "air_group_enter_password"),
                               style: .ink) { [weak chat] in
            guard let chat = chat else {
                return
            }
            present(on: nil, chat: chat, submanagerGroups: submanagerGroups)
        }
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
