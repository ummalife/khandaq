// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 16, stage 3, part 3): Your photo by the rules every client shares (design/DESIGN.md, "Your photo"), the
/// port of the photo part of tools/appearance/derive.py on the constants build.py writes into
/// KQBackgroundTokens.photo, tested against the vectors "backgrounds.photo" of tools/appearance/theme_vectors.json.
/// Nothing here touches a file or a picture: sizes, attempts, samples of colours, names and bytes only.
enum KQPhotos {
    /// One encoding Apply tries: a JPEG quality and the picture's size.
    struct Attempt: Equatable {
        let quality: Int
        let width: Int
        let height: Int
    }

    /// A value rounded half up, as the reference rounds a side.
    static func halfUp(_ value: Double) -> Int {
        return Int((value + 0.5).rounded(.down))
    }

    /// The size of a picture turned upright by its EXIF orientation: 5 to 8 turn it a quarter, so its sides swap; 1 to
    /// 4 and any other value keep them.
    static func orientedSize(width: Int, height: Int, orientation: Int) -> (width: Int, height: Int) {
        return (5...8).contains(orientation) ? (height, width) : (width, height)
    }

    /// The size a chosen picture is kept at (derive.photo_size): upright, then scaled so that its longer side is at
    /// most the screen's longer side in pixels and never above photo.longestSide; never enlarged; each side rounded
    /// half up, at least 1.
    static func photoSize(width: Int, height: Int, orientation: Int, screenLongest: Int) -> (width: Int, height: Int) {
        let upright = orientedSize(width: width, height: height, orientation: orientation)
        let top = Double(Swift.min(screenLongest, KQBackgroundTokens.photo.longestSide))
        let longer = Double(Swift.max(1, Swift.max(upright.width, upright.height)))
        let factor = Swift.min(1.0, top / longer)
        return (Swift.max(1, halfUp(Double(upright.width) * factor)), Swift.max(1, halfUp(Double(upright.height) * factor)))
    }

    /// Whether a picture is refused before it is decoded (derive.photo_too_large): only where the decoder reads its
    /// format whole, above photo.mostSourcePixels. iOS reads every picture at a smaller size (CGImageSource makes the
    /// thumbnail while it reads, #903), so it never refuses one.
    static func photoTooLarge(width: Int, height: Int, decodesSmaller: Bool) -> Bool {
        return !decodesSmaller && width * height > KQBackgroundTokens.photo.mostSourcePixels
    }

    /// The encodings Apply tries in order until one is at most photo.mostBytes (derive.jpeg_attempts): quality from
    /// photo.quality down by photo.qualityStep to photo.leastQuality at the kept size, then at the least quality each
    /// side times photo.shrink (half up) while the longer side stays at least photo.leastSide; the last is written
    /// whatever its size.
    static func jpegAttempts(width: Int, height: Int) -> [Attempt] {
        let spec = KQBackgroundTokens.photo
        var out: [Attempt] = []
        var quality = spec.quality
        while quality >= spec.leastQuality {
            out.append(Attempt(quality: quality, width: width, height: height))
            quality -= spec.qualityStep
        }
        var w = width, h = height
        while true {
            w = Swift.max(1, halfUp(Double(w) * spec.shrink))
            h = Swift.max(1, halfUp(Double(h) * spec.shrink))
            if Swift.max(w, h) < spec.leastSide {
                break
            }
            out.append(Attempt(quality: spec.leastQuality, width: w, height: h))
        }
        return out
    }

    /// The standard deviation in pixels of the blur on a picture whose longer side is `longest` (derive.blur_sigma):
    /// blur thousandths of that side (photo.blurPerMille).
    static func blurSigma(blur: Int, longest: Int) -> Double {
        return Double(blur) * KQBackgroundTokens.photo.blurPerMille * Double(longest) / 1000
    }

    /// A photo's two samples (derive.photo_samples) from its pixels (#RRGGBBAA, the picture as it will be stored,
    /// fitted to photo.sampleSide): by OKLab lightness, a tie in the order of the pixels, the darkest and the lightest
    /// share (photo.samplesLow and 1 - photo.samplesHigh, half up, at least one pixel), each the mean of its OKLab
    /// coordinates. Nil for no pixels.
    static func photoSamples(_ pixels: [UInt32]) -> (dark: UInt32, light: UInt32)? {
        guard !pixels.isEmpty else {
            return nil
        }
        let labs = pixels.enumerated().map { (lab: KQDerive.oklab($0.element), index: $0.offset) }
            .sorted { ($0.lab.l, $0.index) < ($1.lab.l, $1.index) }
        let count = labs.count
        func mean(_ slice: ArraySlice<(lab: (l: Double, a: Double, b: Double), index: Int)>) -> UInt32 {
            let n = Double(slice.count)
            let l = KQDerive.sum(slice.map { $0.lab.l }) / n
            let a = KQDerive.sum(slice.map { $0.lab.a }) / n
            let b = KQDerive.sum(slice.map { $0.lab.b }) / n
            var hue = atan2(b, a) * 180 / Double.pi
            if hue < 0 {
                hue += 360
            }
            return KQDerive.fromOklch(l, hypot(a, b), hue)
        }
        let dark = Swift.min(count, Swift.max(1, halfUp(Double(count) * KQBackgroundTokens.photo.samplesLow)))
        let light = Swift.min(count, Swift.max(1, halfUp(Double(count) * (1 - KQBackgroundTokens.photo.samplesHigh))))
        return (mean(labs[0..<dark]), mean(labs[(count - light)..<count]))
    }

    /// The samples kept in a photo entry (derive.stored_samples): exactly two well formed #rrggbb, lower cased; nil
    /// for anything else, and the screen takes them again from the file.
    static func storedSamples(_ entry: Any?) -> [String]? {
        guard let samples = (entry as? [String: Any])?["samples"] as? [Any], samples.count == 2 else {
            return nil
        }
        let colours = samples.compactMap { ($0 as? String).flatMap { KQDerive.colour($0) != nil ? $0.lowercased() : nil } }
        return colours.count == 2 ? colours : nil
    }

    /// The ids of the photos the document's entries name, `background` and every entry of `chats`, as read
    /// (derive.named_photos).
    static func namedPhotos(_ document: [String: Any]) -> Set<String> {
        var entries: [Any?] = [document["background"]]
        if let chats = document["chats"] as? [String: Any] {
            entries += chats.values.map { $0 as Any? }
        }
        var ids = Set<String>()
        for entry in entries where entry is [String: Any] {
            let read = KQBackgrounds.read(entry)
            if read.kind == .photo, let photo = read.photo {
                ids.insert(photo)
            }
        }
        return ids
    }

    /// The sweep (derive.photos_to_delete): of the names in the profile's wallpapers folder, every one that is not
    /// "<id>.jpg" for an id the document names, sorted.
    static func photosToDelete(_ document: [String: Any], names: [String]) -> [String] {
        let keep = Set(namedPhotos(document).map { "\($0).jpg" })
        return names.filter { !keep.contains($0) }.sorted()
    }

    /// What a conversation draws (derive.drawn_background): resolve, with a photo whose file is not among `photos`
    /// drawn as none in the same scope; its entry stays as written.
    static func drawn(_ document: [String: Any], chat: String?, photos: Set<String>)
        -> (scope: String, background: KQBackground) {
        let resolved = KQBackgrounds.resolve(document, chat: chat)
        if resolved.background.kind == .photo, !(resolved.background.photo.map(photos.contains) ?? false) {
            return (resolved.scope, .none)
        }
        return resolved
    }

    private static let markerNames: [UInt8: String] = [0xD8: "SOI", 0xD9: "EOI", 0xDA: "SOS", 0xDB: "DQT", 0xC4: "DHT",
                                                       0xDD: "DRI", 0xFE: "COM", 0xC0: "SOF0", 0xC1: "SOF1",
                                                       0xC2: "SOF2"]

    /// The markers of a JPEG file in order, as names (derive.jpeg_markers); the entropy coded data after SOS is passed
    /// over, restart markers too; ["NOT-JPEG"] for anything that does not start with SOI.
    static func jpegMarkers(_ data: Data) -> [String] {
        let bytes = [UInt8](data)
        guard bytes.count >= 2, bytes[0] == 0xFF, bytes[1] == 0xD8 else {
            return ["NOT-JPEG"]
        }
        var out: [String] = []
        var i = 0
        func isRestart(_ marker: UInt8) -> Bool {
            return marker >= 0xD0 && marker <= 0xD7
        }
        while i < bytes.count - 1 {
            if bytes[i] != 0xFF {
                i += 1
                continue
            }
            let marker = bytes[i + 1]
            if marker == 0x00 || marker == 0xFF || isRestart(marker) {
                i += marker == 0xFF ? 1 : 2
                continue
            }
            let name = markerNames[marker]
                ?? ((0xE0...0xEF).contains(marker) ? "APP\(marker - 0xE0)" : String(format: "0x%02X", marker))
            out.append(name)
            if marker == 0xD8 || marker == 0xD9 {
                i += 2
                if marker == 0xD9 {
                    break
                }
                continue
            }
            let length = i + 3 < bytes.count ? Int(bytes[i + 2]) << 8 | Int(bytes[i + 3]) : 0
            if marker == 0xDA {
                i += 2 + length
                while i < bytes.count - 1 && !(bytes[i] == 0xFF && bytes[i + 1] != 0x00 && !isRestart(bytes[i + 1])) {
                    i += 1
                }
                continue
            }
            if marker == 0xE0 {
                let jfif: [UInt8] = [0x4A, 0x46, 0x49, 0x46, 0x00]
                let start = i + 4
                if start + 5 > bytes.count || Array(bytes[start..<(start + 5)]) != jfif {
                    out[out.count - 1] = "APP0-NOT-JFIF"
                }
            }
            i += 2 + length
        }
        return out
    }

    /// Whether a written photo carries nothing but its pixels (derive.jpeg_is_clean): every marker among
    /// KQBackgroundTokens.photoMarkers.
    static func jpegIsClean(_ data: Data) -> Bool {
        let allowed = Set(KQBackgroundTokens.photoMarkers)
        return jpegMarkers(data).allSatisfy { allowed.contains($0) }
    }

    /// The entry a newly chosen photo starts as (derive.photo_entry): its id, its samples, the dim of the photo it
    /// replaces on the same screen (else the defaults), blur 0.
    static func photoEntry(photo: String, samples: [String], replaced: Any?) -> KQBackground {
        var dimLight = KQBackgroundTokens.defaults.dimLight, dimDark = KQBackgroundTokens.defaults.dimDark
        if replaced is [String: Any] {
            let read = KQBackgrounds.read(replaced)
            if read.kind == .photo {
                dimLight = read.dimLight ?? dimLight
                dimDark = read.dimDark ?? dimDark
            }
        }
        return KQBackground(kind: .photo, photo: photo, dimLight: dimLight, dimDark: dimDark,
                            blur: Int(KQBackgroundTokens.defaults.blur), samples: samples)
    }
}
