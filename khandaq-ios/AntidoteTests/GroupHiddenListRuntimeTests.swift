// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md sections 4 and 7): objcTox's runtime of a group's hidden member list
 (OCTGroupHiddenLists) over a platform of the test's own, whose clock and waits the test moves: a founder's or a
 moderator's state taken by either path with its line, a state that catches a member up without one, the state of an
 ordinary member or an older one changing nothing, Khandaq Community left out, the state given to a peer that joins at
 once and again 5 to 11 s later, our change with its line and its 30 s, the last of the changes held back alone and
 never over a newer state of another moderator, a change refused, and the state gone with its group; the row the
 profile keeps, and nothing of a group whose id is no chat id. As Android's GroupHiddenListTest.
 */
final class GroupHiddenListRuntimeTests: XCTestCase {
    private static let now: Int64 = 1_765_843_200
    private var platform: HiddenListPlatform!
    private var lists: OCTGroupHiddenLists!

    override func setUp() {
        super.setUp()
        platform = HiddenListPlatform(nowMs: Self.now * 1000)
        platform.peers = [1: .init(key: HiddenListPlatform.key(0x31), role: .moderator),
                          2: .init(key: HiddenListPlatform.key(0x32), role: .user),
                          4: .init(key: HiddenListPlatform.key(0x34), role: .founder)]
        lists = OCTGroupHiddenLists(platform: platform)
    }

    override func tearDown() {
        lists = nil
        platform = nil
        super.tearDown()
    }

    private var nowS: UInt64 {
        return UInt64(platform.nowMs / 1000)
    }

    // MARK: - What comes (rules 8 to 12 and 26)

    func testAModeratorsChangeIsHeldAndSaysItsLine() {
        receive(1, OCTGroupHiddenList.statePacket(change: true, state: state(nowS, true)))
        XCTAssertEqual(lists.held(chatId: platform.chatId), state(nowS, true))
        XCTAssertEqual(platform.rows, [platform.rowKey: "\(nowS):1"], "the row of the profile")
        XCTAssertEqual(platform.lines.map { "\($0.peerId) \($0.hidden)" }, ["1 true"])
        XCTAssertEqual(platform.changed, [platform.chatId])
        XCTAssertTrue(lists.hiddenFrom(chatId: platform.chatId, ourRole: OCTToxGroupRole.user.rawValue))
        XCTAssertTrue(lists.hiddenFrom(chatId: platform.chatId, ourRole: OCTToxGroupRole.observer.rawValue))
        XCTAssertTrue(lists.hiddenFrom(chatId: platform.chatId, ourRole: -1), "a group left reads as an ordinary member's")
        XCTAssertFalse(lists.hiddenFrom(chatId: platform.chatId, ourRole: OCTToxGroupRole.moderator.rawValue))
        XCTAssertFalse(lists.hiddenFrom(chatId: platform.chatId, ourRole: OCTToxGroupRole.founder.rawValue))
        XCTAssertTrue(platform.sent.isEmpty && platform.groupSent.isEmpty, "nothing goes back")

        // Shown again, later, by the founder: held, with its line naming them.
        platform.advance(60)
        lists.packet(OCTGroupHiddenList.statePacket(change: true, state: state(nowS, false)), groupNumber: HiddenListPlatform.group,
                     peerId: 4)
        XCTAssertEqual(lists.held(chatId: platform.chatId)?.hidden, false)
        XCTAssertEqual(platform.lines.map { "\($0.peerId) \($0.hidden)" }, ["1 true", "4 false"])
        XCTAssertFalse(lists.hiddenFrom(chatId: platform.chatId, ourRole: OCTToxGroupRole.user.rawValue))
    }

    func testAStateThatCatchesAMemberUpIsHeldWithoutALine() {
        receive(4, OCTGroupHiddenList.statePacket(change: false, state: state(nowS - 3600, true)))
        XCTAssertEqual(lists.held(chatId: platform.chatId), state(nowS - 3600, true))
        XCTAssertTrue(platform.lines.isEmpty, "no bit 0: no line")
        XCTAssertEqual(platform.changed.count, 1)

        // A change that changes nothing shown adds no line either.
        receive(4, OCTGroupHiddenList.statePacket(change: true, state: state(nowS, true)))
        XCTAssertEqual(lists.held(chatId: platform.chatId), state(nowS, true))
        XCTAssertTrue(platform.lines.isEmpty)
    }

    func testTheStateOfAnOrdinaryMemberOrAnOlderOneChangesNothing() {
        receive(2, OCTGroupHiddenList.statePacket(change: true, state: state(nowS, true)))
        XCTAssertNil(lists.held(chatId: platform.chatId))
        XCTAssertTrue(platform.rows.isEmpty)

        receive(1, OCTGroupHiddenList.statePacket(change: true, state: state(nowS, true)))
        receive(1, OCTGroupHiddenList.statePacket(change: true, state: state(nowS - 10, false)))
        XCTAssertEqual(lists.held(chatId: platform.chatId)?.hidden, true, "the older state lost")
        XCTAssertEqual(platform.lines.count, 1)
        XCTAssertEqual(platform.changed.count, 1)

        // A packet of another length is dropped by its bytes; so is a state from too far ahead.
        var longer = OCTGroupHiddenList.statePacket(change: true, state: state(nowS + 5, false))
        longer.append(0)
        receive(1, longer)
        receive(1, OCTGroupHiddenList.statePacket(change: true, state: state(nowS + 3600, false)))
        XCTAssertEqual(lists.held(chatId: platform.chatId), state(nowS, true))

        // A role toxcore cannot say yet is no founder or moderator.
        platform.peers[7] = .init(key: HiddenListPlatform.key(0x37), role: nil)
        receive(7, OCTGroupHiddenList.statePacket(change: true, state: state(nowS + 1, false)))
        XCTAssertEqual(lists.held(chatId: platform.chatId), state(nowS, true))
    }

    func testAStoredRowThatIsNoStateIsNone() {
        for value in ["", "1765843200", "1765843200:2", ":1", "-5:1", "0:1", "12ab:1", "1765843200:1:0", "99999999999999999999999:1"] {
            platform.rows = [platform.rowKey: value]
            XCTAssertNil(lists.held(chatId: platform.chatId), value)
        }
        platform.rows = [platform.rowKey: "18446744073709551615:0"]
        XCTAssertEqual(lists.held(chatId: platform.chatId), state(UInt64.max, false), "setAt is unsigned")
    }

    func testKhandaqCommunityHoldsNothingSendsNothingAndOffersNoSwitch() {
        platform.chatId = kOCTNewMemberHistoryCommunityChatIdHex
        receive(1, OCTGroupHiddenList.statePacket(change: true, state: state(nowS, true)))
        XCTAssertNil(lists.held(chatId: platform.chatId))
        XCTAssertTrue(platform.rows.isEmpty)
        XCTAssertTrue(platform.lines.isEmpty)
        platform.rows = [HiddenListPlatform.rowPrefix + kOCTNewMemberHistoryCommunityChatIdHex.uppercased(): "\(nowS):1"]
        XCTAssertFalse(lists.hiddenFrom(chatId: platform.chatId, ourRole: OCTToxGroupRole.user.rawValue))

        platform.selfRole = .founder
        XCTAssertEqual(lists.allowed(chatId: platform.chatId), .notAllowed)
        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: false), .notAllowed)
        lists.peerJoined(groupNumber: HiddenListPlatform.group, peerId: 2)
        platform.advance(20)
        XCTAssertTrue(platform.sent.isEmpty && platform.groupSent.isEmpty)
    }

    // MARK: - A peer that joins (rule 14)

    func testAPeerThatJoinsGetsTheStateAtOnceAndAgainFiveToElevenSecondsLater() {
        platform.selfRole = .moderator
        let setAt = nowS - 100
        platform.rows = [platform.rowKey: "\(setAt):1"]
        platform.randomValue = 3250
        lists.peerJoined(groupNumber: HiddenListPlatform.group, peerId: 2)
        XCTAssertEqual(platform.sentNames, ["to 2 hidden"])
        XCTAssertEqual(platform.randomBounds, [6001])
        platform.advance(8.249)
        XCTAssertEqual(platform.sent.count, 1)
        platform.advance(0.001)
        XCTAssertEqual(platform.sentNames, ["to 2 hidden", "to 2 hidden"])
        let read = OCTGroupHiddenList.readState(platform.sent[1].packet)
        XCTAssertEqual(read.state?.setAt, setAt)
        XCTAssertFalse(read.change, "a state at a join is no change")
        platform.advance(60)
        XCTAssertEqual(platform.sent.count, 2, "two sends, no more")
    }

    func testAPeerThatJoinsGetsNothingFromAnOrdinaryMemberFromNobodyWithoutAStateOrOnceGone() {
        platform.rows = [platform.rowKey: "\(nowS):1"]
        lists.peerJoined(groupNumber: HiddenListPlatform.group, peerId: 2)
        platform.advance(20)
        XCTAssertTrue(platform.sent.isEmpty, "an ordinary member sends nothing")

        platform.selfRole = .founder
        platform.rows = [:]
        lists.peerJoined(groupNumber: HiddenListPlatform.group, peerId: 2)
        platform.advance(20)
        XCTAssertTrue(platform.sent.isEmpty, "no state held: nothing")

        platform.rows = [platform.rowKey: "\(nowS):0"]
        lists.peerJoined(groupNumber: HiddenListPlatform.group, peerId: 2)
        XCTAssertEqual(platform.sentNames, ["to 2 shown"])
        platform.peers[2] = nil
        platform.advance(20)
        XCTAssertEqual(platform.sent.count, 1, "the peer left: the second send is not made")
    }

    // MARK: - Our change (rules 2, 7, 13, 15 and 26)

    func testOurChangeIsHeldSaysOurLineAndGoesToTheGroup() {
        platform.selfRole = .founder
        XCTAssertEqual(lists.allowed(chatId: platform.chatId), .done)
        XCTAssertEqual(lists.change(chatId: platform.chatId.lowercased(), hidden: true), .done)
        XCTAssertEqual(lists.held(chatId: platform.chatId), state(nowS, true))
        XCTAssertEqual(platform.rows, [platform.rowKey: "\(nowS):1"])
        XCTAssertEqual(platform.lines.map { "\($0.peerId) \($0.hidden)" }, ["-1 true"])
        XCTAssertEqual(platform.groupSentNames, ["group change hidden"])
        XCTAssertEqual(platform.changed, [platform.chatId])
        XCTAssertFalse(lists.hiddenFrom(chatId: platform.chatId, ourRole: OCTToxGroupRole.founder.rawValue),
                       "our own list stays whole")

        // The value the switch shows already: nothing changes, nothing goes.
        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: true), .done)
        XCTAssertEqual(platform.lines.count, 1)
        XCTAssertEqual(platform.groupSent.count, 1)

        // A state of a setter ahead of our clock: ours takes the second after it (rule 7).
        platform.advance(60)
        platform.rows = [platform.rowKey: "\(nowS + 120):1"]
        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: false), .done)
        XCTAssertEqual(lists.held(chatId: platform.chatId), state(nowS + 121, false))
    }

    func testChangesMadeWithin30SecondsGoOnceAtTheirEndTheLastOneAlone() {
        platform.selfRole = .moderator
        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: true), .done)
        platform.advance(5)
        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: false), .done)
        platform.advance(5)
        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: true), .done)
        let last = lists.held(chatId: platform.chatId)
        XCTAssertEqual(last, state(nowS, true))
        XCTAssertEqual(platform.lines.map { $0.hidden }, [true, false, true], "each change has its line")
        XCTAssertEqual(platform.groupSent.count, 1)

        platform.advance(19.999)
        XCTAssertEqual(platform.groupSent.count, 1)
        platform.advance(0.001)
        XCTAssertEqual(platform.groupSentNames, ["group change hidden", "group change hidden"])
        XCTAssertEqual(OCTGroupHiddenList.readState(platform.groupSent[1]).state, last)
        platform.advance(120)
        XCTAssertEqual(platform.groupSent.count, 2)
    }

    func testANewerStateOfAnotherModeratorMeanwhileIsNotOverwrittenByOurWaitingChange() {
        platform.selfRole = .moderator
        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: true), .done)
        platform.advance(5)
        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: false), .done)
        platform.advance(5)
        receive(4, OCTGroupHiddenList.statePacket(change: true, state: state(nowS, true)))
        platform.advance(30)
        XCTAssertEqual(platform.groupSentNames, ["group change hidden"], "ours waited and lost to the founder's")
        XCTAssertEqual(lists.held(chatId: platform.chatId)?.hidden, true)
    }

    func testAChangeIsRefusedToAnOrdinaryMemberAndWhileTheGroupIsNotConnected() {
        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: true), .notAllowed)
        platform.selfRole = .moderator
        platform.connected = false
        XCTAssertEqual(lists.allowed(chatId: platform.chatId), .notConnected)
        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: true), .notConnected)
        platform.connected = true
        platform.setFails = true
        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: true), .failed)
        XCTAssertNil(lists.held(chatId: platform.chatId))
        XCTAssertTrue(platform.lines.isEmpty)
        XCTAssertTrue(platform.groupSent.isEmpty)
        XCTAssertEqual(lists.change(chatId: "not a group", hidden: true), .notAllowed)
        // A group toxcore does not have now (one left with its history) takes no change.
        platform.setFails = false
        platform.chatIdInTox = false
        XCTAssertEqual(lists.allowed(chatId: platform.chatId), .notAllowed)
    }

    // MARK: - Gone (rule 28)

    func testTheStateGoesWithItsGroupAndItsWaitWithIt() {
        platform.selfRole = .founder
        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: true), .done)
        platform.advance(5)
        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: false), .done)
        lists.forget(chatId: platform.chatId.lowercased())
        XCTAssertNil(lists.held(chatId: platform.chatId))
        XCTAssertTrue(platform.rows.isEmpty)
        XCTAssertEqual(platform.changed.last, platform.chatId)
        platform.advance(60)
        XCTAssertEqual(platform.groupSent.count, 1, "the change that waited went with its group")

        XCTAssertEqual(lists.change(chatId: platform.chatId, hidden: true), .done)
        XCTAssertEqual(platform.groupSent.count, 2, "its pace went with it: at once")
    }

    // MARK: - A chat id alone

    /// The runtime takes a group whose id toxcore gives as 64 ASCII hex digits alone: for "../x" and the like no state
    /// is read, kept or sent, and no row of the profile is asked.
    func testAGroupWhoseIdIsNoChatIdGetsNothingReadKeptOrSent() {
        let good = platform.chatId
        let refused: [String] = ["../x", "", String(good.dropFirst()), good + "A", "ZZ" + String(good.dropFirst(2)),
                                 "../" + String(good.dropFirst(3)), "\u{0663}" + String(good.dropFirst())]
        platform.selfRole = .founder
        for id in refused {
            XCTAssertFalse(OCTGroupPhoto.isChatId(id), id)
            platform.chatId = id
            receive(1, OCTGroupHiddenList.statePacket(change: true, state: state(nowS, true)))
            lists.peerJoined(groupNumber: HiddenListPlatform.group, peerId: 2)
            XCTAssertNil(lists.held(chatId: id), id)
            XCTAssertFalse(lists.hiddenFrom(chatId: id, ourRole: OCTToxGroupRole.user.rawValue), id)
            XCTAssertEqual(lists.allowed(chatId: id), .notAllowed, id)
            XCTAssertEqual(lists.change(chatId: id, hidden: true), .notAllowed, id)
            lists.forget(chatId: id)
        }
        platform.advance(60)
        XCTAssertTrue(platform.rowCalls.isEmpty, "a row of the profile asked for \(platform.rowCalls)")
        XCTAssertTrue(platform.sent.isEmpty && platform.groupSent.isEmpty)
        XCTAssertTrue(platform.lines.isEmpty)
        XCTAssertTrue(platform.changed.isEmpty)
        XCTAssertEqual(OCTGroupHiddenLists.rowPrefix(), HiddenListPlatform.rowPrefix)
    }

    // MARK: - Helpers

    private func state(_ setAt: UInt64, _ hidden: Bool) -> OCTGroupHiddenListState {
        return OCTGroupHiddenListState(setAt: setAt, hidden: hidden)
    }

    private func receive(_ peer: UInt32, _ packet: Data) {
        XCTAssertTrue(OCTGroupHiddenList.isHiddenListPacket(packet))
        lists.packet(packet, groupNumber: HiddenListPlatform.group, peerId: peer)
    }
}

/// The platform of OCTGroupHiddenLists as a test holds it: its clock and its waits, which only `advance` runs; the
/// members of one group by number, with their keys and roles; what goes; the lines; the rows of the profile, and every
/// call of them by key.
final class HiddenListPlatform: NSObject, OCTGroupHiddenListsPlatform {
    static let group: UInt32 = 7
    static let rowPrefix = "kqhl_"

    struct Peer {
        var key: String
        /// nil: toxcore cannot say yet.
        var role: OCTToxGroupRole?
    }

    final class Wait {
        let dueMs: Int64
        let order: Int
        let block: () -> Void
        var done = false

        init(dueMs: Int64, order: Int, block: @escaping () -> Void) {
            self.dueMs = dueMs
            self.order = order
            self.block = block
        }
    }

    var nowMs: Int64
    var chatId = String(repeating: "C4", count: 32)
    /// Whether toxcore has the group of `chatId` now.
    var chatIdInTox = true
    var peers: [UInt32: Peer] = [:]
    var connected = true
    var selfRole: OCTToxGroupRole = .user
    var setFails = false
    var randomValue: UInt32 = 0
    var rows: [String: String] = [:]
    private(set) var randomBounds: [UInt32] = []
    private(set) var sent: [(peer: UInt32, packet: Data)] = []
    private(set) var groupSent: [Data] = []
    private(set) var lines: [(peerId: Int64, hidden: Bool)] = []
    private(set) var changed: [String] = []
    private(set) var rowCalls: [String] = []
    private var waits: [Wait] = []

    init(nowMs: Int64) {
        self.nowMs = nowMs
        super.init()
    }

    static func key(_ byte: UInt8) -> String {
        return String(repeating: String(format: "%02X", byte), count: 32)
    }

    var rowKey: String {
        return Self.rowPrefix + chatId.uppercased()
    }

    var sentNames: [String] {
        return sent.map { "to \($0.peer) " + Self.name(of: $0.packet) }
    }

    var groupSentNames: [String] {
        return groupSent.map { "group " + Self.name(of: $0) }
    }

    private static func name(of packet: Data) -> String {
        let read = OCTGroupHiddenList.readState(packet)
        return (read.change ? "change " : "") + (read.state?.hidden == true ? "hidden" : "shown")
    }

    /// The clock `seconds` on, each wait due on the way run at its time, in order.
    func advance(_ seconds: Double) {
        let end = nowMs + Int64((seconds * 1000).rounded())
        while let next = waits.filter({ !$0.done && $0.dueMs <= end }).min(by: { ($0.dueMs, $0.order) < ($1.dueMs, $1.order) }) {
            nowMs = max(nowMs, next.dueMs)
            next.done = true
            next.block()
        }
        nowMs = end
    }

    private func isOurs(_ id: String) -> Bool {
        return id.caseInsensitiveCompare(chatId) == .orderedSame
    }

    func hiddenListNowMs() -> Int64 {
        return nowMs
    }

    func hiddenListRandom(_ bound: UInt32) -> UInt32 {
        randomBounds.append(bound)
        return bound > 0 ? min(randomValue, bound - 1) : 0
    }

    func hiddenListAfter(_ seconds: TimeInterval, run block: @escaping () -> Void) -> () -> Void {
        let wait = Wait(dueMs: nowMs + Int64((seconds * 1000).rounded()), order: waits.count, block: block)
        waits.append(wait)
        return { wait.done = true }
    }

    func hiddenListGroupNumber(chatId: String) -> Int64 {
        return isOurs(chatId) && chatIdInTox ? Int64(Self.group) : -1
    }

    func hiddenListChatId(groupNumber: UInt32) -> String? {
        return groupNumber == Self.group ? chatId : nil
    }

    func hiddenListConnected(_ groupNumber: UInt32) -> Bool {
        return connected
    }

    func hiddenListSelfRole(_ groupNumber: UInt32) -> Int {
        return selfRole.rawValue
    }

    func hiddenListRole(peer: UInt32, group: UInt32) -> Int {
        return peers[peer]?.role?.rawValue ?? -1
    }

    func hiddenListKey(peer: UInt32, group: UInt32) -> String? {
        return peers[peer]?.key
    }

    func hiddenListPeer(key: String, group: UInt32) -> Int64 {
        guard let found = peers.first(where: { $0.value.key.caseInsensitiveCompare(key) == .orderedSame }) else {
            return -1
        }
        return Int64(found.key)
    }

    func hiddenListSend(group: UInt32, packet: Data) -> Bool {
        groupSent.append(packet)
        return true
    }

    func hiddenListSend(peer: UInt32, group: UInt32, packet: Data) -> Bool {
        sent.append((peer, packet))
        return true
    }

    func hiddenListLine(group: UInt32, peerId: Int64, hidden: Bool) {
        lines.append((peerId, hidden))
    }

    func hiddenListValue(key: String) -> String? {
        rowCalls.append(key)
        return rows[key]
    }

    func hiddenListSet(value: String, key: String) -> Bool {
        rowCalls.append(key)
        guard !setFails else {
            return false
        }
        rows[key] = value
        return true
    }

    func hiddenListRemove(key: String) {
        rowCalls.append(key)
        rows[key] = nil
    }

    func hiddenListChanged(chatId: String) {
        changed.append(chatId)
    }
}
