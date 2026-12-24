// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 48): the private messages a group holds unread (OCTSubmanagerGroups.totalUnreadPrivateMessageCount) come
 from one read of the group's private messages. They came from a read for each member the group lists
 (unreadPrivateMessageCount(forPeerId:in:)), and the chat list counts every group so. The count stays the one those
 reads by member make of the same rows, whatever the read dates of the members and of the group: a group of 100
 members, their private messages before, at and after both dates, ours to them, their texts to all, a member's to
 another member, those of another group, a member listed twice and a member kept under a negative number.
 */
final class GroupPrivateUnreadOneReadTests: XCTestCase {
    private var beds: [GroupTestBed] = []
    private var reads: MessageReads?

    override func tearDown() {
        reads?.restore()
        reads = nil
        beds.forEach { $0.remove() }
        beds = []
        super.tearDown()
    }

    /// One read of the messages, and the count the reads by member make: as filled, once the group is read later than
    /// most of its members, once members read theirs, one of them before the group, and once new messages came.
    func testAGroupOfAHundredMembersReadsItsPrivateMessagesOnceAndCountsAsTheReadsByMember() throws {
        let world = PrivateWorld(bed: try bed())
        try world.fill()
        XCTAssertEqual(try world.rows(), 102, "the group does not list its 100 members, one twice and one negative")
        let reads = try MessageReads()
        self.reads = reads

        let filled = try countOnce(world, reads)
        XCTAssertEqual(filled, PrivateWorld.filledCount, "the count of the private messages as filled")

        world.readGroup(at: PrivateWorld.start + 120)
        _ = try countOnce(world, reads)

        world.readMember(9, at: PrivateWorld.start + 400)
        world.readMember(10, at: PrivateWorld.start + 60)
        _ = try countOnce(world, reads)

        try world.receive(from: [9, 11, 12], at: PrivateWorld.start + 500)
        let last = try countOnce(world, reads)
        XCTAssertGreaterThan(last, 0)
    }

    /// A group that lists no member counts nothing and reads no message.
    func testAGroupThatListsNoMemberReadsNoMessage() throws {
        let world = PrivateWorld(bed: try bed())
        XCTAssertEqual(try world.rows(), 0)
        let reads = try MessageReads()
        self.reads = reads

        XCTAssertEqual(world.bed.groups.totalUnreadPrivateMessageCount(for: world.bed.chat), 0)
        XCTAssertEqual(reads.count, 0, "a group that lists no member read its messages")
    }

    // MARK: - Helpers

    private func bed() throws -> GroupTestBed {
        let bed = try GroupTestBed(peerName: "Tester")
        beds.append(bed)
        return bed
    }

    /// The group's count, which reads the messages once, and the same as the sum of the reads by member, one each.
    private func countOnce(_ world: PrivateWorld, _ reads: MessageReads,
                           file: StaticString = #filePath, line: UInt = #line) throws -> Int {
        reads.count = 0
        let total = Int(world.bed.groups.totalUnreadPrivateMessageCount(for: world.bed.chat))
        XCTAssertEqual(reads.count, 1, "the group's private messages were not read once", file: file, line: line)

        reads.count = 0
        let byMember = try world.countByMember()
        let rows = try world.rows()
        XCTAssertEqual(reads.count, rows, "the reads by member are not one for each member", file: file, line: line)
        XCTAssertEqual(total, byMember, "the count is not the one of the reads by member", file: file, line: line)
        return total
    }
}

/// A group of the test's own (GroupTestBed) and what it holds, every object of the app's copy of its class.
private final class PrivateWorld {
    /// The group's read date as filled.
    static let start: TimeInterval = 1_800_000_000
    /// What the group holds unread as filled: of the 75 members who wrote to us (not every fourth one), a member read
    /// after the group (every third one from the second) counts the message after their read date, and the one before
    /// it if they are past the 50th; any other counts both. The second row of member 1 counts their two once more.
    static var filledCount: Int {
        let byMember = (1 ... 100).filter { $0 % 4 != 0 }.reduce(0) { total, member in
            total + (member % 3 == 2 ? (member > 50 ? 2 : 1) : 2)
        }
        return byMember + 2
    }

    let bed: GroupTestBed

    init(bed: GroupTestBed) {
        self.bed = bed
    }

    private var chatKey: String {
        return bed.chat.uniqueIdentifier
    }

    /// The rows of the members the group lists.
    private func memberRows() throws -> RLMResults<AnyObject> {
        return bed.realmManager.objects(with: try GroupTestBed.appClass("OCTGroupPeer", as: AnyClass.self),
                                        predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chatKey))
    }

    func rows() throws -> Int {
        return Int(try memberRows().count)
    }

    /// The members 1 to 100, their read dates by thirds: never, before the group's and after it. Each member but
    /// every fourth wrote to us three times: before the group's read date, 50 s after it and 150 s after it (and a
    /// second more for each number); member 1 wrote once more at the group's read date and member 2 at their own. We
    /// wrote to every fifth, every seventh wrote to all, the third wrote to the fourth, a member of another group wrote
    /// to us, member 1 is listed a second time (a row under a key of its own) and a member kept under the number -3
    /// wrote to us too.
    func fill() throws {
        let start = PrivateWorld.start
        var objects: [RLMObject] = []
        for member in Int32(1) ... 100 {
            objects.append(try row(member, read: [0, start - 100, start + 100][Int(member % 3)]))
            let delay = TimeInterval(member)
            if member % 4 != 0 {
                for date in [start - 50 - delay, start + 50 + delay, start + 150 + delay] {
                    objects.append(try message(by: member, to: member, privately: true, at: date))
                }
            }
            if member % 5 == 0 {
                objects.append(try message(by: 0, to: member, privately: true, at: start + 200))
            }
            if member % 7 == 0 {
                objects.append(try message(by: member, to: 0, privately: false, at: start + 300))
            }
        }
        objects.append(try message(by: 1, to: 1, privately: true, at: start))
        objects.append(try message(by: 2, to: 2, privately: true, at: start + 100))
        objects.append(try message(by: 3, to: 4, privately: true, at: start + 400))
        objects.append(try message(by: 1, to: 1, privately: true, at: start + 500, in: "another group"))
        objects.append(try row(1, read: start + 1000, key: "a second row of member 1"))
        objects.append(try row(-3, read: 0))
        objects.append(try message(by: -3, to: -3, privately: true, at: start + 600))
        try add(objects)
        readGroup(at: start)
    }

    func readGroup(at date: TimeInterval) {
        bed.realmManager.update(bed.chat, with: {
            ($0 as AnyObject).setValue(date, forKey: "lastReadDateInterval")
        })
    }

    /// As the private chat with the member marks it read.
    func readMember(_ member: Int32, at date: TimeInterval) {
        bed.groups.setPrivateLastReadDateInterval(date, peerId: UInt32(bitPattern: member), for: bed.chat)
    }

    /// A private message from each of `members` to us at `date`.
    func receive(from members: [Int32], at date: TimeInterval) throws {
        try add(try members.map { try message(by: $0, to: $0, privately: true, at: date) })
    }

    /// The count as it was made: a read for each member listed (unreadPrivateMessageCount(forPeerId:in:)).
    func countByMember() throws -> Int {
        let rows = try memberRows()
        var total = 0
        for index in 0 ..< rows.count {
            let row = unsafeBitCast(rows.object(at: index) as AnyObject, to: OCTGroupPeer.self)
            total += Int(bed.groups.unreadPrivateMessageCount(forPeerId: UInt32(bitPattern: row.peerId), in: bed.chat))
        }
        return total
    }

    /// The objects in one write.
    private func add(_ objects: [RLMObject]) throws {
        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        for object in objects {
            realm.add(object)
        }
        try realm.commitWriteTransaction()
    }

    /// The row of a member as objcTox keeps it, under the key of its number, unsigned, unless `key` names another.
    private func row(_ member: Int32, read: TimeInterval, key: String? = nil) throws -> OCTGroupPeer {
        let row = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        row.uniqueIdentifier = key ?? "\(chatKey):\(UInt32(bitPattern: member))"
        row.chatUniqueIdentifier = chatKey
        row.peerId = member
        row.peerName = "Member \(member)"
        row.privateLastReadDateInterval = read
        return row
    }

    /// A text of `author` (0 for us) in the group, or in the chat `chat`, private to `other` when `privately`.
    private func message(by author: Int32, to other: Int32, privately: Bool, at date: TimeInterval,
                         in chat: String? = nil) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = "From \(author) to \(other)"
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat ?? chatKey
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = author
        message.groupPrivateMessage = privately
        message.groupPrivatePeerId = privately ? other : 0
        message.messageText = text
        return message
    }
}

/// Counts the reads of messages of the app's copy of objcTox while it is installed: +[OCTMessageAbstract
/// objectsInRealm:withPredicate:], which every read of messages of OCTRealmManager goes through, each still answered.
/// The method is RLMObject's, for every class of the profile: only those of OCTMessageAbstract count. restore() puts
/// it back.
private final class MessageReads {
    private typealias Read = @convention(c) (AnyObject, Selector, AnyObject, NSPredicate?) -> AnyObject?
    private typealias CountedRead = @convention(block) (AnyObject, AnyObject, NSPredicate?) -> AnyObject?
    var count = 0
    private let method: Method
    private let original: IMP
    private var counting: IMP?

    init() throws {
        let selector = NSSelectorFromString("objectsInRealm:withPredicate:")
        let messages: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        guard let method = class_getClassMethod(messages, selector) else {
            throw NSError(domain: "GroupPrivateUnreadOneReadTests", code: 1,
                          userInfo: [NSLocalizedDescriptionKey: "no read of messages to count"])
        }
        self.method = method
        original = method_getImplementation(method)
        let answer = unsafeBitCast(original, to: Read.self)
        let messagesClass: AnyObject = messages
        let counted: CountedRead = { [weak self] asked, realm, predicate in
            if asked === messagesClass {
                self?.count += 1
            }
            return answer(asked, selector, realm, predicate)
        }
        let counting = imp_implementationWithBlock(counted)
        self.counting = counting
        method_setImplementation(method, counting)
    }

    func restore() {
        method_setImplementation(method, original)
        if let counting = counting {
            imp_removeBlock(counting)
            self.counting = nil
        }
    }
}
