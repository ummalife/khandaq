// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): what GroupWholeShown says of the rows of a profile of the test's
/// own, a whole bound in it as objcTox binds one when its last part comes: its parts after the first stand nowhere,
/// whatever else leaves rows out with them; its first shows the words of the whole, the block of its topic with them;
/// any other row shows as it is.
final class GroupWholeShownTests: XCTestCase {
    private var beds: [GroupWholeBed] = []

    override func tearDown() {
        beds.forEach { $0.remove() }
        beds = []
        super.tearDown()
    }

    private func bed() throws -> GroupWholeBed {
        let bed = try GroupWholeBed()
        beds.append(bed)
        return bed
    }

    /// A whole of Amina's between two texts of Yusuf's: its later parts go, with the rows of a member hidden here and
    /// those past their end alike, in any order of the three.
    func testShownLeavesOutThePartsOfAWholeAfterItsFirst() throws {
        let bed = try self.bed()
        let before = try bed.text("Lessons at nine", at: 0, by: GroupWholeBed.yusuf, peer: 8)
        let parts = try bed.whole(["Peace be ", "upon you ", "all"], words: "Peace be upon you all", at: 1)
        let after = try bed.text("See you there", at: 5, by: GroupWholeBed.yusuf, peer: 8)
        let chat = NSPredicate(format: "chatUniqueIdentifier == %@", bed.chat.uniqueIdentifier)

        XCTAssertEqual(try bed.ids(GroupWholeShown.shown(chat)), bed.ids(of: [before, parts[0], after]),
                       "a part after the first of a whole stands in the chat")

        bed.realm.beginWriteTransaction()
        after.autoDeleteExpires = Int64((Date().timeIntervalSince1970 - 60) * 1000)
        try bed.realm.commitWriteTransaction()
        let hidden = [GroupWholeBed.yusuf]
        let inOneOrder = GroupWholeShown.shown(AutoDeleteSweeper.shown(AirHiddenMembers.shown(chat, keys: hidden)))
        XCTAssertEqual(try bed.ids(inOneOrder), bed.ids(of: [parts[0]]))
        let inAnother = AirHiddenMembers.shown(AutoDeleteSweeper.shown(GroupWholeShown.shown(chat)), keys: hidden)
        XCTAssertEqual(try bed.ids(inAnother), bed.ids(of: [parts[0]]),
                       "the three leave other rows out in another order")
        XCTAssertEqual(try bed.ids(AutoDeleteSweeper.shown(GroupWholeShown.shown(chat))),
                       bed.ids(of: [before, parts[0]]))
    }

    /// Hidden is a part of a whole after its first alone: not its first, a text of no whole, nil or a row gone.
    func testOnlyAPartOfAWholeAfterItsFirstIsHidden() throws {
        let bed = try self.bed()
        let other = try bed.text("Lessons at nine", at: 0, by: GroupWholeBed.yusuf, peer: 8)
        let parts = try bed.whole(["Peace be ", "upon you ", "all"], words: "Peace be upon you all", at: 1)

        XCTAssertFalse(GroupWholeShown.isHidden(parts[0]), "the first part of a whole is hidden")
        XCTAssertTrue(GroupWholeShown.isHidden(parts[1]), "the second part of a whole is not hidden")
        XCTAssertTrue(GroupWholeShown.isHidden(parts[2]), "the last part of a whole is not hidden")
        XCTAssertFalse(GroupWholeShown.isHidden(other))
        XCTAssertFalse(GroupWholeShown.isHidden(nil))

        bed.realmManager.removeMessages([parts[2]])
        XCTAssertTrue(parts[2].isInvalidated)
        XCTAssertFalse(GroupWholeShown.isHidden(parts[2]), "a row gone is hidden")
    }

    /// The first part of a whole shows the words of the whole, the block of its topic with them, as a text is read;
    /// its other parts and every other row their own; a file no words, its name as plainBody gives it.
    func testTheFirstPartShowsTheWordsOfTheWholeAndEveryOtherRowItsOwn() throws {
        let bed = try self.bed()
        let other = try bed.text("[KQ|t|91afa260d5159acd]\nLessons at nine", at: 0, by: GroupWholeBed.yusuf, peer: 8)
        let block = "[KQ|t|91afa260d5159acd]\n"
        let parts = try bed.whole([block + "Peace be up", block + "on you all"], words: block + "Peace be upon you all",
                                  at: 1)
        let photo = try bed.photo(at: 4, by: GroupWholeBed.yusuf, peer: 8)

        XCTAssertEqual(GroupWholeShown.words(of: parts[0]), block + "Peace be upon you all")
        XCTAssertEqual(GroupMentionHelper.parse(GroupWholeShown.words(of: parts[0])).bodyText, "Peace be upon you all")
        XCTAssertEqual(GroupWholeShown.plainBody(of: parts[0]), "Peace be upon you all",
                       "the words of a whole without their markup")
        XCTAssertEqual(GroupWholeShown.words(of: parts[1]), block + "on you all", "a later part shows other words")
        XCTAssertEqual(GroupWholeShown.words(of: other), block + "Lessons at nine")
        XCTAssertEqual(GroupWholeShown.plainBody(of: other), MessageReplyHelper.plainBody(for: other))
        XCTAssertNil(GroupWholeShown.words(of: photo))
        XCTAssertEqual(GroupWholeShown.plainBody(of: photo), "photo.jpg")

        bed.realmManager.removeMessages([other])
        XCTAssertNil(GroupWholeShown.words(of: other), "a row gone shows words")
    }

    /// matching finds a whole at its first part by a word of a later part, or by one a cut went through, as
    /// CONTAINS[cd] reads it, and a text of no whole by its words, as before.
    func testMatchingFindsAWholeAtItsFirstPartByItsWords() throws {
        let bed = try self.bed()
        let other = try bed.text("Lessons at nine", at: 0, by: GroupWholeBed.yusuf, peer: 8)
        let parts = try bed.whole(["Peace be up", "on you all"], words: "Peace be upon you all", at: 1)

        XCTAssertEqual(try bed.ids(GroupWholeShown.shown(GroupWholeShown.matching("UPON"))), bed.ids(of: [parts[0]]),
                       "a word a cut went through finds no whole")
        XCTAssertEqual(try bed.ids(GroupWholeShown.matching("you all")), bed.ids(of: parts),
                       "the words of the whole and of its part find each")
        XCTAssertEqual(try bed.ids(GroupWholeShown.matching("nine")), bed.ids(of: [other]))
        XCTAssertEqual(try bed.ids(GroupWholeShown.matching("salam")), [])
    }
}

/// KHANDAQ (task 50, MSG-44): a profile of the test's own with a group in it, made from the app's classes (this bundle
/// has copies of its own, which do not mix with them): texts and files of members stored as the receive path stores
/// them, and texts bound as one whole as objcTox binds them when the last part comes (bindGroupWholeRows).
final class GroupWholeBed {
    /// The keys of Amina and Yusuf, as a live text keeps its author's.
    static let amina = String(repeating: "a1b2", count: 16)
    static let yusuf = String(repeating: "c3d4", count: 16)

    /// A moment an hour back: the rows of a test stand after it, none after now.
    let start = Date().timeIntervalSince1970 - 3600
    let directory: URL
    let realmManager: OCTRealmManager
    let chat: OCTChat

    var realm: RLMRealm {
        return realmManager.realm
    }

    init() throws {
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("group-whole-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        realmManager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        chat = realmManager.getOrCreateGroupChat(withGroupNumber: 3,
                                                 chatIdHex: String(repeating: "AB", count: 32),
                                                 groupName: "Lessons",
                                                 privacyState: .private)
    }

    func remove() {
        try? FileManager.default.removeItem(at: directory)
    }

    /// A text of the member of `key`, their peer `peer`, `seconds` after start.
    @discardableResult
    func text(_ words: String, at seconds: TimeInterval, by key: String = GroupWholeBed.amina,
              peer: Int32 = 7) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.isDelivered = true
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = start + seconds
        message.sortTimestamp = message.dateInterval
        message.groupSenderPeerId = peer
        message.groupPrivatePeerPubkey = key
        message.messageText = text
        realmManager.add(message)
        return message
    }

    /// A photo of the member of `key`, here to be shown, `seconds` after start.
    @discardableResult
    func photo(at seconds: TimeInterval, by key: String = GroupWholeBed.amina,
               peer: Int32 = 7) throws -> OCTMessageAbstract {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "photo.jpg"
        file.internalFilePath = "Documents/group-whole-tests/photo.jpg"
        file.fileType = .ready
        file.groupSenderPubkey = key
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = start + seconds
        message.sortTimestamp = message.dateInterval
        message.groupSenderPeerId = peer
        message.messageFile = file
        realmManager.add(message)
        return message
    }

    /// The texts `parts` of the member of `key`, a second apart from `seconds` after start on, bound as one whole of
    /// the words `words`.
    func whole(_ parts: [String], words: String, at seconds: TimeInterval,
               by key: String = GroupWholeBed.amina, peer: Int32 = 7) throws -> [OCTMessageAbstract] {
        let rows = try parts.enumerated().map {
            try text($0.element, at: seconds + Double($0.offset), by: key, peer: peer)
        }
        XCTAssertTrue(realmManager.bindGroupWhole(rows: ids(of: rows), in: chat, author: key, words: words,
                                                  map: Data([0x6E])), "the texts are not bound as a whole")
        XCTAssertEqual(rows.map { $0.groupWholeIndex }, Array(1...rows.count))
        return rows
    }

    func ids(of rows: [OCTMessageAbstract]) -> [String] {
        return rows.map { $0.uniqueIdentifier ?? "" }
    }

    /// The rows of the profile `predicate` names, by their time. They are of the app's class, which a cast of this
    /// bundle's does not take (GroupWholeLiveTests).
    func ids(_ predicate: NSPredicate) throws -> [String] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let found = try XCTUnwrap(realmManager.objects(with: messageClass, predicate: predicate))
            .sortedResults(usingKeyPath: "dateInterval", ascending: true)
        return (0..<found.count).map {
            unsafeBitCast(found.object(at: $0) as AnyObject, to: OCTMessageAbstract.self).uniqueIdentifier ?? ""
        }
    }
}
