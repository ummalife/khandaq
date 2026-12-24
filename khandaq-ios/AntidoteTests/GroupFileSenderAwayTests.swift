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

/// A transfer that sends files of ours to group 0 alone: what it sends the group, by kind ("begin", a chunk by its
/// index, "single"); whether the group has a member to send to; and its clock, which moves by its sleeps alone. The
/// members may leave once a chunk went, be back after some time away, and a cancel may come while they are away.
private final class SendWaitBed {
    private let lock = NSLock()
    private var inGroup = true
    private var log: [String] = []
    private var nobodyLog: [String] = []
    private var clock: UInt64 = 1_000_000
    private var away: UInt64 = 0
    private var leaveAfterChunk: UInt32?
    private var backAfterMs: UInt64?
    private var cancelAfterMs: UInt64?
    private var cancelMsgIdHex = ""
    private var cancelAsked = false
    private(set) var transfer: OCTNgcGroupFileTransfer!

    init() {
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { [weak self] _, packet, _ in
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
        self.transfer = transfer
    }

    var members: Bool {
        get { return locked { inGroup } }
        set { locked { inGroup = newValue } }
    }

    private var now: UInt64 {
        return locked { clock }
    }

    /// What went to the group: BEGINs, chunks and files of one packet.
    var sent: [String] {
        return locked { log }
    }

    /// What of it went while its group had nobody.
    var sentToNobody: [String] {
        return locked { nobodyLog }
    }

    /// How long the transfer slept while its group had nobody.
    var awayMs: UInt64 {
        return locked { away }
    }

    func forgetSent() {
        locked {
            log = []
            nobodyLog = []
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

    /// A packet the transfer sent the group, by its kind, and among what went to nobody while its group had nobody; the
    /// members leave once the chunk named went (once).
    private func record(_ packet: Data) {
        guard packet.count >= 44 else {
            return
        }
        let bytes = [UInt8](packet)
        locked {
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
                return
            }
            log.append(what)
            if !inGroup {
                nobodyLog.append(what)
            }
            if let chunk = index, chunk == leaveAfterChunk {
                inGroup = false
                leaveAfterChunk = nil
            }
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
