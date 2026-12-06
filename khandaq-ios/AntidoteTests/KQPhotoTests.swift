// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 3, part 3): the port of Your photo (KQPhotos) against the vectors "backgrounds.photo" of
/// tools/appearance/theme_vectors.json, whole: sizes, sources, attempts, blurs and samples (within the tolerance),
/// stored, drawn, sweeps, entries and jpegs exactly; the ladder walked with an encoder that gives sizes only; and the
/// constants build.py writes against design/system/tokens.json.
final class KQPhotoTests: XCTestCase {
    private var vectors: [String: Any] = [:]
    private var photo: [String: Any] = [:]

    override func setUpWithError() throws {
        try super.setUpWithError()
        vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
        let backgrounds = try XCTUnwrap(vectors["backgrounds"] as? [String: Any])
        photo = try XCTUnwrap(backgrounds["photo"] as? [String: Any], "no backgrounds.photo")
    }

    private func cases(_ key: String) throws -> [[String: Any]] {
        let found = try XCTUnwrap(photo[key] as? [[String: Any]], "no backgrounds.photo.\(key)")
        XCTAssertFalse(found.isEmpty, "backgrounds.photo.\(key) is empty")
        return found
    }

    private func int(_ value: Any?) throws -> Int {
        return try XCTUnwrap((value as? NSNumber)?.intValue, "\(String(describing: value)) is no number")
    }

    private func canonical(_ value: Any) throws -> String {
        let data = try JSONSerialization.data(withJSONObject: value, options: [.sortedKeys, .fragmentsAllowed])
        return String(decoding: data, as: UTF8.self)
    }

    private func packed(_ hex: String) throws -> UInt32 {
        return try XCTUnwrap(KQDerive.colour(hex), hex)
    }

    private func near(_ a: UInt32, _ b: UInt32) throws -> Bool {
        let tolerance = try XCTUnwrap(vectors["tolerance"] as? Int)
        let x = KQDerive.channels(a), y = KQDerive.channels(b)
        return abs(x.red - y.red) <= tolerance && abs(x.green - y.green) <= tolerance && abs(x.blue - y.blue) <= tolerance
    }

    /// The kept size: upright by the orientation, at most the screen's longer side and photo.longestSide, never
    /// enlarged, half up.
    func testTheSizesAreThoseOfTheVectors() throws {
        for vector in try cases("sizes") {
            let width = try int(vector["width"]), height = try int(vector["height"])
            let orientation = try int(vector["orientation"]), screen = try int(vector["screen"])
            let upright = try XCTUnwrap(vector["upright"] as? [Int]), kept = try XCTUnwrap(vector["kept"] as? [Int])
            let turned = KQPhotos.orientedSize(width: width, height: height, orientation: orientation)
            XCTAssertEqual([turned.width, turned.height], upright, "\(vector)")
            let size = KQPhotos.photoSize(width: width, height: height, orientation: orientation, screenLongest: screen)
            XCTAssertEqual([size.width, size.height], kept, "\(vector)")
        }
    }

    /// A picture is refused before it is decoded only where the decoder reads it whole (#903); iOS never does.
    func testTheSourcesAreThoseOfTheVectors() throws {
        for vector in try cases("sources") {
            let refused = KQPhotos.photoTooLarge(width: try int(vector["width"]), height: try int(vector["height"]),
                                                 decodesSmaller: try XCTUnwrap(vector["decodes_smaller"] as? Bool))
            XCTAssertEqual(refused, vector["refused"] as? Bool, "\(vector)")
        }
        XCTAssertFalse(KQPhotos.photoTooLarge(width: 30000, height: 30000, decodesSmaller: true),
                       "CGImageSource reads at a smaller size: iOS refuses nothing for its size")
    }

    /// The ladder of encodings, exactly.
    func testTheAttemptsAreThoseOfTheVectors() throws {
        for vector in try cases("attempts") {
            let width = try int(vector["width"]), height = try int(vector["height"])
            let expected = try XCTUnwrap(vector["attempts"] as? [[String: Any]]).map {
                KQPhotos.Attempt(quality: try int($0["quality"]), width: try int($0["width"]), height: try int($0["height"]))
            }
            XCTAssertEqual(KQPhotos.jpegAttempts(width: width, height: height), expected, "\(width) x \(height)")
        }
    }

    /// The ladder walked with an encoder that only gives sizes: the first attempt at most photo.mostBytes is written,
    /// else the last one; an attempt that does not encode is passed over.
    func testTheLadderStopsAtTheFirstSmallEnoughAndElseWritesTheLast() throws {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = try XCTUnwrap(UIGraphicsImageRenderer(size: CGSize(width: 2532, height: 1899), format: format)
            .image { _ in }.cgImage)
        let most = KQBackgroundTokens.photo.mostBytes
        var tried: [KQPhotos.Attempt] = []
        let small = ChatWallpaperPhotos.encode(image) { _, attempt in
            tried.append(attempt)
            // Over the limit until quality 70.
            return Data(count: attempt.quality > 70 ? most + 1 : most)
        }
        XCTAssertEqual(small?.count, most)
        XCTAssertEqual(tried.map { $0.quality }, [85, 80, 75, 70])
        tried = []
        let last = ChatWallpaperPhotos.encode(image) { _, attempt in
            tried.append(attempt)
            return attempt.quality == 75 ? nil : Data(count: most + attempt.width)
        }
        let attempts = KQPhotos.jpegAttempts(width: image.width, height: image.height)
        XCTAssertEqual(tried, attempts, "every attempt tried")
        XCTAssertEqual(last?.count, most + (attempts.last?.width ?? 0), "the last one written whatever its size")
        XCTAssertNil(ChatWallpaperPhotos.encode(image) { _, _ in nil }, "nothing that encodes, nothing written")
    }

    /// The standard deviation of a blur: thousandths of the longer side.
    func testTheBlursAreThoseOfTheVectors() throws {
        for vector in try cases("blurs") {
            let sigma = KQPhotos.blurSigma(blur: try int(vector["blur"]), longest: try int(vector["longest"]))
            XCTAssertEqual(sigma, try XCTUnwrap((vector["sigma"] as? NSNumber)?.doubleValue), accuracy: 1e-9, "\(vector)")
        }
    }

    /// The two samples of the pixels, within the tolerance.
    func testTheSamplesAreThoseOfTheVectors() throws {
        for vector in try cases("samples") {
            let pixels = try XCTUnwrap(vector["pixels"] as? [String]).map { try packed($0) }
            let expected = try XCTUnwrap(vector["samples"] as? [String])
            let got = try XCTUnwrap(KQPhotos.photoSamples(pixels), "no samples for \(pixels.count) pixels")
            XCTAssertTrue(try near(got.dark, try packed(expected[0])), "\(KQDerive.hex(got.dark)) for \(expected[0])")
            XCTAssertTrue(try near(got.light, try packed(expected[1])), "\(KQDerive.hex(got.light)) for \(expected[1])")
        }
        XCTAssertNil(KQPhotos.photoSamples([]))
    }

    /// The samples an entry keeps: two well formed colours, lower cased, else none.
    func testTheStoredSamplesAreThoseOfTheVectors() throws {
        for vector in try cases("stored") {
            XCTAssertEqual(KQPhotos.storedSamples(vector["entry"]), vector["samples"] as? [String], "\(vector)")
        }
    }

    /// A photo whose file is not there draws as none in its scope; its entry stays.
    func testWhatDrawsIsThatOfTheVectors() throws {
        for vector in try cases("drawn") {
            let document = try XCTUnwrap(vector["document"] as? [String: Any])
            let photos = Set(try XCTUnwrap(vector["photos"] as? [String]))
            var expected = try XCTUnwrap(vector["background"] as? [String: Any])
            let scope = try XCTUnwrap(expected.removeValue(forKey: "scope") as? String)
            let got = KQPhotos.drawn(document, chat: vector["chat"] as? String, photos: photos)
            XCTAssertEqual(got.scope, scope, "\(document)")
            XCTAssertEqual(try canonical(got.background.fields), try canonical(expected), "\(document)")
        }
    }

    /// The sweep: every name the document does not name as <id>.jpg, sorted.
    func testTheSweepsAreThoseOfTheVectors() throws {
        for vector in try cases("sweeps") {
            let document = try XCTUnwrap(vector["document"] as? [String: Any])
            let names = try XCTUnwrap(vector["names"] as? [String])
            XCTAssertEqual(KQPhotos.photosToDelete(document, names: names), vector["delete"] as? [String], "\(document)")
        }
    }

    /// A new photo's entry: its id and samples, the replaced photo's dim or the defaults, blur 0.
    func testTheEntriesAreThoseOfTheVectors() throws {
        for vector in try cases("entries") {
            let expected = try XCTUnwrap(vector["entry"] as? [String: Any])
            let got = KQPhotos.photoEntry(photo: try XCTUnwrap(expected["photo"] as? String),
                                          samples: try XCTUnwrap(vector["samples"] as? [String]),
                                          replaced: vector["replaced"] is NSNull ? nil : vector["replaced"])
            XCTAssertEqual(try canonical(got.fields), try canonical(expected), "\(vector)")
        }
    }

    /// The markers of a JPEG and whether it carries nothing but its pixels: a clean file, one with EXIF, ICC and a
    /// comment.
    func testTheJpegsAreThoseOfTheVectors() throws {
        for vector in try cases("jpegs") {
            let data = try XCTUnwrap(Data(base64Encoded: try XCTUnwrap(vector["base64"] as? String)))
            XCTAssertEqual(KQPhotos.jpegMarkers(data), vector["markers"] as? [String], "\(String(describing: vector["case"]))")
            XCTAssertEqual(KQPhotos.jpegIsClean(data), vector["clean"] as? Bool, "\(String(describing: vector["case"]))")
            // What the client leaves of it is clean.
            XCTAssertTrue(KQPhotos.jpegIsClean(ChatWallpaperPhotos.pixelsOnly(data)),
                          "\(String(describing: vector["case"])): \(KQPhotos.jpegMarkers(ChatWallpaperPhotos.pixelsOnly(data)))")
        }
        XCTAssertEqual(KQPhotos.jpegMarkers(Data([0x89, 0x50])), ["NOT-JPEG"])
    }

    /// The constants of Your photo are those of tokens.json.
    func testTheConstantsAreThoseOfTheTokens() throws {
        let tokens = try AppearanceCascadeTests.json("design/system/tokens.json")
        let spec = try XCTUnwrap((tokens["backgrounds"] as? [String: Any])?["photo"] as? [String: Any])
        let photo = KQBackgroundTokens.photo
        XCTAssertEqual(photo.longestSide, try int(spec["longest-side"]))
        XCTAssertEqual(photo.quality, try int(spec["quality"]))
        XCTAssertEqual(photo.leastQuality, try int(spec["least-quality"]))
        XCTAssertEqual(photo.qualityStep, try int(spec["quality-step"]))
        XCTAssertEqual(photo.mostBytes, try int(spec["most-bytes"]))
        XCTAssertEqual(photo.shrink, (spec["shrink"] as? NSNumber)?.doubleValue)
        XCTAssertEqual(photo.leastSide, try int(spec["least-side"]))
        XCTAssertEqual(photo.mostSourcePixels, try int(spec["most-source-pixels"]))
        XCTAssertEqual([photo.samplesLow, photo.samplesHigh], spec["samples"] as? [Double])
        XCTAssertEqual(photo.sampleSide, try int(spec["sample-side"]))
        XCTAssertEqual(photo.blurPerMille, (spec["blur-per-mille"] as? NSNumber)?.doubleValue)
        XCTAssertEqual(KQBackgroundTokens.photoMarkers, spec["markers"] as? [String])
    }
}
