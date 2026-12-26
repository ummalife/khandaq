// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import MobileCoreServices
import UIKit

/// KHANDAQ (inbox #24, 27.11): one entry of the preview of a conversation. In a group another member's entries carry
/// the author over the first entry of their run and the member's tile beside its last, as the conversation has them:
/// without them the preview of a group read as the talk of two. A notice of the group stands in the middle.
struct ChatPreviewEntry {
    enum Side {
        case outgoing
        case incoming
        case notice
    }

    /// KHANDAQ (inbox #28, 28.11): what an entry shows in place of words, as the conversation shows it: a photo or a
    /// video by the file the message keeps, or the map of a place it sent. The preview named the file instead
    /// ("Outgoing file: Photo_….jpg") and wrote a place as its wire text ("khandaq-location:…").
    enum Media: Equatable {
        /// pixelSize is the shape of the picture when it is known before the picture is read; nil keeps the
        /// conversation's 4:3.
        case photo(path: String, pixelSize: CGSize?)
        case video(path: String, pixelSize: CGSize?)
        case location(latitude: Double, longitude: Double)
    }

    let text: String
    let side: Side
    /// The author written over the entry; only the first entry of another member's run in a group has one.
    let author: String?
    /// KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 4): what VoiceOver says for `author` when
    /// it is not the words themselves: the line of a row nobody confirmed, its question mark in words.
    let spokenAuthor: String?
    let authorColor: UIColor?
    /// The tile of another member's entry in a group, nil elsewhere. Every entry of the run keeps its column, and
    /// only the last shows the tile (showsTile).
    let tile: AirTileView.Style?
    let showsTile: Bool
    /// KHANDAQ (inbox #81): the photo the tile shows for a member known as one of your contacts; nil for the initials.
    let tilePhoto: UIImage?
    /// KHANDAQ (inbox #28, 28.11): the message the entry answers, quoted over its words as the conversation quotes it.
    let reply: MessageReplyHelper.ReplyMeta?
    let media: Media?
    /// KHANDAQ (owner, 01.12.2026, bubbles): where its bubble stands in its run, and whether it is a private message of
    /// the group, which has a fill of its own.
    let runPlace: AirBubbleRunPlace
    let isPrivate: Bool
    /// KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7): an entry of a group, whose quoted name Colored names in groups
    /// colours as the conversation does.
    let inGroup: Bool

    init(text: String, side: Side, author: String? = nil, spokenAuthor: String? = nil, authorColor: UIColor? = nil,
         tile: AirTileView.Style? = nil, showsTile: Bool = false, tilePhoto: UIImage? = nil,
         reply: MessageReplyHelper.ReplyMeta? = nil, media: Media? = nil,
         runPlace: AirBubbleRunPlace = .alone, isPrivate: Bool = false, inGroup: Bool = false) {
        self.text = text
        self.side = side
        self.author = author
        self.spokenAuthor = spokenAuthor
        self.authorColor = authorColor
        self.tile = tile
        self.showsTile = showsTile
        self.tilePhoto = tilePhoto
        self.reply = reply
        self.media = media
        self.runPlace = runPlace
        self.isPrivate = isPrivate
        self.inGroup = inGroup
    }

    var bubbleSide: AirBubbleSide {
        return side == .outgoing ? .own : .other
    }

    var fill: AirBubbleFill {
        return AirBubbleFill.of(side: bubbleSide, isPrivate: isPrivate, mentionsYou: false)
    }
}

/// KHANDAQ (#13): a lightweight, READ-ONLY preview of a conversation, shown as the peek/context-menu
/// preview when long-pressing a chat row in the list. It is deliberately self-contained — it reads
/// only the OCTChat + its recent messages and renders them as simple bubbles. Unlike the live
/// ChatPrivateController/ChatGroupController it has NO side effects (it does not mark the chat read,
/// register notifications or drive submanagers), so peeking can never mutate session state.
final class ChatPreviewController: UIViewController {
    private struct Constants {
        static let maxMessages = 24
        static let avatarSize: CGFloat = 32.0
        static let preferredWidth: CGFloat = 320.0
        static let preferredHeight: CGFloat = 380.0
        /// A photo or a video takes three quarters of the box it has in the conversation: the preview is narrower.
        static let mediaScale: CGFloat = 0.75
    }

    /// The photos the preview has drawn, by their file: a second look at a chat draws them at once.
    static let thumbnails = NSCache<NSString, UIImage>()

    private let theme: Theme
    private let titleText: String
    private let tile: AirTileView.Style
    private let photo: UIImage?
    private let entries: [ChatPreviewEntry]
    /// KHANDAQ (task 16, stage 3, part 2): the key of the chat (ChatWallpaperTarget), whose own wallpaper the preview
    /// stands on; nil for every chat's.
    private let chatKey: String?

    private let tableView = UITableView(frame: .zero, style: .plain)

    /// tile and photo are those of the chat's row in the list (ChatListContent.tileStyle).
    init(theme: Theme, title: String, tile: AirTileView.Style, photo: UIImage?, entries: [ChatPreviewEntry],
         chatKey: String? = nil) {
        self.theme = theme
        self.titleText = title
        self.tile = tile
        self.photo = photo
        self.entries = entries
        self.chatKey = chatKey

        super.init(nibName: nil, bundle: nil)

        preferredContentSize = CGSize(width: Constants.preferredWidth, height: Constants.preferredHeight)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()

        // The ground of the log: the bubbles are told by it (KQColor.bubbleOther is the surface in the light theme).
        view.backgroundColor = KQColor.chatGround

        let header = makeHeaderView()
        header.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(header)

        tableView.translatesAutoresizingMaskIntoConstraints = false
        tableView.separatorStyle = .none
        tableView.allowsSelection = false
        tableView.dataSource = self
        tableView.estimatedRowHeight = AirBubbleMetrics.estimatedRowHeight
        tableView.rowHeight = UITableViewAutomaticDimension
        tableView.register(BubbleCell.self, forCellReuseIdentifier: BubbleCell.reuseId)
        view.addSubview(tableView)
        // KHANDAQ (task 16, stage 3): the conversation's wallpaper under its log, as in the conversation itself, the
        // chat's own included (part 2).
        ChatWallpaperView.install(under: tableView, in: view, chat: chatKey)

        NSLayoutConstraint.activate([
            header.topAnchor.constraint(equalTo: view.topAnchor),
            header.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            header.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            header.heightAnchor.constraint(equalToConstant: 52.0),

            tableView.topAnchor.constraint(equalTo: header.bottomAnchor),
            tableView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            tableView.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            tableView.bottomAnchor.constraint(equalTo: view.bottomAnchor),
        ])
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        scrollToBottom()
    }

    private func scrollToBottom() {
        guard entries.count > 0 else {
            return
        }
        let lastRow = IndexPath(row: entries.count - 1, section: 0)
        tableView.scrollToRow(at: lastRow, at: .bottom, animated: false)
    }

    private func makeHeaderView() -> UIView {
        let container = UIView()
        container.backgroundColor = theme.colorForType(.NormalBackground)

        let tileView = AirTileView(side: Constants.avatarSize)
        tileView.translatesAutoresizingMaskIntoConstraints = false
        tileView.configure(style: tile, photo: photo)
        container.addSubview(tileView)

        let titleLabel = UILabel()
        titleLabel.translatesAutoresizingMaskIntoConstraints = false
        titleLabel.text = titleText
        titleLabel.textColor = theme.colorForType(.NormalText)
        titleLabel.font = KQFont.unscaled(.heading)
        container.addSubview(titleLabel)

        let separator = UIView()
        separator.translatesAutoresizingMaskIntoConstraints = false
        separator.backgroundColor = theme.colorForType(.SeparatorsAndBorders)
        container.addSubview(separator)

        NSLayoutConstraint.activate([
            tileView.leadingAnchor.constraint(equalTo: container.leadingAnchor, constant: 12.0),
            tileView.centerYAnchor.constraint(equalTo: container.centerYAnchor),
            tileView.widthAnchor.constraint(equalToConstant: Constants.avatarSize),
            tileView.heightAnchor.constraint(equalToConstant: Constants.avatarSize),

            titleLabel.leadingAnchor.constraint(equalTo: tileView.trailingAnchor, constant: 10.0),
            titleLabel.trailingAnchor.constraint(equalTo: container.trailingAnchor, constant: -12.0),
            titleLabel.centerYAnchor.constraint(equalTo: container.centerYAnchor),

            separator.leadingAnchor.constraint(equalTo: container.leadingAnchor),
            separator.trailingAnchor.constraint(equalTo: container.trailingAnchor),
            separator.bottomAnchor.constraint(equalTo: container.bottomAnchor),
            separator.heightAnchor.constraint(equalToConstant: 0.5),
        ])

        return container
    }
}

extension ChatPreviewController {
    /// Marks the reply of a message as the conversation marks it (ChatDeletedReplyTargets): a quote of a message
    /// deleted here says so.
    typealias ReplyMarker = (MessageReplyHelper.ReplyMeta?, OCTMessageAbstract) -> MessageReplyHelper.ReplyMeta?

    /// The entries of messages, in their order: in a group with what its conversation writes over another member's
    /// entries and the tiles beside them, by the same names, tones and runs. KHANDAQ (inbox #81): `memberPhotos` are the
    /// photos of the members known as contacts, by key (AirMemberPhotos).
    static func entries(of messages: [OCTMessageAbstract],
                        in chat: OCTChat,
                        groups: OCTSubmanagerGroups,
                        memberPhotos: [String: UIImage] = [:],
                        markReply: ReplyMarker = { reply, _ in reply }) -> [ChatPreviewEntry] {
        guard chat.isGroup else {
            // KHANDAQ (10.12.2026, PARITY MSG-19): the side of each row and the line over a forward as the conversation
            // draws them (ChatPrivateController.rowSide, shownForward): a row of Saved Messages kept under a line that
            // names somebody else is theirs, and the line is in the words of this device. The preview put every row of
            // Saved Messages on our side and showed every line as it came.
            let saved = chat.isSavedMessages
            let person = saved ? nil : chat.friends.lastObject() as? OCTFriend
            let sides = messages.map { ChatPrivateController.rowSide(of: $0, inSavedMessages: saved) }
            // KHANDAQ (17.12.2026, "shown" of tools/forwards): what Saved Messages keep of two people in two runs.
            let runs = messages.map {
                AirRunKey(author: ChatPrivateController.runAuthor(of: $0, inSavedMessages: saved), date: $0.date(),
                          standsAlone: false)
            }
            return messages.indices.map { index in
                let message = messages[index]
                let shown = content(of: message, markReply: markReply)
                let text = forwardShown(shown.text, of: message, media: shown.media) {
                    ChatPrivateController.shownForward($0, of: message, person: person, inSavedMessages: saved)
                }
                return ChatPreviewEntry(text: text,
                                        side: sides[index] == .own ? .outgoing : .incoming,
                                        reply: shown.reply,
                                        media: shown.media,
                                        runPlace: AirTranscript.place(of: runs[index],
                                                                      after: index > 0 ? runs[index - 1] : nil,
                                                                      before: index + 1 < runs.count ? runs[index + 1] : nil))
            }
        }

        let runs = messages.map { AirGroupTranscript.runKey(of: $0, in: chat, groups: groups) }
        // KHANDAQ (GRP-29): the members, read once, and only for a row nobody confirmed that names who relayed it.
        var membersRead: [AirGroupMember]?
        func members() -> [AirGroupMember] {
            if let read = membersRead {
                return read
            }
            let read = AirGroupMembers.load(chat: chat, submanagerGroups: groups)
            membersRead = read
            return read
        }
        return messages.indices.map { index -> ChatPreviewEntry in
            let message = messages[index]
            if message.groupSystemMessage {
                // KHANDAQ (30.11.2026, system rows): the line as the conversation draws it (AirSystemLine), never read
                // as a message: a member named like a quote or a place stays words (NAMES.md §6.3).
                return ChatPreviewEntry(text: AirSystemLine.of(message).text, side: .notice)
            }
            // KHANDAQ (02.12.2026, inbox #113): the forward header of an entry the conversation shows as "Author not
            // confirmed" names whom it names in words, as any other's, whoever's message it is (tools/forwards); it named
            // nobody (review of inbox #65). KHANDAQ (10.12.2026, PARITY MSG-19): drawn as the conversation draws it
            // (ChatGroupController.shownForward), in the words of this device; the preview showed it as it came.
            let shown = content(of: message, markReply: markReply)
            let text = forwardShown(shown.text, of: message, media: shown.media) {
                ChatGroupController.shownForward($0, of: message, in: chat, groups: groups)
            }
            let previous = index > 0 ? runs[index - 1] : nil
            let next = index + 1 < runs.count ? runs[index + 1] : nil
            let place = runs[index].map { AirTranscript.place(of: $0, after: previous, before: next) } ?? .alone
            if message.isOutgoing() {
                return ChatPreviewEntry(text: text, side: .outgoing, reply: shown.reply, media: shown.media,
                                        runPlace: place, isPrivate: message.groupPrivateMessage, inGroup: true)
            }
            let author = groupAuthor(of: message, in: chat, groups: groups, members: members)
            return ChatPreviewEntry(text: text,
                                    side: .incoming,
                                    author: place.joinsAbove ? nil : author.name,
                                    spokenAuthor: place.joinsAbove ? nil : author.spoken,
                                    authorColor: place.joinsAbove ? nil : author.color,
                                    tile: author.tile,
                                    showsTile: !place.joinsBelow,
                                    tilePhoto: memberPhotos[AirGroupTranscript.authorKey(of: message).uppercased()],
                                    reply: shown.reply,
                                    media: shown.media,
                                    runPlace: place,
                                    isPrivate: message.groupPrivateMessage,
                                    inGroup: true)
        }
    }

    /// The words of a text under the line of its forward as the conversation draws them (`conversation`); a place, a
    /// file and a call stay as `content(of:)` gives them.
    private static func forwardShown(_ text: String, of message: OCTMessageAbstract, media: ChatPreviewEntry.Media?,
                                     conversation: (String) -> String) -> String {
        guard message.messageText != nil, media == nil else {
            return text
        }
        return conversation(text)
    }

    /// Who wrote another member's entry, as the conversation names them (ChatGroupController.configureGroupEntry)
    /// without the role, which the preview has no members for: their name in their tone, the plain tile for an
    /// author whose signing key went stale (KQ-03) or nobody can name. `spoken`: what VoiceOver says for the name
    /// when it is not the name itself.
    private static func groupAuthor(of message: OCTMessageAbstract,
                                    in chat: OCTChat,
                                    groups: OCTSubmanagerGroups,
                                    members: () -> [AirGroupMember])
        -> (name: String, spoken: String?, color: UIColor, tile: AirTileView.Style) {
        guard groups.isGroupMessageAttributable(message, in: chat) else {
            // KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13): the line its bubble shows, which names
            // the author it claims with a question mark and the member that relayed it, in the bubble's meta colour.
            let list = (message.groupRelayerPubkey ?? "").isEmpty ? [] : members()
            let relayed = GroupRelayedRowLine.ofRow(message,
                                                    members: list,
                                                    ours: AirGroupMembers.selfKey(in: list)
                                                        ?? groups.groupSelfPublicKey(for: chat))
            let line = relayed.line ?? String(localized: "air_group_author_unconfirmed")
            return (line, relayed.spoken ?? line, KQColor.bubbleOtherMeta, .unconfirmed)
        }
        let knownName = AirGroupTranscript.peerName(of: message, in: chat, groups: groups)
        let name = knownName ?? String(localized: "air_group_author_unknown")
        let tone = AirTone.index(for: AirGroupTranscript.toneKey(of: message, name: name))
        // KHANDAQ (owner, 28.11.2026): a row the history brought without a signature over it has its author's tile, as
        // in the conversation (ChatGroupController.configureGroupEntry).
        let tile: AirTileView.Style = knownName == nil
            ? .unconfirmed
            : .person(initials: AirInitials.from(name), tone: tone)
        // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7): as the conversation colours it.
        return (name, nil, AirBubbleFill.other.nameColor(tone: AirTone.color(at: tone), inGroup: true), tile)
    }

    /// What the entry of a message says and shows: its words without the reply and mention markup of the wire, the
    /// quote of the message it answers, and the photo, the video or the place it shows in place of words. The words
    /// stay as they came, a forward header with them; `entries` draws the header as the conversation does.
    static func content(of message: OCTMessageAbstract,
                        markReply: ReplyMarker = { reply, _ in reply })
        -> (text: String, reply: MessageReplyHelper.ReplyMeta?, media: ChatPreviewEntry.Media?) {
        if let messageText = message.messageText {
            let reply = markReply(MessageReplyHelper.parse(messageText.text).reply, message)
            // KHANDAQ (#109): clean visible body in the peek bubbles, not the reply/mention wire markup. KHANDAQ (task
            // 50, MSG-44): the first part of a whole with the words of the whole, as the conversation shows it.
            let body = GroupWholeShown.plainBody(of: message) ?? messageText.text ?? ""
            // A place as the conversation writes it: its coordinates under its map (populateTextModel).
            if let place = LocationMessage.parse(body) {
                return (String(format: "%.5f, %.5f", place.latitude, place.longitude),
                        reply,
                        .location(latitude: place.latitude, longitude: place.longitude))
            }
            return (body, reply, nil)
        }
        if let file = message.messageFile {
            // KHANDAQ (28.11.2026): a file sent as a reply quotes the message it answers, as in the conversation.
            let reply = markReply(MessageReplyHelper.parse(file.replyHeader).reply, message)
            if let media = media(of: file, outgoing: message.isOutgoing()) {
                return ("", reply, media)
            }
            // KHANDAQ (inbox #141): a voice note by what it is, as the list and the notifications; it read its file's name,
            // the group's id in one from Android. Any other file it shows no picture of, a photo not here among them,
            // keeps its name, as in the conversation.
            if PushPreview.Kind(rawValue: OCTPushPreview.kind(forFileName: file.fileName)) == .voice {
                return (String(localized: "voice_message_label"), reply, nil)
            }
            let fileName = NameDisplay.isolate(NameDisplay.fileName(file.fileName))
            let key = message.isOutgoing() ? "chat_outgoing_file" : "chat_incoming_file"
            return (String(localized: key) + " \(fileName)", reply, nil)
        }
        if let call = message.messageCall {
            // As in the list and the transcript; an answered call read "No answer" or "Missed call" here (stage 5).
            return (ChatListContent.callPreview(call, outgoing: message.isOutgoing()).text, nil, nil)
        }
        return ("", nil, nil)
    }

    /// The photo or the video a file message shows in the conversation (maybeLoadImageForCellAtPath): only a file
    /// that is all here, or ours. Any other file, a voice note among them, the conversation shows by its name too, and
    /// so does the preview a file that is gone from the device, rather than an empty box.
    static func media(of file: OCTMessageFile, outgoing: Bool) -> ChatPreviewEntry.Media? {
        guard outgoing || file.fileType == .ready,
              let path = file.filePath(), !path.isEmpty,
              FileManager.default.fileExists(atPath: path) else {
            return nil
        }
        let uti = ChatFileMediaLoader.inferredUTI(for: file)
        let type = (uti ?? "") as CFString
        // Voice before video: an .m4a is an MPEG-4 to UTTypeConformsTo, and isVideoFile takes it (inlineMediaSize).
        if UTTypeConformsTo(type, kUTTypeAudio) || VoiceMessageHelper.isVoiceMessage(fileName: file.fileName, filePath: path) {
            return nil
        }
        // KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): an AVIF only where the device decodes it.
        if ChatFileMediaLoader.isDrawnImage(uti: uti, fileName: file.fileName) {
            return .photo(path: path, pixelSize: ChatFileMediaLoader.imagePixelSize(at: path))
        }
        if ChatFileMediaLoader.isVideoFile(uti: uti, fileName: file.fileName) {
            // A video's own size is read from its track, which on the main thread hung the conversation on iOS 26
            // (inlineMediaSize): the frame the conversation has already read gives it, or the box stays 4:3.
            return .video(path: path, pixelSize: ChatFileMediaLoader.cachedPreview(for: path)?.image.size)
        }
        return nil
    }

    /// The box of a photo or a video: its shape as in the conversation (LoadingImageView.previewBox), 4:3 for one of
    /// a shape not known yet, as there.
    static func mediaBox(for pixelSize: CGSize?) -> CGSize {
        let known = pixelSize.flatMap { $0.width > 0 && $0.height > 0 ? $0 : nil }
        let box = LoadingImageView.previewBox(for: known ?? CGSize(width: 4, height: 3))
        return CGSize(width: (box.width * Constants.mediaScale).rounded(), height: (box.height * Constants.mediaScale).rounded())
    }

    /// The box of the map of a place: the conversation's snapshot, as wide as a photo of 4:3 here.
    static var mapBox: CGSize {
        let snapshot = ChatBaseTextCell.mapSnapshotSize
        let width = mediaBox(for: nil).width
        return CGSize(width: width, height: (width * snapshot.height / snapshot.width).rounded())
    }
}

extension ChatPreviewController: UITableViewDataSource {
    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return entries.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: BubbleCell.reuseId, for: indexPath) as! BubbleCell
        cell.configure(entry: entries[indexPath.row], theme: theme)
        return cell
    }
}

/// An entry of the preview as a bubble (AirBubble.swift), read only: the name, the forwarded line, the quote, the picture
/// and the words, with the author's tile beside it; a large emoji without a bubble; a notice of the group on a service plate.
private final class BubbleCell: UITableViewCell {
    static let reuseId = "ChatPreviewBubbleCell"

    private let bubble = UIView()
    private let fillView = AirBubbleFillView()
    private let authorLabel = UILabel()
    private let forwardedLabel = UILabel()
    private let quoteView = ChatReplyQuoteView()
    private let mediaView = UIImageView()
    /// The corners of the bubble over its picture: the preview is drawn on the ground of the log alone.
    private let mediaCover = AirBubbleCoverView()
    /// The corners of its picture in the bubble's fill: the picture stands 4 in from the bubble's edges, as in the
    /// conversation (docs/MEDIA-BOX.md section 4, BubbleView.pictureCorners).
    private let mediaCorners = AirBubbleCoverView()
    private let mediaGlyph = UIImageView()
    /// KHANDAQ (redesign v2, C05): a video's length with the play glyph before it, as in the conversation.
    private let durationBadge = AirMediaLengthView()
    private let label = UILabel()
    private let tileView = AirTileView(side: KQSize.tileSender)
    private let noticePlate = AirServicePlateView()
    private var entry = ChatPreviewEntry(text: "", side: .notice)
    private var isLargeEmoji = false
    private var mediaBox = CGSize.zero
    /// The picture the cell shows, by its file or its place: one read late goes on only while the cell still shows it.
    private var shownMediaKey: String?

    override init(style: UITableViewCellStyle, reuseIdentifier: String?) {
        super.init(style: style, reuseIdentifier: reuseIdentifier)

        selectionStyle = .none
        backgroundColor = .clear
        contentView.backgroundColor = .clear

        authorLabel.font = KQFont.font(.label, weight: 600)
        authorLabel.numberOfLines = 2
        forwardedLabel.font = KQFont.font(.label)
        forwardedLabel.numberOfLines = 2
        label.numberOfLines = 0
        quoteView.isUserInteractionEnabled = false
        noticePlate.label.font = KQFont.font(.caption)

        mediaView.contentMode = .scaleAspectFill
        mediaView.clipsToBounds = true
        mediaGlyph.contentMode = .center

        [fillView, mediaView, mediaCorners, mediaCover, mediaGlyph, durationBadge, authorLabel, forwardedLabel, quoteView, label].forEach { bubble.addSubview($0) }
        [tileView, bubble, noticePlate].forEach { contentView.addSubview($0) }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(entry: ChatPreviewEntry, theme: Theme) {
        self.entry = entry
        let isNotice = entry.side == .notice
        noticePlate.isHidden = !isNotice
        bubble.isHidden = isNotice
        noticePlate.show(isNotice ? entry.text : "", ink: KQColor.ink2)

        // A photo or a video has no words of its own; the coordinates of a place are the caption of its map.
        let isPlace: Bool
        if case .location? = entry.media {
            isPlace = true
        }
        else {
            isPlace = false
        }
        // KHANDAQ (task 27): the words as drawn, without the emoji the rules hide.
        let forwarded = MessageReplyHelper.forwardedParts(entry.text)
        let shownBody = EmojiShown.line(forwarded.body)
        let emoji = entry.media == nil && entry.reply == nil && !entry.isPrivate && !isNotice
            ? AirLargeEmoji.emoji(of: EmojiShown.drawn(entry.text)) : nil
        isLargeEmoji = emoji != nil
        fillView.isHidden = isLargeEmoji
        forwardedLabel.text = forwarded.line
        forwardedLabel.textColor = entry.fill.meta
        forwardedLabel.isHidden = isNotice || forwarded.line == nil
        label.isHidden = isNotice || entry.text.isEmpty
        let font = isLargeEmoji ? BubbleView.emojiFont() : isPlace ? KQFont.tabular(KQFont.font(.caption)) : KQFont.font(.body)
        let note = emoji == nil && EmojiShown.showsHiddenNote(forwarded.body)
        if emoji == nil && !isPlace && !note && !isNotice {
            // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 2): a picture of the bubble draws the words as it does.
            label.attributedText = BubbleView.formattedWords(shownBody, font: font, bold: KQFont.font(.body, weight: 600),
                                                             fill: entry.fill, rightToLeftInterface: airRunsRightToLeft)
        }
        else {
            label.attributedText = BubbleView.aligned(emoji ?? shownBody,
                                                      font: font,
                                                      color: isPlace || note ? entry.fill.meta : entry.fill.ink,
                                                      rightToLeftInterface: airRunsRightToLeft)
        }
        authorLabel.text = entry.author
        authorLabel.accessibilityLabel = entry.spokenAuthor
        authorLabel.textColor = entry.authorColor
        authorLabel.isHidden = entry.author == nil

        if let style = entry.tile {
            tileView.configure(style: style, photo: entry.tilePhoto)
        }
        tileView.isHidden = entry.tile == nil || !entry.showsTile

        quoteView.show(on: entry.fill)
        quoteView.bind(meta: isNotice ? nil : entry.reply, theme: theme, inGroup: entry.inGroup)
        configureMedia(entry.media)
        setNeedsLayout()
    }

    // MARK: Layout

    private func row(logWidth: CGFloat) -> AirBubbleRow {
        return AirBubbleRow(logWidth: logWidth,
                            side: entry.bubbleSide,
                            hasTile: entry.tile != nil,
                            rightToLeft: airRunsRightToLeft,
                            tablet: false,
                            category: UIApplication.shared.preferredContentSizeCategory)
    }

    private func layout(in row: AirBubbleRow) -> AirBubbleLayout {
        var parts = AirBubbleParts()
        if !mediaView.isHidden {
            parts.picture = CGSize(width: min(mediaBox.width, AirBubbleLayout.pictureRoom(row.widest)), height: mediaBox.height)
        }
        // What stands over the picture keeps the bubble's padding, its caption stands 10 in (MEDIA-BOX.md section 4).
        let room = CGSize(width: AirBubbleLayout.innerOver(widest: row.widest, picture: parts.picture?.width),
                          height: CGFloat.greatestFiniteMagnitude)
        let under = CGSize(width: AirBubbleLayout.inner(widest: row.widest, picture: parts.picture?.width),
                           height: CGFloat.greatestFiniteMagnitude)
        parts.name = authorLabel.isHidden ? nil : authorLabel.sizeThatFits(room)
        if isLargeEmoji {
            return AirBubbleLayout(emoji: label.sizeThatFits(room), name: parts.name, meta: nil,
                                   atRight: row.side.standsAtRight(rightToLeft: row.rightToLeft), rightToLeft: row.rightToLeft)
        }
        parts.forwarded = forwardedLabel.isHidden ? nil : forwardedLabel.sizeThatFits(room)
        parts.quote = quoteView.isHidden ? nil : quoteView.sizeThatFits(room)
        parts.text = label.isHidden ? nil : label.sizeThatFits(parts.picture == nil ? room : under)
        return AirBubbleLayout(parts: parts, widest: row.widest, rightToLeft: row.rightToLeft)
    }

    override func systemLayoutSizeFitting(_ targetSize: CGSize,
                                          withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
                                          verticalFittingPriority: UILayoutPriority) -> CGSize {
        let insets = AirBubbleMetrics.rowInsets(entry.runPlace)
        let height: CGFloat
        if entry.side == .notice {
            let widest = AirServicePlate.widest(logWidth: targetSize.width)
            height = noticePlate.sizeThatFits(CGSize(width: widest, height: CGFloat.greatestFiniteMagnitude)).height
        }
        else {
            height = layout(in: row(logWidth: targetSize.width)).size.height
        }
        return CGSize(width: targetSize.width, height: insets.top + height + insets.bottom)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let width = contentView.bounds.width
        let insets = AirBubbleMetrics.rowInsets(entry.runPlace)
        guard entry.side != .notice else {
            let size = noticePlate.sizeThatFits(CGSize(width: AirServicePlate.widest(logWidth: width), height: CGFloat.greatestFiniteMagnitude))
            noticePlate.frame = CGRect(x: ((width - size.width) / 2).rounded(.down), y: insets.top, width: size.width, height: size.height)
            return
        }
        let row = self.row(logWidth: width)
        let layout = self.layout(in: row)
        bubble.frame = CGRect(x: row.x(width: layout.size.width), y: insets.top, width: layout.size.width, height: layout.size.height)
        tileView.frame = CGRect(x: row.tileX, y: bubble.frame.maxY - KQSize.tileSender, width: KQSize.tileSender, height: KQSize.tileSender)

        let corners = AirBubbleCorners.of(side: entry.bubbleSide, place: entry.runPlace, rightToLeft: row.rightToLeft, height: layout.size.height)
        fillView.frame = bubble.bounds
        fillView.show(entry.fill.ground, corners: corners)
        authorLabel.frame = layout.name ?? .zero
        forwardedLabel.frame = layout.forwarded ?? .zero
        quoteView.frame = layout.quote ?? .zero
        label.frame = layout.text ?? .zero
        mediaCover.isHidden = layout.picture == nil
        mediaCorners.isHidden = layout.picture == nil
        guard let picture = layout.picture else {
            return
        }
        mediaView.frame = picture
        let painted = layout.pictureGround ?? picture
        mediaCorners.frame = painted
        mediaCorners.show(entry.fill.ground, corners: BubbleView.pictureRound(painted.size))
        mediaCover.frame = bubble.bounds
        mediaCover.showCorners(of: bubble, corners, cut: [mediaView, mediaCorners])
        mediaGlyph.frame = picture
        placeDuration(in: picture, rightToLeft: row.rightToLeft)
    }

    /// The length of a video on its plate, in the top start corner of its picture.
    private func placeDuration(in picture: CGRect, rightToLeft: Bool) {
        let size = durationBadge.sizeThatFits(.zero)
        durationBadge.frame = CGRect(x: rightToLeft ? picture.maxX - KQSpace.x6 - size.width : picture.minX + KQSpace.x6,
                                     y: picture.minY + KQSpace.x6,
                                     width: size.width,
                                     height: size.height)
    }

    private func configureMedia(_ media: ChatPreviewEntry.Media?) {
        mediaView.image = nil
        mediaGlyph.image = nil
        durationBadge.text = nil
        durationBadge.isHidden = true

        guard let media = media else {
            shownMediaKey = nil
            mediaView.isHidden = true
            mediaGlyph.isHidden = true
            return
        }

        let box: CGSize
        switch media {
            case .photo(let path, let pixelSize):
                box = ChatPreviewController.mediaBox(for: pixelSize)
                shownMediaKey = path
                if let image = ChatPreviewController.thumbnails.object(forKey: path as NSString) {
                    mediaView.image = image
                }
                else {
                    loadPhoto(at: path, maxSide: max(box.width, box.height))
                }
            case .video(let path, let pixelSize):
                box = ChatPreviewController.mediaBox(for: pixelSize)
                shownMediaKey = path
                if let preview = ChatFileMediaLoader.cachedPreview(for: path) {
                    showVideoFrame(preview)
                }
                else {
                    showVideoGlyph(onFrame: false)
                    ChatFileMediaLoader.loadPreview(at: path) { [weak self] preview in
                        guard let self = self, let preview = preview, self.shownMediaKey == path else {
                            return
                        }
                        self.showVideoFrame(preview)
                    }
                }
            case .location(let latitude, let longitude):
                box = ChatPreviewController.mapBox
                let key = ChatBaseTextCell.mapSnapshotKey(latitude: latitude, longitude: longitude) as String
                shownMediaKey = key
                if let map = ChatBaseTextCell.cachedMapSnapshot(latitude: latitude, longitude: longitude) {
                    mediaView.image = map
                }
                else {
                    // The glyph of the conversation's map that is still being made (showLocationMapPlaceholder).
                    mediaGlyph.image = UIImage(systemName: "location",
                                               withConfiguration: UIImage.SymbolConfiguration(pointSize: 20.0, weight: .regular))
                    mediaGlyph.tintColor = entry.fill.meta
                    ChatBaseTextCell.makeMapSnapshot(latitude: latitude, longitude: longitude) { [weak self] map in
                        guard let self = self, self.shownMediaKey == key else {
                            return
                        }
                        self.mediaView.image = map
                        self.mediaGlyph.image = nil
                    }
                }
        }

        mediaBox = box
        mediaView.backgroundColor = entry.fill.plate
        mediaView.isHidden = false
        mediaGlyph.isHidden = false
    }

    /// Reads a photo at the size of its box off the main thread, as the conversation does (loadImageForCellAtIndexPath).
    private func loadPhoto(at path: String, maxSide: CGFloat) {
        let maxPixelSide = maxSide * UIScreen.main.scale
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            guard let image = ChatFileMediaLoader.downsampledImage(at: path, maxPixelSide: maxPixelSide) else {
                return
            }
            ChatPreviewController.thumbnails.setObject(image, forKey: path as NSString)

            DispatchQueue.main.async {
                guard let self = self, self.shownMediaKey == path else {
                    return
                }
                self.mediaView.image = image
            }
        }
    }

    private func showVideoFrame(_ preview: ChatFileMediaLoader.Preview) {
        mediaView.image = preview.image
        showVideoGlyph(onFrame: true)
        durationBadge.text = preview.durationText
        durationBadge.isHidden = (preview.durationText ?? "").isEmpty
        setNeedsLayout()
    }

    /// The play glyph of the conversation's video, white on its frame and in the meta of the plate that waits for it.
    private func showVideoGlyph(onFrame: Bool) {
        mediaGlyph.image = UIImage.templateNamed("chat-file-play-big")
        mediaGlyph.tintColor = onFrame ? KQColor.fixedWhite : entry.fill.meta
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        label.attributedText = nil
        authorLabel.text = nil
        shownMediaKey = nil
        mediaView.image = nil
    }
}
