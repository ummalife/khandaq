// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 31, docs/AUTO-DELETE.md): auto-delete in a chat with a person, through objcTox's own chats submanager and
 its book (OCTAutoDeleteBook) on a Realm of the test's own, with a stand-in for Tox that records every packet and text it
 is given, in order: a change made here and one that comes (165), the end that goes right before a text (166) and again
 before its resend, the end of a text of theirs that came before it or after its end, the timer this device holds for a
 message without an end, the sweep at the end and what is shown before it, the timer sent at each connection, Saved
 Messages without one, and the events the sweep tells of the rows of a group.
 */
final class AutoDeleteEngineTests: XCTestCase {
    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var tox: RecordingTox?
    private var dataSource: AutoDeleteDataSource?
    private var chatsObject: OCTSubmanagerChatsImpl?
    private var friend: OCTFriend?
    private var chat: OCTChat?
    /// The book's clock: the system's when the test begins, to the second (the unread count and what is shown read the
    /// system's), moved by the tests.
    private var clock: Int64 = Int64(Date().timeIntervalSince1970) * 1000

    private let theirKey = String(repeating: "B", count: 64)
    /// Lower than theirs: at one version and one time our change wins.
    private let ourKey = String(repeating: "A", count: 64)
    private let friendNumber: OCTToxFriendNumber = 5
    private let hashA = "C0FFEE4242424242424242424242424242424242424242424242424242424242"
    private let hashB = "D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0"

    override func setUp() {
        super.setUp()
        do {
            try makeChat()
        }
        catch {
            XCTFail("no chat: \(error)")
        }
    }

    override func tearDown() {
        chatsObject = nil
        dataSource = nil
        tox = nil
        chat = nil
        friend = nil
        realmManager = nil
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    // MARK: - The timer of a chat with a person (section 5.1)

    func testAChangeMadeHereIsKeptShownAndSent() throws {
        let book = try self.book()
        let chat = try XCTUnwrap(self.chat)

        let outcome = try XCTUnwrap(book.change(period: kOCTAutoDeleteWeek, in: chat, byDefault: false))
        XCTAssertEqual(outcome.line, kOCTAutoDeleteLineOurSet)

        let held = book.held(friendKey: theirKey)
        XCTAssertEqual(held.timer.period, kOCTAutoDeleteWeek)
        XCTAssertEqual(held.timer.version, 1)
        XCTAssertEqual(held.timer.changer, .me)
        XCTAssertEqual(held.timer.atMs, clock)
        XCTAssertEqual(held.confirmed?.boolValue, false)
        XCTAssertEqual(held.changes.map { (($0 as AnyObject).value(forKey: "version") as? NSNumber)?.int64Value }, [1])
        XCTAssertEqual(try sentHex(), [OCTAutoDelete.hex(OCTAutoDelete.timerPacket(period: kOCTAutoDeleteWeek, version: 1, atMs: clock,
                                                                                   byReceiver: false, byDefault: false))])
        XCTAssertEqual(try lines(), [kOCTAutoDeleteLineOurSet + " " + String(kOCTAutoDeleteWeek)])
        XCTAssertEqual(try lineTexts(), ["You set messages to auto-delete after 1 week."])

        // The same period again changes nothing and sends nothing.
        XCTAssertNil(book.change(period: kOCTAutoDeleteWeek, in: chat, byDefault: false)?.line)
        XCTAssertEqual(try sentHex().count, 1)
    }

    func testTheirChangeIsTakenAndAnsweredAndOurEchoConfirms() throws {
        let book = try self.book()
        let chats = try XCTUnwrap(chatsObject)

        // Their first change, a day.
        chats.tox(nil, friendAutoDeletePacket: OCTAutoDelete.timerPacket(period: kOCTAutoDeleteDay, version: 1, atMs: clock - 1000,
                                                                          byReceiver: false, byDefault: false),
                  friendNumber: friendNumber)
        var held = book.held(friendKey: theirKey)
        XCTAssertEqual(held.timer.period, kOCTAutoDeleteDay)
        XCTAssertEqual(held.timer.changer, .them)
        XCTAssertEqual(held.confirmed?.boolValue, true)
        XCTAssertEqual(try lines(), [kOCTAutoDeleteLineTheirSet + " " + String(kOCTAutoDeleteDay)])
        XCTAssertEqual(try lineTexts(), ["QA Mac set messages to auto-delete after 1 day."])
        // The answer: the timer held, made by its receiver.
        XCTAssertEqual(try sentHex(), [OCTAutoDelete.hex(OCTAutoDelete.timerPacket(period: kOCTAutoDeleteDay, version: 1,
                                                                                   atMs: clock - 1000, byReceiver: true,
                                                                                   byDefault: false))])

        // Ours then: waiting until a minute went by after toxcore took it with nothing back, then unsupported.
        let chat = try XCTUnwrap(self.chat)
        _ = book.change(period: 0, in: chat, byDefault: false)
        XCTAssertEqual(book.notice(friendKey: theirKey), .waiting)
        clock += kOCTAutoDeleteUnconfirmedAfterMs
        XCTAssertEqual(book.notice(friendKey: theirKey), .unsupported)

        // Their echo of our change confirms it: no line, no answer.
        let sentBefore = try sentHex().count
        held = book.held(friendKey: theirKey)
        chats.tox(nil, friendAutoDeletePacket: OCTAutoDelete.timerPacket(period: 0, version: held.timer.version, atMs: held.timer.atMs,
                                                                          byReceiver: true, byDefault: false),
                  friendNumber: friendNumber)
        XCTAssertEqual(book.held(friendKey: theirKey).confirmed?.boolValue, true)
        XCTAssertEqual(book.notice(friendKey: theirKey), .confirmed)
        XCTAssertEqual(book.sentAt(friendKey: theirKey), 0, "a change sent back keeps no time of its send")
        XCTAssertEqual(try sentHex().count, sentBefore)
        XCTAssertEqual(try lines().count, 2)
    }

    /// KHANDAQ (the audit of MSG-34, 2e; section 11, rule 3; as the desktop's People): the minute of unsupported counts
    /// from a packet toxcore took, never from one it refused, and runs again for each change of ours; a change taken
    /// less than a minute before the person went offline waits for their next connection, one they had a minute online
    /// to answer stays unsupported offline and across a start (it is kept with the timer), and a connection does not
    /// start its minute again. Each of these is told to the row of an open chat.
    func testTheMinuteOfUnsupportedCountsFromAPacketToxcoreTook() throws {
        let book = try self.book()
        let chat = try XCTUnwrap(self.chat)
        let tox = try XCTUnwrap(self.tox)
        var heard = 0
        let observer = NotificationCenter.default.addObserver(forName: .octAutoDeleteHeldDidChange,
                                                              object: book, queue: nil) { note in
            if (note.userInfo?[kOCTAutoDeleteFriendKeyKey] as? String) == self.theirKey {
                heard += 1
            }
        }
        defer { NotificationCenter.default.removeObserver(observer) }

        tox.takes = false
        _ = book.change(period: kOCTAutoDeleteDay, in: chat, byDefault: false)
        XCTAssertEqual(try sentHex().count, 1, "it went")
        XCTAssertEqual(book.sentAt(friendKey: theirKey), 0, "refused: no minute")
        clock += 10 * kOCTAutoDeleteUnconfirmedAfterMs
        XCTAssertEqual(book.notice(friendKey: theirKey), .waiting)
        try connect(true)
        XCTAssertEqual(book.sentAt(friendKey: theirKey), 0, "refused again")
        tox.takes = true
        try connect(false)
        try connect(true)
        let first = book.sentAt(friendKey: theirKey)
        XCTAssertEqual(first, clock, "taken: its minute runs")

        // A change of ours has a minute of its own.
        clock += 5000
        _ = book.change(period: kOCTAutoDeleteWeek, in: chat, byDefault: false)
        XCTAssertEqual(book.sentAt(friendKey: theirKey), clock)

        // Offline 30 s after: it waits for the next connection, and the row hears it.
        heard = 0
        clock += 30_000
        try connect(false)
        XCTAssertEqual(book.sentAt(friendKey: theirKey), 0)
        XCTAssertEqual(heard, 1)
        clock += 10 * kOCTAutoDeleteUnconfirmedAfterMs
        XCTAssertEqual(book.notice(friendKey: theirKey), .waiting)

        // Back online, taken, a minute without an answer, then offline: it stays unsupported, kept with the timer.
        try connect(true)
        let again = clock
        XCTAssertEqual(book.sentAt(friendKey: theirKey), again)
        clock += kOCTAutoDeleteUnconfirmedAfterMs + 1000
        try connect(false)
        XCTAssertEqual(book.sentAt(friendKey: theirKey), again)
        XCTAssertEqual(book.notice(friendKey: theirKey), .unsupported)
        let json = try XCTUnwrap(try XCTUnwrap(realmManager).ngcValue(forKey: kOCTAutoDeletePersonKeyPrefix + theirKey))
        XCTAssertEqual(OCTAutoDeleteHeld.held(json: json)?.sentAtMs, again, "a start reads it back")

        // The next connection leaves its minute as it is.
        clock += 5000
        try connect(true)
        XCTAssertEqual(book.sentAt(friendKey: theirKey), again)
        XCTAssertEqual(book.notice(friendKey: theirKey), .unsupported)
    }

    func testOurTimerGoesToThePersonAtEachConnection() throws {
        let book = try self.book()
        let chat = try XCTUnwrap(self.chat)
        _ = book.change(period: kOCTAutoDeleteHour, in: chat, byDefault: false)
        let first = try sentHex()

        try connect(true)
        XCTAssertEqual(try sentHex(), first + first, "the timer held went again once they came online")
        XCTAssertGreaterThan(book.sentAt(friendKey: theirKey), 0)
        try connect(false)
        XCTAssertEqual(try sentHex().count, 2, "nothing goes to a person who went offline")
    }

    func testSavedMessagesAndOurOwnKeyHaveNoTimer() throws {
        let book = try self.book()
        let realmManager = try XCTUnwrap(self.realmManager)
        let saved = try XCTUnwrap(realmManager.getOrCreateSavedMessagesChat())
        XCTAssertFalse(book.isPersonChatWithTimer(saved))
        XCTAssertNil(book.change(period: kOCTAutoDeleteDay, in: saved, byDefault: false))

        let me = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        me.nickname = "Me"
        me.publicKey = ourKey
        me.capabilities2 = ""
        realmManager.add(me)
        XCTAssertFalse(book.isPersonChatWithTimer(realmManager.getOrCreateChat(with: me)))

        // Saved Messages never has a timer, even with a contact on its row (no build writes one; the row is the guard).
        let other = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        other.nickname = "Other"
        other.publicKey = String(repeating: "C", count: 64)
        other.capabilities2 = ""
        realmManager.add(other)
        realmManager.update(saved, with: { chat in
            _ = ((chat as AnyObject).value(forKey: "friends") as AnyObject).perform(NSSelectorFromString("addObject:"), with: other)
        })
        XCTAssertFalse(book.isPersonChatWithTimer(saved))
        XCTAssertNil(book.change(period: kOCTAutoDeleteDay, in: saved, byDefault: false))
        XCTAssertEqual(try sentHex(), [])
    }

    func testTheDefaultMakesTheFirstChangeOfANewContact() throws {
        let book = try self.book()
        let chat = try XCTUnwrap(self.chat)
        book.beginWithDefault(in: chat)
        XCTAssertEqual(book.held(friendKey: theirKey).timer.version, 0, "the default is off")

        book.defaultPeriod = kOCTAutoDeleteWeek
        XCTAssertEqual(book.defaultPeriod, kOCTAutoDeleteWeek)
        book.beginWithDefault(in: chat)
        let held = book.held(friendKey: theirKey)
        XCTAssertEqual(held.timer.version, 1)
        XCTAssertTrue(held.timer.byDefault)
        XCTAssertEqual(try lines(), [kOCTAutoDeleteLineOurDefault + " " + String(kOCTAutoDeleteWeek)])

        // Not a chat that has a timer already.
        book.defaultPeriod = kOCTAutoDeleteDay
        book.beginWithDefault(in: chat)
        XCTAssertEqual(book.held(friendKey: theirKey).timer.period, kOCTAutoDeleteWeek)
    }

    // MARK: - Our texts (section 6, rule 2)

    func testOurTextGoesRightAfterItsEndAndKeepsIt() throws {
        let book = try self.book()
        let chat = try XCTUnwrap(self.chat)
        _ = book.change(period: kOCTAutoDeleteHour, in: chat, byDefault: false)
        let message = try send("Salam")

        let tssent = Int64(message.tssent)
        XCTAssertEqual(message.autoDeleteExpires, (tssent + kOCTAutoDeleteHour) * 1000)
        XCTAssertEqual(message.autoDeleteSource, OCTAutoDeleteSource.author.rawValue)
        let hash = try XCTUnwrap(message.messageText?.msgv3HashHex)
        let end = try XCTUnwrap(OCTAutoDelete.endPacket(kind: .text, anchor: try XCTUnwrap(OCTAutoDelete.anchor(hex: hash)),
                                                        sentSeconds: tssent, period: kOCTAutoDeleteHour))
        let wire = try XCTUnwrap(tox).wire
        XCTAssertEqual(wire.suffix(2), ["packet " + OCTAutoDelete.hex(end), "text Salam"], "its end goes right before it")

        // Before each resend too.
        realmManager?.update(message, with: { ($0 as AnyObject).setValue(false, forKeyPath: "messageText.isDelivered") })
        let before = try XCTUnwrap(tox).wire.count
        try XCTUnwrap(chatsObject).resendUndeliveredMessages(to: try XCTUnwrap(friend))
        let resent = expectation(description: "resent")
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { resent.fulfill() }
        wait(for: [resent], timeout: 5)
        XCTAssertEqual(try XCTUnwrap(tox).wire.count, before + 2, "the text went again")
        XCTAssertEqual(try XCTUnwrap(tox).wire.suffix(2), ["packet " + OCTAutoDelete.hex(end), "text Salam"])
    }

    func testOurTextWithoutATimerCarriesNoEnd() throws {
        let message = try send("Salam")
        XCTAssertEqual(message.autoDeleteExpires, 0)
        XCTAssertEqual(try XCTUnwrap(tox).wire.filter { $0.hasPrefix("packet") }, [])
    }

    // MARK: - Their texts (section 6, rules 3, 4 and 6)

    func testTheirTextTakesTheEndThatCameBeforeIt() throws {
        let chats = try XCTUnwrap(chatsObject)
        let sent = clock / 1000 - 10
        chats.tox(nil, friendAutoDeletePacket: try endPacket(hashA, sent: sent, period: kOCTAutoDeleteDay), friendNumber: friendNumber)
        chats.tox(nil, friendMessage: "Hello", type: .normal, friendNumber: friendNumber, msgv3HashHex: hashA,
                  sendTimestamp: UInt32(sent))
        let message = try XCTUnwrap(theirMessage(hashA))
        XCTAssertEqual(message.autoDeleteExpires, (sent + kOCTAutoDeleteDay) * 1000)
        XCTAssertEqual(message.autoDeleteSource, OCTAutoDeleteSource.author.rawValue)

        // The author's first end is final: a later one changes nothing.
        chats.tox(nil, friendAutoDeletePacket: try endPacket(hashA, sent: sent, period: kOCTAutoDeleteHour), friendNumber: friendNumber)
        XCTAssertEqual(try XCTUnwrap(theirMessage(hashA)).autoDeleteExpires, (sent + kOCTAutoDeleteDay) * 1000)
    }

    func testAnEndThatComesAfterItsMessageIsTaken() throws {
        let chats = try XCTUnwrap(chatsObject)
        let sent = clock / 1000 - 10
        chats.tox(nil, friendMessage: "Hello", type: .normal, friendNumber: friendNumber, msgv3HashHex: hashA,
                  sendTimestamp: UInt32(sent))
        XCTAssertEqual(try XCTUnwrap(theirMessage(hashA)).autoDeleteExpires, 0)
        chats.tox(nil, friendAutoDeletePacket: try endPacket(hashA, sent: sent, period: kOCTAutoDeleteHour), friendNumber: friendNumber)
        XCTAssertEqual(try XCTUnwrap(theirMessage(hashA)).autoDeleteExpires, (sent + kOCTAutoDeleteHour) * 1000)
    }

    func testTheirTextThatCameAfterItsEndIsNeverKept() throws {
        let chats = try XCTUnwrap(chatsObject)
        let sent = clock / 1000 - kOCTAutoDeleteDay - 60
        chats.tox(nil, friendAutoDeletePacket: try endPacket(hashA, sent: sent, period: kOCTAutoDeleteDay), friendNumber: friendNumber)
        chats.tox(nil, friendMessage: "Late", type: .normal, friendNumber: friendNumber, msgv3HashHex: hashA,
                  sendTimestamp: UInt32(sent))
        XCTAssertNil(try theirMessage(hashA))
        XCTAssertEqual(try lastMessageText(), nil, "nothing new in the chat")
    }

    func testTheEndsThatWaitAreForgottenWhenTheConnectionChanges() throws {
        let chats = try XCTUnwrap(chatsObject)
        let sent = clock / 1000 - 10
        chats.tox(nil, friendAutoDeletePacket: try endPacket(hashA, sent: sent, period: kOCTAutoDeleteDay), friendNumber: friendNumber)
        try connect(false)
        chats.tox(nil, friendMessage: "Hello", type: .normal, friendNumber: friendNumber, msgv3HashHex: hashA,
                  sendTimestamp: UInt32(sent))
        XCTAssertEqual(try XCTUnwrap(theirMessage(hashA)).autoDeleteExpires, 0)
    }

    func testTheirTextWithoutAnEndGoesByTheTimerHeldAndIsJudgedAgain() throws {
        let book = try self.book()
        let chats = try XCTUnwrap(chatsObject)
        let chat = try XCTUnwrap(self.chat)
        // Written before any timer: kept.
        chats.tox(nil, friendMessage: "Before", type: .normal, friendNumber: friendNumber, msgv3HashHex: hashA,
                  sendTimestamp: UInt32(clock / 1000 - 100))
        clock += 1000
        _ = book.change(period: kOCTAutoDeleteDay, in: chat, byDefault: false)
        XCTAssertEqual(try XCTUnwrap(theirMessage(hashA)).autoDeleteExpires, 0)

        // Written after it, without an end (an older client): the timer held.
        clock += 1000
        chats.tox(nil, friendMessage: "After", type: .normal, friendNumber: friendNumber, msgv3HashHex: hashB,
                  sendTimestamp: UInt32(clock / 1000))
        let after = try XCTUnwrap(theirMessage(hashB))
        // From its own time, or from its arrival here when that is earlier (the test's clock runs ahead of the system's).
        let from = min((clock / 1000) * 1000, Int64(after.dateInterval * 1000))
        XCTAssertEqual(after.autoDeleteExpires, from + kOCTAutoDeleteDay * 1000)
        XCTAssertEqual(after.autoDeleteSource, OCTAutoDeleteSource.judged.rawValue)

        // A change taken later, made before it, judges it again (rule 6).
        chats.tox(nil, friendAutoDeletePacket: OCTAutoDelete.timerPacket(period: kOCTAutoDeleteHour, version: 2, atMs: clock - 500,
                                                                          byReceiver: false, byDefault: false),
                  friendNumber: friendNumber)
        XCTAssertEqual(try XCTUnwrap(theirMessage(hashB)).autoDeleteExpires, from + kOCTAutoDeleteHour * 1000)
        XCTAssertEqual(try XCTUnwrap(theirMessage(hashA)).autoDeleteExpires, 0, "the one written before stays")
    }

    // MARK: - The sweep and what is shown (sections 6.8 and 7)

    func testAMessageGoesAtItsEndAndIsHiddenBeforeTheSweep() throws {
        let chats = try XCTUnwrap(chatsObject)
        let sent = clock / 1000 - 10
        chats.tox(nil, friendAutoDeletePacket: try endPacket(hashA, sent: sent, period: kOCTAutoDeleteHour), friendNumber: friendNumber)
        chats.tox(nil, friendMessage: "Soon gone", type: .normal, friendNumber: friendNumber, msgv3HashHex: hashA,
                  sendTimestamp: UInt32(sent))
        let message = try XCTUnwrap(theirMessage(hashA))
        let end = (sent + kOCTAutoDeleteHour) * 1000
        XCTAssertFalse(AutoDeleteSweeper.isHidden(message, now: date(end - 1)))
        XCTAssertTrue(AutoDeleteSweeper.isHidden(message, now: date(end)))
        XCTAssertTrue(ChatListContent.countsAsUnread(message))
        XCTAssertEqual(try XCTUnwrap(chatsObject?.autoDeleteBook).nextEnd(afterMs: clock), end)

        // Past its end, before the sweep: shown nowhere.
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        let all = NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier)
        XCTAssertEqual(realmManager.objects(with: try messageClass(), predicate: AutoDeleteSweeper.shown(all, now: date(end - 1))).count, 1)
        XCTAssertEqual(realmManager.objects(with: try messageClass(), predicate: AutoDeleteSweeper.shown(all, now: date(end))).count, 0)

        // The sweep at the end: the row goes, and the app hears of it with its event.
        clock = end
        var heard: [String] = []
        let center = try XCTUnwrap(dataSource).notificationCenter
        let observer = center.addObserver(forName: .octAutoDeleteDidRemoveMessages, object: nil, queue: nil) { note in
            heard += note.userInfo?[kOCTAutoDeleteRemovedEventKeysKey] as? [String] ?? []
        }
        defer { center.removeObserver(observer) }
        chats.sweepAutoDelete()
        XCTAssertNil(try theirMessage(hashA))
        XCTAssertEqual(heard, ["t:" + hashA])
        XCTAssertEqual(try XCTUnwrap(chatsObject?.autoDeleteBook).nextEnd(afterMs: clock), 0)
    }

    /// KHANDAQ (the audit of MSG-34, 2j): a text no push preview names (no msgV3 id) goes at its end with its row as
    /// its event, as the app keys its own notification of it (NotificationCoordinator.rowEventKey); one that came after
    /// its end is never kept, and the event its push preview named is told all the same, so that its notification goes.
    func testTheNotificationsOfAKeylessTextAndOfARefusedOneGo() throws {
        let chats = try XCTUnwrap(chatsObject)
        let center = try XCTUnwrap(dataSource).notificationCenter
        var heard: [String] = []
        let observer = center.addObserver(forName: .octAutoDeleteDidRemoveMessages, object: nil, queue: nil) { note in
            heard += note.userInfo?[kOCTAutoDeleteRemovedEventKeysKey] as? [String] ?? []
        }
        defer { center.removeObserver(observer) }

        // Refused: its end of an hour came first and passed long ago.
        let old = clock / 1000 - 7200
        chats.tox(nil, friendAutoDeletePacket: try endPacket(hashB, sent: old, period: kOCTAutoDeleteHour), friendNumber: friendNumber)
        chats.tox(nil, friendMessage: "Long gone", type: .normal, friendNumber: friendNumber, msgv3HashHex: hashB,
                  sendTimestamp: UInt32(old))
        XCTAssertNil(try theirMessage(hashB), "never kept")
        XCTAssertEqual(heard, ["t:" + hashB])

        // Keyless: under their timer of an hour, its end by the changes kept; at the sweep, its row.
        heard = []
        chats.tox(nil, friendAutoDeletePacket: OCTAutoDelete.timerPacket(period: kOCTAutoDeleteHour, version: 1, atMs: clock - 60_000,
                                                                          byReceiver: false, byDefault: false),
                  friendNumber: friendNumber)
        chats.tox(nil, friendMessage: "No id", type: .normal, friendNumber: friendNumber, msgv3HashHex: nil,
                  sendTimestamp: UInt32(clock / 1000))
        let keyless = try XCTUnwrap(try rows().first { $0.messageText?.text == "No id" })
        let row: String = keyless.uniqueIdentifier
        XCTAssertEqual(NotificationCoordinator.rowEventKey(of: keyless), "row:" + row)
        clock += kOCTAutoDeleteHour * 1000 + 1000
        chats.sweepAutoDelete()
        XCTAssertNil(try rows().first { $0.messageText?.text == "No id" })
        XCTAssertEqual(heard, ["row:" + row])
    }

    /// A member's text that came to a group live keeps its author's key on its row, not on its text: the app names its
    /// notification by its id and that key (NotificationCoordinator.groupEventKey), as the push preview of its wake names
    /// it, and the sweep names it so, so that both go at its end. A private message of the group and a row of its history
    /// go by their row, as the app keys their notifications.
    func testTheNotificationOfAMembersLiveTextOfAGroupGoesAtItsEnd() throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let chats = try XCTUnwrap(chatsObject)
        let group = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 3, chatIdHex: String(repeating: "D", count: 64),
                                                                    groupName: "Hiking club", privacyState: .public))
        let memberKey = String(repeating: "c", count: 64)
        let live = try XCTUnwrap(realmManager.addGroupMessage(withText: "At the gate at nine", type: .normal, chat: group,
                                                              peerId: 4, peerName: "Yusuf",
                                                              messageId: OCTToxMessageId(bitPattern: 0x5EC2_E7A1),
                                                              authorKeyHex: memberKey))
        let privateText = try XCTUnwrap(realmManager.addGroupPrivateMessage(withText: "Just to you", type: .normal, chat: group,
                                                                            peerId: 4, peerName: "Yusuf", counterpartyId: 4,
                                                                            counterpartyPubkey: memberKey,
                                                                            messageId: OCTToxMessageId(bitPattern: 0x5EC2_E7A2),
                                                                            isOutgoing: false))
        let history = try XCTUnwrap(realmManager.addGroupSyncedMessage(withText: "Before you came", type: .normal, chat: group,
                                                                       peerId: 4, peerName: "Yusuf", senderPubkeyHex: memberKey,
                                                                       messageId: OCTToxMessageId(bitPattern: 0x5EC2_E7A3),
                                                                       dateInterval: TimeInterval(clock / 1000 - 60)))
        // As the app names their notifications in a group (NotificationCoordinator eventKey(of:)).
        let named = [live, privateText, history].map {
            NotificationCoordinator.groupEventKey(of: $0) ?? NotificationCoordinator.rowEventKey(of: $0) ?? "none"
        }
        XCTAssertEqual(named, ["gt:5EC2E7A1:" + memberKey.uppercased(), "row:" + privateText.uniqueIdentifier,
                               "row:" + history.uniqueIdentifier])

        let end = clock - 1000
        for message in [live, privateText, history] {
            realmManager.update(message, with: { ($0 as AnyObject).setValue(NSNumber(value: end), forKey: "autoDeleteExpires") })
        }
        var heard: [String] = []
        let center = try XCTUnwrap(dataSource).notificationCenter
        let observer = center.addObserver(forName: .octAutoDeleteDidRemoveMessages, object: nil, queue: nil) { note in
            heard += note.userInfo?[kOCTAutoDeleteRemovedEventKeysKey] as? [String] ?? []
        }
        defer { center.removeObserver(observer) }
        chats.sweepAutoDelete()
        XCTAssertTrue(live.isInvalidated && privateText.isInvalidated && history.isInvalidated, "the three went")
        XCTAssertTrue(heard.contains(named[0]), "the live text by its id and its author's key: \(heard)")
        XCTAssertTrue(heard.contains(named[1]), "the private message by its row: \(heard)")
        XCTAssertTrue(heard.contains(named[2]), "the row of the history by its row: \(heard)")
        XCTAssertEqual(heard.count, 3)
    }

    func testTheNotificationsOfAnEventAreFound() {
        let delivered: [(identifier: String, userInfo: [AnyHashable: Any])] = [
            ("push", ["khq_ev": "t:" + hashA]),
            ("local", [AutoDeleteSweeper.eventUserInfoKey: "f:" + hashB]),
            ("other", ["khq_ev": "t:" + hashB]),
            ("plain", [:]),
        ]
        XCTAssertEqual(AutoDeleteSweeper.withdrawnIdentifiers(ofEvents: ["t:" + hashA, "f:" + hashB], delivered: delivered),
                       ["push", "local"])
        XCTAssertEqual(AutoDeleteSweeper.withdrawnIdentifiers(ofEvents: [], delivered: delivered), [])
    }

    func testWhatADeviceHoldsSurvivesItsJSON() throws {
        let timer = OCTAutoDeleteTimer(period: kOCTAutoDeleteMonth, version: 3, changer: .them, atMs: clock, byDefault: true)
        let changes = [OCTAutoDeleteChange(version: 2, period: kOCTAutoDeleteDay, atMs: clock - 5, changer: .me, byDefault: false),
                       OCTAutoDeleteChange(version: 3, period: kOCTAutoDeleteMonth, atMs: clock, changer: .them, byDefault: true)]
        let held = OCTAutoDeleteHeld(timer: timer, changes: changes, confirmed: NSNumber(value: false))
        let back = try XCTUnwrap(OCTAutoDeleteHeld.held(json: held.jsonString()))
        XCTAssertEqual(back.timer, timer)
        // Read by key: objcTox is in the app and in this bundle (OCTAutoDelete keepChanges).
        let fields = { (change: Any) -> [Int64] in
            ["version", "period", "atMs", "changer", "byDefault"].map {
                ((change as AnyObject).value(forKey: $0) as? NSNumber)?.int64Value ?? -1
            }
        }
        XCTAssertEqual(back.changes.map(fields), changes.map(fields))
        XCTAssertEqual(back.changes.map(fields).map { $0[4] }, [0, 1])
        XCTAssertEqual(back.confirmed?.boolValue, false)
        XCTAssertEqual(back.sentAtMs, 0, "none kept")
        // KHANDAQ (the audit of MSG-34, 2e): when toxcore took our change is kept with it; a value written before it
        // was kept reads with none, and a change sent back keeps none.
        let sent = held.sending(clock - 9000)
        XCTAssertEqual(OCTAutoDeleteHeld.held(json: sent.jsonString())?.sentAtMs, clock - 9000)
        XCTAssertEqual(OCTAutoDeleteHeld.held(json: "{\"period\": 3600, \"version\": 1}")?.sentAtMs, 0)
        XCTAssertEqual(OCTAutoDeleteHeld(timer: timer, changes: changes, confirmed: NSNumber(value: false), sentAtMs: 5)
                       .sending(0).sentAtMs, 0)
        XCTAssertNil(OCTAutoDeleteHeld.held(json: "{\"period\": 30, \"version\": 1}"), "a period no packet carries")
        XCTAssertNil(OCTAutoDeleteHeld.held(json: "nonsense"))
    }

    // MARK: - Helpers

    private func makeChat() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("auto-delete-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory

        let realmManager = try XCTUnwrap(try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("chat.realm"), encryptionKey: nil))
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "QA Mac"
        friend.publicKey = theirKey
        friend.friendNumber = friendNumber
        friend.capabilities2 = ""
        realmManager.add(friend)
        self.friend = friend
        chat = realmManager.getOrCreateChat(with: friend)
        self.realmManager = realmManager

        let tox = RecordingTox(ourKey: ourKey, friendKey: theirKey, friendNumber: friendNumber)
        let dataSource = AutoDeleteDataSource(tox: tox, realmManager: realmManager, friend: friend)
        let chats = try appClass("OCTSubmanagerChatsImpl", as: OCTSubmanagerChatsImpl.Type.self).init()
        chats.setValue(dataSource, forKey: "dataSource")
        chats.configure()
        let book = try XCTUnwrap(chats.autoDeleteBook)
        book.clock = { [weak self] in self?.clock ?? 0 }
        self.tox = tox
        self.dataSource = dataSource
        chatsObject = chats
    }

    // MARK: - A file still going (section 7)

    /// KHANDAQ (MSG-34, 16.12.2026): a word of progress of a file to the person that comes after its row went (its end,
    /// a delete for everyone or on this device) is dropped: the bar read the row Realm had deleted, and the app aborted.
    func testAWordOfProgressOfARowThatWentIsDropped() throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "walk.bin"
        file.fileType = .loading
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = try XCTUnwrap(chat).uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.messageFile = file
        realmManager.add(message)
        let bridge = ChatProgressBridge()
        var shown: [Float] = []
        bridge.updateProgress = { shown.append($0) }
        bridge.submanagerFiles(onProgressUpdate: 0.25, message: message)

        realmManager.removeMessages([message])
        XCTAssertTrue(message.isInvalidated)
        bridge.submanagerFiles(onProgressUpdate: 0.5, message: message)
        RunLoop.main.run(until: Date().addingTimeInterval(0.2))
        XCTAssertEqual(shown, [0.25], "only the word of the row that was there")
    }

    private func book() throws -> OCTAutoDeleteBook {
        return try XCTUnwrap(chatsObject?.autoDeleteBook)
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        return try GroupTestBed.appClass(name, as: type)
    }

    private func messageClass() throws -> AnyClass {
        return try appClass("OCTMessageAbstract", as: AnyClass.self)
    }

    private func date(_ ms: Int64) -> Date {
        return Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
    }

    private func sentHex() throws -> [String] {
        return try XCTUnwrap(tox).wire.filter { $0.hasPrefix("packet ") }.map { String($0.dropFirst("packet ".count)) }
    }

    private func endPacket(_ hash: String, sent: Int64, period: Int64) throws -> Data {
        return try XCTUnwrap(OCTAutoDelete.endPacket(kind: .text, anchor: try XCTUnwrap(OCTAutoDelete.anchor(hex: hash)),
                                                     sentSeconds: sent, period: period))
    }

    private func rows() throws -> [OCTMessageAbstract] {
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        let results = realmManager.objects(with: try messageClass(),
                                           predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
            .sortedResults(using: try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
                .chatOrderSortDescriptors(ascending: true))
        // Rows of the app's copy of the class, taken as they are (OwnCaptionOrderTests says why).
        return (0..<results.count).map { unsafeBitCast(results.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    /// The service lines of the chat: their key and period.
    private func lines() throws -> [String] {
        return try rows().compactMap { message in
            OCTAutoDeleteBook.linePayload(of: message).map {
                "\($0[kOCTAutoDeleteLinePayloadKey] as? String ?? "?") \(($0[kOCTAutoDeleteLinePeriodKey] as? NSNumber)?.int64Value ?? -1)"
            }
        }
    }

    private func lineTexts() throws -> [String] {
        return try rows().filter { $0.groupSystemMessage }.compactMap { $0.messageText?.text }
    }

    private func theirMessage(_ hash: String) throws -> OCTMessageAbstract? {
        return try rows().first { $0.senderUniqueIdentifier != nil && $0.messageText?.msgv3HashHex?.uppercased() == hash }
    }

    private func lastMessageText() throws -> String? {
        return try rows().last { !$0.groupSystemMessage }?.messageText?.text
    }

    /// The friend's connection as toxcore tells of it.
    private func connect(_ online: Bool) throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let friend = try XCTUnwrap(self.friend)
        realmManager.update(friend, with: { ($0 as AnyObject).setValue(online, forKey: "isConnected") })
        try XCTUnwrap(chatsObject).friendConnectionStatusChange(Notification(name: Notification.Name("change"), object: friend))
    }

    /// A text of ours, as ChatInputViewManager sends it; returned once stored.
    private func send(_ text: String) throws -> OCTMessageAbstract {
        let chats = try XCTUnwrap(chatsObject as AnyObject as? OCTSubmanagerChats)
        let chat = try XCTUnwrap(self.chat)
        let stored = expectation(description: "\(text) is stored")
        var message: OCTMessageAbstract?
        chats.sendMessage(to: chat, text: text, type: .normal, successBlock: { sent in
            message = sent
            stored.fulfill()
        }, failureBlock: { error in
            XCTFail("\(text) was not sent: \(String(describing: error))")
            stored.fulfill()
        })
        wait(for: [stored], timeout: 5)
        return try XCTUnwrap(message)
    }
}

/// Stands in for OCTTox: records each packet and text it is given, in the order given.
private final class RecordingTox: NSObject {
    private let lock = NSLock()
    private var recorded: [String] = []
    private let ourKey: String
    private let friendKey: String
    private let friendNumber: OCTToxFriendNumber

    init(ourKey: String, friendKey: String, friendNumber: OCTToxFriendNumber) {
        self.ourKey = ourKey
        self.friendKey = friendKey
        self.friendNumber = friendNumber
        super.init()
    }

    var wire: [String] {
        lock.lock()
        defer { lock.unlock() }
        return recorded
    }

    private func record(_ entry: String) {
        lock.lock()
        recorded.append(entry)
        lock.unlock()
    }

    @objc var publicKey: String {
        return ourKey
    }

    @objc(friendNumberWithPublicKey:error:)
    func friendNumber(withPublicKey publicKey: String, error: NSErrorPointer) -> OCTToxFriendNumber {
        return friendNumber
    }

    @objc(publicKeyFromFriendNumber:error:)
    func publicKey(fromFriendNumber number: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return number == friendNumber ? friendKey : nil
    }

    /// Whether toxcore takes a packet (false: as for a friend it has no link to).
    var takes = true

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        record("packet " + OCTAutoDelete.hex(bytes))
        return takes
    }

    @objc(sendMessageWithFriendNumber:type:message:msgv3HashHex:msgv3tssec:error:)
    func sendMessage(friendNumber: OCTToxFriendNumber, type: OCTToxMessageType, message: String, msgv3HashHex: String?,
                     msgv3tssec: UInt32, error: NSErrorPointer) -> OCTToxMessageId {
        record("text " + message)
        return 1
    }
}

/// What the chats submanager asks of OCTManager (OCTSubmanagerDataSource).
private final class AutoDeleteDataSource: NSObject {
    private let tox: RecordingTox
    private let realmManager: OCTRealmManager
    private let friends: FriendsStandIn
    let notificationCenter = NotificationCenter()

    init(tox: RecordingTox, realmManager: OCTRealmManager, friend: OCTFriend) {
        self.tox = tox
        self.realmManager = realmManager
        friends = FriendsStandIn(friend: friend)
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return true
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

    @objc func managerGetFriends() -> NSObject? {
        return friends
    }

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }

    @objc func managerGetChats() -> NSObject? {
        return nil
    }
}

private final class FriendsStandIn: NSObject {
    private let friend: OCTFriend

    init(friend: OCTFriend) {
        self.friend = friend
        super.init()
    }

    @objc(ensureFriendForFriendNumber:)
    func ensureFriend(forFriendNumber number: OCTToxFriendNumber) -> OCTFriend? {
        return friend
    }
}
