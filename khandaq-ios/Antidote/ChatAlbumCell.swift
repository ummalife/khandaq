// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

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
    /// Its live progress while it moves; the tile follows it.
    var progressObject: ChatProgressProtocol?
    var startLoadingHandle: (() -> Void)?
    /// KHANDAQ (02.12.2026, inbox #106): a file of Khandaq Community that is here already: `startLoadingHandle` shows
    /// it.
    var showsOnTap = false
    var retryHandle: (() -> Void)?
    var openHandle: (() -> Void)?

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
        self.startLoadingHandle = model.startLoadingHandle
        self.showsOnTap = model.showsOnTap
        self.retryHandle = model.retryHandle
        self.openHandle = model.openHandle
    }

    init() {}
}

/// One cell of the grid: the photo cropped to it, or a video's first frame with the play mark and its length; the bar
/// while it moves; the arrow while it waits for Accept, the eye while a file of Khandaq Community that is here already
/// waits for the tap; Send again or Download again after it stopped.
final class MediaAlbumTileView: UIControl {
    private static let thumbnails: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.countLimit = 120
        return cache
    }()
    private static let durations = NSCache<NSString, NSString>()
    /// The longer side of a thumbnail, in pixels: a cell is at most 160 pt.
    private static let thumbnailSide: CGFloat = 160 * UIScreen.main.scale

    private let imageView = UIImageView()
    private let glyphView = UIImageView()
    private let progressView = ProgressCircleView()
    private let badge = UIView()
    private let badgeLabel = UILabel()
    private(set) var model = MediaAlbumTileModel.empty
    private var loadingPath: String?

    /// "2 of 5", for VoiceOver.
    var place = ""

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

        badge.backgroundColor = KQColor.mediaShade
        badge.layer.cornerRadius = KQRadius.small
        badge.isUserInteractionEnabled = false
        badge.isHidden = true
        badgeLabel.font = KQFont.tabular(KQFont.font(.caption))
        badgeLabel.textColor = KQColor.fixedWhite
        // The length shows whole in the smallest cell and at the largest text.
        badgeLabel.adjustsFontSizeToFitWidth = true
        badgeLabel.minimumScaleFactor = 0.4
        badge.addSubview(badgeLabel)
        addSubview(badge)

        isAccessibilityElement = true
        addTarget(self, action: #selector(tapped), for: .touchUpInside)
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
        glyphView.image = glyph.flatMap {
            UIImage(systemName: $0, withConfiguration: UIImage.SymbolConfiguration(pointSize: 15, weight: .semibold))
        }
        glyphView.isHidden = glyphView.image == nil

        let moves = model.state == .loading || model.state == .waitingConnection
        progressView.isHidden = !moves
        progressView.progress = CGFloat(max(0, min(1, model.progress)))

        loadThumbnail()
        refreshSpokenText()
        setNeedsLayout()
    }

    func updateProgress(_ progress: Float) {
        guard model.state == .loading else {
            return
        }
        model.progress = progress
        progressView.progress = CGFloat(max(0, min(1, progress)))
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        imageView.frame = bounds
        let ring = min(KQSize.control + KQSpace.x8, min(bounds.width, bounds.height) - KQSpace.x8)
        progressView.frame = CGRect(x: bounds.midX - ring / 2, y: bounds.midY - ring / 2, width: ring, height: ring)
        glyphView.frame = CGRect(x: bounds.midX - KQSize.control / 2, y: bounds.midY - KQSize.control / 2,
                                 width: KQSize.control, height: KQSize.control)
        let label = badgeLabel.intrinsicContentSize
        let size = CGSize(width: min(label.width + 2 * KQSpace.x6, max(0, bounds.width - 2 * KQSpace.x6)),
                          height: min(label.height + 2 * KQSpace.x2, max(0, bounds.height - 2 * KQSpace.x6)))
        let leading = effectiveUserInterfaceLayoutDirection == .rightToLeft
            ? bounds.width - KQSpace.x6 - size.width : KQSpace.x6
        badge.frame = CGRect(origin: CGPoint(x: leading, y: bounds.height - KQSpace.x6 - size.height), size: size)
        badgeLabel.frame = badge.bounds.insetBy(dx: KQSpace.x6, dy: KQSpace.x2)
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
        badgeLabel.text = duration
        badge.isHidden = (duration ?? "").isEmpty
        setNeedsLayout()
    }

    private func loadThumbnail() {
        guard let path = model.path else {
            loadingPath = nil
            setThumbnail(nil, duration: nil)
            return
        }
        let key = path as NSString
        if let cached = Self.thumbnails.object(forKey: key) {
            loadingPath = nil
            setThumbnail(cached, duration: Self.durations.object(forKey: key) as String?)
            return
        }
        guard loadingPath != path else {
            return
        }
        loadingPath = path
        setThumbnail(nil, duration: nil)
        let done: (UIImage?, String?) -> Void = { [weak self] image, duration in
            if let image = image {
                Self.thumbnails.setObject(image, forKey: key)
            }
            if let duration = duration {
                Self.durations.setObject(duration as NSString, forKey: key)
            }
            guard let self = self, self.loadingPath == path else {
                return
            }
            self.loadingPath = nil
            self.setThumbnail(image, duration: duration)
        }
        if model.isVideo {
            ChatFileMediaLoader.loadPreview(at: path) { preview in
                done(preview?.image, preview?.durationText)
            }
            return
        }
        DispatchQueue.global(qos: .userInitiated).async {
            let image = ChatFileMediaLoader.downsampledImage(at: path, maxPixelSide: Self.thumbnailSide)
            DispatchQueue.main.async {
                done(image, nil)
            }
        }
    }

    private func refreshSpokenText() {
        let what = String(localized: model.isVideo ? "media_label_video" : "media_label_photo")
        accessibilityLabel = model.isEmpty ? place : what + ", " + place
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
        accessibilityValue = note
        accessibilityTraits = model.isEmpty ? UIAccessibilityTraitNone : UIAccessibilityTraitButton
    }
}

/// KHANDAQ (media albums, DESIGN-media-albums.md 4.1): the grid of an album, 240 pt wide as a single photo is: the
/// cells of MediaAlbum.drawnCells, mirrored when the layout runs from the right. KHANDAQ (owner, 01.12.2026, bubbles): it
/// fills its bubble as a photo does, and the corners of the bubble cut it (BubbleView.showPicture).
final class MediaAlbumGridView: UIView {
    /// The width of a single photo (LoadingImageView.Constants.PreviewMaxWidth).
    static let width = Int(LoadingImageView.Constants.PreviewMaxWidth)

    private(set) var tiles: [MediaAlbumTileView] = []

    override init(frame: CGRect) {
        super.init(frame: frame)
        // A bubble narrower than the grid shows its start; the cells never stand out of it.
        clipsToBounds = true
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(_ models: [MediaAlbumTileModel]) {
        while tiles.count < models.count {
            let tile = MediaAlbumTileView()
            addSubview(tile)
            tiles.append(tile)
        }
        for (index, tile) in tiles.enumerated() {
            tile.isHidden = index >= models.count
            if index < models.count {
                tile.place = String(localized: "media_album_counter_format", index + 1, models.count)
                tile.configure(models[index])
            }
        }
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    var cellCount: Int {
        return tiles.filter { !$0.isHidden }.count
    }

    override var intrinsicContentSize: CGSize {
        let drawn = MediaAlbum.drawnCells(cellCount, width: Self.width, mirrored: false)
        return CGSize(width: CGFloat(Self.width), height: CGFloat(drawn.height))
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
        let drawn = MediaAlbum.drawnCells(cellCount, width: Self.width, mirrored: mirrored)
        for (index, cell) in drawn.cells.enumerated() where index < tiles.count {
            tiles[index].frame = CGRect(x: cell.x, y: cell.y, width: cell.w, height: cell.h)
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
            gridView.configure(album.tiles)
        }
        super.setupWithTheme(theme, model: model)
    }

    override func setEditing(_ editing: Bool, animated: Bool) {
        super.setEditing(editing, animated: animated)
        gridView.isUserInteractionEnabled = !editing
    }

    override var replySwipeExcludedViews: [UIView] {
        return []
    }

    override var accessibilityElements: [Any]? {
        get {
            let tiles = gridView.tiles.filter { !$0.isHidden }
            return (super.accessibilityElements ?? []) + tiles
        }
        set {}
    }
}
