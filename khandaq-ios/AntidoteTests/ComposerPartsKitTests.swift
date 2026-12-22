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

        // A voice note after it: its Cancel says its word and its Send has the plate of the field again, the kit's
        // round plate of the action colour (redesign v2, C04).
        cancel.sendActions(for: .touchUpInside)
        input.beginLockedRecording(video: false)
        input.layoutIfNeeded()
        XCTAssertFalse(stop.iconLook)
        XCTAssertTrue(same(stop.backgroundColor, KQColor.accent), "a voice note's Send keeps its plate")
        XCTAssertTrue(same(stop.tintColor, KQColor.onAccent))
        XCTAssertEqual(stop.layer.cornerRadius, KQSize.targetIos / 2)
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

    /// KHANDAQ (redesign v2, C03, the kit's .compose): the write field on field-fill at the composer's radius with no
    /// frame, also while it has the focus; the paperclip outside it at the start and the microphone, or send, on the
    /// round plate of the action colour at the end, 4 apart, the row 10 in from the sides; an edit's field starts
    /// where the paperclip stood. Right to left the row mirrors.
    func testTheComposerIsTheKitsFieldBetweenThePaperclipAndTheRoundPlate() throws {
        for rightToLeft in [false, true] {
            let input = try composer()
            fitToItsHeight(input)
            if rightToLeft {
                input.forceRightToLeft()
                input.setNeedsLayout()
                input.layoutIfNeeded()
            }
            let context = rightToLeft ? "right to left" : "left to right"
            let field = try XCTUnwrap(find("air.chat.compose.field", in: input), "no field")
            let attach = try XCTUnwrap(find("air.chat.attach", in: input), "no paperclip")
            let voice = try XCTUnwrap(find("air.chat.voice", in: input) as? UIButton, "no microphone")
            let send = try XCTUnwrap(find("air.chat.send", in: input) as? UIButton, "no send")
            XCTAssertTrue(same(field.backgroundColor, KQColor.fieldFill), context)
            XCTAssertEqual(field.layer.cornerRadius, KQRadius.composer, context)
            XCTAssertEqual(field.layer.borderWidth, 0, "the field has a frame (\(context))")
            XCTAssertGreaterThanOrEqual(field.bounds.height, KQSize.targetIos - 0.5, context)
            for plate in [voice, send] {
                XCTAssertTrue(same(plate.backgroundColor, KQColor.accent), "\(plate.accessibilityIdentifier ?? ""): \(context)")
                XCTAssertTrue(same(plate.tintColor, KQColor.onAccent), context)
                XCTAssertEqual(plate.layer.cornerRadius, KQSize.targetIos / 2, context)
            }
            let fieldFrame = field.convert(field.bounds, to: input)
            let attachFrame = attach.convert(attach.bounds, to: input)
            let voiceFrame = voice.convert(voice.bounds, to: input)
            let width = input.bounds.width
            if rightToLeft {
                XCTAssertEqual(attachFrame.maxX, width - ChatInputView.airRowInset, accuracy: 0.5, context)
                XCTAssertEqual(fieldFrame.maxX, attachFrame.minX - KQSpace.x4, accuracy: 0.5, "the paperclip is in the field")
                XCTAssertEqual(voiceFrame.minX, ChatInputView.airRowInset, accuracy: 0.5, context)
                XCTAssertEqual(fieldFrame.minX, voiceFrame.maxX + KQSpace.x4, accuracy: 0.5, context)
            }
            else {
                XCTAssertEqual(attachFrame.minX, ChatInputView.airRowInset, accuracy: 0.5, context)
                XCTAssertEqual(fieldFrame.minX, attachFrame.maxX + KQSpace.x4, accuracy: 0.5, "the paperclip is in the field")
                XCTAssertEqual(voiceFrame.maxX, width - ChatInputView.airRowInset, accuracy: 0.5, context)
                XCTAssertEqual(fieldFrame.maxX, voiceFrame.minX - KQSpace.x4, accuracy: 0.5, context)
            }
            XCTAssertEqual(voiceFrame.maxY, fieldFrame.maxY, accuracy: 0.5, "the microphone left the field's foot")
            XCTAssertEqual(fieldFrame.minY, ChatInputView.airRowInset, accuracy: 0.5, context)

            _ = input.becomeFirstResponder()
            XCTAssertEqual(field.layer.borderWidth, 0, "a ring while the field has the focus (\(context))")
            _ = input.resignFirstResponder()

            input.editsMessage = true
            input.layoutIfNeeded()
            let edited = field.convert(field.bounds, to: input)
            if rightToLeft {
                XCTAssertEqual(edited.maxX, width - ChatInputView.airRowInset, accuracy: 0.5, "an edit's field (\(context))")
            }
            else {
                XCTAssertEqual(edited.minX, ChatInputView.airRowInset, accuracy: 0.5, "an edit's field (\(context))")
            }
            input.editsMessage = false
            window?.isHidden = true
        }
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
        XCTAssertEqual(emojiFrame.maxY, fieldFrame.maxY, accuracy: 0.5)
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

    /// The composer as tall as it asks at the foot of its screen: the 64 points of composer() are less than the row,
    /// the hint and their insets, and Auto Layout then breaks one constraint or another (the field's height, once).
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

    /// The field of a conversation in Air, alone in a window.
    private func composer() throws -> ChatInputView {
        let input = ChatInputView(theme: try defaultTheme())
        input.useAirStyle()
        input.voiceButtonEnabled = true
        let screen = UIViewController()
        screen.view.backgroundColor = .white
        screen.view.addSubview(input)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = screen
        window.isHidden = false
        self.window = window
        screen.view.layoutIfNeeded()
        input.frame = CGRect(x: 0, y: screen.view.bounds.height - 64, width: screen.view.bounds.width, height: 64)
        input.layoutIfNeeded()
        return input
    }
}
