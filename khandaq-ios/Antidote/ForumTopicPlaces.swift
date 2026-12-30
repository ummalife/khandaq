// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33, tools/topics "placed"): what the chat draws, for the place
/// objcTox puts on a row of a group as it stores it (OCTForumTopicPlaces): the file a caption or the line of a forwarded
/// file goes with, as the chat draws them together (MediaAlbum.assemble, ForwardLine.lineOf, the caption of a photo),
/// and the message a reply quotes, as the quote over the reply finds it (ReplyTargetMatcher.find, a picture by the words
/// of its caption), which is never a private one nor one whose author nobody confirmed.
///
/// Whether the author of a row of the history is proved here is what the chat asks the groups of the session
/// (AirGroupTranscript.withholdsAuthor), with the member that relayed the row (DESIGN-ngc-signed-history-sync.md section
/// 13 rule 6). It is asked on the queue of the realm manager, in the write that stores the row, and the groups read the
/// profile's values there: on its own queue the realm manager reads them at once. Without the groups (a profile not
/// open yet) a row of the history is taken as one whose author nobody confirmed.
final class ForumTopicPlacer: NSObject, OCTForumTopicPlacer {
    static let shared = ForumTopicPlacer()

    /// The groups of the session, which the session gives as it starts: our own key in a group, and whether the author
    /// of a row of the history is proved here. nil before a profile is open.
    weak var groups: OCTSubmanagerGroups?

    /// What tells it that the marks of the profile changed.
    private static var marksObserver: NSObjectProtocol?

    /// Set once as the app starts, before a row is stored. KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 33 and
    /// 42): the members hidden here go with it, and again each time the marks of the profile change, on the main thread
    /// where they change: as they are read when a profile opens (AirLocalStore attach) and as a member is hidden or shown
    /// again. Log out and a switch of spaces give them again once the marks are let go of (giveHiddenMembers).
    static func install() {
        OCTForumTopicPlaces.placer = shared
        shared.giveHiddenMembers()
        let center = NotificationCenter.default
        marksObserver = center.addObserver(forName: .airLocalStoreDidChange, object: AirLocalStore.shared,
                                           queue: .main) { _ in
            shared.giveHiddenMembers()
        }
    }

    /// The keys of the members hidden here now (AirHiddenMembers.keys), given to objcTox as one set it keeps, which
    /// nothing changes after: a row of a group is placed by them on the queue of the realm manager, where the marks of
    /// the profile are not read (OCTForumTopicPlaces hiddenAuthorKeys).
    func giveHiddenMembers() {
        OCTForumTopicPlaces.hiddenAuthorKeys = Set(AirHiddenMembers.keys())
    }

    func file(ofText text: OCTMessageAbstract, amongLatest latest: [OCTMessageAbstract],
              in chat: OCTChat) -> OCTMessageAbstract? {
        let shown = ForumTopicShownRows(latest, adding: text, withheld: withheld(in: chat))
        guard let at = shown.added, let file = shown.file(ofTextAt: at) else {
            return nil
        }
        return shown.rows[file]
    }

    func quotedTimeMs(ofText text: String?) -> Int64 {
        return Self.head(of: text)?.sortTimestampMs ?? 0
    }

    func message(quotedBy reply: OCTMessageAbstract, amongDated dated: [OCTMessageAbstract],
                 in chat: OCTChat) -> OCTMessageAbstract? {
        guard let head = Self.head(of: reply.messageText?.text) else {
            return nil
        }
        // As the line over a quote reads them (ReplyTargetMatcher.messagesNear): by the times the quote dates a message
        // by, the reply aside.
        let near = dated.filter { message in
            !message.isInvalidated && message.uniqueIdentifier != reply.uniqueIdentifier
                && ReplyTargetMatcher.isNear(message, head.sortTimestampMs)
        }
        guard !near.isEmpty else {
            return nil
        }
        let withheld = self.withheld(in: chat)
        let shown = ForumTopicShownRows(near, adding: nil, withheld: withheld)
        let authors = ReplyTargetMatcher.Authors.group(ownTail: ownTail(in: chat))
        let rows: [ReplyTargetMatcher.Row?] = shown.rows.indices.map { index in
            // A picture says the words of the caption the chat shows under it (ChatGroupController.captionShown).
            let caption = shown.caption(ofFileAt: index).map { shown.rows[$0] }
            return ReplyTargetMatcher.pictureRow(shown.rows[index], authors: authors, captionOf: { _ in caption })
        }
        guard let found = ReplyTargetMatcher.find(rows, meta: head) else {
            return nil
        }
        // As the line over the quote finds it (ReplyHeads.target): the message the head finds, then never a private
        // one, nor one whose author nobody confirmed.
        let message = shown.rows[found]
        return message.groupPrivateMessage || withheld(message) ? nil : message
    }

    /// The head of the reply `text`, when it names a time: a legacy quote and a head without one name no message here.
    private static func head(of text: String?) -> MessageReplyHelper.ReplyMeta? {
        guard let head = MessageReplyHelper.parse(text).reply, !head.legacyQuote, head.sortTimestampMs > 0 else {
            return nil
        }
        return head
    }

    /// Whether a row of `chat` names nobody where it would name a member (AirGroupTranscript.withholdsAuthor).
    private func withheld(in chat: OCTChat) -> (OCTMessageAbstract) -> Bool {
        guard let groups = groups else {
            return { $0.groupHistorySync }
        }
        return { AirGroupTranscript.withholdsAuthor(of: $0, in: chat, groups: groups) }
    }

    /// The tail of our key in the group, as a reply's head names us; nil while it is not known.
    private func ownTail(in chat: OCTChat) -> String? {
        guard let key = groups?.groupSelfPublicKey(for: chat), !key.isEmpty else {
            return nil
        }
        return MessageReplyHelper.pubkeyTail(key)
    }
}

/// Rows of a group as the chat draws them together, in its order: by sortTimestamp, then dateInterval (OCTMessageAbstract
/// chatOrderSortDescriptorsAscending:), a row being stored after the rows of its time, as it comes after them. Albums by
/// MediaAlbum.assemble, the lines of forwarded files by ForwardLine, the caption of a photo or a video by the rule of
/// ChatGroupController.isCaption, whether the bytes of a picture are here or not aside, as the reference has it.
private struct ForumTopicShownRows {
    let rows: [OCTMessageAbstract]
    /// Where the row being stored stands among them; nil when none is.
    let added: Int?
    private let withheld: (OCTMessageAbstract) -> Bool
    private let lines: [ForwardLine.Row?]
    /// The file whose line each row is, by the index of the line.
    private let fileOfLine: [Int: Int]
    private let assembly: MediaAlbum.Assembly

    init(_ given: [OCTMessageAbstract], adding text: OCTMessageAbstract?,
         withheld ask: @escaping (OCTMessageAbstract) -> Bool) {
        let addedId = text?.uniqueIdentifier
        var ordered = given.enumerated()
            .filter { !$0.element.isInvalidated && $0.element.uniqueIdentifier != addedId }
            .sorted { first, second in
                let one = (first.element.sortTimestamp, first.element.dateInterval)
                let other = (second.element.sortTimestamp, second.element.dateInterval)
                return one != other ? one < other : first.offset < second.offset
            }
            .map { $0.element }
        var added: Int?
        if let text = text {
            let key = (text.sortTimestamp, text.dateInterval)
            var at = ordered.count
            while at > 0, (ordered[at - 1].sortTimestamp, ordered[at - 1].dateInterval) > key {
                at -= 1
            }
            ordered.insert(text, at: at)
            added = at
        }
        rows = ordered
        self.added = added

        // Each row is asked once: a row of the history is asked through the groups of the session.
        var known: [String: Bool] = [:]
        for row in ordered {
            known[row.uniqueIdentifier] = ask(row)
        }
        let withheld: (OCTMessageAbstract) -> Bool = { known[$0.uniqueIdentifier] ?? ask($0) }
        self.withheld = withheld

        let lines: [ForwardLine.Row?] = ordered.map { ForwardLineLog.row(of: $0, isGroup: true, withheld: withheld) }
        var fileOfLine: [Int: Int] = [:]
        for (file, line) in ForwardLine.linesOf(lines, isGroup: true).enumerated() {
            if let line = line, fileOfLine[line] == nil {
                fileOfLine[line] = file
            }
        }
        self.lines = lines
        self.fileOfLine = fileOfLine

        // Nothing of an album moves here: a grid of the items that are here alone, as the reference draws an album.
        let motion = MediaAlbumMotion()
        let albumRows = ordered.enumerated().map { index, row in
            MediaAlbumLog.row(of: row, n: index, isGroup: true, motion: motion, withheld: withheld)
        }
        assembly = MediaAlbum.assemble(personChat: false, nowMs: motion.now(), rows: albumRows)
    }

    /// The file whose caption or line the text at `at` is: the forwarded file whose line it is, the album whose caption
    /// it is (by the row of its earliest item, which draws it), else the photo or the video right before it; nil for
    /// none.
    func file(ofTextAt at: Int) -> Int? {
        if let file = fileOfLine[at] {
            return file
        }
        if let grid = assembly.grids.first(where: { $0.caption == at }) {
            return grid.anchor
        }
        if at > 0, isCaption(at, ofFileAt: at - 1) {
            return at - 1
        }
        return nil
    }

    /// The caption the chat shows under the picture at `index`: its album's under any item of an album, the line of a
    /// forwarded photo or video with words, else the text right after it that is its caption; nil for none.
    func caption(ofFileAt index: Int) -> Int? {
        guard rows[index].messageFile != nil else {
            return nil
        }
        if let grid = grid(of: index) {
            return grid.caption
        }
        if let line = ForwardLine.lineOf(lines, at: index, isGroup: true) {
            return isPictureLine(line, ofFileAt: index) ? line : nil
        }
        let next = index + 1
        return next < rows.count && isCaption(next, ofFileAt: index) ? next : nil
    }

    /// The grid that draws the row at `index`: as an item, a copy of one or its caption.
    private func grid(of index: Int) -> MediaAlbum.Grid? {
        return assembly.grids.first { grid in
            grid.anchor == index || grid.items.contains(index) || grid.copies.contains(index) || grid.caption == index
        }
    }

    /// Whether the text at `textAt` is the caption of the file at `fileAt`, the row before it (ChatGroupController
    /// isCaption): a photo or a video, no circle, of no album the chat draws; the words of its author, 0 to 5 s after
    /// it, said to all, no place, not forwarded. A file forwarded with its line takes that line alone.
    /// KHANDAQ (28.12.2026): a picture as the log draws one, by its name and its type alone
    /// (ChatFileMediaLoader.drawnKind), as Android takes one by the type its name gives
    /// (ChatCaptionHelper.draws_as_group_caption); the lists of names of a push (VideoMessage.kindOfName) left a .3gpp,
    /// an .mpg, a .tiff or a .bmp out. No byte of it is read: this is asked on the queue of the realm manager, in the
    /// write that stores a row.
    private func isCaption(_ textAt: Int, ofFileAt fileAt: Int) -> Bool {
        let file = rows[fileAt]
        let caption = rows[textAt]
        guard let messageFile = file.messageFile, let name = messageFile.fileName,
              ChatFileMediaLoader.drawnKind(uti: ChatFileMediaLoader.inferredUTI(for: messageFile), fileName: name,
                                            filePath: nil) != nil,
              !VideoMessage.isCircle(file, isGroup: true),
              grid(of: fileAt) == nil, grid(of: textAt) == nil else {
            return false
        }
        if ForwardLine.saysALineFollows(messageFile.groupMsgIdHashHex) {
            return fileOfLine[textAt] == fileAt && isPictureLine(textAt, ofFileAt: fileAt)
        }
        // The line of another file is no caption.
        if fileOfLine[textAt] != nil {
            return false
        }
        // Set on a text of ours alone, as it goes out (markMessageAsCaption:): its photo is ours.
        if caption.isCaption {
            return isByTheAuthor(of: file, caption: caption)
        }
        guard caption.messageFile == nil, !caption.groupSystemMessage,
              !caption.groupPrivateMessage, let text = caption.messageText?.text, !text.isEmpty,
              caption.isOutgoing() == file.isOutgoing(),
              LocationMessage.parse(GroupMentionHelper.parse(text).bodyText) == nil,
              ForwardHeaders.parse(MessageReplyHelper.plainBody(for: caption) ?? text) == nil else {
            return false
        }
        let delta = caption.dateInterval - file.dateInterval
        return delta >= 0 && delta <= Double(MediaAlbum.captionWindowMs) / 1000 && isByTheAuthor(of: file, caption: caption)
    }

    /// Whether the author of `file` wrote `caption`, and nothing leaves that author unconfirmed (MediaAlbumLog
    /// captionAuthor). KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): a row of a caption that came in the fields of `file`
    /// goes by it as it does once stored (BeginCaptionRows.file): it is placed in the write that stores it, before it
    /// finds its file by itself.
    private func isByTheAuthor(of file: OCTMessageAbstract, caption: OCTMessageAbstract) -> Bool {
        guard let author = MediaAlbumLog.captionAuthor(of: file, withheld: withheld) else {
            return false
        }
        let fileId = file.uniqueIdentifier ?? ""
        let ofFile = !fileId.isEmpty && BeginCaptionRows.isRow(caption) && caption.beginCaptionOf == fileId ? file : nil
        return MediaAlbumLog.captionAuthor(of: caption, withheld: withheld, file: ofFile) == author
    }

    /// Whether the text at `lineAt` is the line of the forwarded photo or video at `fileAt` with words, which stand
    /// under it as its caption (ChatGroupController.isPictureLine).
    private func isPictureLine(_ lineAt: Int, ofFileAt fileAt: Int) -> Bool {
        let file = rows[fileAt]
        let line = rows[lineAt]
        guard let name = file.messageFile?.fileName, !VideoMessage.isCircle(file, isGroup: true),
              [VideoMessage.Kind.photo, .video].contains(VideoMessage.kindOfName(name)),
              let text = MessageReplyHelper.plainBody(for: line) ?? line.messageText?.text,
              let words = ForwardHeaders.parseLine(text)?.words else {
            return false
        }
        return !words.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
}
