// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import AVKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (inbox #83). Before a video is sent there is no pencil by its caption, as on Android, and the caption keeps
 its place as the pages of photos and videos turn. A video in the gallery plays in its page at once, with the
 controls of the system and no second screen; the page left and the gallery closed stop it and let its player go,
 one player at a time however fast the pages turn. A tap by a playing video keeps the bars of the gallery. During a
 call the video waits, paused with its controls, for a tap.
 */
final class MediaInlineVideoTests: XCTestCase {
    private var window: UIWindow?
    private var directory: URL!
    /// What the app asks to know whether a call is on.
    private var appCallCheck: (() -> Bool)!

    override func setUp() {
        super.setUp()
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("inline-video-\(UUID().uuidString)", isDirectory: true)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        // No call, whatever other tests left: a test of a call says so.
        appCallCheck = InlineVideoPlayer.isCallActive
        InlineVideoPlayer.isCallActive = { false }
    }

    override func tearDown() {
        window?.rootViewController?.presentedViewController?.dismiss(animated: false, completion: nil)
        window?.endEditing(true)
        window?.isHidden = true
        window = nil
        InlineVideoPlayer.isCallActive = appCallCheck
        try? FileManager.default.removeItem(at: directory)
        super.tearDown()
    }

    // MARK: - The pencil before sending

    func testAVideoBeforeSendingShowsNoPencilAndTheCaptionKeepsItsPlace() throws {
        let clip = directory.appendingPathComponent("clip.mov")
        let controller = MediaSendPreviewController(items: [.image(MediaInlineVideoTests.photo(), fileName: "first.jpg"),
                                                            .video(clip, fileName: "clip.mov"),
                                                            .image(MediaInlineVideoTests.photo(), fileName: "third.jpg")],
                                                    maxItemCount: 10)
        let screen = try hostOnScreen(controller)
        let edit = try XCTUnwrap(button("media.preview.edit", in: controller.view))
        let caption = try XCTUnwrap(textViews(in: controller.view).first)
        let bar = try XCTUnwrap(caption.superview)
        XCTAssertFalse(edit.isHidden, "a photo shows no pencil")
        XCTAssertTrue(edit.isEnabled, "the pencil of a photo takes no tap")
        let captionFrame = caption.frame
        let pencilFrame = edit.frame

        try turn(controller, "showNextItem")
        XCTAssertEqual(controller.currentIndex, 1)
        XCTAssertTrue(edit.isHidden, "a video shows the pencil of a photo")
        controller.view.layoutIfNeeded()
        XCTAssertEqual(caption.frame, captionFrame, "the caption moved for the video")
        XCTAssertEqual(edit.frame, pencilFrame, "the room of the pencil went")
        // A tap where the pencil was reaches no control and not the caption: no keyboard comes up by surprise.
        let slot = edit.convert(CGPoint(x: edit.bounds.midX, y: edit.bounds.midY), to: nil)
        let hit = screen.hitTest(slot, with: nil)
        XCTAssertFalse(hit is UIControl, "a tap on the room of the pencil goes to a control")
        XCTAssertFalse(hit?.isDescendant(of: caption) ?? false, "a tap on the room of the pencil goes to the caption")
        XCTAssertTrue(hit === bar, "a tap on the room of the pencil goes to \(String(describing: hit))")

        try turn(controller, "showNextItem")
        XCTAssertEqual(controller.currentIndex, 2)
        XCTAssertFalse(edit.isHidden, "the pencil did not come back for a photo")
        XCTAssertTrue(edit.isEnabled)
        controller.view.layoutIfNeeded()
        XCTAssertEqual(caption.frame, captionFrame, "the caption moved for the photo")

        try turn(controller, "showPreviousItem")
        XCTAssertTrue(edit.isHidden, "the video shows the pencil when the pages turn back")
        controller.view.layoutIfNeeded()
        XCTAssertEqual(caption.frame, captionFrame)
    }

    // MARK: - The video in the gallery

    func testAVideoInTheGalleryPlaysInItsPageAtOnce() throws {
        let clip = try video(named: "clip")
        let gallery = MediaGalleryViewController(items: [galleryItem(clip, isVideo: true)], startIndex: 0)
        _ = try hostOnScreen(gallery)

        let inline = try XCTUnwrap(waitForPlayer(in: gallery), "the video does not play in its page")
        XCTAssertNil(gallery.presentedViewController, "a second screen plays the video")
        XCTAssertEqual(players(of: gallery).count, 1)
        let page = try XCTUnwrap(self.page(0, of: gallery), "no page for the video")
        XCTAssertTrue(inline.view.isDescendant(of: page), "the player is not in the page of the video")
        XCTAssertTrue(inline.showsPlaybackControls, "the player has no controls")
        let player = try XCTUnwrap(inline.player, "the player has nothing to play")
        XCTAssertEqual((player.currentItem?.asset as? AVURLAsset)?.url, clip, "another video plays")
        XCTAssertGreaterThan(player.rate, 0, "the video does not start by itself")
        runMainLoop(for: 5) { player.timeControlStatus == .playing }
        XCTAssertNotEqual(player.timeControlStatus, .paused, "the video stands paused")
        XCTAssertEqual(playButton(in: page)?.isHidden, true, "the play button stays over the playing video")

        // The bars of the gallery stay, clear of the player and its controls.
        let close = try XCTUnwrap(button("media.gallery.close", in: gallery.view))
        let topBar = try XCTUnwrap(close.superview)
        XCTAssertEqual(topBar.alpha, 1)
        XCTAssertGreaterThanOrEqual(inline.view.convert(inline.view.bounds, to: nil).minY,
                                    topBar.convert(topBar.bounds, to: nil).maxY - 0.5, "the top bar covers the player")
    }

    /// During a call a video does not start by itself: its player stands in its page, paused, on the page opened and
    /// on the page turned to. The system shows no controls over a video never played, so the play button of the page
    /// stays over the player, and a tap on it plays that player with the controls of the system. The play mark
    /// before sending is a tap, and plays.
    func testDuringACallAVideoWaitsForATap() throws {
        InlineVideoPlayer.isCallActive = { true }
        let first = try video(named: "first")
        let second = try video(named: "second")
        let gallery = MediaGalleryViewController(items: [galleryItem(first, isVideo: true),
                                                         galleryItem(second, isVideo: true)],
                                                 startIndex: 0)
        _ = try hostOnScreen(gallery)

        let inline = try XCTUnwrap(waitForPlayer(in: gallery), "the video has no player during a call")
        XCTAssertNil(gallery.presentedViewController)
        let firstPage = try XCTUnwrap(page(0, of: gallery))
        XCTAssertTrue(inline.view.isDescendant(of: firstPage))
        let player = try XCTUnwrap(inline.player)
        XCTAssertEqual((player.currentItem?.asset as? AVURLAsset)?.url, first)
        runMainLoop(for: 0.5) { player.rate > 0 }
        XCTAssertEqual(player.rate, 0, "the video started by itself during a call")
        XCTAssertEqual(player.timeControlStatus, .paused)
        let mark = try XCTUnwrap(playButton(in: firstPage))
        XCTAssertFalse(mark.isHidden, "nothing on the page shows how to start the video")
        let markCenter = mark.convert(CGPoint(x: mark.bounds.midX, y: mark.bounds.midY), to: firstPage)
        XCTAssertTrue(firstPage.hitTest(markCenter, with: nil)?.isDescendant(of: mark) == true,
                      "the play button is not over the player")

        mark.sendActions(for: .touchUpInside)
        runMainLoop(for: 3) { player.rate > 0 }
        XCTAssertGreaterThan(player.rate, 0, "the tapped play button did not play the video")
        XCTAssertTrue(mark.isHidden, "the play button stays over the playing video")
        XCTAssertTrue(inline.showsPlaybackControls, "the playing video has no controls")
        XCTAssertTrue(players(of: gallery).count == 1 && players(of: gallery).first === inline,
                      "the tap put in another player")
        XCTAssertNil(gallery.presentedViewController)

        try turn(gallery, toPage: 1)
        let turnedTo = try XCTUnwrap(waitForPlayer(in: gallery)?.player, "the video turned to has no player")
        XCTAssertEqual((turnedTo.currentItem?.asset as? AVURLAsset)?.url, second)
        runMainLoop(for: 0.5) { turnedTo.rate > 0 }
        XCTAssertEqual(turnedTo.rate, 0, "the video turned to started by itself during a call")
        XCTAssertFalse(try XCTUnwrap(playButton(in: try XCTUnwrap(page(1, of: gallery)))).isHidden,
                       "nothing on the page turned to shows how to start its video")

        let preview = MediaSendPreviewController(items: [.video(first, fileName: "first.mp4")])
        _ = try hostOnScreen(preview)
        try XCTUnwrap(button("media.preview.play", in: preview.view)).sendActions(for: .touchUpInside)
        XCTAssertGreaterThan(players(of: preview).first?.player?.rate ?? 0, 0, "the tapped play mark did not play")
    }

    /// The call the gallery asks about is the app's: ours, which CallCoordinator keeps (with CallKit or without),
    /// as the chat sounds see it. A call of the phone comes through CXCallObserver, which a test cannot start.
    func testTheCallAskedAboutIsTheCallOfTheApp() {
        let sounds = AlertAudioPlayer.shared
        let wasOn = sounds.isKhandaqCallActive
        defer {
            sounds.isKhandaqCallActive = wasOn
        }
        sounds.isKhandaqCallActive = true
        XCTAssertTrue(appCallCheck(), "a call of ours is not seen")
        sounds.isKhandaqCallActive = false
        XCTAssertEqual(appCallCheck(), sounds.isInCall)
    }

    func testThePlayButtonOfAVideoPageOpensNoSecondScreen() throws {
        let clip = try video(named: "clip")
        let gallery = MediaGalleryViewController(items: [galleryItem(clip, isVideo: true)], startIndex: 0)
        _ = try hostOnScreen(gallery)
        runMainLoop(for: 1) { self.page(0, of: gallery) != nil }
        let page = try XCTUnwrap(self.page(0, of: gallery))
        let play = try XCTUnwrap(playButton(in: page), "the page of the video has no play button")

        play.sendActions(for: .touchUpInside)
        runMainLoop(for: 1) { gallery.presentedViewController != nil }
        XCTAssertNil(gallery.presentedViewController, "the play button opened a second screen for the video")
        XCTAssertEqual(players(of: gallery).count, 1, "the video does not play in its page")
    }

    func testTurningThePageStopsTheVideoAndLetsGoOfItsPlayer() throws {
        let first = try video(named: "first")
        let second = try video(named: "second")
        let gallery = MediaGalleryViewController(items: [galleryItem(first, isVideo: true),
                                                         galleryItem(try photoFile(), isVideo: false),
                                                         galleryItem(second, isVideo: true)],
                                                 startIndex: 0)
        _ = try hostOnScreen(gallery)
        // The players are let go once nothing holds them: what the test holds goes with the pool.
        var released: [WeakBox] = []
        try autoreleasepool {
            let firstInline = try XCTUnwrap(waitForPlayer(in: gallery), "the first video does not play")
            let firstPlayer = try XCTUnwrap(firstInline.player)
            XCTAssertGreaterThan(firstPlayer.rate, 0)

            try turn(gallery, toPage: 1)
            XCTAssertTrue(players(of: gallery).isEmpty, "the page of a photo keeps a player")
            XCTAssertFalse(firstInline.view.isDescendant(of: gallery.view), "the player of the page left is still there")
            XCTAssertEqual(firstPlayer.rate, 0, "the video of the page left plays on")
            XCTAssertNil(firstPlayer.currentItem, "the player of the page left still holds its video")

            try turn(gallery, toPage: 2)
            let secondInline = try XCTUnwrap(waitForPlayer(in: gallery), "the video of the page turned to does not play")
            XCTAssertEqual((secondInline.player?.currentItem?.asset as? AVURLAsset)?.url, second)
            XCTAssertGreaterThan(secondInline.player?.rate ?? 0, 0)

            // Fast turns: never more than one player, and each one left is stopped.
            released = [WeakBox(firstInline), WeakBox(secondInline)]
            var stopped: [AVPlayer] = [firstPlayer]
            for page in [0, 2, 0, 2, 1, 2, 0, 1] {
                let before = players(of: gallery).first
                let beforePlayer = before?.player
                try turn(gallery, toPage: page)
                let now = players(of: gallery)
                XCTAssertLessThanOrEqual(now.count, 1, "\(now.count) players after the turn to page \(page)")
                if let before = before, let left = beforePlayer, !now.contains(where: { $0 === before }) {
                    stopped.append(left)
                }
                for player in stopped {
                    XCTAssertEqual(player.rate, 0, "a video left plays on after the turn to page \(page)")
                    XCTAssertNil(player.currentItem, "a player left still holds its video after the turn to page \(page)")
                }
                released += now.map { WeakBox($0) }
            }
            XCTAssertTrue(players(of: gallery).isEmpty, "the page of the photo keeps a player")
        }
        // ... and none is kept.
        runMainLoop(for: 3) { !released.contains { $0.value != nil } }
        XCTAssertEqual(released.filter { $0.value != nil }.count, 0, "players of the pages left were kept")
    }

    func testClosingTheGalleryStopsTheVideo() throws {
        let clip = try video(named: "clip")
        let root = GalleryTestScreen()
        _ = try hostOnScreen(root)
        // Over a screen that stands on the screen, as a chat does (iOS batch 10).
        runMainLoop { root.appearances > 0 }
        XCTAssertGreaterThan(root.appearances, 0, "the screen under the gallery did not appear")
        let gallery = MediaGalleryViewController(items: [galleryItem(clip, isVideo: true)], startIndex: 0)
        root.present(gallery, animated: false, completion: nil)
        let player = try XCTUnwrap(waitForPlayer(in: gallery)?.player, "the video does not play")
        XCTAssertGreaterThan(player.rate, 0)

        let close = try XCTUnwrap(button("media.gallery.close", in: gallery.view))
        close.sendActions(for: .touchUpInside)
        // Closed whole: the screen under it appeared again.
        runMainLoop { root.presentedViewController == nil && root.appearances > 1 }
        XCTAssertNil(root.presentedViewController, "the gallery did not close")
        XCTAssertEqual(player.rate, 0, "the video plays on after the gallery closed")
        XCTAssertNil(player.currentItem, "the player still holds the video after the gallery closed")
        XCTAssertTrue(players(of: gallery).isEmpty)
    }

    /// KHANDAQ (iOS batch 10): a gallery on its way out, or closed, starts no player, whatever comes to it late: the end
    /// of its appearance, put off until it had begun to go (the run of batch 10 logged unbalanced appearances), or a
    /// page that settles after it closed. Such a player played on with no gallery left to stop it.
    func testAGalleryThatGoesStartsNoPlayer() throws {
        let clip = try video(named: "clip")
        let root = GalleryTestScreen()
        _ = try hostOnScreen(root)
        runMainLoop { root.appearances > 0 }
        let gallery = MediaGalleryViewController(items: [galleryItem(clip, isVideo: true)], startIndex: 0)
        root.present(gallery, animated: false, completion: nil)
        XCTAssertNotNil(waitForPlayer(in: gallery), "the video does not play")
        let close = try XCTUnwrap(button("media.gallery.close", in: gallery.view))

        close.sendActions(for: .touchUpInside)
        // Going: its player let go as it began to.
        runMainLoop(for: 5) { gallery.isBeingDismissed && self.players(of: gallery).isEmpty }
        XCTAssertTrue(gallery.isBeingDismissed, "the gallery does not go")
        XCTAssertTrue(players(of: gallery).isEmpty, "the player stays as the gallery goes")
        gallery.viewDidAppear(false)
        XCTAssertTrue(players(of: gallery).isEmpty, "a gallery on its way out started a player")

        runMainLoop { root.presentedViewController == nil && root.appearances > 1 }
        XCTAssertNil(root.presentedViewController, "the gallery did not close")
        gallery.scrollViewDidEndDecelerating(try XCTUnwrap(pager(of: gallery)))
        XCTAssertTrue(players(of: gallery).isEmpty, "a closed gallery started a player")
    }

    /// KHANDAQ (#207): a tap on a photo still hides the bars; a tap by a playing video keeps them, as its player shows
    /// and hides its own controls, and a video page brings back bars a photo hid.
    func testATapByAPlayingVideoKeepsTheBars() throws {
        let clip = try video(named: "clip")
        let gallery = MediaGalleryViewController(items: [galleryItem(try photoFile(), isVideo: false),
                                                         galleryItem(clip, isVideo: true)],
                                                 startIndex: 0)
        _ = try hostOnScreen(gallery)
        runMainLoop(for: 1) { self.page(0, of: gallery) != nil }
        let close = try XCTUnwrap(button("media.gallery.close", in: gallery.view))
        let topBar = try XCTUnwrap(close.superview)

        try XCTUnwrap(page(0, of: gallery)).onSingleTap?()
        XCTAssertEqual(topBar.alpha, 0, "a tap on the photo does not hide the bars")

        try turn(gallery, toPage: 1)
        _ = waitForPlayer(in: gallery)
        XCTAssertEqual(topBar.alpha, 1, "the bars stay hidden over the video, whose tap shows its own controls")
        try XCTUnwrap(page(1, of: gallery)).onSingleTap?()
        XCTAssertEqual(topBar.alpha, 1, "a tap by the playing video hid the bars")
    }

    func testAVideoNotOnThisDeviceYetHasNoPlayer() throws {
        let missing = directory.appendingPathComponent("not-yet.mp4")
        let gallery = MediaGalleryViewController(items: [galleryItem(missing, isVideo: true)], startIndex: 0)
        _ = try hostOnScreen(gallery)
        runMainLoop(for: 1) { !self.players(of: gallery).isEmpty || gallery.presentedViewController != nil }
        XCTAssertTrue(players(of: gallery).isEmpty, "a video not on this device has a player")
        XCTAssertNil(gallery.presentedViewController)
        let page = try XCTUnwrap(self.page(0, of: gallery))
        let unavailable = labels(in: page).first { $0.text == String(localized: "media_file_unavailable") }
        XCTAssertEqual(unavailable?.isHidden, false, "the page does not say the file is not here")
        let play = try XCTUnwrap(playButton(in: page))
        XCTAssertTrue(play.isHidden, "a video not on this device offers to play")
        play.sendActions(for: .touchUpInside)
        runMainLoop(for: 0.5) { !self.players(of: gallery).isEmpty || gallery.presentedViewController != nil }
        XCTAssertTrue(players(of: gallery).isEmpty)
        XCTAssertNil(gallery.presentedViewController)

        let preview = MediaSendPreviewController(items: [.video(missing, fileName: "not-yet.mp4")])
        _ = try hostOnScreen(preview)
        try XCTUnwrap(button("media.preview.play", in: preview.view)).sendActions(for: .touchUpInside)
        runMainLoop(for: 0.5) { !self.players(of: preview).isEmpty || preview.presentedViewController != nil }
        XCTAssertTrue(players(of: preview).isEmpty, "a video not on this device has a player before sending")
        XCTAssertNil(preview.presentedViewController)
    }

    // MARK: - The video before sending

    func testTheVideoBeforeSendingPlaysInPlaceAndStopsWithItsPage() throws {
        let clip = try video(named: "clip")
        let controller = MediaSendPreviewController(items: [.video(clip, fileName: "clip.mp4"),
                                                            .image(MediaInlineVideoTests.photo(), fileName: "north-exit.jpg")],
                                                    maxItemCount: 10)
        _ = try hostOnScreen(controller)
        let play = try XCTUnwrap(button("media.preview.play", in: controller.view))
        XCTAssertFalse(play.isHidden)

        play.sendActions(for: .touchUpInside)
        runMainLoop(for: 1) { controller.presentedViewController != nil }
        XCTAssertNil(controller.presentedViewController, "the video opened a second screen")
        let inline = try XCTUnwrap(players(of: controller).first, "the video does not play in place")
        XCTAssertTrue(inline.view.isDescendant(of: controller.view))
        XCTAssertTrue(inline.showsPlaybackControls)
        let player = try XCTUnwrap(inline.player)
        XCTAssertEqual((player.currentItem?.asset as? AVURLAsset)?.url, clip, "another video plays")
        XCTAssertGreaterThan(player.rate, 0, "the video does not start from its mark")
        XCTAssertTrue(play.isHidden, "the play mark stays over the playing video")
        let close = try XCTUnwrap(controller.view.buttons.first { $0.accessibilityLabel == String(localized: "alert_cancel") })
        XCTAssertGreaterThanOrEqual(inline.view.convert(inline.view.bounds, to: nil).minY,
                                    close.convert(close.bounds, to: nil).maxY, "the close button covers the player")

        try turn(controller, "showNextItem")
        XCTAssertEqual(player.rate, 0, "the video plays on under the photo")
        XCTAssertNil(player.currentItem)
        XCTAssertTrue(players(of: controller).isEmpty, "the photo keeps the player of the video")

        try turn(controller, "showPreviousItem")
        XCTAssertFalse(play.isHidden, "the video shows no play mark when the pages turn back")
        XCTAssertTrue(players(of: controller).isEmpty, "the video started by itself before sending")
        XCTAssertEqual(controller.items.count, 2)
    }

    // MARK: - Helpers

    private final class WeakBox {
        weak var value: AnyObject?

        init(_ value: AnyObject) {
            self.value = value
        }
    }

    private func galleryItem(_ url: URL, isVideo: Bool) -> GalleryItem {
        return GalleryItem(url: url, isVideo: isVideo, senderName: "Amina", date: Date(timeIntervalSince1970: 1_790_000_000))
    }

    /// The players of the system that `controller` holds as its children.
    private func players(of controller: UIViewController) -> [AVPlayerViewController] {
        return controller.childViewControllers.compactMap { $0 as? AVPlayerViewController }
    }

    private func waitForPlayer(in controller: UIViewController) -> AVPlayerViewController? {
        runMainLoop(for: 5) { !self.players(of: controller).isEmpty }
        return players(of: controller).first
    }

    private func pager(of gallery: MediaGalleryViewController) -> UICollectionView? {
        return collectionViews(in: gallery.view).first { $0.isPagingEnabled }
    }

    private func page(_ index: Int, of gallery: MediaGalleryViewController) -> MediaPageCell? {
        return pager(of: gallery)?.cellForItem(at: IndexPath(item: index, section: 0)) as? MediaPageCell
    }

    /// The pages turned to `page`, as a swipe that comes to rest there leaves them.
    private func turn(_ gallery: MediaGalleryViewController, toPage page: Int) throws {
        let pager = try XCTUnwrap(self.pager(of: gallery))
        pager.setContentOffset(CGPoint(x: CGFloat(page) * pager.bounds.width, y: 0), animated: false)
        pager.layoutIfNeeded()
        gallery.scrollViewDidEndDecelerating(pager)
    }

    /// What a swipe on the picture before sending calls.
    private func turn(_ controller: MediaSendPreviewController, _ selectorName: String) throws {
        let selector = NSSelectorFromString(selectorName)
        XCTAssertTrue(controller.responds(to: selector), "the preview has no \(selectorName)")
        _ = controller.perform(selector)
    }

    private func playButton(in page: UIView) -> UIButton? {
        return page.buttons.first { $0.accessibilityLabel == String(localized: "air_media_play_video") }
    }

    private func button(_ identifier: String, in view: UIView) -> UIButton? {
        return view.buttons.first { $0.accessibilityIdentifier == identifier }
    }

    private func textViews(in view: UIView) -> [UITextView] {
        return view.subviews.flatMap { subview -> [UITextView] in
            (subview as? UITextView).map { [$0] } ?? self.textViews(in: subview)
        }
    }

    private func labels(in view: UIView) -> [UILabel] {
        return view.subviews.flatMap { subview -> [UILabel] in
            (subview as? UILabel).map { [$0] } ?? self.labels(in: subview)
        }
    }

    private func collectionViews(in view: UIView) -> [UICollectionView] {
        return view.subviews.flatMap { subview -> [UICollectionView] in
            (subview as? UICollectionView).map { [$0] } ?? self.collectionViews(in: subview)
        }
    }

    /// Lets the main loop run until `done` holds, for `seconds` at most.
    private func runMainLoop(for seconds: TimeInterval = 10, until done: () -> Bool) {
        let deadline = Date().addingTimeInterval(seconds)
        while !done() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
    }

    /// On the screen of the app, over what it shows, as the media screens are shown full screen.
    private func hostOnScreen(_ controller: UIViewController) throws -> UIWindow {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        window?.isHidden = true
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

    private func photoFile() throws -> URL {
        let url = directory.appendingPathComponent("photo-\(UUID().uuidString).png")
        try XCTUnwrap(UIImagePNGRepresentation(MediaInlineVideoTests.photo())).write(to: url)
        return url
    }

    /// An H.264 video of two seconds, ten frames a second, each a shade of its own, with no sound.
    private func video(named name: String) throws -> URL {
        let url = directory.appendingPathComponent("\(name).mp4")
        let width = 128
        let height = 96
        let fps: Int32 = 10
        let seconds = 2
        let writer = try AVAssetWriter(outputURL: url, fileType: AVFileType.mp4)
        let input = AVAssetWriterInput(mediaType: AVMediaType.video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: width,
            AVVideoHeightKey: height,
        ])
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: width,
            kCVPixelBufferHeightKey as String: height,
        ])
        writer.add(input)
        XCTAssertTrue(writer.startWriting(), "the writer did not start: \(String(describing: writer.error))")
        writer.startSession(atSourceTime: kCMTimeZero)
        for frame in 0..<(seconds * Int(fps)) {
            while !input.isReadyForMoreMediaData {
                Thread.sleep(forTimeInterval: 0.01)
            }
            var buffer: CVPixelBuffer?
            guard let pool = adaptor.pixelBufferPool,
                  CVPixelBufferPoolCreatePixelBuffer(nil, pool, &buffer) == kCVReturnSuccess,
                  let pixels = buffer else {
                XCTFail("no pixel buffer for frame \(frame)")
                break
            }
            CVPixelBufferLockBaseAddress(pixels, [])
            if let base = CVPixelBufferGetBaseAddress(pixels) {
                memset(base, Int32(frame * 8 % 256), CVPixelBufferGetDataSize(pixels))
            }
            CVPixelBufferUnlockBaseAddress(pixels, [])
            XCTAssertTrue(adaptor.append(pixels, withPresentationTime: CMTimeMake(Int64(frame), fps)))
        }
        input.markAsFinished()
        writer.endSession(atSourceTime: CMTimeMake(Int64(seconds) * Int64(fps), fps))
        let written = expectation(description: "the video is written")
        writer.finishWriting {
            written.fulfill()
        }
        wait(for: [written], timeout: 20)
        XCTAssertEqual(writer.status, .completed, "\(String(describing: writer.error))")
        return url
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
}
