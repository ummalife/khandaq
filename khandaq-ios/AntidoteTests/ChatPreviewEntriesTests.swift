// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 The preview of a chat on a long press in the list (inbox #24, 27.11). A group's preview showed its messages as the
 talk of two, in bubbles without the names of their authors, and letters in a circle instead of the logo of Khandaq
 Community. It now writes the author over the first entry of another member's run and shows their tile beside its
 last, as the conversation does, and it has the tile of the chat's row.
 */
final class ChatPreviewEntriesTests: XCTestCase {
    private let time: TimeInterval = 1_764_000_000

    func testAGroupsPreviewNamesTheAuthorOfEveryRunAndShowsTheirTileAtItsEnd() throws {
        let chat = try group()
        let messages = [
            try entry("Peace be upon you", peerId: 3, name: "Amina", at: 0),
            try entry("Testing the app", peerId: 3, name: "Amina", at: 10),
            try entry("Deleting", at: 20),
            try entry("1", peerId: 5, name: "Bilal", at: 30),
            try entry("1", peerId: 3, name: "Amina", at: 40),
        ]

        let entries = ChatPreviewController.entries(of: messages, in: chat, groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.map { $0.side }, [.incoming, .incoming, .outgoing, .incoming, .incoming])
        XCTAssertEqual(entries.map { $0.author }, ["Amina", nil, nil, "Bilal", "Amina"])
        XCTAssertEqual(entries.map { $0.showsTile }, [false, true, false, true, true])
        XCTAssertEqual(entries.map { $0.text }, ["Peace be upon you", "Testing the app", "Deleting", "1", "1"])

        let amina = AirTone.index(for: "Amina")
        XCTAssertEqual(entries[0].tile, .person(initials: AirInitials.from("Amina"), tone: amina))
        XCTAssertEqual(entries[1].tile, entries[0].tile, "an entry of a run keeps the column of its tile")
        XCTAssertEqual(entries[0].authorColor, AirTone.color(at: amina))
        XCTAssertNil(entries[2].tile, "your own entries have no tile")
        XCTAssertEqual(entries.map { $0.runPlace }, [AirBubbleRunPlace(joinsAbove: false, joinsBelow: true),
                                                     AirBubbleRunPlace(joinsAbove: true, joinsBelow: false), .alone, .alone, .alone])
        XCTAssertEqual(entries.map { $0.fill }, [.other, .other, .own, .other, .other])
        XCTAssertEqual(entries[3].tile, .person(initials: AirInitials.from("Bilal"), tone: AirTone.index(for: "Bilal")))
    }

    /// Five minutes apart the name stands again, as in the conversation (AirTranscript.runGap).
    func testALongPauseStartsANewRun() throws {
        let messages = [
            try entry("first", peerId: 3, name: "Amina", at: 0),
            try entry("later", peerId: 3, name: "Amina", at: AirTranscript.runGap + 1),
        ]

        let entries = ChatPreviewController.entries(of: messages, in: try group(), groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.map { $0.author }, ["Amina", "Amina"])
        XCTAssertEqual(entries.map { $0.showsTile }, [true, true])
    }

    func testANoticeOfTheGroupStandsInTheMiddleWithoutAnAuthor() throws {
        let notice = try entry("Bilal joined the group", peerId: 5, name: "Bilal", at: 0)
        notice.groupSystemMessage = true

        let entries = ChatPreviewController.entries(of: [notice], in: try group(), groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.map { $0.side }, [.notice])
        XCTAssertNil(entries[0].author)
        XCTAssertNil(entries[0].tile)
    }

    /// An author nobody confirmed is said so, with the plain tile, as in the conversation.
    func testAnAuthorNobodyConfirmedIsNotNamed() throws {
        let relayed = try entry("spam", peerId: 0, name: "Amina", at: 0)
        relayed.groupHistorySync = true

        let entries = ChatPreviewController.entries(of: [relayed], in: try group(), groups: UnattributingGroups())

        XCTAssertEqual(entries[0].author, String(localized: "air_group_author_unconfirmed"))
        XCTAssertEqual(entries[0].tile, .unconfirmed)
    }

    /// KHANDAQ (02.12.2026, inbox #113): the header of a forward from the history of an author nobody confirmed names
    /// whom it names in words, as that of any other entry, whoever's message it is (tools/forwards); it named nobody
    /// (review of inbox #65). KHANDAQ (10.12.2026, PARITY MSG-19): drawn as the conversation draws it, in the words of
    /// this device, "(null)" of an old client as nobody; the preview showed every header as it came.
    func testTheHeaderOfAForwardInAGroupIsDrawnAsTheConversationDrawsIt() throws {
        let header = MessageReplyHelper.forwardMark + "Forwarded from Bilal"
        let relayed = try entry(header + "\nThe meeting moved", peerId: 0, name: "Amina", at: 0)
        relayed.groupHistorySync = true
        let theirs = try entry(header + "\nSee you there", peerId: 3, name: "Amina", at: 10)
        let ours = try entry(header + "\nNoted", at: 20)
        let legacy = try entry(MessageReplyHelper.forwardMark + "Forwarded from (null)\nOld", peerId: 3, name: "Amina", at: 30)
        let android = try entry(MessageReplyHelper.forwardMark + "Bilal \u{00B7} Lessons\nAt nine", peerId: 3, name: "Amina", at: 40)

        let entries = ChatPreviewController.entries(of: [relayed, theirs, ours, legacy, android], in: try group(),
                                                    groups: UnattributingGroups())

        let bilal = Self.line(naming: "Bilal")
        XCTAssertEqual(entries[0].text, bilal + "\nThe meeting moved", "an entry nobody confirmed")
        XCTAssertEqual(entries[1].text, bilal + "\nSee you there", "an entry of the feed")
        XCTAssertEqual(entries[2].text, bilal + "\nNoted", "an entry of yours")
        XCTAssertEqual(entries[3].text, MessageReplyHelper.forwardMark + String(localized: "chat_forwarded_noname") + "\nOld")
        XCTAssertEqual(entries[4].text, bilal + ForwardHeaders.dot + NameDisplay.isolate("Lessons") + "\nAt nine",
                       "Android's header, with its group")
        // The conversation's own rule, entry by entry.
        let groups = UnattributingGroups()
        let chat = try group()
        for (index, message) in [relayed, theirs, ours, legacy, android].enumerated() {
            let body = try XCTUnwrap(message.messageText?.text)
            XCTAssertEqual(entries[index].text, ChatGroupController.shownForward(body, of: message, in: chat, groups: groups),
                           "entry \(index)")
        }
    }

    /// KHANDAQ (10.12.2026, PARITY MSG-19): in a chat with one person a forward's line is drawn as the conversation
    /// draws it: Android's header with the name alone says "Forwarded from" in the words of this device, and the word an
    /// older version of ours wrote over a message of its own says our word for us; the preview showed both as they came.
    func testTheHeaderOfAForwardWithAPersonIsDrawnAsTheConversationDrawsIt() throws {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        let android = try entry(MessageReplyHelper.forwardMark + "Bilal\nSalam", at: 0)
        android.senderUniqueIdentifier = "friend"
        let ours = try entry(MessageReplyHelper.forwardMark + "You\nSee you after Asr", at: 10)
        let plain = try entry("Fine", at: 20)

        let entries = ChatPreviewController.entries(of: [android, ours, plain], in: chat, groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.map { $0.text }, [Self.line(naming: "Bilal") + "\nSalam",
                                                 Self.line(naming: String(localized: "chat_reply_self_name")) + "\nSee you after Asr",
                                                 "Fine"])
        XCTAssertEqual(entries.map { $0.side }, [.incoming, .outgoing, .outgoing])
        XCTAssertEqual(MessageReplyHelper.forwardedParts(entries[0].text).line,
                       String(localized: "chat_forwarded_from_format", NameDisplay.isolate("Bilal") as NSString),
                       "the bubble shows the line in a row of its own")
    }

    /// KHANDAQ (10.12.2026, PARITY MSG-19): every row of Saved Messages is ours, but one kept under a line that names
    /// somebody else stands as theirs, as in the conversation (ForwardHeaders.rowSide, AirRowSideTests): at the start
    /// edge, in their fill, in a run of its own; a forward of ours under the word an older version wrote for us stands
    /// as ours with no line, and a note too, one run. The preview put every row of Saved Messages on our side.
    func testARowOfSavedMessagesStandsOnTheSideOfWhomItsLineNames() throws {
        let saved = try appClass("OCTChat", as: OCTChat.Type.self).init()
        saved.isSavedMessages = true
        let theirs = try entry(MessageReplyHelper.forwardMark + "Forwarded from Amina\nWa alaykum salam", at: 0)
        let ours = try entry(MessageReplyHelper.forwardMark + "You\nSee you after Asr", at: 10)
        let note = try entry("Buy dates", at: 20)

        let entries = ChatPreviewController.entries(of: [theirs, ours, note], in: saved, groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.map { $0.side }, [.incoming, .outgoing, .outgoing])
        XCTAssertEqual(entries.map { $0.fill }, [.other, .own, .own])
        XCTAssertEqual(entries.map { $0.text }, [Self.line(naming: "Amina") + "\nWa alaykum salam", "See you after Asr",
                                                 "Buy dates"])
        XCTAssertEqual(entries.map { $0.runPlace }, [.alone, AirBubbleRunPlace(joinsAbove: false, joinsBelow: true),
                                                     AirBubbleRunPlace(joinsAbove: true, joinsBelow: false)])
        XCTAssertEqual(entries.map { $0.author }, [nil, nil, nil], "no name over a row of Saved Messages")
        XCTAssertEqual(entries.map { $0.tile }, [nil, nil, nil])
        for (index, message) in [theirs, ours, note].enumerated() {
            XCTAssertEqual(entries[index].bubbleSide, ChatPrivateController.rowSide(of: message, inSavedMessages: true),
                           "the side of the conversation, row \(index)")
        }
    }

    /// KHANDAQ (17.12.2026, "shown" of tools/forwards): the preview of Saved Messages draws their runs as the
    /// conversation does: what they keep of one person in one run, of another in one of their own, our note apart.
    func testThePreviewOfSavedMessagesKeepsTheForwardsOfTwoPeopleInTwoRuns() throws {
        let saved = try appClass("OCTChat", as: OCTChat.Type.self).init()
        saved.isSavedMessages = true
        let messages = [
            try entry(MessageReplyHelper.forwardMark + "Forwarded from Amina\nWa alaykum salam", at: 0),
            try entry(MessageReplyHelper.forwardMark + "Amina\nIs the lesson at nine?", at: 10),
            try entry(MessageReplyHelper.forwardMark + "Forwarded from Bilal\nSalam", at: 20),
            try entry("Buy dates", at: 30),
        ]

        let entries = ChatPreviewController.entries(of: messages, in: saved, groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.map { $0.side }, [.incoming, .incoming, .incoming, .outgoing])
        XCTAssertEqual(entries.map { $0.runPlace }, [AirBubbleRunPlace(joinsAbove: false, joinsBelow: true),
                                                     AirBubbleRunPlace(joinsAbove: true, joinsBelow: false),
                                                     .alone, .alone])
    }

    /// The forwarded line of this device naming `name`: the mark, "Forwarded from" and the name isolated.
    private static func line(naming name: String) -> String {
        return MessageReplyHelper.forwardMark
            + String(localized: "chat_forwarded_from_format", NameDisplay.isolate(name) as NSString)
    }

    /// KHANDAQ (owner, 28.11.2026): a row the history brought without a signature over it (every row from the desktop)
    /// has its author's name and tile, as any other row of that member.
    func testARowTheHistoryBroughtWithoutASignatureHasItsAuthorsTile() throws {
        let synced = try entry("From the desktop", peerId: 3, name: "Amina", at: 0)
        synced.groupHistorySync = true

        let entries = ChatPreviewController.entries(of: [synced], in: try group(), groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries[0].author, "Amina")
        XCTAssertEqual(entries[0].tile, .person(initials: AirInitials.from("Amina"), tone: AirTone.index(for: "Amina")))
    }

    func testAPrivateChatsPreviewHasNoAuthorsAndNoTiles() throws {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        let theirs = try entry("Hi", at: 0)
        theirs.senderUniqueIdentifier = "friend"
        let messages = [theirs, try entry("Hello", at: 10)]

        let entries = ChatPreviewController.entries(of: messages, in: chat, groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.map { $0.side }, [.incoming, .outgoing])
        XCTAssertEqual(entries.map { $0.author }, [nil, nil])
        XCTAssertEqual(entries.map { $0.tile }, [nil, nil])
        XCTAssertEqual(entries.map { $0.runPlace }, [.alone, .alone])
        XCTAssertEqual(entries.map { $0.fill }, [.other, .own])
    }

    /// The messages of one side join in one run in a chat with one person too (bubbles, 01.12).
    func testAPrivateChatsPreviewJoinsTheMessagesOfOneSide() throws {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        let messages = [try entry("One", at: 0), try entry("Two", at: 10), try entry("Three", at: 20),
                        try entry("Later", at: 20 + AirTranscript.runGap)]

        let entries = ChatPreviewController.entries(of: messages, in: chat, groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.map { $0.runPlace }, [AirBubbleRunPlace(joinsAbove: false, joinsBelow: true),
                                                     AirBubbleRunPlace(joinsAbove: true, joinsBelow: true),
                                                     AirBubbleRunPlace(joinsAbove: true, joinsBelow: false), .alone])
    }

    /// A private message in a group's feed keeps its own fill on either side and stands as a run of one.
    func testAPrivateMessageOfAGroupStandsAloneOnItsOwnFill() throws {
        let theirs = try entry("Between us", peerId: 3, name: "Amina", at: 10)
        theirs.groupPrivateMessage = true
        let ours = try entry("Noted", at: 30)
        ours.groupPrivateMessage = true
        let messages = [try entry("Hello", peerId: 3, name: "Amina", at: 0), theirs,
                        try entry("Everyone here?", peerId: 3, name: "Amina", at: 20), ours, try entry("Yes", at: 40)]

        let entries = ChatPreviewController.entries(of: messages, in: try group(), groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.map { $0.isPrivate }, [false, true, false, true, false])
        XCTAssertEqual(entries.map { $0.fill }, [.other, .privateMessage, .other, .privateMessage, .own])
        XCTAssertEqual(entries.map { $0.runPlace }, [.alone, .alone, .alone, .alone, .alone])
    }

    /// The header has the tile of the chat's row: the logo for Khandaq Community, not letters in a circle.
    func testThePreviewHasTheTileOfTheRow() throws {
        let community = try group()
        community.groupChatIdHex = KhandaqCommunity.chatIdHex
        XCTAssertEqual(ChatListContent.tileStyle(for: community, title: KhandaqCommunity.displayName), .community)

        let club = try group()
        XCTAssertEqual(ChatListContent.tileStyle(for: club, title: "Book club"),
                       .group(initials: AirInitials.from("Book club"), tone: AirTone.index(for: club.uniqueIdentifier)))

        let saved = try appClass("OCTChat", as: OCTChat.Type.self).init()
        saved.isSavedMessages = true
        XCTAssertEqual(ChatListContent.tileStyle(for: saved, title: "Saved Messages"), .saved)
    }

    // MARK: Quotes, photos, videos and places (inbox #28, 28.11)

    /// A reply quotes the message it answers by the name and the words the conversation quotes it with, and says its
    /// own words without the header the wire carries them under.
    func testAReplyQuotesTheMessageItAnswers() throws {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        let reply = try entry(MessageReplyHelper.encode(quote(of: "Amina", saying: "Are we still on for Thursday?"),
                                                        bodyText: "Yes, after maghrib"),
                              at: 10)

        let entries = ChatPreviewController.entries(of: [reply], in: chat, groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.first?.text, "Yes, after maghrib")
        XCTAssertEqual(entries.first?.reply?.senderName, "Amina")
        XCTAssertEqual(entries.first?.reply?.previewText, "Are we still on for Thursday?")
        XCTAssertNil(entries.first?.media)
    }

    /// A quote of a message deleted here says so in the preview as in the conversation: the preview marks every reply
    /// as the conversation marks it, and a member's reply in a group too.
    func testAQuoteOfADeletedMessageIsMarkedAsInTheConversation() throws {
        let reply = try entry(MessageReplyHelper.encode(quote(of: "Amina", saying: "Gone"), bodyText: "What was it?"),
                              peerId: 3, name: "Bilal", at: 10)
        var marked = [OCTMessageAbstract]()

        let entries = ChatPreviewController.entries(of: [reply], in: try group(), groups: OCTSubmanagerGroupsMock()) { meta, message in
            marked.append(message)
            var deleted = meta
            deleted?.targetDeleted = true
            return deleted
        }

        XCTAssertEqual(marked.count, 1)
        XCTAssertTrue(marked.first === reply)
        XCTAssertEqual(entries.first?.reply?.targetDeleted, true)
        XCTAssertEqual(entries.first?.author, "Bilal")
    }

    /// A photo and a video are shown as the conversation shows them, not by the name of their file; the photo keeps
    /// its shape, and a video whose frame nobody read yet keeps the conversation's 4:3.
    func testAPhotoAndAVideoAreShownAsInTheConversation() throws {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        let photoPath = try writePhoto(width: 40, height: 30)
        let videoPath = try writeFile(named: "clip.mov")
        let messages = [
            try fileEntry("Photo_20261101_090000.jpg", path: photoPath, at: 10),
            try fileEntry("C0FFEE00-0000-4000-8000-000000000028.mov", path: videoPath, at: 20),
        ]

        let entries = ChatPreviewController.entries(of: messages, in: chat, groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.map { $0.media }, [.photo(path: photoPath, pixelSize: CGSize(width: 40, height: 30)),
                                                  .video(path: videoPath, pixelSize: nil)])
        XCTAssertEqual(entries.map { $0.text }, ["", ""])
        XCTAssertEqual(entries.map { $0.side }, [.outgoing, .outgoing])
    }

    /// A file that is no photo or video, a voice note among them (an .m4a is an MPEG-4 to the system), a photo still
    /// arriving and a photo gone from the device keep their names, as in the conversation.
    func testOtherFilesAndPhotosNotHereKeepTheirNames() throws {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        let voicePath = try writeFile(named: "voice.m4a")
        let documentPath = try writeFile(named: "notes.pdf")
        let photoPath = try writePhoto(width: 40, height: 30)
        let gonePath = (photoPath as NSString).deletingLastPathComponent + "/gone.jpg"
        let messages = [
            try fileEntry("voice-1764000000.m4a", path: voicePath, at: 10),
            try fileEntry("notes.pdf", path: documentPath, at: 20),
            try fileEntry("IMG_0001.jpg", path: photoPath, incoming: true, ready: false, at: 30),
            try fileEntry("IMG_0002.jpg", path: gonePath, at: 40),
        ]

        let entries = ChatPreviewController.entries(of: messages, in: chat, groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.map { $0.media }, [nil, nil, nil, nil])
        // KHANDAQ (names, docs/NAMES.md §6.2, §8): a file's name after the words is isolated.
        XCTAssertEqual(entries.map { $0.text }, [String(localized: "chat_outgoing_file") + " " + NameDisplay.isolate("voice-1764000000.m4a"),
                                                 String(localized: "chat_outgoing_file") + " " + NameDisplay.isolate("notes.pdf"),
                                                 String(localized: "chat_incoming_file") + " " + NameDisplay.isolate("IMG_0001.jpg"),
                                                 String(localized: "chat_outgoing_file") + " " + NameDisplay.isolate("IMG_0002.jpg")])
    }

    /// A place is shown by its map and written by its coordinates, as the conversation writes it, not as the text it
    /// travels in ("khandaq-location:…" stood in the bubble).
    func testAPlaceIsShownByItsMapAndCoordinates() throws {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        let place = try entry(LocationMessage.payload(latitude: -22.90685, longitude: -43.17290), at: 10)

        let entries = ChatPreviewController.entries(of: [place], in: chat, groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.first?.text, "-22.90685, -43.17290")
        XCTAssertEqual(entries.first?.media, .location(latitude: -22.90685, longitude: -43.17290))
    }

    /// KHANDAQ (28.11.2026, groups-2811 SPEC item 2): a photo or a voice note sent as a reply quotes the message it
    /// answers over it, as in the conversation; a file that answers nothing quotes nothing.
    func testAFileSentAsAReplyQuotesTheMessageItAnswers() throws {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        let photo = try fileEntry("Photo_20261101_090000.jpg", path: try writePhoto(width: 40, height: 30), at: 10)
        photo.messageFile?.replyHeader = MessageReplyHelper.encode(quote(of: "Amina", saying: "Send me the gate"), bodyText: "")
        let voice = try fileEntry("voice-1764000000.m4a", path: try writeFile(named: "voice.m4a"), at: 20)
        voice.messageFile?.replyHeader = MessageReplyHelper.encode(quote(of: "Amina", saying: "Where are you?"), bodyText: "")
        let document = try fileEntry("notes.pdf", path: try writeFile(named: "notes.pdf"), at: 30)

        let entries = ChatPreviewController.entries(of: [photo, voice, document], in: chat, groups: OCTSubmanagerGroupsMock())

        XCTAssertEqual(entries.map { $0.reply?.previewText }, ["Send me the gate", "Where are you?", nil])
        XCTAssertEqual(entries.first?.reply?.senderName, "Amina")
        XCTAssertNotNil(entries.first?.media, "the photo is shown by its name")
        XCTAssertEqual(entries.dropFirst().first?.text,
                       String(localized: "chat_outgoing_file") + " " + NameDisplay.isolate("voice-1764000000.m4a"))
    }

    /// The box of a photo or a video is three quarters of its box in the conversation, the box of docs/MEDIA-BOX.md
    /// (inbox #170 and #177): 300 wide in the picture's shape held between 3:4 and 16:9, 4:3 while the shape is not
    /// known; a place's map as wide as a photo of 4:3.
    func testAPicturesBoxHasItsShape() {
        XCTAssertEqual(ChatPreviewController.mediaBox(for: CGSize(width: 4000, height: 3000)), CGSize(width: 225, height: 169))
        // Taller than 3:4: the box of 3:4.
        XCTAssertEqual(ChatPreviewController.mediaBox(for: CGSize(width: 1080, height: 1920)), CGSize(width: 225, height: 300))
        XCTAssertEqual(ChatPreviewController.mediaBox(for: nil), CGSize(width: 225, height: 169))
        XCTAssertEqual(ChatPreviewController.mapBox, CGSize(width: 225, height: 104))
    }

    // MARK: Helpers

    /// The groups of a world where no entry from the history is attributed to its author.
    private final class UnattributingGroups: OCTSubmanagerGroupsMock {
        override func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
            return false
        }
    }

    private func group() throws -> OCTChat {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupName = "Book club"
        return chat
    }

    /// A text entry outside any Realm, made from the app's class: objcTox is in the app and in this bundle. With no
    /// peer number and no sender it is yours.
    private func entry(_ text: String, peerId: Int32 = 0, name: String? = nil, at seconds: TimeInterval) throws -> OCTMessageAbstract {
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.groupSenderPeerId = peerId
        message.dateInterval = time + seconds
        let body = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        body.text = text
        body.groupPeerName = name
        message.messageText = body
        return message
    }

    private func quote(of name: String, saying words: String) -> MessageReplyHelper.ReplyMeta {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = 7
        meta.senderPubkeyTail = "A1B2C3D4"
        meta.sortTimestampMs = Int64((time + 5) * 1000)
        meta.senderName = name
        meta.previewText = words
        return meta
    }

    /// A file entry outside any Realm whose file is at `path`: ours unless `incoming`, and all here unless not `ready`.
    private func fileEntry(_ fileName: String,
                           path: String,
                           incoming: Bool = false,
                           ready: Bool = true,
                           at seconds: TimeInterval) throws -> OCTMessageAbstract {
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = time + seconds
        if incoming {
            message.senderUniqueIdentifier = "friend"
        }
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = fileName
        file.fileType = ready ? .ready : .loading
        file.internalFilePath = path
        message.messageFile = file
        return message
    }

    /// A photo of the size given, in pixels, in a file of its own that the test removes.
    private func writePhoto(width: CGFloat, height: CGFloat) throws -> String {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format).image { context in
            UIColor.gray.setFill()
            context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        }
        let data = try XCTUnwrap(UIImagePNGRepresentation(image))
        return try write(data, named: "photo.png")
    }

    private func writeFile(named name: String) throws -> String {
        return try write(Data([0x00, 0x01, 0x02, 0x03]), named: name)
    }

    private func write(_ data: Data, named name: String) throws -> String {
        let directory = URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: directory)
        }
        let url = directory.appendingPathComponent(name)
        try data.write(to: url)
        return url.path
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }
}
