// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import UIKit
import XCTest
@testable import Antidote

/// KHANDAQ (task 18, I9; docs/DESIGN-spaces.md 3.3, 5.7): a switch of spaces in one process empties every app-wide
/// singleton that holds something of the profile that was open (SpaceSingletons.reset). Each test puts something of a
/// profile into the singletons of a theme, through their own API, resets and finds it gone. Nothing is written outside
/// the temporary folder (no UserDefaults, no Keychain, no folder of the app), no call starts, and every singleton is
/// left empty.
final class SpaceSingletonsTests: XCTestCase {
    private var folders: [URL] = []

    override func tearDown() {
        SpaceSingletons.reset()
        folders.forEach { try? FileManager.default.removeItem(at: $0) }
        folders = []
        super.tearDown()
    }

    // MARK: - Memos and caches

    func testTheMemosAndCachesOfTheClosedSpaceGo() throws {
        let folder = try makeFolder()

        OwnNameLegacy.closedForSession = true
        AirFilter.current = .favorites
        GlobalSearchScrollTarget.pending = (chatId: "chat-amina", messageId: "message-1")

        let lineId = "space-line-\(UUID().uuidString)"
        let line = AirTransferLines.line(for: lineId)
        line.bytes(share: 0.1, total: 1_000_000)
        line.shown(true)
        XCTAssertTrue(line.ticks, "a file that moves on screen has its clock")

        let thumbnailKey = folder.appendingPathComponent("IMG_1.jpg").path as NSString
        ChatPreviewController.thumbnails.setObject(image(width: 8, height: 8), forKey: thumbnailKey)

        let picture = image(width: 40, height: 40)
        let circlePath = folder.appendingPathComponent("circle_0a1b2c3d.mp4").path
        let rounded = VideoCircleImages.round(picture, side: 20, key: circlePath)
        XCTAssertTrue(VideoCircleImages.round(picture, side: 20, key: circlePath) === rounded, "kept by its file")

        let photo = folder.appendingPathComponent("photo.png")
        try XCTUnwrap(UIImagePNGRepresentation(image(width: 40, height: 30))).write(to: photo)
        let shape = try XCTUnwrap(MediaAlbumShapes.shape(ofFileAt: photo.path, isVideo: false))
        try FileManager.default.removeItem(at: photo)
        XCTAssertEqual(MediaAlbumShapes.shape(ofFileAt: photo.path, isVideo: false), shape, "kept by its file")

        let audio = try silentAudio(seconds: 1, in: folder)
        let duration = VoiceMessageHelper.cachedAudioDuration(at: audio.path)
        XCTAssertGreaterThan(duration, 0)
        try FileManager.default.removeItem(at: audio)
        XCTAssertEqual(VoiceMessageHelper.cachedAudioDuration(at: audio.path), duration, "kept by its file")

        let video = try silentVideo(seconds: 1, in: folder)
        let read = expectation(description: "the preview of the video is read")
        ChatFileMediaLoader.loadPreview(at: video.path) { _ in
            read.fulfill()
        }
        wait(for: [read], timeout: 10)
        XCTAssertNotNil(ChatFileMediaLoader.cachedPreview(for: video.path))

        SpaceSingletons.reset()

        XCTAssertFalse(OwnNameLegacy.closedForSession)
        XCTAssertEqual(AirFilter.current, .all)
        XCTAssertNil(GlobalSearchScrollTarget.pending)
        XCTAssertFalse(line.ticks, "its clock stopped")
        XCTAssertFalse(AirTransferLines.line(for: lineId) === line, "the line went")
        AirTransferLines.stopped(lineId)
        XCTAssertNil(ChatPreviewController.thumbnails.object(forKey: thumbnailKey))
        XCTAssertFalse(VideoCircleImages.round(picture, side: 20, key: circlePath) === rounded, "drawn again")
        XCTAssertNil(MediaAlbumShapes.shape(ofFileAt: photo.path, isVideo: false), "read again from a file that is gone")
        XCTAssertEqual(VoiceMessageHelper.cachedAudioDuration(at: audio.path), 0, "read again from a file that is gone")
        XCTAssertNil(ChatFileMediaLoader.cachedPreview(for: video.path))
    }

    // MARK: - Players

    func testThePlayersStopAndForgetTheClosedSpace() throws {
        let folder = try makeFolder()
        let audio = try silentAudio(seconds: 2, in: folder)
        let voice = ChatVoiceMessagePlayer.shared
        let playing = "space-voice-\(UUID().uuidString)"
        let waiting = "space-voice-\(UUID().uuidString)"
        XCTAssertTrue(voice.togglePlayback(messageId: playing, filePath: audio.path))
        XCTAssertEqual(voice.activeMessageId, playing)
        voice.seek(messageId: waiting, filePath: audio.path, fraction: 0.5)
        XCTAssertNotNil(voice.state(for: waiting), "a note moved to its middle shows its spot")

        let broken = folder.appendingPathComponent("circle_0badf11e.mp4")
        try Data(repeating: 0x5A, count: 4_096).write(to: broken)
        let view = VideoCircleView(frame: CGRect(x: 0, y: 0, width: 200, height: 200))
        let refused = "space-circle-\(UUID().uuidString)"
        VideoCirclePlayer.shared.autoplay(id: refused, path: broken.path, in: view)
        waitFor("the circle that does not play is given up") {
            VideoCirclePlayer.shared.notPlayable.contains(refused)
        }
        let current = "space-circle-\(UUID().uuidString)"
        VideoCirclePlayer.shared.autoplay(id: current, path: broken.path, in: view)
        XCTAssertEqual(VideoCirclePlayer.shared.currentId, current)
        let played = VideoCirclePlayed.shared

        AlertAudioPlayer.shared.isKhandaqCallActive = true
        AppDelegate.location_sharing_contact_pubkey = String(repeating: "A1", count: 32)

        SpaceSingletons.reset()
        // VideoCirclePlayed is read again on the next turn of the main queue, once the store of the space is in force.
        drainMainQueue()

        XCTAssertNil(voice.activeMessageId)
        XCTAssertNil(voice.state(for: playing), "no spot of the note that played is kept")
        XCTAssertNil(voice.state(for: waiting), "no spot of a note moved is kept")
        XCTAssertNil(VideoCirclePlayer.shared.currentId)
        XCTAssertFalse(VideoCirclePlayer.shared.notPlayable.contains(refused))
        XCTAssertFalse(VideoCirclePlayed.shared === played, "read again for the space that opens")
        XCTAssertFalse(AlertAudioPlayer.shared.isKhandaqCallActive)
        XCTAssertEqual(AppDelegate.location_sharing_contact_pubkey, "-1")
    }

    // MARK: - Sending state

    func testWhatWasOnItsWayInTheClosedSpaceGoes() throws {
        let folder = try makeFolder()

        let chatId = "space-chat-\(UUID().uuidString)"
        let copy = folder.appendingPathComponent("shared-\(UUID().uuidString).mp4")
        try Data(repeating: 0, count: 16).write(to: copy)
        SharedMediaHandoff.shared.hand([.image(image(width: 8, height: 8), fileName: "IMG_1.jpg"),
                                        .video(copy, fileName: "trip.mp4")], toChat: chatId)

        let host = UIViewController()
        host.view.frame = CGRect(x: 0, y: 0, width: 320, height: 640)
        VideoSendProgressOverlay.shared.show(on: host, message: "Preparing video", onCancel: {})
        drainMainQueue()
        XCTAssertTrue(VideoSendProgressOverlay.shared.isShown)

        let moved = "space-album-\(UUID().uuidString)"
        MediaAlbumMotion.shared.touch(moved)
        XCTAssertNotNil(MediaAlbumMotion.shared.movedMs(moved))

        // Texts only: a step of a file would copy into the folder of Saved files of the app.
        var wrote = false
        var said = false
        SavedMessagesQueue.shared.run([.text { wrote = true }], done: { _, _ in
            said = true
        })

        weak var heldScreen: SettingsAdvancedController?
        weak var heldDelegate: RestartWatcher?
        try autoreleasepool {
            let screen = SettingsAdvancedController(theme: try theme())
            let delegate = RestartWatcher()
            heldScreen = screen
            heldDelegate = delegate
            ToxOptionsRestartScheduler.requestRestart(from: screen, delegate: delegate)
        }
        XCTAssertTrue(ToxOptionsRestartScheduler.isRestartInProgress)
        XCTAssertNotNil(heldScreen, "the scheduler holds the screen of the restart")

        SpaceSingletons.reset()

        XCTAssertNil(SharedMediaHandoff.shared.take(forChat: chatId))
        XCTAssertFalse(FileManager.default.fileExists(atPath: copy.path), "the copy of a video nobody takes now goes")
        XCTAssertFalse(VideoSendProgressOverlay.shared.isShown)
        XCTAssertNil(MediaAlbumMotion.shared.movedMs(moved))
        XCTAssertFalse(ToxOptionsRestartScheduler.isRestartInProgress)
        XCTAssertNil(heldScreen)
        XCTAssertNil(heldDelegate)
        drainSavedMessages()
        XCTAssertFalse(wrote, "a step of the closed space wrote its message")
        XCTAssertFalse(said, "a send of the closed space said how it went")

        // The queue goes on for the space that opens.
        var wroteAfter = false
        SavedMessagesQueue.shared.run([.text { wroteAfter = true }])
        drainSavedMessages()
        XCTAssertTrue(wroteAfter)

        // A banner still on its way to the main queue when the space closed does not stay.
        VideoSendProgressOverlay.shared.show(on: host, message: "Preparing video")
        SpaceSingletons.reset()
        drainMainQueue()
        XCTAssertFalse(VideoSendProgressOverlay.shared.isShown)
    }

    // MARK: - Network state

    func testTheNodeOfTheClosedSpaceIsForgotten() {
        SelfConnectionTracker.update(isOnline: true)
        XCTAssertTrue(SelfConnectionTracker.isSelfOnline)
        AirSelfNetwork.update(.direct)
        // KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): a return of the closed space being checked.
        ReturnCheck.shared.returned(selfOnline: true, connected: [3], watch: 1)
        XCTAssertTrue(ReturnCheck.shared.friendChecking(3))
        let backoff = ReconnectBackoffCoordinator.shared
        backoff.scheduleReconnect(reason: .manual, urgent: false)
        XCTAssertTrue(backoff.isReconnectPending)

        SpaceSingletons.reset()

        XCTAssertFalse(SelfConnectionTracker.isSelfOnline)
        XCTAssertNil(SelfConnectionTracker.selfOnlineSince)
        XCTAssertEqual(AirSelfNetwork.state, .connecting)
        XCTAssertFalse(ReturnCheck.shared.selfChecking, "the space that opens checks the return of the closed one")
        XCTAssertFalse(ReturnCheck.shared.friendChecking(3))
        XCTAssertFalse(backoff.isReconnectPending)
        XCTAssertEqual(backoff.attempt, 0)
    }

    // MARK: - Push and keys

    func testTheKeysAndMarksOfTheClosedSpaceLeaveMemory() throws {
        LockLevelTwo.hold(Data("secret of the closed space".utf8))
        XCTAssertNotNil(LockLevelTwo.heldPassword)

        let friend = String(repeating: "7F", count: 32)
        let group = String(repeating: "0B", count: 32)
        AirLocalStore.shared.noteInvited(friendKey: friend, groupKey: group)

        let realmManager = try openRealm(in: try makeFolder())
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        let book = ChatBadgeBook.of(objects)
        XCTAssertTrue(ChatBadgeBook.of(objects) === book)

        SpaceSingletons.reset()

        XCTAssertNil(LockLevelTwo.heldPassword)
        XCTAssertNil(AirLocalStore.shared.takeInvitedAt(friendKey: friend, groupKey: group))
        XCTAssertFalse(ChatBadgeBook.of(objects) === book, "the book let go of the closed profile's Realm")
        ChatBadgeBook.forget()
    }

    /// KHANDAQ (18.12.2026): the demo of the UI tests (OCTManagerMock seeds the store of marks) leaves memory with the
    /// closed space too. It once outlived every reset of the process, and with it what the next profile noted.
    func testTheDemoOfTheUITestsLeavesMemoryWithTheClosedSpace() {
        _ = OCTManagerMock()
        XCTAssertNotNil(AirLocalStore.shared.verifiedAt(publicKey: OCTManagerMock.demoAminaKey))
        let friend = String(repeating: "7F", count: 32)
        let group = String(repeating: "0B", count: 32)
        AirLocalStore.shared.noteInvited(friendKey: friend, groupKey: group)

        SpaceSingletons.reset()

        XCTAssertNil(AirLocalStore.shared.verifiedAt(publicKey: OCTManagerMock.demoAminaKey))
        XCTAssertNil(AirLocalStore.shared.takeInvitedAt(friendKey: friend, groupKey: group))
        AirLocalStore.shared.noteInvited(friendKey: friend, groupKey: group)
        SpaceSingletons.reset()
        XCTAssertNil(AirLocalStore.shared.takeInvitedAt(friendKey: friend, groupKey: group), "the demo ended with it")
    }

    // MARK: - objcTox

    func testObjcToxForgetsWhatItHeldOfTheClosedSpace() throws {
        let path = FileManager.default.temporaryDirectory.appendingPathComponent("space-\(UUID().uuidString).jpg").path
        let tail = try XCTUnwrap(OCTBeginTail.write(kind: .photo, width: 4, height: 3, durationMs: 0, poster: nil))
        // Through the app's own copy of objcTox, which the reset empties (SpaceObjcToxHeld).
        SpaceObjcToxHeld.keepTail(tail, path: path)
        XCTAssertEqual(SpaceObjcToxHeld.tail(path: path), tail)

        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        let first = try XCTUnwrap(plan.itemIds.first)
        SpaceObjcToxHeld.setAlbumCaption("Trip", album: plan.shape.album)
        XCTAssertNotNil(SpaceObjcToxHeld.albumWakeCaption(of: first))
        let forwarded = "4B514601" + "0102030405060708" + "0000" + String(repeating: "A1", count: 18)
        SpaceObjcToxHeld.setForwardedName("Amina", file: forwarded)
        XCTAssertEqual(SpaceObjcToxHeld.forwardWakeName(of: forwarded), "Amina")

        SpaceSingletons.reset()

        XCTAssertNil(SpaceObjcToxHeld.tail(path: path))
        XCTAssertNil(SpaceObjcToxHeld.albumWakeCaption(of: first))
        XCTAssertNil(SpaceObjcToxHeld.forwardWakeName(of: forwarded), "the line of a forward of the closed space")
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 33 and 42): the members the closed space hid, by whom objcTox
    /// placed its rows, go with its marks: the app's own copy of objcTox keeps none.
    func testObjcToxForgetsTheMembersTheClosedSpaceHid() throws {
        let places = try GroupTestBed.appClass("OCTForumTopicPlaces", as: OCTForumTopicPlaces.Type.self)
        let before = places.hiddenAuthorKeys
        defer {
            places.hiddenAuthorKeys = before
        }
        places.hiddenAuthorKeys = [String(repeating: "AB", count: 32)]
        XCTAssertFalse(places.hiddenAuthorKeys.isEmpty)

        SpaceSingletons.reset()

        XCTAssertEqual(places.hiddenAuthorKeys, [])
    }

    // MARK: - Helpers

    private func makeFolder() throws -> URL {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("space-singletons-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        folders.append(folder)
        return folder
    }

    private func theme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    private func image(width: CGFloat, height: CGFloat) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format).image { context in
            UIColor.darkGray.setFill()
            context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        }
    }

    /// The caption the wake of an album's item 0 carries (`ac`); nil when none is kept.
    private func openRealm(in folder: URL) throws -> OCTRealmManager {
        let managerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        return try XCTUnwrap(managerClass.init(databaseFileURL: folder.appendingPathComponent("profile.realm"),
                                               encryptionKey: nil))
    }

    private func drainMainQueue() {
        let drained = expectation(description: "the main queue ran what it was handed")
        DispatchQueue.main.async {
            drained.fulfill()
        }
        wait(for: [drained], timeout: 5)
    }

    private func drainSavedMessages() {
        let drained = expectation(description: "Saved Messages ran what it was handed")
        SavedMessagesQueue.shared.afterAll {
            drained.fulfill()
        }
        wait(for: [drained], timeout: 5)
    }

    private func waitFor(_ what: String, timeout: TimeInterval = 10, _ condition: () -> Bool) {
        let until = Date(timeIntervalSinceNow: timeout)
        while !condition() && Date() < until {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertTrue(condition(), what)
    }

    /// A silent PCM sound of `seconds` the players read.
    private func silentAudio(seconds: Int, in folder: URL) throws -> URL {
        let url = folder.appendingPathComponent("note-\(UUID().uuidString).wav")
        let rate = 16_000.0
        let format = try XCTUnwrap(AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: rate, channels: 1,
                                                 interleaved: false))
        let file = try AVAudioFile(forWriting: url, settings: format.settings, commonFormat: .pcmFormatFloat32,
                                   interleaved: false)
        let chunk = AVAudioFrameCount(rate)
        let buffer = try XCTUnwrap(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: chunk))
        buffer.frameLength = chunk
        try XCTUnwrap(buffer.floatChannelData)[0].initialize(repeating: 0, count: Int(chunk))
        for _ in 0..<max(1, seconds) {
            try file.write(from: buffer)
        }
        return url
    }

    /// An H.264 video of `seconds`, ten frames a second, with no sound.
    private func silentVideo(seconds: Int, in folder: URL) throws -> URL {
        let url = folder.appendingPathComponent("clip-\(UUID().uuidString).mp4")
        let width = 128
        let height = 96
        let fps: Int32 = 10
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
                Thread.sleep(forTimeInterval: 0.005)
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
        wait(for: [written], timeout: 30)
        XCTAssertEqual(writer.status, .completed, "\(String(describing: writer.error))")
        return url
    }
}

/// The delegate of a restart of Tox the closed space asked for; never told here.
private final class RestartWatcher: SettingsAdvancedControllerDelegate {
    func settingsAdvancedControllerToxOptionsChanged(_ controller: SettingsAdvancedController) {}
}
