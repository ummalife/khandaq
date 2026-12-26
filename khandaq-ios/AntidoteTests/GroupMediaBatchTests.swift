// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (wave 1, 30.11.2026): several photos and videos in one Send to a group (owner: "only one photo at a time can
 be sent now"), as Android sends them (OutgoingAttachmentQueue.stageGroupBatch, GroupCaptionHold): up to ten, one after
 another in their order, one message_out, and one caption, written under the last file that went and let go once that
 file settles. GroupCaptionAfterOfferTests sends real photos through objcTox, PickedFileConfirmationTests checks the
 limit of the group's preview and picker; these drive GroupMediaBatch with steps the test answers. KHANDAQ (task 50,
 MSG-44, docs/LONG-TEXTS.md 7.1): a caption with no file that went goes as a text of ours, whole, as Android sends it,
 also when the core refused the file on the spot; a send the person called off sends nothing.
 */
final class GroupMediaBatchTests: XCTestCase {
    /// What the batch asked of its steps, in order.
    private final class Log {
        var events: [String] = []
        var stagedAnswers: [Int: (GroupMediaBatch.Staged) -> Void] = [:]
        var settleAnswers: [Int: () -> Void] = [:]
        var replies: [Int: String?] = [:]
        var heldIdentifiers: [String]? = ["caption-1", "caption-2"]
        var sounds = 0
        /// When set, item `index` answers by itself, staged, this long after it was begun.
        var answerAfter: [Int: TimeInterval] = [:]
    }

    // MARK: - The order

    /// The first item takes longest to prepare (a video), the second is ready at once (a photo): the second is not even
    /// begun before the first was handed over, so the feed and the members get them in the order they were picked.
    func testTheItemsGoOneAfterAnotherInTheOrderPicked() {
        let log = Log()
        log.answerAfter = [0: 0.3, 1: 0, 2: 0.05]
        let batch = makeBatch(count: 3, caption: "", log: log)

        batch.start()
        XCTAssertEqual(log.events, ["sound", "stage 0"], "more than the first item was begun at once")
        runUntil { log.events.contains("staged 2") }

        XCTAssertEqual(log.events, ["sound", "stage 0", "staged 0", "stage 1", "staged 1", "stage 2", "staged 2"])
    }

    /// One message_out for the whole send, however many items, and none again for a second start.
    func testOneSoundForTheWholeSend() {
        let log = Log()
        let batch = makeBatch(count: 10, caption: "", log: log)

        batch.start()
        for index in 0..<10 {
            answer(log, index: index, .staged)
        }
        batch.start()

        XCTAssertEqual(log.sounds, 1)
        XCTAssertEqual(log.events.filter { $0.hasPrefix("stage ") }.count, 10)
    }

    // MARK: - The caption

    /// The caption is written under the last file as soon as it was handed over, held, and let go when that file
    /// settles; an earlier file settling lets nothing go.
    func testTheCaptionIsHeldUnderTheLastFileAndLetGoWhenItSettles() {
        let log = Log()
        let batch = makeBatch(count: 3, caption: "  From the trip \n", log: log)

        batch.start()
        answer(log, index: 0, .staged)
        answer(log, index: 1, .staged)
        XCTAssertFalse(log.events.contains { $0.hasPrefix("hold") }, "the caption was written before the last file")
        answer(log, index: 2, .staged)
        XCTAssertEqual(log.events.last, "hold From the trip")

        settle(log, index: 0)
        settle(log, index: 1)
        XCTAssertFalse(log.events.contains { $0.hasPrefix("release") }, "an earlier file let the caption go")
        settle(log, index: 2)
        settle(log, index: 2)

        XCTAssertEqual(log.events.filter { $0.hasPrefix("release") }, ["release caption-1 caption-2"])
        XCTAssertFalse(log.events.contains { $0.hasPrefix("send") }, "the caption went twice")
    }

    /// The last file settled before the batch ended (it waits for the group, and that is said at once): the caption goes
    /// now, behind it. KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): its rows are written as those of any caption
    /// of a file, which the core dates right after its file, and let go at once. Before, it went as texts of the field,
    /// dated when they went.
    func testTheCaptionGoesAtOnceWhenTheLastFileHasSettledAlready() {
        let log = Log()
        let batch = makeBatch(count: 2, caption: "Two", log: log)

        batch.start()
        answer(log, index: 0, .staged)
        settle(log, index: 1)
        answer(log, index: 1, .staged)

        XCTAssertEqual(log.events.filter { $0.hasPrefix("hold") || $0.hasPrefix("send") || $0.hasPrefix("release") },
                       ["hold Two", "release caption-1 caption-2"])
    }

    /// The last item could not be prepared: the caption goes with the last file that went.
    func testTheCaptionGoesWithTheLastFileThatWent() {
        let log = Log()
        let batch = makeBatch(count: 3, caption: "Mine", log: log)

        batch.start()
        answer(log, index: 0, .staged)
        answer(log, index: 1, .staged)
        answer(log, index: 2, .skipped)
        XCTAssertEqual(log.events.last, "hold Mine")

        settle(log, index: 2)
        XCTAssertFalse(log.events.contains { $0.hasPrefix("release") }, "the skipped item let the caption go")
        settle(log, index: 1)
        XCTAssertEqual(log.events.last, "release caption-1 caption-2")
    }

    /// The core could not write the caption ahead: it goes once the last file settles.
    func testWithoutHeldRowsTheCaptionGoesWhenTheLastFileSettles() {
        let log = Log()
        log.heldIdentifiers = nil
        let batch = makeBatch(count: 1, caption: "Late", log: log)

        batch.start()
        answer(log, index: 0, .staged)
        XCTAssertFalse(log.events.contains("send Late"))
        settle(log, index: 0)

        XCTAssertEqual(log.events.filter { $0.hasPrefix("send") }, ["send Late"])
    }

    /// Nothing could be prepared: the words still go, as a text.
    func testWithNoFileTheCaptionGoesAsAText() {
        let log = Log()
        let batch = makeBatch(count: 2, caption: "Words", log: log)

        batch.start()
        answer(log, index: 0, .skipped)
        answer(log, index: 1, .skipped)

        XCTAssertEqual(log.events.filter { $0.hasPrefix("hold") || $0.hasPrefix("send") }, ["send Words"])
    }

    /// The person called the first video off: nothing more is begun, and no caption goes without a file.
    func testAStoppedBatchBeginsNothingMoreAndSendsNoCaptionWithoutAFile() {
        let log = Log()
        let batch = makeBatch(count: 3, caption: "Gone", log: log)

        batch.start()
        answer(log, index: 0, .stopped)

        XCTAssertEqual(log.events, ["sound", "stage 0", "staged 0"])
    }

    /// Stopped after two files went: the caption stands under the last of them.
    func testAStoppedBatchKeepsTheCaptionOfTheFilesThatWent() {
        let log = Log()
        let batch = makeBatch(count: 4, caption: "Kept", log: log)

        batch.start()
        answer(log, index: 0, .staged)
        answer(log, index: 1, .staged)
        answer(log, index: 2, .stopped)

        XCTAssertFalse(log.events.contains("stage 3"))
        XCTAssertEqual(log.events.last, "hold Kept")
        settle(log, index: 1)
        XCTAssertEqual(log.events.last, "release caption-1 caption-2")
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): nothing could be prepared: the words go as a text of ours, whole, not
    /// as the caption of a file.
    func testWithNoFileTheCaptionGoesAsAWholeText() {
        let log = Log()
        let batch = makeBatch(count: 2, caption: "Words", log: log, asText: true)

        batch.start()
        answer(log, index: 0, .skipped)
        answer(log, index: 1, .skipped)

        XCTAssertEqual(log.events.filter { $0.hasPrefix("hold") || $0.hasPrefix("send") || $0.hasPrefix("text") },
                       ["text Words"])
    }

    /// KHANDAQ (task 50): the first file was refused for its size: nothing more is begun, and the words still go, as a
    /// text of ours, as Android sends them.
    func testACaptionWhoseFileTheCoreRefusedGoesAsAText() {
        let log = Log()
        let batch = makeBatch(count: 3, caption: "Gone", log: log, asText: true)

        batch.start()
        answer(log, index: 0, .refused)

        XCTAssertEqual(log.events, ["sound", "stage 0", "staged 0", "text Gone"])
    }

    /// KHANDAQ (task 50): the person called the send off, or the group refused its file on the spot: no caption goes,
    /// as a text neither.
    func testACaptionOfASendCalledOffGoesNowhere() {
        let log = Log()
        let batch = makeBatch(count: 3, caption: "Gone", log: log, asText: true)

        batch.start()
        answer(log, index: 0, .stopped)

        XCTAssertEqual(log.events, ["sound", "stage 0", "staged 0"])
    }

    /// KHANDAQ (task 50): a file was refused for its size after two went: nothing more is begun, and the caption stands
    /// under the last that went.
    func testARefusedBatchKeepsTheCaptionOfTheFilesThatWent() {
        let log = Log()
        let batch = makeBatch(count: 4, caption: "Kept", log: log, asText: true)

        batch.start()
        answer(log, index: 0, .staged)
        answer(log, index: 1, .staged)
        answer(log, index: 2, .refused)

        XCTAssertFalse(log.events.contains("stage 3"))
        XCTAssertEqual(log.events.last, "hold Kept")
        settle(log, index: 1)
        XCTAssertEqual(log.events.last, "release caption-1 caption-2")
        XCTAssertFalse(log.events.contains { $0.hasPrefix("text") }, "the caption of a file went as a text")
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the batch says once that it ended, right after its caption
    /// was written under the last file that went, sent as a text or left out: the room its files kept after them for
    /// the rows of the caption (GroupWholeSend.datedFile) ends there, not before the last item.
    func testTheBatchSaysOnceThatItEndedRightAfterItsCaption() {
        let held = Log()
        let underAFile = makeBatch(count: 2, caption: "Mine", log: held, ends: true)
        underAFile.start()
        answer(held, index: 0, .staged)
        XCTAssertFalse(held.events.contains("ended"), "the batch ended before its last item")
        answer(held, index: 1, .skipped)
        settle(held, index: 0)
        underAFile.start()
        XCTAssertEqual(held.events, ["sound", "stage 0", "staged 0", "stage 1", "staged 1", "hold Mine", "ended",
                                     "release caption-1 caption-2"])

        let text = Log()
        let asAText = makeBatch(count: 3, caption: "Words", log: text, asText: true, ends: true)
        asAText.start()
        answer(text, index: 0, .refused)
        XCTAssertEqual(text.events, ["sound", "stage 0", "staged 0", "text Words", "ended"])

        let stopped = Log()
        let calledOff = makeBatch(count: 3, caption: "Gone", log: stopped, ends: true)
        calledOff.start()
        answer(stopped, index: 0, .stopped)
        XCTAssertEqual(stopped.events, ["sound", "stage 0", "staged 0", "ended"])
    }

    /// The reply the send answers goes with the first file that went, and with no other.
    func testTheReplyGoesWithTheFirstFileThatWent() {
        let log = Log()
        let batch = makeBatch(count: 3, caption: "", replyHeader: "reply", log: log)

        batch.start()
        answer(log, index: 0, .skipped)
        answer(log, index: 1, .staged)
        answer(log, index: 2, .staged)

        XCTAssertEqual(log.replies[0], "reply")
        XCTAssertEqual(log.replies[1], "reply")
        XCTAssertEqual(log.replies[2], .some(nil))
    }

    // MARK: - Helpers

    /// `asText`: the batch can send a text of ours (Steps.sendText), as the group's field gives it one. `ends`: the
    /// batch says when it ended (Steps.ended), as the group's field asks.
    private func makeBatch(count: Int, caption: String, replyHeader: String? = nil, log: Log,
                           asText: Bool = false, ends: Bool = false) -> GroupMediaBatch {
        var steps = GroupMediaBatch.Steps(stage: { index, replyHeader, staged, settled in
            log.events.append("stage \(index)")
            log.replies[index] = replyHeader
            log.stagedAnswers[index] = staged
            log.settleAnswers[index] = settled
            if let delay = log.answerAfter[index] {
                DispatchQueue.main.asyncAfter(deadline: .now() + delay) {
                    guard let staged = log.stagedAnswers.removeValue(forKey: index) else {
                        return
                    }
                    log.events.append("staged \(index)")
                    staged(.staged)
                }
            }
        }, holdCaption: { caption in
            log.events.append("hold \(caption)")
            return log.heldIdentifiers
        }, releaseCaption: { identifiers in
            log.events.append("release " + identifiers.joined(separator: " "))
        }, sendCaption: { caption in
            log.events.append("send \(caption)")
        }, playSent: {
            log.sounds += 1
            log.events.append("sound")
        })
        if asText {
            steps.sendText = { text in
                log.events.append("text \(text)")
            }
        }
        if ends {
            steps.ended = {
                log.events.append("ended")
            }
        }
        return GroupMediaBatch(count: count, caption: caption, replyHeader: replyHeader, steps: steps)
    }

    private func answer(_ log: Log, index: Int, _ result: GroupMediaBatch.Staged) {
        guard let staged = log.stagedAnswers.removeValue(forKey: index) else {
            XCTFail("item \(index) was not begun: \(log.events)")
            return
        }
        log.events.append("staged \(index)")
        staged(result)
    }

    private func settle(_ log: Log, index: Int) {
        log.settleAnswers[index]?()
    }

    private func runUntil(timeout: TimeInterval = 3, _ condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(timeout)
        while !condition(), Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
    }
}
