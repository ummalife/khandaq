// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (02.12.2026, inbox #105): how many are in a group, by the cases every client shares
/// (tools/members/member_vectors.json, the rule of docs/MEMBERS.md), read where the repository keeps them: the header, the
/// hint under the field, the heading and the note of the members, and who stands in each part of the list, in order.
final class GroupMemberVectorsTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The cases

    func testEveryCaseCountsAsTheRuleOfEveryClient() throws {
        let vectors = try Self.vectors()
        XCTAssertEqual(vectors["rule"] as? String, "docs/MEMBERS.md")
        XCTAssertEqual((vectors["recentMs"] as? NSNumber)?.doubleValue, AirGroupMemberCounts.recentSeconds * 1000,
                       "a member seen within 30 days is counted, as the vectors say")
        let cases = try XCTUnwrap(vectors["cases"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 36)
        for vector in cases {
            let name = vector["name"] as? String ?? "?"
            let counts = try Self.counts(of: vector)
            let expect = try XCTUnwrap(vector["expect"] as? [String: Any], name)
            XCTAssertEqual(Self.header(counts.reach), expect["header"] as? NSDictionary, "header: \(name)")
            XCTAssertEqual(Self.hint(counts.reach), expect["hint"] as? NSDictionary, "hint: \(name)")
            XCTAssertEqual(Self.note(counts.reach), expect["note"] as? NSDictionary, "note: \(name)")
            XCTAssertEqual(Self.heading(counts), expect["heading"] as? NSDictionary, "heading: \(name)")
            XCTAssertEqual(counts.current.map { $0.publicKey.uppercased() }, expect["current"] as? [String], "current: \(name)")
            XCTAssertEqual(counts.old.map { $0.publicKey.uppercased() }, expect["old"] as? [String], "old: \(name)")
        }
    }

    /// KHANDAQ (GRP-11, docs/MEMBERS.md v2): the 11 `members` cases of tools/groups/group_settings_v2_vectors.json: test
    /// clients among the members are left out of the list and of every number, the others counted as before.
    func testTestClientsAreInNoListAndNoNumber() throws {
        let cases = try XCTUnwrap(try Self.vectors(at: "tools/groups/group_settings_v2_vectors.json")["cases"] as? [String: Any])
        let members = try XCTUnwrap(cases["members"] as? [[String: Any]])
        XCTAssertEqual(members.count, 11)
        for vector in members {
            let name = vector["name"] as? String ?? "?"
            let counts = try Self.counts(of: vector)
            let expect = try XCTUnwrap(vector["expect"] as? [String: Any], name)
            XCTAssertEqual(counts.testClients.map { $0.publicKey.uppercased() }.sorted(), expect["testClients"] as? [String],
                           "test clients: \(name)")
            XCTAssertEqual(Self.header(counts.reach), expect["header"] as? NSDictionary, "header: \(name)")
            XCTAssertEqual(Self.hint(counts.reach), expect["hint"] as? NSDictionary, "hint: \(name)")
            XCTAssertEqual(Self.note(counts.reach), expect["note"] as? NSDictionary, "note: \(name)")
            XCTAssertEqual(Self.heading(counts), expect["heading"] as? NSDictionary, "heading: \(name)")
            XCTAssertEqual(counts.current.map { $0.publicKey.uppercased() }, expect["current"] as? [String], "current: \(name)")
            XCTAssertEqual(counts.old.map { $0.publicKey.uppercased() }, expect["old"] as? [String], "old: \(name)")
            // An author, a reply or a mention typed by hand still finds them.
            XCTAssertEqual(Set(counts.everyone.map { $0.publicKey.uppercased() }),
                           Set(counts.members.map { $0.publicKey.uppercased() }).union(expect["testClients"] as? [String] ?? []),
                           "everyone: \(name)")
        }
    }

    /// The words a case says, in English, for the kinds that are new: a public group says who is online and no total,
    /// and its list is headed by the members this device has seen.
    func testAPublicGroupSaysWhoIsOnlineAndNoTotal() throws {
        let busy = try Self.counts(named: "public, 52 online")
        XCTAssertEqual(busy.reach.headerText, "52 online")
        // Task 19A: under the field only what keeps a message waiting; who gets it now is the dossier's note.
        XCTAssertEqual(busy.reach.hintKind, .open(52))
        XCTAssertEqual(busy.reach.hint.text, "")
        XCTAssertEqual(busy.reach.noteText,
                       "Online now: 52, not counting you. The others get messages when they come online.")
        XCTAssertEqual(AirGroupDossierController.membersHeading(.write, seen: busy.seenHeadingCount),
                       "Members this device has seen: 153")

        let quiet = try Self.counts(named: "public, nobody else online")
        XCTAssertEqual(quiet.reach.headerText, "only you online")
        XCTAssertEqual(quiet.reach.hint.text, String(localized: "air_group_hint_none"))
        XCTAssertEqual(quiet.reach.noteText, quiet.reach.hint.text, "with nobody online the note says what the hint says")

        let away = try Self.counts(named: "public, not connected")
        XCTAssertEqual(away.reach.headerText, "not connected to the group")
        XCTAssertEqual(away.reach.hint.text, String(localized: "air_group_hint_offline"))

        let one = try Self.counts(named: "public, the one other this device knows is online")
        XCTAssertEqual(one.reach.hintKind, .open(1), "never \"the other member\"")
        XCTAssertEqual(one.reach.hint.text, "")
    }

    /// An invite-only group keeps its words; with members not seen for a long time "the rest" are they.
    func testAnInviteOnlyGroupSaysItsTotalOfTheMembersSeenWithin30Days() throws {
        let nine = try Self.counts(named: "invite-only, nine members, four online")
        XCTAssertEqual(nine.reach.headerText, "9 members, 4 online")
        XCTAssertEqual(nine.reach.noteText,
                       "Online now: 4 of 8, not counting you. The others get messages when they come online.")
        XCTAssertEqual(AirGroupDossierController.membersHeading(.write, seen: nine.seenHeadingCount),
                       String(localized: "air_group_who_gets_now"))
        XCTAssertEqual(AirGroupDossierController.membersHeading(.observer, seen: nine.seenHeadingCount),
                       String(localized: "air_group_members"))

        let withOld = try Self.counts(named: "invite-only, two others online and one old")
        XCTAssertEqual(withOld.reach.headerText, "3 members, 2 online", "the member not seen for 45 days is not counted")
        XCTAssertEqual(withOld.reach.hintKind, .open(2))
        XCTAssertEqual(withOld.reach.hint.text, "")
        XCTAssertEqual(withOld.old.map { $0.name }, ["Eve"])

        let alone = try Self.counts(named: "invite-only, nobody but old members")
        XCTAssertEqual(alone.reach.headerText,
                       String(localized: "air_group_header_none_format", String(localized: "air_group_members_count", 1)))
        XCTAssertEqual(alone.reach.hint.text, String(localized: "air_group_hint_none"), "not alone: the old ones get it later")
    }

    /// The list's order: role, the ones online by name, the others by when they were seen, then the old ones apart.
    func testTheListIsInTheOrderOfTheRule() throws {
        let order = try Self.counts(named: "order: role, online by name, away by last seen, then the old")
        XCTAssertEqual(order.current.map { $0.name }, ["Boss", "Me", "Mod", "Ann", "Dan", "Eve", "Gil", "Cat", "Fay", "Obs"])
        XCTAssertEqual(order.old.map { $0.name }, ["Kim", "Jon", "Hal", "Ivy"])
        XCTAssertEqual(order.current.first { $0.isSelf }?.lastSeen, 0, "your own row says no date")
    }

    // MARK: - Helpers

    private static func counts(named name: String) throws -> AirGroupMemberCounts {
        let cases = try XCTUnwrap(try vectors()["cases"] as? [[String: Any]])
        let vector = try XCTUnwrap(cases.first { $0["name"] as? String == name }, "no case \(name)")
        return try counts(of: vector)
    }

    /// The case through AirGroupMemberCounts, as AirGroupMembers.counts hands it the members: the times in seconds.
    private static func counts(of vector: [String: Any]) throws -> AirGroupMemberCounts {
        let me = try XCTUnwrap(vector["self"] as? [String: Any])
        let live = try XCTUnwrap(vector["live"] as? [[String: Any]])
        let known = try XCTUnwrap(vector["known"] as? [[String: Any]])
        let connected = try XCTUnwrap(vector["connected"] as? Bool)
        let you = member(me, peerId: 0, online: connected, lastSeen: 0, isSelf: true)
        let listed = live.enumerated().map { index, entry in
            member(entry, peerId: UInt32(index + 1), online: entry["online"] as? Bool ?? false, lastSeen: 0, isSelf: false)
        }
        let kept = known.map { entry in
            member(entry, peerId: AirGroupMember.unlistedPeerId, online: false,
                   lastSeen: ((entry["lastSeen"] as? NSNumber)?.doubleValue ?? 0) / 1000, isSelf: false)
        }
        return AirGroupMemberCounts.make(isPublic: vector["privacy"] as? String != "private",
                                         connected: connected,
                                         now: ((vector["now"] as? NSNumber)?.doubleValue ?? 0) / 1000,
                                         you: you,
                                         live: listed,
                                         known: kept,
                                         gone: Set(vector["gone"] as? [String] ?? []),
                                         ownPrevious: Set(vector["ownPrevious"] as? [String] ?? []),
                                         peerCount: (vector["peerCount"] as? Int) ?? 1 + live.count,
                                         contacts: Set(vector["contacts"] as? [String] ?? []))
    }

    private static func member(_ entry: [String: Any], peerId: UInt32, online: Bool, lastSeen: TimeInterval,
                               isSelf: Bool) -> AirGroupMember {
        let name = entry["name"] as? String ?? ""
        return AirGroupMember(peerId: peerId, name: name, publicKey: entry["key"] as? String ?? "",
                              role: role(entry["role"] as? String), isOnline: online, lastSeen: lastSeen, isSelf: isSelf,
                              cleanName: name)
    }

    /// An unknown role is a member's.
    private static func role(_ name: String?) -> OCTToxGroupRole {
        switch name {
            case "founder":
                return .founder
            case "moderator":
                return .moderator
            case "observer":
                return .observer
            default:
                return .user
        }
    }

    private static func header(_ reach: AirGroupReach) -> NSDictionary {
        switch reach.header {
            case .online(let online):
                return ["kind": "online", "online": online]
            case .onlyYou:
                return ["kind": "only_you"]
            case .offline:
                return ["kind": "offline"]
            case .membersOnline(let members, let online):
                return ["kind": "members_online", "members": members, "online": online]
            case .membersOnlyYou(let members):
                return ["kind": "members_only_you", "members": members]
            case .membersOffline(let members):
                return ["kind": "members_offline", "members": members]
            case .ownNode(let state):
                // KHANDAQ (UX-1, NET-01): no case of the vectors has our own node off; it would not match one that does.
                return ["kind": "own_node", "state": "\(state)"]
        }
    }

    private static func hint(_ reach: AirGroupReach) -> NSDictionary {
        switch reach.hintKind {
            case .offline:
                return ["kind": "offline"]
            case .alone:
                return ["kind": "alone"]
            case .nobody:
                return ["kind": "nobody"]
            case .open(let online):
                return ["kind": "open", "online": online]
            case .oneOther:
                return ["kind": "one_other"]
            case .all(let online):
                return ["kind": "all", "online": online]
            case .some(let online, let recipients):
                return ["kind": "some", "online": online, "of": recipients]
        }
    }

    private static func note(_ reach: AirGroupReach) -> NSDictionary {
        switch reach.noteKind {
            case .hint:
                return ["kind": "hint"]
            case .online(let online):
                return ["kind": "online", "online": online]
            case .onlineOf(let online, let recipients):
                return ["kind": "online_of", "online": online, "of": recipients]
        }
    }

    private static func heading(_ counts: AirGroupMemberCounts) -> NSDictionary {
        if let seen = counts.seenHeadingCount {
            return ["kind": "seen", "count": seen]
        }
        return ["kind": "members"]
    }

    /// tools/members/member_vectors.json in the checkout the tests were built from.
    private static func vectors() throws -> [String: Any] {
        return try vectors(at: "tools/members/member_vectors.json")
    }

    /// A file of vectors by its path in the checkout the tests were built from.
    private static func vectors(at path: String) throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent(path)
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }
}

/// KHANDAQ (GRP-11 on iOS by hand, 16.12.2026): in a public group with Amina, Bilal and the automated test client
/// tt2 4711 online, the header said "2 online" and the row of the group in the chat list "3 online": the row took
/// toxcore's count, the test client among them (docs/MEMBERS.md v2, "Automated test clients", rule 1). The row, and the
/// place of the group in the list, now count as the header does; a test client who is a contact is a member again (rule 5).
final class GroupListRowTestClientTests: XCTestCase {
    private let amina = String(repeating: "A1", count: 32)
    private let bilal = String(repeating: "B2", count: 32)
    private let bot = String(repeating: "C3", count: 32)
    private let you = String(repeating: "5E", count: 32)
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var ownNode: AirNetworkState = .connecting

    override func setUp() {
        super.setUp()
        // The members read as online only while our own node is (UX-1, NET-01); the test host has no session.
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        AirSelfNetwork.update(ownNode)
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    func testTheRowOfAGroupSaysTheOnlineOfItsHeaderWithNoTestClient() throws {
        let (chat, groups, list) = try group(online: [7, 8, 9])
        XCTAssertEqual(groups.onlineGroupPeerCount(for: chat), 3, "toxcore counts the test client")
        XCTAssertEqual(AirGroupMembers.counts(chat: chat, submanagerGroups: groups, ownNode: .direct).reach.online, 2)
        XCTAssertEqual(AirGroupMembers.onlineNow(chat: chat, submanagerGroups: groups), 2)
        XCTAssertEqual(try reach(of: chat, in: list), AirReach.group(online: 2), "the row counted the test client")
    }

    func testAGroupWhereOnlyATestClientIsOnlineHasNobodyOnline() throws {
        let (chat, groups, list) = try group(online: [9])
        XCTAssertEqual(AirGroupMembers.counts(chat: chat, submanagerGroups: groups, ownNode: .direct).reach.online, 0)
        XCTAssertEqual(AirGroupMembers.onlineNow(chat: chat, submanagerGroups: groups), 0)
        let reach = try reach(of: chat, in: list)
        XCTAssertEqual(reach, AirReach.group(online: 0))
        XCTAssertFalse(reach.isLive, "a group with only a test client online stood among the live ones")
    }

    func testATestClientWhoIsAContactIsCountedInTheRowAsInTheHeader() throws {
        let (chat, groups, list) = try group(online: [7, 8, 9], botIsContact: true)
        XCTAssertEqual(AirGroupMembers.counts(chat: chat, submanagerGroups: groups, ownNode: .direct).reach.online, 3)
        XCTAssertEqual(AirGroupMembers.onlineNow(chat: chat, submanagerGroups: groups), 3)
        XCTAssertEqual(try reach(of: chat, in: list), AirReach.group(online: 3))
    }

    func testAGroupNotConnectedHasNobodyOnlineInItsRow() throws {
        let (chat, groups, list) = try group(online: [7, 8, 9], connected: false)
        XCTAssertEqual(AirGroupMembers.onlineNow(chat: chat, submanagerGroups: groups), 0)
        XCTAssertEqual(try reach(of: chat, in: list), AirReach.group(online: 0))
    }

    /// The reach the row of the group in the chat list says.
    private func reach(of chat: OCTChat, in list: AirListDataSource) throws -> AirReach {
        for (section, content) in list.snapshot.sections.enumerated() {
            for row in content.items.indices {
                if let entry = list.snapshot.entry(at: IndexPath(row: row, section: section)), entry.id == chat.uniqueIdentifier {
                    return entry.reach
                }
            }
        }
        throw NSError(domain: "GroupListRowTestClientTests", code: 1,
                      userInfo: [NSLocalizedDescriptionKey: "the chat list has no row of the group"])
    }

    /// A public group of the test's own with you, Amina (7), Bilal (8) and tt2 4711 (9), the peers `online` online, and the
    /// chat list over it (AirConversationModelTests.lastDelivery).
    private func group(online: Set<Int32>, botIsContact: Bool = false,
                       connected: Bool = true) throws -> (OCTChat, OCTSubmanagerGroupsMock, AirListDataSource) {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("list-bot-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 12
        chat.groupName = "Members Walk"
        chat.groupPeerCount = 4
        chat.lastActivityDateInterval = 1_800_000_000
        realmManager.add(chat)
        if botIsContact {
            let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            friend.nickname = "tt2 4711"
            friend.publicKey = bot
            friend.capabilities2 = ""
            realmManager.add(friend)
        }
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        realm.add(try peer(Int32(bitPattern: OCTSubmanagerGroupsMock.selfPeerId), "AZ iOS", you, in: chat))
        realm.add(try peer(7, "Amina Walk", amina, in: chat))
        realm.add(try peer(8, "Bilal Walk", bilal, in: chat))
        realm.add(try peer(9, "tt2 4711", bot, in: chat))
        try realm.commitWriteTransaction()

        // The list holds its submanagers weakly: the test keeps them. It reads the group as it is made.
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        groups.selfPublicKey = you
        groups.onlinePeers[chat.groupNumber] = online.union([Int32(bitPattern: OCTSubmanagerGroupsMock.selfPeerId)])
        if !connected {
            groups.connectingGroups.insert(chat.groupNumber)
        }
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(),
                                     tableView: UITableView(),
                                     submanagerChats: chats,
                                     submanagerGroups: groups,
                                     submanagerObjects: objects,
                                     submanagerFriends: friends)
        kept += [realmManager, chats, groups, objects, friends, list]
        return (chat, groups, list)
    }

    private func peer(_ peerId: Int32, _ name: String, _ key: String, in chat: OCTChat) throws -> OCTGroupPeer {
        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = peerId
        peer.peerName = name
        peer.peerPublicKeyHex = key
        return peer
    }
}
