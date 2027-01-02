// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

protocol ChatListControllerDelegate: class {
    func chatListController(_ controller: ChatListController, didSelectChat chat: OCTChat)
    func chatListController(_ controller: ChatListController, didRequestGroupInfo chat: OCTChat)
    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5.1): Info of a person's row: the chat with its dossier open.
    func chatListController(_ controller: ChatListController, didRequestPersonInfo chat: OCTChat)
    /// KHANDAQ (X-1, section 5.1): Invite to group > To new group: New group with the contact chosen on it.
    func chatListController(_ controller: ChatListController, didRequestNewGroupWith friend: OCTFriend)
    func chatListControllerDidRequestCreateGroup(_ controller: ChatListController)
    func chatListControllerDidRequestCreatePrivateGroup(_ controller: ChatListController)
    func chatListControllerDidRequestJoinGroup(_ controller: ChatListController)
    /// "Join a group" with the key the command line holds.
    func chatListController(_ controller: ChatListController, didRequestJoinGroupWithKey key: String)
    func chatListControllerDidRequestScanGroupQR(_ controller: ChatListController)
    /// KHANDAQ (redesign v2, C02): Scan QR of the command line: a Khandaq link goes through the router, an ID or a
    /// group key comes back to the line (takeScanned).
    func chatListControllerDidRequestScan(_ controller: ChatListController)
    /// The "you" block: your profile.
    func chatListControllerDidRequestProfile(_ controller: ChatListController)
    func chatListControllerDidRequestSettings(_ controller: ChatListController)
    /// "New contact", with the ID already parsed when one was pasted into the command line.
    func chatListController(_ controller: ChatListController, didRequestAddContactWithAddress address: String?)
    /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.8): Open the setting of the empty filter Online under Nobody:
    /// Settings > Privacy.
    func chatListControllerDidRequestPrivacySettings(_ controller: ChatListController)
}

/**
 The phone's main screen, "Air" (design/redesign/02-plan.md, screens 1 to 4): you and your node, the
 command line, the filters, and one list of everyone you can write to, split by whether a message sent
 now would arrive now. It replaces the four tabs: profile and settings open from the "you" block, a new
 contact or group from "+", and contacts live in the same list as conversations.
 */
class ChatListController: UIViewController {
    weak var delegate: ChatListControllerDelegate?

    fileprivate let theme: Theme
    fileprivate weak var submanagerUser: OCTSubmanagerUser!

    fileprivate let header = AirHeaderView()
    /// KHANDAQ (0.2.57): under the header, the band of no network (AirNetworkNotice), in a stack of its own
    /// so the list takes its room back while it is gone.
    fileprivate let networkBand = AirNetworkBandView()
    /// KHANDAQ (names, docs/NAMES.md §3.5): over the list while an own name kept from before the rules breaks one.
    fileprivate let ownNameBanner = OwnNameBannerView()
    fileprivate let networkStack = UIStackView()
    /// KHANDAQ (redesign v2, C02; on Android 4602bd72f): the band of no network stands above the header, where the kit
    /// puts its .netstrip; the banner of the own name stays under the header.
    fileprivate let bandStack = UIStackView()
    /// KHANDAQ (task 56, APP-15 level 2b): on a person's bars the top of Chats stands on the bar from the top of the
    /// screen, under the status bar and the band, to the foot of the header's top row, the width of the screen; clear
    /// on a side with no bars.
    fileprivate let barGround = UIView()

    /// Your tile in the "you" block, where "You" grows from (AirYouTransition).
    var youTile: UIView {
        return header.selfView.tileView
    }
    fileprivate let tableView = UITableView(frame: .zero, style: .plain)
    /// "New contact with this ID" over the list while the command line holds the start of an ID.
    fileprivate let commandIdRow = AirCommandIdRow()
    /// "Join the group with this key" over it while the line holds exactly a group key's 64 characters.
    fileprivate let commandGroupRow = AirCommandIdRow(kind: .group)
    /// KHANDAQ (26.11.2026): in place of "New contact with this ID" when the 64 characters are the key of a member of
    /// one of our groups: "«B» in the group «G»: Send a contact request" (DESIGN-group-contacts-private-mentions.md).
    fileprivate let commandMemberRow = AirCommandIdRow(kind: .member)
    fileprivate var commandMember: AirGroupMemberMatch?
    /// KHANDAQ (PWR-01, inbox #87): while the list shows, once a second, whether a sheet, an alert or a call came over
    /// it or went, which UIKit does not tell the screen under it (IdleIterationPolicy).
    fileprivate var paceCheck: ForegroundTimer?
    fileprivate lazy var commandHeader: UIView = {
        let header = UIView()
        let stack = UIStackView(arrangedSubviews: [commandGroupRow, commandMemberRow, commandIdRow])
        stack.axis = .vertical
        header.addSubview(stack)
        stack.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        return header
    }()
    fileprivate var commandIdHex: String?
    fileprivate weak var submanagerObjectsForCommand: OCTSubmanagerObjects?
    fileprivate weak var submanagerGroupsForCommand: OCTSubmanagerGroups?
    fileprivate var dataSource: AirListDataSource!
    fileprivate var emptyView: AirEmptyView?
    fileprivate var emptyState: AirEmptyState?
    fileprivate var emptyViewWidth: CGFloat = 0
    fileprivate var network = AirNetworkState.connecting
    /// Set by the end of first launch ("Add the first person", E19): the command line takes the
    /// keyboard the first time this screen appears, ready for an ID or a name.
    var focusesCommandLineOnAppear = false

    /// KHANDAQ (task 23): the column the list stands in, and its width.
    fileprivate let listColumn = UILayoutGuide()
    fileprivate var listColumnWidth: Constraint?

    fileprivate var cancelEditButton: UIBarButtonItem!
    fileprivate var deleteSelectedButton: UIBarButtonItem!
    /// KHANDAQ (tester 8250): what was under the finger when the filter swipe began.
    fileprivate var filterPanStartedOnRowWithActions = false
    fileprivate var filterPanFoundRowActionsOpen = false
    /// KHANDAQ (18.12.2026): whether the strip of pills could still scroll itself toward each side when a swipe on the
    /// header began there (AirHeaderView.stripScrollsItself): a finger moving left, a finger moving right.
    fileprivate var headerPanStripTakes = (left: false, right: false)
    fileprivate weak var headerFilterPan: UIPanGestureRecognizer?

    init(theme: Theme,
         submanagerChats: OCTSubmanagerChats,
         submanagerGroups: OCTSubmanagerGroups,
         submanagerObjects: OCTSubmanagerObjects,
         submanagerFriends: OCTSubmanagerFriends,
         submanagerUser: OCTSubmanagerUser) {
        self.theme = theme
        self.submanagerUser = submanagerUser
        self.submanagerObjectsForCommand = submanagerObjects
        self.submanagerGroupsForCommand = submanagerGroups

        super.init(nibName: nil, bundle: nil)

        dataSource = AirListDataSource(theme: theme,
                                       tableView: tableView,
                                       submanagerChats: submanagerChats,
                                       submanagerGroups: submanagerGroups,
                                       submanagerObjects: submanagerObjects,
                                       submanagerFriends: submanagerFriends)
        dataSource.delegate = self

        title = String(localized: "chats_title")
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    override func loadView() {
        let root = UIView()
        root.backgroundColor = KQColor.surface
        root.accessibilityIdentifier = "air.root"
        view = root

        barGround.backgroundColor = KQColor.bar(.bar, or: .clear)
        barGround.isUserInteractionEnabled = false
        view.addSubview(barGround)
        view.addSubview(tableView)
        view.addSubview(header)
        bandStack.axis = .vertical
        bandStack.addArrangedSubview(networkBand)
        view.addSubview(bandStack)
        networkStack.axis = .vertical
        ownNameBanner.isHidden = true
        ownNameBanner.onFix = { [weak self] in
            self?.fixOwnName()
        }
        ownNameBanner.onClose = { [weak self] in
            OwnNameLegacy.closedForSession = true
            self?.refreshOwnNameBanner()
        }
        networkStack.addArrangedSubview(ownNameBanner)
        view.addSubview(networkStack)
        networkBand.layoutHost = { [weak self] in
            self?.view.layoutIfNeeded()
        }

        // KHANDAQ (task 23): the list stands in a column no wider than the text measure, in the middle of a wider
        // screen (an iPad, a large window; design/DESIGN.md "Air on the phone"); a phone keeps it edge to edge. Its
        // width is a required constant set before each layout (viewWillLayoutSubviews).
        view.addLayoutGuide(listColumn)
        listColumn.snp.makeConstraints {
            $0.top.bottom.centerX.equalTo(view)
            listColumnWidth = $0.width.equalTo(min(UIScreen.main.bounds.width, KQSize.textMeasure)).constraint
        }
        bandStack.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide)
            $0.leading.trailing.equalTo(listColumn)
            // No height of its own while the band is gone; weaker than any content.
            $0.height.equalTo(0).priority(UILayoutPriority.defaultLow.rawValue - 1)
        }
        header.snp.makeConstraints {
            $0.top.equalTo(bandStack.snp.bottom)
            $0.leading.trailing.equalTo(listColumn)
        }
        barGround.snp.makeConstraints {
            $0.top.left.right.equalToSuperview()
            $0.bottom.equalTo(header.barGround.snp.bottom)
        }
        networkStack.snp.makeConstraints {
            $0.top.equalTo(header.snp.bottom)
            $0.leading.trailing.equalTo(listColumn)
            // No height of its own while the band is gone; weaker than any content.
            $0.height.equalTo(0).priority(UILayoutPriority.defaultLow.rawValue - 1)
        }
        tableView.snp.makeConstraints {
            $0.top.equalTo(networkStack.snp.bottom)
            $0.leading.trailing.equalTo(listColumn)
            $0.bottom.equalToSuperview()
        }

        configureHeader()
        configureEditing()
        installFilterSwipeGesture()

        NotificationCenter.default.addObserver(self,
                                               selector: #selector(keyboardWillChangeFrame(_:)),
                                               name: NSNotification.Name.UIKeyboardWillChangeFrame,
                                               object: nil)
        NotificationCenter.default.addObserver(self,
                                               selector: #selector(networkNoticeDidChange),
                                               name: AirNetworkNotice.didChange,
                                               object: nil)
        // KHANDAQ (task 15): the dot on Settings for a new version.
        NotificationCenter.default.addObserver(self,
                                               selector: #selector(updateDidChange),
                                               name: UpdateFlow.didChange,
                                               object: nil)
        // KHANDAQ (task 18, I4): Lock in the header follows the lock being turned on or off.
        NotificationCenter.default.addObserver(self,
                                               selector: #selector(refreshLock),
                                               name: .khandaqProfileSettingsDidChange,
                                               object: nil)
        // KHANDAQ (docs/KEEP-HISTORY.md): the notice of the history that waited under a lock shows as the lock goes.
        NotificationCenter.default.addObserver(self,
                                               selector: #selector(lockCoverDidChange),
                                               name: .khandaqLockCoverDidChange,
                                               object: nil)
    }

    override func viewWillLayoutSubviews() {
        super.viewWillLayoutSubviews()
        listColumnWidth?.update(offset: min(view.bounds.width, KQSize.textMeasure))
    }

    /// KHANDAQ (task 56, APP-15 level 2b): the list stands under the status bar with its top (barGround), the bar of
    /// its stack hidden: the icons by a person's bars on the side on the screen, else the system's.
    override var preferredStatusBarStyle: UIStatusBarStyle {
        return ThemeChrome.statusBarStyle(for: traitCollection)
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.userInterfaceStyle != traitCollection.userInterfaceStyle {
            setNeedsStatusBarAppearanceUpdate()
        }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        // The screens pushed from here (You, Settings, a conversation) show only the chevron: where
        // "Chats" does not fit, at the large text sizes, UIKit put the system "Back" in its place,
        // which does not follow the in-app language. VoiceOver still reads "Chats".
        navigationItem.backButtonDisplayMode = .minimal
        refreshSelf()
        header.selfView.setNetwork(network, animated: false)
        networkBand.follow(AirNetworkNotice.shared, animated: false)
        header.setFilter(dataSource.filter)
        header.setCounts(dataSource.snapshot.counts, animated: false)
        updateEmptyState()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        // The header is the top of this screen; the bar returns for selection and for every screen
        // pushed from here.
        navigationController?.setNavigationBarHidden(!isEditing, animated: animated)
        refreshSelf()
        refreshOwnNameBanner()
        updateDidChange()
        refreshLock()
        view.layoutIfNeeded()
        dataSource.willAppear()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        dataSource.didAppear()
        if focusesCommandLineOnAppear {
            focusesCommandLineOnAppear = false
            header.commandField.textField.becomeFirstResponder()
        }
        // KHANDAQ (task 15): the window of a new version shows over this screen only.
        UpdateFlow.shared.mainAppeared()
        // KHANDAQ (docs/KEEP-HISTORY.md, D3 and D5): what became of the history of the profile, said once, here.
        KeepNotice.show(objects: submanagerObjectsForCommand, in: view)
        // KHANDAQ (PWR-01, inbox #87): the idle pace while the list is the only screen.
        IdleIterationPolicy.listShown(self, true)
        paceCheck?.invalidate()
        paceCheck = ForegroundTimer(interval: 1) {
            IdleIterationPolicy.screensChanged()
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        UpdateFlow.shared.mainDisappeared()
        paceCheck?.invalidate()
        paceCheck = nil
        IdleIterationPolicy.listShown(self, false)
        header.commandField.textField.resignFirstResponder()
        if navigationController?.topViewController !== self {
            navigationController?.setNavigationBarHidden(false, animated: animated)
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        if emptyView != nil, tableView.bounds.width != emptyViewWidth {
            sizeEmptyFooter()
        }
    }

    override func setEditing(_ editing: Bool, animated: Bool) {
        guard editing != isEditing else {
            return
        }
        super.setEditing(editing, animated: animated)

        if editing {
            header.commandField.textField.resignFirstResponder()
        }
        tableView.setEditing(editing, animated: animated)
        navigationController?.setNavigationBarHidden(!editing, animated: animated)
        header.isUserInteractionEnabled = !editing
        UIView.animate(withDuration: KQMotion.duration(KQMotion.state)) {
            self.header.alpha = editing ? 0.4 : 1
        }
        updateDeleteSelectedButton()

        if !editing {
            dataSource.editingDidEnd()
        }
    }

    // MARK: - Driven by the session

    /// The quiet line under your name.
    func setNetworkState(_ state: AirNetworkState) {
        network = state
        guard isViewLoaded else {
            return
        }
        header.selfView.setNetwork(state, animated: view.window != nil)
    }

    /// Your name and photo, after a change in the profile.
    func refreshSelf() {
        guard isViewLoaded, let user = submanagerUser else {
            return
        }
        let photo = user.userAvatar().flatMap { UIImage(data: $0) }
        // KHANDAQ (names, docs/NAMES.md §7): your name as others see it, cleaned.
        header.selfView.configure(name: NameDisplay.clean(user.userName()), photo: photo)
    }

    /// KHANDAQ (names, docs/NAMES.md §3.5): the banner shows while an own name breaks a rule, until it is closed for the
    /// session.
    func refreshOwnNameBanner() {
        guard isViewLoaded else {
            return
        }
        let broken = OwnNameLegacy.closedForSession ? nil
            : OwnNameLegacy.firstBroken(user: submanagerUser, objects: submanagerObjectsForCommand, groups: submanagerGroupsForCommand)
        ownNameBanner.isHidden = broken == nil
    }

    /// Fix: the editor of the first own name that breaks a rule, opened on it cleaned. Nothing is kept until Save.
    fileprivate func fixOwnName() {
        guard let broken = OwnNameLegacy.firstBroken(user: submanagerUser, objects: submanagerObjectsForCommand,
                                                     groups: submanagerGroupsForCommand) else {
            refreshOwnNameBanner()
            return
        }
        let title: String
        switch broken {
            case .profile:
                title = String(localized: "own_name_title")
            case .group:
                title = String(localized: "own_name_group_title")
        }
        let editor = AirOwnNameFixController(title: title, oldName: broken.raw, suggestion: OwnNameLegacy.suggestion(for: broken))
        editor.save = { [weak self] name in
            switch broken {
                case .profile:
                    try self?.submanagerUser.setUserName(name)
                case .group(let chatId, _):
                    guard let objects = self?.submanagerObjectsForCommand, let groups = self?.submanagerGroupsForCommand,
                          let chat = objects.chats(predicate: NSPredicate(format: "groupChatIdHex == %@", chatId)).object(at: 0) else {
                        throw NSError(domain: kOCTManagerErrorDomain, code: OCTOwnNameError.refused.rawValue, userInfo: nil)
                    }
                    try groups.setGroupSelfPeerName(name, for: chat)
            }
        }
        editor.onSaved = { [weak self, weak editor] in
            self?.refreshSelf()
            self?.refreshOwnNameBanner()
            editor?.navigationController?.popViewController(animated: true)
        }
        navigationController?.pushViewController(editor, animated: true)
    }

    /// A notification about a request: the list, showing requests.
    func showRequests() {
        loadViewIfNeeded()
        if isEditing {
            setEditing(false, animated: false)
        }
        cancelSearch()
        applyFilter(.requests)
    }

    /// KHANDAQ (redesign v2, C02): a scanned ID or group key, as if it were pasted into the command line: a whole ID
    /// opens New contact with it, a group key Join a group. KHANDAQ (parity CNT-03): a bare key stands on the line
    /// then, as one pasted there does, and the line offers what 64 characters may be.
    func takeScanned(_ code: String) {
        header.commandField.text = code
        commandChanged(code)
    }

    /// KHANDAQ (redesign v2, the tabs): a second tap on the tab of Chats brings the list back to its top.
    func scrollToTop() {
        guard isViewLoaded else {
            return
        }
        tableView.setContentOffset(CGPoint(x: 0, y: -tableView.adjustedContentInset.top), animated: true)
    }
}

// MARK: - Header and command line

private extension ChatListController {
    func configureHeader() {
        header.selfView.addTarget(self, action: #selector(selfPressed), for: .touchUpInside)
        header.selfView.onNetworkTap = { [weak self] in
            self?.networkPressed()
        }
        networkBand.onTap = { [weak self] in
            self?.networkPressed()
        }
        header.lockButton.addTarget(self, action: #selector(lockPressed), for: .touchUpInside)
        header.addButton.addTarget(self, action: #selector(addPressed), for: .touchUpInside)
        header.cancelButton.addTarget(self, action: #selector(cancelSearchPressed), for: .touchUpInside)
        for pill in header.pills.values {
            pill.addTarget(self, action: #selector(pillPressed(_:)), for: .touchUpInside)
        }

        header.commandField.onTextChange = { [weak self] text in
            self?.commandChanged(text)
        }
        header.commandField.onReturn = { [weak self] _ in
            self?.header.commandField.textField.resignFirstResponder()
        }
        header.commandField.onFocusChange = { [weak self] _ in
            self?.updateSearchingState()
        }
        header.commandField.onScan = { [weak self] in
            guard let self = self else {
                return
            }
            self.delegate?.chatListControllerDidRequestScan(self)
        }
        commandIdRow.addTarget(self, action: #selector(commandIdRowPressed), for: .touchUpInside)
        commandGroupRow.addTarget(self, action: #selector(commandGroupRowPressed), for: .touchUpInside)
        commandMemberRow.addTarget(self, action: #selector(commandMemberRowPressed), for: .touchUpInside)
    }

    /// Asks the member whose key in a group the line holds to exchange IDs; the toast says what came of it.
    @objc func commandMemberRowPressed() {
        guard let member = commandMember, let groups = submanagerGroupsForCommand else {
            return
        }
        cancelSearch()
        AirGroupContactOffer.send(toMemberKey: member.memberKey, name: member.name, in: member.chat, submanagerGroups: groups) { [weak self] text in
            guard let self = self else {
                return
            }
            AirToast.show(text, in: self.view)
        }
    }

    @objc func commandGroupRowPressed() {
        guard let hex = commandIdHex else {
            return
        }
        cancelSearch()
        delegate?.chatListController(self, didRequestJoinGroupWithKey: hex)
    }

    @objc func commandIdRowPressed() {
        let hex = commandIdHex
        cancelSearch()
        delegate?.chatListController(self, didRequestAddContactWithAddress: hex)
    }

    /// Shows or hides the row "New contact with this ID" as the head of the list, with "Join the group
    /// with this key" over it when the line holds as many characters as a group key has.
    func setCommandIdRow(hex: String?) {
        commandIdHex = hex
        defer {
            updateEmptyState()
        }
        guard let hex = hex else {
            if tableView.tableHeaderView === commandHeader {
                tableView.tableHeaderView = nil
            }
            return
        }
        let own = submanagerUser?.userAddress ?? ""
        commandIdRow.configure(note: AirCommandIdRow.note(hex: hex, ownAddress: own, isContact: { [weak self] key in
            (self?.submanagerObjectsForCommand?.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", key)).count ?? 0) > 0
        }))
        commandGroupRow.isHidden = hex.count != AirGroupKey.length
        commandGroupRow.configure(note: String(localized: "air_cmd_group_note"))
        if let objects = submanagerObjectsForCommand, let groups = submanagerGroupsForCommand {
            commandMember = AirGroupMemberMatch.find(hex: hex, submanagerObjects: objects, submanagerGroups: groups)
        }
        else {
            commandMember = nil
        }
        if let member = commandMember {
            commandMemberRow.configure(member: member)
        }
        commandMemberRow.isHidden = commandMember == nil
        commandIdRow.isHidden = commandMember != nil
        let width = tableView.bounds.width > 0 ? tableView.bounds.width : view.bounds.width
        let size = commandHeader.systemLayoutSizeFitting(CGSize(width: width, height: UILayoutFittingCompressedSize.height),
                                                         withHorizontalFittingPriority: .required,
                                                         verticalFittingPriority: .fittingSizeLevel)
        let rows: CGFloat = commandGroupRow.isHidden ? 1 : 2
        commandHeader.frame = CGRect(x: 0, y: 0, width: width, height: max(rows * KQSize.rowPhone, size.height))
        tableView.tableHeaderView = commandHeader
    }

    @objc func selfPressed() {
        delegate?.chatListControllerDidRequestProfile(self)
    }

    /// The line under your name: the state of your node in words (E4).
    func networkPressed() {
        navigationController?.pushViewController(AirNetworkController(theme: theme), animated: true)
    }

    /// KHANDAQ (task 18, I4; DESIGN-spaces.md 13.1): Lock, by hand; the lock of the running profile takes it.
    @objc func lockPressed() {
        cancelSearch()
        NotificationCenter.default.post(name: .khandaqLockNow, object: nil)
    }

    /// Lock shows while the lock is on (the vault, or the PIN record of the profile).
    @objc func refreshLock() {
        // A list of a session that has ended can still hear the settings notification of the next one.
        guard isViewLoaded else {
            return
        }
        header.setLockShown(LockSession.app(oldPin: ProfileOldPin(objects: submanagerObjectsForCommand)).hasLock)
    }

    /// KHANDAQ (docs/KEEP-HISTORY.md): a lock came or went; the notice of the history shows once none is up, while the
    /// list is the screen in front.
    @objc func lockCoverDidChange() {
        guard isViewLoaded, view.window != nil, presentedViewController == nil,
              navigationController?.topViewController === self else {
            return
        }
        KeepNotice.show(objects: submanagerObjectsForCommand, in: view)
    }

    /// KHANDAQ (task 15): a dot on Settings while a new version is out for this copy (docs/UPDATES.md section 7); since
    /// the redesign v2 on the Settings tab (AirTabsController.markSettings), Settings having left the top bar.
    @objc func updateDidChange() {
        let flow = UpdateFlow.shared
        (tabBarController as? AirTabsController)?.markSettings(flow.showsDot, words: flow.availableWords)
    }

    @objc func addPressed() {
        let actions = [
            AirCreateSheetController.Action(title: String(localized: "air_new_contact"),
                                            icon: "user-plus",
                                            identifier: "air.newContact") { [weak self] in
                guard let self = self else {
                    return
                }
                self.delegate?.chatListController(self, didRequestAddContactWithAddress: nil)
            },
            // KHANDAQ (redesign stage 3, E15): one "New group"; who can join is chosen on its sheet, where
            // "open to anyone with the group key" is the answer it opens with (by invitation only stays
            // one tap away).
            AirCreateSheetController.Action(title: String(localized: "air_new_group_title"),
                                            icon: "users",
                                            identifier: "air.newGroup") { [weak self] in
                guard let self = self else {
                    return
                }
                self.delegate?.chatListControllerDidRequestCreateGroup(self)
            },
            // KHANDAQ (redesign stage 5, E15): joining by the group key. A cold join by key alone may
            // wait for a member to come online; objcTox also asks the contacts among the members for an
            // invitation (#51), and the sheet says how it works before anything is sent.
            AirCreateSheetController.Action(title: String(localized: "air_join_title"),
                                            icon: "scan",
                                            identifier: "air.joinGroup") { [weak self] in
                guard let self = self else {
                    return
                }
                self.delegate?.chatListControllerDidRequestJoinGroup(self)
            },
        ]
        present(AirCreateSheetController(actions: actions), animated: true, completion: nil)
    }

    @objc func pillPressed(_ sender: AirPillButton) {
        // The active pill again returns to everything.
        applyFilter(dataSource.filter.afterTap(on: sender.filter))
    }

    @objc func cancelSearchPressed() {
        cancelSearch()
    }

    func applyFilter(_ filter: AirFilter) {
        dataSource.setFilter(filter)
        header.setFilter(filter)
        // Another filter opens at its top. The rows there start at the estimated row height, and a card
        // measured taller than that moved the list by the difference once laid out, so a band that opened
        // Requests left the new card half under the header. The second pass sets the top again with the
        // rows measured.
        let top = CGPoint(x: 0, y: -tableView.adjustedContentInset.top)
        for _ in 0..<2 {
            tableView.layoutIfNeeded()
            tableView.setContentOffset(top, animated: false)
        }
    }

    func commandChanged(_ text: String) {
        switch AirCommand.parse(text) {
            case .groupKey(let key):
                // A group's key with its prefix (a link or the dossier's QR text): straight to "Join a group".
                header.commandField.text = ""
                header.commandField.textField.resignFirstResponder()
                setCommandIdRow(hex: nil)
                dataSource.setQuery("")
                updateSearchingState()
                delegate?.chatListController(self, didRequestJoinGroupWithKey: key)
            case .contactAddress(let address):
                // A whole Tox ID: straight to "New contact" with it, and the line is free again.
                header.commandField.text = ""
                header.commandField.textField.resignFirstResponder()
                setCommandIdRow(hex: nil)
                dataSource.setQuery("")
                updateSearchingState()
                delegate?.chatListController(self, didRequestAddContactWithAddress: address)
            case .partialAddress(let hex):
                setCommandIdRow(hex: hex)
                dataSource.setQuery(hex)
                updateSearchingState()
            case .query(let query):
                setCommandIdRow(hex: nil)
                dataSource.setQuery(query)
                updateSearchingState()
            case .empty:
                setCommandIdRow(hex: nil)
                dataSource.setQuery("")
                updateSearchingState()
        }
    }

    func cancelSearch() {
        header.commandField.text = ""
        header.commandField.textField.resignFirstResponder()
        setCommandIdRow(hex: nil)
        dataSource.setQuery("")
        updateSearchingState()
    }

    var isSearching: Bool {
        return header.commandField.textField.isFirstResponder || !dataSource.query.isEmpty
    }

    func updateSearchingState() {
        header.setSearching(isSearching, animated: view.window != nil)
    }
}

// MARK: - Selection

private extension ChatListController {
    func configureEditing() {
        cancelEditButton = UIBarButtonItem(title: String(localized: "alert_cancel"),
                                           style: .plain,
                                           target: self,
                                           action: #selector(cancelEditingPressed))
        cancelEditButton.tintColor = KQColor.bar(.barInk, or: KQColor.ink)

        deleteSelectedButton = UIBarButtonItem(title: String(localized: "alert_delete"),
                                               style: .done,
                                               target: self,
                                               action: #selector(deleteSelectedPressed))
        // KHANDAQ (redesign v2, C02 Select): Delete in danger; the bar's appearance wrote it in the action colour.
        ThemeChrome.paintDanger(deleteSelectedButton, weight: 600)

        navigationItem.leftBarButtonItem = cancelEditButton
        navigationItem.rightBarButtonItem = deleteSelectedButton
    }

    @objc func cancelEditingPressed() {
        setEditing(false, animated: true)
    }

    @objc func deleteSelectedPressed() {
        let chats = dataSource.selectedChats
        guard !chats.isEmpty else {
            return
        }

        // E21: a sheet from below, what happens in one sentence, the verb on the button.
        let sheet = AirConfirm.sheet(title: String(localized: "delete_selected_chats_title", chats.count),
                                     message: String(localized: "air_delete_chats_message"),
                                     verb: String(localized: "alert_delete"),
                                     source: view) { [weak self] in
            guard let self = self else {
                return
            }
            self.dataSource.deleteSelectedChats()
            self.setEditing(false, animated: true)
        }
        present(sheet, animated: true, completion: nil)
    }

    func updateDeleteSelectedButton() {
        let count = dataSource.selectedChats.count
        deleteSelectedButton.isEnabled = count > 0
        navigationItem.title = isEditing && count > 0 ? String(localized: "air_selected_format", count) : nil
    }
}

// MARK: - Empty state

private extension ChatListController {
    func updateEmptyState() {
        // While the row "New contact with this ID" stands over the list, "nothing found" says nothing new.
        let found = dataSource.snapshot.emptyState
        let state = commandIdHex != nil && found == .noMatch ? nil : found
        guard state != emptyState || (state != nil && emptyView == nil) else {
            return
        }
        emptyState = state

        guard let current = state else {
            emptyView = nil
            tableView.tableFooterView = UIView(frame: CGRect(x: 0, y: 0, width: 0, height: CGFloat.leastNormalMagnitude))
            return
        }

        let copy = ChatListController.emptyCopy(for: current)
        let view = AirEmptyView(title: copy.title, body: copy.body, action: copy.action,
                                glyph: ChatListController.emptyGlyph(for: current))
        view.accessibilityIdentifier = "air.empty"
        view.onAction = { [weak self] in
            self?.emptyActionPressed(for: current)
        }
        emptyView = view
        sizeEmptyFooter()
    }

    func sizeEmptyFooter() {
        guard let view = emptyView else {
            return
        }
        let width = tableView.bounds.width > 0 ? tableView.bounds.width : UIScreen.main.bounds.width
        emptyViewWidth = tableView.bounds.width
        let size = view.systemLayoutSizeFitting(CGSize(width: width, height: UILayoutFittingCompressedSize.height),
                                                withHorizontalFittingPriority: .required,
                                                verticalFittingPriority: .fittingSizeLevel)
        view.frame = CGRect(x: 0, y: 0, width: width, height: ceil(size.height))
        tableView.tableFooterView = view
    }

    func emptyActionPressed(for state: AirEmptyState) {
        switch state {
            case .nothingYet:
                delegate?.chatListController(self, didRequestAddContactWithAddress: nil)
            case .noMatch:
                cancelSearch()
            case .noRequests, .noTransit, .noFavorites, .noOnline, .presenceUnknown:
                applyFilter(.all)
            case .presenceHidden:
                delegate?.chatListControllerDidRequestPrivacySettings(self)
        }
    }

    @objc func networkNoticeDidChange() {
        networkBand.follow(AirNetworkNotice.shared, animated: true)
    }

    @objc func keyboardWillChangeFrame(_ notification: Notification) {
        guard let value = notification.userInfo?[UIKeyboardFrameEndUserInfoKey] as? NSValue else {
            return
        }
        let frame = view.convert(value.cgRectValue, from: nil)
        let overlap = max(0, view.bounds.maxY - frame.minY - view.safeAreaInsets.bottom)
        tableView.contentInset.bottom = overlap
        tableView.verticalScrollIndicatorInsets.bottom = overlap
    }
}

// MARK: - The words of an empty list

/// What the list says when it has nothing to show (AirEmptyView); the snapshots read them too.
extension ChatListController {
    /// KHANDAQ (redesign v2, C02; on Android d3ae030c2): the kit's glyph of each empty state, on its badge.
    static func emptyGlyph(for state: AirEmptyState) -> String {
        switch state {
            case .nothingYet:
                return "messages-square"
            case .noMatch:
                return "search"
            case .noRequests:
                return "user-plus"
            case .noTransit:
                return "clock-3"
            case .noFavorites:
                return "heart"
            case .noOnline:
                return "users"
            case .presenceUnknown:
                return "network"
            case .presenceHidden:
                // The glyph of the setting it speaks of (Settings > Privacy).
                return "circle-dot"
        }
    }

    static func emptyCopy(for state: AirEmptyState) -> (title: String, body: String, action: String) {
        switch state {
            case .nothingYet:
                return (String(localized: "air_empty_nothing_title"),
                        String(localized: "air_empty_nothing_body"),
                        String(localized: "air_new_contact"))
            case .noMatch:
                return (String(localized: "air_empty_no_match_title"),
                        String(localized: "air_empty_no_match_body"),
                        String(localized: "air_empty_show_all"))
            case .noRequests:
                return (String(localized: "air_empty_no_requests_title"),
                        String(localized: "air_empty_no_requests_body"),
                        String(localized: "air_empty_show_all"))
            case .noTransit:
                return (String(localized: "air_empty_no_transit_title"),
                        String(localized: "air_empty_no_transit_body"),
                        String(localized: "air_empty_show_all"))
            case .noFavorites:
                return (String(localized: "air_empty_no_favorites_title"),
                        String(localized: "air_empty_no_favorites_body"),
                        String(localized: "air_empty_show_all"))
            case .noOnline:
                return (String(localized: "air_empty_no_online_title"),
                        String(localized: "air_empty_no_online_body"),
                        String(localized: "air_empty_show_all"))
            case .presenceUnknown(let ownNode):
                // KHANDAQ (16.12.2026, docs/DESIGN-chatlist-online-filter.md section 4): the words the app has for the
                // state of our own node (Connecting, No connection through this internet, No network).
                return (AirNetworkReport(state: ownNode).title,
                        String(localized: "air_empty_no_online_body"),
                        String(localized: "air_empty_show_all"))
            case .presenceHidden:
                // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.8): why it is empty is our own setting, which the
                // button opens.
                return (String(localized: "air_empty_presence_hidden_title"),
                        String(localized: "air_empty_presence_hidden_body"),
                        String(localized: "air_empty_presence_hidden_open"))
        }
    }
}

// MARK: - The list

extension ChatListController: AirListDataSourceDelegate {
    func airList(_ list: AirListDataSource, didSelectChat chat: OCTChat) {
        header.commandField.textField.resignFirstResponder()
        delegate?.chatListController(self, didSelectChat: chat)
    }

    func airList(_ list: AirListDataSource, didRequestGroupInfo chat: OCTChat) {
        delegate?.chatListController(self, didRequestGroupInfo: chat)
    }

    func airList(_ list: AirListDataSource, didRequestPersonInfo chat: OCTChat) {
        header.commandField.textField.resignFirstResponder()
        delegate?.chatListController(self, didRequestPersonInfo: chat)
    }

    func airList(_ list: AirListDataSource, didRequestNewGroupWith friend: OCTFriend) {
        delegate?.chatListController(self, didRequestNewGroupWith: friend)
    }

    func airList(_ list: AirListDataSource, present controller: UIViewController) {
        // KHANDAQ (task 23): a question about a row that has gone from the screen meanwhile.
        AirConfirm.placeIfLoose(controller, at: view)
        present(controller, animated: true, completion: nil)
    }

    func airListDidUpdate(_ list: AirListDataSource) {
        guard isViewLoaded else {
            return
        }
        header.setCounts(list.snapshot.counts, animated: view.window != nil)
        updateEmptyState()
        if isEditing && !list.hasSelectableRows {
            setEditing(false, animated: true)
        }
    }

    func airListSelectionDidChange(_ list: AirListDataSource) {
        // KHANDAQ (CNT-07, docs/MESSAGE-MENU.md 5.1): taking away the last chat chosen ends the choice, as on the
        // desktop and Android; it stayed with none chosen.
        if isEditing && list.selectedChats.isEmpty {
            setEditing(false, animated: true)
            return
        }
        updateDeleteSelectedButton()
    }

    func airList(_ list: AirListDataSource, didRequestSelectionStartingAt indexPath: IndexPath) {
        setEditing(true, animated: true)
        tableView.selectRow(at: indexPath, animated: false, scrollPosition: .none)
        updateDeleteSelectedButton()
    }
}

// MARK: - Swiping between filters

/**
 KHANDAQ (owner request 17.08): switch filters by swiping the list sideways; reaching up to the pills on
 a large phone is the complaint being fixed.

 A pan recogniser, not a swipe one. UISwipeGestureRecognizer never fired here: the table and its rows
 own the touches (rows carry trailing actions, the table has its own pan), and a discrete swipe
 recogniser added above them was simply never given the gesture. A pan runs alongside the table's own
 scrolling (simultaneous recognition allowed) and decides at the end whether the movement was a
 horizontal flick: far enough sideways, and clearly more sideways than vertical, so scrolling the list
 and opening a row's actions keep working untouched.
 */
extension ChatListController: UIGestureRecognizerDelegate {
    fileprivate func installFilterSwipeGesture() {
        let pan = UIPanGestureRecognizer(target: self, action: #selector(handleFilterPan(_:)))
        pan.delegate = self
        pan.cancelsTouchesInView = false
        pan.maximumNumberOfTouches = 1
        tableView.addGestureRecognizer(pan)

        // KHANDAQ (main, 18.12.2026): the header and its pills walk the filters too. A row's swipe actions keep a
        // swipe forward on the row (tester 8250), and a list of such rows left no way forward but the pills' taps.
        let headerPan = UIPanGestureRecognizer(target: self, action: #selector(handleHeaderFilterPan(_:)))
        // Once it is a sideways swipe it takes the touch from the header's controls, as a scroll view does from its
        // content: else a swipe that began on the line of the network (a control under your name) opened its screen
        // as well (UI window hdrswipe, 18.12.2026). It begins only on a move more sideways than up or down, so a tap
        // on the header's buttons is not lost to a finger that moved a little.
        headerPan.delegate = self
        headerPan.cancelsTouchesInView = true
        headerPan.maximumNumberOfTouches = 1
        header.addGestureRecognizer(headerPan)
        headerFilterPan = headerPan
    }

    /// A sideways flick: far or fast enough, and clearly more sideways than up or down; whether it went left, nil for
    /// any other move.
    fileprivate func sidewaysFlick(_ recognizer: UIPanGestureRecognizer) -> Bool? {
        let translation = recognizer.translation(in: view)
        let velocity = recognizer.velocity(in: view)
        let horizontalEnough = abs(translation.x) >= 60.0 || abs(velocity.x) >= 400.0
        guard horizontalEnough, abs(translation.x) > abs(translation.y) * 1.5 else {
            return nil
        }
        return translation.x < 0
    }

    /// A swipe on the header: off the strip of pills it walks the filters; on the strip, the strip scrolls itself while
    /// it can, and a flick past its edge walks the filters.
    @objc fileprivate func handleHeaderFilterPan(_ recognizer: UIPanGestureRecognizer) {
        if recognizer.state == .began {
            // The pan begins after the finger has moved a little: step back to where the touch started.
            let moved = recognizer.translation(in: header)
            let location = recognizer.location(in: header)
            let start = CGPoint(x: location.x - moved.x, y: location.y - moved.y)
            headerPanStripTakes = (left: header.stripScrollsItself(from: start, fingerMovingLeft: true),
                                   right: header.stripScrollsItself(from: start, fingerMovingLeft: false))
            return
        }
        guard recognizer.state == .ended, !isEditing, !isSearching, let swipingLeft = sidewaysFlick(recognizer),
              !(swipingLeft ? headerPanStripTakes.left : headerPanStripTakes.right) else {
            return
        }
        let isRightToLeft = view.effectiveUserInterfaceLayoutDirection == .rightToLeft
        guard let filter = ChatListSwipeNavigation.nextFilter(from: dataSource.filter, swipingLeft: swipingLeft,
                                                              isRightToLeft: isRightToLeft) else {
            return
        }
        applyFilter(filter)
    }

    @objc fileprivate func handleFilterPan(_ recognizer: UIPanGestureRecognizer) {
        if recognizer.state == .began {
            // The pan begins after the finger has moved a little: step back to where the touch started.
            let moved = recognizer.translation(in: tableView)
            let location = recognizer.location(in: tableView)
            let start = CGPoint(x: location.x - moved.x, y: location.y - moved.y)
            filterPanStartedOnRowWithActions = tableView.indexPathForRow(at: start).map { dataSource.offersRowActions(at: $0) } ?? false
            filterPanFoundRowActionsOpen = dataSource.rowActionsAreOpen
            return
        }
        guard recognizer.state == .ended, !isEditing, !isSearching, let swipingLeft = sidewaysFlick(recognizer) else {
            return
        }

        let isRightToLeft = view.effectiveUserInterfaceLayoutDirection == .rightToLeft
        // KHANDAQ (tester 8250): a swipe that opens or closes a row's actions stays with the row.
        guard !ChatListSwipeNavigation.swipeBelongsToRow(swipingLeft: swipingLeft,
                                                         isRightToLeft: isRightToLeft,
                                                         startedOnRowWithActions: filterPanStartedOnRowWithActions,
                                                         rowActionsOpen: filterPanFoundRowActionsOpen) else {
            return
        }
        guard let filter = ChatListSwipeNavigation.nextFilter(from: dataSource.filter,
                                                              swipingLeft: swipingLeft,
                                                              isRightToLeft: isRightToLeft) else {
            return
        }
        applyFilter(filter)
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                           shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer) -> Bool {
        // The filter pan has to run alongside the table's scrolling and the rows' swipe actions:
        // refusing simultaneous recognition is what kept it from ever being recognised.
        return true
    }

    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard let pan = gestureRecognizer as? UIPanGestureRecognizer else {
            return true
        }
        // Not while choosing chats and not while searching.
        guard !isEditing && !isSearching else {
            return false
        }
        guard pan === headerFilterPan else {
            return true
        }
        let velocity = pan.velocity(in: header)
        return abs(velocity.x) > abs(velocity.y)
    }
}

// MARK: - Global search
/// KHANDAQ (#64): single-shot target so tapping a message found by the command line scrolls to that
/// message once the chat opens, without threading a parameter through the coordinators. The chat
/// controller reads and clears it on appear.
enum GlobalSearchScrollTarget {
    static var pending: (chatId: String, messageId: String)?

    /// Returns and clears the target if it belongs to `chatId`.
    static func take(forChatId chatId: String) -> String? {
        guard let p = pending, p.chatId == chatId else {
            return nil
        }
        pending = nil
        return p.messageId
    }
}

/// Global search: chats and groups by name, and every message by its text or file name. The Air list
/// filters rows by name itself and uses the message matches.
enum GlobalChatSearch {
    struct ChatHit { let chat: OCTChat; let title: String }
    struct MessageHit {
        let chat: OCTChat
        let title: String
        let snippet: String
        let messageId: String
        let date: Date
        /// KHANDAQ (redesign v2, C02): the member who wrote it in a group; "" for ours and in a person's chat.
        var author = ""
    }
    struct Outcome { let chats: [ChatHit]; let messages: [MessageHit] }
    /// KHANDAQ (task 48): a message a query found, as read where it was looked for, on the main thread or off it.
    struct MessageRow: Equatable {
        let messageId: String
        let chatId: String
        let snippet: String
        let date: Date
    }

    /// KHANDAQ (task 48): a look for messages to make off the main thread: its query, what it looks for, and the
    /// profile's file, opened by a Realm of the look's own.
    struct Request {
        let query: String
        let predicate: NSPredicate
        let configuration: RLMRealmConfiguration
    }

    // Cap message results so a huge history can't stall the UI on every keystroke.
    private static let messageResultLimit = 80

    /// KHANDAQ (task 48): where the list of chats looks for messages, off the main thread, one look after another.
    static let queue = DispatchQueue(label: "khandaq.list.search", qos: .userInitiated)

    /// KHANDAQ (task 48): the look of the list of chats under way, from its query until what it found is back on the
    /// main thread; read and written on the main thread.
    static var lookUnderWay: SearchLook?

    /// KHANDAQ (task 48): the profile closes (a logout, its deletion, a restart of Tox, a switch of spaces): the look
    /// under way is cancelled, and its Realm of the profile's file goes at its next row.
    static func cancelSearch() {
        lookUnderWay?.cancel()
        lookUnderWay = nil
    }

    /// `look` ended: what it found is back on the main thread, or it never began.
    static func ended(_ look: SearchLook) {
        if lookUnderWay === look {
            lookUnderWay = nil
        }
    }

    static func run(query: String, submanagerObjects: OCTSubmanagerObjects,
                    submanagerGroups: OCTSubmanagerGroups) -> Outcome {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return Outcome(chats: [], messages: [])
        }

        let opts: String.CompareOptions = [.caseInsensitive, .diacriticInsensitive]

        // 1) chats / groups by display name
        var chatHits: [ChatHit] = []
        let allChats = submanagerObjects.chats()
        for index in 0..<allChats.count {
            let chat = allChats[index]
            let title = MessageForwarder.displayName(for: chat)
            if title.range(of: trimmed, options: opts) != nil {
                chatHits.append(ChatHit(chat: chat, title: title))
            }
        }

        // 2) messages by text or file name (skip group system notices). Realm does the filtering;
        //    we sort newest-first and take a bounded slice.
        let rows = messageRows(of: submanagerObjects.objects(for: .messageAbstract,
                                                             predicate: messagesPredicate(trimmed)),
                               query: trimmed) ?? []
        return Outcome(chats: chatHits, messages: messageHits(of: rows, submanagerObjects: submanagerObjects,
                                                              submanagerGroups: submanagerGroups))
    }

    /// The messages `trimmed` looks for: by text or file name, not the notices of a group. KHANDAQ (GRP-09): not the
    /// messages of the members hidden here. KHANDAQ (task 31): nor those past their end. Made on the main thread, which
    /// knows the members hidden. KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): a whole of a group at its first
    /// part alone, by its words too: a word of a later part, or one a cut went through, finds it there once. KHANDAQ
    /// (GRP-16, docs/DESIGN-group-topics.md rule 10; docs/CHAT-SEARCH.md section 2 rule 2): nor an event of a topic
    /// taken, a line of the service.
    static func messagesPredicate(_ trimmed: String) -> NSPredicate {
        let found = NSCompoundPredicate(orPredicateWithSubpredicates: [
            GroupWholeShown.matching(trimmed), NSPredicate(format: "messageFile.fileName CONTAINS[cd] %@", trimmed),
        ])
        return GroupWholeShown.shown(AutoDeleteSweeper.shown(AirHiddenMembers.shown(NSCompoundPredicate(
            andPredicateWithSubpredicates: [NSPredicate(format: "groupSystemMessage == NO AND forumTopicTaken == NO"),
                                            found]))))
    }

    /// The rows of `messages` that `trimmed` finds, the newest first, from the first messageResultLimit of them; nil once
    /// `isCancelled` says so. Reads the messages where they live, on the main thread or off it.
    static func messageRows(of messages: RLMResults<AnyObject>?, query trimmed: String,
                            isCancelled: () -> Bool = { false }) -> [MessageRow]? {
        guard let messages = messages else {
            return []
        }
        let opts: String.CompareOptions = [.caseInsensitive, .diacriticInsensitive]
        let msgs = messages.sortedResults(usingKeyPath: "dateInterval", ascending: false)
        var rows: [MessageRow] = []
        let cap = min(Int(msgs.count), messageResultLimit)
        for index in 0..<cap {
            if isCancelled() {
                return nil
            }
            guard let message = msgs.object(at: UInt(index)) as? OCTMessageAbstract else {
                continue
            }
            // KHANDAQ (task 50, MSG-44): a whole with its words, as the log shows it.
            let snippet = (GroupWholeShown.plainBody(of: message) ?? "")
                .replacingOccurrences(of: "\n", with: " ")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            // KHANDAQ (#63): the Realm pre-filter matched the RAW text, which embeds a reply's hidden
            // quote preview ([KQ|...|<quoted>...]). Drop hits whose VISIBLE body or file name does not
            // contain the query, so a short reply no longer matches words from the message it quotes.
            let fileName = message.messageFile?.fileName ?? ""
            if snippet.range(of: trimmed, options: opts) == nil,
               fileName.range(of: trimmed, options: opts) == nil {
                continue
            }
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 10; docs/CHAT-SEARCH.md section 2 rule 2): an event
            // of a topic not taken is found by the sentence after its head alone, as Android's
            // ForumTopicRules.findsEventBySentence: one with nothing after its head by nothing, not by the words that
            // say its form cannot be shown.
            if let text = message.messageText?.text, OCTForumTopicRules.readEvent(text).event != nil,
               (MessageReplyHelper.textAfterUnknownMarkup(text) ?? "").range(of: trimmed, options: opts) == nil {
                continue
            }
            rows.append(MessageRow(messageId: message.uniqueIdentifier ?? "", chatId: message.chatUniqueIdentifier,
                                   snippet: snippet, date: message.date()))
        }
        return rows
    }

    /// The hits of `rows` on the main thread, each with its chat as the list names it; a row whose chat or, in a
    /// group, whose message went since it was read is left out.
    static func messageHits(of rows: [MessageRow], submanagerObjects: OCTSubmanagerObjects,
                            submanagerGroups: OCTSubmanagerGroups) -> [MessageHit] {
        var messageHits: [MessageHit] = []
        var chatCache: [String: OCTChat] = [:]
        for row in rows {
            let chat: OCTChat
            if let cached = chatCache[row.chatId] {
                chat = cached
            }
            else if let resolved = submanagerObjects.object(withUniqueIdentifier: row.chatId, for: .chat) as? OCTChat {
                chatCache[row.chatId] = resolved
                chat = resolved
            }
            else {
                continue
            }
            // KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): named as the row of its chat
            // names it, "Author not confirmed" for a row its chat names nobody over.
            var author = ""
            if chat.isGroup {
                guard let message = submanagerObjects.object(withUniqueIdentifier: row.messageId,
                                                             for: .messageAbstract) as? OCTMessageAbstract else {
                    continue
                }
                author = ChatListContent.previewAuthor(of: message, shownAsMessage: true, confirmed: {
                    submanagerGroups.isGroupMessageAttributable($0, in: chat)
                })
            }
            messageHits.append(MessageHit(chat: chat, title: MessageForwarder.displayName(for: chat),
                                          snippet: row.snippet, messageId: row.messageId, date: row.date,
                                          author: author))
        }
        return messageHits
    }

    /// KHANDAQ (task 48): the look for `trimmed` in the profile `submanagerObjects` reads, made on the main thread; nil
    /// without the profile's file. A look's Realm opens the file the profile has open with the configuration it runs
    /// with, less what Realm would run on an open of the file afresh: Realm 13.4.1 compacts only when it opens a file no
    /// Realm of the process has open, and takes the schema of one already open without migrating; read-only, in memory,
    /// the key, the mode and the version of the schema, all it compares with the Realm open, stay as they are.
    static func request(_ trimmed: String, submanagerObjects: OCTSubmanagerObjects) -> Request? {
        guard let open = submanagerObjects.objects(for: .messageAbstract, predicate: nil)?.realm else {
            return nil
        }
        let configuration = open.configuration
        configuration.shouldCompactOnLaunch = nil
        configuration.migrationBlock = nil
        return Request(query: trimmed, predicate: messagesPredicate(trimmed), configuration: configuration)
    }

    /// KHANDAQ (task 48): the rows `request` finds, read off the main thread in a Realm of the look's own, let go of
    /// before this returns; nil once `isCancelled` says so, or when the file does not open.
    static func messageRows(_ request: Request, isCancelled: () -> Bool) -> [MessageRow]? {
        guard !isCancelled() else {
            return nil
        }
        return autoreleasepool { () -> [MessageRow]? in
            guard let realm = try? RLMRealm(configuration: request.configuration) else {
                return nil
            }
            defer {
                realm.invalidate()
            }
            return messageRows(of: OCTMessageAbstract.objects(in: realm, with: request.predicate),
                               query: request.query, isCancelled: isCancelled)
        }
    }
}
