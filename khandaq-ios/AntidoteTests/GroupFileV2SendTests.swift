// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a group file of ours over 200 MiB goes as v2 behind its
/// switch, read for its hash off the main thread, its BEGIN naming that and the hash of its notice for old members,
/// which goes once as an ordinary text right after the first BEGIN; its chunks and resends are of v2, and a REQUEST is
/// answered only in its version. The files are sparse, of zeros; the pace of the test never waits.
final class GroupFileV2SendTests: XCTestCase {
    private static let words = "\u{2068}course.mp4\u{2069} (209.7 MB): update Khandaq to get this file."
    private static let size = UInt64(LargeFileRules.v1GroupCapBytes) + 1
    private var folder: URL!
    private var logs: [SendLog] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("v2-send-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDown() {
        logs.forEach { $0.close() }
        logs = []
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    func testTheVersionOfAFileOfOursFollowsItsSizeAndTheSwitch() {
        let v1Cap = UInt64(LargeFileRules.v1GroupCapBytes)
        let cap = UInt64(LargeFileRules.capBytes)
        XCTAssertEqual(OCTLargeFileRules.sendVersion(size: 0, v2SendOn: true), 0)
        XCTAssertEqual(OCTLargeFileRules.sendVersion(size: v1Cap, v2SendOn: false), 1)
        XCTAssertEqual(OCTLargeFileRules.sendVersion(size: v1Cap + 1, v2SendOn: false), 0)
        XCTAssertEqual(OCTLargeFileRules.sendVersion(size: v1Cap + 1, v2SendOn: true), 2)
        XCTAssertEqual(OCTLargeFileRules.sendVersion(size: cap, v2SendOn: true), 2)
        XCTAssertEqual(OCTLargeFileRules.sendVersion(size: cap + 1, v2SendOn: true), 0)
        // MED-16: on since 1.4.42, every client taking v2 since 0.2.102; the picker's cap is the one cap.
        XCTAssertTrue(LargeFileRules.groupV2Send)
        XCTAssertEqual(AirFileLimits.groupCapBytes, LargeFileRules.capBytes)
        XCTAssertEqual(OCTLargeFileRules.sendVersion(size: v1Cap + 1, v2SendOn: LargeFileRules.groupV2Send), 2)
        XCTAssertEqual(OCTLargeFileRules.sendVersion(size: v1Cap, v2SendOn: LargeFileRules.groupV2Send), 1)
    }

    /// MED-16: the app hands its switch to objcTox, whose transfer sends by it.
    func testTheAppHandsItsSwitchToTheTransfer() throws {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        func source(_ path: String) throws -> String {
            return try String(contentsOf: root.appendingPathComponent(path), encoding: .utf8)
        }
        XCTAssertTrue(try source("Antidote/AutomationCoordinator.swift")
            .contains("submanagerGroups?.largeFileV2Send = LargeFileRules.groupV2Send"))
        XCTAssertTrue(try source("local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m")
            .contains("self.fileTransfer.v2SendOn = largeFileV2Send;"))
    }

    func testAFileReadForItsHashStopsWhenItIsCancelled() throws {
        let path = try sparse("stop.bin", bytes: 9 * 1024 * 1024)
        var asked = 0
        XCTAssertNil(OCTLargeFileRules.sha256(path: path, stop: {
            asked += 1
            return asked > 1
        }))
        XCTAssertEqual(OCTLargeFileRules.sha256(path: path, stop: { false }), OCTLargeFileRules.sha256(path: path))
    }

    func testNothingOver200MiBLeavesWithTheSwitchOff() throws {
        let path = try sparse("course.mp4", bytes: Self.size)
        let (transfer, log) = try sender(v2On: false)
        let result = send(path, with: transfer)
        XCTAssertEqual(result?.success, false)
        XCTAssertEqual(result?.code, 1, "too large")
        XCTAssertTrue(log.events.isEmpty, "\(log.events)")
    }

    func testAFileOverWhatEveryMemberTakesGoesAsV2WithItsHashAndItsNotice() throws {
        let path = try sparse("course.mp4", bytes: Self.size)
        let sha = try XCTUnwrap(OCTLargeFileRules.sha256(path: path))
        let (transfer, log) = try sender(v2On: true)
        let msgIdHex = String(repeating: "7a", count: 32)
        let result = send(path, msgIdHex: msgIdHex, with: transfer, timeout: 120)
        XCTAssertEqual(result?.success, true)

        // Its BEGIN, byte for byte; then the notice, then the members are told of the entry, then its chunks.
        let msgId = Data(repeating: 0x7A, count: 32)
        let notice = OCTLargeFileRules.noticeHash(text: Self.words)
        XCTAssertEqual(log.begin, OCTLargeFileRules.beginV2(msgId: msgId, name: "course.mp4", size: Self.size,
                                                             fileSha256: sha, noticeHash: notice, flags: 0))
        XCTAssertEqual(log.events.prefix(4), ["begin 2", "notice " + Self.words, "offer", "chunk 2"])
        XCTAssertEqual(log.events.filter { $0.hasPrefix("notice") }.count, 1)
        XCTAssertEqual(log.noticesSent.map { $0.msgIdHex }, [msgIdHex])
        XCTAssertEqual(log.noticesSent.first?.hash, notice)
        // Every chunk of v2, the last of what is left.
        let chunks = Int(LargeFileRules.chunks(Int64(Self.size)))
        XCTAssertEqual(log.chunkCount, chunks)
        XCTAssertEqual(log.chunkVersions, [2])
        XCTAssertEqual(log.lastChunkIndex, UInt32(chunks - 1))
        XCTAssertEqual(log.lastChunkLength, UInt32(Self.size - UInt64(chunks - 1) * UInt64(LargeFileRules.chunkPayload)))

        // A REQUEST of v1 for it is a client of before: nothing; one of v2 has its chunk again, of v2.
        log.reset()
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 3, peerPublicKeyHex: String(repeating: "C3", count: 32),
                                      data: Self.request(msgId: msgId, version: 1, indices: [0]))
        XCTAssertFalse(Self.within(seconds: 1) { log.chunkCount > 0 }, "a REQUEST of v1 answered")
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 3, peerPublicKeyHex: String(repeating: "C3", count: 32),
                                      data: Self.request(msgId: msgId, version: 2, indices: [0]))
        XCTAssertTrue(Self.within(seconds: 5) { log.chunkCount > 0 }, "a REQUEST of v2 not answered")
        XCTAssertEqual(log.chunkVersions, [2])
    }

    func testANoticeThatWentBeforeGoesNoMoreAndNoBeginGoesWithoutItsWords() throws {
        let path = try sparse("course.mp4", bytes: Self.size)
        // It went in a run before: the BEGIN still names its hash, and no second notice goes.
        let (transfer, log) = try sender(v2On: true, went: true)
        log.cancelAfterFirstChunk = { transfer.cancelSend(forMsgIdHex: String(repeating: "7b", count: 32)) }
        _ = send(path, msgIdHex: String(repeating: "7b", count: 32), with: transfer, timeout: 60)
        XCTAssertEqual(log.events.first, "begin 2")
        XCTAssertFalse(log.events.contains { $0.hasPrefix("notice") }, "\(log.events.prefix(4))")
        XCTAssertEqual(log.begin?.count, 355)
        if let begin = log.begin, begin.count == 355 {
            XCTAssertEqual(begin.subdata(in: 347 ..< 355), OCTLargeFileRules.noticeHash(text: Self.words))
        }

        // Without words for the notice nothing goes.
        let (silent, quiet) = try sender(v2On: true, words: nil)
        let result = send(path, msgIdHex: String(repeating: "7c", count: 32), with: silent)
        XCTAssertEqual(result?.success, false)
        XCTAssertTrue(quiet.events.isEmpty, "\(quiet.events)")
    }

    func testAFileOfOursOfV2AMemberAsksForAfterARestartIsReadAgainForItsHash() throws {
        let path = try sparse("course.mp4", bytes: Self.size)
        let sha = try XCTUnwrap(OCTLargeFileRules.sha256(path: path))
        let (transfer, log) = try sender(v2On: true)
        transfer.sentFileLookupBlock = { _, _, reply in reply(path) }
        let msgId = Data(repeating: 0x7D, count: 32)
        // The whole file, asked in v2 by a member that has nothing of it: its BEGIN goes to it alone.
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 4, peerPublicKeyHex: String(repeating: "D4", count: 32),
                                      data: Self.request(msgId: msgId, version: 2, indices: []))
        XCTAssertTrue(Self.within(seconds: 30) { log.privateBegin != nil }, "no BEGIN to the member")
        XCTAssertEqual(log.privateBegin, OCTLargeFileRules.beginV2(msgId: msgId, name: "course.mp4", size: Self.size,
                                                                   fileSha256: sha,
                                                                   noticeHash: OCTLargeFileRules.noticeHash(text: Self.words),
                                                                   flags: 0))
        XCTAssertFalse(log.events.contains { $0.hasPrefix("notice") }, "no notice with a BEGIN again")
        transfer.cancelSend(forMsgIdHex: msgId.map { String(format: "%02x", $0) }.joined())
    }

    /// KHANDAQ (X-5, docs/LARGE-FILES.md section 2): a file of ours of one packet goes again to a member who asks for it
    /// (a tap in Khandaq Community, where nothing comes by itself), as on Android and the desktop: its BEGIN and its one
    /// chunk, of v1, to that member alone, read again from the file. It was kept only when it went in chunks, so the tap
    /// brought nothing.
    func testAFileOfOnePacketOfOursGoesAgainToAMemberWhoAsksForIt() throws {
        let path = try written("note.txt", bytes: 10_000)
        let (transfer, log) = try sender(v2On: false)
        let msgIdHex = String(repeating: "71", count: 32)
        XCTAssertEqual(send(path, msgIdHex: msgIdHex, with: transfer)?.success, true)
        XCTAssertEqual(log.chunkCount, 0, "a file of one packet went in chunks")

        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 4, peerPublicKeyHex: String(repeating: "D4", count: 32),
                                      data: Self.request(msgId: Data(repeating: 0x71, count: 32), version: 1, indices: []))
        XCTAssertTrue(Self.within(seconds: 10) { log.chunkCount == 1 }, "the member who asked got nothing")
        XCTAssertEqual(log.privateBegin?[7], 0x12)
        XCTAssertEqual(log.privateBegin?[6], 1)
        XCTAssertEqual(log.lastChunkIndex, 0)
        XCTAssertEqual(log.lastChunkLength, 10_000)
        XCTAssertEqual(log.chunkVersions, [1])
    }

    /// KHANDAQ (X-5): one of one packet the app finds ours (after a restart, from the history) goes again too.
    func testAFileOfOnePacketOfOursFromBeforeARestartGoesAgain() throws {
        let path = try written("note.txt", bytes: 12_000)
        let (transfer, log) = try sender(v2On: false)
        transfer.sentFileLookupBlock = { _, _, reply in reply(path) }
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 5, peerPublicKeyHex: String(repeating: "E5", count: 32),
                                      data: Self.request(msgId: Data(repeating: 0x72, count: 32), version: 1, indices: []))
        XCTAssertTrue(Self.within(seconds: 10) { log.chunkCount == 1 }, "a file of one packet from before was refused")
        XCTAssertNotNil(log.privateBegin)
        XCTAssertEqual(log.lastChunkLength, 12_000)
    }

    /// KHANDAQ (X-5, docs/LARGE-FILES.md section 2): a file of one packet the rule does not take keeps nothing, as one
    /// in chunks: its row waits for a tap, which asks its sender, and the BEGIN and the chunk the sender answers with
    /// bring it whole. It was written whatever the rule said.
    func testAFileOfOnePacketTheRuleDoesNotTakeWaitsForATapThatBringsIt() throws {
        let content = Data((0 ..< 9_000).map { UInt8($0 % 251) })
        let source = folder.appendingPathComponent("source.bin")
        try content.write(to: source)
        let received = folder.appendingPathComponent("received", isDirectory: true)
        try FileManager.default.createDirectory(at: received, withIntermediateDirectories: true)
        let lock = NSLock()
        var waits: [(name: String, size: UInt64)] = []
        var complete: [String] = []
        var asks: [Data] = []
        let receiving = OCTNgcGroupFileTransfer(
            sendPacketBlock: { _, packet, _ in
                lock.lock()
                asks.append(packet)
                lock.unlock()
                return true
            },
            incomingFilesDirectory: { _ in received.path },
            incomingBegin: nil,
            incomingComplete: { _, _, _, _, path, _, _, _, _ in
                lock.lock()
                complete.append(path)
                lock.unlock()
            },
            transferProgressBlock: nil)
        receiving.incomingTakesFileBlock = { _, _, _, _, _ in false }
        receiving.incomingWaitsTapBlock = { _, _, _, name, _, size, _, _, _ in
            lock.lock()
            waits.append((name, size))
            lock.unlock()
        }
        func locked<T>(_ body: () -> T) -> T {
            lock.lock()
            defer {
                lock.unlock()
            }
            return body()
        }
        let author = String(repeating: "A1", count: 32)
        let msgId = Data(repeating: 0x73, count: 32)
        let msgIdHex = String(repeating: "73", count: 32)

        // The file as every member gets it, in one packet, and the rule does not take it.
        receiving.handleIncomingPacket(withGroupNumber: 0, peerId: 9, peerPublicKeyHex: author,
                                       data: Self.single(msgId: msgId, name: "source.bin", content: content))
        XCTAssertTrue(Self.within(seconds: 5) { locked { !waits.isEmpty } }, "no row waits for a tap")
        XCTAssertEqual(locked { waits.first?.name }, "source.bin")
        XCTAssertEqual(locked { waits.first?.size }, 9_000)
        XCTAssertFalse(Self.within(seconds: 1) { locked { !complete.isEmpty } }, "a file the rule does not take was written")
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: received.path), [])

        // Its author sent it and kept it; the tap asks the group, and the author answers that member alone.
        let (sending, _) = try sender(v2On: false)
        XCTAssertEqual(send(source.path, msgIdHex: msgIdHex, with: sending)?.success, true)
        sending.sendPrivatePacketBlock = { _, _, packet, _ in
            receiving.handleIncomingPacket(withGroupNumber: 0, peerId: 9, peerPublicKeyHex: author, data: packet)
            return true
        }
        receiving.fetchIncomingFile(withGroupNumber: 0, senderPublicKeyHex: author, fileName: "source.bin", fileSize: 9_000,
                                    msgIdHex: msgIdHex)
        XCTAssertTrue(Self.within(seconds: 5) { locked { asks.contains { $0.count > 7 && $0[7] == 0x14 } } },
                      "the tap asked nothing")
        for ask in locked({ asks.filter { $0.count > 7 && $0[7] == 0x14 } }) {
            sending.handleIncomingPacket(withGroupNumber: 0, peerId: 3, peerPublicKeyHex: String(repeating: "B2", count: 32),
                                         data: ask)
        }
        XCTAssertTrue(Self.within(seconds: 10) { locked { !complete.isEmpty } }, "the tap brought nothing")
        XCTAssertEqual(try Data(contentsOf: URL(fileURLWithPath: try XCTUnwrap(locked { complete.first }))), content)
    }

    /// KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12, vectors singleCreated and beginCreated): a file of ours says the
    /// time of its row in its one packet, in its BEGIN of v1 and in the BEGIN that goes again to a member who asks for
    /// it, byte for byte as every client writes them; one sent without the time of a row says none.
    func testEveryPacketThatStartsAFileOfOursSaysTheTimeOfItsRow() throws {
        let vectors = try Self.largeFileVectors()
        let single = try XCTUnwrap(vectors["singleCreated"] as? [String: Any])
        let msgIdHex = try XCTUnwrap(single["msgIdHex"] as? String)
        let voice = folder.appendingPathComponent(try XCTUnwrap(single["name"] as? String))
        try Self.bytes(try XCTUnwrap(single["dataHex"] as? String)).write(to: voice)
        let (transfer, log) = try sender(v2On: false)
        XCTAssertEqual(send(voice.path, msgIdHex: msgIdHex, sentAt: try Self.seconds(single["sentMs"]), with: transfer)?.success,
                       true)
        XCTAssertEqual(log.single.map(Self.hex), single["expectHex"] as? String)
        // A member who asks for it again gets a BEGIN that says the same time.
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 4, peerPublicKeyHex: String(repeating: "D4", count: 32),
                                      data: Self.request(msgId: Self.bytes(msgIdHex), version: 1, indices: []))
        XCTAssertTrue(Self.within(seconds: 10) { log.privateBegin != nil }, "no BEGIN to the member who asked")
        XCTAssertEqual(log.privateBegin.map { Self.hex($0.subdata(in: 40 ..< 44)) }, "6b210898")

        // A file in chunks: its BEGIN of v1, before the tail a picture may add (section 11.3).
        let begin = try XCTUnwrap(vectors["beginCreated"] as? [String: Any])
        let lesson = try sparse(try XCTUnwrap(begin["name"] as? String),
                                bytes: UInt64(try XCTUnwrap(begin["size"] as? NSNumber).int64Value))
        let beginId = try XCTUnwrap(begin["msgIdHex"] as? String)
        let (chunked, chunks) = try sender(v2On: false)
        chunks.cancelAfterFirstChunk = { chunked.cancelSend(forMsgIdHex: beginId) }
        _ = send(lesson, msgIdHex: beginId, sentAt: try Self.seconds(begin["sentMs"]), with: chunked, timeout: 60)
        let expected = try XCTUnwrap(begin["expectHex"] as? String)
        XCTAssertEqual(chunks.begin.map { Self.hex($0.prefix(315)) }, expected)

        // Without the time of a row: none.
        let (untimed, quiet) = try sender(v2On: false)
        XCTAssertEqual(send(voice.path, msgIdHex: String(repeating: "7e", count: 32), with: untimed)?.success, true)
        XCTAssertEqual(quiet.single.map { Self.hex($0.subdata(in: 40 ..< 44)) }, "00000000")
    }

    /// KHANDAQ (GRP-24, section 12): a file of ours the app gives back after a restart says, in the BEGIN a member who
    /// asks for it gets, the time of its row the app gives with it (sentFileTimeBlock); none without one.
    func testAFileOfOursGivenBackAfterARestartSaysTheTimeOfItsRowAgain() throws {
        for (time, expected) in [(1_797_327_000.123 as TimeInterval?, "6b210898"), (nil, "00000000")] {
            let path = try written("note-\(expected).txt", bytes: 12_000)
            let (transfer, log) = try sender(v2On: false)
            transfer.sentFileLookupBlock = { _, _, reply in reply(path) }
            if let time = time {
                transfer.sentFileTimeBlock = { _, _ in time }
            }
            transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 5, peerPublicKeyHex: String(repeating: "E5", count: 32),
                                          data: Self.request(msgId: Data(repeating: 0x74, count: 32), version: 1, indices: []))
            XCTAssertTrue(Self.within(seconds: 10) { log.privateBegin != nil }, "no BEGIN to the member who asked")
            XCTAssertEqual(log.privateBegin.map { Self.hex($0.subdata(in: 40 ..< 44)) }, expected)
        }
    }

    func testTheNoticeIsWordedInTheLanguageOfTheAppAndReadsLikeOne() {
        let saved = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        let savedApple = UserDefaults.standard.object(forKey: "AppleLanguages")
        defer {
            UserDefaults.standard.set(saved, forKey: AppLanguage.storageKey)
            UserDefaults.standard.set(savedApple, forKey: "AppleLanguages")
            AppLanguage.applyAtLaunch()
        }
        for language in ["en", "ru", "ar", "zh"] {
            AppLanguage.set(language)
            let size = AirByteSize.text(1_200_000_000)
            let expected = ["en": "\u{2068}course.mp4\u{2069} (\(size)): update Khandaq to get this file.",
                            "ru": "\u{2068}course.mp4\u{2069} (\(size)): обновите Khandaq, чтобы получить этот файл.",
                            "zh": "\u{2068}course.mp4\u{2069}（\(size)）：请更新 Khandaq 以接收此文件。"]
            let text = LargeFileNotices.noticeText(fileName: "course.mp4", bytes: 1_200_000_000)
            XCTAssertTrue(LargeFileNotices.looksLikeNotice(text), "\(language): \(text)")
            if let wanted = expected[language] {
                XCTAssertEqual(text, wanted)
            }
        }
    }

    // MARK: - Helpers

    /// What a sender of the test sent, kept small: the BEGIN, the order of the first events, and of the chunks their
    /// count, versions and the last. Written on the transfer's queues, read on the main thread; closed as a test ends.
    final class SendLog {
        private let lock = NSLock()
        private var open = true
        private var storedEvents: [String] = []
        private var storedBegin: Data?
        private var storedPrivateBegin: Data?
        private var storedSingle: Data?
        private var count = 0
        private var versions = Set<UInt8>()
        private var lastIndex: UInt32 = 0
        private var lastLength: UInt32 = 0
        private var sent: [(msgIdHex: String, hash: Data)] = []
        var cancelAfterFirstChunk: (() -> Void)?

        private func locked<T>(_ body: () -> T) -> T {
            lock.lock()
            defer {
                lock.unlock()
            }
            return body()
        }

        var events: [String] { return locked { storedEvents } }
        var begin: Data? { return locked { storedBegin } }
        var privateBegin: Data? { return locked { storedPrivateBegin } }
        /// KHANDAQ (GRP-24): the first file of one packet (01 11) that went to the group.
        var single: Data? { return locked { storedSingle } }
        var chunkCount: Int { return locked { count } }
        var chunkVersions: [UInt8] { return locked { versions.sorted() } }
        var lastChunkIndex: UInt32 { return locked { lastIndex } }
        var lastChunkLength: UInt32 { return locked { lastLength } }
        var noticesSent: [(msgIdHex: String, hash: Data)] { return locked { sent } }

        func packet(_ data: Data, toPeer: Bool) {
            guard data.count > 7 else {
                return
            }
            var firstChunk = false
            locked {
                guard open else {
                    return
                }
                switch data[7] {
                    case 0x11:
                        if !toPeer {
                            storedSingle = storedSingle ?? data
                        }
                    case 0x12:
                        if toPeer {
                            storedPrivateBegin = storedPrivateBegin ?? data
                        }
                        else {
                            storedBegin = storedBegin ?? data
                        }
                        if storedEvents.count < 8 {
                            storedEvents.append("begin \(data[6])")
                        }
                    case 0x13:
                        firstChunk = count == 0
                        count += 1
                        versions.insert(data[6])
                        if data.count >= 48 {
                            lastIndex = data.subdata(in: 40 ..< 44).reduce(0) { $0 << 8 | UInt32($1) }
                            lastLength = data.subdata(in: 44 ..< 48).reduce(0) { $0 << 8 | UInt32($1) }
                        }
                        if storedEvents.count < 8 && firstChunk {
                            storedEvents.append("chunk \(data[6])")
                        }
                    default:
                        break
                }
            }
            if firstChunk {
                cancelAfterFirstChunk?()
            }
        }

        func event(_ text: String) {
            locked {
                if open && storedEvents.count < 8 {
                    storedEvents.append(text)
                }
            }
        }

        func noticeSent(_ msgIdHex: String, _ hash: Data) {
            locked {
                if open {
                    sent.append((msgIdHex, hash))
                }
            }
        }

        func reset() {
            locked {
                storedEvents = []
                count = 0
                versions = []
            }
        }

        func close() {
            locked {
                open = false
            }
            cancelAfterFirstChunk = nil
        }
    }

    /// A sender of group files to group 0 whose pace never waits; nil words, none for the notice.
    private func sender(v2On: Bool, went: Bool = false,
                        words: String? = GroupFileV2SendTests.words) throws -> (OCTNgcGroupFileTransfer, SendLog) {
        let log = SendLog()
        logs.append(log)
        let directory = folder.path
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { _, packet, _ in
                log.packet(packet, toPeer: false)
                return true
            },
            incomingFilesDirectory: { _ in directory },
            incomingBegin: nil,
            incomingComplete: { _, _, _, _, _, _, _, _, _ in },
            transferProgressBlock: nil)
        // A core without the sender of v2 would stop the app the tests run in: such a one fails here instead.
        for setter in ["setV2SendOn:", "setLargeFileNoticeTextBlock:", "setLargeFileNoticeWentBlock:",
                       "setLargeFileNoticeSendBlock:", "setLargeFileNoticeSentBlock:", "setNowMsBlock:", "setSleepMsBlock:"]
            where !transfer.responds(to: NSSelectorFromString(setter)) {
            throw XCTSkip("the transfer has no \(setter)")
        }
        transfer.sendPrivatePacketBlock = { _, _, packet, _ in
            log.packet(packet, toPeer: true)
            return true
        }
        var clock: UInt64 = 1_000_000
        let clockLock = NSLock()
        transfer.nowMsBlock = {
            clockLock.lock()
            defer {
                clockLock.unlock()
            }
            clock += 60_000
            return clock
        }
        transfer.sleepMsBlock = { _ in }
        transfer.v2SendOn = v2On
        transfer.largeFileNoticeTextBlock = { _, _ in words }
        transfer.largeFileNoticeWentBlock = { _ in went }
        transfer.largeFileNoticeSendBlock = { _, text in
            log.event("notice " + text)
            return true
        }
        transfer.largeFileNoticeSentBlock = { _, msgIdHex, hash in log.noticeSent(msgIdHex, hash) }
        transfer.offerSentBlock = { _, _, _ in log.event("offer") }
        return (transfer, log)
    }

    /// Sends the file at `path`, saying `sentAt` (KHANDAQ GRP-24) when one is given; its result, or nil when it did not
    /// end in `timeout`.
    private func send(_ path: String, msgIdHex: String = String(repeating: "7f", count: 32), sentAt: TimeInterval? = nil,
                      with transfer: OCTNgcGroupFileTransfer, timeout: TimeInterval = 30) -> (success: Bool, code: Int)? {
        var result: (success: Bool, code: Int)?
        let done: (Bool, Error?) -> Void = { success, error in
            result = (success, (error as NSError?)?.code ?? 0)
        }
        if let sentAt = sentAt {
            transfer.sendFile(atPath: path, groupNumber: 0, msgIdHex: msgIdHex, sentAt: sentAt, offered: nil, progress: nil,
                              completion: done)
        }
        else {
            transfer.sendFile(atPath: path, groupNumber: 0, msgIdHex: msgIdHex, offered: nil, progress: nil, completion: done)
        }
        XCTAssertTrue(Self.within(seconds: timeout) { result != nil }, "the send did not end")
        return result
    }

    /// A file of `bytes` bytes that are not all zero, as a file of one packet is sent whole.
    private func written(_ name: String, bytes: Int) throws -> String {
        let path = folder.appendingPathComponent(name).path
        try Data((0 ..< bytes).map { UInt8($0 % 241) }).write(to: URL(fileURLWithPath: path))
        return path
    }

    private func sparse(_ name: String, bytes: UInt64) throws -> String {
        let path = folder.appendingPathComponent(name).path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: nil))
        let handle = try FileHandle(forWritingTo: URL(fileURLWithPath: path))
        try handle.truncate(atOffset: bytes)
        try handle.close()
        return path
    }

    /// A file of one packet (01 11) of `msgId`, as its sender writes it.
    private static func single(msgId: Data, name: String, content: Data) -> Data {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x11])
        packet.append(msgId)
        packet.append(Data(count: 4))
        var nameBytes = Data(name.utf8)
        nameBytes.append(Data(count: 255 - nameBytes.count))
        packet.append(nameBytes)
        packet.append(content)
        return packet
    }

    /// A REQUEST (02 14 or 01 14) of `msgId` for `indices`; none asks for the whole file.
    private static func request(msgId: Data, version: UInt8, indices: [UInt32]) -> Data {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, version, 0x14])
        packet.append(msgId)
        packet.append(withUnsafeBytes(of: UInt32(indices.count).bigEndian) { Data($0) })
        for index in indices {
            packet.append(withUnsafeBytes(of: index.bigEndian) { Data($0) })
        }
        return packet
    }

    /// KHANDAQ (GRP-24): the vectors of tools/large-files.
    private static func largeFileVectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/large-files/large_file_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    /// Milliseconds of the vectors as the seconds a row keeps.
    private static func seconds(_ value: Any?) throws -> TimeInterval {
        return Double(try XCTUnwrap(value as? NSNumber).int64Value) / 1000
    }

    /// The bytes of `hex`; empty when it is not hex (a test never traps).
    private static func bytes(_ hex: String) -> Data {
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

    private static func hex(_ data: Data) -> String {
        return data.map { String(format: "%02x", $0) }.joined()
    }

    /// Whether `condition` holds within `seconds`, the main run loop turning meanwhile.
    private static func within(seconds: TimeInterval, _ condition: () -> Bool) -> Bool {
        let deadline = Date().addingTimeInterval(seconds)
        while !condition() {
            if Date() >= deadline {
                return false
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
        return true
    }
}
