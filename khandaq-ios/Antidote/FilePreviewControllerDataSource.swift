// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import QuickLook

private class FilePreviewItem: NSObject, QLPreviewItem {
    @objc var previewItemURL: URL?
    @objc var previewItemTitle: String?

    init(url: URL?, title: String?) {
        self.previewItemURL = url
        self.previewItemTitle = title
    }
}

/// The files of a conversation for QuickLook and the media gallery.
///
/// KHANDAQ (0.2.57, SPEC-community item 6): they are taken once, when the preview opens, and never read again
/// from the conversation. QuickLook asked the live entries for an item by its number while it was open: a file
/// that came meanwhile, one of Khandaq Community waiting for Accept among them, moved every number by one, and a
/// swipe showed it, or the file next to the one tapped; an entry deleted meanwhile crashed the app.
class FilePreviewControllerDataSource: NSObject , QuickLookPreviewControllerDataSource {
    weak var previewController: QuickLookPreviewController?

    /// A file of the conversation as it was when the preview opened.
    private struct Entry {
        let messageId: String
        let url: URL
        let title: String?
        let isVideo: Bool
        /// On the disk, and an image or a video: the gallery shows it.
        let isMedia: Bool
        let isOutgoing: Bool
        let date: TimeInterval
        /// KHANDAQ (task 14): ours, and it failed (OCTMessageAbstract.isFailedOutgoingFile): the viewer sends it again.
        let failed: Bool
        /// KHANDAQ (media albums): its place in its album.
        var album: GalleryAlbumPlace? = nil
        /// KHANDAQ (inbox #137): a picture this device got as a preview when it joined the group.
        var previewOnly = false
    }

    private let entries: [Entry]
    private let friendName: String
    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.4): the chat's Send again of a row of ours, by its id; the viewer offers
    /// it on the items of ours that failed. Nil: the viewer has no Send again.
    var sendAgainHandle: ((String) -> Void)?

    /// `excludingMessageIds`: entries whose files are not to be shown, as those of Khandaq Community that wait
    /// for Accept (KhandaqCommunity.heldMessageIds). `albums`: the albums of the conversation, whose items the viewer
    /// shows one after another in their order, and whose copies it leaves out (DESIGN-media-albums.md 5.5).
    /// `previewOnly` (inbox #137): whether a message is a picture a new member got as a preview, which the viewer says.
    init(chat: OCTChat, submanagerObjects: OCTSubmanagerObjects, excludingMessageIds: [String] = [],
         albums: MediaAlbumLog = .empty, previewOnly: (OCTMessageAbstract) -> Bool = { _ in false }) {
        var subpredicates: [NSPredicate] = [
            // KHANDAQ (GRP-09): not the files of the members hidden here. KHANDAQ (task 31, docs/AUTO-DELETE.md 7.4; the
            // audit of MSG-34, 2k): nor a file past its end, before the sweep takes it.
            AutoDeleteSweeper.shown(AirHiddenMembers.shown(NSPredicate(format: "chatUniqueIdentifier == %@ AND messageFile != nil",
                                                                       chat.uniqueIdentifier))),

            NSCompoundPredicate(orPredicateWithSubpredicates: [
                NSPredicate(format: "messageFile.fileType == \(OCTMessageFileType.ready.rawValue)"),
                NSPredicate(format: "senderUniqueIdentifier == nil AND messageFile.fileType == \(OCTMessageFileType.canceled.rawValue)"),
            ]),
        ]
        if !excludingMessageIds.isEmpty {
            subpredicates.append(NSPredicate(format: "NOT (uniqueIdentifier IN %@)", excludingMessageIds))
        }
        let predicate = NSCompoundPredicate(andPredicateWithSubpredicates: subpredicates)

        // KHANDAQ (0.2.56): in the conversation's order (OCTMessageAbstract.chatOrderSortDescriptors).
        let messages = submanagerObjects.messages(predicate: predicate)
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: true))

        var entries: [Entry] = []
        for index in 0..<messages.count {
            // An entry without a path has nothing to show.
            guard let message = messages.object(at: index), !message.isInvalidated,
                  let messageId = message.uniqueIdentifier,
                  let file = message.messageFile,
                  let path = file.filePath(), !path.isEmpty else {
                continue
            }
            let url = URL(fileURLWithPath: path)
            // KHANDAQ (#204-C): the custom gallery can only render image/video. A non-media file (PDF, doc,
            // archive…) landed in it as a black page and was un-openable. Classify by extension so galleryItems
            // and the tapped-index mapping stay consistent.
            // KHANDAQ (names, docs/NAMES.md §8): typed and titled by the display-safe name.
            let name = NameDisplay.text(file.fileName) ?? url.lastPathComponent
            // KHANDAQ (28.12.2026, MED-04): a video is what the log draws as one (inlineMediaSize), by the one rule of
            // ChatFileMediaLoader.drawnKind: a sound and a voice note none, then a photo, then a video by the type the
            // file kept or its name's and the log's list of names; the gallery of the chat takes it so too. The
            // viewer's own eight names took an .mpg, a .qt or a film kept under another name for a file, which then
            // opened in QuickLook, and an .mp4 kept as MPEG-4 audio for a video.
            let isVideo = ChatFileMediaLoader.drawnKind(uti: ChatFileMediaLoader.inferredUTI(for: file),
                                                        fileName: file.fileName, filePath: path) == .video
            // KHANDAQ (MED-29, 27.12.2026, docs/CHAT-GALLERY.md section 10): and a picture named without a known
            // extension, by its bytes once they are here, as the log draws it and the menu takes it; only a file
            // whose name gives no type is read, a sealed one of the second space by its head alone
            // (isPictureByItsBytes).
            let isMedia = (isVideo || FilePreviewControllerDataSource.isImageFile(name)
                           || FilePreviewControllerDataSource.isPictureByItsBytes(message, file))
                && FileManager.default.fileExists(atPath: path)
            entries.append(Entry(messageId: messageId,
                                 url: url,
                                 title: NameDisplay.text(file.fileName),
                                 isVideo: isVideo,
                                 isMedia: isMedia,
                                 isOutgoing: message.isOutgoing(),
                                 date: message.dateInterval,
                                 failed: message.isFailedOutgoingFile,
                                 previewOnly: !isVideo && isMedia && previewOnly(message)))
        }
        self.entries = albums.isEmpty ? entries : FilePreviewControllerDataSource.gathered(entries, albums: albums)
        self.friendName = (chat.friends.lastObject() as? OCTFriend)?.displayName ?? ""

        super.init()
    }

    /// The items of each album together, in the album's order, where the first of them stood; its copies out.
    private static func gathered(_ entries: [Entry], albums: MediaAlbumLog) -> [Entry] {
        var members: [String: [(n: Int, entry: Entry)]] = [:]
        var anchorOf: [String: String] = [:]
        var copies = Set<String>()
        for entry in entries {
            guard let album = albums.album(containingRowWithId: entry.messageId),
                  let anchorId = album.anchor.isInvalidated ? nil : album.anchor.uniqueIdentifier else {
                continue
            }
            guard let n = album.items.firstIndex(where: { item in
                item.map { !$0.isInvalidated && $0.uniqueIdentifier == entry.messageId } ?? false
            }) else {
                copies.insert(entry.messageId)
                continue
            }
            members[anchorId, default: []].append((n, entry))
            anchorOf[entry.messageId] = anchorId
        }
        var placed = Set<String>()
        var result: [Entry] = []
        for entry in entries where !copies.contains(entry.messageId) {
            guard let anchorId = anchorOf[entry.messageId] else {
                result.append(entry)
                continue
            }
            guard placed.insert(anchorId).inserted, let album = albums.album(containingRowWithId: entry.messageId) else {
                continue
            }
            let ordered = (members[anchorId] ?? []).sorted { $0.n < $1.n }.map { $0.entry }
            let media = ordered.filter { $0.isMedia }.count
            var place = 0
            for var member in ordered {
                if member.isMedia {
                    place += 1
                    member.album = GalleryAlbumPlace(place: place, count: media, caption: album.captionText)
                }
                result.append(member)
            }
        }
        return result
    }

    /// The number of the entry's file among the files, or nil when it is not one of them.
    func indexOfMessage(_ message: OCTMessageAbstract) -> Int? {
        guard !message.isInvalidated, let messageId = message.uniqueIdentifier else {
            return nil
        }
        return entries.firstIndex { $0.messageId == messageId }
    }

    static func isImageFile(_ name: String) -> Bool {
        let ext = (name as NSString).pathExtension.lowercased()
        // KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): an AVIF where the device decodes it (LargeFileRules).
        if ext == LargeFileRules.avif {
            return LargeFileRules.decodesAVIF
        }
        return ["jpg", "jpeg", "png", "gif", "heic", "heif", "webp", "bmp", "tiff", "tif"].contains(ext)
    }

    /// KHANDAQ (MED-29, 27.12.2026): whether the viewer shows the file of `message` as a picture by its bytes, by
    /// the rule of the menu (ChatMessageMenu.isPictureByItsBytes), a sealed file of the open second space read by
    /// the first chunk of its bytes alone (ChatGalleryReading.isPictureByItsHead).
    static func isPictureByItsBytes(_ message: OCTMessageAbstract, _ file: OCTMessageFile) -> Bool {
        return ChatMessageMenu.isPictureByItsBytes(message, type: ChatFileMediaLoader.inferredUTI(for: file),
                                                   isPicture: ChatGalleryReading.isPictureByItsHead(at:))
    }

    // Map a tapped index (into the files, as indexOfMessage gives it) to its position inside the media-only
    // gallery list. Returns nil when the tapped message is NOT media → caller routes it to QuickLook (which
    // previews everything, PDFs included) instead of the gallery.
    func galleryStartIndex(forMessageIndex index: Int) -> Int? {
        guard entries.indices.contains(index), entries[index].isMedia else {
            return nil
        }
        return entries[..<index].filter { $0.isMedia }.count
    }

    // KHANDAQ (Figma): items for the custom media gallery (image/video only).
    func galleryItems(myName: String) -> [GalleryItem] {
        return entries.filter { $0.isMedia }.map { entry -> GalleryItem in
            var item = GalleryItem(url: entry.url,
                                   isVideo: entry.isVideo,
                                   // KHANDAQ (names, docs/NAMES.md §8): our own name cleaned as the contact's is, whoever opens the viewer.
                                   senderName: entry.isOutgoing ? NameDisplay.clean(myName) : friendName,
                                   date: Date(timeIntervalSince1970: entry.date),
                                   album: entry.album,
                                   previewOnlyNote: entry.previewOnly ? AirNewMemberHistory.previewOnly : nil)
            // KHANDAQ (task 31): the row it shows, so that the viewer closes when it goes at its end.
            item.messageId = entry.messageId
            // KHANDAQ (task 14): Send again on an item of ours that failed.
            if entry.failed, let handle = sendAgainHandle {
                let messageId = entry.messageId
                item.sendAgain = { handle(messageId) }
            }
            return item
        }
    }
}

extension FilePreviewControllerDataSource: QLPreviewControllerDataSource {
    func numberOfPreviewItems(in controller: QLPreviewController) -> Int {
        return entries.count
    }

    func previewController(_ controller: QLPreviewController, previewItemAt index: Int) -> QLPreviewItem {
        guard entries.indices.contains(index) else {
            return FilePreviewItem(url: nil, title: nil)
        }
        let entry = entries[index]
        // KHANDAQ (task 18, I8; DESIGN-spaces.md F12): a file of the open second space opens from a copy made now and
        // removed with this viewer.
        let url = SpaceMedia.openCopy(entry.url.path, holder: controller).map { URL(fileURLWithPath: $0) }
        return FilePreviewItem(url: url, title: entry.title)
    }
}
