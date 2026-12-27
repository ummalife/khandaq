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
        /// `link` and `refused`: the link of ours as the code holds it, the word KhandaqLink.find took, for the router,
        /// which reads links itself (a look's link, at which the parser stops, opens its preview there). What a code
        /// not ours says is never kept.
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

    // The reading below stands as the screens read codes today: the tests beside it build and fail when run, and the
    // next commit reads the codes as the links say.

    /// Every picture with codes is none of ours.
    static func read(_ texts: [String]) -> Outcome {
        return Outcome(texts.isEmpty ? .noCode : .notKhandaq)
    }

    static func bareHex(_ text: String) -> String {
        return ""
    }

    static func forCommandLine(_ codes: [String]) -> CommandScan? {
        return nil
    }

    static func tooManyPixels(width: Int, height: Int) -> Bool {
        return false
    }

    /// The whole picture, as a photo is read today.
    static func picture(at url: URL) -> Picture {
        guard let image = UIImage(contentsOfFile: url.path)?.cgImage else {
            return .unreadable
        }
        return .read(image)
    }

    static func codes(inPictureAt url: URL) -> [String] {
        return UIImage(contentsOfFile: url.path).map { codes(in: $0) } ?? []
    }

    /// The first code with words, as a photo is read today.
    static func codes(in image: UIImage) -> [String] {
        return AirNewContactController.qrText(in: image).map { [$0] } ?? []
    }

    static func photoCodes(file: URL?, decoded: UIImage?) -> [String] {
        guard let image = decoded ?? file.flatMap({ UIImage(contentsOfFile: $0.path) }) else {
            return []
        }
        return codes(in: image)
    }
}
