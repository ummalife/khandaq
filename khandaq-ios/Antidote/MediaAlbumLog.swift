// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (media albums, DESIGN-media-albums.md 2.6 and 4.2): the albums of one chat's log, read from the stored ids
/// whenever the log changes (MediaAlbum.assemble). Nothing of it is stored. An album is one entry, at the row of its
/// earliest item (its anchor); the rows of its other items, of a second copy of one, and of its caption are hidden the
/// way a merged caption is. Main queue.
final class MediaAlbumLog {
    /// One album as the log draws it.
    struct Album {
        let grid: MediaAlbum.Grid
        /// The row that draws the album.
        let anchor: OCTMessageAbstract
        /// The row of each cell, in index order; nil for an empty cell while the album still moves.
        let cells: [OCTMessageAbstract?]
        /// The rows of the items by index; nil for one not here.
        let items: [OCTMessageAbstract?]
        let copies: [OCTMessageAbstract]
        let caption: OCTMessageAbstract?

        /// What Reply and the reactions of the album take (section 5.1, 5.4): item 0, or the anchor while item 0 is
        /// not here.
        var replyTarget: OCTMessageAbstract {
            return items.first.flatMap { $0 } ?? anchor
        }

        /// Every row of the album: its items, their copies and its caption; what Delete takes (section 5.3).
        var allRows: [OCTMessageAbstract] {
            return items.compactMap { $0 } + copies + (caption.map { [$0] } ?? [])
        }

        /// The items that are here, in index order.
        var itemsHere: [OCTMessageAbstract] {
            return items.compactMap { $0 }
        }

        /// The caption's words, without reply or mention markup; nil for none. KHANDAQ (15.12.2026, inbox #171): those
        /// after the line of an album that came forwarded, whose caption is its line (`lineText`).
        var captionText: String? {
            guard let text = lineText else {
                return nil
            }
            let words = (isForwarded ? ForwardHeaders.parseLine(text)?.words ?? text : text)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            return words.isEmpty ? nil : words
        }

        /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the album came forwarded: its tags say
        /// so (flags bit 1), and its caption is its line, "Forwarded from" and the name, then its words.
        var isForwarded: Bool {
            guard !anchor.isInvalidated, let file = anchor.messageFile else {
                return false
            }
            return ForwardLine.readTag(hex: file.fileIdHex).forwarded
                || ForwardLine.readTag(hex: file.groupMsgIdHashHex).forwarded
        }

        /// The text of the caption without reply or mention markup, the line of a forwarded album whole; nil for none.
        var lineText: String? {
            guard let caption = caption, !caption.isInvalidated else {
                return nil
            }
            let text = MessageReplyHelper.plainBody(for: caption) ?? caption.messageText?.text ?? ""
            return text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : text
        }
    }

    static let empty = MediaAlbumLog(albums: [], hidden: [], quietAtMs: nil, textQueries: 0, newestFileDate: nil)

    /// By the unique identifier of the anchor.
    private let byAnchor: [String: Album]
    /// The anchor of every row an album takes (its items, copies and caption), by the row's unique identifier.
    private let anchorOfRow: [String: String]
    private let hiddenRows: Set<String>
    /// When an album that moves now turns quiet, in ms since 1970; nil for none.
    let quietAtMs: Int64?
    /// What the albums are made of, to tell a change of them from a change of what their rows show.
    let signature: String
    /// How many queries of the texts that may be group captions build made: each reads the whole log.
    let textQueries: Int
    /// KHANDAQ (task 48 A): when the newest file of an album the reading took came (its dateInterval); nil for none. A
    /// text that comes more than MediaAlbum.captionWindowMs after it is the caption of no album (AlbumLogGate).
    let newestFileDate: TimeInterval?

    /// `hidden`: the rows drawn by an album's entry, or hidden as a second copy of an item (MediaAlbum.Assembly.hidden).
    private init(albums: [Album], hidden: Set<String>, quietAtMs: Int64?, textQueries: Int, newestFileDate: TimeInterval?) {
        var byAnchor: [String: Album] = [:]
        var anchorOfRow: [String: String] = [:]
        var signature = ""
        for album in albums {
            guard let anchorId = album.anchor.uniqueIdentifier else {
                continue
            }
            byAnchor[anchorId] = album
            for row in album.allRows {
                guard let id = row.uniqueIdentifier else {
                    continue
                }
                anchorOfRow[id] = anchorId
            }
            let cells = album.cells.map { $0?.uniqueIdentifier ?? "-" }.joined(separator: ",")
            signature += anchorId + ":" + cells + ":" + (album.caption?.uniqueIdentifier ?? "") + ":"
                + album.copies.compactMap { $0.uniqueIdentifier }.joined(separator: ",") + ";"
        }
        self.byAnchor = byAnchor
        self.anchorOfRow = anchorOfRow
        self.hiddenRows = hidden
        self.quietAtMs = quietAtMs
        self.textQueries = textQueries
        self.newestFileDate = newestFileDate
        self.signature = signature + "|" + hidden.sorted().joined(separator: ",")
    }

    var isEmpty: Bool {
        return byAnchor.isEmpty
    }

    /// The album `message` draws; nil for a row that draws none.
    func album(anchoredAt message: OCTMessageAbstract) -> Album? {
        guard !message.isInvalidated, let id = message.uniqueIdentifier else {
            return nil
        }
        return byAnchor[id]
    }

    /// The album `message` is a row of: an item, a copy or the caption; nil for none.
    func album(containing message: OCTMessageAbstract) -> Album? {
        guard !message.isInvalidated, let id = message.uniqueIdentifier, let anchor = anchorOfRow[id] else {
            return nil
        }
        return byAnchor[anchor]
    }

    /// The album the row with `messageId` is a row of; nil for none.
    func album(containingRowWithId messageId: String) -> Album? {
        return anchorOfRow[messageId].flatMap { byAnchor[$0] }
    }

    /// What the entry of `message` stands for when it is picked: every row of the album it draws, or itself.
    func rows(pickedWith message: OCTMessageAbstract) -> [OCTMessageAbstract] {
        return album(anchoredAt: message)?.allRows ?? [message]
    }

    /// Whether the row of `message` is drawn by its album's entry, not by a row of its own.
    func hides(_ message: OCTMessageAbstract) -> Bool {
        guard !message.isInvalidated, let id = message.uniqueIdentifier else {
            return false
        }
        return hiddenRows.contains(id)
    }

    /// Whether `message` is a row of an album the log draws (its anchor or a hidden row).
    func takes(_ message: OCTMessageAbstract) -> Bool {
        guard !message.isInvalidated, let id = message.uniqueIdentifier else {
            return false
        }
        return anchorOfRow[id] != nil
    }

    /// KHANDAQ (16.12.2026, section 5.5): the messages `ids` (by unique identifier) with the rows of each album among
    /// them as one, the id of the row that draws it: what came below counts an album with its caption once.
    func onePerAlbum(_ ids: Set<String>) -> Set<String> {
        return Set(ids.map { anchorOfRow[$0] ?? $0 })
    }

    /// KHANDAQ (16.12.2026, section 5.5): the ids of the rows the row of `message` shows: every row of the album it
    /// draws; none for a row that draws none.
    func rowIds(shownWith message: OCTMessageAbstract) -> [String] {
        guard let album = album(anchoredAt: message) else {
            return []
        }
        return album.allRows.filter { !$0.isInvalidated }.compactMap { $0.uniqueIdentifier }
    }

    // MARK: - Reading the rows

    /// The prefix every tag has in hex: "KQA", version 1.
    static var tagPrefix: String {
        return MediaAlbum.tagPrefixHex
    }

    /// The caption windows one query of the texts reads (build): a query reads the whole log, whatever it asks for.
    static let windowsPerQuery = 100

    /// The albums among `messages`, a chat's log sorted as the log is (newest first). `isGroup` reads the group's ids
    /// and its caption rule; `nowMs` is the moment the empty cells are drawn for; `withheld` says of a row of a group
    /// whether nobody confirmed its author (AirGroupTranscript.withholdsAuthor). `noting` hears each tagged row, with
    /// its unique identifier, as it is read and before the rows are put together, so that what moved is known in the
    /// same reading. `windowsPerQuery`: the tests read one window at a time, as build did before.
    static func build(messages: Results<OCTMessageAbstract>,
                      isGroup: Bool,
                      nowMs: Int64,
                      motion: MediaAlbumMotion = .shared,
                      windowsPerQuery: Int = MediaAlbumLog.windowsPerQuery,
                      withheld: (OCTMessageAbstract) -> Bool,
                      noting: ((OCTMessageAbstract, String) -> Void)? = nil) -> MediaAlbumLog {
        let prefix = tagPrefix
        let tagged: Results<OCTMessageAbstract>
        if isGroup {
            // In any case: an id of a group may come in small letters from another client or an older version.
            tagged = messages.objects(with: NSPredicate(format: "messageFile.groupMsgIdHashHex BEGINSWITH[c] %@", prefix))
        }
        else {
            tagged = messages.objects(with: NSPredicate(format: "messageFile.fileIdHex BEGINSWITH[c] %@ OR messageText.msgv3HashHex BEGINSWITH[c] %@",
                                                        prefix, prefix))
        }
        // Each query is read in one traversal (Results.allObjects): its count and then its rows by index read it twice.
        let taggedRows = tagged.allObjects()
        guard !taggedRows.isEmpty else {
            return .empty
        }

        // Oldest first, as the log reads them.
        var picked: [OCTMessageAbstract] = []
        var seen = Set<String>()
        for message in taggedRows.reversed() {
            guard !message.isInvalidated, let id = message.uniqueIdentifier else {
                continue
            }
            if seen.insert(id).inserted {
                picked.append(message)
            }
            noting?(message, id)
        }
        let newestFileDate = picked.lazy.filter { $0.messageFile != nil }.map { $0.dateInterval }.max()

        var textQueries = 0
        if isGroup {
            // A group caption has no tag: the texts that come within 5 s after an album's file are what may be one, read
            // in one query for up to windowsPerQuery windows.
            var windows: [(from: TimeInterval, to: TimeInterval)] = []
            for message in picked where message.messageFile != nil {
                windows.append((message.dateInterval, message.dateInterval + TimeInterval(MediaAlbum.captionWindowMs) / 1000))
            }
            let merged = mergedWindows(windows)
            for start in stride(from: 0, to: merged.count, by: max(1, windowsPerQuery)) {
                let part = merged[start..<min(start + max(1, windowsPerQuery), merged.count)]
                let texts = messages.objects(with: textsPredicate(windows: Array(part)))
                textQueries += 1
                for message in texts.allObjects().reversed() {
                    guard !message.isInvalidated, let id = message.uniqueIdentifier else {
                        continue
                    }
                    if seen.insert(id).inserted {
                        picked.append(message)
                    }
                }
            }
        }

        let ordered = picked.sorted { lhs, rhs in
            let left = (lhs.sortTimestamp > 0 ? lhs.sortTimestamp : lhs.dateInterval, lhs.dateInterval)
            let right = (rhs.sortTimestamp > 0 ? rhs.sortTimestamp : rhs.dateInterval, rhs.dateInterval)
            return left < right
        }
        let rows = ordered.enumerated().map { place, message in
            row(of: message, n: place, isGroup: isGroup, motion: motion, withheld: withheld)
        }
        let assembly = MediaAlbum.assemble(personChat: !isGroup, nowMs: nowMs, rows: rows)
        let albums: [Album] = assembly.grids.compactMap { grid in
            guard ordered.indices.contains(grid.anchor) else {
                return nil
            }
            let at: (Int?) -> OCTMessageAbstract? = { n in
                n.flatMap { ordered.indices.contains($0) ? ordered[$0] : nil }
            }
            return Album(grid: grid,
                         anchor: ordered[grid.anchor],
                         cells: grid.cells.map(at),
                         items: grid.items.map(at),
                         copies: grid.copies.compactMap(at),
                         caption: at(grid.caption))
        }
        let hidden = Set(assembly.hidden.compactMap { n in
            ordered.indices.contains(n) ? ordered[n].uniqueIdentifier : nil
        })
        return MediaAlbumLog(albums: albums, hidden: hidden, quietAtMs: assembly.quietAtMs, textQueries: textQueries,
                             newestFileDate: newestFileDate)
    }

    /// The texts within any of `windows`, its ends included.
    private static func textsPredicate(windows: [(from: TimeInterval, to: TimeInterval)]) -> NSPredicate {
        let within = windows.map { window in
            NSPredicate(format: "dateInterval >= %@ AND dateInterval <= %@", NSNumber(value: window.from), NSNumber(value: window.to))
        }
        return NSCompoundPredicate(andPredicateWithSubpredicates: [
            NSPredicate(format: "messageText != nil"),
            NSCompoundPredicate(orPredicateWithSubpredicates: within),
        ])
    }

    /// How `message` reads as a row of the assembly.
    static func row(of message: OCTMessageAbstract, n: Int, isGroup: Bool, motion: MediaAlbumMotion = .shared,
                    withheld: (OCTMessageAbstract) -> Bool) -> MediaAlbum.Row {
        let timeMs = Int64((message.dateInterval * 1000).rounded())
        let author = self.author(of: message, isGroup: isGroup, withheld: withheld)
        if let file = message.messageFile {
            let id = (isGroup ? file.groupMsgIdHashHex : file.fileIdHex) ?? ""
            return MediaAlbum.Row(n: n, isFile: true, author: author, id: id, timeMs: timeMs,
                                  plain: false, movedMs: motion.movedMs(message.uniqueIdentifier))
        }
        let text = message.messageText
        let id = isGroup ? "" : (text?.msgv3HashHex ?? "")
        return MediaAlbum.Row(n: n, isFile: false, author: author, id: id, timeMs: timeMs,
                              plain: isPlainText(message) && joins(author), movedMs: nil)
    }

    /// The author of a row nobody confirmed begins with it: a text of one is nobody's caption, unless the member that
    /// relayed it was kept (`throughMark`).
    private static let unconfirmedPrefix = "unconfirmed:"
    /// KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 6): in the author of a row nobody confirmed,
    /// the key of the member that relayed it comes after it, when the row kept that member.
    private static let throughMark = " through "

    /// Who wrote `message`, as the album key names them: ourselves or the contact between two people; ourselves or the
    /// member a caption goes by in a group (AirGroupTranscript.confirmedAuthor). Rows nobody confirmed are never of one
    /// album with the rows of the member whose key they name.
    ///
    /// KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 6): such rows are of one album, and such a
    /// text its caption, when they claim one key through one member that relayed them all, kept for each
    /// (OCTMessageAbstract.groupRelayerPubkey); a row whose author is confirmed is its author's, whoever relayed it.
    /// Those kept without that member (stored before it was kept) are of one album with each other and take no
    /// caption, as before.
    ///
    /// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): a row of a caption that came in the fields of its file, which its
    /// author proved (the author brought it, or the author's own BEGIN or record of its tail named it, as relayed by
    /// the author), names nobody while the row of its file does, and goes by the member that relayed that row: it
    /// stands under it as its caption, as one nothing proved that member brought does. `file`: the row of that file,
    /// for a row placed in the write that stores it, before it finds its file by itself (ForumTopicPlaces); nil to
    /// find it so (BeginCaptionRows.file).
    static func author(of message: OCTMessageAbstract, isGroup: Bool, withheld: (OCTMessageAbstract) -> Bool,
                       file: OCTMessageAbstract? = nil) -> String {
        guard isGroup else {
            return message.isOutgoing() ? "self" : "them"
        }
        if let author = AirGroupTranscript.confirmedAuthor(of: message, withheld: withheld) {
            return author
        }
        let claimed = AirGroupTranscript.authorKey(of: message).uppercased()
        var relayer = relayerKey(of: message)
        if !claimed.isEmpty, relayer == claimed, let file = file ?? BeginCaptionRows.file(of: message) {
            relayer = relayerKey(of: file)
        }
        guard !claimed.isEmpty, !relayer.isEmpty else {
            return unconfirmedPrefix + claimed
        }
        return unconfirmedPrefix + claimed + throughMark + relayer
    }

    /// The key of the member that relayed `message`, as it kept it, in upper case; "" for none.
    private static func relayerKey(of message: OCTMessageAbstract) -> String {
        return (message.groupRelayerPubkey ?? "").trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
    }

    /// KHANDAQ (GRP-29, rule 6): who a picture of a group and its caption go by (ChatGroupController.isCaption), as
    /// `author` names them; nil for a row nobody confirmed that was kept without the member that relayed it, which is
    /// the caption of nothing and takes none, as before. `file` as for `author`.
    static func captionAuthor(of message: OCTMessageAbstract, withheld: (OCTMessageAbstract) -> Bool,
                              file: OCTMessageAbstract? = nil) -> String? {
        let author = self.author(of: message, isGroup: true, withheld: withheld, file: file)
        return joins(author) ? author : nil
    }

    /// Whether a row by `author` may be one with another as a caption is: its author is confirmed, or it names nobody
    /// and keeps the member that relayed it.
    private static func joins(_ author: String) -> Bool {
        return !author.hasPrefix(unconfirmedPrefix) || author.contains(throughMark)
    }

    /// A text that can be a group caption (section 2.3): not private, no place, no action, not a line of the group, and
    /// with words.
    static func isPlainText(_ message: OCTMessageAbstract) -> Bool {
        guard let text = message.messageText, !message.groupPrivateMessage, !message.groupSystemMessage,
              text.type != .action else {
            return false
        }
        let words = (text.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return !words.isEmpty && !PushPreviewText.isLocation(words)
    }

    /// The windows, joined where they meet, so that each text is read once.
    private static func mergedWindows(_ windows: [(from: TimeInterval, to: TimeInterval)]) -> [(from: TimeInterval, to: TimeInterval)] {
        var merged: [(from: TimeInterval, to: TimeInterval)] = []
        for window in windows.sorted(by: { $0.from < $1.from }) {
            if let last = merged.last, window.from <= last.to {
                merged[merged.count - 1].to = max(last.to, window.to)
            }
            else {
                merged.append(window)
            }
        }
        return merged
    }

    // MARK: - Counting

    /// KHANDAQ (media albums, section 5.5): of `messages`, the unread rows of one chat, those that count: an album with
    /// its caption counts once, and so does a forwarded file with its line (docs/DESIGN-forward-multi.md 5.1).
    /// `countsAsUnread` says which rows count at all, `withheld` what build's does.
    static func unreadCount(of messages: [OCTMessageAbstract], isGroup: Bool,
                            countsAsUnread: (OCTMessageAbstract) -> Bool,
                            withheld: (OCTMessageAbstract) -> Bool) -> Int {
        let counted = messages.filter { !$0.isInvalidated && countsAsUnread($0) }
        // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, Unread): and a forwarded file with its line once.
        let lines = ForwardLineLog.linesCountedWithTheirFiles(counted, isGroup: isGroup, withheld: withheld)
        let tagged = counted.contains { message in
            let id = message.messageFile.flatMap { isGroup ? $0.groupMsgIdHashHex : $0.fileIdHex }
                ?? (isGroup ? nil : message.messageText?.msgv3HashHex)
            return id?.uppercased().hasPrefix(tagPrefix) == true
        }
        guard tagged else {
            return counted.count - lines
        }
        let ordered = counted.sorted { ($0.sortTimestamp, $0.dateInterval) < ($1.sortTimestamp, $1.dateInterval) }
        let rows = ordered.enumerated().map { place, message in
            row(of: message, n: place, isGroup: isGroup, motion: MediaAlbumMotion(), withheld: withheld)
        }
        let assembly = MediaAlbum.assemble(personChat: !isGroup, nowMs: 0, rows: rows)
        return counted.count - assembly.hidden.count - lines
    }

    /// KHANDAQ (task 48, C): how many more entries the albums of `messages`, some of the rows that count of one chat,
    /// may show among them than among all those rows (ChatListContent.unreadLowerBound says why): of an album whose
    /// files there are not each index of its shape once, its files there; of a group's album there whole whose tag says
    /// it has a caption, one; nothing of another album there whole. An album goes by its author and its id, as
    /// MediaAlbum.assemble keys it.
    static func albumsSurplus(of messages: [OCTMessageAbstract], isGroup: Bool,
                              withheld: (OCTMessageAbstract) -> Bool) -> Int {
        struct Seen {
            let shape: MediaAlbum.Tag
            var indices: Set<Int>
            var files: Int
            var shapes: Int
        }
        var albums: [String: Seen] = [:]
        for message in messages where !message.isInvalidated {
            guard let file = message.messageFile,
                  let tag = MediaAlbum.readTag(isGroup ? file.groupMsgIdHashHex : file.fileIdHex, at: .file),
                  let index = tag.index else {
                continue
            }
            let key = author(of: message, isGroup: isGroup, withheld: withheld) + "\n" + tag.album
            if var seen = albums[key] {
                seen.indices.insert(index)
                seen.files += 1
                seen.shapes = seen.shape.sameShape(tag) ? seen.shapes : 2
                albums[key] = seen
            }
            else {
                albums[key] = Seen(shape: tag, indices: [index], files: 1, shapes: 1)
            }
        }
        return albums.values.reduce(0) { surplus, seen in
            let whole = seen.shapes == 1 && seen.files == seen.shape.count && seen.indices.count == seen.shape.count
            guard whole else {
                return surplus + seen.files
            }
            return surplus + (isGroup && seen.shape.hasCaption ? 1 : 0)
        }
    }

    /// KHANDAQ (media albums, section 5.5): what the list of chats says of `message`, the last of its chat, when it is a
    /// row of an album: the caption, else "Album: 5 photos". Nil for any other message.
    static func listPreview(of message: OCTMessageAbstract, in chat: OCTChat) -> String? {
        guard !message.isInvalidated else {
            return nil
        }
        let isGroup = chat.isGroup
        if let file = message.messageFile {
            guard let tag = MediaAlbum.readTag(isGroup ? file.groupMsgIdHashHex : file.fileIdHex, at: .file) else {
                return nil
            }
            if !isGroup, let realm = message.realm,
               let caption = captionOfPersonAlbum(tag.album, chat: chat, author: message.isOutgoing(), realm: realm) {
                return caption
            }
            return MediaAlbum.title(count: tag.count, videos: tag.videos)
        }
        return nil
    }

    /// The words of the caption of album `albumId` between two people, ours when `outgoing`; nil while it is not here.
    private static func captionOfPersonAlbum(_ albumId: String, chat: OCTChat, author outgoing: Bool, realm: RLMRealm) -> String? {
        let prefix = (tagPrefix + albumId).uppercased()
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText.msgv3HashHex BEGINSWITH[c] %@",
                                    chat.uniqueIdentifier, prefix)
        let found = OCTMessageAbstract.objects(in: realm, with: predicate)
        for index in 0..<Int(found.count) {
            guard let caption = found.object(at: UInt(index)) as? OCTMessageAbstract, caption.isOutgoing() == outgoing,
                  MediaAlbum.readTag(caption.messageText?.msgv3HashHex, at: .text) != nil else {
                continue
            }
            let words = (MessageReplyHelper.plainBody(for: caption) ?? caption.messageText?.text ?? "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 3): a caption with no words is none, and the line says what
            // the album holds; it said nothing.
            if ChatListContent.lineWords(of: words) != nil {
                return words
            }
        }
        return nil
    }
}

/// KHANDAQ (media albums, DESIGN-media-albums.md 5.6): the gate on a row new to the store, as NotificationCoordinator
/// asks it.
extension MediaAlbumAlertGate {
    /// A file by its tag, a text of a person by its msgV3 id, a plain text of a group as the caption it may be.
    func verdict(for message: OCTMessageAbstract, isGroup: Bool, nowMs: Int64) -> Verdict {
        guard !message.isInvalidated else {
            return Verdict()
        }
        let chat = message.chatUniqueIdentifier
        // A row the history brought never gets here (passAlbumGate): nothing is withheld of a live one.
        let author = MediaAlbumLog.author(of: message, isGroup: isGroup, withheld: { _ in false })
        if let file = message.messageFile {
            return self.file(chat: chat, author: author, id: isGroup ? file.groupMsgIdHashHex : file.fileIdHex, nowMs: nowMs)
        }
        guard let text = message.messageText else {
            return Verdict()
        }
        let words = (MessageReplyHelper.plainBody(for: message) ?? text.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if isGroup {
            return groupText(chat: chat, author: author, plain: MediaAlbumLog.isPlainText(message), words: words, nowMs: nowMs)
        }
        return personText(chat: chat, author: author, wireId: text.msgv3HashHex, words: words, nowMs: nowMs)
    }
}

/// KHANDAQ (task 48 A): whether the albums of a chat's log and the lines of its forwarded files (MediaAlbumLog,
/// ForwardLineLog) are to be read again for the changes of the log heard since they were last read. A reading is a
/// query of the whole log, and it ran for every change, every text that came in. The changes are noted as they are
/// heard, no row read (note); as they go on the log, the rows that came on top since the last reading are looked at,
/// newest first, down to the newest row of that reading and rowsLookedAt of them at most (needsReading). A first list,
/// a removal, a row that came below the top, a change of a row below those that came, and more rows than are looked at
/// read the logs again; so does a row on top that the log's own rule says may change them. Main thread.
struct AlbumLogGate {
    /// The rows that came on top that are looked at, at most.
    static let rowsLookedAt = 64

    /// The newest row of the log as the logs were last read; nil for an empty log.
    private var newestRead: String?
    /// A change heard since then reads the logs again, whatever came; so before their first reading.
    private var readAgain = true
    /// The rows that came on top since then, as the changes heard count them.
    private var cameOnTop = 0

    /// The logs were read, `newest` the newest row of the log then: what came before it is in them.
    mutating func read(newest: String?) {
        newestRead = newest
        readAgain = false
        cameOnTop = 0
    }

    /// A change of the log as its notification gives it. Rows that came on top alone are inserted at 0, 1, and so on;
    /// a change of any row but those that came since the last reading reads the logs again.
    mutating func note(_ change: ResultsChange<OCTMessageAbstract>) {
        guard case .update(_, let deletions, let insertions, let modifications) = change else {
            readAgain = true
            return
        }
        guard deletions.isEmpty, insertions.sorted() == Array(0 ..< insertions.count) else {
            readAgain = true
            return
        }
        // The rows that came before this change are the top of the log before it, and below those that came in it
        // after it: a changed row past them, its index of either log, was read.
        if modifications.contains(where: { $0 >= cameOnTop }) {
            readAgain = true
        }
        cameOnTop += insertions.count
    }

    /// Whether the logs are to be read again for the changes noted: `messages`, the log as it is now, newest first;
    /// `mayChange` says of a row that came on top whether it may change them. When they are not, the rows that came
    /// count as read.
    mutating func needsReading(_ messages: Results<OCTMessageAbstract>,
                               mayChange: (OCTMessageAbstract) -> Bool) -> Bool {
        if readAgain {
            return true
        }
        guard cameOnTop > 0 else {
            return false
        }
        // The log as it is now may hold rows whose change is not heard yet: they are looked at with the others.
        return needsReading(count: messages.count, row: { messages.object(at: $0) }, mayChange: mayChange)
    }

    /// KHANDAQ (task 48): the same of a log of `count` rows, newest first, `row` giving each of them; nil for one that
    /// went reads the logs again. A group's screen gives the log it holds, as its notification gave it.
    mutating func needsReading(count: Int, row: (Int) -> OCTMessageAbstract?,
                               mayChange: (OCTMessageAbstract) -> Bool) -> Bool {
        if readAgain {
            return true
        }
        guard cameOnTop > 0 else {
            return false
        }
        var reachedTheReading = false
        for index in 0 ..< min(count, AlbumLogGate.rowsLookedAt) {
            guard let row = row(index), !row.isInvalidated else {
                return true
            }
            if let newest = newestRead, row.uniqueIdentifier == newest {
                reachedTheReading = true
                break
            }
            if mayChange(row) {
                return true
            }
        }
        // Each row of a log that had none as the logs were read is looked at; else the newest row read was reached.
        guard reachedTheReading || (newestRead == nil && count <= AlbumLogGate.rowsLookedAt) else {
            return true
        }
        newestRead = row(0)?.uniqueIdentifier ?? newestRead
        cameOnTop = 0
        return false
    }
}
