// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Security
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a text a push showed stands in its chat at
 once, as a row from a push, and the text that comes over Tox takes that row: one row, unread once, no second alert.
 Here in a profile of the test's own, with objcTox's chats submanager as Tox hands it the texts of a person: the row a
 kept preview puts in, the texts that take it by their hash or their words, the parts of one second, the row whose
 text does not come, the keys the profile took and for how long, the delete for everyone, the read receipt and the
 notifications. And what the push extension keeps for the app in the Keychain, and what the app does with it.
 PushRowsVectorsTests holds the rule itself to the cases the clients share.
 */
final class PushRowsTests: XCTestCase {
    // The preview fixtures of PushPreviewTests: this device's key, a contact and the key the two share.
    private let masterKey = bytes("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f")
    private let publicKey = PushRowBed.theirKey
    private let contactKey = bytes("76437c9f9a1e86d7731ab94a0b7329c55129122bd40e4f05c71c22a7b3d88e75")
    private let sentAt: TimeInterval = 1763571600

    private let hashA = String(repeating: "1A", count: 32)
    private let hashB = String(repeating: "2B", count: 32)
    private let hashC = String(repeating: "3C", count: 32)
    private let hashD = String(repeating: "4D", count: 32)
    private let hashE = String(repeating: "5E", count: 32)
    private let pidA = String(repeating: "0f", count: 16)
    private let pidB = String(repeating: "1e", count: 16)
    private let pidC = String(repeating: "2d", count: 16)
    private let pidD = String(repeating: "3c", count: 16)

    private var beds: [PushRowBed] = []

    override func tearDown() {
        let directories = beds.map { $0.directory }
        beds = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    // MARK: - A row from a push in its chat

    func testAKeptPreviewStandsInItsChatAsARowFromAPush() throws {
        let bed = try makeBed()
        let came = PushRowsTests.nowMs() - 30_000
        let ts = came / 1000 - 3600
        // The person's key as the extension kept it, in either case.
        XCTAssertEqual(bed.impl.putPushRow(friendPublicKey: publicKey.lowercased(), pid: pidA, eventKey: "t:" + hashA,
                                           body: "See you at six", ts: ts, plaintextBytes: 94, cameMs: came),
                       kOCTPushRowPutRow)
        var rows = try bed.rows()
        XCTAssertEqual(rows.count, 1)
        let row = try XCTUnwrap(rows.first)
        XCTAssertEqual(row.messageText?.text, "See you at six")
        XCTAssertEqual(row.messageText?.msgv3HashHex, hashA)
        XCTAssertEqual(row.messageText?.pushRow, OCTPushRowState.whole.rawValue)
        XCTAssertEqual(row.senderUniqueIdentifier, bed.friend.uniqueIdentifier)
        // At its own time, as a text of theirs written then that came late stands.
        XCTAssertEqual(row.tssent, TimeInterval(ts))
        XCTAssertEqual(row.sortTimestamp, TimeInterval(ts))
        XCTAssertEqual(row.shownDateInterval(), TimeInterval(ts))
        XCTAssertEqual(try bed.unread(), 1)
        XCTAssertEqual(bed.chat.lastMessage?.uniqueIdentifier, row.uniqueIdentifier)
        XCTAssertEqual(bed.chat.lastActivityDateInterval, row.dateInterval)

        // The relay sent it again and the extension kept it again: the chat holds it.
        XCTAssertEqual(bed.put(pid: pidB, hash: hashA, body: "See you at six", ts: ts, cameMs: came + 1000),
                       kOCTPushRowPutHeld)
        // Without h, the start of a long text, written after this phone's clock: it stands at when it came.
        let start = String(repeating: "a", count: 139) + "b"
        XCTAssertEqual(bed.put(pid: pidC, body: start, ts: came / 1000 + 3600, cameMs: came + 2000, bytes: 300),
                       kOCTPushRowPutRow)
        rows = try bed.rows()
        XCTAssertEqual(rows.count, 2)
        let cut = try XCTUnwrap(rows.last)
        XCTAssertEqual(cut.messageText?.text, start)
        XCTAssertEqual(cut.messageText?.pushRow, OCTPushRowState.cut.rawValue)
        XCTAssertNil(cut.messageText?.msgv3HashHex)
        XCTAssertEqual(cut.tssent, TimeInterval(came + 2000) / 1000, accuracy: 0.0005)
        XCTAssertEqual(try bed.unread(), 2)

        // Stale, saying nothing, or of no contact: nothing.
        XCTAssertEqual(bed.put(pid: pidD, body: "Old news", ts: came / 1000 - 49 * 3600, cameMs: came),
                       kOCTPushRowPutStale)
        XCTAssertEqual(bed.put(pid: pidD, body: " \n ", ts: ts, cameMs: came), kOCTPushRowPutEmpty)
        XCTAssertEqual(bed.impl.putPushRow(friendPublicKey: String(repeating: "C", count: 64), pid: pidD,
                                           eventKey: nil, body: "Who?", ts: ts, plaintextBytes: 80, cameMs: came),
                       kOCTPushRowPutNobody)
        XCTAssertEqual(try bed.rows().count, 2)
        XCTAssertEqual(try bed.unread(), 2)
    }

    func testATextTakesItsRowByItsHashInPlace() throws {
        let bed = try makeBed()
        let ts = PushRowsTests.nowMs() / 1000 - 3600
        XCTAssertEqual(bed.put(pid: pidA, hash: hashA, body: "See you at six", ts: ts,
                               cameMs: PushRowsTests.nowMs() - 60_000), kOCTPushRowPutRow)
        let row = try XCTUnwrap(try bed.rows().first)
        let identifier = row.uniqueIdentifier
        let cameHere = row.dateInterval

        bed.receive("See you at six", hash: hashA, second: ts)
        var rows = try bed.rows()
        XCTAssertEqual(rows.count, 1, "one row")
        let taken = try XCTUnwrap(rows.first)
        XCTAssertEqual(taken.uniqueIdentifier, identifier, "the row itself")
        XCTAssertEqual(taken.messageText?.pushRow, 0)
        XCTAssertEqual(taken.messageText?.text, "See you at six")
        XCTAssertEqual(taken.messageText?.msgv3HashHex, hashA)
        XCTAssertEqual(taken.tssent, TimeInterval(ts))
        XCTAssertEqual(taken.sortTimestamp, TimeInterval(ts), "a text that came late stands at its second")
        XCTAssertEqual(taken.dateInterval, cameHere, "it keeps when it came here: unread once")
        XCTAssertEqual(try bed.unread(), 1)
        XCTAssertEqual(bed.chat.lastMessage?.uniqueIdentifier, identifier)

        // A copy that comes again is today's copy; a preview of the text after it came puts nothing.
        bed.receive("See you at six", hash: hashA, second: ts)
        XCTAssertEqual(try bed.rows().count, 1)
        XCTAssertEqual(bed.put(pid: pidB, hash: hashA, body: "See you at six", ts: ts,
                               cameMs: PushRowsTests.nowMs()), kOCTPushRowPutHeld)

        // A row read before its text came stays read.
        XCTAssertEqual(bed.put(pid: pidC, hash: hashB, body: "ok", ts: ts + 1, cameMs: PushRowsTests.nowMs()),
                       kOCTPushRowPutRow)
        XCTAssertEqual(try bed.unread(), 2)
        bed.read()
        XCTAssertEqual(try bed.unread(), 0)
        bed.receive("ok", hash: hashB, second: ts + 1)
        rows = try bed.rows()
        XCTAssertEqual(rows.count, 2)
        XCTAssertEqual(rows.map { $0.messageText?.pushRow }, [0, 0])
        XCTAssertEqual(try bed.unread(), 0)
    }

    func testATextWithoutItsHashTakesARowByItsWords() throws {
        let bed = try makeBed()
        let ts = PushRowsTests.nowMs() / 1000 - 3600
        let came = PushRowsTests.nowMs() - 60_000
        // Lines are spaces: the preview said it on one line.
        XCTAssertEqual(bed.put(pid: pidA, body: "Wake  test one", ts: ts, cameMs: came), kOCTPushRowPutRow)
        bed.receive("Wake  test\r\none", hash: hashA, second: ts)
        var rows = try bed.rows()
        XCTAssertEqual(rows.count, 1)
        XCTAssertEqual(rows.first?.messageText?.text, "Wake  test\r\none")
        XCTAssertEqual(rows.first?.messageText?.msgv3HashHex, hashA)
        XCTAssertEqual(rows.first?.messageText?.pushRow, 0)

        // A cut row is taken by the whole text it is the start of.
        let whole = String(repeating: "word ", count: 60) + "end"
        let start = String(whole.prefix(Int(kOCTPushRowCharacters)))
        XCTAssertEqual(bed.put(pid: pidB, body: start, ts: ts + 10, cameMs: came, bytes: 500), kOCTPushRowPutRow)
        XCTAssertEqual(try bed.rows().last?.messageText?.pushRow, OCTPushRowState.cut.rawValue)
        bed.receive(whole, hash: hashB, second: ts + 10)
        rows = try bed.rows()
        XCTAssertEqual(rows.count, 2)
        XCTAssertEqual(rows.last?.messageText?.text, whole)
        XCTAssertEqual(rows.last?.messageText?.pushRow, 0)

        // A late preview without h of a text that came puts nothing, once: the next that says it is a row again.
        bed.receive("On my way", hash: hashC, second: ts + 20)
        XCTAssertEqual(bed.put(pid: pidC, body: "On my way", ts: ts + 20, cameMs: PushRowsTests.nowMs()),
                       kOCTPushRowPutCame)
        XCTAssertEqual(bed.put(pid: pidD, body: "On my way", ts: ts + 30, cameMs: PushRowsTests.nowMs()),
                       kOCTPushRowPutRow)
        XCTAssertEqual(try bed.rows().count, 4)
        XCTAssertEqual(try bed.unread(), 4)
    }

    func testThePartsOfOneSecondKeepTheirOrder() throws {
        let bed = try makeBed()
        let s0 = PushRowsTests.nowMs() / 1000 - 3600
        XCTAssertEqual(bed.put(pid: pidA, hash: hashC, body: "and the third part", ts: s0,
                               cameMs: PushRowsTests.nowMs() - 60_000), kOCTPushRowPutRow)
        bed.receive("The first part", hash: hashA, second: s0)
        bed.receive("the second part", hash: hashB, second: s0)
        bed.receive("and the third part", hash: hashC, second: s0)
        let rows = try bed.rows()
        XCTAssertEqual(rows.map { $0.messageText?.text }, ["The first part", "the second part", "and the third part"])
        XCTAssertEqual(rows.map { $0.messageText?.pushRow }, [0, 0, 0])
        XCTAssertEqual(try bed.unread(), 3)
        XCTAssertEqual(bed.chat.lastMessage?.messageText?.text, "and the third part")

        // Read before its text came, with nothing else unread, it stays read where it now stands.
        bed.receive("first", hash: hashD, second: s0 + 10)
        XCTAssertEqual(bed.put(pid: pidB, hash: hashE, body: "second", ts: s0 + 10, cameMs: PushRowsTests.nowMs()),
                       kOCTPushRowPutRow)
        bed.read()
        bed.receive("second", hash: hashE, second: s0 + 10)
        XCTAssertEqual(try bed.rows().suffix(2).map { $0.messageText?.text }, ["first", "second"])
        XCTAssertEqual(try bed.unread(), 0)
    }

    func testARowWhoseTextDoesNotComeGoesTwoMinutesAfterALaterText() throws {
        let bed = try makeBed()
        let s0 = PushRowsTests.nowMs() / 1000 - 3600
        XCTAssertEqual(bed.put(pid: pidA, hash: hashA, body: "Wait for me", ts: s0,
                               cameMs: PushRowsTests.nowMs() - 120_000), kOCTPushRowPutRow)
        bed.receive("Never mind", hash: hashB, second: s0 + 60)
        let later = try XCTUnwrap(try bed.rows().first { $0.messageText?.msgv3HashHex == hashB })
        let cameMs = Int64((later.dateInterval * 1000).rounded())
        bed.impl.sweepPushRows(atMs: cameMs + kOCTPushRowOrphanMs - 1)
        XCTAssertEqual(try bed.rows().map { $0.messageText?.text }, ["Wait for me", "Never mind"])
        bed.impl.sweepPushRows(atMs: cameMs + kOCTPushRowOrphanMs)
        XCTAssertEqual(try bed.rows().map { $0.messageText?.text }, ["Never mind"])

        // An earlier text leaves a row.
        XCTAssertEqual(bed.put(pid: pidB, hash: hashC, body: "Later words", ts: s0 + 120,
                               cameMs: PushRowsTests.nowMs()), kOCTPushRowPutRow)
        bed.receive("Earlier words", hash: hashD, second: s0 + 90)
        bed.impl.sweepPushRows(atMs: PushRowsTests.nowMs() + 3_600_000)
        XCTAssertEqual(try bed.rows().map { $0.messageText?.text }, ["Never mind", "Earlier words", "Later words"])
    }

    // MARK: - The keys the profile took

    func testADeleteForEveryoneMarksItsKeyAlsoWithoutARow() throws {
        let bed = try makeBed()
        let markA = kOCTPushRowMarkKeyPrefix + OCTPushRows.key(hash: hashA)
        XCTAssertNil(bed.realmManager.ngcValue(forKey: markA))
        // The delete came before its preview: no row, and the preview that comes after puts nothing.
        bed.deleteForEveryone(hashA)
        XCTAssertNotNil(bed.realmManager.ngcValue(forKey: markA))
        let ts = PushRowsTests.nowMs() / 1000 - 60
        XCTAssertEqual(bed.put(pid: pidA, hash: hashA, body: "See you at six", ts: ts, cameMs: PushRowsTests.nowMs()),
                       kOCTPushRowPutMarked)
        XCTAssertEqual(try bed.rows().count, 0)

        // A row from a push goes with its delete, and its preview again puts nothing.
        XCTAssertEqual(bed.put(pid: pidB, hash: hashB, body: "ok", ts: ts, cameMs: PushRowsTests.nowMs()),
                       kOCTPushRowPutRow)
        bed.deleteForEveryone(hashB)
        XCTAssertEqual(try bed.rows().count, 0)
        XCTAssertEqual(bed.put(pid: pidC, hash: hashB, body: "ok", ts: ts, cameMs: PushRowsTests.nowMs()),
                       kOCTPushRowPutMarked)
        XCTAssertEqual(try bed.rows().count, 0)
    }

    func testTheKeyOfATextCountsFor49Hours() throws {
        let bed = try makeBed()
        let ts = PushRowsTests.nowMs() / 1000 - 60
        // Deleted here after it came: its preview, kept a day later, puts nothing.
        bed.receive("See you at six", hash: hashA, second: ts)
        bed.realmManager.removeMessages(try bed.rows())
        let markA = try XCTUnwrap(Int64(try XCTUnwrap(bed.realmManager.ngcValue(forKey: kOCTPushRowMarkKeyPrefix
                                                                                + OCTPushRows.key(hash: hashA)))))
        let aDayOn = markA + 24 * 3_600_000
        XCTAssertEqual(bed.put(pid: pidA, hash: hashA, body: "See you at six", ts: aDayOn / 1000, cameMs: aDayOn),
                       kOCTPushRowPutMarked)

        bed.receive("ok", hash: hashB, second: ts)
        bed.realmManager.removeMessages(try bed.rows())
        let keyB = kOCTPushRowMarkKeyPrefix + OCTPushRows.key(hash: hashB)
        let markB = try XCTUnwrap(Int64(try XCTUnwrap(bed.realmManager.ngcValue(forKey: keyB))))
        bed.impl.sweepPushRows(atMs: markB + kOCTPushRowMarkMs - 1)
        XCTAssertNotNil(bed.realmManager.ngcValue(forKey: keyB))
        bed.impl.sweepPushRows(atMs: markB + kOCTPushRowMarkMs)
        XCTAssertNil(bed.realmManager.ngcValue(forKey: keyB), "forgotten 49 hours after it was taken")
        XCTAssertEqual(bed.put(pid: pidB, hash: hashB, body: "ok", ts: (markB + kOCTPushRowMarkMs) / 1000,
                               cameMs: markB + kOCTPushRowMarkMs), kOCTPushRowPutRow)
        // What a text said is kept as a digest, never in words.
        let values = bed.realmManager.ngcValues(withKeyPrefix: kOCTPushRowMarkKeyPrefix)
        XCTAssertFalse(values.isEmpty)
        XCTAssertFalse(values.keys.contains { $0.contains("six") || $0.contains("ok") })
    }

    // MARK: - No receipt, no second alert

    func testNoReadReceiptNamesARowFromAPush() throws {
        let bed = try makeBed()
        let ts = PushRowsTests.nowMs() / 1000 - 3600
        XCTAssertEqual(bed.put(pid: pidA, hash: hashA, body: "See you at six", ts: ts,
                               cameMs: PushRowsTests.nowMs() - 60_000), kOCTPushRowPutRow)
        bed.impl.reportSeen(in: bed.chat)
        XCTAssertNil(bed.friend.seenPendingPacket, "a row from a push is no text that came")
        XCTAssertEqual(bed.friend.seenReportedDateInterval, 0)

        // A text that came, then a newer row from a push: the receipt names the text.
        bed.receive("ok", hash: hashB, second: ts + 10)
        XCTAssertEqual(bed.put(pid: pidB, hash: hashC, body: "later", ts: ts + 20, cameMs: PushRowsTests.nowMs()),
                       kOCTPushRowPutRow)
        bed.impl.reportSeen(in: bed.chat)
        let packet = try XCTUnwrap(bed.friend.seenPendingPacket)
        XCTAssertNotNil(packet.range(of: try XCTUnwrap(OCTAutoDelete.anchor(hex: hashB))))
        XCTAssertNil(packet.range(of: try XCTUnwrap(OCTAutoDelete.anchor(hex: hashC))))
        XCTAssertNil(packet.range(of: try XCTUnwrap(OCTAutoDelete.anchor(hex: hashA))))
    }

    func testARowFromAPushAndTheTextThatTakesItAlertNothing() throws {
        let bed = try makeBed()
        let objects = OCTSubmanagerObjectsMock(realm: bed.realmManager.realm)
        var inserted: [String] = []
        var notified: [String] = []
        try withExtendedLifetime(objects) {
            var coordinator: NotificationCoordinator? = NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(),
                                                                                submanagerObjects: objects)
            coordinator?.messagesHeard = { change in
                inserted.append(contentsOf: change.inserted.compactMap { $0.uniqueIdentifier as String? })
                if let row = change.notified?.uniqueIdentifier {
                    notified.append(row)
                }
            }
            PushRowsTests.settle(0.3)
            let ts = PushRowsTests.nowMs() / 1000 - 3600
            XCTAssertEqual(bed.put(pid: pidA, hash: hashA, body: "See you at six", ts: ts,
                                   cameMs: PushRowsTests.nowMs() - 60_000), kOCTPushRowPutRow)
            let row: String = try XCTUnwrap(try bed.rows().first?.uniqueIdentifier)
            PushRowsTests.settle(0.5)
            bed.receive("See you at six", hash: hashA, second: ts)
            PushRowsTests.settle(0.5)
            XCTAssertFalse(inserted.contains(row), "the push showed it: the row is no new message")
            XCTAssertFalse(notified.contains(row))

            // A text no push told of is heard as before.
            bed.receive("And another", hash: hashB, second: ts + 5)
            let other: String = try XCTUnwrap(try bed.rows().first { $0.messageText?.msgv3HashHex == hashB }?.uniqueIdentifier)
            PushRowsTests.settle(until: { inserted.contains(other) }, timeout: 5)
            XCTAssertTrue(inserted.contains(other))
            XCTAssertFalse(inserted.contains(row))
            coordinator?.messagesHeard = nil
            coordinator = nil
        }
    }

    /// KHANDAQ (docs/SOUNDS.md rules 1 and 3): the row a push puts in with the app in front, where the system shows
    /// nothing of the push, is heard once as a message that comes, by the coordinator's rules: here the one it tells
    /// of, at the level Off, which still picks it (BeginCaptionRowsTests). A row of a preview kept before is heard for
    /// nothing, and so is the text that takes a row.
    func testTheRowOfAPushWithTheAppInFrontIsHeardOnceAndTheTextThatTakesItIsNot() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        PushRowStore.removeAll()
        defer { PushRowStore.removeAll() }
        let bed = try makeBed()
        let chats = try XCTUnwrap(bed.impl as AnyObject as? OCTSubmanagerChats)
        let rings = PushRowRings()
        let hearing = PushRowHearing(bed: bed, rings: rings)
        defer { hearing.stop() }
        let came = Date()
        let ts = Int64(came.timeIntervalSince1970) - 5
        // A preview the extension kept before, and the one of the push that comes now, with the app in front.
        let before = try sealedText("Earlier words", ts: ts - 60, eventKey: "t:" + hashB)
        XCTAssertTrue(PushRowStore.keep(userInfo: userInfo(before, pid: pidB), masterKey: masterKey,
                                        allowedSenders: bytes(publicKey), now: came.addingTimeInterval(-30)))
        let current = try sealedText("See you at six", ts: ts, eventKey: "t:" + hashA)
        XCTAssertTrue(PushRowStore.keep(userInfo: userInfo(current, pid: pidA), masterKey: masterKey,
                                        allowedSenders: bytes(publicKey), now: came))
        XCTAssertEqual(PushRowImport.importKept(into: chats, masterKey: masterKey, allowedSenders: bytes(publicKey),
                                                ringing: pidA, rings: rings),
                       [kOCTPushRowPutRow, kOCTPushRowPutRow])
        let rows = try bed.rows()
        let row: String = try XCTUnwrap(rows.first { $0.messageText?.msgv3HashHex == hashA }?.uniqueIdentifier)
        let earlier: String = try XCTUnwrap(rows.first { $0.messageText?.msgv3HashHex == hashB }?.uniqueIdentifier)
        PushRowsTests.settle(until: { hearing.heard.contains(row) }, timeout: 5)
        PushRowsTests.settle(0.5)
        XCTAssertEqual(hearing.heard, [row], "the row of the push in front is heard once")
        XCTAssertFalse(hearing.inserted.contains(earlier), "a row of a preview kept before is heard for nothing")
        XCTAssertTrue(rings.isEmpty)

        bed.receive("See you at six", hash: hashA, second: ts)
        PushRowsTests.settle(0.5)
        XCTAssertEqual(hearing.heard, [row], "the text that takes the row is heard for nothing")
        XCTAssertEqual(try bed.rows().count, 2)
    }

    /// The coordinator's side alone, without the push extension's store: a row expected to ring (PushRowRings, by its
    /// sender's key, its time and its words, as objcTox writes them) is heard once as it goes in; a row that goes in
    /// unexpected is heard for nothing.
    func testARowExpectedToRingIsHeardOnceAsItGoesInAndNoOtherIs() throws {
        let bed = try makeBed()
        let rings = PushRowRings()
        let hearing = PushRowHearing(bed: bed, rings: rings)
        defer { hearing.stop() }
        let came = PushRowsTests.nowMs()
        let ts = came / 1000 - 5
        rings.expect(PushRowRings.Row(sender: publicKey, timeMs: OCTPushRows.rowTimeMs(ts: ts, cameMs: came),
                                      words: "See you at six"))
        XCTAssertEqual(bed.put(pid: pidA, hash: hashA, body: "See you at six", ts: ts, cameMs: came), kOCTPushRowPutRow)
        let row: String = try XCTUnwrap(try bed.rows().first?.uniqueIdentifier)
        PushRowsTests.settle(until: { hearing.heard.contains(row) }, timeout: 5)
        XCTAssertEqual(hearing.heard, [row])
        XCTAssertTrue(rings.isEmpty)

        XCTAssertEqual(bed.put(pid: pidB, hash: hashB, body: "And another", ts: ts + 1, cameMs: came + 1_000),
                       kOCTPushRowPutRow)
        let other: String = try XCTUnwrap(try bed.rows()
            .first { $0.messageText?.msgv3HashHex == hashB }?.uniqueIdentifier)
        PushRowsTests.settle(0.5)
        XCTAssertEqual(hearing.heard, [row])
        XCTAssertFalse(hearing.inserted.contains(other))
    }

    /// The same push reaches the app in front both ways (didReceiveRemoteNotification and willPresent, AppDelegate):
    /// the first puts its row in and is heard, once; the second finds the row and is heard for nothing.
    func testTheSamePushBothWaysWithTheAppInFrontIsHeardOnce() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        PushRowStore.removeAll()
        defer { PushRowStore.removeAll() }
        let bed = try makeBed()
        let chats = try XCTUnwrap(bed.impl as AnyObject as? OCTSubmanagerChats)
        let rings = PushRowRings()
        let hearing = PushRowHearing(bed: bed, rings: rings)
        defer { hearing.stop() }
        let ts = Int64(Date().timeIntervalSince1970) - 5
        let push = userInfo(try sealedText("See you at six", ts: ts, eventKey: "t:" + hashA), pid: pidA)
        XCTAssertEqual(PushRowImport.take(userInfo: push, front: true, into: chats, masterKey: masterKey,
                                          allowedSenders: bytes(publicKey), rings: rings), [kOCTPushRowPutRow])
        XCTAssertEqual(PushRowImport.take(userInfo: push, front: true, into: chats, masterKey: masterKey,
                                          allowedSenders: bytes(publicKey), rings: rings), [kOCTPushRowPutHeld])
        let row: String = try XCTUnwrap(try bed.rows().first?.uniqueIdentifier)
        PushRowsTests.settle(until: { hearing.heard.contains(row) }, timeout: 5)
        PushRowsTests.settle(0.5)
        XCTAssertEqual(hearing.heard, [row], "one push, heard once")
        XCTAssertEqual(try bed.rows().count, 1)
        XCTAssertTrue(rings.isEmpty)
        XCTAssertTrue(PushRowStore.items().isEmpty)
    }

    /// A push that wakes the app behind it (front false): the system shows its notification and plays its sound (the
    /// push extension's); its row goes in, and the app is heard for nothing.
    func testTheRowOfAPushWithTheAppBehindIsHeardForNothingInTheApp() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        PushRowStore.removeAll()
        defer { PushRowStore.removeAll() }
        let bed = try makeBed()
        let chats = try XCTUnwrap(bed.impl as AnyObject as? OCTSubmanagerChats)
        let rings = PushRowRings()
        let hearing = PushRowHearing(bed: bed, rings: rings)
        defer { hearing.stop() }
        let ts = Int64(Date().timeIntervalSince1970) - 5
        let push = userInfo(try sealedText("See you at six", ts: ts, eventKey: "t:" + hashA), pid: pidA)
        XCTAssertEqual(PushRowImport.take(userInfo: push, front: false, into: chats, masterKey: masterKey,
                                          allowedSenders: bytes(publicKey), rings: rings), [kOCTPushRowPutRow])
        let row: String = try XCTUnwrap(try bed.rows().first?.uniqueIdentifier)
        PushRowsTests.settle(1)
        XCTAssertEqual(hearing.heard, [], "behind, the push is heard as the system shows it, and the app is silent")
        XCTAssertFalse(hearing.inserted.contains(row))
        XCTAssertTrue(rings.isEmpty)
    }

    /// A row that goes in is heard once, the first time it is asked, within the minute it waits; one that did not go in
    /// is forgotten; at most 16 wait, the oldest going first.
    func testTheRowsOfThePushesInFrontAreHeardOnceWithinAMinute() {
        let rings = PushRowRings()
        let row = PushRowRings.Row(sender: publicKey, timeMs: 1_000, words: "See you at six")
        let other = PushRowRings.Row(sender: publicKey, timeMs: 1_000, words: "See you at seven")
        rings.expect(row, now: 100)
        XCTAssertFalse(rings.take(other, now: 101))
        XCTAssertTrue(rings.take(row, now: 101))
        XCTAssertFalse(rings.take(row, now: 102), "once")
        XCTAssertTrue(rings.isEmpty)

        rings.expect(row, now: 100)
        rings.forget(row)
        XCTAssertFalse(rings.take(row, now: 101))

        rings.expect(row, now: 100)
        XCTAssertFalse(rings.take(row, now: 100 + PushRowRings.wait), "past the minute")

        for index in 0...PushRowRings.capacity {
            rings.expect(PushRowRings.Row(sender: publicKey, timeMs: Int64(index), words: "Salam"), now: 200)
        }
        XCTAssertFalse(rings.take(PushRowRings.Row(sender: publicKey, timeMs: 0, words: "Salam"), now: 201))
        XCTAssertTrue(rings.take(PushRowRings.Row(sender: publicKey, timeMs: Int64(PushRowRings.capacity),
                                                  words: "Salam"), now: 201))
    }

    /// Both ways a push reaches the app with it in front put the row that is heard: the notification shown in front
    /// (willPresent) and the wake (didReceiveRemoteNotification), whichever comes first; the other finds the row.
    func testAPushThatComesWithTheAppInFrontPutsTheRowThatIsHeard() throws {
        let app = try PushRowsTests.source("Antidote/AppDelegate.swift")
        XCTAssertTrue(app.contains("PushRowImport.shared.take(userInfo: userInfo, front: application.applicationState"
                                   + " == .active)"))
        XCTAssertTrue(app.contains("PushRowImport.shared.take(userInfo: userInfo, front: UIApplication.shared"
                                   + ".applicationState == .active)"))
        XCTAssertEqual(app.components(separatedBy: "PushRowImport.shared.take(").count - 1, 2)
    }

    func testABackupHoldsNoRowFromAPush() throws {
        let bed = try makeBed()
        let ts = PushRowsTests.nowMs() / 1000 - 3600
        XCTAssertEqual(bed.put(pid: pidA, hash: hashA, body: "See you at six", ts: ts,
                               cameMs: PushRowsTests.nowMs() - 60_000), kOCTPushRowPutRow)
        let row = try XCTUnwrap(try bed.rows().first)
        XCTAssertNil(ProfileBackupExport.row(of: row, chat: bed.chat, kind: .person, friend: bed.friend,
                                             manager: OCTManagerMock()), "a row from a push is no text to back up")
        // Its text takes it: the backup holds the text.
        bed.receive("See you at six", hash: hashA, second: ts)
        let taken = try XCTUnwrap(try bed.rows().first)
        let saved = try XCTUnwrap(ProfileBackupExport.row(of: taken, chat: bed.chat, kind: .person, friend: bed.friend,
                                                          manager: OCTManagerMock()))
        guard case .text(let words, _) = saved.content else {
            return XCTFail("the text is backed up as something else: \(saved.content)")
        }
        XCTAssertEqual(words, "See you at six")
    }

    func testTheMenuOfARowFromAPushOffersCopyOnly() {
        var facts = ChatMessageMenuFacts()
        facts.copied = .text("See you at six https://khandaq.org")
        facts.link = "https://khandaq.org"
        facts.canTranslate = true
        XCTAssertGreaterThan(ChatMessageMenu.items(for: facts).count, 1)
        facts.fromPush = true
        XCTAssertEqual(ChatMessageMenu.items(for: facts), [.copyText])
        facts.copied = .nothing
        XCTAssertEqual(ChatMessageMenu.items(for: facts), [])
    }

    // MARK: - The profile

    func testAProfileIsOfSchema61() throws {
        let bed = try makeBed()
        XCTAssertEqual(bed.realmManager.realm.configuration.schemaVersion, 61)
        // A text that came over Tox is no row from a push.
        bed.receive("Salam", hash: hashA, second: PushRowsTests.nowMs() / 1000 - 60)
        XCTAssertEqual(try bed.rows().first?.messageText?.pushRow, OCTPushRowState.none.rawValue)
    }

    func testThePreviewOfAWaitingTextSaysTheTextsOwnSecond() throws {
        let bed = try makeBed()
        let fields = bed.impl.pushPreviewFields(withKind: kOCTPushPreviewKindText, second: 1_798_761_600)
        XCTAssertEqual((fields["ts"] as? NSNumber)?.int64Value, 1_798_761_600)
        // Of anything without a second of its own (a call): now.
        let now = Date().timeIntervalSince1970
        let other = bed.impl.pushPreviewFields(withKind: kOCTPushPreviewKindText, second: 0)
        XCTAssertEqual(Double((other["ts"] as? NSNumber)?.int64Value ?? 0), now, accuracy: 5)

        // The newest text of ours that waits: its own second goes to its wake.
        try bed.storeOurText("hello", second: 1_798_761_000)
        let fact = try XCTUnwrap(bed.impl.wakeFacts(withKeys: []).first as? NSObject)
        XCTAssertEqual((fact.value(forKey: "waitingSecond") as? NSNumber)?.int64Value, 1_798_761_000)
        XCTAssertEqual(fact.value(forKey: "waitingText") as? String, "hello")
    }

    // MARK: - What the push extension keeps

    func testOnlyTheSealedPreviewOfATextOfAPersonIsKept() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        PushRowStore.removeAll()
        defer { PushRowStore.removeAll() }
        let now = Date(timeIntervalSince1970: sentAt + 60)
        let preview = try sealedText("Salam, see you at six", ts: Int64(sentAt), eventKey: "t:" + hashA)
        XCTAssertTrue(PushRowStore.keep(userInfo: userInfo(preview, pid: pidA), masterKey: masterKey,
                                        allowedSenders: bytes(publicKey), now: now))
        let items = PushRowStore.items()
        XCTAssertEqual(items.count, 1)
        XCTAssertEqual(items.first?.pid, pidA)
        XCTAssertEqual(items.first?.sender, publicKey)
        XCTAssertEqual(items.first?.cameMs, Int64((sentAt + 60) * 1000))
        XCTAssertEqual(items.first?.sealed, preview)
        // The Keychain holds the preview as it came, sealed, and never its words.
        let stored = PushRowsTests.storedValues()
        XCTAssertEqual(stored.count, 1)
        let value = String(decoding: stored.first ?? Data(), as: UTF8.self)
        XCTAssertTrue(value.contains(preview))
        XCTAssertFalse(value.contains("Salam"))
        XCTAssertFalse(value.contains("six"))

        // Kept once: the same preview again leaves the first as it is.
        PushRowStore.keep(userInfo: userInfo(preview, pid: pidA), masterKey: masterKey,
                          allowedSenders: bytes(publicKey), now: now.addingTimeInterval(5))
        XCTAssertEqual(PushRowStore.items().map { $0.cameMs }, [Int64((sentAt + 60) * 1000)])

        // Not kept: a group's preview, a stale one, one of a sender off the list, one this device's key does not open
        // (the second space's), one without its id.
        let group = try sealed(["k": "text", "b": "Salam", "n": "sailor", "g": "Book club",
                                "gid": String(repeating: "ab", count: 32), "ts": NSNumber(value: Int64(sentAt))])
        XCTAssertFalse(PushRowStore.keep(userInfo: userInfo(group, pid: pidB), masterKey: masterKey,
                                         allowedSenders: bytes(publicKey), now: now))
        XCTAssertFalse(PushRowStore.keep(userInfo: userInfo(preview, pid: pidB), masterKey: masterKey,
                                         allowedSenders: bytes(publicKey),
                                         now: Date(timeIntervalSince1970: sentAt + 49 * 3600)))
        XCTAssertFalse(PushRowStore.keep(userInfo: userInfo(preview, pid: pidB), masterKey: masterKey,
                                         allowedSenders: bytes(String(repeating: "22", count: 32)), now: now))
        XCTAssertFalse(PushRowStore.keep(userInfo: userInfo(preview, pid: pidB),
                                         masterKey: bytes(String(repeating: "42", count: 32)),
                                         allowedSenders: bytes(publicKey), now: now))
        XCTAssertFalse(PushRowStore.keep(userInfo: ["khq_pv": preview, "sender_pubkey": publicKey],
                                         masterKey: masterKey, allowedSenders: bytes(publicKey), now: now))
        XCTAssertEqual(PushRowStore.items().map { $0.pid }, [pidA])
    }

    func testTheKeptPreviewsAreFewAndOldOnesGo() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        PushRowStore.removeAll()
        defer { PushRowStore.removeAll() }
        let preview = try sealedText("Salam", ts: Int64(sentAt), eventKey: nil)
        let pids = (0..<4).map { String(repeating: "0", count: 31) + String($0) }
        for (index, pid) in pids.enumerated() {
            XCTAssertTrue(PushRowStore.keep(userInfo: userInfo(preview, pid: pid), masterKey: masterKey,
                                            allowedSenders: bytes(publicKey),
                                            now: Date(timeIntervalSince1970: sentAt + 60 + TimeInterval(index)),
                                            capacity: 3))
        }
        XCTAssertEqual(PushRowStore.items().map { $0.pid }, Array(pids.dropFirst()), "the oldest went")
        PushRowStore.remove(pid: pids[2])
        XCTAssertEqual(PushRowStore.items().map { $0.pid }, [pids[1], pids[3]])
        // 49 hours after it came here, a kept preview goes.
        let cameMs = Int64((sentAt + 61) * 1000)
        PushRowStore.removeExpired(now: Date(timeIntervalSince1970: TimeInterval(cameMs + kOCTPushRowMarkMs - 1) / 1000))
        XCTAssertEqual(PushRowStore.items().map { $0.pid }, [pids[1], pids[3]])
        PushRowStore.removeExpired(now: Date(timeIntervalSince1970: TimeInterval(cameMs + kOCTPushRowMarkMs) / 1000))
        XCTAssertEqual(PushRowStore.items().map { $0.pid }, [pids[3]])
    }

    // A Keychain item outlives the app, and the mark of an install in the app's defaults goes with it: at the first
    // start without the mark, the kept previews that came before the app was installed (the date its Documents were
    // made, which an update keeps) are of an install before and go, and those the extension kept since stay, as after
    // the update that brings the mark. Without that date all go. What waited 49 hours goes at every start.

    func testTheFirstStartAfterAnUpdateKeepsWhatTheExtensionKeptSinceTheInstall() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        PushRowStore.removeAll()
        defer { PushRowStore.removeAll() }
        try withDefaults { defaults in
            try keepTwo()
            PushRowImport.purgeAtStart(defaults: defaults, now: Date(timeIntervalSince1970: sentAt + 7300),
                                       installedAt: Date(timeIntervalSince1970: sentAt))
            XCTAssertEqual(PushRowStore.items().map { $0.pid }, [pidA, pidB])
            XCTAssertTrue(defaults.bool(forKey: PushRowImport.installedKey))
        }
    }

    func testTheFirstStartAfterAnInstallDropsWhatWaitedFromBeforeIt() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        PushRowStore.removeAll()
        defer { PushRowStore.removeAll() }
        try withDefaults { defaults in
            try keepTwo()
            // One kept in the very ms of the install is of this install.
            let installedAt = Date(timeIntervalSince1970: sentAt + 3600)
            let preview = try sealedText("Salam", ts: Int64(sentAt), eventKey: nil)
            XCTAssertTrue(PushRowStore.keep(userInfo: userInfo(preview, pid: pidC), masterKey: masterKey,
                                            allowedSenders: bytes(publicKey), now: installedAt))
            PushRowImport.purgeAtStart(defaults: defaults, now: Date(timeIntervalSince1970: sentAt + 7300),
                                       installedAt: installedAt)
            XCTAssertEqual(PushRowStore.items().map { $0.pid }, [pidC, pidB])
            XCTAssertTrue(defaults.bool(forKey: PushRowImport.installedKey))
        }
    }

    func testWithoutTheDateOfTheInstallEveryKeptPreviewGoesAtTheFirstStart() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        PushRowStore.removeAll()
        defer { PushRowStore.removeAll() }
        try withDefaults { defaults in
            try keepTwo()
            PushRowImport.purgeAtStart(defaults: defaults, now: Date(timeIntervalSince1970: sentAt + 7300),
                                       installedAt: nil)
            XCTAssertEqual(PushRowStore.items().count, 0)
            XCTAssertTrue(defaults.bool(forKey: PushRowImport.installedKey))
        }
    }

    func testWithTheMarkOnlyWhatWaited49HoursGoes() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        PushRowStore.removeAll()
        defer { PushRowStore.removeAll() }
        try withDefaults { defaults in
            defaults.set(true, forKey: PushRowImport.installedKey)
            try keepTwo()
            // A date of the install after both changes nothing once the mark is there.
            let later = Date(timeIntervalSince1970: sentAt + 10_000_000)
            PushRowImport.purgeAtStart(defaults: defaults, now: Date(timeIntervalSince1970: sentAt + 7300),
                                       installedAt: later)
            XCTAssertEqual(PushRowStore.items().map { $0.pid }, [pidA, pidB])
            PushRowImport.purgeAtStart(defaults: defaults, now: Date(timeIntervalSince1970: sentAt + 60 + 49 * 3600),
                                       installedAt: later)
            XCTAssertEqual(PushRowStore.items().map { $0.pid }, [pidB])
        }
    }

    func testTheFirstStartLongAfterTheInstallDropsWhatWaited49Hours() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        PushRowStore.removeAll()
        defer { PushRowStore.removeAll() }
        try withDefaults { defaults in
            try keepTwo()
            PushRowImport.purgeAtStart(defaults: defaults, now: Date(timeIntervalSince1970: sentAt + 60 + 49 * 3600),
                                       installedAt: Date(timeIntervalSince1970: sentAt))
            XCTAssertEqual(PushRowStore.items().map { $0.pid }, [pidB])
            XCTAssertTrue(defaults.bool(forKey: PushRowImport.installedKey))
        }
    }

    func testTheDateOfTheInstallIsThatOfTheAppsDocuments() throws {
        let installedAt = try XCTUnwrap(PushRowImport.installedAt())
        XCTAssertLessThanOrEqual(installedAt, Date())
        let documents = try XCTUnwrap(FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first)
        let attributes = try FileManager.default.attributesOfItem(atPath: documents.path)
        XCTAssertEqual(attributes[.creationDate] as? Date, installedAt)
    }

    /// Defaults of the test's own, gone after it.
    private func withDefaults(_ body: (UserDefaults) throws -> Void) throws {
        let suite = "push-rows-tests-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        try body(defaults)
    }

    /// The previews of pidA and pidB, kept as if they came 60 s and two hours after they were sent.
    private func keepTwo() throws {
        let preview = try sealedText("Salam", ts: Int64(sentAt), eventKey: nil)
        for (pid, after) in [(pidA, 60.0), (pidB, 7200.0)] {
            let came = Date(timeIntervalSince1970: sentAt + after)
            XCTAssertTrue(PushRowStore.keep(userInfo: userInfo(preview, pid: pid), masterKey: masterKey,
                                            allowedSenders: bytes(publicKey), now: came))
        }
    }

    func testADeletedProfileTakesEveryKeptPreview() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        PushRowStore.removeAll()
        defer {
            PushRowStore.removeAll()
            OCTPushPreview.resetAll()
        }
        let preview = try sealedText("Salam", ts: Int64(sentAt), eventKey: nil)
        XCTAssertTrue(PushRowStore.keep(userInfo: userInfo(preview, pid: pidA), masterKey: masterKey,
                                        allowedSenders: bytes(publicKey), now: Date(timeIntervalSince1970: sentAt + 60)))
        // What a deleted profile and the erase of the lock reset (AppCoordinator, LoginCoordinator, LockErase).
        OCTPushPreview.resetAll()
        XCTAssertEqual(PushRowStore.items().count, 0)
    }

    func testTheAppPutsEachKeptPreviewInItsChatAndDropsIt() throws {
        guard KeychainTestHost.isUsable() else {
            return
        }
        PushRowStore.removeAll()
        defer { PushRowStore.removeAll() }
        let bed = try makeBed()
        let chats = try XCTUnwrap(bed.impl as AnyObject as? OCTSubmanagerChats)
        let came = Date()
        let ts = Int64(came.timeIntervalSince1970) - 120
        let preview = try sealedText("See you at six", ts: ts, eventKey: "t:" + hashA)
        XCTAssertTrue(PushRowStore.keep(userInfo: userInfo(preview, pid: pidA), masterKey: masterKey,
                                        allowedSenders: bytes(publicKey), now: came))
        // One this device's key does not open (kept for the second space, or under a key since replaced): dropped.
        let foreign = try XCTUnwrap(OCTPushPreview.sealPlaintext(try XCTUnwrap(OCTPushPreview.plaintext(withFields: [
            "k": "text", "b": "Salam", "n": "sailor", "ts": NSNumber(value: ts),
        ])), key: bytes(String(repeating: "42", count: 32)), nonce: nil))
        XCTAssertTrue(PushRowStore.add(PushRowStore.Item(pid: pidB, sender: publicKey,
                                                         cameMs: Int64(came.timeIntervalSince1970 * 1000),
                                                         sealed: foreign)))
        XCTAssertEqual(PushRowStore.items().count, 2)

        let outcomes = PushRowImport.importKept(into: chats, masterKey: masterKey, allowedSenders: bytes(publicKey))
        XCTAssertEqual(outcomes.sorted(), [kOCTPushRowPutRow, PushRowImport.unopened].sorted())
        XCTAssertEqual(PushRowStore.items().count, 0)
        let rows = try bed.rows()
        XCTAssertEqual(rows.count, 1)
        XCTAssertEqual(rows.first?.messageText?.text, "See you at six")
        XCTAssertEqual(rows.first?.messageText?.msgv3HashHex, hashA)
        XCTAssertEqual(rows.first?.tssent, TimeInterval(ts))

        // The relay sent it again: it puts nothing, and goes.
        XCTAssertTrue(PushRowStore.keep(userInfo: userInfo(preview, pid: pidC), masterKey: masterKey,
                                        allowedSenders: bytes(publicKey), now: came.addingTimeInterval(1)))
        XCTAssertEqual(PushRowImport.importKept(into: chats, masterKey: masterKey, allowedSenders: bytes(publicKey)),
                       [kOCTPushRowPutHeld])
        XCTAssertEqual(PushRowStore.items().count, 0)
        XCTAssertEqual(try bed.rows().count, 1)
    }

    // MARK: - Helpers

    private func makeBed() throws -> PushRowBed {
        let bed = try PushRowBed()
        beds.append(bed)
        return bed
    }

    private func sealed(_ fields: [String: Any]) throws -> String {
        let plaintext = try XCTUnwrap(OCTPushPreview.plaintext(withFields: fields))
        return try XCTUnwrap(OCTPushPreview.sealPlaintext(plaintext, key: contactKey, nonce: nil))
    }

    private func sealedText(_ words: String, ts: Int64, eventKey: String?) throws -> String {
        var fields: [String: Any] = ["k": "text", "b": words, "n": "sailor", "ts": NSNumber(value: ts)]
        fields["h"] = eventKey
        return try sealed(fields)
    }

    /// A push's userInfo as the relay sends it.
    private func userInfo(_ preview: String, pid: String) -> [AnyHashable: Any] {
        return ["khq_pv": preview, "sender_pubkey": publicKey, "khq_pid": pid]
    }

    /// The data of every item of the push extension's store, as the Keychain holds it.
    private static func storedValues() -> [Data] {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: PushRowStore.service,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitAll,
        ]
        var found: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &found) == errSecSuccess else {
            return []
        }
        return found as? [Data] ?? []
    }

    /// A file of khandaq-ios in the checkout the tests were built from.
    private static func source(_ path: String) throws -> String {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .appendingPathComponent(path)
        return try String(contentsOf: url, encoding: .utf8)
    }

    static func nowMs() -> Int64 {
        return Int64((Date().timeIntervalSince1970 * 1000).rounded(.down))
    }

    static func settle(_ seconds: TimeInterval) {
        let end = Date().addingTimeInterval(seconds)
        while Date() < end {
            RunLoop.main.run(until: Date().addingTimeInterval(0.02))
        }
    }

    static func settle(until done: () -> Bool, timeout: TimeInterval) {
        let end = Date().addingTimeInterval(timeout)
        while !done() && Date() < end {
            RunLoop.main.run(until: Date().addingTimeInterval(0.02))
        }
    }
}

/// A notification coordinator on the messages of a bed, at the level Off, which still picks the row it tells of
/// (BeginCaptionRowsTests), with the rows of the pushes in front of its own (`rings`): the rows each change of the
/// messages inserted, and the rows it told of or rang for. stop() ends it and gives the level back.
private final class PushRowHearing {
    private static let levelKey = "user-info/notification-level"

    private(set) var inserted: [String] = []
    private(set) var heard: [String] = []
    private let objects: OCTSubmanagerObjectsMock
    private var coordinator: NotificationCoordinator?
    private let keptLevel: Any?

    init(bed: PushRowBed, rings: PushRowRings) {
        keptLevel = UserDefaults.standard.object(forKey: PushRowHearing.levelKey)
        UserDefaults.standard.set(NotifyLevel.off.rawValue, forKey: PushRowHearing.levelKey)
        objects = OCTSubmanagerObjectsMock(realm: bed.realmManager.realm)
        coordinator = NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects)
        coordinator?.pushRowRings = rings
        coordinator?.messagesHeard = { [weak self] change in
            self?.inserted.append(contentsOf: change.inserted.compactMap { $0.uniqueIdentifier as String? })
            for row in [change.notified, change.rung] {
                if let id = row?.uniqueIdentifier {
                    self?.heard.append(id)
                }
            }
        }
        PushRowsTests.settle(0.3)
    }

    func stop() {
        coordinator?.messagesHeard = nil
        coordinator = nil
        if let keptLevel = keptLevel {
            UserDefaults.standard.set(keptLevel, forKey: PushRowHearing.levelKey)
        } else {
            UserDefaults.standard.removeObject(forKey: PushRowHearing.levelKey)
        }
    }
}

/// A chat with one person in a profile of the test's own, and objcTox's chats submanager, with a stand-in for Tox.
private final class PushRowBed {
    /// The contact of PushPreviewTests, whose key the fixtures' previews are sealed with.
    static let theirKey = "7E5A6B1C2D3E4F50617283940A1B2C3D4E5F60718293A4B5C6D7E8F901122334"
    static let ourKey = String(repeating: "A", count: 64)

    let directory: URL
    let realmManager: OCTRealmManager
    let friend: OCTFriend
    let chat: OCTChat
    let impl: OCTSubmanagerChatsImpl
    let friendNumber: OCTToxFriendNumber = 7
    private let tox: PushRowTox
    private let dataSource: PushRowDataSource
    private let messageClass: AnyClass

    init() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("push-rows-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManager = try XCTUnwrap(try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("chat.realm"), encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "sailor"
        friend.publicKey = PushRowBed.theirKey
        friend.friendNumber = friendNumber
        friend.capabilities2 = ""
        realmManager.add(friend)
        chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let tox = PushRowTox(ourKey: PushRowBed.ourKey, friendKey: PushRowBed.theirKey, friendNumber: friendNumber)
        let dataSource = PushRowDataSource(tox: tox, realmManager: realmManager, friend: friend)
        let impl = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: OCTSubmanagerChatsImpl.Type.self).init()
        // The data source is weak: the bed keeps it.
        impl.setValue(dataSource, forKey: "dataSource")
        impl.configure()
        messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        self.realmManager = realmManager
        self.friend = friend
        self.tox = tox
        self.dataSource = dataSource
        self.impl = impl
    }

    /// A preview the app puts in, as the push extension kept it.
    @discardableResult
    func put(pid: String, hash: String? = nil, body: String, ts: Int64, cameMs: Int64, bytes: Int = 100) -> String {
        return impl.putPushRow(friendPublicKey: PushRowBed.theirKey, pid: pid, eventKey: hash.map { "t:" + $0 },
                               body: body, ts: ts, plaintextBytes: UInt(bytes), cameMs: cameMs)
    }

    /// A text of the person that comes now over Tox, written in `second`.
    func receive(_ text: String, hash: String?, second: Int64) {
        impl.tox(nil, friendMessage: text, type: .normal, friendNumber: friendNumber, msgv3HashHex: hash,
                 sendTimestamp: UInt32(second))
    }

    /// The person deletes one of their texts for everyone (packet 187).
    func deleteForEveryone(_ hash: String) {
        impl.tox(nil, friendMessageDeleteWithMsgv3Hash: hash, friendNumber: friendNumber)
    }

    /// The chat is read now.
    func read() {
        let now = Date().timeIntervalSince1970
        realmManager.update(chat, with: { ($0 as AnyObject).setValue(NSNumber(value: now), forKey: "lastReadDateInterval") })
    }

    /// A text of ours that waits for the person, written in `second`.
    func storeOurText(_ text: String, second: Int64) throws {
        let moment = TimeInterval(second)
        _ = try XCTUnwrap(realmManager.addMessage(withText: text, type: .normal, chat: chat, sender: nil, messageId: 1,
                                                  msgv3HashHex: nil, sentPush: false, tssent: UInt32(second),
                                                  tsrcvd: 0, sentDateInterval: moment))
    }

    /// The rows of the chat in its order.
    func rows() throws -> [OCTMessageAbstract] {
        let order = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
            .chatOrderSortDescriptors(ascending: true)
        let results = realmManager.objects(with: messageClass,
                                           predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
            .sortedResults(using: order)
        // Rows of the app's copy of the class, taken as they are (OwnCaptionOrderTests says why).
        return (0..<results.count).map { unsafeBitCast(results.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    /// The rows of the person the chat counts unread: those that came here after it was last read.
    func unread() throws -> Int {
        let lastRead = chat.lastReadDateInterval
        return try rows().filter { $0.senderUniqueIdentifier != nil && $0.dateInterval > lastRead }.count
    }
}

/// Stands in for OCTTox: our key, the person's number and key, and no link to send on.
private final class PushRowTox: NSObject {
    private let ourKey: String
    private let friendKey: String
    private let friendNumber: OCTToxFriendNumber

    init(ourKey: String, friendKey: String, friendNumber: OCTToxFriendNumber) {
        self.ourKey = ourKey
        self.friendKey = friendKey
        self.friendNumber = friendNumber
        super.init()
    }

    @objc var publicKey: String {
        return ourKey
    }

    /// Our own name, which a preview carries as `n` when there is one (OCTSubmanagerChatsImpl
    /// pushPreviewFieldsWithKind:second:, OCTTox userName): none here.
    @objc func userName() -> String? {
        return nil
    }

    /// No link: a read receipt waits in the friend's row (seenPendingPacket), where the test reads it.
    @objc(friendNumberWithPublicKey:error:)
    func friendNumber(withPublicKey publicKey: String, error: NSErrorPointer) -> OCTToxFriendNumber {
        return kOCTToxFriendNumberFailure
    }

    @objc(publicKeyFromFriendNumber:error:)
    func publicKey(fromFriendNumber number: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return number == friendNumber ? friendKey : nil
    }

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        return false
    }
}

/// What the chats submanager asks of OCTManager (OCTSubmanagerDataSource).
private final class PushRowDataSource: NSObject {
    private let tox: PushRowTox
    private let realmManager: OCTRealmManager
    private let friends: PushRowFriends
    private let notificationCenter = NotificationCenter()

    init(tox: PushRowTox, realmManager: OCTRealmManager, friend: OCTFriend) {
        self.tox = tox
        self.realmManager = realmManager
        friends = PushRowFriends(friend: friend)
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

private final class PushRowFriends: NSObject {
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

private func bytes(_ hex: String) -> Data {
    return PushPreviewCrypto.data(fromHex: hex) ?? Data()
}
