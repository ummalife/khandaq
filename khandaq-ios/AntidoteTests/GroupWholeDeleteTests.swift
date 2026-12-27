// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 3): any delete of a part of a whole of a group takes the whole,
 each part with its tombstone, so that no part of it is stored again when it comes again, and a part that went with
 its whole goes no second time. Through the groups and the chats submanagers of objcTox over a profile of the test's
 own (GroupWholeDeleteWorld): a 0x42 of its author that names its first part, a part after it or its last, a whole
 stored newest first too; the end of the timer of a part, told with the rows and the events of all its parts, so that
 the notification of the whole, which is its first part's, goes with them; Delete for me by any part; Delete for
 everyone of a whole of ours, a 0x42 for each of its parts that went. A 0x42 of another member or of no row takes
 nothing, and a row of no whole goes alone, as before. A whole of ours bears the record of 7.9 as I-A3.1 writes it, on
 each of its parts, a part that waits as its rest too, whose places are 0 while it waits, its rows read by their dates.
 */
final class GroupWholeDeleteTests: XCTestCase {
    private static let words = ["Peace be ", "upon you ", "all"]
    private static let ids: [UInt32] = [0x11, 0x12, 0x13]

    private var worlds: [GroupWholeDeleteWorld] = []

    override func tearDown() {
        worlds.forEach { $0.close() }
        worlds = []
        super.tearDown()
    }

    // MARK: - A 0x42

    /// A 0x42 of its author that names any part of a whole of three, its first, the middle or the last, takes the three
    /// rows, each with its tombstone; a text of another member stays.
    func testA0x42OfItsAuthorNamingAnyPartTakesTheWholeEachWithItsTombstone() throws {
        for named in Self.ids {
            let world = try make()
            let parts = try world.whole(Self.words, ids: Self.ids)
            let other = try world.store("Salam", id: 0x21, by: .other)

            world.delete(named, from: .author)

            XCTAssertEqual(parts.map { $0.isInvalidated }, [true, true, true], "named \(named)")
            XCTAssertFalse(other.isInvalidated, "named \(named): a text of another member went")
            world.comeAgain(Self.words, ids: Self.ids, from: .author)
            XCTAssertEqual(try world.words(of: .author), [], "named \(named): a part was stored again")
        }
    }

    /// A 0x42 of another member that names a part of the whole, and one of its author that names no row, take nothing.
    func testA0x42OfAnotherMemberOrOfNoRowTakesNothing() throws {
        let world = try make()
        let parts = try world.whole(Self.words, ids: Self.ids)

        world.delete(0x12, from: .other)
        world.delete(0x99, from: .author)

        XCTAssertEqual(parts.map { $0.isInvalidated }, [false, false, false])
        XCTAssertEqual(parts.map { $0.groupWholeIndex }, [1, 2, 3], "the whole is one no more")
    }

    /// A whole whose later parts were stored before its first, as the history serves the newest first, goes whole by
    /// a 0x42 that names its first part.
    func testAWholeStoredNewestFirstGoesWhole() throws {
        let world = try make()
        let parts = try world.whole(Self.words, ids: Self.ids, newestFirst: true)

        world.delete(0x11, from: .author)

        XCTAssertEqual(parts.map { $0.isInvalidated }, [true, true, true])
    }

    /// The 0x42 of each other part, as Delete for everyone sends them, finds no row once the whole went: nothing more
    /// goes, and nothing fails. A text of its author of no whole stays.
    func testAPartThatWentWithItsWholeGoesNoSecondTime() throws {
        let world = try make()
        let parts = try world.whole(Self.words, ids: Self.ids)
        let alone = try world.store("And peace", id: 0x14, by: .author)

        for id in Self.ids {
            world.delete(id, from: .author)
        }

        XCTAssertEqual(parts.map { $0.isInvalidated }, [true, true, true])
        XCTAssertFalse(alone.isInvalidated)
        XCTAssertEqual(try world.words(of: .author), ["And peace"])
    }

    /// A text of no whole goes alone, as before, with its tombstone; a whole of the same member stays.
    func testA0x42OfARowOfNoWholeTakesItAlone() throws {
        let world = try make()
        let parts = try world.whole(Self.words, ids: Self.ids)
        let alone = try world.store("And peace", id: 0x14, by: .author)

        world.delete(0x14, from: .author)

        XCTAssertTrue(alone.isInvalidated)
        XCTAssertEqual(parts.map { $0.isInvalidated }, [false, false, false])
        world.comeAgain(["And peace"], ids: [0x14], from: .author)
        XCTAssertEqual(try world.words(of: .author), Self.words, "the text was stored again")
    }

    // MARK: - The end of a timer

    /// The end of the timer of a part after the first takes the whole: the three rows go, each with its tombstone, and
    /// the sweep tells of the three, their rows and their events, the one the app keys the notification of the whole
    /// by, its first part's, among them. A text of another member stays.
    func testTheEndOfAPartTakesTheWholeAndTellsOfEachPart() throws {
        let world = try make()
        let parts = try world.whole(Self.words, ids: Self.ids)
        let other = try world.store("Salam", id: 0x21, by: .other)
        let identifiers = parts.compactMap { $0.uniqueIdentifier }
        let events = parts.compactMap { NotificationCoordinator.groupEventKey(of: $0) }
        XCTAssertEqual(events.count, 3, "a part has no event")
        try world.write {
            parts[1].autoDeleteExpires = 1
        }

        let told = world.sweep()

        XCTAssertEqual(parts.map { $0.isInvalidated }, [true, true, true])
        XCTAssertFalse(other.isInvalidated, "a text before its end went")
        XCTAssertEqual(Set(told.identifiers), Set(identifiers), "the rows told")
        XCTAssertEqual(Set(told.events), Set(events), "the events told")
        world.comeAgain(Self.words, ids: Self.ids, from: .author)
        XCTAssertEqual(try world.words(of: .author), [], "a part was stored again")
    }

    // MARK: - Delete for me

    /// Delete for me of the first part or of a later one takes the whole, each part with its tombstone; a text of no
    /// whole picked with it goes too, as before, and a text of another member stays.
    func testDeleteForMeOfAnyPartTakesTheWhole() throws {
        for picked in [0, 2] {
            let world = try make()
            let parts = try world.whole(Self.words, ids: Self.ids)
            let alone = try world.store("And peace", id: 0x14, by: .author)
            let other = try world.store("Salam", id: 0x21, by: .other)

            world.api.removeGroupMessages([parts[picked], alone], in: world.bed.chat)

            XCTAssertEqual(parts.map { $0.isInvalidated }, [true, true, true], "picked part \(picked + 1)")
            XCTAssertTrue(alone.isInvalidated)
            XCTAssertFalse(other.isInvalidated)
            world.comeAgain(Self.words + ["And peace"], ids: Self.ids + [0x14], from: .author)
            XCTAssertEqual(try world.words(of: .author), [], "picked part \(picked + 1): a row was stored again")
        }
    }

    /// Two parts of one whole picked together, as Select picks them, take it once, and nothing fails.
    func testDeleteForMeOfTwoPartsOfOneWholeTakesItOnce() throws {
        let world = try make()
        let parts = try world.whole(Self.words, ids: Self.ids)

        world.api.removeGroupMessages([parts[2], parts[0]], in: world.bed.chat)

        XCTAssertEqual(parts.map { $0.isInvalidated }, [true, true, true])
    }

    // MARK: - Delete for everyone

    /// Delete for everyone of any part of a whole of ours, its first, a part after it or the rest that waits: a 0x42
    /// for each part that went, in the order of the parts, none for the rest, which has no id, and every row goes.
    func testDeleteForEveryoneOfAWholeOfOursSendsA0x42ForEachPartThatWent() throws {
        for picked in [0, 1, 2] {
            let world = try make()
            let parts = try world.ours(Self.words, ids: [0x31, 0x32, nil])
            let count = world.tox.sent.count

            world.api.deleteGroupMessage(forBoth: parts[picked], in: world.bed.chat)

            XCTAssertEqual(world.deletesSent(since: count), [0x31, 0x32], "picked part \(picked + 1)")
            XCTAssertEqual(parts.map { $0.isInvalidated }, [true, true, true], "picked part \(picked + 1)")
        }
    }

    /// Delete for everyone of a text of ours of one message, as before: one 0x42 and its row alone; a whole of ours
    /// stays.
    func testDeleteForEveryoneOfATextOfOneMessageIsAsBefore() throws {
        let world = try make()
        let parts = try world.ours(Self.words, ids: [0x31, 0x32, 0x33])
        let alone = try world.ourText("See you", id: 0x51)
        let count = world.tox.sent.count

        world.api.deleteGroupMessage(forBoth: alone, in: world.bed.chat)

        XCTAssertEqual(world.deletesSent(since: count), [0x51])
        XCTAssertTrue(alone.isInvalidated)
        XCTAssertEqual(parts.map { $0.isInvalidated }, [false, false, false])
    }

    private func make() throws -> GroupWholeDeleteWorld {
        let world = try GroupWholeDeleteWorld()
        worlds.append(world)
        return world
    }
}

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 3; docs/GROUP-MODERATION.md Q16): a 0x42 of its author and a
/// deletion of a moderator that name any part of a whole take the whole where the rows go here as at their end, and
/// the screens and the notifications are told of every part, its row and its event, each once: the notification of
/// the whole, its first part's, goes whichever part is named. Through the groups submanager over a profile of the
/// test's own, with the stand-in for Tox of the moderation's tests (PhotoTox), which names a moderator and the author.
final class GroupWholeGoneHereTests: XCTestCase {
    private static let selfKey = String(repeating: "5E", count: 32)
    private static let moderatorKey = String(repeating: "22", count: 32)
    private static let authorKey = String(repeating: "A1", count: 32)
    private static let author: UInt32 = 5
    private static let words = ["Peace be ", "upon you ", "all"]
    private static let ids: [UInt32] = [0x11, 0x12, 0x13]

    private var beds: [GroupTestBed] = []
    /// The stand-ins and the submanager of each bed: the data source of a submanager is weak.
    private var kept: [AnyObject] = []

    override func tearDown() {
        beds.forEach { $0.remove() }
        beds = []
        kept = []
        super.tearDown()
    }

    /// A 0x42 of its author that names any part of a whole of three, its first, the middle or the last: the three
    /// rows go, and the screens and the notifications are told of each of them, its row and its event, once.
    func testA0x42OfAnyPartTellsOfEveryPartOnce() throws {
        for named in Self.ids {
            try assertEveryPartGoesToldOnce(named: named) { bed, _, groups in
                let time = UInt32(Date().timeIntervalSince1970)
                let packet: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x42] + bigEndian(named)
                    + bigEndian(time)
                XCTAssertTrue(groups.handleIncomingGroupDeletePacket(withGroupNumber: bed.group, peerId: Self.author,
                                                                     data: Data(packet)))
            }
        }
    }

    /// A deletion of the moderator that names any part of the author's whole of three: the same.
    func testADeletionOfAModeratorOfAnyPartTellsOfEveryPartOnce() throws {
        for named in Self.ids {
            try assertEveryPartGoesToldOnce(named: named) { bed, tox, groups in
                let key = OCTNewMemberHistory.data(hex: Self.authorKey) ?? Data()
                let now = UInt64(Date().timeIntervalSince1970)
                let deletion = ModerationClasses.entry.deletionOfText(key: key, at: now, textId: named)
                let packet = ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange,
                                                                   entries: [deletion])
                groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
            }
        }
    }

    /// A whole of three in a group of its own, `delete` run on it; then the three rows are gone, and the screens
    /// and the notifications were told of each, its row and its event, once
    /// (kOCTAutoDeleteDidRemoveMessagesNotification).
    private func assertEveryPartGoesToldOnce(named: UInt32,
                                             _ delete: (GroupTestBed, PhotoTox, OCTSubmanagerGroupsImpl) throws -> Void,
                                             file: StaticString = #filePath, line: UInt = #line) throws {
        let (bed, tox, groups, center) = try start()
        let parts = try whole(in: bed)
        let identifiers = parts.compactMap { $0.uniqueIdentifier }
        let events = parts.compactMap { NotificationCoordinator.groupEventKey(of: $0) }
        XCTAssertEqual(events.count, 3, "a part has no event", file: file, line: line)
        var told: (identifiers: [String], events: [String]) = ([], [])
        let observer = center.addObserver(forName: .octAutoDeleteDidRemoveMessages, object: nil, queue: nil) { note in
            told.identifiers += note.userInfo?[kOCTAutoDeleteRemovedIdentifiersKey] as? [String] ?? []
            told.events += note.userInfo?[kOCTAutoDeleteRemovedEventKeysKey] as? [String] ?? []
        }
        defer { center.removeObserver(observer) }

        try delete(bed, tox, groups)

        XCTAssertEqual(parts.map { $0.isInvalidated }, [true, true, true], "named \(named): the rows", file: file,
                       line: line)
        XCTAssertEqual(told.identifiers.sorted(), identifiers.sorted(), "named \(named): the rows told", file: file,
                       line: line)
        XCTAssertEqual(told.events.sorted(), events.sorted(), "named \(named): the events told", file: file, line: line)
    }

    /// A group of its own with the groups submanager over it, as the moderation's tests make one: we are a member of
    /// it, peer 1 its moderator and peer 5 the author.
    private func start() throws -> (GroupTestBed, PhotoTox, OCTSubmanagerGroupsImpl, NotificationCenter) {
        let bed = try GroupTestBed(peerName: "This phone")
        beds.append(bed)
        let members = MembersTox(real: bed.tox, selfKey: Self.selfKey, peers: [
            MembersTox.Peer(peerId: 1, key: Self.moderatorKey, name: "Moderator", role: .moderator, online: true),
            MembersTox.Peer(peerId: Self.author, key: Self.authorKey, name: "Author", role: .user, online: true),
        ])
        let tox = PhotoTox(members: members, real: bed.tox, selfKey: Self.selfKey, selfRole: .user)
        let source = PhotoDataSource(tox: tox, realmManager: bed.realmManager)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(source, forKey: "dataSource")
        kept += [members, tox, source, groups] as [AnyObject]
        return (bed, tox, groups, source.managerGetNotificationCenter())
    }

    /// The author's texts with the ids `ids`, as objcTox stores those that came live, bound as one whole of their
    /// words as objcTox binds one as its last part comes.
    private func whole(in bed: GroupTestBed) throws -> [OCTMessageAbstract] {
        let first = Date().timeIntervalSince1970 - 600
        let rows = try Self.words.indices.map { place -> OCTMessageAbstract in
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = Self.words[place]
            text.messageId = OCTToxMessageId(bitPattern: Self.ids[place])
            text.groupPeerName = "Author"
            text.groupSenderPubkey = Self.authorKey
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = bed.chat.uniqueIdentifier
            message.dateInterval = first + Double(place)
            message.sortTimestamp = message.dateInterval
            message.groupSenderPeerId = Int32(Self.author)
            message.groupPrivatePeerPubkey = Self.authorKey.lowercased()
            message.messageText = text
            bed.realmManager.add(message)
            return message
        }
        XCTAssertTrue(bed.realmManager.bindGroupWhole(rows: rows.map { $0.uniqueIdentifier ?? "" }, in: bed.chat,
                                                      author: Self.authorKey, words: Self.words.joined(),
                                                      map: Data([0x6E])),
                      "the texts are not bound as a whole")
        XCTAssertEqual(rows.map { $0.groupWholeIndex }, [1, 2, 3])
        return rows
    }

    private func bigEndian(_ value: UInt32) -> [UInt8] {
        return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
    }
}

/// The groups and the chats submanagers of objcTox over a profile of their own (GroupTestBed), with a stand-in for Tox
/// that names two members, an author and another (MembersTox), and keeps every packet that goes to the group; the
/// chats submanager keeps the book of the timers, which the groups submanager hands the delete of a group's rows at
/// their end (GroupWholeDeleteTests, GroupWholeEditTests).
final class GroupWholeDeleteWorld {
    enum Member {
        case author, other

        var peer: UInt32 {
            return self == .author ? 5 : 6
        }

        var key: String {
            return String(repeating: self == .author ? "A1" : "B2", count: 32)
        }

        var name: String {
            return self == .author ? "Author" : "Other member"
        }
    }

    /// What the sweep at the end of a timer told: the rows and their events.
    struct Told {
        var identifiers: [String] = []
        var events: [String] = []
    }

    let bed: GroupTestBed
    let tox: GroupWholePacketsTox
    let groups: OCTSubmanagerGroupsImpl
    let chats: OCTSubmanagerChatsImpl
    private let source: GroupWholeDeleteSource
    /// When the text stored last came.
    private var clock = Date().timeIntervalSince1970 - 600

    var api: OCTSubmanagerGroups {
        // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
        return groups as AnyObject as! OCTSubmanagerGroups
    }

    init() throws {
        let bed = try GroupTestBed(peerName: "This phone")
        let peers = [Member.author, Member.other].map {
            MembersTox.Peer(peerId: $0.peer, key: $0.key, name: $0.name, role: .user, online: true)
        }
        let members = MembersTox(real: bed.tox, selfKey: try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group),
                                 peers: peers)
        let tox = GroupWholePacketsTox(members: members)
        let source = GroupWholeDeleteSource(tox: tox, realmManager: bed.realmManager)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        let chats = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: OCTSubmanagerChatsImpl.Type.self).init()
        // The data source is weak: the world keeps it.
        groups.setValue(source, forKey: "dataSource")
        chats.setValue(source, forKey: "dataSource")
        source.chats = chats
        self.bed = bed
        self.tox = tox
        self.source = source
        self.groups = groups
        self.chats = chats
        chats.configure()
        // As the groups submanager takes the book as it starts: it hands it the delete of a group's rows at their end.
        XCTAssertNotNil(groups.value(forKey: "autoDeleteBook"), "the chats submanager keeps no book of the timers")
    }

    func close() {
        bed.remove()
    }

    /// A text of `member` as objcTox stores one that came live: the id toxcore gave it, their peer number, their key
    /// on the row in lower case and on its text; a second after the one stored before it, or at `date`.
    func store(_ words: String, id: UInt32, by member: Member,
               at date: TimeInterval? = nil) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.messageId = OCTToxMessageId(bitPattern: id)
        text.groupPeerName = member.name
        text.groupSenderPubkey = member.key
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        clock = max(clock + 1, date ?? 0)
        message.chatUniqueIdentifier = bed.chat.uniqueIdentifier
        message.dateInterval = date ?? clock
        message.sortTimestamp = message.dateInterval
        message.groupSenderPeerId = Int32(member.peer)
        message.groupPrivatePeerPubkey = member.key.lowercased()
        message.messageText = text
        bed.realmManager.add(message)
        return message
    }

    /// The texts `parts` of `member` with the ids `ids`, bound as one whole of their words as objcTox binds one as its
    /// last part comes; stored newest first, as the history serves them, when asked.
    func whole(_ parts: [String], ids: [UInt32], by member: Member = .author,
               newestFirst: Bool = false) throws -> [OCTMessageAbstract] {
        let first = clock + 1
        clock += Double(parts.count)
        var rows: [Int: OCTMessageAbstract] = [:]
        for place in newestFirst ? Array(parts.indices.reversed()) : Array(parts.indices) {
            rows[place] = try store(parts[place], id: ids[place], by: member, at: first + Double(place))
        }
        let bound = parts.indices.compactMap { rows[$0] }
        XCTAssertTrue(bed.realmManager.bindGroupWhole(rows: bound.map { $0.uniqueIdentifier ?? "" }, in: bed.chat,
                                                      author: member.key, words: parts.joined(), map: Data([0x6E])),
                      "the texts are not bound as a whole")
        XCTAssertEqual(bound.map { $0.groupWholeIndex }, Array(1...bound.count))
        return bound
    }

    /// A text of ours as objcTox keeps one: with the id toxcore gave it, or waiting for the group with none (nil).
    func ourText(_ words: String, id: UInt32?) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.messageId = OCTToxMessageId(bitPattern: id ?? 0)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        clock += 1
        message.chatUniqueIdentifier = bed.chat.uniqueIdentifier
        message.dateInterval = clock
        message.sortTimestamp = clock
        message.groupPendingSend = id == nil
        message.messageText = text
        bed.realmManager.add(message)
        return message
    }

    /// Texts of ours, each with the id toxcore gave it or waiting for the group (nil), with the record of one whole of
    /// ours as I-A3.1 writes it where its map goes (7.9): each part its first, a part that waits as its rest too, and
    /// the first its map; once no part waits, each part its place from 1 and the first the words of the whole, and
    /// while one does, the places 0 and no words.
    func ours(_ parts: [String], ids: [UInt32?]) throws -> [OCTMessageAbstract] {
        let rows = try zip(parts, ids).map { try ourText($0.0, id: $0.1) }
        let restWaits = ids.contains { $0 == nil }
        try write {
            for (place, row) in rows.enumerated() {
                row.groupWholeFirst = rows[0].uniqueIdentifier
                row.groupWholeIndex = restWaits ? 0 : place + 1
            }
            rows[0].messageText?.groupWholeWords = restWaits ? nil : parts.joined()
            rows[0].messageText?.groupWholeMap = Data([0x6E])
        }
        return rows
    }

    func write(_ change: () -> Void) throws {
        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }

    /// A delete for everyone (0x42) of `member`'s text `id`, as toxcore hands it over.
    func delete(_ id: UInt32, from member: Member) {
        let time = UInt32(Date().timeIntervalSince1970)
        let packet: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x42] + bigEndian(id) + bigEndian(time)
        XCTAssertTrue(groups.handleIncomingGroupDeletePacket(withGroupNumber: bed.group, peerId: member.peer,
                                                             data: Data(packet)))
    }

    /// The texts of `member` again, as toxcore hands them over live with their ids, as their author's client sends
    /// them again.
    func comeAgain(_ words: [String], ids: [UInt32], from member: Member) {
        for (text, id) in zip(words, ids) {
            groups.tox(tox, groupMessage: text, type: .normal, groupNumber: bed.group, peerId: member.peer,
                       messageId: id)
        }
    }

    /// The words of the texts of `member` in the chat, in the order they are dated.
    func words(of member: Member) throws -> [String] {
        let found = try XCTUnwrap(bed.realmManager.objects(
            with: try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self),
            predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupPrivatePeerPubkey ==[c] %@",
                                   bed.chat.uniqueIdentifier, member.key)))
        let rows = (0..<found.count).map {
            unsafeBitCast(found.object(at: $0) as AnyObject, to: OCTMessageAbstract.self)
        }
        return rows.sorted { $0.dateInterval < $1.dateInterval }.compactMap { $0.messageText?.text }
    }

    /// The sweep of the timers now: what it told.
    func sweep() -> Told {
        var told = Told()
        let observer = source.notificationCenter.addObserver(forName: .octAutoDeleteDidRemoveMessages, object: nil,
                                                             queue: nil) { note in
            told.identifiers += note.userInfo?[kOCTAutoDeleteRemovedIdentifiersKey] as? [String] ?? []
            told.events += note.userInfo?[kOCTAutoDeleteRemovedEventKeysKey] as? [String] ?? []
        }
        defer { source.notificationCenter.removeObserver(observer) }
        chats.sweepAutoDelete()
        return told
    }

    /// The ids the deletes for everyone (0x42 of a text) that went to the group since `count` packets went name.
    func deletesSent(since count: Int) -> [UInt32] {
        return packets(ofType: 0x42, since: count).filter { $0.count == 16 }.map { id(in: $0) }
    }

    /// The ids the edits (0x41) that went to the group since `count` packets went name.
    func editsSent(since count: Int) -> [UInt32] {
        return packets(ofType: 0x41, since: count).filter { $0.count > 16 }.map { id(in: $0) }
    }

    private func packets(ofType type: UInt8, since count: Int) -> [[UInt8]] {
        let magic: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, type]
        return tox.sent.dropFirst(count).filter { $0.count >= 16 && Array($0[0..<8]) == magic }
    }

    private func id(in packet: [UInt8]) -> UInt32 {
        return UInt32(packet[8]) << 24 | UInt32(packet[9]) << 16 | UInt32(packet[10]) << 8 | UInt32(packet[11])
    }

    private func bigEndian(_ value: UInt32) -> [UInt8] {
        return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
    }
}

/// Stands in for OCTTox: the members MembersTox names, and every packet that goes to the group, in order.
final class GroupWholePacketsTox: NSObject {
    let members: MembersTox
    private(set) var sent: [[UInt8]] = []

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

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func sendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        sent.append([UInt8](data))
        return true
    }
}

/// What the submanagers ask their manager for (OCTSubmanagerDataSource): the stand-in for Tox, the Realm of the bed, a
/// center of its own and the chats submanager, whose book of the timers the groups submanager takes.
final class GroupWholeDeleteSource: NSObject {
    let notificationCenter = NotificationCenter()
    weak var chats: NSObject?
    private let tox: NSObject
    private let realmManager: OCTRealmManager

    init(tox: NSObject, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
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
        return chats
    }

    @objc func managerGetFriends() -> NSObject? {
        return nil
    }

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }

    @objc func managerGetFileStorage() -> NSObject? {
        return nil
    }
}
