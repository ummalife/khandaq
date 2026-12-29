// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 5, docs/LARGE-FILES.md section 5): Delete of a group we are a
 member of tells the members that send its files that they stopped here, each alone (STOP), before it leaves the group;
 then it leaves it and takes it from this device. Clear history stops the files by the same rule, Android's (#2475): a
 member's file that still comes stops whatever its age, and one that waits for a tap only when it was sent within 210
 minutes; an older one tells nobody, as a group such as Khandaq Community holds thousands. Delete calls a send of ours
 off; Clear history calls off none, and one that goes goes on to its end in this run, as on Android
 (GroupCaptionAfterOfferTests). The place its send kept goes at both. A serve here of a member's file whole to another
 member ends, and the copies of the files go once it ended, 3 s at most.

 Leave the group (rules 2 and 3) stops the group's files the same way before the group is left, while a member alone
 can still be told, and its rows stay: a member's file is stopped as its Cancel stops it, and a send of ours that has
 not gone whole is called off as its Cancel calls it off, said not sent, with Send again; a file of ours that went
 whole stays sent. The serves here end, and go again when a member asks once the group lets us in again: what the
 transfer kept of our files of the group is forgotten as it is left, as at a restart of the app, so such a member is
 answered under the number the group has then. Leave and delete the history goes the way of Delete. A leave the app
 makes by itself stops no file.

 On the groups submanager of objcTox with a profile of the test's own (GroupTestBed) and a stand-in for toxcore
 (DeleteStopTox) that keeps what reaches it, in order. Before, Delete left the group first, and each STOP after it was
 refused: nothing goes to one member alone in a group whose leave waits for its notice. Clear history told every file
 that waits for a tap, whatever its age, the copies went while a serve still read one, and a send of ours was called
 off. Leave and keep the history stopped no file, and Leave and delete the history left first, so no STOP could go.
 */
final class GroupDeleteStopTests: XCTestCase {
    /// The member the files come from, peer 1 of the group.
    private static let memberKey = String(repeating: "A7", count: 32)
    private static let hour: TimeInterval = 60 * 60
    /// The bytes of a chunk of v1 (kOCTNgcChunkPayloadMax).
    private static let chunkPayload = 37_000 - 48

    private var bed: GroupTestBed?
    private var tox: DeleteStopTox?
    private var source: DeleteStopDataSource?
    private var impl: OCTSubmanagerGroupsImpl?
    private var pace: HeldPace?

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

    // MARK: - Delete

    /// A member's file that still comes, sent 5 hours ago: Delete tells its sender, once and alone, with a STOP of its
    /// version, before the notice of the leave goes to the group; then the group's chat goes, at once, not after the
    /// 2 s Delete waits at most for its STOPs. Before, the leave went first, and the STOP was refused.
    func testDeleteTellsTheSenderOfAFileThatComesBeforeItLeaves() throws {
        let (bed, tox, groups) = try start()
        try memberFile(Self.id(0x1F), .loading, age: 5 * Self.hour)

        groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: true)

        XCTAssertTrue(Self.within(seconds: 1.5) { bed.chat.isInvalidated }, "the chat did not go at once")
        try settle()
        XCTAssertEqual(tox.said, ["1 stop", "notice"], "the STOP did not go before the leave")
        XCTAssertEqual(tox.stops, [Self.stop(of: 0x1F)])
    }

    /// A member's file that waits for a tap, sent 3 hours ago, is told stopped as Delete goes; one sent 4 hours ago
    /// tells nobody (a group may hold thousands), and neither does one stopped here before, nor one here whole.
    func testDeleteTellsOfAFileThatWaitsForATapWithin210MinutesAndOfNoOlderOne() throws {
        let (bed, tox, groups) = try start()
        try memberFile(Self.id(0x21), .waitingConfirmation, age: 3 * Self.hour)
        try memberFile(Self.id(0x22), .waitingConfirmation, age: 4 * Self.hour)
        try memberFile(Self.id(0x23), .canceled, age: Self.hour)
        try memberFile(Self.id(0x24), .ready, age: Self.hour)

        groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: true)

        XCTAssertTrue(Self.within(seconds: 3) { bed.chat.isInvalidated }, "the chat did not go")
        try settle()
        XCTAssertEqual(tox.said, ["1 stop", "notice"])
        XCTAssertEqual(tox.stops, [Self.stop(of: 0x21)])
    }

    /// A file of ours that goes to the group is called off as Delete goes, and the place its send kept for a restart of
    /// the app goes, as Cancel takes it; nobody is told of it. Before, the place stayed in the profile.
    func testDeleteCallsOffASendOfOursAndDropsThePlaceItKept() throws {
        let (bed, tox, groups) = try start()
        let id = Self.id(0x31)
        let place = try keptPlace(ofOurFile: id)

        groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: true)

        XCTAssertTrue(Self.within(seconds: 3) { bed.chat.isInvalidated }, "the chat did not go")
        try settle()
        XCTAssertTrue(try cancelled().contains(id.lowercased()), "the send of ours was not called off")
        XCTAssertNil(bed.realmManager.ngcValue(forKey: place), "the place its send kept stayed")
        XCTAssertEqual(tox.stops, [])
    }

    /// The STOPs of the files Delete stops go through the queue of the transfer: while that queue is held past 2 s,
    /// Delete leaves the group once 2 s passed all the same, and its chat goes; its STOPs may come too late to go. A
    /// serve here of a member's file whole to another member ends as Delete starts: it sends no more while the leave
    /// waits. Before, the leave went at once.
    func testDeleteWhoseStopsWaitPast2SecondsLeavesAfterThemWithItsServesEnded() throws {
        let (bed, tox, groups) = try start()
        try memberFile(Self.id(0x41), .loading, age: Self.hour)
        let served = Self.id(0x42)
        let path = try wholeFile(0x42, chunks: 100)
        try serve(served, path: path, chunks: 100, on: try transfer())
        XCTAssertTrue(Self.within(seconds: 10) { tox.chunks.count >= 2 }, "the serve did not start")
        let held = DispatchSemaphore(value: 0)
        try stopQueue().async {
            _ = held.wait(timeout: .now() + 4)
        }
        defer {
            held.signal()
        }

        let deletedAt = Date()
        groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: true)
        let chunksAtDelete = tox.chunks.count

        XCTAssertTrue(Self.within(seconds: 4) { tox.said.contains("notice") }, "the group was not left")
        let left = Date().timeIntervalSince(deletedAt)
        XCTAssertGreaterThan(left, 1.5, "the leave did not wait for the STOPs")
        XCTAssertLessThan(left, 3, "the leave waited past 2 s")
        XCTAssertTrue(Self.within(seconds: 1) { bed.chat.isInvalidated }, "the chat did not go")
        XCTAssertLessThanOrEqual(tox.chunks.count - chunksAtDelete, 2, "the serve went on while the leave waited")
    }

    /// A second Delete of the group while the first waits for its STOPs does nothing more: its file is told stopped
    /// once, and the group hears one notice of the leave. Here each STOP the transfer hands on is counted, whether or
    /// not the leave would refuse it. Not red before: Delete went at once, and the list asks no second Delete of a
    /// chat that is gone.
    func testASecondDeleteWhileTheFirstWaitsDoesNothingMore() throws {
        let (bed, tox, groups) = try start()
        try memberFile(Self.id(0x51), .loading, age: Self.hour)
        let told = GroupFileAloneLog()
        let transfer = try self.transfer()
        transfer.sendPrivatePacketBlock = { _, peer, packet, _ in
            told.add(packet, to: peer)
            return true
        }

        groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: true)
        if !bed.chat.isInvalidated {
            groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: true)
        }

        XCTAssertTrue(Self.within(seconds: 3) { bed.chat.isInvalidated }, "the chat did not go")
        try settle()
        XCTAssertEqual(told.stops.count, 1, "the file was told stopped again")
        XCTAssertEqual(tox.said.filter { $0 == "notice" }.count, 1, "the group was left again")
    }

    /// A serve here of a member's file whole to another member, held by the pace of the transfer: Delete ends it, and
    /// the copy of the file goes only once it ended, never while it may still read it. Before, the copy went at once.
    func testDeleteTakesTheCopyOfAFileItServesOnceTheServeEnded() throws {
        let (bed, _, groups) = try start()
        let served = Self.id(0x61)
        let path = try wholeFile(0x61, chunks: 10)
        let pace = try heldServe(served, path: path, chunks: 10)
        let transfer = try self.transfer()

        groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: true)
        XCTAssertTrue(Self.within(seconds: 3) { bed.chat.isInvalidated }, "the chat did not go")
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) {
            pace.open()
        }

        var wentWhileServed = false
        let ended = Self.within(seconds: 5) {
            let serves = transfer.servesTheirFile(withMsgIdHex: served, groupNumber: bed.group, toPeerId: 1)
            let here = FileManager.default.fileExists(atPath: path)
            wentWhileServed = wentWhileServed || (serves && !here)
            return !serves && !here
        }
        XCTAssertFalse(wentWhileServed, "the copy went while its serve went on")
        XCTAssertTrue(ended, "the serve did not end, or its copy stayed")
    }

    // MARK: - Clear history

    /// Khandaq Community: 40 files of members that wait for a tap, each sent 4 hours ago or earlier. Clear history
    /// tells none of their senders, as each was sent before the 210 minutes a history brings rows back from. Before,
    /// each one was told.
    func testClearHistoryOfFortyOldFilesThatWaitForATapTellsNobody() throws {
        let (bed, tox, groups) = try start(groupName: "Khandaq Community", privacy: .public)
        for index in 0 ..< 40 {
            try memberFile(Self.id(UInt8(0x80 + index)), .waitingConfirmation,
                           age: 4 * Self.hour + TimeInterval(index) * 60)
        }

        groups.removeAllMessages(in: bed.chat, removeChat: false, leaveGroup: false)

        XCTAssertEqual(try fileRows(), 0)
        try settle()
        XCTAssertEqual(tox.stops.count, 0, "an old file that waits for a tap was told stopped")
        XCTAssertEqual(tox.said, [])
    }

    /// Clear history tells the sender of a member's file that still comes, sent 5 hours ago, and of one that waits for
    /// a tap, sent an hour ago; neither of one that waits sent 4 hours ago, nor of one stopped here before, nor of one
    /// here whole. Each is told once.
    func testClearHistoryTellsOfAFileThatComesWhateverItsAgeAndOfOneThatWaitsWithin210Minutes() throws {
        let (bed, tox, groups) = try start()
        try memberFile(Self.id(0x71), .loading, age: 5 * Self.hour)
        try memberFile(Self.id(0x72), .waitingConfirmation, age: Self.hour)
        try memberFile(Self.id(0x73), .waitingConfirmation, age: 4 * Self.hour)
        try memberFile(Self.id(0x74), .canceled, age: Self.hour)
        try memberFile(Self.id(0x75), .ready, age: Self.hour)

        groups.removeAllMessages(in: bed.chat, removeChat: false, leaveGroup: false)

        try settle()
        XCTAssertEqual(Set(tox.stops), [Self.stop(of: 0x71), Self.stop(of: 0x72)])
        XCTAssertEqual(tox.stops.count, 2, "a sender was told twice")
        XCTAssertEqual(try fileRows(), 0)
    }

    /// Clear history calls off no file of ours that goes to the group: its send goes on to its end in this run, as on
    /// Android (docs/LARGE-FILES.md section 5, GroupCaptionAfterOfferTests). The place its send kept goes with its row,
    /// so that no restart of the app goes on with it, and nobody is told of it. Before, the clear called the send off.
    func testClearHistoryCallsOffNoSendOfOursAndDropsThePlaceItKept() throws {
        let (bed, tox, groups) = try start()
        let id = Self.id(0x76)
        let place = try keptPlace(ofOurFile: id)

        groups.removeAllMessages(in: bed.chat, removeChat: false, leaveGroup: false)

        try settle()
        XCTAssertFalse(try cancelled().contains(id.lowercased()), "the clear called the send of ours off")
        XCTAssertNil(bed.realmManager.ngcValue(forKey: place), "the place its send kept stayed")
        XCTAssertEqual(try fileRows(), 0)
        XCTAssertEqual(tox.stops, [])
    }

    /// Clear history ends a serve here of a member's file whole to another member: of its chunks, only the one it held
    /// goes after the clear. The copy of the file waits for the serve's end, 3 s at most: held past them, the copy goes
    /// all the same. Before, the copy went at once, and the serve went on to its end, reading the file.
    func testClearHistoryEndsAServeAndTakesTheCopyOfItsFileAfter3SecondsAtMost() throws {
        let (bed, tox, groups) = try start()
        let served = Self.id(0x77)
        let path = try wholeFile(0x77, chunks: 10)
        let pace = try heldServe(served, path: path, chunks: 10)
        let transfer = try self.transfer()
        let chunksAtClear = tox.chunks.count

        let clearedAt = Date()
        groups.removeAllMessages(in: bed.chat, removeChat: false, leaveGroup: false)

        XCTAssertTrue(FileManager.default.fileExists(atPath: path), "the copy went while its serve went on")
        XCTAssertTrue(Self.within(seconds: 6) { !FileManager.default.fileExists(atPath: path) }, "the copy stayed")
        let went = Date().timeIntervalSince(clearedAt)
        XCTAssertGreaterThan(went, 2.5, "the copy did not wait for the serve")
        XCTAssertLessThan(went, 4.5, "the copy waited past 3 s")
        pace.open()
        XCTAssertTrue(Self.within(seconds: 5) {
            !transfer.servesTheirFile(withMsgIdHex: served, groupNumber: bed.group, toPeerId: 1)
        }, "the serve did not end")
        XCTAssertLessThanOrEqual(tox.chunks.count - chunksAtClear, 1, "the serve went on after the clear")
    }

    // MARK: - Leave

    /// Leave and keep the history (rule 2), as the dossier runs it: a member's file that still comes, sent 5 hours
    /// ago, is told stopped to its sender, once and alone, before the notice of the leave goes to the group. Its row
    /// stays, stopped as its Cancel stops it, and the chat stays as one we left. A file of another chat is left as it
    /// is. Before, the group was left with no STOP.
    func testLeaveTellsTheSenderOfAFileThatComesBeforeTheGroupIsLeftAndKeepsItsRow() throws {
        let (bed, tox, groups) = try start()
        let comes = try memberFile(Self.id(0xA1), .loading, age: 5 * Self.hour)
        let elsewhere = try fileRow(Self.id(0xA2), .loading, age: Self.hour, path: nil, size: 3, member: true,
                                    chatId: "another chat")

        XCTAssertTrue(AirGroupLeave.perform(.keep, chat: bed.chat, groups: groups))

        XCTAssertTrue(Self.within(seconds: 3) { groups.isGroupLeft(for: bed.chat) }, "the group was not left")
        try settle()
        XCTAssertEqual(tox.said, ["1 stop", "notice"], "the STOP did not go before the leave")
        XCTAssertEqual(tox.stops, [Self.stop(of: 0xA1)])
        XCTAssertFalse(bed.chat.isInvalidated, "the chat went")
        XCTAssertEqual(try fileRows(), 1, "the row of the file went")
        XCTAssertEqual(comes.messageFile?.fileType, .canceled, "the row of the file was not stopped")
        XCTAssertEqual(comes.messageFile?.pausedBy, .userCancel)
        XCTAssertEqual(elsewhere.messageFile?.fileType, .loading, "a file of another chat was stopped")
    }

    /// A member's file that waits for a tap, sent 3 hours ago, is told stopped as the group is left, its row stopped as
    /// Decline stops it; one sent 4 hours ago stays as it was and tells nobody, and so do one stopped here before and
    /// one here whole.
    func testLeaveTellsOfAFileThatWaitsForATapWithin210MinutesAndOfNoOlderOne() throws {
        let (bed, tox, groups) = try start()
        let recent = try memberFile(Self.id(0xA3), .waitingConfirmation, age: 3 * Self.hour)
        let older = try memberFile(Self.id(0xA4), .waitingConfirmation, age: 4 * Self.hour)
        try memberFile(Self.id(0xA5), .canceled, age: Self.hour)
        let whole = try memberFile(Self.id(0xA6), .ready, age: Self.hour)

        XCTAssertTrue(AirGroupLeave.perform(.keep, chat: bed.chat, groups: groups))

        XCTAssertTrue(Self.within(seconds: 3) { groups.isGroupLeft(for: bed.chat) }, "the group was not left")
        try settle()
        XCTAssertEqual(tox.said, ["1 stop", "notice"])
        XCTAssertEqual(tox.stops, [Self.stop(of: 0xA3)])
        XCTAssertEqual(recent.messageFile?.fileType, .canceled, "the row of the file was not stopped")
        XCTAssertEqual(older.messageFile?.fileType, .waitingConfirmation, "an older file that waits was stopped")
        XCTAssertEqual(whole.messageFile?.fileType, .ready)
        XCTAssertEqual(try fileRows(), 4)
    }

    /// Our files that have not gone whole as the group is left: one that goes, the place its send kept for a restart of
    /// the app in the profile (an earlier run kept it), and one queued that waits for a member. Each is called off as
    /// its Cancel calls it off: said not sent, with Send again, out of the queue, its place gone. Nobody is told, and
    /// with no STOP to go the group is left at once. Before, the sends went on until the group was left.
    func testLeaveCallsOffOurSendsAsTheirCancelDoesAndLeavesAtOnce() throws {
        let (bed, tox, groups) = try start()
        let goes = try fileRow(Self.id(0xA7), .loading, age: 60, path: nil, size: 3, member: false)
        let place = try keptPlace(of: goes)
        let waits = try fileRow(Self.id(0xA8), .loading, age: 60, path: nil, size: 3, member: false,
                                pausedBy: .connection, pending: true)

        XCTAssertTrue(AirGroupLeave.perform(.keep, chat: bed.chat, groups: groups))

        XCTAssertTrue(groups.isGroupLeft(for: bed.chat), "the group was not left at once")
        try settle()
        XCTAssertTrue(try cancelled().isSuperset(of: [Self.id(0xA7).lowercased(), Self.id(0xA8).lowercased()]),
                      "a send of ours was not called off")
        XCTAssertNil(bed.realmManager.ngcValue(forKey: place), "the place its send kept stayed")
        for row in [goes, waits] {
            XCTAssertEqual(row.messageFile?.fileType, .canceled, "a file of ours was not said not sent")
            XCTAssertEqual(row.messageFile?.pausedBy, .userCancel)
            XCTAssertEqual(row.messageFile?.groupTransferProgress, 0)
            XCTAssertFalse(row.groupPendingSend, "a file of ours stayed queued")
        }
        XCTAssertEqual(try fileRows(), 2)
        XCTAssertEqual(tox.stops, [])
        XCTAssertEqual(tox.said, ["notice"])
    }

    /// Our files that went whole as the group is left stay sent: one of chunks and one of a single packet, each
    /// handed to toxcore whole in this run while its row still says it goes (its send ends after), and one sent
    /// before. None is called off nor said not sent. Not red before: Leave stopped no file.
    func testOurFilesThatWentWholeStaySentAtTheLeave() throws {
        let (bed, _, groups) = try start()
        let transfer = try self.transfer()
        // A member is there to send to; what an offer of ours tells the group besides is not this test's.
        transfer.memberToSendToBlock = { _ in true }
        transfer.offerSentBlock = nil
        var going: [OCTMessageAbstract] = []
        for (byte, size) in [(UInt8(0xB1), Self.size(ofChunks: 3)), (UInt8(0xB2), 1_000)] {
            let path = try ourFile(byte, size: size)
            going.append(try fileRow(Self.id(byte), .loading, age: 60, path: path, size: OCTToxFileSize(size),
                                     member: false))
            var sent: Bool?
            transfer.sendFile(atPath: path, groupNumber: bed.group, msgIdHex: Self.id(byte), offered: nil,
                              progress: nil) { ok, _ in
                sent = ok
            }
            XCTAssertTrue(Self.within(seconds: 20) { sent != nil }, "the send did not end")
            XCTAssertEqual(sent, true, "the send did not go whole")
        }
        let before = try fileRow(Self.id(0xB3), .ready, age: Self.hour, path: try ourFile(0xB3, size: 1_000),
                                 size: 1_000, member: false)

        XCTAssertTrue(AirGroupLeave.perform(.keep, chat: bed.chat, groups: groups))

        XCTAssertTrue(groups.isGroupLeft(for: bed.chat), "the group was not left")
        try settle()
        XCTAssertTrue(try cancelled().isDisjoint(with: [UInt8(0xB1), 0xB2, 0xB3].map { Self.id($0).lowercased() }),
                      "a file of ours that went whole was called off")
        for row in going {
            XCTAssertEqual(row.messageFile?.fileType, .loading, "a file of ours that went whole was said not sent")
            XCTAssertNotEqual(row.messageFile?.pausedBy, .userCancel)
        }
        XCTAssertEqual(before.messageFile?.fileType, .ready)
    }

    /// A send of ours in chunks still under way as the group is left, held by the pace of the transfer once chunks of
    /// it went: it has not gone whole, so it is called off as its Cancel calls it off, said not sent, with Send again,
    /// and with no STOP to go the group is left at once. Before, it went on until the group was left.
    func testASendOfOursStillUnderWayIsCalledOffAtTheLeave() throws {
        let (bed, _, groups) = try start()
        let transfer = try self.transfer()
        transfer.memberToSendToBlock = { _ in true }
        transfer.offerSentBlock = nil
        let pace = HeldPace()
        self.pace = pace
        pace.hold(transfer)
        let size = Self.size(ofChunks: 10)
        let path = try ourFile(0xBD, size: size)
        let goes = try fileRow(Self.id(0xBD), .loading, age: 60, path: path, size: OCTToxFileSize(size), member: false)
        transfer.sendFile(atPath: path, groupNumber: bed.group, msgIdHex: Self.id(0xBD), offered: nil,
                          progress: nil) { _, _ in }
        XCTAssertTrue(Self.within(seconds: 10) { pace.sleeping.value }, "the send did not reach the pace")

        XCTAssertTrue(AirGroupLeave.perform(.keep, chat: bed.chat, groups: groups))

        XCTAssertTrue(groups.isGroupLeft(for: bed.chat), "the group was not left at once")
        XCTAssertTrue(try cancelled().contains(Self.id(0xBD).lowercased()), "the send under way was not called off")
        XCTAssertEqual(goes.messageFile?.fileType, .canceled, "the file of ours under way was not said not sent")
        XCTAssertEqual(goes.messageFile?.pausedBy, .userCancel)
    }

    /// The STOPs of the files Leave stops go through the queue of the transfer: while that queue is held past 2 s, the
    /// group is left once 2 s passed all the same, its chat kept. A serve here to a member, of a member's file whole
    /// here and of a file of ours, ends as Leave starts: neither sends more while the leave waits. Before, the group
    /// was left at once.
    func testLeaveWhoseStopsWaitPast2SecondsLeavesAfterThemWithItsServesEnded() throws {
        let (bed, tox, groups) = try start()
        try memberFile(Self.id(0xB4), .loading, age: Self.hour)
        let transfer = try self.transfer()
        try serve(Self.id(0xB5), path: try wholeFile(0xB5, chunks: 100), chunks: 100, on: transfer)
        try askWhole(ofOurFile: 0xB6, chunks: 100, on: transfer)
        XCTAssertTrue(Self.within(seconds: 10) { tox.chunks(of: 0xB5) >= 2 && tox.chunks(of: 0xB6) >= 2 },
                      "the serves did not start")
        let held = DispatchSemaphore(value: 0)
        try stopQueue().async {
            _ = held.wait(timeout: .now() + 4)
        }
        defer {
            held.signal()
        }

        let leftAt = Date()
        XCTAssertTrue(AirGroupLeave.perform(.keep, chat: bed.chat, groups: groups))
        let theirsAtLeave = tox.chunks(of: 0xB5)
        let oursAtLeave = tox.chunks(of: 0xB6)

        XCTAssertTrue(Self.within(seconds: 4) { tox.said.contains("notice") }, "the group was not left")
        let left = Date().timeIntervalSince(leftAt)
        XCTAssertGreaterThan(left, 1.5, "the leave did not wait for the STOPs")
        XCTAssertLessThan(left, 3, "the leave waited past 2 s")
        XCTAssertTrue(Self.within(seconds: 1) { groups.isGroupLeft(for: bed.chat) }, "the chat was not left")
        XCTAssertFalse(bed.chat.isInvalidated, "the chat went")
        XCTAssertLessThanOrEqual(tox.chunks(of: 0xB5) - theirsAtLeave, 2, "the serve of a member's file went on")
        XCTAssertLessThanOrEqual(tox.chunks(of: 0xB6) - oursAtLeave, 2, "the serve of a file of ours went on")
    }

    /// Once the group lets us in again (here its leave went through, as toxcore's leave goes once its notice went),
    /// nothing the Leave did refuses a member that asks for a file here: a file of ours sent before the leave, and a
    /// member's file here whole, each go whole to the member that asks for it. Not red before: Leave touched no file.
    func testOnceTheGroupLetsUsInAgainAFileHereGoesToTheMemberThatAsksForIt() throws {
        let (bed, tox, groups) = try start()
        let path = try ourFile(0xB7, size: Self.size(ofChunks: 4))
        try fileRow(Self.id(0xB7), .ready, age: Self.hour, path: path, size: OCTToxFileSize(Self.size(ofChunks: 4)),
                    member: false)
        let theirs = try wholeFile(0xB8, chunks: 4)

        XCTAssertTrue(AirGroupLeave.perform(.keep, chat: bed.chat, groups: groups))
        XCTAssertTrue(groups.isGroupLeft(for: bed.chat), "the group was not left")
        groups.leavePendingGroupsNow()
        XCTAssertTrue(Self.within(seconds: 3) { tox.said.contains("leave") }, "the leave did not go through")
        // The group lets us in again under the same number.
        tox.name(bed.group, chatId: try XCTUnwrap(bed.chat.groupChatIdHex))

        let transfer = try self.transfer()
        try askWhole(ofOurFile: 0xB7, path: path, on: transfer)
        try serve(Self.id(0xB8), path: theirs, chunks: 4, on: transfer)
        XCTAssertTrue(Self.within(seconds: 10) { tox.chunks(of: 0xB7) == 4 && tox.chunks(of: 0xB8) == 4 },
                      "a file here did not go to the member that asked for it")
    }

    /// As the group is left, the transfer forgets what it kept of our files of the group, as a restart of the app does:
    /// once the group lets us in again, under the number it has then, a member that asks for a file of ours sent before
    /// the leave gets all of it under that number, the file found again.
    func testOnceTheGroupLetsUsInAgainAFileOfOursGoesUnderTheNumberTheGroupHasThen() throws {
        let (bed, tox, groups) = try start()
        let transfer = try self.transfer()
        transfer.memberToSendToBlock = { _ in true }
        transfer.offerSentBlock = nil
        let size = Self.size(ofChunks: 4)
        let path = try ourFile(0xBE, size: size)
        try fileRow(Self.id(0xBE), .ready, age: 60, path: path, size: OCTToxFileSize(size), member: false)
        var sent: Bool?
        transfer.sendFile(atPath: path, groupNumber: bed.group, msgIdHex: Self.id(0xBE), offered: nil,
                          progress: nil) { ok, _ in
            sent = ok
        }
        XCTAssertTrue(Self.within(seconds: 20) { sent != nil }, "the send did not end")
        XCTAssertEqual(sent, true, "the send did not go whole")

        XCTAssertTrue(AirGroupLeave.perform(.keep, chat: bed.chat, groups: groups))
        XCTAssertTrue(groups.isGroupLeft(for: bed.chat), "the group was not left")
        groups.leavePendingGroupsNow()
        XCTAssertTrue(Self.within(seconds: 3) { tox.said.contains("leave") }, "the leave did not go through")
        let again = bed.group + 1
        tox.name(again, chatId: try XCTUnwrap(bed.chat.groupChatIdHex))
        bed.realmManager.update(bed.chat, with: {
            ($0 as AnyObject).setValue(Int(again), forKey: "groupNumber")
        })

        try askWhole(ofOurFile: 0xBE, path: path, group: again, on: transfer)
        XCTAssertTrue(Self.within(seconds: 10) { tox.chunks(of: 0xBE, inGroup: again) == 4 },
                      "the file did not go under the number the group has now")
        try settle()
        XCTAssertEqual(tox.chunks(of: 0xBE), 4, "a chunk of the file went under another number")
    }

    /// A leave the app makes by itself, as the moderation of the group removed or banned us (GROUP-MODERATION.md rules
    /// 39 and 40), stops no file of the group: no STOP could go there. Not red before.
    func testALeaveTheAppMakesByItselfStopsNoFile() throws {
        let (bed, tox, groups) = try start()
        let comes = try memberFile(Self.id(0xB9), .loading, age: Self.hour)
        let goes = try fileRow(Self.id(0xBA), .loading, age: 60, path: nil, size: 3, member: false)
        let impl = try XCTUnwrap(self.impl)

        _ = impl.perform(NSSelectorFromString("moderationLeaveChatId:"), with: bed.chat.groupChatIdHex)

        XCTAssertTrue(groups.isGroupLeft(for: bed.chat), "the group was not left")
        try settle()
        XCTAssertEqual(tox.said, ["notice"])
        XCTAssertEqual(tox.stops, [])
        XCTAssertEqual(comes.messageFile?.fileType, .loading, "a member's file was stopped")
        XCTAssertEqual(goes.messageFile?.fileType, .loading, "a file of ours was said not sent")
        XCTAssertFalse(try cancelled().contains(Self.id(0xBA).lowercased()), "a send of ours was called off")
    }

    /// A second Leave of the group while the first waits for its STOPs does nothing more, and Delete of it meanwhile
    /// waits for them too: the file is told stopped once, before the group hears the one notice of the leave; then the
    /// chat goes. Here the queue of the STOPs is held for half a second, and each STOP the transfer hands on is
    /// counted, whether or not the leave lets it go. Before, the first Leave left at once, with no STOP.
    func testASecondLeaveOrADeleteWhileTheLeaveWaitsTellsTheSenderOnceBeforeTheGroupIsLeft() throws {
        let (bed, tox, groups) = try start()
        try memberFile(Self.id(0xBB), .loading, age: Self.hour)
        let told = try toldStops()
        let held = DispatchSemaphore(value: 0)
        try stopQueue().async {
            _ = held.wait(timeout: .now() + 0.5)
        }

        XCTAssertTrue(AirGroupLeave.perform(.keep, chat: bed.chat, groups: groups))
        XCTAssertTrue(AirGroupLeave.perform(.keep, chat: bed.chat, groups: groups))
        groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: true)

        XCTAssertTrue(Self.within(seconds: 4) { bed.chat.isInvalidated }, "the chat did not go")
        try settle()
        XCTAssertEqual(tox.said, ["1 stop", "notice"], "the group was left before the STOP went, or twice")
        XCTAssertEqual(told.stops.count, 1, "the file was told stopped again")
    }

    /// Leave and delete the history (rule 3) goes as Delete: a member's file that still comes is told stopped to its
    /// sender, once, before the notice of the leave; then the chat goes with its history, its files not looked at
    /// again. Before, the group was left first, and the STOP was refused.
    func testLeaveAndDeleteTheHistoryTellsTheSenderOnceBeforeTheGroupIsLeft() throws {
        let (bed, tox, groups) = try start()
        try memberFile(Self.id(0xBC), .loading, age: Self.hour)
        let told = try toldStops()

        XCTAssertTrue(AirGroupLeave.perform(.delete, chat: bed.chat, groups: groups))

        XCTAssertTrue(Self.within(seconds: 3) { bed.chat.isInvalidated }, "the chat did not go")
        try settle()
        XCTAssertEqual(tox.said, ["1 stop", "notice"], "the STOP did not go before the leave")
        XCTAssertEqual(tox.stops, [Self.stop(of: 0xBC)])
        XCTAssertEqual(told.stops.count, 1, "the file was told stopped again")
    }

    // MARK: - The chat list

    /// Delete of a group in the chat list (the menu of its row, several chats at once) hands the whole of it to the
    /// groups submanager, which stops the group's files and tells their senders before it leaves the group: the list
    /// leaves nothing first. Before, it left the group first, and nobody could be told after.
    func testTheChatListDeletesAGroupThroughTheSubmanagerThatStopsItsFilesFirst() throws {
        let source = try ForumTopicWiringTests.source("Antidote/ChatListContent.swift")
        let body = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(of: "static func leaveAndRemove(_ chat: OCTChat,",
                                                                      in: source))
        try ForumTopicWiringTests.assertInOrder(body, [
            "KhandaqCommunity.willLeave(chat)",
            "AirLocalStore.shared.dropInviteMembers(",
            "submanagerGroups.removeAllMessages(in: chat, removeChat: true, leaveGroup: true)",
        ])
        XCTAssertFalse(body.contains("leaveGroup(withNumber:"), "the list leaves the group before its files stop")
        XCTAssertFalse(body.contains("leaveGroup: false"), "the group goes without its files stopped first")
    }

    // MARK: - Helpers

    /// The groups submanager of the app on a bed of its own, whose group has one member besides us, peer 1, with
    /// toxcore's stand-in and a folder of files of the test's own.
    private func start(groupName: String = "Tester 21.11", privacy: OCTToxGroupPrivacyState = .private) throws
        -> (GroupTestBed, DeleteStopTox, OCTSubmanagerGroups) {
        let bed = try GroupTestBed(peerName: "This phone", groupName: groupName, privacy: privacy)
        self.bed = bed
        let member = MembersTox.Peer(peerId: 1, key: Self.memberKey, name: "Member", role: .user, online: true)
        let members = MembersTox(real: bed.tox, selfKey: String(repeating: "5E", count: 32), peers: [member])
        let tox = DeleteStopTox(members: members, real: bed.tox)
        self.tox = tox
        let source = DeleteStopDataSource(tox: tox, realmManager: bed.realmManager,
                                          folder: bed.directory.appendingPathComponent("files").path)
        self.source = source
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        impl.setValue(source, forKey: "dataSource")
        self.impl = impl
        // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
        return (bed, tox, impl as AnyObject as! OCTSubmanagerGroups)
    }

    /// The id of a file: `byte` 32 times, in hex.
    private static func id(_ byte: UInt8) -> String {
        return String(repeating: String(format: "%02X", byte), count: 32)
    }

    /// The STOP of v1 of the file whose id is `byte` 32 times.
    private static func stop(of byte: UInt8) -> Data {
        return GroupFileAloneLog.stop(of: Data(repeating: byte, count: 32), version: 1)
    }

    /// The row of a member's file in the group, sent `age` ago: of `type`, with the id `id`; at `path` when here whole.
    @discardableResult
    private func memberFile(_ id: String, _ type: OCTMessageFileType, age: TimeInterval, path: String? = nil,
                            size: OCTToxFileSize = 3) throws -> OCTMessageAbstract {
        return try fileRow(id, type, age: age, path: path, size: size, member: true)
    }

    /// The row of a file of ours that goes to the group, `id`, and the place its send kept for a restart of the app.
    private func keptPlace(ofOurFile id: String) throws -> String {
        return try keptPlace(of: try fileRow(id, .loading, age: 60, path: nil, size: 3, member: false))
    }

    /// The place the send of our file of `row` kept for a restart of the app, in the profile.
    private func keptPlace(of row: OCTMessageAbstract) throws -> String {
        let bed = try XCTUnwrap(self.bed)
        let place = try XCTUnwrap(OCTNgcGroupFileTransfer.ownSendPlaceKey(groupChatIdHex: bed.chat.groupChatIdHex,
                                                                          msgIdHex: row.messageFile?.groupMsgIdHashHex))
        XCTAssertTrue(bed.realmManager.setNgcValue("64", forKey: place))
        return place
    }

    /// The row of a file `id` of `type`, sent `age` ago, a member's or ours, in the group's chat or in the chat
    /// `chatId`; at `path` when here whole. One of ours waits for a member with `pausedBy` .connection, queued with
    /// `pending`.
    @discardableResult
    private func fileRow(_ id: String, _ type: OCTMessageFileType, age: TimeInterval, path: String?,
                         size: OCTToxFileSize, member: Bool, pausedBy: OCTMessageFilePausedBy = .none,
                         pending: Bool = false, chatId: String? = nil) throws -> OCTMessageAbstract {
        let bed = try XCTUnwrap(self.bed)
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "photo.jpg"
        file.fileSize = size
        file.fileType = type
        file.pausedBy = pausedBy
        file.groupMsgIdHashHex = id
        if member {
            file.groupSenderPubkey = Self.memberKey
        }
        if let path = path {
            file.internalFilePath = path
        }
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chatId ?? bed.chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970 - age
        message.groupSenderPeerId = member ? 1 : 0
        message.groupPendingSend = pending
        message.messageFile = file
        bed.realmManager.add(message)
        return message
    }

    /// A file of ours of `size` bytes in the folder of the test, whose id is `byte` 32 times.
    private func ourFile(_ byte: UInt8, size: Int) throws -> String {
        let bed = try XCTUnwrap(self.bed)
        let folder = bed.directory.appendingPathComponent("files/ours", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let path = folder.appendingPathComponent("ours-\(byte).bin").path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: Data(repeating: byte, count: size)))
        return path
    }

    /// Peer 1 asks for the whole of our file of `chunks` chunks of v1, made here, whose id is `byte` 32 times.
    private func askWhole(ofOurFile byte: UInt8, chunks: Int, on transfer: OCTNgcGroupFileTransfer) throws {
        try askWhole(ofOurFile: byte, path: try ourFile(byte, size: Self.size(ofChunks: chunks)), on: transfer)
    }

    /// Peer 1 asks for the whole of our file at `path`, whose id is `byte` 32 times (a REQUEST of v1 for no chunk), in
    /// the group, under `group` when given: the transfer, which does not hold it, looks it up, as after a restart of
    /// the app, and sends it to that member alone.
    private func askWhole(ofOurFile byte: UInt8, path: String, group: OCTToxGroupNumber? = nil,
                          on transfer: OCTNgcGroupFileTransfer) throws {
        let bed = try XCTUnwrap(self.bed)
        transfer.sentFileLookupBlock = { _, _, reply in
            reply(path)
        }
        var request = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x14])
        request.append(Data(repeating: byte, count: 32))
        request.append(contentsOf: [0, 0, 0, 0])
        transfer.handleIncomingPacket(withGroupNumber: group ?? bed.group, peerId: 1,
                                      peerPublicKeyHex: Self.memberKey, data: request)
    }

    /// Each STOP the transfer hands on to a member alone, whether or not the leave lets it go: the block of the
    /// submanager runs after it as before.
    private func toldStops() throws -> GroupFileAloneLog {
        let transfer = try self.transfer()
        let told = GroupFileAloneLog()
        let send = transfer.sendPrivatePacketBlock
        transfer.sendPrivatePacketBlock = { group, peer, packet, error in
            told.add(packet, to: peer)
            return send?(group, peer, packet, error) ?? false
        }
        return told
    }

    /// A member's file here whole, of `chunks` chunks of v1, in the folder of the group's files, with its row: its id
    /// is `byte` 32 times.
    private func wholeFile(_ byte: UInt8, chunks: Int) throws -> String {
        let bed = try XCTUnwrap(self.bed)
        let chatId = try XCTUnwrap(bed.chat.groupChatIdHex).lowercased()
        let folder = bed.directory.appendingPathComponent("files/group/\(chatId)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let path = folder.appendingPathComponent("served-\(byte).bin").path
        let size = Self.size(ofChunks: chunks)
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: Data(repeating: byte, count: size)))
        try memberFile(Self.id(byte), .ready, age: Self.hour, path: path, size: OCTToxFileSize(size))
        return path
    }

    /// The serve of the member's file `id` at `path`, all its `chunks`, to peer 1, held by the pace of the transfer
    /// once its credit is spent (HeldPace): it sleeps there with a chunk taken.
    private func heldServe(_ id: String, path: String, chunks: Int) throws -> HeldPace {
        let transfer = try self.transfer()
        let pace = HeldPace()
        self.pace = pace
        pace.hold(transfer)
        try serve(id, path: path, chunks: chunks, on: transfer)
        XCTAssertTrue(Self.within(seconds: 10) { pace.sleeping.value }, "the serve did not reach the pace")
        return pace
    }

    /// The serve of the member's file `id` at `path` (wholeFile), all its `chunks`, to peer 1, which asked for them.
    private func serve(_ id: String, path: String, chunks: Int, on transfer: OCTNgcGroupFileTransfer) throws {
        let bed = try XCTUnwrap(self.bed)
        let size = UInt64(Self.size(ofChunks: chunks))
        let all = IndexSet(integersIn: 0 ..< chunks)
        transfer.serveTheirFile(atPath: path, groupNumber: bed.group, peerId: 1, msgIdHex: id, fileSize: size,
                                signedName: Data(), created: 0, tail: Data(), chunks: all)
    }

    /// The size of a file of `chunks` chunks of v1, its last one short.
    private static func size(ofChunks chunks: Int) -> Int {
        return chunks * chunkPayload - 100
    }

    /// The transfer of the submanager, set up, of the app's copy of the class.
    private func transfer() throws -> OCTNgcGroupFileTransfer {
        let impl = try XCTUnwrap(self.impl)
        _ = impl.perform(NSSelectorFromString("setupFileTransferIfNeeded"))
        let object = try XCTUnwrap(impl.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        return unsafeBitCast(object as AnyObject, to: OCTNgcGroupFileTransfer.self)
    }

    /// The queue of the transfer that the STOPs go through (sendQueue).
    private func stopQueue() throws -> DispatchQueue {
        let transfer = try self.transfer()
        return try XCTUnwrap(transfer.value(forKey: "sendQueue") as? DispatchQueue, "no queue of the transfer")
    }

    /// The ids of the files whose sends the transfer called off (cancelSendForMsgIdHex:), in lower case.
    private func cancelled() throws -> Set<String> {
        let transfer = try self.transfer()
        return try XCTUnwrap(transfer.value(forKey: "cancelledMsgIdHexes") as? Set<String>, "no sends called off")
    }

    /// Waits until what went to the queue of the transfer ran, and what it handed the main thread.
    private func settle() throws {
        let queue = try stopQueue()
        queue.sync {}
        let ran = expectation(description: "the main thread ran what the transfer handed it")
        DispatchQueue.main.async {
            ran.fulfill()
        }
        wait(for: [ran], timeout: 10)
        queue.sync {}
    }

    /// The rows of files of the group, of the app's copy of the class.
    private func fileRows() throws -> Int {
        let bed = try XCTUnwrap(self.bed)
        let rowClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageFile != nil",
                                    bed.chat.uniqueIdentifier)
        return Int(bed.realmManager.objects(with: rowClass, predicate: predicate)?.count ?? 0)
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
 Stands in for OCTTox in the groups submanager of a group with one member besides us, peer 1: toxcore lists the members
 MembersTox lists, finds the member by its key, and counts two confirmed peers, so that a leave waits for its notice
 (OCTGroupPendingLeaves); a number the test names gives the chat id it named (the group let us in again under it). What
 reaches it is kept in order: a STOP to a member alone, the notice of a leave and a leave; the bytes of the STOPs; and
 the chunks to peer 1, each with the number of the group it went under. Everything else goes to MembersTox, and on to
 the bed's Tox. The tox queue calls it; the test reads it on the main thread.
 */
private final class DeleteStopTox: NSObject {
    let members: MembersTox
    private let real: OCTTox
    private let notice: Data = OCTSubmanagerGroupsImpl.groupLeaveNoticePacket()
    private let lock = NSLock()
    private var kept: [String] = []
    private var stopPackets: [Data] = []
    private var chunkIndexes: [String] = []
    private var chunkFiles: [UInt8] = []
    private var chunkGroups: [OCTToxGroupNumber] = []
    private var chatIds: [OCTToxGroupNumber: String] = [:]

    init(members: MembersTox, real: OCTTox) {
        self.members = members
        self.real = real
        super.init()
    }

    /// From here on the number `group` names the group whose chat id is `chatId`, as once the group lets us in again.
    func name(_ group: OCTToxGroupNumber, chatId: String) {
        locked { chatIds[group] = chatId }
    }

    /// The STOPs, the notices of a leave and the leaves, in the order they reached toxcore: "1 stop", "notice",
    /// "leave".
    var said: [String] {
        return locked { kept }
    }

    /// The STOPs that reached toxcore, in order.
    var stops: [Data] {
        return locked { stopPackets }
    }

    /// The chunks that went to peer 1, each by its index, in order.
    var chunks: [String] {
        return locked { chunkIndexes }
    }

    /// How many chunks of the file whose id is `byte` 32 times went to peer 1.
    func chunks(of byte: UInt8) -> Int {
        return locked { chunkFiles.filter { $0 == byte }.count }
    }

    /// How many chunks of the file whose id is `byte` 32 times went to peer 1 under the group number `group`.
    func chunks(of byte: UInt8, inGroup group: OCTToxGroupNumber) -> Int {
        return locked { zip(chunkFiles, chunkGroups).filter { $0.0 == byte && $0.1 == group }.count }
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    @objc(groupPeerIdForPublicKeyHex:groupNumber:error:)
    func groupPeerId(publicKeyHex: String, groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        return members.peers.first { $0.key.caseInsensitiveCompare(publicKeyHex) == .orderedSame }?.peerId ?? UInt32.max
    }

    @objc(groupChatIdHexForGroupNumber:error:)
    func groupChatIdHex(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        if let chatId = locked({ chatIds[groupNumber] }) {
            return chatId
        }
        do {
            return try real.groupChatIdHex(forGroupNumber: groupNumber)
        }
        catch let failure as NSError {
            error?.pointee = failure
            return nil
        }
    }

    /// Us and the member, both confirmed.
    @objc(groupPeerCountForGroupNumber:error:)
    func groupPeerCount(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        return 2
    }

    @objc(groupSendCustomPrivatePacket:groupNumber:peerId:lossless:error:)
    func groupSendCustomPrivatePacket(_ data: Data, groupNumber: OCTToxGroupNumber, peerId: UInt32, lossless: Bool,
                                      error: NSErrorPointer) -> Bool {
        let kind = GroupFileAloneLog.kind(of: data)
        locked {
            if kind == "stop" {
                kept.append("\(peerId) stop")
                stopPackets.append(data)
            }
            else if peerId == 1, Int(kind) != nil {
                chunkIndexes.append(kind)
                chunkFiles.append(data[data.startIndex + 8])
                chunkGroups.append(groupNumber)
            }
        }
        return true
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool,
                               error: NSErrorPointer) -> Bool {
        if data == notice {
            locked { kept.append("notice") }
        }
        return true
    }

    @objc(groupLeaveWithGroupNumber:partMessage:error:)
    func groupLeave(groupNumber: OCTToxGroupNumber, partMessage: String?, error: NSErrorPointer) -> Bool {
        locked { kept.append("leave") }
        do {
            try real.groupLeave(withGroupNumber: groupNumber, partMessage: partMessage)
            return true
        }
        catch let failure as NSError {
            error?.pointee = failure
            return false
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

/// The clock and the sleeps of the pace of a transfer, held: the clock stands still but for the sleeps, and a sleep
/// waits until open(), 10 s at most. A serve so sends the chunks the credit of the pace takes, then sleeps.
private final class HeldPace {
    private let clock = GroupFileStopValue<UInt64>(1_000_000)
    private let opened = GroupFileStopValue(false)
    private let gate = DispatchSemaphore(value: 0)
    /// Whether a send slept in the pace.
    let sleeping = GroupFileStopValue(false)

    func hold(_ transfer: OCTNgcGroupFileTransfer) {
        let clock = self.clock
        let opened = self.opened
        let gate = self.gate
        let sleeping = self.sleeping
        transfer.nowMsBlock = {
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

    func open() {
        opened.value = true
        gate.signal()
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with toxcore's stand-in, and a folder of
/// the test's own for the files of the group.
private final class DeleteStopDataSource: NSObject {
    private let tox: NSObject
    private let realmManager: OCTRealmManager
    private let files: DeleteStopFolder
    private let notificationCenter = NotificationCenter()

    init(tox: NSObject, realmManager: OCTRealmManager, folder: String) {
        self.tox = tox
        self.realmManager = realmManager
        self.files = DeleteStopFolder(path: folder)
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
private final class DeleteStopFolder: NSObject {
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
