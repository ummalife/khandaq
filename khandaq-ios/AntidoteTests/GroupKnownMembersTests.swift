// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 The members of a group over a start of the app (inbox #50, 29.11.2026). After a restart a group of 19 read 7, and grew
 back slowly: toxcore lists after a start only the members that have reconnected, and objcTox kept only what it lists.
 The members are kept by key now: after a start every member this device knew is there, offline, and the ones online
 grow as they reconnect; a member that left (said so, or was kicked) is gone, one that closed its app, timed out or
 lost the connection stays, offline; you are counted once.

 The groups submanager of objcTox runs on a profile of the test's own (GroupTestBed), with a stand-in for Tox that
 lists the peers of the group as toxcore does, you first, and hands everything else to the bed's Tox.
 */
final class GroupKnownMembersTests: XCTestCase {
    private var bed: GroupTestBed?
    private var tox: MembersTox?
    private var dataSource: MembersDataSource?
    private var impl: OCTSubmanagerGroupsImpl?
    private var directory: URL?

    override func tearDown() {
        impl = nil
        dataSource = nil
        tox = nil
        bed?.remove()
        bed = nil
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    // MARK: - A start of the app

    func testAfterARestartTheGroupHasEveryMemberItKnewOfflineAndTheOnesOnlineGrow() throws {
        let groups = try start(listing: [amina(1), bilal(2), chen(3)])
        groups.refreshPeers(for: chat)
        XCTAssertEqual(Set(members().map { $0.name }), ["AZ iOS", "Amina", "Bilal", "Chen"])
        XCTAssertEqual(reach().total, 4)
        XCTAssertEqual(reach().online, 3)

        // The app starts again: toxcore lists you alone until the others reconnect.
        let restarted = try start(listing: [])
        restarted.refreshPeers(for: chat)
        var shown = members()
        // In the order of the dossier: you (the founder), the moderator, then the others.
        XCTAssertEqual(shown.map { $0.name }, ["AZ iOS", "Bilal", "Amina", "Chen"], "the members it knew went")
        XCTAssertEqual(shown.filter { $0.isOnline }.map { $0.name }, ["AZ iOS"])
        XCTAssertEqual(shown.filter { !$0.isListed }.map { $0.name }, ["Bilal", "Amina", "Chen"])
        XCTAssertEqual(shown.filter { $0.isSelf }.count, 1, "you were counted twice")
        XCTAssertEqual(shown.first { $0.name == "Bilal" }?.role, .moderator)
        XCTAssertGreaterThan(shown.first { $0.name == "Amina" }?.lastSeen ?? 0, 0, "when Amina was last seen was lost")
        XCTAssertEqual(reach().total, 4)
        XCTAssertEqual(reach().online, 0)
        XCTAssertEqual(reach().headerText,
                       String(localized: "air_group_header_none_format", String(localized: "air_group_members_count", 4)))

        // Amina reconnects, on another peer id: online, and still once.
        tox?.peers = [amina(7)]
        restarted.refreshPeers(for: chat)
        shown = members()
        XCTAssertEqual(shown.map { $0.name }, ["AZ iOS", "Bilal", "Amina", "Chen"])
        XCTAssertEqual(shown.filter { $0.isOnline }.map { $0.name }, ["AZ iOS", "Amina"])
        XCTAssertEqual(shown.first { $0.name == "Amina" }?.peerId, 7)
        XCTAssertEqual(reach().total, 4)
        XCTAssertEqual(reach().online, 1)
        XCTAssertEqual(reach().headerText,
                       String(localized: "air_group_header_format", String(localized: "air_group_members_count", 4), 1))
    }

    // MARK: - Leaving, and going offline

    func testAMemberThatLeftIsGoneAndOneThatClosedTheAppTimedOutOrLostTheConnectionStaysOffline() throws {
        let groups = try start(listing: [amina(1), bilal(2), chen(3), dana(4), emre(5)])
        groups.refreshPeers(for: chat)
        XCTAssertEqual(members().count, 6)

        // Amina's app closed (a QUIT without a notice), Bilal timed out, Chen lost the connection.
        drop(peerId: 1, exitType: .quit)
        drop(peerId: 2, exitType: .timeout)
        drop(peerId: 3, exitType: .disconnected)
        // Dana is kicked.
        drop(peerId: 4, exitType: .kick)
        // Emre says it is leaving: out at once, though toxcore lists it until its QUIT, which adds nothing.
        impl?.handleGroupLeaveNotice(withTox: tox, groupNumber: groupNumber, peerId: 5)
        XCTAssertFalse(members().contains { $0.name == "Emre" }, "a member that said it is leaving was still shown")
        drop(peerId: 5, exitType: .quit)

        let shown = members()
        // The moderator first, then the one seen last: Chen went after Amina.
        XCTAssertEqual(shown.map { $0.name }, ["AZ iOS", "Bilal", "Chen", "Amina"])
        XCTAssertEqual(shown.filter { !$0.isSelf }.map { $0.isOnline }, [false, false, false])
        XCTAssertEqual(reach().total, 4)
        XCTAssertEqual(reach().online, 0)

        // And so after a start.
        let restarted = try start(listing: [])
        restarted.refreshPeers(for: chat)
        XCTAssertEqual(members().map { $0.name }, shown.map { $0.name })
    }

    // MARK: - A member we remove

    /// A member we remove ourselves is gone at once, from the dossier and from the header's numbers, and after a start.
    /// toxcore tells nothing of it: gc_kick_peer drops the peer at its next iteration with no exit to call back and no
    /// moderation event (GC_EXIT_TYPE_NO_CALLBACK), and lists it until then. So the member stayed among the members
    /// kept by key, offline, for good, and the refresh right after the kick kept it again. As on the desktop.
    func testAMemberWeRemoveIsGoneAtOnceAndAfterAStart() throws {
        let groups = try start(listing: [amina(1), bilal(2), chen(3), dana(4)])
        groups.refreshPeers(for: chat)
        XCTAssertEqual(members().count, 5)
        XCTAssertEqual(reach().online, 4)

        try groups.kickPeer(withId: 4, in: chat)
        XCTAssertEqual(tox?.kicked, [4])
        // toxcore still lists Dana, online, until its next iteration.
        let others: Set<String> = ["AZ iOS", "Amina", "Bilal", "Chen"]
        XCTAssertEqual(Set(members().map { $0.name }), others, "the member we removed was still shown")
        groups.refreshPeers(for: chat)
        XCTAssertEqual(Set(members().map { $0.name }), others, "a refresh brought back the member we removed")
        XCTAssertFalse(groups.isGroupPeerOnline(withId: 4, in: chat))
        XCTAssertEqual(reach().total, 4)
        XCTAssertEqual(reach().online, 3)

        // toxcore drops Dana, with no exit to call back.
        tox?.peers.removeAll { $0.peerId == 4 }
        groups.refreshPeers(for: chat)
        XCTAssertEqual(Set(members().map { $0.name }), others)
        XCTAssertEqual(reach().total, 4)

        let restarted = try start(listing: [])
        restarted.refreshPeers(for: chat)
        XCTAssertEqual(Set(members().map { $0.name }), others, "the member we removed came back after a start")
        XCTAssertEqual(reach().total, 4)
    }

    /// toxcore gives the id of a member we removed to the next peer that connects (the lowest free one), and the exit
    /// it reports on that id is that peer's, never the removed member's. And once the removed member's key joins the
    /// group again, they are a member again, on whatever id they have.
    func testTheExitOnTheIdOfAMemberWeRemovedIsNotTheirsAndTheyCanComeBack() throws {
        let groups = try start(listing: [amina(1), dana(4)])
        groups.refreshPeers(for: chat)
        try groups.kickPeer(withId: 4, in: chat)
        tox?.peers.removeAll { $0.peerId == 4 }

        // Farid connects on Dana's id 4, and before toxcore lists him Dana joins again, on id 5.
        tox?.peers.append(dana(5))
        impl?.tox(tox, groupPeerJoinWithGroupNumber: groupNumber, peerId: 5)
        XCTAssertEqual(members().first { $0.name == "Dana" }?.peerId, 5, "the member we removed did not come back with their key")
        XCTAssertEqual(members().first { $0.name == "Dana" }?.isOnline, true)
        // Dana times out: a member, offline.
        drop(peerId: 5, exitType: .timeout)
        XCTAssertEqual(members().first { $0.name == "Dana" }?.isListed, false)

        // Farid, never listed, is removed by another moderator: toxcore reports the exit of id 4.
        impl?.tox(tox, groupPeerExitWithGroupNumber: groupNumber, peerId: 4, exitType: .kick, name: "Farid", partMessage: nil)
        XCTAssertEqual(Set(members().map { $0.name }), ["AZ iOS", "Amina", "Dana"],
                       "the exit on the id of the member we removed was taken for theirs")
    }

    // MARK: - The search of the dossier

    /// Inbox #55: from 20 members on the dossier offers a search by name, and the members are every member the group
    /// has. Counted by the ones toxcore lists, the field went away at 20 members, 19 online, when one went offline.
    func testTwentyMembersKeepTheirSearchWhenOneGoesOffline() throws {
        let others = (1...19).map { number in
            MembersTox.Peer(peerId: UInt32(number), key: key(String(format: "%02X", 0x20 + number)),
                            name: String(format: "Member %02d", number), role: .user, online: true)
        }
        let groups = try start(listing: others)
        groups.refreshPeers(for: chat)
        XCTAssertEqual(members().count, 20)
        XCTAssertEqual(reach().online, 19)
        XCTAssertTrue(AirGroupRoster.offersSearch(memberCount: members().count, offeredBefore: false))

        // Member 19 times out: toxcore lists them no more.
        drop(peerId: 19, exitType: .timeout)
        XCTAssertEqual(members().count, 20)
        XCTAssertEqual(reach().total, 20)
        XCTAssertEqual(reach().online, 18)
        XCTAssertTrue(AirGroupRoster.offersSearch(memberCount: members().count, offeredBefore: false),
                      "the search went away with a member who went offline")

        // Member 18 leaves: 19 members. The dossier that offered the search keeps it; one opened now has none.
        impl?.handleGroupLeaveNotice(withTox: tox, groupNumber: groupNumber, peerId: 18)
        drop(peerId: 18, exitType: .quit)
        XCTAssertEqual(members().count, 19)
        XCTAssertTrue(AirGroupRoster.offersSearch(memberCount: members().count, offeredBefore: true))
        XCTAssertFalse(AirGroupRoster.offersSearch(memberCount: members().count, offeredBefore: false))
    }

    // MARK: - Names and keys

    /// A member is the key: a new name is kept, a new peer id is the same member, and the id another member takes is
    /// that other member. A member without a name shows the start of their key, not the stand-in "Peer 2" of OCTTox,
    /// whose number is not theirs once they are offline.
    func testAMemberIsKeptByKeyThroughANewNameAndANewPeerId() throws {
        let groups = try start(listing: [amina(1), MembersTox.Peer(peerId: 2, key: key("0A"), name: "", role: .user, online: true)])
        groups.refreshPeers(for: chat)
        tox?.peers = [MembersTox.Peer(peerId: 1, key: key("A1"), name: "Amina K", role: .user, online: true)]
        groups.refreshPeers(for: chat)

        let restarted = try start(listing: [])
        restarted.refreshPeers(for: chat)
        XCTAssertEqual(members().map { $0.name }, ["AZ iOS", "0A0A 0A0A", "Amina K"])

        // Amina comes back on id 3, and Farid on the id she had.
        tox?.peers = [MembersTox.Peer(peerId: 3, key: key("A1"), name: "Amina K", role: .user, online: true),
                      MembersTox.Peer(peerId: 1, key: key("F1"), name: "Farid", role: .user, online: true)]
        restarted.refreshPeers(for: chat)
        let shown = members()
        XCTAssertEqual(shown.filter { $0.name == "Amina K" }.map { $0.peerId }, [3])
        XCTAssertEqual(shown.filter { $0.name == "Farid" }.map { $0.peerId }, [1])
        XCTAssertEqual(shown.count, 4)

        // Farid times out: Farid stays, offline, and Amina is untouched.
        drop(peerId: 1, exitType: .timeout)
        XCTAssertEqual(members().first { $0.name == "Farid" }?.isListed, false)
        XCTAssertEqual(members().first { $0.name == "Amina K" }?.isOnline, true)
    }

    /// A member toxcore does not list now has no peer id: the button under a read-only bar offers them no private
    /// message until they reconnect.
    func testAModeratorOfflineSinceTheStartIsNotOfferedForAPrivateMessage() throws {
        let groups = try start(listing: [bilal(2)])
        groups.refreshPeers(for: chat)
        XCTAssertEqual(AirGroupRoster.askable(members(), right: .moderatorsOnly).map { $0.name }, ["Bilal"])

        let restarted = try start(listing: [])
        restarted.refreshPeers(for: chat)
        XCTAssertEqual(AirGroupRoster.moderators(members()).map { $0.name }, ["Bilal"])
        XCTAssertEqual(AirGroupRoster.askable(members(), right: .moderatorsOnly).map { $0.name }, [])
    }

    /// An older entry kept its author's number and no key: toxcore never gives a peer the number the members it does
    /// not list share, so none of them is its author, not even for an entry whose number is that one.
    func testAnEntryWithoutAKeyIsNotGivenToAMemberOfflineSinceTheStart() throws {
        let groups = try start(listing: [amina(1)])
        groups.refreshPeers(for: chat)
        let restarted = try start(listing: [])
        restarted.refreshPeers(for: chat)
        XCTAssertEqual(members().filter { !$0.isListed }.map { $0.name }, ["Amina"])

        XCTAssertNil(AirGroupTranscript.author(key: "", peerId: Int32(bitPattern: AirGroupMember.unlistedPeerId), name: nil, among: members()))
        XCTAssertNil(AirGroupTranscript.author(key: "", peerId: 1, name: nil, among: members()))
        XCTAssertEqual(AirGroupTranscript.author(key: key("A1"), peerId: 0, name: nil, among: members())?.name, "Amina",
                       "an entry that kept the key is still Amina's, for the role over it")
    }

    // MARK: - A group you left

    func testTheMembersOfAGroupYouLeftOrRemovedGoWithIt() throws {
        let groups = try start(listing: [amina(1), bilal(2)])
        groups.refreshPeers(for: chat)
        let chatKey: String = chat.uniqueIdentifier
        XCTAssertEqual(storedMembers(chatKey: chatKey).count, 2)

        // As leaving the group in its dossier does, after toxcore has left it.
        try XCTUnwrap(bed).realmManager.removeAllMessages(in: chat, removeChat: true)
        XCTAssertEqual(storedMembers(chatKey: chatKey).count, 0)
    }

    // MARK: - A profile of schema 45

    /// The first start after the update: the members come from the peer rows the profile has, toxcore's list at the
    /// last refresh before the update. Not you (peer 0), not a row without a key or of a removed chat, one per key,
    /// and not the stand-in name of OCTTox ("Peer 4").
    func testAProfileOfSchema45HasItsGroupMembersAt46() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("group-members-45-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let url = directory.appendingPathComponent("schema45.realm")

        try writeSchema45Profile(at: url) { realm in
            let chatClass = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self)
            let group = chatClass.init()
            group.uniqueIdentifier = "group-45"
            group.isGroup = true
            group.groupNumber = 0
            realm.add(group)
            let friendChat = chatClass.init()
            friendChat.uniqueIdentifier = "friend-45"
            realm.add(friendChat)

            let peerClass = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self)
            func peer(_ chatKey: String, _ peerId: Int32, _ key: String?, _ name: String?, _ role: OCTToxGroupRole, _ seen: TimeInterval) {
                let row = peerClass.init()
                row.uniqueIdentifier = "\(chatKey):\(peerId)"
                row.chatUniqueIdentifier = chatKey
                row.peerId = peerId
                row.peerPublicKeyHex = key
                row.peerName = name
                row.peerRole = Int32(role.rawValue)
                row.peerLastSeenDateInterval = seen
                realm.add(row)
            }
            peer("group-45", 0, self.key("5E").lowercased(), "AZ iOS", .founder, 0)
            peer("group-45", 3, self.key("A1").lowercased(), "Amina", .moderator, 1_700_000_000)
            peer("group-45", 4, self.key("B1").lowercased(), "Peer 4", .user, 0)
            peer("group-45", 5, nil, "Keyless", .user, 0)
            peer("removed-45", 1, self.key("C1").lowercased(), "Chen", .user, 0)
        }

        let manager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: url, encryptionKey: nil))
        let memberClass = try GroupTestBed.appClass("OCTGroupMember", as: OCTGroupMember.Type.self)
        let rows = memberClass.objects(in: manager.realm, with: NSPredicate(value: true))
        var seeded: [String: [String: Any]] = [:]
        for index in 0..<rows.count {
            let row = rows.object(at: index) as AnyObject
            let identifier = row.value(forKey: "uniqueIdentifier") as? String ?? ""
            seeded[identifier] = ["chat": row.value(forKey: "chatUniqueIdentifier") as? String ?? "",
                                  "name": row.value(forKey: "name") as? String ?? "",
                                  "role": (row.value(forKey: "role") as? NSNumber)?.intValue ?? -1,
                                  "seen": (row.value(forKey: "lastSeenDateInterval") as? NSNumber)?.doubleValue ?? -1]
        }
        let amina = "group-45:" + key("A1").lowercased()
        let bilal = "group-45:" + key("B1").lowercased()
        XCTAssertEqual(Set(seeded.keys), [amina, bilal])
        XCTAssertEqual(seeded[amina]?["name"] as? String, "Amina")
        XCTAssertEqual(seeded[amina]?["role"] as? Int, OCTToxGroupRole.moderator.rawValue)
        XCTAssertEqual(seeded[amina]?["seen"] as? Double, 1_700_000_000)
        XCTAssertEqual(seeded[bilal]?["name"] as? String, "")
        XCTAssertEqual(seeded[bilal]?["chat"] as? String, "group-45")
    }

    // MARK: - Helpers

    private var chat: OCTChat {
        return bed!.chat
    }

    private var groupNumber: OCTToxGroupNumber {
        return bed!.group
    }

    /// A start of the app: a new submanager on the profile (the bed's, made on the first start), and toxcore listing
    /// you and `peers`.
    private func start(listing peers: [MembersTox.Peer]) throws -> OCTSubmanagerGroups {
        let bed = try self.bed ?? GroupTestBed(peerName: "AZ iOS")
        self.bed = bed
        let tox = MembersTox(real: bed.tox, selfKey: key("5E"), peers: peers)
        let dataSource = MembersDataSource(tox: tox, realmManager: bed.realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        impl.setValue(dataSource, forKey: "dataSource")
        self.tox = tox
        self.dataSource = dataSource
        self.impl = impl
        return impl as AnyObject as! OCTSubmanagerGroups
    }

    private var groups: OCTSubmanagerGroups {
        return impl! as AnyObject as! OCTSubmanagerGroups
    }

    private func members() -> [AirGroupMember] {
        return AirGroupMembers.load(chat: chat, submanagerGroups: groups)
    }

    /// The header's numbers, while the group is connected.
    private func reach() -> AirGroupReach {
        return AirGroupReach(peerCount: Int(groups.peerCount(for: chat)),
                             knownMembers: members().count,
                             online: Int(groups.onlineGroupPeerCount(for: chat)),
                             connected: true)
    }

    /// toxcore drops the peer, then reports its exit.
    private func drop(peerId: UInt32, exitType: OCTToxGroupExitType) {
        let name = tox?.peers.first { $0.peerId == peerId }?.name ?? ""
        tox?.peers.removeAll { $0.peerId == peerId }
        impl?.tox(tox, groupPeerExitWithGroupNumber: groupNumber, peerId: peerId, exitType: exitType, name: name, partMessage: nil)
    }

    private func storedMembers(chatKey: String) -> [AnyObject] {
        guard let bed = bed, let memberClass = try? GroupTestBed.appClass("OCTGroupMember", as: OCTGroupMember.Type.self) else {
            return []
        }
        let rows = memberClass.objects(in: bed.realmManager.realm, with: NSPredicate(format: "chatUniqueIdentifier == %@", chatKey))
        return (0..<rows.count).map { rows.object(at: $0) as AnyObject }
    }

    private func key(_ byte: String) -> String {
        return String(repeating: byte, count: 32)
    }

    private func amina(_ peerId: UInt32) -> MembersTox.Peer {
        return MembersTox.Peer(peerId: peerId, key: key("A1"), name: "Amina", role: .user, online: true)
    }

    private func bilal(_ peerId: UInt32) -> MembersTox.Peer {
        return MembersTox.Peer(peerId: peerId, key: key("B1"), name: "Bilal", role: .moderator, online: true)
    }

    private func chen(_ peerId: UInt32) -> MembersTox.Peer {
        return MembersTox.Peer(peerId: peerId, key: key("C1"), name: "Chen", role: .user, online: true)
    }

    private func dana(_ peerId: UInt32) -> MembersTox.Peer {
        return MembersTox.Peer(peerId: peerId, key: key("D1"), name: "Dana", role: .user, online: true)
    }

    private func emre(_ peerId: UInt32) -> MembersTox.Peer {
        return MembersTox.Peer(peerId: peerId, key: key("E1"), name: "Emre", role: .user, online: true)
    }

    /// A profile as the app before this change wrote it (schema 45): today's classes without OCTGroupMember, written
    /// by the app's copy of Realm, which the profile is opened with after.
    private func writeSchema45Profile(at url: URL, rows: (RLMRealm) throws -> Void) throws {
        let today = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: url.deletingLastPathComponent().appendingPathComponent("today.realm"), encryptionKey: nil))
        let names = today.realm.schema.objectSchema.map { $0.className }.filter { $0 != "OCTGroupMember" }
        XCTAssertEqual(names.count, today.realm.schema.objectSchema.count - 1, "today's profile has no OCTGroupMember")
        var classes: [AnyClass] = []
        for name in names {
            classes.append(try XCTUnwrap(NSClassFromString(name), "no class \(name)"))
        }
        let configuration = try GroupTestBed.appClass("RLMRealmConfiguration", as: RLMRealmConfiguration.Type.self).default()
        configuration.fileURL = url
        configuration.schemaVersion = 45
        configuration.objectClasses = classes
        // The default configuration of the process may come with these from objcTox: a new file needs neither.
        configuration.deleteRealmIfMigrationNeeded = false
        configuration.migrationBlock = nil
        let realmClass: AnyClass = try XCTUnwrap(NSClassFromString("RLMRealm"))
        try autoreleasepool {
            let opened = (realmClass as AnyObject).perform(NSSelectorFromString("realmWithConfiguration:error:"), with: configuration, with: nil)
            let realm = unsafeBitCast(try XCTUnwrap(opened?.takeUnretainedValue(), "the profile of schema 45 did not open"),
                                      to: RLMRealm.self)
            realm.beginWriteTransaction()
            do {
                try rows(realm)
            }
            catch {
                realm.cancelWriteTransaction()
                throw error
            }
            try realm.commitWriteTransaction()
        }
    }
}

/// Stands in for OCTTox: the peers toxcore lists in the group now, you first (peer 0), with their keys, names, roles
/// and connections. Everything else goes to the bed's Tox, its group among it.
final class MembersTox: NSObject {
    struct Peer {
        let peerId: UInt32
        let key: String
        let name: String
        let role: OCTToxGroupRole
        let online: Bool
    }

    var peers: [Peer]
    private let real: OCTTox
    private let selfKey: String

    init(real: OCTTox, selfKey: String, peers: [Peer]) {
        self.real = real
        self.selfKey = selfKey
        self.peers = peers
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return real
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || real.responds(to: aSelector)
    }

    private var listed: [Peer] {
        return [Peer(peerId: 0, key: selfKey, name: "AZ iOS", role: .founder, online: true)] + peers
    }

    @objc(groupSelfPeerIdForGroupNumber:error:)
    func groupSelfPeerId(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        return 0
    }

    /// As OCTTox lists them: a peer without a name is "Peer" and its number.
    @objc(groupPeersForGroupNumber:error:)
    func groupPeers(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> [NSDictionary] {
        return listed.map {
            ["peerId": NSNumber(value: $0.peerId),
             "name": $0.name.isEmpty ? "Peer \($0.peerId)" : $0.name,
             "role": NSNumber(value: $0.role.rawValue)]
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

    @objc(groupPeerConnectionStatusForGroupNumber:peerId:error:)
    func groupPeerConnectionStatus(groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> OCTToxConnectionStatus {
        return listed.first { $0.peerId == peerId }?.online == true ? .UDP : OCTToxConnectionStatus.none
    }

    @objc(groupPeerRoleForGroupNumber:peerId:error:)
    func groupPeerRole(groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> OCTToxGroupRole {
        return listed.first { $0.peerId == peerId }?.role ?? .user
    }

    /// The peers we removed. As toxcore does (gc_kick_peer), the peer stays listed until the test drops it, and no exit
    /// is reported for it.
    private(set) var kicked: [UInt32] = []

    @objc(groupKickPeerWithId:groupNumber:error:)
    func groupKickPeer(withId peerId: UInt32, groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Bool {
        kicked.append(peerId)
        return peers.contains { $0.peerId == peerId }
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox.
private final class MembersDataSource: NSObject {
    private let tox: MembersTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: MembersTox, realmManager: OCTRealmManager) {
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
}
