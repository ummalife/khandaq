// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import Security

/// KHANDAQ (task 26, owner 06.12.2026: "record circles as in Telegram"): a video message, a "circle", apart from any
/// screen (docs/VIDEO-MESSAGES.md). A circle is an MP4 file sent as any file is; what makes it one is the 32-byte file id
/// the sender chooses (section 3), the tag that `writeTag` makes and `readTag` reads, which every client keeps, compares
/// and sends back without parsing it. Nothing new goes on the wire and nothing new is stored.
///
/// The port of tools/video-messages/video_messages.py; VideoMessageVectorTests run every vector of
/// video_message_vectors.json against it. The numbers of the contract are in `Limits`, and only there.
enum VideoMessage {
    /// The numbers of the contract (`limits` of the vectors).
    enum Limits {
        /// A circle under a second is not sent.
        static let minMs = 1_000
        /// Recording stops at a minute.
        static let maxMs = 60_000
        /// Written square, 480 by 480.
        static let sidePx = 480
        static let fps = 30
        /// H.264, the target the encoder is given, and the peak it may reach.
        static let videoKbps = 1_000
        static let videoMaxKbps = 1_200
        /// AAC-LC, one channel.
        static let audioKbps = 64
        /// 10 MiB: larger is an ordinary video.
        static let capBytes: Int64 = 10_485_760
        /// An encode over the cap is made once more at this target.
        static let retryVideoKbps = 600
        /// The side a tag may say.
        static let tagSideMin = 1
        static let tagSideMax = 2_160
    }

    /// "KQV".
    static let magic: [UInt8] = [0x4B, 0x51, 0x56]
    static let version: UInt8 = 0x01
    static let tagBytes = 32
    /// Where the 20 random bytes start.
    static let randomAt = 12
    /// The prefix of every tag in hex: "KQV", version 1.
    static let tagPrefixHex = "4B515601"

    /// The kinds of a file by its name, as docs/PUSH_PREVIEWS.md and every client's file kind name them.
    static let voiceSuffix = ".file.m4a"
    static let videoExtensions = ["mp4", "mov", "m4v", "webm", "mkv", "3gp", "avi"]
    /// KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): avif too, a photo by its name (its drawing is LargeFileRules').
    static let photoExtensions = ["jpg", "jpeg", "png", "gif", "heic", "heif", "webp", "avif"]

    /// What a tag says.
    struct Tag: Equatable {
        var durationMs: Int
        var side: Int
    }

    enum Kind: String {
        case circle
        case voice
        case video
        case photo
        case file
    }

    /// What happens when a recording ends.
    enum After: String {
        /// Under a second: dropped, nothing is sent.
        case drop
        /// A held recording goes at once.
        case send
        /// A locked one goes to its preview.
        case preview
    }

    // MARK: - The tag (section 3)

    /// The 32-byte id of a circle: "KQV", version 1, the length in milliseconds (4 bytes, big-endian), the side in pixels
    /// (2 bytes, big-endian), flags 0, a byte 0, then 20 random bytes made anew for each circle. Nil for a length or a
    /// side the contract does not allow, or random bytes that are not 20.
    static func writeTag(durationMs: Int, side: Int, random20: [UInt8]) -> [UInt8]? {
        guard (Limits.minMs...Limits.maxMs).contains(durationMs),
              (Limits.tagSideMin...Limits.tagSideMax).contains(side),
              random20.count == tagBytes - randomAt else {
            return nil
        }
        let length = UInt32(durationMs)
        let sideBytes = UInt16(side)
        return magic + [version,
                        UInt8(truncatingIfNeeded: length >> 24), UInt8(truncatingIfNeeded: length >> 16),
                        UInt8(truncatingIfNeeded: length >> 8), UInt8(truncatingIfNeeded: length),
                        UInt8(truncatingIfNeeded: sideBytes >> 8), UInt8(truncatingIfNeeded: sideBytes),
                        0, 0] + random20
    }

    /// A new tag as 64 uppercase hex, the way a file id is passed: 20 random bytes of the system's generator. Nil when
    /// the length or the side is out of bounds, or no random bytes came.
    static func newTagHex(durationMs: Int, side: Int = Limits.sidePx) -> String? {
        guard let random = randomBytes(tagBytes - randomAt),
              let tag = writeTag(durationMs: durationMs, side: side, random20: random) else {
            return nil
        }
        return hex(tag, uppercase: true)
    }

    /// What an id says: a circle with its length and side when its first four bytes are "KQV" 01, the length is 1 s to
    /// 60 s and the side 1 to 2160; else nil, an ordinary id. Bytes 10 and 11 are passed over; a later version is an
    /// ordinary id here.
    static func readTag(_ id: [UInt8]) -> Tag? {
        guard id.count == tagBytes, Array(id[0..<3]) == magic, id[3] == version else {
            return nil
        }
        let duration = id[4..<8].reduce(0) { $0 << 8 | Int($1) }
        let side = id[8..<10].reduce(0) { $0 << 8 | Int($1) }
        guard (Limits.minMs...Limits.maxMs).contains(duration),
              (Limits.tagSideMin...Limits.tagSideMax).contains(side) else {
            return nil
        }
        return Tag(durationMs: duration, side: side)
    }

    /// `readTag` of an id as the database keeps it, 64 hex digits of either case; nil for anything else.
    static func readTag(hex: String?) -> Tag? {
        guard let hex = hex, hex.utf8.count == tagBytes * 2, let bytes = bytes(fromHex: hex) else {
            return nil
        }
        return readTag(bytes)
    }

    // MARK: - What a client shows (section 3)

    /// The kind of a file by its name alone, as every client reads it today: voice, video, photo or file.
    /// KHANDAQ (14.12.2026): a voice note by the one rule of every client (OCTPushPreview.isVoiceNoteName).
    static func kindOfName(_ name: String) -> Kind {
        if OCTPushPreview.isVoiceNoteName(name) {
            return .voice
        }
        guard let dot = name.lastIndex(of: "."), dot != name.startIndex else {
            return .file
        }
        let ext = name[name.index(after: dot)...].lowercased()
        if videoExtensions.contains(ext) {
            return .video
        }
        return photoExtensions.contains(ext) ? .photo : .file
    }

    /// What a client shows for a file: a circle with its length when its id reads as one, its name is a video's with the
    /// extension "mp4" (any case) and its size is 1 byte to the cap; else what its name says.
    static func kindOf(name: String, size: Int64, id: [UInt8]) -> (kind: Kind, durationMs: Int?) {
        if let tag = readTag(id), isMP4(name), size > 0, size <= Limits.capBytes {
            return (.circle, tag.durationMs)
        }
        return (kindOfName(name), nil)
    }

    /// The length of the circle a file is, by its name, size and id as the database keeps them (the Tox file id to a
    /// person, the group file's id in a group); nil when it is not one and is shown as what its name says, exactly as
    /// before circles.
    static func circleDurationMs(name: String?, size: Int64, idHex: String?) -> Int? {
        guard let name = name, let tag = readTag(hex: idHex), isMP4(name), size > 0, size <= Limits.capBytes else {
            return nil
        }
        return tag.durationMs
    }

    private static func isMP4(_ name: String) -> Bool {
        guard kindOfName(name) == .video, let dot = name.lastIndex(of: ".") else {
            return false
        }
        return name[name.index(after: dot)...].lowercased() == "mp4"
    }

    // MARK: - The name (section 2)

    /// The name a circle is sent under: "circle_" and 8 lower-case hex digits of 4 random bytes, ".mp4". Nil for random
    /// bytes that are not 4.
    static func fileName(random4: [UInt8]) -> String? {
        guard random4.count == 4 else {
            return nil
        }
        return "circle_" + hex(random4, uppercase: false) + ".mp4"
    }

    /// A new name from the system's generator.
    static func newFileName() -> String {
        return randomBytes(4).flatMap { fileName(random4: $0) } ?? "circle_00000000.mp4"
    }

    // MARK: - Recording (section 1)

    /// What happens when a recording ends (the finger lifted, Stop on a locked one, or the minute reached).
    static func afterRecording(elapsedMs: Int, locked: Bool) -> After {
        if elapsedMs < Limits.minMs {
            return .drop
        }
        return locked ? .preview : .send
    }

    /// Whether a recording stops by itself: at the minute.
    static func stopsAt(elapsedMs: Int) -> Bool {
        return elapsedMs >= Limits.maxMs
    }

    /// The bytes of a circle at a bit rate (the target by default): (video + audio) kbit/s times the length, rounded up.
    static func budgetBytes(durationMs: Int, videoKbps: Int = Limits.videoKbps, audioKbps: Int = Limits.audioKbps) -> Int64 {
        let bits = Int64(videoKbps + audioKbps) * 1_000 * Int64(durationMs)
        return (bits + 7_999) / 8_000
    }

    /// A length as it is shown and said: minutes and seconds, m:ss, the seconds rounded down but at least 0:01.
    static func lengthText(durationMs: Int) -> String {
        let seconds = max(1, durationMs / 1_000)
        return String(format: "%d:%02d", seconds / 60, seconds % 60)
    }

    /// KHANDAQ (task 47, section 5): where the cover of a circle is taken, at most this far in.
    static let coverAtMs = 1_000

    /// Where the cover of a circle `durationMs` long is taken, in milliseconds (vectors `covers`): a second in, or its
    /// middle when it is shorter than two seconds; its first frame (0) when the frame there is blank or cannot be read
    /// (`blank`), and when its length is not known.
    static func coverMs(durationMs: Int, blank: Bool = false) -> Int {
        if blank || durationMs <= 0 {
            return 0
        }
        return min(coverAtMs, durationMs / 2)
    }

    // MARK: - Bytes

    static func hex(_ bytes: [UInt8], uppercase: Bool) -> String {
        return bytes.map { String(format: uppercase ? "%02X" : "%02x", $0) }.joined()
    }

    static func bytes(fromHex hex: String) -> [UInt8]? {
        let digits = Array(hex.utf8)
        guard digits.count % 2 == 0 else {
            return nil
        }
        var bytes: [UInt8] = []
        bytes.reserveCapacity(digits.count / 2)
        var index = 0
        while index < digits.count {
            guard let high = nibble(digits[index]), let low = nibble(digits[index + 1]) else {
                return nil
            }
            bytes.append(high << 4 | low)
            index += 2
        }
        return bytes
    }

    private static func nibble(_ digit: UInt8) -> UInt8? {
        switch digit {
            case 0x30...0x39:
                return digit - 0x30
            case 0x41...0x46:
                return digit - 0x41 + 10
            case 0x61...0x66:
                return digit - 0x61 + 10
            default:
                return nil
        }
    }

    private static func randomBytes(_ count: Int) -> [UInt8]? {
        var bytes = [UInt8](repeating: 0, count: count)
        guard SecRandomCopyBytes(kSecRandomDefault, count, &bytes) == errSecSuccess else {
            return nil
        }
        return bytes
    }
}
