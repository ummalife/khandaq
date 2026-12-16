// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-25, docs/GROUP-PHOTO.md sections 5 and 6): objcTox's runtime of a group's photo (OCTGroupPhotos) over a
 platform of the test's own, whose clock and waits the test moves: the asks one at a time, 10 s each, three at most, the
 grace of a change, the 20 a day and the ask again when they free, the pace of the answers, a JPEG that does not decode,
 the join of a peer 5 to 11 s later, our change with its 30 s, an observer, Khandaq Community, and a group id that is no
 chat id, of which nothing is read, kept or sent.
 */
final class GroupPhotoRuntimeTests: XCTestCase {
    private static let now: Int64 = 1_765_843_200
    private var platform: PhotoPlatform!
    private var photos: OCTGroupPhotos!
    private var square = Data()
    private var wide = Data()
    private var progressive = Data()

    override func setUpWithError() throws {
        try super.setUpWithError()
        let pictures = try XCTUnwrap(try AppearanceCascadeTests.json("tools/groups/group_photo_vectors.json")["pictures"]
            as? [String: Any])
        square = try XCTUnwrap(OCTNewMemberHistory.data(hex: pictures["square"] as? String ?? ""))
        wide = try XCTUnwrap(OCTNewMemberHistory.data(hex: pictures["wide"] as? String ?? ""))
        progressive = try XCTUnwrap(OCTNewMemberHistory.data(hex: pictures["progressive"] as? String ?? ""))
        platform = PhotoPlatform(nowMs: Self.now * 1000)
        platform.peers = [1: .init(key: PhotoPlatform.key(0x31), role: .moderator, online: true),
                          2: .init(key: PhotoPlatform.key(0x32), role: .founder, online: true),
                          3: .init(key: PhotoPlatform.key(0x33), role: .moderator, online: true),
                          4: .init(key: PhotoPlatform.key(0x34), role: .moderator, online: true),
                          9: .init(key: PhotoPlatform.key(0x39), role: .observer, online: true)]
        photos = OCTGroupPhotos(platform: platform)
    }

    override func tearDown() {
        photos = nil
        platform = nil
        super.tearDown()
    }

    // MARK: - Asks (rule 21)

    /// A newer state is kept at once, without its JPEG, and its JPEG asked of its sender; the JPEG that comes is kept and
    /// asks nothing more.
    func testANewerStateIsKeptAndItsPhotoAskedOfItsSender() {
        let state = OCTGroupPhotoState.photo(square, setAt: UInt64(Self.now - 10))
        receive(1, OCTGroupPhoto.statePacket(change: false, state: state))
        XCTAssertEqual(platform.state, state)
        XCTAssertNil(platform.jpeg)
        XCTAssertEqual(platform.asks, [1])
        XCTAssertTrue(platform.lines.isEmpty, "a state that is no change wrote a line")

        receive(1, OCTGroupPhoto.photoPacket(digest: state.digest, jpeg: square))
        XCTAssertEqual(platform.jpeg, square)
        XCTAssertEqual(platform.state, state)
        platform.advance(60)
        XCTAssertEqual(platform.asks, [1], "the JPEG held was asked again")
    }

    /// Rule 19: the JPEG of a change follows it; an ask goes only when it has not come in 10 s.
    func testAChangeWaitsTenSecondsForItsPhotoBeforeAnAsk() {
        let state = OCTGroupPhotoState.photo(square, setAt: UInt64(Self.now))
        receive(1, OCTGroupPhoto.statePacket(change: true, state: state))
        XCTAssertEqual(platform.lines.map { $0.peerId }, [1])
        XCTAssertEqual(platform.lines.map { $0.removed }, [false])
        platform.advance(9.9)
        XCTAssertEqual(platform.asks, [])
        platform.advance(0.2)
        XCTAssertEqual(platform.asks, [1])

        // Its JPEG in time: nothing is asked.
        let other = OCTGroupPhotoState.photo(wide, setAt: UInt64(Self.now + 1))
        receive(2, OCTGroupPhoto.statePacket(change: true, state: other))
        platform.advance(5)
        receive(2, OCTGroupPhoto.photoPacket(digest: other.digest, jpeg: wide))
        platform.advance(60)
        XCTAssertEqual(platform.jpeg, wide)
        XCTAssertEqual(platform.asks, [1], "a change whose JPEG came was asked for")
        // A removal says so and asks nothing.
        receive(2, OCTGroupPhoto.statePacket(change: true, state: OCTGroupPhotoState.removed(at: UInt64(Self.now + 2))))
        XCTAssertEqual(platform.lines.last?.removed, true)
        XCTAssertNil(platform.jpeg)
        XCTAssertEqual(platform.state?.hasPhoto, false)
    }

    /// One at a time, 10 s each, in the order the senders sent the state, three at most; a sender out of reach is passed
    /// over; "I do not hold it" asks the next at once.
    func testAsksGoOneAtATimeTenSecondsEachThreeAtMost() {
        let state = OCTGroupPhotoState.photo(square, setAt: UInt64(Self.now - 10))
        let packet = OCTGroupPhoto.statePacket(change: false, state: state)
        receive(1, packet)
        receive(2, packet)
        receive(3, packet)
        receive(4, packet)
        XCTAssertEqual(platform.asks, [1])
        platform.advance(9.9)
        XCTAssertEqual(platform.asks, [1])
        platform.advance(0.1)
        XCTAssertEqual(platform.asks, [1, 2])
        receive(2, OCTGroupPhoto.photoPacket(digest: state.digest, jpeg: nil))
        XCTAssertEqual(platform.asks, [1, 2, 3], "\"I do not hold it\" did not ask the next")
        platform.advance(10)
        platform.advance(60)
        XCTAssertEqual(platform.asks, [1, 2, 3], "more than three were asked")

        // A sender out of reach is passed over.
        platform.peers[1]?.online = false
        let next = OCTGroupPhotoState.photo(wide, setAt: UInt64(Self.now))
        receive(1, OCTGroupPhoto.statePacket(change: false, state: next))
        receive(3, OCTGroupPhoto.statePacket(change: false, state: next))
        XCTAssertEqual(platform.asks, [1, 2, 3, 3])
    }

    /// Rule 23: 20 JPEGs a group in 24 hours; the asks wait for the oldest to free one and begin again then.
    func testTwentyADayAndTheAskAgainWhenOneFrees() {
        for index in 0..<20 {
            let jpeg = index % 2 == 0 ? square : wide
            let state = OCTGroupPhotoState.photo(jpeg, setAt: UInt64(Self.now + Int64(index)))
            receive(1, OCTGroupPhoto.statePacket(change: false, state: state))
            receive(1, OCTGroupPhoto.photoPacket(digest: state.digest, jpeg: jpeg))
            XCTAssertEqual(platform.jpeg, jpeg, "take \(index)")
            platform.advance(60)
        }
        XCTAssertEqual(platform.asks.count, 20)
        let last = OCTGroupPhotoState.photo(progressive, setAt: UInt64(Self.now + 100))
        receive(1, OCTGroupPhoto.statePacket(change: false, state: last))
        XCTAssertEqual(platform.state, last)
        XCTAssertEqual(platform.asks.count, 20, "a 21st JPEG was asked for within the day")
        receive(1, OCTGroupPhoto.photoPacket(digest: last.digest, jpeg: progressive))
        XCTAssertNil(platform.jpeg, "a 21st JPEG was taken within the day")
        // The first was taken 20 minutes ago: its 24 hours end 23 h 40 min from now.
        platform.advance(23 * 3600 + 39 * 60)
        XCTAssertEqual(platform.asks.count, 20)
        platform.advance(2 * 60)
        XCTAssertEqual(platform.asks.count, 21, "the asks did not begin again when the day freed one")
        receive(1, OCTGroupPhoto.photoPacket(digest: last.digest, jpeg: progressive))
        XCTAssertEqual(platform.jpeg, progressive)
    }

    /// Rule 24: a JPEG this device cannot decode is not kept, and its state is not asked for again.
    func testAPhotoThatDoesNotDecodeIsNotKeptNorAskedAgain() {
        platform.decodes = false
        let state = OCTGroupPhotoState.photo(square, setAt: UInt64(Self.now - 10))
        receive(1, OCTGroupPhoto.statePacket(change: false, state: state))
        receive(1, OCTGroupPhoto.photoPacket(digest: state.digest, jpeg: square))
        XCTAssertNil(platform.jpeg)
        XCTAssertEqual(platform.state, state, "the state went with its picture")
        receive(2, OCTGroupPhoto.statePacket(change: false, state: state))
        platform.advance(60)
        XCTAssertEqual(platform.asks, [1])
    }

    // MARK: - Answers (rules 22 and 25)

    func testAnswersArePacedPerPeerAndPerMinute() {
        let state = OCTGroupPhotoState.photo(square, setAt: UInt64(Self.now - 3600))
        platform.hold(state, square)
        let ask = OCTGroupPhoto.askPacket(digest: state.digest)
        receive(1, ask)
        XCTAssertEqual(platform.photosSent.map { $0.peer }, [1])
        XCTAssertEqual(OCTGroupPhoto.readPhoto(platform.photosSent[0].packet).jpeg, square)
        platform.advance(59)
        receive(1, ask)
        XCTAssertEqual(platform.photosSent.count, 1, "the same member was answered twice within 60 s")
        platform.advance(1)
        receive(1, ask)
        XCTAssertEqual(platform.photosSent.count, 2)

        // 30 a minute, over all members.
        for peer in UInt32(100)..<UInt32(140) {
            platform.peers[peer] = .init(key: PhotoPlatform.key(UInt8(peer)), role: .user, online: true)
        }
        platform.advance(60)
        for peer in UInt32(100)..<UInt32(131) {
            receive(peer, ask)
        }
        XCTAssertEqual(platform.photosSent.count, 2 + 30, "more than 30 answers in a minute")
        platform.advance(60)
        receive(131, ask)
        XCTAssertEqual(platform.photosSent.count, 33)

        // An ask for a JPEG not held is answered with none.
        receive(132, OCTGroupPhoto.askPacket(digest: OCTGroupPhoto.sha256(wide)))
        let none = OCTGroupPhoto.readPhoto(platform.photosSent[33].packet)
        XCTAssertFalse(none.held)
        XCTAssertEqual(none.digest, OCTGroupPhoto.sha256(wide))
    }

    /// An observer keeps the state but neither asks nor answers.
    func testAnObserverNeitherAsksNorAnswers() {
        platform.selfRole = .observer
        let state = OCTGroupPhotoState.photo(square, setAt: UInt64(Self.now - 10))
        receive(1, OCTGroupPhoto.statePacket(change: false, state: state))
        XCTAssertEqual(platform.state, state)
        platform.advance(60)
        XCTAssertEqual(platform.asks, [])
        platform.hold(state, square)
        receive(2, OCTGroupPhoto.askPacket(digest: state.digest))
        XCTAssertTrue(platform.sent.isEmpty)
        XCTAssertEqual(photos.allowed(chatId: platform.chatId), OCTGroupPhotoResult.notAllowed.rawValue)
    }

    func testAStateOfAMemberWhoIsNoManagerIsDropped() {
        receive(9, OCTGroupPhoto.statePacket(change: true, state: OCTGroupPhotoState.photo(square, setAt: UInt64(Self.now))))
        platform.peers[1]?.role = .user
        receive(1, OCTGroupPhoto.statePacket(change: true, state: OCTGroupPhotoState.photo(square, setAt: UInt64(Self.now))))
        XCTAssertNil(platform.state)
        XCTAssertTrue(platform.lines.isEmpty)
        XCTAssertTrue(platform.sent.isEmpty)
    }

    func testKhandaqCommunityIsLeftOut() {
        platform.chatId = kOCTNewMemberHistoryCommunityChatIdHex
        receive(1, OCTGroupPhoto.statePacket(change: true, state: OCTGroupPhotoState.photo(square, setAt: UInt64(Self.now))))
        XCTAssertNil(platform.state)
        photos.peerJoined(groupNumber: PhotoPlatform.group, peerId: 9)
        platform.advance(60)
        XCTAssertTrue(platform.sent.isEmpty)
        XCTAssertEqual(photos.allowed(chatId: platform.chatId), OCTGroupPhotoResult.notAllowed.rawValue)
        XCTAssertEqual(photos.change(chatId: platform.chatId, jpeg: square), OCTGroupPhotoResult.notAllowed.rawValue)
    }

    // MARK: - A peer that joins (rule 20)

    func testAPeerThatJoinsGetsTheStateFiveToElevenSecondsLater() {
        let state = OCTGroupPhotoState.photo(square, setAt: UInt64(Self.now - 10))
        platform.hold(state, square)
        platform.randomValue = 2500
        // Our key is not the lowest of the managers reached (peer 1, 0x31...): the state alone.
        photos.peerJoined(groupNumber: PhotoPlatform.group, peerId: 9)
        XCTAssertEqual(platform.randomBounds, [6001])
        platform.advance(7.4)
        XCTAssertTrue(platform.sent.isEmpty)
        platform.advance(0.2)
        XCTAssertEqual(platform.sent.map { $0.peer }, [9])
        XCTAssertEqual(OCTGroupPhoto.readState(platform.sent[0].packet).state, state)
        XCTAssertFalse(OCTGroupPhoto.readState(platform.sent[0].packet).change)

        // The lowest key of the managers reached also sends the JPEG to an observer.
        platform.selfKey = PhotoPlatform.key(0x11)
        photos.peerJoined(groupNumber: PhotoPlatform.group, peerId: 9)
        platform.advance(11)
        XCTAssertEqual(platform.sent.count, 3)
        XCTAssertEqual(OCTGroupPhoto.readPhoto(platform.sent[2].packet).jpeg, square)

        // A member: the state alone; nothing when we are no manager.
        platform.peers[5] = .init(key: PhotoPlatform.key(0x35), role: .user, online: true)
        photos.peerJoined(groupNumber: PhotoPlatform.group, peerId: 5)
        platform.advance(11)
        XCTAssertEqual(platform.sent.count, 4)
        platform.selfRole = .user
        photos.peerJoined(groupNumber: PhotoPlatform.group, peerId: 5)
        platform.advance(11)
        XCTAssertEqual(platform.sent.count, 4)
    }

    // MARK: - Our change (rules 13, 19 and 26)

    func testOurChangeTakesTheLaterSecondAndGoesAtMostOnceIn30Seconds() {
        let ahead = OCTGroupPhotoState.photo(wide, setAt: UInt64(Self.now + 120))
        platform.hold(ahead, wide)
        XCTAssertEqual(photos.change(chatId: platform.chatId, jpeg: square), OCTGroupPhotoResult.done.rawValue)
        XCTAssertEqual(platform.state?.setAt, UInt64(Self.now + 121), "the change is older than the state it replaces")
        XCTAssertEqual(platform.jpeg, square)
        XCTAssertEqual(platform.groupSent.map { OCTGroupPhoto.packetId(of: $0) }, [kOCTGroupPhotoPacketState, kOCTGroupPhotoPacketPhoto])
        XCTAssertTrue(OCTGroupPhoto.readState(platform.groupSent[0]).change)
        XCTAssertEqual(platform.lines.map { $0.peerId }, [-1])

        platform.advance(5)
        XCTAssertEqual(photos.change(chatId: platform.chatId, jpeg: nil), OCTGroupPhotoResult.done.rawValue)
        XCTAssertNil(platform.jpeg, "the removal did not take the JPEG at once")
        XCTAssertEqual(platform.lines.map { $0.removed }, [false, true])
        platform.advance(5)
        XCTAssertEqual(photos.change(chatId: platform.chatId, jpeg: progressive), OCTGroupPhotoResult.done.rawValue)
        XCTAssertEqual(platform.groupSent.count, 2, "a change went within 30 s of the last")
        platform.advance(19.9)
        XCTAssertEqual(platform.groupSent.count, 2)
        platform.advance(0.2)
        XCTAssertEqual(platform.groupSent.count, 4, "the last change did not go when the 30 s ended")
        XCTAssertEqual(OCTGroupPhoto.readState(platform.groupSent[2]).state, platform.state)
        XCTAssertEqual(OCTGroupPhoto.readPhoto(platform.groupSent[3]).jpeg, progressive)
        platform.advance(120)
        XCTAssertEqual(platform.groupSent.count, 4, "the changes held back went more than once")
    }

    func testAChangeIsRefusedWhereItIsNotAllowed() {
        platform.connected = false
        XCTAssertEqual(photos.change(chatId: platform.chatId, jpeg: square), OCTGroupPhotoResult.notConnected.rawValue)
        platform.connected = true
        platform.selfRole = .user
        XCTAssertEqual(photos.change(chatId: platform.chatId, jpeg: square), OCTGroupPhotoResult.notAllowed.rawValue)
        platform.selfRole = .moderator
        platform.putFails = true
        XCTAssertEqual(photos.change(chatId: platform.chatId, jpeg: square), OCTGroupPhotoResult.failed.rawValue)
        XCTAssertNil(platform.state)
        XCTAssertTrue(platform.sent.isEmpty)
        XCTAssertTrue(platform.lines.isEmpty)
    }

    /// A group gone (rule 30): its asks and waits end.
    func testAGroupGoneEndsItsAsksAndWaits() {
        let state = OCTGroupPhotoState.photo(square, setAt: UInt64(Self.now - 10))
        let packet = OCTGroupPhoto.statePacket(change: false, state: state)
        receive(1, packet)
        receive(2, packet)
        photos.forget(chatId: platform.chatId.lowercased())
        platform.advance(60)
        XCTAssertEqual(platform.asks, [1])
    }

    // MARK: - A chat id alone

    /// The runtime takes a group whose id toxcore gives as 64 ASCII hex digits alone: for "../x" and the like no state,
    /// photo, ask or join is read, kept, answered or sent, and nothing of the store is asked.
    func testAGroupWhoseIdIsNoChatIdGetsNothingReadKeptOrSent() {
        let good = platform.chatId
        let refused: [String] = ["../x", "", String(good.dropFirst()), good + "A", "ZZ" + String(good.dropFirst(2)),
                                 "../" + String(good.dropFirst(3)), String(good.prefix(60)) + "/../",
                                 "\u{0663}" + String(good.dropFirst()), String(good.prefix(63)) + "g"]
        let state = OCTGroupPhotoState.photo(square, setAt: UInt64(Self.now - 10))
        for id in refused {
            XCTAssertFalse(OCTGroupPhoto.isChatId(id), id)
            platform.chatId = id
            receive(1, OCTGroupPhoto.statePacket(change: true, state: state))
            receive(1, OCTGroupPhoto.photoPacket(digest: state.digest, jpeg: square))
            receive(1, OCTGroupPhoto.askPacket(digest: state.digest))
            photos.peerJoined(groupNumber: PhotoPlatform.group, peerId: 9)
            XCTAssertEqual(photos.allowed(chatId: id), OCTGroupPhotoResult.notAllowed.rawValue, id)
            XCTAssertEqual(photos.change(chatId: id, jpeg: square), OCTGroupPhotoResult.notAllowed.rawValue, id)
            XCTAssertEqual(photos.change(chatId: id, jpeg: nil), OCTGroupPhotoResult.notAllowed.rawValue, id)
            photos.forget(chatId: id)
            platform.advance(60)
        }
        XCTAssertTrue(platform.sent.isEmpty)
        XCTAssertTrue(platform.groupSent.isEmpty)
        XCTAssertTrue(platform.lines.isEmpty)
        XCTAssertEqual(platform.storeCalls, [], "the store was asked of an id that is no chat id")
        XCTAssertEqual(platform.numberCalls, [], "toxcore was asked of an id that is no chat id")
        XCTAssertEqual(platform.pending, 0)
        XCTAssertTrue(OCTGroupPhoto.isChatId(good))
        XCTAssertTrue(OCTGroupPhoto.isChatId(good.lowercased()))
    }

    /// Rule 33: the logs of the runtime and of the submanager's part say no hash, no JPEG and no state.
    func testTheLogsSayNoHashNorJpeg() throws {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("local_pod_repo/objcTox/Classes/Private/Manager")
        var logged = 0
        for file in ["Groups/OCTGroupPhotos.m", "Groups/OCTGroupPhoto.m", "Database/OCTRealmManager.m"] {
            let source = try String(contentsOf: root.appendingPathComponent(file), encoding: .utf8)
            let starts = try NSRegularExpression(pattern: "OCTLog(Info|Warn|Error|Debug|Verbose)\\(")
            for match in starts.matches(in: source, range: NSRange(source.startIndex..., in: source)) {
                guard let start = Range(match.range, in: source) else {
                    continue
                }
                let tail = source[start.lowerBound...]
                let end = tail.range(of: ");")?.upperBound ?? tail.endIndex
                let statement = String(tail[..<end])
                guard file != "Database/OCTRealmManager.m" || statement.contains("group photo") else {
                    continue
                }
                logged += 1
                // The arguments, the words of the format and of each literal left out.
                let arguments = statement.replacingOccurrences(of: "@\"[^\"]*\"", with: "", options: .regularExpression)
                for word in ["digest", "sha256", "upperHex", "groupPhotoData", "groupPhotoHash", "description"] {
                    XCTAssertFalse(arguments.contains(word), "\(file): \(statement)")
                }
                // A JPEG or a state is only weighed (its length, whether it has a photo), never printed.
                let named = arguments.replacingOccurrences(of: "(jpeg|held|state)(\\.length|\\.hasPhoto| \\?)|join\\.(state|photo)",
                                                           with: "", options: .regularExpression)
                XCTAssertNil(named.range(of: "\\b(jpeg|held|state|data|packet)\\b", options: .regularExpression),
                             "\(file): \(statement)")
            }
        }
        XCTAssertGreaterThan(logged, 10)
        // A state described names no hash.
        let state = OCTGroupPhotoState.photo(square, setAt: 1)
        XCTAssertFalse(state.description.uppercased().contains(OCTNewMemberHistory.upperHex(state.digest.prefix(4))))
    }

    // MARK: - Helpers

    private func receive(_ peer: UInt32, _ packet: Data) {
        XCTAssertTrue(OCTGroupPhotos.isGroupPhotoPacket(packet))
        photos.packet(packet, groupNumber: PhotoPlatform.group, peerId: peer)
    }
}

/// The platform of OCTGroupPhotos as a test holds it: its clock and its waits, which only `advance` runs; the members of
/// one group by number, with their keys, roles and reach; what goes; the lines; the store of one chat; and every call of
/// the store and of the group's number, by id.
final class PhotoPlatform: NSObject, OCTGroupPhotosPlatform {
    static let group: UInt32 = 7

    struct Peer {
        var key: String
        var role: OCTToxGroupRole
        var online: Bool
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
    var peers: [UInt32: Peer] = [:]
    var connected = true
    var selfRole: OCTToxGroupRole = .founder
    var selfKey = String(repeating: "5E", count: 32)
    var decodes = true
    var putFails = false
    var randomValue: UInt32 = 0
    private(set) var randomBounds: [UInt32] = []
    private(set) var state: OCTGroupPhotoState?
    private(set) var jpeg: Data?
    private(set) var sent: [(peer: UInt32, packet: Data)] = []
    private(set) var groupSent: [Data] = []
    private(set) var lines: [(peerId: Int64, removed: Bool)] = []
    private(set) var storeCalls: [String] = []
    private(set) var numberCalls: [String] = []
    private var waits: [Wait] = []

    init(nowMs: Int64) {
        self.nowMs = nowMs
        super.init()
    }

    static func key(_ byte: UInt8) -> String {
        return String(repeating: String(format: "%02X", byte), count: 32)
    }

    /// The peers asked for a JPEG, in order.
    var asks: [UInt32] {
        return sent.filter { OCTGroupPhoto.packetId(of: $0.packet) == kOCTGroupPhotoPacketAsk }.map { $0.peer }
    }

    var photosSent: [(peer: UInt32, packet: Data)] {
        return sent.filter { OCTGroupPhoto.packetId(of: $0.packet) == kOCTGroupPhotoPacketPhoto }
    }

    var pending: Int {
        return waits.filter { !$0.done }.count
    }

    func hold(_ state: OCTGroupPhotoState, _ jpeg: Data?) {
        self.state = state
        self.jpeg = jpeg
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

    func groupPhotoNowMs() -> Int64 {
        return nowMs
    }

    func groupPhotoRandom(_ bound: UInt32) -> UInt32 {
        randomBounds.append(bound)
        return bound > 0 ? min(randomValue, bound - 1) : 0
    }

    func groupPhotoAfter(_ seconds: TimeInterval, run block: @escaping () -> Void) -> () -> Void {
        let wait = Wait(dueMs: nowMs + Int64((seconds * 1000).rounded()), order: waits.count, block: block)
        waits.append(wait)
        return { wait.done = true }
    }

    func groupPhotoGroupNumber(chatId: String) -> Int64 {
        numberCalls.append(chatId)
        return isOurs(chatId) ? Int64(Self.group) : -1
    }

    func groupPhotoChatId(groupNumber: UInt32) -> String? {
        return groupNumber == Self.group ? chatId : nil
    }

    func groupPhotoConnected(_ groupNumber: UInt32) -> Bool {
        return connected
    }

    func groupPhotoSelfRole(_ groupNumber: UInt32) -> Int {
        return selfRole.rawValue
    }

    func groupPhotoSelfKey(_ groupNumber: UInt32) -> String? {
        return selfKey
    }

    func groupPhotoRole(peer: UInt32, group: UInt32) -> Int {
        return peers[peer]?.role.rawValue ?? -1
    }

    func groupPhotoKey(peer: UInt32, group: UInt32) -> String? {
        return peers[peer]?.key
    }

    func groupPhotoPeer(key: String, group: UInt32) -> Int64 {
        guard let found = peers.first(where: { $0.value.online && $0.value.key.caseInsensitiveCompare(key) == .orderedSame }) else {
            return -1
        }
        return Int64(found.key)
    }

    func groupPhotoPeersOnline(_ groupNumber: UInt32) -> [NSNumber] {
        return peers.filter { $0.value.online }.keys.sorted().map { NSNumber(value: $0) }
    }

    func groupPhotoSend(group: UInt32, packet: Data) -> Bool {
        groupSent.append(packet)
        return true
    }

    func groupPhotoSend(peer: UInt32, group: UInt32, packet: Data) -> Bool {
        sent.append((peer, packet))
        return true
    }

    func groupPhotoDecodes(_ jpeg: Data) -> Bool {
        return decodes
    }

    func groupPhotoLine(group: UInt32, peerId: Int64, removed: Bool) {
        lines.append((peerId, removed))
    }

    func groupPhotoState(chatId: String) -> OCTGroupPhotoState? {
        storeCalls.append(chatId)
        return isOurs(chatId) ? state : nil
    }

    func groupPhotoJpeg(chatId: String) -> Data? {
        storeCalls.append(chatId)
        return isOurs(chatId) ? jpeg : nil
    }

    func groupPhotoPut(state: OCTGroupPhotoState, jpeg: Data?, chatId: String) -> Bool {
        storeCalls.append(chatId)
        guard isOurs(chatId), !putFails else {
            return false
        }
        self.state = state
        self.jpeg = jpeg
        return true
    }
}
