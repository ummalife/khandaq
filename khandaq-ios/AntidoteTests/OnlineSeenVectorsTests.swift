// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

private let repository = URL(fileURLWithPath: #filePath)
    .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
/// Amina, our contact, friend 4 of toxcore; Realm keeps her key in capitals.
private let aminaKey = String(repeating: "A1", count: 32)
private let aminaNumber: OCTToxFriendNumber = 4
/// Bilal, a member of «Book club» (peer 2) and no contact of ours.
private let bilalKey = String(repeating: "B1", count: 32)
private let bilalPeer: UInt32 = 2
/// Yusuf, a member of «Book club» whom the exchange of IDs links to Amina.
private let yusufKey = String(repeating: "C3", count: 32)
/// Our own key in the group.
private let ownGroupKey = String(repeating: "5E", count: 32)
private let testNow: TimeInterval = 1_766_325_845
private let backupNowMs: Int64 = 1_765_600_000_000
/// The Tox save of the backups of the tests (AutoDeleteBackupTests).
private let meSave = "000000001f1bed15440000000100ce01cbb7eb53971ac104b6faef5fccbed129b9bb2738895351be15f585849ee5a0ebe"
    + "78d8e0a99e50e73fbb92b8e9ba6028f41014f59731171273f6beda70fd5e707455101f0050000000400ce01416d696e6100000000ff00ce01"
private let objcToxSources = "khandaq-ios/local_pod_repo/objcTox/Classes/Private/Manager/"

/**
 KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.1 to 12.9): who sees that we are online, on iOS, by the vectors every
 client passes (tools/presence/presence_vectors.json, and the lines of tools/profile-backup), through objcTox as the app
 runs it: its friends, groups and user submanagers on a profile of the test's own (GroupTestBed), with a stand-in for Tox
 that keeps what goes (PresenceTox).

 And the first seconds after a start (main, 22.12.2026): a contact or a member who chose Nobody shows no dot from the
 start, before anything is said again in the session, because what they asked stays with their row; under our own
 Nobody the filter Online says why it is empty and opens Privacy, and New group says nothing of an invitation that waits
 for somebody approximate. The logs of all this carry counts only, never a name or a key.
 */
final class OnlineSeenVectorsTests: XCTestCase {
    private var world: PresenceWorld?
    private var kept: [AnyObject] = []
    private var windows: [UIWindow] = []
    private var directories: [URL] = []
    private var ownNodeBefore: AirNetworkState = .connecting
    private var filterBefore: AirFilter = .all
    private var seenBefore: (setting: OnlineSeenBy, restoredAt: TimeInterval) = (.everyone, 0)
    private var sinkBefore: ((String) -> Void)?

    override func setUp() {
        super.setUp()
        // Presence shows only while our own node is online (NET-01); the host of the tests has no session.
        ownNodeBefore = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
        filterBefore = AirFilter.current
        AirFilter.current = .all
        seenBefore = (OnlineSeenNow.setting, OnlineSeenNow.restoredAt)
        OnlineSeenNow.update(setting: .everyone, restoredAt: 0)
        // The friends submanager sets the sink of the app's OCTPushRoutes as it starts (configure): it goes back after.
        if let routes = try? GroupTestBed.appClass("OCTPushRoutes", as: OCTPushRoutes.Type.self) {
            sinkBefore = routes.sink
        }
    }

    override func tearDown() {
        for window in windows {
            window.isHidden = true
        }
        windows = []
        world?.remove()
        world = nil
        kept = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        if let routes = try? GroupTestBed.appClass("OCTPushRoutes", as: OCTPushRoutes.Type.self) {
            // A start's contact online waits 10 s for what she says of her routes: that wait goes with the test.
            routes.forgetFriend(aminaKey)
            routes.sink = sinkBefore
            routes.forgetHeld()
        }
        sinkBefore = nil
        OnlineSeenNow.update(setting: seenBefore.setting, restoredAt: seenBefore.restoredAt)
        AirFilter.current = filterBefore
        AirSelfNetwork.update(ownNodeBefore)
        super.tearDown()
    }

    // MARK: - The vectors

    func testTheConstantsAndTheFlagsAreTheVectorsOnes() throws {
        let all = try vectorsFile()
        XCTAssertEqual(all["version"] as? Int, 1)
        XCTAssertEqual(all["settings"] as? [String], [OnlineSeenBy.everyone, .contacts, .nobody].map { $0.rawValue })
        XCTAssertEqual((all["contactPacketId"] as? NSNumber)?.intValue, Int(OnlineSeenBy.contactPacketId))
        XCTAssertEqual((all["memberPacketId"] as? NSNumber)?.intValue, Int(OnlineSeenBy.memberPacketId))
        XCTAssertEqual(all["contactPacketSize"] as? Int, OnlineSeenBy.nobody.contactPacket.count)
        XCTAssertEqual(all["memberPacketSize"] as? Int, OnlineSeenBy.nobody.memberPacket.count)
        XCTAssertEqual((all["recentlyMs"] as? NSNumber)?.int64Value, OnlineSeenWords.recentlyMs)
        XCTAssertEqual((all["weekMs"] as? NSNumber)?.int64Value, OnlineSeenWords.weekMs)
        XCTAssertEqual((all["monthMs"] as? NSNumber)?.int64Value, OnlineSeenWords.monthMs)
        XCTAssertEqual(all["backupKey"] as? String, OnlineSeenBy.backupKey)
        XCTAssertEqual(kOCTOnlineSeenContactPacketId, OnlineSeenBy.contactPacketId)
        XCTAssertEqual(kOCTOnlineSeenMemberPacketId, OnlineSeenBy.memberPacketId)

        // objcTox, which keeps and sends the setting, and the app, which shows what it changes, read it the same.
        let seen = try GroupTestBed.appClass("OCTOnlineSeen", as: OCTOnlineSeen.Type.self)
        var count = 0
        for one in try vectors("flags") {
            let name = one["name"] as? String ?? "?"
            let setting = try XCTUnwrap(OnlineSeenBy(rawValue: one["setting"] as? String ?? ""), name)
            XCTAssertEqual(setting.asksContacts, one["contacts"] as? Bool, name)
            XCTAssertEqual(setting.asksMembers, one["members"] as? Bool, name)
            XCTAssertEqual(seen.asksContacts(setting.rawValue), one["contacts"] as? Bool, name)
            XCTAssertEqual(seen.asksMembers(setting.rawValue), one["members"] as? Bool, name)
            XCTAssertEqual(seen.contactPacket(setting: setting.rawValue), setting.contactPacket, name)
            XCTAssertEqual(seen.memberPacket(setting: setting.rawValue), setting.memberPacket, name)
            XCTAssertEqual(seen.setting(of: setting.rawValue), setting.rawValue, name)
            XCTAssertEqual(OnlineSeenBy.of(setting.rawValue), setting, name)
            count += 1
        }
        XCTAssertEqual(count, 3)
        let others: [Any] = ["Nobody", "friends", "", 2, NSNull()]
        for other in others {
            XCTAssertEqual(seen.setting(of: other), kOCTOnlineSeenEveryone, "\(other)")
            XCTAssertEqual(OnlineSeenBy.of(other), .everyone, "\(other)")
        }
        XCTAssertEqual(seen.setting(of: nil), kOCTOnlineSeenEveryone)
    }

    /// packets: what comes from a contact (packet 163, by the receive path of toxcore's lossless packets) and from a
    /// member (0x72, by the public and the private path of the group, in turn), and the readers of the app and of objcTox.
    /// A packet that is not taken by the reader is not handed to the paths: another first byte goes elsewhere there.
    func testEveryPacketThatComesIsReadAsTheVectorsSay() throws {
        let world = try makeWorld()
        let seen = try GroupTestBed.appClass("OCTOnlineSeen", as: OCTOnlineSeen.Type.self)
        world.groups.refreshPeers(for: world.chat)
        var contacts = 0
        var members = 0
        for one in try vectors("packets") {
            let name = one["name"] as? String ?? "?"
            let bytes = try XCTUnwrap(bytesOf(one["hex"] as? String ?? "-"), name)
            let data = Data(bytes)
            let before = try XCTUnwrap(one["before"] as? Bool, name)
            let taken = try XCTUnwrap(one["taken"] as? Bool, name)
            let after = try XCTUnwrap(one["after"] as? Bool, name)
            let read: Bool? = taken ? after : nil
            if one["from"] as? String == "contact" {
                XCTAssertEqual(OnlineSeenBy.readContact(data), read, name)
                XCTAssertEqual(seen.contactAsks(data: data)?.boolValue, read, name)
                world.setAmina(["hidesOnline": before])
                if bytes.first == OnlineSeenBy.contactPacketId && bytes.count > 1 {
                    world.deliverFromAmina(bytes)
                    drainMain()
                }
                XCTAssertEqual(world.amina.hidesOnline, after, name)
                contacts += 1
            }
            else {
                XCTAssertEqual(OnlineSeenBy.readMember(data), read, name)
                XCTAssertEqual(seen.memberAsks(data: data)?.boolValue, read, name)
                XCTAssertTrue(world.realmManager.setGroupMemberHidesOnline(before, chat: world.chatKey, key: bilalKey), name)
                if taken {
                    if members % 2 == 0 {
                        world.groupsImpl.tox(world.tox, groupCustomPacketWithGroupNumber: world.bed.group, peerId: bilalPeer,
                                             data: data)
                    }
                    else {
                        world.groupsImpl.tox(world.tox, groupCustomPrivatePacketWithGroupNumber: world.bed.group,
                                             peerId: bilalPeer, data: data)
                    }
                }
                XCTAssertEqual(world.realmManager.groupMemberHidesOnline(chat: world.chatKey, key: bilalKey)?.boolValue, after,
                               name)
                XCTAssertEqual(world.groups.groupMemberHidesOnline(withPublicKeyHex: bilalKey, in: world.chat), after, name)
                members += 1
            }
        }
        XCTAssertEqual(contacts, 19)
        XCTAssertEqual(members, 17)
    }

    /// sends: what goes to a contact (163), to a member who joined (0x72 to them) and to a group (0x72 to all), at each
    /// event, and whether the mark `changed` stands after it.
    func testWhatGoesAndWhenIsWhatTheVectorsSay() throws {
        let world = try makeWorld()
        let seen = try GroupTestBed.appClass("OCTOnlineSeen", as: OCTOnlineSeen.Type.self)
        world.groups.refreshPeers(for: world.chat)
        var count = 0
        for one in try vectors("sends") {
            let name = one["name"] as? String ?? "?"
            let setting = one["setting"] as? String ?? ""
            let changed = one["changed"] as? Bool ?? false
            try world.reset()
            world.tox.observer = one["observer"] as? Bool ?? false
            switch one["event"] as? String {
                case "contactOnline"?:
                    world.keep(setting, changed: changed)
                    world.connect(.UDP)
                case "contactLink"?:
                    world.keep(setting, changed: changed)
                    world.connect(.TCP)
                    world.tox.forgetSent()
                    world.connect(.UDP)
                case "memberJoined"?:
                    world.keep(setting, changed: changed)
                    world.groupsImpl.sendOnlineSeen(toPeerId: bilalPeer, groupNumber: world.bed.group)
                case "roleGiven"?:
                    world.keep(setting, changed: changed)
                    world.groupsImpl.tox(world.tox, groupModerationWithGroupNumber: world.bed.group, sourcePeerId: bilalPeer,
                                         targetPeerId: 0, event: .user)
                case "settingChosen"?:
                    world.keep(one["before"] as? String ?? "", changed: changed)
                    // Amina is online: toxcore has her link, and the change goes to her.
                    world.tox.connections[aminaNumber] = .UDP
                    world.user.onlineSeenBy = setting
                default:
                    XCTFail("\(name): no event \(one["event"] ?? "")")
            }
            XCTAssertEqual(world.tox.toContacts, [one["contact"] as? String].compactMap { $0 }, name)
            XCTAssertEqual(world.tox.toMembers, [one["member"] as? String].compactMap { $0 }.map { "\(bilalPeer) " + $0 }, name)
            XCTAssertEqual(world.tox.toGroups, [one["group"] as? String].compactMap { $0 }, name)
            XCTAssertEqual(seen.changed(in: world.realmManager), one["changedAfter"] as? Bool, name)
            count += 1
        }
        XCTAssertEqual(count, 20)
    }

    /// refused: packet 163 that toxcore refused goes again at the next try while the link stays, with the flags of that
    /// moment, once; a link gone or a change sent since takes its place.
    func testARefusedPacketGoesAgainAsTheVectorsSay() throws {
        let world = try makeWorld()
        var count = 0
        for one in try vectors("refused") {
            let name = one["name"] as? String ?? "?"
            try world.reset()
            world.tox.groupConnected = false
            world.keep(one["setting"] as? String ?? "", changed: true)
            let steps = try XCTUnwrap(one["steps"] as? [[String: Any]], name)
            for (index, step) in steps.enumerated() {
                let what = "\(name), step \(index + 1) \(step["step"] ?? "")"
                world.tox.takes = step["takes"] as? Bool ?? true
                switch step["step"] as? String {
                    case "online"?:
                        world.connect(.TCP)
                    case "offline"?:
                        world.connect(OCTToxConnectionStatus.none)
                    case "link"?:
                        world.connect(.UDP)
                    case "again"?:
                        world.retries.runFirst()
                    case let setting?:
                        XCTAssertNotNil(OnlineSeenBy(rawValue: setting), what)
                        world.user.onlineSeenBy = setting
                    case nil:
                        XCTFail(what)
                }
                XCTAssertEqual(world.tox.toContacts, [step["gives"] as? String].compactMap { $0 }, what)
                world.tox.forgetSent()
            }
            count += 1
        }
        XCTAssertEqual(count, 9)
    }

    /// kept: what a member asked stands on their row ("disk"), or in memory until their row is written ("memory"), or
    /// nowhere. A join is the row written by the read of the peers; a member gone is forgotten as the exit of a member
    /// who left or was removed forgets them (the three places, testTheLogsCarryCountsAndNoNameOrKey).
    func testWhatAMemberAskedIsKeptAsTheVectorsSay() throws {
        let world = try makeWorld()
        let members = { () -> OCTOnlineSeenMembers in
            return world.groupsImpl.onlineSeenMembers()
        }
        var count = 0
        for one in try vectors("kept") {
            let name = one["name"] as? String ?? "?"
            try world.reset()
            // Toxcore lists Bilal before his row is written: what he says may come first.
            world.realmManager.forgetGroupMember(withPublicKeyHex: bilalKey, for: world.chat)
            world.listBilal(role: .user, online: true)
            let steps = try XCTUnwrap(one["steps"] as? [[String: Any]], name)
            for (index, step) in steps.enumerated() {
                let what = "\(name), step \(index + 1) \(step["step"] ?? "")"
                switch step["step"] as? String {
                    case "row"?:
                        world.listBilal(role: .user, online: true)
                        world.groups.refreshPeers(for: world.chat)
                    case "asks"?:
                        world.groupsImpl.tox(world.tox, groupCustomPacketWithGroupNumber: world.bed.group, peerId: bilalPeer,
                                             data: OnlineSeenBy.nobody.memberPacket)
                    case "shown"?:
                        world.groupsImpl.tox(world.tox, groupCustomPacketWithGroupNumber: world.bed.group, peerId: bilalPeer,
                                             data: OnlineSeenBy.everyone.memberPacket)
                    case "gone"?:
                        world.members.peers = []
                        world.realmManager.forgetGroupMember(withPublicKeyHex: bilalKey, for: world.chat)
                        members().member(key: bilalKey, goneFrom: world.chatKey)
                    case "restart"?:
                        try world.start(configure: false)
                    case "offline"?:
                        world.listBilal(role: .user, online: false)
                        world.groups.refreshPeers(for: world.chat)
                    case "observer"?:
                        world.listBilal(role: .observer, online: world.members.peers.first?.online ?? false)
                        world.groupsImpl.tox(world.tox, groupModerationWithGroupNumber: world.bed.group, sourcePeerId: 0,
                                             targetPeerId: bilalPeer, event: .observer)
                    default:
                        XCTFail(what)
                }
                let asks = members().memberAsks(key: bilalKey, chat: world.chatKey)
                let waits = members().memberWaits(key: bilalKey, chat: world.chatKey)
                let row = world.realmManager.groupMemberHidesOnline(chat: world.chatKey, key: bilalKey)?.boolValue
                switch step["stands"] as? String {
                    case nil:
                        XCTAssertFalse(asks, what)
                        XCTAssertFalse(waits, what)
                        XCTAssertNotEqual(row, true, what)
                    case "disk"?:
                        XCTAssertTrue(asks, what)
                        XCTAssertEqual(row, true, what)
                    case "memory"?:
                        XCTAssertTrue(asks, what)
                        XCTAssertTrue(waits, what)
                        XCTAssertNotEqual(row, true, what)
                    case let other?:
                        XCTFail("\(what): stands \(other)")
                }
                XCTAssertEqual(world.groups.groupMemberHidesOnline(withPublicKeyHex: bilalKey, in: world.chat), asks, what)
            }
            count += 1
        }
        XCTAssertEqual(count, 8)
    }

    /// approximate: rule 1 of a contact (what Amina asks, our setting, a date from before a restore) and rule 2 of a member
    /// (Bilal alone; Yusuf with Amina behind him, online or away), as the app reads them from objcTox.
    func testWhosePresenceShowsApproximatelyIsWhatTheVectorsSay() throws {
        let world = try makeWorld()
        world.groups.refreshPeers(for: world.chat)
        let role = NSNumber(value: OCTToxGroupRole.user.rawValue)
        world.realmManager.rememberGroupMembers([["publicKeyHex": yusufKey, "name": "Yusuf", "role": role, "online": false]],
                                                for: world.chat, at: testNow - 600)
        let store = try XCTUnwrap(GroupTestBed.appClass("OCTGroupContactStore", as: OCTGroupContactStore.Type.self)
            .init(realmManager: world.realmManager))
        let link = try XCTUnwrap(GroupTestBed.appClass("OCTGroupContactLink", as: OCTGroupContactLink.Type.self)
            .init(contactPublicKeyHex: aminaKey, contactAddressHex: nil))
        store.saveLink(link, forMember: yusufKey.lowercased(), inGroup: try XCTUnwrap(world.chat.groupChatIdHex).lowercased())
        kept += [store, link]
        var count = 0
        for one in try vectors("approximate") {
            let name = one["name"] as? String ?? "?"
            let setting = try XCTUnwrap(OnlineSeenBy(rawValue: one["setting"] as? String ?? ""), name)
            let asks = one["asks"] as? Bool ?? false
            let contactAsks = one["contactAsks"] as? Bool
            let contactOnline = one["contactOnline"] as? Bool
            let dateFromFile = one["dateFromFile"] as? Bool ?? false
            let approximate = try XCTUnwrap(one["approximate"] as? Bool, name)
            if one["who"] as? String == "contact" {
                XCTAssertEqual(OnlineSeenRules.contactApproximate(setting: setting, asks: asks, dateFromFile: dateFromFile),
                               approximate, name)
                // All this device has of her is a time of an hour before the restore, or of an hour ago.
                OnlineSeenNow.update(setting: setting, restoredAt: dateFromFile ? testNow : 0)
                world.setAmina(["hidesOnline": asks, "connectionStatus": OCTToxConnectionStatus.none.rawValue,
                                "isConnected": false, "lastSeenOnlineInterval": testNow - 3600])
                XCTAssertEqual(OnlineSeenNow.contact(world.amina), approximate, name)
                if dateFromFile {
                    world.setAmina(["connectionStatus": OCTToxConnectionStatus.UDP.rawValue, "isConnected": true])
                    XCTAssertFalse(OnlineSeenNow.contact(world.amina), "\(name): what she asks comes with her link")
                }
            }
            else {
                XCTAssertEqual(OnlineSeenRules.memberApproximate(setting: setting, asks: asks, contactAsks: contactAsks,
                                                                 contactOnline: contactOnline), approximate, name)
                OnlineSeenNow.update(setting: setting, restoredAt: 0)
                let key = contactAsks == nil ? bilalKey : yusufKey
                if let contactAsks = contactAsks {
                    let status: OCTToxConnectionStatus = contactOnline == true ? .UDP : OCTToxConnectionStatus.none
                    world.setAmina(["hidesOnline": contactAsks, "connectionStatus": status.rawValue,
                                    "isConnected": contactOnline == true])
                }
                for member in [bilalKey, yusufKey] {
                    XCTAssertTrue(world.realmManager.setGroupMemberHidesOnline(member == key && asks, chat: world.chatKey,
                                                                               key: member), name)
                }
                let fact = world.onlineSeenOfMembers()[key]
                if contactAsks == nil && !asks {
                    XCTAssertNil(fact, name)
                }
                else {
                    XCTAssertEqual(fact?.asks, asks, name)
                    XCTAssertEqual(fact?.contactAsks?.boolValue, contactAsks, name)
                    XCTAssertEqual(fact?.contactOnline, contactOnline ?? false, name)
                }
                XCTAssertEqual(OnlineSeenNow.member(fact), approximate, name)
            }
            count += 1
        }
        XCTAssertEqual(count, 22)
    }

    /// named and offered: "online in «Book club»" only when nobody asks; somebody approximate is offered as somebody
    /// online, and New group says nothing of an invitation that waits for them (main, 22.12.2026).
    func testANameAndAnOfferFollowTheVectors() throws {
        var count = 0
        for one in try vectors("named") {
            let name = one["name"] as? String ?? "?"
            let setting = try XCTUnwrap(OnlineSeenBy(rawValue: one["setting"] as? String ?? ""), name)
            XCTAssertEqual(OnlineSeenRules.named(setting: setting, contactAsks: one["contactAsks"] as? Bool ?? false,
                                                 memberAsks: one["memberAsks"] as? Bool ?? false),
                           one["named"] as? Bool, name)
            count += 1
        }
        XCTAssertEqual(count, 6)

        count = 0
        let waits = String(localized: "air_invite_when_online")
        for one in try vectors("offered") {
            let name = one["name"] as? String ?? "?"
            let online = one["online"] as? Bool ?? false
            let approximate = one["approximate"] as? Bool ?? false
            let asOnline = try XCTUnwrap(one["asOnline"] as? Bool, name)
            XCTAssertEqual(OnlineSeenRules.offeredAsOnline(online: online, approximate: approximate), asOnline, name)
            let candidate = AirInviteCandidate(friendNumber: aminaNumber, publicKey: aminaKey, name: "Amina", isOnline: false,
                                               isMember: false)
                .with(isOnline: online, approximate: approximate ? .recently : nil)
            XCTAssertFalse(approximate && candidate.isOnline, "\(name): no dot on somebody approximate")
            XCTAssertEqual(AirInviteList.note(for: candidate) != waits, asOnline, name)
            count += 1
        }
        XCTAssertEqual(count, 4)
    }

    /// dot: the online dot of a person's row, of a member, and never of a group, Saved Messages, Khandaq Community, a
    /// request or your own tile; the rows drawn show it as the rule says.
    func testTheDotIsWhereTheVectorsPutIt() throws {
        var count = 0
        for one in try vectors("dot") {
            let name = one["name"] as? String ?? "?"
            let online = one["online"] as? Bool ?? false
            let ownNode: AirNetworkState = one["ownNodeOnline"] as? Bool == true ? .direct : .offline
            let approximate = one["approximate"] as? Bool ?? false
            let shows = try XCTUnwrap(one["shows"] as? Bool, name)
            let got: Bool
            switch one["tile"] as? String {
                case "person"?:
                    let reach = (online ? AirReach.direct : .away(secondsAgo: 600)).shownAs(approximately: approximate)
                        .known(ownNode: ownNode)
                    got = try rowShowsDot(entry("p1", kind: .direct, reach: reach), name)
                case "member"?:
                    let member = AirGroupMember(peerId: bilalPeer, name: "Bilal", publicKey: bilalKey, role: .user,
                                                isOnline: online, lastSeen: online ? 0 : testNow - 600, isSelf: false)
                        .shown(approximately: approximate)
                    let counts = AirGroupMemberCounts.make(isPublic: false, connected: true, now: testNow, you: nil,
                                                           live: [member], known: [], peerCount: 2, ownNode: ownNode)
                    let shown = try XCTUnwrap(counts.current.first { $0.publicKey == bilalKey }, name)
                    got = shown.showsDot
                    let row = AirGroupMemberRow(member: shown, status: AirGroupRoster.statusLine(for: shown, now: testNow),
                                                presence: AirGroupRoster.presenceLine(for: shown, now: testNow), opens: true)
                    XCTAssertEqual(shownDots(in: row), got ? 1 : 0, name)
                case "group"?:
                    got = try rowShowsDot(entry("g1", kind: .group, reach: .group(online: 3)), name)
                case "saved"?:
                    got = try rowShowsDot(entry("s1", kind: .saved, reach: .local), name)
                case "community"?:
                    var community = entry("c1", kind: .group, reach: .group(online: 3))
                    community.isPinned = true
                    XCTAssertTrue(community.isCommunity, name)
                    got = try rowShowsDot(community, name)
                case "request"?:
                    let cell = AirRequestCell(style: .default, reuseIdentifier: AirRequestCell.reuseIdentifier)
                    cell.configure(with: AirRequest(id: aminaKey, publicKey: aminaKey, message: "Salam", timeText: "12:00",
                                                    date: testNow))
                    got = shownDots(in: cell) > 0
                case "own"?:
                    let you = AirGroupMember(peerId: 0, name: "AZ iOS", publicKey: ownGroupKey, role: .founder, isOnline: true,
                                             lastSeen: 0, isSelf: true)
                    let counts = AirGroupMemberCounts.make(isPublic: false, connected: true, now: testNow, you: you, live: [],
                                                           known: [], peerCount: 1, ownNode: ownNode)
                    got = try XCTUnwrap(counts.current.first, name).showsDot
                default:
                    XCTFail("\(name): no tile \(one["tile"] ?? "")")
                    continue
            }
            XCTAssertEqual(got, shows, name)
            count += 1
        }
        XCTAssertEqual(count, 14)
    }

    /// words and order: the words of 12.7 at their bounds, by milliseconds and by the seconds the app keeps; the members
    /// approximate among the others, by role, then those shown online, then by the date shown.
    func testTheWordsAndTheOrderOfTheMembersFollowTheVectors() throws {
        var count = 0
        for one in try vectors("words") {
            let name = one["name"] as? String ?? "?"
            let online = one["online"] as? Bool ?? false
            let ago = (one["seenMsAgo"] as? NSNumber)?.int64Value
            let word = one["word"] as? String
            XCTAssertEqual(OnlineSeenWords.of(online: online, seenMsAgo: ago).rawValue, word, name)
            XCTAssertEqual(OnlineSeenWords.of(online: online, secondsAgo: ago.map { TimeInterval($0) / 1000 }).rawValue, word, name)
            count += 1
        }
        XCTAssertEqual(count, 13)
        XCTAssertEqual([OnlineSeenWords.recently, .week, .month, .long].map { $0.key },
                       ["air_seen_recently", "air_seen_week", "air_seen_month", "air_seen_long_ago"])

        let roles: [String: OCTToxGroupRole] = ["founder": .founder, "moderator": .moderator, "member": .user,
                                                "observer": .observer]
        count = 0
        for one in try vectors("order") {
            let name = one["name"] as? String ?? "?"
            var live: [AirGroupMember] = []
            var known: [AirGroupMember] = []
            for (index, person) in try XCTUnwrap(one["members"] as? [[String: Any]], name).enumerated() {
                let title = person["name"] as? String ?? ""
                let online = person["online"] as? Bool ?? false
                let seen = (person["seenMsAgo"] as? NSNumber).map { testNow - $0.doubleValue / 1000 } ?? 0
                let role = try XCTUnwrap(roles[person["role"] as? String ?? ""], name)
                // Toxcore lists those online; this device keeps the others with when it last saw them.
                let member = AirGroupMember(peerId: online ? UInt32(index + 1) : AirGroupMember.unlistedPeerId, name: title,
                                            publicKey: title.uppercased(), role: role, isOnline: online, lastSeen: seen,
                                            isSelf: false, cleanName: title, approximate: person["approximate"] as? Bool ?? false)
                if online {
                    live.append(member)
                }
                else {
                    known.append(member)
                }
            }
            let counts = AirGroupMemberCounts.make(isPublic: false, connected: true, now: testNow, you: nil, live: live,
                                                   known: known, peerCount: live.count, ownNode: .direct)
            XCTAssertEqual(counts.current.map { $0.name }, one["current"] as? [String] ?? ["?"], name)
            XCTAssertEqual(counts.old.map { $0.name }, one["old"] as? [String] ?? ["?"], name)
            count += 1
        }
        XCTAssertEqual(count, 6)
    }

    /// list: All by presence in no case, whatever the setting and our own node; the filter Online with no row to show
    /// says why (12.8), with the reason of the rule.
    func testTheChatListUnderEachSettingFollowsTheVectors() throws {
        var count = 0
        for one in try vectors("list") {
            let name = one["name"] as? String ?? "?"
            let setting = try XCTUnwrap(OnlineSeenBy(rawValue: one["setting"] as? String ?? ""), name)
            let ownNodeOnline = one["ownNodeOnline"] as? Bool ?? false
            let searching = one["searching"] as? Bool ?? false
            let ownNode: AirNetworkState = ownNodeOnline ? .direct : .offline
            // The rows as the data source makes them: approximate for everybody while we ask contacts.
            let approximate = OnlineSeenRules.contactApproximate(setting: setting, asks: false)
            let here = entry("a", kind: .direct, reach: AirReach.direct.shownAs(approximately: approximate).known(ownNode: ownNode))
            let away = entry("b", kind: .direct,
                             reach: AirReach.away(secondsAgo: 600).shownAs(approximately: approximate).known(ownNode: ownNode))
            let all = AirListBuilder.build(entries: [here, away], requests: [], filter: .all, query: "", ownNode: ownNode,
                                           onlineSeenBy: setting)
            XCTAssertEqual(one["byPresence"] as? Bool, false, name)
            XCTAssertEqual(all.sections.map { $0.kind }, [.chats], name)
            let online = AirListBuilder.build(entries: [away], requests: [], filter: .online, query: searching ? "zz" : "",
                                              ownNode: ownNode, onlineSeenBy: setting)
            XCTAssertTrue(online.sections.isEmpty, name)
            XCTAssertEqual(emptyName(online.emptyState), one["emptyOnline"] as? String, name)
            XCTAssertEqual(OnlineSeenRules.emptyOnline(setting: setting, ownNodeOnline: ownNodeOnline, searching: searching).rawValue,
                           one["emptyOnline"] as? String, name)
            count += 1
        }
        XCTAssertEqual(count, 7)
    }

    /// backupWrites and backupReads: the setting goes into a backup only once it was changed; read back it is kept only
    /// as one of its three values, and a restore marks it changed whatever the backup said, at the time of the restore.
    func testTheBackupWritesAndReadsTheSettingAsTheVectorsSay() throws {
        let world = try makeWorld()
        var count = 0
        for one in try vectors("backupWrites") {
            let name = one["name"] as? String ?? "?"
            world.keep(one["setting"] as? String ?? "", changed: one["changed"] as? Bool ?? false)
            var snapshot = ProfileBackupExport.Snapshot()
            snapshot.onlineSeenBy = ProfileBackupExport.onlineSeenBy(of: world.user)
            var section = ProfileBackupExport.profileSection(snapshot)
            section["blocked"] = nil
            let written = try XCTUnwrap(try JSONSerialization.jsonObject(with: ProfileBackup.jsonBytes(.object(section)))
                as? NSDictionary, name)
            XCTAssertEqual(written, try XCTUnwrap(one["profile"] as? NSDictionary, name), name)
            count += 1
        }
        XCTAssertEqual(count, 4)

        count = 0
        var reads: [OnlineSeenBy?] = []
        for one in try vectors("backupReads") {
            let name = one["name"] as? String ?? "?"
            let profile = try XCTUnwrap(one["profile"] as? [String: Any], name)
            let made = try ProfileBackup.readProfile(try JSONSerialization.data(withJSONObject: profile))
            let read = made[OnlineSeenBy.backupKey]?.string.flatMap { OnlineSeenBy(rawValue: $0) }
            XCTAssertEqual((read ?? .everyone).rawValue, one["setting"] as? String, name)
            XCTAssertEqual(one["changed"] as? Bool, true, name)
            if !reads.contains(where: { $0 == read }) {
                reads.append(read)
            }
            count += 1
        }
        XCTAssertEqual(count, 9)
        XCTAssertEqual(reads.count, 4)
        for read in reads {
            let restored = try restoredValues(onlineSeenBy: read)
            let what = read?.rawValue ?? "not said"
            XCTAssertEqual(restored.setting, read?.rawValue, what)
            XCTAssertEqual(restored.changed, "1", what)
            XCTAssertEqual(restored.restored, String(format: "%.3f", Double(backupNowMs) / 1000), what)
        }
    }

    /// onlineSeenBy.lines of the backup's vectors: one of the three values alone is kept, the line read either way, and
    /// a setting kept writes the line itself.
    func testTheLinesOfTheBackupReadAsTheReferenceReadsThem() throws {
        let vectors = try AppearanceCascadeTests.json("tools/profile-backup/profile_backup_vectors.json")
        let lines = try XCTUnwrap((vectors["onlineSeenBy"] as? [String: Any])?["lines"] as? [[String: Any]])
        XCTAssertEqual(lines.count, 10)
        var kept = 0
        for one in lines {
            let name = one["case"] as? String ?? "?"
            let text = one["line"] as? String ?? ""
            let reads = try XCTUnwrap(one["reads"] as? NSDictionary, name)
            let made = try ProfileBackup.readProfile(Data(text.utf8))
            let got = try XCTUnwrap(try JSONSerialization.jsonObject(with: ProfileBackup.jsonBytes(.object(made))) as? NSDictionary,
                                    name)
            XCTAssertEqual(got, reads, name)
            guard let setting = made[OnlineSeenBy.backupKey]?.string.flatMap({ OnlineSeenBy(rawValue: $0) }) else {
                continue
            }
            kept += 1
            var snapshot = ProfileBackupExport.Snapshot()
            snapshot.communityHintSeen = reads["communityHintSeen"] as? Bool ?? false
            snapshot.onlineSeenBy = setting
            XCTAssertEqual(String(data: ProfileBackup.jsonBytes(.object(ProfileBackupExport.profileSection(snapshot))),
                                  encoding: .utf8), text, name)
        }
        XCTAssertEqual(kept, 4)
    }

    // MARK: - 12.9: a profile restored or moved in

    /// Rules 2, 3 and 6: a Tox save moved in notes its time in the folder where its profile opens; the start takes it
    /// before toxcore starts, marks the setting changed at that time, and tells every contact again as they come online.
    /// Until a contact's link is up, all this device has of them is a date from before: their presence is approximate.
    func testAToxSaveMovedInTellsEverybodyAgain() throws {
        let seen = try GroupTestBed.appClass("OCTOnlineSeen", as: OCTOnlineSeen.Type.self)
        let folder = try makeDirectory("online-seen-import")
        let configuration = try XCTUnwrap(OCTManagerConfiguration.configurationWithBaseDirectory(folder.path))
        XCTAssertEqual(URL(fileURLWithPath: configuration.fileStorage.pathForToxSaveFile).deletingLastPathComponent()
            .standardizedFileURL.path, folder.standardizedFileURL.path,
                       "the import notes the time in a folder the start does not read")

        let world = try makeWorld()
        let directory = world.bed.directory
        let noted = directory.appendingPathComponent("kq-online-seen-imported")
        XCTAssertTrue(seen.noteImport(in: directory.path, at: Date(timeIntervalSince1970: testNow)))
        XCTAssertTrue(FileManager.default.fileExists(atPath: noted.path))
        XCTAssertFalse(seen.changed(in: world.realmManager))
        XCTAssertTrue(seen.takeImport(in: world.realmManager, directory: directory.path))
        XCTAssertTrue(seen.changed(in: world.realmManager))
        XCTAssertEqual(seen.restoredAt(in: world.realmManager), testNow, accuracy: 0.001)
        XCTAssertFalse(FileManager.default.fileExists(atPath: noted.path), "the note stays after the start")
        XCTAssertFalse(seen.takeImport(in: world.realmManager, directory: directory.path), "a second start took it again")
        XCTAssertEqual(world.user.onlineSeenBy, kOCTOnlineSeenEveryone)
        XCTAssertTrue(world.user.onlineSeenByChanged)

        world.setAmina(["connectionStatus": OCTToxConnectionStatus.none.rawValue, "isConnected": false,
                        "lastSeenOnlineInterval": testNow - 86_400])
        OnlineSeenNow.update(from: world.user)
        XCTAssertEqual(OnlineSeenNow.restoredAt, testNow)
        XCTAssertTrue(OnlineSeenNow.contact(world.amina), "a date from before the import is shown as it was")

        world.tox.connections[aminaNumber] = .UDP
        try world.start(configure: true)
        XCTAssertEqual(world.tox.toContacts, [OnlineSeenBy.everyone.contactPacket].map(hex), "Amina was not told again")
        XCTAssertFalse(OnlineSeenNow.contact(world.amina), "what she asks comes with her link")
    }

    /// Rule 5: an iPhone back from an iCloud or Finder backup has the store of that day and not the file those backups
    /// leave out; its start marks the setting changed at that moment and puts the file back.
    func testAPhoneBackFromItsBackupTellsEverybodyAgain() throws {
        let seen = try GroupTestBed.appClass("OCTOnlineSeen", as: OCTOnlineSeen.Type.self)
        let world = try makeWorld()
        let directory = world.bed.directory.path
        let file = world.bed.directory.appendingPathComponent("kq-online-seen-here")
        let first = Date(timeIntervalSince1970: testNow)
        XCTAssertFalse(seen.checkBackupRestore(in: world.realmManager, directory: directory, now: first), "the first start")
        XCTAssertTrue(FileManager.default.fileExists(atPath: file.path))
        XCTAssertEqual(try file.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true,
                       "a backup of the phone would keep the file")
        XCTAssertFalse(seen.changed(in: world.realmManager))
        XCTAssertFalse(seen.checkBackupRestore(in: world.realmManager, directory: directory, now: first.addingTimeInterval(60)))
        XCTAssertFalse(seen.changed(in: world.realmManager))

        try FileManager.default.removeItem(at: file)
        let back = first.addingTimeInterval(86_400)
        XCTAssertTrue(seen.checkBackupRestore(in: world.realmManager, directory: directory, now: back))
        XCTAssertTrue(seen.changed(in: world.realmManager))
        XCTAssertEqual(seen.restoredAt(in: world.realmManager), back.timeIntervalSince1970, accuracy: 0.001)
        XCTAssertTrue(FileManager.default.fileExists(atPath: file.path), "the file is not back")
        XCTAssertFalse(seen.checkBackupRestore(in: world.realmManager, directory: directory, now: back.addingTimeInterval(60)))
        XCTAssertEqual(seen.restoredAt(in: world.realmManager), back.timeIntervalSince1970, accuracy: 0.001)
        XCTAssertFalse(seen.checkBackupRestore(in: world.realmManager, directory: "", now: back))
    }

    // MARK: - A join and the first seconds after a start

    /// 12.2: a member who joins is told at once, to them alone, as toxcore reports the join.
    func testAMemberWhoJoinsIsToldAtOnce() throws {
        let world = try makeWorld()
        world.keep(kOCTOnlineSeenNobody, changed: true)
        world.groupsImpl.tox(world.tox, groupPeerJoinWithGroupNumber: world.bed.group, peerId: bilalPeer)
        XCTAssertEqual(world.tox.toMembers, ["\(bilalPeer) " + hex(OnlineSeenBy.nobody.memberPacket)])
        XCTAssertEqual(world.tox.toGroups, [])
        // The reads of the peers the join asked for.
        RunLoop.main.run(until: Date().addingTimeInterval(0.4))
    }

    /// The first seconds after a start (main, 22.12.2026): Amina and Bilal said in an earlier session that they chose
    /// Nobody. The app starts again, Amina's link comes up at once and Bilal is online in «Book club»: before either says
    /// anything again, neither has a dot, the filter Online lists neither, and New group offers Amina approximately.
    func testFromTheStartNobodyWhoChoseNobodyHasADot() throws {
        let world = try makeWorld()
        world.groups.refreshPeers(for: world.chat)
        world.deliverFromAmina([UInt8](OnlineSeenBy.nobody.contactPacket))
        drainMain()
        XCTAssertTrue(world.amina.hidesOnline)
        world.groupsImpl.tox(world.tox, groupCustomPacketWithGroupNumber: world.bed.group, peerId: bilalPeer,
                             data: OnlineSeenBy.nobody.memberPacket)
        XCTAssertEqual(world.realmManager.groupMemberHidesOnline(chat: world.chatKey, key: bilalKey)?.boolValue, true)

        world.tox.connections[aminaNumber] = .UDP
        world.tox.forgetSent()
        try world.start(configure: true)
        XCTAssertEqual(world.tox.toContacts, [], "a profile that never changed the setting asks nobody")
        XCTAssertEqual(world.amina.connectionStatus, .UDP)
        XCTAssertTrue(world.amina.hidesOnline, "what she asked went with the start")
        OnlineSeenNow.update(from: world.user)
        XCTAssertEqual(OnlineSeenNow.setting, .everyone)
        XCTAssertTrue(OnlineSeenNow.contact(world.amina))

        let (list, source, _) = try chatList(on: world)
        let amina = try XCTUnwrap(entry(aminaKey, in: source), "the list has no row of Amina")
        XCTAssertEqual(amina.reach, .approximate(.direct))
        XCTAssertFalse(AirRowCell.showsOnlineDot(amina))
        try tapOnline(in: list)
        waitUntil { source.snapshot.emptyState != nil }
        XCTAssertNil(entry(aminaKey, in: source), "the filter Online lists Amina")
        XCTAssertEqual(source.snapshot.emptyState, .noOnline)

        let candidate = try XCTUnwrap(AirInviteCandidates.load(from: OCTSubmanagerObjectsMock(realm: world.realmManager.realm),
                                                               memberKeys: [], ownNode: .direct)
            .first { $0.publicKey == aminaKey })
        XCTAssertFalse(candidate.isOnline)
        XCTAssertEqual(candidate.approximate, .recently)
        XCTAssertEqual(AirInviteList.note(for: candidate), OnlineSeenWords.recently.text)

        let now = Date().timeIntervalSince1970
        let counts = AirGroupMembers.counts(chat: world.chat, submanagerGroups: world.groups, now: now, ownNode: .direct)
        let bilal = try XCTUnwrap(counts.current.first { $0.publicKey.uppercased() == bilalKey }, "Bilal is not a member")
        XCTAssertTrue(bilal.isOnline)
        XCTAssertTrue(bilal.approximate)
        XCTAssertFalse(bilal.showsDot)
        XCTAssertEqual(AirGroupRoster.presenceLine(for: bilal, now: now), OnlineSeenWords.recently.text)
    }

    /// Our own Nobody (main, 22.12.2026): chosen while Amina is online it goes to her and to «Book club»; at the next
    /// start it goes to her again as her link comes up. Everybody shows approximately, Bilal too though he asks nothing;
    /// the filter Online says why it is empty (12.8, the words of section 8) and its button opens Settings > Privacy.
    func testUnderNobodyTheFilterOnlineSaysWhyAndOpensPrivacy() throws {
        let world = try makeWorld()
        world.groups.refreshPeers(for: world.chat)
        world.connect(.UDP)
        XCTAssertEqual(world.tox.toContacts, [], "a profile that never changed the setting asks nobody")
        world.user.onlineSeenBy = kOCTOnlineSeenNobody
        XCTAssertEqual(world.tox.toContacts, [hex(OnlineSeenBy.nobody.contactPacket)])
        XCTAssertEqual(world.tox.toGroups, [hex(OnlineSeenBy.nobody.memberPacket)])

        world.tox.forgetSent()
        try world.start(configure: true)
        XCTAssertEqual(world.tox.toContacts, [hex(OnlineSeenBy.nobody.contactPacket)], "Amina was not asked at the start")
        OnlineSeenNow.update(from: world.user)
        XCTAssertEqual(OnlineSeenNow.setting, .nobody)

        let (list, source, requests) = try chatList(on: world)
        let amina = try XCTUnwrap(entry(aminaKey, in: source), "the list has no row of Amina")
        XCTAssertEqual(amina.reach, .approximate(.direct))
        try tapOnline(in: list)
        let table = try XCTUnwrap(tables(in: list.view).first)
        waitUntil { table.tableFooterView is AirEmptyView }
        XCTAssertEqual(source.snapshot.emptyState, .presenceHidden)
        let empty = try XCTUnwrap(table.tableFooterView as? AirEmptyView, "the filter Online does not say why it is empty")
        XCTAssertEqual(empty.titleLabel.text, String(localized: "air_empty_presence_hidden_title"))
        XCTAssertEqual(empty.bodyLabel.text, String(localized: "air_empty_presence_hidden_body"))
        XCTAssertEqual(empty.button.accessibilityLabel, String(localized: "air_empty_presence_hidden_open"))
        empty.button.sendActions(for: .touchUpInside)
        XCTAssertEqual(requests.privacy, 1, "the button does not open Privacy")
        XCTAssertEqual(String(describing: try XCTUnwrap(SettingsTabCoordinator.privacyOptions["ToShowKey"])), "privacy")

        let candidate = try XCTUnwrap(AirInviteCandidates.load(from: OCTSubmanagerObjectsMock(realm: world.realmManager.realm),
                                                               memberKeys: [], ownNode: .direct)
            .first { $0.publicKey == aminaKey })
        XCTAssertEqual(candidate.approximate, .recently)
        XCTAssertNotEqual(AirInviteList.note(for: candidate), String(localized: "air_invite_when_online"))

        let counts = AirGroupMembers.counts(chat: world.chat, submanagerGroups: world.groups, now: Date().timeIntervalSince1970,
                                            ownNode: .direct)
        let bilal = try XCTUnwrap(counts.current.first { $0.publicKey.uppercased() == bilalKey }, "Bilal is not a member")
        XCTAssertNotEqual(world.realmManager.groupMemberHidesOnline(chat: world.chatKey, key: bilalKey)?.boolValue, true,
                          "Bilal asks nothing")
        XCTAssertTrue(bilal.approximate)
        XCTAssertFalse(bilal.showsDot)
        let you = try XCTUnwrap(counts.current.first { $0.isSelf })
        XCTAssertFalse(you.approximate, "your own row is never approximate")
    }

    // MARK: - The words, the wiring and the logs

    /// Section 8: the words of every client, in each language the app ships, and the table itself in en, ru, ar and zh.
    func testTheWordsAreTheTableOfSection8() throws {
        let keys = ["air_privacy_online_seen", "air_privacy_online_seen_everyone", "air_privacy_online_seen_contacts",
                    "air_privacy_online_seen_nobody", nil, nil, "air_empty_presence_hidden_title",
                    "air_empty_presence_hidden_body", "air_empty_presence_hidden_open", "air_seen_recently", "air_seen_week",
                    "air_seen_month", "air_seen_long_ago"]
        assertTranslated(keys.compactMap { $0 } + ["air_privacy_online_seen_note"])
        let doc = try source("docs/DESIGN-online-badge.md")
        let part = try XCTUnwrap(doc.components(separatedBy: "## 8. Strings").dropFirst().first?
            .components(separatedBy: "## 9.").first)
        let rows = part.components(separatedBy: "\n")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { $0.hasPrefix("| ") && !$0.hasPrefix("| What") }
            .map(cells)
        XCTAssertEqual(rows.count, keys.count)
        XCTAssertTrue(rows.allSatisfy { $0.count == 5 })
        guard rows.count == keys.count, rows.allSatisfy({ $0.count == 5 }) else {
            return
        }
        for (column, language) in [(1, "en"), (2, "ru"), (3, "ar"), (4, "zh")] {
            let table = try XCTUnwrap(strings(language), language)
            for (index, key) in keys.enumerated() {
                if let key = key {
                    XCTAssertEqual(table[key], rows[index][column], "\(language) \(key)")
                }
            }
            // The note and its last sentence are one string, with a space between them but in Chinese.
            let note = rows[4][column] + (language == "zh" ? "" : " ") + rows[5][column]
            XCTAssertEqual(table["air_privacy_online_seen_note"], note, "\(language) the note")
        }
        let copy = ChatListController.emptyCopy(for: .presenceHidden)
        XCTAssertEqual(copy.title, String(localized: "air_empty_presence_hidden_title"))
        XCTAssertEqual(copy.body, String(localized: "air_empty_presence_hidden_body"))
        XCTAssertEqual(copy.action, String(localized: "air_empty_presence_hidden_open"))
        XCTAssertEqual(ChatListController.emptyGlyph(for: .presenceHidden), "circle-dot")
        XCTAssertNotNil(AirIcon.image("circle-dot"))
    }

    /// 12.9 and 12.8 as the app is put together: the store of a profile is read for an import and for a backup of the
    /// phone before the manager and toxcore start; the import notes its time once the save is written and before the
    /// profile opens; the session reads the setting before its first screen, Settings after each choice; the button of
    /// the filter Online goes to Settings > Privacy.
    func testTheStartTheSettingAndTheRoutesAreWiredAsTheRulesSay() throws {
        let factory = try source(objcToxSources + "OCTManagerFactory.m")
        assertOrder(factory, ["[[OCTRealmManager alloc] initWithDatabaseFileURL:databaseFileURL",
                              "[OCTOnlineSeen takeImportIn:realmManager directory:profileDirectory];",
                              "[OCTOnlineSeen checkBackupRestoreIn:realmManager directory:profileDirectory now:[NSDate date]];",
                              "[[OCTManagerImpl alloc] initWithConfiguration:configuration"], "OCTManagerFactory.m")
        XCTAssertTrue(factory.contains("[configuration.fileStorage.pathForToxSaveFile stringByDeletingLastPathComponent]"))
        let login = try source("khandaq-ios/Antidote/LoginCoordinator.swift")
        assertOrder(login, ["try file.data.write(to: URL(fileURLWithPath: configuration.fileStorage.pathForToxSaveFile)",
                            "OCTOnlineSeen.noteImport(in: path, at: Date())",
                            "open(folder, secret: secret) { [weak self] result in"], "LoginCoordinator.swift")
        let session = try source("khandaq-ios/Antidote/ActiveSessionCoordinator.swift")
        assertOrder(session, ["OnlineSeenNow.update(from: toxManager.user)", "FriendsTabCoordinator(theme:"],
                    "ActiveSessionCoordinator.swift")
        XCTAssertTrue(matches(session, "func chatsTabCoordinatorShowPrivacySettings\\(_ coordinator: ChatsTabCoordinator\\) \\{"
            + "\\s*showSettings\\(options: SettingsTabCoordinator\\.privacyOptions, animated: true\\)"), "the session")
        let chats = try source("khandaq-ios/Antidote/ChatsTabCoordinator.swift")
        XCTAssertTrue(matches(chats, "func chatListControllerDidRequestPrivacySettings\\(_ controller: ChatListController\\) \\{"
            + "\\s*delegate\\?\\.chatsTabCoordinatorShowPrivacySettings\\(self\\)"), "the tab of the chats")
        let settings = try source("khandaq-ios/Antidote/SettingsTabCoordinator.swift")
        assertOrder(settings, ["privacy.onOnlineSeenChoose = {", "user.onlineSeenBy = setting.rawValue",
                               "OnlineSeenNow.update(from: user)", "return privacy"], "SettingsTabCoordinator.swift")
    }

    /// Only counts in the logs, no name and no key (main, 22.12.2026): the eight lines of objcTox, their formats and what
    /// they print. And what a member asked goes with their row at each of the three places a member is forgotten.
    func testTheLogsCarryCountsAndNoNameOrKey() throws {
        let statement = try NSRegularExpression(pattern: "OCTLog\\w*\\(@\"online seen:[^;]*\\);")
        let literal = try NSRegularExpression(pattern: "@\"(?:[^\"\\\\]|\\\\.)*\"")
        let format = try NSRegularExpression(pattern: "%(l{0,2}[A-Za-z@])")
        let word = try NSRegularExpression(pattern: "[A-Za-z_][A-Za-z0-9_]*")
        let allowed: Set<String> = ["self", "asksContacts", "asksMembers", "after", "unsigned", "long", "online", "count",
                                    "hidesOnline", "asks", "sent", "groups"]
        var lines = 0
        for file in ["Submanagers/OCTOnlineSeen.m", "Submanagers/OCTOnlineSeenSenders.m", "Submanagers/OCTSubmanagerFriendsImpl.m",
                     "Submanagers/OCTSubmanagerGroupsImpl.m"] {
            let text = try source(objcToxSources + file) as NSString
            for found in statement.matches(in: text as String, range: NSRange(location: 0, length: text.length)) {
                lines += 1
                let line = text.substring(with: found.range) as NSString
                guard let message = literal.firstMatch(in: line as String, range: NSRange(location: 0, length: line.length)) else {
                    XCTFail("\(file): \(line)")
                    continue
                }
                let words = line.substring(with: message.range) as NSString
                for spec in format.matches(in: words as String, range: NSRange(location: 0, length: words.length)) {
                    XCTAssertTrue(["d", "lu", "@"].contains(words.substring(with: spec.range(at: 1))), "\(file): \(line)")
                }
                let rest = line.substring(from: message.range.location + message.range.length) as NSString
                let bare = literal.stringByReplacingMatches(in: rest as String, range: NSRange(location: 0, length: rest.length),
                                                            withTemplate: "\"\"") as NSString
                for name in word.matches(in: bare as String, range: NSRange(location: 0, length: bare.length)) {
                    let printed = bare.substring(with: name.range)
                    XCTAssertTrue(allowed.contains(printed), "\(file): \(printed) in \(line)")
                }
            }
        }
        XCTAssertEqual(lines, 8)

        let groups = try source(objcToxSources + "Submanagers/OCTSubmanagerGroupsImpl.m")
        XCTAssertEqual(groups.components(separatedBy: "forgetGroupMemberWithPublicKeyHex:").count - 1, 3)
        let pair = try NSRegularExpression(pattern: "forgetGroupMemberWithPublicKeyHex:(\\w+) forChat:chat\\];\\s*//[^\\n]*\\n"
            + "\\s*if \\(\\1\\.length > 0\\) \\{\\s*\\[\\[self onlineSeenMembers\\] memberWithKey:\\1 "
            + "goneFromChat:chat\\.uniqueIdentifier\\];")
        XCTAssertEqual(pair.numberOfMatches(in: groups, range: NSRange(location: 0, length: (groups as NSString).length)), 3,
                       "a member forgotten keeps what they asked")
    }

    // MARK: - Helpers

    private func makeWorld() throws -> PresenceWorld {
        let world = try PresenceWorld()
        self.world = world
        return world
    }

    private func makeDirectory(_ name: String) throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("\(name)-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        return directory
    }

    private func vectorsFile() throws -> [String: Any] {
        return try AppearanceCascadeTests.json("tools/presence/presence_vectors.json")
    }

    private func vectors(_ family: String) throws -> [[String: Any]] {
        let cases = try XCTUnwrap(try vectorsFile()["cases"] as? [String: Any])
        return try XCTUnwrap(cases[family] as? [[String: Any]], "the vectors have no \(family)")
    }

    private func source(_ path: String) throws -> String {
        return try String(contentsOf: repository.appendingPathComponent(path), encoding: .utf8)
    }

    private func matches(_ text: String, _ pattern: String) -> Bool {
        guard let expression = try? NSRegularExpression(pattern: pattern) else {
            return false
        }
        return expression.firstMatch(in: text, range: NSRange(location: 0, length: (text as NSString).length)) != nil
    }

    /// Each of `parts` in `text`, one after the other.
    private func assertOrder(_ text: String, _ parts: [String], _ what: String, file: StaticString = #file, line: UInt = #line) {
        var from = text.startIndex
        for part in parts {
            guard let found = text.range(of: part, range: from..<text.endIndex) else {
                XCTFail("\(what): no \(part) after the one before it", file: file, line: line)
                return
            }
            from = found.upperBound
        }
    }

    /// The cells of a row of a Markdown table.
    private func cells(_ row: String) -> [String] {
        var line = row
        if line.hasPrefix("|") {
            line.removeFirst()
        }
        if line.hasSuffix("|") {
            line.removeLast()
        }
        return line.components(separatedBy: " | ").map { $0.trimmingCharacters(in: .whitespaces) }
    }

    private func strings(_ language: String) -> [String: String]? {
        guard let path = Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                          forLocalization: language) else {
            return nil
        }
        return NSDictionary(contentsOfFile: path) as? [String: String]
    }

    /// The main queue runs what was put on it so far: the receive path of toxcore hops there before it calls objcTox.
    private func drainMain() {
        let drained = expectation(description: "the main queue ran what was put on it")
        DispatchQueue.main.async {
            drained.fulfill()
        }
        wait(for: [drained], timeout: 5)
    }

    /// Runs the main loop until `done` holds, 5 s at the most.
    private func waitUntil(_ done: () -> Bool) {
        let deadline = Date().addingTimeInterval(5)
        while !done() && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
    }

    private func entry(_ id: String, kind: AirEntry.Kind, reach: AirReach) -> AirEntry {
        return AirEntry(id: id, kind: kind, title: "Amina", reach: reach, preview: "Salam", previewStyle: .message,
                        lastDelivery: nil, timeText: "12:00", activity: 1, transitCount: 0, unreadCount: 0, isFavorite: false,
                        avatarData: nil, tone: 1)
    }

    /// Whether the rule shows the dot on the row of `entry`, and the row drawn shows it so.
    private func rowShowsDot(_ entry: AirEntry, _ name: String) throws -> Bool {
        let shows = AirRowCell.showsOnlineDot(entry)
        let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
        cell.configure(with: entry, photo: nil)
        XCTAssertEqual(shownDots(in: cell), shows ? 1 : 0, name)
        return shows
    }

    private func shownDots(in view: UIView) -> Int {
        let own = (view as? AirOnlineDot)?.isShown == true ? 1 : 0
        return view.subviews.reduce(own) { $0 + shownDots(in: $1) }
    }

    private func emptyName(_ state: AirEmptyState?) -> String? {
        guard let state = state else {
            return nil
        }
        switch state {
            case .noOnline:
                return "noOnline"
            case .presenceHidden:
                return "presenceHidden"
            case .presenceUnknown:
                return "presenceUnknown"
            case .noMatch:
                return "noMatch"
            default:
                return String(describing: state)
        }
    }

    private func entry(_ id: String, in source: AirListDataSource) -> AirEntry? {
        for section in source.snapshot.sections {
            for item in section.items {
                if case .entry(let entry) = item, entry.id == id {
                    return entry
                }
            }
        }
        return nil
    }

    /// The phone's chat list on the profile of `world`, in a window of the app's scene, as ChatPinsTests shows it.
    private func chatList(on world: PresenceWorld) throws -> (ChatListController, AirListDataSource, PrivacyRequests) {
        let realm: RLMRealm = world.realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let friends = OCTSubmanagerFriendsMock()
        friends.realm = realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let requests = PrivacyRequests()
        kept += [groups, friends, chats, objects, user, requests]
        let list = ChatListController(theme: ThemeAppearance.resolvedTheme(), submanagerChats: chats, submanagerGroups: groups,
                                      submanagerObjects: objects, submanagerFriends: friends, submanagerUser: user)
        list.delegate = requests
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: list)
        window.isHidden = false
        window.layoutIfNeeded()
        windows.append(window)
        let table = try XCTUnwrap(tables(in: list.view).first, "the list has no table")
        let source = try XCTUnwrap(table.delegate as? AirListDataSource, "the list has no data source")
        waitUntil { self.entry(aminaKey, in: source) != nil }
        return (list, source, requests)
    }

    private func tables(in view: UIView) -> [UITableView] {
        return [view as? UITableView].compactMap { $0 } + view.subviews.flatMap { tables(in: $0) }
    }

    /// A tap on the pill Online of the list, as a person makes it (ChatPinsTests).
    private func tapOnline(in list: ChatListController) throws {
        let online = try XCTUnwrap(pills(in: list.view).first { $0.filter == .online }, "the list has no pill Online")
        online.sendActions(for: .touchUpInside)
    }

    private func pills(in view: UIView) -> [AirPillButton] {
        return [view as? AirPillButton].compactMap { $0 } + view.subviews.flatMap { pills(in: $0) }
    }

    /// A backup of a profile whose setting is `onlineSeenBy` (nil: not in it) restored, and the rows of its store that keep
    /// the setting, its mark and the time of the restore.
    private func restoredValues(onlineSeenBy: OnlineSeenBy?) throws -> (setting: String?, changed: String?, restored: String?) {
        let folder = try makeDirectory("online-seen-backup")
        var snapshot = ProfileBackupExport.Snapshot()
        snapshot.name = "Amina"
        snapshot.app = "1.4.44"
        snapshot.madeMs = backupNowMs - 3_600_000
        snapshot.save = bytesOf(meSave).map { Data($0) } ?? Data()
        snapshot.onlineSeenBy = onlineSeenBy
        let sink = ProfileBackup.DataSink()
        _ = try ProfileBackupExport.write(snapshot, choice: ProfileBackupExport.Choice(), to: sink,
                                          password: "Backup 2026 here", passes: 1, memoryKib: 8)
        let staging = folder.appendingPathComponent("staging", isDirectory: true)
        try FileManager.default.createDirectory(at: staging, withIntermediateDirectories: true)
        let fixedNow = backupNowMs
        let stager = ProfileBackupRestore.Stager(staging: staging, target: folder.appendingPathComponent("Profile"),
                                                 secret: "Restored 2026 here", screenLongest: 1000, total: 1,
                                                 sealing: AirSpaceSealing(key: Data(repeating: 7, count: 32)),
                                                 nowMs: { fixedNow }, progress: { _ in true })
        let reader = ProfileBackup.FileReader(ProfileBackup.DataSource(sink.data))
        try reader.readHeader()
        try reader.unlock(password: "Backup 2026 here")
        try ProfileBackup.readContent(reader, stager)
        try stager.finish(closing: false)
        let realm = try XCTUnwrap(stager.realm)
        defer {
            realm.invalidate()
        }
        let values = try GroupTestBed.appClass("OCTNgcKeyValue", as: RLMObject.Type.self)
        func value(_ key: String) -> String? {
            let found = values.objects(in: realm, with: NSPredicate(format: "uniqueIdentifier == %@", key))
            return found.count == 1 ? (found.object(at: 0) as AnyObject).value(forKey: "value") as? String : nil
        }
        return (value(kOCTOnlineSeenSettingKey), value(kOCTOnlineSeenChangedKey), value(kOCTOnlineSeenRestoredKey))
    }
}

// MARK: - Bytes

private func hex(_ data: Data) -> String {
    return data.map { String(format: "%02X", $0) }.joined()
}

/// The bytes of `text`, two hex digits each; nil for anything else.
private func bytesOf(_ text: String) -> [UInt8]? {
    let digits = Array(text.utf8)
    guard digits.count % 2 == 0 else {
        return nil
    }
    var bytes: [UInt8] = []
    var index = 0
    while index < digits.count {
        guard let byte = UInt8(String(bytes: digits[index..<index + 2], encoding: .utf8) ?? "", radix: 16) else {
            return nil
        }
        bytes.append(byte)
        index += 2
    }
    return bytes
}

// MARK: - The world of the tests

/// «Book club» of the bed, with Bilal listed as a member (peer 2), and Amina, a contact (friend 4), on a profile of the
/// test's own; the friends, groups and user submanagers of objcTox on it, made again at each start, as at a start of the
/// app. Every object is of the app's copy of its class (GroupTestBed says why).
private final class PresenceWorld {
    let bed: GroupTestBed
    let members: MembersTox
    let tox: PresenceTox
    let amina: OCTFriend
    let retries = PresenceRetries()
    private(set) var profile: PresenceProfile
    private(set) var friends: OCTSubmanagerFriendsImpl
    private(set) var groupsImpl: OCTSubmanagerGroupsImpl
    private var userImpl: NSObject
    private var kept: [AnyObject] = []

    var groups: OCTSubmanagerGroups {
        return groupsImpl as AnyObject as! OCTSubmanagerGroups
    }

    var user: OCTSubmanagerUser {
        return userImpl as AnyObject as! OCTSubmanagerUser
    }

    var realmManager: OCTRealmManager {
        return bed.realmManager
    }

    var chat: OCTChat {
        return bed.chat
    }

    var chatKey: String {
        let key: String = bed.chat.uniqueIdentifier
        return key
    }

    init() throws {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Book club")
        let members = MembersTox(real: bed.tox, selfKey: ownGroupKey, peers: [])
        let tox = PresenceTox(members: members)
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = aminaKey
        friend.nickname = "Amina"
        friend.name = "Amina"
        friend.friendNumber = aminaNumber
        friend.capabilities2 = ""
        bed.realmManager.add(friend)
        tox.keys[aminaNumber] = aminaKey
        let made = try PresenceWorld.make(tox: tox, realmManager: bed.realmManager)
        self.bed = bed
        self.members = members
        self.tox = tox
        amina = friend
        profile = made.profile
        friends = made.friends
        groupsImpl = made.groups
        userImpl = made.user
        listBilal(role: .user, online: true)
        try start(configure: false)
    }

    /// The submanagers made again, as at a start of the app: what they kept in memory is gone, the profile's rows stay.
    /// `configure`: the friends submanager reads the contacts toxcore has, as the start of a session does.
    func start(configure: Bool) throws {
        retries.clear()
        let made = try PresenceWorld.make(tox: tox, realmManager: bed.realmManager)
        profile = made.profile
        friends = made.friends
        groupsImpl = made.groups
        userImpl = made.user
        kept += [made.profile, made.friends, made.groups, made.user]
        let changed = NSNotification.Name("kOCTOnlineSeenChangedNotification")
        profile.notificationCenter.addObserver(groupsImpl, selector: NSSelectorFromString("onlineSeenChanged:"), name: changed,
                                               object: nil)
        let retries = self.retries
        friends.onlineSeenContacts().schedule = { _, block in
            retries.add(block)
        }
        tox.delegate = friends
        if configure {
            friends.configure()
        }
        else {
            profile.notificationCenter.addObserver(friends, selector: NSSelectorFromString("onlineSeenChanged:"), name: changed,
                                                   object: nil)
        }
    }

    /// The setting as the profile's store keeps it: `setting` and the mark `changed`, nothing of a setting never chosen.
    func keep(_ setting: String, changed: Bool) {
        if setting != kOCTOnlineSeenEveryone || changed {
            _ = realmManager.setNgcValue(setting, forKey: kOCTOnlineSeenSettingKey)
        }
        else {
            realmManager.removeNgcValue(forKey: kOCTOnlineSeenSettingKey)
        }
        if changed {
            _ = realmManager.setNgcValue("1", forKey: kOCTOnlineSeenChangedKey)
        }
        else {
            realmManager.removeNgcValue(forKey: kOCTOnlineSeenChangedKey)
        }
    }

    /// A case of its own: nothing chosen, Amina offline and asking nothing, toxcore taking every packet, the group
    /// connected with us in it as its founder, and the submanagers made again.
    func reset() throws {
        for key in [kOCTOnlineSeenSettingKey, kOCTOnlineSeenChangedKey, kOCTOnlineSeenRestoredKey] {
            realmManager.removeNgcValue(forKey: key)
        }
        setAmina(["connectionStatus": OCTToxConnectionStatus.none.rawValue, "isConnected": false, "hidesOnline": false])
        tox.connections = [:]
        tox.takes = true
        tox.observer = false
        tox.groupConnected = true
        tox.forgetSent()
        listBilal(role: .user, online: true)
        try start(configure: false)
    }

    func setAmina(_ values: [String: Any]) {
        realmManager.update(amina) { row in
            for (key, value) in values {
                (row as AnyObject).setValue(value, forKey: key)
            }
        }
    }

    func listBilal(role: OCTToxGroupRole, online: Bool) {
        members.peers = [MembersTox.Peer(peerId: bilalPeer, key: bilalKey, name: "Bilal", role: role, online: online)]
    }

    /// Amina's link moves to `status`, as toxcore reports it.
    func connect(_ status: OCTToxConnectionStatus) {
        tox.connections[aminaNumber] = status
        friends.friendConnectionChanged(tox: tox, status: status, friendNumber: aminaNumber)
    }

    /// `bytes` from Amina, through the receive path of toxcore's lossless packets; objcTox has them on the next turn of
    /// the main queue.
    func deliverFromAmina(_ bytes: [UInt8]) {
        let userData = Unmanaged.passUnretained(tox).toOpaque()
        bytes.withUnsafeBufferPointer { buffer in
            friendLosslessPacketCallback(nil, UInt32(bitPattern: aminaNumber), buffer.baseAddress, buffer.count, userData)
        }
    }

    /// What objcTox read of the members of «Book club» (onlineSeenOfMembersInChat:): its objects are of the app's class,
    /// which this bundle's Swift does not cast to, so they are read by the selector and taken as they are.
    func onlineSeenOfMembers() -> [String: OCTOnlineSeenMember] {
        let read = (groupsImpl as AnyObject).perform(NSSelectorFromString("onlineSeenOfMembersInChat:"), with: chat)?
            .takeUnretainedValue()
        var facts: [String: OCTOnlineSeenMember] = [:]
        for (key, value) in read as? NSDictionary ?? [:] {
            if let key = key as? String {
                facts[key] = unsafeBitCast(value as AnyObject, to: OCTOnlineSeenMember.self)
            }
        }
        return facts
    }

    func remove() {
        retries.clear()
        if !bed.chat.isInvalidated {
            UserDefaults.standard.removeObject(forKey: "KhandaqAnnouncedJoins:" + chatKey)
        }
        kept = []
        bed.remove()
    }

    private static func make(tox: PresenceTox, realmManager: OCTRealmManager) throws
        -> (profile: PresenceProfile, friends: OCTSubmanagerFriendsImpl, groups: OCTSubmanagerGroupsImpl, user: NSObject) {
        let profile = PresenceProfile(tox: tox, realmManager: realmManager)
        let friends = try GroupTestBed.appClass("OCTSubmanagerFriendsImpl", as: OCTSubmanagerFriendsImpl.Type.self).init()
        // The data source is weak: the world keeps it.
        friends.setValue(profile, forKey: "dataSource")
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(profile, forKey: "dataSource")
        let user = try GroupTestBed.appClass("OCTSubmanagerUserImpl", as: NSObject.Type.self).init()
        user.setValue(profile, forKey: "dataSource")
        return (profile, friends, groups, user)
    }
}

/// The tries of packet 163 objcTox put off (OCTOnlineSeenContacts.schedule), which the test runs when it says.
private final class PresenceRetries {
    private var blocks: [() -> Void] = []

    func add(_ block: @escaping () -> Void) {
        blocks.append(block)
    }

    func runFirst() {
        guard !blocks.isEmpty else {
            return
        }
        let block = blocks.removeFirst()
        block()
    }

    func clear() {
        blocks = []
    }
}

/// Stands in for OCTTox where the friends, groups and user submanagers meet who sees us online: Amina, whose link the
/// test moves, and the bed's group, whose members MembersTox lists; everything else goes to MembersTox, and from there to
/// the bed's Tox. What goes is kept in hex: packet 163 to a contact, 0x72 to a member ("peer HEX") and to a group.
private final class PresenceTox: NSObject {
    let members: MembersTox
    var keys: [OCTToxFriendNumber: String] = [:]
    var connections: [OCTToxFriendNumber: OCTToxConnectionStatus] = [:]
    /// Toxcore takes packet 163: the queue of the friend's link is not full.
    var takes = true
    /// We are an observer in the group.
    var observer = false
    var groupConnected = true
    @objc var delegate: AnyObject?
    private(set) var toContacts: [String] = []
    private(set) var toMembers: [String] = []
    private(set) var toGroups: [String] = []

    init(members: MembersTox) {
        self.members = members
        super.init()
    }

    func forgetSent() {
        toContacts = []
        toMembers = []
        toGroups = []
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    @objc(publicKeyFromFriendNumber:error:)
    func key(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return keys[friendNumber]
    }

    @objc(friendConnectionStatusWithFriendNumber:error:)
    func connection(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> OCTToxConnectionStatus {
        return connections[friendNumber] ?? OCTToxConnectionStatus.none
    }

    @objc(friendStatusWithFriendNumber:error:)
    func status(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> OCTToxUserStatus {
        return OCTToxUserStatus.none
    }

    @objc func friendsArray() -> [NSNumber] {
        return keys.keys.sorted().map { NSNumber(value: $0) }
    }

    @objc(friendNameWithFriendNumber:error:)
    func name(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return nil
    }

    @objc(friendGetCapabilitiesWithFriendNumber:)
    func capabilities(ofFriendNumber friendNumber: OCTToxFriendNumber) -> OCTToxCapabilities {
        return 0
    }

    @objc(friendGetLastOnlineWithFriendNumber:error:)
    func lastOnline(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> Date? {
        return nil
    }

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(toFriendNumber friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        guard bytes.first == OnlineSeenBy.contactPacketId else {
            return true
        }
        toContacts.append(hex(bytes))
        return takes
    }

    /// The wake URL that goes with a contact coming online where Firebase has a token: taken, and kept by nobody.
    @objc(sendLosslessPacketWithFriendNumber:pktid:data:error:)
    func sendLosslessPacket(toFriendNumber friendNumber: OCTToxFriendNumber, pktid: UInt8, data: String, error: NSErrorPointer) -> Bool {
        return true
    }

    @objc(groupSelfRoleForGroupNumber:error:)
    func groupSelfRole(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> OCTToxGroupRole {
        return observer ? .observer : .founder
    }

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return groupConnected ? 1 : -1
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        if OnlineSeenBy.readMember(data) != nil {
            toGroups.append(hex(data))
        }
        return true
    }

    @objc(groupSendCustomPrivatePacket:groupNumber:peerId:lossless:error:)
    func groupSendCustomPrivatePacket(_ data: Data, groupNumber: OCTToxGroupNumber, peerId: UInt32, lossless: Bool,
                                      error: NSErrorPointer) -> Bool {
        if OnlineSeenBy.readMember(data) != nil {
            toMembers.append("\(peerId) " + hex(data))
        }
        return true
    }
}

/// What the submanagers ask their manager for (OCTSubmanagerDataSource): the stand-in for Tox, the profile's Realm and
/// its notification center, and nothing else of a manager.
private final class PresenceProfile: NSObject {
    private let tox: NSObject
    private let realmManager: OCTRealmManager
    let notificationCenter = NotificationCenter()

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

/// The chat list's requests: only Privacy is counted.
private final class PrivacyRequests: ChatListControllerDelegate {
    private(set) var privacy = 0

    func chatListController(_ controller: ChatListController, didSelectChat chat: OCTChat) {
    }

    func chatListController(_ controller: ChatListController, didRequestGroupInfo chat: OCTChat) {
    }

    func chatListController(_ controller: ChatListController, didRequestPersonInfo chat: OCTChat) {
    }

    func chatListController(_ controller: ChatListController, didRequestNewGroupWith friend: OCTFriend) {
    }

    func chatListControllerDidRequestCreateGroup(_ controller: ChatListController) {
    }

    func chatListControllerDidRequestCreatePrivateGroup(_ controller: ChatListController) {
    }

    func chatListControllerDidRequestJoinGroup(_ controller: ChatListController) {
    }

    func chatListController(_ controller: ChatListController, didRequestJoinGroupWithKey key: String) {
    }

    func chatListControllerDidRequestScanGroupQR(_ controller: ChatListController) {
    }

    func chatListControllerDidRequestScan(_ controller: ChatListController) {
    }

    func chatListControllerDidRequestProfile(_ controller: ChatListController) {
    }

    func chatListControllerDidRequestSettings(_ controller: ChatListController) {
    }

    func chatListController(_ controller: ChatListController, didRequestAddContactWithAddress address: String?) {
    }

    func chatListControllerDidRequestPrivacySettings(_ controller: ChatListController) {
        privacy += 1
    }
}
