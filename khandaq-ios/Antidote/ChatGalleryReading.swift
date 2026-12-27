// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import ImageIO
import MobileCoreServices

/// KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 2, item 4): what the gallery takes of one file message on the main
/// thread, where the store is read: plain values, so that the rest of the read (the files on this device) runs on a
/// worker and drawing an item reads nothing from the store.
struct ChatGalleryRow: Equatable {
    let messageId: String
    let fileName: String?
    /// The type the file kept, else its name's (ChatFileMediaLoader.inferredUTI).
    let uti: String?
    let size: Int64
    /// Where its bytes are once they may be here: ours from the start (its copy for sending), theirs once whole.
    let path: String?
    let ours: Bool
    /// The length of a circle by its tag (VideoMessage.circleMs); nil for anything else.
    let circleMs: Int?
    /// A voice note by the one rule of its name (VoiceMessageHelper.isVoiceMessage).
    let voice: Bool
    let transfer: ChatGallery.Transfer
    /// A file of Khandaq Community held until its Show (MED-11).
    let unshown: Bool
    /// The time its entry shows in the log (shownDate, GRP-24).
    let date: Date
    /// The end of its auto-delete in ms (0: none).
    let endMs: Int64
    let albumKey: String?
    let albumIndex: Int
    /// The member who sent it, in a group, as the log names them; nil for ours and in a chat with one person.
    let author: String?
    /// How far its bytes came, 0 to 1, as the store has it.
    let progress: Float
    /// A picture a new member got as a preview (docs/DESIGN-history-new-members.md rule 31).
    let previewOnly: Bool
}

/// KHANDAQ (MED-29, docs/CHAT-GALLERY.md sections 3 and 5): an item of the gallery as it is drawn.
struct ChatGalleryEntry: Equatable {
    let messageId: String
    let tab: ChatGallery.Tab
    let kind: ChatGallery.Kind
    let state: ChatGallery.State
    let tap: ChatGallery.Tap
    let date: Date
    let albumKey: String?
    let albumIndex: Int
    /// Its name as its entry shows it ("File" for a file without one).
    let name: String
    let size: Int64
    /// Where its bytes are, while it is here.
    let path: String?
    let ours: Bool
    let author: String?
    /// How far its bytes came, 0 to 1, while they come or its copy is made.
    let progress: Float
    /// The length of a voice note, an audio file or a circle once it is known.
    let seconds: TimeInterval?
    /// An audio file that plays in its row, as its entry plays it (VoiceMessageHelper.isInlineAudioFile).
    let playsInRow: Bool
    /// A picture a new member got as a preview, which the screen reader and the viewer say.
    let previewOnly: Bool

    /// The item as it stands once its download started from the gallery, before the next read: coming, with what of it
    /// came (docs/CHAT-GALLERY.md section 6, item 5).
    func coming() -> ChatGalleryEntry {
        return ChatGalleryEntry(messageId: messageId, tab: tab, kind: kind, state: .coming, tap: .message, date: date,
                                albumKey: albumKey, albumIndex: albumIndex, name: name, size: size, path: nil, ours: ours,
                                author: author, progress: progress, seconds: seconds, playsInRow: playsInRow,
                                previewOnly: previewOnly)
    }
}

/// KHANDAQ (MED-29, docs/CHAT-GALLERY.md, section 10 for iOS): the file messages of a chat as the gallery reads them: what
/// its log shows (AutoDeleteSweeper; a group's without its hidden members, AirHiddenMembers), less the rows the In
/// transit tray holds; each file's kind as the log draws its entry, where its bytes are and what a tap does (ChatGallery).
enum ChatGalleryReading {
    /// The file messages of the chat `chatId` its log shows at `now`.
    static func predicate(chatId: String, isGroup: Bool, now: Date = Date()) -> NSPredicate {
        let files = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageFile != nil", chatId)
        return AutoDeleteSweeper.shown(isGroup ? AirHiddenMembers.shown(files) : files, now: now)
    }

    /// The rows of `messages` (the chat's file messages in the log's order, the oldest first), less those of `tray`.
    /// `namesNobody` tells a row of a group's history whose author nobody confirmed (groupAuthor).
    static func rows(_ messages: Results<OCTMessageAbstract>, isGroup: Bool, tray: Set<String>,
                     hold: (OCTMessageAbstract) -> KhandaqCommunity.FileHold,
                     previewOnly: (OCTMessageAbstract) -> Bool = { _ in false },
                     namesNobody: (OCTMessageAbstract) -> Bool = { _ in false }) -> [ChatGalleryRow] {
        var read: [ChatGalleryRow] = []
        for index in 0..<messages.count {
            guard let message = messages.object(at: index), !message.isInvalidated, let id = message.uniqueIdentifier,
                  !tray.contains(id),
                  let row = row(message, isGroup: isGroup, hold: hold(message), previewOnly: previewOnly(message),
                                namesNobody: namesNobody(message)) else {
                continue
            }
            read.append(row)
        }
        return read
    }

    /// The row of one file message; nil for a message without a file.
    static func row(_ message: OCTMessageAbstract, isGroup: Bool, hold: KhandaqCommunity.FileHold,
                    previewOnly: Bool = false, namesNobody: Bool = false) -> ChatGalleryRow? {
        guard let file = message.messageFile, let id = message.uniqueIdentifier else {
            return nil
        }
        let ours = message.isOutgoing()
        // As the log draws a picture of a file (ChatPrivateController.isFileDisplayedInline): ours from its copy, theirs
        // once it came whole.
        let path = ours || file.fileType == .ready ? file.filePath() : nil
        let tag = MediaAlbum.readTag(isGroup ? file.groupMsgIdHashHex : file.fileIdHex, at: .file)
        let size = Int64(file.fileSize)
        let progress = isGroup ? file.groupTransferProgress
            : (size > 0 ? Float(Double(file.transferredBytes) / Double(size)) : 0)
        return ChatGalleryRow(messageId: id, fileName: file.fileName, uti: ChatFileMediaLoader.inferredUTI(for: file),
                              size: size, path: path, ours: ours,
                              circleMs: VideoMessage.circleMs(of: message, isGroup: isGroup),
                              voice: VoiceMessageHelper.isVoiceMessage(fileName: file.fileName, filePath: path),
                              transfer: transfer(of: file, hold: hold), unshown: hold == .held,
                              date: message.shownDate(), endMs: message.autoDeleteExpires,
                              albumKey: tag?.album, albumIndex: tag?.index ?? 0,
                              author: isGroup && !ours ? groupAuthor(of: message, namesNobody: namesNobody) : nil,
                              progress: progress.isFinite ? max(0, min(1, progress)) : 0, previewOnly: previewOnly)
    }

    /// Who an item of another member is from, as the gallery shows and speaks it: as the log names them. KHANDAQ
    /// (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): a row of the history whose author nobody
    /// confirmed names nobody outside its bubble, so it is "Author not confirmed", as the list of chats says it.
    static func groupAuthor(of message: OCTMessageAbstract, namesNobody: Bool) -> String? {
        guard !namesNobody else {
            return String(localized: "air_group_author_unconfirmed")
        }
        return AirGroupTranscript.authorName(of: message)
    }

    /// Where the bytes of a file are (section 5): here, offered, under way, waiting for its connection with its
    /// progress kept (a pause keeps it too, and so does one accepted while its sender is away, which its entry shows
    /// with its bar: ChatGenericFileCellModel.waitingState), stopped; a file of Khandaq Community by its hold.
    static func transfer(of file: OCTMessageFile, hold: KhandaqCommunity.FileHold) -> ChatGallery.Transfer {
        switch hold {
            case .coming:
                return .moving
            case .dropped:
                return .stopped
            case .waits:
                return .offered
            case .held, .none:
                break
        }
        switch file.fileType {
            case .ready:
                return .done
            case .waitingConfirmation:
                let cut = file.pausedBy.rawValue & OCTMessageFilePausedBy.connection.rawValue != 0
                return cut ? .waitsConnection : .offered
            case .loading:
                return .moving
            case .paused:
                return .waitsConnection
            case .canceled:
                return .stopped
            @unknown default:
                return .stopped
        }
    }

    /// The earliest end of an auto-delete after `nowMs` among `rows`, or nil.
    static func nextEndMs(_ rows: [ChatGalleryRow], nowMs: Int64) -> Int64? {
        return rows.map { $0.endMs }.filter { $0 > nowMs }.min()
    }

    // MARK: On a worker

    /// The item of `row`: its tab and kind as the log draws its entry, its state and what a tap does. Reads the files
    /// on this device: whether its bytes are there, the first bytes of one whose name gives no type, the length of a
    /// voice note or an audio file. Never on the main thread.
    static func entry(_ row: ChatGalleryRow, decodesAVIF: Bool = LargeFileRules.decodesAVIF) -> ChatGalleryEntry {
        let path = row.path.flatMap { FileManager.default.fileExists(atPath: $0) ? $0 : nil }
        let found = kind(of: row, path: path, decodesAVIF: decodesAVIF)
        let shown = ChatGallery.state(kind: found.kind, ours: row.ours, transfer: row.transfer, unshown: row.unshown)
        let here = shown.state == .here ? path : nil
        // An item that is here by the rule with nothing of it left on this device (ours whose copy went) goes to its
        // message, as one that is not here.
        var tap = here == nil ? ChatGallery.Tap.message : shown.tap
        let playsInRow = found.kind == .file && here != nil
            && VoiceMessageHelper.isInlineAudioFile(fileName: row.fileName, filePath: here)
        if playsInRow {
            tap = .play
        }
        var seconds: TimeInterval?
        if let circleMs = row.circleMs {
            seconds = TimeInterval(circleMs) / 1000
        }
        else if let here = here, found.kind == .voice || playsInRow {
            let read = VoiceMessageHelper.cachedAudioDuration(at: here)
            seconds = read > 0 ? read : nil
        }
        let name = found.kind == .voice
            ? VoiceMessageHelper.displayFileName(for: NameDisplay.fileName(row.fileName))
            : AirFileEntryText.shownName(NameDisplay.fileName(row.fileName))
        return ChatGalleryEntry(messageId: row.messageId, tab: found.tab, kind: found.kind, state: shown.state, tap: tap,
                                date: row.date, albumKey: row.albumKey, albumIndex: row.albumIndex, name: name,
                                size: row.size, path: here, ours: row.ours, author: row.author, progress: row.progress,
                                seconds: seconds, playsInRow: playsInRow,
                                previewOnly: row.previewOnly && found.kind == .photo)
    }

    /// The tab and the kind of a file as the log draws its entry: a circle by its tag, a voice note by its name; before
    /// its bytes a photo or a video by the letters of its name (LargeFileRules.kindBeforeBytes); once they are here
    /// (`path`) as the log reads it: the type the file kept or its name's, and a file whose name gives no type (none, or
    /// one the system made up) by its first bytes (docs/CHAT-GALLERY.md section 10); anything else a file. An audio file
    /// is a file. A picture stands in Photos and videos however it was sent (inbox #176).
    static func kind(of row: ChatGalleryRow, path: String?,
                     decodesAVIF: Bool) -> (tab: ChatGallery.Tab, kind: ChatGallery.Kind) {
        if row.circleMs != nil {
            return (.voice, .circle)
        }
        if row.voice {
            return (.voice, .voice)
        }
        guard let path = path else {
            return ChatGallery.tab(name: row.fileName, size: row.size, fileIdHex: nil, decodesAVIF: decodesAVIF)
        }
        if let uti = row.uti, UTTypeConformsTo(uti as CFString, kUTTypeAudio) {
            return (.files, .file)
        }
        if ChatFileMediaLoader.isDrawnImage(uti: row.uti, fileName: row.fileName, decodesAVIF: decodesAVIF) {
            return (.media, .photo)
        }
        if ChatFileMediaLoader.isVideoFile(uti: row.uti, fileName: row.fileName) {
            return (.media, .video)
        }
        // KHANDAQ (inbox #176, 21.12.2026): a type the system made up counts as none. objcTox gives a file named
        // without a known extension the type the system makes up for its name ("Photo_0412" of a person's chat is
        // "dyn.age8u"), and the log draws such a file by its first bytes all the same (inlineMediaSize): a picture
        // sent so stood in Files, never in the grid.
        if row.uti.map(isMadeUpType) ?? true, isPicture(at: path) {
            return (.media, .photo)
        }
        return (.files, .file)
    }

    /// Whether `uti` is one the system made up for a tag it does not know (a dynamic type, "dyn."), which says nothing
    /// of what the file is.
    static func isMadeUpType(_ uti: String) -> Bool {
        return uti.hasPrefix("dyn.")
    }

    /// Whether the file at `path` is a picture by its header (ImageIO reads only that far), through the open second
    /// space's own reading of its sealed files (SpaceMedia).
    static func isPicture(at path: String) -> Bool {
        return pictureType(at: path) != nil
    }

    /// KHANDAQ (MED-29, 27.12.2026): the type of the picture the file at `path` holds by its header, read as
    /// isPicture(at:) reads it; nil for a file that is no picture. Save to phone names such a file by it
    /// (MediaAlbumActions.savedName).
    static func pictureType(at path: String) -> String? {
        let options = [kCGImageSourceShouldCache: false] as CFDictionary
        return pictureType(of: SpaceMedia.imageSource(path, options: options))
    }

    /// KHANDAQ (MED-29, 27.12.2026): isPicture(at:) that reads a sealed file of the open second space by the first
    /// chunk of its bytes alone, never whole (SpaceMedia.headImageSource). The viewer's list asks it of every such
    /// file of a chat at once on the main thread (FilePreviewControllerDataSource), where a large one read whole in
    /// memory would hold the screen.
    static func isPictureByItsHead(at path: String) -> Bool {
        let options = [kCGImageSourceShouldCache: false] as CFDictionary
        return pictureType(of: SpaceMedia.headImageSource(path, options: options)) != nil
    }

    /// The type of the picture `source` holds; nil for none.
    private static func pictureType(of source: CGImageSource?) -> String? {
        guard let source = source, CGImageSourceGetCount(source) > 0,
              let type = CGImageSourceGetType(source), UTTypeConformsTo(type, kUTTypeImage) else {
            return nil
        }
        return type as String
    }

    /// The items of `entries` in `tab`, by day, newest first (section 4).
    static func sections(_ entries: [ChatGalleryEntry], tab: ChatGallery.Tab, now: Date,
                         calendar: Calendar) -> [(day: ChatGallery.Section<String>, items: [ChatGalleryEntry])] {
        let inTab = entries.filter { $0.tab == tab }
        var byId: [String: ChatGalleryEntry] = [:]
        for entry in inTab {
            byId[entry.messageId] = entry
        }
        let items = inTab.map {
            ChatGallery.Item(id: $0.messageId, timeMs: Int64(($0.date.timeIntervalSince1970 * 1000).rounded()),
                             albumKey: $0.albumKey, albumIndex: $0.albumIndex)
        }
        return ChatGallery.sections(items, nowMs: Int64((now.timeIntervalSince1970 * 1000).rounded()), calendar: calendar)
            .map { section in (section, section.items.compactMap { byId[$0] }) }
    }
}
