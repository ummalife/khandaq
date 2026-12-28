// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the chunks of a file of ours a member asks for again (a REQUEST that
 names them) go to that member alone, by its key, as Android and the desktop send them: each member gets what it asked
 for, the members in turn, a chunk each. What goes to a member ends at its STOP, at a packet that does not go to it,
 and once its peer id names another member; a peer id that names no member gets nothing. A request that waited for
 its file to be found keeps the key of the member that asked, and a request of the member the whole file goes to joins
 it only while its peer id still names that member. They went to the whole group, as one set for every member.

 The transfer of objcTox on a bed of its own (ResendBed): group 0, with the members A, peer 1, and B, peer 2; the group
 its number names and the key each peer id names, as toxcore says at that moment (groupChatIdHexBlock); its clock,
 which moves by its own sleeps.
 */
final class GroupFileResendToMemberTests: XCTestCase {
    /// Ten chunks, the last of 100 bytes.
    private static let size = 9 * GroupFileTransferBed.chunkPayload + 100
    /// The key of a member that holds a peer id later.
    private static let otherKey = String(repeating: "C3", count: 32)
    private var folder: URL!

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("resend-member-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDown() {
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    /// The chunks a member asks for go to it alone, once each, lowest first; nothing goes to the group or to the
    /// member that did not ask.
    func testTheChunksAMemberAsksForGoToItAlone() throws {
        let bed = try sentFile()
        bed.ask(from: 1, chunks: [4, 1, 4])
        bed.drain()

        XCTAssertEqual(bed.alone.kinds(to: 1), ["1", "4"])
        XCTAssertEqual(bed.alone.kinds(to: 2), [], "a chunk went to the member that did not ask")
        XCTAssertEqual(bed.toGroup, [], "a chunk went to the group")
    }

    /// Two members that ask meanwhile get each what it asked for, in turn, a chunk each: a chunk both asked for goes
    /// to each of them, and neither gets the other's.
    func testTwoMembersGetEachWhatItAskedForInTurn() throws {
        let bed = try sentFile()
        let held = try bed.holdResends()
        bed.ask(from: 1, chunks: [1, 2, 4])
        bed.ask(from: 2, chunks: [2, 3])
        try bed.requestsTaken()
        held.signal()
        bed.drain()

        XCTAssertEqual(bed.aloneInOrder, ["1:1", "2:2", "1:2", "2:3", "1:4"])
        XCTAssertEqual(bed.toGroup, [], "a chunk went to the group")
    }

    /// Once the peer id of a member names another member, what was asked of it stops at its next packet: none goes to
    /// the member that holds the peer id now. The other member's chunks go on.
    func testTheChunksOfAMemberStopOnceItsPeerIdNamesAnotherAndTheOthersGoOn() throws {
        let bed = try sentFile()
        let held = try bed.holdResends()
        bed.alone.on("1", to: 1) { [weak bed] in
            bed?.name(peer: 1, key: Self.otherKey)
        }
        bed.ask(from: 1, chunks: [1, 2])
        bed.ask(from: 2, chunks: [3, 4])
        try bed.requestsTaken()
        held.signal()
        bed.drain()

        XCTAssertEqual(bed.alone.kinds(to: 1), ["1"], "a chunk went to another member under the peer id")
        XCTAssertEqual(bed.alone.kinds(to: 2), ["3", "4"], "the chunks of the other member stopped")
        XCTAssertEqual(bed.memberResends, 0, "chunks are left to go")
    }

    /// A member's STOP ends at their next packet the chunks it asked for, and only those: the other member's go on.
    func testTheStopOfAMemberEndsItsOwnChunksAlone() throws {
        let bed = try sentFile()
        let held = try bed.holdResends()
        bed.alone.on("1", to: 1) { [weak bed] in
            bed?.stop(from: 1)
        }
        bed.ask(from: 1, chunks: [1, 2])
        bed.ask(from: 2, chunks: [3, 4])
        try bed.requestsTaken()
        held.signal()
        bed.drain()

        XCTAssertEqual(bed.alone.kinds(to: 1), ["1"], "a chunk went after its member stopped the file")
        XCTAssertEqual(bed.alone.kinds(to: 2), ["3", "4"], "the STOP of one member ended the chunks of another")
    }

    /// A packet that does not go to a member ends what goes to it alone, as the whole file to a member ends (it left,
    /// or toxcore holds too much for it already: it asks again while it lacks them); the other member's chunks go on.
    func testAPacketThatDoesNotGoToAMemberEndsItsChunksAndTheOthersGoOn() throws {
        let bed = try sentFile()
        let held = try bed.holdResends()
        bed.refuse(peer: 1)
        bed.ask(from: 1, chunks: [1, 2])
        bed.ask(from: 2, chunks: [3, 4])
        try bed.requestsTaken()
        held.signal()
        bed.drain()

        XCTAssertEqual(bed.refused, ["1:1"], "a packet went to the member after one did not")
        XCTAssertEqual(bed.alone.kinds(to: 2), ["3", "4"], "a packet that did not go to one member ended the others")
    }

    /// A request whose peer id names no member as it is taken gets nothing, and nothing of it waits to go.
    func testARequestWhosePeerIdNamesNoMemberGetsNothing() throws {
        let bed = try sentFile()
        let held = try bed.holdResends()
        bed.ask(from: 3, chunks: [1, 2])
        try bed.requestsTaken()
        XCTAssertEqual(bed.memberResends, 0, "a request of no member waits to go")
        held.signal()
        bed.drain()

        XCTAssertTrue(bed.alone.all.isEmpty, "a chunk went for a peer id of no member")
        XCTAssertEqual(bed.toGroup, [], "a chunk went to the group")
    }

    /// The same peer id that names another member asks afresh: what the member before asked for does not go, and what
    /// the one there now asks for does.
    func testTheSamePeerIdOfAnotherMemberAsksAfresh() throws {
        let bed = try sentFile()
        let held = try bed.holdResends()
        bed.ask(from: 1, chunks: [1, 2, 3])
        try bed.requestsTaken()
        bed.name(peer: 1, key: Self.otherKey)
        bed.ask(from: 1, chunks: [5])
        try bed.requestsTaken()
        held.signal()
        bed.drain()

        XCTAssertEqual(bed.alone.kinds(to: 1), ["5"], "what the member before asked for went, or not what it asked")
    }

    /// A request for chunks that waited for its file to be found keeps the key of the member that asked: once its
    /// peer id names another member, none of them goes. The member there now gets what it asks for itself.
    func testARequestForChunksThatWaitedForItsFileKeepsTheKeyOfTheMemberThatAsked() throws {
        let bed = ResendBed()
        let path = try written()
        let answers = GroupFileStopValue<[() -> Void]>([])
        bed.transfer.sentFileLookupBlock = { _, _, reply in
            answers.value.append { reply(path) }
        }
        bed.ask(from: 1, chunks: [1, 2])
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { answers.value.count == 1 },
                      "the file was not looked up")
        bed.name(peer: 1, key: Self.otherKey)
        answers.value.first?()
        // The answer comes on the main thread, and the requests that waited for it on the queue of the requests.
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { bed.keepsTheFile }, "the file was not kept")
        bed.drain()
        XCTAssertEqual(bed.alone.kinds(to: 1), [], "a chunk went to the member the peer id names now")

        bed.ask(from: 1, chunks: [3])
        bed.drain()
        XCTAssertEqual(bed.alone.kinds(to: 1), ["3"], "the member the peer id names now did not get what it asked for")
        XCTAssertEqual(bed.toGroup, [], "a chunk went to the group")
    }

    /// A request for chunks under the peer id the whole file goes to joins the whole file only while that peer id
    /// still names the member it goes to: once it names another member, the whole file stops and that member gets
    /// the chunk it asked for alone.
    func testARequestJoinsTheWholeFileOnlyWhileItsPeerIdNamesTheMemberItGoesTo() throws {
        let bed = try sentFile()
        bed.alone.on("0", to: 1) { [weak bed] in
            guard let bed = bed else {
                return
            }
            bed.name(peer: 1, key: Self.otherKey)
            bed.ask(from: 1, chunks: [3])
            try? bed.requestsTaken()
        }
        bed.ask(from: 1, chunks: [])
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { bed.alone.kinds(to: 1).contains("3") },
                      "the chunk did not go to the member the peer id names now: \(bed.alone.kinds(to: 1))")
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { !bed.wholeFileGoes }, "the whole file still goes")
        bed.drain()

        XCTAssertEqual(bed.alone.kinds(to: 1).sorted(), ["0", "3", "begin"],
                       "the whole file went on to the member the peer id names now")
    }

    /// A file of ours sent whole to the group of a new bed, and what went forgotten.
    private func sentFile() throws -> ResendBed {
        let bed = ResendBed()
        let path = try written()
        XCTAssertEqual(bed.send(path), true, "the file did not go")
        bed.forgetSent()
        return bed
    }

    /// A file of ten chunks in the folder of the test.
    private func written() throws -> String {
        let path = folder.appendingPathComponent("talk.m4a").path
        try GroupFileTransferBed.content(count: Self.size, multiplier: 41, offset: 3)
            .write(to: URL(fileURLWithPath: path))
        return path
    }
}

/// What a transfer asks for the group a number names and the key a peer id names (groupChatIdHexBlock), as Swift
/// calls it.
private typealias ResendBedChatIdAt = @convention(block) (UInt32, UInt32, AutoreleasingUnsafeMutablePointer<NSString?>?)
    -> NSString?

/// A transfer of objcTox that sends files of ours to group 0: what it sends the group, by kind ("begin", a chunk by its
/// index), and what it sends a member alone (GroupFileAloneLog), unless the test makes a member refuse its packets; the
/// group its number names and the key each peer id names, which the test sets: A at peer 1 and B at peer 2; its clock,
/// which moves by its sleeps alone.
private final class ResendBed {
    static let a = String(repeating: "A1", count: 32)
    static let b = String(repeating: "B2", count: 32)
    static let chatId = String(repeating: "E7", count: 32)
    /// The id of our file, in hex.
    static let fileHex = String(repeating: "6a", count: 32)

    private let lock = NSLock()
    private var clock: UInt64 = 1_000_000
    private var keys: [UInt32: String] = [1: ResendBed.a, 2: ResendBed.b]
    private var refusing: Set<UInt32> = []
    private var refusedLog: [String] = []
    private var groupLog: [String] = []
    let alone = GroupFileAloneLog()
    private(set) var transfer: OCTNgcGroupFileTransfer!

    init() {
        let alone = self.alone
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { [weak self] _, packet, _ in
                self?.wentToGroup(packet)
                return true
            },
            incomingFilesDirectory: { _ in NSTemporaryDirectory() },
            incomingBegin: nil,
            incomingComplete: { _, _, _, _, _, _, _, _, _ in },
            transferProgressBlock: nil)
        transfer.nowMsBlock = { [weak self] in self?.now ?? 0 }
        transfer.sleepMsBlock = { [weak self] ms in self?.advance(ms: ms) }
        transfer.sendPrivatePacketBlock = { [weak self] _, peer, packet, _ in
            if self?.refuses(packet, to: peer) == true {
                return false
            }
            alone.add(packet, to: peer)
            return true
        }
        let chatIdAt: ResendBedChatIdAt = { [weak self] group, peer, key in
            key?.pointee = self?.key(of: peer).map { $0 as NSString }
            return group == 0 ? ResendBed.chatId as NSString : nil
        }
        transfer.setValue(unsafeBitCast(chatIdAt, to: AnyObject.self), forKey: "groupChatIdHexBlock")
        self.transfer = transfer
    }

    /// What went to the group.
    var toGroup: [String] {
        return locked { groupLog }
    }

    /// What went to a member alone, each as its peer id, ":" and its kind, in the order it went.
    var aloneInOrder: [String] {
        return alone.all.map { "\($0.peer):\(GroupFileAloneLog.kind(of: $0.packet))" }
    }

    /// The packets a member refused, each as its peer id, ":" and its kind.
    var refused: [String] {
        return locked { refusedLog }
    }

    /// From here on the peer id `peer` names the member whose key is `key`, and no member for nil.
    func name(peer: UInt32, key: String?) {
        locked { keys[peer] = key }
    }

    func key(of peer: UInt32) -> String? {
        return locked { keys[peer] }
    }

    /// From here on no packet goes to the member at `peer` alone.
    func refuse(peer: UInt32) {
        locked { _ = refusing.insert(peer) }
    }

    func advance(ms: UInt64) {
        locked { clock += ms }
    }

    /// What went to the group and to each member alone is forgotten.
    func forgetSent() {
        locked {
            groupLog = []
            refusedLog = []
        }
        alone.forget()
    }

    /// A REQUEST of v1 of the member at `peer` for the chunks `chunks` of our file; for the whole file with none. It
    /// comes to the group, with the key the peer id names now.
    func ask(from peer: UInt32, chunks: [UInt32]) {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x14])
        packet.append(ResendBed.id(of: ResendBed.fileHex))
        packet.append(contentsOf: GroupFileVectors.bigEndian(UInt32(chunks.count)))
        for chunk in chunks {
            packet.append(contentsOf: GroupFileVectors.bigEndian(chunk))
        }
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: peer, peerPublicKeyHex: key(of: peer), data: packet)
    }

    /// A STOP of our file from the member at `peer`, to this device alone, with the key the peer id names now.
    func stop(from peer: UInt32) {
        transfer.handleIncomingStop(withGroupNumber: 0, peerId: peer, peerPublicKeyHex: key(of: peer),
                                    data: GroupFileAloneLog.stop(of: ResendBed.id(of: ResendBed.fileHex), version: 1))
    }

    /// Sends the file at `path` as our file (fileHex): whether it went, or nil when it did not end in 30 s.
    func send(_ path: String) -> Bool? {
        var result: Bool?
        transfer.sendFile(atPath: path, groupNumber: 0, msgIdHex: ResendBed.fileHex, offered: nil,
                          progress: nil) { success, _ in
            result = success
        }
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 30) { result != nil }, "the send did not end")
        return result
    }

    /// The resends of the transfer wait until the semaphore is signalled, 10 s at most.
    func holdResends() throws -> DispatchSemaphore {
        let held = DispatchSemaphore(value: 0)
        try queue("resendQueue").async {
            _ = held.wait(timeout: .now() + 10)
        }
        return held
    }

    /// Waits until the requests that came so far were taken.
    func requestsTaken() throws {
        try queue("sendQueue").sync {}
    }

    /// Waits until what went to the queues of the transfer ran, and what they handed on.
    func drain() {
        for _ in 0 ..< 2 {
            for name in ["sendQueue", "resendQueue", "wholeFileQueue", "uploadQueue"] {
                (try? queue(name))?.sync {}
            }
        }
    }

    /// Whether the whole of our file goes to a member now.
    var wholeFileGoes: Bool {
        guard let file = keptFile else {
            return false
        }
        return ResendBed.synchronized(file) {
            (file.value(forKey: "wholeFileUnderWay") as? NSNumber)?.boolValue ?? false
        }
    }

    /// Whether the transfer keeps our file.
    var keepsTheFile: Bool {
        return keptFile != nil
    }

    /// The members that have chunks of our file still to go to them alone (memberResends); -1 for a transfer that keeps
    /// none of them, or no file.
    var memberResends: Int {
        guard let file = keptFile, file.responds(to: NSSelectorFromString("memberResends")) else {
            return -1
        }
        return ResendBed.synchronized(file) { (file.value(forKey: "memberResends") as? NSDictionary)?.count ?? -1 }
    }

    private var keptFile: NSObject? {
        guard let files = transfer.value(forKey: "sentChunkedFiles") as? NSDictionary else {
            return nil
        }
        return ResendBed.synchronized(files) { files[ResendBed.fileHex] as? NSObject }
    }

    private var now: UInt64 {
        return locked { clock }
    }

    private func queue(_ name: String) throws -> DispatchQueue {
        return try XCTUnwrap(transfer.value(forKey: name) as? DispatchQueue, "the transfer has no \(name)")
    }

    /// Whether the packet goes to the member at `peer` no more: kept among those refused.
    private func refuses(_ packet: Data, to peer: UInt32) -> Bool {
        return locked {
            guard refusing.contains(peer) else {
                return false
            }
            refusedLog.append("\(peer):\(GroupFileAloneLog.kind(of: packet))")
            return true
        }
    }

    private func wentToGroup(_ packet: Data) {
        let kind = GroupFileAloneLog.kind(of: packet)
        locked { groupLog.append(kind) }
    }

    /// The bytes of an id in hex.
    private static func id(of hex: String) -> Data {
        let digits = Array(hex.utf8)
        return Data(stride(from: 0, to: digits.count - 1, by: 2).map {
            UInt8(String(decoding: digits[$0 ... $0 + 1], as: UTF8.self), radix: 16) ?? 0
        })
    }

    private static func synchronized<T>(_ object: AnyObject, _ body: () -> T) -> T {
        objc_sync_enter(object)
        defer {
            objc_sync_exit(object)
        }
        return body()
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer {
            lock.unlock()
        }
        return body()
    }
}
