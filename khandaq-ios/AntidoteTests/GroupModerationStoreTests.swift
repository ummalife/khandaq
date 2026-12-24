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
 connected; a banned peer that joins gets its ban and is removed (rule 28); a peer made member gets the state (rule 24).
 The entries stay with a cleared history and with a group left keeping its history, and go with a group deleted (rule
 74); a group whose id is no chat id keeps nothing.
 */
final class GroupModerationStoreTests: XCTestCase {
    private static let selfKey = String(repeating: "5E", count: 32)
    private static let moderatorKey = String(repeating: "22", count: 32)
    private static let memberKey = String(repeating: "44", count: 32)
    private static let observerKey = String(repeating: "66", count: 32)
    private static let founderKey = String(repeating: "88", count: 32)
    /// A key that no member of the bed has.
    private static let strangerKey = String(repeating: "C3", count: 32)

    private var bed: GroupTestBed?
    private var members: MembersTox?
    private var dataSource: PhotoDataSource?
    private var groups: OCTSubmanagerGroupsImpl?
    private var observers: [NSObjectProtocol] = []
    /// The chats the screens were told of (octGroupPeersUpdated), in order.
    private var told: [String] = []

    override func tearDown() {
        if let center = dataSource?.managerGetNotificationCenter() {
            observers.forEach { center.removeObserver($0) }
        }
        observers = []
        told = []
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
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: change([ModerationClasses.entry.ban(key: key(Self.selfKey), at: UInt64(Date().timeIntervalSince1970))]))
        XCTAssertEqual(bed.realmManager.groupOutLine(for: bed.chat), kOCTGroupModerationLineBanned)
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
        XCTAssertFalse(api.isGroupLeft(for: bed.chat))

        groups.tox(tox, groupModerationWithGroupNumber: bed.group, sourcePeerId: 1, targetPeerId: 0, event: .kick)
        XCTAssertEqual(bed.realmManager.groupOutLine(for: bed.chat), kOCTGroupModerationLineRemoved)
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

    // MARK: - The bed

    private func start(selfRole: OCTToxGroupRole) throws -> (GroupTestBed, PhotoTox, OCTSubmanagerGroupsImpl) {
        let bed = try GroupTestBed(peerName: "This phone")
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
}
