// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (29.11.2026, owner: the files sent from the desktop did not reach the phones of a group): the packets a desktop
 sends into a group for a file, through the receiver of this app (objcTox OCTNgcGroupFileTransfer), as the custom packet
 callback hands them over. The bytes are the desktop's: built here by the TRIfA layout, they hash to the digests that the
 desktop's test TestCoreGroupFile::theFilesOfOursGoAsThePhonesReadThem pins for what its own builders make
 (Core::groupFilePackets). One file of one packet (0x11, 16 bytes), and one of a BEGIN (0x12) and two chunks (0x13), the
 last one short (37001 bytes). The create time of both is zero, as the desktop sends it.
 */
final class GroupFileFromDesktopTests: XCTestCase {
    private static let desktopKey = "D35C0000000000000000000000000000000000000000000000000000000000D3"
    private static let fileIdHex = "000102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F"
    private static let chunkPayload = 37000 - 48

    private struct Arrival {
        let name: String
        let path: String
        let size: UInt64
        let msgIdHex: String
        let sender: String?
    }

    private var incoming: URL!
    private var bed: GroupTestBed?
    private var dataSource: MemberPacketsDataSource?
    private var groups: OCTSubmanagerGroupsImpl?

    override func setUpWithError() throws {
        try super.setUpWithError()
        incoming = FileManager.default.temporaryDirectory
            .appendingPathComponent("GroupFileFromDesktopTests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: incoming, withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws {
        groups = nil
        dataSource = nil
        bed?.remove()
        bed = nil
        try? FileManager.default.removeItem(at: incoming)
        try super.tearDownWithError()
    }

    func testTheFilesOfADesktopArriveWhole() throws {
        let note = Self.content(count: 16, multiplier: 7, offset: 3, modulus: 256)
        let photo = Self.content(count: 37001, multiplier: 31, offset: 11, modulus: 251)
        let notePackets = Self.packets(name: "note.txt", data: note)
        let photoPackets = Self.packets(name: "photo.jpg", data: photo)
        XCTAssertEqual(notePackets.map(Self.sha256Hex), [
            "c2ccbc2bd5b305716ed2913f232bb667cf8d70e3a26043d7f8da21362acb5d6e",
        ])
        XCTAssertEqual(photoPackets.map(Self.sha256Hex), [
            "db2d20ccc472357ae6e1b489579fd3566b66a2d10faced52810aafd4de8e741c",
            "93c9d4f05b80942220fd3b3a0fca4ab2a4a92cbd9201362cbf72d44cd0e71827",
            "7493337e6b4636b12bc459605031d901783be7dd0a9b5e7c39fa2469ac2c32d7",
        ])

        var begun: [String] = []
        var arrivals: [Arrival] = []
        var packetsSent = 0
        let arrived = expectation(description: "both files of the desktop are complete")
        arrived.expectedFulfillmentCount = 2
        let directory = incoming.path
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { _, _, _ in
                packetsSent += 1
                return true
            },
            incomingFilesDirectory: { _ in directory },
            incomingBegin: { _, _, _, fileName, _, _, _, _, _ in
                begun.append(fileName)
            },
            incomingComplete: { _, _, sender, fileName, filePath, fileSize, msgIdHex, _, _ in
                arrivals.append(Arrival(name: fileName, path: filePath, size: fileSize, msgIdHex: msgIdHex,
                                        sender: sender))
                arrived.fulfill()
            },
            transferProgressBlock: nil)
        transfer.sendPrivatePacketBlock = { _, _, _, _ in
            packetsSent += 1
            return true
        }

        // The desktop sends each to the whole group (tox_group_send_custom_packet); the app hands each to the
        // transfer from its custom packet callback, on the main thread.
        for packet in notePackets + photoPackets {
            transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                          data: packet)
        }
        wait(for: [arrived], timeout: 15)

        XCTAssertEqual(begun, ["photo.jpg"])
        XCTAssertEqual(arrivals.map { $0.name }, ["note.txt", "photo.jpg"])
        XCTAssertEqual(arrivals.map { $0.size }, [16, 37001])
        XCTAssertEqual(arrivals.map { $0.msgIdHex.uppercased() }, [Self.fileIdHex, Self.fileIdHex])
        XCTAssertEqual(arrivals.map { $0.sender }, [Self.desktopKey, Self.desktopKey])
        XCTAssertEqual(arrivals.count, 2)
        if arrivals.count == 2 {
            XCTAssertEqual(FileManager.default.contents(atPath: arrivals[0].path), note)
            XCTAssertEqual(FileManager.default.contents(atPath: arrivals[1].path), photo)
        }
        // Every chunk came: nothing of the photo was asked for again.
        XCTAssertEqual(packetsSent, 0)
    }

    // MARK: - A file left to a tap (KHANDAQ, inbox #106, task 14)

    /// A file of a member that the downloads rule does not take keeps nothing at its BEGIN: no assembly, no hidden file, no
    /// chunk; its row waits for a tap. The tap fetches it: its assembly is made, bound to its sender's key, and the group is
    /// asked for the whole file with a REQUEST of 44 bytes and a count of 0, as every client answers it; the chunks its
    /// sender sends then complete it. Cancel stops it: what came goes, and its chunks are kept no more.
    func testAFileLeftToATapKeepsNothingUntilItIsFetchedAndStopsOnCancel() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 13, offset: 5, modulus: 251)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let directory = incoming.path
        let beganAgain = expectation(description: "the fetch opens the assembly")
        let arrived = expectation(description: "the fetched file is complete")
        // What the transfer tells the test; once the test has ended its late callbacks touch nothing, and each
        // expectation is fulfilled once at most, whatever the transfer does (the host must never abort).
        let log = TransferLog()
        defer {
            log.close()
        }
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { _, packet, _ in
                if packet.count > 7 && packet[7] == 0x14 {
                    log.addRequest(packet)
                }
                return true
            },
            incomingFilesDirectory: { _ in directory },
            incomingBegin: { _, _, _, fileName, _, _, _, _, _ in
                guard log.isOpen else {
                    return
                }
                log.begun.append(fileName)
                if fileName == "photo.jpg" && !log.photoBegan {
                    log.photoBegan = true
                    beganAgain.fulfill()
                }
            },
            incomingComplete: { _, _, sender, fileName, filePath, fileSize, msgIdHex, _, _ in
                guard log.isOpen else {
                    return
                }
                log.arrivals.append(Arrival(name: fileName, path: filePath, size: fileSize, msgIdHex: msgIdHex,
                                            sender: sender))
                if fileName == "photo.jpg" && !log.photoArrived {
                    log.photoArrived = true
                    arrived.fulfill()
                }
            },
            transferProgressBlock: nil)
        transfer.incomingTakesFileBlock = { _, _, _, _, _ in false }
        transfer.incomingWaitsTapBlock = { _, _, _, fileName, _, fileSize, _, _, _ in
            guard log.isOpen else {
                return
            }
            log.waiting.append((fileName, fileSize))
        }

        for packet in packets {
            transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                          data: packet)
        }
        Self.drain(transfer)
        XCTAssertEqual(log.waiting.map { $0.0 }, ["photo.jpg"])
        XCTAssertEqual(log.waiting.map { $0.1 }, [UInt64(photo.count)])
        XCTAssertEqual(log.begun, [])
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: directory), [])

        // Accept: the whole file is asked for, and the chunks its sender sends again complete it.
        transfer.fetchIncomingFile(withGroupNumber: 0, senderPublicKeyHex: Self.desktopKey, fileName: "photo.jpg",
                                   fileSize: UInt64(photo.count), msgIdHex: Self.fileIdHex)
        wait(for: [beganAgain], timeout: 10)
        XCTAssertEqual(log.begun, ["photo.jpg"])
        // The transfer tells of the begin on the main thread, then asks on its own queue: under load the begin came
        // first and the request was not there yet.
        let asked = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in !log.requests.isEmpty }, object: nil)
        wait(for: [asked], timeout: 10)
        let requests = log.requests
        XCTAssertEqual(requests.count, 1)
        XCTAssertEqual(requests.first?.count, 44)
        XCTAssertEqual(requests.first?.suffix(4), Data(count: 4))
        // A chunk of anyone else is not taken.
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 2,
                                      peerPublicKeyHex: String(repeating: "AB", count: 32), data: packets[1])
        for packet in packets.dropFirst() {
            transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                          data: packet)
        }
        wait(for: [arrived], timeout: 15)
        XCTAssertEqual(log.arrivals.count, 1)
        if let arrival = log.arrivals.first {
            XCTAssertEqual(FileManager.default.contents(atPath: arrival.path), photo)
        }

        // Cancel on a file that comes: what came goes, and its next chunks find nothing to go to.
        let other = Self.content(count: 2 * Self.chunkPayload + 9, multiplier: 3, offset: 1, modulus: 255)
        let otherPackets = Self.packets(name: "other.bin", data: other).map { Self.withFileId(0x40, $0) }
        transfer.incomingTakesFileBlock = nil
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                      data: otherPackets[0])
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                      data: otherPackets[1])
        Self.drain(transfer)
        let otherIdHex = String(repeating: "40", count: 32)
        transfer.stopIncomingFile(withGroupNumber: 0, msgIdHex: otherIdHex)
        Self.drain(transfer)
        for packet in otherPackets.dropFirst(2) {
            transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                          data: packet)
        }
        Self.drain(transfer)
        XCTAssertEqual(log.begun, ["photo.jpg", "other.bin"])
        XCTAssertEqual(log.arrivals.map { $0.name }, ["photo.jpg"])
        let left = try FileManager.default.contentsOfDirectory(atPath: directory).filter { $0.hasSuffix(".part") }
        XCTAssertEqual(left, [])
    }

    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 4): the part of a member's file that comes stays out of the iCloud
    /// backup; the file it becomes is in it, like any other.
    func testThePartOfAMembersFileIsOutOfTheBackupAndTheFileItBecomesIsIn() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 9, multiplier: 17, offset: 2, modulus: 251)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let directory = incoming.path
        let arrived = expectation(description: "the file is complete")
        let log = TransferLog()
        defer {
            log.close()
        }
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { _, _, _ in true },
            incomingFilesDirectory: { _ in directory },
            incomingBegin: { _, _, _, _, _, _, _, _, _ in },
            incomingComplete: { _, _, sender, fileName, filePath, fileSize, msgIdHex, _, _ in
                guard log.isOpen, !log.photoArrived else {
                    return
                }
                log.photoArrived = true
                log.arrivals.append(Arrival(name: fileName, path: filePath, size: fileSize, msgIdHex: msgIdHex,
                                            sender: sender))
                arrived.fulfill()
            },
            transferProgressBlock: nil)
        transfer.sendPrivatePacketBlock = { _, _, _, _ in true }

        for packet in packets.dropLast() {
            transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                          data: packet)
        }
        Self.drain(transfer)
        let parts = try FileManager.default.contentsOfDirectory(atPath: directory).filter { $0.hasSuffix(".part") }
        XCTAssertEqual(parts.count, 1, "\(parts)")
        for part in parts {
            XCTAssertEqual(try Self.excludedFromBackup((directory as NSString).appendingPathComponent(part)), true)
        }

        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                      data: try XCTUnwrap(packets.last))
        wait(for: [arrived], timeout: 15)
        let path = try XCTUnwrap(log.arrivals.first?.path)
        XCTAssertEqual(FileManager.default.contents(atPath: path), photo)
        XCTAssertEqual(try Self.excludedFromBackup(path), false, "a file that came is in the backup like any other")
    }

    /// Whether the file at `path` is kept out of the iCloud backup.
    private static func excludedFromBackup(_ path: String) throws -> Bool? {
        return try URL(fileURLWithPath: path).resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup
    }

    /// What the transfer told a test, on the main thread but for the requests it sends from its own queue (locked).
    /// Closed as the test ends: a callback that comes after it changes nothing.
    private final class TransferLog {
        private let lock = NSLock()
        private var open = true
        private var requestPackets: [Data] = []
        var waiting: [(String, UInt64)] = []
        var begun: [String] = []
        var arrivals: [Arrival] = []
        var photoBegan = false
        var photoArrived = false

        var isOpen: Bool {
            lock.lock()
            defer {
                lock.unlock()
            }
            return open
        }

        var requests: [Data] {
            lock.lock()
            defer {
                lock.unlock()
            }
            return requestPackets
        }

        func addRequest(_ packet: Data) {
            lock.lock()
            if open {
                requestPackets.append(packet)
            }
            lock.unlock()
        }

        func close() {
            lock.lock()
            open = false
            lock.unlock()
        }
    }

    /// Waits until what was handed to the transfer before went through its queue, and what it sent the main queue ran.
    private static func drain(_ transfer: OCTNgcGroupFileTransfer) {
        let settled = XCTestExpectation(description: "the transfer settled")
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) {
            settled.fulfill()
        }
        _ = XCTWaiter.wait(for: [settled], timeout: 5)
    }

    /// The packet with the file id `byte` repeated in place of 00..1F.
    private static func withFileId(_ byte: UInt8, _ packet: Data) -> Data {
        var out = packet
        out.replaceSubrange(8 ..< 40, with: Data(repeating: byte, count: 32))
        return out
    }

    // MARK: - The requests for missing chunks (KHANDAQ task 14, part 2, docs/LARGE-FILES.md section 5)

    /// A file that makes progress never runs out of requests: whenever no chunk came for a round it asks its sender for
    /// those it misses, far more than 24 times in its life while a new chunk comes between (it was 24 in its whole life).
    /// Its rounds are of 20 ms here; a request goes to the whole group.
    func testAFileThatMakesProgressNeverRunsOutOfRequests() throws {
        let data = Self.content(count: 20 * Self.chunkPayload + 11, multiplier: 7, offset: 3, modulus: 241)
        let packets = Self.packets(name: "long.bin", data: data)
        XCTAssertEqual(packets.count, 22)
        let log = TransferLog()
        defer {
            log.close()
        }
        let directory = incoming.path
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { _, packet, _ in
                if packet.count > 7 && packet[7] == 0x14 {
                    log.addRequest(packet)
                }
                return true
            },
            incomingFilesDirectory: { _ in directory },
            incomingBegin: nil,
            incomingComplete: { _, _, _, _, _, _, _, _, _ in },
            transferProgressBlock: nil)
        // A core without the setting would stop the app the tests run in: such a one fails here instead.
        guard transfer.responds(to: NSSelectorFromString("setNackIntervalMs:")) else {
            XCTFail("the transfer has no interval of its rounds to set")
            return
        }
        transfer.nackIntervalMs = 20

        // Its BEGIN, then one chunk at a time, each after two requests for the chunks still missing.
        for (fed, packet) in packets.prefix(16).enumerated() {
            let before = log.requests.count
            transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                          data: packet)
            let asked = Self.within(seconds: 3) { log.requests.count >= before + 2 }
            XCTAssertTrue(asked, "after \(fed + 1) packets: \(log.requests.count) requests")
            if !asked {
                break
            }
        }
        XCTAssertGreaterThanOrEqual(log.requests.count, 32)
        // Each asks for the chunks still missing.
        let indexCount = log.requests.last.map { $0.count >= 44 ? Int($0[43]) : -1 }
        XCTAssertEqual(indexCount, 6)
    }

    // MARK: - A file a tap asked for that came to nothing (KHANDAQ task 14, part 2, docs/LARGE-FILES.md section 10)

    /// A file a tap asked for of which nothing came is given up saying its sender did not send it, before the entry is
    /// told it was dropped; one that came in part, and one that came by itself, are dropped saying nothing of the kind.
    /// Its rounds are of 10 ms here, so a file is given up after a quarter of a second of silence.
    func testAFileATapAskedForThatCameToNothingSaysItsSenderDidNotSendIt() throws {
        let data = Self.content(count: 3 * Self.chunkPayload + 5, multiplier: 11, offset: 2, modulus: 239)
        let packets = Self.packets(name: "lecture.pdf", data: data)
        XCTAssertEqual(packets.count, 5)
        var events: [String] = []
        let directory = incoming.path
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { _, _, _ in true },
            incomingFilesDirectory: { _ in directory },
            incomingBegin: nil,
            incomingComplete: { _, _, _, _, _, _, _, _, _ in },
            transferProgressBlock: nil)
        // A core without these would stop the app the tests run in: such a one fails here instead.
        for setter in ["setNackIntervalMs:", "setIncomingNotSentAgainBlock:"]
            where !transfer.responds(to: NSSelectorFromString(setter)) {
            XCTFail("the transfer has no \(setter)")
            return
        }
        transfer.nackIntervalMs = 10
        transfer.sendPrivatePacketBlock = { _, _, _, _ in true }
        transfer.incomingTakesFileBlock = { _, _, _, _, _ in false }
        transfer.incomingNotSentAgainBlock = { _, sender, msgIdHex in
            events.append("not sent again " + msgIdHex.lowercased() + " " + (sender ?? "").uppercased())
        }
        transfer.incomingDroppedBlock = { _, _, msgIdHex in events.append("dropped " + msgIdHex.lowercased()) }

        // Asked for by a tap; its sender sends nothing.
        transfer.fetchIncomingFile(withGroupNumber: 0, senderPublicKeyHex: Self.desktopKey, fileName: "lecture.pdf",
                                   fileSize: UInt64(data.count), msgIdHex: Self.fileIdHex)
        let id = Self.fileIdHex.lowercased()
        XCTAssertTrue(Self.within(seconds: 5) { events.count >= 2 }, "\(events)")
        XCTAssertEqual(events, ["not sent again " + id + " " + Self.desktopKey.uppercased(), "dropped " + id])

        // Asked for again, one chunk of it comes, then nothing: dropped, and it does not say so.
        events = []
        transfer.fetchIncomingFile(withGroupNumber: 0, senderPublicKeyHex: Self.desktopKey, fileName: "lecture.pdf",
                                   fileSize: UInt64(data.count), msgIdHex: Self.fileIdHex)
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey, data: packets[1])
        XCTAssertTrue(Self.within(seconds: 5) { !events.isEmpty }, "\(events)")
        XCTAssertEqual(events, ["dropped " + id])

        // One that came by itself, its BEGIN and then nothing: dropped, and it does not say so either.
        events = []
        transfer.incomingTakesFileBlock = nil
        let other = packets.map { Self.withFileId(0x51, $0) }
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey, data: other[0])
        XCTAssertTrue(Self.within(seconds: 5) { !events.isEmpty }, "\(events)")
        XCTAssertEqual(events, ["dropped " + String(repeating: "51", count: 32)])
    }

    /// Whether `condition` holds within `seconds`, the main run loop turning meanwhile.
    private static func within(seconds: TimeInterval, _ condition: () -> Bool) -> Bool {
        let deadline = Date().addingTimeInterval(seconds)
        while !condition() {
            if Date() >= deadline {
                return false
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.01))
        }
        return true
    }

    // MARK: - A file of v2 (KHANDAQ task 14, part 2, docs/LARGE-FILES.md section 3)

    /// A file of a member over 200 MiB comes as v2: its BEGIN (02 12) names the hash of the whole file and that of its
    /// notice for old members, which is told as it comes; its chunks (02 13) are taken for it alone, a chunk of v1 under its
    /// id not; the whole is read for its hash off the main thread, and arrives when it is that file. The chunks are of
    /// zeros, and the hash is that of a sparse file of its size.
    func testAFileOfV2ArrivesCheckedByItsHashAndNamesItsNotice() throws {
        let size = UInt64(LargeFileRules.v1GroupCapBytes) + 1
        let sha = try Self.zerosSha256(size: size, in: incoming)
        var named: [Data] = []
        var arrivals: [Arrival] = []
        var dropped = 0
        // A test never stops the app it runs in: nothing is fulfilled once the wait is over.
        var waiting = true
        let arrived = expectation(description: "the file of v2 is complete")
        let transfer = try Self.v2Transfer(directory: incoming.path, arrived: { arrival in
            arrivals.append(arrival)
            if waiting {
                arrived.fulfill()
            }
        }, dropped: { dropped += 1 })
        transfer.noticeNamedBlock = { _, _, hash in named.append(hash) }

        let notice = OCTLargeFileRules.noticeHash(text: "\u{2068}course.mp4\u{2069} (209.7 MB): update Khandaq to get this file.")
        let msgId = Data(repeating: 0x5A, count: 32)
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                      data: OCTLargeFileRules.beginV2(msgId: msgId, name: "course.mp4", size: size,
                                                                      fileSha256: sha, noticeHash: notice, flags: 0))
        XCTAssertEqual(named, [notice])
        // A chunk of v1 under its id, of other bytes: not taken.
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                      data: Self.chunk(msgId: msgId, index: 0, size: size, version: 1, fill: 0xFF))
        Self.feedChunksOfV2(to: transfer, msgId: msgId, size: size)
        wait(for: [arrived], timeout: 60)
        waiting = false

        XCTAssertEqual(dropped, 0)
        XCTAssertEqual(arrivals.map { $0.size }, [size])
        if let arrival = arrivals.first {
            XCTAssertEqual(arrival.name, "course.mp4")
            XCTAssertEqual(OCTLargeFileRules.sha256(path: arrival.path), sha)
        }
    }

    /// One whose whole is not the file its BEGIN named is dropped, and nothing of it is under a name.
    func testAFileOfV2ThatIsNotWhatItsBeginNamedIsDropped() throws {
        let size = UInt64(LargeFileRules.v1GroupCapBytes) + 1
        var arrivals: [Arrival] = []
        var waiting = true
        let gone = expectation(description: "the file of v2 is dropped")
        let transfer = try Self.v2Transfer(directory: incoming.path, arrived: { arrivals.append($0) },
                                           dropped: {
                                               if waiting {
                                                   gone.fulfill()
                                               }
                                           })
        let msgId = Data(repeating: 0x5B, count: 32)
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                      data: OCTLargeFileRules.beginV2(msgId: msgId, name: "other.mp4", size: size,
                                                                      fileSha256: Data(repeating: 1, count: 32),
                                                                      noticeHash: Data(count: 8), flags: 0))
        Self.feedChunksOfV2(to: transfer, msgId: msgId, size: size)
        wait(for: [gone], timeout: 60)
        waiting = false
        XCTAssertTrue(arrivals.isEmpty)
        let left = (try? FileManager.default.contentsOfDirectory(atPath: incoming.path)) ?? []
        XCTAssertFalse(left.contains { $0.contains("other") }, "\(left)")
        // A BEGIN of v2 of a file of 200 MiB opens nothing, and the notice it names is not told (MED-16, 24.12.2026):
        // v2 is of a file over it.
        var begun = 0
        var named: [Data] = []
        let other = try Self.v2Transfer(directory: incoming.path, begun: { begun += 1 }, arrived: { _ in }, dropped: {})
        other.noticeNamedBlock = { _, _, hash in named.append(hash) }
        other.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                      data: OCTLargeFileRules.beginV2(msgId: Data(repeating: 0x5C, count: 32),
                                                                      name: "small.mp4",
                                                                      size: UInt64(LargeFileRules.v1GroupCapBytes),
                                                                      fileSha256: Data(count: 32),
                                                                      noticeHash: Data(count: 8), flags: 0))
        Self.drain(other)
        XCTAssertEqual(begun, 0)
        XCTAssertEqual(named, [])
    }

    /// KHANDAQ (MED-16, 24.12.2026, docs/LARGE-FILES.md section 3): a tap asks for a member's file in the version its
    /// sender sends it in, by its size: one of 200 MiB in v1, one of a byte more in v2.
    func testATapAsksForAFileOf200MiBInV1AndForOneOfAByteMoreInV2() throws {
        let lock = NSLock()
        var asks: [Data] = []
        let directory = incoming.path
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { _, packet, _ in
                lock.lock()
                asks.append(packet)
                lock.unlock()
                return true
            },
            incomingFilesDirectory: { _ in directory },
            incomingBegin: nil,
            incomingComplete: { _, _, _, _, _, _, _, _, _ in },
            transferProgressBlock: nil)
        let cap = UInt64(LargeFileRules.v1GroupCapBytes)
        for (fill, size, version) in [(UInt8(0x76), cap, UInt8(1)), (UInt8(0x77), cap + 1, UInt8(2))] {
            let msgId = Data(repeating: fill, count: 32)
            transfer.fetchIncomingFile(withGroupNumber: 0, senderPublicKeyHex: Self.desktopKey, fileName: "course.mp4",
                                       fileSize: size, msgIdHex: msgId.map { String(format: "%02X", $0) }.joined())
            let asked: () -> Data? = {
                lock.lock()
                defer {
                    lock.unlock()
                }
                return asks.first { $0.count >= 40 && $0[7] == 0x14 && $0.subdata(in: 8 ..< 40) == msgId }
            }
            XCTAssertTrue(Self.within(seconds: 5) { asked() != nil }, "the tap asked nothing for \(size) bytes")
            XCTAssertEqual(asked()?[6], version, "the request for a file of \(size) bytes")
        }
    }

    /// The transfer of a member's files into `directory`, telling what arrives and what is dropped.
    private static func v2Transfer(directory: String, begun: (() -> Void)? = nil,
                                   arrived: @escaping (Arrival) -> Void,
                                   dropped: @escaping () -> Void) throws -> OCTNgcGroupFileTransfer {
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { _, _, _ in true },
            incomingFilesDirectory: { _ in directory },
            incomingBegin: { _, _, _, _, _, _, _, _, _ in begun?() },
            incomingComplete: { _, _, sender, fileName, filePath, fileSize, msgIdHex, _, _ in
                arrived(Arrival(name: fileName, path: filePath, size: fileSize, msgIdHex: msgIdHex, sender: sender))
            },
            transferProgressBlock: nil)
        transfer.sendPrivatePacketBlock = { _, _, _, _ in true }
        transfer.incomingDroppedBlock = { _, _, _ in dropped() }
        return transfer
    }

    /// The SHA-256 of `size` zeros: that of a sparse file of the size.
    private static func zerosSha256(size: UInt64, in folder: URL) throws -> Data {
        let path = folder.appendingPathComponent("zeros-\(UUID().uuidString)").path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: nil))
        let handle = try FileHandle(forWritingTo: URL(fileURLWithPath: path))
        try handle.truncate(atOffset: size)
        try handle.close()
        defer { try? FileManager.default.removeItem(atPath: path) }
        return try XCTUnwrap(OCTLargeFileRules.sha256(path: path))
    }

    /// A chunk of the file `msgId` of `size`, its bytes all `fill`, of `version`.
    private static func chunk(msgId: Data, index: UInt32, size: UInt64, version: UInt8, fill: UInt8) -> Data {
        let payload = UInt64(LargeFileRules.chunkPayload)
        let length = UInt32(min(payload, size - UInt64(index) * payload))
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, version, 0x13])
        packet.append(msgId)
        packet.append(bigEndian(index))
        packet.append(bigEndian(length))
        packet.append(Data(repeating: fill, count: Int(length)))
        return packet
    }

    /// Every chunk of v2 of the file, of zeros, as its sender sends them.
    private static func feedChunksOfV2(to transfer: OCTNgcGroupFileTransfer, msgId: Data, size: UInt64) {
        let count = UInt32(LargeFileRules.chunks(Int64(size)))
        for index in 0..<count {
            autoreleasepool {
                transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: desktopKey,
                                              data: chunk(msgId: msgId, index: index, size: size, version: 2, fill: 0))
            }
        }
    }

    // MARK: - What holds toxcore's pace (PWR-01, docs/POWER.md, step 4b)

    /// The four packets of a file are its data: the SINGLE, the BEGIN, a CHUNK and a REQUEST, of v1 or of v2. A packet
    /// with any other id is not: the history to us alone (01 01 to 01 04), or one this app does not know, as the 01 72 of
    /// docs/DESIGN-online-badge.md, section 12, which a member who changed that setting sends at every join. Before the
    /// fix every packet of version 1 was, and held toxcore's pace 30 s.
    func testOnlyTheFourPacketsOfAFileAreItsData() throws {
        let transfer = try Self.v2Transfer(directory: incoming.path, arrived: { _ in }, dropped: {})
        var came = 0
        transfer.fileDataCameBlock = { _ in came += 1 }
        let isData: (Data) -> Bool = { packet in
            let before = came
            transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey, data: packet)
            return came > before
        }

        let note = Self.packets(name: "note.txt", data: Self.content(count: 16, multiplier: 7, offset: 3, modulus: 256))
        let photo = Self.packets(name: "photo.jpg",
                                 data: Self.content(count: 37001, multiplier: 31, offset: 11, modulus: 251))
        let request = Self.head(type: 0x14) + Self.bigEndian(UInt32(0))
        for (what, packet) in [("a SINGLE", note[0]), ("a BEGIN", photo[0]), ("a CHUNK", photo[1]), ("a REQUEST", request)] {
            XCTAssertTrue(isData(packet), what)
            // A later version has packets of its own.
            var later = packet
            later[6] = 0x03
            XCTAssertFalse(isData(later), "\(what) of version 3")
        }
        let large = UInt64(LargeFileRules.v1GroupCapBytes) + 1
        let largeId = Data(repeating: 0x5D, count: 32)
        XCTAssertTrue(isData(Self.chunk(msgId: largeId, index: 0, size: large, version: 2, fill: 0)), "a CHUNK of v2")
        var requestOfV2 = request
        requestOfV2[6] = 0x02
        XCTAssertTrue(isData(requestOfV2), "a REQUEST of v2")
        // A file of one packet is never of v2.
        var singleOfV2 = note[0]
        singleOfV2[6] = 0x02
        XCTAssertFalse(isData(singleOfV2), "a SINGLE of v2")

        // Short, as 01 72 is, and long enough for every packet of a file.
        for id in UInt8.min ... UInt8.max where !(0x11 ... 0x14).contains(id) {
            for version in [UInt8(1), 2] {
                for length in [1, 400] {
                    let packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, version, id]) + Data(count: length)
                    XCTAssertFalse(isData(packet), String(format: "%02X %02X of %d bytes", version, id, packet.count))
                }
            }
        }
        Self.drain(transfer)
    }

    /// The same through the groups submanager of the app, on the pace of a real OCTTox: a member's 01 72, to the group or
    /// to us alone, and their request for the history leave the idle pace, the BEGIN of a file holds toxcore's own.
    func testAPacketThatIsNotOfAFileLeavesTheIdlePace() throws {
        let (bed, tox, groups) = try submanagerOfMembers()
        bed.tox.idleIterationAllowed = true
        XCTAssertEqual(bed.tox.iterationIntervalMs(), kOCTToxIdleIterationIntervalMs)

        let asksNotToBeShown = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x72, 0x01])
        let asksForTheHistory = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x01])
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: asksNotToBeShown)
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 1, data: asksNotToBeShown)
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 1, data: asksForTheHistory)
        XCTAssertEqual(bed.tox.iterationIntervalMs(), kOCTToxIdleIterationIntervalMs, "no file came")

        let photo = Self.content(count: 37001, multiplier: 31, offset: 11, modulus: 251)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: Self.packets(name: "photo.jpg", data: photo)[0])
        XCTAssertLessThan(bed.tox.iterationIntervalMs(), kOCTToxIdleIterationIntervalMs, "a file comes")
    }

    // MARK: - The caption of a member's photo

    /// KHANDAQ (inbox #77): Android (since #281) and the desktop (#323) send a photo with a caption as the photo's offer, its
    /// BEGIN or its one packet, and the caption right after it, a text of its own; each app reads a text of the photo's
    /// author 0 to 5 s after the photo as its caption (ChatGroupController.isCaption, ChatCaptionHelper on Android,
    /// Air::isCaption on the desktop). The callbacks of the two run one after the other on the main thread, the caption's
    /// before the offer has gone through the transfer's queue, and the photo's row was written only once it had: after the
    /// caption's. The caption was older than its photo, above it and on its own (Khandaq Community, iPhone 1.4.34: the
    /// text, then the photo, both at 22:27).
    func testTheCaptionOfAPhotoInChunksStaysUnderThePhoto() throws {
        let photo = Self.content(count: 37001, multiplier: 31, offset: 11, modulus: 251)
        try assertTheCaptionStaysUnderThePhoto(named: "photo.jpg", packets: Self.packets(name: "photo.jpg", data: photo))
    }

    func testTheCaptionOfAPhotoOfOnePacketStaysUnderThePhoto() throws {
        let photo = Self.content(count: 4096, multiplier: 7, offset: 3, modulus: 256)
        try assertTheCaptionStaysUnderThePhoto(named: "small.jpg", packets: Self.packets(name: "small.jpg", data: photo))
    }

    /// The packets of `name` and its caption through the groups submanager of the app, as toxcore hands them over when one
    /// of its runs brings the offer and the caption: the offer's callback, the caption's, then the chunks.
    private func assertTheCaptionStaysUnderThePhoto(named name: String, packets: [Data]) throws {
        let (bed, tox, groups) = try submanagerOfMembers()
        let member = try XCTUnwrap(tox.peers.first)

        let caption = "From the trip"
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: member.peerId, data: packets[0])
        groups.tox(tox, groupMessage: caption, type: .normal, groupNumber: bed.group, peerId: member.peerId, messageId: 0)
        for packet in packets.dropFirst() {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: member.peerId, data: packet)
        }

        let deadline = Date().addingTimeInterval(15)
        var rows = try entries(in: bed)
        while !rows.contains(where: { $0.isReadyFile }), Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
            rows = try entries(in: bed)
        }

        XCTAssertEqual(rows.map { $0.name }, [name, caption], "\(name): the caption is not the entry right after its photo")
        guard let photoRow = rows.first(where: { $0.name == name }),
              let captionRow = rows.first(where: { $0.name == caption }) else {
            XCTFail("\(name): the photo or its caption has no entry")
            return
        }
        XCTAssertTrue(photoRow.isReadyFile, "\(name) did not come whole")
        let delta = captionRow.at - photoRow.at
        XCTAssertTrue(delta >= 0 && delta <= 5, "\(name): the caption came \(delta) s after its photo, not 0 to 5 s")
        XCTAssertEqual(captionRow.senderPeerId, photoRow.senderPeerId, "\(name): the caption is not of the photo's author")
    }

    // MARK: - The row of a member's file at its offer (GRP-16, docs/PARITY.md)

    /// KHANDAQ (GRP-16, docs/PARITY.md, 29.12.2026): the row of a member's photo is written as its offer comes, on the
    /// main thread before the hop to the queue that takes files in, as Android writes it: the caption its sender sends
    /// right after the offer is stored after the photo, and stands with it in the topic its id names, though the
    /// caption carries no block. The row is loading and names no file until the bytes come, and the file comes into
    /// it. Before, the row was written once the queue had taken the offer, after the caption, which stood in General on
    /// its own.
    func testAMembersPhotoInChunksHasItsRowAtItsOfferAndItsCaptionStandsWithIt() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 41, offset: 19, modulus: 211)
        let packets = try Self.packets(name: "sea.jpg", data: photo).map {
            try Self.withFileId(hex: ForumTopicBed.photoOfQA, $0)
        }
        try assertTheRowComesAtTheOffer(of: packets, whole: photo)
    }

    /// The same for a photo of one packet, whose row came with its end alone.
    func testAMembersPhotoOfOnePacketHasItsRowAtItsOfferAndItsCaptionStandsWithIt() throws {
        let photo = Self.content(count: 4096, multiplier: 43, offset: 23, modulus: 199)
        let packets = try Self.packets(name: "sea.jpg", data: photo).map {
            try Self.withFileId(hex: ForumTopicBed.photoOfQA, $0)
        }
        XCTAssertEqual(packets.count, 1, "not a file of one packet")
        try assertTheRowComesAtTheOffer(of: packets, whole: photo)
    }

    /// The row of a member's photo at its offer has what its BEGIN tells of the photo before the bytes, its shape and
    /// its poster (docs/LARGE-FILES.md section 11.3), kept as the offer comes, before the queue that takes files in
    /// reads the BEGIN: the row is drawn as the photo it is from the first, as when the queue kept it and wrote the row
    /// after. The queue waits here until the row is read.
    func testTheRowAtTheOfferOfAMembersPhotoHasWhatItsBeginTellsOfIt() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 71, offset: 43, modulus: 179)
        var packets = Self.packets(name: "sea.jpg", data: photo).map { Self.withFileId(0x5C, $0) }
        packets[0].append(GroupFileVectors.photoTail)
        let (bed, tox, groups) = try submanagerOfMembers()
        let tails = try GroupTestBed.appClass("OCTBeginTail", as: OCTBeginTail.Type.self)
        tails.forgetAll()
        // No packet has set the transfer up yet: set it up as the first packet would, so that its queue can wait.
        let setUp = NSSelectorFromString("setupFileTransferIfNeeded")
        XCTAssertTrue(groups.responds(to: setUp), "no transfer to set up")
        _ = groups.perform(setUp)
        let queue = try fileTransferQueue(of: groups)

        queue.suspend()
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packets[0])
        let atOffer = (try? fileRows(in: bed))?.first
        let told = atOffer?.messageFile.flatMap { file in
            ChatGroupController.tailBeforeBytes(of: file, kept: { tails.theirs(fileId: $0) })
        }
        queue.resume()

        let row = try XCTUnwrap(atOffer, "the offer wrote no row")
        let tail = try XCTUnwrap(told, "the row at its offer has nothing its BEGIN tells of the photo")
        XCTAssertEqual(tail.kind, .photo)
        XCTAssertEqual(tail.width, 1200)
        XCTAssertEqual(tail.height, 1600)
        for packet in packets.dropFirst() {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        try assertTheFileCame(into: row, of: bed, whole: photo)
    }

    /// The caption of an album of three in News, with the block of Lessons as the vectors' caption of an album has it,
    /// sent right after the offer of the last item, stands where the album stands: the row of the last item is there
    /// as the caption comes. Before, that row came after the caption, which stood in Lessons by its block.
    func testTheCaptionOfAnAlbumRightAfterTheOfferOfItsLastItemStandsWhereTheAlbumStands() throws {
        let (bed, tox, groups) = try submanagerOfMembers()
        try knowTopics(of: bed)
        let items = try (0 ..< 3).map { index -> (name: String, data: Data, packet: Data) in
            let name = "sea-\(index).jpg"
            let data = Self.content(count: 3000 + index, multiplier: 47 + index, offset: index, modulus: 241)
            let packet = try Self.withFileId(hex: ForumTopicBed.albumItem(index),
                                             Self.packets(name: name, data: data)[0])
            return (name, data, packet)
        }
        for item in items.prefix(2) {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: item.packet)
        }
        XCTAssertTrue(Self.within(seconds: 10) {
            (try? self.fileRows(in: bed))?.filter { $0.messageFile?.fileType == .ready }.count == 2
        }, "the first two items did not come")

        // One run of toxcore: the offer of the last item, then the caption of the album.
        let caption = ForumTopicBed.topic(ForumTopicBed.lessons, "The sea at dawn")
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: items[2].packet)
        let last = try XCTUnwrap(try fileRows(in: bed).first { $0.messageFile?.fileName == items[2].name },
                                 "the offer of the last item wrote no row")
        groups.tox(tox, groupMessage: caption, type: .normal, groupNumber: bed.group, peerId: 1, messageId: 3)
        let captionRow = try XCTUnwrap(try orderedRows(in: bed).last)
        XCTAssertNotNil(captionRow.messageText, "the caption is not the last row")
        XCTAssertEqual(captionRow.forumTopic, ForumTopicBed.news, "the caption of the album stands away from it")

        XCTAssertTrue(Self.within(seconds: 10) { last.messageFile?.fileType == .ready },
                      "the last item did not come into the row of its offer")
        XCTAssertEqual(try fileRows(in: bed).count, 3)
        XCTAssertEqual(try orderedRows(in: bed).map { $0.forumTopic },
                       Array(repeating: ForumTopicBed.news, count: 4) as [String?])
        XCTAssertEqual(FileManager.default.contents(atPath: try XCTUnwrap(last.messageFile?.filePath())), items[2].data)
    }

    /// KHANDAQ (GRP-16, docs/PARITY.md): a member's file whose offer wrote its row, and of which the queue that takes
    /// files in keeps nothing (the folder of the group takes no file here: no part for a BEGIN, no file of one packet),
    /// ends that row as a file that came to nothing ends: cancelled, without the mark of a stop, nothing of it kept.
    /// Its sender's offer again takes the row, as Download again would, and the file comes into it.
    func testAMembersFileInChunksThatCannotBeKeptEndsTheRowOfItsOfferAndComesIntoItLater() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 53, offset: 29, modulus: 197)
        try assertAFileThatCannotBeKeptEndsTheRowOfItsOffer(Self.packets(name: "photo.jpg", data: photo), whole: photo)
    }

    func testAMembersFileOfOnePacketThatCannotBeKeptEndsTheRowOfItsOfferAndComesIntoItLater() throws {
        let photo = Self.content(count: 4096, multiplier: 59, offset: 31, modulus: 193)
        try assertAFileThatCannotBeKeptEndsTheRowOfItsOffer(Self.packets(name: "photo.jpg", data: photo), whole: photo)
    }

    /// A BEGIN that does not hold (its chunks are not as many as its size and their size give) writes no row as it
    /// comes: the queue takes nothing of it. As before.
    func testABeginThatDoesNotHoldWritesNoRowAtItsOffer() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 61, offset: 37, modulus: 191)
        var begin = Self.packets(name: "photo.jpg", data: photo)[0]
        begin.replaceSubrange(311 ..< 315, with: Self.bigEndian(UInt32(4)))
        let (bed, tox, groups) = try submanagerOfMembers()

        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: begin)
        XCTAssertEqual(try fileRows(in: bed).count, 0, "a BEGIN that does not hold wrote a row as it came")
        try settle(groups)
        XCTAssertEqual(try fileRows(in: bed).count, 0, "a BEGIN that does not hold made a row")
        XCTAssertEqual(parts(ofFile: Self.fileIdHex), [])
    }

    /// A copy of one packet of a file here whole, its name and its size, that another member sends under another id
    /// writes no row as it comes, as its end makes none (OCTRealmManager groupReadyFileDuplicateExistsInChat:...), and
    /// the copy goes. As before.
    func testACopyOfOnePacketOfAFileHereWholeWritesNoRowAtItsOffer() throws {
        let photo = Self.content(count: 4096, multiplier: 67, offset: 41, modulus: 181)
        let packet = Self.packets(name: "small.jpg", data: photo)[0]
        let (bed, tox, groups) = try submanagerOfMembers()
        tox.peers.append(MembersTox.Peer(peerId: 2, key: Self.otherMemberKey, name: "Other", role: .user, online: true))
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        XCTAssertTrue(Self.within(seconds: 10) {
            (try? self.fileRows(in: bed))?.first?.messageFile?.fileType == .ready
        }, "the file did not come")

        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 2, data: Self.withFileId(0x47, packet))
        XCTAssertEqual(try fileRows(in: bed).count, 1, "the copy of a file here whole wrote a row as it came")
        try settle(groups)
        XCTAssertEqual(try fileRows(in: bed).count, 1, "the copy of a file here whole made a row")
        XCTAssertEqual(keptCopies(of: photo).count, 1, "the copy of a file here whole was kept")
    }

    /// The offer of the member's photo of QA in `packets` with a text of the member in QA before it and the photo's
    /// caption with no block right after it, as one run of toxcore hands them over: the main loop does not turn between
    /// them. Then the rest of the photo.
    private func assertTheRowComesAtTheOffer(of packets: [Data], whole photo: Data,
                                             file: StaticString = #filePath, line: UInt = #line) throws {
        let (bed, tox, groups) = try submanagerOfMembers()
        try knowTopics(of: bed)
        let caption = "At the gate"
        let inQA = Array(repeating: ForumTopicBed.qa, count: 3) as [String?]

        groups.tox(tox, groupMessage: ForumTopicBed.topic(ForumTopicBed.qa, "Where do we meet?"), type: .normal,
                   groupNumber: bed.group, peerId: 1, messageId: 1)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packets[0])
        let row = try XCTUnwrap(try fileRows(in: bed).first, "the offer wrote no row", file: file, line: line)
        groups.tox(tox, groupMessage: caption, type: .normal, groupNumber: bed.group, peerId: 1, messageId: 2)

        XCTAssertEqual(row.messageFile?.fileType, .loading, file: file, line: line)
        XCTAssertNil(row.messageFile?.filePath(), "the row names a file before its bytes came", file: file, line: line)
        let rows = try orderedRows(in: bed)
        XCTAssertEqual(rows.count, 3, file: file, line: line)
        XCTAssertEqual(rows.dropFirst().first?.uniqueIdentifier, row.uniqueIdentifier,
                       "the photo is not right after the text before it", file: file, line: line)
        XCTAssertEqual(rows.last?.messageText?.text, caption, "the caption is not right after its photo",
                       file: file, line: line)
        XCTAssertEqual(rows.map { $0.forumTopic }, inQA, "a row stands away from the topic of the photo",
                       file: file, line: line)

        for packet in packets.dropFirst() {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        try assertTheFileCame(into: row, of: bed, whole: photo, file: file, line: line)
        let after = try orderedRows(in: bed)
        XCTAssertEqual(after.map { $0.uniqueIdentifier }, rows.map { $0.uniqueIdentifier },
                       "a row moved as the file came", file: file, line: line)
        XCTAssertEqual(after.map { $0.forumTopic }, inQA, file: file, line: line)
    }

    /// The first offer of `packets`, its row, the end of that row while the folder of the group takes no file, then the
    /// whole file again once it does.
    private func assertAFileThatCannotBeKeptEndsTheRowOfItsOffer(_ packets: [Data], whole data: Data,
                                                                 file: StaticString = #filePath,
                                                                 line: UInt = #line) throws {
        let (bed, tox, groups) = try submanagerOfMembers()
        let folder = incoming.appendingPathComponent("group", isDirectory: true)
            .appendingPathComponent(try XCTUnwrap(bed.chat.groupChatIdHex).lowercased(), isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try FileManager.default.setAttributes([.posixPermissions: 0o555], ofItemAtPath: folder.path)
        addTeardownBlock {
            try? FileManager.default.setAttributes([.posixPermissions: 0o755], ofItemAtPath: folder.path)
        }

        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packets[0])
        let row = try XCTUnwrap(try fileRows(in: bed).first, "the offer wrote no row", file: file, line: line)
        XCTAssertEqual(row.messageFile?.fileType, .loading, file: file, line: line)
        try settle(groups)
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "the row of a file kept nowhere goes on loading",
                       file: file, line: line)
        let stopped = row.messageFile.map { ($0.pausedBy.rawValue & OCTMessageFilePausedBy.userCancel.rawValue) != 0 }
        XCTAssertFalse(stopped ?? true, "the row stands as stopped here", file: file, line: line)
        XCTAssertEqual(try fileRows(in: bed).count, 1, file: file, line: line)
        XCTAssertEqual(keptCopies(of: data), [], "something of the file is kept", file: file, line: line)

        // The folder takes files again, and the sender sends the file again.
        try FileManager.default.setAttributes([.posixPermissions: 0o755], ofItemAtPath: folder.path)
        for packet in packets {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        try assertTheFileCame(into: row, of: bed, whole: data, file: file, line: line)
    }

    /// The group of `bed` known to have topics, as the label a row of a topic put says when the profile opens, the
    /// app's placer placing its rows (ForumTopicTestCase); the places as they were again after the test.
    private func knowTopics(of bed: GroupTestBed) throws {
        let places = try GroupTestBed.appClass("OCTForumTopicPlaces", as: OCTForumTopicPlaces.Type.self)
        let placerBefore = places.placer
        let hiddenBefore = places.hiddenAuthorKeys
        addTeardownBlock {
            places.placer = placerBefore
            places.hiddenAuthorKeys = hiddenBefore
            places.forgetGroupsForTest()
        }
        places.placer = ForumTopicPlacer.shared
        places.hiddenAuthorKeys = []
        places.forgetGroupsForTest()
        places.resetQueries()
        let label = try XCTUnwrap(places.labelKey(of: bed.chat), "the label of a group")
        XCTAssertTrue(bed.realmManager.setNgcValue(bed.chat.uniqueIdentifier, forKey: label))
        places.readGroupsWithTopics(in: bed.realmManager.realm)
        XCTAssertTrue(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier), "the group is not known to have topics")
    }

    /// The packet with the file id `hex`, 64 hex digits, in place of 00..1F.
    private static func withFileId(hex: String, _ packet: Data) throws -> Data {
        var out = packet
        out.replaceSubrange(8 ..< 40, with: try key(hex))
        return out
    }

    /// KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12, MESSAGE-TIME-AND-EDITS.md 2.4): a file of a member says when its
    /// first packet says it was sent, never after it came, and stands where it came, through the groups submanager of the
    /// app: after a text that came first, a file of an older sender (0), one of a clock ten minutes ahead, one in chunks
    /// sent 40 minutes before it came and a voice note of one packet sent 71 minutes before. Its bubble, the row of the
    /// list, its line in Attachments and the head of a reply say that time (shownDate), and the head finds it by it; it
    /// is told as it came.
    func testAFileOfAMemberSaysWhenItWasSentAndStandsWhereItCame() throws {
        let bed = try GroupTestBed(peerName: "This phone")
        self.bed = bed
        let member = MembersTox.Peer(peerId: 1, key: Self.desktopKey, name: "Member", role: .user, online: true)
        let tox = MembersTox(real: bed.tox, selfKey: String(repeating: "5E", count: 32), peers: [member])
        let dataSource = MemberPacketsDataSource(tox: tox, realmManager: bed.realmManager, folder: incoming.path)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        groups.setValue(dataSource, forKey: "dataSource")
        self.dataSource = dataSource
        self.groups = groups

        let came = Date().timeIntervalSince1970.rounded(.down)
        let voiceSent = came - 71 * 60
        let lessonSent = came - 40 * 60
        let tappedSent = came - 30 * 60
        // A file the downloads rule leaves to a tap gets its row with that time too.
        (groups as AnyObject as! OCTSubmanagerGroups).groupFileComesByItself = { _, name, _ in name != "tap.pdf" }
        groups.tox(tox, groupMessage: "Came first", type: .normal, groupNumber: bed.group, peerId: member.peerId, messageId: 0)
        let files: [(name: String, data: Data, created: UInt32, id: UInt8)] = [
            ("old.bin", Self.content(count: 900, multiplier: 3, offset: 1, modulus: 251), 0, 0x51),
            ("ahead.bin", Self.content(count: 901, multiplier: 5, offset: 2, modulus: 251), UInt32(came + 600), 0x52),
            ("lesson.bin", Self.content(count: Self.chunkPayload + 7, multiplier: 7, offset: 3, modulus: 241),
             UInt32(lessonSent), 0x53),
            ("tap.pdf", Self.content(count: 902, multiplier: 13, offset: 4, modulus: 251), UInt32(tappedSent), 0x55),
            ("voice.opus", Self.content(count: 4096, multiplier: 11, offset: 5, modulus: 256), UInt32(voiceSent), 0x54),
        ]
        for file in files {
            for packet in Self.packets(name: file.name, data: file.data, created: file.created) {
                groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: member.peerId,
                           data: Self.withFileId(file.id, packet))
            }
        }
        let deadline = Date().addingTimeInterval(20)
        var rows = try orderedRows(in: bed)
        while rows.filter({ $0.messageFile?.fileType == .ready }).count < files.count - 1, Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
            rows = try orderedRows(in: bed)
        }

        // Where they came, each dated by when it came.
        XCTAssertEqual(rows.map { $0.messageText?.text ?? $0.messageFile?.fileName ?? "?" },
                       ["Came first", "old.bin", "ahead.bin", "lesson.bin", "tap.pdf", "voice.opus"])
        let said: [String: TimeInterval] = ["lesson.bin": lessonSent, "tap.pdf": tappedSent, "voice.opus": voiceSent]
        for row in rows where row.messageFile != nil {
            let name = row.messageFile?.fileName ?? "?"
            // The file left to a tap was not taken; every other came whole.
            XCTAssertEqual(row.messageFile?.fileType == .ready, name != "tap.pdf",
                           "\(name): \(row.messageFile?.fileType.rawValue ?? -1)")
            XCTAssertGreaterThanOrEqual(row.dateInterval, came, "\(name) is not dated when it came")
            XCTAssertEqual(row.sortTimestamp, row.dateInterval, "\(name) does not stand where it came")
            // When it says it was sent; when it came for an older sender and for a clock ahead.
            let shown = said[name] ?? row.dateInterval
            XCTAssertEqual(row.shownDate().timeIntervalSince1970, shown, accuracy: 0.001, name)
            XCTAssertEqual(row.shownDateInterval(), shown, accuracy: 0.001, name)
            XCTAssertEqual(row.tssent, said[name] ?? (name == "ahead.bin" ? row.dateInterval : 0), accuracy: 0.001, name)
            // Told as it came.
            XCTAssertEqual(NotificationFreshness.sentAt(of: row), 0, name)
        }
        // A text of a person is still judged by when it was sent (#H3).
        let personText = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        personText.tssent = came - 60
        XCTAssertEqual(NotificationFreshness.sentAt(of: personText), came - 60)
        let voice = try XCTUnwrap(rows.last)

        // The row of the list: the voice note came last, and says when it was sent.
        XCTAssertEqual(try XCTUnwrap(AirListDataSource.shownDate(of: bed.chat)).timeIntervalSince1970, voiceSent,
                       accuracy: 0.001)
        // Its row in the chat's gallery (MED-29) is dated when it was sent, as its entry is.
        let row = try XCTUnwrap(ChatGalleryReading.row(voice, isGroup: true, hold: .none))
        XCTAssertEqual(row.date.timeIntervalSince1970, voiceSent, accuracy: 0.001)
        // The head of a reply to it carries when it was sent, and finds it by it on another device.
        let own = ChatReplyController.OwnAuthor(name: "This phone", publicKey: String(repeating: "5E", count: 32))
        var head = try XCTUnwrap(ChatReplyController.replyMeta(for: voice, own: own, friend: { _ in nil }))
        XCTAssertEqual(head.sortTimestampMs, Int64(voiceSent * 1000))
        head.localMessageId = 0
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let all = Results<OCTMessageAbstract>(results: try XCTUnwrap(
            bed.realmManager.objects(with: messageClass,
                                     predicate: NSPredicate(format: "chatUniqueIdentifier == %@", bed.chat.uniqueIdentifier))))
        let found = try XCTUnwrap(ReplyTargetMatcher.find(head, in: all, authors: .group(ownTail: nil)))
        XCTAssertEqual(all.object(at: found)?.uniqueIdentifier, voice.uniqueIdentifier)
    }

    /// KHANDAQ (GRP-24): what the screen of a group and the history a group relays write, a file of a member by when it
    /// was sent; the rest of what they show is tested above, by the rows they read.
    func testTheGroupScreenAndTheHistoryItRelaysDateAFileByWhenItWasSent() throws {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        func source(_ path: String) throws -> String {
            return try String(contentsOf: root.appendingPathComponent(path), encoding: .utf8)
        }
        XCTAssertTrue(try source("Antidote/ChatGroupController.swift")
            .contains("let dateText = timeFormatter.string(from: message.shownDate())"), "the bubble and the album")
        XCTAssertTrue(try source("local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcGroupHistSync.m")
            .contains("uint32_t timestamp = (uint32_t)[message shownDateInterval];"), "01 03")
        XCTAssertTrue(try source("local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m")
            .contains("item.ts = (uint64_t)MAX(0.0, [message shownDateInterval]);"), "the history for new members")
    }

    /// The rows of the bed's group in the chat's order, the oldest first.
    private func orderedRows(in bed: GroupTestBed) throws -> [OCTMessageAbstract] {
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let chatOrder = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
            .chatOrderSortDescriptors(ascending: true)
        let messages = bed.realmManager.objects(with: messageClass,
                                                predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO",
                                                                       bed.chat.uniqueIdentifier))
            .sortedResults(using: chatOrder)
        return (0..<messages.count).map { unsafeBitCast(messages.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    // MARK: - The name a file of a member came with (MED-06, 16.12.2026)

    /// A file of a member kept under another name than it came with is told with the name it came with, of one packet
    /// as of chunks, and that name says whether it is a voice note (design/DESIGN.md "Files, voice and calls on the
    /// phone"): to its bubble, the row of the list and its notification. A group keeps a file under no name a message
    /// of it gives, in any case of its letters, and never hidden (OCTFileTools createNewGroupFilePathInDirectory). Seen
    /// by hand: a voice note of one packet the desktop sent after another of that name in lower case was told as
    /// "Voice_1A2B3C4D.FILE 2.M4A", a file in its row, its banner and its notification. And a file named
    /// "voice_9F8E7D6C.file.m4a " (a space after it), kept with its edges trimmed, was a voice note by that path.
    func testAFileKeptUnderAnotherNameIsToldWithTheNameItCameWith() throws {
        let (bed, tox, groups) = try submanagerOfMembers()
        (groups as AnyObject as! OCTSubmanagerGroups).groupFileComesByItself = { _, _, _ in true }
        let android = "_OfjVgYeIe0gf5wn3syPyuHbZ9SLp96vgVwgiQhKNtc"
        let chunks = Self.chunkPayload + 7
        let files: [(name: String, kept: String, size: Int, voice: Bool)] = [
            ("voice_1A2B3C4D.file.m4a", "voice_1A2B3C4D.file.m4a", 900, true),
            ("Voice_1A2B3C4D.FILE.M4A", "Voice_1A2B3C4D.FILE 2.M4A", 901, true),
            (".file.m4a", "_file.m4a", 902, false),
            ("voice_1A2B3C4D.file.m4a\(android).m4a", "voice_1A2B3C4D.file.m4a\(android).m4a", chunks, true),
            ("Voice_1A2B3C4D.FILE.M4A\(android).M4A", "Voice_1A2B3C4D.FILE.M4A\(android) 2.M4A", chunks + 1, true),
            (".file.m4a\(android).m4a", "_file.m4a\(android).m4a", chunks + 2, false),
            ("voice_9F8E7D6C.file.m4a ", "voice_9F8E7D6C.file.m4a", 903, false),
        ]
        for (index, file) in files.enumerated() {
            let data = Self.content(count: file.size, multiplier: 3 + 2 * index, offset: index, modulus: 251)
            for packet in Self.packets(name: file.name, data: data) {
                groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                           data: Self.withFileId(UInt8(0x61 + index), packet))
            }
            // One at a time: each finds the one before it kept.
            let came = Self.within(seconds: 10) {
                ((try? self.fileRows(in: bed)) ?? []).filter { $0.messageFile?.fileType == .ready }.count == index + 1
            }
            XCTAssertTrue(came, "\(file.name) did not come")
        }

        let rows = try fileRows(in: bed)
        XCTAssertEqual(rows.count, files.count)
        for file in files {
            let row = try XCTUnwrap(rows.first { candidate in
                candidate.messageFile?.filePath().map { ($0 as NSString).lastPathComponent } == file.kept
            }, "nothing kept as \(file.kept)")
            let told = row.messageFile?.fileName
            XCTAssertEqual(told, file.name, "told as it is kept")
            // Its bubble, the row of the list and its notification.
            XCTAssertEqual(VoiceMessageHelper.isVoiceMessage(fileName: told, filePath: row.messageFile?.filePath()),
                           file.voice, file.name)
            XCTAssertEqual(ChatListContent.fileLine(fileName: told, outgoing: false)
                               == String(localized: "voice_message_label"), file.voice, file.name)
            XCTAssertEqual(OCTPushPreview.kind(forFileName: told) == "voice", file.voice, file.name)
        }
    }

    // MARK: - The row of a file of a member, found in the profile (MED-17 and MED-18, 15.12.2026)

    /// A file of a member that the downloads rule leaves to a tap gets a row that waits for the tap
    /// (WaitingConfirmation), and is found by its id. objcTox looked its row up in the default Realm, which holds
    /// nothing in the app: the row stayed Loading with nothing coming, and its tap only stopped it. The tap asks the
    /// group for the file; its sender sends it again, its BEGIN and its chunks, and they finish that row, which stays
    /// the member's: a fetch knows no peer number.
    func testTheRowOfAFileLeftToATapWaitsForItAndTheTapFetchesIt() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 13, offset: 5, modulus: 251)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let submanager = groups as AnyObject as! OCTSubmanagerGroups
        submanager.groupFileComesByItself = { _, _, _ in false }

        for packet in packets {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        XCTAssertTrue(Self.within(seconds: 10) { (try? self.fileRows(in: bed).count) == 1 }, "no row for the offer")
        let row = try XCTUnwrap(try fileRows(in: bed).first)
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "the row of a file left to a tap does not wait")
        let found = bed.realmManager.groupMessage(withGroupMsgIdHashHex: Self.fileIdHex, chat: bed.chat)
        XCTAssertEqual(found?.uniqueIdentifier, row.uniqueIdentifier, "the row is not found by its id")

        // The tap.
        try submanager.fetchGroupFile(forMessage: row)
        XCTAssertEqual(row.messageFile?.fileType, .loading)
        for packet in packets {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        try assertTheFileCame(into: row, of: bed, whole: photo)
    }

    /// A file of a member the person stopped while it came does not come by itself when its sender sends it again
    /// (for another member, say). Its row not found, the rule of its BEGIN never saw it stopped: the BEGIN was taken,
    /// and its chunks finished the stopped row.
    func testAFileStoppedDoesNotComeByItselfWhenItsSenderSendsItAgain() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 19, offset: 7, modulus: 233)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let row = try stoppedRow(of: packets, bed: bed, tox: tox, groups: groups)

        for packet in packets {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        let cameByItself = Self.within(seconds: 2) { row.messageFile?.fileType != .canceled }
        XCTAssertFalse(cameByItself, "a file the person stopped came by itself")
        XCTAssertEqual(try fileRows(in: bed).count, 1)
    }

    /// A file of a member the person stopped while it came, asked for again (Download again), comes into its own row,
    /// which stays the member's. Its row not found, the BEGIN of the fetch made a second row, of no peer (UINT32_MAX,
    /// stored -1: one of ours by isOutgoing), which nothing finished.
    func testAFileStoppedAndAskedForAgainComesIntoItsOwnRow() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 17, offset: 9, modulus: 241)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let row = try stoppedRow(of: packets, bed: bed, tox: tox, groups: groups)

        // Download again; its sender sends the whole file.
        try (groups as AnyObject as! OCTSubmanagerGroups).fetchGroupFile(forMessage: row)
        for packet in packets {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        try assertTheFileCame(into: row, of: bed, whole: photo)
    }

    /// KHANDAQ (28.12.2026): a file of a member the person asks for again (Download again) and stops again at once
    /// stays stopped. The queue of the transfer opens the file for the fetch and hands its BEGIN to the main thread,
    /// which ran it after the stop: the row came again, loading with nothing behind it, and when its sender sent the
    /// file again (for another member, say) the file came into it.
    func testAFileStoppedAgainBeforeTheBeginOfItsFetchStaysStoppedAndDoesNotCome() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 29, offset: 11, modulus: 227)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let submanager = groups as AnyObject as! OCTSubmanagerGroups
        let row = try stoppedRow(of: packets, bed: bed, tox: tox, groups: groups)
        let transferQueue = try fileTransferQueue(of: groups)

        // Download again: the transfer opens the file on its queue and hands the BEGIN of the fetch to the main thread;
        // the person stops the file before the main thread runs it.
        try submanager.fetchGroupFile(forMessage: row)
        transferQueue.sync {}
        try submanager.stopGroupFile(forMessage: row)
        let ran = expectation(description: "the main thread ran what the transfer handed it before the stop")
        DispatchQueue.main.async {
            ran.fulfill()
        }
        wait(for: [ran], timeout: 10)
        transferQueue.sync {}
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "the BEGIN of the fetch made the row stopped again come")
        XCTAssertEqual(row.messageFile?.pausedBy, .userCancel, "the row stopped again lost the mark of the stop")

        // Its sender sends the whole file again.
        for packet in packets {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        XCTAssertFalse(Self.within(seconds: 3) { row.messageFile?.fileType == .ready },
                       "a file the person stopped came")
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "the row of a file the person stopped is not stopped")
        XCTAssertEqual(keptCopies(of: photo), [], "something of the file the person stopped is kept")
        XCTAssertEqual(try fileRows(in: bed).count, 1)
    }

    /// KHANDAQ (28.12.2026): a file of a member the app closed on, as a start leaves its row (cancelled, with that mark
    /// and none of a stop), takes the BEGIN of its sender as before when they send it again: the row comes at once, and
    /// the file into it.
    func testAFileTheAppClosedOnTakesTheBeginOfItsSenderAndComesIntoItsRow() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 31, offset: 13, modulus: 229)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let row = try stoppedRow(of: packets, bed: bed, tox: tox, groups: groups)
        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        row.messageFile?.pausedBy = .appClosed
        try realm.commitWriteTransaction()

        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packets[0])
        XCTAssertTrue(Self.within(seconds: 10) { row.messageFile?.fileType == .loading },
                      "the BEGIN of its sender did not take the row of a file the app closed on")
        for packet in packets.dropFirst() {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        try assertTheFileCame(into: row, of: bed, whole: photo)
    }

    /// KHANDAQ (28.12.2026): a file of a member the person stops while it comes does not come when the BEGIN of its
    /// sender comes again (Android sends one with each resend it serves) while the stop is on its way to the queue of
    /// the transfer. The transfer took that BEGIN for the file that still came, and once the stop had run it opened the
    /// file again for it: the row came again, and the chunks that followed brought the file into it.
    func testAFileStoppedAsTheBeginOfItsSenderComesAgainDoesNotCome() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 37, offset: 17, modulus: 223)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let submanager = groups as AnyObject as! OCTSubmanagerGroups
        let row = try comingRow(of: packets, bed: bed, tox: tox, groups: groups)
        let transferQueue = try fileTransferQueue(of: groups)

        // The queue of the transfer is busy (with the chunks of other files, say) as the person stops the file and the
        // BEGIN of its sender comes again: both wait for it, the stop first.
        let busy = DispatchSemaphore(value: 0)
        transferQueue.async {
            busy.wait()
        }
        XCTAssertNoThrow(try submanager.stopGroupFile(forMessage: row))
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packets[0])
        busy.signal()
        transferQueue.sync {}
        let ran = expectation(description: "the main thread ran what the transfer handed it after the stop")
        DispatchQueue.main.async {
            ran.fulfill()
        }
        wait(for: [ran], timeout: 10)
        transferQueue.sync {}
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "the BEGIN of its sender made the stopped row come again")
        XCTAssertEqual(row.messageFile?.pausedBy, .userCancel, "the stopped row lost the mark of the stop")
        XCTAssertEqual(try filePathsInProgress(of: groups), [], "the transfer goes on with the file the person stopped")

        // The chunks of the file, all of them.
        for packet in packets.dropFirst() {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        XCTAssertFalse(Self.within(seconds: 3) { row.messageFile?.fileType == .ready },
                       "a file the person stopped came")
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "the row of a file the person stopped is not stopped")
        XCTAssertEqual(keptCopies(of: photo), [], "something of the file the person stopped is kept")
        XCTAssertEqual(try fileRows(in: bed).count, 1)
    }

    /// KHANDAQ (28.12.2026): a file of a member the person stops just as its last chunk is in stays stopped. The queue
    /// of the transfer has put the file together and handed it to the main thread, which took it after the stop: the
    /// row the person stopped ended with the file.
    func testAFileStoppedAsItsLastChunkIsInStaysStopped() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 41, offset: 19, modulus: 211)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let submanager = groups as AnyObject as! OCTSubmanagerGroups
        let row = try comingRow(of: packets, bed: bed, tox: tox, groups: groups)
        let transferQueue = try fileTransferQueue(of: groups)

        // The rest of its chunks: the transfer puts the file together on its queue and hands it to the main thread; the
        // person stops the file before the main thread takes it.
        for packet in packets.dropFirst(2) {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        transferQueue.sync {}
        try submanager.stopGroupFile(forMessage: row)
        let ran = expectation(description: "the main thread ran what the transfer handed it before the stop")
        DispatchQueue.main.async {
            ran.fulfill()
        }
        wait(for: [ran], timeout: 10)
        transferQueue.sync {}
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "the file the person stopped came")
        XCTAssertEqual(row.messageFile?.pausedBy, .userCancel, "the stopped row lost the mark of the stop")
        XCTAssertEqual(keptCopies(of: photo), [], "something of the file the person stopped is kept")
        XCTAssertEqual(try fileRows(in: bed).count, 1)
    }

    /// KHANDAQ (28.12.2026): a file of a member in one packet that the person asked for (a tap) and stops just as its
    /// sender sends it stays stopped. The transfer took the packet for the file the tap opened while the stop was on
    /// its way to the queue of the transfer, and put the file together after the stop: the row the person stopped
    /// ended with the file.
    func testAFileOfOnePacketStoppedAsItComesForItsTapStaysStopped() throws {
        let small = Self.content(count: 5000, multiplier: 43, offset: 23, modulus: 199)
        let packets = Self.packets(name: "small.jpg", data: small)
        XCTAssertEqual(packets.count, 1)
        let (bed, tox, groups) = try submanagerOfMembers()
        let submanager = groups as AnyObject as! OCTSubmanagerGroups
        submanager.groupFileComesByItself = { _, _, _ in false }
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packets[0])
        XCTAssertTrue(Self.within(seconds: 10) { (try? self.fileRows(in: bed).count) == 1 }, "no row for the offer")
        let row = try XCTUnwrap(try fileRows(in: bed).first)
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "the row of a file left to a tap does not wait")
        let transferQueue = try fileTransferQueue(of: groups)

        // The tap: the transfer opens the file on its queue and hands the BEGIN of the fetch to the main thread, which
        // runs it.
        try submanager.fetchGroupFile(forMessage: row)
        transferQueue.sync {}
        let begun = expectation(description: "the main thread ran the BEGIN of the fetch")
        DispatchQueue.main.async {
            begun.fulfill()
        }
        wait(for: [begun], timeout: 10)
        XCTAssertEqual(row.messageFile?.fileType, .loading)

        // The queue of the transfer is busy as the person stops the file and its sender sends it, in its one packet:
        // both wait for it, the stop first.
        let busy = DispatchSemaphore(value: 0)
        transferQueue.async {
            busy.wait()
        }
        XCTAssertNoThrow(try submanager.stopGroupFile(forMessage: row))
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packets[0])
        busy.signal()
        transferQueue.sync {}
        let ran = expectation(description: "the main thread ran what the transfer handed it after the stop")
        DispatchQueue.main.async {
            ran.fulfill()
        }
        wait(for: [ran], timeout: 10)
        transferQueue.sync {}
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "the file the person stopped came")
        XCTAssertEqual(row.messageFile?.pausedBy, .userCancel, "the stopped row lost the mark of the stop")
        XCTAssertEqual(keptCopies(of: small), [], "something of the file the person stopped is kept")
        XCTAssertEqual(try fileRows(in: bed).count, 1)
    }

    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the row of a member's file whose sender left the group while it
    /// came stays loading and waits for them (the Connection mark: "Waiting for the connection" with its bar), past the
    /// silence that ends one whose sender is there; once they are back the mark goes, and the rest of the file
    /// completes that row. Rounds of 50 ms here.
    func testTheRowOfAFileWhoseSenderLeftWaitsForThemAndGoesOn() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 23, offset: 3, modulus: 239)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let setUp = NSSelectorFromString("setupFileTransferIfNeeded")
        XCTAssertTrue(groups.responds(to: setUp), "no transfer to set up")
        _ = groups.perform(setUp)
        let object = try XCTUnwrap(groups.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        // The app's copy of the class, which this bundle's Swift does not take for its own.
        let transfer = unsafeBitCast(object, to: OCTNgcGroupFileTransfer.self)
        transfer.nackIntervalMs = 50
        let inGroup = SenderInGroupFlag()
        transfer.peerIdForPublicKeyBlock = { _, key in
            return inGroup.value && key.caseInsensitiveCompare(Self.desktopKey) == .orderedSame ? 1 : 0
        }
        func waits(_ row: OCTMessageAbstract) -> Bool {
            return ((row.messageFile?.pausedBy.rawValue ?? 0) & OCTMessageFilePausedBy.connection.rawValue) != 0
        }

        for packet in packets.prefix(2) {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        XCTAssertTrue(Self.within(seconds: 10) { (try? self.fileRows(in: bed).count) == 1 }, "no row for the offer")
        let row = try XCTUnwrap(try fileRows(in: bed).first)
        XCTAssertTrue(Self.within(seconds: 10) { waits(row) }, "the row of a file whose sender left does not wait")
        XCTAssertFalse(Self.within(seconds: 2.5) { row.messageFile?.fileType != .loading },
                       "the row of a file whose sender left ended")
        XCTAssertTrue(waits(row), "the row of a file whose sender left waits no more")
        XCTAssertEqual(ChatGenericFileCellModel.groupLoadingState(cutByConnection: waits(row)), .waitingConnection)

        inGroup.value = true
        XCTAssertTrue(Self.within(seconds: 10) { !waits(row) }, "the row of a file whose sender is back still waits")
        XCTAssertEqual(row.messageFile?.fileType, .loading)
        for packet in packets.dropFirst(2) {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        try assertTheFileCame(into: row, of: bed, whole: photo)
    }

    // MARK: - The STOP of a member's file (KHANDAQ MED-16, docs/LARGE-FILES.md sections 3 and 5)

    /// The STOP of the file 00..1F of the desktop, of v1 (01 15), as the vectors write it (stopPacket).
    private static let stopOfTheFile = GroupFileAloneLog.stop(of: Data((0 ..< 32).map { UInt8($0) }), version: 1)

    /// Cancel on a member's file that comes tells its sender, to it alone and once, with a STOP of v1. Before, the
    /// sender was never told and went on sending the file here.
    func testCancelOnAMembersFileTellsItsSenderOnce() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 47, offset: 29, modulus: 197)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let (_, told) = try toldTransfer(of: groups)
        _ = try stoppedRow(of: packets, bed: bed, tox: tox, groups: groups)
        XCTAssertTrue(Self.within(seconds: 10) { !told.stops.isEmpty }, "its sender was not told")
        XCTAssertFalse(Self.within(seconds: 0.5) { told.stops.count > 1 }, "its sender was told twice")
        XCTAssertEqual(told.stops.map { $0.peer }, [1])
        XCTAssertEqual(told.stops.map { $0.packet }, [Self.stopOfTheFile])
    }

    /// Decline on a member's file whose row waits for a tap tells its sender too, in the version the size of its row
    /// says: nothing of the file is here.
    func testDeclineOnAMembersFileThatWaitsForATapTellsItsSender() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 53, offset: 31, modulus: 193)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let submanager = groups as AnyObject as! OCTSubmanagerGroups
        submanager.groupFileComesByItself = { _, _, _ in false }
        let (_, told) = try toldTransfer(of: groups)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packets[0])
        XCTAssertTrue(Self.within(seconds: 10) { (try? self.fileRows(in: bed).count) == 1 }, "no row for the offer")
        let row = try XCTUnwrap(try fileRows(in: bed).first)
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "the row of a file left to a tap does not wait")

        try submanager.stopGroupFile(forMessage: row)
        XCTAssertTrue(Self.within(seconds: 10) { !told.stops.isEmpty }, "its sender was not told")
        XCTAssertFalse(Self.within(seconds: 0.5) { told.stops.count > 1 }, "its sender was told twice")
        XCTAssertEqual(told.stops.map { $0.peer }, [1])
        XCTAssertEqual(told.stops.map { $0.packet }, [Self.stopOfTheFile])
    }

    /// Delete for me on a member's file that still comes stops it here and tells its sender once, as Cancel does; the
    /// row goes, and the chunks that come after it keep nothing. Before, the file came to its end and its bytes were
    /// thrown away.
    func testDeleteForMeOnAMembersFileThatComesStopsItAndTellsItsSenderOnce() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 59, offset: 37, modulus: 191)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let submanager = groups as AnyObject as! OCTSubmanagerGroups
        let (_, told) = try toldTransfer(of: groups)
        let row = try comingRow(of: packets, bed: bed, tox: tox, groups: groups)

        submanager.removeGroupMessages([row], in: bed.chat)
        XCTAssertTrue(Self.within(seconds: 10) { !told.stops.isEmpty }, "its sender was not told")
        XCTAssertFalse(Self.within(seconds: 0.5) { told.stops.count > 1 }, "its sender was told twice")
        XCTAssertEqual(told.stops.map { $0.peer }, [1])
        XCTAssertEqual(told.stops.map { $0.packet }, [Self.stopOfTheFile])
        XCTAssertEqual(try fileRows(in: bed).count, 0, "the row deleted here stayed")

        for packet in packets.dropFirst(2) {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        try settle(groups)
        XCTAssertEqual(keptCopies(of: photo), [], "something of the file deleted here is kept")
        XCTAssertEqual(try fileRows(in: bed).count, 0, "the file deleted here came back")
    }

    /// A member's file that still comes when its end comes (a timer, a deletion of its author) stops here and tells its
    /// sender once, as Delete for me does; a file that came whole tells nobody.
    func testAMembersFileThatStillComesAtItsEndTellsItsSenderOnce() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 61, offset: 41, modulus: 181)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let small = Self.content(count: 5000, multiplier: 67, offset: 43, modulus: 179)
        let smallPackets = Self.packets(name: "small.jpg", data: small).map { Self.withFileId(0x45, $0) }
        XCTAssertEqual(smallPackets.count, 1)
        let (bed, tox, groups) = try submanagerOfMembers()
        let (_, told) = try toldTransfer(of: groups)
        _ = try comingRow(of: packets, bed: bed, tox: tox, groups: groups)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: smallPackets[0])
        XCTAssertTrue(Self.within(seconds: 15) {
            (try? self.fileRows(in: bed))?.contains { $0.messageFile?.fileType == .ready } == true
        }, "the file of one packet did not come")
        let rows = try fileRows(in: bed)
        XCTAssertEqual(rows.count, 2)

        let atTheirEnd = NSSelectorFromString("removeGroupMessagesAtTheirEnd:inChat:")
        XCTAssertTrue(groups.responds(to: atTheirEnd), "no removal of rows at their end")
        _ = groups.perform(atTheirEnd, with: rows, with: bed.chat)
        XCTAssertTrue(Self.within(seconds: 10) { !told.stops.isEmpty }, "its sender was not told")
        XCTAssertFalse(Self.within(seconds: 0.5) { told.stops.count > 1 }, "its sender was told twice, or of the other")
        XCTAssertEqual(told.stops.map { $0.peer }, [1])
        XCTAssertEqual(told.stops.map { $0.packet }, [Self.stopOfTheFile])
        XCTAssertEqual(try fileRows(in: bed).count, 0)
    }

    /// Clear history on a group whose member's file still comes stops it here and tells its sender once.
    func testClearHistoryStopsAMembersFileThatComesAndTellsItsSenderOnce() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 71, offset: 47, modulus: 173)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let submanager = groups as AnyObject as! OCTSubmanagerGroups
        let (_, told) = try toldTransfer(of: groups)
        _ = try comingRow(of: packets, bed: bed, tox: tox, groups: groups)

        submanager.removeAllMessages(in: bed.chat, removeChat: false, leaveGroup: false)
        XCTAssertTrue(Self.within(seconds: 10) { !told.stops.isEmpty }, "its sender was not told")
        XCTAssertFalse(Self.within(seconds: 0.5) { told.stops.count > 1 }, "its sender was told twice")
        XCTAssertEqual(told.stops.map { $0.peer }, [1])
        XCTAssertEqual(told.stops.map { $0.packet }, [Self.stopOfTheFile])
        XCTAssertEqual(try fileRows(in: bed).count, 0)
    }

    /// A BEGIN of a file stopped here (its sender sends it again, for another member or after a restart of its app) is
    /// answered with a STOP to that member alone, once in 5 s for the file and that member: a sender keeps a STOP in
    /// memory only. The row stays stopped.
    func testABeginOfAFileStoppedHereIsAnsweredOnceIn5S() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 73, offset: 53, modulus: 167)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let (transfer, told) = try toldTransfer(of: groups)
        let shift = GroupFileStopValue<UInt64>(0)
        let realNow = transfer.nowMsBlock
        transfer.nowMsBlock = { realNow() + shift.value }
        let row = try stoppedRow(of: packets, bed: bed, tox: tox, groups: groups)
        XCTAssertTrue(Self.within(seconds: 10) { told.stops.count == 1 }, "Cancel did not tell its sender")

        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packets[0])
        XCTAssertTrue(Self.within(seconds: 10) { told.stops.count == 2 }, "its BEGIN was not answered")
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packets[0])
        XCTAssertFalse(Self.within(seconds: 1) { told.stops.count > 2 }, "its BEGIN was answered twice within 5 s")
        shift.value = kOCTNgcFileStopsAnswerGapMs
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packets[0])
        XCTAssertTrue(Self.within(seconds: 10) { told.stops.count == 3 }, "its BEGIN was not answered after 5 s")
        XCTAssertEqual(told.stops.map { $0.peer }, [1, 1, 1])
        XCTAssertEqual(Set(told.stops.map { $0.packet }), [Self.stopOfTheFile])
        try settle(groups)
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "a BEGIN made the stopped row come again")
        XCTAssertEqual(try fileRows(in: bed).count, 1)
    }

    /// A BEGIN of a file deleted here is answered with a STOP to its sender alone, and the file does not come back: the
    /// transfer forgets it again, no row, and nothing of it kept. Before, it came to its end, and its bytes were thrown
    /// away.
    func testABeginOfAFileDeletedHereIsAnsweredAndTheFileDoesNotComeBack() throws {
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 79, offset: 59, modulus: 163)
        let packets = Self.packets(name: "photo.jpg", data: photo)
        let (bed, tox, groups) = try submanagerOfMembers()
        let submanager = groups as AnyObject as! OCTSubmanagerGroups
        let (_, told) = try toldTransfer(of: groups)
        let row = try comingRow(of: packets, bed: bed, tox: tox, groups: groups)
        submanager.removeGroupMessages([row], in: bed.chat)
        XCTAssertTrue(Self.within(seconds: 10) { told.stops.count == 1 }, "Delete for me did not tell its sender")
        try settle(groups)

        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packets[0])
        XCTAssertTrue(Self.within(seconds: 10) { told.stops.count == 2 }, "its BEGIN was not answered")
        try settle(groups)
        XCTAssertEqual(try filePathsInProgress(of: groups), [], "the transfer takes the file deleted here again")
        for packet in packets.dropFirst() {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        try settle(groups)
        XCTAssertFalse(Self.within(seconds: 2) { (try? self.fileRows(in: bed).count) != 0 },
                       "the file deleted here came back")
        try settle(groups)
        XCTAssertEqual(keptCopies(of: photo), [], "something of the file deleted here is kept")
        XCTAssertEqual(told.stops.map { $0.peer }, [1, 1])
    }

    /// A STOP that comes to this device alone, as toxcore hands it over, ends the send of another member's file this
    /// device holds to the member that stopped it (GRP-28 rule 7), at its next packet; a request of that member for
    /// the file to this device as its holder (02 54) takes back its STOP, which this device keeps (OCTNgcFileStops).
    func testAStopThatComesToUsAloneEndsTheServeOfAFileToThatMember() throws {
        let held = Self.content(count: 3 * Self.chunkPayload + 5, multiplier: 83, offset: 61, modulus: 157)
        let path = incoming.appendingPathComponent("held.bin")
        try held.write(to: path)
        let (bed, tox, groups) = try submanagerOfMembers()
        let (transfer, told) = try toldTransfer(of: groups)
        let theirId = Data(repeating: 0x6E, count: 32)
        let theirIdHex = String(repeating: "6E", count: 32)
        let atChunk = DispatchSemaphore(value: 0)
        let goOn = DispatchSemaphore(value: 0)
        told.on("0", to: 1) {
            atChunk.signal()
            _ = goOn.wait(timeout: .now() + 10)
        }

        transfer.serveTheirFile(atPath: path.path, groupNumber: bed.group, peerId: 1, msgIdHex: theirIdHex,
                                fileSize: UInt64(held.count), signedName: Data("held.bin".utf8),
                                created: 1_766_400_000, tail: Data(), chunks: nil)
        XCTAssertEqual(atChunk.wait(timeout: .now() + 10), .success, "the serve did not reach its first chunk")
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 1,
                   data: GroupFileAloneLog.stop(of: theirId, version: 1))
        goOn.signal()
        XCTAssertTrue(Self.within(seconds: 10) {
            !transfer.servesTheirFile(withMsgIdHex: theirIdHex, groupNumber: bed.group, toPeerId: 1)
        }, "the serve did not end")
        XCTAssertEqual(told.kinds(to: 1), ["begin", "0"])

        let stops = try XCTUnwrap(fileStops(of: transfer))
        let fileKey = "\(bed.group):\(theirIdHex.lowercased())"
        XCTAssertTrue(stops.has(file: fileKey, member: Self.desktopKey), "the STOP of the member was not kept")
        let request = try XCTUnwrap(OCTGroupFileHolderRequest.packet(fileId: theirId, chunks: []))
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 1, data: request)
        XCTAssertFalse(stops.has(file: fileKey, member: Self.desktopKey), "its request did not take back its STOP")
    }

    // MARK: - A ban that comes to hold while a member's file comes (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36)

    /// Another member of the group, at peer 2, and the id of their file; a moderator, at peer 15, whose entries ban
    /// and unban members.
    private static let otherMemberKey = String(repeating: "E2", count: 32)
    private static let otherFileIdHex = String(repeating: "47", count: 32)
    private static let moderatorKey = String(repeating: "F6", count: 32)
    private static let moderatorPeer: UInt32 = 15

    /// docs/GROUP-MODERATION.md rule 32: a member's file that comes when a ban of that member comes to hold stops here
    /// at once, as on Cancel (Android's NgcGroupFileTransfer.stopKeptOut): its row stops, its sender is told once, its
    /// part goes, and the chunks that come after keep nothing. Its sender wrote it before the ban's time, so it is what
    /// the member sends live that the ban keeps out. Before, it came into its row. Another member's file that comes
    /// meanwhile comes whole.
    func testAMembersFileThatComesStopsWhenABanOfThatMemberComesToHold() throws {
        let now = UInt64(Date().timeIntervalSince1970)
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 89, offset: 67, modulus: 151)
        let packets = Self.packets(name: "photo.jpg", data: photo, created: UInt32(now - 600))
        let other = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 97, offset: 71, modulus: 149)
        let otherPackets = Self.packets(name: "other.jpg", data: other).map { Self.withFileId(0x47, $0) }
        let (bed, tox, groups) = try submanagerOfMembers()
        let told = try toldTransferOfTwoMembers(of: groups, tox: tox)
        let row = try comingRow(of: packets, bed: bed, tox: tox, groups: groups)
        let otherRow = try comingRowOfTheOtherMember(of: otherPackets, bed: bed, tox: tox, groups: groups)
        try settle(groups)

        try moderate([ModerationClasses.entry.ban(key: try Self.key(Self.desktopKey), at: now - 60)],
                     bed: bed, tox: tox, groups: groups)
        let chatId = try XCTUnwrap(bed.chat.groupChatIdHex)
        XCTAssertTrue(groups.groupModerations.isBanned(key: Self.desktopKey, chatId: chatId), "the ban was not taken")
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "the file of the member banned goes on coming")
        XCTAssertEqual(row.messageFile?.pausedBy, .userCancel, "its row does not stand as stopped")
        try fileTransferQueue(of: groups).sync {}
        XCTAssertEqual(parts(ofFile: Self.fileIdHex), [], "its part stayed")
        XCTAssertTrue(Self.within(seconds: 10) { !told.stops.isEmpty }, "its sender was not told")
        XCTAssertFalse(Self.within(seconds: 0.5) { told.stops.count > 1 }, "its sender was told twice")
        XCTAssertEqual(told.stops.map { $0.peer }, [1])
        XCTAssertEqual(told.stops.map { $0.packet }, [Self.stopOfTheFile])

        for packet in packets.dropFirst(2) {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        for packet in otherPackets.dropFirst(2) {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 2, data: packet)
        }
        XCTAssertTrue(Self.within(seconds: 15) { otherRow.messageFile?.fileType == .ready },
                      "the file of the other member did not come")
        XCTAssertEqual(FileManager.default.contents(atPath: try XCTUnwrap(otherRow.messageFile?.filePath())), other)
        try settle(groups)
        XCTAssertEqual(keptCopies(of: photo), [], "something of the file of the member banned is kept")
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "the chunks after the ban brought the file into its row")
    }

    /// Rule 32: a BEGIN the transfer took before a ban of its member came to hold keeps nothing. Its row, written as
    /// its offer came (GRP-16, docs/PARITY.md), stops at once as on Cancel, its sender told once, and the BEGIN, when
    /// it reaches the main thread, leaves that row stopped and makes no other. Its chunks keep nothing. Another member,
    /// banned and unbanned before their file (rule 33), has their file come whole meanwhile.
    func testABeginTakenBeforeABanOfItsMemberCameToHoldStopsTheRowOfItsOfferAndKeepsNothing() throws {
        let now = UInt64(Date().timeIntervalSince1970)
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 101, offset: 73, modulus: 139)
        let packets = Self.packets(name: "photo.jpg", data: photo, created: UInt32(now - 600))
        let other = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 103, offset: 79, modulus: 137)
        let otherPackets = Self.packets(name: "other.jpg", data: other).map { Self.withFileId(0x47, $0) }
        let (bed, tox, groups) = try submanagerOfMembers()
        let told = try toldTransferOfTwoMembers(of: groups, tox: tox)
        let otherKey = try Self.key(Self.otherMemberKey)
        try moderate([ModerationClasses.entry.ban(key: otherKey, at: now - 300),
                      ModerationClasses.entry.unban(key: otherKey, at: now - 200)], bed: bed, tox: tox, groups: groups)
        let chatId = try XCTUnwrap(bed.chat.groupChatIdHex)
        XCTAssertEqual(groups.groupModerations.held(chatId: chatId).count, 1, "the moderator's entries were not taken")
        XCTAssertFalse(groups.groupModerations.isBanned(key: Self.otherMemberKey, chatId: chatId))
        let otherRow = try comingRowOfTheOtherMember(of: otherPackets, bed: bed, tox: tox, groups: groups)
        let queue = try fileTransferQueue(of: groups)

        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packets[0])
        let row = try XCTUnwrap(try fileRows(in: bed).first {
            $0.messageFile?.groupMsgIdHashHex?.uppercased() == Self.fileIdHex
        }, "the offer wrote no row")
        queue.sync {}
        XCTAssertEqual(parts(ofFile: Self.fileIdHex).count, 1, "the transfer did not take the BEGIN")
        try moderate([ModerationClasses.entry.ban(key: try Self.key(Self.desktopKey), at: now - 60)],
                     bed: bed, tox: tox, groups: groups)
        XCTAssertTrue(groups.groupModerations.isBanned(key: Self.desktopKey, chatId: chatId), "the ban was not taken")
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "the row of the file goes on loading")
        let stopped = row.messageFile.map { ($0.pausedBy.rawValue & OCTMessageFilePausedBy.userCancel.rawValue) != 0 }
        XCTAssertTrue(stopped ?? false, "the row is not stopped as on Cancel")
        queue.sync {}
        XCTAssertEqual(parts(ofFile: Self.fileIdHex), [], "the file goes on coming")
        XCTAssertTrue(Self.within(seconds: 10) { !told.stops.isEmpty }, "its sender was not told")
        XCTAssertFalse(Self.within(seconds: 0.5) { told.stops.count > 1 }, "its sender was told twice")
        XCTAssertEqual(told.stops.map { $0.peer }, [1])
        XCTAssertEqual(told.stops.map { $0.packet }, [Self.stopOfTheFile])
        try settle(groups)
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "its BEGIN made the row come again after the ban")
        XCTAssertEqual(try fileRows(in: bed).count, 2, "its BEGIN made a row after the ban")
        XCTAssertFalse(otherRow.isInvalidated)

        for packet in packets.dropFirst() {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        for packet in otherPackets.dropFirst(2) {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 2, data: packet)
        }
        XCTAssertTrue(Self.within(seconds: 15) { otherRow.messageFile?.fileType == .ready },
                      "the file of the member unbanned did not come")
        try settle(groups)
        XCTAssertEqual(keptCopies(of: photo), [], "something of the file of the member banned is kept")
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "the file of the member banned came into its row")
        XCTAssertEqual(try fileRows(in: bed).count, 2, "the file of the member banned came into a row")
    }

    /// Rule 32: a member's file put together before a ban of its member came to hold, whose end the main thread had
    /// still to take, does not come into its row: the copy goes, the row stops as on Cancel, and its sender is told.
    func testAFileWholeBeforeABanOfItsMemberCameToHoldDoesNotComeIntoItsRow() throws {
        let now = UInt64(Date().timeIntervalSince1970)
        let photo = Self.content(count: 2 * Self.chunkPayload + 77, multiplier: 107, offset: 83, modulus: 131)
        let packets = Self.packets(name: "photo.jpg", data: photo, created: UInt32(now - 600))
        let (bed, tox, groups) = try submanagerOfMembers()
        let (_, told) = try toldTransfer(of: groups)
        let row = try comingRow(of: packets, bed: bed, tox: tox, groups: groups)
        let queue = try fileTransferQueue(of: groups)

        for packet in packets.dropFirst(2) {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        queue.sync {}
        XCTAssertEqual(try filePathsInProgress(of: groups), [], "the file was not put together")
        try moderate([ModerationClasses.entry.ban(key: try Self.key(Self.desktopKey), at: now - 60)],
                     bed: bed, tox: tox, groups: groups)
        try settle(groups)
        XCTAssertNotEqual(row.messageFile?.fileType, .ready, "the file came into its row after the ban")
        XCTAssertEqual(row.messageFile?.fileType, .canceled)
        XCTAssertEqual(row.messageFile?.pausedBy, .userCancel, "its row does not stand as stopped")
        XCTAssertEqual(keptCopies(of: photo), [], "the copy put together stayed")
        XCTAssertTrue(Self.within(seconds: 10) { !told.stops.isEmpty }, "its sender was not told")
        XCTAssertFalse(Self.within(seconds: 0.5) { told.stops.count > 1 }, "its sender was told twice")
        XCTAssertEqual(told.stops.map { $0.peer }, [1])
        XCTAssertEqual(told.stops.map { $0.packet }, [Self.stopOfTheFile])
        XCTAssertEqual(try fileRows(in: bed).count, 1)
    }

    /// toldTransfer(of:) with the other member in the group too, at peer 2.
    private func toldTransferOfTwoMembers(of groups: OCTSubmanagerGroupsImpl, tox: MembersTox) throws
        -> GroupFileAloneLog {
        tox.peers.append(MembersTox.Peer(peerId: 2, key: Self.otherMemberKey, name: "Other", role: .user, online: true))
        let (transfer, told) = try toldTransfer(of: groups)
        transfer.peerIdForPublicKeyBlock = { _, key in
            if key.caseInsensitiveCompare(Self.desktopKey) == .orderedSame {
                return 1
            }
            return key.caseInsensitiveCompare(Self.otherMemberKey) == .orderedSame ? 2 : 0
        }
        return told
    }

    /// The row of the other member's file of `packets`, which comes: its BEGIN and its first chunk came, from peer 2.
    private func comingRowOfTheOtherMember(of packets: [Data], bed: GroupTestBed, tox: MembersTox,
                                           groups: OCTSubmanagerGroupsImpl) throws -> OCTMessageAbstract {
        for packet in packets.prefix(2) {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 2, data: packet)
        }
        let id = Self.otherFileIdHex
        XCTAssertTrue(Self.within(seconds: 10) {
            (try? self.fileRows(in: bed))?.contains { $0.messageFile?.groupMsgIdHashHex?.uppercased() == id } == true
        }, "no row for the offer of the other member")
        let row = try XCTUnwrap(try fileRows(in: bed).first { $0.messageFile?.groupMsgIdHashHex?.uppercased() == id })
        XCTAssertEqual(row.messageFile?.fileType, .loading)
        return row
    }

    /// The moderator's `entries`, sent to the group as they come when the moderator gives them, taken here at once
    /// (docs/GROUP-MODERATION.md rules 14 and 32); the moderator is in the group from the first.
    private func moderate(_ entries: [OCTGroupModerationEntry], bed: GroupTestBed, tox: MembersTox,
                          groups: OCTSubmanagerGroupsImpl) throws {
        if !tox.peers.contains(where: { $0.peerId == Self.moderatorPeer }) {
            tox.peers.append(MembersTox.Peer(peerId: Self.moderatorPeer, key: Self.moderatorKey, name: "Moderator",
                                             role: .moderator, online: true))
        }
        let packet = ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: entries)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: Self.moderatorPeer, data: packet)
    }

    /// The bytes of the key `hex`.
    private static func key(_ hex: String) throws -> Data {
        return try XCTUnwrap(OCTNewMemberHistory.data(hex: hex), "no key: \(hex)")
    }

    /// The hidden part of the file `idHex` in the folder of the groups of the test, each by its path in it.
    private func parts(ofFile idHex: String) -> [String] {
        let name = "." + idHex.lowercased() + ".part"
        let names = FileManager.default.enumerator(atPath: incoming.path)?.allObjects as? [String] ?? []
        return names.filter { ($0 as NSString).lastPathComponent == name }.sorted()
    }

    /// The transfer of `groups`, set up, of the app's copy of the class
    /// (testTheRowOfAFileWhoseSenderLeftWaitsForThemAndGoesOn); what it sends a member alone goes to the log with it,
    /// not to toxcore, and the desktop, at peer 1, is in the group.
    private func toldTransfer(of groups: OCTSubmanagerGroupsImpl) throws
        -> (OCTNgcGroupFileTransfer, GroupFileAloneLog) {
        let setUp = NSSelectorFromString("setupFileTransferIfNeeded")
        XCTAssertTrue(groups.responds(to: setUp), "no transfer to set up")
        _ = groups.perform(setUp)
        let object = try XCTUnwrap(groups.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        // As AnyObject, or Swift warns and offers unsafeDowncast, whose check of the class the app's copy fails.
        let transfer = unsafeBitCast(object as AnyObject, to: OCTNgcGroupFileTransfer.self)
        let log = GroupFileAloneLog()
        transfer.sendPrivatePacketBlock = { _, peer, packet, _ in
            log.add(packet, to: peer)
            return true
        }
        transfer.peerIdForPublicKeyBlock = { _, key in
            return key.caseInsensitiveCompare(Self.desktopKey) == .orderedSame ? 1 : 0
        }
        return (transfer, log)
    }

    /// The STOPs `transfer` keeps of its members (OCTNgcFileStops), of the app's copy of the class; nil, and a
    /// failure, for a transfer that keeps none.
    private func fileStops(of transfer: OCTNgcGroupFileTransfer) -> OCTNgcFileStops? {
        guard transfer.responds(to: NSSelectorFromString("stops")),
              let object = transfer.value(forKey: "stops") as? NSObject else {
            XCTFail("the transfer keeps no STOPs")
            return nil
        }
        return unsafeBitCast(object as AnyObject, to: OCTNgcFileStops.self)
    }

    /// Waits until what went to the queue of the transfer of `groups` ran, and what it handed the main thread.
    private func settle(_ groups: OCTSubmanagerGroupsImpl) throws {
        let queue = try fileTransferQueue(of: groups)
        queue.sync {}
        let ran = expectation(description: "the main thread ran what the transfer handed it")
        DispatchQueue.main.async {
            ran.fulfill()
        }
        wait(for: [ran], timeout: 10)
        queue.sync {}
    }

    /// The row of the file of `packets`, which came in part and the person stopped (Cancel).
    private func stoppedRow(of packets: [Data], bed: GroupTestBed, tox: MembersTox,
                            groups: OCTSubmanagerGroupsImpl) throws -> OCTMessageAbstract {
        let row = try comingRow(of: packets, bed: bed, tox: tox, groups: groups)
        try (groups as AnyObject as! OCTSubmanagerGroups).stopGroupFile(forMessage: row)
        XCTAssertEqual(row.messageFile?.fileType, .canceled)
        return row
    }

    /// The row of the file of `packets`, which comes: its BEGIN and its first chunk came.
    private func comingRow(of packets: [Data], bed: GroupTestBed, tox: MembersTox,
                           groups: OCTSubmanagerGroupsImpl) throws -> OCTMessageAbstract {
        for packet in packets.prefix(2) {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        }
        XCTAssertTrue(Self.within(seconds: 10) { (try? self.fileRows(in: bed).count) == 1 }, "no row for the offer")
        let row = try XCTUnwrap(try fileRows(in: bed).first)
        XCTAssertEqual(row.messageFile?.fileType, .loading)
        return row
    }

    /// The queue of the transfer of `groups` that the packets of a file, its fetch and its stop go through (sendQueue).
    private func fileTransferQueue(of groups: OCTSubmanagerGroupsImpl) throws -> DispatchQueue {
        let transfer = try XCTUnwrap(groups.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        return try XCTUnwrap(transfer.value(forKey: "sendQueue") as? DispatchQueue, "no queue of the transfer")
    }

    /// The files the transfer of `groups` puts together now and their parts (incomingFilePathsInProgress).
    private func filePathsInProgress(of groups: OCTSubmanagerGroupsImpl) throws -> Set<String> {
        let transfer = try XCTUnwrap(groups.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        return try XCTUnwrap(transfer.value(forKey: "incomingFilePathsInProgress") as? Set<String>,
                             "no files of the transfer")
    }

    /// The files in the folder of the groups of the test that hold `data`, and each hidden part of a file left in it.
    private func keptCopies(of data: Data) -> [String] {
        let root = incoming.path
        let names = FileManager.default.enumerator(atPath: root)?.allObjects as? [String] ?? []
        return names.filter { name in
            let path = (root as NSString).appendingPathComponent(name)
            return name.hasSuffix(".part") || FileManager.default.contents(atPath: path) == data
        }.sorted()
    }

    /// The lookups of the rows of the files of a group read the profile: a file of a member by its id, and by its name
    /// while it comes; one of ours that the sync of a member confirms, then delivered. How far a file of a member came
    /// shows on its row while it comes, and on no row of ours or one that waits for its tap. Each lookup read the
    /// default Realm, which holds nothing in the app.
    func testTheRowsOfTheFilesOfAGroupAreLookedUpInTheProfile() throws {
        let (bed, _, groups) = try submanagerOfMembers()
        let realmManager = bed.realmManager
        let theirsId = String(repeating: "A1", count: 32)
        let waitingId = String(repeating: "C3", count: 32)
        let oursId = String(repeating: "B2", count: 32)
        let sendingId = String(repeating: "D4", count: 32)
        let theirs = try XCTUnwrap(realmManager.addGroupMessage(
            withFileName: "plan.pdf", fileSize: 4_096, filePath: "", fileType: .loading, chat: bed.chat, peerId: 1,
            fileUTI: nil, groupMsgIdHashHex: theirsId, groupTransferProgress: 0))
        let waiting = try XCTUnwrap(realmManager.addGroupMessage(
            withFileName: "notes.txt", fileSize: 512, filePath: "", fileType: .waitingConfirmation, chat: bed.chat,
            peerId: 1, fileUTI: nil, groupMsgIdHashHex: waitingId, groupTransferProgress: 0))
        let ours = try XCTUnwrap(realmManager.addGroupMessage(
            withFileName: "route.pdf", fileSize: 2_048, filePath: "", fileType: .ready, chat: bed.chat, peerId: 0,
            fileUTI: nil, groupMsgIdHashHex: oursId, groupTransferProgress: 1))
        let sending = try XCTUnwrap(realmManager.addGroupMessage(
            withFileName: "trip.mov", fileSize: 8_192, filePath: "", fileType: .loading, chat: bed.chat, peerId: 0,
            fileUTI: nil, groupMsgIdHashHex: sendingId, groupTransferProgress: 0.25))

        let byId = realmManager.groupMessage(withGroupMsgIdHashHex: theirsId.lowercased(), chat: bed.chat)
        XCTAssertEqual(byId?.uniqueIdentifier, theirs.uniqueIdentifier, "a file of a member by its id")
        let byName = realmManager.groupIncompleteFileMessage(for: bed.chat, peerId: 1, fileName: "PLAN.pdf")
        XCTAssertEqual(byName?.uniqueIdentifier, theirs.uniqueIdentifier, "a file of a member by its name")

        for id in [theirsId, waitingId, sendingId] {
            groups.handleIncomingGroupFileProgress(withGroupNumber: UInt32(bed.group), msgIdHex: id, progress: 0.5)
        }
        XCTAssertEqual(theirs.messageFile?.groupTransferProgress ?? 0, 0.5, accuracy: 0.001, "a file of a member")
        XCTAssertEqual(waiting.messageFile?.groupTransferProgress ?? 1, 0, accuracy: 0.001, "a file left to a tap")
        XCTAssertEqual(sending.messageFile?.groupTransferProgress ?? 0, 0.25, accuracy: 0.001, "a file of ours")

        XCTAssertFalse(ours.messageFile?.isDelivered ?? true)
        realmManager.recordGroupSyncConfirmationForOutgoingFile(withHashHex: oursId, ackerPubkeyHex: Self.desktopKey,
                                                               in: bed.chat)
        XCTAssertEqual(ours.messageFile?.groupSyncConfirmations, 1)
        XCTAssertTrue(ours.messageFile?.isDelivered ?? false, "a file of ours a member has is not delivered")
    }

    /// `row` is Ready with `data`, the one row of a file in the group, and still the member's.
    private func assertTheFileCame(into row: OCTMessageAbstract, of bed: GroupTestBed, whole data: Data,
                                   file: StaticString = #filePath, line: UInt = #line) throws {
        let ready = Self.within(seconds: 15) { row.messageFile?.fileType == .ready }
        XCTAssertTrue(ready, "the file did not come into its row", file: file, line: line)
        let rows = try fileRows(in: bed)
        let peers = rows.map { "\($0.groupSenderPeerId)\($0.isOutgoing() ? " (ours)" : "")" }
        XCTAssertEqual(rows.count, 1, "a second row for the file, of the peers \(peers)", file: file, line: line)
        XCTAssertEqual(row.groupSenderPeerId, 1, "the row is no longer the member's", file: file, line: line)
        XCTAssertFalse(row.isOutgoing(), "the file of the member stands as ours", file: file, line: line)
        let path = try XCTUnwrap(row.messageFile?.filePath(), "the row names no file", file: file, line: line)
        let stored = FileManager.default.contents(atPath: path)
        XCTAssertEqual(stored, data, "not the file its sender sent", file: file, line: line)
    }

    /// A groups submanager of the app on a bed of its own, whose group has one member: the desktop's key, as peer 1.
    private func submanagerOfMembers() throws -> (GroupTestBed, MembersTox, OCTSubmanagerGroupsImpl) {
        let bed = try GroupTestBed(peerName: "This phone")
        self.bed = bed
        let member = MembersTox.Peer(peerId: 1, key: Self.desktopKey, name: "Member", role: .user, online: true)
        let tox = MembersTox(real: bed.tox, selfKey: String(repeating: "5E", count: 32), peers: [member])
        let dataSource = MemberPacketsDataSource(tox: tox, realmManager: bed.realmManager, folder: incoming.path)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        groups.setValue(dataSource, forKey: "dataSource")
        self.dataSource = dataSource
        self.groups = groups
        return (bed, tox, groups)
    }

    /// The rows of files of the group of `bed`, of the app's copy of the class (OwnCaptionOrderTests says why).
    private func fileRows(in bed: GroupTestBed) throws -> [OCTMessageAbstract] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageFile != nil",
                                    bed.chat.uniqueIdentifier)
        let files = try XCTUnwrap(bed.realmManager.objects(with: messageClass, predicate: predicate))
        return (0 ..< files.count).map { unsafeBitCast(files.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    private struct Entry {
        let name: String
        let at: TimeInterval
        let senderPeerId: UInt32
        let isReadyFile: Bool
    }

    /// The entries of the bed's group as its conversation lists them: in the chat's order (sortTimestamp, then
    /// dateInterval), the oldest first; a text by its words, a file by its name.
    private func entries(in bed: GroupTestBed) throws -> [Entry] {
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let chatOrder = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
            .chatOrderSortDescriptors(ascending: true)
        let messages = bed.realmManager.objects(with: messageClass,
                                                predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO",
                                                                       bed.chat.uniqueIdentifier))
            .sortedResults(using: chatOrder)
        return (0..<messages.count).compactMap { index -> Entry? in
            guard let message = messages.object(at: index) as? NSObject else {
                return nil
            }
            let fileType = (message.value(forKeyPath: "messageFile.fileType") as? NSNumber)?.intValue
            return Entry(name: message.value(forKeyPath: "messageText.text") as? String
                             ?? message.value(forKeyPath: "messageFile.fileName") as? String
                             ?? "?",
                         at: (message.value(forKey: "dateInterval") as? NSNumber)?.doubleValue ?? 0,
                         senderPeerId: (message.value(forKey: "groupSenderPeerId") as? NSNumber)?.uint32Value ?? 0,
                         isReadyFile: fileType == OCTMessageFileType.ready.rawValue)
        }
    }

    /// The TRIfA layout: magic 66 77 88 11 34 35, version 01, the type, the file id; then for 0x11 the create time
    /// (4 bytes), the name (255) and the data; for 0x12 the create time, the name, the size (u64), the chunk payload
    /// and the chunk count (u32 each); for 0x13 the chunk index and size (u32 each) and its bytes. Big endian.
    /// KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): `created` is the time its sender says it was sent, 0 for none.
    private static func packets(name: String, data: Data, created: UInt32 = 0) -> [Data] {
        var nameField = Data(name.utf8.prefix(254))
        nameField.append(Data(count: 255 - nameField.count))
        if data.count <= 36701 {
            var packet = head(type: 0x11)
            packet.append(bigEndian(created))
            packet.append(nameField)
            packet.append(data)
            return [packet]
        }
        let count = (data.count + chunkPayload - 1) / chunkPayload
        var begin = head(type: 0x12)
        begin.append(bigEndian(created))
        begin.append(nameField)
        begin.append(bigEndian(UInt64(data.count)))
        begin.append(bigEndian(UInt32(chunkPayload)))
        begin.append(bigEndian(UInt32(count)))
        var packets = [begin]
        for index in 0 ..< count {
            let part = data.subdata(in: index * chunkPayload ..< min(data.count, (index + 1) * chunkPayload))
            var chunk = head(type: 0x13)
            chunk.append(bigEndian(UInt32(index)))
            chunk.append(bigEndian(UInt32(part.count)))
            chunk.append(part)
            packets.append(chunk)
        }
        return packets
    }

    /// Magic, version 1, the type of the packet, and the file id 00..1F.
    private static func head(type: UInt8) -> Data {
        var head = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, type])
        head.append(Data((0 ..< 32).map { UInt8($0) }))
        return head
    }

    private static func bigEndian<T: FixedWidthInteger>(_ value: T) -> Data {
        return withUnsafeBytes(of: value.bigEndian) { Data($0) }
    }

    private static func content(count: Int, multiplier: Int, offset: Int, modulus: Int) -> Data {
        return Data((0 ..< count).map { UInt8(($0 * multiplier + offset) % modulus) })
    }

    private static func sha256Hex(_ data: Data) -> String {
        return SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }
}

/// KHANDAQ (MED-16): whether the sender of a file is in the group, which the test sets and the transfer reads on its
/// queue.
private final class SenderInGroupFlag {
    private let lock = NSLock()
    private var stored = false

    var value: Bool {
        get {
            lock.lock()
            defer {
                lock.unlock()
            }
            return stored
        }
        set {
            lock.lock()
            stored = newValue
            lock.unlock()
        }
    }
}

/// What the groups submanager asks its manager for while a member's packets and texts come in (OCTSubmanagerDataSource),
/// with the stand-in for Tox and a folder of the test's own for the files of the group. The objects submanager asks it
/// for the Realm too.
private final class MemberPacketsDataSource: NSObject {
    /// Our own node: what is sent to the group goes only while it is online (UX-1, NET-01). A member's packets come either
    /// way.
    var ownNodeOnline = false
    private let tox: NSObject
    private let realmManager: OCTRealmManager
    private let fileStorage: GroupFilesFolder
    private let notificationCenter = NotificationCenter()

    init(tox: NSObject, realmManager: OCTRealmManager, folder: String) {
        self.tox = tox
        self.realmManager = realmManager
        self.fileStorage = GroupFilesFolder(path: folder)
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return ownNodeOnline
    }

    @objc func managerSaveTox() {
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return false
    }

    @objc func managerGetChats() -> NSObject? {
        return nil
    }

    @objc func managerGetFriends() -> NSObject? {
        return nil
    }

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }

    @objc func managerGetFileStorage() -> NSObject {
        return fileStorage
    }
}

/// The folders of OCTFileStorageProtocol the files of a group use, all in one folder of the test.
private final class GroupFilesFolder: NSObject {
    private let path: String

    init(path: String) {
        self.path = path
        super.init()
    }

    @objc var pathForDownloadedFilesDirectory: String {
        return path
    }

    @objc var pathForUploadedFilesDirectory: String {
        return path
    }

    @objc var pathForTemporaryFilesDirectory: String {
        return path
    }
}

// MARK: - The caption of a photo this iPhone sends

/**
 KHANDAQ (inbox #77, the sender's side): a photo with a caption that this iPhone sends to a group from the preview (Send,
 ChatGroupInputViewManager) through objcTox's own groups submanager, with a stand-in for toxcore that keeps what it is
 handed, in order (GroupSendWireTox). A member draws the photo's entry from its offer, the BEGIN of a file in chunks or
 the one packet of a small file, and takes a text of its author 0 to 5 s after it for its caption (ChatGroupController
 isCaption, ChatCaptionHelper on Android, Air::isCaption on the desktop). Android (#281) and the desktop (#323) send the
 caption right after the offer; the iPhone sent it once the whole file had gone. Over a slow relay that was longer than
 5 s after the offer, and every member showed the caption under the photo as a message of its own.
 */
final class GroupCaptionAfterOfferTests: XCTestCase {
    private static let memberKey = "D35C0000000000000000000000000000000000000000000000000000000000D3"
    private static let caption = "From the trip"

    private struct Row {
        let text: String?
        let fileType: OCTMessageFileType?
        let isCaption: Bool
        let pending: Bool
        let senderPeerId: UInt32
        let at: TimeInterval
    }

    private var folder: URL!
    private var bed: GroupTestBed?
    private var tox: GroupSendWireTox?
    private var dataSource: MemberPacketsDataSource?
    private var groups: OCTSubmanagerGroupsImpl?
    private var objects: NSObject?
    private var screen: ChatGroupInputViewManager?
    private var kept: [AnyObject] = []
    private var shownBefore: UIViewController?

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("GroupCaptionAfterOfferTests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        shownBefore = Self.appRoot()?.presentedViewController
    }

    override func tearDownWithError() throws {
        finishUploads()
        GroupWholeSend.clock = GroupWholeSend.deviceClock
        // A send that failed says so over the window of the app (UIAlertController.showWithTitle): taken down, so that
        // the next test finds the window as it was.
        takeDownWhatTheTestShowed()
        screen = nil
        groups = nil
        objects = nil
        dataSource = nil
        tox = nil
        kept = []
        bed?.remove()
        bed = nil
        try? FileManager.default.removeItem(at: folder)
        try super.tearDownWithError()
    }

    /// The photo goes in chunks, as over a slow relay: its chunks wait until a text of ours went, 6 s at the most, longer
    /// than the 5 s a member gives a caption. Its caption is the text right after its offer, before its chunks, and in
    /// the sender's own feed it is the caption of the photo. Before the fix the caption went after the last chunk, more
    /// than 6 s after the offer.
    func testTheCaptionOfAPhotoInChunksGoesRightAfterItsOffer() throws {
        let (screen, tox) = try start()
        tox.heldFile = 1

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 1), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the photo went whole") { try self.rows().contains { $0.fileType == .ready } }

        let wire = tox.wire
        XCTAssertEqual(Array(wire.prefix(2)), ["offer 1", Self.caption],
                       "the caption is not the text right after the photo's offer: \(wire)")
        XCTAssertEqual(Set(wire.dropFirst(2)), ["chunk 1"], "the photo did not go after its caption: \(wire)")
        let offered = try XCTUnwrap(tox.sentAt("offer 1"), "no offer went")
        let captioned = try XCTUnwrap(tox.sentAt(Self.caption), "the caption did not go")
        XCTAssertLessThan(captioned.timeIntervalSince(offered), 5,
                          "the caption came too long after the offer for the members to take it for the photo's")
        try assertTheFeedShowsTheCaption(underPhotos: 1, photoType: .ready)
    }

    /// A small photo goes whole in one packet, which is its offer. Its caption is the text right after that packet and
    /// goes before the send of the photo has ended, its entry in the sender's feed still going. Before the fix it went
    /// once the send had ended.
    func testTheCaptionOfASmallPhotoGoesRightAfterItsOnePacket() throws {
        let (screen, tox) = try start()
        var photoWhenCaptioned: OCTMessageFileType?
        tox.textSent = { [weak self] _ in
            guard let self = self else {
                return
            }
            photoWhenCaptioned = (try? self.rows())?.first { $0.fileType != nil }?.fileType
        }

        screen.sendConfirmedPreviewItems([.image(Self.plainPhoto(side: 64), fileName: nil)], caption: Self.caption)
        try waitUntil("the photo went whole and its caption too") {
            try self.rows().contains { $0.fileType == .ready } && tox.wire.contains(Self.caption)
        }

        XCTAssertEqual(tox.wire, ["file 1", Self.caption])
        XCTAssertEqual(photoWhenCaptioned?.rawValue, OCTMessageFileType.loading.rawValue,
                       "the caption waited for the end of the photo's send (the file type when it went)")
        try assertTheFeedShowsTheCaption(underPhotos: 1, photoType: .ready)
    }

    /// Two photos with one caption from the preview: the caption is the last photo's, as on Android (#289) and the
    /// desktop (#323), and goes right after that photo's offer, which comes once the first photo went whole.
    func testTheCaptionOfTwoPhotosGoesRightAfterTheOfferOfTheLast() throws {
        let (screen, tox) = try start()
        tox.heldFile = 2

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 300, seed: 2), fileName: nil),
                                          .image(try Self.noisePhoto(side: 300, seed: 3), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("both photos went whole") { try self.rows().filter { $0.fileType == .ready }.count == 2 }

        let wire = tox.wire
        let second = try XCTUnwrap(wire.firstIndex(of: "offer 2"), "the second photo was not offered: \(wire)")
        XCTAssertEqual(wire.first, "offer 1", "\(wire)")
        XCTAssertEqual(Set(wire[1 ..< second]), ["chunk 1"], "the first photo did not go whole first: \(wire)")
        XCTAssertEqual(Array(wire[second...].prefix(2)), ["offer 2", Self.caption],
                       "the caption is not the text right after the last photo's offer: \(wire)")
        XCTAssertEqual(Set(wire.dropFirst(second + 2)), ["chunk 2"], "\(wire)")
        try assertTheFeedShowsTheCaption(underPhotos: 2, photoType: .ready)
    }

    /// KHANDAQ (wave 1, 30.11.2026): three photos with one caption from the preview, the first in chunks that wait. The
    /// other two are written in the feed after it, in the order picked, and the caption under the last of them at once,
    /// waiting, as Android writes it (GroupCaptionHold); it goes to the members only right after the last photo's offer.
    /// Before the fix the caption stood nowhere until that offer, often for minutes over a relay.
    func testTheCaptionOfThreePhotosStandsUnderTheLastAtOnceAndGoesAfterItsOffer() throws {
        let (screen, tox) = try start()
        tox.heldFile = 1
        tox.holdEndsWithText = false
        tox.holdLimit = 30

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 21), fileName: nil),
                                          .image(Self.plainPhoto(side: 64), fileName: nil),
                                          .image(try Self.noisePhoto(side: 300, seed: 22), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the photos and their caption stand in the feed, the first photo offered") {
            try self.rows().count == 4 && tox.wire.contains("offer 1")
        }

        XCTAssertEqual(tox.wire, ["offer 1"], "more than the first photo's offer went while its chunks waited")
        try assertTheFeedShowsTheCaption(underPhotos: 3, photoType: .loading, captionPending: true)

        // What waits for the group goes when a member comes, the group connects again or a text is written: the
        // caption is not among it while it waits for its photo's offer.
        XCTAssertTrue(try XCTUnwrap(groups).flushPendingGroupMessages(for: try XCTUnwrap(bed).chat))
        XCTAssertEqual(tox.wire, ["offer 1"], "a flush of the queue sent the caption before its photo's offer")
        try assertTheFeedShowsTheCaption(underPhotos: 3, photoType: .loading, captionPending: true)

        tox.endHold()
        try waitUntil("the three photos went whole") {
            try self.rows().filter { $0.fileType == .ready }.count == 3 && tox.wire.contains(Self.caption)
        }
        let offers = tox.wire.filter { !$0.hasPrefix("chunk") }
        XCTAssertEqual(offers, ["offer 1", "file 2", "offer 3", Self.caption],
                       "the photos did not go in the order picked, the caption right after the last: \(tox.wire)")
        try assertTheFeedShowsTheCaption(underPhotos: 3, photoType: .ready)
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the rows of a caption, j from 0, are dated 1 + j ms after the
    /// row of the last photo, as Android dates them (MediaSendPreviewHelper.captionFirstTimestamp), and a text of ours
    /// written a ms after that photo is dated a ms after the last of them: no text of ours stands among the rows of a
    /// caption, one of more than the 16 ms of a message too. Before the fix the rows of a caption were dated when they
    /// were written, and the text by the clock alone.
    func testTheRowsOfACaptionAreDatedRightAfterTheLastPhoto() throws {
        let (screen, tox) = try start()
        let caption = String(repeating: "Peace be upon you all. ", count: 1_000)
        let parts = AirComposeLimit.parts(ofComposed: caption, body: caption, maxBytes: AirGroupComposeLimit.bytes)
        XCTAssertGreaterThan(parts.count, 16, "the caption is not more than 16 messages of the group")

        screen.sendConfirmedPreviewItems([.image(Self.plainPhoto(side: 64), fileName: nil),
                                          .image(Self.plainPhoto(side: 48), fileName: nil)], caption: caption)
        try waitUntil("the photos went, their caption too") {
            try self.rows().filter { $0.fileType == .ready }.count == 2 && tox.wire.count == 2 + parts.count
        }
        let rows = try self.rows()
        XCTAssertEqual(rows.map { $0.fileType == nil }, [false, false] + Array(repeating: true, count: parts.count),
                       "the feed is not the two photos and the rows of their caption")
        let photo = Self.ms(rows[1].at)
        XCTAssertEqual(rows.dropFirst(2).map { Self.ms($0.at) }, (0 ..< Int64(parts.count)).map { photo + 1 + $0 },
                       "the rows of the caption are not dated right after the last photo")

        let field = ChatInputView(theme: try Self.defaultTheme())
        kept.append(field)
        GroupWholeSend.clock = { photo + 1 }
        field.text = "After the photos"
        screen.chatInputViewSendButtonPressed(field)
        try waitUntil("the text went") { tox.wire.contains("After the photos") }
        let text = try XCTUnwrap(try self.rows().first { $0.text == "After the photos" }, "the text has no row")
        XCTAssertEqual(Self.ms(text.at), photo + 1 + Int64(parts.count),
                       "the text is not dated right after the last row of the caption")
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a photo of ours is dated as a text of ours of one message:
    /// right after a long text sent a moment before it, 16 ms past each message of that text, which are dated ahead of
    /// the clock; its offer says the whole seconds of that time (created, docs/LARGE-FILES.md section 12), its caption
    /// is dated a ms after it, and a text of ours after them 16 ms after the photo. In the feed the photo and its
    /// caption stand after the whole text, not among its messages. Before the fix the photo was dated by the clock of
    /// the device alone, before the messages of the text dated ahead of it.
    func testAPhotoRightAfterALongTextIsDatedAfterItsLastMessage() throws {
        let (screen, tox) = try start()
        // Ahead of the clock, and 400 ms into a second, so that the seconds the offer says are those of the row.
        let t = (GroupWholeSend.deviceClock() / 1_000 + 3) * 1_000 + 400
        GroupWholeSend.clock = { t }
        let long = String(repeating: "word ", count: 1_999) + "word"
        let messages = AirTextLimit.groupMessages(ofComposed: long, body: long, room: AirGroupComposeLimit.bytes)
        XCTAssertEqual(messages.count, 3, "the text is not three messages of the group")
        let textRows = messages.reduce(0) { $0 + $1.parts.count }
        let field = ChatInputView(theme: try Self.defaultTheme())
        kept.append(field)
        field.text = long
        screen.chatInputViewSendButtonPressed(field)
        try waitUntil("the text went") { tox.wire.count == textRows }

        screen.sendConfirmedPreviewItems([.image(Self.plainPhoto(side: 64), fileName: nil)], caption: Self.caption)
        try waitUntil("the photo went, its caption too") {
            try self.rows().contains { $0.fileType == .ready } && tox.wire.contains(Self.caption)
        }
        let photoAt = t + GroupWholeSend.messageMs * Int64(messages.count)
        let rows = try self.rows()
        XCTAssertEqual(rows.map { $0.fileType != nil ? "photo" : $0.text == Self.caption ? "caption" : "text" },
                       Array(repeating: "text", count: textRows) + ["photo", "caption"],
                       "the photo and its caption do not stand after the whole text")
        let photo = try XCTUnwrap(rows.first { $0.fileType != nil }, "the photo has no row")
        XCTAssertEqual(Self.ms(photo.at), photoAt, "the photo is not dated 16 ms past each message of the text")
        XCTAssertEqual(tox.created(ofFile: 1), UInt32(photoAt / 1_000), "the offer does not say the time of the photo")
        let caption = try XCTUnwrap(rows.first { $0.text == Self.caption }, "the caption has no row")
        XCTAssertEqual(Self.ms(caption.at), photoAt + 1, "the caption is not dated right after the photo")

        field.text = "After the photo"
        screen.chatInputViewSendButtonPressed(field)
        try waitUntil("the text after the photo went") { tox.wire.contains("After the photo") }
        let after = try self.rows()
        XCTAssertEqual(after.last?.text, "After the photo", "the text after the photo is not the last in the feed")
        XCTAssertEqual(after.last.map { Self.ms($0.at) }, photoAt + GroupWholeSend.messageMs,
                       "the text after the photo is not dated 16 ms past it")
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a text of ours sent while the last video of a Send is being
    /// prepared, after its photo went, stands after the whole caption of the Send. The video is called off, and the
    /// caption goes with the photo, its rows dated right after it, also when they are more than the 16 ms a file of
    /// ours leaves after it: the text is dated after the last of them. A file of a Send keeps the room of its caption
    /// after it, as the last one to go is not known until the Send ends. Before the fix the text was dated 16 ms past
    /// the photo, among the rows of the caption. The clock of the texts stands still, and the preparation of the video
    /// waits on its own queue, where it asks what an export would write, until the text went: no time is raced.
    func testATextSentWhileTheLastVideoOfASendIsPreparedStandsAfterItsWholeCaption() throws {
        let (screen, tox) = try start()
        let chatId = try XCTUnwrap(bed?.chat.uniqueIdentifier)
        let caption = String(repeating: "Peace be upon you all. ", count: 1_000)
        let parts = AirComposeLimit.parts(ofComposed: caption, body: caption, maxBytes: AirGroupComposeLimit.bytes)
        XCTAssertGreaterThanOrEqual(parts.count, 16, "the caption is not 16 messages of the group or more")
        let video = try wideClip()
        let t = GroupWholeSend.deviceClock()
        GroupWholeSend.clock = { t }
        // Off the main queue the first ask holds the preparation until the gate opens; asked on its queue alone.
        let held = DispatchSemaphore(value: 0)
        let gate = DispatchSemaphore(value: 0)
        var asked = 0
        let keptEstimate = VideoSendPreprocessor.estimatedBytes
        VideoSendPreprocessor.estimatedBytes = { _ in
            if !Thread.isMainThread {
                asked += 1
                if asked == 1 {
                    held.signal()
                    gate.wait()
                }
            }
            return Int64.max / 4
        }
        var opened = false
        defer {
            if !opened {
                gate.signal()
            }
            VideoSendPreprocessor.estimatedBytes = keptEstimate
            VideoPreparationBoard.shared.reset()
        }

        screen.sendConfirmedPreviewItems([.image(Self.plainPhoto(side: 64), fileName: nil),
                                          .video(video, fileName: nil)], caption: caption)
        var isHeld = false
        try waitUntil("the photo went and its video waits in its preparation") {
            isHeld = isHeld || held.wait(timeout: .now()) == .success
            return try isHeld && self.rows().contains { $0.fileType != nil }
        }
        let field = ChatInputView(theme: try Self.defaultTheme())
        kept.append(field)
        field.text = "Meanwhile"
        screen.chatInputViewSendButtonPressed(field)
        try waitUntil("the text went") { tox.wire.contains("Meanwhile") }
        let entry = try XCTUnwrap(VideoPreparationBoard.shared.entry(chatId: chatId), "the video has no entry")
        VideoPreparationBoard.shared.cancel(entry.number)
        opened = true
        gate.signal()
        try waitUntil("the caption went with the photo") {
            try self.rows().count == 2 + parts.count && tox.wire.count == 2 + parts.count
        }

        let rows = try self.rows()
        XCTAssertEqual(rows.map { $0.fileType != nil ? "photo" : $0.text == "Meanwhile" ? "text" : "caption" },
                       ["photo"] + Array(repeating: "caption", count: parts.count) + ["text"],
                       "the feed is not the photo, the whole caption, then the text")
        let photo = try XCTUnwrap(rows.first { $0.fileType != nil }, "the photo has no row")
        let photoAt = Self.ms(photo.at)
        XCTAssertEqual(rows.filter { $0.fileType == nil && $0.text != "Meanwhile" }.map { Self.ms($0.at) },
                       (0 ..< Int64(parts.count)).map { photoAt + 1 + $0 },
                       "the rows of the caption are not dated right after the photo")
        let text = try XCTUnwrap(rows.first { $0.text == "Meanwhile" }, "the text has no row")
        XCTAssertGreaterThan(Self.ms(text.at), photoAt + Int64(parts.count),
                             "the text is not dated after the last row of the caption")
    }

    /// The person calls the photo off once its offer went. The caption went with the offer, as from Android and the
    /// desktop: the members have it under a photo that never comes whole. The sender's own feed shows the photo called
    /// off (Send again) with its caption. Before the fix the caption never went.
    func testACaptionThatWentStaysWithAPhotoCalledOffAfterItsOffer() throws {
        let (screen, tox) = try start()
        tox.heldFile = 1
        tox.holdEndsWithText = false

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 4), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the photo was offered") { tox.wire.contains("offer 1") }
        // The chunks wait for the test: the caption comes right after the offer, or (before the fix) not before the end.
        runUntil(timeout: 3) { tox.wire.contains(Self.caption) }
        try groupsAPI().cancelGroupFileTransfer(forMessage: try photoMessage())
        tox.endHold()
        finishUploads()

        let wire = tox.wire
        XCTAssertEqual(Array(wire.prefix(2)), ["offer 1", Self.caption],
                       "the caption is not the text right after the photo's offer: \(wire)")
        XCTAssertLessThanOrEqual(wire.filter { $0 == "chunk 1" }.count, 1,
                                 "the photo went on after it was called off: \(wire)")
        try assertTheFeedShowsTheCaption(underPhotos: 1, photoType: .canceled)
    }

    /// toxcore refuses a chunk of the photo once its offer went, the member still there: the photo failed (Send again).
    /// Its caption went with the offer, and stays with it in the sender's feed. Before the fix it never went.
    func testACaptionThatWentStaysWithAPhotoWhoseUploadFailedAfterItsOffer() throws {
        let (screen, tox) = try start()
        tox.heldFile = 1
        tox.refusesHeldChunk = true

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 5), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the photo failed") { try self.rows().contains { $0.fileType == .canceled } }
        finishUploads()

        XCTAssertEqual(tox.wire, ["offer 1", Self.caption])
        try assertTheFeedShowsTheCaption(underPhotos: 1, photoType: .canceled)
    }

    /// KHANDAQ (02.12.2026, inbox #106, MED-12): the person called off a file of ours while it went into the group. The
    /// transfer refuses it while the app runs; after a restart only the mark of its entry is left, and the lookup of a
    /// file of ours a member asks for finds nothing: its file is here, unchanged, and goes to nobody. A file that went
    /// is found as before. Before the fix the lookup gave the cancelled file after a restart.
    func testAFileOfOursCancelledGoesToNobodyAfterARestart() throws {
        let (_, tox) = try start()
        let chat = try XCTUnwrap(bed).chat
        try groupsAPI().sendFile(atPath: try ourFile(named: "talk.mp4"), to: chat, moveToUploads: false,
                                 successBlock: nil, failureBlock: nil)
        try waitUntil("the first file went") { try self.fileRows().first?.messageFile?.fileType == .ready }
        tox.heldFile = 2
        tox.holdEndsWithText = false
        try groupsAPI().sendFile(atPath: try ourFile(named: "clip.mp4"), to: chat, moveToUploads: false,
                                 successBlock: nil, failureBlock: nil)
        try waitUntil("the second file was offered") { tox.wire.contains("offer 2") }
        let cancelled = try XCTUnwrap(fileRows().last)
        try groupsAPI().cancelGroupFileTransfer(forMessage: cancelled)
        finishUploads()

        let restarted = try groupsAfterARestart()
        let sent = try XCTUnwrap(fileRows().first)
        XCTAssertEqual(try givenPath(of: sent, by: restarted), sent.messageFile?.filePath(),
                       "a file of ours that went is not found after a restart")
        XCTAssertEqual(cancelled.messageFile?.fileType.rawValue, OCTMessageFileType.canceled.rawValue)
        XCTAssertNotNil(cancelled.messageFile?.filePath(), "the cancelled file is not here")
        XCTAssertNil(try givenPath(of: cancelled, by: restarted), "a file the person called off is found to go again")
    }

    /// KHANDAQ (02.12.2026, inbox #106, MED-12): the person calls a file of ours off after its last packet went, before
    /// the end of its send comes to the main thread. It stays called off, and goes to nobody: marked sent, the lookup
    /// would give it after a restart. Before the fix the end of the send marked it sent.
    func testAFileOfOursCancelledAsItsLastPacketWentStaysCancelled() throws {
        _ = try start()
        try groupsAPI().sendFile(atPath: try ourFile(named: "clip.mp4"), to: try XCTUnwrap(bed).chat,
                                 moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try XCTUnwrap(fileRows().first, "the file has no entry")
        XCTAssertEqual(row.messageFile?.fileType.rawValue, OCTMessageFileType.loading.rawValue)
        // The main thread waits for its last packet: the end of its send waits for the main thread.
        try uploads().sync {}
        try groupsAPI().cancelGroupFileTransfer(forMessage: row)
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))

        XCTAssertEqual(row.messageFile?.fileType.rawValue, OCTMessageFileType.canceled.rawValue,
                       "a file called off was marked sent")
        XCTAssertEqual(row.messageFile?.isDelivered, false)
        XCTAssertNil(try givenPath(of: row, by: try XCTUnwrap(groups)), "a file the person called off is given")
    }

    /// KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a file of ours says the time of its row, the whole seconds of its
    /// dateInterval, in the packet that offers it: one that waited for the group says that time when it goes at last,
    /// more than a second later, and one that goes at once says the time of its own row.
    func testAFileOfOursSaysTheTimeOfItsRowWhenItGoesAndWhenItWaited() throws {
        let (_, tox) = try start(memberThere: false)
        let chat = try XCTUnwrap(bed).chat
        try groupsAPI().sendFile(atPath: try ourFile(named: "clip.mp4"), to: chat, moveToUploads: false,
                                 successBlock: nil, failureBlock: nil)
        let waited = try XCTUnwrap(fileRows().first, "the file has no entry")
        XCTAssertTrue(waited.groupPendingSend, "the file does not wait for the group")
        RunLoop.current.run(until: Date().addingTimeInterval(1.5))
        tox.memberComes()
        XCTAssertTrue(try XCTUnwrap(groups).flushPendingGroupMessages(for: chat))
        try waitUntil("the file waiting did not go") { tox.created(ofFile: 1) != nil }
        XCTAssertEqual(tox.created(ofFile: 1), UInt32(waited.dateInterval.rounded(.down)))

        try groupsAPI().sendFile(atPath: try ourFile(named: "talk.mp4"), to: chat, moveToUploads: false,
                                 successBlock: nil, failureBlock: nil)
        try waitUntil("the second file did not go") { tox.created(ofFile: 2) != nil }
        let second = try XCTUnwrap(fileRows().last)
        XCTAssertEqual(tox.created(ofFile: 2), UInt32(second.dateInterval.rounded(.down)))
        finishUploads()
    }

    /// KHANDAQ (02.12.2026, inbox #106, MED-12): as above for a file that waited for the group: it goes once a member
    /// is there, and the person calls it off after its last packet went. It stays called off and leaves the queue.
    func testAQueuedFileCalledOffAsItsLastPacketWentStaysCalledOff() throws {
        let (_, tox) = try start(memberThere: false)
        let chat = try XCTUnwrap(bed).chat
        try groupsAPI().sendFile(atPath: try ourFile(named: "clip.mp4"), to: chat, moveToUploads: false,
                                 successBlock: nil, failureBlock: nil)
        let row = try XCTUnwrap(fileRows().first, "the file has no entry")
        XCTAssertTrue(row.groupPendingSend, "the file does not wait for the group")

        tox.memberComes()
        XCTAssertTrue(try XCTUnwrap(groups).flushPendingGroupMessages(for: chat))
        try uploads().sync {}
        XCTAssertTrue(tox.wire.contains("offer 1"), "the file waiting did not go: \(tox.wire)")
        try groupsAPI().cancelGroupFileTransfer(forMessage: row)
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))

        XCTAssertEqual(row.messageFile?.fileType.rawValue, OCTMessageFileType.canceled.rawValue,
                       "a file called off was marked sent")
        XCTAssertEqual(row.messageFile?.isDelivered, false)
        XCTAssertFalse(row.groupPendingSend, "a file called off still waits for the group")
    }

    /// KHANDAQ (02.12.2026, inbox #106, MED-12): a file of ours that failed to go is marked as a cancelled one is, and
    /// goes to nobody while it is marked. Sent again with its Send again, it goes, and a member who asks for it gets it.
    func testAFileOfOursThatFailedIsNotGivenUntilItIsSentAgain() throws {
        let (_, tox) = try start()
        tox.heldFile = 1
        tox.refusesHeldChunk = true
        let chat = try XCTUnwrap(bed).chat
        try groupsAPI().sendFile(atPath: try ourFile(named: "clip.mp4"), to: chat, moveToUploads: false,
                                 successBlock: nil, failureBlock: nil)
        try waitUntil("the file failed") { try self.fileRows().first?.messageFile?.fileType == .canceled }
        finishUploads()
        let failed = try XCTUnwrap(fileRows().first)
        XCTAssertNil(try givenPath(of: failed, by: try XCTUnwrap(groups)), "a file that failed to go is given")

        ChatGroupController.sendFileAgain(failed, groups: try groupsAPI())
        try waitUntil("the file went again") {
            try self.fileRows().contains { $0.messageFile?.fileType == .ready }
        }

        let sent = try XCTUnwrap(fileRows().first { $0.messageFile?.fileType == .ready })
        XCTAssertNotNil(sent.messageFile?.filePath())
        XCTAssertEqual(try givenPath(of: sent, by: try XCTUnwrap(groups)), sent.messageFile?.filePath(),
                       "the file sent again is not given")
    }

    // MARK: - A file of ours under way when the app stops (MED-16, docs/LARGE-FILES.md section 5)

    /// Forty chunks, the last of 100 bytes.
    private static let fortyChunks = 39 * GroupFileTransferBed.chunkPayload + 100

    /// The send of a file of ours keeps its place in the profile once every 32 chunks while it goes, under the group
    /// and the file as Android keeps it, and the place goes once the file went whole. Its chunks wait after the 36th
    /// until the test saw the place.
    func testTheSendOfAFileOfOursKeepsItsPlaceInTheProfileUntilItWentWhole() throws {
        let (_, tox) = try start()
        let bed = try XCTUnwrap(self.bed)
        let gate = DispatchSemaphore(value: 0)
        defer {
            gate.signal()
        }
        var taken = 0
        tox.chunkTaken = {
            taken += 1
            if taken == 36 {
                _ = gate.wait(timeout: .now() + 30)
            }
        }
        try groupsAPI().sendFile(atPath: try ourFile(named: "lecture.pdf", bytes: Self.fortyChunks), to: bed.chat,
                                 moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try XCTUnwrap(fileRows().first, "the file has no entry")
        let key = try ownSendPlaceKey(of: row)
        try waitUntil("no place kept at chunk 31", timeout: 10) { bed.realmManager.ngcValue(forKey: key) == "31" }
        gate.signal()
        try waitUntil("the file did not go") { row.messageFile?.fileType == .ready }
        XCTAssertNil(bed.realmManager.ngcValue(forKey: key), "the place of a file that went whole stays")
    }

    /// A file of ours the person calls off leaves no place in the profile: the cancel takes it away, and a place the
    /// transfer gives after the cancel finds the file called off and is not written.
    func testAFileOfOursCalledOffLeavesNoPlaceInTheProfile() throws {
        let (_, tox) = try start()
        let bed = try XCTUnwrap(self.bed)
        let gate = DispatchSemaphore(value: 0)
        defer {
            gate.signal()
        }
        var taken = 0
        tox.chunkTaken = {
            taken += 1
            if taken == 36 {
                _ = gate.wait(timeout: .now() + 30)
            }
        }
        try groupsAPI().sendFile(atPath: try ourFile(named: "lecture.pdf", bytes: Self.fortyChunks), to: bed.chat,
                                 moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try XCTUnwrap(fileRows().first, "the file has no entry")
        let key = try ownSendPlaceKey(of: row)
        try waitUntil("no place kept at chunk 31", timeout: 10) { bed.realmManager.ngcValue(forKey: key) == "31" }
        try groupsAPI().cancelGroupFileTransfer(forMessage: row)
        XCTAssertNil(bed.realmManager.ngcValue(forKey: key), "the place of a file called off stays")

        typealias Keep = @convention(block) (UInt32, NSString, UInt) -> Void
        let transfer = try XCTUnwrap(groups?.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        guard transfer.responds(to: NSSelectorFromString("keepOwnSendPlaceBlock")) else {
            XCTFail("the transfer keeps no place of a send of ours")
            return
        }
        let block: AnyObject = try XCTUnwrap(transfer.value(forKey: "keepOwnSendPlaceBlock"),
                                             "no place kept") as AnyObject
        let id = try XCTUnwrap(row.messageFile?.groupMsgIdHashHex)
        unsafeBitCast(block, to: Keep.self)(UInt32(bed.chat.groupNumber), id.lowercased() as NSString, 63)
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        XCTAssertNil(bed.realmManager.ngcValue(forKey: key), "a place given after the cancel was written")

        gate.signal()
        finishUploads()
        XCTAssertEqual(row.messageFile?.fileType.rawValue, OCTMessageFileType.canceled.rawValue)
        XCTAssertNil(bed.realmManager.ngcValue(forKey: key))
    }

    /// A file of ours the last run was sending, its place kept at chunk 31: the start of objcTox's files queues it for
    /// its group with its progress, and the queue sends it on after that place, its BEGIN and then its chunks 32 to 39
    /// alone; the place goes once it went whole. The start marked it sent, and nothing of it went again.
    func testAFileOfOursUnderWayWhenTheAppStoppedGoesOnAfterTheStartFromItsPlace() throws {
        let (_, tox) = try start()
        let bed = try XCTUnwrap(self.bed)
        let path = try ourFile(named: "lecture.pdf", bytes: Self.fortyChunks)
        let id = String(repeating: "4C", count: 32)
        let row = try XCTUnwrap(bed.realmManager.addGroupMessage(withFileName: "lecture.pdf",
                                                                 fileSize: UInt64(Self.fortyChunks), filePath: path,
                                                                 fileType: .loading, chat: bed.chat, peerId: 0,
                                                                 fileUTI: nil, groupMsgIdHashHex: id,
                                                                 groupTransferProgress: 0.85))
        let key = try ownSendPlaceKey(of: row)
        XCTAssertTrue(bed.realmManager.setNgcValue("31", forKey: key))

        // The start: objcTox's files look at what the last run left.
        let files = try GroupTestBed.appClass("OCTSubmanagerFilesImpl", as: NSObject.Type.self).init()
        files.setValue(try XCTUnwrap(dataSource), forKey: "dataSource")
        kept.append(files)
        files.perform(NSSelectorFromString("configure"))
        XCTAssertEqual(row.messageFile?.fileType.rawValue, OCTMessageFileType.loading.rawValue, "taken for sent")
        XCTAssertTrue(row.groupPendingSend, "not queued for its group")
        XCTAssertEqual(row.messageFile?.groupTransferProgress, 0.85)

        XCTAssertTrue(try XCTUnwrap(groups).flushPendingGroupMessages(for: bed.chat))
        try waitUntil("the file did not go whole") { row.messageFile?.fileType == .ready }
        XCTAssertEqual(tox.wire.filter { $0 == "offer 1" }.count, 1, "\(tox.wire)")
        XCTAssertEqual(tox.wire.filter { $0 == "chunk 1" }.count, 8, "it did not go on after its place")
        XCTAssertFalse(row.groupPendingSend)
        XCTAssertNil(bed.realmManager.ngcValue(forKey: key), "the place of a file that went whole stays")
    }

    /// Seventy chunks, the last of 100 bytes: the send keeps its place at chunks 31 and 63.
    private static let seventyChunks = 69 * GroupFileTransferBed.chunkPayload + 100

    /// Clear history of the group while a file of ours goes to it, 36 of its 70 chunks gone: its send is not called off
    /// and goes on to its end in this run, from the file it opened, as on Android, while its row and its copy go with
    /// the history at once. Nothing is written for it once its row went: neither its progress nor the place of its
    /// send, which went with the row, so that no restart of the app goes on with it. Nobody is told (STOP). A member
    /// that asks for chunks of it while it goes, or for the whole of it once it went, gets nothing, as on Android: what
    /// the transfer kept of it for the members' requests is forgotten, its own send going on all the same. Its chunks
    /// wait in the pace after the 36th until the history is cleared (OwnSendPace). Before, the clear called it off.
    func testAFileOfOursThatGoesAsTheHistoryIsClearedGoesOnToItsEnd() throws {
        let (_, tox) = try start()
        let bed = try XCTUnwrap(self.bed)
        let (transfer, pace, told) = try heldOwnSend(after: 36, tox: tox)
        defer {
            pace.open()
        }
        let path = try ourFile(named: "lecture.pdf", bytes: Self.seventyChunks)
        try groupsAPI().sendFile(atPath: path, to: bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try XCTUnwrap(fileRows().first, "the file has no entry")
        let id = try XCTUnwrap(row.messageFile?.groupMsgIdHashHex, "the file has no id")
        let key = try ownSendPlaceKey(of: row)
        try waitUntil("the send did not wait in the pace after its 36th chunk", timeout: 10) { pace.holding.value }
        drainMain()
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: key), "31", "no place kept at chunk 31")

        try groupsAPI().removeAllMessages(in: bed.chat, removeChat: false, leaveGroup: false)

        XCTAssertTrue(try fileRows().isEmpty, "the row of the file stayed")
        XCTAssertNil(bed.realmManager.ngcValue(forKey: key), "the place of its send stayed")
        XCTAssertFalse(FileManager.default.fileExists(atPath: path), "the copy of the file stayed")
        var toldBefore = told.kinds(to: 1)
        transfer.handleIncomingPacket(withGroupNumber: bed.group, peerId: 1, peerPublicKeyHex: Self.memberKey,
                                      data: Self.request(ofFile: id, chunks: [0, 1, 2]))
        runUntil(timeout: 1) { told.kinds(to: 1) != toldBefore }
        XCTAssertEqual(told.kinds(to: 1), toldBefore, "a member that asked for chunks of it while it goes got some")

        pace.open()
        try waitUntil("the send of ours did not go on to its end", timeout: 10) { Self.chunks(on: tox) == 70 }
        finishUploads()
        XCTAssertEqual(Self.chunks(on: tox), 70, "a chunk went twice")
        XCTAssertFalse(try cancelledSends().contains(id.lowercased()), "the clear called the send off")
        XCTAssertTrue(try fileRows().isEmpty, "a row of the file came back")
        XCTAssertNil(bed.realmManager.ngcValue(forKey: key), "the place of its send was written after its row went")

        toldBefore = told.kinds(to: 1)
        transfer.handleIncomingPacket(withGroupNumber: bed.group, peerId: 1, peerPublicKeyHex: Self.memberKey,
                                      data: Self.request(ofFile: id, chunks: []))
        runUntil(timeout: 2) { told.kinds(to: 1) != toldBefore }
        XCTAssertEqual(told.kinds(to: 1), toldBefore, "a member that asked for the whole of it once it went got some")
        XCTAssertTrue(told.stops.isEmpty, "a STOP went")
    }

    /// Clear history of the group while a file of ours waits for it, nobody there to get it, the place of its send kept
    /// at chunk 31 (one that went so far and lost its members): its row and that place go with the history, and once a
    /// member comes and the queue of the group runs, nothing of the file goes, nor does its row come back, as on
    /// Android. Not red before: the clear called it off.
    func testAFileOfOursThatWaitsForTheGroupAsTheHistoryIsClearedGoesNoMore() throws {
        let (_, tox) = try start(memberThere: false)
        let bed = try XCTUnwrap(self.bed)
        try groupsAPI().sendFile(atPath: try ourFile(named: "lecture.pdf", bytes: Self.fortyChunks), to: bed.chat,
                                 moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try XCTUnwrap(fileRows().first, "the file has no entry")
        XCTAssertTrue(row.groupPendingSend, "the file does not wait for the group")
        let key = try ownSendPlaceKey(of: row)
        XCTAssertTrue(bed.realmManager.setNgcValue("31", forKey: key))

        try groupsAPI().removeAllMessages(in: bed.chat, removeChat: false, leaveGroup: false)

        XCTAssertTrue(try fileRows().isEmpty, "the row of the file stayed")
        XCTAssertNil(bed.realmManager.ngcValue(forKey: key), "the place of its send stayed")
        tox.memberComes()
        _ = try XCTUnwrap(groups).flushPendingGroupMessages(for: bed.chat)
        let ofTheFile: (String) -> Bool = { ["offer 1", "file 1", "chunk 1"].contains($0) }
        runUntil(timeout: 1) { tox.wire.contains(where: ofTheFile) }
        finishUploads()
        XCTAssertEqual(tox.wire.filter(ofTheFile), [], "the file went once a member came")
        XCTAssertTrue(try fileRows().isEmpty, "a row of the file came back")
        XCTAssertNil(bed.realmManager.ngcValue(forKey: key), "the place of its send was written again")
    }

    /// The key the place of the send of our file `row` is kept under, as Android keeps it.
    private func ownSendPlaceKey(of row: OCTMessageAbstract) throws -> String {
        let chatId = try XCTUnwrap(try XCTUnwrap(bed).chat.groupChatIdHex, "the group has no id")
        let id = try XCTUnwrap(row.messageFile?.groupMsgIdHashHex, "the file has no id")
        return "kqngcresume_" + chatId.lowercased() + "|" + id.lowercased()
    }

    /// A file of ours of 100 kB unless given, in the folder of the test.
    private func ourFile(named name: String, bytes: Int = 100_000) throws -> String {
        let url = folder.appendingPathComponent(name)
        var generator = SystemRandomNumberGenerator()
        let content = (0 ..< bytes).map { _ in UInt8.random(in: 0 ... 255, using: &generator) }
        try Data(content).write(to: url)
        return url.path
    }

    /// The entries of files of the group, the oldest first, as objcTox keeps them.
    private func fileRows() throws -> [OCTMessageAbstract] {
        let bed = try XCTUnwrap(self.bed)
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let chatOrder = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
            .chatOrderSortDescriptors(ascending: true)
        let files = bed.realmManager.objects(with: messageClass,
                                             predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND messageFile != nil",
                                                                    bed.chat.uniqueIdentifier))
            .sortedResults(using: chatOrder)
        return (0 ..< files.count).map { unsafeBitCast(files.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    /// The submanager of groups a restart makes, on the same profile: nothing of the last run in memory.
    private func groupsAfterARestart() throws -> OCTSubmanagerGroupsImpl {
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(try XCTUnwrap(dataSource), forKey: "dataSource")
        kept.append(groups)
        return groups
    }

    /// Where `groups` finds the file of the entry `row` for a member who asks for it; nil when it gives it to nobody.
    private func givenPath(of row: OCTMessageAbstract, by groups: OCTSubmanagerGroupsImpl) throws -> String? {
        let id = try XCTUnwrap(row.messageFile?.groupMsgIdHashHex, "the file has no id")
        return groups.sentGroupFilePath(forGroupNumber: UInt32(try XCTUnwrap(bed).chat.groupNumber), msgIdHex: id)
    }

    /// The queue the transfer sends the files of ours on, one at a time.
    private func uploads() throws -> DispatchQueue {
        let transfer = try XCTUnwrap(groups?.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        return try XCTUnwrap(transfer.value(forKey: "uploadQueue") as? DispatchQueue, "no upload queue")
    }

    /// The transfer of the groups submanager, set up, of the app's copy of the class: its pace holds a send of ours
    /// once `chunks` of its chunks went to toxcore (OwnSendPace), and what it sends a member alone goes to the log,
    /// then on as before.
    private func heldOwnSend(after chunks: Int, tox: GroupSendWireTox) throws
        -> (OCTNgcGroupFileTransfer, OwnSendPace, GroupFileAloneLog) {
        let groups = try XCTUnwrap(self.groups)
        let setUp = NSSelectorFromString("setupFileTransferIfNeeded")
        XCTAssertTrue(groups.responds(to: setUp), "no transfer to set up")
        _ = groups.perform(setUp)
        let object = try XCTUnwrap(groups.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        // As AnyObject, or Swift warns and offers unsafeDowncast, whose check of the class the app's copy fails.
        let transfer = unsafeBitCast(object as AnyObject, to: OCTNgcGroupFileTransfer.self)
        let told = GroupFileAloneLog()
        let send = transfer.sendPrivatePacketBlock
        transfer.sendPrivatePacketBlock = { group, peer, packet, error in
            told.add(packet, to: peer)
            return send?(group, peer, packet, error) ?? false
        }
        return (transfer, OwnSendPace(holding: transfer, after: chunks, of: tox), told)
    }

    /// The ids of the files whose sends the transfer called off (cancelSendForMsgIdHex:), in lower case.
    private func cancelledSends() throws -> Set<String> {
        let transfer = try XCTUnwrap(groups?.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        return try XCTUnwrap(transfer.value(forKey: "cancelledMsgIdHexes") as? Set<String>, "no sends called off")
    }

    /// Runs what the main queue was handed so far.
    private func drainMain() {
        let ran = expectation(description: "the main queue ran what it was handed")
        DispatchQueue.main.async {
            ran.fulfill()
        }
        wait(for: [ran], timeout: 10)
    }

    /// The chunks of the first file offered that went to the group.
    private static func chunks(on tox: GroupSendWireTox) -> Int {
        return tox.wire.filter { $0 == "chunk 1" }.count
    }

    /// A REQUEST of v1 for the `chunks` of the file `msgIdHex`, for the whole file with none.
    private static func request(ofFile msgIdHex: String, chunks: [UInt32]) -> Data {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x14])
        var hex = Substring(msgIdHex)
        while hex.count >= 2 {
            packet.append(UInt8(hex.prefix(2), radix: 16) ?? 0)
            hex = hex.dropFirst(2)
        }
        for value in [UInt32(chunks.count)] + chunks {
            packet.append(contentsOf: [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF),
                                       UInt8(value & 0xFF)])
        }
        return packet
    }

    /// The person calls the photo off once its offer went: the screen says nothing. Before the fix the code of the
    /// cancel (4 of OCTNgcGroupFileTransferErrorDomain) was read as toxcore's code of a custom packet, and the cancel
    /// said "You do not have permission to send messages in this group."
    func testAPhotoThePersonCalledOffSaysNothing() throws {
        let (screen, tox) = try start()
        tox.heldFile = 1
        tox.holdEndsWithText = false

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 8), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the photo was offered") { tox.wire.contains("offer 1") }
        try groupsAPI().cancelGroupFileTransfer(forMessage: try photoMessage())
        finishUploads()
        runUntil(timeout: 2) { self.newAlert() != nil }

        XCTAssertNil(newAlert(), "the cancel says \(newAlert()?.title ?? ""): \(newAlert()?.message ?? "")")
        try assertTheFeedShowsTheCaption(underPhotos: 1, photoType: .canceled)
    }

    /// toxcore refuses a chunk of the photo once its offer went, the member still there: the screen says the photo did
    /// not go, in the words of a group file. Before the fix the code (3 of OCTNgcGroupFileTransferErrorDomain) was read
    /// as toxcore's code of an empty custom packet.
    func testAPhotoWhoseUploadFailedSaysItDidNotGo() throws {
        let (screen, tox) = try start()
        tox.heldFile = 1
        tox.refusesHeldChunk = true

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 9), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the photo failed") { try self.rows().contains { $0.fileType == .canceled } }
        finishUploads()
        try waitUntil("the screen said nothing") { self.newAlert() != nil }

        let alert = try XCTUnwrap(newAlert())
        XCTAssertEqual(alert.title, String(localized: "group_file_send_failed"))
        XCTAssertNil(alert.message)
    }

    /// toxcore refuses a chunk of the photo for want of permission (we are an observer now): the screen says so, in
    /// toxcore's words for its custom packet, as before the fix, and the photo is marked as not sent. The refusal is
    /// code 4 of toxcore's domain, the number of the person's cancel in the transfer's: read without its domain, it was
    /// taken for a cancel, and the photo stayed "loading" for good, neither marked as not sent nor queued.
    func testAPhotoToxcoreRefusesForWantOfPermissionSaysSo() throws {
        let (screen, tox) = try start()
        tox.heldFile = 1
        tox.refusesHeldChunk = true
        tox.refusal = NSError(domain: kOCTToxErrorDomain, code: OCTToxErrorGroupSendCustomPacket.permissions.rawValue,
                              userInfo: nil)

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 10), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the screen said nothing") { self.newAlert() != nil }

        let alert = try XCTUnwrap(newAlert())
        XCTAssertEqual(alert.title, String(localized: "error_title"))
        XCTAssertEqual(alert.message, String(localized: "group_error_permissions"))
        try waitUntil("the photo toxcore refused is still loading", timeout: 5) {
            try self.rows().contains { $0.fileType == .canceled }
        }
        finishUploads()
    }

    /// A moderator made us an observer while the photo was being picked: the screen says the file did not go, and why.
    /// Before the fix the code (1 of OCTSubmanagerGroupsErrorDomain) was read as toxcore's code of a group not found,
    /// and the screen said "Group session was lost. Reopen the group or join again by chat ID."
    func testAPhotoOfAnObserverSaysWhyItDidNotGo() throws {
        let (screen, tox) = try start()
        tox.observer = true

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 11), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the screen said nothing") { self.newAlert() != nil }

        let alert = try XCTUnwrap(newAlert())
        XCTAssertEqual(alert.title, String(localized: "error_failed_send_file"))
        XCTAssertEqual(alert.message, String(localized: "group_send_observer_role"))
        XCTAssertEqual(tox.wire, [], "what an observer sent")
    }

    /// The member leaves while the photo goes, and toxcore refuses its next chunk: the photo waits for the group again,
    /// to go again from its offer once somebody is there. Its caption went with the first offer, once: it is neither
    /// sent again nor kept waiting with the photo. Before the fix it waited with the photo instead.
    func testACaptionThatWentIsNotSentAgainWhenItsPhotoWaitsForTheGroupAgain() throws {
        let (screen, tox) = try start()
        tox.heldFile = 1
        tox.refusesHeldChunk = true
        tox.memberLeavesOnRefusal = true

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 6), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the photo waits for the group again") {
            try self.rows().contains { $0.fileType != nil && $0.pending }
        }
        finishUploads()

        XCTAssertEqual(tox.wire, ["offer 1", Self.caption])
        try assertTheFeedShowsTheCaption(underPhotos: 1, photoType: .loading, photoPending: true)
    }

    /// Nobody else is in the group, so no offer can go: the photo waits for the group, and its caption waits with it at
    /// once, behind it in the group's queue, as before; nothing reaches toxcore. This is the iPhone's behaviour kept as
    /// it was, so this test passes before the fix as well: it guards the caption of a file that is not offered now.
    func testWithNobodyToSendToThePhotoAndItsCaptionWaitAsBefore() throws {
        let (screen, tox) = try start(memberThere: false)

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 7), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the caption waits") { try self.rows().contains { $0.text == Self.caption } }
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))

        XCTAssertEqual(tox.wire, [])
        try assertTheFeedShowsTheCaption(underPhotos: 1, photoType: .loading, photoPending: true, captionPending: true)
    }

    /// The group is removed while its photo is offered, before the screen hears of the offer: no caption goes, for a
    /// group that is gone, as none went when it was removed while the photo went (the end of the send tells nobody
    /// then). As after Leave, which the app does before it removes a group, toxcore takes nothing of the group after the
    /// offer: only the offer's way to the caption meets the removed group. This passes before the fix as well: it guards
    /// that way.
    func testNoCaptionGoesForAGroupRemovedWhileItsPhotoIsOffered() throws {
        let (screen, tox) = try start()
        tox.heldFile = 1
        tox.holdLimit = 0.5
        tox.refusesHeldChunk = true
        let chat = try XCTUnwrap(bed).chat
        let groups = try groupsAPI()
        tox.offerTaken = {
            DispatchQueue.main.sync {
                groups.removeAllMessages(in: chat, removeChat: true, leaveGroup: false)
            }
        }

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 8), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the photo was offered") { tox.wire.contains("offer 1") }
        finishUploads()

        XCTAssertTrue(chat.isInvalidated, "the group was not removed")
        XCTAssertEqual(tox.wire, ["offer 1"], "a caption went for a group that is gone")
    }

    /// KHANDAQ (30.11.2026): a text of 1372 bytes, the whole room of a group message, still goes from the field to the
    /// group whole, as one message, through objcTox's own check, in letters of one, two and four bytes alike: only a
    /// private message to one member has a byte less (GroupPrivateScreenRecipientTests).
    func testAGroupTextOf1372BytesGoesAsOneMessage() throws {
        let (screen, tox) = try start()
        let field = ChatInputView(theme: try Self.defaultTheme())
        kept.append(field)
        let texts = [String(repeating: "a", count: 1372),
                     String(repeating: "ж", count: 686),
                     String(repeating: "\u{1F600}", count: 343)]

        for (index, text) in texts.enumerated() {
            field.text = text
            screen.chatInputViewSendButtonPressed(field)
            try waitUntil("the text of \(text.count) letters went", timeout: 10) { tox.wire.count > index }
            if tox.wire.count <= index {
                break
            }
        }
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))

        XCTAssertEqual(tox.wire.map { $0.utf8.count }, [1372, 1372, 1372],
                       "a group text of 1372 bytes did not go as one")
        XCTAssertEqual(tox.wire, texts)
    }

    /// KHANDAQ (02.12.2026, MED-13): Send again on a photo called off once its offer went sends that same entry with the
    /// same id, as Android does. The sender's feed keeps one entry, which goes at once and moves; the wire has one file,
    /// offered again as it was; the send the cancel stopped goes no further; a member who asks for the file gets it
    /// again. Before the fix Send again added an entry with a new id, and a member who had a part of the first kept
    /// that part next to the whole second.
    func testSendAgainSendsTheSameEntryWithTheSameId() throws {
        let (screen, tox) = try start()
        tox.heldFile = 1
        tox.holdEndsWithText = false

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 12), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the photo was offered") { tox.wire.contains("offer 1") }
        let photo = try photoMessage()
        let id = try XCTUnwrap(photo.messageFile?.groupMsgIdHashHex, "the photo has no id")
        let path = try XCTUnwrap(photo.messageFile?.filePath(), "the photo has no file")
        try groupsAPI().cancelGroupFileTransfer(forMessage: photo)
        XCTAssertNil(try pathGivenToAMember(forFile: id), "a member gets the photo called off")
        // Sent again while the stopped send still waits for the test, before its next packet.
        ChatGroupController.sendFileAgain(photo, groups: try groupsAPI())
        XCTAssertEqual(photo.messageFile?.fileType.rawValue, OCTMessageFileType.loading.rawValue,
                       "the entry does not go at once")
        // The entry as the screen reads it after each chunk sent again: on the main thread, behind what the chunks
        // before it told it there.
        let moved = expectation(description: "the entry moved while it went again")
        moved.assertForOverFulfill = false
        tox.chunkTaken = { [weak tox] in
            guard let tox = tox, tox.wire.filter({ $0 == "offer 1" }).count == 2 else {
                return
            }
            DispatchQueue.main.async {
                let file = (try? self.photoMessage())?.messageFile
                if file?.fileType == .loading, let progress = file?.groupTransferProgress, progress > 0, progress < 1 {
                    moved.fulfill()
                }
            }
        }
        tox.endHold()

        try waitUntil("the photo went whole again") { try self.photoMessage().messageFile?.fileType == .ready }
        RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        tox.chunkTaken = nil

        wait(for: [moved], timeout: 1)
        XCTAssertEqual(try photoMessage().messageFile?.groupMsgIdHashHex, id, "the photo went again with another id")
        let wire = tox.wire
        XCTAssertEqual(wire.filter { $0.hasPrefix("offer") || $0.hasPrefix("file") }, ["offer 1", "offer 1"],
                       "not the same file offered again: \(wire)")
        let again = try XCTUnwrap(wire.lastIndex(of: "offer 1"))
        XCTAssertLessThanOrEqual(wire[..<again].filter { $0 == "chunk 1" }.count, 1,
                                 "the send the cancel stopped went on: \(wire)")
        XCTAssertGreaterThan(wire[again...].filter { $0 == "chunk 1" }.count, 1, "the photo did not go again: \(wire)")
        XCTAssertEqual(try pathGivenToAMember(forFile: id), path, "a member does not get the photo sent again")
        try assertTheFeedShowsTheCaption(underPhotos: 1, photoType: .ready)
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the person's cancel of a photo of ours marks it called off, which
    /// Send again of an album does not offer, and its own Send again takes the mark off as it goes again.
    func testTheCancelOfAPhotoOfOursIsMarkedUntilItIsSentAgain() throws {
        let (screen, tox) = try start()
        tox.heldFile = 1
        tox.holdEndsWithText = false

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 15), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the photo was offered") { tox.wire.contains("offer 1") }
        let photo = try photoMessage()
        try groupsAPI().cancelGroupFileTransfer(forMessage: photo)
        XCTAssertEqual(photo.messageFile?.pausedBy, .userCancel, "the person's cancel is not marked")
        XCTAssertFalse(photo.isFailedOutgoingFile, "a photo the person called off failed")

        ChatGroupController.sendFileAgain(photo, groups: try groupsAPI())
        XCTAssertEqual(photo.messageFile?.fileType.rawValue, OCTMessageFileType.loading.rawValue)
        XCTAssertEqual(photo.messageFile?.pausedBy.rawValue, 0, "Send again kept the mark of the cancel")
        tox.endHold()
        try waitUntil("the photo went whole again") { try self.photoMessage().messageFile?.fileType == .ready }
        XCTAssertEqual(try photoMessage().messageFile?.pausedBy.rawValue, 0)
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): a photo of ours whose upload failed carries no mark of a cancel:
    /// it failed, and Send again of an album offers it.
    func testAPhotoOfOursWhoseUploadFailedIsNotMarkedCalledOff() throws {
        let (screen, tox) = try start()
        tox.heldFile = 1
        tox.refusesHeldChunk = true

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 16), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the photo failed") { try self.rows().contains { $0.fileType == .canceled } }
        finishUploads()

        let photo = try photoMessage()
        XCTAssertEqual(photo.messageFile?.pausedBy.rawValue, 0, "a failure is marked as a cancel")
        XCTAssertTrue(photo.isFailedOutgoingFile, "a photo whose upload failed did not fail")
    }

    /// KHANDAQ (02.12.2026, MED-13): Cancel right after Send again, before the send the first cancel stopped has ended: the
    /// photo stays called off and goes no more.
    func testACancelRightAfterSendAgainStaysACancel() throws {
        let (screen, tox) = try start()
        tox.heldFile = 1
        tox.holdEndsWithText = false

        screen.sendConfirmedPreviewItems([.image(try Self.noisePhoto(side: 400, seed: 13), fileName: nil)],
                                         caption: Self.caption)
        try waitUntil("the photo was offered") { tox.wire.contains("offer 1") }
        let photo = try photoMessage()
        try groupsAPI().cancelGroupFileTransfer(forMessage: photo)
        ChatGroupController.sendFileAgain(photo, groups: try groupsAPI())
        try groupsAPI().cancelGroupFileTransfer(forMessage: photo)
        finishUploads()
        runUntil(timeout: 1) { tox.wire.filter { $0 == "offer 1" }.count > 1 }
        finishUploads()

        let wire = tox.wire
        XCTAssertEqual(wire.filter { $0.hasPrefix("offer") || $0.hasPrefix("file") }, ["offer 1"],
                       "the photo went again: \(wire)")
        XCTAssertLessThanOrEqual(wire.filter { $0 == "chunk 1" }.count, 1, "the photo went on: \(wire)")
        try assertTheFeedShowsTheCaption(underPhotos: 1, photoType: .canceled)
    }

    // MARK: - Helpers

    /// The path at which the transfer finds the file of ours `msgIdHex` for a member who asks for its chunks
    /// (sentFileLookupBlock); nil when it gives the member nothing.
    private func pathGivenToAMember(forFile msgIdHex: String) throws -> String? {
        typealias Reply = @convention(block) (NSString?) -> Void
        typealias Lookup = @convention(block) (UInt32, NSString, Reply) -> Void
        let transfer = try XCTUnwrap(groups?.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        let block: AnyObject = try XCTUnwrap(transfer.value(forKey: "sentFileLookupBlock"), "no lookup") as AnyObject
        let lookup = unsafeBitCast(block, to: Lookup.self)
        var given: String?
        lookup(UInt32(try XCTUnwrap(bed).chat.groupNumber), msgIdHex as NSString, { given = $0 as String? })
        return given
    }

    /// The input of the group's screen over objcTox's groups and objects submanagers, the member there unless not.
    private func start(memberThere: Bool = true) throws -> (ChatGroupInputViewManager, GroupSendWireTox) {
        let bed = try GroupTestBed(peerName: "This phone")
        self.bed = bed
        let member = MembersTox.Peer(peerId: 1, key: Self.memberKey, name: "Member", role: .user, online: true)
        let tox = GroupSendWireTox(members: MembersTox(real: bed.tox, selfKey: String(repeating: "5E", count: 32),
                                                       peers: [member]),
                                   memberThere: memberThere)
        self.tox = tox
        let dataSource = MemberPacketsDataSource(tox: tox, realmManager: bed.realmManager, folder: folder.path)
        // This phone is online: what it sends goes once somebody in the group can get it.
        dataSource.ownNodeOnline = true
        self.dataSource = dataSource
        // The data sources are weak, and so are the submanagers of the screen: the test keeps them.
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(dataSource, forKey: "dataSource")
        self.groups = groups
        // KHANDAQ (task 50, MSG-44): the rows of ours objcTox dates itself move the floors of the app, as in the app.
        GroupWholeSend.shareFloors(with: try groupsAPI())
        let objects = try GroupTestBed.appClass("OCTSubmanagerObjectsImpl", as: NSObject.Type.self).init()
        objects.setValue(dataSource, forKey: "dataSource")
        self.objects = objects

        let input = ChatInputView(theme: try Self.defaultTheme())
        let presenter = UIViewController()
        kept += [input, presenter]
        let screen = ChatGroupInputViewManager(inputView: input,
                                               chat: bed.chat,
                                               submanagerGroups: try groupsAPI(),
                                               submanagerObjects: objects as AnyObject as! OCTSubmanagerObjects,
                                               presentingViewController: presenter)
        self.screen = screen
        return (screen, tox)
    }

    private func groupsAPI() throws -> OCTSubmanagerGroups {
        // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
        return try XCTUnwrap(groups) as AnyObject as! OCTSubmanagerGroups
    }

    /// The sender's own feed: the photos, then the caption as the entry right after the last of them, flagged as its
    /// caption, of the same author and not older, which ChatGroupController merges into that photo's bubble
    /// (captionMessage(forFileAtStorageIndex:)). The last photo stands as `photoType` and `photoPending` say.
    private func assertTheFeedShowsTheCaption(underPhotos photos: Int,
                                              photoType: OCTMessageFileType,
                                              photoPending: Bool = false,
                                              captionPending: Bool = false,
                                              file: StaticString = #file,
                                              line: UInt = #line) throws {
        let rows = try self.rows()
        XCTAssertEqual(rows.map { $0.text ?? "photo" }, Array(repeating: "photo", count: photos) + [Self.caption],
                       "the feed is not the photos and their caption", file: file, line: line)
        guard rows.count == photos + 1 else {
            return
        }
        let photo = rows[photos - 1]
        let caption = rows[photos]
        XCTAssertEqual(photo.fileType?.rawValue, photoType.rawValue, "the file type of the photo", file: file, line: line)
        XCTAssertEqual(photo.pending, photoPending, "the photo waits for the group, or not", file: file, line: line)
        XCTAssertTrue(caption.isCaption, "the caption is not flagged as the photo's", file: file, line: line)
        XCTAssertEqual(caption.pending, captionPending, "the caption waits for the group, or not", file: file, line: line)
        XCTAssertEqual(caption.senderPeerId, photo.senderPeerId, file: file, line: line)
        XCTAssertGreaterThanOrEqual(caption.at, photo.at, file: file, line: line)
    }

    /// The entries of the group as its conversation lists them: in the chat's order (sortTimestamp, then dateInterval),
    /// the oldest first.
    private func rows() throws -> [Row] {
        let bed = try XCTUnwrap(self.bed)
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let chatOrder = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
            .chatOrderSortDescriptors(ascending: true)
        let messages = bed.realmManager.objects(with: messageClass,
                                                predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO",
                                                                       bed.chat.uniqueIdentifier))
            .sortedResults(using: chatOrder)
        return (0..<messages.count).compactMap { index -> Row? in
            guard let message = messages.object(at: index) as? NSObject else {
                return nil
            }
            let fileType = (message.value(forKeyPath: "messageFile.fileType") as? NSNumber)
                .flatMap { OCTMessageFileType(rawValue: $0.intValue) }
            return Row(text: message.value(forKeyPath: "messageText.text") as? String,
                       fileType: fileType,
                       isCaption: (message.value(forKey: "isCaption") as? NSNumber)?.boolValue ?? false,
                       pending: (message.value(forKey: "groupPendingSend") as? NSNumber)?.boolValue ?? false,
                       senderPeerId: (message.value(forKey: "groupSenderPeerId") as? NSNumber)?.uint32Value ?? UInt32.max,
                       at: (message.value(forKey: "dateInterval") as? NSNumber)?.doubleValue ?? 0)
        }
    }

    /// The photo's message as objcTox keeps it, of the app's copy of the class (OwnCaptionOrderTests says why).
    private func photoMessage() throws -> OCTMessageAbstract {
        let bed = try XCTUnwrap(self.bed)
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let files = try XCTUnwrap(bed.realmManager.objects(with: messageClass,
                                                           predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND messageFile != nil",
                                                                                  bed.chat.uniqueIdentifier)))
        XCTAssertEqual(files.count, 1, "not one photo")
        let photo = try XCTUnwrap(files.count > 0 ? files.object(at: 0) as AnyObject : nil, "no photo")
        return unsafeBitCast(photo, to: OCTMessageAbstract.self)
    }

    /// Ends the hold of the stand-in, waits until the transfer has no upload left (its uploads go one at a time, on
    /// uploadQueue), and runs what they handed to the main queue: the end of the send, and the screen's answer to it.
    private func finishUploads() {
        tox?.endHold()
        if let transfer = groups?.value(forKey: "fileTransfer") as? NSObject,
           let uploads = transfer.value(forKey: "uploadQueue") as? DispatchQueue {
            uploads.sync {}
        }
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
    }

    private func waitUntil(_ what: String, timeout: TimeInterval = 20, _ condition: () throws -> Bool) throws {
        let deadline = Date().addingTimeInterval(timeout)
        while try !condition() {
            guard Date() < deadline else {
                XCTFail("\(what): not within \(Int(timeout)) s")
                return
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
    }

    /// Runs the main queue until `condition` holds, `timeout` at the most, without failing.
    private func runUntil(timeout: TimeInterval, _ condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(timeout)
        while !condition(), Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
    }

    private static func appRoot() -> UIViewController? {
        return UIApplication.shared.delegate?.window??.rootViewController
    }

    /// A row's date in whole ms, as it was written.
    private static func ms(_ dateInterval: TimeInterval) -> Int64 {
        return Int64((dateInterval * 1000).rounded())
    }

    /// Takes down what the screen put over the window of the app since the test began, and runs the main queue until
    /// UIKit is done with it, 5 s at the most. Taken down without waiting, an alert could stay the presented
    /// controller, out of the window: the alert of the next test, shown over it, never showed.
    private func takeDownWhatTheTestShowed() {
        guard let base = shownBefore ?? Self.appRoot() else {
            return
        }
        let deadline = Date().addingTimeInterval(5)
        while let shown = base.presentedViewController, Date() < deadline {
            if shown.transitionCoordinator == nil {
                shown.dismiss(animated: false)
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
    }

    /// The alert the screen put over the window of the app since the test began (UIAlertController.showWithTitle, on
    /// the controller shown last), if any.
    private func newAlert() -> UIAlertController? {
        var top = Self.appRoot()
        while let shown = top?.presentedViewController {
            top = shown
        }
        guard let alert = top as? UIAlertController, alert !== shownBefore else {
            return nil
        }
        return alert
    }

    /// An H.264 video of 1920 by 1080 pixels, two frames: wider than the 1280 a video of a send is kept at, so that its
    /// preparation asks what an export of it would write (VideoSendPreprocessor.estimatedBytes).
    private func wideClip() throws -> URL {
        let url = try XCTUnwrap(folder).appendingPathComponent("wide.mp4")
        let width = 1920
        let height = 1080
        let writer = try AVAssetWriter(outputURL: url, fileType: AVFileType.mp4)
        let input = AVAssetWriterInput(mediaType: AVMediaType.video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: width,
            AVVideoHeightKey: height,
        ])
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: width,
            kCVPixelBufferHeightKey as String: height,
        ])
        writer.add(input)
        XCTAssertTrue(writer.startWriting(), "the writer did not start: \(String(describing: writer.error))")
        writer.startSession(atSourceTime: kCMTimeZero)
        for frame in 0..<2 {
            while !input.isReadyForMoreMediaData {
                Thread.sleep(forTimeInterval: 0.01)
            }
            var buffer: CVPixelBuffer?
            guard let pool = adaptor.pixelBufferPool,
                  CVPixelBufferPoolCreatePixelBuffer(nil, pool, &buffer) == kCVReturnSuccess,
                  let pixels = buffer else {
                XCTFail("no pixel buffer for frame \(frame)")
                break
            }
            CVPixelBufferLockBaseAddress(pixels, [])
            if let base = CVPixelBufferGetBaseAddress(pixels) {
                memset(base, Int32(frame * 64), CVPixelBufferGetDataSize(pixels))
            }
            CVPixelBufferUnlockBaseAddress(pixels, [])
            XCTAssertTrue(adaptor.append(pixels, withPresentationTime: CMTimeMake(Int64(frame), 10)))
        }
        input.markAsFinished()
        writer.endSession(atSourceTime: CMTimeMake(2, 10))
        let written = expectation(description: "the video is written")
        writer.finishWriting {
            written.fulfill()
        }
        wait(for: [written], timeout: 20)
        XCTAssertEqual(writer.status, .completed, "\(String(describing: writer.error))")
        return url
    }

    private static func defaultTheme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    /// A photo of one colour, `side` pixels square, which JPEG makes a few hundred bytes: a file in one packet.
    private static func plainPhoto(side: Int) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: side, height: side), format: format).image { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: side, height: side))
        }
    }

    /// A photo of noise, `side` pixels square, which JPEG can hardly make smaller: prepared for the group
    /// (GroupImagePreparer) it is some hundred kilobytes, a file in chunks.
    private static func noisePhoto(side: Int, seed: UInt32) throws -> UIImage {
        var state = seed | 1
        var pixels = [UInt8](repeating: 0, count: side * side * 4)
        for index in pixels.indices {
            state ^= state << 13
            state ^= state >> 17
            state ^= state << 5
            pixels[index] = UInt8(truncatingIfNeeded: state)
        }
        let provider = try XCTUnwrap(CGDataProvider(data: Data(pixels) as CFData))
        let image = try XCTUnwrap(CGImage(width: side,
                                          height: side,
                                          bitsPerComponent: 8,
                                          bitsPerPixel: 32,
                                          bytesPerRow: side * 4,
                                          space: CGColorSpaceCreateDeviceRGB(),
                                          bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue),
                                          provider: provider,
                                          decode: nil,
                                          shouldInterpolate: false,
                                          intent: .defaultIntent))
        return UIImage(cgImage: image)
    }
}

/// KHANDAQ (MED-16): the clock and the sleeps of the pace of a transfer (nowMsBlock, sleepMsBlock): the clock stands
/// still but for the sleeps, and once `chunks` chunks of a file went to toxcore (GroupSendWireTox's chunkTaken) a sleep
/// waits until open(), 30 s at most. A send of ours in chunks so waits in the pace before its next chunk, no packet of
/// it under way and what it handed the main queue for the chunks before handed already.
final class OwnSendPace {
    private let clock = GroupFileStopValue<UInt64>(1_000_000)
    private let opened = GroupFileStopValue(false)
    private let gate = DispatchSemaphore(value: 0)
    /// The chunks that went to toxcore.
    let taken = GroupFileStopValue(0)
    /// Whether a send waited in the pace.
    let holding = GroupFileStopValue(false)

    init(holding transfer: OCTNgcGroupFileTransfer, after chunks: Int, of tox: GroupSendWireTox) {
        let clock = self.clock
        let opened = self.opened
        let gate = self.gate
        let taken = self.taken
        let holding = self.holding
        tox.chunkTaken = {
            taken.value += 1
        }
        transfer.nowMsBlock = {
            return clock.value
        }
        transfer.sleepMsBlock = { ms in
            if !opened.value && taken.value >= chunks {
                holding.value = true
                _ = gate.wait(timeout: .now() + 30)
            }
            clock.value += ms
        }
    }

    /// Each send that waits goes on, and none waits again.
    func open() {
        opened.value = true
        for _ in 0 ..< 4 {
            gate.signal()
        }
    }
}

/**
 Stands in for OCTTox while this iPhone sends to the group (GroupCaptionAfterOfferTests): a member there and online
 (MembersTox), and what toxcore is handed for the group kept in `wire`, in order. A packet of a group file by what it is
 and the number of its file in the order of the offers: "offer 1" the BEGIN of a file in chunks, "file 1" a file in one
 packet, "chunk 1" a chunk; a text by its words. toxcore takes an offer a moment after it is handed over (offerTakes),
 so that a text sent before the offer went comes before it. Nothing here has a tox queue of its own: the submanager's
 calls run on the thread that makes them, as on the bed's Tox, which was never started.
 */
final class GroupSendWireTox: NSObject {
    /// The file, by the order of the offers from 1, whose chunks wait before toxcore takes them: until a text of ours
    /// went (holdEndsWithText) or the test ends the hold (endHold), holdLimit at the most. 0 holds none.
    var heldFile = 0
    var holdEndsWithText = true
    var holdLimit: TimeInterval = 6
    /// The first chunk of the held file is refused once its hold ended, the member gone first with memberLeavesOnRefusal.
    var refusesHeldChunk = false
    /// The error toxcore gives with that refusal; none by default.
    var refusal: NSError?
    /// We are an observer in the group; otherwise our role is toxcore's.
    var observer = false
    var memberLeavesOnRefusal = false
    var offerTakes: TimeInterval = 0.2
    /// Told each text as toxcore takes it, on the thread that sends it (the main one).
    var textSent: ((String) -> Void)?
    /// Told each offer as toxcore takes it, on the transfer's queue, before it shows in `wire` and the transfer goes on.
    var offerTaken: (() -> Void)?
    /// Told each chunk as toxcore takes it, on the transfer's queue, after it shows in `wire`.
    var chunkTaken: (() -> Void)?

    private let members: MembersTox
    private let lock = NSLock()
    private var sent: [(what: String, at: Date)] = []
    private var offeredFiles: [Data] = []
    /// KHANDAQ (GRP-24): what the first packet that offered each file said in created, by the order of the offers.
    private var createdByFile: [Int: UInt32] = [:]
    private var memberThere: Bool
    private var holdOver = false
    private var refused = false
    private let holdEnds = DispatchSemaphore(value: 0)
    private var lastMessageId: UInt32 = 0

    init(members: MembersTox, memberThere: Bool) {
        self.members = members
        self.memberThere = memberThere
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    var wire: [String] {
        return locked { sent.map { $0.what } }
    }

    func sentAt(_ what: String) -> Date? {
        return locked { sent.first { $0.what == what }?.at }
    }

    /// KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): what the first packet that offered the file `number` (from 1)
    /// said in created; nil before it went.
    func created(ofFile number: Int) -> UInt32? {
        return locked { createdByFile[number] }
    }

    func endHold() {
        locked {
            holdOver = true
        }
        holdEnds.signal()
    }

    /// The member comes into the group: a message reaches somebody from now on.
    func memberComes() {
        locked {
            memberThere = true
        }
    }

    /// The group is connected; whether a message reaches anybody is the count of its peers (OCTGroupIsReadyToSend).
    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return 1
    }

    @objc(groupSelfRoleForGroupNumber:error:)
    func groupSelfRole(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> OCTToxGroupRole {
        if locked({ observer }) {
            return .observer
        }
        // The members' stand-in hands it on to the bed's Tox.
        return (members as AnyObject).groupSelfRole?(forGroupNumber: groupNumber, error: error) ?? .user
    }

    /// You, and the member while there.
    @objc(groupPeerCountForGroupNumber:error:)
    func groupPeerCount(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        return locked { memberThere ? 2 : 1 }
    }

    @objc(groupSendMessage:type:groupNumber:messageId:error:)
    func groupSendMessage(_ message: String,
                          type: OCTToxMessageType,
                          groupNumber: OCTToxGroupNumber,
                          messageId: UnsafeMutablePointer<UInt32>?,
                          error: NSErrorPointer) -> Bool {
        let id: UInt32 = locked {
            lastMessageId += 1
            sent.append((message, Date()))
            return lastMessageId
        }
        messageId?.pointee = id
        textSent?(message)
        if holdEndsWithText {
            endHold()
        }
        return true
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        let bytes = [UInt8](data)
        guard bytes.count >= 40, Array(bytes[0 ..< 7]) == [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01] else {
            return true
        }
        let fileId = Data(bytes[8 ..< 40])

        switch bytes[7] {
        case 0x11, 0x12:
            Thread.sleep(forTimeInterval: offerTakes)
            offerTaken?()
            locked {
                if !offeredFiles.contains(fileId) {
                    offeredFiles.append(fileId)
                }
                let number = (offeredFiles.firstIndex(of: fileId) ?? 0) + 1
                if createdByFile[number] == nil, bytes.count >= 44 {
                    createdByFile[number] = bytes[40 ..< 44].reduce(UInt32(0)) { $0 << 8 | UInt32($1) }
                }
                sent.append((bytes[7] == 0x11 ? "file \(number)" : "offer \(number)", Date()))
            }
        case 0x13:
            let number = locked { (offeredFiles.firstIndex(of: fileId) ?? -1) + 1 }
            if number == heldFile {
                if !locked({ holdOver }) {
                    _ = holdEnds.wait(timeout: .now() + holdLimit)
                }
                let refuse: Bool = locked {
                    holdOver = true
                    guard refusesHeldChunk, !refused else {
                        return false
                    }
                    refused = true
                    if memberLeavesOnRefusal {
                        memberThere = false
                    }
                    return true
                }
                if refuse {
                    error?.pointee = locked { refusal }
                    return false
                }
            }
            locked {
                sent.append(("chunk \(number)", Date()))
            }
            chunkTaken?()
        default:
            break
        }
        return true
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer {
            lock.unlock()
        }
        return body()
    }
}

// MARK: - The files of a group go with it

/**
 KHANDAQ (16.12.2026): a group deleted on this device takes its files with it: the folder its members' files came
 into, with what of one was still coming, and the copies of ours in the folder of uploads; a cleared history takes the
 files of its messages. Nothing took them: the sweep of files (scheduleFilesCleanup) passes over the folder "group", so
 a group deleted here left every photo, video and file of it on the device. The folder of another group stays, and so
 does a file a message of another chat still holds.
 */
final class GroupDeleteFilesTests: XCTestCase {
    private static let groupId = String(repeating: "D4", count: 32)
    private static let otherId = String(repeating: "E5", count: 32)
    private static let author = String(repeating: "A1", count: 32)

    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var source: MemberPacketsDataSource?
    private var groups: OCTSubmanagerGroups?
    private var chat: OCTChat?
    private var other: OCTChat?

    override func setUpWithError() throws {
        try super.setUpWithError()
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("group-delete-files-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManager = try XCTUnwrap(try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        self.realmManager = realmManager
        chat = realmManager.getOrCreateGroupChat(withGroupNumber: 3, chatIdHex: Self.groupId, groupName: "Hiking club",
                                                 privacyState: .private)
        other = realmManager.getOrCreateGroupChat(withGroupNumber: 4, chatIdHex: Self.otherId, groupName: "Book club",
                                                  privacyState: .private)
        let source = MemberPacketsDataSource(tox: NSObject(), realmManager: realmManager,
                                             folder: directory.appendingPathComponent("files").path)
        self.source = source
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        impl.setValue(source, forKey: "dataSource")
        groups = impl as AnyObject as? OCTSubmanagerGroups
    }

    override func tearDown() {
        groups = nil
        chat = nil
        other = nil
        source = nil
        realmManager = nil
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    func testADeletedGroupTakesItsFilesAndItsFolder() throws {
        let chat = try XCTUnwrap(self.chat)
        let other = try XCTUnwrap(self.other)
        let folder = try self.folder(of: Self.groupId)
        let theirs = try memberFile("photo.jpg", in: chat)
        let ours = try ourFile("video.mp4", in: chat)
        let coming = try write(folder + "/.0f0f0f0f.part")
        let elsewhere = try memberFile("photo.jpg", in: other)

        try XCTUnwrap(groups).removeAllMessages(in: chat, removeChat: true, leaveGroup: false)

        XCTAssertTrue(chat.isInvalidated, "the group's chat goes")
        XCTAssertFalse(exists(theirs), "a member's file")
        XCTAssertFalse(exists(ours), "the copy of ours")
        XCTAssertFalse(exists(coming), "what of a member's file still came")
        XCTAssertFalse(exists(folder), "the group's folder")
        XCTAssertTrue(exists(elsewhere), "a file of the same name in another group")
        XCTAssertEqual(try rows(in: other), 1)
    }

    func testAFileAMessageOfAnotherChatHoldsStays() throws {
        let chat = try XCTUnwrap(self.chat)
        let other = try XCTUnwrap(self.other)
        let folder = try self.folder(of: Self.groupId)
        let theirs = try memberFile("photo.jpg", in: chat)
        let held = try memberFile("plan.pdf", in: chat)
        _ = try XCTUnwrap(realmManager).addMessage(withFileNumber: 0, fileType: .ready, fileSize: 3, fileName: "plan.pdf",
                                                   filePath: held, fileUTI: nil, chat: other, sender: nil)

        try XCTUnwrap(groups).removeAllMessages(in: chat, removeChat: true, leaveGroup: false)

        XCTAssertFalse(exists(theirs))
        XCTAssertTrue(exists(held), "a message of another chat still holds it")
        XCTAssertTrue(exists(folder), "and the folder it lies in")
    }

    func testAClearedHistoryTakesTheFilesOfItsMessages() throws {
        let chat = try XCTUnwrap(self.chat)
        let folder = try self.folder(of: Self.groupId)
        let theirs = try memberFile("photo.jpg", in: chat)
        let ours = try ourFile("video.mp4", in: chat)
        let coming = try write(folder + "/.0f0f0f0f.part")

        try XCTUnwrap(groups).removeAllMessages(in: chat, removeChat: false, leaveGroup: false)

        XCTAssertFalse(chat.isInvalidated, "the group stays")
        XCTAssertEqual(try rows(in: chat), 0)
        XCTAssertFalse(exists(theirs))
        XCTAssertFalse(exists(ours))
        XCTAssertTrue(exists(coming), "a file of the group that still comes has no message to go with")
    }

    // MARK: - Helpers

    /// The folder a member's files of the group come into (groupFilesDirectoryForChatIdHex:).
    private func folder(of chatIdHex: String) throws -> String {
        return try XCTUnwrap(directory).appendingPathComponent("files/group/\(chatIdHex.lowercased())").path
    }

    /// A member's file in the group's folder, with its row as the history of the group stores it.
    private func memberFile(_ name: String, in chat: OCTChat) throws -> String {
        let path = try write(try folder(of: try XCTUnwrap(chat.groupChatIdHex)) + "/" + name)
        _ = try XCTUnwrap(try XCTUnwrap(realmManager).addGroupSyncedMessage(withFileName: name, fileSize: 3, filePath: path,
                                                                            fileType: .ready, chat: chat, peerId: 0,
                                                                            peerName: "Amina",
                                                                            senderPubkeyHex: Self.author, fileUTI: nil,
                                                                            groupMsgIdHashHex: nil,
                                                                            dateInterval: Date().timeIntervalSince1970))
        return path
    }

    /// The copy of a file of ours for sending, in the folder of uploads (groupUploadsDirectory), with its row.
    private func ourFile(_ name: String, in chat: OCTChat) throws -> String {
        let path = try write(try XCTUnwrap(directory).appendingPathComponent("files/group/\(name)").path)
        _ = try XCTUnwrap(realmManager).addMessage(withFileNumber: 0, fileType: .ready, fileSize: 3, fileName: name,
                                                   filePath: path, fileUTI: nil, chat: chat, sender: nil)
        return path
    }

    private func write(_ path: String) throws -> String {
        try FileManager.default.createDirectory(atPath: (path as NSString).deletingLastPathComponent,
                                                withIntermediateDirectories: true, attributes: nil)
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: Data([1, 2, 3])))
        return path
    }

    private func exists(_ path: String) -> Bool {
        return FileManager.default.fileExists(atPath: path)
    }

    private func rows(in chat: OCTChat) throws -> Int {
        let rowClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let results = try XCTUnwrap(realmManager).objects(with: rowClass,
                                                          predicate: NSPredicate(format: "chatUniqueIdentifier == %@",
                                                                                 chat.uniqueIdentifier))
        return Int(results?.count ?? 0)
    }
}

/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 4): the part of a person's file stays out of the iCloud backup from its
/// start, one an earlier version left too when it goes on, and the parts left go out of it at the start of the app; the
/// file a part becomes, and every other file, is in it.
final class PartsOutOfTheBackupTests: XCTestCase {
    private var folder: URL!

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("PartsOutOfTheBackupTests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws {
        try? FileManager.default.removeItem(at: folder)
        try super.tearDownWithError()
    }

    func testThePartOfAPersonsFileIsOutOfTheBackupAndTheFileItBecomesIsIn() throws {
        let result = folder.appendingPathComponent("files/clip.mp4")
        try FileManager.default.createDirectory(at: result.deletingLastPathComponent(),
                                                withIntermediateDirectories: true)
        let part = result.deletingLastPathComponent().appendingPathComponent(".message-1.part").path
        let output = try XCTUnwrap(OCTFilePathOutput(resultFilePath: result.path, ownerIdentifier: "message-1"))
        let bytes = Data((0 ..< 70_000).map { UInt8($0 % 251) })

        XCTAssertTrue(output.prepareToWrite())
        XCTAssertTrue(output.write(bytes))
        XCTAssertEqual(try excludedFromBackup(part), true)
        XCTAssertTrue(output.finishWriting())
        XCTAssertFalse(FileManager.default.fileExists(atPath: part))
        XCTAssertEqual(FileManager.default.contents(atPath: output.resultFilePath), bytes)
        XCTAssertEqual(try excludedFromBackup(output.resultFilePath), false, "a file that came is in the backup")
    }

    func testAPartAnEarlierVersionLeftGoesOutOfTheBackupWhenItGoesOn() throws {
        let result = folder.appendingPathComponent("files/plan.pdf")
        try FileManager.default.createDirectory(at: result.deletingLastPathComponent(),
                                                withIntermediateDirectories: true)
        let part = result.deletingLastPathComponent().appendingPathComponent(".message-2.part").path
        try Data(repeating: 1, count: 1_000).write(to: URL(fileURLWithPath: part))
        XCTAssertEqual(try excludedFromBackup(part), false)

        let output = try XCTUnwrap(OCTFilePathOutput(resultFilePath: result.path, ownerIdentifier: "message-2"))
        XCTAssertTrue(output.prepareToWrite(fromOffset: 1_000))
        XCTAssertEqual(try excludedFromBackup(part), true)
        XCTAssertTrue(output.write(Data(repeating: 2, count: 500)))
        XCTAssertTrue(output.finishWriting())
        XCTAssertEqual(FileManager.default.contents(atPath: output.resultFilePath)?.count, 1_500)
        XCTAssertEqual(try excludedFromBackup(output.resultFilePath), false)
    }

    func testTheStartTakesThePartsLeftOutOfTheBackupAndLeavesEveryOtherFile() throws {
        let files = folder.appendingPathComponent("files", isDirectory: true)
        let group = files.appendingPathComponent("group/0f0f", isDirectory: true)
        try FileManager.default.createDirectory(at: group, withIntermediateDirectories: true)
        let parts = [files.appendingPathComponent(".message-1.part"), group.appendingPathComponent(".0f0f0f0f.part")]
        let others = [files.appendingPathComponent("photo.jpg"), files.appendingPathComponent("clip.part"),
                      files.appendingPathComponent(".hidden"), group.appendingPathComponent("plan.pdf")]
        for url in parts + others {
            try Data([1, 2, 3]).write(to: url)
        }
        let folderLikeAPart = files.appendingPathComponent(".folder.part", isDirectory: true)
        try FileManager.default.createDirectory(at: folderLikeAPart, withIntermediateDirectories: true)

        XCTAssertEqual(OCTFilePathOutput.keepPartialFilesOutOfBackup(underDirectory: files.path), 2)
        for url in parts {
            XCTAssertEqual(try excludedFromBackup(url.path), true, url.lastPathComponent)
        }
        for url in others + [folderLikeAPart] {
            XCTAssertEqual(try excludedFromBackup(url.path), false, url.lastPathComponent)
        }
        XCTAssertEqual(OCTFilePathOutput.keepPartialFilesOutOfBackup(underDirectory: files.path), 0,
                       "a part already out of it is left as it is")
    }

    /// Whether the file at `path` is kept out of the iCloud backup.
    private func excludedFromBackup(_ path: String) throws -> Bool? {
        return try URL(fileURLWithPath: path).resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup
    }
}
