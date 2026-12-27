// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 4): a reaction (0x43), a reply, a forward and a copy of a
 whole of a group take it by its first part, where the log shows it, and the quote of a reply, a forward and a copy
 say the words of the whole; a reaction or a reply that names a later part, as a client before this version may send
 one, stands on the whole. As on Android (GroupWholeReactReplyInTest):
 - a reaction of a member that names a later part stands on the first part, the newest of each member by its time,
   as one that names the first does (the groups submanager, handleIncomingGroupReactionPacket); a part whose first is
   gone stands alone;
 - those that came on its later parts before it was one stand on its first as it is bound (OCTRealmManager
   bindGroupWholeRows): of each member the newest by its time, the time with it, ours where the first holds none;
   the later parts keep none. The list of chats marks a reaction to a message of ours alone, and objcTox binds no
   whole of ours, so no mark moves;
 - ours on a whole names its first part;
 - Reply names the first part and quotes the words of the whole, by any of its parts (ChatGroupController
   startReply);
 - a reply of a client before this version that names a later part goes to the whole, as the log looks for the
   message of a reply among the rows it shows (ReplyTargetMatcher, ChatGroupController.makeMessagesResults);
 - Forward (MessageForwarder.forwardedText), Copy of the menu (ChatMessageCopy) and Copy of the rows chosen
   (ChatSelectCopy) take the words of the whole, by any of its parts;
 - GroupWholeShown.whole(of:) is the first part of a whole for any of its parts, else the message itself.
 The reactions go through the groups submanager of objcTox over a profile of the test's own (GroupTestBed), with a
 stand-in for Tox that names the members (MembersTox) and keeps what goes to the group; the rest reads the rows of a
 profile of the test's own (GroupWholeBed), each whole bound as objcTox binds one as its last part comes. No
 reaction of ours here wakes anybody: the manager of the submanager has no chats to send a wake with.
 */
final class GroupWholeReactReplyTests: XCTestCase {
    /// The author writes the wholes of the reactions; the first and the second member react. Their keys, upper case as
    /// toxcore gives them.
    private let authorPeer: UInt32 = 5
    private let firstPeer: UInt32 = 2
    private let secondPeer: UInt32 = 6
    private let authorKey = String(repeating: "A1", count: 32)
    private let firstKey = String(repeating: "B1", count: 32)
    private let secondKey = String(repeating: "B2", count: 32)
    /// The keys of the author and of another member as a live text keeps them, for the rows of GroupWholeBed.
    private let authorRowKey = String(repeating: "a1b2", count: 16)
    private let otherRowKey = String(repeating: "c3d4", count: 16)
    /// We among those who react to a message, as its reactions keep us (kKQGroupOwnReactionMarker).
    private let own = "-OWN-"
    private let one = "\u{1F44D}"
    private let two = "\u{2764}\u{FE0F}"
    private let three = "\u{1F525}"
    /// When the first reaction here was sent, in seconds, as a reaction carries it (Android's).
    private let reacted: UInt32 = 1_795_870_100

    private var kept: [AnyObject] = []
    private var beds: [GroupTestBed] = []
    private var wholeBeds: [GroupWholeBed] = []
    private var window: UIWindow?

    override func tearDown() {
        // The screen leaves its window before what it holds weakly goes, then the profiles.
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        kept = []
        beds.forEach { $0.remove() }
        beds = []
        wholeBeds.forEach { $0.remove() }
        wholeBeds = []
        super.tearDown()
    }

    // MARK: - A reaction

    /// A reaction of a member that names a later part of a whole, as a client before this version may send one, stands
    /// on the whole at its first part, the newest of each member by its time across the parts, as one that names the
    /// first does; the later parts hold none. A part whose first is gone stands alone.
    func testAReactionThatNamesALaterPartStandsOnTheWholeAtItsFirst() throws {
        let world = try reactWorld()
        let rows = try whole(["ab", "cd", "ef"], ids: [0x0A00_0001, 0x0A00_0002, 0x0A00_0003], in: world)

        react(on: 0x0A00_0002, emoji: one, at: reacted, from: firstPeer, in: world)
        XCTAssertEqual(emoji(of: firstKey, on: rows[0]), one,
                       "the first member's reaction naming part 2 does not stand on the whole")
        // A newer one of the first member naming part 3 is the reaction of that member to the whole now; one sent
        // before it, naming part 2 again, changes nothing.
        react(on: 0x0A00_0003, emoji: two, at: reacted + 2, from: firstPeer, in: world)
        react(on: 0x0A00_0002, emoji: three, at: reacted + 1, from: firstPeer, in: world)
        XCTAssertEqual(emoji(of: firstKey, on: rows[0]), two, "not the first member's newest")
        // One that names the first part, as this version sends one, stands there as before.
        react(on: 0x0A00_0001, emoji: one, at: reacted + 3, from: secondPeer, in: world)
        XCTAssertEqual(emoji(of: secondKey, on: rows[0]), one, "the second member's naming the first part")
        XCTAssertNil(rows[1].reactionsJSON, "part 2 holds a reaction")
        XCTAssertNil(rows[2].reactionsJSON, "part 3 holds a reaction")

        try write(in: world) {
            world.bed.realmManager.realm.delete(rows[0])
        }
        react(on: 0x0A00_0003, emoji: three, at: reacted + 4, from: secondPeer, in: world)
        XCTAssertEqual(emoji(of: secondKey, on: rows[2]), three,
                       "a reaction to a part whose first is gone went nowhere")
    }

    /// The reactions that came on the parts of a whole before it was one, each on the part it named, stand on it as it
    /// is bound: of each member the newest by its time, wherever it was, the time kept with it, so that a copy of an
    /// older one changes nothing; ours where the first holds none. The later parts keep none.
    func testTheReactionsThatCameOnItsPartsBeforeItWasOneStandOnItTheNewestOfEach() throws {
        let world = try reactWorld()
        let rows = try ["gh", "ij", "kl"].enumerated().map {
            try store($0.element, id: 0x0B00_0001 + UInt32($0.offset), in: world)
        }
        // The first member on part 1, then newer on part 2; the second on part 2, then newer on part 1; ours on part 2,
        // as we saw it.
        react(on: 0x0B00_0001, emoji: one, at: reacted, from: firstPeer, in: world)
        react(on: 0x0B00_0002, emoji: two, at: reacted + 1, from: firstPeer, in: world)
        react(on: 0x0B00_0002, emoji: one, at: reacted + 2, from: secondPeer, in: world)
        react(on: 0x0B00_0001, emoji: three, at: reacted + 3, from: secondPeer, in: world)
        world.groups.toggleReaction(onGroupMessage: rows[1], emoji: three, in: world.bed.chat)
        XCTAssertEqual(emoji(of: firstKey, on: rows[1]), two)
        XCTAssertEqual(emoji(of: own, on: rows[1]), three)

        XCTAssertTrue(bind(rows, words: "ghijkl", in: world), "the texts are not bound as a whole")

        XCTAssertEqual(emoji(of: firstKey, on: rows[0]), two, "not the first member's newest, on part 2")
        XCTAssertEqual(emoji(of: secondKey, on: rows[0]), three, "not the second member's newest, on part 1")
        XCTAssertEqual(emoji(of: own, on: rows[0]), three, "not ours, on part 2")
        XCTAssertNil(rows[1].reactionsJSON, "part 2 keeps reactions")
        XCTAssertNil(rows[2].reactionsJSON, "part 3 keeps reactions")
        // The first member's time went with it: a copy of the older one, naming the first part, changes nothing.
        react(on: 0x0B00_0001, emoji: one, at: reacted, from: firstPeer, in: world)
        XCTAssertEqual(emoji(of: firstKey, on: rows[0]), two, "a copy of an older reaction changed the whole")
    }

    /// KHANDAQ (MSG-46, design/DESIGN.md "Who reacted"): a reaction that came on a later part before the whole was one
    /// takes along, as it moves to the first, when it was given, beside the time of its newest packet: the list of who
    /// reacted shows it. Android: GroupWholeBook.oneReactions.
    func testAReactionOnALaterPartKeepsWhenItWasGivenAsTheWholeIsBound() throws {
        let world = try reactWorld()
        let rows = try ["mn", "op"].enumerated().map {
            try store($0.element, id: 0x0C00_0001 + UInt32($0.offset), in: world)
        }
        // The first member on part 2, then a newer packet of the same.
        react(on: 0x0C00_0002, emoji: one, at: reacted, from: firstPeer, in: world)
        react(on: 0x0C00_0002, emoji: one, at: reacted + 5, from: firstPeer, in: world)
        XCTAssertEqual(whoReacted(rows[1]), ["\(firstKey) \(one) \(reacted)"])

        XCTAssertTrue(bind(rows, words: "mnop", in: world), "the texts are not bound as a whole")

        XCTAssertEqual(whoReacted(rows[0]), ["\(firstKey) \(one) \(reacted)"], "when it was given did not go along")
    }

    /// KHANDAQ (MSG-46, design/DESIGN.md "Who reacted"): the reaction a member holds on the first part, held on a
    /// later part too, is no new one as the whole is bound: the member keeps the same place under its emoji, and its
    /// chip its place, given when first given; the time of the member's newest packet goes with it, so that one sent
    /// between the two changes nothing. Android: GroupWholeReactReplyInTest, the same.
    func testANewerOneOfTheSameReactionOnALaterPartMovesNobodyAndKeepsWhenItWasGiven() throws {
        let world = try reactWorld()
        let rows = try ["qr", "st", "uv"].enumerated().map {
            try store($0.element, id: 0x0D00_0001 + UInt32($0.offset), in: world)
        }
        // On part 1 the first member alone under one, then the second member and the author under two; on part 2
        // the first and the second member again with the same, later.
        react(on: 0x0D00_0001, emoji: one, at: reacted, from: firstPeer, in: world)
        react(on: 0x0D00_0001, emoji: two, at: reacted + 1, from: secondPeer, in: world)
        react(on: 0x0D00_0001, emoji: two, at: reacted + 2, from: authorPeer, in: world)
        react(on: 0x0D00_0002, emoji: one, at: reacted + 3, from: firstPeer, in: world)
        react(on: 0x0D00_0002, emoji: two, at: reacted + 4, from: secondPeer, in: world)
        let listed = ["\(firstKey) \(one) \(reacted)", "\(secondKey) \(two) \(reacted + 1)",
                      "\(authorKey) \(two) \(reacted + 2)"]
        XCTAssertEqual(whoReacted(rows[0]), listed)

        XCTAssertTrue(bind(rows, words: "qrstuv", in: world), "the texts are not bound as a whole")

        XCTAssertEqual(whoReacted(rows[0]), listed, "a member moved, or took the later time")
        // The newest of the first member went with it: a two of that member's sent between the two ones, naming the
        // first part, changes nothing.
        react(on: 0x0D00_0001, emoji: two, at: reacted + 2, from: firstPeer, in: world)
        XCTAssertEqual(whoReacted(rows[0]), listed, "an older packet changed the whole")
        XCTAssertNil(rows[1].reactionsJSON, "part 2 keeps reactions")
    }

    /// KHANDAQ (MSG-46): the same reaction given to a later part before the first: the whole has it given then, the
    /// time of the newest packet staying; so with ours, and with one kept before the time each was given was kept,
    /// which counts as given when its packet was sent, as the list of who reacted shows it.
    func testAnOlderOneOfTheSameReactionOnALaterPartGivesTheWholeItsEarlierTimeOursToo() throws {
        let world = try reactWorld()
        let rows = try ["wx", "yz", "ab"].enumerated().map {
            try store($0.element, id: 0x0E00_0001 + UInt32($0.offset), in: world)
        }
        react(on: 0x0E00_0002, emoji: one, at: reacted, from: firstPeer, in: world)
        react(on: 0x0E00_0001, emoji: one, at: reacted + 2, from: firstPeer, in: world)
        // The second member's two on part 1 as a build before the time each was given kept it: the time of its
        // packet alone.
        try keep(secondKey, under: two, sent: reacted + 1, given: nil, on: rows[0], in: world)
        react(on: 0x0E00_0002, emoji: two, at: reacted + 3, from: secondPeer, in: world)
        // Ours, three on both, picked on part 2 first.
        try keep(own, under: three, sent: nil, given: reacted + 4, on: rows[1], in: world)
        try keep(own, under: three, sent: nil, given: reacted + 5, on: rows[0], in: world)
        XCTAssertEqual(whoReacted(rows[0]), ["\(own) \(three) \(reacted + 5)", "\(firstKey) \(one) \(reacted + 2)",
                                             "\(secondKey) \(two) \(reacted + 1)"])

        XCTAssertTrue(bind(rows, words: "wxyzab", in: world), "the texts are not bound as a whole")

        XCTAssertEqual(whoReacted(rows[0]), ["\(own) \(three) \(reacted + 4)", "\(firstKey) \(one) \(reacted)",
                                             "\(secondKey) \(two) \(reacted + 1)"], "not each given when first given")
        // The newest of the second member went with it: a one of that member's sent before it, naming the first
        // part, changes nothing.
        react(on: 0x0E00_0001, emoji: one, at: reacted + 2, from: secondPeer, in: world)
        XCTAssertEqual(emoji(of: secondKey, on: rows[0]), two, "an older packet changed the whole")
    }

    /// Our reaction on a whole, from the bar over its message held down, names its first part and its author.
    func testOurReactionToAWholeNamesItsFirstPart() throws {
        let world = try reactWorld()
        let rows = try whole(["qr", "st"], ids: [0x0C00_0001, 0x0C00_0002], in: world)
        let before = world.tox.sent.count

        world.groups.toggleReaction(onGroupMessage: rows[0], emoji: one, in: world.bed.chat)

        XCTAssertEqual(emoji(of: own, on: rows[0]), one)
        XCTAssertNil(rows[1].reactionsJSON)
        XCTAssertEqual(reactionsSent(since: before, in: world), ["0C000001 \(authorKey)"])
    }

    // MARK: - A reply

    /// Reply on a whole names its first part, its time and its author, and quotes the words of the whole, by any of its
    /// parts.
    func testReplyOnAWholeNamesItsFirstPartAndQuotesItsWholeWords() throws {
        let bed = try wholeBed()
        let parts = try bed.whole(["uv", "wx", "yz"], words: "uvwxyz", at: 1, by: authorRowKey)
        let screen = try open(bed)

        for (place, part) in parts.enumerated() {
            screen.startReply(to: part)
            let reply = try XCTUnwrap(screen.replyController.pendingMeta, "no reply began on part \(place + 1)")
            XCTAssertEqual(reply.localMessageId, MessageReplyHelper.stableLocalId(parts[0].uniqueIdentifier),
                           "a reply on part \(place + 1) names another part")
            XCTAssertEqual(reply.sortTimestampMs, Int64(parts[0].shownDate().timeIntervalSince1970 * 1000),
                           "a reply on part \(place + 1) names another time")
            XCTAssertEqual(reply.previewText, "uvwxyz", "a reply on part \(place + 1) quotes other words")
            XCTAssertEqual(reply.senderPubkeyTail, MessageReplyHelper.pubkeyTail(authorRowKey))
        }
    }

    /// A reply of a client before this version that names a later part of a whole, by its time, its author and that
    /// part's words, goes to the whole, as the log looks for the message of a reply among the rows it shows.
    func testAReplyOfAClientBeforeThisVersionNamingALaterPartGoesToTheWhole() throws {
        let bed = try wholeBed()
        try bed.text("salam", at: 0, by: authorRowKey)
        let parts = try bed.whole(["ab", "cd", "ef"], words: "abcdef", at: 3, by: authorRowKey)
        try bed.text("wa alaykum", at: 9, by: otherRowKey, peer: 8)
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        kept.append(objects)
        let log = ChatGroupController.makeMessagesResults(for: bed.chat, submanagerObjects: objects,
                                                          showSystemMessages: true, hiddenKeys: [])
        var meta = MessageReplyHelper.ReplyMeta()
        // Its row id on the replier's phone names nothing here.
        meta.localMessageId = 0x7777
        meta.sortTimestampMs = Int64(parts[1].dateInterval * 1000)
        meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(authorRowKey)
        meta.previewText = "cd"

        let found = try XCTUnwrap(ReplyTargetMatcher.find(meta, in: log, authors: .group(ownTail: nil)),
                                  "the reply names no message")
        XCTAssertEqual(log[found].uniqueIdentifier, parts[0].uniqueIdentifier, "the reply does not go to the whole")
    }

    // MARK: - A forward and a copy

    /// A forward of a whole takes the words of the whole, to people and into Saved Messages, by any of its parts.
    func testAForwardOfAWholeTakesItsWholeWordsByAnyOfItsParts() throws {
        let bed = try wholeBed()
        let parts = try bed.whole(["ab", "cd", "ef"], words: "abcdef", at: 1)

        for (place, part) in parts.enumerated() {
            let source = MessageForwarder.forwardSource(of: part, ownName: "This phone", inSavedMessages: false,
                                                        isGroup: true, groupTitle: "Lessons", withholdsAuthor: false,
                                                        friend: { _ in nil })
            let toPeople = try XCTUnwrap(MessageForwarder.forwardedText(part, source: source, toSaved: false),
                                         "nothing goes to people, by part \(place + 1)")
            XCTAssertEqual(toPeople.words, "abcdef", "to people, by part \(place + 1)")
            let toSaved = try XCTUnwrap(MessageForwarder.forwardedText(part, source: source, toSaved: true),
                                        "nothing goes into Saved Messages, by part \(place + 1)")
            XCTAssertEqual(toSaved.words, "abcdef", "into Saved Messages, by part \(place + 1)")
        }
    }

    /// Copy of the menu takes the words of the whole, by any of its parts.
    func testCopyOfTheMenuTakesTheWholeWordsByAnyOfItsParts() throws {
        let bed = try wholeBed()
        let parts = try bed.whole(["ab", "cd", "ef"], words: "abcdef", at: 1)

        for (place, part) in parts.enumerated() {
            XCTAssertEqual(ChatMessageCopy.of(part, caption: nil, fileUTI: nil), .text("abcdef"),
                           "Copy of the menu, by part \(place + 1)")
        }
    }

    /// Copy of the rows chosen takes the words of the whole for a whole among them, in the order of the log.
    func testCopyOfTheRowsChosenTakesTheWholeWords() throws {
        let bed = try wholeBed()
        let parts = try bed.whole(["ab", "cd", "ef"], words: "abcdef", at: 1)
        let other = try bed.text("gh", at: 9, by: otherRowKey, peer: 8)

        // As the log keeps them, the newest first: the other member's text, then the whole at its first part.
        let chosen = [(message: other, storageIndex: 0), (message: parts[0], storageIndex: 1)]
        XCTAssertEqual(ChatSelectCopy.text(of: chosen, albums: .empty, caption: { _ in nil }), "abcdef\ngh")
    }

    // MARK: - The message a row stands in

    /// The first part of a whole for any of its parts; any other message itself, a part whose first is gone too.
    func testTheWholeOfAnyPartIsItsFirstAndAPartWhoseFirstIsGoneStandsAlone() throws {
        let bed = try wholeBed()
        let parts = try bed.whole(["ab", "cd", "ef"], words: "abcdef", at: 1)
        let other = try bed.text("gh", at: 9, by: otherRowKey, peer: 8)

        for (place, part) in parts.enumerated() {
            XCTAssertEqual(GroupWholeShown.whole(of: part).uniqueIdentifier, parts[0].uniqueIdentifier,
                           "part \(place + 1) stands in another message")
        }
        XCTAssertEqual(GroupWholeShown.whole(of: other).uniqueIdentifier, other.uniqueIdentifier)
        bed.realm.beginWriteTransaction()
        bed.realm.delete(parts[0])
        try bed.realm.commitWriteTransaction()
        XCTAssertEqual(GroupWholeShown.whole(of: parts[1]).uniqueIdentifier, parts[1].uniqueIdentifier,
                       "a part whose first is gone stands in another message")
    }

    // MARK: - The reactions

    private func reactWorld() throws -> ReactWorld {
        let bed = try GroupTestBed(peerName: "This phone")
        beds.append(bed)
        let members = MembersTox(real: bed.tox, selfKey: try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group),
                                 peers: [MembersTox.Peer(peerId: authorPeer, key: authorKey, name: "Author",
                                                         role: .user, online: true),
                                         MembersTox.Peer(peerId: firstPeer, key: firstKey, name: "First member",
                                                         role: .user, online: true),
                                         MembersTox.Peer(peerId: secondPeer, key: secondKey, name: "Second member",
                                                         role: .user, online: true)])
        let world = try ReactWorld(bed: bed, members: members)
        kept += [members, world]
        return world
    }

    /// A text of the author's as objcTox stores one that came live: the id toxcore gave it, the author's peer number
    /// and the key it froze on the row in lower case; a second after the one stored before it.
    private func store(_ words: String, id: UInt32, in world: ReactWorld) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.messageId = OCTToxMessageId(bitPattern: id)
        text.groupPeerName = "Author"
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        world.clock += 1
        message.chatUniqueIdentifier = world.bed.chat.uniqueIdentifier
        message.dateInterval = world.clock
        message.sortTimestamp = world.clock
        message.groupSenderPeerId = Int32(authorPeer)
        message.groupPrivatePeerPubkey = authorKey.lowercased()
        message.messageText = text
        world.bed.realmManager.add(message)
        return message
    }

    /// The author's texts `parts` with the ids `ids`, bound as one whole of their words.
    private func whole(_ parts: [String], ids: [UInt32], in world: ReactWorld) throws -> [OCTMessageAbstract] {
        let rows = try zip(parts, ids).map { try store($0.0, id: $0.1, in: world) }
        XCTAssertTrue(bind(rows, words: parts.joined(), in: world), "the texts are not bound as a whole")
        XCTAssertEqual(rows.map { $0.groupWholeIndex }, Array(1...rows.count))
        return rows
    }

    /// The rows bound as one whole of the author's, as objcTox binds one as its last part comes.
    private func bind(_ rows: [OCTMessageAbstract], words: String, in world: ReactWorld) -> Bool {
        return world.bed.realmManager.bindGroupWhole(rows: rows.map { $0.uniqueIdentifier ?? "" }, in: world.bed.chat,
                                                     author: authorKey, words: words, map: Data([0x6E]))
    }

    /// A 0x43 from the member of `peerId` on the author's text of `messageId`, sent at `time`, as toxcore hands it
    /// over: the anchor type 1, the id in 4 bytes and zeros to 32, the author's key, the time, the action and the
    /// emoji; nil takes it back.
    private func react(on messageId: UInt32, emoji: String?, at time: UInt32, from peerId: UInt32,
                       in world: ReactWorld) {
        let emojiBytes = Array((emoji ?? "*").utf8)
        var packet: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x43, 0x01]
        packet += bigEndian(messageId)
        packet += [UInt8](repeating: 0, count: 28)
        packet += hexBytes(authorKey)
        packet += bigEndian(time)
        packet += [emoji == nil ? 0 : 1, UInt8(emojiBytes.count)]
        packet += emojiBytes
        XCTAssertTrue(world.impl.handleIncomingGroupReactionPacket(withGroupNumber: world.bed.group, peerId: peerId,
                                                                   data: Data(packet)))
    }

    /// The emoji `actor` holds on the row now, nil for none.
    private func emoji(of actor: String, on row: OCTMessageAbstract) -> String? {
        guard let data = row.reactionsJSON?.data(using: .utf8),
              let entries = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
            return nil
        }
        return entries.first { ($0["p"] as? [String])?.contains(actor) == true }?["e"] as? String
    }

    /// KHANDAQ (MSG-46): who reacted to the row as the list shows them, each "key emoji when", in its order.
    private func whoReacted(_ row: OCTMessageAbstract) -> [String] {
        return ChatReactionsFormat.whoReacted(ChatReactionsFormat.chips(from: row.reactionsJSON),
                                              times: AirReactionTimes([row.reactionsJSON]),
                                              nowSec: Int64(reacted) + 600,
                                              isYou: { $0 == ChatReactionsFormat.ownActor }).map {
            "\($0.actor) \($0.emoji) \($0.at)"
        }
    }

    /// KHANDAQ (MSG-46): `actor` put under `emoji` on the row, after those there, with the time of their packet
    /// (`sent`) and when it was given (`given`), each nil for none, as a build kept them.
    private func keep(_ actor: String, under emoji: String, sent: UInt32?, given: UInt32?, on row: OCTMessageAbstract,
                      in world: ReactWorld) throws {
        var entries = row.reactionsJSON?.data(using: .utf8).flatMap {
            (try? JSONSerialization.jsonObject(with: $0)) as? [[String: Any]]
        } ?? []
        var times = entries.first { $0["t"] is [String: Any] } ?? ["e": "", "p": [String](), "t": [String: Any]()]
        entries.removeAll { $0["t"] is [String: Any] }
        if let index = entries.firstIndex(where: { $0["e"] as? String == emoji }) {
            entries[index]["p"] = (entries[index]["p"] as? [String] ?? []) + [actor]
        }
        else {
            entries.append(["e": emoji, "p": [actor]])
        }
        for (key, time) in [("t", sent), ("s", given)] {
            if let time = time {
                var kept = times[key] as? [String: Any] ?? [:]
                kept[actor] = time
                times[key] = kept
            }
        }
        entries.append(times)
        let json = try JSONSerialization.data(withJSONObject: entries)
        try write(in: world) {
            row.reactionsJSON = String(data: json, encoding: .utf8)
        }
    }

    /// The reactions (0x43) that went to the group since `count` packets went, each the id and the author it names.
    private func reactionsSent(since count: Int, in world: ReactWorld) -> [String] {
        return world.tox.sent.dropFirst(count).filter { $0.count > 78 && $0[7] == 0x43 }.map {
            hex($0[9..<13]) + " " + hex($0[41..<73])
        }
    }

    private func write(in world: ReactWorld, _ change: () -> Void) throws {
        let realm: RLMRealm = world.bed.realmManager.realm
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }

    private func bigEndian(_ value: UInt32) -> [UInt8] {
        return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
    }

    private func hexBytes(_ hex: String) -> [UInt8] {
        var bytes: [UInt8] = []
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            bytes.append(UInt8(hex[index..<next], radix: 16) ?? 0)
            index = next
        }
        return bytes
    }

    private func hex<Bytes: Sequence>(_ bytes: Bytes) -> String where Bytes.Element == UInt8 {
        return bytes.map { String(format: "%02X", $0) }.joined()
    }

    // MARK: - The rows and the screen

    private func wholeBed() throws -> GroupWholeBed {
        let bed = try GroupWholeBed()
        wholeBeds.append(bed)
        return bed
    }

    /// The group's screen over the profile of `bed`, in a window of the app's scene, laid out.
    private func open(_ bed: GroupWholeBed) throws -> ChatGroupController {
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = bed.realm
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: bed.realm)
        let user = OCTSubmanagerUserMock()
        let delegate = ReactReplyScreenDelegate()
        kept += [groups, objects, friends, chats, user, delegate]
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: bed.chat,
                                         submanagerGroups: groups,
                                         submanagerObjects: objects,
                                         submanagerFriends: friends,
                                         submanagerChats: chats,
                                         submanagerUser: user,
                                         delegate: delegate)
        // In the app's scene: a window of no scene never shows, and its screens never appear.
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        settle(for: 0.4)
        return screen
    }

    private func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }
}

/// The groups submanager of objcTox over a bed of its own, with a stand-in for Tox that names the members and keeps
/// what goes to the group.
private final class ReactWorld {
    let bed: GroupTestBed
    let tox: ReactTox
    let impl: OCTSubmanagerGroupsImpl
    /// When the text stored last came.
    var clock = Date().timeIntervalSince1970 - 600
    private let source: ReactSource

    var groups: OCTSubmanagerGroups {
        // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
        return impl as AnyObject as! OCTSubmanagerGroups
    }

    init(bed: GroupTestBed, members: MembersTox) throws {
        let tox = ReactTox(members: members)
        let source = ReactSource(tox: tox, realmManager: bed.realmManager)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the world keeps it.
        groups.setValue(source, forKey: "dataSource")
        self.bed = bed
        self.tox = tox
        self.source = source
        self.impl = groups
    }
}

/// Stands in for OCTTox: the members MembersTox names, and every packet that goes to the group, in order.
private final class ReactTox: NSObject {
    let members: MembersTox
    private(set) var sent: [[UInt8]] = []

    init(members: MembersTox) {
        self.members = members
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func sendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        sent.append([UInt8](data))
        return true
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource): no chats, files or friends.
private final class ReactSource: NSObject {
    let notificationCenter = NotificationCenter()
    private let tox: NSObject
    private let realmManager: OCTRealmManager

    init(tox: NSObject, realmManager: OCTRealmManager) {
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

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }

    @objc func managerGetFileStorage() -> NSObject? {
        return nil
    }
}

private final class ReactReplyScreenDelegate: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
