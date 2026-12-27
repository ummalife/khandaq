// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CoreImage
import ImageIO
import UIKit

/// KHANDAQ (parity CNT-03): what the QR codes of one picture give (docs/LINKS.md section 7), as read_codes of
/// tools/links/qr_vectors_check.py, whose vectors AirQrCodesTests reads, and as Android's QrCodes reads them. The first
/// code that says something wins: a link of ours (KhandaqLink.find), or a text of nothing but a whole Tox ID whose
/// checksum holds, or of nothing but a 64-hex key; else why the first link of ours was refused; else that no code is
/// ours, or that there is none. An ID or a key is never taken out of other words, another site's address or a link
/// that was refused. Reading codes sends nothing: what they give is shown, and the person presses.
enum AirQrCodes {
    static let contractVersion = 1
    /// A picture file of more pixels is refused before it is decoded; a longer side is read at `maxSide`.
    static let maxPixels = 40_000_000
    static let maxSide = 2560

    /// What the codes of a picture give, by the names of the vectors.
    enum Kind: String {
        /// A link of ours: a person's or a group's.
        case link
        /// Nothing but a whole Tox ID.
        case id
        /// Nothing but a key: whose, the form that is open says.
        case key
        /// A link of ours, cut or changed on its way, or of a kind or version this app does not know.
        case refused
        case notKhandaq = "not_khandaq"
        case noCode = "no_code"
    }

    /// What the codes gave; a field that does not belong to the kind is nil.
    struct Outcome: Equatable {
        let kind: Kind
        /// `link`: the person or the group.
        let target: KhandaqLink.Target?
        /// `id`: the 76 hex digits; `key`: the 64; upper case.
        let value: String?
        /// `refused`: damaged or update, the words of docs/LINKS.md section 4.1.
        let message: KhandaqLink.Message?
        /// `link` and `refused`: the link of ours as the code holds it, the word KhandaqLink.findWord took, for the
        /// router, which reads links itself (a look's link, at which the parser stops, opens its preview there). What a
        /// code not ours says is never kept.
        let text: String?

        init(_ kind: Kind, target: KhandaqLink.Target? = nil, value: String? = nil, message: KhandaqLink.Message? = nil,
             text: String? = nil) {
            self.kind = kind
            self.target = target
            self.value = value
            self.message = message
            self.text = text
        }

        /// What the field of a form takes: a person's ID, a group's key, or the bare ID or key; nil otherwise.
        var hex: String? {
            return target?.ident ?? value
        }
    }

    /// What the command line does with the codes of a picture: a link of ours goes to the router, a look's and a
    /// refused one too, as one pasted there does; a bare ID or key goes on the line.
    enum CommandScan: Equatable {
        case route(String)
        case line(String)
    }

    /// A picture file as its codes are read.
    enum Picture {
        /// Upright, its longer side at most `maxSide`.
        case read(CGImage)
        /// More than `maxPixels`: refused before it is decoded.
        case tooLarge
        /// Not a picture the system reads.
        case unreadable
    }

    private static let asciiSpace: Set<UInt32> = [0x20, 0x09, 0x0A, 0x0B, 0x0C, 0x0D]

    /// What the raw texts of the codes of one picture give, in the order they were found.
    static func read(_ texts: [String]) -> Outcome {
        var refused: Outcome?
        for text in texts {
            let found = KhandaqLink.findWord(text)
            switch found.parsed {
                case .link(let target):
                    return Outcome(.link, target: target, text: found.word)
                case .refused(let refusal, _):
                    if refusal != .noLink {
                        // The first one says why; an ID inside a link that does not check out is not used.
                        if refused == nil {
                            refused = Outcome(.refused, message: refusal.message, text: found.word)
                        }
                        continue
                    }
            }
            let bare = bareHex(text)
            if bare.count == KhandaqLink.toxIdHex, AirToxId.checkMatches(bare) {
                return Outcome(.id, value: bare)
            }
            if bare.count == KhandaqLink.keyHex {
                return Outcome(.key, value: bare)
            }
        }
        return refused ?? Outcome(texts.isEmpty ? .noCode : .notKhandaq)
    }

    /// The hex digits, upper case, of a text with nothing else but ASCII white space; "" otherwise. Hex is ASCII's
    /// only: a full-width letter is none.
    static func bareHex(_ text: String) -> String {
        var digits = String.UnicodeScalarView()
        for scalar in text.unicodeScalars where !asciiSpace.contains(scalar.value) {
            switch scalar.value {
                case 0x30...0x39, 0x41...0x46, 0x61...0x66:
                    digits.append(scalar)
                default:
                    return ""
            }
        }
        return String(digits).uppercased()
    }

    /// Nil when no code is ours: the camera of the command line says so and reads on.
    static func forCommandLine(_ codes: [String]) -> CommandScan? {
        let outcome = read(codes)
        if let text = outcome.text {
            return .route(text)
        }
        if let value = outcome.value {
            return .line(value)
        }
        return nil
    }

    /// Whether a picture of this size is refused before it is decoded; a size past what a number holds is.
    static func tooManyPixels(width: Int, height: Int) -> Bool {
        let pixels = width.multipliedReportingOverflow(by: height)
        return pixels.overflow || pixels.partialValue > maxPixels
    }

    /// A picture file: its size read from its header first, and above `maxPixels` refused there; else decoded upright
    /// with its longer side brought down to `maxSide`, never from a small picture the file may hold beside it.
    static func picture(at url: URL) -> Picture {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int,
              let height = properties[kCGImagePropertyPixelHeight] as? Int,
              width > 0, height > 0 else {
            return .unreadable
        }
        guard !tooManyPixels(width: width, height: height) else {
            return .tooLarge
        }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: min(max(width, height), maxSide),
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
            return .unreadable
        }
        return .read(image)
    }

    /// The texts of the codes of a picture file, in the order the system finds them, which it does not define; none
    /// for a picture refused or not read.
    static func codes(inPictureAt url: URL) -> [String] {
        guard case .read(let image) = picture(at: url) else {
            return []
        }
        return detected(in: CIImage(cgImage: image))
    }

    /// The codes of a picture already decoded, by the same limits: none above `maxPixels`, and a longer side read at
    /// `maxSide`.
    static func codes(in image: UIImage) -> [String] {
        guard let whole = image.ciImage ?? CIImage(image: image) else {
            return []
        }
        let width = Int(whole.extent.width)
        let height = Int(whole.extent.height)
        guard width > 0, height > 0, !tooManyPixels(width: width, height: height) else {
            return []
        }
        let scale = min(1, CGFloat(maxSide) / CGFloat(max(width, height)))
        return detected(in: whole.transformed(by: CGAffineTransform(scaleX: scale, y: scale)))
    }

    /// The codes of a photo the picker gave: its file when it gives one the system reads, so that a large picture is
    /// read smaller or refused unread; else the picture the picker decoded.
    static func photoCodes(file: URL?, decoded: UIImage?) -> [String] {
        if let file = file {
            switch picture(at: file) {
                case .read(let image):
                    return detected(in: CIImage(cgImage: image))
                case .tooLarge:
                    return []
                case .unreadable:
                    break
            }
        }
        return decoded.map { codes(in: $0) } ?? []
    }

    /// At most this many readings of one picture for its codes.
    private static let readings = 8

    /// Every QR code CIDetector finds in a picture; a code without text is an empty one, which says nothing of ours. A
    /// reading may give fewer codes than the picture holds: what it found is covered in white and the picture read
    /// again, until a reading finds nothing more.
    private static func detected(in whole: CIImage) -> [String] {
        guard let detector = CIDetector(ofType: CIDetectorTypeQRCode, context: nil,
                                        options: [CIDetectorAccuracy: CIDetectorAccuracyHigh]) else {
            return []
        }
        let white = CIImage(color: CIColor(red: 1, green: 1, blue: 1))
        var texts: [String] = []
        var rest = whole
        for _ in 0..<readings {
            let found = detector.features(in: rest).compactMap { $0 as? CIQRCodeFeature }
            texts += found.map { $0.messageString ?? "" }
            let places = found.map { $0.bounds.insetBy(dx: -2, dy: -2).intersection(whole.extent) }
            guard !places.isEmpty, !places.contains(where: { $0.isEmpty }) else {
                break
            }
            rest = places.reduce(rest) { image, place in
                white.cropped(to: place).composited(over: image)
            }
        }
        return texts
    }
}
