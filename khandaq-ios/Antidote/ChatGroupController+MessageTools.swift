// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

extension ChatGroupController {
    func installMessageToolsUI() {
        tableView.allowsMultipleSelectionDuringEditing = true
        // KHANDAQ (redesign v2, C06-group Select): the check of a row in Select on the switch's action colour, as in a
        // person's chat and the list; it was the system's blue.
        tableView.tintColor = KQColor.switchOn

        // KHANDAQ (inbox #122, G3): Forward for the messages chosen, as in a chat with a person. KHANDAQ (redesign v2,
        // C06-group Select): the bar of a person's chat (ChatSelectBar), with Copy after Forward: the glyphs of the
        // message menu, Delete in danger, the count of the picked in the middle. It was Delete, Forward and the word
        // Copy in the link colour.
        editMessagesToolbar = ChatSelectBar(target: self,
                                            forward: #selector(ChatGroupController.editMessagesForwardButtonPressed),
                                            copy: #selector(ChatGroupController.editMessagesCopyButtonPressed),
                                            delete: #selector(ChatGroupController.editMessagesDeleteButtonPressed),
                                            identifiers: "group.select")
        editMessagesToolbar.isHidden = true
        // Over the composer, edge to edge: it takes the composer's height and never sets it (as in a person's chat).
        editMessagesToolbar.setContentHuggingPriority(.defaultLow, for: .vertical)
        view.addSubview(editMessagesToolbar)

        // KHANDAQ (inbox #111): in the place of the field, as in a chat with a person. Over the field it covered the
        // newest rows of the log, and the marks of those it held picked; the log reaches down to the field either way.
        editMessagesToolbar.snp.makeConstraints {
            $0.edges.equalTo(chatInputView)
        }

        // KHANDAQ (redesign stage 3, E13): search waits behind its button in the header
        // (groupSearchButtonPressed) and goes back behind it once closed.
    }

    func setupGroupMessageSearch() {
        let searchController = UISearchController(searchResultsController: nil)
        searchController.obscuresBackgroundDuringPresentation = false
        searchController.searchResultsUpdater = self
        searchController.delegate = self
        searchController.searchBar.placeholder = String(localized: "group_messages_search_placeholder")
        // KHANDAQ (task 56, APP-15 level 2b): beside a person's bars the field stands on a plate of the screens.
        ChatMessageSearch.standFieldOnAPlate(of: searchController.searchBar)
        // KHANDAQ (inbox #53, 29.11.2026): the field in the header, the steps over the keyboard (ChatSearchStepper).
        ChatMessageSearch.keepFieldInHeader(of: navigationItem)
        navigationItem.searchController = searchController
        // The log is vertically flipped, which inverts the pull-to-reveal gesture: the bar stays put.
        navigationItem.hidesSearchBarWhenScrolling = false
        definesPresentationContext = true
        messageSearchController = searchController
        searchStepper.host = self
    }

    @objc func groupSearchButtonPressed() {
        if messageSearchController == nil {
            setupGroupMessageSearch()
            navigationController?.navigationBar.setNeedsLayout()
            navigationController?.view.layoutIfNeeded()
        }
        // The bar has to be in the navigation bar before it can take the keyboard.
        DispatchQueue.main.async { [weak self] in
            guard let controller = self?.messageSearchController else {
                return
            }
            controller.isActive = true
            DispatchQueue.main.async {
                controller.searchBar.becomeFirstResponder()
            }
        }
    }

    /// KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 3): every loaded message, a search open or not: a search
    /// leaves none out.
    func displayableRowCount() -> Int {
        // KHANDAQ (task 48): of the log as the screen holds it (logRows).
        return min(visibleMessages, logRows.count)
    }

    func messageEntry(atDisplayIndex index: Int) -> (message: OCTMessageAbstract, storageIndex: Int) {
        return messageEntryIfPresent(atDisplayIndex: index) ?? (messages[index], index)
    }

    /// KHANDAQ (TF 143032): the entry at the row `index` as the table asks for it, nil where the source has no such row
    /// now. `messages` is live: a write of the profile on this thread (a message deleted here, the history cleared, a
    /// member's retraction) is in it at once, and the table hears of it on a later turn of the loop, when
    /// handleMessagesChange reloads it. A pass of the table's layout in between asked for a row past the new end, and
    /// Realm threw. What reads a row the table gives, rather than one of the source, reads it here.
    /// KHANDAQ (task 48): the row of the log as the screen holds it (logRows), found by its id: nil for one that went
    /// since. Read in `messages`, a log a write had moved on ran its whole query again for it.
    func messageEntryIfPresent(atDisplayIndex index: Int) -> (message: OCTMessageAbstract, storageIndex: Int)? {
        guard index >= 0, index < displayableRowCount(), let message = logRow(index) else {
            return nil
        }
        return (message, index)
    }

    func quoteText(for message: OCTMessageAbstract) -> String? {
        MessageReplyHelper.previewText(for: message)
    }

    /// Whether Reply is offered on `message`. KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): a reply
    /// into the group would quote private words to everyone, so a private entry is answered privately, to the other
    /// one of the two, while they are in the group and you may write to them.
    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 2.2): not where we may only read, where startReply did nothing.
    /// KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8): nor in a group we left, privately neither: the reply opened
    /// with no field to write it in, and nothing could go.
    func canReply(to message: OCTMessageAbstract) -> Bool {
        guard groupTakesOurMessages else {
            return false
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): a message of a topic closed to us offers no Reply, in
        // its menu or by a swipe, wherever it shows; a manager still gets it.
        guard !closedToUs(rowOf: message) else {
            return false
        }
        guard message.groupPrivateMessage else {
            return groupComposeRight == .write && quoteText(for: message) != nil
        }
        return groupComposeRight.canWritePrivately && privateAnswerPeer(for: message) != nil
    }

    /// Whether the group takes our messages: we did not leave it (docs/GROUP-SETTINGS.md section 8; the desktop's
    /// isLeft, Android's HelperGroup.group_takes_our_messages).
    var groupTakesOurMessages: Bool {
        guard !chat.isInvalidated, let groups = submanagerGroups else {
            return false
        }
        return !groups.isGroupLeft(for: chat)
    }

    /// Whether our reactions can go to the group. KHANDAQ (MSG-07): a reaction is a custom packet, which toxcore refuses
    /// to an observer alone (gc_send_custom_packet returns -3 for a self role of observer), whoever may write texts there,
    /// and nothing goes to a group we left; the reaction stood under the message as ours and went nowhere. Read as Reply
    /// reads our role (groupComposeRight); the desktop asks the same (GroupChatForm::canReactTo), Android too
    /// (HelperGroup.group_may_react).
    var mayReactInGroup: Bool {
        return groupTakesOurMessages && groupComposeRight != .observer
    }

    /// Whether the quick reactions are offered on `message`: where our reactions can go, and not on a private message of
    /// the group, which has no id the other side could match (Android `groupRowAddressable`). KHANDAQ (MSG-45, task 52,
    /// D10): the one rule of the lines that take a reaction, the double tap's too: no text still in transit, no file
    /// without its id. `mayReact`: whether ours can go, when it was read already (quickReactionRight); else it is read.
    func offersQuickReactions(on message: OCTMessageAbstract, mayReact: Bool? = nil) -> Bool {
        return QuickReaction.takes(message, in: .group, groupMayReact: mayReact ?? mayReactInGroup,
                                   choosing: tableView.isEditing)
    }

    /// KHANDAQ (MSG-45, task 52): whether our reactions can go to the group (mayReactInGroup), as the double tap reads it
    /// in a turn of the main loop: for the rows a pass of the table draws, the actions a screen reader reads, a touch.
    /// Read once for them all: mayReactInGroup asks the groups manager whether we left the group, which it reads on the
    /// queue of its database and waits for, and a pass asked it for every row it drew. Read again in the next turn,
    /// and as soon as the screen reads our role again (refreshGroupAir sets groupComposeRight).
    var quickReactionRight: Bool {
        if let right = quickReactionRightOfTheTurn {
            return right
        }
        let right = mayReactInGroup
        quickReactionRightOfTheTurn = right
        DispatchQueue.main.async { [weak self] in
            self?.quickReactionRightOfTheTurn = nil
        }
        return right
    }

    /// `quoting`: what the quote says instead of the message's words (an album's, ChatReplyController.startReply).
    func startReply(to message: OCTMessageAbstract, quoting: String? = nil) {
        // KHANDAQ (GRP-19): nothing goes from a group we left, whichever way the reply was asked for.
        guard groupTakesOurMessages else {
            return
        }
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 4): a whole by any of its parts: its first part, where
        // the log shows it, quoted by the words of the whole. KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): a row of a
        // caption that came in the fields of its file's BEGIN by its file, none once the file is gone; a reply to such
        // a file, or to its album, quotes its label alone: the caption went only to the members the file went to, and
        // the reply goes to the whole group.
        guard let message = BeginCaptionRows.replyTarget(of: GroupWholeShown.whole(of: message)) else {
            return
        }
        let wholeWords = message.groupWholeIndex == 1 ? GroupWholeShown.plainBody(of: message) : nil
        let quoting = BeginCaptionRows.quote(of: message) ?? quoting
        if message.groupPrivateMessage {
            openPrivateAnswer(to: message)
            return
        }
        // KHANDAQ (redesign stage 3, E13): no reply where you may only read; the field is not there.
        guard groupComposeRight == .write else {
            return
        }
        closeSearchForTheField()
        // KHANDAQ (inbox #65, 29.11): an entry the chat shows as of an author not confirmed is quoted as of nobody.
        replyController.startReply(to: message, submanagerObjects: submanagerObjects, own: ownReplyAuthor, theme: theme,
                                   withholdsAuthor: !submanagerGroups.isGroupMessageAttributable(message, in: chat),
                                   quoting: quoting ?? wholeWords)
        _ = chatInputView.becomeFirstResponder()
    }

    /// KHANDAQ (0.2.56): the group knows you by the name you have in it, else by your profile name. The
    /// members list is not asked: it names you "You" or "Peer N" while toxcore has no name for you.
    /// KHANDAQ (28.11.2026, the tap on a quote): and by your key in the group, as Android and the desktop name you.
    var ownReplyAuthor: ChatReplyController.OwnAuthor {
        let groupName = ((try? submanagerGroups.groupSelfPeerName(for: chat)) ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        // KHANDAQ (names, docs/NAMES.md §3.5): the reply header travels with the name toxcore announces.
        return ChatReplyController.OwnAuthor(name: groupName.isEmpty ? submanagerUser?.userName() : groupName, // names: raw
                                             publicKey: submanagerGroups?.groupSelfPublicKey(for: chat))
    }

    /// KHANDAQ (28.11.2026, the tap on a quote): who wrote the messages of the group, as a reply's header names them:
    /// a member by the key the entry kept of them, we by our key in the group.
    var replyTargetAuthors: ReplyTargetMatcher.Authors {
        return .group(ownTail: ownReplyTail)
    }

    /// KHANDAQ (wave 1, 30.11.2026, inbox #89): the tail of our key in the group, as a reply's header names us.
    var ownReplyTail: String {
        return MessageReplyHelper.pubkeyTail(submanagerGroups?.groupSelfPublicKey(for: chat))
    }

    /// KHANDAQ (02.12.2026, inbox #115): the group as the line over the quote of `reply` reads it (ReplyHeads.Chat): a
    /// relayed entry of an author nobody confirmed is nobody's (AirGroupTranscript.withholdsAuthor).
    func replyHeadsChat(for reply: OCTMessageAbstract) -> ReplyHeads.Chat {
        let messages = self.messages
        let chat = self.chat
        let groups = submanagerGroups
        return ReplyHeads.chat(near: { ReplyTargetMatcher.messagesNear($0, in: messages) },
                               reply: reply,
                               authors: replyTargetAuthors,
                               names: replyAuthorNames,
                               ownTail: ownReplyTail,
                               isGroup: true,
                               withholds: { message in
                                   groups.map { AirGroupTranscript.withholdsAuthor(of: message, in: chat, groups: $0) } ?? false
                               },
                               // KHANDAQ (B1): a picture says its caption, and a caption saved empty is told.
                               captionOf: replyController.captionOf,
                               deletedWithin: { [deletedReplyTargets] in deletedReplyTargets.deleted(fromMs: $0, toMs: $1) })
    }

    func attachReplyQuoteHandler(to model: ChatReplyQuoting, of reply: OCTMessageAbstract, messages: Results<OCTMessageAbstract>) {
        // KHANDAQ (inbox #10, 27.11): a quote of a deleted message leads nowhere; the nearest one of its time is another.
        guard let meta = model.replyMeta, !meta.targetDeleted else {
            model.onReplyQuoteTap = nil
            return
        }
        let replyId = reply.uniqueIdentifier
        model.onReplyQuoteTap = { [weak self] in
            guard let self = self, !self.chat.isInvalidated, let tableView = self.tableView else {
                return
            }
            self.replyController.scrollToReplyTarget(meta,
                                                     messages: messages,
                                                     authors: self.replyTargetAuthors,
                                                     tableView: tableView,
                                                     theme: self.theme,
                                                     displayRow: { [weak self] storageIndex in
                                                         self?.replyTargetRow(forStorageIndex: storageIndex)
                                                     },
                                                     ensureLoaded: { [weak self] targetIndex in
                                                         self?.loadHistory(through: targetIndex)
                                                     },
                                                     closeSearch: { [weak self] in
                                                         self?.closeMessageSearch() ?? false
                                                     },
                                                     returns: self.replyReturns,
                                                     replyId: replyId,
                                                     notInChat: { [weak self] in
                                                         guard let self = self else { return }
                                                         AirToast.show(String(localized: "chat_reply_target_missing"),
                                                                       in: self.view,
                                                                       above: self.groupToastAnchor)
                                                     })
            // KHANDAQ (29.11.2026, the way back from a quote, as in Telegram): the button down comes back here.
            self.updateScrollDownButton()
        }
    }

    /// KHANDAQ (29.11.2026, review of the tap on a quote): the row that shows the message at `storageIndex`. A caption
    /// merged into the bubble of its file has no row of its own (isMergedCaptionRow): the row of the file, the next
    /// older message, shows it. KHANDAQ (inbox #109, MSG-20): an album shows its items, their copies and its caption in
    /// its entry, at its anchor, and a quote of any of them leads there; the row after one was the next item, or
    /// another message. nil when the log leaves the message out.
    func replyTargetRow(forStorageIndex storageIndex: Int) -> Int? {
        if storageIndex >= 0, storageIndex < messages.count,
           let album = albumLog.album(containing: messages[storageIndex]) {
            let anchor = messages.indexOfObject(album.anchor)
            return anchor >= 0 ? displayIndex(forStorageIndex: anchor) : nil
        }
        // KHANDAQ (15.12.2026, inbox #171): the line of a forwarded file leads to its file, wherever the line stands.
        if storageIndex >= 0, storageIndex < messages.count,
           let file = lineLog.file(ofLine: messages[storageIndex]) {
            let at = messages.indexOfObject(file)
            return at >= 0 ? displayIndex(forStorageIndex: at) : nil
        }
        let merged = isMergedCaptionRow(storageIndex: storageIndex)
        return displayIndex(forStorageIndex: merged ? storageIndex + 1 : storageIndex)
    }

    /// KHANDAQ (inbox #109, MSG-20): the caption the log shows under `message`, a picture: its album's under any item
    /// of an album, else the text merged into its bubble (captionMessage); nil for none (ChatReplyController.captionOf).
    func captionShown(under message: OCTMessageAbstract) -> OCTMessageAbstract? {
        guard !message.isInvalidated, message.messageFile != nil else {
            return nil
        }
        if let album = albumLog.album(containing: message) {
            return album.caption
        }
        let index = messages.indexOfObject(message)
        return index >= 0 ? captionMessage(forFileAtStorageIndex: index) : nil
    }

    /// KHANDAQ (29.11.2026, review of the tap on a quote): loads the history down to the message at `storageIndex` and
    /// the file before it, which a caption there is merged into, with a portion more. What is loaded stays loaded.
    func loadHistory(through storageIndex: Int) {
        guard storageIndex + 2 > visibleMessages, visibleMessages < messages.count else {
            return
        }
        visibleMessages = min(messages.count, max(visibleMessages, storageIndex + 30))
        tableView?.reloadData()
    }

    /// KHANDAQ (MSG-13, the owner's word of 15.12.2026, as Telegram): Reply or Edit chosen while the search is open
    /// closes it, and the field comes back at once with the bar over it. Under the steps of the search the bar stood
    /// out of sight and the field took the keyboard unseen (ChatSearchStepper.place): the one who chose it saw
    /// nothing happen. As Cancel closes it: the steps give the field its place back, and the query goes with it.
    func closeSearchForTheField() {
        guard let search = messageSearchController, search.isActive else {
            return
        }
        search.isActive = false
    }

    /// KHANDAQ (29.11.2026, review of the tap on a quote): closes the search, so that the log shows every message it
    /// loaded again; false when no search filters the log.
    func closeMessageSearch() -> Bool {
        guard !messageSearchQuery.isEmpty else {
            return false
        }
        messageSearchQuery = ""
        if let search = messageSearchController {
            search.searchBar.text = ""
            search.isActive = false
        }
        tableView?.reloadData()
        return true
    }

    /// KHANDAQ (28.11.2026, the tap on a quote): the row of the log that shows the message at `storageIndex`; nil when
    /// it is not loaded. A search leaves no message out (inbox #114).
    func displayIndex(forStorageIndex storageIndex: Int) -> Int? {
        let loadedCount = min(visibleMessages, messages.count)
        guard storageIndex >= 0, storageIndex < loadedCount else {
            return nil
        }
        return storageIndex
    }

    func appendQuote(from message: OCTMessageAbstract) {
        startReply(to: message)
    }

    func toggleTableViewEditing(_ editing: Bool, animated: Bool) {
        // KHANDAQ (inbox #123): Select hides the down button, and gives it back (DESIGN-resume-position.md section 6).
        defer {
            downButtonStateChanged()
        }
        // KHANDAQ (TF 143033): what was picked goes with the editing it was picked in.
        forgetPickedMessages()
        tableView.airSetEditing(editing, animated: animated)
        // KHANDAQ (task 19 B): Select hides the jump buttons of the marks.
        badgeJumps?.refresh()
        editMessagesToolbar.isHidden = !editing
        editMessagesToolbar.setCount(pickedMessageIds.count)
        // KHANDAQ (inbox #53, 29.11.2026): the bar of the picked messages takes the place of the steps of a search.
        if searchStepper.isOpen {
            placeSearchSteps(animated: animated)
        }

        if editing {
            _ = chatInputView.resignFirstResponder()
            // KHANDAQ (redesign v2, C06-group Select): the title gives way, as in a person's chat, and the stack's back
            // item stands alone before Cancel. Beside the name, Cancel found no room on iOS 27 (27.2, 19.12.2026): the
            // bar put everything behind its "⋯" and showed neither the way back nor Cancel. The title comes back with
            // the header's buttons (updateGroupInfoBarButton).
            navigationItem.drawsOwnBack = false
            navigationItem.leftBarButtonItems = []
            // KHANDAQ (iOS 27, 19.12.2026): the actions drawn on the bar give way to Cancel too.
            navigationItem.drawnTrailingActions = nil
            navigationItem.rightBarButtonItems = [UIBarButtonItem(
                    title: String(localized: "alert_cancel"),
                    style: .plain,
                    target: self,
                    action: #selector(ChatGroupController.cancelEditingButtonPressed))]
        }
        else {
            updateGroupInfoBarButton()
        }
    }

    @objc func editMessagesDeleteButtonPressed() {
        // KHANDAQ (TF 143033): the messages picked that are still here, wherever their rows are now.
        let picked = pickedEntries()
        guard !picked.isEmpty else {
            return
        }

        // KHANDAQ (media albums, DESIGN-media-albums.md 5.3): an album picked goes whole.
        let toRemove = picked.flatMap { entry -> [OCTMessageAbstract] in
            return albumLog.rows(pickedWith: entry.message)
        }
        // KHANDAQ (inbox #146, docs/MESSAGE-MENU.md 2.2): a photo or a video goes with the caption under it, the way its
        // picture goes: from this phone, as a file of a group does here.
        let captions = picked.compactMap { captionDeleted(with: $0) }
        // Those not picked themselves, found before any row goes: a text of ours retracted below is removed at once
        // (deleteGroupMessageForBoth), and a removed row read again throws an RLMException, which ends the app.
        let pickedIds = Set(toRemove.filter { !$0.isInvalidated }.compactMap { $0.uniqueIdentifier })
        let captionsToo = captions.filter { caption in
            guard let id = caption.uniqueIdentifier else {
                return false
            }
            return !pickedIds.contains(id)
        }
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 6): a manager's Delete of members' messages moderates them,
        // the ones picked first, then what goes with them, each once.
        let chosenRows = picked.map { $0.message }.filter { !$0.isInvalidated }
        var seenIds = Set(chosenRows.compactMap { $0.uniqueIdentifier })
        let withThem = (toRemove + captionsToo).filter { row in
            guard !row.isInvalidated, let id = row.uniqueIdentifier else {
                return false
            }
            return seenIds.insert(id).inserted
        }
        if presentModerationSheet(rows: chosenRows + withThem, chosen: chosenRows.count, ended: { [weak self] in
            self?.toggleTableViewEditing(false, animated: true)
        }) {
            return
        }
        // KHANDAQ (#193): own group TEXT messages retract for everyone; the rest delete locally.
        // KHANDAQ (tester 21.11, 8256/8261): locally through the groups submanager, which keeps them deleted when the
        // history sync brings them again.
        var localOnly = [OCTMessageAbstract]()
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 3): a text of ours retracted takes the parts of its whole with
        // it, which may be among those picked, and a row gone is read no more.
        for message in toRemove where !message.isInvalidated {
            if retractsForEveryoneHere(message) {
                submanagerGroups.deleteGroupMessage(forBoth: message, in: chat)
            } else {
                localOnly.append(message)
            }
        }
        for caption in captionsToo where !caption.isInvalidated {
            localOnly.append(caption)
        }
        submanagerGroups.removeGroupMessages(localOnly, in: chat)
        toggleTableViewEditing(false, animated: true)
    }

    /// KHANDAQ (inbox #122, G3): every message chosen, oldest first, to the chats chosen in the picker; an album picked
    /// goes whole (DESIGN-media-albums.md 5.2).
    @objc func editMessagesForwardButtonPressed() {
        guard let selectedRows = tableView.indexPathsForSelectedRows, !selectedRows.isEmpty else {
            return
        }
        // KHANDAQ (inbox #168, DESIGN-forward-multi.md 9): Select stays while the picker is open: Cancel and a swipe down
        // bring the choice back as it was, and Send ends it. Files not here yet keep the picker shut, and the toast says
        // why.
        _ = presentsForwardPicker(pickedForForward(at: selectedRows), self) { [weak self] in
            self?.toggleTableViewEditing(false, animated: true)
        }
    }

    /// What the entries chosen at `rows` stand for, in the order of the log: a message, or an album whole, or (inbox
    /// #153) a photo or a video with the caption under it, which is not forwarded apart. KHANDAQ (inbox #153, G9): the
    /// oldest first; the newest is the row at 0, and the choice went the newest first.
    func pickedForForward(at rows: [IndexPath]) -> [MessageForwarder.Picked] {
        let forward = Self.oldestFirst(rows).map { indexPath -> MessageForwarder.Picked in
            let message = messageEntry(atDisplayIndex: indexPath.row).message
            if let album = albumLog.album(anchoredAt: message) {
                return .album(album)
            }
            return MessageForwarder.picked(message, caption: pictureCaption(of: message), line: lineLog.line(of: message))
        }
        var captions = Set<String>()
        for case .picture(_, let caption) in forward {
            captions.insert(caption.uniqueIdentifier ?? "")
        }
        // KHANDAQ (15.12.2026, inbox #171): nor the line of a file, which goes with it.
        for case .lined(_, let line) in forward {
            captions.insert(line.uniqueIdentifier ?? "")
        }
        return forward.filter { entry in
            guard case .message(let message) = entry else {
                return true
            }
            return message.isInvalidated || !captions.contains(message.uniqueIdentifier ?? "")
        }
    }

    /// KHANDAQ (inbox #153, G9): the rows of a choice in the order of the log, oldest first.
    static func oldestFirst(_ rows: [IndexPath]) -> [IndexPath] {
        return rows.sorted { $0.row > $1.row }
    }

    /// KHANDAQ (inbox #153): the caption the log shows under the photo or the video `message`, which goes with it; nil for
    /// none and for an item of an album, whose caption is the album's.
    func pictureCaption(of message: OCTMessageAbstract) -> OCTMessageAbstract? {
        // KHANDAQ (15.12.2026, inbox #171): a forwarded file goes with its line instead (lineLog).
        guard !message.isInvalidated, albumLog.album(containing: message) == nil,
              lineLog.line(of: message) == nil else {
            return nil
        }
        return captionShown(under: message)
    }

    @objc func editMessagesCopyButtonPressed() {
        // KHANDAQ (TF 143033): the messages picked that are still here, wherever their rows are now.
        let picked = pickedEntries()
        guard !picked.isEmpty else {
            return
        }

        // KHANDAQ (21.12.2026): the oldest first, a photo by its caption, as in a chat with a person (ChatSelectCopy).
        if let text = ChatSelectCopy.text(of: picked, albums: albumLog,
                                          caption: { self.captionMessage(forFileAtStorageIndex: $0) }) {
            menuPasteboard.string = text
        }
        toggleTableViewEditing(false, animated: true)
    }

    @objc func cancelEditingButtonPressed() {
        toggleTableViewEditing(false, animated: true)
    }

    func presentMessageActions(for message: OCTMessageAbstract, sourceView: UIView, sourceRect: CGRect) {
        guard !ForumTopicScreens.isServiceLine(message) else {
            return
        }

        let alert = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)

        if canReply(to: message) {
            alert.addAction(UIAlertAction(title: String(localized: "chat_reply_action"), style: .default) { [weak self] _ in
                self?.startReply(to: message)
            })
        }

        alert.addAction(UIAlertAction(title: String(localized: "chat_forward_action"), style: .default) { [weak self] _ in
            guard let self = self else { return }
            MessageForwarder.presentForwardPicker(for: message, caption: self.pictureCaption(of: message),
                                                  line: self.lineLog.line(of: message), from: self,
                                                  sourceView: sourceView)
        })

        alert.addAction(UIAlertAction(title: String(localized: "group_messages_select_action"), style: .default) { [weak self] _ in
            self?.toggleTableViewEditing(true, animated: true)
        })

        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))

        if let popover = alert.popoverPresentationController {
            popover.sourceView = sourceView
            popover.sourceRect = sourceRect
        }

        present(alert, animated: true, completion: nil)
    }
}

extension ChatGroupController: ChatReplySwipeDelegate {
    func chatCellCanReply(_ cell: ChatMovableDateCell) -> Bool {
        // As startReply and the message menu: only where you may write, and only what can be quoted; a private entry,
        // answered privately, where you may write privately.
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id (drawnEntry(of:)).
        guard !tableView.isEditing, let message = drawnEntry(of: cell)?.message else {
            return false
        }
        guard message.groupPrivateMessage || groupComposeRight == .write else {
            return false
        }
        return canReply(to: message)
    }

    func chatCellDidRequestReply(_ cell: ChatMovableDateCell) {
        chatMovableDateCellReplyPressed(cell)
    }
}

extension ChatGroupController: UISearchControllerDelegate {
    /// KHANDAQ (inbox #53, 29.11.2026): the steps through the matches take the place of the field.
    func willPresentSearchController(_ searchController: UISearchController) {
        searchStepper.host = self
        searchStepper.open()
        placeSearchSteps(animated: true)
    }

    /// KHANDAQ (task 56, APP-15 level 2b): as a search opens, the system sets the words of the field in its own
    /// colour, over the plate's (iOS 26.5, 30.12.2026): the plate is laid again once the search has opened.
    func didPresentSearchController(_ searchController: UISearchController) {
        ChatMessageSearch.standFieldOnAPlate(of: searchController.searchBar)
    }

    /// Cancel: the field comes back.
    func willDismissSearchController(_ searchController: UISearchController) {
        searchStepper.close()
        placeSearchSteps(animated: true)
    }

    /// Search goes back behind its button once it is closed.
    func didDismissSearchController(_ searchController: UISearchController) {
        navigationItem.searchController = nil
        messageSearchController = nil
        guard !messageSearchQuery.isEmpty else {
            return
        }
        messageSearchQuery = ""
        tableView?.reloadData()
    }
}

extension ChatGroupController: UISearchResultsUpdating {
    func updateSearchResults(for searchController: UISearchController) {
        // KHANDAQ (02.12.2026, inbox #104): a search is the person at work in the group.
        absenceMark.touched()
        // KHANDAQ (29.11.2026): an unchanged query reloads nothing, as in the chat with one person. A search the tap on
        // a quote closed reports its emptied bar once the log stands at the quoted message.
        let query = searchController.searchBar.text ?? ""
        guard query != messageSearchQuery else {
            return
        }
        messageSearchQuery = query
        tableView.reloadData()
        searchStepper.queryChanged()
    }
}

/// KHANDAQ (inbox #53, 29.11.2026): what the steps of a search move through: the feed of the matches.
extension ChatGroupController: ChatSearchStepperHost {
    var searchMessages: Results<OCTMessageAbstract> {
        return messages
    }

    var searchLoadedCount: Int {
        return min(visibleMessages, messages.count)
    }

    var searchQuery: String {
        return messageSearchQuery
    }

    func bringUpSearchMatch(_ message: OCTMessageAbstract, at storageIndex: Int, movesFocus: Bool) {
        guard let tableView = tableView else {
            return
        }
        // Only the match the steps stand at glows: the row that draws it (searchRow).
        tableView.visibleCells.forEach { AirBubbleLight.endGlow(on: $0) }
        let row = searchRow(of: message, at: storageIndex)
        _ = replyController.bringUp(row.message, at: row.storageIndex, of: messages, tableView: tableView, theme: theme,
                                    displayRow: { [weak self] storageIndex in
                                        self?.displayIndex(forStorageIndex: storageIndex)
                                    },
                                    ensureLoaded: { [weak self] storageIndex in
                                        self?.loadHistory(through: storageIndex)
                                    },
                                    closeSearch: nil,
                                    movesFocus: movesFocus)
    }

    /// KHANDAQ (inbox #181): who wrote `message`, as the log names them (configureGroupEntry): you by your own tile and
    /// "You"; an author nobody confirmed by that label and its tile; a member by their name and tone with the photo of
    /// their contact where you exchanged IDs, one with no name by the label of a member.
    func searchAuthor(of message: OCTMessageAbstract) -> ChatSearchAuthor {
        if message.isOutgoing() {
            let own = groupMembers.first(where: { $0.isSelf })?.name ?? NameDisplay.own(submanagerUser?.userName())
            return ChatSearchAuthor(name: String(localized: "air_you"), tile: .me(initials: AirInitials.from(own)),
                                    photo: nil)
        }
        if !submanagerGroups.isGroupMessageAttributable(message, in: chat) {
            return ChatSearchAuthor(name: String(localized: "air_group_author_unconfirmed"), tile: .unconfirmed,
                                    photo: nil)
        }
        guard let name = peerName(for: message) else {
            return ChatSearchAuthor(name: String(localized: "air_group_author_unknown"), tile: .unconfirmed, photo: nil)
        }
        let key = AirGroupTranscript.authorKey(of: message).uppercased()
        let tone = AirTone.index(for: AirGroupTranscript.toneKey(of: message, name: name))
        return ChatSearchAuthor(name: name, tile: .person(initials: AirInitials.from(name), tone: tone),
                                photo: groupMemberPhotos.photo(forMember: key))
    }

    /// KHANDAQ (inbox #181): while the list shows, the feed under it is not drawn and the screen reader reaches the band,
    /// the pinned strip and the card over it, the list and the steps alone; once it goes, what the feed shows counts as
    /// seen again.
    func searchListShown(_ shown: Bool) {
        let list = searchStepper.list
        tableView?.isHidden = shown
        if shown {
            list.place(over: tableView, in: view)
            let reached: [UIView?] = [groupTopStack, list, searchStepper.bar]
            view.accessibilityElements = reached.compactMap { $0 }
        }
        else {
            list.removeFromSuperview()
            view.accessibilityElements = nil
            badgeJumps?.scheduleSeenCheck()
        }
        UIAccessibilityPostNotification(UIAccessibilityLayoutChangedNotification, nil)
    }

    /// KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 3): the row that draws `message`, found by a search: its own;
    /// a caption merged into its file, its file's; an item or the caption of an album, the album's; the line of a
    /// forwarded file, the file's.
    func searchRow(of message: OCTMessageAbstract, at storageIndex: Int)
        -> (message: OCTMessageAbstract, storageIndex: Int) {
        guard !message.isInvalidated else {
            return (message, storageIndex)
        }
        if let album = albumLog.album(containing: message) {
            let index = messages.indexOfObject(album.anchor)
            return index >= 0 ? (album.anchor, index) : (message, storageIndex)
        }
        if let file = lineLog.file(ofLine: message) {
            let index = messages.indexOfObject(file)
            return index >= 0 ? (file, index) : (message, storageIndex)
        }
        if isMergedCaptionRow(storageIndex: storageIndex), storageIndex + 1 < messages.count {
            return (messages[storageIndex + 1], storageIndex + 1)
        }
        return (message, storageIndex)
    }
}

extension ChatGroupController: ChatMovableDateCellDelegate {
    func chatMovableDateCellCopyPressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let entry = drawnEntry(of: cell) else {
            return
        }

        // KHANDAQ (#38): copy the visible body, not the raw reply/mention wire markup. quoteText()
        // only stripped mentions, so a reply's [KQ|…][KQ/end] header leaked into the clipboard.
        // KHANDAQ (wave 1, 30.11.2026): a photo gives its caption or itself, as in a chat with a person, not its name.
        copiedContent(of: entry.message, storageIndex: entry.storageIndex).copyToPasteboard(menuPasteboard)
    }

    /// What Copy takes from the message at `storageIndex`: its words, the caption of its file, or its photo.
    func copiedContent(of message: OCTMessageAbstract, storageIndex: Int) -> ChatMessageCopy {
        guard !message.isInvalidated else {
            return .nothing
        }
        let fileUTI = message.messageFile.flatMap { ChatFileMediaLoader.inferredUTI(for: $0) }
        return ChatMessageCopy.of(message, caption: captionMessage(forFileAtStorageIndex: storageIndex), fileUTI: fileUTI)
    }

    /// KHANDAQ (14.12.2026, inbox #146, docs/MESSAGE-MENU.md 2.2): the caption the feed draws under the photo or the
    /// video of `entry`, which a Delete of it takes too; nil for any other entry, an album (its rows hold its caption)
    /// and while a search shows the entries one by one. KHANDAQ (15.12.2026, inbox #171): the line of a forwarded file,
    /// which its row draws, whatever the file is.
    func captionDeleted(with entry: (message: OCTMessageAbstract, storageIndex: Int)) -> OCTMessageAbstract? {
        guard !entry.message.isInvalidated, entry.message.messageFile != nil,
              albumLog.album(containing: entry.message) == nil,
              entry.storageIndex >= 0, entry.storageIndex < messages.count,
              messages[entry.storageIndex].uniqueIdentifier == entry.message.uniqueIdentifier,
              let caption = lineLog.line(of: entry.message) ?? captionMessage(forFileAtStorageIndex: entry.storageIndex),
              !caption.isInvalidated else {
            return nil
        }
        return caption
    }

    /// KHANDAQ (wave 1, 30.11.2026): Delete in the menu of a message asks first, as in a chat with a person: your own
    /// text goes for everyone (#193) or only from this phone; a file of yours and someone else's message only from this
    /// phone, kept deleted when the group's history brings it again (tester 21.11, 8256/8261). KHANDAQ (inbox #146): a
    /// photo or a video takes its `caption` with it, the way the picture goes.
    func confirmDelete(of message: OCTMessageAbstract, caption: OCTMessageAbstract? = nil, sourceView: UIView) {
        guard !message.isInvalidated else {
            return
        }
        let withCaption = { () -> [OCTMessageAbstract] in
            return ([message] + [caption].compactMap { $0 }).filter { !$0.isInvalidated }
        }
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 6): a manager's Delete on a member's message moderates it.
        if presentModerationSheet(rows: withCaption(), chosen: 1) {
            return
        }
        let alert = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)
        // From below with its Cancel on a phone, at the message on an iPad (AirConfirm.place, TF 143033).
        AirConfirm.place(alert, at: sourceView, rect: sourceView.bounds)
        if retractsForEveryoneHere(message) {
            alert.addAction(UIAlertAction(title: String(localized: "delete_for_everyone"), style: .destructive) { [weak self] _ in
                guard let self = self, !message.isInvalidated else { return }
                self.submanagerGroups.deleteGroupMessage(forBoth: message, in: self.chat)
            })
            alert.addAction(UIAlertAction(title: String(localized: "delete_for_me"), style: .destructive) { [weak self] _ in
                guard let self = self, !message.isInvalidated else { return }
                self.submanagerGroups.removeGroupMessages([message], in: self.chat)
            })
        }
        else if ChatGroupController.retractsForEveryone(message) {
            // KHANDAQ (GRP-19): ours, in a group we left: Delete for me alone.
            alert.addAction(UIAlertAction(title: String(localized: "delete_for_me"), style: .destructive) { [weak self] _ in
                guard let self = self, !message.isInvalidated else { return }
                self.submanagerGroups.removeGroupMessages([message], in: self.chat)
            })
        }
        else {
            alert.addAction(UIAlertAction(title: String(localized: "delete_single_message"), style: .destructive) { [weak self] _ in
                guard let self = self, !message.isInvalidated else { return }
                self.submanagerGroups.removeGroupMessages(withCaption(), in: self.chat)
            })
        }
        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        present(alert, animated: true, completion: nil)
    }

    /// KHANDAQ (#193): only a text of your own retracts for everyone; the rest delete from this phone.
    /// KHANDAQ (14.12.2026): never a private message of the group: it has no delete for everyone, and the retraction
    /// goes to the whole group (since our private text has an id of its own, docs/AUTO-DELETE.md 6.2, it would carry it).
    static func retractsForEveryone(_ message: OCTMessageAbstract) -> Bool {
        return message.messageText != nil && message.groupSenderPeerId == 0 && !message.groupPrivateMessage
    }

    /// Whether Delete takes `message` for everyone here. KHANDAQ (GRP-19): never in a group we left, where the
    /// retraction goes nowhere: ours goes from this phone alone, as on Android and the desktop.
    func retractsForEveryoneHere(_ message: OCTMessageAbstract) -> Bool {
        return groupTakesOurMessages && ChatGroupController.retractsForEveryone(message)
    }

    func chatMovableDateCellDeletePressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let entry = drawnEntry(of: cell) else {
            return
        }
        let message = entry.message
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 6): a manager's Delete on a member's message moderates it.
        if presentModerationSheet(rows: [message] + [captionDeleted(with: entry)].compactMap { $0 }, chosen: 1) {
            return
        }

        // KHANDAQ (#193): own group TEXT retracts for everyone; the rest delete locally. KHANDAQ (GRP-19): all of it in a
        // group we left.
        if retractsForEveryoneHere(message) {
            submanagerGroups.deleteGroupMessage(forBoth: message, in: chat)
        } else {
            // KHANDAQ (tester 21.11, 8256/8261): kept deleted when the history sync brings it again. KHANDAQ (inbox
            // #146): a photo or a video with the caption under it.
            submanagerGroups.removeGroupMessages([message] + [captionDeleted(with: entry)].compactMap { $0 }, in: chat)
        }
    }

    func chatMovableDateCellMorePressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): nothing for a message gone meanwhile.
        guard drawnEntry(of: cell) != nil else {
            return
        }
        toggleTableViewEditing(true, animated: true)

        // "Select" starts with the message it was picked on already checked.
        pickMessage(drawnBy: cell, in: tableView)
    }

    func chatMovableDateCellReplyPressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let message = drawnEntry(of: cell)?.message else {
            return
        }
        // KHANDAQ (media albums, DESIGN-media-albums.md 5.1): a reply to an album names its item 0.
        if cell is ChatAlbumCell, let album = albumLog.album(anchoredAt: message) {
            startReply(to: album.replyTarget, quoting: MediaAlbumActions.quote(of: album))
            return
        }
        startReply(to: message)
    }

    func chatMovableDateCellForwardPressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let message = drawnEntry(of: cell)?.message else {
            return
        }
        // KHANDAQ (inbox #153): a photo or a video goes with the caption under it.
        MessageForwarder.presentForwardPicker(for: message, caption: pictureCaption(of: message),
                                              line: lineLog.line(of: message), from: self, sourceView: cell)
    }

    // KHANDAQ (#192): quick reaction bar for group messages (broadcasts KQ NGC packet 0x43).
    // Reached from the React item of the cell's system menu (reactAction); the long-press context menu calls
    // presentGroupReactionPicker directly, and a tap on a chip toggles (chatMovableDateCellReactionTapped).
    func chatMovableDateCellReactPressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let shown = drawnEntry(of: cell)?.message else {
            return
        }
        // KHANDAQ (media albums, DESIGN-media-albums.md 5.4): an album's reaction anchors on its item 0.
        let message = (cell is ChatAlbumCell ? albumLog.album(anchoredAt: shown)?.replyTarget : nil) ?? shown
        // KHANDAQ (MSG-07): no bar where ours cannot go.
        guard offersQuickReactions(on: message) else {
            return
        }
        presentGroupReactionPicker(for: message, sourceView: cell)
    }

    /// KHANDAQ (21.12.2026; design/DESIGN.md, "Reactions inside the bubble"): a tap on a chip toggles ours with its
    /// emoji, as a pick in the bar does: ours with that emoji, or none where the chip holds ours; nothing where ours
    /// cannot go (MSG-07: an observer, a group we left, a private message). An album's reaction anchors on its item 0.
    func chatMovableDateCellReactionTapped(_ cell: ChatMovableDateCell, emoji: String) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let shown = drawnEntry(of: cell)?.message else {
            return
        }
        let message = (cell is ChatAlbumCell ? albumLog.album(anchoredAt: shown)?.replyTarget : nil) ?? shown
        guard !message.isInvalidated, offersQuickReactions(on: message) else {
            return
        }
        submanagerGroups.toggleReaction(onGroupMessage: message, emoji: emoji, in: chat)
    }

    /// KHANDAQ (inbox #185; design/DESIGN.md, "The history of an edit"): what the text of the row, or the caption under
    /// its picture, an album's too, said before.
    func chatMovableDateCellEditedTapped(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let shown = drawnEntry(of: cell)?.message,
              let edited = cell is ChatBaseTextCell ? shown : captionShown(under: shown),
              let sheet = AirEditHistoryController(message: edited) else {
            return
        }
        presentOverLog(sheet)
    }

    // KHANDAQ (#208): edit an own group text message via an inline editor, then broadcast (NGC 0x41).
    func chatMovableDateCellEditPressed(_ cell: ChatMovableDateCell) {
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let message = drawnEntry(of: cell)?.message else {
            return
        }
        presentGroupMessageEditor(for: message)
    }

    /// The editor of an own group text. KHANDAQ (ideas 1): the long-press menu opens it with the message it was
    /// opened on, as its other actions take theirs. KHANDAQ (28.11.2026): in the field, with the "Editing" bar over it
    /// (ChatMessageEditor); it was a one-line alert. The rules are asked again here: the 48 hours may have run out
    /// since the menu was drawn, and a message gone meanwhile is left alone (audit #11).
    /// KHANDAQ (task 24): `isCaption`, the message is the caption of a photo, a video, a file or an album, edited from the
    /// menu of its picture; saved empty, it goes.
    func presentGroupMessageEditor(for message: OCTMessageAbstract, isCaption: Bool = false) {
        // KHANDAQ (GRP-19): no edit goes to a group we left. KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): nor
        // one in a topic closed to us, whatever opens it.
        guard groupTakesOurMessages, ChatMessageEditRules.canEditGroupMessage(message), !closedToUs(rowOf: message),
              let text = message.messageText?.text else {
            AirToast.show(String(localized: "air_tray_edit_unavailable"), in: view, above: replyController.previewView)
            return
        }
        mentionPicker.hide()
        closeSearchForTheField()
        messageEditor.begin(message, parts: GroupMentionHelper.editableParts(text), isSaved: false, isCaption: isCaption)
    }

    /// KHANDAQ (task 24): the caption Edit in the menu of `message` changes: the one under the picture of a photo, a video
    /// or a file of ours, or the one of its album, when the rules of editing a text let it (ChatMessageEditRules).
    func editableCaption(under message: OCTMessageAbstract, cell: ChatMovableDateCell) -> OCTMessageAbstract? {
        // KHANDAQ (15.12.2026, inbox #171): never the line of a forwarded file or album, which no edit changes.
        guard groupTakesOurMessages, !(cell is ChatBaseTextCell),
              let caption = captionShown(under: message), lineLog.file(ofLine: caption) == nil,
              albumLog.album(containing: message)?.isForwarded != true,
              ChatMessageEditRules.canEditGroupMessage(caption) else {
            return nil
        }
        return caption
    }

    // MARK: The double-tap reaction

    /// The row of `cell` is drawn again with `shown`: its action of a screen reader, and the chip of a double tap coming
    /// in, for the message a reaction on the row goes to, which the row keeps; nothing of the log is looked up for it.
    func quickReactionRowDrawn(_ cell: UITableViewCell, drawn shown: OCTMessageAbstract) {
        guard let cell = cell as? ChatMovableDateCell else {
            return
        }
        let target = quickReactionTarget(drawn: shown, in: cell)
        quickReactionTaps?.offerAction(on: cell, target: target)
        QuickReactionFeedback.arrive(in: cell, messageId: target.isInvalidated ? nil : target.uniqueIdentifier)
    }

    /// The message a reaction on the row of `cell`, drawn with `shown`, goes to: an album's on its item 0
    /// (DESIGN-media-albums.md 5.4).
    func quickReactionTarget(drawn shown: OCTMessageAbstract, in cell: ChatMovableDateCell) -> OCTMessageAbstract {
        return (cell is ChatAlbumCell ? albumLog.album(anchoredAt: shown)?.replyTarget : nil) ?? shown
    }

    // KHANDAQ (#192): Telegram-style horizontal reaction bar above the group message (chip-tap path).
    func presentGroupReactionPicker(for message: OCTMessageAbstract, sourceView: UIView) {
        let rect = sourceView.convert(sourceView.bounds, to: view)
        reactionPopup.present(in: view, aboveRect: rect,
                              currentEmoji: ChatReactionsFormat.ownEmoji(from: message.reactionsJSON),
                              dark: ThemeAppearance.isDarkMode) { [weak self] emoji in
            // KHANDAQ (TF 143033): a message retracted while the bar was open is left alone (audit #11).
            // KHANDAQ (MSG-07): and so is a pick made once we became an observer or left while the bar was open.
            guard let self = self, !message.isInvalidated, self.mayReactInGroup else { return }
            self.submanagerGroups.toggleReaction(onGroupMessage: message, emoji: emoji, in: self.chat)
        }
    }

    // KHANDAQ (#G5 reaction-row): custom Telegram long-press popup for GROUPS (parity with 1:1) —
    // reaction bar above + action list below, one dimmed backdrop. Same gating as the old group system
    // menu (text/file only, no system messages); reuses the group per-message handlers, minus «Реакция»
    // (the bar handles it via submanagerGroups.toggleReaction).
    @objc func longPressOnGroupTable(_ gesture: UILongPressGestureRecognizer) {
        guard gesture.state == .began, !tableView.isEditing else {
            return
        }
        let point = gesture.location(in: tableView)
        guard let indexPath = tableView.indexPathForRow(at: point),
              let cell = tableView.cellForRow(at: indexPath) as? ChatMovableDateCell else {
            return
        }
        // KHANDAQ (TF 143033): the message the row was drawn with, found again by its id; nothing once it is gone.
        guard let shownMessage = drawnEntry(of: cell)?.message else {
            return
        }
        // KHANDAQ (inbox #172; design/DESIGN.md, "Who reacted, in a group"): a long press on the chips of the reactions
        // says who reacted, with what; anywhere else on the entry it opens the menu, as before.
        if let chips = AirReactionChipsView.pressed(in: cell, at: cell.convert(point, from: tableView)) {
            if #available(iOS 10.0, *) {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
            }
            presentWhoReacted(chips, times: reactionTimes(of: cell))
            return
        }
        // KHANDAQ (media albums, DESIGN-media-albums.md 5.4): the menu of an album reacts on its item 0.
        let message = (cell is ChatAlbumCell ? albumLog.album(anchoredAt: shownMessage)?.replyTarget : nil) ?? shownMessage
        guard !ForumTopicScreens.isServiceLine(message) else {
            return
        }
        guard message.messageText != nil || message.messageFile != nil else {
            return
        }
        if let editable = cell as? ChatEditable, !editable.shouldShowMenu() {
            return
        }
        // KHANDAQ (01.12.2026): the link under the finger, for Copy Link, before the keyboard moves the log.
        // KHANDAQ (MSG-17): of a text, and of the caption of a photo, a video, a file or an album
        // (ChatGenericFileCell).
        let pressedLink = (cell as? ChatPressedLinkFinding)?.link(at: gesture.location(in: cell))
        if #available(iOS 10.0, *) {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        }
        // KHANDAQ (beta 8251): with the keyboard up the popup stood partly or wholly under it; the keyboard
        // goes down first and the popup opens where the log then shows the message (ChatPrivateController).
        guard isKeyboardShown, !message.isInvalidated, let shownId = drawnMessageId(of: cell) else {
            presentGroupContextPopup(for: cell, message: message, indexPath: indexPath, pressedLink: pressedLink)
            return
        }
        putKeyboardAway { [weak self] in
            // KHANDAQ (TF 143033): the row that shows the message now, which is still here.
            guard let self = self, self.view.window != nil, !self.tableView.isEditing,
                  let cell = self.shownCell(drawing: shownId, preferring: cell, in: self.tableView),
                  let indexPath = self.tableView.indexPath(for: cell),
                  let shown = self.drawnEntry(of: cell)?.message else {
                return
            }
            let target = (cell is ChatAlbumCell ? self.albumLog.album(anchoredAt: shown)?.replyTarget : nil) ?? shown
            self.presentGroupContextPopup(for: cell, message: target, indexPath: indexPath, pressedLink: pressedLink)
        }
    }

    fileprivate func presentGroupContextPopup(for cell: ChatMovableDateCell, message: OCTMessageAbstract, indexPath: IndexPath,
                                              pressedLink: String?) {
        let actions = groupContextActions(for: cell, message: message, indexPath: indexPath, pressedLink: pressedLink)

        let editable = cell as? ChatEditable
        let bubbleRectInCell = editable?.menuTargetRect() ?? cell.bounds
        let rect = cell.convert(bubbleRectInCell, to: view)
        // KHANDAQ (#G5): lifted-bubble snapshot (Telegram-style), nil-safe.
        // KHANDAQ (inbox #56, 29.11.2026): the beginning of the message, and the menu over the bottom of the log
        // (ChatPrivateController.presentContextPopup).
        let snapshot = ChatReactionPopup.messageSnapshot(of: cell, rect: bubbleRectInCell, maxHeight: view.bounds.height)
        let logBottom = view.convert(tableView.bounds, from: tableView).maxY
        editable?.willShowMenu()
        reactionPopup.presentMenu(in: view, aroundRect: rect,
                                  currentEmoji: ChatReactionsFormat.ownEmoji(from: message.reactionsJSON),
                                  dark: ThemeAppearance.isDarkMode, actions: actions,
                                  bubbleSnapshot: snapshot,
                                  keepingAbove: logBottom,
                                  showsReactions: offersQuickReactions(on: message),
                                  reactionsLine: menuReactionsLine(for: cell, message: message),
                                  deletesIn: AutoDeleteWords.menuLine(of: message),
                                  onPick: { [weak self] emoji in
                                      // KHANDAQ (MSG-07): a pick made once we became an observer or left while the menu was
                                      // open goes nowhere, so it changes nothing here either.
                                      guard let self = self, self.mayReactInGroup else { return }
                                      self.submanagerGroups.toggleReaction(onGroupMessage: message, emoji: emoji, in: self.chat)
                                  },
                                  onDismiss: { editable?.willHideMenu() })
    }

    /// The actions of the long-press menu of a message, under its reaction bar, in the order of ChatMessageMenu
    /// (wave 1, 30.11.2026: the menu of a chat with a person, with Report on someone else's message before Select).
    /// `pressedLink` is the link the long press was on.
    func groupContextActions(for cell: ChatMovableDateCell, message: OCTMessageAbstract, indexPath: IndexPath,
                             pressedLink: String? = nil) -> [ChatContextMenuAction] {
        // KHANDAQ (TF 143033): the row as it was drawn, found again by the id of its message; no menu once it is gone.
        guard let shown = drawnEntry(of: cell) else {
            return []
        }
        let shownId = shown.message.uniqueIdentifier
        let copied = copiedContent(of: message, storageIndex: shown.storageIndex)
        var facts = ChatMessageMenuFacts()
        facts.canReply = canReply(to: message)
        // KHANDAQ (ideas 1): Edit, on the terms of a chat with one person: the cell offers it for a text of
        // your own that went out with the group's message ID, not for a reply or a location (#208).
        // KHANDAQ (GRP-19): not in a group we left, where no edit goes.
        facts.canEdit = groupTakesOurMessages && cell.isMenuActionSupportedByCell(#selector(ChatMovableDateCell.editMessageAction))
        // KHANDAQ (task 24): the menu of a photo, a video, a file or an album edits its caption.
        let caption = editableCaption(under: message, cell: cell)
        facts.canEdit = facts.canEdit || caption != nil
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): no Edit of ours in a topic closed to us; a manager
        // still gets it.
        facts.canEdit = facts.canEdit && !closedToUs(rowOf: message)
        let messageId: String? = message.uniqueIdentifier
        // KHANDAQ (GRP-16 stage 3, rule 47): under the key of the place it is pinned in.
        facts.isPinned = ChatPinStore.isPinned(messageId: messageId, inChat: messageId.map { pinsKey(of: $0) } ?? pinsKey)
        facts.copied = copied
        facts.link = copied.link(pressed: pressedLink)
        facts.canTranslate = ChatMessageTranslation.isAvailable
        // KHANDAQ (0.2.57, SPEC-community item 6): a file of Khandaq Community that waits for Accept is not
        // the person's to pass on.
        facts.canForward = KhandaqCommunity.fileHold(of: message, in: chat) == .none
        // KHANDAQ (X-1, docs/MESSAGE-MENU.md section 2.1): Forward only for a file that is here.
        facts.isFile = message.messageFile != nil
        facts.isHere = ChatMessageMenu.isHere(message)
        // KHANDAQ (17.12.2026, docs/MESSAGE-MENU.md version 3): a photo or a video that is here goes to the phone.
        facts.isPicture = ChatMessageMenu.isPicture(message)
        // KHANDAQ (0.2.57, SPEC-community item 5): a message or a file someone else sent can be reported.
        facts.canReport = !message.isOutgoing()
        // KHANDAQ (media albums, DESIGN-media-albums.md 1.4): the menu of an album acts on all of it.
        let albumCell = cell as? ChatAlbumCell
        let album = albumCell != nil ? albumLog.album(containing: message) : nil
        let tiles = albumCell?.gridView.tiles.filter { !$0.isHidden }.map { $0.model } ?? []
        if let album = album {
            MediaAlbumActions.fill(&facts, with: album, tiles: tiles, pressedLink: pressedLink)
        }
        let link = facts.link
        return ChatMessageMenu.actions(for: ChatMessageMenu.items(for: facts)) { [weak self] item in
            guard let self = self else {
                return
            }
            switch item {
                case .reply:
                    self.startReply(to: message, quoting: album.map(MediaAlbumActions.quote(of:)))
                case .edit:
                    if let caption = caption {
                        self.presentGroupMessageEditor(for: caption, isCaption: true)
                        return
                    }
                    self.presentGroupMessageEditor(for: message)
                case .pin:
                    guard !message.isInvalidated else { return }
                    self.pinMessage(id: messageId)
                case .unpin:
                    // KHANDAQ (0.2.65, tester feedback): the pinned message offers to unpin it. KHANDAQ (inbox #110): only
                    // its own pin goes; the cross on the strip unpins the message the strip shows.
                    self.unpinMessage(id: messageId)
                case .copyText, .copyPhoto:
                    copied.copyToPasteboard()
                case .copyLink:
                    if let link = link {
                        self.menuPasteboard.string = link
                    }
                case .translate:
                    // KHANDAQ (X-1, docs/MESSAGE-MENU.md section 2.1, item 7): an album translates its caption.
                    if let album = album {
                        if let caption = album.captionText {
                            ChatMessageTranslation.present(EmojiRules.typed(caption), from: self)
                        }
                        return
                    }
                    if case .text(let words) = copied {
                        ChatMessageTranslation.present(words, from: self)
                    }
                case .forward:
                    guard !message.isInvalidated else { return }
                    let source: UIView = self.tableView.cellForRow(at: indexPath) ?? self.tableView
                    if let album = album {
                        MessageForwarder.presentForwardPicker(forAlbum: album, from: self, sourceView: source)
                        return
                    }
                    MessageForwarder.presentForwardPicker(for: message, caption: self.pictureCaption(of: message),
                                                          line: self.lineLog.line(of: message),
                                                          from: self, sourceView: source)
                case .saveToSaved:
                    // KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2, section 2.2): what Forward takes, kept
                    // at once.
                    guard !message.isInvalidated else { return }
                    if let album = album {
                        MessageForwarder.saveToSaved([.album(album)], from: self)
                        return
                    }
                    let picked = MessageForwarder.picked(message, caption: self.pictureCaption(of: message),
                                                         line: self.lineLog.line(of: message))
                    MessageForwarder.saveToSaved([picked], from: self)
                case .saveToPhone:
                    // KHANDAQ (17.12.2026, docs/MESSAGE-MENU.md version 3, section 2.2): a photo or a video alone.
                    guard !message.isInvalidated, album == nil, let path = message.messageFile?.filePath() else {
                        return
                    }
                    let source: UIView = self.tableView.cellForRow(at: indexPath) ?? self.tableView
                    MediaAlbumActions.presentSaveToPhone(path: path, from: self, sourceView: source)
                case .delete:
                    let source: UIView = self.tableView.cellForRow(at: indexPath) ?? self.tableView
                    if let album = album {
                        self.confirmAlbumDelete(album, sourceView: source)
                        return
                    }
                    // KHANDAQ (inbox #146): the caption under the photo or the video goes with it, read where the row
                    // shows it now.
                    let entry = self.shownCell(drawing: shownId, preferring: cell, in: self.tableView)
                        .flatMap { self.drawnEntry(of: $0) } ?? shown
                    self.confirmDelete(of: message, caption: self.captionDeleted(with: entry), sourceView: source)
                case .report:
                    self.report(message)
                case .select:
                    // KHANDAQ (TF 143033): the message the menu was opened on, whichever row shows it now.
                    if let cell = self.shownCell(drawing: shownId, preferring: cell, in: self.tableView) {
                        self.chatMovableDateCellMorePressed(cell)
                    }
                case .copyCaption:
                    self.menuPasteboard.string = album?.captionText.map(EmojiRules.typed)
                case .saveAll:
                    let source: UIView = self.tableView.cellForRow(at: indexPath) ?? self.tableView
                    MediaAlbumActions.presentSaveAll(tiles: tiles, from: self, sourceView: source)
                case .downloadAll:
                    MediaAlbumActions.downloadAll(tiles: tiles)
                case .showAll:
                    MediaAlbumActions.showAll(tiles: tiles)
                case .sendAgain:
                    MediaAlbumActions.sendAgainAll(tiles: tiles)
                case .cancelSending:
                    MediaAlbumActions.cancelSendingAll(tiles: tiles)
            }
        }
    }

    // MARK: Report

    /// The mail about a message someone else wrote here (GroupReport.present).
    func report(_ message: OCTMessageAbstract) {
        guard !message.isInvalidated else {
            return
        }
        GroupReport(chat: chat, message: message, groups: submanagerGroups).present(from: self)
    }

    // MARK: Who reacted

    /// KHANDAQ (inbox #172): a screen reader offers Who reacted on an entry that shows reactions, as a long press on its
    /// chips opens the list; nothing on an entry without. It goes by the chips the row was given, not by what the row
    /// shows: the table has not shown the row yet here (on the simulator a row with reactions showed none here, and
    /// offered nothing).
    func offerWhoReacted(on row: UITableViewCell) {
        guard let cell = row as? ChatMovableDateCell else {
            return
        }
        guard let chipsView = cell.bubble?.reactionsView, !chipsView.chips.isEmpty else {
            cell.whoReactedAction = nil
            return
        }
        let name = String(localized: "air_reaction_who_reacted")
        cell.whoReactedAction = UIAccessibilityCustomAction(name: name) { [weak self, weak chipsView, weak cell] _ in
            guard let self = self, let chips = chipsView?.chips, !chips.isEmpty else {
                return false
            }
            self.presentWhoReacted(chips, times: cell.map { self.reactionTimes(of: $0) } ?? AirReactionTimes([]))
            return true
        }
    }

    /// KHANDAQ (inbox #172; design/DESIGN.md, "Who reacted, in a group"): `chips` with the faces of those who chose each,
    /// on a chip that at most ChatReactionsFormat.facesAtMost chose; one more chose shows its count, as before.
    func facedChips(_ chips: [AirReactionChip]) -> [AirReactionChip] {
        return chips.map { chip in
            guard (1...ChatReactionsFormat.facesAtMost).contains(chip.actors.count) else {
                return chip
            }
            var faced = chip
            var seen = Set<String>()
            let faces = chip.actors.map { reactionFace(for: $0) }.filter { seen.insert($0.actor).inserted }
            // You first, then the others in the order they chose it.
            faced.faces = faces.filter { $0.isYou } + faces.filter { !$0.isYou }
            return faced
        }
    }

    /// Whether `actor` of a reaction here is you: our own marker, or your key in the group.
    func isYouInReactions(_ actor: String) -> Bool {
        if actor == ChatReactionsFormat.ownActor {
            return true
        }
        guard let selfKey = AirGroupMembers.selfKey(in: groupMembers), !actor.isEmpty else {
            return false
        }
        return actor.caseInsensitiveCompare(selfKey) == .orderedSame
    }

    /// The face of `actor` of a reaction here, as the dossier's members list draws them: you by your own tile, with your
    /// photo where you set one (task 60); a member by their name, with the photo of their contact where you exchanged
    /// IDs, else their initials in their tone; one the group lists no more by the label of their key.
    func reactionFace(for actor: String) -> AirReactionFace {
        if isYouInReactions(actor) {
            let name = groupMembers.first(where: { $0.isSelf })?.name ?? NameDisplay.own(submanagerUser?.userName())
            return AirReactionFace(actor: ChatReactionsFormat.ownActor, name: name, isYou: true,
                                   style: .me(initials: AirInitials.from(name)),
                                   photo: groupMemberPhotos.ownPhoto(submanagerUser?.userAvatar()))
        }
        let key = actor.uppercased()
        let member = groupMembers.first { !$0.publicKey.isEmpty && $0.publicKey.caseInsensitiveCompare(key) == .orderedSame }
        let name = member?.name ?? NameDisplay.member(raw: nil, publicKey: key)
        return AirReactionFace(actor: key, name: name, isYou: false,
                               style: .person(initials: AirInitials.from(name), tone: AirTone.index(for: member?.toneKey ?? key)),
                               photo: groupMemberPhotos.photo(forMember: key))
    }

    /// The list of who reacted to the entry whose chips are `chips`, with what (AirWhoReactedController): you on top,
    /// then the others. With the keyboard up it goes down first. KHANDAQ (MSG-46): each with when it was given, as
    /// `times` keep it (reactionTimes), where a time was kept.
    func presentWhoReacted(_ chips: [AirReactionChip], times: AirReactionTimes) {
        let now = Date()
        let nowSec = Int64(now.timeIntervalSince1970)
        let rows = ChatReactionsFormat.whoReacted(chips, times: times, nowSec: nowSec, isYou: isYouInReactions).map {
            AirWhoReactedController.Row(face: reactionFace(for: $0.actor), emoji: $0.emoji,
                                        given: AirWhoReactedController.Row.given(at: $0.at, now: now))
        }
        guard !rows.isEmpty else {
            return
        }
        presentOverLog(AirWhoReactedController(rows: rows))
    }

    /// KHANDAQ (MSG-46): when the reactions the chips of `cell` show were given: an album's of all its rows and its
    /// caption, as its chips merge them; a message's own. None for a row no longer drawn.
    func reactionTimes(of cell: UITableViewCell) -> AirReactionTimes {
        guard let shown = drawnEntry(of: cell)?.message else {
            return AirReactionTimes([])
        }
        if cell is ChatAlbumCell, let album = albumLog.album(anchoredAt: shown) {
            return AirReactionTimes((album.itemsHere + (album.caption.map { [$0] } ?? [])).map { $0.reactionsJSON })
        }
        return AirReactionTimes([shown.reactionsJSON])
    }

    /// KHANDAQ (MSG-46, docs/MESSAGE-MENU.md 3.6): the line of reactions the menu of `message` ends with, of the
    /// reactions the chips of `cell` show, as a long press on them finds them (an album's merged, those of a member
    /// hidden here and an emoji the rules hide left out, as on the chips); a tap on it opens Who reacted with those.
    /// None for a private message of the group, which takes no reactions, and none without reactions.
    func menuReactionsLine(for cell: ChatMovableDateCell, message: OCTMessageAbstract) -> ChatMenuReactionsLine? {
        // The chips the row shows, as a long press finds them: an album's merged; none while they are hidden.
        let chips = AirReactionChipsView.shown(in: cell).first?.chips ?? []
        guard let line = AirReactionLine.menuLine(chips, inGroup: true, privateMessage: message.groupPrivateMessage,
                                                  isYou: isYouInReactions) else {
            return nil
        }
        let faces = line.faces.map { reactionFace(for: $0) }
        let names = faces.map { $0.isYou ? String(localized: "air_you") : NameDisplay.spokenName($0.name) }
        let times = reactionTimes(of: cell)
        return ChatMenuReactionsLine(line: line, faces: faces, spoken: line.spoken(names: names)) { [weak self] in
            self?.presentWhoReacted(chips, times: times)
        }
    }
}

/// KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md): the double tap on the messages of a group, through the function the
/// bar of the menu calls, where our reactions can go (offersQuickReactions).
extension ChatGroupController: QuickReactionScreen {
    var quickReactionLog: UITableView? {
        return tableView
    }

    func quickReactionMessage(of cell: ChatMovableDateCell) -> OCTMessageAbstract? {
        guard let shown = drawnEntry(of: cell)?.message else {
            return nil
        }
        return quickReactionTarget(drawn: shown, in: cell)
    }

    func quickReactionTakes(_ message: OCTMessageAbstract) -> Bool {
        return offersQuickReactions(on: message, mayReact: quickReactionRight)
    }

    func quickReactionToggle(_ message: OCTMessageAbstract, emoji: String) {
        submanagerGroups.toggleReaction(onGroupMessage: message, emoji: emoji, in: chat)
    }
}
