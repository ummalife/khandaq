// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): what the sender of a group file keeps of the STOPs (0x15) of
 its members, and how often the receiver answers a BEGIN of a file it stopped (OCTNgcFileStops), as Android's
 NgcFileStopsTest. In memory, and bounded.
 */
final class NgcFileStopsTests: XCTestCase {
    private static let theFile = "4d16:7a0f"
    private static let a = String(repeating: "C0FFEE0A", count: 8)
    private static let b = String(repeating: "C0FFEE0B", count: 8)

    func testAMemberStopsAFileUntilItAsksForItAgain() {
        let stops = OCTNgcFileStops()
        XCTAssertFalse(stops.hasAny(file: Self.theFile))
        XCTAssertTrue(stops.stop(file: Self.theFile, member: Self.a))
        XCTAssertFalse(stops.stop(file: Self.theFile, member: Self.a), "once is enough")
        XCTAssertTrue(stops.has(file: Self.theFile, member: Self.a))
        XCTAssertFalse(stops.has(file: Self.theFile, member: Self.b), "another member's stop is its own")
        XCTAssertTrue(stops.hasAny(file: Self.theFile))
        XCTAssertFalse(stops.hasAny(file: "4d16:7a10"), "another file")

        XCTAssertTrue(stops.asks(file: Self.theFile, member: Self.a))
        XCTAssertFalse(stops.has(file: Self.theFile, member: Self.a))
        XCTAssertFalse(stops.hasAny(file: Self.theFile))
        XCTAssertFalse(stops.asks(file: Self.theFile, member: Self.a), "asked again with nothing stopped")
    }

    func testTheCaseOfAKeyPlaysNoPart() {
        let stops = OCTNgcFileStops()
        stops.stop(file: Self.theFile.uppercased(), member: Self.a.lowercased())
        XCTAssertTrue(stops.has(file: Self.theFile, member: Self.a))
        XCTAssertTrue(stops.asks(file: Self.theFile, member: Self.a.lowercased()))
        XCTAssertFalse(stops.hasAny(file: Self.theFile.uppercased()))
    }

    func testNothingIsKeptOfNoFileOrNoMember() {
        let stops = OCTNgcFileStops()
        XCTAssertFalse(stops.stop(file: nil, member: Self.a))
        XCTAssertFalse(stops.stop(file: Self.theFile, member: nil))
        XCTAssertFalse(stops.stop(file: Self.theFile, member: ""))
        XCTAssertFalse(stops.stop(file: "", member: Self.a))
        XCTAssertFalse(stops.hasAny(file: nil))
        XCTAssertFalse(stops.hasAny(file: Self.theFile), "the stop of no member was kept")
        XCTAssertFalse(stops.hasAny(file: ""), "the stop of no file was kept")
        XCTAssertFalse(stops.has(file: Self.theFile, member: nil))
        XCTAssertFalse(stops.asks(file: nil, member: Self.a))
        XCTAssertFalse(stops.mayAnswer(file: Self.theFile, member: "", atMs: 1_000), "nobody to answer")
    }

    func testTheFilesLeastUsedGoFirstPastTheMostItKeeps() {
        let stops = OCTNgcFileStops()
        let most = Int(kOCTNgcFileStopsFilesMost)
        XCTAssertEqual(most, 64)
        for index in 0 ..< most {
            XCTAssertTrue(stops.stop(file: Self.fileNumber(index), member: Self.a))
        }
        // A send of the first file asks about it: it is used, and the second is the least used now.
        XCTAssertTrue(stops.has(file: Self.fileNumber(0), member: Self.a))
        XCTAssertTrue(stops.stop(file: Self.fileNumber(most), member: Self.a))
        XCTAssertTrue(stops.has(file: Self.fileNumber(0), member: Self.a))
        XCTAssertFalse(stops.hasAny(file: Self.fileNumber(1)), "the least used file went")
        for index in 2 ... most {
            XCTAssertTrue(stops.has(file: Self.fileNumber(index), member: Self.a), Self.fileNumber(index))
        }
    }

    func testAFileKeepsTheStopsOfSoManyMembersAtMost() {
        let stops = OCTNgcFileStops()
        let most = Int(kOCTNgcFileStopsMembersMost)
        XCTAssertEqual(most, 512)
        for index in 0 ..< most {
            XCTAssertTrue(stops.stop(file: Self.theFile, member: Self.memberNumber(index)))
        }
        XCTAssertFalse(stops.stop(file: Self.theFile, member: Self.memberNumber(most)), "past the most: not kept")
        XCTAssertFalse(stops.has(file: Self.theFile, member: Self.memberNumber(most)))
        XCTAssertTrue(stops.has(file: Self.theFile, member: Self.memberNumber(0)))
        // One that asks again makes room.
        XCTAssertTrue(stops.asks(file: Self.theFile, member: Self.memberNumber(0)))
        XCTAssertTrue(stops.stop(file: Self.theFile, member: Self.memberNumber(most)))
    }

    func testABeginOfAFileStoppedHereIsAnsweredOnceIn5SByFileAndSender() {
        let stops = OCTNgcFileStops()
        let gap = kOCTNgcFileStopsAnswerGapMs
        XCTAssertEqual(gap, 5_000)
        XCTAssertTrue(stops.mayAnswer(file: Self.theFile, member: Self.a, atMs: 1_000))
        XCTAssertFalse(stops.mayAnswer(file: Self.theFile, member: Self.a, atMs: 1_000 + gap - 1))
        XCTAssertTrue(stops.mayAnswer(file: Self.theFile, member: Self.b, atMs: 1_001), "another sender")
        XCTAssertTrue(stops.mayAnswer(file: "4d16:7a10", member: Self.a, atMs: 1_002), "another file")
        XCTAssertTrue(stops.mayAnswer(file: Self.theFile, member: Self.a, atMs: 1_000 + gap))
        XCTAssertFalse(stops.mayAnswer(file: Self.theFile, member: Self.a.lowercased(), atMs: 1_000 + gap + 1))
        XCTAssertFalse(stops.mayAnswer(file: Self.theFile, member: nil, atMs: 99_000), "nobody to answer")
    }

    func testTheAnswersItKeepsAreBoundedToo() {
        let stops = OCTNgcFileStops()
        let most = Int(kOCTNgcFileStopsAnswersMost)
        XCTAssertEqual(most, 256)
        XCTAssertTrue(stops.mayAnswer(file: Self.fileNumber(0), member: Self.a, atMs: 1_000))
        for index in 1 ... most {
            XCTAssertTrue(stops.mayAnswer(file: Self.fileNumber(index), member: Self.a, atMs: 1_000 + UInt64(index)))
        }
        // The first answer went past the most kept: its file is answered again within the gap.
        XCTAssertTrue(stops.mayAnswer(file: Self.fileNumber(0), member: Self.a, atMs: 2_000))
    }

    private static func fileNumber(_ index: Int) -> String {
        return String(format: "4d16:%064lx", index)
    }

    private static func memberNumber(_ index: Int) -> String {
        return String(format: "%064llX", Int64(0xC0FFEE) * 100_000 + Int64(index))
    }
}

/**
 KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): a member that stops a group file it gets says so to the
 members that send it (STOP, 0x15, to each of them alone), and they send it no more to that member. Before, the sender
 was never told that a member gave the file up or cancelled it, and went on sending it to that member.

 A send of a file of ours goes to the group, to every member at once: it ends once each member it goes to stopped the
 file, as a send that went whole. The whole of a file to one member, the chunks a member asked for, which go to it
 alone, and another member's file to one member, end at that member's STOP. The transfer of objcTox as the app wires
 it: a sender on a bed of its own (StopBed), whose clock moves by its own sleeps, with the members A and B; a receiver
 on the bed of the files of members (GroupFileTransferBed).
 */
final class GroupFileStopToldTests: XCTestCase {
    /// Five chunks, the last of 100 bytes.
    private static let size = 4 * GroupFileTransferBed.chunkPayload + 100
    private static let msgIdHex = String(repeating: "5f", count: 32)
    private static let theirIdHex = String(repeating: "6e", count: 32)
    private static let sender = String(repeating: "5A", count: 32)
    private static let senderPeer: UInt32 = 9
    private static let holder = String(repeating: "C1", count: 32)
    private static let holderPeer: UInt32 = 13
    private var folder: URL!

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("stop-told-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDown() {
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    // MARK: - The sender

    /// A member that stopped a file of ours is no reason to end its send to the group while another member it goes to
    /// has not stopped it: each chunk still goes to the group, and to that member.
    func testAStopOfOneMemberAloneDoesNotEndASendToTheGroup() throws {
        let path = try written("talk.m4a")
        let bed = StopBed()
        bed.onGroup("1") { [weak bed] in
            bed?.stop(from: StopBed.a, msgIdHex: Self.msgIdHex)
        }
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        XCTAssertEqual(bed.toGroup, ["begin", "0", "1", "2", "3", "4"])
    }

    /// Once each member a send of ours to the group goes to stopped the file, the send ends before its next chunk as
    /// one that went whole: a member that wants the file later asks for it. Before, it went on to its last chunk.
    func testASendOfOursToTheGroupEndsAsSentOnceEachMemberItGoesToStoppedIt() throws {
        let path = try written("talk.m4a")
        let bed = StopBed()
        bed.onGroup("1") { [weak bed] in
            bed?.stop(from: StopBed.a, msgIdHex: Self.msgIdHex)
        }
        bed.onGroup("3") { [weak bed] in
            bed?.stop(from: StopBed.b, msgIdHex: Self.msgIdHex)
        }
        let result = bed.send(path, msgIdHex: Self.msgIdHex)
        XCTAssertEqual(result?.success, true, "it did not end as sent")
        XCTAssertEqual(bed.toGroup, ["begin", "0", "1", "2", "3"])
    }

    /// The STOPs stay after the send: sent again in this run (Send again), nothing of the file goes and the send ends
    /// as sent. Once a member asks for a chunk of it (a REQUEST), that member takes its STOP back: the chunk goes to
    /// that member alone, and the next send of the file goes to the group, whole.
    func testASendAgainOfAFileEachMemberStoppedSendsNothingUntilOneAsksForIt() throws {
        let path = try written("talk.m4a")
        let bed = StopBed()
        bed.onGroup("1") { [weak bed] in
            bed?.stop(from: StopBed.a, msgIdHex: Self.msgIdHex)
            bed?.stop(from: StopBed.b, msgIdHex: Self.msgIdHex)
        }
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        XCTAssertEqual(bed.toGroup, ["begin", "0", "1"])

        bed.forgetSent()
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true, "it did not end as sent")
        XCTAssertEqual(bed.toGroup, [], "a packet went to members that all stopped the file")

        bed.ask(from: StopBed.a, msgIdHex: Self.msgIdHex, chunks: [2])
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { bed.alone.kinds(to: 1) == ["2"] },
                      "\(bed.alone.kinds(to: 1))")
        XCTAssertEqual(bed.toGroup, [], "the chunk went to the group")
        bed.forgetSent()
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        XCTAssertEqual(bed.toGroup, ["begin", "0", "1", "2", "3", "4"])
    }

    /// A member that asks for a chunk after its STOP (a REQUEST) takes it back during the send: the send goes on to the
    /// group until that member stops the file again, and the other member has. Each STOP comes as a chunk goes.
    func testARequestOfAMemberAfterItsStopTakesItUpAgainDuringTheSend() throws {
        let path = try written("talk.m4a")
        let bed = StopBed()
        bed.onGroup("0") { [weak bed] in
            bed?.stop(from: StopBed.a, msgIdHex: Self.msgIdHex)
        }
        // A chunk the send has not reached: the send takes it, and nothing goes twice.
        bed.onGroup("1") { [weak bed] in
            bed?.ask(from: StopBed.a, msgIdHex: Self.msgIdHex, chunks: [4])
        }
        bed.onGroup("2") { [weak bed] in
            bed?.stop(from: StopBed.b, msgIdHex: Self.msgIdHex)
        }
        bed.onGroup("3") { [weak bed] in
            bed?.stop(from: StopBed.a, msgIdHex: Self.msgIdHex)
        }
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        XCTAssertEqual(bed.toGroup, ["begin", "0", "1", "2", "3"])
    }

    /// The chunks a member asks for go to that member alone, so their resend ends at its next packet once that member
    /// stops the file, and a STOP of another member does not end it. They went to the group, and their resend ended
    /// once each member stopped the file.
    func testAResendOfTheChunksAMemberAskedForEndsAtItsStopAlone() throws {
        let path = try written("talk.m4a")
        let bed = StopBed()
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        bed.forgetSent()
        bed.alone.on("0", to: 1) { [weak bed] in
            bed?.stop(from: StopBed.b, msgIdHex: Self.msgIdHex)
        }
        bed.alone.on("1", to: 1) { [weak bed] in
            bed?.stop(from: StopBed.a, msgIdHex: Self.msgIdHex)
        }
        bed.ask(from: StopBed.a, msgIdHex: Self.msgIdHex, chunks: [0, 1, 2, 3])
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { bed.alone.kinds(to: 1).count >= 2 },
                      "\(bed.alone.kinds(to: 1))")
        // What else would go, goes meanwhile.
        RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        XCTAssertEqual(bed.alone.kinds(to: 1), ["0", "1"])
        XCTAssertEqual(bed.alone.kinds(to: 2), [], "a chunk went to the member that did not ask")
        XCTAssertEqual(bed.toGroup, [], "a chunk went to the group")
    }

    /// The whole file a member asks for (a REQUEST of no chunk) goes to that member alone, so it ends at its next
    /// packet once that member stops it, and a STOP of another member does not end it; asked for again later, it goes
    /// again from its BEGIN.
    func testTheWholeFileToAMemberEndsAtItsStopAndItsNextRequestTakesItUpAgain() throws {
        let path = try written("talk.m4a")
        let bed = StopBed()
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        bed.alone.on("0", to: 1) { [weak bed] in
            bed?.stop(from: StopBed.b, msgIdHex: Self.msgIdHex)
        }
        bed.alone.on("1", to: 1) { [weak bed] in
            bed?.stop(from: StopBed.a, msgIdHex: Self.msgIdHex)
        }
        bed.ask(from: StopBed.a, msgIdHex: Self.msgIdHex, chunks: [])
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { bed.alone.kinds(to: 1).count >= 3 },
                      "\(bed.alone.kinds(to: 1))")
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { !bed.wholeFileGoes(msgIdHex: Self.msgIdHex) },
                      "the whole file still goes")
        XCTAssertEqual(bed.alone.kinds(to: 1), ["begin", "0", "1"])

        // A request of the member is taken once in 4 s.
        bed.alone.forget()
        bed.advance(ms: 5_000)
        bed.ask(from: StopBed.a, msgIdHex: Self.msgIdHex, chunks: [])
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { bed.alone.kinds(to: 1).count >= 6 },
                      "\(bed.alone.kinds(to: 1))")
        XCTAssertEqual(bed.alone.kinds(to: 1), ["begin", "0", "1", "2", "3", "4"])
    }

    /// Another member's file this device holds goes to a member that asks for it alone (GRP-28 rule 7), so its send
    /// ends at its next packet once that member stops it, and a STOP of another member does not end it; served again
    /// when it asks, it goes from its BEGIN.
    func testAServeOfAnotherMembersFileEndsAtTheStopOfTheMemberItGoesTo() throws {
        let path = try written("lecture.pdf")
        let bed = StopBed()
        bed.alone.on("0", to: 1) { [weak bed] in
            bed?.stop(from: StopBed.b, msgIdHex: Self.theirIdHex)
        }
        bed.alone.on("1", to: 1) { [weak bed] in
            bed?.stop(from: StopBed.a, msgIdHex: Self.theirIdHex)
        }
        bed.serveTheirs(path, msgIdHex: Self.theirIdHex, size: Self.size)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { !bed.servesTheirs(Self.theirIdHex) },
                      "the serve did not end")
        XCTAssertEqual(bed.alone.kinds(to: 1), ["begin", "0", "1"])

        bed.alone.forget()
        bed.serveTheirs(path, msgIdHex: Self.theirIdHex, size: Self.size)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { !bed.servesTheirs(Self.theirIdHex) },
                      "the serve did not end")
        XCTAssertEqual(bed.alone.kinds(to: 1), ["begin", "0", "1", "2", "3", "4"])
    }

    /// Any member can name any file: a STOP of a file no send of ours sends is dropped, and a send of the file later
    /// goes to that member as to any.
    func testAStopOfAFileWithNoSendOfOursGoingIsNotKept() throws {
        let path = try written("talk.m4a")
        let bed = StopBed()
        bed.keys = [StopBed.a]
        bed.stop(from: StopBed.a, msgIdHex: Self.msgIdHex)
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        XCTAssertEqual(bed.toGroup, ["begin", "0", "1", "2", "3", "4"], "a STOP of no send of ours was kept")
    }

    /// A STOP is taken only as a packet to this device alone: one that comes to the whole group is dropped.
    func testAStopThatComesToTheWholeGroupIsDropped() throws {
        let path = try written("talk.m4a")
        let bed = StopBed()
        bed.onGroup("1") { [weak bed] in
            bed?.stopToGroup(from: StopBed.a, msgIdHex: Self.msgIdHex)
            bed?.stopToGroup(from: StopBed.b, msgIdHex: Self.msgIdHex)
        }
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        XCTAssertEqual(bed.toGroup, ["begin", "0", "1", "2", "3", "4"])
    }

    // MARK: - The receiver

    /// Cancel on a member's file that comes tells its sender, to it alone and once, with a STOP in the version of the
    /// file, 01 15 for one of v1; nothing goes to the group.
    func testCancelTellsTheSenderOnceInTheVersionOfItsFile() throws {
        let bed = try GroupFileTransferBed(name: "GroupFileStopToldTests")
        defer {
            bed.remove()
        }
        bed.record.members = [Self.sender: Self.senderPeer]
        let file = GroupFileTransferBed.File()
        let packets = file.packets()
        bed.feed([packets[0], packets[1]], peerId: Self.senderPeer, key: Self.sender)
        bed.transfer.stopIncomingFile(withGroupNumber: 0, msgIdHex: file.idHex, tellingAuthor: Self.sender,
                                      fileSize: UInt64(file.data.count))
        XCTAssertTrue(Self.within(5) { !Self.stops(bed).isEmpty }, "its sender was not told")
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        XCTAssertEqual(Self.stops(bed).map { $0.peer }, [Self.senderPeer])
        XCTAssertEqual(Self.stops(bed).map { $0.packet }, [GroupFileAloneLog.stop(of: file.id, version: 1)])
        XCTAssertFalse(bed.record.toGroup.contains { GroupFileAloneLog.kind(of: $0) == "stop" },
                       "a STOP went to the group")
    }

    /// A file over 200 MiB is stopped in version 2 (02 15) and one of 200 MiB in version 1, by the size of its row when
    /// nothing of it comes here (Decline on a row that waits for a tap).
    func testAFileOver200MiBIsStoppedInVersion2() throws {
        let bed = try GroupFileTransferBed(name: "GroupFileStopToldTests")
        defer {
            bed.remove()
        }
        bed.record.members = [Self.sender: Self.senderPeer]
        let large = Data(repeating: 0x7B, count: 32)
        let capped = Data(repeating: 0x7C, count: 32)
        bed.transfer.stopIncomingFile(withGroupNumber: 0, msgIdHex: GroupFileVectors.hex(large),
                                      tellingAuthor: Self.sender, fileSize: kOCTLargeFileV1GroupCapBytes + 1)
        bed.transfer.stopIncomingFile(withGroupNumber: 0, msgIdHex: GroupFileVectors.hex(capped),
                                      tellingAuthor: Self.sender, fileSize: kOCTLargeFileV1GroupCapBytes)
        XCTAssertTrue(Self.within(5) { Self.stops(bed).count >= 2 }, "its sender was not told")
        XCTAssertEqual(Self.stops(bed).map { $0.packet },
                       [GroupFileAloneLog.stop(of: large, version: 2), GroupFileAloneLog.stop(of: capped, version: 1)])
        XCTAssertEqual(Self.stops(bed).map { $0.peer }, [Self.senderPeer, Self.senderPeer])
    }

    /// A row of the history whose bytes come from a member that holds the file, not from its author (GRP-28): stopped
    /// here, its author and that member are told, each once.
    func testTheMemberItsBytesComeFromIsToldToo() throws {
        let bed = try GroupFileTransferBed(name: "GroupFileStopToldTests")
        defer {
            bed.remove()
        }
        let file = GroupFileTransferBed.File()
        bed.record.members = [Self.holder: Self.holderPeer, Self.sender: Self.senderPeer]
        bed.record.sourced = file.sourced(author: Self.sender)
        bed.transfer.sources.recordCame(inGroupNumber: 0, fileIdHex: file.idHex, authorKeyHex: Self.sender,
                                        senderKeyHex: Self.holder, holds: true, madeOrNamed: true,
                                        nowMs: OCTGroupFileSourcesNowMs())
        bed.fetch(file, author: Self.sender)
        XCTAssertTrue(Self.within(5) { !bed.record.asked.isEmpty }, "the member that holds the file was not asked")
        XCTAssertEqual(bed.record.asked, ["\(Self.holderPeer) 02 54 whole"])
        let packets = file.packets()
        bed.feed([packets[0], packets[1]], peerId: Self.holderPeer, key: Self.holder)
        bed.transfer.stopIncomingFile(withGroupNumber: 0, msgIdHex: file.idHex, tellingAuthor: Self.sender,
                                      fileSize: UInt64(file.data.count))
        XCTAssertTrue(Self.within(5) { Self.stops(bed).count >= 2 }, "\(Self.stops(bed).map { $0.peer })")
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        XCTAssertEqual(Self.stops(bed).map { $0.peer }, [Self.senderPeer, Self.holderPeer])
        XCTAssertEqual(Set(Self.stops(bed).map { $0.packet }), [GroupFileAloneLog.stop(of: file.id, version: 1)])
    }

    /// A sender not in the group as its file is stopped here is not told; its BEGIN of the file once it is back is
    /// answered with a STOP to it alone, once in 5 s for the file and that member: a sender keeps a STOP in memory
    /// only, so one that was away or started again sends the file again.
    func testASenderAwayIsNotToldAndItsNextBeginOfTheFileIsAnsweredOnceIn5S() throws {
        let bed = try GroupFileTransferBed(name: "GroupFileStopToldTests")
        defer {
            bed.remove()
        }
        let clock = GroupFileStopValue<UInt64>(1_000_000)
        bed.transfer.nowMsBlock = { clock.value }
        let stopped = GroupFileStopValue<Bool>(false)
        let file = GroupFileTransferBed.File()
        bed.transfer.incomingStoppedHereBlock = { _, senderKeyHex, msgIdHex in
            return stopped.value && senderKeyHex.caseInsensitiveCompare(Self.sender) == .orderedSame
                && msgIdHex.caseInsensitiveCompare(file.idHex) == .orderedSame
        }
        // As the app's rule: the BEGIN of a file stopped here takes nothing.
        bed.transfer.incomingTakesFileBlock = { _, _, _, _, _ in !stopped.value }
        let packets = file.packets()
        bed.feed([packets[0], packets[1]], peerId: Self.senderPeer, key: Self.sender)
        bed.transfer.stopIncomingFile(withGroupNumber: 0, msgIdHex: file.idHex, tellingAuthor: Self.sender,
                                      fileSize: UInt64(file.data.count))
        stopped.value = true
        XCTAssertFalse(Self.within(1) { !Self.stops(bed).isEmpty }, "a sender not in the group was told")

        bed.record.members = [Self.sender: Self.senderPeer]
        bed.feed([packets[0]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(5) { !Self.stops(bed).isEmpty }, "its BEGIN was not answered")
        clock.value += kOCTNgcFileStopsAnswerGapMs - 1
        bed.feed([packets[0]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertFalse(Self.within(1) { Self.stops(bed).count > 1 }, "its BEGIN was answered twice within 5 s")
        clock.value += 1
        bed.feed([packets[0]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(5) { Self.stops(bed).count > 1 }, "its BEGIN was not answered after 5 s")
        XCTAssertEqual(Self.stops(bed).map { $0.peer }, [Self.senderPeer, Self.senderPeer])
        XCTAssertEqual(Set(Self.stops(bed).map { $0.packet }), [GroupFileAloneLog.stop(of: file.id, version: 1)])
    }

    /// A file given up after a minute without a packet of its sender while they are in the group tells its sender, so
    /// that it sends the file here no more. Rounds of 10 ms here.
    func testAMinuteOfSilenceOfItsSenderGivesItUpAndTellsTheSender() throws {
        let bed = try GroupFileTransferBed(name: "GroupFileStopToldTests", nackIntervalMs: 10)
        defer {
            bed.remove()
        }
        bed.record.members = [Self.sender: Self.senderPeer]
        let file = GroupFileTransferBed.File()
        let packets = file.packets()
        bed.feed([packets[0], packets[1]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(10) { bed.record.told.contains("dropped") }, "the file was not given up")
        XCTAssertTrue(Self.within(5) { !Self.stops(bed).isEmpty }, "its sender was not told")
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        XCTAssertEqual(Self.stops(bed).map { $0.peer }, [Self.senderPeer])
        XCTAssertEqual(Self.stops(bed).map { $0.packet }, [GroupFileAloneLog.stop(of: file.id, version: 1)])
    }

    /// A file that waited for its sender and is given up for want of room once they are back tells its sender. Rounds
    /// of 20 ms here.
    func testAFileGivenUpForWantOfRoomWhenItsSenderIsBackTellsTheSender() throws {
        let bed = try GroupFileTransferBed(name: "GroupFileStopToldTests", nackIntervalMs: 20)
        defer {
            bed.remove()
        }
        let free = GroupFileStopValue<Int64>(1 << 40)
        bed.transfer.freeBytesBlock = { _ in free.value }
        let waits = GroupFileStopValue<Bool>(false)
        bed.transfer.incomingSenderAwayBlock = { _, _, _, away in
            if away {
                waits.value = true
            }
        }
        let file = GroupFileTransferBed.File()
        let packets = file.packets()
        bed.feed([packets[0], packets[1]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(5) { waits.value }, "the file did not wait for its sender")
        XCTAssertTrue(Self.stops(bed).isEmpty, "a sender not in the group was told")

        free.value = 0
        bed.record.members = [Self.sender: Self.senderPeer]
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("dropped") }, "the file was not given up")
        XCTAssertTrue(Self.within(5) { !Self.stops(bed).isEmpty }, "its sender was not told")
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        XCTAssertEqual(Self.stops(bed).map { $0.peer }, [Self.senderPeer])
    }

    // MARK: - Helpers

    /// A file of `bytes` bytes, five chunks unless given, not all zero.
    private func written(_ name: String, bytes: Int = GroupFileStopToldTests.size) throws -> String {
        let path = folder.appendingPathComponent(name).path
        try GroupFileTransferBed.content(count: bytes, multiplier: 41, offset: 7).write(to: URL(fileURLWithPath: path))
        return path
    }

    /// The STOPs the transfer of `bed` sent a member alone.
    private static func stops(_ bed: GroupFileTransferBed) -> [(peer: UInt32, packet: Data)] {
        return bed.record.alone.filter { GroupFileAloneLog.kind(of: $0.packet) == "stop" }
    }

    private static func within(_ seconds: TimeInterval, _ condition: () -> Bool) -> Bool {
        return GroupFileTransferBed.within(seconds: seconds, condition)
    }
}

/**
 KHANDAQ (MED-16): what a transfer of objcTox sends one member alone (sendPrivatePacketBlock), each packet by its kind
 ("begin", a chunk by its index, "stop"); and what runs as a packet of a kind goes to a member, the next time it does,
 on the queue that sends it. Any thread.
 */
final class GroupFileAloneLog {
    private let lock = NSLock()
    private var sent: [(peer: UInt32, packet: Data)] = []
    private var hooks: [String: () -> Void] = [:]

    /// The packets that went, each with its member.
    var all: [(peer: UInt32, packet: Data)] {
        return locked { sent }
    }

    /// The STOPs among them.
    var stops: [(peer: UInt32, packet: Data)] {
        return all.filter { GroupFileAloneLog.kind(of: $0.packet) == "stop" }
    }

    /// What went to `peer`, by kind, the STOPs left out.
    func kinds(to peer: UInt32) -> [String] {
        return all.filter { $0.peer == peer }.map { GroupFileAloneLog.kind(of: $0.packet) }.filter { $0 != "stop" }
    }

    /// What went is forgotten.
    func forget() {
        locked { sent = [] }
    }

    /// `hook` runs as a packet of `kind` goes to `peer`, the next time one does: once it is counted, before its send
    /// returns.
    func on(_ kind: String, to peer: UInt32, _ hook: @escaping () -> Void) {
        locked { hooks["\(peer) \(kind)"] = hook }
    }

    func add(_ packet: Data, to peer: UInt32) {
        let hook: (() -> Void)? = locked {
            sent.append((peer, packet))
            return hooks.removeValue(forKey: "\(peer) \(GroupFileAloneLog.kind(of: packet))")
        }
        hook?()
    }

    /// The kind of a packet of a group file: "single", "begin", a chunk by its index, "request", "stop"; another by
    /// its version and its id.
    static func kind(of packet: Data) -> String {
        let bytes = [UInt8](packet)
        guard bytes.count >= 8 else {
            return "?"
        }
        switch bytes[7] {
        case 0x11:
            return "single"
        case 0x12:
            return "begin"
        case 0x13:
            guard bytes.count >= 44 else {
                return "?"
            }
            return "\(bytes[40 ..< 44].reduce(UInt32(0)) { $0 << 8 | UInt32($1) })"
        case 0x14:
            return "request"
        case 0x15:
            return "stop"
        default:
            return String(format: "%02x %02x", bytes[6], bytes[7])
        }
    }

    /// The STOP of the file `fileId` in `version`, as the contract writes it (vectors stopPacket): the magic, the
    /// version, 0x15 and the id.
    static func stop(of fileId: Data, version: UInt8) -> Data {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, version, 0x15])
        packet.append(fileId)
        return packet
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer {
            lock.unlock()
        }
        return body()
    }
}

/// KHANDAQ (MED-16): a value a transfer reads on its queues and a test sets: a clock, a mark, the free bytes.
final class GroupFileStopValue<Value> {
    private let lock = NSLock()
    private var stored: Value

    init(_ value: Value) {
        stored = value
    }

    var value: Value {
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

/// A transfer of objcTox that sends files of ours to group 0, whose members are A, peer 1, and B, peer 2, both
/// confirmed and both members a packet to the group goes to (memberKeysToSendToBlock): what it sends the group, each
/// packet by its kind ("begin", a chunk by its index), and what it sends a member alone (GroupFileAloneLog); its clock,
/// which moves by its sleeps alone, or as the test moves it; and what a member says back as a packet goes, the next
/// time one of its kind does, on the queue that sends it.
private final class StopBed {
    static let a = String(repeating: "A1", count: 32)
    static let b = String(repeating: "B2", count: 32)

    private let lock = NSLock()
    private var clock: UInt64 = 1_000_000
    private var memberKeys: Set<String> = [StopBed.a, StopBed.b]
    private var groupLog: [String] = []
    private var groupHooks: [String: () -> Void] = [:]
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
        transfer.sendPrivatePacketBlock = { _, peer, packet, _ in
            alone.add(packet, to: peer)
            return true
        }
        transfer.peerIdForPublicKeyBlock = { _, key in StopBed.peer(of: key) }
        transfer.peerConfirmedBlock = { _, _ in true }
        transfer.memberKeysToSendToBlock = { [weak self] _ in self?.keys }
        self.transfer = transfer
    }

    /// The members a packet to the group goes to, by their keys.
    var keys: Set<String> {
        get { return locked { memberKeys } }
        set { locked { memberKeys = newValue } }
    }

    /// What went to the group.
    var toGroup: [String] {
        return locked { groupLog }
    }

    private var now: UInt64 {
        return locked { clock }
    }

    func advance(ms: UInt64) {
        locked { clock += ms }
    }

    /// What went to the group and to each member alone is forgotten.
    func forgetSent() {
        locked { groupLog = [] }
        alone.forget()
    }

    /// `hook` runs as a packet of `kind` goes to the group, the next time one does: once it is counted, before its
    /// send returns.
    func onGroup(_ kind: String, _ hook: @escaping () -> Void) {
        locked { groupHooks[kind] = hook }
    }

    /// A STOP of the file `msgIdHex` from the member `key`, to this device alone, as the app's callback of the packets
    /// to it alone hands it over.
    func stop(from key: String, msgIdHex: String) {
        transfer.handleIncomingStop(withGroupNumber: 0, peerId: StopBed.peer(of: key), peerPublicKeyHex: key,
                                    data: GroupFileAloneLog.stop(of: StopBed.id(msgIdHex), version: 1))
    }

    /// The same STOP to the whole group, as the app's callback of the packets to the group hands it over.
    func stopToGroup(from key: String, msgIdHex: String) {
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: StopBed.peer(of: key), peerPublicKeyHex: key,
                                      data: GroupFileAloneLog.stop(of: StopBed.id(msgIdHex), version: 1))
    }

    /// A REQUEST of v1 of the member `key` for the chunks `chunks` of the file `msgIdHex`; for the whole file with
    /// none.
    func ask(from key: String, msgIdHex: String, chunks: [UInt32]) {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x14])
        packet.append(StopBed.id(msgIdHex))
        packet.append(contentsOf: GroupFileVectors.bigEndian(UInt32(chunks.count)))
        for chunk in chunks {
            packet.append(contentsOf: GroupFileVectors.bigEndian(chunk))
        }
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: StopBed.peer(of: key), peerPublicKeyHex: key,
                                      data: packet)
    }

    /// Sends the file at `path`: its result, or nil when it did not end in 30 s.
    func send(_ path: String, msgIdHex: String) -> (success: Bool, code: Int)? {
        var result: (success: Bool, code: Int)?
        transfer.sendFile(atPath: path, groupNumber: 0, msgIdHex: msgIdHex, offered: nil,
                          progress: nil) { success, error in
            result = (success, (error as NSError?)?.code ?? 0)
        }
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 30) { result != nil }, "the send did not end")
        return result
    }

    /// Another member's file at `path` of `size` bytes to A alone, whole, as this device serves a member that holds it
    /// asks (GRP-28 rule 7).
    func serveTheirs(_ path: String, msgIdHex: String, size: Int) {
        transfer.serveTheirFile(atPath: path, groupNumber: 0, peerId: 1, msgIdHex: msgIdHex, fileSize: UInt64(size),
                                signedName: Data("lecture.pdf".utf8), created: 1_766_400_000, tail: Data(),
                                chunks: nil)
    }

    func servesTheirs(_ msgIdHex: String) -> Bool {
        return transfer.servesTheirFile(withMsgIdHex: msgIdHex, groupNumber: 0, toPeerId: 1)
    }

    /// Whether the whole of the file of ours `msgIdHex` goes to a member now.
    func wholeFileGoes(msgIdHex: String) -> Bool {
        guard let files = transfer.value(forKey: "sentChunkedFiles") as? NSDictionary else {
            return false
        }
        let found: NSObject? = StopBed.synchronized(files) { files[msgIdHex.lowercased()] as? NSObject }
        guard let file = found else {
            return false
        }
        return StopBed.synchronized(file) { (file.value(forKey: "wholeFileUnderWay") as? NSNumber)?.boolValue ?? false }
    }

    static func peer(of key: String) -> UInt32 {
        switch key.uppercased() {
        case a:
            return 1
        case b:
            return 2
        default:
            return 0
        }
    }

    /// The bytes of a file id in hex.
    static func id(_ hex: String) -> Data {
        let digits = Array(hex.utf8)
        return Data(stride(from: 0, to: digits.count - 1, by: 2).map {
            UInt8(String(decoding: digits[$0 ... $0 + 1], as: UTF8.self), radix: 16) ?? 0
        })
    }

    /// A packet to the group, by its kind, then what runs as one of its kind goes.
    private func wentToGroup(_ packet: Data) {
        let kind = GroupFileAloneLog.kind(of: packet)
        let hook: (() -> Void)? = locked {
            groupLog.append(kind)
            return groupHooks.removeValue(forKey: kind)
        }
        hook?()
    }

    /// `body` under the lock objcTox's @synchronized takes on `object`.
    private static func synchronized<T>(_ object: AnyObject, _ body: () -> T) -> T {
        _ = objc_sync_enter(object)
        defer {
            _ = objc_sync_exit(object)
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
