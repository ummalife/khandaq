// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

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
