// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import CoreTelephony
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): Camera quality of Settings > Calls, HD by default or Full HD,
 and what each means on iOS, as on Android (CameraQualityTest): the sizes the camera of a call is asked for, the most a
 call's video climbs to, and the box a video recorded here is fitted into. Full HD where the camera of calls cannot give
 1920 by 1080 is HD; whether it can is asked of the camera's device alone, with no question to the person. objcTox reads
 the standard defaults, whose key the tests set and put back.
 */
final class CameraQualityTests: XCTestCase {
    static let cameraQuality = "local_pod_repo/objcTox/Classes/Private/Manager/OCTCameraQuality.m"

    private let suiteName = "khandaq.tests.camera-quality"
    private var suite: UserDefaults!
    private var kept: Any?

    override func setUp() {
        super.setUp()
        UserDefaults().removePersistentDomain(forName: suiteName)
        suite = UserDefaults(suiteName: suiteName)
        kept = UserDefaults.standard.object(forKey: AirCallsController.callVideoResolutionKey)
        UserDefaults.standard.removeObject(forKey: AirCallsController.callVideoResolutionKey)
    }

    override func tearDown() {
        if let kept = kept {
            UserDefaults.standard.set(kept, forKey: AirCallsController.callVideoResolutionKey)
        }
        else {
            UserDefaults.standard.removeObject(forKey: AirCallsController.callVideoResolutionKey)
        }
        UserDefaults().removePersistentDomain(forName: suiteName)
        super.tearDown()
    }

    func testAKeptValueReadsAsHdUnlessItIsFullHd() {
        XCTAssertEqual(OCTCameraQuality.defaultsKey, "KhandaqCallVideoResolution")
        XCTAssertEqual(OCTCameraQuality.defaultsKey, AirCallsController.callVideoResolutionKey)
        XCTAssertEqual(OCTCameraQualityChoice.hd.rawValue, 1)
        XCTAssertEqual(OCTCameraQualityChoice.fullHD.rawValue, 2)
        XCTAssertEqual(OCTCameraQuality.value(for: .hd), "hd")
        XCTAssertEqual(OCTCameraQuality.value(for: .fullHD), "fullhd")
        XCTAssertEqual(OCTCameraQuality.choice(forValue: "fullhd"), .fullHD)
        // Standard (640 by 480) is gone: a kept one is HD, as is anything else.
        for value in ["hd", "standard", "", "FullHD", "2", "1080"] {
            XCTAssertEqual(OCTCameraQuality.choice(forValue: value), .hd, value)
        }
        XCTAssertEqual(OCTCameraQuality.choice(forValue: nil), .hd)
        XCTAssertEqual(OCTCameraQuality.choice(in: suite), .hd, "HD by default")
        suite.set("fullhd", forKey: OCTCameraQuality.defaultsKey)
        XCTAssertEqual(OCTCameraQuality.choice(in: suite), .fullHD)
        suite.set("standard", forKey: OCTCameraQuality.defaultsKey)
        XCTAssertEqual(OCTCameraQuality.choice(in: suite), .hd)
    }

    func testFullHdTheCameraCannotGiveIsHd() {
        XCTAssertEqual(OCTCameraQuality.effective(.fullHD, fullHdAvailable: true), .fullHD)
        XCTAssertEqual(OCTCameraQuality.effective(.fullHD, fullHdAvailable: false), .hd)
        XCTAssertEqual(OCTCameraQuality.effective(.hd, fullHdAvailable: true), .hd)
        XCTAssertEqual(OCTCameraQuality.effective(.hd, fullHdAvailable: false), .hd)
        // The camera of calls is the front one where there is one, else the first at the back.
        let yes = NSNumber(value: true)
        let no = NSNumber(value: false)
        XCTAssertTrue(OCTCameraQuality.fullHdAvailable(front: yes, back: no))
        XCTAssertFalse(OCTCameraQuality.fullHdAvailable(front: no, back: yes))
        XCTAssertTrue(OCTCameraQuality.fullHdAvailable(front: nil, back: yes))
        XCTAssertFalse(OCTCameraQuality.fullHdAvailable(front: nil, back: no))
        XCTAssertFalse(OCTCameraQuality.fullHdAvailable(front: nil, back: nil))
    }

    /// The simulator has no camera: Full HD is not available there, and a Full HD kept acts as HD.
    func testWithoutACameraFullHdIsNotAvailable() {
        #if targetEnvironment(simulator)
        XCTAssertFalse(OCTCameraQuality.fullHdAvailable())
        UserDefaults.standard.set("fullhd", forKey: OCTCameraQuality.defaultsKey)
        XCTAssertEqual(OCTCameraQuality.effective(), .hd)
        XCTAssertEqual(OCTVideoEngine.capturePresetsInOrder(), OCTCameraQuality.capturePresets(for: .hd))
        #endif
    }

    func testACallClimbsTo2000ForHdAnd4000ForFullHd() {
        XCTAssertEqual(OCTCameraQuality.ceilingKbps(for: .hd), 2000)
        XCTAssertEqual(OCTCameraQuality.ceilingKbps(for: .fullHD), 4000)
        XCTAssertEqual(Int(OCTVideoBitRateAdapter.forCalls().ceilingBitRate), 2000, "HD's until a call says otherwise")
        // The mobile ceilings stay under both, Wi-Fi's over both.
        XCTAssertLessThan(OCTCallNetwork.cellularCeilingKbps, OCTCameraQuality.ceilingKbps(for: .hd))
        XCTAssertGreaterThan(OCTCallNetwork.wifiCeilingKbps, OCTCameraQuality.ceilingKbps(for: .fullHD))
    }

    func testTheCameraOfACallIsAskedForTheSizesOfTheChoice() {
        XCTAssertEqual(OCTCameraQuality.capturePresets(for: .fullHD),
                       [AVCaptureSession.Preset.hd1920x1080.rawValue, AVCaptureSession.Preset.hd1280x720.rawValue,
                        AVCaptureSession.Preset.vga640x480.rawValue])
        XCTAssertEqual(OCTCameraQuality.capturePresets(for: .hd),
                       [AVCaptureSession.Preset.hd1280x720.rawValue, AVCaptureSession.Preset.vga640x480.rawValue])
        XCTAssertEqual(OCTVideoEngine.capturePresetsInOrder(), OCTCameraQuality.capturePresets(for: .hd),
                       "HD by default")
    }

    func testAVideoRecordedHereFitsTheBoxOfItsQuality() {
        XCTAssertEqual(OCTCameraQuality.videoBox(for: .hd), CGSize(width: 1280, height: 720))
        XCTAssertEqual(OCTCameraQuality.videoBox(for: .fullHD), CGSize(width: 1920, height: 1080))
    }

    /// Whether Full HD is available is asked of the camera's device alone: no capture session, no permission, no
    /// question to the person, here or in Settings.
    func testAskingWhetherFullHdIsAvailableAsksThePersonNothing() throws {
        let before = AVCaptureDevice.authorizationStatus(for: AVMediaType.video)
        _ = OCTCameraQuality.fullHdAvailable()
        _ = OCTCameraQuality.effective()
        XCTAssertEqual(AVCaptureDevice.authorizationStatus(for: AVMediaType.video), before)

        let text = try ForumTopicWiringTests.source(Self.cameraQuality)
        let asked = try XCTUnwrap(ForumTopicWiringTests.methods(of: text)["fullHdAvailable"], "no fullHdAvailable")
        // Task 55 (29.12.2026): the camera of calls at each side, as a call takes it (OCTCameraChoice), and Full HD of
        // it as a call takes it (OCTCameraShape: of the front camera that stands upright, a square of 1920 with 9x16).
        try ForumTopicWiringTests.assertInOrder(asked, [
            "dispatch_once(",
            "#if TARGET_OS_SIMULATOR",
            "[OCTCameraChoice cameraAtPosition:AVCaptureDevicePositionFront]",
            "[OCTCameraChoice cameraAtPosition:AVCaptureDevicePositionBack]",
            "[self callTakesFullHdOfCamera:frontCamera]",
            "[self callTakesFullHdOfCamera:backCamera]",
            "[self fullHdAvailableWithFront:front back:back]",
        ])
        let byCamera = try XCTUnwrap(ForumTopicWiringTests.methods(of: text)["callTakesFullHdOfCamera:"],
                                     "no callTakesFullHdOfCamera:")
        try ForumTopicWiringTests.assertInOrder(byCamera, [
            "[camera supportsAVCaptureSessionPreset:AVCaptureSessionPreset1920x1080]",
            "[OCTCameraShape fullHdOfCamera:camera preset:preset]",
        ])
        let choice = try ForumTopicWiringTests.source(CameraChoiceTests.choice)
        for never in ["requestAccessForMediaType", "authorizationStatusForMediaType", "AVCaptureDeviceInput",
                      "AVCaptureSession alloc", "AVCaptureSession new", "startRunning", "lockForConfiguration"] {
            XCTAssertFalse(text.contains(never), never)
            XCTAssertFalse(choice.contains(never), "OCTCameraChoice: " + never)
        }
        let settings = try ForumTopicWiringTests.source("Antidote/AirSettingsScreens.swift")
        let calls = try XCTUnwrap(Self.callsController(in: settings), "no AirCallsController")
        XCTAssertTrue(calls.contains("var fullHdAvailable: () -> Bool = { OCTCameraQuality.fullHdAvailable() }"))
        for never in ["MediaPermission", "requestAccess", "AVCaptureSession", "AVCaptureDevice"] {
            XCTAssertFalse(calls.contains(never), never)
        }
    }

    /// The text of AirCallsController, from its declaration to the brace that closes it.
    static func callsController(in settings: String) -> String? {
        guard let start = settings.range(of: "final class AirCallsController"),
              let end = settings.range(of: "\n}\n", range: start.upperBound..<settings.endIndex) else {
            return nil
        }
        return String(settings[start.lowerBound..<end.upperBound])
    }
}

/**
 KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): the most a call's video climbs to on the network the phone is
 on, as on Android: Wi-Fi, a wire and a network the phone does not name 5000 kbit/s (no Camera quality reaches it), a
 mobile network 1000, a slow mobile link 400. The path is the path monitor's and the radio Core Telephony's, neither of
 which asks the person anything.
 */
final class CallNetworkTests: XCTestCase {
    static let network = "local_pod_repo/objcTox/Classes/Private/Manager/Video/OCTCallNetwork.m"

    func testWifiAWireAndAnUnnamedNetworkTakeTheCeilingOfWifi() {
        XCTAssertEqual(OCTCallNetwork.wifiCeilingKbps, 5000)
        XCTAssertEqual(OCTCallNetwork.ceilingKbps(cellular: false, radio: nil), 5000)
        XCTAssertEqual(OCTCallNetwork.ceilingKbps(cellular: false, radio: CTRadioAccessTechnologyEdge), 5000)
    }

    func testAMobileNetworkTakes1000AndASlowMobileLink400() {
        XCTAssertEqual(OCTCallNetwork.cellularCeilingKbps, 1000)
        XCTAssertEqual(OCTCallNetwork.slowCellularCeilingKbps, 400)
        // The radios Android's own estimate puts under 1500 kbit/s.
        for radio in [CTRadioAccessTechnologyGPRS, CTRadioAccessTechnologyEdge, CTRadioAccessTechnologyWCDMA,
                      CTRadioAccessTechnologyCDMA1x, CTRadioAccessTechnologyCDMAEVDORev0,
                      CTRadioAccessTechnologyCDMAEVDORevA, CTRadioAccessTechnologyeHRPD] {
            XCTAssertEqual(OCTCallNetwork.ceilingKbps(cellular: true, radio: radio), 400, radio)
        }
        for radio in [CTRadioAccessTechnologyHSDPA, CTRadioAccessTechnologyHSUPA, CTRadioAccessTechnologyCDMAEVDORevB,
                      CTRadioAccessTechnologyLTE, CTRadioAccessTechnologyNRNSA, CTRadioAccessTechnologyNR] {
            XCTAssertEqual(OCTCallNetwork.ceilingKbps(cellular: true, radio: radio), 1000, radio)
        }
        // A radio not told, or one not known yet, is a mobile network as such.
        XCTAssertEqual(OCTCallNetwork.ceilingKbps(cellular: true, radio: nil), 1000)
        XCTAssertEqual(OCTCallNetwork.ceilingKbps(cellular: true, radio: "CTRadioAccessTechnologyNext"), 1000)
    }

    func testThePathIsFollowedWithoutAQuestion() throws {
        let network = OCTCallNetwork()
        XCTAssertTrue([5000, 1000, 400].contains(network.ceilingKbps()), "\(network.ceilingKbps())")
        network.stop()
        let text = try ForumTopicWiringTests.source(Self.network)
        try ForumTopicWiringTests.assertInOrder(text, [
            "nw_path_monitor_create()",
            "nw_path_uses_interface_type(path, nw_interface_type_cellular)",
            "nw_path_monitor_start(",
        ])
        XCTAssertTrue(text.contains(".serviceCurrentRadioAccessTechnology"))
        XCTAssertTrue(text.contains(".dataServiceIdentifier"))
    }
}

/**
 KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): where the call's video takes Camera quality, the network and
 the ladder, by the code (no camera on the simulator): the camera is asked for the sizes of the choice as it starts, the
 rate climbs to the lower of the two ceilings, and every frame goes at the size the ladder gives by the rate set on
 toxav, the time of its send told back to the ladder.
 */
final class CallVideoWiringTests: XCTestCase {
    private static let engine = "local_pod_repo/objcTox/Classes/Private/Manager/Video/OCTVideoEngine.m"
    private static let calls = "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerCallsImpl.m"

    private func body(_ selector: String, of methods: [String: String]) throws -> String {
        return try XCTUnwrap(methods[selector], "no method \(selector)")
    }

    func testTheCameraIsAskedForTheSizesOfCameraQualityAsItStarts() throws {
        let text = try ForumTopicWiringTests.source(Self.engine)
        let methods = ForumTopicWiringTests.methods(of: text)
        XCTAssertTrue(try body("capturePresetsInOrder", of: methods)
            .contains("[OCTCameraQuality capturePresetsForChoice:[OCTCameraQuality effectiveChoice]]"))
        XCTAssertNil(methods["capturePresetsInOrderForHD:"], "Standard went")
        XCTAssertFalse(text.contains("KhandaqCallVideoResolution"), "the key is OCTCameraQuality's")
        // Task 55 (29.12.2026): the square and the tall shape of the front camera that stands upright, else the sizes
        // of Camera quality (CameraShapeWiringTests).
        try ForumTopicWiringTests.assertInOrder(try body("startSendingVideo", of: methods), [
            "[self allowCameraWhileMultitasking];",
            "[self applyCaptureFormatForDevice:[self cameraInUse]];",
            "[self.captureSession startRunning];",
        ])
    }

    func testEveryFrameGoesAtTheSizeTheLadderGivesByTheRateSet() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.engine))
        let captured = try body("captureOutput:didOutputSampleBuffer:fromConnection:", of: methods)
        try ForumTopicWiringTests.assertInOrder(captured, [
            "[OCTVideoEngine copyPixelBuffer:imageBuffer turnedBy:turn];",
            "CVPixelBufferLockBaseAddress(imageBuffer, kCVPixelBufferLock_ReadOnly);",
            "[self.videoLadder shortSideForFrameShortSide:(NSInteger)MIN(frameWidth, frameHeight)",
            "kbps:self.sendBitRate",
            "[OCTCallVideoLadder sizeForWidth:(NSInteger)frameWidth",
            "[self.yuvScale scaleY:",
            "CVPixelBufferUnlockBaseAddress(imageBuffer, kCVPixelBufferLock_ReadOnly);",
            "[self.toxav sendVideoFrametoFriend:self.friendNumber",
            "width:(OCTToxAVVideoWidth)sentWidth",
            "height:(OCTToxAVVideoHeight)sentHeight",
            "[self.videoLadder encoded:",
        ])
        XCTAssertTrue(try body("resetVideoLadder", of: methods).contains("[self.videoLadder reset];"))
    }

    func testTheRateClimbsToTheLowerOfCameraQualitysCeilingAndTheNetworks() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.calls))
        XCTAssertTrue(try body("initWithTox:", of: methods).contains("_callNetwork = [OCTCallNetwork new];"))
        XCTAssertTrue(try body("dealloc", of: methods).contains("[_callNetwork stop];"))
        // The ladder starts afresh with each call, before its video.
        try ForumTopicWiringTests.assertInOrder(try body("startEnginesAndTimer:forCall:", of: methods), [
            "[self.videoEngine resetVideoLadder];",
            "if (call.videoIsEnabled) {",
            "[self.videoEngine startSendingVideo];",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("startVideoBitRateAdaptationForFriend:", of: methods), [
            "const OCTCameraQualityChoice quality = [OCTCameraQuality effectiveChoice];",
            "self.videoQualityCeiling = (OCTToxAVVideoBitRate)[OCTCameraQuality ceilingKbpsForChoice:quality];",
            "[self.videoBitRateAdapter takeCeiling:[self videoCeilingNow] at:now];",
            "[self.videoBitRateAdapter restartAt:now];",
            "[self applyAdaptedVideoBitRate];",
            "[strongSelf.videoBitRateAdapter takeCeiling:[strongSelf videoCeilingNow] at:tick];",
            "[strongSelf.videoBitRateAdapter tickAt:tick];",
            "[strongSelf applyAdaptedVideoBitRate];",
        ])
        XCTAssertTrue(try body("videoCeilingNow", of: methods)
            .contains("MIN((NSInteger)self.videoQualityCeiling, [self.callNetwork ceilingKbps])"))
        try ForumTopicWiringTests.assertInOrder(try body("applyAdaptedVideoBitRate", of: methods), [
            "[self.toxAV setVideoBitRate:bitRate",
            "self.videoEngine.sendBitRate = bitRate;",
        ])
    }
}
