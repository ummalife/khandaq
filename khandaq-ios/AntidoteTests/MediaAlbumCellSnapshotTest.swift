// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (media albums, DESIGN-media-albums.md 4): an album as one entry of the log: the grid at most 300 pt wide, on
/// a phone 320 wide the room of its bubble (MED-28), its caption under it, the time after the caption; from the right
/// in Arabic ("right-to-left"), and in the dark ("dark").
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

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the line of an album of a friend while it comes, and of one of ours
    /// whose items failed.
    func testTheProgressOfAnAlbumThatComesAndOfOneThatFailed() {
        verifyAlbum {
            albumEntry(states: [.done, .done, .loading, nil, nil], videos: [], incoming: true, caption: nil, progress: 0.4).0
        }
        for rightToLeft in [false, true] {
            let cell = albumEntry(states: [.done, .cancelled, .done, .cancelled], videos: [], incoming: false, caption: "Trip to Alanya").0
            verifyOnTheLog(cell, style: .light, identifier: rightToLeft ? "failed-right-to-left" : "failed", rightToLeft: rightToLeft)
        }
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): an album of 20 on a narrow phone while it goes, its line at the
    /// bottom start corner over the rings it hides, and one whose last three items failed, two of them videos: nothing of
    /// a cell is drawn under the line.
    func testAnAlbumOfTwentyOnANarrowPhone() {
        for rightToLeft in [false, true] {
            let going = albumEntry(states: Array(repeating: .loading, count: 20), videos: [], incoming: false, caption: nil,
                                   progress: 0.4).0
            verifyOnTheLog(going, style: .light, identifier: rightToLeft ? "sending-right-to-left" : "sending", width: 320,
                           rightToLeft: rightToLeft)
        }
        let failed: [ChatGenericFileCellModel.State?] = (0..<20).map { $0 >= 17 ? .cancelled : .done }
        verifyOnTheLog(albumEntry(states: failed, videos: [17, 19], incoming: false, caption: nil).0, style: .light,
                       identifier: "not-sent", width: 320)
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): for every count of 2 to 20, on a narrow phone and a usual one, from
    /// the left and from the right, while an album of ours goes, one comes and one was not sent, each with photos and
    /// videos in several states: the line stands at the grid's bottom start corner, no wider than three fifths of the
    /// grid, and covers neither the time nor anything
    /// of a cell. The ring and the length of a video it stands over are hidden while it does; the mark in the middle (Send
    /// again, Download, a video's) goes above it, so that every item that failed says so on its own cell. No two marks of
    /// a cell overlap: the length gives way where it cannot clear them. The mark is the same size in every cell of a row.
    /// Once the line goes, everything shows again, the mark in the middle of its cell, and a row where no length shows
    /// has the largest mark; the time over the grid is a plate too (testThePlatesCoverNothingOfACell), and the cells it
    /// stands over keep clear of it.
    func testTheLineCoversNothingOfACellNorTheTime() throws {
        typealias Item = (state: ChatGenericFileCellModel.State, video: Bool)
        // Any two items next to each other keep the album going, coming or not sent.
        let kinds: [(String, Bool, [Item])] = [
            ("sending", false, [(.loading, true), (.done, true), (.loading, false), (.cancelled, false)]),
            ("coming", true, [(.loading, true), (.done, true), (.loading, false), (.waitingConfirmation, false),
                              (.waitingConnection, false), (.cancelled, false)]),
            ("not sent", false, [(.cancelled, true), (.done, true), (.cancelled, false), (.done, false)]),
        ]
        let names = ["the ring", "the mark", "the length"]
        var ringsHidden = 0
        var marksMoved = 0
        for count in MediaAlbum.minCount...MediaAlbum.maxCount {
            for width: CGFloat in [320, 390] {
                for rightToLeft in [false, true] {
                    for (kind, incoming, pattern) in kinds {
                        let what = "\(kind), \(count) items, \(Int(width)) wide" + (rightToLeft ? ", from the right" : "")
                        // Turned by the count, so that from one count to the next other items come under the line.
                        let items = (0..<count).map { pattern[($0 + count) % pattern.count] }
                        let (cell, model) = albumEntry(states: items.map { $0.state },
                                                       videos: Set(items.indices.filter { items[$0].video }),
                                                       incoming: incoming, caption: nil, progress: 0.4)
                        if rightToLeft {
                            cell.forceRightToLeft()
                        }
                        layoutAsTheLogDoes(cell, width: width)
                        let grid = cell.gridView
                        let line = try XCTUnwrap(progressLine(in: grid), what)
                        XCTAssertFalse(line.isHidden, "no line: \(what)")
                        let lineFrame = line.convert(line.bounds, to: cell)
                        let gridFrame = grid.convert(grid.bounds, to: cell)
                        XCTAssertEqual(lineFrame.maxY, gridFrame.maxY - KQSpace.x6, accuracy: 0.5, "not at the bottom: \(what)")
                        XCTAssertLessThanOrEqual(lineFrame.width, gridFrame.width * 3 / 5 + 0.5, "wider than 3/5: \(what)")
                        if rightToLeft {
                            XCTAssertEqual(lineFrame.maxX, gridFrame.maxX - KQSpace.x6, accuracy: 0.5, "not at the start: \(what)")
                        }
                        else {
                            XCTAssertEqual(lineFrame.minX, gridFrame.minX + KQSpace.x6, accuracy: 0.5, "not at the start: \(what)")
                        }
                        let times = views(AirEntryMeta.self, in: cell).filter { !$0.isHidden }
                        XCTAssertEqual(times.count, 1, "the time: \(what)")
                        for time in times {
                            XCTAssertFalse(lineFrame.intersects(time.convert(time.bounds, to: cell)), "the line covers the time: \(what)")
                        }
                        // The time over the grid, the other plate.
                        let timeFrame = times.first.map { $0.convert($0.bounds, to: cell) } ?? .null
                        var sides: [[CGFloat]: Set<CGFloat>] = [:]
                        for (index, (tile, item)) in zip(grid.tiles, model.tiles).enumerated() where !tile.isHidden {
                            let has = Self.marks(of: item)
                            let frames = tile.marks.map { $0.convert($0.bounds, to: cell) }
                            let shown = tile.marks.indices.filter { !tile.marks[$0].isHidden }
                            let cellName = "cell \(index): \(what)"
                            for place in shown {
                                XCTAssertTrue(has[place], "\(names[place]) of a \(cellName) that has none")
                                XCTAssertFalse(lineFrame.intersects(frames[place]), "the line covers \(names[place]) of \(cellName)")
                                for other in shown where other > place {
                                    XCTAssertFalse(frames[place].intersects(frames[other]),
                                                   "\(names[place]) and \(names[other]) overlap in \(cellName)")
                                }
                            }
                            XCTAssertEqual(shown.contains(0), has[0] && !lineFrame.intersects(frames[0]) && !timeFrame.intersects(frames[0]),
                                           "\(names[0]) away from the line, hidden: \(cellName)")
                            XCTAssertEqual(shown.contains(1), has[1], "an item without its mark on its own \(cellName)")
                            if has[2] && !shown.contains(2) {
                                XCTAssertTrue(lineFrame.intersects(frames[2]) || timeFrame.intersects(frames[2])
                                                  || shown.contains { frames[$0].intersects(frames[2]) },
                                              "\(names[2]) hidden for nothing: \(cellName)")
                            }
                            if has[0] && !shown.contains(0) {
                                ringsHidden += 1
                            }
                            if has[1] && tile.marks[1].frame.midY < tile.bounds.midY - 0.5 {
                                marksMoved += 1
                            }
                            if has[1] {
                                sides[[tile.frame.minY, tile.frame.height], default: []].insert(tile.marks[1].frame.width)
                            }
                        }
                        for (row, widths) in sides {
                            XCTAssertEqual(widths.count, 1, "marks of \(widths.sorted()) in the row at \(row): \(what)")
                        }

                        grid.configure(model.tiles, count: 0, incoming: incoming)
                        drawThumbnails(of: cell, model: model)
                        grid.layoutIfNeeded()
                        XCTAssertTrue(line.isHidden, "the line stays: \(what)")
                        var rows: [[CGFloat]: (widths: Set<CGFloat>, length: Bool)] = [:]
                        // The rows the time stands over: their marks keep clear of it (testThePlatesCoverNothingOfACell).
                        var timeRows: Set<[CGFloat]> = []
                        for (index, (tile, item)) in zip(grid.tiles, model.tiles).enumerated() where !tile.isHidden {
                            let has = Self.marks(of: item)
                            let shown = tile.marks.indices.filter { !tile.marks[$0].isHidden }
                            let cellName = "cell \(index), once the line went: \(what)"
                            let row = [tile.frame.minY, tile.frame.height]
                            let underTheTime = timeFrame.intersects(tile.convert(tile.bounds, to: cell))
                            if underTheTime {
                                timeRows.insert(row)
                            }
                            rows[row, default: ([], false)].length = rows[row, default: ([], false)].length || shown.contains(2)
                            if has[1] {
                                rows[row, default: ([], false)].widths.insert(tile.marks[1].frame.width)
                            }
                            XCTAssertEqual(shown.contains(0), has[0] && !timeFrame.intersects(tile.marks[0].convert(tile.marks[0].bounds, to: cell)),
                                           "\(names[0]) of \(cellName)")
                            XCTAssertEqual(shown.contains(1), has[1], "\(names[1]) of \(cellName)")
                            if has[1] && !underTheTime {
                                XCTAssertEqual(tile.marks[1].frame.midY, tile.bounds.midY, accuracy: 0.5,
                                               "the mark stays below where the line stood: \(cellName)")
                            }
                            for place in shown {
                                for other in shown where other > place {
                                    XCTAssertFalse(tile.marks[place].frame.intersects(tile.marks[other].frame),
                                                   "\(names[place]) and \(names[other]) overlap in \(cellName)")
                                }
                            }
                            if has[2] && !shown.contains(2) {
                                XCTAssertTrue(shown.contains { tile.marks[$0].frame.intersects(tile.marks[2].frame) }
                                                  || timeFrame.intersects(tile.marks[2].convert(tile.marks[2].bounds, to: cell)),
                                              "\(names[2]) hidden for nothing: \(cellName)")
                            }
                        }
                        for (row, marks) in rows where !marks.widths.isEmpty {
                            XCTAssertEqual(marks.widths.count, 1, "marks of \(marks.widths.sorted()) in the row at \(row), once the line went: \(what)")
                            if !marks.length && !timeRows.contains(row) {
                                XCTAssertEqual(marks.widths, [KQSize.control], "a row with no length shrank its marks, at \(row): \(what)")
                            }
                        }
                    }
                }
            }
        }
        XCTAssertGreaterThan(ringsHidden, 0, "the line stood over no ring, so that was not checked")
        XCTAssertGreaterThan(marksMoved, 0, "the line stood over no mark, so that was not checked")
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): for every count of 2 to 20, on a narrow phone and a usual one, from
    /// the left and from the right, with a caption and without, an album of videos that came whole and albums that go,
    /// come or were not sent: the line and the time with its marks, where no caption holds it, are plates over the grid.
    /// Nothing of a cell is drawn under a plate. The mark in the middle of a cell a plate stands over goes above it,
    /// in the middle of the part of the cell above the plates under it, or is hidden where it does not fit; such a cell
    /// still says its state to VoiceOver and does what it does on a tap. The mark is one size in a row. A cell no plate
    /// stands over keeps its marks, the mark in its middle. With a caption the time stands under the grid.
    func testThePlatesCoverNothingOfACell() throws {
        typealias Item = (state: ChatGenericFileCellModel.State, video: Bool)
        let kinds: [(String, Bool, [Item])] = [
            ("came whole", true, [(.done, true), (.done, false), (.done, true)]),
            ("sending", false, [(.loading, true), (.done, true), (.loading, false), (.cancelled, false)]),
            ("coming", true, [(.loading, true), (.done, true), (.loading, false), (.waitingConfirmation, false),
                              (.waitingConnection, false), (.cancelled, false)]),
            ("not sent", false, [(.cancelled, true), (.done, true), (.cancelled, false), (.done, false)]),
        ]
        let names = ["the ring", "the mark", "the length"]
        var marksUnderTheTime = 0
        var marksMoved = 0
        for count in MediaAlbum.minCount...MediaAlbum.maxCount {
            for width: CGFloat in [320, 390] {
                for caption in [nil, "Trip to Alanya"] {
                    for rightToLeft in [false, true] {
                        for (kind, incoming, pattern) in kinds {
                            let what = "\(kind), \(count) items, \(Int(width)) wide" + (caption == nil ? "" : ", a caption")
                                + (rightToLeft ? ", from the right" : "")
                            // Turned by the count, so that from one count to the next other items come under the plates.
                            let items = (0..<count).map { pattern[($0 + count) % pattern.count] }
                            var acted: [Int] = []
                            let (cell, model) = albumEntry(states: items.map { $0.state },
                                                           videos: Set(items.indices.filter { items[$0].video }),
                                                           incoming: incoming, caption: caption, progress: 0.4,
                                                           acted: { acted.append($0) })
                            if rightToLeft {
                                cell.forceRightToLeft()
                            }
                            layoutAsTheLogDoes(cell, width: width)
                            let grid = cell.gridView
                            let gridFrame = grid.convert(grid.bounds, to: cell)
                            let times = views(AirEntryMeta.self, in: cell).filter { !$0.isHidden }
                            XCTAssertEqual(times.count, 1, "the time: \(what)")
                            let time = try XCTUnwrap(times.first.map { $0.convert($0.bounds, to: cell) }, what)
                            if caption == nil {
                                XCTAssertTrue(time.intersects(gridFrame), "the time stands off the grid without a caption: \(what)")
                            }
                            else {
                                XCTAssertGreaterThanOrEqual(time.minY, gridFrame.maxY, "the time over the grid under a caption: \(what)")
                            }
                            var plates = [("the time", time)].filter { $0.1.intersects(gridFrame) }
                            if let line = progressLine(in: grid), !line.isHidden {
                                let lineFrame = line.convert(line.bounds, to: cell)
                                XCTAssertFalse(lineFrame.intersects(time), "the line covers the time: \(what)")
                                plates.append(("the line", lineFrame))
                            }
                            var sides: [[CGFloat]: Set<CGFloat>] = [:]
                            for (index, (tile, item)) in zip(grid.tiles, model.tiles).enumerated() where !tile.isHidden {
                                let has = Self.marks(of: item)
                                let frames = tile.marks.map { $0.convert($0.bounds, to: cell) }
                                let shown = tile.marks.indices.filter { !tile.marks[$0].isHidden }
                                let cellName = "cell \(index): \(what)"
                                for place in shown {
                                    XCTAssertTrue(has[place], "\(names[place]) of a \(cellName) that has none")
                                    for (plate, frame) in plates where frame.intersects(frames[place]) {
                                        XCTFail("\(plate) covers \(names[place]) of \(cellName)")
                                    }
                                }
                                XCTAssertEqual(shown.contains(0), has[0] && !plates.contains { $0.1.intersects(frames[0]) },
                                               "\(names[0]) away from the plates, hidden: \(cellName)")
                                let over = plates.map { tile.convert($0.1, from: cell) }.filter { $0.intersects(tile.bounds) }
                                guard has[1] else {
                                    continue
                                }
                                sides[[tile.frame.minY, tile.frame.height], default: []].insert(tile.marks[1].frame.width)
                                let mark = tile.marks[1].frame
                                guard !over.isEmpty else {
                                    // Only the cells a plate stands over change.
                                    XCTAssertTrue(shown.contains(1), "\(names[1]) of \(cellName), no plate over it, hidden")
                                    XCTAssertEqual(mark.midY, tile.bounds.midY, accuracy: 0.5, "the mark off the middle: \(cellName)")
                                    continue
                                }
                                if caption == nil, tile.convert(time, from: cell).intersects(tile.bounds) {
                                    marksUnderTheTime += 1
                                }
                                if shown.contains(1) && mark.midY < tile.bounds.midY - 0.5 {
                                    marksMoved += 1
                                    let under = over.filter { $0.minX < mark.maxX && $0.maxX > mark.minX }
                                    let top = try XCTUnwrap(under.map { $0.minY }.min(), "the mark moved for nothing: \(cellName)")
                                    XCTAssertEqual(mark.midY, top / 2, accuracy: 0.5, "the mark not in the middle above the plates: \(cellName)")
                                }
                                // Shown or hidden, the cell says its state and acts on a tap.
                                let spoken = [tile.accessibilityLabel, tile.accessibilityValue].compactMap { $0 }.joined(separator: ", ")
                                if let state = Self.spokenState(of: item) {
                                    XCTAssertTrue(spoken.contains(state), "VoiceOver does not say \"\(state)\" of \(cellName): \(spoken)")
                                }
                                if item.state == .cancelled {
                                    XCTAssertEqual(tile.accessibilityCustomActions?.count, 1, "no Send again for VoiceOver on \(cellName)")
                                }
                                acted.removeAll()
                                tile.sendActions(for: .touchUpInside)
                                XCTAssertEqual(acted, [index], "a tap on \(cellName)")
                            }
                            for (row, widths) in sides {
                                XCTAssertEqual(widths.count, 1, "marks of \(widths.sorted()) in the row at \(row): \(what)")
                            }
                        }
                    }
                }
            }
        }
        XCTAssertGreaterThan(marksUnderTheTime, 0, "the time stood over no mark, so that was not checked")
        XCTAssertGreaterThan(marksMoved, 0, "no mark went above a plate, so that was not checked")
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the time is a plate over the grid from the first layout of a row on:
    /// the cell reads it once the bubble has placed it in that same layout, not where an earlier one left it.
    func testTheTimeIsAPlateFromTheFirstLayoutOfARow() throws {
        let states = Array(repeating: ChatGenericFileCellModel.State.cancelled, count: 20)
        // The size the log gives the row, from a twin laid out as the log lays it out.
        let twin = albumEntry(states: states, videos: [], incoming: false, caption: nil).0
        layoutAsTheLogDoes(twin, width: 390)
        let (cell, _) = albumEntry(states: states, videos: [], incoming: false, caption: nil)
        cell.frame = twin.frame
        cell.layoutIfNeeded()

        let grid = cell.gridView
        let time = try XCTUnwrap(grid.timeFrame, "no time over the grid after the first layout of the row")
        XCTAssertEqual(time, twin.gridView.timeFrame, "the time stands elsewhere after the first layout")
        let last = try XCTUnwrap(grid.tiles.last)
        XCTAssertTrue(time.intersects(last.frame), "the time stands over no cell")
        XCTAssertFalse(last.marks[1].isHidden, "the Send again of the last cell does not show")
        XCTAssertFalse(time.intersects(last.convert(last.marks[1].frame, to: grid)), "the time covers the Send again")
    }

    /// What VoiceOver says of the state of a cell of `tile` that has a mark in its middle.
    private static func spokenState(of tile: MediaAlbumTileModel) -> String? {
        switch tile.state {
            case .waitingConfirmation:
                return String(localized: "air_file_accept")
            case .cancelled:
                return String(localized: tile.incoming ? "air_file_failed_incoming" : "air_file_failed_outgoing")
            case .paused:
                return String(localized: "air_file_paused")
            case .done where tile.isVideo:
                return String(localized: "media_label_video")
            default:
                return nil
        }
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 4.3): an album of five laid out by the shapes of its pictures, 4:3, 3:4,
    /// 16:9, 9:16 and square, a video among them; each picture cropped to the middle of its cell.
    func testFiveItemsByTheShapesOfTheirPictures() {
        verifyAlbum {
            albumEntry(states: Array(repeating: .done, count: 5), videos: [2], incoming: true, caption: "Trip to Alanya",
                       shapes: [1333, 750, 1778, 563, 1000]).0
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

    /// An album of `states.count` items, nil for an empty cell while it moves; `videos` the places of its videos;
    /// `acted` hears the place of an item whose cell opens, accepts or sends again.
    private func albumEntry(states: [ChatGenericFileCellModel.State?],
                            videos: Set<Int>,
                            incoming: Bool,
                            caption: String?,
                            progress: Float = 0,
                            drawn: Bool = true,
                            shapes: [Int]? = nil,
                            acted: ((Int) -> Void)? = nil) -> (ChatAlbumCell, ChatAlbumCellModel) {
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
            tile.bytes = 2_400_000
            tile.startLoadingHandle = { acted?(index) }
            tile.openHandle = { acted?(index) }
            // As a conversation gives it: a cell that failed sends its item again.
            tile.retryHandle = { acted?(index) }
            tile.shape = shapes?[index]
            return tile
        }
        model.state = ChatAlbumCellModel.entryState(model.tiles.filter { !$0.isEmpty }.map { $0.state })
        model.holds = MediaAlbum.title(count: states.count, videos: videos.count, language: "en")
        model.count = states.count
        model.caption = caption
        let cell = ChatAlbumCell()
        cell.setupWithTheme(theme, model: model)
        if drawn {
            drawThumbnails(of: cell, model: model)
        }
        return (cell, model)
    }

    /// Which marks a cell of `tile` has, in the order of MediaAlbumTileView.marks: the ring, the mark in its middle, the
    /// length of a video (drawThumbnails gives one to each video it draws).
    private static func marks(of tile: MediaAlbumTileModel) -> [Bool] {
        guard !tile.isEmpty else {
            return [false, false, false]
        }
        let mark: Bool
        switch tile.state {
            case .waitingConfirmation:
                mark = tile.incoming && tile.startLoadingHandle != nil
            case .cancelled:
                mark = tile.retryHandle != nil
            case .done:
                mark = tile.isVideo
            case .paused:
                mark = true
            default:
                mark = false
        }
        return [tile.state == .loading || tile.state == .waitingConnection, mark,
                tile.isVideo && tile.state != .waitingConfirmation]
    }

    /// The line of the album's progress in `grid`.
    private func progressLine(in grid: MediaAlbumGridView) -> UIView? {
        return views(UILabel.self, in: grid).first { $0.accessibilityIdentifier == "media.album.progress" }?.superview
    }

    private func views<View: UIView>(_ type: View.Type, in view: UIView) -> [View] {
        return ((view as? View).map { [$0] } ?? []) + view.subviews.flatMap { views(type, in: $0) }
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
