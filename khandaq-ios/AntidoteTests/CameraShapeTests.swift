// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/// KHANDAQ (task 55, 29.12.2026): no index, as the index methods of objcTox give it to Swift: NSNotFound as a UInt,
/// the type an NSUInteger comes in as (NSNotFound itself is an Int).
private let noIndex = UInt(NSNotFound)

/**
 KHANDAQ (task 55, 29.12.2026): the camera at a side of the phone, one rule for a call, a group's live video, a video
 message and the question whether the camera of calls gives Full HD (OCTCameraChoice). Of the cameras the system lists,
 in its order, the first at that side, as a call has always taken it; at the front the first that stands upright (the
 Center Stage front camera, by Apple's account in session 341 of WWDC26), where one does. The rule runs on made-up
 cameras; where it is called, the sources are read, as no camera opens on the simulator.
 */
final class CameraChoiceTests: XCTestCase {
    static let choice = "local_pod_repo/objcTox/Classes/Private/Manager/OCTCameraChoice.m"

    /// The body of the method `selector` of `methods` (ForumTopicWiringTests.methods).
    private func body(_ selector: String, of methods: [String: String]) throws -> String {
        return try XCTUnwrap(methods[selector], "no method \(selector)")
    }

    func testTheFirstCameraAtTheSideIsTakenInTheSystemsOrder() {
        let cameras = [MadeUpChoiceCamera(.back), MadeUpChoiceCamera(.front), MadeUpChoiceCamera(.back),
                       MadeUpChoiceCamera(.front)]
        XCTAssertEqual(OCTCameraChoice.indexOfCamera(at: .front, among: cameras), 1)
        XCTAssertEqual(OCTCameraChoice.indexOfCamera(at: .back, among: cameras), 0)
    }

    func testAtTheFrontTheFirstCameraThatStandsUprightIsTaken() {
        let cameras = [MadeUpChoiceCamera(.front), MadeUpChoiceCamera(.back, upright: true),
                       MadeUpChoiceCamera(.front, upright: true), MadeUpChoiceCamera(.front, upright: true)]
        XCTAssertEqual(OCTCameraChoice.indexOfCamera(at: .front, among: cameras), 2)
    }

    func testAtTheBackTheFirstCameraIsTakenWhateverItIs() {
        let cameras = [MadeUpChoiceCamera(.front), MadeUpChoiceCamera(.back), MadeUpChoiceCamera(.back, upright: true)]
        XCTAssertEqual(OCTCameraChoice.indexOfCamera(at: .back, among: cameras), 1)
    }

    func testASideWithoutACameraHasNone() {
        XCTAssertEqual(OCTCameraChoice.indexOfCamera(at: .front, among: [MadeUpChoiceCamera(.back)]), noIndex)
        XCTAssertEqual(OCTCameraChoice.indexOfCamera(at: .front, among: []), noIndex)
        XCTAssertEqual(OCTCameraChoice.indexOfCamera(at: .unspecified, among: [MadeUpChoiceCamera(.front)]),
                       noIndex)
    }

    /// A phone whose front cameras do not stand upright keeps the camera a call took there before: the first the system
    /// lists, ahead of those a discovery adds after the list.
    func testAPhoneWithAnOldFrontCameraKeepsTheCameraItTookBefore() {
        let cameras = [MadeUpChoiceCamera(.back), MadeUpChoiceCamera(.front), MadeUpChoiceCamera(.back),
                       MadeUpChoiceCamera(.front), MadeUpChoiceCamera(.front)]
        XCTAssertEqual(OCTCameraChoice.indexOfCamera(at: .front, among: cameras), 1)
        XCTAssertEqual(OCTCameraChoice.indexOfCamera(at: .back, among: cameras), 0)
    }

    /// The cameras are the list a call has always taken its camera from, and at the front from iOS 26 after them those
    /// a discovery finds there that the list does not name; a camera stands upright where it is a
    /// builtInUltraWideCamera at the front whose formats switch the shape of their pictures, from iOS 26.
    func testTheRuleReadsTheCamerasTheSystemLists() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.choice))
        try ForumTopicWiringTests.assertInOrder(try body("cameraAtPosition:", of: methods), [
            "NSArray<AVCaptureDevice *> *cameras = [self camerasForVideoAtPosition:position];",
            "[self indexOfCameraAtPosition:position among:cameras]",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("camerasForVideoAtPosition:", of: methods), [
            "[AVCaptureDevice devicesWithMediaType:AVMediaTypeVideo]",
            "if (position == AVCaptureDevicePositionFront) {",
            "if (@available(iOS 26.0, *)) {",
            "AVCaptureDeviceTypeBuiltInUltraWideCamera",
            "position:AVCaptureDevicePositionFront]",
            "[listed mutableCopy]",
            "for (AVCaptureDevice *camera in discovery.devices) {",
            "if (! [named containsObject:camera.uniqueID]) {",
            "return listed;",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("octStandsUpright", of: methods), [
            "if (@available(iOS 26.0, *)) {",
            "self.position != AVCaptureDevicePositionFront",
            "[self.deviceType isEqualToString:AVCaptureDeviceTypeBuiltInUltraWideCamera]",
            "for (AVCaptureDeviceFormat *format in self.formats) {",
            "format.supportedDynamicAspectRatios.count > 0",
        ])
        // The camera a group's live video and a video message took before: the wide-angle camera at the side.
        try ForumTopicWiringTests.assertInOrder(try body("wideAngleCameraAtPosition:", of: methods), [
            "[AVCaptureDevice defaultDeviceWithDeviceType:AVCaptureDeviceTypeBuiltInWideAngleCamera",
            "mediaType:AVMediaTypeVideo",
            "position:position]",
        ])
    }

    /// A call, a group's live video and a video message take their camera by the rule; the group and the message took
    /// the wide-angle camera at the side alone, which now takes the place of a camera that takes no preset
    /// (CameraTakeTests).
    func testACallAGroupsVideoAndAVideoMessageTakeTheirCameraByTheRule() throws {
        let engine = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(CameraShapeWiringTests.engine))
        let device = try body("getDeviceForPosition:", of: engine)
        XCTAssertTrue(device.contains("return [OCTCameraChoice cameraAtPosition:position];"))
        XCTAssertFalse(device.contains("devicesWithMediaType"), "the call lists the cameras itself")

        let groupText = try ForumTopicWiringTests.source(CameraShapeWiringTests.groupVideo)
        let group = ForumTopicWiringTests.methods(of: groupText)
        let start = try body("startLiveCaptureForGroupNumber:remoteFrameBlock:localFrameBlock:error:", of: group)
        try ForumTopicWiringTests.assertInOrder(start, [
            "AVCaptureDevice *device = [OCTCameraChoice cameraAtPosition:AVCaptureDevicePositionFront];",
            "device = [AVCaptureDevice defaultDeviceWithMediaType:AVMediaTypeVideo];",
            "device = [OCTCameraShape takeCamera:device",
        ])
        XCTAssertTrue(try body("switchCamera", of: group)
            .contains("AVCaptureDevice *device = [OCTCameraChoice cameraAtPosition:next];"))
        XCTAssertFalse(groupText.contains("AVCaptureDeviceTypeBuiltInWideAngleCamera"))

        let message = try ForumTopicWiringTests.source("Antidote/VideoMessageRecorder.swift")
        XCTAssertTrue(message.contains("guard let camera = OCTCameraChoice.take(OCTCameraChoice.camera(at: position),"))
        XCTAssertFalse(message.contains(".builtInWideAngleCamera"))

        let take = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(CameraShapeWiringTests.shape))
        XCTAssertTrue(try body("takeCamera:intoSession:presets:forUse:", of: take)
            .contains("[OCTCameraChoice wideAngleCameraAtPosition:camera.position]"))
    }
}

/**
 KHANDAQ (task 55, 29.12.2026): on an upright phone the pictures of the front camera that stands upright stand taller
 than wide, as other phones' do (OCTCameraShape). By Apple's account (WWDC26, session 341), not seen here, as the
 simulator has no camera: that camera's square sensor is mounted upright, and its square formats alone switch the shape
 of their pictures, cut out of the square. So in place of the preset that camera takes the smallest square format of
 the side wanted or larger that switches to the tall shape, takes 30 frames a second and gives 8 bits 4:2:0, and is
 asked for that shape under the same lock: 9x16 for a call, of 1280 for HD and of 1920, else 1280, for Full HD; 3x4 of
 1280 for a group's video. A square in use and its shape count as the camera's only where the session keeps the
 camera's own format; else both are set again. Every other camera keeps its preset and its pictures, as before. Your
 box on the call screen takes the size of the pictures the camera gives (AirCallCamera.pictureSize). The cameras and
 formats are made up.
 */
final class CameraShapeTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    private static func dimensions(_ width: Int32, _ height: Int32) -> CMVideoDimensions {
        return CMVideoDimensions(width: width, height: height)
    }

    /// The shapes a square format of the camera that stands upright switches to (session 341): all five.
    @available(iOS 26.0, *)
    private static var everyShape: [String] {
        return [Shapes.standardTall, Shapes.standard, Shapes.tall, Shapes.wide, Shapes.square]
    }

    /// The formats the made-up camera that stands upright has, in an order a camera could list them: the format of the
    /// preset of HD, a square of 1280, one of 1920 and the photo square of 4032, which switches to 3x4 and 4x3 alone.
    @available(iOS 26.0, *)
    private static var uprightFormats: [MadeUpShapeFormat] {
        return [MadeUpShapeFormat(1280, 720), MadeUpShapeFormat(1280, 1280, ratios: everyShape),
                MadeUpShapeFormat(1920, 1920, ratios: everyShape),
                MadeUpShapeFormat(4032, 4032, ratios: [Shapes.standardTall, Shapes.standard])]
    }

    // MARK: - The square format

    func testTheSmallestSquareOfTheSideOrLargerWithTheShapeIsTaken() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let formats = [MadeUpShapeFormat(1280, 720), MadeUpShapeFormat(1920, 1920, ratios: Self.everyShape),
                       MadeUpShapeFormat(1280, 1280, ratios: Self.everyShape),
                       MadeUpShapeFormat(1280, 1280, ratios: Self.everyShape)]
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1280], ratio: Shapes.tall, among: formats), 2,
                       "the smallest, the first of its size")
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1100], ratio: Shapes.tall, among: formats), 2)
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1920], ratio: Shapes.tall, among: formats), 1)
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1280], ratio: Shapes.standardTall, among: formats), 2)
    }

    func testASquareSmallerThanTheSideIsPassedOver() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let formats = [MadeUpShapeFormat(960, 960, ratios: Self.everyShape),
                       MadeUpShapeFormat(1280, 1280, ratios: Self.everyShape)]
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1280], ratio: Shapes.tall, among: formats), 1)
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1920], ratio: Shapes.tall, among: formats), noIndex)
    }

    /// A format that is not square is never taken, whatever shapes it says it switches to.
    func testAFormatThatIsNotSquareIsPassedOver() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let formats = [MadeUpShapeFormat(1280, 960, ratios: Self.everyShape),
                       MadeUpShapeFormat(1920, 1920, ratios: Self.everyShape)]
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1280], ratio: Shapes.tall, among: formats), 1)
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1280], ratio: Shapes.tall, among: [formats[0]]), noIndex)
    }

    func testASquareWithout9x16IsPassedOver() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let formats = [MadeUpShapeFormat(1280, 1280, ratios: [Shapes.standardTall, Shapes.standard, Shapes.square]),
                       MadeUpShapeFormat(1920, 1920, ratios: Self.everyShape)]
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1280], ratio: Shapes.tall, among: formats), 1)
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1280], ratio: Shapes.standardTall, among: formats), 0)
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1280], ratio: Shapes.tall, among: [formats[0]]),
                       noIndex)
    }

    func testASquareWithout30FramesASecondIsPassedOver() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let formats = [MadeUpShapeFormat(1280, 1280, ratios: Self.everyShape, takes30: false),
                       MadeUpShapeFormat(1920, 1920, ratios: Self.everyShape)]
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1280], ratio: Shapes.tall, among: formats), 1)
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1280], ratio: Shapes.tall, among: [formats[0]]),
                       noIndex)
    }

    /// A square of more than 8 bits (10-bit HDR) is passed over: a call and a group's video take 8 bits 4:2:0.
    func testASquareOfMoreThan8BitsIsPassedOver() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let formats = [MadeUpShapeFormat(1280, 1280, ratios: Self.everyShape, eightBit: false),
                       MadeUpShapeFormat(1280, 1280, ratios: Self.everyShape)]
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1280], ratio: Shapes.tall, among: formats), 1)
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: [1280], ratio: Shapes.tall, among: [formats[0]]),
                       noIndex)
    }

    /// Full HD asks for a square of 1920 and takes one of 1280 where there is none; HD asks for 1280.
    func testTheSidesAreTriedInTurn() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        XCTAssertEqual(OCTCameraQuality.squareSides(for: .fullHD), [1920, 1280])
        XCTAssertEqual(OCTCameraQuality.squareSides(for: .hd), [1280])
        let both = Self.uprightFormats
        let hdAlone = [both[0], both[1], both[3]]
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: OCTCameraQuality.squareSides(for: .fullHD),
                                                    ratio: Shapes.tall, among: both), 2)
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: OCTCameraQuality.squareSides(for: .fullHD),
                                                    ratio: Shapes.tall, among: hdAlone), 1)
        XCTAssertEqual(OCTCameraShape.indexOfFormat(sides: OCTCameraQuality.squareSides(for: .hd),
                                                    ratio: Shapes.tall, among: both), 1)
    }

    // MARK: - What is asked of the camera

    func testTheSquareIsSetThenTheTallShapeUnderOneLock() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let camera = MadeUpShapeCamera(formats: Self.uprightFormats)
        camera.octActiveFormat = camera.octFormats[0]
        var told: [Bool] = []
        let step = OCTCameraShape.standUpPictures(of: camera, sides: [1280], ratio: Shapes.tall, kept: true,
                                                  done: { error in
            told.append(error == nil)
        })
        XCTAssertEqual(step, .asked)
        XCTAssertEqual(camera.steps, ["lock", "use 1280x1280", "switch to " + Shapes.tall, "unlock"])
        XCTAssertEqual(told, [true], "what the camera told was not passed on")
        XCTAssertTrue(camera.octActiveFormat === camera.octFormats[1])
        XCTAssertEqual(camera.octRatioNow, Shapes.tall)
    }

    func testAGroupsVideoTakes3x4OfASquareOf1280() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let camera = MadeUpShapeCamera(formats: Self.uprightFormats)
        camera.octActiveFormat = MadeUpShapeFormat(640, 480)
        XCTAssertEqual(OCTCameraShape.standUpPictures(of: camera, sides: [1280], ratio: Shapes.standardTall,
                                                      kept: true, done: nil), .asked)
        XCTAssertEqual(camera.steps, ["lock", "use 1280x1280", "switch to " + Shapes.standardTall, "unlock"])
    }

    func testASquareInUseIsNotSetAgain() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let camera = MadeUpShapeCamera(formats: Self.uprightFormats)
        camera.octActiveFormat = camera.octFormats[1]
        camera.octRatioNow = Shapes.standardTall
        XCTAssertEqual(OCTCameraShape.standUpPictures(of: camera, sides: [1280], ratio: Shapes.tall, kept: true,
                                                      done: nil),
                       .asked)
        XCTAssertEqual(camera.steps, ["lock", "switch to " + Shapes.tall, "unlock"])
    }

    /// A session that does not keep the camera's own format would give its preset's in place of the square, as one
    /// does that has just been given the camera: the square in use and its shape are set again.
    func testWhereTheSessionKeepsNoFormatTheSquareAndTheShapeAreSetAgain() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let camera = MadeUpShapeCamera(formats: Self.uprightFormats)
        camera.octActiveFormat = camera.octFormats[1]
        camera.octRatioNow = Shapes.tall
        XCTAssertEqual(OCTCameraShape.standUpPictures(of: camera, sides: [1280], ratio: Shapes.tall, kept: false,
                                                      done: nil), .asked)
        XCTAssertEqual(camera.steps, ["lock", "use 1280x1280", "switch to " + Shapes.tall, "unlock"])
        XCTAssertEqual(camera.octRatioNow, Shapes.tall)
    }

    func testPicturesTallAlreadyAreNotAskedAgain() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let camera = MadeUpShapeCamera(formats: Self.uprightFormats)
        camera.octActiveFormat = camera.octFormats[1]
        camera.octRatioNow = Shapes.tall
        XCTAssertEqual(OCTCameraShape.standUpPictures(of: camera, sides: [1280], ratio: Shapes.tall, kept: true,
                                                      done: nil),
                       .alreadyTall)
        XCTAssertEqual(camera.steps, [])
    }

    func testWhereNoSquareFitsTheCameraIsAskedNothing() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let camera = MadeUpShapeCamera(formats: [MadeUpShapeFormat(1280, 720),
                                                 MadeUpShapeFormat(1280, 1280, ratios: Self.everyShape,
                                                                   takes30: false)])
        camera.octActiveFormat = camera.octFormats[0]
        XCTAssertEqual(OCTCameraShape.standUpPictures(of: camera, sides: [1280], ratio: Shapes.tall, kept: true,
                                                      done: nil),
                       .noFormat)
        XCTAssertEqual(camera.steps, [])
    }

    func testACameraThatCannotBeLockedIsAskedNothingMore() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let camera = MadeUpShapeCamera(formats: Self.uprightFormats)
        camera.octActiveFormat = camera.octFormats[0]
        camera.locks = false
        XCTAssertEqual(OCTCameraShape.standUpPictures(of: camera, sides: [1280], ratio: Shapes.tall, kept: true,
                                                      done: nil),
                       .notLocked)
        XCTAssertEqual(camera.steps, ["lock"])
        XCTAssertTrue(camera.octActiveFormat === camera.octFormats[0])
    }

    /// A back camera is never asked, whatever its formats: its pictures turn upright by the level, as before.
    func testABackCameraIsAskedNothing() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let camera = MadeUpShapeCamera(.back, formats: Self.uprightFormats)
        camera.octActiveFormat = camera.octFormats[0]
        XCTAssertEqual(OCTCameraShape.standUpPictures(of: camera, sides: [1280], ratio: Shapes.tall, kept: true,
                                                      done: nil),
                       .notUpright)
        XCTAssertEqual(camera.steps, [])
    }

    /// A front camera that does not stand upright is asked nothing, even where its formats would fit.
    func testAFrontCameraThatDoesNotStandUprightIsAskedNothing() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        let camera = MadeUpShapeCamera(upright: false, formats: Self.uprightFormats)
        camera.octActiveFormat = camera.octFormats[0]
        XCTAssertEqual(OCTCameraShape.standUpPictures(of: camera, sides: [1280], ratio: Shapes.tall, kept: true,
                                                      done: nil),
                       .notUpright)
        XCTAssertEqual(camera.steps, [])
    }

    /// A phone with an old front camera goes the old way: the camera it took before (CameraChoiceTests), its preset's
    /// format and the shape it gives, nothing asked of it, and Full HD where its preset gives it.
    func testAPhoneWithAnOldFrontCameraGoesTheOldWay() {
        let presets = [MadeUpShapeFormat(1920, 1080), MadeUpShapeFormat(1280, 720), MadeUpShapeFormat(640, 480)]
        let old = MadeUpShapeCamera(upright: false, formats: presets)
        old.octActiveFormat = old.octFormats[1]
        XCTAssertEqual(OCTCameraShape.standUpPictures(of: old, sides: [1280], ratio: "9x16", kept: true, done: nil),
                       .notUpright)
        XCTAssertEqual(OCTCameraShape.standUpPictures(of: old, sides: [1920, 1280], ratio: "3x4", kept: false,
                                                      done: nil), .notUpright)
        XCTAssertEqual(old.steps, [], "an old camera was asked")
        XCTAssertTrue(old.octActiveFormat === old.octFormats[1], "the format of its preset changed")
        XCTAssertNil(old.octRatioNow)
        XCTAssertTrue(OCTCameraShape.fullHd(of: old, preset: true))
        XCTAssertFalse(OCTCameraShape.fullHd(of: old, preset: false))
        let cameras = [MadeUpChoiceCamera(.back), MadeUpChoiceCamera(.front), MadeUpChoiceCamera(.front)]
        XCTAssertEqual(OCTCameraChoice.indexOfCamera(at: .front, among: cameras), 1)
    }

    /// Full HD of the camera that stands upright is a square of 1920 or larger with 9x16, whatever its preset says;
    /// of a back camera, its preset.
    func testFullHdOfTheCameraThatStandsUprightIsASquareOf1920() throws {
        guard #available(iOS 26.0, *) else {
            throw XCTSkip("the shapes are named from iOS 26")
        }
        XCTAssertTrue(OCTCameraShape.fullHd(of: MadeUpShapeCamera(formats: Self.uprightFormats), preset: false))
        let hdAlone = MadeUpShapeCamera(formats: [MadeUpShapeFormat(1920, 1080),
                                                  MadeUpShapeFormat(1280, 1280, ratios: Self.everyShape),
                                                  MadeUpShapeFormat(1920, 1920, ratios: [Shapes.standardTall])])
        XCTAssertFalse(OCTCameraShape.fullHd(of: hdAlone, preset: true))
        XCTAssertTrue(OCTCameraShape.fullHd(of: MadeUpShapeCamera(.back, formats: []), preset: true))
        XCTAssertFalse(OCTCameraShape.fullHd(of: MadeUpShapeCamera(.back, formats: Self.uprightFormats), preset: false))
    }

    // MARK: - Your box

    /// The size of the pictures is the size of the shape the camera switched them to (dynamicDimensions, which is
    /// {0, 0} for a format that switches none), else its format's.
    func testThePicturesOfACameraTakeTheSizeOfTheShapeItSwitchedThemTo() {
        let format = Self.dimensions(1280, 1280)
        XCTAssertEqual(AirCallCamera.pictureSize(format: format, switched: Self.dimensions(720, 1280)),
                       CGSize(width: 720, height: 1280))
        XCTAssertEqual(AirCallCamera.pictureSize(format: Self.dimensions(1280, 720), switched: Self.dimensions(0, 0)),
                       CGSize(width: 1280, height: 720))
        XCTAssertEqual(AirCallCamera.pictureSize(format: Self.dimensions(1280, 720), switched: nil),
                       CGSize(width: 1280, height: 720))
        XCTAssertNil(AirCallCamera.pictureSize(format: Self.dimensions(0, 0), switched: nil))
    }

    /// The call screen of a video call, upright, with `preview` as your camera's preview.
    private func callScreen(with preview: CALayer) -> CallActiveController {
        let controller = CallActiveController(theme: ThemeAppearance.resolvedTheme(), callerName: "Video Caller")
        controller.state = .active(duration: 12)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.frame = window.bounds
        controller.view.layoutIfNeeded()
        self.window = window
        controller.outgoingVideo = true
        controller.videoPreviewLayer = preview
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        return controller
    }

    /// The main queue has run what was put on it before.
    private func waitForTheMainQueue() {
        let ran = expectation(description: "the main queue ran")
        DispatchQueue.main.async {
            ran.fulfill()
        }
        wait(for: [ran], timeout: 2)
    }

    /// The camera that stands upright gives 720x1280 once it has its square and the tall shape: the level tells the
    /// change, and your box, wide while the pictures were, stands taller than wide at the turn of 0.
    func testYourBoxStandsTallOnceYourCameraGivesTallPictures() {
        let preview = MadeUpCameraPreview(sensor: CGSize(width: 1280, height: 720), angle: 0)
        preview.heldAngle = 0
        preview.levelAngle = 0
        let screen = callScreen(with: preview)
        let box = { (preview.superlayer?.delegate as? AirCallVideoSlot)?.layerFrame }
        XCTAssertEqual(box(), CGSize(width: 1280, height: 720))
        guard let level = preview.lastLevel else {
            return XCTFail("no level was made for the camera")
        }
        preview.sensorFrame = CGSize(width: 720, height: 1280)
        level.turn(to: 0)
        waitForTheMainQueue()
        XCTAssertEqual(box(), CGSize(width: 720, height: 1280), "the box did not take the shape of the pictures")
        XCTAssertEqual(preview.turnsAsked, [], "a preview at its level was turned")
        XCTAssertNotNil(screen.view.window)
    }
}

/**
 KHANDAQ (task 55, 29.12.2026): a session takes its camera first and its preset after it, set only where the session
 can take it with that camera (OCTCameraShape take): a preset set before a camera that does not give it keeps that
 camera out of the session, and no camera is known here to give every preset. Where the camera gives none, the
 wide-angle camera at its side takes its place with it, the camera taken before; where that one is not there either,
 the smallest format of 480 lines or more. The session holds a camera wherever one can be added. A call, a group's live
 video and a video message take theirs so, as they start and on Flip; a call's camera in use takes its preset so as a
 call starts. The cameras and the sessions are made up, as no camera opens on the simulator.
 */
final class CameraTakeTests: XCTestCase {
    private static var high: String {
        return AVCaptureSession.Preset.high.rawValue
    }

    private static var vga: String {
        return AVCaptureSession.Preset.vga640x480.rawValue
    }

    private static var hd: String {
        return AVCaptureSession.Preset.hd1280x720.rawValue
    }

    private static var inputPriority: String {
        return AVCaptureSession.Preset.inputPriority.rawValue
    }

    /// The formats of the presets of HD and of 640x480, at 30 frames a second in 8 bits.
    private static var presetFormats: [MadeUpShapeFormat] {
        return [MadeUpShapeFormat(1280, 720), MadeUpShapeFormat(640, 480)]
    }

    /// The take of `camera`, else `wideAngle`, into `session`: the way and the camera the session holds.
    private func take(_ camera: MadeUpShapeCamera?, wideAngle: MadeUpShapeCamera?, into session: MadeUpShapeSession,
                      presets: [String], tall: ((OCTCameraShapeTarget, Bool) -> Bool)? = nil)
        -> (way: OCTCameraShapeWay, taken: OCTCameraShapeTarget?) {
        var taken: OCTCameraShapeTarget?
        let way = OCTCameraShape.take(camera, wideAngle: wideAngle, into: session, presets: presets, tall: tall,
                                      taken: &taken)
        return (way, taken)
    }

    func testTheCameraComesFirstThenThePresetTheSessionCanTakeWithIt() {
        let camera = MadeUpShapeCamera(name: "front", upright: false, formats: Self.presetFormats, presets: [Self.vga])
        let session = MadeUpShapeSession()
        let taken = take(camera, wideAngle: nil, into: session, presets: [Self.hd, Self.vga])
        XCTAssertEqual(taken.way, .preset)
        XCTAssertTrue(taken.taken === camera)
        XCTAssertEqual(session.steps, ["add front", "can 1280x720", "can 640x480", "preset 640x480"])
        XCTAssertEqual(session.octPreset, Self.vga)
        XCTAssertEqual(camera.steps, [], "a camera that takes a preset was asked for a format")
    }

    /// The camera that stands upright gives no 640x480 here: the preset is never set, and the wide-angle camera at its
    /// side takes its place with it, as before; nothing is asked of the first.
    func testACameraWithoutThePresetGivesWayToTheWideAngleCamera() {
        let upright = MadeUpShapeCamera(name: "upright", formats: Self.presetFormats)
        let wide = MadeUpShapeCamera(name: "wide", upright: false, formats: Self.presetFormats, presets: [Self.vga])
        let session = MadeUpShapeSession()
        let taken = take(upright, wideAngle: wide, into: session, presets: [Self.vga])
        XCTAssertEqual(taken.way, .wideAngle)
        XCTAssertTrue(taken.taken === wide)
        XCTAssertEqual(session.steps, ["add upright", "can 640x480", "remove upright", "add wide", "can 640x480",
                                       "preset 640x480"])
        XCTAssertEqual(session.held.map { $0.name }, ["wide"])
        XCTAssertEqual(upright.steps, [])
        XCTAssertEqual(wide.steps, [])
    }

    /// Where the phone has no wide-angle camera there, the camera takes the smallest format of 480 lines or more under
    /// a lock, through its format: the session holds a camera still.
    func testWithoutAWideAngleCameraTheCameraTakesTheSmallestFormat() {
        let upright = MadeUpShapeCamera(name: "upright", formats: [MadeUpShapeFormat(1920, 1080),
                                                                   MadeUpShapeFormat(640, 360),
                                                                   MadeUpShapeFormat(960, 540),
                                                                   MadeUpShapeFormat(1280, 720)])
        let session = MadeUpShapeSession()
        let taken = take(upright, wideAngle: nil, into: session, presets: [Self.vga])
        XCTAssertEqual(taken.way, .format)
        XCTAssertTrue(taken.taken === upright)
        XCTAssertEqual(session.steps, ["add upright", "can 640x480", "remove upright", "add upright"])
        XCTAssertEqual(session.held.map { $0.name }, ["upright"])
        XCTAssertEqual(upright.steps, ["lock", "use 960x540", "unlock"])
    }

    func testWhereNeitherCameraTakesAPresetTheCameraTakesTheSmallestFormat() {
        let upright = MadeUpShapeCamera(name: "upright", formats: Self.presetFormats)
        let wide = MadeUpShapeCamera(name: "wide", upright: false, formats: Self.presetFormats)
        let session = MadeUpShapeSession()
        let taken = take(upright, wideAngle: wide, into: session, presets: [Self.vga])
        XCTAssertEqual(taken.way, .format)
        XCTAssertTrue(taken.taken === upright)
        XCTAssertEqual(session.steps, ["add upright", "can 640x480", "remove upright", "add wide", "can 640x480",
                                       "remove wide", "add upright"])
        XCTAssertEqual(session.held.map { $0.name }, ["upright"])
        XCTAssertEqual(upright.steps, ["lock", "use 640x480", "unlock"])
        XCTAssertEqual(wide.steps, [])
    }

    /// A camera that cannot be locked, or that has no format of 480 lines, keeps the format it has: the session holds
    /// it still.
    func testACameraThatCannotTakeTheSmallestFormatKeepsItsOwn() {
        let unlocked = MadeUpShapeCamera(name: "upright", formats: Self.presetFormats)
        unlocked.locks = false
        let session = MadeUpShapeSession()
        XCTAssertEqual(take(unlocked, wideAngle: nil, into: session, presets: [Self.vga]).way, .ownFormat)
        XCTAssertEqual(unlocked.steps, ["lock"])
        XCTAssertEqual(session.held.map { $0.name }, ["upright"])
        let small = MadeUpShapeCamera(name: "small", formats: [MadeUpShapeFormat(640, 360)])
        let other = MadeUpShapeSession()
        XCTAssertEqual(take(small, wideAngle: nil, into: other, presets: [Self.vga]).way, .ownFormat)
        XCTAssertEqual(small.steps, [])
        XCTAssertEqual(other.held.map { $0.name }, ["small"])
    }

    /// A camera the session does not add gives way to the wide-angle camera at its side; its shape is not asked.
    func testACameraTheSessionDoesNotAddGivesWayToTheWideAngleCamera() {
        let upright = MadeUpShapeCamera(name: "upright", formats: Self.presetFormats, presets: [Self.vga])
        upright.opens = false
        let wide = MadeUpShapeCamera(name: "wide", upright: false, formats: Self.presetFormats, presets: [Self.vga])
        let session = MadeUpShapeSession()
        var asked: [String] = []
        let taken = take(upright, wideAngle: wide, into: session, presets: [Self.vga], tall: { camera, _ in
            asked.append((camera as? MadeUpShapeCamera)?.name ?? "?")
            return true
        })
        XCTAssertEqual(taken.way, .wideAngle)
        XCTAssertTrue(taken.taken === wide)
        XCTAssertEqual(session.steps, ["add upright", "add wide", "can 640x480", "preset 640x480"])
        XCTAssertEqual(asked, [], "a shape was asked of a camera not added, or of the wide-angle camera")
    }

    func testWhereNoCameraIsAddedTheSessionHoldsNone() {
        let upright = MadeUpShapeCamera(name: "upright", formats: Self.presetFormats, presets: [Self.vga])
        upright.opens = false
        let wide = MadeUpShapeCamera(name: "wide", upright: false, formats: Self.presetFormats, presets: [Self.vga])
        wide.opens = false
        let session = MadeUpShapeSession()
        let taken = take(upright, wideAngle: wide, into: session, presets: [Self.vga])
        XCTAssertEqual(taken.way, .noCamera)
        XCTAssertNil(taken.taken)
        XCTAssertEqual(session.steps, ["add upright", "add wide"])
        XCTAssertEqual(session.held.count, 0)
        XCTAssertEqual(take(nil, wideAngle: nil, into: MadeUpShapeSession(), presets: [Self.vga]).way, .noCamera)
    }

    /// The square and the tall shape take the place of a preset, which is never set over them; the camera is told
    /// that the session, given it anew, keeps no format of it yet. The wide-angle camera is asked for no shape.
    func testTheSquareTakesThePlaceOfThePreset() {
        let upright = MadeUpShapeCamera(name: "upright", formats: Self.presetFormats, presets: [Self.vga])
        let session = MadeUpShapeSession()
        var asked: [String] = []
        let taken = take(upright, wideAngle: nil, into: session, presets: [Self.vga], tall: { camera, kept in
            asked.append(((camera as? MadeUpShapeCamera)?.name ?? "?") + (kept ? " kept" : " anew"))
            return true
        })
        XCTAssertEqual(taken.way, .tall)
        XCTAssertTrue(taken.taken === upright)
        XCTAssertEqual(asked, ["upright anew"])
        XCTAssertEqual(session.steps, ["add upright"], "a preset was asked over the square")

        let other = MadeUpShapeCamera(name: "upright", formats: Self.presetFormats)
        let wide = MadeUpShapeCamera(name: "wide", upright: false, formats: Self.presetFormats, presets: [Self.vga])
        asked = []
        let passed = take(other, wideAngle: wide, into: MadeUpShapeSession(), presets: [Self.vga], tall: { camera, _ in
            asked.append((camera as? MadeUpShapeCamera)?.name ?? "?")
            return false
        })
        XCTAssertEqual(passed.way, .wideAngle)
        XCTAssertEqual(asked, ["upright"])
    }

    /// The preset of the camera before stands not in the way of the next: the session goes back to High, which every
    /// camera gives, before the camera is added (Flip, a call's camera turned).
    func testThePresetOfTheCameraBeforeStandsNotInTheWay() {
        let upright = MadeUpShapeCamera(name: "upright", formats: Self.presetFormats, presets: [Self.hd])
        let session = MadeUpShapeSession(preset: Self.vga)
        let taken = take(upright, wideAngle: nil, into: session, presets: [Self.vga, Self.hd])
        XCTAssertEqual(taken.way, .preset)
        XCTAssertTrue(taken.taken === upright)
        XCTAssertEqual(session.steps, ["can High", "preset High", "add upright", "can 640x480", "can 1280x720",
                                       "preset 1280x720"])
    }

    /// A phone with an old front camera takes it as before: the camera it took before, its preset's format and the
    /// shape that gives, nothing asked of the camera itself; only the order is new, the camera first.
    func testAPhoneWithAnOldFrontCameraTakesItsPresetAsBefore() {
        let old = MadeUpShapeCamera(name: "front", upright: false,
                                    formats: [MadeUpShapeFormat(1920, 1080)] + Self.presetFormats,
                                    presets: [Self.hd, Self.vga])
        old.octActiveFormat = old.octFormats[1]
        let session = MadeUpShapeSession()
        let taken = take(old, wideAngle: nil, into: session, presets: [Self.hd, Self.vga], tall: { camera, kept in
            OCTCameraShape.standUpPictures(of: camera, sides: [1280], ratio: "9x16", kept: kept, done: nil) == .asked
        })
        XCTAssertEqual(taken.way, .preset)
        XCTAssertTrue(taken.taken === old)
        XCTAssertEqual(session.steps, ["add front", "can 1280x720", "preset 1280x720"])
        XCTAssertEqual(old.steps, [], "an old camera was asked")
        XCTAssertTrue(old.octActiveFormat === old.octFormats[1], "the format of its preset changed")
        XCTAssertNil(old.octRatioNow)
    }

    /// As a call starts, the camera in use takes its square, else the first preset the session can take with it,
    /// else nothing.
    func testTheCameraInUseTakesItsSquareOrThePresetTheSessionCanTakeOrNothing() {
        let camera = MadeUpShapeCamera(name: "front", upright: false, formats: Self.presetFormats, presets: [Self.vga])
        let session = MadeUpShapeSession(preset: Self.vga, holding: [camera])
        XCTAssertEqual(OCTCameraShape.setUp(camera, in: session, presets: [Self.hd, Self.vga], tall: nil), .preset)
        XCTAssertEqual(session.steps, ["can 1280x720", "can 640x480", "preset 640x480"])
        let none = MadeUpShapeSession(preset: Self.vga, holding: [camera])
        XCTAssertEqual(OCTCameraShape.setUp(camera, in: none, presets: [Self.hd], tall: nil), .ownFormat)
        XCTAssertEqual(none.steps, ["can 1280x720"])
        XCTAssertEqual(none.octPreset, Self.vga)
        let square = MadeUpShapeSession(preset: Self.vga, holding: [camera])
        XCTAssertEqual(OCTCameraShape.setUp(camera, in: square, presets: [Self.vga], tall: { _, _ in true }), .tall)
        XCTAssertEqual(square.steps, [])
    }

    /// The camera is told that the session keeps its own format only where the session's preset is InputPriority, as
    /// once a format of the camera is set.
    func testTheCameraIsToldWhetherTheSessionKeepsItsFormat() {
        let camera = MadeUpShapeCamera(name: "upright", formats: Self.presetFormats, presets: [Self.vga])
        var told: [Bool] = []
        let keeps = MadeUpShapeSession(preset: Self.inputPriority, holding: [camera])
        XCTAssertEqual(OCTCameraShape.setUp(camera, in: keeps, presets: [Self.vga], tall: { _, kept in
            told.append(kept)
            return true
        }), .tall)
        let preset = MadeUpShapeSession(preset: Self.vga, holding: [camera])
        XCTAssertEqual(OCTCameraShape.setUp(camera, in: preset, presets: [Self.vga], tall: { _, kept in
            told.append(kept)
            return false
        }), .preset)
        XCTAssertEqual(told, [true, false])
    }

    /// The smallest format by its pixels whose shorter side is 480 or more, at 30 frames a second in 8 bits 4:2:0,
    /// the first of its size.
    func testTheSmallestFormatOf480LinesOrMoreIsTaken() {
        let formats = [MadeUpShapeFormat(1920, 1080), MadeUpShapeFormat(640, 360), MadeUpShapeFormat(1280, 720),
                       MadeUpShapeFormat(640, 480, takes30: false), MadeUpShapeFormat(640, 480, eightBit: false),
                       MadeUpShapeFormat(960, 540), MadeUpShapeFormat(720, 540), MadeUpShapeFormat(720, 540)]
        XCTAssertEqual(OCTCameraShapeFormatLines, 480)
        XCTAssertEqual(OCTCameraShape.indexOfSmallestFormat(lines: 480, among: formats), 6)
        XCTAssertEqual(OCTCameraShape.indexOfSmallestFormat(lines: 720, among: formats), 2)
        XCTAssertEqual(OCTCameraShape.indexOfSmallestFormat(lines: 480, among: [MadeUpShapeFormat(1280, 1280),
                                                                              MadeUpShapeFormat(480, 640)]), 1)
        XCTAssertEqual(OCTCameraShape.indexOfSmallestFormat(lines: 480, among: [formats[1], formats[3], formats[4]]),
                       noIndex)
    }
}

/**
 KHANDAQ (task 55, 29.12.2026): where the camera, the square and the tall shape are taken, by the code: under one
 lock, the format first; a session's camera in one place (OCTCameraShape take), the camera added first, then its
 square or a preset only where the session can take it with that camera, else the wide-angle camera at its side,
 else the smallest format, each with one line in the log that a Release build writes too; a call as it sets its camera
 up and turns it, and its camera in use as a call starts (OCTVideoEngine); a group's live video as it starts and on
 Flip (OCTNgcGroupLiveVideo); a video message, with no square and no shape, its writer cutting the centre square of
 whatever comes (VideoMessageCamera); Full HD of the camera of calls as a call takes it (OCTCameraQuality); your box on
 the call screen follows the size of the pictures (AirCallRotationLevel, sensorFrame). None of them opens a camera on
 the simulator, so their sources are read.
 */
final class CameraShapeWiringTests: XCTestCase {
    static let engine = "local_pod_repo/objcTox/Classes/Private/Manager/Video/OCTVideoEngine.m"
    static let groupVideo = "local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcGroupLiveVideo.m"
    static let shape = "local_pod_repo/objcTox/Classes/Private/Manager/Video/OCTCameraShape.m"

    /// The body of the method `selector` of `methods` (ForumTopicWiringTests.methods).
    private func body(_ selector: String, of methods: [String: String]) throws -> String {
        return try XCTUnwrap(methods[selector], "no method \(selector)")
    }

    /// How many times `part` stands in `text`.
    private func count(_ part: String, in text: String) -> Int {
        return text.components(separatedBy: part).count - 1
    }

    func testTheSquareIsSetThenTheShapeUnderOneLockAndNothingIsAskedOfAnotherCamera() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.shape))
        try ForumTopicWiringTests.assertInOrder(try body("standUpPicturesOfCamera:sides:ratio:kept:done:",
                                                         of: methods), [
            "if ((camera.position != AVCaptureDevicePositionFront) || ! camera.octStandsUpright) {",
            "return OCTCameraShapeStepNotUpright;",
            "[self indexOfFormatWithSides:sides ratio:ratio among:formats]",
            "return OCTCameraShapeStepNoFormat;",
            "kept && [camera.octActiveFormat isEqual:format]",
            "[camera.octRatioNow isEqualToString:ratio]",
            "[camera lockForConfiguration:nil]",
            "@try {",
            "[camera octUseFormat:format];",
            "[camera octSwitchToRatio:ratio done:",
            "@catch (NSException *exception) {",
            "@finally {",
            "[camera unlockForConfiguration];",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("octUseFormat:", of: methods), [
            "self.activeFormat = (AVCaptureDeviceFormat *)format;",
            "self.activeVideoMinFrameDuration = CMTimeMake(1, 30);",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("octSwitchToRatio:done:", of: methods), [
            "if (@available(iOS 26.0, *)) {",
            "[self setDynamicAspectRatio:ratio completionHandler:",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("octRatios", of: methods), [
            "if (@available(iOS 26.0, *)) {",
            "self.supportedDynamicAspectRatios",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("octTakes30", of: methods), [
            "for (AVFrameRateRange *range in self.videoSupportedFrameRateRanges) {",
            "(range.minFrameRate <= 30.0) && (range.maxFrameRate >= 30.0)",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("octEightBit", of: methods), [
            "CMFormatDescriptionGetMediaSubType(self.formatDescription)",
            "kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange",
            "kCVPixelFormatType_420YpCbCr8BiPlanarFullRange",
        ])
        let fullHd = try body("fullHdOfCamera:preset:", of: methods)
        for never in ["lockForConfiguration", "octUseFormat", "octSwitchToRatio", "requestAccess", "AVCaptureSession"] {
            XCTAssertFalse(fullHd.contains(never), "Full HD is read, nothing is asked: " + never)
        }
    }

    /// One line in the log for each session, of Warn, which a Release build writes, with nothing of the person: what
    /// the camera was asked and did, its answer where it was asked its shape, and the way the session took.
    func testEachSessionWritesOneLineOfWhatWasDone() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.shape))
        try ForumTopicWiringTests.assertInOrder(try body("takeCamera:intoSession:presets:forUse:", of: methods), [
            "if (! camera || ! session) {",
            "[OCTCameraChoice wideAngleCameraAtPosition:camera.position]",
            "[wideAngle.uniqueID isEqualToString:camera.uniqueID]",
            "wideAngle = nil;",
            "[self lineOfCamera:camera forUse:use]",
            "[self takeCamera:camera",
            "tall:[self tallForUse:use camera:camera line:line]",
            "[line tellWay:[self wordsForWay:way ofCamera:device inSession:session]];",
            "return device;",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("setUpCameraInUse:ofSession:presets:forUse:", of: methods), [
            "[self lineOfCamera:camera forUse:use]",
            "[self setUpCamera:camera",
            "tall:[self tallForUse:use camera:camera line:line]",
            "[line tellWay:[self wordsForWay:way ofCamera:camera inSession:session]];",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("tallForUse:camera:line:", of: methods), [
            "if (@available(iOS 26.0, *)) {",
            "[self ratioForUse:use]",
            "[self sidesForUse:use]",
            "[OCTCameraShape standUpPicturesOfCamera:candidate",
            "kept:kept",
            "[line tellAnswer:error ofCamera:weakCamera];",
            "[line tellStep:step];",
            "return (step == OCTCameraShapeStepAsked) || (step == OCTCameraShapeStepAlreadyTall);",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("ratioForUse:", of: methods), [
            "if (@available(iOS 26.0, *)) {",
            "case OCTCameraShapeUseCall:",
            "return AVCaptureAspectRatio9x16;",
            "case OCTCameraShapeUseGroupVideo:",
            "return AVCaptureAspectRatio3x4;",
            "case OCTCameraShapeUseVideoMessage:",
            "return nil;",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("sidesForUse:", of: methods), [
            "case OCTCameraShapeUseCall:",
            "[OCTCameraQuality squareSidesForChoice:[OCTCameraQuality effectiveChoice]]",
            "case OCTCameraShapeUseGroupVideo:",
            "return @[@1280];",
        ])
        let written = try body("writeWhenWhole", of: methods)
        try ForumTopicWiringTests.assertInOrder(written, [
            "if (_written || ! _way || (_asked && ! _answer)) {",
            "_written = YES;",
            "OCTLogWarn(",
            "OCTLogWarn(",
        ])
        let about = try body("lineOfCamera:forUse:", of: methods)
        XCTAssertTrue(about.contains("camera shape, %@: %@ camera %@, format %dx%d, squares [%@], %@"))
        let way = try body("wordsForWay:ofCamera:inSession:", of: methods)
        let answer = try body("tellAnswer:ofCamera:", of: methods)
        for never in ["uniqueID", "localizedName", "OCTLogInfo(", "OCTLogVerbose(", "OCTLogDebug("] {
            XCTAssertFalse(written.contains(never), never)
            XCTAssertFalse(about.contains(never), never)
            XCTAssertFalse(way.contains(never), never)
            XCTAssertFalse(answer.contains(never), never)
        }
    }

    /// The take adds the camera first, then has its square or a preset set (setUpCamera), else gives the wide-angle
    /// camera its place, asking it no shape, else adds the camera again and gives it the smallest format; the preset of
    /// the camera before goes back to High first.
    func testTheTakeAddsTheCameraFirstElseTheWideAngleCameraElseTheSmallestFormat() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.shape))
        try ForumTopicWiringTests.assertInOrder(try body("takeCamera:wideAngle:intoSession:presets:tall:taken:",
                                                         of: methods), [
            "[session.octPreset isEqualToString:AVCaptureSessionPresetHigh]",
            "[session octCanSetPreset:AVCaptureSessionPresetHigh]",
            "[session octSetPreset:AVCaptureSessionPresetHigh];",
            "if (wideAngle && (wideAngle != camera)) {",
            "if (! [session octAddCamera:candidate]) {",
            "[self setUpCamera:candidate inSession:session presets:presets tall:((candidate == camera) ? tall : nil)]",
            "if (way != OCTCameraShapeWayOwnFormat) {",
            "OCTCameraShapeWayWideAngle",
            "[session octRemoveCamera:candidate];",
            "[added addObject:candidate];",
            "id<OCTCameraShapeTarget> first = added.firstObject;",
            "[session octAddCamera:first]",
            "return OCTCameraShapeWayNoCamera;",
            "[self useSmallestFormatOfCamera:first] ? OCTCameraShapeWayFormat : OCTCameraShapeWayOwnFormat",
        ])
    }

    /// The camera added, its square in place of a preset, told whether the session keeps its format; else the first
    /// preset the session can take with it, set only where it can.
    func testAPresetIsSetOnlyWhereTheSessionCanTakeItWithTheCamera() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.shape))
        try ForumTopicWiringTests.assertInOrder(try body("setUpCamera:inSession:presets:tall:", of: methods), [
            "[session.octPreset isEqualToString:AVCaptureSessionPresetInputPriority]",
            "if (tall && tall(camera, kept)) {",
            "return OCTCameraShapeWayTall;",
            "for (NSString *preset in presets) {",
            "if ([session octCanSetPreset:preset]) {",
            "[session octSetPreset:preset];",
            "return OCTCameraShapeWayPreset;",
            "return OCTCameraShapeWayOwnFormat;",
        ])
    }

    /// The smallest format of 480 lines or more is set under a lock of the camera's configuration.
    func testTheSmallestFormatIsSetUnderALock() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.shape))
        try ForumTopicWiringTests.assertInOrder(try body("useSmallestFormatOfCamera:", of: methods), [
            "[self indexOfSmallestFormatOfLines:OCTCameraShapeFormatLines among:formats]",
            "if (! [camera lockForConfiguration:nil]) {",
            "@try {",
            "[camera octUseFormat:formats[index]];",
            "@finally {",
            "[camera unlockForConfiguration];",
        ])
    }

    /// A session of the system adds a camera only where its input opens and the session can take it, and is asked
    /// for a preset as the system's session is.
    func testTheSessionAddsACameraOnlyWhereItCanTakeIt() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.shape))
        try ForumTopicWiringTests.assertInOrder(try body("octAddCamera:", of: methods), [
            "[AVCaptureDeviceInput deviceInputWithDevice:(AVCaptureDevice *)camera error:&error]",
            "if (! input || ! [self canAddInput:input]) {",
            "return NO;",
            "[self addInput:input];",
            "return YES;",
        ])
        XCTAssertTrue(try body("octCanSetPreset:", of: methods).contains("return [self canSetSessionPreset:preset];"))
        XCTAssertTrue(try body("octSetPreset:", of: methods).contains("self.sessionPreset = preset;"))
        XCTAssertTrue(try body("octRemoveCamera:", of: methods).contains("[self removeInput:input];"))
    }

    /// A call takes its camera in one place as it sets it up and as it turns it, the camera first; where no camera at
    /// the new side is taken, the camera before again; no preset before the camera, none set elsewhere. Its camera in
    /// use takes its square or the preset of Camera quality as a call starts, never a preset over the square.
    func testACallTakesItsCameraFirstThenItsSquareOrAPresetItCanTake() throws {
        let text = try ForumTopicWiringTests.source(Self.engine)
        let methods = ForumTopicWiringTests.methods(of: text)
        try ForumTopicWiringTests.assertInOrder(try body("setupAndReturnError:", of: methods), [
            "[self getDeviceForPosition:AVCaptureDevicePositionFront]",
            "videoCaptureDevice = [OCTCameraShape takeCamera:videoCaptureDevice",
            "intoSession:self.captureSession",
            "presets:[OCTVideoEngine capturePresetsInOrder]",
            "forUse:OCTCameraShapeUseCall];",
            "if (! videoCaptureDevice) {",
            "return NO;",
            "[self.captureSession addOutput:self.dataOutput];",
        ])
        let set = try body("actuallySetCamera:error:", of: methods)
        try ForumTopicWiringTests.assertInOrder(set, [
            "before = inputDevice.device;",
            "[self.captureSession removeInput:input];",
            "AVCaptureDevice *taken = [OCTCameraShape takeCamera:dev",
            "forUse:OCTCameraShapeUseCall];",
            "const BOOL switched = (taken != nil);",
            "if (! switched) {",
            "taken = [OCTCameraShape takeCamera:before",
            "if (! taken) {",
            "dev = taken;",
            "[self followLevelOfCamera:dev];",
            "return switched;",
        ])
        XCTAssertTrue(try body("applyCaptureFormatForDevice:", of: methods)
            .contains("[OCTCameraShape setUpCameraInUse:dev"))
        let made = try body("init", of: methods)
        XCTAssertFalse(made.contains("applyCapture"), "a preset before the camera")
        XCTAssertFalse(made.contains("sessionPreset"), "a preset before the camera")
        let sending = try body("startSendingVideo", of: methods)
        try ForumTopicWiringTests.assertInOrder(sending, [
            "[self applyCaptureFormatForDevice:[self cameraInUse]];",
            "[self.captureSession startRunning];",
        ])
        XCTAssertEqual(count("addInput", in: text), 0, "a camera is added elsewhere")
        XCTAssertEqual(count("sessionPreset = ", in: text), 0, "a preset is set elsewhere")
        XCTAssertEqual(count("canSetSessionPreset", in: text), 0, "a preset is set elsewhere")
    }

    /// A group's live video takes its camera in one place as it starts and on Flip, the camera first; where no camera
    /// at the other side is taken on Flip, the camera before again; no preset before the camera, none set elsewhere.
    func testAGroupsVideoTakesItsCameraFirstThenItsSquareOrItsPreset() throws {
        let text = try ForumTopicWiringTests.source(Self.groupVideo)
        let methods = ForumTopicWiringTests.methods(of: text)
        let start = try body("startLiveCaptureForGroupNumber:remoteFrameBlock:localFrameBlock:error:", of: methods)
        try ForumTopicWiringTests.assertInOrder(start, [
            "AVCaptureSession *session = [[AVCaptureSession alloc] init];",
            "[OCTCameraChoice cameraAtPosition:AVCaptureDevicePositionFront]",
            "device = [OCTCameraShape takeCamera:device",
            "intoSession:session",
            "presets:@[AVCaptureSessionPreset640x480]",
            "forUse:OCTCameraShapeUseGroupVideo];",
            "if (! device) {",
            "code:4",
            "return NO;",
            "self.videoOutput = output;",
            "[self followLevelOfCamera:device];",
            "[session startRunning];",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("switchCamera", of: methods), [
            "[OCTCameraChoice cameraAtPosition:next]",
            "[session beginConfiguration];",
            "[session removeInput:current];",
            "if ([OCTCameraShape takeCamera:device",
            "presets:@[AVCaptureSessionPreset640x480]",
            "self.cameraPosition = next;",
            "[OCTCameraShape takeCamera:current.device",
            "[session commitConfiguration];",
            "[self followLevelOfCamera:[OCTNgcGroupLiveVideo cameraOfSession:session]];",
        ])
        XCTAssertEqual(count("addInput", in: text), 0, "a camera is added elsewhere")
        XCTAssertEqual(count("sessionPreset", in: text), 0, "a preset is set elsewhere")
        XCTAssertEqual(count("standUpPicturesOfCamera", in: text), 0, "a square is asked elsewhere")
    }

    func testYourBoxFollowsTheSizeOfYourCamerasPictures() throws {
        let calls = try ForumTopicWiringTests.source("Antidote/AirCalls.swift")
        try ForumTopicWiringTests.assertInOrder(calls, [
            "final class AirCallRotationLevel: AirCallPreviewLevel {",
            "private var shapeObservation: NSKeyValueObservation?",
            "if #available(iOS 26.0, *) {",
            "shapeObservation = camera.observe(\\.dynamicDimensions, options: [])",
            "DispatchQueue.main.async {",
            "changed()",
            "shapeObservation?.invalidate()",
            "extension AVCaptureVideoPreviewLayer: AirCallCameraPreview {",
            "var sensorFrame: CGSize? {",
            "switched = camera.dynamicDimensions",
            "return AirCallCamera.pictureSize(format: CMVideoFormatDescriptionGetDimensions(",
        ])
    }

    /// A video message takes its camera first, then its preset, in the one place of a session's camera; it asks for
    /// no square and no shape.
    func testAVideoMessageTakesItsCameraFirstThenItsPresetAndNoShape() throws {
        let message = try ForumTopicWiringTests.source("Antidote/VideoMessageRecorder.swift")
        for never in ["OCTCameraShape", "DynamicAspectRatio", "dynamicAspectRatio", "activeFormat = ", "octUse(",
                      "sessionPreset", "canSetSessionPreset", "session.addInput(input)"] {
            XCTAssertFalse(message.contains(never), never)
        }
        try ForumTopicWiringTests.assertInOrder(message, [
            "private func configure(queue: DispatchQueue) -> Bool {",
            "session.beginConfiguration()",
            "guard attachCamera(at: position),",
            "private func attachCamera(at position: AVCaptureDevice.Position) -> Bool {",
            "guard let camera = OCTCameraChoice.take(OCTCameraChoice.camera(at: position), into: session,",
            "preset: plan.preset) else {",
            "follow(camera)",
        ])
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.shape))
        XCTAssertTrue(try body("takeCamera:intoSession:preset:", of: methods)
            .contains("forUse:OCTCameraShapeUseVideoMessage];"))
    }
}

/// KHANDAQ (task 55, 29.12.2026): the names of the shapes a camera switches its pictures to, from iOS 26.
@available(iOS 26.0, *)
private enum Shapes {
    static var wide: String {
        return AVCaptureDevice.AspectRatio.ratio16x9.rawValue
    }

    static var tall: String {
        return AVCaptureDevice.AspectRatio.ratio9x16.rawValue
    }

    static var standard: String {
        return AVCaptureDevice.AspectRatio.ratio4x3.rawValue
    }

    static var standardTall: String {
        return AVCaptureDevice.AspectRatio.ratio3x4.rawValue
    }

    static var square: String {
        return AVCaptureDevice.AspectRatio.ratio1x1.rawValue
    }
}

/// KHANDAQ (task 55, 29.12.2026): a made-up camera for OCTCameraChoice: its side, and whether it stands upright. No
/// camera is opened.
final class MadeUpChoiceCamera: NSObject, OCTCameraChoiceCandidate {
    let position: AVCaptureDevice.Position
    let octStandsUpright: Bool

    init(_ position: AVCaptureDevice.Position, upright: Bool = false) {
        self.position = position
        octStandsUpright = upright
        super.init()
    }
}

/// KHANDAQ (task 55, 29.12.2026): a made-up format for OCTCameraShape: its size, the shapes it switches to, whether it
/// takes 30 frames a second and whether it gives 8 bits 4:2:0.
final class MadeUpShapeFormat: NSObject, OCTCameraShapeFormat {
    let octDimensions: CMVideoDimensions
    let octRatios: [String]
    let octTakes30: Bool
    let octEightBit: Bool

    init(_ width: Int32, _ height: Int32, ratios: [String] = [], takes30: Bool = true, eightBit: Bool = true) {
        octDimensions = CMVideoDimensions(width: width, height: height)
        octRatios = ratios
        octTakes30 = takes30
        octEightBit = eightBit
        super.init()
    }
}

/// KHANDAQ (task 55, 29.12.2026): a made-up camera for OCTCameraShape: its side, whether it stands upright, its
/// formats, the one in use and the shape of its pictures, the presets it gives, and every step asked of it, in order.
/// No camera is opened.
final class MadeUpShapeCamera: NSObject, OCTCameraShapeTarget {
    let position: AVCaptureDevice.Position
    let octStandsUpright: Bool
    let octFormats: [OCTCameraShapeFormat]
    var octActiveFormat: OCTCameraShapeFormat?
    var octRatioNow: String?
    /// Whether it can be locked for its configuration.
    var locks = true
    /// Its name in the steps of a made-up session.
    let name: String
    /// The presets it gives besides High, which every camera gives.
    let presets: [String]
    /// Whether it opens: a made-up session adds it only where it does.
    var opens = true
    /// What was asked of it, in order: "lock", "use" and the size of a format, "switch to" and a shape, "unlock".
    private(set) var steps: [String] = []

    init(_ position: AVCaptureDevice.Position = .front, name: String = "camera", upright: Bool = true,
         formats: [OCTCameraShapeFormat], presets: [String] = []) {
        self.position = position
        self.name = name
        octStandsUpright = upright
        octFormats = formats
        self.presets = presets
        super.init()
    }

    /// Whether it gives `preset`: High, and the presets it lists.
    func gives(_ preset: String) -> Bool {
        return preset == AVCaptureSession.Preset.high.rawValue || presets.contains(preset)
    }

    func lockForConfiguration() throws {
        steps.append("lock")
        if !locks {
            throw NSError(domain: "MadeUpShapeCamera", code: 1, userInfo: nil)
        }
    }

    func unlockForConfiguration() {
        steps.append("unlock")
    }

    /// As the system does: a format set takes the first of its shapes (dynamicAspectRatio).
    func octUse(_ format: OCTCameraShapeFormat) {
        steps.append("use \(format.octDimensions.width)x\(format.octDimensions.height)")
        octActiveFormat = format
        octRatioNow = format.octRatios.first
    }

    func octSwitch(toRatio ratio: String, done: @escaping (Error?) -> Void) {
        steps.append("switch to " + ratio)
        octRatioNow = ratio
        done(nil)
    }
}

/// KHANDAQ (task 55, 29.12.2026): a made-up capture session for OCTCameraShape: the cameras it holds, its preset, and
/// every step asked of it, in order. As the system's: a camera is added where it opens and gives the session's preset;
/// a preset can be set where every camera held gives it. No camera is opened.
final class MadeUpShapeSession: NSObject, OCTCameraShapeSession {
    private(set) var octPreset: String
    private(set) var held: [MadeUpShapeCamera]
    /// What was asked of it, in order: "can" and "preset" with a preset's name, "add" and "remove" with a camera's.
    private(set) var steps: [String] = []

    init(preset: String = AVCaptureSession.Preset.high.rawValue, holding: [MadeUpShapeCamera] = []) {
        octPreset = preset
        held = holding
        super.init()
    }

    func octCanSet(_ preset: String) -> Bool {
        steps.append("can " + MadeUpShapeSession.name(of: preset))
        return held.allSatisfy { $0.gives(preset) }
    }

    func octSet(_ preset: String) {
        steps.append("preset " + MadeUpShapeSession.name(of: preset))
        octPreset = preset
    }

    func octAdd(_ camera: OCTCameraShapeTarget) -> Bool {
        guard let camera = camera as? MadeUpShapeCamera else {
            return false
        }
        steps.append("add " + camera.name)
        guard camera.opens, camera.gives(octPreset) else {
            return false
        }
        held.append(camera)
        return true
    }

    func octRemove(_ camera: OCTCameraShapeTarget) {
        guard let camera = camera as? MadeUpShapeCamera else {
            return
        }
        steps.append("remove " + camera.name)
        held = held.filter { $0 !== camera }
    }

    /// The short name of a preset in the steps: "High", "640x480", "1280x720", "InputPriority".
    static func name(of preset: String) -> String {
        let names: [AVCaptureSession.Preset: String] = [.high: "High", .vga640x480: "640x480",
                                                        .hd1280x720: "1280x720", .hd1920x1080: "1920x1080",
                                                        .inputPriority: "InputPriority"]
        return names[AVCaptureSession.Preset(rawValue: preset)] ?? preset
    }
}
