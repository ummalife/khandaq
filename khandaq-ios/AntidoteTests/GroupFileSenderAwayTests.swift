// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member's file of chunks whose sender is not in the group keeps its
 part and waits for them: no request goes and no silence counts meanwhile, 24 hours at most and while the volume has
 room for what it misses; once they are back it asks at once for that, from its first missing chunk, and the rest
 completes it. A sender in the group that sends nothing ends it after 25 silent rounds as before, and a packet of theirs
 that came already is no silence. The transfer of objcTox as the app wires it (GroupFileTransferBed), with rounds of
 20 ms; the members in the group are the test's, and nobody is in it at first.
 */
final class GroupFileSenderAwayTests: XCTestCase {
    private static let sender = String(repeating: "5A", count: 32)
    private static let other = String(repeating: "B7", count: 32)
    private static let senderPeer: UInt32 = 9
    private static let otherPeer: UInt32 = 7
    /// Six chunks, the last of 99 bytes.
    private static let size = 5 * GroupFileTransferBed.chunkPayload + 99
    private static let data = GroupFileTransferBed.content(count: size, multiplier: 29, offset: 3)
    /// What the file misses with its first chunk here, and the room that needs: those bytes and 100 MB.
    private static let missing = Int64(size - GroupFileTransferBed.chunkPayload)
    private static let needed = missing + 100_000_000

    // MARK: - The wait and the return

    /// Its sender is not in the group: the file waits with its part, asks nothing and is not given up for 75 rounds,
    /// three times the silence that ends one whose sender is there. Once they are back it asks the group for the chunks
    /// it misses, from the first, and the rest completes it whole.
    func testAFileWhoseSenderLeftWaitsAndAsksFromItsFirstGapOnceTheyAreBack() throws {
        let (bed, _) = try Self.start()
        defer {
            bed.remove()
        }
        let file = Self.packets()
        bed.feed([file[0], file[1], file[2], file[4]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("waits 61") }, "\(bed.record.told)")
        let asked = Self.requests(bed).count
        XCTAssertFalse(Self.within(1.5) { bed.record.told.contains("dropped 61") },
                       "a file whose sender is away was given up")
        XCTAssertEqual(Self.requests(bed).count, asked, "a file whose sender is away asked for chunks")
        XCTAssertEqual(try Self.parts(of: bed).count, 1, "its part did not stay")

        bed.record.members = [Self.sender: Self.senderPeer]
        XCTAssertTrue(Self.within(5) { Self.requests(bed).count > asked }, "a file whose sender is back asked nothing")
        XCTAssertEqual(Self.request(asked, of: bed), [2, 4, 5], "not the chunks it misses, from the first")
        bed.feed([file[3], file[5], file[6]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(5) { !bed.record.arrived.isEmpty }, "the rest did not complete it")
        let arrived = try XCTUnwrap(bed.record.arrived.first)
        XCTAssertEqual(try Data(contentsOf: URL(fileURLWithPath: arrived.path)), Self.data)
        XCTAssertEqual(bed.record.told, ["waits 61", "waits no more 61"])
    }

    /// A chunk of its sender ends the wait at once, before the group lists them again, and the rest completes the file.
    /// Rounds of a second here, so no round finds its sender away again before the rest comes.
    func testAChunkOfItsSenderEndsTheWait() throws {
        let (bed, _) = try Self.start(nackIntervalMs: 1_000)
        defer {
            bed.remove()
        }
        let file = Self.packets()
        bed.feed([file[0], file[1]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(10) { bed.record.told.contains("waits 61") }, "\(bed.record.told)")

        bed.feed([file[2]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("waits no more 61") },
                      "a chunk of its sender did not end the wait: \(bed.record.told)")
        bed.feed(Array(file[3...]), peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(5) { !bed.record.arrived.isEmpty }, "the rest did not complete it")
        let arrived = try XCTUnwrap(bed.record.arrived.first)
        XCTAssertEqual(try Data(contentsOf: URL(fileURLWithPath: arrived.path)), Self.data)
        XCTAssertEqual(bed.record.told, ["waits 61", "waits no more 61"])
    }

    /// A sender in the group that sends nothing ends the file after 25 silent rounds, as before: it asks for what it
    /// misses meanwhile, never waits, and its part goes.
    func testAFileWhoseSenderStaysAndSendsNothingIsGivenUpAsBefore() throws {
        let (bed, _) = try Self.start()
        defer {
            bed.remove()
        }
        bed.record.members = [Self.sender: Self.senderPeer]
        let file = Self.packets()
        bed.feed([file[0], file[1]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("dropped 61") }, "\(bed.record.told)")
        XCTAssertEqual(bed.record.told, ["dropped 61"])
        XCTAssertFalse(Self.requests(bed).isEmpty, "it asked for nothing meanwhile")
        XCTAssertEqual(try Self.parts(of: bed).count, 0, "its part stayed")
    }

    /// A chunk here already that its sender sends again, as a send that waited for this member goes again from its
    /// start, is no silence; its BEGIN again is none either. Once they stop, 25 silent rounds end the file. Rounds of
    /// 50 ms here, so a slow main thread between two packets is no silence of 25 rounds.
    func testAPacketOfItsSenderThatCameAlreadyIsNoSilence() throws {
        let (bed, _) = try Self.start(nackIntervalMs: 50)
        defer {
            bed.remove()
        }
        bed.record.members = [Self.sender: Self.senderPeer]
        let file = Self.packets()
        bed.feed([file[0], file[1]], peerId: Self.senderPeer, key: Self.sender)
        for (again, name) in [(file[1], "its first chunk"), (file[0], "its BEGIN")] {
            let until = Date().addingTimeInterval(1.5)
            while Date() < until {
                bed.feed([again], peerId: Self.senderPeer, key: Self.sender)
                RunLoop.current.run(until: Date().addingTimeInterval(0.008))
            }
            XCTAssertEqual(bed.record.told, [], "a file whose sender sends \(name) again was given up")
        }
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("dropped 61") }, "a file whose sender stopped stayed")
    }

    /// The requests of a file are those of its window, 24 while no new chunk comes (the clock held still here): a file
    /// that spent them while its sender was there gets a window anew once its sender left and is back, and asks at
    /// once, in the round that finds them, then in each silent round after: 24 again, and 25 silent rounds end it as
    /// any file whose sender sends nothing.
    func testASenderBackFindsTheRequestsOfTheFileAnew() throws {
        let (bed, _) = try Self.start()
        defer {
            bed.remove()
        }
        bed.transfer.nowMsBlock = { 5_000 }
        bed.record.members = [Self.sender: Self.senderPeer]
        let file = Self.packets()
        bed.feed([file[0], file[1]], peerId: Self.senderPeer, key: Self.sender)
        // Its silent rounds ask until the 24 requests of its window are spent; its first chunk again, one it has, does
        // not start its window again. Its sender leaves before a 25th silent round, so this test does not see whether
        // such a chunk is silence: testAPacketOfItsSenderThatCameAlreadyIsNoSilence does.
        for spent in [10, 20, 24] {
            XCTAssertTrue(Self.within(5) { Self.requests(bed).count >= spent }, "\(Self.requests(bed).count) requests")
            bed.feed([file[1]], peerId: Self.senderPeer, key: Self.sender)
        }
        bed.record.members = [:]
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("waits 61") }, "\(bed.record.told)")
        XCTAssertEqual(Self.requests(bed).count, 24, "more requests than its window holds")

        bed.record.members = [Self.sender: Self.senderPeer]
        XCTAssertTrue(Self.within(5) { Self.requests(bed).count > 24 }, "a file whose sender is back did not ask")
        XCTAssertEqual(Self.request(24, of: bed), [1, 2, 3, 4, 5])
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("dropped 61") }, "\(bed.record.told)")
        XCTAssertEqual(Self.requests(bed).count, 48, "not 24 requests, the first at once, once its sender was back")
        XCTAssertEqual(bed.record.told, ["waits 61", "waits no more 61", "dropped 61"])
    }

    // MARK: - The bounds of the wait

    /// A file waits for its sender 24 hours at most, on the clock of the waits; then it is given up, its row told first
    /// that it waits no more, and its part goes.
    func testAFileWaitsForItsSender24HoursAtMost() throws {
        let (bed, _) = try Self.start()
        defer {
            bed.remove()
        }
        let clock = SenderAwayValue<UInt64>(1_000)
        bed.transfer.awayNowMsBlock = { clock.value }
        let file = Self.packets()
        bed.feed([file[0], file[1]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("waits 61") }, "\(bed.record.told)")

        clock.value += 24 * 3_600_000 - 1
        XCTAssertFalse(Self.within(0.5) { bed.record.told.contains("dropped 61") }, "given up before 24 hours")
        clock.value += 1
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("dropped 61") }, "not given up after 24 hours")
        XCTAssertEqual(bed.record.told, ["waits 61", "waits no more 61", "dropped 61"])
        XCTAssertEqual(try Self.parts(of: bed).count, 0, "its part stayed")
    }

    /// Without room for the bytes it misses and 100 MB when its sender leaves, a file is given up at once and says so
    /// with those bytes; it never waits.
    func testAFileWithoutRoomWhenItsSenderLeavesIsGivenUp() throws {
        let (bed, free) = try Self.start()
        defer {
            bed.remove()
        }
        free.value = Self.needed - 1
        let file = Self.packets()
        bed.feed([file[0], file[1]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("dropped 61") }, "\(bed.record.told)")
        XCTAssertEqual(bed.record.told, ["no room 61 lecture.bin \(Self.missing)", "dropped 61"])
        XCTAssertEqual(try Self.parts(of: bed).count, 0, "its part stayed")
    }

    /// With just that room a file waits; the room is looked at again each minute of the wait, and once it is gone the
    /// file is given up and says so.
    func testAFileWhoseRoomGoesWhileItWaitsIsGivenUp() throws {
        let (bed, free) = try Self.start()
        defer {
            bed.remove()
        }
        let clock = SenderAwayValue<UInt64>(1_000)
        bed.transfer.awayNowMsBlock = { clock.value }
        free.value = Self.needed
        let file = Self.packets()
        bed.feed([file[0], file[1]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("waits 61") }, "\(bed.record.told)")

        free.value = Self.needed - 1
        clock.value += 59_999
        XCTAssertFalse(Self.within(0.5) { bed.record.told.contains("dropped 61") },
                       "the room was looked at before a minute")
        clock.value += 1
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("dropped 61") }, "\(bed.record.told)")
        XCTAssertEqual(bed.record.told, ["waits 61", "no room 61 lecture.bin \(Self.missing)", "waits no more 61",
                                         "dropped 61"])
    }

    /// A file whose sender is back looks at the room before it asks: without it, it is given up and asks nothing.
    func testAFileWithoutRoomWhenItsSenderIsBackIsGivenUp() throws {
        let (bed, free) = try Self.start()
        defer {
            bed.remove()
        }
        let file = Self.packets()
        bed.feed([file[0], file[1]], peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("waits 61") }, "\(bed.record.told)")

        free.value = 0
        bed.record.members = [Self.sender: Self.senderPeer]
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("dropped 61") }, "\(bed.record.told)")
        XCTAssertEqual(bed.record.told, ["waits 61", "no room 61 lecture.bin \(Self.missing)", "waits no more 61",
                                         "dropped 61"])
        XCTAssertTrue(Self.requests(bed).isEmpty, "a file without room asked for chunks")
    }

    /// A file that waits for its sender is not a dead one: a new file that finds every file idle for two minutes sweeps
    /// the other, whose sender is in the group, and not it; it goes on once its sender is back. Rounds of 200 ms here,
    /// so the other is not given up for its silence meanwhile.
    func testAFileThatWaitsForItsSenderIsNotSweptForANewOne() throws {
        let (bed, _) = try Self.start(nackIntervalMs: 200)
        defer {
            bed.remove()
        }
        bed.record.members = [Self.other: Self.otherPeer]
        let file = Self.packets()
        bed.feed([file[0], file[1]], peerId: Self.senderPeer, key: Self.sender)
        bed.feed(Array(Self.packets(id: 0x71)[0 ... 1]), peerId: Self.otherPeer, key: Self.other)
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("waits 61") }, "\(bed.record.told)")

        try Self.age(bed, seconds: 120)
        bed.feed([Self.packets(id: 0x72)[0]], peerId: Self.otherPeer, key: Self.other)
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("dropped 71") }, "\(bed.record.told)")
        XCTAssertEqual(bed.record.told, ["waits 61", "dropped 71"])

        bed.record.members = [Self.sender: Self.senderPeer, Self.other: Self.otherPeer]
        XCTAssertTrue(Self.within(5) { bed.record.told.contains("waits no more 61") }, "\(bed.record.told)")
        bed.feed(Array(file[2...]), peerId: Self.senderPeer, key: Self.sender)
        XCTAssertTrue(Self.within(5) { !bed.record.arrived.isEmpty }, "the file that waited did not come")
        let arrived = try XCTUnwrap(bed.record.arrived.first)
        XCTAssertEqual(try Data(contentsOf: URL(fileURLWithPath: arrived.path)), Self.data)
        XCTAssertFalse(bed.record.told.contains("dropped 61"))
    }

    // MARK: - The app

    /// The entry of a member's file whose sender is not in the group waits for the connection with its bar and Cancel,
    /// as ours whose members all left does (GroupFileSendWaitsForMemberTests); one not marked is under way.
    func testTheEntryOfAFileWhoseSenderLeftWaitsForTheConnection() {
        XCTAssertEqual(ChatGenericFileCellModel.groupLoadingState(cutByConnection: true), .waitingConnection)
        XCTAssertEqual(ChatGenericFileCellModel.groupLoadingState(cutByConnection: false), .loading)
    }

    /// The app hears a member's file given up for want of room, to say the room it needs over the screen.
    func testTheAppHearsAFileGivenUpForWantOfRoom() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("sender-away-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        defer {
            try? FileManager.default.removeItem(at: directory)
        }
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let database = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: database, encryptionKey: nil))
        let groups = OCTSubmanagerGroupsMock()
        let automation = AutomationCoordinator(submanagerObjects: OCTSubmanagerObjectsMock(realm: realmManager.realm),
                                               submanagerFiles: OCTSubmanagerFilesMock(), submanagerGroups: groups)
        XCTAssertNotNil(groups.groupFileNoRoom, "the app does not hear a file given up for want of room")
        withExtendedLifetime(automation) {}
    }

    // MARK: - Helpers

    /// A transfer with rounds of `nackIntervalMs` and a terabyte free, the room it reads, and what it tells by the
    /// first byte of the file's id: "waits 61", "waits no more 61", "no room 61 lecture.bin 147907", "dropped 61".
    private static func start(nackIntervalMs: UInt64 = 20) throws -> (GroupFileTransferBed, SenderAwayValue<Int64>) {
        let bed = try GroupFileTransferBed(name: "GroupFileSenderAwayTests", nackIntervalMs: nackIntervalMs)
        let record = bed.record
        let free = SenderAwayValue<Int64>(1 << 40)
        bed.transfer.freeBytesBlock = { _ in free.value }
        bed.transfer.incomingSenderAwayBlock = { _, _, msgIdHex, away in
            record.tell((away ? "waits " : "waits no more ") + short(msgIdHex))
        }
        bed.transfer.incomingNoRoomBlock = { _, _, msgIdHex, fileName, missingBytes in
            record.tell("no room \(short(msgIdHex)) \(fileName) \(missingBytes)")
        }
        bed.transfer.incomingDroppedBlock = { _, _, msgIdHex in record.tell("dropped " + short(msgIdHex)) }
        return (bed, free)
    }

    private static func short(_ msgIdHex: String) -> String {
        return String(msgIdHex.prefix(2)).lowercased()
    }

    /// The BEGIN of the file whose id is `id` 32 times, named lecture.bin, then its six chunks.
    private static func packets(id: UInt8 = 0x61) -> [Data] {
        return GroupFileTransferBed.packets(fileId: Data(repeating: id, count: 32), name: Data("lecture.bin".utf8),
                                            data: data, created: 1_766_400_000, tail: Data())
    }

    /// The requests the transfer sent the group, each by the chunks it lists ([] for the whole file).
    private static func requests(_ bed: GroupFileTransferBed) -> [[UInt32]] {
        func number(_ bytes: ArraySlice<UInt8>) -> UInt32 {
            return bytes.reduce(UInt32(0)) { $0 << 8 | UInt32($1) }
        }
        return bed.record.toGroup.compactMap { packet -> [UInt32]? in
            let bytes = [UInt8](packet)
            guard bytes.count >= 44, bytes[7] == 0x14 else {
                return nil
            }
            let count = Int(number(bytes[40 ..< 44]))
            guard bytes.count >= 44 + 4 * count else {
                return nil
            }
            return (0 ..< count).map { number(bytes[44 + 4 * $0 ..< 48 + 4 * $0]) }
        }
    }

    /// The request `index` the transfer of `bed` sent the group, nil while it sent fewer.
    private static func request(_ index: Int, of bed: GroupFileTransferBed) -> [UInt32]? {
        let sent = requests(bed)
        return index < sent.count ? sent[index] : nil
    }

    /// The parts of the files that come, in the folder of `bed`.
    private static func parts(of bed: GroupFileTransferBed) throws -> [String] {
        return try FileManager.default.contentsOfDirectory(atPath: bed.directory.path).filter { $0.hasSuffix(".part") }
    }

    /// Every file the transfer of `bed` keeps, as if none had moved for `seconds`.
    private static func age(_ bed: GroupFileTransferBed, seconds: TimeInterval) throws {
        let assemblies = try XCTUnwrap(bed.transfer.value(forKey: "assemblies") as? NSDictionary, "no files")
        let files = locked(assemblies) { assemblies.allValues }
        for case let file as NSObject in files {
            locked(file) { file.setValue(Date.timeIntervalSinceReferenceDate - seconds, forKey: "lastActivityTime") }
        }
    }

    /// `body` under the lock objcTox's @synchronized takes on `object`.
    private static func locked<T>(_ object: AnyObject, _ body: () -> T) -> T {
        _ = objc_sync_enter(object)
        defer {
            _ = objc_sync_exit(object)
        }
        return body()
    }

    private static func within(_ seconds: TimeInterval, _ condition: () -> Bool) -> Bool {
        return GroupFileTransferBed.within(seconds: seconds, condition)
    }
}

/**
 KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a file of ours goes to a group with a member only. Once its group has
 had nobody to send to for 5 s (memberToSendToBlock: a member toxcore confirmed but this device, our node online) it
 stops before its next packet and ends for want of a member; sent again in this run, it goes on from the chunk it
 reached, after its BEGIN, as Android's waitForMember. A member a moment away does not stop it, and a cancel ends its
 wait. Before, it went on to nobody to its end and was marked sent. The clock of the transfer moves by its own sleeps
 here, so its 5 s pass at once.
 */
final class GroupFileSendWaitsForMemberTests: XCTestCase {
    /// Five chunks, the last of 100 bytes.
    private static let size = 4 * GroupFileTransferBed.chunkPayload + 100
    private static let msgIdHex = String(repeating: "6d", count: 32)
    /// The codes of OCTNgcGroupFileTransferErrorDomain: cancelled, and no member to send to.
    private static let cancelled = 4
    private static let noMember = 5
    private var folder: URL!

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("send-waits-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDown() {
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    /// Its members all leave once its third chunk went: the fourth waits 5 s for one and the file ends for want of a
    /// member, the rest of it sent to nobody. Sent again once a member is there, its BEGIN goes and then its fourth
    /// chunk, not its first.
    func testAFileOfOursStopsWithNoMemberAndGoesOnFromTheChunkItReached() throws {
        let path = try written("talk.m4a")
        let bed = SendWaitBed()
        bed.leave(afterChunk: 2)
        let first = bed.send(path, msgIdHex: Self.msgIdHex)
        XCTAssertEqual(first?.success, false)
        XCTAssertEqual(first?.code, Self.noMember, "it did not end for want of a member")
        XCTAssertEqual(bed.sent, ["begin", "0", "1", "2"], "a chunk went to nobody")
        XCTAssertGreaterThanOrEqual(bed.awayMs, 5_000, "it stopped before its group had nobody for 5 s")

        bed.members = true
        bed.forgetSent()
        let again = bed.send(path, msgIdHex: Self.msgIdHex)
        XCTAssertEqual(again?.success, true)
        XCTAssertEqual(bed.sent, ["begin", "3", "4"], "it did not go on from the chunk it reached")
    }

    /// Its group had nobody from the start: not even its BEGIN goes, and sent again it goes whole.
    func testAFileOfOursToAGroupWithNobodySendsNothingUntilAMemberIsThere() throws {
        let path = try written("notes.pdf")
        let bed = SendWaitBed()
        bed.members = false
        let first = bed.send(path, msgIdHex: Self.msgIdHex)
        XCTAssertEqual(first?.code, Self.noMember)
        XCTAssertEqual(bed.sent, [], "a packet went to nobody")

        bed.members = true
        let again = bed.send(path, msgIdHex: Self.msgIdHex)
        XCTAssertEqual(again?.success, true)
        XCTAssertEqual(bed.sent, ["begin", "0", "1", "2", "3", "4"])
    }

    /// A file of one packet waits as one of chunks does, and goes whole once a member is there.
    func testAFileOfOnePacketOfOursWaitsForAMemberToo() throws {
        let path = try written("note.txt", bytes: 900)
        let bed = SendWaitBed()
        bed.members = false
        let first = bed.send(path, msgIdHex: Self.msgIdHex)
        XCTAssertEqual(first?.code, Self.noMember)
        XCTAssertEqual(bed.sent, [])

        bed.members = true
        let again = bed.send(path, msgIdHex: Self.msgIdHex)
        XCTAssertEqual(again?.success, true)
        XCTAssertEqual(bed.sent, ["single"])
    }

    /// Its members are away for 2 s after its second chunk, as when a peer count is read between two of toxcore's
    /// updates or a link drops for a second: the file waits that long and goes on, each chunk once.
    func testAMemberAMomentAwayDoesNotStopAFileOfOurs() throws {
        let path = try written("talk.m4a")
        let bed = SendWaitBed()
        bed.leave(afterChunk: 1, backAfterMs: 2_000)
        let result = bed.send(path, msgIdHex: Self.msgIdHex)
        XCTAssertEqual(result?.success, true)
        XCTAssertEqual(bed.sent, ["begin", "0", "1", "2", "3", "4"])
        XCTAssertEqual(bed.sentToNobody, [], "a chunk went while its members were away")
        XCTAssertGreaterThanOrEqual(bed.awayMs, 2_000)
        XCTAssertLessThan(bed.awayMs, 5_000, "it waited as long as for a group with nobody")
    }

    /// Cancelled while it waits for a member, the file ends cancelled, not for want of a member.
    func testAFileOfOursCancelledWhileItWaitsForAMemberEndsCancelled() throws {
        let path = try written("talk.m4a")
        let bed = SendWaitBed()
        bed.leave(afterChunk: 1, cancelAfterMs: 1_000, msgIdHex: Self.msgIdHex)
        let result = bed.send(path, msgIdHex: Self.msgIdHex)
        XCTAssertEqual(result?.success, false)
        XCTAssertEqual(result?.code, Self.cancelled)
        XCTAssertEqual(bed.sent, ["begin", "0", "1"])
    }

    /// Another file sent under the same id after a stop goes from its start: only the file that stopped goes on.
    func testAnotherFileUnderTheSameIdGoesFromItsStart() throws {
        let path = try written("talk.m4a")
        let other = try written("other.m4a", multiplier: 7)
        let bed = SendWaitBed()
        bed.leave(afterChunk: 2)
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.code, Self.noMember)

        bed.members = true
        bed.forgetSent()
        XCTAssertEqual(bed.send(other, msgIdHex: Self.msgIdHex)?.success, true)
        XCTAssertEqual(bed.sent, ["begin", "0", "1", "2", "3", "4"])
    }

    /// A file of `bytes` bytes, five chunks unless given, not all zero.
    private func written(_ name: String, bytes: Int = GroupFileSendWaitsForMemberTests.size,
                         multiplier: Int = 31) throws -> String {
        let path = folder.appendingPathComponent(name).path
        try GroupFileTransferBed.content(count: bytes, multiplier: multiplier, offset: 2)
            .write(to: URL(fileURLWithPath: path))
        return path
    }
}

/**
 KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the send of a file of ours in chunks keeps its place for a restart of
 the app: its last chunk sent, once every 32 chunks, once that chunk went (keepOwnSendPlaceBlock), and never for a file
 cancelled. A send of a file this run has not sent goes on after the place an earlier run kept (keptOwnSendPlaceBlock),
 after its BEGIN, and a member asks for what it missed, as Android's place of a send since #2380; a member that asked
 for chunks of it first changes nothing of that. A place that names no chunk of the file is not taken, and in a run
 that sent the file its own place counts. It went from its first chunk after every restart. The transfer on the bed of
 the sends that wait for a member (SendWaitBed), whose clock moves by its own sleeps; a new bed is a new run. KHANDAQ
 (GRP-28, rule 7, 29.12.2026): the chunks a member asked for before the send that its send takes go by what rule 7 says
 of what goes to that member, as before it.
 */
final class GroupFileSendAfterRestartTests: XCTestCase {
    /// Seventy chunks, the last of 100 bytes.
    private static let size = 69 * GroupFileTransferBed.chunkPayload + 100
    private static let msgIdHex = String(repeating: "7e", count: 32)
    /// The codes of OCTNgcGroupFileTransferErrorDomain: cancelled, and no member to send to.
    private static let cancelled = 4
    private static let noMember = 5
    private var folder: URL!

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("send-restart-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDown() {
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    /// A file of 70 chunks keeps its place after its chunks 31 and 63, each once it went, under its id in lower case,
    /// and asks once, with that id, for the place an earlier run kept.
    func testAFileOfOursKeepsItsPlaceOnceEvery32ChunksOnceTheChunkWent() throws {
        let path = try written("film.mp4")
        let bed = SendWaitBed()
        guard bed.keepsPlaces() else {
            return
        }
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex.uppercased())?.success, true)
        XCTAssertEqual(bed.placesKept, [31, 63])
        XCTAssertEqual(bed.sentAtPlaces, ["31", "63"], "a place was kept before its chunk went")
        XCTAssertEqual(bed.placeIds, [Self.msgIdHex, Self.msgIdHex])
        XCTAssertEqual(bed.placesAsked, [Self.msgIdHex])
    }

    /// Its app stopped after the place at chunk 31 and started again: its send goes on after that place, its BEGIN and
    /// then its chunks 32 to 69, and keeps its next place at 63. It went from its first chunk.
    func testAFileOfOursGoesOnAfterThePlaceAnEarlierRunKept() throws {
        let path = try written("film.mp4")
        let bed = SendWaitBed()
        guard bed.keepsPlaces(kept: 31) else {
            return
        }
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        XCTAssertEqual(bed.sent, ["begin"] + (32 ..< 70).map { "\($0)" })
        XCTAssertEqual(bed.placesKept, [63])
    }

    /// The place an earlier run kept is its last chunk: its BEGIN alone goes again, and the file went.
    func testAPlaceAtItsLastChunkSendsItsBeginAlone() throws {
        let path = try written("film.mp4")
        let bed = SendWaitBed()
        guard bed.keepsPlaces(kept: 69) else {
            return
        }
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        XCTAssertEqual(bed.sent, ["begin"])
        XCTAssertEqual(bed.placesKept, [])
    }

    /// A place that names no chunk of the file, one past its last or far past it, or none, is not taken: the file goes
    /// from its start.
    func testAPlaceThatNamesNoChunkOfTheFileIsNotTaken() throws {
        let path = try written("film.mp4")
        for kept in [70, 1_000_000, -1] {
            let bed = SendWaitBed()
            guard bed.keepsPlaces(kept: kept) else {
                return
            }
            XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
            XCTAssertEqual(bed.sent, ["begin"] + (0 ..< 70).map { "\($0)" }, "the place kept at \(kept) was taken")
        }
    }

    /// In a run that sent the file its own place counts, not the one an earlier run kept: its members all leave once
    /// its chunk 39 went, and sent again once one is there it goes on from its chunk 40, not after the place at 31.
    func testInARunThatSentTheFileItsOwnPlaceCounts() throws {
        let path = try written("film.mp4")
        let bed = SendWaitBed()
        guard bed.keepsPlaces(kept: 31) else {
            return
        }
        bed.leave(afterChunk: 39)
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.code, Self.noMember)
        XCTAssertEqual(bed.sent, ["begin"] + (32 ... 39).map { "\($0)" })

        bed.members = true
        bed.forgetSent()
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        XCTAssertEqual(bed.sent, ["begin"] + (40 ..< 70).map { "\($0)" }, "the place of the earlier run counted")
    }

    /// Cancelled as its chunk 63 goes, the file keeps no place there: the place at 31 alone was kept, and it ends
    /// cancelled.
    func testAFileCancelledAsItsChunk63GoesKeepsNoPlaceThere() throws {
        let path = try written("film.mp4")
        let bed = SendWaitBed()
        guard bed.keepsPlaces() else {
            return
        }
        bed.cancel(whenChunkGoes: 63, msgIdHex: Self.msgIdHex)
        let result = bed.send(path, msgIdHex: Self.msgIdHex)
        XCTAssertEqual(result?.success, false)
        XCTAssertEqual(result?.code, Self.cancelled)
        XCTAssertEqual(bed.sent.last, "63")
        XCTAssertEqual(bed.placesKept, [31], "a place was kept for a file cancelled")
    }

    /// A file of 31 chunks keeps no place, and one of 32 keeps its place at its last chunk.
    func testAFileOfFewerThan32ChunksKeepsNoPlace() throws {
        let short = try written("short.mp4", bytes: 30 * GroupFileTransferBed.chunkPayload + 100)
        let bed = SendWaitBed()
        guard bed.keepsPlaces() else {
            return
        }
        XCTAssertEqual(bed.send(short, msgIdHex: Self.msgIdHex)?.success, true)
        XCTAssertEqual(bed.sent.count, 32, "\(bed.sent)")
        XCTAssertEqual(bed.placesKept, [])

        let longer = try written("longer.mp4", bytes: 31 * GroupFileTransferBed.chunkPayload + 100)
        let next = SendWaitBed()
        guard next.keepsPlaces() else {
            return
        }
        XCTAssertEqual(next.send(longer, msgIdHex: String(repeating: "7f", count: 32))?.success, true)
        XCTAssertEqual(next.placesKept, [31])
    }

    /// A member asked for a chunk of it after the start, before its send: the transfer kept the file again for the
    /// requests of members, and the send still goes on after the place an earlier run kept. With a member's request
    /// first it went from its first chunk.
    func testAFileAMemberAskedForBeforeItsSendStillGoesOnAfterThePlace() throws {
        let path = try written("film.mp4")
        let bed = SendWaitBed()
        guard bed.keepsPlaces(kept: 31) else {
            return
        }
        bed.transfer.sentFileLookupBlock = { _, _, reply in reply(path) }
        bed.transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 4,
                                          peerPublicKeyHex: String(repeating: "D4", count: 32),
                                          data: Self.request(msgIdHex: Self.msgIdHex, chunks: [5]))
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { bed.sent == ["5"] }, "the member got \(bed.sent)")
        XCTAssertEqual(bed.sentAlone, ["4:5"], "the chunk did not go to the member alone")

        bed.forgetSent()
        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        XCTAssertEqual(bed.sent, ["begin"] + (32 ..< 70).map { "\($0)" })
    }

    /// A member asked for chunks of it after the start, and its send began while they went: those before the place go
    /// once, by the resend of the send, and those after it once, with the send. The resend of the file kept again for
    /// the member went on beside the send, and each chunk of it still to go went twice.
    func testTheChunksAMemberAskedForGoOnceWhenTheSendOfTheirFileBegins() throws {
        let path = try written("film.mp4")
        let bed = SendWaitBed()
        guard bed.keepsPlaces(kept: 31) else {
            return
        }
        bed.holdFirstChunkUntilBegin()
        bed.transfer.sentFileLookupBlock = { _, _, reply in reply(path) }
        bed.transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 4,
                                          peerPublicKeyHex: String(repeating: "D4", count: 32),
                                          data: Self.request(msgIdHex: Self.msgIdHex, chunks: [5, 6, 40, 41]))
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { bed.chunkHeld }, "the member's chunks did not go")

        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        let expected = (["begin", "5", "6"] + (32 ..< 70).map { "\($0)" }).sorted()
        _ = GroupFileTransferBed.within(seconds: 5) { bed.sent.count >= expected.count }
        // What else would go, goes meanwhile.
        RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        XCTAssertEqual(bed.sent.sorted(), expected, "a chunk went twice or not at all")
        XCTAssertEqual(bed.sentAlone.sorted(), ["4:5", "4:6"], "the chunks did not go to the member alone")
    }

    /// Two members asked for chunks of it after the start, and its send began while they went: those before the place
    /// go once, each to the member that asked for it, alone; those after it go once, with the send.
    func testTheChunksTwoMembersAskedForGoEachToItsMemberWhenTheSendOfTheirFileBegins() throws {
        let path = try written("film.mp4")
        let bed = SendWaitBed()
        guard bed.keepsPlaces(kept: 31) else {
            return
        }
        bed.holdFirstChunkUntilBegin()
        bed.transfer.sentFileLookupBlock = { _, _, reply in reply(path) }
        bed.transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 4,
                                          peerPublicKeyHex: String(repeating: "D4", count: 32),
                                          data: Self.request(msgIdHex: Self.msgIdHex, chunks: [5, 40]))
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { bed.chunkHeld }, "the member's chunks did not go")
        bed.transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 5,
                                          peerPublicKeyHex: String(repeating: "E5", count: 32),
                                          data: Self.request(msgIdHex: Self.msgIdHex, chunks: [6, 7, 41]))
        // The request of the second member is taken before the send begins.
        let requests = try XCTUnwrap(bed.transfer.value(forKey: "sendQueue") as? DispatchQueue, "no sendQueue")
        requests.sync {}

        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        let expected = (["begin", "5", "6", "7"] + (32 ..< 70).map { "\($0)" }).sorted()
        _ = GroupFileTransferBed.within(seconds: 5) { bed.sent.count >= expected.count }
        // What else would go, goes meanwhile.
        RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        XCTAssertEqual(bed.sent.sorted(), expected, "a chunk went twice or not at all")
        XCTAssertEqual(bed.sentAlone.sorted(), ["4:5", "5:6", "5:7"], "a chunk went to a member that did not ask")
    }

    /// A member asked for chunks of it after the start, and rule 7 no longer let the file go to that member once the
    /// first of them went: as its send begins, those its send takes from the file kept again go by that rule too, and
    /// none more goes to the member; those after the place go once, with the send.
    func testTheChunksAMemberAskedForThatTheSendOfTheirFileTakesGoByTheRuleOfThatMember() throws {
        let path = try written("film.mp4")
        let bed = SendWaitBed()
        let rule = OwnSendTestRule(admitting: [])
        rule.deciding = false
        guard bed.keepsPlaces(kept: 31), bed.goesBy(rule) else {
            return
        }
        bed.holdFirstChunkUntilBegin()
        bed.transfer.sentFileLookupBlock = { _, _, reply in reply(path) }
        bed.transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 4,
                                          peerPublicKeyHex: String(repeating: "D4", count: 32),
                                          data: Self.request(msgIdHex: Self.msgIdHex, chunks: [5, 6, 40, 41]))
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { bed.chunkHeld }, "the member's chunks did not go")
        rule.deciding = true

        XCTAssertEqual(bed.send(path, msgIdHex: Self.msgIdHex)?.success, true)
        let expected = (["begin", "5"] + (32 ..< 70).map { "\($0)" }).sorted()
        _ = GroupFileTransferBed.within(seconds: 5) { bed.sent.count >= expected.count }
        // What else would go, goes meanwhile.
        RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        XCTAssertEqual(bed.sentAlone, ["4:5"], "a chunk went to the member once rule 7 no longer let the file go to it")
        XCTAssertEqual(bed.sent.sorted(), expected, "a chunk went twice or not at all")
    }

    /// The file kept again for a member's request is another file under the same id than the one sent: the resend of
    /// the one kept again keeps its chunks, and the send goes on after the place with its own.
    func testTheChunksAMemberAskedForOfAnotherFileUnderTheSameIdStayWithIt() throws {
        let keptAgain = try written("film.mp4")
        let other = try written("other.mp4")
        let bed = SendWaitBed()
        guard bed.keepsPlaces(kept: 31) else {
            return
        }
        bed.holdFirstChunkUntilBegin()
        bed.transfer.sentFileLookupBlock = { _, _, reply in reply(keptAgain) }
        bed.transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 4,
                                          peerPublicKeyHex: String(repeating: "D4", count: 32),
                                          data: Self.request(msgIdHex: Self.msgIdHex, chunks: [5, 6, 40, 41]))
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { bed.chunkHeld }, "the member's chunks did not go")

        XCTAssertEqual(bed.send(other, msgIdHex: Self.msgIdHex)?.success, true)
        let expected = (["begin", "5", "6", "40", "41"] + (32 ..< 70).map { "\($0)" }).sorted()
        _ = GroupFileTransferBed.within(seconds: 5) { bed.sent.count >= expected.count }
        // What else would go, goes meanwhile.
        RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        XCTAssertEqual(bed.sent.sorted(), expected, "the send took the chunks of another file")
        XCTAssertEqual(bed.sentAlone.sorted(), ["4:40", "4:41", "4:5", "4:6"],
                       "the chunks did not go to the member alone")
    }

    /// The place is kept under "kqngcresume_", then the group's id and the file's in lower case with "|" between them,
    /// as Android keeps it in g_opts; there is none without either. A kept value is a chunk when it is digits alone.
    func testThePlaceIsKeptUnderTheGroupAndTheFileAsAndroidKeepsIt() throws {
        // A core without these would stop the app the tests run in: such a one fails here instead.
        for name in ["ownSendPlaceKeyForGroupChatIdHex:msgIdHex:", "ownSendPlaceKeyPrefix", "ownSendPlaceChunkOfValue:"]
            where class_getClassMethod(OCTNgcGroupFileTransfer.self, NSSelectorFromString(name)) == nil {
            XCTFail("the transfer has no \(name)")
            return
        }
        XCTAssertEqual(OCTNgcGroupFileTransfer.ownSendPlaceKeyPrefix(), "kqngcresume_")
        XCTAssertEqual(OCTNgcGroupFileTransfer.ownSendPlaceKey(groupChatIdHex: "5E0A", msgIdHex: "7B1C"),
                       "kqngcresume_5e0a|7b1c")
        XCTAssertNil(OCTNgcGroupFileTransfer.ownSendPlaceKey(groupChatIdHex: "", msgIdHex: "7B1C"))
        XCTAssertNil(OCTNgcGroupFileTransfer.ownSendPlaceKey(groupChatIdHex: "5E0A", msgIdHex: nil))
        for (value, chunk) in [("31", 31), ("0", 0), ("5817", 5817), ("123456789", 123_456_789)] {
            XCTAssertEqual(OCTNgcGroupFileTransfer.ownSendPlaceChunk(value: value), chunk, value)
        }
        for value in [nil, "", "-1", "+31", " 31", "31 ", "3 1", "31.0", "0x1f", "1234567890", "\u{0663}\u{0661}"] {
            XCTAssertEqual(OCTNgcGroupFileTransfer.ownSendPlaceChunk(value: value), -1, value ?? "nil")
        }
    }

    /// A file of `bytes` bytes, seventy chunks unless given, not all zero.
    private func written(_ name: String, bytes: Int = GroupFileSendAfterRestartTests.size) throws -> String {
        let path = folder.appendingPathComponent(name).path
        try GroupFileTransferBed.content(count: bytes, multiplier: 37, offset: 5).write(to: URL(fileURLWithPath: path))
        return path
    }

    /// A member's request, in v1, for the chunks `chunks` of the file `msgIdHex`.
    private static func request(msgIdHex: String, chunks: [UInt32]) -> Data {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x14])
        var index = msgIdHex.startIndex
        while index < msgIdHex.endIndex {
            let next = msgIdHex.index(index, offsetBy: 2)
            packet.append(UInt8(msgIdHex[index ..< next], radix: 16) ?? 0)
            index = next
        }
        packet.append(contentsOf: GroupFileVectors.bigEndian(UInt32(chunks.count)))
        for chunk in chunks {
            packet.append(contentsOf: GroupFileVectors.bigEndian(chunk))
        }
        return packet
    }
}

/// A transfer that sends files of ours to group 0 alone: what it sends the group, by kind ("begin", a chunk by its
/// index, "single"); whether the group has a member to send to; and its clock, which moves by its sleeps alone. The
/// members may leave once a chunk went, be back after some time away, and a cancel may come while they are away or as a
/// chunk goes. KHANDAQ (MED-16): the places of its sends kept for a restart, and the place an earlier run kept; the
/// first chunk may wait until a BEGIN went; what it sends a member alone (the chunks a member asks for), among what it
/// sends and apart.
private final class SendWaitBed {
    private let lock = NSLock()
    private var inGroup = true
    private var log: [String] = []
    private var aloneLog: [String] = []
    private var nobodyLog: [String] = []
    private var clock: UInt64 = 1_000_000
    private var away: UInt64 = 0
    private var leaveAfterChunk: UInt32?
    private var backAfterMs: UInt64?
    private var cancelAfterMs: UInt64?
    private var cancelMsgIdHex = ""
    private var cancelAsked = false
    private var cancelAtChunk: UInt32?
    private var cancelAtChunkMsgIdHex = ""
    private var keptPlace = -1
    private var places: [(chunk: UInt, msgIdHex: String, lastSent: String)] = []
    private var asked: [String] = []
    private var holdArmed = false
    private var held = false
    private let beginWent = DispatchSemaphore(value: 0)
    private(set) var transfer: OCTNgcGroupFileTransfer!

    init() {
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { [weak self] _, packet, _ in
                self?.holdIfAsked(packet)
                self?.record(packet)
                return true
            },
            incomingFilesDirectory: { _ in NSTemporaryDirectory() },
            incomingBegin: nil,
            incomingComplete: { _, _, _, _, _, _, _, _, _ in },
            transferProgressBlock: nil)
        transfer.nowMsBlock = { [weak self] in self?.now ?? 0 }
        transfer.sleepMsBlock = { [weak self] ms in self?.slept(ms) }
        transfer.memberToSendToBlock = { [weak self] _ in self?.members ?? false }
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the chunks a member asks for go to it alone.
        transfer.sendPrivatePacketBlock = { [weak self] _, peer, packet, _ in
            self?.holdIfAsked(packet)
            self?.record(packet, alone: peer)
            return true
        }
        self.transfer = transfer
    }

    var members: Bool {
        get { return locked { inGroup } }
        set { locked { inGroup = newValue } }
    }

    private var now: UInt64 {
        return locked { clock }
    }

    /// What went: BEGINs, chunks and files of one packet, to the group or to a member alone.
    var sent: [String] {
        return locked { log }
    }

    /// What of it went to a member alone, each as its peer id, ":" and its kind.
    var sentAlone: [String] {
        return locked { aloneLog }
    }

    /// What of it went while its group had nobody.
    var sentToNobody: [String] {
        return locked { nobodyLog }
    }

    /// How long the transfer slept while its group had nobody.
    var awayMs: UInt64 {
        return locked { away }
    }

    /// The places kept for a restart (keepOwnSendPlaceBlock), by their last chunk sent; what had gone last when each
    /// was kept; and the ids each was kept for.
    var placesKept: [UInt] {
        return locked { places.map { $0.chunk } }
    }

    var sentAtPlaces: [String] {
        return locked { places.map { $0.lastSent } }
    }

    var placeIds: [String] {
        return locked { places.map { $0.msgIdHex } }
    }

    /// The ids the transfer asked a place an earlier run kept for (keptOwnSendPlaceBlock).
    var placesAsked: [String] {
        return locked { asked }
    }

    /// What went and the places kept are forgotten.
    func forgetSent() {
        locked {
            log = []
            aloneLog = []
            nobodyLog = []
            places = []
            asked = []
        }
    }

    /// The transfer keeps the places of its sends here, and an earlier run kept the chunk `kept` for each file (-1 for
    /// none); false, the test failed, for a transfer that keeps no place.
    @discardableResult
    func keepsPlaces(kept: Int = -1) -> Bool {
        // A core without these would stop the app the tests run in: such a one fails here instead.
        for setter in ["setKeepOwnSendPlaceBlock:", "setKeptOwnSendPlaceBlock:"]
            where !transfer.responds(to: NSSelectorFromString(setter)) {
            XCTFail("the transfer has no \(setter)")
            return false
        }
        locked {
            keptPlace = kept
        }
        transfer.keepOwnSendPlaceBlock = { [weak self] _, msgIdHex, lastChunk in
            self?.keep(lastChunk, msgIdHex: msgIdHex)
        }
        transfer.keptOwnSendPlaceBlock = { [weak self] _, msgIdHex in
            return self?.place(asked: msgIdHex) ?? -1
        }
        return true
    }

    /// What goes to a member that asked for a file of ours alone goes by `rule` (memberSendRuleBlock, GRP-28, rule 7,
    /// 29.12.2026); false, the test failed, for a transfer that takes no such rule.
    @discardableResult
    func goesBy(_ rule: OCTNgcOwnSendRule) -> Bool {
        // A core without it would stop the app the tests run in: such a one fails here instead.
        guard transfer.responds(to: NSSelectorFromString("setMemberSendRuleBlock:")) else {
            XCTFail("the transfer has no setMemberSendRuleBlock:")
            return false
        }
        let ruleOf: SendWaitMemberRule = { _, _, _ in rule }
        transfer.setValue(unsafeBitCast(ruleOf, to: AnyObject.self), forKey: "memberSendRuleBlock")
        return true
    }

    /// The first chunk the transfer sends from now waits until a BEGIN went, 10 s at most; chunkHeld once it waits.
    func holdFirstChunkUntilBegin() {
        locked {
            holdArmed = true
        }
    }

    var chunkHeld: Bool {
        return locked { held }
    }

    /// A cancel of `msgIdHex` as its chunk `index` goes, the next time it does.
    func cancel(whenChunkGoes index: UInt32, msgIdHex: String) {
        locked {
            cancelAtChunk = index
            cancelAtChunkMsgIdHex = msgIdHex
        }
    }

    /// The members leave once chunk `index` goes, the next time it does; back after `backAfterMs` away if given; a
    /// cancel of `msgIdHex` after `cancelAfterMs` away if given.
    func leave(afterChunk index: UInt32, backAfterMs: UInt64? = nil, cancelAfterMs: UInt64? = nil,
               msgIdHex: String = "") {
        locked {
            leaveAfterChunk = index
            self.backAfterMs = backAfterMs
            self.cancelAfterMs = cancelAfterMs
            cancelMsgIdHex = msgIdHex
        }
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

    /// A packet the transfer sent the group, or the member `peer` alone, by its kind, and among what went to nobody
    /// while its group had nobody; the members leave once the chunk named went (once), and a cancel named for a chunk
    /// comes as it goes (once).
    private func record(_ packet: Data, alone peer: UInt32? = nil) {
        guard packet.count >= 44 else {
            return
        }
        let bytes = [UInt8](packet)
        let cancel: String? = locked {
            var kind: String?
            var index: UInt32?
            switch (bytes[6], bytes[7]) {
                case (0x01, 0x11):
                    kind = "single"
                case (0x01, 0x12):
                    kind = "begin"
                case (0x01, 0x13):
                    let chunk = bytes[40 ..< 44].reduce(UInt32(0)) { $0 << 8 | UInt32($1) }
                    kind = "\(chunk)"
                    index = chunk
                default:
                    break
            }
            guard let what = kind else {
                return nil
            }
            log.append(what)
            if let peer = peer {
                aloneLog.append("\(peer):\(what)")
            }
            if what == "begin" {
                beginWent.signal()
            }
            if !inGroup {
                nobodyLog.append(what)
            }
            if let chunk = index, chunk == leaveAfterChunk {
                inGroup = false
                leaveAfterChunk = nil
            }
            guard let chunk = index, chunk == cancelAtChunk else {
                return nil
            }
            cancelAtChunk = nil
            return cancelAtChunkMsgIdHex
        }
        if let cancel = cancel {
            transfer.cancelSend(forMsgIdHex: cancel)
        }
    }

    /// The packet waits until a BEGIN went when it is the chunk holdFirstChunkUntilBegin named.
    private func holdIfAsked(_ packet: Data) {
        guard packet.count >= 8 else {
            return
        }
        let chunk = packet[packet.startIndex + 7] == 0x13
        let waits: Bool = locked {
            guard holdArmed, chunk else {
                return false
            }
            holdArmed = false
            held = true
            return true
        }
        if waits {
            _ = beginWent.wait(timeout: .now() + 10)
        }
    }

    /// A place the transfer kept, with what had gone last.
    private func keep(_ lastChunk: UInt, msgIdHex: String) {
        locked {
            places.append((lastChunk, msgIdHex, log.last ?? ""))
        }
    }

    /// The place an earlier run kept for `msgIdHex`.
    private func place(asked msgIdHex: String) -> Int {
        return locked {
            asked.append(msgIdHex)
            return keptPlace
        }
    }

    private func slept(_ ms: UInt64) {
        let cancel: String? = locked {
            clock += ms
            guard !inGroup else {
                return nil
            }
            away += ms
            if let back = backAfterMs, away >= back {
                inGroup = true
            }
            if let after = cancelAfterMs, away >= after, !cancelAsked {
                cancelAsked = true
                return cancelMsgIdHex
            }
            return nil
        }
        if let cancel = cancel {
            transfer.cancelSend(forMsgIdHex: cancel)
        }
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer {
            lock.unlock()
        }
        return body()
    }
}

/// What rule 7 says of a send of the file of ours `msgIdHex` in the group `groupNumber` to the one member of
/// `memberKey` that asked for it (memberSendRuleBlock, GRP-28, 29.12.2026).
private typealias SendWaitMemberRule = @convention(block) (UInt32, NSString, NSString) -> OCTNgcOwnSendRule?

/// A value the transfer reads on its queues and the test sets: the free bytes, the clock of the waits.
private final class SenderAwayValue<Value> {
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
