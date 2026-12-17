// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

// Sign-in and moving a profile in (redesign stage 4, E20). Sign-in is the profile's name, the password
// field and one main button; several profiles are a list. Why it did not open stands under the field:
// a wrong password, a damaged file or no access to it, each with what to do. A profile file is read
// before it is moved in: its password, then its name and ID, then the confirmation.

/// A profile on the sign-in screen.
struct AirSignInProfile: Equatable {
    let name: String
    /// False for a profile that opens without typing: its key is in this iPhone's keychain, or its file
    /// is not encrypted yet (it gets a password or a key first).
    let needsPassword: Bool
    /// Made without a password, and its key is not in this iPhone's keychain: it came from another
    /// iPhone, or the keychain was reset. Nothing typed here opens it (stage 5).
    var keyMissing: Bool

    init(name: String, needsPassword: Bool, keyMissing: Bool = false) {
        self.name = name
        self.needsPassword = needsPassword
        self.keyMissing = keyMissing
    }

    /// KHANDAQ (05.12.2026): what VoiceOver hears as sign-in comes (design/DESIGN.md, First launch, sign-in and PIN):
    /// the name, then what the page says of the profile, as on Android and the desktop. It heard the name alone.
    var screenTitle: String {
        // The name between FSI and PDI, as every name in our words (CNT-09).
        return String(localized: "air_signin_screen_title", NameDisplay.isolate(name), pageWords)
    }

    /// What VoiceOver hears of the name after Log in, while the profile opens: the name, then "Opening the profile",
    /// the words of the button.
    var openingTitle: String {
        return String(localized: "air_signin_screen_title", NameDisplay.isolate(name),
                      String(localized: "air_signin_opening"))
    }

    /// What the page says of the profile under its name, or why Log in waits.
    var pageWords: String {
        if keyMissing {
            return String(localized: "air_signin_key_missing")
        }
        return String(localized: needsPassword ? "air_signin_enter_password" : "air_signin_no_password")
    }

    /// What the row of the profile says under its name.
    var detail: String? {
        if keyMissing {
            return String(localized: "air_signin_key_missing_short")
        }
        return needsPassword ? nil : String(localized: "air_signin_no_password_short")
    }
}

// MARK: - Sign-in

final class AirSignInController: AirStepController, UIContextMenuInteractionDelegate {
    var onSignIn: ((AirSignInProfile, String?) -> Void)?
    var onCreateProfile: (() -> Void)?
    var onMoveProfile: (() -> Void)?
    var onDeleteProfile: ((AirSignInProfile) -> Void)?
    /// Says words to VoiceOver; the tests write them down instead.
    var announce: (String) -> Void = { text in
        UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, text)
    }

    private var profiles: [AirSignInProfile]
    private var selected: Int
    /// The profile's name as the title, in a field that cannot be edited: the username half of the form,
    /// so a password manager pairs the saved password with this profile (#4).
    private let nameField = UITextField()
    /// KHANDAQ (redesign v2, C01 `password`): the profile's initials on its tile over the name: no photo can be read
    /// before the profile opens.
    private let tile = AirTileView(side: KQSize.signinPortrait, initialsFont: KQFont.font(.display),
                                   cornerRadius: KQSize.signinPortrait * KQRatio.avatarCorner)
    private let passwordField = AirLineField(placeholder: String(localized: "air_first_password_placeholder"), secret: true)
    private let note = AirFieldNote(hint: nil)
    private let forgotButton = AirQuietButton(title: String(localized: "air_signin_forgot"))
    /// KHANDAQ (redesign v2): the ways on as rows of the kit's card "Profiles on this device", under the profiles.
    private let createRow = AirSettingRow(title: String(localized: "air_signin_create"), icon: "user-plus")
    private let moveRow = AirSettingRow(title: String(localized: "air_first_move_profile"), icon: "arrow-left-right")
    /// A profile whose key is gone: how to bring it here, and its removal (stage 5).
    private let keyMissingNote = AirKit.note(String(localized: "air_signin_key_missing_note"))
    private let deleteRow = AirSettingRow(title: String(localized: "air_signin_delete"), opens: false, danger: true, icon: "trash-2")
    private var rows: [AirChoiceRow] = []
    private var passwordBox: UIStackView!

    init(profiles: [AirSignInProfile], selected: Int) {
        self.profiles = profiles
        self.selected = profiles.indices.contains(selected) ? selected : 0
        super.init(title: "", body: nil, mainTitle: String(localized: "air_signin_go"))
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    var selectedProfile: AirSignInProfile? {
        return profiles.indices.contains(selected) ? profiles[selected] : nil
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.signin.screen"

        titleLabel.isHidden = true
        nameField.font = KQFont.font(.display)
        nameField.adjustsFontForContentSizeCategory = true
        nameField.textColor = KQColor.ink
        // KHANDAQ (redesign v2): the name in the middle under its tile, as the kit's hero; a text field would align
        // "natural" text by its script, the middle holds in every language.
        nameField.textAlignment = .center
        nameField.textContentType = .username
        nameField.isUserInteractionEnabled = false
        nameField.accessibilityTraits = UIAccessibilityTraitHeader
        nameField.accessibilityIdentifier = "air.signin.name"
        tile.accessibilityIdentifier = "air.signin.tile"
        setHeroTop(tile)
        header.insertArrangedSubview(nameField, at: 1)

        passwordField.field.accessibilityIdentifier = "air.signin.password"
        passwordField.field.textContentType = .password
        passwordField.field.returnKeyType = .go
        passwordField.onChange = { [weak self] in
            self?.note.clear()
            self?.update()
        }
        passwordField.onReturn = { [weak self] in
            self?.mainTapped()
        }
        forgotButton.accessibilityIdentifier = "air.signin.forgot"
        forgotButton.addTarget(self, action: #selector(forgotTapped), for: .touchUpInside)
        let forgotRow = AirKit.centred(forgotButton)
        let passwordGroup = AirLabelledField(label: String(localized: "air_first_password_placeholder"), field: passwordField)
        passwordBox = AirKit.column([passwordGroup, note, forgotRow], spacing: KQSpace.x6)
        column.addArrangedSubview(passwordBox)
        keyMissingNote.accessibilityIdentifier = "air.signin.keyMissing.note"
        keyMissingNote.textAlignment = .center
        column.addArrangedSubview(keyMissingNote)

        if profiles.count > 1 {
            rows = profiles.enumerated().map { index, profile in
                let row = AirChoiceRow(title: profile.name, detail: profile.detail)
                row.accessibilityIdentifier = "air.signin.profile.\(index)"
                row.addTarget(self, action: #selector(profileTapped(_:)), for: .touchUpInside)
                row.addInteraction(UIContextMenuInteraction(delegate: self))
                return row
            }
        }

        createRow.accessibilityIdentifier = "air.signin.create"
        createRow.addTarget(self, action: #selector(createTapped), for: .touchUpInside)
        moveRow.accessibilityIdentifier = "air.signin.move"
        moveRow.addTarget(self, action: #selector(moveTapped), for: .touchUpInside)
        deleteRow.accessibilityIdentifier = "air.signin.delete"
        deleteRow.addTarget(self, action: #selector(deleteTapped), for: .touchUpInside)
        // KHANDAQ (redesign v2): the kit's card at the bottom of the page: the profiles here when there are several,
        // then the ways on (a new profile, moving one in; removing the one whose key is gone).
        let cardRows: [UIView] = rows + [createRow, moveRow, deleteRow]
        let list = AirKit.column(cardRows, spacing: 0)
        AirKit.addRowHairlines(cardRows)
        let card = AirKit.card()
        card.addSubview(list)
        list.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        var section: [UIView] = [AirKit.heading(String(localized: "air_signin_profiles")), card]
        if !rows.isEmpty {
            section.append(AirKit.note(String(localized: "air_signin_profiles_note")))
        }
        addBottomViews([AirKit.column(section, spacing: KQSpace.x8)])
        applySelection()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        if selectedProfile?.needsPassword == true, passwordField.text.isEmpty {
            passwordField.field.becomeFirstResponder()
        }
        // VoiceOver starts at the name, which says what the page says of the profile (screenTitle); the keyboard stays
        // in the password field.
        UIAccessibilityPostNotification(UIAccessibilityScreenChangedNotification, nameField)
    }

    /// Opening the profile: the button says so and the form takes no input. The name says it to VoiceOver too, and it
    /// is said once as Log in starts it (VoiceOver stays on the button, whose new words it does not read); a profile
    /// that did not open gives the name the page's words back.
    func setBusy(_ busy: Bool) {
        let starts = busy && !mainButton.isBusy
        mainButton.setBusy(busy ? String(localized: "air_signin_opening") : nil)
        if let profile = selectedProfile {
            nameField.accessibilityLabel = busy ? profile.openingTitle : profile.screenTitle
        }
        if starts {
            announce(String(localized: "air_signin_opening"))
        }
        passwordField.isUserInteractionEnabled = !busy
        for row in rows {
            row.isEnabled = !busy
        }
        for control in [forgotButton, createRow, moveRow, deleteRow] as [UIControl] {
            control.isEnabled = !busy
        }
    }

    /// The keychain has no key for the profile chosen: the page says so and offers the ways on, instead
    /// of an error that would come back with every try.
    func showKeyMissing() {
        setBusy(false)
        guard profiles.indices.contains(selected), !profiles[selected].keyMissing else {
            return
        }
        profiles[selected].keyMissing = true
        if rows.indices.contains(selected) {
            rows[selected].setDetail(profiles[selected].detail)
        }
        applySelection()
        // The name says the new words of the page (screenTitle).
        UIAccessibilityPostNotification(UIAccessibilityLayoutChangedNotification, nameField)
    }

    /// Why the profile did not open, under the field; a wrong password also shakes it once.
    func showFailure(_ failure: ProfileOpenFailure) {
        setBusy(false)
        note.onDetails = failure.details.map { code in
            { UIAlertController.showDetails(code) }
        }
        note.showError(failure.text, details: failure.details != nil)
        passwordField.hasError = selectedProfile?.needsPassword == true
        if failure == .wrongPassword {
            passwordField.shake()
            passwordField.field.becomeFirstResponder()
            passwordField.field.selectAll(nil)
        }
    }

    private func applySelection() {
        guard let profile = selectedProfile else {
            return
        }
        nameField.text = profile.name
        nameField.accessibilityLabel = profile.screenTitle
        tile.configure(style: .me(initials: AirInitials.from(profile.name)), photo: nil)
        for (index, row) in rows.enumerated() {
            row.isSelected = index == selected
        }
        passwordField.text = ""
        passwordField.hasError = false
        note.clear()
        passwordBox.isHidden = !profile.needsPassword || profile.keyMissing
        if profile.keyMissing {
            // Said as it is, with the ways on: moving the profile in is the main one, a new profile and
            // removing this one stand under it. Log in would only fail again.
            bodyLabel.text = String(localized: "air_signin_key_missing")
        }
        else {
            bodyLabel.text = profile.needsPassword ? nil : String(localized: "air_signin_no_password")
        }
        bodyLabel.isHidden = (bodyLabel.text ?? "").isEmpty
        keyMissingNote.isHidden = !profile.keyMissing
        moveRow.isHidden = profile.keyMissing
        deleteRow.isHidden = !profile.keyMissing
        mainButton.setTitle(String(localized: profile.keyMissing ? "air_signin_key_missing_move" : "air_signin_go"))
        update()
    }

    private func update() {
        let waiting = selectedProfile?.needsPassword == true && passwordField.text.isEmpty
        setWaiting(waiting ? String(localized: "air_signin_enter_password") : nil)
    }

    override func mainTapped() {
        guard let profile = selectedProfile else {
            return
        }
        if profile.keyMissing {
            moveTapped()
            return
        }
        if profile.needsPassword, passwordField.text.isEmpty {
            update()
            return
        }
        onSignIn?(profile, profile.needsPassword ? passwordField.text : nil)
    }

    @objc private func profileTapped(_ row: AirChoiceRow) {
        guard let index = rows.firstIndex(where: { $0 === row }), index != selected else {
            return
        }
        selected = index
        applySelection()
        if selectedProfile?.needsPassword == true {
            passwordField.field.becomeFirstResponder()
        }
        else {
            view.endEditing(true)
        }
    }

    @objc private func createTapped() {
        leaveWithoutSigningIn()
        onCreateProfile?()
    }

    @objc private func moveTapped() {
        leaveWithoutSigningIn()
        onMoveProfile?()
    }

    /// The page is left for another way in: a typed password goes with it, so the system does not
    /// offer to save a password that did not open the profile.
    private func leaveWithoutSigningIn() {
        view.endEditing(true)
        if !passwordField.text.isEmpty {
            passwordField.text = ""
            passwordField.hasError = false
            note.clear()
            update()
        }
    }

    /// A password cannot be recovered: what can be done instead, said before anything is done.
    @objc private func forgotTapped() {
        guard let profile = selectedProfile else {
            return
        }
        view.endEditing(true)
        let sheet = UIAlertController(title: String(localized: "air_signin_forgot_title"),
                                      message: String(localized: "air_signin_forgot_message"),
                                      preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: String(localized: "air_signin_create"), style: .default) { [weak self] _ in
            self?.leaveWithoutSigningIn()
            self?.onCreateProfile?()
        })
        sheet.addAction(UIAlertAction(title: String(localized: "air_signin_delete"), style: .destructive) { [weak self] _ in
            self?.confirmDelete(profile)
        })
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        AirConfirm.place(sheet, at: forgotButton, rect: forgotButton.bounds)
        present(sheet, animated: true, completion: nil)
    }

    /// Removing a profile whose key is gone: confirmed with what goes with it, as from Forgot.
    @objc private func deleteTapped() {
        guard let profile = selectedProfile else {
            return
        }
        confirmDelete(profile, from: deleteRow)
    }

    /// KHANDAQ (redesign v2, C10 removeProfile): the kit's confirmation card, the profile's initials on its face (its
    /// photo cannot be read before it opens). `source` is kept for the callers; the card comes from below everywhere.
    private func confirmDelete(_ profile: AirSignInProfile, from source: UIView? = nil) {
        let card = AirConfirm.card(title: String(localized: "air_you_delete_title"),
                                   message: String(localized: "air_you_delete_message_format", NameDisplay.isolate(profile.name)),
                                   verb: String(localized: "air_you_delete_action"),
                                   verbIcon: "trash-2",
                                   face: AirConfirm.ownFace(name: profile.name, photo: nil)) { [weak self] in
            self?.leaveWithoutSigningIn()
            self?.onDeleteProfile?(profile)
        }
        present(card, animated: true, completion: nil)
    }

    // MARK: UIContextMenuInteractionDelegate

    func contextMenuInteraction(_ interaction: UIContextMenuInteraction, configurationForMenuAtLocation location: CGPoint) -> UIContextMenuConfiguration? {
        guard let row = interaction.view as? AirChoiceRow,
              let index = rows.firstIndex(where: { $0 === row }),
              !mainButton.isBusy else {
            return nil
        }
        let profile = profiles[index]
        return UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { [weak self] _ in
            let delete = UIAction(title: String(localized: "air_signin_delete_short"), attributes: .destructive) { _ in
                self?.confirmDelete(profile)
            }
            return UIMenu(title: profile.name, children: [delete])
        }
    }
}

extension AirConfirm {
    /// The side of a person's face on the kit's confirmation card.
    static let faceSide: CGFloat = KQSize.avatarLarge - KQSpace.x14

    /// KHANDAQ (redesign v2, C10 removeProfile): the profile's own face on the card of Delete: its photo, or its
    /// initials on the tile of your own profile. Silent: the title and the words say whose profile it is.
    static func ownFace(name: String, photo: UIImage?) -> AirTileView {
        let face = AirTileView(side: faceSide, initialsFont: KQFont.font(.display),
                               cornerRadius: faceSide * KQRatio.avatarCorner)
        face.configure(style: .me(initials: AirInitials.from(NameDisplay.own(name))), photo: photo)
        face.accessibilityIdentifier = "air.confirm.face"
        return face
    }
}

// MARK: - Moving a profile in

/// An encrypted profile file: its name, and the password it was saved with.
///
/// KHANDAQ (redesign v2, C01 `transfer`): the kit's page: Move a profile in the bar, the transfer tile over the title,
/// the file in a card of its own, what the password is (a .tox file), the field under its label, and Choose another
/// file as a link under it.
final class AirImportPasswordController: AirStepController {
    var onRead: ((String) -> Void)?
    /// KHANDAQ (redesign v2): Choose another file, as on the pages after this one.
    var onOtherFile: (() -> Void)?

    private let passwordField: AirLineField
    private let note = AirFieldNote(hint: nil)
    private let otherButton = AirQuietButton(title: String(localized: "air_import_other_file"))
    /// KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md section 8, W18 to W20): the password of an encrypted backup.
    private let backup: Bool
    private let fileName: String

    init(fileName: String, backup: Bool = false) {
        self.backup = backup
        self.fileName = fileName
        passwordField = AirLineField(placeholder: String(localized: backup ? "air_backup_password" : "air_first_password_placeholder"),
                                     secret: true)
        if backup {
            super.init(title: String(localized: "air_restore_title"), body: nil,
                       mainTitle: String(localized: "air_restore_open"))
        } else {
            super.init(title: String(localized: "import_profile"), body: nil,
                       mainTitle: String(localized: "air_first_next"))
        }
        title = String(localized: "air_import_title")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.import.password.screen"
        passwordField.field.accessibilityIdentifier = "air.import.password"
        passwordField.field.textContentType = .password
        passwordField.field.returnKeyType = .next
        passwordField.onChange = { [weak self] in
            self?.note.clear()
            self?.update()
        }
        passwordField.onReturn = { [weak self] in
            self?.mainTapped()
        }
        setHeroTop(AirHeroTile(icon: "arrow-left-right"))
        column.addArrangedSubview(AirImportFileCard(fileName: fileName))
        if !backup {
            let about = AirKit.note(String(localized: "air_import_password_body_format", NameDisplay.isolate(fileName)))
            about.accessibilityIdentifier = "air.import.password.about"
            column.addArrangedSubview(about)
        }
        let label = String(localized: backup ? "air_backup_password" : "air_first_password_placeholder")
        column.addArrangedSubview(AirKit.column([AirLabelledField(label: label, field: passwordField), note], spacing: KQSpace.x6))
        otherButton.accessibilityIdentifier = "air.import.password.other"
        otherButton.addTarget(self, action: #selector(otherTapped), for: .touchUpInside)
        column.addArrangedSubview(AirKit.centred(otherButton))
        update()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        if passwordField.text.isEmpty {
            passwordField.field.becomeFirstResponder()
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        // Back to sign-in or another file: a password that did not open the file is not offered to be saved.
        if isMovingFromParentViewController {
            passwordField.text = ""
        }
    }

    func setBusy(_ busy: Bool) {
        mainButton.setBusy(busy ? String(localized: "air_import_reading") : nil)
        passwordField.isUserInteractionEnabled = !busy
        otherButton.isEnabled = !busy
        navigationItem.hidesBackButton = busy
    }

    @objc private func otherTapped() {
        view.endEditing(true)
        // A password typed for this file is not offered to be saved.
        passwordField.text = ""
        onOtherFile?()
    }

    /// KHANDAQ (PRF-02): a backup the password opened but that cannot be restored (section 9): said under the field,
    /// with Details (the code).
    func showRefusal(_ text: String, code: String) {
        setBusy(false)
        note.onDetails = { UIAlertController.showDetails(code) }
        note.showError(text, details: true)
    }

    func showFailure(_ failure: ProfileOpenFailure) {
        setBusy(false)
        note.onDetails = failure.details.map { code in
            { UIAlertController.showDetails(code) }
        }
        let wrong = String(localized: backup ? "air_signin_wrong_password" : "air_import_wrong_password")
        note.showError(failure == .wrongPassword ? wrong : failure.text, details: failure.details != nil)
        passwordField.hasError = true
        if failure == .wrongPassword {
            passwordField.shake()
            passwordField.field.becomeFirstResponder()
            passwordField.field.selectAll(nil)
        }
    }

    private func update() {
        setWaiting(passwordField.text.isEmpty ? String(localized: "air_signin_enter_password") : nil)
    }

    override func mainTapped() {
        guard !passwordField.text.isEmpty else {
            update()
            return
        }
        view.endEditing(true)
        onRead?(passwordField.text)
    }
}

/// What the file holds, before it is moved in: the name and the ID.
///
/// KHANDAQ (redesign v2, C01 `transferPreview`): the kit's page: the question in the bar, the profile's initials on
/// its tile with the name under it as the title (no photo can be read from the file), the line under it, the ID in
/// the kit's ID card, and Choose another file as a link.
final class AirImportPreviewController: AirStepController {
    var onConfirm: (() -> Void)?
    var onOtherFile: (() -> Void)?

    private let preview: ProfileFilePreview
    let idCard: AirIdCard
    private let note = AirFieldNote(hint: nil)
    private let otherButton = AirQuietButton(title: String(localized: "air_import_other_file"))

    /// `mainTitle`: "Move the profile here", or "Next" when the password comes after. KHANDAQ (PRF-02): a backup gives
    /// its own title and line (W21, W22, W24).
    init(preview: ProfileFilePreview, mainTitle: String, title: String? = nil, body: String? = nil) {
        self.preview = preview
        idCard = AirIdCard(title: String(localized: "my_tox_id"), key: preview.address)
        super.init(title: preview.name.isEmpty ? String(localized: "air_import_no_name") : preview.name,
                   body: body ?? String(localized: "air_import_preview_body"),
                   mainTitle: mainTitle)
        self.title = title ?? String(localized: "air_import_preview_title")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.import.preview.screen"
        let tile = AirTileView(side: KQSize.avatarLarge, initialsFont: KQFont.font(.display),
                               cornerRadius: KQSize.avatarLarge * KQRatio.avatarCorner)
        tile.configure(style: .me(initials: AirInitials.from(preview.name.isEmpty ? String(localized: "air_import_no_name") : preview.name)),
                       photo: nil)
        setHeroTop(tile)
        // The name is the title of the hero; VoiceOver hears it as the name of the file's profile.
        titleLabel.accessibilityLabel = String(localized: "air_import_name")
        titleLabel.accessibilityValue = titleLabel.text
        titleLabel.accessibilityIdentifier = "air.import.preview.name"
        idCard.accessibilityIdentifier = "air.import.preview.id"
        otherButton.accessibilityIdentifier = "air.import.other"
        otherButton.addTarget(self, action: #selector(otherTapped), for: .touchUpInside)
        column.addArrangedSubview(idCard)
        column.addArrangedSubview(AirKit.column([note, AirKit.centred(otherButton)], spacing: KQSpace.x4))
    }

    func setBusy(_ busy: Bool) {
        mainButton.setBusy(busy ? String(localized: "air_import_moving") : nil)
        otherButton.isEnabled = !busy
        navigationItem.hidesBackButton = busy
    }

    func showFailure(_ failure: ProfileOpenFailure) {
        setBusy(false)
        note.onDetails = failure.details.map { code in
            { UIAlertController.showDetails(code) }
        }
        note.showError(failure.text, details: failure.details != nil)
    }

    override func mainTapped() {
        onConfirm?()
    }

    @objc private func otherTapped() {
        onOtherFile?()
    }
}

/// A file that cannot be moved in: what is wrong with it, and another file.
final class AirImportProblemController: AirStepController {
    var onOtherFile: (() -> Void)?

    private let details: String?
    private let note = AirFieldNote(hint: nil)
    private let problem: String

    init(problem: String, details: String?) {
        self.problem = problem
        self.details = details
        super.init(title: String(localized: "air_import_title"), body: nil, mainTitle: String(localized: "air_import_other_file"))
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.import.problem.screen"
        // KHANDAQ (redesign v2, C01): the transfer tile over the title, as on the page of the file's password.
        setHeroTop(AirHeroTile(icon: "arrow-left-right"))
        column.addArrangedSubview(note)
        note.onDetails = details.map { code in
            { UIAlertController.showDetails(code) }
        }
        note.showError(problem, details: details != nil)
    }

    override func mainTapped() {
        onOtherFile?()
    }
}

/// KHANDAQ (redesign v2, C01 `transfer`): the file being moved in, in a card of the kit: the locked file's glyph and
/// its name, left to right inside its own run whatever the language. One element for VoiceOver: the name.
final class AirImportFileCard: UIView {
    let nameLabel = AirKit.label(.body, color: KQColor.ink, lines: 0)

    init(fileName: String) {
        super.init(frame: .zero)
        accessibilityIdentifier = "air.import.file"
        isAccessibilityElement = true
        accessibilityLabel = fileName
        let card = AirKit.card()
        addSubview(card)
        card.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        let glyph = UIImageView(image: AirIcon.image("file-lock-2"))
        glyph.tintColor = KQColor.accent
        glyph.contentMode = .scaleAspectFit
        glyph.snp.makeConstraints {
            $0.size.equalTo(KQSize.icon + KQSpace.x6)
        }
        glyph.setContentHuggingPriority(.required, for: .horizontal)
        nameLabel.text = NameDisplay.isolate(fileName)
        let row = UIStackView(arrangedSubviews: [glyph, nameLabel])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = KQSpace.x12
        card.addSubview(row)
        row.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpace.x16)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x16)
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}
