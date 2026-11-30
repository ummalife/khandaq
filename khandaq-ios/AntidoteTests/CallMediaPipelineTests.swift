// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/**
 KHANDAQ (calls, 30.11): toxav asked for an iteration interval of 0 whenever two video frames completed in one
 tox_iterate batch, the GCD timer of OCTToxAV then fired about 100 000 times a second, and each fire took the lock
 that toxav_audio_send_frame and toxav_video_send_frame only trylock: about half of the outgoing frames of a video
 call were given up, and only the verbose log said so.
 */
class ToxAVTimerFloorTests: XCTestCase {
    func testAnIntervalOfZeroArmsTheTimerAt5ms() {
        XCTAssertEqual(OCTToxAV.timerInterval(forIterationInterval: 0), 5)
    }

    func testAnIntervalUnder5msArmsTheTimerAt5ms() {
        for interval: UInt32 in 1...4 {
            XCTAssertEqual(OCTToxAV.timerInterval(forIterationInterval: interval), 5, "toxav asked for \(interval) ms")
        }
    }

    func testLongerIntervalsAreTheOnesToxavAsksFor() {
        XCTAssertEqual(OCTToxAV.timerInterval(forIterationInterval: 5), 5)
        XCTAssertEqual(OCTToxAV.timerInterval(forIterationInterval: 14), 14)
        XCTAssertEqual(OCTToxAV.timerInterval(forIterationInterval: 200), 200, "the interval of no call")
    }
}

class ToxAVBusyRetryTests: XCTestCase {
    func testAFrameToxavWasBusyForIsTriedAgainUntilToxavTakesIt() {
        var calls = 0
        let attempts = OCTToxAV.attemptWhileBusy({
            calls += 1
            return calls < 3
        }, maxAttempts: 4, pauseMicroseconds: 0)

        XCTAssertEqual(calls, 3, "busy twice, then taken")
        XCTAssertEqual(attempts, 3)
    }

    func testAFrameToxavTakesAtOnceIsTriedOnce() {
        var calls = 0
        let attempts = OCTToxAV.attemptWhileBusy({
            calls += 1
            return false
        }, maxAttempts: 4, pauseMicroseconds: 0)

        XCTAssertEqual(calls, 1)
        XCTAssertEqual(attempts, 1)
    }

    func testTheTriesStopAtTheLimit() {
        var calls = 0
        let attempts = OCTToxAV.attemptWhileBusy({
            calls += 1
            return true
        }, maxAttempts: 4, pauseMicroseconds: 0)

        XCTAssertEqual(calls, 4)
        XCTAssertEqual(attempts, 4)
    }

    func testTheTriesWaitBetweenThemButNotAfterTheLast() {
        var calls = 0
        let start = Date()
        _ = OCTToxAV.attemptWhileBusy({
            calls += 1
            return true
        }, maxAttempts: 3, pauseMicroseconds: 20_000)
        let elapsed = Date().timeIntervalSince(start)

        XCTAssertEqual(calls, 3)
        XCTAssertGreaterThanOrEqual(elapsed, 0.040, "two pauses of 20 ms between three tries")
    }
}

class CallMediaStatsTests: XCTestCase {
    func testThereIsNoReportBeforeAPeriodHasPassed() {
        let stats = OCTCallMediaStats(reportPeriod: 10)
        XCTAssertNil(stats.takeReport(at: 100, droppedFrames: nil), "the first call starts the period")
        stats.add(50, to: .audioSent)
        XCTAssertNil(stats.takeReport(at: 109.9, droppedFrames: nil))
        XCTAssertEqual(stats.valueOf(.audioSent), 50, "the counters wait for the report")
    }

    func testTheReportSaysWhatBecameOfTheFramesAndCountsTheDroppedOnes() {
        let stats = OCTCallMediaStats(reportPeriod: 10)
        _ = stats.takeReport(at: 100, droppedFrames: nil)
        stats.add(497, to: .audioSent)
        stats.add(3, to: .audioSentAfterBusy)
        stats.add(2, to: .audioDroppedBusy)
        stats.add(1, to: .audioFailed)
        stats.add(290, to: .videoSent)
        stats.add(4, to: .videoDroppedBusy)
        stats.add(2000, to: .toxAVIterations)

        var dropped: UInt32 = 0
        let report = stats.takeReport(at: 110, droppedFrames: &dropped)

        XCTAssertNotNil(report)
        XCTAssertEqual(dropped, 6, "2 audio and 4 video frames given up")
        XCTAssertTrue(report?.contains("over 10 s") ?? false, report ?? "")
        XCTAssertTrue(report?.contains("audio sent 497 (after busy 3), dropped busy 2, failed 1") ?? false, report ?? "")
        XCTAssertTrue(report?.contains("video sent 290 (after busy 0), dropped busy 4, failed 0") ?? false, report ?? "")
        XCTAssertTrue(report?.contains("toxav iterations 2000") ?? false, report ?? "")
    }

    func testTheCountersStartFromZeroAfterAReport() {
        let stats = OCTCallMediaStats(reportPeriod: 10)
        _ = stats.takeReport(at: 0, droppedFrames: nil)
        stats.add(5, to: .videoSent)
        XCTAssertNotNil(stats.takeReport(at: 10, droppedFrames: nil))

        XCTAssertEqual(stats.valueOf(.videoSent), 0)
        stats.add(7, to: .videoSent)
        XCTAssertNil(stats.takeReport(at: 15, droppedFrames: nil), "the next period started at the report")
        let report = stats.takeReport(at: 20, droppedFrames: nil)
        XCTAssertTrue(report?.contains("video sent 7 ") ?? false, report ?? "")
    }

    func testAPeriodWithoutAnyFrameMakesNoReport() {
        let stats = OCTCallMediaStats(reportPeriod: 10)
        _ = stats.takeReport(at: 0, droppedFrames: nil)
        stats.add(50, to: .toxAVIterations)

        var dropped: UInt32 = 9
        XCTAssertNil(stats.takeReport(at: 10, droppedFrames: &dropped), "no call: the log stays quiet")
        XCTAssertEqual(dropped, 0)
    }

    func testCountersAddUpFromManyThreads() {
        let stats = OCTCallMediaStats(reportPeriod: 10)
        DispatchQueue.concurrentPerform(iterations: 8) { _ in
            for _ in 0..<1000 {
                stats.add(1, to: .audioSent)
            }
        }
        XCTAssertEqual(stats.valueOf(.audioSent), 8000)
    }
}

/**
 KHANDAQ (calls, 30.11): the VPIO input callback encoded Opus and sent the packet itself, waiting on toxav's and
 tox_iterate's locks on the real-time thread of the audio unit. Now it only pushes the samples; a serial queue cuts
 20 ms chunks, sends them, waits for a busy toxav, and never keeps more than 200 ms.
 */
class CallAudioSenderTests: XCTestCase {
    /// What a send block saw, filled on the sender's queue.
    private final class SentLog {
        private let lock = NSLock()
        private var chunks: [[Int16]] = []
        private var mainThread: [Bool] = []

        func record(_ pcm: UnsafePointer<Int16>, _ frames: Int32) {
            let chunk = Array(UnsafeBufferPointer(start: pcm, count: Int(frames)))
            lock.lock()
            chunks.append(chunk)
            mainThread.append(Thread.isMainThread)
            lock.unlock()
        }

        var all: [[Int16]] {
            lock.lock()
            defer { lock.unlock() }
            return chunks
        }

        var sentOnMainThread: [Bool] {
            lock.lock()
            defer { lock.unlock() }
            return mainThread
        }
    }

    private func push(_ sender: OCTCallAudioSender, _ samples: [Int16]) {
        samples.withUnsafeBufferPointer { buffer in
            sender.pushPCM(buffer.baseAddress!, frames: UInt32(buffer.count))
        }
    }

    private func chunk(of value: Int16, frames: Int = 960) -> [Int16] {
        return [Int16](repeating: value, count: frames)
    }

    func testAChunkIsSentOnTheSendersQueueAndThePushDoesNotWaitForIt() {
        let log = SentLog()
        let sent = expectation(description: "the chunk was sent")
        let sender = OCTCallAudioSender(sampleRate: 48000, stats: nil) { pcm, frames, _ in
            // toxav (or tox_iterate's lock) holds the send up for a while.
            Thread.sleep(forTimeInterval: 1.0)
            log.record(pcm, frames)
            sent.fulfill()
            return .sent
        }

        let start = Date()
        push(sender, chunk(of: 7))
        let pushTook = Date().timeIntervalSince(start)

        XCTAssertLessThan(pushTook, 0.5, "the push waited for the send: it would hold up the audio IO thread")
        wait(for: [sent], timeout: 10)
        XCTAssertEqual(log.all, [chunk(of: 7)])
        XCTAssertEqual(log.sentOnMainThread, [false], "sent on the thread that pushed")
    }

    func testThePushedSamplesGoOutIn20msChunksInOrder() {
        let log = SentLog()
        let sender = OCTCallAudioSender(sampleRate: 48000, stats: nil) { pcm, frames, rate in
            XCTAssertEqual(rate, 48000)
            log.record(pcm, frames)
            return .sent
        }
        XCTAssertEqual(sender.chunkFrames, 960)

        let samples = (0..<(5 * 960 + 100)).map { Int16($0 % 30000) }
        var offset = 0
        for slice in [256, 300, 77, 1000, 3167, 100] {
            push(sender, Array(samples[offset..<(offset + slice)]))
            offset += slice
        }
        sender.drainNow()

        XCTAssertEqual(log.all.count, 5, "the last 100 samples wait for the rest of their chunk")
        XCTAssertEqual(log.all.flatMap { $0 }, Array(samples[0..<(5 * 960)]))

        let rest = (0..<860).map { Int16((5 * 960 + 100 + $0) % 30000) }
        push(sender, rest)
        sender.drainNow()
        XCTAssertEqual(log.all.count, 6)
        XCTAssertEqual(log.all[5], Array(samples[(5 * 960)..<(5 * 960 + 100)]) + rest)
    }

    func testAQueueThatFellBehindSendsTheNewest200msAndCountsTheOldestAsDropped() {
        let log = SentLog()
        let stats = OCTCallMediaStats(reportPeriod: 10)
        let entered = expectation(description: "the first send started")
        let release = DispatchSemaphore(value: 0)
        var first = true
        let sender = OCTCallAudioSender(sampleRate: 48000, stats: stats) { pcm, frames, _ in
            if first {
                first = false
                entered.fulfill()
                _ = release.wait(timeout: .now() + 10)
            }
            log.record(pcm, frames)
            return .sent
        }
        XCTAssertEqual(sender.maxPendingChunks, 10)

        push(sender, chunk(of: 0))
        wait(for: [entered], timeout: 10)
        for value in 1...29 {
            push(sender, chunk(of: Int16(value)))
        }
        release.signal()
        sender.drainNow()

        XCTAssertEqual(log.all.map { $0[0] }, [0] + (20...29).map { Int16($0) },
                       "the chunk in flight, then the newest 10 of the 29 that waited")
        XCTAssertEqual(stats.valueOf(.audioDroppedStale), 19)
        XCTAssertEqual(stats.valueOf(.audioSent), 11)
    }

    func testAChunkToxavIsBusyForIsSentLaterAndNotLost() {
        let log = SentLog()
        let stats = OCTCallMediaStats(reportPeriod: 10)
        let lock = NSLock()
        var calls = 0
        let bothSent = expectation(description: "both chunks were sent")
        bothSent.expectedFulfillmentCount = 2
        let sender = OCTCallAudioSender(sampleRate: 48000, stats: stats) { pcm, frames, _ in
            lock.lock()
            calls += 1
            let busy = calls <= 6
            lock.unlock()
            if busy {
                return .busy
            }
            log.record(pcm, frames)
            bothSent.fulfill()
            return .sent
        }

        push(sender, chunk(of: 1))
        push(sender, chunk(of: 2))
        wait(for: [bothSent], timeout: 10)

        XCTAssertEqual(log.all, [chunk(of: 1), chunk(of: 2)], "nothing lost, nothing out of order")
        XCTAssertEqual(stats.valueOf(.audioSent), 2)
        XCTAssertEqual(stats.valueOf(.audioSentAfterBusy), 1)
        XCTAssertEqual(stats.valueOf(.audioDroppedBusy), 0)
        XCTAssertEqual(stats.valueOf(.audioDroppedStale), 0)
    }

    func testAStoppedSenderSendsNothingMore() {
        let log = SentLog()
        let sender = OCTCallAudioSender(sampleRate: 16000, stats: nil) { pcm, frames, _ in
            log.record(pcm, frames)
            return .sent
        }
        XCTAssertEqual(sender.chunkFrames, 320)
        sender.stop()
        push(sender, chunk(of: 3, frames: 640))
        sender.drainNow()
        XCTAssertEqual(log.all.count, 0)
    }

    func testChunksDroppedAsTooOldAreReportedAsDropped() {
        let stats = OCTCallMediaStats(reportPeriod: 10)
        _ = stats.takeReport(at: 0, droppedFrames: nil)
        stats.add(40, to: .audioSent)
        stats.add(5, to: .audioDroppedStale)

        var dropped: UInt32 = 0
        let report = stats.takeReport(at: 10, droppedFrames: &dropped)
        XCTAssertEqual(dropped, 5)
        XCTAssertTrue(report?.contains("dropped as too old 5") ?? false, report ?? "")
    }
}

/**
 KHANDAQ (calls, 30.11): the speaker side of a call kept every frame toxav handed over in a 4-second ring, so every
 burst and every concealment frame stayed as delay for the rest of the call. OCTCallAudioPlayout holds the depth at a
 target set by the jitter (20-300 ms), sheds quiet frames first, crossfades a loud one it has to drop, and starts over
 when the unit is rebuilt. These tests play calls into the real class on a clock of their own: frames every 20 ms,
 the speaker taking 256 samples every 5.3 ms, as the VPIO unit does at 48 kHz.
 */
class CallAudioPlayoutTests: XCTestCase {
    private final class Call {
        let playout: OCTCallAudioPlayout
        private(set) var now: Double = 0          // ms
        private var nextRender: Double = 0
        private var toneSample = 0
        private var output = [Int16](repeating: 0, count: 256)
        var captured: [Int16] = []
        var capture = false
        var maxDepthAtRenders: Double = 0

        init(stats: OCTCallMediaStats? = nil) {
            playout = OCTCallAudioPlayout(sampleRate: 48000, stats: stats)
        }

        /// The speaker plays up to `time`.
        func advance(to time: Double) {
            while nextRender <= time {
                output.withUnsafeMutableBufferPointer { buffer in
                    _ = playout.render(into: buffer.baseAddress!, frames: 256)
                }
                if capture {
                    captured.append(contentsOf: output)
                }
                maxDepthAtRenders = max(maxDepthAtRenders, playout.depthMs)
                nextRender += 256.0 / 48.0
            }
            now = time
        }

        /// One 20 ms frame arrives: a 440 Hz tone that runs on from frame to frame, or near-silence.
        func deliver(quiet: Bool) {
            var frame = [Int16](repeating: 30, count: 960)
            if !quiet {
                for i in 0..<960 {
                    frame[i] = Int16((3000.0 * sin(2 * Double.pi * 440.0 * Double(toneSample + i) / 48000.0)).rounded())
                }
            }
            toneSample += 960
            frame.withUnsafeBufferPointer { buffer in
                playout.enqueue(buffer.baseAddress!, frames: 960, at: now / 1000.0)
            }
        }
    }

    /// Talk spurts of a second and pauses of a second.
    private func speech(_ frame: Int) -> Bool {
        return (frame / 50) % 2 == 1
    }

    func testTheDelayDoesNotGrowThroughALongSteadyCall() {
        let call = Call()
        var maxFirstMinute: Double = 0
        for k in 0..<15000 {   // five minutes
            call.advance(to: Double(k) * 20)
            call.deliver(quiet: speech(k))
            if k == 3000 {
                maxFirstMinute = call.maxDepthAtRenders
                call.maxDepthAtRenders = 0
            }
        }

        XCTAssertEqual(call.playout.targetMs, 20, accuracy: 0.001, "no jitter: the smallest target")
        XCTAssertLessThanOrEqual(call.maxDepthAtRenders, 60, "the depth after the first minute stays at the target")
        XCTAssertLessThanOrEqual(call.maxDepthAtRenders, maxFirstMinute + 20)
        XCTAssertEqual(call.playout.underrunEpisodes, 0)
        XCTAssertEqual(call.playout.shedFrames, 0, "nothing to shed on a steady stream")
    }

    func testABurstOfLoudFramesIsBroughtBackWithinThreeSecondsAndCrossfaded() {
        let call = Call()
        for k in 0..<1500 {
            call.advance(to: Double(k) * 20)
            call.capture = k >= 400
            call.deliver(quiet: false)
            if k == 500 {
                for _ in 0..<15 {   // 300 ms more than the clock: a stall's worth arriving at once
                    call.deliver(quiet: false)
                }
            }
            if k == 650 {
                XCTAssertLessThanOrEqual(call.playout.depthMs, 60, "3 s after the burst")
            }
        }

        XCTAssertGreaterThanOrEqual(call.playout.forcedShedFrames, 13, "no quiet frame came: loud ones had to go")
        XCTAssertEqual(call.playout.shedFrames, call.playout.forcedShedFrames)
        XCTAssertEqual(call.playout.insertedFrames, 0, "a loud frame is never played twice")

        // The tone runs on across every dropped frame: no step bigger than the tone's own (3000 * 2 pi 440 / 48000).
        var largestStep = 0
        for i in 1..<call.captured.count {
            largestStep = max(largestStep, abs(Int(call.captured[i]) - Int(call.captured[i - 1])))
        }
        XCTAssertLessThanOrEqual(largestStep, 200, "a click where a loud frame was dropped")
    }

    func testTheQueueNeverHoldsMoreThanHalfASecond() {
        let call = Call()
        for k in 0..<700 {
            call.advance(to: Double(k) * 20)
            call.deliver(quiet: false)
            if k == 500 {
                for _ in 0..<40 {   // 800 ms at once: more than the ring is let hold
                    call.deliver(quiet: false)
                }
                XCTAssertLessThanOrEqual(call.playout.depthMs, 520, "past 500 ms a frame is dropped whatever it holds")
            }
        }

        XCTAssertLessThanOrEqual(call.maxDepthAtRenders, 520)
        XCTAssertGreaterThanOrEqual(call.playout.forcedShedFrames, 15)
    }

    func testQuietFramesAreShedFirst() {
        let call = Call()
        for k in 0..<1500 {
            call.advance(to: Double(k) * 20)
            call.deliver(quiet: (k / 10) % 2 == 1)
            if k == 500 {
                for _ in 0..<15 {
                    call.deliver(quiet: true)
                }
            }
            if k == 650 {
                XCTAssertLessThanOrEqual(call.playout.depthMs, 60, "3 s after the burst")
            }
        }

        XCTAssertGreaterThanOrEqual(call.playout.shedFrames, 14)
        XCTAssertLessThanOrEqual(call.playout.forcedShedFrames, 3, "quiet frames came every 200 ms: they went first")
    }

    func testASmallExcessWaitsForAQuietFrameInsteadOfCuttingSpeech() {
        let call = Call()
        for k in 0..<1000 {
            call.advance(to: Double(k) * 20)
            // Speech-like up to 10 s, then 1.2 s of talk, then quiet.
            call.deliver(quiet: k < 500 ? (k / 10) % 2 == 1 : k >= 560)
            if k == 500 {
                call.deliver(quiet: false)
                call.deliver(quiet: false)
            }
            if k == 559 {
                XCTAssertEqual(call.playout.shedFrames, 0, "40 ms too deep for 1.2 s of talk: nothing cut from it")
            }
        }

        XCTAssertEqual(call.playout.shedFrames, 2, "the excess went with the first quiet frames")
        XCTAssertEqual(call.playout.forcedShedFrames, 0)
    }

    func testTheTargetFollowsTheJitterUpTo300msAndComesBackDown() {
        let call = Call()
        var k = 0
        // 30 s of frames arriving 5 at a time every 100 ms.
        while k < 1500 {
            call.advance(to: Double(k / 5) * 100 + 0.1 * Double(k % 5))
            call.deliver(quiet: speech(k))
            k += 1
        }
        XCTAssertEqual(call.playout.targetMs, 90, accuracy: 10, "80 ms late at worst, and a margin")

        // 30 s of 20 at a time every 400 ms: more than the ceiling.
        var base = call.now
        for j in 0..<1500 {
            call.advance(to: base + 400 + Double(j / 20) * 400 + 0.1 * Double(j % 20))
            call.deliver(quiet: speech(k))
            k += 1
        }
        XCTAssertEqual(call.playout.targetMs, 300, accuracy: 0.001, "the ceiling")

        // A minute of steady arrivals: held 10 s, then let down.
        base = call.now
        for j in 0..<3000 {
            call.advance(to: base + 20 + Double(j) * 20)
            call.deliver(quiet: speech(k))
            k += 1
        }
        XCTAssertLessThanOrEqual(call.playout.targetMs, 70)
        XCTAssertLessThanOrEqual(call.playout.depthMs, call.playout.targetMs + 60)
    }

    func testTheSpeakerGetsSilenceWhenTheRingRunsDryAndEachEpisodeCountsOnce() {
        let call = Call()
        call.deliver(quiet: false)
        var output = [Int16](repeating: 7, count: 2000)
        let got = output.withUnsafeMutableBufferPointer { call.playout.render(into: $0.baseAddress!, frames: 2000) }

        XCTAssertEqual(got, 960)
        XCTAssertTrue(output[960...].allSatisfy { $0 == 0 }, "what is missing is silence")
        XCTAssertEqual(call.playout.underrunEpisodes, 1)

        _ = output.withUnsafeMutableBufferPointer { call.playout.render(into: $0.baseAddress!, frames: 256) }
        XCTAssertEqual(call.playout.underrunEpisodes, 1, "still the same episode")

        call.deliver(quiet: false)
        _ = output.withUnsafeMutableBufferPointer { call.playout.render(into: $0.baseAddress!, frames: 256) }
        _ = output.withUnsafeMutableBufferPointer { call.playout.render(into: $0.baseAddress!, frames: 2000) }
        XCTAssertEqual(call.playout.underrunEpisodes, 2)
    }

    func testAResetEmptiesTheRingAndTakesTheNewRate() {
        let call = Call()
        for _ in 0..<10 {
            call.deliver(quiet: false)
        }
        XCTAssertEqual(call.playout.depthMs, 200, accuracy: 0.5)

        call.playout.reset(sampleRate: 16000)
        XCTAssertEqual(call.playout.depthMs, 0)

        var output = [Int16](repeating: 7, count: 256)
        let got = output.withUnsafeMutableBufferPointer { call.playout.render(into: $0.baseAddress!, frames: 256) }
        XCTAssertEqual(got, 0)
        XCTAssertEqual(call.playout.underrunEpisodes, 0, "nothing was playing: not an underrun")

        let frame = [Int16](repeating: 1000, count: 320)
        frame.withUnsafeBufferPointer { call.playout.enqueue($0.baseAddress!, frames: 320, at: 1) }
        XCTAssertEqual(call.playout.sampleRate, 16000)
        XCTAssertEqual(call.playout.depthMs, 20, accuracy: 0.5, "320 samples at 16 kHz")
        XCTAssertEqual(call.playout.targetMs, 20, accuracy: 0.001)
    }

    func testThePlayoutIsInTheCallReport() {
        let stats = OCTCallMediaStats(reportPeriod: 10)
        _ = stats.takeReport(at: 0, droppedFrames: nil)
        let call = Call(stats: stats)
        for k in 0..<100 {
            call.advance(to: Double(k) * 20)
            call.deliver(quiet: false)
        }

        let report = stats.takeReport(at: 10, droppedFrames: nil)
        XCTAssertTrue(report?.contains("playout received 100, target 20 ms") ?? false, report ?? "")
        XCTAssertTrue(report?.contains("shed 0 (not quiet 0), inserted 0, underruns 0") ?? false, report ?? "")
    }
}

/**
 KHANDAQ (calls, 30.11): the VoiceProcessingIO unit ran at the session rate (44.1 kHz on some hardware, 16 or 8 kHz on
 a Bluetooth headset) and the call resampled to and from it with straight-line interpolation, each 20 ms frame on its
 own, no filter: what lay above the new Nyquist frequency folded back over the voice, and every frame left a seam. The
 unit now runs at 48 kHz and iOS converts to the route; a stream at another rate goes through AVAudioConverter.
 */
class CallAudioClientFormatTests: XCTestCase {
    private func choose(session: Double, refusing refused: Set<Double>) -> (rate: Double, tried: [Double]) {
        var tried: [Double] = []
        let rate = OCTVoiceUnitIO.clientRate(forSessionRate: session) { rate in
            tried.append(rate)
            return refused.contains(rate) ? -50 : noErr
        }
        return (rate, tried)
    }

    func testTheUnitRunsAt48kHzWhateverTheRoute() {
        for session in [48000.0, 44100, 24000, 16000, 8000] {
            let chosen = choose(session: session, refusing: [])
            XCTAssertEqual(chosen.rate, 48000, "session at \(session) Hz")
            XCTAssertEqual(chosen.tried, [48000], "session at \(session) Hz")
        }
    }

    func testARefused48kHzFallsBackToASessionRateToxavTakes() {
        let chosen = choose(session: 16000, refusing: [48000])
        XCTAssertEqual(chosen.rate, 16000)
        XCTAssertEqual(chosen.tried, [48000, 16000])
    }

    func testARefused48kHzWithA44kHzSessionLeavesTheUnitOff() {
        let chosen = choose(session: 44100, refusing: [48000])
        XCTAssertEqual(chosen.rate, 0, "toxav does not take 44.1 kHz: the call goes to the AudioQueue engine")
        XCTAssertEqual(chosen.tried, [48000])
    }
}

class CallAudioRateConverterTests: XCTestCase {
    private func tone(_ frequency: Double, rate: Double, from start: Int, count: Int, amplitude: Double = 16000) -> [Int16] {
        return (0..<count).map { Int16((amplitude * sin(2 * Double.pi * frequency * Double(start + $0) / rate)).rounded()) }
    }

    /// Streams `seconds` of a tone through a converter in 20 ms frames.
    private func stream(_ frequency: Double, from inputRate: Double, to outputRate: Double, seconds: Double = 1) -> [Int16] {
        guard let converter = OCTCallAudioRateConverter(inputRate: inputRate, outputRate: outputRate) else {
            XCTFail("no converter for \(inputRate) -> \(outputRate)")
            return []
        }
        let chunk = Int(inputRate / 50)
        let capacity = Int(converter.outputCapacity(forFrames: Int32(chunk)))
        var output = [Int16](repeating: 0, count: capacity)
        var result: [Int16] = []
        for k in 0..<Int(seconds * 50) {
            let input = tone(frequency, rate: inputRate, from: k * chunk, count: chunk)
            let written = input.withUnsafeBufferPointer { inBuffer in
                output.withUnsafeMutableBufferPointer { outBuffer in
                    converter.convert(inBuffer.baseAddress!, frames: Int32(chunk), into: outBuffer.baseAddress!,
                                      capacity: Int32(capacity))
                }
            }
            result.append(contentsOf: output[0..<Int(written)])
        }
        return result
    }

    private func rms(_ samples: ArraySlice<Int16>) -> Double {
        let sum = samples.reduce(0.0) { $0 + Double($1) * Double($1) }
        return (sum / Double(max(samples.count, 1))).squareRoot()
    }

    func testAToneAboveTheNewNyquistFrequencyDoesNotFoldBack() {
        // 12 kHz at 48 kHz, to 16 kHz (a Bluetooth headset's rate): nothing of it belongs in the output.
        let output = stream(12000, from: 48000, to: 16000)
        let level = 20 * log10(max(rms(output[1600...]), 1e-3) / (16000 / 2.0.squareRoot()))
        XCTAssertLessThan(level, -60, "the linear resampler left it at 0 dB, as a 4 kHz tone")
    }

    func testAToneInTheVoiceBandPassesWholeAndWithoutSeams() {
        let output = stream(1000, from: 16000, to: 48000)
        XCTAssertGreaterThanOrEqual(output.count, 47000, "a second in, about a second out")
        XCTAssertLessThanOrEqual(output.count, 48000)

        let level = 20 * log10(rms(output[4800...]) / (16000 / 2.0.squareRoot()))
        XCTAssertEqual(level, 0, accuracy: 0.5)

        // A 1 kHz tone at 16000 steps at most 16000 * 2 pi 1000 / 48000 = 2094 between samples at 48 kHz; a seam at the
        // frame boundary (the linear resampler held the last sample of each frame) steps more.
        var largestStep = 0
        for i in 4801..<output.count {
            largestStep = max(largestStep, abs(Int(output[i]) - Int(output[i - 1])))
        }
        XCTAssertLessThanOrEqual(largestStep, 2200)
    }

    func testAStreamAt16kHzReachesThe48kHzUnitConverted() {
        let io = OCTVoiceUnitIO()
        for k in 0..<10 {
            let frame = tone(1000, rate: 16000, from: k * 320, count: 320)
            frame.withUnsafeBufferPointer { buffer in
                io.provideIncomingPCM(buffer.baseAddress!, sampleCount: 320, channels: 1, sampleRate: 16000)
            }
        }
        // 200 ms at 16 kHz is 9600 samples at 48 kHz; the converter's filter holds back a few milliseconds.
        XCTAssertEqual(io.playout.depthMs, 200, accuracy: 6, "the frames were queued at the unit's rate")

        var output = [Int16](repeating: 0, count: 9000)
        _ = output.withUnsafeMutableBufferPointer { io.playout.render(into: $0.baseAddress!, frames: 9000) }
        var largestStep = 0
        for i in 1000..<9000 {
            largestStep = max(largestStep, abs(Int(output[i]) - Int(output[i - 1])))
        }
        XCTAssertLessThanOrEqual(largestStep, 2200, "a 1 kHz tone, played at 48 kHz, without seams")
    }
}

/**
 KHANDAQ (calls, 30.11): the AudioQueue fallback engine (no VoiceProcessingIO, so no echo canceller) boosted playback
 2.5 times and then clamped it: every peak of a normal stream above -8 dBFS was cut flat. The boost now stops short of
 full scale, so the waveform keeps its shape.
 */
class AudioQueueOutputGainTests: XCTestCase {
    private func sine(peak: Double, count: Int = 480) -> [Int16] {
        return (0..<count).map { Int16((peak * sin(2 * Double.pi * 440 * Double($0) / 48000)).rounded()) }
    }

    private func boost(_ input: [Int16], gain: Float) -> (output: [Int16], gain: Float) {
        var output = input
        let next = output.withUnsafeMutableBufferPointer {
            OCTAudioQueue.applyCallOutputGain($0.baseAddress!, count: Int32($0.count), gain: gain)
        }
        return (output, next)
    }

    func testAQuietStreamIsStillBoosted2Point5Times() {
        let input = sine(peak: 4000)
        let result = boost(input, gain: 2.5)
        XCTAssertEqual(result.gain, 2.5, accuracy: 0.0001)
        for (a, b) in zip(input, result.output) {
            XCTAssertEqual(Double(b), Double(a) * 2.5, accuracy: 1)
        }
    }

    func testALoudStreamIsNotClippedButKeepsItsShape() {
        let input = sine(peak: 20000)
        let result = boost(input, gain: 2.5)

        XCTAssertEqual(result.gain, 1.6, accuracy: 0.001, "32000 over a peak of 20000")
        XCTAssertLessThanOrEqual(result.output.map { abs(Int($0)) }.max() ?? 0, 32000)
        var flat = 0
        for (a, b) in zip(input, result.output) {
            XCTAssertEqual(Double(b), Double(a) * Double(result.gain), accuracy: 1, "not the input scaled")
            flat += abs(Int(b)) >= 32767 ? 1 : 0
        }
        XCTAssertEqual(flat, 0, "samples cut flat at full scale")
    }

    func testTheBoostComesBackSlowlyAfterALoudBuffer() {
        var gain = boost(sine(peak: 20000), gain: 2.5).gain
        var gains: [Float] = []
        for _ in 0..<12 {
            let previous = gain
            gain = boost(sine(peak: 1000), gain: gain).gain
            XCTAssertLessThanOrEqual(gain, previous * 1.123, "at most 1 dB a buffer")
            gains.append(gain)
        }
        XCTAssertEqual(gains.last ?? 0, 2.5, accuracy: 0.0001, "back to the full boost")
    }

    func testAFullScaleBufferIsTurnedDownNotWrappedAround() {
        let input = [Int16](repeating: Int16.max, count: 240) + [Int16](repeating: Int16.min, count: 240)
        let result = boost(input, gain: 2.5)
        XCTAssertLessThan(result.gain, 1)
        XCTAssertTrue(result.output[0..<240].allSatisfy { $0 > 31000 && $0 <= 32000 })
        XCTAssertTrue(result.output[240...].allSatisfy { $0 < -31000 && $0 >= -32001 })
    }
}

/// What the replaced _AudioQueueNewInput was asked for (a C function cannot capture).
private var requestedMicrophoneQueueRate: Double = 0

/**
 KHANDAQ (calls, 30.11): the AudioQueue fallback engine ran its microphone queue at the session rate and sent the
 frames to toxav at it. Opus takes 8, 12, 16, 24 or 48 kHz only: on 44.1 kHz hardware every frame was refused and the
 other side heard nothing. The queue now runs at 48 kHz and converts.
 */
class AudioQueueInputFormatTests: XCTestCase {
    private var originalNewInput: (@convention(c) (UnsafePointer<AudioStreamBasicDescription>, AudioQueueInputCallback,
                                                   UnsafeMutableRawPointer?, CFRunLoop?, CFString?, UInt32,
                                                   UnsafeMutablePointer<AudioQueueRef?>) -> OSStatus)?

    override func setUp() {
        super.setUp()
        originalNewInput = _AudioQueueNewInput
        requestedMicrophoneQueueRate = 0
    }

    override func tearDown() {
        if let original = originalNewInput {
            _AudioQueueNewInput = original
        }
        super.tearDown()
    }

    func testTheMicrophoneQueueRunsAt48kHzWhateverTheSession() {
        // No queue is made: the hook records the format and leaves the queue empty, so nothing touches the microphone.
        _AudioQueueNewInput = { format, _, _, _, _, _, _ in
            requestedMicrophoneQueueRate = format.pointee.mSampleRate
            return noErr
        }
        let queue = try? OCTAudioQueue(inputDeviceID: nil)
        XCTAssertNotNil(queue)
        XCTAssertEqual(requestedMicrophoneQueueRate, 48000,
                       "session at \(AVAudioSession.sharedInstance().sampleRate) Hz; toxav takes 48 kHz")
    }
}
