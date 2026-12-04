// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import AVKit
import QuickLook
import XCTest
@testable import Antidote

/**
 The two media screens kept from the fork (redesign stage 3, item 9): the preview before sending and the
 gallery. Their controls were characters typed into buttons (an angle mark, a check mark, an arrow, a
 smiley and a bin), which the brief bans and VoiceOver read out by their character names. They are
 icons now: every control shows an image and no title, and every control VoiceOver reaches has a name.
 */
class MediaScreensSnapshotTest: SnapshotBaseTest {
    private var window: UIWindow?

    override func tearDown() {
        window?.endEditing(true)
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testThePreviewBeforeSending() {
        // As a chat with a person has it: "Add" top right (tester 8265), the pencil by the caption (8264).
        let controller = MediaSendPreviewController(items: [.image(MediaScreensSnapshotTest.photo(), fileName: "north-exit.jpg")],
                                                    maxItemCount: ChatInputViewManager.mediaPerSendLimit)
        host(controller)
        assertEveryControlIsAnIconWithAName(in: controller.view)
        // The caption shows no placeholder, so VoiceOver has only its label to name it by.
        let captions = controller.view.textViews
        XCTAssertEqual(captions.count, 1, "the preview has no caption, or more than one")
        XCTAssertEqual(captions.first?.accessibilityLabel, String(localized: "media_send_caption_hint"),
                       "the caption has no name")
        verifyView(controller.view)
    }

    /// KHANDAQ (ideas 1): one Send, the arrow by the caption (the round check at the top sat where the
    /// photo picker has its own button), and it hands the items over once however often it is tapped.
    func testThePreviewSendsFromItsArrowOnlyAndOnce() {
        let controller = MediaSendPreviewController(items: [.image(MediaScreensSnapshotTest.photo(), fileName: "north-exit.jpg")])
        let delegate = CountingPreviewDelegate()
        controller.delegate = delegate
        host(controller)

        let sends = controller.view.buttons.filter { $0.accessibilityLabel == String(localized: "air_compose_send") }
        XCTAssertEqual(sends.map { $0.accessibilityIdentifier ?? "" }, ["media.preview.send"])
        sends.first?.sendActions(for: .touchUpInside)
        sends.first?.sendActions(for: .touchUpInside)
        XCTAssertEqual(delegate.confirmed, 1, "a second tap sent the photo again")
    }

    /// KHANDAQ (inbox #49): no bar over the keyboard while the caption is written. Its Done did what the
    /// keyboard's own check does, and iOS 26 drew it as a white capsule floating over the keyboard. None in any
    /// way the screen opens: one photo, an album, a video. A file leaves from a sheet with no caption.
    func testTheCaptionPutsNoBarOverTheKeyboard() {
        let photo = MediaScreensSnapshotTest.photo()
        let clip = FileManager.default.temporaryDirectory.appendingPathComponent("media-screens-test-\(UUID().uuidString).mov")
        let screens = [
            MediaSendPreviewController(items: [.image(photo, fileName: "north-exit.jpg")]),
            MediaSendPreviewController(items: [.image(photo, fileName: "first.jpg"), .image(photo, fileName: "second.jpg")],
                                       maxItemCount: ChatInputViewManager.mediaPerSendLimit),
            MediaSendPreviewController(items: [.video(clip, fileName: "clip.mov")]),
        ]
        for screen in screens {
            host(screen)
            let captions = screen.view.textViews
            XCTAssertEqual(captions.count, 1, "\(screen.items)")
            for caption in captions {
                XCTAssertNil(caption.inputAccessoryView, "a bar over the keyboard: \(screen.items)")
                XCTAssertEqual(caption.returnKeyType, .done, "the keyboard has no check to put it away")
            }
        }

        let file = AirPickedFile.confirmation(for: clip, source: UIView()) {}
        XCTAssertEqual(file.textFields?.count ?? 0, 0, "a picked file asks for a caption")
    }

    /// KHANDAQ (inbox #49): the keyboard's check, its Done key, puts the keyboard away. It types no new line
    /// into the caption, and Send hands over the caption as it was written.
    func testTheKeyboardsCheckPutsItAwayAndKeepsTheCaption() throws {
        let controller = MediaSendPreviewController(items: [.image(MediaScreensSnapshotTest.photo(), fileName: "north-exit.jpg")])
        let delegate = CountingPreviewDelegate()
        controller.delegate = delegate
        host(controller)
        window?.makeKey()
        let caption = try XCTUnwrap(controller.view.textViews.first)
        XCTAssertTrue(caption.becomeFirstResponder(), "the caption takes no typing")

        type("And now with a caption", into: caption)
        type("\n", into: caption)

        XCTAssertFalse(caption.isFirstResponder, "the check left the keyboard up")
        XCTAssertEqual(caption.text, "And now with a caption", "the check changed the caption")
        let send = try XCTUnwrap(controller.view.buttons.first { $0.accessibilityIdentifier == "media.preview.send" })
        send.sendActions(for: .touchUpInside)
        XCTAssertEqual(delegate.caption, "And now with a caption", "Send handed over another caption")
    }

    /// KHANDAQ (inbox #49): the caption stands 12 pt over the keyboard, as the field of a chat does, and 12 pt over
    /// the home indicator once the keyboard is down, with the bar down to the bottom of the screen. The bar stood on
    /// the keyboard with the room of the home indicator still under the caption: a dark band of 46 pt.
    func testTheCaptionStandsOnTheKeyboardWithNoBandUnderIt() throws {
        // TestFlight 143031: in the run of every class the keyboard did not go down here (no UIKeyboardDidHide in 20 s,
        // the caption still 314 pt up). Alone the class passed three times in three, and twice each after the classes
        // before it that use a keyboard (MediaGallerySwipeDismissTests, MediaInlineVideoTests). Whatever keyboard an
        // earlier test left up goes first.
        putAwayEveryKeyboard()
        let controller = MediaSendPreviewController(items: [.image(MediaScreensSnapshotTest.photo(), fileName: "north-exit.jpg")])
        let screen = try hostOnScreen(controller)
        let caption = try XCTUnwrap(controller.view.textViews.first)
        let bar = try XCTUnwrap(caption.superview)
        var keyboard = CGRect.null
        let shown = XCTNSNotificationExpectation(name: NSNotification.Name.UIKeyboardDidShow)
        shown.handler = { notification in
            keyboard = (notification.userInfo?[UIKeyboardFrameEndUserInfoKey] as? NSValue)?.cgRectValue ?? .null
            return true
        }
        XCTAssertTrue(caption.becomeFirstResponder(), "the caption takes no typing")
        guard XCTWaiter.wait(for: [shown], timeout: 20) == .completed else {
            throw XCTSkip("the keyboard did not come up in 20 s; it does not while a hardware keyboard is connected")
        }
        controller.view.layoutIfNeeded()
        XCTAssertEqual(keyboard.minY - caption.convert(caption.bounds, to: nil).maxY, 12, accuracy: 0.5,
                       "the caption does not stand on the keyboard")

        let hidden = XCTNSNotificationExpectation(name: NSNotification.Name.UIKeyboardDidHide)
        controller.view.endEditing(true)
        if XCTWaiter.wait(for: [hidden], timeout: 20) != .completed {
            // The app holds the keyboard up: that is a fault of ours, named. Nothing in it does: the keyboard of the
            // simulator did not answer, as when it does not come up.
            let holder = Self.firstResponder()
            XCTAssertNil(holder, "the keyboard stays up for \(holder.map { String(describing: $0) } ?? "")")
            if holder == nil {
                let before = TestRunTrail.shared.classBefore(self) ?? "not known"
                throw XCTSkip("the keyboard of the simulator did not go down in 20 s, with nothing in the app holding it; "
                              + "the class before this one: \(before)")
            }
        }
        controller.view.layoutIfNeeded()
        let overTheHomeIndicator = screen.bounds.maxY - screen.safeAreaInsets.bottom
        XCTAssertEqual(overTheHomeIndicator - caption.convert(caption.bounds, to: nil).maxY, 12, accuracy: 0.5,
                       "the caption does not stand over the home indicator")
        XCTAssertEqual(bar.convert(bar.bounds, to: nil).maxY, screen.bounds.maxY, accuracy: 0.5,
                       "the bar does not reach the bottom of the screen")
    }

    /// No snapshot: the gallery's date follows the app language and the time zone of the machine.
    func testTheGalleryClosesWithAnIconThatHasAName() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("media-screens-test.png")
        try XCTUnwrap(UIImagePNGRepresentation(MediaScreensSnapshotTest.photo())).write(to: url)
        defer {
            try? FileManager.default.removeItem(at: url)
        }
        let item = GalleryItem(url: url, isVideo: false, senderName: "Amina", date: Date(timeIntervalSince1970: 1_790_000_000))
        let controller = MediaGalleryViewController(items: [item], startIndex: 0)
        host(controller)
        assertEveryControlIsAnIconWithAName(in: controller.view)

        let close = controller.view.buttons.first { $0.accessibilityIdentifier == "media.gallery.close" }
        XCTAssertEqual(close?.accessibilityLabel, String(localized: "qr_close_button"))
        XCTAssertEqual(close?.isHidden, false)
    }

    /// KHANDAQ (tester 8263): the gallery hands the file shown to the share sheet (Save Video or Image, Save to
    /// Files, another app), as QuickLook does for the other files.
    func testTheGallerySharesTheFileShown() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("media-screens-share-\(UUID().uuidString).png")
        try XCTUnwrap(UIImagePNGRepresentation(MediaScreensSnapshotTest.photo())).write(to: url)
        defer {
            try? FileManager.default.removeItem(at: url)
        }
        let item = GalleryItem(url: url, isVideo: false, senderName: "Amina", date: Date(timeIntervalSince1970: 1_790_000_000))
        let controller = MediaGalleryViewController(items: [item], startIndex: 0)
        host(controller)

        let share = try XCTUnwrap(controller.view.buttons.first { $0.accessibilityIdentifier == "media.gallery.share" })
        XCTAssertEqual(share.accessibilityLabel, String(localized: "air_first_share"))
        XCTAssertFalse(share.isHidden)
        XCTAssertEqual(share.allTargets.count, 1, "Share does nothing")
        XCTAssertNotNil(controller.makeShareSheet(), "no share sheet for the photo shown")

        // A file that is not on this device (any more) has nothing to share.
        try FileManager.default.removeItem(at: url)
        XCTAssertNil(controller.makeShareSheet())
    }

    /// KHANDAQ (tester 8263): a picked video keeps its extension, so Saved Messages shows and opens it as a
    /// video: the picker suggests "Clip", and the video was kept as a file of data under that name.
    func testAPickedVideoIsNamedWithItsExtension() {
        let staged = URL(fileURLWithPath: "/tmp/9F1C7E.mp4")
        XCTAssertEqual(PickedMediaLoader.videoFileName(suggested: "Clip-QA", staged: staged), "Clip-QA.mp4")
        XCTAssertEqual(PickedMediaLoader.videoFileName(suggested: "Clip-QA.MP4", staged: staged), "Clip-QA.MP4")
        XCTAssertEqual(PickedMediaLoader.videoFileName(suggested: "Trip.2024", staged: staged), "Trip.2024.mp4")
        XCTAssertNil(PickedMediaLoader.videoFileName(suggested: nil, staged: staged))
        XCTAssertNil(PickedMediaLoader.videoFileName(suggested: "", staged: staged))
    }

    /// KHANDAQ (tester 8264): the pencil by the caption, where the smiley only opened the keyboard, offers
    /// crop and markup at once; a video has nothing to edit, and shows no pencil (inbox #83).
    func testThePencilByTheCaptionOffersCropAndMarkupForAPhotoOnly() throws {
        let controller = MediaSendPreviewController(items: [.image(MediaScreensSnapshotTest.photo(), fileName: "north-exit.jpg")])
        host(controller)

        let edit = try XCTUnwrap(controller.view.buttons.first { $0.accessibilityIdentifier == "media.preview.edit" })
        XCTAssertEqual(edit.accessibilityLabel, String(localized: "chat_edit_action"))
        XCTAssertTrue(edit.showsMenuAsPrimaryAction, "a tap on the pencil does not open its menu")
        XCTAssertEqual(edit.menu?.children.map { $0.title },
                       [String(localized: "media_edit_crop"), String(localized: "media_edit_markup")])
        XCTAssertTrue(edit.isEnabled)
        let caption = try XCTUnwrap(controller.view.textViews.first)
        XCTAssertTrue(edit.superview === caption.superview, "the pencil is not by the caption")
        XCTAssertLessThan(edit.frame.maxX, caption.frame.minX + 1, "the pencil is not before the caption")

        let clip = FileManager.default.temporaryDirectory.appendingPathComponent("media-screens-test-\(UUID().uuidString).mov")
        let video = MediaSendPreviewController(items: [.video(clip, fileName: "clip.mov")])
        host(video)
        let videoEdit = try XCTUnwrap(video.view.buttons.first { $0.accessibilityIdentifier == "media.preview.edit" })
        XCTAssertTrue(videoEdit.isHidden, "a video shows the pencil of a photo")
    }

    /// KHANDAQ (inbox #58, #83): the play mark over a video before it is sent is a button that plays the video in
    /// place, as the gallery plays one, with no second screen; the mark was a picture that took no tap. A photo
    /// shows no mark, and a video whose copy is gone plays nothing.
    func testTheVideoBeforeSendingPlaysFromItsMark() throws {
        let photo = MediaSendPreviewController(items: [.image(MediaScreensSnapshotTest.photo(), fileName: "north-exit.jpg")])
        host(photo)
        XCTAssertNotEqual(photo.view.buttons.first { $0.accessibilityIdentifier == "media.preview.play" }?.isHidden, false,
                          "a photo shows the play mark")

        let clip = FileManager.default.temporaryDirectory.appendingPathComponent("media-screens-play-\(UUID().uuidString).mov")
        try Data(repeating: 1, count: 16).write(to: clip)
        defer {
            try? FileManager.default.removeItem(at: clip)
        }
        let controller = MediaSendPreviewController(items: [.video(clip, fileName: "clip.mov")])
        // On the screen of the app, as the preview is shown.
        _ = try hostOnScreen(controller)
        assertEveryControlIsAnIconWithAName(in: controller.view)
        let play = try XCTUnwrap(controller.view.buttons.first { $0.accessibilityIdentifier == "media.preview.play" },
                                 "the play mark of the video is not a button")
        XCTAssertFalse(play.isHidden, "the video shows no play mark")
        XCTAssertEqual(play.accessibilityLabel, String(localized: "air_media_play_video"))

        play.sendActions(for: .touchUpInside)
        runMainLoop(for: 0.5) { controller.presentedViewController != nil }
        XCTAssertNil(controller.presentedViewController, "the video opened a second screen")
        let player = try XCTUnwrap(controller.childViewControllers.compactMap { $0 as? AVPlayerViewController }.first,
                                   "the video does not play")
        XCTAssertTrue(player.view.isDescendant(of: controller.view), "the video plays somewhere else")
        XCTAssertEqual((player.player?.currentItem?.asset as? AVURLAsset)?.url, clip, "another video plays")
        // The video is still there to send.
        XCTAssertEqual(controller.items.count, 1)

        try FileManager.default.removeItem(at: clip)
        let gone = MediaSendPreviewController(items: [.video(clip, fileName: "clip.mov")])
        _ = try hostOnScreen(gone)
        try XCTUnwrap(gone.view.buttons.first { $0.accessibilityIdentifier == "media.preview.play" })
            .sendActions(for: .touchUpInside)
        runMainLoop(for: 0.3) { gone.presentedViewController != nil || !gone.childViewControllers.isEmpty }
        XCTAssertNil(gone.presentedViewController, "a video that is gone opened the player")
        XCTAssertTrue(gone.childViewControllers.isEmpty, "a video that is gone has a player")
    }

    /// KHANDAQ (tester 8264/8265): the words of the pencil's menu and of "Add" in every language the app ships.
    func testTheWordsOfEditAndAddAreInEveryLanguage() {
        assertTranslated(["media_send_add_more", "media_edit_crop", "media_edit_markup"])
    }

    /// KHANDAQ (tester 8265): "Add" is there while the send takes more, and what it brings comes after what is
    /// there, up to the limit; a video copied for an item past the limit is removed.
    func testAddBringsMoreUpToTheLimitOfTheSend() throws {
        let single = MediaSendPreviewController(items: [.image(MediaScreensSnapshotTest.photo(), fileName: nil)])
        host(single)
        XCTAssertEqual(single.view.buttons.first { $0.accessibilityIdentifier == "media.preview.add" }?.isHidden, true,
                       "a send of one item at a time offers more")

        let controller = MediaSendPreviewController(items: [.image(MediaScreensSnapshotTest.photo(), fileName: "first.jpg")],
                                                    maxItemCount: 3)
        host(controller)
        let add = try XCTUnwrap(controller.view.buttons.first { $0.accessibilityIdentifier == "media.preview.add" })
        XCTAssertFalse(add.isHidden, "the send takes more, and Add is not there")
        XCTAssertEqual(add.accessibilityLabel, String(localized: "media_send_add_more"))

        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("add-more-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        defer {
            try? FileManager.default.removeItem(at: directory)
        }
        let kept = directory.appendingPathComponent("kept.mov")
        let leftOut = directory.appendingPathComponent("left-out.mov")
        try Data(repeating: 1, count: 16).write(to: kept)
        try Data(repeating: 2, count: 16).write(to: leftOut)

        controller.appendItems([.image(MediaScreensSnapshotTest.photo(), fileName: "second.jpg"),
                                .video(kept, fileName: "kept.mov"),
                                .video(leftOut, fileName: "left-out.mov")])

        XCTAssertEqual(controller.items.count, 3)
        guard case .image(_, let second) = controller.items[1], case .video(let third, _) = controller.items[2] else {
            return XCTFail("the items came in another order: \(controller.items)")
        }
        XCTAssertEqual(second, "second.jpg")
        XCTAssertEqual(third, kept)
        XCTAssertEqual(controller.currentIndex, 1, "the first item that came is not the one shown")
        XCTAssertTrue(add.isHidden, "the send is full, and Add is still there")
        XCTAssertTrue(FileManager.default.fileExists(atPath: kept.path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: leftOut.path), "the video past the limit stayed on the disk")
    }

    /// KHANDAQ (tester 8265): what "Add" was still loading when Close was tapped is not taken, and a video
    /// copied for it is removed.
    func testWhatAddBringsAfterCloseIsLeftOut() throws {
        let controller = MediaSendPreviewController(items: [.image(MediaScreensSnapshotTest.photo(), fileName: nil)],
                                                    maxItemCount: 3)
        let delegate = CountingPreviewDelegate()
        controller.delegate = delegate
        host(controller)
        let close = try XCTUnwrap(controller.view.buttons.first { $0.accessibilityLabel == String(localized: "alert_cancel") })
        close.sendActions(for: .touchUpInside)

        let late = FileManager.default.temporaryDirectory.appendingPathComponent("add-late-\(UUID().uuidString).mov")
        try Data(repeating: 3, count: 16).write(to: late)
        defer {
            try? FileManager.default.removeItem(at: late)
        }
        controller.appendItems([.video(late, fileName: "late.mov")])

        XCTAssertEqual(controller.items.count, 1, "the preview took items after it was closed")
        XCTAssertFalse(FileManager.default.fileExists(atPath: late.path), "the video that came late stayed on the disk")
    }

    /// KHANDAQ (tester 8264): the markup of QuickLook works on a copy in a folder of its own; what it saves is
    /// what goes out, under the photo's name, and the photo it was made from stays as it was. The folder goes
    /// when QuickLook closes.
    func testTheMarkupIsWhatGetsSentAndThePhotoItCameFromStays() throws {
        let original = MediaScreensSnapshotTest.photo()
        let controller = MediaSendPreviewController(items: [.image(original, fileName: "north-exit.jpg")])
        let delegate = CountingPreviewDelegate()
        controller.delegate = delegate
        host(controller)

        var finished = false
        let editor = try XCTUnwrap(MediaMarkupEditor(image: original) { edited in
            controller.replaceImage(at: 0, with: edited)
        })
        editor.onFinished = {
            finished = true
        }
        XCTAssertTrue(editor.fileURL.path.hasPrefix(FileManager.default.temporaryDirectory.path))
        let copied = try XCTUnwrap(UIImage(contentsOfFile: editor.fileURL.path))
        XCTAssertEqual(copied.size, original.size, "QuickLook was handed another picture")

        // What QuickLook does when the markup is saved: the copy is overwritten, then the delegate is told.
        try XCTUnwrap(UIImageJPEGRepresentation(MediaScreensSnapshotTest.marked(copied), 0.95)).write(to: editor.fileURL)
        let quickLook = editor.makePreviewController()
        XCTAssertEqual(editor.previewController(quickLook, editingModeFor: editor.fileURL as NSURL), .updateContents)
        editor.previewController(quickLook, didUpdateContentsOf: editor.fileURL as NSURL)

        let send = try XCTUnwrap(controller.view.buttons.first { $0.accessibilityIdentifier == "media.preview.send" })
        send.sendActions(for: .touchUpInside)
        guard delegate.items.count == 1, case .image(let sent, let name) = delegate.items[0] else {
            return XCTFail("the send handed over \(delegate.items)")
        }
        XCTAssertEqual(name, "north-exit.jpg")
        XCTAssertTrue(MediaScreensSnapshotTest.isRed(sent, at: CGPoint(x: 30, y: 30)), "the mark is not in what was sent")
        XCTAssertFalse(MediaScreensSnapshotTest.isRed(original, at: CGPoint(x: 30, y: 30)), "the photo it came from was changed")

        let folder = editor.fileURL.deletingLastPathComponent()
        editor.previewControllerDidDismiss(quickLook)
        XCTAssertTrue(finished)
        XCTAssertFalse(FileManager.default.fileExists(atPath: folder.path), "the copy stayed after QuickLook closed")
    }

    /// When QuickLook cannot overwrite the copy it hands over an edited copy of its own, which is taken the same.
    func testAnEditedCopyFromQuickLookIsTakenToo() throws {
        let original = MediaScreensSnapshotTest.photo()
        var edits: [UIImage] = []
        let editor = try XCTUnwrap(MediaMarkupEditor(image: original) { edits.append($0) })
        let copy = FileManager.default.temporaryDirectory.appendingPathComponent("markup-copy-\(UUID().uuidString).jpg")
        defer {
            try? FileManager.default.removeItem(at: copy)
        }
        try XCTUnwrap(UIImageJPEGRepresentation(MediaScreensSnapshotTest.marked(original), 0.95)).write(to: copy)

        editor.previewController(editor.makePreviewController(), didSaveEditedCopyOf: editor.fileURL as NSURL, at: copy)

        XCTAssertEqual(edits.count, 1)
        XCTAssertTrue(edits.first.map { MediaScreensSnapshotTest.isRed($0, at: CGPoint(x: 30, y: 30)) } ?? false)
    }

    private func assertEveryControlIsAnIconWithAName(in view: UIView, file: StaticString = #file, line: UInt = #line) {
        let buttons = view.buttons
        XCTAssertFalse(buttons.isEmpty, "no controls on the screen", file: file, line: line)
        for button in buttons {
            let title = button.title(for: .normal) ?? ""
            XCTAssertTrue(title.isEmpty, "a control still types its mark: \(title)", file: file, line: line)
            // KHANDAQ (task 14): a control of words and an icon (Send again) carries its icon in its configuration.
            XCTAssertNotNil(button.image(for: .normal) ?? button.configuration?.image, "a control without its icon",
                            file: file, line: line)
            if button.isAccessibilityElement {
                XCTAssertFalse((button.accessibilityLabel ?? "").isEmpty, "a control VoiceOver reaches has no name",
                               file: file, line: line)
            }
        }
    }

    /// Types `text` into `field` as the keyboard does: the field's delegate is asked first, and what it turns
    /// down does not go in (insertText alone does not ask it).
    private func type(_ text: String, into field: UITextView) {
        if field.delegate?.textView?(field, shouldChangeTextIn: field.selectedRange, replacementText: text) ?? true {
            field.insertText(text)
        }
    }

    /// Lets the main loop run until `done` holds, for `seconds` at most.
    private func runMainLoop(for seconds: TimeInterval = 10, until done: () -> Bool) {
        let deadline = Date().addingTimeInterval(seconds)
        while !done() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
    }

    /// In a window of its own, as the screens are shown full screen in the app.
    private func host(_ controller: UIViewController) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.frame = window.bounds
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        self.window = window
    }

    /// Puts away the keyboard of every window of the app, a window an earlier test left behind included.
    private func putAwayEveryKeyboard() {
        for window in UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).flatMap({ $0.windows }) {
            window.endEditing(true)
        }
        RunLoop.main.run(until: Date().addingTimeInterval(0.1))
    }

    /// The view of the app that holds the keyboard, if any.
    private static func firstResponder() -> UIView? {
        let windows = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap { $0.windows }
        func find(in view: UIView) -> UIView? {
            if view.isFirstResponder {
                return view
            }
            for subview in view.subviews {
                if let found = find(in: subview) {
                    return found
                }
            }
            return nil
        }
        for window in windows {
            if let found = find(in: window) {
                return found
            }
        }
        return nil
    }

    /// On the screen of the app, over what it shows: the keyboard comes up only for a window there.
    private func hostOnScreen(_ controller: UIViewController) throws -> UIWindow {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.windowLevel = UIWindowLevelNormal + 1
        window.rootViewController = controller
        window.makeKeyAndVisible()
        controller.view.layoutIfNeeded()
        self.window = window
        return window
    }

    /// A plain picture with a horizon, the same on every run.
    private static func photo() -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let size = CGSize(width: 300, height: 400)
        return UIGraphicsImageRenderer(size: size, format: format).image { context in
            UIColor(red: 0.20, green: 0.42, blue: 0.55, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
            UIColor(red: 0.93, green: 0.80, blue: 0.55, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 260, width: 300, height: 140))
        }
    }

    /// `image` with a red square in its top left corner, as a markup would draw it.
    private static func marked(_ image: UIImage) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = image.scale
        return UIGraphicsImageRenderer(size: image.size, format: format).image { context in
            image.draw(at: .zero)
            UIColor.red.setFill()
            context.fill(CGRect(x: 10, y: 10, width: 50, height: 50))
        }
    }

    /// The pixel of `image` at `point` (in points) is red, give or take what JPEG does to it.
    private static func isRed(_ image: UIImage, at point: CGPoint) -> Bool {
        var pixel = [UInt8](repeating: 0, count: 4)
        let drawn = pixel.withUnsafeMutableBytes { bytes -> Bool in
            guard let context = CGContext(data: bytes.baseAddress, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                                          space: CGColorSpaceCreateDeviceRGB(),
                                          bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
                return false
            }
            UIGraphicsPushContext(context)
            // Flipped to UIKit's coordinates, and moved so that `point` lands on the one pixel.
            context.translateBy(x: 0, y: 1)
            context.scaleBy(x: 1, y: -1)
            image.draw(at: CGPoint(x: -point.x, y: -point.y))
            UIGraphicsPopContext()
            return true
        }
        return drawn && pixel[0] > 200 && pixel[1] < 60 && pixel[2] < 60
    }
}


/// Counts what the preview hands over, and leaves it on screen.
private final class CountingPreviewDelegate: MediaSendPreviewControllerDelegate {
    private(set) var confirmed = 0
    /// What the last Send handed over.
    private(set) var items: [MediaSendPreviewItem] = []
    private(set) var caption: String?

    func mediaSendPreviewControllerDidCancel(_ controller: MediaSendPreviewController) {}

    func mediaSendPreviewController(_ controller: MediaSendPreviewController,
                                    didConfirm items: [MediaSendPreviewItem],
                                    caption: String) {
        confirmed += 1
        self.items = items
        self.caption = caption
    }
}

private extension UIView {
    /// Every button under this view, hidden ones included.
    var buttons: [UIButton] {
        var found: [UIButton] = []
        for view in subviews {
            if let button = view as? UIButton {
                found.append(button)
            }
            found += view.buttons
        }
        return found
    }

    /// Every text view under this view.
    var textViews: [UITextView] {
        return subviews.flatMap { view -> [UITextView] in
            (view as? UITextView).map { [$0] } ?? view.textViews
        }
    }
}
