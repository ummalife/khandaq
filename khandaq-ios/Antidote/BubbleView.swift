// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Accelerate
import UIKit
import SnapKit

/// The text of a bubble. KHANDAQ (owner, 28.11.2026): TextKit 1, whose layout manager says where the last line of the
/// text and its baseline are (BubbleView.layoutTrailingMeta); a copy of a selection leaves out the room kept there.
private final class BubbleTextView: UITextView {
    override func copy(_ sender: Any?) {
        let selection = selectedRange
        guard let text = attributedText, selection.length > 0, NSMaxRange(selection) <= text.length else {
            super.copy(sender)
            return
        }
        let selected = NSMutableAttributedString(attributedString: text.attributedSubstring(from: selection))
        guard BubbleView.removeTrailingMetaRoom(from: selected) else {
            super.copy(sender)
            return
        }
        AppPasteboard.current.string = selected.string
    }
}

/// KHANDAQ (owner, 28.11.2026): which way the last paragraph of a text runs, as the text system lays it out, for where
/// it ends: the time of a transcript entry stands at the end of its text (BubbleView.showTrailingMeta).
enum AirTextDirection {
    private static let cache: NSCache<NSString, NSNumber> = {
        let cache = NSCache<NSString, NSNumber>()
        cache.countLimit = 512
        return cache
    }()

    /// KHANDAQ (task 18, I9): another space opens: the texts of its messages, the keys of the cache, go.
    static func forget() {
        cache.removeAllObjects()
    }

    /// Whether the last paragraph of `text` runs right to left (paragraphRunsRightToLeft); an empty one, after a
    /// text that ends a paragraph, runs as the interface does.
    static func lastParagraphRunsRightToLeft(_ text: NSAttributedString, interfaceRightToLeft: Bool) -> Bool {
        let string = text.string as NSString
        guard string.length > 0 else {
            return interfaceRightToLeft
        }
        let last = string.character(at: string.length - 1)
        // A text that ends a paragraph ends with an empty one.
        if last == 0x0A || last == 0x0D || last == 0x85 || last == 0x2029 {
            return interfaceRightToLeft
        }
        var start = 0
        var end = 0
        var contentsEnd = 0
        string.getParagraphStart(&start, end: &end, contentsEnd: &contentsEnd, for: NSRange(location: string.length - 1, length: 0))
        let paragraph = text.attributedSubstring(from: NSRange(location: start, length: contentsEnd - start))
        return paragraphRunsRightToLeft(paragraph, interfaceRightToLeft: interfaceRightToLeft)
    }

    /// Whether `paragraph` (one paragraph without its separator) runs right to left: by its letters
    /// (paragraphEndsLeft). One of figures without a letter runs left to right, as figures are read in every language,
    /// so a phone number or the coordinates of a place keep their order in an Arabic interface; one of neither
    /// (emoji, signs) runs as the interface does.
    static func paragraphRunsRightToLeft(_ paragraph: NSAttributedString, interfaceRightToLeft: Bool) -> Bool {
        if let endsLeft = paragraphEndsLeft(paragraph) {
            return endsLeft
        }
        if paragraph.string.unicodeScalars.contains(where: { $0.properties.numericType == .decimal }) {
            return false
        }
        return interfaceRightToLeft
    }

    /// Whether `paragraph` (one paragraph without its separator) runs right to left by its own letters, so it ends
    /// at its left. The text system lays it out on one line with a mark after it, without any paragraph style, so the
    /// first letter with a direction decides (the bidirectional algorithm), and the mark stands on the side the
    /// paragraph ends on. nil when the paragraph has no letter to take a direction from (figures, emoji), or is empty.
    static func paragraphEndsLeft(_ paragraph: NSAttributedString) -> Bool? {
        let text = paragraph.string
        guard !text.isEmpty, text.unicodeScalars.contains(where: { $0.properties.isAlphabetic }) else {
            return nil
        }
        let key = text as NSString
        if let known = cache.object(forKey: key) {
            return known.boolValue
        }

        let probe = NSMutableAttributedString(attributedString: paragraph)
        // The direction of the words, not one a style gave them (BubbleView aligns each paragraph by this).
        probe.removeAttribute(.paragraphStyle, range: NSRange(location: 0, length: probe.length))
        let mark = NSTextAttachment()
        mark.bounds = CGRect(x: 0, y: 0, width: 1, height: 1)
        probe.append(NSAttributedString(attachment: mark))
        let storage = NSTextStorage(attributedString: probe)
        let layout = NSLayoutManager()
        let container = NSTextContainer(size: CGSize(width: 1_000_000, height: CGFloat.greatestFiniteMagnitude))
        container.lineFragmentPadding = 0
        layout.addTextContainer(container)
        storage.addLayoutManager(layout)
        layout.ensureLayout(for: container)

        let glyph = layout.glyphIndexForCharacter(at: probe.length - 1)
        var line = NSRange(location: 0, length: 0)
        _ = layout.lineFragmentRect(forGlyphAt: glyph, effectiveRange: &line)
        guard glyph > line.location else {
            return nil
        }
        let words = layout.boundingRect(forGlyphRange: NSRange(location: line.location, length: glyph - line.location), in: container)
        let markRect = layout.boundingRect(forGlyphRange: NSRange(location: glyph, length: 1), in: container)
        guard words.width > 0.5 else {
            return nil
        }
        let endsLeft = markRect.midX < words.midX
        cache.setObject(NSNumber(value: endsLeft), forKey: key)
        return endsLeft
    }
}

/// KHANDAQ (MED-28, DESIGN-media-albums.md 4.1): a picture whose height is its own for each width, not that of its
/// widest taken down in proportion: the grid of an album, as Android measures it (AirEntryMetaLayout.setPicture).
protocol AirBubblePictureSizing: AnyObject {
    /// How large it stands in a bubble that leaves it `room` between the insets.
    func pictureSize(room: CGFloat) -> CGSize
}

/// KHANDAQ (owner, 01.12.2026, #102): the bubble of a text (design/DESIGN.md, "Bubbles: the conversation on every
/// client"): its fill, and in it from the top the name, the private note, the forwarded line, the quote, a picture, a file
/// or a call, and the text, whose last line the meta ends. It is placed by frames: the cell asks how tall it is at the
/// widest the row allows (layout(widest:)), the text system measures the text once for that, and the bubble hugs it. The
/// reactions belong to the bubble: the first piece of its meta (redesign v2, C03), or under it, where the cell puts
/// them, with a picture without a caption, a circle and a large emoji (reactionsStandUnder).
class BubbleView: UIView {
    fileprivate var textView: UITextView!
    fileprivate var mapImageView: UIImageView?
    fileprivate var locationTapRecognizer: UITapGestureRecognizer?
    let fillView = AirBubbleFillView()
    /// The light of an open menu, of a choice and of a message brought up.
    private(set) lazy var light = AirBubbleLight(bubble: self)
    /// The author in the first bubble of another member's run in a group.
    let authorLabel = AirAuthorLabel()
    let replyQuoteView = ChatReplyQuoteView()
    /// KHANDAQ (task 16, stage 2b): the text at the default settings (M, Normal spacing) and the default text size of
    /// the system, whatever the person's and the phone's: a bubble of a theme card is of a fixed size
    /// (design/DESIGN.md, "The card, measured").
    var drawsAtDefaultText = false
    /// "Forwarded from" and the name, on a line of their own.
    let forwardedLabel = UILabel()
    // KHANDAQ (#192, 0.2.61): the reactions under the text, as chips (AirReactionChipsView). KHANDAQ (redesign v2,
    // C03): inside the bubble, the first piece of its meta, but where reactionsStandUnder says (homeReactions).
    let reactionsView = AirReactionChipsView()
    /// Where the row holds the chips under the bubble while they stand in the meta.
    private weak var reactionsHome: UIView?
    // KHANDAQ (owner, 28.11.2026): the line "Relayed from history, sender not verified" under a group entry is gone:
    // the owner found the yellow notice would annoy people. Every row from a client that does not sign (the desktop)
    // carried it. A synced row still never notifies (NotificationCoordinator), and an author whose signing key went
    // stale is still not named (ChatGroupController+Air, KQ-03).
    //
    // KHANDAQ (owner, 28.11.2026): the end of an entry, "edited", its time and our mark (AirEntryMeta), at the
    // trailing edge of the text's last line or on a line of its own under it (showTrailingMeta).
    private var trailingMeta: AirEntryMeta?
    /// The width the text keeps after its last character for the meta: the gap and the meta.
    private var trailingMetaRoom: CGFloat = 0
    /// Between the end of the text and the meta.
    private var trailingMetaGap: CGFloat = 0
    /// The size of the meta, and how far its baseline is from its top.
    private var trailingMetaSize = CGSize.zero
    private var trailingMetaBaseline: CGFloat = 0
    /// Whether the room starts a line of its own: the text's last paragraph runs against the interface (Arabic in a
    /// Russian row), so it ends at the far edge and its last line has no room at the trailing one.
    private var trailingMetaOwnLine = false
    /// The direction of the interface the room was laid out for.
    private var trailingMetaRightToLeft = false
    /// The mark the characters of the room carry, so the text can be set again without a second room.
    fileprivate static let trailingMetaRoomKey = NSAttributedString.Key("KQTrailingMetaRoom")
    // KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): a private message in the feed of a group says
    // on its first line who sees it, behind a small lock, in the private colour.
    fileprivate let privateNoteRow = UIStackView()
    fileprivate let privateNoteLabel = UILabel()
    fileprivate var mentionTapRecognizer: UITapGestureRecognizer?
    /// A tap on a member the text names (showText), with the member's key in the group.
    var onMentionTap: ((String) -> Void)?
    /// KHANDAQ (21.12.2026): a tap on a chip of the reactions, with its emoji.
    var onReactionTap: ((String) -> Void)?
    // KHANDAQ (#100): keep the quote view's tap handler in sync no matter the assignment order.
    // The cell sets onReplyQuoteTap AFTER calling bindReplyQuote, so without this didSet the quote's
    // onTap was left nil (set to the then-nil handler inside bindReplyQuote) and tapping a reply quote
    // did nothing in both 1:1 and group chats.
    var onReplyQuoteTap: (() -> Void)? {
        didSet {
            replyQuoteView.onTap = onReplyQuoteTap
        }
    }
    var onLocationTap: (() -> Void)?

    /// The map of a place, as wide and as tall as its snapshot where the bubble allows.
    private static let mapSize = ChatBaseTextCell.mapSnapshotSize

    // MARK: Fill and shape

    /// Whose the bubble is and where it stands in its run, for its corners.
    private(set) var side = AirBubbleSide.other
    private(set) var runPlace = AirBubbleRunPlace.alone
    /// What fills the bubble; its parts take the inks that go with it.
    private(set) var fill = AirBubbleFill.other
    /// KHANDAQ (owner, 01.12.2026, bubbles): one to three emoji and nothing else stand without a bubble (AirLargeEmoji),
    /// the meta on a service plate under them.
    private(set) var isLargeEmoji = false {
        didSet {
            if isLargeEmoji != oldValue {
                fillView.isHidden = isLargeEmoji || standsBare
                setNeedsText()
            }
        }
    }
    /// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a circle stands without a bubble: its picture alone, the
    /// meta on a service plate at its lower end corner, the name and the quote above it, no wider than it.
    var standsBare = false {
        didSet {
            if standsBare != oldValue {
                fillView.isHidden = isLargeEmoji || standsBare
                pictureCover?.isHidden = pictureView == nil || standsBare
                pictureCorners?.isHidden = pictureView == nil || standsBare
                setNeedsText()
                invalidateBubbleLayout()
            }
        }
    }

    func show(side: AirBubbleSide, runPlace: AirBubbleRunPlace, fill: AirBubbleFill) {
        self.side = side
        self.runPlace = runPlace
        setNeedsLayout()
        guard fill != self.fill else {
            return
        }
        self.fill = fill
        applyFill()
    }

    private func applyFill() {
        forwardedLabel.textColor = fill.meta
        replyQuoteView.show(on: fill)
        bodyView?.show(on: fill)
        pictureGround?.backgroundColor = fill.plate
        if let painted = pictureCorners {
            painted.show(fill.ground, corners: painted.corners)
        }
        mapImageView?.backgroundColor = fill.plate
        mapImageView?.tintColor = fill.meta
        textView.tintColor = fill.link
        textView.linkTextAttributes = [
            NSAttributedStringKey.foregroundColor.rawValue: fill.link,
            NSAttributedStringKey.underlineStyle.rawValue: NSUnderlineStyle.styleSingle.rawValue,
        ]
    }

    /// The corners of the bubble on the screen.
    var corners: AirBubbleCorners {
        return AirBubbleCorners.of(side: side, place: runPlace, rightToLeft: interfaceRunsRightToLeft, height: bounds.height)
    }

    // MARK: Text

    /// The text without the room kept for the meta (showTrailingMeta).
    private var words = NSAttributedString()
    /// The text with the room after it, as the text view holds it.
    private var shownText = NSAttributedString()
    /// Whether the text view is still to take the text (flushText): it takes it once for all the changes of a row, as it
    /// lays a text out and looks for its links each time it takes one.
    private var textIsStale = false
    /// KHANDAQ (X-6): the words carry their links already: they were found on the words as typed, before Hide the marks
    /// took marks out of them (docs/TEXT-FORMATTING.md section 3.6), and moved with the words.
    private var wordsCarryLinks = false
    /// KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, Not sent): the line "not sent" under the words of a caption of
    /// ours that did not go with its file (captionNotSentLine). It is no word of the caption: `text` and
    /// `attributedText` leave it out.
    var showsCaptionNotSent = false {
        didSet {
            if showsCaptionNotSent != oldValue {
                setNeedsText()
            }
        }
    }

    var text: String? {
        get {
            return words.string
        }
        set {
            showText(newValue ?? "")
        }
    }

    var attributedText: NSAttributedString? {
        get {
            return words
        }
        set {
            locationCoordinates = nil
            wordsCarryLinks = false
            words = newValue ?? NSAttributedString()
            setNeedsText()
        }
    }

    /// Shows `text` in the bubble's ink, with the members it names bolder (a tap on one runs onMentionTap) and what a
    /// search found lit; a large emoji in its own size.
    /// KHANDAQ (task 27): `hiddenNote`, the line "Emoji hidden" of a text with nothing visible left, in the meta ink.
    /// KHANDAQ (X-6, docs/TEXT-FORMATTING.md): `formatted`, the words of a message or a caption, drawn as Settings >
    /// Chats > Text formatting says, the quote lines under every choice; never a name, a file's or a system line.
    func showText(_ text: String, mentions: [(range: NSRange, key: String)] = [], searched: String? = nil, largeEmoji: Bool = false,
                  hiddenNote: Bool = false, formatted: Bool = false) {
        locationCoordinates = nil
        wordsCarryLinks = false
        let shown = NSMutableAttributedString(string: text)
        // KHANDAQ (task 16, stage 4): message text at the person's size, weight and line spacing (KQTypeScale).
        let settings = drawsAtDefaultText ? AppearanceText() : ThemeAppearance.text
        let textTraits = drawsAtDefaultText ? UITraitCollection(preferredContentSizeCategory: .large) : traitCollection
        let color = hiddenNote ? fill.meta : fill.ink
        shown.addAttributes(largeEmoji ? [.foregroundColor: color, .font: BubbleView.emojiFont()]
                                : BubbleView.messageType(settings, traits: textTraits, color: color),
                            range: NSRange(location: 0, length: shown.length))
        var format: TextFormat.Shown?
        if formatted && !largeEmoji && !hiddenNote {
            let found = TextFormat.shown(text, links: WebAddress.find(in: text), mentions: mentions.map { $0.range },
                                         mode: ChatWordsLook.textFormatting)
            if found.any {
                format = found
                BubbleView.applyFormat(found, to: shown, regular: KQTypeScale.messageFont(settings, traits: textTraits),
                                       bold: KQTypeScale.messageFont(settings, weight: 600, traits: textTraits),
                                       inks: fill.textInks)
            }
        }
        if !mentions.isEmpty {
            let bold = KQTypeScale.messageFont(settings, weight: 600, traits: textTraits)
            for mention in mentions where NSMaxRange(mention.range) <= shown.length {
                shown.addAttributes([.font: bold, BubbleView.mentionKeyAttribute: mention.key], range: mention.range)
            }
            installMentionTap()
        }
        if let format = format, format.hidden.contains(true) {
            // The links of the words as typed, before the marks go: everything set on the words moves with them.
            for link in ChatMessageLinks.shown(in: text) where NSMaxRange(link.range) <= shown.length {
                shown.addAttribute(.link, value: link.url, range: link.range)
            }
            BubbleView.dropHidden(format, from: shown)
            wordsCarryLinks = true
        }
        // KHANDAQ (MSG-13, docs/CHAT-SEARCH.md sections 2 and 3): what a search found, in the words as they are drawn
        // (the marks a format hides are no longer among them), last, so that nothing set after it takes its ink. The
        // line "Emoji hidden" is no word of the message: nothing in it is marked.
        if let query = searched, !hiddenNote {
            let bold = KQTypeScale.messageFont(settings, weight: 600, traits: textTraits)
            let strong: ((UIFont) -> UIFont)? = largeEmoji ? nil : { BubbleView.strongFont($0, bold: bold) }
            MessageSearchHighlighter.mark(shown, query: query, strong: strong)
        }
        isLargeEmoji = largeEmoji
        words = shown
        setNeedsText()
    }

    /// The type of a message's words in `color`: the person's size, weight and line spacing (KQTypeScale).
    private static func messageType(_ settings: AppearanceText, traits: UITraitCollection,
                                    color: UIColor) -> [NSAttributedString.Key: Any] {
        var attributes: [NSAttributedString.Key: Any] = [
            .foregroundColor: color,
            .font: KQTypeScale.messageFont(settings, traits: traits),
        ]
        if settings.spacing != .normal {
            let paragraph = NSMutableParagraphStyle()
            paragraph.lineHeightMultiple = KQTypeScale.lineMultiple(settings.spacing)
            attributes[.paragraphStyle] = paragraph
        }
        return attributes
    }

    /// The type of a large emoji: `KQSize.emojiPhone`, in proportion with the message size.
    static func emojiFont() -> UIFont {
        return UIFont.systemFont(ofSize: UIFontMetrics(forTextStyle: .body).scaledValue(for: KQSize.emojiPhone))
    }

    /// KHANDAQ (owner, 28.11): the coordinates under a place's map, nil for any other text. They are the map's
    /// caption, small grey figures, rather than a message of body size.
    private var locationCoordinates: String?

    func showLocationCoordinates(_ coordinates: String) {
        isLargeEmoji = false
        locationCoordinates = coordinates
        words = NSAttributedString(string: coordinates, attributes: [.font: KQFont.tabular(KQFont.font(.caption)), .foregroundColor: fill.meta])
        setNeedsText()
    }

    private func setNeedsText() {
        textIsStale = true
        invalidateBubbleLayout()
    }

    var selectable: Bool {
        get {
            return textView.isSelectable
        }
        set {
            textView.isSelectable = newValue
        }
    }

    /// KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 2.3): no word stays chosen: a double tap on the words reacts and
    /// chooses none (QuickReactionTaps).
    func clearTextSelection() {
        if textView.selectedRange.length > 0 {
            textView.selectedRange = NSRange(location: 0, length: 0)
        }
    }

    // MARK: Parts

    /// The author in the bubble, or none. `opens` is the member's sheet. `spoken` is what VoiceOver says of the name's
    /// button where it says more than the name shows (KHANDAQ, redesign v2, C06: the role of a founder or a moderator,
    /// heard and not shown, as on Android since W1); nil says the name.
    func showAuthor(_ author: String?, spoken: String? = nil, color: UIColor, opens: ((UIView) -> Void)?) {
        if let author = author, !author.isEmpty {
            AirEntryMetrics.show(author: author, color: color, in: authorLabel)
            authorLabel.isHidden = false
            authorLabel.opens(opens, name: spoken.flatMap { $0.isEmpty ? nil : $0 } ?? author)
        }
        else {
            authorLabel.text = nil
            authorLabel.isHidden = true
            authorLabel.opens(nil, name: "")
        }
        invalidateBubbleLayout()
    }

    /// The line of a forwarded message, or none.
    func showForwarded(_ line: String?) {
        if line != nil {
            forwardedLabel.font = KQTypeScale.font(.forwardLine)
            forwardedLabel.numberOfLines = UIApplication.shared.preferredContentSizeCategory.isAccessibilityCategory ? 0 : 2
        }
        forwardedLabel.text = line
        forwardedLabel.isHidden = line == nil
        invalidateBubbleLayout()
    }

    func setLocationMapImage(_ image: UIImage?) {
        if let image = image {
            showMapTile(image, fills: true)
        }
        else {
            mapImageView?.image = nil
            detectLinks(true)
            removeLocationTapRecognizer()
            showPicture(nil)
        }
    }

    /// KHANDAQ (location row): holds the place of a map whose snapshot is still being made. The table
    /// measures a row when the cell is set up and the snapshot comes later, so without the tile the row
    /// was measured for the coordinates alone and the map, when it came, was drawn over the rows below.
    /// The tile has the size the snapshot will have and the glyph of "Location" in the attachment menu,
    /// so a snapshot that never comes (no network) still leaves a place to tap and open in Maps.
    func showLocationMapPlaceholder() {
        let glyph = UIImage(systemName: "location",
                            withConfiguration: UIImage.SymbolConfiguration(pointSize: 20.0, weight: .regular))
        showMapTile(glyph, fills: false)
    }

    private func showMapTile(_ image: UIImage?, fills: Bool) {
        ensureMapImageView()
        mapImageView?.contentMode = fills ? .scaleAspectFill : .center
        mapImageView?.image = image
        detectLinks(false)
        installLocationTapRecognizer()
        showPicture(mapImageView, size: BubbleView.mapSize)
    }

    /// The coordinates under a map are no link.
    private func detectLinks(_ detects: Bool) {
        guard detects != detectsLinks else {
            return
        }
        detectsLinks = detects
        setNeedsText()
    }
    private var detectsLinks = true

    // MARK: Attachments

    /// The picture of the bubble, the map of a place, a photo, a video or an album, and how large it is where the bubble
    /// has the room; nil for none. KHANDAQ (redesign v2, docs/MEDIA-BOX.md version 2 section 4): it stands 4 in from
    /// the bubble's edges with corners of 12 (AirBubbleLayout); it filled the bubble from edge to edge.
    private(set) var pictureView: UIView?
    private var pictureSize = CGSize.zero
    /// The strip a picture narrower than its room stands on, and the corners of the bubble over the picture. Made on
    /// first use. The square corners of a picture 4 in stand a little past the round of the bubble's corners of 16, so
    /// the bubble's corners still cover them (in the log's ground, or cut over a wallpaper that is not flat).
    private var pictureGround: UIView?
    private var pictureCover: AirBubbleCoverView?
    /// KHANDAQ (redesign v2, MEDIA-BOX.md section 4): the corners of the picture (or of its strip), rounded 12, painted
    /// in the bubble's fill around them, under the bubble's own corners. Made with the picture.
    private(set) var pictureCorners: AirBubbleCoverView?
    /// What stands between the paddings over the text or instead of it: a file, a voice note, a call; nil for none.
    private(set) var bodyView: (UIView & AirBubbleBody)?

    func showPicture(_ picture: UIView?, size: CGSize = .zero) {
        let hadPicture = pictureView != nil
        if pictureView !== picture {
            pictureView?.isHidden = true
            pictureView = picture
        }
        pictureSize = size
        if let picture = picture {
            if picture.superview !== self {
                insertSubview(picture, aboveSubview: fillView)
            }
            picture.isHidden = false
            if pictureCover == nil {
                let cover = AirBubbleCoverView()
                insertSubview(cover, aboveSubview: picture)
                pictureCover = cover
            }
            if pictureCorners == nil, let cover = pictureCover {
                let corners = AirBubbleCoverView()
                insertSubview(corners, belowSubview: cover)
                pictureCorners = corners
            }
            // Over a picture that came again (a row set up anew) and under the bubble's corners.
            if let corners = pictureCorners, let index = subviews.index(of: picture),
               let at = subviews.index(of: corners), at < index {
                insertSubview(corners, aboveSubview: picture)
            }
        }
        pictureCover?.isHidden = picture == nil || standsBare
        pictureCorners?.isHidden = picture == nil || standsBare
        if hadPicture != (picture != nil) {
            setNeedsText()
        }
        invalidateBubbleLayout()
    }

    func showBody(_ body: (UIView & AirBubbleBody)?) {
        let hadBody = bodyView != nil
        if bodyView !== body {
            bodyView?.isHidden = true
            bodyView = body
        }
        if let body = body {
            if body.superview !== self {
                insertSubview(body, belowSubview: textView)
            }
            body.isHidden = false
            body.show(on: fill)
        }
        if hadBody != (body != nil) {
            setNeedsText()
        }
        invalidateBubbleLayout()
    }

    func bindReplyQuote(_ meta: MessageReplyHelper.ReplyMeta?, theme: Theme, inGroup: Bool = false) {
        replyQuoteView.bind(meta: meta, theme: theme, inGroup: inGroup)
        replyQuoteView.onTap = onReplyQuoteTap
        invalidateBubbleLayout()
    }

    // KHANDAQ (#192): show/hide the reaction chips. None hides them.
    func bindReactions(_ chips: [AirReactionChip]) {
        reactionsView.bind(chips)
        reactionsView.isHidden = chips.isEmpty
        // KHANDAQ (redesign v2, C03): chips inside the bubble are a piece of its meta, which is measured again.
        trailingMeta?.invalidateIntrinsicContentSize()
        invalidateBubbleLayout()
    }

    /// KHANDAQ (redesign v2, C03; design/DESIGN.md, "Reactions inside the bubble"): whether the chips stand under the
    /// bubble, as before: under a large emoji and a circle, and under a photo, a video or an album without a caption,
    /// whose meta is on a plate over it or ends the line of the file's actions. Anywhere else they are the first piece
    /// of the meta, before "edited", the time and our mark.
    var reactionsStandUnder: Bool {
        return trailingMeta == nil || isLargeEmoji || standsBare || (pictureView != nil && words.length == 0)
    }

    /// Puts the chips where reactionsStandUnder says: into the meta, or back where the row holds them under the bubble.
    private func homeReactions() {
        let inside = !reactionsStandUnder
        let holder = inside ? trailingMeta : nil
        if let held = reactionsView.superview as? AirEntryMeta, held !== holder {
            held.hold(nil)
            reactionsHome?.addSubview(reactionsView)
        }
        reactionsView.inside = inside
        if let meta = holder, reactionsView.superview !== meta {
            reactionsHome = reactionsView.superview ?? reactionsHome
            meta.hold(reactionsView)
        }
    }

    /// The widest the meta may be in a bubble at most `widest` wide: the room between its paddings, over its picture.
    private func metaWidest(_ widest: CGFloat) -> CGFloat {
        let picture = pictureView == nil ? nil : shownPictureSize(widest: widest).width
        return AirBubbleLayout.inner(widest: widest, picture: picture)
    }

    /// The picture in a bubble at most `widest` wide, between its insets: a bubble narrower than the picture takes it
    /// down in proportion (docs/MEDIA-BOX.md section 2, rule 4); KHANDAQ (MED-28) one with a height of its own for each
    /// width says how large it stands (AirBubblePictureSizing).
    private func shownPictureSize(widest: CGFloat) -> CGSize {
        let room = AirBubbleLayout.pictureRoom(widest)
        if let sizing = pictureView as? AirBubblePictureSizing {
            return sizing.pictureSize(room: room)
        }
        return MediaBox.within(pictureSize, room: room)
    }

    /// KHANDAQ (redesign v2, C03): the chips where the bubble has them now, and the meta measured for a bubble at most
    /// `widest` wide, its chips wrapped in it: the text keeps the room the meta takes now.
    private func fitMeta(widest: CGFloat) {
        homeReactions()
        guard let meta = trailingMeta else {
            return
        }
        meta.widest = metaWidest(widest)
        let size = meta.intrinsicContentSize
        let baseline = meta.firstBaselineOffset
        guard size != trailingMetaSize || baseline != trailingMetaBaseline else {
            return
        }
        trailingMetaSize = size
        trailingMetaBaseline = baseline
        trailingMetaRoom = trailingMetaGap + size.width
        setNeedsText()
    }

    /// The note over a private message of a group, or nil for any other message.
    func bindPrivateNote(_ note: String?) {
        privateNoteLabel.text = note
        privateNoteRow.isHidden = note == nil
        invalidateBubbleLayout()
    }

    /// The key a mention of a member carries in the text it is drawn in.
    static let mentionKeyAttribute = NSAttributedString.Key("KQMentionKey")

    private func installMentionTap() {
        guard mentionTapRecognizer == nil else {
            return
        }
        let recognizer = UITapGestureRecognizer(target: self, action: #selector(handleMentionTap(_:)))
        recognizer.delegate = self
        textView.addGestureRecognizer(recognizer)
        mentionTapRecognizer = recognizer
    }

    /// KHANDAQ (01.12.2026): the address of the link of the text under `point`, in the bubble's coordinates, as
    /// ChatMessageLinks finds it; nil off a link and for the coordinates under a map. Copy Link of the menu copies it.
    /// KHANDAQ (MSG-17): the link the finger is on wins over one it is only near (4 points around each), so that of two
    /// links on lines one above the other, a wrapped one too, the press takes the one it is on and not the first.
    func link(at point: CGPoint) -> String? {
        guard locationCoordinates == nil, let text = text, !text.isEmpty else {
            return nil
        }
        let touch = convert(point, to: textView)
        var near: String?
        for link in carriedOrFoundLinks(in: text) {
            guard let start = textView.position(from: textView.beginningOfDocument, offset: link.range.location),
                  let end = textView.position(from: start, offset: link.range.length),
                  let range = textView.textRange(from: start, to: end) else {
                continue
            }
            let rects = textView.selectionRects(for: range).compactMap { ($0 as? UITextSelectionRect)?.rect }
            if rects.contains(where: { $0.contains(touch) }) {
                return link.address
            }
            if near == nil, rects.contains(where: { $0.insetBy(dx: -4, dy: -4).contains(touch) }) {
                near = link.address
            }
        }
        return near
    }

    /// The links Copy Link finds: those the words carry (Hide the marks took marks out of them), else ChatMessageLinks'.
    private func carriedOrFoundLinks(in text: String) -> [ChatMessageLink] {
        guard wordsCarryLinks else {
            return ChatMessageLinks.links(in: text)
        }
        var links: [ChatMessageLink] = []
        words.enumerateAttribute(.link, in: NSRange(location: 0, length: words.length), options: []) { value, range, _ in
            guard value != nil else {
                return
            }
            links.append(ChatMessageLink(range: range, address: (words.string as NSString).substring(with: range)))
        }
        return links
    }

    // MARK: Text formatting

    /// KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 5): the styles of `format` on `words`, which hold the words as typed
    /// in the message font: bold at weight 600, italic in the face's italic or slanted where it has none, underline and
    /// strike in the colour of the words, code in IBM Plex Mono (Plex Sans Arabic after it) on the bubble's plate in its
    /// ink; a quote line in the bubble's meta colour, set first so that a link, a mention and code keep theirs.
    /// KHANDAQ (inbox #185): by `inks`, the bubble's (AirBubbleFill.textInks) or those of the page (AirTextInks.page).
    static func applyFormat(_ format: TextFormat.Shown, to words: NSMutableAttributedString, regular: UIFont, bold: UIFont,
                            inks: AirTextInks) {
        let length = min(words.length, format.styles.count)
        var at = 0
        while at < length {
            guard format.quote[at] else {
                at += 1
                continue
            }
            var end = at
            while end < length && format.quote[end] {
                end += 1
            }
            words.addAttribute(.foregroundColor, value: inks.quiet, range: NSRange(location: at, length: end - at))
            at = end
        }
        at = 0
        while at < length {
            let styles = format.styles[at]
            var end = at + 1
            while end < length && format.styles[end] == styles {
                end += 1
            }
            if !styles.isEmpty {
                let range = NSRange(location: at, length: end - at)
                var attributes: [NSAttributedString.Key: Any] = [:]
                var font = styles.contains(.bold) ? bold : regular
                if styles.contains(.code) {
                    font = monoFont(size: regular.pointSize, medium: styles.contains(.bold)) ?? font
                    attributes[.backgroundColor] = inks.plate
                    attributes[.foregroundColor] = inks.ink
                }
                if styles.contains(.italic) {
                    // The face's own italic where it has one (the system's), else slanted.
                    if let descriptor = font.fontDescriptor.withSymbolicTraits(font.fontDescriptor.symbolicTraits.union(.traitItalic)),
                       UIFont(descriptor: descriptor, size: font.pointSize).fontName.lowercased().contains("italic") {
                        font = UIFont(descriptor: descriptor, size: font.pointSize)
                    } else {
                        attributes[.obliqueness] = BubbleView.slant
                    }
                }
                if styles.contains(.underline) {
                    attributes[.underlineStyle] = NSUnderlineStyle.styleSingle.rawValue
                }
                if styles.contains(.strike) {
                    attributes[.strikethroughStyle] = NSUnderlineStyle.styleSingle.rawValue
                }
                attributes[.font] = font
                words.addAttributes(attributes, range: range)
            }
            at = end
        }
    }

    /// The slant of an italic a face does not carry (Plex comes without one).
    static let slant: CGFloat = 0.2

    /// Takes the units `format` leaves out out of `words`, the last first; what is set on the others moves with them.
    static func dropHidden(_ format: TextFormat.Shown, from words: NSMutableAttributedString) {
        var end = min(words.length, format.hidden.count)
        while end > 0 {
            guard format.hidden[end - 1] else {
                end -= 1
                continue
            }
            var start = end - 1
            while start > 0 && format.hidden[start - 1] {
                start -= 1
            }
            words.deleteCharacters(in: NSRange(location: start, length: end - start))
            end = start
        }
    }

    /// KHANDAQ (MSG-13): `font` at the weight of a message's strong words, for what a search found in them: code in
    /// Plex Mono's medium, as bold code is; an italic in the italic of `bold` where the face has one (else its slant
    /// stays, an attribute of its own); the rest in `bold`, which bold words and a mention already have.
    static func strongFont(_ font: UIFont, bold: UIFont) -> UIFont {
        if [400, 500].compactMap({ KQFont.postScriptName(family: "mono", weight: $0) }).contains(font.fontName) {
            return monoFont(size: font.pointSize, medium: true) ?? font
        }
        if font.fontName.lowercased().contains("italic"),
           let descriptor = bold.fontDescriptor.withSymbolicTraits(bold.fontDescriptor.symbolicTraits.union(.traitItalic)) {
            let italic = UIFont(descriptor: descriptor, size: bold.pointSize)
            if italic.fontName.lowercased().contains("italic") {
                return italic
            }
        }
        return bold
    }

    /// IBM Plex Mono at `size`, its medium for bold code, with Plex Sans Arabic after it for the script it lacks.
    static func monoFont(size: CGFloat, medium: Bool) -> UIFont? {
        guard let mono = KQFont.postScriptName(family: "mono", weight: medium ? 500 : 400) else {
            return nil
        }
        var attributes: [UIFontDescriptor.AttributeName: Any] = [.name: mono]
        if let arabic = KQFont.postScriptName(family: "arabic", weight: medium ? 500 : 400) {
            attributes[.cascadeList] = [UIFontDescriptor(fontAttributes: [.name: arabic])]
        }
        let font = UIFont(descriptor: UIFontDescriptor(fontAttributes: attributes), size: size)
        return font.fontName == mono ? font : nil
    }

    /// KHANDAQ (inbox #185): whether a tap at `point`, in the bubble's coordinates, is one of its words' own: on a link
    /// or on a member it names (AirEditedMark leaves it to them).
    func wordsTakeTap(at point: CGPoint) -> Bool {
        return link(at: point) != nil || (onMentionTap != nil && mentionKey(at: convert(point, to: textView)) != nil)
    }

    /// The key of the mention under `point`, in the text view's coordinates, nil when it is on anything else.
    fileprivate func mentionKey(at point: CGPoint) -> String? {
        guard let text = textView.attributedText, text.length > 0,
              let position = textView.closestPosition(to: point) else {
            return nil
        }
        let offset = textView.offset(from: textView.beginningOfDocument, to: position)
        // The caret nearest to the touch may stand after the character touched.
        for index in [offset, offset - 1] where index >= 0 && index < text.length {
            var range = NSRange(location: 0, length: 0)
            guard let key = text.attribute(BubbleView.mentionKeyAttribute, at: index, effectiveRange: &range) as? String,
                  let start = textView.position(from: textView.beginningOfDocument, offset: range.location),
                  let end = textView.position(from: start, offset: range.length),
                  let textRange = textView.textRange(from: start, to: end) else {
                continue
            }
            let rects = textView.selectionRects(for: textRange).compactMap { ($0 as? UITextSelectionRect)?.rect }
            if rects.contains(where: { $0.insetBy(dx: -4, dy: -4).contains(point) }) {
                return key
            }
        }
        return nil
    }

    @objc fileprivate func handleMentionTap(_ recognizer: UITapGestureRecognizer) {
        if let key = mentionKey(at: recognizer.location(in: textView)) {
            onMentionTap?(key)
        }
    }

    // MARK: Meta

    /// KHANDAQ (owner, 28.11.2026): ends the text with `meta` (AirEntryMeta), as Telegram ends a message with its time:
    /// at the trailing edge of the text's last line when that line leaves the gap and the meta free, otherwise on a
    /// line of its own under the text, at the same edge. The text keeps the room for it after its last character, an
    /// empty attachment as wide as the gap and the meta and as tall as the meta: the text system wraps it with the
    /// text, so the bubble is measured with the meta wherever it goes, and layoutSubviews puts the meta on the room's
    /// line. A cell calls it last; setting the text again keeps the room. Under a large emoji and over a picture the meta
    /// stands on its plate, and beside a file or a call it stands by itself: no text keeps room for it there.
    func showTrailingMeta(_ meta: AirEntryMeta, gap: CGFloat) {
        if trailingMeta !== meta {
            trailingMeta?.removeFromSuperview()
            trailingMeta = meta
            addSubview(meta)
        }
        // The meta runs the way the row does: in a right-to-left row the mark stands at the far left.
        if semanticContentAttribute != .unspecified {
            meta.semanticContentAttribute = semanticContentAttribute
        }
        meta.isHidden = false
        meta.ground = metaGround
        trailingMetaGap = gap
        homeReactions()
        meta.widest = metaWidest(widest)
        trailingMetaSize = meta.intrinsicContentSize
        trailingMetaBaseline = meta.firstBaselineOffset
        trailingMetaRoom = gap + trailingMetaSize.width
        setNeedsText()
    }

    /// Whether no text holds the meta: a picture, a file or a call has none under it.
    private var metaStandsFree: Bool {
        return !isLargeEmoji && words.length == 0 && (pictureView != nil || bodyView != nil)
    }

    /// What the meta stands on.
    private var metaGround: AirMarkGround {
        if isLargeEmoji || standsBare {
            return .service
        }
        return metaStandsFree && pictureView != nil && bodyView == nil ? .picture : .bubble(fill)
    }

    var interfaceRunsRightToLeft: Bool {
        return airRunsRightToLeft
    }

    /// Gives the text view the text now rather than at the next layout, once the row has shown all it shows
    /// (AirBubbleEntry.showMeta): whatever reads the text view of a row before it is laid out reads what it will show.
    func commitText() {
        flushText()
    }

    /// Gives the text view the text as it is now, each paragraph at its side, with the room for the meta after the last
    /// character (showTrailingMeta) where the text holds the meta.
    private func flushText() {
        guard textIsStale else {
            return
        }
        textIsStale = false
        let text = NSMutableAttributedString(attributedString: words)
        if detectsLinks && locationCoordinates == nil && !wordsCarryLinks {
            // KHANDAQ (MSG-17): the links of the words, as Copy Link finds them (ChatMessageLinks.shown), where
            // docs/LINKS.md section 16 ends a web address: the system's took the sign of the sentence after it
            // ("https://example.com/page:"). KHANDAQ (decision X-4): these are all its links; the system's data
            // detectors are off.
            for link in ChatMessageLinks.shown(in: words.string) {
                text.addAttribute(.link, value: link.url, range: link.range)
            }
        }
        if showsCaptionNotSent, text.length > 0 {
            text.append(BubbleView.captionNotSentLine())
        }
        let rightToLeft = interfaceRunsRightToLeft
        trailingMetaRightToLeft = rightToLeft
        BubbleView.alignParagraphs(of: text, rightToLeftInterface: rightToLeft)
        if let meta = trailingMeta, trailingMetaRoom > 0, !isLargeEmoji, !metaStandsFree {
            appendRoom(for: meta, to: text, rightToLeft: rightToLeft)
        }
        shownText = text
        textView.attributedText = text
    }

    private func appendRoom(for meta: AirEntryMeta, to text: NSMutableAttributedString, rightToLeft: Bool) {
        // The room has the meta's type, so a line of its own is as tall as the meta, and the paragraph of the text.
        var attributes: [NSAttributedString.Key: Any] = [
            .font: meta.timeLabel.font ?? KQTypeScale.font(.messageMeta),
            BubbleView.trailingMetaRoomKey: true,
        ]
        if text.length > 0, let paragraph = text.attribute(.paragraphStyle, at: text.length - 1, effectiveRange: nil) {
            attributes[.paragraphStyle] = paragraph
        }

        // The end of a paragraph that runs against the interface (Arabic in a Russian row, Russian in an Arabic one)
        // is at the far edge: its last line has no room at the trailing one. KHANDAQ (redesign v2, C03): a meta whose
        // chips wrap takes a line of its own too, as its lines over the time would climb into the words.
        trailingMetaOwnLine = meta.spansLines
            || AirTextDirection.lastParagraphRunsRightToLeft(text, interfaceRightToLeft: rightToLeft) != rightToLeft
        // A line separator keeps the room's line in the paragraph, with its direction; a zero width space lets the
        // room wrap alone when the last word leaves too little after it.
        text.append(NSAttributedString(string: trailingMetaOwnLine ? "\u{2028}" : "\u{200B}", attributes: attributes))
        let attachment = NSTextAttachment()
        attachment.image = BubbleView.emptyImage
        let descent = trailingMetaSize.height - trailingMetaBaseline
        attachment.bounds = CGRect(x: 0, y: -descent, width: trailingMetaRoom, height: trailingMetaSize.height)
        let room = NSMutableAttributedString(attachment: attachment)
        room.addAttributes(attributes, range: NSRange(location: 0, length: room.length))
        text.append(room)
    }

    /// KHANDAQ (owner, 28.11.2026): each paragraph of an entry stands at the side its own direction starts from, as on
    /// Android and the desktop: an Arabic one at the right in an English interface, an English one at the left in an
    /// Arabic interface (AirTextDirection.paragraphRunsRightToLeft). The natural alignment of a text view follows the
    /// language of the app instead: it left an Arabic paragraph at the left of an English row, with its time on the
    /// line under it at the right.
    private static func alignParagraphs(of text: NSMutableAttributedString, rightToLeftInterface: Bool) {
        let string = text.string as NSString
        let options: NSString.EnumerationOptions = [.byParagraphs, .substringNotRequired]
        string.enumerateSubstrings(in: NSRange(location: 0, length: string.length), options: options) { _, range, enclosing, _ in
            let paragraph = text.attributedSubstring(from: range)
            let rightToLeft = AirTextDirection.paragraphRunsRightToLeft(paragraph, interfaceRightToLeft: rightToLeftInterface)
            let current = text.attribute(.paragraphStyle, at: enclosing.location, effectiveRange: nil) as? NSParagraphStyle
            let style = (current?.mutableCopy() as? NSMutableParagraphStyle) ?? NSMutableParagraphStyle()
            style.baseWritingDirection = rightToLeft ? .rightToLeft : .leftToRight
            style.alignment = rightToLeft ? .right : .left
            text.addAttribute(.paragraphStyle, value: style, range: enclosing)
        }
    }

    /// `text` in one type and colour with each paragraph at its side, as the bubbles have it.
    static func aligned(_ text: String, font: UIFont, color: UIColor, rightToLeftInterface: Bool) -> NSAttributedString {
        let words = NSMutableAttributedString(string: text, attributes: [.font: font, .foregroundColor: color])
        alignParagraphs(of: words, rightToLeftInterface: rightToLeftInterface)
        return words
    }

    /// KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 2): `aligned`, the words of a message formatted as the bubble
    /// formats them, for a picture of the bubble (the preview of a chat).
    static func formattedWords(_ text: String, font: UIFont, bold: UIFont, fill: AirBubbleFill,
                               rightToLeftInterface: Bool) -> NSAttributedString {
        let words = NSMutableAttributedString(string: text, attributes: [.font: font, .foregroundColor: fill.ink])
        let format = TextFormat.shown(text, links: WebAddress.find(in: text), mode: ChatWordsLook.textFormatting)
        if format.any {
            applyFormat(format, to: words, regular: font, bold: bold, inks: fill.textInks)
            dropHidden(format, from: words)
        }
        alignParagraphs(of: words, rightToLeftInterface: rightToLeftInterface)
        return words
    }

    /// KHANDAQ (inbox #185): the words of a version of a message out of its bubble (AirEditHistoryController), drawn as
    /// a bubble draws a message's: in the person's type, formatted, with their links, each paragraph at its side, in the
    /// inks of the page; `hiddenNote`, the line "Emoji hidden".
    static func pageWords(_ text: String, hiddenNote: Bool, traits: UITraitCollection,
                          rightToLeftInterface: Bool) -> NSAttributedString {
        let settings = ThemeAppearance.text
        let inks = AirTextInks.page
        let type = messageType(settings, traits: traits, color: hiddenNote ? inks.quiet : inks.ink)
        let words = NSMutableAttributedString(string: text, attributes: type)
        if !hiddenNote {
            // The links of the words as typed, before a hidden mark goes: what is set on the words moves with them.
            for link in ChatMessageLinks.shown(in: text) where NSMaxRange(link.range) <= words.length {
                words.addAttribute(.link, value: link.url, range: link.range)
            }
            let format = TextFormat.shown(text, links: WebAddress.find(in: text), mode: ChatWordsLook.textFormatting)
            if format.any {
                applyFormat(format, to: words, regular: KQTypeScale.messageFont(settings, traits: traits),
                            bold: KQTypeScale.messageFont(settings, weight: 600, traits: traits), inks: inks)
                dropHidden(format, from: words)
            }
        }
        alignParagraphs(of: words, rightToLeftInterface: rightToLeftInterface)
        return words
    }

    /// Takes the room for the meta out of `text`; says whether it had one.
    @discardableResult
    fileprivate static func removeTrailingMetaRoom(from text: NSMutableAttributedString) -> Bool {
        var ranges = [NSRange]()
        text.enumerateAttribute(trailingMetaRoomKey, in: NSRange(location: 0, length: text.length), options: []) { value, range, _ in
            if value != nil {
                ranges.append(range)
            }
        }
        for range in ranges.reversed() {
            text.deleteCharacters(in: range)
        }
        return !ranges.isEmpty
    }

    private static let emptyImage: UIImage = {
        let format = UIGraphicsImageRendererFormat.default()
        format.opaque = false
        return UIGraphicsImageRenderer(size: CGSize(width: 1, height: 1), format: format).image { _ in }
    }()

    /// KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, Not sent): the line "not sent" of a caption
    /// (showsCaptionNotSent), as Android's air_caption_not_sent: a paragraph of its own under the words, a little apart
    /// from them, the alert mark, a gap and the words, in the danger ink and the type of a caption. Each paragraph takes
    /// its side after it (alignParagraphs), and the room of the meta comes after it (appendRoom).
    private static func captionNotSentLine() -> NSAttributedString {
        let font = KQFont.font(.caption)
        let paragraph = NSMutableParagraphStyle()
        paragraph.paragraphSpacingBefore = KQSpace.x2
        let attributes: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: KQColor.danger,
                                                         .paragraphStyle: paragraph]
        let line = NSMutableAttributedString(string: "\n")
        if let icon = AirIcon.image("alert")?.withTintColor(KQColor.danger, renderingMode: .alwaysOriginal) {
            let mark = NSTextAttachment()
            mark.image = icon
            let side = KQSize.iconSmall
            mark.bounds = CGRect(x: 0, y: (font.capHeight - side) / 2, width: side, height: side)
            line.append(NSAttributedString(attachment: mark))
            let gap = NSTextAttachment()
            gap.image = emptyImage
            gap.bounds = CGRect(x: 0, y: 0, width: KQSpace.x4, height: 1)
            line.append(NSAttributedString(attachment: gap))
        }
        line.append(NSAttributedString(string: String(localized: "air_delivery_failed")))
        line.addAttributes(attributes, range: NSRange(location: 0, length: line.length))
        return line
    }

    /// A row turned the other way after its text was set (the in-app language, a test that mirrors it) keeps the room
    /// for its meta where the new direction needs it.
    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            trailingMeta?.semanticContentAttribute = semanticContentAttribute
            invalidateBubbleLayout()
            if interfaceRunsRightToLeft != trailingMetaRightToLeft {
                setNeedsText()
            }
        }
    }

    // MARK: Layout

    private var known: (widest: CGFloat, rightToLeft: Bool, layout: AirBubbleLayout)?
    /// The widest the bubble was last asked to be.
    private var widest: CGFloat = KQSize.textMeasure

    /// What the bubble shows has changed: it is measured again.
    fileprivate func invalidateBubbleLayout() {
        known = nil
        setNeedsLayout()
    }

    /// The size of the bubble and where its parts stand when it may be `widest` wide; measured once for what it shows.
    func layout(widest: CGFloat) -> AirBubbleLayout {
        self.widest = widest
        let rightToLeft = interfaceRunsRightToLeft
        // A row measured before it stands in its window takes the window's direction with it.
        if rightToLeft != trailingMetaRightToLeft {
            textIsStale = true
        }
        fitMeta(widest: widest)
        flushText()
        if let known = known, known.widest == widest, known.rightToLeft == rightToLeft {
            return known.layout
        }
        let made = isLargeEmoji ? measureLargeEmoji(widest: widest)
            : (standsBare && pictureView != nil ? measureBare(widest: widest) : measure(widest: widest))
        known = (widest, rightToLeft, made)
        setNeedsLayout()
        return made
    }

    private func measure(widest: CGFloat) -> AirBubbleLayout {
        var parts = AirBubbleParts()
        if pictureView != nil {
            // KHANDAQ (docs/MEDIA-BOX.md section 2, rule 4): a bubble narrower than its picture takes it down in
            // proportion; an album's grid is drawn at the room instead (MED-28).
            parts.picture = shownPictureSize(widest: widest)
        }
        if metaStandsFree {
            parts.meta = trailingMeta == nil ? nil : trailingMetaSize
            parts.metaBaseline = trailingMeta == nil ? nil : trailingMetaBaseline
            parts.metaWraps = trailingMeta?.spansLines ?? false
        }
        let inner = AirBubbleLayout.inner(widest: widest, picture: parts.picture?.width)
        // What stands over a picture keeps the bubble's padding; what stands under it, 10 in (MEDIA-BOX.md section 4).
        let over = AirBubbleLayout.innerOver(widest: widest, picture: parts.picture?.width)
        let room = CGSize(width: over, height: CGFloat.greatestFiniteMagnitude)
        if !authorLabel.isHidden {
            parts.name = authorLabel.sizeThatFits(room)
        }
        if !privateNoteRow.isHidden {
            parts.note = noteSize(room)
        }
        if !forwardedLabel.isHidden {
            parts.forwarded = forwardedLabel.sizeThatFits(room)
        }
        if !replyQuoteView.isHidden {
            parts.quote = replyQuoteView.sizeThatFits(room)
        }
        if let body = bodyView {
            parts.body = body.bodySize(width: inner, meta: parts.meta ?? .zero)
        }
        if shownText.length > 0 {
            let words = AirBubbleTextMeter.shared.measure(shownText, width: inner)
            parts.text = CGSize(width: words.width, height: words.height)
        }
        return AirBubbleLayout(parts: parts, widest: widest, rightToLeft: interfaceRunsRightToLeft)
    }

    private func measureLargeEmoji(widest: CGFloat) -> AirBubbleLayout {
        let words = AirBubbleTextMeter.shared.measure(shownText, width: widest)
        let name = authorLabel.isHidden ? nil : authorLabel.sizeThatFits(CGSize(width: widest, height: CGFloat.greatestFiniteMagnitude))
        return AirBubbleLayout(emoji: CGSize(width: words.width, height: words.height),
                               name: name,
                               meta: trailingMeta == nil ? nil : trailingMetaSize,
                               atRight: side.standsAtRight(rightToLeft: interfaceRunsRightToLeft),
                               rightToLeft: interfaceRunsRightToLeft)
    }

    /// KHANDAQ (task 26): a circle on no bubble (standsBare): as wide as its picture, the parts above it no wider.
    private func measureBare(widest: CGFloat) -> AirBubbleLayout {
        let side = min(pictureSize.width, widest)
        let room = CGSize(width: side, height: CGFloat.greatestFiniteMagnitude)
        return AirBubbleLayout(bare: CGSize(width: side, height: side),
                               name: authorLabel.isHidden ? nil : authorLabel.sizeThatFits(room),
                               forwarded: forwardedLabel.isHidden ? nil : forwardedLabel.sizeThatFits(room),
                               quote: replyQuoteView.isHidden ? nil : replyQuoteView.sizeThatFits(room),
                               meta: trailingMeta == nil ? nil : trailingMetaSize,
                               atRight: self.side.standsAtRight(rightToLeft: interfaceRunsRightToLeft),
                               rightToLeft: interfaceRunsRightToLeft)
    }

    private func noteSize(_ room: CGSize) -> CGSize {
        let beside = KQSize.iconSmall + privateNoteRow.spacing
        let words = privateNoteLabel.sizeThatFits(CGSize(width: max(0, room.width - beside), height: room.height))
        return CGSize(width: ceil(words.width) + beside, height: max(ceil(words.height), KQSize.iconSmall))
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let layout = self.layout(widest: widest)
        fillView.frame = bounds
        if !isLargeEmoji && !standsBare {
            fillView.show(fill.ground, corners: corners)
        }
        place(authorLabel, layout.name)
        place(privateNoteRow, layout.note)
        place(forwardedLabel, layout.forwarded)
        place(replyQuoteView, layout.quote)
        if let picture = pictureView, let rect = layout.picture {
            picture.frame = rect
            pictureCover?.frame = bounds
        }
        placePictureGround(layout.pictureGround)
        if let picture = pictureView, let shown = layout.pictureGround ?? layout.picture, !standsBare {
            // The corners of the picture, or of its strip, painted in the fill around them (MEDIA-BOX.md section 4).
            pictureCorners?.frame = shown
            pictureCorners?.show(fill.ground, corners: BubbleView.pictureRound(shown.size))
            // The corners over a picture in the ground of the log (`chat-ground`, task 16; the ground its wallpaper
            // moved, stage 3; the chat's own wallpaper, part 2) where that ground is flat, else cut (part 3).
            pictureCover?.showCorners(of: self, corners,
                                      cut: [picture] + [pictureGround, pictureCorners].compactMap { $0 })
        }
        if let body = bodyView, let rect = layout.body {
            body.frame = rect
        }
        textView.isHidden = layout.text == nil
        place(textView, layout.text)
        if let rect = layout.meta {
            trailingMeta?.frame = rect
        }
        else {
            layoutTrailingMeta()
        }
        if light.isOn {
            light.place()
        }
    }

    private func placePictureGround(_ rect: CGRect?) {
        guard let rect = rect else {
            pictureGround?.isHidden = true
            return
        }
        let ground = pictureGround ?? UIView()
        if pictureGround == nil {
            ground.isUserInteractionEnabled = false
            ground.backgroundColor = fill.plate
            insertSubview(ground, aboveSubview: fillView)
            pictureGround = ground
        }
        ground.isHidden = false
        ground.frame = rect
    }

    /// What the light looks like on the bubble as it is now: a bubble that is all picture (nothing over it or under it,
    /// its time over it) takes the scrim over all of it.
    var lightShape: AirBubbleLightShape {
        if isLargeEmoji {
            return .emoji
        }
        let layout = self.layout(widest: widest)
        guard let picture = layout.picture else {
            return .fill
        }
        let inset = AirBubbleMetrics.pictureInset
        return picture.minY == inset && picture.maxY + inset == layout.size.height ? .picture : .fill
    }

    /// The corners of a picture `size` large in its bubble: 12, at most half its sides.
    static func pictureRound(_ size: CGSize) -> AirBubbleCorners {
        return AirBubbleCorners(all: max(0, min(AirBubbleMetrics.pictureRadius, size.width / 2, size.height / 2)))
    }

    /// KHANDAQ (task 16, stage 3, part 3): a bubble laid out before its row joined the log (a row measured first) takes
    /// the corners of the wallpaper it now stands over.
    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window != nil, pictureView != nil {
            setNeedsLayout()
        }
    }

    /// Runs `draw` without the corners of the log's colour over a picture, for a copy of the bubble that stands elsewhere.
    func withoutPictureCover<Result>(_ draw: () -> Result) -> Result {
        let wasHidden = pictureCover?.isHidden ?? true
        pictureCover?.isHidden = true
        defer {
            pictureCover?.isHidden = wasHidden
        }
        return draw()
    }

    private func place(_ view: UIView, _ rect: CGRect?) {
        if let rect = rect, view.frame != rect {
            view.frame = rect
        }
    }

    /// Places the meta on the line of its room, with its baseline on the line's: at the trailing edge of the text
    /// column. Where the words of that line still stand on the trailing side of the room (a direction the guess
    /// missed), the meta takes the room's own place instead, so it never stands over a word.
    private func layoutTrailingMeta() {
        let text = shownText
        guard let meta = trailingMeta, !meta.isHidden, text.length > 0,
              text.attribute(BubbleView.trailingMetaRoomKey, at: text.length - 1, effectiveRange: nil) != nil else {
            return
        }
        // The text view lays its text out at the width the bubble has just given it.
        textView.layoutIfNeeded()
        let layout = textView.layoutManager
        let container = textView.textContainer
        layout.ensureLayout(for: container)
        let glyph = layout.glyphIndexForCharacter(at: text.length - 1)
        var lineGlyphs = NSRange(location: 0, length: 0)
        let line = layout.lineFragmentRect(forGlyphAt: glyph, effectiveRange: &lineGlyphs)
        let room = layout.boundingRect(forGlyphRange: NSRange(location: glyph, length: 1), in: container)
        // TextKit 1 puts the location of an attachment at the bottom of its bounds, not on the baseline: the room is
        // as tall as the meta and stands on the line's baseline as the meta's words should, so the meta takes its
        // top. (The bounding rect of the room is as tall as its whole line.)
        let attachmentSize = layout.attachmentSize(forGlyphAt: glyph)
        let roomHeight = attachmentSize.height > 0 ? attachmentSize.height : trailingMetaSize.height
        let roomTop = line.minY + layout.location(forGlyphAt: glyph).y - roomHeight
        let inset = textView.textContainerInset
        let column = textView.frame
        let width = trailingMetaSize.width

        // The words on the room's line, without the room and the space before it.
        var words: CGRect?
        if glyph > lineGlyphs.location {
            let range = NSRange(location: lineGlyphs.location, length: glyph - lineGlyphs.location)
            let rect = layout.boundingRect(forGlyphRange: range, in: container)
            if rect.width > 0.5 {
                words = rect
            }
        }

        let x: CGFloat
        if let words = words, trailingMetaRightToLeft, room.minX >= words.midX {
            // A line that ends at the right in a right-to-left row: the meta ends the room there.
            x = column.minX + inset.left + room.maxX - width
        }
        else if let words = words, !trailingMetaRightToLeft, room.maxX <= words.midX {
            // A line that ends at the left in a left-to-right row: the meta starts the room there.
            x = column.minX + inset.left + room.minX
        }
        else {
            x = trailingMetaRightToLeft ? column.minX : column.maxX - width
        }
        meta.frame = CGRect(origin: CGPoint(x: x, y: column.minY + inset.top + roomTop), size: trailingMetaSize)
    }

    fileprivate func ensureMapImageView() {
        guard mapImageView == nil else {
            return
        }

        let imageView = UIImageView()
        imageView.contentMode = .scaleAspectFill
        imageView.clipsToBounds = true
        imageView.isUserInteractionEnabled = true
        // Seen only while the snapshot is being made (showLocationMapPlaceholder): the snapshot fills
        // the whole tile.
        imageView.backgroundColor = fill.plate
        imageView.tintColor = fill.meta
        mapImageView = imageView
    }

    fileprivate func installLocationTapRecognizer() {
        guard locationTapRecognizer == nil else {
            return
        }

        let recognizer = UITapGestureRecognizer(target: self, action: #selector(handleLocationTap))
        // KHANDAQ (MSG-45, task 52): on a line that takes the double tap the map waits for it (QuickReactionTaps).
        recognizer.name = QuickReactionTaps.waitsName
        addGestureRecognizer(recognizer)
        locationTapRecognizer = recognizer
    }

    fileprivate func removeLocationTapRecognizer() {
        if let recognizer = locationTapRecognizer {
            removeGestureRecognizer(recognizer)
            locationTapRecognizer = nil
        }
    }

    @objc fileprivate func handleLocationTap() {
        onLocationTap?()
    }

    override init(frame: CGRect) {
        super.init(frame: frame)

        addSubview(fillView)

        if #available(iOS 16.0, *) {
            textView = BubbleTextView(usingTextLayoutManager: false)
        }
        else {
            textView = BubbleTextView()
        }
        textView.backgroundColor = .clear
        textView.isEditable = false
        textView.isScrollEnabled = false
        // KHANDAQ (decision X-4, 10.12.2026, docs/LINKS.md section 16): the words carry their links (ChatMessageLinks.shown),
        // and the system's data detectors find nothing more: no telephone, time, date, place or domain without a scheme,
        // which Android and the desktop do not link either.
        textView.dataDetectorTypes = []
        textView.textContainerInset = .zero
        textView.textContainer.lineFragmentPadding = 0
        // KHANDAQ (inbox #96, 01.12.2026): the text view's links and its room for the meta take no long press.
        textView.delegate = self

        authorLabel.adjustsFontForContentSizeCategory = true
        authorLabel.lineBreakMode = .byTruncatingTail
        authorLabel.isHidden = true

        forwardedLabel.adjustsFontForContentSizeCategory = true
        forwardedLabel.lineBreakMode = .byTruncatingTail
        forwardedLabel.isAccessibilityElement = false
        forwardedLabel.isHidden = true

        privateNoteLabel.font = KQFont.font(.caption)
        privateNoteLabel.adjustsFontForContentSizeCategory = true
        privateNoteLabel.textColor = KQColor.private
        privateNoteLabel.numberOfLines = 0
        let lock = UIImageView(image: AirIcon.image("lock"))
        lock.tintColor = KQColor.private
        lock.contentMode = .scaleAspectFit
        lock.isAccessibilityElement = false
        lock.snp.makeConstraints {
            $0.size.equalTo(KQSize.iconSmall)
        }
        privateNoteRow.axis = .horizontal
        privateNoteRow.alignment = .center
        privateNoteRow.spacing = KQSpace.x4
        privateNoteRow.addArrangedSubview(lock)
        privateNoteRow.addArrangedSubview(privateNoteLabel)
        privateNoteRow.isHidden = true
        privateNoteRow.accessibilityIdentifier = "air.entry.privateNote"

        reactionsView.isHidden = true
        reactionsView.onChipTap = { [weak self] chip in
            self?.onReactionTap?(chip.emoji)
        }

        [authorLabel, privateNoteRow, forwardedLabel, replyQuoteView, textView].forEach { addSubview($0) }
        applyFill()
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}

extension BubbleView: UIGestureRecognizerDelegate {
    /// The tap on a mention starts only on a mention: every other touch of the text stays the text view's.
    override func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard gestureRecognizer === mentionTapRecognizer else {
            return super.gestureRecognizerShouldBegin(gestureRecognizer)
        }
        return onMentionTap != nil && mentionKey(at: gestureRecognizer.location(in: textView)) != nil
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer) -> Bool {
        return gestureRecognizer === mentionTapRecognizer
    }
}

/// KHANDAQ (inbox #96, 01.12.2026): a long press on a message with a link opened the menu of the system, "Copy Image /
/// Save to Photos", over a white block, not the menu of the message (ChatMessageMenu). The text view makes its links
/// and attachments items with a menu of their own: a link gets the preview and the actions of the system, and the room
/// kept for the time at the end of the text (showTrailingMeta, an attachment with an empty image) the menu of an image,
/// with that empty image lifted as its preview. The menu of a message opens on a long press of the log's own (ChatPrivate
/// Controller, ChatGroupController), so no text item has a menu here; a tap on a link still opens it, and a tap on the
/// room does nothing.
extension BubbleView: UITextViewDelegate {
    @available(iOS 17.0, *)
    func textView(_ textView: UITextView,
                  menuConfigurationFor textItem: UITextItem,
                  defaultMenu: UIMenu) -> UITextItem.MenuConfiguration? {
        return nil
    }

    @available(iOS 17.0, *)
    func textView(_ textView: UITextView, primaryActionFor textItem: UITextItem, defaultAction: UIAction) -> UIAction? {
        if case .link = textItem.content {
            return defaultAction
        }
        return nil
    }

    /// Before iOS 17: a tap opens a link; its preview and its actions are not shown.
    func textView(_ textView: UITextView,
                  shouldInteractWith URL: URL,
                  in characterRange: NSRange,
                  interaction: UITextItemInteraction) -> Bool {
        return interaction == .invokeDefaultAction
    }

    func textView(_ textView: UITextView,
                  shouldInteractWith textAttachment: NSTextAttachment,
                  in characterRange: NSRange,
                  interaction: UITextItemInteraction) -> Bool {
        return false
    }
}

// MARK: - KHANDAQ (#192) Telegram-style reaction picker

/// Horizontal floating reaction pill (Telegram-style): a rounded capsule of quick-emoji buttons +
/// a trailing "expand" button for arbitrary emoji. Replaces the old vertical action-sheet picker.
/// Uses only pre-iOS-13 UIKit (target-action, solid background) for deployment-target compatibility.
final class ChatReactionBar: UIView {
    /// KHANDAQ (task 19C, SET-03; task 27): ❤️ 👍 👎 😂 😮 😢 🔥, the faces taken away by Hide emoji of living beings, as
    /// on Android and the desktop; the heart, the hands and the fire stay (the lead, 04.12.2026). The rules decide
    /// (EmojiRules.quickReactions, tools/emoji).
    static func quickReactions(hidingLivingBeings: Bool) -> [String] {
        return EmojiRules.quickReactions(hidingLivingBeings: hidingLivingBeings)
    }

    /// The quick reactions of this device: Settings > Chats > Hide emoji of living beings decides.
    static var quickReactions: [String] {
        return quickReactions(hidingLivingBeings: EmojiShown.hidesLivingBeings)
    }

    var onPick: ((String) -> Void)?
    var onExpand: (() -> Void)?

    static let barHeight: CGFloat = 52
    static func barWidth() -> CGFloat {
        // leading(12) + N*44 + N*4 spacing + expand(34) + trailing(10)
        let n = CGFloat(quickReactions.count)
        return 12 + n * 44 + n * 4 + 34 + 10
    }

    init(currentEmoji: String?, dark: Bool) {
        super.init(frame: .zero)

        backgroundColor = dark ? UIColor(white: 0.16, alpha: 0.98) : UIColor(white: 0.97, alpha: 0.98)
        layer.cornerRadius = ChatReactionBar.barHeight / 2
        layer.masksToBounds = true

        let stack = UIStackView()
        stack.axis = .horizontal
        stack.alignment = .center
        stack.spacing = 4
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.centerY.equalToSuperview()
            $0.leading.equalToSuperview().offset(12)
            $0.trailing.equalToSuperview().offset(-10)
        }

        for emoji in ChatReactionBar.quickReactions {
            let b = UIButton(type: .custom)
            b.setTitle(emoji, for: .normal)
            b.titleLabel?.font = UIFont.systemFont(ofSize: 30)
            b.snp.makeConstraints { $0.width.height.equalTo(44) }
            if emoji == currentEmoji {
                b.backgroundColor = (dark ? UIColor.white : UIColor.black).withAlphaComponent(0.14)
                b.layer.cornerRadius = 22
            }
            // KHANDAQ (MSG-45, task 52, D8): VoiceOver says which one is ours, as the bar shows it.
            b.accessibilityTraits = emoji == currentEmoji ? UIAccessibilityTraitButton | UIAccessibilityTraitSelected
                : UIAccessibilityTraitButton
            b.addTarget(self, action: #selector(emojiTapped(_:)), for: .touchUpInside)
            stack.addArrangedSubview(b)
        }

        // trailing "expand" — opens the full emoji picker for any emoji ("⌄" like Telegram)
        let expand = UIButton(type: .custom)
        expand.setTitle("⌄", for: .normal)
        expand.titleLabel?.font = UIFont.systemFont(ofSize: 22, weight: .semibold)
        expand.setTitleColor(dark ? UIColor.white.withAlphaComponent(0.8) : UIColor.black.withAlphaComponent(0.5), for: .normal)
        expand.backgroundColor = (dark ? UIColor.white : UIColor.black).withAlphaComponent(0.10)
        expand.layer.cornerRadius = 17
        expand.snp.makeConstraints { $0.width.height.equalTo(34) }
        // KHANDAQ (MSG-45, task 52, D8): a name for VoiceOver, which read the glyph alone.
        expand.accessibilityLabel = String(localized: "air_emoji_all")
        expand.addTarget(self, action: #selector(expandTapped), for: .touchUpInside)
        stack.addArrangedSubview(expand)
    }

    @objc private func emojiTapped(_ sender: UIButton) {
        if let emoji = sender.title(for: .normal) {
            onPick?(emoji)
        }
    }

    @objc private func expandTapped() {
        onExpand?()
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }
}

/// KHANDAQ (#G5 reaction-row): one row of the Telegram-style vertical action menu shown beneath the
/// message bubble, alongside the floating reaction bar. Plain UIKit (target-action) for iOS-12 compat.
struct ChatContextMenuAction {
    let title: String
    let systemImageName: String
    let destructive: Bool
    /// KHANDAQ (MSG-45, task 52): the item is what is chosen now (Off of the double-tap reaction), which VoiceOver says.
    let selected: Bool
    let handler: () -> Void
    init(title: String, systemImageName: String, destructive: Bool = false, selected: Bool = false,
         handler: @escaping () -> Void) {
        self.title = title; self.systemImageName = systemImageName; self.destructive = destructive
        self.selected = selected; self.handler = handler
    }
}

/// KHANDAQ (inbox #56, 29.11.2026): where the long-press menu of a message puts its parts, as Telegram does: the reaction
/// bar, under it the message lifted at its own width, under that the card of the actions, all in the room
/// between the top of the screen and the bottom of the log, over the field and the keyboard. The menu used to stand
/// around the message where the log drew it: the bar and the card of a long message were laid over its words, and the
/// rest of it ran on under the field (tester, iOS 1.4.34). The message keeps its place while the whole menu fits there;
/// otherwise the menu moves the least it has to. A message taller than the room left between the bar and the card
/// shows its beginning and fades out at its bottom, never narrower and never scaled. In a room too short
/// for the whole card (a small phone, a keyboard) the card gives way and scrolls, so the message keeps two lines. Pure
/// geometry, so the tests check it without a screen (ChatContextMenuLayoutTest). KHANDAQ (B2, 12.12.2026): the full
/// list of emoji of the expand button stands as the card does, in the place of the bar and the card.
/// KHANDAQ (wave 1, 30.11.2026): how the long-press menu comes and goes, on the motion tokens: it comes from 0.96 of its
/// size and transparent in the state time, the message rising from where the log shows it, and goes by fading in the
/// tap time. With Reduce Motion it only fades, within 120 ms, and the message does not move.
struct ChatMenuMotion: Equatable {
    let duration: TimeInterval
    let startScale: CGFloat
    let movesMessage: Bool

    static func appearing(reduceMotion: Bool) -> ChatMenuMotion {
        if reduceMotion {
            return ChatMenuMotion(duration: min(KQMotion.state, KQMotion.tap), startScale: 1, movesMessage: false)
        }
        return ChatMenuMotion(duration: KQMotion.state, startScale: 0.96, movesMessage: true)
    }

    static func going(reduceMotion: Bool) -> ChatMenuMotion {
        return ChatMenuMotion(duration: KQMotion.tap, startScale: 1, movesMessage: !reduceMotion)
    }
}

struct ChatContextMenuLayout {
    /// Between the room and the safe area, the bottom of the log and the keyboard.
    static let margin = KQSpace.x8
    /// Between the bar, the message and the card.
    static let spacing = KQSpace.x8
    /// Between the bar or the card and the sides of the screen.
    static let sideMargin = KQSpace.x12
    /// The least of a message the menu shows while the card can give way: two lines of body text and the padding of the
    /// bubble over them.
    static let minimumContentHeight: CGFloat = 44 + AirBubbleMetrics.paddingY
    /// The least the card keeps: two of its rows.
    static let minimumCardHeight: CGFloat = 96

    /// The reaction bar; nil for a menu without one.
    let barFrame: CGRect?
    /// The part of the message the menu shows, at the message's own size: its top `contentFrame.height` points; none when
    /// the room leaves no height for it.
    let contentFrame: CGRect
    /// The message is taller than the part shown: its bottom fades out.
    let isClipped: Bool
    /// The card of the actions; lower than its rows when the room is short, and then it scrolls.
    let cardFrame: CGRect

    /// - Parameters:
    ///   - bounds: the bounds of the view the menu stands in.
    ///   - safeArea: its safe area: the status and navigation bars, the home indicator.
    ///   - bottomLimit: the top of what stands at the bottom of the screen in `bounds`: the field with what is over it,
    ///     raised by the keyboard while it is up. Nothing of the menu goes below it; nil leaves only the safe area.
    ///   - message: the message as the log shows it, in `bounds`, at its whole height (it may run off the screen).
    ///   - barSize: the size of the reaction bar; nil for a menu without one.
    ///   - cardSize: the size of the card with all of its rows.
    init(bounds: CGRect, safeArea: UIEdgeInsets, bottomLimit: CGFloat?, message: CGRect, barSize: CGSize?, cardSize: CGSize) {
        let spacing = ChatContextMenuLayout.spacing
        let top = bounds.minY + safeArea.top + ChatContextMenuLayout.margin
        var bottom = bounds.maxY - safeArea.bottom - ChatContextMenuLayout.margin
        if let limit = bottomLimit {
            bottom = min(bottom, limit - ChatContextMenuLayout.margin)
        }
        let barRoom = barSize.map { $0.height + spacing } ?? 0
        // What the message (with the spacing under it) and the card share.
        let shared = bottom - top - barRoom - spacing
        var cardHeight = cardSize.height
        var contentHeight = min(message.height, shared - cardHeight)
        let leastContent = min(message.height, ChatContextMenuLayout.minimumContentHeight)
        if contentHeight < leastContent {
            cardHeight = min(cardSize.height, max(ChatContextMenuLayout.minimumCardHeight, shared - leastContent))
            contentHeight = min(message.height, shared - cardHeight)
        }
        if contentHeight < leastContent {
            // No room for a line of the message: the card takes the room under the bar.
            contentHeight = 0
            cardHeight = max(0, min(cardSize.height, bottom - top - barRoom))
        }
        let messageRoom = contentHeight > 0 ? contentHeight + spacing : 0

        // Where the log shows the message, while the menu fits around it there; else up for the card to stay over the
        // bottom limit, and down for the bar to stay under the top of the room.
        let messageTop = max(top + barRoom, min(message.minY, bottom - cardHeight - messageRoom))

        let left = bounds.minX + safeArea.left + ChatContextMenuLayout.sideMargin
        let right = bounds.maxX - safeArea.right - ChatContextMenuLayout.sideMargin
        func originX(_ preferred: CGFloat, width: CGFloat) -> CGFloat {
            return max(left, min(preferred, right - width))
        }
        barFrame = barSize.map { size in
            let width = min(size.width, right - left)
            return CGRect(x: originX(message.midX - width / 2, width: width), y: messageTop - spacing - size.height,
                          width: width, height: size.height)
        }
        contentFrame = CGRect(x: message.minX, y: messageTop, width: message.width, height: contentHeight)
        isClipped = contentHeight < message.height
        let cardWidth = min(cardSize.width, right - left)
        cardFrame = CGRect(x: originX(message.minX, width: cardWidth), y: messageTop + messageRoom,
                           width: cardWidth, height: cardHeight)
    }
}

/// Presents a `ChatReactionBar` as a floating overlay anchored above (or below) a message bubble,
/// with a tap-catcher backdrop. Also handles "expand": the full list of emoji in the place of the bar and the card
/// (showFullList). One instance per chat controller.
final class ChatReactionPopup: NSObject, UIGestureRecognizerDelegate {
    private var backdrop: UIView?
    private var bar: ChatReactionBar?
    private var menuCard: UIView?
    /// KHANDAQ (inbox #56, 29.11.2026): the rows of the card, which scroll in a room too short for all of them, and the
    /// size of the card with all of them.
    private var menuRows: UIScrollView?
    private var menuCardSize = CGSize.zero
    /// The message lifted over the dim, the window of it the menu shows, and the fade at the bottom of a long one.
    private var lifted: UIView?
    private var liftedFade: UIView?
    /// What the menu stands around and above (presentMenu), and where its parts stand now.
    private var menuMessage = CGRect.zero
    private var menuBottomLimit: CGFloat?
    private var menuLayout: ChatContextMenuLayout?
    private var actionHandlers: [() -> Void] = []
    /// KHANDAQ (MSG-46): what a tap on the line of reactions does once the menu is closed (ChatMenuReactionsLine.open).
    private var reactionsHandler: (() -> Void)?
    /// KHANDAQ (B2, 12.12.2026): the full list of emoji once the expand button of the bar was tapped, in the place of
    /// the bar and the card; the theme the menu was opened in, which the list takes.
    private var fullList: UIView?
    private var menuDark = false
    private var pickHandler: ((String) -> Void)?
    private var dismissHandler: (() -> Void)?

    /// How far the bottom of a message cut short fades into its bubble.
    private static let fadeHeight = KQSpace.x32
    /// The dim under the menu, over all of the screen under the header.
    private static let dim = UIColor.black.withAlphaComponent(0.28) // Telegram-style dim
    /// KHANDAQ (inbox #186): the blur of what the dim of the menu of a message covers.
    private var blur: AirMenuBlurView?

    var isVisible: Bool { return backdrop != nil }

    /// Show the bar above `rect` (message-bubble frame in `host` coordinates).
    func present(in host: UIView, aboveRect rect: CGRect, currentEmoji: String?, dark: Bool,
                 onPick: @escaping (String) -> Void) {
        dismiss(animated: false)
        pickHandler = onPick
        menuDark = dark
        // The full list of emoji stands under the message (showFullList).
        menuMessage = rect

        let backdrop = UIView(frame: host.bounds)
        backdrop.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        backdrop.backgroundColor = ChatReactionPopup.dim
        backdrop.addGestureRecognizer(backdropTap())
        host.addSubview(backdrop)
        self.backdrop = backdrop

        let bar = ChatReactionBar(currentEmoji: currentEmoji, dark: dark)
        bar.onPick = { [weak self] emoji in self?.finish(with: emoji) }
        bar.onExpand = { [weak self] in self?.showFullList() }
        bar.layer.shadowColor = UIColor.black.cgColor
        bar.layer.shadowOpacity = 0.22
        bar.layer.shadowRadius = 12
        bar.layer.shadowOffset = CGSize(width: 0, height: 4)
        bar.layer.masksToBounds = false
        backdrop.addSubview(bar)
        self.bar = bar

        let barW = min(ChatReactionBar.barWidth(), host.bounds.width - 24)
        let barH = ChatReactionBar.barHeight

        var x = rect.midX - barW / 2
        x = max(12, min(x, host.bounds.width - barW - 12))
        let topSafe = host.safeAreaInsets.top + 8
        var y = rect.minY - barH - 8
        if y < topSafe { y = rect.maxY + 8 }
        bar.frame = CGRect(x: x, y: y, width: barW, height: barH)

        ChatReactionPopup.appear([bar], message: nil, messageFrom: .identity, completion: nil)
    }

    /// KHANDAQ (wave 1, 30.11.2026): the parts of the menu come as ChatMenuMotion says, on the out curve of the tokens;
    /// a message shown whole rises from where the log shows it (`messageFrom`). It replaces a spring of its own.
    /// KHANDAQ (inbox #186): the `dim` of the menu of a message comes with them, and the `blur` under it with the dim.
    private static func appear(_ views: [UIView], message: UIView?, messageFrom: CGAffineTransform,
                               dim: UIView? = nil, blur: AirMenuBlurView? = nil, completion: (() -> Void)?) {
        let motion = ChatMenuMotion.appearing(reduceMotion: UIAccessibilityIsReduceMotionEnabled())
        let start = CGAffineTransform(scaleX: motion.startScale, y: motion.startScale)
        for view in views {
            view.alpha = 0
            view.transform = start
        }
        if let message = message, motion.movesMessage {
            message.transform = messageFrom
        }
        dim?.backgroundColor = ChatReactionPopup.dim.withAlphaComponent(0)
        blur?.comeIn(over: motion.duration, on: KQMotion.easeOut)
        let animator = UIViewPropertyAnimator(duration: motion.duration, timingParameters: KQMotion.easeOut)
        animator.isUserInteractionEnabled = true
        animator.addAnimations {
            for view in views {
                view.alpha = 1
                view.transform = .identity
            }
            message?.alpha = 1
            message?.transform = .identity
            dim?.backgroundColor = ChatReactionPopup.dim
        }
        animator.addCompletion { _ in
            completion?()
        }
        animator.startAnimation()
    }

    /// KHANDAQ (#G5 reaction-row): full Telegram-style context popup — the reaction bar ABOVE the
    /// bubble and a vertical action menu BELOW it, over one dimmed tap-to-dismiss backdrop. Reuses the
    /// tested bar/backdrop/expand path; the message stays visible under the light dim (no snapshot).
    /// KHANDAQ (26.11.2026): `showsReactions` false leaves the bar out, for an entry no reaction can reach:
    /// a private message of a group has no id the other side could match (Android `groupRowAddressable`).
    /// KHANDAQ (inbox #56, 29.11.2026): the parts stand where ChatContextMenuLayout puts them, over `bottomLimit` (the
    /// bottom of the log, so the field, what is over it and the keyboard stay clear) and over a keyboard that comes up
    /// while the menu is open. `bubbleSnapshot` is the top of the message at its own size (messageSnapshot).
    func presentMenu(in host: UIView, aroundRect rect: CGRect, currentEmoji: String?, dark: Bool,
                     actions: [ChatContextMenuAction], bubbleSnapshot: UIView? = nil,
                     keepingAbove bottomLimit: CGFloat? = nil,
                     showsReactions: Bool = true,
                     footer: ChatMessageMenuFooter? = nil,
                     reactionsLine: ChatMenuReactionsLine? = nil,
                     deletesIn: String? = nil,
                     onPick: @escaping (String) -> Void,
                     onDismiss: (() -> Void)? = nil) {
        dismiss(animated: false)
        pickHandler = onPick
        dismissHandler = onDismiss
        menuDark = dark

        let backdrop = UIView(frame: host.bounds)
        backdrop.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        backdrop.addGestureRecognizer(backdropTap())
        host.addSubview(backdrop)
        self.backdrop = backdrop
        // KHANDAQ (inbox #186, 21.12.2026): under the menu only the message is clear: what the dim covers is blurred.
        let blur = AirMenuBlurView(under: backdrop, in: host)
        self.blur = blur

        // --- lifted bubble snapshot (Telegram-style): the message sits ABOVE the dim, un-dimmed, between
        // the reaction bar and the action card. Additive — if no snapshot is supplied the real (lightly
        // dimmed) bubble shows through as before. Added first so the bar/card render on top. ---
        // KHANDAQ (inbox #56): the top of the snapshot is shown, and the rest of a long message fades out. KHANDAQ (owner,
        // 01.12.2026, bubbles): the bubble itself, in its own shape with its light (AirLiftedBubbleView); it stood on a
        // plate of the conversation's surface while the messages had no ground of their own.
        if let snapshot = bubbleSnapshot {
            let content = UIView()
            content.clipsToBounds = true
            // Where a long message is cut it closes round, as a bubble does; a message shown whole has its own corners.
            content.layer.maskedCorners = [.layerMinXMaxYCorner, .layerMaxXMaxYCorner]
            snapshot.frame.origin = .zero
            content.addSubview(snapshot)
            let bubble = snapshot as? AirLiftedBubbleView
            if bubble == nil || bubble?.fadeColor != nil {
                let fade = ChatMenuFadeView(into: bubble?.fadeColor ?? KQColor.chatGround)
                content.addSubview(fade)
                liftedFade = fade
            }
            backdrop.addSubview(content)
            self.lifted = content
            bubble?.lightUp()
        }

        // --- reaction bar (above) ---
        let bar: ChatReactionBar? = showsReactions ? ChatReactionBar(currentEmoji: currentEmoji, dark: dark) : nil
        if let bar = bar {
            bar.onPick = { [weak self] emoji in self?.finish(with: emoji) }
            bar.onExpand = { [weak self] in self?.showFullList() }
            bar.layer.shadowColor = UIColor.black.cgColor
            bar.layer.shadowOpacity = 0.22
            bar.layer.shadowRadius = 12
            bar.layer.shadowOffset = CGSize(width: 0, height: 4)
            bar.layer.masksToBounds = false
            backdrop.addSubview(bar)
        }
        self.bar = bar

        // --- action menu card (below) ---
        let card = buildMenuCard(actions: actions, dark: dark, footer: footer, reactionsLine: reactionsLine,
                                 deletesIn: deletesIn)
        backdrop.addSubview(card)
        self.menuCard = card
        menuCardSize = card.bounds.size

        // --- layout --- KHANDAQ (inbox #56): the bar, the message and the card one under another in the room over the
        // bottom of the log (ChatContextMenuLayout). It replaces the card that flipped over the bar when the room
        // under the newest message was short (context-menu-overlap): the menu moves up instead.
        menuMessage = rect
        menuBottomLimit = bottomLimit
        let layout = placeMenu(in: host, bottomLimit: bottomLimit)

        // A message shown whole rises from where the log shows it; the beginning of a long one fades in.
        let lifted = self.lifted
        if layout.isClipped || UIAccessibilityIsReduceMotionEnabled() {
            lifted?.alpha = 0
        }
        let rows = menuRows
        ChatReactionPopup.appear([bar, card].compactMap { $0 },
                                 message: lifted,
                                 messageFrom: layout.isClipped ? .identity : CGAffineTransform(translationX: 0, y: rect.minY - layout.contentFrame.minY),
                                 dim: backdrop, blur: blur,
                                 completion: {
            if rows?.isScrollEnabled == true {
                rows?.flashScrollIndicators()
            }
        })
        NotificationCenter.default.addObserver(self, selector: #selector(keyboardWillChangeFrame(_:)),
                                               name: NSNotification.Name.UIKeyboardWillChangeFrame, object: nil)
    }

    /// KHANDAQ (inbox #56, 29.11.2026): the beginning of a message for the menu (presentMenu): `rect` of `view` from its
    /// top, at most `maxHeight` of it, at its own size. A snapshot of the screen holds only what the screen has drawn,
    /// and a text view draws its lines near the screen alone, so the beginning of a long message whose top was out of
    /// sight came out blank. The view is drawn here instead, and each of its text views of TextKit 1 (the text of a
    /// message) by its layout manager.
    /// KHANDAQ (owner, 01.12.2026, bubbles): the bubble of a message row alone, cut by its own path (AirLiftedBubbleView).
    static func messageSnapshot(of view: UIView, rect: CGRect, maxHeight: CGFloat) -> UIView? {
        if let bubble = (view as? ChatMovableDateCell)?.bubble {
            return AirLiftedBubbleView(bubble, maxHeight: maxHeight)
        }
        let shown = CGRect(x: rect.minX, y: rect.minY, width: rect.width, height: min(rect.height, maxHeight))
        guard shown.width >= 1, shown.height >= 1 else {
            return nil
        }
        let snapshot = UIImageView(image: drawing(of: view, rect: shown))
        snapshot.frame = CGRect(origin: .zero, size: shown.size)
        return snapshot
    }

    /// A picture of `shown` of `view`, cut by `clip` (messageSnapshot).
    static func drawing(of view: UIView, rect shown: CGRect, clip: UIBezierPath? = nil) -> UIImage {
        let texts = textKitOneTextViews(in: view, alpha: view.alpha).filter {
            $0.textView.convert($0.textView.bounds, to: view).intersects(shown)
        }
        return UIGraphicsImageRenderer(bounds: shown, format: UIGraphicsImageRendererFormat.preferred()).image { context in
            clip?.addClip()
            // What a text view drew is left out, so its words are not drawn twice.
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            texts.forEach { $0.textView.layer.isHidden = true }
            view.layer.render(in: context.cgContext)
            texts.forEach { $0.textView.layer.isHidden = false }
            CATransaction.commit()
            // The colours of the words as the view resolves them, in the theme of its window.
            view.traitCollection.performAsCurrent {
                for text in texts {
                    drawText(of: text.textView, alpha: text.alpha, in: view, clippedTo: shown, context: context.cgContext)
                }
            }
        }
    }

    /// The text views under `view` that are shown and draw by TextKit 1, with how opaque they stand. One of TextKit 2 is
    /// left as it drew itself: asking it for its layout manager would turn it to TextKit 1 for good.
    private static func textKitOneTextViews(in view: UIView, alpha: CGFloat) -> [(textView: UITextView, alpha: CGFloat)] {
        var found: [(textView: UITextView, alpha: CGFloat)] = []
        for subview in view.subviews where !subview.isHidden && subview.alpha > 0.01 {
            guard let textView = subview as? UITextView else {
                found += textKitOneTextViews(in: subview, alpha: alpha * subview.alpha)
                continue
            }
            if #available(iOS 16.0, *), textView.textLayoutManager != nil {
                continue
            }
            found.append((textView: textView, alpha: alpha * textView.alpha))
        }
        return found
    }

    /// Draws the lines of `textView` that stand in `rect` of `view`, in the coordinates of `view`.
    private static func drawText(of textView: UITextView, alpha: CGFloat, in view: UIView, clippedTo rect: CGRect,
                                 context: CGContext) {
        let frame = textView.convert(textView.bounds, to: view).intersection(rect)
        guard !frame.isNull, !frame.isEmpty else {
            return
        }
        let inset = textView.textContainerInset
        let origin = textView.convert(CGPoint(x: inset.left, y: inset.top), to: view)
        let layoutManager = textView.layoutManager
        let glyphs = layoutManager.glyphRange(forBoundingRect: frame.offsetBy(dx: -origin.x, dy: -origin.y),
                                              in: textView.textContainer)
        guard glyphs.length > 0 else {
            return
        }
        context.saveGState()
        context.clip(to: frame)
        context.setAlpha(alpha)
        layoutManager.drawBackground(forGlyphRange: glyphs, at: origin)
        layoutManager.drawGlyphs(forGlyphRange: glyphs, at: origin)
        context.restoreGState()
    }

    /// Lays the menu out over `bottomLimit` in `host`, and puts its parts there.
    @discardableResult
    private func placeMenu(in host: UIView, bottomLimit: CGFloat?) -> ChatContextMenuLayout {
        let barSize = bar.map { _ in CGSize(width: ChatReactionBar.barWidth(), height: ChatReactionBar.barHeight) }
        let layout = ChatContextMenuLayout(bounds: host.bounds, safeArea: host.safeAreaInsets, bottomLimit: bottomLimit,
                                           message: menuMessage, barSize: barSize, cardSize: menuCardSize)
        menuLayout = layout
        if let bar = bar, let frame = layout.barFrame {
            place(bar, at: frame)
        }
        if let card = menuCard {
            place(card, at: layout.cardFrame)
            // The rows scroll only in a card lower than they are; a card that holds them all takes a tap at once.
            let scrolls = layout.cardFrame.height < menuCardSize.height - 0.5
            menuRows?.isScrollEnabled = scrolls
            menuRows?.delaysContentTouches = scrolls
        }
        if let lifted = lifted {
            place(lifted, at: layout.contentFrame)
            lifted.isHidden = layout.contentFrame.height <= 0
            lifted.layer.cornerRadius = layout.isClipped ? KQRadius.bubble : 0
            let fadeHeight = min(ChatReactionPopup.fadeHeight, lifted.bounds.height / 2)
            liftedFade?.frame = CGRect(x: 0, y: lifted.bounds.height - fadeHeight, width: lifted.bounds.width, height: fadeHeight)
            liftedFade?.isHidden = !layout.isClipped
        }
        return layout
    }

    /// Puts `view` at `frame` by its bounds and its centre: its appearing may have scaled or moved it, and a transformed
    /// view has no frame of its own.
    private func place(_ view: UIView, at frame: CGRect) {
        view.bounds = CGRect(origin: .zero, size: frame.size)
        view.center = CGPoint(x: frame.midX, y: frame.midY)
    }

    /// KHANDAQ (inbox #56, 29.11.2026): a keyboard that comes up or goes while the menu is open would stand over its lower
    /// part, and the field rises onto it (keyboardLayoutGuide): the bottom of the room rises with the field, and goes
    /// back down with it. (The emoji of the expand button were such a keyboard until B2, 12.12.2026.)
    @objc func keyboardWillChangeFrame(_ notification: Notification) {
        let info = notification.userInfo ?? [:]
        guard let host = backdrop?.superview, menuCard != nil, let screen = host.window?.windowScene?.screen,
              let begin = (info[UIKeyboardFrameBeginUserInfoKey] as? NSValue)?.cgRectValue,
              let end = (info[UIKeyboardFrameEndUserInfoKey] as? NSValue)?.cgRectValue else {
            return
        }
        // What the field stands on: the keyboard, or the bottom of the safe area while the keyboard is down.
        let safeBottom = host.bounds.maxY - host.safeAreaInsets.bottom
        func fieldBottom(over keyboard: CGRect) -> CGFloat {
            let frame = host.convert(keyboard, from: screen.coordinateSpace)
            return frame.height > 0 ? min(safeBottom, frame.minY) : safeBottom
        }
        let limit = (menuBottomLimit ?? safeBottom) - (fieldBottom(over: begin) - fieldBottom(over: end))
        menuBottomLimit = limit
        let duration = (info[UIKeyboardAnimationDurationUserInfoKey] as? NSNumber)?.doubleValue ?? 0.25
        let curve = (info[UIKeyboardAnimationCurveUserInfoKey] as? NSNumber)?.uintValue ?? 7
        UIView.animate(withDuration: duration, delay: 0,
                       options: [UIViewAnimationOptions(rawValue: curve << 16), .beginFromCurrentState],
                       animations: {
            self.placeMenu(in: host, bottomLimit: limit)
        }, completion: nil)
    }

    /// SF Symbol name -> shared (Figma/Material) asset used on both platforms.
    private static let sharedGlyphNames: [String: String] = [
        "arrowshape.turn.up.left": "msg-action-reply",
        "doc.on.doc": "msg-action-copy",
        "pencil": "msg-action-edit",
        "pin": "msg-action-pin",
        "arrowshape.turn.up.right": "msg-action-forward",
        "checkmark.circle": "msg-action-select",
        "trash": "msg-action-delete",
        // KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2): Save to Saved Messages, the kit's bookmark.
        "bookmark": "kq-bookmark",
    ]

    /// KHANDAQ (wave 1, 30.11.2026): the height of a row of the card, and of its footer. Redesign v2: the kit's
    /// row of a menu, `KQSize.menuRow` (54, it was 48).
    static let menuRowHeight: CGFloat = KQSize.menuRow
    static let menuFooterHeight: CGFloat = 40
    /// The least width of the card; longer words make it wider (cardWidth).
    static let menuCardWidth: CGFloat = 250

    /// The danger colour of the tokens on a light or a dark card: Delete, as Telegram draws Leave.
    static func dangerColor(dark: Bool) -> UIColor {
        return KQColor.danger.resolvedColor(with: UITraitCollection(userInterfaceStyle: dark ? .dark : .light))
    }

    /// KHANDAQ (19.12.2026, the RTL audit): Reply and Forward mirror right to left, as the kit's reply and forward do
    /// (their assets are directional), whatever the language the app started in (AirIcon.catalogImage).
    static func sharedGlyph(for systemImageName: String) -> UIImage? {
        guard let assetName = sharedGlyphNames[systemImageName] else {
            return nil
        }
        return AirIcon.catalogImage(assetName)
    }

    /// The shared glyph of `systemImageName` drawn at `side` (an icon of a bar), mirrored as sharedGlyph(for:) is.
    static func sharedGlyph(for systemImageName: String, side: CGFloat) -> UIImage? {
        guard let assetName = sharedGlyphNames[systemImageName] else {
            return nil
        }
        return AirIcon.catalogImage(assetName, side: side)
    }

    /// KHANDAQ (20.12.2026): the shared glyph of `systemImageName` drawn at `side` for an item of a bar, pointing the
    /// way a layout `rightToLeft` or not reads (AirIcon.catalogImage(_:side:rightToLeft:)).
    static func sharedGlyph(for systemImageName: String, side: CGFloat, rightToLeft: Bool) -> UIImage? {
        guard let assetName = sharedGlyphNames[systemImageName] else {
            return nil
        }
        return AirIcon.catalogImage(assetName, side: side, rightToLeft: rightToLeft)
    }

    /// KHANDAQ (wave 1, 30.11.2026): as Telegram draws it: the icon before the words, the card at the sheet radius of
    /// the tokens with the lift of the tokens under it, Delete in the danger colour, and under the rows, past a rule,
    /// the footer of your own message (ChatMessageMenuFooter). KHANDAQ (redesign v2, C03 menu; mockups menu-light and
    /// menu-dark): the kit's card, on the paper at the radius of a card of the phone (16), the icons in the action
    /// colour and the words in ink, Delete both in danger, hairlines of the line token between the rows.
    /// KHANDAQ (task 31, docs/AUTO-DELETE.md 9 rule 4): `deletesIn`, the time left of a message with an end ("Deletes in
    /// 6 days"), a line of its own under the line of delivery, or alone where that has none.
    /// KHANDAQ (MSG-46, docs/MESSAGE-MENU.md 3.6): `reactionsLine`, the line of reactions of a group's message, a row
    /// as an item after the items, past a rule, over the line of the time left.
    private func buildMenuCard(actions: [ChatContextMenuAction], dark: Bool, footer: ChatMessageMenuFooter? = nil,
                               reactionsLine: ChatMenuReactionsLine? = nil, deletesIn: String? = nil) -> UIView {
        let cardW = max(ChatReactionPopup.cardWidth(titles: actions.map { $0.title },
                                                    lines: [footer?.text, deletesIn].compactMap { $0 }),
                        reactionsLine.map { ChatReactionPopup.reactionsRowWidth($0) } ?? 0)
        let rowH = ChatReactionPopup.menuRowHeight
        let footerH: CGFloat = footer == nil ? 0 : ChatReactionPopup.menuFooterHeight
        let reactionsH: CGFloat = reactionsLine == nil ? 0 : rowH
        let deletesH: CGFloat = deletesIn == nil ? 0 : ChatReactionPopup.menuFooterHeight
        let contentH = rowH * CGFloat(actions.count) + reactionsH + footerH + deletesH
        // KHANDAQ (21.12.2026): made with its size. The rows below stretch with it, and in a card that got its size
        // after them they came out twice as high: in a room too short for all of them the last ones hung under the
        // card, out of the reach of a tap, and nothing scrolled.
        let container = UIView(frame: CGRect(x: 0, y: 0, width: cardW, height: contentH))
        container.accessibilityIdentifier = "chat.menu.card"
        container.backgroundColor = ChatReactionPopup.cardFill(dark: dark)
        container.layer.cornerRadius = KQRadius.cardPhone
        container.layer.masksToBounds = false
        container.layer.shadowColor = KQColor.shadow.resolvedColor(with: UITraitCollection(userInterfaceStyle: dark ? .dark : .light)).cgColor
        container.layer.shadowOpacity = 1
        container.layer.shadowOffset = CGSize(width: KQElevation.lift.x, height: KQElevation.lift.y)
        container.layer.shadowRadius = KQElevation.lift.blur / 2

        // KHANDAQ (inbox #56, 29.11.2026): the rows scroll in a card lower than they are, in a room too short for all of
        // them (ChatContextMenuLayout); the card holds them all otherwise, as before.
        let rows = UIScrollView(frame: container.bounds)
        rows.layer.cornerRadius = KQRadius.cardPhone
        rows.clipsToBounds = true
        rows.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        rows.contentInsetAdjustmentBehavior = .never
        rows.showsHorizontalScrollIndicator = false
        container.addSubview(rows)
        menuRows = rows

        let stack = UIStackView()
        stack.axis = .vertical
        stack.spacing = 0
        rows.addSubview(stack)
        stack.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: rows.contentLayoutGuide.topAnchor),
            stack.leadingAnchor.constraint(equalTo: rows.contentLayoutGuide.leadingAnchor),
            stack.trailingAnchor.constraint(equalTo: rows.contentLayoutGuide.trailingAnchor),
            stack.bottomAnchor.constraint(equalTo: rows.contentLayoutGuide.bottomAnchor),
            stack.widthAnchor.constraint(equalTo: rows.frameLayoutGuide.widthAnchor),
        ])

        actionHandlers = actions.map { $0.handler }
        let traits = UITraitCollection(userInterfaceStyle: dark ? .dark : .light)
        let sepColor = KQColor.line.resolvedColor(with: traits)
        for (i, action) in actions.enumerated() {
            let row = UIButton(type: .system)
            row.tag = i
            row.contentHorizontalAlignment = .fill
            row.addTarget(self, action: #selector(menuRowTapped(_:)), for: .touchUpInside)
            // KHANDAQ (accessibility): as in the menu of the paperclip, the row is a button without a
            // title (its words are a label inside), so it had no accessibility label of its own. The row
            // is one element named by its action; the label and the icon inside are not read on their own.
            row.accessibilityLabel = action.title
            // KHANDAQ (MSG-46): a button to VoiceOver, chosen or not, by the trait the menu gives it, as the emoji of
            // the bar have theirs; the system gives a plain button that role only where its accessibility has loaded
            // in the app.
            row.accessibilityTraits = action.selected ? UIAccessibilityTraitButton | UIAccessibilityTraitSelected
                : UIAccessibilityTraitButton

            let words = action.destructive ? ChatReactionPopup.dangerColor(dark: dark) : KQColor.ink.resolvedColor(with: traits)
            let tint = action.destructive ? words : KQColor.accent.resolvedColor(with: traits)
            let label = UILabel()
            label.text = action.title
            label.font = KQFont.unscaled(.body)
            label.textColor = words
            label.numberOfLines = 2
            label.isAccessibilityElement = false

            let icon = UIImageView()
            icon.isAccessibilityElement = false
            icon.contentMode = .scaleAspectFit
            // KHANDAQ (18.08): one icon set across platforms — the context menu draws the same Material
            // glyphs Android uses, falling back to the SF Symbol if an asset is ever missing.
            icon.image = ChatReactionPopup.sharedGlyph(for: action.systemImageName)
                    ?? UIImage(systemName: action.systemImageName)?.withRenderingMode(.alwaysTemplate)
            icon.tintColor = tint

            row.addSubview(label); row.addSubview(icon)
            label.translatesAutoresizingMaskIntoConstraints = false
            icon.translatesAutoresizingMaskIntoConstraints = false
            // KHANDAQ (wave 1, 30.11.2026): the icon before the words, as Telegram has them.
            NSLayoutConstraint.activate([
                icon.leadingAnchor.constraint(equalTo: row.leadingAnchor, constant: KQSpace.x16),
                icon.centerYAnchor.constraint(equalTo: row.centerYAnchor),
                icon.widthAnchor.constraint(equalToConstant: KQSize.icon),
                icon.heightAnchor.constraint(equalToConstant: KQSize.icon),
                label.leadingAnchor.constraint(equalTo: icon.trailingAnchor, constant: KQSpace.x16),
                label.trailingAnchor.constraint(lessThanOrEqualTo: row.trailingAnchor, constant: -KQSpace.x16),
                label.centerYAnchor.constraint(equalTo: row.centerYAnchor),
            ])
            row.translatesAutoresizingMaskIntoConstraints = false
            row.heightAnchor.constraint(equalToConstant: rowH).isActive = true
            stack.addArrangedSubview(row)

            if i < actions.count - 1 {
                let sep = UIView(); sep.backgroundColor = sepColor
                sep.accessibilityIdentifier = "chat.menu.hairline"
                rows.addSubview(sep)
                sep.frame = CGRect(x: 0, y: rowH * CGFloat(i + 1) - KQStroke.hairline / 2, width: cardW, height: KQStroke.hairline)
            }
        }
        if let reactionsLine = reactionsLine {
            let rule = UIView()
            rule.backgroundColor = ChatReactionPopup.footerRuleColor(dark: dark)
            rule.accessibilityIdentifier = "chat.menu.reactions.rule"
            rows.addSubview(rule)
            rule.frame = CGRect(x: 0, y: rowH * CGFloat(actions.count), width: cardW, height: 1)
            stack.addArrangedSubview(reactionsRow(reactionsLine, dark: dark, height: reactionsH))
        }
        if let footer = footer {
            let rule = UIView()
            rule.backgroundColor = ChatReactionPopup.footerRuleColor(dark: dark)
            rows.addSubview(rule)
            rule.frame = CGRect(x: 0, y: rowH * CGFloat(actions.count) + reactionsH, width: cardW, height: 1)
            stack.addArrangedSubview(ChatReactionPopup.footerRow(footer, dark: dark, height: footerH))
        }
        if let deletesIn = deletesIn {
            if footer == nil {
                let rule = UIView()
                rule.backgroundColor = ChatReactionPopup.footerRuleColor(dark: dark)
                rows.addSubview(rule)
                rule.frame = CGRect(x: 0, y: rowH * CGFloat(actions.count) + reactionsH, width: cardW, height: 1)
            }
            stack.addArrangedSubview(ChatReactionPopup.deletesInRow(deletesIn, dark: dark, height: deletesH))
        }
        return container
    }

    /// KHANDAQ (MSG-46, docs/MESSAGE-MENU.md 3.6; design/DESIGN.md, "Who reacted"): the line of reactions, a row of the
    /// card as an item: its emoji where an item has its icon, its words ("3 reactions") where an item has its words,
    /// and the faces at the end, as large as an icon, each 4 under the one before it with a ring of the card's fill cut
    /// out of it, the first on top. One button to a screen reader, read after the last item: the emoji, the words and
    /// the names of the faces, with the system's hint of a button. A tap closes the menu and opens Who reacted.
    private func reactionsRow(_ line: ChatMenuReactionsLine, dark: Bool, height: CGFloat) -> UIView {
        let traits = UITraitCollection(userInterfaceStyle: dark ? .dark : .light)
        let row = UIButton(type: .system)
        row.contentHorizontalAlignment = .fill
        row.accessibilityLabel = line.spoken
        row.accessibilityIdentifier = "chat.menu.reactions"
        // KHANDAQ (MSG-46): a button to VoiceOver by the trait the menu gives it, as its items have theirs.
        row.accessibilityTraits = UIAccessibilityTraitButton
        row.addTarget(self, action: #selector(reactionsRowTapped(_:)), for: .touchUpInside)
        reactionsHandler = line.open

        let emoji = UILabel()
        emoji.text = line.emojiText
        emoji.font = KQFont.unscaled(.body)
        emoji.textAlignment = .center
        emoji.isAccessibilityElement = false
        emoji.accessibilityIdentifier = "chat.menu.reactions.emoji"
        emoji.setContentCompressionResistancePriority(.required, for: .horizontal)
        let words = UILabel()
        words.text = line.line.words
        words.font = KQFont.unscaled(.body)
        words.textColor = KQColor.ink.resolvedColor(with: traits)
        words.isAccessibilityElement = false
        words.accessibilityIdentifier = "chat.menu.reactions.words"
        let faces = UIView()
        faces.isUserInteractionEnabled = false
        faces.isAccessibilityElement = false
        faces.accessibilityIdentifier = "chat.menu.reactions.faces"
        let side = ChatMenuReactionsLine.faceSide
        let ring = AirReactionChipsView.faceRing
        let fill = ChatReactionPopup.cardFill(dark: dark)
        let rings = line.faces.map { face -> UIView in
            let view = AirReactionChipsView.ringedFace(face, side: side)
            view.backgroundColor = fill
            return view
        }
        // The first face over the others, as on a chip.
        rings.reversed().forEach { faces.addSubview($0) }

        [emoji, words, faces].forEach {
            $0.translatesAutoresizingMaskIntoConstraints = false
            row.addSubview($0)
        }
        var constraints = [
            emoji.leadingAnchor.constraint(equalTo: row.leadingAnchor, constant: KQSpace.x16),
            emoji.centerYAnchor.constraint(equalTo: row.centerYAnchor),
            // An item's icon is this wide: one emoji stands where it does, and the words where an item's do.
            emoji.widthAnchor.constraint(greaterThanOrEqualToConstant: KQSize.icon),
            words.leadingAnchor.constraint(equalTo: emoji.trailingAnchor, constant: KQSpace.x16),
            words.centerYAnchor.constraint(equalTo: row.centerYAnchor),
            words.trailingAnchor.constraint(lessThanOrEqualTo: faces.leadingAnchor, constant: -KQSpace.x8),
            faces.trailingAnchor.constraint(equalTo: row.trailingAnchor, constant: -KQSpace.x16),
            faces.centerYAnchor.constraint(equalTo: row.centerYAnchor),
            faces.widthAnchor.constraint(equalToConstant: ChatMenuReactionsLine.facesWidth(line.faces.count)),
            faces.heightAnchor.constraint(equalToConstant: side),
        ]
        for (index, view) in rings.enumerated() {
            view.translatesAutoresizingMaskIntoConstraints = false
            constraints += [
                view.leadingAnchor.constraint(equalTo: faces.leadingAnchor,
                                              constant: CGFloat(index) * ChatMenuReactionsLine.faceStep - ring),
                view.centerYAnchor.constraint(equalTo: faces.centerYAnchor),
                view.widthAnchor.constraint(equalToConstant: side + 2 * ring),
                view.heightAnchor.constraint(equalToConstant: side + 2 * ring),
            ]
        }
        NSLayoutConstraint.activate(constraints)
        row.translatesAutoresizingMaskIntoConstraints = false
        row.heightAnchor.constraint(equalToConstant: height).isActive = true
        return row
    }

    /// KHANDAQ (MSG-46): the width the line of reactions takes on one line: its emoji, its words and its faces with the
    /// insets of a row.
    private static func reactionsRowWidth(_ line: ChatMenuReactionsLine) -> CGFloat {
        let font = KQFont.unscaled(.body)
        let emojiWidth = (line.emojiText as NSString).size(withAttributes: [.font: font]).width.rounded(.up)
        let emoji = max(emojiWidth, KQSize.icon)
        let words = (line.line.words as NSString).size(withAttributes: [.font: font]).width.rounded(.up)
        return KQSpace.x16 + emoji + KQSpace.x16 + words + KQSpace.x8
            + ChatMenuReactionsLine.facesWidth(line.faces.count) + KQSpace.x16
    }

    @objc private func reactionsRowTapped(_ sender: UIButton) {
        let open = reactionsHandler
        dismiss(animated: true)
        open?()
    }

    /// KHANDAQ (21.12.2026): the width of the card: what the longest words of its rows (`titles`) and of the `lines` under
    /// them take on one line, with the insets those have; `menuCardWidth` at least. As on Android, whose card grows with
    /// its words. ChatContextMenuLayout keeps the card within the screen, where longer words take a second line.
    private static func cardWidth(titles: [String], lines: [String]) -> CGFloat {
        func widest(_ words: [String], _ role: KQFontRole) -> CGFloat {
            let font = KQFont.unscaled(role)
            return words.map { ($0 as NSString).size(withAttributes: [.font: font]).width.rounded(.up) }.max() ?? 0
        }
        let row = KQSpace.x16 + KQSize.icon + KQSpace.x16 + widest(titles, .body) + KQSpace.x16
        let line = KQSpace.x16 + 16 + KQSpace.x8 + widest(lines, .caption) + KQSpace.x16
        return max(menuCardWidth, row, line)
    }

    /// The rule over the lines under the menu.
    private static func footerRuleColor(dark: Bool) -> UIColor {
        return KQColor.line.resolvedColor(with: UITraitCollection(userInterfaceStyle: dark ? .dark : .light))
    }

    /// The quiet ink of the lines under the menu.
    private static func footerTint(dark: Bool) -> UIColor {
        return KQColor.ink2.resolvedColor(with: UITraitCollection(userInterfaceStyle: dark ? .dark : .light))
    }

    /// KHANDAQ (task 31): the line of the time left of a message, a timer and its words, quiet as the line of delivery.
    private static func deletesInRow(_ text: String, dark: Bool, height: CGFloat) -> UIView {
        let row = UIView()
        row.isAccessibilityElement = true
        row.accessibilityLabel = text
        row.accessibilityIdentifier = "chat.menu.autodelete"
        let tint = footerTint(dark: dark)
        let mark = UIImageView(image: AirIcon.image("clock"))
        mark.tintColor = tint
        mark.contentMode = .scaleAspectFit
        let label = UILabel()
        label.text = text
        label.font = KQFont.unscaled(.caption)
        label.textColor = tint
        label.adjustsFontSizeToFitWidth = true
        label.minimumScaleFactor = 0.8
        row.addSubview(mark)
        row.addSubview(label)
        mark.translatesAutoresizingMaskIntoConstraints = false
        label.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            mark.leadingAnchor.constraint(equalTo: row.leadingAnchor, constant: KQSpace.x16),
            mark.centerYAnchor.constraint(equalTo: row.centerYAnchor),
            mark.widthAnchor.constraint(equalToConstant: 16),
            mark.heightAnchor.constraint(equalToConstant: 16),
            label.leadingAnchor.constraint(equalTo: mark.trailingAnchor, constant: KQSpace.x8),
            label.trailingAnchor.constraint(lessThanOrEqualTo: row.trailingAnchor, constant: -KQSpace.x16),
            label.centerYAnchor.constraint(equalTo: row.centerYAnchor),
        ])
        row.translatesAutoresizingMaskIntoConstraints = false
        row.heightAnchor.constraint(equalToConstant: height).isActive = true
        return row
    }

    /// The footer of the card: the conversation's mark of the message and when it was read or delivered, quiet.
    private static func footerRow(_ footer: ChatMessageMenuFooter, dark: Bool, height: CGFloat) -> UIView {
        let row = UIView()
        row.isAccessibilityElement = true
        row.accessibilityLabel = [footer.status.spokenText, footer.text].compactMap { $0 }
            .joined(separator: SpokenJoin.current.parts)
        row.accessibilityIdentifier = "chat.menu.footer"
        let tint = footerTint(dark: dark)
        let mark = UIImageView(image: footer.status.iconName.flatMap { AirIcon.image($0) })
        // KHANDAQ (X-1, docs/MESSAGE-MENU.md section 3.2): the mark in the colour the log gives it: the checks of a read
        // message, the amber clock of one that waits for the person.
        mark.tintColor = footer.status == .seen ? KQColor.markSeen : footer.status == .transit ? KQColor.transit : tint
        mark.contentMode = .scaleAspectFit
        let label = UILabel()
        label.text = footer.text
        label.font = KQFont.unscaled(.caption)
        label.textColor = tint
        label.adjustsFontSizeToFitWidth = true
        label.minimumScaleFactor = 0.8
        row.addSubview(mark)
        row.addSubview(label)
        mark.translatesAutoresizingMaskIntoConstraints = false
        label.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            mark.leadingAnchor.constraint(equalTo: row.leadingAnchor, constant: KQSpace.x16),
            mark.centerYAnchor.constraint(equalTo: row.centerYAnchor),
            mark.widthAnchor.constraint(equalToConstant: 16),
            mark.heightAnchor.constraint(equalToConstant: 16),
            label.leadingAnchor.constraint(equalTo: mark.trailingAnchor, constant: KQSpace.x8),
            label.trailingAnchor.constraint(lessThanOrEqualTo: row.trailingAnchor, constant: -KQSpace.x16),
            label.centerYAnchor.constraint(equalTo: row.centerYAnchor),
        ])
        row.translatesAutoresizingMaskIntoConstraints = false
        row.heightAnchor.constraint(equalToConstant: height).isActive = true
        return row
    }

    @objc private func menuRowTapped(_ sender: UIButton) {
        let idx = sender.tag
        let handlers = actionHandlers
        dismiss(animated: true)
        if idx >= 0, idx < handlers.count { handlers[idx]() }
    }

    @objc private func backdropTapped() { dismiss(animated: true) }

    /// The tap on the dim that closes the menu.
    private func backdropTap() -> UITapGestureRecognizer {
        let tap = UITapGestureRecognizer(target: self, action: #selector(backdropTapped))
        tap.delegate = self
        return tap
    }

    /// A touch of the full list is the list's (an emoji, or a scroll of it): the dim does not take it as a tap beside it.
    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        guard let list = fullList, let touched = touch.view else {
            return true
        }
        return !touched.isDescendant(of: list)
    }

    private func finish(with emoji: String) {
        let handler = pickHandler
        dismiss(animated: true)
        handler?(emoji)
    }

    /// The height of the full list of emoji: five rows of the panel and half the sixth, which says that it scrolls, over
    /// the row of its tabs (22.12.2026; as Android's AirReactionList).
    static let fullListHeight = EmojiKeyboardView.height(rows: 5.5)
    /// The widest the list goes (a tablet, a phone on its side): about the bar of the seven quick reactions.
    static let fullListMaxWidth: CGFloat = 400

    /// KHANDAQ (B2, tester 11.12.2026): the expand button of the bar opens the full list of emoji in the place of the bar
    /// and the card, under the message, over the same dim: one surface at a time. A pick puts the reaction on the
    /// message and closes it all; a tap on the dim closes it all. The list was the keyboard of a hidden field, which came
    /// up while the bar, the message and the card stayed, so the menu and the list stood one under another over the
    /// chat. KHANDAQ (task 27, docs/DESIGN-emoji.md): the list is our emoji panel, which offers only what the rules offer
    /// with this device's setting.
    private func showFullList() {
        guard let backdrop = backdrop, let host = backdrop.superview, fullList == nil else {
            return
        }
        let going = [bar, menuCard].compactMap { $0 }
        bar = nil
        menuCard = nil
        menuRows = nil
        actionHandlers = []

        // Between the sides of the screen, at most about as wide as the bar of seven.
        let room = host.bounds.width - host.safeAreaInsets.left - host.safeAreaInsets.right
            - 2 * ChatContextMenuLayout.sideMargin
        let list = ChatReactionPopup.fullListCard(dark: menuDark, width: min(room, ChatReactionPopup.fullListMaxWidth)) { [weak self] emoji in
            self?.finish(with: emoji)
        }
        backdrop.addSubview(list)
        fullList = list
        menuCard = list
        menuCardSize = list.bounds.size

        // The list stands at once where it goes; the message moves to its place over it as the menu's motion says.
        let layout = ChatContextMenuLayout(bounds: host.bounds, safeArea: host.safeAreaInsets, bottomLimit: menuBottomLimit,
                                           message: menuMessage, barSize: nil, cardSize: menuCardSize)
        place(list, at: layout.cardFrame)
        let goingMotion = ChatMenuMotion.going(reduceMotion: UIAccessibilityIsReduceMotionEnabled())
        UIView.animate(withDuration: goingMotion.duration, delay: 0, options: [.curveEaseOut], animations: {
            going.forEach { $0.alpha = 0 }
        }, completion: { _ in
            going.forEach { $0.removeFromSuperview() }
        })
        let appearing = ChatMenuMotion.appearing(reduceMotion: UIAccessibilityIsReduceMotionEnabled())
        if appearing.movesMessage {
            UIView.animate(withDuration: appearing.duration, delay: 0, options: [.beginFromCurrentState], animations: {
                self.placeMenu(in: host, bottomLimit: self.menuBottomLimit)
            }, completion: nil)
        }
        else {
            placeMenu(in: host, bottomLimit: menuBottomLimit)
        }
        ChatReactionPopup.appear([list], message: nil, messageFrom: .identity, completion: nil)
        UIAccessibilityPostNotification(UIAccessibilityScreenChangedNotification, list)
    }

    /// The fill of the card of the actions, and of the full list of emoji, on a light or a dark menu.
    static func cardFill(dark: Bool) -> UIColor {
        // KHANDAQ (redesign v2, C03 menu): the kit's card (.box), on the paper.
        return KQColor.surface.resolvedColor(with: UITraitCollection(userInterfaceStyle: dark ? .dark : .light))
    }

    /// The full list of emoji on a card as the card of the actions is drawn: its fill, its radius and its lift.
    private static func fullListCard(dark: Bool, width: CGFloat, onPick: @escaping (String) -> Void) -> UIView {
        let card = UIView(frame: CGRect(x: 0, y: 0, width: width, height: fullListHeight))
        card.accessibilityIdentifier = "chat.reaction.list"
        card.backgroundColor = cardFill(dark: dark)
        card.layer.cornerRadius = KQRadius.cardPhone
        card.layer.masksToBounds = false
        card.layer.shadowColor = KQColor.shadow.resolvedColor(with: UITraitCollection(userInterfaceStyle: dark ? .dark : .light)).cgColor
        card.layer.shadowOpacity = 1
        card.layer.shadowOffset = CGSize(width: KQElevation.lift.x, height: KQElevation.lift.y)
        card.layer.shadowRadius = KQElevation.lift.blur / 2

        let panel = EmojiKeyboardView(theme: ThemeAppearance.resolvedTheme(), forReaction: true)
        panel.backgroundColor = .clear
        panel.frame = card.bounds
        panel.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        panel.layer.cornerRadius = KQRadius.cardPhone
        panel.clipsToBounds = true
        panel.onPick = onPick
        card.addSubview(panel)
        return card
    }

    func dismiss(animated: Bool) {
        NotificationCenter.default.removeObserver(self, name: NSNotification.Name.UIKeyboardWillChangeFrame, object: nil)
        fullList = nil
        pickHandler = nil
        actionHandlers = []
        reactionsHandler = nil
        let onDismiss = dismissHandler
        dismissHandler = nil
        onDismiss?()
        let bd = backdrop
        let blur = self.blur
        let b = bar
        let card = menuCard
        let lifted = self.lifted
        // KHANDAQ (inbox #56): a message shown whole goes back down to where the log shows it; the beginning of a long
        // one fades out.
        var home: CGAffineTransform?
        if let layout = menuLayout, !layout.isClipped {
            home = CGAffineTransform(translationX: 0, y: menuMessage.minY - layout.contentFrame.minY)
        }
        backdrop = nil
        self.blur = nil
        bar = nil
        menuCard = nil
        menuRows = nil
        self.lifted = nil
        liftedFade = nil
        menuLayout = nil
        menuBottomLimit = nil
        // A menu without the bar (a private entry of a group) fades its card out the same way.
        guard animated, b != nil || card != nil else {
            bd?.removeFromSuperview()
            blur?.removeFromSuperview()
            return
        }
        // KHANDAQ (wave 1, 30.11.2026): the menu fades out as ChatMenuMotion says; with Reduce Motion the message does
        // not go back down either.
        let motion = ChatMenuMotion.going(reduceMotion: UIAccessibilityIsReduceMotionEnabled())
        // KHANDAQ (inbox #186): the blur goes with the dim.
        blur?.goOut(over: motion.duration)
        UIView.animate(withDuration: motion.duration, delay: 0, options: [.curveEaseOut], animations: {
            b?.alpha = 0
            card?.alpha = 0
            if let home = home, motion.movesMessage {
                lifted?.transform = home
            }
            else {
                lifted?.alpha = 0
            }
            bd?.backgroundColor = ChatReactionPopup.dim.withAlphaComponent(0)
        }, completion: { _ in
            bd?.removeFromSuperview()
            blur?.removeFromSuperview()
        })
    }
}

/// KHANDAQ (inbox #186, 21.12.2026; design/DESIGN.md, "The menu, the choice, the light on a message"): under the menu of
/// a message only the message is clear, as in Telegram and as Android's AirMenuBlur has it: what the menu's dim covers
/// (the log with its wallpaper, the plates over it, the field) is blurred as well. This view stands under the dim, over
/// the screen, with a picture of that screen through a Gaussian of 9.5 points, what Android's RenderEffect makes of its
/// radius of space-16, its edges clamped. One window draws both, so the radius follows the dim's alpha, in and out. The
/// message lifted over the dim stays sharp in its own shape, and the header, out of the menu's view, stays as it is. The
/// log under the menu is the live log: the picture is drawn again as soon as something under the dim moves, and from
/// time to time for what changes in its place. It has one pixel a point: the blur leaves nothing finer.
final class AirMenuBlurView: UIView {
    /// The Gaussian as three boxes one after another, by their side in pixels: a deviation of half the root of side² - 1,
    /// so 9.49 at the whole of the radius, and about a third and two thirds of that on the way in and out, each picture
    /// fading into the next.
    static let boxes: [UInt32] = [7, 13, 19]
    /// How often it looks whether something moved under the dim.
    static let looksEvery: TimeInterval = 1.0 / 30
    /// How soon the picture is drawn again though nothing moved: a tick, a reaction, a voice message played change in
    /// their place.
    static let drawnAgainAfter: TimeInterval = 0.5

    /// The screen under the dim as it was drawn last: as it is, and blurred.
    private(set) var sharp: CGImage?
    private(set) var blurred: CGImage?
    /// The menu's dim, over this view: the picture is of the screen without the two.
    private weak var dim: UIView?
    private var stood: [CGRect] = []
    private var drawnAt: TimeInterval = 0
    private var looking: Timer?

    /// The blur of all of `host` under its `dim`, put under it there.
    init(under dim: UIView, in host: UIView) {
        self.dim = dim
        super.init(frame: host.bounds)
        autoresizingMask = [.flexibleWidth, .flexibleHeight]
        isUserInteractionEnabled = false
        host.insertSubview(self, belowSubview: dim)
        draw(host)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        looking?.invalidate()
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        looking?.invalidate()
        looking = nil
        guard window != nil else {
            return
        }
        // Not while a finger scrolls the card of the menu (the default mode alone): the drawing would hold it up.
        looking = Timer.scheduledTimer(withTimeInterval: AirMenuBlurView.looksEvery, repeats: true) { [weak self] _ in
            self?.look()
        }
    }

    /// The radius comes with the dim, over `duration` on `curve`.
    func comeIn(over duration: TimeInterval, on curve: UICubicTimingParameters) {
        let (first, second) = (curve.controlPoint1, curve.controlPoint2)
        ramp(coming: true, over: duration, on: CAMediaTimingFunction(controlPoints: Float(first.x), Float(first.y),
                                                                     Float(second.x), Float(second.y)))
    }

    /// The radius goes with the dim, over `duration` on the system's out curve. The picture is not drawn again.
    func goOut(over duration: TimeInterval) {
        looking?.invalidate()
        looking = nil
        alpha = 0
        ramp(coming: false, over: duration, on: CAMediaTimingFunction(name: kCAMediaTimingFunctionEaseOut))
    }

    /// The picture goes from the screen as it is through the steps of the radius to the whole of it, or back. It shows
    /// in full from a quarter of the way: before that, at one pixel a point, it would be softer than the screen under it.
    private func ramp(coming: Bool, over duration: TimeInterval, on curve: CAMediaTimingFunction) {
        guard let sharp = sharp, let blurred = blurred, duration > 0 else {
            return
        }
        let between = AirMenuBlurView.boxes.dropLast().compactMap { AirMenuBlurView.blurred(sharp, box: $0) }
        let pictures = [sharp] + between + [blurred]
        let radius = CAKeyframeAnimation(keyPath: "contents")
        radius.values = coming ? pictures : Array(pictures.reversed())
        let shown = CAKeyframeAnimation(keyPath: "opacity")
        shown.values = coming ? [0, 1, 1] : [1, 1, 0]
        shown.keyTimes = coming ? [0, 0.25, 1] : [0, 0.75, 1]
        for (key, animation) in [("radius", radius), ("shown", shown)] {
            animation.duration = duration
            animation.timingFunction = curve
            layer.add(animation, forKey: key)
        }
    }

    /// Draws the screen again once something under the dim moved, or `drawnAgainAfter` since the last time; not in the
    /// background, where nobody sees it.
    private func look() {
        guard let host = superview, UIApplication.shared.applicationState != .background else {
            return
        }
        if standing(in: host) != stood || CACurrentMediaTime() - drawnAt >= AirMenuBlurView.drawnAgainAfter {
            draw(host)
        }
    }

    /// Where the parts of the screen under the dim stand, and how far each that scrolls is scrolled.
    private func standing(in host: UIView) -> [CGRect] {
        return host.subviews.filter { $0 !== self && $0 !== dim }.flatMap { part -> [CGRect] in
            let scroll = part as? UIScrollView
            return [part.frame, CGRect(origin: scroll?.contentOffset ?? .zero, size: scroll?.contentSize ?? .zero)]
        }
    }

    /// Draws the screen of `host` as it is now, without this view and the dim, and blurs it. The two are hidden for the
    /// drawing alone, in one transaction, so the display shows nothing of it. A circle being played stands in the
    /// picture as its poster.
    private func draw(_ host: UIView) {
        stood = standing(in: host)
        drawnAt = CACurrentMediaTime()
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        format.preferredRange = .standard
        let over = [layer, dim?.layer].compactMap { $0 }
        let screen = UIGraphicsImageRenderer(bounds: host.bounds, format: format).image { context in
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            over.forEach { $0.isHidden = true }
            host.layer.render(in: context.cgContext)
            over.forEach { $0.isHidden = false }
            CATransaction.commit()
        }
        guard let picture = screen.cgImage, let box = AirMenuBlurView.boxes.last,
              let through = AirMenuBlurView.blurred(picture, box: box) else {
            return
        }
        sharp = picture
        blurred = through
        layer.contents = through
    }

    /// `picture` through three boxes of the side `box`, its edges clamped; nil without the memory for it. By the processor,
    /// about 1.5 ms: a Gaussian of Core Image builds its programs at its first use, and the first menu would wait for
    /// them (0.25 s on a Mac).
    private static func blurred(_ picture: CGImage, box: UInt32) -> CGImage? {
        guard let sRGB = CGColorSpace(name: CGColorSpace.sRGB) else {
            return nil
        }
        var format = vImage_CGImageFormat(bitsPerComponent: 8, bitsPerPixel: 32, colorSpace: Unmanaged.passUnretained(sRGB),
                                          bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue),
                                          version: 0, decode: nil, renderingIntent: .defaultIntent)
        let plain = vImage_Flags(kvImageNoFlags)
        var from = vImage_Buffer()
        var to = vImage_Buffer()
        defer {
            free(from.data)
            free(to.data)
        }
        guard vImageBuffer_InitWithCGImage(&from, &format, nil, picture, plain) == kvImageNoError,
              vImageBuffer_Init(&to, from.height, from.width, format.bitsPerPixel, plain) == kvImageNoError else {
            return nil
        }
        for _ in 0..<3 {
            guard vImageBoxConvolve_ARGB8888(&from, &to, nil, 0, 0, box, box, nil,
                                             vImage_Flags(kvImageEdgeExtend)) == kvImageNoError else {
                return nil
            }
            swap(&from, &to)
        }
        return vImageCreateCGImageFromBuffer(&from, &format, nil, nil, plain, nil)?.takeRetainedValue()
    }
}

/// KHANDAQ (inbox #56, 29.11.2026): the bottom of a message cut short in the long-press menu, fading into the lit
/// fill of its bubble (ChatReactionPopup.presentMenu).
private final class ChatMenuFadeView: UIView {
    override class var layerClass: AnyClass {
        return CAGradientLayer.self
    }

    private let color: UIColor

    init(into color: UIColor) {
        self.color = color
        super.init(frame: .zero)
        isUserInteractionEnabled = false
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        // A gradient takes fixed colours: the fill as the theme of the window resolves it.
        let resolved = color.resolvedColor(with: traitCollection)
        (layer as? CAGradientLayer)?.colors = [resolved.withAlphaComponent(0).cgColor, resolved.cgColor]
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        setNeedsLayout()
    }
}

/// KHANDAQ (MSG-46, docs/MESSAGE-MENU.md 3.6): the line of reactions the card of the menu of a group's message ends
/// with (ChatReactionPopup.presentMenu): the line (AirReactionLine), the faces it shows, what a screen reader hears of
/// it, and what a tap on it does once the menu is closed: it opens Who reacted.
struct ChatMenuReactionsLine {
    let line: AirReactionLine
    let faces: [AirReactionFace]
    let spoken: String
    let open: () -> Void

    /// The side of a face on the line: an icon's (`icon`), drawn as on a chip.
    static let faceSide = KQSize.icon
    /// How far each face stands after the one before it: its side less the 4 they share, as on a chip.
    static var faceStep: CGFloat {
        return faceSide - AirReactionChipsView.faceOverlap
    }

    /// The width `count` faces take: the first whole, each after it a step on.
    static func facesWidth(_ count: Int) -> CGFloat {
        return count > 0 ? faceSide + CGFloat(count - 1) * faceStep : 0
    }

    /// Its emoji as the row shows them, one after another as on Android.
    var emojiText: String {
        return line.emoji.joined()
    }
}

/// KHANDAQ (inbox #172; design/DESIGN.md, "Who reacted, in a group"): one of those who chose a reaction in a group, as
/// a chip and the list of who reacted show them: their name and their tile, with their photo where the group shows one.
struct AirReactionFace: Equatable {
    /// The actor in reactionsJSON: ChatReactionsFormat.ownActor for you, else the member's key, upper case.
    let actor: String
    let name: String
    let isYou: Bool
    let style: AirTileView.Style
    let photo: UIImage?

    static func == (lhs: AirReactionFace, rhs: AirReactionFace) -> Bool {
        return lhs.actor == rhs.actor && lhs.name == rhs.name && lhs.isYou == rhs.isYou && lhs.style == rhs.style
            && lhs.photo === rhs.photo
    }
}

/// KHANDAQ (0.2.61): the reactions under an entry as chips: each emoji with its count once more than one person chose it,
/// in the caption and ink. KHANDAQ (owner, 01.12.2026, bubbles): pills under the bubble without a line around them, on the
/// fill of another person's bubble, ours on the fill of our own; from the start edge of the bubble, or at its end edge
/// (endAligned), and as many lines as they need: one that did not fit had been left out.
final class AirReactionChipsView: UIView {
    static let padding = KQSpace.x8
    /// KHANDAQ (redesign v2, C03): from the sides of a chip inside a bubble to its words (the kit's `.km-heart`).
    static let insidePadding = KQSpace.x10
    static let verticalPadding = KQSpace.x4
    static let gap = KQSpace.x4
    /// KHANDAQ (inbox #172): the side of a face on a chip (`icon-small`), whatever the text size, as a tile keeps its side.
    static let faceSide = KQSize.iconSmall
    /// The ring of the chip's fill around each face (`stroke-strong`), cut out of the face under it.
    static let faceRing = KQStroke.strong
    /// How far each face after the first lies under the one before it.
    static let faceOverlap = KQSpace.x4
    /// The letters of a face without a photo as a share of its side: 7 of 16, the least that still reads (the call's
    /// share of a large tile, AirCallStage.avatarInitialsShare, would give 6).
    static let faceInitials: CGFloat = 0.44

    /// KHANDAQ (21.12.2026; design/DESIGN.md, "Reactions inside the bubble"): a tap on a chip, with the chip
    /// (chip(at:)), which the screen toggles: ours with its emoji, or none where it holds ours.
    var onChipTap: ((AirReactionChip) -> Void)?
    /// Whether each line of chips stands at the end edge: under a bubble of ours.
    var endAligned = false {
        didSet {
            if endAligned != oldValue {
                setNeedsLayout()
            }
        }
    }

    /// KHANDAQ (redesign v2, C03; design/DESIGN.md, "Reactions inside the bubble"): the chips stand inside the bubble,
    /// the first piece of its meta (AirEntryMeta.hold), not under it. There a chip has the kit's `.km-heart` look:
    /// padded 4 and 10, the count at 600 (`reaction-count`); one that holds our reaction is on `selected` in `accent`,
    /// one that does not on `field-fill` in `bubble-other-meta`, which the fill of their bubble would hide.
    var inside = false {
        didSet {
            if inside != oldValue {
                restyle()
            }
        }
    }

    private(set) var chips: [AirReactionChip] = []
    private var plates: [UIView] = []
    private var labels: [UILabel] = []
    /// KHANDAQ (inbox #172): the faces of each chip, each a ring of the chip's fill holding the tile; none for a count.
    private var rings: [[UIView]] = []
    private var fontCategory = UIApplication.shared.preferredContentSizeCategory
    /// The tap on a chip (tapped(_:)).
    private let chipTap = UITapGestureRecognizer(target: nil, action: nil)

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        chipTap.addTarget(self, action: #selector(tapped(_:)))
        addGestureRecognizer(chipTap)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The chips in words, as VoiceOver says them.
    var spokenText: String {
        return ChatReactionsFormat.display(of: chips) ?? ""
    }

    /// The plates of the chips, for the tests.
    var shownPlates: [UIView] {
        return plates
    }

    /// KHANDAQ (MSG-45, task 52): the plate of the chip of `emoji`, which a double tap moves; nil where none holds it.
    func plate(of emoji: String) -> UIView? {
        guard let index = chips.firstIndex(where: { $0.emoji == emoji }), index < plates.count else {
            return nil
        }
        return plates[index]
    }

    /// How tall one line of chips is: 0 with none.
    var lineHeight: CGFloat {
        return labels.indices.map { plateSize(at: $0).height }.max() ?? 0
    }

    func bind(_ newChips: [AirReactionChip]) {
        if newChips != chips || plates.count != newChips.count {
            plates.forEach { $0.removeFromSuperview() }
            plates = []
            labels = []
            rings = []
            for chip in newChips {
                let plate = UIView()
                plate.isUserInteractionEnabled = false
                let label = UILabel()
                label.text = chip.shownText
                label.textAlignment = .center
                label.isAccessibilityElement = false
                plate.addSubview(label)
                // KHANDAQ (inbox #172): the faces after the emoji, the first one over the others.
                let faces = chip.faces.map(AirReactionChipsView.ring)
                faces.reversed().forEach { plate.addSubview($0) }
                addSubview(plate)
                plates.append(plate)
                labels.append(label)
                rings.append(faces)
            }
            chips = newChips
            accessibilityLabel = spokenText
            restyle()
        }
        else if labels.contains(where: { $0.font != font }) {
            // The message size changed since the chips were made.
            restyle()
        }
        setNeedsLayout()
    }

    /// In one line.
    override var intrinsicContentSize: CGSize {
        return sizeThatFits(CGSize(width: CGFloat.greatestFiniteMagnitude, height: CGFloat.greatestFiniteMagnitude))
    }

    /// The chips in lines at most as wide as `size`.
    override func sizeThatFits(_ size: CGSize) -> CGSize {
        return flow(width: size.width).size
    }

    private func flow(width: CGFloat) -> (frames: [CGRect], size: CGSize) {
        return AirReactionFlow.layout(labels.indices.map { plateSize(at: $0) },
                                      width: width,
                                      gap: AirReactionChipsView.gap,
                                      endAligned: endAligned,
                                      rightToLeft: effectiveUserInterfaceLayoutDirection == .rightToLeft)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let frames = flow(width: bounds.width).frames
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        for (index, frame) in frames.enumerated() where index < plates.count {
            let plate = plates[index]
            plate.frame = frame
            // A plain fill with a radius and nothing to clip: drawn in one pass.
            plate.layer.cornerRadius = min(KQRadius.round, frame.height / 2)
            let faces = rings[index]
            guard !faces.isEmpty else {
                labels[index].frame = plate.bounds.insetBy(dx: padding, dy: 0)
                continue
            }
            // KHANDAQ (inbox #172): the emoji from the start edge, the faces 4 after it, centred on the line, each one
            // 4 under the one before it, and the chip's padding after the last; a face's ring stands around it.
            let emojiWidth = ceil(labels[index].intrinsicContentSize.width)
            let label = CGRect(x: padding, y: 0, width: emojiWidth, height: frame.height)
            labels[index].frame = AirReactionChipsView.mirrored(label, in: frame.width, rightToLeft)
            let side = AirReactionChipsView.faceSide
            let ring = AirReactionChipsView.faceRing
            var x = padding + emojiWidth + AirReactionChipsView.gap
            for face in faces {
                let place = CGRect(x: x, y: ((frame.height - side) / 2).rounded(), width: side, height: side)
                face.frame = AirReactionChipsView.mirrored(place, in: frame.width, rightToLeft).insetBy(dx: -ring, dy: -ring)
                x += AirReactionChipsView.faceStep
            }
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        // The tabular font is made again for a new text size: it does not follow the size by itself.
        let category = UIApplication.shared.preferredContentSizeCategory
        if category != fontCategory {
            fontCategory = category
            restyle()
        }
    }

    /// The fills, the inks and the type of the chips, under a bubble or inside it.
    private func restyle() {
        let font = self.font
        for (index, chip) in chips.enumerated() where index < plates.count {
            if inside {
                plates[index].backgroundColor = chip.own ? KQColor.selected : KQColor.fieldFill
                labels[index].textColor = chip.own ? KQColor.accent : KQColor.bubbleOtherMeta
            }
            else {
                plates[index].backgroundColor = chip.own ? KQColor.bubbleOwn : KQColor.bubbleOther
                labels[index].textColor = KQColor.ink
            }
            labels[index].font = font
            // KHANDAQ (inbox #172): the ring of a face is the fill of its chip.
            if index < rings.count {
                rings[index].forEach { $0.backgroundColor = plates[index].backgroundColor }
            }
        }
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    private var padding: CGFloat {
        return inside ? AirReactionChipsView.insidePadding : AirReactionChipsView.padding
    }

    private var font: UIFont {
        return KQFont.tabular(inside ? KQTypeScale.font(.reactionCount) : KQFont.font(.caption))
    }

    private func plateSize(at index: Int) -> CGSize {
        let text = labels[index].intrinsicContentSize
        let height = ceil(text.height) + 2 * AirReactionChipsView.verticalPadding
        let faces = index < rings.count ? rings[index].count : 0
        guard faces > 0 else {
            return CGSize(width: ceil(text.width) + 2 * padding, height: height)
        }
        // KHANDAQ (inbox #172): the emoji, 4, the faces each 4 under the one before it, the padding. The faces are lower
        // than the line of the words, so the chip keeps its height; words smaller than a face give it the face's.
        let side = AirReactionChipsView.faceSide
        let faceRow = side + CGFloat(faces - 1) * AirReactionChipsView.faceStep
        return CGSize(width: padding + ceil(text.width) + AirReactionChipsView.gap + faceRow + padding,
                      height: max(height, side + 2 * AirReactionChipsView.verticalPadding))
    }

    /// How far each face stands after the one before it: its side less the 4 they share.
    static var faceStep: CGFloat {
        return faceSide - faceOverlap
    }

    /// A face of a chip: its tile, with the photo the group shows or the initials, on a ring of the chip's fill.
    private static func ring(_ face: AirReactionFace) -> UIView {
        return ringedFace(face, side: faceSide)
    }

    /// A face `side` square as a chip draws it, on a ring `faceRing` wide whose fill the caller gives. KHANDAQ
    /// (MSG-46): the line of reactions of the menu draws them as large as an icon (ChatMenuReactionsLine.faceSide).
    static func ringedFace(_ face: AirReactionFace, side: CGFloat) -> UIView {
        let ring = UIView(frame: CGRect(x: 0, y: 0, width: side + 2 * faceRing, height: side + 2 * faceRing))
        ring.isUserInteractionEnabled = false
        ring.isAccessibilityElement = false
        // Round the tile's corners (quarter circles at 34 % of its side, AirTileView.shape) at the width of the ring.
        ring.layer.cornerRadius = side * KQRatio.avatarCorner + faceRing
        let tile = AirTileView(side: side, cornerRadius: side * KQRatio.avatarCorner)
        tile.sideShares = (corner: KQRatio.avatarCorner, initials: faceInitials)
        tile.configure(style: face.style, photo: face.photo)
        tile.frame = CGRect(x: faceRing, y: faceRing, width: side, height: side)
        tile.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        ring.addSubview(tile)
        return ring
    }

    /// `rect` of a plate `width` wide as a right-to-left interface lays it out: mirrored.
    private static func mirrored(_ rect: CGRect, in width: CGFloat, _ rightToLeft: Bool) -> CGRect {
        guard rightToLeft else {
            return rect
        }
        return CGRect(x: width - rect.maxX, y: rect.minY, width: rect.width, height: rect.height)
    }

    /// KHANDAQ (inbox #172): the chips shown in `view` (a row of the log): those of its chips views that are not hidden
    /// and hold any; none for none.
    static func shown(in view: UIView) -> [AirReactionChipsView] {
        var found: [AirReactionChipsView] = []
        var views: [UIView] = [view]
        while let next = views.popLast() {
            guard !next.isHidden, next.alpha > 0 else {
                continue
            }
            if let chipsView = next as? AirReactionChipsView {
                if !chipsView.chips.isEmpty {
                    found.append(chipsView)
                }
                continue
            }
            views.append(contentsOf: next.subviews)
        }
        return found
    }

    /// KHANDAQ (inbox #172): the chips under `point` of `view` (in its coordinates): those of the chips shown in it whose
    /// plate holds the point, or lies within the gap between two chips of it; nil elsewhere and for chips hidden.
    static func pressed(in view: UIView, at point: CGPoint) -> [AirReactionChip]? {
        return shown(in: view).first { chipsView in
            let inside = view.convert(point, to: chipsView)
            return chipsView.plates.contains { $0.frame.insetBy(dx: -gap, dy: -gap).contains(inside) }
        }?.chips
    }

    /// The faces each chip shows, for the tests: the tiles in the order of the chip's faces.
    var shownFaces: [[AirTileView]] {
        return rings.map { $0.compactMap { $0.subviews.first as? AirTileView } }
    }

    /// The rings of the faces of each chip, for the tests.
    var shownRings: [[UIView]] {
        return rings
    }

    /// KHANDAQ (21.12.2026): the chip a tap at `point` (in this view) is on: the one whose plate holds it, or the
    /// half of the gap next to it; nil off every chip.
    func chip(at point: CGPoint) -> AirReactionChip? {
        let half = AirReactionChipsView.gap / 2
        let under = plates.indices.first { plates[$0].frame.insetBy(dx: -half, dy: -half).contains(point) }
        guard let index = under, index < chips.count else {
            return nil
        }
        return chips[index]
    }

    /// KHANDAQ (21.12.2026): the chips take a tap on a chip only, and none on a row being chosen (Select): any other
    /// tap goes on to the entry, which there chooses the row.
    override func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard gestureRecognizer.view === self, gestureRecognizer is UITapGestureRecognizer else {
            return super.gestureRecognizerShouldBegin(gestureRecognizer)
        }
        let row = sequence(first: self as UIView, next: { $0.superview }).first { $0 is UITableViewCell }
        return (row as? UITableViewCell)?.isEditing != true && chip(at: gestureRecognizer.location(in: self)) != nil
    }

    @objc private func tapped(_ recognizer: UITapGestureRecognizer) {
        guard let chip = chip(at: recognizer.location(in: self)) else {
            return
        }
        onChipTap?(chip)
    }
}
