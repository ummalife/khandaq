// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// The header of a reply as Android, the desktop and iOS send it.
private let replyHeader = "[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n[KQ/end]\n"

/// objcTox and Realm are linked into this test bundle as well as into the app, and the two copies do not mix
/// (OwnCaptionOrderTests): every objcTox object of these tests is made from the class of its name.
private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
    let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
    return unsafeBitCast(cls, to: type)
}

private func defaultTheme() throws -> Theme {
    let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
    return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
}

/// A text of yours (no sender), or of the friend's, as objcTox keeps one, sent `ago` seconds before `now`.
private func storedText(_ text: String,
                        sentAgo ago: TimeInterval = 60,
                        before now: Date = Date(),
                        hash: String? = String(repeating: "AB", count: 32),
                        messageId: OCTToxMessageId = 7,
                        delivered: Bool = true,
                        waitsForGroup: Bool = false,
                        sender: String? = nil) throws -> OCTMessageAbstract {
    let messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
    messageText.text = text
    messageText.msgv3HashHex = hash
    messageText.messageId = messageId
    // KHANDAQ (13.12.2026, MSG-03): where it stands: its receipt came, or it waits for its group.
    messageText.isDelivered = delivered
    let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
    message.dateInterval = now.timeIntervalSince1970 - ago
    message.sortTimestamp = message.dateInterval
    message.senderUniqueIdentifier = sender
    message.groupPendingSend = waitsForGroup
    message.messageText = messageText
    return message
}

/**
 KHANDAQ (28.11.2026, groups-2811 SPEC item 1): what of a message the editor shows and what it keeps. The markup before
 the words (a reply's header with its quote, the block of the members a group message mentions, markup this build
 cannot read) stays byte for byte; the words are what the field holds.
 */
final class MessageEditPartsTests: XCTestCase {
    func testAReplyKeepsItsHeaderAndGivesItsWords() {
        let parts = MessageReplyHelper.editableParts(replyHeader + "On my way")
        XCTAssertEqual(parts.markup, replyHeader)
        XCTAssertEqual(parts.body, "On my way")
    }

    func testACyrillicReplyKeepsItsHeaderByteForByte() {
        let header = "[KQ|7|0F0E0D0C|1795867260000|Самина]\nНа месте\n[KQ/end]\n"
        let parts = MessageReplyHelper.editableParts(header + "Иду\nуже рядом")
        XCTAssertEqual(Array(parts.markup.utf8), Array(header.utf8))
        XCTAssertEqual(parts.body, "Иду\nуже рядом", "the lines of the words were lost")
    }

    func testTheWhiteSpaceBeforeTheWordsStaysWithTheMarkup() {
        let parts = MessageReplyHelper.editableParts(replyHeader + "\n  On my way")
        XCTAssertEqual(parts.markup, replyHeader + "\n  ")
        XCTAssertEqual(parts.body, "On my way")
    }

    /// #146: a peer that leaves the footer out sends the quote on the line after the header.
    func testAReplyWithoutItsFooterKeepsItsHeaderAndTheLineOfItsQuote() {
        let raw = "[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\nOn my way"
        let parts = MessageReplyHelper.editableParts(raw)
        XCTAssertEqual(parts.markup, "[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n")
        XCTAssertEqual(parts.body, "On my way")
        XCTAssertEqual(parts.body, MessageReplyHelper.parse(raw).bodyText)
    }

    func testAReplyOfNothingButItsHeaderTakesTheWordsOnALineUnderIt() {
        let raw = "[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five"
        let parts = MessageReplyHelper.editableParts(raw)
        XCTAssertEqual(parts.markup, raw + "\n")
        XCTAssertEqual(parts.body, "")
    }

    func testALegacyQuoteStays() {
        let parts = MessageReplyHelper.editableParts("----\nWhere?\n----\nAt the library")
        XCTAssertEqual(parts.markup, "----\nWhere?\n----\n")
        XCTAssertEqual(parts.body, "At the library")
    }

    func testMarkupThisBuildCannotReadStays() {
        let parts = MessageReplyHelper.editableParts("[KQ|v2|x]\n[KQ/end]\nHello")
        XCTAssertEqual(parts.markup, "[KQ|v2|x]\n[KQ/end]\n")
        XCTAssertEqual(parts.body, "Hello")
    }

    /// KHANDAQ (review of PR #283): the joiners of an emoji (ZWJ) and of a Persian word (ZWNJ) belong to the words. They
    /// went out with the control characters, so an edit of one letter sent the words without them, and the reply showed
    /// them so.
    func testAReplyKeepsTheJoinersOfItsWords() {
        let words = "Салам \u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467} می\u{200C}خواهم"
        let parts = MessageReplyHelper.editableParts(replyHeader + words)
        XCTAssertEqual(Array(parts.markup.utf8), Array(replyHeader.utf8))
        XCTAssertEqual(Array(parts.body.utf8), Array(words.utf8), "the words lost their joiners")

        let shown = MessageReplyHelper.parse(replyHeader + words).bodyText
        XCTAssertEqual(Array(shown.utf8), Array(words.utf8), "the reply shows its words without their joiners")

        let rtl = "\u{200F}سلام\u{2067}Amina\u{2069}"
        XCTAssertEqual(Array(MessageReplyHelper.editableParts(replyHeader + rtl).body.utf8), Array(rtl.utf8),
                       "the marks of direction went")
    }

    /// #161 still holds: a NUL goes, before the words and among them; a tab stays.
    func testAReplyLosesItsNULAndKeepsItsTab() {
        let parts = MessageReplyHelper.editableParts(replyHeader + "\u{0}On my\tway\u{0}")
        XCTAssertEqual(parts.markup, replyHeader + "\u{0}")
        XCTAssertEqual(parts.body, "On my\tway")
        XCTAssertEqual(MessageReplyHelper.parse(replyHeader + "On\u{0} my way").bodyText, "On my way")
    }

    func testAPlainTextIsAllWords() {
        let parts = MessageReplyHelper.editableParts("See you at six\nat the gate")
        XCTAssertEqual(parts.markup, "")
        XCTAssertEqual(parts.body, "See you at six\nat the gate")
    }

    /// What is saved reads back as the same reply with the new words, on every client.
    func testTheNewWordsGoUnderTheSameReply() {
        let parts = MessageReplyHelper.editableParts(replyHeader + "On my way")
        let parsed = MessageReplyHelper.parse(parts.markup + "At the gate")
        XCTAssertEqual(parsed.reply?.localMessageId, 42)
        XCTAssertEqual(parsed.reply?.senderName, "Amina")
        XCTAssertEqual(parsed.reply?.previewText, "See you at five")
        XCTAssertEqual(parsed.bodyText, "At the gate")
    }

    // MARK: Groups

    private let mention = GroupMentionHelper.MentionEntry(pubkey: String(repeating: "C4", count: 32), handle: "amina")

    func testAGroupMessageKeepsTheBlockOfTheMembersItMentions() {
        let block = GroupMentionHelper.block(for: [mention])
        let parts = GroupMentionHelper.editableParts(block + "Salam @amina")
        XCTAssertEqual(parts.markup, block)
        XCTAssertEqual(parts.body, "Salam @amina")
    }

    func testAGroupReplyKeepsItsHeaderAndItsBlock() {
        let block = GroupMentionHelper.block(for: [mention])
        let raw = replyHeader + block + "On my way, @amina"
        let parts = GroupMentionHelper.editableParts(raw)
        XCTAssertEqual(parts.markup, replyHeader + block)
        XCTAssertEqual(parts.body, "On my way, @amina")
        XCTAssertEqual(GroupMentionHelper.parse(parts.markup + "At the gate, @amina").mentions.map { $0.handle }, ["amina"])
    }

    /// KHANDAQ (review of PR #283): the block is taken off the words as they stand, so a handle with a joiner after a
    /// reply's header is kept byte for byte, and the words keep theirs. Read back, the entry is ignored: a handle with a
    /// joiner is not one a cleaned name gives (docs/NAMES.md §4), so its @ stays plain text.
    func testAGroupReplyKeepsAHandleWithAJoinerByteForByte() {
        let handle = "می\u{200C}خواهم"
        let block = GroupMentionHelper.block(for: [GroupMentionHelper.MentionEntry(pubkey: String(repeating: "C4", count: 32),
                                                                                   handle: handle)])
        let words = "Salam @\(handle) \u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}"
        let parts = GroupMentionHelper.editableParts(replyHeader + block + words)
        XCTAssertEqual(Array(parts.markup.utf8), Array((replyHeader + block).utf8), "the block lost its joiner")
        XCTAssertEqual(Array(parts.body.utf8), Array(words.utf8))
        let saved = GroupMentionHelper.parse(parts.markup + "At the gate, @\(handle)")
        XCTAssertEqual(saved.mentions.map { Array($0.handle.utf8) }, [])
        XCTAssertEqual(Array(saved.bodyText.utf8), Array("At the gate, @\(handle)".utf8), "the words lost a byte")
    }

    func testALegacyBlockOfMentionsStays() {
        let parts = GroupMentionHelper.editableParts("[KQ|m]amina[|KQ|m]Salam @amina")
        XCTAssertEqual(parts.markup, "[KQ|m]amina[|KQ|m]")
        XCTAssertEqual(parts.body, "Salam @amina")
    }

    func testAGroupTextWithoutMarkupIsAllWords() {
        let parts = GroupMentionHelper.editableParts("Salam all")
        XCTAssertEqual(parts.markup, "")
        XCTAssertEqual(parts.body, "Salam all")
    }
}

/**
 Which messages may be edited, on the terms of Android's HelperMessageEdit: your own text, not a place, within 48 hours
 of sending, once the others can find it (a msgV3 hash between two people, the group's message id in a group, never a
 private message inside a group); a note of Saved Messages at any age.
 */
final class ChatMessageEditRulesTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_795_867_200)
    private let hour: TimeInterval = 60 * 60

    func testYourTextIsEditedForFortyEightHours() throws {
        XCTAssertTrue(ChatMessageEditRules.canEdit(try storedText("Salam", sentAgo: 60, before: now), inSavedMessages: false, now: now))
        XCTAssertTrue(ChatMessageEditRules.canEdit(try storedText("Salam", sentAgo: 48 * hour - 60, before: now), inSavedMessages: false, now: now))
        XCTAssertFalse(ChatMessageEditRules.canEdit(try storedText("Salam", sentAgo: 48 * hour, before: now), inSavedMessages: false, now: now))
        XCTAssertFalse(ChatMessageEditRules.canEdit(try storedText("Salam", sentAgo: 49 * hour, before: now), inSavedMessages: false, now: now))
    }

    func testAReplyOfYoursIsEditedToo() throws {
        let reply = try storedText(replyHeader + "On my way", before: now)
        XCTAssertTrue(ChatMessageEditRules.canEdit(reply, inSavedMessages: false, now: now))
    }

    func testATextTheFriendCannotFindIsNotEdited() throws {
        XCTAssertFalse(ChatMessageEditRules.canEdit(try storedText("Salam", before: now, hash: nil), inSavedMessages: false, now: now))
        XCTAssertFalse(ChatMessageEditRules.canEdit(try storedText("Salam", before: now, hash: "AB"), inSavedMessages: false, now: now))
    }

    func testANoteOfSavedMessagesIsEditedAtAnyAge() throws {
        let note = try storedText("Buy dates", sentAgo: 400 * hour, before: now, hash: nil)
        XCTAssertTrue(ChatMessageEditRules.canEdit(note, inSavedMessages: true, now: now))
    }

    func testAPlaceTheFriendsTextAndAFileAreNotEdited() throws {
        let place = try storedText(LocationMessage.payload(latitude: 41.0082, longitude: 28.9784), before: now)
        XCTAssertFalse(ChatMessageEditRules.canEdit(place, inSavedMessages: false, now: now))
        XCTAssertFalse(ChatMessageEditRules.canEdit(try storedText("Salam", before: now, sender: "friend"), inSavedMessages: false, now: now))

        let file = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        file.dateInterval = now.timeIntervalSince1970
        file.messageFile = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        XCTAssertFalse(ChatMessageEditRules.canEdit(file, inSavedMessages: true, now: now))
    }

    // MARK: - KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4)

    /// Every `shown` case of tools/message-time-edit: the one moment a message is dated by, on a row kept as objcTox
    /// keeps it (a text of a person with its trailer's time in tssent; a row of a group's history by its record, bounded
    /// by when it came; ours and anything else by dateInterval), through what the bubble, the row of the list and the
    /// head of a reply call; and the row of a chat whose last message it is says that moment.
    func testEveryShownCaseDatesAMessageOnce() throws {
        let vectors = try AppearanceCascadeTests.json("tools/message-time-edit/time_edit_vectors.json")
        let cases = try XCTUnwrap((vectors["cases"] as? [String: Any])?["shown"] as? [[String: Any]])
        for item in cases {
            let name = item["name"] as? String ?? ""
            let facts = try XCTUnwrap(item["facts"] as? [String: Any])
            let ours = facts["ours"] as? Bool ?? false
            let group = facts["chat"] as? String == "group"
            let sent = ((facts["sentMs"] as? NSNumber)?.doubleValue ?? 0) / 1000
            let arrived = ((facts["arrivedMs"] as? NSNumber)?.doubleValue ?? 0) / 1000
            let shown = try XCTUnwrap(((item["expect"] as? [String: Any])?["shownMs"] as? NSNumber)?.doubleValue) / 1000
            XCTAssertEqual(MessageClock.shownInterval(ours: ours, sent: sent, arrived: arrived), shown, accuracy: 0.0005,
                           name)
            let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a file of a group as the transfer keeps it, by its id.
            let groupFile = group && facts["kind"] as? String == "file"
            if groupFile {
                message.messageFile = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
                message.messageFile?.fileName = "voice.opus"
                message.messageFile?.groupMsgIdHashHex = String(repeating: "AB", count: 32)
            }
            else {
                message.messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
                message.messageText?.text = "Salam"
            }
            if ours {
                message.dateInterval = sent
            }
            else if groupFile {
                // Dated and standing where it came, saying when its first packet says it was sent, never later.
                message.groupSenderPeerId = 7
                message.dateInterval = arrived
                message.sortTimestamp = arrived
                message.tssent = sent > 0 ? min(sent, arrived) : 0
            }
            else if group {
                message.groupSenderPeerId = 7
                message.dateInterval = sent > 0 ? min(sent, arrived) : arrived
            }
            else {
                message.senderUniqueIdentifier = "friend"
                message.dateInterval = arrived
                message.tssent = sent.rounded(.down)
            }
            XCTAssertEqual(message.isOutgoing(), ours, name)
            // tssent keeps whole seconds, as the trailer carries them.
            XCTAssertEqual(message.shownDate().timeIntervalSince1970, shown, accuracy: 1, name)
            // KHANDAQ (GRP-24): objcTox gives the same moment, which the history of a group relays.
            XCTAssertEqual(message.shownDateInterval(), shown, accuracy: 1, name)
            let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.lastActivityDateInterval = message.dateInterval
            chat.lastMessage = message
            XCTAssertEqual(try XCTUnwrap(AirListDataSource.shownDate(of: chat), name).timeIntervalSince1970, shown,
                           accuracy: 1, name)
        }
        XCTAssertEqual(cases.count, 16)
    }

    /// KHANDAQ (inbox #198): the mark of the day over a text of the person that came after midnight, written before it,
    /// is the day it was written, as its bubble says: no mark between it and a text of that evening, and the next text of
    /// the new day begins one of its own. It said "Today" over a bubble of 23:46 written the evening before.
    func testTheDayOverALateTextIsTheDayItWasWritten() throws {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = try XCTUnwrap(TimeZone(identifier: "Europe/Istanbul"))
        let now = try XCTUnwrap(calendar.date(from: DateComponents(year: 2026, month: 12, day: 15, hour: 0, minute: 57)))
        let written = now.addingTimeInterval(-71 * 60)
        func text(sent: Date, came: Date) throws -> OCTMessageAbstract {
            let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            message.messageText?.text = "Salam"
            message.senderUniqueIdentifier = "friend"
            message.dateInterval = came.timeIntervalSince1970
            message.tssent = sent.timeIntervalSince1970.rounded(.down)
            return message
        }
        let evening = try text(sent: written.addingTimeInterval(-14 * 60), came: written.addingTimeInterval(-14 * 60))
        let late = try text(sent: written, came: now)
        let next = try text(sent: now, came: now)
        XCTAssertNil(ChatPrivateController.dayMark(of: late, after: evening, now: now, calendar: calendar))
        XCTAssertEqual(ChatPrivateController.dayMark(of: late, after: nil, now: now, calendar: calendar), "Yesterday")
        XCTAssertEqual(ChatPrivateController.dayMark(of: next, after: late, now: now, calendar: calendar), "Today")
    }

    // MARK: - KHANDAQ (13.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 3.1, MSG-03)

    /// Every edit case of tools/message-time-edit says whether Edit is offered and how it goes.
    func testEveryEditCaseSaysWhetherAndHow() throws {
        let vectors = try AppearanceCascadeTests.json("tools/message-time-edit/time_edit_vectors.json")
        XCTAssertEqual((vectors["windowMs"] as? NSNumber)?.doubleValue, ChatMessageEditRules.window * 1000)
        let cases = try XCTUnwrap((vectors["cases"] as? [String: Any])?["edit"] as? [[String: Any]])
        for item in cases {
            let name = item["name"] as? String ?? ""
            let facts = try XCTUnwrap(item["facts"] as? [String: Any])
            let expect = try XCTUnwrap(item["expect"] as? [String: Any])
            let chat = try XCTUnwrap(ChatMessageEditRules.Chat(rawValue: facts["chat"] as? String ?? ""), name)
            let kind = try XCTUnwrap(ChatMessageEditRules.Kind(rawValue: facts["kind"] as? String ?? ""), name)
            let state = try XCTUnwrap(ChatMessageEditRules.State(rawValue: facts["state"] as? String ?? ""), name)
            let rule = ChatMessageEditRules.Facts(chat: chat,
                                                  ours: facts["ours"] as? Bool ?? true,
                                                  kind: kind,
                                                  state: state,
                                                  groupPrivate: facts["groupPrivate"] as? Bool ?? false,
                                                  chunked: facts["chunked"] as? Bool ?? false,
                                                  wordsApart: facts["wordsApart"] as? Bool ?? true,
                                                  forwarded: facts["forwarded"] as? Bool ?? false,
                                                  age: ((facts["ageMs"] as? NSNumber)?.doubleValue ?? 0) / 1000)
            let how = ChatMessageEditRules.how(rule)
            XCTAssertEqual(how != nil, expect["editable"] as? Bool, name)
            XCTAssertEqual(how?.rawValue, expect["how"] as? String, name)
        }
        XCTAssertEqual(cases.count, 23)
    }

    /// KHANDAQ (14.12.2026, inbox #154, version 3 of the rule): every case of a forwarded text, none edited.
    func testEveryForwardCaseIsNeverEdited() throws {
        let vectors = try AppearanceCascadeTests.json("tools/message-time-edit/time_edit_vectors.json")
        let cases = try XCTUnwrap((vectors["cases"] as? [String: Any])?["forward"] as? [[String: Any]])
        for item in cases {
            let name = item["name"] as? String ?? ""
            let facts = try XCTUnwrap(item["facts"] as? [String: Any])
            XCTAssertEqual(facts["forwarded"] as? Bool, true, name)
            XCTAssertEqual((item["expect"] as? [String: Any])?["editable"] as? Bool, false, name)
            let rule = ChatMessageEditRules.Facts(chat: try XCTUnwrap(ChatMessageEditRules.Chat(rawValue: facts["chat"] as? String ?? ""), name),
                                                  ours: facts["ours"] as? Bool ?? true,
                                                  kind: try XCTUnwrap(ChatMessageEditRules.Kind(rawValue: facts["kind"] as? String ?? ""), name),
                                                  state: try XCTUnwrap(ChatMessageEditRules.State(rawValue: facts["state"] as? String ?? ""), name),
                                                  forwarded: true,
                                                  age: ((facts["ageMs"] as? NSNumber)?.doubleValue ?? 0) / 1000)
            XCTAssertNil(ChatMessageEditRules.how(rule), name)
        }
        XCTAssertEqual(cases.count, 5)
    }

    /// KHANDAQ (14.12.2026, inbox #154): a forwarded text is never edited, read off its words as the chat reads the line
    /// "Forwarded from" over them: a forward kept in Saved Messages, our text forwarded to a person, delivered or never
    /// left, and to a group. A text that only has the mark further on is no forward and keeps its Edit.
    func testAForwardedTextIsNeverEdited() throws {
        let line = ForwardHeaders.mark + "Forwarded from Amina\n"
        let note = try storedText(line + "Buy dates", before: now, hash: nil, messageId: -1, delivered: false)
        XCTAssertTrue(ChatMessageEditRules.isForwarded(note))
        XCTAssertNil(ChatMessageEditRules.how(of: note, inSavedMessages: true, now: now), "a forward kept in Saved Messages")
        let androidLine = try storedText(ForwardHeaders.mark + "Amina" + ForwardHeaders.dot + "Lessons\nBuy dates",
                                         before: now, hash: nil, messageId: -1, delivered: false)
        XCTAssertNil(ChatMessageEditRules.how(of: androidLine, inSavedMessages: true, now: now), "as Android writes the line")
        XCTAssertNil(ChatMessageEditRules.how(of: try storedText(line + "Salam", before: now), inSavedMessages: false, now: now),
                     "our text forwarded to a person, delivered")
        XCTAssertNil(ChatMessageEditRules.how(of: try storedText(line + "Salam", before: now, messageId: -1, delivered: false),
                                              inSavedMessages: false, now: now),
                     "our text forwarded to a person that never left")
        XCTAssertNil(ChatMessageEditRules.howInGroup(of: try storedText(line + "Salam all", before: now), now: now),
                     "our text forwarded to a group")
        XCTAssertNil(ChatMessageEditRules.howInGroup(of: try storedText(line + "Salam all", before: now, messageId: 0,
                                                                        waitsForGroup: true), now: now),
                     "our text forwarded to a group, waiting for it")

        let markFurtherOn = try storedText("See " + ForwardHeaders.mark + "Forwarded from Amina\nBuy dates", before: now,
                                           hash: nil, messageId: -1, delivered: false)
        XCTAssertFalse(ChatMessageEditRules.isForwarded(markFurtherOn))
        XCTAssertEqual(ChatMessageEditRules.how(of: markFurtherOn, inSavedMessages: true, now: now), .local)
        let lineAlone = try storedText(line, before: now, hash: nil, messageId: -1, delivered: false)
        XCTAssertFalse(ChatMessageEditRules.isForwarded(lineAlone), "a header that no words follow is words")
        XCTAssertEqual(ChatMessageEditRules.how(of: lineAlone, inSavedMessages: true, now: now), .local)
    }

    /// A text to a person that never left (message id -1) is changed in place at any age; one that left without its
    /// receipt has no Edit (its stored hash made it editable); once its receipt came, the packet within 48 hours.
    func testATextToAPersonIsChangedInPlaceUntilItLeavesAndByThePacketOnceItCame() throws {
        let queued = try storedText("Salam", sentAgo: 5 * 24 * hour, before: now, messageId: -1, delivered: false)
        XCTAssertEqual(ChatMessageEditRules.how(of: queued, inSavedMessages: false, now: now), .inPlace)
        let left = try storedText("Salam", before: now, messageId: 7, delivered: false)
        XCTAssertNil(ChatMessageEditRules.how(of: left, inSavedMessages: false, now: now), "a text without its receipt")
        let delivered = try storedText("Salam", before: now)
        XCTAssertEqual(ChatMessageEditRules.how(of: delivered, inSavedMessages: false, now: now), .packet)
        let note = try storedText("Buy dates", sentAgo: 400 * hour, before: now, messageId: -1, delivered: false)
        XCTAssertEqual(ChatMessageEditRules.how(of: note, inSavedMessages: true, now: now), .local)
    }

    /// A text waiting for its group is changed where it waits, at any age; one with the group's id by the packet.
    func testATextWaitingForItsGroupIsChangedInPlace() throws {
        let waiting = try storedText("Salam all", sentAgo: 3 * 24 * hour, before: now, messageId: 0,
                                     waitsForGroup: true)
        XCTAssertEqual(ChatMessageEditRules.howInGroup(of: waiting, now: now), .inPlace)
        XCTAssertTrue(ChatMessageEditRules.canEditGroupMessage(waiting, now: now))
        XCTAssertEqual(ChatMessageEditRules.howInGroup(of: try storedText("Salam all", before: now), now: now), .packet)
        let privateOne = try storedText("Only to you", before: now, messageId: 0, waitsForGroup: true)
        privateOne.groupPrivateMessage = true
        XCTAssertNil(ChatMessageEditRules.howInGroup(of: privateOne, now: now), "a private message inside the group")
    }

    func testAGroupTextOfYoursIsEditedOnceItHasTheGroupsId() throws {
        XCTAssertTrue(ChatMessageEditRules.canEditGroupMessage(try storedText("Salam", before: now), now: now))
        XCTAssertFalse(ChatMessageEditRules.canEditGroupMessage(try storedText("Salam", before: now, messageId: 0), now: now),
                       "a text with no id that waits no more")
        XCTAssertFalse(ChatMessageEditRules.canEditGroupMessage(try storedText("Salam", sentAgo: 49 * hour, before: now), now: now))

        let theirs = try storedText("Salam", before: now)
        theirs.groupSenderPeerId = 3
        XCTAssertFalse(ChatMessageEditRules.canEditGroupMessage(theirs, now: now))

        let privateOne = try storedText("Only to you", before: now)
        privateOne.groupPrivateMessage = true
        XCTAssertFalse(ChatMessageEditRules.canEditGroupMessage(privateOne, now: now), "a private message inside the group")

        let notice = try storedText("Amina joined", before: now)
        notice.groupSystemMessage = true
        XCTAssertFalse(ChatMessageEditRules.canEditGroupMessage(notice, now: now))
    }
}

/**
 The editor of a message in the field (it was a one-line alert): the field takes the words under an "Editing" bar, Save
 sends the markup and the new words, and the field gets its draft back however the edit ends.
 */
final class ChatMessageEditorTests: XCTestCase {
    private var host: UIView!
    private var input: ChatInputView!
    private var replyController: ChatReplyController!
    private var editor: ChatMessageEditor!
    private var messages: [String: OCTMessageAbstract] = [:]
    private var saved: [(id: String, text: String)] = []
    private var refusals: [String] = []
    /// KHANDAQ (13.12.2026, MSG-03): the changes in place asked of the queue, and what the queue answers.
    private var changedInPlace: [(id: String, text: String)] = []
    private var queueAnswers: (OCTMessageAbstract) -> Bool = { _ in true }
    /// The editor's clock: the rules are asked by it at Save.
    private var clock = Date()

    override func setUpWithError() throws {
        try super.setUpWithError()
        let theme = try defaultTheme()
        host = UIView(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
        input = ChatInputView(theme: theme)
        input.useAirStyle()
        host.addSubview(input)
        input.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            input.leadingAnchor.constraint(equalTo: host.leadingAnchor),
            input.trailingAnchor.constraint(equalTo: host.trailingAnchor),
            input.bottomAnchor.constraint(equalTo: host.bottomAnchor),
        ])
        replyController = ChatReplyController()
        replyController.install(in: host, above: input, theme: theme)
        clock = Date()
        editor = makeEditor(rules: .direct, theme: theme)
        input.text = "A draft"
        host.layoutIfNeeded()
    }

    override func tearDown() {
        editor = nil
        replyController = nil
        input = nil
        host = nil
        messages = [:]
        saved = []
        refusals = []
        changedInPlace = []
        queueAnswers = { _ in true }
        super.tearDown()
    }

    func testTheFieldTakesTheWordsUnderTheEditingBar() throws {
        try begin(replyHeader + "On my way")

        XCTAssertEqual(input.text, "On my way", "the field holds the header of the reply")
        XCTAssertTrue(input.editsMessage)
        XCTAssertEqual(editor.draftWhileEditing, "A draft")
        XCTAssertTrue(replyController.isShowingEditing)
        XCTAssertFalse(replyController.previewView.isHidden, "no bar over the field")
        let bar = labels(in: replyController.previewView)
        XCTAssertTrue(bar.contains(String(localized: "chat_edit_bar_title")), "the bar does not say Editing: \(bar)")
        XCTAssertTrue(bar.contains("On my way"), "the bar does not show the words: \(bar)")
        XCTAssertFalse(bar.contains { $0.contains("See you at five") }, "the bar shows the quote of the reply")
        XCTAssertEqual(button("air.chat.send")?.accessibilityLabel, String(localized: "message_edit_save"))
        XCTAssertEqual(button("air.chat.attach")?.isHidden, true, "a file can be attached to an edit")
    }

    /// An emptied field shows the microphone outside an edit; during one nothing records over it.
    func testTheMicrophoneStaysAwayFromAnEdit() throws {
        input.voiceButtonEnabled = true
        input.text = ""
        XCTAssertEqual(button("air.chat.voice")?.isHidden, false)

        try begin("See you at six")
        input.text = ""
        XCTAssertEqual(button("air.chat.voice")?.isHidden, true, "a voice note can be recorded over an edit")

        editor.cancel()
        XCTAssertEqual(input.text, "")
        XCTAssertEqual(button("air.chat.voice")?.isHidden, false, "the microphone did not come back")
    }

    func testSaveSendsTheMarkupAndTheNewWordsAndGivesTheDraftBack() throws {
        let message = try begin(replyHeader + "On my way")
        input.text = "At the gate\nby the tree "

        XCTAssertEqual(editor.submit(), .saved)

        XCTAssertEqual(saved.map { $0.id }, [message.uniqueIdentifier])
        XCTAssertEqual(saved.first?.text, replyHeader + "At the gate\nby the tree")
        XCTAssertFalse(editor.isEditing)
        XCTAssertEqual(input.text, "A draft", "the draft did not come back")
        XCTAssertFalse(input.editsMessage)
        XCTAssertTrue(replyController.previewView.isHidden, "the Editing bar stayed")
        XCTAssertEqual(button("air.chat.send")?.accessibilityLabel, String(localized: "air_compose_send"))
        XCTAssertEqual(button("air.chat.attach")?.isHidden, false)
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6; the audit of MSG-34, 2l): the message being edited went at
    /// its end: the edit ends and the field keeps the words; another message going changes nothing.
    func testAnEditOfAMessageThatWentAtItsEndEndsAndKeepsTheWords() throws {
        let message = try begin(replyHeader + "On my way")
        input.text = "At the gate"

        editor.messagesGone(["another row"])
        XCTAssertTrue(editor.isEditing, "another message ended the edit")

        editor.messagesGone([message.uniqueIdentifier])
        XCTAssertFalse(editor.isEditing)
        XCTAssertEqual(input.text, "At the gate", "the words went with the edit")
        XCTAssertFalse(input.editsMessage)
        XCTAssertTrue(saved.isEmpty, "something was saved")
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6; the audit of MSG-34, 2l): a reply being written to a message
    /// that went at its end loses its bar; the words in the field stay; a reply to another message keeps it.
    func testAReplyToAMessageThatWentAtItsEndLosesItsBar() throws {
        let theme = try defaultTheme()
        let message = try storedText("See you at five", sentAgo: 60, before: clock, messageId: 9, delivered: true,
                                     waitsForGroup: false)
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = MessageReplyHelper.stableLocalId(message.uniqueIdentifier)
        meta.senderName = "Amina"
        meta.previewText = "See you at five"
        replyController.resumeReply(meta, theme: theme)
        input.text = "On my way"
        XCTAssertNotNil(replyController.pendingMeta)

        replyController.targetsGone(["another row"])
        XCTAssertNotNil(replyController.pendingMeta, "a reply to another message lost its bar")

        replyController.targetsGone([message.uniqueIdentifier])
        XCTAssertNil(replyController.pendingMeta)
        XCTAssertTrue(replyController.previewView.isHidden, "the bar stayed")
        XCTAssertEqual(input.text, "On my way", "the words went with the bar")
    }

    func testTheSameOrNoWordsSaveNothing() throws {
        try begin("See you at six")
        input.text = " See you at six\n"
        XCTAssertEqual(editor.submit(), .unchanged)

        try begin("See you at six")
        input.text = "  "
        XCTAssertEqual(editor.submit(), .unchanged)

        XCTAssertTrue(saved.isEmpty, "an edit that changes nothing was sent")
        XCTAssertEqual(input.text, "A draft")
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1): the words of an edit to a person hold 4096 characters, the header of
    /// its reply not counted, and past 1300 bytes go as version 2 of the packet; it held 1300 bytes with its markup.
    /// Longer, the field keeps the words to shorten, and the notice says by how many characters, as the counter does.
    func testAnEditLongerThanItsLimitStaysInTheField() throws {
        try begin(replyHeader + "On my way")
        let long = String(repeating: "a", count: AirTextLimit.units + 1)
        input.text = long

        XCTAssertEqual(editor.submit(), .tooLong)

        XCTAssertTrue(saved.isEmpty)
        XCTAssertEqual(refusals, [String(localized: "air_compose_chars_over_edit", 1)])
        XCTAssertTrue(editor.isEditing, "the edit ended with the words lost")
        XCTAssertEqual(input.text, long)

        input.text = String(repeating: "a", count: AirTextLimit.units)
        XCTAssertEqual(editor.submit(), .saved, "an edit of exactly 4096 characters was refused")
        XCTAssertEqual(saved.first?.text, replyHeader + String(repeating: "a", count: AirTextLimit.units))
        XCTAssertGreaterThan(saved.first?.text.utf8.count ?? 0, Int(kOCTMaxEditTextBytes))
    }

    /// Characters are UTF-16 code units, as the counter counts them: an emoji takes two, and 2048 fill an edit.
    func testAnEditCountsItsCharactersAsTheCounterDoes() throws {
        try begin("See you")
        input.text = String(repeating: "\u{1F600}", count: AirTextLimit.units / 2 + 1)
        XCTAssertEqual(editor.submit(), .tooLong)
        XCTAssertEqual(refusals, [String(localized: "air_compose_chars_over_edit", 2)])

        input.text = String(repeating: "\u{1F600}", count: AirTextLimit.units / 2)
        XCTAssertEqual(editor.submit(), .saved)
        XCTAssertEqual(saved.first?.text.utf16.count, AirTextLimit.units)
    }

    /// Words that fit with markup past the bytes the 16 packets of version 2 carry are refused as too long.
    func testAnEditPastTheBytesOfItsPacketsIsRefused() {
        let most = Int(kOCTFriendEditTextBytesMax)
        XCTAssertNil(ChatMessageEditor.refusalOfAPersonsEdit(text: String(repeating: "a", count: most), body: "a"))
        XCTAssertEqual(ChatMessageEditor.refusalOfAPersonsEdit(text: String(repeating: "a", count: most + 1), body: "a"),
                       String(localized: "chat_edit_too_long"))
        let over = String(repeating: "a", count: AirTextLimit.units + 3)
        XCTAssertEqual(ChatMessageEditor.refusalOfAPersonsEdit(text: over, body: over),
                       String(localized: "air_compose_chars_over_edit", 3))
    }

    /// A group keeps the limit of its packet: 1300 bytes with the markup.
    func testAGroupEditKeepsTheLimitOfItsPacket() throws {
        editor = makeEditor(rules: .group, theme: try defaultTheme())
        try begin("Salam all")
        input.text = String(repeating: "a", count: Int(kOCTMaxEditTextBytes) + 1)
        XCTAssertEqual(editor.submit(), .tooLong)
        XCTAssertEqual(refusals, [String(localized: "chat_edit_too_long")])

        input.text = String(repeating: "a", count: Int(kOCTMaxEditTextBytes))
        XCTAssertEqual(editor.submit(), .saved)
        XCTAssertEqual(saved.first?.text.utf8.count, Int(kOCTMaxEditTextBytes))
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md section 5): the edit of a note keeps no limit, past 4096 characters too.
    func testANoteOfSavedMessagesTakesMoreThanAMessage() throws {
        try begin("Buy dates", isSaved: true)
        let long = String(repeating: "a", count: AirTextLimit.units * 2)
        input.text = long

        XCTAssertEqual(editor.submit(), .saved)
        XCTAssertEqual(saved.first?.text, long)
        XCTAssertTrue(refusals.isEmpty)
    }

    func testANoteOfSavedMessagesTakesAnyLength() throws {
        try begin("Buy dates", isSaved: true)
        let long = String(repeating: "Buy dates and milk. ", count: 200).trimmingCharacters(in: .whitespaces)
        input.text = long

        XCTAssertEqual(editor.submit(), .saved)
        XCTAssertEqual(saved.first?.text, long)
    }

    /// KHANDAQ (review of PR #283): the words of an edit whose message was deleted meanwhile gave way to the old draft.
    func testAMessageGoneMeanwhileEndsTheEditAndTheWordsStay() throws {
        let message = try begin("See you at six")
        messages[message.uniqueIdentifier] = nil
        input.text = "See you at seven"

        XCTAssertEqual(editor.submit(), .gone)
        XCTAssertTrue(saved.isEmpty)
        XCTAssertEqual(refusals, [String(localized: "chat_edit_gone")])
        XCTAssertEqual(input.text, "See you at seven", "the words of the edit are lost")
        XCTAssertFalse(editor.isEditing)
        XCTAssertFalse(input.editsMessage)
        XCTAssertTrue(replyController.previewView.isHidden, "the Editing bar stayed")
        XCTAssertEqual(button("air.chat.send")?.accessibilityLabel, String(localized: "air_compose_send"))

        // With no new words nothing is lost: the field gets its draft back, as after any edit that changes nothing.
        input.text = "A draft"
        let untouched = try begin("See you at six")
        messages[untouched.uniqueIdentifier] = nil
        XCTAssertEqual(editor.submit(), .unchanged)
        XCTAssertEqual(input.text, "A draft")
        XCTAssertEqual(refusals.count, 1)
    }

    /// KHANDAQ (review of PR #283): an edit opened a minute before the 48 hours ran out still went after them.
    func testAnEditSavedAfterTheFortyEightHoursIsRefusedAndTheWordsStay() throws {
        try begin("See you at six", sentAgo: ChatMessageEditRules.window - 60)
        input.text = "See you at seven"
        clock = clock.addingTimeInterval(61)

        XCTAssertEqual(editor.submit(), .expired)
        XCTAssertTrue(saved.isEmpty, "an edit went after the 48 hours")
        XCTAssertEqual(refusals, [String(localized: "chat_edit_expired")])
        XCTAssertEqual(input.text, "See you at seven")
        XCTAssertFalse(editor.isEditing)
        XCTAssertFalse(input.editsMessage)
    }

    func testAnEditSavedWithinTheFortyEightHoursGoes() throws {
        try begin("See you at six", sentAgo: ChatMessageEditRules.window - 60)
        input.text = "See you at seven"
        clock = clock.addingTimeInterval(59)

        XCTAssertEqual(editor.submit(), .saved)
        XCTAssertEqual(saved.map { $0.text }, ["See you at seven"])
        XCTAssertTrue(refusals.isEmpty)
    }

    func testAGroupEditIsAskedTheRulesOfAGroupAtSave() throws {
        editor = makeEditor(rules: .group, theme: try defaultTheme())
        try begin("Salam all", sentAgo: ChatMessageEditRules.window - 60)
        input.text = "Salam everyone"
        clock = clock.addingTimeInterval(61)
        XCTAssertEqual(editor.submit(), .expired)
        XCTAssertEqual(input.text, "Salam everyone")

        let privateOne = try begin("Only to you")
        privateOne.groupPrivateMessage = true
        input.text = "Only to you two"
        XCTAssertEqual(editor.submit(), .notNow, "a private message inside the group was saved")
        XCTAssertTrue(saved.isEmpty)
    }

    // MARK: - KHANDAQ (13.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 3.1 and 3.2, MSG-03)

    /// A text that never left changes where it waits: no packet, the edit ends, the draft comes back.
    func testATextThatNeverLeftChangesWhereItWaits() throws {
        let message = try begin(replyHeader + "On my way", sentAgo: 5 * 24 * 60 * 60, messageId: -1, delivered: false)
        input.text = "At the gate"

        XCTAssertEqual(editor.submit(), .changingInPlace)

        XCTAssertEqual(changedInPlace.map { $0.id }, [message.uniqueIdentifier])
        XCTAssertEqual(changedInPlace.first?.text, replyHeader + "At the gate", "the markup stays with the new words")
        XCTAssertTrue(saved.isEmpty, "an edit packet went for a text nobody has")
        XCTAssertFalse(editor.isEditing)
        XCTAssertEqual(input.text, "A draft")
    }

    /// A text waiting for its group changes where it waits too.
    func testATextWaitingForItsGroupChangesWhereItWaits() throws {
        editor = makeEditor(rules: .group, theme: try defaultTheme())
        let message = try begin("Salam all", messageId: 0, waitsForGroup: true)
        input.text = "Salam everyone"

        XCTAssertEqual(editor.submit(), .changingInPlace)

        XCTAssertEqual(changedInPlace.map { $0.text }, ["Salam everyone"])
        XCTAssertEqual(changedInPlace.map { $0.id }, [message.uniqueIdentifier])
        XCTAssertTrue(saved.isEmpty)
        XCTAssertFalse(editor.isEditing)
    }

    /// It left and its receipt came while the change was asked: the packet in place of the change in place (3.2).
    func testATextThatReachedThemMeanwhileTakesThePacket() throws {
        let message = try begin("See you at six", messageId: -1, delivered: false)
        queueAnswers = { message in
            message.messageText?.messageId = 9
            message.messageText?.isDelivered = true
            return false
        }
        input.text = "See you at seven"

        XCTAssertEqual(editor.submit(), .changingInPlace)

        XCTAssertEqual(saved.map { $0.id }, [message.uniqueIdentifier])
        XCTAssertEqual(saved.first?.text, "See you at seven")
        XCTAssertFalse(editor.isEditing)
    }

    /// It left and waits for its receipt: nothing goes, the edit ends and the field keeps the words (3.2).
    func testATextThatLeftWithoutItsReceiptMeanwhileKeepsTheWords() throws {
        _ = try begin("See you at six", messageId: -1, delivered: false)
        queueAnswers = { message in
            message.messageText?.messageId = 9
            return false
        }
        input.text = "See you at seven"

        XCTAssertEqual(editor.submit(), .changingInPlace)

        XCTAssertTrue(saved.isEmpty)
        XCTAssertFalse(editor.isEditing)
        XCTAssertEqual(input.text, "See you at seven", "the words of the edit were lost")
        XCTAssertEqual(refusals, [String(localized: "air_tray_edit_unavailable")])
    }

    /// A text changed in place goes later as a message: by the limit of one, not the 1300 bytes of an edit. KHANDAQ
    /// (19.12.2026, MSG-03): the room of a new message, 1334 bytes of text (AirComposeLimit.bytes), as Android counts it,
    /// not the 1372 of toxcore, 38 of which go to the id and the time of msgV3.
    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1): to a person by the limit of an edit, 4096 characters, as Android: a
    /// text that waits goes as any long text does, whole in chunks or in parts. KHANDAQ (task 50, MSG-44, 7.6 rule 2):
    /// in a group too, its words held to 4096 characters, its markup not counted: a text that waits for its group goes
    /// as a whole of more than one message of the group. One that went is no change in place.
    func testATextChangedInPlaceKeepsTheLimitOfAnEdit() throws {
        for count in [AirComposeLimit.bytes + 1, Int(kOCTToxMaxMessageLength), AirTextLimit.units] {
            _ = try begin("See you", messageId: -1, delivered: false)
            input.text = String(repeating: "a", count: count)
            XCTAssertEqual(editor.submit(), .changingInPlace, "\(count) characters were refused")
        }
        XCTAssertEqual(changedInPlace.map { $0.text.utf16.count }, [1335, 1372, 4096])

        _ = try begin("See you", messageId: -1, delivered: false)
        input.text = String(repeating: "a", count: AirTextLimit.units + 1)
        XCTAssertEqual(editor.submit(), .tooLong)
        XCTAssertTrue(editor.isEditing)
        XCTAssertEqual(input.text.utf16.count, AirTextLimit.units + 1, "the words of the edit were lost")
        XCTAssertEqual(refusals, [String(localized: "air_compose_chars_over_edit", 1)])
        XCTAssertEqual(changedInPlace.count, 3, "a text over the limit of an edit was changed in place")
        editor.cancel()

        editor = makeEditor(rules: .group, theme: try defaultTheme())
        for count in [AirComposeLimit.bytes + 1, Int(kOCTToxGroupMaxMessageLength) + 1, AirTextLimit.units] {
            _ = try begin(replyHeader + "Salam all", messageId: 0, waitsForGroup: true)
            input.text = String(repeating: "a", count: count)
            XCTAssertTrue(editor.changesInPlace, "the text that waits for its group is not changed where it waits")
            XCTAssertEqual(editor.submit(), .changingInPlace, "\(count) characters were refused in a group")
        }
        XCTAssertEqual(changedInPlace.dropFirst(3).map { $0.text.utf16.count - replyHeader.utf16.count },
                       [1335, 1373, 4096])
        _ = try begin(replyHeader + "Salam all", messageId: 0, waitsForGroup: true)
        input.text = String(repeating: "a", count: AirTextLimit.units + 1)
        XCTAssertEqual(editor.submit(), .tooLong, "4097 characters changed in place in a group")
        XCTAssertTrue(editor.isEditing)
        XCTAssertEqual(input.text.utf16.count, AirTextLimit.units + 1, "the words of the edit were lost")
        XCTAssertEqual(refusals.last, String(localized: "air_compose_chars_over_edit", 1))
        editor.cancel()
        XCTAssertEqual(changedInPlace.count, 6, "a text over the limit of an edit was changed in place in a group")

        _ = try begin("Salam all", messageId: 7)
        XCTAssertFalse(editor.changesInPlace, "a text that went is changed where it waited")
        editor.cancel()
        XCTAssertEqual(AirComposeLimit.bytes, 1334)
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a caption is never a whole. One that waits for its group,
    /// changed where it waits, keeps the room of one message, 1334 bytes of text with its markup, as before: past them
    /// the field keeps the words and nothing changes. So does a text whose row is a caption (objcTox marks the first
    /// row of ours so), its edit opened from its own row.
    func testACaptionChangedInPlaceInAGroupKeepsTheRoomOfOneMessage() throws {
        editor = makeEditor(rules: .group, theme: try defaultTheme())
        let room = AirComposeLimit.bytes - replyHeader.utf8.count
        _ = try begin(replyHeader + "Salam all", messageId: 0, waitsForGroup: true, isCaption: true)
        input.text = String(repeating: "a", count: room)
        XCTAssertTrue(editor.changesInPlace, "the caption that waits for its group is not changed where it waits")
        XCTAssertEqual(editor.submit(), .changingInPlace, "a caption of one message was refused")
        XCTAssertEqual(changedInPlace.map { $0.text.utf8.count }, [AirComposeLimit.bytes])

        for row in [false, true] {
            let message = try begin(replyHeader + "Salam all", messageId: 0, waitsForGroup: true, isCaption: !row)
            message.isCaption = row
            input.text = String(repeating: "a", count: room + 1)
            XCTAssertEqual(editor.submit(), .tooLong, "a caption longer than one message changed in place (row \(row))")
            XCTAssertTrue(editor.isEditing)
            XCTAssertEqual(input.text.utf8.count, room + 1, "the words of the edit were lost")
            XCTAssertEqual(refusals.last, String(localized: "chat_edit_too_long"))
            editor.cancel()
        }
        XCTAssertEqual(changedInPlace.count, 1, "a caption longer than one message was changed in place")
    }

    /// A text that left without its receipt is refused at Save, and never a packet; one with no queue to change it in
    /// neither.
    func testNoWayNowSendsNothing() throws {
        _ = try begin("See you at six", messageId: 7, delivered: false)
        input.text = "See you at seven"
        XCTAssertEqual(editor.submit(), .notNow)
        XCTAssertEqual(input.text, "See you at seven")

        editor = makeEditor(rules: .direct, theme: try defaultTheme(), changesInPlace: false)
        _ = try begin("See you at six", messageId: -1, delivered: false)
        input.text = "See you at seven"
        XCTAssertEqual(editor.submit(), .notNow)
        XCTAssertTrue(saved.isEmpty, "a text nobody has went as an edit packet")
        XCTAssertTrue(changedInPlace.isEmpty)
    }

    /// The 48 hours count for a note of Saved Messages no more at Save than when the edit opens.
    func testANoteOfSavedMessagesIsSavedAtAnyAge() throws {
        try begin("Buy dates", sentAgo: 400 * 60 * 60, isSaved: true)
        input.text = "Buy dates and milk"
        XCTAssertEqual(editor.submit(), .saved)
    }

    func testTheCrossOfTheBarCancelsTheEdit() throws {
        try begin("See you at six")
        input.text = "See you at seven"

        replyController.previewView.onCancel?()

        XCTAssertFalse(editor.isEditing)
        XCTAssertTrue(saved.isEmpty)
        XCTAssertEqual(input.text, "A draft")
        XCTAssertTrue(replyController.previewView.isHidden)
    }

    func testAReplyChosenBeforeTheEditWaitsUnderItAndComesBack() throws {
        let theme = try defaultTheme()
        replyController.resumeReply(quote(), theme: theme)
        try begin("See you at six")

        XCTAssertNil(replyController.takeFileReplyHeader(), "a file sent from an edit took the reply")
        editor.cancel()

        XCTAssertFalse(replyController.previewView.isHidden, "the reply chosen before the edit is gone")
        XCTAssertEqual(replyController.pendingMeta?.previewText, "Where?")
        XCTAssertEqual(replyController.takeFileReplyHeader(), MessageReplyHelper.encode(quote(), bodyText: ""))
        XCTAssertTrue(replyController.previewView.isHidden, "the bar stayed over the field after the file took the reply")
    }

    /// KHANDAQ (review of PR #283): encode keeps 200 characters of a quote, not bytes. A voice note answering 200 flags
    /// or thumbs with a skin tone (8 bytes each) had a header over the 1300 bytes of its packet: objcTox dropped it, the
    /// file went without its quote, and the bar had closed. The quote is shortened until the header passes.
    func testAFileTakesAReplyWhoseQuoteFitsItsPacket() throws {
        let theme = try defaultTheme()
        for emoji in ["\u{1F1F7}\u{1F1FA}", "\u{1F44D}\u{1F3FD}"] {
            var meta = quote()
            meta.senderPubkeyTail = "A1B2C3D4"
            meta.sortTimestampMs = 1_795_867_200_000
            meta.previewText = String(repeating: emoji, count: 200)
            XCTAssertFalse(OCTFileReplyPacket.isReplyHeader(MessageReplyHelper.encode(meta, bodyText: "")), "no case to test")

            replyController.resumeReply(meta, theme: theme)
            let header = try XCTUnwrap(replyController.takeFileReplyHeader(), "the file took no reply")

            XCTAssertTrue(OCTFileReplyPacket.isReplyHeader(header), "objcTox drops the header")
            XCTAssertLessThanOrEqual(header.utf8.count, 1300)
            XCTAssertGreaterThan(header.utf8.count + emoji.utf8.count, 1300, "the quote was cut shorter than the packet needs")
            let quoted = try XCTUnwrap(MessageReplyHelper.parse(header).reply)
            XCTAssertEqual(quoted.senderName, "Amina")
            XCTAssertTrue(quoted.previewText.hasSuffix("\u{2026}"), quoted.previewText)
            XCTAssertTrue(quoted.previewText.dropLast().allSatisfy { String($0) == emoji }, quoted.previewText)
            XCTAssertNil(replyController.pendingMeta)
        }

        // A quote that fits goes whole.
        replyController.resumeReply(quote(), theme: theme)
        XCTAssertEqual(replyController.takeFileReplyHeader(), MessageReplyHelper.encode(quote(), bodyText: ""))
    }

    func testAReplyChosenDuringTheEditEndsIt() throws {
        try begin("See you at six")
        input.text = "See you at seven"

        replyController.resumeReply(quote(), theme: try defaultTheme())

        XCTAssertFalse(editor.isEditing)
        XCTAssertTrue(saved.isEmpty)
        XCTAssertEqual(input.text, "A draft")
        XCTAssertEqual(replyController.pendingMeta?.previewText, "Where?")
        XCTAssertFalse(replyController.isShowingEditing)
    }

    func testASecondEditKeepsTheDraftOfTheFirst() throws {
        try begin("See you at six")
        try begin("On my way")

        XCTAssertEqual(input.text, "On my way")
        XCTAssertEqual(editor.draftWhileEditing, "A draft")
        editor.cancel()
        XCTAssertEqual(input.text, "A draft")
    }

    // MARK: - Helpers

    @discardableResult
    private func begin(_ text: String,
                       sentAgo ago: TimeInterval = 60,
                       isSaved: Bool = false,
                       messageId: OCTToxMessageId = 7,
                       delivered: Bool = true,
                       waitsForGroup: Bool = false,
                       isCaption: Bool = false) throws -> OCTMessageAbstract {
        let message = try storedText(text, sentAgo: ago, before: clock, messageId: messageId, delivered: delivered,
                                     waitsForGroup: waitsForGroup)
        messages[message.uniqueIdentifier] = message
        editor.begin(message, parts: MessageReplyHelper.editableParts(text), isSaved: isSaved, isCaption: isCaption)
        return message
    }

    private func makeEditor(rules: ChatMessageEditor.Rules,
                            theme: Theme,
                            changesInPlace: Bool = true) -> ChatMessageEditor {
        let inPlace: ((OCTMessageAbstract, String, @escaping (Bool) -> Void) -> Void)? = changesInPlace
            ? { [unowned self] message, text, done in
                self.changedInPlace.append((message.uniqueIdentifier, text))
                done(self.queueAnswers(message))
            }
            : nil
        let editor = ChatMessageEditor(inputView: input,
                                       replyController: replyController,
                                       theme: theme,
                                       message: { [unowned self] id in self.messages[id] },
                                       rules: rules,
                                       now: { [unowned self] in self.clock },
                                       inPlace: inPlace,
                                       save: { [unowned self] message, text in self.saved.append((message.uniqueIdentifier, text)) })
        editor.onRefused = { [unowned self] notice in
            self.refusals.append(notice)
        }
        return editor
    }

    private func quote() -> MessageReplyHelper.ReplyMeta {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = 3
        meta.senderName = "Amina"
        meta.previewText = "Where?"
        return meta
    }

    private func button(_ identifier: String) -> UIView? {
        return descendants(of: input).first { $0.accessibilityIdentifier == identifier }
    }

    private func labels(in view: UIView) -> [String] {
        return descendants(of: view).compactMap { ($0 as? UILabel)?.text }
    }

    private func descendants(of view: UIView) -> [UIView] {
        return view.subviews + view.subviews.flatMap { descendants(of: $0) }
    }
}

/**
 KHANDAQ (28.11.2026, groups-2811 SPEC item 2): with the reply bar open, the first file of a send answers that message,
 by whatever way it goes; the caption of media goes as a plain text. While a message is edited, the send button saves
 the edit and the chat keeps the draft it had before.
 */
final class FileReplySendTests: XCTestCase {
    private var directories: [URL] = []
    /// The input managers go first: one that goes away ends the typing in its chat, through the mocks kept below.
    private var screens: [AnyObject] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    private var taken = 0

    override func tearDown() {
        window?.rootViewController?.dismiss(animated: false, completion: nil)
        window?.isHidden = true
        window = nil
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        screens = []
        kept = []
        taken = 0
        super.tearDown()
    }

    func testAFilePickedWithTheReplyBarOpenAnswersTheMessage() throws {
        let (screen, files, _, presenter, _) = try chatScreen()
        let file = try pickedFile(named: "minutes.pdf")

        screen.documentPicker(documentPicker(), didPickDocumentsAt: [file])
        XCTAssertEqual(taken, 0, "the reply was taken before Send")
        try tap(String(localized: "air_compose_send"), on: try XCTUnwrap(presenter.presentedViewController as? UIAlertController))

        XCTAssertEqual(files.sentFileReplies.map { $0.file }, [file.path])
        XCTAssertEqual(files.sentFileReplies.map { $0.replyHeader }, [replyHeader])
        XCTAssertEqual(taken, 1)
    }

    func testOnlyTheFirstPhotoAnswersTheMessageAndTheCaptionGoesPlain() throws {
        let (screen, files, chat, presenter, _) = try chatScreen()
        let photo = try photoImage()
        let items: [MediaSendPreviewItem] = [.image(photo, fileName: "gate.jpg"), .image(photo, fileName: "tree.jpg")]
        // As the preview hands them over on Send: they go once it is away.
        let preview = MediaSendPreviewController(items: items, maxItemCount: 10)
        presenter.present(preview, animated: false, completion: nil)

        screen.mediaSendPreviewController(preview, didConfirm: items, caption: " The gate ")
        wait(until: "both photos and the caption went") {
            files.sentFileReplies.count == 2 && chat.lastMessage != nil
        }

        // KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 7): each goes under a name of media, not the one it came
        // under; the reply rides on the first.
        XCTAssertEqual(files.sentFileReplies.count, 2)
        let names = files.sentFileReplies.map { $0.file }
        XCTAssertTrue(names.allSatisfy { OutgoingMedia.isMediaName($0) }, "\(names)")
        XCTAssertEqual(files.sentFileReplies.map { $0.replyHeader }, [replyHeader, nil])
        XCTAssertEqual(chat.lastMessage?.messageText?.text, "The gate", "the caption carries the reply's header")
        XCTAssertEqual(taken, 1, "the reply was taken more than once")
    }

    func testAFileOfSavedMessagesKeepsTheReplyOnItsRow() throws {
        let (chat, realm) = try profileWithChat()
        let objects = SavedFilesObjects(realm: realm)
        let path = try pickedFile(named: "voice.m4a").path

        ChatInputViewManager.recordSavedFile(atPath: path, fileName: "voice.m4a", to: chat, objects: objects, replyHeader: replyHeader)
        ChatInputViewManager.recordSavedFile(atPath: path, fileName: "voice.m4a", to: chat, objects: objects)

        XCTAssertEqual(objects.stored.count, 2)
        let first = try XCTUnwrap(objects.stored.first)
        XCTAssertEqual(objects.replyHeaders.count, 1, "a file stored without a reply took one")
        XCTAssertEqual(objects.replyHeaders.first?.id, first.uniqueIdentifier)
        XCTAssertEqual(objects.replyHeaders.first?.header, replyHeader)
    }

    func testAFilePickedInAGroupWithTheReplyBarOpenAnswersTheMessage() throws {
        let (screen, groups, presenter) = try groupScreen()
        let file = try pickedFile(named: "plan.txt")

        screen.documentPicker(documentPicker(), didPickDocumentsAt: [file])
        // KHANDAQ (task 24, D2): its Send comes once the pace of the group is read (AirLongSend.weigh); the reply bar
        // stays open meanwhile, and the reply is taken on Send.
        wait(until: "the file's Send is up") {
            presenter.presentedViewController is UIAlertController
        }
        XCTAssertEqual(groups.sentFilePaths, [], "the file left before Send")
        try tap(String(localized: "air_compose_send"), on: try XCTUnwrap(presenter.presentedViewController as? UIAlertController))

        XCTAssertEqual(groups.sentFilePaths, [file.path])
        XCTAssertEqual(groups.sentFileReplyHeaders, [replyHeader])
        XCTAssertEqual(taken, 1)
    }

    func testOnlyTheFirstItemOfAGroupSendAnswersTheMessage() throws {
        let (screen, groups, _) = try groupScreen()
        let photo = try photoImage()

        screen.sendConfirmedPreviewItems([.image(photo, fileName: nil), .image(photo, fileName: nil)], caption: "")
        wait(until: "both photos went") {
            groups.sentFileReplyHeaders.count == 2
        }

        XCTAssertEqual(groups.sentFileReplyHeaders, [replyHeader, nil])
        XCTAssertEqual(taken, 1)
    }

    /// KHANDAQ (02.12.2026, MED-13): "Send again" on a cancelled group file sends that same entry again, with its id and
    /// the reply it went as (review of PR #283), and no new file: a new row and msg_id went without the quote, and left
    /// a member with a part of the old file next to a whole new one.
    func testSendAgainOnACancelledGroupFileSendsItsOwnEntryAgain() throws {
        let groups = OCTSubmanagerGroupsMock()
        kept.append(groups)
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()

        ChatGroupController.sendFileAgain(message, groups: groups)

        XCTAssertEqual(groups.sentAgainMessages.count, 1)
        XCTAssertTrue(groups.sentAgainMessages.first === message, "another entry went again")
        XCTAssertEqual(groups.sentFilePaths, [], "the file went as a new one")
    }

    /// The send button saves the edit and sends no new message; the chat's draft is the one the field had before.
    func testWhileAMessageIsEditedSendSavesItAndTheDraftStays() throws {
        let (screen, _, chat, _, objects) = try chatScreen()
        let input = try XCTUnwrap(kept.compactMap { $0 as? ChatInputView }.first)
        let replyController = ChatReplyController()
        let host = UIView(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
        host.addSubview(input)
        replyController.install(in: host, above: input, theme: try defaultTheme())
        var saved: [String] = []
        let message = try storedText("See you at six")
        let editor = ChatMessageEditor(inputView: input, replyController: replyController, theme: try defaultTheme(),
                                       message: { $0 == message.uniqueIdentifier ? message : nil },
                                       rules: .direct,
                                       save: { _, text in saved.append(text) })
        kept += [replyController, host, editor]
        screen.messageEditor = editor
        input.text = "A draft"

        editor.begin(message, parts: MessageReplyHelper.editableParts("See you at six"), isSaved: false)
        screen.endUserInteraction()
        XCTAssertEqual(objects.enteredTexts.last ?? nil, "A draft", "the words of the edit became the draft")

        input.text = "See you at seven"
        screen.chatInputViewSendButtonPressed(input)

        XCTAssertEqual(saved, ["See you at seven"])
        XCTAssertNil(chat.lastMessage, "the edit went as a new message")
        XCTAssertEqual(input.text, "A draft")
    }

    // MARK: - Helpers

    private func chatScreen() throws -> (ChatInputViewManager, OCTSubmanagerFilesMock, OCTChat, UIViewController, SavedFilesObjects) {
        let (chat, realm) = try profileWithChat()
        let theme = try defaultTheme()
        let input = ChatInputView(theme: theme)
        input.useAirStyle()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let objects = SavedFilesObjects(realm: realm)
        let presenter = self.presenter()
        let screen = ChatInputViewManager(inputView: input,
                                          theme: theme,
                                          chat: chat,
                                          submanagerChats: chats,
                                          submanagerFiles: files,
                                          submanagerObjects: objects,
                                          presentingViewController: presenter)
        screen.fileReplyHeaderTaker = { [unowned self] in
            self.taken += 1
            return replyHeader
        }
        kept += [input, chats, files, objects, presenter]
        screens.append(screen)
        return (screen, files, chat, presenter, objects)
    }

    private func groupScreen() throws -> (ChatGroupInputViewManager, OCTSubmanagerGroupsMock, UIViewController) {
        let (chat, realm) = try profileWithChat()
        let input = ChatInputView(theme: try defaultTheme())
        input.useAirStyle()
        let groups = OCTSubmanagerGroupsMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let presenter = self.presenter()
        let screen = ChatGroupInputViewManager(inputView: input,
                                               chat: chat,
                                               submanagerGroups: groups,
                                               submanagerObjects: objects,
                                               presentingViewController: presenter)
        screen.fileReplyHeaderTaker = { [unowned self] in
            self.taken += 1
            return replyHeader
        }
        kept += [input, groups, objects, presenter]
        screens.append(screen)
        return (screen, groups, presenter)
    }

    private func profileWithChat() throws -> (OCTChat, RLMRealm) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("file-reply-send-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        realmManager.add(chat)
        kept.append(realmManager)
        return (chat, realmManager.realm)
    }

    /// A screen in a window of its own, so that what it presents is shown.
    private func presenter() -> UIViewController {
        let presenter = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = presenter
        window.isHidden = false
        self.window = window
        return presenter
    }

    private func pickedFile(named name: String) throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("picked-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let url = directory.appendingPathComponent(name)
        try Data(repeating: 0x5A, count: 1_200).write(to: url)
        return url
    }

    private func photoImage() throws -> UIImage {
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: 40, height: 30), format: format).image { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 40, height: 30))
        }
    }

    private func documentPicker() -> UIDocumentPickerViewController {
        return UIDocumentPickerViewController(documentTypes: ["public.item"], in: .import)
    }

    /// Taps the action titled `title` as a person would: UIAlertAction keeps its handler to itself.
    private func tap(_ title: String, on sheet: UIAlertController, file: StaticString = #file, line: UInt = #line) throws {
        let action = try XCTUnwrap(sheet.actions.first { $0.title == title }, "no \(title)", file: file, line: line)
        let block = try XCTUnwrap(action.value(forKey: "handler") as AnyObject?, "\(title) does nothing", file: file, line: line)
        typealias Handler = @convention(block) (UIAlertAction) -> Void
        unsafeBitCast(block, to: Handler.self)(action)
    }

    /// Lets the main loop run until `condition` holds; the photos are encoded off the main queue.
    private func wait(until what: String, timeout: TimeInterval = 15, _ condition: @escaping () -> Bool) {
        let done = expectation(description: what)
        func check() {
            if condition() {
                done.fulfill()
            }
            else {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.05, execute: check)
            }
        }
        check()
        wait(for: [done], timeout: timeout)
    }
}

/// The objects of the UI tests' mocks, with the files of Saved Messages a profile keeps and the drafts a chat is given.
private final class SavedFilesObjects: OCTSubmanagerObjectsMock {
    private(set) var stored: [OCTMessageAbstract] = []
    private(set) var replyHeaders: [(id: String, header: String)] = []
    private(set) var enteredTexts: [String?] = []

    override func addSavedFileMessage(withPath filePath: String!, fileName: String!, fileSize: OCTToxFileSize, fileUTI: String?,
                                      to chat: OCTChat!) -> OCTMessageAbstract! {
        guard let message = try? appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init() else {
            return nil
        }
        stored.append(message)
        return message
    }

    override func setReplyHeader(_ replyHeader: String!, onSavedFileMessage message: OCTMessageAbstract!) {
        replyHeaders.append((id: message.uniqueIdentifier ?? "", header: replyHeader ?? ""))
    }

    override func change(_ chat: OCTChat!, enteredText: String!) {
        enteredTexts.append(enteredText)
    }
}

/// KHANDAQ (13.12.2026, MSG-03): the demo world's group keeps a text as objcTox does, so a walk sees one wait for the
/// group, change where it waits and go with its new words once a member is back. The unit tests' mock sends nothing.
final class DemoGroupQueueTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []

    override func tearDown() {
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        kept = []
        super.tearDown()
    }

    func testATextWaitsForTheMembersChangesWhereItWaitsAndGoesWithItsNewWords() throws {
        let (groups, chat) = try demoGroup(online: [])
        let first = try send("Salam all", to: chat, through: groups)
        XCTAssertTrue(first.groupPendingSend, "the text did not wait for the group")
        XCTAssertEqual(first.messageText?.messageId, 0)
        XCTAssertEqual(first.messageText?.isDelivered, false)
        XCTAssertEqual(ChatMessageEditRules.howInGroup(of: first), .inPlace)

        XCTAssertTrue(groups.changeQueuedGroupMessage(first, toText: "Salam everyone"))
        let second = try send("Who brings the tea?", to: chat, through: groups)
        XCTAssertTrue(second.groupPendingSend, "the text did not wait behind the one ahead of it")

        groups.onlinePeers[chat.groupNumber, default: []].insert(3)
        let third = try send("I do", to: chat, through: groups)

        var ids: [OCTToxMessageId] = []
        for message in [first, second, third] {
            XCTAssertFalse(message.groupPendingSend, "\(message.messageText?.text ?? "") still waits")
            XCTAssertEqual(message.messageText?.isDelivered, true)
            ids.append(try XCTUnwrap(message.messageText).messageId)
        }
        XCTAssertFalse(ids.contains(0), "a text went without the group's id")
        XCTAssertEqual(ids, ids.sorted(), "the texts went out of their order")
        XCTAssertEqual(first.messageText?.text, "Salam everyone", "the text went with its old words")
        XCTAssertEqual(ChatMessageEditRules.howInGroup(of: first), .packet)
        XCTAssertFalse(groups.changeQueuedGroupMessage(first, toText: "Too late"), "a text that went changed where it waited")
    }

    func testWithAMemberOnlineATextGoesAtOnce() throws {
        let (groups, chat) = try demoGroup(online: [3])
        let message = try send("Salam", to: chat, through: groups)
        XCTAssertFalse(message.groupPendingSend)
        XCTAssertEqual(message.messageText?.isDelivered, true)
        XCTAssertNotEqual(message.messageText?.messageId, 0)
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, message.uniqueIdentifier)
    }

    func testTheUnitTestsMockSendsNothing() throws {
        let (groups, chat) = try demoGroup(online: [3], keepsSentTexts: false)
        var answered = false
        groups.sendMessage(to: chat, text: "Salam", type: .normal, successBlock: { _ in answered = true },
                           failureBlock: { _ in answered = true })
        XCTAssertFalse(answered)
        XCTAssertNil(chat.lastMessage, "the mock of the unit tests kept a text")
    }

    private func send(_ text: String, to chat: OCTChat, through groups: OCTSubmanagerGroupsMock) throws -> OCTMessageAbstract {
        var sent: OCTMessageAbstract?
        groups.sendMessage(to: chat, text: text, type: .normal, successBlock: { sent = $0 }, failureBlock: { error in
            XCTFail("the group refused \(text): \(String(describing: error))")
        })
        return try XCTUnwrap(sent, "the group kept no text")
    }

    /// The group you founded in the demo world, with these members online besides you.
    private func demoGroup(online: Set<Int32>, keepsSentTexts: Bool = true) throws -> (OCTSubmanagerGroupsMock, OCTChat) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("demo-group-queue-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = OCTManagerMock.demoFounderGroupNumber
        chat.groupName = "Hiking club"
        realmManager.add(chat)
        kept.append(realmManager)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realmManager.realm
        groups.keepsSentTexts = keepsSentTexts
        groups.onlinePeers[chat.groupNumber] = online.union([Int32(OCTSubmanagerGroupsMock.selfPeerId)])
        return (groups, chat)
    }
}

/**
 KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): a row of the caption of a file of ours that waits for the first
 BEGIN of its file changes in place only within the room of that BEGIN's fields, with the words of its other rows, as
 objcTox weighs it (OCTSubmanagerGroups ownCaptionRow(_:editHasNoRoomWithText:)), the first row and those after it: past
 that room the field keeps the words and says why, as for a caption longer than one message. Where no room is weighed,
 an edit goes as before. The group's screen weighs it as objcTox answers, nothing with the switch off.
 */
final class CaptionRoomEditTests: XCTestCase {
    private var host: UIView!
    private var input: ChatInputView!
    private var replyController: ChatReplyController!
    private var editor: ChatMessageEditor!
    private var messages: [String: OCTMessageAbstract] = [:]
    private var saved: [String] = []
    private var refusals: [String] = []
    private var changedInPlace: [String] = []
    /// What the room was weighed for, the row and its whole new text, and whether it has none.
    private var weighed: [(id: String, text: String)] = []
    private var noRoom = true
    /// The profile and the group's screen with what it holds weakly, let go in this order.
    private var kept: [AnyObject] = []
    private var directories: [URL] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        let theme = try defaultTheme()
        host = UIView(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
        input = ChatInputView(theme: theme)
        input.useAirStyle()
        host.addSubview(input)
        input.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            input.leadingAnchor.constraint(equalTo: host.leadingAnchor),
            input.trailingAnchor.constraint(equalTo: host.trailingAnchor),
            input.bottomAnchor.constraint(equalTo: host.bottomAnchor),
        ])
        replyController = ChatReplyController()
        replyController.install(in: host, above: input, theme: theme)
        editor = makeEditor(rules: .group, theme: theme)
        host.layoutIfNeeded()
    }

    override func tearDown() {
        editor = nil
        replyController = nil
        input = nil
        host = nil
        messages = [:]
        saved = []
        refusals = []
        changedInPlace = []
        weighed = []
        noRoom = true
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    /// A row of the caption whose new words leave it no room is refused as too long, the first row and one after it:
    /// the field keeps the words, nothing changes in place, and the room was weighed for that row with the block of the
    /// members it mentions kept before the words.
    func testARowWhoseWordsLeaveTheCaptionNoRoomIsRefusedAsTooLong() throws {
        let sailor = GroupMentionHelper.MentionEntry(pubkey: String(repeating: "A1", count: 32), handle: "sailor")
        let block = GroupMentionHelper.block(for: [sailor])
        for first in [true, false] {
            let row = try begin(block + "The sea this morning, @sailor", isCaption: first)
            input.text = "The sea this morning, @sailor!"
            XCTAssertEqual(editor.submit(), .tooLong, "a row with no room changed in place (first row: \(first))")
            XCTAssertTrue(editor.isEditing)
            XCTAssertEqual(input.text, "The sea this morning, @sailor!", "the words of the edit were lost")
            XCTAssertEqual(refusals.last, String(localized: "chat_edit_too_long"))
            XCTAssertEqual(weighed.last?.id, row.uniqueIdentifier)
            XCTAssertEqual(weighed.last?.text, block + "The sea this morning, @sailor!")
            editor.cancel()
        }
        XCTAssertEqual(refusals.count, 2)
        XCTAssertTrue(changedInPlace.isEmpty, "a row with no room changed in place")
    }

    /// Where the caption keeps its room, or no room is weighed, the edit goes as before: it changes in place. A caption
    /// longer than one message is refused by that limit, its room never weighed; an edit that goes as its packet, and a
    /// change in place in a chat with a person, weigh none though it would have none.
    func testWhereTheCaptionKeepsItsRoomOrNoneIsWeighedTheEditGoesAsBefore() throws {
        noRoom = false
        try begin("The sea this morning", isCaption: true)
        input.text = "The sea at dawn"
        XCTAssertEqual(editor.submit(), .changingInPlace)
        editor.captionHasNoRoom = nil
        try begin("The sea this morning", isCaption: false)
        input.text = "The sea at noon"
        XCTAssertEqual(editor.submit(), .changingInPlace, "an edit with no room weighed was refused")
        XCTAssertEqual(changedInPlace, ["The sea at dawn", "The sea at noon"])

        noRoom = true
        editor = makeEditor(rules: .group, theme: try defaultTheme())
        let long = try begin("The sea this morning", isCaption: true)
        input.text = String(repeating: "a", count: AirComposeLimit.bytes + 1)
        XCTAssertEqual(editor.submit(), .tooLong)
        XCTAssertEqual(refusals, [String(localized: "chat_edit_too_long")])
        editor.cancel()
        let packet = try begin("The sea this morning", isCaption: true, messageId: 7, waitsForGroup: false)
        input.text = "The sea at dusk"
        XCTAssertEqual(editor.submit(), .saved)
        XCTAssertEqual(saved, ["The sea at dusk"])

        editor = makeEditor(rules: .direct, theme: try defaultTheme())
        let person = try begin("See you at six", isCaption: false, messageId: -1, waitsForGroup: false)
        input.text = "See you at seven"
        XCTAssertEqual(editor.submit(), .changingInPlace)
        XCTAssertEqual(changedInPlace.last, "See you at seven")
        let never: Set<String> = Set([long, packet, person].map { $0.uniqueIdentifier })
        XCTAssertTrue(weighed.filter { never.contains($0.id) }.isEmpty, "a room was weighed where an edit weighs none")
    }

    /// The group's screen weighs the room of an edit as the groups submanager answers it, for the row and the words
    /// asked: no room with the switch on where objcTox finds none, room with the switch off.
    func testTheGroupsScreenWeighsTheRoomOfAnEditAsObjcToxAnswersIt() throws {
        let (screen, groups) = try groupScreen()
        let weigh = try XCTUnwrap(screen.messageEditor.captionHasNoRoom, "the group's screen weighs no room")
        let row = try storedText("The sea this morning", messageId: 0, delivered: false, waitsForGroup: true)
        var asked: [(id: String, text: String)] = []
        groups.ownCaptionEditHasNoRoom = { message, text in
            asked.append((message.uniqueIdentifier, text))
            return true
        }
        XCTAssertFalse(weigh(row, "The sea this morning!"), "with the switch off")
        groups.groupCaptionFieldsSend = true
        XCTAssertTrue(weigh(row, "The sea this morning!"))
        XCTAssertEqual(asked.map { $0.id }, [row.uniqueIdentifier])
        XCTAssertEqual(asked.map { $0.text }, ["The sea this morning!"])
    }

    /// With the switch off the group's screen changes a row of a caption that waits in place as before, where objcTox
    /// would find the caption no room: its whole new text, the block of the members it mentions and its words, goes to
    /// the queue of the group byte for byte, the row takes it, and no room is asked.
    func testWithTheSwitchOffTheGroupsScreenChangesTheRowInPlaceAsBefore() throws {
        let (screen, groups) = try groupScreen()
        var asked = 0
        groups.ownCaptionEditHasNoRoom = { _, _ in
            asked += 1
            return true
        }
        let sailor = GroupMentionHelper.MentionEntry(pubkey: String(repeating: "A1", count: 32), handle: "sailor")
        let block = GroupMentionHelper.block(for: [sailor])
        let old = block + "The sea this morning, @sailor"
        let row = try storedText(old, messageId: 0, delivered: false, waitsForGroup: true)
        row.isCaption = true
        let realm = try XCTUnwrap(groups.realm)
        realm.beginWriteTransaction()
        realm.add(row)
        try realm.commitWriteTransaction()

        let editor = try XCTUnwrap(screen.messageEditor)
        editor.begin(row, parts: GroupMentionHelper.editableParts(old), isSaved: false, isCaption: true)
        screen.chatInputView.text = "The sea this morning, @sailor!"
        XCTAssertEqual(editor.submit(), .changingInPlace, "the edit was refused with the switch off")
        XCTAssertEqual(groups.changedQueuedMessages.map { $0.messageId }, [row.uniqueIdentifier])
        XCTAssertEqual(groups.changedQueuedMessages.map { $0.text }, [block + "The sea this morning, @sailor!"])
        XCTAssertEqual(row.messageText?.text, block + "The sea this morning, @sailor!")
        XCTAssertFalse(editor.isEditing)
        XCTAssertEqual(asked, 0, "a room was asked with the switch off")
    }

    // MARK: - Helpers

    /// A text of ours in the editor's field: one that waits for its group by default, the row of a caption with
    /// `isCaption` (the first row of one; a row after it without).
    @discardableResult
    private func begin(_ text: String,
                       isCaption: Bool,
                       messageId: OCTToxMessageId = 0,
                       waitsForGroup: Bool = true) throws -> OCTMessageAbstract {
        let message = try storedText(text, messageId: messageId, delivered: messageId != -1 && !waitsForGroup,
                                     waitsForGroup: waitsForGroup)
        message.isCaption = isCaption
        messages[message.uniqueIdentifier] = message
        editor.begin(message, parts: GroupMentionHelper.editableParts(text), isSaved: false, isCaption: isCaption)
        return message
    }

    private func makeEditor(rules: ChatMessageEditor.Rules, theme: Theme) -> ChatMessageEditor {
        let editor = ChatMessageEditor(inputView: input,
                                       replyController: replyController,
                                       theme: theme,
                                       message: { [unowned self] id in self.messages[id] },
                                       rules: rules,
                                       inPlace: { [unowned self] _, text, done in
                                           self.changedInPlace.append(text)
                                           done(true)
                                       },
                                       save: { [unowned self] _, text in self.saved.append(text) })
        editor.onRefused = { [unowned self] notice in
            self.refusals.append(notice)
        }
        editor.captionHasNoRoom = { [unowned self] message, text in
            self.weighed.append((message.uniqueIdentifier, text))
            return self.noRoom
        }
        return editor
    }

    /// The group's screen over a group of a profile of the test's own, in a navigation stack that is in no window, its
    /// submanagers mocks, as the group screen tests open it (GroupPrivateReplyTests).
    private func groupScreen() throws -> (ChatGroupController, OCTSubmanagerGroupsMock) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("caption-room-edit-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 12
        chat.groupName = "Book club"
        realmManager.add(chat)
        kept.append(realmManager)
        let realm: RLMRealm = realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuietCaptionRoomGroup()
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: chat,
                                         submanagerGroups: groups,
                                         submanagerObjects: objects,
                                         submanagerFriends: friends,
                                         submanagerChats: chats,
                                         submanagerUser: user,
                                         delegate: delegate)
        let navigation = UINavigationController(rootViewController: screen)
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        // The stack first, so it goes before the submanagers its screens hold weakly.
        kept += [navigation, groups, objects, friends, chats, user, delegate]
        return (screen, groups)
    }
}

/// The group screen's delegate in a test: nothing to open.
private final class QuietCaptionRoomGroup: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
