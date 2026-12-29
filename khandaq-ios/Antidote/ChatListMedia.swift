// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): what the line under a chat's name says of a photo, a video, a
/// voice message or an album it shows: the glyph of its kind, what it is ("Photo", "Album: 5 photos"), and the words of
/// the caption the conversation shows with it as one message, which the line shows in their place, whichever of the two
/// is the last (rules 9 to 11). The caption is found as the conversation finds it (isCaption of ChatPrivateController
/// and of ChatGroupController, MediaAlbumLog, ForwardLineLog), among the rows its log shows around the message. A
/// picture is known by the name of its file, as the line names it (ChatListContent.fileLine), not by its bytes.
struct ChatListMedia {
    /// The kit's glyph of the kind (design/system/icons), by its name there.
    enum Glyph: String {
        case image
        case video
        case mic
        case images
    }

    let glyph: Glyph
    /// What the message is, in the language of the app: "Photo", "Video", "Voice message", "Album: 5 photos".
    let kind: String
    /// The row the conversation shows as the caption of the picture or of the album; nil for none.
    let caption: OCTMessageAbstract?
    /// The words of the caption as the line shows the words of a text (rules 1 to 4); nil for none, and for a caption
    /// with no words, whose picture says what it is (rule 3).
    let words: String?

    /// What the line shows after the glyph.
    var text: String {
        return words ?? kind
    }

    /// What a screen reader hears before the words, as a label and what it labels (rule 12); nil when the line says only
    /// what the message is.
    var spokenKind: String? {
        return words == nil ? nil : kind
    }

    /// The line of `message`, the newest message the row of `chat` (or of a place of its group) shows, when it is a
    /// photo, a video, a voice message, a row of an album, or the caption of a picture; nil for any other message, whose
    /// line is its own (ChatListContent.line). `groups` tells whether somebody confirmed the author of a row of a group
    /// (AirGroupTranscript.withholdsAuthor); without it, no row the history brought goes with another as its caption.
    static func of(_ message: OCTMessageAbstract, in chat: OCTChat, groups: OCTSubmanagerGroups?) -> ChatListMedia? {
        return found(for: message, in: chat, groups: groups)?.media
    }

    /// The glyph of a file by its name, as the line names the file (ChatListContent.fileLine); nil for any other file.
    static func glyph(ofFileNamed name: String?) -> Glyph? {
        switch PushPreview.Kind(rawValue: OCTPushPreview.kind(forFileName: name)) {
            case .photo?:
                return .image
            case .video?:
                return .video
            case .voice?:
                return .mic
            default:
                return nil
        }
    }

    /// What a message of `glyph` is, in the language of the app; `album` the shape of an album.
    static func kind(of glyph: Glyph, album: MediaAlbum.Tag?) -> String {
        switch glyph {
            case .image:
                return String(localized: "media_label_photo")
            case .video:
                return String(localized: "media_label_video")
            case .mic:
                return String(localized: "voice_message_label")
            case .images:
                guard let album = album else {
                    return String(localized: "media_label_photo")
                }
                return MediaAlbum.title(count: album.count, videos: album.videos)
        }
    }

    // MARK: - The glyph in a row

    /// The mark of the glyph a line opens with, by the kit's name of it (Glyph).
    static let glyphKey = NSAttributedString.Key("KQChatListGlyph")

    /// KHANDAQ (inbox #256, rule 9): the glyph as a row draws it before the words: the kit's icon at its small size
    /// (icon-small) in `ink`, the second ink of the row's appearance (ink(for:)) whatever the colour of the words,
    /// centred on the letters of `font`; then a space in `font` and `color`. It is marked with its name (glyphKey).
    /// The row cuts its words at their end, never the glyph; the glyph says nothing to a screen reader, the row says
    /// what the message is (rule 12).
    static func drawn(_ glyph: Glyph, font: UIFont, color: UIColor, ink: UIColor) -> NSAttributedString {
        let side = KQSize.iconSmall
        let attachment = NSTextAttachment()
        attachment.image = AirIcon.image(glyph.rawValue, side: side)?.withTintColor(ink, renderingMode: .alwaysOriginal)
        attachment.bounds = CGRect(x: 0, y: ((font.capHeight - side) / 2).rounded(), width: side, height: side)
        let text = NSMutableAttributedString(attachment: attachment)
        text.addAttributes([.font: font, ChatListMedia.glyphKey: glyph.rawValue],
                           range: NSRange(location: 0, length: text.length))
        text.append(NSAttributedString(string: " ", attributes: [.font: font, .foregroundColor: color]))
        return text
    }

    /// The second ink as a row of `traits` shows it: a picture holds the colour it was drawn in, so the row draws its
    /// glyph anew when its appearance changes.
    static func ink(for traits: UITraitCollection?) -> UIColor {
        guard let traits = traits else {
            return KQColor.ink2
        }
        return KQColor.ink2.resolvedColor(with: traits)
    }

    // MARK: - Finding the caption

    /// What was found of a message: its glyph, the shape of its album, and its caption. The words and what the message
    /// is are read when the line is made, in the language of the app and with the caption's words of now.
    private struct Found {
        let glyph: Glyph
        let album: MediaAlbum.Tag?
        let caption: OCTMessageAbstract?

        var media: ChatListMedia {
            let words = caption.flatMap { $0.isInvalidated ? nil : ChatListContent.textWords(of: $0) }
            return ChatListMedia(glyph: glyph, kind: ChatListMedia.kind(of: glyph, album: album), caption: caption,
                                 words: words)
        }
    }

    /// What a search of the rows was made of, beside the message: how many rows its chat holds, the place of its group
    /// it stands in, the members hidden here, the lines of the groups shown or not, and whether the authors of a group
    /// were told.
    private struct Stamp: Equatable {
        let message: String
        let rows: UInt
        let place: ForumTopicPlace
        let hidden: [String]
        let showsLines: Bool
        let toldAuthors: Bool
    }

    private struct Kept {
        let stamp: Stamp
        /// Until when, in ms since 1970, it holds whatever no count tells of.
        let holdsUntilMs: Int64
        let found: Found?
    }

    /// The searches kept from one build of a list to the next, by the chat and the place of its message: a build read
    /// the rows around the last message of every chat. A search is made anew when its message, the rows of its chat or
    /// what else it was made of change (Stamp), and when what no count tells of may have changed (holdsUntilMs): a row
    /// past its end, an album that turns quiet, in a group an author confirmed later or a row put in a topic. Main
    /// thread; elsewhere every search is made anew.
    private static var kept: [String: Kept] = [:]
    /// The most searches kept; past them all go.
    private static let keptAtMost = 1_000
    /// How long a search holds what may change with no new row, in ms.
    static let keptForMs: Int64 = 60_000

    /// Lets every kept search go (the tests).
    static func forgetAll() {
        kept.removeAll()
    }

    /// How many searches of the rows the main thread made since the app started: what the builds of a list cost (the
    /// tests).
    private(set) static var searches = 0

    /// The while of a caption, in seconds (MediaAlbum.captionWindowMs).
    private static let captionWhile = TimeInterval(MediaAlbum.captionWindowMs) / 1000
    /// How far around the message the rows are read, in seconds of the chat's order: a caption stands within the while
    /// of a caption of its picture, a person's late one within twice that, and a row of an album is read by its album.
    private static let around: TimeInterval = 30

    private static func found(for message: OCTMessageAbstract, in chat: OCTChat, groups: OCTSubmanagerGroups?) -> Found? {
        guard !message.isInvalidated, !chat.isInvalidated, !message.groupSystemMessage,
              !ForumTopicScreens.isEventLine(message), message.messageCall == nil else {
            return nil
        }
        let isGroup = chat.isGroup
        // What a file is with no row around it read.
        var alone: Found?
        if let file = message.messageFile {
            // A video message has no glyph (rule 9).
            guard !VideoMessage.isCircle(message, isGroup: isGroup) else {
                return nil
            }
            let named = ChatListMedia.glyph(ofFileNamed: file.fileName)
            let id = isGroup ? file.groupMsgIdHashHex : file.fileIdHex
            if MediaAlbum.readTag(id, at: .file) == nil {
                guard let named = named else {
                    return nil
                }
                // A voice message has no caption, and the line of a file forwarded with its line is the forward's own
                // (section 7).
                if named == .mic || ForwardLine.saysALineFollows(id) {
                    return Found(glyph: named, album: nil, caption: nil)
                }
            }
            alone = named.map { Found(glyph: $0, album: nil, caption: nil) }
        }
        else if !mayBeACaption(message, isGroup: isGroup) {
            return nil
        }
        guard let realm = message.realm, let chatId = chat.uniqueIdentifier, let messageId = message.uniqueIdentifier else {
            return alone
        }
        let place = isGroup
            ? ForumTopicNotify.place(of: message, hasTopics: ForumTopicScreens.hasTopics(chat, groups: groups))
            : ForumTopicPlace.group
        let stamp = Stamp(message: messageId,
                          rows: OCTMessageAbstract.objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@", chatId)).count,
                          place: place,
                          hidden: isGroup ? AirHiddenMembers.keys() : [],
                          showsLines: isGroup && UserDefaultsManager().groupShowSystemMessages,
                          toldAuthors: groups != nil)
        let key = place.viewKey(chatId)
        let nowMs = Int64((Date().timeIntervalSince1970 * 1000).rounded())
        let keeps = Thread.isMainThread
        if keeps, let entry = kept[key], entry.stamp == stamp, nowMs < entry.holdsUntilMs,
           entry.found?.caption?.isInvalidated != true {
            return entry.found
        }
        let searched = search(message, in: chat, realm: realm, stamp: stamp, alone: alone, groups: groups, nowMs: nowMs)
        if keeps {
            searches += 1
            if kept.count >= keptAtMost {
                kept.removeAll()
            }
            kept[key] = Kept(stamp: stamp, holdsUntilMs: searched.holdsUntilMs, found: searched.found)
        }
        return searched.found
    }

    /// Whether the text `message` may be the caption of a picture or of an album by what it is alone, before any row
    /// around it is read, as isCaption of the conversation and MediaAlbumLog.isPlainText take one.
    private static func mayBeACaption(_ message: OCTMessageAbstract, isGroup: Bool) -> Bool {
        guard let text = message.messageText?.text, !text.isEmpty else {
            return false
        }
        if isGroup {
            return MediaAlbumLog.isPlainText(message) || message.isCaption || Rules.isPlainGroupCaption(message, text: text)
        }
        if MediaAlbum.readTag(message.messageText?.msgv3HashHex, at: .text) != nil {
            return true
        }
        guard !ForwardLine.isLineTag(message.messageText?.msgv3HashHex) else {
            return false
        }
        return message.isCaption || Rules.isPlainPersonCaption(message, text: text)
    }

    /// The search of the rows around `message`, as its conversation reads its log, and until when it holds.
    private static func search(_ message: OCTMessageAbstract, in chat: OCTChat, realm: RLMRealm, stamp: Stamp,
                               alone: Found?, groups: OCTSubmanagerGroups?, nowMs: Int64)
        -> (found: Found?, holdsUntilMs: Int64) {
        let isGroup = chat.isGroup
        let withheld: (OCTMessageAbstract) -> Bool
        if !isGroup {
            withheld = { _ in false }
        }
        else if let groups = groups {
            withheld = { AirGroupTranscript.withholdsAuthor(of: $0, in: chat, groups: groups) }
        }
        else {
            // Nothing tells that somebody confirmed an author.
            withheld = { $0.groupHistorySync }
        }
        let log = logPredicate(of: chat, stamp: stamp, realm: realm)
        let near = NSPredicate(format: "sortTimestamp >= %@ AND sortTimestamp <= %@",
                               NSNumber(value: message.sortTimestamp - around), NSNumber(value: message.sortTimestamp + around))
        let window = Results<OCTMessageAbstract>(results: OCTMessageAbstract.objects(in: realm, with: and(log, near))
            .sortedResults(using: OCTMessageAbstract.chatOrderSortDescriptors(ascending: false)))
        // Oldest first.
        let shown = Array(window.allObjects().reversed()).filter { !$0.isInvalidated }
        var holdsUntilMs = holds(shown, changing: isGroup && (stamp.place != .group || shown.contains { $0.groupHistorySync }),
                                 nowMs: nowMs)
        guard let at = shown.firstIndex(where: { $0.uniqueIdentifier == message.uniqueIdentifier }) else {
            return (alone, holdsUntilMs)
        }
        let albums = albumLog(of: shown, log: log, near: near, isGroup: isGroup, realm: realm, withheld: withheld)
        if let quiet = albums.quietAtMs {
            holdsUntilMs = min(holdsUntilMs, quiet)
        }
        // Rule 11: an item of an album, a second copy of one, or its caption: the album, whichever is the last.
        if let album = albums.album(containing: message) {
            holdsUntilMs = min(holdsUntilMs, holds(album.allRows, changing: false, nowMs: nowMs))
            return (Found(glyph: .images, album: album.grid.shape, caption: album.caption), holdsUntilMs)
        }
        let lines = ForwardLineLog.build(messages: window, isGroup: isGroup, byTime: chat.isSavedMessages, withheld: withheld)
        let rules = Rules(rows: shown, isGroup: isGroup, albums: albums, lines: lines, withheld: withheld)
        // Rule 10: a picture with its caption, whichever of the two is the last.
        if let file = message.messageFile {
            guard let named = ChatListMedia.glyph(ofFileNamed: file.fileName), named != .mic else {
                return (nil, holdsUntilMs)
            }
            return (Found(glyph: named, album: nil, caption: rules.caption(ofPictureAt: at)), holdsUntilMs)
        }
        guard !lines.hides(message), let picture = rules.picture(showing: at),
              let named = ChatListMedia.glyph(ofFileNamed: shown[picture].messageFile?.fileName) else {
            return (nil, holdsUntilMs)
        }
        return (Found(glyph: named, album: nil, caption: message), holdsUntilMs)
    }

    /// Until when what was read of `rows` holds: up to the first end of one of them (AutoDeleteSweeper), and a while
    /// when it is `changing` with no new row.
    private static func holds(_ rows: [OCTMessageAbstract], changing: Bool, nowMs: Int64) -> Int64 {
        var until = changing ? nowMs + keptForMs : Int64.max
        for row in rows where !row.isInvalidated && row.autoDeleteExpires > nowMs {
            until = min(until, row.autoDeleteExpires)
        }
        return until
    }

    /// The rows the conversation of `chat` shows in the place of the stamp: between two people all but those past their
    /// end; in a group, as ChatGroupController.makeMessagesResults reads them, its lines left out unless they are shown,
    /// and the rows of the hidden members and the parts of a whole after its first. The chat is named by LIKE where its
    /// unread count names it so (ChatListContent.namesByLike).
    private static func logPredicate(of chat: OCTChat, stamp: Stamp, realm: RLMRealm) -> NSPredicate {
        let chatId: String = chat.uniqueIdentifier
        let like = ChatListContent.namesByLike(chatId, rows: { Int(stamp.rows) },
                                               table: { Int(OCTMessageAbstract.allObjects(in: realm).count) })
        var log = NSPredicate(format: like ? "chatUniqueIdentifier LIKE %@" : "chatUniqueIdentifier == %@", chatId)
        guard chat.isGroup else {
            return AutoDeleteSweeper.shown(log)
        }
        if !stamp.showsLines {
            log = and(log, NSPredicate(format: "groupSystemMessage == NO OR (groupSystemMessage == YES AND \(AutoDeleteWords.lineFormat))"))
        }
        if let own = stamp.place.logPredicate {
            log = and(log, own)
        }
        return GroupWholeShown.shown(AutoDeleteSweeper.shown(AirHiddenMembers.shown(log, keys: stamp.hidden)))
    }

    /// The albums of the rows `shown` around the message, put together as the conversation puts them (MediaAlbumLog):
    /// with every row of each album they hold an item or a caption of, wherever it stands, and in a group the texts
    /// within the while of a caption after its items.
    private static func albumLog(of shown: [OCTMessageAbstract], log: NSPredicate, near: NSPredicate, isGroup: Bool,
                                 realm: RLMRealm, withheld: (OCTMessageAbstract) -> Bool) -> MediaAlbumLog {
        var albums = Set<String>()
        for row in shown {
            let tag: MediaAlbum.Tag?
            if let file = row.messageFile {
                tag = MediaAlbum.readTag(isGroup ? file.groupMsgIdHashHex : file.fileIdHex, at: .file)
            }
            else {
                tag = isGroup ? nil : MediaAlbum.readTag(row.messageText?.msgv3HashHex, at: .text)
            }
            if let tag = tag {
                albums.insert(tag.album)
            }
        }
        guard !albums.isEmpty else {
            return .empty
        }
        var terms: [NSPredicate] = albums.sorted().map { album in
            let prefix = MediaAlbum.tagPrefixHex + album
            return isGroup
                ? NSPredicate(format: "messageFile.groupMsgIdHashHex BEGINSWITH[c] %@", prefix)
                : NSPredicate(format: "messageFile.fileIdHex BEGINSWITH[c] %@ OR messageText.msgv3HashHex BEGINSWITH[c] %@",
                              prefix, prefix)
        }
        if isGroup {
            // The texts that may be the caption of one, as MediaAlbumLog.build reads them among the rows it is given.
            let items = OCTMessageAbstract.objects(in: realm, with: and(log, NSCompoundPredicate(orPredicateWithSubpredicates: terms)))
            let dates = Results<OCTMessageAbstract>(results: items).allObjects().filter { !$0.isInvalidated }.map { $0.dateInterval }
            if let first = dates.min(), let last = dates.max() {
                terms.append(NSPredicate(format: "messageText != nil AND dateInterval >= %@ AND dateInterval <= %@",
                                         NSNumber(value: first), NSNumber(value: last + captionWhile)))
            }
        }
        terms.append(near)
        let rows = OCTMessageAbstract.objects(in: realm, with: and(log, NSCompoundPredicate(orPredicateWithSubpredicates: terms)))
            .sortedResults(using: OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
        return MediaAlbumLog.build(messages: Results<OCTMessageAbstract>(results: rows), isGroup: isGroup,
                                   nowMs: MediaAlbumMotion.shared.now(), withheld: withheld)
    }

    private static func and(_ first: NSPredicate, _ second: NSPredicate) -> NSPredicate {
        return NSCompoundPredicate(andPredicateWithSubpredicates: [first, second])
    }

    /// Whether `caption` came within the while of a caption after `file`, 0 to 5 s.
    private static func fits(_ caption: OCTMessageAbstract, after file: OCTMessageAbstract) -> Bool {
        let delta = caption.dateInterval - file.dateInterval
        return delta >= 0 && delta <= captionWhile
    }

    /// The conversation's rule of a caption over the rows of its log around a message, oldest first: between two people
    /// that of ChatPrivateController (isCaption, isLateCaption, captionStorageIndex, captionFileStorageIndex), in a group
    /// that of ChatGroupController (isCaption, captionMessage, isMergedCaption). A picture is a photo or a video by its
    /// name where the conversation asks whether it is drawn in its place; a file forwarded with its line takes no other
    /// caption, and the line of a file is the caption of no other.
    private struct Rules {
        let rows: [OCTMessageAbstract]
        let isGroup: Bool
        let albums: MediaAlbumLog
        let lines: ForwardLineLog
        let withheld: (OCTMessageAbstract) -> Bool

        private func row(_ index: Int) -> OCTMessageAbstract? {
            return rows.indices.contains(index) ? rows[index] : nil
        }

        /// The caption of the photo or the video at `index`; nil for none.
        func caption(ofPictureAt index: Int) -> OCTMessageAbstract? {
            return isGroup ? groupCaption(ofPictureAt: index) : personCaption(ofPictureAt: index)
        }

        /// The place of the photo or the video that shows the text at `index` as its caption; nil for none.
        func picture(showing index: Int) -> Int? {
            guard let text = row(index) else {
                return nil
            }
            if isGroup {
                guard hasWords(text), let file = row(index - 1), isPicture(file), groupIsCaption(text, of: file) else {
                    return nil
                }
                return index - 1
            }
            // The older message first, then the newer one the log stood the text over.
            for at in [index - 1, index + 1] where personCaption(ofPictureAt: at)?.uniqueIdentifier == text.uniqueIdentifier {
                return at
            }
            return nil
        }

        /// A photo or a video by its name, no video message, no row of an album the log puts together.
        private func isPicture(_ file: OCTMessageAbstract) -> Bool {
            return isDrawnPicture(file) && !albums.takes(file)
        }

        /// A photo or a video by its name, no video message.
        private func isDrawnPicture(_ file: OCTMessageAbstract) -> Bool {
            guard let messageFile = file.messageFile, !VideoMessage.isCircle(file, isGroup: isGroup),
                  let named = ChatListMedia.glyph(ofFileNamed: messageFile.fileName) else {
                return false
            }
            return named == .image || named == .video
        }

        private func hasWords(_ row: OCTMessageAbstract) -> Bool {
            return row.messageText?.text?.isEmpty == false
        }

        // MARK: Two people

        private func personCaption(ofPictureAt index: Int) -> OCTMessageAbstract? {
            guard let file = row(index), isPicture(file) else {
                return nil
            }
            let after = row(index + 1)
            let before = row(index - 1)
            let forward = after.map { hasWords($0) && personIsCaption($0, of: file) } ?? false
            let late = before.map {
                hasWords($0) && !albums.takes($0) && !lines.hides($0) && isLateCaption($0, of: file)
            } ?? false
            guard forward || late else {
                return nil
            }
            if late, let before = before, !forward || before.dateInterval < (after?.dateInterval ?? 0),
               !mayBeCaption(before, ofPictureAt: index - 2) {
                return before
            }
            return forward ? after : nil
        }

        /// Whether `text` may be the caption of the photo or the video at `index`, the text standing just after it.
        private func mayBeCaption(_ text: OCTMessageAbstract, ofPictureAt index: Int) -> Bool {
            guard let picture = row(index) else {
                return false
            }
            return isDrawnPicture(picture) && personIsCaption(text, of: picture)
        }

        private func personIsCaption(_ caption: OCTMessageAbstract, of file: OCTMessageAbstract) -> Bool {
            if ForwardLine.saysALineFollows(file.messageFile?.fileIdHex) || ForwardLine.isLineTag(caption.messageText?.msgv3HashHex) {
                return false
            }
            guard caption.isOutgoing() == file.isOutgoing() else {
                return false
            }
            if caption.isCaption {
                return true
            }
            guard caption.messageFile == nil, let text = caption.messageText?.text,
                  Rules.isPlainPersonCaption(caption, text: text) else {
                return false
            }
            return ChatListMedia.fits(caption, after: file)
        }

        private func isLateCaption(_ caption: OCTMessageAbstract, of file: OCTMessageAbstract) -> Bool {
            guard !file.isOutgoing(), !caption.isOutgoing(), caption.tssent > 0,
                  caption.dateInterval - caption.tssent <= ChatListMedia.captionWhile,
                  !ForwardLine.saysALineFollows(file.messageFile?.fileIdHex) else {
                return false
            }
            return personIsCaption(caption, of: file)
        }

        /// A text between two people that may be a caption by what it is: no line of the chat, words, no place, not
        /// forwarded.
        static func isPlainPersonCaption(_ caption: OCTMessageAbstract, text: String) -> Bool {
            return !caption.groupSystemMessage && !text.isEmpty && LocationMessage.parse(text) == nil
                && ForwardHeaders.parse(MessageReplyHelper.plainBody(for: caption) ?? text) == nil
        }

        // MARK: A group

        private func groupCaption(ofPictureAt index: Int) -> OCTMessageAbstract? {
            guard let file = row(index), isPicture(file), let caption = row(index + 1), hasWords(caption),
                  groupIsCaption(caption, of: file) else {
                return nil
            }
            return caption
        }

        private func groupIsCaption(_ caption: OCTMessageAbstract, of file: OCTMessageAbstract) -> Bool {
            if ForwardLine.saysALineFollows(file.messageFile?.groupMsgIdHashHex) || lines.hides(caption) {
                return false
            }
            if caption.isCaption {
                return isByTheAuthor(of: file, caption: caption)
            }
            guard caption.messageFile == nil, let text = caption.messageText?.text,
                  caption.isOutgoing() == file.isOutgoing(), Rules.isPlainGroupCaption(caption, text: text) else {
                return false
            }
            return ChatListMedia.fits(caption, after: file) && isByTheAuthor(of: file, caption: caption)
        }

        private func isByTheAuthor(of file: OCTMessageAbstract, caption: OCTMessageAbstract) -> Bool {
            guard let author = MediaAlbumLog.captionAuthor(of: file, withheld: withheld) else {
                return false
            }
            return MediaAlbumLog.captionAuthor(of: caption, withheld: withheld) == author
        }

        /// A text of a group that may be a caption by what it is: no line of the group, to all, words, no place, not
        /// forwarded.
        static func isPlainGroupCaption(_ caption: OCTMessageAbstract, text: String) -> Bool {
            return !ForumTopicScreens.isServiceLine(caption) && !caption.groupPrivateMessage && !text.isEmpty
                && LocationMessage.parse(GroupMentionHelper.parse(text).bodyText) == nil
                && ForwardHeaders.parse(MessageReplyHelper.plainBody(for: caption) ?? text) == nil
        }
    }
}
