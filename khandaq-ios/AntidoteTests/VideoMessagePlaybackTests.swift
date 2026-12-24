// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md sections 3, 5, 6 and 9): circles in a conversation on iOS. A circle of theirs
/// before it is here shows the length of its tag, its size and its Download; once here, its first picture. At most one
/// circle autoplays, muted and looping, the one nearest the end of the log, and none with reduced motion, in Low Power
/// Mode or while the app is not active. A tap plays one with sound, grown to 280 with its ring; a second tap pauses. The
/// unread dot stays until it is played with sound to its end, through any muted loop. The chat list and a reply name it
/// "Video message"; a reply quotes it round. An .mp4 with an ordinary id, a .mov and one over the cap stay what they are;
/// a circle is a video to a client without circles. A forward sends a new circle. The clips are made by the test.
final class VideoMessagePlaybackTests: XCTestCase {
    private var worlds: [CircleWorld] = []

    override func setUp() {
        super.setUp()
        VideoCirclePlayer.soundVolume = 0
        VideoCircleAutoplay.conditions = {
            VideoCircleAutoplay.Conditions(reduceMotion: false, lowPower: false, active: true,
                                           soundPlays: VideoCirclePlayer.shared.withSound)
        }
    }

    override func tearDown() {
        VideoCirclePlayer.shared.stopAll()
        TestCircleFrames.restore()
        VideoCircleAutoplay.conditions = { VideoCircleAutoplay.Conditions.now }
        worlds.forEach { $0.close() }
        worlds.removeAll()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        super.tearDown()
    }

    // MARK: - The rules of autoplay

    func testAtMostOneAutoplaysTheOneNearestTheEndAtLeastHalfOnScreenAndHere() {
        let normal = VideoCircleAutoplay.Conditions(reduceMotion: false, lowPower: false, active: true, soundPlays: false)
        let candidates = [
            VideoCircleAutoplay.Candidate(id: "older", shown: 1, nearEnd: 100, here: true),
            VideoCircleAutoplay.Candidate(id: "newer", shown: 0.6, nearEnd: 500, here: true),
            VideoCircleAutoplay.Candidate(id: "not here", shown: 1, nearEnd: 700, here: false),
            VideoCircleAutoplay.Candidate(id: "under half", shown: 0.49, nearEnd: 800, here: true),
        ]
        XCTAssertEqual(VideoCircleAutoplay.choose(candidates, normal), "newer")
        XCTAssertEqual(VideoCircleAutoplay.choose([candidates[0]], normal), "older")
        XCTAssertNil(VideoCircleAutoplay.choose(Array(candidates[2...]), normal))
        XCTAssertNil(VideoCircleAutoplay.choose([], normal))
    }

    func testNoneAutoplaysWithReducedMotionInLowPowerModeWhileNotActiveOrWhileOnePlaysWithSound() {
        let one = [VideoCircleAutoplay.Candidate(id: "a", shown: 1, nearEnd: 1, here: true)]
        let off: [(String, VideoCircleAutoplay.Conditions)] = [
            ("reduced motion", .init(reduceMotion: true, lowPower: false, active: true, soundPlays: false)),
            ("Low Power Mode", .init(reduceMotion: false, lowPower: true, active: true, soundPlays: false)),
            ("not active", .init(reduceMotion: false, lowPower: false, active: false, soundPlays: false)),
            ("one plays with sound", .init(reduceMotion: false, lowPower: false, active: true, soundPlays: true)),
        ]
        for (name, conditions) in off {
            XCTAssertNil(VideoCircleAutoplay.choose(one, conditions), name)
        }
    }

    // MARK: - In a conversation

    func testACircleOfTheirsBeforeItIsHereShowsItsLengthItsSizeAndItsDownload() throws {
        let world = try open()
        let cell = try world.cell(of: world.notHere)
        XCTAssertTrue(cell.bubbleView.standsBare, "no bubble around a circle")
        XCTAssertEqual(cell.picture?.size, CGSize(width: 200, height: 200))
        let view = cell.circleView
        XCTAssertFalse(view.lengthLabel.isHidden)
        XCTAssertEqual(view.lengthLabel.text, AppDigits.local("0:12"), "the length from its tag")
        XCTAssertEqual(view.sizeLabel.text, AirByteSize.text(1_600_000))
        XCTAssertFalse(view.actionButton.isHidden)
        XCTAssertEqual(view.actionButton.accessibilityLabel, String(localized: "air_file_accept"))
        XCTAssertNil(view.poster.image)
        XCTAssertNil(view.playerLayer)
        XCTAssertTrue(view.timePlate.isHidden, "the length stands in the middle")
    }

    func testOnceHereItShowsItsFirstPictureAndAPlayMarkWhenNothingAutoplays() throws {
        VideoCircleAutoplay.conditions = {
            VideoCircleAutoplay.Conditions(reduceMotion: true, lowPower: false, active: true, soundPlays: false)
        }
        let world = try open()
        let cell = try world.cell(of: world.theirs)
        try waitFor("its first picture") { cell.circleView.poster.image != nil }
        XCTAssertTrue(cell.circleView.lengthLabel.isHidden)
        XCTAssertFalse(cell.circleView.playMark.isHidden, "nothing autoplays: its first picture with a play mark")
        XCTAssertFalse(cell.circleView.timePlate.isHidden)
        XCTAssertNil(VideoCirclePlayer.shared.currentId)
    }

    /// KHANDAQ (AirBubbleTests.testNothingOfABubbleIsDrawnOffScreen): nothing of a circle's row is clipped to a round
    /// shape, masked or shadowed at rest or while it plays on the flat ground of a log: its pictures are drawn round once
    /// and the corners of a player's square frames are painted in the ground.
    func testNothingOfACircleIsDrawnOffScreenOnAFlatGround() throws {
        let world = try open()
        world.updateAutoplay()
        for message in [world.notHere, world.theirs, world.ours] {
            let cell = try world.cell(of: message)
            var layers = [cell.contentView.layer]
            while let layer = layers.popLast() {
                XCTAssertNil(layer.mask, "\(layer)")
                XCTAssertEqual(layer.shadowOpacity, 0, "\(layer)")
                XCTAssertFalse(layer.masksToBounds && layer.cornerRadius > 0, "\(layer)")
                XCTAssertFalse(layer.shouldRasterize, "\(layer)")
                layers.append(contentsOf: layer.sublayers ?? [])
            }
        }
        let ours = try world.cell(of: world.ours)
        XCTAssertNotNil(ours.circleView.playerLayer, "ours autoplays")
        XCTAssertFalse(ours.circleView.corners.isHidden, "the corners of its frames painted in the ground")
        let theirs = try world.cell(of: world.theirs)
        try waitFor("its first picture") { theirs.circleView.poster.image != nil }
        let poster = try XCTUnwrap(theirs.circleView.poster.image?.cgImage.flatMap(CirclePixels.init))
        XCTAssertLessThan(poster.alpha(1, 1), 10, "the first picture is round: its corner is clear")
        XCTAssertGreaterThan(poster.alpha(poster.width / 2, poster.height / 2), 245)
    }

    func testOneCircleAutoplaysMutedTheOneNearestTheEnd() throws {
        let world = try open()
        world.updateAutoplay()
        let ours = try world.cell(of: world.ours)
        let theirs = try world.cell(of: world.theirs)
        let player = VideoCirclePlayer.shared
        XCTAssertEqual(player.currentId, world.ours.uniqueIdentifier, "ours is the newest")
        XCTAssertFalse(player.withSound)
        XCTAssertEqual(player.player?.isMuted, true, "muted")
        XCTAssertNotNil(ours.circleView.playerLayer?.player)
        XCTAssertNil(theirs.circleView.playerLayer, "one at a time")
        XCTAssertTrue(ours.circleView.playMark.isHidden)
        XCTAssertFalse(theirs.circleView.playMark.isHidden)
        XCTAssertEqual(ours.picture?.size.width, 200, "muted, it keeps its size")
    }

    func testNoCircleAutoplaysWithReducedMotionInLowPowerModeOrWhileNotActive() throws {
        let world = try open()
        for (name, conditions) in [
            ("reduced motion", VideoCircleAutoplay.Conditions(reduceMotion: true, lowPower: false, active: true, soundPlays: false)),
            ("Low Power Mode", .init(reduceMotion: false, lowPower: true, active: true, soundPlays: false)),
            ("not active", .init(reduceMotion: false, lowPower: false, active: false, soundPlays: false)),
        ] {
            VideoCircleAutoplay.conditions = {
                VideoCircleAutoplay.Conditions(reduceMotion: false, lowPower: false, active: true, soundPlays: false)
            }
            world.updateAutoplay()
            XCTAssertNotNil(VideoCirclePlayer.shared.currentId, name)
            VideoCircleAutoplay.conditions = { conditions }
            world.updateAutoplay()
            XCTAssertNil(VideoCirclePlayer.shared.currentId, name)
            for message in [world.theirs, world.ours] {
                let cell = try world.cell(of: message)
                XCTAssertNil(cell.circleView.playerLayer, name)
                XCTAssertFalse(cell.circleView.playMark.isHidden, "\(name): its first picture with a play mark")
            }
        }
    }

    func testTheOnePlayerTakesItsPictureFromTheCircleThatPlayedBefore() throws {
        let world = try open()
        let ours = try world.cell(of: world.ours), theirs = try world.cell(of: world.theirs)
        let player = VideoCirclePlayer.shared
        player.autoplay(id: world.theirs.uniqueIdentifier, path: try XCTUnwrap(theirs.playablePath), in: theirs.circleView)
        player.autoplay(id: world.ours.uniqueIdentifier, path: try XCTUnwrap(ours.playablePath), in: ours.circleView)
        XCTAssertNil(theirs.circleView.playerLayer, "the first stopped")
        XCTAssertNotNil(ours.circleView.playerLayer?.player)
        let playing = [ours, theirs].filter { ($0.circleView.playerLayer?.player?.rate ?? 0) > 0 }
        XCTAssertLessThanOrEqual(playing.count, 1)
    }

    /// KHANDAQ (APP-10, 16.12.2026): CircleFrames steps once a frame from the frame after its start until its stop: one
    /// source however often it starts, nothing before a frame, none after a stop, also a stop from a step.
    func testCircleFramesStepOnceAFrameUntilTheyStop() throws {
        TestCircleFrames.use()
        var steps = 0
        let frames = CircleFrames {
            steps += 1
        }
        frames.start()
        frames.start()
        XCTAssertEqual(TestCircleFrames.made.count, 1, "one source however often it starts")
        let source = try XCTUnwrap(TestCircleFrames.made.first)
        XCTAssertEqual(steps, 0, "nothing before a frame")
        source.tick()
        source.tick()
        XCTAssertEqual(steps, 2, "a step a frame")
        frames.stop()
        source.tick()
        XCTAssertEqual(steps, 2, "none after a stop")
        XCTAssertFalse(source.running)
        XCTAssertFalse(frames.isRunning)

        var stopping: CircleFrames?
        stopping = CircleFrames {
            steps += 1
            stopping?.stop()
        }
        stopping?.start()
        let last = try XCTUnwrap(TestCircleFrames.made.last)
        last.tick()
        last.tick()
        XCTAssertEqual(steps, 3, "a step that stops them is the last")
        stopping = nil
    }

    /// KHANDAQ (APP-10, 16.12.2026): the ring and the time of a circle that plays with sound step once a frame of the
    /// screen, reading the player's time, where a time observer stepped them every 50 ms; paused, its frames stop, on
    /// again they go on, and stopped, none.
    func testTheRingOfACirclePlayedWithSoundStepsOnceAFrame() throws {
        TestCircleFrames.use()
        let world = try open()
        world.updateAutoplay()
        let cell = try world.cell(of: world.theirs)
        try waitFor("here") { cell.playablePath != nil }
        cell.circleView.onTap?()
        let player = VideoCirclePlayer.shared
        XCTAssertTrue(player.playsWithSound(id: world.theirs.uniqueIdentifier))
        XCTAssertTrue(player.stepsOnceAFrame)
        let frames = try XCTUnwrap(TestCircleFrames.made.last)
        XCTAssertTrue(frames.running)
        try waitFor("played a while", timeout: 10) {
            CMTimeGetSeconds(player.player?.currentTime() ?? kCMTimeZero) > 0.3
        }
        cell.circleView.ring.strokeEnd = 0
        frames.tick()
        XCTAssertGreaterThan(cell.circleView.ring.strokeEnd, 0, "a frame puts the ring where it plays")
        cell.circleView.onTap?()
        XCTAssertTrue(player.isPaused)
        XCTAssertFalse(player.stepsOnceAFrame, "paused, no frames")
        XCTAssertFalse(frames.running)
        cell.circleView.onTap?()
        XCTAssertTrue(player.stepsOnceAFrame, "on again")
        XCTAssertTrue(try XCTUnwrap(TestCircleFrames.made.last).running)
        player.stopAll()
        XCTAssertFalse(player.stepsOnceAFrame, "stopped, none")
        XCTAssertFalse(try XCTUnwrap(TestCircleFrames.made.last).running)
    }

    func testATapPlaysItWithSoundGrownWithItsRingAndASecondTapPauses() throws {
        let world = try open()
        world.updateAutoplay()
        let cell = try world.cell(of: world.theirs)
        try waitFor("here") { cell.playablePath != nil }
        cell.circleView.onTap?()
        let player = VideoCirclePlayer.shared
        XCTAssertTrue(player.playsWithSound(id: world.theirs.uniqueIdentifier))
        XCTAssertEqual(player.player?.isMuted, false, "with sound")
        XCTAssertEqual(player.player?.volume, 0, "nothing sounds on the machine that runs the tests")
        XCTAssertEqual(cell.picture?.size, CGSize(width: 280, height: 280), "grown to 280")
        XCTAssertFalse(cell.circleView.ring.isHidden, "the ring runs")
        XCTAssertEqual(cell.circleView.ring.strokeColor, KQColor.accent.cgColor)
        XCTAssertEqual(cell.circleView.ring.lineWidth, 3)
        XCTAssertFalse(cell.circleView.timePlate.isHidden, "the time left on its plate")
        XCTAssertNil(try world.cell(of: world.ours).circleView.playerLayer, "the muted one stopped")
        cell.circleView.onTap?()
        XCTAssertTrue(player.isPaused, "a second tap pauses")
        XCTAssertEqual(player.player?.rate, 0)
        cell.circleView.onTap?()
        XCTAssertFalse(player.isPaused)
        // Playing another one stops it, and it shrinks back.
        let ours = try world.cell(of: world.ours)
        ours.circleView.onTap?()
        XCTAssertTrue(player.playsWithSound(id: world.ours.uniqueIdentifier))
        XCTAssertEqual(cell.picture?.size.width, 200)
        XCTAssertNil(cell.circleView.playerLayer)
    }

    func testTheUnreadDotStaysThroughMutedLoopsAndGoesWhenPlayedWithSoundToTheEnd() throws {
        let world = try open()
        let theirs = try world.cell(of: world.theirs)
        let ours = try world.cell(of: world.ours)
        XCTAssertTrue(theirs.circleView.unread)
        XCTAssertFalse(theirs.circleView.unreadDot.isHidden)
        XCTAssertFalse(ours.circleView.unread, "ours has no dot")
        XCTAssertTrue(ours.circleView.unreadDot.isHidden)
        let spoken = try XCTUnwrap(theirs.ownAttachmentSpokenText)
        XCTAssertTrue(spoken.contains(String(localized: "video_message_not_played")), spoken)

        // Muted, looping past its end: the dot stays.
        let player = VideoCirclePlayer.shared
        player.autoplay(id: world.theirs.uniqueIdentifier, path: try XCTUnwrap(theirs.playablePath), in: theirs.circleView)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: Double(world.clipSeconds) + 0.8))
        XCTAssertTrue(theirs.circleView.unread, "a muted loop is not played")
        XCTAssertFalse(VideoCirclePlayed.shared.isPlayed(world.theirs.uniqueIdentifier))

        // With sound to its end: the dot goes, on this device.
        theirs.circleView.onTap?()
        try waitFor("played to its end", timeout: Double(world.clipSeconds) + 4) { !theirs.circleView.unread }
        XCTAssertTrue(theirs.circleView.unreadDot.isHidden)
        XCTAssertTrue(VideoCirclePlayed.shared.isPlayed(world.theirs.uniqueIdentifier))
        // KHANDAQ (task 29, docs/PLAY-NEXT.md): ours, the next circle below, starts by itself; this one stopped.
        XCTAssertFalse(player.playsWithSound(id: world.theirs.uniqueIdentifier), "it stopped")
        XCTAssertEqual(theirs.picture?.size.width, 200, "and shrank back")
    }

    func testAVoiceNoteThatStartsStopsACircleThatPlaysWithSound() throws {
        let world = try open()
        let cell = try world.cell(of: world.theirs)
        cell.circleView.onTap?()
        XCTAssertTrue(VideoCirclePlayer.shared.withSound)
        let state = ChatVoiceMessagePlayerState(messageId: "voice", isPlaying: true, progress: 0, currentTime: 0, duration: 3)
        NotificationCenter.default.post(name: .chatVoiceMessagePlayerStateDidChange, object: nil, userInfo: ["state": state])
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
        XCTAssertFalse(VideoCirclePlayer.shared.withSound, "a voice note stops it")
        XCTAssertEqual(cell.picture?.size.width, 200)
    }

    func testAFileThatDoesNotPlayIsNotAskedForAgain() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("circles-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        defer {
            try? FileManager.default.removeItem(at: folder)
        }
        let broken = folder.appendingPathComponent("circle_0badf11e.mp4")
        try Data(repeating: 0x5A, count: 4_096).write(to: broken)
        let view = VideoCircleView(frame: CGRect(x: 0, y: 0, width: 200, height: 200))
        let id = "broken-\(UUID().uuidString)"
        VideoCirclePlayer.shared.autoplay(id: id, path: broken.path, in: view)
        try waitFor("given up", timeout: 10) { VideoCirclePlayer.shared.notPlayable.contains(id) }
        XCTAssertNil(VideoCirclePlayer.shared.currentId, "it stopped")
        XCTAssertNil(view.playerLayer)
    }

    func testScrollingItAwayOrLeavingTheConversationStopsItAndALoadOfTheRowsDoesNot() throws {
        let world = try open()
        let table = try XCTUnwrap(world.table)
        var cell = try world.cell(of: world.theirs)
        cell.circleView.onTap?()
        XCTAssertTrue(VideoCirclePlayer.shared.withSound)

        // The rows loaded again (a message came, a reaction): it plays on in the cell drawn for it.
        table.reloadData()
        table.layoutIfNeeded()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
        VideoCircleAutoplay.of(table).update()
        XCTAssertTrue(VideoCirclePlayer.shared.playsWithSound(id: world.theirs.uniqueIdentifier), "a load of the rows")
        cell = try world.cell(of: world.theirs)
        XCTAssertNotNil(cell.circleView.playerLayer?.player, "its picture in the cell drawn for it")
        XCTAssertEqual(cell.picture?.size.width, 280)

        // Scrolled away: it stops.
        table.setContentOffset(CGPoint(x: 0, y: table.contentSize.height + 2_000), animated: false)
        table.layoutIfNeeded()
        VideoCircleAutoplay.of(table).update()
        XCTAssertFalse(VideoCirclePlayer.shared.withSound, "scrolled away")

        // Left: it stops.
        cell = try world.cell(of: world.theirs)
        cell.circleView.onTap?()
        XCTAssertTrue(VideoCirclePlayer.shared.withSound)
        world.window.rootViewController = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
        XCTAssertFalse(VideoCirclePlayer.shared.withSound, "left")
    }

    func testAScreenReaderHearsOneElementWithItsLengthAuthorAndPlay() throws {
        // KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 2.6): the double-tap reaction as a new profile has it, a thumbs
        // up, not what the simulator keeps; its action stands first on the element, before Play and before Pause.
        let keptReaction = SpaceDefaults.object(forKey: QuickReactionRules.key)
        SpaceDefaults.removeObject(forKey: QuickReactionRules.key)
        defer {
            SpaceDefaults.set(keptReaction, forKey: QuickReactionRules.key)
        }
        let react = String(localized: "quick_reaction_react_with", QuickReactionRules.thumbsUp)
        let world = try open()
        let theirs = try world.cell(of: world.theirs)
        let length = AppDigits.local(VideoMessage.lengthText(durationMs: world.clipSeconds * 1_000 + 300))
        let spoken = try XCTUnwrap(theirs.ownAttachmentSpokenText)
        XCTAssertTrue(spoken.hasPrefix(String(localized: "video_message_spoken_from_format", length, NameDisplay.isolate("Amina"))), spoken)
        let ours = try XCTUnwrap(try world.cell(of: world.ours).ownAttachmentSpokenText)
        XCTAssertEqual(ours, String(localized: "video_message_list_format", length))
        let element = try XCTUnwrap(theirs.accessibilityElements?.first as? UIAccessibilityElement)
        XCTAssertEqual(element.accessibilityCustomActions?.map { $0.name }, [react, String(localized: "air_media_play_video")])
        XCTAssertTrue(theirs.accessibilityActivate())
        XCTAssertTrue(VideoCirclePlayer.shared.playsWithSound(id: world.theirs.uniqueIdentifier))
        let pause = try XCTUnwrap(theirs.accessibilityElements?.first as? UIAccessibilityElement)
        XCTAssertEqual(pause.accessibilityCustomActions?.map { $0.name }, [react, String(localized: "air_voice_pause")])
    }

    func testTheirsStandsAtTheStartSideAndOursAtTheEndInBothDirections() throws {
        for language in ["en", "ar"] {
            let world = try open(language: language)
            let theirs = try world.cell(of: world.theirs), ours = try world.cell(of: world.ours)
            let theirsFrame = theirs.bubbleView.convert(theirs.bubbleView.bounds, to: world.window)
            let oursFrame = ours.bubbleView.convert(ours.bubbleView.bounds, to: world.window)
            if language == "ar" {
                XCTAssertGreaterThan(theirsFrame.midX, world.window.bounds.midX, "theirs at the right in Arabic")
                XCTAssertLessThan(oursFrame.midX, world.window.bounds.midX)
            }
            else {
                XCTAssertLessThan(theirsFrame.midX, world.window.bounds.midX)
                XCTAssertGreaterThan(oursFrame.midX, world.window.bounds.midX)
            }
            world.close()
        }
    }

    func testNothingActsOnceTheConversationsManagersWent() throws {
        let world = try open()
        let cell = try world.cell(of: world.notHere)
        world.letTheFilesManagerGo()
        // The middle of a circle not here takes the file: with the managers gone it does nothing, and nothing traps.
        cell.circleView.actionButton.sendActions(for: .touchUpInside)
        cell.circleView.onTap?()
        XCTAssertNotNil(world.screen, "the screen outlived its managers, as after a logout")
    }

    // MARK: - Elsewhere (section 5)

    func testTheChatListSaysVideoMessageWithItsLength() throws {
        let world = try open()
        world.realm.beginWriteTransaction()
        world.chat.lastMessage = world.ours
        try world.realm.commitWriteTransaction()
        let length = AppDigits.local(VideoMessage.lengthText(durationMs: world.clipSeconds * 1_000 + 300))
        XCTAssertEqual(ChatListContent.preview(in: world.chat, friend: nil).text, String(localized: "video_message_list_format", length))
        XCTAssertEqual(VideoMessageWords.line(lengthMs: 12_300), String(localized: "video_message_list_format", AppDigits.local("0:12")))
    }

    func testInAGroupACircleIsReadFromTheGroupFilesId() throws {
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "circle_1a2b3c4d.mp4"
        file.fileSize = 900_000
        file.groupMsgIdHashHex = ShotCircleClip.tagHex(durationMs: 7_300)
        message.messageFile = file
        XCTAssertEqual(VideoMessage.circleMs(of: message, isGroup: true), 7_300)
        XCTAssertNil(VideoMessage.circleMs(of: message, isGroup: false), "a person's file id is another")
        XCTAssertEqual(VideoMessage.circleMs(of: message), 7_300)
        XCTAssertEqual(MessageReplyHelper.previewText(for: message), String(localized: "video_message_label"))
    }

    func testAReplyQuotesACircleAsVideoMessageAndShowsItRound() throws {
        let world = try open()
        XCTAssertEqual(MessageReplyHelper.previewText(for: world.theirs), String(localized: "video_message_label"))
        let reply = try XCTUnwrap(try world.anyCell(of: world.reply) as? ChatMovableDateCell)
        let quote = try XCTUnwrap(reply.bubble?.replyQuoteView)
        XCTAssertFalse(quote.isHidden)
        XCTAssertFalse(quote.circleThumb.isHidden, "the quoted circle shows round")
        XCTAssertEqual(quote.circleThumb.frame.size, CGSize(width: ChatReplyQuoteView.circleThumbSide, height: ChatReplyQuoteView.circleThumbSide))
        // A layer of the plate, drawn round once: no view among its words (the reply glyph before the name aside),
        // nothing masked.
        XCTAssertTrue(quote.subviews.allSatisfy { $0 is UILabel || $0 is UIImageView })
        XCTAssertFalse(quote.circleThumb.masksToBounds)
        XCTAssertNil(quote.circleThumb.mask)
        try waitFor("its first picture in the quote") { quote.circleThumb.contents != nil }
        let contents = try XCTUnwrap(quote.circleThumb.contents)
        let thumb = try XCTUnwrap(CirclePixels(contents as! CGImage))
        XCTAssertLessThan(thumb.alpha(1, 1), 10, "its corner is clear: the picture is round")
        XCTAssertGreaterThan(thumb.alpha(thumb.width / 2, thumb.height / 2), 245)
        // A quote that says other words shows no circle.
        var meta = MessageReplyHelper.ReplyMeta()
        meta.previewText = "Wa alaykum as-salam"
        meta.sortTimestampMs = Int64(world.theirs.dateInterval * 1000)
        XCTAssertNil(VideoMessageQuote.circlePath(for: meta, in: world.messages))
        meta.previewText = String(localized: "video_message_label")
        XCTAssertNotNil(VideoMessageQuote.circlePath(for: meta, in: world.messages))
    }

    func testAnMP4WithAnOrdinaryIdAMovAndOneOverTheCapStayWhatTheyAre() throws {
        let world = try open(extras: true)
        for message in world.notCircles {
            XCTAssertNil(VideoMessage.circleMs(of: message, isGroup: false), message.messageFile?.fileName ?? "")
            let cell = try world.anyCell(of: message)
            XCTAssertFalse(cell is ChatCircleCell, "\(message.messageFile?.fileName ?? ""): what it was before circles")
        }
    }

    func testACircleIsAVideoToAClientWithoutCircles() {
        // What a client without circles reads of one: its name, an .mp4, which every client and the push previews take
        // for a video (docs/PUSH_PREVIEWS.md).
        let name = VideoMessage.newFileName()
        XCTAssertEqual(PushPreview.Kind(rawValue: OCTPushPreview.kind(forFileName: name)), .video)
        XCTAssertTrue(ChatFileMediaLoader.isVideoFile(uti: nil, fileName: name))
        XCTAssertEqual(VideoMessage.kindOfName(name), .video)
        XCTAssertEqual(ChatListContent.fileLine(fileName: name, outgoing: false), String(localized: "media_label_video"))
    }

    func testAForwardSendsANewCircleOfTheSameLengthAndSide() throws {
        let world = try open()
        let manager = OCTManagerMock()
        let files = KeptFilesMock()
        manager.files = files
        let target = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        XCTAssertTrue(MessageForwarder.forward(world.ours, to: target, manager: manager))
        let sent = try XCTUnwrap(files.sentFileIds.first)
        let original = try XCTUnwrap(VideoMessage.readTag(hex: world.ours.messageFile?.fileIdHex))
        XCTAssertEqual(VideoMessage.readTag(hex: sent.fileIdHex), original, "the same length and side")
        XCTAssertNotEqual(sent.fileIdHex?.uppercased(), world.ours.messageFile?.fileIdHex?.uppercased(), "a new tag")
        XCTAssertNotNil((sent.file as NSString).lastPathComponent.range(of: "^circle_[0-9a-f]{8}\\.mp4$", options: .regularExpression))
        // Into a group: the same, as the group file's id.
        let groups = OCTSubmanagerGroupsMock()
        manager.groups = groups
        let group = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        group.isGroup = true
        XCTAssertTrue(MessageForwarder.forward(world.ours, to: group, manager: manager))
        XCTAssertEqual(VideoMessage.readTag(hex: try XCTUnwrap(groups.sentFileMsgIds.first ?? nil)), original)
    }

    // MARK: - Helpers

    private func open(language: String = "en", extras: Bool = false) throws -> CircleWorld {
        let world = try CircleWorld(language: language, extras: extras)
        worlds.append(world)
        return world
    }

    private func waitFor(_ what: String, timeout: TimeInterval = 5, _ condition: () -> Bool) throws {
        let until = Date(timeIntervalSinceNow: timeout)
        while !condition() && Date() < until {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertTrue(condition(), what)
    }
}

/// A conversation with Amina in a profile of the test's own, opened in a window of a phone: a text, a circle of hers that
/// is not here, one that is here and not played, one of ours, our reply to hers, and with `extras` an .mp4 with an
/// ordinary id, a .mov and an .mp4 over the cap, each with a circle's id but the first.
final class CircleWorld {
    let clipSeconds = 2
    let realm: RLMRealm
    let chat: OCTChat
    let window: UIWindow
    private(set) weak var screen: ChatPrivateController?
    let notHere: OCTMessageAbstract
    let theirs: OCTMessageAbstract
    let ours: OCTMessageAbstract
    let reply: OCTMessageAbstract
    var notCircles: [OCTMessageAbstract] = []
    private var held: [AnyObject] = []
    private var files: OCTSubmanagerFilesMock?
    private let directory: URL
    private let languageBefore: Any?

    /// The chat's messages as the conversation reads them, the newest first.
    var messages: Results<OCTMessageAbstract> {
        return objects.messages(predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
    }

    private let objects: OCTSubmanagerObjectsMock

    init(language: String, extras: Bool, dark: Bool = false) throws {
        languageBefore = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
        UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
        TestViewDirection.views = language == "ar" ? .forceRightToLeft : .forceLeftToRight

        directory = FileManager.default.temporaryDirectory.appendingPathComponent("circles-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        let theirClip = directory.appendingPathComponent("circle_5a0c3e11.mp4")
        let ourClip = directory.appendingPathComponent("circle_77aa01b2.mp4")
        try ShotCircleClip.write(to: theirClip, hue: 0.52, seconds: 2)
        try ShotCircleClip.write(to: ourClip, hue: 0.08, seconds: 2)

        let managerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(managerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                           encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "2B6B", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        self.chat = chat
        let realm: RLMRealm = realmManager.realm
        self.realm = realm
        let start: TimeInterval = 1_800_000_000
        let clipSeconds = 2

        func message(_ index: Int, ours: Bool) throws -> OCTMessageAbstract {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.senderUniqueIdentifier = ours ? nil : friend.uniqueIdentifier
            message.dateInterval = start + 60 * TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            return message
        }
        func text(_ index: Int, _ words: String, ours: Bool) throws -> OCTMessageAbstract {
            let row = try message(index, ours: ours)
            let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            messageText.text = words
            messageText.isDelivered = ours
            row.messageText = messageText
            return row
        }
        func file(_ index: Int, ours: Bool, name: String, here: URL?, id: String?, size: Int64) throws -> OCTMessageAbstract {
            let row = try message(index, ours: ours)
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = name
            file.fileSize = size
            file.fileType = here == nil ? .waitingConfirmation : .ready
            file.fileIdHex = id
            file.isDelivered = ours
            if let here = here {
                file.internalSetFilePath(here.path)
            }
            row.messageFile = file
            return row
        }
        let size = { (url: URL) -> Int64 in Int64(ShotCircleClip.size(of: url)) }
        let ms = clipSeconds * 1_000 + 300

        realm.beginWriteTransaction()
        let first = try text(0, "As-salamu alaykum! A quick hello from the market", ours: false)
        notHere = try file(1, ours: false, name: "circle_1a2b3c4d.mp4", here: nil, id: ShotCircleClip.tagHex(durationMs: 12_300),
                           size: 1_600_000)
        theirs = try file(2, ours: false, name: theirClip.lastPathComponent, here: theirClip, id: ShotCircleClip.tagHex(durationMs: ms),
                          size: size(theirClip))
        ours = try file(3, ours: true, name: ourClip.lastPathComponent, here: ourClip, id: ShotCircleClip.tagHex(durationMs: ms),
                        size: size(ourClip))
        var rows = [first, notHere, theirs, ours]
        if extras {
            let plain = directory.appendingPathComponent("plain.mp4")
            try FileManager.default.copyItem(at: theirClip, to: plain)
            let mov = directory.appendingPathComponent("clip.mov")
            try FileManager.default.copyItem(at: theirClip, to: mov)
            notCircles = [
                try file(4, ours: false, name: "circle_00aa11bb.mp4", here: plain, id: String(repeating: "5D0F7A1C", count: 8),
                         size: size(plain)),
                try file(5, ours: false, name: "clip.mov", here: mov, id: ShotCircleClip.tagHex(durationMs: ms), size: size(mov)),
                try file(6, ours: false, name: "circle_00000000.mp4", here: nil, id: ShotCircleClip.tagHex(durationMs: 60_000),
                         size: VideoMessage.Limits.capBytes + 1),
            ]
            rows += notCircles
        }
        rows.forEach { realm.add($0) }
        try realm.commitWriteTransaction()

        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = MessageReplyHelper.stableLocalId(theirs.uniqueIdentifier)
        meta.sortTimestampMs = Int64(theirs.dateInterval * 1000)
        meta.senderName = "Amina"
        meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(friend.publicKey)
        meta.previewText = MessageReplyHelper.previewText(for: theirs) ?? ""
        realm.beginWriteTransaction()
        reply = try text(rows.count, MessageReplyHelper.encode(meta, bodyText: "Wa alaykum as-salam, see you soon"), ours: true)
        realm.add(reply)
        chat.lastReadDateInterval = start + 60 * TimeInterval(rows.count + 1)
        try realm.commitWriteTransaction()

        let user = OCTSubmanagerUserMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        self.objects = objects
        let files = OCTSubmanagerFilesMock()
        let delegate = QuietCircles()
        held = [realmManager, chats, objects, user, delegate]
        self.files = files
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerChats: chats,
                                           submanagerObjects: objects, submanagerFiles: files, submanagerUser: user,
                                           delegate: delegate)
        self.screen = screen
        window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.overrideUserInterfaceStyle = dark ? .dark : .light
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        window.layoutIfNeeded()
    }

    /// The circle cell of `message`, scrolled to.
    func cell(of message: OCTMessageAbstract) throws -> ChatCircleCell {
        return try XCTUnwrap(anyCell(of: message) as? ChatCircleCell, "not a circle")
    }

    func anyCell(of message: OCTMessageAbstract) throws -> UITableViewCell {
        let table = try XCTUnwrap(table)
        let screen = try XCTUnwrap(self.screen)
        for row in 0..<table.numberOfRows(inSection: 0)
            where screen.messageEntryIfPresent(atDisplayIndex: row)?.message.uniqueIdentifier == message.uniqueIdentifier {
            let path = IndexPath(row: row, section: 0)
            table.scrollToRow(at: path, at: .middle, animated: false)
            table.layoutIfNeeded()
            return try XCTUnwrap(table.cellForRow(at: path), "row \(row) not drawn")
        }
        throw NSError(domain: "CircleWorld", code: 1, userInfo: [NSLocalizedDescriptionKey: "no row of the message"])
    }

    var table: UITableView? {
        return screen.flatMap { circleFirstView(UITableView.self, in: $0.view) }
    }

    func updateAutoplay() {
        guard let table = table else {
            return
        }
        table.scrollToRow(at: IndexPath(row: 0, section: 0), at: .bottom, animated: false)
        table.layoutIfNeeded()
        VideoCircleAutoplay.of(table).update()
    }

    /// The files manager goes, as after a logout: the screen holds it weakly.
    func letTheFilesManagerGo() {
        files = nil
    }

    func close() {
        VideoCirclePlayer.shared.stopAll()
        window.rootViewController = nil
        window.isHidden = true
        held.removeAll()
        files = nil
        try? FileManager.default.removeItem(at: directory)
        Bundle.setLanguageBundle(nil)
        UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
        TestViewDirection.views = .unspecified
    }
}

private final class QuietCircles: ChatPrivateControllerDelegate {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {}
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}
