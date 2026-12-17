// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

// KHANDAQ (PRF-02, 12.12.2026, docs/PROFILE-BACKUP.md section 8, W5 to W14): the sheet of an encrypted backup under
// Export profile: its password twice under the rule of every new password (AirNewPassword), Include files (on, with the
// size of the files on this device) and Include my photos (off, shown only while a photo of a wallpaper is here), and
// Choose where to save, which says Creating an encrypted backup while the file is written.

final class AirBackupController: AirStepController {
    /// The password and the choice, once the password follows the rule.
    var onMake: ((String, ProfileBackupExport.Choice) -> Void)?

    private let passwordField = AirLineField(placeholder: String(localized: "air_backup_password"), secret: true)
    private let repeatField = AirLineField(placeholder: String(localized: "air_backup_repeat"), secret: true)
    private let note = AirFieldNote(hint: String(localized: "air_first_password_rule"))
    private var choice = ProfileBackupExport.Choice()
    private let filesBytes: Int64
    private let photosBytes: Int64
    private var rows: UIStackView!

    /// `photosBytes` 0: no photo of a wallpaper here, and no switch for them.
    init(filesBytes: Int64, photosBytes: Int64) {
        self.filesBytes = filesBytes
        self.photosBytes = photosBytes
        super.init(title: String(localized: "air_backup_title"), body: String(localized: "air_backup_warning"),
                   mainTitle: String(localized: "air_backup_choose_place"))
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.backup.screen"
        passwordField.field.accessibilityIdentifier = "air.backup.password"
        repeatField.field.accessibilityIdentifier = "air.backup.repeat"
        for field in [passwordField, repeatField] {
            AirNewPassword.prepare(field)
            field.onChange = { [weak self] in
                self?.update()
            }
        }
        passwordField.field.returnKeyType = .next
        repeatField.field.returnKeyType = .done
        passwordField.onReturn = { [weak self] in
            self?.repeatField.field.becomeFirstResponder()
        }
        repeatField.onReturn = { [weak self] in
            self?.mainTapped()
        }
        // KHANDAQ (redesign v2, C01): the kit's step page: the locked file over the title, the fields under their labels.
        setHeroTop(AirHeroTile(icon: "file-lock-2"))
        let repeatGroup = AirLabelledField(label: String(localized: "air_backup_repeat"), field: repeatField)
        let fields = AirKit.column([AirLabelledField(label: String(localized: "air_backup_password"), field: passwordField),
                                    repeatGroup, note], spacing: KQSpace.x14)
        fields.setCustomSpacing(KQSpace.x6, after: repeatGroup)
        column.addArrangedSubview(fields)

        var switches: [UIView] = []
        let files = AirSettingRow.toggle(title: String(localized: "air_backup_include_files_format",
                                                       AirByteSize.text(filesBytes)),
                                         detail: String(localized: "air_backup_include_files_note"),
                                         isOn: choice.includeFiles, identifier: "air.backup.files") { [weak self] on in
            self?.choice.includeFiles = on
        }
        switches.append(files)
        if photosBytes > 0 {
            let photos = AirSettingRow.toggle(title: String(localized: "air_backup_include_photos_format",
                                                            AirByteSize.text(photosBytes)),
                                              isOn: choice.includePhotos, identifier: "air.backup.photos") { [weak self] on in
                self?.choice.includePhotos = on
            }
            switches.append(photos)
        }
        rows = AirKit.column(switches, spacing: 0)
        // The switches in a card of the kit, a hairline between them.
        AirKit.addRowHairlines(switches)
        let plate = AirKit.card()
        plate.addSubview(rows)
        rows.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        column.addArrangedSubview(plate)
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
        if isMovingFromParentViewController {
            passwordField.text = ""
            repeatField.text = ""
        }
    }

    /// While the file is written: the button says so and nothing takes taps.
    func setBusy(_ busy: Bool) {
        mainButton.setBusy(busy ? String(localized: "air_backup_creating") : nil)
        passwordField.isUserInteractionEnabled = !busy
        repeatField.isUserInteractionEnabled = !busy
        rows.isUserInteractionEnabled = !busy
        navigationItem.hidesBackButton = busy
    }

    /// The backup was not made (W16): said under the fields.
    func showFailure(_ text: String) {
        setBusy(false)
        note.showError(text, details: false)
    }

    private var reason: String? {
        return AirNewPassword.reason(passwordField.text, repeated: repeatField.text)
    }

    private func update() {
        setWaiting(reason)
        note.clear()
    }

    override func mainTapped() {
        guard reason == nil else {
            update()
            return
        }
        view.endEditing(true)
        onMake?(passwordField.text, choice)
    }
}
