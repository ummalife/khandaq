// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (media albums, DESIGN-media-albums.md 1.2, 4.2 and 5): the albums of a group's feed, each drawn as one entry at
/// its earliest item; the rows of its other items and of its caption have none of their own.
extension ChatGroupController {
    /// A file entry filled once for the cells of a grid (prepareGroupFileCell). KHANDAQ (task 18, I9): made anew when
    /// another space opens (forgetAlbumScratchCell).
    private static var albumScratchCell = ChatIncomingFileCell()

    /// KHANDAQ (task 18, I9): another space opens: the entry last filled for a grid, with the names and the handles of
    /// a file of the closed one, goes. Main thread.
    static func forgetAlbumScratchCell() {
        albumScratchCell = ChatIncomingFileCell()
    }

    /// Reads the albums of the feed again, noting in the same reading which of their rows moved; the feed is loaded
    /// again after it. A row of an album moved when it came since the feed was last read, or while its file moves; the
    /// feed's first reading moves nothing.
    func refreshAlbumLog() {
        albumReadings += 1
        albumGate.read(newest: messages.object(at: 0)?.uniqueIdentifier)
        let known = albumRowsSeen
        var seen = Set<String>()
        albumLog = MediaAlbumLog.build(messages: messages, isGroup: true, nowMs: MediaAlbumMotion.shared.now(),
                                       withheld: withholdsAuthor) { message, id in
            seen.insert(id)
            if let known = known, !known.contains(id) || message.messageFile?.fileType == .loading {
                MediaAlbumMotion.shared.touch(id)
            }
        }
        albumRowsSeen = seen
        // KHANDAQ (15.12.2026, inbox #171): and the lines of the forwarded files, read with them.
        lineLog = ForwardLineLog.build(messages: messages, isGroup: true, withheld: withholdsAuthor)
        albumQuietTimer?.invalidate()
        albumQuietTimer = nil
        if let quietAtMs = albumLog.quietAtMs {
            // The empty cells of an album that turned quiet go (section 2.6).
            let delay = max(0.5, TimeInterval(quietAtMs - MediaAlbumMotion.shared.now()) / 1000 + 0.1)
            albumQuietTimer = Timer.scheduledTimer(withTimeInterval: delay, repeats: false) { [weak self] _ in
                self?.refreshAlbumLog()
                self?.tableView?.reloadData()
            }
        }
    }

    /// KHANDAQ (task 48 A): the albums and lines of the feed read again when the changes heard since their last reading
    /// may have changed them (AlbumLogGate): a file that came, or a text within 5 s after the newest file they took, may
    /// be an album's item, caption or line; a text later than that is none of them, and changes neither.
    func refreshAlbumLogIfChanged() {
        let window = TimeInterval(max(MediaAlbum.captionWindowMs, ForwardLine.lineMs)) / 1000
        let newestFile = [albumLog.newestFileDate, lineLog.newestFileDate].compactMap { $0 }.max()
        // KHANDAQ (task 48): the rows that came, as the log the screen holds gave them, no query of it run.
        let changed = albumGate.needsReading(count: logRows.count, row: { logRow($0) }) { row in
            row.messageFile != nil || newestFile.map { row.dateInterval <= $0 + window } ?? false
        }
        if changed {
            refreshAlbumLog()
        }
    }

    func albumCell(for album: MediaAlbumLog.Album, dateText: String, indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: ChatAlbumCell.staticReuseIdentifier, for: indexPath) as! ChatAlbumCell
        // KHANDAQ (inbox #185): a tap on "edited" under the caption and one on a chip of a reaction go through it.
        cell.delegate = self
        cell.replySwipeDelegate = self
        let model = albumModel(album)
        model.dateString = dateText
        model.timeText = dateText
        model.dateSeparator = daySeparatorString(forDisplayIndex: indexPath.row)
        model.placeTitle = feedTitle(forDisplayIndex: indexPath.row)
        // The band on any row of the album marks the album.
        model.unreadSeparator = album.allRows.contains { unreadBand.marks($0.uniqueIdentifier) }
        configureGroupEntry(model, message: album.anchor, row: indexPath.row)
        cell.setupWithTheme(theme, model: model)
        return cell
    }

    private func albumModel(_ album: MediaAlbumLog.Album) -> ChatAlbumCellModel {
        let model = ChatAlbumCellModel()
        let anchor = album.anchor
        model.incoming = !anchor.isOutgoing()
        model.tiles = album.cells.map { $0.map(albumTile(for:)) ?? .empty }
        model.state = ChatAlbumCellModel.entryState(model.tiles.filter { !$0.isEmpty }.map { $0.state })
        model.holds = MediaAlbum.title(count: album.grid.shape.count, videos: album.grid.shape.videos)
        model.count = album.grid.shape.count
        model.caption = album.captionText
        // KHANDAQ (15.12.2026, inbox #171): a forwarded album's caption is its line: its words under it, the line over it.
        if let caption = album.caption, album.isForwarded {
            let shown = shownLine(caption, of: anchor)
            model.caption = shown.words.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : shown.words
            model.forwardedLine = shown.line
        }
        // KHANDAQ (task 24): an edited caption says so.
        model.captionEdited = album.caption?.edited ?? false
        // KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, Not sent): one of ours that did not go with its album says
        // so under its words while the switch of the fields is on.
        model.captionNotSent = submanagerGroups?.groupCaptionFieldsSend == true
            && BeginCaptionRows.didNotGo(album.caption)
        // KHANDAQ (inbox #172): with the faces of up to three who chose a reaction (facedChips).
        let reactions = (album.itemsHere + (album.caption.map { [$0] } ?? [])).map { $0.reactionsJSON }
        model.reactionChips = facedChips(MediaAlbum.mergedChips(reactions, hiding: AirHiddenMembers.keys()))
        // An album sent as a reply carries the reply on item 0 (section 5.1).
        let first = album.replyTarget
        model.replyMeta = MessageReplyHelper.namedHere(
            deletedReplyTargets.marked(MessageReplyHelper.parse(first.messageFile?.replyHeader).reply, of: first, in: messages),
            in: replyHeadsChat(for: first),
            ourReply: first.isOutgoing())
        attachReplyQuoteHandler(to: model, of: first, messages: messages)
        if !model.incoming {
            model.delivered = album.itemsHere.allSatisfy { item in
                item.messageFile.map { $0.isDelivered || $0.groupSyncConfirmations > 0 } ?? false
            }
        }
        model.openHandle = model.tiles.first { $0.state == .done }?.openHandle
        return model
    }

    /// One cell of a grid: the item's file as its own entry would show it, with its bar while it moves.
    private func albumTile(for item: OCTMessageAbstract) -> MediaAlbumTileModel {
        guard !item.isInvalidated, let file = item.messageFile else {
            return .empty
        }
        let incoming = !item.isOutgoing()
        let filled: ChatGenericFileCellModel = incoming ? ChatIncomingFileCellModel() : ChatOutgoingFileCellModel()
        prepareAlbumTile(ChatGroupController.albumScratchCell, andModel: filled, withMessage: item)
        let waits = KhandaqCommunity.fileHold(of: item, in: chat).hidesTransfer
        let here = !waits && (item.isOutgoing() || file.fileType == .ready)
        let path = here ? file.filePath().flatMap { FileManager.default.fileExists(atPath: $0) ? $0 : nil } : nil
        var tile = MediaAlbumTileModel(file: filled,
                                       messageId: item.uniqueIdentifier,
                                       path: path,
                                       isVideo: ChatFileMediaLoader.isVideoFile(uti: ChatFileMediaLoader.inferredUTI(for: file), fileName: file.fileName),
                                       incoming: incoming)
        // KHANDAQ (task 14, DESIGN-media-albums.md 4.3): the shape of its picture, once it is here.
        tile.shape = path.flatMap { MediaAlbumShapes.shape(ofFileAt: $0, isVideo: tile.isVideo) }
        if !waits && file.fileType == .loading {
            let bridge = ChatGroupProgressBridge()
            tile.progressObject = bridge
            tile.progress = file.groupTransferProgress
            bridge.observe(item)
        }
        // KHANDAQ (task 14): only an item of ours that failed goes again from its cell; one called off does not.
        if !incoming && !item.isFailedOutgoingFile {
            tile.retryHandle = nil
        }
        return tile
    }

    /// Delete of an album (section 5.3): ours goes for everyone, the delete of each item and of its caption, or from this
    /// phone; someone else's from this phone.
    func confirmAlbumDelete(_ album: MediaAlbumLog.Album, sourceView: UIView) {
        let rows = album.allRows
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 6): a manager's Delete of a member's album moderates it, each of
        // its items and its caption with it.
        if presentModerationSheet(rows: rows.filter { !$0.isInvalidated }, chosen: 1) {
            return
        }
        let alert = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)
        AirConfirm.place(alert, at: sourceView, rect: sourceView.bounds)
        // KHANDAQ (GRP-19): in a group we left ours goes from this phone alone (Delete for me), as a text of ours does.
        if album.anchor.isOutgoing() && !groupTakesOurMessages {
            alert.addAction(UIAlertAction(title: String(localized: "delete_for_me"), style: .destructive) { [weak self] _ in
                guard let self = self else { return }
                self.submanagerGroups.removeGroupMessages(rows.filter { !$0.isInvalidated }, in: self.chat)
            })
        }
        else if album.anchor.isOutgoing() {
            alert.addAction(UIAlertAction(title: String(localized: "delete_for_everyone"), style: .destructive) { [weak self] _ in
                guard let self = self else { return }
                for row in rows where !row.isInvalidated {
                    self.submanagerGroups.deleteGroupMessage(forBoth: row, in: self.chat)
                }
            })
            alert.addAction(UIAlertAction(title: String(localized: "delete_for_me"), style: .destructive) { [weak self] _ in
                guard let self = self else { return }
                self.submanagerGroups.removeGroupMessages(rows.filter { !$0.isInvalidated }, in: self.chat)
            })
        }
        else {
            alert.addAction(UIAlertAction(title: String(localized: "delete_single_message"), style: .destructive) { [weak self] _ in
                guard let self = self else { return }
                self.submanagerGroups.removeGroupMessages(rows.filter { !$0.isInvalidated }, in: self.chat)
            })
        }
        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        present(alert, animated: true, completion: nil)
    }
}
