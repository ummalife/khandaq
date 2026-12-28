// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UniformTypeIdentifiers
import XCTest
@testable import Antidote

/**
 KHANDAQ (0.2.60): a photo pasted into the field of a message goes as a photo, through the preview a photo from the
 library goes through; text pastes as before. Most tests use no pasteboard: the field reads it through blocks, which
 they replace. KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): those of an SVG, a file and never a photo, give the
 field a pasteboard of their own, never the general one. Every test calls Paste, and asks whether it is offered, only
 once the field takes the pictures as photos and has pictures to give: the text view's own Paste reads the general
 pasteboard.
 */
final class ChatInputPasteTests: XCTestCase {
    private func field(images: [UIImage], strings: Bool) -> ChatInputTextView {
        let field = ChatInputTextView()
        field.pasteboardHasImages = { !images.isEmpty }
        field.pasteboardHasStrings = { strings }
        field.pasteboardImages = { images }
        return field
    }

    private func image() -> UIImage {
        return UIGraphicsImageRenderer(size: CGSize(width: 4, height: 4)).image { context in
            UIColor.red.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 4, height: 4))
        }
    }

    func testAPastedPhotoGoesToTheChatAndNotIntoTheText() {
        let photo = image()
        let field = self.field(images: [photo], strings: false)
        var pasted: [[UIImage]] = []
        field.onPasteImages = { pasted.append($0) }

        XCTAssertTrue(field.pastesPhotos, "Paste takes a photo alone")
        guard field.pastesPhotos, !field.pasteboardImages().isEmpty else { return }
        XCTAssertTrue(field.canPerformAction(#selector(UIResponderStandardEditActions.paste(_:)), withSender: nil),
                      "Paste is offered for a photo alone")
        field.paste(nil)

        XCTAssertEqual(pasted.count, 1)
        XCTAssertTrue(pasted.first?.first === photo)
        XCTAssertEqual(field.text, "")
    }

    /// A chat that sends no photos leaves Paste to the text view (not asked here: it reads the general pasteboard).
    func testAChatThatSendsNoPhotosTakesNoPastedPhoto() {
        let field = self.field(images: [image()], strings: false)

        XCTAssertFalse(field.pastesPhotos)
    }

    /// The text view's own paste, which a copy with text takes, reads the general pasteboard: it is not called
    /// here, only what the field decides.
    func testACopyWithTextBesidesThePictureIsPastedAsText() {
        let field = self.field(images: [image()], strings: true)
        field.onPasteImages = { _ in }

        XCTAssertFalse(field.pastesPhotos)
        XCTAssertTrue(self.field(images: [], strings: true).pastesPhotos == false, "text alone pastes as text")
    }

    // MARK: - An SVG is a file, never a photo (28.12.2026, docs/LARGE-FILES.md 11.1)

    /// `body` with a pasteboard of the test's own, holding `items`, as AppPasteboard.current, which the field reads
    /// through its own blocks; the general pasteboard is neither read nor written by the test's code (the guard of
    /// AppPasteboardTests counts such touches).
    private func onOwnPasteboard(_ items: [[String: Any]], _ body: (UIPasteboard) throws -> Void) throws {
        let name = UIPasteboard.Name("khandaq.tests.chat-input-paste.\(UUID().uuidString)")
        let pasteboard = try XCTUnwrap(UIPasteboard(name: name, create: true))
        let before = AppPasteboard.current
        let touches = GeneralPasteboardGuard.shared.touchesSoFar().ours.count
        AppPasteboard.current = pasteboard
        defer {
            AppPasteboard.current = before
            UIPasteboard.remove(withName: pasteboard.name)
        }
        pasteboard.items = items
        try body(pasteboard)
        XCTAssertEqual(GeneralPasteboardGuard.shared.touchesSoFar().ours.count, touches,
                       "the test touched the general pasteboard")
    }

    /// A photo of 4 by 4 pixels, as a PNG.
    private func png() throws -> Data {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let photo = UIGraphicsImageRenderer(size: CGSize(width: 4, height: 4), format: format).image { context in
            UIColor.red.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 4, height: 4))
        }
        return try XCTUnwrap(UIImagePNGRepresentation(photo))
    }

    /// A drawing of 30 by 10, as an SVG.
    private func svg() -> Data {
        return Data(("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"30\" height=\"10\">"
            + "<rect width=\"30\" height=\"10\" fill=\"#00aa00\"/></svg>").utf8)
    }

    /// The pixels of each picture, as "4x4".
    private func pixels(_ pictures: [UIImage]) -> [String] {
        return pictures.map { "\(Int($0.size.width * $0.scale))x\(Int($0.size.height * $0.scale))" }
    }

    /// What the system makes of the copy, for a message.
    private func seen(_ pasteboard: UIPasteboard) -> String {
        return "the pasteboard says it holds images: \(pasteboard.hasImages), strings: \(pasteboard.hasStrings), "
            + "its pictures: \(self.pixels(pasteboard.images ?? [])), its types: "
            + "\(pasteboard.types(forItemSet: nil) ?? []), "
            + "an SVG is text by its type: \(UTType.svg.conforms(to: .text))"
    }

    /// An SVG copied alone is no photo: the field claims no picture for Paste and takes none. Paste is then the text
    /// view's own, which no test calls: it reads the general pasteboard.
    func testAnSvgCopiedAloneIsNoPhotoToPaste() throws {
        try onOwnPasteboard([[UTType.svg.identifier: svg()]]) { pasteboard in
            let field = ChatInputTextView()
            field.onPasteImages = { _ in }
            let seen = self.seen(pasteboard)

            XCTAssertFalse(field.pasteboardHasImages(), "an SVG is a file, never a photo; \(seen)")
            XCTAssertFalse(field.pastesPhotos, seen)
        }
    }

    /// A photo copied together with an SVG: Paste takes the photo alone, as a photo. The SVG is no words the person
    /// copied either: the copy holds none.
    func testAPhotoCopiedWithAnSvgPastesThePhotoAlone() throws {
        try onOwnPasteboard([[UTType.png.identifier: try png()], [UTType.svg.identifier: svg()]]) { pasteboard in
            let field = ChatInputTextView()
            var pasted: [[UIImage]] = []
            field.onPasteImages = { pasted.append($0) }
            let seen = self.seen(pasteboard)

            XCTAssertFalse(field.pasteboardHasStrings(), "an SVG is no words; \(seen)")
            XCTAssertTrue(field.pastesPhotos, seen)
            guard field.pastesPhotos, !field.pasteboardImages().isEmpty else { return }
            field.paste(nil)

            XCTAssertEqual(pasted.map(self.pixels), [["4x4"]], "the SVG is no photo; \(seen)")
        }
    }

    /// Words copied with a photo and an SVG are words: Paste stays the text view's own, which no test calls.
    func testWordsCopiedWithAPhotoAndAnSvgPasteAsText() throws {
        try onOwnPasteboard([[UTType.png.identifier: try png()], [UTType.utf8PlainText.identifier: Data("words".utf8)],
                             [UTType.svg.identifier: svg()]]) { pasteboard in
            let field = ChatInputTextView()
            field.onPasteImages = { _ in }
            let seen = self.seen(pasteboard)

            XCTAssertTrue(field.pasteboardHasStrings(), seen)
            XCTAssertFalse(field.pastesPhotos, seen)
        }
    }

    /// A photo copied alone goes to the chat as before, read from the pasteboard by the field's own blocks.
    func testAPhotoCopiedAloneGoesToTheChatFromThePasteboard() throws {
        try onOwnPasteboard([[UTType.png.identifier: try png()]]) { pasteboard in
            let field = ChatInputTextView()
            var pasted: [[UIImage]] = []
            field.onPasteImages = { pasted.append($0) }

            XCTAssertTrue(field.pastesPhotos, self.seen(pasteboard))
            guard field.pastesPhotos, !field.pasteboardImages().isEmpty else { return }
            XCTAssertTrue(field.canPerformAction(#selector(UIResponderStandardEditActions.paste(_:)), withSender: nil))
            field.paste(nil)

            XCTAssertEqual(pasted.map(self.pixels), [["4x4"]])
        }
    }
}
