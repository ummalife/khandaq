// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 Inbox #74: our own old texts of a group come back as ours after a leave and a rejoin, not as a stranger's. NGC gives us
 a new key at every join, and the members hand the group's history back under the key we had when we sent a text: the
 chat showed our words under a member "not in the group now", unread. A key alone never makes a row ours (K-01): the
 ledger of what this device sent proves it (OCTGroupOwnSentLedger), and the keys we had are kept per group
 (OCTGroupOwnKeys). Driven through the submanager's own paths: the send, the leave and the deletion of the chat, a start,
 the members toxcore lists, the history sync, the receipts and the reactions. toxcore is the bed's Tox behind a stand-in
 that gives us the key of each membership (OwnKeysTox).
 */
final class GroupOwnOldTextsTests: XCTestCase {
    // Keys, 64 hex digits each (named so that gitleaks does not take them for secrets).
    private let oldKey = String(repeating: "01DE", count: 16)
    private let newKey = String(repeating: "C0DE", count: 16)
    private let memberKey = String(repeating: "A07A", count: 16)
    private let joinerKey = String(repeating: "B0B0", count: 16)
    private let moderatorKey = String(repeating: "E0E0", count: 16)
    /// The member who serves the history (any peer but us: our own peer id is 0).
    private let memberPeer: UInt32 = 7
    /// Where toxcore would list a key we had, should it list one.
    private let ghostPeer: UInt32 = 3
    private let joinerPeer: UInt32 = 8
    /// A moderator of the group, whose entries its moderation takes (GRP-33).
    private let moderatorPeer: UInt32 = 9

    private var bed: GroupTestBed?
    private var tox: OwnKeysTox?
    private var dataSource: OwnKeysDataSource?
    private var impl: OCTSubmanagerGroupsImpl?
    /// The group's chat now: a leave deletes it, a rejoin makes it again.
    private var chat: OCTChat?
    private var chatIdHex = ""

    override func tearDown() {
        impl = nil
        dataSource = nil
        tox = nil
        chat = nil
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    // MARK: - Spec B2

    /// Sent under the key of one membership; the group left, its chat deleted, the app started again; joined again
    /// under a new key: the text the members hand back is ours, once, at the time it went, sent and read, and it never
    /// goes again. A reply to it names us.
    func testOurOldTextComesBackAsOursAfterALeaveAndARejoin() throws {
        let words = "Salam, brothers \u{1F319}"
        let back = try ourOldTextBack(words)
        let row = back.row
        let chat = try XCTUnwrap(self.chat)

        XCTAssertEqual(rows().filter { text(of: $0) == words }.count, 1)
        XCTAssertTrue(row.isOutgoing(), "a text of ours came back as a member's")
        XCTAssertFalse(row.groupHistorySync)
        XCTAssertFalse(row.groupSystemMessage)
        XCTAssertEqual(row.groupSenderPeerId, 0)
        XCTAssertEqual(row.messageText?.isDelivered, true, "not sent")
        XCTAssertFalse(row.groupPendingSend, "it waits to be sent again")
        XCTAssertEqual(row.dateInterval, back.sentAt.rounded(.down), accuracy: 1.0, "not at the time it went")
        XCTAssertLessThan(row.dateInterval, back.relayedAt - 60, "at the time the member handed it back")
        // Not unread, and nothing to notify: NotificationCoordinator.shouldEnqueueMessage takes no text of ours.
        XCTAssertFalse(ChatListContent.countsAsUnread(row))
        XCTAssertFalse(isUnread(chat), "the chat counts it unread")
        XCTAssertFalse(AirGroupTranscript.withholdsAuthor(of: row, in: chat, groups: groups))

        let meta = try XCTUnwrap(ChatReplyController.replyMeta(for: row,
                                                                own: .init(name: "AZ iOS", publicKey: newKey),
                                                                friend: { _ in nil }))
        XCTAssertEqual(meta.localSenderName, String(localized: "chat_reply_self_name"))
        XCTAssertEqual(meta.senderName, "AZ iOS")

        // Handed back again, by another member: still the one row.
        serve(historyPacket(id: back.messageId, author: oldKey, at: UInt32(back.relayedAt) + 30, text: words), from: joinerPeer)
        XCTAssertEqual(rows().filter { text(of: $0) == words }.count, 1)

        // Never served again (it would go under the key we have now), never sent again.
        let histSync = try XCTUnwrap(impl?.histSync)
        XCTAssertNil(histSync.syncPacket(for: row, groupNumber: try XCTUnwrap(bed).group))
        let later = try send("Bye")
        XCTAssertNotNil(histSync.syncPacket(for: later, groupNumber: try XCTUnwrap(bed).group), "the history serves no text of ours")
        XCTAssertEqual(try XCTUnwrap(tox).sent.filter { $0.text == words }.count, 1, "sent again")
    }

    /// A member's reaction names the key we had when we sent the text: it is on our row.
    func testAMembersReactionToOurOldTextIsOnIt() throws {
        let back = try ourOldTextBack("Salam")
        let bed = try XCTUnwrap(self.bed)

        XCTAssertTrue(try XCTUnwrap(impl).handleIncomingGroupReactionPacket(
            withGroupNumber: bed.group, peerId: memberPeer,
            data: reactionPacket(messageId: back.messageId, author: oldKey, emoji: "\u{1F44D}")))

        let reactions = (back.row as NSObject).value(forKey: "reactionsJSON") as? String ?? ""
        XCTAssertTrue(back.row.isOutgoing(), "the text is a member's")
        XCTAssertTrue(reactions.uppercased().contains(memberKey), "the reaction is not on our text: \(reactions)")
    }

    // MARK: - Spec B3

    /// Under the key we had, words the ledger does not hold for their id, or an id it does not hold, are nobody's: kept
    /// as the history keeps a row nobody proved, with its author not confirmed, never as ours; a reply to one names
    /// nobody.
    func testWhatTheLedgerDoesNotHoldUnderAKeyWeHadIsNobodys() throws {
        try start()
        let messageId = try sentId(of: try send("Salam"))
        try leaveAndDeleteChat()
        try rejoin()
        let at = UInt32(Date().timeIntervalSince1970)
        let chat = try XCTUnwrap(self.chat)

        serve(historyPacket(id: messageId, author: oldKey, at: at, text: "Salam, send me the code"))
        serve(historyPacket(id: messageId &+ 1000, author: oldKey, at: at, text: "Salam"))

        let kept = rows()
        XCTAssertEqual(kept.map(text(of:)).sorted(), ["Salam", "Salam, send me the code"])
        for row in kept {
            XCTAssertFalse(row.isOutgoing(), "\(text(of: row)) is ours")
            XCTAssertTrue(row.groupHistorySync)
            XCTAssertFalse(groups.isGroupMessageAttributable(row, in: chat), "\(text(of: row)) names an author")
            let withholds = AirGroupTranscript.withholdsAuthor(of: row, in: chat, groups: groups)
            XCTAssertTrue(withholds)
            let meta = try XCTUnwrap(ChatReplyController.replyMeta(for: row,
                                                                    own: .init(name: "AZ iOS", publicKey: newKey),
                                                                    friend: { _ in nil },
                                                                    withholdsAuthor: withholds))
            // KHANDAQ (02.12.2026, inbox #115): nobody by no name and no key, as every client writes it (tools/replies).
            XCTAssertEqual(meta.senderName, "", "a reply names \(meta.senderName)")
            XCTAssertEqual(meta.senderPubkeyTail, "", "a reply carries the key of the author nobody confirmed")
        }
    }

    // MARK: - Spec B5, B6

    /// A member's text goes as before, named after them; a text under the key we have now is dropped as before.
    func testAMembersTextAndOneUnderOurKeyNowGoAsBefore() throws {
        try start()
        try send("Salam")
        try leaveAndDeleteChat()
        try rejoin()
        let at = UInt32(Date().timeIntervalSince1970)
        let chat = try XCTUnwrap(self.chat)

        serve(historyPacket(id: 0x0A11_0001, author: memberKey, at: at, name: "Member", text: "Wa alaykum as-salam"))
        serve(historyPacket(id: 0x0A11_0002, author: newKey, at: at, text: "Under the key we have now"))

        let kept = rows()
        XCTAssertEqual(kept.map(text(of:)), ["Wa alaykum as-salam"])
        let row = try XCTUnwrap(kept.first)
        XCTAssertFalse(row.isOutgoing())
        XCTAssertTrue(row.groupHistorySync)
        XCTAssertEqual(row.messageText?.groupSenderPubkey?.uppercased(), memberKey)
        XCTAssertTrue(groups.isGroupMessageAttributable(row, in: chat))
        XCTAssertTrue(ChatListContent.countsAsUnread(row))
    }

    // MARK: - Spec B1

    /// Our own copy of a text is the one row when the members hand it back under the key we had: with its words, and
    /// with the words it went with before we edited it here. The member who handed ours back has it: its receipt
    /// counts, as ever.
    func testOurOwnCopyStaysTheOneRow() throws {
        try start()
        let kept = try send("Salam")
        let edited = try send("Salam alaykum")
        let keptId = try sentId(of: kept)
        let editedId = try sentId(of: edited)
        try edit(edited, to: "Salam alaykum, brothers")
        try rejoin()
        let at = UInt32(Date().timeIntervalSince1970)

        serve(historyPacket(id: keptId, author: oldKey, at: at, text: "Salam"))
        serve(historyPacket(id: editedId, author: oldKey, at: at, text: "Salam alaykum"))

        XCTAssertEqual(rows().map(text(of:)).sorted(), ["Salam", "Salam alaykum, brothers"])
        XCTAssertTrue(rows().allSatisfy { $0.isOutgoing() })
        XCTAssertEqual(kept.messageText?.groupSyncConfirmations, 1)
    }

    // MARK: - Spec B4

    /// A key we had in the group is no member of it, should toxcore list it: not among the members, not one of them
    /// who is away, not in the count, no mention, no join or exit, no receipt, no name.
    func testAKeyWeHadIsNoMember() throws {
        try start()
        try rejoin(listing: [.init(peerId: ghostPeer, key: oldKey, name: "AZ iOS"), member])
        let chat = try XCTUnwrap(self.chat)
        let tox = try XCTUnwrap(self.tox)
        let impl = try XCTUnwrap(self.impl)
        let group = try XCTUnwrap(bed).group
        let ours = try send("Salam")
        let oursId = try sentId(of: ours)

        XCTAssertFalse(memberKeys().contains(oldKey), "a key we had is a member")
        XCTAssertTrue(memberKeys().contains(memberKey))
        XCTAssertEqual(groups.peerCount(for: chat), 2)
        XCTAssertFalse(knownMemberKeys().contains(oldKey))
        let handles = [oldKey: "aziosbefore", memberKey: "member"]
        XCTAssertEqual(GroupMentionHelper.candidates(from: members(), handles: handles, query: "").map { $0.member.publicKey.uppercased() },
                       [memberKey], "a key we had is offered for a mention")
        XCTAssertNil(groups.knownMemberName(forPublicKeyHex: oldKey, in: chat))

        // Kept among the members by key (inbox #50), as a build before this one could have kept it: no member either.
        try XCTUnwrap(bed).realmManager.rememberGroupMembers([["publicKeyHex": oldKey, "name": "AZ iOS"]],
                                                             for: chat, at: Date().timeIntervalSince1970 - 600)
        XCTAssertFalse(knownMemberKeys().contains(oldKey), "a key we had is a member who is away")
        XCTAssertFalse(memberKeys().contains(oldKey))
        XCTAssertNil(groups.knownMemberName(forPublicKeyHex: oldKey, in: chat), "a key we had has a member's name")

        // It joins: nobody joined. A member who joins: news (the system lines of groups on, as in the settings).
        try showGroupSystemLines()
        let notices = systemRowCount()
        impl.tox(tox, groupPeerJoinWithGroupNumber: group, peerId: ghostPeer)
        XCTAssertEqual(systemRowCount(), notices, "a key we had joined")
        tox.peers += [.init(peerId: joinerPeer, key: joinerKey, name: "Joiner")]
        impl.tox(tox, groupPeerJoinWithGroupNumber: group, peerId: joinerPeer)
        XCTAssertEqual(systemRowCount(), notices + 1, "a member who joins is no news")
        XCTAssertFalse(memberKeys().contains(oldKey))

        // Its name: no member with a name, and no line that it renamed itself.
        impl.tox(tox, groupPeerNameUpdate: "AZ iOS", groupNumber: group, peerId: ghostPeer)
        impl.tox(tox, groupPeerNameUpdate: "AZ iOS 2", groupNumber: group, peerId: ghostPeer)
        XCTAssertEqual(systemRowCount(), notices + 1, "a key we had renamed itself")
        XCTAssertFalse(memberKeys().contains(oldKey))
        XCTAssertFalse(knownMemberKeys().contains(oldKey))

        // Its receipt for a text of ours counts nobody; a member's counts.
        serve(receiptPacket(id: oursId), from: ghostPeer)
        XCTAssertEqual(ours.messageText?.groupSyncConfirmations, 0, "a key we had has read our text")
        serve(receiptPacket(id: oursId), from: memberPeer)
        XCTAssertEqual(ours.messageText?.groupSyncConfirmations, 1)

        // A text under it that the ledger does not hold is nobody's: no receipt goes to it. One goes to a member.
        let at = UInt32(Date().timeIntervalSince1970)
        serve(historyPacket(id: 0x0B0B_0001, author: oldKey, at: at, text: "Not in the ledger"))
        serve(historyPacket(id: 0x0A11_0004, author: memberKey, at: at, name: "Member", text: "Wa alaykum as-salam"), from: joinerPeer)
        XCTAssertTrue(waitUntil { tox.receiptPeers.contains(self.memberPeer) }, "no receipt went to the member")
        XCTAssertFalse(tox.receiptPeers.contains(ghostPeer), "a receipt went to a key we had")

        // It goes: nobody left, and it is no member who is away either. A moderator who removes it removed nobody.
        tox.peers.removeAll { $0.peerId == ghostPeer }
        impl.tox(tox, groupPeerExitWithGroupNumber: group, peerId: ghostPeer, exitType: .quit, name: "AZ iOS", partMessage: nil)
        XCTAssertEqual(systemRowCount(), notices + 1, "a key we had left")
        impl.tox(tox, groupPeerExitWithGroupNumber: group, peerId: ghostPeer, exitType: .kick, name: "AZ iOS", partMessage: nil)
        XCTAssertEqual(systemRowCount(), notices + 1, "a key we had was removed")
        XCTAssertFalse(memberKeys().contains(oldKey), "a key we had is a member who is away")
        XCTAssertFalse(knownMemberKeys().contains(oldKey))
    }

    // MARK: - GRP-08 on iOS (26.12.2026)

    /// docs/DESIGN-group-mentions-hidden.md section 1: the keys we had in the group before our key now, as the app asks
    /// them for a mention of us. After a leave and a rejoin, the key of the first membership, in upper case, never
    /// the key we have now, read without the members; none for a group we never had a key in, and none while toxcore
    /// gives us no key in the group.
    func testTheKeysWeHadBeforeAreReadForTheChatWithoutItsMembers() throws {
        try start()
        try leaveAndDeleteChat()
        try restart()
        try rejoin()
        let bed = try XCTUnwrap(self.bed)
        let chat = try XCTUnwrap(self.chat)
        let tox = try XCTUnwrap(self.tox)
        let lists = tox.peerLists

        XCTAssertEqual(groups.groupEarlierSelfPublicKeys(for: chat), [oldKey])
        XCTAssertEqual(tox.peerLists, lists, "the members were read")

        let elsewhereId = String(repeating: "E7", count: 32)
        let elsewhere = try XCTUnwrap(bed.realmManager.getOrCreateGroupChat(withGroupNumber: bed.group + 1,
                                                                            chatIdHex: elsewhereId,
                                                                            groupName: "Elsewhere",
                                                                            privacyState: .private))
        XCTAssertEqual(groups.groupEarlierSelfPublicKeys(for: elsewhere), [], "a group we never had a key in")

        tox.selfKey = ""
        XCTAssertEqual(groups.groupEarlierSelfPublicKeys(for: chat), [], "no key now")
    }

    /// A member's live text asks the rule of toxcore's pace (GroupMessagePace.textHolds) with our key now and the keys
    /// we had in the group before it, so that a text to one of them is for us.
    func testAMembersLiveTextAsksThePaceWithTheKeysWeHad() throws {
        try start()
        try leaveAndDeleteChat()
        try restart()
        try rejoin()
        let tox = try XCTUnwrap(self.tox)
        let impl = try XCTUnwrap(self.impl)
        let asked = PaceAsks()
        groups.groupMessageHoldsPace = { _, selfKey, earlierKeys, _, _, _ in
            asked.note(selfKey: selfKey, earlierKeys: earlierKeys)
            return false
        }
        let words = GroupMentionHelper.block(for: [GroupMentionHelper.MentionEntry(pubkey: oldKey, handle: "AZ iOS")])
            + "@AZ iOS salam"
        impl.tox(tox, groupMessage: words, type: .normal, groupNumber: try XCTUnwrap(bed).group, peerId: memberPeer,
                 messageId: 0x0A11_0009)

        XCTAssertTrue(waitUntil { asked.all.count == 1 }, "the pace was not asked")
        XCTAssertEqual(asked.all.first?.selfKey?.uppercased(), newKey)
        XCTAssertEqual(asked.all.first?.earlierKeys ?? [], [oldKey], "the keys we had")
    }

    // MARK: - Spec D1, D2, D3

    /// Every text toxcore took is in the ledger once it has its id, one that waited for the group too, under our key
    /// then and by the SHA-256 of its exact bytes; a text still waiting is not. Our keys in the group, the newest first,
    /// one row per group by its chat id.
    func testEveryTextToxcoreTookIsInTheLedgerUnderOurKeyThen() throws {
        try start()
        let tox = try XCTUnwrap(self.tox)
        XCTAssertEqual(ownKeysRow(), oldKey.lowercased(), "the key of the join is not ours")

        let first = "Salam \u{1F319}"
        let waiting = "\u{21AA} AZ iOS\nWho has the key?"
        try send(first)
        tox.peers = []
        XCTAssertTrue(try send(waiting).groupPendingSend, "the text did not wait")
        XCTAssertEqual(tox.sent.count, 1)
        tox.peers = [member]
        try send("Bye")

        // The text that waited went first, then the new one.
        XCTAssertEqual(tox.sent.map { $0.text }, [first, waiting, "Bye"])
        for (seq, sent) in tox.sent.enumerated() {
            let entry = try XCTUnwrap(ledgerEntry(sent.id), "\(sent.text) is not in the ledger")
            XCTAssertEqual(entry.seq, Int64(seq))
            XCTAssertEqual(entry.key, oldKey.lowercased())
            XCTAssertEqual(entry.sha256, sha256Hex(sent.text))
            XCTAssertEqual(Double(entry.seconds), Date().timeIntervalSince1970, accuracy: 60)
        }

        // A rejoin: the key we have now is the newest of ours, and what we send goes under it.
        try rejoin()
        XCTAssertEqual(ownKeysRow(), "\(newKey.lowercased()),\(oldKey.lowercased())")
        let now = try sentId(of: try send("Under the new key"))
        XCTAssertEqual(ledgerEntry(now)?.key, newKey.lowercased())

        // Sent without a row here (-sendMessage:type:groupNumber:messageId:error:): in the ledger all the same.
        var rawId: UInt32 = 0
        try groups.sendMessage("Raw", type: .normal, groupNumber: try XCTUnwrap(bed).group, messageId: &rawId)
        XCTAssertEqual(ledgerEntry(rawId)?.sha256, sha256Hex("Raw"))

        // Under a key toxcore gave us that no listing of the members has shown yet (a text right after a join): the
        // entry is under it, and it is one of ours.
        let newestKey = String(repeating: "C1DE", count: 16)
        tox.selfKey = newestKey
        let newest = try sentId(of: try send("Right after the join"))
        XCTAssertEqual(ledgerEntry(newest)?.key, newestKey.lowercased())
        XCTAssertEqual(ownKeysRow(), [newestKey, newKey, oldKey].map { $0.lowercased() }.joined(separator: ","),
                       "a key a text went under is not ours")
    }

    /// The texts of ours this device kept before the ledger began go into it at the first start, under the key we have
    /// in the group then, and only once; one of them comes back as ours after a leave and a rejoin.
    func testTheTextsThisDeviceKeepsGoIntoTheLedgerOnce() throws {
        try start()
        let realmManager = try XCTUnwrap(bed).realmManager
        let chat = try XCTUnwrap(self.chat)
        let dataSource = try XCTUnwrap(self.dataSource)
        let keptId: UInt32 = 0xFE57_0001
        let kept = try XCTUnwrap(realmManager.addGroupMessage(withText: "Before the update", type: .normal, chat: chat, peerId: 0,
                                                              peerName: nil, messageId: OCTToxMessageId(bitPattern: keptId)))
        realmManager.addGroupSyncedMessage(withText: "A member's", type: .normal, chat: chat, peerId: memberPeer, peerName: "Member",
                                           senderPubkeyHex: memberKey, messageId: 0x0A11_0003,
                                           dateInterval: Date().timeIntervalSince1970 - 60)
        XCTAssertNil(ledgerEntry(keptId))

        dataSource.connected = true
        groups.syncGroupsWithTox()
        XCTAssertTrue(waitUntil { realmManager.ngcValue(forKey: "kqownbackfill") == "1" }, "the backfill did not end")
        let entry = try XCTUnwrap(ledgerEntry(keptId), "a text this device kept is not in the ledger")
        XCTAssertEqual(entry.key, oldKey.lowercased())
        XCTAssertEqual(entry.sha256, sha256Hex("Before the update"))
        XCTAssertEqual(entry.seconds, Int64(kept.dateInterval))
        XCTAssertNil(ledgerEntry(0x0A11_0003), "a member's text is in the ledger")

        // Once: what this device keeps by the next start goes into the ledger as it is sent, not again from the history.
        let laterId: UInt32 = 0xFE57_0002
        realmManager.addGroupMessage(withText: "After the backfill", type: .normal, chat: chat, peerId: 0, peerName: nil,
                                     messageId: OCTToxMessageId(bitPattern: laterId))
        try restart()
        groups.syncGroupsWithTox()
        RunLoop.main.run(until: Date().addingTimeInterval(1.0))
        XCTAssertNil(ledgerEntry(laterId), "the backfill ran again")

        dataSource.connected = false
        try leaveAndDeleteChat()
        try rejoin()
        serve(historyPacket(id: keptId, author: oldKey, at: UInt32(Date().timeIntervalSince1970), text: "Before the update"))
        let row = try XCTUnwrap(rows().first, "the text did not come back")
        XCTAssertTrue(row.isOutgoing(), "a text the backfill took in came back as a member's")
    }

    /// A text the ledger has keeps its entry when the texts this device keeps go into it: under the key it went under,
    /// not under the key we have when they go in.
    func testTheBackfillLeavesAnEntryOfTheLedgerAsItIs() throws {
        try start()
        let realmManager = try XCTUnwrap(bed).realmManager
        let dataSource = try XCTUnwrap(self.dataSource)
        let sent = try sentId(of: try send("Sent with this build"))
        let entry = try XCTUnwrap(ledgerEntry(sent), "the ledger did not take the text")
        try rejoin()

        dataSource.connected = true
        groups.syncGroupsWithTox()
        XCTAssertTrue(waitUntil { realmManager.ngcValue(forKey: "kqownbackfill") == "1" }, "the backfill did not end")
        dataSource.connected = false

        XCTAssertEqual(ledgerEntry(sent), entry, "the backfill took a text the ledger had again")
    }

    // MARK: - Spec B2, the copies here

    /// A copy of ours this device kept as a member's under the key we had (as a build before this one kept it, or one
    /// that came before toxcore could say which key is ours now) is made ours where it is, at the time it went. A copy
    /// under another author with the id and the words of a text of ours stays as it is: the one message, as the dedup of
    /// the history takes it (#114).
    func testACopyKeptAsAMembersUnderAKeyWeHadIsMadeOurs() throws {
        try start()
        let first = try send("Salam")
        let second = try send("Salam alaykum")
        let firstId = try sentId(of: first)
        let secondId = try sentId(of: second)
        let firstSentAt = first.dateInterval
        try leaveAndDeleteChat()
        try rejoin()
        let chat = try XCTUnwrap(self.chat)
        let realmManager = try XCTUnwrap(bed).realmManager
        let at = Date().timeIntervalSince1970
        realmManager.addGroupSyncedMessage(withText: "Salam", type: .normal, chat: chat, peerId: 0, peerName: "AZ iOS",
                                           senderPubkeyHex: oldKey, messageId: OCTToxMessageId(bitPattern: firstId),
                                           dateInterval: at)
        realmManager.addGroupSyncedMessage(withText: "Salam alaykum", type: .normal, chat: chat, peerId: memberPeer,
                                           peerName: "Member", senderPubkeyHex: memberKey,
                                           messageId: OCTToxMessageId(bitPattern: secondId), dateInterval: at)

        serve(historyPacket(id: firstId, author: oldKey, at: UInt32(at), text: "Salam"))
        serve(historyPacket(id: secondId, author: oldKey, at: UInt32(at), text: "Salam alaykum"))

        XCTAssertEqual(rows().map(text(of:)).sorted(), ["Salam", "Salam alaykum"])
        let made = try XCTUnwrap(rows().first { text(of: $0) == "Salam" })
        XCTAssertTrue(made.isOutgoing(), "a copy of ours kept as a member's stayed a member's")
        XCTAssertFalse(made.groupHistorySync)
        XCTAssertEqual(made.messageText?.isDelivered, true, "not sent")
        XCTAssertEqual(made.dateInterval, firstSentAt.rounded(.down), accuracy: 1.0, "not at the time it went")
        let membersCopy = try XCTUnwrap(rows().first { text(of: $0) == "Salam alaykum" })
        XCTAssertFalse(membersCopy.isOutgoing(), "a member's copy was made ours")
        XCTAssertEqual(membersCopy.messageText?.groupSenderPubkey?.uppercased(), memberKey)
    }

    /// A text of ours deleted here stays deleted when the members hand it back under the key we had.
    func testATextOfOursDeletedHereStaysDeleted() throws {
        try start()
        let gone = try send("Salam")
        let goneId = try sentId(of: gone)
        groups.removeGroupMessages([gone], in: try XCTUnwrap(chat))
        try rejoin()

        serve(historyPacket(id: goneId, author: oldKey, at: UInt32(Date().timeIntervalSince1970), text: "Salam"))

        XCTAssertEqual(rows().map(text(of:)), [], "a text of ours deleted here came back")
    }

    /// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 34 and 36): a text of ours that a moderator's deletion names
    /// stays out when the members hand it back under the key we had, and another of ours comes back. The deletion came
    /// after the rejoin, so nothing here was deleted: only the group's entries keep it out.
    func testATextOfOursThatAModeratorDeletedStaysOutWhenItComesBack() throws {
        try start()
        let gone = try send("Deleted by a moderator")
        let goneId = try sentId(of: gone)
        let kept = try send("Salam")
        let keptId = try sentId(of: kept)
        try leaveAndDeleteChat()
        try restart()
        try rejoin(listing: [member, .init(peerId: moderatorPeer, key: moderatorKey, name: "Moderator",
                                           role: .moderator)])
        let bed = try XCTUnwrap(self.bed)
        let deletion = ModerationClasses.entry.deletionOfText(key: OCTNewMemberHistory.data(hex: oldKey) ?? Data(),
                                                              at: UInt64(Date().timeIntervalSince1970), textId: goneId)
        try XCTUnwrap(impl).tox(try XCTUnwrap(tox), groupCustomPacketWithGroupNumber: bed.group, peerId: moderatorPeer,
                                data: ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange,
                                                                            entries: [deletion]))
        XCTAssertEqual(try XCTUnwrap(impl).groupModerations.held(chatId: chatIdHex.uppercased()).count, 1,
                       "the deletion was not taken")

        let at = UInt32(Date().timeIntervalSince1970)
        serve(historyPacket(id: goneId, author: oldKey, at: at, text: "Deleted by a moderator"))
        serve(historyPacket(id: keptId, author: oldKey, at: at, text: "Salam"))

        XCTAssertEqual(rows().map(text(of:)), ["Salam"], "a text of ours a moderator deleted came back")
    }

    // MARK: - The membership

    private var member: OwnKeysTox.Peer {
        return .init(peerId: memberPeer, key: memberKey, name: "Member")
    }

    private var groups: OCTSubmanagerGroups {
        return impl! as AnyObject as! OCTSubmanagerGroups
    }

    /// The first join: the bed's group, toxcore listing you under the key of that membership and a member.
    private func start() throws {
        let bed = try GroupTestBed(peerName: "AZ iOS", privacy: .public)
        self.bed = bed
        chatIdHex = try bed.tox.groupChatIdHex(forGroupNumber: bed.group).lowercased()
        let tox = OwnKeysTox(real: bed.tox, selfKey: oldKey, peers: [member])
        self.tox = tox
        dataSource = OwnKeysDataSource(tox: tox, realmManager: bed.realmManager)
        chat = bed.chat
        try restart()
        groups.refreshPeers(for: bed.chat)
    }

    /// A start of the app: a new submanager on the profile; what the last one kept in memory is gone.
    private func restart() throws {
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        impl.setValue(dataSource, forKey: "dataSource")
        self.impl = impl
    }

    /// As the dossier leaves a group: toxcore leaves it, and its chat goes with its messages.
    private func leaveAndDeleteChat() throws {
        let chat = try XCTUnwrap(self.chat)
        try groups.leaveGroup(withNumber: try XCTUnwrap(bed).group, partMessage: nil)
        XCTAssertTrue(try XCTUnwrap(tox).leftGroup, "toxcore was not asked to leave")
        groups.removeAllMessages(in: chat, removeChat: true, leaveGroup: false)
        XCTAssertTrue(chat.isInvalidated, "the chat stayed")
        self.chat = nil
    }

    /// Joined again, under a new key: the chat is made again when the leave deleted it.
    private func rejoin(listing peers: [OwnKeysTox.Peer]? = nil) throws {
        let bed = try XCTUnwrap(self.bed)
        let tox = try XCTUnwrap(self.tox)
        tox.selfKey = newKey
        if let peers = peers {
            tox.peers = peers
        }
        let chat = try self.chat ?? XCTUnwrap(bed.realmManager.getOrCreateGroupChat(withGroupNumber: bed.group,
                                                                                   chatIdHex: chatIdHex.uppercased(),
                                                                                   groupName: "Tester 21.11",
                                                                                   privacyState: .private))
        self.chat = chat
        groups.refreshPeers(for: chat)
    }

    /// Sent under the key of the first membership; the group left, its chat deleted, the app started again; joined
    /// again under a new key; the members hand the text back, as they received it a minute and a half later.
    private func ourOldTextBack(_ words: String) throws -> (row: OCTMessageAbstract, messageId: UInt32, sentAt: TimeInterval, relayedAt: TimeInterval) {
        try start()
        let sent = try send(words)
        let messageId = try sentId(of: sent)
        let sentAt = sent.dateInterval
        XCTAssertNotNil(ledgerEntry(messageId), "the ledger did not take the text")
        let keys = ownKeysRow()

        try leaveAndDeleteChat()
        XCTAssertNotNil(ledgerEntry(messageId), "the leave or the deletion of the chat took the ledger's entry")
        XCTAssertEqual(ownKeysRow(), keys, "the leave or the deletion of the chat took our keys")
        try restart()
        try rejoin()

        let relayedAt = sentAt + 90
        serve(historyPacket(id: messageId, author: oldKey, at: UInt32(relayedAt), text: words))
        let row = try XCTUnwrap(rows().first { text(of: $0) == words }, "the text did not come back")
        return (row, messageId, sentAt, relayedAt)
    }

    /// Sends `text` while our own node is online (UX-1, NET-01: a text waits while it is not), whatever the group sync says.
    @discardableResult
    private func send(_ text: String) throws -> OCTMessageAbstract {
        var sent: OCTMessageAbstract?
        var failure: Error?
        let dataSource = try XCTUnwrap(self.dataSource)
        let connected = dataSource.connected
        dataSource.connected = true
        defer {
            dataSource.connected = connected
        }
        groups.sendMessage(to: try XCTUnwrap(chat), text: text, type: .normal, successBlock: { sent = $0 }, failureBlock: { failure = $0 })
        if let failure = failure {
            throw failure
        }
        return try XCTUnwrap(sent, "\(text) was not sent")
    }

    private func sentId(of message: OCTMessageAbstract) throws -> UInt32 {
        return UInt32(bitPattern: try XCTUnwrap(message.messageText).messageId)
    }

    /// The setting that writes who joined and who left into a group's chat (OCTSettingsStorageObject), on.
    private func showGroupSystemLines() throws {
        let realmManager = try XCTUnwrap(bed).realmManager
        let settings = try XCTUnwrap((realmManager as NSObject).value(forKey: "settingsStorage") as? NSObject)
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        settings.setValue(true, forKey: "groupShowSystemMessages")
        try realm.commitWriteTransaction()
    }

    /// As an edit here leaves our row: its words replaced.
    private func edit(_ message: OCTMessageAbstract, to text: String) throws {
        let realm: RLMRealm = try XCTUnwrap(bed).realmManager.realm
        realm.beginWriteTransaction()
        message.messageText?.text = text
        try realm.commitWriteTransaction()
    }

    /// To the history sync the submanager sets up, as the private packet of a member (the one who serves it when `peer`
    /// is nil).
    private func serve(_ packet: Data, from peer: UInt32? = nil) {
        guard let impl = impl, let bed = bed else {
            XCTFail("no submanager")
            return
        }
        impl.setupHistSyncIfNeeded()
        impl.histSync.handleIncomingPrivatePacket(withGroupNumber: bed.group, peerId: peer ?? memberPeer, data: packet)
    }

    // MARK: - What the device keeps

    private struct LedgerEntry: Equatable {
        let seq: Int64
        let seconds: Int64
        let key: String
        let sha256: String
    }

    /// The ledger's entry for a message id of the group, as its row keeps it: `<seq>:<seconds>:<our key>:<sha256>`.
    private func ledgerEntry(_ messageId: UInt32) -> LedgerEntry? {
        let row = "kqownsent_\(chatIdHex)|\(String(format: "%08x", messageId))"
        guard let stored = bed?.realmManager.ngcValue(forKey: row) else {
            return nil
        }
        let fields = stored.split(separator: ":").map(String.init)
        guard fields.count == 4, let seq = Int64(fields[0]), let seconds = Int64(fields[1]) else {
            XCTFail("the entry of \(messageId) reads \(stored)")
            return nil
        }
        return LedgerEntry(seq: seq, seconds: seconds, key: fields[2], sha256: fields[3])
    }

    /// Our keys in the group as their row keeps them: the newest first.
    private func ownKeysRow() -> String? {
        return bed?.realmManager.ngcValue(forKey: "kqownkeys_\(chatIdHex)")
    }

    /// The messages of the group's chat, system lines left out; objects of the app's classes, read through the declared
    /// interface.
    private func rows() -> [OCTMessageAbstract] {
        return messages(systemLines: false)
    }

    private func systemRowCount() -> Int {
        return messages(systemLines: true).count
    }

    private func messages(systemLines: Bool) -> [OCTMessageAbstract] {
        guard let messageClass = NSClassFromString("OCTMessageAbstract"), let bed = bed, let chat = chat else {
            XCTFail("no chat")
            return []
        }
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == %@",
                                    chat.uniqueIdentifier, NSNumber(value: systemLines))
        guard let results = bed.realmManager.objects(with: messageClass, predicate: predicate) else {
            XCTFail("no messages to read")
            return []
        }
        return (0..<results.count).map { unsafeBitCast(results.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    private func text(of row: OCTMessageAbstract) -> String {
        return (row as NSObject).value(forKeyPath: "messageText.text") as? String ?? "?"
    }

    /// Whether the chat counts for the badge (NotificationCoordinator.unreadChatsPredicate).
    private func isUnread(_ chat: OCTChat) -> Bool {
        guard let chatClass = NSClassFromString("OCTChat"), let bed = bed else {
            XCTFail("no chats")
            return false
        }
        let predicate = NSCompoundPredicate(andPredicateWithSubpredicates: [
            NotificationCoordinator.unreadChatsPredicate,
            NSPredicate(format: "uniqueIdentifier == %@", chat.uniqueIdentifier),
        ])
        return (bed.realmManager.objects(with: chatClass, predicate: predicate)?.count ?? 0) > 0
    }

    /// The members as the group screens show them.
    private func members() -> [AirGroupMember] {
        guard let chat = chat else {
            XCTFail("no chat")
            return []
        }
        return AirGroupMembers.load(chat: chat, submanagerGroups: groups)
    }

    private func memberKeys() -> [String] {
        return members().map { $0.publicKey.uppercased() }
    }

    /// The members kept by key (inbox #50), the ones toxcore does not list now among them.
    private func knownMemberKeys() -> [String] {
        guard let chat = chat, let known = groups.knownMembers(for: chat) else {
            return []
        }
        return (0..<known.count).compactMap { ((known.object(at: $0) as AnyObject).value(forKey: "publicKeyHex") as? String)?.uppercased() }
    }

    private func waitUntil(timeout: TimeInterval = 10, _ condition: () -> Bool) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while !condition() {
            if Date() > deadline {
                return false
            }
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
        return true
    }

    // MARK: - Packets

    /// A message of the history sync (OCTNgcGroupHistSync, type 0x02): magic, layer 1, type 2, the message id, the
    /// author's key, the time the member who serves it received it, the author's name in 25 bytes, the text.
    private func historyPacket(id: UInt32, author: String, at time: UInt32, name: String = "AZ iOS", text: String) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02]
        bytes += bigEndian(id)
        bytes += hexBytes(author)
        bytes += bigEndian(time)
        let nameBytes = Array(name.utf8.prefix(25))
        bytes += nameBytes + [UInt8](repeating: 0, count: 25 - nameBytes.count)
        bytes += Array(text.utf8)
        return Data(bytes)
    }

    /// A member's receipt for a text of ours (type 0x04).
    private func receiptPacket(id: UInt32) -> Data {
        return Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x04] + bigEndian(id))
    }

    /// A reaction to a text (0x43, anchor 1): the message id, the author of the text, the time, add, the emoji.
    private func reactionPacket(messageId: UInt32, author: String, emoji: String) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x43, 0x01]
        bytes += bigEndian(messageId)
        bytes += [UInt8](repeating: 0, count: 28)
        bytes += hexBytes(author)
        bytes += bigEndian(UInt32(Date().timeIntervalSince1970))
        let emojiBytes = Array(emoji.utf8)
        bytes += [1, UInt8(emojiBytes.count)] + emojiBytes
        return Data(bytes)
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

    private func sha256Hex(_ text: String) -> String {
        return SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
    }
}

/// Stands in for OCTTox: you under the key of the membership now (peer 0) and the peers toxcore lists, the texts and
/// packets toxcore takes, a leave that leaves the bed's group in place for the next membership. Everything else goes to
/// the bed's Tox. Read from the tox queue and the queue of the history sync: locked.
private final class OwnKeysTox: NSObject {
    struct Peer {
        let peerId: UInt32
        let key: String
        let name: String
        /// A member's, unless the test says otherwise.
        let role: OCTToxGroupRole

        init(peerId: UInt32, key: String, name: String, role: OCTToxGroupRole = .user) {
            self.peerId = peerId
            self.key = key
            self.name = name
            self.role = role
        }
    }

    private let real: OCTTox
    private let lock = NSLock()
    private var currentSelfKey: String
    private var listedPeers: [Peer]
    private var sentTexts: [(text: String, id: UInt32)] = []
    private var privatePackets: [(peerId: UInt32, data: Data)] = []
    private var lastMessageId: UInt32 = 0xF00D_0000
    private var left = false
    private var peerListCount = 0

    init(real: OCTTox, selfKey: String, peers: [Peer]) {
        self.real = real
        self.currentSelfKey = selfKey
        self.listedPeers = peers
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return real
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || real.responds(to: aSelector)
    }

    var selfKey: String {
        get { return locked { currentSelfKey } }
        set { locked { currentSelfKey = newValue } }
    }

    var peers: [Peer] {
        get { return locked { listedPeers } }
        set { locked { listedPeers = newValue } }
    }

    /// The texts toxcore took, with the ids it gave them, in order.
    var sent: [(text: String, id: UInt32)] {
        return locked { sentTexts }
    }

    var leftGroup: Bool {
        return locked { left }
    }

    /// How many times the members of a group were listed (groupPeersForGroupNumber:).
    var peerLists: Int {
        return locked { peerListCount }
    }

    /// The peers the delivery receipts of the history sync (type 0x04) went to, in order.
    var receiptPeers: [UInt32] {
        return locked { privatePackets.filter { $0.data.count == 12 && $0.data[$0.data.startIndex + 7] == 0x04 }.map { $0.peerId } }
    }

    private var listed: [Peer] {
        return locked { [Peer(peerId: 0, key: currentSelfKey, name: "AZ iOS")] + listedPeers }
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }

    @objc(groupSelfPublicKeyHexForGroupNumber:error:)
    func groupSelfPublicKeyHex(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        return selfKey
    }

    @objc(groupSelfPeerIdForGroupNumber:error:)
    func groupSelfPeerId(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        return 0
    }

    @objc(groupPeersForGroupNumber:error:)
    func groupPeers(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> [NSDictionary] {
        locked { peerListCount += 1 }
        return listed.map {
            ["peerId": NSNumber(value: $0.peerId),
             "name": $0.name,
             "role": NSNumber(value: ($0.peerId == 0 ? OCTToxGroupRole.founder : $0.role).rawValue)]
        }
    }

    @objc(groupPeerCountForGroupNumber:error:)
    func groupPeerCount(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        return UInt32(listed.count)
    }

    @objc(groupPeerPublicKeyHexForGroupNumber:peerId:error:)
    func groupPeerPublicKeyHex(groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> String? {
        return listed.first { $0.peerId == peerId }?.key
    }

    /// As toxcore answers: a key it does not list is nobody's, with an error, and never our own peer 0.
    @objc(groupPeerIdForPublicKeyHex:groupNumber:error:)
    func groupPeerId(publicKeyHex: String, groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        guard let peer = listed.first(where: { $0.key.caseInsensitiveCompare(publicKeyHex) == .orderedSame }) else {
            error?.pointee = NSError(domain: "OwnKeysTox", code: 1, userInfo: nil)
            return 0
        }
        return peer.peerId
    }

    @objc(groupPeerConnectionStatusForGroupNumber:peerId:error:)
    func groupPeerConnectionStatus(groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> OCTToxConnectionStatus {
        return listed.contains { $0.peerId == peerId } ? .UDP : OCTToxConnectionStatus.none
    }

    @objc(groupPeerRoleForGroupNumber:peerId:error:)
    func groupPeerRole(groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> OCTToxGroupRole {
        return peerId == 0 ? .founder : listed.first { $0.peerId == peerId }?.role ?? .user
    }

    @objc(groupSavedPeerPublicKeyHexesForGroupNumber:error:)
    func groupSavedPeerPublicKeyHexes(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> [String] {
        return []
    }

    /// The group is connected; whether a text reaches anybody is the count of its peers (OCTGroupIsReadyToSend).
    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return 1
    }

    @objc(groupSendMessage:type:groupNumber:messageId:error:)
    func groupSendMessage(_ message: String,
                          type: OCTToxMessageType,
                          groupNumber: OCTToxGroupNumber,
                          messageId: UnsafeMutablePointer<UInt32>?,
                          error: NSErrorPointer) -> Bool {
        let id: UInt32 = locked {
            lastMessageId += 1
            sentTexts.append((message, lastMessageId))
            return lastMessageId
        }
        messageId?.pointee = id
        return true
    }

    /// The leave notice reaches nobody, so the leave is not deferred; anything else goes.
    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        return data != OCTSubmanagerGroupsImpl.groupLeaveNoticePacket()
    }

    @objc(groupSendCustomPrivatePacket:groupNumber:peerId:lossless:error:)
    func groupSendCustomPrivatePacket(_ data: Data, groupNumber: OCTToxGroupNumber, peerId: UInt32, lossless: Bool,
                                      error: NSErrorPointer) -> Bool {
        locked {
            privatePackets.append((peerId, data))
        }
        return true
    }

    /// The group stays in the bed's Tox, for the next membership.
    @objc(groupLeaveWithGroupNumber:partMessage:error:)
    func groupLeave(groupNumber: OCTToxGroupNumber, partMessage: String?, error: NSErrorPointer) -> Bool {
        locked {
            left = true
        }
        return true
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox; connected to
/// the network only when a test says so (the group sync and the backfill of the ledger wait for it).
private final class OwnKeysDataSource: NSObject {
    var connected = false
    private let tox: OwnKeysTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: OwnKeysTox, realmManager: OCTRealmManager) {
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

    /// No file storage: a group deleted or left here has no folder of files to take (#1757 asks the data source for
    /// one, as GroupTestProfile of GroupSelfNameTests answers it).
    @objc func managerGetFileStorage() -> NSObject? {
        return nil
    }
}

/// KHANDAQ (GRP-08 on iOS): what the rule of toxcore's pace was asked with, from the tox queue: locked.
private final class PaceAsks {
    private let lock = NSLock()
    private var asks: [(selfKey: String?, earlierKeys: [String])] = []

    func note(selfKey: String?, earlierKeys: [String]) {
        lock.lock()
        asks.append((selfKey, earlierKeys))
        lock.unlock()
    }

    var all: [(selfKey: String?, earlierKeys: [String])] {
        lock.lock()
        defer { lock.unlock() }
        return asks
    }
}
