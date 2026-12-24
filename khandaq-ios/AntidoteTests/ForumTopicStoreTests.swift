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
    /// on the large group keeps the times of its rows once; a text of it then reads its latest rows and a reply the times
    /// near its message as well; a reply of the other group reads nothing. The seconds and the file are printed.
    func testWhatThePlacesCostOnALargeProfile() throws {
        let bed = try makeBed("large")
        let other = try bed.otherChat()
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let textClass = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self)
        // Rows of before, written straight: a text of Omar's every 10 s.
        func fill(_ chat: OCTChat, count: Int) throws {
            let realm = bed.realm
            var index = 0
            while index < count {
                try autoreleasepool {
                    realm.beginWriteTransaction()
                    let end = min(count, index + 5_000)
                    while index < end {
                        let text = textClass.init()
                        text.text = "Row \(index)"
                        text.groupSenderPubkey = Bed.omar
                        let row = messageClass.init()
                        row.chatUniqueIdentifier = chat.uniqueIdentifier
                        row.groupSenderPeerId = 8
                        row.dateInterval = Double(Bed.t + Int64(index) * 10_000) / 1000
                        row.sortTimestamp = row.dateInterval
                        row.tssent = row.dateInterval
                        row.messageText = text
                        realm.add(row)
                        index += 1
                    }
                    try realm.commitWriteTransaction()
                }
            }
        }
        try fill(bed.chat, count: 30_000)
        try fill(other, count: 10_000)
        let sizeBefore = Self.megabytes(bed.profileURL)
        let after = Bed.t + 300_000_000

        let labelled = CACurrentMediaTime()
        try bed.store(bed.text(Bed.amina, after, Bed.topic(Bed.lessons, "Who comes?")))
        let labelSeconds = CACurrentMediaTime() - labelled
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
              + " text_ms=\(String(format: "%.2f", textMs)) reply_ms=\(String(format: "%.2f", replyMs))"
              + " plain_reply_ms=\(String(format: "%.2f", plainMs))"
              + " file_mb=\(String(format: "%.1f", sizeBefore))->\(String(format: "%.1f", Self.megabytes(bed.profileURL)))")
    }

    private static func megabytes(_ url: URL) -> Double {
        guard let attributes = try? FileManager.default.attributesOfItem(atPath: url.path),
              let size = attributes[.size] as? NSNumber else {
            return 0
        }
        return size.doubleValue / 1_048_576
    }
}
