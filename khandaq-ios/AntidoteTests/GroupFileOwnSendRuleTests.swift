// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5): a send of a file
 of ours in chunks that rule 7 decides for goes to members alone, from the first packet rule 7 decides at to the end of
 the send, and nothing of it to the group: to each member online the rule lets the file go to, at the pace of one member
 each. A member it goes to for the first time in the send, or again once it was gone or stopped the file, gets its
 BEGIN, its 02 52 and what goes with them alone before its next chunk. The privacy of the group is read and the rule
 asked before each packet and again as the pace lets it go: a group that turns private, or a rule that comes to decide,
 sends to members alone from the next packet, one that waited for the pace too; a group that turns public, or a rule
 that no longer decides, sends on alone to each member online; a member the rule no longer lets the file go to gets
 nothing more of it, and its BEGIN first should the rule let the file go to it again. A member that stopped the file
 gets nothing more of it until it asks for it again, and once each member left stopped it the send ends as one that
 went whole. With no member to go to for 5 s it ends as one with no member, and sent again it goes on from the chunk it
 reached. A file of ours of one packet goes so too, as its BEGIN, its 02 52 and its one chunk, once rule 7 decides for
 it as its send starts or before its 01 11 goes; else its 01 11 goes to the group, as before (29.12.2026).

 The transfer of objcTox on a bed of its own (OwnSendBed): group 0, private unless a test says otherwise; the members
 online, each with the key its peer id names (A at peer 1 and B at peer 2), as toxcore says at that moment; a rule 7
 of the test (OwnSendTestRule); its clock, which moves by its own sleeps. A and B take turns, A first: a hook on a
 packet to A runs before the packet of the same chunk to B.
 */
final class GroupFileOwnSendRuleTests: XCTestCase {
    /// Five chunks, the last of 100 bytes.
    private static let size = 4 * GroupFileTransferBed.chunkPayload + 100
    /// The whole send to a member alone: its BEGIN, its 02 52 and its chunks.
    private static let whole = ["begin", "02 52", "0", "1", "2", "3", "4"]
    /// A file of one packet, and the whole of it to a member alone: its BEGIN, its 02 52 and its one chunk.
    private static let onePacket = 20_000
    private static let wholeOfOnePacket = ["begin", "02 52", "0"]
    private static let noMember = 5
    private var folder: URL!

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("own-send-rule-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDown() {
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    /// While rule 7 decides, our file goes to each member online the rule lets it go to, alone: its BEGIN, its 02 52
    /// and what goes with them first, then each chunk; nothing of it goes to the group or to a member the rule does not
    /// let it go to. Its offer is told once as one that went to members alone, and once for each member with its BEGIN.
    func testWhileRule7DecidesOurFileGoesAloneToEachMemberItLetsItGoToAndNothingOfItToTheGroup() throws {
        let bed = try ruled(admitting: [OwnSendBed.a])

        let ended = bed.send(try written())

        XCTAssertEqual(ended?.sent, true, "the file did not go")
        XCTAssertEqual(bed.alone.kinds(to: 1), Self.whole)
        XCTAssertEqual(bed.alone.kinds(to: 2), [], "the file went to a member the rule does not let it go to")
        XCTAssertEqual(bed.toGroup, [], "the file went to the group")
        XCTAssertEqual(bed.offersTo, [1], "the BEGIN to the member was not told")
        XCTAssertEqual(bed.offersAlone, 1, "the offer to members alone was not told once")
        XCTAssertEqual(bed.offersToGroup, 0, "an offer to the group was told")
    }

    /// A member the rule lets the file go to that comes online in the middle of the send gets its BEGIN, its 02 52 and
    /// what goes with them alone before its next chunk, and the chunks from there.
    func testAMemberThatComesOnlineInTheMiddleOfTheSendGetsItsBeginBeforeItsNextChunk() throws {
        let bed = try ruled(admitting: [OwnSendBed.a, OwnSendBed.b])
        bed.goOffline(peer: 2)
        bed.alone.on("1", to: 1) { [unowned bed] in
            bed.goOnline(peer: 2, key: OwnSendBed.b)
        }

        XCTAssertEqual(bed.send(try written())?.sent, true, "the file did not go")

        XCTAssertEqual(bed.alone.kinds(to: 1), Self.whole)
        XCTAssertEqual(bed.alone.kinds(to: 2), ["begin", "02 52", "2", "3", "4"],
                       "the member that came online did not get its BEGIN before its next chunk")
        XCTAssertEqual(bed.offersTo, [1, 2])
        XCTAssertEqual(bed.toGroup, [], "the file went to the group")
    }

    /// A member that goes in the middle of the send and comes back gets its BEGIN, its 02 52 and what goes with them
    /// again before its next chunk.
    func testAMemberThatGoesAndComesBackInTheMiddleOfTheSendGetsItsBeginAgain() throws {
        let bed = try ruled(admitting: [OwnSendBed.a, OwnSendBed.b])
        bed.alone.on("1", to: 2) { [unowned bed] in
            bed.goOffline(peer: 2)
        }
        bed.alone.on("2", to: 1) { [unowned bed] in
            bed.goOnline(peer: 2, key: OwnSendBed.b)
        }

        XCTAssertEqual(bed.send(try written())?.sent, true, "the file did not go")

        XCTAssertEqual(bed.alone.kinds(to: 2), ["begin", "02 52", "0", "1", "begin", "02 52", "3", "4"],
                       "the member that came back did not get its BEGIN again before its next chunk")
        XCTAssertEqual(bed.alone.kinds(to: 1), Self.whole)
    }

    /// A member that stops our file (STOP) gets nothing more of it from its next packet, while the others get it; once
    /// it asks for it again, it gets its BEGIN, its 02 52 and what goes with them again before its next chunk.
    func testAMemberThatStopsOurFileGetsNothingMoreUntilItAsksAgainThenItsBeginFirst() throws {
        let bed = try ruled(admitting: [OwnSendBed.a, OwnSendBed.b])
        bed.alone.on("2", to: 1) { [unowned bed] in
            bed.stop(from: 2)
        }
        bed.alone.on("3", to: 1) { [unowned bed] in
            bed.asksAgain(from: 2)
        }

        XCTAssertEqual(bed.send(try written())?.sent, true, "the file did not go")

        XCTAssertEqual(bed.alone.kinds(to: 2), ["begin", "02 52", "0", "1", "begin", "02 52", "4"],
                       "the member that stopped the file got more of it, or not its BEGIN once it asked again")
        XCTAssertEqual(bed.alone.kinds(to: 1), Self.whole)
        XCTAssertEqual(bed.toGroup, [], "the file went to the group")
    }

    /// Once each member it goes to stopped our file, nothing more of it goes and the send ends as one that went whole.
    func testOnceEachMemberItGoesToStoppedOurFileTheSendEndsAsSent() throws {
        let bed = try ruled(admitting: [OwnSendBed.a])
        bed.alone.on("0", to: 1) { [unowned bed] in
            bed.stop(from: 1)
        }

        let ended = bed.send(try written())

        XCTAssertEqual(ended?.sent, true, "the send did not end as one that went whole")
        XCTAssertEqual(bed.alone.kinds(to: 1), ["begin", "02 52", "0"],
                       "the file went on to the member that stopped it")
        XCTAssertEqual(bed.alone.kinds(to: 2), [])
        XCTAssertEqual(bed.toGroup, [])
    }

    /// With no member online the rule lets our file go to, nothing of it goes, to the group or to any member, and after
    /// 5 s the send ends as one with no member.
    func testWithNoMemberOnlineItGoesToOurFileWaits5SecondsAndEndsWithNoMember() throws {
        let bed = try ruled(admitting: [OwnSendBed.c])
        let start = bed.now

        let ended = bed.send(try written())

        XCTAssertEqual(ended?.sent, false, "the file went")
        XCTAssertEqual(ended?.error?.code, Self.noMember, "it did not end as one with no member")
        XCTAssertGreaterThanOrEqual(bed.now - start, 5_000, "it did not wait 5 s for a member")
        XCTAssertEqual(bed.alone.all.count, 0, "a packet of the file went to a member")
        XCTAssertEqual(bed.toGroup, [], "the file went to the group")
        XCTAssertEqual(bed.offersAlone + bed.offersToGroup, 0, "an offer was told")
    }

    /// Once no member online is one our file goes to in the middle of the send, it ends as one with no member after
    /// 5 s; sent again once that member is back, it goes on from the chunk it reached, its BEGIN first.
    func testSentAgainOnceItsMemberIsBackOurFileGoesOnFromTheChunkItReachedItsBeginFirst() throws {
        let bed = try ruled(admitting: [OwnSendBed.a])
        let path = try written()
        var away: UInt64 = 0
        bed.alone.on("1", to: 1) { [unowned bed] in
            bed.goOffline(peer: 1)
            away = bed.now
        }

        let ended = bed.send(path)

        XCTAssertEqual(ended?.sent, false, "the file went")
        XCTAssertEqual(ended?.error?.code, Self.noMember, "it did not end as one with no member")
        XCTAssertGreaterThanOrEqual(bed.now - away, 5_000, "it did not wait 5 s for a member")
        XCTAssertEqual(bed.alone.kinds(to: 1), ["begin", "02 52", "0", "1"])
        XCTAssertEqual(bed.alone.kinds(to: 2), [], "the file went to a member the rule does not let it go to")
        XCTAssertEqual(bed.toGroup, [], "the file went to the group")

        bed.goOnline(peer: 1, key: OwnSendBed.a)
        bed.alone.forget()
        XCTAssertEqual(bed.send(path)?.sent, true, "the file did not go again")
        XCTAssertEqual(bed.alone.kinds(to: 1), ["begin", "02 52", "2", "3", "4"],
                       "sent again, it did not go on from the chunk it reached, its BEGIN first")
        XCTAssertEqual(bed.toGroup, [], "the file went to the group")
    }

    /// Our file goes to the group while the group's privacy does not read as private; once it does, in the middle of
    /// the send, the file goes from its next packet to members alone, each the rule lets it go to with its BEGIN first.
    func testOnceTheGroupTurnsPrivateInTheMiddleOfTheSendOurFileGoesAloneFromItsNextPacket() throws {
        let bed = try ruled(admitting: [OwnSendBed.a])
        bed.setPrivate(false)
        bed.onGroup("1") { [unowned bed] in
            bed.setPrivate(true)
        }

        XCTAssertEqual(bed.send(try written())?.sent, true, "the file did not go")

        XCTAssertEqual(bed.toGroup, ["begin", "02 52", "0", "1"], "the file went on to the group")
        XCTAssertEqual(bed.alone.kinds(to: 1), ["begin", "02 52", "2", "3", "4"],
                       "the file did not go alone from its next packet, its BEGIN first")
        XCTAssertEqual(bed.alone.kinds(to: 2), [], "the file went to a member the rule does not let it go to")
        XCTAssertEqual(bed.offersToGroup, 1)
    }

    /// Once the group's privacy no longer reads as private in the middle of the send, our file goes on alone to each
    /// member online, a member it did not go to with its BEGIN first, and nothing of it to the group.
    func testOnceTheGroupTurnsPublicInTheMiddleOfTheSendOurFileGoesOnAloneToEachMemberOnline() throws {
        let bed = try ruled(admitting: [OwnSendBed.a])
        bed.alone.on("1", to: 1) { [unowned bed] in
            bed.setPrivate(false)
        }

        XCTAssertEqual(bed.send(try written())?.sent, true, "the file did not go")

        XCTAssertEqual(bed.alone.kinds(to: 1), Self.whole)
        XCTAssertEqual(bed.alone.kinds(to: 2), ["begin", "02 52", "2", "3", "4"],
                       "the file did not go on to each member online, its BEGIN first")
        XCTAssertEqual(bed.toGroup, [], "the file went to the group")
    }

    /// Once rule 7 no longer decides in the middle of the send, as once this device holds the group's history for new
    /// members Visible, our file goes on alone to each member online, and nothing of it to the group.
    func testOnceRule7NoLongerDecidesInTheMiddleOfTheSendOurFileGoesOnAloneToEachMemberOnline() throws {
        let bed = try ruled(admitting: [OwnSendBed.a])
        bed.alone.on("1", to: 1) { [unowned bed] in
            bed.rule.deciding = false
        }

        XCTAssertEqual(bed.send(try written())?.sent, true, "the file did not go")

        XCTAssertEqual(bed.alone.kinds(to: 1), Self.whole)
        XCTAssertEqual(bed.alone.kinds(to: 2), ["begin", "02 52", "2", "3", "4"],
                       "the file did not go on to each member online, its BEGIN first")
        XCTAssertEqual(bed.toGroup, [], "the file went to the group")
    }

    /// Once rule 7 decides in the middle of the send, as once this device no longer holds the group's history for new
    /// members Visible, our file goes from its next packet to members alone, each the rule lets it go to.
    func testOnceRule7DecidesInTheMiddleOfTheSendOurFileGoesAloneFromItsNextPacket() throws {
        let bed = try ruled(admitting: [OwnSendBed.a])
        bed.rule.deciding = false
        bed.onGroup("1") { [unowned bed] in
            bed.rule.deciding = true
        }

        XCTAssertEqual(bed.send(try written())?.sent, true, "the file did not go")

        XCTAssertEqual(bed.toGroup, ["begin", "02 52", "0", "1"], "the file went on to the group")
        XCTAssertEqual(bed.alone.kinds(to: 1), ["begin", "02 52", "2", "3", "4"],
                       "the file did not go alone from its next packet, its BEGIN first")
        XCTAssertEqual(bed.alone.kinds(to: 2), [], "the file went to a member the rule does not let it go to")
    }

    /// A member the rule no longer lets our file go to in the middle of the send, as one banned there, gets nothing
    /// more of it from its next packet; the others get it whole.
    func testAMemberTheRuleNoLongerLetsOurFileGoToInTheMiddleOfTheSendGetsNothingMore() throws {
        let bed = try ruled(admitting: [OwnSendBed.a, OwnSendBed.b])
        bed.alone.on("2", to: 1) { [unowned bed] in
            bed.rule.drop(OwnSendBed.b)
        }

        XCTAssertEqual(bed.send(try written())?.sent, true, "the file did not go")

        XCTAssertEqual(bed.alone.kinds(to: 2), ["begin", "02 52", "0", "1"],
                       "the file went on to a member the rule no longer lets it go to")
        XCTAssertEqual(bed.alone.kinds(to: 1), Self.whole)
        XCTAssertEqual(bed.toGroup, [], "the file went to the group")
    }

    /// A member the rule no longer lets our file go to gets its BEGIN, its 02 52 and what goes with them again before
    /// its next chunk once our file goes to it again, as once the rule no longer decides.
    func testAMemberTheRuleLetsOurFileGoToAgainGetsItsBeginAgain() throws {
        let bed = try ruled(admitting: [OwnSendBed.a, OwnSendBed.b])
        bed.alone.on("1", to: 1) { [unowned bed] in
            bed.rule.drop(OwnSendBed.b)
        }
        bed.alone.on("3", to: 1) { [unowned bed] in
            bed.rule.deciding = false
        }

        XCTAssertEqual(bed.send(try written())?.sent, true, "the file did not go")

        XCTAssertEqual(bed.alone.kinds(to: 2), ["begin", "02 52", "0", "begin", "02 52", "4"],
                       "the member the file went to again did not get its BEGIN again before its next chunk")
        XCTAssertEqual(bed.alone.kinds(to: 1), Self.whole)
        XCTAssertEqual(bed.toGroup, [], "the file went to the group")
    }

    /// Once the group's privacy reads as private while a packet of our file to the group waits for its pace, that
    /// packet goes to members alone, each the rule lets the file go to with its BEGIN first, and nothing more of the
    /// file goes to the group.
    func testOnceTheGroupTurnsPrivateWhileOurPacketWaitsForItsPaceItGoesAlone() throws {
        let bed = try ruled(admitting: [OwnSendBed.a])
        bed.setPrivate(false)
        var waited: [String]?
        bed.onSleep { [unowned bed] in
            waited = bed.toGroup
            bed.setPrivate(true)
        }

        XCTAssertEqual(bed.send(try written())?.sent, true, "the file did not go")

        let before = try XCTUnwrap(waited, "no packet of the file waited for its pace")
        let next = (before.last.flatMap { Int($0) } ?? -1) + 1
        XCTAssertLessThanOrEqual(next, 4, "the packet that waited for its pace was not a chunk of the file")
        XCTAssertEqual(bed.toGroup, before, "the packet that waited for its pace went to the group")
        let rest = next <= 4 ? (next ... 4).map { String($0) } : []
        XCTAssertEqual(bed.alone.kinds(to: 1), ["begin", "02 52"] + rest,
                       "the packet that waited for its pace did not go alone, its BEGIN first")
        XCTAssertEqual(bed.alone.kinds(to: 2), [], "the file went to a member the rule does not let it go to")
    }

    /// Where rule 7 does not decide, in a group whose privacy does not read as private or by the rule itself, our file
    /// goes to the group as before, with one offer to the group, and nothing of it to a member alone.
    func testWhereRule7DoesNotDecideOurFileGoesToTheGroup() throws {
        for publicGroup in [true, false] {
            let bed = try ruled(admitting: [OwnSendBed.a])
            if publicGroup {
                bed.setPrivate(false)
            } else {
                bed.rule.deciding = false
            }

            XCTAssertEqual(bed.send(try written())?.sent, true, "the file did not go")

            let which = publicGroup ? "a public group" : "a rule that does not decide"
            XCTAssertEqual(bed.toGroup, Self.whole, "\(which): the file did not go to the group")
            XCTAssertEqual(bed.alone.all.count, 0, "\(which): a packet of the file went to a member alone")
            XCTAssertEqual(bed.offersToGroup, 1, "\(which): the offer to the group was not told once")
            XCTAssertEqual(bed.offersAlone, 0, "\(which): an offer to members alone was told")
        }
    }

    // MARK: - A file of ours of one packet (29.12.2026)

    /// While rule 7 decides, our file of one packet goes as a file in chunks goes: to each member online the rule lets
    /// it go to, alone, as its BEGIN, its 02 52 and its one chunk; nothing of it goes to the group.
    func testWhileRule7DecidesOurFileOfOnePacketGoesAloneAsItsBeginAndItsOneChunk() throws {
        let bed = try ruled(admitting: [OwnSendBed.a])

        let ended = bed.send(try writtenOfOnePacket())

        XCTAssertEqual(ended?.sent, true, "the file did not go")
        XCTAssertEqual(bed.alone.kinds(to: 1), Self.wholeOfOnePacket,
                       "the file did not go alone as its BEGIN, its 02 52 and its one chunk")
        XCTAssertEqual(bed.alone.kinds(to: 2), [], "the file went to a member the rule does not let it go to")
        XCTAssertEqual(bed.toGroup, [], "the file went to the group")
        XCTAssertEqual(bed.offersTo, [1], "the BEGIN to the member was not told")
        XCTAssertEqual(bed.offersAlone, 1, "the offer to members alone was not told once")
        XCTAssertEqual(bed.offersToGroup, 0, "an offer to the group was told")
    }

    /// Where rule 7 does not decide, in a group whose privacy does not read as private or by the rule itself, our file
    /// of one packet goes to the group as before: its 01 11, then its 02 52, with one offer to the group.
    func testWhereRule7DoesNotDecideOurFileOfOnePacketGoesToTheGroupAsBefore() throws {
        for publicGroup in [true, false] {
            let bed = try ruled(admitting: [OwnSendBed.a])
            if publicGroup {
                bed.setPrivate(false)
            } else {
                bed.rule.deciding = false
            }

            XCTAssertEqual(bed.send(try writtenOfOnePacket())?.sent, true, "the file did not go")

            let which = publicGroup ? "a public group" : "a rule that does not decide"
            XCTAssertEqual(bed.toGroup, ["single", "02 52"], "\(which): the file did not go to the group")
            XCTAssertEqual(bed.alone.all.count, 0, "\(which): a packet of the file went to a member alone")
            XCTAssertEqual(bed.offersToGroup, 1, "\(which): the offer to the group was not told once")
            XCTAssertEqual(bed.offersAlone, 0, "\(which): an offer to members alone was told")
        }
    }

    /// Once the group's privacy reads as private after the send of our file of one packet started, before its 01 11
    /// goes, the 01 11 goes nowhere: the file goes alone, as its BEGIN, its 02 52 and its one chunk, to each member the
    /// rule lets it go to.
    func testOnceTheGroupTurnsPrivateBeforeOurFileOfOnePacketGoesItGoesAlone() throws {
        let bed = try ruled(admitting: [OwnSendBed.a])
        bed.setPrivate(false)
        let made = GroupFileStopValue(false)
        // The 02 52 of the 01 11 is made before the 01 11 waits for its pace: the group turns private there.
        bed.transfer.ownFileSignatureBlock = { [unowned bed] _, _, _, offer, _ in
            let bytes = [UInt8](offer)
            if !made.value, bytes.count > 7, bytes[7] == 0x11 {
                made.value = true
                bed.setPrivate(true)
            }
            return OwnSendBed.signature
        }

        XCTAssertEqual(bed.send(try writtenOfOnePacket())?.sent, true, "the file did not go")

        XCTAssertTrue(made.value, "the send did not start as one of a 01 11 to the group")
        XCTAssertEqual(bed.toGroup, [], "the 01 11 went to the group")
        XCTAssertEqual(bed.alone.kinds(to: 1), Self.wholeOfOnePacket,
                       "the file did not go alone as its BEGIN, its 02 52 and its one chunk")
        XCTAssertEqual(bed.alone.kinds(to: 2), [], "the file went to a member the rule does not let it go to")
        XCTAssertEqual(bed.offersToGroup, 0, "an offer to the group was told")
        XCTAssertEqual(bed.offersAlone, 1, "the offer to members alone was not told once")
    }

    /// With no member online the rule lets our file of one packet go to, nothing of it goes, to the group or to any
    /// member, and after 5 s the send ends as one with no member, as one of a file in chunks does.
    func testWithNoMemberOnlineItGoesToOurFileOfOnePacketEndsWithNoMember() throws {
        let bed = try ruled(admitting: [OwnSendBed.c])
        let start = bed.now

        let ended = bed.send(try writtenOfOnePacket())

        XCTAssertEqual(ended?.sent, false, "the file went")
        XCTAssertEqual(ended?.error?.code, Self.noMember, "it did not end as one with no member")
        XCTAssertGreaterThanOrEqual(bed.now - start, 5_000, "it did not wait 5 s for a member")
        XCTAssertEqual(bed.alone.all.count, 0, "a packet of the file went to a member")
        XCTAssertEqual(bed.toGroup, [], "the file went to the group")
        XCTAssertEqual(bed.offersAlone + bed.offersToGroup, 0, "an offer was told")
    }

    /// A bed whose transfer takes rule 7 for a send of a file of ours, the rule letting the file go to the members of
    /// `keys`; it fails the test before that rule.
    private func ruled(admitting keys: Set<String>) throws -> OwnSendBed {
        let bed = OwnSendBed(admitting: keys)
        return try XCTUnwrap(bed.takesTheRule ? bed : nil, "the transfer takes no rule 7 for a send of a file of ours")
    }

    /// A file of five chunks in the folder of the test.
    private func written() throws -> String {
        let path = folder.appendingPathComponent("talk.m4a").path
        try GroupFileTransferBed.content(count: Self.size, multiplier: 29, offset: 5)
            .write(to: URL(fileURLWithPath: path))
        return path
    }

    /// A file of one packet in the folder of the test.
    private func writtenOfOnePacket() throws -> String {
        let path = folder.appendingPathComponent("hello.m4a").path
        try GroupFileTransferBed.content(count: Self.onePacket, multiplier: 31, offset: 7)
            .write(to: URL(fileURLWithPath: path))
        return path
    }
}

/// A rule 7 of a test (OCTNgcOwnSendRule): it decides in a group whose privacy reads as private while `deciding` says
/// so, and lets the file go to the members whose keys it holds. Any thread.
final class OwnSendTestRule: NSObject, OCTNgcOwnSendRule {
    private let lock = NSLock()
    private var decidingNow = true
    private var keys: Set<String>

    init(admitting keys: Set<String>) {
        self.keys = Set(keys.map { $0.uppercased() })
        super.init()
    }

    var deciding: Bool {
        get {
            return locked { decidingNow }
        }
        set {
            locked { decidingNow = newValue }
        }
    }

    /// From here on the rule does not let the file go to the member of `key`.
    func drop(_ key: String) {
        locked { _ = keys.remove(key.uppercased()) }
    }

    func decides(privateGroup: Bool) -> Bool {
        return privateGroup && deciding
    }

    func admits(memberKey: String?) -> Bool {
        guard let key = memberKey?.uppercased() else {
            return false
        }
        return locked { keys.contains(key) }
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer {
            lock.unlock()
        }
        return body()
    }
}

/// What a transfer asks for the group a number names and the key a peer id names (groupChatIdHexBlock), as Swift
/// calls it.
private typealias OwnSendChatIdAt = @convention(block) (UInt32, UInt32, AutoreleasingUnsafeMutablePointer<NSString?>?)
    -> NSString?

/// A transfer of objcTox that sends files of ours to group 0 under rule 7 of a test (OwnSendTestRule): what it sends
/// the group, by kind ("begin", "02 52", a chunk by its index), and what it sends a member alone (GroupFileAloneLog);
/// the offers it tells; the privacy of the group and the members online, each with the key its peer id names, which
/// the test sets: A at peer 1 and B at peer 2; the 02 52 of each file of ours; its clock, which moves by its sleeps
/// alone.
private final class OwnSendBed {
    static let a = String(repeating: "A1", count: 32)
    static let b = String(repeating: "B2", count: 32)
    /// A member that is never online.
    static let c = String(repeating: "C3", count: 32)
    static let chatId = String(repeating: "E7", count: 32)
    /// The id of our file, in hex.
    static let fileHex = String(repeating: "5d", count: 32)
    /// The 02 52 of our file, as the app makes it: its magic, its version and id, and bytes of its own.
    static let signature = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x02, 0x52]) + Data(repeating: 0x5D, count: 32)
        + Data(repeating: 0x07, count: 96)

    let rule: OwnSendTestRule
    let alone = GroupFileAloneLog()
    /// Whether the transfer takes the blocks of rule 7 for a send of a file of ours.
    private(set) var takesTheRule = false
    private(set) var transfer: OCTNgcGroupFileTransfer!
    private let lock = NSLock()
    private var clock: UInt64 = 1_000_000
    private var members: [UInt32: String] = [1: OwnSendBed.a, 2: OwnSendBed.b]
    private var privacyPrivate = true
    private var groupLog: [String] = []
    private var groupHooks: [String: () -> Void] = [:]
    private var sleepHook: (() -> Void)?
    private var groupOffers = 0
    private var aloneOffers = 0
    private var memberOffers: [UInt32] = []

    init(admitting keys: Set<String>) {
        rule = OwnSendTestRule(admitting: keys)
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
        transfer.sleepMsBlock = { [weak self] ms in self?.slept(ms: ms) }
        transfer.sendPrivatePacketBlock = { _, peer, packet, _ in
            alone.add(packet, to: peer)
            return true
        }
        transfer.memberToSendToBlock = { [weak self] _ in !(self?.online.isEmpty ?? true) }
        transfer.memberKeysToSendToBlock = { [weak self] _ in Set(self?.online.values.map { $0 } ?? []) }
        transfer.offerSentBlock = { [weak self] _, _, _ in
            self?.toldToGroup()
        }
        transfer.privateOfferSentBlock = { [weak self] _, peer, _ in
            self?.told(to: peer)
        }
        transfer.ownFileSignatureBlock = { _, _, _, _, _ in OwnSendBed.signature }
        let chatIdAt: OwnSendChatIdAt = { [weak self] group, peer, key in
            key?.pointee = self?.online[peer].map { $0 as NSString }
            return group == 0 ? OwnSendBed.chatId as NSString : nil
        }
        transfer.setValue(unsafeBitCast(chatIdAt, to: AnyObject.self), forKey: "groupChatIdHexBlock")
        // KHANDAQ (GRP-28, rule 7): the blocks a transfer before them does not take.
        if transfer.responds(to: #selector(setter: OCTNgcGroupFileTransfer.ownSendRuleBlock)) {
            let rule = self.rule
            transfer.ownSendRuleBlock = { _, _ in rule }
            transfer.groupReadsPrivateBlock = { [weak self] _ in self?.readsPrivate ?? false }
            transfer.membersOnlineBlock = { [weak self] _ in
                self?.online.reduce(into: [NSNumber: String]()) { $0[NSNumber(value: $1.key)] = $1.value }
            }
            transfer.offerSentAloneBlock = { [weak self] _, _, _ in
                self?.toldAlone()
            }
            takesTheRule = true
        }
        self.transfer = transfer
    }

    /// What went to the group, by kind.
    var toGroup: [String] {
        return locked { groupLog }
    }

    /// The offers told as ones that went to the group (offerSentBlock), as ones that went to members alone
    /// (offerSentAloneBlock), and with the BEGIN to each member alone (privateOfferSentBlock), by its peer id.
    var offersToGroup: Int {
        return locked { groupOffers }
    }

    var offersAlone: Int {
        return locked { aloneOffers }
    }

    var offersTo: [UInt32] {
        return locked { memberOffers }
    }

    var now: UInt64 {
        return locked { clock }
    }

    /// The members online, each by its peer id with its key.
    var online: [UInt32: String] {
        return locked { members }
    }

    /// Whether the privacy of the group reads as private now.
    var readsPrivate: Bool {
        return locked { privacyPrivate }
    }

    /// From here on the member of `key` is online at `peer`.
    func goOnline(peer: UInt32, key: String) {
        locked { members[peer] = key }
    }

    /// From here on the peer id `peer` names no member online.
    func goOffline(peer: UInt32) {
        locked { _ = members.removeValue(forKey: peer) }
    }

    /// From here on the privacy of the group reads as private, or not.
    func setPrivate(_ privateGroup: Bool) {
        locked { privacyPrivate = privateGroup }
    }

    /// `hook` runs as a packet of `kind` goes to the group, the next time one does: once it is counted, before its send
    /// returns.
    func onGroup(_ kind: String, _ hook: @escaping () -> Void) {
        locked { groupHooks[kind] = hook }
    }

    /// `hook` runs as the transfer sleeps the next time, before its clock moves: as a packet waits for its pace.
    func onSleep(_ hook: @escaping () -> Void) {
        locked { sleepHook = hook }
    }

    /// The transfer slept `ms`: its clock moves by them, after the hook of its sleep.
    private func slept(ms: UInt64) {
        let hook: (() -> Void)? = locked {
            defer { sleepHook = nil }
            return sleepHook
        }
        hook?()
        locked { clock += ms }
    }

    /// A STOP of our file from the member at `peer`, to this device alone, with the key the peer id names now.
    func stop(from peer: UInt32) {
        transfer.handleIncomingStop(withGroupNumber: 0, peerId: peer, peerPublicKeyHex: online[peer],
                                    data: GroupFileAloneLog.stop(of: OwnSendBed.id(of: OwnSendBed.fileHex),
                                                                 version: 1))
    }

    /// The member at `peer` asks for our file again, as its REQUEST does.
    func asksAgain(from peer: UInt32) {
        transfer.memberAsksAgainForFile(withGroupNumber: 0, msgIdHex: OwnSendBed.fileHex,
                                        peerPublicKeyHex: online[peer])
    }

    /// Sends the file at `path` as our file (fileHex): whether it went and the error it ended with, or nil when it did
    /// not end in 30 s.
    func send(_ path: String) -> (sent: Bool, error: NSError?)? {
        var result: (sent: Bool, error: NSError?)?
        transfer.sendFile(atPath: path, groupNumber: 0, msgIdHex: OwnSendBed.fileHex, offered: nil,
                          progress: nil) { success, error in
            result = (success, error.map { $0 as NSError })
        }
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 30) { result != nil }, "the send did not end")
        return result
    }

    private func toldToGroup() {
        locked { groupOffers += 1 }
    }

    private func toldAlone() {
        locked { aloneOffers += 1 }
    }

    private func told(to peer: UInt32) {
        locked { memberOffers.append(peer) }
    }

    private func wentToGroup(_ packet: Data) {
        let kind = GroupFileAloneLog.kind(of: packet)
        let hook: (() -> Void)? = locked {
            groupLog.append(kind)
            return groupHooks.removeValue(forKey: kind)
        }
        hook?()
    }

    /// The bytes of an id in hex.
    private static func id(of hex: String) -> Data {
        let digits = Array(hex.utf8)
        return Data(stride(from: 0, to: digits.count - 1, by: 2).map {
            UInt8(String(decoding: digits[$0 ... $0 + 1], as: UTF8.self), radix: 16) ?? 0
        })
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer {
            lock.unlock()
        }
        return body()
    }
}
