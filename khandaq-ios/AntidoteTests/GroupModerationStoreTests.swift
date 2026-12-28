// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md sections 5, 8 and 10): a group's moderation in objcTox's groups submanager,
 with a profile of the test's own (GroupTestBed) and a stand-in for Tox (PhotoTox, keeping the packets of the
 moderation). A manager's entries come by either path and are kept in a row of the profile (rule 73), and the screens
 are told; an ordinary member's and an observer's are none. A ban of our own key leaves the group keeping its history,
 with the line of the ban, and refuses a join by its ID and an invitation until the group is deleted (rule 40);
 toxcore's removal of us leaves it with the line of the removal, which a join again takes (rule 39). Our ban is kept and
 sent, and its member removed in a step of its own (rule 8), refused to an ordinary member and while the group is not
 connected; a ban takes a member toxcore lists out of the list here at once, and removes nobody who is not online (rule
 43); a banned peer that joins gets its ban and is removed (rule 28); a peer made member gets the state (rule 24).
 The entries stay with a cleared history and with a group left keeping its history, and go with a group deleted (rule
 74); a group whose id is no chat id keeps nothing. What a deletion and a purge take goes from this device with the
 copy of a file and the notifications, at the moment of the action and in an answer up to the purge's time, ours too
 (rules 30, 31, 34 and 35, Q16); while a member is banned nothing they send live is taken but their own 01 42, which
 takes the copy of a file too (rules 32, 33 and 36). toxcore's removal of a member and a ban of them, ours or taken,
 forget when this device first saw them, which the long catch-up of a private group serves after (docs/NETWORK.md rule
 74); a quit does not, nor does an unban give it back.
 */
final class GroupModerationStoreTests: XCTestCase {
    private static let selfKey = String(repeating: "5E", count: 32)
    private static let moderatorKey = String(repeating: "22", count: 32)
    private static let memberKey = String(repeating: "44", count: 32)
    private static let observerKey = String(repeating: "66", count: 32)
    private static let founderKey = String(repeating: "88", count: 32)
    /// A key that no member of the bed has.
    private static let strangerKey = String(repeating: "C3", count: 32)
    /// The ids of a member's files.
    private static let fileIdHex = "C0FFEE00112233445566778899AABBCCDDEEFF00112233445566778899AABBCC"
    private static let whileFileIdHex = "D1D1D1D1" + String(repeating: "00", count: 28)
    private static let afterFileIdHex = "A2A2A2A2" + String(repeating: "00", count: 28)

    private var bed: GroupTestBed?
    private var members: MembersTox?
    private var dataSource: PhotoDataSource?
    private var groups: OCTSubmanagerGroupsImpl?
    private var observers: [NSObjectProtocol] = []
    /// The chats the screens were told of (octGroupPeersUpdated), in order.
    private var told: [String] = []
    /// What the screens and the notifications were told of messages that went, in order.
    private var removed: [(identifiers: [String], eventKeys: [String], chats: [String])] = []
    /// The folders of the copies of files the test made.
    private var folders: [URL] = []

    override func tearDown() {
        if let center = dataSource?.managerGetNotificationCenter() {
            observers.forEach { center.removeObserver($0) }
        }
        observers = []
        told = []
        removed = []
        folders.forEach { try? FileManager.default.removeItem(at: $0) }
        folders = []
        groups = nil
        dataSource = nil
        members = nil
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    // MARK: - What comes (rules 14, 15, 20 and 73)

    func testAManagersEntriesComeByEitherPathAndAreKeptInARowOfTheProfile() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        let row = try rowKey(bed)
        let now = UInt64(Date().timeIntervalSince1970)
        try watchPeersUpdated()
        let ban = ModerationClasses.entry.ban(key: key(Self.memberKey), at: now - 10)
        let purge = ModerationClasses.entry.purge(key: key(Self.memberKey), at: now - 5)

        // A moderator's ban, to the whole group; the founder's Delete all from, to us alone.
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: change([ban]))
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 4, data: change([purge]))
        XCTAssertEqual(try kept(row, in: bed), [ban.hex, purge.hex], "in ascending order of their bytes")
        XCTAssertTrue(groups.groupModerations.isBanned(key: Self.memberKey, chatId: chatIdHex))
        XCTAssertEqual(told, [bed.chat.uniqueIdentifier, bed.chat.uniqueIdentifier], "the screens of the group were not told")

        // An ordinary member's and an observer's are none, by either path.
        let stranger = ModerationClasses.entry.ban(key: key(Self.strangerKey), at: now)
        for peer: UInt32 in [2, 3] {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: peer, data: change([stranger]))
            groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: peer, data: change([stranger]))
        }
        XCTAssertEqual(try kept(row, in: bed).count, 2)
        XCTAssertFalse(groups.groupModerations.isBanned(key: Self.strangerKey, chatId: chatIdHex))
        XCTAssertEqual(told.count, 2)
        XCTAssertTrue(tox.group.isEmpty && tox.privates.isEmpty, "an ordinary member passed the entries on")

        // After a start of the app (a submanager of its own over the same profile) they are what the row holds.
        let again = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        again.setValue(try XCTUnwrap(dataSource), forKey: "dataSource")
        XCTAssertEqual(again.groupModerations.held(chatId: chatIdHex.lowercased()).map { $0.hex }, [ban.hex, purge.hex])
    }

    // MARK: - Our own device (rules 39 to 41)

    func testABanOfOurKeyLeavesTheGroupKeepingItsHistoryAndRefusesAJoinUntilItIsDeleted() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let api = try self.api()
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        let chatId = bed.chat.uniqueIdentifier
        let row = try rowKey(bed)
        XCTAssertNil(api.groupModerationLine(in: bed.chat), "a group that we are in has a line")
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: change([ModerationClasses.entry.ban(key: key(Self.selfKey), at: UInt64(Date().timeIntervalSince1970))]))
        XCTAssertEqual(bed.realmManager.groupOutLine(for: bed.chat), kOCTGroupModerationLineBanned)
        // The screens read it (rule 40): the line in place of the field.
        XCTAssertEqual(api.groupModerationLine(in: bed.chat), kOCTGroupModerationLineBanned)
        XCTAssertTrue(api.isGroupLeft(for: bed.chat), "the group that banned us was not left")
        XCTAssertEqual(bed.chat.groupNumber, -1)
        XCTAssertNotNil(bed.realmManager.ngcValue(forKey: row), "the group left lost its entries")
        XCTAssertTrue(groups.groupModerations.refusesJoin(chatId: chatIdHex.lowercased()))

        // By its ID, in either case, and by an invitation: refused, before toxcore is asked.
        for id in [chatIdHex, chatIdHex.lowercased()] {
            var error: NSError?
            XCTAssertEqual(api.joinGroup(withChatIdHex: id, peerName: "AZ iOS", password: nil, error: &error), kOCTToxGroupNumberFailure)
            XCTAssertEqual(error?.code, OCTToxErrorGroupJoin.banned.rawValue)
        }
        let invite = try XCTUnwrap(OCTNewMemberHistory.data(hex: chatIdHex)) + Data([0x01, 0x02])
        XCTAssertThrowsError(try api.acceptGroupInvite(fromFriendNumber: 0, invite: invite, groupName: "Group", password: nil)) {
            XCTAssertEqual(($0 as NSError).code, OCTToxErrorGroupInviteAccept.banned.rawValue)
        }
        XCTAssertTrue(api.isGroupLeft(for: bed.chat), "a join refused joined")
        XCTAssertEqual(bed.chat.groupNumber, -1)

        // Delete of the group lifts it: its line and its entries go with it, and a join by its ID goes to toxcore.
        api.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: false)
        XCTAssertTrue(bed.chat.isInvalidated)
        XCTAssertNil(api.groupModerationLine(in: bed.chat), "the chat deleted has a line")
        XCTAssertNil(bed.realmManager.ngcValue(forKey: "kqgroupout:" + (chatId ?? "")), "the line stayed")
        XCTAssertNil(bed.realmManager.ngcValue(forKey: row), "the entries stayed")
        XCTAssertFalse(groups.groupModerations.refusesJoin(chatId: chatIdHex))
        var error: NSError?
        let number = api.joinGroup(withChatIdHex: chatIdHex, peerName: "AZ iOS", password: nil, error: &error)
        XCTAssertNotEqual(number, kOCTToxGroupNumberFailure, "\(String(describing: error))")
    }

    func testToxcoresRemovalOfUsLeavesTheGroupWithItsLineAndAJoinAgainTakesIt() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let api = try self.api()
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        let chatId = bed.chat.uniqueIdentifier

        // Another member's removal, and one that names no peer, are not ours.
        groups.tox(tox, groupModerationWithGroupNumber: bed.group, sourcePeerId: 1, targetPeerId: 2, event: .kick)
        groups.tox(tox, groupModerationWithGroupNumber: bed.group, sourcePeerId: UInt32.max, targetPeerId: 0, event: .kick)
        XCTAssertNil(bed.realmManager.groupOutLine(for: bed.chat))
        XCTAssertNil(api.groupModerationLine(in: bed.chat))
        XCTAssertFalse(api.isGroupLeft(for: bed.chat))

        groups.tox(tox, groupModerationWithGroupNumber: bed.group, sourcePeerId: 1, targetPeerId: 0, event: .kick)
        XCTAssertEqual(bed.realmManager.groupOutLine(for: bed.chat), kOCTGroupModerationLineRemoved)
        // The screens read it (rule 39): the line in place of the field.
        XCTAssertEqual(api.groupModerationLine(in: bed.chat), kOCTGroupModerationLineRemoved)
        XCTAssertTrue(api.isGroupLeft(for: bed.chat), "the group that removed us was not left")
        XCTAssertFalse(groups.groupModerations.refusesJoin(chatId: chatIdHex), "a removal refuses a join")

        // In the group again by its ID: the same chat, ours again, and the line goes.
        var error: NSError?
        let number = api.joinGroup(withChatIdHex: chatIdHex, peerName: "AZ iOS", password: nil, error: &error)
        XCTAssertNotEqual(number, kOCTToxGroupNumberFailure, "\(String(describing: error))")
        let chat = try XCTUnwrap(bed.realmManager.chat(withGroupChatIdHex: chatIdHex))
        XCTAssertEqual(chat.uniqueIdentifier, chatId)
        XCTAssertFalse(api.isGroupLeft(for: chat))
        XCTAssertNil(bed.realmManager.groupOutLine(for: chat), "in the group again, the line of the removal stayed")
        XCTAssertNil(api.groupModerationLine(in: chat), "in the group again, the screens read a line")
    }

    // MARK: - An action made here (rules 1, 3, 8 and 23)

    func testOurBanIsKeptAndSentAndItsMemberRemovedInAStepOfItsOwn() throws {
        let (bed, tox, groups) = try start(selfRole: .founder)
        let members = try XCTUnwrap(self.members)
        let moderations = groups.groupModerations
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        let row = try rowKey(bed)
        try watchPeersUpdated()

        let ban = try action().ban(author: Self.memberKey)
        XCTAssertEqual(moderations.moderate(chatId: chatIdHex, action: ban), .done)
        XCTAssertTrue(moderations.isBanned(key: Self.memberKey, chatId: chatIdHex))
        XCTAssertEqual(tox.group.count, 1)
        let sent = ModerationClasses.rules.readEntries(try XCTUnwrap(tox.group.first))
        XCTAssertTrue(sent.change, "our action went without bit 0")
        XCTAssertEqual(sent.entries.compactMap { $0.entry?.hex }, try kept(row, in: bed))
        XCTAssertEqual(told, [bed.chat.uniqueIdentifier])
        XCTAssertEqual(members.kicked, [], "the removal is a step of its own")

        moderations.removeBanned(chatId: chatIdHex, action: ban)
        XCTAssertEqual(members.kicked, [2])

        // An ordinary member may not; nor a moderator while the group is not connected.
        tox.selfRole = .user
        XCTAssertEqual(moderations.moderate(chatId: chatIdHex, action: try action().purge(author: Self.memberKey)), .notAllowed)
        tox.selfRole = .moderator
        tox.connected = false
        XCTAssertEqual(moderations.moderate(chatId: chatIdHex, action: try action().purge(author: Self.memberKey)), .notConnected)
        XCTAssertEqual(tox.group.count, 1)
        XCTAssertEqual(try kept(row, in: bed).count, 1)
    }

    /// KHANDAQ (GRP-33, section 2): the calls of the moderation sheet reach this runtime: the role of a member by rule
    /// 1 and whether toxcore lists them, the action of Continue, and the removal of its bans in a step of its own. A
    /// chat of no group id has none of it.
    func testTheCallsOfTheSheetReachTheRuntimeOfTheGroup() throws {
        let (bed, tox, groups) = try start(selfRole: .moderator)
        let members = try XCTUnwrap(self.members)
        let api = try self.api()
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        let moderatorKey = String(repeating: "22", count: 32)

        XCTAssertEqual(api.groupModerationRole(ofMember: Self.memberKey, in: bed.chat), OCTToxGroupRole.user.rawValue)
        XCTAssertEqual(api.groupModerationRole(ofMember: moderatorKey.lowercased(), in: bed.chat),
                       OCTToxGroupRole.moderator.rawValue)
        XCTAssertEqual(api.groupModerationRole(ofMember: Self.strangerKey, in: bed.chat), OCTToxGroupRole.user.rawValue,
                       "one toxcore does not list, with no row kept, is a member")
        XCTAssertTrue(api.groupModerationLists(member: Self.memberKey.lowercased(), in: bed.chat))
        XCTAssertFalse(api.groupModerationLists(member: Self.strangerKey, in: bed.chat))

        let ban = try action().ban(author: Self.memberKey)
        XCTAssertEqual(api.groupModerate(ban, in: bed.chat), .done)
        XCTAssertTrue(groups.groupModerations.isBanned(key: Self.memberKey, chatId: chatIdHex))
        XCTAssertEqual(tox.group.count, 1, "the entry did not go to the group")
        XCTAssertEqual(members.kicked, [], "the removal is a step of its own")
        api.groupModerationRemoveBanned(ban, in: bed.chat)
        XCTAssertEqual(members.kicked, [2])

        // A moderator may not moderate a moderator (rule 1).
        XCTAssertEqual(api.groupModerate(try action().purge(author: moderatorKey), in: bed.chat), .notAllowed)
        XCTAssertEqual(tox.group.count, 1)

        // A chat of no group id: a member's role, nobody listed, nothing made.
        let bare = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        bare.isGroup = true
        bare.groupNumber = -1
        XCTAssertEqual(api.groupModerationRole(ofMember: Self.memberKey, in: bare), OCTToxGroupRole.user.rawValue)
        XCTAssertFalse(api.groupModerationLists(member: Self.memberKey, in: bare))
        XCTAssertEqual(api.groupModerate(try action().ban(author: Self.memberKey), in: bare), .notAllowed)
        XCTAssertEqual(tox.group.count, 1)
    }

    /// KHANDAQ (GRP-33, rule 43): a ban of a member that toxcore lists removes them: toxcore's removal, and they are
    /// out of the group's list here at once and after a refresh, as a removal from their menu takes them out.
    func testABanOfAMemberToxcoreListsTakesThemOutOfTheListAtOnceAndAfterARefresh() throws {
        let (bed, _, groups) = try start(selfRole: .moderator)
        let members = try XCTUnwrap(self.members)
        let api = try self.api()
        groups.refreshPeers(for: bed.chat)
        XCTAssertTrue(try listed(bed).contains(Self.memberKey), "the member was not in the list before the ban")

        let ban = try action().ban(author: Self.memberKey)
        XCTAssertEqual(api.groupModerate(ban, in: bed.chat), .done)
        api.groupModerationRemoveBanned(ban, in: bed.chat)
        XCTAssertEqual(members.kicked, [2])
        XCTAssertFalse(try listed(bed).contains(Self.memberKey), "the member banned was still in the list")
        groups.refreshPeers(for: bed.chat)
        XCTAssertFalse(try listed(bed).contains(Self.memberKey), "a refresh brought back the member banned")
    }

    /// KHANDAQ (GRP-33, rule 43): a ban removes a member only while toxcore lists them. A member who is not online has
    /// no peer number: nobody is removed, and they stay in the list here, offline, with their ban held.
    func testABanOfAMemberWhoIsNotOnlineRemovesNobody() throws {
        let (bed, _, groups) = try start(selfRole: .moderator)
        let members = try XCTUnwrap(self.members)
        let api = try self.api()
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        let away = String(repeating: "B1", count: 32)
        let role = NSNumber(value: OCTToxGroupRole.user.rawValue)
        bed.realmManager.rememberGroupMembers([["publicKeyHex": away, "name": "Bilal", "role": role, "online": true]],
                                              for: bed.chat, at: Date().timeIntervalSince1970 - 3600)
        groups.refreshPeers(for: bed.chat)
        XCTAssertTrue(try listed(bed).contains(away), "the member who is not online was not in the list")

        let ban = try action().ban(author: away)
        XCTAssertEqual(api.groupModerate(ban, in: bed.chat), .done)
        api.groupModerationRemoveBanned(ban, in: bed.chat)
        XCTAssertEqual(members.kicked, [], "a member toxcore does not list was removed")
        XCTAssertTrue(groups.groupModerations.isBanned(key: away, chatId: chatIdHex))
        XCTAssertTrue(try listed(bed).contains(away), "the ban took a member who is not online out of the list")
        groups.refreshPeers(for: bed.chat)
        XCTAssertTrue(try listed(bed).contains(away))
    }

    /// KHANDAQ (GRP-33, rules 43, 44 and 52): the calls of the member's menu, of the settings and of the ban list reach
    /// this runtime: the bans held, the newest first; whether a key of any case is banned here; and the founder's word,
    /// which stands for no group of this bed, so that an ask of the founder fails, told on the main queue after the
    /// call. A chat of no group id has none of it.
    func testTheCallsOfTheMenuAndOfTheBanListReachTheRuntimeOfTheGroup() throws {
        let (bed, tox, groups) = try start(selfRole: .moderator)
        let api = try self.api()
        let now = UInt64(Date().timeIntervalSince1970)
        XCTAssertEqual(api.groupModerationBans(in: bed.chat).count, 0)
        XCTAssertFalse(api.groupModerationBanned(member: Self.memberKey, in: bed.chat))

        // The founder's bans: an older one of a key no member has, a newer one of a member.
        let older = ModerationClasses.entry.ban(key: key(Self.strangerKey), at: now - 20)
        let newer = ModerationClasses.entry.ban(key: key(Self.memberKey), at: now - 10)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 4, data: change([older, newer]))
        XCTAssertEqual(api.groupModerationBans(in: bed.chat).map { $0.keyHex }, [Self.memberKey, Self.strangerKey],
                       "not the newest first")
        XCTAssertEqual(api.groupModerationBans(in: bed.chat).map { $0.at }, [now - 10, now - 20])
        XCTAssertTrue(api.groupModerationBanned(member: Self.memberKey.lowercased(), in: bed.chat))
        XCTAssertTrue(api.groupModerationBanned(member: Self.strangerKey, in: bed.chat))
        XCTAssertFalse(api.groupModerationBanned(member: Self.observerKey, in: bed.chat))

        XCTAssertFalse(api.groupFounderWordStands(in: bed.chat))
        var outcomes: [OCTGroupFounderWordOutcome] = []
        api.groupAskFounder(toGive: .moderator, member: Self.memberKey, in: bed.chat) { outcomes.append($0) }
        XCTAssertEqual(outcomes, [], "the answer was told inside the call")
        runMainQueue()
        XCTAssertEqual(outcomes, [.failed])

        // A chat of no group id.
        let bare = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        bare.isGroup = true
        bare.groupNumber = -1
        XCTAssertEqual(api.groupModerationBans(in: bare).count, 0)
        XCTAssertFalse(api.groupModerationBanned(member: Self.memberKey, in: bare))
        XCTAssertFalse(api.groupFounderWordStands(in: bare))
        api.groupAskFounder(toGive: .user, member: Self.memberKey, in: bare) { outcomes.append($0) }
        runMainQueue()
        XCTAssertEqual(outcomes, [.failed, .failed])
    }

    // MARK: - A peer that joins (rules 24 and 28)

    func testABannedPeerThatJoinsGetsItsBanAtOnceAndIsRemoved() throws {
        let (bed, tox, groups) = try start(selfRole: .founder)
        let members = try XCTUnwrap(self.members)
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        let newcomer = String(repeating: "A5", count: 32)
        XCTAssertEqual(groups.groupModerations.moderate(chatId: chatIdHex, action: try action().ban(author: newcomer)), .done)

        members.peers.append(peer(5, "A5", "Newcomer"))
        groups.tox(tox, groupPeerJoinWithGroupNumber: bed.group, peerId: 5)
        XCTAssertEqual(tox.privates.map { $0.peer }, [5], "the ban did not go at once")
        let read = ModerationClasses.rules.readEntries(try XCTUnwrap(tox.privates.first).packet)
        XCTAssertEqual(read.entries.compactMap { $0.entry?.keyHex }, [newcomer])
        XCTAssertFalse(read.change)
        XCTAssertEqual(members.kicked, [])

        // The founder removes it 3 s after the join, its ban sent again right before; the state may follow from 5 s.
        wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in members.kicked == [5] }, object: nil)], timeout: 8)
        let bans = tox.privates.filter { $0.packet.count > 7 && $0.packet[7] == UInt8(kOCTGroupModerationPacketEntries) }
        XCTAssertEqual(bans.map { $0.peer }, [5, 5])
    }

    func testAPeerMadeMemberGetsTheStateFrom5To11SLater() throws {
        let (bed, tox, groups) = try start(selfRole: .founder)
        let members = try XCTUnwrap(self.members)
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        XCTAssertEqual(groups.groupModerations.moderate(chatId: chatIdHex, action: try action().ban(author: Self.strangerKey)), .done)

        // The observer made member.
        members.peers = members.peers.map { $0.peerId == 3 ? peer(3, "66", "Reader", role: .user) : $0 }
        groups.tox(tox, groupModerationWithGroupNumber: bed.group, sourcePeerId: 0, targetPeerId: 3, event: .user)
        XCTAssertTrue(tox.privates.isEmpty, "the state went before its 5 s")
        wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in !tox.privates.isEmpty }, object: nil)], timeout: 13)
        XCTAssertEqual(tox.privates.map { $0.peer }, [3])
        let state = ModerationClasses.rules.readState(try XCTUnwrap(tox.privates.first).packet)
        XCTAssertEqual(state.kind, OCTGroupModerationStateKind.state.rawValue)
        XCTAssertEqual(state.count, 1)
        XCTAssertEqual(members.kicked, [], "a peer made member is not removed (rule 28)")
    }

    // MARK: - Gone with the group (rule 74)

    func testTheEntriesStayWithAClearedHistoryAndAGroupLeftAndGoWithAGroupDeleted() throws {
        let (bed, _, groups) = try start(selfRole: .founder)
        let api = try self.api()
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        let row = try rowKey(bed)
        XCTAssertEqual(groups.groupModerations.moderate(chatId: chatIdHex, action: try action().ban(author: Self.memberKey)), .done)
        XCTAssertNotNil(bed.realmManager.ngcValue(forKey: row))

        api.removeAllMessages(in: bed.chat, removeChat: false, leaveGroup: false)
        XCTAssertNotNil(bed.realmManager.ngcValue(forKey: row), "a cleared history took the entries")
        try api.leaveGroupKeepingHistory(in: bed.chat)
        XCTAssertNotNil(bed.realmManager.ngcValue(forKey: row), "a group left keeping its history lost its entries")
        XCTAssertTrue(groups.groupModerations.isBanned(key: Self.memberKey, chatId: chatIdHex))
        XCTAssertNil(bed.realmManager.groupOutLine(for: bed.chat), "a leave of our own said a line")

        api.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: false)
        XCTAssertTrue(bed.chat.isInvalidated)
        XCTAssertNil(bed.realmManager.ngcValue(forKey: row), "a group deleted left its entries")
        XCTAssertFalse(groups.groupModerations.isBanned(key: Self.memberKey, chatId: chatIdHex))
    }

    // MARK: - A chat id alone

    func testAGroupWhoseIdIsNoChatIdKeepsNothing() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        tox.chatIdOverride = "../x"
        let packet = change([ModerationClasses.entry.ban(key: key(Self.memberKey), at: UInt64(Date().timeIntervalSince1970))])
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 4, data: packet)
        groups.tox(tox, groupModerationWithGroupNumber: bed.group, sourcePeerId: 1, targetPeerId: 0, event: .kick)
        XCTAssertEqual(bed.realmManager.ngcValues(withKeyPrefix: ModerationClasses.runtime.rowPrefix()), [:])
        XCTAssertEqual(bed.realmManager.ngcValues(withKeyPrefix: "kqgroupout:"), [:])
        XCTAssertTrue(tox.group.isEmpty && tox.privates.isEmpty)
    }

    // MARK: - What the entries take and keep out (rules 30 to 36, Q16)

    /// A moderator's deletion takes the text and the file it names from this device, as their author's own 01 42 does,
    /// and more (Q16): the copy of the file the app keeps goes from the disk, and the screens and the notifications are
    /// told by the events the app keyed them with. A text of the same id of another member stays, as do the author's
    /// other text and their message private to the group; no line is said (rule 35).
    func testADeletionTakesTheTextAndTheFileItNamesWithTheCopyOfTheFile() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let now = Date().timeIntervalSince1970
        groups.tox(tox, groupMessage: "Salam", type: .normal, groupNumber: bed.group, peerId: 2, messageId: 0x11)
        groups.tox(tox, groupMessage: "Salam too", type: .normal, groupNumber: bed.group, peerId: 4, messageId: 0x11)
        let text = try XCTUnwrap(try row(withText: "Salam", in: bed), "the member's text did not come")
        let another = try XCTUnwrap(try row(withText: "Salam too", in: bed), "the founder's text did not come")
        let other = try theirSyncedText("Another", textId: 0x12, author: Self.memberKey, at: now - 60, in: bed)
        let privately = try XCTUnwrap(bed.realmManager.addGroupPrivateMessage(
            withText: "Between us", type: .normal, chat: bed.chat, peerId: 2, peerName: "Member", counterpartyId: 2,
            counterpartyPubkey: Self.memberKey.lowercased(), messageId: 0x11, isOutgoing: false))
        let (file, path) = try theirFile("walk.jpg", fileIdHex: Self.fileIdHex, author: Self.memberKey, at: now - 50, in: bed)
        let gone = [text.uniqueIdentifier, file.uniqueIdentifier].compactMap { $0 }
        let lines = try lineCount(in: bed)
        try watchRemoved()

        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: change([
            ModerationClasses.entry.deletionOfText(key: key(Self.memberKey), at: UInt64(now), textId: 0x11),
            ModerationClasses.entry.deletionOfFile(key: key(Self.memberKey), at: UInt64(now), fileId: key(Self.fileIdHex)),
        ]))
        XCTAssertTrue(text.isInvalidated, "the text the deletion names stayed")
        XCTAssertTrue(file.isInvalidated, "the file the deletion names stayed")
        XCTAssertFalse(FileManager.default.fileExists(atPath: path), "the copy of the file stayed on the disk")
        XCTAssertFalse(another.isInvalidated, "a text of the same id of another member went")
        XCTAssertFalse(other.isInvalidated, "another text of the author went")
        XCTAssertFalse(privately.isInvalidated, "a message private to the group went")
        XCTAssertEqual(Set(removed.flatMap { $0.identifiers }), Set(gone), "the screens were not told of the rows")
        XCTAssertEqual(Set(removed.flatMap { $0.eventKeys }), ["gt:00000011:" + Self.memberKey, "gf:" + Self.fileIdHex],
                       "the notifications of the rows stayed")
        XCTAssertEqual(Set(removed.flatMap { $0.chats }), [try XCTUnwrap(bed.chat.uniqueIdentifier)])
        XCTAssertEqual(try lineCount(in: bed), lines, "a line was said (rule 35)")
    }

    /// A purge taken in an answer takes the messages of its author whose time as the chat shows it is at most its own,
    /// a file's copy too; one taken at the moment of the action (bit 0) takes every one held, a later one too (rule 31).
    /// A purge of our own key takes ours (rule 34); another member's messages stay.
    func testAPurgeTakesUpToItsTimeInAnAnswerAndEveryMessageAtItsMoment() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let now = Date().timeIntervalSince1970
        let early = try theirSyncedText("Early", textId: 0x21, author: Self.memberKey, at: now - 600, in: bed)
        let late = try theirSyncedText("Late", textId: 0x22, author: Self.memberKey, at: now - 60, in: bed)
        let (file, path) = try theirFile("early.jpg", fileIdHex: Self.fileIdHex, author: Self.memberKey, at: now - 500, in: bed)
        let readers = try theirSyncedText("Read", textId: 0x23, author: Self.observerKey, at: now - 600, in: bed)
        let ours = try XCTUnwrap(bed.realmManager.addGroupMessage(withText: "Ours", type: .normal, chat: bed.chat, peerId: 0,
                                                                  peerName: "", messageId: 0x31))
        XCTAssertTrue(ours.isOutgoing())
        try watchRemoved()

        // In an answer (no bit 0), up to five minutes ago.
        let answer = ModerationClasses.entry.purge(key: key(Self.memberKey), at: UInt64(now) - 300)
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 1,
                   data: ModerationClasses.rules.entriesPacket(flags: 0, entries: [answer]))
        XCTAssertTrue(groups.groupModerations.held(chatId: try XCTUnwrap(bed.chat.groupChatIdHex)).contains { $0.hex == answer.hex })
        XCTAssertTrue(early.isInvalidated, "a message up to the purge's time stayed")
        XCTAssertTrue(file.isInvalidated, "a file up to the purge's time stayed")
        XCTAssertFalse(FileManager.default.fileExists(atPath: path), "the copy of its file stayed on the disk")
        XCTAssertFalse(late.isInvalidated, "a purge taken in an answer took a message after its time")

        // At the moment of the action a later purge takes the rest.
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: change([ModerationClasses.entry.purge(key: key(Self.memberKey), at: UInt64(now) - 200)]))
        XCTAssertTrue(late.isInvalidated, "a purge at its moment left a message of its author")
        XCTAssertFalse(ours.isInvalidated, "a purge of a member took ours")

        // Ours, by a purge of our key.
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: change([ModerationClasses.entry.purge(key: key(Self.selfKey), at: UInt64(now))]))
        XCTAssertTrue(ours.isInvalidated, "a purge of our key left our message (rule 34)")
        XCTAssertFalse(readers.isInvalidated, "another member's message went")
        XCTAssertEqual(removed.count, 3, "the screens were not told once for each entry that took rows")
    }

    /// While a member is banned here nothing they send live is taken: a text, whose notification from a push preview
    /// goes; an edit; a reaction; a file of one packet, which gets no row. What they wrote before the ban stays (rule
    /// 32), and their own 01 42 of it is taken, with the copy of its file (Q16). Unbanned, all of it is taken again
    /// (rule 33).
    func testWhileAMemberIsBannedNothingTheySendLiveIsTakenButTheirOwnDelete() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        // Every file waits for a tap: its row comes at its offer.
        let api = try self.api()
        api.groupFileComesByItself = { _, _, _ in false }
        let now = Date().timeIntervalSince1970
        groups.tox(tox, groupMessage: "Before the ban", type: .normal, groupNumber: bed.group, peerId: 2, messageId: 0x41)
        let before = try XCTUnwrap(try row(withText: "Before the ban", in: bed), "the member's text did not come")
        let (file, path) = try theirFile("before.jpg", fileIdHex: Self.fileIdHex, author: Self.memberKey, at: now - 30, in: bed)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: change([ModerationClasses.entry.ban(key: key(Self.memberKey), at: UInt64(now) - 1)]))
        XCTAssertTrue(groups.groupModerations.isBanned(key: Self.memberKey, chatId: try XCTUnwrap(bed.chat.groupChatIdHex)))
        XCTAssertFalse(before.isInvalidated, "a ban took what the member wrote before it")
        XCTAssertFalse(file.isInvalidated, "a ban took what the member sent before it")
        try watchRemoved()

        groups.tox(tox, groupMessage: "While banned", type: .normal, groupNumber: bed.group, peerId: 2, messageId: 0x42)
        XCTAssertNil(try row(withText: "While banned", in: bed), "a text of a member banned here was taken")
        XCTAssertEqual(removed.last?.eventKeys, ["gt:00000042:" + Self.memberKey], "its notification stayed")
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 2,
                   data: editPacket(textId: 0x41, at: UInt32(now), text: "Edited while banned"))
        XCTAssertEqual(before.messageText?.text, "Before the ban", "an edit of a member banned here was taken")
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 2,
                   data: reactionPacket(textId: 0x41, author: Self.memberKey, emoji: "👍", at: UInt32(now)))
        XCTAssertNil(before.reactionsJSON, "a reaction of a member banned here was taken")
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 2,
                   data: singleFilePacket(fileIdHex: Self.whileFileIdHex, name: "while.jpg"))
        XCTAssertEqual(try fileRowCount(Self.whileFileIdHex, in: bed), 0, "a file of a member banned here got a row")
        XCTAssertEqual(removed.last?.eventKeys, ["gf:" + Self.whileFileIdHex], "its notification stayed")

        // Their own 01 42 of their file from before the ban: taken, with its copy.
        let fileRow = try XCTUnwrap(file.uniqueIdentifier)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 2, data: deleteFilePacket(Self.fileIdHex))
        XCTAssertTrue(file.isInvalidated, "their own 01 42 of a message of their own was not taken")
        XCTAssertFalse(FileManager.default.fileExists(atPath: path), "their own 01 42 left the copy of the file (Q16)")
        XCTAssertEqual(removed.last?.identifiers, [fileRow], "the screens were not told of their own 01 42")
        XCTAssertEqual(removed.last?.eventKeys, ["gf:" + Self.fileIdHex], "the notification of the file stayed (Q16)")

        // Unbanned: a text, an edit, a reaction and a file are taken again.
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: change([ModerationClasses.entry.unban(key: key(Self.memberKey), at: UInt64(now))]))
        groups.tox(tox, groupMessage: "After the unban", type: .normal, groupNumber: bed.group, peerId: 2, messageId: 0x43)
        XCTAssertNotNil(try row(withText: "After the unban", in: bed), "a text of a member unbanned was not taken")
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 2,
                   data: editPacket(textId: 0x41, at: UInt32(now) + 1, text: "Edited after the unban"))
        XCTAssertEqual(before.messageText?.text, "Edited after the unban")
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 2,
                   data: reactionPacket(textId: 0x41, author: Self.memberKey, emoji: "👍", at: UInt32(now) + 1))
        XCTAssertNotNil(before.reactionsJSON, "a reaction of a member unbanned was not taken")
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 2,
                   data: singleFilePacket(fileIdHex: Self.afterFileIdHex, name: "after.jpg"))
        XCTAssertEqual(try fileRowCount(Self.afterFileIdHex, in: bed), 1, "a file of a member unbanned got no row")
    }

    // MARK: - History (rules 36 and 37)

    /// The history sync of the group asks the entries of a file of the history before it keeps anything of it
    /// (OCTNgcGroupHistSync fileKeptOutBlock, which the submanager sets): one its author wrote after their ban, or one
    /// a deletion names, is kept out; one written before the ban, another of theirs and one of no key are not.
    func testTheHistorySyncAsksTheEntriesOfAFileOfTheHistoryBeforeItKeepsIt() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let b = UInt64(Date().timeIntervalSince1970) - 600
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: change([
            ModerationClasses.entry.ban(key: key(Self.memberKey), at: b),
            ModerationClasses.entry.deletionOfFile(key: key(Self.observerKey), at: b, fileId: key(Self.fileIdHex)),
        ]))
        XCTAssertEqual(groups.groupModerations.held(chatId: try XCTUnwrap(bed.chat.groupChatIdHex)).count, 2)

        groups.setupHistSyncIfNeeded()
        let histSync = try XCTUnwrap(groups.value(forKey: "histSync") as? NSObject, "the group's history sync is not set up")
        let block = try XCTUnwrap(histSync.value(forKey: "fileKeptOutBlock"),
                                  "the history sync asks nothing of a file of the history")
        let keptOut = unsafeBitCast(block as AnyObject, to: ModerationFileKeptOut.self)
        let chat: OCTChat = bed.chat
        XCTAssertTrue(keptOut(chat, Self.memberKey as NSString, Self.afterFileIdHex as NSString, b + 60),
                      "a file its author wrote after their ban")
        XCTAssertTrue(keptOut(chat, Self.memberKey.lowercased() as NSString, Self.afterFileIdHex.lowercased() as NSString,
                              b + 60), "the key and the id in lower case")
        XCTAssertFalse(keptOut(chat, Self.memberKey as NSString, Self.afterFileIdHex as NSString, b - 60),
                       "a file written before the ban (rule 32)")
        XCTAssertTrue(keptOut(chat, Self.observerKey as NSString, Self.fileIdHex as NSString, b - 60),
                      "a file a deletion names")
        XCTAssertFalse(keptOut(chat, Self.observerKey as NSString, Self.whileFileIdHex as NSString, b + 60),
                       "another file of the same member")
        XCTAssertFalse(keptOut(chat, nil, Self.afterFileIdHex as NSString, b + 60), "a file of no author's key")
    }

    /// A text of the history (01 02) is not stored when the entries keep it out by the time its author's app wrote for
    /// it: one written after its author's ban, one up to a purge of its author, a key no member has now. One written
    /// before the ban, and one after the purge, are (rules 31, 32 and 36). The group is public: the 130 minutes are
    /// taken in a public group only (docs/DESIGN-history-new-members.md rule 38), and no row of another one comes
    /// as far as the entries.
    func testATextOfTheHistoryIsStoredOrNotByTheTimeItsAuthorWroteIt() throws {
        let (bed, tox, groups) = try start(selfRole: .user, privacy: .public)
        let b = UInt64(Date().timeIntervalSince1970) - 1_800
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: change([
            ModerationClasses.entry.ban(key: key(Self.memberKey), at: b),
            ModerationClasses.entry.purge(key: key(Self.strangerKey), at: b),
        ]))
        groups.setupHistSyncIfNeeded()

        let texts: [(id: UInt32, author: String, at: UInt64, words: String)] = [
            (0x71, Self.memberKey, b - 60, "Written before the ban"),
            (0x72, Self.memberKey, b + 60, "Written after the ban"),
            (0x73, Self.strangerKey, b, "Written up to the purge"),
            (0x74, Self.strangerKey, b + 60, "Written after the purge"),
        ]
        for text in texts {
            groups.histSync.handleIncomingPrivatePacket(withGroupNumber: bed.group, peerId: 4,
                                                        data: historyPacket(id: text.id, author: text.author,
                                                                            at: UInt32(text.at), text: text.words))
        }

        XCTAssertNotNil(try row(withText: "Written before the ban", in: bed), "a text written before the ban was not stored")
        XCTAssertNil(try row(withText: "Written after the ban", in: bed), "a text written after its author's ban was stored")
        XCTAssertNil(try row(withText: "Written up to the purge", in: bed), "a text up to its author's purge was stored")
        XCTAssertNotNil(try row(withText: "Written after the purge", in: bed), "a text after the purge was not stored")
    }

    /// The 130 minutes serve no row the entries keep out, one stored before its entry came too (rule 37): a text its
    /// author wrote after their ban, which came live before the ban did. One written before the ban, the founder's and
    /// ours go.
    func testThe130MinutesServeNoRowTheEntriesKeepOutOneStoredBeforeThemToo() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let now = Date().timeIntervalSince1970
        groups.tox(tox, groupMessage: "Before the ban", type: .normal, groupNumber: bed.group, peerId: 2, messageId: 0x81)
        let early = try XCTUnwrap(try row(withText: "Before the ban", in: bed), "the member's text did not come")
        bed.realmManager.update(early, with: { ($0 as AnyObject).setValue(now - 1_200, forKey: "dateInterval") })
        groups.tox(tox, groupMessage: "After the ban", type: .normal, groupNumber: bed.group, peerId: 2, messageId: 0x82)
        groups.tox(tox, groupMessage: "The founder's", type: .normal, groupNumber: bed.group, peerId: 4, messageId: 0x83)
        _ = try XCTUnwrap(bed.realmManager.addGroupMessage(withText: "Ours", type: .normal, chat: bed.chat, peerId: 0,
                                                           peerName: "", messageId: 0x84))
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: change([ModerationClasses.entry.ban(key: key(Self.memberKey), at: UInt64(now) - 600)]))
        XCTAssertNotNil(try row(withText: "After the ban", in: bed), "a ban took a row (rule 32)")

        groups.setupHistSyncIfNeeded()
        let serve = try XCTUnwrap(groups.histSync.historySyncPacketsForGroupBlock, "no serve of the 130 minutes")
        let served = serve(bed.group, 3).compactMap { Self.historyText($0.packet) }
        XCTAssertEqual(Set(served), ["Before the ban", "The founder's", "Ours"])
        XCTAssertEqual(served.count, 3, "a row went twice")
    }

    /// The 130 minutes send no record (02 53) of a file the entries keep out, one stored before its entry came too
    /// (rule 37): a file its author sent after their ban, which came live before the ban did. Their file sent before
    /// the ban has its record. Both are of more than one packet, so that a record goes unsigned.
    func testThe130MinutesSendNoRecordOfAFileTheEntriesKeepOut() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let now = Date().timeIntervalSince1970
        _ = try theirFile("before.pdf", fileIdHex: Self.fileIdHex, author: Self.memberKey, at: now - 1_200,
                          size: 900_000, in: bed)
        _ = try theirFile("after.pdf", fileIdHex: Self.afterFileIdHex, author: Self.memberKey, at: now - 60,
                          size: 900_000, in: bed)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: change([ModerationClasses.entry.ban(key: key(Self.memberKey), at: UInt64(now) - 600)]))

        groups.setupHistSyncIfNeeded()
        let serve = try XCTUnwrap(groups.histSync.historySyncPacketsForGroupBlock, "no serve of the 130 minutes")
        let records = serve(bed.group, 3).compactMap { OCTGroupFileRecord.read($0.packet)?.fileIdHex.uppercased() }
        XCTAssertEqual(records, [Self.fileIdHex], "a record of a file its author sent after their ban went, or none of"
                                                  + " the file sent before it")
    }

    /// A new member's session serves no row the entries keep out: it counts for nothing (deleted), its file has no
    /// record, and the server's checks as each row and each record goes, which the submanager gives it, say so too.
    func testANewMembersSessionServesNoRowTheEntriesKeepOut() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let now = Date().timeIntervalSince1970
        groups.tox(tox, groupMessage: "After the ban", type: .normal, groupNumber: bed.group, peerId: 2, messageId: 0x91)
        groups.tox(tox, groupMessage: "The founder's", type: .normal, groupNumber: bed.group, peerId: 4, messageId: 0x92)
        _ = try theirFile("after.pdf", fileIdHex: Self.afterFileIdHex, author: Self.memberKey, at: now - 60, in: bed)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: change([ModerationClasses.entry.ban(key: key(Self.memberKey), at: UInt64(now) - 600)]))

        groups.setupHistSyncIfNeeded()
        groups.setupNewMemberHistoryIfNeeded()
        let server = try XCTUnwrap(groups.memberHistoryServer, "no server of the history of new members")
        // Read through the runtime: what the blocks hand over is of the app's copy of the classes.
        let rowsBlock = unsafeBitCast(try XCTUnwrap(server.value(forKey: "rowsBlock") as AnyObject?), to: SessionRows.self)
        let raw = rowsBlock(bed.group, UInt64(now) - 3_600)
        let rows = (0 ..< raw.count).map { unsafeBitCast(raw.object(at: $0) as AnyObject, to: OCTNewMemberHistoryRow.self) }
        let items = rows.compactMap { $0.tag.map { unsafeBitCast($0 as AnyObject, to: OCTNewMemberHistoryServeItem.self) } }
        XCTAssertEqual(items.count, rows.count, "a row of the session has no item")
        func sessionRow(_ id: String?) throws -> (OCTNewMemberHistoryRow, OCTNewMemberHistoryServeItem) {
            let id = try XCTUnwrap(id, "no such row here")
            let at = try XCTUnwrap(items.firstIndex { $0.messageId == id || $0.msgIdHex == id }, "no row of the session")
            return (rows[at], items[at])
        }
        let after = try sessionRow(try row(withText: "After the ban", in: bed)?.uniqueIdentifier)
        let founders = try sessionRow(try row(withText: "The founder's", in: bed)?.uniqueIdentifier)
        let file = try sessionRow(Self.afterFileIdHex)
        XCTAssertTrue(after.0.deleted, "a text written after its author's ban counts")
        XCTAssertEqual(after.1.textId, 0x91)
        XCTAssertEqual(after.1.authorKey, Self.memberKey)
        XCTAssertFalse(founders.0.deleted)
        XCTAssertTrue(file.0.deleted, "a file sent after its author's ban counts")
        XCTAssertNil(file.1.recordFile, "a file sent after its author's ban has a record")

        let serves = unsafeBitCast(try XCTUnwrap(server.value(forKey: "servesItemBlock") as AnyObject?,
                                                 "the server asks nothing of a row as it goes"), to: SessionServesItem.self)
        XCTAssertFalse(serves(bed.group, after.1))
        XCTAssertFalse(serves(bed.group, file.1))
        XCTAssertTrue(serves(bed.group, founders.1))
        let records = unsafeBitCast(try XCTUnwrap(server.value(forKey: "servedRecordsBlock") as AnyObject?,
                                                  "the server asks nothing of a record as it goes"),
                                    to: SessionServedRecords.self)
        let fileClass = try GroupTestBed.appClass("OCTGroupFileRecordFile", as: OCTGroupFileRecordFile.Type.self)
        let theirs = fileClass.init()
        theirs.authorKey = key(Self.memberKey)
        theirs.fileId = key(Self.afterFileIdHex)
        theirs.sentTs = UInt64(now) - 60
        let earlier = fileClass.init()
        earlier.authorKey = key(Self.memberKey)
        earlier.fileId = key(Self.whileFileIdHex)
        earlier.sentTs = UInt64(now) - 1_200
        let kept = records(bed.group, [theirs, earlier] as NSArray)
        XCTAssertEqual((0 ..< kept.count).map { unsafeBitCast(kept.object(at: $0) as AnyObject, to: OCTGroupFileRecordFile.self).fileId },
                       [earlier.fileId], "a record of a file sent after its author's ban goes")
    }

    /// A member's file this device holds is not served to a member that asks it alone (02 54) when the entries keep it
    /// out: it reads as a file deleted here (OCTGroupFileHolderFile deleted). One sent before the ban is served.
    func testAFileThisDeviceHoldsIsNotServedWhenTheEntriesKeepItOut() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let now = Date().timeIntervalSince1970
        _ = try theirFile("after.pdf", fileIdHex: Self.afterFileIdHex, author: Self.memberKey, at: now - 60, in: bed)
        _ = try theirFile("before.pdf", fileIdHex: Self.whileFileIdHex, author: Self.memberKey, at: now - 1_200, in: bed)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: change([ModerationClasses.entry.ban(key: key(Self.memberKey), at: UInt64(now) - 600)]))

        // The submanager is of the app's copy of objcTox: asked through the runtime, not cast.
        let selector = #selector(OCTGroupFileHolderDevice.holderFile(groupNumber:fileIdHex:nowMs:))
        XCTAssertTrue((groups as AnyObject).responds(to: selector), "the submanager holds no files")
        let device = unsafeBitCast(groups as AnyObject, to: OCTGroupFileHolderDevice.self)
        let nowMs = UInt64(now * 1000)
        XCTAssertEqual(device.holderFile(groupNumber: bed.group, fileIdHex: Self.afterFileIdHex, nowMs: nowMs)?.deleted, true,
                       "a file sent after its author's ban is served")
        XCTAssertEqual(device.holderFile(groupNumber: bed.group, fileIdHex: Self.whileFileIdHex, nowMs: nowMs)?.deleted, false,
                       "a file sent before the ban is not served (rule 32)")
    }

    // MARK: - The first sight of a member (docs/NETWORK.md rule 74, GRP-36)

    /// When this device first saw a member in the group, which the long catch-up of a private group serves after, is
    /// forgotten so that its next sight is its first: as toxcore says it removed the member (its event of a kick,
    /// told while toxcore still lists the member, then the exit of its peer), at a ban of ours and at a ban a
    /// manager's entries bring. Not at an exit that is a quit, and an unban gives nothing back.
    func testTheFirstSightOfAMemberGoesAtARemovalAndABanButNotAtAQuit() throws {
        let (bed, tox, groups) = try start(selfRole: .moderator)
        let members = try XCTUnwrap(self.members)
        let api = try self.api()
        let now = Date().timeIntervalSince1970
        let role = NSNumber(value: OCTToxGroupRole.user.rawValue)
        func see(_ key: String, at time: TimeInterval) {
            bed.realmManager.rememberGroupMembers([["publicKeyHex": key, "name": "Member", "role": role,
                                                    "online": true]], for: bed.chat, at: time)
        }
        func firstSight(_ key: String) -> TimeInterval {
            return bed.realmManager.groupMemberFirstSeen(chat: bed.chat, key: key)
        }
        let seen = now - 8 * 3600
        for key in [Self.moderatorKey, Self.memberKey, Self.observerKey, Self.founderKey] {
            see(key, at: seen)
        }
        // The keys of the peers as toxcore lists them now.
        groups.refreshPeers(for: bed.chat)
        XCTAssertEqual(firstSight(Self.observerKey), seen)

        // A quit: the member comes back with its key.
        groups.tox(tox, groupPeerExitWithGroupNumber: bed.group, peerId: 3, exitType: .quit, name: "Reader",
                   partMessage: nil)
        XCTAssertEqual(firstSight(Self.observerKey), seen, "a quit forgot the first sight")

        // The moderator removes the member. toxcore tells its event while it still lists the peer, online, and drops
        // the peer with an exit of a kick after: the first sight goes at the event, so that an exit that never comes
        // leaves no moment of the removal for it.
        groups.tox(tox, groupModerationWithGroupNumber: bed.group, sourcePeerId: 1, targetPeerId: 2, event: .kick)
        XCTAssertEqual(firstSight(Self.memberKey), 0, "a removal kept the first sight, or the list set it again")
        members.peers.removeAll { $0.peerId == 2 }
        groups.tox(tox, groupPeerExitWithGroupNumber: bed.group, peerId: 2, exitType: .kick, name: "Member",
                   partMessage: nil)
        XCTAssertEqual(firstSight(Self.memberKey), 0, "the exit of the removed member gave its first sight back")
        see(Self.memberKey, at: now - 60)
        XCTAssertEqual(firstSight(Self.memberKey), now - 60, "the next sight after a removal was not the first")

        // Our ban of the observer, then our unban.
        XCTAssertEqual(api.groupModerate(try action().ban(author: Self.observerKey), in: bed.chat), .done)
        XCTAssertEqual(firstSight(Self.observerKey), 0, "a ban of ours kept the first sight")
        XCTAssertEqual(api.groupModerate(try action().unban(author: Self.observerKey), in: bed.chat), .done)
        XCTAssertEqual(firstSight(Self.observerKey), 0, "an unban gave the first sight back")

        // The founder's ban of the member, taken.
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 4,
                   data: change([ModerationClasses.entry.ban(key: key(Self.memberKey), at: UInt64(now) - 30)]))
        XCTAssertTrue(groups.groupModerations.isBanned(key: Self.memberKey,
                                                       chatId: try XCTUnwrap(bed.chat.groupChatIdHex)),
                      "the founder's ban was not taken")
        XCTAssertEqual(firstSight(Self.memberKey), 0, "a ban taken kept the first sight")
        XCTAssertEqual(firstSight(Self.moderatorKey), seen)
        XCTAssertEqual(firstSight(Self.founderKey), seen)
    }

    // MARK: - The bed

    private func start(selfRole: OCTToxGroupRole, privacy: OCTToxGroupPrivacyState = .private) throws
        -> (GroupTestBed, PhotoTox, OCTSubmanagerGroupsImpl) {
        let bed = try GroupTestBed(peerName: "This phone", privacy: privacy)
        self.bed = bed
        let members = MembersTox(real: bed.tox, selfKey: Self.selfKey, peers: [
            peer(1, "22", "Moderator", role: .moderator),
            peer(2, "44", "Member"),
            peer(3, "66", "Reader", role: .observer),
            peer(4, "88", "Founder", role: .founder),
        ])
        let tox = PhotoTox(members: members, real: bed.tox, selfKey: Self.selfKey, selfRole: selfRole)
        tox.keeps = { ModerationClasses.rules.isModerationPacket($0) }
        let dataSource = PhotoDataSource(tox: tox, realmManager: bed.realmManager)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        groups.setValue(dataSource, forKey: "dataSource")
        self.members = members
        self.dataSource = dataSource
        self.groups = groups
        return (bed, tox, groups)
    }

    private func peer(_ peerId: UInt32, _ byte: String, _ name: String, role: OCTToxGroupRole = .user) -> MembersTox.Peer {
        return MembersTox.Peer(peerId: peerId, key: String(repeating: byte, count: 32), name: name, role: role, online: true)
    }

    /// The bed's API is the submanager the test made, with its stand-in for Tox.
    private func api() throws -> OCTSubmanagerGroups {
        return try XCTUnwrap(groups) as AnyObject as! OCTSubmanagerGroups
    }

    /// An action as the app's copy of the class makes it.
    private func action() throws -> OCTGroupModerationAction {
        return try GroupTestBed.appClass("OCTGroupModerationAction", as: OCTGroupModerationAction.Type.self).init()
    }

    /// The keys of the members the group's list shows here (AirGroupMembers, as the dossier reads them), in upper case.
    private func listed(_ bed: GroupTestBed) throws -> [String] {
        return AirGroupMembers.load(chat: bed.chat, submanagerGroups: try api()).map { $0.publicKey.uppercased() }
    }

    /// Runs what the main queue holds now: an answer told there.
    private func runMainQueue() {
        let ran = expectation(description: "the main queue ran what it held")
        DispatchQueue.main.async {
            ran.fulfill()
        }
        wait(for: [ran], timeout: 2)
    }

    private func key(_ hex: String) -> Data {
        return OCTNewMemberHistory.data(hex: hex) ?? Data()
    }

    /// Entries made here, sent as a change (bit 0).
    private func change(_ entries: [OCTGroupModerationEntry]) -> Data {
        return ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: entries)
    }

    /// The row of the profile that keeps the entries of the bed's group.
    private func rowKey(_ bed: GroupTestBed) throws -> String {
        return ModerationClasses.runtime.rowPrefix() + (try XCTUnwrap(bed.chat.groupChatIdHex)).uppercased()
    }

    /// The entries the row keeps, each as its 74 bytes in hex, in their order there.
    private func kept(_ row: String, in bed: GroupTestBed, file: StaticString = #filePath, line: UInt = #line) throws -> [String] {
        let value = try XCTUnwrap(bed.realmManager.ngcValue(forKey: row), "no row", file: file, line: line)
        let bytes = try XCTUnwrap(Data(base64Encoded: value), "the row is no Base64", file: file, line: line)
        let size = Int(kOCTGroupModerationEntryLength)
        XCTAssertEqual(bytes.count % size, 0, file: file, line: line)
        return stride(from: 0, to: bytes.count, by: size).map { OCTNewMemberHistory.upperHex(bytes.subdata(in: $0..<min($0 + size, bytes.count))) }
    }

    private func watchPeersUpdated() throws {
        let center = try XCTUnwrap(dataSource).managerGetNotificationCenter()
        observers.append(center.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: nil) { [weak self] note in
            self?.told.append(note.userInfo?[kOCTGroupPeersUpdatedChatUniqueIdentifierKey] as? String ?? "")
        })
    }

    /// What the screens and the notifications are told of messages that went (kOCTAutoDeleteDidRemoveMessagesNotification).
    private func watchRemoved() throws {
        let center = try XCTUnwrap(dataSource).managerGetNotificationCenter()
        observers.append(center.addObserver(forName: .octAutoDeleteDidRemoveMessages, object: nil, queue: nil) { [weak self] note in
            self?.removed.append((identifiers: note.userInfo?[kOCTAutoDeleteRemovedIdentifiersKey] as? [String] ?? [],
                                  eventKeys: note.userInfo?[kOCTAutoDeleteRemovedEventKeysKey] as? [String] ?? [],
                                  chats: note.userInfo?[kOCTAutoDeleteRemovedChatsKey] as? [String] ?? []))
        })
    }

    /// The rows of the bed's group whose text is `text`, of the app's copy of the class.
    private func row(withText text: String, in bed: GroupTestBed) throws -> OCTMessageAbstract? {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let found = try XCTUnwrap(bed.realmManager.objects(with: messageClass, predicate: NSPredicate(
            format: "chatUniqueIdentifier == %@ AND messageText.text == %@", try XCTUnwrap(bed.chat.uniqueIdentifier), text)))
        XCTAssertLessThanOrEqual(found.count, 1, text)
        return found.count == 0 ? nil : unsafeBitCast(found.object(at: 0) as AnyObject, to: OCTMessageAbstract.self)
    }

    /// How many rows of the bed's group hold the file of this id.
    private func fileRowCount(_ fileIdHex: String, in bed: GroupTestBed) throws -> Int {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        return Int(try XCTUnwrap(bed.realmManager.objects(with: messageClass, predicate: NSPredicate(
            format: "chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@",
            try XCTUnwrap(bed.chat.uniqueIdentifier), fileIdHex))).count)
    }

    /// How many lines the bed's group shows.
    private func lineCount(in bed: GroupTestBed) throws -> Int {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        return Int(try XCTUnwrap(bed.realmManager.objects(with: messageClass, predicate: NSPredicate(
            format: "chatUniqueIdentifier == %@ AND groupSystemMessage == YES", try XCTUnwrap(bed.chat.uniqueIdentifier)))).count)
    }

    /// A member's text as the history of the group stores it, with its author's key.
    private func theirSyncedText(_ text: String, textId: OCTToxMessageId, author: String, at time: TimeInterval,
                                 in bed: GroupTestBed) throws -> OCTMessageAbstract {
        return try XCTUnwrap(bed.realmManager.addGroupSyncedMessage(withText: text, type: .normal, chat: bed.chat, peerId: 2,
                                                                    peerName: "Member", senderPubkeyHex: author,
                                                                    messageId: textId, dateInterval: time))
    }

    /// A member's file that came live, as objcTox keeps one: its author's key and its id on the row, its copy in a
    /// folder of the test inside the app's home; of `size` bytes as its row says, 3 as its copy holds unless told.
    private func theirFile(_ name: String, fileIdHex: String, author: String, at time: TimeInterval, size: Int64 = 3,
                           in bed: GroupTestBed) throws -> (OCTMessageAbstract, String) {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("GroupModerationStoreTests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        folders.append(folder)
        let path = folder.appendingPathComponent(name).path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: Data("abc".utf8)))
        XCTAssertTrue(OCTSubmanagerGroupsImpl.removableFile(atPath: path, home: NSHomeDirectory()), "the copy is not in the home")
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.fileSize = size
        file.fileType = .ready
        file.groupMsgIdHashHex = fileIdHex.lowercased()
        file.groupSenderPubkey = author.lowercased()
        file.internalSetFilePath(path)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = try XCTUnwrap(bed.chat.uniqueIdentifier)
        message.dateInterval = time
        message.groupSenderPeerId = 2
        message.messageFile = file
        bed.realmManager.add(message)
        XCTAssertFalse(message.isOutgoing())
        return (message, path)
    }

    /// A 01 41 of the author: the message id, the time of the edit, the new words.
    private func editPacket(textId: UInt32, at time: UInt32, text: String) -> Data {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x41])
        packet.append(bigEndian(textId))
        packet.append(bigEndian(time))
        packet.append(Data(text.utf8))
        return packet
    }

    /// A 01 43 on a text: the anchor type 1, the text's id in 4 bytes and zeros to 32, its author's key, the time, the
    /// action (1: add) and the emoji.
    private func reactionPacket(textId: UInt32, author: String, emoji: String, at time: UInt32) -> Data {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x43, 0x01])
        packet.append(bigEndian(textId))
        packet.append(Data(count: 28))
        packet.append(key(author))
        packet.append(bigEndian(time))
        packet.append(contentsOf: [1, UInt8(emoji.utf8.count)])
        packet.append(Data(emoji.utf8))
        return packet
    }

    /// A file of one packet (01 11) in the TRIfA layout: its id, the time it was sent (none), its name in 255 bytes and
    /// its bytes.
    private func singleFilePacket(fileIdHex: String, name: String) -> Data {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x11])
        packet.append(key(fileIdHex))
        packet.append(Data(count: 4))
        var nameField = Data(name.utf8.prefix(254))
        nameField.append(Data(count: 255 - nameField.count))
        packet.append(nameField)
        packet.append(Data("abc".utf8))
        return packet
    }

    /// The author's own 01 42 of a file: the anchor type 2, the file's id and a time.
    private func deleteFilePacket(_ fileIdHex: String) -> Data {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x42, 0x02])
        packet.append(key(fileIdHex))
        packet.append(Data(count: 4))
        return packet
    }

    private func bigEndian(_ value: UInt32) -> Data {
        return withUnsafeBytes(of: value.bigEndian) { Data($0) }
    }

    /// A text of the history (01 02): magic, layer 1, type 2, the id, the author's key, the time, the author's name in
    /// 25 bytes, the words.
    private func historyPacket(id: UInt32, author: String, at time: UInt32, text: String) -> Data {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02])
        packet.append(bigEndian(id))
        packet.append(key(author))
        packet.append(bigEndian(time))
        let name = Data("Member".utf8)
        packet.append(name + Data(count: 25 - name.count))
        packet.append(Data(text.utf8))
        return packet
    }

    /// The words of a text of the history (01 02); nil for any other packet.
    private static func historyText(_ packet: Data) -> String? {
        let head = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02])
        guard packet.count > 73, packet.prefix(8) == head else {
            return nil
        }
        return String(decoding: packet.dropFirst(73), as: UTF8.self)
    }
}

/// OCTNgcGroupHistSync fileKeptOutBlock: the chat, the author's key, the id of the file and the time its author wrote.
private typealias ModerationFileKeptOut = @convention(block) (OCTChat, NSString?, NSString, UInt64) -> Bool
/// OCTNewMemberHistoryServer rowsBlock, servesItemBlock and servedRecordsBlock.
private typealias SessionRows = @convention(block) (UInt32, UInt64) -> NSArray
private typealias SessionServesItem = @convention(block) (UInt32, OCTNewMemberHistoryServeItem) -> Bool
private typealias SessionServedRecords = @convention(block) (UInt32, NSArray) -> NSArray
