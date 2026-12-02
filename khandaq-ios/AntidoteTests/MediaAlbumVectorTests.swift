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
    static let frozenDigest = "28e3c021e19856c323ac460e938a6c5b3c751fc9c679a80932af1e9a17465839"

    func testTheVectorsAreTheFrozenOnes() {
        let digest = SHA256.hash(data: Data(Self.canonical.utf8)).map { String(format: "%02x", $0) }.joined()
        XCTAssertEqual(digest, Self.frozenDigest, "the vectors here are not those media_album_vectors.py froze")
    }

    func testTags() throws {
        let tags = try XCTUnwrap(try vectors()["tags"] as? [[String: Any]])
        XCTAssertEqual(tags.count, 16)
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
        XCTAssertEqual(grids.count, 9)
        for n in MediaAlbum.minCount...MediaAlbum.maxCount {
            let vector = try XCTUnwrap(grids[String(n)])
            let grid = MediaAlbum.gridCells(n)
            XCTAssertEqual(grid.cells.map { [$0.x, $0.y, $0.w, $0.h] }, vector["cells"] as? [[Int]], "the grid of \(n)")
            XCTAssertEqual([MediaAlbum.canvasWidth, grid.height], vector["canvas"] as? [Int], "the canvas of \(n)")
        }
    }

    func testTheGridsDrawnAndMirrored() throws {
        let drawn = try XCTUnwrap(try vectors()["drawn"] as? [[String: Any]])
        XCTAssertEqual(drawn.count, 22)
        for vector in drawn {
            let n = try XCTUnwrap(vector["n"] as? Int)
            let width = try XCTUnwrap(vector["width"] as? Int)
            let mirrored = try XCTUnwrap(vector["mirrored"] as? Bool)
            let grid = MediaAlbum.drawnCells(n, width: width, mirrored: mirrored)
            let what = "n=\(n) W=\(width)\(mirrored ? " mirrored" : "")"
            XCTAssertEqual(grid.cells.map { [$0.x, $0.y, $0.w, $0.h] }, vector["cells"] as? [[Int]], what)
            XCTAssertEqual(grid.height, vector["height"] as? Int, what)
        }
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
        XCTAssertEqual(scenarios.count, 17)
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
        000000001","kind":"file","moved":null,"n":3,"t":1764500000300}]}],"bodies":[{"body":"\ud83d\udcf7 Album: 5 pho
        tos","count":5,"videos":0},{"body":"\ud83d\udcf7 Album: 3 photos, 2 videos","count":5,"videos":2},{"body":"\ud
        83c\udfac Album: 4 videos","count":4,"videos":4},{"body":"\ud83d\udcf7 Album: 1 photo, 1 video","count":2,"vid
        eos":1}],"drawn":[{"cells":[[0,0,119,120],[121,0,119,120]],"height":120,"mirrored":false,"n":2,"width":240},{"
        cells":[[0,0,159,160],[161,0,79,79],[161,81,79,79]],"height":160,"mirrored":false,"n":3,"width":240},{"cells":
        [[0,0,119,119],[121,0,119,119],[0,121,119,119],[121,121,119,119]],"height":240,"mirrored":false,"n":4,"width":
        240},{"cells":[[0,0,119,119],[121,0,119,119],[0,121,79,79],[81,121,78,79],[161,121,79,79]],"height":200,"mirro
        red":false,"n":5,"width":240},{"cells":[[0,0,79,79],[81,0,78,79],[161,0,79,79],[0,81,79,79],[81,81,78,79],[161
        ,81,79,79]],"height":160,"mirrored":false,"n":6,"width":240},{"cells":[[0,0,119,119],[121,0,119,119],[0,121,11
        9,118],[121,121,119,118],[0,241,79,79],[81,241,78,79],[161,241,79,79]],"height":320,"mirrored":false,"n":7,"wi
        dth":240},{"cells":[[0,0,119,119],[121,0,119,119],[0,121,79,78],[81,121,78,78],[161,121,79,78],[0,201,79,79],[
        81,201,78,79],[161,201,79,79]],"height":280,"mirrored":false,"n":8,"width":240},{"cells":[[0,0,79,79],[81,0,78
        ,79],[161,0,79,79],[0,81,79,78],[81,81,78,78],[161,81,79,78],[0,161,79,79],[81,161,78,79],[161,161,79,79]],"he
        ight":240,"mirrored":false,"n":9,"width":240},{"cells":[[0,0,119,119],[121,0,119,119],[0,121,119,118],[121,121
        ,119,118],[0,241,79,78],[81,241,78,78],[161,241,79,78],[0,321,79,79],[81,321,78,79],[161,321,79,79]],"height":
        400,"mirrored":false,"n":10,"width":240},{"cells":[[0,0,128,129],[130,0,127,129]],"height":129,"mirrored":fals
        e,"n":2,"width":257},{"cells":[[0,0,170,171],[172,0,85,85],[172,87,85,84]],"height":171,"mirrored":false,"n":3
        ,"width":257},{"cells":[[0,0,128,128],[130,0,127,128],[0,130,128,127],[130,130,127,127]],"height":257,"mirrore
        d":false,"n":4,"width":257},{"cells":[[0,0,128,128],[130,0,127,128],[0,130,85,84],[87,130,83,84],[172,130,85,8
        4]],"height":214,"mirrored":false,"n":5,"width":257},{"cells":[[0,0,85,85],[87,0,83,85],[172,0,85,85],[0,87,85
        ,84],[87,87,83,84],[172,87,85,84]],"height":171,"mirrored":false,"n":6,"width":257},{"cells":[[0,0,128,128],[1
        30,0,127,128],[0,130,128,126],[130,130,127,126],[0,258,85,85],[87,258,83,85],[172,258,85,85]],"height":343,"mi
        rrored":false,"n":7,"width":257},{"cells":[[0,0,128,128],[130,0,127,128],[0,130,85,83],[87,130,83,83],[172,130
        ,85,83],[0,215,85,85],[87,215,83,85],[172,215,85,85]],"height":300,"mirrored":false,"n":8,"width":257},{"cells
        ":[[0,0,85,85],[87,0,83,85],[172,0,85,85],[0,87,85,83],[87,87,83,83],[172,87,85,83],[0,172,85,85],[87,172,83,8
        5],[172,172,85,85]],"height":257,"mirrored":false,"n":9,"width":257},{"cells":[[0,0,128,128],[130,0,127,128],[
        0,130,128,126],[130,130,127,126],[0,258,85,84],[87,258,83,84],[172,258,85,84],[0,344,85,84],[87,344,83,84],[17
        2,344,85,84]],"height":428,"mirrored":false,"n":10,"width":257},{"cells":[[81,0,159,160],[0,0,79,79],[0,81,79,
        79]],"height":160,"mirrored":true,"n":3,"width":240},{"cells":[[121,0,119,119],[0,0,119,119],[161,121,79,79],[
        81,121,78,79],[0,121,79,79]],"height":200,"mirrored":true,"n":5,"width":240},{"cells":[[87,0,170,171],[0,0,85,
        85],[0,87,85,84]],"height":171,"mirrored":true,"n":3,"width":257},{"cells":[[130,0,127,128],[0,0,128,128],[172
        ,130,85,84],[87,130,83,84],[0,130,85,84]],"height":214,"mirrored":true,"n":5,"width":257}],"grids":{"10":{"can
        vas":[600,1000],"cells":[[0,0,300,300],[300,0,300,300],[0,300,300,300],[300,300,300,300],[0,600,200,200],[200,
        600,200,200],[400,600,200,200],[0,800,200,200],[200,800,200,200],[400,800,200,200]]},"2":{"canvas":[600,300],"
        cells":[[0,0,300,300],[300,0,300,300]]},"3":{"canvas":[600,400],"cells":[[0,0,400,400],[400,0,200,200],[400,20
        0,200,200]]},"4":{"canvas":[600,600],"cells":[[0,0,300,300],[300,0,300,300],[0,300,300,300],[300,300,300,300]]
        },"5":{"canvas":[600,500],"cells":[[0,0,300,300],[300,0,300,300],[0,300,200,200],[200,300,200,200],[400,300,20
        0,200]]},"6":{"canvas":[600,400],"cells":[[0,0,200,200],[200,0,200,200],[400,0,200,200],[0,200,200,200],[200,2
        00,200,200],[400,200,200,200]]},"7":{"canvas":[600,800],"cells":[[0,0,300,300],[300,0,300,300],[0,300,300,300]
        ,[300,300,300,300],[0,600,200,200],[200,600,200,200],[400,600,200,200]]},"8":{"canvas":[600,700],"cells":[[0,0
        ,300,300],[300,0,300,300],[0,300,200,200],[200,300,200,200],[400,300,200,200],[0,500,200,200],[200,500,200,200
        ],[400,500,200,200]]},"9":{"canvas":[600,600],"cells":[[0,0,200,200],[200,0,200,200],[400,0,200,200],[0,200,20
        0,200],[200,200,200,200],[400,200,200,200],[0,400,200,200],[200,400,200,200],[400,400,200,200]]}},"names":[{"n
        ames":["a.jpg","a.jpg","a.jpg"],"sent":["a.jpg","a_2.jpg","a_3.jpg"]},{"names":["a.jpg","a_2.jpg","a.jpg"],"se
        nt":["a.jpg","a_2.jpg","a_3.jpg"]},{"names":["IMG.JPG","img.jpg"],"sent":["IMG.JPG","img_2.jpg"]},{"names":["v
        ideo","video"],"sent":["video","video_2"]},{"names":[".photo",".photo"],"sent":[".photo",".photo_2"]},{"names"
        :["a.b.jpg","a.b.jpg"],"sent":["a.b.jpg","a.b_2.jpg"]},{"names":["1.jpg","2.mp4"],"sent":["1.jpg","2.mp4"]}],"
        tags":[{"hex":"4B514101010203040506070800030101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","name":"item-first","read":{"
        album":"0102030405060708","caption":true,"count":3,"index":0,"videos":1},"where":"file"},{"hex":"4B51410101020
        3040506070802030101B0B1B2B3B4B5B6B7B8B9BABBBCBDBEBF","name":"item-last","read":{"album":"0102030405060708","ca
        ption":true,"count":3,"index":2,"videos":1},"where":"file"},{"hex":"4B5141010102030405060708FF030101C0C1C2C3C4
        C5C6C7C8C9CACBCCCDCECF","name":"caption","read":{"album":"0102030405060708","caption":true,"count":3,"index":n
        ull,"videos":1},"where":"text"},{"hex":"4B514101010203040506070800030181A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","nam
        e":"flags-unknown-bits","read":{"album":"0102030405060708","caption":true,"count":3,"index":0,"videos":1},"whe
        re":"file"},{"hex":"4B514101FFFFFFFFFFFFFFFF090A0A0000000000000000000000000000000000","name":"count-ten","read
        ":{"album":"ffffffffffffffff","caption":false,"count":10,"index":9,"videos":10},"where":"file"},{"hex":"4b5141
        01010203040506070800030101a0a1a2a3a4a5a6a7a8a9aaabacadaeaf","name":"lowercase","read":{"album":"01020304050607
        08","caption":true,"count":3,"index":0,"videos":1},"where":"file"},{"hex":"4B514101010203040506070803030101A0A
        1A2A3A4A5A6A7A8A9AAABACADAEAF","name":"index-equals-count","read":null,"where":"file"},{"hex":"4B5141010102030
        40506070800010001A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","name":"count-one","read":null,"where":"file"},{"hex":"4B51
        41010102030405060708000B0101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","name":"count-eleven","read":null,"where":"file"
        },{"hex":"4B514101010203040506070800030401A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","name":"videos-over-count","read":
        null,"where":"file"},{"hex":"4B514101000000000000000000030101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","name":"zero-al
        bum","read":null,"where":"file"},{"hex":"4B514102010203040506070800030101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF","na
        me":"version-two","read":null,"where":"file"},{"hex":"4B5141010102030405060708FF030101C0C1C2C3C4C5C6C7C8C9CACB
        CCCDCECF","name":"caption-on-a-file","read":null,"where":"file"},{"hex":"4B514101010203040506070800030101A0A1A
        2A3A4A5A6A7A8A9AAABACADAEAF","name":"item-on-a-text","read":null,"where":"text"},{"hex":"5A5A5A5A5A5A5A5A5A5A5
        A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A","name":"random","read":null,"where":"file"},{"hex":"4B51410101020
        3040506070800030101A0A1A2A3A4A5A6A7A8A9AAABACADAE","name":"short","read":null,"where":"file"}]}
        """#.replacingOccurrences(of: "\n", with: "")
}
