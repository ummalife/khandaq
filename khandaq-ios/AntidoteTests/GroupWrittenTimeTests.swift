// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): a text of a group that waited on its author's device says
 when it was written, in the packet 02 69 right after it. The `written` cases of tools/message-time-edit, which every
 client reads, against OCTGroupWrittenTime; then the groups submanager of objcTox with a profile of the test's own
 (GroupTestBed) and a stand-in for Tox: a text of ours that waited sends it, a member's text takes its author's packet
 whether it came after the text or before it, another member's never, and the history a group relays dates the text so.
 */
final class GroupWrittenTimeTests: XCTestCase {
    private static let authorKey = "D35C000000000000000000000000000000000000000000000000000000000AD3"
    private static let otherKey = "C0C0000000000000000000000000000000000000000000000000000000000C0C"
    private static let selfKey = String(repeating: "5E", count: 32)

    private var bed: GroupTestBed?
    private var dataSource: WrittenTimeDataSource?
    private var groups: OCTSubmanagerGroupsImpl?

    override func tearDown() {
        groups = nil
        dataSource = nil
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    // MARK: - The cases every client reads

    private func written() throws -> [String: Any] {
        let vectors = try AppearanceCascadeTests.json("tools/message-time-edit/time_edit_vectors.json")
        return try XCTUnwrap((vectors["cases"] as? [String: Any])?["written"] as? [String: Any])
    }

    private static func data(_ hex: String) -> Data {
        var bytes = [UInt8]()
        var index = hex.startIndex
        while index < hex.endIndex, let next = hex.index(index, offsetBy: 2, limitedBy: hex.endIndex) {
            bytes.append(UInt8(hex[index ..< next], radix: 16) ?? 0)
            index = next
        }
        return Data(bytes)
    }

    private static func ms(_ value: Any?) -> Int64 {
        return (value as? NSNumber)?.int64Value ?? 0
    }

    func testTheNumbersAreTheContracts() throws {
        let vectors = try AppearanceCascadeTests.json("tools/message-time-edit/time_edit_vectors.json")
        let numbers = try XCTUnwrap(vectors["written"] as? [String: Any])
        XCTAssertEqual(Self.ms(numbers["waitMs"]), kOCTGroupWrittenTimeWaitMs)
        XCTAssertEqual(Self.ms(numbers["holdMs"]), kOCTGroupWrittenTimeHoldMs)
        XCTAssertEqual(Self.ms(numbers["held"]), Int64(kOCTGroupWrittenTimeHeldMost))
        XCTAssertEqual(Self.ms(numbers["oldestMs"]), kOCTGroupWrittenTimeOldestMs)
        XCTAssertEqual(Self.ms(numbers["length"]), Int64(kOCTGroupWrittenTimePacketLength))
    }

    /// Rule 1: each packet is made byte for byte from its id and time, and read back.
    func testEveryPacketIsMadeAndReadAsTheCasesSay() throws {
        let cases = try XCTUnwrap(try written()["packet"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 2)
        for item in cases {
            let name = item["name"] as? String ?? ""
            let fields = try XCTUnwrap(item["fields"] as? [String: Any])
            let id = try XCTUnwrap(UInt32(fields["anchorId"] as? String ?? "", radix: 16), name)
            let made = OCTGroupWrittenTime.packet(messageId: id, writtenMs: Self.ms(fields["writtenMs"]))
            XCTAssertEqual(made, Self.data(item["hex"] as? String ?? ""), name)
            XCTAssertTrue(OCTGroupWrittenTime.isWrittenTime(made), name)
            let read = try XCTUnwrap(OCTGroupWrittenTime.read(made), name)
            let expect = try XCTUnwrap(item["read"] as? [String: Any])
            XCTAssertEqual(read.messageId, UInt32(expect["anchorId"] as? String ?? "", radix: 16), name)
            XCTAssertEqual(read.writtenMs, Self.ms(expect["writtenMs"]), name)
        }
    }

    /// Rule 5: another length, magic, version or id, a bad anchor or no time: dropped without a word. Every 02 69 of any
    /// length is one (the submanager gives it to no other reader); an end of auto-delete (02 68) is not.
    func testEveryDropIsDroppedWithoutAWord() throws {
        let cases = try XCTUnwrap(try written()["drops"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 8)
        for item in cases {
            XCTAssertNil(OCTGroupWrittenTime.read(Self.data(item["hex"] as? String ?? "")), item["name"] as? String ?? "")
        }
        XCTAssertTrue(OCTGroupWrittenTime.isWrittenTime(Self.data("6677881134350269")))
        XCTAssertFalse(OCTGroupWrittenTime.isWrittenTime(Self.data("6677881134350268")))
        XCTAssertFalse(OCTGroupWrittenTime.isWrittenTime(Self.data("66778811343501690A1B2C3D")))
        XCTAssertFalse(OCTGroupWrittenTime.isWrittenTime(Self.data("66778811343502")))
    }

    /// Rule 2: a text of ours that toxcore took more than 10 s after it was written.
    func testATextOfOursSaysWhenAsTheCasesSay() throws {
        let cases = try XCTUnwrap(try written()["goes"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 6)
        for item in cases {
            let facts = try XCTUnwrap(item["facts"] as? [String: Any])
            let goes = (item["expect"] as? [String: Any])?["goes"] as? Bool
            XCTAssertEqual(OCTGroupWrittenTime.goes(writtenMs: Self.ms(facts["writtenMs"]), wentMs: Self.ms(facts["wentMs"])),
                           goes, item["name"] as? String ?? "")
        }
        XCTAssertFalse(OCTGroupWrittenTime.goes(writtenMs: 0, wentMs: 1_797_262_380_000))
    }

    /// Rules 3 to 5: whose packet a text takes, and the moment it is dated by then (MessageClock.shownInterval).
    func testATextTakesThePacketAsTheCasesSay() throws {
        let cases = try XCTUnwrap(try written()["takes"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 8)
        for item in cases {
            let name = item["name"] as? String ?? ""
            let facts = try XCTUnwrap(item["facts"] as? [String: Any])
            let expect = try XCTUnwrap(item["expect"] as? [String: Any])
            let packet = OCTGroupWrittenTimePacket(messageId: UInt32(facts["anchorId"] as? String ?? "", radix: 16) ?? 0,
                                                   writtenMs: Self.ms(facts["writtenMs"]))
            let arrived = Self.ms(facts["arrivedMs"])
            let sent = Self.ms(facts["sentMs"])
            let taken = OCTGroupWrittenTime.takes(authorKey: facts["authorKey"] as? String ?? "",
                                                  messageId: UInt32(facts["messageId"] as? String ?? "", radix: 16) ?? 0,
                                                  arrivedMs: arrived,
                                                  sentMs: sent,
                                                  fromKey: facts["fromKey"] as? String ?? "",
                                                  packet: packet)
            XCTAssertEqual(taken, expect["taken"] as? Bool, name)
            let shown = MessageClock.shownInterval(ours: false,
                                                   sent: Double(taken ? packet.writtenMs : sent) / 1000,
                                                   arrived: Double(arrived) / 1000)
            XCTAssertEqual(shown, Double(Self.ms(expect["shownMs"])) / 1000, accuracy: 0.0005, name)
        }
    }

    /// s17 to s21: the moment a text of a group is dated by, on a row kept as objcTox keeps it: a member's text where it
    /// came, with the time its packet said in tssent; ours by when it was written. Told as it came.
    func testTheMomentsOfTheCasesAreTheOnesShown() throws {
        let cases = try XCTUnwrap(try written()["shown"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 5)
        for item in cases {
            let name = item["name"] as? String ?? ""
            let facts = try XCTUnwrap(item["facts"] as? [String: Any])
            let ours = facts["ours"] as? Bool ?? false
            let sent = Double(Self.ms(facts["sentMs"])) / 1000
            let arrived = Double(Self.ms(facts["arrivedMs"])) / 1000
            let shown = Double(Self.ms((item["expect"] as? [String: Any])?["shownMs"])) / 1000
            XCTAssertEqual(MessageClock.shownInterval(ours: ours, sent: sent, arrived: arrived), shown, accuracy: 0.0005,
                           name)
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            message.messageText?.text = "Salam"
            if ours {
                message.dateInterval = sent
            }
            else {
                message.groupSenderPeerId = 7
                message.groupPrivatePeerPubkey = Self.authorKey.lowercased()
                message.dateInterval = arrived
                message.sortTimestamp = arrived
                message.tssent = sent > 0 ? min(sent, arrived) : 0
                XCTAssertEqual(NotificationFreshness.sentAt(of: message), 0, name)
            }
            XCTAssertEqual(message.isOutgoing(), ours, name)
            XCTAssertEqual(message.shownDate().timeIntervalSince1970, shown, accuracy: 0.001, name)
            XCTAssertEqual(message.shownDateInterval(), shown, accuracy: 0.001, name)
        }
    }

    /// Rule 3: a packet that came before its text waits for it 60 s, at most 64 a group, the oldest going first; the text
    /// never comes: it is gone, and nothing is held for it any more. Its own author's only.
    func testAPacketBeforeItsTextWaitsAMinuteAndNoMoreThanSixtyFour() {
        let waiting = OCTGroupWrittenTime()
        let at: Int64 = 1_797_262_560_000
        let group = "GROUP-A"
        let packet = OCTGroupWrittenTimePacket(messageId: 0x0A1B_2C3D, writtenMs: 1_797_262_380_000)
        waiting.hold(packet, fromKey: Self.authorKey, groupKey: group, nowMs: at)
        XCTAssertEqual(waiting.held(groupKey: group, nowMs: at + kOCTGroupWrittenTimeHoldMs), 1)
        XCTAssertNil(waiting.take(authorKey: Self.otherKey, messageId: 0x0A1B_2C3D, groupKey: group, nowMs: at + 1000))
        XCTAssertNil(waiting.take(authorKey: Self.authorKey, messageId: 0x0A1B_2C3D, groupKey: "GROUP-B", nowMs: at + 1000))
        let taken = waiting.take(authorKey: Self.authorKey.lowercased(), messageId: 0x0A1B_2C3D, groupKey: group.lowercased(),
                                 nowMs: at + kOCTGroupWrittenTimeHoldMs)
        XCTAssertEqual(taken?.writtenMs, 1_797_262_380_000)
        XCTAssertNil(waiting.take(authorKey: Self.authorKey, messageId: 0x0A1B_2C3D, groupKey: group, nowMs: at + 1000))

        waiting.hold(packet, fromKey: Self.authorKey, groupKey: group, nowMs: at)
        XCTAssertEqual(waiting.held(groupKey: group, nowMs: at + kOCTGroupWrittenTimeHoldMs + 1), 0)
        XCTAssertNil(waiting.take(authorKey: Self.authorKey, messageId: 0x0A1B_2C3D, groupKey: group,
                                  nowMs: at + kOCTGroupWrittenTimeHoldMs + 1))

        for id in UInt32(1) ... 1000 {
            waiting.hold(OCTGroupWrittenTimePacket(messageId: id, writtenMs: 1_797_262_380_000), fromKey: Self.authorKey,
                         groupKey: group, nowMs: at)
        }
        XCTAssertEqual(waiting.held(groupKey: group, nowMs: at), kOCTGroupWrittenTimeHeldMost)
        XCTAssertNil(waiting.take(authorKey: Self.authorKey, messageId: 936, groupKey: group, nowMs: at))
        XCTAssertNotNil(waiting.take(authorKey: Self.authorKey, messageId: 937, groupKey: group, nowMs: at))
        XCTAssertEqual(waiting.held(groupKey: group, nowMs: at + kOCTGroupWrittenTimeHoldMs + 1), 0)
    }

    // MARK: - Through the groups submanager

    private func start(memberThere: Bool = true) throws -> (GroupTestBed, WrittenTimeTox) {
        let bed = try GroupTestBed(peerName: "This phone")
        self.bed = bed
        let members = MembersTox(real: bed.tox, selfKey: Self.selfKey, peers: [
            MembersTox.Peer(peerId: 1, key: Self.authorKey, name: "Desktop", role: .user, online: true),
            MembersTox.Peer(peerId: 2, key: Self.otherKey, name: "Other", role: .user, online: true),
        ])
        let tox = WrittenTimeTox(members: members)
        tox.memberThere = memberThere
        let dataSource = WrittenTimeDataSource(tox: tox, realmManager: bed.realmManager)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        groups.setValue(dataSource, forKey: "dataSource")
        self.dataSource = dataSource
        self.groups = groups
        return (bed, tox)
    }

    /// The row of `text` in the bed's group, once it is there (the submanager writes it from its queues).
    private func textRow(_ text: String, in bed: GroupTestBed) throws -> OCTMessageAbstract {
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText.text == %@",
                                    bed.chat.uniqueIdentifier, text)
        let deadline = Date().addingTimeInterval(10)
        while true {
            let rows = try XCTUnwrap(bed.realmManager.objects(with: messageClass, predicate: predicate))
            if rows.count > 0 {
                // The row is of the app's class: the test sees it through its own.
                return unsafeBitCast(rows.object(at: rows.count - 1) as AnyObject, to: OCTMessageAbstract.self)
            }
            guard Date() < deadline else {
                return try XCTUnwrap(nil as OCTMessageAbstract?, "no row of \(text)")
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
    }

    /// A member's text came live 3 minutes after it was written; another member's packet for it changes nothing, its
    /// author's dates it (tssent) and it stays where it came; a second packet changes nothing. A packet that came before
    /// its text dates it when it comes. The bubble, the row of the list and the head of a reply say that time; it is told
    /// as it came.
    func testAMembersTextIsDatedByItsAuthorsPacketAndStandsWhereItCame() throws {
        let (bed, tox) = try start()
        let groups = try XCTUnwrap(self.groups)
        let now = Date().timeIntervalSince1970
        let writtenMs = Int64((now - 180) * 1000)

        groups.tox(tox, groupMessage: "Written at 21:33", type: .normal, groupNumber: bed.group, peerId: 1,
                   messageId: 0x0A1B_2C3D)
        let text = try textRow("Written at 21:33", in: bed)
        let came = text.dateInterval
        XCTAssertGreaterThanOrEqual(came, now.rounded(.down))
        XCTAssertEqual(text.tssent, 0)

        let packet = OCTGroupWrittenTime.packet(messageId: 0x0A1B_2C3D, writtenMs: writtenMs)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 2, data: packet)
        XCTAssertEqual(text.tssent, 0, "another member's packet dated the text")
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        XCTAssertEqual(text.tssent, Double(writtenMs) / 1000, accuracy: 0.001)
        XCTAssertEqual(text.dateInterval, came, "the text moved")
        XCTAssertEqual(text.shownDate().timeIntervalSince1970, Double(writtenMs) / 1000, accuracy: 0.001)
        XCTAssertEqual(text.shownDateInterval(), Double(writtenMs) / 1000, accuracy: 0.001)
        XCTAssertEqual(NotificationFreshness.sentAt(of: text), 0)
        XCTAssertEqual(try XCTUnwrap(AirListDataSource.shownDate(of: bed.chat)).timeIntervalSince1970,
                       Double(writtenMs) / 1000, accuracy: 0.001)
        let own = ChatReplyController.OwnAuthor(name: "This phone", publicKey: Self.selfKey)
        let head = try XCTUnwrap(ChatReplyController.replyMeta(for: text, own: own, friend: { _ in nil }))
        XCTAssertEqual(head.sortTimestampMs, writtenMs)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupWrittenTime.packet(messageId: 0x0A1B_2C3D, writtenMs: writtenMs - 60_000))
        XCTAssertEqual(text.tssent, Double(writtenMs) / 1000, accuracy: 0.001, "a second packet changed it")

        // The packet first, then its text.
        let earlierMs = Int64((now - 600) * 1000)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupWrittenTime.packet(messageId: 0x0A1B_2C3E, writtenMs: earlierMs))
        groups.tox(tox, groupMessage: "Its packet came first", type: .normal, groupNumber: bed.group, peerId: 1,
                   messageId: 0x0A1B_2C3E)
        let second = try textRow("Its packet came first", in: bed)
        XCTAssertEqual(second.tssent, Double(earlierMs) / 1000, accuracy: 0.001)
        XCTAssertGreaterThanOrEqual(second.dateInterval, came)

        // Another member's text with the id of the author's packet that waits takes nothing.
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupWrittenTime.packet(messageId: 0x0A1B_2C3F, writtenMs: earlierMs))
        groups.tox(tox, groupMessage: "Of another member", type: .normal, groupNumber: bed.group, peerId: 2,
                   messageId: 0x0A1B_2C3F)
        XCTAssertEqual(try textRow("Of another member", in: bed).tssent, 0)
    }

    /// Rule 2: a text of ours written while the group took no text goes once a member is there; it went more than 10 s
    /// after it was written (its row's time), so its packet goes right after it with that time and the id toxcore gave
    /// it. One that goes at once says nothing more.
    func testATextOfOursThatWaitedSaysWhenItWasWritten() throws {
        let (bed, tox) = try start(memberThere: false)
        let groups = try XCTUnwrap(self.groups)
        let api = groups as AnyObject as! OCTSubmanagerGroups
        api.sendMessage(to: bed.chat, text: "Written alone", type: .normal, successBlock: nil, failureBlock: nil)
        let waited = try textRow("Written alone", in: bed)
        XCTAssertTrue(waited.groupPendingSend, "the text does not wait for the group")
        let realm = try XCTUnwrap(bed.realmManager.realm)
        realm.beginWriteTransaction()
        waited.dateInterval -= 180
        try realm.commitWriteTransaction()
        let writtenMs = Int64((waited.dateInterval * 1000).rounded())

        tox.memberThere = true
        XCTAssertTrue(groups.flushPendingGroupMessages(for: bed.chat))
        XCTAssertEqual(tox.wire, ["text Written alone", "02 69"])
        let sent = try XCTUnwrap(tox.packets.first)
        let read = try XCTUnwrap(OCTGroupWrittenTime.read(sent))
        XCTAssertEqual(read.messageId, tox.lastMessageId)
        XCTAssertEqual(read.writtenMs, writtenMs)

        api.sendMessage(to: bed.chat, text: "At once", type: .normal, successBlock: nil, failureBlock: nil)
        let deadline = Date().addingTimeInterval(10)
        while !tox.wire.contains("text At once"), Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertEqual(tox.wire, ["text Written alone", "02 69", "text At once"])
    }

    /// Rule 6: the history a group relays dates a member's text by the moment it is dated by here (the signed twin takes
    /// the same time).
    func testTheHistoryARelayedTextGoesWithDatesItAsHere() throws {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        let source = try String(contentsOf: root.appendingPathComponent(
            "local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcGroupHistSync.m"), encoding: .utf8)
        XCTAssertTrue(source.contains("dateInterval:[message shownDateInterval]"), "01 02")
        XCTAssertFalse(source.contains("dateInterval:message.dateInterval"), "01 02")
    }
}

/// Stands in for OCTTox: the members (MembersTox), a group that is connected and reaches somebody while the member is
/// there, and what goes to it: the texts toxcore takes, with the ids it gives them, and the packets 02 69. Read from the
/// tox queue: locked.
private final class WrittenTimeTox: NSObject {
    private let members: MembersTox
    private let lock = NSLock()
    private var there = true
    private var sent: [String] = []
    private var custom: [Data] = []
    private var lastId: UInt32 = 0x0BEE_0000

    init(members: MembersTox) {
        self.members = members
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }

    var memberThere: Bool {
        get { return locked { there } }
        set { locked { there = newValue } }
    }

    var wire: [String] {
        return locked { sent }
    }

    var packets: [Data] {
        return locked { custom }
    }

    var lastMessageId: UInt32 {
        return locked { lastId }
    }

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return 1
    }

    /// You, and the members while there.
    @objc(groupPeerCountForGroupNumber:error:)
    func groupPeerCount(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        return locked { there ? 3 : 1 }
    }

    @objc(groupSendMessage:type:groupNumber:messageId:error:)
    func groupSendMessage(_ message: String,
                          type: OCTToxMessageType,
                          groupNumber: OCTToxGroupNumber,
                          messageId: UnsafeMutablePointer<UInt32>?,
                          error: NSErrorPointer) -> Bool {
        let id: UInt32 = locked {
            lastId += 1
            sent.append("text \(message)")
            return lastId
        }
        messageId?.pointee = id
        return true
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        if OCTGroupWrittenTime.isWrittenTime(data) {
            locked {
                sent.append("02 69")
                custom.append(data)
            }
        }
        return true
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox; our own node is
/// online.
private final class WrittenTimeDataSource: NSObject {
    private let tox: WrittenTimeTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: WrittenTimeTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return true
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
}
