// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md): what a photo or a video sent as media keeps, the port of
/// tools/media-metadata/build_media_metadata_vectors.py (strip, is_clean, the kind by the first bytes). A JPEG, a PNG, a
/// GIF and a WebP are cleaned by their segments and chunks without decoding; an ISO base media file (MP4, QuickTime,
/// HEIF, AVIF) in place, as edits that keep its length and every offset. What cannot be walked is `Unreadable`
/// (section 6): the caller encodes or writes it anew, or does not send it as media. Nothing here logs a path or a name.
enum MediaMetadata {
    enum Kind: String {
        case jpeg, png, gif, webp, bmff, other
    }

    /// The structure of a file cannot be walked (section 6 of the contract).
    struct Unreadable: Error, Equatable {
        let reason: String
    }

    // MARK: - The kind (section 2)

    /// What a file is by its first bytes, never by its name.
    static func kind(of data: Data) -> Kind {
        let head = [UInt8](data.prefix(16))
        return kind(ofHead: head)
    }

    static func kind(ofHead head: [UInt8]) -> Kind {
        if head.count >= 3, head[0] == 0xFF, head[1] == 0xD8, head[2] == 0xFF {
            return .jpeg
        }
        if head.starts(with: pngSignature) {
            return .png
        }
        if head.count >= 6, Array(head[0..<6]) == ascii("GIF87a") || Array(head[0..<6]) == ascii("GIF89a") {
            return .gif
        }
        if head.count >= 12, Array(head[0..<4]) == ascii("RIFF"), Array(head[8..<12]) == ascii("WEBP") {
            return .webp
        }
        if head.count >= 8, bmffFirst.contains(Array(head[4..<8])) {
            return .bmff
        }
        return .other
    }

    // MARK: - One entry for every kind

    /// The file as it may go as media; `Unreadable` for a file this contract cannot clean (section 6).
    static func strip(_ data: Data) throws -> Data {
        return try data.withUnsafeBytes { (raw: UnsafeRawBufferPointer) throws -> Data in
            let bytes = Bytes(raw.bindMemory(to: UInt8.self))
            switch kind(ofHead: bytes.array(0, 16)) {
                case .jpeg:
                    return Data(try stripJPEG(bytes))
                case .png:
                    return Data(try stripPNG(bytes))
                case .gif:
                    return Data(try stripGIF(bytes))
                case .webp:
                    return Data(try stripWebP(bytes))
                case .bmff:
                    var out = [UInt8](bytes.base)
                    for edit in try bmffEdits(bytes) {
                        edit.apply(to: &out)
                    }
                    return Data(out)
                case .other:
                    throw Unreadable(reason: "no cleaning for other")
            }
        }
    }

    /// Clean means cleaning changes nothing (section 5).
    static func isClean(_ data: Data) -> Bool {
        guard let made = try? strip(data) else {
            return false
        }
        return made == data
    }

    /// The file at `url` cleaned where it is: an ISO base media file in place (the edits only, its length kept, the
    /// rest of it never read whole), any other kind read, cleaned and written anew when that changes it. Its kind; the
    /// file is left as it was when it throws.
    @discardableResult
    static func cleanFile(at url: URL) throws -> Kind {
        let handle = try FileHandle(forReadingFrom: url)
        let head = [UInt8](try handle.read(upToCount: 16) ?? Data())
        try handle.close()
        let kind = self.kind(ofHead: head)
        switch kind {
            case .other:
                throw Unreadable(reason: "no cleaning for other")
            case .bmff:
                // KHANDAQ (MED-16): read by parts (BoxFile), never mapped whole: a video of 2 GB is walked by the
                // headers of its top-level boxes and its movie, and only its edits are written.
                let edits: [Edit] = try autoreleasepool {
                    let file = try BoxFile(url)
                    defer {
                        file.close()
                    }
                    return try bmffEdits(top: try file.topBoxes(), file.part)
                }
                guard !edits.isEmpty else {
                    return kind
                }
                let writer = try FileHandle(forUpdating: url)
                defer {
                    try? writer.close()
                }
                for edit in edits {
                    try edit.write(to: writer)
                }
                try writer.synchronize()
            case .jpeg, .png, .gif, .webp:
                let data = try Data(contentsOf: url)
                let made = try strip(data)
                if made != data {
                    try made.write(to: url, options: .atomic)
                }
        }
        return kind
    }

    // MARK: - The name of a media item (section 7)

    /// The stem (`photo` or `video`) and the extension of the name a media item goes with, read from its bytes: jpg,
    /// png, gif, webp; for an ISO base media file, a photo (heic, or avif by its major brand) when a top-level meta, a
    /// full box, has the handler pict, else a video (mov for the major brand `qt  ` or no ftyp, 3gp for one starting
    /// `3g`, else mp4) when a track of its movie has the handler vide; nil for sound alone and for a kind of section 6.
    /// Cleaning changes none of what it reads. `Unreadable` when the boxes cannot be walked.
    static func mediaName(_ data: Data) throws -> (stem: String, ext: String)? {
        return try data.withUnsafeBytes { (raw: UnsafeRawBufferPointer) throws -> (stem: String, ext: String)? in
            return try mediaName(Bytes(raw.bindMemory(to: UInt8.self)))
        }
    }

    /// `mediaName` of the file at `url`, read by parts (BoxFile), never mapped whole: a video of 2 GB is walked by the
    /// headers of its top-level boxes and its movie; any other kind is named by its first bytes.
    static func mediaName(ofFileAt url: URL) throws -> (stem: String, ext: String)? {
        return try autoreleasepool { () throws -> (stem: String, ext: String)? in
            let file = try BoxFile(url)
            defer {
                file.close()
            }
            let head = try file.read(0, 16)
            guard kind(of: head) == .bmff else {
                return try mediaName(head)
            }
            return try bmffName(top: try file.topBoxes(), file.part)
        }
    }

    fileprivate static func mediaName(_ d: Bytes) throws -> (stem: String, ext: String)? {
        switch kind(ofHead: d.array(0, 16)) {
            case .jpeg:
                return ("photo", "jpg")
            case .png:
                return ("photo", "png")
            case .gif:
                return ("photo", "gif")
            case .webp:
                return ("photo", "webp")
            case .other:
                return nil
            case .bmff:
                return try bmffName(top: try bmffBoxes(d, 0, d.count)) { _, walk in
                    try walk(d)
                }
        }
    }

    /// The name of an ISO base media file from its top-level boxes (`top`) and the bytes of the boxes it reads (ftyp
    /// for its major brand, a meta, a movie), which `part` hands to its walk.
    fileprivate static func bmffName(top: [Box], _ part: BoxParts) throws -> (stem: String, ext: String)? {
        var brand: [UInt8]?
        if let ftyp = top.first(where: { $0.is("ftyp") }) {
            try part(ftyp) { d in
                brand = d.array(ftyp.payload, ftyp.payload + 4)
            }
        }
        for box in top where box.is("meta") {
            var picture = false
            try part(box) { d in
                if isFullMeta(d, box) {
                    picture = try handler(d, box) == heifHandler
                }
            }
            if picture {
                return ("photo", brand == ascii("avif") || brand == ascii("avis") ? "avif" : "heic")
            }
        }
        for movie in top where movie.is("moov") {
            var video = false
            try part(movie) { d in
                for track in try bmffBoxes(d, movie.payload, movie.end) where track.is("trak") {
                    if try handler(d, track) == ascii("vide") {
                        video = true
                        return
                    }
                }
            }
            if video {
                guard let major = brand, major != ascii("qt  ") else {
                    return ("video", "mov")
                }
                return ("video", major.starts(with: ascii("3g")) ? "3gp" : "mp4")
            }
        }
        return nil
    }

    /// The names of the parts of a file, as the reference's `parts` gives them: a JPEG's segments (and how many bytes
    /// follow its EOI), a PNG's chunks, a WebP's chunks, an ISO base media file's boxes as paths.
    static func parts(_ data: Data) throws -> [String] {
        return try data.withUnsafeBytes { (raw: UnsafeRawBufferPointer) throws -> [String] in
            let d = Bytes(raw.bindMemory(to: UInt8.self))
            let kind = self.kind(ofHead: d.array(0, 16))
            switch kind {
                case .jpeg:
                    let segments = try jpegFrame(d)
                    let after = d.count - (segments.last?.end ?? d.count)
                    return segments.map { jpegLabel(d, $0) } + (after > 0 ? ["+\(after) after EOI"] : [])
                case .png:
                    return try pngChunks(d).map { $0.kind }
                case .webp:
                    var names: [String] = []
                    var i = 12
                    while i + 8 <= d.count {
                        let size = d.u32(i + 4, little: true)
                        names.append(String(bytes: d.array(i, i + 4), encoding: .isoLatin1) ?? "")
                        i += 8 + size + (size & 1)
                    }
                    return names
                case .bmff:
                    return try bmffParts(d, 0, d.count, "", depth: 0)
                case .gif, .other:
                    return [kind.rawValue]
            }
        }
    }

    private static func bmffParts(_ d: Bytes, _ start: Int, _ end: Int, _ path: String, depth: Int) throws -> [String] {
        guard depth < maxDepth else {
            throw Unreadable(reason: "boxes nested too deep")
        }
        var names: [String] = []
        for box in try bmffBoxes(d, start, end) {
            let name = path + (String(bytes: box.kind, encoding: .isoLatin1) ?? "")
            names.append(name)
            if box.is("moov") || movieContainers.contains(box.kind) {
                names += try bmffParts(d, box.payload, box.end, name + "/", depth: depth + 1)
            }
            else if box.is("meta") && isFullMeta(d, box) {
                names += try bmffParts(d, box.payload + 4, box.end, name + "/", depth: depth + 1)
            }
        }
        return names
    }

    /// The orientation a JPEG's first Exif or a PNG's first eXIf says; 1 for any other file.
    static func orientation(of data: Data) throws -> Int {
        return try data.withUnsafeBytes { (raw: UnsafeRawBufferPointer) throws -> Int in
            let d = Bytes(raw.bindMemory(to: UInt8.self))
            switch kind(ofHead: d.array(0, 16)) {
                case .jpeg:
                    for segment in try jpegFrame(d) where jpegLabel(d, segment) == "Exif" {
                        return tiffOrientation(d.window(segment.start + 10, segment.end))
                    }
                    return 1
                case .png:
                    for chunk in try pngChunks(d) where chunk.kind == "eXIf" {
                        return tiffOrientation(d.window(chunk.start + 8, chunk.end - 4))
                    }
                    return 1
                default:
                    return 1
            }
        }
    }

    // MARK: - The orientation, the one tag that stays (section 3)

    static let tagOrientation = 0x0112

    /// The orientation a TIFF structure (the body of an Exif) says in its first directory: 1 to 8, and 1 for anything
    /// else (no tag, another type or count, a value out of range, a structure that cannot be read).
    static func tiffOrientation(_ tiff: [UInt8]) -> Int {
        return tiff.withUnsafeBufferPointer { tiffOrientation(Bytes($0)) }
    }

    fileprivate static func tiffOrientation(_ t: Bytes) -> Int {
        guard t.count >= 8 else {
            return 1
        }
        let little: Bool
        if t.base[0] == 0x49 && t.base[1] == 0x49 {
            little = true
        }
        else if t.base[0] == 0x4D && t.base[1] == 0x4D {
            little = false
        }
        else {
            return 1
        }
        guard t.u16(2, little: little) == 42 else {
            return 1
        }
        let ifd = t.u32(4, little: little)
        guard ifd >= 8, ifd + 2 <= t.count else {
            return 1
        }
        for k in 0..<t.u16(ifd, little: little) {
            let entry = ifd + 2 + 12 * k
            guard entry + 12 <= t.count else {
                return 1
            }
            if t.u16(entry, little: little) == tagOrientation {
                guard t.u16(entry + 2, little: little) == 3, t.u32(entry + 4, little: little) == 1 else {
                    return 1
                }
                let value = t.u16(entry + 8, little: little)
                return (1...8).contains(value) ? value : 1
            }
        }
        return 1
    }

    /// The TIFF structure written for an orientation other than 1: big-endian, one directory, one entry.
    static func orientationTIFF(_ orientation: Int) -> [UInt8] {
        return ascii("MM") + [0x00, 0x2A] + be32(8) + be16(1)
            + be16(tagOrientation) + be16(3) + be32(1) + be16(orientation) + be16(0) + be32(0)
    }

    // MARK: - JPEG (section 3.1)

    static let soi: UInt8 = 0xD8
    static let eoi: UInt8 = 0xD9
    static let sos: UInt8 = 0xDA
    fileprivate static let exifID = ascii("Exif") + [0, 0]
    fileprivate static let jfifID = ascii("JFIF") + [0]
    /// (marker, the bytes its payload starts with, its name), the first that matches.
    fileprivate static let appIDs: [(UInt8, [UInt8], String)] = [
        (0xE0, jfifID, "JFIF"), (0xE0, ascii("JFXX") + [0], "JFXX"),
        (0xE1, exifID, "Exif"), (0xE1, ascii("http://ns.adobe.com/xap/1.0/") + [0], "XMP"),
        (0xE1, ascii("http://ns.adobe.com/xmp/extension/") + [0], "XMP-extension"),
        (0xE2, ascii("ICC_PROFILE") + [0], "ICC"), (0xE2, ascii("MPF") + [0], "MPF"), (0xE2, ascii("FPXR") + [0], "FPXR"),
        (0xED, ascii("Photoshop 3.0") + [0], "IPTC"), (0xEE, ascii("Adobe"), "Adobe"),
    ]
    /// The APPn that stay as they are; the JFIF stays too, without a thumbnail, and the Exif is written anew.
    fileprivate static let jpegKeptApps: Set<String> = ["ICC", "Adobe"]

    static func isSOF(_ marker: UInt8) -> Bool {
        return (0xC0...0xCF).contains(marker) && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
    }

    struct Segment {
        let marker: UInt8
        let start: Int
        let end: Int
    }

    /// The segments of the first picture of a JPEG, SOI to EOI, each from the 0xFF of its marker (fill bytes before a
    /// marker are no part of anything) to its end; an SOS ends where its entropy-coded data does. `Unreadable` when the
    /// file is not a whole JPEG with a frame and a scan.
    fileprivate static func jpegFrame(_ d: Bytes) throws -> [Segment] {
        let n = d.count
        guard n >= 4, d.base[0] == 0xFF, d.base[1] == soi else {
            throw Unreadable(reason: "not a JPEG")
        }
        var out = [Segment(marker: soi, start: 0, end: 2)]
        var i = 2
        var frame = false
        var scan = false
        while true {
            guard i < n, d.base[i] == 0xFF else {
                throw Unreadable(reason: "no marker")
            }
            while i + 1 < n && d.base[i + 1] == 0xFF {
                i += 1
            }
            guard i + 1 < n else {
                throw Unreadable(reason: "cut after a marker's 0xFF")
            }
            let marker = d.base[i + 1]
            if marker == eoi {
                guard frame && scan else {
                    throw Unreadable(reason: "no frame or no scan before EOI")
                }
                out.append(Segment(marker: eoi, start: i, end: i + 2))
                return out
            }
            if marker == 0x00 || marker == 0x01 || marker == soi || (0xD0...0xD7).contains(marker) {
                throw Unreadable(reason: "marker out of place")
            }
            guard i + 4 <= n else {
                throw Unreadable(reason: "cut in a segment's length")
            }
            let length = d.u16(i + 2)
            let end = i + 2 + length
            guard length >= 2, end <= n else {
                throw Unreadable(reason: "segment goes past the end")
            }
            if marker == sos {
                scan = true
                let j = try scanEnd(d, from: end)
                out.append(Segment(marker: sos, start: i, end: j))
                i = j
                continue
            }
            if isSOF(marker) {
                frame = true
            }
            out.append(Segment(marker: marker, start: i, end: end))
            i = end
        }
    }

    /// Where the entropy-coded data that starts at `from` ends: at the first 0xFF that is not a stuffed 0xFF 00 or a
    /// restart marker.
    private static func scanEnd(_ d: Bytes, from: Int) throws -> Int {
        let n = d.count
        guard let start = d.base.baseAddress else {
            throw Unreadable(reason: "cut in a scan")
        }
        var j = from
        while true {
            guard j + 1 < n else {
                throw Unreadable(reason: "cut in a scan")
            }
            if d.base[j] == 0xFF {
                let next = d.base[j + 1]
                if !(next == 0x00 || (0xD0...0xD7).contains(next)) {
                    return j
                }
                j += 2
                continue
            }
            // The next 0xFF, as a byte-by-byte walk would reach it.
            guard let found = memchr(start + j, 0xFF, n - j) else {
                throw Unreadable(reason: "cut in a scan")
            }
            j = UnsafeRawPointer(start).distance(to: UnsafeRawPointer(found))
        }
    }

    /// The name of a segment: an APPn by what its payload starts with ("Exif", "XMP", "ICC", ... or "APP<n>").
    fileprivate static func jpegLabel(_ d: Bytes, _ segment: Segment) -> String {
        let payloadStart = segment.start + 4
        for (app, prefix, name) in appIDs where segment.marker == app {
            if payloadStart + prefix.count <= segment.end && d.equals(payloadStart, prefix) {
                return name
            }
        }
        if (0xE0...0xEF).contains(segment.marker) {
            return "APP\(segment.marker - 0xE0)"
        }
        switch segment.marker {
            case soi: return "SOI"
            case eoi: return "EOI"
            case sos: return "SOS"
            case 0xDB: return "DQT"
            case 0xC4: return "DHT"
            case 0xDD: return "DRI"
            case 0xCC: return "DAC"
            case 0xDC: return "DNL"
            case 0xFE: return "COM"
            default:
                return isSOF(segment.marker) ? "SOF\(segment.marker - 0xC0)" : String(format: "0x%02X", segment.marker)
        }
    }

    private static func isMetadataMarker(_ marker: UInt8) -> Bool {
        return (0xE0...0xEF).contains(marker) || marker == 0xFE
    }

    /// The JFIF APP0 as it goes: as it is without a thumbnail, its first 12 payload bytes and two zero sides with one,
    /// nothing when it is too short to be a JFIF.
    private static func jfifKept(_ d: Bytes, _ segment: Segment) -> [UInt8] {
        let payload = d.array(segment.start + 4, segment.end)
        guard payload.count >= 14 else {
            return []
        }
        let plain = Array(payload[0..<12]) + [0, 0]
        if payload == plain {
            return d.array(segment.start, segment.end)
        }
        return [0xFF, 0xE0] + be16(2 + plain.count) + plain
    }

    static func jpegExifSegment(_ orientation: Int) -> [UInt8] {
        let body = exifID + orientationTIFF(orientation)
        return [0xFF, 0xE1] + be16(2 + body.count) + body
    }

    /// A JPEG as it may go (section 3.1): SOI; the first JFIF APP0 without a thumbnail; an Exif APP1 with the orientation
    /// alone when the first Exif says one other than 1; then, in their order, every segment of the first picture but the
    /// APPn and COM segments, except the ICC profile and Adobe, which stay as they are; then EOI, nothing after it.
    fileprivate static func stripJPEG(_ d: Bytes) throws -> [UInt8] {
        let segments = try jpegFrame(d)
        var orientation: Int?
        var jfif: [UInt8]?
        var rest: [UInt8] = []
        rest.reserveCapacity(d.count)
        for segment in segments.dropFirst() {
            let label = jpegLabel(d, segment)
            if label == "Exif" && orientation == nil {
                orientation = tiffOrientation(d.window(segment.start + 4 + exifID.count, segment.end))
            }
            if label == "JFIF" {
                if jfif == nil {
                    jfif = jfifKept(d, segment)
                }
                continue
            }
            if !isMetadataMarker(segment.marker) || jpegKeptApps.contains(label) {
                rest += d.base[segment.start..<segment.end]
            }
        }
        let turn = orientation ?? 1
        return [0xFF, 0xD8] + (jfif ?? []) + (turn != 1 ? jpegExifSegment(turn) : []) + rest
    }

    // MARK: - PNG (section 3.2)

    static let pngSignature: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]
    /// What draws the picture; every other chunk goes (tEXt, zTXt, iTXt, eXIf, tIME, private ones).
    static let pngKept: Set<String> = ["IHDR", "PLTE", "IDAT", "IEND", "tRNS", "cHRM", "gAMA", "iCCP", "sBIT", "sRGB",
                                       "cICP", "mDCV", "cLLI", "mDCv", "cLLi", "bKGD", "pHYs", "sPLT", "hIST", "acTL",
                                       "fcTL", "fdAT"]

    struct Chunk {
        let kind: String
        let start: Int
        let end: Int
    }

    /// The chunks of a PNG, IHDR first to IEND; `Unreadable` when it is not whole.
    fileprivate static func pngChunks(_ d: Bytes) throws -> [Chunk] {
        guard d.equals(0, pngSignature) else {
            throw Unreadable(reason: "not a PNG")
        }
        var out: [Chunk] = []
        var i = pngSignature.count
        while true {
            guard i + 12 <= d.count else {
                throw Unreadable(reason: "cut before IEND")
            }
            let length = d.u32(i)
            let name = d.array(i + 4, i + 8)
            let end = i + 12 + length
            let letters = name.allSatisfy { (0x41...0x5A).contains($0) || (0x61...0x7A).contains($0) }
            guard end <= d.count, letters, let kind = String(bytes: name, encoding: .ascii) else {
                throw Unreadable(reason: "chunk goes past the end or has no name")
            }
            if out.isEmpty && kind != "IHDR" {
                throw Unreadable(reason: "IHDR is not first")
            }
            out.append(Chunk(kind: kind, start: i, end: end))
            if kind == "IEND" {
                return out
            }
            i = end
        }
    }

    static func pngChunk(_ kind: String, _ body: [UInt8]) -> [UInt8] {
        let named = ascii(kind) + body
        return be32(body.count) + named + be32(Int(crc32(named)))
    }

    /// A PNG as it may go (section 3.2): the signature, IHDR, an eXIf with the orientation alone when the first eXIf
    /// says one other than 1, then the chunks of `pngKept` in their order, to IEND, nothing after it.
    fileprivate static func stripPNG(_ d: Bytes) throws -> [UInt8] {
        let chunks = try pngChunks(d)
        var orientation: Int?
        var kept: [[UInt8]] = []
        for chunk in chunks {
            if chunk.kind == "eXIf" && orientation == nil {
                orientation = tiffOrientation(d.window(chunk.start + 8, chunk.end - 4))
            }
            if pngKept.contains(chunk.kind) {
                kept.append(d.array(chunk.start, chunk.end))
            }
        }
        let turn = orientation ?? 1
        let exif = turn != 1 ? pngChunk("eXIf", orientationTIFF(turn)) : []
        return pngSignature + kept[0] + exif + kept.dropFirst().flatMap { $0 }
    }

    // MARK: - GIF (section 3.3)

    /// How often it loops, and its colour profile.
    fileprivate static let gifKeptApps: [[UInt8]] = [ascii("NETSCAPE2.0"), ascii("ANIMEXTS1.0"), ascii("ICCRGBG1012")]

    /// A GIF as it may go (section 3.3): its header, screen and colours, its pictures, the graphic control and plain text
    /// extensions, the application extensions of `gifKeptApps`; no comment, no other application extension, nothing
    /// after the trailer.
    fileprivate static func stripGIF(_ d: Bytes) throws -> [UInt8] {
        let n = d.count
        guard n >= 13, d.equals(0, ascii("GIF87a")) || d.equals(0, ascii("GIF89a")) else {
            throw Unreadable(reason: "not a GIF")
        }
        func colours(_ flags: UInt8) -> Int {
            return flags & 0x80 != 0 ? 3 * (1 << (Int(flags & 7) + 1)) : 0
        }
        func blocks(_ from: Int) throws -> Int {
            var j = from
            while true {
                guard j < n else {
                    throw Unreadable(reason: "cut in data sub-blocks")
                }
                let size = Int(d.base[j])
                j += 1 + size
                if size == 0 {
                    return j
                }
            }
        }
        var i = 13 + colours(d.base[10])
        var out = d.array(0, i)
        while true {
            guard i < n else {
                throw Unreadable(reason: "no trailer")
            }
            let block = d.base[i]
            let j: Int
            if block == 0x3B {
                return out + [0x3B]
            }
            else if block == 0x2C {
                guard i + 11 <= n else {
                    throw Unreadable(reason: "cut in an image descriptor")
                }
                j = try blocks(i + 10 + colours(d.base[i + 9]) + 1)
                out += d.array(i, j)
            }
            else if block == 0x21 {
                guard i + 2 <= n else {
                    throw Unreadable(reason: "cut in an extension")
                }
                let label = d.base[i + 1]
                j = try blocks(i + 2)
                let isApp = label == 0xFF && i + 2 < n && d.base[i + 2] == 11
                let app = isApp ? d.array(i + 3, i + 14) : nil
                if label == 0xF9 || label == 0x01 || app.map({ gifKeptApps.contains($0) }) == true {
                    out += d.array(i, j)
                }
            }
            else {
                throw Unreadable(reason: "unknown block")
            }
            i = j
        }
    }

    // MARK: - WebP (section 3.4)

    fileprivate static let webpKept: [[UInt8]] = ["VP8 ", "VP8L", "VP8X", "ANIM", "ANMF", "ALPH", "ICCP"].map(ascii)
    static let vp8xExifAndXMP: UInt8 = 0x08 | 0x04

    /// A WebP as it may go (section 3.4): the chunks of `webpKept` in their order, the flags of EXIF and XMP cleared in
    /// VP8X, the size of the RIFF counted again, nothing after it.
    fileprivate static func stripWebP(_ d: Bytes) throws -> [UInt8] {
        guard d.count >= 12, d.equals(0, ascii("RIFF")), d.equals(8, ascii("WEBP")) else {
            throw Unreadable(reason: "not a WebP")
        }
        let end = 8 + d.u32(4, little: true)
        guard end <= d.count, end >= 12 else {
            throw Unreadable(reason: "RIFF size past the end")
        }
        var body = ascii("WEBP")
        var i = 12
        while i < end {
            guard i + 8 <= end else {
                throw Unreadable(reason: "cut in a chunk header")
            }
            let size = d.u32(i + 4, little: true)
            let j = i + 8 + size + (size & 1)
            guard j <= end else {
                throw Unreadable(reason: "chunk goes past the RIFF")
            }
            let fourcc = d.array(i, i + 4)
            if webpKept.contains(fourcc) {
                var chunk = d.array(i, j)
                if fourcc == ascii("VP8X") && size >= 1 {
                    chunk[8] &= ~vp8xExifAndXMP
                }
                body += chunk
            }
            i = j
        }
        return ascii("RIFF") + le32(body.count) + body
    }

    // MARK: - MP4, QuickTime, 3GP, HEIF and AVIF, cleaned in place (sections 3.5 and 4)

    fileprivate static let bmffFirst: [[UInt8]] = ["ftyp", "moov", "mdat", "wide", "free", "skip"].map(ascii)
    fileprivate static let movieContainers: [[UInt8]] = ["trak", "mdia", "minf", "stbl", "edts", "dinf", "mvex",
                                                         "moof", "traf"].map(ascii)
    /// Blanked in the movie, a track, a fragment.
    fileprivate static let blanked: [[UInt8]] = ["udta", "meta", "uuid"].map(ascii)
    /// Blanked at the top; a top-level meta is blanked unless it is a picture's. mpvd: the video of a motion photo in a
    /// HEIF or an AVIF (Google's Motion Photo format), which goes as the video after a JPEG's EOI goes.
    static let blankedTop: [[UInt8]] = ["udta", "uuid", "prft", "mpvd"].map(ascii)
    /// Their creation and modification times become 0.
    fileprivate static let timed: [[UInt8]] = ["mvhd", "tkhd", "mdhd"].map(ascii)
    /// The tracks that stay: a picture (vide; pict, the pictures of an image sequence such as an animated AVIF) and a
    /// sound; every other track goes with its samples.
    static let keptHandlers: [[UInt8]] = ["vide", "soun", "pict"].map(ascii)
    static let heifHandler = ascii("pict")
    static let heifBlankedItems: [[UInt8]] = ["Exif", "mime", "uri "].map(ascii)
    static let emptyExifItem: [UInt8] = [0, 0, 0, 0] + ascii("MM") + [0x00, 0x2A] + be32(8) + [0, 0] + [0, 0, 0, 0]
    /// What a derived picture (a grid of tiles, an overlay, a tone map) is made of.
    static let heifInputs = ascii("dimg")
    /// An auxiliary picture of an item: its transparency, a depth map, a gain map, a matte.
    static let heifAuxiliary = ascii("auxl")
    /// The auxiliary pictures that stay, by the type of their auxC: the transparency of the picture.
    static let heifAlpha: [[UInt8]] = ["urn:mpeg:mpegB:cicp:systems:auxiliary:alpha",
                                       "urn:mpeg:hevc:2015:auxid:1"].map(ascii)
    /// Properties of words a person wrote (a title, a description, tags): their text goes.
    static let heifDescriptions: [[UInt8]] = ["udes"].map(ascii)
    /// The flag of an infe that says its item is not to be shown.
    static let heifHidden: UInt8 = 1
    /// The type a reference from a dropped item takes: no reader follows it.
    static let droppedReference = ascii("free")
    /// Real files nest boxes a few levels deep; a file that nests deeper is not walked (no recursion without end).
    private static let maxDepth = 32
    /// KHANDAQ (MED-16): the most of a file on the disk a walk reads at once, a top-level box it goes into (BoxFile): a
    /// movie of hours names its samples in a few megabytes. A larger one is not walked.
    static let largestBoxRead = 64 << 20

    /// One change to a file cleaned in place.
    enum Edit: Equatable {
        case write(at: Int, bytes: [UInt8])
        case zero(from: Int, to: Int)

        func apply(to out: inout [UInt8]) {
            switch self {
                case .write(let at, let bytes):
                    out.replaceSubrange(at..<(at + bytes.count), with: bytes)
                case .zero(let from, let to):
                    out.replaceSubrange(from..<to, with: [UInt8](repeating: 0, count: to - from))
            }
        }

        func write(to handle: FileHandle) throws {
            switch self {
                case .write(let at, let bytes):
                    try handle.seek(toOffset: UInt64(at))
                    try handle.write(contentsOf: Data(bytes))
                case .zero(let from, let to):
                    try handle.seek(toOffset: UInt64(from))
                    let piece = 1 << 16
                    var left = to - from
                    while left > 0 {
                        let now = min(left, piece)
                        try handle.write(contentsOf: Data(count: now))
                        left -= now
                    }
            }
        }
    }

    fileprivate struct Box {
        let kind: [UInt8]
        let start: Int
        /// The header with a uuid's 16 bytes.
        let header: Int
        /// The header without them.
        let basic: Int
        let end: Int

        var payload: Int {
            return start + header
        }

        func `is`(_ name: String) -> Bool {
            return kind == MediaMetadata.ascii(name)
        }
    }

    /// KHANDAQ (MED-16): a walk's way to the bytes of a top-level box: it hands them to the walk given, whole in memory
    /// or read by parts (BoxFile).
    fileprivate typealias BoxParts = (Box, (Bytes) throws -> Void) throws -> Void

    /// The boxes from `start` to `end`. `Unreadable` when a box goes past `end` or is shorter than its header.
    fileprivate static func bmffBoxes(_ d: Bytes, _ start: Int, _ end: Int) throws -> [Box] {
        var out: [Box] = []
        var i = start
        while i < end {
            let box = try bmffBox(d, i, end)
            out.append(box)
            i = box.end
        }
        return out
    }

    /// The box at `i` of a parent that ends at `end`, read from its header: 16 bytes at most.
    fileprivate static func bmffBox(_ d: Bytes, _ i: Int, _ end: Int) throws -> Box {
        guard i + 8 <= end else {
            throw Unreadable(reason: "cut in a box header")
        }
        var size = d.u32(i)
        let kind = d.array(i + 4, i + 8)
        var basic = 8
        if size == 1 {
            guard i + 16 <= end else {
                throw Unreadable(reason: "cut in a large size")
            }
            size = d.u64(i + 8)
            basic = 16
        }
        else if size == 0 {
            size = end - i
        }
        let header = basic + (kind == ascii("uuid") ? 16 : 0)
        guard size >= header, size <= end - i else {
            throw Unreadable(reason: "box goes past its parent")
        }
        return Box(kind: kind, start: i, header: header, basic: basic, end: i + size)
    }

    fileprivate static func child(_ d: Bytes, _ box: Box, _ name: String, skip: Int = 0) throws -> Box? {
        return try bmffBoxes(d, box.payload + skip, box.end).first { $0.is(name) }
    }

    /// A box becomes free space of the same length: its type "free", everything after its size zero.
    private static func blank(_ box: Box, _ edits: inout [Edit]) {
        edits.append(.write(at: box.start + 4, bytes: ascii("free")))
        if box.start + box.basic < box.end {
            edits.append(.zero(from: box.start + box.basic, to: box.end))
        }
    }

    private static func zeroTimes(_ d: Bytes, _ box: Box, _ edits: inout [Edit]) throws {
        let at = box.payload
        guard at < d.count else {
            throw Unreadable(reason: "a box too short for its times")
        }
        let span = try d.byte(at) == 1 ? 16 : 8
        guard at + 4 + span <= box.end else {
            throw Unreadable(reason: "a box too short for its times")
        }
        edits.append(.zero(from: at + 4, to: at + 4 + span))
    }

    /// Every sample a track's sample table names in the file, as ranges.
    private static func sampleRanges(_ d: Bytes, _ stbl: Box) throws -> [Range<Int>] {
        guard let sizesBox = try child(d, stbl, "stsz") ?? child(d, stbl, "stz2") else {
            throw Unreadable(reason: "a track to drop has no sample sizes")
        }
        var at = sizesBox.payload
        var sizes: [Int] = []
        if sizesBox.is("stsz") {
            let fixed = d.u32(at + 4)
            let count = d.u32(at + 8)
            if fixed != 0 {
                // A track of tens of millions of samples is no track a phone writes.
                guard count <= 1 << 26 else {
                    throw Unreadable(reason: "too many samples")
                }
                sizes = [Int](repeating: fixed, count: count)
            }
            else {
                guard count <= (sizesBox.end - (at + 12)) / 4 else {
                    throw Unreadable(reason: "sample sizes past their box")
                }
                sizes = (0..<count).map { d.u32(at + 12 + 4 * $0) }
            }
        }
        else {
            let bits = d.uint(at + 7, 1)
            let count = d.u32(at + 8)
            let room = sizesBox.end - (at + 12)
            switch bits {
                case 16:
                    guard count <= room / 2 else {
                        throw Unreadable(reason: "sample sizes past their box")
                    }
                    sizes = (0..<count).map { d.u16(at + 12 + 2 * $0) }
                case 8:
                    guard count <= room else {
                        throw Unreadable(reason: "sample sizes past their box")
                    }
                    sizes = (0..<count).map { d.uint(at + 12 + $0, 1) }
                case 4:
                    guard (count + 1) / 2 <= room else {
                        throw Unreadable(reason: "sample sizes past their box")
                    }
                    sizes = (0..<count).map { k in (d.uint(at + 12 + k / 2, 1) >> (k % 2 == 0 ? 4 : 0)) & 15 }
                default:
                    throw Unreadable(reason: "stz2 field size")
            }
        }
        if sizes.isEmpty {
            return []
        }
        let offsetsBox = try child(d, stbl, "stco") ?? child(d, stbl, "co64")
        let runsBox = try child(d, stbl, "stsc")
        guard let chunks = offsetsBox, let runsTable = runsBox else {
            throw Unreadable(reason: "a track to drop has no chunk offsets or no sample-to-chunk")
        }
        at = chunks.payload
        let wide = chunks.is("co64")
        let width = wide ? 8 : 4
        let chunkCount = d.u32(at + 4)
        guard chunkCount <= (chunks.end - (at + 8)) / width else {
            throw Unreadable(reason: "chunk offsets past their box")
        }
        let offsets = (0..<chunkCount).map { k in wide ? d.u64(at + 8 + 8 * k) : d.u32(at + 8 + 4 * k) }
        at = runsTable.payload
        let runCount = d.u32(at + 4)
        guard runCount <= (runsTable.end - (at + 8)) / 12 else {
            throw Unreadable(reason: "sample-to-chunk past its box")
        }
        let runs = (0..<runCount).map { k in (first: d.u32(at + 8 + 12 * k), count: d.u32(at + 12 + 12 * k)) }
        var ranges: [Range<Int>] = []
        var sample = 0
        for (index, start) in offsets.enumerated() {
            var perChunk = 0
            for run in runs where run.first <= index + 1 {
                perChunk = run.count
            }
            var offset = start
            var taken = 0
            while taken < perChunk && sample < sizes.count {
                ranges.append(offset..<(offset + sizes[sample]))
                offset += sizes[sample]
                sample += 1
                taken += 1
            }
        }
        guard sample == sizes.count else {
            throw Unreadable(reason: "the sample table names fewer samples than it sizes")
        }
        return ranges
    }

    /// An ISO meta is a full box (version and flags before its children); a QuickTime one is not: its first child's
    /// type stands where an ISO meta has the type of its hdlr.
    private static func isFullMeta(_ d: Bytes, _ box: Box) -> Bool {
        let at = box.payload
        return at + 8 <= box.end && !d.equals(at + 4, ascii("hdlr"))
    }

    /// The handler type of a track (its mdia's hdlr) or of a meta (its own hdlr).
    private static func handler(_ d: Bytes, _ box: Box) throws -> [UInt8]? {
        let holder = box.is("trak") ? try child(d, box, "mdia") : box
        guard let found = holder else {
            return nil
        }
        let start = found.payload + (found.is("meta") && isFullMeta(d, found) ? 4 : 0)
        for inner in try bmffBoxes(d, start, found.end) where inner.is("hdlr") {
            return d.array(inner.payload + 8, inner.payload + 12)
        }
        return nil
    }

    /// True for a track of pictures or sounds.
    private static func keepsTrack(_ d: Bytes, _ trak: Box) throws -> Bool {
        guard let kind = try handler(d, trak) else {
            return false
        }
        return keptHandlers.contains(kind)
    }

    /// Within the movie (or a fragment): metadata boxes blanked, times zeroed, a track of another kind than picture and
    /// sound dropped (its box blanked, its samples kept in `dropped` to be zeroed).
    private static func cleanMovie(_ d: Bytes, _ box: Box, _ edits: inout [Edit], _ dropped: inout [Range<Int>],
                                   depth: Int) throws {
        guard depth < maxDepth else {
            throw Unreadable(reason: "boxes nested too deep")
        }
        for found in try bmffBoxes(d, box.payload, box.end) {
            if blanked.contains(found.kind) {
                blank(found, &edits)
            }
            else if timed.contains(found.kind) {
                try zeroTimes(d, found, &edits)
            }
            else if found.is("trak"), try !keepsTrack(d, found) {
                let mdia = try child(d, found, "mdia")
                let minf = try mdia.flatMap { try child(d, $0, "minf") }
                let stbl = try minf.flatMap { try child(d, $0, "stbl") }
                if let table = stbl {
                    dropped += try sampleRanges(d, table)
                }
                blank(found, &edits)
            }
            else if movieContainers.contains(found.kind) {
                try cleanMovie(d, found, &edits, &dropped, depth: depth + 1)
            }
        }
    }

    private struct ItemPlace {
        let method: Int
        let reference: Int
        let base: Int
        let extents: [(offset: Int, length: Int)]
    }

    /// A reference between items (iref): its box, the item it is from and the items it is to.
    private struct ItemReference {
        let box: Box
        let from: Int
        let to: [Int]
    }

    /// What `cleanHEIF` reads in a picture's meta (section 3.5.1, heif_layout): the type and the infe of each item
    /// (iinf), its place (iloc), the primary item (pitm), the references between items (iref), the properties (ipco)
    /// and which an item has (ipma), the entity groups (grpl) and the item data box (idat).
    private struct HeifLayout {
        var types: [Int: [UInt8]] = [:]
        /// Where the body (version, flags) of each item's infe starts.
        var infes: [Int: Int] = [:]
        var places: [Int: ItemPlace] = [:]
        var primary: Int?
        var references: [ItemReference] = []
        var ipco: Box?
        /// The boxes of ipco, in order: property index k is properties[k - 1]; 0 is none.
        var properties: [Box] = []
        var associations: [Int: [Int]] = [:]
        /// The entity groups (grpl) and the entities each names.
        var groups: [(box: Box, entities: [Int])] = []
        var idat: Box?
    }

    /// `Unreadable` when a field that ends at `upTo` lies past the end of its box.
    private static func need(_ box: Box, _ upTo: Int) throws {
        guard upTo <= box.end else {
            throw Unreadable(reason: "a box too short for its fields")
        }
    }

    /// The layout of a picture's meta (a full box); `Unreadable` when one of its boxes cannot be walked.
    private static func heifLayout(_ d: Bytes, _ meta: Box) throws -> HeifLayout {
        var layout = HeifLayout()
        for box in try bmffBoxes(d, meta.payload + 4, meta.end) {
            let at = box.payload
            if box.is("pitm") || box.is("iref") || box.is("iinf") {
                // A full box: its version and flags.
                try need(box, at + 4)
            }
            if box.is("pitm") && layout.primary == nil {
                let size = try d.byte(at) == 0 ? 2 : 4
                try need(box, at + 4 + size)
                layout.primary = d.uint(at + 4, size)
            }
            else if box.is("idat") && layout.idat == nil {
                layout.idat = box
            }
            else if box.is("iref") {
                let size = try d.byte(at) == 0 ? 2 : 4
                for reference in try bmffBoxes(d, at + 4, box.end) {
                    let p = reference.payload
                    try need(reference, p + size + 2)
                    let count = d.u16(p + size)
                    try need(reference, p + size + 2 + count * size)
                    let to = (0..<count).map { d.uint(p + size + 2 + $0 * size, size) }
                    layout.references.append(ItemReference(box: reference, from: d.uint(p, size), to: to))
                }
            }
            else if box.is("iprp") {
                for inner in try bmffBoxes(d, at, box.end) {
                    let body = inner.payload
                    if inner.is("ipco") && layout.ipco == nil {
                        layout.ipco = inner
                        layout.properties = try bmffBoxes(d, body, inner.end)
                    }
                    else if inner.is("ipma") {
                        try need(inner, body + 8)
                        let size = try d.byte(body) < 1 ? 2 : 4
                        let wide = try d.byte(body + 3) & 1 != 0
                        var p = body + 8
                        for _ in 0..<d.u32(body + 4) {
                            try need(inner, p + size + 1)
                            let item = d.uint(p, size)
                            let count = Int(try d.byte(p + size))
                            p += size + 1
                            try need(inner, p + count * (wide ? 2 : 1))
                            for _ in 0..<count {
                                let index = wide ? d.u16(p) & 0x7FFF : Int(try d.byte(p) & 0x7F)
                                layout.associations[item, default: []].append(index)
                                p += wide ? 2 : 1
                            }
                        }
                    }
                }
            }
            else if box.is("grpl") {
                for group in try bmffBoxes(d, at, box.end) where !group.is("free") && !group.is("skip") {
                    let p = group.payload
                    try need(group, p + 12)
                    let count = d.u32(p + 8)
                    try need(group, p + 12 + 4 * count)
                    layout.groups.append((box: group, entities: (0..<count).map { d.u32(p + 12 + 4 * $0) }))
                }
            }
            else if box.is("iinf") {
                let version = try d.byte(at)
                let first = at + 4 + (version == 0 ? 2 : 4)
                for infe in try bmffBoxes(d, first, box.end) {
                    let p = infe.payload
                    try need(infe, p + 6)
                    let v = try d.byte(p)
                    let item: Int
                    if v >= 2 {
                        item = v == 2 ? d.u16(p + 4) : d.u32(p + 4)
                        let typeAt = v == 2 ? p + 8 : p + 10
                        try need(infe, typeAt + 4)
                        layout.types[item] = d.array(typeAt, typeAt + 4)
                    }
                    else {
                        item = d.u16(p + 4)
                        layout.types[item] = ascii("mime")
                    }
                    layout.infes[item] = p
                }
            }
            else if box.is("iloc") {
                let version = try d.byte(at)
                let sizes1 = try d.byte(at + 4)
                let sizes2 = try d.byte(at + 5)
                let offsetSize = Int(sizes1 >> 4)
                let lengthSize = Int(sizes1 & 15)
                let baseSize = Int(sizes2 >> 4)
                let indexSize = version == 1 || version == 2 ? Int(sizes2 & 15) : 0
                guard [offsetSize, lengthSize, baseSize, indexSize].allSatisfy({ [0, 4, 8].contains($0) }) else {
                    throw Unreadable(reason: "iloc field size")
                }
                var p = at + 6
                func take(_ size: Int) throws -> Int {
                    guard p <= box.end else {
                        throw Unreadable(reason: "iloc goes past its box")
                    }
                    let value = size == 0 ? 0 : (size == 8 ? d.u64(p) : d.uint(p, size))
                    p += size
                    return value
                }
                let count = try take(version < 2 ? 2 : 4)
                for _ in 0..<count {
                    let item = try take(version < 2 ? 2 : 4)
                    var method = 0
                    if version == 1 || version == 2 {
                        method = try take(2) & 15
                    }
                    let reference = try take(2)
                    let base = try take(baseSize)
                    var extents: [(offset: Int, length: Int)] = []
                    let extentCount = try take(2)
                    for _ in 0..<extentCount {
                        _ = try take(indexSize)
                        let offset = try take(offsetSize)
                        let length = try take(lengthSize)
                        extents.append((offset: offset, length: length))
                    }
                    layout.places[item] = ItemPlace(method: method, reference: reference, base: base, extents: extents)
                }
                guard p <= box.end else {
                    throw Unreadable(reason: "iloc goes past its box")
                }
            }
        }
        guard layout.associations.values.allSatisfy({ $0.allSatisfy { $0 <= layout.properties.count } }) else {
            throw Unreadable(reason: "an association names a property past ipco")
        }
        return layout
    }

    /// The type of the auxC property of an item (its URN up to its NUL), or nil when it has none.
    private static func auxiliaryType(_ d: Bytes, _ layout: HeifLayout, _ item: Int) -> [UInt8]? {
        for index in layout.associations[item] ?? [] where index != 0 {
            let property = layout.properties[index - 1]
            if property.is("auxC") {
                let body = property.payload + 4
                guard body <= property.end else {
                    return []
                }
                return Array(d.array(body, property.end).prefix { $0 != 0 })
            }
        }
        return nil
    }

    /// The items of the picture shown (section 3.5.1, heif_kept): the primary item, every item an item of the set takes
    /// as an input (dimg: the tiles of a grid, the inputs of an overlay or a tone map), and every auxiliary picture of an
    /// item of the set (auxl) that is its transparency (`heifAlpha`), until the set grows no more.
    private static func heifKept(_ d: Bytes, _ layout: HeifLayout) throws -> Set<Int> {
        guard let primary = layout.primary, let type = layout.types[primary], !heifBlankedItems.contains(type) else {
            throw Unreadable(reason: "a picture without a primary item that is a picture")
        }
        var kept: Set<Int> = [primary]
        var grown = true
        while grown {
            grown = false
            for reference in layout.references {
                var more: Set<Int> = []
                if reference.box.kind == heifInputs && kept.contains(reference.from) {
                    more = Set(reference.to).subtracting(kept)
                }
                else if reference.box.kind == heifAuxiliary, !kept.contains(reference.from),
                        !kept.isDisjoint(with: reference.to),
                        let type = auxiliaryType(d, layout, reference.from), heifAlpha.contains(type) {
                    more = [reference.from]
                }
                if !more.isEmpty {
                    kept.formUnion(more)
                    grown = true
                }
            }
        }
        return kept
    }

    /// The bytes of a placed item in the file; `Unreadable` when they are not all in it: in another file, built from
    /// another item (construction method 2), or of an extent of no length (to the end) or past its place.
    private static func heifRanges(_ d: Bytes, _ layout: HeifLayout, _ place: ItemPlace) throws -> [Range<Int>] {
        guard place.reference == 0, place.method == 0 || place.method == 1, place.method == 0 || layout.idat != nil else {
            throw Unreadable(reason: "an item is not in this file")
        }
        let low = place.method == 0 ? 0 : (layout.idat?.payload ?? 0)
        let high = place.method == 0 ? d.count : (layout.idat?.end ?? 0)
        var ranges: [Range<Int>] = []
        for extent in place.extents {
            // Every value is below 2^60 (Bytes): the sum does not overflow.
            let begin = low + place.base + extent.offset
            guard extent.length != 0, begin + extent.length <= high else {
                throw Unreadable(reason: "an item has an extent of no length or past its place")
            }
            ranges.append(begin..<(begin + extent.length))
        }
        return ranges
    }

    /// The three sets of section 3.5.1 (heif_parts): the items of the picture shown, the metadata items (Exif, XMP, any
    /// mime or uri item) and every other item, dropped: a thumbnail, an auxiliary picture other than the transparency
    /// (a depth map, a gain map, a matte), a tone map, another picture.
    private static func heifSets(_ d: Bytes, _ layout: HeifLayout) throws
        -> (kept: Set<Int>, metadata: Set<Int>, dropped: Set<Int>) {
        let kept = try heifKept(d, layout)
        let metadata = Set(layout.types.filter { heifBlankedItems.contains($0.value) }.keys)
        let dropped = Set(layout.types.keys).subtracting(kept).subtracting(metadata)
        return (kept.subtracting(metadata), metadata, dropped)
    }

    /// The items of the picture of a HEIF or an AVIF as the cleaner reads them, each in ascending order (section 3.5.1):
    /// kept, metadata and dropped; and, read from the same bytes, the items whose infe says hidden and the references
    /// as "type from>to,to".
    struct HeifParts: Equatable {
        let kept: [Int]
        let metadata: [Int]
        let dropped: [Int]
        let hidden: [Int]
        let references: [String]
    }

    /// The parts of the picture of `data` by its first top-level meta; `Unreadable` when it has none or it cannot be
    /// read.
    static func heifParts(_ data: Data) throws -> HeifParts {
        return try data.withUnsafeBytes { (raw: UnsafeRawBufferPointer) throws -> HeifParts in
            let d = Bytes(raw.bindMemory(to: UInt8.self))
            guard let meta = try bmffBoxes(d, 0, d.count).first(where: { $0.is("meta") }) else {
                throw Unreadable(reason: "no meta")
            }
            let layout = try heifLayout(d, meta)
            let sets = try heifSets(d, layout)
            let hidden = try layout.infes.keys.sorted().filter { try d.byte(layout.infes[$0, default: 0] + 3) & 1 != 0 }
            let references = layout.references.map { reference -> String in
                let type = String(decoding: reference.box.kind, as: UTF8.self)
                return "\(type) \(reference.from)>" + reference.to.map(String.init).joined(separator: ",")
            }
            return HeifParts(kept: sets.kept.sorted(), metadata: sets.metadata.sorted(), dropped: sets.dropped.sorted(),
                             hidden: hidden, references: references)
        }
    }

    /// The byte at `at` as the edits made so far leave it, the last one that covers it counting.
    private static func byteAfter(_ d: Bytes, _ edits: [Edit], _ at: Int) throws -> UInt8 {
        var value = try d.byte(at)
        for edit in edits {
            switch edit {
                case .write(let from, let bytes) where from <= at && at < from + bytes.count:
                    value = bytes[at - from]
                case .zero(let from, let to) where from <= at && at < to:
                    value = 0
                default:
                    break
            }
        }
        return value
    }

    /// A HEIF or AVIF picture cleaned in place (section 3.5.1, clean_heif), in this order: (1) the bytes of every
    /// metadata item and every dropped item emptied where iloc places them: an Exif item takes `emptyExifItem` and zeros,
    /// any other zeros; every item with a place must be in this file, and no byte emptied may be a byte of a kept item;
    /// (2) every dropped item hidden (`heifHidden` in the flags of its infe); (3) every reference from a dropped item
    /// (iref) takes the type `droppedReference`; (4) every entity group (grpl) that names a dropped item becomes free
    /// space; (5) the text of every description property (udes) becomes zeros: every byte after its version and flags.
    /// The picture, its tiles, its transparency, its turn (irot, imir), its colour (colr) and every other property stay.
    private static func cleanHEIF(_ d: Bytes, _ meta: Box, _ edits: inout [Edit]) throws {
        let layout = try heifLayout(d, meta)
        let (kept, metadata, dropped) = try heifSets(d, layout)
        var places: [Int: [Range<Int>]] = [:]
        for item in layout.places.keys.sorted() {
            if let place = layout.places[item] {
                places[item] = try heifRanges(d, layout, place)
            }
        }
        let keptRanges = kept.sorted().flatMap { places[$0] ?? [] }
        for item in metadata.union(dropped).sorted() {
            guard let ranges = places[item] else {
                throw Unreadable(reason: "an item has no place")
            }
            guard !ranges.contains(where: { range in keptRanges.contains { $0.overlaps(range) } }) else {
                throw Unreadable(reason: "an item shares bytes with the picture")
            }
            let total = ranges.reduce(0) { $0 + $1.count }
            let head = layout.types[item] == ascii("Exif") && total >= emptyExifItem.count ? emptyExifItem : []
            var k = 0
            for range in ranges {
                let written = max(0, min(range.count, head.count - k))
                if written > 0 {
                    edits.append(.write(at: range.lowerBound, bytes: Array(head[k..<(k + written)])))
                }
                if written < range.count {
                    edits.append(.zero(from: range.lowerBound + written, to: range.upperBound))
                }
                k += range.count
            }
        }
        for item in dropped.sorted() {
            guard let infe = layout.infes[item] else {
                continue
            }
            let flags = try byteAfter(d, edits, infe + 3)
            edits.append(.write(at: infe + 3, bytes: [flags | heifHidden]))
        }
        for reference in layout.references where dropped.contains(reference.from) {
            edits.append(.write(at: reference.box.start + 4, bytes: droppedReference))
        }
        for group in layout.groups where !dropped.isDisjoint(with: group.entities) {
            blank(group.box, &edits)
        }
        for property in layout.properties where heifDescriptions.contains(property.kind) {
            let body = property.payload + 4
            if property.end > body {
                edits.append(.zero(from: body, to: property.end))
            }
        }
    }

    /// An ISO base media file as it may go (section 3.5), as the edits that make it: the same length, every offset where
    /// it was. In the movie, each track and each fragment, udta, meta and uuid become free space; the times of mvhd,
    /// tkhd and mdhd become 0; a track that is not a picture or a sound becomes free space and its samples zeros. At the
    /// top, udta, uuid, prft and mpvd become free space, and a meta too unless it is a picture's, which keeps only the
    /// picture it shows (`cleanHEIF`).
    fileprivate static func bmffEdits(_ d: Bytes) throws -> [Edit] {
        return try bmffEdits(top: try bmffBoxes(d, 0, d.count)) { _, walk in
            try walk(d)
        }
    }

    /// `bmffEdits` from the top-level boxes of the file (`top`) and the bytes of those it goes into (a movie, a
    /// fragment, a meta), which `part` hands to its walk.
    fileprivate static func bmffEdits(top: [Box], _ part: BoxParts) throws -> [Edit] {
        var edits: [Edit] = []
        var dropped: [Range<Int>] = []
        for box in top {
            if box.is("moov") || box.is("moof") {
                try part(box) { d in
                    try cleanMovie(d, box, &edits, &dropped, depth: 0)
                }
            }
            else if blankedTop.contains(box.kind) {
                blank(box, &edits)
            }
            else if box.is("meta") {
                try part(box) { d in
                    let picture = try handler(d, box) == heifHandler
                    if picture && isFullMeta(d, box) {
                        try cleanHEIF(d, box, &edits)
                    }
                    else {
                        blank(box, &edits)
                    }
                }
            }
        }
        if !dropped.isEmpty && top.contains(where: { $0.is("moof") }) {
            throw Unreadable(reason: "a fragmented file with a track to drop")
        }
        let payloads = top.filter { $0.is("mdat") }.map { $0.payload...$0.end }
        for range in dropped {
            guard payloads.contains(where: { $0.contains(range.lowerBound) && $0.contains(range.upperBound) }) else {
                throw Unreadable(reason: "a sample of a track to drop lies outside the media data")
            }
            if !range.isEmpty {
                edits.append(.zero(from: range.lowerBound, to: range.upperBound))
            }
        }
        return edits
    }

    // MARK: - Bytes

    static func ascii(_ text: String) -> [UInt8] {
        return Array(text.utf8)
    }

    static func be16(_ value: Int) -> [UInt8] {
        return [UInt8((value >> 8) & 0xFF), UInt8(value & 0xFF)]
    }

    static func be32(_ value: Int) -> [UInt8] {
        return [UInt8((value >> 24) & 0xFF), UInt8((value >> 16) & 0xFF), UInt8((value >> 8) & 0xFF), UInt8(value & 0xFF)]
    }

    static func le32(_ value: Int) -> [UInt8] {
        return be32(value).reversed()
    }

    private static let crcTable: [UInt32] = (0..<256).map { n -> UInt32 in
        var c = UInt32(n)
        for _ in 0..<8 {
            c = c & 1 != 0 ? 0xEDB88320 ^ (c >> 1) : c >> 1
        }
        return c
    }

    /// The CRC-32 of PNG (and zlib).
    static func crc32(_ bytes: [UInt8]) -> UInt32 {
        var c: UInt32 = 0xFFFFFFFF
        for byte in bytes {
            c = crcTable[Int((c ^ UInt32(byte)) & 0xFF)] ^ (c >> 8)
        }
        return c ^ 0xFFFFFFFF
    }
}

/// The bytes of a file as the walks read them: a value past the end reads as the bytes there are, as a slice in the
/// reference does; a single byte past it is `Unreadable`. Values of 64 bits are held below 2^60, so that no sum of a
/// few of them overflows (a file of that size cannot be).
/// KHANDAQ (MED-16): or a part of a file read alone (BoxFile), `base` from `origin` on: every place is the file's own,
/// `count` the file's length, and a place outside the part reads as one past the end. Bytes held whole start at 0.
fileprivate struct Bytes {
    let base: UnsafeBufferPointer<UInt8>
    let origin: Int
    let count: Int

    init(_ base: UnsafeBufferPointer<UInt8>, origin: Int = 0, count: Int? = nil) {
        self.base = base
        self.origin = origin
        self.count = count ?? origin + base.count
    }

    /// Where the bytes held end.
    private var held: Int {
        return origin + base.count
    }

    func byte(_ at: Int) throws -> UInt8 {
        guard at >= origin, at < held else {
            throw MediaMetadata.Unreadable(reason: "read past the end")
        }
        return base[at - origin]
    }

    func uint(_ at: Int, _ size: Int, little: Bool = false) -> Int {
        guard at >= origin, at < held else {
            return 0
        }
        let end = min(at + size, held)
        var value: UInt64 = 0
        if little {
            for k in stride(from: end - 1, through: at, by: -1) {
                value = value << 8 | UInt64(base[k - origin])
            }
        }
        else {
            for k in at..<end {
                value = value << 8 | UInt64(base[k - origin])
            }
        }
        return Int(min(value, UInt64(1) << 60))
    }

    func u16(_ at: Int, little: Bool = false) -> Int {
        return uint(at, 2, little: little)
    }

    func u32(_ at: Int, little: Bool = false) -> Int {
        return uint(at, 4, little: little)
    }

    func u64(_ at: Int) -> Int {
        return uint(at, 8)
    }

    /// The bytes from `from` to `to`, of those there are.
    func array(_ from: Int, _ to: Int) -> [UInt8] {
        let low = max(origin, min(from, held))
        let high = max(low, min(to, held))
        return Array(base[(low - origin)..<(high - origin)])
    }

    /// A view of the bytes from `from` to `to`, of those there are.
    func window(_ from: Int, _ to: Int) -> Bytes {
        let low = max(origin, min(from, held))
        let high = max(low, min(to, held))
        return Bytes(UnsafeBufferPointer(rebasing: base[(low - origin)..<(high - origin)]))
    }

    /// True when the bytes at `at` are `literal`, all of them there.
    func equals(_ at: Int, _ literal: [UInt8]) -> Bool {
        guard at >= origin, at + literal.count <= held else {
            return false
        }
        for (k, byte) in literal.enumerated() where base[at - origin + k] != byte {
            return false
        }
        return true
    }
}

/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 2): an ISO base media file on the disk, read by parts as the walks need
/// them: the header of each top-level box, and whole only a top-level box they go into (ftyp, a movie, a fragment, a
/// meta), with the few bytes after it that a field of its last box may be read from. A video of 2 GB is never read or
/// mapped whole: a mapping of all of it may not fit the address space of a phone, and Foundation then reads the file
/// whole into memory. The walks find what they find in the file held whole, but for a box to go into of more than
/// `MediaMetadata.largestBoxRead`, which is `Unreadable`.
fileprivate final class BoxFile {
    /// A field is read at most 16 bytes past the end of its box.
    private static let pastTheEnd = 64

    let length: Int
    private let handle: FileHandle

    init(_ url: URL) throws {
        handle = try FileHandle(forReadingFrom: url)
        do {
            length = Int(clamping: try handle.seekToEnd())
        }
        catch {
            try? handle.close()
            throw error
        }
    }

    func close() {
        try? handle.close()
    }

    /// `count` bytes from `offset`, or those there are up to the end of the file.
    func read(_ offset: Int, _ count: Int) throws -> Data {
        try handle.seek(toOffset: UInt64(offset))
        var data = Data()
        while data.count < count, let piece = try handle.read(upToCount: count - data.count), !piece.isEmpty {
            data.append(piece)
        }
        return data
    }

    /// The top-level boxes, as `MediaMetadata.bmffBoxes` finds them in the file held whole.
    func topBoxes() throws -> [MediaMetadata.Box] {
        var boxes: [MediaMetadata.Box] = []
        var at = 0
        while at < length {
            let header = try read(at, 16)
            guard header.count == min(16, length - at) else {
                throw MediaMetadata.Unreadable(reason: "the file is shorter than it was")
            }
            let box = try header.withUnsafeBytes { (raw: UnsafeRawBufferPointer) throws -> MediaMetadata.Box in
                let d = Bytes(raw.bindMemory(to: UInt8.self), origin: at, count: length)
                return try MediaMetadata.bmffBox(d, at, length)
            }
            boxes.append(box)
            at = box.end
        }
        return boxes
    }

    /// `walk` over the bytes of the top-level `box`, at their places in the file.
    func part(_ box: MediaMetadata.Box, _ walk: (Bytes) throws -> Void) throws {
        guard box.end - box.start <= MediaMetadata.largestBoxRead else {
            throw MediaMetadata.Unreadable(reason: "a box too large to read")
        }
        let count = min(length, box.end + Self.pastTheEnd) - box.start
        let data = try read(box.start, count)
        guard data.count == count else {
            throw MediaMetadata.Unreadable(reason: "the file is shorter than it was")
        }
        try data.withUnsafeBytes { (raw: UnsafeRawBufferPointer) throws in
            try walk(Bytes(raw.bindMemory(to: UInt8.self), origin: box.start, count: length))
        }
    }
}
