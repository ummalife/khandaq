// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// The tests of where a row of a group stands and of what is kept of it: the rules of the chat the app gives, and for
/// each test a clean slate of the groups known to have topics, of the members hidden here and of the reads counted.
class ForumTopicTestCase: XCTestCase {
    var places: OCTForumTopicPlaces.Type!
    private var placerBefore: OCTForumTopicPlacer?
    private var hiddenBefore: Set<String> = []
    private var beds: [ForumTopicBed] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        places = try GroupTestBed.appClass("OCTForumTopicPlaces", as: OCTForumTopicPlaces.Type.self)
        placerBefore = places.placer
        places.placer = ForumTopicPlacer.shared
        hiddenBefore = places.hiddenAuthorKeys
        places.hiddenAuthorKeys = []
        places.forgetGroupsForTest()
        places.resetQueries()
    }

    override func tearDown() {
        places?.placer = placerBefore
        places?.hiddenAuthorKeys = hiddenBefore
        places?.forgetGroupsForTest()
        // The realm managers go before their files: each stops the walk it runs and waits for its write to end.
        let directories = beds.map { $0.directory }
        autoreleasepool {
            beds = []
        }
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        super.tearDown()
    }

    /// A profile of the test's own with the group, gone with the test; encrypted with `key` when given.
    func makeBed(_ name: String = "places", key: Data? = nil) throws -> ForumTopicBed {
        let bed = try ForumTopicBed(places: try XCTUnwrap(places), name: name, key: key)
        beds.append(bed)
        return bed
    }
}

/// A profile of the test's own with the group `ForumTopicBed.group`, as the app's objcTox keeps one.
final class ForumTopicBed {
    static let group = "0102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F20"
    static let otherGroup = "2102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F20"
    static let amina = String(repeating: "22", count: 32)
    static let omar = String(repeating: "33", count: 32)
    static let lessons = "91afa260d5159acd"
    static let news = "5e36ec6f20716a9c"
    static let qa = "1a8100766f942e6e"
    /// A photo of a topic: the tag of a file alone, "KQT", with the id of QA.
    static let photoOfQA = "4B5154011A8100766F942E6E4FF791C73C572F4EE05EBF1D3A884B8F6565851F"
    /// A file of General.
    static let photoOfGeneral = "9ED0FAD6075B862626E1A57EC1BF74FA75802373B09389EAE6061E596F8F4811"
    /// An album of 3 in News, with its caption: the album tag, flags 05; the index and the count go between.
    static let album = "4B51410140985C6A599A1F0B"
    static let albumTail = "00055E36EC6F20716A9C1713165FA0A30D82"
    /// A file forwarded into Lessons, whose line follows it.
    static let forwarded = "4B5146018F9BA8D7DB87B395000191AFA260D5159ACD4642A9E299050F3E4431"
    static let t: Int64 = 1_700_000_000_000
    private static let peers = [amina: Int32(7), omar: Int32(8)]

    let directory: URL
    let key: Data?
    let realmManager: OCTRealmManager
    let chat: OCTChat
    let places: OCTForumTopicPlaces.Type

    init(places: OCTForumTopicPlaces.Type, name: String, key: Data? = nil) throws {
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("forum-topic-\(name)-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.key = key
        realmManager = try XCTUnwrap(try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: key))
        chat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 3, chatIdHex: ForumTopicBed.group,
                                                               groupName: "Lessons", privacyState: .private))
        self.places = places
    }

    var realm: RLMRealm {
        return realmManager.realm
    }

    /// The file of the profile.
    var profileURL: URL {
        return directory.appendingPathComponent("profile.realm")
    }

    /// Another group of the profile.
    func otherChat() throws -> OCTChat {
        return try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 4, chatIdHex: ForumTopicBed.otherGroup,
                                                               groupName: "Hiking", privacyState: .private))
    }

    static func topic(_ topic: String, _ words: String) -> String {
        return "[KQ|t|\(topic)]\n" + words
    }

    /// A reply to the words `quoted` of `author` dated `quotedMs`, as the clients write one.
    static func reply(_ author: String, _ quotedMs: Int64, _ quoted: String, _ words: String) -> String {
        var head = MessageReplyHelper.ReplyMeta()
        head.localMessageId = 9_000
        head.senderPubkeyTail = MessageReplyHelper.pubkeyTail(author)
        head.sortTimestampMs = quotedMs
        head.senderName = "Omar"
        head.previewText = quoted
        return MessageReplyHelper.encode(head, bodyText: words)
    }

    /// The id of item `index` of the album of 3 in News.
    static func albumItem(_ index: Int) -> String {
        return album + "0\(index)03" + albumTail
    }

    /// A text of the member `author`, live, sent and stored at `ms`.
    func text(_ author: String, _ ms: Int64, _ words: String) throws -> OCTMessageAbstract {
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = words
        messageText.groupSenderPubkey = author
        messageText.groupPeerName = author == ForumTopicBed.amina ? "Amina" : "Omar"
        let message = try row(author, ms)
        message.messageText = messageText
        return message
    }

    /// A file of the member `author` with the id `id`, sent and stored at `ms`.
    func file(_ author: String, _ ms: Int64, _ id: String, _ name: String) throws -> OCTMessageAbstract {
        let messageFile = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        messageFile.fileName = name
        messageFile.fileSize = 120_000
        messageFile.fileType = .ready
        messageFile.groupMsgIdHashHex = id
        messageFile.groupSenderPubkey = author
        messageFile.groupPeerName = author == ForumTopicBed.amina ? "Amina" : "Omar"
        let message = try row(author, ms)
        message.messageFile = messageFile
        return message
    }

    /// A line of this device in the group.
    func line(_ ms: Int64, _ words: String) throws -> OCTMessageAbstract {
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = words
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.groupSystemMessage = true
        message.dateInterval = Double(ms) / 1000
        message.sortTimestamp = message.dateInterval
        message.messageText = messageText
        return message
    }

    private func row(_ author: String, _ ms: Int64) throws -> OCTMessageAbstract {
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.groupSenderPeerId = ForumTopicBed.peers[author] ?? 9
        message.dateInterval = Double(ms) / 1000
        message.sortTimestamp = message.dateInterval
        message.tssent = message.dateInterval
        return message
    }

    /// Stores `row` in `chat` (the group when nil) as each add of a row of a group does: its place first, then the
    /// row, in one write.
    @discardableResult
    func store(_ row: OCTMessageAbstract, in chat: OCTChat? = nil) throws -> OCTMessageAbstract {
        let chat = chat ?? self.chat
        row.chatUniqueIdentifier = chat.uniqueIdentifier
        let realm = self.realm
        realm.beginWriteTransaction()
        places.place(row, in: chat, realm: realm)
        realm.add(row)
        try realm.commitWriteTransaction()
        return row
    }

    /// Stores `row` as this version found it: before the topics, in General (rule 34), whatever it carries.
    @discardableResult
    func storedBefore(_ row: OCTMessageAbstract) throws -> OCTMessageAbstract {
        row.chatUniqueIdentifier = chat.uniqueIdentifier
        row.forumTopic = nil
        let realm = self.realm
        realm.beginWriteTransaction()
        realm.add(row)
        try realm.commitWriteTransaction()
        return row
    }

    /// The group known to have topics, as the label a row of a topic put says when the profile opens.
    func knowTopics() throws {
        let label = try XCTUnwrap(places.labelKey(of: chat), "the label of a group")
        XCTAssertTrue(realmManager.setNgcValue(chat.uniqueIdentifier, forKey: label))
        places.readGroupsWithTopics(in: realm)
        XCTAssertTrue(places.knowsTopics(ofChat: chat.uniqueIdentifier))
    }

    /// The group known to have topics as a row of a topic labels it (OCTForumTopicPlaces label): the walk of the rows
    /// stored before the label is asked for, and waits until `walk()`.
    func labelTopics() throws {
        let realm = self.realm
        realm.beginWriteTransaction()
        places.label(chat, realm: realm)
        try realm.commitWriteTransaction()
        XCTAssertTrue(places.knowsTopics(ofChat: chat.uniqueIdentifier))
        XCTAssertNotNil(walkValue, "the walk of the rows stored before the label")
    }

    /// The ids of the rows of the group from 6 s before `ms` to the second after it, its lines aside, in the order of
    /// the chat, the latest first, and rows of the same two times by their ids, 32 at most: read through the rows of
    /// the group and ordered here.
    func latestOfTheGroup(beforeMs ms: Int64) throws -> [String] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let at = Double(ms) / 1000
        let from = NSNumber(value: at - Double(kOCTForumTopicLatestWithinMs) / 1000)
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO "
                                        + "AND sortTimestamp >= %@ AND sortTimestamp <= %@",
                                    chat.uniqueIdentifier, from, NSNumber(value: at + 1))
        let rows = try XCTUnwrap(realmManager.objects(with: messageClass, predicate: predicate))
        let orders = (rows.value(forKey: "sortTimestamp") as? [Double]) ?? []
        let dates = (rows.value(forKey: "dateInterval") as? [Double]) ?? []
        let ids = (rows.value(forKey: "uniqueIdentifier") as? [String]) ?? []
        guard orders.count == ids.count, dates.count == ids.count else {
            XCTFail("the times of the rows: \(orders.count) and \(dates.count) for \(ids.count)")
            return []
        }
        let latest = ids.indices.sorted { one, other in
            if orders[one] != orders[other] {
                return orders[one] > orders[other]
            }
            if dates[one] != dates[other] {
                return dates[one] > dates[other]
            }
            return ids[one] < ids[other]
        }
        return latest.prefix(Int(kOCTForumTopicLatestRows)).map { ids[$0] }
    }

    /// The times kept of the rows of the profile, of `message` alone when given.
    func dated(of message: OCTMessageAbstract? = nil) throws -> UInt {
        let datedClass = try GroupTestBed.appClass("OCTForumTopicDated", as: AnyClass.self)
        let predicate = message.map { NSPredicate(format: "messageUniqueIdentifier == %@", $0.uniqueIdentifier) }
        return realmManager.objects(with: datedClass, predicate: predicate ?? NSPredicate(value: true)).count
    }

    /// The ids of the rows of the group dated within the quote's slack of `ms`, as a reply's head is read.
    func near(_ ms: Int64, withinMs: Int64 = kOCTForumTopicQuotedWithinMs) -> [String] {
        return ForumTopicBed.ids(places.rows(ofChat: chat.uniqueIdentifier, datedNearMs: ms, withinMs: withinMs, realm: realm))
    }

    /// Rows of before, written straight in writes of 5 000 rows: a text of Omar's every 10 s from `t`, "Row 0" first,
    /// in `chat` (the group when nil). The rows of the indices in `keeping`, by their index.
    @discardableResult
    func fill(_ count: Int, in chat: OCTChat? = nil, keeping: Set<Int> = []) throws -> [Int: OCTMessageAbstract] {
        let chat = chat ?? self.chat
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let textClass = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self)
        let realm = self.realm
        var kept: [Int: OCTMessageAbstract] = [:]
        var index = 0
        while index < count {
            try autoreleasepool {
                realm.beginWriteTransaction()
                let end = min(count, index + 5_000)
                while index < end {
                    let text = textClass.init()
                    text.text = "Row \(index)"
                    text.groupSenderPubkey = ForumTopicBed.omar
                    let row = messageClass.init()
                    row.chatUniqueIdentifier = chat.uniqueIdentifier
                    row.groupSenderPeerId = 8
                    row.dateInterval = Double(ForumTopicBed.t + Int64(index) * 10_000) / 1000
                    row.sortTimestamp = row.dateInterval
                    row.tssent = row.dateInterval
                    row.messageText = text
                    realm.add(row)
                    if keeping.contains(index) {
                        kept[index] = row
                    }
                    index += 1
                }
                try realm.commitWriteTransaction()
            }
        }
        return kept
    }

    /// A time after the `count` rows of `fill`.
    static func afterFill(_ count: Int) -> Int64 {
        return t + Int64(count) * 10_000 + 60_000
    }

    /// The walk of the rows of the group stored before its label, among the profile's values.
    var walkKey: String {
        return "kqftp_" + chat.uniqueIdentifier
    }

    /// How far the walk of the group went, as the realm of the main thread sees it; nil when none waits.
    var walkValue: String? {
        return realmManager.ngcValue(forKey: walkKey)
    }

    /// The walks waiting in the profile, to their ends, as the realm manager runs them, here on the thread of the test:
    /// the writes it took, the last one that found nothing more to walk among them.
    @discardableResult
    func walk(file: StaticString = #filePath, line: UInt = #line) -> Int {
        var writes = 1
        while places.keepTimesOfWaitingRows(in: realm) {
            writes += 1
            if writes > 1_000 {
                XCTFail("the walk does not end", file: file, line: line)
                break
            }
        }
        return writes
    }

    /// Waits, the main loop running, for the walk of the group to end, as the realm of the main thread sees it: whether
    /// it did within `timeout`. `between` runs between two looks.
    func waitForTheWalk(timeout: TimeInterval = 20, between: () throws -> Void = {}) rethrows -> Bool {
        let end = Date(timeIntervalSinceNow: timeout)
        while walkValue != nil {
            if Date() >= end {
                return false
            }
            try between()
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.03))
        }
        return true
    }

    /// The rows of the group, its lines aside.
    func rowsOfTheGroup() throws -> RLMResults<AnyObject> {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        return realmManager.objects(with: messageClass,
                                    predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO",
                                                           chat.uniqueIdentifier))
    }

    /// The ids of the rows of the group, its lines aside.
    func rowIds() throws -> Set<String> {
        let rows = try rowsOfTheGroup()
        return Set((rows.value(forKey: "uniqueIdentifier") as? [String]) ?? [])
    }

    /// The rows of the profile of the ids `ids` deleted as the app deletes rows (the realm manager's removeMessages:).
    func remove(_ ids: [String]) throws {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let found = try XCTUnwrap(realmManager.objects(with: messageClass,
                                                       predicate: NSPredicate(format: "uniqueIdentifier IN %@", ids)))
        let gone = NSMutableArray()
        for index in 0..<found.count {
            gone.add(found.object(at: index))
        }
        XCTAssertEqual(gone.count, ids.count, "the rows to delete")
        _ = (realmManager as AnyObject).perform(NSSelectorFromString("removeMessages:"), with: gone)
    }

    /// The rows of the group, its lines aside, of which no time is kept.
    func rowsWithoutTimes() throws -> Int {
        let datedClass: AnyClass = try GroupTestBed.appClass("OCTForumTopicDated", as: AnyClass.self)
        let rows = try rowsOfTheGroup()
        let dated = realmManager.objects(with: datedClass,
                                         predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
        let ids = Set((rows.value(forKey: "uniqueIdentifier") as? [String]) ?? [])
        let timed = Set((dated?.value(forKey: "messageUniqueIdentifier") as? [String]) ?? [])
        return ids.subtracting(timed).count
    }

    /// The ids of `rows`, rows of the app's copy of objcTox, which this bundle's Swift does not take for its own: read
    /// through the array they came in, never one by one.
    static func ids(_ rows: [OCTMessageAbstract]) -> [String] {
        return ((rows as NSArray).value(forKey: "uniqueIdentifier") as? [String]) ?? []
    }
}

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rules 33 and 34): where a row of a group stands as it is stored
/// (OCTForumTopicPlaces with the app's ForumTopicPlacer), in a profile of the test's own: a file by its id; the caption
/// of an album, of a photo and the line of a forwarded file where the row of their file stands, as the chat draws them
/// together; an event in its topic; a reply where the message it quotes stands, when that message is here, as the quote
/// over the reply finds it; a text by its block. A private message and a line of this device stand in no topic, and a
/// place is put once: a file that comes after its caption moves nothing. A group this device knows no topics of pays
/// nothing for them (task 48). The ids are those of tools/topics/topic_vectors.json ("where"), the cases those of
/// Android's ForumTopicPlacesTest.
final class ForumTopicPlacesTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed
    private let amina = ForumTopicBed.amina
    private let omar = ForumTopicBed.omar
    /// A member the tests hide here, a key with letters to read it in either case, and one they do not.
    private let hidden = String(repeating: "ab", count: 32)
    private let shown = String(repeating: "cd", count: 32)
    private let t = ForumTopicBed.t

    func testAFileStandsInTheTopicOfItsId() throws {
        let bed = try makeBed()
        XCTAssertEqual(try bed.store(bed.file(amina, t, Bed.photoOfQA, "sea.jpg")).forumTopic, Bed.qa)
        places.resetQueries()
        XCTAssertEqual(try bed.store(bed.file(amina, t, Bed.albumItem(0), "1.jpg")).forumTopic, Bed.news)
        XCTAssertNil(try bed.store(bed.file(amina, t, Bed.photoOfGeneral, "sea.jpg")).forumTopic)
        let secret = try bed.file(amina, t, Bed.photoOfQA, "sea.jpg")
        secret.groupPrivateMessage = true
        XCTAssertNil(try bed.store(secret).forumTopic)
        // A file is never a caption: nothing else is read for it.
        XCTAssertEqual(places.queries, 0)
    }

    func testATextStandsByItsBlockAnEventInItsTopicAndAPrivateOneInNone() throws {
        let bed = try makeBed()
        let lessons = Bed.lessons
        XCTAssertEqual(try bed.store(bed.text(amina, t, Bed.topic(lessons, "Hello"))).forumTopic, lessons)
        XCTAssertNil(try bed.store(bed.text(amina, t + 10_000, "Hello")).forumTopic)
        XCTAssertNil(try bed.store(bed.text(amina, t + 20_000, "[KQ|t|91AFA260D5159ACD]\nHello")).forumTopic)
        let closed = "[KQ|tc|5e36ec6f20716a9c|close|1798106400||]\nTopic closed: \u{00AB}News\u{00BB}"
        XCTAssertEqual(try bed.store(bed.text(amina, t + 30_000, closed)).forumTopic, Bed.news)
        XCTAssertEqual(try bed.store(bed.text(amina, t + 40_000, Bed.topic(lessons, closed))).forumTopic, lessons)
        let secret = try bed.text(amina, t + 50_000, Bed.topic(lessons, "Hello"))
        secret.groupPrivateMessage = true
        XCTAssertNil(try bed.store(secret).forumTopic)
        XCTAssertNil(try bed.store(bed.line(t + 60_000, Bed.topic(lessons, "x"))).forumTopic)
        // Storing takes no event: rule 9 takes one, a later part of the topics.
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let rows = try XCTUnwrap(bed.realmManager.objects(with: messageClass, predicate: NSPredicate(value: true)))
        XCTAssertEqual(rows.value(forKey: "forumTopicTaken") as? [Bool], Array(repeating: false, count: 7))
    }

    func testTheCaptionOfAnAlbumStandsWhereTheAlbumStands() throws {
        let bed = try makeBed()
        for index in 0..<3 {
            XCTAssertEqual(try bed.store(bed.file(amina, t + Int64(index) * 100, Bed.albumItem(index), "\(index).jpg")).forumTopic,
                           Bed.news)
        }
        try bed.store(bed.text(omar, t + 400, Bed.topic(Bed.qa, "Nice")))
        // The vectors' caption-of-an-album: its block says Lessons, its album News.
        XCTAssertEqual(try bed.store(bed.text(amina, t + 1_500, Bed.topic(Bed.lessons, "The sea at dawn"))).forumTopic,
                       Bed.news)
        // A text after the caption is a text.
        XCTAssertEqual(try bed.store(bed.text(amina, t + 1_600, Bed.topic(Bed.lessons, "And at noon"))).forumTopic,
                       Bed.lessons)
    }

    func testATextLongAfterTheAlbumOrOfAnotherMemberIsNoCaption() throws {
        let bed = try makeBed()
        for index in 0..<3 {
            try bed.store(bed.file(amina, t + Int64(index) * 100, Bed.albumItem(index), "\(index).jpg"))
        }
        XCTAssertEqual(try bed.store(bed.text(omar, t + 1_000, Bed.topic(Bed.lessons, "Nice"))).forumTopic, Bed.lessons)
        XCTAssertEqual(try bed.store(bed.text(amina, t + 200 + 5_001, Bed.topic(Bed.lessons, "Late"))).forumTopic,
                       Bed.lessons)
    }

    func testTheCaptionOfAPhotoStandsWhereThePhotoStands() throws {
        let bed = try makeBed()
        try bed.store(bed.file(amina, t, Bed.photoOfQA, "sea.jpg"))
        // As an older client writes it: no block.
        XCTAssertEqual(try bed.store(bed.text(amina, t + 2_000, "The sea at dawn")).forumTopic, Bed.qa)

        let general = try makeBed("general")
        try general.store(general.file(amina, t, Bed.photoOfGeneral, "sea.jpg"))
        XCTAssertNil(try general.store(general.text(amina, t + 2_000, Bed.topic(Bed.lessons, "The sea at dawn"))).forumTopic)
    }

    func testATextAfterADocumentAfterAPhotoOfAnotherMemberOrAfterAnotherRowIsNoCaption() throws {
        let document = try makeBed("document")
        try document.store(document.file(amina, t, Bed.photoOfQA, "notes.pdf"))
        XCTAssertNil(try document.store(document.text(amina, t + 1_000, "Read this")).forumTopic)

        let others = try makeBed("others")
        try others.store(others.file(omar, t, Bed.photoOfQA, "sea.jpg"))
        XCTAssertNil(try others.store(others.text(amina, t + 1_000, "Nice")).forumTopic)

        let between = try makeBed("between")
        try between.store(between.file(amina, t, Bed.photoOfQA, "sea.jpg"))
        try between.store(between.text(omar, t + 500, "Hi"))
        XCTAssertNil(try between.store(between.text(amina, t + 1_000, "The sea at dawn")).forumTopic)
    }

    func testTheLineOfAForwardedFileStandsWhereTheFileStands() throws {
        let bed = try makeBed()
        XCTAssertEqual(try bed.store(bed.file(amina, t, Bed.forwarded, "sea.jpg")).forumTopic, Bed.lessons)
        XCTAssertEqual(try bed.store(bed.text(amina, t + 300, Bed.topic(Bed.news, "\u{21AA} Omar"))).forumTopic,
                       Bed.lessons)

        let older = try makeBed("older")
        try older.store(older.file(amina, t, Bed.forwarded, "sea.jpg"))
        XCTAssertEqual(try older.store(older.text(amina, t + 300, "\u{21AA} Omar")).forumTopic, Bed.lessons)
    }

    /// Rule 33, "where their file stands": a file of a topic stored before this version stands in General, whatever its
    /// id names (rule 34), and so do its caption and its line that come after the change: with their file, as the chat
    /// draws them, never in the topic of its id away from it. In a group with topics, so the latest rows are read: the
    /// group labelled as a row of a topic labels it, the walk of the rows stored before the label waiting, as the app
    /// knows no group to have topics whose rows keep no time with no walk waiting. Once the walk ended:
    /// testOnceTheWalkOfItsGroupEndedThePlaceOfATextReadsNoRowOfItThroughItsChat.
    func testTheCaptionAndTheLineOfAFileStoredBeforeTheTopicsStandWithItInGeneral() throws {
        let photo = try makeBed("photo")
        try photo.storedBefore(photo.file(amina, t, Bed.photoOfQA, "sea.jpg"))
        try photo.labelTopics()
        places.resetQueries()
        XCTAssertNil(try photo.store(photo.text(amina, t + 2_000, "The sea at dawn")).forumTopic)
        XCTAssertEqual(places.queries, 1, "its latest rows, once")

        let forwarded = try makeBed("forwarded")
        try forwarded.storedBefore(forwarded.file(amina, t, Bed.forwarded, "sea.jpg"))
        try forwarded.labelTopics()
        XCTAssertNil(try forwarded.store(forwarded.text(amina, t + 300, "\u{21AA} Omar")).forumTopic)

        let album = try makeBed("album")
        for index in 0..<3 {
            try album.storedBefore(album.file(amina, t + Int64(index) * 100, Bed.albumItem(index), "\(index).jpg"))
        }
        try album.labelTopics()
        XCTAssertNil(try album.store(album.text(amina, t + 1_500, Bed.topic(Bed.lessons, "The sea at dawn"))).forumTopic)
        // A text after the caption is a text.
        XCTAssertEqual(try album.store(album.text(amina, t + 1_600, Bed.topic(Bed.lessons, "And at noon"))).forumTopic,
                       Bed.lessons)
    }

    func testACaptionThatComesBeforeItsFileStaysWhereItWasPut() throws {
        let bed = try makeBed()
        let caption = try bed.store(bed.text(amina, t + 2_000, "The sea at dawn"))
        XCTAssertEqual(try bed.store(bed.file(amina, t, Bed.photoOfQA, "sea.jpg")).forumTopic, Bed.qa)
        XCTAssertNil(caption.forumTopic)
    }

    func testAReplyStandsWhereTheMessageItQuotesStandsWhenThatMessageIsHere() throws {
        let bed = try makeBed()
        let quoted = try bed.store(bed.text(omar, t, Bed.topic(Bed.news, "Where do we meet?")))
        XCTAssertEqual(quoted.forumTopic, Bed.news)
        places.resetQueries()
        // An older client writes no block: the reply goes with its message.
        XCTAssertEqual(try bed.store(bed.text(amina, t + 60_000, Bed.reply(omar, t, "Where do we meet?", "Here"))).forumTopic,
                       Bed.news)
        // A reply of a topic to a message of another one goes with its message too.
        let ofQA = Bed.topic(Bed.qa, Bed.reply(omar, t, "Where do we meet?", "Here"))
        XCTAssertEqual(try bed.store(bed.text(amina, t + 70_000, ofQA)).forumTopic, Bed.news)
        // Each reply reads the latest rows of its group once and the times near its message once.
        XCTAssertEqual(places.queries, 4)
    }

    /// The message a reply quotes was stored before the group had a topic here: the reply, which puts the label of the
    /// group, finds it through the rows of the group, as the walk of the rows stored before the label waits.
    func testAReplyOfATopicToAMessageOfGeneralStandsInGeneral() throws {
        let bed = try makeBed()
        try bed.store(bed.text(omar, t, "Where do we meet?"))
        let reply = Bed.topic(Bed.lessons, Bed.reply(omar, t, "Where do we meet?", "Here"))
        XCTAssertNil(try bed.store(bed.text(amina, t + 60_000, reply)).forumTopic)
        XCTAssertTrue(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier), "a block is a topic of its own")
    }

    func testAReplyWhoseMessageIsNotHereStandsAsAText() throws {
        let bed = try makeBed()
        let ofLessons = Bed.topic(Bed.lessons, Bed.reply(omar, t, "Where do we meet?", "Here"))
        XCTAssertEqual(try bed.store(bed.text(amina, t + 60_000, ofLessons)).forumTopic, Bed.lessons)
        XCTAssertNil(try bed.store(bed.text(amina, t + 70_000, Bed.reply(omar, t, "Where do we meet?", "Here"))).forumTopic)
    }

    func testAMessageOfAnotherMemberPrivateOrOfAnotherGroupNearTheQuotedTimeIsNotIt() throws {
        let bed = try makeBed()
        try bed.store(bed.text(amina, t, Bed.topic(Bed.news, "Where do we meet?")))
        let secret = try bed.text(omar, t, Bed.topic(Bed.news, "Where do we meet?"))
        secret.groupPrivateMessage = true
        try bed.store(secret)
        let other = try bed.otherChat()
        try bed.store(bed.text(omar, t, Bed.topic(Bed.news, "Where do we meet?")), in: other)
        let ofQA = Bed.topic(Bed.qa, Bed.reply(omar, t, "Where do we meet?", "Here"))
        XCTAssertEqual(try bed.store(bed.text(amina, t + 60_000, ofQA)).forumTopic, Bed.qa)
        XCTAssertNil(try bed.store(bed.text(amina, t + 70_000, Bed.reply(omar, t, "Where do we meet?", "Here"))).forumTopic)
    }

    /// The rows a reply's head can name are read by the seconds of their times, near the time it names, of its group
    /// alone, each once, in the order of the chat: by when they were stored here and when they were sent.
    func testTheRowsNearATimeAreThoseOfTheGroupDatedWithinItEachOnce() throws {
        let bed = try makeBed()
        try bed.knowTopics()
        // Sent and stored: both within; long before, within; within, long after; at the ends; both within.
        let times: [(sent: Int64, stored: Int64)] = [(t, t), (t - 60_000, t + 1_000), (t + 2_000, t + 90_000),
                                                     (t - 5_001, t + 5_001), (t + 4_000, t - 4_000)]
        var rows: [OCTMessageAbstract] = []
        for at in times {
            let row = try bed.text(omar, at.stored, "Where do we meet?")
            row.tssent = Double(at.sent) / 1000
            rows.append(try bed.store(row))
        }
        let other = try bed.otherChat()
        try bed.store(bed.text(omar, t, Bed.topic(Bed.news, "Where do we meet?")), in: other)
        XCTAssertEqual(bed.near(t), [rows[4], rows[0], rows[1], rows[2]].map { $0.uniqueIdentifier })
        XCTAssertEqual(bed.near(t + 90_000, withinMs: 0), [rows[2].uniqueIdentifier])
        XCTAssertEqual(bed.near(t + 30_000), [])
    }

    /// GRP-16 on iOS (task 48): once the walk of its group ended, the place of a text reads no row of the group through
    /// its chat. Its latest rows are read by the seconds of their times kept, as the rows near the time a reply names
    /// are: the caption of a photo stands with it, of one stored before the topics too, whose times the walk kept, and
    /// a reply with the message it quotes. While the walk waits, a row stored before the label may keep no time yet:
    /// both reads go through the rows of the group, where the caption of such a photo finds it.
    func testOnceTheWalkOfItsGroupEndedThePlaceOfATextReadsNoRowOfItThroughItsChat() throws {
        let bed = try makeBed()
        // A member who sends photos with their captions, and one who asks.
        let sender = String(repeating: "55", count: 32)
        let asker = String(repeating: "66", count: 32)
        let reply = Bed.topic(Bed.qa, Bed.reply(asker, t - 60_000, "Where do we meet?", "Here"))
        try bed.storedBefore(bed.text(asker, t - 60_000, "Where do we meet?"))
        try bed.storedBefore(bed.file(sender, t, Bed.photoOfQA, "sea.jpg"))
        try bed.storedBefore(bed.file(sender, t + 20_000, Bed.photoOfQA, "boat.jpg"))
        // A row of a topic labels the group; the walk of the rows stored before it waits.
        XCTAssertEqual(try bed.store(bed.text(asker, t + 600_000, Bed.topic(Bed.news, "Hello"))).forumTopic, Bed.news)
        XCTAssertNotNil(bed.walkValue, "the walk waits")
        places.resetQueries()
        XCTAssertNil(try bed.store(bed.text(sender, t + 2_000, Bed.topic(Bed.lessons, "The sea at dawn"))).forumTopic,
                     "with its photo, stored before the topics")
        XCTAssertNil(try bed.store(bed.text(sender, t + 3_000, reply)).forumTopic, "with the message it quotes")
        XCTAssertEqual(places.chatReads, 3, "the latest rows of each and the rows near the time the reply names")

        bed.walk()
        XCTAssertNil(bed.walkValue, "the walk ended")
        XCTAssertEqual(try bed.store(bed.file(sender, t + 10_000, Bed.photoOfQA, "sky.jpg")).forumTopic, Bed.qa)
        places.resetQueries()
        XCTAssertEqual(try bed.store(bed.text(sender, t + 12_000, Bed.topic(Bed.lessons, "The sky"))).forumTopic,
                       Bed.qa, "with its photo")
        XCTAssertNil(try bed.store(bed.text(sender, t + 21_000, Bed.topic(Bed.lessons, "The boat"))).forumTopic,
                     "with its photo, stored before the topics")
        XCTAssertNil(try bed.store(bed.text(sender, t + 22_000, reply)).forumTopic, "with the message it quotes")
        XCTAssertEqual(places.queries, 4, "the latest rows of each and the rows near the time the reply names")
        XCTAssertEqual(places.chatReads, 0, "no row of the group read through its chat")
    }

    /// GRP-16 on iOS: the latest rows before a text are the rows of its group from 6 s before it to the second after
    /// it, the lines of this device aside, in the order of the chat, the latest first, rows of the same two times by
    /// their ids, 32 at most: to the ms at both ends, in the second after the one of the text, a private message, a row
    /// of the history a ms into its second, a row ordered by when it was sent (one from before the order time), and of
    /// this group alone. The same rows in the same order while the walk of the group waits, read through its chat, and
    /// once it ended, read by the times kept: rows of the same two times among them and where the 32 end too.
    func testTheLatestRowsBeforeATextAreTheSameWhileTheWalkWaitsAndOnceItEnded() throws {
        let bed = try makeBed()
        let other = try bed.otherChat()
        let member = String(repeating: "55", count: 32)
        // Rows of a topic label both groups; the walks of the rows stored before them wait.
        try bed.store(bed.text(member, t - 600_000, Bed.topic(Bed.news, "Hello")))
        try bed.store(bed.text(member, t - 600_000, Bed.topic(Bed.news, "Hello")), in: other)
        XCTAssertNotNil(bed.walkValue, "the walk waits")
        func stored(_ ms: Int64, _ words: String, id: String? = nil) throws -> String {
            let row = try bed.text(member, ms, words)
            if let id = id {
                row.uniqueIdentifier = id
            }
            return try bed.store(row).uniqueIdentifier
        }
        // Rows of the same two times at `ms`, stored in the order `order` gives their ids: the ids, the least first.
        func tied(_ ms: Int64, _ order: [Int], _ tag: String) throws -> [String] {
            let ids = try order.map { index in
                try stored(ms, "Tied \(index)", id: tag + "-0000-4000-8000-" + String(format: "%012ld", index))
            }
            return ids.sorted()
        }
        // The text stands at t + 30.5 s: its latest rows are those from t + 24.5 s to t + 31.5 s.
        let at = t + 30_500
        _ = try stored(at - 6_001, "Too early")
        let first = try stored(at - 6_000, "The first")
        let photo: String = try bed.store(bed.file(member, at - 3_000, Bed.photoOfQA, "sea.jpg")).uniqueIdentifier
        let secret = try bed.text(member, at - 2_500, "Psst")
        secret.groupPrivateMessage = true
        let privately: String = try bed.store(secret).uniqueIdentifier
        try bed.store(bed.line(at - 2_000, "A member joined"))
        // Eight rows of the same two times, stored neither in the order of their ids nor the other way round.
        let tiedAmong = try tied(at - 1_800, [4, 1, 7, 3, 8, 5, 2, 6], "A1A1A1A1")
        let synced = try bed.text(member, t + 27_000, "From the history")
        synced.sortTimestamp += 0.001
        let history: String = try bed.store(synced).uniqueIdentifier
        let early = try bed.text(member, at + 60_000, "Sent before it came")
        early.tssent = Double(at - 1_500) / 1000
        early.sortTimestamp = early.tssent
        let sent: String = try bed.store(early).uniqueIdentifier
        // Of the same order time, stored before it came: after it in the chat.
        let sameOrder = try stored(at - 1_500, "Stored then")
        let shownAfter = try bed.text(member, at + 60_000, "Sent within, shown after")
        shownAfter.tssent = Double(at - 1_200) / 1000
        try bed.store(shownAfter)
        try bed.store(bed.text(member, at - 1_000, "Elsewhere"), in: other)
        let nextSecond = try stored(at + 700, "In the second after")
        let last = try stored(at + 1_000, "The last")
        _ = try stored(at + 1_001, "Too late")
        // Where the 32 end: a text at t + 150.5 s, 26 rows before it, twelve of the same two times, then five more.
        let atTheEnd = t + 150_500
        var newer: [String] = []
        for index in 0..<26 {
            newer.append(try stored(atTheEnd - Int64(index) * 100, "Newer \(index)"))
        }
        let tiedAtTheEnd = try tied(atTheEnd - 3_000, [7, 2, 11, 4, 9, 1, 12, 5, 10, 3, 8, 6], "B2B2B2B2")
        for index in 0..<5 {
            _ = try stored(atTheEnd - 3_500 - Int64(index) * 100, "Older \(index)")
        }

        let expected = [last, nextSecond, sent, sameOrder] + tiedAmong + [privately, photo, history, first]
        let expectedAtTheEnd = newer + tiedAtTheEnd.prefix(6)
        let chatId: String = bed.chat.uniqueIdentifier
        let text = try bed.text(member, at, "The sea at dawn")
        let textAtTheEnd = try bed.text(member, atTheEnd, "The boat at noon")
        func latest(_ row: OCTMessageAbstract) -> [String] {
            return ForumTopicBed.ids(places.latestRows(before: row, inChat: chatId, realm: bed.realm))
        }
        func check(_ when: String) throws {
            XCTAssertEqual(latest(text), expected, when)
            XCTAssertEqual(latest(textAtTheEnd), expectedAtTheEnd, when)
            XCTAssertEqual(latest(text), try bed.latestOfTheGroup(beforeMs: at), when)
            XCTAssertEqual(latest(textAtTheEnd), try bed.latestOfTheGroup(beforeMs: atTheEnd), when)
        }
        places.resetQueries()
        try check("while the walk waits")
        XCTAssertEqual(places.chatReads, 4, "each read through the chat while the walk waits")
        bed.walk()
        XCTAssertNil(bed.walkValue, "the walk ended")
        places.resetQueries()
        try check("once the walk ended")
        XCTAssertEqual(places.chatReads, 0, "none read through the chat once the walk ended")
    }

    /// Task 48: a group this device knows no topics of pays nothing for them as its rows are stored. Its texts, its
    /// replies and its captions stand in General with no row read and no time kept, as every row of the group does: the
    /// message a reply quotes and the file of a caption too. The same rows of a group known to have topics stand there
    /// as well, each read for. A row that carries a topic of its own is placed as before and puts the label of its
    /// group, with the walk of the rows before it, which keeps their times in writes of their own; from then on the rows
    /// of the group are placed by the rows they follow.
    func testAGroupWithoutTopicsPaysNothingForThemAsItsRowsAreStored() throws {
        let none = try makeBed("none")
        try none.store(none.text(omar, t, "Where do we meet?"))
        XCTAssertNil(try none.store(none.file(amina, t + 1_000, Bed.photoOfGeneral, "sea.jpg")).forumTopic)
        XCTAssertNil(try none.store(none.text(amina, t + 2_000, "The sea at dawn")).forumTopic)
        XCTAssertNil(try none.store(none.text(amina, t + 60_000, Bed.reply(omar, t, "Where do we meet?", "Here"))).forumTopic)
        XCTAssertNil(try none.store(none.text(amina, t + 70_000, Bed.reply(omar, t - 600_000, "Gone", "Here"))).forumTopic)
        XCTAssertEqual(places.queries, 0)
        XCTAssertEqual(try none.dated(), 0, "no time kept")
        XCTAssertFalse(places.knowsTopics(ofChat: none.chat.uniqueIdentifier))
        XCTAssertEqual(places.labelKey(of: none.chat), "kqftg_" + Bed.group)
        XCTAssertNil(none.realmManager.ngcValue(forKey: "kqftg_" + Bed.group))

        let known = try makeBed("known")
        try known.knowTopics()
        places.resetQueries()
        try known.store(known.text(omar, t, "Where do we meet?"))
        try known.store(known.file(amina, t + 1_000, Bed.photoOfGeneral, "sea.jpg"))
        XCTAssertNil(try known.store(known.text(amina, t + 2_000, "The sea at dawn")).forumTopic)
        XCTAssertNil(try known.store(known.text(amina, t + 60_000, Bed.reply(omar, t, "Where do we meet?", "Here"))).forumTopic)
        XCTAssertNil(try known.store(known.text(amina, t + 70_000, Bed.reply(omar, t - 600_000, "Gone", "Here"))).forumTopic)
        // The latest rows for each of the four texts, the times near the message of each reply.
        XCTAssertEqual(places.queries, 6)
        XCTAssertEqual(try known.dated(), 5 * 2, "each row keeps when it was stored and when it was sent")

        places.forgetGroupsForTest()
        let first = try makeBed("first")
        try first.store(first.text(amina, t - 1_000, "Salam"))
        places.resetQueries()
        XCTAssertEqual(try first.store(first.text(omar, t, Bed.topic(Bed.lessons, "Where do we meet?"))).forumTopic,
                       Bed.lessons)
        XCTAssertEqual(places.queries, 1, "its latest rows: the rows before it are left to the walk")
        XCTAssertTrue(places.knowsTopics(ofChat: first.chat.uniqueIdentifier))
        XCTAssertEqual(first.realmManager.ngcValue(forKey: "kqftg_" + Bed.group), first.chat.uniqueIdentifier)
        XCTAssertEqual(try first.dated(), 2, "its own")
        first.walk()
        XCTAssertEqual(try first.dated(), 2 * 2, "the row before it and its own")
        XCTAssertFalse(places.knowsTopics(ofChat: try first.otherChat().uniqueIdentifier))
        XCTAssertEqual(try first.store(first.text(amina, t + 60_000, Bed.reply(omar, t, "Where do we meet?", "Here"))).forumTopic,
                       Bed.lessons)
    }

    /// KHANDAQ (docs/DESIGN-group-topics.md rules 8, 33 and 42): a row of a member hidden here in a group not known to
    /// have topics stands in General, whatever it carries (a block, an event, the id of a file of a topic): it puts no
    /// label, asks for no walk, reads nothing and keeps no time, as every row of a group without topics. Its author is
    /// read where the chat reads it (AirHiddenMembers.hides), in any case: a live text on its row, a text of the history
    /// on its text, a file on its file. Another member's row of a topic labels the group as before, and from then on the
    /// rows of the member hidden here stand where they would, out of sight as every row of theirs.
    func testARowOfAMemberHiddenHereInAGroupWithoutTopicsStandsInGeneralAndLabelsNothing() throws {
        places.hiddenAuthorKeys = [hidden]
        let bed = try makeBed()
        // A live text keeps its author's key on its row (OCTRealmManager addGroupMessageWithText:...authorKeyHex:).
        let live = try bed.text(hidden, t, Bed.topic(Bed.lessons, "Hello"))
        live.messageText?.groupSenderPubkey = nil
        live.groupPrivatePeerPubkey = hidden
        XCTAssertNil(try bed.store(live).forumTopic, "a block")
        let closed = "[KQ|tc|5e36ec6f20716a9c|close|1798106400||]\nTopic closed: \u{00AB}News\u{00BB}"
        XCTAssertNil(try bed.store(bed.text(hidden.uppercased(), t + 1_000, closed)).forumTopic, "an event")
        XCTAssertNil(try bed.store(bed.file(hidden, t + 2_000, Bed.photoOfQA, "sea.jpg")).forumTopic,
                     "the id of a file of a topic")
        // A text of the history keeps its author's key on its text, in upper case.
        let synced = try bed.text(hidden.uppercased(), t + 3_000, Bed.topic(Bed.qa, "From the history"))
        synced.groupHistorySync = true
        synced.groupSenderPeerId = 0
        XCTAssertNil(try bed.store(synced).forumTopic, "a text of the history")
        XCTAssertEqual(places.queries, 0)
        XCTAssertEqual(try bed.dated(), 0, "no time kept")
        XCTAssertFalse(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier))
        XCTAssertNil(bed.realmManager.ngcValue(forKey: "kqftg_" + Bed.group), "no label")
        XCTAssertFalse(places.walksWait(in: bed.realm), "no walk")

        XCTAssertEqual(try bed.store(bed.text(shown, t + 4_000, Bed.topic(Bed.lessons, "Hi"))).forumTopic, Bed.lessons)
        XCTAssertTrue(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier))
        XCTAssertEqual(try bed.store(bed.text(hidden, t + 5_000, Bed.topic(Bed.lessons, "Hello"))).forumTopic,
                       Bed.lessons)
        XCTAssertEqual(try bed.store(bed.text(hidden, t + 6_000, closed)).forumTopic, Bed.news)
        XCTAssertEqual(try bed.store(bed.file(hidden, t + 7_000, Bed.photoOfQA, "sea.jpg")).forumTopic, Bed.qa)
    }

    /// What the places take for a row of a member hidden here is what the chat hides (AirHiddenMembers.hides): never a
    /// row of ours, whatever key it keeps, nor a row that keeps no key. The keys the app gives are kept in upper case, an
    /// empty one left out.
    func testARowOfOursOrOfNoKeyIsNoHiddenMembersAndTheKeysAreKeptInUpperCase() throws {
        places.hiddenAuthorKeys = [hidden, ""]
        XCTAssertEqual(places.hiddenAuthorKeys, [hidden.uppercased()])
        // Ours: no number of a sender and not of the history, though its text keeps the key.
        let oursBed = try makeBed("ours")
        let ours = try oursBed.text(hidden, t, Bed.topic(Bed.lessons, "Mine"))
        ours.groupSenderPeerId = 0
        XCTAssertTrue(ours.isOutgoing())
        XCTAssertEqual(try oursBed.store(ours).forumTopic, Bed.lessons)
        XCTAssertTrue(places.knowsTopics(ofChat: oursBed.chat.uniqueIdentifier))
        // A member's live text whose author's key nobody knew: it keeps none.
        let keylessBed = try makeBed("keyless")
        let keyless = try keylessBed.text(hidden, t, Bed.topic(Bed.lessons, "Hello"))
        keyless.messageText?.groupSenderPubkey = nil
        XCTAssertFalse(keyless.isOutgoing())
        XCTAssertEqual(try keylessBed.store(keyless).forumTopic, Bed.lessons)
        XCTAssertTrue(places.knowsTopics(ofChat: keylessBed.chat.uniqueIdentifier))
    }

    /// What the app gives (ForumTopicPlacer, ForumTopicWiringTests): each change of the marks of the profile gives the
    /// keys hidden then, as the chat reads them (AirHiddenMembers.keys); a change of the marks of another profile (those
    /// a restore writes) gives nothing.
    func testEachChangeOfTheMarksOfTheProfileGivesTheMembersHiddenThen() throws {
        let keys = AirHiddenMembers.keys
        defer {
            AirHiddenMembers.keys = keys
        }
        let hidden = self.hidden
        AirHiddenMembers.keys = { [hidden] }
        NotificationCenter.default.post(name: .airLocalStoreDidChange, object: AirLocalStore.shared)
        settle()
        XCTAssertEqual(places.hiddenAuthorKeys, [hidden.uppercased()])
        AirHiddenMembers.keys = { [] }
        NotificationCenter.default.post(name: .airLocalStoreDidChange, object: AirLocalStore())
        settle()
        XCTAssertEqual(places.hiddenAuthorKeys, [hidden.uppercased()], "the marks of another profile")
        NotificationCenter.default.post(name: .airLocalStoreDidChange, object: AirLocalStore.shared)
        settle()
        XCTAssertEqual(places.hiddenAuthorKeys, [])
    }

    /// Without the app's rules (a start before the app gave them) a message stands by itself: a text by its block, an
    /// event in its topic, a file by its id; a caption and a reply as texts.
    func testWithoutTheRulesOfTheChatAMessageStandsByItself() throws {
        places.placer = nil
        let bed = try makeBed()
        XCTAssertEqual(try bed.store(bed.file(amina, t, Bed.photoOfQA, "sea.jpg")).forumTopic, Bed.qa)
        XCTAssertNil(try bed.store(bed.text(amina, t + 2_000, "The sea at dawn")).forumTopic)
        XCTAssertEqual(try bed.store(bed.text(amina, t + 3_000, Bed.topic(Bed.news, "Hello"))).forumTopic, Bed.news)
        XCTAssertEqual(try bed.store(bed.text(amina, t + 60_000, Bed.topic(Bed.lessons,
                                                                           Bed.reply(amina, t + 3_000, "Hello", "Hi")))).forumTopic,
                       Bed.lessons)
    }

    /// Lets the main queue run what waits on it: an observer of the main queue takes what was posted.
    private func settle() {
        let settled = expectation(description: "the main queue ran")
        DispatchQueue.main.async {
            settled.fulfill()
        }
        wait(for: [settled], timeout: 30)
    }
}

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rules 33 and 34): the rows of each case of the vectors "placed" of
/// tools/topics/topic_vectors.json, stored in their order in a profile of the case's own as each add of a row of a
/// group stores them, stand where the reference puts them. A caption, the line of a forwarded file and the message a
/// reply quotes go by whether the author of each row of the history is proved here, as the chat asks the groups of the
/// session (AirGroupTranscript.withholdsAuthor), and by the member that relayed it; a row stored before the topics
/// stands in General, and what goes with it stands there too.
final class ForumTopicPlacedTests: ForumTopicTestCase {
    private static let authors = ["A": ForumTopicBed.amina, "B": ForumTopicBed.omar]
    private static let names = ["A": "Amina", "B": "Omar"]
    private static let relayers = ["Z": String(repeating: "44", count: 32), "W": String(repeating: "55", count: 32)]

    func testEachRowOfTheVectorsStandsWhereTheReferencePutsIt() throws {
        let vectors = try AppearanceCascadeTests.json("tools/topics/topic_vectors.json")
        let cases = try XCTUnwrap(vectors["placed"] as? [[String: Any]], "the vectors \"placed\"")
        let names = cases.compactMap { $0["id"] as? String }
        XCTAssertFalse(names.isEmpty, "the vectors \"placed\" hold cases")
        XCTAssertEqual(Set(names).count, cases.count, "each case of the vectors \"placed\" has a name of its own")
        let groupsBefore = ForumTopicPlacer.shared.groups
        defer { ForumTopicPlacer.shared.groups = groupsBefore }
        var placed = Set<String>()
        for one in cases {
            placed.insert(try place(one))
        }
        // Every case of the vectors runs here, whatever their number: one left out shows by its name.
        XCTAssertEqual(placed, Set(names), "the cases run are those of the vectors")
    }

    /// Stores the rows of the case `one` in its order and checks where each stands; the name of the case.
    private func place(_ one: [String: Any]) throws -> String {
        let id = try XCTUnwrap(one["id"] as? String)
        let log = try XCTUnwrap(one["log"] as? [[String: Any]], id)
        let expect = try XCTUnwrap((one["expect"] as? [String: Any])?["standsIn"] as? [String: String], id)
        places.forgetGroupsForTest()
        let bed = try makeBed("placed")
        // Whether the author of each row of the history is proved here: what the groups of the session say.
        let proofs = RowProofs()
        ForumTopicPlacer.shared.groups = proofs
        var stored: [(row: Int, message: OCTMessageAbstract)] = []
        var cameMs: Int64?
        for item in log {
            let number = try XCTUnwrap(item["row"] as? Int, id)
            let message = try made(item, in: bed, proofs: proofs, id: id)
            cameMs = try came(item, message, after: cameMs, id: id)
            if item["before"] as? Bool == true {
                try bed.storedBefore(message)
            } else {
                try bed.store(message)
            }
            stored.append((number, message))
        }
        for (number, message) in stored {
            let want = try XCTUnwrap(expect[String(number)], "\(id): row \(number)")
            // A row keeps no topic for General and for a private message alike (OCTMessageAbstract.forumTopic).
            XCTAssertEqual(message.forumTopic, want == "general" || want == "none" ? nil : want, "\(id): row \(number)")
        }
        withExtendedLifetime(proofs) {}
        return id
    }

    /// When the row of `item` came here, in ms, `message` dated so. A live row of a group is dated as iOS dates one
    /// (OCTRealmManager, KHANDAQ #H5): where it came, by its arrival in dateInterval and sortTimestamp, and the time it
    /// says in tssent, never later than it came. The rows of a case come in its order, so a live row comes at its time,
    /// or 1 ms after the row stored before it when that one came later. A row of the history keeps its own time: iOS
    /// sorts it by that time (-sortTimestampOfSyncedRowAt:inChat:), not where it came, which the reference does (GRP-16
    /// in docs/PARITY.md, case 2).
    private func came(_ item: [String: Any], _ message: OCTMessageAbstract, after earlierMs: Int64?,
                      id: String) throws -> Int64 {
        let saysMs = try ForumTopicBed.t + Int64(XCTUnwrap(item["ms"] as? Int, id))
        guard item["history"] as? Bool != true, let earlierMs = earlierMs else {
            return saysMs
        }
        let cameMs = max(saysMs, earlierMs + 1)
        message.dateInterval = Double(cameMs) / 1000
        message.sortTimestamp = message.dateInterval
        message.tssent = Double(saysMs) / 1000
        return cameMs
    }

    /// The row of `item` as the client keeps one: a photo by its id, a text with its block, the head of its reply and
    /// its words; of the history with the member that relayed it, and its author proved here when `item` says so.
    private func made(_ item: [String: Any], in bed: ForumTopicBed, proofs: RowProofs,
                      id: String) throws -> OCTMessageAbstract {
        let author = try XCTUnwrap(Self.authors[item["author"] as? String ?? ""], id)
        let ms = try ForumTopicBed.t + Int64(XCTUnwrap(item["ms"] as? Int, id))
        let message: OCTMessageAbstract
        if item["kind"] as? String == "text" {
            var words = try XCTUnwrap(item["words"] as? String, id)
            if let head = item["head"] as? [String: Any] {
                words = try reply(head, words, id: id)
            }
            if let block = item["block"] as? String {
                words = ForumTopicBed.topic(block, words)
            }
            message = try bed.text(author, ms, words)
        } else {
            message = try bed.file(author, ms, XCTUnwrap(item["fileId"] as? String, id), "sea.jpg")
        }
        message.groupPrivateMessage = item["private"] as? Bool == true
        if item["history"] as? Bool == true {
            message.groupHistorySync = true
            message.groupRelayerPubkey = (item["via"] as? String).flatMap { Self.relayers[$0] }
            if item["confirmed"] as? Bool == true {
                proofs.proved.insert(message.uniqueIdentifier)
            }
        } else {
            XCTAssertEqual(item["confirmed"] as? Bool, true, "\(id): a live row is of its author for certain")
        }
        return message
    }

    /// The head of a reply to the words `head["words"]` of `head["author"]` (none: a head that names nobody, as one to
    /// a row whose author nobody confirmed is written), dated `head["ms"]`, as another device writes it: with no row
    /// id.
    private func reply(_ head: [String: Any], _ words: String, id: String) throws -> String {
        var meta = MessageReplyHelper.ReplyMeta()
        if let author = head["author"] as? String {
            meta.senderPubkeyTail = try MessageReplyHelper.pubkeyTail(XCTUnwrap(Self.authors[author], id))
            meta.senderName = Self.names[author] ?? ""
        }
        meta.sortTimestampMs = try ForumTopicBed.t + Int64(XCTUnwrap(head["ms"] as? Int, id))
        meta.previewText = try XCTUnwrap(head["words"] as? String, id)
        return MessageReplyHelper.encode(meta, bodyText: words)
    }
}

/// The groups of the session as the chat asks them whether the author of a row of the history is proved here: the rows
/// it names by their ids, and every live row.
private final class RowProofs: OCTSubmanagerGroupsMock {
    var proved = Set<String>()

    override func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
        guard let message = message, message.groupHistorySync else {
            return true
        }
        return proved.contains(message.uniqueIdentifier)
    }
}

/// KHANDAQ (GRP-16): the place of a row is put in the write that stores it, on the queue of the realm manager, and the
/// chat asks there, through the groups of the session, whether the author of a row of the history is proved here: they
/// read the profile's values for it (OCTRealmManager -ngcValueForKey:). On its own queue the realm manager reads them
/// at once, as waiting for the queue it holds would stop the app; off it, a read waits for the queue as every read of
/// the profile does.
final class ForumTopicReadsInTheWriteTests: ForumTopicTestCase {
    /// A photo of QA from the history, its author proved by the signature its record carried (GRP-28), and words of
    /// Lessons right after it through the same member, whose author nobody proved: the groups of the session say so in
    /// the write of the words, and the words are no caption (DESIGN-ngc-signed-history-sync.md section 13 rule 6).
    func testThePlaceOfARowOfTheHistoryAsksTheProfileInTheWriteThatStoresIt() throws {
        let bed = try GroupTestBed(peerName: "This phone")
        defer { bed.remove() }
        bed.impl.setupSignedHistoryIfNeeded()
        let groups = bed.groups
        let groupsBefore = ForumTopicPlacer.shared.groups
        ForumTopicPlacer.shared.groups = groups
        defer { ForumTopicPlacer.shared.groups = groupsBefore }
        let relayer = String(repeating: "44", count: 32)
        let at = Double(ForumTopicBed.t) / 1000
        // The file of the app's copy of objcTox, which this bundle's Swift does not take for its own: set by its keys.
        let photo = bed.realmManager.addGroupSyncedMessage(
            withFileName: "sea.jpg", fileSize: 120_000, filePath: "", fileType: .ready, chat: bed.chat, peerId: 7,
            peerName: "Amina", senderPubkeyHex: ForumTopicBed.amina, fileUTI: nil,
            groupMsgIdHashHex: ForumTopicBed.photoOfQA, dateInterval: at, relayerPubkeyHex: relayer,
            fileBlock: { ($0 as AnyObject).setValue(Data(repeating: 7, count: 64), forKey: "fileSig") })
        let words = bed.realmManager.addGroupSyncedMessage(
            withText: ForumTopicBed.topic(ForumTopicBed.lessons, "The sea this morning"), type: .normal, chat: bed.chat,
            peerId: 7, peerName: "Amina", senderPubkeyHex: ForumTopicBed.amina, messageId: 41, dateInterval: at + 0.3,
            relayerPubkeyHex: relayer)
        XCTAssertEqual(photo.forumTopic, ForumTopicBed.qa)
        XCTAssertEqual(words.forumTopic, ForumTopicBed.lessons, "the caption of a photo whose author is proved")
        withExtendedLifetime(groups) {}
    }

    /// The queue of the realm manager held by a block of its own: a read of the profile's values from the main thread
    /// comes back only once that block lets the queue go.
    func testAReadOfTheProfileOffTheQueueOfTheRealmManagerWaitsForTheQueue() throws {
        let bed = try makeBed("off-queue")
        let manager = bed.realmManager
        XCTAssertTrue(manager.setNgcValue("kept", forKey: "kqtest_off_queue"))
        let queue = try XCTUnwrap(manager.value(forKey: "queue") as? DispatchQueue, "the queue of the realm manager")
        let held = DispatchSemaphore(value: 0)
        let letGo = DispatchSemaphore(value: 0)
        let wentOn = Flag()
        queue.async {
            held.signal()
            letGo.wait()
        }
        held.wait()
        DispatchQueue.global().asyncAfter(deadline: .now() + 0.3) {
            wentOn.raise()
            letGo.signal()
        }
        XCTAssertEqual(manager.ngcValue(forKey: "kqtest_off_queue"), "kept")
        XCTAssertTrue(wentOn.isRaised, "the read came back while the queue was held")
    }
}

/// Whether something happened on another thread, read on this one.
private final class Flag {
    private let lock = NSLock()
    private var raised = false

    func raise() {
        lock.lock()
        raised = true
        lock.unlock()
    }

    var isRaised: Bool {
        lock.lock()
        defer { lock.unlock() }
        return raised
    }
}

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): the caption of a photo or a video stands where its file
/// stands, and a picture is a file the log draws as one by its name and type (ChatFileMediaLoader.drawnKind), as
/// Android's place takes one by the type its name gives (ChatCaptionHelper.draws_as_group_caption): a .3gpp or an .mpg
/// drawn as a video and a .tiff or a .bmp drawn as a photo too, which the lists of names of a push leave out, so the
/// words under them stood by their own block, apart from their file. The place is put on the queue of the realm
/// manager, in the write that stores a row: by the name and the type alone, with no byte of the file and nothing of the
/// main thread. Save to phone takes a picture by the same rule.
final class ForumTopicCaptionTypeTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed

    /// Words with no block under a picture of QA the log draws by its type stand in QA, and words of Lessons under one
    /// of General stand in General; an AVIF too, where the device decodes it.
    func testTheCaptionOfAPictureTheLogDrawsByItsTypeStandsWhereThePictureStands() throws {
        for name in ["clip.3gpp", "film.mpg", "scan.tiff", "scan.bmp", "sea.avif"] {
            let topic = try makeBed("topic")
            try topic.store(topic.file(Bed.memberA, Bed.t, Bed.photoOfQA, name))
            XCTAssertEqual(try topic.store(topic.text(Bed.memberA, Bed.t + 2_000, "Under the picture")).forumTopic,
                           Bed.qa, name)

            let general = try makeBed("general")
            try general.store(general.file(Bed.memberA, Bed.t, Bed.photoOfGeneral, name))
            XCTAssertNil(try general.store(general.text(Bed.memberA, Bed.t + 2_000,
                                                        Bed.topic(Bed.lessons, "Under the picture"))).forumTopic, name)
        }
    }

    /// A .bmp of QA from the history and words of Lessons right after it through the same member, both of an author
    /// nobody proved here who claim one key (DESIGN-ngc-signed-history-sync.md section 13 rule 6): the words are its
    /// caption and stand where it stands, placed in the write that stores them, on the queue of the realm manager.
    func testTheCaptionOfAPictureOfTheHistoryStandsWithItInTheWriteThatStoresIt() throws {
        let bed = try GroupTestBed(peerName: "This phone")
        defer { bed.remove() }
        bed.impl.setupSignedHistoryIfNeeded()
        let groups = bed.groups
        let groupsBefore = ForumTopicPlacer.shared.groups
        ForumTopicPlacer.shared.groups = groups
        defer { ForumTopicPlacer.shared.groups = groupsBefore }
        let relayer = String(repeating: "44", count: 32)
        let at = Double(Bed.t) / 1000
        let picture = bed.realmManager.addGroupSyncedMessage(
            withFileName: "scan.bmp", fileSize: 120_000, filePath: "", fileType: .ready, chat: bed.chat, peerId: 7,
            peerName: "Neighbour", senderPubkeyHex: Bed.memberA, fileUTI: nil, groupMsgIdHashHex: Bed.photoOfQA,
            dateInterval: at, relayerPubkeyHex: relayer)
        let words = bed.realmManager.addGroupSyncedMessage(
            withText: Bed.topic(Bed.lessons, "The scan of the page"), type: .normal, chat: bed.chat, peerId: 7,
            peerName: "Neighbour", senderPubkeyHex: Bed.memberA, messageId: 41, dateInterval: at + 0.3,
            relayerPubkeyHex: relayer)
        XCTAssertEqual(picture.forumTopic, Bed.qa)
        XCTAssertEqual(words.forumTopic, Bed.qa, "the caption of a picture of the history")
        withExtendedLifetime(groups) {}
    }

    /// ChatFileMediaLoader.drawnKind by the type a name gives, as the place of a caption asks it: a video or a photo as
    /// the log draws it; none for audio and a voice note, before the type of an .m4a can take it for a video, nor for a
    /// document, an archive or a file named without an extension. An AVIF is a photo where the device decodes it alone,
    /// and a voice note with no name is told by the last part of its path.
    func testTheKindOfAFileIsTheOneTheLogDrawsItAsByItsNameAndType() throws {
        let drawn: [(String, ChatFileMediaLoader.DrawnKind)] = [
            ("clip.3gpp", .video), ("film.mpg", .video), ("old.qt", .video), ("clip.mp4", .video),
            ("scan.bmp", .photo), ("scan.tiff", .photo), ("sea.jpg", .photo),
        ]
        for (name, want) in drawn {
            XCTAssertEqual(try kind(of: name), want, name)
        }
        for name in ["track.m4a", "song.mp3", "voice_1A2B3C4D.file.m4a", "notes.pdf", "pack.zip", "readme"] {
            XCTAssertNil(try kind(of: name), name)
        }
        XCTAssertNil(ChatFileMediaLoader.drawnKind(uti: "public.avif", fileName: "sea.avif", filePath: nil,
                                                   decodesAVIF: false))
        XCTAssertEqual(ChatFileMediaLoader.drawnKind(uti: "public.avif", fileName: "sea.avif", filePath: nil,
                                                     decodesAVIF: true), .photo)
        XCTAssertNil(ChatFileMediaLoader.drawnKind(uti: "public.mpeg-4", fileName: nil,
                                                   filePath: "/files/voice_1A2B3C4D.file.m4a"))
        XCTAssertEqual(ChatFileMediaLoader.drawnKind(uti: "public.mpeg-4", fileName: nil, filePath: nil), .video)
    }

    /// Words after audio, a voice note, a document, an archive or a file named without an extension are no caption: the
    /// log draws none of them as a picture by its name and type. With no block, they stand in General.
    func testTheWordsAfterAudioAVoiceNoteOrADocumentAreNoCaption() throws {
        for name in ["track.m4a", "song.mp3", "voice_1A2B3C4D.file.m4a", "notes.pdf", "pack.zip", "readme"] {
            let bed = try makeBed("none")
            try bed.store(bed.file(Bed.memberA, Bed.t, Bed.photoOfQA, name))
            XCTAssertNil(try bed.store(bed.text(Bed.memberA, Bed.t + 2_000, "Under the file")).forumTopic, name)
        }
    }

    /// The place of a caption is put in the write that stores a row, on the queue of the realm manager: it takes a
    /// picture by its name and type alone (drawnKind, with no path), and neither the placer nor that rule reads a file,
    /// a pixel size or the second space, nor asks the main thread.
    func testThePlaceOfACaptionReadsTheNameAndTheTypeAloneOfItsPicture() throws {
        let placer = try ForumTopicWiringTests.source("Antidote/ForumTopicPlaces.swift")
        let loader = try ForumTopicWiringTests.source("Antidote/VideoSendPreprocessor.swift")
        let rule = (GroupWholeReactReplyWiringTests.body(of: "static func drawnKind(uti: String?", in: loader) ?? "")
            + (GroupWholeReactReplyWiringTests.body(of: "static func isAudioOrVoice(uti: String?", in: loader) ?? "")
        XCTAssertFalse(rule.isEmpty, "the rule of drawnKind")
        for word in ["filePath(", "inlineMediaSize", "mediaPixelSize", "imagePixelSize", "CGImageSource", "AVURLAsset",
                     "SpaceMedia", "UIImage", "DispatchQueue.main", "KhandaqCommunity"] {
            XCTAssertFalse(placer.contains(word), "the placer: \(word)")
            XCTAssertFalse(rule.contains(word), "drawnKind: \(word)")
        }
        let caption = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(
            of: "private func isCaption(_ textAt: Int, ofFileAt fileAt: Int) -> Bool", in: placer))
        try ForumTopicWiringTests.assertInOrder(caption, [
            "ChatFileMediaLoader.drawnKind(uti: ChatFileMediaLoader.inferredUTI(for: messageFile), fileName: name,",
            "filePath: nil) != nil,",
            "!VideoMessage.isCircle(file, isGroup: true),",
        ])
        XCTAssertFalse(caption.contains("kindOfName"), caption)
    }

    /// Save to phone takes a picture by the same rule (ChatMessageMenu.isPicture): audio and a voice note none, then
    /// drawnKind, then the bytes of a file whose type says nothing, with no isDrawnImage or isVideoFile of its own.
    func testSaveToPhoneTakesAPictureByTheSameRule() throws {
        let menu = try ForumTopicWiringTests.source("Antidote/ChatMessageMenu.swift")
        let picture = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(
            of: "static func isPicture(_ message: OCTMessageAbstract) -> Bool", in: menu))
        XCTAssertFalse(picture.contains("isDrawnImage(") || picture.contains("isVideoFile("), picture)
        try ForumTopicWiringTests.assertInOrder(picture, [
            "ChatFileMediaLoader.isAudioOrVoice(uti: type, fileName: name, filePath: nil)",
            "ChatFileMediaLoader.drawnKind(uti: type, fileName: name, filePath: nil) != nil",
            "isPictureByItsBytes(message, type: type)",
        ])
    }

    /// What drawnKind takes the file named `name` for, of the type its name gives (inferredUTI), as the placer asks it.
    private func kind(of name: String) throws -> ChatFileMediaLoader.DrawnKind? {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        return ChatFileMediaLoader.drawnKind(uti: ChatFileMediaLoader.inferredUTI(for: file), fileName: name,
                                             filePath: nil)
    }
}
