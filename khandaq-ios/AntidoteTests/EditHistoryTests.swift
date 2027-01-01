// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (inbox #185, 21.12.2026; design/DESIGN.md, "The history of an edit"): the words the edits of a message replaced
 (OCTMessageAbstract.earlierVersionsJSON), kept by objcTox in the row of their message as each edit is stored: a note of
 Saved Messages, a text to a person and one of theirs, a text to a group and a member's, through objcTox's own
 submanagers into a Realm of the test's own. The edits that keep nothing; the bounds; the ways a message goes, each with
 its versions; a profile of the version before; the backup, which carries none; and the lines the sheet makes of them
 (EditHistory).

 objcTox and Realm are linked into this test bundle as well as into the app, and the two copies do not mix
 (OwnCaptionOrderTests): every object of theirs is made from the app's copy of its class.
 */
final class EditHistoryTests: XCTestCase {
    private typealias Version = EditHistory.Version

    private let friendKey = String(repeating: "B", count: 64)
    private let friendNumber: OCTToxFriendNumber = 5
    /// The msgV3 id of a text of the chat with the person.
    private let textId = String(repeating: "0123456789ABCDEF", count: 4)
    private let authorKey = String(repeating: "A07A", count: 16)
    private let otherKey = String(repeating: "B0B0", count: 16)
    private let authorPeer: UInt32 = 9
    private let otherPeer: UInt32 = 11
    /// When the texts of these tests were sent, to the second: an hour ago.
    private let sent = UInt32(Date().timeIntervalSince1970) - 3600
    private var directories: [URL] = []
    private var beds: [GroupTestBed] = []
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        beds.forEach { $0.remove() }
        beds = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    // MARK: - What is kept

    func testANoteKeepsTheWordsItsEditsReplaced() throws {
        let world = try personWorld()
        let saved = try XCTUnwrap(world.realmManager.getOrCreateSavedMessagesChat())
        let note = try XCTUnwrap(world.realmManager.addSavedTextMessage("Buy dates", to: saved))
        XCTAssertNil(note.earlierVersionsJSON)
        XCTAssertNil(EditHistory(of: note), "a note nobody edited has a history")

        world.chats.editMessage(note, newText: "  Buy dates and milk\n")
        let firstEdit = note.editedTimestamp
        let first = Version(place: 1, text: "Buy dates", written: date(note.shownDateInterval()), isFirst: true)
        XCTAssertEqual(versions(of: note), [first])

        world.chats.editMessage(note, newText: "Buy dates, milk and bread")
        XCTAssertEqual(versions(of: note), [first, Version(place: 2, text: "Buy dates and milk", written: date(firstEdit),
                                                           isFirst: false)])
        XCTAssertEqual(EditHistory(of: note)?.lines, [
            .now(words: "Buy dates, milk and bread", written: date(note.editedTimestamp)),
            .version(words: "Buy dates and milk", written: date(firstEdit)),
            .original(words: "Buy dates", written: date(note.shownDateInterval())),
        ])
    }

    /// The words replaced stay on this device: the packet holds the new ones alone. An edit that is refused keeps nothing.
    func testOurEditOfATextToAPersonKeepsTheWordsItReplaced() throws {
        let world = try personWorld()
        let text = try store("See you at six", hash: textId, in: world)

        world.chats.editMessage(text, newText: "See you at seven")
        XCTAssertEqual(versions(of: text), [Version(place: 1, text: "See you at six", written: date(text.shownDateInterval()),
                                                    isFirst: true)])
        XCTAssertEqual(world.tox.packets.map { String(decoding: $0.dropFirst(40), as: UTF8.self) }, ["See you at seven"])

        // KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1): longer than the packets of version 2 carry.
        world.chats.editMessage(text, newText: String(repeating: "a", count: Int(kOCTFriendEditTextBytesMax) + 1))
        world.chats.editMessage(text, newText: " \n")
        world.chats.editMessage(text, newText: "See you at seven ")
        XCTAssertEqual(versions(of: text).count, 1, "an edit that is refused, or changes nothing, kept a version")

        let nameless = try store("Without its id", hash: nil, in: world)
        world.chats.editMessage(nameless, newText: "Another")
        XCTAssertNil(nameless.earlierVersionsJSON)
        let theirs = try store("Theirs", hash: String(textId.reversed()), sender: world.friend, in: world)
        world.chats.editMessage(theirs, newText: "Ours now")
        XCTAssertNil(theirs.earlierVersionsJSON)
        XCTAssertEqual(theirs.messageText?.text, "Theirs")
    }

    /// The edits of a person, in the order they came; a copy, an older one that comes late, and one with the words as they
    /// are keep nothing.
    func testTheirEditsKeepTheWordsTheyReplaced() throws {
        let world = try personWorld()
        let text = try store("See you at six", hash: textId, sender: world.friend, in: world)
        func edit(_ words: String, at time: UInt32) {
            world.impl.tox(nil, friendMessageEditWithMsgv3Hash: textId, newText: words, editTs: time, friendNumber: friendNumber)
        }

        edit("See you at seven", at: sent + 60)
        edit("See you at eight", at: sent + 120)
        let expected = [Version(place: 1, text: "See you at six", written: date(second: sent), isFirst: true),
                        Version(place: 2, text: "See you at seven", written: date(second: sent + 60), isFirst: false)]
        XCTAssertEqual(versions(of: text), expected)

        edit("See you at eight", at: sent + 120)
        edit("Too late", at: sent + 90)
        edit("See you at eight", at: sent + 180)
        XCTAssertEqual(versions(of: text), expected)
        XCTAssertEqual(EditHistory(of: text)?.lines, [
            .now(words: "See you at eight", written: date(second: sent + 180)),
            .version(words: "See you at seven", written: date(second: sent + 60)),
            .original(words: "See you at six", written: date(second: sent)),
        ])
    }

    func testEditsInAGroupKeepTheWordsTheyReplaced() throws {
        let world = try groupWorld()
        let ours = try store("Meet at six", id: 0x51, in: world)
        world.groups.editGroupMessage(ours, in: world.bed.chat, newText: "Meet at seven")
        XCTAssertEqual(versions(of: ours), [Version(place: 1, text: "Meet at six", written: date(ours.shownDateInterval()),
                                                    isFirst: true)])

        let theirs = try store("I will come", id: 0x61, key: authorKey, peer: authorPeer, in: world)
        edit(0x61, to: "I will be late", at: sent + 60, from: authorPeer, in: world)
        edit(0x61, to: "I cannot come", at: sent + 120, from: authorPeer, in: world)
        // A copy of the first, and an edit of a member who did not write it.
        edit(0x61, to: "I will be late", at: sent + 60, from: authorPeer, in: world)
        edit(0x61, to: "I hate dates", at: sent + 180, from: otherPeer, in: world)
        XCTAssertEqual(theirs.messageText?.text, "I cannot come")
        XCTAssertEqual(versions(of: theirs).map { $0.text }, ["I will come", "I will be late"])
        XCTAssertEqual(versions(of: theirs).map { $0.written }, [date(theirs.shownDateInterval()), date(second: sent + 60)])
        XCTAssertEqual(versions(of: theirs).map { $0.isFirst }, [true, false])
    }

    /// A private message of a group has no edit (docs/MESSAGE-TIME-AND-EDITS.md 3.1), as the edit goes to the whole
    /// group: ours stays as it is when an edit is asked for, and a member's edit that names theirs (from another
    /// client, or a build before the rule) changes nothing. A text of the group under another id takes the same
    /// member's edit.
    func testAPrivateMessageOfAGroupTakesNoEdit() throws {
        let world = try groupWorld()
        let ours = try store("Only between us", id: 0x71, in: world)
        let theirs = try store("Between us too", id: 0x72, key: authorKey, peer: authorPeer, in: world)
        let counterpartyKey = authorKey.lowercased()
        try write(in: world.bed.realmManager) {
            ours.groupPrivateMessage = true
            ours.groupPrivatePeerPubkey = counterpartyKey
            theirs.groupPrivateMessage = true
        }

        world.groups.editGroupMessage(ours, in: world.bed.chat, newText: "Changed by us")
        edit(0x72, to: "Changed by them", at: sent + 60, from: authorPeer, in: world)

        for (row, words) in [(ours, "Only between us"), (theirs, "Between us too")] {
            XCTAssertEqual(row.messageText?.text, words, "a private message of the group was edited")
            XCTAssertFalse(row.edited)
            XCTAssertNil(row.earlierVersionsJSON)
        }

        let open = try store("Open to all", id: 0x73, key: authorKey, peer: authorPeer, in: world)
        edit(0x73, to: "Open to all, changed", at: sent + 60, from: authorPeer, in: world)
        XCTAssertEqual(open.messageText?.text, "Open to all, changed")
    }

    /// A text changed before it left was seen by nobody: no mark, no history.
    func testATextChangedBeforeItLeftKeepsNothing() throws {
        let world = try groupWorld()
        let waiting = try store("Not gone yet", id: 0, in: world)
        try write(in: world.bed.realmManager) {
            waiting.groupPendingSend = true
        }
        world.groups.editGroupMessage(waiting, in: world.bed.chat, newText: "An edit of it")
        XCTAssertEqual(waiting.messageText?.text, "Not gone yet")
        XCTAssertTrue(world.groups.changeQueuedGroupMessage(waiting, toText: "Changed where it waits"))
        XCTAssertEqual(waiting.messageText?.text, "Changed where it waits")
        XCTAssertNil(waiting.earlierVersionsJSON)
        XCTAssertNil(EditHistory(of: waiting))

        let people = try personWorld()
        let queued = try store("Not gone yet", hash: textId, id: -1, in: people)
        let changed = expectation(description: "the text changed where it waits")
        people.chats.changeQueuedText(queued, toText: "Changed where it waits") { done in
            XCTAssertTrue(done)
            changed.fulfill()
        }
        wait(for: [changed], timeout: 10)
        XCTAssertEqual(queued.messageText?.text, "Changed where it waits")
        XCTAssertNil(queued.earlierVersionsJSON)
        XCTAssertNil(EditHistory(of: queued))
    }

    // MARK: - The bounds

    func testPastTwentyTheOldestGoFirstButNeverTheFirstWords() throws {
        let message = try loose("Words 1")
        for number in 2...21 {
            message.applyEdit(withText: "Words \(number)", editedAt: TimeInterval(number))
        }
        XCTAssertEqual(places(of: message), Array(1...20))

        message.applyEdit(withText: "Words 22", editedAt: 22)
        XCTAssertEqual(places(of: message), [1] + Array(3...21))
        for number in 23...60 {
            message.applyEdit(withText: "Words \(number)", editedAt: TimeInterval(number))
        }
        XCTAssertEqual(places(of: message), [1] + Array(41...59))
        XCTAssertEqual(versions(of: message).map { $0.text }, ["Words 1"] + (41...59).map { "Words \($0)" })

        let lines = try XCTUnwrap(EditHistory(of: message)).lines
        XCTAssertEqual(lines.count, 22, "the words now, 20 versions and one gap")
        XCTAssertEqual(lines[0], .now(words: "Words 60", written: date(60)))
        XCTAssertEqual(lines[19], .version(words: "Words 41", written: date(41)))
        XCTAssertEqual(lines[20], .gap)
        XCTAssertEqual(lines[21], .original(words: "Words 1", written: date(message.shownDateInterval())))
    }

    /// The bytes are those of the words in UTF-8; the first words and the newest stay whole, however long.
    func testPast32KiBTheOldestGoFirstButNeverTheFirstWordsNorTheNewest() throws {
        // 5 KiB each: six fit.
        let words = String(repeating: "\u{0633}", count: 2560)
        let message = try loose(words + "1")
        for number in 2...11 {
            message.applyEdit(withText: words + "\(number)", editedAt: TimeInterval(number))
        }
        XCTAssertEqual(places(of: message), [1, 6, 7, 8, 9, 10])

        let long = String(repeating: "a", count: 40 * 1024)
        let longFirst = try loose(long)
        longFirst.applyEdit(withText: "2", editedAt: 2)
        longFirst.applyEdit(withText: "3", editedAt: 3)
        XCTAssertEqual(places(of: longFirst), [1, 2])
        longFirst.applyEdit(withText: "4", editedAt: 4)
        XCTAssertEqual(places(of: longFirst), [1, 3])
        XCTAssertEqual(versions(of: longFirst).first?.text, long)

        let longNewest = try loose("1")
        longNewest.applyEdit(withText: "2", editedAt: 2)
        longNewest.applyEdit(withText: long, editedAt: 3)
        longNewest.applyEdit(withText: "4", editedAt: 4)
        XCTAssertEqual(places(of: longNewest), [1, 3])
        XCTAssertEqual(versions(of: longNewest).last?.text, long)
    }

    /// Realm throws for a string of 16 MiB and more, in the middle of the write. Notes of Saved Messages alone are that
    /// long: their first words go then too, and the history says that they were not kept.
    func testTheVersionsStayWithinAStringOfTheDatabase() throws {
        let world = try personWorld()
        let saved = try XCTUnwrap(world.realmManager.getOrCreateSavedMessagesChat())
        let long = String(repeating: "a", count: 9_000_000)
        let note = try XCTUnwrap(world.realmManager.addSavedTextMessage(long + "1", to: saved))
        world.chats.editMessage(note, newText: long + "2")
        XCTAssertEqual(places(of: note), [1])

        world.chats.editMessage(note, newText: "Short again")
        XCTAssertEqual(note.messageText?.text, "Short again")
        XCTAssertEqual(places(of: note), [2])
        let lines = try XCTUnwrap(EditHistory(of: note)).lines
        XCTAssertEqual(lines.count, 3)
        XCTAssertEqual(lines[1].words?.count, long.count + 1)
        XCTAssertEqual(lines[2], .notKept)
    }

    // MARK: - The ways a message goes

    func testEveryWayAMessageOfAPersonGoesTakesItsVersions() throws {
        let world = try personWorld()
        world.impl.configure()
        let ways: [(name: String, ours: Bool, take: (OCTMessageAbstract) throws -> Void)] = [
            ("deleted on this device", true, { world.chats.removeMessages([$0]) }),
            ("deleted for both by us", true, { world.chats.deleteMessage(forBoth: $0) }),
            ("deleted for both by them", false, { [textId, friendNumber] _ in
                world.impl.tox(nil, friendMessageDeleteWithMsgv3Hash: textId, friendNumber: friendNumber)
            }),
            ("at the end of its timer", false, { message in
                try self.write(in: world.realmManager) {
                    message.autoDeleteExpires = 1
                }
                world.impl.sweepAutoDelete()
            }),
            ("with the history of its chat", true, { _ in world.chats.removeAllMessages(in: world.chat, removeChat: false) }),
            ("with its chat", false, { _ in world.chats.removeAllMessages(in: world.chat, removeChat: true) }),
        ]
        for way in ways {
            let message = try store("The words before", hash: textId, sender: way.ours ? nil : world.friend, in: world)
            try write(in: world.realmManager) {
                message.applyEdit(withText: "The words now", editedAt: TimeInterval(self.sent + 60))
            }
            XCTAssertEqual(try rowsWithVersions(in: world.realmManager), 1, way.name)
            try way.take(message)
            XCTAssertTrue(message.isInvalidated, "\(way.name): the message stayed")
            XCTAssertNil(EditHistory(of: message), way.name)
            XCTAssertEqual(try rowsWithVersions(in: world.realmManager), 0, "\(way.name): the versions stayed")
        }
    }

    func testEveryWayAMessageOfAGroupGoesTakesItsVersions() throws {
        let world = try groupWorld()
        let chat = world.bed.chat
        let ways: [(name: String, ours: Bool, take: (OCTMessageAbstract) -> Void)] = [
            ("deleted on this device", false, { world.groups.removeGroupMessages([$0], in: chat) }),
            ("deleted for everyone by us", true, { world.groups.deleteGroupMessage(forBoth: $0, in: chat) }),
            ("deleted for everyone by its author", false, { [authorPeer, sent] _ in
                let packet: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x42, 0, 0, 0, 0x73]
                    + EditHistoryTests.bigEndian(sent + 90)
                XCTAssertTrue(world.impl.handleIncomingGroupDeletePacket(withGroupNumber: world.bed.group, peerId: authorPeer,
                                                                         data: Data(packet)))
            }),
            ("with the history of its group", true, { _ in
                world.groups.removeAllMessages(in: chat, removeChat: false, leaveGroup: false)
            }),
            ("with its group", false, { _ in world.groups.removeAllMessages(in: chat, removeChat: true, leaveGroup: false) }),
        ]
        for (index, way) in ways.enumerated() {
            let id = UInt32(0x71 + index)
            let message = way.ours ? try store("The words before", id: id, in: world)
                : try store("The words before", id: id, key: authorKey, peer: authorPeer, in: world)
            try write(in: world.bed.realmManager) {
                message.applyEdit(withText: "The words now", editedAt: TimeInterval(self.sent + 60))
            }
            XCTAssertEqual(try rowsWithVersions(in: world.bed.realmManager), 1, way.name)
            way.take(message)
            XCTAssertTrue(message.isInvalidated, "\(way.name): the message stayed")
            XCTAssertEqual(try rowsWithVersions(in: world.bed.realmManager), 0, "\(way.name): the versions stayed")
        }
    }

    // MARK: - The profile and its backup

    /// A profile the app before wrote (schema 52) opens at the schema of today with its messages as they were: one edited
    /// before keeps its mark, and its history says that its words before were not kept. The next edit keeps the words it
    /// replaces.
    func testAProfileOfSchema52OpensWithNoVersions() throws {
        let directory = try makeDirectory("edit-history-52")
        let url = directory.appendingPathComponent("schema52.realm")
        try writeSchema52Profile(at: url) { realm in
            let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.uniqueIdentifier = "chat-52"
            realm.add(chat)
            for (index, isEdited) in [true, false].enumerated() {
                let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
                text.text = "Words \(index)"
                let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
                message.uniqueIdentifier = "message-\(index)"
                message.chatUniqueIdentifier = "chat-52"
                message.dateInterval = TimeInterval(self.sent)
                message.messageText = text
                message.edited = isEdited
                message.editedTimestamp = isEdited ? TimeInterval(self.sent + 60) : 0
                realm.add(message)
            }
        }

        let manager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: url, encryptionKey: nil))
        // 54 since a contact and a member keep whether they ask not to be shown online (OnlineSeenVectorsTests), 55 since a
        // member's text keeps its author's signature and a row of the history who relayed it (GroupLiveSignatureTests), 56
        // since a member's file keeps its author's signature its record proved (GroupFileRecordClientTests), 57 since a
        // member keeps when this device first saw it online (GroupKnownMembersTests), 58 since a row of a group keeps
        // where it stands and a group with topics the times of its rows (ForumTopicStoreTests), 59 since a text of a
        // group keeps the whole it is a part of (GroupWholeLiveTests), 60 since a row of a caption that came in the
        // fields of a BEGIN keeps the row of its file and the file the hash of the tail it came in
        // (GroupBeginCaptionTests).
        // KHANDAQ (task 57): 61 since a text of a person keeps whether it stands as a row from a push (PushRowsTests).
        XCTAssertEqual(manager.realm.configuration.schemaVersion, 61)
        let rows = try messages(in: manager).sorted { $0.uniqueIdentifier < $1.uniqueIdentifier }
        XCTAssertEqual(rows.map { $0.messageText?.text }, ["Words 0", "Words 1"])
        XCTAssertEqual(rows.map { $0.edited }, [true, false])
        XCTAssertEqual(rows.map { $0.earlierVersionsJSON }, [nil, nil])

        let edited = try XCTUnwrap(rows.first)
        XCTAssertEqual(EditHistory(of: edited)?.lines, [.now(words: "Words 0", written: date(second: sent + 60)), .notKept])
        try write(in: manager) {
            edited.applyEdit(withText: "Words again", editedAt: TimeInterval(self.sent + 120))
        }
        XCTAssertEqual(EditHistory(of: edited)?.lines, [
            .now(words: "Words again", written: date(second: sent + 120)),
            .version(words: "Words 0", written: date(second: sent + 60)),
            .notKept,
        ])
    }

    /// The backup keeps that a text was edited and when, and none of the words before: they were taken back. A message
    /// restored says so.
    func testTheBackupCarriesNoVersions() throws {
        let world = try personWorld()
        let text = try store("The words before", hash: textId, in: world)
        world.chats.editMessage(text, newText: "The words now")
        XCTAssertEqual(versions(of: text).count, 1)

        let row = try XCTUnwrap(ProfileBackupExport.row(of: text, chat: world.chat, kind: .person, friend: world.friend,
                                                        manager: OCTManagerMock()))
        let line = ProfileBackup.line(of: row, chat: .person)
        let written = String(decoding: ProfileBackup.jsonBytes(.object(line)), as: UTF8.self)
        XCTAssertTrue(written.contains("The words now"))
        XCTAssertFalse(written.contains("The words before"), "the backup carries the words an edit replaced")
        XCTAssertEqual(row.editedMs, ProfileBackup.milliseconds(text.editedTimestamp))

        let back = ProfileBackupRestore.messageObject(of: try XCTUnwrap(ProfileBackup.row(of: line)), chat: world.chat,
                                                      kind: .person, friend: world.friend, keyOfHash: { _ in nil })
        XCTAssertTrue(back.edited)
        XCTAssertNil(back.earlierVersionsJSON)
        XCTAssertEqual(EditHistory(of: back)?.lines, [.now(words: "The words now", written: date(text.editedTimestamp)),
                                                      .notKept])
    }

    // MARK: - The lines of the sheet

    /// The words of a version are those its bubble showed: without the header of a reply, the block of the members it
    /// mentions and the line of a forward; a place by its coordinates, in its older form too.
    func testTheWordsOfAVersionAreThoseItsBubbleShowed() {
        let reply = "[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n[KQ/end]\n"
        let mention = GroupMentionHelper.block(for: [GroupMentionHelper.MentionEntry(pubkey: authorKey, handle: "yusuf")])
        let forward = ForwardHeaders.mark + " Forwarded from Amina\n"
        for (stored, shown) in [("On my way", "On my way"),
                                (reply + "On my way", "On my way"),
                                (mention + "@yusuf, on my way", "@yusuf, on my way"),
                                (reply + mention + "@yusuf, on my way", "@yusuf, on my way"),
                                (forward + "On my way", "On my way"),
                                (LocationMessage.payload(latitude: 41.00824, longitude: 28.97836), "41.00824, 28.97836"),
                                ("my Location: 41.00824, 28.97836", "41.00824, 28.97836"),
                                ("**On** my way", "**On** my way")] {
            XCTAssertEqual(EditHistory.shownWords(stored), shown, stored)
        }
    }

    /// One line for each place where versions went, and one where the first words were not kept.
    func testTheLinesSayWhatWasNotKept() {
        let versions = [Version(place: 2, text: "Two", written: date(2), isFirst: false),
                        Version(place: 5, text: "Five", written: date(5), isFirst: false),
                        Version(place: 6, text: "Six", written: date(6), isFirst: false)]
        XCTAssertEqual(EditHistory(now: "Seven", written: date(7), versions: versions).lines, [
            .now(words: "Seven", written: date(7)),
            .version(words: "Six", written: date(6)),
            .version(words: "Five", written: date(5)),
            .gap,
            .version(words: "Two", written: date(2)),
            .notKept,
        ])
        XCTAssertEqual(EditHistory(now: "One", written: date(1), versions: []).lines,
                       [.now(words: "One", written: date(1)), .notKept])
    }

    /// Two clocks may disagree: the versions stay in the order they were kept.
    func testTheVersionsStandInTheOrderTheyWereKept() throws {
        let message = try loose("One")
        message.applyEdit(withText: "Two", editedAt: 900)
        message.applyEdit(withText: "Three", editedAt: 500)
        message.applyEdit(withText: "Four", editedAt: 700)
        XCTAssertEqual(try XCTUnwrap(EditHistory(of: message)).lines.map { $0.words }, ["Four", "Three", "Two", "One"])
    }

    /// An edit whose time nobody kept is dated as its message is, never by the year 1970.
    func testAnEditWithoutItsTimeIsDatedAsItsMessage() throws {
        let message = try loose("One")
        message.applyEdit(withText: "Two", editedAt: 0)
        message.applyEdit(withText: "Three", editedAt: 0)
        XCTAssertEqual(try XCTUnwrap(EditHistory(of: message)).lines, [
            .now(words: "Three", written: date(second: sent)),
            .version(words: "Two", written: date(second: sent)),
            .original(words: "One", written: date(second: sent)),
        ])
    }

    func testAValueThatIsNoListOfVersionsHoldsNone() throws {
        for json in [nil, "", "{}", "nonsense", "[1, null, {\"t\": \"no place\"}, {\"n\": 1}, {\"n\": \"1\", \"t\": \"x\"}]"] {
            XCTAssertEqual(EditHistory.versions(in: json), [], json ?? "nil")
        }
        // The next edit writes a list over such a value.
        let message = try loose("One")
        message.edited = true
        message.earlierVersionsJSON = "nonsense"
        message.applyEdit(withText: "Two", editedAt: 2)
        XCTAssertEqual(versions(of: message).map { $0.text }, ["One"])
    }

    // MARK: - Helpers

    /// A chat with a person, and the chats submanager of objcTox over it.
    private struct PersonWorld {
        let realmManager: OCTRealmManager
        let tox: HistoryTox
        let impl: OCTSubmanagerChatsImpl
        let friend: OCTFriend
        let chat: OCTChat

        var chats: OCTSubmanagerChats {
            // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
            return impl as AnyObject as! OCTSubmanagerChats
        }
    }

    /// A group of the test's own (GroupTestBed) with two members toxcore lists, and the groups submanager over it.
    private struct GroupWorld {
        let bed: GroupTestBed
        let impl: OCTSubmanagerGroupsImpl

        var groups: OCTSubmanagerGroups {
            return impl as AnyObject as! OCTSubmanagerGroups
        }
    }

    private func personWorld() throws -> PersonWorld {
        let directory = try makeDirectory("edit-history")
        let realmManager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("chats.realm"), encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "QA Mac"
        friend.publicKey = friendKey
        friend.friendNumber = friendNumber
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let tox = HistoryTox(friendKey: friendKey, friendNumber: friendNumber)
        let profile = HistoryProfile(tox: tox, realmManager: realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: OCTSubmanagerChatsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        impl.setValue(profile, forKey: "dataSource")
        kept += [tox, profile, impl]
        return PersonWorld(realmManager: realmManager, tox: tox, impl: impl, friend: friend, chat: chat)
    }

    private func groupWorld() throws -> GroupWorld {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Book club")
        beds.append(bed)
        let members = MembersTox(real: bed.tox, selfKey: String(repeating: "5E", count: 32), peers: [
            MembersTox.Peer(peerId: authorPeer, key: authorKey, name: "Yusuf", role: .user, online: true),
            MembersTox.Peer(peerId: otherPeer, key: otherKey, name: "Amina", role: .user, online: true),
        ])
        let profile = HistoryProfile(tox: members, realmManager: bed.realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        impl.setValue(profile, forKey: "dataSource")
        kept += [members, profile, impl]
        return GroupWorld(bed: bed, impl: impl)
    }

    /// A text of the chat with the person as objcTox stores one: ours, or theirs with `sender`.
    private func store(_ words: String, hash: String?, id: OCTToxMessageId = 1, sender: OCTFriend? = nil,
                       in world: PersonWorld) throws -> OCTMessageAbstract {
        let chat = try XCTUnwrap(world.realmManager.getOrCreateChat(with: world.friend))
        return try XCTUnwrap(world.realmManager.addMessage(withText: words, type: .normal, chat: chat, sender: sender,
                                                           messageId: id, msgv3HashHex: hash, sentPush: false,
                                                           tssent: sent, tsrcvd: sent))
    }

    /// A text of the group as objcTox stores one: ours, or with `key` the member's, whose key it froze on the row.
    private func store(_ words: String, id: UInt32, key: String? = nil, peer: UInt32 = 0,
                       in world: GroupWorld) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.messageId = OCTToxMessageId(bitPattern: id)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = TimeInterval(sent)
        message.sortTimestamp = message.dateInterval
        message.groupSenderPeerId = Int32(bitPattern: peer)
        message.groupPrivatePeerPubkey = key?.lowercased()
        message.chatUniqueIdentifier = world.bed.chat.uniqueIdentifier
        message.messageText = text
        world.bed.realmManager.add(message)
        return message
    }

    /// A text outside any database.
    private func loose(_ words: String) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = TimeInterval(sent)
        message.messageText = text
        return message
    }

    /// A 0x41 of the member with that peer number, as toxcore hands it to the submanager.
    private func edit(_ id: UInt32, to words: String, at time: UInt32, from peer: UInt32, in world: GroupWorld) {
        let packet: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x41]
            + EditHistoryTests.bigEndian(id) + EditHistoryTests.bigEndian(time) + Array(words.utf8)
        XCTAssertTrue(world.impl.handleIncomingGroupEditPacket(withGroupNumber: world.bed.group, peerId: peer,
                                                               data: Data(packet)))
    }

    private static func bigEndian(_ value: UInt32) -> [UInt8] {
        return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
    }

    private func versions(of message: OCTMessageAbstract) -> [Version] {
        return EditHistory.versions(in: message.earlierVersionsJSON)
    }

    private func places(of message: OCTMessageAbstract) -> [Int] {
        return versions(of: message).map { $0.place }
    }

    private func date(_ seconds: TimeInterval) -> Date {
        return Date(timeIntervalSince1970: seconds)
    }

    private func date(second: UInt32) -> Date {
        return date(TimeInterval(second))
    }

    private func write(in realmManager: OCTRealmManager, _ change: () -> Void) throws {
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }

    /// The messages of the profile, all or those `format` picks.
    private func messages(in realmManager: OCTRealmManager,
                          where format: String = "dateInterval > 0") throws -> [OCTMessageAbstract] {
        let messageClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTMessageAbstract"))
        let results = try XCTUnwrap(realmManager.objects(with: messageClass, predicate: NSPredicate(format: format)))
        return (0..<results.count).map { unsafeBitCast(results.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    private func rowsWithVersions(in realmManager: OCTRealmManager) throws -> Int {
        return try messages(in: realmManager, where: "earlierVersionsJSON != nil").count
    }

    private func makeDirectory(_ name: String) throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("\(name)-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        return directory
    }

    /// A profile as the app before wrote it (schema 52): today's classes with OCTMessageAbstract without its versions.
    private func writeSchema52Profile(at url: URL, rows: (RLMRealm) throws -> Void) throws {
        let today = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: url.deletingLastPathComponent().appendingPathComponent("today.realm"), encryptionKey: nil))
        let schema = today.realm.schema.copy() as AnyObject
        let objectSchemas = try XCTUnwrap(schema.value(forKey: "objectSchema") as? [AnyObject])
        let messageSchema = try XCTUnwrap(objectSchemas.first {
            ($0.value(forKey: "className") as? String) == "OCTMessageAbstract"
        })
        let properties = try XCTUnwrap(messageSchema.value(forKey: "properties") as? [AnyObject])
        let before = properties.filter { ($0.value(forKey: "name") as? String) != "earlierVersionsJSON" }
        XCTAssertEqual(before.count, properties.count - 1, "today's message keeps no versions")
        messageSchema.setValue(before, forKey: "properties")

        let configuration = try GroupTestBed.appClass("RLMRealmConfiguration", as: RLMRealmConfiguration.Type.self).default()
        configuration.fileURL = url
        configuration.schemaVersion = 52
        configuration.deleteRealmIfMigrationNeeded = false
        configuration.migrationBlock = nil
        (configuration as AnyObject).setValue(schema, forKey: "customSchema")
        let realmClass: AnyClass = try XCTUnwrap(NSClassFromString("RLMRealm"))
        try autoreleasepool {
            let opened = (realmClass as AnyObject).perform(NSSelectorFromString("realmWithConfiguration:error:"),
                                                           with: configuration, with: nil)
            let realm = unsafeBitCast(try XCTUnwrap(opened?.takeUnretainedValue(), "the profile of schema 52 did not open"),
                                      to: RLMRealm.self)
            realm.beginWriteTransaction()
            do {
                try rows(realm)
            }
            catch {
                realm.cancelWriteTransaction()
                throw error
            }
            try realm.commitWriteTransaction()
        }
    }
}

// MARK: - Stand-ins

/// Stands in for OCTTox: it knows the person by their number and key and takes every packet to them; the packets are kept.
private final class HistoryTox: NSObject {
    private(set) var packets: [Data] = []
    private let friendKey: String
    private let friendNumber: OCTToxFriendNumber

    init(friendKey: String, friendNumber: OCTToxFriendNumber) {
        self.friendKey = friendKey
        self.friendNumber = friendNumber
        super.init()
    }

    @objc var publicKey: String {
        return String(repeating: "A", count: 64)
    }

    @objc(friendNumberWithPublicKey:error:)
    func friendNumber(publicKey: String, error: NSErrorPointer) -> OCTToxFriendNumber {
        return friendNumber
    }

    @objc(publicKeyFromFriendNumber:error:)
    func publicKey(friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return friendNumber == self.friendNumber ? friendKey : nil
    }

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        packets.append(bytes)
        return true
    }
}

/// What the submanagers ask their manager for (OCTSubmanagerDataSource): the stand-in for Tox, the Realm of the test, and a
/// center of its own.
private final class HistoryProfile: NSObject {
    private let tox: NSObject
    private let realmManager: OCTRealmManager
    private let center = NotificationCenter()

    init(tox: NSObject, realmManager: OCTRealmManager) {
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
        return center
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

    @objc func managerGetFileStorage() -> NSObject? {
        return nil
    }
}
