// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import UniformTypeIdentifiers
import XCTest
@testable import Antidote

/// KHANDAQ (task 14, docs/LARGE-FILES.md): the rules of files up to 2 GB on iOS (LargeFileRules, OCTLargeFileRules)
/// against the vectors every client runs, tools/large-files/large_file_vectors.json.
final class LargeFileRulesTests: XCTestCase {
    private func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/large-files/large_file_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func cases(_ name: String) throws -> [[String: Any]] {
        let all = try XCTUnwrap(try vectors()[name] as? [[String: Any]], name)
        XCTAssertFalse(all.isEmpty, name)
        return all
    }

    private func number(_ object: [String: Any], _ key: String) -> Int64 {
        return (object[key] as? NSNumber)?.int64Value ?? -1
    }

    /// The bytes of `hex`; empty when it is not hex (a test never traps).
    private func bytes(_ hex: String) -> Data {
        var out = Data()
        var index = hex.startIndex
        while index < hex.endIndex {
            guard let next = hex.index(index, offsetBy: 2, limitedBy: hex.endIndex),
                  let byte = UInt8(hex[index..<next], radix: 16) else {
                return Data()
            }
            out.append(byte)
            index = next
        }
        return out
    }

    private func hex(_ data: Data) -> String {
        return data.map { String(format: "%02x", $0) }.joined()
    }

    private func verdictName(_ verdict: LargeFileRules.Verdict) -> String {
        switch verdict {
        case .empty: return "empty"
        case .tooLarge: return "tooLarge"
        case .send: return "send"
        case .v1: return "v1"
        case .v2: return "v2"
        }
    }

    private func wordsOf(_ words: LargeFileRules.EtaWords) -> [String] {
        switch words.kind {
        case .lessThanMinute: return ["lessThanMinute"]
        case .minutes: return ["minutes", String(words.minutes)]
        case .hoursMinutes: return ["hoursMinutes", String(words.hours), String(words.minutes)]
        case .moreThanDay: return ["moreThanDay"]
        }
    }

    private func expectedWords(_ any: Any?) -> [String] {
        return (any as? [Any] ?? []).map { "\($0)" }
    }

    /// KHANDAQ (SET-10, docs/LARGE-FILES.md section 2, vectors downloadChoice): one choice of a phone, for a person's file
    /// and a group file alike: its choices from least to most as Data and storage shows them, and its default.
    func testTheChoiceIsThePhonesInItsOrderWithItsDefault() throws {
        let phone = try XCTUnwrap((try vectors()["downloadChoice"] as? [String: Any])?["phone"] as? [String: Any])
        let names: [String: UserDefaultsManager.AutodownloadImages] = ["never": .Never, "wifiOnly": .UsingWiFi,
                                                                       "always": .Always]
        let choices = try XCTUnwrap(phone["choices"] as? [String]).compactMap { names[$0] }
        XCTAssertEqual(choices, UserDefaultsManager.AutodownloadImages.inOrder)
        XCTAssertEqual(names[phone["default"] as? String ?? ""], UserDefaultsManager.AutodownloadImages.byDefault)
        XCTAssertEqual(number(phone, "limitBytes"), Int64(AirAutoDownload.phoneLimit))
        let screen = AirDataStorageController()
        screen.loadViewIfNeeded()
        XCTAssertEqual(screen.attachmentRows.map { $0.choice }, choices)
    }

    func testTheConstantsAreThoseOfTheVectors() throws {
        let constants = try XCTUnwrap(try vectors()["constants"] as? [String: Any])
        XCTAssertEqual(number(constants, "capBytes"), LargeFileRules.capBytes)
        XCTAssertEqual(number(constants, "v1GroupCapBytes"), LargeFileRules.v1GroupCapBytes)
        XCTAssertEqual(number(constants, "chunkPayload"), LargeFileRules.chunkPayload)
        XCTAssertEqual(number(constants, "noticeHoldMs"), LargeFileRules.noticeHoldMs)
        XCTAssertEqual(number(constants, "nackRequests"), Int64(LargeFileRules.nackRequests))
        XCTAssertEqual(number(constants, "nackWindowMs"), LargeFileRules.nackWindowMs)
        XCTAssertEqual(number(constants, "nackIndices"), Int64(LargeFileRules.nackIndices))
        XCTAssertEqual((constants["rateAlpha"] as? NSNumber)?.doubleValue, LargeFileRules.rateAlpha)
        XCTAssertEqual(number(constants, "etaAfterSeconds"), LargeFileRules.etaAfterSeconds)
        XCTAssertEqual(number(constants, "spaceMarginMinBytes"), LargeFileRules.spaceMarginMinBytes)
        XCTAssertEqual(number(constants, "longSendAskSeconds"), LargeFileRules.longSendAskSeconds)
        XCTAssertEqual(number(constants, "paceBytesPerSecond"), LargeFileRules.paceBytesPerSecond)
        XCTAssertEqual(number(constants, "relayPaceBytesPerSecond"), LargeFileRules.relayPaceBytesPerSecond)
        XCTAssertEqual(Int(kOCTLargeFileBeginV2Length), 355)
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 3): the STOP of a group file.
        XCTAssertEqual(number(constants, "stopPacketId"), Int64(kOCTLargeFileStopPacketId))
        XCTAssertEqual(number(constants, "stopLength"), Int64(kOCTLargeFileStopLength))
    }

    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 3, vectors stopPacket and stopParse): the STOP of a group file a
    /// member gave up or cancelled, byte for byte, and what reads as one: the magic, version 1 or 2, 0x15 and the id of
    /// the file, 40 bytes, no more and no less.
    func testTheStopOfAGroupFileIsThatOfTheVectors() throws {
        for item in try cases("stopPacket") {
            let version = UInt8(truncatingIfNeeded: number(item, "version"))
            let msgId = bytes(item["msgIdHex"] as? String ?? "")
            let packet = try XCTUnwrap(OCTLargeFileRules.stopPacket(version: version, msgId: msgId), "v\(version)")
            let written: String = hex(packet)
            XCTAssertEqual(written, item["expectHex"] as? String, "v\(version)")
            XCTAssertEqual(OCTLargeFileRules.stopFileId(packet), msgId, "v\(version)")
        }
        for item in try cases("stopParse") {
            let what = item["what"] as? String ?? ""
            let read: String? = OCTLargeFileRules.stopFileId(bytes(item["hex"] as? String ?? "")).map { hex($0) }
            XCTAssertEqual(read, item["expect"] as? String, what)
        }
        let msgId = Data((0 ..< 32).map { UInt8($0) })
        XCTAssertNil(OCTLargeFileRules.stopPacket(version: 3, msgId: msgId), "a version this contract does not have")
        XCTAssertNil(OCTLargeFileRules.stopPacket(version: 1, msgId: msgId.prefix(31)), "an id of 31 bytes")
    }

    /// Section 8: an earlier Android cancels a file of 200 MiB or more at its offer. Only such a cancel, before an
    /// accept and a byte and within 10 s of the offer, says their Khandaq's limit; any other is the person's own. The
    /// cases of the desktop's airlargefiles_test.
    func testACancelAtOnceOfALargeFileIsTheirLimit() {
        let offered: Int64 = 1_700_000_000_000
        let large = UInt64(LargeFileRules.v1GroupCapBytes)
        let window = kOCTLargeFileTheirLimitCancelMs
        XCTAssertEqual(kOCTLargeFileEarlierAndroidRefusesFromBytes, large)
        XCTAssertEqual(window, 10_000)
        func theirLimit(_ size: UInt64, accepted: Bool = false, sent: UInt64 = 0, offeredAt: Int64? = nil,
                        now: Int64) -> Bool {
            return OCTLargeFileRules.cancelledByTheirLimit(size: size, accepted: accepted, positionBytes: sent,
                                                           offeredAtMs: offeredAt ?? offered, nowMs: now)
        }
        XCTAssertTrue(theirLimit(large, now: offered))
        XCTAssertTrue(theirLimit(UInt64(LargeFileRules.capBytes), now: offered + window))
        // A file every Khandaq takes is cancelled by the person.
        XCTAssertFalse(theirLimit(large - 1, now: offered + 100))
        // Accepted, a byte gone, too late, or an offer not known.
        XCTAssertFalse(theirLimit(large, accepted: true, now: offered + 100))
        XCTAssertFalse(theirLimit(large, sent: 1, now: offered + 100))
        XCTAssertFalse(theirLimit(large, now: offered + window + 1))
        XCTAssertFalse(theirLimit(large, offeredAt: -1, now: offered))
        XCTAssertFalse(theirLimit(large, offeredAt: 0, now: offered))
        // A clock that went back.
        XCTAssertFalse(theirLimit(large, now: offered - 1))
    }

    func testWhatASizeMayDo() throws {
        for one in try cases("verdicts") {
            let size = number(one, "size")
            let expect = one["expect"] as? [String: String] ?? [:]
            XCTAssertEqual(verdictName(LargeFileRules.personVerdict(size)), expect["person"], "\(one)")
            XCTAssertEqual(verdictName(LargeFileRules.groupVerdict(size)), expect["group"], "\(one)")
        }
        for one in try cases("chunks") {
            XCTAssertEqual(LargeFileRules.chunks(number(one, "size")), number(one, "expect"), "\(one)")
            XCTAssertEqual(Int64(OCTLargeFileRules.chunks(size: UInt64(max(0, number(one, "size"))))),
                           number(one, "expect"), "\(one)")
        }
        for one in try cases("freeSpace") {
            XCTAssertEqual(LargeFileRules.freeSpaceNeeded(number(one, "size")), number(one, "expect"), "\(one)")
            // KHANDAQ (MED-16): objcTox's, for a member's file that waits for its sender.
            XCTAssertEqual(Int64(OCTLargeFileRules.freeSpaceNeeded(size: UInt64(max(0, number(one, "size"))))),
                           number(one, "expect"), "\(one)")
        }
        for one in try cases("shownBytes") {
            XCTAssertEqual(AirFileLimits.shownBytes(number(one, "cap")), number(one, "expect"), "\(one)")
        }
        XCTAssertTrue(LargeFileRules.hasRoom(1_000_000, freeBytes: nil))
        XCTAssertTrue(LargeFileRules.hasRoom(1_000_000, freeBytes: 101_000_000))
        XCTAssertFalse(LargeFileRules.hasRoom(1_000_000, freeBytes: 100_999_999))
    }

    func testProgressSpeedAndTimeLeft() throws {
        for one in try cases("percent") {
            XCTAssertEqual(Int64(LargeFileRules.percent(done: number(one, "done"), of: number(one, "size"))),
                           number(one, "expect"), "\(one)")
        }
        for one in try cases("rates") {
            var meter = LargeFileRules.RateMeter()
            let samples = (one["samples"] as? [NSNumber] ?? []).map { $0.int64Value }
            let rates = samples.map { meter.sample($0) }
            let expect = (one["expect"] as? [NSNumber] ?? []).map { $0.doubleValue }
            XCTAssertEqual(rates.count, expect.count, "\(one)")
            for (got, wanted) in zip(rates, expect) {
                XCTAssertEqual(got, wanted, accuracy: 0.001, "\(one)")
            }
        }
        for one in try cases("eta") {
            let got = LargeFileRules.etaSeconds(size: number(one, "size"), done: number(one, "done"),
                                                bytesPerSecond: (one["rate"] as? NSNumber)?.doubleValue ?? 0,
                                                elapsedSeconds: number(one, "elapsedSeconds"))
            XCTAssertEqual(got, (one["expect"] as? NSNumber)?.int64Value, "\(one)")
        }
        for one in try cases("etaWords") {
            XCTAssertEqual(wordsOf(LargeFileRules.etaWords(number(one, "seconds"))), expectedWords(one["expect"]),
                           "\(one)")
        }
    }

    /// MED-16, section 5: "Keep Khandaq open until the file is sent" under a file of ours while it moves and more than
    /// 300 s are left, by the vectors keepOpen.
    func testWhenAFileOfOursSaysKeepKhandaqOpen() throws {
        let constants = try XCTUnwrap(try vectors()["constants"] as? [String: Any])
        XCTAssertEqual(number(constants, "keepOpenOverSeconds"), LargeFileRules.keepOpenOverSeconds)
        let all = try cases("keepOpen")
        XCTAssertEqual(all.count, 6)
        for one in all {
            let eta = (one["etaSeconds"] as? NSNumber)?.int64Value
            XCTAssertEqual(LargeFileRules.saysKeepOpen(moving: one["moving"] as? Bool ?? false, etaSeconds: eta),
                           one["expect"] as? Bool, "\(one)")
        }
    }

    func testTheNoticeForOldMembers() throws {
        for one in try cases("notice") {
            let shown = LargeFileRules.noticeShownAt(textAtMs: number(one, "textAtMs"),
                                                     beginAtMs: (one["beginAtMs"] as? NSNumber)?.int64Value)
            let expect = one["expect"] as? [String: Any] ?? [:]
            XCTAssertEqual(shown != nil, expect["shown"] as? Bool, "\(one)")
            if let at = (expect["atMs"] as? NSNumber)?.int64Value {
                XCTAssertEqual(shown, at, "\(one)")
            }
        }
    }

    func testTheRequestsForMissingChunks() throws {
        for one in try cases("nack") {
            var window = LargeFileRules.NackWindow()
            // objcTox's, which the transfer asks (task 14, part 2).
            let core = OCTLargeFileNackWindow()
            var answers: [Bool] = []
            var coreAnswers: [Bool] = []
            for event in one["events"] as? [[Any]] ?? [] {
                let at = (event.first as? NSNumber)?.int64Value ?? -1
                if (event.last as? String) == "progress" {
                    window.progress(atMs: at)
                    core.progress(atMs: UInt64(max(0, at)))
                }
                else {
                    answers.append(window.request(atMs: at))
                    coreAnswers.append(core.request(atMs: UInt64(max(0, at))))
                }
            }
            XCTAssertEqual(answers, one["expect"] as? [Bool], "\(one)")
            XCTAssertEqual(coreAnswers, one["expect"] as? [Bool], "\(one)")
        }
        XCTAssertEqual(Int(kOCTLargeFileNackRequests), LargeFileRules.nackRequests)
        XCTAssertEqual(Int64(kOCTLargeFileNackWindowMs), LargeFileRules.nackWindowMs)
    }

    /// The window at its edge: 24 requests in 10 minutes go, the 25th does not; one goes again 10 minutes after the
    /// first, and at once after a new chunk.
    func testTheWindowOfRequestsAtItsEdge() {
        let core = OCTLargeFileNackWindow()
        let start: UInt64 = 1_000_000
        for index in 0 ..< 24 {
            XCTAssertTrue(core.request(atMs: start + UInt64(index) * 1000), "request \(index + 1)")
        }
        XCTAssertFalse(core.request(atMs: start + 30_000), "the 25th")
        XCTAssertFalse(core.request(atMs: start + 599_999), "still in the window of the first")
        XCTAssertTrue(core.request(atMs: start + 600_000), "10 minutes after the first")
        XCTAssertFalse(core.request(atMs: start + 600_001))
        core.progress(atMs: start + 600_002)
        for index in 0 ..< 24 {
            XCTAssertTrue(core.request(atMs: start + 600_003 + UInt64(index)), "after a new chunk, \(index + 1)")
        }
        XCTAssertFalse(core.request(atMs: start + 600_100))
    }

    /// KHANDAQ (task 24, D2): by the time it takes, the vectors longSendAsk.
    func testTheQuestionBeforeALongSend() throws {
        for one in try cases("longSendAsk") {
            let expect = one["expect"] as? [String: Any] ?? [:]
            let size = number(one, "size")
            let members = Int(number(one, "members"))
            let relayed = one["relayed"] as? Bool ?? false
            let seconds = LargeFileRules.longSendSeconds(size: size, members: members, relayed: relayed)
            XCTAssertEqual(LargeFileRules.longSendAsks(seconds: seconds), expect["ask"] as? Bool, "\(one)")
            XCTAssertEqual(LargeFileRules.longSendPlan(sizes: [size], groupCapBytes: LargeFileRules.capBytes)
                               .asks(members: members, relayed: relayed), expect["ask"] as? Bool, "\(one)")
            XCTAssertEqual(seconds, (expect["seconds"] as? NSNumber)?.int64Value, "\(one)")
            XCTAssertEqual(wordsOf(LargeFileRules.etaWords(seconds)), expectedWords(expect["words"]), "\(one)")
        }
    }

    func testTheBeginOfV2ByteForByte() throws {
        let c = try XCTUnwrap(try vectors()["beginV2"] as? [String: Any])
        let msgId = bytes(c["msgIdHex"] as? String ?? "")
        let sha = bytes(c["sha256Hex"] as? String ?? "")
        let notice = c["noticeText"] as? String ?? ""
        let hash = OCTLargeFileRules.noticeHash(text: notice)
        XCTAssertEqual(hex(hash), c["expectNoticeHashHex"] as? String)
        let size = number(c, "size")
        let packet = OCTLargeFileRules.beginV2(msgId: msgId, name: c["name"] as? String ?? "", size: UInt64(size),
                                               fileSha256: sha, noticeHash: hash, flags: 0)
        XCTAssertEqual(Int64(packet.count), number(c, "expectLength"))
        XCTAssertEqual(hex(packet), c["expectHex"] as? String)

        let begin = try XCTUnwrap(OCTLargeFileRules.parseBeginV2(packet))
        XCTAssertEqual(begin.msgId, msgId)
        XCTAssertEqual(begin.name, c["name"] as? String)
        XCTAssertEqual(Int64(begin.sizeBytes), size)
        XCTAssertEqual(Int64(begin.chunks), LargeFileRules.chunks(size))
        XCTAssertEqual(begin.fileSha256, sha)
        XCTAssertEqual(begin.noticeHash, hash)

        // Not a BEGIN of v2, cut short, over the cap, or of chunks that do not match its size: nothing. Its bytes are
        // changed only when it has all of them (a test never traps).
        guard packet.count == 355 else {
            return
        }
        var v1 = packet
        v1[6] = 0x01
        XCTAssertNil(OCTLargeFileRules.parseBeginV2(v1))
        XCTAssertNil(OCTLargeFileRules.parseBeginV2(packet.prefix(354)))
        let over = OCTLargeFileRules.beginV2(msgId: msgId, name: "big", size: UInt64(LargeFileRules.capBytes) + 1,
                                             fileSha256: sha, noticeHash: hash, flags: 0)
        XCTAssertNil(OCTLargeFileRules.parseBeginV2(over))
        var wrongChunks = packet
        wrongChunks[314] = wrongChunks[314] &+ 1
        XCTAssertNil(OCTLargeFileRules.parseBeginV2(wrongChunks))
    }

    /// KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12, vectors createdWrite and createdRead): what a sender writes in
    /// created, the whole seconds of the time of its row, none out of what four bytes hold; and what a receiver reads of
    /// it: the time of a 01 11 with a byte of its file or of a BEGIN of v1 of its 315 bytes, none of any other packet.
    func testTheTimeAFileOfAGroupSaysItWasSent() throws {
        for one in try cases("createdWrite") {
            XCTAssertEqual(Int64(OCTLargeFileRules.created(sentMs: number(one, "sentMs"))), number(one, "expectCreated"),
                           one["what"] as? String ?? "")
        }
        // Four bytes cut a second past what they hold to 1, and one before 1970 to 4294967295: no time either (at the
        // edges of the vectors, -1 ms and 2^32 s, the cut gives 0 even so).
        XCTAssertEqual(OCTLargeFileRules.created(sentMs: -1000), 0)
        XCTAssertEqual(OCTLargeFileRules.created(sentMs: 4_294_967_297_000), 0)
        let read = try cases("createdRead")
        for one in read {
            // null: the packet says no time, 0.
            XCTAssertEqual(OCTLargeFileRules.createdSentMs(bytes(one["hex"] as? String ?? "")),
                           (one["expectSentMs"] as? NSNumber)?.int64Value ?? 0, one["what"] as? String ?? "")
        }
        XCTAssertEqual(read.count, 10)
    }

    /// KHANDAQ (task 24, docs/LARGE-FILES.md section 11): a file of theirs before its bytes, by its name, and the box it
    /// stands in; why one stopped, by the first that holds.
    func testAFileOfTheirsBeforeItsBytesAndWhyItStopped() throws {
        for item in try cases("fileKind") {
            let name = try XCTUnwrap(item["name"] as? String)
            let expect = try XCTUnwrap(item["expect"] as? [String: Any])
            let kind = LargeFileRules.kindBeforeBytes(of: name)
            let words: String
            switch kind {
                case .photo:
                    words = "photo"
                case .video:
                    words = "video"
                case .file:
                    words = "file"
            }
            XCTAssertEqual(words, expect["kind"] as? String, name)
            let box = LargeFileRules.boxBeforeShape(of: kind)
            if let want = expect["box"] as? [NSNumber] {
                XCTAssertEqual(box, CGSize(width: want[0].doubleValue, height: want[1].doubleValue), name)
            }
            else {
                XCTAssertNil(box, name)
            }
        }
        for item in try cases("stoppedNote") {
            let note = LargeFileRules.stoppedNote(byYou: item["byYou"] as? Bool ?? false,
                                                  appClosed: item["appClosed"] as? Bool ?? false,
                                                  senderOnline: item["senderOnline"] as? Bool ?? false)
            let words: String
            switch note {
                case .byYou:
                    words = "byYou"
                case .appClosed:
                    words = "appClosed"
                case .senderOffline:
                    words = "senderOffline"
                case .silence:
                    words = "silence"
            }
            XCTAssertEqual(words, item["expect"] as? String, "\(item)")
        }
    }

    /// KHANDAQ (task 24, section 11.2): the entry of a file of theirs that stopped says why, and offers Download again.
    func testTheEntryOfAFileThatStoppedSaysWhy() {
        func note(_ stopped: LargeFileRules.StoppedNote?, notSentAgain: Bool = false) -> String? {
            return AirFileEntryText.make(state: .cancelled, incoming: true, bytesTotal: 155_100_000, progress: 0,
                                         available: [.retry], personName: "CyberNattor Win", personOnline: false,
                                         notSentAgain: notSentAgain, stopped: stopped).note
        }
        let name = NameDisplay.isolate("CyberNattor Win")
        XCTAssertEqual(note(.byYou), String(localized: "air_file_stopped_by_you"))
        XCTAssertEqual(note(.appClosed), String(localized: "air_file_stopped_app_closed"))
        XCTAssertEqual(note(.senderOffline), String(localized: "air_file_stopped_sender_offline_format", name))
        XCTAssertEqual(note(.silence), String(localized: "air_file_stopped_silence_format", name))
        XCTAssertEqual(note(nil), String(localized: "air_file_failed_incoming"))
        // A Download again that came to nothing says so first (section 10).
        XCTAssertEqual(note(.silence, notSentAgain: true),
                       String(localized: "air_file_not_sent_again_format", "CyberNattor Win"))
        // Every word in the four languages of the app.
        for key in ["air_file_stopped_by_you", "air_file_stopped_app_closed", "air_file_stopped_sender_offline_format",
                    "air_file_stopped_silence_format"] {
            XCTAssertNotEqual(String(localized: String.LocalizationValue(key)), key)
        }
        // A box stands where the line of the size was: a file that waits for a tap says its size under it.
        let waiting = AirFileEntryText.make(state: .waitingConfirmation, incoming: true, bytesTotal: 155_100_000,
                                            progress: 0, available: [.accept, .decline], personName: nil,
                                            personOnline: true, sizeInNote: true)
        XCTAssertEqual(waiting.note, AirByteSize.text(155_100_000))
        XCTAssertEqual(waiting.actions, [.accept, .decline])
    }

    /// KHANDAQ (task 24, section 11): at a start a file of a member that waits for a tap still waits, and one that was
    /// under way says that the app closed on it; nothing else changes.
    func testWhatAStartDoesWithAFileOfAMember() throws {
        let files = try GroupTestBed.appClass("OCTSubmanagerFilesImpl", as: OCTSubmanagerFilesImpl.Type.self)
        func file(_ type: OCTMessageFileType, group: Bool, sender: Bool,
                  pausedBy: OCTMessageFilePausedBy = .none) throws -> OCTMessageFile {
            let made = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            made.fileType = type
            made.groupMsgIdHashHex = group ? String(repeating: "D4", count: 32) : nil
            made.groupSenderPubkey = sender ? String(repeating: "C3", count: 32) : nil
            made.pausedBy = pausedBy
            return made
        }
        XCTAssertTrue(files.keepsWaitingAfterAStart(try file(.waitingConfirmation, group: true, sender: true)))
        XCTAssertFalse(files.keepsWaitingAfterAStart(try file(.loading, group: true, sender: true)))
        XCTAssertFalse(files.keepsWaitingAfterAStart(try file(.waitingConfirmation, group: false, sender: false)))
        XCTAssertFalse(files.keepsWaitingAfterAStart(try file(.waitingConfirmation, group: true, sender: false)),
                       "ours")
        let closed = files.pausedByAfterAStart(try file(.loading, group: true, sender: true)).rawValue
        XCTAssertNotEqual(closed & OCTMessageFilePausedBy.appClosed.rawValue, 0)
        let cancelled = files.pausedByAfterAStart(try file(.loading, group: true, sender: true, pausedBy: .userCancel))
        XCTAssertNotEqual(cancelled.rawValue & OCTMessageFilePausedBy.userCancel.rawValue, 0)
        XCTAssertEqual(files.pausedByAfterAStart(try file(.loading, group: false, sender: false)), .none, "a person's file")
        XCTAssertEqual(files.pausedByAfterAStart(try file(.loading, group: true, sender: false)), .none, "ours")
    }

    // MARK: - KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): the tail of a BEGIN of v1

    private func hex(_ text: Any?) -> Data {
        let string = (text as? String) ?? ""
        var data = Data(capacity: string.count / 2)
        var index = string.startIndex
        while index < string.endIndex {
            let next = string.index(index, offsetBy: 2)
            data.append(UInt8(string[index..<next], radix: 16) ?? 0)
            index = next
        }
        return data
    }

    private func tailKind(_ name: Any?) -> OCTBeginTailKind? {
        switch name as? String {
            case "photo": return .photo
            case "video": return .video
            default: return nil
        }
    }

    func testATailIsWrittenByteForByteAndReadBack() throws {
        let c = try XCTUnwrap(try vectors()["beginTail"] as? [String: Any])
        let poster = hex(c["posterHex"])
        let tail = try XCTUnwrap(OCTBeginTail.write(kind: try XCTUnwrap(tailKind(c["kind"])),
                                                    width: c["width"] as? Int ?? 0, height: c["height"] as? Int ?? 0,
                                                    durationMs: UInt32(c["durationMs"] as? Int ?? 0), poster: poster))
        XCTAssertEqual(tail, hex(c["expectTailHex"]))
        let whole = hex(c["expectHex"])
        XCTAssertEqual(whole.count, c["expectLength"] as? Int)
        let read = try XCTUnwrap(OCTBeginTail.tail(begin: whole))
        XCTAssertEqual(read.kind, .video)
        XCTAssertEqual(read.width, 1920)
        XCTAssertEqual(read.height, 1080)
        XCTAssertEqual(read.durationMs, 3_723_000)
        XCTAssertEqual(read.poster, poster)
        // One side without the other is never written.
        XCTAssertNil(OCTBeginTail.write(kind: .photo, width: 1, height: 0, durationMs: 0, poster: nil))
    }

    func testASenderWritesWhatTheCapLets() throws {
        for one in try cases("beginTailWrite") {
            guard let kind = tailKind(one["kind"]) else {
                XCTAssertTrue(one["expectLength"] is NSNull, "\(one)")
                continue
            }
            let tail = OCTBeginTail.write(kind: kind, width: one["width"] as? Int ?? 0,
                                          height: one["height"] as? Int ?? 0,
                                          durationMs: UInt32(one["durationMs"] as? Int ?? 0),
                                          poster: Data(count: one["posterLength"] as? Int ?? 0))
            if let expect = one["expectLength"] as? Int {
                XCTAssertEqual(tail?.count, expect, "\(one)")
            } else {
                XCTAssertNil(tail, "\(one)")
            }
        }
    }

    func testAPosterIsCheckedBeforeAnyDecoder() throws {
        for one in try cases("posterChecks") {
            let what = one["what"] as? String ?? "?"
            let data = hex(one["hex"])
            XCTAssertEqual(OCTBeginTail.jpegMarkers(data), one["expectMarkers"] as? [String], what)
            let sides = one["expectSides"] as? [Int] ?? []
            XCTAssertEqual(OCTBeginTail.jpegSides(data), CGSize(width: sides.first ?? 0, height: sides.last ?? 0), what)
            let drawn = one["expectDrawn"] as? Bool ?? false
            XCTAssertEqual(OCTBeginTail.posterDrawn(data), drawn, what)
            // What fails a check never reaches the decoder: nothing is drawn of it.
            XCTAssertEqual(BeginTailPictures.blurred(poster: data) != nil, drawn, what)
        }
    }

    func testAReceiverIgnoresATailThatDoesNotHold() throws {
        let all = try cases("beginTailRead")
        XCTAssertGreaterThanOrEqual(all.count, 22)
        for one in all {
            let what = one["what"] as? String ?? "?"
            let tail = OCTBeginTail.tail(begin: hex(one["hex"]))
            guard let said = one["expect"] as? [String: Any] else {
                XCTAssertNil(tail, what)
                continue
            }
            let read = try XCTUnwrap(tail, what)
            XCTAssertEqual(read.kind, tailKind(said["kind"]), what)
            XCTAssertEqual(read.width, said["width"] as? Int, what)
            XCTAssertEqual(read.height, said["height"] as? Int, what)
            XCTAssertEqual(Int(read.durationMs), said["durationMs"] as? Int, what)
            XCTAssertEqual(read.poster, said["posterHex"] is NSNull ? nil : hex(said["posterHex"]), what)
        }
    }

    func testAPhotoOfOursGivesItsShapeAndAPoster() throws {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let picture = UIGraphicsImageRenderer(size: CGSize(width: 1200, height: 900), format: format).image { context in
            UIColor(red: 0.18, green: 0.52, blue: 0.67, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 1200, height: 600))
            UIColor(red: 0.27, green: 0.35, blue: 0.31, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 600, width: 1200, height: 300))
        }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("IMG_2041-\(UUID().uuidString).png")
        try XCTUnwrap(UIImagePNGRepresentation(picture)).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        let bytes = try XCTUnwrap(OCTBeginTail.tail(path: url.path, name: "IMG_2041.png"))
        var begin = Data(count: Int(OCTBeginTail.beginV1Length()))
        begin.replaceSubrange(0..<8, with: [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x12])
        begin.replaceSubrange(44..<56, with: Data("IMG_2041.png".utf8))
        let tail = try XCTUnwrap(OCTBeginTail.tail(begin: begin + bytes))
        XCTAssertEqual(tail.kind, .photo)
        XCTAssertEqual(tail.width, 1200)
        XCTAssertEqual(tail.height, 900)
        let poster = try XCTUnwrap(tail.poster)
        XCTAssertLessThanOrEqual(poster.count, Int(OCTBeginTail.posterMaxBytes()))
        XCTAssertEqual(OCTBeginTail.jpegSides(poster), CGSize(width: 160, height: 120))
        // Drawn blurred and dimmed a fifth: the sky of the photo in its top, darker, never black nor grey.
        let drawn = try XCTUnwrap(BeginTailPictures.blurred(poster: poster)?.cgImage)
        let pixels = ChatWallpaperPhotos.pixels(drawn)
        let top = pixels[(drawn.height / 6) * drawn.width + drawn.width / 2]
        let (red, green, blue) = (Int(top >> 24) & 0xFF, Int(top >> 16) & 0xFF, Int(top >> 8) & 0xFF)
        XCTAssertEqual(red, Int(0.18 * 255 * 0.8), accuracy: 12, "#\(String(top, radix: 16))")
        XCTAssertEqual(green, Int(0.52 * 255 * 0.8), accuracy: 12, "#\(String(top, radix: 16))")
        XCTAssertEqual(blue, Int(0.67 * 255 * 0.8), accuracy: 12, "#\(String(top, radix: 16))")
        XCTAssertNil(OCTBeginTail.tail(path: url.path, name: "notes.pdf"), "a file has no tail")
    }

    // MARK: - AVIF (12.12.2026, docs/LARGE-FILES.md 11.1)

    /// An AVIF of 16 by 12 pixels, made with libheif 1.23 (`heif-enc -A`): what goes as `photo_*.avif`.
    private static let avifHex =
        "0000001c6674797061766966000000006d696631617669666d696166000000e86d657461000000000000002168646c72" +
        "0000000000000000706963740000000000000000000000000000000022696c6f63000000004440000100010000000001" +
        "0c000100000000000000300000002369696e6600000000000100000015696e6665020000000001000061763031000000" +
        "000e7069746d0000000000010000006869707270000000496970636f0000000c6176314381004c0000000013636f6c72" +
        "6e636c780001000d000680000000146973706500000000000000100000000c0000000e7069786900000000010a000000" +
        "1769706d61000000000000000100010481020304000000386d64617412000a09180cfedaa021a0d08032211947878621" +
        "89a69a66804180bed04382c7d31e9f9fab980d91fce9faadda2588dc"

    /// An AVIF photo came as a file on every client: no list of photo names held avif. It is a photo where the device
    /// decodes it, iOS 16 and later, from its offer on; iOS 15 shows it as a file with its name.
    /// KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): an AVIF that came is a picture in its bubble, its preview and
    /// Copy Photo only where the device decodes it, by the rule, whatever the system's table of types says on iOS 15;
    /// the bubble asked the table alone.
    func testAnAVIFThatCameIsAPictureOnlyWhereTheDeviceDecodesIt() {
        XCTAssertTrue(ChatFileMediaLoader.isDrawnImage(uti: "public.avif", fileName: "photo_7f3a91c0.avif",
                                                       decodesAVIF: true))
        XCTAssertFalse(ChatFileMediaLoader.isDrawnImage(uti: "public.avif", fileName: "photo_7f3a91c0.avif",
                                                        decodesAVIF: false))
        // By its name too, whatever type it kept.
        XCTAssertFalse(ChatFileMediaLoader.isDrawnImage(uti: "public.image", fileName: "Holiday.AVIF",
                                                        decodesAVIF: false))
        // Every other image stays one where AVIF is not decoded; what is no image never is.
        XCTAssertTrue(ChatFileMediaLoader.isDrawnImage(uti: "public.heic", fileName: "IMG_0001.HEIC",
                                                       decodesAVIF: false))
        XCTAssertTrue(ChatFileMediaLoader.isDrawnImage(uti: "org.webmproject.webp", fileName: "sticker.webp",
                                                       decodesAVIF: false))
        XCTAssertTrue(ChatFileMediaLoader.isDrawnImage(uti: "public.jpeg", fileName: "a.jpg", decodesAVIF: false))
        XCTAssertFalse(ChatFileMediaLoader.isDrawnImage(uti: "com.adobe.pdf", fileName: "a.pdf", decodesAVIF: true))
        XCTAssertFalse(ChatFileMediaLoader.isDrawnImage(uti: nil, fileName: "a.jpg", decodesAVIF: true))
        // This device, by its own rule.
        XCTAssertEqual(ChatFileMediaLoader.isDrawnImage(uti: "public.avif", fileName: "x.avif"),
                       LargeFileRules.decodesAVIF)
    }

    func testAnAVIFIsAPhotoWhereTheDeviceDecodesIt() throws {
        XCTAssertEqual(LargeFileRules.kindBeforeBytes(of: "photo_7f3a91c0.avif", decodesAVIF: true), .photo)
        XCTAssertEqual(LargeFileRules.kindBeforeBytes(of: " Holiday.AVIF ", decodesAVIF: true), .photo)
        XCTAssertEqual(LargeFileRules.kindBeforeBytes(of: "photo_7f3a91c0.avif", decodesAVIF: false), .file)
        XCTAssertEqual(LargeFileRules.kindBeforeBytes(of: "x.webp", decodesAVIF: false), .photo)
        XCTAssertEqual(LargeFileRules.kindBeforeBytes(of: "notes.avif.txt", decodesAVIF: true), .file)
        // This simulator runs iOS 16 or later: it decodes AVIF, and the gallery takes one.
        XCTAssertTrue(LargeFileRules.decodesAVIF)
        XCTAssertEqual(LargeFileRules.kindBeforeBytes(of: "photo_7f3a91c0.avif"), .photo)
        XCTAssertEqual(ChatFileMediaLoader.drawnKind(uti: "public.avif", fileName: "photo_7f3a91c0.avif",
                                                     filePath: nil),
                       .photo, "the log and its viewer (FilePreviewControllerDataSource) take no AVIF for a photo")
        // Its bytes here: the system names it an image (the cells ask kUTTypeImage) and decodes it.
        // The same table as UTTypeCreatePreferredIdentifierForTag and UTTypeConformsTo of the cells.
        XCTAssertTrue(try XCTUnwrap(UTType(filenameExtension: "avif")).conforms(to: .image))
        var data = Data()
        var at = LargeFileRulesTests.avifHex.startIndex
        while at < LargeFileRulesTests.avifHex.endIndex {
            let next = LargeFileRulesTests.avifHex.index(at, offsetBy: 2)
            data.append(try XCTUnwrap(UInt8(LargeFileRulesTests.avifHex[at..<next], radix: 16)))
            at = next
        }
        let image = try XCTUnwrap(UIImage(data: data))
        XCTAssertEqual(image.size.width * image.scale, 16)
        XCTAssertEqual(image.size.height * image.scale, 12)
        // A name by its kind, as every client names it (tools/video-messages, docs/PUSH_PREVIEWS.md).
        XCTAssertTrue(VideoMessage.photoExtensions.contains("avif"))
        XCTAssertEqual(OCTPushPreview.kind(forFileName: "photo_7f3a91c0.avif"), kOCTPushPreviewKindPhoto)
    }

    /// KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): an SVG is a file on every client, before and after its bytes:
    /// by its type (public.svg-image) whatever its name, and by its name (.svg, .svgz, in any case) whatever type it
    /// kept, where AVIF is decoded and where it is not. The system draws no picture from such a file (UIImage), and
    /// the log took it for a picture by its type.
    func testAnSVGIsAFileByItsTypeOrItsName() {
        let svgs: [(uti: String, name: String?)] = [
            ("public.svg-image", "drawing.svg"),
            ("public.svg-image", "drawing"),
            ("public.svg-image", nil),
            ("public.image", "Plan.SVG"),
            ("public.png", "map.svgz"),
        ]
        for decodesAVIF in [true, false] {
            XCTAssertEqual(svgs.map { ChatFileMediaLoader.isDrawnImage(uti: $0.uti, fileName: $0.name,
                                                                       decodesAVIF: decodesAVIF) },
                           Array(repeating: false, count: svgs.count), "pictures, AVIF decoded: \(decodesAVIF)")
        }
        XCTAssertNil(ChatFileMediaLoader.drawnKind(uti: "public.svg-image", fileName: "drawing.svg", filePath: nil))
        // A picture whose name only holds the letters stays one.
        XCTAssertTrue(ChatFileMediaLoader.isDrawnImage(uti: "public.png", fileName: "drawing.svg.png",
                                                       decodesAVIF: false))
        XCTAssertTrue(ChatFileMediaLoader.isDrawnImage(uti: "public.jpeg", fileName: "svg", decodesAVIF: false))
        // Before its bytes it was a file, and stays one.
        XCTAssertEqual(LargeFileRules.kindBeforeBytes(of: "drawing.svg"), .file)
        XCTAssertEqual(LargeFileRules.kindBeforeBytes(of: "map.svgz"), .file)
    }

}
