// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import UIKit
@testable import Antidote

/// KHANDAQ (task 26): the pictures and the sound of a circle made by the test, in place of the camera and the microphone
/// (VideoMessageRecorder.makeSource): never a person, never a device of the machine. Portrait pictures of 480 by 640, as
/// the camera's connection turns them: a green band above and below the centre square (what the square cut leaves out),
/// in the square a red quarter at its top start corner and blue elsewhere, with a white bar that moves; a tone of 440 Hz
/// at 48 kHz in one channel. Each picture is dated i/30 s and its sound with it.
///
/// Not live (the default): it gives everything as fast as the writer takes it, so a minute takes seconds; live, it keeps
/// the pace of a camera, for the pictures of the screen.
final class SyntheticVideoMessageSource: VideoMessageSource {
    static let width = 480
    static let height = 640
    static let band = 80

    let previewLayer = CALayer()
    let isLive: Bool
    let soundSampleRate: Double = 48_000
    /// How long it gives pictures and sound.
    let seconds: Double
    /// Pictures with a square of noise, which no encoder makes small: for the encode once more over the cap.
    let noise: Bool
    /// KHANDAQ (task 43): whether its pictures are the front camera's, which the live circle shows mirrored (the camera
    /// starts with it); the back camera's when false.
    var front = true
    /// Every picture and its sound were given, or it was stopped first; on the main queue.
    var onDone: (() -> Void)?
    private let lock = NSLock()
    private var running = false
    private(set) var switches = 0
    private var stoppedFlag = false

    var stopped: Bool {
        lock.lock()
        defer {
            lock.unlock()
        }
        return stoppedFlag
    }

    init(seconds: Double, live: Bool = false, noise: Bool = false) {
        self.seconds = seconds
        self.isLive = live
        self.noise = noise
        previewLayer.contentsGravity = kCAGravityResizeAspectFill
        previewLayer.masksToBounds = true
    }

    func start(on queue: DispatchQueue, picture: @escaping (CVPixelBuffer, CMTime, Int, Bool) -> Void,
               sound: @escaping (CMSampleBuffer) -> Void, failed: @escaping () -> Void) {
        lock.lock()
        running = true
        lock.unlock()
        let count = Int(seconds * 30)
        let live = isLive
        let mirroredLive = front
        DispatchQueue(label: "khandaq.test.videomessage.source").async { [weak self] in
            // Live, each picture at its time on the clock, as a camera gives them: index/30 s from the start.
            let start = Date()
            for index in 0..<count {
                guard let self = self, self.isRunning else {
                    break
                }
                let time = CMTime(value: CMTimeValue(index), timescale: 30)
                guard let buffer = SyntheticVideoMessageSource.picture(index: index, noise: self.noise),
                      let tone = SyntheticVideoMessageSource.tone(index: index, rate: self.soundSampleRate) else {
                    break
                }
                queue.sync {
                    // Upright already: no turn.
                    picture(buffer, time, 0, mirroredLive)
                    sound(tone)
                }
                if live {
                    if index % 6 == 0, let image = SyntheticVideoMessageSource.image(of: buffer) {
                        DispatchQueue.main.async {
                            self.previewLayer.contents = image
                        }
                    }
                    let next = start.addingTimeInterval(Double(index + 1) / 30)
                    let wait = next.timeIntervalSinceNow
                    if wait > 0 {
                        Thread.sleep(forTimeInterval: wait)
                    }
                }
            }
            DispatchQueue.main.async {
                self?.onDone?()
            }
        }
    }

    private var isRunning: Bool {
        lock.lock()
        defer {
            lock.unlock()
        }
        return running
    }

    func switchCamera() {
        switches += 1
    }

    func stop() {
        lock.lock()
        running = false
        stoppedFlag = true
        lock.unlock()
    }

    /// The still part of every picture, BGRA rows of `width` pixels: the bands, the red quarter, the blue.
    private static let template: [UInt8] = {
        var bytes = [UInt8](repeating: 255, count: width * height * 4)
        for y in 0..<height {
            for x in 0..<width {
                // BGRA: blue by default, red in the top start quarter of the square, green in the bands.
                var colour: (UInt8, UInt8, UInt8) = (220, 60, 30)
                if y < band || y >= height - band {
                    colour = (40, 200, 40)
                }
                else if x < width / 2 && y < band + width / 2 {
                    colour = (30, 30, 220)
                }
                let offset = (y * width + x) * 4
                bytes[offset] = colour.0
                bytes[offset + 1] = colour.1
                bytes[offset + 2] = colour.2
            }
        }
        return bytes
    }()

    /// Picture `index`: the still part, a white bar that moves along the lower half of the square, and with `noise` a
    /// square of noise of 240 in the middle, new in every picture.
    static func picture(index: Int, noise: Bool) -> CVPixelBuffer? {
        var made: CVPixelBuffer?
        let attributes = [kCVPixelBufferIOSurfacePropertiesKey as String: [:] as [String: Any]] as CFDictionary
        guard CVPixelBufferCreate(nil, width, height, kCVPixelFormatType_32BGRA, attributes, &made) == kCVReturnSuccess,
              let buffer = made else {
            return nil
        }
        CVPixelBufferLockBaseAddress(buffer, [])
        defer {
            CVPixelBufferUnlockBaseAddress(buffer, [])
        }
        guard let base = CVPixelBufferGetBaseAddress(buffer) else {
            return nil
        }
        let row = CVPixelBufferGetBytesPerRow(buffer)
        let pixels = base.assumingMemoryBound(to: UInt8.self)
        template.withUnsafeBufferPointer { still in
            guard let from = still.baseAddress else {
                return
            }
            for y in 0..<height {
                memcpy(pixels + y * row, from + y * width * 4, width * 4)
            }
        }
        let bar = (index * 8) % width
        let barTop = band + width / 2 + 40
        for y in barTop..<(barTop + 40) {
            for x in max(0, bar - 24)..<min(width, bar + 24) {
                memset(pixels + y * row + x * 4, 250, 3)
            }
        }
        if noise {
            let side = 240
            let top = (height - side) / 2, left = (width - side) / 2
            for y in top..<(top + side) {
                arc4random_buf(pixels + y * row + left * 4, side * 4)
            }
        }
        return buffer
    }

    /// 1/30 s of the tone, from `index`/30 s.
    static func tone(index: Int, rate: Double) -> CMSampleBuffer? {
        let frames = Int(rate / 30)
        var samples = [Int16](repeating: 0, count: frames)
        for i in 0..<frames {
            let t = Double(index * frames + i) / rate
            samples[i] = Int16(sin(2 * Double.pi * 440 * t) * 6_000)
        }
        var description = AudioStreamBasicDescription(mSampleRate: rate, mFormatID: kAudioFormatLinearPCM,
                                                      mFormatFlags: kAudioFormatFlagIsSignedInteger | kAudioFormatFlagIsPacked,
                                                      mBytesPerPacket: 2, mFramesPerPacket: 1, mBytesPerFrame: 2,
                                                      mChannelsPerFrame: 1, mBitsPerChannel: 16, mReserved: 0)
        var format: CMAudioFormatDescription?
        guard CMAudioFormatDescriptionCreate(kCFAllocatorDefault, &description, 0, nil, 0, nil, nil, &format) == noErr,
              let audioFormat = format else {
            return nil
        }
        let bytes = frames * 2
        var block: CMBlockBuffer?
        guard CMBlockBufferCreateWithMemoryBlock(kCFAllocatorDefault, nil, bytes, kCFAllocatorDefault, nil, 0, bytes, 0,
                                                 &block) == kCMBlockBufferNoErr,
              let data = block else {
            return nil
        }
        let copied = samples.withUnsafeBytes { raw -> OSStatus in
            guard let address = raw.baseAddress else {
                return -1
            }
            return CMBlockBufferReplaceDataBytes(address, data, 0, bytes)
        }
        guard copied == kCMBlockBufferNoErr else {
            return nil
        }
        var sample: CMSampleBuffer?
        let time = CMTime(value: CMTimeValue(index), timescale: 30)
        guard CMAudioSampleBufferCreateReadyWithPacketDescriptions(kCFAllocatorDefault, data, audioFormat, frames, time, nil,
                                                                   &sample) == noErr else {
            return nil
        }
        return sample
    }

    private static let context = CIContext()

    static func image(of buffer: CVPixelBuffer) -> CGImage? {
        let image = CIImage(cvPixelBuffer: buffer)
        return context.createCGImage(image, from: image.extent)
    }
}

/// KHANDAQ (APP-10, 16.12.2026): frames the test gives one by one (tick), in place of the screen's (CircleFrames).
final class TestCircleFrames: CircleFrameSource {
    /// Every source made since the test put this one in (use()).
    static var made: [TestCircleFrames] = []
    private var frame: (() -> Void)?

    var running: Bool {
        return frame != nil
    }

    /// CircleFrames takes its frames from new sources of this kind until restore().
    static func use() {
        made.removeAll()
        CircleFrames.makeSource = {
            let source = TestCircleFrames()
            TestCircleFrames.made.append(source)
            return source
        }
    }

    static func restore() {
        made.removeAll()
        CircleFrames.makeSource = { DisplayLinkFrames() }
    }

    func start(_ frame: @escaping () -> Void) {
        self.frame = frame
    }

    func stop() {
        frame = nil
    }

    /// One frame of the screen.
    func tick() {
        frame?()
    }
}
