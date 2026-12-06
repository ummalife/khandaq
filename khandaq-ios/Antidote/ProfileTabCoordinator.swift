// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

protocol ProfileTabCoordinatorDelegate: class {
    func profileTabCoordinatorDelegateLogout(_ coordinator: ProfileTabCoordinator)
    func profileTabCoordinatorDelegateDeleteProfile(_ coordinator: ProfileTabCoordinator)
    func profileTabCoordinatorDelegateDidChangeUserStatus(_ coordinator: ProfileTabCoordinator)
    func profileTabCoordinatorDelegateDidChangeAvatar(_ coordinator: ProfileTabCoordinator)
    func profileTabCoordinatorDelegateDidChangeUserName(_ coordinator: ProfileTabCoordinator)
}

class ProfileTabCoordinator: ActiveSessionNavigationCoordinator, UIAdaptivePresentationControllerDelegate {
    weak var delegate: ProfileTabCoordinatorDelegate?

    /// KHANDAQ (task 18, I3): in a change of the PIN, the main space the current PIN opened; nil while a PIN is set.
    fileprivate var changing: LockVault.Slot?

    fileprivate weak var toxManager: OCTManager!

    /// `navigationController`: on the phone the stack is shared with the Air screen at its root.
    init(theme: Theme, toxManager: OCTManager, navigationController: UINavigationController? = nil) {
        self.toxManager = toxManager

        if let navigationController = navigationController {
            super.init(theme: theme, navigationController: navigationController)
        }
        else {
            super.init(theme: theme)
        }
    }

    override func startWithOptions(_ options: CoordinatorOptions?) {
        installRootViewController(makeMainController())
    }

    /// The phone has no tabs: "You" opens above the Air screen in the shared stack.
    func pushProfile(animated: Bool) {
        navigationController.popToRootViewController(animated: false)
        navigationController.pushViewController(makeMainController(), animated: animated)
    }

    private func makeMainController() -> ProfileMainController {
        let controller = ProfileMainController(theme: theme, submanagerUser: toxManager.user)
        controller.delegate = self
        return controller
    }
}

extension OCTToxErrorSetInfoCode: Error {

}

extension ProfileTabCoordinator: ProfileMainControllerDelegate {
    func profileMainControllerLogout(_ controller: ProfileMainController) {
        delegate?.profileTabCoordinatorDelegateLogout(self)
    }

    func profileMainControllerDeleteProfile(_ controller: ProfileMainController) {
        delegate?.profileTabCoordinatorDelegateDeleteProfile(self)
    }

    func profileMainControllerDidChangeUserName(_ controller: ProfileMainController) {
        delegate?.profileTabCoordinatorDelegateDidChangeUserName(self)
    }

    func profileMainControllerShowProfileDetails(_ controller: ProfileMainController) {
        let controller = ProfileDetailsController(theme: theme, toxManager: toxManager)
        controller.delegate = self
        navigationController.pushViewController(controller, animated: true)
    }

    func profileMainControllerDidChangeAvatar(_ controller: ProfileMainController) {
        delegate?.profileTabCoordinatorDelegateDidChangeAvatar(self)
    }
}

extension ProfileTabCoordinator: ChangeUserStatusControllerDelegate {
    func changeUserStatusController(_ controller: ChangeUserStatusController, selectedStatus: OCTToxUserStatus) {
        toxManager.user.userStatus = selectedStatus
        navigationController.popViewController(animated: true)

        delegate?.profileTabCoordinatorDelegateDidChangeUserStatus(self)
    }
}

extension ProfileTabCoordinator: QRViewerControllerDelegate {
    func qrViewerControllerDidFinishPresenting() {
        navigationController.dismiss(animated: true, completion: nil)
    }
}

extension ProfileTabCoordinator: ChangePasswordControllerDelegate {
    func changePasswordControllerDidFinishPresenting(_ controller: ChangePasswordController) {
        navigationController.dismiss(animated: true, completion: nil)
    }
}

extension ProfileTabCoordinator: ProfileDetailsControllerDelegate {
    func profileDetailsControllerSetPin(_ controller: ProfileDetailsController) {
        changing = nil
        // KHANDAQ (task 18, I3; DESIGN-spaces.md 7.2): a new lock is 6 digits with the vault on; without it, the PIN
        // record of 4 digits as before.
        let controller = EnterPinController(theme: theme, state: .setPin, format: newLockFormat)
        controller.topText = String(localized: "pin_set")
        // What a forgotten PIN means, said before it is set (E20).
        controller.descriptionText = String(localized: "air_pin_set_note")
        controller.delegate = self
        controller.closeHandler = makePinSheetCloseHandler()

        let toPresent = PortraitNavigationController(rootViewController: controller)
        toPresent.isNavigationBarHidden = true
        toPresent.presentationController?.delegate = self
        navigationController.present(toPresent, animated: true, completion: nil)
    }

    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        changing = nil
        NotificationCenter.default.post(name: .khandaqProfileSettingsDidChange, object: nil)
    }

    /// KHANDAQ (task 18, I3; DESIGN-spaces.md 13.3): Change the PIN: the current one at the lock, its tries counted
    /// as at the lock screen, then a new one of the same format and its repetition.
    func profileDetailsControllerChangePin(_ controller: ProfileDetailsController) {
        guard LockSession.vaultOn, let format = lockSession().format else {
            return
        }
        changing = nil
        let controller = EnterPinController(theme: theme, state: .unlock, format: format)
        controller.topText = String(localized: format == LockVault.formatPassword ? "air_lock_enter_password"
                                                                                  : "air_lock_current_pin")
        controller.delegate = self
        controller.closeHandler = makePinSheetCloseHandler()

        let toPresent = PortraitNavigationController(rootViewController: controller)
        toPresent.isNavigationBarHidden = true
        toPresent.presentationController?.delegate = self
        navigationController.present(toPresent, animated: true, completion: nil)
    }

    func profileDetailsControllerChangeLockTimeout(_ controller: ProfileDetailsController) {
        let controller = ChangePinTimeoutController(theme: theme, submanagerObjects: toxManager.objects)
        controller.delegate = self
        navigationController.pushViewController(controller, animated: true)
    }

    func profileDetailsControllerChangePassword(_ controller: ProfileDetailsController) {
        let controller = ChangePasswordController(theme: theme, toxManager: toxManager)
        controller.delegate = self

        let toPresent = UINavigationController(rootViewController: controller)
        navigationController.present(toPresent, animated: true, completion: nil)
    }

}

extension ProfileTabCoordinator: EnterPinControllerDelegate {
    func enterPinController(_ controller: EnterPinController, successWithPin pin: String) {
        guard let presentedNavigation = controller.navigationController else {
            fatalError("wrong state")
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
            fatalError("wrong state")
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
                self?.currentAnswered(result, controller: controller)
            }
        }
    }

    private var newLockFormat: UInt8 {
        return LockSession.vaultOn ? LockVault.formatSix : LockVault.formatFour
    }

    private func lockSession() -> LockSession {
        return LockSession.app(oldPin: ProfileOldPin(objects: toxManager.objects))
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

    private func currentAnswered(_ result: LockSession.Result, controller: EnterPinController) {
        guard let navigation = controller.navigationController else {
            return
        }
        controller.inputEnabled = true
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
        guard changing != nil else {
            let weak = controller.format == LockVault.formatPassword
                ? LockVault.passwordProblem(pin) != nil
                : LockVault.normalizePin(pin, length: Int(controller.format)).map { LockVault.weakReason($0) != nil } ?? true
            weak ? controller.refuse(refused) : next()
            return
        }
        controller.inputEnabled = false
        let session = lockSession()
        PinAuthorizationCoordinator.work.async {
            let refusal = session.changeRefusal(pin)
            DispatchQueue.main.async {
                controller.inputEnabled = true
                refusal != nil ? controller.refuse(refused) : next()
            }
        }
    }

    /// The lock written: the vault made, or the main slot sealed again in a change, off the main thread; without the
    /// vault, the PIN record of the profile.
    private func write(_ pin: String, format: UInt8, controller: EnterPinController, navigation: UINavigationController) {
        guard LockSession.vaultOn else {
            let settings = toxManager.objects.getProfileSettings()
            settings.unlockPinCode = pin
            toxManager.objects.saveProfileSettings(settings)
            finish(changed: false)
            return
        }
        controller.inputEnabled = false
        let session = lockSession()
        let main = changing
        PinAuthorizationCoordinator.work.async { [weak self] in
            let done: Bool
            if let main = main {
                done = session.changePin(main, to: pin)
            } else {
                done = session.make(pin, format: format) != nil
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
                if main == nil {
                    // A new lock is the vault: no PIN record beside it.
                    let settings = self.toxManager.objects.getProfileSettings()
                    if settings.unlockPinCode != nil {
                        settings.unlockPinCode = nil
                        self.toxManager.objects.saveProfileSettings(settings)
                    }
                }
                self.finish(changed: main != nil)
            }
        }
    }

    private func finish(changed: Bool) {
        changing = nil
        navigationController.dismiss(animated: true) { [weak self] in
            NotificationCenter.default.post(name: .khandaqProfileSettingsDidChange, object: nil)
            guard changed, let self = self else {
                return
            }
            let alert = UIAlertController(title: nil, message: String(localized: "air_lock_changed"),
                                          preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .default))
            self.navigationController.present(alert, animated: true)
        }
    }

    // KHANDAQ (Figma): X button on the set-PIN sheet; mirrors the interactive swipe-dismiss path
    // (presentationControllerDidDismiss) which also posts the settings-changed notification.
    private func makePinSheetCloseHandler() -> () -> Void {
        return { [weak self] in
            self?.changing = nil
            self?.navigationController.dismiss(animated: true) {
                NotificationCenter.default.post(name: .khandaqProfileSettingsDidChange, object: nil)
            }
        }
    }
}

extension ProfileTabCoordinator: ChangePinTimeoutControllerDelegate {
    func changePinTimeoutControllerDone(_ controller: ChangePinTimeoutController) {
        navigationController.popViewController(animated: true)
    }
}
