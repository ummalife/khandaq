// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

// The group conversation of the redesign (design/redesign/02-plan.md, E13): the group's name in the
// header, the band under it with "9 members, 4 online now", the field with the line about who gets it
// and the length counter, and, when you may only read, a bar that says why and whom to ask instead of
// a field that refuses on send. The transcript draws the author of each run in the tone of that member
// and tints the rows where someone named you.

extension ChatGroupController {
    // MARK: Views

    /// The header, the band, the pinned strip and the read-only bar; ChatGroupController.loadView lays
    /// them out.
    func createAirGroupViews() {
        groupTitleView = ChatPrivateTitleView()
        groupTitleView.onSizeChanged = { [weak self] in
            self?.installGroupTitleItem()
        }
        groupTitleView.addTarget(self, action: #selector(ChatGroupController.groupTitleTapped), for: .touchUpInside)
        // The name is a bar item next to the back button; the centre of the bar stays empty.
        navigationItem.titleView = UIView()

        networkBand = AirNetworkBandView()
        networkBand.layoutHost = { [weak self] in
            self?.view.layoutIfNeeded()
        }

        pinnedStrip = AirPinnedStripView()
        pinnedStrip.isHidden = true
        pinnedStrip.addTarget(self, action: #selector(ChatGroupController.pinnedBannerTapped), for: .touchUpInside)
        pinnedStrip.closeButton.addTarget(self, action: #selector(ChatGroupController.pinnedBannerClosePressed), for: .touchUpInside)

        // KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 1): the card of Khandaq Community under the pinned strip;
        // refreshGroupAir decides when it stands.
        communityCard = AirCommunityCardView()
        communityCard.isHidden = true
        communityCard.onGotIt = { [weak self] in
            self?.communityHintDismissed()
        }

        groupTopStack = UIStackView(arrangedSubviews: [networkBand, pinnedStrip, communityCard])
        groupTopStack.axis = .vertical
        view.addSubview(groupTopStack)

        readOnlyBar = AirGroupReadOnlyBar()
        readOnlyBar.isHidden = true
        readOnlyBar.onAsk = { [weak self] in
            self?.askModerator()
        }
        view.addSubview(readOnlyBar)
    }

    /// The tile and the name, left-aligned next to the back button, as in the conversation with one
    /// person. Skipped while the selection toolbar owns the bar.
    func installGroupTitleItem() {
        guard tableView?.isEditing != true, let titleView = groupTitleView else {
            return
        }
        navigationItem.leftItemsSupplementBackButton = true
        // KHANDAQ (iOS 27, 19.12.2026; as on Android): the title draws the way back (DrawsStackBack).
        navigationItem.drawsOwnBack = true
        navigationItem.leftBarButtonItems = [titleView.makeBarItem()]
    }

    /// The name runs as wide as the bar leaves it next to the back button and the buttons, measured on the bar once it
    /// has laid them out (ChatPrivateTitleView.fitName, TF 143033).
    func updateGroupTitleWidth() {
        guard let titleView = groupTitleView, view.bounds.width > 0 else {
            return
        }
        let buttons = navigationItem.rightBarButtonItems ?? []
        // The header's tile (ChatPrivateTitleView, tileHeader 40 since the redesign v2), the gap and the insets, the way
        // back in the title since 19.12.2026 (estimatedRoom); no chevron after the name since the kit's header. KHANDAQ
        // (iOS 27, 19.12.2026): beside the actions drawn on the bar, the room is what they leave.
        let bar = navigationController?.navigationBar
        let available: CGFloat
        if let drawn = navigationItem.drawnTrailingActions {
            let barWidth = (bar?.bounds.width ?? 0) > 0 ? (bar?.bounds.width ?? 0) : view.bounds.width
            available = titleView.estimatedRoom(barWidth: barWidth, safeArea: bar?.safeAreaInsets ?? .zero,
                                                drawnActions: drawn.preferredWidth)
        }
        else {
            available = titleView.estimatedRoom(barWidth: view.bounds.width, buttons: buttons.count)
        }
        titleView.fitName(estimate: available, trailing: buttons, navigationItem: navigationItem, bar: bar)
    }

    @objc func groupTitleTapped() {
        infoButtonPressed()
    }

    /// KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 3): Got it: kept with the profile, and the card goes at once.
    func communityHintDismissed() {
        communityHintMarks.setCommunityHintSeen()
        UIView.animate(withDuration: KQMotion.duration(KQMotion.layout)) {
            self.communityCard.isHidden = true
            self.groupTopStack.layoutIfNeeded()
            self.view.layoutIfNeeded()
        }
        UIAccessibilityPostNotification(UIAccessibilityLayoutChangedNotification, tableView)
    }

    // MARK: State

    func startAirGroup() {
        let center = NotificationCenter.default
        let chatId = chat.uniqueIdentifier
        // KHANDAQ (04.12.2026): every notification first asks whether the managers are still there (mayHear).
        groupAirObservers.append(center.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: .main) { [weak self] note in
            guard let self = self, self.mayHear() else {
                return
            }
            if let id = note.userInfo?[kOCTGroupPeersUpdatedChatUniqueIdentifierKey] as? String, id != chatId {
                return
            }
            self.refreshGroupAir(animated: true)
        })
        // KHANDAQ (task 48, 24.12.2026): you renamed yourself in this group: a mention of the new name is yours at
        // once, before the members are read again (groupSelfNameRead).
        groupAirObservers.append(center.addObserver(forName: .octGroupSelfNameChanged, object: nil, queue: .main) { [weak self] note in
            guard let self = self, self.mayHear(),
                  (note.userInfo?[kOCTGroupSelfNameChangedChatUniqueIdentifierKey] as? String) == chatId else {
                return
            }
            let clean = NameDisplay.clean(note.userInfo?[kOCTGroupSelfNameChangedNameKey] as? String)
            let name: String? = clean.isEmpty ? nil : clean
            guard name != self.groupSelfNameRead else {
                return
            }
            self.groupSelfNameRead = name
            self.tableView?.reloadVisibleRowsKeepingSelection()
        })
        groupAirObservers.append(center.addObserver(forName: .UIContentSizeCategoryDidChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            // The time column and the fonts of the entries follow the text size.
            self.tableView?.reloadData()
            self.updateGroupTitleWidth()
        })
        groupAirObservers.append(center.addObserver(forName: AirSelfNetwork.didChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            // Our own node went off or came back (E4): the hint under the field says which, and so do our files that wait
            // on this device for it (UX-1, NET-01).
            self.refreshGroupAir(animated: true)
            self.reloadVisibleFilesWaitingHere()
        })
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): your setting changed: the members show the new way, and so
        // do the notes of their files.
        groupAirObservers.append(center.addObserver(forName: OnlineSeenNow.didChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.refreshGroupAir(animated: true)
            self.tableView?.reloadData()
        })
        groupAirObservers.append(center.addObserver(forName: AirNetworkNotice.didChange, object: nil, queue: .main) { [weak self] _ in
            guard let self = self, self.mayHear() else {
                return
            }
            self.networkBand.follow(AirNetworkNotice.shared, animated: true)
        })
        // KHANDAQ (GRP-16 stage 3): the topics of the group changed: the title of a topic in the header and over the runs of
        // the feed follow them.
        let groupId = chat.groupChatIdHex?.uppercased()
        groupAirObservers.append(center.addObserver(forName: .octGroupForumTopicsChanged, object: nil, queue: .main) { [weak self] note in
            guard let self = self, self.mayHear(), self.place != .group, let groupId = groupId,
                  (note.userInfo?[kOCTGroupForumTopicsChangedGroupIdKey] as? String)?.uppercased() == groupId else {
                return
            }
            ForumTopicScreens.heldChanged(groupId: groupId)
            self.refreshGroupAir(animated: false)
            if self.place.titlesRuns {
                self.tableView?.reloadVisibleRowsKeepingSelection()
            }
        })
        // KHANDAQ (inbox #81): a contact changed their photo, or came or went: the tiles of the members known as them follow.
        groupMemberPhotos.watchContacts(in: submanagerObjects) { [weak self] in
            guard let self = self, self.mayHear() else {
                return
            }
            self.refreshGroupAir(animated: false)
        }
        // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): the group's photo taken, changed or removed: the tile follows,
        // the header's and the group's face in its call, during the call too (main, 22.12.2026).
        groupPhotoWatch.watch(chat) { [weak self] in
            guard let self = self, self.mayHear() else {
                return
            }
            self.refreshGroupAir(animated: false)
            self.bindNgcVideoFaces()
        }
        installGroupTitleItem()
        networkBand.follow(AirNetworkNotice.shared, animated: false)
        refreshGroupAir(animated: false)
    }

    /// The header and the field from the members, the connection and your role. Task 19A: the counts ("128 members, 37
    /// online") are the line under the name in the title; no band under the bar.
    func refreshGroupAir(animated: Bool) {
        // A screen that outlived its profile has no submanagers to ask (it holds them weakly): a change of our own
        // node reached such a screen and crashed it on the nil (30.11.2026, a screen an earlier test had left).
        guard isViewLoaded, !chat.isInvalidated, submanagerGroups != nil else {
            return
        }
        // KHANDAQ (inbox #105, docs/MEMBERS.md): the members and the numbers of the header and the hint by the rule of
        // every client.
        let counts = AirGroupMembers.counts(chat: chat, submanagerGroups: submanagerGroups)
        // KHANDAQ (GRP-11, docs/MEMBERS.md v2): authors, replies and a mention typed by hand find a test client too; the
        // list of @mentions and the numbers leave them out.
        let members = counts.everyone
        groupTestClientKeys = Set(counts.testClients.map { $0.publicKey.uppercased() })
        // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 21): whom "@" offers follows the group's member list.
        groupMemberListHidden = submanagerGroups.groupMemberListHiddenFromUs(in: chat)
        // KHANDAQ (inbox #81): the members known as contacts are read with the members, and their tiles show the photo.
        let photosChanged = groupMemberPhotos.reload(chat: chat, submanagerGroups: submanagerGroups, submanagerObjects: submanagerObjects)
        let mentionsBefore = (AirGroupMembers.selfKey(in: groupMembers), groupSelfNameRead, groupEarlierSelfKeys)
        let authorsBefore = AirGroupTranscript.authorFacts(of: groupMembers)
        groupMembers = members
        // KHANDAQ (task 48, 24.12.2026): your name read here, with the members, for the rows to tell a mention of
        // you by.
        groupSelfNameRead = selfGroupName
        // KHANDAQ (GRP-08): and the keys you had in the group before a rejoin, read without the members.
        groupEarlierSelfKeys = submanagerGroups.groupEarlierSelfPublicKeys(for: chat)
        mentionPicker.follow(members)

        let reach = counts.reach
        var voiceError: NSError?
        let voice = submanagerGroups.groupVoiceState(for: chat, error: &voiceError)
        let right = AirGroupComposeRight.make(selfRole: submanagerGroups.selfRole(in: chat), voiceState: voice)
        groupComposeRight = right

        let stored = ChatListContent.groupTitle(for: chat)
        let name = stored.isEmpty ? String(localized: "group_chat_default_title") : stored
        // KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md 12.15): General or a topic says its title, the group's
        // name under it; the group and its feed say the group's name, its counts under it.
        let placeTitle = ForumTopicScreens.title(of: place, in: chat, groups: submanagerGroups)
        title = placeTitle ?? name
        groupTitleView.configure(name: placeTitle ?? name,
                                 style: KhandaqCommunity.isCommunity(chat)
                                     ? .community
                                     : .group(initials: AirInitials.from(name), tone: AirTone.index(for: chat.uniqueIdentifier)),
                                 photo: AirGroupPhoto.image(of: chat))
        if placeTitle != nil {
            groupTitleView.presenceLivePart = nil
            groupTitleView.presence = name
        }
        else {
            // KHANDAQ (redesign v2, C06): who is online now in the live colour, the rest in the second ink; a group shows
            // no dot (presenceIsLive stays a person's and a member's).
            groupTitleView.presenceLivePart = reach.headerLivePart
            groupTitleView.presence = reach.headerText
        }
        // KHANDAQ (16.12.2026): the note of the connection reads the group's connection with the header.
        updateConnectionNoteIfWrong()

        // KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 1): Khandaq Community says what it is while we are in it,
        // until Got it.
        let left = submanagerGroups.isGroupLeft(for: chat)
        communityCard.isHidden = !KhandaqCommunity.hint(explains: KhandaqCommunity.explainsItself(chat), member: !left,
                                                        seen: communityHintMarks.communityHintSeen).card

        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 2): a group left with its history: the field gives way to
        // "You left this group.", nothing to ask anyone. KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 39 and 40): to
        // the line of the removal or the ban that took us out of it, once objcTox keeps one.
        if left {
            readOnlyBar.configure(text: AirGroupLeftLine.text(for: chat, submanagerGroups: submanagerGroups),
                                  askTitle: nil, canAsk: false, note: nil)
            setGroupReadOnly(true)
        }
        else if let text = right.readOnlyText {
            readOnlyBar.configure(text: text,
                                  askTitle: right.askTitle,
                                  canAsk: !AirGroupRoster.askable(members, right: right).isEmpty,
                                  note: right.privateRefusalText)
            setGroupReadOnly(true)
        }
        else if placeClosedToUs {
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, rule 53): a topic closed takes nothing of a member who is
            // no manager: the bar of a read-only group says so in place of its field, nobody to ask, and a reply begun
            // goes with the field. A founder and a moderator still write in it.
            readOnlyBar.configure(text: String(localized: "air_forum_topic_closed"), askTitle: nil, canAsk: false,
                                  note: nil)
            setGroupReadOnly(true)
        }
        else {
            setGroupReadOnly(false)
            // KHANDAQ (GRP-10, section 4, rule 9.4): while a join by its ID after Enter password waits, its line in
            // place of the words of offline.
            var hint = reach.hint
            if reach.hintKind == .offline,
               let line = AirGroupPasswordJoinLine.text(for: chat, submanagerGroups: submanagerGroups,
                                                        submanagerObjects: submanagerObjects) {
                hint = AirComposeHint(text: line, dot: .transit)
            }
            chatInputView.hintView?.setHint(AirComposeHint.ownNode(AirSelfNetwork.state) ?? hint, animated: animated)
            updateGroupComposeLimit()
        }
        updateGroupTitleWidth()

        // Your key or name arrived after the rows were drawn: the mentions of you are tinted now.
        // KHANDAQ (0.2.63): and the role over an entry is its author's among the members now, so the rows are drawn
        // again when who the founders and moderators are changes, the members a group gets once it connects among
        // them.
        if mentionsBefore.0 != AirGroupMembers.selfKey(in: members) || mentionsBefore.1 != groupSelfNameRead
            || mentionsBefore.2 != groupEarlierSelfKeys
            || authorsBefore != AirGroupTranscript.authorFacts(of: members) || photosChanged {
            tableView?.reloadVisibleRowsKeepingSelection()
        }
    }

    /// KHANDAQ (UX-1, NET-01): the visible entries of our files that wait on this device for the group drawn again: they
    /// say the state of our own node while it is not online (ChatGroupController.waitForOwnNode). Not on a screen that
    /// outlived its profile: an entry is drawn with the submanagers, which it holds weakly (refreshGroupAir).
    func reloadVisibleFilesWaitingHere() {
        guard isViewLoaded, !chat.isInvalidated, submanagerGroups != nil, let table = tableView else {
            return
        }
        table.reloadVisibleRowsKeepingSelection { indexPath in
            guard let entry = messageEntryIfPresent(atDisplayIndex: indexPath.row) else {
                return false
            }
            return ChatGroupController.waitsHere(entry.message)
        }
    }

    /// Your name in this group, for the mentions of you written by name only.
    var selfGroupName: String? {
        // KHANDAQ (names, docs/NAMES.md §7): cleaned, as everyone sees it, without the suffix of a shared name.
        if let own = groupMembers.first(where: { $0.isSelf }), let name = own.cleanName ?? Optional(own.name), !name.isEmpty {
            return name
        }
        let name = NameDisplay.clean(try? submanagerGroups.groupSelfPeerName(for: chat))
        return name.isEmpty ? nil : name
    }

    /// The counter once a tenth of the room is left, then how many messages a longer text goes as:
    /// ChatGroupInputViewManager sends it in parts. The reply header travels in the first one.
    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.7): it counts the characters of the words against the 4096 of one
    /// message, as the field of a chat with a person does; an edit counts its bytes against the 1300 of the packet
    /// 0x41.
    func updateGroupComposeLimit() {
        guard let hintView = chatInputView?.hintView else {
            return
        }
        let text = chatInputView.text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else {
            hintView.setCounter(remaining: nil)
            chatInputView.sendBlocked = false
            return
        }
        // KHANDAQ (28.11.2026): an edit goes whole, in one packet with the markup it keeps.
        if let edit = messageEditor?.session {
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2): a text that waits for the group changes where it waits
            // and goes later as any text: the characters of its words against 4096, the markup it keeps not counted;
            // past them by how many, in the colour of a fault, as in a chat with a person.
            // KHANDAQ (task 50, MSG-44, 7.1): a caption is never a whole: its bytes with its markup against the room of
            // one message, as its Save counts them.
            if messageEditor?.changesACaptionInPlace == true {
                let left = AirComposeLimit.bytes - edit.parts.markup.utf8.count - text.utf8.count
                hintView.setCounter(text: AirComposeLimit.editCounterText(for: text, head: edit.parts.markup,
                                                                          maxBytes: AirComposeLimit.bytes),
                                    warning: left < 0)
            }
            else if messageEditor?.changesInPlace == true {
                let said = AirTextLimit.counter(of: text, edit: true)
                hintView.setCounter(text: said.map { AirTextLimit.words(of: $0) }, warning: said?.isOver ?? false)
            }
            else {
                hintView.setCounter(text: AirComposeLimit.editCounterText(for: text, head: edit.parts.markup))
            }
            chatInputView.sendBlocked = false
            return
        }
        // KHANDAQ (26.11.2026): the block of the members it mentions travels in the first part with the reply's header.
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.7): that head is in the first message and counted in none.
        let head = MessageReplyHelper.encode(replyController.pendingMeta, bodyText: "") + sentMentionBlock(for: text)
        hintView.setCounter(text: AirTextLimit.counterText(of: head + text, headUnits: head.utf16.count))
        chatInputView.sendBlocked = false
    }

    // MARK: Asking for the right to write

    /// "Write to a moderator" (or "the founder"), offered while only the moderators or the founder write:
    /// the private messages of the group, to the one who can be asked, or a choice among them when there
    /// are several. An observer has no such button: toxcore refuses an observer's private messages.
    func askModerator() {
        let moderators = AirGroupRoster.askable(groupMembers, right: groupComposeRight)
        guard !moderators.isEmpty else {
            return
        }
        if moderators.count == 1, let only = moderators.first {
            openPrivateThread(with: only)
            return
        }
        let sheet = UIAlertController(title: groupComposeRight.askTitle, message: nil, preferredStyle: .actionSheet)
        let now = Date().timeIntervalSince1970
        for member in moderators {
            let title = AirGroupRoster.askLine(for: member, now: now)
            sheet.addAction(UIAlertAction(title: title, style: .default) { [weak self] _ in
                self?.openPrivateThread(with: member)
            })
        }
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        sheet.popoverPresentationController?.sourceView = readOnlyBar
        sheet.popoverPresentationController?.sourceRect = readOnlyBar.bounds
        present(sheet, animated: true, completion: nil)
    }

    /// KHANDAQ (29.11.2026, P0): by the member's key: the peer number the list was drawn with can be another member's
    /// by now, as toxcore gives a freed number to the next one who joins.
    private func openPrivateThread(with member: AirGroupMember) {
        guard let peer = AirGroupMembers.peer(key: member.publicKey, peerId: member.peerId, in: chat, submanagerGroups: submanagerGroups) else {
            AirToast.show(String(localized: "air_group_author_not_here_format", NameDisplay.isolate(member.name)), in: view, above: groupToastAnchor)
            return
        }
        let controller = GroupPeerPrivateController(theme: theme,
                                                    chat: chat,
                                                    peer: peer,
                                                    submanagerGroups: submanagerGroups,
                                                    submanagerObjects: submanagerObjects)
        navigationController?.pushViewController(controller, animated: true)
    }

    /// KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): the other one of the two of a private message
    /// (the author of one we got, the recipient of ours), by the key the row kept, since their peer number changes
    /// when they reconnect; by the peer number on an older row without one. Nil when they are not in the group now.
    func privateAnswerPeer(for message: OCTMessageAbstract) -> OCTGroupPeer? {
        guard message.groupPrivateMessage, !chat.isInvalidated else {
            return nil
        }
        return AirGroupMembers.peer(key: message.groupPrivatePeerPubkey ?? "",
                                    peerId: UInt32(bitPattern: message.groupPrivatePeerId),
                                    in: chat,
                                    submanagerGroups: submanagerGroups)
    }

    /// Reply on a private entry: the conversation with the other one of the two, its field ready, where the answer
    /// goes to them alone.
    func openPrivateAnswer(to message: OCTMessageAbstract) {
        guard groupComposeRight.canWritePrivately, let peer = privateAnswerPeer(for: message) else {
            return
        }
        let controller = GroupPeerPrivateController(theme: theme,
                                                    chat: chat,
                                                    peer: peer,
                                                    submanagerGroups: submanagerGroups,
                                                    submanagerObjects: submanagerObjects)
        controller.focusesFieldOnAppear = true
        navigationController?.pushViewController(controller, animated: true)
    }

    // MARK: Transcript

    /// Where the entry stands in its run; the author in the first bubble of another member's run, in the tone of that
    /// member, and who wrote it for VoiceOver on every entry; beside the entries of another member, the column of their
    /// tile, which the last entry of a run shows.
    func configureGroupEntry(_ entry: ChatMovableDateCellModel, message: OCTMessageAbstract, row: Int) {
        entry.inGroup = true
        let label: String
        // What the bubble shows over the run where it shows less than `label` (a member's name without the role).
        var shownName: String?
        // The name over another member's entry that it names, which opens that member (openAuthor).
        var opensAuthor: String?
        // KHANDAQ (tester 21.11, 8255): the tile of another member's entry, and whether it stands for an author
        // nobody confirmed; none for yours.
        var tile: AirTileView.Style?
        var photo: UIImage?
        var unconfirmed = false
        if message.isOutgoing() {
            // KHANDAQ (owner, 01.12.2026, bubbles): the side says it is yours; only VoiceOver names you.
            label = String(localized: "air_you")
            entry.spokenAuthor = label
        }
        else if !submanagerGroups.isGroupMessageAttributable(message, in: chat) {
            // KHANDAQ (re-review 2026-08-22, KQ-03): a relayed row naming an author whose signing key has
            // gone stale is kept but not attributed: the name is replaced rather than annotated.
            // KHANDAQ (owner, D3 of 22.12.2026; GRP-29, DESIGN-ngc-signed-history-sync.md section 13): its line names
            // the author it claims, with a question mark, and the member that relayed it, by the names this device
            // knows; VoiceOver hears the question mark in words. In the bubble's meta colour with the plain tile, and
            // a tap on either opens nobody, as before.
            let relayed = GroupRelayedRowLine.ofRow(message,
                                                    members: groupMembers,
                                                    ours: AirGroupMembers.selfKey(in: groupMembers)
                                                        ?? submanagerGroups.groupSelfPublicKey(for: chat))
            label = relayed.line ?? String(localized: "air_group_author_unconfirmed")
            entry.authorColor = KQColor.bubbleOtherMeta
            entry.spokenAuthor = relayed.spoken ?? label
            tile = .unconfirmed
            unconfirmed = true
        }
        else {
            // peerName names an unknown peer number itself; nil is a relayed row with neither a number
            // nor a name frozen on it.
            let knownName = peerName(for: message)
            let name = knownName ?? String(localized: "air_group_author_unknown")
            // KHANDAQ (0.2.63): the role of the member who wrote it, by the key it kept, not of whoever has
            // its peer number now.
            let role = AirGroupTranscript.authorRole(key: AirGroupTranscript.authorKey(of: message),
                                                     peerId: message.groupSenderPeerId,
                                                     name: AirGroupTranscript.authorName(of: message),
                                                     among: groupMembers)
            label = AirGroupTranscript.authorLabel(name: name, role: role)
            // KHANDAQ (redesign v2, C06, the kit's `.km-author`; Android since W1, 65f6c8cea, DECISIONS-W1): the bubble
            // shows the name alone; VoiceOver still hears the role (spokenAuthor, the name's button).
            shownName = name
            // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7): in their tone, or the ink with Colored names off.
            entry.authorColor = AirBubbleFill.other.nameColor(tone: AirTone.color(at: AirTone.index(for: groupToneKey(for: message, name: name))),
                                                              inGroup: true)
            entry.spokenAuthor = label
            // KHANDAQ (0.2.58): an entry that kept neither its author's key nor a peer number names nobody
            // the group could have now, and a key of yours is you.
            let key = AirGroupTranscript.authorKey(of: message).uppercased()
            let named = !key.isEmpty || message.groupSenderPeerId != 0
            if named && (key.isEmpty || key != AirGroupMembers.selfKey(in: groupMembers)?.uppercased()) {
                opensAuthor = name
            }
            // KHANDAQ (tester 21.11, 8255): the member's tile of the band and the dossier, by the name and the key
            // the entry kept; an entry with no name has the plain tile. KHANDAQ (owner, 28.11.2026): so has an entry
            // the history brought without a signature over it, which opens its author as the name over the run does.
            if knownName == nil {
                tile = .unconfirmed
            }
            else {
                tile = .person(initials: AirInitials.from(name), tone: AirTone.index(for: groupToneKey(for: message, name: name)))
                // KHANDAQ (inbox #81): the member's photo, as their contact's, once the two of you exchanged IDs.
                photo = groupMemberPhotos.photo(forMember: key)
            }
        }

        let place = runPlace(forDisplayIndex: row)
        entry.runPlace = place
        let namesAuthor = !place.joinsAbove && !message.isOutgoing()
        entry.authorText = namesAuthor ? (shownName ?? label) : nil
        if namesAuthor, let name = opensAuthor {
            entry.onAuthorTap = { [weak self] source in
                self?.openAuthor(of: message, name: name, from: source)
            }
        }

        if let style = tile {
            let onTap: ((UIView) -> Void)?
            if unconfirmed {
                // The tile of an author nobody confirmed opens nobody: the message may not be theirs.
                onTap = { [weak self] _ in
                    self?.sayAuthorUnconfirmed()
                }
            }
            else if let name = opensAuthor {
                // As the name over the first entry of the run.
                onTap = { [weak self] source in
                    self?.openAuthor(of: message, name: name, from: source)
                }
            }
            else {
                onTap = nil
            }
            entry.authorTile = AirAuthorTile(style: style,
                                             photo: photo,
                                             shows: !place.joinsBelow,
                                             onTap: onTap)
        }
    }

    /// KHANDAQ (tester 21.11, 8255): a tap on the tile of an author nobody confirmed (KQ-03) says so, instead of opening
    /// a member who may not have written it.
    func sayAuthorUnconfirmed() {
        guard tableView?.isEditing != true else {
            return
        }
        AirToast.show(String(localized: "group_msg_sender_unverified"), in: view, above: groupToastAnchor)
    }

    /// KHANDAQ (0.2.58): the actions on the member who wrote `message`, from the name over the entry: the sheet
    /// of the member's row in the dossier (AirGroupMemberSheet), pointing at the name. The member is the one
    /// the group has now (AirGroupTranscript.author); an author who is not in the group now is said so in a
    /// toast, by `name`, the name over the entry.
    func openAuthor(of message: OCTMessageAbstract, name: String, from source: UIView) {
        guard !message.isInvalidated else {
            return
        }
        openMember(key: AirGroupTranscript.authorKey(of: message),
                   peerId: message.groupSenderPeerId,
                   keptName: AirGroupTranscript.authorName(of: message),
                   shownAs: name,
                   from: source,
                   rect: (source as? AirAuthorLabel)?.nameRect)
    }

    /// KHANDAQ (owner, 30.11.2026): the one way a name in the log opens a member, the name over an entry, its author's tile
    /// and a name in a system line alike: the member the group has now with `key` (AirGroupTranscript.author: by the key
    /// alone when there is one, else by `peerId` while that member still has `keptName`), the sheet of the member's row in
    /// the dossier with what you may do there, pointing at `rect` of `source`. A member who is not in the group now is said
    /// so in a toast, by `name`, the name that was tapped.
    func openMember(key: String, peerId: Int32, keptName: String?, shownAs name: String, from source: UIView, rect: CGRect?) {
        guard !chat.isInvalidated, tableView?.isEditing != true else {
            return
        }
        let members = AirGroupMembers.load(chat: chat, submanagerGroups: submanagerGroups)
        // An author toxcore does not list now (inbox #50) has no sheet: the toast says so, as before they were kept.
        guard let member = AirGroupTranscript.author(key: key, peerId: peerId, name: keptName, among: members),
              member.isListed else {
            AirToast.show(String(localized: "air_group_author_not_here_format", NameDisplay.isolate(name)), in: view, above: groupToastAnchor)
            return
        }
        authorSheet.present(for: member, from: source, rect: rect)
    }

    /// KHANDAQ (owner, 30.11.2026): the row of a system line (AirSystemLine): a member it names opens as the name over
    /// their entries does (openMember), by the key the row kept and by nothing else, never by the name; your own name and a
    /// name the row kept no key of open nothing. Two system lines in a row stand closer than the entries around them.
    func systemLineCell(for message: OCTMessageAbstract, at indexPath: IndexPath, in tableView: UITableView) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: AirSystemLineCell.reuseIdentifier, for: indexPath) as! AirSystemLineCell
        let row = indexPath.row
        // The log is flipped: the row above on the screen is the next one in the list.
        let insets = AirSystemLineMetrics.insets(systemAbove: isSystemLine(atDisplayIndex: row + 1),
                                                 systemBelow: isSystemLine(atDisplayIndex: row - 1))
        cell.show(AirSystemLine.of(message),
                  selfKey: AirGroupMembers.selfKey(in: groupMembers),
                  insets: insets,
                  onOpen: { [weak self] name, source, rect in
                      self?.openSystemLineMember(name, from: source, rect: rect)
                  })
        return cell
    }

    /// KHANDAQ (GRP-16 stage 3, rule 10): a service line of the log with `line`, which names no member: an event of a
    /// topic taken.
    func serviceLineCell(saying line: String, at indexPath: IndexPath, in tableView: UITableView) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: AirSystemLineCell.reuseIdentifier, for: indexPath) as! AirSystemLineCell
        let row = indexPath.row
        let insets = AirSystemLineMetrics.insets(systemAbove: isSystemLine(atDisplayIndex: row + 1),
                                                 systemBelow: isSystemLine(atDisplayIndex: row - 1))
        cell.show(AirSystemLine.plain(line), selfKey: nil, insets: insets, onOpen: nil)
        return cell
    }

    /// A name of a system line, from a tap on it: the member with the key the line kept.
    func openSystemLineMember(_ name: AirSystemLine.Name, from source: UIView, rect: CGRect) {
        guard !name.key.isEmpty else {
            return
        }
        openMember(key: name.key, peerId: 0, keptName: nil, shownAs: name.name, from: source, rect: rect)
    }

    /// Whether the row at `row` of the log is a system line drawn as one, or an event of a topic taken (GRP-16).
    private func isSystemLine(atDisplayIndex row: Int) -> Bool {
        return messageEntryIfPresent(atDisplayIndex: row).map { ForumTopicScreens.isServiceLine($0.message) } ?? false
    }

    /// What a toast of the conversation stands above: the field, or the bar in its place while you may only
    /// read.
    var groupToastAnchor: UIView? {
        if let bar = readOnlyBar, !bar.isHidden {
            return bar
        }
        return chatInputView
    }

    /// KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): who sees a private message of the feed: the
    /// member ours went to, by the key it kept, or you.
    func privateNote(for message: OCTMessageAbstract) -> String {
        guard message.isOutgoing() else {
            return String(localized: "air_group_private_to_you")
        }
        let key = (message.groupPrivatePeerPubkey ?? "").uppercased()
        let name = key.isEmpty ? nil : groupMembers.first(where: { $0.publicKey == key })?.name
        return String(localized: "air_group_private_to_format", NameDisplay.isolate(name ?? String(localized: "air_group_author_unknown")))
    }

    /// The member a mention in the feed names, from a tap on it: their sheet, or a toast when the group does not have
    /// them now. Nothing for a mention of you.
    func openMentioned(key: String, mentions: [GroupMentionHelper.MentionEntry], from source: UIView) {
        guard !chat.isInvalidated, tableView?.isEditing != true else {
            return
        }
        let wanted = key.uppercased()
        if let member = groupMembers.first(where: { $0.publicKey == wanted }), member.isListed {
            if !member.isSelf {
                authorSheet.present(for: member, from: source)
            }
            return
        }
        let handle = mentions.first(where: { $0.pubkey.uppercased() == wanted })?.handle ?? ""
        AirToast.show(String(localized: "air_group_author_not_here_format", NameDisplay.isolate("@" + handle)), in: view, above: groupToastAnchor)
    }

    /// Whether a message names you, as `parsed` reads it (docs/DESIGN-group-mentions-hidden.md section 1). KHANDAQ
    /// (GRP-38): by your key in this group with a handle of yours, or by a whole "@" token of its own words that is
    /// one, as a notification tells it; by your name in its block while the members give you no key. KHANDAQ (task 48,
    /// 24.12.2026): by your name as the screen keeps it (groupSelfNameRead): a row asks toxcore for nothing while it is
    /// drawn. KHANDAQ (GRP-08): or by a key you had in the group before a rejoin, as read with the members
    /// (groupEarlierSelfKeys).
    func groupMessageMentionsMe(_ parsed: GroupMentionHelper.ParsedGroupText) -> Bool {
        return AirGroupTranscript.mentionsMe(parsed, selfKey: AirGroupMembers.selfKey(in: groupMembers),
                                             selfName: groupSelfNameRead, earlierKeys: groupEarlierSelfKeys)
    }

    /// The member's tone comes from their key in the group, as on their tile in the band and the
    /// dossier; from the name when an older row has no key.
    private func groupToneKey(for message: OCTMessageAbstract, name: String) -> String {
        return AirGroupTranscript.toneKey(of: message, name: name)
    }

    /// Where the bubble of the row at `row` stands in its run. The row after it in reading order is the one above it in
    /// the list.
    private func runPlace(forDisplayIndex row: Int) -> AirBubbleRunPlace {
        guard let key = groupRunKey(forDisplayIndex: row) else {
            return .alone
        }
        let older = shownRow(from: row, by: 1)
        let newer = shownRow(from: row, by: -1)
        return AirTranscript.place(of: key,
                                   after: older.flatMap { groupRunKey(forDisplayIndex: $0) },
                                   before: newer.flatMap { groupRunKey(forDisplayIndex: $0) },
                                   marked: hasMark(atDisplayIndex: row),
                                   nextMarked: newer.map { hasMark(atDisplayIndex: $0) } ?? false)
    }

    /// The nearest row in the direction of `step` that is drawn: a caption inside its photo has no row of its own.
    private func shownRow(from row: Int, by step: Int) -> Int? {
        let count = displayableRowCount()
        var next = row + step
        while next >= 0 && next < count {
            guard isMergedCaptionEntry(atRow: next) else {
                return next
            }
            next += step
        }
        return nil
    }

    /// Whether a day, the unread mark or the title of a place in the feed (GRP-16) stands over the row at `row`.
    private func hasMark(atDisplayIndex row: Int) -> Bool {
        let id = messageEntryIfPresent(atDisplayIndex: row)?.message.uniqueIdentifier
        return (id.map { unreadBand.marks($0) } ?? false) || daySeparatorString(forDisplayIndex: row) != nil
            || feedTitle(forDisplayIndex: row) != nil
    }

    private func groupRunKey(forDisplayIndex row: Int) -> AirRunKey? {
        guard let message = messageEntryIfPresent(atDisplayIndex: row)?.message else {
            return nil
        }
        return AirGroupTranscript.runKey(of: message, in: chat, groups: submanagerGroups)
    }
}

extension UITableView {
    /// KHANDAQ (0.2.63): the visible rows drawn again with what they say now, and the ones you had picked still
    /// picked. reloadRows takes the selection off every row it reloads, and the selection is all that Delete and
    /// Copy act on: the messages picked for them came unpicked whenever a verdict on the history, a member or your
    /// key arrived meanwhile. `which` picks the rows among the visible ones; all of them unless it is given.
    ///
    /// KHANDAQ (UX-1, NET-01): nothing while the source has another count of rows than the table was told: a write of the
    /// profile on this thread is in the source at once, and the table hears of it on a later turn of the loop. A reload in
    /// between read the source at places that had moved, past its end, and UIKit throws on a count it was not told. The
    /// change reloads the whole table once it is told (handleMessagesChange), these rows with it.
    func reloadVisibleRowsKeepingSelection(which: (IndexPath) -> Bool = { _ in true }) {
        guard holdsTheRowsOfItsSource else {
            return
        }
        let visible = (indexPathsForVisibleRows ?? []).filter(which)
        guard !visible.isEmpty else {
            return
        }
        let picked = Set(indexPathsForSelectedRows ?? []).intersection(visible)
        reloadRows(at: visible, with: .none)
        for indexPath in picked {
            selectRow(at: indexPath, animated: false, scrollPosition: .none)
        }
    }

    /// All the rows, the same ones, drawn again, and the ones you had picked still picked.
    func reloadDataKeepingSelection() {
        let picked = indexPathsForSelectedRows ?? []
        reloadData()
        for indexPath in picked {
            selectRow(at: indexPath, animated: false, scrollPosition: .none)
        }
    }
}
