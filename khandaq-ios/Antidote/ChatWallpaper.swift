// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// KHANDAQ (task 16, stage 3): the tiles of the patterns, each drawn once into a bitmap and repeated
/// (design/DESIGN.md, "Chat backgrounds" and "Performance"): one bitmap per pattern, scale and screen scale, two kept
/// at most, the current and the previous. The strokes and dots are drawn at full opacity in the pattern's ink, clipped
/// to the tile, and the view lays the tile over the ground at the ink's alpha, so where two strokes cross nothing grows
/// darker. The ink is part of what a bitmap is kept by: UIColor(patternImage:) draws the picture as it is, so the
/// other side of a theme is a bitmap of its own.
final class KQPatternTiles {
    /// What a conversation draws from: the current tile and the previous one.
    static let shared = KQPatternTiles(limit: 2)

    struct Key: Hashable {
        let pattern: String
        let scale: Double
        let screenScale: CGFloat
        /// The ink, #RRGGBBAA, opaque.
        let ink: UInt32
    }

    let limit: Int
    private var kept: [(key: Key, image: UIImage)] = []
    /// How many tiles were drawn, rather than found kept: for the tests.
    private(set) var drawCount = 0

    init(limit: Int) {
        self.limit = max(1, limit)
    }

    /// The bitmaps kept, the most recent last.
    var keys: [Key] {
        return kept.map { $0.key }
    }

    /// The tile of a pattern of the set, drawn once and kept; nil for a pattern that is no tile.
    func image(_ key: Key) -> UIImage? {
        if let index = kept.firstIndex(where: { $0.key == key }) {
            let found = kept.remove(at: index)
            kept.append(found)
            return found.image
        }
        guard case .some(.tile(let tile)) = KQBackgroundTokens.geometry[key.pattern] else {
            return nil
        }
        let image = KQPatternTiles.draw(tile, scale: key.scale, screenScale: key.screenScale, ink: key.ink)
        drawCount += 1
        kept.append((key, image))
        if kept.count > limit {
            kept.removeFirst(kept.count - limit)
        }
        return image
    }

    /// A tile in whole pixels of the screen, its geometry stretched to them so it repeats without a seam (the honeycomb
    /// is 0.866 units high), its strokes `stroke` points wide at every scale with round caps and joins, and every
    /// stroke and dot at full opacity, those of the eight tiles around it that reach into it included.
    static func draw(_ tile: KQPatternTile, scale: Double, screenScale: CGFloat, ink: UInt32) -> UIImage {
        let unit = CGFloat(KQBackgroundTokens.unit * scale)
        let pixels = CGSize(width: max(1, (CGFloat(tile.width) * unit * screenScale).rounded()),
                            height: max(1, (CGFloat(tile.height) * unit * screenScale).rounded()))
        let size = CGSize(width: pixels.width / screenScale, height: pixels.height / screenScale)
        let unitX = size.width / CGFloat(tile.width)
        let unitY = size.height / CGFloat(tile.height)
        let format = UIGraphicsImageRendererFormat()
        format.scale = screenScale
        format.opaque = false
        return UIGraphicsImageRenderer(size: size, format: format).image { context in
            let canvas = context.cgContext
            canvas.clip(to: CGRect(origin: .zero, size: size))
            let colour = KQColor.rgba(ink | 0xFF).cgColor
            canvas.setStrokeColor(colour)
            canvas.setFillColor(colour)
            canvas.setLineWidth(CGFloat(KQBackgroundTokens.stroke))
            canvas.setLineJoin(.round)
            canvas.setLineCap(.round)
            for across in [-1.0, 0.0, 1.0] {
                for down in [-1.0, 0.0, 1.0] {
                    let dx = across * tile.width, dy = down * tile.height
                    func point(_ x: Double, _ y: Double) -> CGPoint {
                        return CGPoint(x: CGFloat(x + dx) * unitX, y: CGFloat(y + dy) * unitY)
                    }
                    for line in tile.lines where line.count >= 4 {
                        canvas.move(to: point(line[0], line[1]))
                        for index in stride(from: 2, to: line.count - 1, by: 2) {
                            canvas.addLine(to: point(line[index], line[index + 1]))
                        }
                        if tile.closed {
                            canvas.closePath()
                        }
                        // Each stroke on its own: at full opacity a second one over it changes nothing.
                        canvas.strokePath()
                    }
                    for dot in tile.dots {
                        let corner = point(dot.x - dot.radius, dot.y - dot.radius)
                        canvas.fillEllipse(in: CGRect(x: corner.x, y: corner.y, width: CGFloat(2 * dot.radius) * unitX,
                                                      height: CGFloat(2 * dot.radius) * unitY))
                    }
                }
            }
        }
    }
}

/// KHANDAQ (task 16, stage 3): the wallpaper under the log of a conversation (design/DESIGN.md, "Chat backgrounds"),
/// never moving with it: the ground (`chat-ground` of the palette in force, or a chat's solid colour of the side, its
/// OKLCH lightness moved by the brightness), then a gradient (derive.gradient_stops, linear down the view or radial
/// from its top middle), a pattern's tile repeated in `ink-3` at the ink's alpha, aurora's soft shapes or the waves of
/// dunes. Layers only: nothing is drawn per frame or per row, the tile is a kept bitmap and the soft patterns are made
/// again only for a new size. Never mirrored right to left: the layers do not follow the direction of the screen.
final class ChatWallpaperView: UIView {
    /// The wallpaper drawn; nil draws what the chat of `chatKey` draws in force (ThemeAppearance.background(forChat:)).
    var shown: KQBackground? {
        didSet {
            if shown != oldValue {
                setNeedsLayout()
            }
        }
    }

    /// KHANDAQ (task 16, stage 3, part 2): the key of the conversation's chat (ChatWallpaperTarget), whose own entry it
    /// draws over the wallpaper of every chat; nil for a conversation without one (Saved Messages, a member's private
    /// messages), which draws the wallpaper of every chat.
    var chatKey: String? {
        didSet {
            if chatKey != oldValue {
                setNeedsLayout()
            }
        }
    }

    /// The log this wallpaper stands under (install): its pictures' corners are drawn in this wallpaper's ground.
    private(set) weak var log: UIView?

    /// The palette drawn; nil for the palette in force.
    var palette: KQPalette? {
        didSet {
            setNeedsLayout()
        }
    }

    /// The tiles drawn from: the conversations share the two kept; a screen of many (the picker) has its own.
    var tiles = KQPatternTiles.shared

    /// A view whose bottom the wallpaper reaches, whatever the height of this one: the log grows shorter when the
    /// keyboard comes up, and the wallpaper under it stays where it was, cut by this view's bounds. Nil: these bounds.
    weak var reachesBottomOf: UIView?

    /// The wallpaper, as large as it is drawn; this view clips it.
    private let canvas = UIView()
    private let patternView = UIView()
    private var gradient: CAGradientLayer?
    private var softLayers: [CALayer] = []

    /// KHANDAQ (task 16, stage 3, part 3): a photo's picture the screen holds (the chosen one, blurred as it will be
    /// stored): drawn in place of the stored file.
    var photoImage: CGImage? {
        didSet {
            if photoImage !== oldValue {
                setNeedsLayout()
            }
        }
    }

    /// Whether a photo without `photoImage` is decoded from its file: a conversation's view; not the wallpaper screen's,
    /// which gives its views the picture it holds.
    var loadsStoredPhoto = true

    /// The one stored picture a conversation keeps, decoded at its size, and the work that decodes it.
    private var loadedPhoto: (id: String, maxPixel: Int, image: CGImage)?
    private var loadingPhoto: (id: String, maxPixel: Int)?

    /// The picture of the photo drawn, for the tests: nil unless a photo is drawn.
    private(set) var photoDrawn: CGImage?

    /// What the layers stand for, so they are made again only when it changes.
    private struct Drawn: Equatable {
        let background: KQBackground
        let table: [UInt32]
        let dark: Bool
        let size: CGSize
        let screenScale: CGFloat
        /// The picture of a photo, by identity.
        let picture: ObjectIdentifier?
    }

    private var drawn: Drawn?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        accessibilityElementsHidden = true
        clipsToBounds = true
        canvas.isUserInteractionEnabled = false
        patternView.isUserInteractionEnabled = false
        canvas.addSubview(patternView)
        addSubview(canvas)
        accessibilityIdentifier = "chat.wallpaper"
        NotificationCenter.default.addObserver(self, selector: #selector(chatWallpaperChanged(_:)),
                                               name: ThemeAppearance.chatWallpaperDidChangeNotification, object: nil)
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The wallpaper this view draws.
    var background: KQBackground {
        return shown ?? ThemeAppearance.drawnBackground(forChat: chatKey)
    }

    /// The ground under every layer, on the side of this view's traits.
    var groundValue: UInt32 {
        let table = sideTable()
        return ChatWallpaperView.ground(background, chatGround: table[KQColorRole.chatGround.rawValue],
                                        dark: traitCollection.userInterfaceStyle == .dark)
    }

    /// A chat's own wallpaper was applied or reset: this view, if it is that chat's, draws it at once, and the corners
    /// of the pictures of its log follow (they are drawn in its ground).
    @objc private func chatWallpaperChanged(_ notification: Notification) {
        guard shown == nil, let key = chatKey?.uppercased(),
              (notification.userInfo?[ThemeAppearance.chatKeyInfo] as? String)?.uppercased() == key else {
            return
        }
        setNeedsLayout()
        layoutIfNeeded()
        ChatWallpaperView.layOutAgain(log)
    }

    /// Every view of a log laid out again: the bubbles draw the corners over their pictures anew.
    private static func layOutAgain(_ view: UIView?) {
        guard let view = view else {
            return
        }
        view.setNeedsLayout()
        view.subviews.forEach { layOutAgain($0) }
    }

    /// The tile of the pattern drawn, for the tests: nil unless a pattern of tiles is drawn.
    var patternImage: UIImage? {
        return patternView.isHidden ? nil : patternTile
    }

    private var patternTile: UIImage?

    /// The layers of the soft patterns drawn, for the tests.
    var softLayerCount: Int {
        return softLayers.count
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        refresh()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if traitCollection.userInterfaceStyle != previousTraitCollection?.userInterfaceStyle
            || traitCollection.displayScale != previousTraitCollection?.displayScale {
            setNeedsLayout()
        }
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        setNeedsLayout()
    }

    private func sideTable() -> [UInt32] {
        let palette = self.palette ?? KQPalette.current
        let table = traitCollection.userInterfaceStyle == .dark ? palette.dark : palette.light
        return table.count == KQColorRole.allCases.count ? table : KQDerive.base(dark: false)
    }

    /// The ground of a wallpaper over a side's chat-ground: a solid's own colour of that side, else chat-ground; moved
    /// by the brightness. A photo draws as none until stage 3 brings its file.
    static func ground(_ background: KQBackground, chatGround: UInt32, dark: Bool) -> UInt32 {
        let brightness = background.brightness ?? 0
        switch background.kind {
            case .solid:
                return KQBackgrounds.ground(background.solidColour(dark: dark) ?? chatGround, brightness: brightness)
            case .gradient, .pattern:
                return KQBackgrounds.ground(chatGround, brightness: brightness)
            case .none, .photo:
                return chatGround
        }
    }

    /// The size the wallpaper is drawn at: this view's, or down to the bottom of `reachesBottomOf`.
    private var canvasSize: CGSize {
        var height = bounds.height
        if let host = reachesBottomOf, host !== self, isDescendant(of: host) {
            let top = convert(CGPoint.zero, to: host).y
            height = max(height, host.bounds.height - top)
        }
        return CGSize(width: bounds.width, height: height)
    }

    /// Makes the layers again when the wallpaper, the palette, the side, the size or the screen changed.
    func refresh() {
        let size = canvasSize
        let screenScale = window?.screen.scale ?? traitCollection.displayScale
        let scale = screenScale > 0 ? screenScale : UIScreen.main.scale
        let shownBackground = background
        let picture = photoPicture(shownBackground, size: size, screenScale: scale)
        let now = Drawn(background: shownBackground, table: sideTable(), dark: traitCollection.userInterfaceStyle == .dark,
                        size: size, screenScale: scale, picture: picture.map { ObjectIdentifier($0) })
        guard now != drawn else {
            return
        }
        drawn = now
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        defer {
            CATransaction.commit()
        }
        canvas.frame = CGRect(origin: .zero, size: size)
        patternView.frame = canvas.bounds
        let table = now.table
        let chatGround = table[KQColorRole.chatGround.rawValue]
        let floor = ChatWallpaperView.ground(now.background, chatGround: chatGround, dark: now.dark)
        canvas.backgroundColor = KQColor.rgba(floor)
        gradient?.removeFromSuperlayer()
        gradient = nil
        softLayers.forEach { $0.removeFromSuperlayer() }
        softLayers = []
        patternView.isHidden = true
        patternView.backgroundColor = nil
        patternTile = nil
        photoDrawn = nil
        switch now.background.kind {
            case .gradient:
                drawGradient(table, now.background, size: size)
            case .pattern:
                drawPattern(table, now.background, size: size, screenScale: now.screenScale)
            case .photo:
                drawPhoto(table, now.background, picture: picture, size: size, dark: now.dark)
            case .none, .solid:
                break
        }
    }

    /// The picture of a photo wallpaper: the screen's, else the stored file decoded once at this view's size off the
    /// main thread (the ground shows meanwhile); nil for another kind.
    private func photoPicture(_ background: KQBackground, size: CGSize, screenScale: CGFloat) -> CGImage? {
        guard background.kind == .photo else {
            loadedPhoto = nil
            return nil
        }
        if let image = photoImage {
            loadedPhoto = nil
            loadingPhoto = nil
            return image
        }
        guard loadsStoredPhoto, let id = background.photo, size.width > 0, size.height > 0 else {
            return nil
        }
        let maxPixel = Int((Swift.max(size.width, size.height) * screenScale).rounded(.up))
        if let loaded = loadedPhoto, loaded.id == id, loaded.maxPixel >= maxPixel {
            return loaded.image
        }
        if loadingPhoto?.id != id || (loadingPhoto?.maxPixel ?? 0) < maxPixel {
            loadingPhoto = (id, maxPixel)
            ChatWallpaperPhotos.queue.async { [weak self] in
                let image = ChatWallpaperPhotos.load(id, maxPixel: maxPixel)
                DispatchQueue.main.async {
                    guard let self = self, self.loadingPhoto?.id == id else {
                        return
                    }
                    self.loadingPhoto = nil
                    if let image = image {
                        // One kept: the previous picture goes.
                        self.loadedPhoto = (id, maxPixel, image)
                        self.setNeedsLayout()
                    }
                }
            }
        }
        return loadedPhoto?.id == id ? loadedPhoto?.image : nil
    }

    /// A photo: aspect-filled and centred, never stretched or mirrored, under chat-ground at the dim of the side drawn,
    /// so it fades towards the ground of the conversation.
    private func drawPhoto(_ table: [UInt32], _ background: KQBackground, picture: CGImage?, size: CGSize, dark: Bool) {
        guard let picture = picture, size.width > 0, size.height > 0 else {
            return
        }
        let layer = CALayer()
        layer.frame = CGRect(origin: .zero, size: size)
        layer.contents = picture
        layer.contentsGravity = kCAGravityResizeAspectFill
        layer.masksToBounds = true
        canvas.layer.addSublayer(layer)
        softLayers.append(layer)
        let dim = (dark ? background.dimDark : background.dimLight) ?? 0
        if dim > 0 {
            let veil = CALayer()
            veil.frame = layer.frame
            veil.backgroundColor = KQColor.rgba(KQBackgrounds.withAlpha(table[KQColorRole.chatGround.rawValue], dim)).cgColor
            canvas.layer.addSublayer(veil)
            softLayers.append(veil)
        }
        photoDrawn = picture
    }

    private func drawGradient(_ table: [UInt32], _ background: KQBackground, size: CGSize) {
        let stops = KQBackgrounds.gradientStops(table, brightness: background.brightness ?? 0)
        guard stops.top != stops.bottom, size.width > 0, size.height > 0 else {
            return
        }
        let layer = CAGradientLayer()
        layer.frame = CGRect(origin: .zero, size: size)
        layer.colors = [KQColor.rgba(stops.top).cgColor, KQColor.rgba(stops.bottom).cgColor]
        if background.isRadial {
            // From the centre of the tokens (the top middle); the stop is reached at radialRadius of the view's height
            // and holds beyond it. The circle drawn reaches the farthest corner, so nothing of the view lies outside it.
            let centre = CGPoint(x: CGFloat(KQBackgroundTokens.radialCentre.x) * size.width,
                                 y: CGFloat(KQBackgroundTokens.radialCentre.y) * size.height)
            let reach = CGFloat(KQBackgroundTokens.radialRadius) * size.height
            let farthest = [CGPoint.zero, CGPoint(x: size.width, y: 0), CGPoint(x: 0, y: size.height),
                            CGPoint(x: size.width, y: size.height)].map { hypot($0.x - centre.x, $0.y - centre.y) }.max() ?? 1
            layer.type = kCAGradientLayerRadial
            layer.startPoint = CGPoint(x: centre.x / size.width, y: centre.y / size.height)
            layer.endPoint = CGPoint(x: (centre.x + farthest) / size.width, y: (centre.y + farthest) / size.height)
            layer.locations = [0, NSNumber(value: Double(min(1, reach / max(farthest, 1))))]
        } else {
            layer.startPoint = CGPoint(x: 0.5, y: 0)
            layer.endPoint = CGPoint(x: 0.5, y: 1)
        }
        canvas.layer.insertSublayer(layer, below: patternView.layer)
        gradient = layer
    }

    private func drawPattern(_ table: [UInt32], _ background: KQBackground, size: CGSize, screenScale: CGFloat) {
        guard let id = background.pattern, let geometry = KQBackgroundTokens.geometry[id] else {
            return
        }
        let alpha = KQBackgrounds.patternAlpha(background.intensity ?? KQBackgrounds.defaultIntensity(id))
        let ink = table[KQColorRole.ink3.rawValue] | 0xFF
        switch geometry {
            case .tile:
                let key = KQPatternTiles.Key(pattern: id, scale: background.scale ?? KQBackgroundTokens.defaults.scale,
                                             screenScale: screenScale, ink: ink)
                guard let tile = tiles.image(key) else {
                    return
                }
                patternTile = tile
                patternView.backgroundColor = UIColor(patternImage: tile)
                patternView.alpha = CGFloat(alpha)
                patternView.isHidden = false
            case .blobs(let blobs):
                // Aurora's shapes take the soft share of the alpha, as the waves do (task 16, stage 3, part 2).
                let middle = alpha * KQBackgroundTokens.inkAlpha.soft
                for blob in blobs {
                    let colour = table[blob.role.rawValue]
                    let layer = CAGradientLayer()
                    layer.type = kCAGradientLayerRadial
                    layer.frame = CGRect(x: CGFloat(blob.x - blob.rx) * size.width, y: CGFloat(blob.y - blob.ry) * size.height,
                                         width: CGFloat(2 * blob.rx) * size.width, height: CGFloat(2 * blob.ry) * size.height)
                    layer.startPoint = CGPoint(x: 0.5, y: 0.5)
                    layer.endPoint = CGPoint(x: 1, y: 1)
                    layer.colors = [KQColor.rgba(KQBackgrounds.withAlpha(colour, middle)).cgColor,
                                    KQColor.rgba(colour & 0xFFFF_FF00).cgColor]
                    canvas.layer.addSublayer(layer)
                    softLayers.append(layer)
                }
            case .bands(let bands):
                let soft = Float(alpha * KQBackgroundTokens.inkAlpha.soft)
                for band in bands {
                    let layer = CAShapeLayer()
                    layer.frame = CGRect(origin: .zero, size: size)
                    layer.path = ChatWallpaperView.wave(band, size: size)
                    layer.fillColor = KQColor.rgba(ink).cgColor
                    layer.opacity = soft
                    canvas.layer.addSublayer(layer)
                    softLayers.append(layer)
                }
        }
    }

    /// The area under a wave of dunes, across the whole width.
    static func wave(_ band: KQPatternBand, size: CGSize) -> CGPath {
        let path = CGMutablePath()
        let width = Double(size.width), height = Double(size.height)
        func y(_ x: Double) -> CGFloat {
            let turn = width > 0 ? x / width / band.period + band.phase : 0
            return CGFloat((band.y + band.amplitude * sin(2 * Double.pi * turn)) * height)
        }
        path.move(to: CGPoint(x: 0, y: y(0)))
        let step = Swift.max(1, KQBackgroundTokens.waveStep)
        var x = step
        while x < width {
            path.addLine(to: CGPoint(x: CGFloat(x), y: y(x)))
            x += step
        }
        path.addLine(to: CGPoint(x: CGFloat(width), y: y(width)))
        path.addLine(to: CGPoint(x: CGFloat(width), y: CGFloat(height)))
        path.addLine(to: CGPoint(x: 0, y: CGFloat(height)))
        path.closeSubpath()
        return path
    }

    /// KHANDAQ (task 16, stage 3): the ground of the log of every chat on the side the traits ask for: what the corners
    /// of a picture in a bubble are drawn in, so they stand on the ground the wallpaper moved.
    static var logGround: UIColor {
        return logGround(of: ThemeAppearance.drawnBackground(forChat: nil))
    }

    /// The ground of a wallpaper on the side the traits ask for, in the palette in force.
    private static func logGround(of background: KQBackground) -> UIColor {
        return UIColor { traits in
            let dark = traits.userInterfaceStyle == .dark
            let table = dark ? KQPalette.current.dark : KQPalette.current.light
            guard table.count == KQColorRole.allCases.count else {
                return KQColor.chatGround.resolvedColor(with: traits)
            }
            return KQColor.rgba(ground(background, chatGround: table[KQColorRole.chatGround.rawValue], dark: dark))
        }
    }

    /// KHANDAQ (task 16, stage 3, part 2): the ground of the log `view` stands in (a bubble of it): that of the
    /// wallpaper installed under that log, which may be the chat's own; the ground of every chat's when the view is in
    /// no such log (yet).
    static func logGround(around view: UIView) -> UIColor {
        return logGround(of: background(around: view) ?? ThemeAppearance.drawnBackground(forChat: nil))
    }

    /// KHANDAQ (task 16, stage 3, part 3): whether what draws under the log `view` stands in is one flat colour (none, a
    /// solid colour, a photo without its file): the corners over a picture may be painted in it rather than cut. A view
    /// in no log (yet) stands over no wallpaper: flat.
    static func isFlat(around view: UIView) -> Bool {
        switch background(around: view)?.kind ?? .none {
            case .none, .solid:
                return true
            case .gradient, .pattern, .photo:
                return false
        }
    }

    /// The wallpaper installed under the log `view` stands in, which may be the chat's own; nil when the view is in no
    /// such log (yet).
    private static func background(around view: UIView) -> KQBackground? {
        var node = view.superview
        while let current = node {
            if let host = current.superview {
                for case let wallpaper as ChatWallpaperView in host.subviews where wallpaper.log === current {
                    return wallpaper.background
                }
            }
            node = current.superview
        }
        return nil
    }
}

extension ChatWallpaperView {
    /// The wallpaper under a log: in `host` below it, over the log's frame and reaching the bottom of `host`, so the
    /// keyboard shortens the log and leaves the wallpaper where it was; the log itself clear. The bars around the log
    /// keep their own grounds. `chat`: the key of the conversation's chat, whose own wallpaper wins (part 2).
    @discardableResult
    static func install(under log: UITableView, in host: UIView, chat: String? = nil) -> ChatWallpaperView {
        let wallpaper = ChatWallpaperView()
        wallpaper.chatKey = chat
        wallpaper.log = log
        wallpaper.reachesBottomOf = host
        host.insertSubview(wallpaper, belowSubview: log)
        wallpaper.snp.makeConstraints {
            $0.edges.equalTo(log)
        }
        log.backgroundColor = .clear
        return wallpaper
    }
}

/// KHANDAQ (task 16, stage 3, part 2): a chat that can have a wallpaper of its own (design/DESIGN.md, "A wallpaper for one
/// chat, in detail"): a person, keyed by their public key, or a group, by its chat id, upper case hex. Saved Messages
/// and the private messages with a member of a group have none: they draw the wallpaper of every chat.
struct ChatWallpaperTarget {
    let key: String
    /// The chat's name, the title of its screen.
    let name: String
    /// Whether the chat and what its screen was opened from are still there: the screen writes nothing once they went
    /// (a conversation whose managers went, a contact removed, a group left, a profile closed).
    let isThere: () -> Bool

    /// The key of a chat's own wallpaper; nil for a chat that can have none, or one that went.
    static func key(of chat: OCTChat) -> String? {
        guard !chat.isInvalidated, !chat.isSavedMessages else {
            return nil
        }
        if chat.isGroup {
            let id = (chat.groupChatIdHex ?? "").uppercased()
            return id.count == 64 ? id : nil
        }
        guard let friend = chat.friends.lastObject() as? OCTFriend, !friend.isInvalidated else {
            return nil
        }
        let key = friend.publicKey.uppercased()
        return key.isEmpty ? nil : key
    }

    /// A chat's own wallpaper, while the chat is there and `alsoThere` (the managers of the screen it was opened from)
    /// holds; nil for a chat that can have none.
    static func of(_ chat: OCTChat, alsoThere: @escaping () -> Bool = { true }) -> ChatWallpaperTarget? {
        guard let key = key(of: chat) else {
            return nil
        }
        let name: String
        if chat.isGroup {
            let title = ChatListContent.groupTitle(for: chat)
            name = title.isEmpty ? String(localized: "group_chat_default_title") : title
        }
        else {
            name = (chat.friends.lastObject() as? OCTFriend)?.displayName ?? ""
        }
        return ChatWallpaperTarget(key: key, name: name, isThere: { [weak chat] in
            guard let chat = chat, !chat.isInvalidated, ChatWallpaperTarget.key(of: chat) == key else {
                return false
            }
            return alsoThere()
        })
    }

    /// What the dossier's row Wallpaper says: the chat's own wallpaper by the names of the row of Appearance, or "Same
    /// as all chats".
    var rowValue: String {
        return ChatWallpaperTarget.rowValue(chat: key)
    }

    static func rowValue(chat key: String?) -> String {
        guard ThemeAppearance.hasOwnBackground(chat: key) else {
            return String(localized: "settings_wallpaper_same_as_all")
        }
        return AirWallpaperTileKind.rowValue(ThemeAppearance.drawnBackground(forChat: key))
    }
}

/// KHANDAQ (task 16, stage 3, part 2): "Wallpaper" in a chat's menu (the row's menu in the chat list, after Pin and before
/// Mute notifications, design/DESIGN.md "Where Wallpaper is"): the chat's screen, pushed over the screen of the list.
enum ChatWallpaperMenu {
    /// The item for a chat; nil for a chat that can have no wallpaper of its own. `alsoThere`: whether the managers of
    /// the list are still there.
    static func action(for chat: OCTChat, from view: UIView, alsoThere: @escaping () -> Bool = { true }) -> UIAction? {
        guard ChatWallpaperTarget.key(of: chat) != nil else {
            return nil
        }
        return UIAction(title: String(localized: "chat_wallpaper_item"), image: UIImage(systemName: "photo"),
                        identifier: UIAction.Identifier("chat.wallpaper")) { [weak chat, weak view] _ in
            guard let chat = chat, let view = view, let target = ChatWallpaperTarget.of(chat, alsoThere: alsoThere),
                  target.isThere() else {
                return
            }
            open(target, from: view)
        }
    }

    /// Pushes the chat's screen onto the navigation of the screen `view` is in; nothing when there is none.
    static func open(_ target: ChatWallpaperTarget, from view: UIView) {
        var responder: UIResponder? = view
        while let current = responder, !(current is UIViewController) {
            responder = current.next
        }
        guard let navigation = (responder as? UIViewController)?.navigationController else {
            return
        }
        navigation.pushViewController(AirChatWallpaperController(chat: target), animated: true)
    }
}
