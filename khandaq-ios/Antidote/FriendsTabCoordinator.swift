// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

protocol FriendsTabCoordinatorDelegate: class {
    func friendsTabCoordinatorOpenChat(_ coordinator: FriendsTabCoordinator, forFriend friend: OCTFriend)
    func friendsTabCoordinatorCall(_ coordinator: FriendsTabCoordinator, toFriend friend: OCTFriend)
    func friendsTabCoordinatorVideoCall(_ coordinator: FriendsTabCoordinator, toFriend friend: OCTFriend)
    /// The incoming requests, where they are answered (the Air list on the phone).
    func friendsTabCoordinatorShowRequests(_ coordinator: FriendsTabCoordinator)
}

class FriendsTabCoordinator: ActiveSessionNavigationCoordinator {
    weak var delegate: FriendsTabCoordinatorDelegate?

    fileprivate weak var toxManager: OCTManager!
    /// The screen that presented your own QR page (New contact, on whichever stack it was pushed), which takes it away.
    fileprivate weak var ownQRHost: UIViewController?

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
        let controller = FriendListController(theme: theme, submanagerObjects: toxManager.objects, submanagerFriends: toxManager.friends, submanagerChats: toxManager.chats, submanagerUser: toxManager.user)
        controller.delegate = self

        installRootViewController(controller)
    }

    /// "New contact" (E11), with an ID already filled in when it came from the Air command line. KHANDAQ (redesign v2,
    /// the tabs): `navigation` is the stack it opens on, the tab Contacts' for the page's New contact; the stack of
    /// Chats otherwise.
    func showAddFriend(prefilledAddress: String?, animated: Bool, on navigation: UINavigationController? = nil) {
        let controller = AirNewContactController(
            submanagerFriends: toxManager.friends,
            submanagerObjects: toxManager.objects,
            submanagerGroups: toxManager.groups,
            ownAddress: toxManager.user.userAddress,
            prefilled: prefilledAddress
        )
        controller.delegate = self

        (navigation ?? navigationController).pushViewController(controller, animated: animated)
    }

    func showRequest(_ request: OCTFriendRequest, animated: Bool) {
        navigationController.popToRootViewController(animated: false)

        let controller = FriendRequestController(theme: theme, request: request, submanagerFriends: toxManager.friends)
        controller.delegate = self

        navigationController.pushViewController(controller, animated: animated)
    }
}

extension FriendsTabCoordinator: FriendListControllerDelegate {
    func friendListController(_ controller: FriendListController, didSelectFriend friend: OCTFriend) {
        let controller = FriendCardController(theme: theme, friend: friend, submanagerObjects: toxManager.objects)
        controller.delegate = self

        navigationController.pushViewController(controller, animated: true)
    }

    func friendListController(_ controller: FriendListController, didSelectRequest request: OCTFriendRequest) {
        showRequest(request, animated: true)
    }

    func friendListControllerAddFriend(_ controller: FriendListController) {
        showAddFriend(prefilledAddress: nil, animated: true)
    }

    func friendListController(_ controller: FriendListController, showQRCodeWithText text: String) {
        let controller = QRViewerController(theme: theme, text: text)
        controller.delegate = self

        let toPresent = KhandaqNavigationController(rootViewController: controller)

        navigationController.present(toPresent, animated: true, completion: nil)
    }
}

extension FriendsTabCoordinator: QRViewerControllerDelegate {
    func qrViewerControllerDidFinishPresenting() {
        // New contact may stand on the stack of Contacts, not this one: it takes away the code it presented.
        let host = ownQRHost ?? navigationController
        ownQRHost = nil
        host.dismiss(animated: true, completion: nil)
    }
}

extension FriendsTabCoordinator: FriendCardControllerDelegate {
    func friendCardControllerChangeNickname(_ controller: FriendCardController, forFriend friend: OCTFriend) {
        let title = String(localized: "nickname")
        let defaultValue = friend.cleanName

        let textController = TextEditController(theme: theme, title: title, defaultValue: defaultValue, validatesName: true, changeTextHandler: {
            [unowned self] newValue -> Void in
            self.toxManager.objects.change(friend, nickname: newValue)

        }, userFinishedEditing: { [unowned self] in
            self.navigationController.popViewController(animated: true)
        })

        navigationController.pushViewController(textController, animated: true)
    }

    func friendCardControllerOpenChat(_ controller: FriendCardController, forFriend friend: OCTFriend) {
        delegate?.friendsTabCoordinatorOpenChat(self, forFriend: friend)
    }

    func friendCardControllerCall(_ controller: FriendCardController, toFriend friend: OCTFriend) {
        delegate?.friendsTabCoordinatorCall(self, toFriend: friend)
    }

    func friendCardControllerVideoCall(_ controller: FriendCardController, toFriend friend: OCTFriend) {
        delegate?.friendsTabCoordinatorVideoCall(self, toFriend: friend)
    }
}

extension FriendsTabCoordinator: FriendRequestControllerDelegate {
    func friendRequestControllerDidFinish(_ controller: FriendRequestController) {
        navigationController.popViewController(animated: true)
    }
}

extension FriendsTabCoordinator: AirNewContactControllerDelegate {
    func newContactScanQR(_ controller: AirNewContactController, take: @escaping ([String]) -> Bool) {
        presentScanner(take: take)
    }

    func newContactOpenChat(_ controller: AirNewContactController, publicKey: String) {
        let friends = toxManager.objects.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", publicKey))
        guard friends.count > 0 else {
            return
        }
        delegate?.friendsTabCoordinatorOpenChat(self, forFriend: friends.firstObject)
    }

    func newContactOpenRequests(_ controller: AirNewContactController) {
        delegate?.friendsTabCoordinatorShowRequests(self)
    }

    func newContactDidFinish(_ controller: AirNewContactController) {
        // KHANDAQ (CNT-13): New contact may stand on the stack of Contacts, not this one: it goes from the stack it
        // stands on. Done took the top of this one away, a conversation open there, and left New contact.
        (controller.navigationController ?? navigationController).popViewController(animated: true)
    }

    /// KHANDAQ (redesign v2, C08; main 17.12, DECISIONS-W1): your own QR page full screen at full brightness, as My
    /// profile and the profile card of Settings open it.
    func newContactShowOwnQR(_ controller: AirNewContactController) {
        guard controller.presentedViewController == nil,
              let viewer = QRViewerController.ownCode(theme: theme, user: toxManager.user, brightness: AirMainScreenBrightness()) else {
            return
        }
        viewer.delegate = self
        let navigation = KhandaqNavigationController(rootViewController: viewer)
        navigation.modalPresentationStyle = .fullScreen
        ownQRHost = controller
        controller.present(navigation, animated: true, completion: nil)
    }
}

extension FriendsTabCoordinator: AddFriendControllerDelegate {
    func addFriendControllerScanQRCode(_ controller: AddFriendController,
                                       validateCodeHandler: @escaping (String) -> Bool,
                                       didScanHander: @escaping (String) -> Void) {
        presentScanner(take: { codes in
            guard let code = codes.first(where: validateCodeHandler) else {
                return false
            }
            didScanHander(code)
            return true
        })
    }

    func addFriendControllerDidFinish(_ controller: AddFriendController) {
        navigationController.popViewController(animated: true)
    }
}

private extension FriendsTabCoordinator {
    /// KHANDAQ (parity CNT-03): the camera of New contact. The codes of each picture go to `take`, the form's; the
    /// camera stops and closes once it took them, and else says there is no ID in them and reads on once that is
    /// closed. Its blocks hold it weakly, so that it goes once it is closed, on a code or by Cancel: a camera that
    /// stayed would turn on again, with no screen of it, each time the app comes back to the foreground.
    func presentScanner(take: @escaping ([String]) -> Bool) {
        let scanner = QRScannerController(theme: theme)

        scanner.didScanStringsBlock = { [unowned self, weak scanner] codes in
            guard let scanner = scanner else {
                return
            }
            if take(codes) {
                scanner.pauseScanning = true
                self.navigationController.dismiss(animated: true, completion: nil)
            }
            else {
                scanner.pauseScanning = true

                let title = String(localized:"error_title")
                let message = String(localized:"add_contact_wrong_qr")
                let button = String(localized:"error_ok_button")

                let alert = UIAlertController(title: title, message: message, preferredStyle: .alert)

                alert.addAction(UIAlertAction(title: button, style: .default) { [weak scanner] _ -> Void in
                    scanner?.pauseScanning = false
                })

                scanner.present(alert, animated: true, completion: nil)
            }
        }

        scanner.cancelBlock = { [unowned self] in
            self.navigationController.dismiss(animated: true, completion: nil)
        }

        let scannerNavCon = KhandaqNavigationController(rootViewController: scanner)
        navigationController.present(scannerNavCon, animated: true, completion: nil)
    }
}
