// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

protocol ProfileDetailsControllerDelegate: class {
    func profileDetailsControllerChangePassword(_ controller: ProfileDetailsController)
    func profileDetailsControllerShowLock(_ controller: ProfileDetailsController)
}

/// "Password and PIN" from "You" (E17, E20), drawn as the screens of Settings are: the password of the profile, or a
/// password for a profile that opens with this iPhone's key; what cannot be recovered is said under it. KHANDAQ (task 18,
/// I4; docs/DESIGN-spaces.md 13.2): the PIN, when it locks and the face or the finger moved to Settings > Privacy >
/// Lock (AirLockSettingsController), and the copy of the profile file is in Settings > Profile transfer alone. KHANDAQ
/// (Password and PIN, 26.12.2026): the row Lock under the password opens that Lock screen too.
final class ProfileDetailsController: AirScrollController {
    weak var delegate: ProfileDetailsControllerDelegate?

    private weak var toxManager: OCTManager!

    private var passwordRow: AirSettingRow!
    private var passwordNote: UILabel!

    init(theme: Theme, toxManager: OCTManager) {
        self.toxManager = toxManager
        super.init(nibName: nil, bundle: nil)
        hidesBottomBarWhenPushed = true
        title = String(localized: "air_you_security")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.security.screen"

        // The password of the profile, or a password for a profile that opens with this iPhone's key.
        // KHANDAQ (redesign v2, C11 `security`): the mockup's Password card, its row with the key.
        passwordRow = AirSettingRow(title: "", icon: "key-round")
        passwordRow.accessibilityIdentifier = "air.security.password"
        passwordRow.addTarget(self, action: #selector(passwordTapped), for: .touchUpInside)
        let passwordSection = addSection(String(localized: "air_security_password_section"), rows: [passwordRow])
        passwordNote = AirKit.note("")
        passwordSection.addArrangedSubview(passwordNote)

        // KHANDAQ (Password and PIN, 26.12.2026; DESIGN-spaces.md 13.2): the lock is looked for here too. Lock, in the
        // words of the row of Privacy, with the lock's glyph and not the key of the password, on a plate of its own.
        let lockRow = AirSettingRow(title: String(localized: "air_security_lock"), icon: "lock")
        lockRow.accessibilityIdentifier = "air.security.lock_screen"
        lockRow.addTarget(self, action: #selector(lockTapped), for: .touchUpInside)
        addSection(nil, rows: [lockRow])

        NotificationCenter.default.addObserver(self,
                                               selector: #selector(profileSettingsDidChange),
                                               name: .khandaqProfileSettingsDidChange,
                                               object: nil)
        refresh()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        // Back from the password page.
        refresh()
    }

    // MARK: State

    private func refresh() {
        // A page of a session that has ended (Log out, another profile) can still hear the settings
        // notification of the next session: its profile is gone, so there is nothing to show.
        guard toxManager != nil, isViewLoaded else {
            return
        }
        let hasDeviceKey = ProfileDeviceKey.activeProfileHasKey
        let title = String(localized: hasDeviceKey ? "air_password_set_title" : "air_password_change_action")
        passwordRow.titleLabel.text = title
        passwordRow.setValue(nil)
        passwordNote.text = String(localized: hasDeviceKey ? "air_security_device_key_note" : "air_security_password_note")
        // KHANDAQ (task 18, I7; DESIGN-spaces.md 5.6): at level 2 the password is not changed, until its change can seal
        // key.bin again; the row says where level 2 is turned off.
        let atLevelTwo = ProfileDeviceKey.activeProfilePath.map {
            LockLevelTwo.isOn(profilePath: $0) && LockSession.app(oldPin: LockNoOldPin()).levelTwo
        } ?? false
        passwordRow.isEnabled = !atLevelTwo
        passwordRow.alpha = atLevelTwo ? 0.5 : 1
        if atLevelTwo {
            passwordNote.text = String(localized: "air_level2_no_password_change")
        }
    }

    @objc private func profileSettingsDidChange() {
        refresh()
    }

    // MARK: The password

    @objc private func passwordTapped() {
        delegate?.profileDetailsControllerChangePassword(self)
    }

    // MARK: The lock

    @objc private func lockTapped() {
        delegate?.profileDetailsControllerShowLock(self)
    }
}
