// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md): the port of tools/media-metadata/build_media_metadata_vectors.py
/// (MediaMetadata) against every vector of media_metadata_vectors.json: the kind by the first bytes, the orientation of
/// a TIFF, what a JPEG, a PNG, a GIF, a WebP and an ISO base media file keep (in memory, and for a file cleaned where
/// it is), the parts and the orientation left, what is clean, and the name a media item goes with. Version 2 (MED-26):
/// the groups heif (a HEIF or an AVIF keeps only the picture it shows) and otherVideos (a WebM, Matroska or AVI video is
/// no media).
final class MediaMetadataVectorTests: XCTestCase {
    private var vectors: [String: Any] = [:]
    private var directory: URL!

    override func setUpWithError() throws {
        try super.setUpWithError()
        vectors = try AppearanceCascadeTests.json("tools/media-metadata/media_metadata_vectors.json")
        directory = FileManager.default.temporaryDirectory.appendingPathComponent("media-metadata-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    override func tearDown() {
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    func testTheRulesAreThoseOfTheReference() throws {
        let rules = try XCTUnwrap(vectors["rules"] as? [String: Any])
        let tiffs = try XCTUnwrap(rules["orientationTiffHex"] as? [String: String])
        XCTAssertEqual(tiffs.count, 7)
        for (orientation, hex) in tiffs {
            XCTAssertEqual(MediaMetadata.orientationTIFF(try XCTUnwrap(Int(orientation))), Array(MediaVectors.data(hex)),
                           "the TIFF of orientation \(orientation)")
        }
        XCTAssertEqual(MediaMetadata.emptyExifItem, Array(MediaVectors.data(try XCTUnwrap(rules["emptyExifItemHex"] as? String))))
        XCTAssertEqual(MediaMetadata.pngKept, Set(try XCTUnwrap(rules["pngKept"] as? [String])))
        XCTAssertEqual(Int(MediaMetadata.vp8xExifAndXMP), rules["webpClearedFlags"] as? Int)
        // The ISO base media files of section 3.5, and version 2 for a HEIF or an AVIF picture (section 3.5.1).
        func names(_ key: String) throws -> [[UInt8]] {
            return try XCTUnwrap(rules[key] as? [String], key).map(MediaMetadata.ascii)
        }
        XCTAssertEqual(MediaMetadata.blankedTop, try names("bmffBlankedAtTop"))
        XCTAssertEqual(MediaMetadata.keptHandlers, try names("bmffKeptHandlers"))
        XCTAssertEqual(MediaMetadata.heifHandler, MediaMetadata.ascii(try XCTUnwrap(rules["heifHandler"] as? String)))
        XCTAssertEqual(MediaMetadata.heifBlankedItems, try names("heifEmptiedItems"))
        XCTAssertEqual(MediaMetadata.heifInputs, MediaMetadata.ascii(try XCTUnwrap(rules["heifInputs"] as? String)))
        XCTAssertEqual(MediaMetadata.heifAuxiliary, MediaMetadata.ascii(try XCTUnwrap(rules["heifAuxiliary"] as? String)))
        XCTAssertEqual(MediaMetadata.heifAlpha, try names("heifKeptAuxiliaryTypes"))
        XCTAssertEqual(MediaMetadata.heifDescriptions, try names("heifDescriptions"))
        XCTAssertEqual(Int(MediaMetadata.heifHidden), rules["heifHiddenFlag"] as? Int)
        XCTAssertEqual(MediaMetadata.droppedReference,
                       MediaMetadata.ascii(try XCTUnwrap(rules["heifDroppedReference"] as? String)))
    }

    func testTheKindIsReadFromTheFirstBytes() throws {
        let cases = try XCTUnwrap(vectors["kinds"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 11)
        for item in cases {
            let head = MediaVectors.data(try XCTUnwrap(item["headHex"] as? String))
            XCTAssertEqual(MediaMetadata.kind(of: head).rawValue, item["expectKind"] as? String, "\(item["what"] ?? "")")
        }
    }

    func testTheOrientationOfATIFF() throws {
        let cases = try XCTUnwrap(vectors["orientation"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 9)
        for item in cases {
            let tiff = Array(MediaVectors.data(try XCTUnwrap(item["tiffHex"] as? String)))
            XCTAssertEqual(MediaMetadata.tiffOrientation(tiff), item["expect"] as? Int, "\(item["what"] ?? "")")
        }
    }

    func testJPEG() throws {
        try runStripCases("jpeg", count: 23)
    }

    func testPNG() throws {
        try runStripCases("png", count: 5)
    }

    func testGIF() throws {
        try runStripCases("gif", count: 3)
    }

    func testWebP() throws {
        try runStripCases("webp", count: 4)
    }

    func testMP4QuickTimeAndHEIF() throws {
        try runStripCases("bmff", count: 11)
    }

    /// Version 2 for a HEIF or an AVIF picture (section 3.5.1): every case cleaned to the bytes of the reference or
    /// unreadable, in memory and on a file in place; the items kept and dropped as the cleaner reads them; after
    /// cleaning, the items hidden and the references.
    func testAHEIFOrAnAVIFKeepsOnlyThePictureItShows() throws {
        try runStripCases("heif", count: 22)
        let cases = try XCTUnwrap(vectors["heif"] as? [[String: Any]])
        var parted = 0
        for item in cases {
            guard let kept = item["expectKept"] as? [Int] else {
                continue
            }
            let what = "heif: \(item["what"] ?? "")"
            let parts = try MediaMetadata.heifParts(MediaVectors.data(try XCTUnwrap(item["inHex"] as? String)))
            XCTAssertEqual(parts.kept, kept, what)
            XCTAssertEqual(parts.dropped, item["expectDropped"] as? [Int], what)
            let after = try MediaMetadata.heifParts(MediaVectors.data(try XCTUnwrap(item["expectHex"] as? String)))
            if let hidden = item["expectHidden"] as? [Int] {
                XCTAssertEqual(after.hidden, hidden, what)
            }
            if let references = item["expectReferences"] as? [String] {
                XCTAssertEqual(after.references, references, what)
            }
            parted += 1
        }
        XCTAssertEqual(parted, 14)
    }

    /// Section 6 of version 2: a WebM, Matroska or AVI video is of kind other, is not cleaned and has no media name: its
    /// copy for sending is refused, and the send offers it as a file (OutgoingMediaTests).
    func testAWebMMatroskaOrAVIVideoIsNoMedia() throws {
        let cases = try XCTUnwrap(vectors["otherVideos"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 3)
        for item in cases {
            let what = "\(item["what"] ?? "")"
            let data = MediaVectors.data(try XCTUnwrap(item["hex"] as? String))
            XCTAssertEqual(MediaMetadata.kind(of: data).rawValue, item["expectKind"] as? String, what)
            XCTAssertTrue(item["expectStem"] is NSNull && item["expectExtension"] is NSNull, what)
            XCTAssertNil(try MediaMetadata.mediaName(data), what)
            XCTAssertThrowsError(try MediaMetadata.strip(data), what)
            XCTAssertFalse(MediaMetadata.isClean(data), what)
            let file = directory.appendingPathComponent(UUID().uuidString)
            try data.write(to: file)
            XCTAssertThrowsError(try MediaMetadata.cleanFile(at: file), what)
            XCTAssertEqual(try Data(contentsOf: file), data, "\(what): the file was changed")
        }
    }

    func testCleanMeansThatCleaningChangesNothing() throws {
        let cases = try XCTUnwrap(vectors["clean"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 14)
        for item in cases {
            let data = MediaVectors.data(try XCTUnwrap(item["hex"] as? String))
            XCTAssertEqual(MediaMetadata.isClean(data), item["expectClean"] as? Bool, "\(item["what"] ?? "")")
        }
    }

    func testTheNameOfAMediaItemIsReadFromItsBytes() throws {
        let cases = try XCTUnwrap(vectors["names"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 17)
        for item in cases {
            let data = MediaVectors.data(try XCTUnwrap(item["hex"] as? String))
            let named = try MediaMetadata.mediaName(data)
            XCTAssertEqual(named?.stem, item["expectStem"] as? String, "\(item["what"] ?? "")")
            XCTAssertEqual(named?.ext, item["expectExtension"] as? String, "\(item["what"] ?? "")")
        }
    }

    /// Every case of `group`: cleaned in memory to the bytes of the reference (or unreadable), those bytes clean, their
    /// parts and their orientation; and the same bytes for the file cleaned where it is, which an unreadable one leaves
    /// as it was.
    private func runStripCases(_ group: String, count: Int) throws {
        let cases = try XCTUnwrap(vectors[group] as? [[String: Any]])
        XCTAssertEqual(cases.count, count, "the vectors of \(group)")
        for item in cases {
            let what = "\(group): \(item["what"] ?? "")"
            let input = MediaVectors.data(try XCTUnwrap(item["inHex"] as? String))
            XCTAssertEqual(MediaMetadata.kind(of: input).rawValue, item["kind"] as? String, what)
            let made = try? MediaMetadata.strip(input)
            let file = directory.appendingPathComponent(UUID().uuidString)
            try input.write(to: file)
            let cleaned = (try? MediaMetadata.cleanFile(at: file)) != nil
            let after = try Data(contentsOf: file)
            if item["expectUnreadable"] as? Bool == true {
                XCTAssertNil(made, "\(what): cleaned what cannot be walked")
                XCTAssertFalse(cleaned, what)
                XCTAssertEqual(after, input, "\(what): the file was changed")
                continue
            }
            let expect = MediaVectors.data(try XCTUnwrap(item["expectHex"] as? String))
            XCTAssertEqual(made, expect, what)
            XCTAssertTrue(MediaMetadata.isClean(expect), "\(what): not a fixed point")
            XCTAssertTrue(cleaned, "\(what): the file was not cleaned")
            XCTAssertEqual(after, expect, "\(what): the file cleaned where it is")
            if group == "bmff" || group == "heif" {
                XCTAssertEqual(after.count, input.count, "\(what): the length changed")
            }
            if let parts = item["expectParts"] as? [String] {
                XCTAssertEqual(try MediaMetadata.parts(expect), parts, what)
            }
            if let orientation = item["expectOrientation"] as? Int {
                XCTAssertEqual(try MediaMetadata.orientation(of: expect), orientation, what)
            }
        }
    }
}

/// The bytes of the vectors and of the cases the tests of media make from them.
enum MediaVectors {
    static func data(_ hex: String) -> Data {
        var data = Data(capacity: hex.count / 2)
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            data.append(UInt8(hex[index..<next], radix: 16) ?? 0)
            index = next
        }
        return data
    }

    /// The input of the case of `group` whose description starts with `what`.
    static func input(_ group: String, _ what: String) throws -> Data {
        let vectors = try AppearanceCascadeTests.json("tools/media-metadata/media_metadata_vectors.json")
        let cases = try XCTUnwrap(vectors[group] as? [[String: Any]])
        let found = try XCTUnwrap(cases.first { ($0["what"] as? String)?.hasPrefix(what) == true }, "no case \(what)")
        return data(try XCTUnwrap(found["inHex"] as? String))
    }

    /// The bytes of the case of "names" whose description starts with `what`.
    static func named(_ what: String) throws -> Data {
        let vectors = try AppearanceCascadeTests.json("tools/media-metadata/media_metadata_vectors.json")
        let cases = try XCTUnwrap(vectors["names"] as? [[String: Any]])
        let found = try XCTUnwrap(cases.first { ($0["what"] as? String)?.hasPrefix(what) == true }, "no case \(what)")
        return data(try XCTUnwrap(found["hex"] as? String))
    }

    /// The bytes the reference leaves of that case.
    static func expected(_ group: String, _ what: String) throws -> Data {
        let vectors = try AppearanceCascadeTests.json("tools/media-metadata/media_metadata_vectors.json")
        let cases = try XCTUnwrap(vectors[group] as? [[String: Any]])
        let found = try XCTUnwrap(cases.first { ($0["what"] as? String)?.hasPrefix(what) == true }, "no case \(what)")
        return data(try XCTUnwrap(found["expectHex"] as? String))
    }
}
