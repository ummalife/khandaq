// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import Security

/// KHANDAQ (30.11.2026, owner: "send a group of photos at once, as Telegram does"): several photos and videos sent as one
/// album (DESIGN-media-albums.md), apart from any screen. The album travels in nothing but the 32-byte ids the sender
/// already chooses: the Tox file id of a file to a person, the id of a group file, the msgV3 id of the caption to a
/// person. Each is a tag (section 2.1) that names the album and the item's place in it. Nothing new goes on the wire and
/// nothing new is stored: the album is read from the stored ids whenever rows are read.
///
/// The values every client agrees on are frozen in media_album_vectors.py at the repository root; MediaAlbumTests run
/// them all against this file.
enum MediaAlbum {
    /// An album holds 2 to 20 items (section 6; 20 since 03.12.2026, the owner's task 14). The tag is read, an album is
    /// laid out and one send takes up to this many: an album the grid could not lay out would lose cells.
    static let minCount = 2
    static let maxCount = 20
    /// Up to this many items the rows of the grid hold two and three cells; more, three and four (section 4.1).
    static let rowsOfThreeUpTo = 10
    /// How long nothing of an album may move before it is drawn for the items that are here (section 2.6).
    static let quietMs: Int64 = 90_000
    /// A group caption comes 0 to 5 s after item count minus 1 (section 2.3).
    static let captionWindowMs: Int64 = 5_000
    /// The caption fits one message (section 6): TOX_MSGV3_MAX_MESSAGE_LENGTH, 1372 less the 38 of the trailer, in
    /// bytes of UTF-8, so that it never goes in parts with ids of their own.
    static let captionMaxBytes = 1334
    /// The grid is laid out on a canvas this many units wide (section 4.1).
    static let canvasWidth = 600
    /// The tag is the whole id.
    static let tagBytes = 32
    /// "KQA", version 1.
    static let tagPrefixHex = "4B514101"
    private static let magic: [UInt8] = [0x4B, 0x51, 0x41]
    private static let version: UInt8 = 0x01
    private static let captionIndexByte: UInt8 = 0xFF
    private static let captionFlag: UInt8 = 0x01

    // MARK: - The tag (section 2.1)

    /// Where 32 bytes stand: the id of a file, or the msgV3 id of a text between two people.
    enum Place {
        case file
        case text
    }

    /// What a tag says.
    struct Tag: Equatable {
        /// The album id, 16 lowercase hex: never all zero.
        var album: String
        /// The item's place, 0 to count minus 1; nil for the caption.
        var index: Int?
        var count: Int
        /// How many of the items are videos.
        var videos: Int
        /// The album has a caption (flags, bit 0).
        var hasCaption: Bool

        var isCaption: Bool {
            return index == nil
        }

        /// The same album, as its first item fixed it: count, videos and the flag.
        func sameShape(_ other: Tag) -> Bool {
            return count == other.count && videos == other.videos && hasCaption == other.hasCaption
        }
    }

    /// What `hex` says where it stands: an item of an album (a file), its caption (a text), or nil for an ordinary id.
    /// "KQA", version 1, an album id that is not all zero, count 2 to 20, videos at most count, and an index below count
    /// for a file or 0xFF for a text. Anything else, a tag of another version too, is an ordinary id.
    static func readTag(_ hex: String?, at place: Place) -> Tag? {
        guard let hex = hex, hex.utf8.count == tagBytes * 2, let bytes = bytes(fromHex: hex) else {
            return nil
        }
        return readTag(bytes: bytes, at: place)
    }

    static func readTag(bytes: [UInt8], at place: Place) -> Tag? {
        guard bytes.count == tagBytes, Array(bytes[0..<3]) == magic, bytes[3] == version else {
            return nil
        }
        let albumId = Array(bytes[4..<12])
        let index = bytes[12]
        let count = Int(bytes[13])
        let videos = Int(bytes[14])
        let flags = bytes[15]
        guard albumId.contains(where: { $0 != 0 }), (minCount...maxCount).contains(count), videos <= count else {
            return nil
        }
        if index == captionIndexByte {
            guard place == .text else {
                return nil
            }
        }
        else if Int(index) >= count || place != .file {
            return nil
        }
        // Bits 1 to 7 of the flags are ignored when read.
        return Tag(album: hex(albumId, uppercase: false),
                   index: index == captionIndexByte ? nil : Int(index),
                   count: count,
                   videos: videos,
                   hasCaption: flags & captionFlag != 0)
    }

    /// The 32 bytes of `tag`, as 64 uppercase hex: an item at its index, or the caption (index nil). `random16` is the
    /// last 16 bytes; nil makes them random, anew for each call. Nil for a tag that cannot be written.
    static func makeTag(_ tag: Tag, random16: [UInt8]? = nil) -> String? {
        guard let albumId = bytes(fromHex: tag.album), albumId.count == 8,
              (minCount...maxCount).contains(tag.count), (0...tag.count).contains(tag.videos) else {
            return nil
        }
        if let index = tag.index, !(0..<tag.count).contains(index) {
            return nil
        }
        guard let random = random16 ?? randomBytes(16), random.count == 16 else {
            return nil
        }
        var bytes = magic + [version] + albumId
        bytes.append(tag.index.map { UInt8($0) } ?? captionIndexByte)
        bytes.append(UInt8(tag.count))
        bytes.append(UInt8(tag.videos))
        bytes.append(tag.hasCaption ? captionFlag : 0)
        bytes += random
        return hex(bytes, uppercase: true)
    }

    /// 8 random bytes, never all zero, as 16 lowercase hex: the id of a new album.
    static func newAlbumId() -> String? {
        for _ in 0..<4 {
            if let bytes = randomBytes(8), bytes.contains(where: { $0 != 0 }) {
                return hex(bytes, uppercase: false)
            }
        }
        return nil
    }

    // MARK: - The grid (section 4.1)

    struct Cell: Equatable {
        var x: Int
        var y: Int
        var w: Int
        var h: Int
    }

    /// How many cells each row of `n` items holds, top to bottom (sections 4.1 and 4.3): 2 one row of two, 3 one and then
    /// two, 4 to 10 `ceil(n / 3)` rows of which the first `3r - n` hold two and the others three, 11 to 20 `ceil(n / 4)`
    /// rows of which the first `4r - n` hold three and the others four. None for n outside 2 to 20.
    static func rowsOf(_ n: Int) -> [Int] {
        guard (minCount...maxCount).contains(n) else {
            return []
        }
        if n == 2 {
            return [2]
        }
        if n == 3 {
            return [1, 2]
        }
        let across = n <= rowsOfThreeUpTo ? 3 : 4
        let rows = (n + across - 1) / across
        let fewer = across * rows - n
        return Array(repeating: across - 1, count: fewer) + Array(repeating: across, count: rows - fewer)
    }

    /// The cells of `n` items in index order on the canvas of 600 units, and its height there; none for n outside
    /// 2 to 20. 3 as one big and two small; any other count as square cells in the rows of `rowsOf`.
    static func gridCells(_ n: Int) -> (cells: [Cell], height: Int) {
        guard (minCount...maxCount).contains(n) else {
            return ([], 0)
        }
        if n == 3 {
            return ([Cell(x: 0, y: 0, w: 400, h: 400), Cell(x: 400, y: 0, w: 200, h: 200),
                     Cell(x: 400, y: 200, w: 200, h: 200)], 400)
        }
        var cells: [Cell] = []
        var y = 0
        for across in rowsOf(n) {
            let side = canvasWidth / across
            for column in 0..<across {
                cells.append(Cell(x: column * side, y: y, w: side, h: side))
            }
            y += side
        }
        return (cells, y)
    }

    /// Where an edge at `units` stands at `width`: floor(units * width / 600 + 1/2), half a point up.
    static func edge(_ units: Int, width: Int) -> Int {
        return (2 * units * width + canvasWidth) / (2 * canvasWidth)
    }

    /// KHANDAQ (redesign v2, DESIGN-media-albums.md 4.1, "The gap on the phones"): how two cells that meet share the gap
    /// between them: a cell's leading or top side gives up `lead`, its trailing or bottom side `trail` (the leading side
    /// is the right one in a language written from the right).
    struct Gap: Equatable {
        let lead: Int
        let trail: Int
    }

    /// The desktop's gap of 2, 1 on every side: the frozen vectors of section 7 are drawn with it.
    static let desktopGap = Gap(lead: 1, trail: 1)

    /// The phones' gap, the kit's media gap (KQSpacing.mediaGap, 3 points): a third of it, rounded, on the leading and
    /// top sides and the rest on the trailing and bottom ones, 1 and 2, as Android shares its dp (7cca5be21).
    static let phoneGap: Gap = {
        let whole = Int(KQSpacing.mediaGap.rounded())
        let lead = Int((Double(whole) / 3).rounded())
        return Gap(lead: lead, trail: whole - lead)
    }()

    /// The cells of `n` items drawn at `width`: each edge at `edge`, then every side that touches another cell gives up
    /// its share of `gap` (the phones' 3 by default, the desktop's 2 for its vectors). `mirrored`: for a language written
    /// from the right, x becomes 600 - x - w and the leading side is the right one.
    static func drawnCells(_ n: Int, width: Int, mirrored: Bool, gap: Gap = phoneGap) -> (cells: [Cell], height: Int) {
        return draw(gridCells(n), width: width, mirrored: mirrored, gap: gap)
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 4.3): the cells of `n` items drawn at `width` by the shapes of their
    /// pictures once every one of them has its shape, as section 4.1 draws them while one has none.
    static func drawnCells(_ n: Int, shapes: [Int?], width: Int, mirrored: Bool,
                           gap: Gap = phoneGap) -> (cells: [Cell], height: Int) {
        let known = shapes.compactMap { $0 }
        guard known.count == n, shapes.count == n else {
            return drawnCells(n, width: width, mirrored: mirrored, gap: gap)
        }
        return drawnShapedCells(known, width: width, mirrored: mirrored, gap: gap)
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 4.3): the cells of items with `shapes` drawn at `width`, as drawnCells
    /// draws the cells of section 4.1.
    static func drawnShapedCells(_ shapes: [Int], width: Int, mirrored: Bool,
                                 gap: Gap = phoneGap) -> (cells: [Cell], height: Int) {
        return draw(shapedCells(shapes), width: width, mirrored: mirrored, gap: gap)
    }

    /// The cells of `grid` drawn at `width` (drawnCells).
    private static func draw(_ grid: (cells: [Cell], height: Int), width: Int, mirrored: Bool,
                             gap: Gap) -> (cells: [Cell], height: Int) {
        // Mirrored, the leading side of a cell is its right one.
        let onLeft = mirrored ? gap.trail : gap.lead
        let onRight = mirrored ? gap.lead : gap.trail
        var out: [Cell] = []
        for cell in grid.cells {
            let x = mirrored ? canvasWidth - cell.x - cell.w : cell.x
            var left = edge(x, width: width)
            var top = edge(cell.y, width: width)
            var right = edge(x + cell.w, width: width)
            var bottom = edge(cell.y + cell.h, width: width)
            // A side that touches another cell gives up its share of the gap.
            if x > 0 {
                left += onLeft
            }
            if cell.y > 0 {
                top += gap.lead
            }
            if x + cell.w < canvasWidth {
                right -= onRight
            }
            if cell.y + cell.h < grid.height {
                bottom -= gap.trail
            }
            out.append(Cell(x: left, y: top, w: right - left, h: bottom - top))
        }
        return (out, edge(grid.height, width: width))
    }

    // MARK: - Shapes (section 4.3, task 14 part 2)

    /// The shapes a cell holds, `q = 1000 * w / h`: 1:2 to 2:1; a row of one cell from 1:1, so that it is never taller
    /// than it is wide.
    static let shapeMin = 500
    static let shapeMax = 2000
    static let shapeOneMin = 1000

    /// `a / b + 1/2`, rounded down, in integers: `floor((2a + b) / 2b)`.
    static func halfUp(_ a: Int, _ b: Int) -> Int {
        return (2 * a + b) / (2 * b)
    }

    /// The shape of a picture of `width` by `height` as it is shown (a photo after its EXIF turn, a video's frame after
    /// its rotation): `1000 * w / h` half up, held to 500 to 2000. Nil for a picture of no size.
    static func shape(width: Int, height: Int) -> Int? {
        guard width > 0, height > 0 else {
            return nil
        }
        return min(shapeMax, max(shapeMin, halfUp(1000 * width, height)))
    }

    /// The cells of items with `shapes`, in index order, on the canvas of 600 units, and its height there; none for a
    /// count outside 2 to 20. The rows of `rowsOf`, each `floor(600000 / S + 1/2)` high for the sum S of its shapes, the
    /// edge after its m-th cell at `floor(600 * (q1 + .. + qm) / S + 1/2)`; a row of one cell holds its shape from 1:1.
    static func shapedCells(_ shapes: [Int]) -> (cells: [Cell], height: Int) {
        let held = shapes.map { min(shapeMax, max(shapeMin, $0)) }
        var cells: [Cell] = []
        var y = 0
        var at = 0
        for across in rowsOf(held.count) {
            var row = Array(held[at..<at + across])
            at += across
            if across == 1 {
                row = [max(shapeOneMin, row[0])]
            }
            let total = row.reduce(0, +)
            let height = halfUp(canvasWidth * 1000, total)
            var left = 0
            var soFar = 0
            for q in row {
                soFar += q
                let right = halfUp(canvasWidth * soFar, total)
                cells.append(Cell(x: left, y: y, w: right - left, h: height))
                left = right
            }
            y += height
        }
        return (cells, y)
    }

    // MARK: - Sending (section 2.5)

    /// The names the items go under: a later one that an earlier one has, without case, gets the first free "_2", "_3"
    /// before its extension (after the last dot that is not the first character).
    static func distinctNames(_ names: [String]) -> [String] {
        var taken = Set<String>()
        var out: [String] = []
        for name in names {
            let dot = name.range(of: ".", options: .backwards)
            let split = dot.map { $0.lowerBound > name.startIndex } ?? false
            let stem = split ? String(name[..<dot!.lowerBound]) : name
            let ext = split ? String(name[dot!.lowerBound...]) : ""
            var shown = name
            var suffix = 2
            while taken.contains(shown.lowercased()) {
                shown = "\(stem)_\(suffix)\(ext)"
                suffix += 1
            }
            taken.insert(shown.lowercased())
            out.append(shown)
        }
        return out
    }

    /// Whether `caption` fits one message: at most 1334 bytes of UTF-8.
    static func captionFits(_ caption: String) -> Bool {
        return caption.utf8.count <= captionMaxBytes
    }

    /// What a Send of an album takes with it.
    struct Plan: Equatable {
        var shape: Tag
        /// The id each item goes with, in index order.
        var itemIds: [String]
        /// The msgV3 id of the caption to a person; nil without a caption.
        var captionId: String?
    }

    /// The album for `count` items of which `videos` are videos, with a caption or not; nil when they do not go as an
    /// album (2 to 20 items), or no random bytes could be had.
    static func plan(count: Int, videos: Int, hasCaption: Bool) -> Plan? {
        guard (minCount...maxCount).contains(count), (0...count).contains(videos), let album = newAlbumId() else {
            return nil
        }
        var shape = Tag(album: album, index: nil, count: count, videos: videos, hasCaption: hasCaption)
        var ids: [String] = []
        for index in 0..<count {
            var item = shape
            item.index = index
            guard let id = makeTag(item) else {
                return nil
            }
            ids.append(id)
        }
        var captionId: String?
        if hasCaption {
            guard let id = makeTag(shape) else {
                return nil
            }
            captionId = id
        }
        shape.index = 0
        return Plan(shape: shape, itemIds: ids, captionId: captionId)
    }

    // MARK: - Receiving (section 2.6)

    /// A row of a chat, as `assemble` reads it.
    struct Row: Equatable {
        /// Its place in the log, oldest first, which the results name it by.
        var n: Int
        var isFile: Bool
        /// Who wrote it: the contact or ourselves, the member in a group (whom a relayed row names).
        var author: String
        /// The id of a file; the msgV3 id of a text between two people; empty for none.
        var id: String
        /// Its time, in milliseconds since 1970.
        var timeMs: Int64
        /// A text that can be a group caption: not private, no place, no action, and with words.
        var plain: Bool = false
        /// A file: the last time anything of it moved in this run, in ms since 1970; nil for none.
        var movedMs: Int64?
    }

    /// An album the log draws as one entry.
    struct Grid: Equatable {
        /// The row of its earliest item, by time then place: the entry that draws it.
        var anchor: Int
        var shape: Tag
        var author: String
        /// The row of each cell, in index order; nil for an empty cell while the album still moves.
        var cells: [Int?]
        /// The row of its caption; nil for none.
        var caption: Int?
        /// The rows of its items by index, nil for one not here: what Reply, Delete and the reactions of the album take.
        var items: [Int?]
        /// The rows that carry the id of an item again: hidden, and deleted with the album.
        var copies: [Int]
    }

    struct Assembly: Equatable {
        /// In the order of their anchors.
        var grids: [Grid]
        /// The rows the grids draw instead of themselves: their other items, copies, captions; sorted.
        var hidden: [Int]
        /// When the next album that moves now turns quiet, in ms since 1970; nil for none.
        var quietAtMs: Int64?

        static let empty = Assembly(grids: [], hidden: [], quietAtMs: nil)
    }

    /// The albums among `rows` of one chat in the order of its log: items by index, the first fixing count, videos and
    /// the flag; a copy of an item hidden; one that says otherwise, or takes a held index, shown on its own; the caption
    /// to a person by its tag, whenever it comes; the group caption as the first plain text of the author 0 to 5 s after
    /// item count minus 1, when the flag says there is one; empty cells while anything of the album moved in the last
    /// 90 s; no grid for one item alone. The rules and values of media_album_vectors.py.
    static func assemble(personChat: Bool, nowMs: Int64, rows: [Row]) -> Assembly {
        final class Album {
            let author: String
            let shape: Tag
            var items: [Int: Row] = [:]
            var copies: [Row] = []
            var caption: Row?

            init(author: String, shape: Tag) {
                self.author = author
                self.shape = shape
            }

            var anchor: Row? {
                return items.values.min { ($0.timeMs, $0.n) < ($1.timeMs, $1.n) }
            }
        }

        struct Key: Hashable {
            let author: String
            let album: String
        }

        var albums: [Key: Album] = [:]
        var order: [Album] = []
        for row in rows where row.isFile && !row.id.isEmpty {
            guard let tag = readTag(row.id, at: .file), let index = tag.index else {
                continue
            }
            let key = Key(author: row.author, album: tag.album)
            let album: Album
            if let known = albums[key] {
                guard known.shape.sameShape(tag) else {
                    continue // shown on its own
                }
                album = known
            }
            else {
                album = Album(author: row.author, shape: tag)
                albums[key] = album
                order.append(album)
            }
            if let held = album.items[index] {
                if held.id.caseInsensitiveCompare(row.id) == .orderedSame {
                    album.copies.append(row) // the same item again
                }
                // else: another id on a held index, shown on its own
            }
            else {
                album.items[index] = row
            }
        }

        var taken = Set<Int>()
        if personChat {
            for row in rows where !row.isFile && !row.id.isEmpty {
                guard let tag = readTag(row.id, at: .text),
                      let album = albums[Key(author: row.author, album: tag.album)],
                      album.caption == nil else {
                    continue
                }
                album.caption = row
                taken.insert(row.n)
            }
        }
        else {
            let texts = rows.filter { !$0.isFile && $0.plain }
            let byTime = order.compactMap { album in album.anchor.map { (album, $0) } }
                .sorted { ($0.1.timeMs, $0.1.n) < ($1.1.timeMs, $1.1.n) }
            for (album, _) in byTime {
                guard album.shape.hasCaption, let last = album.items[album.shape.count - 1] else {
                    continue
                }
                let caption = texts.filter { row in
                    row.author == album.author && !taken.contains(row.n)
                        && row.timeMs - last.timeMs >= 0 && row.timeMs - last.timeMs <= captionWindowMs
                }.min { ($0.timeMs, $0.n) < ($1.timeMs, $1.n) }
                if let caption = caption {
                    album.caption = caption
                    taken.insert(caption.n)
                }
            }
        }

        var grids: [Grid] = []
        var hidden = Set<Int>()
        var quietAt: Int64?
        for album in order {
            let movedLast = (Array(album.items.values) + album.copies).compactMap { $0.movedMs }.max()
            let moving = movedLast.map { nowMs - $0 < quietMs } ?? false
            if moving, let moved = movedLast, album.items.count < album.shape.count {
                let at = moved + quietMs
                quietAt = min(quietAt ?? at, at)
            }
            let cells: [Int?]
            if album.items.count == album.shape.count || moving {
                cells = (0..<album.shape.count).map { album.items[$0]?.n }
            }
            else {
                cells = album.items.keys.sorted().map { album.items[$0]?.n }
            }
            hidden.formUnion(album.copies.map { $0.n })
            guard cells.count >= minCount, let anchor = album.anchor else {
                continue // one item left: a photo with its caption, as today
            }
            grids.append(Grid(anchor: anchor.n,
                              shape: album.shape,
                              author: album.author,
                              cells: cells,
                              caption: album.caption?.n,
                              items: (0..<album.shape.count).map { album.items[$0]?.n },
                              copies: album.copies.map { $0.n }))
            hidden.formUnion(album.items.values.filter { $0.n != anchor.n }.map { $0.n })
            if let caption = album.caption {
                hidden.insert(caption.n)
            }
        }
        grids.sort { $0.anchor < $1.anchor }
        return Assembly(grids: grids, hidden: hidden.sorted(), quietAtMs: quietAt)
    }

    // MARK: - Reactions (section 5.4)

    /// The reactions of an album: those of all its items and its caption together, in the order they first show, one
    /// count per emoji, a person counted once for each emoji.
    static func mergedChips(_ reactionsJSONs: [String?], hiding: [String] = []) -> [AirReactionChip] {
        var order: [String] = []
        // KHANDAQ (inbox #172): each emoji's people in the order they first chose it on any item, each once.
        var people: [String: [String]] = [:]
        var counted: [String: Set<String>] = [:]
        for json in reactionsJSONs {
            guard let json = json, !json.isEmpty, let data = json.data(using: .utf8),
                  let entries = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
                continue
            }
            for entry in entries {
                // KHANDAQ (task 27): a reaction whose emoji the rules hide is not drawn, nor counted.
                // KHANDAQ (GRP-09): nor one of a member hidden here.
                guard let emoji = entry["e"] as? String, !emoji.isEmpty, EmojiShown.offered(emoji),
                      let all = entry["p"] as? [String] else {
                    continue
                }
                let actors = ChatReactionsFormat.shown(all, hiding: hiding)
                guard !actors.isEmpty else {
                    continue
                }
                if people[emoji] == nil {
                    order.append(emoji)
                }
                for actor in actors {
                    if counted[emoji, default: []].insert(actor).inserted {
                        people[emoji, default: []].append(actor)
                    }
                }
            }
        }
        return order.map { emoji in
            let actors = people[emoji] ?? []
            return AirReactionChip(emoji: emoji, count: actors.count, own: actors.contains(ChatReactionsFormat.ownActor),
                                   actors: actors)
        }
    }

    // MARK: - Words

    /// What an album holds, in the app's language: "5 photos", "3 photos, 2 videos", "4 videos" (the push extension
    /// says it in the same words, PushPreviewText).
    static func holds(count: Int, videos: Int, language: String = AppLanguage.current) -> String {
        return PushPreviewText.albumHolds(count: count, videos: videos, language: language)
    }

    /// "Album: 5 photos".
    static func title(count: Int, videos: Int, language: String = AppLanguage.current) -> String {
        return PushPreviewText.albumTitle(count: count, videos: videos, language: language)
    }

    /// The line of the album's notification: "📷 Album: 5 photos", 🎬 when every item is a video.
    static func body(count: Int, videos: Int, language: String = AppLanguage.current) -> String {
        return PushPreviewText.albumBody(count: count, videos: videos, language: language)
    }

    // MARK: - Bytes

    static func bytes(fromHex hex: String) -> [UInt8]? {
        let utf8 = Array(hex.utf8)
        guard utf8.count % 2 == 0 else {
            return nil
        }
        var out: [UInt8] = []
        out.reserveCapacity(utf8.count / 2)
        var index = 0
        while index < utf8.count {
            guard let high = nibble(utf8[index]), let low = nibble(utf8[index + 1]) else {
                return nil
            }
            out.append(high << 4 | low)
            index += 2
        }
        return out
    }

    static func hex(_ bytes: [UInt8], uppercase: Bool) -> String {
        let digits: [Character] = Array(uppercase ? "0123456789ABCDEF" : "0123456789abcdef")
        var out = ""
        out.reserveCapacity(bytes.count * 2)
        for byte in bytes {
            out.append(digits[Int(byte >> 4)])
            out.append(digits[Int(byte & 0x0F)])
        }
        return out
    }

    private static func nibble(_ char: UInt8) -> UInt8? {
        switch char {
            case 0x30...0x39:
                return char - 0x30
            case 0x41...0x46:
                return char - 0x41 + 10
            case 0x61...0x66:
                return char - 0x61 + 10
            default:
                return nil
        }
    }

    /// KHANDAQ (15.12.2026, inbox #171): also the random bytes of a forward tag (ForwardLine).
    static func randomBytes(_ count: Int) -> [UInt8]? {
        var bytes = [UInt8](repeating: 0, count: count)
        guard SecRandomCopyBytes(kSecRandomDefault, count, &bytes) == errSecSuccess else {
            return nil
        }
        return bytes
    }
}

/// KHANDAQ (30.11.2026): one alert per album (section 5.5), apart from any screen: the first row of an album that comes
/// alerts, with the words of the album; its other rows, its caption among them, alert nobody. An album is remembered for
/// `forgetMs` after the last of its rows came. Main queue.
final class MediaAlbumAlertGate {
    static let forgetMs: Int64 = 30 * 60 * 1000

    struct Verdict: Equatable {
        /// Whether the row alerts (and rings).
        var alerts = true
        /// A row of an album: the alert says what the album holds.
        var album: MediaAlbum.Tag?
        /// The caption, when it is known: the line under the album's.
        var caption: String?
    }

    private struct Seen {
        var shape: MediaAlbum.Tag
        var lastMs: Int64
        /// When item count minus 1 came; nil before.
        var lastItemMs: Int64?
        var captionTaken: Bool
        var caption: String?
    }

    private var albums: [String: Seen] = [:]

    /// A file of `author` in `chat` came with its id.
    func file(chat: String, author: String, id: String?, nowMs: Int64) -> Verdict {
        forget(nowMs)
        guard let tag = MediaAlbum.readTag(id, at: .file), let index = tag.index else {
            return Verdict()
        }
        let key = Self.key(chat: chat, author: author, album: tag.album)
        let isLast = index == tag.count - 1
        if var seen = albums[key] {
            guard seen.shape.sameShape(tag) else {
                // Another shape is shown on its own (section 2.6), and alerts as a file of its own.
                return Verdict()
            }
            seen.lastMs = nowMs
            if isLast {
                seen.lastItemMs = nowMs
            }
            albums[key] = seen
            return Verdict(alerts: false, album: seen.shape, caption: seen.caption)
        }
        albums[key] = Seen(shape: tag, lastMs: nowMs, lastItemMs: isLast ? nowMs : nil, captionTaken: false, caption: nil)
        return Verdict(alerts: true, album: tag, caption: nil)
    }

    /// A text of a person came with its msgV3 id: the caption of an album by its tag, which may come first.
    func personText(chat: String, author: String, wireId: String?, words: String, nowMs: Int64) -> Verdict {
        forget(nowMs)
        guard let tag = MediaAlbum.readTag(wireId, at: .text) else {
            return Verdict()
        }
        let key = Self.key(chat: chat, author: author, album: tag.album)
        if var seen = albums[key] {
            seen.lastMs = nowMs
            seen.captionTaken = true
            seen.caption = words
            albums[key] = seen
            return Verdict(alerts: false, album: seen.shape, caption: words)
        }
        // The caption came first: it alerts for the album, and its items come silently.
        albums[key] = Seen(shape: tag, lastMs: nowMs, lastItemMs: nil, captionTaken: true, caption: words)
        return Verdict(alerts: true, album: tag, caption: words)
    }

    /// A text of `author` in a group, `plain` as MediaAlbum.Row says: the caption of the album whose item count minus 1
    /// came 0 to 5 s before, when its flag says it has one; it alerts nobody.
    func groupText(chat: String, author: String, plain: Bool, words: String, nowMs: Int64) -> Verdict {
        forget(nowMs)
        guard plain else {
            return Verdict()
        }
        let prefix = chat + "\u{1}" + author + "\u{1}"
        let match = albums.filter { key, seen in
            key.hasPrefix(prefix) && seen.shape.hasCaption && !seen.captionTaken
                && seen.lastItemMs.map { nowMs - $0 >= 0 && nowMs - $0 <= MediaAlbum.captionWindowMs } == true
        }.min { ($0.value.lastItemMs ?? 0) < ($1.value.lastItemMs ?? 0) }
        guard let (key, found) = match else {
            return Verdict()
        }
        var seen = found
        seen.captionTaken = true
        seen.caption = words
        seen.lastMs = nowMs
        albums[key] = seen
        return Verdict(alerts: false, album: seen.shape, caption: words)
    }

    private func forget(_ nowMs: Int64) {
        albums = albums.filter { nowMs - $0.value.lastMs <= Self.forgetMs }
    }

    private static func key(chat: String, author: String, album: String) -> String {
        return chat + "\u{1}" + author + "\u{1}" + album
    }
}

/// KHANDAQ (30.11.2026): when each row of an album last moved in this run (section 2.6): its offer came, a chunk of it
/// went or came, it ended. Kept in memory only: after a restart nothing moves. Main queue.
final class MediaAlbumMotion {
    static let shared = MediaAlbumMotion()

    private var moved: [String: Int64] = [:]
    /// The clock, in ms since 1970; the tests stand in for it.
    var now: () -> Int64 = {
        return Int64((Date().timeIntervalSince1970 * 1000).rounded())
    }

    func touch(_ messageId: String?) {
        guard let messageId = messageId, !messageId.isEmpty else {
            return
        }
        if Thread.isMainThread {
            moved[messageId] = now()
        }
        else {
            let at = now()
            DispatchQueue.main.async {
                self.moved[messageId] = at
            }
        }
    }

    func movedMs(_ messageId: String?) -> Int64? {
        guard let messageId = messageId else {
            return nil
        }
        guard let at = moved[messageId] else {
            return nil
        }
        // What has been quiet for long is forgotten, so the map does not grow for the whole run.
        if now() - at > 10 * MediaAlbum.quietMs {
            moved.removeValue(forKey: messageId)
            return nil
        }
        return at
    }

    func reset() {
        moved.removeAll()
    }
}
