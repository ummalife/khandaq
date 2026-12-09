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
}

/**
 KHANDAQ (task 18, I4; docs/DESIGN-spaces.md 13.1, 13.2, 9.7): Settings > Privacy > Lock, as on every client. The rows of
 the lock moved here from You > Password and PIN, where the profile password stays: Ask for a PIN, Lock timeout with
 the list every client has (immediately, 1, 5, 15, 30 minutes, 1 hour; 1 minute for a lock turned on for the first
 time), Change the PIN with the lock vault, and Face ID or Touch ID. The note under them says that the app switcher
 shows the cover while the lock is on, during a call too.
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

        pinRow = makeToggleRow(title: String(localized: "air_security_pin"), detail: nil, toggle: pinSwitch,
                               identifier: "air.security.pin", action: #selector(pinChanged))
        timeoutRow = AirSettingRow(title: String(localized: "air_security_lock_timeout"))
        timeoutRow.accessibilityIdentifier = "air.security.lock"
        timeoutRow.addTarget(self, action: #selector(timeoutTapped), for: .touchUpInside)
        changePinRow = AirSettingRow(title: String(localized: "air_lock_change_pin"))
        changePinRow.accessibilityIdentifier = "air.security.change_pin"
        changePinRow.addTarget(self, action: #selector(changePinTapped), for: .touchUpInside)
        var rows: [UIView] = [pinRow, timeoutRow, changePinRow]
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
        let section = addSection(String(localized: "air_security_pin_section"), rows: rows,
                                 note: String(localized: "air_security_pin_note"))
        // What the lock keeps out of the app switcher (9.7).
        let switcher = AirKit.note(String(localized: "air_lock_switcher_note"))
        switcher.accessibilityIdentifier = "air.security.switcher_note"
        section.addArrangedSubview(switcher)

        // KHANDAQ (task 18, I11; DESIGN-spaces.md 11, 13.3): the way back from a forgotten PIN, and the erase.
        recoveryRow = AirSettingRow(title: String(localized: "air_lock_new_recovery"),
                                    detail: String(localized: "air_lock_new_recovery_detail"))
        recoveryRow.accessibilityIdentifier = "air.security.recovery"
        recoveryRow.addTarget(self, action: #selector(recoveryTapped), for: .touchUpInside)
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
        addSection(nil, rows: [recoveryRow, createSpaceRow, deleteSpaceRow, eraseRow])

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

    @objc private func eraseTapped() {
        delegate?.airLockSettingsErase(self)
    }

    @objc private func timeoutTapped() {
        delegate?.airLockSettingsChangeTimeout(self)
    }

    @objc private func changePinTapped() {
        delegate?.airLockSettingsChangePin(self)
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
    /// KHANDAQ (task 18, I11): the current PIN is asked for a new recovery key.
    private var renewingRecovery = false
    /// KHANDAQ (task 18, I9): the current PIN is asked to create a second space (then its own PIN is chosen), or to
    /// delete the open second space.
    private var creatingSpace = false
    private var deletingSpace = false

    /// The lock of this phone with the profile's PIN record; a test gives one on folders of its own.
    private let makeSession: (OCTSubmanagerObjects?) -> LockSession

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
        controller.topText = String(localized: changing != nil ? "air_lock_new_pin" : "pin_set")
        if changing == nil {
            // What a forgotten PIN means, said before it is set (E20).
            controller.descriptionText = String(localized: "air_pin_set_note")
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
        let current = EnterPinController(theme: theme, state: .unlock, format: format)
        current.topText = String(localized: format == LockVault.formatPassword ? "air_lock_enter_password"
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
        let current = EnterPinController(theme: theme, state: .unlock, format: format)
        current.topText = String(localized: format == LockVault.formatPassword ? "air_lock_enter_password"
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
        let current = EnterPinController(theme: theme, state: .unlock, format: format)
        current.topText = String(localized: format == LockVault.formatPassword ? "air_lock_enter_password"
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
        let current = EnterPinController(theme: theme, state: .unlock, format: format)
        current.topText = String(localized: format == LockVault.formatPassword ? "air_lock_enter_password"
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
        askCurrentPin(note: "air_space_create_detail") { $0.creatingSpace = true }
    }

    /// KHANDAQ (task 18, I9; DESIGN-spaces.md 13.3): Delete this space, after its warning: its PIN once more.
    func airLockSettingsDeleteSpace(_ controller: AirLockSettingsController) {
        askCurrentPin(note: "air_space_delete_detail") { $0.deletingSpace = true }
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
        mark(self)
        let current = EnterPinController(theme: theme, state: .unlock, format: format)
        current.topText = String(localized: format == LockVault.formatPassword ? "air_lock_enter_password"
                                                                               : "air_lock_current_pin")
        current.descriptionText = String(localized: note)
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
        let setPin = makeNewPinController(format: controller.format)
        setPin.topText = String(localized: "pin_do_not_match")
        UINotificationFeedbackGenerator().notificationOccurred(.error)
        presentedNavigation.viewControllers = [setPin]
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
            renewingRecovery = false
            let session = lockSession()
            controller.inputEnabled = false
            PinAuthorizationCoordinator.work.async { [weak self] in
                let key = session.newRecoveryKey(opened)
                DispatchQueue.main.async {
                    controller.inputEnabled = true
                    guard let key = key else {
                        controller.refuse(String(localized: "air_lock_not_written"))
                        return
                    }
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
            controller.refuse(String(localized: controller.format == LockVault.formatPassword
                                         ? "air_lock_wrong_password" : "pin_incorrect"))
        }
        if result.wait > 0 {
            controller.showWait(PinAuthorizationCoordinator.waitWords(result.wait))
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
            validate.topText = String(localized: "pin_confirm")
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
        PinAuthorizationCoordinator.work.async { [weak self] in
            let done: Bool
            var recoveryKey: Data?
            if let main = main {
                done = session.changePin(main, to: pin)
            } else if let made = session.make(pin, format: format) {
                // KHANDAQ (task 18, I11; DESIGN-spaces.md 11): a new lock comes with its recovery key, shown once.
                done = true
                recoveryKey = session.newRecoveryKey(made)
            } else {
                done = false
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
