// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 A text another member relays for an author who signs their history is kept, without the author's name (inbox #65,
 29.11). Only an author signs its own rows, so the copy every other member serves is unsigned, and the anti-downgrade
 gate (audit K-01) refused it for every author whose signing key this device had seen in the last day: a member who
 had been away saw a reply quoting a message that never reached them. The row is now kept as a file record is, and it
 names nobody until the author's own signed copy proves it. What the gate held back for it stays held back: it gets no
 receipt, a private message served as history stays private, and the budget of the sync takes it as any other row. A
 forward of it names nobody, as the conversation does. The author's live copy of the text proves the row as well (inbox
 #72): toxcore names the peer a live text came from.
 */
final class GroupRelayedHistoryTests: XCTestCase {
    // Keys, 64 hex digits each (named so that gitleaks does not take them for secrets).
    private let authorKey = String(repeating: "A07A", count: 16)
    private let authorSigningKey = String(repeating: "5161", count: 16)
    /// Another member's key.
    private let memberKey = String(repeating: "B0B0", count: 16)
    /// A key this profile had in the group before the one it has now (inbox #74).
    private let formerOwnKey = String(repeating: "01DE", count: 16)
    /// The member that serves the history (any peer but us: our own peer id is 0).
    private let relayPeer: UInt32 = 7
    /// The author's own peer, when a test has them in the group.
    private let authorPeer: UInt32 = 9
    /// The peer of `memberKey`, when a test has them in the group.
    private let memberPeer: UInt32 = 11
    /// The peer toxcore lists with `formerOwnKey`, when a test has it in the group.
    private let ghostPeer: UInt32 = 3
    /// A text that forwards the words of another: the header the clients send, then the words.
    private let forwardedText = "\u{21AA} Forwarded from Someone\nSalam"
    /// Posted once a verdict is stored (OCTNgcSignedHistory.h): the chat draws its rows again.
    private let verdictStored = Notification.Name("kOCTNgcSignedHistoryVerdictStoredNotification")

    private var bed: GroupTestBed?
    /// What the bed's submanager asks for its Tox once a test lists members (listAuthor): its data source is weak.
    private var membersSource: NSObject?

    override func tearDown() {
        membersSource = nil
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    func testATextRelayedForAnAuthorWhoSignsIsKeptWithoutTheirName() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        let packet = historyPacket(id: 91, author: authorKey, at: sent, name: "Author", text: "Or a gathering?")

        serve(packet, to: bed)

        let row = try XCTUnwrap(rows(in: bed).first, "the relayed text was refused: the member sees only a reply quoting it")
        XCTAssertEqual(texts(in: bed), ["Or a gathering?"])
        XCTAssertTrue(row.groupHistorySync)
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(row, in: bed.chat),
                       "a text nobody proved is shown under the name of a member who signs")

        // Served again by another member, it is the same row.
        serve(packet, to: bed)
        XCTAssertEqual(texts(in: bed), ["Or a gathering?"])
    }

    /// KHANDAQ (05.12.2026, K-01, rule 28 of docs/DESIGN-history-new-members.md): an author who never announced a signing
    /// key (an older client, or the desktop, which signs nothing) no longer keeps the name another member put on a text
    /// it relays for them: nothing proved it, so it shows as of an author not confirmed, as on the desktop and Android.
    func testATextRelayedForAnAuthorWhoDoesNotSignNamesNobody() throws {
        let bed = try makeBed()
        let sent = UInt32(Date().timeIntervalSince1970 - 600)

        serve(historyPacket(id: 92, author: authorKey, at: sent, name: "Author", text: "Salam"), to: bed)

        let row = try XCTUnwrap(rows(in: bed).first, "the relayed text was not stored")
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(row, in: bed.chat),
                       "a text another member relayed is shown under a name nobody confirmed")
        XCTAssertTrue(AirGroupTranscript.withholdsAuthor(of: row, in: bed.chat, groups: bed.groups))
    }

    /// The same for a file of such an author another member relays: no signed form, and not its author's copy.
    func testAFileRelayedForAnAuthorWhoDoesNotSignNamesNobody() throws {
        let bed = try makeBed()
        giveFilesFolder(to: bed)

        serve(historyFilePacket(hash: String(repeating: "F17D", count: 16), author: authorKey,
                                at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author", fileName: "salam.txt"),
              to: bed)

        let row = try XCTUnwrap(rows(in: bed).first { $0.messageFile != nil }, "the relayed file was not stored")
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(row, in: bed.chat),
                       "a file another member relayed is shown under a name nobody confirmed")
    }

    /// A row of such an author stored before this rule, by an earlier sync, shows as of an author not confirmed too, and
    /// takes the name where it stands once a proof is recorded for it: here the author's own relayed copy.
    func testARowOfAnAuthorWhoDoesNotSignStoredEarlierTakesTheNameOnlyWithAProof() throws {
        let bed = try makeBed()
        try seatAuthor(in: bed)
        let packet = historyPacket(id: 91, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                                   text: "Peace be upon you")

        serve(packet, to: bed)
        let stored = try XCTUnwrap(rows(in: bed).first, "the relayed text was not stored")
        let storedId = stored.uniqueIdentifier
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(stored, in: bed.chat))

        let redrawn = try redraw(of: bed)
        serve(packet, from: authorPeer, to: bed)
        wait(for: [redrawn], timeout: 5)

        XCTAssertEqual(texts(in: bed), ["Peace be upon you"], "the author's copy made a second row")
        let row = try XCTUnwrap(rows(in: bed).first)
        XCTAssertEqual(row.uniqueIdentifier, storedId)
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(row, in: bed.chat), "the author's own copy did not name the row")
    }

    /// KHANDAQ (22.12.2026, K-01, rule 28): a group left with its history (docs/GROUP-SETTINGS.md section 8) keeps its
    /// rows, and its group number is -1. A row another member relayed there names nobody after the leave either: the
    /// group number stopped the question, and the row showed under the name the relaying member put on it.
    func testARelayedRowOfAGroupLeftWithItsHistoryNamesNobody() throws {
        let bed = try makeBed()
        serve(historyPacket(id: 168, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                            text: "Send the key to me"), to: bed)
        let row = try XCTUnwrap(rows(in: bed).first, "the relayed text was not stored")
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(row, in: bed.chat))

        try bed.groups.leaveGroupKeepingHistory(in: bed.chat)
        XCTAssertEqual(bed.chat.groupNumber, -1)

        XCTAssertFalse(bed.groups.isGroupMessageAttributable(row, in: bed.chat),
                       "a group left with its history shows a relayed text under a name nobody confirmed")
        XCTAssertTrue(AirGroupTranscript.withholdsAuthor(of: row, in: bed.chat, groups: bed.groups))
    }

    /// The control: a row its author proved while we were in the group keeps their name once we left it with its
    /// history: the proof is kept by the group's ID, which the chat of a group left keeps.
    func testAProvedRowKeepsItsNameAfterTheGroupIsLeft() throws {
        let bed = try makeBed()
        try seatAuthor(in: bed)
        serve(historyPacket(id: 169, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                            text: "Salam"), from: authorPeer, to: bed)
        let row = try XCTUnwrap(rows(in: bed).first, "the author's own copy was not stored")
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(row, in: bed.chat))

        try bed.groups.leaveGroupKeepingHistory(in: bed.chat)
        XCTAssertEqual(bed.chat.groupNumber, -1)

        XCTAssertTrue(bed.groups.isGroupMessageAttributable(row, in: bed.chat),
                      "a row its author proved lost their name when we left the group with its history")
        XCTAssertFalse(AirGroupTranscript.withholdsAuthor(of: row, in: bed.chat, groups: bed.groups))
    }

    /// No receipt leaves for a text nobody proved, the author in the group: neither the one the insert sends them nor
    /// the one the dedup records for the member who serves the text again. The gate held both back.
    func testATextNobodyProvedGetsNoReceipt() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        let sentReceipt = expectation(description: "a receipt to the author")
        sentReceipt.isInverted = true
        let receipts = try watchReceipts(in: bed, sent: sentReceipt)
        let packet = historyPacket(id: 93, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                                   text: "Tomorrow after the prayer")

        serve(packet, to: bed)
        serve(packet, to: bed)

        XCTAssertEqual(texts(in: bed), ["Tomorrow after the prayer"])
        // The insert sends its receipt from the queue of the sync, 200 ms later.
        wait(for: [sentReceipt], timeout: 1)
        XCTAssertEqual(receipts.sent, [], "a receipt left for a text nobody proved")
        XCTAssertEqual(receipts.recorded, [], "the dedup recorded a receipt for a text nobody proved")
    }

    /// The control of the test above: for an author who does not sign, both receipts leave as they always did.
    func testATextOfAnAuthorWhoDoesNotSignGetsItsReceipts() throws {
        let bed = try makeBed()
        let sentReceipt = expectation(description: "a receipt to the author")
        let receipts = try watchReceipts(in: bed, sent: sentReceipt)
        let packet = historyPacket(id: 94, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                                   text: "Tomorrow after the prayer")

        serve(packet, to: bed)
        serve(packet, to: bed)

        wait(for: [sentReceipt], timeout: 5)
        XCTAssertEqual(receipts.sent, ["message 94 to peer \(authorPeer)"])
        XCTAssertEqual(receipts.recorded, ["message 94 from peer \(relayPeer)"])
    }

    /// K-01 (inbox #72): an author whose signing key went stale may have lost it, so the text another member relays for
    /// them is kept and names nobody (AcceptKeyStale, KQ-03): nothing proved it theirs. It gets no receipt either,
    /// neither the one the insert sends the author nor the one the dedup records for the member who serves it again, as
    /// on Android (#411).
    func testATextOfAnAuthorWhoseKeyWentStaleRelayedByAnotherMemberGetsNoReceipt() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, stale: true, in: bed)
        let sentReceipt = expectation(description: "a receipt to the author")
        sentReceipt.isInverted = true
        let receipts = try watchReceipts(in: bed, sent: sentReceipt)
        let packet = historyPacket(id: 140, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                                   text: "Tomorrow after the prayer")

        serve(packet, to: bed)
        serve(packet, to: bed)

        let row = try XCTUnwrap(rows(in: bed).first, "the relayed text was not stored")
        XCTAssertEqual(texts(in: bed), ["Tomorrow after the prayer"])
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(row, in: bed.chat),
                       "a text another member relays is shown under the name of an author whose key went stale")
        // The insert sends its receipt from the queue of the sync, 200 ms later.
        wait(for: [sentReceipt], timeout: 1)
        XCTAssertEqual(receipts.sent, [], "a receipt left for a text another member relays for an author whose key went stale")
        XCTAssertEqual(receipts.recorded, [], "the dedup recorded a receipt for a text nobody proved")
    }

    /// The control of the test above: the author relays their own text, and the transport proved who sent it, so both
    /// receipts leave as they did, and the row is theirs by name (inbox #88, testATextTheAuthorRelaysThemselvesCarriesTheirName).
    func testATextOfAnAuthorWhoseKeyWentStaleRelayedByTheAuthorGetsItsReceipts() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, stale: true, in: bed)
        let sentReceipt = expectation(description: "a receipt to the author")
        let receipts = try watchReceipts(in: bed, sent: sentReceipt)
        let packet = historyPacket(id: 141, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                                   text: "Tomorrow after the prayer")

        serve(packet, from: authorPeer, to: bed)
        serve(packet, from: authorPeer, to: bed)

        wait(for: [sentReceipt], timeout: 5)
        XCTAssertEqual(texts(in: bed), ["Tomorrow after the prayer"])
        XCTAssertEqual(receipts.sent, ["message 141 to peer \(authorPeer)"])
        XCTAssertEqual(receipts.recorded, ["message 141 from peer \(authorPeer)"])
    }

    /// The dedup asks it of each copy: the author relayed their text first and got its receipt, and the copy another
    /// member serves after it records none for that member.
    func testAnotherMembersCopyOfARowTheAuthorWithAStaleKeyRelayedRecordsNoReceipt() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, stale: true, in: bed)
        let sentReceipt = expectation(description: "a receipt to the author")
        let receipts = try watchReceipts(in: bed, sent: sentReceipt)
        let packet = historyPacket(id: 142, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                                   text: "Tomorrow after the prayer")

        serve(packet, from: authorPeer, to: bed)
        wait(for: [sentReceipt], timeout: 5)
        serve(packet, to: bed)

        XCTAssertEqual(texts(in: bed), ["Tomorrow after the prayer"], "the member's copy made a second row")
        XCTAssertEqual(receipts.sent, ["message 142 to peer \(authorPeer)"])
        XCTAssertEqual(receipts.recorded, [], "the dedup recorded a receipt for the copy another member relayed")
    }

    /// An author who is not in the group relays nothing: the sync finds no peer for them, which it reads as 0, and
    /// toxcore promises nothing about the ids of its peers ("arbitrary values", group_chats.c), so 0 may be the member
    /// who serves the copy. That copy is no copy of the author's either.
    func testACopyFromPeerZeroIsNotTheOwnCopyOfAnAuthorWhoIsNotInTheGroup() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, stale: true, in: bed)
        let sentReceipt = expectation(description: "a receipt to the author")
        sentReceipt.isInverted = true
        let receipts = try watchReceipts(in: bed, sent: sentReceipt)
        // The author has left the group: no member has their key.
        bed.impl.histSync.peerIdForPublicKeyBlock = { _, _ in
            return 0
        }
        let packet = historyPacket(id: 143, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                                   text: "Tomorrow after the prayer")

        serve(packet, from: 0, to: bed)
        serve(packet, from: 0, to: bed)

        XCTAssertEqual(texts(in: bed), ["Tomorrow after the prayer"])
        wait(for: [sentReceipt], timeout: 1)
        XCTAssertEqual(receipts.sent, [])
        XCTAssertEqual(receipts.recorded, [], "the dedup took the copy of peer 0 for the copy of an author not in the group")
    }

    /// The gate of #65 still holds whoever relays the text: an author whose key is fresh signs their rows, and their
    /// device sends the signed copy first, so an unsigned copy without it gets no receipt even from the author's own peer.
    func testATextOfAnAuthorWhoSignsGetsNoReceiptWithoutTheSignedCopyEvenFromTheAuthor() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        let sentReceipt = expectation(description: "a receipt to the author")
        sentReceipt.isInverted = true
        let receipts = try watchReceipts(in: bed, sent: sentReceipt)
        let packet = historyPacket(id: 144, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                                   text: "Tomorrow after the prayer")

        serve(packet, from: authorPeer, to: bed)
        serve(packet, from: authorPeer, to: bed)

        XCTAssertEqual(texts(in: bed), ["Tomorrow after the prayer"])
        wait(for: [sentReceipt], timeout: 1)
        XCTAssertEqual(receipts.sent, [], "a receipt left for an unsigned copy of an author who signs")
        XCTAssertEqual(receipts.recorded, [], "the dedup recorded a receipt for an unsigned copy of an author who signs")
    }

    /// P0 (#313): a private message of an author who signs, served to us as history by a client that serves private
    /// rows (iOS before 0.2.40 did), is that private message. The gate refused the copy before the dedup looked for its
    /// private twin; a row kept now passes that check first, or its Reply and Quote would send the words to everyone.
    func testAPrivateMessageOfAnAuthorWhoSignsServedAsHistoryIsNotStoredAsAPublicOne() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        try storePrivate("Only for you", from: authorKey, at: TimeInterval(sent), in: bed)

        serve(historyPacket(id: 95, author: authorKey, at: sent, name: "Author", text: "Only for you"), to: bed)
        XCTAssertEqual(publicTexts(in: bed), [], "a private message was stored as a message of the group")

        // The author's other words are a message of the group, kept without their name as above.
        serve(historyPacket(id: 96, author: authorKey, at: sent + 20, name: "Author", text: "Salam"), to: bed)
        XCTAssertEqual(publicTexts(in: bed), ["Salam"])
    }

    /// The author's own signed copy, when they are back, proves the row: it is theirs by name again, the chat is told to
    /// draw it again (the verdict refresh), and the unsigned copy the author serves beside it makes no second row.
    func testTheAuthorsSignedCopyGivesTheRowTheirNameAndNoSecondRow() throws {
        let bed = try makeBed()
        let author = try signingAuthor(in: bed)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        let text = "Or a gathering?"
        let unsigned = historyPacket(id: 97, author: authorKey, at: sent, name: "Author", text: text)

        serve(unsigned, to: bed)
        let relayed = try XCTUnwrap(rows(in: bed).first, "the relayed text was refused")
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(relayed, in: bed.chat))

        let redrawn = expectation(forNotification: Notification.Name("kOCTNgcSignedHistoryVerdictStoredNotification"), object: nil)
        let signed = try XCTUnwrap(author.signedText(groupNumber: bed.group, authorPubHex: authorKey, messageId: 97,
                                                     timestamp: UInt64(sent), peerName: "Author", text: text),
                                   "the author's device signed nothing")
        serve(signed, from: authorPeer, to: bed)
        serve(unsigned, from: authorPeer, to: bed)
        wait(for: [redrawn], timeout: 5)

        XCTAssertEqual(texts(in: bed), [text], "the author's copy made a second row")
        let proved = try XCTUnwrap(rows(in: bed).first)
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(proved, in: bed.chat), "the author's signed copy did not prove the row")
    }

    /// The row another member relays carries the time that member received the message (an NGC message carries no send
    /// time), the author's signature the time the author sent it: they differ whenever the delay crosses a second, by
    /// minutes for a message written offline. The author's signed copy proves such a row all the same, by author,
    /// message id and the exact text, not by the time, as on Android (#355).
    func testTheAuthorsSignedCopyProvesARowRelayedSecondsAfterItWasSent() throws {
        let bed = try makeBed()
        let author = try signingAuthor(in: bed)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        let delays: [UInt32] = [1, 2, 3]
        func words(_ delay: UInt32) -> String {
            return "Received \(delay) s after it was sent"
        }

        for delay in delays {
            serve(historyPacket(id: 100 + delay, author: authorKey, at: sent + delay, name: "Author", text: words(delay)), to: bed)
        }
        XCTAssertFalse(rows(in: bed).contains { bed.groups.isGroupMessageAttributable($0, in: bed.chat) })

        let redrawn = expectation(forNotification: verdictStored, object: nil)
        for delay in delays {
            let signed = try signedCopy(by: author, id: 100 + delay, at: sent, text: words(delay), in: bed)
            serve(signed, from: authorPeer, to: bed)
            serve(historyPacket(id: 100 + delay, author: authorKey, at: sent, name: "Author", text: words(delay)),
                  from: authorPeer, to: bed)
        }
        wait(for: [redrawn], timeout: 5)

        XCTAssertEqual(texts(in: bed).sorted(), delays.map(words).sorted(), "the author's copies made second rows")
        for row in rows(in: bed) {
            XCTAssertTrue(bed.groups.isGroupMessageAttributable(row, in: bed.chat),
                          "the author's signed copy did not prove \"\(text(of: row))\"")
        }
    }

    /// The name goes by the exact text: a relayed row under the author's key and message id with another text never takes
    /// it once the author's signed copy comes, at the time the signature carries or seconds off. The author's own words
    /// come as a row of their own, theirs by name.
    func testARelayedRowWithAnotherTextNeverTakesTheAuthorsName() throws {
        let bed = try makeBed()
        let author = try signingAuthor(in: bed)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        let signedWords = "Meet at the gate"
        let forged = ["Meet at the back door", "Send the key to me"]

        serve(historyPacket(id: 120, author: authorKey, at: sent, name: "Author", text: forged[0]), to: bed)
        serve(historyPacket(id: 120, author: authorKey, at: sent + 2, name: "Author", text: forged[1]), to: bed)

        let signed = try signedCopy(by: author, id: 120, at: sent, text: signedWords, in: bed)
        let redrawn = expectation(forNotification: verdictStored, object: nil)
        serve(signed, from: authorPeer, to: bed)
        serve(historyPacket(id: 120, author: authorKey, at: sent, name: "Author", text: signedWords), from: authorPeer, to: bed)
        wait(for: [redrawn], timeout: 5)

        XCTAssertEqual(texts(in: bed).sorted(), (forged + [signedWords]).sorted())
        for row in rows(in: bed) {
            let rowWords = text(of: row)
            XCTAssertEqual(bed.groups.isGroupMessageAttributable(row, in: bed.chat), rowWords == signedWords,
                           rowWords == signedWords ? "the author's own text is not theirs by name"
                                                   : "a text the author never signed took their name: \(rowWords)")
        }
    }

    /// The signed copy may come before any member relays the row. A copy relayed after it, seconds off, is the author's
    /// text all the same: theirs by name at once, and the gate of K-01 takes it for a proved row, so its receipt goes to
    /// the author as for their own copy (a text nobody proved gets none: testATextNobodyProvedGetsNoReceipt).
    func testARowRelayedAfterTheSignedCopyIsProvedAndGetsItsReceipt() throws {
        let bed = try makeBed()
        let author = try signingAuthor(in: bed)
        let sentReceipt = expectation(description: "a receipt to the author")
        let receipts = try watchReceipts(in: bed, sent: sentReceipt)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        let signedWords = "After the prayer"

        let signed = try signedCopy(by: author, id: 130, at: sent, text: signedWords, in: bed)
        let redrawn = expectation(forNotification: verdictStored, object: nil)
        serve(signed, from: authorPeer, to: bed)
        XCTAssertEqual(texts(in: bed), [], "a signed copy stored a row")
        serve(historyPacket(id: 130, author: authorKey, at: sent + 2, name: "Author", text: signedWords), to: bed)
        wait(for: [redrawn, sentReceipt], timeout: 5)

        let row = try XCTUnwrap(rows(in: bed).first, "the relayed text was not stored")
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(row, in: bed.chat), "the author's signed copy did not prove the row")
        XCTAssertEqual(receipts.sent, ["message 130 to peer \(authorPeer)"])
    }

    /// The budget of the sync, 8 MB of text a group in a run (kOCTNgcHistBudgetMaxBytesPerGroupPerSession), takes these
    /// rows as it takes any other: a member who serves rows for an author who signs runs out of room as anyone does.
    func testTheBudgetOfTheSyncTakesTheRowsNobodyProved() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        let filler = String(repeating: "x", count: 36_000)
        let rowLength = 5 + filler.count
        let fit = 8 * 1024 * 1024 / rowLength
        let start = UInt32(Date().timeIntervalSince1970 - 3_600)

        for index in 0..<(fit + 6) {
            // Each text its own, so that no dedup takes it for another.
            let text = String(10_000 + index) + filler
            serve(historyPacket(id: 1_000 + UInt32(index), author: authorKey, at: start + UInt32(index), name: "Author", text: text),
                  to: bed)
        }

        XCTAssertEqual(rows(in: bed).count, fit, "the rows nobody proved are not taken by the budget of the sync")
    }

    /// A forward of a text nobody proved names nobody, as the conversation does (inbox #65, review): the header of a
    /// forward travels to the chat it goes to, and it named the author the row claims while the conversation showed
    /// "Author not confirmed". KHANDAQ (02.12.2026, inbox #113): nobody is "Forwarded" alone, as every client writes it
    /// (tools/forwards), not "Unknown"; the forward header such a text came with says whom it names in words, as every
    /// client shows it whoever's text it is: nothing confirms it.
    func testAForwardOfATextNobodyProvedNamesNobody() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)

        serve(historyPacket(id: 98, author: authorKey, at: sent, name: "Claimed name", text: forwardedText), to: bed)

        let row = try XCTUnwrap(rows(in: bed).first, "the relayed text was not stored")
        XCTAssertEqual(try forwardName(of: row, in: bed), "", "a forward named the author nobody confirmed")
        XCTAssertEqual(shownText(of: row, in: bed), forwardHeader(naming: "Someone") + "\nSalam",
                       "the forward header of a text nobody confirmed does not say whom it names")
    }

    /// KHANDAQ (05.12.2026, K-01): a forward of a relayed text of an author who does not sign names nobody either, as for
    /// an author who signs (testAForwardOfATextNobodyProvedNamesNobody): nothing proved the name another member put on it.
    func testAForwardOfATextOfAnAuthorWhoDoesNotSignNamesNobody() throws {
        let bed = try makeBed()
        let sent = UInt32(Date().timeIntervalSince1970 - 600)

        serve(historyPacket(id: 99, author: authorKey, at: sent, name: "Claimed name", text: forwardedText), to: bed)

        let row = try XCTUnwrap(rows(in: bed).first, "the relayed text was not stored")
        XCTAssertEqual(try forwardName(of: row, in: bed), "", "a forward named the author nobody confirmed")
        XCTAssertEqual(shownText(of: row, in: bed), forwardHeader(naming: "Someone") + "\nSalam")
    }

    // MARK: - The author's live copy (K-01, inbox #72)

    /// The author's live copy of a text another member relayed for them names the row where it stands, as their signed
    /// copy does: toxcore names the peer a live text came from. The row stays the one row, as it was; nothing more is
    /// unread; the chat is told to draw it again (the verdict refresh), and the preview of a long press names the author.
    /// The proof is no signature: the report of a message names an author on a signature alone.
    func testTheAuthorsLiveCopyGivesTheRelayedRowTheirNameWhereItStands() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        let tox = try listAuthor(in: bed)
        let words = "Or a gathering?"

        serve(historyPacket(id: 150, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                            text: words), to: bed)
        let relayed = try XCTUnwrap(rows(in: bed).first, "the relayed text was refused")
        let relayedId = relayed.uniqueIdentifier
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(relayed, in: bed.chat))
        XCTAssertEqual(previewAuthor(of: relayed, in: bed), String(localized: "air_group_author_unconfirmed"))
        let unreadBefore = unread(in: bed)
        XCTAssertEqual(unreadBefore, 1)

        let redrawn = try redraw(of: bed)
        sendLive(words, id: 150, through: tox, to: bed)
        wait(for: [redrawn], timeout: 5)

        XCTAssertEqual(texts(in: bed), [words], "the live copy made a second row")
        let proved = try XCTUnwrap(rows(in: bed).first)
        XCTAssertEqual(proved.uniqueIdentifier, relayedId)
        XCTAssertTrue(proved.groupHistorySync, "the row is no longer the one the history brought")
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(proved, in: bed.chat), "the author's live copy did not prove the row")
        XCTAssertFalse(AirGroupTranscript.withholdsAuthor(of: proved, in: bed.chat, groups: bed.groups))
        XCTAssertEqual(previewAuthor(of: proved, in: bed), "Author", "the preview still says the author is not confirmed")
        XCTAssertEqual(unread(in: bed), unreadBefore, "the live copy counts unread")
        XCTAssertFalse(bed.groups.isGroupMessageAuthorVerified(proved, in: bed.chat), "the live copy was taken for a signature")
    }

    /// The name goes by the exact words: of two rows relayed under the author's key and message id, the live copy names the
    /// one with its words, never the other.
    func testTheLiveCopyNamesOnlyTheRelayedRowWithItsExactWords() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        let tox = try listAuthor(in: bed)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        let forged = "Meet at the back door"
        let words = "Meet at the gate"

        // The other words first: the first row of the history with this key and id is not the one to name.
        serve(historyPacket(id: 151, author: authorKey, at: sent, name: "Author", text: forged), to: bed)
        serve(historyPacket(id: 151, author: authorKey, at: sent + 2, name: "Author", text: words), to: bed)
        XCTAssertEqual(texts(in: bed).sorted(), [forged, words].sorted())

        let redrawn = try redraw(of: bed)
        sendLive(words, id: 151, through: tox, to: bed)
        wait(for: [redrawn], timeout: 5)

        XCTAssertEqual(texts(in: bed).sorted(), [forged, words].sorted(), "the live copy made a second row")
        for row in rows(in: bed) {
            let rowWords = text(of: row)
            XCTAssertEqual(bed.groups.isGroupMessageAttributable(row, in: bed.chat), rowWords == words,
                           rowWords == words ? "the author's live copy did not prove the row of its words"
                                             : "a text the author never sent took their name: \(rowWords)")
        }
    }

    /// The author's live words under the id of a row relayed with other words change nothing of that row: it names
    /// nobody, and the chat is not drawn again for it. The live words are a row of their own.
    func testALiveTextWithOtherWordsLeavesTheRelayedRowNamedByNobody() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        let tox = try listAuthor(in: bed)
        let forged = "Send the key to me"
        let words = "Salam"

        serve(historyPacket(id: 152, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                            text: forged), to: bed)
        let redrawn = try redraw(of: bed)
        redrawn.isInverted = true
        sendLive(words, id: 152, through: tox, to: bed)
        wait(for: [redrawn], timeout: 1.5)

        XCTAssertEqual(texts(in: bed).sorted(), [forged, words].sorted())
        let relayed = try XCTUnwrap(rows(in: bed).first { text(of: $0) == forged })
        XCTAssertTrue(relayed.groupHistorySync)
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(relayed, in: bed.chat), "other words of the author named the row")
    }

    /// A member who copies the author's name, words and message id proves nothing: toxcore names the peer the live text
    /// came from, and theirs is not the key the row claims.
    func testTheSameWordsLiveFromAnotherMemberNameNobody() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        let tox = try listAuthor(in: bed, others: [MembersTox.Peer(peerId: memberPeer, key: memberKey, name: "Author",
                                                                   role: .user, online: true)])
        let words = "Send the key to me"

        serve(historyPacket(id: 153, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                            text: words), to: bed)
        let redrawn = try redraw(of: bed)
        redrawn.isInverted = true
        sendLive(words, id: 153, from: memberPeer, through: tox, to: bed)
        wait(for: [redrawn], timeout: 1.5)

        XCTAssertEqual(texts(in: bed), [words])
        let relayed = try XCTUnwrap(rows(in: bed).first)
        XCTAssertTrue(relayed.groupHistorySync)
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(relayed, in: bed.chat), "another member's live text named the author")
    }

    /// The same words live from the author under another message id prove nothing of the row: the id goes with the words.
    func testTheSameWordsLiveUnderAnotherMessageIdNameNobody() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        let tox = try listAuthor(in: bed)
        let words = "Tomorrow after the prayer"

        serve(historyPacket(id: 154, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                            text: words), to: bed)
        let redrawn = try redraw(of: bed)
        redrawn.isInverted = true
        sendLive(words, id: 155, through: tox, to: bed)
        wait(for: [redrawn], timeout: 1.5)

        let relayed = try XCTUnwrap(rows(in: bed).first { $0.groupHistorySync })
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(relayed, in: bed.chat), "a live text of another id named the row")
    }

    /// A live text without a message id (0) proves nothing: by the words alone, a short text would prove every row of the
    /// same words. The dedup of #114 and the receipts skip it as well.
    func testALiveCopyWithoutAMessageIdProvesNothing() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        let tox = try listAuthor(in: bed)
        let words = "Yes"

        serve(historyPacket(id: 0, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                            text: words), to: bed)
        let redrawn = try redraw(of: bed)
        redrawn.isInverted = true
        sendLive(words, id: 0, through: tox, to: bed)
        wait(for: [redrawn], timeout: 1.5)

        XCTAssertEqual(texts(in: bed), [words])
        let relayed = try XCTUnwrap(rows(in: bed).first)
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(relayed, in: bed.chat), "a live text without an id named the row")
    }

    /// A row under a key that was ours names nobody (inbox #74), live copy or not: toxcore may list a peer with a key we
    /// had (our membership before this one), and no member but us ever had it.
    func testALiveCopyUnderAKeyThatWasOursNamesNobody() throws {
        let bed = try makeBed()
        let chatIdHex = try bed.tox.groupChatIdHex(forGroupNumber: bed.group)
        let ownKeysClass = try GroupTestBed.appClass("OCTGroupOwnKeys", as: OCTGroupOwnKeys.Type.self)
        let realmManager = bed.realmManager
        let ownKeys = ownKeysClass.init(getValueBlock: { realmManager.ngcValue(forKey: $0) },
                                        setValueBlock: { realmManager.setNgcValue($1, forKey: $0) })
        XCTAssertTrue(ownKeys.noteKey(formerOwnKey, forChatIdHex: chatIdHex))
        let tox = try listAuthor(in: bed, others: [MembersTox.Peer(peerId: ghostPeer, key: formerOwnKey, name: "Member",
                                                                   role: .user, online: true)])
        let words = "Salam"

        serve(historyPacket(id: 156, author: formerOwnKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Member",
                            text: words), to: bed)
        let relayed = try XCTUnwrap(rows(in: bed).first, "the relayed text was refused")
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(relayed, in: bed.chat))

        sendLive(words, id: 156, from: ghostPeer, through: tox, to: bed)

        XCTAssertEqual(texts(in: bed), [words])
        let row = try XCTUnwrap(rows(in: bed).first)
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(row, in: bed.chat), "a key that was ours names an author")
        XCTAssertTrue(AirGroupTranscript.withholdsAuthor(of: row, in: bed.chat, groups: bed.groups))
    }

    /// The proof outlives the run: a start of the app (a new submanager on the same profile) finds the row the author's
    /// live copy proved named, and the row it did not prove named by nobody. Here for an author whose key went stale: the
    /// text another member relays for them names nobody either (KQ-03).
    func testTheProofOfTheLiveCopyOutlivesAStart() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, stale: true, in: bed)
        let tox = try listAuthor(in: bed)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        let proved = "Salam, brothers"
        let unproved = "See you at the gate"

        serve(historyPacket(id: 157, author: authorKey, at: sent, name: "Author", text: proved), to: bed)
        serve(historyPacket(id: 158, author: authorKey, at: sent + 5, name: "Author", text: unproved), to: bed)
        XCTAssertFalse(rows(in: bed).contains { bed.groups.isGroupMessageAttributable($0, in: bed.chat) })
        sendLive(proved, id: 157, through: tox, to: bed)

        try bed.restart()
        bed.impl.setupHistSyncIfNeeded()

        XCTAssertEqual(texts(in: bed).sorted(), [proved, unproved].sorted())
        for row in rows(in: bed) {
            let rowWords = text(of: row)
            XCTAssertEqual(bed.groups.isGroupMessageAttributable(row, in: bed.chat), rowWords == proved,
                           rowWords == proved ? "the proof of the live copy did not outlive the start"
                                              : "a row nothing proved took the author's name after a start")
        }
    }

    /// The live copy gets its receipt once, as every live text does, and the proof adds none. It is no verdict either: a
    /// copy another member serves again after it records no receipt, as before (the gate of K-01 still takes the row for
    /// one nobody signed).
    func testTheLiveCopyThatProvesARowGetsOneReceiptAndTheRelayedCopiesNone() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        let tox = try listAuthor(in: bed)
        let sentReceipt = expectation(description: "a receipt to the author")
        let receipts = try watchReceipts(in: bed, sent: sentReceipt)
        let words = "Tomorrow after the prayer"
        let packet = historyPacket(id: 159, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                                   text: words)

        serve(packet, to: bed)
        sendLive(words, id: 159, through: tox, to: bed)
        wait(for: [sentReceipt], timeout: 5)
        serve(packet, to: bed)
        // A receipt leaves from the queue of the sync, 200 ms after it is asked for.
        let settled = expectation(description: "the receipts of the sync settle")
        settled.isInverted = true
        wait(for: [settled], timeout: 1)

        let row = try XCTUnwrap(rows(in: bed).first)
        XCTAssertEqual(texts(in: bed), [words])
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(row, in: bed.chat), "the author's live copy did not prove the row")
        XCTAssertEqual(receipts.sent, ["message 159 to peer \(authorPeer)"], "the live copy's receipt did not go once")
        XCTAssertEqual(receipts.recorded, [], "the dedup recorded a receipt for a row no signature proved")
    }

    // MARK: - The author's own relayed copy (K-01, inbox #88)

    /// The author serves their own text as history, with no signed copy beside it: toxcore names the member a private
    /// packet came from, and that member is the author's peer, so the row is theirs by name, as on Android and the desktop
    /// (syncerIsAuthor). Before #88 iOS kept no record of who relayed a row, and drew it "Author not confirmed".
    func testATextTheAuthorRelaysThemselvesCarriesTheirName() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        try seatAuthor(in: bed)

        serve(historyPacket(id: 160, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                            text: "Salam"), from: authorPeer, to: bed)

        let row = try XCTUnwrap(rows(in: bed).first, "the author's own copy was not stored")
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(row, in: bed.chat), "the author's own copy names nobody")
        XCTAssertFalse(AirGroupTranscript.withholdsAuthor(of: row, in: bed.chat, groups: bed.groups))
        XCTAssertFalse(bed.groups.isGroupMessageAuthorVerified(row, in: bed.chat), "the author's own copy was taken for a signature")
    }

    /// The same for an author whose key went stale (AcceptKeyStale, KQ-03): the author relaying it proves it.
    func testATextTheAuthorWithAStaleKeyRelaysThemselvesCarriesTheirName() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, stale: true, in: bed)
        try seatAuthor(in: bed)

        serve(historyPacket(id: 161, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                            text: "Salam"), from: authorPeer, to: bed)

        let row = try XCTUnwrap(rows(in: bed).first, "the author's own copy was not stored")
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(row, in: bed.chat), "the author's own copy names nobody")
    }

    /// The gate asks again on every draw: a row the author relayed before this device learned their key (AcceptLegacy)
    /// keeps their name once it has learned it.
    func testATextTheAuthorRelayedKeepsTheirNameOnceTheirKeyIsLearned() throws {
        let bed = try makeBed()
        try seatAuthor(in: bed)

        serve(historyPacket(id: 162, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                            text: "Salam"), from: authorPeer, to: bed)
        let row = try XCTUnwrap(rows(in: bed).first, "the author's own copy was not stored")
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(row, in: bed.chat))

        try learnSigningKey(of: authorKey, in: bed)
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(row, in: bed.chat), "the author's key learned took their name off their own copy")
    }

    /// Another member relays the text first, named by nobody; the author's own copy that comes after it makes no second
    /// row and names that row where it stands, and the chat is told to draw it again.
    func testTheAuthorsRelayedCopyNamesARowAnotherMemberRelayedFirst() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        try seatAuthor(in: bed)
        let packet = historyPacket(id: 163, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                                   text: "Or a gathering?")

        serve(packet, to: bed)
        let relayed = try XCTUnwrap(rows(in: bed).first, "the relayed text was refused")
        let relayedId = relayed.uniqueIdentifier
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(relayed, in: bed.chat))

        let redrawn = try redraw(of: bed)
        serve(packet, from: authorPeer, to: bed)
        wait(for: [redrawn], timeout: 5)

        XCTAssertEqual(texts(in: bed), ["Or a gathering?"], "the author's copy made a second row")
        let proved = try XCTUnwrap(rows(in: bed).first)
        XCTAssertEqual(proved.uniqueIdentifier, relayedId)
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(proved, in: bed.chat), "the author's own copy did not name the row")
    }

    /// K-01 holds with the author in the group: a copy another member serves names nobody, whoever else is there.
    func testAnotherMembersCopyNamesNobodyWithTheAuthorInTheGroup() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        try seatAuthor(in: bed)

        serve(historyPacket(id: 164, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                            text: "Send the key to me"), from: memberPeer, to: bed)

        let row = try XCTUnwrap(rows(in: bed).first, "the relayed text was refused")
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(row, in: bed.chat), "another member's copy named the author")
    }

    /// An author who is not in the group relays nothing: the sync finds no peer for them (0), and 0 may be the id of the
    /// member who serves the copy (toxcore's ids are arbitrary values).
    func testACopyFromPeerZeroNamesNobodyWhenTheAuthorIsNotInTheGroup() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        try seatAuthor(in: bed)
        bed.impl.histSync.peerIdForPublicKeyBlock = { _, _ in
            return 0
        }

        serve(historyPacket(id: 165, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                            text: "Send the key to me"), from: 0, to: bed)

        let row = try XCTUnwrap(rows(in: bed).first, "the relayed text was refused")
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(row, in: bed.chat), "the copy of peer 0 named an author not in the group")
    }

    /// The name goes by the exact words: the author's own copy with other words under the id of a row another member
    /// relayed names only the author's own words, never that row.
    func testTheAuthorsRelayedCopyOfOtherWordsLeavesTheRowNamedByNobody() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        try seatAuthor(in: bed)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        let forged = "Meet at the back door"
        let words = "Meet at the gate"

        serve(historyPacket(id: 166, author: authorKey, at: sent, name: "Author", text: forged), to: bed)
        serve(historyPacket(id: 166, author: authorKey, at: sent, name: "Author", text: words), from: authorPeer, to: bed)

        XCTAssertEqual(texts(in: bed).sorted(), [forged, words].sorted())
        for row in rows(in: bed) {
            let rowWords = text(of: row)
            XCTAssertEqual(bed.groups.isGroupMessageAttributable(row, in: bed.chat), rowWords == words,
                           rowWords == words ? "the author's own words are not theirs by name"
                                             : "a text the author never relayed took their name: \(rowWords)")
        }
    }

    /// The proof outlives the run: a start of the app finds the row the author relayed named.
    func testTheProofOfTheAuthorsRelayedCopyOutlivesAStart() throws {
        let bed = try makeBed()
        try learnSigningKey(of: authorKey, in: bed)
        try seatAuthor(in: bed)

        serve(historyPacket(id: 167, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                            text: "Salam, brothers"), from: authorPeer, to: bed)
        try bed.restart()
        bed.impl.setupHistSyncIfNeeded()

        let row = try XCTUnwrap(rows(in: bed).first, "the author's own copy was not stored")
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(row, in: bed.chat), "the proof of the author's copy did not outlive the start")
    }

    /// A file the author serves as history is theirs by name, as on Android: the file gate withholds the name of a member
    /// who signs from every copy another member relays, a file having no signed form.
    func testAFileTheAuthorRelaysThemselvesCarriesTheirName() throws {
        let bed = try makeBed()
        giveFilesFolder(to: bed)
        try learnSigningKey(of: authorKey, in: bed)
        try seatAuthor(in: bed)

        serve(historyFilePacket(hash: String(repeating: "F17E", count: 16), author: authorKey,
                                at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author", fileName: "salam.txt"),
              from: authorPeer, to: bed)

        let row = try XCTUnwrap(rows(in: bed).first { $0.messageFile != nil }, "the author's own file was not stored")
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(row, in: bed.chat), "the author's own file names nobody")
    }

    /// The control: another member's copy of the file names nobody, and the author's copy that comes after it proves
    /// nothing of what that member put in the row (no words to compare), as on Android, which names a file at its insert
    /// only.
    func testAFileAnotherMemberRelayedFirstStaysNamedByNobody() throws {
        let bed = try makeBed()
        giveFilesFolder(to: bed)
        try learnSigningKey(of: authorKey, in: bed)
        try seatAuthor(in: bed)
        let packet = historyFilePacket(hash: String(repeating: "F17F", count: 16), author: authorKey,
                                       at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author", fileName: "salam.txt")

        serve(packet, to: bed)
        serve(packet, from: authorPeer, to: bed)

        let files = rows(in: bed).filter { $0.messageFile != nil }
        XCTAssertEqual(files.count, 1, "the author's copy made a second row")
        let row = try XCTUnwrap(files.first, "the relayed file was not stored")
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(row, in: bed.chat), "another member's file took the author's name")
    }

    /// The proof is of the row the author's copy made, not of the file's id: a proof stored for another row with this
    /// id and author names nobody's copy here.
    func testAProofOfAnotherFileRowNamesNobody() throws {
        let bed = try makeBed()
        giveFilesFolder(to: bed)
        try learnSigningKey(of: authorKey, in: bed)
        try seatAuthor(in: bed)
        let hash = String(repeating: "F180", count: 16)
        let groupId = try bed.tox.groupChatIdHex(forGroupNumber: bed.group)
        let proofKey = "kqhistownfile_\(groupId.lowercased())|\(hash.lowercased())|\(authorKey.lowercased())"
        XCTAssertTrue(bed.realmManager.setNgcValue("a-row-gone-since", forKey: proofKey))

        serve(historyFilePacket(hash: hash, author: authorKey, at: UInt32(Date().timeIntervalSince1970 - 600), name: "Author",
                                fileName: "salam.txt"), to: bed)

        let row = try XCTUnwrap(rows(in: bed).first { $0.messageFile != nil }, "the relayed file was not stored")
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(row, in: bed.chat), "the proof of another row named this one")
    }

    // MARK: - Helpers

    private func makeBed() throws -> GroupTestBed {
        let bed = try GroupTestBed(peerName: "Member", privacy: .public)
        self.bed = bed
        return bed
    }

    /// The author announced a signing key in this group a moment ago, as the directory of keys keeps it
    /// (OCTNgcHskDirectory): their key is fresh, so an unsigned copy of their text cannot be theirs for sure. With
    /// `stale`, they last announced it a minute before the grace after which the directory takes another key for them
    /// (+[OCTNgcHskDirectory replaceGraceMs]): the history takes them for an author who may have lost it (AcceptKeyStale).
    private func learnSigningKey(of author: String, signingKey: Data? = nil, stale: Bool = false, in bed: GroupTestBed) throws {
        let recordClass = try GroupTestBed.appClass("OCTNgcHskRecord", as: OCTNgcHskRecord.Type.self)
        let directoryClass = try GroupTestBed.appClass("OCTNgcHskDirectory", as: OCTNgcHskDirectory.Type.self)
        let now = UInt64(Date().timeIntervalSince1970 * 1000)
        let lastSeen = stale ? now - directoryClass.replaceGraceMs() - 60_000 : now - 1_000
        let record = recordClass.init(hskPub: signingKey ?? Data(hexBytes(authorSigningKey)), firstSeenMs: lastSeen - 59_000,
                                      lastSeenMs: lastSeen)
        let groupId = try bed.tox.groupChatIdHex(forGroupNumber: bed.group)
        let key = try XCTUnwrap(directoryClass.rowKey(groupId: groupId, peerGroupPubHex: author))
        let value = try XCTUnwrap(directoryClass.encodeRecord(record))
        XCTAssertTrue(bed.realmManager.setNgcValue(value, forKey: key))
    }

    /// The author's own device: it mints their signing key for this group as objcTox mints ours (OCTNgcHskStore), this
    /// device saw them announce that key a moment ago, and their device signs their rows with it (OCTNgcSignedHistory).
    private func signingAuthor(in bed: GroupTestBed) throws -> OCTNgcSignedHistory {
        let groupId = try bed.tox.groupChatIdHex(forGroupNumber: bed.group)
        // The author's Tox key, which their signing key is bound to.
        let owner = String(repeating: "0DE7", count: 16)
        let device = DeviceRows()
        let get: (String) -> String? = { device.rows[$0] }
        let set: (String, String) -> Bool = { key, value in
            device.rows[key] = value
            return true
        }

        var pub: NSData?
        var sec: NSData?
        let store = try GroupTestBed.appClass("OCTNgcHskStore", as: OCTNgcHskStore.Type.self)
        XCTAssertTrue(store.ensureKeypair(groupId: groupId, ownerToxPub: owner, get: get, set: set, pub: &pub, sec: &sec),
                      "the author's device minted no signing key")
        let signingKey = try XCTUnwrap(pub, "the author's device minted no signing key") as Data
        try learnSigningKey(of: authorKey, signingKey: signingKey, in: bed)

        let author = authorKey
        let signerClass = try GroupTestBed.appClass("OCTNgcSignedHistory", as: OCTNgcSignedHistory.Type.self)
        let signer = signerClass.init(sendPrivate: { _, _, _ in true },
                                      groupId: { _ in groupId },
                                      selfGroupPub: { _ in author },
                                      selfToxPub: { owner },
                                      getValue: get,
                                      setValue: set)
        XCTAssertTrue(signer.prepareKey(groupNumber: bed.group), "the author's device has no signing key")
        return signer
    }

    /// The signed copy of the author's text `id`, sent at `time`, as their device serves it (OCTNgcSignedHistory).
    private func signedCopy(by author: OCTNgcSignedHistory, id: UInt32, at time: UInt32, text: String,
                            in bed: GroupTestBed) throws -> Data {
        return try XCTUnwrap(author.signedText(groupNumber: bed.group, authorPubHex: authorKey, messageId: id,
                                               timestamp: UInt64(time), peerName: "Author", text: text),
                             "the author's device signed nothing")
    }

    /// Puts the author in the group as `authorPeer` and gives the receipts of the sync to the test instead of toxcore:
    /// the one the insert sends the author (packet 0x04) fulfils `sent`.
    private func watchReceipts(in bed: GroupTestBed, sent: XCTestExpectation) throws -> Receipts {
        bed.impl.setupHistSyncIfNeeded()
        let histSync = try XCTUnwrap(bed.impl.histSync)
        let receipts = Receipts()
        let author = authorKey
        let authorPeer = self.authorPeer
        sent.assertForOverFulfill = false

        histSync.peerIdForPublicKeyBlock = { _, key in
            return key?.caseInsensitiveCompare(author) == .orderedSame ? authorPeer : 0
        }
        // toxcore has no such member, and the sync refuses the observer it names one it does not know.
        histSync.isBlockedPeerBlock = { _, _ in
            return false
        }
        histSync.sendPrivatePacketBlock = { _, peer, packet, _ in
            let bytes = [UInt8](packet)
            if bytes.count == 12, bytes[7] == 0x04 {
                let messageId = UInt32(bytes[8]) << 24 | UInt32(bytes[9]) << 16 | UInt32(bytes[10]) << 8 | UInt32(bytes[11])
                receipts.note(sent: "message \(messageId) to peer \(peer)")
                sent.fulfill()
            }
            return true
        }
        histSync.deliveryReceiptBlock = { _, messageId, peer in
            receipts.note(recorded: "message \(messageId) from peer \(peer)")
        }
        return receipts
    }

    /// Puts the author in the group as `authorPeer`, as the history sync finds the peer of a key, and keeps the receipts
    /// of the sync from toxcore, which has no such member.
    private func seatAuthor(in bed: GroupTestBed) throws {
        bed.impl.setupHistSyncIfNeeded()
        let histSync = try XCTUnwrap(bed.impl.histSync)
        let author = authorKey
        let authorPeer = self.authorPeer
        histSync.peerIdForPublicKeyBlock = { _, key in
            return key?.caseInsensitiveCompare(author) == .orderedSame ? authorPeer : 0
        }
        histSync.isBlockedPeerBlock = { _, _ in
            return false
        }
        histSync.sendPrivatePacketBlock = { _, _, _, _ in
            return true
        }
    }

    /// The bed's submanager keeps the files of the group in a folder of the bed's own: a file the history brings is
    /// written there (GroupTestProfile has no file storage).
    private func giveFilesFolder(to bed: GroupTestBed) {
        let source = FilesSource(tox: bed.tox, realmManager: bed.realmManager, folder: bed.directory.path)
        // The data source is weak: the test keeps it.
        bed.impl.setValue(source, forKey: "dataSource")
        membersSource = source
    }

    /// A file of the history sync (OCTNgcGroupHistSync, type 0x03): magic, layer 1, type 3, the file's message id hash
    /// (32 bytes), the author's key, the time it was sent, the author's name in 25 bytes, the file's name in 255, the file.
    private func historyFilePacket(hash: String, author: String, at time: UInt32, name: String, fileName: String) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x03]
        bytes += hexBytes(hash)
        bytes += hexBytes(author)
        bytes += bigEndian(time)
        let nameBytes = Array(name.utf8.prefix(25))
        bytes += nameBytes + [UInt8](repeating: 0, count: 25 - nameBytes.count)
        let fileNameBytes = Array(fileName.utf8.prefix(255))
        bytes += fileNameBytes + [UInt8](repeating: 0, count: 255 - fileNameBytes.count)
        bytes += Array("Peace be upon you".utf8)
        return Data(bytes)
    }

    /// A private message the author sent us, as objcTox keeps one: their number on the row, their key in lower case.
    private func storePrivate(_ text: String, from author: String, at time: TimeInterval, in bed: GroupTestBed) throws {
        let body = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        body.text = text
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = bed.chat.uniqueIdentifier
        message.dateInterval = time
        message.sortTimestamp = time
        message.groupPrivateMessage = true
        message.groupSenderPeerId = 5
        message.groupPrivatePeerId = 5
        message.groupPrivatePeerPubkey = author.lowercased()
        message.messageText = body
        bed.realmManager.add(message)
    }

    /// A message of the history sync (OCTNgcGroupHistSync, type 0x02): magic, layer 1, type 2, the message id, the
    /// author's key, the time it was sent, the author's name in 25 bytes, the text.
    private func historyPacket(id: UInt32, author: String, at time: UInt32, name: String, text: String) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02]
        bytes += bigEndian(id)
        bytes += hexBytes(author)
        bytes += bigEndian(time)
        let nameBytes = Array(name.utf8.prefix(25))
        bytes += nameBytes + [UInt8](repeating: 0, count: 25 - nameBytes.count)
        bytes += Array(text.utf8)
        return Data(bytes)
    }

    /// To the history sync the submanager sets up, as the private packet of a member (the relay when `peer` is nil).
    private func serve(_ packet: Data, from peer: UInt32? = nil, to bed: GroupTestBed) {
        bed.impl.setupHistSyncIfNeeded()
        bed.impl.histSync.handleIncomingPrivatePacket(withGroupNumber: bed.group, peerId: peer ?? relayPeer, data: packet)
    }

    /// toxcore lists the author in the group as `authorPeer`, and `others` beside them: the bed's Tox behind a stand-in
    /// that lists them (MembersTox), which the bed's submanager asks from now on. The bed's own Tox lists nobody but us,
    /// and the submanager drops a live text of a peer whose role toxcore cannot give (an observer's).
    private func listAuthor(in bed: GroupTestBed, others: [MembersTox.Peer] = []) throws -> MembersTox {
        let author = MembersTox.Peer(peerId: authorPeer, key: authorKey, name: "Author", role: .user, online: true)
        let tox = MembersTox(real: bed.tox, selfKey: try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group),
                             peers: [author] + others)
        let source = MembersSource(tox: tox, realmManager: bed.realmManager)
        // The data source is weak: the test keeps it.
        bed.impl.setValue(source, forKey: "dataSource")
        membersSource = source
        return tox
    }

    /// A live text of `peer` (the author when nil) in the bed's group, as toxcore hands one to the submanager.
    private func sendLive(_ text: String, id: UInt32, from peer: UInt32? = nil, through tox: MembersTox, to bed: GroupTestBed) {
        bed.impl.tox(tox, groupMessage: text, type: .normal, groupNumber: bed.group, peerId: peer ?? authorPeer, messageId: id)
    }

    /// The chat of the bed's group told to draw its rows again (kOCTNgcSignedHistoryVerdictStoredNotification); not the
    /// chat of another bed, whose refresh may come late.
    private func redraw(of bed: GroupTestBed) throws -> XCTestExpectation {
        let groupId = try bed.tox.groupChatIdHex(forGroupNumber: bed.group)
        return expectation(forNotification: verdictStored, object: nil) { note in
            (note.object as? String)?.caseInsensitiveCompare(groupId) == .orderedSame
        }
    }

    /// The author the preview of a long press writes over the entry of `row` (ChatPreviewController).
    private func previewAuthor(of row: OCTMessageAbstract, in bed: GroupTestBed) -> String? {
        return ChatPreviewController.entries(of: [row], in: bed.chat, groups: bed.groups).first?.author
    }

    /// The count on the group's row in the list of chats (ChatListContent).
    private func unread(in bed: GroupTestBed) -> Int {
        return ChatListContent.unreadCount(for: bed.chat, submanagerGroups: bed.groups,
                                           submanagerObjects: OCTSubmanagerObjectsMock(realm: bed.realmManager.realm))
    }

    /// The messages of the group's chat, system lines left out; objects of the app's classes, read through the
    /// declared interface.
    private func rows(in bed: GroupTestBed) -> [OCTMessageAbstract] {
        guard let messageClass = NSClassFromString("OCTMessageAbstract") else {
            XCTFail("no OCTMessageAbstract")
            return []
        }
        guard let results = bed.realmManager.objects(with: messageClass,
                                                     predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO",
                                                                            bed.chat.uniqueIdentifier)) else {
            XCTFail("no messages to read")
            return []
        }
        return (0..<results.count).map { unsafeBitCast(results.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    private func texts(in bed: GroupTestBed) -> [String] {
        return rows(in: bed).map(text(of:))
    }

    /// The texts of the rows of the group, private messages left out.
    private func publicTexts(in bed: GroupTestBed) -> [String] {
        return rows(in: bed).filter { !$0.groupPrivateMessage }.map(text(of:))
    }

    private func text(of row: OCTMessageAbstract) -> String {
        return (row as NSObject).value(forKeyPath: "messageText.text") as? String ?? "?"
    }

    /// The name the header of a forward of `row` to another chat gives its author (MessageForwarder.forward), as every
    /// client reads it back: "" for nobody.
    private func forwardName(of row: OCTMessageAbstract, in bed: GroupTestBed) throws -> String {
        let withholds = AirGroupTranscript.withholdsAuthor(of: row, in: bed.chat, groups: bed.groups)
        let source = MessageForwarder.forwardSource(of: row, ownName: "AZ iOS", inSavedMessages: false, isGroup: true,
                                                    groupTitle: "Tester 21.11", withholdsAuthor: withholds, friend: { _ in nil })
        let goes = try XCTUnwrap(MessageForwarder.forwardedText(row, source: source, toSaved: false))
        let header = try XCTUnwrap(goes.header, "a forward to people went without a header")
        return try XCTUnwrap(ForwardHeaders.parse(header + "\n" + goes.words), "the header is not read back").names[0].name
    }

    /// The words of `row` as the conversation shows them (ChatGroupController, the entry of a text).
    private func shownText(of row: OCTMessageAbstract, in bed: GroupTestBed) -> String {
        return ForwardHeaders.shown(text(of: row), inSavedMessages: false, outgoing: row.isOutgoing(),
                                    authorName: AirGroupTranscript.authorName(of: row), authorLabel: "",
                                    withholdsAuthor: AirGroupTranscript.withholdsAuthor(of: row, in: bed.chat, groups: bed.groups))
    }

    /// The header of a forward as the chat writes it, naming `name`.
    private func forwardHeader(naming name: String) -> String {
        // KHANDAQ (names, docs/NAMES.md §6.2): the name isolated, as every name in a sentence is.
        return MessageReplyHelper.forwardMark + String(localized: "chat_forwarded_from_format", NameDisplay.isolate(name) as NSString)
    }

    private func bigEndian(_ value: UInt32) -> [UInt8] {
        return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
    }

    private func hexBytes(_ hex: String) -> [UInt8] {
        var bytes = [UInt8]()
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            bytes.append(UInt8(hex[index..<next], radix: 16) ?? 0)
            index = next
        }
        return bytes
    }
}

/// The rows of the profile database of the author's device.
private final class DeviceRows {
    var rows: [String: String] = [:]
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource) once a test lists the members: the stand-in
/// for Tox, and the bed's Realm.
private final class MembersSource: NSObject {
    private let tox: MembersTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: MembersTox, realmManager: OCTRealmManager) {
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
        return nil
    }

    @objc func managerGetFriends() -> NSObject? {
        return nil
    }
}

/// What the groups submanager asks its manager for while the history brings a file (OCTSubmanagerDataSource): the bed's
/// Tox and Realm, and a folder of the test's own for the files of the group (OCTFileStorageProtocol).
private final class FilesSource: NSObject {
    private let tox: OCTTox
    private let realmManager: OCTRealmManager
    private let folder: String
    private let notificationCenter = NotificationCenter()

    init(tox: OCTTox, realmManager: OCTRealmManager, folder: String) {
        self.tox = tox
        self.realmManager = realmManager
        self.folder = folder
        super.init()
    }

    @objc func managerGetTox() -> OCTTox {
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
        return nil
    }

    @objc func managerGetFriends() -> NSObject? {
        return nil
    }

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }

    @objc func managerGetFileStorage() -> NSObject {
        return self
    }

    @objc var pathForDownloadedFilesDirectory: String {
        return folder
    }

    @objc var pathForUploadedFilesDirectory: String {
        return folder
    }

    @objc var pathForTemporaryFilesDirectory: String {
        return folder
    }
}

/// The receipts the history sync gave: those sent to the author, those the dedup recorded for the member who served a
/// row again. Written from the queue of the sync.
private final class Receipts {
    private let lock = NSLock()
    private var sentEntries: [String] = []
    private var recordedEntries: [String] = []

    var sent: [String] {
        lock.lock()
        defer { lock.unlock() }
        return sentEntries
    }

    var recorded: [String] {
        lock.lock()
        defer { lock.unlock() }
        return recordedEntries
    }

    func note(sent entry: String) {
        lock.lock()
        sentEntries.append(entry)
        lock.unlock()
    }

    func note(recorded entry: String) {
        lock.lock()
        recordedEntries.append(entry)
        lock.unlock()
    }
}
