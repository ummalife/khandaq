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

class ProfileTabCoordinator: ActiveSessionNavigationCoordinator {
    weak var delegate: ProfileTabCoordinatorDelegate?

    fileprivate weak var toxManager: OCTManager!
    /// KHANDAQ (Password and PIN, 26.12.2026): the sheets behind the Lock screen of the row Lock, while it is open.
    fileprivate var lockFlow: AirLockSettingsFlow?
    /// KHANDAQ (Password and PIN, 26.12.2026): the lock of this phone with the PIN record of the profile, whose format
    /// says on My profile what Log out means; a test gives one on folders of its own.
    var makeLockSession: (OCTSubmanagerObjects?) -> LockSession = { objects in
        LockSession.app(oldPin: ProfileOldPin(objects: objects))
    }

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
        controller.lockFormat = { [weak self] in
            guard let self = self else {
                return nil
            }
            return self.makeLockSession(self.toxManager?.objects).format
        }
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
    /// KHANDAQ (task 18, I4): the PIN and its sheets moved to Settings > Privacy > Lock (AirLockSettingsFlow); the
    /// profile password stays here.
    func profileDetailsControllerChangePassword(_ controller: ProfileDetailsController) {
        let controller = ChangePasswordController(theme: theme, toxManager: toxManager)
        controller.delegate = self

        let toPresent = KhandaqNavigationController(rootViewController: controller)
        navigationController.present(toPresent, animated: true, completion: nil)
    }

    /// KHANDAQ (Password and PIN, 26.12.2026; DESIGN-spaces.md 13.2): the row Lock opens the Lock screen of Settings >
    /// Privacy, with its flow, for the profile open now.
    func profileDetailsControllerShowLock(_ controller: ProfileDetailsController) {
        let flow = AirLockSettingsFlow(theme: theme, objects: toxManager?.objects,
                                       navigationController: navigationController)
        lockFlow = flow
        navigationController.pushViewController(flow.makeController(), animated: true)
    }
}
