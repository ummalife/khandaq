// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// The private messages of a group with one member (E13, "Write privately", "Write to a moderator"),
/// drawn as the conversation with one person: the member's tile and name in the header, a line under
/// it with their role, whether they are online now and who sees these messages, the transcript entries
/// and the composer. NGC private messages carry text only, so the composer has no paperclip and no mic.
/// A private message leaves only while the member is online in the group: the line under the field says
/// so before anything is typed, and the send button waits until they are back instead of failing.
/// An observer reads what a moderator writes to them here but cannot answer: toxcore refuses an
/// observer's private messages (gc_send_private_message returns -5), so the field is off and the line
/// under it says to ask a moderator outside the group.
class GroupPeerPrivateController: PortraitChatController {
    let chat: OCTChat
    /// The row the screen was opened from. objcTox keeps it by the peer number, which toxcore gives to the next member
    /// who joins once this one leaves, so its contents can be another member's later: the screen follows `peerKey`.
    let peer: OCTGroupPeer

    fileprivate let theme: Theme
    fileprivate weak var submanagerGroups: OCTSubmanagerGroups!
    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!

    /// The member's key in this group, uppercase hex: their peer number can change when they reconnect, the key does
    /// not, so the thread and the recipient follow the key. KHANDAQ (29.11.2026, P0): the screen stays on this key
    /// whatever happens to the number; an older row without a key takes the key of the member found by its number,
    /// once, and keeps it from then on.
    private(set) var peerKey: String
    fileprivate var peerId: UInt32
    /// The member as the group lists them now; nil while nobody in the group has the key.
    fileprivate var member: AirGroupMember?
    /// Your right to write in the group now, read again with the members: an observer cannot write here.
    fileprivate var groupRight: AirGroupComposeRight = .write

    fileprivate var tableView: UITableView!
    fileprivate var chatInputView: ChatInputView!
    fileprivate var titleView: ChatPrivateTitleView!
    /// KHANDAQ (0.2.57): under the header, the band of no network (AirNetworkNotice). The member's role and whether they
    /// are online are the line under the name in the title (task 19A).
    fileprivate let networkBand = AirNetworkBandView()
    /// Who sees these messages, at the start of the thread: it scrolls away with it, so a large text size
    /// keeps room for the messages.
    fileprivate let intro = AirGroupPrivateIntroView()
    fileprivate var observers: [NSObjectProtocol] = []
    /// KHANDAQ (inbox #81): the photo of the contact the member is known as, decoded once, for the header.
    fileprivate let contactPhotos = AirMemberPhotos()
    /// KHANDAQ (26.11.2026): whether the field takes the caret once the screen is up, as when Reply on a private entry
    /// of the group's feed opens it to answer that entry.
    var focusesFieldOnAppear = false
    /// The words of a send that failed, shown under the field until the text changes.
    fileprivate var sendFailure: String?
    /// The height of the thread at the last layout, and whether its end was in sight before the next:
    /// the keyboard or a taller field shortens the thread, and the newest message stays in sight.
    fileprivate var lastTableHeight: CGFloat = 0
    fileprivate var endWasInSight = true
    /// The height each message's row had when it was last on screen, at `rowHeightsWidth` and the text
    /// size of the time: a reload (a message sent or received) lays the thread out again, and on the
    /// estimate alone the tall rows of the largest text sizes leave the jump to the end short of it.
    fileprivate var rowHeights: [String: CGFloat] = [:]
    fileprivate var rowHeightsWidth: CGFloat = 0
    /// The messages that rise into the thread as their rows appear.
    fileprivate let arrivals = AirArrivals()
    /// KHANDAQ (inbox #178, design/DESIGN.md "The floating day"): the day of the topmost message over the top of the
    /// thread while the person moves it, as in the group's log.
    let floatingDay = AirFloatingDay()
    /// KHANDAQ (14.12.2026): the menu of a message on a long press, as in the group's log (docs/MESSAGE-MENU.md).
    let reactionPopup = ChatReactionPopup()
    fileprivate var pins = ChatPins()

    fileprivate let messages: Results<OCTMessageAbstract>
    fileprivate var messagesToken: RLMNotificationToken?
    fileprivate let timeFormatter = DateFormatter(type: .time)

    init(theme: Theme,
         chat: OCTChat,
         peer: OCTGroupPeer,
         submanagerGroups: OCTSubmanagerGroups,
         submanagerObjects: OCTSubmanagerObjects) {
        self.theme = theme
        self.chat = chat
        self.peer = peer
        self.submanagerGroups = submanagerGroups
        self.submanagerObjects = submanagerObjects
        self.peerKey = (peer.peerPublicKeyHex ?? "").uppercased()
        self.peerId = UInt32(bitPattern: peer.peerId)

        // KHANDAQ (#55): thread by the peer's STABLE pubkey when known, so volatile peer-id reuse can
        // never surface another person's private messages here. Exclusive fallback (pubkey OR peerId,
        // never both): lowercase to match the stored value (Realm == is case-sensitive). Legacy rows
        // with no stored pubkey resolve via the peerId branch.
        let predicate: NSPredicate
        if let pubkey = peer.peerPublicKeyHex, !pubkey.isEmpty {
            predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND groupPrivateMessage == YES AND groupPrivatePeerPubkey == %@",
                                    chat.uniqueIdentifier, pubkey.lowercased())
        }
        else {
            predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND groupPrivateMessage == YES AND groupPrivatePeerId == %d",
                                    chat.uniqueIdentifier, peer.peerId)
        }
        // KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 1): not their messages while they are hidden here.
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 7.4; the audit of MSG-34, 2k): nor a message past its end, as the chat of
        // the group leaves it out before the sweep.
        self.messages = submanagerObjects.messages(predicate: AutoDeleteSweeper.shown(AirHiddenMembers.shown(predicate)))
            .sortedResultsUsingProperty("dateInterval", ascending: true)

        super.init()

        title = peer.displayName
        edgesForExtendedLayout = UIRectEdge()
        hidesBottomBarWhenPushed = true
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        messagesToken?.invalidate()
        observers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    /// KHANDAQ (04.12.2026): whether the managers the screen holds weakly are still there. A logout or a switch of
    /// profile lets them go while the screen may stay a moment longer; the read of the members then unwrapped a manager
    /// that was gone (AirSelfNetwork.didChange heard after a logout).
    var managersAreThere: Bool {
        return submanagerGroups != nil && submanagerObjects != nil
    }

    /// True while the screen may act on what it hears; once its managers went it stops listening for good, and false.
    private func mayHear() -> Bool {
        guard managersAreThere else {
            observers.forEach { NotificationCenter.default.removeObserver($0) }
            observers.removeAll()
            messagesToken?.invalidate()
            messagesToken = nil
            return false
        }
        return true
    }

    override func loadView() {
        loadViewWithBackgroundColor(KQColor.bg)
        view.accessibilityIdentifier = "air.group.private"

        titleView = ChatPrivateTitleView()
        titleView.opensDossier = false
        titleView.onSizeChanged = { [weak self] in
            self?.installTitleItem()
        }
        // The name is a bar item next to the back button; the centre of the bar stays empty.
        navigationItem.titleView = UIView()

        let topStack = UIStackView(arrangedSubviews: [networkBand])
        topStack.axis = .vertical
        view.addSubview(topStack)
        networkBand.layoutHost = { [weak self] in
            self?.view.layoutIfNeeded()
        }

        tableView = UITableView(frame: .zero, style: .plain)
        tableView.estimatedRowHeight = AirBubbleMetrics.estimatedRowHeight
        tableView.rowHeight = UITableViewAutomaticDimension
        tableView.separatorStyle = .none
        // The ground of a conversation's log (`chat-ground`, task 16), drawn by the wallpaper under it (stage 3).
        tableView.keyboardDismissMode = .interactive
        tableView.dataSource = self
        tableView.delegate = self
        tableView.accessibilityIdentifier = "air.group.private.log"
        tableView.register(AirEntryTextCell.self, forCellReuseIdentifier: AirEntryTextCell.staticReuseIdentifier)
        // KHANDAQ (14.12.2026): the app's menu of a message, as in the group's log; 0.4 s beats the text's selection.
        let longPress = UILongPressGestureRecognizer(target: self, action: #selector(longPressOnThread(_:)))
        longPress.minimumPressDuration = 0.4
        tableView.addGestureRecognizer(longPress)
        tableView.tableHeaderView = intro
        view.addSubview(tableView)
        ChatWallpaperView.install(under: tableView, in: view)

        chatInputView = ChatInputView(theme: theme)
        chatInputView.useAirStyle()
        chatInputView.cameraButtonEnabled = false
        chatInputView.voiceButtonEnabled = false
        // KHANDAQ (#113): NGC private messages are text-only: no paperclip, so it isn't a dead button.
        chatInputView.attachmentButtonHidden = true
        chatInputView.delegate = self
        chatInputView.onTextChanged = { [weak self] _ in
            self?.sendFailure = nil
            self?.refreshComposeState(animated: true)
        }
        view.addSubview(chatInputView)

        // Under the field, down to the edge of the screen behind the home indicator.
        let filler = UIView()
        filler.backgroundColor = KQColor.surface
        filler.isUserInteractionEnabled = false
        view.insertSubview(filler, belowSubview: chatInputView)

        topStack.snp.makeConstraints {
            $0.top.leading.trailing.equalTo(view)
        }
        tableView.snp.makeConstraints {
            $0.top.equalTo(topStack.snp.bottom)
            $0.leading.trailing.equalTo(view)
            $0.bottom.equalTo(chatInputView.snp.top)
        }
        // KHANDAQ (inbox #178): in the thread's own frame, under the band of no network.
        floatingDay.install(over: tableView, in: view)
        chatInputView.snp.makeConstraints {
            $0.leading.trailing.equalTo(view)
            $0.bottom.equalTo(view.keyboardLayoutGuide.snp.top)
        }
        filler.snp.makeConstraints {
            $0.leading.trailing.bottom.equalTo(view)
            $0.top.equalTo(chatInputView.snp.bottom)
        }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        // The screen pushed from here shows only the chevron, as on the other Air screens.
        navigationItem.backButtonDisplayMode = .minimal

        let center = NotificationCenter.default
        let chatId = chat.uniqueIdentifier
        // KHANDAQ (04.12.2026): every notification first asks whether the managers are still there (mayHear): after a
        // logout or a switch of profile the screen may outlive them, and one heard then read a manager that was gone.
        observers.append(center.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: .main) { [weak self] note in
            guard let self = self, self.mayHear() else {
                return
            }
            if let id = note.userInfo?[kOCTGroupPeersUpdatedChatUniqueIdentifierKey] as? String, id != chatId {
                return
            }
            self.refreshMember(animated: true)
        })
        observers.append(center.addObserver(forName: .octGroupConnectionStatusChange, object: nil, queue: .main) { [weak self] note in
            guard let self = self, self.mayHear() else {
                return
            }
            if let id = note.userInfo?[kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey] as? String, id != chatId {
                return
            }
            self.refreshMember(animated: true)
        })
        observers.append(center.addObserver(forName: AirSelfNetwork.didChange, object: nil, queue: .main) { [weak self] _ in
            // KHANDAQ (UX-1, NET-01): the members are read again: while our own node is not online none of them is
            // online (AirGroupMemberCounts), so the member has no online mark and Send keeps the text in the field.
            guard let self = self, self.mayHear() else {
                return
            }
            self.refreshMember(animated: true)
        })
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): your setting changed: the member shows the new way.
        observers.append(center.addObserver(forName: OnlineSeenNow.didChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.refreshMember(animated: true)
        })
        // KHANDAQ (26.11.2026): once the member is a contact, the key of the group and Add to contacts leave the screen.
        observers.append(center.addObserver(forName: .octGroupContactAdded, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.refreshMember(animated: true)
        })
        observers.append(center.addObserver(forName: AirNetworkNotice.didChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.networkBand.follow(AirNetworkNotice.shared, animated: true)
        })
        // KHANDAQ (inbox #81): the contact the member is known as changed their photo, or came or went: the header follows.
        contactPhotos.watchContacts(in: submanagerObjects) { [weak self] in
            // Not on a screen that outlived its profile: it holds the submanagers weakly.
            guard let self = self, self.submanagerGroups != nil, self.submanagerObjects != nil else {
                return
            }
            self.refreshMember(animated: false)
        }
        observers.append(center.addObserver(forName: .UIContentSizeCategoryDidChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            // The time column and the fonts of the entries follow the text size.
            self.rowHeights.removeAll()
            self.tableView?.reloadData()
            self.updateTitleWidth()
            self.sizeIntro()
        })

        messagesToken = messages.addNotificationBlock { [weak self] change in
            // The read mark reads the managers too (mayHear).
            guard let self = self, self.mayHear() else {
                return
            }
            self.markPrivateThreadRead()
            self.noteArrival(change)
            self.tableView?.reloadData()
            self.scrollToBottom(animated: false)
            self.moveLogForArrival()
        }

        installTitleItem()
        networkBand.follow(AirNetworkNotice.shared, animated: false)
        refreshMember(animated: false)
    }

    override func viewWillLayoutSubviews() {
        super.viewWillLayoutSubviews()
        if let tableView = tableView {
            let visibleEnd = tableView.contentOffset.y + tableView.bounds.height - tableView.adjustedContentInset.bottom
            endWasInSight = visibleEnd >= tableView.contentSize.height - KQSpace.x8
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        updateTitleWidth()
        if let tableView = tableView, tableView.bounds.width != rowHeightsWidth {
            rowHeightsWidth = tableView.bounds.width
            rowHeights.removeAll()
        }
        // A header measured again moves the messages under it as much as a shorter thread does.
        let introChanged = sizeIntro()
        if let tableView = tableView, tableView.bounds.height != lastTableHeight || introChanged {
            lastTableHeight = tableView.bounds.height
            // Not while a finger moves the thread, as when it pulls the keyboard down.
            if endWasInSight, !tableView.isDragging {
                scrollToBottom(animated: false)
            }
        }
    }

    /// A table keeps the frame its header is given: measured at the width of the table, again when the
    /// width, the text size or the words change. True when the header took a new frame.
    @discardableResult
    func sizeIntro() -> Bool {
        guard let tableView = tableView, tableView.bounds.width > 0 else {
            return false
        }
        let width = tableView.bounds.width
        let size = intro.systemLayoutSizeFitting(CGSize(width: width, height: UILayoutFittingCompressedSize.height),
                                                 withHorizontalFittingPriority: .required,
                                                 verticalFittingPriority: .fittingSizeLevel)
        let height = ceil(size.height)
        guard intro.frame.width != width || intro.frame.height != height else {
            return false
        }
        intro.frame = CGRect(x: 0, y: 0, width: width, height: height)
        tableView.tableHeaderView = intro
        return true
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        // The bar shows the title now: the name is fitted to it (TF 143033).
        updateTitleWidth()
        markPrivateThreadRead()
        scrollToBottom(animated: false)
        if focusesFieldOnAppear {
            focusesFieldOnAppear = false
            if groupRight.canWritePrivately, member != nil {
                _ = chatInputView.becomeFirstResponder()
            }
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        markPrivateThreadRead()
    }

    func markPrivateThreadRead() {
        // KHANDAQ (29.11.2026): the read mark is kept on the row of the member's number; while they are not in the group
        // that number is nobody's or another member's, and objcTox makes a row for it when it has none.
        guard !chat.isInvalidated, member != nil else {
            return
        }
        submanagerGroups.setPrivateLastReadDateInterval(Date().timeIntervalSince1970,
                                                        peerId: peerId,
                                                        for: chat)
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): the newest message of `change` comes in, while the end of the thread is in view.
    func noteArrival(_ change: ResultsChange<OCTMessageAbstract>) {
        guard case .update(_, _, let insertions, _) = change, endWasInSight, view.window != nil,
              insertions.contains(messages.count - 1), let newest = messages.object(at: messages.count - 1),
              let id = newest.uniqueIdentifier else {
            return
        }
        arrivals.add(id: id, fromField: newest.isOutgoing())
    }

    func moveLogForArrival() {
        guard let tableView = tableView else {
            return
        }
        arrivals.moveLog(tableView, flipped: false) { [weak self] row in
            self?.messages.object(at: row)?.uniqueIdentifier
        }
    }

    func scrollToBottom(animated: Bool) {
        guard messages.count > 0, tableView.numberOfRows(inSection: 0) == messages.count else {
            return
        }

        // Rows are measured as they come into sight, so a jump made on the estimated heights stops short
        // of the end when the rows are tall (the largest text sizes): the rows the first jump brings into
        // sight are measured, and a second jump lands on the end.
        let indexPath = IndexPath(row: messages.count - 1, section: 0)
        tableView.layoutIfNeeded()
        tableView.scrollToRow(at: indexPath, at: .bottom, animated: false)
        tableView.layoutIfNeeded()
        tableView.scrollToRow(at: indexPath, at: .bottom, animated: animated)
    }
}

// MARK: - The member

private extension GroupPeerPrivateController {
    /// The tile and the name, left-aligned next to the back button, as in the conversation with one
    /// person.
    func installTitleItem() {
        navigationItem.leftItemsSupplementBackButton = true
        // KHANDAQ (iOS 27, 19.12.2026; as on Android): the title draws the way back (DrawsStackBack).
        navigationItem.drawsOwnBack = true
        navigationItem.leftBarButtonItems = [titleView.makeBarItem()]
    }

    /// The name runs as wide as the bar leaves it next to the back button.
    func updateTitleWidth() {
        guard view.bounds.width > 0 else {
            return
        }
        // KHANDAQ (redesign v2): the photo of the title is the kit's 40 (tile-header) since C03; the way back in the title
        // since 19.12.2026 (estimatedRoom); a slot kept at the end as before.
        let buttons = navigationItem.rightBarButtonItems ?? []
        let available = titleView.estimatedRoom(barWidth: view.bounds.width, buttons: 1)
        titleView.fitName(estimate: available, trailing: buttons, navigationItem: navigationItem,
                          bar: navigationController?.navigationBar)
    }

    /// The member as the group lists them now: by key, since the peer number may have changed.
    /// KHANDAQ (29.11.2026, P0): by the key alone. toxcore gives a freed peer number to the next member who joins, and
    /// the number this screen last saw found that member instead: the screen took their name and its next private
    /// message went to them (seen by the owner on 29.11). While nobody in the group has the key the screen stays on
    /// the member it was opened for, says they are not in the group now and takes nothing to send; once they are back,
    /// under whatever number, it finds them again by the key.
    func refreshMember(animated: Bool) {
        guard isViewLoaded, !chat.isInvalidated, mayHear() else {
            return
        }
        // A member toxcore does not list now (inbox #50), one the device keeps by the key, is not in the group now for
        // this screen: they have no peer number, the thread keeps the one it had, and nothing goes to them.
        let listed = AirGroupMembers.load(chat: chat, submanagerGroups: submanagerGroups).filter { !$0.isSelf && $0.isListed }
        if peerKey.isEmpty {
            member = listed.first(where: { $0.peerId == peerId })
            if let key = member?.publicKey, !key.isEmpty {
                peerKey = key
            }
        }
        else {
            member = listed.first(where: { $0.publicKey == peerKey })
        }
        if let member = member {
            peerId = member.peerId
        }

        let name = member?.name ?? (title ?? "")
        title = name
        let toneKey = member?.toneKey ?? (peerKey.isEmpty ? name : peerKey)
        // KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): the contact behind the member, once the two of
        // you exchanged IDs. KHANDAQ (inbox #81): the header shows their photo then.
        let contact = AirGroupContactOffer.contact(ofMemberKey: peerKey, in: chat, submanagerGroups: submanagerGroups,
                                                   submanagerObjects: submanagerObjects)
        titleView.configure(name: name,
                            style: .person(initials: AirInitials.from(name), tone: AirTone.index(for: toneKey)),
                            photo: contact.flatMap { contactPhotos.photo(of: $0) })

        let groupName = ChatListContent.groupTitle(for: chat)
        // KHANDAQ (UX-1, NET-01): while our own node is not online nothing of the member's presence is known: the line
        // says the state of our node in the words of the Network screen.
        let ownNode = AirSelfNetwork.state
        let presence = !ownNode.isOnline ? AirNetworkReport(state: ownNode).title
            : member.map { AirGroupRoster.statusLine(for: $0, now: Date().timeIntervalSince1970) }
            ?? String(localized: "air_group_author_not_here_format", NameDisplay.isolate(AirTranscript.shortName(name)))
        // KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): a member who is not a contact shows their key
        // in this group here, with what it is not, and Add to contacts.
        let isContact = contact != nil
        // KHANDAQ (14.12.2026): who sees these messages is named whole, as the header, the desktop's private
        // conversation and Android's note name them: the first word alone ("AD31" for "AD31 Alpha") named two members
        // who share it as one (docs/NAMES.md 5.5).
        // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): no Add to contacts for a member the list hidden from us
        // leaves out.
        intro.configure(String(localized: "air_group_private_note_format",
                               NameDisplay.isolate(groupName.isEmpty ? String(localized: "group_chat_default_title") : groupName),
                               NameDisplay.isolate(name)),
                        memberKey: isContact ? nil : (peerKey.isEmpty ? nil : peerKey),
                        offersContact: peerKey.isEmpty || !submanagerGroups.groupMemberListHidesMember(publicKey: peerKey, in: chat))
        intro.memberKeyView.onCopy = { [weak self] in
            guard let self = self else {
                return
            }
            AppPasteboard.current.string = self.peerKey
            AirToast.show(String(localized: "air_group_member_key_copied"), in: self.view, above: self.chatInputView)
        }
        intro.memberKeyView.onAdd = { [weak self] in
            guard let self = self else {
                return
            }
            AirGroupContactOffer.send(toMemberKey: self.peerKey, name: name, in: self.chat, submanagerGroups: self.submanagerGroups) { text in
                AirToast.show(text, in: self.view, above: self.chatInputView)
            }
        }
        sizeIntro()
        titleView.presence = presence
        // KHANDAQ (redesign v2, C06, drawn as the conversation with one person, the kit's onlineChat): a member online
        // has the dot on their photo and the word of it in the live colour, their role staying in ink-2; from the same
        // state as the words, so neither says online while our own node is not.
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): neither of somebody whose presence shows approximately.
        let onlineMember = ownNode.isOnline ? member.flatMap { $0.showsOnline ? $0 : nil } : nil
        let live = onlineMember.map { AirGroupRoster.presenceLine(for: $0, now: Date().timeIntervalSince1970) }
        titleView.presenceIsLive = live != nil
        titleView.presenceLivePart = live

        // A change of your role comes with the members: a moderator may make you an observer while this
        // screen is open, or give you the right to write back.
        var voiceError: NSError?
        let voice = submanagerGroups.groupVoiceState(for: chat, error: &voiceError)
        groupRight = AirGroupComposeRight.make(selfRole: submanagerGroups.selfRole(in: chat), voiceState: voice)
        chatInputView.fieldEnabled = groupRight.canWritePrivately && member != nil
        refreshComposeState(animated: animated)
    }

    var isMemberOnline: Bool {
        return (member?.isOnline ?? false) && submanagerGroups.isGroupConnected(for: chat)
    }

    /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): what stands before Send reads as for a member online:
    /// they are, or their presence shows approximately, when nothing may tell that they are away. Once Send is tapped
    /// the truth is said: what did not go stays in the field and says so under it.
    var isOfferedAsOnline: Bool {
        return OnlineSeenRules.offeredAsOnline(online: isMemberOnline, approximate: member?.approximate ?? false)
    }

    /// The line under the field: who gets the message now, or why it would not leave now; for an
    /// observer, that nothing can be written here. KHANDAQ (inbox #80): it names the member whole, as the
    /// header does, in each of its states: the first word alone left two devices of one person the same "Isa".
    func refreshComposeState(animated: Bool) {
        guard let hintView = chatInputView?.hintView else {
            return
        }
        let name = member?.name ?? (title ?? "")
        let hint: AirComposeHint
        if let refusal = groupRight.privateRefusalText {
            hint = AirComposeHint(text: refusal, dot: .none)
        }
        else if let failure = sendFailure {
            hint = AirComposeHint(text: failure, dot: .none)
        }
        else if let ownNode = AirComposeHint.ownNode(AirSelfNetwork.state) {
            hint = ownNode
        }
        else if member == nil {
            hint = AirComposeHint(text: String(localized: "air_group_author_not_here_format", NameDisplay.isolate(name)), dot: .none)
        }
        else if isOfferedAsOnline {
            // Task 19A: that the member is online is the line under the name in the title; nothing waits.
            hint = AirComposeHint.none
        }
        else {
            hint = AirComposeHint(text: String(localized: "air_group_private_hint_away_format", NameDisplay.isolate(name)), dot: .none)
        }
        hintView.setHint(hint, animated: animated)

        let text = chatInputView.text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, groupRight.canWritePrivately else {
            hintView.setCounter(remaining: nil)
            chatInputView.sendBlocked = !groupRight.canWritePrivately
            return
        }
        // KHANDAQ (30.11.2026): an NGC private message carries a byte less than a group message
        // (AirGroupComposeLimit.privateBytes): a longer text goes in parts.
        hintView.setCounter(text: AirComposeLimit.counterText(for: text, maxBytes: AirGroupComposeLimit.privateBytes))
        // Nobody to take it now: the button waits, the line above says why.
        chatInputView.sendBlocked = !isOfferedAsOnline
    }
}

// MARK: - Transcript

extension GroupPeerPrivateController: UITableViewDataSource {
    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return messages.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let message = messages[indexPath.row]
        let outgoing = message.isOutgoing()
        let model = AirEntryTextCellModel()
        model.message = MessageReplyHelper.normalizeForwardedHeader(message.messageText?.text ?? "")
        model.dateString = timeFormatter.string(from: message.date())
        model.timeText = model.dateString
        model.isOutgoing = outgoing
        // toxcore took it, nothing confirms it: one check. A private message that could not leave is
        // never stored, so there is no waiting mark.
        model.status = outgoing ? .sent : .none
        model.dateSeparator = daySeparator(forRow: indexPath.row)
        // KHANDAQ (owner, 01.12.2026, bubbles): with one person the side says whose a bubble is; only VoiceOver names them.
        model.spokenAuthor = outgoing ? String(localized: "air_you") : (member?.name ?? (title ?? ""))
        let next = indexPath.row + 1 < messages.count ? indexPath.row + 1 : nil
        model.runPlace = AirTranscript.place(of: runKey(forRow: indexPath.row),
                                             after: indexPath.row > 0 ? runKey(forRow: indexPath.row - 1) : nil,
                                             before: next.map { runKey(forRow: $0) },
                                             marked: model.dateSeparator != nil,
                                             nextMarked: next.map { daySeparator(forRow: $0) != nil } ?? false)

        let cell = tableView.dequeueReusableCell(withIdentifier: AirEntryTextCell.staticReuseIdentifier, for: indexPath) as! AirEntryTextCell
        cell.setupWithTheme(theme, model: model)
        return cell
    }
}

extension GroupPeerPrivateController: UITableViewDelegate {
    // A row's look depends on the message and the two beside it: a message added at the end changes the last row by a few
    // points at most, and these are estimates.
    func tableView(_ tableView: UITableView, willDisplay cell: UITableViewCell, forRowAt indexPath: IndexPath) {
        guard indexPath.row < messages.count else {
            return
        }
        rowHeights[messages[indexPath.row].uniqueIdentifier] = cell.bounds.height
        arrivals.show(cell, in: tableView, flipped: false, id: messages[indexPath.row].uniqueIdentifier)
    }

    func tableView(_ tableView: UITableView, estimatedHeightForRowAt indexPath: IndexPath) -> CGFloat {
        guard indexPath.row < messages.count, let height = rowHeights[messages[indexPath.row].uniqueIdentifier] else {
            return tableView.estimatedRowHeight
        }
        return height
    }

    /// KHANDAQ (inbox #178): the day of the topmost message, only while the person moves the thread: opening it, a new
    /// message or a layout pass move it as well, and the plate would flash for nothing.
    func scrollViewDidScroll(_ scrollView: UIScrollView) {
        guard scrollView === tableView else {
            return
        }
        floatingDay.logMoved(day: floatingDayWords(), byThePerson: scrollView.isDragging || scrollView.isDecelerating)
    }
}

// MARK: - The menu of a message

extension GroupPeerPrivateController {
    /// KHANDAQ (14.12.2026, docs/MESSAGE-MENU.md section 2.1): the items of the menu of a private message here: Reply
    /// (the answer is written here) while we may write privately to a member who is in the group, Pin or Unpin, the
    /// copies, Translate, Forward, Save to Saved Messages (version 2, 16.12.2026), Delete (from this device: a private
    /// message has no delete for everyone), Report on the member's; never Edit (a private message of a group is not
    /// editable) and no Select (no choosing of several here). The menu of the group's log had none of this here: only
    /// Report, in the system's menu, on theirs.
    static func menuFacts(of message: OCTMessageAbstract, inChat chatId: String, mayWrite: Bool,
                          pressedLink: String?) -> ChatMessageMenuFacts {
        var facts = ChatMessageMenuFacts()
        let copied = ChatMessageCopy.of(message, caption: nil, fileUTI: nil)
        facts.canReply = mayWrite
        facts.canEdit = false
        facts.isPinned = ChatPinStore.isPinned(messageId: message.uniqueIdentifier, inChat: chatId)
        facts.copied = copied
        facts.link = copied.link(pressed: pressedLink)
        facts.canTranslate = ChatMessageTranslation.isAvailable
        facts.canReport = !message.isOutgoing()
        facts.canSelect = false
        return facts
    }

    @objc func longPressOnThread(_ gesture: UILongPressGestureRecognizer) {
        guard gesture.state == .began else {
            return
        }
        let point = gesture.location(in: tableView)
        guard let indexPath = tableView.indexPathForRow(at: point), indexPath.row < messages.count,
              let cell = tableView.cellForRow(at: indexPath) as? AirEntryTextCell else {
            return
        }
        let message = messages[indexPath.row]
        guard !message.isInvalidated, message.messageText != nil else {
            return
        }
        // The link under the finger, for Copy Link, before the keyboard moves the thread.
        let pressedLink = cell.link(at: gesture.location(in: cell))
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        // With the keyboard up the menu would stand under it: the keyboard goes down first, as in the group's log, and
        // the menu opens at the row that shows the message then.
        putKeyboardAway { [weak self] in
            guard let self = self, self.view.window != nil, !message.isInvalidated else {
                return
            }
            let row = self.messages.indexOfObject(message)
            guard row >= 0, let shown = self.tableView.cellForRow(at: IndexPath(row: row, section: 0)) as? AirEntryTextCell else {
                return
            }
            self.presentMenu(for: message, cell: shown, pressedLink: pressedLink)
        }
    }

    func menuActions(for message: OCTMessageAbstract, cell: UIView, pressedLink: String?) -> [ChatContextMenuAction] {
        let facts = GroupPeerPrivateController.menuFacts(of: message, inChat: chat.uniqueIdentifier,
                                                         mayWrite: groupRight.canWritePrivately && member != nil,
                                                         pressedLink: pressedLink)
        let copied = facts.copied
        let link = facts.link
        let messageId: String = message.uniqueIdentifier
        return ChatMessageMenu.actions(for: ChatMessageMenu.items(for: facts)) { [weak self] item in
            guard let self = self, !message.isInvalidated else {
                return
            }
            switch item {
                case .reply:
                    _ = self.chatInputView.becomeFirstResponder()
                case .pin:
                    self.pins.change(inChat: self.chat.uniqueIdentifier) { $0.pin(messageId) }
                case .unpin:
                    self.pins.change(inChat: self.chat.uniqueIdentifier) { $0.unpin(messageId) }
                case .copyText, .copyPhoto:
                    copied.copyToPasteboard()
                case .copyLink:
                    if let link = link {
                        AppPasteboard.current.string = link
                    }
                case .translate:
                    if case .text(let words) = copied {
                        ChatMessageTranslation.present(words, from: self)
                    }
                case .forward:
                    MessageForwarder.presentForwardPicker(for: message, from: self, sourceView: cell)
                case .saveToSaved:
                    // KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2, section 2.5): kept in Saved Messages
                    // at once.
                    MessageForwarder.saveToSaved([.message(message)], from: self)
                case .delete:
                    self.confirmDelete(of: message, sourceView: cell)
                case .report:
                    // KHANDAQ (14.12.2026): nothing once the profile's manager went.
                    if let groups = self.submanagerGroups {
                        GroupReport(chat: self.chat, message: message, groups: groups).present(from: self)
                    }
                case .edit, .select, .saveToPhone, .copyCaption, .downloadAll, .showAll, .saveAll, .sendAgain,
                     .cancelSending:
                    break
            }
        }
    }

    fileprivate func presentMenu(for message: OCTMessageAbstract, cell: AirEntryTextCell, pressedLink: String?) {
        let actions = menuActions(for: message, cell: cell, pressedLink: pressedLink)
        let bubbleRectInCell = cell.menuTargetRect()
        let rect = cell.convert(bubbleRectInCell, to: view)
        let snapshot = ChatReactionPopup.messageSnapshot(of: cell, rect: bubbleRectInCell, maxHeight: view.bounds.height)
        let logBottom = view.convert(tableView.bounds, from: tableView).maxY
        cell.willShowMenu()
        // No reactions on a private message (as in the group's log); the time left of one with an end under it.
        reactionPopup.presentMenu(in: view, aroundRect: rect, currentEmoji: nil, dark: ThemeAppearance.isDarkMode,
                                  actions: actions, bubbleSnapshot: snapshot, keepingAbove: logBottom,
                                  showsReactions: false, deletesIn: AutoDeleteWords.menuLine(of: message),
                                  onPick: { _ in }, onDismiss: { [weak cell] in cell?.willHideMenu() })
    }

    /// Delete asks once, for this device only: a private message has no delete for everyone.
    fileprivate func confirmDelete(of message: OCTMessageAbstract, sourceView: UIView) {
        let alert = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)
        AirConfirm.place(alert, at: sourceView, rect: sourceView.bounds)
        alert.addAction(UIAlertAction(title: String(localized: "delete_single_message"), style: .destructive) { [weak self] _ in
            // KHANDAQ (14.12.2026): the question may still stand when the profile's manager went: then nothing.
            guard let self = self, !message.isInvalidated, let groups = self.submanagerGroups else {
                return
            }
            groups.removeGroupMessages([message], in: self.chat)
        })
        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        present(alert, animated: true, completion: nil)
    }
}

private extension GroupPeerPrivateController {
    /// "Today", "Yesterday" or the date over the first message of each day.
    func daySeparator(forRow row: Int) -> String? {
        let date = messages[row].date()
        let calendar = Calendar.current
        if row > 0, calendar.isDate(messages[row - 1].date(), inSameDayAs: date) {
            return nil
        }
        return AirDayMark.text(for: date, locale: AppLanguage.locale, calendar: calendar)
    }

    /// KHANDAQ (inbox #178): the words of the day of the topmost message on screen, as its day mark writes them; nil
    /// while the thread shows none, or only a row its message has left.
    func floatingDayWords() -> String? {
        guard let row = AirFloatingDay.topmostRow(of: tableView, in: view), row < messages.count else {
            return nil
        }
        return AirDayMark.text(for: messages[row].date(), locale: AppLanguage.locale)
    }

    func runKey(forRow row: Int) -> AirRunKey {
        let message = messages[row]
        return AirRunKey(author: message.isOutgoing() ? "" : "peer", date: message.date(), standsAlone: AirLargeEmoji.stands(in: message))
    }
}

// MARK: - Composer

extension GroupPeerPrivateController: ChatInputViewDelegate {
    func chatInputViewSendButtonPressed(_ view: ChatInputView) {
        let text = view.text.trimmingCharacters(in: .whitespacesAndNewlines)
        // An observer's private message is never tried: toxcore would refuse it. Nor one while nobody in the group has
        // the member's key.
        guard !text.isEmpty, groupRight.canWritePrivately, member != nil, isOfferedAsOnline else {
            refreshComposeState(animated: true)
            return
        }

        // KHANDAQ (long texts): toxcore refuses a private message longer than a group message, so a
        // longer text goes as several, in order. KHANDAQ (30.11.2026): in parts of a byte less than a group message, as
        // a receiver released so far refuses a private part of 1372 bytes and stalls the link with the member.
        sendPrivateParts(AirComposeLimit.parts(of: text, maxBytes: AirGroupComposeLimit.privateBytes), from: 0)
    }

    /// Sends `parts` from `index` on, one after another. The field is cleared once the first is taken;
    /// a part refused after that puts what was not sent back into it.
    /// KHANDAQ (29.11.2026, P0): each part goes to the member's key, which objcTox looks up and checks right before the
    /// send: a part never goes to whoever has the number this screen last saw.
    private func sendPrivateParts(_ parts: [String], from index: Int) {
        guard parts.indices.contains(index) else {
            return
        }
        submanagerGroups.sendPrivateMessage(parts[index],
                                            toPeerPublicKey: peerKey,
                                            in: chat,
                                            successBlock: { [weak self] _ in
                                                // Realm notification reloads the table.
                                                if index == 0 {
                                                    self?.chatInputView.text = ""
                                                    // KHANDAQ (sounds, 29.11.2026): message_out, once for the send.
                                                    AlertAudioPlayer.shared.playMessageSent()
                                                }
                                                DispatchQueue.main.async {
                                                    self?.sendPrivateParts(parts, from: index + 1)
                                                }
                                            },
                                            failureBlock: { [weak self] error in
                                                // The text stays in the field; the line under it says
                                                // what failed (E21: where the operation is).
                                                guard let self = self else {
                                                    return
                                                }
                                                if index > 0 {
                                                    self.chatInputView.text = parts[index...].joined(separator: "\n")
                                                }
                                                let words = errorAlert(for: .sendGroupPrivateMessage, error: error as NSError?)
                                                self.sendFailure = words?.title ?? String(localized: "group_private_message_failed")
                                                self.refreshComposeState(animated: true)
                                                // KHANDAQ (APP-13 i3): under a lock it waits for the lock to go,
                                                // and is said then while the line still says it (SpokenGate).
                                                if let failure = self.sendFailure {
                                                    let line = self.chatInputView?.hintView
                                                    SpokenGate.say(failure, from: line, still: { [weak self] in
                                                        self?.sendFailure == failure
                                                    })
                                                }
                                            })
    }

    func chatInputViewCameraButtonPressed(_ view: ChatInputView, cameraView: UIView) {
    }

    func chatInputViewTextDidChange(_ view: ChatInputView) {
    }
}

/// The start of a member's private messages: who sees them, in the quiet caption of a note, and the member's key in
/// this group while they are not a contact (AirGroupMemberKeyView).
final class AirGroupPrivateIntroView: UIView {
    let memberKeyView = AirGroupMemberKeyView()
    private let label = AirKit.label(.caption, color: KQColor.ink3, lines: 0)

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        accessibilityIdentifier = "air.group.private.intro"
        label.textAlignment = .center
        memberKeyView.isHidden = true
        let stack = UIStackView(arrangedSubviews: [memberKeyView, label])
        stack.axis = .vertical
        stack.spacing = KQSpace.x8
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x16)
            $0.bottom.equalToSuperview().offset(-KQSpace.x8)
            $0.leading.equalTo(safeAreaLayoutGuide).offset(KQSpace.x24)
            $0.trailing.equalTo(safeAreaLayoutGuide).offset(-KQSpace.x24)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(_ text: String, memberKey: String? = nil, offersContact: Bool = true) {
        label.text = text
        if let key = memberKey {
            memberKeyView.configure(key: key, offersContact: offersContact)
        }
        memberKeyView.isHidden = memberKey == nil
    }
}
