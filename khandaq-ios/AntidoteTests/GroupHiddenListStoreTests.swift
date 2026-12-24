// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md sections 4, 5 and 7): a group's hidden member list in objcTox's groups
 submanager, with a profile of the test's own (GroupTestBed) and a stand-in for Tox (PhotoTox, keeping the packets of
 the list). A founder's or a moderator's state comes by either path and is kept in a row of the profile (rule 27) with
 the line of rule 26, and the screens are told; an ordinary member's or an observer's is none; the lines that name
 another member are not written while the list is hidden from us (rule 23); a founder gives the state to a peer that
 joins (rule 14); our change is kept, said and sent, and refused to an ordinary member and while the group is not
 connected (rules 1 to 3, 13 and 15); a member is hidden by the role last known (rule 22); a group deleted takes its
 state and one left keeping its history keeps it (rule 28); and a group whose id is no chat id keeps nothing.
 */
final class GroupHiddenListStoreTests: XCTestCase {
    private static let selfKey = String(repeating: "5E", count: 32)
    private static let moderatorKey = String(repeating: "22", count: 32)
    private static let memberKey = String(repeating: "44", count: 32)
    private static let observerKey = String(repeating: "66", count: 32)
    private static let founderKey = String(repeating: "88", count: 32)
    private static let listLines: Set<String> = ["group_system_peer_hid_list", "group_system_peer_showed_list"]
    private static let peerLines: Set<String> = ["group_system_peer_joined", "group_system_peer_renamed", "group_system_peer_kicked",
                                                 "group_system_peer_left"]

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

    // MARK: - What comes (rules 8 to 12, 26 and 27)

    func testAStateComesByEitherPathIsKeptInARowOfTheProfileAndSaysItsLine() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let api = try self.api()
        let row = try rowKey(bed)
        let now = UInt64(Date().timeIntervalSince1970)
        try watchPeersUpdated()

        // A moderator hides it, to the whole group.
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupHiddenList.statePacket(change: true, state: state(now - 10, true)))
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: row), "\(now - 10):1")
        XCTAssertTrue(api.groupMemberListHidden(in: bed.chat))
        XCTAssertTrue(api.groupMemberListHiddenFromUs(in: bed.chat))
        try assertLine(try XCTUnwrap(try lines(in: bed).last), "group_system_peer_hid_list", key: Self.moderatorKey)
        XCTAssertEqual(told, [bed.chat.uniqueIdentifier], "the screens of the group were not told")

        // An ordinary member's state is none, an observer's neither.
        for peer: UInt32 in [2, 3] {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: peer,
                       data: OCTGroupHiddenList.statePacket(change: true, state: state(now, false)))
        }
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: row), "\(now - 10):1")

        // The founder shows it, to us alone: the private path is read the same.
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 4,
                   data: OCTGroupHiddenList.statePacket(change: true, state: state(now - 5, false)))
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: row), "\(now - 5):0")
        XCTAssertFalse(api.groupMemberListHidden(in: bed.chat))
        XCTAssertFalse(api.groupMemberListHiddenFromUs(in: bed.chat))
        try assertLine(try XCTUnwrap(try lines(in: bed).last), "group_system_peer_showed_list", key: Self.founderKey)

        // A state that catches us up is kept without a line; an older one changes nothing.
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupHiddenList.statePacket(change: false, state: state(now, true)))
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 4,
                   data: OCTGroupHiddenList.statePacket(change: true, state: state(now - 1, false)))
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: row), "\(now):1")
        XCTAssertTrue(api.groupMemberListHiddenFromUs(in: bed.chat))
        XCTAssertEqual(try lines(in: bed).count, 2)
        XCTAssertEqual(told.count, 3)
        XCTAssertTrue(tox.group.isEmpty && tox.privates.isEmpty, "an ordinary member sent a state")
    }

    // MARK: - Ours (rules 1 to 3, 7, 13, 15 and 26)

    func testOurChangeIsKeptSaidAndSentAndRefusedToWhoMayNotMakeIt() throws {
        let (bed, tox, _) = try start(selfRole: .founder)
        let api = try self.api()
        let row = try rowKey(bed)
        XCTAssertEqual(api.groupMemberListEditCheck(in: bed.chat), .done)
        XCTAssertFalse(api.groupMemberListHidden(in: bed.chat))

        XCTAssertEqual(api.setGroupMemberListHidden(true, in: bed.chat), .done)
        let setAt = try keptSetAt(row, hidden: true, in: bed)
        XCTAssertEqual(Double(setAt), Date().timeIntervalSince1970, accuracy: 5)
        XCTAssertTrue(api.groupMemberListHidden(in: bed.chat))
        XCTAssertFalse(api.groupMemberListHiddenFromUs(in: bed.chat), "the founder's own list is not whole")
        XCTAssertEqual(tox.group.count, 1)
        let sent = OCTGroupHiddenList.readState(try XCTUnwrap(tox.group.first))
        XCTAssertTrue(sent.change)
        XCTAssertEqual(sent.state, state(setAt, true))
        try assertLine(try XCTUnwrap(try lines(in: bed).last), "group_system_peer_hid_list", key: Self.selfKey)

        // The value the switch has already: nothing more.
        XCTAssertEqual(api.setGroupMemberListHidden(true, in: bed.chat), .done)
        XCTAssertEqual(try lines(in: bed).count, 1)
        XCTAssertEqual(tox.group.count, 1)

        // Shown again within 30 s: kept and said at once, newer than the state before, sent when the 30 s end.
        XCTAssertEqual(api.setGroupMemberListHidden(false, in: bed.chat), .done)
        XCTAssertGreaterThan(try keptSetAt(row, hidden: false, in: bed), setAt)
        XCTAssertEqual(tox.group.count, 1, "a change went within 30 s of the one before")
        try assertLine(try XCTUnwrap(try lines(in: bed).last), "group_system_peer_showed_list", key: Self.selfKey)

        // An ordinary member may not; nor a moderator while the group is not connected.
        tox.selfRole = .user
        XCTAssertEqual(api.groupMemberListEditCheck(in: bed.chat), .notAllowed)
        XCTAssertEqual(api.setGroupMemberListHidden(true, in: bed.chat), .notAllowed)
        tox.selfRole = .moderator
        tox.connected = false
        XCTAssertEqual(api.groupMemberListEditCheck(in: bed.chat), .notConnected)
        XCTAssertEqual(api.setGroupMemberListHidden(true, in: bed.chat), .notConnected)
        XCTAssertFalse(api.groupMemberListHidden(in: bed.chat))
        XCTAssertEqual(try lines(in: bed).count, 2)
    }

    // MARK: - The lines that name another member (rule 23)

    func testTheLinesThatNameAnotherMemberAreNotWrittenWhileTheListIsHiddenFromUs() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let api = try self.api()
        let members = try XCTUnwrap(self.members)
        let now = UInt64(Date().timeIntervalSince1970)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupHiddenList.statePacket(change: true, state: state(now - 10, true)))
        XCTAssertTrue(api.groupMemberListHiddenFromUs(in: bed.chat))

        // Hidden: a join, a change of name, a removal and a leave say nothing.
        members.peers.append(peer(5, "A5", "Newcomer"))
        groups.tox(tox, groupPeerJoinWithGroupNumber: bed.group, peerId: 5)
        groups.tox(tox, groupPeerNameUpdate: "Member", groupNumber: bed.group, peerId: 2)
        groups.tox(tox, groupPeerNameUpdate: "Member again", groupNumber: bed.group, peerId: 2)
        groups.tox(tox, groupPeerExitWithGroupNumber: bed.group, peerId: 3, exitType: .kick, name: "Reader", partMessage: nil)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 5, data: OCTSubmanagerGroupsImpl.groupLeaveNoticePacket())
        XCTAssertEqual(try lines(in: bed, formats: Self.peerLines).map { $0.format }, [], "a line named another member")

        // Shown: each says its line again.
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 4,
                   data: OCTGroupHiddenList.statePacket(change: true, state: state(now - 5, false)))
        XCTAssertFalse(api.groupMemberListHiddenFromUs(in: bed.chat))
        members.peers.append(peer(6, "A6", "Second"))
        members.peers.append(peer(7, "A7", "Third"))
        groups.tox(tox, groupPeerJoinWithGroupNumber: bed.group, peerId: 6)
        groups.tox(tox, groupPeerNameUpdate: "Member, once more", groupNumber: bed.group, peerId: 2)
        groups.tox(tox, groupPeerExitWithGroupNumber: bed.group, peerId: 7, exitType: .kick, name: "Third", partMessage: nil)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 6, data: OCTSubmanagerGroupsImpl.groupLeaveNoticePacket())
        let shown = try lines(in: bed, formats: Self.peerLines)
        XCTAssertEqual(Set(shown.map { $0.format }), Self.peerLines)
        XCTAssertEqual(shown.count, 4)

        // Hidden again: the lines written before stay.
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupHiddenList.statePacket(change: true, state: state(now, true)))
        XCTAssertEqual(try lines(in: bed, formats: Self.peerLines).count, 4)
        XCTAssertEqual(try lines(in: bed).count, 3, "the lines of the list itself are written whatever it is")
    }

    // MARK: - A peer that joins (rule 14)

    func testAFounderGivesTheStateToAPeerThatJoinsAndAnOrdinaryMemberDoesNot() throws {
        let (bed, tox, groups) = try start(selfRole: .founder)
        let api = try self.api()
        let members = try XCTUnwrap(self.members)

        // A group nobody hid says nothing.
        members.peers.append(peer(5, "A5", "Newcomer"))
        groups.tox(tox, groupPeerJoinWithGroupNumber: bed.group, peerId: 5)
        XCTAssertTrue(tox.privates.isEmpty)

        XCTAssertEqual(api.setGroupMemberListHidden(true, in: bed.chat), .done)
        members.peers.append(peer(6, "A6", "Second"))
        groups.tox(tox, groupPeerJoinWithGroupNumber: bed.group, peerId: 6)
        XCTAssertEqual(tox.privates.map { $0.peer }, [6], "the state did not go to the peer that joined at once")
        let read = OCTGroupHiddenList.readState(try XCTUnwrap(tox.privates.first).packet)
        XCTAssertFalse(read.change, "a state given at a join is a change")
        XCTAssertEqual(read.state?.hidden, true)

        // An ordinary member holds the same state and gives it to nobody.
        tox.selfRole = .user
        members.peers.append(peer(7, "A7", "Third"))
        groups.tox(tox, groupPeerJoinWithGroupNumber: bed.group, peerId: 7)
        XCTAssertEqual(tox.privates.count, 1)
        XCTAssertEqual(tox.group.count, 1, "only our change went to the group")
    }

    // MARK: - Whom the list hides (rule 22)

    /// A member's page and menu offer no Add to contacts, and their key finds no member, by the role last known:
    /// toxcore's while it lists them, else the one kept here; the founder and the moderators never.
    func testAMemberIsHiddenByTheRoleLastKnownAndTheFounderAndModeratorsNever() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let api = try self.api()
        let members = try XCTUnwrap(self.members)
        let keptModerator = String(repeating: "B7", count: 32)
        let keptMember = String(repeating: "B8", count: 32)
        bed.realmManager.rememberGroupMembers(
            [["publicKeyHex": keptModerator, "name": "Old moderator", "role": NSNumber(value: OCTToxGroupRole.moderator.rawValue),
              "online": false],
             ["publicKeyHex": keptMember, "name": "Old member", "role": NSNumber(value: OCTToxGroupRole.user.rawValue),
              "online": false]],
            for: bed.chat, at: Date().timeIntervalSince1970)
        let everyone = [Self.memberKey, Self.observerKey, Self.moderatorKey, Self.founderKey, keptModerator, keptMember]
        XCTAssertEqual(everyone.filter { api.groupMemberListHidesMember(publicKey: $0, in: bed.chat) }, [], "the list is shown")

        let now = UInt64(Date().timeIntervalSince1970)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupHiddenList.statePacket(change: true, state: state(now, true)))
        XCTAssertEqual(everyone.filter { api.groupMemberListHidesMember(publicKey: $0, in: bed.chat) },
                       [Self.memberKey, Self.observerKey, keptMember])
        XCTAssertTrue(api.groupMemberListHidesMember(publicKey: Self.memberKey.lowercased(), in: bed.chat))
        // A key of another form finds nobody to hide; nor does an empty one.
        for key in ["", "../x", String(Self.memberKey.dropFirst()), "ZZ" + String(Self.memberKey.dropFirst(2))] {
            XCTAssertFalse(api.groupMemberListHidesMember(publicKey: key, in: bed.chat), key)
        }
        // A key of that form that toxcore does not list and this device kept no role for: an ordinary member's. New
        // contact asks only of a key the group lists or knows a name for (AirGroupMemberMatch.find).
        XCTAssertTrue(api.groupMemberListHidesMember(publicKey: String(repeating: "C3", count: 32), in: bed.chat))
        // A moderator who is made a member is hidden from then on: toxcore's role comes before the one kept.
        members.peers = members.peers.map { $0.peerId == 1 ? peer(1, "22", "Moderator", role: .user) : $0 }
        XCTAssertTrue(api.groupMemberListHidesMember(publicKey: Self.moderatorKey, in: bed.chat))

        // A moderator sees the whole list.
        tox.selfRole = .moderator
        XCTAssertEqual(everyone.filter { api.groupMemberListHidesMember(publicKey: $0, in: bed.chat) }, [])
    }

    /// toxcore gives a member it lists again, unconfirmed, while it tries to reach them the role of a member. The role
    /// last known of a founder or a moderator is then the one kept here, and the list hides neither of them meanwhile;
    /// an ordinary member stays hidden. Once toxcore confirms them, its role comes first again.
    func testAManagerToxcoreIsReachingAgainKeepsTheRoleKeptAndIsNotHidden() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let api = try self.api()
        let number = { (role: OCTToxGroupRole) in NSNumber(value: role.rawValue) }
        // The roles this device kept while toxcore listed them (knownMembersForChat:).
        bed.realmManager.rememberGroupMembers(
            [["publicKeyHex": Self.moderatorKey, "name": "Moderator", "role": number(.moderator), "online": true],
             ["publicKeyHex": Self.founderKey, "name": "Founder", "role": number(.founder), "online": true],
             ["publicKeyHex": Self.memberKey, "name": "Member", "role": number(.user), "online": true]],
            for: bed.chat, at: Date().timeIntervalSince1970)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupHiddenList.statePacket(change: true, state: state(UInt64(Date().timeIntervalSince1970), true)))
        let everyone = [Self.moderatorKey, Self.founderKey, Self.memberKey]
        XCTAssertEqual(everyone.filter { api.groupMemberListHidesMember(publicKey: $0, in: bed.chat) }, [Self.memberKey])

        // All three drop: toxcore lists them again, unconfirmed, and gives each the role of a member.
        for peerId: UInt32 in [1, 4, 2] {
            tox.unconfirm(peerId)
        }
        XCTAssertEqual(everyone.filter { api.groupMemberListHidesMember(publicKey: $0, in: bed.chat) }, [Self.memberKey])

        // toxcore confirms the moderator again, made a member meanwhile: its role comes before the one kept.
        tox.confirm(peer(1, "22", "Moderator", role: .user))
        XCTAssertTrue(api.groupMemberListHidesMember(publicKey: Self.moderatorKey, in: bed.chat))
        XCTAssertFalse(api.groupMemberListHidesMember(publicKey: Self.founderKey, in: bed.chat))
    }

    // MARK: - Gone with the group (rule 28)

    func testAGroupDeletedTakesItsStateAndOneLeftKeepingItsHistoryKeepsIt() throws {
        let (bed, _, _) = try start(selfRole: .founder)
        let api = try self.api()
        let row = try rowKey(bed)
        XCTAssertEqual(api.setGroupMemberListHidden(true, in: bed.chat), .done)
        XCTAssertNotNil(bed.realmManager.ngcValue(forKey: row))

        api.removeAllMessages(in: bed.chat, removeChat: false, leaveGroup: false)
        XCTAssertNotNil(bed.realmManager.ngcValue(forKey: row), "a cleared history took the state of the list")
        try api.leaveGroupKeepingHistory(in: bed.chat)
        XCTAssertNotNil(bed.realmManager.ngcValue(forKey: row), "a group left keeping its history lost the state of its list")
        // Left with its history, the group counts us as an ordinary member (rule 17).
        XCTAssertTrue(api.groupMemberListHiddenFromUs(in: bed.chat))

        api.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: false)
        XCTAssertTrue(bed.chat.isInvalidated)
        XCTAssertNil(bed.realmManager.ngcValue(forKey: row), "a group deleted left the state of its list")
    }

    // MARK: - A chat id alone

    func testAGroupWhoseIdIsNoChatIdKeepsNothing() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        tox.chatIdOverride = "../x"
        let packet = OCTGroupHiddenList.statePacket(change: true, state: state(UInt64(Date().timeIntervalSince1970), true))
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1, data: packet)
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 4, data: packet)
        XCTAssertEqual(bed.realmManager.ngcValues(withKeyPrefix: OCTGroupHiddenLists.rowPrefix()), [:])
        XCTAssertEqual(try lines(in: bed).count, 0)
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
        tox.keeps = { OCTGroupHiddenList.isHiddenListPacket($0) }
        let dataSource = PhotoDataSource(tox: tox, realmManager: bed.realmManager)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        groups.setValue(dataSource, forKey: "dataSource")
        self.members = members
        self.dataSource = dataSource
        self.groups = groups
        try showGroupSystemLines(bed)
        return (bed, tox, groups)
    }

    private func peer(_ peerId: UInt32, _ byte: String, _ name: String, role: OCTToxGroupRole = .user) -> MembersTox.Peer {
        return MembersTox.Peer(peerId: peerId, key: String(repeating: byte, count: 32), name: name, role: role, online: true)
    }

    /// The bed's API is the submanager the test made, with its stand-in for Tox.
    private func api() throws -> OCTSubmanagerGroups {
        return try XCTUnwrap(groups) as AnyObject as! OCTSubmanagerGroups
    }

    private func state(_ setAt: UInt64, _ hidden: Bool) -> OCTGroupHiddenListState {
        return OCTGroupHiddenListState(setAt: setAt, hidden: hidden)
    }

    /// The row of the profile that keeps the state of the bed's group.
    private func rowKey(_ bed: GroupTestBed) throws -> String {
        return OCTGroupHiddenLists.rowPrefix() + (try XCTUnwrap(bed.chat.groupChatIdHex)).uppercased()
    }

    /// The setAt of the state kept in `row`, which says `hidden`.
    private func keptSetAt(_ row: String, hidden: Bool, in bed: GroupTestBed,
                           file: StaticString = #filePath, line: UInt = #line) throws -> UInt64 {
        let kept = try XCTUnwrap(bed.realmManager.ngcValue(forKey: row), file: file, line: line)
        XCTAssertTrue(kept.hasSuffix(hidden ? ":1" : ":0"), kept, file: file, line: line)
        return try XCTUnwrap(UInt64(kept.dropLast(2)), kept, file: file, line: line)
    }

    private func watchPeersUpdated() throws {
        let center = try XCTUnwrap(dataSource).managerGetNotificationCenter()
        observers.append(center.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: nil) { [weak self] note in
            self?.told.append(note.userInfo?[kOCTGroupPeersUpdatedChatUniqueIdentifierKey] as? String ?? "")
        })
    }

    /// The service lines of the bed's group of these formats (by default the two of the list), oldest first, of the
    /// app's copy of the class read through the tests'.
    private func lines(in bed: GroupTestBed,
                       formats: Set<String> = GroupHiddenListStoreTests.listLines) throws -> [(format: String, row: OCTMessageAbstract)] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let rows = bed.realmManager.objects(with: messageClass,
                                            predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == YES",
                                                                   bed.chat.uniqueIdentifier))
            .sortedResults(usingKeyPath: "dateInterval", ascending: true)
        return (0..<rows.count).compactMap { index -> (format: String, row: OCTMessageAbstract)? in
            let row = unsafeBitCast(rows.object(at: index) as AnyObject, to: OCTMessageAbstract.self)
            guard let payload = row.messageText?.groupSystemPayload,
                  let json = (try? JSONSerialization.jsonObject(with: Data(payload.utf8))) as? [String: Any],
                  let format = json["format"] as? String, formats.contains(format) else {
                return nil
            }
            return (format, row)
        }
    }

    /// A line of rule 26: its words are the template's with the name it keeps, the member's key kept with the name.
    private func assertLine(_ line: (format: String, row: OCTMessageAbstract), _ key: String, key memberKey: String,
                            file: StaticString = #filePath, line number: UInt = #line) throws {
        XCTAssertEqual(line.format, key, file: file, line: number)
        let payload = try XCTUnwrap(line.row.messageText?.groupSystemPayload, file: file, line: number)
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(payload.utf8)) as? [String: Any], file: file, line: number)
        let names = try XCTUnwrap(json["names"] as? [[String: String]], file: file, line: number)
        XCTAssertEqual(names.first?["key"]?.uppercased(), memberKey, file: file, line: number)
        let name = try XCTUnwrap(names.first?["name"], file: file, line: number)
        XCTAssertFalse(name.isEmpty, file: file, line: number)
        let template = Bundle.main.localizedString(forKey: key, value: "", table: nil)
        XCTAssertTrue(template.contains("%@"), "\(key) has no words in the app", file: file, line: number)
        XCTAssertEqual(line.row.messageText?.text, String(format: template, name), file: file, line: number)
        XCTAssertFalse(template.hasSuffix("."), "a service line ends with a full stop", file: file, line: number)
    }

    private func showGroupSystemLines(_ bed: GroupTestBed) throws {
        let settings = try XCTUnwrap((bed.realmManager as NSObject).value(forKey: "settingsStorage") as? NSObject)
        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        settings.setValue(true, forKey: "groupShowSystemMessages")
        try realm.commitWriteTransaction()
    }
}
