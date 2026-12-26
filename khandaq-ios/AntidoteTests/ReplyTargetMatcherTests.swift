// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (28.11.2026, the tap on a quote): the tap on the quote over a reply found nothing on iOS when the header named
 a key. Every outgoing row was skipped, so a reply to our own message named no message, and a group member was looked
 up as a friend, so a member's reply named none either; a message two devices dated more than 5 s apart was never
 found. ReplyTargetMatcher is Android's (#288): the cases of its ReplyTargetMatcherTest give the same answers here, and
 the rows iOS makes of its own messages carry the authors, the times and the words those rules need. The tap brings the
 message it finds to the middle of the log, where it lights up instead of a yellow flash.
 */
class ReplyTargetMatcherTests: XCTestCase {
    private let me = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1AAAA0001"
    private let person = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2BBBB0002"
    private let peerX = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003"
    private let peerY = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4DDDD0004"
    private let t: Int64 = 1_795_870_000_000
    private let hour: Int64 = 3_600_000
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?

    override func tearDown() {
        UIView.setAnimationsEnabled(true)
        window?.isHidden = true
        window = nil
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    // MARK: - A chat with one person (Android's cases)

    func testTheQuoteOverThePersonsReplyFindsOurMessage() {
        let chat = [direct(11, 1, t, 0, "good morning"),
                    direct(12, 0, t + 1_000, t + 1_200, "morning!"),
                    direct(13, 1, t + 60_000, t + 61_000, "are you coming today?"),
                    direct(14, 0, t + 90_000, t + 90_300, "yes, at five")]
        // The person's phone answered our question: its row id, our key as the author, its arrival time there.
        let reply = meta(907, tail(me), t + 60_700, "are you coming today?")

        // The old check skipped our rows, and the person's rows carry the person's key, not the tail the quote names.
        XCTAssertNotEqual(reply.senderPubkeyTail, tail(person))
        XCTAssertEqual(ReplyTargetMatcher.find(chat, meta: reply), 2)
    }

    func testTheQuoteOfThePersonsOwnMessageFindsItWhoeverWroteTheTail() {
        let chat = [direct(21, 1, t, t + 500, "see you"),
                    direct(22, 0, t + 2_000, t + 2_400, "the address is on the card"),
                    direct(23, 1, t + 3_000, t + 3_600, "ok")]
        // iOS, the desktop and Android now name the person as the author of the person's message.
        XCTAssertEqual(ReplyTargetMatcher.find(chat, meta: meta(5, tail(person), t + 2_000, "the address is on the card")), 1)
        // Android before #288 named the chat's other side, here: us. The words still name the message, though our
        // "ok" is nearer in time.
        XCTAssertEqual(ReplyTargetMatcher.find(chat, meta: meta(5, tail(me), t + 2_900, "the address is on the card")), 1)
    }

    func testAMessageThePersonGotLateIsFoundByItsArrival() {
        // We sent it at t; the person was offline and got it an hour later, the time their reply names. Our row knows
        // that arrival from the receipt.
        let chat = [direct(31, 1, t, t + hour, "call me when you are back")]
        XCTAssertEqual(ReplyTargetMatcher.find(chat, meta: meta(4, tail(me), t + hour + 900, "a photo")), 0)
        // Without the arrival the words still name it.
        let noReceipt = [direct(31, 1, t, 0, "call me when you are back")]
        XCTAssertEqual(ReplyTargetMatcher.find(noReceipt, meta: meta(4, tail(me), t + hour + 900, "call me when you are back")), 0)
        XCTAssertNil(ReplyTargetMatcher.find(noReceipt, meta: meta(4, tail(me), t + hour + 900, "a photo")))
    }

    func testTheRowsOfAChatWithOnePersonNameTheirAuthors() throws {
        let incoming = try text("hi", outgoing: false)
        let outgoing = try text("hi", outgoing: true)
        XCTAssertEqual(ReplyTargetMatcher.directRow(incoming, ownTail: tail(me), personTail: tail(person)).authorTail, tail(person))
        XCTAssertEqual(ReplyTargetMatcher.directRow(outgoing, ownTail: tail(me), personTail: tail(person)).authorTail, tail(me))
        XCTAssertEqual(ReplyTargetMatcher.directRow(outgoing, ownTail: nil, personTail: tail(person)).authorTail, "")

        // A reply's words are its body, as a quote of it carries them; a file is quoted by a label.
        let replyText = MessageReplyHelper.encode(meta(9, tail(person), t, "the question"), bodyText: "the answer")
        let reply = try text(replyText, outgoing: true)
        XCTAssertEqual(ReplyTargetMatcher.directRow(reply, ownTail: tail(me), personTail: tail(person)).words, "the answer")
        XCTAssertNil(ReplyTargetMatcher.directRow(try file("photo.jpg", outgoing: false), ownTail: tail(me), personTail: tail(person)).words)
    }

    // MARK: - A group (Android's cases)

    func testAGroupMessageThatCameLateIsFoundByItsSending() {
        // History sync brought it here three hours late: sent at t (its own time), received at t + 3 h.
        let rows = [group(41, peerX, t - 10_000, t + 3 * hour, "before"),
                    group(42, peerY, t, t + 3 * hour, "the meeting moved to six"),
                    group(43, peerX, t + 3 * hour, t + 3 * hour, "after")]
        // A member who was online dated it t + 0.4 s.
        XCTAssertEqual(ReplyTargetMatcher.find(rows, meta: meta(3, tail(peerY), t + 400, "the meeting moved to six")), 1)
    }

    func testAGroupMessageDatedHoursApartIsFoundByItsWords() {
        // The replier got it by sync three hours late and quotes it with that time; here it came at once.
        let rows = [group(51, peerY, t, t, "the meeting moved to six"),
                    group(52, peerX, t + 3 * hour, t + 3 * hour, "fine")]
        XCTAssertEqual(ReplyTargetMatcher.find(rows, meta: meta(3, tail(peerY), t + 3 * hour, "the meeting moved to six")), 0)
        // Too long ago, the same words are another message.
        XCTAssertNil(ReplyTargetMatcher.find(rows, meta: meta(3, tail(peerY), t + ReplyTargetMatcher.sameWordsMs + 1,
                                                              "the meeting moved to six")))
    }

    func testTheAuthorOutranksSomeoneElseAtTheSameTime() {
        let rows = [group(61, peerX, t, t, "", file: true),
                    group(62, peerY, t + 900, t + 900, "nice")]
        // A quote of a photo carries a label in the replier's language: only the author and the time name it.
        XCTAssertEqual(ReplyTargetMatcher.find(rows, meta: meta(3, tail(peerX), t + 1_000, "Photo")), 0)
        // Without an author the nearest message wins.
        XCTAssertEqual(ReplyTargetMatcher.find(rows, meta: meta(3, "", t + 1_000, "Photo")), 1)
    }

    func testTheNearestOfTheSameWordsWins() {
        let rows = [group(71, peerX, t - 2 * hour, t - 2 * hour, "ok"),
                    group(72, peerX, t, t, "ok"),
                    group(73, peerX, t + 2 * hour, t + 2 * hour, "ok")]
        XCTAssertEqual(ReplyTargetMatcher.find(rows, meta: meta(3, tail(peerX), t + 1_500, "ok")), 1)
        XCTAssertEqual(ReplyTargetMatcher.find(rows, meta: meta(3, tail(peerX), t + 7 * hour, "ok")), 2)
    }

    func testTheGroupRowsCarryTheWordsWithoutTheMentionsAndNoneForTheGroupItself() throws {
        let sam = GroupMentionHelper.MentionEntry(pubkey: peerY, handle: "sam")
        let mentioned = GroupMentionHelper.block(for: [sam]) + "@sam look at this"
        XCTAssertTrue(mentioned.hasPrefix(GroupMentionHelper.mentionBlockPrefix))
        XCTAssertEqual(ReplyTargetMatcher.groupRow(try member(mentioned, key: peerX), ownTail: tail(me)).words, "@sam look at this")

        let notice = try member("joined", key: nil)
        notice.groupSenderPeerId = 0
        notice.groupSystemMessage = true
        XCTAssertNil(ReplyTargetMatcher.groupRow(notice, ownTail: tail(me)).words)
        XCTAssertEqual(ReplyTargetMatcher.groupRow(try member("hi", key: peerX), ownTail: tail(me)).authorTail, tail(peerX))
    }

    // MARK: - The replier's phone, the words (Android's cases)

    func testOnTheRepliersPhoneItsRowIdCountsWhenTheTimeAgrees() {
        let chat = [direct(81, 1, t, t, "same words"),
                    direct(82, 1, t + 500, t + 500, "same words")]
        XCTAssertEqual(ReplyTargetMatcher.find(chat, meta: meta(81, tail(me), t + 600, "same words")), 0)
        // A row id from another phone (or from before the database was made anew) names another message: KHANDAQ #197.
        XCTAssertEqual(ReplyTargetMatcher.find(chat, meta: meta(81, tail(me), t + 500 + 12_000, "same words")), 1)
        // A reply with no time (an old quote) is found by its row id alone, or not at all.
        XCTAssertEqual(ReplyTargetMatcher.find(chat, meta: meta(81, tail(me), 0, "same words")), 0)
        XCTAssertNil(ReplyTargetMatcher.find(chat, meta: meta(0, "", 0, "same words")))
        XCTAssertNil(ReplyTargetMatcher.find(nil, meta: meta(81, tail(me), t, "same words")))
        XCTAssertNil(ReplyTargetMatcher.find(chat, meta: nil))
    }

    func testAQuoteCutShortNamesTheMessageByItsStart() {
        var longText = ""
        while longText.utf16.count < 320 {
            longText += "a long line of the plan for tomorrow, "
        }
        let words = longText.trimmingCharacters(in: .whitespaces)
        // As every client cuts a quote: 199 characters and an ellipsis.
        let quote = String(words.prefix(199)).trimmingCharacters(in: .whitespaces) + "…"
        XCTAssertTrue(ReplyTargetMatcher.sameWords(quote, words))
        XCTAssertTrue(ReplyTargetMatcher.sameWords(words, words))
        XCTAssertFalse(ReplyTargetMatcher.sameWords(quote, "a long line"))
        // The quote iOS itself writes of it (MessageReplyHelper.encode).
        XCTAssertTrue(ReplyTargetMatcher.sameWords(MessageReplyHelper.previewForDisplay(words, maxLen: 200), words))

        // A short message's own ellipsis is part of its words, not a cut.
        XCTAssertTrue(ReplyTargetMatcher.sameWords("wait…", "wait…"))
        XCTAssertFalse(ReplyTargetMatcher.sameWords("wait…", "waiting for you"))
        // No words, no match.
        XCTAssertFalse(ReplyTargetMatcher.sameWords("", ""))
        XCTAssertFalse(ReplyTargetMatcher.sameWords("hi", nil))
    }

    func testTheWordsAreComparedOnOneLine() {
        // A quote is one line on every client: line breaks are spaces there, control characters gone.
        XCTAssertTrue(ReplyTargetMatcher.sameWords("first line second line", "first line\nsecond  line"))
        XCTAssertTrue(ReplyTargetMatcher.sameWords("first line second line", "  first line\r\n\tsecond line \n"))
        XCTAssertTrue(ReplyTargetMatcher.sameWords("bell", "be\u{0007}ll"))
        XCTAssertEqual(ReplyTargetMatcher.oneLine("a  b"), "a b")
        // The reply markers never reach a quote (MessageReplyHelper.truncatePreview takes them out).
        XCTAssertTrue(ReplyTargetMatcher.sameWords("say end", "say [KQ/end]end"))
    }

    /// The words compare as Java compares them, so the clients agree on every text: a no-break space and the line
    /// and paragraph separators are white space, the next line control (U+0085) is a control character, and a letter
    /// written with a combining accent is not the same as the letter with the accent in it.
    func testTheWordsCompareAsOnAndroid() {
        XCTAssertTrue(ReplyTargetMatcher.sameWords("a b", "a\u{00A0}b"))
        XCTAssertEqual(ReplyTargetMatcher.oneLine("\u{2028}a\u{2029}b\u{3000}"), "a b")
        XCTAssertEqual(ReplyTargetMatcher.oneLine("x\u{0085}y"), "xy")
        XCTAssertFalse(ReplyTargetMatcher.sameWords("caf\u{00E9}", "cafe\u{0301}"))
    }

    // MARK: - The rows of iOS messages

    /// Ours is dated by when it was made and by its receipt, another's by the time its packet says it was sent and by
    /// when it came here: the two times Android keeps of every message.
    func testARowIsDatedByItsSendingAndItsArrival() throws {
        let ours = try text("are you coming?", outgoing: true, date: 1_800_000_000.25)
        let ourRow = ReplyTargetMatcher.directRow(ours, ownTail: tail(me), personTail: tail(person))
        XCTAssertEqual(ourRow.sentMs, 1_800_000_000_250)
        XCTAssertEqual(ourRow.receivedMs, 0, "no receipt has said when it arrived")
        ours.tsrcvd = 1_800_000_100
        XCTAssertEqual(ReplyTargetMatcher.directRow(ours, ownTail: tail(me), personTail: tail(person)).receivedMs, 1_800_000_100_000)

        let theirs = try text("yes", outgoing: false, date: 1_800_000_300.5)
        theirs.tssent = 1_800_000_290
        let theirRow = ReplyTargetMatcher.directRow(theirs, ownTail: tail(me), personTail: tail(person))
        XCTAssertEqual(theirRow.sentMs, 1_800_000_290_000)
        XCTAssertEqual(theirRow.receivedMs, 1_800_000_300_500)
        XCTAssertEqual(theirRow.distance(to: 1_800_000_291_000), 1_000, "the nearer of the two times counts")
    }

    /// In a group a member wrote what the entry kept their key on: a live text on the entry, a text from the history on
    /// its text, a file on its file; we wrote what we sent, by our key in the group.
    func testTheGroupRowsNameTheMembersByTheirKeysInTheGroup() throws {
        let ownTail = tail(me)
        let ours = try text("who brings the projector?", outgoing: true)
        XCTAssertEqual(ReplyTargetMatcher.groupRow(ours, ownTail: ownTail).authorTail, ownTail)

        XCTAssertEqual(ReplyTargetMatcher.groupRow(try member("live", key: peerX), ownTail: ownTail).authorTail, tail(peerX))

        let synced = try member("from the history", key: nil)
        synced.groupSenderPeerId = 0
        synced.groupHistorySync = true
        synced.messageText?.groupSenderPubkey = peerY
        XCTAssertFalse(synced.isOutgoing())
        XCTAssertEqual(ReplyTargetMatcher.groupRow(synced, ownTail: ownTail).authorTail, tail(peerY))

        let photo = try file("photo.jpg", outgoing: false)
        photo.senderUniqueIdentifier = nil
        photo.groupSenderPeerId = 7
        photo.messageFile?.groupSenderPubkey = peerX.lowercased()
        let photoRow = ReplyTargetMatcher.groupRow(photo, ownTail: ownTail)
        XCTAssertEqual(photoRow.authorTail, tail(peerX), "a file keeps the key in lower case")
        XCTAssertNil(photoRow.words)

        XCTAssertEqual(ReplyTargetMatcher.groupRow(try member("no key kept", key: nil), ownTail: ownTail).authorTail, "")
    }

    /// Our key in a group, by which a reply names our message there, is the one toxcore has for us in that group (a
    /// key of its own in each group); there is none for a group toxcore does not have.
    func testOurKeyInAGroupIsTheOneToxcoreHasForUsThere() throws {
        let bed = try GroupTestBed(peerName: "AZ iOS")
        defer {
            bed.remove()
        }
        let key = try XCTUnwrap(bed.groups.groupSelfPublicKey(for: bed.chat), "no key of ours in the group")
        XCTAssertEqual(key, try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group))
        XCTAssertEqual(key.count, 64)

        let unknown = try appClass("OCTChat", as: OCTChat.Type.self).init()
        unknown.isGroup = true
        unknown.groupNumber = -1
        XCTAssertNil(bed.groups.groupSelfPublicKey(for: unknown), "a key for a group that is gone")
        unknown.groupNumber = Int32(bed.group) + 7
        XCTAssertNil(bed.groups.groupSelfPublicKey(for: unknown), "a key for a group toxcore does not have")
    }

    // MARK: - The whole history of a chat

    /// The tap on the quote of the person's reply to our own message: the person's phone dated our message by its
    /// arrival there and named us by our key. The old search skipped every message of ours.
    func testInAChatWithOnePersonTheQuoteOfAReplyToOurOwnMessageFindsIt() throws {
        let realmManager = try profile()
        let (chat, friend) = try chatWithThePerson(realmManager)
        let start = TimeInterval(t / 1000)

        let ours = try store("are you coming today?", at: start, in: chat, realmManager)
        try store("one moment", at: start + 0.3, in: chat, realmManager, sender: friend, tssent: start)
        try store("good", at: start + 2, in: chat, realmManager)
        let header = MessageReplyHelper.encode(meta(907, tail(me), t + 700, "are you coming today?"), bodyText: "yes, at five")
        let reply = try store(header, at: start + 40, in: chat, realmManager, sender: friend, tssent: start + 39)
        let messages = log(of: chat, realmManager)
        let quote = try XCTUnwrap(MessageReplyHelper.parse(reply.messageText?.text).reply)

        let found = try XCTUnwrap(ReplyTargetMatcher.find(quote, in: messages, authors: .direct(ownTail: tail(me), personTail: tail(person))),
                                  "the quote of a reply to our own message found nothing")
        XCTAssertEqual(messages[found].uniqueIdentifier, ours.uniqueIdentifier)
        XCTAssertEqual(found, 3, "the log lists the newest first")
    }

    /// The same in a group: the member named us by our key in the group. Our message is found by its words when the
    /// member dated it hours later (it came to them from the group's history), and not 15 days later.
    func testInAGroupTheQuoteOfAMembersReplyToOurOwnMessageFindsIt() throws {
        let realmManager = try profile()
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 12
        chat.groupName = "Book club"
        chat.groupPeerCount = 2
        realmManager.add(chat)
        let start = TimeInterval(t / 1000)
        let ownKey = OCTManagerMock.demoSelfGroupKey

        let ours = try store("Who brings the projector?", at: start, in: chat, realmManager)
        try store("Not me", at: start + 0.2, in: chat, realmManager, peer: 7)
        try store("Who brings the projector?", at: start + 9 * 86_400, in: chat, realmManager, peer: 7)
        let messages = log(of: chat, realmManager)
        let authors = ReplyTargetMatcher.Authors.group(ownTail: tail(ownKey))

        let atOnce = meta(31, tail(ownKey), t + 400, "Who brings the projector?")
        XCTAssertEqual(ReplyTargetMatcher.find(atOnce, in: messages, authors: authors).map { messages[$0].uniqueIdentifier },
                       ours.uniqueIdentifier)
        let late = meta(31, tail(ownKey), t + 3 * hour, "Who brings the projector?")
        XCTAssertEqual(ReplyTargetMatcher.find(late, in: messages, authors: authors).map { messages[$0].uniqueIdentifier },
                       ours.uniqueIdentifier, "the words name it hours apart; the member's later words are not ours")
        let tooLate = meta(31, tail(ownKey), t + ReplyTargetMatcher.sameWordsMs + 10 * 86_400_000, "Who brings the projector?")
        XCTAssertNil(ReplyTargetMatcher.find(tooLate, in: messages, authors: authors),
                     "a quote dated past the window of its words named a message")
    }

    /// KHANDAQ (29.11.2026, review of the tap on a quote): a quote without a time (a header from before the times)
    /// names a message by the replier's row id alone, anywhere in the history: here the stable id of the message's own
    /// identifier. Its words name nothing then, and a header with no row id, or with one of no message here, names none.
    func testAQuoteWithoutATimeNamesAMessageByItsRowIdAlone() throws {
        let realmManager = try profile()
        let (chat, friend) = try chatWithThePerson(realmManager)
        let start = TimeInterval(t / 1000)
        var old: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            old = try store("are you coming today?", at: start - 400 * 86_400, in: chat, realmManager)
            try store("are you coming today?", at: start, in: chat, realmManager, sender: friend, tssent: start)
            try store("good", at: start + 2, in: chat, realmManager)
        }
        let messages = log(of: chat, realmManager)
        let authors = ReplyTargetMatcher.Authors.direct(ownTail: tail(me), personTail: tail(person))
        let oldId = MessageReplyHelper.stableLocalId(try XCTUnwrap(old).uniqueIdentifier)

        let found = ReplyTargetMatcher.find(meta(oldId, tail(me), 0, "are you coming today?"), in: messages, authors: authors)
        XCTAssertEqual(found.map { messages[$0].uniqueIdentifier }, old?.uniqueIdentifier,
                       "the row id of a message more than a year old named nothing")
        XCTAssertNil(ReplyTargetMatcher.find(meta(0, tail(me), 0, "are you coming today?"), in: messages, authors: authors),
                     "the words of a quote without a time or a row id named a message")
        XCTAssertNil(ReplyTargetMatcher.find(meta(oldId ^ 1, tail(me), 0, "are you coming today?"), in: messages, authors: authors),
                     "a row id of no message here named one")
    }

    // MARK: - The rows that cannot win

    /// KHANDAQ (29.11.2026, review of the tap on a quote): once a row of the quoted words by the quoted author is found,
    /// a row no nearer is passed over before its words are read. The answers are those of reading every row, ties
    /// included (of rows as near and as good, the first wins), over 3,000 quotes of random chats.
    func testPassingOverTheRowsThatCannotWinChangesNoAnswer() {
        var numbers = SeededNumbers(seed: 0x4B48_414E_4441_5121)
        let words: [String?] = [nil, "Who brings the projector?", "who brings the projector?", "Who brings  the projector?", "Line"]
        let tails = ["", tail(me), tail(peerX), tail(peerX).lowercased()]
        let offsets: [Int64] = [0, 1_000, -1_000, 2_000, -2_000, 5_000, -5_000, 6_000, -6_000, hour, -hour,
                                13 * 86_400_000, -15 * 86_400_000]
        let time = { (numbers: inout SeededNumbers) -> Int64 in
            numbers.below(5) == 0 ? 0 : self.t + offsets[numbers.below(offsets.count)]
        }
        var named = 0
        for round in 0..<3_000 {
            var rows: [ReplyTargetMatcher.Row?] = []
            for _ in 0..<numbers.below(30) {
                guard numbers.below(10) > 0 else {
                    rows.append(nil)
                    continue
                }
                rows.append(ReplyTargetMatcher.Row(rowId: Int64(numbers.below(6)),
                                                   sentMs: time(&numbers),
                                                   receivedMs: time(&numbers),
                                                   authorTail: tails[numbers.below(tails.count)],
                                                   words: words[numbers.below(words.count)]))
            }
            let quote = meta(Int64(numbers.below(8)),
                             tails[numbers.below(tails.count)],
                             [0, t, t + 2_000, t - 7 * 86_400_000][numbers.below(4)],
                             words[numbers.below(words.count)] ?? "")
            let passingOver = ReplyTargetMatcher.find(count: rows.count, meta: quote) { rows[$0] }
            let readingAll = ReplyTargetMatcher.find(count: rows.count, meta: quote, prunes: false) { rows[$0] }
            XCTAssertEqual(passingOver, readingAll, "round \(round)")
            if passingOver != nil {
                named += 1
            }
        }
        XCTAssertGreaterThan(named, 1_000, "too few quotes named a message to tell")
    }

    // MARK: - The tap

    /// The tap on the quote of the person's reply to our own message: our message comes to the middle of the log and
    /// lights up; a quote of a message the chat does not hold says so instead.
    func testInAChatWithOnePersonTheTapBringsOurMessageToTheMiddleAndItGlows() throws {
        let realmManager = try profile()
        let (chat, friend) = try chatWithThePerson(realmManager)
        let start = TimeInterval(t / 1000)
        var ours: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            for minute in 1...30 {
                try store("before \(minute)", at: start - TimeInterval(minute * 60), in: chat, realmManager)
            }
            ours = try store("are you coming today?", at: start, in: chat, realmManager)
            for minute in 1...30 {
                try store("after \(minute)", at: start + TimeInterval(minute * 60), in: chat, realmManager,
                          sender: friend, tssent: start + TimeInterval(minute * 60))
            }
        }
        let messages = log(of: chat, realmManager)
        let target = IndexPath(row: messages.indexOfObject(try XCTUnwrap(ours)), section: 0)
        let table = try logOnScreen(rows: messages.count)
        XCTAssertFalse(table.indexPathsForVisibleRows?.contains(target) ?? true, "the message is on screen before the tap")
        let theme = ThemeAppearance.resolvedTheme()
        let replies = ChatReplyController()
        var missing = 0
        var loads: [Int] = []
        let tap = { (quote: MessageReplyHelper.ReplyMeta) in
            replies.scrollToReplyTarget(quote,
                                        messages: messages,
                                        authors: .direct(ownTail: self.tail(self.me), personTail: self.tail(self.person)),
                                        tableView: table,
                                        theme: theme,
                                        ensureLoaded: { loads.append($0) },
                                        notInChat: { missing += 1 })
        }

        // The glow stands still without animations, so it is there whenever the main loop comes to it.
        UIView.setAnimationsEnabled(false)
        tap(meta(907, tail(me), t + 700, "are you coming today?"))
        settle(for: 0.3)

        XCTAssertEqual(missing, 0, "the chat holds the message")
        XCTAssertEqual(loads, [target.row], "the screen is not asked to have the history down to the message")
        XCTAssertTrue(table.indexPathsForVisibleRows?.contains(target) ?? false, "the message is not brought up")
        let rect = table.rectForRow(at: target)
        XCTAssertEqual(rect.midY - table.contentOffset.y, table.bounds.height / 2, accuracy: rect.height, "not in the middle")
        let cell = try XCTUnwrap(table.cellForRow(at: target))
        XCTAssertTrue(AirBubbleLight.glows(on: cell), "the message does not light up")
        XCTAssertEqual(table.visibleCells.filter { AirBubbleLight.glows(on: $0) }.count, 1, "another message lights up")

        // A quote of a message from a month before, which this phone never got.
        tap(meta(908, tail(me), t - 30 * 86_400_000, "the hall is booked"))
        XCTAssertEqual(missing, 1, "the hint is not given")
    }

    /// KHANDAQ (29.11.2026, review of the tap on a quote): a message that a search leaves out of the log closes the
    /// search, and the tap goes on in the whole log. One the log leaves out with no search on (the tray of a chat with
    /// one person) is left alone, and with no hint: the chat holds it.
    func testAMessageASearchLeavesOutClosesTheSearchAndOneLeftOutOtherwiseIsLeftAlone() throws {
        let realmManager = try profile()
        let (chat, _) = try chatWithThePerson(realmManager)
        let start = TimeInterval(t / 1000)
        var ours: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            ours = try store("are you coming today?", at: start, in: chat, realmManager)
            for minute in 1...30 {
                try store("after \(minute)", at: start + TimeInterval(minute * 60), in: chat, realmManager)
            }
        }
        let messages = log(of: chat, realmManager)
        let target = messages.indexOfObject(try XCTUnwrap(ours))
        let replies = ChatReplyController()
        var closed = 0
        var missing = 0
        let tap = { (table: UITableView, displayRow: @escaping (Int) -> Int?, closeSearch: @escaping () -> Bool) in
            replies.scrollToReplyTarget(self.meta(907, self.tail(self.me), self.t + 700, "are you coming today?"),
                                        messages: messages,
                                        authors: .direct(ownTail: self.tail(self.me), personTail: self.tail(self.person)),
                                        tableView: table,
                                        theme: ThemeAppearance.resolvedTheme(),
                                        displayRow: displayRow,
                                        ensureLoaded: { _ in },
                                        closeSearch: {
                                            closed += 1
                                            return closeSearch()
                                        },
                                        notInChat: { missing += 1 })
        }
        UIView.setAnimationsEnabled(false)

        var searching = true
        let searched = try logOnScreen(rows: messages.count)
        tap(searched, { searching ? nil : $0 }, {
            defer { searching = false }
            return searching
        })
        settle(for: 0.3)
        XCTAssertEqual(closed, 1, "the search was not closed")
        XCTAssertEqual(searched.visibleCells.filter { AirBubbleLight.glows(on: $0) }.compactMap { searched.indexPath(for: $0)?.row }, [target],
                       "the message is not brought up once the search closed")

        let tray = try logOnScreen(rows: messages.count)
        let offset = tray.contentOffset
        tap(tray, { _ in nil }, { false })
        settle(for: 0.3)
        XCTAssertEqual(closed, 2)
        XCTAssertEqual(tray.contentOffset, offset, "the log moved for a message it leaves out")
        XCTAssertFalse(tray.visibleCells.contains { AirBubbleLight.glows(on: $0) }, "a message lights up")
        XCTAssertEqual(missing, 0, "the hint says the chat does not hold a message it holds")
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): the light is the selected fill in the bubble's shape, over 1.2 s, in and out; it
    /// was the accent over the whole row. When motion is reduced or animations are off it stands still for that while. A
    /// second tap starts it again, the end of the first does not end it, and a row that is reused loses it.
    func testTheLightIsTheSelectedFillForAMomentAndStandsStillWithoutAnimations() throws {
        UIView.setAnimationsEnabled(true)
        let table = try logOnScreen(rows: 3)
        let row = try XCTUnwrap(table.cellForRow(at: IndexPath(row: 1, section: 0)) as? AirEntryTextCell)
        let bubble = try XCTUnwrap(row.bubble)

        AirBubbleLight.glow(on: row)
        let light = try XCTUnwrap(bubble.light.view)
        XCTAssertTrue(light.superview === bubble, "the light is over the row")
        XCTAssertEqual(light.frame, bubble.bounds)
        XCTAssertEqual(light.color, KQColor.bubbleOtherSelected)
        XCTAssertEqual(light.corners, bubble.corners)
        XCTAssertFalse(light.isUserInteractionEnabled)
        XCTAssertFalse(light.isAccessibilityElement)
        XCTAssertFalse(light.layer.animationKeys()?.isEmpty ?? true, "the light does not fade")
        XCTAssertEqual(AirBubbleLight.duration, 1.2)

        AirBubbleLight.glow(on: row)
        XCTAssertTrue(bubble.light.view === light, "two lights on one bubble")
        AirBubbleLight.endGlow(on: row)
        XCTAssertFalse(AirBubbleLight.glows(on: row))
        XCTAssertTrue(light.isHidden)

        UIView.setAnimationsEnabled(false)
        AirBubbleLight.glow(on: row)
        XCTAssertEqual(light.alpha, 1)
        XCTAssertFalse(light.isHidden)
        XCTAssertTrue(light.layer.animationKeys()?.isEmpty ?? true, "the light moves though animations are off")
        settle(for: 0.6)
        AirBubbleLight.glow(on: row)
        settle(for: AirBubbleLight.duration - 0.3)
        XCTAssertTrue(AirBubbleLight.glows(on: row), "the end of the first light ended the second")
        settle(for: 0.6)
        XCTAssertFalse(AirBubbleLight.glows(on: row), "the light stays")
        XCTAssertTrue(light.isHidden)

        AirBubbleLight.glow(on: row)
        row.prepareForReuse()
        XCTAssertFalse(AirBubbleLight.glows(on: row), "a reused row keeps the light of another message")
        XCTAssertTrue(light.isHidden)
    }

    // MARK: - The hint

    /// A quote whose message the chat does not hold says so, in each language of the app, in the words of Android and the
    /// desktop. KHANDAQ (inbox #141): it says the message is not on this device: one that never reached it (a group's
    /// file while it was offline, history from before it joined) is in the chat for the others, and "not in this chat"
    /// read as a fault.
    func testTheHintThatTheQuotedMessageIsNotInTheChatIsInEveryLanguageOfTheApp() throws {
        assertTranslated(["chat_reply_target_missing"])
        var hints: [String: String] = [:]
        for language in AppLanguage.supportedCodes {
            let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                                      forLocalization: language), "no Localizable.strings for \(language)")
            let table = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String])
            hints[language] = table["chat_reply_target_missing"]
        }
        XCTAssertEqual(hints["en"], "This message is not on this device")
        XCTAssertEqual(hints["ru"], "Этого сообщения нет на этом устройстве")
        XCTAssertEqual(hints["ar"], "هذه الرسالة غير موجودة على هذا الجهاز")
        XCTAssertEqual(hints["zh"], "此设备上没有这条消息")
        XCTAssertEqual(Set(hints.values).count, AppLanguage.supportedCodes.count, "two languages say it in the same words")
    }

    // MARK: - The way back from a quote

    /// KHANDAQ (29.11.2026, the way back from a quote, as in Telegram): the replies left by a tap on their quote come
    /// back the last first. The same reply tapped twice in a row comes back once; past the limit the oldest is let go.
    func testTheRepliesLeftForTheWayBackComeBackTheLastFirst() {
        let returns = ReplyReturnStack()
        XCTAssertTrue(returns.isEmpty)
        returns.push("first")
        returns.push("second")
        returns.push("second")
        returns.push("third")
        XCTAssertEqual(returns.replyIds, ["first", "second", "third"])
        XCTAssertEqual(returns.pop(), "third")
        XCTAssertEqual(returns.pop(), "second")
        returns.push("fourth")
        XCTAssertEqual(returns.pop(), "fourth")
        XCTAssertEqual(returns.pop(), "first")
        XCTAssertNil(returns.pop())
        XCTAssertTrue(returns.isEmpty)

        for index in 0..<(ReplyReturnStack.limit + 5) {
            returns.push("reply \(index)")
        }
        XCTAssertEqual(returns.replyIds.count, ReplyReturnStack.limit)
        XCTAssertEqual(returns.replyIds.first, "reply 5", "the oldest replies are kept, not the newest")
        returns.clear()
        XCTAssertTrue(returns.isEmpty)
    }

    /// KHANDAQ (29.11.2026, the way back from a quote): the button down brings up the last reply left, which glows; a
    /// reply gone since, or one the log leaves out, is passed over, and with none left the button goes to the newest
    /// message (false).
    func testTheWayBackBringsUpTheLastReplyLeftAndPassesOverOnesGone() throws {
        let realmManager = try profile()
        let (chat, friend) = try chatWithThePerson(realmManager)
        let start = TimeInterval(t / 1000)
        var replies: [String: OCTMessageAbstract] = [:]
        try inOneWrite(realmManager) {
            for minute in 0..<60 {
                let message = try store("line \(minute)", at: start + TimeInterval(minute * 60), in: chat, realmManager,
                                        sender: friend, tssent: start + TimeInterval(minute * 60))
                replies["line \(minute)"] = message
            }
        }
        let messages = log(of: chat, realmManager)
        let table = try logOnScreen(rows: messages.count)
        let older = try XCTUnwrap(replies["line 10"])
        let newer = try XCTUnwrap(replies["line 30"])
        let returns = ReplyReturnStack()
        returns.push(try XCTUnwrap(older.uniqueIdentifier))
        returns.push("a reply deleted since")
        returns.push(try XCTUnwrap(newer.uniqueIdentifier))
        let controller = ChatReplyController()
        let theme = ThemeAppearance.resolvedTheme()
        var leftOut: Set<Int> = []
        let back = {
            controller.returnToReply(from: returns,
                                     messages: messages,
                                     tableView: table,
                                     theme: theme,
                                     displayRow: { leftOut.contains($0) ? nil : $0 },
                                     ensureLoaded: { _ in })
        }
        let glowing = { () -> [Int] in
            table.visibleCells.filter { AirBubbleLight.glows(on: $0) }.compactMap { table.indexPath(for: $0)?.row }
        }
        UIView.setAnimationsEnabled(false)

        XCTAssertTrue(back())
        settle(for: 0.3)
        XCTAssertEqual(glowing(), [messages.indexOfObject(newer)], "the last reply left is not brought up")
        XCTAssertTrue(back(), "the reply deleted since was not passed over")
        settle(for: 0.3)
        XCTAssertTrue(glowing().contains(messages.indexOfObject(older)), "the reply before it is not brought up")
        XCTAssertTrue(returns.isEmpty)
        XCTAssertFalse(back(), "with no reply left the button does not go to the newest message")

        returns.push(try XCTUnwrap(newer.uniqueIdentifier))
        leftOut = [messages.indexOfObject(newer)]
        let offset = table.contentOffset
        XCTAssertFalse(back(), "a reply the log leaves out was not passed over")
        XCTAssertEqual(table.contentOffset, offset, "the log moved for a reply it leaves out")
        XCTAssertTrue(returns.isEmpty)
    }

    /// KHANDAQ (APP-13 i20, docs/SPOKEN.md section 4): the tap on a quote and the way back to its reply, the person's
    /// own presses, take VoiceOver's focus to the message each brings up as it glows, once each
    /// (`ChatReplyController.bringUp`); a log hidden behind the list of what a search found moves none.
    func testTheTapOnAQuoteAndTheWayBackTakeVoiceOversFocusToTheirMessage() throws {
        let reader = listenToTheLog()
        let realmManager = try profile()
        let (chat, friend) = try chatWithThePerson(realmManager)
        let start = TimeInterval(t / 1000)
        var ours: OCTMessageAbstract?
        var reply: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            ours = try store("are you coming today?", at: start, in: chat, realmManager)
            for minute in 1...30 {
                reply = try store("after \(minute)", at: start + TimeInterval(minute * 60), in: chat, realmManager,
                                  sender: friend, tssent: start + TimeInterval(minute * 60))
            }
        }
        let messages = log(of: chat, realmManager)
        let table = try logOnScreen(rows: messages.count)
        let quoted = IndexPath(row: messages.indexOfObject(try XCTUnwrap(ours)), section: 0)
        let replied = IndexPath(row: messages.indexOfObject(try XCTUnwrap(reply)), section: 0)
        let replyId = try XCTUnwrap(reply?.uniqueIdentifier)
        let replies = ChatReplyController()
        let returns = ReplyReturnStack()
        let theme = ThemeAppearance.resolvedTheme()
        let authors = ReplyTargetMatcher.Authors.direct(ownTail: tail(me), personTail: tail(person))
        let tap = {
            replies.scrollToReplyTarget(self.meta(907, self.tail(self.me), self.t + 700, "are you coming today?"),
                                        messages: messages,
                                        authors: authors,
                                        tableView: table,
                                        theme: theme,
                                        ensureLoaded: { _ in },
                                        returns: returns,
                                        replyId: replyId,
                                        notInChat: { XCTFail("the chat holds the message") })
        }
        UIView.setAnimationsEnabled(false)

        tap()
        settle(for: 0.3)
        XCTAssertEqual(reader.moves.count, 1, "the tap took VoiceOver's focus nowhere, or more than once")
        let target = try XCTUnwrap(table.cellForRow(at: quoted), "the tap did not bring the message up")
        XCTAssertTrue(reader.moves.last.flatMap { $0 } === target,
                      "the tap took the focus elsewhere than to its message")

        XCTAssertTrue(replies.returnToReply(from: returns, messages: messages, tableView: table, theme: theme,
                                            ensureLoaded: { _ in }), "no way back to the reply")
        settle(for: 0.3)
        XCTAssertEqual(reader.moves.count, 2, "the way back took VoiceOver's focus nowhere, or more than once")
        let back = try XCTUnwrap(table.cellForRow(at: replied), "the way back did not bring the reply up")
        XCTAssertTrue(reader.moves.last.flatMap { $0 } === back,
                      "the way back took the focus elsewhere than to the reply")

        // Behind the list of what a search found the log is hidden, and the list keeps the focus.
        table.isHidden = true
        tap()
        settle(for: 0.3)
        XCTAssertEqual(reader.moves.count, 2, "a log hidden behind the list took VoiceOver's focus")
        XCTAssertEqual(reader.others, [])
    }

    /// KHANDAQ (29.11.2026, the way back from a quote): the button down says where it goes while a reply waits, in every
    /// language of the app.
    func testTheWayBackIsNamedInEveryLanguageOfTheApp() throws {
        var names: [String: String] = [:]
        for language in AppLanguage.supportedCodes {
            let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                                      forLocalization: language), "no Localizable.strings for \(language)")
            let table = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String])
            names[language] = table["air_chat_back_to_reply"]
        }
        XCTAssertEqual(names["en"], "Back to the reply")
        // Every language has words of its own for it; two may say it alike (Indonesian and Malay: "Kembali ke
        // balasan"), as it only names the button to a screen reader.
        for language in AppLanguage.supportedCodes {
            XCTAssertFalse((names[language] ?? "").isEmpty, "\(language) lacks it")
            if language != "en" {
                XCTAssertNotEqual(names[language], names["en"], "\(language) says it in English")
            }
        }
    }
}

// MARK: - Fixtures

private extension ReplyTargetMatcherTests {
    func tail(_ key: String) -> String {
        return MessageReplyHelper.pubkeyTail(key)
    }

    func meta(_ rowId: Int64, _ tail: String, _ time: Int64, _ quote: String) -> MessageReplyHelper.ReplyMeta {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = rowId
        meta.senderPubkeyTail = tail
        meta.sortTimestampMs = time
        meta.senderName = "someone"
        meta.previewText = quote
        return meta
    }

    /// A message of the chat with one person as Android's directRow makes it: direction 0 came in, 1 went out.
    func direct(_ id: Int64, _ direction: Int, _ sent: Int64, _ received: Int64, _ text: String) -> ReplyTargetMatcher.Row? {
        return ReplyTargetMatcher.Row(rowId: id, sentMs: sent, receivedMs: received,
                                      authorTail: direction == 0 ? tail(person) : tail(me),
                                      storedText: text, groupText: false)
    }

    /// A message of a group as Android's groupRow makes it.
    func group(_ id: Int64, _ author: String, _ sent: Int64, _ received: Int64, _ text: String,
               file: Bool = false) -> ReplyTargetMatcher.Row? {
        return ReplyTargetMatcher.Row(rowId: id, sentMs: sent, receivedMs: received, authorTail: tail(author),
                                      storedText: file ? nil : text, groupText: true)
    }

    /// A text as objcTox keeps it, outside any Realm: ours has no sender. Made from the app's classes, looked up by
    /// name: objcTox is linked into this bundle as well, and the two copies do not mix (OwnCaptionOrderTests).
    func text(_ body: String, outgoing: Bool, date: TimeInterval = 1_800_000_000.25) throws -> OCTMessageAbstract {
        let messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = body
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = date
        message.sortTimestamp = date
        message.senderUniqueIdentifier = outgoing ? nil : "friend"
        message.messageText = messageText
        XCTAssertEqual(message.isOutgoing(), outgoing)
        return message
    }

    func file(_ name: String, outgoing: Bool) throws -> OCTMessageAbstract {
        let messageFile = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        messageFile.fileName = name
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = 1_800_000_000.25
        message.sortTimestamp = message.dateInterval
        message.senderUniqueIdentifier = outgoing ? nil : "friend"
        message.messageFile = messageFile
        return message
    }

    /// A live text of another member of a group: the entry keeps the author's key (objcTox, audit round 5).
    func member(_ body: String, key: String?) throws -> OCTMessageAbstract {
        let message = try text(body, outgoing: true)
        message.groupSenderPeerId = 7
        message.groupPrivatePeerPubkey = key
        XCTAssertFalse(message.isOutgoing())
        return message
    }

    /// The chat with the person, in `realmManager`: the friend's unique identifier is the sender of what came in.
    func chatWithThePerson(_ realmManager: OCTRealmManager) throws -> (OCTChat, String) {
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = person
        friend.capabilities2 = ""
        realmManager.add(friend)
        return (realmManager.getOrCreateChat(with: friend), friend.uniqueIdentifier)
    }

    /// A profile of the test's own, made from the app's classes.
    func profile() throws -> OCTRealmManager {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("reply-target-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        return realmManager
    }

    /// A text stored in `chat`: ours without a sender or a peer, the person's with `sender`, a member's with `peer`.
    @discardableResult
    func store(_ body: String,
               at date: TimeInterval,
               in chat: OCTChat,
               _ realmManager: OCTRealmManager,
               sender: String? = nil,
               peer: Int32 = 0,
               tssent: TimeInterval = 0) throws -> OCTMessageAbstract {
        let messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = body
        messageText.isDelivered = true
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.tssent = tssent
        message.senderUniqueIdentifier = sender
        message.groupSenderPeerId = peer
        message.messageText = messageText
        let realm: RLMRealm = realmManager.realm
        if realm.inWriteTransaction {
            realm.add(message)
        }
        else {
            realmManager.add(message)
        }
        return message
    }

    /// Runs `body` in one write of the profile: a write of its own for each of 60 messages takes seconds.
    func inOneWrite(_ realmManager: OCTRealmManager, _ body: () throws -> Void) throws {
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        do {
            try body()
        }
        catch {
            realm.cancelWriteTransaction()
            throw error
        }
        try realm.commitWriteTransaction()
    }

    /// A log of `rows` rows on a phone's screen, in a window of the app's scene, at its newest end.
    func logOnScreen(rows: Int) throws -> UITableView {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        let rowsSource = PlainRows(count: rows)
        let table = UITableView(frame: window.bounds, style: .plain)
        table.rowHeight = 64
        table.dataSource = rowsSource
        window.addSubview(table)
        window.isHidden = false
        table.reloadData()
        table.layoutIfNeeded()
        kept.append(rowsSource)
        self.window = window
        return table
    }

    /// Lets the main loop run for `seconds`; only a loop that does not come back fails it (GroupScreenTesting).
    func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }

    /// The chat's messages as its log lists them: the newest first.
    func log(of chat: OCTChat, _ realmManager: OCTRealmManager) -> Results<OCTMessageAbstract> {
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept.append(objects)
        return objects.messages(predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
            .sortedResultsUsingProperty("sortTimestamp", ascending: false)
    }

    func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }
}

/// Rows that only say their number.
private final class PlainRows: NSObject, UITableViewDataSource {
    private let count: Int

    init(count: Int) {
        self.count = count
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: "row") as? AirEntryTextCell
            ?? AirEntryTextCell(style: .default, reuseIdentifier: "row")
        let model = AirEntryTextCellModel()
        model.message = "row \(indexPath.row)"
        model.timeText = "9:41"
        cell.setupWithTheme(ThemeAppearance.resolvedTheme(), model: model)
        return cell
    }
}

/// The same numbers on every run, for random chats that a failure can be read back from (SplitMix64).
private struct SeededNumbers {
    private var state: UInt64

    init(seed: UInt64) {
        state = seed
    }

    mutating func next() -> UInt64 {
        state = state &+ 0x9E37_79B9_7F4A_7C15
        var mixed = state
        mixed = (mixed ^ (mixed >> 30)) &* 0xBF58_476D_1CE4_E5B9
        mixed = (mixed ^ (mixed >> 27)) &* 0x94D0_49BB_1331_11EB
        return mixed ^ (mixed >> 31)
    }

    /// A number from 0 up to `bound`, not counting it.
    mutating func below(_ bound: Int) -> Int {
        return Int(next() % UInt64(bound))
    }
}
