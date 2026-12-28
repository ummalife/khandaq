// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import UniformTypeIdentifiers

/// KHANDAQ (02.12.2026, inbox #115): whom the head of a reply names, as it goes out and as the line over the quote shows
/// it (docs/NAMES.md §9, design/DESIGN.md "Replies, forwards, reactions"), as the desktop's Air::quotedAuthor and
/// Android's ReplyHeads do. The cases the clients share: "heads" in tools/replies/reply_vectors.json.
enum ReplyHeads {
    /// What the clients up to 0.2.98 wrote in place of a name they did not have: en, ru, ar, zh. Such a word is no name.
    static let unknownWords = [
        "Unknown",
        "\u{041D}\u{0435}\u{0438}\u{0437}\u{0432}\u{0435}\u{0441}\u{0442}\u{043D}\u{043E}",
        "\u{063A}\u{064A}\u{0631} \u{0645}\u{0639}\u{0631}\u{0648}\u{0641}",
        "\u{672A}\u{77E5}",
    ]

    /// What a client shows in place of the name of whoever uses it: en, ru, ar, zh. A name that looks like one of them
    /// (docs/NAMES.md §5.5) is no name either: over a quote it would read as "You", which is said of ours alone.
    static let selfWords = ["You", "\u{0412}\u{044B}", "\u{0623}\u{0646}\u{062A}", "\u{4F60}"]

    private static let selfLooks: Set<String> = Set(selfWords.map { KhandaqNames.sharedNameKey($0) })

    /// What the clients write for a photo, a video, a sound, a voice message and a file without a name: en, ru, ar, zh.
    private static let fileLabels: Set<String> = [
        "Photo", "Video", "Audio", "Voice message", "File",
        "\u{0424}\u{043E}\u{0442}\u{043E}", "\u{0412}\u{0438}\u{0434}\u{0435}\u{043E}", "\u{0410}\u{0443}\u{0434}\u{0438}\u{043E}",
        "\u{0413}\u{043E}\u{043B}\u{043E}\u{0441}\u{043E}\u{0432}\u{043E}\u{0435} "
            + "\u{0441}\u{043E}\u{043E}\u{0431}\u{0449}\u{0435}\u{043D}\u{0438}\u{0435}",
        "\u{0424}\u{0430}\u{0439}\u{043B}",
        "\u{0635}\u{0648}\u{0631}\u{0629}", "\u{0641}\u{064A}\u{062F}\u{064A}\u{0648}", "\u{0635}\u{0648}\u{062A}",
        "\u{0631}\u{0633}\u{0627}\u{0644}\u{0629} \u{0635}\u{0648}\u{062A}\u{064A}\u{0629}", "\u{0645}\u{0644}\u{0641}",
        "\u{7167}\u{7247}", "\u{89C6}\u{9891}", "\u{97F3}\u{9891}", "\u{8BED}\u{97F3}\u{6D88}\u{606F}", "\u{6587}\u{4EF6}",
    ]

    /// The label of an album in one language: how it opens, what it holds ("#" for a number) and what joins the two.
    private struct AlbumLabel {
        let opens: String
        let photos: [String]
        let joins: String
        let videos: [String]

        func says(_ words: String) -> Bool {
            guard words.hasPrefix(opens) else {
                return false
            }
            let holds = String(words.dropFirst(opens.count))
            if photos.contains(holds) || videos.contains(holds) {
                return true
            }
            guard let joint = holds.range(of: joins) else {
                return false
            }
            return photos.contains(String(holds[..<joint.lowerBound])) && videos.contains(String(holds[joint.upperBound...]))
        }
    }

    private static let albumLabels = [
        AlbumLabel(opens: "Album: ", photos: ["# photo", "# photos"], joins: ", ", videos: ["# video", "# videos"]),
        AlbumLabel(opens: "\u{0410}\u{043B}\u{044C}\u{0431}\u{043E}\u{043C}: ",
                   photos: ["# \u{0444}\u{043E}\u{0442}\u{043E}"],
                   joins: ", ",
                   videos: ["# \u{0432}\u{0438}\u{0434}\u{0435}\u{043E}"]),
        AlbumLabel(opens: "\u{0623}\u{0644}\u{0628}\u{0648}\u{0645}: ",
                   photos: ["# \u{0635}\u{0648}\u{0631}\u{0629}",
                            "\u{0635}\u{0648}\u{0631}\u{0629} \u{0648}\u{0627}\u{062D}\u{062F}\u{0629}",
                            "\u{0635}\u{0648}\u{0631}\u{062A}\u{0627}\u{0646}",
                            "# \u{0635}\u{0648}\u{0631}"],
                   joins: "\u{060C} ",
                   videos: ["# \u{0641}\u{064A}\u{062F}\u{064A}\u{0648}",
                            "\u{0641}\u{064A}\u{062F}\u{064A}\u{0648} \u{0648}\u{0627}\u{062D}\u{062F}",
                            "\u{0641}\u{064A}\u{062F}\u{064A}\u{0648}\u{0647}\u{0627}\u{0646}",
                            "# \u{0641}\u{064A}\u{062F}\u{064A}\u{0648}\u{0647}\u{0627}\u{062A}"]),
        AlbumLabel(opens: "\u{76F8}\u{518C}\u{FF1A}", photos: ["# \u{5F20}\u{7167}\u{7247}"], joins: "\u{FF0C}",
                   videos: ["# \u{4E2A}\u{89C6}\u{9891}"]),
    ]

    // MARK: - Words

    /// Whether `name` is one of the words that older versions wrote in place of a name ("Unknown").
    static func isUnknownWord(_ name: String?) -> Bool {
        let clean = NameDisplay.clean(name)
        return !clean.isEmpty && unknownWords.contains { $0.compare(clean, options: .caseInsensitive) == .orderedSame }
    }

    /// Whether `name`, as it looks (docs/NAMES.md §5.5), is the word a client shows for whoever uses it.
    static func isSelfWord(_ name: String?) -> Bool {
        let clean = NameDisplay.clean(name)
        return !clean.isEmpty && selfLooks.contains(KhandaqNames.sharedNameKey(clean))
    }

    /// The name an author gave themselves as the head of a reply carries it: cleaned, "" for none, for a word for
    /// nobody and for a word for us.
    static func carriedName(_ name: String?) -> String {
        return isUnknownWord(name) || isSelfWord(name) ? "" : NameDisplay.clean(name)
    }

    /// Whether `words` are what a client quotes a file without a caption by, in any of the languages.
    static func isFileLabel(_ words: String?) -> Bool {
        return fileLabels.contains(ReplyTargetMatcher.oneLine(words))
    }

    /// The same of an album, with any number in it.
    static func isAlbumLabel(_ words: String?) -> Bool {
        let said = withNumbersHidden(ReplyTargetMatcher.oneLine(words))
        return albumLabels.contains { $0.says(said) }
    }

    /// `words` with each run of digits, of any writing system, as one "#".
    private static func withNumbersHidden(_ words: String) -> String {
        var out = String.UnicodeScalarView()
        var inNumber = false
        for scalar in words.unicodeScalars {
            let digit = scalar.properties.numericType == .decimal
            if !digit {
                out.append(scalar)
            }
            else if !inNumber {
                out.append("#")
            }
            inNumber = digit
        }
        return String(out)
    }

    // MARK: - A reply as it goes out

    /// What stands over the field while a reply is begun: "In reply to yourself" over a message of ours, "In reply to"
    /// and the name the head carries, or "Reply to a message" when it carries none.
    enum Over: Equatable {
        case yourself
        case name(String)
        case message
    }

    static func over(_ meta: MessageReplyHelper.ReplyMeta) -> Over {
        if meta.localSenderName != nil {
            return .yourself
        }
        let name = carriedName(meta.senderName)
        return name.isEmpty ? .message : .name(name)
    }

    /// The head of a reply that waited here (a draft, or a reply kept by an older version), as it goes out now: a word
    /// an older version wrote in place of a name names nobody, neither by the name nor by a key, but a reply to a message
    /// of ours keeps our key; a word for us is no name.
    static func sentHead(_ kept: MessageReplyHelper.ReplyMeta) -> MessageReplyHelper.ReplyMeta {
        var sent = kept
        if isUnknownWord(kept.senderName) && kept.localSenderName == nil {
            sent.senderPubkeyTail = ""
        }
        sent.senderName = carriedName(kept.senderName)
        return sent
    }

    // MARK: - The line over a quote

    /// Whom the line over a quote names.
    enum Quoted: Equatable {
        /// Ours, for certain: "You".
        case you
        /// Somebody this device knows by the whole `key`, by the name it shows them by; nil for the label of the key.
        case person(key: String, name: String?)
        /// The name that came in the head, and nobody known here.
        case header(String)
        /// An author nobody confirmed.
        case unconfirmed
        /// Nobody known.
        case unknown
    }

    /// A message dated near the time of a head.
    struct Near {
        let row: ReplyTargetMatcher.Row
        /// We sent it.
        let ours: Bool
        let confirmed: Bool
        /// Said to all: not a private message of a group.
        let toAll: Bool
        let isFile: Bool
        let fileName: String?
        /// An item of an album.
        let ofAlbum: Bool
        /// Whom a quote of it names when its head names nobody.
        let author: Quoted
        /// KHANDAQ (B1): a photo or a video, as a quote names it without a caption; nil for any other message.
        var picture: Picture? = nil
    }

    /// KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 6): a photo or a video near the time of a head.
    struct Picture {
        /// What a quote names it by when it shows no caption, in the words of this device: "Photo", "Video", or the
        /// label of its album, "Album: 2 photos".
        let name: String
        /// Whether the items of its album say that the album has a caption; nil for a picture of no album.
        let albumHasCaption: Bool?
        /// Its time here, in ms: the moment it is shown (shownDate), by which a deletion of its caption is kept too
        /// (ChatDeletedReplyTargets).
        let ms: Int64
    }

    /// The chat a reply stands in, as the rule asks it.
    struct Chat {
        /// Whether a key that ends so is ours here.
        let isOurs: (String) -> Bool
        /// The person or the member whose key ends so; nil for nobody known here.
        let personOf: (String) -> Quoted?
        /// The messages dated within ReplyTargetMatcher.sameTimeMs of a time, without the reply itself.
        let nearby: (Int64) -> [Near]
        /// The label of a key in this chat ("Member #A1B2C3", "Contact #A1B2C3").
        let label: (String) -> String
        /// KHANDAQ (B1): whether a message of this chat dated from the first time to the second (ms) was deleted here
        /// (ChatDeletedReplyTargets): the caption of a picture saved empty, or deleted.
        var deletedWithin: (Int64, Int64) -> Bool = { _, _ in false }
    }

    /// Whom the line over the quote names, by `head`, the head of a reply in `chat`; `ourReply` when we wrote the reply.
    /// The head stays as it came.
    static func quotedAuthor(_ head: MessageReplyHelper.ReplyMeta, in chat: Chat, ourReply: Bool) -> Quoted {
        if isUnknownWord(head.senderName) {
            return .unknown
        }
        let tail = head.senderPubkeyTail.trimmingCharacters(in: .whitespaces).uppercased()
        if tail.isEmpty && NameDisplay.clean(head.senderName).isEmpty {
            guard let row = quotedHere(head, chat.nearby(head.sortTimestampMs)) else {
                return .unconfirmed
            }
            return row.author
        }
        if !tail.isEmpty && chat.isOurs(tail) {
            if quotesOurs(head, chat.nearby(head.sortTimestampMs), ourReply: ourReply) {
                return .you
            }
        }
        else if !tail.isEmpty, let person = chat.personOf(tail) {
            return person
        }
        // The chat knows no more of the author than the name that came.
        let name = carriedName(head.senderName)
        return name.isEmpty ? .unknown : .header(name)
    }

    /// The message of that while that `head` quotes; nil for none, for one whose author nobody confirmed, and for a
    /// private one, which is not quoted to the group.
    private static func target(_ head: MessageReplyHelper.ReplyMeta, _ nearby: [Near]) -> Near? {
        guard let found = ReplyTargetMatcher.find(nearby.map { $0.row }, meta: head) else {
            return nil
        }
        let row = nearby[found]
        return row.confirmed && row.toAll ? row : nil
    }

    /// Whether a head with our key is of a message of ours for certain: it is named by more than its time, by its id in a
    /// reply of ours (an id in another is of the device of its author), by its words or, being a file, by its name or a
    /// label of a file, in any of the languages. KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 10): or it
    /// was edited since, its words or a picture's caption: only its author edits it.
    private static func quotesOurs(_ head: MessageReplyHelper.ReplyMeta, _ nearby: [Near], ourReply: Bool) -> Bool {
        guard let row = target(head, nearby), row.ours else {
            return false
        }
        return (ourReply && head.localMessageId > 0 && head.localMessageId == row.row.rowId)
            || ReplyTargetMatcher.sameWords(head.previewText, row.row.words)
            || isNamed(row, by: head.previewText)
            || row.row.wordsEdited
    }

    private static func isNamed(_ row: Near, by quoted: String) -> Bool {
        return row.isFile
            && (ReplyTargetMatcher.sameWords(quoted, row.fileName) || isFileLabel(quoted)
                || (row.ofAlbum && isAlbumLabel(quoted)))
    }

    // MARK: - The words of a quote

    /// KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): what the quote over a reply says, by its head.
    enum Words: Equatable {
        /// The words the head carries.
        case carried
        /// The words the message it quotes says now, edited since the reply.
        case now(String)
        /// The label of the picture whose caption the head quotes: the caption was saved empty, or deleted here.
        case pictureName(String)
    }

    /// KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): what the quote of `head` says in `chat`: the words now of
    /// the message it quotes (target) when they were edited and are not those it carries; the label of a picture whose
    /// caption it quotes and that shows none now, when the album's items say it had one or a message was deleted here
    /// in the while of its caption; else the words it carries. A file it names by a label or by its name keeps them. A
    /// quote of a message deleted here says so before this is asked (MessageReplyHelper.isTargetDeleted).
    static func words(of head: MessageReplyHelper.ReplyMeta, in chat: Chat) -> Words {
        guard !head.legacyQuote, head.sortTimestampMs > 0,
              let row = target(head, chat.nearby(head.sortTimestampMs)), !isNamed(row, by: head.previewText) else {
            return .carried
        }
        guard let words = row.row.words else {
            guard let picture = row.picture,
                  picture.albumHasCaption ?? chat.deletedWithin(picture.ms, picture.ms + MediaAlbum.captionWindowMs) else {
                return .carried
            }
            return .pictureName(picture.name)
        }
        guard row.row.wordsEdited, !ReplyTargetMatcher.sameWords(head.previewText, words) else {
            return .carried
        }
        return .now(words)
    }

    /// The message that a head without an author quotes: it says the words, and nobody else said them to all then.
    private static func quotedHere(_ head: MessageReplyHelper.ReplyMeta, _ nearby: [Near]) -> Near? {
        guard let row = target(head, nearby), ReplyTargetMatcher.sameWords(head.previewText, row.row.words) else {
            return nil
        }
        let others = nearby.contains { other in
            other.toAll && ReplyTargetMatcher.sameWords(head.previewText, other.row.words)
                && other.row.authorTail != row.row.authorTail
        }
        return others ? nil : row
    }

    // MARK: - The chats on screen

    /// A message of a chat as the rule reads it. `withholds`: nobody confirmed its author
    /// (AirGroupTranscript.withholdsAuthor); `names`: who the chat's authors are.
    /// KHANDAQ (B1): `captionOf` gives the caption the log shows under a picture, whose words the picture says
    /// (ReplyTargetMatcher.pictureRow); nil reads a picture as a file without words.
    static func near(_ message: OCTMessageAbstract,
                     authors: ReplyTargetMatcher.Authors,
                     isGroup: Bool,
                     names: ReplyAuthorNames,
                     withholds: (OCTMessageAbstract) -> Bool,
                     captionOf: ((OCTMessageAbstract) -> OCTMessageAbstract?)? = nil) -> Near {
        let row = captionOf.map { ReplyTargetMatcher.pictureRow(message, authors: authors, captionOf: $0) }
            ?? ReplyTargetMatcher.row(message, authors: authors)
        let ours = message.isOutgoing()
        let file = message.messageFile
        let tag = file.flatMap { MediaAlbum.readTag(isGroup ? $0.groupMsgIdHashHex : $0.fileIdHex, at: .file) }
        let ofAlbum = tag != nil
        let author: Quoted
        if ours {
            author = .you
        }
        else if let known = names.person(ofTail: row.authorTail) {
            author = known
        }
        else {
            // A member the list does not hold now: the label of the key the entry kept.
            let key = AirGroupTranscript.authorKey(of: message).uppercased()
            author = key.count == 64 ? .person(key: key, name: nil) : .unknown
        }
        return Near(row: row,
                    ours: ours,
                    confirmed: !withholds(message),
                    toAll: !message.groupPrivateMessage,
                    isFile: file != nil,
                    fileName: file?.fileName,
                    ofAlbum: ofAlbum,
                    author: author,
                    picture: file.flatMap { picture(of: message, file: $0, tag: tag) })
    }

    /// KHANDAQ (B1): a photo or a video as a quote names it without a caption, in the words of this device; nil for
    /// another file. KHANDAQ (27.12.2026, docs/MESSAGE-TIME-AND-EDITS.md section 2.4): dated by the moment it is shown,
    /// as the mark of its caption deleted here is; a member's photo that came late stood hours from that mark, and a
    /// quote of its caption saved empty kept the old words.
    private static func picture(of message: OCTMessageAbstract, file: OCTMessageFile, tag: MediaAlbum.Tag?) -> Picture? {
        let ms = MessageReplyHelper.replyDateMs(message.shownDate().timeIntervalSince1970) ?? 0
        if let tag = tag {
            return Picture(name: MediaAlbum.title(count: tag.count, videos: tag.videos), albumHasCaption: tag.hasCaption,
                           ms: ms)
        }
        guard !VoiceMessageHelper.isVoiceMessage(fileName: file.fileName, filePath: file.filePath()),
              VideoMessage.circleMs(of: message) == nil else {
            return nil
        }
        // The kind of a file as a reply to it quotes it (MessageReplyHelper.replyPreviewLabel). KHANDAQ (28.12.2026,
        // docs/LARGE-FILES.md 11.1): a photo as the log draws one, so never an SVG, which is a file.
        let uti = ChatFileMediaLoader.inferredUTI(for: file)
        let type = uti.flatMap { UTType($0) }
        if ChatFileMediaLoader.isDrawnImage(uti: uti, fileName: file.fileName) {
            return Picture(name: String(localized: "media_label_photo"), albumHasCaption: nil, ms: ms)
        }
        if type?.conforms(to: .movie) == true || type?.conforms(to: .video) == true {
            return Picture(name: String(localized: "media_label_video"), albumHasCaption: nil, ms: ms)
        }
        return nil
    }

    /// The chat of `reply` on screen: `near` gives its messages dated within ReplyTargetMatcher.sameTimeMs of a time,
    /// oldest first (ReplyTargetMatcher.messagesNear); `ownTail` is the tail of our key there.
    /// KHANDAQ (B1): `captionOf`, the caption the log shows under a picture (ChatReplyController.captionOf), and
    /// `deletedWithin`, whether a message dated between two times was deleted here, tell the words of a quote now
    /// (words(of:in:)).
    static func chat(near: @escaping (Int64) -> [OCTMessageAbstract],
                     reply: OCTMessageAbstract?,
                     authors: ReplyTargetMatcher.Authors,
                     names: ReplyAuthorNames,
                     ownTail: String,
                     isGroup: Bool,
                     withholds: @escaping (OCTMessageAbstract) -> Bool,
                     captionOf: ((OCTMessageAbstract) -> OCTMessageAbstract?)? = nil,
                     deletedWithin: @escaping (Int64, Int64) -> Bool = { _, _ in false }) -> Chat {
        let replyId = reply.flatMap { $0.isInvalidated ? nil : $0.uniqueIdentifier }
        return Chat(isOurs: { tail in
                        !ownTail.isEmpty && tail.caseInsensitiveCompare(ownTail) == .orderedSame
                    },
                    personOf: { names.person(ofTail: $0) },
                    nearby: { timeMs in
                        near(timeMs)
                            .filter { !$0.isInvalidated && $0.uniqueIdentifier != replyId }
                            .map { ReplyHeads.near($0, authors: authors, isGroup: isGroup, names: names, withholds: withholds,
                                                   captionOf: captionOf) }
                    },
                    label: { names.label(ofKey: $0) },
                    deletedWithin: deletedWithin)
    }
}
