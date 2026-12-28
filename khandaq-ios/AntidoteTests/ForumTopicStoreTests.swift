// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 and rule 21; task 48): what the profile keeps of the topics, through
/// the app's realm manager. Each add of a row of a group puts where it stands in its own write. The times of the rows of
/// a group with topics (OCTForumTopicDated) are kept in the same write, follow a change of them and go with the row; the
/// label of the group goes with the group, never with its history; a profile opened knows its groups with topics by
/// their labels alone. And what it costs on a large profile, printed ("GRP16 ios places").
final class ForumTopicStoreTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed

    private var label: String {
        return "kqftg_" + Bed.group
    }

    func testEachAddOfARowOfAGroupPutsWhereItStandsInItsWrite() throws {
        let bed = try makeBed("adds")
        let manager = bed.realmManager
        let chat = bed.chat
        let then = Double(Bed.t) / 1000
        let live = manager.addGroupMessage(withText: Bed.topic(Bed.lessons, "Hello"), type: .normal, chat: chat, peerId: 7,
                                           peerName: "Amina", messageId: 11, authorKeyHex: Bed.amina.lowercased())
        XCTAssertEqual(live.forumTopic, Bed.lessons, "a member's text")
        XCTAssertTrue(places.knowsTopics(ofChat: chat.uniqueIdentifier))
        XCTAssertEqual(manager.ngcValue(forKey: label), chat.uniqueIdentifier, "the label, in the same write")
        XCTAssertGreaterThan(try bed.dated(of: live), 0, "its times, in the same write")
        XCTAssertEqual(manager.addGroupMessage(withText: Bed.topic(Bed.news, "Hi"), type: .normal, chat: chat, peerId: 0,
                                               peerName: "", messageId: 12).forumTopic, Bed.news, "ours, as toxcore takes it")
        XCTAssertEqual(manager.addGroupPendingMessage(withText: Bed.topic(Bed.qa, "Soon"), type: .normal, chat: chat).forumTopic,
                       Bed.qa, "ours, waiting to go")
        XCTAssertEqual(manager.addGroupSyncedMessage(withText: Bed.topic(Bed.lessons, "Before"), type: .normal, chat: chat,
                                                     peerId: 9, peerName: "Bilal", senderPubkeyHex: Bed.omar, messageId: 13,
                                                     dateInterval: then).forumTopic,
                       Bed.lessons, "from the history")
        XCTAssertEqual(manager.addGroupSyncedMessage(withText: Bed.topic(Bed.news, "Relayed"), type: .normal, chat: chat,
                                                     peerId: 9, peerName: "Bilal", senderPubkeyHex: Bed.omar, messageId: 14,
                                                     dateInterval: then + 1, relayerPubkeyHex: Bed.amina).forumTopic,
                       Bed.news, "from the history, relayed")
        XCTAssertEqual(manager.addGroupOwnRelayedMessage(withText: Bed.topic(Bed.qa, "Mine"), type: .normal, chat: chat,
                                                         authorPubkeyHex: String(repeating: "44", count: 32), messageId: 15,
                                                         dateInterval: then + 2).forumTopic,
                       Bed.qa, "ours, that the history brought back")
        XCTAssertEqual(manager.addGroupMessage(withFileName: "sea.jpg", fileSize: 120_000, filePath: "", fileType: .loading,
                                               chat: chat, peerId: 7, fileUTI: nil, groupMsgIdHashHex: Bed.photoOfQA,
                                               groupTransferProgress: 0).forumTopic,
                       Bed.qa, "a member's file")
        XCTAssertEqual(manager.addGroupSyncedMessage(withFileName: "sea.jpg", fileSize: 120_000, filePath: "", fileType: .ready,
                                                     chat: chat, peerId: 9, peerName: "Bilal", senderPubkeyHex: Bed.omar,
                                                     fileUTI: nil, groupMsgIdHashHex: Bed.albumItem(1),
                                                     dateInterval: then + 3).forumTopic,
                       Bed.news, "a file of the history")
        XCTAssertEqual(manager.addGroupSyncedMessage(withFileName: "sea.jpg", fileSize: 120_000, filePath: "", fileType: .ready,
                                                     chat: chat, peerId: 9, peerName: "Bilal", senderPubkeyHex: Bed.omar,
                                                     fileUTI: nil, groupMsgIdHashHex: Bed.forwarded, dateInterval: then + 4,
                                                     relayerPubkeyHex: Bed.amina).forumTopic,
                       Bed.lessons, "a file of the history, relayed")
        XCTAssertEqual(manager.addGroupSyncedMessage(withFileName: "sea.jpg", fileSize: 120_000, filePath: "", fileType: .ready,
                                                     chat: chat, peerId: 9, peerName: "Bilal", senderPubkeyHex: Bed.omar,
                                                     fileUTI: nil, groupMsgIdHashHex: Bed.photoOfQA, dateInterval: then + 5,
                                                     relayerPubkeyHex: Bed.amina, fileBlock: nil).forumTopic,
                       Bed.qa, "a file of the history with its record")
        XCTAssertNil(manager.addGroupPrivateMessage(withText: Bed.topic(Bed.lessons, "Psst"), type: .normal, chat: chat,
                                                    peerId: 7, peerName: "Amina", counterpartyId: 7,
                                                    counterpartyPubkey: Bed.amina, messageId: 16, isOutgoing: false).forumTopic,
                     "private")
        XCTAssertNil(manager.addGroupSystemMessage(withText: Bed.topic(Bed.lessons, "Amina joined"), payload: nil,
                                                   in: chat)?.forumTopic, "a line of this device")
        XCTAssertNil(manager.addGroupSystemMessage(withText: Bed.topic(Bed.lessons, "Omar left"), in: chat)?.forumTopic,
                     "a line of this device, with no payload")
        XCTAssertNil(manager.addAutoDeleteLine(withText: Bed.topic(Bed.lessons, "Messages go after a day"),
                                               payload: "ad|86400", in: chat).forumTopic, "a line of a timer")
    }

    /// GRP-16 on iOS: the latest rows before a text are read by the seconds of the times kept, so every row the realm
    /// manager adds to a group with topics stands in the order of the chat within the second of a time of it kept: a
    /// member's text and file, ours as toxcore takes it, waiting and in its parts, a text of ours and a caption in
    /// their messages, rows of the history a millisecond apart in one second and one that would go past its last
    /// millisecond, a row of the history made ours in another second and in its own, ours that the history brought
    /// back, and a private message.
    func testEveryRowOfAGroupStandsWithinTheSecondOfATimeOfItKept() throws {
        let bed = try makeBed("seconds")
        let manager = bed.realmManager
        let chat = bed.chat
        let member = String(repeating: "55", count: 32)
        _ = manager.addGroupMessage(withText: Bed.topic(Bed.lessons, "Hello"), type: .normal, chat: chat, peerId: 7,
                                    peerName: "Member", messageId: 11, authorKeyHex: member.lowercased())
        XCTAssertTrue(try bed.waitForTheWalk(), "the walk ends")
        let then = Double(Bed.t) / 1000 + 0.75
        _ = manager.addGroupMessage(withText: "Hi", type: .normal, chat: chat, peerId: 0, peerName: "", messageId: 12)
        let waiting = try XCTUnwrap(manager.addGroupPendingMessage(withText: "Who comes tomorrow?", type: .normal,
                                                                   chat: chat))
        _ = manager.splitGroupPendingMessage(waiting, intoParts: ["Who comes", "tomorrow?"], messageIds: [], chat: chat)
        _ = manager.addOwnGroupTexts(["Who comes", "tomorrow?"], type: .normal, chat: chat, messageIds: [21],
                                     firstMs: Bed.t + 999)
        let photo = try XCTUnwrap(manager.addGroupMessage(withFileName: "sea.jpg", fileSize: 120_000, filePath: "",
                                                          fileType: .loading, chat: chat, peerId: 0, fileUTI: nil,
                                                          groupMsgIdHashHex: Bed.photoOfQA, groupTransferProgress: 0))
        _ = manager.addOwnGroupCaptionTexts(["The sea this morning", "and the boats"], chat: chat,
                                            firstMs: Int64(photo.dateInterval * 1000) + 1)
        // In the second whose last millisecond the first message of that text of ours stands at: it goes no further.
        _ = manager.addGroupSyncedMessage(withText: "Before", type: .normal, chat: chat, peerId: 9, peerName: "Member",
                                          senderPubkeyHex: member, messageId: 13, dateInterval: floor(then))
        // Three in a second of their own, a millisecond apart.
        _ = manager.addGroupSyncedMessage(withText: "One", type: .normal, chat: chat, peerId: 9, peerName: "Member",
                                          senderPubkeyHex: member, messageId: 14, dateInterval: floor(then) + 100)
        _ = manager.addGroupSyncedMessage(withText: "Two", type: .normal, chat: chat, peerId: 9, peerName: "Member",
                                          senderPubkeyHex: member, messageId: 15, dateInterval: floor(then) + 100)
        _ = manager.addGroupSyncedMessage(withText: "Three", type: .normal, chat: chat, peerId: 9, peerName: "Member",
                                          senderPubkeyHex: member, messageId: 16, dateInterval: floor(then) + 100)
        let ours = String(repeating: "44", count: 32)
        let elsewhere = manager.addGroupSyncedMessage(withText: "Mine, elsewhere", type: .normal, chat: chat, peerId: 9,
                                                      peerName: "Member", senderPubkeyHex: member, messageId: 17,
                                                      dateInterval: then + 200)
        manager.makeGroupSyncedMessageOwn(elsewhere, authorPubkeyHex: ours, dateInterval: then + 205)
        let here = manager.addGroupSyncedMessage(withText: "Mine, here", type: .normal, chat: chat, peerId: 9,
                                                 peerName: "Member", senderPubkeyHex: member, messageId: 18,
                                                 dateInterval: then + 300)
        manager.makeGroupSyncedMessageOwn(here, authorPubkeyHex: ours, dateInterval: then + 300.1)
        _ = manager.addGroupOwnRelayedMessage(withText: "Mine", type: .normal, chat: chat, authorPubkeyHex: ours,
                                              messageId: 19, dateInterval: then + 400)
        _ = try XCTUnwrap(manager.addGroupMessage(withFileName: "sea.jpg", fileSize: 120_000, filePath: "",
                                                  fileType: .loading, chat: chat, peerId: 7, fileUTI: nil,
                                                  groupMsgIdHashHex: Bed.photoOfGeneral, groupTransferProgress: 0,
                                                  dateInterval: then + 500, senderPubkeyHex: member))
        for index in 0..<2 {
            _ = manager.addGroupSyncedMessage(withFileName: "\(index).jpg", fileSize: 120_000, filePath: "",
                                              fileType: .ready, chat: chat, peerId: 9, peerName: "Member",
                                              senderPubkeyHex: member, fileUTI: nil,
                                              groupMsgIdHashHex: Bed.albumItem(index), dateInterval: floor(then) + 600)
        }
        _ = manager.addGroupPrivateMessage(withText: "Psst", type: .normal, chat: chat, peerId: 7, peerName: "Member",
                                           counterpartyId: 7, counterpartyPubkey: member, messageId: 20,
                                           isOutgoing: false)

        let datedClass: AnyClass = try GroupTestBed.appClass("OCTForumTopicDated", as: AnyClass.self)
        let dated = try XCTUnwrap(manager.objects(with: datedClass, predicate: NSPredicate(value: true)))
        var kept: [String: Set<Int64>] = [:]
        let datedIds = (dated.value(forKey: "messageUniqueIdentifier") as? [String]) ?? []
        let seconds = (dated.value(forKey: "second") as? [Int64]) ?? []
        for (id, second) in zip(datedIds, seconds) {
            kept[id, default: []].insert(second)
        }
        let rows = try bed.rowsOfTheGroup()
        let ids = (rows.value(forKey: "uniqueIdentifier") as? [String]) ?? []
        let orders = (rows.value(forKey: "sortTimestamp") as? [Double]) ?? []
        XCTAssertEqual(ids.count, 20, "the rows added")
        XCTAssertEqual(orders.count, ids.count)
        for (id, order) in zip(ids, orders) {
            // The second of a time as a time is kept: its ms, rounded down.
            let second = Int64(order * 1000) / 1000
            XCTAssertTrue(kept[id, default: []].contains(second), "\(id) stands at \(order), kept \(kept[id] ?? [])")
        }
    }

    /// Task 50: a text of ours goes to the group as its messages, a row each, added in a write of their own
    /// (OCTRealmManager addOwnGroupTexts:...). Each stands where its block puts it and keeps its time in that write;
    /// the first labels its group there, and the walk the label asks for is taken once the write is in.
    func testEachRowOfATextOfOursPutsWhereItStandsInItsWrite() throws {
        let bed = try makeBed("own texts")
        let rows = Self.given(bed.realmManager.addOwnGroupTexts([Bed.topic(Bed.qa, "Who comes"),
                                                                 Bed.topic(Bed.qa, "tomorrow?")],
                                                                type: .normal, chat: bed.chat, messageIds: [21],
                                                                firstMs: Bed.t))
        XCTAssertEqual(rows.map { $0.forumTopic }, [Bed.qa, Bed.qa])
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: label), bed.chat.uniqueIdentifier,
                       "the label, in the same write")
        XCTAssertTrue(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier))
        XCTAssertEqual(try rows.map { try bed.dated(of: $0) }, [1, 1], "the time each was stored, in the same write")
        XCTAssertFalse(places.takeWalkWanted(ofChat: bed.chat.uniqueIdentifier), "the walk, taken after the write")
    }

    /// Task 50: a caption of ours, added in a write of its own (OCTRealmManager addOwnGroupCaptionTexts:...): its first
    /// row stands with its photo, the next where its block puts it, each keeping its time in that write.
    func testEachRowOfACaptionOfOursPutsWhereItStandsInItsWrite() throws {
        let bed = try makeBed("own caption")
        try bed.knowTopics()
        let photo = try XCTUnwrap(bed.realmManager.addGroupMessage(withFileName: "sea.jpg", fileSize: 120_000,
                                                                   filePath: "", fileType: .loading, chat: bed.chat,
                                                                   peerId: 0, fileUTI: nil,
                                                                   groupMsgIdHashHex: Bed.photoOfQA,
                                                                   groupTransferProgress: 0))
        XCTAssertEqual(photo.forumTopic, Bed.qa, "our photo")
        let captionMs = Int64(photo.dateInterval * 1000) + 1
        let rows = Self.given(bed.realmManager.addOwnGroupCaptionTexts(["The sea this morning",
                                                                        Bed.topic(Bed.qa, "and the boats")],
                                                                       chat: bed.chat, firstMs: captionMs))
        XCTAssertEqual(rows.map { $0.forumTopic }, [Bed.qa, Bed.qa], "with its photo, then by its block")
        XCTAssertEqual(try rows.map { try bed.dated(of: $0) }, [1, 1], "the time each was stored, in the same write")
    }

    /// Task 50: a text of ours that waited whole goes in its parts, added in a write of their own (OCTRealmManager
    /// splitGroupPendingMessage:...): its row keeps where it stood, and each part after it stands where its block puts
    /// it, keeping its time in that write.
    func testEachPartOfAWaitingTextOfOursPutsWhereItStandsInItsWrite() throws {
        let bed = try makeBed("own parts")
        try bed.knowTopics()
        let words = Bed.topic(Bed.qa, "Who comes tomorrow?")
        let waiting = try XCTUnwrap(bed.realmManager.addGroupPendingMessage(withText: words, type: .normal,
                                                                            chat: bed.chat))
        let parts = [Bed.topic(Bed.qa, "Who comes"), Bed.topic(Bed.qa, "tomorrow?")]
        let rows = Self.given(bed.realmManager.splitGroupPendingMessage(waiting, intoParts: parts, messageIds: [],
                                                                        chat: bed.chat))
        XCTAssertEqual(rows.first?.uniqueIdentifier, waiting.uniqueIdentifier, "its own row first")
        XCTAssertEqual(rows.map { $0.forumTopic }, [Bed.qa, Bed.qa])
        XCTAssertEqual(try rows.map { try bed.dated(of: $0) }, [1, 1], "the time each was stored, in its write")
    }

    /// A member's file is dated by its offer after it is stored (updateObject:withBlock:): the times kept follow, and a
    /// time gone takes its record.
    func testTheTimesKeptOfARowFollowItsChanges() throws {
        let bed = try makeBed("times")
        try bed.knowTopics()
        let file = try XCTUnwrap(bed.realmManager.addGroupMessage(withFileName: "sea.jpg", fileSize: 120_000, filePath: "",
                                                                  fileType: .loading, chat: bed.chat, peerId: 7,
                                                                  fileUTI: nil, groupMsgIdHashHex: Bed.photoOfGeneral,
                                                                  groupTransferProgress: 0))
        let stored = Int64(file.dateInterval * 1000)
        XCTAssertEqual(bed.near(stored), [file.uniqueIdentifier])
        // The row of the app's copy of objcTox, which this bundle's Swift does not take for its own: written by its keys.
        bed.realmManager.update(file) { object in
            let row = object as AnyObject
            row.setValue(Double(Bed.t) / 1000, forKey: "dateInterval")
            row.setValue(Double(Bed.t) / 1000, forKey: "sortTimestamp")
            row.setValue(Double(Bed.t + 1_500) / 1000, forKey: "tssent")
        }
        XCTAssertEqual(bed.near(Bed.t), [file.uniqueIdentifier], "by when it was offered")
        XCTAssertEqual(bed.near(Bed.t + 1_500, withinMs: 0), [file.uniqueIdentifier], "by when it was sent")
        XCTAssertEqual(bed.near(stored), [], "no more by when it was stored first")
        XCTAssertEqual(try bed.dated(of: file), 2)
        bed.realmManager.update(file) { ($0 as AnyObject).setValue(0, forKey: "tssent") }
        XCTAssertEqual(try bed.dated(of: file), 1)
        XCTAssertEqual(bed.near(Bed.t + 1_500, withinMs: 0), [])
    }

    /// KHANDAQ (docs/DESIGN-group-topics.md rules 33 and 42): a member's file that comes live keeps the key of its author
    /// from the write that places it (OCTRealmManager addGroupMessageWithFileName:...senderPubkeyHex:), in lower case as
    /// the freeze after it keeps one (OCTSubmanagerGroupsImpl freezeGroupFileSenderOnMessage:...): where a file of a
    /// member hidden here stands reads it. The freeze gave the key in a write of its own after that one, and the file of
    /// a member hidden here stood in the topic of its id and labelled its group. The add with no key keeps none.
    func testAMembersFileKeepsItsAuthorFromTheWriteThatPlacesIt() throws {
        let hidden = String(repeating: "AB", count: 32)
        let shownKey = String(repeating: "cd", count: 32)
        places.hiddenAuthorKeys = [hidden]
        let bed = try makeBed("live file")
        let then = Double(Bed.t) / 1000
        let theirs = try XCTUnwrap(bed.realmManager.addGroupMessage(withFileName: "sea.jpg", fileSize: 120_000, filePath: "",
                                                                    fileType: .loading, chat: bed.chat, peerId: 7,
                                                                    fileUTI: nil, groupMsgIdHashHex: Bed.photoOfQA,
                                                                    groupTransferProgress: 0, dateInterval: then,
                                                                    senderPubkeyHex: hidden))
        XCTAssertEqual(theirs.messageFile?.groupSenderPubkey, hidden.lowercased())
        XCTAssertNil(theirs.forumTopic, "a file of a member hidden here, in a group without topics")
        XCTAssertFalse(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier))
        XCTAssertNil(bed.realmManager.ngcValue(forKey: label))

        let shown = try XCTUnwrap(bed.realmManager.addGroupMessage(withFileName: "sea.jpg", fileSize: 120_000, filePath: "",
                                                                   fileType: .ready, chat: bed.chat, peerId: 8,
                                                                   fileUTI: nil, groupMsgIdHashHex: Bed.photoOfQA,
                                                                   groupTransferProgress: 1, dateInterval: then + 1,
                                                                   senderPubkeyHex: shownKey))
        XCTAssertEqual(shown.messageFile?.groupSenderPubkey, shownKey)
        XCTAssertEqual(shown.forumTopic, Bed.qa)
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: label), bed.chat.uniqueIdentifier)

        let keyless = try XCTUnwrap(bed.realmManager.addGroupMessage(withFileName: "sea.jpg", fileSize: 120_000, filePath: "",
                                                                     fileType: .loading, chat: bed.chat, peerId: 9,
                                                                     fileUTI: nil, groupMsgIdHashHex: Bed.photoOfQA,
                                                                     groupTransferProgress: 0))
        XCTAssertNil(keyless.messageFile?.groupSenderPubkey)
        XCTAssertEqual(keyless.forumTopic, Bed.qa)
    }

    func testTheTimesOfARowGoWithIt() throws {
        let bed = try makeBed("removed")
        try bed.knowTopics()
        let one = try bed.store(bed.text(Bed.omar, Bed.t, "One"))
        let two = try bed.store(bed.text(Bed.omar, Bed.t + 1_000, "Two"))
        XCTAssertEqual(try bed.dated(), 4)
        bed.realmManager.removeMessages([one])
        XCTAssertEqual(try bed.dated(), 2)
        XCTAssertEqual(bed.near(Bed.t), [two.uniqueIdentifier])
    }

    /// Rule 21: clearing the history leaves what the group holds of its topics, leaving it forgets them.
    func testAHistoryClearedKeepsTheLabelOfItsGroupAndTheGroupGoneTakesIt() throws {
        let bed = try makeBed("cleared")
        try bed.store(bed.text(Bed.omar, Bed.t, Bed.topic(Bed.lessons, "One")))
        try bed.store(bed.text(Bed.omar, Bed.t + 1_000, "Two"))
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: label), bed.chat.uniqueIdentifier)
        XCTAssertEqual(try bed.dated(), 4)
        bed.realmManager.removeAllMessages(in: bed.chat, removeChat: false)
        XCTAssertEqual(try bed.dated(), 0, "the times of its rows go with them")
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: label), bed.chat.uniqueIdentifier, "the label stays")
        XCTAssertTrue(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier))
        try bed.store(bed.text(Bed.omar, Bed.t + 2_000, "Three"))
        XCTAssertEqual(try bed.dated(), 2, "a row after it keeps its times")

        let chatId = bed.chat.uniqueIdentifier
        bed.realmManager.removeAllMessages(in: bed.chat, removeChat: true)
        XCTAssertNil(bed.realmManager.ngcValue(forKey: label), "the group gone takes its label")
        XCTAssertFalse(places.knowsTopics(ofChat: chatId))
        XCTAssertEqual(try bed.dated(), 0)
    }

    func testAProfileOpenedKnowsItsGroupsWithTopicsByTheirLabelsAlone() throws {
        let bed = try makeBed("opened")
        try bed.store(bed.text(Bed.omar, Bed.t, Bed.topic(Bed.lessons, "One")))
        let chatId = bed.chat.uniqueIdentifier
        places.forgetGroupsForTest()
        XCTAssertFalse(places.knowsTopics(ofChat: chatId))
        let reopened = try XCTUnwrap(try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: bed.profileURL, encryptionKey: nil))
        XCTAssertTrue(places.knowsTopics(ofChat: chatId), "read as the profile opens")
        let other = try XCTUnwrap(reopened.getOrCreateGroupChat(withGroupNumber: 4, chatIdHex: Bed.otherGroup,
                                                                groupName: "Hiking", privacyState: .private))
        XCTAssertFalse(places.knowsTopics(ofChat: other.uniqueIdentifier), "another group pays nothing")
    }

    /// Task 48, measured: a group with topics of 30 000 rows and a group without of 10 000 in one profile. The label put
    /// on the large group keeps its own times alone, and the walk keeps those of the rows stored before it, a thousand
    /// to a write; a text of it then reads its latest rows and a reply the times near its message as well; a reply of
    /// the other group reads nothing. The seconds and the file are printed.
    func testWhatThePlacesCostOnALargeProfile() throws {
        let bed = try makeBed("large")
        let other = try bed.otherChat()
        try bed.fill(30_000)
        try bed.fill(10_000, in: other)
        let sizeBefore = Self.megabytes(bed.profileURL)
        let after = Bed.t + 300_000_000

        let labelled = CACurrentMediaTime()
        try bed.store(bed.text(Bed.amina, after, Bed.topic(Bed.lessons, "Who comes?")))
        let labelSeconds = CACurrentMediaTime() - labelled
        XCTAssertEqual(try bed.dated(), 2, "its own times alone")
        places.resetQueries()
        let walked = CACurrentMediaTime()
        XCTAssertEqual(bed.walk(), 31, "a thousand rows to a write")
        let walkSeconds = CACurrentMediaTime() - walked
        let walkWriteMs = places.longestWalkWrite * 1000
        XCTAssertEqual(try bed.dated(), UInt(30_001 * 2))

        places.resetQueries()
        let texts = CACurrentMediaTime()
        for index in 1...100 {
            try bed.store(bed.text(Bed.amina, after + Int64(index) * 1_000, "Text \(index)"))
        }
        let textMs = (CACurrentMediaTime() - texts) * 10
        XCTAssertEqual(places.queries, 100)

        let quotedMs = Bed.t + 150_000_000
        let reply = Bed.topic(Bed.qa, Bed.reply(Bed.omar, quotedMs, "Row 15000", "Yes"))
        places.resetQueries()
        let replies = CACurrentMediaTime()
        var stood = Set<String>()
        for index in 1...100 {
            let row = try bed.store(bed.text(Bed.amina, after + 200_000 + Int64(index) * 1_000, reply))
            stood.insert(row.forumTopic ?? kOCTForumTopicGeneral)
        }
        let replyMs = (CACurrentMediaTime() - replies) * 10
        XCTAssertEqual(stood, [kOCTForumTopicGeneral], "each stands with the row it quotes")
        XCTAssertEqual(places.queries, 200)

        places.resetQueries()
        let plain = CACurrentMediaTime()
        for index in 1...100 {
            try bed.store(bed.text(Bed.amina, after + 400_000 + Int64(index) * 1_000,
                                   Bed.reply(Bed.omar, quotedMs, "Row 15000", "Yes")), in: other)
        }
        let plainMs = (CACurrentMediaTime() - plain) * 10
        XCTAssertEqual(places.queries, 0, "a group without topics reads nothing")

        print("GRP16 ios places: rows=40000 label_s=\(String(format: "%.2f", labelSeconds))"
              + " walk_s=\(String(format: "%.2f", walkSeconds)) walk_write_ms=\(String(format: "%.1f", walkWriteMs))"
              + " text_ms=\(String(format: "%.2f", textMs)) reply_ms=\(String(format: "%.2f", replyMs))"
              + " plain_reply_ms=\(String(format: "%.2f", plainMs))"
              + " file_mb=\(String(format: "%.1f", sizeBefore))->\(String(format: "%.1f", Self.megabytes(bed.profileURL)))")
    }

    /// The rows a write of the realm manager gives back, each taken as it is: they are of the app's copy of objcTox,
    /// whose classes this bundle's Swift does not take for its own, so the array they come in is not read by its type.
    private static func given(_ rows: [OCTMessageAbstract]) -> [OCTMessageAbstract] {
        return (rows as NSArray).map { unsafeBitCast($0 as AnyObject, to: OCTMessageAbstract.self) }
    }

    private static func megabytes(_ url: URL) -> Double {
        guard let attributes = try? FileManager.default.attributesOfItem(atPath: url.path),
              let size = attributes[.size] as? NSNumber else {
            return 0
        }
        return size.doubleValue / 1_048_576
    }
}

/// KHANDAQ (GRP-16, task 48): the rows of a group stored before its label have their times kept by a walk of them, away
/// from the write that labels the group: in the order of their ids, in writes of their own of kOCTForumTopicRowsPerWalk
/// rows at most, its record saying how many it went over and the id of the last one until its last write takes it, and
/// through the rows of the group once for each ten thousand rows it takes, outside its writes. A walk stopped goes on
/// after the row its record names as the profile opens; a row stored or deleted meanwhile is neither lost nor written
/// twice; while the walk waits, the rows near a time are read through the rows of the group. The realm manager runs it
/// in the background.
final class ForumTopicWalkTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed
    private let rows = 12_000

    private func label(_ bed: ForumTopicBed) throws -> OCTMessageAbstract {
        return try bed.store(bed.text(Bed.amina, Bed.afterFill(rows), Bed.topic(Bed.lessons, "Who comes?")))
    }

    /// The first row of a topic of a group of 12 000 rows: its write keeps its own times alone and asks for the walk.
    func testTheWriteThatLabelsAGroupKeepsTheTimesOfItsOwnRowAlone() throws {
        let bed = try makeBed("label")
        try bed.fill(rows)
        places.resetQueries()
        XCTAssertEqual(try label(bed).forumTopic, Bed.lessons)
        XCTAssertEqual(places.queries, 1, "its latest rows alone")
        XCTAssertEqual(places.rowsWalked, 0, "no row walked in its write")
        XCTAssertEqual(try bed.dated(), 2, "its own times")
        XCTAssertEqual(bed.walkValue, "0|", "the walk waits, from the first row")
        XCTAssertTrue(places.walksWait(in: bed.realm))
        XCTAssertTrue(places.takeWalkWanted(ofChat: bed.chat.uniqueIdentifier), "the realm manager is asked to walk")
        XCTAssertFalse(places.takeWalkWanted(ofChat: bed.chat.uniqueIdentifier), "once")
        XCTAssertEqual(try bed.rowsWithoutTimes(), rows)
    }

    /// The walk keeps the times of the 12 001 rows a thousand to a write, its record saying how far it went until its
    /// last write takes it: thirteen writes, each time written once.
    func testTheWalkKeepsTheTimesOfTheRowsBeforeTheLabelAThousandToAWrite() throws {
        let bed = try makeBed("walk")
        try bed.fill(rows)
        try label(bed)
        places.resetQueries()
        var writes = 0
        var more = true
        while more && writes < 20 {
            more = places.keepTimesOfWaitingRows(in: bed.realm)
            writes += 1
            if more {
                XCTAssertEqual(bed.walkValue?.components(separatedBy: "|").first, "\(writes * 1_000)", "write \(writes)")
            }
        }
        XCTAssertEqual(writes, 13)
        XCTAssertNil(bed.walkValue, "its last write takes its record")
        XCTAssertEqual(places.rowsWalked, UInt(rows + 1))
        XCTAssertEqual(places.mostRowsWalkedInOneWrite, 1_000)
        XCTAssertGreaterThan(places.longestWalkWrite, 0)
        XCTAssertEqual(places.timesWritten, UInt(rows * 2), "each time of a row before the label, once")
        XCTAssertEqual(try bed.dated(), UInt((rows + 1) * 2))
        XCTAssertEqual(try bed.rowsWithoutTimes(), 0)
        XCTAssertFalse(places.keepTimesOfWaitingRows(in: bed.realm), "nothing waits")
        XCTAssertEqual(places.rowsWalked, UInt(rows + 1))
        XCTAssertFalse(places.walksWait(in: bed.realm))
    }

    /// The walk of the 12 001 rows goes through the rows of the group twice at most, outside its writes: once for each
    /// ten thousand rows it takes, not twice in each write of a thousand, as it counted the rows and read the next.
    func testTheWalkGoesThroughTheRowsOfTheGroupTwiceAtMost() throws {
        let bed = try makeBed("passes")
        try bed.fill(rows)
        try label(bed)
        places.resetQueries()
        XCTAssertEqual(bed.walk(), 13, "a thousand rows to a write")
        XCTAssertLessThanOrEqual(places.walkPasses, 2, "the passes through the rows of the group")
        XCTAssertEqual(places.rowsWalked, UInt(rows + 1))
        XCTAssertEqual(places.timesWritten, UInt(rows * 2), "each time of a row before the label, once")
        XCTAssertEqual(try bed.rowsWithoutTimes(), 0)
    }

    /// The walk takes the rows in the order of their ids, compared as they are written, and its record says how many
    /// it went over and the id of the last one: the rows of a write come in the order the record goes on by.
    func testTheWalkTakesTheRowsInTheOrderOfTheirIdsAndItsRecordNamesTheLastOne() throws {
        let bed = try makeBed("order")
        try bed.fill(rows)
        try label(bed)
        places.resetQueries()
        places.recordsWalkedRows = true
        defer {
            places.recordsWalkedRows = false
        }
        var writes = 0
        var more = true
        while more && writes < 20 {
            more = places.keepTimesOfWaitingRows(in: bed.realm)
            writes += 1
            let walked = places.walkedRowIds
            XCTAssertEqual(walked.count, min(writes * 1_000, rows + 1), "write \(writes)")
            if more {
                XCTAssertEqual(bed.walkValue, "\(walked.count)|\(walked.last ?? "")", "write \(writes)")
            }
        }
        XCTAssertEqual(writes, 13)
        XCTAssertNil(bed.walkValue, "its last write takes its record")
        let walked = places.walkedRowIds
        XCTAssertEqual(walked.count, rows + 1, "each row once")
        XCTAssertEqual(Set(walked), try bed.rowIds(), "the rows of the group")
        let outOfOrder = zip(walked, walked.dropFirst()).filter { !Self.before($0.0, $0.1) }.count
        XCTAssertEqual(outOfOrder, 0, "in the order of their ids")
    }

    /// Whether the id `one` comes before `other` in the order of the walk: as they are written, character by character.
    private static func before(_ one: String, _ other: String) -> Bool {
        return (one as NSString).compare(other, options: .literal) == .orderedAscending
    }

    /// A walk stopped after three writes goes on where it stopped as the profile opens again: the realm manager walks
    /// the rows left in the background, none written twice.
    func testAWalkStoppedGoesOnWhereItStoppedAsTheProfileOpens() throws {
        let bed = try makeBed("again")
        try bed.fill(rows)
        try label(bed)
        places.resetQueries()
        for _ in 0..<3 {
            XCTAssertTrue(places.keepTimesOfWaitingRows(in: bed.realm))
        }
        XCTAssertEqual(bed.walkValue?.components(separatedBy: "|").first, "3000")
        // The row that labels the group, which keeps its times, may be among the three thousand walked.
        let left = try bed.rowsWithoutTimes()
        XCTAssertTrue((rows - 3_000...rows - 2_999).contains(left), "\(left) rows left without times")
        let opened = try XCTUnwrap(try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: bed.profileURL, encryptionKey: nil))
        XCTAssertTrue(try bed.waitForTheWalk(timeout: 20), "the profile opened walks the rows left")
        withExtendedLifetime(opened) {}
        XCTAssertEqual(places.rowsWalked, UInt(rows + 1))
        XCTAssertEqual(places.timesWritten, UInt(rows * 2), "no time written twice")
        XCTAssertEqual(try bed.rowsWithoutTimes(), 0)
    }

    /// A walk stopped goes on after the row its record names, by that row's id, not by how many rows it went over: rows
    /// deleted and stored before it goes on, that row among them, move the others, and still each row of before that is
    /// left is walked once. A row stored since below the record is not walked, one above it is and writes nothing: a
    /// row that keeps its times has none written again.
    func testAWalkStoppedGoesOnAfterTheRowItsRecordNamesWhateverCameOrWent() throws {
        let bed = try makeBed("resume")
        try bed.fill(rows)
        let labelId = try XCTUnwrap(try label(bed).uniqueIdentifier)
        let before = try bed.rowIds()
        places.resetQueries()
        places.recordsWalkedRows = true
        defer {
            places.recordsWalkedRows = false
        }
        for _ in 0..<3 {
            XCTAssertTrue(places.keepTimesOfWaitingRows(in: bed.realm))
        }
        let walked = places.walkedRowIds
        XCTAssertEqual(walked.count, 3_000)
        let lastId = try XCTUnwrap(walked.last)
        let record = try XCTUnwrap(bed.walkValue)
        XCTAssertEqual(record, "3000|\(lastId)")
        // Deleted: the row the record names, two rows walked before it and three the walk did not reach.
        let goneWalked = [lastId] + [walked[500], walked[1_500]].filter { $0 != labelId }
        let goneLeft = Array(before.subtracting(walked).subtracting([labelId]).sorted { Self.before($0, $1) }.prefix(3))
        try bed.remove(goneWalked + goneLeft)
        // Stored: two rows named below the record and two above it, each keeping its times in its own write.
        let low = ["00000000-0000-0000-0000-000000000001", "00000000-0000-0000-0000-000000000002"]
        let high = ["FFFFFFFF-FFFF-FFFF-FFFF-FFFFFFFFFFF1", "FFFFFFFF-FFFF-FFFF-FFFF-FFFFFFFFFFF2"]
        XCTAssertTrue(low.allSatisfy { Self.before($0, lastId) } && high.allSatisfy { Self.before(lastId, $0) })
        for (index, id) in (low + high).enumerated() {
            let row = try bed.text(Bed.omar, Bed.t + Int64(index) * 10_000 + 3_000, "Stored as the walk waits \(index)")
            row.uniqueIdentifier = id
            try bed.store(row)
            XCTAssertEqual(try bed.dated(of: row), 2, "\(id): its times, in its own write")
        }
        XCTAssertEqual(bed.walkValue, record, "the walk is where it was")
        let left = try bed.rowsWithoutTimes()
        places.resetQueries()
        var opened: OCTRealmManager? = try XCTUnwrap(try GroupTestBed.appClass("OCTRealmManager",
                                                                             as: OCTRealmManager.Type.self)
            .init(databaseFileURL: bed.profileURL, encryptionKey: nil))
        XCTAssertTrue(try bed.waitForTheWalk(timeout: 20), "the profile opened walks the rows left")
        // The realm manager gone, its walk ended with all it counted.
        withExtendedLifetime(opened) {}
        opened = nil
        let resumed = places.walkedRowIds
        XCTAssertTrue(resumed.allSatisfy { Self.before(lastId, $0) }, "after the row the record names")
        var times: [String: Int] = [:]
        (walked + resumed).forEach { times[$0, default: 0] += 1 }
        let kept = before.subtracting(goneWalked).subtracting(goneLeft)
        XCTAssertEqual(kept.filter { times[$0] != 1 }.count, 0, "each row of before that is left, walked once")
        XCTAssertEqual(goneLeft.filter { times[$0] != nil }.count, 0, "a row deleted before the walk reached it")
        XCTAssertEqual(low.filter { times[$0] != nil }.count, 0, "a row stored below the record, not walked")
        XCTAssertEqual(high.filter { times[$0] != 1 }.count, 0, "a row stored above it, walked once")
        XCTAssertEqual(places.timesWritten, UInt(left * 2), "each time once, none of a row that keeps its own")
        XCTAssertEqual(try bed.rowsWithoutTimes(), 0)
        XCTAssertEqual(try bed.dated(), try bed.rowsOfTheGroup().count * 2, "two times to a row, none twice")
    }

    /// While the walk waits, the rows near a time are read through the rows of the group by the same times: a reply to
    /// a row stored before the label finds it before the walk, in the middle of it and after it.
    func testTheRowsNearATimeAreFoundWhileTheWalkWaits() throws {
        let bed = try makeBed("near")
        let kept = try bed.fill(rows, keeping: [6_000, 6_001])
        let quoted = try XCTUnwrap(kept[6_000])
        let quotedId = quoted.uniqueIdentifier
        let nextId = try XCTUnwrap(kept[6_001]).uniqueIdentifier
        let quotedMs = Bed.t + 6_000 * 10_000
        try label(bed)
        XCTAssertEqual(try bed.dated(of: quoted), 0, "no time of it kept yet")
        places.resetQueries()
        XCTAssertEqual(bed.near(quotedMs), [quotedId], "before the walk")
        XCTAssertEqual(bed.near(quotedMs + 4_000), [quotedId], "within the quote's slack")
        XCTAssertEqual(bed.near(quotedMs + 6_000), [nextId], "past it, the row after it")
        XCTAssertEqual(bed.near(quotedMs + 10_000, withinMs: 0), [nextId], "the row after it, to the ms")
        XCTAssertEqual(places.queries, 4, "each read once")
        let reply = Bed.topic(Bed.qa, Bed.reply(Bed.omar, quotedMs, "Row 6000", "Yes"))
        XCTAssertNil(try bed.store(bed.text(Bed.amina, Bed.afterFill(rows) + 60_000, reply)).forumTopic,
                     "with the row it quotes, in General")
        for _ in 0..<3 {
            XCTAssertTrue(places.keepTimesOfWaitingRows(in: bed.realm))
        }
        XCTAssertEqual(bed.near(quotedMs), [quotedId], "in the middle of the walk")
        bed.walk()
        XCTAssertNil(bed.walkValue)
        XCTAssertEqual(bed.near(quotedMs), [quotedId], "after it, by the times kept")
        XCTAssertNil(try bed.store(bed.text(Bed.amina, Bed.afterFill(rows) + 70_000, reply)).forumTopic)
    }

    /// Rows stored and deleted as the walk goes: a row of the history dated before the rows the walk went over keeps its
    /// times in its own write, and the walk loses no row and writes no time twice; two rows deleted before the row it
    /// walked last move the rows after them, and it goes on after that row, found again by its id.
    func testARowStoredOrDeletedAsTheWalkGoesIsNeitherLostNorWrittenTwice() throws {
        let bed = try makeBed("during")
        try bed.fill(rows)
        let labelId = try label(bed).uniqueIdentifier
        places.resetQueries()
        places.recordsWalkedRows = true
        defer {
            places.recordsWalkedRows = false
        }
        for _ in 0..<3 {
            XCTAssertTrue(places.keepTimesOfWaitingRows(in: bed.realm))
        }
        let cursor = try XCTUnwrap(bed.walkValue)
        let old = try bed.text(Bed.omar, Bed.t + 50 * 10_000 + 5_000, "From the history")
        try bed.store(old)
        XCTAssertEqual(try bed.dated(of: old), 2, "its times, in its own write")
        // Two rows the walk went over, among the first three hundred it walked.
        let walked = places.walkedRowIds
        let gone = Array(stride(from: 100, to: 300, by: 50).map { walked[$0] }.filter { $0 != labelId }.prefix(2))
        XCTAssertEqual(gone.count, 2)
        try bed.remove(gone)
        XCTAssertEqual(try bed.rowsOfTheGroup().count, UInt(rows))
        XCTAssertEqual(bed.walkValue, cursor, "the walk is where it was")
        bed.walk()
        XCTAssertNil(bed.walkValue)
        XCTAssertEqual(places.timesWritten, UInt(rows * 2 + 2), "each time once: the walk's, and the row's own")
        XCTAssertEqual(try bed.rowsWithoutTimes(), 0)
        XCTAssertEqual(try bed.dated(), UInt(rows * 2))
    }

    /// Through the realm manager: the member's text that labels the group returns before the walk, which goes in the
    /// background; a row of the group stored meanwhile waits at most for a write of it.
    func testTheRealmManagerWalksTheRowsBeforeTheLabelInTheBackground() throws {
        let bed = try makeBed("manager")
        try bed.fill(rows)
        places.resetQueries()
        let started = CACurrentMediaTime()
        let row = bed.realmManager.addGroupMessage(withText: Bed.topic(Bed.lessons, "Who comes?"), type: .normal,
                                                   chat: bed.chat, peerId: 7, peerName: "Amina", messageId: 11,
                                                   authorKeyHex: Bed.amina.lowercased())
        let labelMs = (CACurrentMediaTime() - started) * 1000
        XCTAssertEqual(row.forumTopic, Bed.lessons)
        XCTAssertNotNil(bed.walkValue, "the walk goes after the write")
        var longestMs = 0.0
        var stored = 0
        let ended = bed.waitForTheWalk(timeout: 20) {
            guard stored < 20 else {
                return
            }
            let one = CACurrentMediaTime()
            _ = bed.realmManager.addGroupMessage(withText: "Meanwhile \(stored)", type: .normal, chat: bed.chat, peerId: 8,
                                                 peerName: "Omar", messageId: OCTToxMessageId(100 + stored),
                                                 authorKeyHex: Bed.omar.lowercased())
            longestMs = max(longestMs, (CACurrentMediaTime() - one) * 1000)
            stored += 1
        }
        XCTAssertTrue(ended, "the walk ends")
        XCTAssertGreaterThan(stored, 0, "rows were stored as the walk went")
        // The rows stored meanwhile the walk may go over too, writing nothing of them.
        XCTAssertTrue((rows + 1...rows + 1 + stored).contains(Int(places.rowsWalked)), "\(places.rowsWalked) rows walked")
        XCTAssertEqual(places.timesWritten, UInt(rows * 2 + 1 + stored), "each time once: a live row keeps when it was stored")
        XCTAssertEqual(try bed.rowsWithoutTimes(), 0)
        XCTAssertLessThan(longestMs, 2_000)
        print("GRP16 ios walk: rows=\(rows) label_ms=\(String(format: "%.1f", labelMs))"
              + " longest_row_meanwhile_ms=\(String(format: "%.1f", longestMs)) rows_meanwhile=\(stored)"
              + " longest_walk_write_ms=\(String(format: "%.1f", places.longestWalkWrite * 1000))")
    }
}

/// KHANDAQ (GRP-16, task 48): the screen of a group hears nothing of the walk of its rows: a write of the walk changes
/// no row of its log, and a change of the log that changed no row leaves the screen's table as it is. Drawn again, each
/// row on the screen reads the log.
final class ForumTopicWalkScreenTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed

    /// The screen hears a change of its log that changed none of its rows (none deleted, put in or changed): no reload
    /// or reconfiguration of its table, no cell drawn again, no log put on the screen. A change of a row still goes on.
    func testAChangeOfTheLogThatChangedNoRowLeavesTheTableAsItIs() throws {
        let bed = try makeBed("no-row")
        try bed.fill(40)
        let open = try OpenGroupScreen(of: bed)
        defer {
            open.close()
        }
        open.settle(0.8)
        let screen = open.screen
        let applied = screen.logApplications
        try open.count()
        screen.handleMessagesChange(.update(screen.messages, deletions: [], insertions: [], modifications: []))
        open.settle(0.2)
        XCTAssertEqual(open.touches, [], "the table")
        XCTAssertEqual(open.cells, 0, "cells drawn again")
        XCTAssertEqual(screen.logApplications, applied, "the log put on the screen")
        screen.handleMessagesChange(.update(screen.messages, deletions: [], insertions: [], modifications: [0]))
        open.settle(0.2)
        XCTAssertEqual(screen.logApplications, applied + 1, "a change of a row goes on the screen")
        XCTAssertFalse(open.touches.isEmpty, "a change of a row")
    }

    /// The screen of a group of 12 000 rows, open as the walk of its rows goes, once the row that labels the group went
    /// on it: no reload or reconfiguration of its table, no cell drawn again, no log put on the screen.
    func testTheWalkOfTheRowsOfAGroupLeavesItsScreenAsItIs() throws {
        let bed = try makeBed("walk-screen")
        try bed.fill(12_000)
        let open = try OpenGroupScreen(of: bed)
        defer {
            open.close()
        }
        open.settle(0.8)
        let screen = open.screen
        let applied = screen.logApplications
        try bed.store(bed.text(Bed.amina, Bed.afterFill(12_000), Bed.topic(Bed.lessons, "Who comes?")))
        XCTAssertTrue(open.settle(until: 5) { screen.logApplications > applied }, "the row that labels the group")
        open.settle(0.6)
        XCTAssertNotNil(bed.walkValue, "the walk of the rows before it waits")
        let before = screen.logApplications
        try open.count()
        let opened = try XCTUnwrap(try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: bed.profileURL, encryptionKey: nil))
        XCTAssertTrue(try bed.waitForTheWalk(timeout: 20), "the walk ends")
        withExtendedLifetime(opened) {}
        open.settle(0.3)
        XCTAssertEqual(open.touches, [], "the table")
        XCTAssertEqual(open.cells, 0, "cells drawn again")
        XCTAssertEqual(screen.logApplications, before, "the log put on the screen")
        XCTAssertEqual(try bed.rowsWithoutTimes(), 0, "the walk went on as the screen stood")
    }
}

/// KHANDAQ (GRP-16, task 48), measured: a group of 120 000 rows in an encrypted profile, its screen open, labelled by a
/// member's text through the realm manager, which walks the rows stored before the label in the background while a row
/// of another group is stored on the main thread every 100 ms. Printed ("GRP16 ios walk 120k"): the write that labels
/// the group on the main thread (the caller's wait); the walk's seconds, rows and longest write; the longest write of a
/// row of the other group; the CPU of the main thread and of the process over the walk; the highest footprint; the
/// versions of the file and its size before the walk, at most during it and after it, against the size of a compacted
/// copy before and after; what the screen's table was asked to do as the walk went. The lines "GRP16 walk sample" bound
/// the walk for a sampler of the process outside it. It runs only when asked (TEST_RUNNER_KQ_WALK_COST=1), as
/// ChatLogLayoutTimeTests does: its limits of time mean something only on a machine that runs nothing else meanwhile.
final class ForumTopicWalkCostTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed

    func testWhatTheWalkOfAGroupOf120000RowsCostsWithItsScreenOpen() throws {
        guard ProcessInfo.processInfo.environment["KQ_WALK_COST"] == "1" else {
            throw XCTSkip("measured only when asked")
        }
        XCTAssertTrue(Thread.isMainThread)
        let rows = 120_000
        let bed = try makeBed("walk-120k", key: Data((0..<64).map { _ in UInt8.random(in: 0...255) }))
        let other = try bed.otherChat()
        let filled = CACurrentMediaTime()
        try bed.fill(rows)
        let fillSeconds = CACurrentMediaTime() - filled
        let open = try OpenGroupScreen(of: bed)
        defer {
            open.close()
        }
        open.settle(1.0)
        let screen = open.screen
        let compactedBefore = try Self.compactedSize(of: bed)
        let fileBefore = T48Probe.fileSize(bed.profileURL)
        let versionsBefore = T48Probe.versions(of: bed.realm) ?? 0

        let sampled = CACurrentMediaTime()
        print("GRP16 walk sample pid=\(getpid()) begin")
        open.settle(1.5)
        places.resetQueries()
        let applied = screen.logApplications
        let peak = T48PeakFootprint()
        let mainBefore = Self.threadSeconds()
        let processBefore = Self.processSeconds()
        let labelled = CACurrentMediaTime()
        let row = bed.realmManager.addGroupMessage(withText: Bed.topic(Bed.lessons, "Who comes?"), type: .normal,
                                                   chat: bed.chat, peerId: 7, peerName: "Amina", messageId: 11,
                                                   authorKeyHex: Bed.amina.lowercased())
        let callerMs = (CACurrentMediaTime() - labelled) * 1000
        XCTAssertEqual(row.forumTopic, Bed.lessons)
        var versionsMost = versionsBefore
        var fileMost = fileBefore
        var otherMsMost = 0.0
        var others = 0
        var nextOther = CACurrentMediaTime()
        var arrived: CFTimeInterval?
        var counting = false
        var applications = 0
        let ended = try bed.waitForTheWalk(timeout: 240) {
            versionsMost = max(versionsMost, T48Probe.versions(of: bed.realm) ?? 0)
            fileMost = max(fileMost, T48Probe.fileSize(bed.profileURL))
            // What the screen's table is asked to do is counted from 0.6 s after the row that labels the group went on
            // it: the reload it took and the cells it drew are done by then (ForumTopicWalkScreenTests).
            if arrived == nil && screen.logApplications > applied {
                arrived = CACurrentMediaTime()
            }
            if !counting, let at = arrived, CACurrentMediaTime() >= at + 0.6 {
                try open.count()
                applications = screen.logApplications
                counting = true
            }
            let now = CACurrentMediaTime()
            guard now >= nextOther else {
                return
            }
            _ = bed.realmManager.addGroupMessage(withText: "Meanwhile \(others)", type: .normal, chat: other, peerId: 8,
                                                 peerName: "Omar", messageId: OCTToxMessageId(1_000 + others),
                                                 authorKeyHex: Bed.omar.lowercased())
            otherMsMost = max(otherMsMost, (CACurrentMediaTime() - now) * 1000)
            others += 1
            nextOther = now + 0.1
        }
        let walkSeconds = CACurrentMediaTime() - labelled
        let mainSeconds = Self.threadSeconds() - mainBefore
        let processSeconds = Self.processSeconds() - processBefore
        let footprintMost = peak.stop()
        let touches = open.touches
        let cells = open.cells
        let logs = screen.logApplications - applications
        // The sampler's window, 40 s from its line, ends before the rest is measured.
        while CACurrentMediaTime() < sampled + 41 {
            open.settle(0.1)
        }
        print("GRP16 walk sample end")
        let versionsAfter = T48Probe.versions(of: bed.realm) ?? 0
        let fileAfter = T48Probe.fileSize(bed.profileURL)
        let compactedAfter = try Self.compactedSize(of: bed)

        XCTAssertTrue(ended, "the walk ends")
        XCTAssertTrue(counting, "the row that labels the group went on the screen, and the walk went on after it")
        XCTAssertEqual(try bed.dated(), UInt(rows * 2 + 1))
        XCTAssertLessThan(callerMs, 1_000, "the write that labels the group")
        XCTAssertLessThan(otherMsMost, 1_000, "a row of another group as the walk goes")
        XCTAssertLessThanOrEqual(versionsMost, 10, "the versions of the file")
        XCTAssertLessThanOrEqual(places.walkPasses, 13, "the passes through the rows of the group, one to 10 000 rows")
        let grown = Int64(fileAfter) - Int64(fileBefore)
        let held = Int64(compactedAfter) - Int64(compactedBefore)
        XCTAssertLessThanOrEqual(grown, 2 * held + 16 * 1_048_576, "the file grew by \(grown), what it holds by \(held)")
        XCTAssertEqual(touches, [], "the screen's table as the walk went")
        XCTAssertEqual(cells, 0, "cells drawn again as the walk went")
        XCTAssertEqual(logs, 0, "the log put on the screen as the walk went")
        print("GRP16 ios walk 120k: rows=\(rows) fill_s=\(Self.format(fillSeconds)) caller_ms=\(Self.format(callerMs))"
              + " walk_s=\(Self.format(walkSeconds)) rows_walked=\(places.rowsWalked)"
              + " most_rows_in_a_write=\(places.mostRowsWalkedInOneWrite) walk_passes=\(places.walkPasses)"
              + " longest_walk_write_ms=\(Self.format(places.longestWalkWrite * 1000))"
              + " other_rows=\(others) longest_other_row_ms=\(Self.format(otherMsMost))"
              + " main_cpu_s=\(Self.format(mainSeconds)) process_cpu_s=\(Self.format(processSeconds))"
              + " peak_footprint_mb=\(Self.megabytes(footprintMost))"
              + " versions=\(versionsBefore)/\(versionsMost)/\(versionsAfter)"
              + " file_mb=\(Self.megabytes(fileBefore))/\(Self.megabytes(fileMost))/\(Self.megabytes(fileAfter))"
              + " compacted_mb=\(Self.megabytes(compactedBefore))->\(Self.megabytes(compactedAfter))"
              + " counted_from_s=\(Self.format((arrived ?? labelled) + 0.6 - labelled))"
              + " screen_touches=\(touches.count) screen_cells=\(cells) screen_logs=\(logs)")
    }

    /// The size of a copy of the profile Realm writes compacted: what its file holds.
    private static func compactedSize(of bed: ForumTopicBed) throws -> UInt64 {
        let copy = bed.directory.appendingPathComponent("compacted-copy.realm")
        try? FileManager.default.removeItem(at: copy)
        defer {
            try? FileManager.default.removeItem(at: copy)
        }
        try bed.realm.writeCopy(to: copy, encryptionKey: bed.key)
        return T48Probe.fileSize(copy)
    }

    /// The CPU the calling thread used so far, user and system, in seconds (thread_info): the main thread's here.
    private static func threadSeconds() -> Double {
        var info = thread_basic_info()
        var count = mach_msg_type_number_t(MemoryLayout<thread_basic_info>.size / MemoryLayout<natural_t>.size)
        let result = withUnsafeMutablePointer(to: &info) { pointer -> kern_return_t in
            return pointer.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                return thread_info(pthread_mach_thread_np(pthread_self()), thread_flavor_t(THREAD_BASIC_INFO), $0, &count)
            }
        }
        guard result == KERN_SUCCESS else {
            return 0
        }
        return Double(info.user_time.seconds) + Double(info.user_time.microseconds) / 1_000_000
            + Double(info.system_time.seconds) + Double(info.system_time.microseconds) / 1_000_000
    }

    /// The CPU the process used so far, user and system, in seconds (getrusage).
    private static func processSeconds() -> Double {
        var usage = rusage()
        guard getrusage(RUSAGE_SELF, &usage) == 0 else {
            return 0
        }
        return Double(usage.ru_utime.tv_sec) + Double(usage.ru_utime.tv_usec) / 1_000_000
            + Double(usage.ru_stime.tv_sec) + Double(usage.ru_stime.tv_usec) / 1_000_000
    }

    private static func format(_ value: Double) -> String {
        return String(format: "%.2f", value)
    }

    private static func megabytes(_ bytes: UInt64) -> String {
        return String(format: "%.1f", Double(bytes) / 1_048_576)
    }
}

/// KHANDAQ (GRP-16, task 48): the log of a group's screen (ChatGroupController.makeMessagesResults) holds the rows, in
/// the order, it held when its query named the chat by == and read the payload of every row through its text: in a
/// group ChatListContent.namesByLike names by LIKE and in one it names by ==, with the notices hidden and shown, with
/// nobody hidden and with a member hidden. Its rows: texts, files and a call (no text), private messages of a member,
/// of ours and from the history, notices with the payload of a timer, of another kind, an empty one and none, a notice
/// with no text, a text with the payload of a timer, and rows before their end and past it.
final class GroupLogQueryTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed
    private static let large = 1_200

    private var showedNotices = false
    private var savedKeys: (() -> [String])?
    private var savedShownAgainAt: ((String) -> TimeInterval?)?
    private var savedShownAgain: (() -> [String: TimeInterval])?

    override func setUpWithError() throws {
        try super.setUpWithError()
        showedNotices = UserDefaultsManager().groupShowSystemMessages
        savedKeys = AirHiddenMembers.keys
        savedShownAgainAt = AirHiddenMembers.shownAgainAt
        savedShownAgain = AirHiddenMembers.shownAgain
        AirHiddenMembers.shownAgainAt = { _ in nil }
        AirHiddenMembers.shownAgain = { [:] }
    }

    override func tearDown() {
        UserDefaultsManager().groupShowSystemMessages = showedNotices
        if let keys = savedKeys, let shownAgainAt = savedShownAgainAt, let shownAgain = savedShownAgain {
            AirHiddenMembers.keys = keys
            AirHiddenMembers.shownAgainAt = shownAgainAt
            AirHiddenMembers.shownAgain = shownAgain
        }
        super.tearDown()
    }

    func testTheLogOfAGroupsScreenHoldsTheRowsItHeldWhicheverWayItsChatIsNamed() throws {
        let bed = try makeBed("log-query")
        let small = try bed.otherChat()
        try bed.fill(Self.large)
        try addRowsOfEveryKind(to: bed.chat, in: bed)
        try addRowsOfEveryKind(to: small, in: bed)
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        XCTAssertTrue(ChatListContent.namesByLike(bed.chat.uniqueIdentifier, submanagerObjects: objects),
                      "the large group, by LIKE")
        XCTAssertFalse(ChatListContent.namesByLike(small.uniqueIdentifier, submanagerObjects: objects),
                       "the small group, by ==")

        // Of the 17 rows of every kind, by who is hidden and whether the notices show: 11 with nobody hidden and the
        // notices hidden, and the 4 notices but the timer's besides with them shown; with Amina hidden, without her
        // text, her file, her private message and the one from the history.
        let expected: [Bool: [Bool: Int]] = [false: [false: 11, true: 15], true: [false: 7, true: 11]]
        for hidden in [[String](), [Bed.amina]] {
            AirHiddenMembers.keys = { hidden }
            for shown in [false, true] {
                UserDefaultsManager().groupShowSystemMessages = shown
                for chat in [bed.chat, small] {
                    let isLarge = chat.uniqueIdentifier == bed.chat.uniqueIdentifier
                    let at = "\(isLarge ? "the large group" : "the small group"), "
                        + "the notices \(shown ? "shown" : "hidden"), \(hidden.isEmpty ? "nobody" : "Amina") hidden"
                    let open = try OpenGroupScreen(of: bed, chat: chat)
                    let held = Self.ids(of: open.screen.messages)
                    open.close()
                    XCTAssertEqual(held, Self.ids(of: Self.logAsItWas(of: chat, noticesShown: shown, hidden: hidden,
                                                                       objects: objects)), at)
                    XCTAssertEqual(held.count, (isLarge ? Self.large : 0) + (expected[!hidden.isEmpty]?[shown] ?? -1),
                                   at)
                }
            }
        }
    }

    /// The screen asks Realm for its log by the chat named as namesByLike says, and reads the payload of a notice
    /// alone.
    func testTheScreenNamesItsChatAsItsUnreadCountDoesAndReadsThePayloadOfANoticeAlone() throws {
        let source = try String(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent()
            .deletingLastPathComponent().appendingPathComponent("Antidote/ChatGroupController.swift"), encoding: .utf8)
        let start = try XCTUnwrap(source.range(of: "static func makeMessagesResults(for chat: OCTChat,"))
        let end = try XCTUnwrap(source.range(of: "\n    }\n", range: start.upperBound..<source.endIndex))
        let body = String(source[start.upperBound..<end.lowerBound])
        XCTAssertTrue(body.contains(
            "ChatListContent.namesByLike(chat.uniqueIdentifier, submanagerObjects: submanagerObjects)"))
        XCTAssertTrue(body.contains("\"chatUniqueIdentifier LIKE %@\""))
        XCTAssertTrue(body.contains(
            "groupSystemMessage == NO OR (groupSystemMessage == YES AND \\(AutoDeleteWords.lineFormat))"))
        XCTAssertFalse(body.contains("groupSystemMessage == NO OR \\(AutoDeleteWords.lineFormat)"))
    }

    // MARK: - Helpers

    /// 17 rows of `chat` after the rows of `fill`, in one write. Shown with nobody hidden and the notices hidden: 1-8,
    /// 10 (the timer's notice), 14 and 16; the notices 9, 11, 12 and 13 only with the notices shown; 15 and 17, past
    /// their end, never. Amina's, gone with her hidden: 1 and 3 by their keys, 6 (her private message, live) and 8 (one
    /// the history brought) by the member they name; 7, ours to her, stays.
    private func addRowsOfEveryKind(to chat: OCTChat, in bed: ForumTopicBed) throws {
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let callClass = try GroupTestBed.appClass("OCTMessageCall", as: OCTMessageCall.Type.self)
        // As OCTAutoDeleteBook writes the line of our timer.
        let timer = "{\"autoDelete\":\"ourSet\",\"period\":86400}"
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        var ms = Bed.afterFill(Self.large)
        func next() -> Int64 {
            ms += 1_000
            return ms
        }
        func notice(_ words: String, payload: String?) throws -> OCTMessageAbstract {
            let row = try bed.line(next(), words)
            row.messageText?.groupSystemPayload = payload
            return row
        }
        func privately(_ row: OCTMessageAbstract, peerId: Int32, history: Bool) -> OCTMessageAbstract {
            row.messageText?.groupSenderPubkey = nil
            row.groupSenderPeerId = peerId
            row.groupHistorySync = history
            row.groupPrivateMessage = true
            row.groupPrivatePeerPubkey = Bed.amina
            return row
        }
        let call = messageClass.init()
        call.dateInterval = Double(next()) / 1000
        call.sortTimestamp = call.dateInterval
        let held = callClass.init()
        held.callDuration = 42
        held.callEvent = .answered
        call.messageCall = held
        let bare = messageClass.init()
        bare.groupSystemMessage = true
        bare.dateInterval = Double(next()) / 1000
        bare.sortTimestamp = bare.dateInterval
        let timerText = try bed.text(Bed.omar, next(), "Not a notice")
        timerText.messageText?.groupSystemPayload = timer
        let ended = try bed.text(Bed.omar, next(), "Gone")
        ended.autoDeleteExpires = nowMs - 60_000
        let ending = try bed.text(Bed.omar, next(), "Going")
        ending.autoDeleteExpires = nowMs + 3_600_000
        let endedTimer = try notice("Disappearing messages: 1 day", payload: timer)
        endedTimer.autoDeleteExpires = nowMs - 60_000
        let rows: [OCTMessageAbstract] = try [
            bed.text(Bed.amina, next(), "Salam"),
            bed.text(Bed.omar, next(), "Wa alaykum"),
            bed.file(Bed.amina, next(), String(repeating: "A1", count: 32), "amina.jpg"),
            bed.file(Bed.omar, next(), String(repeating: "B2", count: 32), "omar.jpg"),
            call,
            privately(bed.text(Bed.amina, next(), "Only to you"), peerId: 7, history: false),
            privately(bed.text(Bed.omar, next(), "Between us"), peerId: 0, history: false),
            privately(bed.text(Bed.amina, next(), "From before"), peerId: 0, history: true),
            notice("Amina joined the group", payload: nil),
            notice("Disappearing messages: 1 day", payload: timer),
            notice("Omar changed the photo of the group", payload: "{\"photo\":{\"size\":1}}"),
            notice("Omar left", payload: ""),
            bare,
            timerText,
            ended,
            ending,
            endedTimer,
        ]
        XCTAssertEqual(rows.count, 17)
        let realm = bed.realm
        realm.beginWriteTransaction()
        for row in rows {
            row.chatUniqueIdentifier = chat.uniqueIdentifier
            realm.add(row)
        }
        try realm.commitWriteTransaction()
    }

    /// The log of `chat` as the screen asked Realm for it before task 48 named a large group by LIKE: the chat by ==,
    /// the payload of every row read through its text.
    private static func logAsItWas(of chat: OCTChat, noticesShown: Bool, hidden: [String],
                                   objects: OCTSubmanagerObjectsMock) -> Results<OCTMessageAbstract> {
        let format = noticesShown
            ? "chatUniqueIdentifier == %@"
            : "chatUniqueIdentifier == %@ AND (groupSystemMessage == NO OR \(AutoDeleteWords.lineFormat))"
        let named = NSPredicate(format: format, chat.uniqueIdentifier)
        let predicate = AutoDeleteSweeper.shown(AirHiddenMembers.shown(named, keys: hidden))
        return objects.messages(predicate: predicate)
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
    }

    private static func ids(of results: Results<OCTMessageAbstract>) -> [String] {
        return (0..<results.count).map { results[$0].uniqueIdentifier }
    }
}

/// The screen of a group of a bed (its group when no chat is given), open in a window of the app's scene on mocks of
/// the managers, as the app shows a group (ChatManagersGoneTests); and what its table was asked to do since `count()`.
private final class OpenGroupScreen {
    let screen: ChatGroupController
    private var kept: [AnyObject]
    private var window: UIWindow?
    private var tableClass: AnyClass?

    init(of bed: ForumTopicBed, chat: OCTChat? = nil) throws {
        let realm: RLMRealm = bed.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuietWalkedGroupScreen()
        screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(), chat: chat ?? bed.chat,
                                     submanagerGroups: groups, submanagerObjects: objects, submanagerFriends: friends,
                                     submanagerChats: chats, submanagerUser: user, delegate: delegate)
        kept = [groups, objects, friends, chats, user, delegate]
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
    }

    /// The main loop runs for `seconds`: the screen appears, and hears from its log.
    func settle(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date(timeIntervalSinceNow: seconds))
    }

    /// The main loop runs until `condition` holds, `seconds` at the most: whether it held.
    func settle(until seconds: TimeInterval, _ condition: () -> Bool) -> Bool {
        let end = Date(timeIntervalSinceNow: seconds)
        while !condition() && Date() < end {
            settle(0.01)
        }
        return condition()
    }

    /// What the table is asked to do is counted from now on: its class is TouchCountedTable until `close()`.
    func count() throws {
        let table = try XCTUnwrap(screen.tableView)
        if tableClass == nil {
            let own: AnyClass = try XCTUnwrap(object_getClass(table))
            // A class of its own, as KVO gives one, would go: the table is counted only as UIKit made it.
            guard own === UITableView.self else {
                XCTFail("the table of the screen is a \(own)")
                return
            }
            tableClass = own
            object_setClass(table, TouchCountedTable.self)
        }
        TouchCountedTable.touches = []
        TouchCountedTable.cells = 0
    }

    var touches: [String] {
        return TouchCountedTable.touches
    }

    var cells: Int {
        return TouchCountedTable.cells
    }

    /// The table is UIKit's again, and the screen leaves its window, as the app closes it.
    func close() {
        if let table = screen.tableView, let own = tableClass {
            object_setClass(table, own)
        }
        tableClass = nil
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        kept = []
    }
}

/// The class of a table while it is counted (OpenGroupScreen.count): each reload, reconfiguration and change of its
/// rows, and each cell it is asked for. It has no field of its own, as a class put on a live table may not.
private final class TouchCountedTable: UITableView {
    static var touches: [String] = []
    static var cells = 0

    override func reloadData() {
        TouchCountedTable.touches.append("reloadData")
        super.reloadData()
    }

    override func reloadRows(at indexPaths: [IndexPath], with animation: UITableViewRowAnimation) {
        TouchCountedTable.touches.append("reloadRows")
        super.reloadRows(at: indexPaths, with: animation)
    }

    @available(iOS 15.0, *)
    override func reconfigureRows(at indexPaths: [IndexPath]) {
        TouchCountedTable.touches.append("reconfigureRows")
        super.reconfigureRows(at: indexPaths)
    }

    override func reloadSections(_ sections: IndexSet, with animation: UITableViewRowAnimation) {
        TouchCountedTable.touches.append("reloadSections")
        super.reloadSections(sections, with: animation)
    }

    override func insertRows(at indexPaths: [IndexPath], with animation: UITableViewRowAnimation) {
        TouchCountedTable.touches.append("insertRows")
        super.insertRows(at: indexPaths, with: animation)
    }

    override func deleteRows(at indexPaths: [IndexPath], with animation: UITableViewRowAnimation) {
        TouchCountedTable.touches.append("deleteRows")
        super.deleteRows(at: indexPaths, with: animation)
    }

    override func moveRow(at indexPath: IndexPath, to newIndexPath: IndexPath) {
        TouchCountedTable.touches.append("moveRow")
        super.moveRow(at: indexPath, to: newIndexPath)
    }

    override func performBatchUpdates(_ updates: (() -> Void)?, completion: ((Bool) -> Void)? = nil) {
        TouchCountedTable.touches.append("performBatchUpdates")
        super.performBatchUpdates(updates, completion: completion)
    }

    override func dequeueReusableCell(withIdentifier identifier: String, for indexPath: IndexPath) -> UITableViewCell {
        TouchCountedTable.cells += 1
        return super.dequeueReusableCell(withIdentifier: identifier, for: indexPath)
    }

    override func dequeueReusableCell(withIdentifier identifier: String) -> UITableViewCell? {
        TouchCountedTable.cells += 1
        return super.dequeueReusableCell(withIdentifier: identifier)
    }
}

private final class QuietWalkedGroupScreen: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
