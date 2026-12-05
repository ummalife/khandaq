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
        XCTAssertFalse(LargeFileRules.groupV2Send)
        XCTAssertEqual(AirFileLimits.groupCapBytes, LargeFileRules.v1GroupCapBytes)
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
            incomingComplete: { _, _, _, _, _, _, _, _ in },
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

    /// Sends the file at `path`; its result, or nil when it did not end in `timeout`.
    private func send(_ path: String, msgIdHex: String = String(repeating: "7f", count: 32),
                      with transfer: OCTNgcGroupFileTransfer, timeout: TimeInterval = 30) -> (success: Bool, code: Int)? {
        var result: (success: Bool, code: Int)?
        transfer.sendFile(atPath: path, groupNumber: 0, msgIdHex: msgIdHex, offered: nil, progress: nil) { success, error in
            result = (success, (error as NSError?)?.code ?? 0)
        }
        XCTAssertTrue(Self.within(seconds: timeout) { result != nil }, "the send did not end")
        return result
    }

    private func sparse(_ name: String, bytes: UInt64) throws -> String {
        let path = folder.appendingPathComponent(name).path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: nil))
        let handle = try FileHandle(forWritingTo: URL(fileURLWithPath: path))
        try handle.truncate(atOffset: bytes)
        try handle.close()
        return path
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
