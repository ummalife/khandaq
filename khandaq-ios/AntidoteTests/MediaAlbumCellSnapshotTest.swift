// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (media albums, DESIGN-media-albums.md 4): an album as one entry of the log: the grid of 240 pt, its caption
/// under it, the time after the caption; from the right in Arabic ("right-to-left"), and in the dark ("dark").
final class MediaAlbumCellSnapshotTest: CellSnapshotTest {
    private static let colors: [UIColor] = [.systemTeal, .systemPink, .systemOrange, .systemIndigo, .systemGreen,
                                            .systemYellow, .systemPurple, .systemRed, .systemBlue, .systemBrown]

    func testThreeItemsOfAFriendWithACaption() {
        verifyAlbum { albumEntry(states: [.done, .done, .done], videos: [2], incoming: true, caption: "Trip to Alanya").0 }
    }

    func testFiveItemsOfOursWhileTheyGo() {
        verifyAlbum {
            albumEntry(states: [.done, .done, .done, .loading, nil], videos: [], incoming: false, caption: nil, progress: 0.4).0
        }
    }

    func testSevenItemsWaitingForAccept() {
        verifyAlbum {
            albumEntry(states: Array(repeating: .waitingConfirmation, count: 7), videos: [6], incoming: true, caption: nil,
                       drawn: false).0
        }
    }

    func testThreeItemsInTheDark() {
        let (cell, model) = albumEntry(states: [.done, .done, .done], videos: [2], incoming: true, caption: "Trip to Alanya")
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 640))
        window.overrideUserInterfaceStyle = .dark
        let ground = UIView()
        ground.backgroundColor = KQColor.surface
        ground.addSubview(cell)
        window.addSubview(ground)
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        let path = Bundle.main.path(forResource: "dark-theme", ofType: "yaml")!
        let darkTheme = try! Theme(yamlString: try! String(contentsOfFile: path, encoding: .utf8))
        cell.setupWithTheme(darkTheme, model: model)
        drawThumbnails(of: cell, model: model)
        layoutAsTheLogDoes(cell)
        ground.frame = cell.bounds
        FBSnapshotVerifyView(ground, identifier: "dark")
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): albums of two, three and four items in their bubbles, and one item, which is
    /// a photo with its caption, as the log draws an album of one: theirs and ours, each in the light and in the dark, each with a caption in
    /// one of the two and without one in the other.
    func testAlbumsInTheirBubbles() {
        for count in 1...4 {
            for incoming in [true, false] {
                for style in [UIUserInterfaceStyle.light, .dark] {
                    let caption = (style == .light) == incoming ? "Trip to Alanya" : nil
                    let cell: ChatGenericFileCell
                    if count == 1 {
                        cell = photoEntry(incoming: incoming, caption: caption)
                    }
                    else {
                        cell = albumEntry(states: Array(repeating: .done, count: count), videos: [], incoming: incoming,
                                          caption: caption).0
                    }
                    let identifier = [String(count), incoming ? "theirs" : "ours", caption == nil ? "bare" : "caption",
                                      style == .dark ? "dark" : "light"].joined(separator: "-")
                    verifyOnTheLog(cell, style: style, identifier: identifier)
                }
            }
        }
    }

    // MARK: - Helpers

    /// One photo of the first colour, with its caption or without.
    private func photoEntry(incoming: Bool, caption: String?) -> ChatGenericFileCell {
        let model: ChatGenericFileCellModel = incoming ? ChatIncomingFileCellModel() : ChatOutgoingFileCellModel()
        _ = fileEntry(model, state: .done, name: "IMG_1.jpg", bytes: 2_400_000, uti: "public.jpeg")
        model.previewSize = CGSize(width: 1600, height: 1200)
        model.caption = caption
        let cell: ChatGenericFileCell = incoming ? ChatIncomingFileCell() : ChatOutgoingFileCell()
        cell.setupWithTheme(theme, model: model)
        let image = UIGraphicsImageRenderer(size: CGSize(width: 16, height: 12)).image { context in
            Self.colors[0].setFill()
            context.fill(CGRect(x: 0, y: 0, width: 16, height: 12))
        }
        cell.setButtonImage(image)
        return cell
    }

    /// An album of `states.count` items, nil for an empty cell while it moves; `videos` the places of its videos.
    private func albumEntry(states: [ChatGenericFileCellModel.State?],
                            videos: Set<Int>,
                            incoming: Bool,
                            caption: String?,
                            progress: Float = 0,
                            drawn: Bool = true) -> (ChatAlbumCell, ChatAlbumCellModel) {
        let model = fileEntry(ChatAlbumCellModel(), state: .done, name: "IMG_1.jpg", bytes: 2_400_000, uti: "public.jpeg")
        model.incoming = incoming
        model.tiles = states.enumerated().map { index, state in
            guard let state = state else {
                return .empty
            }
            var tile = MediaAlbumTileModel()
            tile.messageId = "item-\(index)"
            tile.state = state
            tile.incoming = incoming
            tile.isVideo = videos.contains(index)
            tile.progress = progress
            tile.startLoadingHandle = {}
            tile.openHandle = {}
            return tile
        }
        model.state = ChatAlbumCellModel.entryState(model.tiles.filter { !$0.isEmpty }.map { $0.state })
        model.holds = MediaAlbum.title(count: states.count, videos: videos.count, language: "en")
        model.caption = caption
        let cell = ChatAlbumCell()
        cell.setupWithTheme(theme, model: model)
        if drawn {
            drawThumbnails(of: cell, model: model)
        }
        return (cell, model)
    }

    /// Each cell's picture, of its own colour, and the length of a video.
    private func drawThumbnails(of cell: ChatAlbumCell, model: ChatAlbumCellModel) {
        for (index, tile) in model.tiles.enumerated() where !tile.isEmpty && tile.state != .waitingConfirmation {
            let color = Self.colors[index % Self.colors.count]
            let image = UIGraphicsImageRenderer(size: CGSize(width: 16, height: 16)).image { context in
                color.setFill()
                context.fill(CGRect(x: 0, y: 0, width: 16, height: 16))
            }
            cell.gridView.tiles[index].setThumbnail(image, duration: tile.isVideo ? "0:12" : nil)
        }
    }

    /// From the left ("normal") and from the right ("right-to-left"), each in a cell of its own made and filled by `make`,
    /// turned before it is laid out (verifyOnTheLog).
    private func verifyAlbum(_ make: () -> ChatAlbumCell) {
        for rightToLeft in [false, true] {
            verifyOnTheLog(make(), style: .light, identifier: rightToLeft ? "right-to-left" : "normal", rightToLeft: rightToLeft)
        }
    }
}
