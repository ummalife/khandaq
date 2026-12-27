// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/**
 KHANDAQ (task 18, I11; docs/DESIGN-spaces.md 11): a new recovery key, shown once, in seven groups of four. "I wrote it
 down" keeps it; closing the sheet without it says, in one sentence, what a forgotten PIN means without the key. The key
 is not copied anywhere: it is written down by hand or not at all.

 KHANDAQ (redesign v2, C01, no mockup): the nearest pieces of the kit: the small tile of a secret over what the key is
 for, the key in the kit's ID card (mono groups of four, left to right), "I wrote it down" as the filled button.
 */
final class AirRecoveryKeyController: AirScrollController {
    /// The sheet is done: kept (true) or not (false).
    var onDone: ((Bool) -> Void)?
    private let text: String

    init(recoveryKey: Data) {
        text = LockVault.recoveryText(recoveryKey)
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "air_lock_recovery_title")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.lock.recovery"
        let hero = AirHeroView(top: AirHeroTile.small(icon: "key-round"), title: nil,
                               message: String(localized: "air_lock_recovery_message"))
        let card = AirIdCard(title: String(localized: "air_lock_recovery_title"), key: "")
        card.titleLabel.isAccessibilityElement = false
        let key = card.keyLabel
        key.text = text.replacingOccurrences(of: "-", with: " ")
        key.accessibilityIdentifier = "air.lock.recovery.key"
        // Read out group by group, each character on its own.
        key.accessibilityLabel = String(localized: "air_lock_recovery_title")
        key.accessibilityValue = text.split(separator: "-").map { $0.map(String.init).joined(separator: " ") }
            .joined(separator: SpokenJoin.current.parts)
        let kept = AirButton(style: .ink, title: String(localized: "air_lock_recovery_kept"))
        kept.accessibilityIdentifier = "air.lock.recovery.kept"
        kept.onTap { [weak self] in
            self?.onDone?(true)
        }
        column.addArrangedSubview(hero)
        let section = addSection(nil, views: [card, kept])
        section.spacing = KQSpace.x14
        // Our word, not the system's item: UIKit names it in English in the languages it has no words for.
        navigationItem.leftBarButtonItem = UIBarButtonItem(title: String(localized: "qr_close_button"), style: .plain,
                                                           target: self, action: #selector(declined))
    }

    @objc private func declined() {
        onDone?(false)
    }

    /// The key as a sheet over `presenter`; closed without "I wrote it down", the one sentence of 11.
    static func present(_ recoveryKey: Data, over presenter: UIViewController, done: (() -> Void)? = nil) {
        let controller = AirRecoveryKeyController(recoveryKey: recoveryKey)
        let navigation = KhandaqNavigationController(rootViewController: controller)
        navigation.isModalInPresentation = true
        controller.onDone = { [weak navigation] kept in
            navigation?.dismiss(animated: true) {
                guard !kept else {
                    done?()
                    return
                }
                let alert = UIAlertController(title: String(localized: "air_lock_recovery_declined_title"),
                                              message: String(localized: "air_lock_recovery_declined"),
                                              preferredStyle: .alert)
                alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .default) { _ in
                    done?()
                })
                presenter.present(alert, animated: true)
            }
        }
        presenter.present(navigation, animated: true)
    }
}

/**
 KHANDAQ (task 18, I11; docs/DESIGN-spaces.md 11, 13.3): Erase everything, asked every time with what it erases, and
 done only once its button is held for 3 seconds. A press without the hold, as VoiceOver's, says how and asks once more.

 KHANDAQ (redesign v2, C01, no mockup): the kit's hero, the bin on its tile in red over what is erased, and the button
 filled in red with its glyph; the hold and its words stay.
 */
final class AirEraseController: AirScrollController {
    /// Held for 3 seconds: erase.
    var onErase: (() -> Void)?
    var onCancel: (() -> Void)?
    static let hold: TimeInterval = 3
    private let button = AirButton(style: .dangerFill, title: String(localized: "air_lock_erase"), icon: "trash-2")
    private let howTo = AirKit.note("")

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "air_lock_erase_title")
        view.accessibilityIdentifier = "air.lock.erase"
        button.accessibilityIdentifier = "air.lock.erase.button"
        let press = UILongPressGestureRecognizer(target: self, action: #selector(held(_:)))
        press.minimumPressDuration = AirEraseController.hold
        button.addGestureRecognizer(press)
        button.onTap { [weak self] in
            self?.pressedWithoutHold()
        }
        howTo.isHidden = true
        howTo.accessibilityIdentifier = "air.lock.erase.how"
        column.addArrangedSubview(AirHeroView(top: AirHeroTile(icon: "trash-2", tint: KQColor.danger), title: nil,
                                              message: String(localized: "air_lock_erase_message")))
        let section = addSection(nil, views: [button, howTo])
        section.spacing = KQSpace.x10
        // Our word, not the system's item: UIKit says "Cancel" in English in the languages it has no words for.
        navigationItem.leftBarButtonItem = UIBarButtonItem(title: String(localized: "alert_cancel"), style: .plain,
                                                           target: self, action: #selector(cancelled))
    }

    @objc private func held(_ press: UILongPressGestureRecognizer) {
        guard press.state == .began else {
            return
        }
        onErase?()
    }

    /// The words of the hold; with VoiceOver, which cannot hold, a question once more.
    func pressedWithoutHold() {
        howTo.text = String(localized: "air_lock_erase_hold", String(Int(AirEraseController.hold)))
        howTo.isHidden = false
        UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, howTo.text)
        guard UIAccessibilityIsVoiceOverRunning() else {
            return
        }
        let again = UIAlertController(title: String(localized: "air_lock_erase_title"),
                                      message: String(localized: "air_lock_erase_message"), preferredStyle: .alert)
        again.addAction(UIAlertAction(title: String(localized: "air_lock_erase"), style: .destructive) { [weak self] _ in
            self?.onErase?()
        })
        again.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel))
        present(again, animated: true)
    }

    @objc private func cancelled() {
        onCancel?()
    }
}

/**
 KHANDAQ (task 18, I11; docs/DESIGN-spaces.md 11): Forgot PIN on a lock screen: a recovery key, the profile's password
 where it has one, or Erase everything. Opened without the PIN, a new PIN is set at once, then a new recovery key is
 shown, and only then the lock opens. A recovery key gives the space's key, so the lock is made anew around it, or with
 a second space its slot is sealed again, and level 2 keeps its key.bin; the password gives none, so the main space
 gets a new one, in a lock made anew or with a second space in the main space's slots alone, and at level 2 key.bin is
 written under the new key from the secret held in memory (LockLevelTwo). A second space is never erased here, and
 while its slots are kept a new PIN that opens the other space is refused (7.2). The lock of the open profile and the
 start of a profile at level 2 both use it, each with its own check of the password and its own way on. The password
 turns Face ID off (9.1), as on Android; a recovery key keeps it, with the space's key.
 */
final class LockForgotFlow: NSObject {
    /// No answer to a password comes before this long after it was sent (DESIGN-spaces.md 7.3).
    static let answerFloor: TimeInterval = 0.6

    /// The window of the lock: the new PIN and the key take its place.
    let window: UIWindow
    private let session: () -> LockSession

    /// Asked on the main thread when the sheet opens and when a password is sent: the check of a typed password, run
    /// off the main thread; nil when the profile has no password, and the way by password is not offered.
    var passwordCheck: () -> ((String) -> Bool)? = { nil }
    /// A recovery key opened this slot, off the main thread: false when what it opened cannot go on.
    var recovered: (LockVault.Slot) -> Bool = { _ in true }
    /// The password was right, on the main thread, before the new PIN.
    var passwordAccepted: (String) -> Void = { _ in }
    /// The new PIN takes the place of the lock: what waits there stops.
    var willSetNewPin: () -> Void = {}
    /// The new PIN written and its key seen: the lock opens. The slot a recovery key opened; nil after the password.
    var finished: (LockVault.Slot?) -> Void = { _ in }
    /// Erase everything began (the lock is gone already, LockErase.begin): the caller leaves for a new start.
    var erased: () -> Void = {}
    /// KHANDAQ (SEC-01; DESIGN-spaces.md 6): a wrong profile password or recovery key, or one a wait refused, with its
    /// words, answered by the lock it was typed at as a wrong try: the words, the tries left, the wait and the erase
    /// after ten. Without one, the words alone.
    var wrongTry: ((LockSession.Result, String, EnterPinController) -> Void)?
    /// Shows a new recovery key over the screen given, then answers; a test answers by itself.
    var showKey: (Data, UIViewController, @escaping () -> Void) -> Void = { key, presenter, done in
        AirRecoveryKeyController.present(key, over: presenter, done: done)
    }

    /// The new PIN being set: the slot that opened (nil after the password), its first entry.
    private struct NewPin {
        let opened: LockVault.Slot?
        var first: String?
    }

    private var newPin: NewPin?

    /// A new recovery key and the index of its slot.
    struct NewKey {
        let key: Data
        let slot: Int
    }

    /// KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): the new recovery key on its page; nil once it is seen.
    private var keyShown: NewKey?
    /// A new recovery key written before the person left, still unseen: the lock shows it again after the PIN of its
    /// slot (showKept). Nil when there is none.
    private(set) var keptKey: NewKey?
    /// Counts the leaves (abandon): a write or a key's page from before one ends without a page or a way on.
    private var round = 0

    init(window: UIWindow, session: @escaping () -> LockSession) {
        self.window = window
        self.session = session
        super.init()
    }

    /// Two texts compared in a time that does not depend on where they differ.
    static func same(_ typed: String, _ known: String) -> Bool {
        let a = Array(typed.utf8), b = Array(known.utf8)
        return a.count == b.count && zip(a, b).reduce(UInt8(0)) { $0 | ($1.0 ^ $1.1) } == 0
    }

    /// The ways out, over the lock screen.
    func offer(over controller: EnterPinController) {
        let sheet = UIAlertController(title: EnterPinController.forgotTitle(format: controller.format),
                                      message: String(localized: "air_lock_forgot_message"),
                                      preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: String(localized: "air_lock_use_recovery"), style: .default) { [weak self] _ in
            self?.askRecoveryKey(over: controller)
        })
        if passwordCheck() != nil {
            sheet.addAction(UIAlertAction(title: String(localized: "air_lock_use_password"), style: .default) {
                [weak self] _ in
                self?.askProfilePassword(over: controller)
            })
        }
        sheet.addAction(UIAlertAction(title: String(localized: "air_lock_erase"), style: .destructive) { [weak self] _ in
            self?.askErase(over: controller)
        })
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel))
        AirConfirm.place(sheet, at: controller.view)
        controller.present(sheet, animated: true)
    }

    private func askRecoveryKey(over controller: EnterPinController) {
        let alert = UIAlertController(title: String(localized: "air_lock_use_recovery"), message: nil,
                                      preferredStyle: .alert)
        alert.addTextField {
            $0.placeholder = String(localized: "air_lock_recovery_field")
            // KHANDAQ (accessibility A-56, 27.12.2026): named by the title of its step, as on Android, where the
            // title labels the field; the placeholder stays its hint.
            $0.accessibilityLabel = String(localized: "air_lock_use_recovery")
            $0.autocorrectionType = .no
            $0.autocapitalizationType = .allCharacters
            $0.spellCheckingType = .no
            $0.accessibilityIdentifier = "air.lock.recovery.field"
        }
        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel))
        alert.addAction(UIAlertAction(title: String(localized: "air_lock_use_recovery"), style: .default) {
            [weak self, weak alert] _ in
            self?.useRecoveryKey(alert?.textFields?.first?.text ?? "", over: controller)
        })
        controller.present(alert, animated: true)
    }

    /// A recovery key typed at `controller`: its slot opens, and a new PIN is asked; or the lock says it is not one.
    func useRecoveryKey(_ typed: String, over controller: EnterPinController) {
        let session = self.session()
        let recovered = self.recovered
        PinAuthorizationCoordinator.work.async { [weak self] in
            // KHANDAQ (SEC-01; DESIGN-spaces.md 6): on the one counter; a slip of the keys counts for nothing.
            let attempt = session.attemptRecovery(typed)
            let goesOn = attempt.result.opened.map(recovered)
            DispatchQueue.main.async {
                guard let self = self, self.window.rootViewController === controller else {
                    return
                }
                if attempt.notKey {
                    controller.refuse(String(localized: "air_lock_not_recovery"))
                    return
                }
                guard let opened = attempt.result.opened else {
                    self.wrong(attempt.result, words: String(localized: "air_lock_not_recovery"), at: controller)
                    return
                }
                guard goesOn == true else {
                    controller.refuse(String(localized: "air_lock_open_failed"))
                    return
                }
                self.setNewPin(after: opened)
            }
        }
    }

    private func askProfilePassword(over controller: EnterPinController) {
        let alert = UIAlertController(title: String(localized: "air_lock_use_password"), message: nil,
                                      preferredStyle: .alert)
        alert.addTextField {
            $0.isSecureTextEntry = true
            // KHANDAQ (accessibility A-56, I-27, 27.12.2026): named by the title of its step, as on Android; it had
            // no name. No placeholder, as Android's field has no hint.
            $0.accessibilityLabel = String(localized: "air_lock_use_password")
            $0.accessibilityIdentifier = "air.lock.password.field"
        }
        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel))
        alert.addAction(UIAlertAction(title: String(localized: "air_lock_use_password"), style: .default) {
            [weak self, weak alert] _ in
            self?.useProfilePassword(alert?.textFields?.first?.text ?? "", over: controller)
        })
        controller.present(alert, animated: true)
    }

    /// The profile's password typed at `controller`: right, a new PIN is asked; the answer not before answerFloor.
    /// KHANDAQ (SEC-01; DESIGN-spaces.md 6, 11): tried on the one counter of wrong tries (LockSession.attemptPassword).
    func useProfilePassword(_ typed: String, over controller: EnterPinController) {
        guard let check = passwordCheck() else {
            return
        }
        let sent = ProcessInfo.processInfo.systemUptime
        let session = self.session()
        PinAuthorizationCoordinator.work.async { [weak self] in
            let result = session.attemptPassword { check(typed) }
            let early = sent + LockForgotFlow.answerFloor - ProcessInfo.processInfo.systemUptime
            DispatchQueue.main.asyncAfter(deadline: .now() + max(0, early)) {
                guard let self = self, self.window.rootViewController === controller else {
                    return
                }
                guard result.right else {
                    self.wrong(result, words: String(localized: "air_lock_wrong_password"), at: controller)
                    return
                }
                self.passwordAccepted(typed)
                self.setNewPin(after: nil)
            }
        }
    }

    /// A wrong try of Forgot PIN, answered by the lock it was typed at (wrongTry), or in its words alone.
    private func wrong(_ result: LockSession.Result, words: String, at controller: EnterPinController) {
        if let answer = wrongTry {
            answer(result, words, controller)
        } else if !result.refusedByWait {
            controller.refuse(words)
        }
    }

    private func askErase(over controller: EnterPinController) {
        let erase = AirEraseController()
        let navigation = KhandaqNavigationController(rootViewController: erase)
        erase.onCancel = { [weak navigation] in
            navigation?.dismiss(animated: true)
        }
        erase.onErase = { [weak self, weak navigation] in
            guard let self = self else {
                return
            }
            guard LockErase.app.begin(self.session()) else {
                navigation?.dismiss(animated: true) {
                    let alert = UIAlertController(title: String(localized: "air_lock_erase_failed_title"),
                                                  message: String(localized: "air_lock_erase_failed"),
                                                  preferredStyle: .alert)
                    alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .default))
                    controller.present(alert, animated: true)
                }
                return
            }
            navigation?.dismiss(animated: false)
            self.newPin = nil
            self.erased()
        }
        controller.present(navigation, animated: true)
    }

    /// The new PIN asked in the place of the lock, in the format of the lock there was.
    private func setNewPin(after opened: LockVault.Slot?) {
        willSetNewPin()
        let format = session().format ?? LockVault.formatSix
        let controller = EnterPinController(theme: ThemeAppearance.systemTheme(), state: .setPin, lock: true,
                                            format: format)
        controller.topText = String(localized: "air_lock_set_new_title")
        controller.descriptionText = String(localized: "air_lock_set_new_message")
        newPin = NewPin(opened: opened, first: nil)
        controller.delegate = self
        window.rootViewController = controller
    }

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): the person left while the new PIN was asked or its key shown, and
     the lock's page takes the place of both. The new PIN typed so far goes; a key on its page is kept unseen. A write
     still on its way ends without a page: the key it writes is kept the same way, and one that fails leaves the lock
     as it was.
     */
    func abandon() {
        round += 1
        newPin = nil
        if let shown = keyShown {
            keptKey = shown
            keyShown = nil
        }
    }

    /// Whether the key kept is the one of the slot `opened`, which the PIN of that slot shows again (showKept).
    func keepsKey(of opened: LockVault.Slot?) -> Bool {
        guard let kept = keptKey, let opened = opened else {
            return false
        }
        return kept.slot == opened.index
    }

    /// The key kept over a leave, shown again over `presenter`, then `done`; kept again should the person leave again.
    func showKept(over presenter: UIViewController, done: @escaping () -> Void) {
        guard let kept = keptKey else {
            done()
            return
        }
        keptKey = nil
        show(kept, over: presenter, then: done)
    }

    /// A new key on its page (showKey); once seen, `then`. Nothing goes on from a page the person left (abandon).
    private func show(_ key: NewKey, over presenter: UIViewController, then: @escaping () -> Void) {
        let round = self.round
        keyShown = key
        showKey(key.key, presenter) { [weak self] in
            guard let self = self, self.round == round else {
                return
            }
            self.keyShown = nil
            then()
        }
    }

    /// The new PIN typed twice, then written; the recovery key shown; then the lock opens.
    private func newPinTyped(_ pin: String, controller: EnterPinController) {
        guard var step = newPin else {
            return
        }
        guard let first = step.first else {
            let weak = controller.format == LockVault.formatPassword
                ? LockVault.passwordProblem(pin) != nil
                : LockVault.normalizePin(pin, length: Int(controller.format)).map { LockVault.weakReason($0) != nil } ?? true
            guard !weak else {
                controller.refuse(String(localized: controller.format == LockVault.formatPassword
                                             ? "air_lock_cannot_use_password" : "air_lock_cannot_use_pin"))
                return
            }
            step.first = pin
            newPin = step
            let again = EnterPinController(theme: ThemeAppearance.systemTheme(), state: .validatePin(validPin: pin),
                                           lock: true, format: controller.format)
            again.topText = EnterPinController.repeatTitle(format: controller.format)
            again.delegate = self
            window.rootViewController = again
            return
        }
        guard first == pin else {
            return
        }
        controller.inputEnabled = false
        let session = self.session()
        let format = controller.format
        let held = LockLevelTwo.heldPassword.map { Data($0.utf8) }
        let round = self.round
        PinAuthorizationCoordinator.work.async { [weak self] in
            var key: Data?
            // KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 7.2, 11): while the other space's slots are kept, a new PIN
            // that opens them is refused with the words of a weak one.
            let refused = session.forgotRefusal(pin, slotIndex: step.opened?.index ?? 0) != nil
            if refused {
                // Nothing is written; the new PIN is asked again.
            } else if let opened = step.opened {
                // KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): the new PIN and the space's new key in one write, as
                // Android's remake: a write refused leaves the PIN and the key of before, and the page's "Nothing was
                // written" is true. Before, the PIN was written first and its key after, so a key refused left the new
                // PIN in force under those words.
                let fresh = session.newRecoveryKeyBytes()
                if session.setPinAfterRecovery(opened, to: pin, recoveryKey: fresh) {
                    key = fresh
                }
            } else {
                let levelTwo = session.levelTwo
                // KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): the lock made anew at the level in force with its
                // new key in one write, as Android's remake: a write refused leaves the lock as it was, and the page's
                // "Nothing was written" is true. Before, the lock was made anew first and its key written after, so a
                // key refused left the new lock without one under those words.
                let fresh = session.newRecoveryKeyBytes()
                let level: UInt8 = levelTwo && held != nil ? 2 : 1
                // KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 13.3, D14): a second space stays, with its folder, its
                // PIN and its key: only the main space's slots are sealed again then (setPinAfterPassword). Before,
                // the lock was made anew and the second space erased. The main space's key is a new one, so the Face
                // ID copy goes with the write (9.1).
                if let main = session.setPinAfterPassword(pin, format: format, level: level, recoveryKey: fresh) {
                    // Biometrics, off now, are the main space's again once turned on, as Android's turnOff (9.1).
                    if LockSession.spacesOn {
                        SpaceBiometrics.targetIsSecond = false
                    }
                    // The PIN record of the builds before, if the lock was still that one, goes with the new vault.
                    session.oldPin.clear()
                    if levelTwo, let secret = held {
                        _ = session.writeProfileSecret(main, secret: secret)
                    }
                    key = fresh
                }
            }
            DispatchQueue.main.async {
                guard let self = self else {
                    return
                }
                let written = key.map { NewKey(key: $0, slot: step.opened?.index ?? 0) }
                // KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): the person left while it was written: no page; a
                // key written is kept for the lock to show after the PIN.
                guard self.round == round else {
                    if let written = written {
                        self.keptKey = written
                    }
                    return
                }
                guard let recoveryKey = written else {
                    self.setNewPin(after: step.opened)
                    // A PIN refused (7.2) gets the words of a weak one; a write refused, that nothing was written.
                    let words = refused ? String(localized: format == LockVault.formatPassword
                                                     ? "air_lock_cannot_use_password" : "air_lock_cannot_use_pin")
                                        : String(localized: "air_lock_not_written")
                    (self.window.rootViewController as? EnterPinController)?.refuse(words)
                    return
                }
                self.newPin = nil
                // A key kept from before is the lock's no longer: the one written now takes its place.
                self.keptKey = nil
                let holder = UIViewController()
                holder.view.backgroundColor = ThemeAppearance.placeholderBackgroundColor
                self.window.rootViewController = holder
                self.show(recoveryKey, over: holder) { [weak self] in
                    self?.finished(step.opened)
                }
            }
        }
    }
}

extension LockForgotFlow: EnterPinControllerDelegate {
    func enterPinController(_ controller: EnterPinController, successWithPin pin: String) {
        newPinTyped(pin, controller: controller)
    }

    func enterPinControllerFailure(_ controller: EnterPinController) {
        // The repetition differed: the new PIN is asked again from the start.
        guard let step = newPin else {
            return
        }
        setNewPin(after: step.opened)
        (window.rootViewController as? EnterPinController)?
            .refuse(EnterPinController.mismatchWords(format: controller.format))
    }

    func enterPinController(_ controller: EnterPinController, entered: String) {
        // Only the lock answers a try; the flow sets a PIN.
    }
}
