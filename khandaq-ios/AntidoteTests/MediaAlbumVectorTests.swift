// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/// KHANDAQ (media albums, DESIGN-media-albums.md section 7): the frozen vectors of media_album_vectors.py, which every
/// client copies, read by this one: how it reads a tag, where it draws a cell, how it names the files of an album, what
/// its notification says and which rows it joins into one album.
final class MediaAlbumVectorTests: XCTestCase {
    /// EXPECTED_DIGEST of media_album_vectors.py: the sha256 of `canonical`.
    static let frozenDigest = "3f7bbf338699804ae742a9edfe9281e767143439ed1d64ac8f7b49ce13e3eb7c"

    func testTheVectorsAreTheFrozenOnes() {
        let digest = SHA256.hash(data: Data(Self.canonical.utf8)).map { String(format: "%02x", $0) }.joined()
        XCTAssertEqual(digest, Self.frozenDigest, "the vectors here are not those media_album_vectors.py froze")
    }

    func testTags() throws {
        let tags = try XCTUnwrap(try vectors()["tags"] as? [[String: Any]])
        XCTAssertEqual(tags.count, 18)
        for vector in tags {
            let name = vector["name"] as? String ?? "?"
            let place: MediaAlbum.Place = vector["where"] as? String == "file" ? .file : .text
            let read = MediaAlbum.readTag(vector["hex"] as? String, at: place)
            guard let expected = vector["read"] as? [String: Any] else {
                XCTAssertNil(read, "\(name): an ordinary id read as a tag")
                continue
            }
            let tag = try XCTUnwrap(read, "\(name): a tag read as an ordinary id")
            XCTAssertEqual(tag.album, expected["album"] as? String, name)
            XCTAssertEqual(tag.index, (expected["index"] as? NSNumber)?.intValue, name)
            XCTAssertEqual(tag.count, (expected["count"] as? NSNumber)?.intValue, name)
            XCTAssertEqual(tag.videos, (expected["videos"] as? NSNumber)?.intValue, name)
            XCTAssertEqual(tag.hasCaption, (expected["caption"] as? NSNumber)?.boolValue, name)
        }
    }

    func testTheGridsOnTheCanvas() throws {
        let grids = try XCTUnwrap(try vectors()["grids"] as? [String: [String: Any]])
        XCTAssertEqual(grids.count, 19)
        let counts = grids.keys.compactMap { Int($0) }.sorted()
        XCTAssertEqual(counts, Array(MediaAlbum.minCount...MediaAlbum.maxCount), "the counts an album holds")
        for n in counts {
            let vector = try XCTUnwrap(grids[String(n)])
            let grid = MediaAlbum.gridCells(n)
            XCTAssertEqual(grid.cells.map { [$0.x, $0.y, $0.w, $0.h] }, vector["cells"] as? [[Int]], "the grid of \(n)")
            XCTAssertEqual([MediaAlbum.canvasWidth, grid.height], vector["canvas"] as? [Int], "the canvas of \(n)")
        }
    }

    func testTheGridsDrawnAndMirrored() throws {
        let drawn = try XCTUnwrap(try vectors()["drawn"] as? [[String: Any]])
        XCTAssertEqual(drawn.count, 45)
        for vector in drawn {
            let n = try XCTUnwrap(vector["n"] as? Int)
            let width = try XCTUnwrap(vector["width"] as? Int)
            let mirrored = try XCTUnwrap(vector["mirrored"] as? Bool)
            let grid = MediaAlbum.drawnCells(n, width: width, mirrored: mirrored, gap: MediaAlbum.desktopGap)
            let what = "n=\(n) W=\(width)\(mirrored ? " mirrored" : "")"
            XCTAssertEqual(grid.cells.map { [$0.x, $0.y, $0.w, $0.h] }, vector["cells"] as? [[Int]], what)
            XCTAssertEqual(grid.height, vector["height"] as? Int, what)
        }
    }

    // MARK: - The phones' gap (DESIGN-media-albums.md 4.1, redesign v2)

    /// EXPECTED_PHONE_DIGEST of media_album_vectors.py: the sha256 of `phoneCanonical`.
    static let phoneDigest = "187c23820694b876a5ea5cbc09fd00f2df6dd3faed68f264642c42719aeccf80"

    func testThePhoneVectorsAreTheFrozenOnes() {
        let digest = SHA256.hash(data: Data(Self.phoneCanonical.utf8)).map { String(format: "%02x", $0) }.joined()
        XCTAssertEqual(digest, Self.phoneDigest, "the phones' vectors here are not those media_album_vectors.py froze")
    }

    /// The phones draw the cells 3 apart, the kit's media gap: 1 on a cell's leading and top sides, 2 on its trailing
    /// and bottom ones, mirrored from the right; every grid of every count, at both widths, and by the shapes.
    func testThePhonesDrawTheirGridsThreeApart() throws {
        let phone = try phoneVectors()
        let gap = try XCTUnwrap(phone["gap"] as? [String: Int])
        XCTAssertEqual(MediaAlbum.phoneGap, MediaAlbum.Gap(lead: gap["lead"] ?? -1, trail: gap["trail"] ?? -1))
        XCTAssertEqual(MediaAlbum.phoneGap.lead + MediaAlbum.phoneGap.trail, Int(KQSpacing.mediaGap))
        let drawn = try XCTUnwrap(phone["drawn"] as? [[String: Any]])
        XCTAssertEqual(drawn.count, 44)
        for vector in drawn {
            let n = try XCTUnwrap(vector["n"] as? Int)
            let width = try XCTUnwrap(vector["width"] as? Int)
            let mirrored = try XCTUnwrap(vector["mirrored"] as? Bool)
            let grid = MediaAlbum.drawnCells(n, width: width, mirrored: mirrored)
            let what = "n=\(n) W=\(width)\(mirrored ? " mirrored" : "")"
            XCTAssertEqual(grid.cells.map { [$0.x, $0.y, $0.w, $0.h] }, vector["cells"] as? [[Int]], what)
            XCTAssertEqual(grid.height, vector["height"] as? Int, what)
        }
        let shaped = try XCTUnwrap(phone["shaped"] as? [[String: Any]])
        XCTAssertEqual(shaped.count, 2)
        for vector in shaped {
            let name = try XCTUnwrap(vector["name"] as? String)
            let shapes = try XCTUnwrap(vector["shapes"] as? [Int])
            let width = try XCTUnwrap(vector["width"] as? Int)
            let mirrored = try XCTUnwrap(vector["mirrored"] as? Bool)
            let shown = MediaAlbum.drawnCells(shapes.count, shapes: shapes, width: width, mirrored: mirrored)
            XCTAssertEqual(shown.cells.map { [$0.x, $0.y, $0.w, $0.h] }, vector["drawn"] as? [[Int]], "\(name) drawn")
            XCTAssertEqual(shown.height, vector["height"] as? Int, "the height of \(name) drawn")
        }
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 4.3): the shape of a picture as it is shown, held to 1:2 to 2:1.
    func testTheShapesOfThePictures() throws {
        let shapes = try XCTUnwrap(try vectors()["shapes"] as? [[String: Any]])
        XCTAssertEqual(shapes.count, 7)
        for vector in shapes {
            let width = try XCTUnwrap(vector["width"] as? Int)
            let height = try XCTUnwrap(vector["height"] as? Int)
            XCTAssertEqual(MediaAlbum.shape(width: width, height: height), vector["q"] as? Int, "\(vector["name"] ?? "")")
        }
        XCTAssertNil(MediaAlbum.shape(width: 0, height: 1000), "a picture of no size has a shape")
        XCTAssertNil(MediaAlbum.shape(width: 1000, height: 0), "a picture of no size has a shape")
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 4.3): the grids by the shapes of the pictures, on the canvas and drawn.
    func testTheGridsByTheShapesOfThePictures() throws {
        let shaped = try XCTUnwrap(try vectors()["shaped"] as? [[String: Any]])
        XCTAssertEqual(shaped.count, 9)
        var drawn = 0
        for vector in shaped {
            let name = try XCTUnwrap(vector["name"] as? String)
            let shapes = try XCTUnwrap(vector["shapes"] as? [Int])
            let grid = MediaAlbum.shapedCells(shapes)
            XCTAssertEqual(grid.cells.map { [$0.x, $0.y, $0.w, $0.h] }, vector["cells"] as? [[Int]], "the cells of \(name)")
            XCTAssertEqual([MediaAlbum.canvasWidth, grid.height], vector["canvas"] as? [Int], "the canvas of \(name)")
            guard let width = vector["width"] as? Int else {
                continue
            }
            let mirrored = try XCTUnwrap(vector["mirrored"] as? Bool)
            let shown = MediaAlbum.drawnCells(shapes.count, shapes: shapes, width: width, mirrored: mirrored,
                                              gap: MediaAlbum.desktopGap)
            XCTAssertEqual(shown.cells.map { [$0.x, $0.y, $0.w, $0.h] }, vector["drawn"] as? [[Int]], "\(name) drawn")
            XCTAssertEqual(shown.height, vector["height"] as? Int, "the height of \(name) drawn")
            drawn += 1
        }
        XCTAssertEqual(drawn, 1, "no grid by shapes was drawn")
    }

    func testTheNamesOfTheFiles() throws {
        let names = try XCTUnwrap(try vectors()["names"] as? [[String: [String]]])
        XCTAssertEqual(names.count, 7)
        for vector in names {
            XCTAssertEqual(MediaAlbum.distinctNames(vector["names"] ?? []), vector["sent"] ?? [], "\(vector["names"] ?? [])")
        }
    }

    func testTheWordsOfTheNotification() throws {
        let bodies = try XCTUnwrap(try vectors()["bodies"] as? [[String: Any]])
        XCTAssertEqual(bodies.count, 4)
        for vector in bodies {
            let count = try XCTUnwrap(vector["count"] as? Int)
            let videos = try XCTUnwrap(vector["videos"] as? Int)
            XCTAssertEqual(MediaAlbum.body(count: count, videos: videos, language: "en"), vector["body"] as? String)
        }
    }

    func testTheRowsAnAlbumJoins() throws {
        let scenarios = try XCTUnwrap(try vectors()["assembly"] as? [[String: Any]])
        XCTAssertEqual(scenarios.count, 19)
        for scenario in scenarios {
            let name = scenario["name"] as? String ?? "?"
            let rows = try XCTUnwrap(scenario["rows"] as? [[String: Any]]).map { (row: [String: Any]) -> MediaAlbum.Row in
                return MediaAlbum.Row(n: (row["n"] as? NSNumber)?.intValue ?? -1,
                               isFile: row["kind"] as? String == "file",
                               author: row["author"] as? String ?? "",
                               id: row["id"] as? String ?? "",
                               timeMs: (row["t"] as? NSNumber)?.int64Value ?? 0,
                               plain: (row["plain"] as? NSNumber)?.boolValue ?? false,
                               movedMs: (row["moved"] as? NSNumber)?.int64Value)
            }
            let now = try XCTUnwrap((scenario["now"] as? NSNumber)?.int64Value)
            let assembly = MediaAlbum.assemble(personChat: scenario["chat"] as? String == "person", nowMs: now, rows: rows)
            let result = try XCTUnwrap(scenario["result"] as? [String: Any])
            let grids = try XCTUnwrap(result["grids"] as? [[String: Any]])
            XCTAssertEqual(assembly.grids.count, grids.count, "\(name): the albums")
            for (grid, expected) in zip(assembly.grids, grids) {
                XCTAssertEqual(grid.anchor, expected["anchor"] as? Int, "\(name): the anchor")
                XCTAssertEqual(grid.shape.album, expected["album"] as? String, "\(name): the album")
                XCTAssertEqual(grid.author, expected["author"] as? String, "\(name): the author")
                let cells = (expected["cells"] as? [Any] ?? []).map { ($0 as? NSNumber)?.intValue }
                XCTAssertEqual(grid.cells, cells, "\(name): the cells")
                XCTAssertEqual(grid.caption, (expected["caption"] as? NSNumber)?.intValue, "\(name): the caption")
            }
            XCTAssertEqual(assembly.hidden, result["hidden"] as? [Int], "\(name): the rows hidden")
        }
    }

    // MARK: - The vectors

    private func phoneVectors() throws -> [String: Any] {
        let object = try JSONSerialization.jsonObject(with: Data(Self.phoneCanonical.utf8))
        return try XCTUnwrap(object as? [String: Any])
    }

    private func vectors() throws -> [String: Any] {
        let object = try JSONSerialization.jsonObject(with: Data(Self.canonical.utf8))
        return try XCTUnwrap(object as? [String: Any])
    }

    /// `python3 media_album_vectors.py`, public(compute()) as digest() writes it (sorted keys, no spaces, ASCII), cut
    /// into lines here; the lines join with nothing between them.
    static let canonical: String = #"""
        {"assembly":[{"chat":"person","name":"order-2-0-1","now":1764500010000,"result":{"grids":[{"album":"0a0a0a0a0a
        0a0a0a","anchor":0,"author":"them","caption":null,"cells":[1,2,0]}],"hidden":[1,2]},"rows":[{"author":"them","
        id":"4B5141010A0A0A0A0A0A0A0A0203000100000000000000000000000000000002","kind":"file","moved":null,"n":0,"t":17
        64500000000},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A0003000100000000000000000000000000000000","kind":"
        file","moved":null,"n":1,"t":1764500001000},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A0103000100000000000
        000000000000000000001","kind":"file","moved":null,"n":2,"t":1764500002000}]},{"chat":"group","name":"same-item
        -twice","now":1764500010000,"result":{"grids":[{"album":"0a0a0a0a0a0a0a0a","anchor":0,"author":"m1","caption":
        null,"cells":[0,2]}],"hidden":[1,2]},"rows":[{"author":"m1","id":"4B5141010A0A0A0A0A0A0A0A00020001000000000000
        00000000000000000000","kind":"file","moved":null,"n":0,"t":1764500000000},{"author":"m1","id":"4B5141010A0A0A0
        A0A0A0A0A0002000100000000000000000000000000000000","kind":"file","moved":null,"n":1,"t":1764500000500},{"autho
        r":"m1","id":"4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001","kind":"file","moved":null,"n"
        :2,"t":1764500001000}]},{"chat":"group","name":"two-ids-one-index","now":1764500010000,"result":{"grids":[{"al
        bum":"0a0a0a0a0a0a0a0a","anchor":0,"author":"m1","caption":null,"cells":[0,2]}],"hidden":[2]},"rows":[{"author
        ":"m1","id":"4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000","kind":"file","moved":null,"n":
        0,"t":1764500000000},{"author":"m1","id":"4B5141010A0A0A0A0A0A0A0A0002000107070707070707070707070707070700","k
        ind":"file","moved":null,"n":1,"t":1764500000500},{"author":"m1","id":"4B5141010A0A0A0A0A0A0A0A010200010000000
        0000000000000000000000001","kind":"file","moved":null,"n":2,"t":1764500001000}]},{"chat":"person","name":"anot
        her-count","now":1764500010000,"result":{"grids":[{"album":"0a0a0a0a0a0a0a0a","anchor":0,"author":"them","capt
        ion":null,"cells":[0,2]}],"hidden":[2]},"rows":[{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A000200010000000
        0000000000000000000000000","kind":"file","moved":null,"n":0,"t":1764500000000},{"author":"them","id":"4B514101
        0A0A0A0A0A0A0A0A0103000100000000000000000000000000000001","kind":"file","moved":null,"n":1,"t":1764500000500},
        {"author":"them","id":"4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001","kind":"file","moved"
        :null,"n":2,"t":1764500001000}]},{"chat":"person","name":"waiting","now":1764500060000,"result":{"grids":[{"al
        bum":"0a0a0a0a0a0a0a0a","anchor":0,"author":"them","caption":null,"cells":[0,1,null]}],"hidden":[1]},"rows":[{
        "author":"them","id":"4B5141010A0A0A0A0A0A0A0A0003000100000000000000000000000000000000","kind":"file","moved":
        1764500000000,"n":0,"t":1764500000000},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A010300010000000000000000
        0000000000000001","kind":"file","moved":1764500001000,"n":1,"t":1764500001000}]},{"chat":"person","name":"quie
        t-90-s","now":1764500091000,"result":{"grids":[{"album":"0a0a0a0a0a0a0a0a","anchor":0,"author":"them","caption
        ":null,"cells":[0,1]}],"hidden":[1]},"rows":[{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A000300010000000000
        0000000000000000000000","kind":"file","moved":1764500000000,"n":0,"t":1764500000000},{"author":"them","id":"4B
        5141010A0A0A0A0A0A0A0A0203000100000000000000000000000000000002","kind":"file","moved":1764500001000,"n":1,"t":
        1764500001000}]},{"chat":"person","name":"late-item","now":1764500200000,"result":{"grids":[{"album":"0a0a0a0a
        0a0a0a0a","anchor":0,"author":"them","caption":null,"cells":[0,2,1]}],"hidden":[1,2]},"rows":[{"author":"them"
        ,"id":"4B5141010A0A0A0A0A0A0A0A0003000100000000000000000000000000000000","kind":"file","moved":null,"n":0,"t":
        1764500000000},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A0203000100000000000000000000000000000002","kind"
        :"file","moved":null,"n":1,"t":1764500001000},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A01030001000000000
        00000000000000000000001","kind":"file","moved":1764500195000,"n":2,"t":1764500190000}]},{"chat":"person","name
        ":"after-a-restart","now":1764500005000,"result":{"grids":[{"album":"0a0a0a0a0a0a0a0a","anchor":0,"author":"th
        em","caption":null,"cells":[0,1]}],"hidden":[1]},"rows":[{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A000300
        0100000000000000000000000000000000","kind":"file","moved":null,"n":0,"t":1764500000000},{"author":"them","id":
        "4B5141010A0A0A0A0A0A0A0A0103000100000000000000000000000000000001","kind":"file","moved":null,"n":1,"t":176450
        0001000}]},{"chat":"person","name":"one-item-left","now":1764500005000,"result":{"grids":[],"hidden":[]},"rows
        ":[{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A0003000100000000000000000000000000000000","kind":"file","mov
        ed":null,"n":0,"t":1764500000000},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0AFF030001CCCCCCCCCCCCCCCCCCCCC
        CCCCCCCCCCC","kind":"text","n":1,"plain":true,"t":1764500000500}]},{"chat":"person","name":"person-caption-fir
        st","now":1764500010000,"result":{"grids":[{"album":"0a0a0a0a0a0a0a0a","anchor":1,"author":"them","caption":0,
        "cells":[1,2]}],"hidden":[0,2]},"rows":[{"author":"them","id":"4B5141010A0A0A0A0A0A0A0AFF020001CCCCCCCCCCCCCCC
        CCCCCCCCCCCCCCCCC","kind":"text","n":0,"plain":true,"t":1764500000000},{"author":"them","id":"4B5141010A0A0A0A
        0A0A0A0A0002000100000000000000000000000000000000","kind":"file","moved":null,"n":1,"t":1764500001000},{"author
        ":"them","id":"4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001","kind":"file","moved":null,"n
        ":2,"t":1764500002000}]},{"chat":"person","name":"person-caption-alone","now":1764500010000,"result":{"grids":
        [{"album":"0a0a0a0a0a0a0a0a","anchor":1,"author":"them","caption":null,"cells":[1,2]}],"hidden":[2]},"rows":[{
        "author":"them","id":"4B5141010B0B0B0B0B0B0B0BFF020001CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC","kind":"text","n":0,"p
        lain":true,"t":1764500000000},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A000200010000000000000000000000000
        0000000","kind":"file","moved":null,"n":1,"t":1764500001000},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A01
        02000100000000000000000000000000000001","kind":"file","moved":null,"n":2,"t":1764500002000}]},{"chat":"person"
        ,"name":"person-caption-other-author","now":1764500010000,"result":{"grids":[{"album":"0a0a0a0a0a0a0a0a","anch
        or":0,"author":"them","caption":null,"cells":[0,1]}],"hidden":[1]},"rows":[{"author":"them","id":"4B5141010A0A
        0A0A0A0A0A0A0002000100000000000000000000000000000000","kind":"file","moved":null,"n":0,"t":1764500000000},{"au
        thor":"them","id":"4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001","kind":"file","moved":nul
        l,"n":1,"t":1764500001000},{"author":"self","id":"4B5141010A0A0A0A0A0A0A0AFF020001CCCCCCCCCCCCCCCCCCCCCCCCCCCC
        CCCC","kind":"text","n":2,"plain":true,"t":1764500002000}]},{"chat":"group","name":"group-caption-between","no
        w":1764500010000,"result":{"grids":[{"album":"0a0a0a0a0a0a0a0a","anchor":0,"author":"m1","caption":4,"cells":[
        0,3,1]}],"hidden":[1,3,4]},"rows":[{"author":"m1","id":"4B5141010A0A0A0A0A0A0A0A000300010000000000000000000000
        0000000000","kind":"file","moved":null,"n":0,"t":1764500000000},{"author":"m1","id":"4B5141010A0A0A0A0A0A0A0A0
        203000100000000000000000000000000000002","kind":"file","moved":null,"n":1,"t":1764500001000},{"author":"m2","i
        d":"","kind":"text","n":2,"plain":true,"t":1764500001500},{"author":"m1","id":"4B5141010A0A0A0A0A0A0A0A0103000
        100000000000000000000000000000001","kind":"file","moved":null,"n":3,"t":1764500002000},{"author":"m1","id":"",
        "kind":"text","n":4,"plain":true,"t":1764500003000}]},{"chat":"group","name":"group-caption-late","now":176450
        0010000,"result":{"grids":[{"album":"0a0a0a0a0a0a0a0a","anchor":0,"author":"m1","caption":null,"cells":[0,1]}]
        ,"hidden":[1]},"rows":[{"author":"m1","id":"4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000",
        "kind":"file","moved":null,"n":0,"t":1764500000000},{"author":"m1","id":"4B5141010A0A0A0A0A0A0A0A0102000100000
        000000000000000000000000001","kind":"file","moved":null,"n":1,"t":1764500001000},{"author":"m1","id":"","kind"
        :"text","n":2,"plain":true,"t":1764500006001}]},{"chat":"group","name":"group-caption-not-plain","now":1764500
        010000,"result":{"grids":[{"album":"0a0a0a0a0a0a0a0a","anchor":0,"author":"m1","caption":3,"cells":[0,1]}],"hi
        dden":[1,3]},"rows":[{"author":"m1","id":"4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000","k
        ind":"file","moved":null,"n":0,"t":1764500000000},{"author":"m1","id":"4B5141010A0A0A0A0A0A0A0A010200010000000
        0000000000000000000000001","kind":"file","moved":null,"n":1,"t":1764500001000},{"author":"m1","id":"","kind":"
        text","n":2,"plain":false,"t":1764500001500},{"author":"m1","id":"","kind":"text","n":3,"plain":true,"t":17645
        00002000}]},{"chat":"group","name":"group-no-caption-flag","now":1764500010000,"result":{"grids":[{"album":"0a
        0a0a0a0a0a0a0a","anchor":0,"author":"m1","caption":null,"cells":[0,1]}],"hidden":[1]},"rows":[{"author":"m1","
        id":"4B5141010A0A0A0A0A0A0A0A0002000000000000000000000000000000000000","kind":"file","moved":null,"n":0,"t":17
        64500000000},{"author":"m1","id":"4B5141010A0A0A0A0A0A0A0A0102000000000000000000000000000000000001","kind":"fi
        le","moved":null,"n":1,"t":1764500001000},{"author":"m1","id":"","kind":"text","n":2,"plain":true,"t":17645000
        01500}]},{"chat":"group","name":"relayed-rows","now":1764500010000,"result":{"grids":[{"album":"0a0a0a0a0a0a0a
        0a","anchor":0,"author":"m2","caption":null,"cells":[0,3]},{"album":"0a0a0a0a0a0a0a0a","anchor":1,"author":"m1
        ","caption":null,"cells":[1,2]}],"hidden":[2,3]},"rows":[{"author":"m2","id":"4B5141010A0A0A0A0A0A0A0A00020001
        00000000000000000000000000000000","kind":"file","moved":null,"n":0,"t":1764500000000},{"author":"m1","id":"4B5
        141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000","kind":"file","moved":null,"n":1,"t":1764500000
        100},{"author":"m1","id":"4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001","kind":"file","mov
        ed":null,"n":2,"t":1764500000200},{"author":"m2","id":"4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000
        000000001","kind":"file","moved":null,"n":3,"t":1764500000300}]},{"chat":"person","name":"fifteen-to-a-person"
        ,"now":1764500060000,"result":{"grids":[{"album":"0a0a0a0a0a0a0a0a","anchor":0,"author":"them","caption":15,"c
        ells":[1,2,3,4,5,6,7,8,9,10,11,12,13,14,0]}],"hidden":[1,2,3,4,5,6,7,8,9,10,11,12,13,14,15]},"rows":[{"author"
        :"them","id":"4B5141010A0A0A0A0A0A0A0A0E0F00010000000000000000000000000000000E","kind":"file","moved":null,"n"
        :0,"t":1764500000000},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A000F000100000000000000000000000000000000"
        ,"kind":"file","moved":null,"n":1,"t":1764500000100},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A010F000100
        000000000000000000000000000001","kind":"file","moved":null,"n":2,"t":1764500000200},{"author":"them","id":"4B5
        141010A0A0A0A0A0A0A0A020F000100000000000000000000000000000002","kind":"file","moved":null,"n":3,"t":1764500000
        300},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A030F000100000000000000000000000000000003","kind":"file","m
        oved":null,"n":4,"t":1764500000400},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A040F00010000000000000000000
        0000000000004","kind":"file","moved":null,"n":5,"t":1764500000500},{"author":"them","id":"4B5141010A0A0A0A0A0A
        0A0A050F000100000000000000000000000000000005","kind":"file","moved":null,"n":6,"t":1764500000600},{"author":"t
        hem","id":"4B5141010A0A0A0A0A0A0A0A060F000100000000000000000000000000000006","kind":"file","moved":null,"n":7,
        "t":1764500000700},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A070F000100000000000000000000000000000007","k
        ind":"file","moved":null,"n":8,"t":1764500000800},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A080F000100000
        000000000000000000000000008","kind":"file","moved":null,"n":9,"t":1764500000900},{"author":"them","id":"4B5141
        010A0A0A0A0A0A0A0A090F000100000000000000000000000000000009","kind":"file","moved":null,"n":10,"t":176450000100
        0},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A0A0F00010000000000000000000000000000000A","kind":"file","mov
        ed":null,"n":11,"t":1764500001100},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0A0B0F000100000000000000000000
        00000000000B","kind":"file","moved":null,"n":12,"t":1764500001200},{"author":"them","id":"4B5141010A0A0A0A0A0A
        0A0A0C0F00010000000000000000000000000000000C","kind":"file","moved":null,"n":13,"t":1764500001300},{"author":"
        them","id":"4B5141010A0A0A0A0A0A0A0A0D0F00010000000000000000000000000000000D","kind":"file","moved":null,"n":1
        4,"t":1764500001400},{"author":"them","id":"4B5141010A0A0A0A0A0A0A0AFF0F0001CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC",
        "kind":"text","n":15,"plain":true,"t":1764500002000}]},{"chat":"group","name":"twenty-in-a-group","now":176450
        0060000,"result":{"grids":[{"album":"0b0b0b0b0b0b0b0b","anchor":0,"author":"m1","caption":22,"cells":[0,1,2,3,
        4,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20]}],"hidden":[1,2,3,4,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22
        ]},"rows":[{"author":"m1","id":"4B5141010B0B0B0B0B0B0B0B0014070100000000000000000000000000000000","kind":"file
        ","moved":null,"n":0,"t":1764500000000},{"author":"m1","id":"4B5141010B0B0B0B0B0B0B0B0114070100000000000000000
        000000000000001","kind":"file","moved":null,"n":1,"t":1764500001000},{"author":"m1","id":"4B5141010B0B0B0B0B0B
        0B0B0214070100000000000000000000000000000002","kind":"file","moved":null,"n":2,"t":1764500002000},{"author":"m
        1","id":"4B5141010B0B0B0B0B0B0B0B0314070100000000000000000000000000000003","kind":"file","moved":null,"n":3,"t
        ":1764500003000},{"author":"m1","id":"4B5141010B0B0B0B0B0B0B0B0414070100000000000000000000000000000004","kind"
        :"file","moved":null,"n":4,"t":1764500004000},{"author":"m2","id":"","kind":"text","n":5,"plain":true,"t":1764
        500004500},{"author":"m1","id":"4B5141010B0B0B0B0B0B0B0B0514070100000000000000000000000000000005","kind":"file
        ","moved":null,"n":6,"t":1764500005000},{"author":"m1","id":"4B5141010B0B0B0B0B0B0B0B0614070100000000000000000
        000000000000006","kind":"file","moved":null,"n":7,"t":1764500006000},{"author":"m1","id":"4B5141010B0B0B0B0B0B
        0B0B0714070100000000000000000000000000000007","kind":"file","moved":null,"n":8,"t":1764500007000},{"author":"m
        1","id":"4B5141010B0B0B0B0B0B0B0B0814070100000000000000000000000000000008","kind":"file","moved":null,"n":9,"t
        ":1764500008000},{"author":"m1","id":"4B5141010B0B0B0B0B0B0B0B0914070100000000000000000000000000000009","kind"
        :"file","moved":null,"n":10,"t":1764500009000},{"author":"m1","id":"4B5141010B0B0B0B0B0B0B0B0A1407010000000000
        000000000000000000000A","kind":"file","moved":null,"n":11,"t":1764500010000},{"author":"m1","id":"4B5141010B0B
        0B0B0B0B0B0B0B1407010000000000000000000000000000000B","kind":"file","moved":null,"n":12,"t":1764500011000},{"a
        uthor":"m1","id":"4B5141010B0B0B0B0B0B0B0B0C1407010000000000000000000000000000000C","kind":"file","moved":null
        ,"n":13,"t":1764500012000},{"author":"m1","id":"4B5141010B0B0B0B0B0B0B0B0D140701000000000000000000000000000000
        0D","kind":"file","moved":null,"n":14,"t":1764500013000},{"author":"m1","id":"4B5141010B0B0B0B0B0B0B0B0E140701
        0000000000000000000000000000000E","kind":"file","moved":null,"n":15,"t":1764500014000},{"author":"m1","id":"4B
        5141010B0B0B0B0B0B0B0B0F1407010000000000000000000000000000000F","kind":"file","moved":null,"n":16,"t":17645000
        15000},{"author":"m1","id":"4B5141010B0B0B0B0B0B0B0B1014070100000000000000000000000000000010","kind":"file","m
        oved":null,"n":17,"t":1764500016000},{"author":"m1","id":"4B5141010B0B0B0B0B0B0B0B1114070100000000000000000000
        000000000011","kind":"file","moved":null,"n":18,"t":1764500017000},{"author":"m1","id":"4B5141010B0B0B0B0B0B0B
        0B1214070100000000000000000000000000000012","kind":"file","moved":null,"n":19,"t":1764500018000},{"author":"m1
        ","id":"4B5141010B0B0B0B0B0B0B0B1314070100000000000000000000000000000013","kind":"file","moved":null,"n":20,"t
        ":1764500019000},{"author":"m1","id":"4B5141010B0B0B0B0B0B0B0B0514070100000000000000000000000000000005","kind"
        :"file","moved":null,"n":21,"t":1764500025000},{"author":"m1","id":"","kind":"text","n":22,"plain":true,"t":17
        64500021000}]}],"bodies":[{"body":"\ud83d\udcf7 Album: 5 photos","count":5,"videos":0},{"body":"\ud83d\udcf7 A
        lbum: 3 photos, 2 videos","count":5,"videos":2},{"body":"\ud83c\udfac Album: 4 videos","count":4,"videos":4},{
        "body":"\ud83d\udcf7 Album: 1 photo, 1 video","count":2,"videos":1}],"drawn":[{"cells":[[0,0,119,120],[121,0,1
        19,120]],"height":120,"mirrored":false,"n":2,"width":240},{"cells":[[0,0,159,160],[161,0,79,79],[161,81,79,79]
        ],"height":160,"mirrored":false,"n":3,"width":240},{"cells":[[0,0,119,119],[121,0,119,119],[0,121,119,119],[12
        1,121,119,119]],"height":240,"mirrored":false,"n":4,"width":240},{"cells":[[0,0,119,119],[121,0,119,119],[0,12
        1,79,79],[81,121,78,79],[161,121,79,79]],"height":200,"mirrored":false,"n":5,"width":240},{"cells":[[0,0,79,79
        ],[81,0,78,79],[161,0,79,79],[0,81,79,79],[81,81,78,79],[161,81,79,79]],"height":160,"mirrored":false,"n":6,"w
        idth":240},{"cells":[[0,0,119,119],[121,0,119,119],[0,121,119,118],[121,121,119,118],[0,241,79,79],[81,241,78,
        79],[161,241,79,79]],"height":320,"mirrored":false,"n":7,"width":240},{"cells":[[0,0,119,119],[121,0,119,119],
        [0,121,79,78],[81,121,78,78],[161,121,79,78],[0,201,79,79],[81,201,78,79],[161,201,79,79]],"height":280,"mirro
        red":false,"n":8,"width":240},{"cells":[[0,0,79,79],[81,0,78,79],[161,0,79,79],[0,81,79,78],[81,81,78,78],[161
        ,81,79,78],[0,161,79,79],[81,161,78,79],[161,161,79,79]],"height":240,"mirrored":false,"n":9,"width":240},{"ce
        lls":[[0,0,119,119],[121,0,119,119],[0,121,119,118],[121,121,119,118],[0,241,79,78],[81,241,78,78],[161,241,79
        ,78],[0,321,79,79],[81,321,78,79],[161,321,79,79]],"height":400,"mirrored":false,"n":10,"width":240},{"cells":
        [[0,0,79,79],[81,0,78,79],[161,0,79,79],[0,81,59,58],[61,81,58,58],[121,81,58,58],[181,81,59,58],[0,141,59,59]
        ,[61,141,58,59],[121,141,58,59],[181,141,59,59]],"height":200,"mirrored":false,"n":11,"width":240},{"cells":[[
        0,0,59,59],[61,0,58,59],[121,0,58,59],[181,0,59,59],[0,61,59,58],[61,61,58,58],[121,61,58,58],[181,61,59,58],[
        0,121,59,59],[61,121,58,59],[121,121,58,59],[181,121,59,59]],"height":180,"mirrored":false,"n":12,"width":240}
        ,{"cells":[[0,0,79,79],[81,0,78,79],[161,0,79,79],[0,81,79,78],[81,81,78,78],[161,81,79,78],[0,161,79,78],[81,
        161,78,78],[161,161,79,78],[0,241,59,59],[61,241,58,59],[121,241,58,59],[181,241,59,59]],"height":300,"mirrore
        d":false,"n":13,"width":240},{"cells":[[0,0,79,79],[81,0,78,79],[161,0,79,79],[0,81,79,78],[81,81,78,78],[161,
        81,79,78],[0,161,59,58],[61,161,58,58],[121,161,58,58],[181,161,59,58],[0,221,59,59],[61,221,58,59],[121,221,5
        8,59],[181,221,59,59]],"height":280,"mirrored":false,"n":14,"width":240},{"cells":[[0,0,79,79],[81,0,78,79],[1
        61,0,79,79],[0,81,59,58],[61,81,58,58],[121,81,58,58],[181,81,59,58],[0,141,59,58],[61,141,58,58],[121,141,58,
        58],[181,141,59,58],[0,201,59,59],[61,201,58,59],[121,201,58,59],[181,201,59,59]],"height":260,"mirrored":fals
        e,"n":15,"width":240},{"cells":[[0,0,59,59],[61,0,58,59],[121,0,58,59],[181,0,59,59],[0,61,59,58],[61,61,58,58
        ],[121,61,58,58],[181,61,59,58],[0,121,59,58],[61,121,58,58],[121,121,58,58],[181,121,59,58],[0,181,59,59],[61
        ,181,58,59],[121,181,58,59],[181,181,59,59]],"height":240,"mirrored":false,"n":16,"width":240},{"cells":[[0,0,
        79,79],[81,0,78,79],[161,0,79,79],[0,81,79,78],[81,81,78,78],[161,81,79,78],[0,161,79,78],[81,161,78,78],[161,
        161,79,78],[0,241,59,58],[61,241,58,58],[121,241,58,58],[181,241,59,58],[0,301,59,59],[61,301,58,59],[121,301,
        58,59],[181,301,59,59]],"height":360,"mirrored":false,"n":17,"width":240},{"cells":[[0,0,79,79],[81,0,78,79],[
        161,0,79,79],[0,81,79,78],[81,81,78,78],[161,81,79,78],[0,161,59,58],[61,161,58,58],[121,161,58,58],[181,161,5
        9,58],[0,221,59,58],[61,221,58,58],[121,221,58,58],[181,221,59,58],[0,281,59,59],[61,281,58,59],[121,281,58,59
        ],[181,281,59,59]],"height":340,"mirrored":false,"n":18,"width":240},{"cells":[[0,0,79,79],[81,0,78,79],[161,0
        ,79,79],[0,81,59,58],[61,81,58,58],[121,81,58,58],[181,81,59,58],[0,141,59,58],[61,141,58,58],[121,141,58,58],
        [181,141,59,58],[0,201,59,58],[61,201,58,58],[121,201,58,58],[181,201,59,58],[0,261,59,59],[61,261,58,59],[121
        ,261,58,59],[181,261,59,59]],"height":320,"mirrored":false,"n":19,"width":240},{"cells":[[0,0,59,59],[61,0,58,
        59],[121,0,58,59],[181,0,59,59],[0,61,59,58],[61,61,58,58],[121,61,58,58],[181,61,59,58],[0,121,59,58],[61,121
        ,58,58],[121,121,58,58],[181,121,59,58],[0,181,59,58],[61,181,58,58],[121,181,58,58],[181,181,59,58],[0,241,59
        ,59],[61,241,58,59],[121,241,58,59],[181,241,59,59]],"height":300,"mirrored":false,"n":20,"width":240},{"cells
        ":[[0,0,128,129],[130,0,127,129]],"height":129,"mirrored":false,"n":2,"width":257},{"cells":[[0,0,170,171],[17
        2,0,85,85],[172,87,85,84]],"height":171,"mirrored":false,"n":3,"width":257},{"cells":[[0,0,128,128],[130,0,127
        ,128],[0,130,128,127],[130,130,127,127]],"height":257,"mirrored":false,"n":4,"width":257},{"cells":[[0,0,128,1
        28],[130,0,127,128],[0,130,85,84],[87,130,83,84],[172,130,85,84]],"height":214,"mirrored":false,"n":5,"width":
        257},{"cells":[[0,0,85,85],[87,0,83,85],[172,0,85,85],[0,87,85,84],[87,87,83,84],[172,87,85,84]],"height":171,
        "mirrored":false,"n":6,"width":257},{"cells":[[0,0,128,128],[130,0,127,128],[0,130,128,126],[130,130,127,126],
        [0,258,85,85],[87,258,83,85],[172,258,85,85]],"height":343,"mirrored":false,"n":7,"width":257},{"cells":[[0,0,
        128,128],[130,0,127,128],[0,130,85,83],[87,130,83,83],[172,130,85,83],[0,215,85,85],[87,215,83,85],[172,215,85
        ,85]],"height":300,"mirrored":false,"n":8,"width":257},{"cells":[[0,0,85,85],[87,0,83,85],[172,0,85,85],[0,87,
        85,83],[87,87,83,83],[172,87,85,83],[0,172,85,85],[87,172,83,85],[172,172,85,85]],"height":257,"mirrored":fals
        e,"n":9,"width":257},{"cells":[[0,0,128,128],[130,0,127,128],[0,130,128,126],[130,130,127,126],[0,258,85,84],[
        87,258,83,84],[172,258,85,84],[0,344,85,84],[87,344,83,84],[172,344,85,84]],"height":428,"mirrored":false,"n":
        10,"width":257},{"cells":[[0,0,85,85],[87,0,83,85],[172,0,85,85],[0,87,63,62],[65,87,63,62],[130,87,62,62],[19
        4,87,63,62],[0,151,63,63],[65,151,63,63],[130,151,62,63],[194,151,63,63]],"height":214,"mirrored":false,"n":11
        ,"width":257},{"cells":[[0,0,63,63],[65,0,63,63],[130,0,62,63],[194,0,63,63],[0,65,63,63],[65,65,63,63],[130,6
        5,62,63],[194,65,63,63],[0,130,63,63],[65,130,63,63],[130,130,62,63],[194,130,63,63]],"height":193,"mirrored":
        false,"n":12,"width":257},{"cells":[[0,0,85,85],[87,0,83,85],[172,0,85,85],[0,87,85,83],[87,87,83,83],[172,87,
        85,83],[0,172,85,84],[87,172,83,84],[172,172,85,84],[0,258,63,63],[65,258,63,63],[130,258,62,63],[194,258,63,6
        3]],"height":321,"mirrored":false,"n":13,"width":257},{"cells":[[0,0,85,85],[87,0,83,85],[172,0,85,85],[0,87,8
        5,83],[87,87,83,83],[172,87,85,83],[0,172,63,63],[65,172,63,63],[130,172,62,63],[194,172,63,63],[0,237,63,63],
        [65,237,63,63],[130,237,62,63],[194,237,63,63]],"height":300,"mirrored":false,"n":14,"width":257},{"cells":[[0
        ,0,85,85],[87,0,83,85],[172,0,85,85],[0,87,63,62],[65,87,63,62],[130,87,62,62],[194,87,63,62],[0,151,63,62],[6
        5,151,63,62],[130,151,62,62],[194,151,63,62],[0,215,63,63],[65,215,63,63],[130,215,62,63],[194,215,63,63]],"he
        ight":278,"mirrored":false,"n":15,"width":257},{"cells":[[0,0,63,63],[65,0,63,63],[130,0,62,63],[194,0,63,63],
        [0,65,63,63],[65,65,63,63],[130,65,62,63],[194,65,63,63],[0,130,63,62],[65,130,63,62],[130,130,62,62],[194,130
        ,63,62],[0,194,63,63],[65,194,63,63],[130,194,62,63],[194,194,63,63]],"height":257,"mirrored":false,"n":16,"wi
        dth":257},{"cells":[[0,0,85,85],[87,0,83,85],[172,0,85,85],[0,87,85,83],[87,87,83,83],[172,87,85,83],[0,172,85
        ,84],[87,172,83,84],[172,172,85,84],[0,258,63,62],[65,258,63,62],[130,258,62,62],[194,258,63,62],[0,322,63,64]
        ,[65,322,63,64],[130,322,62,64],[194,322,63,64]],"height":386,"mirrored":false,"n":17,"width":257},{"cells":[[
        0,0,85,85],[87,0,83,85],[172,0,85,85],[0,87,85,83],[87,87,83,83],[172,87,85,83],[0,172,63,63],[65,172,63,63],[
        130,172,62,63],[194,172,63,63],[0,237,63,62],[65,237,63,62],[130,237,62,62],[194,237,63,62],[0,301,63,63],[65,
        301,63,63],[130,301,62,63],[194,301,63,63]],"height":364,"mirrored":false,"n":18,"width":257},{"cells":[[0,0,8
        5,85],[87,0,83,85],[172,0,85,85],[0,87,63,62],[65,87,63,62],[130,87,62,62],[194,87,63,62],[0,151,63,62],[65,15
        1,63,62],[130,151,62,62],[194,151,63,62],[0,215,63,62],[65,215,63,62],[130,215,62,62],[194,215,63,62],[0,279,6
        3,64],[65,279,63,64],[130,279,62,64],[194,279,63,64]],"height":343,"mirrored":false,"n":19,"width":257},{"cell
        s":[[0,0,63,63],[65,0,63,63],[130,0,62,63],[194,0,63,63],[0,65,63,63],[65,65,63,63],[130,65,62,63],[194,65,63,
        63],[0,130,63,62],[65,130,63,62],[130,130,62,62],[194,130,63,62],[0,194,63,62],[65,194,63,62],[130,194,62,62],
        [194,194,63,62],[0,258,63,63],[65,258,63,63],[130,258,62,63],[194,258,63,63]],"height":321,"mirrored":false,"n
        ":20,"width":257},{"cells":[[81,0,159,160],[0,0,79,79],[0,81,79,79]],"height":160,"mirrored":true,"n":3,"width
        ":240},{"cells":[[121,0,119,119],[0,0,119,119],[161,121,79,79],[81,121,78,79],[0,121,79,79]],"height":200,"mir
        rored":true,"n":5,"width":240},{"cells":[[161,0,79,79],[81,0,78,79],[0,0,79,79],[161,81,79,78],[81,81,78,78],[
        0,81,79,78],[161,161,79,78],[81,161,78,78],[0,161,79,78],[181,241,59,59],[121,241,58,59],[61,241,58,59],[0,241
        ,59,59]],"height":300,"mirrored":true,"n":13,"width":240},{"cells":[[87,0,170,171],[0,0,85,85],[0,87,85,84]],"
        height":171,"mirrored":true,"n":3,"width":257},{"cells":[[130,0,127,128],[0,0,128,128],[172,130,85,84],[87,130
        ,83,84],[0,130,85,84]],"height":214,"mirrored":true,"n":5,"width":257},{"cells":[[172,0,85,85],[87,0,83,85],[0
        ,0,85,85],[172,87,85,83],[87,87,83,83],[0,87,85,83],[172,172,85,84],[87,172,83,84],[0,172,85,84],[194,258,63,6
        3],[130,258,62,63],[65,258,63,63],[0,258,63,63]],"height":321,"mirrored":true,"n":13,"width":257},{"cells":[[0
        ,0,119,119],[121,0,118,119],[241,0,118,119],[361,0,119,119],[0,121,119,118],[121,121,118,118],[241,121,118,118
        ],[361,121,119,118],[0,241,119,118],[121,241,118,118],[241,241,118,118],[361,241,119,118],[0,361,119,118],[121
        ,361,118,118],[241,361,118,118],[361,361,119,118],[0,481,119,119],[121,481,118,119],[241,481,118,119],[361,481
        ,119,119]],"height":600,"mirrored":false,"n":20,"width":480}],"grids":{"10":{"canvas":[600,1000],"cells":[[0,0
        ,300,300],[300,0,300,300],[0,300,300,300],[300,300,300,300],[0,600,200,200],[200,600,200,200],[400,600,200,200
        ],[0,800,200,200],[200,800,200,200],[400,800,200,200]]},"11":{"canvas":[600,500],"cells":[[0,0,200,200],[200,0
        ,200,200],[400,0,200,200],[0,200,150,150],[150,200,150,150],[300,200,150,150],[450,200,150,150],[0,350,150,150
        ],[150,350,150,150],[300,350,150,150],[450,350,150,150]]},"12":{"canvas":[600,450],"cells":[[0,0,150,150],[150
        ,0,150,150],[300,0,150,150],[450,0,150,150],[0,150,150,150],[150,150,150,150],[300,150,150,150],[450,150,150,1
        50],[0,300,150,150],[150,300,150,150],[300,300,150,150],[450,300,150,150]]},"13":{"canvas":[600,750],"cells":[
        [0,0,200,200],[200,0,200,200],[400,0,200,200],[0,200,200,200],[200,200,200,200],[400,200,200,200],[0,400,200,2
        00],[200,400,200,200],[400,400,200,200],[0,600,150,150],[150,600,150,150],[300,600,150,150],[450,600,150,150]]
        },"14":{"canvas":[600,700],"cells":[[0,0,200,200],[200,0,200,200],[400,0,200,200],[0,200,200,200],[200,200,200
        ,200],[400,200,200,200],[0,400,150,150],[150,400,150,150],[300,400,150,150],[450,400,150,150],[0,550,150,150],
        [150,550,150,150],[300,550,150,150],[450,550,150,150]]},"15":{"canvas":[600,650],"cells":[[0,0,200,200],[200,0
        ,200,200],[400,0,200,200],[0,200,150,150],[150,200,150,150],[300,200,150,150],[450,200,150,150],[0,350,150,150
        ],[150,350,150,150],[300,350,150,150],[450,350,150,150],[0,500,150,150],[150,500,150,150],[300,500,150,150],[4
        50,500,150,150]]},"16":{"canvas":[600,600],"cells":[[0,0,150,150],[150,0,150,150],[300,0,150,150],[450,0,150,1
        50],[0,150,150,150],[150,150,150,150],[300,150,150,150],[450,150,150,150],[0,300,150,150],[150,300,150,150],[3
        00,300,150,150],[450,300,150,150],[0,450,150,150],[150,450,150,150],[300,450,150,150],[450,450,150,150]]},"17"
        :{"canvas":[600,900],"cells":[[0,0,200,200],[200,0,200,200],[400,0,200,200],[0,200,200,200],[200,200,200,200],
        [400,200,200,200],[0,400,200,200],[200,400,200,200],[400,400,200,200],[0,600,150,150],[150,600,150,150],[300,6
        00,150,150],[450,600,150,150],[0,750,150,150],[150,750,150,150],[300,750,150,150],[450,750,150,150]]},"18":{"c
        anvas":[600,850],"cells":[[0,0,200,200],[200,0,200,200],[400,0,200,200],[0,200,200,200],[200,200,200,200],[400
        ,200,200,200],[0,400,150,150],[150,400,150,150],[300,400,150,150],[450,400,150,150],[0,550,150,150],[150,550,1
        50,150],[300,550,150,150],[450,550,150,150],[0,700,150,150],[150,700,150,150],[300,700,150,150],[450,700,150,1
        50]]},"19":{"canvas":[600,800],"cells":[[0,0,200,200],[200,0,200,200],[400,0,200,200],[0,200,150,150],[150,200
        ,150,150],[300,200,150,150],[450,200,150,150],[0,350,150,150],[150,350,150,150],[300,350,150,150],[450,350,150
        ,150],[0,500,150,150],[150,500,150,150],[300,500,150,150],[450,500,150,150],[0,650,150,150],[150,650,150,150],
        [300,650,150,150],[450,650,150,150]]},"2":{"canvas":[600,300],"cells":[[0,0,300,300],[300,0,300,300]]},"20":{"
        canvas":[600,750],"cells":[[0,0,150,150],[150,0,150,150],[300,0,150,150],[450,0,150,150],[0,150,150,150],[150,
        150,150,150],[300,150,150,150],[450,150,150,150],[0,300,150,150],[150,300,150,150],[300,300,150,150],[450,300,
        150,150],[0,450,150,150],[150,450,150,150],[300,450,150,150],[450,450,150,150],[0,600,150,150],[150,600,150,15
        0],[300,600,150,150],[450,600,150,150]]},"3":{"canvas":[600,400],"cells":[[0,0,400,400],[400,0,200,200],[400,2
        00,200,200]]},"4":{"canvas":[600,600],"cells":[[0,0,300,300],[300,0,300,300],[0,300,300,300],[300,300,300,300]
        ]},"5":{"canvas":[600,500],"cells":[[0,0,300,300],[300,0,300,300],[0,300,200,200],[200,300,200,200],[400,300,2
        00,200]]},"6":{"canvas":[600,400],"cells":[[0,0,200,200],[200,0,200,200],[400,0,200,200],[0,200,200,200],[200,
        200,200,200],[400,200,200,200]]},"7":{"canvas":[600,800],"cells":[[0,0,300,300],[300,0,300,300],[0,300,300,300
        ],[300,300,300,300],[0,600,200,200],[200,600,200,200],[400,600,200,200]]},"8":{"canvas":[600,700],"cells":[[0,
        0,300,300],[300,0,300,300],[0,300,200,200],[200,300,200,200],[400,300,200,200],[0,500,200,200],[200,500,200,20
        0],[400,500,200,200]]},"9":{"canvas":[600,600],"cells":[[0,0,200,200],[200,0,200,200],[400,0,200,200],[0,200,2
        00,200],[200,200,200,200],[400,200,200,200],[0,400,200,200],[200,400,200,200],[400,400,200,200]]}},"names":[{"
        names":["a.jpg","a.jpg","a.jpg"],"sent":["a.jpg","a_2.jpg","a_3.jpg"]},{"names":["a.jpg","a_2.jpg","a.jpg"],"s
        ent":["a.jpg","a_2.jpg","a_3.jpg"]},{"names":["IMG.JPG","img.jpg"],"sent":["IMG.JPG","img_2.jpg"]},{"names":["
        video","video"],"sent":["video","video_2"]},{"names":[".photo",".photo"],"sent":[".photo",".photo_2"]},{"names
        ":["a.b.jpg","a.b.jpg"],"sent":["a.b.jpg","a.b_2.jpg"]},{"names":["1.jpg","2.mp4"],"sent":["1.jpg","2.mp4"]}],
        "shaped":[{"canvas":[600,400],"cells":[[0,0,300,400],[300,0,300,400]],"name":"two-portraits","shapes":[750,750
        ]},{"canvas":[600,288],"cells":[[0,0,384,288],[384,0,216,288]],"name":"landscape-portrait","shapes":[1333,750]
        },{"canvas":[600,240],"cells":[[0,0,480,240],[480,0,120,240]],"name":"both-ends-held","shapes":[2000,500]},{"c
        anvas":[600,825],"cells":[[0,0,600,600],[0,600,300,225],[300,600,300,225]],"name":"three-portrait-first","shap
        es":[563,1333,1333]},{"canvas":[600,737],"cells":[[0,0,600,337],[0,337,300,400],[300,337,300,400]],"name":"thr
        ee-landscape-first","shapes":[1778,750,750]},{"canvas":[600,468],"cells":[[0,0,384,288],[384,0,216,288],[0,288
        ,319,180],[319,288,101,180],[420,288,180,180]],"name":"five-mixed","shapes":[1333,750,1778,563,1000]},{"canvas
        ":[600,919],"cells":[[0,0,384,288],[384,0,216,288],[0,288,456,256],[456,288,144,256],[0,544,195,195],[195,544,
        259,195],[454,544,146,195],[0,739,319,180],[319,739,101,180],[420,739,180,180]],"name":"ten-mixed","shapes":[1
        333,750,1778,563,1000,1333,750,1778,563,1000]},{"canvas":[600,699],"cells":[[0,0,181,136],[181,0,102,136],[283
        ,0,241,136],[524,0,76,136],[0,136,123,123],[123,136,165,123],[288,136,93,123],[381,136,219,123],[0,259,93,165]
        ,[93,259,164,165],[257,259,220,165],[477,259,123,165],[0,424,228,128],[228,424,73,128],[301,424,128,128],[429,
        424,171,128],[0,552,110,147],[110,552,261,147],[371,552,82,147],[453,552,147,147]],"name":"twenty-mixed","shap
        es":[1333,750,1778,563,1000,1333,750,1778,563,1000,1333,750,1778,563,1000,1333,750,1778,563,1000]},{"canvas":[
        600,468],"cells":[[0,0,384,288],[384,0,216,288],[0,288,319,180],[319,288,101,180],[420,288,180,180]],"drawn":[
        [87,0,153,114],[0,0,85,114],[113,116,127,71],[73,116,38,71],[0,116,71,71]],"height":187,"mirrored":true,"name"
        :"five-mixed-drawn-mirrored","shapes":[1333,750,1778,563,1000],"width":240}],"shapes":[{"height":3024,"name":"
        photo-4-3","q":1333,"width":4032},{"height":4032,"name":"photo-3-4","q":750,"width":3024},{"height":1080,"name
        ":"video-16-9","q":1778,"width":1920},{"height":1920,"name":"video-9-16","q":563,"width":1080},{"height":1000,
        "name":"held-wide","q":2000,"width":3000},{"height":3000,"name":"held-tall","q":500,"width":1000},{"height":20
        00,"name":"half-up","q":1001,"width":2001}],"tags":[{"hex":"4B514101010203040506070800030101A0A1A2A3A4A5A6A7A8
        A9AAABACADAEAF","name":"item-first","read":{"album":"0102030405060708","caption":true,"count":3,"index":0,"vid
        eos":1},"where":"file"},{"hex":"4B514101010203040506070802030101B0B1B2B3B4B5B6B7B8B9BABBBCBDBEBF","name":"item
        -last","read":{"album":"0102030405060708","caption":true,"count":3,"index":2,"videos":1},"where":"file"},{"hex
        ":"4B5141010102030405060708FF030101C0C1C2C3C4C5C6C7C8C9CACBCCCDCECF","name":"caption","read":{"album":"0102030
        405060708","caption":true,"count":3,"index":null,"videos":1},"where":"text"},{"hex":"4B51410101020304050607080
        0030181A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","name":"flags-unknown-bits","read":{"album":"0102030405060708","capti
        on":true,"count":3,"index":0,"videos":1},"where":"file"},{"hex":"4B514101FFFFFFFFFFFFFFFF090A0A000000000000000
        0000000000000000000","name":"count-ten","read":{"album":"ffffffffffffffff","caption":false,"count":10,"index":
        9,"videos":10},"where":"file"},{"hex":"4b514101010203040506070800030101a0a1a2a3a4a5a6a7a8a9aaabacadaeaf","name
        ":"lowercase","read":{"album":"0102030405060708","caption":true,"count":3,"index":0,"videos":1},"where":"file"
        },{"hex":"4B514101010203040506070803030101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","name":"index-equals-count","read"
        :null,"where":"file"},{"hex":"4B514101010203040506070800010001A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","name":"count-
        one","read":null,"where":"file"},{"hex":"4B51410120202020202020201314070100000000000000000000000000000000","na
        me":"count-twenty","read":{"album":"2020202020202020","caption":true,"count":20,"index":19,"videos":7},"where"
        :"file"},{"hex":"4B5141010102030405060708000B0101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","name":"count-eleven","read
        ":{"album":"0102030405060708","caption":true,"count":11,"index":0,"videos":1},"where":"file"},{"hex":"4B514101
        010203040506070800150101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","name":"count-twenty-one","read":null,"where":"file"
        },{"hex":"4B514101010203040506070800030401A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","name":"videos-over-count","read":
        null,"where":"file"},{"hex":"4B514101000000000000000000030101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","name":"zero-al
        bum","read":null,"where":"file"},{"hex":"4B514102010203040506070800030101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","na
        me":"version-two","read":null,"where":"file"},{"hex":"4B5141010102030405060708FF030101C0C1C2C3C4C5C6C7C8C9CACB
        CCCDCECF","name":"caption-on-a-file","read":null,"where":"file"},{"hex":"4B514101010203040506070800030101A0A1A
        2A3A4A5A6A7A8A9AAABACADAEAF","name":"item-on-a-text","read":null,"where":"text"},{"hex":"5A5A5A5A5A5A5A5A5A5A5
        A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A","name":"random","read":null,"where":"file"},{"hex":"4B51410101020
        3040506070800030101A0A1A2A3A4A5A6A7A8A9AAABACADAE","name":"short","read":null,"where":"file"}]}
        """#.replacingOccurrences(of: "\n", with: "")

    /// `python3 media_album_vectors.py --json-phone`, compute_phone() as phone_digest() writes it (sorted keys, no
    /// spaces, ASCII), cut into lines here; the lines join with nothing between them.
    static let phoneCanonical: String = #"""
        {"drawn":[{"cells":[[0,0,118,120],[121,0,119,120]],"height":120,"mirrored":false,"n":2,"width":240},{"cells":[
        [0,0,158,160],[161,0,79,78],[161,81,79,79]],"height":160,"mirrored":false,"n":3,"width":240},{"cells":[[0,0,11
        8,118],[121,0,119,118],[0,121,118,119],[121,121,119,119]],"height":240,"mirrored":false,"n":4,"width":240},{"c
        ells":[[0,0,118,118],[121,0,119,118],[0,121,78,79],[81,121,77,79],[161,121,79,79]],"height":200,"mirrored":fal
        se,"n":5,"width":240},{"cells":[[0,0,78,78],[81,0,77,78],[161,0,79,78],[0,81,78,79],[81,81,77,79],[161,81,79,7
        9]],"height":160,"mirrored":false,"n":6,"width":240},{"cells":[[0,0,118,118],[121,0,119,118],[0,121,118,117],[
        121,121,119,117],[0,241,78,79],[81,241,77,79],[161,241,79,79]],"height":320,"mirrored":false,"n":7,"width":240
        },{"cells":[[0,0,118,118],[121,0,119,118],[0,121,78,77],[81,121,77,77],[161,121,79,77],[0,201,78,79],[81,201,7
        7,79],[161,201,79,79]],"height":280,"mirrored":false,"n":8,"width":240},{"cells":[[0,0,78,78],[81,0,77,78],[16
        1,0,79,78],[0,81,78,77],[81,81,77,77],[161,81,79,77],[0,161,78,79],[81,161,77,79],[161,161,79,79]],"height":24
        0,"mirrored":false,"n":9,"width":240},{"cells":[[0,0,118,118],[121,0,119,118],[0,121,118,117],[121,121,119,117
        ],[0,241,78,77],[81,241,77,77],[161,241,79,77],[0,321,78,79],[81,321,77,79],[161,321,79,79]],"height":400,"mir
        rored":false,"n":10,"width":240},{"cells":[[0,0,78,78],[81,0,77,78],[161,0,79,78],[0,81,58,57],[61,81,57,57],[
        121,81,57,57],[181,81,59,57],[0,141,58,59],[61,141,57,59],[121,141,57,59],[181,141,59,59]],"height":200,"mirro
        red":false,"n":11,"width":240},{"cells":[[0,0,58,58],[61,0,57,58],[121,0,57,58],[181,0,59,58],[0,61,58,57],[61
        ,61,57,57],[121,61,57,57],[181,61,59,57],[0,121,58,59],[61,121,57,59],[121,121,57,59],[181,121,59,59]],"height
        ":180,"mirrored":false,"n":12,"width":240},{"cells":[[0,0,78,78],[81,0,77,78],[161,0,79,78],[0,81,78,77],[81,8
        1,77,77],[161,81,79,77],[0,161,78,77],[81,161,77,77],[161,161,79,77],[0,241,58,59],[61,241,57,59],[121,241,57,
        59],[181,241,59,59]],"height":300,"mirrored":false,"n":13,"width":240},{"cells":[[0,0,78,78],[81,0,77,78],[161
        ,0,79,78],[0,81,78,77],[81,81,77,77],[161,81,79,77],[0,161,58,57],[61,161,57,57],[121,161,57,57],[181,161,59,5
        7],[0,221,58,59],[61,221,57,59],[121,221,57,59],[181,221,59,59]],"height":280,"mirrored":false,"n":14,"width":
        240},{"cells":[[0,0,78,78],[81,0,77,78],[161,0,79,78],[0,81,58,57],[61,81,57,57],[121,81,57,57],[181,81,59,57]
        ,[0,141,58,57],[61,141,57,57],[121,141,57,57],[181,141,59,57],[0,201,58,59],[61,201,57,59],[121,201,57,59],[18
        1,201,59,59]],"height":260,"mirrored":false,"n":15,"width":240},{"cells":[[0,0,58,58],[61,0,57,58],[121,0,57,5
        8],[181,0,59,58],[0,61,58,57],[61,61,57,57],[121,61,57,57],[181,61,59,57],[0,121,58,57],[61,121,57,57],[121,12
        1,57,57],[181,121,59,57],[0,181,58,59],[61,181,57,59],[121,181,57,59],[181,181,59,59]],"height":240,"mirrored"
        :false,"n":16,"width":240},{"cells":[[0,0,78,78],[81,0,77,78],[161,0,79,78],[0,81,78,77],[81,81,77,77],[161,81
        ,79,77],[0,161,78,77],[81,161,77,77],[161,161,79,77],[0,241,58,57],[61,241,57,57],[121,241,57,57],[181,241,59,
        57],[0,301,58,59],[61,301,57,59],[121,301,57,59],[181,301,59,59]],"height":360,"mirrored":false,"n":17,"width"
        :240},{"cells":[[0,0,78,78],[81,0,77,78],[161,0,79,78],[0,81,78,77],[81,81,77,77],[161,81,79,77],[0,161,58,57]
        ,[61,161,57,57],[121,161,57,57],[181,161,59,57],[0,221,58,57],[61,221,57,57],[121,221,57,57],[181,221,59,57],[
        0,281,58,59],[61,281,57,59],[121,281,57,59],[181,281,59,59]],"height":340,"mirrored":false,"n":18,"width":240}
        ,{"cells":[[0,0,78,78],[81,0,77,78],[161,0,79,78],[0,81,58,57],[61,81,57,57],[121,81,57,57],[181,81,59,57],[0,
        141,58,57],[61,141,57,57],[121,141,57,57],[181,141,59,57],[0,201,58,57],[61,201,57,57],[121,201,57,57],[181,20
        1,59,57],[0,261,58,59],[61,261,57,59],[121,261,57,59],[181,261,59,59]],"height":320,"mirrored":false,"n":19,"w
        idth":240},{"cells":[[0,0,58,58],[61,0,57,58],[121,0,57,58],[181,0,59,58],[0,61,58,57],[61,61,57,57],[121,61,5
        7,57],[181,61,59,57],[0,121,58,57],[61,121,57,57],[121,121,57,57],[181,121,59,57],[0,181,58,57],[61,181,57,57]
        ,[121,181,57,57],[181,181,59,57],[0,241,58,59],[61,241,57,59],[121,241,57,59],[181,241,59,59]],"height":300,"m
        irrored":false,"n":20,"width":240},{"cells":[[0,0,127,129],[130,0,127,129]],"height":129,"mirrored":false,"n":
        2,"width":257},{"cells":[[0,0,169,171],[172,0,85,84],[172,87,85,84]],"height":171,"mirrored":false,"n":3,"widt
        h":257},{"cells":[[0,0,127,127],[130,0,127,127],[0,130,127,127],[130,130,127,127]],"height":257,"mirrored":fal
        se,"n":4,"width":257},{"cells":[[0,0,127,127],[130,0,127,127],[0,130,84,84],[87,130,82,84],[172,130,85,84]],"h
        eight":214,"mirrored":false,"n":5,"width":257},{"cells":[[0,0,84,84],[87,0,82,84],[172,0,85,84],[0,87,84,84],[
        87,87,82,84],[172,87,85,84]],"height":171,"mirrored":false,"n":6,"width":257},{"cells":[[0,0,127,127],[130,0,1
        27,127],[0,130,127,125],[130,130,127,125],[0,258,84,85],[87,258,82,85],[172,258,85,85]],"height":343,"mirrored
        ":false,"n":7,"width":257},{"cells":[[0,0,127,127],[130,0,127,127],[0,130,84,82],[87,130,82,82],[172,130,85,82
        ],[0,215,84,85],[87,215,82,85],[172,215,85,85]],"height":300,"mirrored":false,"n":8,"width":257},{"cells":[[0,
        0,84,84],[87,0,82,84],[172,0,85,84],[0,87,84,82],[87,87,82,82],[172,87,85,82],[0,172,84,85],[87,172,82,85],[17
        2,172,85,85]],"height":257,"mirrored":false,"n":9,"width":257},{"cells":[[0,0,127,127],[130,0,127,127],[0,130,
        127,125],[130,130,127,125],[0,258,84,83],[87,258,82,83],[172,258,85,83],[0,344,84,84],[87,344,82,84],[172,344,
        85,84]],"height":428,"mirrored":false,"n":10,"width":257},{"cells":[[0,0,84,84],[87,0,82,84],[172,0,85,84],[0,
        87,62,61],[65,87,62,61],[130,87,61,61],[194,87,63,61],[0,151,62,63],[65,151,62,63],[130,151,61,63],[194,151,63
        ,63]],"height":214,"mirrored":false,"n":11,"width":257},{"cells":[[0,0,62,62],[65,0,62,62],[130,0,61,62],[194,
        0,63,62],[0,65,62,62],[65,65,62,62],[130,65,61,62],[194,65,63,62],[0,130,62,63],[65,130,62,63],[130,130,61,63]
        ,[194,130,63,63]],"height":193,"mirrored":false,"n":12,"width":257},{"cells":[[0,0,84,84],[87,0,82,84],[172,0,
        85,84],[0,87,84,82],[87,87,82,82],[172,87,85,82],[0,172,84,83],[87,172,82,83],[172,172,85,83],[0,258,62,63],[6
        5,258,62,63],[130,258,61,63],[194,258,63,63]],"height":321,"mirrored":false,"n":13,"width":257},{"cells":[[0,0
        ,84,84],[87,0,82,84],[172,0,85,84],[0,87,84,82],[87,87,82,82],[172,87,85,82],[0,172,62,62],[65,172,62,62],[130
        ,172,61,62],[194,172,63,62],[0,237,62,63],[65,237,62,63],[130,237,61,63],[194,237,63,63]],"height":300,"mirror
        ed":false,"n":14,"width":257},{"cells":[[0,0,84,84],[87,0,82,84],[172,0,85,84],[0,87,62,61],[65,87,62,61],[130
        ,87,61,61],[194,87,63,61],[0,151,62,61],[65,151,62,61],[130,151,61,61],[194,151,63,61],[0,215,62,63],[65,215,6
        2,63],[130,215,61,63],[194,215,63,63]],"height":278,"mirrored":false,"n":15,"width":257},{"cells":[[0,0,62,62]
        ,[65,0,62,62],[130,0,61,62],[194,0,63,62],[0,65,62,62],[65,65,62,62],[130,65,61,62],[194,65,63,62],[0,130,62,6
        1],[65,130,62,61],[130,130,61,61],[194,130,63,61],[0,194,62,63],[65,194,62,63],[130,194,61,63],[194,194,63,63]
        ],"height":257,"mirrored":false,"n":16,"width":257},{"cells":[[0,0,84,84],[87,0,82,84],[172,0,85,84],[0,87,84,
        82],[87,87,82,82],[172,87,85,82],[0,172,84,83],[87,172,82,83],[172,172,85,83],[0,258,62,61],[65,258,62,61],[13
        0,258,61,61],[194,258,63,61],[0,322,62,64],[65,322,62,64],[130,322,61,64],[194,322,63,64]],"height":386,"mirro
        red":false,"n":17,"width":257},{"cells":[[0,0,84,84],[87,0,82,84],[172,0,85,84],[0,87,84,82],[87,87,82,82],[17
        2,87,85,82],[0,172,62,62],[65,172,62,62],[130,172,61,62],[194,172,63,62],[0,237,62,61],[65,237,62,61],[130,237
        ,61,61],[194,237,63,61],[0,301,62,63],[65,301,62,63],[130,301,61,63],[194,301,63,63]],"height":364,"mirrored":
        false,"n":18,"width":257},{"cells":[[0,0,84,84],[87,0,82,84],[172,0,85,84],[0,87,62,61],[65,87,62,61],[130,87,
        61,61],[194,87,63,61],[0,151,62,61],[65,151,62,61],[130,151,61,61],[194,151,63,61],[0,215,62,61],[65,215,62,61
        ],[130,215,61,61],[194,215,63,61],[0,279,62,64],[65,279,62,64],[130,279,61,64],[194,279,63,64]],"height":343,"
        mirrored":false,"n":19,"width":257},{"cells":[[0,0,62,62],[65,0,62,62],[130,0,61,62],[194,0,63,62],[0,65,62,62
        ],[65,65,62,62],[130,65,61,62],[194,65,63,62],[0,130,62,61],[65,130,62,61],[130,130,61,61],[194,130,63,61],[0,
        194,62,61],[65,194,62,61],[130,194,61,61],[194,194,63,61],[0,258,62,63],[65,258,62,63],[130,258,61,63],[194,25
        8,63,63]],"height":321,"mirrored":false,"n":20,"width":257},{"cells":[[82,0,158,160],[0,0,79,78],[0,81,79,79]]
        ,"height":160,"mirrored":true,"n":3,"width":240},{"cells":[[122,0,118,118],[0,0,119,118],[162,121,78,79],[82,1
        21,77,79],[0,121,79,79]],"height":200,"mirrored":true,"n":5,"width":240},{"cells":[[162,0,78,78],[82,0,77,78],
        [0,0,79,78],[162,81,78,77],[82,81,77,77],[0,81,79,77],[162,161,78,77],[82,161,77,77],[0,161,79,77],[182,241,58
        ,59],[122,241,57,59],[62,241,57,59],[0,241,59,59]],"height":300,"mirrored":true,"n":13,"width":240},{"cells":[
        [88,0,169,171],[0,0,85,84],[0,87,85,84]],"height":171,"mirrored":true,"n":3,"width":257},{"cells":[[131,0,126,
        127],[0,0,128,127],[173,130,84,84],[88,130,82,84],[0,130,85,84]],"height":214,"mirrored":true,"n":5,"width":25
        7},{"cells":[[173,0,84,84],[88,0,82,84],[0,0,85,84],[173,87,84,82],[88,87,82,82],[0,87,85,82],[173,172,84,83],
        [88,172,82,83],[0,172,85,83],[195,258,62,63],[131,258,61,63],[66,258,62,63],[0,258,63,63]],"height":321,"mirro
        red":true,"n":13,"width":257}],"gap":{"lead":1,"trail":2},"shaped":[{"drawn":[[0,0,152,113],[155,0,85,113],[0,
        116,126,71],[129,116,37,71],[169,116,71,71]],"height":187,"mirrored":false,"name":"five-mixed-drawn","shapes":
        [1333,750,1778,563,1000],"width":240},{"drawn":[[88,0,152,113],[0,0,85,113],[114,116,126,71],[74,116,37,71],[0
        ,116,71,71]],"height":187,"mirrored":true,"name":"five-mixed-drawn-mirrored","shapes":[1333,750,1778,563,1000]
        ,"width":240}]}
        """#.replacingOccurrences(of: "\n", with: "")
}
