// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import AVKit
import UIKit.UIGestureRecognizerSubclass
import XCTest
@testable import Antidote

/// A pan that reports the drag a test plays through it.
private final class PlayedPan: UIPanGestureRecognizer {
    var playedState: UIGestureRecognizer.State = .possible
    var playedTranslation: CGPoint = .zero
    var playedVelocity: CGPoint = .zero

    override var state: UIGestureRecognizer.State {
        get { return playedState }
        set { playedState = newValue }
    }

    override func translation(in view: UIView?) -> CGPoint {
        return playedTranslation
    }

    override func velocity(in view: UIView?) -> CGPoint {
        return playedVelocity
    }
}

/**
 KHANDAQ (inbox #92): the gallery closes with a swipe, as in Telegram. The photo or the video follows a finger dragged up
 or down, the black behind it fades and the bars hide; let go past 18 % of the height, or thrown faster than 800 points
 a second the way it was dragged, it leaves that way and the gallery closes as its back button closes it, the video
 stopped; short of that it goes back and the black and the bars come back. A sideways drag turns the pages, a drag on a
 zoomed-in photo moves the photo, and the time bar and the controls of a video keep their drags. With Reduce Motion
 nothing flies. VoiceOver's escape closes the gallery too, and so does the end of the message of the item shown (task
 31).
 */
final class MediaGallerySwipeDismissTests: XCTestCase {
    private typealias Swipe = MediaDismissSwipe

    private var window: UIWindow?
    private var directory: URL!
    private var appCallCheck: (() -> Bool)!
    private var appReduceMotion: (() -> Bool)!
    private var appSnapshot: ((UIView) -> UIView?)!

    override func setUp() {
        super.setUp()
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("swipe-dismiss-\(UUID().uuidString)", isDirectory: true)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        appCallCheck = InlineVideoPlayer.isCallActive
        InlineVideoPlayer.isCallActive = { false }
        appReduceMotion = MediaGalleryViewController.isReduceMotionEnabled
        MediaGalleryViewController.isReduceMotionEnabled = { false }
        appSnapshot = MediaGalleryViewController.systemSnapshot
    }

    override func tearDown() {
        window?.rootViewController?.presentedViewController?.dismiss(animated: false, completion: nil)
        window?.isHidden = true
        window = nil
        InlineVideoPlayer.isCallActive = appCallCheck
        MediaGalleryViewController.isReduceMotionEnabled = appReduceMotion
        MediaGalleryViewController.systemSnapshot = appSnapshot
        try? FileManager.default.removeItem(at: directory)
        super.tearDown()
    }

    // MARK: - The numbers

    func testAReleasePastEighteenPercentOfTheHeightCloses() {
        let height: CGFloat = 800
        let edge = height * Swipe.distanceShare
        XCTAssertEqual(edge, 144, accuracy: 0.001)
        XCTAssertEqual(Swipe.release(offset: edge, velocity: 0, height: height), .closeDown)
        XCTAssertEqual(Swipe.release(offset: edge - 0.5, velocity: 0, height: height), .settle)
        XCTAssertEqual(Swipe.release(offset: -edge, velocity: 0, height: height), .closeUp)
        XCTAssertEqual(Swipe.release(offset: -(edge - 0.5), velocity: 0, height: height), .settle)
        XCTAssertEqual(Swipe.release(offset: 600, velocity: 0, height: height), .closeDown)
        // Let go far away, it leaves even if the finger slowed down or turned at the end.
        XCTAssertEqual(Swipe.release(offset: 300, velocity: -200, height: height), .closeDown)
        XCTAssertEqual(Swipe.release(offset: 0, velocity: 0, height: height), .settle)
        XCTAssertEqual(Swipe.release(offset: 300, velocity: 0, height: 0), .settle, "a gallery with no height closes")
    }

    func testAThrowTheWayOfTheDragCloses() {
        let height: CGFloat = 800
        XCTAssertEqual(Swipe.flickVelocity, 800)
        XCTAssertEqual(Swipe.release(offset: 40, velocity: 800, height: height), .closeDown)
        XCTAssertEqual(Swipe.release(offset: 40, velocity: 799.5, height: height), .settle)
        XCTAssertEqual(Swipe.release(offset: -40, velocity: -800, height: height), .closeUp)
        XCTAssertEqual(Swipe.release(offset: -40, velocity: -799.5, height: height), .settle)
        // A throw against the drag brings the page back.
        XCTAssertEqual(Swipe.release(offset: 40, velocity: -2000, height: height), .settle)
        XCTAssertEqual(Swipe.release(offset: -40, velocity: 2000, height: height), .settle)
        XCTAssertEqual(Swipe.release(offset: 0, velocity: 2000, height: height), .settle)
    }

    func testTheBlackFadesWithTheOffset() {
        let height: CGFloat = 800
        XCTAssertEqual(Swipe.backdropAlpha(offset: 0, height: height), 1)
        XCTAssertEqual(Swipe.backdropAlpha(offset: 200, height: height), 0.575, accuracy: 0.0001)
        XCTAssertEqual(Swipe.backdropAlpha(offset: -200, height: height), 0.575, accuracy: 0.0001)
        XCTAssertEqual(Swipe.backdropAlpha(offset: 144, height: height), 1 - 0.85 * 0.36, accuracy: 0.0001)
        XCTAssertEqual(Swipe.backdropAlpha(offset: 400, height: height), 0.15, accuracy: 0.0001)
        XCTAssertEqual(Swipe.backdropAlpha(offset: -2000, height: height), 0.15, accuracy: 0.0001, "the black fades past its depth")
        XCTAssertEqual(Swipe.backdropAlpha(offset: 300, height: 0), 1)
        XCTAssertGreaterThan(Swipe.backdropAlpha(offset: 100, height: height), Swipe.backdropAlpha(offset: 101, height: height))
    }

    func testOnlyADragMoreUpOrDownThanAcrossBegins() {
        func begins(_ velocity: CGPoint, _ translation: CGPoint = .zero) -> Bool {
            return Swipe.begins(velocity: velocity, translation: translation, zoomScale: 1, minimumZoomScale: 1)
        }
        XCTAssertTrue(begins(CGPoint(x: 0, y: 300)))
        XCTAssertTrue(begins(CGPoint(x: -50, y: -300)))
        XCTAssertTrue(begins(CGPoint(x: 199, y: 200)))
        XCTAssertFalse(begins(CGPoint(x: 300, y: 0)), "a sideways drag closes instead of turning the page")
        XCTAssertFalse(begins(CGPoint(x: 200, y: 200)))
        XCTAssertFalse(begins(CGPoint(x: -400, y: 120)))
        // No speed reported: how it moved decides.
        XCTAssertTrue(begins(.zero, CGPoint(x: 2, y: 12)))
        XCTAssertFalse(begins(.zero, CGPoint(x: 12, y: 2)))
        XCTAssertFalse(begins(.zero, .zero))
    }

    func testADragOnAZoomedInPhotoDoesNotBegin() {
        func begins(zoom: CGFloat, minimum: CGFloat = 1) -> Bool {
            return Swipe.begins(velocity: CGPoint(x: 0, y: 500), translation: .zero, zoomScale: zoom, minimumZoomScale: minimum)
        }
        XCTAssertTrue(begins(zoom: 1))
        XCTAssertTrue(begins(zoom: 1.005), "a photo all but at its smallest keeps the swipe")
        XCTAssertFalse(begins(zoom: 1.02))
        XCTAssertFalse(begins(zoom: 2.5))
        XCTAssertTrue(begins(zoom: 0.5, minimum: 0.5))
        XCTAssertFalse(begins(zoom: 1, minimum: 0.5))
    }

    func testNoSwipeStartsOnTheTimeBarOfAVideo() {
        let player = CGRect(x: 0, y: 100, width: 390, height: 600)
        XCTAssertEqual(Swipe.playerControlsHeight, 96)
        XCTAssertTrue(Swipe.isOnPlayerControls(CGPoint(x: 195, y: 690), playerFrame: player))
        XCTAssertTrue(Swipe.isOnPlayerControls(CGPoint(x: 10, y: 604), playerFrame: player))
        XCTAssertFalse(Swipe.isOnPlayerControls(CGPoint(x: 195, y: 603), playerFrame: player))
        XCTAssertFalse(Swipe.isOnPlayerControls(CGPoint(x: 195, y: 400), playerFrame: player))
        XCTAssertFalse(Swipe.isOnPlayerControls(CGPoint(x: 195, y: 750), playerFrame: player), "below the player")
        XCTAssertFalse(Swipe.isOnPlayerControls(CGPoint(x: 400, y: 690), playerFrame: player), "beside the player")
    }

    func testThePageMovesWithTheMotionTokens() {
        XCTAssertEqual(Swipe.flightDuration(offset: 200, velocity: 100, height: 800), KQMotion.state)
        XCTAssertEqual(Swipe.flightDuration(offset: 200, velocity: 0, height: 800), KQMotion.state)
        XCTAssertEqual(Swipe.flightDuration(offset: 200, velocity: 4000, height: 800), 0.15, accuracy: 0.0001)
        XCTAssertEqual(Swipe.flightDuration(offset: 200, velocity: -20000, height: 800), KQMotion.tap)
        // The spring of the motion brief, at the speed the finger let go.
        XCTAssertEqual(Swipe.springResponse, 0.35)
        XCTAssertEqual(Swipe.springDamping, 0.86)
        XCTAssertEqual(Swipe.relativeVelocity(offset: 100, velocity: -300), 3, accuracy: 0.0001)
        XCTAssertEqual(Swipe.relativeVelocity(offset: -100, velocity: -300), -3, accuracy: 0.0001)
        XCTAssertEqual(Swipe.relativeVelocity(offset: 0.5, velocity: 1000), 0)
        XCTAssertEqual(Swipe.relativeVelocity(offset: 2, velocity: -1000), Swipe.maxRelativeVelocity)
        XCTAssertEqual(Swipe.springTiming(offset: 100, velocity: -300).initialVelocity.dy, 3, accuracy: 0.0001)
    }

    // MARK: - The gallery

    /// KHANDAQ (05.12.2026, iOS batch 8): where the system gives no picture of the screen the gallery opens over (it gave
    /// none once in a while in a full run), the screen's layer is drawn under the black instead: the swipe still fades to
    /// the chat, never to nothing.
    func testTheScreenIsPicturedWhereTheSystemGivesNoSnapshot() throws {
        MediaGalleryViewController.systemSnapshot = { _ in nil }
        let (root, gallery) = try presentGallery([galleryItem(try photoFile())])
        let backdrop = try XCTUnwrap(gallery.view.swipeTestDescendant(withIdentifier: "media.gallery.backdrop"))
        XCTAssertEqual(gallery.view.subviews.index(of: backdrop), 1, "nothing of the chat under the black")
        let picture = try XCTUnwrap(gallery.view.subviews.first as? UIImageView, "the screen is not drawn under the black")
        XCTAssertEqual(picture.image?.size, root.view.bounds.size, "the picture is not of the screen")
        XCTAssertTrue(picture.accessibilityElementsHidden, "VoiceOver reads the picture of the screen")
    }

    func testThePageFollowsTheFingerTheBarsHideAndAShortDragGoesBack() throws {
        let (root, gallery) = try presentGallery([galleryItem(try photoFile()), galleryItem(try photoFile())])
        let page = try XCTUnwrap(currentPage(of: gallery))
        let pager = try XCTUnwrap(self.pager(of: gallery))
        let backdrop = try XCTUnwrap(gallery.view.swipeTestDescendant(withIdentifier: "media.gallery.backdrop"))
        let topBar = try XCTUnwrap(button("media.gallery.close", in: gallery.view)?.superview)
        let thumbs = try XCTUnwrap(gallery.view.subviews.first { $0 is UICollectionView && $0 !== pager })
        XCTAssertEqual(topBar.alpha, 1)
        XCTAssertEqual(thumbs.alpha, 1)
        // The screen the gallery opened over is pictured under the black, which shows it as it fades.
        XCTAssertEqual(gallery.view.subviews.index(of: backdrop), 1, "nothing of the chat under the black")
        XCTAssertLessThan(gallery.view.subviews.index(of: backdrop) ?? .max, gallery.view.subviews.index(of: pager) ?? -1)
        XCTAssertEqual(pager.backgroundColor, .clear, "the pages hide the black behind them")
        let height = gallery.view.bounds.height

        play(gallery, [(.began, 12, 400), (.changed, 200, 400)])
        XCTAssertEqual(page.contentView.transform.ty, 200, "the page does not follow the finger")
        XCTAssertEqual(page.contentView.transform.tx, 0)
        XCTAssertEqual(backdrop.alpha, Swipe.backdropAlpha(offset: 200, height: height), accuracy: 0.0001)
        XCTAssertLessThan(backdrop.alpha, 1)
        XCTAssertEqual(topBar.alpha, 0, "the top bar stays over the moving photo")
        XCTAssertEqual(thumbs.alpha, 0, "the thumbnails stay over the moving photo")
        XCTAssertFalse(pager.isScrollEnabled, "the pages turn under the swipe")
        XCTAssertTrue(page.isFollowingSwipe)
        XCTAssertEqual(page.contentView.backgroundColor, .clear, "the black of the page moves with the photo")

        play(gallery, [(.changed, -60, -300)])
        XCTAssertEqual(page.contentView.transform.ty, -60, "the page does not follow the finger up")

        // Let go short of the edge, slowly: the page goes back.
        let short = height * Swipe.distanceShare - 20
        play(gallery, [(.changed, short, 100), (.ended, short, 100)])
        XCTAssertEqual(page.contentView.transform, .identity, "the page does not go back")
        XCTAssertEqual(backdrop.alpha, 1)
        XCTAssertEqual(topBar.alpha, 1, "the bars do not come back")
        XCTAssertEqual(thumbs.alpha, 1)
        runMainLoop(for: 3) { !page.isFollowingSwipe }
        XCTAssertFalse(page.isFollowingSwipe)
        XCTAssertEqual(page.contentView.backgroundColor, .black)
        XCTAssertTrue(pager.isScrollEnabled, "the pages do not turn after the swipe")
        XCTAssertTrue(root.presentedViewController === gallery, "a short drag closed the gallery")

        // Bars hidden by a tap stay hidden when the page goes back.
        page.onSingleTap?()
        XCTAssertEqual(topBar.alpha, 0)
        play(gallery, [(.began, 12, 400), (.changed, 50, 400), (.ended, 50, 0)])
        runMainLoop(for: 3) { !page.isFollowingSwipe }
        XCTAssertEqual(topBar.alpha, 0, "the swipe brought back the bars a tap hid")
        XCTAssertTrue(root.presentedViewController === gallery)
    }

    func testALongDragClosesTheGalleryTheWayItWent() throws {
        for direction: CGFloat in [1, -1] {
            let (root, gallery) = try presentGallery([galleryItem(try photoFile())])
            let page = try XCTUnwrap(currentPage(of: gallery))
            let backdrop = try XCTUnwrap(gallery.view.swipeTestDescendant(withIdentifier: "media.gallery.backdrop"))
            let height = gallery.view.bounds.height
            let far = direction * height * 0.25

            play(gallery, [(.began, direction * 12, 0), (.changed, far, 0), (.ended, far, 0)])
            XCTAssertEqual(page.contentView.transform.ty, direction * height, "the page does not leave the way it went")
            XCTAssertEqual(page.contentView.alpha, 0, "the page does not fade as it leaves")
            XCTAssertEqual(backdrop.alpha, 0)
            runMainLoop(for: 3) { root.presentedViewController == nil && root.appearances > 1 }
            XCTAssertNil(root.presentedViewController, "the gallery did not close (direction \(direction))")
        }
    }

    /// The animation of the page leaving holds nothing of the gallery once it has closed.
    func testAGalleryClosedBySwipeIsLetGo() throws {
        weak var released: MediaGalleryViewController?
        try autoreleasepool {
            let (root, gallery) = try presentGallery([galleryItem(try photoFile())])
            released = gallery
            let far = gallery.view.bounds.height * 0.3
            play(gallery, [(.began, 12, 0), (.changed, far, 0), (.ended, far, 0)])
            runMainLoop(for: 3) { root.presentedViewController == nil && root.appearances > 1 }
            XCTAssertNil(root.presentedViewController, "the gallery did not close")
        }
        runMainLoop(for: 3) { released == nil }
        XCTAssertNil(released, "the gallery closed by a swipe is kept")
    }

    func testAThrowClosesTheGalleryAndAThrowBackKeepsIt() throws {
        let (root, gallery) = try presentGallery([galleryItem(try photoFile())])
        let page = try XCTUnwrap(currentPage(of: gallery))
        play(gallery, [(.began, 12, 1500), (.changed, 40, 1500), (.ended, 40, -1500)])
        runMainLoop(for: 3) { !page.isFollowingSwipe }
        XCTAssertTrue(root.presentedViewController === gallery, "a throw back closed the gallery")
        XCTAssertEqual(page.contentView.transform, .identity)

        play(gallery, [(.began, -12, -1500), (.changed, -40, -1500), (.ended, -40, -1200)])
        XCTAssertEqual(page.contentView.transform.ty, -gallery.view.bounds.height, "a throw up does not fly up")
        runMainLoop(for: 3) { root.presentedViewController == nil && root.appearances > 1 }
        XCTAssertNil(root.presentedViewController, "a throw did not close the gallery")
    }

    func testWithReduceMotionThePageOnlyFades() throws {
        MediaGalleryViewController.isReduceMotionEnabled = { true }
        let (root, gallery) = try presentGallery([galleryItem(try photoFile())])
        let page = try XCTUnwrap(currentPage(of: gallery))
        let backdrop = try XCTUnwrap(gallery.view.swipeTestDescendant(withIdentifier: "media.gallery.backdrop"))
        let far = gallery.view.bounds.height * 0.3

        play(gallery, [(.began, 12, 0), (.changed, far, 0), (.ended, far, 2000)])
        XCTAssertEqual(page.contentView.transform.ty, far, "the page flies with Reduce Motion")
        XCTAssertEqual(page.contentView.alpha, 0, "the page does not fade")
        XCTAssertEqual(backdrop.alpha, 0)
        runMainLoop(for: 3) { root.presentedViewController == nil && root.appearances > 1 }
        XCTAssertNil(root.presentedViewController, "the gallery did not close with Reduce Motion")
    }

    func testTheSwipeLeavesSidewaysDragsAndAZoomedInPhotoAlone() throws {
        let (_, gallery) = try presentGallery([galleryItem(try photoFile()), galleryItem(try photoFile())])
        let page = try XCTUnwrap(currentPage(of: gallery))
        let pager = try XCTUnwrap(self.pager(of: gallery))
        let swipe = try XCTUnwrap(gallery.view.gestureRecognizers?.compactMap { $0 as? UIPanGestureRecognizer }
            .first { $0.delegate === gallery }, "the gallery has no swipe")
        XCTAssertEqual(swipe.maximumNumberOfTouches, 1, "the swipe takes the fingers of a pinch")

        XCTAssertTrue(gallery.gestureRecognizerShouldBegin(pan(velocity: CGPoint(x: 20, y: 600))))
        XCTAssertTrue(gallery.gestureRecognizerShouldBegin(pan(velocity: CGPoint(x: 0, y: -600))))
        XCTAssertFalse(gallery.gestureRecognizerShouldBegin(pan(velocity: CGPoint(x: 600, y: 100))),
                       "a sideways swipe does not turn the page")
        XCTAssertFalse(gallery.gestureRecognizerShouldBegin(pan(velocity: CGPoint(x: -600, y: -300))))
        // The pages and the photo keep their drags until the swipe starts.
        XCTAssertTrue(gallery.gestureRecognizer(swipe, shouldRecognizeSimultaneouslyWith: pager.panGestureRecognizer))
        let zoom = try XCTUnwrap(page.contentView.subviews.compactMap { $0 as? UIScrollView }.first)
        XCTAssertTrue(gallery.gestureRecognizer(swipe, shouldRecognizeSimultaneouslyWith: zoom.panGestureRecognizer))

        zoom.setZoomScale(2, animated: false)
        XCTAssertEqual(page.zoomScales.current, 2, accuracy: 0.001)
        XCTAssertFalse(gallery.gestureRecognizerShouldBegin(pan(velocity: CGPoint(x: 0, y: 600))),
                       "a drag on a zoomed-in photo closes the gallery")
        zoom.setZoomScale(1, animated: false)
        XCTAssertTrue(gallery.gestureRecognizerShouldBegin(pan(velocity: CGPoint(x: 0, y: 600))))

        // A swipe under way, or a page on its way back, starts no second one.
        play(gallery, [(.began, 12, 400), (.changed, 40, 400)])
        XCTAssertFalse(gallery.gestureRecognizerShouldBegin(pan(velocity: CGPoint(x: 0, y: 600))))
        play(gallery, [(.ended, 40, 0)])
        XCTAssertFalse(gallery.gestureRecognizerShouldBegin(pan(velocity: CGPoint(x: 0, y: 600))))
        runMainLoop(for: 3) { !page.isFollowingSwipe }
        XCTAssertTrue(gallery.gestureRecognizerShouldBegin(pan(velocity: CGPoint(x: 0, y: 600))))

        // The buttons of the gallery keep their touches; the photo does not.
        let close = try XCTUnwrap(button("media.gallery.close", in: gallery.view))
        XCTAssertFalse(gallery.dismissSwipeMayStart(at: close.convert(CGPoint(x: close.bounds.midX, y: close.bounds.midY),
                                                                      to: gallery.view)))
        XCTAssertTrue(gallery.dismissSwipeMayStart(at: CGPoint(x: gallery.view.bounds.midX, y: gallery.view.bounds.midY)))
    }

    func testTheTimeBarAndTheControlsOfAVideoKeepTheirDrags() throws {
        let clip = try video(named: "clip")
        let (_, gallery) = try presentGallery([galleryItem(clip, isVideo: true)])
        let inline = try XCTUnwrap(waitForPlayer(in: gallery), "the video does not play")
        let page = try XCTUnwrap(currentPage(of: gallery))
        // The player is laid out in its page, between the bars.
        runMainLoop(for: 3) {
            gallery.view.layoutIfNeeded()
            return inline.view.bounds.height > gallery.view.bounds.height / 3
        }
        let playerFrame = inline.view.convert(inline.view.bounds, to: gallery.view)
        XCTAssertGreaterThan(playerFrame.height, gallery.view.bounds.height / 3, "the player is not laid out")

        // The video itself, its controls out of sight, starts the swipe.
        inline.showsPlaybackControls = false
        gallery.view.layoutIfNeeded()
        XCTAssertTrue(gallery.dismissSwipeMayStart(at: CGPoint(x: playerFrame.midX, y: playerFrame.minY + playerFrame.height * 0.3)),
                      "no swipe starts on the video")
        // The bottom of the player, where the system has its time bar, does not, whether the bar shows or not.
        XCTAssertFalse(gallery.dismissSwipeMayStart(at: CGPoint(x: playerFrame.midX, y: playerFrame.maxY - 30)),
                       "a swipe starts where the time bar comes up")
        inline.showsPlaybackControls = true
        gallery.view.layoutIfNeeded()
        XCTAssertFalse(gallery.dismissSwipeMayStart(at: CGPoint(x: playerFrame.midX, y: playerFrame.maxY - 30)),
                       "a swipe starts on the time bar")
        XCTAssertFalse(gallery.dismissSwipeMayStart(at: CGPoint(x: playerFrame.minX + 20, y: playerFrame.maxY - 1)))

        // Nor a control of the page, as a time bar of its own would be.
        let slider = UISlider(frame: CGRect(x: 20, y: page.contentView.bounds.midY, width: 200, height: 40))
        page.contentView.addSubview(slider)
        defer {
            slider.removeFromSuperview()
        }
        XCTAssertFalse(gallery.dismissSwipeMayStart(at: slider.convert(CGPoint(x: slider.bounds.midX, y: slider.bounds.midY),
                                                                       to: gallery.view)),
                       "a swipe starts on a slider")
    }

    func testTheSwipeHidesTheControlsOfAVideoAndStopsItAsTheBackButtonDoes() throws {
        let clip = try video(named: "clip")
        let (root, gallery) = try presentGallery([galleryItem(clip, isVideo: true)])
        let inline = try XCTUnwrap(waitForPlayer(in: gallery), "the video does not play")
        let player = try XCTUnwrap(inline.player)
        let page = try XCTUnwrap(currentPage(of: gallery))
        XCTAssertGreaterThan(player.rate, 0)
        XCTAssertTrue(inline.showsPlaybackControls)

        play(gallery, [(.began, 12, 400), (.changed, 80, 400)])
        XCTAssertFalse(inline.showsPlaybackControls, "the controls of the video stay over the moving video")
        XCTAssertTrue(inline.view.isDescendant(of: page.contentView), "the video does not move with its page")
        play(gallery, [(.ended, 80, 0)])
        runMainLoop(for: 3) { !page.isFollowingSwipe }
        XCTAssertTrue(inline.showsPlaybackControls, "the controls of the video did not come back")
        XCTAssertGreaterThan(player.rate, 0, "the video stopped on a swipe that did not close the gallery")
        XCTAssertTrue(root.presentedViewController === gallery)

        let far = gallery.view.bounds.height * 0.3
        play(gallery, [(.began, 12, 400), (.changed, far, 400), (.ended, far, 400)])
        XCTAssertEqual(player.rate, 0, "the video plays on as its page leaves")
        runMainLoop(for: 3) { root.presentedViewController == nil && root.appearances > 1 }
        XCTAssertNil(root.presentedViewController, "the gallery did not close")
        XCTAssertNil(player.currentItem, "the player still holds the video after the gallery closed")
        XCTAssertTrue(gallery.childViewControllers.compactMap { $0 as? AVPlayerViewController }.isEmpty)
    }

    func testVoiceOverEscapeClosesTheGalleryAsTheBackButtonDoes() throws {
        let clip = try video(named: "clip")
        let (root, gallery) = try presentGallery([galleryItem(clip, isVideo: true)])
        let player = try XCTUnwrap(waitForPlayer(in: gallery)?.player, "the video does not play")
        XCTAssertGreaterThan(player.rate, 0)

        XCTAssertTrue(gallery.accessibilityPerformEscape(), "VoiceOver's escape does nothing")
        runMainLoop(for: 3) { root.presentedViewController == nil && root.appearances > 1 }
        XCTAssertNil(root.presentedViewController, "VoiceOver's escape did not close the gallery")
        XCTAssertEqual(player.rate, 0, "the video plays on after the gallery closed")
        XCTAssertNil(player.currentItem)
    }

    /// KHANDAQ (MSG-34, docs/AUTO-DELETE.md 7.6): the message of the item shown reaches its end and goes from this device
    /// (OCTAutoDeleteBook's word of the rows that went): the gallery closes as its back button closes it, the video
    /// stopped. The end of any other message leaves it open.
    func testTheGalleryClosesWhenTheMessageOfItsItemGoesAtItsEnd() throws {
        var item = galleryItem(try video(named: "clip"), isVideo: true)
        item.messageId = "the message shown"
        let (root, gallery) = try presentGallery([item])
        let player = try XCTUnwrap(waitForPlayer(in: gallery)?.player, "the video does not play")

        NotificationCenter.default.post(name: .octAutoDeleteDidRemoveMessages, object: nil,
                                        userInfo: [kOCTAutoDeleteRemovedIdentifiersKey: ["another message"]])
        runMainLoop(for: 1) { root.presentedViewController == nil }
        XCTAssertTrue(root.presentedViewController === gallery, "the end of another message closed the gallery")

        NotificationCenter.default.post(name: .octAutoDeleteDidRemoveMessages, object: nil,
                                        userInfo: [kOCTAutoDeleteRemovedIdentifiersKey: ["another message",
                                                                                         "the message shown"]])
        runMainLoop(for: 3) { root.presentedViewController == nil && root.appearances > 1 }
        XCTAssertNil(root.presentedViewController, "the gallery stays over a message that went at its end")
        XCTAssertEqual(player.rate, 0, "the video of a message that went plays on")
    }

    /// The player started before that went as the pages were laid out on the screen, and a second one came for it.
    func testTheVideoOfAGalleryThatIsNotOnTheScreenYetWaits() throws {
        let clip = try video(named: "clip")
        let root = GalleryTestScreen()
        _ = try hostOnScreen(root)
        waitUntilAppeared(root)
        let gallery = MediaGalleryViewController(items: [galleryItem(clip, isVideo: true)], startIndex: 0)
        gallery.loadViewIfNeeded()
        gallery.view.frame = root.view.bounds
        runMainLoop(for: 0.5) { false }
        XCTAssertNotNil(currentPage(of: gallery), "the first page is not laid out")
        XCTAssertTrue(gallery.childViewControllers.isEmpty, "the video plays before its gallery is on the screen")

        root.present(gallery, animated: false, completion: nil)
        let inline = try XCTUnwrap(waitForPlayer(in: gallery), "the video does not play")
        runMainLoop(for: 0.5) { false }
        XCTAssertEqual(gallery.childViewControllers, [inline], "the video was started anew")
        XCTAssertGreaterThan(try XCTUnwrap(inline.player).rate, 0)
    }

    /// The VoiceOver position of a video (MediaPositionView, #456) lies along the bottom of its player.
    func testTheVoiceOverPositionOfAVideoGoesWithItsPageAndItsEscapeClosesTheGallery() throws {
        let clip = try video(named: "clip")
        let (root, gallery) = try presentGallery([galleryItem(clip, isVideo: true)])
        let inline = try XCTUnwrap(waitForPlayer(in: gallery), "the video does not play")
        let page = try XCTUnwrap(currentPage(of: gallery))
        let position = try XCTUnwrap(positionElement(in: page.contentView), "the video has no VoiceOver position")
        XCTAssertTrue(position.player === inline.player)
        runMainLoop(for: 3) {
            gallery.view.layoutIfNeeded()
            return position.bounds.width > 0
        }
        XCTAssertGreaterThan(position.bounds.width, 0, "the position is not laid out")

        // Its line takes no touch, and no swipe starts on it: it lies on the time bar.
        let line = position.convert(CGPoint(x: position.bounds.midX, y: position.bounds.midY), to: gallery.view)
        XCTAssertFalse(gallery.view.hitTest(line, with: nil) === position)
        XCTAssertFalse(gallery.dismissSwipeMayStart(at: line), "a swipe starts on the position of the video")

        // A step of VoiceOver moves the video, not the page.
        position.accessibilityIncrement()
        XCTAssertFalse(page.isFollowingSwipe)
        XCTAssertEqual(page.contentView.transform, .identity)

        // A swipe that goes back leaves the position with its video.
        play(gallery, [(.began, 12, 400), (.changed, 80, 400), (.ended, 80, 0)])
        runMainLoop(for: 3) { !page.isFollowingSwipe }
        XCTAssertTrue(position.isDescendant(of: page.contentView))
        XCTAssertTrue(position.player === inline.player, "the position lost its video to a swipe that went back")
        XCTAssertNotNil(position.accessibilityValue)

        // VoiceOver's escape on the position goes up to the gallery, which closes as its back button closes it.
        var responder: UIResponder? = position
        while let current = responder, !current.accessibilityPerformEscape() {
            responder = current.next
        }
        XCTAssertTrue(responder === gallery, "VoiceOver's escape on the position of the video does not reach the gallery")
        runMainLoop(for: 3) { root.presentedViewController == nil && root.appearances > 1 }
        XCTAssertNil(root.presentedViewController, "VoiceOver's escape did not close the gallery")
        XCTAssertNil(position.player, "the position still holds the player after the gallery closed")
        XCTAssertNil(position.superview)
    }

    // MARK: - Helpers

    private func pan(velocity: CGPoint) -> PlayedPan {
        let pan = PlayedPan()
        pan.playedVelocity = velocity
        return pan
    }

    /// Plays a vertical drag through the gallery's swipe: each step a state, the offset and the speed.
    private func play(_ gallery: MediaGalleryViewController, _ steps: [(UIGestureRecognizer.State, CGFloat, CGFloat)]) {
        let pan = PlayedPan()
        for (state, offset, speed) in steps {
            pan.playedState = state
            pan.playedTranslation = CGPoint(x: 0, y: offset)
            pan.playedVelocity = CGPoint(x: 0, y: speed)
            gallery.dismissPanned(pan)
        }
    }

    /// The gallery presented over a screen of the app, as a chat presents it, with its first page laid out.
    private func presentGallery(_ items: [GalleryItem]) throws -> (GalleryTestScreen, MediaGalleryViewController) {
        window?.rootViewController?.presentedViewController?.dismiss(animated: false, completion: nil)
        let root = GalleryTestScreen()
        root.view.backgroundColor = .white
        _ = try hostOnScreen(root)
        waitUntilAppeared(root)
        let gallery = MediaGalleryViewController(items: items, startIndex: 0)
        root.present(gallery, animated: false, completion: nil)
        // Until the gallery stands on the screen, presented whole, with its first page: what the tests look at is there.
        runMainLoop(for: 3) {
            self.currentPage(of: gallery) != nil && !gallery.isBeingPresented && gallery.viewIfLoaded?.window != nil
        }
        return (root, gallery)
    }

    private func galleryItem(_ url: URL, isVideo: Bool = false) -> GalleryItem {
        return GalleryItem(url: url, isVideo: isVideo, senderName: "Amina", date: Date(timeIntervalSince1970: 1_790_000_000))
    }

    private func pager(of gallery: MediaGalleryViewController) -> UICollectionView? {
        return gallery.view.subviews.compactMap { $0 as? UICollectionView }.first { $0.isPagingEnabled }
    }

    /// The first page, which every gallery here opens on and stays on.
    private func currentPage(of gallery: MediaGalleryViewController) -> MediaPageCell? {
        return pager(of: gallery)?.cellForItem(at: IndexPath(item: 0, section: 0)) as? MediaPageCell
    }

    private func button(_ identifier: String, in view: UIView) -> UIButton? {
        return view.swipeTestDescendant(withIdentifier: identifier) as? UIButton
    }

    private func positionElement(in view: UIView) -> MediaPositionView? {
        if let position = view as? MediaPositionView {
            return position
        }
        for subview in view.subviews {
            if let position = positionElement(in: subview) {
                return position
            }
        }
        return nil
    }

    private func waitForPlayer(in controller: UIViewController) -> AVPlayerViewController? {
        runMainLoop(for: 5) { !controller.childViewControllers.compactMap { $0 as? AVPlayerViewController }.isEmpty }
        return controller.childViewControllers.compactMap { $0 as? AVPlayerViewController }.first
    }

    /// Lets the main loop run until `done` holds, for `seconds` at most.
    /// Until `screen` stands on the screen, as a chat does before the gallery opens over it.
    private func waitUntilAppeared(_ screen: GalleryTestScreen) {
        runMainLoop(for: 5) { screen.appearances > 0 }
        XCTAssertGreaterThan(screen.appearances, 0, "the screen under the gallery did not appear")
    }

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

    /// A plain picture with a horizon, saved as a file the gallery reads.
    private func photoFile() throws -> URL {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let size = CGSize(width: 300, height: 400)
        let photo = UIGraphicsImageRenderer(size: size, format: format).image { context in
            UIColor(red: 0.20, green: 0.42, blue: 0.55, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
            UIColor(red: 0.93, green: 0.80, blue: 0.55, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 260, width: 300, height: 140))
        }
        let url = directory.appendingPathComponent("photo-\(UUID().uuidString).png")
        try XCTUnwrap(UIImagePNGRepresentation(photo)).write(to: url)
        return url
    }

    /// An H.264 video of ten seconds, ten frames a second, each a shade of its own, with no sound: it plays on through
    /// a test.
    private func video(named name: String) throws -> URL {
        let url = directory.appendingPathComponent("\(name).mp4")
        let width = 128
        let height = 96
        let fps: Int32 = 10
        let seconds = 10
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

/// KHANDAQ (05.12.2026, iOS batches 8 and 10): the screen a test presents the gallery over, which counts its appearances.
/// A gallery presented while its screen still appeared, or closed and looked at before the screen had appeared again, had
/// its own appearance out of step under the load of a full run: no picture under its black, a player not let go. The
/// tests wait for the screen as a chat stands in the app before the gallery opens over it.
final class GalleryTestScreen: UIViewController {
    private(set) var appearances = 0

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        appearances += 1
    }
}

private extension UIView {
    /// The first view under this one, itself included, with the accessibility identifier.
    func swipeTestDescendant(withIdentifier identifier: String) -> UIView? {
        if accessibilityIdentifier == identifier {
            return self
        }
        for subview in subviews {
            if let found = subview.swipeTestDescendant(withIdentifier: identifier) {
                return found
            }
        }
        return nil
    }
}
