// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

protocol PrimaryIpadControllerDelegate: class {
    func primaryIpadController(_ controller: PrimaryIpadController, didSelectChat chat: OCTChat)
    func primaryIpadController(_ controller: PrimaryIpadController, didRequestGroupInfo chat: OCTChat)
    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5.1): Info of a person's row: the chat with its dossier open.
    func primaryIpadController(_ controller: PrimaryIpadController, didRequestPersonInfo chat: OCTChat)
    /// KHANDAQ (X-1): Invite to group > To new group: New group with the contact chosen on it.
    func primaryIpadController(_ controller: PrimaryIpadController, didRequestNewGroupWith friend: OCTFriend)
    func primaryIpadControllerShowFriends(_ controller: PrimaryIpadController)
    func primaryIpadControllerShowSettings(_ controller: PrimaryIpadController)
    func primaryIpadControllerShowProfile(_ controller: PrimaryIpadController)
}

/**
    Controller for the iPad that is displayed as primary split controller
 */
class PrimaryIpadController: UIViewController {
    weak var delegate: PrimaryIpadControllerDelegate?

    var userStatus: UserStatus = .offline {
        didSet {
            navigationView.avatarView.userStatusView.userStatus = userStatus
        }
    }

    var userAvatar: UIImage? {
        didSet {
            if let image = userAvatar {
                navigationView.avatarView.imageView.image = image
            }
            else {
                navigationView.avatarView.imageView.image = UIImage.templateNamed("tab-bar-profile")
            }
        }
    }

    var userName: String? {
        didSet {
            navigationView.label.text = userName
            updateProfileMenuRepresentation()
        }
    }

    var friendsBadgeText: String? {
        didSet {
            friendsButton.badgeText = friendsBadgeText
        }
    }

    fileprivate let theme: Theme
    fileprivate weak var submanagerChats: OCTSubmanagerChats!
    fileprivate weak var submanagerGroups: OCTSubmanagerGroups!
    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!

    fileprivate var navigationView: iPadNavigationView!
    fileprivate var profileItem: UIBarButtonItem?
    fileprivate var friendsButton: iPadFriendsButton!

    fileprivate var tableManager: ChatListTableManager!
    fileprivate weak var submanagerFriends: OCTSubmanagerFriends?
    /// KHANDAQ (CNT-07 and CNT-12 on the iPad, docs/MESSAGE-MENU.md 5.1): the bar while choosing several chats, as the
    /// iPhone's list has it (ChatListController): Cancel, "Selected: N" and Delete in the danger colour.
    fileprivate var cancelChoiceButton: UIBarButtonItem!
    fileprivate var deleteChosenButton: UIBarButtonItem!
    fileprivate var restingRightItem: UIBarButtonItem?
    /// KHANDAQ (PWR-01, inbox #87): while the list shows, once a second, whether a sheet, an alert or a call came over
    /// it or went, or a chat beside it, which UIKit does not tell the list (IdleIterationPolicy).
    fileprivate var paceCheck: ForegroundTimer?

    /// KHANDAQ (X-1): `submanagerFriends` gives the menu of a person's row its Remove contact.
    init(theme: Theme, submanagerChats: OCTSubmanagerChats, submanagerGroups: OCTSubmanagerGroups, submanagerObjects: OCTSubmanagerObjects,
         submanagerFriends: OCTSubmanagerFriends? = nil) {
        self.theme = theme
        self.submanagerChats = submanagerChats
        self.submanagerGroups = submanagerGroups
        self.submanagerObjects = submanagerObjects
        self.submanagerFriends = submanagerFriends

        super.init(nibName: nil, bundle: nil)

        addNavigationButtons()

        edgesForExtendedLayout = UIRectEdge()
        friendsButton = iPadFriendsButton(theme: theme)
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func loadView() {
        loadViewWithBackgroundColor(theme.colorForType(.NormalBackground))

        setupButtons()
        createTableView()
        installConstraints()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        refreshGroupPeersInList()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        // KHANDAQ (PWR-01, inbox #87): the idle pace while the list is calm, with no chat open beside it.
        IdleIterationPolicy.listShown(self, true)
        paceCheck?.invalidate()
        paceCheck = ForegroundTimer(interval: 1) {
            IdleIterationPolicy.screensChanged()
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        paceCheck?.invalidate()
        paceCheck = nil
        IdleIterationPolicy.listShown(self, false)
    }

    /// KHANDAQ (CNT-07 and CNT-12 on the iPad, docs/MESSAGE-MENU.md 5.1): choosing several chats, started by Select of a
    /// row's menu, ended by Cancel, by Delete, or once nothing is chosen any more.
    override func setEditing(_ editing: Bool, animated: Bool) {
        guard editing != isEditing else {
            return
        }
        super.setEditing(editing, animated: animated)
        tableManager.tableView.setEditing(editing, animated: animated)
        if editing {
            restingRightItem = navigationItem.rightBarButtonItem
            navigationItem.leftBarButtonItem = cancelChoiceButton
            navigationItem.rightBarButtonItem = deleteChosenButton
        }
        else {
            tableManager.endChoice()
            navigationItem.leftBarButtonItem = profileItem
            navigationItem.rightBarButtonItem = restingRightItem
        }
        updateChoiceBar()
    }

    /// The title counts the chats chosen, and Delete takes them while there is one.
    func updateChoiceBar() {
        let count = tableManager?.chosenIds.count ?? 0
        deleteChosenButton.isEnabled = count > 0
        navigationItem.title = isEditing && count > 0 ? String(localized: "air_selected_format", count) : nil
    }

    @objc func cancelChoicePressed() {
        setEditing(false, animated: true)
    }

    @objc func deleteChosenPressed() {
        let count = tableManager.chosenIds.count
        guard count > 0 else {
            return
        }
        // The iPhone's question (ChatListController.deleteSelectedPressed).
        let sheet = AirConfirm.sheet(title: String(localized: "delete_selected_chats_title", count),
                                     message: String(localized: "air_delete_chats_message"),
                                     verb: String(localized: "alert_delete"),
                                     source: view) { [weak self] in
            guard let self = self else {
                return
            }
            self.tableManager.deleteChosenChats()
            self.setEditing(false, animated: true)
        }
        present(sheet, animated: true, completion: nil)
    }
}

// MARK: Actions
extension PrimaryIpadController {
    func friendsButtonPressed() {
        delegate?.primaryIpadControllerShowFriends(self)
    }

    @objc func settingsButtonPressed() {
        delegate?.primaryIpadControllerShowSettings(self)
    }

    func profileButtonPressed() {
        delegate?.primaryIpadControllerShowProfile(self)
    }
}

extension PrimaryIpadController: ChatListTableManagerDelegate {
    func chatListTableManager(_ manager: ChatListTableManager, didSelectChat chat: OCTChat) {
        delegate?.primaryIpadController(self, didSelectChat: chat)
    }

    func chatListTableManager(_ manager: ChatListTableManager, presentAlertController controller: UIAlertController) {
        // An action sheet on an iPad needs a source: the list's screen, from below, when the question has none.
        AirConfirm.placeIfLoose(controller, at: view)
        present(controller, animated: true, completion: nil)
    }

    func chatListTableManagerWasUpdated(_ manager: ChatListTableManager) {
        // nope
    }

    func chatListTableManager(_ manager: ChatListTableManager, didRequestGroupInfo chat: OCTChat) {
        delegate?.primaryIpadController(self, didRequestGroupInfo: chat)
    }

    func chatListTableManager(_ manager: ChatListTableManager, didRequestPersonInfo chat: OCTChat) {
        delegate?.primaryIpadController(self, didRequestPersonInfo: chat)
    }

    func chatListTableManager(_ manager: ChatListTableManager, didRequestNewGroupWith friend: OCTFriend) {
        delegate?.primaryIpadController(self, didRequestNewGroupWith: friend)
    }

    func chatListTableManager(_ manager: ChatListTableManager, present controller: UIViewController) {
        // A sheet on an iPad needs a source: the list's screen, from below, when it has none.
        AirConfirm.placeIfLoose(controller, at: view)
        present(controller, animated: true, completion: nil)
    }

    func chatListTableManagerSelectionDidChange(_ manager: ChatListTableManager) {
        // KHANDAQ (CNT-07, docs/MESSAGE-MENU.md 5.1): taking away the last chat chosen, or the last row chosen leaving
        // the list, ends the choice.
        if isEditing && manager.chosenIds.isEmpty {
            setEditing(false, animated: true)
            return
        }
        updateChoiceBar()
    }

    func chatListTableManager(_ manager: ChatListTableManager, didRequestSelectionStartingAt indexPath: IndexPath) {
        setEditing(true, animated: true)
        manager.beginChoice(at: indexPath)
        updateChoiceBar()
    }
}

private extension PrimaryIpadController {
    func addNavigationButtons() {
        // none for now
        navigationView = iPadNavigationView(theme: theme)
        navigationView.didTapHandler = profileButtonPressed
        let profile = UIBarButtonItem(customView: navigationView)
        profileItem = profile
        navigationItem.leftBarButtonItem = profile
        updateProfileMenuRepresentation()

        // KHANDAQ (TF 143033): named, for the menu behind "⋯" of an iOS 26 bar and for VoiceOver.
        let settings = UIBarButtonItem(
                image: UIImage(named: "tab-bar-settings"),
                style: .plain,
                target: self,
                action: #selector(PrimaryIpadController.settingsButtonPressed))
        settings.title = String(localized: "settings_title")
        settings.accessibilityLabel = settings.title
        navigationItem.rightBarButtonItem = settings

        cancelChoiceButton = UIBarButtonItem(title: String(localized: "alert_cancel"), style: .plain, target: self,
                                             action: #selector(PrimaryIpadController.cancelChoicePressed))
        cancelChoiceButton.tintColor = KQColor.bar(.barInk, or: KQColor.ink)
        deleteChosenButton = UIBarButtonItem(title: String(localized: "alert_delete"), style: .done, target: self,
                                             action: #selector(PrimaryIpadController.deleteChosenPressed))
        deleteChosenButton.tintColor = KQColor.bar(.barDanger, or: KQColor.danger)
    }

    /// KHANDAQ (TF 143033): the profile (photo, name, status) stays a view of its own in the bar; in the menu behind
    /// "⋯" of an iOS 26 bar, which cannot show a custom view, it is your name, which opens the profile as a tap does.
    func updateProfileMenuRepresentation() {
        guard let item = profileItem else {
            return
        }
        if #available(iOS 16.0, *) {
            let name = userName ?? ""
            item.menuRepresentation = UIAction(title: name.isEmpty ? String(localized: "profile_title") : name,
                                               image: UIImage(systemName: "person.crop.circle")) { [weak self] _ in
                self?.profileButtonPressed()
            }
        }
    }

    func setupButtons() {
        friendsButton.didTapHandler = friendsButtonPressed
        view.addSubview(friendsButton)
    }

    func createTableView() {
        let tableView = UITableView()
        tableView.estimatedRowHeight = 44.0
        tableView.backgroundColor = theme.colorForType(.NormalBackground)
        tableView.sectionIndexColor = theme.colorForType(.LinkText)
        ThemeChrome.installZeroHeightTableFooter(in: tableView, theme: theme)

        view.addSubview(tableView)

        tableView.register(ChatListCell.self, forCellReuseIdentifier: ChatListCell.staticReuseIdentifier)

        tableManager = ChatListTableManager(theme: theme, tableView: tableView, submanagerChats: submanagerChats, submanagerGroups: submanagerGroups, submanagerObjects: submanagerObjects)
        tableManager.delegate = self
        tableManager.submanagerFriends = submanagerFriends
    }

    func installConstraints() {
        friendsButton.snp.makeConstraints {
            $0.top.equalTo(view)
            $0.leading.trailing.equalTo(view)
            $0.height.equalTo(60.0)
        }

        tableManager.tableView.snp.makeConstraints {
            $0.top.equalTo(friendsButton.snp.bottom)
            $0.leading.trailing.bottom.equalTo(view)
        }
    }

    func refreshGroupPeersInList() {
        tableManager.refreshGroupPeerCounts()
        tableManager.tableView.reloadData()
    }
}
