// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import LocalAuthentication

protocol AirLockSettingsControllerDelegate: class {
    func airLockSettingsSetPin(_ controller: AirLockSettingsController)
    /// Change the PIN, with the lock vault on (LockSession.vaultOn).
    func airLockSettingsChangePin(_ controller: AirLockSettingsController)
    func airLockSettingsChangeTimeout(_ controller: AirLockSettingsController)
    /// KHANDAQ (task 18, I5): Face ID or Touch ID turned on over the vault: the current PIN first.
    func airLockSettingsTurnOnBiometrics(_ controller: AirLockSettingsController)
    /// KHANDAQ (task 18, I7): level 2 of the main space on or off: the current PIN first.
    func airLockSettings(_ controller: AirLockSettingsController, levelTwo on: Bool)
    /// KHANDAQ (task 18, I11): a new recovery key, after the current PIN; and Erase everything.
    func airLockSettingsNewRecoveryKey(_ controller: AirLockSettingsController)
    func airLockSettingsErase(_ controller: AirLockSettingsController)
    /// KHANDAQ (task 18, I9; DESIGN-spaces.md 13.3): Create a second space (main space), Delete this space (second),
    /// both after the warning; the lock off in the main space, after the same warning as Create.
    func airLockSettingsCreateSpace(_ controller: AirLockSettingsController)
    func airLockSettingsDeleteSpace(_ controller: AirLockSettingsController)
    /// KHANDAQ (SEC-01; DESIGN-spaces.md 7.2, 13.3): PIN or password, the input format of the lock (main space).
    func airLockSettingsChooseFormat(_ controller: AirLockSettingsController)
}

/**
 KHANDAQ (task 18, I4; docs/DESIGN-spaces.md 13.1, 13.2, 9.7): Settings > Privacy > Lock, as on every client. The rows of
 the lock moved here from You > Password and PIN, where the profile password stays: App lock, Lock timeout with
 the list every client has (immediately, 1, 5, 15, 30 minutes, 1 hour; 1 minute for a lock turned on for the first
 time), Change the PIN with the lock vault, and Face ID or Touch ID. The note under them says that the app switcher
 shows the cover while the lock is on, during a call too.

 KHANDAQ (SEC-01, item I1; DESIGN-spaces.md 13.2, the contract of 10.12.2026): the rows in the order and the words of
 every client. App lock with its sentence under it and no heading over the group; Lock timeout; PIN or password;
 Change the PIN, or the lock password; biometrics; Open the profile only with the PIN; the note on the app switcher.
 Then New recovery key and Erase after 10 wrong tries; then the second space; then Erase everything, last. A group
 whose rows are all hidden is hidden with them.
 */
final class AirLockSettingsController: AirScrollController {
    weak var delegate: AirLockSettingsControllerDelegate?

    private weak var objects: OCTSubmanagerObjects?
    /// The lock of this phone with the profile's PIN record; a test gives one on folders of its own.
    private let makeSession: (OCTSubmanagerObjects?) -> LockSession

    private let pinSwitch = UISwitch()
    private let biometricSwitch = UISwitch()
    private let levelTwoSwitch = UISwitch()
    /// KHANDAQ (task 18, I7): Open the profile only with the PIN, with the vault.
    private(set) var levelTwoRow: AirSettingRow!
    /// KHANDAQ (task 18, I11): New recovery key, with the vault and a lock; Erase everything, always.
    private(set) var recoveryRow: AirSettingRow!
    private(set) var eraseRow: AirSettingRow!
    private(set) var timeoutRow: AirSettingRow!
    private(set) var changePinRow: AirSettingRow!
    private(set) var biometricRow: AirSettingRow?
    /// KHANDAQ (task 18, I9): the row of the lock itself (the device's: not in the second space), Create a second space
    /// (main space) and Delete this space (second space).
    private(set) var pinRow: AirSettingRow!
    private(set) var createSpaceRow: AirSettingRow!
    private(set) var deleteSpaceRow: AirSettingRow!
    /// KHANDAQ (SEC-01; DESIGN-spaces.md 6, 7.2, 13.1): PIN or password, and Erase after 10 wrong tries, the device's
    /// (not in the second space), with a lock of the vault.
    private(set) var formatRow: AirSettingRow!
    private(set) var eraseAfterTenRow: AirSettingRow!
    private let eraseAfterTenSwitch = UISwitch()
    /// The note on the app switcher under the first group, and the groups after it with their rows (13.2).
    private(set) var switcherNote: UILabel!
    /// Lock now (redesign v2, C11 `security`): the main button of the page while the lock is on, the same Lock by hand
    /// as the lock of the Air header (PinAuthorizationCoordinator.lockNow; DESIGN-spaces.md 13.1).
    private(set) var lockNowButton: AirButton!
    private(set) var lockNowSection: UIStackView!
    private(set) var groups: [(section: UIStackView, rows: [UIView])] = []

    init(objects: OCTSubmanagerObjects?,
         makeSession: @escaping (OCTSubmanagerObjects?) -> LockSession = { objects in
             LockSession.app(oldPin: ProfileOldPin(objects: objects))
         }) {
        self.objects = objects
        self.makeSession = makeSession
        super.init(nibName: nil, bundle: nil)
        hidesBottomBarWhenPushed = true
        title = String(localized: "air_security_lock")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.lock.screen"

        pinRow = makeToggleRow(title: String(localized: "air_security_pin"),
                               detail: String(localized: "air_security_pin_note"), toggle: pinSwitch,
                               identifier: "air.security.pin", action: #selector(pinChanged))
        timeoutRow = AirSettingRow(title: String(localized: "air_security_lock_timeout"))
        timeoutRow.accessibilityIdentifier = "air.security.lock"
        timeoutRow.addTarget(self, action: #selector(timeoutTapped), for: .touchUpInside)
        // KHANDAQ (redesign v2, C11 `security`): Set PIN with the kit's keypad glyph, as the mockup's Sign-in card.
        changePinRow = AirSettingRow(title: String(localized: "air_lock_change_pin"), icon: "grid-3x3")
        changePinRow.accessibilityIdentifier = "air.security.change_pin"
        changePinRow.addTarget(self, action: #selector(changePinTapped), for: .touchUpInside)
        formatRow = AirSettingRow(title: String(localized: "air_lock_format_row"))
        formatRow.accessibilityIdentifier = "air.security.format"
        formatRow.addTarget(self, action: #selector(formatTapped), for: .touchUpInside)
        var rows: [UIView] = [pinRow, timeoutRow, formatRow, changePinRow]
        if let title = AirBiometrics.toggleTitle() {
            // KHANDAQ (task 18, I5; DESIGN-spaces.md 9.1): the system's biometrics, which Khandaq never sees or keeps.
            // KHANDAQ (task 18, I9): in the second space the row takes them for it, under the warning of 9.1.
            let inSecond = OpenSpace.current != nil
            let row = makeToggleRow(title: inSecond ? String(localized: "air_space_biometric") : title,
                                    detail: String(localized: inSecond ? "air_space_biometric_warning"
                                                                       : "air_lock_biometric_note"),
                                    toggle: biometricSwitch, identifier: "air.security.biometrics",
                                    action: #selector(biometricsChanged))
            biometricRow = row
            rows.append(row)
        }
        // KHANDAQ (task 18, I7; DESIGN-spaces.md 5.6): level 2, by the person's choice.
        levelTwoRow = makeToggleRow(title: String(localized: "air_lock_level2_row"),
                                    detail: String(localized: "air_lock_level2_note"), toggle: levelTwoSwitch,
                                    identifier: "air.security.level2", action: #selector(levelTwoChanged))
        rows.append(levelTwoRow)
        // KHANDAQ (SEC-01; DESIGN-spaces.md 13.2): no heading over the first group: "PIN" is wrong for a lock that
        // takes a password, and the screen is called Lock. What App lock does stands under it.
        let section = addSection(nil, rows: rows)
        // What the lock keeps out of the app switcher (9.7), while it is set.
        switcherNote = AirKit.note(String(localized: "air_lock_switcher_note"))
        switcherNote.accessibilityIdentifier = "air.security.switcher_note"
        section.addArrangedSubview(switcherNote)
        lockNowButton = AirButton(style: .ink, title: String(localized: "air_lock_now"), icon: "lock")
        lockNowButton.accessibilityIdentifier = "air.security.lock_now"
        lockNowButton.addTarget(self, action: #selector(lockNowTapped), for: .touchUpInside)
        lockNowSection = addSection(nil, views: [lockNowButton])

        // KHANDAQ (task 18, I11; DESIGN-spaces.md 11, 13.3): the way back from a forgotten PIN, and the erase.
        recoveryRow = AirSettingRow(title: String(localized: "air_lock_new_recovery"),
                                    detail: String(localized: "air_lock_new_recovery_detail"))
        recoveryRow.accessibilityIdentifier = "air.security.recovery"
        recoveryRow.addTarget(self, action: #selector(recoveryTapped), for: .touchUpInside)
        // KHANDAQ (SEC-01; DESIGN-spaces.md 6): off by default; on, the tenth wrong try in a row erases everything.
        eraseAfterTenRow = makeToggleRow(title: String(localized: "air_lock_erase_after_ten", LockTries.eraseAfter),
                                         detail: String(localized: "air_lock_erase_after_ten_detail"),
                                         toggle: eraseAfterTenSwitch, identifier: "air.security.erase_after_ten",
                                         action: #selector(eraseAfterTenChanged))
        eraseRow = AirSettingRow(title: String(localized: "air_lock_erase"),
                                 detail: String(localized: "air_lock_erase_detail"), danger: true)
        eraseRow.accessibilityIdentifier = "air.security.erase"
        eraseRow.addTarget(self, action: #selector(eraseTapped), for: .touchUpInside)
        // KHANDAQ (task 18, I9; DESIGN-spaces.md 13.1, 13.3): the second space, made from the main one (the entry looks
        // the same whether one exists or not), deleted from itself.
        createSpaceRow = AirSettingRow(title: String(localized: "air_space_create"),
                                       detail: String(localized: "air_space_create_detail"))
        createSpaceRow.accessibilityIdentifier = "air.security.space_create"
        createSpaceRow.addTarget(self, action: #selector(createSpaceTapped), for: .touchUpInside)
        deleteSpaceRow = AirSettingRow(title: String(localized: "air_space_delete"),
                                       detail: String(localized: "air_space_delete_detail"), danger: true)
        deleteSpaceRow.accessibilityIdentifier = "air.security.space_delete"
        deleteSpaceRow.addTarget(self, action: #selector(deleteSpaceTapped), for: .touchUpInside)
        // KHANDAQ (SEC-01; DESIGN-spaces.md 13.2): what a forgotten or guessed PIN leads to; the second space; Erase
        // everything last, as every destructive row of Settings.
        groups = [[recoveryRow, eraseAfterTenRow], [createSpaceRow, deleteSpaceRow], [eraseRow]].map { rows in
            (addSection(nil, rows: rows), rows)
        }

        NotificationCenter.default.addObserver(self,
                                               selector: #selector(profileSettingsDidChange),
                                               name: .khandaqProfileSettingsDidChange,
                                               object: nil)
        refresh()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        // Back from the interval's choice.
        refresh()
    }

    // MARK: State

    func refresh() {
        // A page of a session that has ended (Log out, another profile) can still hear the settings notification of
        // the next session: its profile is gone, so there is nothing to show.
        guard let objects = objects, isViewLoaded else {
            return
        }
        let settings = objects.getProfileSettings()
        // KHANDAQ (task 18, I3): the lock is the vault, or the PIN record of the builds before it (LockSession).
        let isPinEnabled = makeSession(objects).hasLock
        pinSwitch.setOn(isPinEnabled, animated: pinSwitch.window != nil)
        // When it locks and the face or the finger mean something only with a PIN.
        timeoutRow.isHidden = !isPinEnabled
        // Changing the PIN comes with the vault (13.3), off until I11.
        changePinRow.isHidden = !(LockSession.vaultOn && isPinEnabled)
        timeoutRow.setValue(AirLockTimeoutText.title(settings.lockTimeout))
        biometricRow?.isHidden = !isPinEnabled
        // KHANDAQ (task 18, I5): over the vault, on is the Keychain item under the system's biometrics; before it, the
        // setting of the builds before.
        let biometricOn = LockSession.vaultOn ? makeSession(objects).hasBiometric : settings.useTouchID
        biometricSwitch.setOn(isPinEnabled && biometricOn, animated: biometricSwitch.window != nil)
        // Level 2 comes with the vault (14), for the profile open now.
        levelTwoRow.isHidden = !(LockSession.vaultOn && isPinEnabled && profilePath != nil)
        recoveryRow.isHidden = !(LockSession.vaultOn && isPinEnabled)
        levelTwoSwitch.setOn(isLevelTwo, animated: levelTwoSwitch.window != nil)
        // KHANDAQ (task 18, I9; DESIGN-spaces.md 13.1): the lock itself, its format and Erase everything are the
        // device's and the main space's; the second space has its own PIN, interval, recovery key and biometrics, and
        // Delete this space. Biometrics open one space at a time (9.1): each space's row says whether they open it.
        let inSecond = OpenSpace.current != nil
        let spaces = LockSession.spacesOn && LockSession.vaultOn && isPinEnabled
        pinRow.isHidden = inSecond
        eraseRow.isHidden = inSecond
        createSpaceRow.isHidden = !(spaces && !inSecond)
        deleteSpaceRow.isHidden = !(spaces && inSecond)
        if LockSession.spacesOn && LockSession.vaultOn {
            let target = SpaceBiometrics.targetIsSecond
            biometricSwitch.setOn(isPinEnabled && makeSession(objects).hasBiometric && target == inSecond,
                                  animated: biometricSwitch.window != nil)
        }
        // KHANDAQ (SEC-01; DESIGN-spaces.md 7.2, 13.1): the format of a lock of the vault and erasing after ten are the
        // device's; the PIN of the builds before has no format to make again (14). The change of the PIN or of the
        // lock password follows the format.
        let format = vaultFormat(isPinEnabled: isPinEnabled)
        formatRow.isHidden = format == nil || inSecond
        formatRow.setValue(format.map { AirLockFormatText.name($0) })
        eraseAfterTenRow.isHidden = format == nil || inSecond
        eraseAfterTenSwitch.setOn(LockEraseAfterTen.isOn, animated: eraseAfterTenSwitch.window != nil)
        changePinRow.setTitle(String(localized: format == LockVault.formatPassword ? "air_lock_change_password"
                                                                                   : "air_lock_change_pin"))
        switcherNote.isHidden = !isPinEnabled
        lockNowSection.isHidden = !isPinEnabled
        for group in groups {
            group.section.isHidden = group.rows.allSatisfy { $0.isHidden }
        }
    }

    /// The input format of the lock in force when it is a vault, read from its header; nil without one.
    private func vaultFormat(isPinEnabled: Bool) -> UInt8? {
        guard LockSession.vaultOn, isPinEnabled, let vault = makeSession(objects).vault() else {
            return nil
        }
        return LockVault.readHeader(vault)?.format
    }

    /// The folder of the profile open now.
    var profilePath: String? {
        return UserDefaultsManager().lastActiveProfile.map { ProfileManager().pathForProfileWithName($0) }
    }

    /// The profile open now is at level 2: its marker, and key.bin beside the vault.
    var isLevelTwo: Bool {
        guard let path = profilePath else {
            return false
        }
        return makeSession(objects).levelTwo && LockLevelTwo.isOn(profilePath: path)
    }

    @objc private func levelTwoChanged() {
        guard LockSession.vaultOn else {
            return
        }
        if levelTwoSwitch.isOn {
            // What a forgotten PIN costs, said first (5.6).
            let sheet = AirConfirm.sheet(title: String(localized: "air_lock_level2_question"),
                                         message: String(localized: "air_lock_level2_warning"),
                                         verb: String(localized: "air_lock_level2_verb"), style: .default,
                                         source: levelTwoRow) { [weak self] in
                guard let self = self else {
                    return
                }
                self.delegate?.airLockSettings(self, levelTwo: true)
            }
            present(sheet, animated: true) { [weak self] in
                self?.refresh()
            }
            return
        }
        delegate?.airLockSettings(self, levelTwo: false)
        refresh()
    }

    @objc private func profileSettingsDidChange() {
        refresh()
    }

    private func notifyProfileSettingsDidChange() {
        refresh()
        NotificationCenter.default.post(name: .khandaqProfileSettingsDidChange, object: nil)
    }

    private func makeToggleRow(title: String, detail: String?, toggle: UISwitch, identifier: String,
                               action: Selector) -> AirSettingRow {
        let row = AirSettingRow(title: title, detail: detail, opens: false)
        toggle.onTintColor = KQColor.switchOn
        toggle.accessibilityIdentifier = identifier
        toggle.accessibilityLabel = title
        toggle.accessibilityHint = detail
        toggle.addTarget(self, action: action, for: .valueChanged)
        row.setAccessory(toggle)
        return row
    }

    // MARK: The PIN

    @objc private func pinChanged() {
        guard objects != nil else {
            return
        }
        if pinSwitch.isOn {
            // The switch shows on while the PIN is set on its sheet; the settings notification puts it back when the
            // sheet is closed without one.
            delegate?.airLockSettingsSetPin(self)
            return
        }
        if isLevelTwo {
            // KHANDAQ (task 18, I7): the lock holds the only way into the profile; level 2 goes first.
            pinSwitch.setOn(true, animated: true)
            let sheet = AirConfirm.sheet(title: String(localized: "air_lock_level2_first_question"),
                                         message: String(localized: "air_lock_level2_first_note"),
                                         verb: String(localized: "air_lock_level2_off_verb"), style: .default,
                                         source: pinSwitch) { [weak self] in
                guard let self = self else {
                    return
                }
                self.delegate?.airLockSettings(self, levelTwo: false)
            }
            present(sheet, animated: true, completion: nil)
            return
        }
        if LockSession.spacesOn && LockSession.vaultOn {
            // KHANDAQ (task 18, I9; DESIGN-spaces.md 13.3): turning the lock off erases any second space; the warning
            // says so every time, whether one exists or not.
            pinSwitch.setOn(true, animated: true)
            let sheet = AirConfirm.sheet(title: String(localized: "air_space_lock_off_question"),
                                         message: String(localized: "air_space_replace_warning"),
                                         verb: String(localized: "air_space_lock_off_verb"), source: pinSwitch) {
                [weak self] in
                self?.removeLock()
            }
            present(sheet, animated: true, completion: nil)
            return
        }
        removeLock()
    }

    /// KHANDAQ (task 18, I3): the lock taken away: the vault and its key (with the vault on), the wrong tries. KHANDAQ
    /// (task 18, I9): with spaces, every second space's folder with it, and biometrics back with the main space.
    private func removeLock() {
        guard let objects = objects else {
            return
        }
        makeSession(nil).remove()
        if LockSession.spacesOn {
            SpaceFolders.app.removeAll()
            SpaceBiometrics.targetIsSecond = false
        }
        let settings = objects.getProfileSettings()
        settings.unlockPinCode = nil
        settings.useTouchID = false
        objects.saveProfileSettings(settings)
        notifyProfileSettingsDidChange()
    }

    @objc private func recoveryTapped() {
        delegate?.airLockSettingsNewRecoveryKey(self)
    }

    /// KHANDAQ (task 18, I9; DESIGN-spaces.md 13.3): the warning, shown every time, says what will be erased and not
    /// whether anything is there.
    @objc private func createSpaceTapped() {
        let sheet = AirConfirm.sheet(title: String(localized: "air_space_create"),
                                     message: String(localized: "air_space_replace_warning"),
                                     verb: String(localized: "air_space_create_verb"), style: .default,
                                     source: createSpaceRow) { [weak self] in
            guard let self = self else {
                return
            }
            self.delegate?.airLockSettingsCreateSpace(self)
        }
        present(sheet, animated: true, completion: nil)
    }

    @objc private func deleteSpaceTapped() {
        let sheet = AirConfirm.sheet(title: String(localized: "air_space_delete"),
                                     message: String(localized: "air_space_delete_warning"),
                                     verb: String(localized: "air_space_delete_verb"), source: deleteSpaceRow) {
            [weak self] in
            guard let self = self else {
                return
            }
            self.delegate?.airLockSettingsDeleteSpace(self)
        }
        present(sheet, animated: true, completion: nil)
    }

    /// The lock comes now, as from the lock of the Air header; nothing happens without a lock (PinAuthorizationCoordinator).
    @objc private func lockNowTapped() {
        NotificationCenter.default.post(name: .khandaqLockNow, object: nil)
    }

    @objc private func eraseTapped() {
        delegate?.airLockSettingsErase(self)
    }

    @objc private func timeoutTapped() {
        delegate?.airLockSettingsChangeTimeout(self)
    }

    @objc private func changePinTapped() {
        delegate?.airLockSettingsChangePin(self)
    }

    @objc private func formatTapped() {
        delegate?.airLockSettingsChooseFormat(self)
    }

    /// KHANDAQ (SEC-01; DESIGN-spaces.md 6): the device's setting, read by the lock at every try.
    @objc private func eraseAfterTenChanged() {
        LockEraseAfterTen.isOn = eraseAfterTenSwitch.isOn
    }

    @objc private func biometricsChanged() {
        guard let objects = objects else {
            return
        }
        let settings = objects.getProfileSettings()
        guard makeSession(objects).hasLock else {
            notifyProfileSettingsDidChange()
            return
        }
        if LockSession.vaultOn {
            // KHANDAQ (task 18, I5; DESIGN-spaces.md 9.1): the copy of the main slot under the system's biometrics,
            // written after the current PIN; off, it goes.
            if biometricSwitch.isOn, OpenSpace.current != nil {
                // KHANDAQ (task 18, I9; DESIGN-spaces.md 9.1): the warning, before the target moves to this space.
                biometricSwitch.setOn(false, animated: true)
                let sheet = AirConfirm.sheet(title: String(localized: "air_space_biometric"),
                                             message: String(localized: "air_space_biometric_warning"),
                                             verb: String(localized: "air_space_biometric_verb"), style: .default,
                                             source: biometricSwitch) { [weak self] in
                    guard let self = self else {
                        return
                    }
                    self.delegate?.airLockSettingsTurnOnBiometrics(self)
                }
                present(sheet, animated: true, completion: nil)
            } else if biometricSwitch.isOn {
                delegate?.airLockSettingsTurnOnBiometrics(self)
            } else {
                makeSession(objects).dropBiometrics()
                SpaceBiometrics.targetIsSecond = false
                notifyProfileSettingsDidChange()
            }
            return
        }
        guard biometricSwitch.isOn else {
            settings.useTouchID = false
            objects.saveProfileSettings(settings)
            notifyProfileSettingsDidChange()
            return
        }
        let context = LAContext()
        var error: NSError?
        guard context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: &error) else {
            presentNotice(String(localized: "pin_biometrics_unavailable"))
            notifyProfileSettingsDidChange()
            return
        }
        context.evaluatePolicy(.deviceOwnerAuthenticationWithBiometrics,
                               localizedReason: String(localized: "air_security_biometrics_note")) { [weak self] success, evaluateError in
            DispatchQueue.main.async {
                guard let self = self, let objects = self.objects else {
                    return
                }
                let settings = objects.getProfileSettings()
                settings.useTouchID = success
                objects.saveProfileSettings(settings)
                let cancelled = [LAError.userCancel, .systemCancel, .appCancel].map { $0.rawValue }
                if !success, let code = (evaluateError as NSError?)?.code, !cancelled.contains(code) {
                    self.presentNotice(String(localized: "pin_biometrics_failed"))
                }
                self.notifyProfileSettingsDidChange()
            }
        }
    }

    private func presentNotice(_ message: String) {
        let alert = UIAlertController(title: nil, message: message, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .default, handler: nil))
        present(alert, animated: true, completion: nil)
    }
}

/**
 KHANDAQ (task 18, I4): the sheets of Settings > Privacy > Lock, which You > Password and PIN opened before: Set PIN and
 its repetition, Change the PIN (the current one at the lock, then a new one), and the choice of the interval.
 */
final class AirLockSettingsFlow: NSObject, UIAdaptivePresentationControllerDelegate {
    private let theme: Theme
    private weak var objects: OCTSubmanagerObjects?
    private weak var navigationController: UINavigationController?

    /// KHANDAQ (task 18, I3): in a change of the PIN, the main space the current PIN opened; nil while a PIN is set.
    private var changing: LockVault.Slot?
    /// KHANDAQ (task 18, I5): the current PIN is asked to turn on Face ID or Touch ID, not to change the PIN.
    private var bindingBiometrics = false
    /// KHANDAQ (task 18, I7): the current PIN is asked to move level 2 on (true) or off (false).
    private var movingLevel: Bool?
    /// KHANDAQ (task 18, I11): the current PIN is asked for a new recovery key, until one is written: a write refused
    /// asks the PIN in force again for the key (DESIGN-spaces.md 11).
    private var renewingRecovery = false
    /// KHANDAQ (task 18, I9): the current PIN is asked to create a second space (then its own PIN is chosen), or to
    /// delete the open second space.
    private var creatingSpace = false
    private var deletingSpace = false
    /// KHANDAQ (SEC-01; DESIGN-spaces.md 7.2, 13.3): the input format the lock moves to once the PIN in force opened
    /// it; nil when the format stays.
    private var changingFormat: UInt8?

    /// The lock of this phone with the profile's PIN record; a test gives one on folders of its own.
    private let makeSession: (OCTSubmanagerObjects?) -> LockSession
    /// KHANDAQ (SEC-01; DESIGN-spaces.md 6): the erase the tenth wrong try in a row begins here with erasing on, and
    /// what follows once the lock is gone (the running session leaves to erase the rest); a test gives its own.
    var lockErase: () -> LockErase = { LockErase.app }
    var erased: () -> Void = {
        NotificationCenter.default.post(name: .khandaqEraseEverything, object: nil)
    }

    init(theme: Theme, objects: OCTSubmanagerObjects?, navigationController: UINavigationController,
         makeSession: @escaping (OCTSubmanagerObjects?) -> LockSession = { objects in
             LockSession.app(oldPin: ProfileOldPin(objects: objects))
         }) {
        self.theme = theme
        self.objects = objects
        self.navigationController = navigationController
        self.makeSession = makeSession
        super.init()
    }

    /// The Lock screen, with this flow behind its rows.
    func makeController() -> AirLockSettingsController {
        let controller = AirLockSettingsController(objects: objects, makeSession: makeSession)
        controller.delegate = self
        return controller
    }

    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        changing = nil
        bindingBiometrics = false
        movingLevel = nil
        renewingRecovery = false
        creatingSpace = false
        deletingSpace = false
        changingFormat = nil
        NotificationCenter.default.post(name: .khandaqProfileSettingsDidChange, object: nil)
    }

    private func presentSheet(_ controller: EnterPinController) {
        let toPresent = PortraitNavigationController(rootViewController: controller)
        toPresent.isNavigationBarHidden = true
        toPresent.presentationController?.delegate = self
        navigationController?.present(toPresent, animated: true, completion: nil)
    }

    private var newLockFormat: UInt8 {
        return LockSession.vaultOn ? LockVault.formatSix : LockVault.formatFour
    }

    private func lockSession() -> LockSession {
        return makeSession(objects)
    }

    private func makeNewPinController(format: UInt8) -> EnterPinController {
        let controller = EnterPinController(theme: theme, state: .setPin, format: format)
        // KHANDAQ (SEC-01; DESIGN-spaces.md 13.2, "Setting and changing the lock, the words"): Android's words, a PIN
        // and a password in every place.
        let password = format == LockVault.formatPassword
        let title = changing == nil ? (password ? "air_lock_set_password" : "pin_set")
                                    : (password ? "air_lock_new_password" : "air_lock_new_pin")
        controller.topText = String(localized: title)
        if changing == nil && format == LockVault.formatSix {
            // A new lock starts at 6 digits (7.2) and says what it can become (PIN or password).
            controller.descriptionText = AirLockFormatText.setNote()
        }
        controller.delegate = self
        controller.closeHandler = makePinSheetCloseHandler()
        return controller
    }

    // KHANDAQ (Figma): X button on the set-PIN sheet; mirrors the interactive swipe-dismiss path
    // (presentationControllerDidDismiss) which also posts the settings-changed notification.
    private func makePinSheetCloseHandler() -> () -> Void {
        return { [weak self] in
            self?.changing = nil
            self?.bindingBiometrics = false
            self?.movingLevel = nil
            self?.renewingRecovery = false
            self?.creatingSpace = false
            self?.deletingSpace = false
            self?.changingFormat = nil
            self?.navigationController?.dismiss(animated: true) {
                NotificationCenter.default.post(name: .khandaqProfileSettingsDidChange, object: nil)
            }
        }
    }
}

extension AirLockSettingsFlow: AirLockSettingsControllerDelegate {
    func airLockSettingsSetPin(_ controller: AirLockSettingsController) {
        changing = nil
        bindingBiometrics = false
        movingLevel = nil
        renewingRecovery = false
        creatingSpace = false
        deletingSpace = false
        changingFormat = nil
        // KHANDAQ (task 18, I3; DESIGN-spaces.md 7.2): a new lock is 6 digits with the vault on; without it, the PIN
        // record of 4 digits as before.
        presentSheet(makeNewPinController(format: newLockFormat))
    }

    /// KHANDAQ (task 18, I3; DESIGN-spaces.md 13.3): Change the PIN: the current one at the lock, its tries counted as
    /// at the lock screen, then a new one of the same format and its repetition.
    func airLockSettingsChangePin(_ controller: AirLockSettingsController) {
        guard LockSession.vaultOn, let format = lockSession().format else {
            return
        }
        changing = nil
        bindingBiometrics = false
        movingLevel = nil
        renewingRecovery = false
        creatingSpace = false
        deletingSpace = false
        changingFormat = nil
        let current = EnterPinController(theme: theme, state: .unlock, format: format)
        current.topText = String(localized: format == LockVault.formatPassword ? "air_lock_current_password"
                                                                               : "air_lock_current_pin")
        current.delegate = self
        current.closeHandler = makePinSheetCloseHandler()
        presentSheet(current)
    }

    /// KHANDAQ (task 18, I5; DESIGN-spaces.md 9.1): the current PIN opens the main slot, whose copy goes under the
    /// system's biometrics; then the system's prompt once, so that the face or the finger is known to work.
    func airLockSettingsTurnOnBiometrics(_ controller: AirLockSettingsController) {
        guard LockSession.vaultOn, let format = lockSession().format else {
            return
        }
        changing = nil
        bindingBiometrics = true
        movingLevel = nil
        renewingRecovery = false
        creatingSpace = false
        deletingSpace = false
        changingFormat = nil
        let current = EnterPinController(theme: theme, state: .unlock, format: format)
        current.topText = String(localized: format == LockVault.formatPassword ? "air_lock_current_password"
                                                                               : "air_lock_current_pin")
        current.descriptionText = String(localized: "air_lock_biometric_turn_on")
        current.delegate = self
        current.closeHandler = makePinSheetCloseHandler()
        presentSheet(current)
    }

    /// KHANDAQ (task 18, I11; DESIGN-spaces.md 11): a new recovery key after the current PIN; the one before opens nothing.
    func airLockSettingsNewRecoveryKey(_ controller: AirLockSettingsController) {
        guard LockSession.vaultOn, let format = lockSession().format else {
            return
        }
        changing = nil
        bindingBiometrics = false
        movingLevel = nil
        renewingRecovery = true
        creatingSpace = false
        deletingSpace = false
        changingFormat = nil
        let current = EnterPinController(theme: theme, state: .unlock, format: format)
        current.topText = String(localized: format == LockVault.formatPassword ? "air_lock_current_password"
                                                                               : "air_lock_current_pin")
        current.descriptionText = String(localized: "air_lock_new_recovery_detail")
        current.delegate = self
        current.closeHandler = makePinSheetCloseHandler()
        presentSheet(current)
    }

    /// KHANDAQ (task 18, I11; DESIGN-spaces.md 13.3): Erase everything, from the settings: held for 3 seconds, then the
    /// lock goes, and the session closes to erase the rest (RunningCoordinator).
    func airLockSettingsErase(_ controller: AirLockSettingsController) {
        let erase = AirEraseController()
        let navigation = KhandaqNavigationController(rootViewController: erase)
        erase.onCancel = { [weak navigation] in
            navigation?.dismiss(animated: true)
        }
        erase.onErase = { [weak navigation] in
            navigation?.dismiss(animated: false)
            guard LockErase.app.begin(LockSession.app(oldPin: LockNoOldPin())) else {
                let alert = UIAlertController(title: String(localized: "air_lock_erase_failed_title"),
                                              message: String(localized: "air_lock_erase_failed"),
                                              preferredStyle: .alert)
                alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .default))
                controller.present(alert, animated: true)
                return
            }
            NotificationCenter.default.post(name: .khandaqEraseEverything, object: nil)
        }
        navigationController?.present(navigation, animated: true)
    }

    /// KHANDAQ (task 18, I7; DESIGN-spaces.md 5.6): level 2 on or off, after the current PIN.
    func airLockSettings(_ controller: AirLockSettingsController, levelTwo on: Bool) {
        guard LockSession.vaultOn, let format = lockSession().format else {
            return
        }
        changing = nil
        bindingBiometrics = false
        movingLevel = on
        renewingRecovery = false
        creatingSpace = false
        deletingSpace = false
        changingFormat = nil
        let current = EnterPinController(theme: theme, state: .unlock, format: format)
        current.topText = String(localized: format == LockVault.formatPassword ? "air_lock_current_password"
                                                                               : "air_lock_current_pin")
        current.descriptionText = String(localized: on ? "air_lock_level2_question" : "air_lock_level2_first_question")
        current.delegate = self
        current.closeHandler = makePinSheetCloseHandler()
        presentSheet(current)
    }

    func airLockSettingsChangeTimeout(_ controller: AirLockSettingsController) {
        guard let objects = objects else {
            return
        }
        let choice = ChangePinTimeoutController(theme: theme, submanagerObjects: objects)
        choice.delegate = self
        navigationController?.pushViewController(choice, animated: true)
    }

    /// KHANDAQ (task 18, I9; DESIGN-spaces.md 13.3): Create a second space, after its warning: the main space's PIN,
    /// then the new space's own PIN of the device's format and its repetition.
    func airLockSettingsCreateSpace(_ controller: AirLockSettingsController) {
        askCurrentPin(note: String(localized: "air_space_create_detail")) { $0.creatingSpace = true }
    }

    /// KHANDAQ (task 18, I9; DESIGN-spaces.md 13.3): Delete this space, after its warning: its PIN once more.
    func airLockSettingsDeleteSpace(_ controller: AirLockSettingsController) {
        askCurrentPin(note: String(localized: "air_space_delete_detail")) { $0.deletingSpace = true }
    }

    /**
     KHANDAQ (SEC-01; DESIGN-spaces.md 7.2, 13.3): PIN or password, as on Android and the desktop: the formats with the
     one in force chosen; another one, once its question is answered, takes the PIN in force, then a new PIN or password
     in it twice, and the vault is made again with a new recovery key.
     */
    func airLockSettingsChooseFormat(_ controller: AirLockSettingsController) {
        guard LockSession.vaultOn, let vault = lockSession().vault(),
              let current = LockVault.readHeader(vault)?.format else {
            return
        }
        let choice = AirLockFormatController(current: current)
        choice.onChoose = { [weak self, weak choice] format in
            self?.moveFormat(to: format, from: choice)
        }
        navigationController?.pushViewController(choice, animated: true)
    }

    /// The PIN in force for the move to `format`, its sheet over the choice; the choice goes from under it, so that the
    /// Lock screen is there whatever comes of the change. No animation of the navigation is waited for.
    private func moveFormat(to format: UInt8, from choice: UIViewController?) {
        askCurrentPin(note: AirLockFormatText.title(format)) { $0.changingFormat = format }
        guard let navigation = navigationController, let choice = choice, navigation.topViewController === choice else {
            return
        }
        navigation.popViewController(animated: false)
    }

    /**
     KHANDAQ (SEC-01; DESIGN-spaces.md 13.3): with spaces, the vault made again in another format has no slot of a
     second space any more: its folders go, and biometrics that opened it are turned off, not moved to the main space.
     */
    private func formatChanged(_ session: LockSession) {
        guard LockSession.spacesOn else {
            return
        }
        if SpaceBiometrics.targetIsSecond {
            session.dropBiometrics()
            SpaceBiometrics.targetIsSecond = false
        }
        SpaceFolders.app.removeAll()
    }

    /**
     KHANDAQ (SEC-01; DESIGN-spaces.md 6, 11): the tenth wrong try in a row with erasing on, while the PIN in force was
     asked here: the lock goes first (LockErase.begin), then the sheet, and the running session leaves to erase the
     rest, as after Erase everything held here. A marker that cannot be written leaves everything as it was.
     */
    private func eraseAfterTen(_ controller: EnterPinController) {
        guard lockErase().begin(lockSession()) else {
            controller.descriptionText = String(localized: "air_lock_erase_failed")
            return
        }
        changing = nil
        changingFormat = nil
        movingLevel = nil
        bindingBiometrics = false
        renewingRecovery = false
        creatingSpace = false
        deletingSpace = false
        guard let navigation = navigationController, navigation.presentedViewController != nil else {
            erased()
            return
        }
        navigation.dismiss(animated: false) { [weak self] in
            self?.erased()
        }
    }

    /// The current PIN asked for one action, the others' marks cleared.
    private func askCurrentPin(note: String, mark: (AirLockSettingsFlow) -> Void) {
        guard LockSession.vaultOn, let format = lockSession().format else {
            return
        }
        changing = nil
        bindingBiometrics = false
        movingLevel = nil
        renewingRecovery = false
        creatingSpace = false
        deletingSpace = false
        changingFormat = nil
        mark(self)
        let current = EnterPinController(theme: theme, state: .unlock, format: format)
        current.topText = String(localized: format == LockVault.formatPassword ? "air_lock_current_password"
                                                                               : "air_lock_current_pin")
        current.descriptionText = note
        current.delegate = self
        current.closeHandler = makePinSheetCloseHandler()
        presentSheet(current)
    }
}

extension AirLockSettingsFlow: ChangePinTimeoutControllerDelegate {
    func changePinTimeoutControllerDone(_ controller: ChangePinTimeoutController) {
        navigationController?.popViewController(animated: true)
    }
}

extension AirLockSettingsFlow: EnterPinControllerDelegate {
    func enterPinController(_ controller: EnterPinController, successWithPin pin: String) {
        guard let presentedNavigation = controller.navigationController else {
            return
        }
        switch controller.state {
            case .validatePin:
                // The repetition matched: the lock is written (a vault with the vault on, the PIN record without it).
                write(pin, format: controller.format, controller: controller, navigation: presentedNavigation)
            case .setPin:
                chooseNew(pin, controller: controller, navigation: presentedNavigation)
            case .unlock:
                break
        }
    }

    func enterPinControllerFailure(_ controller: EnterPinController) {
        guard let presentedNavigation = controller.navigationController else {
            return
        }
        // KHANDAQ (SEC-01; DESIGN-spaces.md 7.4): the new PIN is asked again under its own title, and the mismatch is
        // its refusal, said after the title, as after Forgot PIN and on Android; it took the title's place.
        let setPin = makeNewPinController(format: controller.format)
        if creatingSpace {
            setPin.topText = String(localized: "air_space_new_pin")
        }
        presentedNavigation.viewControllers = [setPin]
        setPin.refuse(EnterPinController.mismatchWords(format: controller.format))
    }

    /// The current PIN of a change, tried at the lock off the main thread; its answer not before 600 ms after the last
    /// key, as at the lock screen.
    func enterPinController(_ controller: EnterPinController, entered: String) {
        controller.inputEnabled = false
        let lastKey = ProcessInfo.processInfo.systemUptime
        let session = lockSession()
        PinAuthorizationCoordinator.work.async { [weak self] in
            let result = session.attempt(entered)
            let early = lastKey + 0.6 - ProcessInfo.processInfo.systemUptime
            DispatchQueue.main.asyncAfter(deadline: .now() + max(0, early)) {
                self?.currentAnswered(result, typed: entered, controller: controller)
            }
        }
    }

    private func currentAnswered(_ result: LockSession.Result, typed: String, controller: EnterPinController) {
        guard let navigation = controller.navigationController else {
            return
        }
        controller.inputEnabled = true
        // KHANDAQ (task 18, I9): the PIN asked here is the open space's: the other space's PIN changes nothing of it,
        // and is answered as a wrong PIN is.
        if result.right, let opened = result.opened, opened.index != (OpenSpace.current != nil ? 1 : 0) {
            controller.refuse(String(localized: controller.format == LockVault.formatPassword
                                         ? "air_lock_wrong_password" : "pin_incorrect"))
            return
        }
        if result.right, let opened = result.opened, deletingSpace {
            deletingSpace = false
            deleteSpace(opened, controller: controller)
            return
        }
        if result.right, result.opened != nil, creatingSpace {
            let next = makeNewPinController(format: controller.format)
            next.topText = String(localized: "air_space_new_pin")
            next.descriptionText = String(localized: "air_space_new_pin_note")
            navigation.viewControllers = [next]
            return
        }
        if result.right, let opened = result.opened, let on = movingLevel {
            moveLevel(on, main: opened, typed: typed, controller: controller)
            return
        }
        if result.right, let opened = result.opened, renewingRecovery {
            let session = lockSession()
            controller.inputEnabled = false
            PinAuthorizationCoordinator.work.async { [weak self] in
                let key = session.newRecoveryKey(opened)
                DispatchQueue.main.async {
                    controller.inputEnabled = true
                    guard let key = key else {
                        // KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): nothing written, the lock as it was. The
                        // sheet stays at the PIN in force, still for a new key, so its right answer tries the key once
                        // more; before, the first answer took that away, and the next one opened New PIN, a change.
                        controller.refuse(String(localized: "air_lock_not_written"))
                        return
                    }
                    self?.renewingRecovery = false
                    self?.finish(changed: false, recoveryKey: key)
                }
            }
            return
        }
        if result.right, let opened = result.opened, bindingBiometrics {
            bindingBiometrics = false
            bindBiometrics(opened)
            return
        }
        if result.right, let opened = result.opened, let format = changingFormat {
            // KHANDAQ (SEC-01; DESIGN-spaces.md 13.3): the new PIN or password in the format chosen.
            changing = opened
            navigation.viewControllers = [makeNewPinController(format: format)]
            return
        }
        if result.right, let opened = result.opened {
            changing = opened
            navigation.viewControllers = [makeNewPinController(format: controller.format)]
            return
        }
        if result.right || result.noAnswer {
            // The PIN of the builds before was right and its vault could not be made now, or no answer came.
            controller.refuse(String(localized: result.noAnswer ? "air_lock_no_answer" : "air_lock_not_written"))
            return
        }
        if !result.refusedByWait {
            let password = controller.format == LockVault.formatPassword
            controller.refuse(PinAuthorizationCoordinator.wrongWords(password: password, remaining: result.remaining))
        }
        if result.erase {
            eraseAfterTen(controller)
            return
        }
        if result.wait > 0 {
            // KHANDAQ (SEC-01; DESIGN-spaces.md 6, 7.3): the tries left before an erase stand after the wait's words.
            let triesLeft = result.remaining >= 0 ? PinAuthorizationCoordinator.remainingWords(result.remaining) : nil
            controller.showWait(PinAuthorizationCoordinator.withTriesLeft(
                PinAuthorizationCoordinator.waitWords(result.wait), triesLeft))
            DispatchQueue.main.asyncAfter(deadline: .now() + TimeInterval(result.wait)) { [weak controller] in
                controller?.showWait(nil)
                controller?.descriptionText = nil
            }
        }
    }

    /// A new PIN: one of the weak list, or (in a change) one that opens the other slot, is refused with the same words
    /// (7.2); else its repetition is asked.
    private func chooseNew(_ pin: String, controller: EnterPinController, navigation: UINavigationController) {
        let next = { [weak self] in
            guard let self = self else {
                return
            }
            let validate = EnterPinController(theme: self.theme, state: .validatePin(validPin: pin),
                                              format: controller.format)
            validate.topText = EnterPinController.repeatTitle(format: controller.format)
            validate.delegate = self
            validate.closeHandler = self.makePinSheetCloseHandler()
            navigation.viewControllers = [validate]
        }
        let refused = String(localized: controller.format == LockVault.formatPassword ? "air_lock_cannot_use_password"
                                                                                      : "air_lock_cannot_use_pin")
        guard LockSession.vaultOn else {
            // The PIN record takes any 4 digits, as before the vault.
            next()
            return
        }
        if creatingSpace {
            // KHANDAQ (task 18, I9; DESIGN-spaces.md 7.2): weak, or the main space's: the same words.
            controller.inputEnabled = false
            let session = lockSession()
            PinAuthorizationCoordinator.work.async {
                let refusal = session.secondRefusal(pin)
                DispatchQueue.main.async {
                    controller.inputEnabled = true
                    refusal != nil ? controller.refuse(refused) : next()
                }
            }
            return
        }
        if changingFormat != nil {
            // KHANDAQ (SEC-01; DESIGN-spaces.md 7.2): the vault is made again in the new format, so no other slot can
            // open with it: only the rules of 7.2, and nothing that needs the binding.
            LockSession.formatRefusal(pin, format: controller.format) != nil ? controller.refuse(refused) : next()
            return
        }
        guard changing != nil else {
            let weak = controller.format == LockVault.formatPassword
                ? LockVault.passwordProblem(pin) != nil
                : LockVault.normalizePin(pin, length: Int(controller.format)).map { LockVault.weakReason($0) != nil } ?? true
            weak ? controller.refuse(refused) : next()
            return
        }
        controller.inputEnabled = false
        let session = lockSession()
        let slotIndex = changing?.index ?? 0
        PinAuthorizationCoordinator.work.async {
            let refusal = session.changeRefusal(pin, slotIndex: slotIndex)
            DispatchQueue.main.async {
                controller.inputEnabled = true
                refusal != nil ? controller.refuse(refused) : next()
            }
        }
    }

    /// The lock written: the vault made, or the main slot sealed again in a change, off the main thread; without the
    /// vault, the PIN record of the profile. A lock turned on for the first time locks after 1 minute (13.1).
    private func write(_ pin: String, format: UInt8, controller: EnterPinController, navigation: UINavigationController) {
        if creatingSpace {
            createSpace(pin, controller: controller, navigation: navigation)
            return
        }
        guard LockSession.vaultOn else {
            guard let objects = objects else {
                return
            }
            let settings = objects.getProfileSettings()
            settings.unlockPinCode = pin
            settings.lockTurnedOn()
            objects.saveProfileSettings(settings)
            finish(changed: false)
            return
        }
        controller.inputEnabled = false
        let session = lockSession()
        let main = changing
        let reformat = changingFormat != nil
        PinAuthorizationCoordinator.work.async { [weak self] in
            let done: Bool
            var recoveryKey: Data?
            if let main = main, reformat {
                // KHANDAQ (SEC-01; DESIGN-spaces.md 11, 13.3): another format: the vault made again, its new recovery
                // key shown once.
                recoveryKey = session.changeFormat(main, to: pin, format: format)
                done = recoveryKey != nil
            } else if let main = main {
                done = session.changePin(main, to: pin)
            } else {
                // KHANDAQ (task 18, I11; DESIGN-spaces.md 11): a new lock comes with its recovery key, shown once.
                // KHANDAQ (lock, 23.12.2026): both in one write, so a write refused turns no lock on, and Set a PIN
                // says nothing was written. Before, the lock was written first and its key after: a key refused left
                // the lock on without one, and the sheet closed without a word.
                let key = session.newRecoveryKeyBytes()
                done = session.make(pin, format: format, recoveryKey: key) != nil
                recoveryKey = done ? key : nil
            }
            DispatchQueue.main.async {
                guard let self = self else {
                    return
                }
                guard done else {
                    let again = self.makeNewPinController(format: format)
                    navigation.viewControllers = [again]
                    again.refuse(String(localized: "air_lock_not_written"))
                    return
                }
                if reformat {
                    self.changingFormat = nil
                    self.formatChanged(session)
                }
                if main == nil, let objects = self.objects {
                    // A new lock is the vault: no PIN record beside it.
                    let settings = objects.getProfileSettings()
                    settings.unlockPinCode = nil
                    settings.lockTurnedOn()
                    objects.saveProfileSettings(settings)
                }
                self.finish(changed: main != nil, recoveryKey: recoveryKey)
            }
        }
    }

    /**
     KHANDAQ (task 18, I7): the moves keep a copy somewhere at every step. To level 2: key.bin read back, the main slot
     sealed at level 2, then the device copies go. Back: the device copies written and read back, then key.bin goes and
     the slot is sealed at level 1; one that does not read back keeps key.bin.
     */
    private func moveLevel(_ on: Bool, main: LockVault.Slot, typed: String, controller: EnterPinController) {
        movingLevel = nil
        guard let name = UserDefaultsManager().lastActiveProfile else {
            return
        }
        let path = ProfileManager().pathForProfileWithName(name)
        let session = lockSession()
        controller.inputEnabled = false
        let secret = on ? LockLevelTwo.currentSecret(profilePath: path) : nil
        PinAuthorizationCoordinator.work.async { [weak self] in
            let done: Bool
            var opened: Data?
            var recoveryKey: Data?
            if on {
                done = secret.map { session.writeProfileSecret(main, secret: $0) } == true
                    && session.setLevel(main, typed: typed, level: 2)
                // The recovery key is offered when the main space goes to level 2 (11).
                if done, let leveled = session.attempt(typed).opened {
                    recoveryKey = session.newRecoveryKey(leveled)
                }
            } else {
                opened = session.profileSecret(main)
                done = opened != nil
            }
            DispatchQueue.main.async {
                guard let self = self else {
                    return
                }
                controller.inputEnabled = true
                guard done else {
                    if on {
                        session.removeProfileSecret()
                    }
                    controller.refuse(String(localized: "air_lock_not_written"))
                    return
                }
                if on {
                    // The secret stays in memory while the profile is open; every device copy goes.
                    if let secret = secret {
                        LockLevelTwo.hold(secret)
                    }
                    _ = LockLevelTwo.removeDeviceCopies(profilePath: path)
                } else if let opened = opened {
                    guard LockLevelTwo.restoreDeviceCopies(opened, profilePath: path) else {
                        controller.refuse(String(localized: "air_lock_not_written"))
                        return
                    }
                    session.removeProfileSecret()
                    PinAuthorizationCoordinator.work.async {
                        _ = session.setLevel(main, typed: typed, level: 1)
                    }
                }
                self.finish(changed: false, recoveryKey: recoveryKey)
            }
        }
    }

    /// The copy written, then read once through the system's prompt; one that does not come back goes again.
    private func bindBiometrics(_ main: LockVault.Slot) {
        let session = lockSession()
        let reason = String(localized: "air_lock_biometric_turn_on")
        navigationController?.dismiss(animated: true) { [weak self] in
            PinAuthorizationCoordinator.work.async {
                let kept = session.keepForBiometrics(main)
                let read = kept ? (session.biometric?.read(reason: reason) ?? .failed) : .failed
                var works = false
                if case .opened(let record) = read {
                    works = LockBiometric.slot(record)?.sk == main.sk
                }
                if !works {
                    session.dropBiometrics()
                }
                DispatchQueue.main.async {
                    // KHANDAQ (task 18, I9; DESIGN-spaces.md 9.1): one target at a time; the copy written for this
                    // space's slot replaced the other's.
                    if works {
                        SpaceBiometrics.targetIsSecond = main.index == 1
                    }
                    NotificationCenter.default.post(name: .khandaqProfileSettingsDidChange, object: nil)
                    guard !works, read != .cancelled, let self = self else {
                        return
                    }
                    let alert = UIAlertController(title: nil, message: String(localized: "pin_biometrics_failed"),
                                                  preferredStyle: .alert)
                    alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .default))
                    self.navigationController?.present(alert, animated: true)
                }
            }
        }
    }

    /**
     KHANDAQ (task 18, I9; DESIGN-spaces.md 3.1, 13.3): the second space made with its PIN: its slots, a new folder (any
     earlier space erased, F11), its key.bin and its settings at the notification level Off, then its recovery key
     shown once and a word on how to open it. A new Khandaq ID: the space's Tox profile is made when it first opens.
     */
    private func createSpace(_ pin: String, controller: EnterPinController, navigation: UINavigationController) {
        creatingSpace = false
        controller.inputEnabled = false
        let session = lockSession()
        PinAuthorizationCoordinator.work.async { [weak self] in
            let key = SpaceCreation.make(pin, session: session)
            DispatchQueue.main.async {
                guard let self = self else {
                    return
                }
                controller.inputEnabled = true
                guard let recoveryKey = key else {
                    let again = self.makeNewPinController(format: controller.format)
                    again.topText = String(localized: "air_space_new_pin")
                    navigation.viewControllers = [again]
                    again.refuse(String(localized: "air_lock_not_written"))
                    self.creatingSpace = true
                    return
                }
                self.navigationController?.dismiss(animated: true) { [weak self] in
                    NotificationCenter.default.post(name: .khandaqProfileSettingsDidChange, object: nil)
                    guard let presenter = self?.navigationController else {
                        return
                    }
                    AirRecoveryKeyController.present(recoveryKey, over: presenter) { [weak presenter] in
                        let alert = UIAlertController(title: nil, message: String(localized: "air_space_created"),
                                                      preferredStyle: .alert)
                        alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .default))
                        presenter?.present(alert, animated: true)
                    }
                }
            }
        }
    }

    /// KHANDAQ (task 18, I9; DESIGN-spaces.md 13.3): the second space's slots go (biometrics with them when they opened
    /// it, not moved to the main space), then its session closes and its folder goes; the app returns to the main
    /// space, locked.
    private func deleteSpace(_ second: LockVault.Slot, controller: EnterPinController) {
        controller.inputEnabled = false
        let session = lockSession()
        PinAuthorizationCoordinator.work.async { [weak self] in
            let removed = session.removeSecond()
            if removed && SpaceBiometrics.targetIsSecond {
                session.dropBiometrics()
            }
            DispatchQueue.main.async {
                controller.inputEnabled = true
                guard removed else {
                    controller.refuse(String(localized: "air_lock_not_written"))
                    return
                }
                SpaceBiometrics.targetIsSecond = false
                self?.navigationController?.dismiss(animated: false) {
                    NotificationCenter.default.post(name: .khandaqDeleteSecondSpace, object: nil)
                }
            }
        }
    }

    private func finish(changed: Bool, recoveryKey: Data? = nil) {
        changing = nil
        navigationController?.dismiss(animated: true) { [weak self] in
            NotificationCenter.default.post(name: .khandaqProfileSettingsDidChange, object: nil)
            if let key = recoveryKey, let presenter = self?.navigationController {
                AirRecoveryKeyController.present(key, over: presenter)
                return
            }
            guard changed, let self = self else {
                return
            }
            let alert = UIAlertController(title: nil, message: String(localized: "air_lock_changed"),
                                          preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .default))
            self.navigationController?.present(alert, animated: true)
        }
    }
}

extension ProfileSettings {
    /// KHANDAQ (task 18, I4; DESIGN-spaces.md 13.1): the lock turned on: 1 minute, unless the person picked an interval.
    func lockTurnedOn() {
        if !lockTimeoutChosen {
            lockTimeout = .Minute1
        }
    }
}

/// The words for when the app locks after it was left: the list every client offers (DESIGN-spaces.md 13.1).
enum AirLockTimeoutText {
    static let all: [ProfileSettings.LockTimeout] = [.Immediately, .Minute1, .Minute5, .Minute15, .Minute30, .Hour1]

    static func title(_ timeout: ProfileSettings.LockTimeout) -> String {
        switch timeout {
            case .Immediately:
                return String(localized: "air_security_lock_now")
            case .Minute1:
                return String(localized: "air_security_lock_1m")
            case .Minute5:
                return String(localized: "air_security_lock_5m")
            case .Minute15:
                return String(localized: "air_security_lock_15m")
            case .Minute30:
                return String(localized: "air_security_lock_30m")
            case .Hour1:
                return String(localized: "air_security_lock_1h")
        }
    }
}

/// KHANDAQ (SEC-01; DESIGN-spaces.md 7.2): the input formats of the lock, in the order every client offers them, and
/// their words in the app's numerals, as Android's and the desktop's formatName.
enum AirLockFormatText {
    static let all: [UInt8] = [LockVault.formatSix, LockVault.formatFour, LockVault.formatPassword]

    /// "6 digits", "4 digits" or "Password".
    static func name(_ format: UInt8) -> String {
        if format == LockVault.formatPassword {
            return String(localized: "air_lock_format_password")
        }
        return String(localized: format == LockVault.formatFour ? "air_lock_format_four" : "air_lock_format_six",
                      Int(format))
    }

    /// The question before another format: "Change to: Password".
    static func title(_ format: UInt8) -> String {
        return String(localized: "air_lock_format_title", name(format))
    }

    /// What another format brings; with spaces, what it erases too, every time (13.3).
    static func message() -> String {
        let brings = String(localized: "air_lock_format_message")
        return LockSession.spacesOn ? brings + " " + String(localized: "air_space_replace_warning") : brings
    }

    /// Under the title of a new lock: "Choose a PIN of 6 digits. Later you can make it 4 digits or a password."
    static func setNote() -> String {
        return String(localized: "air_pin_set_note", Int(LockVault.formatSix), Int(LockVault.formatFour))
    }
}

/**
 KHANDAQ (SEC-01; DESIGN-spaces.md 7.2, 13.3): PIN or password, from Settings > Privacy > Lock: the formats with the one
 in force chosen, as the list of Lock timeout. Another one asks first what it brings; its verb hands the format on.
 */
final class AirLockFormatController: AirScrollController {
    /// Another format, its question answered.
    var onChoose: ((UInt8) -> Void)?

    private let current: UInt8
    private(set) var rows: [AirChoiceRow] = []

    init(current: UInt8) {
        self.current = current
        super.init(nibName: nil, bundle: nil)
        hidesBottomBarWhenPushed = true
        title = String(localized: "air_lock_format_row")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.security.formatScreen"
        rows = AirLockFormatText.all.map { format in
            let row = AirChoiceRow(title: AirLockFormatText.name(format))
            row.accessibilityIdentifier = "air.security.format." + String(format)
            row.isSelected = format == current
            row.addTarget(self, action: #selector(rowTapped(_:)), for: .touchUpInside)
            return row
        }
        addSection(nil, rows: rows)
    }

    /// The question of another format; the one in force changes nothing.
    func ask(_ format: UInt8, source: UIView?) -> UIAlertController? {
        guard format != current else {
            return nil
        }
        return AirConfirm.sheet(title: AirLockFormatText.title(format), message: AirLockFormatText.message(),
                                verb: String(localized: "air_lock_change"), style: .default, source: source) {
            [weak self] in
            self?.onChoose?(format)
        }
    }

    @objc private func rowTapped(_ row: AirChoiceRow) {
        guard let index = rows.firstIndex(where: { $0 === row }),
              let sheet = ask(AirLockFormatText.all[index], source: row) else {
            return
        }
        present(sheet, animated: true)
    }
}

/// Face ID or Touch ID, as this iPhone has it.
enum AirBiometrics {
    /// Face ID rather than Touch ID.
    static var isFaceID: Bool {
        let context = LAContext()
        var error: NSError?
        _ = context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: &error)
        return context.biometryType == .faceID
    }

    /// The name of the button at the lock: "Unlock with Face ID" or "Unlock with Touch ID".
    static var unlockLabel: String {
        return String(localized: isFaceID ? "air_security_face_id" : "air_security_touch_id")
    }

    /// The title of the switch, nil when the iPhone has neither.
    static func toggleTitle() -> String? {
        let context = LAContext()
        var error: NSError?
        guard context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: &error) else {
            return nil
        }
        switch context.biometryType {
            case .faceID:
                return String(localized: "air_security_face_id")
            default:
                return String(localized: "air_security_touch_id")
        }
    }
}
