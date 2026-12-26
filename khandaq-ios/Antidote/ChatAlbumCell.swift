// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import UIKit

/// KHANDAQ (media albums, DESIGN-media-albums.md 1.2): one cell of an album's grid: its item, or an empty cell while
/// the item has not come and the album still moves.
struct MediaAlbumTileModel {
    /// The row of the item; nil for an empty cell.
    var messageId: String?
    /// The file to draw, once it is here (ours at once); nil while there is nothing to draw.
    var path: String?
    var isVideo = false
    var state: ChatGenericFileCellModel.State = .waitingConfirmation
    var incoming = true
    /// The share already moved.
    var progress: Float = 0
    /// KHANDAQ (task 14): the bytes of the item's file, what its share of the album's progress weighs.
    var bytes: Int64 = 0
    /// Its live progress while it moves; the tile follows it.
    var progressObject: ChatProgressProtocol?
    var startLoadingHandle: (() -> Void)?
    /// KHANDAQ (02.12.2026, inbox #106): a file of Khandaq Community that is here already: `startLoadingHandle` shows
    /// it.
    var showsOnTap = false
    var retryHandle: (() -> Void)?
    /// KHANDAQ (X-1): the Cancel of the item's own cell, which Cancel sending of the album's menu takes.
    var cancelHandle: (() -> Void)?
    var openHandle: (() -> Void)?
    /// KHANDAQ (inbox #137, docs/DESIGN-history-new-members.md rule 31): what a picture a new member got as a preview
    /// says to VoiceOver; nil for any other.
    var previewOnlyNote: String?
    /// KHANDAQ (task 14, DESIGN-media-albums.md 4.3): the shape of its picture (MediaAlbum.shape), once it is here; the
    /// grid takes the shapes once every cell has one.
    var shape: Int?

    /// An empty cell, of the same size as an item.
    static let empty = MediaAlbumTileModel()

    var isEmpty: Bool {
        return messageId == nil
    }

    /// The tile of a file entry filled as a conversation fills one (prepareFileCell, prepareGroupFileCell).
    init(file model: ChatGenericFileCellModel, messageId: String?, path: String?, isVideo: Bool, incoming: Bool) {
        self.messageId = messageId
        self.path = path
        self.isVideo = isVideo
        self.state = model.state
        self.incoming = incoming
        self.progress = model.transferProgress
        self.bytes = model.fileSizeBytes
        self.startLoadingHandle = model.startLoadingHandle
        self.showsOnTap = model.showsOnTap
        self.retryHandle = model.retryHandle
        self.cancelHandle = model.cancelHandle
        self.openHandle = model.openHandle
        self.previewOnlyNote = model.previewOnlyNote
    }

    init() {}
}

/// KHANDAQ (task 14, DESIGN-media-albums.md 4.3, as Android's MediaAlbumShapes): the shapes of the pictures of the cells
/// of albums, read from their files as a photo's or a video's own entry reads its size (mediaPixelSize): a photo after
/// its EXIF turn, a video's frame after its rotation; not from the smaller picture a cell draws. Kept by path; a file
/// that gives none is read again next time.
enum MediaAlbumShapes {
    private static let known = NSCache<NSString, NSNumber>()

    /// KHANDAQ (task 18, I9): another space opens: the shapes of its files go.
    static func forget() {
        known.removeAllObjects()
    }

    /// The shape of the picture of the file at `path`; nil when the file gives no size.
    static func shape(ofFileAt path: String, isVideo: Bool) -> Int? {
        if let q = known.object(forKey: path as NSString) {
            return q.intValue
        }
        guard let size = pixelSize(ofFileAt: path, isVideo: isVideo),
              let q = MediaAlbum.shape(width: Int(size.width.rounded()), height: Int(size.height.rounded())) else {
            return nil
        }
        known.setObject(NSNumber(value: q), forKey: path as NSString)
        return q
    }

    private static func pixelSize(ofFileAt path: String, isVideo: Bool) -> CGSize? {
        guard isVideo else {
            return ChatFileMediaLoader.imagePixelSize(at: path)
        }
        // KHANDAQ (task 18, I8): a video of the open second space is read through its resource loader.
        guard let track = SpaceMedia.asset(path).tracks(withMediaType: .video).first else {
            return nil
        }
        let turned = track.naturalSize.applying(track.preferredTransform)
        return CGSize(width: abs(turned.width), height: abs(turned.height))
    }
}

/// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the progress of the whole album, at its grid's bottom start corner, besides
/// each cell's own.
enum MediaAlbumProgress: Equatable {
    /// An album of ours while an item of it goes: the items that went whole of all of them, and the bytes that went of
    /// the bytes of all its items in percent, rounded down.
    case sending(sent: Int, count: Int, percent: Int)
    /// An album that comes while anything of it moves: the items here whole of all of them.
    case receiving(here: Int, count: Int)
    /// Items of ours that failed, once nothing else of the album goes; until they are sent again or deleted.
    case notSent(Int)

    /// The line of the cells of an album of `count` items as they are now; nil once every item went, came or stopped.
    static func of(_ tiles: [MediaAlbumTileModel], count: Int, incoming: Bool) -> MediaAlbumProgress? {
        let items = tiles.filter { !$0.isEmpty }
        let whole = items.filter { $0.state == .done }.count
        if incoming {
            // An empty cell is an item still to come (section 2.6).
            let moves = items.count < tiles.count || items.contains { $0.state == .loading || $0.state == .waitingConnection }
            return moves ? .receiving(here: whole, count: count) : nil
        }
        let failed = items.filter { $0.state == .cancelled }.count
        guard items.contains(where: { $0.state != .done && $0.state != .cancelled }) else {
            return failed > 0 ? .notSent(failed) : nil
        }
        let total = items.reduce(Int64(0)) { $0 + max(0, $1.bytes) }
        let went = items.reduce(Int64(0)) { sum, item in
            switch item.state {
                case .done:
                    return sum + max(0, item.bytes)
                case .cancelled:
                    // Send again sends it from its start.
                    return sum
                default:
                    return sum + Int64(Double(max(0, item.bytes)) * Double(max(0, min(1, item.progress))))
            }
        }
        return .sending(sent: whole, count: count, percent: total > 0 ? Int(min(100, went * 100 / total)) : 0)
    }

    var text: String {
        switch self {
            case .sending(let sent, let count, let percent):
                return String(localized: "media_album_sending_format", sent, count, percent)
            case .receiving(let here, let count):
                return String(localized: "media_album_received_format", here, count)
            case .notSent(let failed):
                return String(localized: "media_album_not_sent_format", failed)
        }
    }

    /// The share of its bar: only an album of ours that goes has one.
    var fraction: Float? {
        if case .sending(_, _, let percent) = self {
            return Float(percent) / 100
        }
        return nil
    }
}

/// One cell of the grid: the photo cropped to it, or a video's first frame with the play mark and its length at the
/// top start corner; the bar while it moves; the arrow while it waits for Accept, the eye while a file of Khandaq
/// Community that is here already waits for the tap; Send again or Download again after it stopped.
final class MediaAlbumTileView: UIControl {
    /// KHANDAQ (MED-28b, DESIGN-media-albums.md 4.2): the picture of a file as the cells read it, with the box in
    /// pixels it covers: a photo is read for a box, as Android's Glide reads one for the view of its cell (centerCrop);
    /// a video's frame, read at the size of every video's preview, covers any box. A cell no larger than its box takes
    /// the picture as it is.
    private final class Thumbnail {
        let image: UIImage
        let box: CGSize

        init(_ image: UIImage, box: CGSize) {
            self.image = image
            self.box = box
        }
    }

    /// One picture of each file: the picture a cell larger than its box reads takes its place (readThumbnail).
    private static let thumbnails: NSCache<NSString, Thumbnail> = {
        let cache = NSCache<NSString, Thumbnail>()
        cache.countLimit = 120
        return cache
    }()
    private static let durations = NSCache<NSString, NSString>()
    /// The box of a video's frame: any cell's.
    private static let anyBox = CGSize(width: CGFloat.greatestFiniteMagnitude, height: CGFloat.greatestFiniteMagnitude)

    /// KHANDAQ (MED-28b): reads the photo at a path down so that it covers a box in pixels, off the main thread; the
    /// tests put their own and count the reads.
    static var readPhoto: (String, CGSize) -> UIImage? = { path, box in
        let side = ChatFileMediaLoader.longerSide(ofPhotoAt: path, covering: box)
        return ChatFileMediaLoader.downsampledImage(at: path, maxPixelSide: side)
    }

    /// KHANDAQ (MED-28b): the pixels of a cell `size` points large on a screen of `scale`, each side rounded up: the
    /// box its photo is read to cover.
    static func pixelBox(of size: CGSize, scale: CGFloat) -> CGSize {
        return CGSize(width: (size.width * scale).rounded(.up), height: (size.height * scale).rounded(.up))
    }

    /// Whether a picture read to cover `box` covers `other` too.
    private static func box(_ box: CGSize, covers other: CGSize) -> Bool {
        return box.width >= other.width && box.height >= other.height
    }

    /// KHANDAQ (task 18, I9): another space opens: the thumbnails and lengths of its files go.
    static func forgetPictures() {
        thumbnails.removeAllObjects()
        durations.removeAllObjects()
    }

    private let imageView = UIImageView()
    private let glyphView = UIImageView()
    private let progressView = ProgressCircleView()
    /// KHANDAQ (redesign v2, C05): a video's length with the play glyph before it (AirMediaLengthView).
    private let badge = AirMediaLengthView()
    private var badgeLabel: UILabel {
        return badge.words
    }
    private(set) var model = MediaAlbumTileModel.empty
    /// KHANDAQ (MED-28b): the file of the read the cell asked for last and the box it asked it to cover, while the cell
    /// shows that file: a layout asks again only for a box this one does not cover, so no layout reads again what a
    /// read on its way or ended, a picture or none, was asked for.
    private var asked: (path: String, box: CGSize)?
    /// How many reads the cell asked for: a read ends shown only while it is the last of them and the cell still shows
    /// its file, so a cell given another file never shows a picture of the one before.
    private var reads = 0
    /// Whether the last read asked for is still on its way.
    private var isReading = false
    /// KHANDAQ (MSG-45, task 52): the tap a finger opens the tile with, which can wait for the double tap.
    private let waitingTap = UITapGestureRecognizer()

    /// "2 of 5", for VoiceOver.
    var place = ""
    /// KHANDAQ (task 14): the bar of the tile moved; the grid's line of the whole album follows.
    var onProgress: (() -> Void)?
    /// KHANDAQ (task 14): the line of the whole album, in this cell's own space, while it shows. Nothing of the cell is
    /// drawn under it: its ring and the length of its video hide, the line says what they would; its mark in the middle
    /// goes above the line where it fits (markFrame). A tap on the cell and VoiceOver still do what they do.
    var lineFrame: CGRect? {
        didSet {
            if lineFrame != oldValue {
                refreshMarks()
                setNeedsLayout()
            }
        }
    }
    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the time of the entry with its marks, in this cell's own space,
    /// where it stands over the grid (no caption holds it): a plate over the cell as the line is.
    var timeFrame: CGRect? {
        didSet {
            if timeFrame != oldValue {
                refreshMarks()
                setNeedsLayout()
            }
        }
    }
    /// The plates over the cell, the line and the time: nothing of the cell is drawn under them.
    private var plates: [CGRect] {
        return [lineFrame, timeFrame].compactMap { $0 }
    }
    /// KHANDAQ (task 14): the side the grid gives the mark in the middle of every cell of this one's row, the largest all
    /// of them leave room for; nil, as for a cell on its own, takes what the cell leaves room for (ownMarkSide).
    var rowMarkSide: CGFloat? {
        didSet {
            if rowMarkSide != oldValue {
                setNeedsLayout()
            }
        }
    }
    /// KHANDAQ (task 14): the length of the cell's video came or went; the grid gives its row the side of the mark again.
    var onMarks: (() -> Void)?
    /// The cell's item moves: its ring shows.
    private var moves = false
    /// The symbol of the mark in the middle, drawn at the side it has (layoutSubviews).
    private var glyphName: String?
    private var glyphSide: CGFloat = KQSize.control

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.sunken
        clipsToBounds = true

        imageView.contentMode = .scaleAspectFill
        imageView.clipsToBounds = true
        imageView.isUserInteractionEnabled = false
        addSubview(imageView)

        progressView.backgroundLineColor = KQColor.mediaControl
        progressView.lineColor = KQColor.fixedWhite
        progressView.isUserInteractionEnabled = false
        progressView.isHidden = true
        addSubview(progressView)

        glyphView.contentMode = .center
        glyphView.tintColor = KQColor.fixedWhite
        glyphView.backgroundColor = KQColor.mediaShade
        glyphView.layer.cornerRadius = KQSize.control / 2
        glyphView.clipsToBounds = true
        glyphView.isUserInteractionEnabled = false
        addSubview(glyphView)

        badge.isHidden = true
        // The length shows whole in the smallest cell and at the largest text.
        badgeLabel.adjustsFontSizeToFitWidth = true
        badgeLabel.minimumScaleFactor = 0.4
        addSubview(badge)

        isAccessibilityElement = true
        addTarget(self, action: #selector(tapped), for: .touchUpInside)
        // KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 2.4): a finger opens it through a tap that waits for the
        // double tap of the album, on a line that takes one (QuickReactionTaps); the press still shows.
        waitingTap.name = QuickReactionTaps.waitsName
        waitingTap.delaysTouchesEnded = false
        waitingTap.addTarget(self, action: #selector(waitingTapped))
        addGestureRecognizer(waitingTap)
    }

    /// The tile's own action of a touch is the waiting tap's: dropped here, sent by the tap once it is a tap. The
    /// system's action without a touch (a switch, a keyboard) acts at once.
    override func sendAction(_ action: Selector, to target: Any?, for event: UIEvent?) {
        guard event?.type != .touches else {
            return
        }
        super.sendAction(action, to: target, for: event)
    }

    /// VoiceOver's activation opens it at once (section 2.4): it is one action.
    override func accessibilityActivate() -> Bool {
        tapped()
        return true
    }

    @objc private func waitingTapped() {
        sendActions(for: .touchUpInside)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(_ model: MediaAlbumTileModel) {
        self.model = model
        self.model.progressObject?.updateProgress = { [weak self] progress in
            self?.updateProgress(progress)
        }
        self.model.progressObject?.updateEta = nil

        let glyph: String?
        switch model.state {
            case _ where model.isEmpty:
                glyph = nil
            case .waitingConfirmation where model.incoming && model.startLoadingHandle != nil:
                glyph = model.showsOnTap ? "eye" : "arrow.down"
            case .cancelled where model.retryHandle != nil:
                glyph = model.incoming ? "arrow.down" : "arrow.clockwise"
            case .done where model.isVideo:
                glyph = "play.fill"
            case .paused:
                glyph = "pause.fill"
            default:
                glyph = nil
        }
        glyphName = glyph
        refreshGlyph()
        moves = model.state == .loading || model.state == .waitingConnection
        refreshMarks()
        progressView.progress = CGFloat(max(0, min(1, model.progress)))

        takeFile()
        refreshSpokenText()
        setNeedsLayout()
    }

    func updateProgress(_ progress: Float) {
        guard model.state == .loading else {
            return
        }
        model.progress = progress
        progressView.progress = CGFloat(max(0, min(1, progress)))
        onProgress?()
    }

    /// The marks drawn over the picture: the ring, the mark in its middle, the length of a video.
    var marks: [UIView] {
        return [progressView, glyphView, badge]
    }

    /// Each mark shows while the cell has it and no plate (the line of the album, the time) stands over it; the length of
    /// a video also clears every mark the cell shows, as it cannot in a small cell.
    private func refreshMarks() {
        progressView.isHidden = !moves || isUnderPlate(progressView.frame)
        glyphView.isHidden = glyphView.image == nil || isUnderPlate(glyphView.frame)
        let shown = [progressView, glyphView].filter { !$0.isHidden }
        badge.isHidden = (badgeLabel.text ?? "").isEmpty || isUnderPlate(badge.frame)
            || shown.contains { $0.frame.intersects(badge.frame) }
    }

    /// The symbol in the middle, its weight in step with the side of its circle: 15 pt in one of 36.
    private func refreshGlyph() {
        let pointSize = (glyphSide * 15 / KQSize.control).rounded()
        glyphView.image = glyphName.flatMap {
            UIImage(systemName: $0, withConfiguration: UIImage.SymbolConfiguration(pointSize: pointSize, weight: .semibold))
        }
        glyphView.layer.cornerRadius = glyphSide / 2
    }

    /// The side of the mark in the middle of a cell of `size`: the largest of 36, 28 and 20 pt that keeps inside the
    /// cell, fits above the `plates` (the line of the album, the time) where one stands over the middle, and clears the
    /// `length` of the cell's video with a gap, so that both show. A length that no side clears gives way to the largest
    /// (refreshMarks).
    static func markSide(in size: CGSize, length: CGRect?, plates: [CGRect]) -> CGFloat {
        let inside = [KQSize.control, KQSize.controlSmall].filter { $0 <= min(size.width, size.height) - 2 * KQSpace.x8 }
            + [KQSize.badge]
        let clearOfThePlates = inside.filter { markFrame(side: $0, in: size, plates: plates) != nil }
        let clearOfTheLength = clearOfThePlates.filter { side in
            guard let length = length, let mark = markFrame(side: side, in: size, plates: plates) else {
                return true
            }
            return !mark.insetBy(dx: -KQSpace.x2, dy: -KQSpace.x2).intersects(length)
        }
        return clearOfTheLength.first ?? clearOfThePlates.first ?? inside[0]
    }

    /// Whether some side of the mark in the middle clears the `length` of the cell's video with a gap (markSide).
    static func someSideClears(_ length: CGRect, in size: CGSize, plates: [CGRect]) -> Bool {
        let inside = [KQSize.control, KQSize.controlSmall].filter { $0 <= min(size.width, size.height) - 2 * KQSpace.x8 }
            + [KQSize.badge]
        return inside.contains { side in
            guard let mark = markFrame(side: side, in: size, plates: plates) else {
                return false
            }
            return !mark.insetBy(dx: -KQSpace.x2, dy: -KQSpace.x2).intersects(length)
        }
    }

    /// KHANDAQ (redesign v2, C05): the length keeps its play glyph where a mark in the middle still clears the plate,
    /// else it drops the glyph, so that the length and the mark both show as they did before the glyph.
    private func fitLengthGlyph() {
        badge.showsGlyph = true
        guard glyphName != nil, !(badgeLabel.text ?? "").isEmpty,
              !Self.someSideClears(lengthFrame(), in: bounds.size, plates: plates) else {
            return
        }
        badge.showsGlyph = false
        if !Self.someSideClears(lengthFrame(), in: bounds.size, plates: plates) {
            badge.showsGlyph = true
        }
    }

    /// Where the mark of `side` stands in a cell of `size`: in the middle; where a plate (the line of the album, the
    /// time) stands over the middle, in the middle of the part of the cell above every plate under it, so that an item
    /// that failed says so on its own cell. Nil where it does not fit there: it stays in the middle, hidden under the
    /// plate (refreshMarks), the cell still saying its state to VoiceOver and acting on a tap.
    static func markFrame(side: CGFloat, in size: CGSize, plates: [CGRect]) -> CGRect? {
        var mark = CGRect(x: (size.width - side) / 2, y: (size.height - side) / 2, width: side, height: side)
        guard plates.contains(where: { $0.intersects(mark) }) else {
            return mark
        }
        // The plates of the bottom corners stand side by side: the mark goes above the higher of those under it.
        let under = plates.filter { $0.minX < mark.maxX && $0.maxX > mark.minX }
        let free = (under.map { $0.minY }.min() ?? size.height) - 2 * KQSpace.x2
        guard free >= side else {
            return nil
        }
        mark.origin.y = KQSpace.x2 + (free - side) / 2
        return mark
    }

    /// The side the cell's own mark in the middle leaves room for, by its length and the plates over it; nil while it has
    /// no such mark. The grid gives every cell of a row the smallest of its row (rowMarkSide).
    var ownMarkSide: CGFloat? {
        guard glyphName != nil else {
            return nil
        }
        fitLengthGlyph()
        let length = lengthFrame()
        let shows = !(badgeLabel.text ?? "").isEmpty && !isUnderPlate(length)
        return Self.markSide(in: bounds.size, length: shows ? length : nil, plates: plates)
    }

    /// The length of a video at the top start corner, as the cells of Android and the desktop have it.
    private func lengthFrame() -> CGRect {
        let plate = badge.sizeThatFits(.zero)
        let size = CGSize(width: min(plate.width, max(0, bounds.width - 2 * KQSpace.x6)),
                          height: min(plate.height, max(0, bounds.height - 2 * KQSpace.x6)))
        let leading = effectiveUserInterfaceLayoutDirection == .rightToLeft
            ? bounds.width - KQSpace.x6 - size.width : KQSpace.x6
        return CGRect(origin: CGPoint(x: leading, y: KQSpace.x6), size: size)
    }

    private func isUnderPlate(_ frame: CGRect) -> Bool {
        return plates.contains { $0.intersects(frame) }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        imageView.frame = bounds
        let ring = min(KQSize.control + KQSpace.x8, min(bounds.width, bounds.height) - KQSpace.x8)
        progressView.frame = CGRect(x: bounds.midX - ring / 2, y: bounds.midY - ring / 2, width: ring, height: ring)
        fitLengthGlyph()
        badge.frame = lengthFrame()

        let side = rowMarkSide ?? ownMarkSide ?? KQSize.control
        if side != glyphSide {
            glyphSide = side
            refreshGlyph()
        }
        glyphView.frame = Self.markFrame(side: side, in: bounds.size, plates: plates)
            ?? CGRect(x: bounds.midX - side / 2, y: bounds.midY - side / 2, width: side, height: side)
        refreshMarks()
        readThumbnail()
    }

    @objc private func tapped() {
        switch model.state {
            case .done:
                model.openHandle?()
            case .waitingConfirmation where model.incoming:
                model.startLoadingHandle?()
            case .cancelled:
                model.retryHandle?()
            default:
                break
        }
    }

    /// A test or the gallery hands the picture of the tile at once.
    func setThumbnail(_ image: UIImage?, duration: String?) {
        imageView.image = image
        badge.text = duration
        refreshMarks()
        setNeedsLayout()
        onMarks?()
    }

    /// KHANDAQ (MED-28b): the cell takes the file of its model. Another file shows the picture kept of it at once,
    /// whatever its size, or none, and is read for the cell at its next layout (readThumbnail); a read of the file
    /// before that ends later is not shown. The same file whose read gave nothing is read again then, as before.
    private func takeFile() {
        guard let path = model.path else {
            asked = nil
            reads += 1
            isReading = false
            setThumbnail(nil, duration: nil)
            return
        }
        if asked?.path == path {
            if !isReading && imageView.image == nil {
                asked = nil
            }
            return
        }
        asked = nil
        reads += 1
        isReading = false
        let key = path as NSString
        let kept = Self.thumbnails.object(forKey: key)
        setThumbnail(kept?.image, duration: Self.durations.object(forKey: key) as String?)
    }

    /// KHANDAQ (MED-28b, DESIGN-media-albums.md 4.2): the picture of the cell's file for the cell as it is drawn now,
    /// as Android's Glide reads one for the view of its cell: the picture kept when its box covers the cell's pixels,
    /// otherwise a read of the photo, off the main thread, for those pixels and the box kept together, so that one
    /// picture of the file serves both. A layout only starts the read, and only for a box neither the picture kept nor
    /// the read asked for last covers.
    private func readThumbnail() {
        guard let path = model.path, !isHidden else {
            return
        }
        let box = model.isVideo ? Self.anyBox : Self.pixelBox(of: bounds.size, scale: UIScreen.main.scale)
        guard box.width > 0, box.height > 0 else {
            return
        }
        let key = path as NSString
        let kept = Self.thumbnails.object(forKey: key)
        if let kept = kept, Self.box(kept.box, covers: box) {
            // Taken as asked for: a layout after the cache let it go reads nothing again for a box it covers.
            if asked?.path != path {
                asked = (path, kept.box)
            }
            if imageView.image !== kept.image {
                setThumbnail(kept.image, duration: Self.durations.object(forKey: key) as String?)
            }
            return
        }
        if let asked = asked, asked.path == path, Self.box(asked.box, covers: box) {
            return
        }
        let wanted = CGSize(width: max(box.width, kept?.box.width ?? 0), height: max(box.height, kept?.box.height ?? 0))
        asked = (path, wanted)
        reads += 1
        isReading = true
        let number = reads
        let done: (UIImage?, String?) -> Void = { [weak self] image, duration in
            let before = Self.thumbnails.object(forKey: key)
            let keeps = before.map { Self.box($0.box, covers: wanted) } ?? false
            if let image = image, !keeps {
                Self.thumbnails.setObject(Thumbnail(image, box: wanted), forKey: key)
            }
            if let duration = duration {
                Self.durations.setObject(duration as NSString, forKey: key)
            }
            guard let self = self, self.model.path == path, number == self.reads else {
                return
            }
            self.isReading = false
            // The picture kept when it covers as much: no second picture of the file.
            guard let shown = keeps ? before?.image : image else {
                return
            }
            self.setThumbnail(shown, duration: duration)
        }
        if model.isVideo {
            ChatFileMediaLoader.loadPreview(at: path) { preview in
                done(preview?.image, preview?.durationText)
            }
            return
        }
        let read = Self.readPhoto
        DispatchQueue.global(qos: .userInitiated).async {
            let image = read(path, wanted)
            DispatchQueue.main.async {
                done(image, nil)
            }
        }
    }

    private func refreshSpokenText() {
        let join = SpokenJoin.current
        let what = String(localized: model.isVideo ? "media_label_video" : "media_label_photo")
        accessibilityLabel = model.isEmpty ? place : what + join.parts + place
        let note: String?
        switch model.state {
            case _ where model.isEmpty:
                note = nil
            case .waitingConfirmation where model.incoming:
                note = String(localized: model.showsOnTap ? "air_file_waits_tap" : "air_file_accept")
            case .loading, .waitingConnection:
                note = AirFileEntryText.leftText(bytesTotal: 0, progress: model.progress)
            case .cancelled:
                note = String(localized: model.incoming ? "air_file_failed_incoming" : "air_file_failed_outgoing")
            case .paused:
                note = String(localized: "air_file_paused")
            default:
                note = nil
        }
        let spoken = [note, model.isEmpty ? nil : model.previewOnlyNote].compactMap { $0 }
        accessibilityValue = spoken.isEmpty ? nil : spoken.joined(separator: join.parts)
        accessibilityTraits = model.isEmpty ? UIAccessibilityTraitNone : UIAccessibilityTraitButton
        // Its mark of Send again may stand under a plate (the line, the time); VoiceOver offers it all the same.
        if model.state == .cancelled, model.retryHandle != nil {
            let title = AirFileEntryText.title(for: .retry, incoming: model.incoming)
            accessibilityCustomActions = [UIAccessibilityCustomAction(name: title) { [weak self] _ in
                guard let retry = self?.model.retryHandle else {
                    return false
                }
                retry()
                return true
            }]
        }
        else {
            accessibilityCustomActions = nil
        }
    }
}

/// KHANDAQ (media albums, DESIGN-media-albums.md 4.1): the grid of an album, the cells of MediaAlbum.drawnCells,
/// mirrored when the layout runs from the right. KHANDAQ (MED-28): at most 300 pt wide, as a photo alone and as Android
/// draws an album, and in a bubble with less room as wide as the room, its cells drawn at that width (pictureSize).
/// KHANDAQ (owner, 01.12.2026, bubbles): it fills its bubble as a photo does, and the corners of the bubble cut it
/// (BubbleView.showPicture).
final class MediaAlbumGridView: UIView, AirBubblePictureSizing {
    /// The widest the grid stands: the box of a photo alone (docs/MEDIA-BOX.md, inbox #170 and #177), since MED-28; it
    /// kept the 240 a photo had before that box (DESIGN-media-albums.md 4.1).
    static let width = Int(MediaBox.widest)

    private(set) var tiles: [MediaAlbumTileView] = []

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the line of the whole album at the grid's bottom start corner, no
    /// wider than three fifths of the grid, as Android and the desktop draw it, with one bar under its words while an
    /// album of ours goes; the time of an entry without a caption keeps the other bottom corner, and the ring of a cell
    /// the line stands over is hidden while it does.
    private(set) var progress: MediaAlbumProgress?
    private static let progressBarHeight: CGFloat = 3
    private let progressPill = UIView()
    private let progressLabel = UILabel()
    private let progressTrack = UIView()
    private let progressFill = UIView()
    /// How many items the album holds (0: no line) and whose it is.
    private var progressCount = 0
    private var progressIncoming = true
    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the time of the entry with its marks, in the grid's space, where it
    /// stands over the grid (no caption holds it); nil where it stands elsewhere. A plate over the cells, as the line is.
    var timeFrame: CGRect? {
        didSet {
            if timeFrame != oldValue {
                setNeedsLayout()
            }
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        // The cells never stand out of the grid: they are drawn at its width (MED-28).
        clipsToBounds = true

        progressPill.backgroundColor = KQColor.mediaShade
        progressPill.layer.cornerRadius = KQRadius.small
        progressPill.isUserInteractionEnabled = false
        progressPill.isHidden = true
        progressLabel.font = KQFont.tabular(KQFont.font(.caption))
        progressLabel.textColor = KQColor.fixedWhite
        progressLabel.adjustsFontSizeToFitWidth = true
        progressLabel.minimumScaleFactor = 0.6
        progressLabel.accessibilityIdentifier = "media.album.progress"
        progressTrack.backgroundColor = KQColor.mediaControl
        progressTrack.layer.cornerRadius = Self.progressBarHeight / 2
        progressTrack.clipsToBounds = true
        progressFill.backgroundColor = KQColor.fixedWhite
        progressTrack.addSubview(progressFill)
        progressPill.addSubview(progressLabel)
        progressPill.addSubview(progressTrack)
        addSubview(progressPill)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// `count`: how many items the album holds, from its tag, for the line of its progress; 0 shows none.
    func configure(_ models: [MediaAlbumTileModel], count: Int = 0, incoming: Bool = true) {
        while tiles.count < models.count {
            let tile = MediaAlbumTileView()
            insertSubview(tile, belowSubview: progressPill)
            tile.onProgress = { [weak self] in
                self?.refreshProgress()
            }
            tile.onMarks = { [weak self] in
                self?.setNeedsLayout()
            }
            tiles.append(tile)
        }
        for (index, tile) in tiles.enumerated() {
            tile.isHidden = index >= models.count
            if index < models.count {
                tile.place = String(localized: "media_album_counter_format", index + 1, models.count)
                tile.configure(models[index])
            }
        }
        progressCount = count
        progressIncoming = incoming
        refreshProgress()
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    /// The line read out after the cells, while it shows.
    var progressElements: [Any] {
        return progressPill.isHidden ? [] : [progressLabel]
    }

    private func refreshProgress() {
        let models = tiles.filter { !$0.isHidden }.map { $0.model }
        progress = progressCount > 0 ? MediaAlbumProgress.of(models, count: progressCount, incoming: progressIncoming) : nil
        progressLabel.text = progress?.text
        progressPill.isHidden = progress == nil
        progressTrack.isHidden = progress?.fraction == nil
        setNeedsLayout()
    }

    private func layoutProgress(mirrored: Bool) {
        guard let progress = progress else {
            for tile in tiles {
                tile.lineFrame = nil
            }
            return
        }
        let inset = KQSpace.x6
        // At most three fifths of the grid: the time of the album may stand at its other bottom corner.
        let widest = max(0, min(bounds.width - 2 * inset, bounds.width * 3 / 5) - 2 * KQSpace.x6)
        let text = progressLabel.sizeThatFits(CGSize(width: CGFloat.greatestFiniteMagnitude, height: .greatestFiniteMagnitude))
        let width = min(ceil(text.width), widest)
        let bar = progress.fraction == nil ? 0 : KQSpace.x2 + Self.progressBarHeight
        let height = ceil(text.height) + 2 * KQSpace.x2 + bar
        let pillWidth = width + 2 * KQSpace.x6
        progressPill.frame = CGRect(x: mirrored ? bounds.width - inset - pillWidth : inset, y: bounds.height - inset - height,
                                    width: pillWidth, height: height)
        progressLabel.frame = CGRect(x: KQSpace.x6, y: KQSpace.x2, width: width, height: ceil(text.height))
        // In the bottom row of 6 items and more a cell is too small for both: what of it the line stands over is hidden.
        for tile in tiles {
            tile.lineFrame = tile.isHidden ? nil : progressPill.convert(progressPill.bounds, to: tile)
        }
        guard let fraction = progress.fraction else {
            return
        }
        progressTrack.frame = CGRect(x: KQSpace.x6, y: progressLabel.frame.maxY + KQSpace.x2, width: width,
                                     height: Self.progressBarHeight)
        let filled = width * CGFloat(max(0, min(1, fraction)))
        progressFill.frame = CGRect(x: mirrored ? width - filled : 0, y: 0, width: filled, height: Self.progressBarHeight)
    }

    var cellCount: Int {
        return tiles.filter { !$0.isHidden }.count
    }

    override var intrinsicContentSize: CGSize {
        let drawn = drawnGrid(width: Self.width, mirrored: false)
        return CGSize(width: CGFloat(Self.width), height: CGFloat(drawn.height))
    }

    /// KHANDAQ (MED-28): the grid in a bubble that leaves it `room`: as wide as the room, at most `width`, at the
    /// height its cells have at that width, as Android measures the grid (AirEntryMetaLayout.setPicture). Not the
    /// widest grid taken down in proportion: the point its rounding may part by would cut the last row or leave a strip
    /// under it.
    func pictureSize(room: CGFloat) -> CGSize {
        let width = room.isFinite ? max(0, min(Self.width, Int(room.rounded(.down)))) : Self.width
        return CGSize(width: CGFloat(width), height: CGFloat(drawnGrid(width: width, mirrored: false).height))
    }

    /// The width the cells are drawn at: the grid's own, at most `width`; `width` while it has none.
    private var drawnWidth: Int {
        let own = Int(bounds.width.rounded(.down))
        return own > 0 ? min(own, Self.width) : Self.width
    }

    /// The cells drawn at `width` (DESIGN-media-albums.md 4.1), by the shapes of their pictures once every cell has one
    /// (4.3).
    private func drawnGrid(width: Int, mirrored: Bool) -> (cells: [MediaAlbum.Cell], height: Int) {
        let shown = tiles.filter { !$0.isHidden }
        return MediaAlbum.drawnCells(shown.count, shapes: shown.map { $0.model.shape }, width: width,
                                     mirrored: mirrored)
    }

    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            setNeedsLayout()
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.layoutDirection != traitCollection.layoutDirection {
            setNeedsLayout()
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let mirrored = effectiveUserInterfaceLayoutDirection == .rightToLeft
        let drawn = drawnGrid(width: drawnWidth, mirrored: mirrored)
        for (index, cell) in drawn.cells.enumerated() where index < tiles.count {
            tiles[index].frame = CGRect(x: cell.x, y: cell.y, width: cell.w, height: cell.h)
        }
        layoutProgress(mirrored: mirrored)
        for tile in tiles {
            tile.timeFrame = tile.isHidden ? nil : timeFrame.map { convert($0, to: tile) }
        }
        layoutMarks()
    }

    /// One side of the mark in the middle for every cell of a row, the cells of the same top and height: the largest all
    /// of them leave room for (a video's length, the line over them), so that no row shows two sizes of it and a row
    /// that nothing asks of keeps the largest.
    private func layoutMarks() {
        let shown = tiles.filter { !$0.isHidden }
        var sides: [[CGFloat]: CGFloat] = [:]
        for tile in shown {
            if let side = tile.ownMarkSide {
                let row = [tile.frame.minY, tile.frame.height]
                sides[row] = min(sides[row] ?? side, side)
            }
        }
        for tile in shown {
            tile.rowMarkSide = sides[[tile.frame.minY, tile.frame.height]]
        }
    }
}

/// The model of an album's entry: the entry of its anchor, as a file entry is filled, with the cells of its grid.
final class ChatAlbumCellModel: ChatOutgoingFileCellModel {
    var incoming = true

    override var kindSide: AirBubbleSide {
        return incoming ? .other : .own
    }
    var tiles: [MediaAlbumTileModel] = []
    /// What the album holds, from its tag ("Album: 5 photos"): what VoiceOver says of the grid.
    var holds = ""
    /// KHANDAQ (task 14): how many items the album holds, from its tag: what the line of its progress counts to.
    var count = 0

    /// The state of the whole entry, for its mark: failed when an item failed, on its way while one moves or waits,
    /// here once every item that is here is.
    static func entryState(_ states: [State]) -> State {
        for state in [State.cancelled, .loading, .paused, .waitingConnection, .waitingConfirmation] where states.contains(state) {
            return state
        }
        return states.isEmpty ? .loading : .done
    }
}

/// KHANDAQ (media albums, DESIGN-media-albums.md 1.2 and 4.2): an album as one entry: the author as for a photo, the
/// grid, the caption under it, the time and the marks after the caption, the reactions of all its rows under it.
/// KHANDAQ (owner, 01.12.2026, bubbles): the grid is the picture of the bubble, where a photo's preview stands.
final class ChatAlbumCell: ChatGenericFileCell {
    let gridView = MediaAlbumGridView()
    private var incoming = true
    private var holds = ""

    override var isIncoming: Bool {
        return incoming
    }

    override var ownAttachmentSpokenText: String? {
        return holds
    }

    override var picture: (view: UIView, size: CGSize)? {
        return (gridView, gridView.intrinsicContentSize)
    }

    override func setupWithTheme(_ theme: Theme, model: BaseCellModel) {
        if let album = model as? ChatAlbumCellModel {
            incoming = album.incoming
            holds = album.holds
            gridView.configure(album.tiles, count: album.count, incoming: album.incoming)
        }
        super.setupWithTheme(theme, model: model)
    }

    override func setEditing(_ editing: Bool, animated: Bool) {
        super.setEditing(editing, animated: animated)
        gridView.isUserInteractionEnabled = !editing
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        // KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the time with its marks over the grid, where no caption holds it,
        // is a plate over the cells as the line of the album is. The bubble places it; the grid keeps its cells clear of it.
        let meta = entry.meta
        let time = meta.isHidden || meta.superview == nil ? nil : meta.convert(meta.bounds, to: gridView)
        gridView.timeFrame = time.flatMap { gridView.bounds.intersects($0) ? $0 : nil }
    }

    override var replySwipeExcludedViews: [UIView] {
        return []
    }

    override var attachmentElements: [Any] {
        return super.attachmentElements + (gridView.tiles.filter { !$0.isHidden } as [Any]) + gridView.progressElements
    }
}
