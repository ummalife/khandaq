// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

private func defaultTheme() throws -> Theme {
    let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
    return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
}

/// The first view under `root`, itself included, with the accessibility identifier.
private func find(_ identifier: String, in root: UIView) -> UIView? {
    if root.accessibilityIdentifier == identifier {
        return root
    }
    for subview in root.subviews {
        if let found = find(identifier, in: subview) {
            return found
        }
    }
    return nil
}

private func allViews<T: UIView>(_ type: T.Type, in view: UIView) -> [T] {
    var found: [T] = []
    for subview in view.subviews {
        if let match = subview as? T {
            found.append(match)
        }
        found += allViews(type, in: subview)
    }
    return found
}

/// Whether two colours are one in the light and in the dark.
private func same(_ color: UIColor?, _ expected: UIColor) -> Bool {
    guard let color = color else {
        return false
    }
    for style in [UIUserInterfaceStyle.light, .dark] {
        let traits = UITraitCollection(userInterfaceStyle: style)
        if !color.resolvedColor(with: traits).isEqual(expected.resolvedColor(with: traits)) {
            return false
        }
    }
    return true
}

/// The picture of a layer as the snapshot tests draw it, by layer.render(in:) (a window of the test host is on no
/// screen, so drawHierarchy gives black): `scale` pixels a point, its first row at the top, in sRGB, 4 bytes a pixel:
/// red, green, blue and alpha, premultiplied.
private struct LayerPicture {
    let width: Int
    let height: Int
    private let bytes: [UInt8]

    init?(_ layer: CALayer, scale: CGFloat) {
        let width = Int((layer.bounds.width * scale).rounded(.up))
        let height = Int((layer.bounds.height * scale).rounded(.up))
        guard width > 0, height > 0, let space = CGColorSpace(name: CGColorSpace.sRGB) else {
            return nil
        }
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        let drawn = bytes.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8,
                                          bytesPerRow: width * 4, space: space,
                                          bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
                return false
            }
            // The way down of UIKit: the first row of the bitmap is the top of the layer.
            context.translateBy(x: 0, y: CGFloat(height))
            context.scaleBy(x: scale, y: -scale)
            context.translateBy(x: -layer.bounds.minX, y: -layer.bounds.minY)
            layer.render(in: context)
            return true
        }
        guard drawn else {
            return nil
        }
        self.width = width
        self.height = height
        self.bytes = bytes
    }

    /// The alpha of the pixel in column `x` and row `y`; 0 outside the picture.
    func alpha(_ x: Int, _ y: Int) -> UInt8 {
        guard x >= 0, y >= 0, x < width, y < height else {
            return 0
        }
        return bytes[(y * width + x) * 4 + 3]
    }

    /// The pixel in column `x` and row `y` as 0xRRGGBBAA; 0 outside the picture.
    func pixel(_ x: Int, _ y: Int) -> UInt32 {
        guard x >= 0, y >= 0, x < width, y < height else {
            return 0
        }
        let start = (y * width + x) * 4
        let red = UInt32(bytes[start]) << 24
        let green = UInt32(bytes[start + 1]) << 16
        let blue = UInt32(bytes[start + 2]) << 8
        return red | green | blue | UInt32(bytes[start + 3])
    }
}

/// `color` as `traits` resolve it, as the bytes 0xRRGGBBAA of a picture in sRGB.
private func rgba(of color: UIColor, _ traits: UITraitCollection) -> UInt32 {
    var red: CGFloat = 0
    var green: CGFloat = 0
    var blue: CGFloat = 0
    var alpha: CGFloat = 0
    color.resolvedColor(with: traits).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
    return [red, green, blue, alpha].reduce(0) { $0 << 8 | UInt32((min(max($1, 0), 1) * 255).rounded()) }
}

/// The relative luminance of the colour of an opaque pixel 0xRRGGBBAA, as WCAG 2 has it.
private func luminance(_ pixel: UInt32) -> CGFloat {
    func linear(_ shift: UInt32) -> CGFloat {
        let value = CGFloat((pixel >> shift) & 0xFF) / 255
        return value <= 0.04045 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * linear(24) + 0.7152 * linear(16) + 0.0722 * linear(8)
}

/// With TEST_RUNNER_COMPOSER_PARTS_SHOTS naming a folder, the picture of `view` in the light and in the dark is written
/// there as `name`-light.png and `name`-dark.png, for a look beside Android's; in any case nothing else changes.
private func shoot(_ view: UIView, named name: String) {
    guard let path = ProcessInfo.processInfo.environment["COMPOSER_PARTS_SHOTS"] else {
        return
    }
    let folder = URL(fileURLWithPath: path)
    try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    for (style, word) in [(UIUserInterfaceStyle.light, "light"), (.dark, "dark")] {
        view.overrideUserInterfaceStyle = style
        view.setNeedsLayout()
        view.layoutIfNeeded()
        let picture = UIGraphicsImageRenderer(bounds: view.bounds).image { context in
            view.layer.render(in: context.cgContext)
        }
        try? UIImagePNGRepresentation(picture)?.write(to: folder.appendingPathComponent("\(name)-\(word).png"))
    }
    view.overrideUserInterfaceStyle = .unspecified
}

/// KHANDAQ (redesign v2, C04; Android b0be0b1a4, ComposerPartsKitTest): two parts of the composer with no mockup of
/// their own take the kit's roles. The members "@" offers in a group are the kit's member rows (.km-person): the row's
/// 10 by 14, a tile of 44, the name in personName, the handle in ink-2, the selected ground while pressed, a hairline
/// between two rows. The buttons of a circle's recording are the kit's icon buttons: a circle's Cancel and Stop in the
/// bar, its glyph in ink-2 on nothing, the selected ground and the ink while pressed, 40 percent while it waits;
/// Switch camera and Delete over the dimmed conversation white, the media control's ground while pressed; a voice
/// note's Send and the circle's Send keep their plates.
final class ComposerPartsKitTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testTheMembersTheAtOffersAreTheKitsMemberRows() throws {
        let members = ["Bilal", "Chen", "Dana"].enumerated().map { index, name in
            AirGroupMember(peerId: UInt32(index + 1), name: name, publicKey: String(repeating: "A\(index)", count: 32),
                           role: .user, isOnline: index == 0, lastSeen: 0, isSelf: false)
        }
        let candidates = members.map { GroupMentionHelper.Candidate(member: $0, handle: $0.name.lowercased()) }
        let host = UIView(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        let picker = AirMentionPickerView()
        host.addSubview(picker)
        picker.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            picker.leadingAnchor.constraint(equalTo: host.leadingAnchor),
            picker.trailingAnchor.constraint(equalTo: host.trailingAnchor),
            picker.bottomAnchor.constraint(equalTo: host.bottomAnchor),
        ])
        picker.show(candidates)
        host.layoutIfNeeded()
        picker.layoutIfNeeded()
        shoot(picker, named: "mention-rows")

        let rows = allViews(AirMentionRow.self, in: picker)
        XCTAssertEqual(rows.count, 3)
        for (index, row) in rows.enumerated() {
            let name = row.candidate.member.name
            let tile = try XCTUnwrap(allViews(AirTileView.self, in: row).first, "\(name): no tile")
            let tileFrame = tile.convert(tile.bounds, to: row)
            XCTAssertEqual(tileFrame.size, CGSize(width: KQSize.tileRow, height: KQSize.tileRow),
                           "\(name): the kit's tile-row")
            XCTAssertEqual(tileFrame.minX, KQSpacing.rowInline, accuracy: 0.5, "\(name): the row's 14 at its start")
            XCTAssertEqual(tileFrame.minY, KQSpacing.rowBlock, accuracy: 0.5, "\(name): the row's 10 over the tile")
            XCTAssertEqual(row.bounds.height, KQSize.tileRow + 2 * KQSpacing.rowBlock, accuracy: 0.5, name)

            let labels = allViews(UILabel.self, in: row)
            let nameLabel = try XCTUnwrap(labels.first { $0.text == name }, "\(name): no name")
            XCTAssertEqual(nameLabel.font, AirKit.label(use: .personName).font, "\(name): the name in personName")
            XCTAssertTrue(same(nameLabel.textColor, KQColor.ink), name)
            let handle = try XCTUnwrap(labels.first { $0.text == "@" + name.lowercased() }, "\(name): no handle")
            XCTAssertTrue(same(handle.textColor, KQColor.ink2), "\(name): the handle in ink-2")

            let rules = allViews(AirRowHairline.self, in: row)
            XCTAssertEqual(rules.count, 1, name)
            XCTAssertEqual(rules.first?.isHidden, index == 0,
                           "\(name): a hairline between two rows, none over the first")

            row.isHighlighted = true
            XCTAssertTrue(same(row.backgroundColor, KQColor.selected), "\(name): the row's press")
            row.isHighlighted = false
        }
    }

    func testACirclesCancelAndStopAreTheKitsIconButtons() throws {
        let input = try composer()
        input.beginLockedRecording(video: true)
        input.layoutIfNeeded()
        shoot(input, named: "circle-bar")

        let cancel = try XCTUnwrap(find("air.chat.recording.cancel", in: input) as? VideoMessageIconButton)
        let stop = try XCTUnwrap(find("air.chat.recording.send", in: input) as? VideoMessageIconButton)
        XCTAssertEqual(stop.accessibilityLabel, String(localized: "video_message_stop"))
        XCTAssertEqual(cancel.accessibilityLabel, String(localized: "voice_recording_cancel"))
        for (word, button) in [("cancel", cancel), ("stop", stop)] {
            XCTAssertFalse(button.isHidden, word)
            XCTAssertTrue(button.iconLook, word)
            XCTAssertNotNil(button.image(for: .normal), "\(word): a glyph")
            XCTAssertNil(button.title(for: .normal), "\(word): no words")
            XCTAssertEqual(button.bounds.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos), word)
            XCTAssertEqual(button.layer.cornerRadius, KQRadius.control, word)
            XCTAssertTrue(same(button.backgroundColor, .clear), "\(word): nothing under it at rest")
            XCTAssertTrue(same(button.tintColor, KQColor.ink2), "\(word): ink-2 at rest")

            button.isHighlighted = true
            XCTAssertTrue(same(button.backgroundColor, KQColor.selected), "\(word): the selected ground while pressed")
            XCTAssertTrue(same(button.tintColor, KQColor.ink), "\(word): the ink while pressed")
            button.isHighlighted = false
            button.isEnabled = false
            XCTAssertEqual(button.alpha, 0.4, accuracy: 0.001, "\(word): 40 percent while it waits")
            button.isEnabled = true
            XCTAssertEqual(button.alpha, 1, accuracy: 0.001, word)
        }

        let plate = try XCTUnwrap(find("air.chat.recording.send.plate", in: input))
        XCTAssertTrue(plate.isHidden, "a circle's Stop is on a plate")

        // A voice note after it: its Cancel says its word and its Send has the plate of the field's Send again, the
        // kit's round plate of the action colour (redesign v2, C04), control 36 in its 44 point target (task 42).
        cancel.sendActions(for: .touchUpInside)
        input.beginLockedRecording(video: false)
        input.layoutIfNeeded()
        XCTAssertFalse(stop.iconLook)
        XCTAssertFalse(plate.isHidden, "a voice note's Send keeps its plate")
        XCTAssertTrue(same(plate.backgroundColor, KQColor.accent))
        XCTAssertEqual(plate.bounds.size, CGSize(width: KQSize.control, height: KQSize.control))
        XCTAssertEqual(plate.layer.cornerRadius, KQSize.control / 2)
        XCTAssertTrue(same(stop.backgroundColor ?? .clear, .clear), "the target of a voice note's Send has a ground")
        XCTAssertTrue(same(stop.tintColor, KQColor.onAccent))
        XCTAssertEqual(stop.bounds.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos))
        XCTAssertEqual(stop.accessibilityLabel, String(localized: "voice_recording_send"))
        XCTAssertFalse(cancel.iconLook)
        XCTAssertEqual(cancel.title(for: .normal), String(localized: "voice_recording_cancel"))
        XCTAssertNil(cancel.image(for: .normal))
        XCTAssertNil(cancel.backgroundColor)
        cancel.sendActions(for: .touchUpInside)
    }

    func testTheCirclesOwnButtonsAreTheKitsIconButtonsOverMedia() throws {
        let live = VideoMessageRecordingView(source: CALayer())
        live.frame = CGRect(x: 0, y: 0, width: 390, height: 700)
        live.layoutIfNeeded()
        let preview = VideoMessagePreviewView(path: "/nonexistent/circle.mp4")
        preview.frame = live.frame
        preview.layoutIfNeeded()
        shoot(live, named: "circle-live")
        shoot(preview, named: "circle-preview")

        for (word, button) in [("switch camera", live.switchButton), ("delete", preview.deleteButton)] {
            XCTAssertTrue(button.iconLook, word)
            XCTAssertTrue(button.onMedia, word)
            XCTAssertNotNil(button.image(for: .normal), "\(word): a glyph")
            XCTAssertEqual(button.bounds.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos), word)
            XCTAssertEqual(button.layer.cornerRadius, KQRadius.control, word)
            XCTAssertTrue(same(button.backgroundColor, .clear), "\(word): nothing under it at rest")
            XCTAssertTrue(same(button.tintColor, KQColor.fixedWhite), "\(word): white over the dimmed conversation")
            button.isHighlighted = true
            XCTAssertTrue(same(button.backgroundColor, KQColor.mediaControl),
                          "\(word): the media control while pressed")
            XCTAssertTrue(same(button.tintColor, KQColor.fixedWhite), word)
            button.isHighlighted = false
        }
        XCTAssertTrue(same(preview.sendButton.backgroundColor, KQColor.accent), "the circle's Send keeps its plate")
        XCTAssertEqual(preview.sendButton.layer.cornerRadius, KQSize.targetIos / 2)

        let glyph = VideoMessageIconButton.stopGlyph()
        XCTAssertEqual(glyph.size, CGSize(width: KQSize.icon, height: KQSize.icon))
        XCTAssertEqual(glyph.renderingMode, .alwaysTemplate)
    }

    /// KHANDAQ (task 42, the compact composer; design/DESIGN.md, Composer): one line is a bar 48 high with no rule over
    /// it, 2, the row of 44 point targets, 2, the row 4 in from the sides. The field on field-fill with no frame, also
    /// while it has the focus, is control 36 high, 4 inside the row, round at its ends; the paperclip, the smile and the
    /// microphone are bare icon-composer glyphs in ink-2, each in its 44 point target right against the field; Send is
    /// on-accent on a round control 36 plate of accent in the same target. An edit's field starts where the paperclip
    /// stood. Right to left the row mirrors.
    func testTheComposerIsOneRowOfTargetsRightAgainstTheField() throws {
        for rightToLeft in [false, true] {
            let input = try composer()
            fitToItsHeight(input)
            if rightToLeft {
                input.forceRightToLeft()
                input.setNeedsLayout()
                input.layoutIfNeeded()
            }
            let context = rightToLeft ? "right to left" : "left to right"
            XCTAssertEqual(input.bounds.height, KQSize.targetIos + 2 * KQSpace.x2, accuracy: 0.01, "the bar (\(context))")
            XCTAssertEqual(input.bounds.height, 48, accuracy: 0.01, context)
            let rules = input.subviews.filter {
                !$0.isHidden && $0.alpha > 0 && $0.frame.minY < 1 && $0.frame.height < 1 && $0.frame.width > input.bounds.width / 2
            }
            XCTAssertEqual(rules, [], "a rule over the composer (\(context))")

            let field = try XCTUnwrap(find("air.chat.compose.field", in: input), "no field")
            let attach = try XCTUnwrap(find("air.chat.attach", in: input) as? AirIconButton, "no paperclip")
            let emoji = try XCTUnwrap(find("air.chat.emoji", in: input) as? AirIconButton, "no smile")
            let voice = try XCTUnwrap(find("air.chat.voice", in: input) as? UIButton, "no microphone")
            XCTAssertTrue(same(field.backgroundColor, KQColor.fieldFill), context)
            XCTAssertEqual(field.layer.borderWidth, 0, "the field has a frame (\(context))")
            let fieldFrame = field.convert(field.bounds, to: input)
            XCTAssertEqual(fieldFrame.height, KQSize.control, accuracy: 0.01, "the field of one line (\(context))")
            XCTAssertEqual(fieldFrame.minY, KQSpace.x2 + KQSpace.x4, accuracy: 0.01, "4 inside the row (\(context))")
            XCTAssertEqual(field.layer.cornerRadius, KQSize.control / 2, accuracy: 0.01, "not round at its ends (\(context))")
            XCTAssertEqual(field.layer.cornerCurve, .circular, "the ends are not half circles (\(context))")

            let width = input.bounds.width
            var frames: [String: CGRect] = [:]
            let targets: [(String, UIView)] = [("paperclip", attach), ("smile", emoji), ("microphone", voice)]
            for (name, target) in targets {
                let frame = target.convert(target.bounds, to: input)
                frames[name] = frame
                XCTAssertEqual(frame.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos), "\(name): \(context)")
                XCTAssertEqual(frame.minY, KQSpace.x2, accuracy: 0.01, "\(name) is not in the row (\(context))")
                XCTAssertTrue(same(target.backgroundColor ?? .clear, .clear), "\(name) has a plate (\(context))")
            }
            for (name, button) in [("paperclip", attach), ("smile", emoji)] {
                let glyph = try XCTUnwrap(allViews(UIImageView.self, in: button).first, name)
                XCTAssertEqual(glyph.bounds.size, CGSize(width: KQSize.iconComposer, height: KQSize.iconComposer),
                               "\(name): \(context)")
                XCTAssertTrue(same(glyph.tintColor, KQColor.ink2), "\(name) is not in ink-2 (\(context))")
            }
            XCTAssertEqual(voice.image(for: .normal)?.size, CGSize(width: KQSize.iconComposer, height: KQSize.iconComposer),
                           context)
            XCTAssertTrue(same(voice.tintColor, KQColor.ink2), "the microphone is not in ink-2 (\(context))")
            XCTAssertTrue(allViews(AirSendPlateView.self, in: voice).isEmpty, "the microphone has a plate (\(context))")
            XCTAssertEqual(voice.layer.cornerRadius, 0, context)

            let attachFrame = try XCTUnwrap(frames["paperclip"])
            let voiceFrame = try XCTUnwrap(frames["microphone"])
            let emojiFrame = try XCTUnwrap(frames["smile"])
            if rightToLeft {
                XCTAssertEqual(attachFrame.maxX, width - KQSpace.x4, accuracy: 0.01, context)
                XCTAssertEqual(fieldFrame.maxX, attachFrame.minX, accuracy: 0.01, "the paperclip is not against the field")
                XCTAssertEqual(voiceFrame.minX, KQSpace.x4, accuracy: 0.01, context)
                XCTAssertEqual(fieldFrame.minX, voiceFrame.maxX, accuracy: 0.01, "the microphone is not against the field")
                XCTAssertEqual(emojiFrame.minX, fieldFrame.minX, accuracy: 0.01, "the smile is not at the field's end")
            }
            else {
                XCTAssertEqual(attachFrame.minX, KQSpace.x4, accuracy: 0.01, context)
                XCTAssertEqual(fieldFrame.minX, attachFrame.maxX, accuracy: 0.01, "the paperclip is not against the field")
                XCTAssertEqual(voiceFrame.maxX, width - KQSpace.x4, accuracy: 0.01, context)
                XCTAssertEqual(fieldFrame.maxX, voiceFrame.minX, accuracy: 0.01, "the microphone is not against the field")
                XCTAssertEqual(emojiFrame.maxX, fieldFrame.maxX, accuracy: 0.01, "the smile is not at the field's end")
            }

            // With words Send stands in the microphone's place: its arrow on the round plate of the action colour.
            input.text = "Salam"
            input.layoutIfNeeded()
            let send = try XCTUnwrap(find("air.chat.send", in: input) as? UIButton, "no send")
            XCTAssertFalse(send.isHidden, context)
            XCTAssertEqual(send.convert(send.bounds, to: input), voiceFrame, "Send is not in the microphone's place")
            XCTAssertTrue(same(send.backgroundColor ?? .clear, .clear), "the target of Send has a ground (\(context))")
            XCTAssertTrue(same(send.tintColor, KQColor.onAccent), context)
            XCTAssertEqual(send.image(for: .normal)?.size, CGSize(width: KQSize.iconComposer, height: KQSize.iconComposer))
            let plate = try XCTUnwrap(allViews(AirSendPlateView.self, in: send).first, "no plate under the arrow")
            XCTAssertTrue(same(plate.backgroundColor, KQColor.accent), context)
            XCTAssertEqual(plate.frame.size, CGSize(width: KQSize.control, height: KQSize.control), context)
            XCTAssertEqual(plate.layer.cornerRadius, KQSize.control / 2, context)
            XCTAssertEqual(plate.convert(plate.bounds, to: input).midY, fieldFrame.midY, accuracy: 0.01, context)
            XCTAssertEqual(plate.convert(plate.bounds, to: input).height, fieldFrame.height, accuracy: 0.01,
                           "the plate is not as high as the field (\(context))")
            input.text = ""
            input.layoutIfNeeded()

            _ = input.becomeFirstResponder()
            XCTAssertEqual(field.layer.borderWidth, 0, "a ring while the field has the focus (\(context))")
            _ = input.resignFirstResponder()

            input.editsMessage = true
            input.layoutIfNeeded()
            let edited = field.convert(field.bounds, to: input)
            if rightToLeft {
                XCTAssertEqual(edited.maxX, width - KQSpace.x4, accuracy: 0.01, "an edit's field (\(context))")
            }
            else {
                XCTAssertEqual(edited.minX, KQSpace.x4, accuracy: 0.01, "an edit's field (\(context))")
            }
            input.editsMessage = false
            window?.isHidden = true
        }
    }

    /// The words of one line stand in the middle of the field; more lines make it taller, up to five, with the buttons
    /// at its last line and the composer's radius at its corners once the field is taller than two of them.
    func testTheFieldGrowsWithItsLinesAndTheButtonsKeepToTheLast() throws {
        let input = try composer()
        input.text = "Salam"
        fitToItsHeight(input)
        let field = try XCTUnwrap(find("air.chat.compose.field", in: input))
        let text = try XCTUnwrap(find("air.chat.field", in: input) as? UITextView)
        let all = try XCTUnwrap(text.textRange(from: text.beginningOfDocument, to: text.endOfDocument))
        let line = text.convert(text.firstRect(for: all), to: input)
        let fieldFrame = field.convert(field.bounds, to: input)
        XCTAssertEqual(line.midY, fieldFrame.midY, accuracy: 1, "one line is not in the middle of the field")
        XCTAssertLessThanOrEqual(text.contentSize.height, text.bounds.height + 0.5, "one line is cut")

        input.text = "One\nTwo\nThree"
        fitToItsHeight(input)
        let three = field.convert(field.bounds, to: input)
        XCTAssertGreaterThan(three.height, 2 * KQRadius.composer, "three lines did not make the field taller")
        XCTAssertEqual(three.minY, KQSpace.x2 + KQSpace.x4, accuracy: 0.01)
        XCTAssertEqual(input.bounds.height, three.maxY + KQSpace.x4 + KQSpace.x2, accuracy: 0.01)
        XCTAssertEqual(field.layer.cornerRadius, KQRadius.composer, accuracy: 0.01, "the composer's radius")
        XCTAssertEqual(field.layer.cornerCurve, .continuous, "the composer's corners")
        XCTAssertLessThanOrEqual(text.contentSize.height, text.bounds.height + 0.5, "three lines are cut")
        for identifier in ["air.chat.attach", "air.chat.emoji", "air.chat.send"] {
            let target = try XCTUnwrap(find(identifier, in: input), identifier)
            let frame = target.convert(target.bounds, to: input)
            XCTAssertEqual(frame.maxY, three.maxY + KQSpace.x4, accuracy: 0.01, "\(identifier) left the last line")
        }

        input.text = (1...12).map { "Line \($0)" }.joined(separator: "\n")
        fitToItsHeight(input)
        let most = field.convert(field.bounds, to: input)
        XCTAssertEqual(most.height, KQSize.composeMax, accuracy: 0.01, "the field grew past five lines")
        XCTAssertTrue(text.showsVerticalScrollIndicator, "the words past five lines do not scroll")
        window?.isHidden = true
    }

    /// A line of a taller face, Arabic or emoji, keeps the bar of one line: it stands in the middle of the field of 36 and
    /// is cut nowhere. The placeholder of the empty field stands in its middle too, where the words will.
    func testALineOfATallerFaceKeepsTheBarOfOneLine() throws {
        let input = try composer()
        fitToItsHeight(input)
        let field = try XCTUnwrap(find("air.chat.compose.field", in: input))
        let text = try XCTUnwrap(find("air.chat.field", in: input) as? UITextView)
        let placeholder = try XCTUnwrap(allViews(UILabel.self, in: input).first {
            $0.text == String(localized: "air_compose_placeholder")
        }, "no placeholder")
        XCTAssertFalse(placeholder.isHidden)
        let empty = field.convert(field.bounds, to: input)
        XCTAssertEqual(placeholder.convert(placeholder.bounds, to: input).midY, empty.midY, accuracy: 0.5,
                       "the placeholder is not in the middle of the field")

        for words in ["\u{645}\u{631}\u{62D}\u{628}\u{627} \u{628}\u{643}\u{645}", "Salam \u{1F44B}\u{1F600}"] {
            input.text = words
            fitToItsHeight(input)
            XCTAssertEqual(input.bounds.height, 48, accuracy: 0.01, "\(words) made the bar taller")
            let fieldFrame = field.convert(field.bounds, to: input)
            XCTAssertEqual(fieldFrame.height, KQSize.control, accuracy: 0.01, words)
            XCTAssertEqual(field.layer.cornerRadius, KQSize.control / 2, accuracy: 0.01, words)
            let all = try XCTUnwrap(text.textRange(from: text.beginningOfDocument, to: text.endOfDocument))
            let line = text.convert(text.firstRect(for: all), to: input)
            XCTAssertEqual(line.midY, fieldFrame.midY, accuracy: 2, "\(words) is not in the middle of the field")
            XCTAssertLessThanOrEqual(text.contentSize.height, text.bounds.height + 0.5, "\(words) is cut")
        }
        input.text = ""
        fitToItsHeight(input)
        XCTAssertEqual(input.bounds.height, 48, accuracy: 0.01)
        window?.isHidden = true
    }

    /// One line's field is a capsule, half circles of half its height at its ends: its picture is the picture of a
    /// capsule Core Animation draws for the same bounds, pixel for pixel at 8 pixels a point, none covered by a quarter
    /// more or less; ends of another radius fail it. Drawn as the snapshot tests draw (LayerPicture). The curve of the
    /// corners is asked apart, in testTheComposerIsOneRowOfTargetsRightAgainstTheField: on the composer's 20 with
    /// continuous corners, brought down to half the height, points around the ends found no difference.
    func testOneLinesFieldIsRoundAtItsEnds() throws {
        let input = try composer()
        fitToItsHeight(input)
        let field = try XCTUnwrap(find("air.chat.compose.field", in: input))
        XCTAssertEqual(field.bounds.height, KQSize.control, accuracy: 0.01)
        let capsule = CALayer()
        capsule.bounds = CGRect(origin: .zero, size: field.bounds.size)
        capsule.backgroundColor = UIColor.black.cgColor
        capsule.cornerRadius = field.bounds.height / 2
        capsule.cornerCurve = .circular
        let scale: CGFloat = 8
        let drawn = try XCTUnwrap(LayerPicture(field.layer, scale: scale), "the field was not drawn")
        let expected = try XCTUnwrap(LayerPicture(capsule, scale: scale), "the capsule was not drawn")
        XCTAssertEqual(drawn.width, expected.width)
        XCTAssertEqual(drawn.height, expected.height)
        let solid = CGFloat(drawn.alpha(drawn.width / 2, drawn.height / 2))
        XCTAssertGreaterThan(solid, 0, "the middle of the field is empty")
        var differ = 0
        var first: CGPoint?
        for y in 0..<expected.height {
            for x in 0..<expected.width {
                let cover = CGFloat(drawn.alpha(x, y)) / max(solid, 1)
                if abs(cover - CGFloat(expected.alpha(x, y)) / 255) >= 0.25 {
                    differ += 1
                    first = first ?? CGPoint(x: CGFloat(x) / scale, y: CGFloat(y) / scale)
                }
            }
        }
        XCTAssertEqual(differ, 0, "the field differs from the capsule at \(differ) pixels, the first at "
                       + "\(first.map { "\($0.x), \($0.y)" } ?? "none") points from its top start")
        window?.isHidden = true
    }

    /// The hint under the row takes room only while it says something: its line (18) and 6 under it, right under the
    /// row; saying nothing it has none, and the bar is the row alone.
    func testTheHintTakesRoomOnlyWhileItSaysSomething() throws {
        let input = try composer()
        fitToItsHeight(input)
        let hint = try XCTUnwrap(input.hintView)
        XCTAssertEqual(hint.bounds.height, 0, accuracy: 0.01, "an empty hint keeps its room")
        XCTAssertEqual(input.bounds.height, 48, accuracy: 0.01)

        hint.setHint(AirComposeHint.make(isSaved: true), animated: false)
        fitToItsHeight(input)
        let room = ceil(KQFont.lineHeight(.caption)) + KQSpace.x6
        XCTAssertEqual(room, 24, accuracy: 0.01)
        XCTAssertEqual(hint.bounds.height, room, accuracy: 0.01, "the hint's line and 6 under it")
        XCTAssertEqual(hint.convert(hint.bounds, to: input).minY, 48, accuracy: 0.01, "the hint is not right under the row")
        XCTAssertEqual(input.bounds.height, 48 + room, accuracy: 0.01)

        hint.setHint(AirComposeHint.none, animated: false)
        fitToItsHeight(input)
        XCTAssertEqual(hint.bounds.height, 0, accuracy: 0.01, "the hint kept its room once it said nothing")
        XCTAssertEqual(input.bounds.height, 48, accuracy: 0.01)

        // The length counter alone says something too.
        hint.setCounter(text: "12")
        fitToItsHeight(input)
        XCTAssertEqual(hint.bounds.height, room, accuracy: 0.01, "the counter has no room")
        hint.setCounter(text: nil)
        fitToItsHeight(input)
        XCTAssertEqual(input.bounds.height, 48, accuracy: 0.01)
        window?.isHidden = true
    }

    /// The bar of a locked voice note stands in the same row of 48: the timer, the wave and Send on its round plate of
    /// 36 where the microphone stood, nothing over or under it.
    func testALockedVoiceNoteKeepsTheRow() throws {
        let input = try composer()
        fitToItsHeight(input)
        let voice = try XCTUnwrap(find("air.chat.voice", in: input))
        let voiceFrame = voice.convert(voice.bounds, to: input)
        input.beginLockedRecording(video: false)
        fitToItsHeight(input)
        XCTAssertEqual(input.bounds.height, 48, accuracy: 0.01, "the bar of a voice note left the row")
        let send = try XCTUnwrap(find("air.chat.recording.send", in: input) as? UIButton)
        XCTAssertFalse(send.isHidden)
        XCTAssertEqual(send.convert(send.bounds, to: input), voiceFrame, "Send is not where the microphone stood")
        XCTAssertTrue(same(send.backgroundColor ?? .clear, .clear), "the target of Send has a ground")
        let plate = try XCTUnwrap(find("air.chat.recording.send.plate", in: input))
        XCTAssertFalse(plate.isHidden)
        XCTAssertTrue(same(plate.backgroundColor, KQColor.accent))
        XCTAssertEqual(plate.frame.size, CGSize(width: KQSize.control, height: KQSize.control))
        XCTAssertEqual(plate.layer.cornerRadius, KQSize.control / 2)
        XCTAssertEqual(send.image(for: .normal)?.size, CGSize(width: KQSize.iconComposer, height: KQSize.iconComposer))
        try XCTUnwrap(find("air.chat.recording.cancel", in: input) as? UIControl).sendActions(for: .touchUpInside)
        fitToItsHeight(input)
        XCTAssertEqual(input.bounds.height, 48, accuracy: 0.01)
        window?.isHidden = true
    }

    /// The arrow of Send is seen on its plate, Send in the field and a locked voice note's, in the light and in the
    /// dark: in the picture of the button, drawn as the snapshot tests draw it, the circle of the plate is of the
    /// accent and some of its pixels stand at 3 to 1 or more against it. The first pictures of task 42 had a round of
    /// accent with nothing on it, the arrow under its plate.
    func testTheArrowOfSendIsSeenOnItsPlate() throws {
        for style in [UIUserInterfaceStyle.light, .dark] {
            let word = style == .dark ? "dark" : "light"
            let input = try composer(style: style)
            fitToItsHeight(input)
            input.text = "Salam"
            input.layoutIfNeeded()
            let send = try XCTUnwrap(find("air.chat.send", in: input) as? UIButton, "no send")
            XCTAssertFalse(send.isHidden, word)
            let plate = try XCTUnwrap(allViews(AirSendPlateView.self, in: send).first, "no plate under the arrow")
            expectTheArrow(on: send, plate: plate, "Send in the \(word)")

            input.text = ""
            input.layoutIfNeeded()
            input.beginLockedRecording(video: false)
            fitToItsHeight(input)
            let voiceSend = try XCTUnwrap(find("air.chat.recording.send", in: input) as? UIButton, "no voice note's send")
            XCTAssertFalse(voiceSend.isHidden, word)
            let voicePlate = try XCTUnwrap(find("air.chat.recording.send.plate", in: input), "no voice note's plate")
            expectTheArrow(on: voiceSend, plate: voicePlate, "a voice note's Send in the \(word)")
            try XCTUnwrap(find("air.chat.recording.cancel", in: input) as? UIControl).sendActions(for: .touchUpInside)
            window?.isHidden = true
        }
    }

    /// At the largest text size the field grows with its line and cuts none of it, and the row grows with it.
    func testAtTheLargestTextSizeTheFieldGrowsAndCutsNothing() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        let input = try composer(category: .accessibilityExtraExtraExtraLarge)
        input.text = "Salam"
        fitToItsHeight(input)
        fitToItsHeight(input)
        let field = try XCTUnwrap(find("air.chat.compose.field", in: input))
        let text = try XCTUnwrap(find("air.chat.field", in: input) as? UITextView)
        let font = try XCTUnwrap(text.font)
        XCTAssertGreaterThan(font.pointSize, 40, "the field did not take the largest size")
        XCTAssertLessThanOrEqual(text.contentSize.height, text.bounds.height + 0.5, "the line is cut")
        let fieldFrame = field.convert(field.bounds, to: input)
        XCTAssertGreaterThanOrEqual(fieldFrame.height, font.lineHeight, "the field is lower than its line")
        let all = try XCTUnwrap(text.textRange(from: text.beginningOfDocument, to: text.endOfDocument))
        let line = text.convert(text.firstRect(for: all), to: input)
        XCTAssertGreaterThanOrEqual(line.minY, fieldFrame.minY - 0.5, "the line runs over the field")
        XCTAssertLessThanOrEqual(line.maxY, fieldFrame.maxY + 0.5, "the line runs under the field")
        XCTAssertEqual(input.bounds.height, fieldFrame.maxY + KQSpace.x4 + KQSpace.x2, accuracy: 0.01)
        window?.isHidden = true
    }

    /// KHANDAQ (redesign v2, C04, the kit's emoji button; on Android insert_emoji): inside the field at its end, a 44
    /// target named Emoji for VoiceOver; a tap opens the emoji panel (its words end before it), the next brings the
    /// system keyboard back, and VoiceOver hears it selected while the panel is open. Hidden while a voice note
    /// records.
    func testTheEmojiButtonInTheFieldOpensThePanelAndBringsTheKeyboardBack() throws {
        let input = try composer()
        fitToItsHeight(input)
        let field = try XCTUnwrap(find("air.chat.compose.field", in: input), "no field")
        let emoji = try XCTUnwrap(find("air.chat.emoji", in: input) as? AirIconButton, "no emoji button")
        let text = try XCTUnwrap(find("air.chat.field", in: input) as? UITextView, "no text view")
        XCTAssertEqual(emoji.accessibilityLabel, String(localized: "air_compose_emoji"))
        XCTAssertFalse(emoji.isHidden)
        XCTAssertEqual(emoji.bounds.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos))
        let fieldFrame = field.convert(field.bounds, to: input)
        let emojiFrame = emoji.convert(emoji.bounds, to: input)
        XCTAssertEqual(emojiFrame.maxX, fieldFrame.maxX, accuracy: 0.5, "the emoji button is not at the field's end")
        XCTAssertEqual(emojiFrame.midY, fieldFrame.midY, accuracy: 0.5, "the emoji button is not on the field's line")
        XCTAssertLessThanOrEqual(text.convert(text.bounds, to: input).maxX, emojiFrame.minX + 0.5, "the words run under it")

        emoji.sendActions(for: .touchUpInside)
        XCTAssertTrue(text.inputView is EmojiKeyboardView, "the tap did not open the emoji panel")
        XCTAssertNotEqual(emoji.accessibilityTraits & UIAccessibilityTraitSelected, 0)
        emoji.sendActions(for: .touchUpInside)
        XCTAssertNil(text.inputView, "the second tap did not bring the keyboard back")
        XCTAssertEqual(emoji.accessibilityTraits & UIAccessibilityTraitSelected, 0)
        _ = input.resignFirstResponder()

        input.beginLockedRecording(video: false)
        input.layoutIfNeeded()
        XCTAssertTrue(emoji.isHidden, "the emoji button shows over a recording")
        let cancel = try XCTUnwrap(find("air.chat.recording.cancel", in: input) as? UIControl)
        cancel.sendActions(for: .touchUpInside)
        XCTAssertFalse(emoji.isHidden, "the emoji button did not come back after the recording")
    }

    /// KHANDAQ (redesign v2, C04, mockup emoji; 22.12.2026 the tabs, docs/DESIGN-emoji.md 5): the panel on bg, its row
    /// of tabs on sunken: the recents, the eight categories and the backspace in ink-2, the tab of the page shown in
    /// accent on the selected ground, each 44 high, sharing the row between the kit's insets of 10 as the system's
    /// emoji keyboard does; no ABC, which the field's own button does. A reaction's list keeps the tabs, not the
    /// backspace.
    func testTheEmojiPanelTakesTheKitsColours() throws {
        let panel = EmojiKeyboardView(theme: try defaultTheme())
        panel.recents = nil
        panel.frame = CGRect(x: 0, y: 0, width: 390, height: 260)
        panel.layoutIfNeeded()
        XCTAssertTrue(same(panel.backgroundColor, KQColor.bg), "the panel is not on bg")
        let bar = try XCTUnwrap(find("air.emoji.bar", in: panel), "no bar")
        XCTAssertTrue(same(bar.backgroundColor, KQColor.sunken), "the bar is not on sunken")
        XCTAssertEqual(bar.bounds.height, KQSize.tabsIos, accuracy: 0.5)
        XCTAssertNil(find("air.emoji.abc", in: panel), "ABC in the panel")
        let identifiers = EmojiCategory.allCases.map { "air.emoji.tab." + $0.name } + ["air.emoji.backspace"]
        var frames: [CGRect] = []
        for identifier in identifiers {
            let button = try XCTUnwrap(find(identifier, in: panel) as? UIControl, identifier)
            let glyph = try XCTUnwrap(allViews(UIImageView.self, in: button).first, identifier)
            let shown = identifier == "air.emoji.tab." + panel.current.name
            XCTAssertTrue(same(glyph.tintColor, shown ? KQColor.accent : KQColor.ink2), identifier)
            XCTAssertTrue(same(button.backgroundColor ?? .clear, shown ? KQColor.selected : .clear), identifier)
            XCTAssertEqual(button.bounds.height, KQSize.targetIos, accuracy: 0.5, identifier)
            frames.append(button.convert(button.bounds, to: panel))
        }
        XCTAssertEqual(Set(frames.map { ($0.width * 100).rounded() }).count, 1, "the tabs are not of one width")
        XCTAssertEqual(frames.first?.minX ?? 0, 10, accuracy: 0.5)
        XCTAssertEqual(frames.last?.maxX ?? 0, 380, accuracy: 0.5)

        let reaction = EmojiKeyboardView(theme: try defaultTheme(), forReaction: true)
        reaction.frame = CGRect(x: 0, y: 0, width: 390, height: ChatReactionPopup.fullListHeight)
        reaction.layoutIfNeeded()
        XCTAssertFalse(try XCTUnwrap(find("air.emoji.bar", in: reaction), "no bar").isHidden, "a reaction's list has no tabs")
        XCTAssertNotNil(find("air.emoji.tab.recent", in: reaction))
        XCTAssertNil(find("air.emoji.backspace", in: reaction), "a reaction's list has a backspace")
    }

    /// Inside the circle of `plate`, 1 point in from its edge, in the picture of `button` at 4 pixels a point: the
    /// colour most of the pixels have is the plate's accent, and at least 1 in 100 of them stand at 3 to 1 or more
    /// against it, the glyph (the arrow takes some 4 in 100). Where it fails, the views of the button, bottom up.
    private func expectTheArrow(on button: UIButton, plate: UIView, _ name: String,
                                file: StaticString = #filePath, line: UInt = #line) {
        let scale: CGFloat = 4
        guard let picture = LayerPicture(button.layer, scale: scale) else {
            XCTFail("\(name): the button was not drawn", file: file, line: line)
            return
        }
        let circle = plate.convert(plate.bounds, to: button)
        let radius = (min(circle.width, circle.height) / 2 - 1) * scale
        let centreX = circle.midX * scale
        let centreY = circle.midY * scale
        var pixels: [UInt32] = []
        var counts: [UInt32: Int] = [:]
        for y in Int((centreY - radius).rounded(.down))...Int((centreY + radius).rounded(.up)) {
            for x in Int((centreX - radius).rounded(.down))...Int((centreX + radius).rounded(.up)) {
                let across = CGFloat(x) + 0.5 - centreX
                let down = CGFloat(y) + 0.5 - centreY
                if across * across + down * down <= radius * radius {
                    let pixel = picture.pixel(x, y)
                    pixels.append(pixel)
                    counts[pixel, default: 0] += 1
                }
            }
        }
        guard let ground = counts.max(by: { $0.value < $1.value })?.key else {
            XCTFail("\(name): the plate has nothing inside", file: file, line: line)
            return
        }
        let accent = rgba(of: KQColor.accent, plate.traitCollection)
        let isAccent = (0..<4).allSatisfy { byte -> Bool in
            let shift = UInt32(byte * 8)
            return abs(Int((ground >> shift) & 0xFF) - Int((accent >> shift) & 0xFF)) <= 2
        }
        XCTAssertTrue(isAccent, "\(name): the plate is \(String(ground, radix: 16)), not the accent \(String(accent, radix: 16))",
                      file: file, line: line)
        let groundLuminance = luminance(ground)
        let glyph = pixels.filter { pixel -> Bool in
            let other = luminance(pixel)
            return (max(other, groundLuminance) + 0.05) / (min(other, groundLuminance) + 0.05) >= 3
        }.count
        let views = button.subviews.map { view -> String in
            if view === plate {
                return "the plate"
            }
            return view === button.imageView ? "the arrow" : "\(type(of: view))"
        }
        XCTAssertGreaterThanOrEqual(glyph * 100, pixels.count, "\(name): no arrow on the plate, \(glyph) of \(pixels.count) "
                                    + "pixels stand out; the button's views, bottom up: \(views.joined(separator: ", "))",
                                    file: file, line: line)
    }

    /// The composer as tall as it asks at the foot of its screen: composer() gives it 64 points, which are not its
    /// height (the bar of one line is 48 since task 42; before it, 64 were less than it asked, and Auto Layout broke one
    /// constraint or another, the field's height once).
    private func fitToItsHeight(_ input: ChatInputView) {
        let width = input.bounds.width
        let fits = input.systemLayoutSizeFitting(CGSize(width: width, height: UILayoutFittingCompressedSize.height),
                                                 withHorizontalFittingPriority: .required,
                                                 verticalFittingPriority: .fittingSizeLevel)
        let height = ceil(fits.height)
        input.frame = CGRect(x: 0, y: input.frame.maxY - height, width: width, height: height)
        input.setNeedsLayout()
        input.layoutIfNeeded()
    }

    /// The field of a conversation in Air, alone in a window; at the text size `category`, when one is given, and in
    /// the light or the dark of `style`.
    private func composer(category: UIContentSizeCategory? = nil,
                          style: UIUserInterfaceStyle = .unspecified) throws -> ChatInputView {
        let input = ChatInputView(theme: try defaultTheme())
        input.useAirStyle()
        input.voiceButtonEnabled = true
        let screen = UIViewController()
        screen.view.backgroundColor = .white
        screen.view.addSubview(input)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.overrideUserInterfaceStyle = style
        if #available(iOS 17.0, *), let category = category {
            window.traitOverrides.preferredContentSizeCategory = category
        }
        window.rootViewController = screen
        window.isHidden = false
        self.window = window
        screen.view.layoutIfNeeded()
        input.frame = CGRect(x: 0, y: screen.view.bounds.height - 64, width: screen.view.bounds.width, height: 64)
        input.layoutIfNeeded()
        return input
    }
}
