// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 5): the words of an item for the screen reader and of a row: its kind,
/// its state as its entry says it, its length, its day and its time.
enum ChatGalleryWords {
    /// The words of the mark of an item that is not here; nil for one that is.
    static func state(_ state: ChatGallery.State, progress: Float) -> String? {
        switch state {
            case .here:
                return nil
            case .waiting:
                return String(localized: "air_file_accept")
            case .stopped:
                return String(localized: "air_file_retry_incoming")
            case .unshown:
                return String(localized: "air_file_show")
            case .coming, .preparing:
                return AirTypeSettings.percent(CGFloat(max(0, min(1, progress))))
        }
    }

    /// The kind of an item: Photo, Video, its name for a file, Voice message, Video message.
    static func kind(_ entry: ChatGalleryEntry) -> String {
        switch entry.kind {
            case .photo:
                return String(localized: "media_label_photo")
            case .video:
                return String(localized: "media_label_video")
            case .file:
                return entry.name
            case .voice:
                return String(localized: "voice_message_label")
            case .circle:
                return String(localized: "video_message_label")
        }
    }

    /// The time of an item on the system's clock (MSG-31), in the digits of the app's language.
    static func time(_ date: Date, locale: Locale = AppLanguage.locale, calendar: Calendar = Calendar.current) -> String {
        let clock = MessageClock.formatter(language: locale, twentyFourHours: MessageClock.twentyFourHours())
        clock.timeZone = calendar.timeZone
        return clock.string(from: date)
    }

    /// The parts of a row's second line one after another with the app's dot, in the direction of the app's language:
    /// each part isolated (a Latin type, an Arabic size), and a right-to-left mark first in a language written right to
    /// left, which a line that starts with a Latin type (PDF) would otherwise lay out from the left.
    static func line(_ parts: [String], rightToLeft: Bool = AppLanguage.isRightToLeft) -> String {
        let joined = parts.filter { !$0.isEmpty }.map { KhandaqNames.isolate($0) }.joined(separator: ForwardHeaders.dot)
        return rightToLeft ? "\u{200F}" + joined : joined
    }

    /// A length as the log writes it, 0:42.
    static func length(_ seconds: TimeInterval?) -> String? {
        guard let seconds = seconds, seconds.isFinite, seconds > 0 else {
            return nil
        }
        return String(timeInterval: seconds)
    }

    /// All the screen reader says of an item, `day` the mark over it.
    static func spoken(_ entry: ChatGalleryEntry, day: String, join: SpokenJoin = .current) -> String {
        var parts = [kind(entry)]
        if let author = entry.author, !author.isEmpty {
            parts.append(author)
        }
        if let state = state(entry.state, progress: entry.progress) {
            parts.append(state)
        }
        if entry.kind == .file {
            parts.append(AirByteSize.text(entry.size))
        }
        if let length = length(entry.seconds) {
            parts.append(length)
        }
        parts.append(day)
        parts.append(time(entry.date))
        return parts.filter { !$0.isEmpty }.joined(separator: join.parts)
    }
}

/// KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 5, "Not here"): the one mark in the middle of an item that is not
/// here: Accept, the progress of the file or of its copy, Download again, the eye of Show. Over a picture's plate it is
/// light on the media shade, as an album's cell draws it (ChatAlbumCell); on a row, the link on the row's plate. A
/// progress stands still (no animation), so reduced motion needs nothing more.
final class ChatGalleryMarkView: UIView {
    /// The width of the line of the progress.
    static let ringLine: CGFloat = 3

    private let disc = UIImageView()
    private let track = CAShapeLayer()
    private let fill = CAShapeLayer()
    private let onMedia: Bool
    private var moves = false

    init(onMedia: Bool) {
        self.onMedia = onMedia
        super.init(frame: .zero)
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        disc.contentMode = .center
        // KHANDAQ (task 47): the corner radius rounds the disc's ground by itself, and the glyph in its middle needs no
        // clip: nothing of a row is clipped to round corners, so nothing is drawn off screen as the log scrolls
        // (VideoMessagePlaybackTests, now that a circle carries this mark).
        disc.clipsToBounds = false
        addSubview(disc)
        for ring in [track, fill] {
            ring.fillColor = UIColor.clear.cgColor
            ring.lineWidth = ChatGalleryMarkView.ringLine
            ring.lineCap = kCALineCapRound
            layer.addSublayer(ring)
        }
        fill.strokeEnd = 0
        applyColors()
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// What the mark shows, for the tests: the symbol in its disc, the share of its ring; nil for none.
    private(set) var symbol: String?
    private(set) var ring: Float?

    /// Shows the mark of `state`; nothing for an item that is here.
    func show(_ state: ChatGallery.State, progress: Float) {
        let symbol: String?
        switch state {
            case .here, .coming, .preparing:
                symbol = nil
            case .waiting, .stopped:
                symbol = "arrow.down"
            case .unshown:
                symbol = "eye"
        }
        let comes = state == .coming || state == .preparing
        show(symbol: symbol, ring: comes ? progress : nil, shown: state != .here)
    }

    /// KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): a mark of the box of a photo or a video in the log: the symbol
    /// `symbol` in the disc (Play, a picture, Download again), or the ring of the share `ring` that came; nothing with
    /// neither.
    func show(symbol: String?, ring: Float?) {
        show(symbol: symbol, ring: ring, shown: symbol != nil || ring != nil)
    }

    private func show(symbol: String?, ring: Float?, shown: Bool) {
        self.symbol = shown ? symbol : nil
        self.ring = shown ? ring.map { max(0, min(1, $0)) } : nil
        moves = ring != nil
        track.isHidden = !moves
        fill.isHidden = !moves
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        fill.strokeEnd = CGFloat(max(0, min(1, ring ?? 0)))
        CATransaction.commit()
        disc.image = symbol.flatMap {
            UIImage(systemName: $0, withConfiguration: UIImage.SymbolConfiguration(pointSize: 15, weight: .semibold))
        }
        // Over a picture the disc of the media shade stands under every mark, the ring of the progress in it.
        disc.isHidden = !shown || (symbol == nil && !onMedia)
        isHidden = !shown
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let side = min(bounds.width, bounds.height)
        let square = CGRect(x: bounds.midX - side / 2, y: bounds.midY - side / 2, width: side, height: side)
        disc.frame = square
        disc.layer.cornerRadius = side / 2
        let inset = onMedia ? side * 0.25 : ChatGalleryMarkView.ringLine
        let circle = square.insetBy(dx: inset, dy: inset)
        // From the top, clockwise.
        let path = UIBezierPath(arcCenter: CGPoint(x: circle.midX, y: circle.midY), radius: circle.width / 2,
                                startAngle: -.pi / 2, endAngle: 1.5 * .pi, clockwise: true).cgPath
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        track.path = path
        fill.path = path
        CATransaction.commit()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyColors()
    }

    private func applyColors() {
        disc.tintColor = onMedia ? KQColor.fixedWhite : KQColor.accent
        disc.backgroundColor = onMedia ? KQColor.mediaShade : .clear
        track.strokeColor = (onMedia ? KQColor.mediaControl : KQColor.line).resolvedColor(with: traitCollection).cgColor
        fill.strokeColor = (onMedia ? KQColor.fixedWhite : KQColor.accent).resolvedColor(with: traitCollection).cgColor
    }
}

/// KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 5): a tile of Photos and videos: the picture fills it, cut to its middle;
/// a video says its length with the play glyph in a plate at its bottom end corner, the glyph alone where the length
/// does not fit; an item not here shows the plate of a picture before its bytes with its mark in the middle.
final class ChatGalleryTileCell: UICollectionViewCell {
    static let reuseIdentifier = "chat.gallery.tile"

    private let imageView = UIImageView()
    private let mark = ChatGalleryMarkView(onMedia: true)
    private let lengthPlate = UIView()
    private let lengthStack = UIStackView()
    private let playGlyph = UIImageView()
    private let lengthLabel = UILabel()
    private(set) var messageId: String?
    private var loadingPath: String?

    /// Whether the tile shows its picture; the tests wait for it.
    var hasPicture: Bool {
        return imageView.image != nil
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        contentView.backgroundColor = KQColor.sunken
        contentView.clipsToBounds = true
        imageView.contentMode = .scaleAspectFill
        imageView.clipsToBounds = true
        contentView.addSubview(imageView)
        imageView.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        contentView.addSubview(mark)
        mark.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(KQSize.control)
        }

        lengthPlate.backgroundColor = KQColor.mediaShade
        lengthPlate.layer.cornerRadius = KQRadius.small
        lengthPlate.isUserInteractionEnabled = false
        contentView.addSubview(lengthPlate)
        playGlyph.image = UIImage(systemName: "play.fill",
                                  withConfiguration: UIImage.SymbolConfiguration(pointSize: 9, weight: .bold))
        playGlyph.tintColor = KQColor.fixedWhite
        playGlyph.contentMode = .center
        playGlyph.setContentHuggingPriority(.required, for: .horizontal)
        lengthLabel.font = KQFont.tabular(KQFont.font(.caption))
        lengthLabel.textColor = KQColor.fixedWhite
        lengthLabel.adjustsFontForContentSizeCategory = true
        lengthStack.axis = .horizontal
        lengthStack.alignment = .center
        lengthStack.spacing = KQSpace.x2
        lengthStack.addArrangedSubview(playGlyph)
        lengthStack.addArrangedSubview(lengthLabel)
        lengthPlate.addSubview(lengthStack)
        lengthStack.snp.makeConstraints {
            $0.edges.equalToSuperview().inset(UIEdgeInsets(top: KQSpace.x2, left: KQSpace.x6, bottom: KQSpace.x2,
                                                           right: KQSpace.x6))
        }
        lengthPlate.snp.makeConstraints {
            $0.trailing.bottom.equalToSuperview().inset(KQSpace.x6)
            $0.leading.greaterThanOrEqualToSuperview().inset(KQSpace.x6)
        }

        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        imageView.image = nil
        loadingPath = nil
        messageId = nil
    }

    /// Shows `entry`; `corners` the corners of its day's block it stands at, `day` the mark over it.
    func configure(_ entry: ChatGalleryEntry, corners: CACornerMask, day: String) {
        messageId = entry.messageId
        contentView.layer.cornerRadius = corners.isEmpty ? 0 : ChatGalleryLayout.blockRadius
        contentView.layer.maskedCorners = corners
        mark.show(entry.state, progress: entry.progress)
        let isVideo = entry.kind == .video && entry.state == .here
        lengthPlate.isHidden = !isVideo
        lengthLabel.text = nil
        accessibilityLabel = ChatGalleryWords.spoken(entry, day: day)
        accessibilityIdentifier = "chat.gallery.tile.\(entry.messageId)"
        loadPicture(entry)
    }

    /// The progress of an item that comes, read again by itself (section 2, item 4).
    func showProgress(_ entry: ChatGalleryEntry) {
        mark.show(entry.state, progress: entry.progress)
    }

    /// Whether the length is said beside the glyph: it fits in the tile at the size of text of the moment.
    private func showLength(_ text: String?) {
        lengthLabel.text = text
        lengthLabel.isHidden = text == nil
        layoutIfNeeded()
        let room = bounds.width - 2 * KQSpace.x6
        if lengthPlate.systemLayoutSizeFitting(UILayoutFittingCompressedSize).width > room {
            lengthLabel.isHidden = true
        }
    }

    private func loadPicture(_ entry: ChatGalleryEntry) {
        guard let path = entry.path, entry.state == .here else {
            imageView.image = nil
            return
        }
        loadingPath = path
        let id = entry.messageId
        let scale = UIScreen.main.scale
        let tile = CGSize(width: max(bounds.width, ChatGalleryLayout.tileSide) * scale,
                          height: max(bounds.height, ChatGalleryLayout.tileSide) * scale)
        let done: (UIImage?, String?) -> Void = { [weak self] image, length in
            guard let self = self, self.messageId == id, self.loadingPath == path else {
                return
            }
            self.imageView.image = image
            if entry.kind == .video {
                self.showLength(length)
            }
        }
        ChatGalleryPictures.picture(of: entry, path: path, tile: tile, done: done)
    }
}

/// KHANDAQ (MED-29): the pictures of the gallery, made as the log makes them (ChatFileMediaLoader: a photo scaled down
/// from its file, a video's first frame and its length), off the main thread, kept while the app runs.
enum ChatGalleryPictures {
    private static let queue = DispatchQueue(label: "khandaq.chat.gallery.pictures", qos: .userInitiated)
    private static let photos = NSCache<NSString, UIImage>()

    /// KHANDAQ (task 18, I9): another space opens: its pictures go.
    static func forget() {
        photos.removeAllObjects()
    }

    /// The picture of `entry` whose bytes are at `path`, for a tile of `tile` pixels, and the length of a video, on the
    /// main thread.
    static func picture(of entry: ChatGalleryEntry, path: String, tile: CGSize,
                        done: @escaping (UIImage?, String?) -> Void) {
        switch entry.kind {
            case .video, .circle:
                // KHANDAQ (task 47): a circle's cover, as the conversation shows it.
                ChatFileMediaLoader.loadPreview(at: path, circle: entry.kind == .circle) { preview in
                    done(preview?.image, preview?.durationText)
                }
            case .photo:
                // The big tile of the mosaic asks for more of a photo than one of the grid: each size is kept by itself.
                let key = "\(Int(tile.width))x\(Int(tile.height)) \(path)" as NSString
                if let cached = photos.object(forKey: key) {
                    done(cached, nil)
                    return
                }
                queue.async {
                    let image = ChatFileMediaLoader.downsampledImage(at: path, maxPixelSide: longerSide(of: path, covering: tile))
                    if let image = image {
                        photos.setObject(image, forKey: key)
                    }
                    DispatchQueue.main.async {
                        done(image, nil)
                    }
                }
            case .file, .voice:
                done(nil, nil)
        }
    }

    /// The longer side the photo at `path` is read down to, so that it covers `tile` as the tile draws it, cut to its
    /// middle: it was read to the tile's side, and the big tile would show it blurred. A panorama stops at three times
    /// the tile.
    private static func longerSide(of path: String, covering tile: CGSize) -> CGFloat {
        let most = max(tile.width, tile.height)
        guard let photo = ChatFileMediaLoader.imagePixelSize(at: path) else {
            return most
        }
        let scale = max(tile.width / photo.width, tile.height / photo.height)
        return min(max(photo.width, photo.height) * scale, 3 * most)
    }
}

/// KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 5): a row of Files or of Voice messages. Files: the glyph of its kind on
/// its plate, its name, under it its kind, its size and its time. Voice messages: Play of a voice note, the round
/// picture of a circle; Voice message or Video message, its length once known, its time; in a group, the member who
/// sent it. An audio file plays from its row as a voice note does. An item not here has its mark in place of the glyph
/// or of Play.
final class ChatGalleryRowCell: UICollectionViewCell {
    static let reuseIdentifier = "chat.gallery.row"

    let playButton = AirPlayButton()
    private let plate = UIView()
    private let glyph = UIImageView()
    private let circle = UIImageView()
    private let mark = ChatGalleryMarkView(onMedia: false)
    private let titleLabel = UILabel()
    private let metaLabel = UILabel()
    private let hairline = UIView()
    private(set) var messageId: String?
    /// A tap on Play of the row.
    var onPlay: (() -> Void)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        contentView.backgroundColor = KQColor.surface
        contentView.clipsToBounds = true

        plate.backgroundColor = KQColor.sunken
        plate.layer.cornerRadius = KQRadius.fileGlyph
        plate.isUserInteractionEnabled = false
        contentView.addSubview(plate)
        plate.snp.makeConstraints {
            $0.leading.equalToSuperview().inset(KQSpace.x12)
            $0.centerY.equalToSuperview()
            $0.width.equalTo(KQSize.fileGlyphWidth)
            $0.height.equalTo(KQSize.fileGlyphHeight)
        }
        glyph.tintColor = KQColor.accent
        glyph.contentMode = .center
        plate.addSubview(glyph)
        glyph.snp.makeConstraints {
            $0.center.equalToSuperview()
        }

        circle.contentMode = .scaleAspectFill
        circle.clipsToBounds = true
        circle.layer.cornerRadius = KQSize.voicePlay / 2
        circle.backgroundColor = KQColor.sunken
        contentView.addSubview(circle)
        circle.snp.makeConstraints {
            $0.leading.equalToSuperview().inset(KQSpace.x12)
            $0.centerY.equalToSuperview()
            $0.size.equalTo(KQSize.voicePlay)
        }

        playButton.accessibilityIdentifier = "chat.gallery.row.play"
        playButton.addTarget(self, action: #selector(playTapped), for: .touchUpInside)
        contentView.addSubview(playButton)
        playButton.snp.makeConstraints {
            $0.leading.equalToSuperview().inset(KQSpace.x12)
            $0.centerY.equalToSuperview()
            // The row is at least as tall as Play with its margins, whatever it shows at its start.
            $0.top.greaterThanOrEqualToSuperview().inset(KQSpace.x12)
            $0.bottom.lessThanOrEqualToSuperview().inset(KQSpace.x12)
        }

        contentView.addSubview(mark)
        mark.snp.makeConstraints {
            $0.center.equalTo(plate)
            $0.size.equalTo(KQSize.control)
        }

        titleLabel.font = KQFont.font(.label, weight: 600)
        titleLabel.textColor = KQColor.ink
        titleLabel.lineBreakMode = .byTruncatingMiddle
        titleLabel.adjustsFontForContentSizeCategory = true
        metaLabel.font = KQFont.tabular(KQFont.font(.caption))
        metaLabel.textColor = KQColor.ink2
        metaLabel.numberOfLines = 0
        metaLabel.adjustsFontForContentSizeCategory = true
        let words = UIStackView(arrangedSubviews: [titleLabel, metaLabel])
        words.axis = .vertical
        words.spacing = KQSpace.x2
        words.isUserInteractionEnabled = false
        contentView.addSubview(words)
        words.snp.makeConstraints {
            $0.leading.equalToSuperview().inset(KQSpace.x12 + KQSize.voicePlay + KQSpace.x12)
            $0.trailing.equalToSuperview().inset(KQSpace.x12)
            $0.top.greaterThanOrEqualToSuperview().inset(KQSpace.x8)
            $0.bottom.lessThanOrEqualToSuperview().inset(KQSpace.x8)
            $0.centerY.equalToSuperview()
        }

        hairline.backgroundColor = KQColor.line
        contentView.addSubview(hairline)
        hairline.snp.makeConstraints {
            $0.leading.equalTo(words)
            $0.trailing.top.equalToSuperview()
            $0.height.equalTo(1 / UIScreen.main.scale)
        }

        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        circle.image = nil
        messageId = nil
        onPlay = nil
    }

    /// Shows `entry`; `first` and `last` whether it is the first and the last row of its day (the card of the day is
    /// rounded at them, no hairline over the first), `day` the mark over it, `playing` whether the one player of the app
    /// plays it now.
    func configure(_ entry: ChatGalleryEntry, first: Bool, last: Bool, day: String, playing: Bool) {
        messageId = entry.messageId
        hairline.isHidden = first
        var corners: CACornerMask = []
        if first {
            corners.formUnion([.layerMinXMinYCorner, .layerMaxXMinYCorner])
        }
        if last {
            corners.formUnion([.layerMinXMaxYCorner, .layerMaxXMaxYCorner])
        }
        contentView.layer.cornerRadius = corners.isEmpty ? 0 : KQRadius.cardPhone
        contentView.layer.maskedCorners = corners
        let here = entry.state == .here
        let plays = here && (entry.kind == .voice || entry.playsInRow)
        playButton.isHidden = !plays
        playButton.isPlaying = playing
        // KHANDAQ (APP-13 i4): said again under VoiceOver's focus, as in the conversation.
        ChatVoiceMessageView.relabel(playButton, String(localized: playing ? "air_voice_pause" : "air_voice_listen"))
        circle.isHidden = entry.kind != .circle
        plate.isHidden = plays || entry.kind == .circle
        glyph.isHidden = !here
        glyph.image = AirIcon.image(AirFileGlyph.icon(for: entry.name), side: KQSize.icon)
        mark.show(entry.state, progress: entry.progress)
        if entry.kind == .circle {
            mark.snp.remakeConstraints {
                $0.center.equalTo(circle)
                $0.size.equalTo(KQSize.control)
            }
        }
        else {
            mark.snp.remakeConstraints {
                $0.center.equalTo(plate)
                $0.size.equalTo(KQSize.control)
            }
        }

        titleLabel.text = entry.tab == .voice ? ChatGalleryWords.kind(entry) : entry.name
        var meta: [String] = []
        if let author = entry.author, !author.isEmpty, entry.tab == .voice {
            meta.append(author)
        }
        if entry.tab == .files {
            if let type = AirFileEntryText.typeText(entry.name) {
                meta.append(type)
            }
            meta.append(AirByteSize.text(entry.size))
        }
        else if let length = ChatGalleryWords.length(entry.seconds) {
            meta.append(length)
        }
        meta.append(ChatGalleryWords.time(entry.date))
        metaLabel.text = ChatGalleryWords.line(meta)
        accessibilityLabel = ChatGalleryWords.spoken(entry, day: day)
        accessibilityIdentifier = "chat.gallery.row.\(entry.messageId)"

        if entry.kind == .circle, here, let path = entry.path {
            let id = entry.messageId
            let side = KQSize.voicePlay * UIScreen.main.scale
            ChatGalleryPictures.picture(of: entry, path: path, tile: CGSize(width: side, height: side)) {
                [weak self] image, _ in
                guard let self = self, self.messageId == id else {
                    return
                }
                self.circle.image = image
            }
        }
        else {
            circle.image = nil
        }
    }

    /// The progress of an item that comes, read again by itself.
    func showProgress(_ entry: ChatGalleryEntry) {
        mark.show(entry.state, progress: entry.progress)
    }

    @objc private func playTapped() {
        onPlay?()
    }
}

/// KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 4): the mark over a day: Today, Yesterday, the date without the year in
/// this year, with the year before.
final class ChatGalleryDayHeader: UICollectionReusableView {
    static let reuseIdentifier = "chat.gallery.day"
    let dayLabel = UILabel()

    override init(frame: CGRect) {
        super.init(frame: frame)
        dayLabel.font = KQFont.font(.label, weight: 600)
        dayLabel.textColor = KQColor.ink
        dayLabel.adjustsFontForContentSizeCategory = true
        dayLabel.accessibilityTraits = UIAccessibilityTraitHeader
        addSubview(dayLabel)
        dayLabel.snp.makeConstraints {
            $0.leading.trailing.equalToSuperview()
            $0.bottom.equalToSuperview().inset(KQSpace.x8)
            $0.top.equalToSuperview().inset(KQSpace.x16)
        }
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}

/// KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 5): the measures of the gallery: three tiles to a row, 3 apart
/// (KQSpacing.mediaGap), the newest day the kit's mosaic, each day's block rounded 14 at its corners.
enum ChatGalleryLayout {
    static let columns = 3
    static let blockRadius = KQRadius.sheet
    /// A tile's side before the first layout, for the size of its picture.
    static let tileSide: CGFloat = 120
    /// The fewest tiles of a mosaic: the big one and the two beside it, so the column beside it is never empty.
    static let mosaicLeast = 3

    /// Where a tile stands in its day's block: its column, 0 at the start, its row, 0 at the top, and how many it takes.
    struct Place: Equatable {
        let column: Int
        let row: Int
        var columns = 1
        var rows = 1

        func covers(column: Int, row: Int) -> Bool {
            return (self.column..<self.column + columns).contains(column) && (self.row..<self.row + rows).contains(row)
        }
    }

    /// The places of the `count` tiles of a day. The `newest` day is the kit's mosaic (.mm-large-grid; Android's
    /// ChatGalleryMosaic): its first tile two columns and two rows, the next two beside it, then three to a row, the last
    /// one two columns wide where it would leave one cell of its row empty. Any other day, and a newest one of fewer than
    /// mosaicLeast tiles, is the plain grid.
    static func places(count: Int, newest: Bool) -> [Place] {
        guard newest, count >= mosaicLeast else {
            return (0..<max(0, count)).map { Place(column: $0 % columns, row: $0 / columns) }
        }
        let head = [Place(column: 0, row: 0, columns: 2, rows: 2), Place(column: 2, row: 0), Place(column: 2, row: 1)]
        let rest = count - head.count
        return head + (0..<rest).map { index in
            let widens = index == rest - 1 && rest % columns == columns - 1
            return Place(column: index % columns, row: 2 + index / columns, columns: widens ? 2 : 1)
        }
    }

    /// The frames of the tiles at `places` in a block `width` wide, on whole pixels of `scale`: the columns and the rows of
    /// the plain grid, mediaGap apart, a tile of two of them over the gap between as well.
    static func frames(of places: [Place], width: CGFloat, scale: CGFloat) -> [CGRect] {
        let gap = KQSpacing.mediaGap
        let column = (width - gap * CGFloat(columns - 1)) / CGFloat(columns)
        let row = column.rounded(.down)
        func onPixels(_ x: CGFloat) -> CGFloat {
            return (x * scale).rounded() / scale
        }
        return places.map { place in
            let left = onPixels(CGFloat(place.column) * (column + gap))
            let right = onPixels(CGFloat(place.column + place.columns) * (column + gap) - gap)
            return CGRect(x: left, y: CGFloat(place.row) * (row + gap), width: right - left,
                          height: CGFloat(place.rows) * (row + gap) - gap)
        }
    }

    /// The corners of its day's block that the tile at `index` of `places` stands at: those with no tile of the day on
    /// either side of them. The layout stands the first tile at the start edge, so in a language written right to left the
    /// corners change sides with it (the mask of a layer never turns by itself).
    static func corners(index: Int, in places: [Place], rightToLeft: Bool) -> CACornerMask {
        guard places.indices.contains(index) else {
            return []
        }
        let tile = places[index]
        let end = tile.column + tile.columns
        let below = tile.row + tile.rows
        func isFree(_ column: Int, _ row: Int) -> Bool {
            return !places.contains { $0.covers(column: column, row: row) }
        }
        var mask: CACornerMask = []
        if tile.row == 0, tile.column == 0 {
            mask.insert(rightToLeft ? .layerMaxXMinYCorner : .layerMinXMinYCorner)
        }
        if tile.row == 0, isFree(end, 0) {
            mask.insert(rightToLeft ? .layerMinXMinYCorner : .layerMaxXMinYCorner)
        }
        if tile.column == 0, isFree(0, below) {
            mask.insert(rightToLeft ? .layerMaxXMaxYCorner : .layerMinXMaxYCorner)
        }
        if isFree(end - 1, below), isFree(end, below - 1) {
            mask.insert(rightToLeft ? .layerMinXMaxYCorner : .layerMaxXMaxYCorner)
        }
        return mask
    }
}
