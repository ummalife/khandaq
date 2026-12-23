// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

protocol FriendCardControllerDelegate: class {
    func friendCardControllerChangeNickname(_ controller: FriendCardController, forFriend friend: OCTFriend)
    func friendCardControllerOpenChat(_ controller: FriendCardController, forFriend friend: OCTFriend)
    func friendCardControllerCall(_ controller: FriendCardController, toFriend friend: OCTFriend)
    func friendCardControllerVideoCall(_ controller: FriendCardController, toFriend friend: OCTFriend)
}

class FriendCardController: StaticTableController {
    weak var delegate: FriendCardControllerDelegate?

    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!

    fileprivate let cardTheme: Theme
    fileprivate let friend: OCTFriend

    fileprivate let avatarManager: AvatarManager
    fileprivate var friendToken: RLMNotificationToken?

    fileprivate let avatarModel: StaticTableAvatarCellModel
    fileprivate let chatButtonsModel: StaticTableChatButtonsCellModel
    fileprivate let nicknameModel: StaticTableDefaultCellModel
    fileprivate let nameModel: StaticTableDefaultCellModel
    fileprivate let statusMessageModel: StaticTableDefaultCellModel
    fileprivate let publicKeyModel: StaticTableDefaultCellModel

    init(theme: Theme, friend: OCTFriend, submanagerObjects: OCTSubmanagerObjects) {
        self.submanagerObjects = submanagerObjects
        self.cardTheme = theme
        self.friend = friend

        self.avatarManager = AvatarManager(theme: theme)

        avatarModel = StaticTableAvatarCellModel()
        chatButtonsModel = StaticTableChatButtonsCellModel()
        nicknameModel = StaticTableDefaultCellModel()
        nameModel = StaticTableDefaultCellModel()
        statusMessageModel = StaticTableDefaultCellModel()
        publicKeyModel = StaticTableDefaultCellModel()

        super.init(theme: theme, style: .plain, model: [
            [
                avatarModel,
                chatButtonsModel,
            ],
            [
                nicknameModel,
                nameModel,
                statusMessageModel,
            ],
            [
                publicKeyModel,
            ],
            // KHANDAQ (#iOS): the "Tox Capabilities" row (MSGV2/H264/FTV2 …) is internal debug info that
            // means nothing to users — removed from the contact card.
        ])

        updateModels()
    }

    deinit {
        friendToken?.invalidate()
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()

        // (Circle back button installed centrally by StaticTableController.viewDidLoad.)

        let predicate = NSPredicate(format: "uniqueIdentifier == %@", friend.uniqueIdentifier)
        let results = submanagerObjects.friends(predicate: predicate)
        friendToken = results.addNotificationBlock { [unowned self] change in
            switch change {
                case .initial:
                    break
                case .update:
                    self.updateModels()
                    self.reloadTableView()
                case .error(let error):
                    fatalError("\(error)")
            }
        }
    }
}

private extension FriendCardController {
    func updateModels() {
        // KHANDAQ design (Figma): the header reads "Профиль"; the contact's display name sits under
        // the avatar instead of in the navigation title.
        title = String(localized: "profile_title")

        if let data = friend.avatarData {
            avatarModel.avatar = UIImage(data: data)
        }
        else {
            avatarModel.avatar = avatarManager.avatarFromString(
                    friend.displayName,
                    diameter: StaticTableAvatarCellModel.Constants.AvatarImageSize)
        }
        avatarModel.name = friend.displayName
        avatarModel.userInteractionEnabled = false

        chatButtonsModel.chatButtonHandler = { [unowned self] in
            self.delegate?.friendCardControllerOpenChat(self, forFriend: self.friend)
        }
        chatButtonsModel.callButtonHandler = { [unowned self] in
            self.delegate?.friendCardControllerCall(self, toFriend: self.friend)
        }
        chatButtonsModel.videoButtonHandler = { [unowned self] in
            self.delegate?.friendCardControllerVideoCall(self, toFriend: self.friend)
        }
        chatButtonsModel.chatButtonEnabled = true
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): both on for somebody whose presence shows
        // approximately; a call that cannot go says so after the tap.
        let callable = OnlineSeenRules.offeredAsOnline(online: friend.isConnected, approximate: OnlineSeenNow.contact(friend))
        chatButtonsModel.callButtonEnabled = callable
        chatButtonsModel.videoButtonEnabled = callable

        nicknameModel.title = String(localized: "nickname")
        nicknameModel.value = friend.displayName
        nicknameModel.rightImageType = .arrow
        nicknameModel.didSelectHandler = { [unowned self] _ -> Void in
            self.delegate?.friendCardControllerChangeNickname(self, forFriend: self.friend)
        }

        nameModel.title = String(localized: "name")
        nameModel.value = NameDisplay.clean(friend.name)
        nameModel.userInteractionEnabled = false

        statusMessageModel.title = String(localized: "status_message")
        statusMessageModel.value = friend.statusMessage
        statusMessageModel.userInteractionEnabled = false

        publicKeyModel.title = String(localized: "public_key")
        publicKeyModel.value = sanitizeAddressInput(friend.publicKey)
        publicKeyModel.userInteractionEnabled = false
        publicKeyModel.canCopyValue = true
        // KHANDAQ (29.11.2026, DESIGN-contact-ids.md §2): Copy puts what it puts on the contact's screen on an iPhone (the
        // dossier): their whole ID once it is known, else their key. It put the key the row shows.
        let copy = AirContactCopy.of(address: friend.address, publicKey: friend.publicKey)
        publicKeyModel.copyText = copy.text
        publicKeyModel.copyDone = copy.done
        // KHANDAQ (#iOS): "Tox Capabilities" row removed — internal debug info, not shown to users.
    }

    func capabilitiesToString(_ cap: NSNumber) -> String {
        var ret: String = "BASIC"
        if ((UInt(cap) & 1) > 0) {
            ret = ret + " CAPABILITIES"
        }
        if ((UInt(cap) & 2) > 0) {
            ret = ret + " MSGV2"
        }
        if ((UInt(cap) & 4) > 0) {
            ret = ret + " H264"
        }
        if ((UInt(cap) & 8) > 0) {
            ret = ret + " MSGV3"
        }
        if ((UInt(cap) & 16) > 0) {
            ret = ret + " FTV2"
        }
        return ret;
    }

}

/// KHANDAQ (23.12.2026): a contact's card is pushed once while a change of its stack runs its course
/// (StackScreenSubject).
extension FriendCardController: StackScreenSubject {
    var stackSubject: String? {
        return friend.isInvalidated ? nil : "contact:" + friend.uniqueIdentifier
    }
}
