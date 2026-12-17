// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (CALL-04): the cases of docs/CALL-ON-TOP.md section 2, tools/call-on-top/call_on_top_vectors.json, through
 AirCallOnTop.pictureInPicture, the rule of iOS: the 14 of the contract as a phone takes them, and the phone's own.
 */
final class AirCallOnTopTests: XCTestCase {
    func testEveryCaseOfTheContract() throws {
        let cases = try XCTUnwrap(try vectors()["cases"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 16)
        var checked = 0
        for one in cases {
            let name = "case \(one["case"] ?? "?"): \(one["says"] ?? "")"
            for step in (one["steps"] as? [[String: Any]]) ?? [one] {
                guard let scene = step["ios"] as? [String: Any] else {
                    XCTAssertNotNil(one["iosNot"] as? String, "\(name): neither a scene of iOS nor the reason")
                    continue
                }
                let expected = try XCTUnwrap(step["iosPictureInPicture"] as? Bool, name)
                XCTAssertEqual(AirCallOnTop.pictureInPicture(try self.scene(scene)), expected, name)
                checked += 1
            }
        }
        XCTAssertEqual(checked, 16, "every scene of iOS")
    }

    private func scene(_ values: [String: Any]) throws -> AirCallOnTop.Scene {
        let call = try XCTUnwrap(AirCallOnTop.Call(rawValue: try XCTUnwrap(values["call"] as? String)))
        return AirCallOnTop.Scene(call: call,
                                  video: try XCTUnwrap(values["video"] as? Bool),
                                  appInFront: try XCTUnwrap(values["appInFront"] as? Bool),
                                  locked: try XCTUnwrap(values["locked"] as? Bool),
                                  enabled: try XCTUnwrap(values["enabled"] as? Bool),
                                  systemCan: try XCTUnwrap(values["systemCan"] as? Bool))
    }

    private func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/call-on-top/call_on_top_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }
}

/**
 KHANDAQ (CALL-04, docs/CALL-ON-TOP.md section 8): the call screen and its picture in picture: what the rule reads of
 the call screen, what the picture shows, and the setting.
 */
final class AirCallPictureTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    /// The test host does not ask AVKit whether the device has picture in picture, not even for a call screen: it has
    /// none unless a test says so (AirCallOnTop.systemCan).
    func testTheTestHostDoesNotAskAVKitWhetherTheDeviceHasPictureInPicture() {
        let saved = AirCallOnTop.askSystem
        defer {
            AirCallOnTop.askSystem = saved
        }
        var asked = 0
        AirCallOnTop.askSystem = {
            asked += 1
            return true
        }
        XCTAssertTrue(AirCallOnTop.isTestHost)
        XCTAssertNil(AirCallOnTop.systemCanForTests)
        XCTAssertFalse(AirCallOnTop.systemCan, "the test host has no picture in picture unless a test says so")
        let controller = CallActiveController(theme: ThemeAppearance.resolvedTheme(), callerName: "Amina Karimova")
        controller.loadViewIfNeeded()
        XCTAssertNil(controller.callPicture)
        XCTAssertEqual(asked, 0, "AVKit was asked on the test host")
    }

    func testKeepTheCallOnTopIsOnUntilTurnedOff() throws {
        let defaults = try XCTUnwrap(UserDefaults(suiteName: "AirCallPictureTests"))
        defaults.removePersistentDomain(forName: "AirCallPictureTests")
        XCTAssertTrue(AirCallOnTop.enabled(defaults))
        defaults.set(false, forKey: AirCallOnTop.enabledKey)
        XCTAssertFalse(AirCallOnTop.enabled(defaults))
        defaults.set(true, forKey: AirCallOnTop.enabledKey)
        XCTAssertTrue(AirCallOnTop.enabled(defaults))
        defaults.removePersistentDomain(forName: "AirCallPictureTests")
    }

    func testTheCallScreenTellsTheRuleItsCallAndItsVideo() {
        let controller = CallActiveController(theme: ThemeAppearance.resolvedTheme(), callerName: "Amina Karimova")
        controller.state = .reaching
        XCTAssertEqual(controller.pictureScene.call, .ours, "ours rings while it reaches them")
        XCTAssertFalse(controller.pictureScene.video, "an audio call")
        controller.outgoingVideo = true
        XCTAssertTrue(controller.pictureScene.video, "ours with video")
        controller.state = .active(duration: 3)
        XCTAssertEqual(controller.pictureScene.call, .on)
        controller.outgoingVideo = false
        XCTAssertFalse(controller.pictureScene.video, "nobody's video")
        controller.videoFeed = UIView()
        XCTAssertTrue(controller.pictureScene.video, "their video comes")
        XCTAssertFalse(controller.pictureScene.appInFront, "picture in picture only starts out of the screen")
        controller.state = .none
        XCTAssertEqual(controller.pictureScene.call, .none)
    }

    func testThePictureShowsTheirTileUntilTheirVideoComes() throws {
        guard #available(iOS 15.0, *) else {
            throw XCTSkip("picture in picture of a call is iOS 15")
        }
        let content = AirCallPictureContent()
        content.view.frame = CGRect(x: 0, y: 0, width: 180, height: 320)
        content.show(person: nil, name: "Amina Karimova", calling: true)
        content.view.layoutIfNeeded()
        // The words of the picture: the tile's own initials aside.
        let labels = content.view.allSubviews(of: UILabel.self).filter { !$0.isHidden && !$0.isInTile }
        XCTAssertEqual(labels.map { $0.text ?? "" }, ["Amina Karimova", String(localized: "air_call_calling")])

        // Their video comes: it fills the picture, and the person goes.
        let feed = UIView()
        content.show(feed: feed)
        content.view.layoutIfNeeded()
        XCTAssertTrue(feed.superview === content.view)
        XCTAssertEqual(feed.frame, content.view.bounds)
        XCTAssertFalse(content.view.allSubviews(of: UILabel.self).contains { !$0.isHiddenOrInHiddenTree })

        // It goes: the person again, without "Calling" once the call is on.
        content.show(feed: nil)
        content.show(person: nil, name: "Amina Karimova", calling: false)
        content.view.layoutIfNeeded()
        XCTAssertNil(feed.superview)
        let shown = content.view.allSubviews(of: UILabel.self).filter { !$0.isHiddenOrInHiddenTree && !$0.isInTile }
        XCTAssertEqual(shown.map { $0.text ?? "" }, ["Amina Karimova"])
    }

    /// C07: the person in the picture on call-ground, the tile's corners 28 % of its side, the name in the label size
    /// at 600 in call-ink, "Calling" in call-ink-2.
    func testThePictureShowsThePersonInTheCallsOwnColours() throws {
        guard #available(iOS 15.0, *) else {
            throw XCTSkip("picture in picture of a call is iOS 15")
        }
        let content = AirCallPictureContent()
        content.view.frame = CGRect(x: 0, y: 0, width: 180, height: 320)
        content.show(person: nil, name: "Amina Karimova", calling: true)
        content.view.layoutIfNeeded()
        XCTAssertEqual(content.view.backgroundColor, KQColor.callGround)
        let labels = content.view.allSubviews(of: UILabel.self).filter { !$0.isHidden && !$0.isInTile }
        XCTAssertEqual(labels.first?.textColor, KQColor.callInk)
        XCTAssertEqual(labels.first?.font.pointSize, KQFont.font(.label, weight: 600).pointSize)
        XCTAssertEqual(labels.last?.textColor, KQColor.callInk2)
        let tile = content.view.allSubviews(of: AirTileView.self).first
        XCTAssertEqual(tile?.bounds.width ?? 0, AirCallPictureContent.tileSide, accuracy: 0.5)
        XCTAssertEqual(tile?.currentCornerRadius ?? 0, AirCallPictureContent.tileSide * AirCallStage.avatarCornerShare, accuracy: 0.01)
    }
}

private extension UIView {
    func allSubviews<T: UIView>(of type: T.Type) -> [T] {
        return subviews.flatMap { view -> [T] in
            let own = (view as? T).map { [$0] } ?? []
            return own + view.allSubviews(of: type)
        }
    }

    var isInTile: Bool {
        var view = superview
        while let current = view {
            if current is AirTileView {
                return true
            }
            view = current.superview
        }
        return false
    }

    var isHiddenOrInHiddenTree: Bool {
        var view: UIView? = self
        while let current = view {
            if current.isHidden {
                return true
            }
            view = current.superview
        }
        return false
    }
}

/**
 KHANDAQ (CALL-04): the life of the call screen's picture in picture, with a made-up controller in place of the
 system's (the simulator has no picture in picture): when it is built, when it starts by itself, the lock and the
 setting, the end of the call, their video lent and given back.
 */
final class AirCallPictureLifeTests: XCTestCase {
    private var made: [MadeUpPictureController] = []
    private var savedMake: Any?
    private let defaults = UserDefaults(suiteName: "AirCallPictureLifeTests")!
    private var controller: CallActiveController!

    override func setUp() {
        super.setUp()
        defaults.removePersistentDomain(forName: "AirCallPictureLifeTests")
        AirCallOnTop.defaults = defaults
        AirCallOnTop.systemCanForTests = true
        AirCallOnTop.lockedForTests = false
        if #available(iOS 15.0, *) {
            savedMake = AirCallPicture.makeController
            AirCallPicture.makeController = { [unowned self] _, _ in
                let made = MadeUpPictureController()
                self.made.append(made)
                return made
            }
        }
        controller = CallActiveController(theme: ThemeAppearance.resolvedTheme(), callerName: "Amina Karimova")
    }

    override func tearDown() {
        if #available(iOS 15.0, *), let saved = savedMake as? (UIView, AirCallPicture) -> AirCallPictureController? {
            AirCallPicture.makeController = saved
        }
        AirCallOnTop.defaults = .standard
        AirCallOnTop.systemCanForTests = nil
        AirCallOnTop.lockedForTests = nil
        defaults.removePersistentDomain(forName: "AirCallPictureLifeTests")
        controller = nil
        super.tearDown()
    }

    /// The call screen of a video call that is on, their video coming.
    private func videoCall() -> MadeUpPictureController? {
        _ = controller.view
        controller.state = .active(duration: 4)
        controller.outgoingVideo = true
        return made.last
    }

    func testThePictureIsBuiltOnceWithTheCallScreenWhereTheDeviceHasIt() throws {
        guard #available(iOS 15.0, *) else {
            throw XCTSkip("picture in picture of a call is iOS 15")
        }
        AirCallOnTop.systemCanForTests = false
        let without = CallActiveController(theme: ThemeAppearance.resolvedTheme(), callerName: "Yusuf")
        _ = without.view
        without.state = .active(duration: 1)
        without.outgoingVideo = true
        XCTAssertNil(without.callPicture, "no picture in picture on a device without it")
        XCTAssertTrue(made.isEmpty)

        AirCallOnTop.systemCanForTests = true
        _ = controller.view
        XCTAssertNotNil(controller.callPicture)
        XCTAssertEqual(made.count, 1)
        controller.state = .active(duration: 2)
        controller.outgoingVideo = true
        controller.updatePicture()
        XCTAssertEqual(made.count, 1, "built once, with the call screen")
    }

    func testItStartsByItselfOnlyWhereTheRuleSays() throws {
        guard #available(iOS 15.0, *) else {
            throw XCTSkip("picture in picture of a call is iOS 15")
        }
        let made = try XCTUnwrap(videoCall())
        XCTAssertTrue(made.startsAutomatically, "a video call that is on")
        controller.outgoingVideo = false
        XCTAssertFalse(made.startsAutomatically, "a call with sound alone: the system's call bar carries it")
        controller.videoFeed = UIView()
        XCTAssertTrue(made.startsAutomatically, "their video comes")
        controller.state = .reaching
        XCTAssertTrue(made.startsAutomatically, "ours rings with video")
        controller.state = .none
        XCTAssertFalse(made.startsAutomatically, "no call")
    }

    func testNoPictureWhileTheLockIsUp() throws {
        guard #available(iOS 15.0, *) else {
            throw XCTSkip("picture in picture of a call is iOS 15")
        }
        let made = try XCTUnwrap(videoCall())
        XCTAssertTrue(made.startsAutomatically)
        AirCallOnTop.lockedForTests = true
        controller.updatePicture()
        XCTAssertFalse(made.startsAutomatically, "the lock up: nothing of the chats over other apps")
        AirCallOnTop.lockedForTests = false
        controller.updatePicture()
        made.isActive = true
        AirCallOnTop.lockedForTests = true
        controller.updatePicture()
        XCTAssertEqual(made.stops, 1, "the picture that shows goes as the lock comes up")
    }

    func testNoPictureWithKeepTheCallOnTopOff() throws {
        guard #available(iOS 15.0, *) else {
            throw XCTSkip("picture in picture of a call is iOS 15")
        }
        let made = try XCTUnwrap(videoCall())
        made.isActive = true
        defaults.set(false, forKey: AirCallOnTop.enabledKey)
        controller.updatePicture()
        XCTAssertFalse(made.startsAutomatically)
        XCTAssertEqual(made.stops, 1, "the picture that shows goes as the setting is turned off")
        defaults.set(true, forKey: AirCallOnTop.enabledKey)
        controller.updatePicture()
        XCTAssertTrue(made.startsAutomatically)
    }

    func testTheEndOfTheCallTakesThePictureAndItsContent() throws {
        guard #available(iOS 15.0, *) else {
            throw XCTSkip("picture in picture of a call is iOS 15")
        }
        let made = try XCTUnwrap(videoCall())
        made.isActive = true
        controller.prepareForRemoval()
        XCTAssertEqual(made.stops, 1)
        XCTAssertEqual(made.dropped, 1, "the content of a video call only while the call is on")
        XCTAssertFalse(made.startsAutomatically)
        XCTAssertNil(controller.callPicture)
    }

    func testTheirVideoIsLentToThePictureAndGivenBack() throws {
        guard #available(iOS 15.0, *) else {
            throw XCTSkip("picture in picture of a call is iOS 15")
        }
        let made = try XCTUnwrap(videoCall())
        let feed = UIView()
        controller.videoFeed = feed
        let stage = feed.superview
        XCTAssertNotNil(stage)
        let picture = try XCTUnwrap(controller.callPicture)
        picture.willStart()
        made.isActive = true
        XCTAssertTrue(feed.superview === picture.content.view, "their video in the picture")
        let next = UIView()
        controller.videoFeed = next
        XCTAssertTrue(next.superview === picture.content.view, "a new feed goes to the picture while it shows")
        made.isActive = false
        picture.didStop()
        XCTAssertTrue(next.superview === stage, "back on the stage")
        XCTAssertNil(picture.content.feed)
    }
}

/// KHANDAQ (CALL-04): a made-up picture in picture: what the call screen asked of it.
final class MadeUpPictureController: AirCallPictureController {
    var startsAutomatically = false
    var isActive = false
    private(set) var stops = 0
    private(set) var dropped = 0

    func stop() {
        stops += 1
        isActive = false
    }

    func dropContent() {
        dropped += 1
    }
}
