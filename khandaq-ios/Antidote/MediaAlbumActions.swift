// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import MobileCoreServices
import UIKit

/// KHANDAQ (media albums, DESIGN-media-albums.md 1.4 and 5): what the menu of an album does, the same in a chat with a
/// person and in a group.
enum MediaAlbumActions {
    /// What the menu knows of `album`, whose grid shows `tiles`.
    static func menuFacts(for album: MediaAlbumLog.Album, tiles: [MediaAlbumTileModel]) -> ChatMessageMenuAlbum {
        // KHANDAQ (X-1, docs/MESSAGE-MENU.md section 1): an album is here when every item of it is: none missing, none
        // still coming or offered, none of Khandaq Community waiting for its tap.
        let isHere = !tiles.isEmpty && !album.items.contains { $0 == nil } && tiles.allSatisfy { tile in
            !tile.isEmpty && tile.path != nil && (tile.state == .done || !tile.incoming) && showHandle(of: tile) == nil
        }
        return ChatMessageMenuAlbum(caption: album.captionText,
                                    canSave: tiles.contains { $0.path != nil },
                                    canDownload: tiles.contains { downloadHandle(of: $0) != nil },
                                    canShowAll: tiles.contains { showHandle(of: $0) != nil },
                                    canSendAgain: tiles.contains { sendAgainHandle(of: $0) != nil },
                                    isHere: isHere,
                                    canCancelSending: tiles.contains { cancelSendingHandle(of: $0) != nil })
    }

    /// The menu's facts of `album`: what it copies, saves and downloads, and the link Copy Link takes from its caption,
    /// the words the menu copies, in place of those of the row the menu was opened on.
    static func fill(_ facts: inout ChatMessageMenuFacts, with album: MediaAlbumLog.Album, tiles: [MediaAlbumTileModel],
                     pressedLink: String?) {
        facts.album = menuFacts(for: album, tiles: tiles)
        facts.link = (album.captionText.map { ChatMessageCopy.text($0) } ?? .nothing).link(pressed: pressedLink)
    }

    /// What the quote of a reply to the album says (section 5.1): its caption, else "Album: 5 photos". KHANDAQ (task 25,
    /// docs/APP-LANGUAGES.md decision 5): the quote travels in the reply's header, so a device in a language other than
    /// those every client reads (AppStrings.wireLanguages) writes it in English.
    static func quote(of album: MediaAlbumLog.Album) -> String {
        return quote(of: album, language: AppLanguage.current)
    }

    /// The quote of `album` written by a device in `language`. KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): an album
    /// whose caption came in the fields of the BEGIN of its last item by its label: the caption went only to the
    /// members the album went to, and the reply goes to the whole group.
    static func quote(of album: MediaAlbumLog.Album, language: String) -> String {
        let caption = BeginCaptionRows.isRow(album.caption) ? nil : album.captionText
        return caption ?? quote(count: album.grid.shape.count, videos: album.grid.shape.videos, language: language)
    }

    /// The quote of an album of `count` items, `videos` of them videos, with no caption, written by a device in
    /// `language`: "Album: 5 photos" in the words every client reads ("labelsOnTheWire" of tools/replies).
    static func quote(count: Int, videos: Int, language: String) -> String {
        return MediaAlbum.title(count: count, videos: videos, language: AppStrings.wireLanguage(language))
    }

    /// Download all: every item of someone else that waits for Accept, or whose download stopped, starts.
    static func downloadAll(tiles: [MediaAlbumTileModel]) {
        for tile in tiles {
            downloadHandle(of: tile)?()
        }
    }

    /// KHANDAQ (02.12.2026, inbox #106): Show all: every item of Khandaq Community that is here already and waits for
    /// the tap shows, as its own Show does. What is shown is read first: each one shown redraws the album.
    static func showAll(tiles: [MediaAlbumTileModel]) {
        let handles = tiles.compactMap { showHandle(of: $0) }
        for show in handles {
            show()
        }
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.4): Send again: every item of ours that failed goes again, each under
    /// its id as a tap on its cell sends it; one a person called off, and one that went or goes, do not. What goes is
    /// read first: each one sent redraws the album.
    static func sendAgainAll(tiles: [MediaAlbumTileModel]) {
        let handles = tiles.compactMap { sendAgainHandle(of: $0) }
        for send in handles {
            send()
        }
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 2.2): Cancel sending: every item of ours that still goes or waits to
    /// go stops, as the Cancel of its own cell stops it. What stops is read first: each one stopped redraws the album.
    static func cancelSendingAll(tiles: [MediaAlbumTileModel]) {
        let handles = tiles.compactMap { cancelSendingHandle(of: $0) }
        for cancel in handles {
            cancel()
        }
    }

    /// Save all: the system's sheet with every item that is here (Save N Images, Save to Files, another app), as the
    /// viewer saves the one it shows.
    static func presentSaveAll(tiles: [MediaAlbumTileModel], from controller: UIViewController, sourceView: UIView) {
        presentSave(paths: tiles.compactMap { $0.path }, from: controller, sourceView: sourceView)
    }

    /// KHANDAQ (17.12.2026, docs/MESSAGE-MENU.md version 3, section 2.2): Save to phone of a photo or a video alone,
    /// asked first as a file's Save is on Android (a copy outside Khandaq is not encrypted), then the sheet of Save all
    /// with the one item.
    static func presentSaveToPhone(path: String, from controller: UIViewController, sourceView: UIView) {
        let question = AirConfirm.sheet(title: String(localized: "air_file_export_title"),
                                        message: String(localized: "air_file_export_message"),
                                        verb: String(localized: "air_file_export_action"),
                                        style: .default,
                                        source: sourceView) { [weak controller, weak sourceView] in
            guard let controller = controller else {
                return
            }
            presentSave(paths: [path], from: controller, sourceView: sourceView ?? controller.view)
        }
        controller.present(question, animated: true, completion: nil)
    }

    /// The system's sheet with each of `paths` that is here (Save N Images, Save to Files, another app).
    private static func presentSave(paths candidates: [String], from controller: UIViewController, sourceView: UIView) {
        let paths = candidates.filter { FileManager.default.fileExists(atPath: $0) }
        // KHANDAQ (task 18, I8; DESIGN-spaces.md F12): the files of the open second space go from copies made now and
        // removed with the sheet. KHANDAQ (MED-29, 27.12.2026): a picture named without a known extension goes under
        // the name of its bytes (sheetFiles), its link removed with the sheet too.
        let links = SheetPictureLinks()
        let urls = sheetFiles(paths, links: links).map { URL(fileURLWithPath: $0) }
        guard !urls.isEmpty else {
            return
        }
        let sheet = UIActivityViewController(activityItems: urls, applicationActivities: nil)
        paths.forEach { SpaceCopyHolder.keep($0, by: sheet) }
        links.keep(by: sheet)
        sheet.popoverPresentationController?.sourceView = sourceView
        sheet.popoverPresentationController?.sourceRect = sourceView.bounds
        controller.present(sheet, animated: true, completion: nil)
    }

    /// KHANDAQ (MED-29, 27.12.2026): the name the sheet of Save to phone is given the file at `path` by in place of
    /// its own, when that name gives no type (none, or one the system made up: ChatGalleryReading.isMadeUpType) and
    /// the header of the file is a picture's (ChatGalleryReading.pictureType): its own name with the extension of
    /// the type of its bytes added, photo.kqx as photo.kqx.png, so that the sheet offers to save it as a picture.
    /// The extension is the system's own for the type, a JPEG's .jpeg, where Android writes .jpg. Nil for any other
    /// file.
    static func savedName(ofFileAt path: String) -> String? {
        let name = (path as NSString).lastPathComponent
        let named = UTTypeCreatePreferredIdentifierForTag(kUTTagClassFilenameExtension,
                                                          (name as NSString).pathExtension as CFString, nil)?
            .takeRetainedValue() as String?
        guard !name.isEmpty, named.map(ChatGalleryReading.isMadeUpType) ?? true,
              let type = ChatGalleryReading.pictureType(at: path),
              let ext = UTTypeCopyPreferredTagWithClass(type as CFString, kUTTagClassFilenameExtension)?
                .takeRetainedValue() as String? else {
            return nil
        }
        return name + "." + ext
    }

    /// KHANDAQ (MED-29, 27.12.2026): the files the sheet of Save to phone is given for `paths`, each as it opens
    /// (SpaceMedia.openCopy): a picture named without a known extension as a link `links` makes to it under its
    /// saved name (savedName), any other file as it is.
    static func sheetFiles(_ paths: [String], links: SheetPictureLinks) -> [String] {
        return paths.compactMap { path in
            SpaceMedia.openCopy(path, holder: nil).map { links.file(for: $0, besideIt: SpaceMedia.isSealed(path)) }
        }
    }

    private static func downloadHandle(of tile: MediaAlbumTileModel) -> (() -> Void)? {
        guard tile.incoming, !tile.isEmpty else {
            return nil
        }
        switch tile.state {
            case .waitingConfirmation:
                // One of Khandaq Community that is here already has nothing to download: Show all shows it.
                return tile.showsOnTap ? nil : tile.startLoadingHandle
            case .cancelled:
                return tile.retryHandle ?? tile.startLoadingHandle
            default:
                return nil
        }
    }

    /// The cell of an item of ours that failed has Send again (albumTile keeps it for those alone).
    private static func sendAgainHandle(of tile: MediaAlbumTileModel) -> (() -> Void)? {
        guard !tile.incoming, !tile.isEmpty, tile.state == .cancelled else {
            return nil
        }
        return tile.retryHandle
    }

    /// The Cancel of the cell of an item of ours that still goes, or waits for the person or the connection to go.
    private static func cancelSendingHandle(of tile: MediaAlbumTileModel) -> (() -> Void)? {
        guard !tile.incoming, !tile.isEmpty else {
            return nil
        }
        switch tile.state {
            case .waitingConfirmation, .waitingConnection, .loading, .paused:
                return tile.cancelHandle
            case .cancelled, .done:
                return nil
        }
    }

    private static func showHandle(of tile: MediaAlbumTileModel) -> (() -> Void)? {
        guard tile.incoming, !tile.isEmpty, tile.showsOnTap, tile.state == .waitingConfirmation else {
            return nil
        }
        return tile.startLoadingHandle
    }
}

/// KHANDAQ (MED-29, 27.12.2026): the links a sheet of Save to phone is given pictures named without a known
/// extension by, each under its name with the extension of its bytes (MediaAlbumActions.savedName), removed when the
/// sheet goes, as SpaceCopyHolder removes the copies of the second space.
final class SheetPictureLinks {
    private static var key = 0
    /// The folders of the links made.
    private var folders: [String] = []

    /// The file the sheet is given for the file that opens at `open`: for a picture named without a known extension
    /// a link to it under its saved name, in a folder of its own made beside `open` when that is the copy of a file
    /// of the second space (`besideIt`: it goes with that copy and with the space, and holds the protection
    /// Complete), else in the temporary folder; a copy where the system makes no link. For any other file, and where
    /// neither can be made, `open` itself.
    func file(for open: String, besideIt: Bool) -> String {
        guard let name = MediaAlbumActions.savedName(ofFileAt: open) else {
            return open
        }
        let base = besideIt ? (open as NSString).deletingLastPathComponent : NSTemporaryDirectory()
        let folder = (base as NSString).appendingPathComponent("sheet-" + UUID().uuidString)
        let link = (folder as NSString).appendingPathComponent(name)
        let manager = FileManager.default
        let protection: [FileAttributeKey: Any]? = besideIt ? [.protectionKey: FileProtectionType.complete] : nil
        guard (try? manager.createDirectory(atPath: folder, withIntermediateDirectories: true,
                                             attributes: protection)) != nil else {
            return open
        }
        folders.append(folder)
        if (try? manager.linkItem(atPath: open, toPath: link)) != nil
            || (try? manager.copyItem(atPath: open, toPath: link)) != nil {
            return link
        }
        return open
    }

    /// Kept by `holder`, the sheet, until it goes.
    func keep(by holder: AnyObject) {
        objc_setAssociatedObject(holder, &SheetPictureLinks.key, self, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
    }

    deinit {
        for folder in folders {
            try? FileManager.default.removeItem(atPath: folder)
        }
    }
}

/// KHANDAQ (task 14, DESIGN-media-albums.md 1.2 and 1.4): what failed, in one place, for the cells of an album, its menu
/// and its tests.
extension OCTMessageAbstract {
    /// KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md section 2.4): the moment the message is dated by (MessageClock
    /// .shownInterval): a text of a person by when its trailer says it was sent (tssent), never later than it came here
    /// (dateInterval); a row of a group's history is kept by its record already, bounded so (objcTox); ours and anything
    /// else by dateInterval. The bubble said tssent, later than it came for a clock that runs ahead, and the list said
    /// when it came. KHANDAQ (MSG-47, version 11): objcTox's moment (shownDateInterval), which keeps that rule and dates
    /// a text of a person that stands where it came never more than 2 s before it came (rule 2).
    func shownDate() -> Date {
        return Date(timeIntervalSince1970: shownDateInterval())
    }

    /// A file of ours, cancelled, that nobody called off (OCTMessageFilePausedByUserCancel): it failed, and Send again
    /// offers it. One a person called off did not fail; one cancelled before the mark was kept has none, and counts as
    /// failed. "Not sent" of the album counts both.
    var isFailedOutgoingFile: Bool {
        guard !isInvalidated, isOutgoing(), let file = messageFile, file.fileType == .canceled else {
            return false
        }
        return (file.pausedBy.rawValue & OCTMessageFilePausedBy.userCancel.rawValue) == 0
    }
}

/// KHANDAQ (media albums, DESIGN-media-albums.md 5.2): an album forwarded goes as a new album, its items that are here in
/// their order under a new album id, with its caption as the caption; into Saved Messages too (savedSteps).
extension MessageForwarder {
    /// KHANDAQ (inbox #122): the picker of several chats for an album, which goes whole, as a new album to each.
    static func presentForwardPicker(forAlbum album: MediaAlbumLog.Album, from controller: UIViewController, sourceView: UIView) {
        present([.album(album)], from: controller)
    }

    /// Forwards `album` to `chat`: as a new album, kept in Saved Messages as one too. True when anything went. KHANDAQ
    /// (16.12.2026, docs/DESIGN-forward-multi.md 5.1): `then` as forwardAlbum's. KHANDAQ (task 50): `failed` and
    /// `wentNowhere` too. KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): into `topic` of a group (nil:
    /// General), as forwardAlbum's.
    @discardableResult
    static func forward(_ album: MediaAlbumLog.Album, to chat: OCTChat, manager: OCTManager,
                        failed: ((String) -> Void)? = nil, unprepared: Unprepared? = nil, topic: String? = nil,
                        then: (() -> Void)? = nil, wentNowhere: ((_ why: String) -> Void)? = nil) -> Bool {
        let items = forwardableItems(of: album, manager: manager)
        guard !items.isEmpty else {
            then?()
            return false
        }
        guard chat.isSavedMessages else {
            // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): with its line, "Forwarded from" and
            // the name, its caption after it, under the tags of a new album that say so.
            let words = album.captionText.map(EmojiRules.typed).flatMap { EmojiRules.isBlank($0) ? nil : $0 }
            let kept = album.isForwarded ? album.lineText : nil
            if let line = forwardedLine(of: album.anchor, lineText: kept, words: words, toSaved: false,
                                        manager: manager) {
                // The header alone, over each of its files but the last should the album go as files of their own.
                let header = forwardedLine(of: album.anchor, lineText: kept, words: nil, toSaved: false,
                                           manager: manager)
                return forwardAlbum(items, caption: line, isLine: true, header: header, to: chat, manager: manager,
                                    failed: failed, unprepared: unprepared, topic: topic, then: then,
                                    wentNowhere: wentNowhere)
            }
            return forwardAlbum(items, caption: album.captionText, to: chat, manager: manager, failed: failed,
                                unprepared: unprepared, topic: topic, then: then, wentNowhere: wentNowhere)
        }
        let steps = savedSteps(of: album, to: chat, manager: manager)
        keepInSaved(steps)
        then?()
        return !steps.isEmpty
    }

    /// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 4): the steps that keep `album` in Saved Messages: its
    /// files, copied off the main thread one at a time, then its caption. KHANDAQ (16.12.2026,
    /// docs/DESIGN-forward-multi.md 5.1, G5): as an album, as Android and the desktop keep one: its items under the
    /// tags of a new album, then its caption, the note after them under the tag of its caption; with its line, written
    /// as for a text of its row into Saved Messages (forwardedLine), under tags that say so (savedAlbumSteps). It was
    /// kept as its files and its words, with no line. With fewer than two of its items here: its files, then the words
    /// of its caption as a note of its own, without a line (inbox #153: a forwarded text is never a caption).
    static func savedSteps(of album: MediaAlbumLog.Album, to chat: OCTChat,
                           manager: OCTManager) -> [SavedMessagesQueue.Step] {
        let rows = forwardableItems(of: album, manager: manager).filter { !$0.isInvalidated }
        let kept = album.isForwarded
            ? album.captionText.map(EmojiRules.typed).flatMap { EmojiRules.isBlank($0) ? nil : $0 }
            : album.caption.flatMap { captionWords(of: $0) }
        let line = forwardedLine(of: album.anchor, lineText: album.isForwarded ? album.lineText : nil, words: kept,
                                 toSaved: true, manager: manager)
        if let steps = savedAlbumSteps(rows, line: line, words: kept, to: chat, manager: manager) {
            return steps
        }
        let items = rows.flatMap { row in
            savedSteps(of: row, to: chat, manager: manager) ?? []
        }
        guard !items.isEmpty, let words = kept else {
            return items
        }
        return items + [.text {
            if !chat.isInvalidated {
                manager.objects.addSavedNotes(words, to: chat)
            }
        }]
    }

    /// KHANDAQ (16.12.2026): the steps that keep `rows` in Saved Messages as a new album, its items in their order,
    /// then its caption: `line`, the line of a forward, kept whole under tags that say so (flags bit 1), Saved
    /// Messages having no limit of a message, or else `words`, under the tag of the caption when it fits one, as a note
    /// after the album when it is longer, as a caption is sent. Nil when they go as no album: fewer than two, or a row
    /// not here. KHANDAQ (task 50, docs/LONG-TEXTS.md section 5): a note holds 4096 characters now; a longer caption is
    /// kept as several notes after the album, with no tag.
    private static func savedAlbumSteps(_ rows: [OCTMessageAbstract], line: String?, words: String?, to chat: OCTChat,
                                        manager: OCTManager) -> [SavedMessagesQueue.Step]? {
        let videos = rows.filter { row in
            guard let file = row.messageFile else {
                return false
            }
            return ChatFileMediaLoader.isVideoFile(uti: ChatFileMediaLoader.inferredUTI(for: file),
                                                   fileName: file.fileName)
        }.count
        let tagged = line != nil || (words.map { MediaAlbum.captionFits($0) } ?? false)
        guard var plan = MediaAlbum.plan(count: rows.count, videos: videos, hasCaption: tagged) else {
            return nil
        }
        if line != nil {
            plan.itemIds = plan.itemIds.map { ForwardLine.forwardedAlbum($0) }
            plan.captionId = plan.captionId.map { ForwardLine.forwardedAlbum($0) }
        }
        var steps: [SavedMessagesQueue.Step] = []
        for (index, row) in rows.enumerated() {
            guard let item = savedSteps(of: row, to: chat, manager: manager, idHex: plan.itemIds[index]) else {
                return nil
            }
            steps += item
        }
        if let caption = line ?? words {
            let id = tagged ? plan.captionId : nil
            steps.append(.text {
                if !chat.isInvalidated {
                    manager.objects.addSavedNotes(caption, msgv3HashHex: id, to: chat)
                }
            })
        }
        return steps
    }

    /// The items of `album` that can go: here, on the disk, and not waiting for Accept in Khandaq Community.
    static func forwardableItems(of album: MediaAlbumLog.Album, manager: OCTManager) -> [OCTMessageAbstract] {
        let source = album.anchor.isInvalidated ? nil
            : manager.objects.object(withUniqueIdentifier: album.anchor.chatUniqueIdentifier, for: .chat) as? OCTChat
        return album.itemsHere.filter { item in
            guard !item.isInvalidated, let path = item.messageFile?.filePath(),
                  FileManager.default.fileExists(atPath: path) else {
                return false
            }
            return source.map { KhandaqCommunity.fileHold(of: item, in: $0) == .none } ?? true
        }
    }

    /// Sends `items` to `chat` as a new album with `caption`; one item alone goes as a file, and its caption after it.
    /// True when anything went.
    /// KHANDAQ (task 27): the caption goes without the removed emoji; one with nothing left goes as none. KHANDAQ
    /// (15.12.2026, inbox #171): `isLine`, the caption is the line of a forward (its words without them already): the
    /// tags of the album say so (flags bit 1) and the wake says the words alone. A line longer than one message goes after
    /// the album, as a caption does, the album then no forward's. KHANDAQ (16.12.2026,
    /// docs/DESIGN-forward-multi.md 5.1): an album of a line that goes as files of their own (one item alone, more
    /// than an album holds, or items not copied) sends each with a line of its own, `header` (the line when nil) over
    /// each but the last, the line over the last, as its caption goes with its last file. `then` runs once, on the
    /// main queue, when the line went or will not: in a group the rest of a forward waits for it, so that nothing
    /// comes between the album and its line; at once elsewhere. KHANDAQ (task 50, docs/DESIGN-forward-multi.md
    /// section 6): an album whose first item a group refused on the spot goes nowhere, its line neither, as on
    /// Android: false, and `wentNowhere` hears why before it returns. Before, a line longer than an album's caption
    /// went after it all the same, in parts, as a text of ours with no file. `failed` hears, with why, of an item
    /// refused after one went, as of a file forwarded alone. KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8):
    /// into `topic` of a group (nil: General): each item carries it in its id, which keeps the tag of the album
    /// (docs/DESIGN-group-topics.md 12.4 rule 13), and each part of its caption opens with its block.
    @discardableResult
    static func forwardAlbum(_ items: [OCTMessageAbstract], caption original: String?, isLine: Bool = false,
                             header: String? = nil, to chat: OCTChat, manager: OCTManager,
                             failed: ((String) -> Void)? = nil, unprepared: Unprepared? = nil, topic: String? = nil,
                             then: (() -> Void)? = nil, wentNowhere: ((_ why: String) -> Void)? = nil) -> Bool {
        var thenOnce = then
        let done = {
            let next = thenOnce
            thenOnce = nil
            next?()
        }
        let caption = isLine ? original : original.map(EmojiRules.typed).flatMap { EmojiRules.isBlank($0) ? nil : $0 }
        let files = stagedCopies(of: items)
        let videos = files.filter { $0.isVideo }.count
        let fits = caption.map { MediaAlbum.captionFits($0) } ?? false
        guard files.count == items.count,
              let shaped = MediaAlbum.plan(count: files.count, videos: videos, hasCaption: fits) else {
            if isLine, let line = caption {
                return forwardOneByOne(items, line: line, header: header ?? line, to: chat, manager: manager,
                                       failed: failed, unprepared: unprepared, topic: topic, then: done)
            }
            var handed = false
            for item in items {
                handed = forward(item, to: chat, manager: manager, failed: failed, unprepared: unprepared,
                                 topic: topic) || handed
            }
            if handed, let caption = caption {
                sendPlainCaption(caption, to: chat, manager: manager, topic: topic)
            }
            done()
            return handed
        }
        var plan = shaped
        if isLine && fits {
            plan.itemIds = plan.itemIds.map { ForwardLine.forwardedAlbum($0) }
            plan.captionId = plan.captionId.map { ForwardLine.forwardedAlbum($0) }
        }
        let wakeWords = isLine ? caption.map(ForwardHeaders.lineWords).flatMap { EmojiRules.isBlank($0) ? nil : $0 } : caption
        OCTPushPreview.setAlbumCaption(fits ? wakeWords : nil, forAlbumIdHex: plan.shape.album)
        // KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): and whom the line of an album forwarded names (fn), its words
        // being the caption above.
        let named = isLine && fits ? caption.flatMap(ForwardHeaders.parseLine)?.names.first?.name : nil
        OCTPushPreview.setForwardedName(named, words: nil, forIdHex: plan.shape.album)

        let batchCaption = fits ? (caption ?? "") : ""
        // KHANDAQ (task 50): whether an item went, the core refusing one on the spot inside the call, and why the
        // group refused the first; to a person every item is handed over.
        var stagedAny = !chat.isGroup
        var refusal: String?
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): in a group, the id the
        // core gave each item as it took it, and the last item it took: the file the caption goes with.
        var fileIds: [Int: String] = [:]
        var lastStaged: Int?
        if chat.isGroup {
            let steps = GroupMediaBatch.Steps(stage: { index, _, staged, settled in
                var settledOnce = false
                let settle = {
                    DispatchQueue.main.async {
                        guard !settledOnce else {
                            return
                        }
                        settledOnce = true
                        settled()
                    }
                }
                var refused = false
                let path = files[index].path
                let name = (path as NSString).lastPathComponent
                let bytes = AirFileLimits.byteCount(atPath: path)
                let handed = { (row: OCTMessageAbstract?) in
                    if let id = fileIdHex(of: row) {
                        fileIds[index] = id
                    }
                    settle()
                }
                manager.groups.sendFile(atPath: path, to: chat, moveToUploads: true, replyHeader: nil,
                                        msgIdHex: ForumTopicWriting.fileId(plan.itemIds[index], in: topic),
                                        offeredBlock: handed,
                                        successBlock: handed,
                                        failureBlock: { error in
                                            refused = true
                                            let why = groupFileRefusal(error, name: name, bytes: bytes)
                                            if stagedAny {
                                                failed?(why)
                                            }
                                            else {
                                                refusal = why
                                            }
                                            settle()
                                        })
                if !refused {
                    stagedAny = true
                    lastStaged = index
                }
                else if !stagedAny {
                    // Refused on the spot before any item went: neither the album nor its line goes, and the rest of
                    // the forward may.
                    DispatchQueue.main.async(execute: done)
                }
                staged(refused ? .stopped : .staged)
            }, holdCaption: { text in
                manager.groups.addHeldGroupCaption(withParts: groupCaptionParts(text, topic: topic), to: chat)
            }, releaseCaption: { identifiers in
                manager.groups.releaseHeldGroupMessages(withIdentifiers: identifiers, in: chat, wakeAway: false)
                done()
            }, sendCaption: { text in
                defer { done() }
                if sendCaptionUnderRule7(text, ofFile: lastStaged.flatMap { fileIds[$0] }, to: chat, manager: manager,
                                         topic: topic, wakeAway: false) {
                    return
                }
                let parts = groupCaptionParts(text, topic: topic)
                if let identifiers = manager.groups.addHeldGroupCaption(withParts: parts, to: chat),
                   !identifiers.isEmpty {
                    manager.groups.releaseHeldGroupMessages(withIdentifiers: identifiers, in: chat, wakeAway: false)
                    return
                }
                sendPlainCaption(text, to: chat, manager: manager, topic: topic)
            }, playSent: {})
            GroupMediaBatch(count: files.count, caption: batchCaption, replyHeader: nil, steps: steps).start()
        }
        else {
            for (index, file) in files.enumerated() {
                manager.files.sendFile(atPath: file.path, moveToUploads: true, replyHeader: nil, fileIdHex: plan.itemIds[index],
                                       to: chat) { _ in }
            }
            if fits, let caption = caption, let captionId = plan.captionId {
                manager.chats.sendAlbumCaption(to: chat, text: caption, messageIdHex: captionId, successBlock: { message in
                    if let message = message {
                        manager.objects.markMessage(asCaption: message)
                    }
                }, failureBlock: { _ in })
            }
        }
        if !fits, let caption = caption, stagedAny {
            // A caption longer than an album's goes after it, as plain text, once an item of it went.
            sendPlainCaption(caption, to: chat, manager: manager, topic: topic)
        }
        if !stagedAny {
            wentNowhere?(refusal ?? String(localized: "group_file_send_failed"))
        }
        // The rest of a forward goes on now, unless a group waits for the caption held above.
        if !chat.isGroup || batchCaption.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            done()
        }
        return stagedAny
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): the items of an album forwarded that go as files of
    /// their own, each with a line of its own tied to it: `header` over each but the last, `line` over the last. In a
    /// group each waits for the line of the one before it, so that nothing comes between a file and its line; `then`
    /// runs once, when the last line went or will not. True when any went that went at once (in a group, the first).
    /// KHANDAQ (task 50): `failed` as for a file forwarded alone. KHANDAQ (GRP-16): into `topic` (nil: General).
    private static func forwardOneByOne(_ items: [OCTMessageAbstract], line: String, header: String, to chat: OCTChat,
                                        manager: OCTManager, failed: ((String) -> Void)?, unprepared: Unprepared?,
                                        topic: String? = nil, then: @escaping () -> Void) -> Bool {
        var handed = false
        func go(_ index: Int) {
            guard index < items.count else {
                then()
                return
            }
            let next = { go(index + 1) }
            let went: Bool
            if let forwardId = ForwardLine.newForwardId(),
               let lineTag = ForwardLine.tagHex(forwardId: forwardId, index: ForwardLine.lineIndex) {
                went = forward(items[index], line: index == items.count - 1 ? line : header, forwardId: forwardId,
                               lineTag: lineTag, to: chat, manager: manager, failed: failed, unprepared: unprepared,
                               topic: topic, then: chat.isGroup ? next : {})
            }
            else {
                went = forward(items[index], to: chat, manager: manager, failed: failed, unprepared: unprepared,
                               topic: topic)
                if chat.isGroup {
                    next()
                }
            }
            handed = handed || went
            if !chat.isGroup {
                next()
            }
        }
        go(0)
        return handed
    }

    /// Copies of the items' files, each under a name of its own in a folder of its own, for sendFile(moveToUploads:).
    private static func stagedCopies(of items: [OCTMessageAbstract]) -> [(path: String, isVideo: Bool)] {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("album-" + UUID().uuidString, isDirectory: true)
        guard (try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)) != nil else {
            return []
        }
        let sources: [(path: String, name: String, isVideo: Bool, media: Bool?)] = items.compactMap { item in
            guard !item.isInvalidated, let file = item.messageFile, let path = file.filePath() else {
                return nil
            }
            let uti = ChatFileMediaLoader.inferredUTI(for: file)
            let isVideo = ChatFileMediaLoader.isVideoFile(uti: uti, fileName: file.fileName)
            return (path, forwardFileName(for: file, diskPath: path), isVideo,
                    OutgoingMedia.forwardedMediaIsVideo(uti: uti, fileName: file.fileName))
        }
        let names = MediaAlbum.distinctNames(sources.map { $0.name })
        var copies: [(path: String, isVideo: Bool)] = []
        for (index, source) in sources.enumerated() {
            // KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md sections 1 and 7): a photo or a video of an album goes again as
            // media, a clean copy under a name of its own; one that cannot be cleaned leaves the album to go item by item
            // (each forwarded on its own, where it does not go either); one whose bytes hold no photo or video goes as it
            // came.
            if let isVideo = source.media {
                // KHANDAQ (task 18, I8): a file of the open second space is read plain for the send only.
                let plain: OutgoingMedia.Source? = SpaceMedia.isSealed(source.path)
                    ? SpaceMedia.data(source.path).map { OutgoingMedia.Source.bytes($0) } : OutgoingMedia.Source.file(source.path)
                let prepared = plain.map { OutgoingMedia.cleanCopy(of: $0, isVideo: isVideo, into: folder) } ?? .refused
                if case .ready(let clean) = prepared {
                    copies.append((clean.path, source.isVideo))
                    continue
                }
                guard prepared == .notMedia else {
                    return []
                }
            }
            let target = folder.appendingPathComponent(names[index])
            // KHANDAQ (task 18, I8): a file of the open second space is written plain for the send only (its upload
            // seals it again), from its bytes in memory.
            let copied: Bool
            if SpaceMedia.isSealed(source.path) {
                copied = SpaceMedia.data(source.path).map { (try? $0.write(to: target)) != nil } ?? false
            } else {
                copied = (try? FileManager.default.copyItem(atPath: source.path, toPath: target.path)) != nil
            }
            guard copied else {
                return []
            }
            copies.append((target.path, source.isVideo))
        }
        return copies
    }

    /// The parts of a caption of ours to a group, each in the room a message has. KHANDAQ (GRP-16,
    /// docs/DESIGN-group-topics.md 12.2 rule 2): of `topic` (nil: General), each opening with its block in the room
    /// left after it (AirGroupComposeLimit.room(inTopic:)), as the composer's captionParts.
    static func groupCaptionParts(_ text: String, topic: String? = nil) -> [String] {
        let parts = AirComposeLimit.parts(ofComposed: text, body: text,
                                          maxBytes: AirGroupComposeLimit.room(inTopic: topic))
        return ForumTopicWriting.open(parts, in: topic)
    }

    /// A caption, or the comment of a forward, as plain text of `chat`, in parts that fit. KHANDAQ (GRP-16): into
    /// `topic` of a group (nil: General).
    static func sendPlainCaption(_ caption: String, to chat: OCTChat, manager: OCTManager, topic: String? = nil) {
        if chat.isGroup {
            for part in groupCaptionParts(caption, topic: topic) {
                manager.groups.sendMessage(to: chat, text: part, type: .normal, successBlock: { _ in }, failureBlock: { _ in })
            }
        }
        else {
            manager.chats.sendMessageParts(to: chat, parts: AirTextLimit.messages(of: caption),
                                           type: .normal, successBlock: { _, _ in }, failureBlock: { _, _ in })
        }
    }

    /// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): a caption of a forward, or
    /// its line, whose rows were not written held, handed to the core first as the caption of the file of ours
    /// `fileId` of `chat`, in parts that fit (groupCaptionParts), `wakeAway` as the release of its rows takes it. True
    /// when the core took it: under rule 7 it goes only under that file, or not at all. False with no file or outside a
    /// group, and where rule 7 decides for no such file: it goes as before.
    static func sendCaptionUnderRule7(_ caption: String, ofFile fileId: String?, to chat: OCTChat, manager: OCTManager,
                                      topic: String? = nil, wakeAway: Bool) -> Bool {
        guard let fileId = fileId, chat.isGroup, !chat.isInvalidated else {
            return false
        }
        return manager.groups.sendGroupCaptionUnderRule7(withParts: groupCaptionParts(caption, topic: topic),
                                                         ofFileWithMsgIdHex: fileId, to: chat, wakeAway: wakeAway)
    }

    /// KHANDAQ (GRP-28, rule 7, 29.12.2026): the id of the file of `row`, a row the core tells of a file of ours it
    /// took or offered; nil for none.
    static func fileIdHex(of row: OCTMessageAbstract?) -> String? {
        guard let row = row, !row.isInvalidated, let id = row.messageFile?.groupMsgIdHashHex, !id.isEmpty else {
            return nil
        }
        return id
    }
}
