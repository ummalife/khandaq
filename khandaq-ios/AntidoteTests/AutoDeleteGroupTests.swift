// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 31, docs/AUTO-DELETE.md sections 2.2, 5.2, 6 and 8): auto-delete in a group on iOS, through objcTox's book
 (OCTAutoDeleteBook) on a Realm of the test's own: our own timer and its line on this device alone, the default for a
 group that begins here, the end of a message of ours (02 68) as the contract's packets are built, a member's end first
 hand and one a server relays (only the member whose serve stored that row, within a minute: version 2.1), an end that
 comes before its message, a message of history that came after its end, the
 ends sent again to a member who joins, the rows a serve leaves out, and the sweep of a group's rows through the delete of
 the group. Khandaq Community has none of it. KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the rows of a caption that
 came in the fields of a BEGIN end with their file.
 */
final class AutoDeleteGroupTests: XCTestCase {
    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var book: OCTAutoDeleteBook?
    private var chat: OCTChat?
    private var sent: [(peer: String?, hex: String)] = []
    private var clock: Int64 = Int64(Date().timeIntervalSince1970) * 1000

    private let ourKey = String(repeating: "A", count: 64)
    private let aminaKey = String(repeating: "B", count: 64)
    private let yusufKey = String(repeating: "C", count: 64)
    private let zaidKey = String(repeating: "E", count: 64)
    private let groupId = String(repeating: "D", count: 64)
    private let communityId = "CFF1995F235303B88C4EF1CE903DCEDC77CEAC82DD1323DAB2CACD2EF840646F"

    override func setUp() {
        super.setUp()
        do {
            try makeGroup()
        }
        catch {
            XCTFail("no group: \(error)")
        }
    }

    override func tearDown() {
        book = nil
        chat = nil
        realmManager = nil
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    // MARK: - Our own timer (section 5.2)

    func testOurOwnTimerIsKeptAndSaidOnThisDeviceAlone() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        XCTAssertEqual(book.ownPeriod(in: chat), 0)
        XCTAssertEqual(book.setOwn(period: kOCTAutoDeleteDay, in: chat, byDefault: false), kOCTAutoDeleteLineOwnSet)
        XCTAssertEqual(book.ownPeriod(in: chat), kOCTAutoDeleteDay)
        XCTAssertNil(book.setOwn(period: kOCTAutoDeleteDay, in: chat, byDefault: false), "the same period changes nothing")
        XCTAssertEqual(book.setOwn(period: 0, in: chat, byDefault: false), kOCTAutoDeleteLineOwnOff)
        XCTAssertEqual(try lines(), ["ownSet 86400", "ownOff 0"])
        XCTAssertTrue(sent.isEmpty, "nothing goes to the group for our own timer")
    }

    func testTheDefaultBeginsAGroupMadeOrJoinedHereOnce() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        book.beginGroupWithDefault(in: chat)
        XCTAssertEqual(book.ownPeriod(in: chat), 0, "the default is off")
        book.defaultPeriod = kOCTAutoDeleteWeek
        book.beginGroupWithDefault(in: chat)
        XCTAssertEqual(book.ownPeriod(in: chat), kOCTAutoDeleteWeek)
        XCTAssertEqual(try lines(), ["ownDefault 604800"])
        _ = book.setOwn(period: 0, in: chat, byDefault: false)
        book.beginGroupWithDefault(in: chat)
        XCTAssertEqual(book.ownPeriod(in: chat), 0, "a group that holds a timer of its own keeps it")
    }

    func testKhandaqCommunityHasNone() throws {
        let book = try XCTUnwrap(self.book)
        let realmManager = try XCTUnwrap(self.realmManager)
        let community = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 7, chatIdHex: communityId,
                                                                        groupName: "Khandaq Community", privacyState: .public))
        XCTAssertNil(book.groupKey(of: community))
        XCTAssertNil(book.setOwn(period: kOCTAutoDeleteDay, in: community, byDefault: false))
        let row = try theirs("Salam", messageId: 9, author: aminaKey, in: community)
        book.takeGroupEndPacket(try endPacket(text: 9, author: aminaKey, sent: clock / 1000, period: kOCTAutoDeleteHour),
                                in: community, senderKey: aminaKey, privately: false)
        XCTAssertEqual(row.autoDeleteExpires, 0, "an end for Khandaq Community is dropped")
    }

    // MARK: - Ours (section 6, rule 2)

    func testOurMessageKeepsItsEndAndItsPacketIsTheContracts() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        let before = try ours("No timer", messageId: 1)
        book.markOurGroupMessage(before, in: chat)
        XCTAssertEqual(before.autoDeleteExpires, 0)
        XCTAssertNil(book.groupEndPacket(ofMessage: before, in: chat))

        _ = book.setOwn(period: 6 * kOCTAutoDeleteHour, in: chat, byDefault: false)
        let message = try ours("Salam", messageId: 0x1A2B3C4D)
        book.markOurGroupMessage(message, in: chat)
        let sentSeconds = Int64(floor(message.dateInterval))
        XCTAssertEqual(message.autoDeleteExpires, (sentSeconds + 6 * kOCTAutoDeleteHour) * 1000)
        XCTAssertEqual(message.autoDeleteSource, OCTAutoDeleteSource.author.rawValue)
        let packet = try XCTUnwrap(book.groupEndPacket(ofMessage: message, in: chat))
        let expected = try XCTUnwrap(OCTAutoDelete.groupEndPacket(kind: .text, anchor: OCTAutoDelete.textAnchor(groupMessageId: 0x1A2B3C4D),
                                                                  author: try XCTUnwrap(OCTAutoDelete.anchor(hex: ourKey)),
                                                                  sentSeconds: sentSeconds, period: 6 * kOCTAutoDeleteHour))
        XCTAssertEqual(OCTAutoDelete.hex(packet), OCTAutoDelete.hex(expected))
        XCTAssertNotNil(OCTAutoDelete.readGroupEnd(packet), "its readers take it")
        XCTAssertEqual(before.autoDeleteExpires, 0, "messages sent before stay")
    }

    // MARK: - A member's end (section 6, rules 1, 3 and 4)

    func testTheAuthorsEndIsFinalAndARelayedOneStandsUntilItComes() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        let row = try theirs("Hello", messageId: 5, author: aminaKey)
        let sentSeconds = Int64(floor(row.dateInterval)) - 10
        let relayed = try endPacket(text: 5, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteWeek)

        // Yusuf's serve stored the row (version 2.1).
        book.noteServedRow(in: chat, authorKey: aminaKey, kind: .text, anchorHex: anchor(5), serverKey: yusufKey)
        book.takeGroupEndPacket(relayed, in: chat, senderKey: yusufKey, privately: false)
        XCTAssertEqual(row.autoDeleteExpires, 0, "a relayed end comes only to us alone")
        book.takeGroupEndPacket(relayed, in: chat, senderKey: yusufKey, privately: true)
        XCTAssertEqual(row.autoDeleteExpires, (sentSeconds + kOCTAutoDeleteWeek) * 1000)
        XCTAssertEqual(row.autoDeleteSource, OCTAutoDeleteSource.relayed.rawValue)

        book.takeGroupEndPacket(try endPacket(text: 5, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteDay),
                                in: chat, senderKey: aminaKey, privately: false)
        XCTAssertEqual(row.autoDeleteExpires, (sentSeconds + kOCTAutoDeleteDay) * 1000, "the author's own replaces it")
        XCTAssertEqual(row.autoDeleteSource, OCTAutoDeleteSource.author.rawValue)

        book.takeGroupEndPacket(try endPacket(text: 5, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteHour),
                                in: chat, senderKey: aminaKey, privately: false)
        XCTAssertEqual(row.autoDeleteExpires, (sentSeconds + kOCTAutoDeleteDay) * 1000, "and is final")
    }

    func testAnEndOfAnotherAuthorOrOfOursIsDropped() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        let row = try theirs("Hello", messageId: 5, author: aminaKey)
        let sentSeconds = Int64(floor(row.dateInterval))
        // Yusuf says it is his own message: it is Amina's row, and his end names no row of his here: it waits.
        book.takeGroupEndPacket(try endPacket(text: 5, author: yusufKey, sent: sentSeconds, period: kOCTAutoDeleteHour),
                                in: chat, senderKey: yusufKey, privately: false)
        XCTAssertEqual(row.autoDeleteExpires, 0)
        let mine = try ours("Mine", messageId: 6)
        book.takeGroupEndPacket(try endPacket(text: 6, author: ourKey, sent: sentSeconds, period: kOCTAutoDeleteHour),
                                in: chat, senderKey: ourKey, privately: false)
        XCTAssertEqual(mine.autoDeleteExpires, 0, "an end that names a message of ours is dropped")
    }

    func testAnEndBeforeItsMessageWaitsForIt() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        let sentSeconds = clock / 1000 - 5
        book.takeGroupEndPacket(try endPacket(text: 11, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteDay),
                                in: chat, senderKey: aminaKey, privately: false)
        XCTAssertFalse(book.refusesGroupMessage(in: chat, authorKey: aminaKey, kind: .text,
                                                anchorHex: OCTAutoDelete.hex(OCTAutoDelete.textAnchor(groupMessageId: 11))))
        let row = try theirs("Later", messageId: 11, author: aminaKey)
        book.judgeGroupMessage(row, in: chat, authorKey: aminaKey)
        XCTAssertEqual(row.autoDeleteExpires, (sentSeconds + kOCTAutoDeleteDay) * 1000)

        // One that waits longer than 10 minutes is forgotten.
        book.takeGroupEndPacket(try endPacket(text: 12, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteDay),
                                in: chat, senderKey: aminaKey, privately: false)
        clock += kOCTAutoDeleteGroupPendingMs + 1
        let late = try theirs("Much later", messageId: 12, author: aminaKey)
        book.judgeGroupMessage(late, in: chat, authorKey: aminaKey)
        XCTAssertEqual(late.autoDeleteExpires, 0)
    }

    func testAMessageThatCameAfterItsEndIsRefused() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        let sentSeconds = clock / 1000 - kOCTAutoDeleteHour - 60
        book.takeGroupEndPacket(try endPacket(text: 21, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteHour),
                                in: chat, senderKey: yusufKey, privately: true)
        let anchor = self.anchor(21)
        // The row Yusuf's serve brings right after its end.
        book.noteServedRow(in: chat, authorKey: aminaKey, kind: .text, anchorHex: anchor, serverKey: yusufKey)
        XCTAssertTrue(book.refusesGroupMessage(in: chat, authorKey: aminaKey, kind: .text, anchorHex: anchor))
        XCTAssertFalse(book.refusesGroupMessage(in: chat, authorKey: aminaKey, kind: .text, anchorHex: anchor),
                       "its end is let go with it")
    }

    /// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the rows of a caption that came in the fields of the BEGIN of a
    /// member's file, written as objcTox writes them right after the row of the file, end with it: the author's end of
    /// the file is theirs.
    func testTheRowsOfTheCaptionOfABeginEndWithTheirFile() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        let realmManager = try XCTUnwrap(self.realmManager)
        let fileId = String(repeating: "5C", count: 32)
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "IMG_2041.jpg"
        file.fileType = .waitingConfirmation
        file.groupMsgIdHashHex = fileId
        file.groupSenderPubkey = zaidKey
        let row = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        row.chatUniqueIdentifier = chat.uniqueIdentifier
        row.dateInterval = Date().timeIntervalSince1970
        row.sortTimestamp = row.dateInterval
        row.groupSenderPeerId = 9
        row.messageFile = file
        realmManager.add(row)
        let written = realmManager.addBeginCaption(texts: ["The sea this morning", "Look"], ofFileRow: row, in: chat,
                                                   tailSha256: Data(repeating: 0x5A, count: 32), authorKeyHex: zaidKey,
                                                   relayerKeyHex: nil) as NSArray
        // Rows of the app's copy of the class, read as the NSArray they come in (OwnCaptionOrderTests).
        let caption = written.map { unsafeBitCast($0 as AnyObject, to: OCTMessageAbstract.self) }
        XCTAssertEqual(caption.count, 2, "the profile wrote no caption")

        let sentSeconds = Int64(floor(row.dateInterval)) - 10
        let fileAnchor = try XCTUnwrap(OCTAutoDelete.anchor(hex: fileId))
        let authorBytes = try XCTUnwrap(OCTAutoDelete.anchor(hex: zaidKey))
        let end = try XCTUnwrap(OCTAutoDelete.groupEndPacket(kind: .file, anchor: fileAnchor, author: authorBytes,
                                                              sentSeconds: sentSeconds, period: kOCTAutoDeleteDay))
        book.takeGroupEndPacket(end, in: chat, senderKey: zaidKey, privately: false)
        XCTAssertEqual(row.autoDeleteExpires, (sentSeconds + kOCTAutoDeleteDay) * 1000)
        for one in caption {
            XCTAssertEqual(one.autoDeleteExpires, row.autoDeleteExpires, "a row of the caption outlives its file")
            XCTAssertEqual(one.autoDeleteSource, row.autoDeleteSource)
            XCTAssertEqual(one.autoDeletePeriod, kOCTAutoDeleteDay)
        }
    }

    // MARK: - A relayed end (section 8, rule 1; version 2.1)

    func testARelayedEndOfAMemberWhoDidNotServeTheRowIsIgnored() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        let served = try theirs("Served by Yusuf", messageId: 31, author: aminaKey)
        book.noteServedRow(in: chat, authorKey: aminaKey, kind: .text, anchorHex: anchor(31), serverKey: yusufKey)
        let sentSeconds = Int64(floor(served.dateInterval))
        book.takeGroupEndPacket(try endPacket(text: 31, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteHour),
                                in: chat, senderKey: zaidKey, privately: true)
        XCTAssertEqual(served.autoDeleteExpires, 0, "Zaid did not serve it: his end names nothing here")

        let live = try theirs("Came live", messageId: 32, author: aminaKey)
        book.takeGroupEndPacket(try endPacket(text: 32, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteHour),
                                in: chat, senderKey: yusufKey, privately: true)
        XCTAssertEqual(live.autoDeleteExpires, 0, "no serve stored it: no relayed end names it")

        book.takeGroupEndPacket(try endPacket(text: 31, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteHour),
                                in: chat, senderKey: yusufKey, privately: true)
        XCTAssertEqual(served.autoDeleteExpires, (sentSeconds + kOCTAutoDeleteHour) * 1000, "the member who served it")
    }

    func testARelayedEndOutOfTheWindowIsIgnored() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        let row = try theirs("Served a while ago", messageId: 33, author: aminaKey)
        book.noteServedRow(in: chat, authorKey: aminaKey, kind: .text, anchorHex: anchor(33), serverKey: yusufKey)
        let sentSeconds = Int64(floor(row.dateInterval))
        clock += kOCTAutoDeleteRelayWindowMs + 1
        book.takeGroupEndPacket(try endPacket(text: 33, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteHour),
                                in: chat, senderKey: yusufKey, privately: true)
        XCTAssertEqual(row.autoDeleteExpires, 0, "61 s after its serve stored it")
        // The author's own end comes whenever.
        book.takeGroupEndPacket(try endPacket(text: 33, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteDay),
                                in: chat, senderKey: aminaKey, privately: false)
        XCTAssertEqual(row.autoDeleteExpires, (sentSeconds + kOCTAutoDeleteDay) * 1000)
    }

    func testARelayedEndThatWaitsTakesOnlyTheRowItsSenderServes() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        let sentSeconds = clock / 1000 - 5
        // Before its row, as a serve sends it: Yusuf's row takes it.
        book.takeGroupEndPacket(try endPacket(text: 41, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteDay),
                                in: chat, senderKey: yusufKey, privately: true)
        book.noteServedRow(in: chat, authorKey: aminaKey, kind: .text, anchorHex: anchor(41), serverKey: yusufKey)
        let fromYusuf = try theirs("From Yusuf's serve", messageId: 41, author: aminaKey)
        book.judgeGroupMessage(fromYusuf, in: chat, authorKey: aminaKey)
        XCTAssertEqual(fromYusuf.autoDeleteExpires, (sentSeconds + kOCTAutoDeleteDay) * 1000)
        XCTAssertEqual(fromYusuf.autoDeleteSource, OCTAutoDeleteSource.relayed.rawValue)

        // Zaid's serve brings the row Yusuf named: Yusuf's end is not for it.
        book.takeGroupEndPacket(try endPacket(text: 42, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteDay),
                                in: chat, senderKey: yusufKey, privately: true)
        book.noteServedRow(in: chat, authorKey: aminaKey, kind: .text, anchorHex: anchor(42), serverKey: zaidKey)
        let fromZaid = try theirs("From Zaid's serve", messageId: 42, author: aminaKey)
        book.judgeGroupMessage(fromZaid, in: chat, authorKey: aminaKey)
        XCTAssertEqual(fromZaid.autoDeleteExpires, 0)

        // The row comes live from its author: no relayed end is for it.
        book.takeGroupEndPacket(try endPacket(text: 43, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteDay),
                                in: chat, senderKey: yusufKey, privately: true)
        let live = try theirs("Live", messageId: 43, author: aminaKey)
        book.judgeGroupMessage(live, in: chat, authorKey: aminaKey)
        XCTAssertEqual(live.autoDeleteExpires, 0)

        // A relayed end waits a minute, not ten.
        book.takeGroupEndPacket(try endPacket(text: 44, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteDay),
                                in: chat, senderKey: yusufKey, privately: true)
        clock += kOCTAutoDeleteRelayWindowMs + 1
        book.noteServedRow(in: chat, authorKey: aminaKey, kind: .text, anchorHex: anchor(44), serverKey: yusufKey)
        let late = try theirs("Served late", messageId: 44, author: aminaKey)
        book.judgeGroupMessage(late, in: chat, authorKey: aminaKey)
        XCTAssertEqual(late.autoDeleteExpires, 0)
    }

    func testRelayedEndsThatWaitAreForgottenAfterAMinute() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        let sentSeconds = clock / 1000
        for id in UInt32(60)..<UInt32(65) {
            book.takeGroupEndPacket(try endPacket(text: id, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteDay),
                                    in: chat, senderKey: yusufKey, privately: true)
        }
        book.takeGroupEndPacket(try endPacket(text: 70, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteDay),
                                in: chat, senderKey: aminaKey, privately: false)
        XCTAssertEqual(try waiting(), 6)
        clock += kOCTAutoDeleteRelayWindowMs + 1
        book.takeGroupEndPacket(try endPacket(text: 71, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteDay),
                                in: chat, senderKey: aminaKey, privately: false)
        XCTAssertEqual(try waiting(), 2, "the relayed ones held no place after a minute; the author's wait 10")
    }

    func testARelayedEndRefusesOnlyTheRowItsSenderServes() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        let sentSeconds = clock / 1000 - kOCTAutoDeleteHour - 60
        book.takeGroupEndPacket(try endPacket(text: 51, author: aminaKey, sent: sentSeconds, period: kOCTAutoDeleteHour),
                                in: chat, senderKey: zaidKey, privately: true)
        book.noteServedRow(in: chat, authorKey: aminaKey, kind: .text, anchorHex: anchor(51), serverKey: yusufKey)
        XCTAssertFalse(book.refusesGroupMessage(in: chat, authorKey: aminaKey, kind: .text, anchorHex: anchor(51)),
                       "Zaid's end refuses no row of Yusuf's serve")
        XCTAssertFalse(book.refusesGroupMessage(in: chat, authorKey: aminaKey, kind: .text, anchorHex: anchor(52)))
    }

    // MARK: - A member who joins, and the history (sections 6 rule 2 and 8)

    func testTheEndsOfOurMessagesGoAgainToAMemberWhoJoins() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        _ = book.setOwn(period: kOCTAutoDeleteDay, in: chat, byDefault: false)
        var expected: [String] = []
        for id in 1...3 {
            let message = try ours("Ours \(id)", messageId: OCTToxMessageId(id))
            book.markOurGroupMessage(message, in: chat)
            expected.append(OCTAutoDelete.hex(try XCTUnwrap(book.groupEndPacket(ofMessage: message, in: chat))))
        }
        let theirsRow = try theirs("Theirs", messageId: 40, author: aminaKey)
        book.takeGroupEndPacket(try endPacket(text: 40, author: aminaKey, sent: clock / 1000, period: kOCTAutoDeleteDay),
                                in: chat, senderKey: aminaKey, privately: false)
        XCTAssertGreaterThan(theirsRow.autoDeleteExpires, 0)
        XCTAssertEqual(Set(book.groupEndPacketsToResend(in: chat).map { OCTAutoDelete.hex($0) }), Set(expected),
                       "ours only, each with its end")
        XCTAssertEqual(book.groupEndPacketsToResend(in: chat).count, 3)
    }

    // MARK: - An id with its high bit, and the ends of private texts (section 6, rules 2 and 3a)

    func testAnIdWithItsHighBitNamesItsTextToo() throws {
        let book = try XCTUnwrap(self.book)
        let chat = try XCTUnwrap(self.chat)
        // toxcore's ids are 32 random bits; the row keeps one as an int, so half of them read below 0.
        let high: UInt32 = 0xA1B2_C3D4
        _ = book.setOwn(period: kOCTAutoDeleteDay, in: chat, byDefault: false)
        let mine = try ours("Ours, a high id", messageId: OCTToxMessageId(bitPattern: high))
        book.markOurGroupMessage(mine, in: chat)
        let packet = try XCTUnwrap(book.groupEndPacket(ofMessage: mine, in: chat), "our text of a high id has its end")
        XCTAssertEqual(try XCTUnwrap(OCTAutoDelete.readGroupEnd(packet)).anchorHex,
                       OCTAutoDelete.hex(OCTAutoDelete.textAnchor(groupMessageId: high)))
        let row = try theirs("Theirs, a high id", messageId: OCTToxMessageId(bitPattern: high &+ 1), author: aminaKey)
        book.takeGroupEndPacket(try endPacket(text: high &+ 1, author: aminaKey, sent: clock / 1000, period: kOCTAutoDeleteDay),
                                in: chat, senderKey: aminaKey, privately: false)
        XCTAssertGreaterThan(row.autoDeleteExpires, 0, "a member's text of a high id takes its end")
    }

    func testOurPrivateTextHasAnEndOfKindThreeThatNeverGoesAgain() throws {
        let book = try XCTUnwrap(self.book)
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        _ = book.setOwn(period: kOCTAutoDeleteDay, in: chat, byDefault: false)
        let id: UInt32 = 0x5EC2_E7A1
        let message = try XCTUnwrap(realmManager.addGroupPrivateMessage(withText: "Just to you", type: .normal, chat: chat, peerId: 4,
                                                                         peerName: "", counterpartyId: 4,
                                                                         counterpartyPubkey: aminaKey,
                                                                         messageId: OCTToxMessageId(bitPattern: id), isOutgoing: true))
        book.markOurGroupMessage(message, in: chat)
        XCTAssertGreaterThan(message.autoDeleteExpires, 0)
        let end = try XCTUnwrap(OCTAutoDelete.readGroupEnd(try XCTUnwrap(book.groupEndPacket(ofMessage: message, in: chat))))
        XCTAssertEqual(end.kind.rawValue, 3, "the end of a private text is of kind 3")
        XCTAssertEqual(end.anchorHex, OCTAutoDelete.hex(OCTAutoDelete.textAnchor(groupMessageId: id)))
        XCTAssertEqual(end.authorHex, ourKey)
        XCTAssertEqual(book.groupEndPacketsToResend(in: chat).count, 0, "it never goes again to a member who joins")
    }

    func testAnEndOfKindThreeNamesTheNewestPrivateTextWithoutAnId() throws {
        let book = try XCTUnwrap(self.book)
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        func privateText(_ words: String, from key: String) throws -> OCTMessageAbstract {
            return try XCTUnwrap(realmManager.addGroupPrivateMessage(withText: words, type: .normal, chat: chat, peerId: 9,
                                                                      peerName: "Amina", counterpartyId: 9,
                                                                      counterpartyPubkey: key, messageId: 0, isOutgoing: false))
        }
        let older = try privateText("First", from: aminaKey)
        let newer = try privateText("Second", from: aminaKey)
        let yusufs = try privateText("Yusuf's", from: yusufKey)
        let publicRow = try theirs("To the group", messageId: OCTToxMessageId(bitPattern: 0x5EC2_E7A1), author: aminaKey)
        clock = Int64(Date().timeIntervalSince1970 * 1000) + 1000
        let id: UInt32 = 0x5EC2_E7A1
        let sent = clock / 1000 - 1
        let packet = try XCTUnwrap(OCTAutoDelete.groupEndPacket(kind: try XCTUnwrap(OCTAutoDeleteKind(rawValue: 3)),
                                                                anchor: OCTAutoDelete.textAnchor(groupMessageId: id),
                                                                author: try XCTUnwrap(OCTAutoDelete.anchor(hex: aminaKey)),
                                                                sentSeconds: sent, period: kOCTAutoDeleteHour))
        // Only privately and first hand.
        book.takeGroupEndPacket(packet, in: chat, senderKey: aminaKey, privately: false)
        book.takeGroupEndPacket(packet, in: chat, senderKey: yusufKey, privately: true)
        XCTAssertEqual([older, newer, yusufs, publicRow].map { $0.autoDeleteExpires }, [0, 0, 0, 0])

        book.takeGroupEndPacket(packet, in: chat, senderKey: aminaKey, privately: true)
        XCTAssertEqual(older.autoDeleteExpires, 0)
        XCTAssertEqual(yusufs.autoDeleteExpires, 0, "another member's private text")
        XCTAssertEqual(publicRow.autoDeleteExpires, 0, "kind 3 never names a text of the group")
        XCTAssertGreaterThan(newer.autoDeleteExpires, 0, "the newest without an id")
        XCTAssertEqual(newer.autoDeleteSource, OCTAutoDeleteSource.author.rawValue)
        XCTAssertEqual(UInt32(bitPattern: newer.messageText?.messageId ?? 0), id, "it takes the anchor as its id")

        // A text of the group never takes an end of a private one, nor a private text one of the group's.
        let group = try XCTUnwrap(OCTAutoDelete.groupEndPacket(kind: .text, anchor: OCTAutoDelete.textAnchor(groupMessageId: id),
                                                               author: try XCTUnwrap(OCTAutoDelete.anchor(hex: aminaKey)),
                                                               sentSeconds: sent, period: kOCTAutoDeleteWeek))
        let before = newer.autoDeleteExpires
        book.takeGroupEndPacket(group, in: chat, senderKey: aminaKey, privately: false)
        XCTAssertEqual(newer.autoDeleteExpires, before)
        XCTAssertGreaterThan(publicRow.autoDeleteExpires, 0)

        // Past 60 s a text without an id takes no end: the end is dropped and does not wait.
        clock += 120_000
        let late = try XCTUnwrap(OCTAutoDelete.groupEndPacket(kind: try XCTUnwrap(OCTAutoDeleteKind(rawValue: 3)),
                                                              anchor: OCTAutoDelete.textAnchor(groupMessageId: 0x0BAD_F00D),
                                                              author: try XCTUnwrap(OCTAutoDelete.anchor(hex: aminaKey)),
                                                              sentSeconds: sent, period: kOCTAutoDeleteHour))
        book.takeGroupEndPacket(late, in: chat, senderKey: aminaKey, privately: true)
        XCTAssertEqual(older.autoDeleteExpires, 0)
        let fresh = try privateText("Third", from: aminaKey)
        XCTAssertFalse(book.refusesGroupMessage(in: chat, authorKey: aminaKey, kind: OCTAutoDeleteKind(rawValue: 3) ?? .text,
                                                anchorHex: OCTAutoDelete.hex(OCTAutoDelete.textAnchor(groupMessageId: 0x0BAD_F00D))))
        XCTAssertEqual(fresh.autoDeleteExpires, 0, "nothing waited for it")
    }

    func testOurPrivateTextIsDeletedHereAloneWithNothingToTheGroup() throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        let privateText = try XCTUnwrap(realmManager.addGroupPrivateMessage(withText: "Just to you", type: .normal, chat: chat,
                                                                             peerId: 4, peerName: "", counterpartyId: 4,
                                                                             counterpartyPubkey: aminaKey,
                                                                             messageId: OCTToxMessageId(bitPattern: 0x5EC2_E7A1),
                                                                             isOutgoing: true))
        let publicText = try ours("To the group", messageId: 7)
        XCTAssertFalse(ChatGroupController.retractsForEveryone(privateText), "no Delete for Everyone on a private text")
        XCTAssertTrue(ChatGroupController.retractsForEveryone(publicText))

        let tox = GroupPacketsTox()
        let source = GroupDeleteDataSource(tox: tox, realmManager: realmManager)
        let impl = try appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        impl.setValue(source, forKey: "dataSource")
        let groups = impl as AnyObject as! OCTSubmanagerGroups
        groups.deleteGroupMessage(forBoth: privateText, in: chat)
        XCTAssertEqual(tox.packets.count, 0, "no retraction to the group for a private text")
        XCTAssertTrue(privateText.isInvalidated, "it goes from this device")
        groups.deleteGroupMessage(forBoth: publicText, in: chat)
        XCTAssertEqual(tox.packets.count, 1, "a text of the group still retracts for everyone")
        withExtendedLifetime([source, impl] as [AnyObject]) {}
    }

    func testAServeLeavesOutARowWithSixtySecondsOrLessLeft() throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let ends: [Int64] = [0, now + 61_000, now + 60_000, now + 10_000, now - 1]
        for (index, end) in ends.enumerated() {
            let row = try theirs("Row \(index)", messageId: OCTToxMessageId(100 + index), author: aminaKey)
            realmManager.update(row, with: { ($0 as AnyObject).setValue(end, forKey: "autoDeleteExpires") })
        }
        let served = realmManager.objects(with: try appClass("OCTMessageAbstract", as: AnyClass.self),
                                          predicate: NSCompoundPredicate(andPredicateWithSubpredicates: [
                                              NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier),
                                              OCTAutoDeleteBook.servedPredicate(atMs: now)]))
        XCTAssertEqual(served?.count, 2, "no timer, and 61 s left")
    }

    // MARK: - What the group shows

    func testTheLinesOfOurTimerShowWithTheNoticesHidden() throws {
        let book = try XCTUnwrap(self.book)
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        _ = realmManager.addGroupSystemMessage(withText: "Amina joined the group", payload: nil, in: chat)
        _ = book.setOwn(period: kOCTAutoDeleteDay, in: chat, byDefault: false)
        let shown = realmManager.objects(with: try appClass("OCTMessageAbstract", as: AnyClass.self),
                                         predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND (groupSystemMessage == NO OR \(AutoDeleteWords.lineFormat))",
                                                                chat.uniqueIdentifier))
        XCTAssertEqual(shown?.count, 1, "the line of our timer, not the member's notice")
    }

    // MARK: - A file still going (section 7)

    /// KHANDAQ (MSG-34, 16.12.2026, walk adg2 with Android): the bar of a file of ours still going to the group stops when
    /// its row goes (its end, a delete for everyone or on this device). Its timer read the row Realm had deleted, four
    /// times a second from a cell that waited for reuse, and the app aborted (RLMVerifyAttached in
    /// ChatGroupProgressBridge.poll, iOS 1.4.41).
    func testTheBarOfAFileStillGoingStopsWhenItsRowGoes() throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let message = try ourFileStillGoing(progress: 0.25)
        let bridge = ChatGroupProgressBridge()
        var shown: [Float] = []
        bridge.updateProgress = { shown.append($0) }
        bridge.observe(message)
        XCTAssertEqual(shown, [0.25])

        // Its timer reads the row as the file moves.
        realmManager.update(message, with: { ($0 as AnyObject).setValue(0.5, forKeyPath: "messageFile.groupTransferProgress") })
        RunLoop.main.run(until: Date().addingTimeInterval(0.6))
        XCTAssertEqual(shown.last, 0.5, "the timer of the bar runs")

        // The row goes under it.
        let before = shown.count
        realmManager.removeMessages([message])
        XCTAssertTrue(message.isInvalidated)
        RunLoop.main.run(until: Date().addingTimeInterval(0.6))
        XCTAssertEqual(shown.count, before, "a row that went feeds no bar")
        XCTAssertEqual(Mirror(reflecting: bridge).descendant("timer").map { "\($0)" }, "nil", "and the timer of the bar stops")
    }

    // MARK: - Helpers

    private func makeGroup() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("auto-delete-group-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManager = try XCTUnwrap(try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("group.realm"), encryptionKey: nil))
        self.realmManager = realmManager
        chat = realmManager.getOrCreateGroupChat(withGroupNumber: 3, chatIdHex: groupId, groupName: "Hiking club",
                                                 privacyState: .public)
        let book = try appClass("OCTAutoDeleteBook", as: OCTAutoDeleteBook.Type.self).init(realmManager: realmManager)
        book.clock = { [weak self] in self?.clock ?? 0 }
        book.ourGroupKey = { [ourKey] _ in ourKey }
        book.sendGroupPacket = { [weak self] _, peer, packet in
            self?.sent.append((peer, OCTAutoDelete.hex(packet)))
            return true
        }
        self.book = book
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        return try GroupTestBed.appClass(name, as: type)
    }

    /// A text of ours as objcTox stores one toxcore took (peer 0).
    private func ours(_ text: String, messageId: OCTToxMessageId) throws -> OCTMessageAbstract {
        let realmManager = try XCTUnwrap(self.realmManager)
        return try XCTUnwrap(realmManager.addGroupMessage(withText: text, type: .normal, chat: try XCTUnwrap(chat), peerId: 0,
                                                          peerName: "", messageId: messageId))
    }

    /// A file of ours still going to the group, at `progress`, as objcTox keeps one.
    private func ourFileStillGoing(progress: Float) throws -> OCTMessageAbstract {
        let realmManager = try XCTUnwrap(self.realmManager)
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "walk.bin"
        file.fileSize = 125_829_120
        file.fileType = .loading
        file.groupTransferProgress = progress
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = try XCTUnwrap(chat).uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.messageFile = file
        realmManager.add(message)
        return message
    }

    /// A member's text with its author's key, as the history of the group stores it.
    private func theirs(_ text: String, messageId: OCTToxMessageId, author: String, in group: OCTChat? = nil) throws -> OCTMessageAbstract {
        let realmManager = try XCTUnwrap(self.realmManager)
        return try XCTUnwrap(realmManager.addGroupSyncedMessage(withText: text, type: .normal, chat: try XCTUnwrap(group ?? chat),
                                                                peerId: 9, peerName: "Amina", senderPubkeyHex: author,
                                                                messageId: messageId,
                                                                dateInterval: Date().timeIntervalSince1970))
    }

    /// How many ends of the group wait for their message now.
    private func waiting() throws -> Int {
        let book = try XCTUnwrap(self.book)
        let pending = book.value(forKey: "groupPending") as? [String: Any]
        return (pending?[groupId] as? [String: Any])?.count ?? 0
    }

    private func anchor(_ messageId: UInt32) -> String {
        return OCTAutoDelete.hex(OCTAutoDelete.textAnchor(groupMessageId: messageId))
    }

    private func endPacket(text messageId: UInt32, author: String, sent: Int64, period: Int64) throws -> Data {
        return try XCTUnwrap(OCTAutoDelete.groupEndPacket(kind: .text, anchor: OCTAutoDelete.textAnchor(groupMessageId: messageId),
                                                          author: try XCTUnwrap(OCTAutoDelete.anchor(hex: author)),
                                                          sentSeconds: sent, period: period))
    }

    /// The service lines of the group: their key and period.
    private func lines() throws -> [String] {
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        let results = realmManager.objects(with: try appClass("OCTMessageAbstract", as: AnyClass.self),
                                           predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == YES",
                                                                  chat.uniqueIdentifier))
            .sortedResults(using: try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
                .chatOrderSortDescriptors(ascending: true))
        return (0..<results.count).compactMap { index in
            let message = unsafeBitCast(results.object(at: index) as AnyObject, to: OCTMessageAbstract.self)
            return OCTAutoDeleteBook.linePayload(of: message).map {
                "\($0[kOCTAutoDeleteLinePayloadKey] as? String ?? "?") \(($0[kOCTAutoDeleteLinePeriodKey] as? NSNumber)?.int64Value ?? -1)"
            }
        }
    }

    /// KHANDAQ (16.12.2026): a row of a group at its end removes its file only inside the app's home, its links
    /// resolved: never a path that steps out of it, one of a folder whose name only starts as the home's, the home
    /// itself, or a file through a link that leads out of it.
    func testTheFileOfARowAtItsEndIsRemovedOnlyInsideTheHome() throws {
        let home = "/h/app"
        let removable = { (path: String?) in OCTSubmanagerGroupsImpl.removableFile(atPath: path, home: home) }
        XCTAssertTrue(removable("/h/app/Documents/photo.jpg"))
        for path in ["/h/app", "/h/app/", "/h/appX/photo.jpg", "/h/app/../other/photo.jpg",
                     "/h/app/Documents/../../other/photo.jpg", "/other/photo.jpg", "", nil] as [String?] {
            XCTAssertFalse(removable(path), path ?? "nil")
        }
        // A file through a link inside the home to a folder out of it: the system's own /etc.
        let real = NSHomeDirectory()
        let folder = (NSTemporaryDirectory() as NSString).appendingPathComponent("removable-\(UUID().uuidString)")
        try FileManager.default.createDirectory(atPath: folder, withIntermediateDirectories: true)
        defer {
            try? FileManager.default.removeItem(atPath: folder)
        }
        let kept = (folder as NSString).appendingPathComponent("kept.jpg")
        XCTAssertTrue(FileManager.default.createFile(atPath: kept, contents: Data([1, 2, 3])))
        XCTAssertTrue(OCTSubmanagerGroupsImpl.removableFile(atPath: kept, home: real))
        let link = (folder as NSString).appendingPathComponent("out")
        try FileManager.default.createSymbolicLink(atPath: link, withDestinationPath: "/etc")
        let outside = (link as NSString).appendingPathComponent("hosts")
        XCTAssertTrue(FileManager.default.fileExists(atPath: outside), "the link leads to a file out of the home")
        XCTAssertFalse(OCTSubmanagerGroupsImpl.removableFile(atPath: outside, home: real))
    }
}

/// The packets toxcore takes for the group, for a delete for everyone.
private final class GroupPacketsTox: NSObject {
    private(set) var packets: [Data] = []

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        packets.append(data)
        return true
    }
}

/// What a delete in a group asks of the manager: toxcore, the profile's rows and its notifications.
private final class GroupDeleteDataSource: NSObject {
    private let tox: GroupPacketsTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: GroupPacketsTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }

    @objc func managerGetChats() -> NSObject? {
        return nil
    }
}
