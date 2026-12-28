// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a request for a file here is answered, and each packet of a send of
 it goes, only while the number of the group still names the group of the file, as toxcore says at that moment; a
 packet to one member alone, only while its peer id still names that member, and a request that waits for its file to
 be found keeps the key of the member that asked. A file of ours kept under a number its group no longer has is found
 again under the number the group has now, for a member that asks there. A send of ours whose group is not at its
 number ends as one with no member, and waits for one; one called off meanwhile ends as called off. As Leave or
 Delete stops the files of a group, none of them goes and none is looked up; each takes its mark off on every way
 out: the group left, toxcore refusing the leave, or the chat gone or moved meanwhile.

 On the groups submanager of objcTox with a profile of the test's own (GroupTestBed) and a stand-in for toxcore
 (ChatIdTox) whose chat ids, keys, count of members and leave the test sets. Before, a file of ours went on under the
 number it was kept by, to whichever member its peer id named, and a member that asked under the number the group has
 now got nothing.
 */
final class GroupFileChatIdTests: XCTestCase {
    /// The member that asks, peer 1 of the group.
    private static let memberKey = String(repeating: "B4", count: 32)
    /// The key of a member that holds peer id 1 later.
    private static let otherKey = String(repeating: "C5", count: 32)
    /// A chat id toxcore gives for the number of the group later.
    private static let otherChatId = String(repeating: "D6", count: 32)
    private static let hour: TimeInterval = 60 * 60
    /// The bytes of a chunk of v1 (kOCTNgcChunkPayloadMax).
    private static let chunkPayload = 37_000 - 48
    /// The errors of the transfer (kOCTNgcGroupFileTransferErrorDomain) and their codes: cancelled, and no member to
    /// send to.
    private static let errorDomain = "OCTNgcGroupFileTransferErrorDomain"
    private static let cancelled = 4
    private static let noMember = 5

    private var bed: GroupTestBed?
    private var tox: ChatIdTox?
    private var source: ChatIdDataSource?
    private var impl: OCTSubmanagerGroupsImpl?
    private var pace: ChatIdPace?

    override func tearDown() {
        pace?.open()
        pace = nil
        impl = nil
        source = nil
        tox = nil
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    // MARK: - The number of the group

    /// toxcore gives the ids of a group and of its members in either case: a member that asks for the whole of a file
    /// of ours gets all of it, each id read in the case other than the one before. Not red before: nothing was read.
    func testARequestIsAnsweredWhateverTheCaseToxcoreGivesTheIdsIn() throws {
        let (bed, tox, _, transfer) = try start()
        let path = try ourFile(0xC1, chunks: 4)
        let lookups = lookUp(path, on: transfer)
        tox.flipsCase = true

        askWhole(0xC1, under: bed.group, on: transfer)

        XCTAssertTrue(Self.within(seconds: 10) { tox.chunks(of: 0xC1) == 4 }, "the file did not go to the member")
        XCTAssertEqual(lookups.value, 1)
    }

    /// A file of ours that went to the group, kept for the members that ask for it: once its number no longer names
    /// the group of the file (the chat id toxcore gives for it is not the file's), a request under it gets nothing,
    /// and the file stays kept, not looked up. Before, it went to the member that asked.
    func testARequestUnderANumberThatNoLongerNamesTheGroupOfTheFileGetsNothing() throws {
        let (bed, tox, _, transfer) = try start()
        let path = try ourFile(0xC2, chunks: 4)
        XCTAssertEqual(send(path, 0xC2, under: bed.group, on: transfer)?.sent, true, "the file did not go")
        let lookups = lookUp(path, on: transfer)
        tox.name(bed.group, Self.otherChatId)

        askWhole(0xC2, under: bed.group, on: transfer)

        try drain()
        XCTAssertEqual(tox.chunks(of: 0xC2), 0, "the file went to the member")
        XCTAssertEqual(lookups.value, 0, "the file was looked up")
        XCTAssertEqual(keptNumber(0xC2, on: transfer), bed.group, "the file is no longer kept")
    }

    /// A file of ours that went to the group under its number then: once the group is at another number, its old one
    /// naming none, a member that asks under the new number gets all of it there, the file found again, and nothing of
    /// it goes under the old one. Before, it went under the old number, and nothing under the new one.
    func testOnceTheGroupIsAtAnotherNumberAFileOfOursGoesThereAndNothingUnderTheOldOne() throws {
        let (bed, tox, _, transfer) = try start()
        let path = try ourFile(0xC3, chunks: 4)
        XCTAssertEqual(send(path, 0xC3, under: bed.group, on: transfer)?.sent, true, "the file did not go")
        let lookups = lookUp(path, on: transfer)
        let moved = bed.group + 1
        tox.name(bed.group, nil)
        tox.name(moved, try XCTUnwrap(bed.chat.groupChatIdHex))

        askWhole(0xC3, under: moved, on: transfer)

        XCTAssertTrue(Self.within(seconds: 10) { tox.chunks(of: 0xC3, inGroup: moved) == 4 },
                      "the file did not go under the number the group has now")
        try drain()
        XCTAssertEqual(tox.chunks(of: 0xC3, inGroup: bed.group), 0, "a chunk went under the old number")
        XCTAssertEqual(lookups.value, 1, "the file was not found again")
        XCTAssertEqual(keptNumber(0xC3, on: transfer), moved)
    }

    /// The whole of a file of ours to the member that asked for it, held by the pace once its chunks began: once its
    /// number names no group, it stops at its next packet. Before, it went to its end.
    func testTheWholeOfAFileStopsAtItsNextPacketOnceItsNumberNamesNoGroup() throws {
        let (bed, tox, _, transfer) = try start()
        let path = try ourFile(0xC4, chunks: 10)
        _ = lookUp(path, on: transfer)
        let pace = heldPace(of: transfer)

        askWhole(0xC4, under: bed.group, on: transfer)
        XCTAssertTrue(Self.within(seconds: 10) { pace.sleeping.value }, "the file did not reach the pace")
        let before = tox.chunks(of: 0xC4)
        tox.name(bed.group, nil)
        pace.open()

        try drain()
        XCTAssertEqual(tox.chunks(of: 0xC4), before, "a chunk went once its number named no group")
    }

    /// The chunks a member asked for again go to that member alone at the pace: once their number names no group, the
    /// resend stops at its next packet, and nothing of what was asked is left to go. Before, it went on to its end.
    /// The chunks went to the group then.
    func testAResendOfChunksStopsAtItsNextPacketOnceItsNumberNamesNoGroup() throws {
        let (bed, tox, _, transfer) = try start()
        let path = try ourFile(0xC5, chunks: 10)
        _ = lookUp(path, on: transfer)
        let pace = heldPace(of: transfer)

        ask(Array(0 ..< 10), of: 0xC5, under: bed.group, on: transfer)
        XCTAssertTrue(Self.within(seconds: 10) { pace.sleeping.value }, "the resend did not reach the pace")
        let before = tox.chunks(of: 0xC5)
        XCTAssertGreaterThan(before, 0, "no chunk went to the member that asked")
        tox.name(bed.group, nil)
        pace.open()

        try drain()
        XCTAssertEqual(tox.chunks(of: 0xC5), before, "a chunk went once its number named no group")
        XCTAssertEqual(tox.groupChunks(of: 0xC5), 0, "a chunk went to the group")
        let file = try XCTUnwrap(keptFile(0xC5, on: transfer), "the file is not kept")
        // What each member asked for (memberResends): a file kept without it fails here, not at an unknown key.
        let resends = file.responds(to: NSSelectorFromString("memberResends"))
            ? file.value(forKey: "memberResends") as? NSDictionary : nil
        XCTAssertEqual(resends?.count, 0, "chunks are left to go")
        XCTAssertEqual(file.value(forKey: "resendUnderWay") as? Bool, false, "the resend did not end")
    }

    /// A member's file here whole, served to the member that asked this device for it, held by the pace: once its
    /// number names no group, the serve stops at its next packet and ends. Before, it went to its end.
    func testAServeOfAMembersFileStopsAtItsNextPacketOnceItsNumberNamesNoGroup() throws {
        let (bed, tox, _, transfer) = try start()
        let path = try ourFile(0xC6, chunks: 10)
        let pace = heldPace(of: transfer)

        transfer.serveTheirFile(atPath: path, groupNumber: bed.group, peerId: 1, msgIdHex: Self.id(0xC6),
                                fileSize: UInt64(Self.size(ofChunks: 10)), signedName: Data(), created: 0,
                                tail: Data(), chunks: IndexSet(integersIn: 0 ..< 10))
        XCTAssertTrue(Self.within(seconds: 10) { pace.sleeping.value }, "the serve did not reach the pace")
        let before = tox.chunks(of: 0xC6)
        tox.name(bed.group, nil)
        pace.open()

        try drain()
        XCTAssertEqual(tox.chunks(of: 0xC6), before, "a chunk went once its number named no group")
        XCTAssertFalse(transfer.servesTheirFile(withMsgIdHex: Self.id(0xC6), groupNumber: bed.group, toPeerId: 1),
                       "the serve did not end")
    }

    /// A send of ours to the group under a number that names no group ends as one with no member, nothing of it sent
    /// and nothing of it kept under that number: the app queues it for a member, and it goes under the number its
    /// group has then. Before, it went.
    func testASendOfOursWhoseGroupIsNotAtItsNumberEndsAsOneWithNoMember() throws {
        let (bed, tox, _, transfer) = try start()
        let path = try ourFile(0xC7, chunks: 4)
        tox.name(bed.group, nil)

        let ended = send(path, 0xC7, under: bed.group, on: transfer)

        XCTAssertEqual(ended?.sent, false, "the file went")
        XCTAssertEqual(ended?.error?.domain, Self.errorDomain)
        XCTAssertEqual(ended?.error?.code, Self.noMember, "it did not end as one with no member")
        XCTAssertEqual(tox.groupPackets(of: 0xC7), 0, "a packet of the file went")
        XCTAssertNil(keptFile(0xC7, on: transfer), "the file is kept under a number that names no group")
    }

    /// A send of ours to the group, held by the pace once its chunks began: once its number names no group, it stops at
    /// its next packet and ends as one with no member, so the app queues it for one. Before, it went to its end.
    func testASendOfOursStopsAtItsNextPacketOnceItsNumberNamesNoGroup() throws {
        let (bed, tox, _, transfer) = try start()
        let path = try ourFile(0xC9, chunks: 10)
        let pace = heldPace(of: transfer)
        var ended: (sent: Bool, error: NSError?)?
        transfer.sendFile(atPath: path, groupNumber: bed.group, msgIdHex: Self.id(0xC9), offered: nil,
                          progress: nil) { sent, error in
            ended = (sent, error.map { $0 as NSError })
        }
        XCTAssertTrue(Self.within(seconds: 10) { pace.sleeping.value }, "the send did not reach the pace")
        let before = tox.groupChunks(of: 0xC9)
        tox.name(bed.group, nil)
        pace.open()

        XCTAssertTrue(Self.within(seconds: 20) { ended != nil }, "the send did not end")
        XCTAssertEqual(ended?.sent, false, "the file went whole")
        XCTAssertEqual(ended?.error?.domain, Self.errorDomain)
        XCTAssertEqual(ended?.error?.code, Self.noMember, "it did not end as one with no member")
        XCTAssertEqual(tox.groupChunks(of: 0xC9), before, "a chunk went once its number named no group")
    }

    /// A send of ours called off as a packet of it is let go by the pace, its number naming no group from then on: it
    /// ends as called off, not as one with no member, so the app does not queue it again. Not red before: nothing was
    /// read.
    func testASendOfOursCalledOffEndsAsCalledOffThoughItsNumberNamesNoGroup() throws {
        let (bed, tox, _, transfer) = try start()
        let path = try ourFile(0xC8, chunks: 6)
        let pace = try freePace(of: transfer)
        let id = Self.id(0xC8)
        let group = bed.group
        tox.on("begin") { [weak transfer, weak tox] in
            pace.onNextLookFromUpload {
                transfer?.cancelSend(forMsgIdHex: id)
                tox?.name(group, nil)
            }
        }

        let ended = send(path, 0xC8, under: bed.group, on: transfer)

        XCTAssertEqual(ended?.sent, false, "the file went whole")
        XCTAssertEqual(ended?.error?.domain, Self.errorDomain)
        XCTAssertEqual(ended?.error?.code, Self.cancelled, "it did not end as called off")
    }

    /// The whole of a file of ours to the member that asked for it, held by the pace: once its peer id names another
    /// member, it stops at its next packet. Before, it went to its end, to that member.
    func testTheWholeOfAFileStopsAtItsNextPacketOnceItsPeerIdNamesAnotherMember() throws {
        let (bed, tox, _, transfer) = try start()
        let path = try ourFile(0xCA, chunks: 10)
        _ = lookUp(path, on: transfer)
        let pace = heldPace(of: transfer)

        askWhole(0xCA, under: bed.group, on: transfer)
        XCTAssertTrue(Self.within(seconds: 10) { pace.sleeping.value }, "the file did not reach the pace")
        let before = tox.chunks(of: 0xCA)
        tox.name(peer: 1, key: Self.otherKey)
        pace.open()

        try drain()
        XCTAssertEqual(tox.chunks(of: 0xCA), before, "a chunk went once its peer id named another member")
    }

    /// A file of ours looked up for a member that asked under the number of the group is kept for the group that number
    /// named as it was looked up: kept once the number no longer names it, it goes to nobody under that number; a
    /// member that asks under the number the group has now gets all of it there. Before, it went under the old number.
    func testAFileFoundForARequestIsKeptForTheGroupItsNumberNamedAsItWasFound() throws {
        let (bed, tox, _, transfer) = try start()
        let path = try ourFile(0xCB, chunks: 4)
        let chatId = try XCTUnwrap(bed.chat.groupChatIdHex)
        let group = bed.group
        let lookups = GroupFileStopValue(0)
        transfer.sentFileLookupBlock = { _, _, reply in
            lookups.value += 1
            if lookups.value == 1 {
                // The number no longer names the group as the file is found.
                tox.name(group, Self.otherChatId)
            }
            reply(path)
        }

        askWhole(0xCB, under: bed.group, on: transfer)
        XCTAssertTrue(Self.within(seconds: 5) { lookups.value == 1 }, "the file was not looked up")
        try drain()
        XCTAssertEqual(tox.chunks(of: 0xCB), 0, "the file went under a number that no longer names its group")

        let moved = bed.group + 1
        tox.name(moved, chatId)
        askWhole(0xCB, under: moved, on: transfer)

        XCTAssertTrue(Self.within(seconds: 10) { tox.chunks(of: 0xCB, inGroup: moved) == 4 },
                      "the file did not go under the number the group has now")
        XCTAssertEqual(lookups.value, 2)
    }

    /// A member that asks for a file of ours the transfer does not keep is the one it goes to once it is found: the
    /// request keeps the key of the member that asked while it waits, so the file goes to that member or nowhere. One
    /// whose peer id names another member by then gets none of it. Before, the member was read again once the file was
    /// found, and the file went to the member its peer id named then.
    func testARequestThatWaitsForItsFileKeepsTheKeyOfTheMemberThatAsked() throws {
        let (bed, tox, _, transfer) = try start()
        let path = try ourFile(0xD6, chunks: 4)
        let lookups = GroupFileStopValue(0)
        transfer.sentFileLookupBlock = { _, _, reply in
            lookups.value += 1
            // Another member is at peer id 1 as the file is found.
            tox.name(peer: 1, key: Self.otherKey)
            reply(path)
        }

        askWhole(0xD6, under: bed.group, on: transfer)
        XCTAssertTrue(Self.within(seconds: 5) { lookups.value == 1 }, "the file was not looked up")
        try drain()
        XCTAssertEqual(tox.chunks(of: 0xD6), 0, "the file went to a member that did not ask for it")
    }

    /// A request for a file of ours the transfer does not keep, read once its peer id names no member, waits for the
    /// file with no key: once the file is found none of it goes, though its peer id names a member by then. Before,
    /// the member was read again once the file was found, and the file went to the member its peer id named then.
    func testARequestThatWaitsForItsFileWithNoMemberSendsItNowhere() throws {
        let (bed, tox, _, transfer) = try start()
        let path = try ourFile(0xD7, chunks: 4)
        tox.name(peer: 1, key: nil)
        let lookups = GroupFileStopValue(0)
        transfer.sentFileLookupBlock = { _, _, reply in
            lookups.value += 1
            // A member is at peer id 1 as the file is found.
            tox.name(peer: 1, key: Self.otherKey)
            reply(path)
        }

        askWhole(0xD7, under: bed.group, on: transfer)
        XCTAssertTrue(Self.within(seconds: 5) { lookups.value == 1 }, "the file was not looked up")
        try drain()
        XCTAssertEqual(tox.chunks(of: 0xD7), 0, "the file went to a member that did not ask for it")
    }

    /// The groups submanager tells its transfer the group a number names now and the member a peer id names there, as
    /// toxcore has them, and no group for a number whose leave waits for its notice.
    func testTheGroupsSubmanagerTellsTheTransferTheGroupANumberNamesAndTheMemberAPeerIdNames() throws {
        let (bed, _, _, transfer) = try start()
        let impl = try XCTUnwrap(self.impl)
        guard transfer.responds(to: NSSelectorFromString("groupChatIdHexBlock")),
              let block = transfer.value(forKey: "groupChatIdHexBlock") else {
            return XCTFail("the submanager tells the transfer nothing of the group a number names")
        }
        let chatIdAt = unsafeBitCast(block as AnyObject, to: ChatIdAt.self)
        let chatId = try XCTUnwrap(bed.chat.groupChatIdHex)

        var key: NSString?
        let named = chatIdAt(bed.group, 1, &key)
        XCTAssertEqual((named as String?)?.uppercased(), chatId.uppercased(), "not the group the number names")
        XCTAssertEqual((key as String?)?.uppercased(), Self.memberKey, "not the member the peer id names")
        XCTAssertEqual((chatIdAt(bed.group, 0, nil) as String?)?.uppercased(), chatId.uppercased())

        let entry = try XCTUnwrap(impl.pendingGroupLeaves.recordLeave(ofGroupNumber: bed.group, chatIdHex: chatId,
                                                                       partMessage: nil, at: 0))
        defer {
            impl.pendingGroupLeaves.removeEntry(entry)
        }
        key = nil
        XCTAssertNil(chatIdAt(bed.group, 1, &key), "a group whose leave waits is named")
        XCTAssertNil(key)
    }

    // MARK: - Leave and Delete

    /// As Leave stops the files of the group, a member's request for a file of ours that comes then gets nothing, and
    /// the file is not looked up; the STOP goes before the notice of the leave, and the mark of the Leave goes once the
    /// group is left. Before, the file was looked up and sent.
    func testAsLeaveStopsTheFilesAMemberAskingForAFileOfOursGetsNothing() throws {
        let (bed, tox, groups, transfer) = try start()
        try memberFile(Self.id(0xCC), age: Self.hour)
        let path = try ourFile(0xCD, chunks: 4)
        let lookups = lookUp(path, on: transfer)
        let held = DispatchSemaphore(value: 0)
        try stopQueue().async {
            _ = held.wait(timeout: .now() + 3)
        }
        askWhole(0xCD, under: bed.group, on: transfer)

        XCTAssertTrue(AirGroupLeave.perform(.keep, chat: bed.chat, groups: groups))
        held.signal()

        XCTAssertTrue(Self.within(seconds: 4) { tox.said.contains("notice") }, "the group was not left")
        try drain()
        XCTAssertEqual(lookups.value, 0, "the file was looked up")
        XCTAssertEqual(tox.chunks(of: 0xCD), 0, "the file went to the member")
        XCTAssertEqual(tox.said, ["1 stop", "notice"])
        XCTAssertEqual(try marks(), 0, "the mark of the Leave stayed")
    }

    /// As Delete stops the files of the group, a member's request for a file of ours that comes then gets nothing, and
    /// the file is not looked up; the STOP goes before the notice of the leave, the chat goes, and so does the mark of
    /// the Delete. Before, the file was looked up and sent.
    func testAsDeleteStopsTheFilesAMemberAskingForAFileOfOursGetsNothing() throws {
        let (bed, tox, groups, transfer) = try start()
        try memberFile(Self.id(0xCE), age: Self.hour)
        let path = try ourFile(0xCF, chunks: 4)
        let lookups = lookUp(path, on: transfer)
        let held = DispatchSemaphore(value: 0)
        try stopQueue().async {
            _ = held.wait(timeout: .now() + 3)
        }
        askWhole(0xCF, under: bed.group, on: transfer)

        groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: true)
        held.signal()

        XCTAssertTrue(Self.within(seconds: 4) { bed.chat.isInvalidated }, "the chat did not go")
        try drain()
        XCTAssertEqual(lookups.value, 0, "the file was looked up")
        XCTAssertEqual(tox.chunks(of: 0xCF), 0, "the file went to the member")
        XCTAssertEqual(tox.said, ["1 stop", "notice"])
        XCTAssertEqual(try marks(), 0, "the mark of the Delete stayed")
    }

    /// A Leave whose leave toxcore refuses, once its STOP went: its mark goes, a member that asks for a file of ours is
    /// answered, and a second Leave goes to toxcore again. Not red before: the mark went before the leave.
    func testALeaveToxcoreRefusesTakesItsMarkOffAndTheFilesGoAgain() throws {
        let (bed, tox, groups, transfer) = try start()
        tox.peerCount = 1
        tox.refusesLeave = true
        try memberFile(Self.id(0xD1), age: Self.hour)
        let path = try ourFile(0xD2, chunks: 4)
        _ = lookUp(path, on: transfer)

        XCTAssertNoThrow(try groups.leaveGroupKeepingHistoryStoppingFiles(in: bed.chat))
        XCTAssertTrue(Self.within(seconds: 4) { tox.leaves == 1 }, "toxcore was not asked to leave")
        try drain()
        XCTAssertEqual(try marks(), 0, "the mark of the Leave stayed")
        XCTAssertFalse(groups.isGroupLeft(for: bed.chat), "the group was taken for left")

        askWhole(0xD2, under: bed.group, on: transfer)
        XCTAssertTrue(Self.within(seconds: 10) { tox.chunks(of: 0xD2) == 4 }, "the file did not go to the member")

        XCTAssertThrowsError(try groups.leaveGroupKeepingHistoryStoppingFiles(in: bed.chat))
        XCTAssertEqual(tox.leaves, 2, "the second Leave did not go to toxcore")
    }

    /// A Leave whose chat moved to another number while its STOP waited leaves nothing, and its mark goes. Not red
    /// before: the mark went first.
    func testALeaveWhoseChatMovedMeanwhileTakesItsMarkOff() throws {
        let (bed, tox, groups, _) = try start()
        try memberFile(Self.id(0xD3), age: Self.hour)
        let held = DispatchSemaphore(value: 0)
        try stopQueue().async {
            _ = held.wait(timeout: .now() + 3)
        }

        XCTAssertNoThrow(try groups.leaveGroupKeepingHistoryStoppingFiles(in: bed.chat))
        XCTAssertEqual(try marks(), 1, "the Leave did not wait for its STOP")
        let moved = bed.group + 1
        bed.realmManager.update(bed.chat, with: {
            ($0 as AnyObject).setValue(Int(moved), forKey: "groupNumber")
        })
        held.signal()

        XCTAssertTrue(Self.within(seconds: 4) { (try? self.marks()) == 0 }, "the mark of the Leave stayed")
        try drain()
        XCTAssertEqual(tox.said, ["1 stop"], "the group was left")
    }

    /// A Delete whose leave toxcore refuses, once its STOP went: the chat goes all the same, and the mark of the Delete
    /// with it. Not red before.
    func testADeleteToxcoreRefusesTakesItsMarkOff() throws {
        let (bed, tox, groups, _) = try start()
        tox.peerCount = 1
        tox.refusesLeave = true
        try memberFile(Self.id(0xD4), age: Self.hour)

        groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: true)

        XCTAssertTrue(Self.within(seconds: 4) { bed.chat.isInvalidated }, "the chat did not go")
        try drain()
        XCTAssertEqual(tox.leaves, 1, "toxcore was not asked to leave")
        XCTAssertEqual(try marks(), 0, "the mark of the Delete stayed")
    }

    /// A Delete whose chat went while its STOP waited, by a delete that left nothing: the mark of the Delete goes. Not
    /// red before.
    func testADeleteWhoseChatWentMeanwhileTakesItsMarkOff() throws {
        let (bed, _, groups, _) = try start()
        try memberFile(Self.id(0xD5), age: Self.hour)
        let held = DispatchSemaphore(value: 0)
        try stopQueue().async {
            _ = held.wait(timeout: .now() + 3)
        }

        groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: true)
        XCTAssertFalse(bed.chat.isInvalidated, "the Delete did not wait for its STOP")
        groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: false)
        XCTAssertTrue(bed.chat.isInvalidated, "the chat did not go")
        held.signal()

        XCTAssertTrue(Self.within(seconds: 4) { (try? self.marks()) == 0 }, "the mark of the Delete stayed")
    }

    // MARK: - Helpers

    /// What the submanager gives its transfer for the group a number names (groupChatIdHexBlock), as Swift calls it.
    private typealias ChatIdAt = @convention(block) (UInt32, UInt32, AutoreleasingUnsafeMutablePointer<NSString?>?)
        -> NSString?

    /// The groups submanager of the app on a bed of its own, whose group has one member besides us, peer 1, with
    /// toxcore's stand-in and a folder of files of the test's own; and its transfer, set up, whose group always has a
    /// member to send to and which tells nothing besides the files.
    private func start() throws -> (GroupTestBed, ChatIdTox, OCTSubmanagerGroups, OCTNgcGroupFileTransfer) {
        let bed = try GroupTestBed(peerName: "This phone")
        self.bed = bed
        let member = MembersTox.Peer(peerId: 1, key: Self.memberKey, name: "Member", role: .user, online: true)
        let members = MembersTox(real: bed.tox, selfKey: String(repeating: "5E", count: 32), peers: [member])
        let tox = ChatIdTox(members: members, real: bed.tox)
        self.tox = tox
        let source = ChatIdDataSource(tox: tox, realmManager: bed.realmManager,
                                      folder: bed.directory.appendingPathComponent("files").path)
        self.source = source
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        impl.setValue(source, forKey: "dataSource")
        self.impl = impl
        let transfer = try self.transfer()
        transfer.memberToSendToBlock = { _ in true }
        transfer.offerSentBlock = nil
        transfer.setValue(nil, forKey: "privateOfferSentBlock")
        // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
        return (bed, tox, impl as AnyObject as! OCTSubmanagerGroups, transfer)
    }

    /// The id of a file: `byte` 32 times, in hex.
    private static func id(_ byte: UInt8) -> String {
        return String(repeating: String(format: "%02X", byte), count: 32)
    }

    /// The size of a file of `chunks` chunks of v1, its last one short.
    private static func size(ofChunks chunks: Int) -> Int {
        return chunks * chunkPayload - 100
    }

    /// A file of ours of `chunks` chunks of v1 in the folder of the test, whose id is `byte` 32 times.
    private func ourFile(_ byte: UInt8, chunks: Int) throws -> String {
        let bed = try XCTUnwrap(self.bed)
        let folder = bed.directory.appendingPathComponent("files/ours", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let path = folder.appendingPathComponent("ours-\(byte).bin").path
        let contents = Data(repeating: byte, count: Self.size(ofChunks: chunks))
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: contents))
        return path
    }

    /// The row of a member's file `id` that still comes, from peer 1, sent `age` ago: Leave and Delete tell its sender
    /// that it stopped (STOP), and wait for that.
    private func memberFile(_ id: String, age: TimeInterval) throws {
        let bed = try XCTUnwrap(self.bed)
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "photo.jpg"
        file.fileSize = 3
        file.fileType = .loading
        file.groupMsgIdHashHex = id
        file.groupSenderPubkey = Self.memberKey
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = bed.chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970 - age
        message.groupSenderPeerId = 1
        message.messageFile = file
        bed.realmManager.add(message)
    }

    /// The app looks up our file at `path` for each file a member asks for that the transfer does not keep: how many
    /// times it was asked.
    private func lookUp(_ path: String, on transfer: OCTNgcGroupFileTransfer) -> GroupFileStopValue<Int> {
        let lookups = GroupFileStopValue(0)
        transfer.sentFileLookupBlock = { _, _, reply in
            lookups.value += 1
            reply(path)
        }
        return lookups
    }

    /// Peer 1 asks under `group` for the whole of the file whose id is `byte` 32 times: a REQUEST of v1 for no chunk.
    private func askWhole(_ byte: UInt8, under group: OCTToxGroupNumber, on transfer: OCTNgcGroupFileTransfer) {
        ask([], of: byte, under: group, on: transfer)
    }

    /// Peer 1 asks under `group` for the chunks `chunks` of the file whose id is `byte` 32 times, by their list: a
    /// REQUEST of v1, as this client sends one; none asks for the whole file.
    private func ask(_ chunks: [UInt32], of byte: UInt8, under group: OCTToxGroupNumber,
                     on transfer: OCTNgcGroupFileTransfer) {
        var request = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x14])
        request.append(Data(repeating: byte, count: 32))
        for value in [UInt32(chunks.count)] + chunks {
            request.append(contentsOf: [24, 16, 8, 0].map { UInt8(truncatingIfNeeded: value >> $0) })
        }
        transfer.handleIncomingPacket(withGroupNumber: group, peerId: 1, peerPublicKeyHex: Self.memberKey,
                                      data: request)
    }

    /// Sends our file at `path`, whose id is `byte` 32 times, to the group under `group`, and waits for its end:
    /// whether it went, and why not.
    private func send(_ path: String, _ byte: UInt8, under group: OCTToxGroupNumber,
                      on transfer: OCTNgcGroupFileTransfer) -> (sent: Bool, error: NSError?)? {
        var ended: (sent: Bool, error: NSError?)?
        transfer.sendFile(atPath: path, groupNumber: group, msgIdHex: Self.id(byte), offered: nil,
                          progress: nil) { sent, error in
            ended = (sent, error.map { $0 as NSError })
        }
        XCTAssertTrue(Self.within(seconds: 20) { ended != nil }, "the send did not end")
        return ended
    }

    /// What the transfer keeps of our file whose id is `byte` 32 times, read under its lock.
    private func keptFile(_ byte: UInt8, on transfer: OCTNgcGroupFileTransfer) -> NSObject? {
        guard let files = transfer.value(forKey: "sentChunkedFiles") as? NSDictionary else {
            return nil
        }
        objc_sync_enter(files)
        defer {
            objc_sync_exit(files)
        }
        return files.object(forKey: Self.id(byte).lowercased()) as? NSObject
    }

    /// The number the transfer keeps our file whose id is `byte` 32 times under; nil when it keeps none.
    private func keptNumber(_ byte: UInt8, on transfer: OCTNgcGroupFileTransfer) -> OCTToxGroupNumber? {
        return (keptFile(byte, on: transfer)?.value(forKey: "groupNumber") as? NSNumber)?.uint32Value
    }

    /// The pace of the transfer held (ChatIdPace): a send goes as far as its credit takes it, then sleeps there.
    private func heldPace(of transfer: OCTNgcGroupFileTransfer) -> ChatIdPace {
        let pace = ChatIdPace(held: true)
        self.pace = pace
        pace.drive(transfer)
        return pace
    }

    /// The pace of the transfer free (ChatIdPace): a sleep moves its clock at once; its hook runs on the upload queue.
    private func freePace(of transfer: OCTNgcGroupFileTransfer) throws -> ChatIdPace {
        let pace = ChatIdPace(held: false)
        self.pace = pace
        pace.drive(transfer)
        let upload = try XCTUnwrap(transfer.value(forKey: "uploadQueue") as? DispatchQueue, "no upload queue")
        pace.watch(upload)
        return pace
    }

    /// The marks of Leave and Delete the submanager holds now (groupChatsBeingLeft, groupChatsBeingDeleted).
    private func marks() throws -> Int {
        let impl = try XCTUnwrap(self.impl)
        return ["groupChatsBeingLeft", "groupChatsBeingDeleted"].reduce(0) { sum, key in
            let held = impl.value(forKey: key)
            return sum + ((held as? NSSet)?.count ?? (held as? NSDictionary)?.count ?? 0)
        }
    }

    /// The transfer of the submanager, set up, of the app's copy of the class.
    private func transfer() throws -> OCTNgcGroupFileTransfer {
        let impl = try XCTUnwrap(self.impl)
        _ = impl.perform(NSSelectorFromString("setupFileTransferIfNeeded"))
        let object = try XCTUnwrap(impl.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        return unsafeBitCast(object as AnyObject, to: OCTNgcGroupFileTransfer.self)
    }

    /// A queue of the transfer, by its name.
    private func queue(_ name: String) throws -> DispatchQueue {
        let transfer = try self.transfer()
        return try XCTUnwrap(transfer.value(forKey: name) as? DispatchQueue, "no \(name) of the transfer")
    }

    /// The queue of the transfer that the STOPs and the requests go through (sendQueue).
    private func stopQueue() throws -> DispatchQueue {
        return try queue("sendQueue")
    }

    /// Waits until what went to the queues of the transfer ran, with what they handed the main thread and back: a
    /// request, the lookup of its file, the keep of the file and the answer, and the sends of chunks that follow.
    private func drain() throws {
        let send = try stopQueue()
        for _ in 0 ..< 3 {
            send.sync {}
            let ran = expectation(description: "the main thread ran what the transfer handed it")
            DispatchQueue.main.async {
                ran.fulfill()
            }
            wait(for: [ran], timeout: 10)
        }
        send.sync {}
        for name in ["checkQueue", "wholeFileQueue", "resendQueue", "theirFileQueue", "uploadQueue"] {
            try queue(name).sync {}
        }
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
}

/**
 Stands in for OCTTox in the groups submanager of a group with one member besides us, peer 1 (MembersTox): the test sets
 the chat id each number names (none for nil; the bed's Tox says for a number it did not set), the key a peer id names,
 how many confirmed members toxcore counts (two by default, so a leave waits for its notice) and whether it refuses a
 leave. With its case flipped, each chat id it gives comes in the case other than the chat id before, and each key in
 the case other than the key before. What reaches it is kept: each packet of a file to a member alone and to the
 group, with the number it went under; the STOPs, the notices of a leave and the leaves, in order. Everything else goes
 to MembersTox, and on to the bed's Tox. The tox queue calls it; the test reads it on the main thread.
 */
private final class ChatIdTox: NSObject {
    /// A packet that went under `group`, to the member `peer` alone or to the group (nil): its kind (GroupFileAloneLog)
    /// and the first byte of the id of its file.
    private struct Packet {
        let group: OCTToxGroupNumber
        let peer: UInt32?
        let kind: String
        let file: UInt8
    }

    let members: MembersTox
    private let real: OCTTox
    private let notice: Data = OCTSubmanagerGroupsImpl.groupLeaveNoticePacket()
    private let lock = NSLock()
    private var chatIds: [OCTToxGroupNumber: String?] = [:]
    private var keys: [UInt32: String?] = [:]
    private var flipped = false
    private var flips: [String: Int] = [:]
    private var confirmed: UInt32 = 2
    private var refuses = false
    private var leaveCount = 0
    private var packets: [Packet] = []
    private var kept: [String] = []
    private var hooks: [String: () -> Void] = [:]

    init(members: MembersTox, real: OCTTox) {
        self.members = members
        self.real = real
        super.init()
    }

    /// From here on the number `group` names the group whose chat id is `chatId`, and no group for nil.
    func name(_ group: OCTToxGroupNumber, _ chatId: String?) {
        locked { chatIds[group] = .some(chatId) }
    }

    /// From here on the peer id `peer` names the member whose key is `key`, in every group, and no member for nil.
    func name(peer: UInt32, key: String?) {
        locked { keys[peer] = .some(key) }
    }

    var flipsCase: Bool {
        get { return locked { flipped } }
        set { locked { flipped = newValue } }
    }

    var peerCount: UInt32 {
        get { return locked { confirmed } }
        set { locked { confirmed = newValue } }
    }

    var refusesLeave: Bool {
        get { return locked { refuses } }
        set { locked { refuses = newValue } }
    }

    /// How many times toxcore was asked to leave a group.
    var leaves: Int {
        return locked { leaveCount }
    }

    /// The STOPs, the notices of a leave and the leaves, in the order they reached toxcore: "1 stop", "notice",
    /// "leave".
    var said: [String] {
        return locked { kept }
    }

    /// How many chunks of the file whose id is `byte` 32 times went to peer 1 alone, under `group` when given.
    func chunks(of byte: UInt8, inGroup group: OCTToxGroupNumber? = nil) -> Int {
        return locked {
            packets.filter { $0.peer == 1 && $0.file == byte && Int($0.kind) != nil && (group ?? $0.group) == $0.group }
                .count
        }
    }

    /// How many chunks of the file whose id is `byte` 32 times went to the group.
    func groupChunks(of byte: UInt8) -> Int {
        return locked { packets.filter { $0.peer == nil && $0.file == byte && Int($0.kind) != nil }.count }
    }

    /// How many packets of the file whose id is `byte` 32 times went to the group: its offer, its chunks.
    func groupPackets(of byte: UInt8) -> Int {
        return locked { packets.filter { $0.peer == nil && $0.file == byte && $0.kind != "?" }.count }
    }

    /// `hook` runs as the next packet of `kind` goes, to a member or to the group, once it is kept, before its send
    /// returns, on the tox queue.
    func on(_ kind: String, _ hook: @escaping () -> Void) {
        locked { hooks[kind] = hook }
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    @objc(groupChatIdHexForGroupNumber:error:)
    func groupChatIdHex(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        if let set = locked({ chatIds[groupNumber] }) {
            return flip(set, kind: "chat")
        }
        do {
            return flip(try real.groupChatIdHex(forGroupNumber: groupNumber), kind: "chat")
        }
        catch let failure as NSError {
            error?.pointee = failure
            return nil
        }
    }

    @objc(groupPeerPublicKeyHexForGroupNumber:peerId:error:)
    func groupPeerPublicKeyHex(groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> String? {
        if let key = locked({ keys[peerId] }) {
            return flip(key, kind: "key")
        }
        return flip(members.groupPeerPublicKeyHex(groupNumber: groupNumber, peerId: peerId, error: error), kind: "key")
    }

    @objc(groupPeerIdForPublicKeyHex:groupNumber:error:)
    func groupPeerId(publicKeyHex: String, groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        return members.peers.first { $0.key.caseInsensitiveCompare(publicKeyHex) == .orderedSame }?.peerId ?? UInt32.max
    }

    @objc(groupPeerCountForGroupNumber:error:)
    func groupPeerCount(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        return peerCount
    }

    @objc(groupSendCustomPrivatePacket:groupNumber:peerId:lossless:error:)
    func groupSendCustomPrivatePacket(_ data: Data, groupNumber: OCTToxGroupNumber, peerId: UInt32, lossless: Bool,
                                      error: NSErrorPointer) -> Bool {
        keep(data, group: groupNumber, peer: peerId)
        return true
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool,
                               error: NSErrorPointer) -> Bool {
        if data == notice {
            locked { kept.append("notice") }
            return true
        }
        keep(data, group: groupNumber, peer: nil)
        return true
    }

    @objc(groupLeaveWithGroupNumber:partMessage:error:)
    func groupLeave(groupNumber: OCTToxGroupNumber, partMessage: String?, error: NSErrorPointer) -> Bool {
        let refused: Bool = locked {
            kept.append("leave")
            leaveCount += 1
            return refuses
        }
        if refused {
            error?.pointee = NSError(domain: "ChatIdTox", code: 1, userInfo: nil)
            return false
        }
        do {
            try real.groupLeave(withGroupNumber: groupNumber, partMessage: partMessage)
            return true
        }
        catch let failure as NSError {
            error?.pointee = failure
            return false
        }
    }

    private func keep(_ data: Data, group: OCTToxGroupNumber, peer: UInt32?) {
        let kind = GroupFileAloneLog.kind(of: data)
        let file = data.count > 8 ? data[data.startIndex + 8] : 0
        let hook: (() -> Void)? = locked {
            if kind == "stop", let peer = peer {
                kept.append("\(peer) stop")
            }
            packets.append(Packet(group: group, peer: peer, kind: kind, file: file))
            return hooks.removeValue(forKey: kind)
        }
        hook?()
    }

    /// `hex`, a chat id or a key (`kind`), as toxcore gives it now: while the case flips, in the case other than the
    /// one the id of that kind before was given in.
    private func flip(_ hex: String?, kind: String) -> String? {
        guard let hex = hex else {
            return nil
        }
        return locked {
            guard flipped else {
                return hex
            }
            let count = (flips[kind] ?? 0) + 1
            flips[kind] = count
            return count % 2 == 0 ? hex.lowercased() : hex.uppercased()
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

/// The clock and the sleeps of the pace of a transfer, as the test runs them: the clock stands still but for the
/// sleeps. Held, a sleep waits until open(), 10 s at most, so a send goes as far as the credit of the pace takes it,
/// then sleeps there; free, a sleep moves the clock at once. A hook may run at the next look at the clock from the
/// upload queue, which then reads 10 s on, so the pace lets the packet go.
private final class ChatIdPace {
    private let clock = GroupFileStopValue<UInt64>(1_000_000)
    private let opened: GroupFileStopValue<Bool>
    private let gate = DispatchSemaphore(value: 0)
    private let hook = GroupFileStopValue<(() -> Void)?>(nil)
    private let uploadKey = DispatchSpecificKey<Bool>()
    /// Whether a send slept in the pace.
    let sleeping = GroupFileStopValue(false)

    init(held: Bool) {
        opened = GroupFileStopValue(!held)
    }

    func drive(_ transfer: OCTNgcGroupFileTransfer) {
        let clock = self.clock
        let opened = self.opened
        let gate = self.gate
        let sleeping = self.sleeping
        let hook = self.hook
        let uploadKey = self.uploadKey
        transfer.nowMsBlock = {
            if DispatchQueue.getSpecific(key: uploadKey) == true, let run = hook.value {
                hook.value = nil
                run()
                clock.value += 10_000
            }
            return clock.value
        }
        transfer.sleepMsBlock = { ms in
            if !opened.value {
                sleeping.value = true
                _ = gate.wait(timeout: .now() + 10)
            }
            clock.value += ms
        }
    }

    /// The upload queue of the transfer, whose next look at the clock runs the hook.
    func watch(_ upload: DispatchQueue) {
        upload.setSpecific(key: uploadKey, value: true)
    }

    /// `run` runs at the next look at the clock from the upload queue, before the clock answers.
    func onNextLookFromUpload(_ run: @escaping () -> Void) {
        hook.value = run
    }

    func open() {
        opened.value = true
        gate.signal()
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with toxcore's stand-in, and a folder of
/// the test's own for the files of the group.
private final class ChatIdDataSource: NSObject {
    private let tox: NSObject
    private let realmManager: OCTRealmManager
    private let files: ChatIdFolder
    private let notificationCenter = NotificationCenter()

    init(tox: NSObject, realmManager: OCTRealmManager, folder: String) {
        self.tox = tox
        self.realmManager = realmManager
        self.files = ChatIdFolder(path: folder)
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return false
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
        return files
    }
}

/// The folders of OCTFileStorageProtocol the files of a group use, all in one folder of the test.
private final class ChatIdFolder: NSObject {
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
