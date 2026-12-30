// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1, 4.3 and 6.2): a text of ours to a person longer than one Tox message. It
 goes whole, in chunks (182), to a friend whose keepalive (185) on this link says they put chunks together. It waits
 whole for that keepalive while the friend is remembered so and their link came up less than 10 s ago, and the texts
 written after it wait with it. To anyone else, and once those 10 s are over, it goes in parts of one Tox message
 each, every one a row of its own. An edit longer than 1300 bytes goes as the slices of version 2 of 186.

 The texts go through objcTox's own chats submanager into a Realm of the test's own, with a stand-in for Tox that
 keeps, in order, what it was handed (OwnCaptionOrderTests says why every objcTox object is of the app's class).

 Their order in our own chat (4.5): a file sent right after a text of several messages stands after its last message,
 and a text sent right after the file after the file. The file goes through objcTox's own files submanager. KHANDAQ
 (30.12.2026, docs/CHATLIST-LINE.md rule 8): such a file stays the chat's last after a delete in the chat, and after
 the cut of a whole text that waited, as the adds left it.
 */
final class LongTextSendTests: XCTestCase {
    fileprivate static let friendNumber: OCTToxFriendNumber = 5
    private let friendKey = String(repeating: "5A", count: 32)
    /// 2964 characters: three chunks of 1024 bytes, or three parts of one Tox message.
    private let longText = String(repeating: "Peace be upon you and the mercy of God. ", count: 74) + "Amen"
    /// Words of 1800 bytes with no line break and no space, after the header of a reply or a forward.
    private let unbrokenWords = String(repeating: "\u{613F}\u{4F60}\u{5E73}\u{5B89}\u{3002}", count: 120)
    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var friend: OCTFriend?
    private var chat: OCTChat?
    private var impl: OCTSubmanagerChatsImpl?
    private var chats: OCTSubmanagerChats?
    private var tox: LongTextSendTox?
    private var dataSource: LongTextSendDataSource?
    private var fileSource: LongTextFileDataSource?
    private let store = LongTextSendDefaults()
    private var keepaliveClass: OCTFriendKeepalive.Type?
    private var profileDefaults: OCTProfileDefaults.Type?
    private var storeBefore: OCTProfileDefaultsStore?

    override func setUpWithError() throws {
        try super.setUpWithError()
        try makeConversation()
    }

    override func tearDown() {
        impl?.sendMessageQueue.cancelAllOperations()
        impl?.sendMessageQueue.waitUntilAllOperationsAreFinished()
        profileDefaults?.spaceStore = storeBefore
        impl = nil
        chats = nil
        dataSource = nil
        fileSource = nil
        tox = nil
        chat = nil
        friend = nil
        realmManager = nil
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        directory = nil
        super.tearDown()
    }

    /// A friend whose keepalive on this link says they put chunks together gets the text whole: one row, sent in the
    /// chunks of the reference writer under its id and second, and no Tox message.
    func testALongTextGoesWholeInChunksToAFriendWhoseKeepaliveSaysSo() throws {
        try linkUp(secondsAgo: 30)
        try keepaliveSays(true)

        try send([longText])

        let rows = try texts()
        XCTAssertEqual(rows.map(text), [longText])
        let row = try XCTUnwrap(rows.first)
        XCTAssertEqual(messageId(row), 0, "a text that went in chunks shows as one that is on its way")
        let tox = try XCTUnwrap(self.tox)
        XCTAssertEqual(tox.texts, [], "a Tox message went")
        XCTAssertEqual(tox.packets, try chunks(of: row))
    }

    /// A friend remembered as putting chunks together, whose link came up a moment ago: the text waits whole, unsent,
    /// and so does the one written after it. Their keepalive comes: the text goes in chunks, then the one after it.
    func testAWholeTextWaitsForTheKeepaliveAndTheTextWrittenAfterItWaitsWithIt() throws {
        remember(true)
        try linkUp(secondsAgo: 0)

        try send([longText])
        try send(["See you at six"])

        let waiting = try texts()
        XCTAssertEqual(waiting.map(text), [longText, "See you at six"])
        XCTAssertEqual(waiting.map(messageId), [-1, -1])
        let tox = try XCTUnwrap(self.tox)
        XCTAssertEqual(tox.log, [], "something went before the keepalive")

        try keepaliveSays(true)

        let rows = try texts()
        XCTAssertEqual(rows.map(text), [longText, "See you at six"], "a text was cut")
        XCTAssertEqual(tox.packets, try chunks(of: rows[0]))
        XCTAssertEqual(tox.log, ["182 0/3", "182 1/3", "182 2/3", "text See you at six @\(stamp(rows[1]))"])
        XCTAssertEqual(rows.map(messageId), [0, Int(LongTextSendTox.messageId)])
    }

    /// The link has been up for 10 s with no keepalive: the whole text that waited is cut into the parts the app cuts,
    /// each a row of its own right after it, in its place, and they go a second apart from its own second, then the
    /// text written after it. A text written next is stamped after the last part.
    func testAWholeTextThatWaitedIsCutIntoPartsOnceTheLinkWasUpForTenSecondsWithNoKeepalive() throws {
        remember(true)
        try linkUp(secondsAgo: 0)
        try send([longText])
        try send(["See you at six"])
        let before = try XCTUnwrap(try texts().first)
        let second = stamp(before)
        let place = before.sortTimestamp
        let firstId = hash(before)

        try linkUp(secondsAgo: 11)
        try XCTUnwrap(impl).tox(nil, friendKeepaliveGraceOverWithFriendNumber: Self.friendNumber)
        try settle()

        let parts = AirComposeLimit.parts(of: longText)
        XCTAssertEqual(parts.count, 3)
        let rows = try texts()
        XCTAssertEqual(rows.map(text), parts + ["See you at six"])
        XCTAssertEqual(rows.prefix(3).map(stamp), [second, second + 1, second + 2])
        // The rows are read by index below: with any other count the test ends here, red, and the app runs on.
        XCTAssertEqual(rows.count, 4)
        guard rows.count == 4 else {
            return
        }
        XCTAssertEqual(rows[0].sortTimestamp, place)
        XCTAssertEqual(rows[2].sortTimestamp - place, 0, accuracy: 0.0001, "a part left the place of its text")
        XCTAssertEqual(hash(rows[0]), firstId, "the first part took a new id")
        XCTAssertEqual(Set(rows.map(hash)).count, 4, "two parts share an id")
        let tox = try XCTUnwrap(self.tox)
        XCTAssertEqual(tox.log, parts.enumerated().map { "text \($1) @\(second + UInt32($0))" }
                                + ["text See you at six @\(stamp(rows[3]))"])
        XCTAssertEqual(tox.packets, [], "a chunk went")
        XCTAssertEqual(try XCTUnwrap(chat).lastMessage.flatMap(text), "See you at six", "the last message of the chat moved")

        try send(["Next"])
        XCTAssertGreaterThan(stamp(try XCTUnwrap(try texts().last)), second + 2)
    }

    /// The parts of one send: the first waits whole, the second with it. Cut, the first stays before the second.
    func testThePartsOfAWholeTextThatWaitedStayBeforeTheTextSentWithIt() throws {
        remember(true)
        try linkUp(secondsAgo: 0)
        try send([longText, "See you at six"])
        XCTAssertEqual(try texts().map(messageId), [-1, -1])

        try keepaliveSays(false)

        let parts = AirComposeLimit.parts(of: longText)
        XCTAssertEqual(try texts().map(text), parts + ["See you at six"])
        XCTAssertEqual(try XCTUnwrap(tox).texts, parts + ["See you at six"])
    }

    /// A keepalive that says they do not put chunks together cuts the whole text that waited for it at once.
    func testAKeepaliveThatSaysNoCutsTheWholeTextThatWaitedForIt() throws {
        remember(true)
        try linkUp(secondsAgo: 0)
        try send([longText])

        try keepaliveSays(false)

        XCTAssertEqual(try texts().map(text), AirComposeLimit.parts(of: longText))
        XCTAssertEqual(try XCTUnwrap(tox).texts, AirComposeLimit.parts(of: longText))
        XCTAssertEqual(store.remembered(friendKey), false)
    }

    /// A friend never heard gets the text in parts at once, each a row of its own; the one call is told once, with the
    /// first.
    func testAFriendNeverHeardGetsALongTextInPartsAtOnce() throws {
        try linkUp(secondsAgo: 30)
        var told: [String?] = []
        try XCTUnwrap(chats).sendMessage(to: try XCTUnwrap(chat), text: longText, type: .normal, successBlock: { message in
            told.append(message.flatMap { self.text($0) })
        }, failureBlock: { error in
            XCTFail("the text was refused: \(String(describing: error))")
        })
        try settle()

        let parts = AirComposeLimit.parts(of: longText)
        XCTAssertEqual(told, [parts[0]])
        let rows = try texts()
        XCTAssertEqual(rows.map(text), parts)
        let first = stamp(rows[0])
        XCTAssertEqual(try XCTUnwrap(tox).log, parts.enumerated().map { "text \($1) @\(first + UInt32($0))" })
    }

    /// Without the cut of the app a part ends after the last whole character that fits: no part is longer than one Tox
    /// message, none splits a character, and together they are the text.
    func testWithoutTheCutOfTheAppAPartEndsAfterTheLastWholeCharacterThatFits() throws {
        let chats = try XCTUnwrap(self.chats)
        chats.partsOfLongText = nil
        try linkUp(secondsAgo: 30)
        // A thumb with a skin tone is one character of 8 bytes: 166 of them fit one Tox message.
        let words = String(repeating: "\u{1F44D}\u{1F3FD}", count: 400)

        try send([words])

        let parts = try texts().compactMap(text)
        XCTAssertEqual(parts.map { $0.count }, [166, 166, 68])
        XCTAssertEqual(parts.joined(), words)
        XCTAssertTrue(parts.allSatisfy { $0.utf8.count <= Int(kOCTFriendKeepaliveMessageBytes) })
        XCTAssertTrue(parts.allSatisfy { $0.count * 8 == $0.utf8.count }, "a part split a character")
    }

    /// A text that went in chunks goes again in chunks alone: not while the friend's keepalive has not come on a new
    /// link, nor once it is late, but once it says so. A send in chunks that fails leaves it as one that went.
    func testATextThatWentInChunksGoesAgainInChunksAlone() throws {
        try linkUp(secondsAgo: 30)
        try keepaliveSays(true)
        try send([longText])
        let row = try XCTUnwrap(try texts().first)
        let tox = try XCTUnwrap(self.tox)
        let impl = try XCTUnwrap(self.impl)
        let friend = try XCTUnwrap(self.friend)
        tox.forget()

        try linkUp(secondsAgo: 0)
        impl.resendUndeliveredMessages(to: friend)
        try settle()
        try linkUp(secondsAgo: 11)
        impl.tox(nil, friendKeepaliveGraceOverWithFriendNumber: Self.friendNumber)
        try settle()
        XCTAssertEqual(tox.log, [], "it went again before the keepalive")
        XCTAssertEqual(try texts().map(text), [longText], "a text that went was cut")

        try keepaliveSays(true)
        XCTAssertEqual(tox.packets, try chunks(of: row))

        tox.forget()
        tox.refusesPackets = true
        impl.resendUndeliveredMessages(to: friend)
        try settle()
        XCTAssertEqual(messageId(row), 0, "a send that failed took back a text that went")
        XCTAssertEqual(tox.log, [])
    }

    /// An edit longer than 1300 bytes that could not go is sent again in all its slices of version 2, in order.
    func testAnEditThatWaitedGoesAgainInAllItsSlices() throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let chats = try XCTUnwrap(self.chats)
        let tox = try XCTUnwrap(self.tox)
        let id = String(repeating: "0123456789ABCDEF", count: 4)
        let row = try XCTUnwrap(realmManager.addMessage(withText: "Salam", type: .normal, chat: try XCTUnwrap(chat),
                                                        sender: nil, messageId: 1, msgv3HashHex: id, sentPush: false,
                                                        tssent: 0, tsrcvd: 0))
        realmManager.update(row, with: { ($0 as AnyObject).setValue(true, forKeyPath: "messageText.isDelivered") })
        let edit = String(repeating: "Salam alaykum. ", count: 140).trimmingCharacters(in: .whitespaces)
        XCTAssertGreaterThan(edit.utf8.count, Int(kOCTFriendEditV1Bytes))

        tox.refusesPackets = true
        chats.editMessage(row, newText: edit)
        XCTAssertEqual(text(row), edit)
        XCTAssertEqual(row.value(forKey: "editPending") as? Bool, true)

        tox.refusesPackets = false
        chats.tickDeliveryWatchdog()
        try settle()

        let packets = tox.packets
        XCTAssertEqual(tox.log, ["186 2", "186 2"])
        let time = try XCTUnwrap(packets.first).subdata(in: 36 ..< 40).reduce(UInt32(0)) { $0 << 8 | UInt32($1) }
        let anchor = try XCTUnwrap(OCTAutoDelete.anchor(hex: id))
        XCTAssertEqual(packets, OCTEditSlices.packets(hash: anchor, editTime: time, text: edit))
        XCTAssertEqual(row.value(forKey: "editPending") as? Bool, false)
    }

    /// A long text whose first chunk went and whose second did not is changed where it waits: it goes again under a
    /// hash of its own, and the friend's client, which holds the chunk that went, puts together the new words alone,
    /// never the old chunk with the new ones (docs/LONG-TEXTS.md 4.3).
    func testALongTextChangedWhereItWaitsAfterAChunkOfItWentIsNeverPutTogetherWithIt() throws {
        try linkUp(secondsAgo: 30)
        try keepaliveSays(true)
        let tox = try XCTUnwrap(self.tox)
        tox.packetsLeft = 1
        try send([longText])
        let row = try XCTUnwrap(try texts().first)
        XCTAssertEqual(messageId(row), -1, "a send in chunks that failed left the text as one that went")
        XCTAssertEqual(tox.log, ["182 0/3"])
        let receiver = OCTMessageChunkAssembler()
        let friendNumber = UInt32(Self.friendNumber)
        XCTAssertNil(receiver.take(packet: try XCTUnwrap(tox.packets.first), friendNumber: friendNumber, atMs: 0))
        let hashBefore = hash(row)

        // As many chunks as before: the old first one fits the count of the new ones.
        let changed = longText.replacingOccurrences(of: "Peace", with: "Grace")
        try changeWhereItWaits(row, to: changed)
        XCTAssertNotEqual(hash(row).uppercased(), hashBefore.uppercased(), "the new words went under the old hash")

        tox.forget()
        tox.packetsLeft = nil
        try XCTUnwrap(impl).resendUndeliveredMessages(to: try XCTUnwrap(friend))
        try settle()
        let packets = tox.packets
        XCTAssertEqual(packets, try chunks(of: row))
        let taken = packets.compactMap { receiver.take(packet: $0, friendNumber: friendNumber, atMs: 1) }
        XCTAssertEqual(taken.map { $0.text }, [changed], "the old chunk was put together with the new ones")
        XCTAssertEqual(taken.first?.msgv3HashHex.uppercased(), hash(row).uppercased())
    }

    /// A text no longer than one Tox message went whole or not at all: changed where it waits, it keeps its hash.
    func testAShortTextChangedWhereItWaitsKeepsItsHash() throws {
        let id = String(repeating: "0123456789ABCDEF", count: 4)
        let row = try XCTUnwrap(try XCTUnwrap(realmManager).addMessage(withText: "Salam", type: .normal,
                                                                       chat: try XCTUnwrap(chat), sender: nil,
                                                                       messageId: -1, msgv3HashHex: id, sentPush: false,
                                                                       tssent: 0, tsrcvd: 0))

        try changeWhereItWaits(row, to: "Salam alaykum")

        XCTAssertEqual(hash(row), id)
    }

    /// A reply longer than one Tox message to a friend who does not put chunks together: its header, with a long quote,
    /// rides whole on the first part with the start of the words, and the rest of the words follow it alone.
    func testTheHeaderOfAReplyRidesWholeOnItsFirstPartToAFriendWhoTakesNoChunks() throws {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = 42
        meta.senderPubkeyTail = "ab12"
        meta.sortTimestampMs = 1_800_000_000_000
        meta.senderName = "Amina bint Abdullah al-Ansariyya al-Madaniyya"
        // 200 characters of three bytes each: a header of 683 bytes.
        meta.previewText = String(repeating: "\u{548C}\u{5E73}", count: 100)
        let reply = MessageReplyHelper.encode(meta, bodyText: unbrokenWords)

        let parts = try partsToAFriendWhoTakesNoChunks(reply)

        let first = MessageReplyHelper.parse(try XCTUnwrap(parts.first))
        XCTAssertEqual(first.reply?.localMessageId, 42)
        XCTAssertFalse(first.bodyText.isEmpty, "the header went alone")
        XCTAssertEqual(first.bodyText + parts.dropFirst().joined(), unbrokenWords)
        XCTAssertTrue(parts.dropFirst().allSatisfy { MessageReplyHelper.parse($0).reply == nil })
    }

    /// So do the header lines of a forward.
    func testTheHeaderLinesOfAForwardRideWholeOnItsFirstPartToAFriendWhoTakesNoChunks() throws {
        // Two header lines of 320 bytes each.
        let line = ForwardHeaders.mark + "Forwarded from " + String(repeating: "\u{963F}\u{7C73}\u{5A1C}", count: 33)
            + "\u{963F}\n"
        let forward = line + line + unbrokenWords

        let parts = try partsToAFriendWhoTakesNoChunks(forward)

        let first = try XCTUnwrap(ForwardHeaders.parse(try XCTUnwrap(parts.first)))
        XCTAssertEqual(first.names.count, 2, "the header lines went alone")
        XCTAssertEqual(first.words + parts.dropFirst().joined(), unbrokenWords)
        XCTAssertTrue(parts.dropFirst().allSatisfy { ForwardHeaders.parse($0) == nil })
    }

    /// 4.5: a file sent right after a long text stands after its last message, and is the chat's last; a text sent
    /// right after the file stands after the file. While our own node is offline the rows of the texts are written once
    /// the send queue hands them on, after the row of the file, written as the file is handed over; the clock the texts
    /// are dated by runs 10 s ahead of those writes, so each row stands where its date says.
    func testAFileSentRightAfterALongTextStandsAfterItAndATextAfterTheFile() throws {
        let dataSource = try XCTUnwrap(self.dataSource)
        dataSource.connected = false
        let chatsClass = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: OCTSubmanagerChatsImpl.Type.self)
        let sent = (Date().timeIntervalSince1970 + 10).rounded(.down)
        chatsClass.now = { sent }
        defer {
            chatsClass.now = nil
        }
        let chats = try XCTUnwrap(self.chats)
        let chat = try XCTUnwrap(self.chat)
        let files = try offeringFiles()
        let path = try XCTUnwrap(directory).appendingPathComponent("plan.pdf").path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: Data(count: 2_000)))

        chats.sendMessage(to: chat, text: longText, type: .normal, successBlock: nil, failureBlock: { error in
            XCTFail("the long text was refused: \(String(describing: error))")
        })
        files.sendFile(atPath: path, moveToUploads: false, replyHeader: nil, fileIdHex: nil, to: chat) { error in
            XCTFail("the file was refused: \(error)")
        }
        try settle()

        let parts = AirComposeLimit.parts(of: longText)
        XCTAssertEqual(try rows().map(words), parts + ["plan.pdf"])
        XCTAssertEqual(chat.lastMessage.map(words), "plan.pdf", "the chat's last message is not the one last in it")

        chats.sendMessage(to: chat, text: "See you at six", type: .normal, successBlock: nil, failureBlock: { error in
            XCTFail("the text after the file was refused: \(String(describing: error))")
        })
        try settle()

        let ordered = try rows()
        XCTAssertEqual(ordered.map(words), parts + ["plan.pdf", "See you at six"])
        XCTAssertEqual(ordered.map { Int((($0.sortTimestamp - sent) * 1_000).rounded()) }, Array(0 ... parts.count + 1),
                       "the rows do not stand a millisecond apart from the moment the first was sent")
        XCTAssertEqual(chat.lastMessage.map(words), "See you at six")
    }

    /// 4.5 and a delete: the rows of a long text of ours are written after the row of the file sent right after it,
    /// which stands after them, and the adds leave the file the chat's last. A message of ours from before them is
    /// deleted: the file stays the chat's last, and the chat its place in the list. A text of ours sent after the file
    /// is deleted: the file is the chat's last again, and the chat stands by the row written last, the last message of
    /// the text.
    func testADeleteLeavesTheFileSentRightAfterALongTextTheChatsLast() throws {
        let dataSource = try XCTUnwrap(self.dataSource)
        dataSource.connected = false
        let realmManager = try XCTUnwrap(self.realmManager)
        let chats = try XCTUnwrap(self.chats)
        let chat = try XCTUnwrap(self.chat)
        let files = try offeringFiles()
        let path = try XCTUnwrap(directory).appendingPathComponent("plan.pdf").path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: Data(count: 2_000)))
        _ = try XCTUnwrap(realmManager.addMessage(withText: "Salam", type: .normal, chat: chat,
                                                  sender: try XCTUnwrap(friend), messageId: 0, msgv3HashHex: nil,
                                                  sentPush: false, tssent: 0, tsrcvd: 0))
        let before = try XCTUnwrap(realmManager.addMessage(withText: "Wa alaykum salam", type: .normal, chat: chat,
                                                           sender: nil, messageId: 1, msgv3HashHex: nil,
                                                           sentPush: false, tssent: 0, tsrcvd: 0))

        chats.sendMessage(to: chat, text: longText, type: .normal, successBlock: nil, failureBlock: { error in
            XCTFail("the long text was refused: \(String(describing: error))")
        })
        files.sendFile(atPath: path, moveToUploads: false, replyHeader: nil, fileIdHex: nil, to: chat) { error in
            XCTFail("the file was refused: \(error)")
        }
        try settle()

        let parts = AirComposeLimit.parts(of: longText)
        let ordered = try rows()
        XCTAssertEqual(ordered.map(words), ["Salam", "Wa alaykum salam"] + parts + ["plan.pdf"])
        // The rows are read by index below: with any other count the test ends here, red, and the app runs on.
        guard ordered.count == parts.count + 3 else {
            return
        }
        let lastPart = ordered[parts.count + 1]
        XCTAssertLessThan(ordered[parts.count + 2].dateInterval, ordered[2].dateInterval,
                          "the rows of the text were written before the row of the file")
        XCTAssertEqual(chat.lastMessage.map(words), "plan.pdf")
        let activity = chat.lastActivityDateInterval

        chats.removeMessages([before])

        XCTAssertEqual(chat.lastMessage.map(words), "plan.pdf",
                       "the delete left the chat's last a message of the text, which stands before the file")
        XCTAssertEqual(chat.lastActivityDateInterval, activity, "the chat moved in the list")

        chats.sendMessage(to: chat, text: "See you at six", type: .normal, successBlock: nil, failureBlock: { error in
            XCTFail("the text after the file was refused: \(String(describing: error))")
        })
        try settle()
        let after = try XCTUnwrap(try rows().last)
        XCTAssertEqual(words(after), "See you at six")
        XCTAssertEqual(chat.lastMessage.map(words), "See you at six")

        chats.removeMessages([after])

        XCTAssertEqual(chat.lastMessage.map(words), "plan.pdf",
                       "the delete of the last left the chat's last a message of the text before the file")
        XCTAssertEqual(chat.lastActivityDateInterval, lastPart.dateInterval,
                       "the chat does not stand by the row written last, the last message of the text")
    }

    /// 4.5 and the cut (4.1, rule 3): a long text that waits whole for the friend's keepalive, and a file sent right
    /// after it, whose row is written before the text's and stands after it. Once the link was up for 10 s with no
    /// keepalive the text is cut into parts, rows written after the file's: the file stays the chat's last, as the adds
    /// of the parts leave it.
    func testAFileSentRightAfterAWholeTextThatWaitsStaysTheChatsLastOnceTheTextIsCut() throws {
        remember(true)
        try linkUp(secondsAgo: 0)
        let chats = try XCTUnwrap(self.chats)
        let chat = try XCTUnwrap(self.chat)
        let files = try offeringFiles()
        let path = try XCTUnwrap(directory).appendingPathComponent("plan.pdf").path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: Data(count: 2_000)))

        chats.sendMessageParts(to: chat, parts: [longText], type: .normal, successBlock: nil,
                               failureBlock: { error, index in
            XCTFail("part \(index) was refused: \(String(describing: error))")
        })
        files.sendFile(atPath: path, moveToUploads: false, replyHeader: nil, fileIdHex: nil, to: chat) { error in
            XCTFail("the file was refused: \(error)")
        }
        try settle()

        let waiting = try rows()
        XCTAssertEqual(waiting.map(words), [longText, "plan.pdf"])
        // The rows are read by index below: with any other count the test ends here, red, and the app runs on.
        guard waiting.count == 2 else {
            return
        }
        XCTAssertEqual(messageId(waiting[0]), -1, "the text did not wait")
        XCTAssertLessThan(waiting[1].dateInterval, waiting[0].dateInterval,
                          "the row of the text was written before the row of the file")
        XCTAssertEqual(chat.lastMessage.map(words), "plan.pdf")

        try linkUp(secondsAgo: 11)
        try XCTUnwrap(impl).tox(nil, friendKeepaliveGraceOverWithFriendNumber: Self.friendNumber)
        try settle()

        XCTAssertEqual(try rows().map(words), AirComposeLimit.parts(of: longText) + ["plan.pdf"])
        XCTAssertEqual(chat.lastMessage.map(words), "plan.pdf",
                       "the cut left the chat's last a part of the text, which stands before the file")
    }

    // MARK: - Helpers

    private func makeConversation() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("long-text-send-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory

        // What a keepalive said is kept with the profile, here in memory: the app's copy of objcTox reads it.
        let profileDefaults = try GroupTestBed.appClass("OCTProfileDefaults", as: OCTProfileDefaults.Type.self)
        storeBefore = profileDefaults.spaceStore
        profileDefaults.spaceStore = store
        self.profileDefaults = profileDefaults
        let keepaliveClass = try GroupTestBed.appClass("OCTFriendKeepalive", as: OCTFriendKeepalive.Type.self)
        self.keepaliveClass = keepaliveClass

        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("chat.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = friendKey
        friend.friendNumber = Self.friendNumber
        friend.capabilities2 = ""
        friend.connectionStatus = .UDP
        friend.isConnected = true
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))

        let tox = LongTextSendTox(friendKey: friendKey, keepalive: keepaliveClass.init())
        let dataSource = LongTextSendDataSource(tox: tox, realmManager: realmManager)
        let object = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: OCTSubmanagerChatsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        object.setValue(dataSource, forKey: "dataSource")
        let chats = try XCTUnwrap(object as? OCTSubmanagerChats, "OCTSubmanagerChatsImpl sends no chats")
        // As ActiveSessionCoordinator sets it.
        chats.partsOfLongText = { AirComposeLimit.parts(ofMessage: $0) }

        self.realmManager = realmManager
        self.friend = friend
        self.chat = chat
        self.tox = tox
        self.dataSource = dataSource
        self.chats = chats
        self.impl = object
    }

    /// What the friend's last keepalive said, as the profile keeps it; nil forgets it.
    private func remember(_ reassembles: Bool?) {
        store.values["KQChunksFriends"] = reassembles.map { [friendKey: $0] }
    }

    /// The friend's link, as the loop of Tox sees it: up since `secondsAgo`, with nothing their keepalive said on it.
    private func linkUp(secondsAgo: Int64) throws {
        let keepalive = try XCTUnwrap(tox).keepalive
        let now = try XCTUnwrap(keepaliveClass).nowMs()
        keepalive.friendNumber(UInt32(Self.friendNumber), linkUp: false, atMs: now)
        keepalive.friendNumber(UInt32(Self.friendNumber), linkUp: true, atMs: now - secondsAgo * 1_000)
    }

    /// A keepalive of the friend, as the receive path of OCTTox takes it and hands on what is new.
    private func keepaliveSays(_ reassembles: Bool) throws {
        if try XCTUnwrap(tox).keepalive.friendNumber(UInt32(Self.friendNumber), saidReassembles: reassembles) {
            try XCTUnwrap(impl).tox(nil, friendKeepaliveSaysReassembles: reassembles, friendNumber: Self.friendNumber)
        }
        try settle()
    }

    /// Sends `parts` as ChatInputViewManager sends a text, and waits until all of it went or waits.
    private func send(_ parts: [String]) throws {
        try XCTUnwrap(chats).sendMessageParts(to: try XCTUnwrap(chat), parts: parts, type: .normal, successBlock: nil,
                                              failureBlock: { error, index in
            XCTFail("part \(index) was refused: \(String(describing: error))")
        })
        try settle()
    }

    /// `message`, one message of up to 4096 characters as the composer hands it on, sent to a friend never heard, who
    /// gets it in parts at once: the words of their rows, more than one, none longer than one Tox message.
    private func partsToAFriendWhoTakesNoChunks(_ message: String) throws -> [String] {
        try linkUp(secondsAgo: 30)
        try send([message])
        let parts = try texts().compactMap(text)
        XCTAssertGreaterThan(parts.count, 1)
        XCTAssertTrue(parts.allSatisfy { $0.utf8.count <= Int(kOCTFriendKeepaliveMessageBytes) })
        return parts
    }

    /// objcTox's own files submanager, with the Tox and the Realm of the test (LongTextFileDataSource).
    private func offeringFiles() throws -> OCTSubmanagerFilesImpl {
        let files = try GroupTestBed.appClass("OCTSubmanagerFilesImpl", as: OCTSubmanagerFilesImpl.Type.self).init()
        let source = LongTextFileDataSource(tox: try XCTUnwrap(tox), realmManager: try XCTUnwrap(realmManager))
        // The data source is weak: the test keeps it.
        files.setValue(source, forKey: "dataSource")
        fileSource = source
        return files
    }

    /// Changes the words of `message`, which never left, where it waits, as the editor of the chat does.
    private func changeWhereItWaits(_ message: OCTMessageAbstract, to words: String) throws {
        let changed = expectation(description: "the text changed where it waits")
        try XCTUnwrap(chats).changeQueuedText(message, toText: words) { done in
            XCTAssertTrue(done, "the text left meanwhile")
            changed.fulfill()
        }
        wait(for: [changed], timeout: 10)
        XCTAssertEqual(text(message), words)
    }

    /// Until the send queue is empty and the main queue ran what it handed on, which may queue more.
    private func settle() throws {
        let queue = try XCTUnwrap(try XCTUnwrap(impl).sendMessageQueue)
        for _ in 0 ..< 20 {
            queue.waitUntilAllOperationsAreFinished()
            let flushed = expectation(description: "the main queue ran what the send queue handed it")
            DispatchQueue.main.async {
                flushed.fulfill()
            }
            wait(for: [flushed], timeout: 5)
            if queue.operationCount == 0 {
                return
            }
        }
        XCTFail("the send queue never settled")
    }

    /// The texts of the chat, in the chat's order.
    private func texts() throws -> [OCTMessageAbstract] {
        let chat = try XCTUnwrap(self.chat)
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let found = try XCTUnwrap(realmManager).objects(
            with: messageClass,
            predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText != nil", chat.uniqueIdentifier))
            .sortedResults(using: messageClass.chatOrderSortDescriptors(ascending: true))
        return (0 ..< found.count).map { unsafeBitCast(found.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    /// The rows of the chat, texts and files, in the chat's order.
    private func rows() throws -> [OCTMessageAbstract] {
        let chat = try XCTUnwrap(self.chat)
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let found = try XCTUnwrap(realmManager).objects(
            with: messageClass, predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
            .sortedResults(using: messageClass.chatOrderSortDescriptors(ascending: true))
        return (0 ..< found.count).map { unsafeBitCast(found.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    private func text(_ message: OCTMessageAbstract) -> String? {
        return message.value(forKeyPath: "messageText.text") as? String
    }

    /// The words of a text's row, or the name of a file's.
    private func words(_ message: OCTMessageAbstract) -> String {
        return text(message) ?? (message.value(forKeyPath: "messageFile.fileName") as? String) ?? "?"
    }

    private func messageId(_ message: OCTMessageAbstract) -> Int? {
        return message.value(forKeyPath: "messageText.messageId") as? Int
    }

    private func hash(_ message: OCTMessageAbstract) -> String {
        return message.value(forKeyPath: "messageText.msgv3HashHex") as? String ?? ""
    }

    /// The msgV3 second a row keeps.
    private func stamp(_ message: OCTMessageAbstract) -> UInt32 {
        return UInt32(message.tssent)
    }

    /// The chunks the reference writer makes of a row: its words under its id and second.
    private func chunks(of message: OCTMessageAbstract) throws -> [Data] {
        let anchor = try XCTUnwrap(OCTAutoDelete.anchor(hex: hash(message)))
        let words = try XCTUnwrap(text(message))
        return try XCTUnwrap(OCTMessageChunks.packets(hash: anchor, sent: stamp(message), text: words,
                                                      chunkBytes: kOCTMessageChunkSendBytes))
    }
}

/// Stands in for OCTTox: the friend is the test's, a Tox message and a packet go out at once (a packet is refused when
/// the test says so, or once it took as many as the test let it), and what went is kept in order. The keepalive is
/// the app's. Called from the send queue too: what it keeps is read and written on a queue of its own.
private final class LongTextSendTox: NSObject {
    static let messageId: OCTToxMessageId = 1
    @objc let keepalive: OCTFriendKeepalive
    private let friendKey: String
    private let keeping = DispatchQueue(label: "LongTextSendTox")
    private var sentPackets: [Data] = []
    private var sentTexts: [String] = []
    private var entries: [String] = []
    private var refusing = false
    private var takesMore: Int?

    init(friendKey: String, keepalive: OCTFriendKeepalive) {
        self.friendKey = friendKey
        self.keepalive = keepalive
        super.init()
    }

    var refusesPackets: Bool {
        get { return locked { refusing } }
        set { locked { refusing = newValue } }
    }

    /// How many packets it takes yet before it refuses every one; nil for no end.
    var packetsLeft: Int? {
        get { return locked { takesMore } }
        set { locked { takesMore = newValue } }
    }

    var packets: [Data] {
        return locked { sentPackets }
    }

    var texts: [String] {
        return locked { sentTexts }
    }

    /// What went, in order: "182 index/count" for a chunk, "186 version" for an edit, "text words @second" for a
    /// message.
    var log: [String] {
        return locked { entries }
    }

    func forget() {
        locked {
            sentPackets = []
            sentTexts = []
            entries = []
        }
    }

    @objc(performSyncBlockOnToxQueue:)
    func performSyncBlock(onToxQueue block: () -> Void) {
        block()
    }

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        return locked {
            guard !refusing, (takesMore ?? 1) > 0, friendNumber == LongTextSendTests.friendNumber else {
                return false
            }
            takesMore = takesMore.map { $0 - 1 }
            sentPackets.append(bytes)
            let b = [UInt8](bytes)
            if b.first == 182, b.count > 12 {
                entries.append("182 \(Int(b[9]) << 8 | Int(b[10]))/\(Int(b[11]) << 8 | Int(b[12]))")
            }
            else {
                entries.append("\(b.first ?? 0) \(b.count > 3 ? b[3] : 0)")
            }
            return true
        }
    }

    @objc(sendMessageWithFriendNumber:type:message:msgv3HashHex:msgv3tssec:error:)
    func sendMessage(friendNumber: OCTToxFriendNumber, type: OCTToxMessageType, message: String, msgv3HashHex: String?,
                     msgv3tssec: UInt32, error: NSErrorPointer) -> OCTToxMessageId {
        locked {
            sentTexts.append(message)
            entries.append("text \(message) @\(msgv3tssec)")
        }
        return Self.messageId
    }

    /// An offer of a file: our own node is offline in the test that offers one, so toxcore finds the friend not
    /// connected.
    @objc(fileSendWithFriendNumber:kind:fileSize:fileId:fileName:error:)
    func fileSend(friendNumber: OCTToxFriendNumber, kind: OCTToxFileKind, fileSize: OCTToxFileSize, fileId: Data?,
                  fileName: String?, error: NSErrorPointer) -> OCTToxFileNumber {
        error?.pointee = NSError(domain: kOCTToxErrorDomain, code: OCTToxErrorFileSend.friendNotConnected.rawValue)
        return kOCTToxFileNumberFailure
    }

    @objc(friendNumberWithPublicKey:error:)
    func friendNumber(publicKey: String, error: NSErrorPointer) -> OCTToxFriendNumber {
        return publicKey.uppercased() == friendKey ? LongTextSendTests.friendNumber : kOCTToxFriendNumberFailure
    }

    @objc(publicKeyFromFriendNumber:error:)
    func publicKey(fromFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return friendNumber == LongTextSendTests.friendNumber ? friendKey : nil
    }

    private func locked<T>(_ body: () -> T) -> T {
        return keeping.sync(execute: body)
    }
}

/// What OCTSubmanagerChatsImpl asks of OCTManager while it sends, stores and resends a text: our own node is online
/// unless the test says it is not (connected).
private final class LongTextSendDataSource: NSObject {
    private let tox: LongTextSendTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()
    /// Whether our own node is online.
    var connected = true

    init(tox: LongTextSendTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return connected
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

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }

    @objc func managerGetFriends() -> NSObject? {
        return nil
    }
}

/// What OCTSubmanagerFilesImpl asks of OCTManager while it offers a file: the Tox and the Realm of the test, and faux
/// offline messaging, on as the app has it (OCTManagerConfiguration), so a file toxcore does not take waits for the
/// friend.
private final class LongTextFileDataSource: NSObject {
    private let tox: LongTextSendTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: LongTextSendTox, realmManager: OCTRealmManager) {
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

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return true
    }
}

/// What objcTox keeps for the profile, in memory (OCTProfileDefaults).
private final class LongTextSendDefaults: NSObject, OCTProfileDefaultsStore {
    var values: [String: Any] = [:]

    func object(forKey key: String) -> Any? {
        return values[key]
    }

    func setObject(_ value: Any?, forKey key: String) {
        values[key] = value
    }

    /// What is remembered of the friend with `key`.
    func remembered(_ key: String) -> Bool? {
        return (values["KQChunksFriends"] as? [String: Any])?[key] as? Bool
    }
}
