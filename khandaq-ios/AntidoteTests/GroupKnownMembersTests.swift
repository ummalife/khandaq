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
    /// The contacts a test stored a presence set for (UserDefaults, as the app keeps them).
    private var contacts: [String] = []
    private var ownNode: AirNetworkState = .connecting

    override func setUp() {
        super.setUp()
        // The members read as online only while our own node is (UX-1, NET-01); the test host has no session.
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        AirSelfNetwork.update(ownNode)
        impl = nil
        dataSource = nil
        tox = nil
        // The record of joins of the bed's group lives in UserDefaults, as the app keeps it (KhandaqAnnouncedJoins:). A test
        // may have removed the chat.
        if let chat = bed?.chat, !chat.isInvalidated {
            UserDefaults.standard.removeObject(forKey: "KhandaqAnnouncedJoins:" + chat.uniqueIdentifier)
        }
        contacts.forEach { OCTPushPreview.forgetFriendPublicKey($0) }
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

    /// docs/MEMBERS.md (inbox #105): a member this device last saw online 40 days ago and toxcore does not list now stands
    /// at the end of the list, apart, and is not counted; one seen yesterday is counted, offline; one never seen online
    /// is old too.
    func testAMemberNotSeenFor30DaysStandsApartAndIsNotCounted() throws {
        let groups = try start(listing: [amina(1)])
        groups.refreshPeers(for: chat)
        let realmManager = try XCTUnwrap(bed).realmManager
        let now = Date().timeIntervalSince1970
        let role = NSNumber(value: OCTToxGroupRole.user.rawValue)
        realmManager.rememberGroupMembers([["publicKeyHex": key("B1"), "name": "Bilal", "role": role, "online": true]],
                                          for: chat, at: now - 86_400)
        realmManager.rememberGroupMembers([["publicKeyHex": key("C1"), "name": "Chen", "role": role, "online": true]],
                                          for: chat, at: now - 40 * 86_400)
        realmManager.rememberGroupMembers([["publicKeyHex": key("D1"), "name": "Dana", "role": role, "online": false]],
                                          for: chat, at: now)

        let counts = AirGroupMembers.counts(chat: chat, submanagerGroups: groups)
        XCTAssertEqual(counts.current.map { $0.name }, ["AZ iOS", "Amina", "Bilal"])
        XCTAssertEqual(counts.old.map { $0.name }, ["Chen", "Dana"])
        XCTAssertEqual(counts.reach.total, 3, "the members not seen for 30 days were counted")
        XCTAssertFalse(counts.reach.isPublic, "the bed's group is open by invitation only, as toxcore says")
        XCTAssertNil(counts.seenHeadingCount)
        XCTAssertEqual(members().map { $0.name }, ["AZ iOS", "Amina", "Bilal", "Chen", "Dana"],
                       "the screens list the current members, then the old ones")
    }

    /// g3 of docs/MEMBERS.md (inbox #105): a member we removed is still gone at a live text of theirs a second later,
    /// which is toxcore handing over what the peer sent before the removal, and back at one a minute later, without a
    /// join this device saw. A join ended the removal alone, and a member whose join was missed stayed out for good.
    func testALiveTextBringsBackAMemberWeRemovedTenSecondsAfterTheRemovalAndNotBefore() throws {
        let groups = try start(listing: [amina(1), bilal(2), chen(3), dana(4)])
        groups.refreshPeers(for: chat)
        let removedAt = Date().timeIntervalSince1970
        try groups.kickPeer(withId: 4, in: chat)
        let others: Set<String> = ["AZ iOS", "Amina", "Bilal", "Chen"]
        let chatKey: String = chat.uniqueIdentifier

        // toxcore still lists Dana, and her text of a moment ago comes in.
        impl?.tox(tox, groupMessage: "one more thing", type: .normal, groupNumber: groupNumber, peerId: 4, messageId: 0)
        XCTAssertEqual(Set(members().map { $0.name }), others, "a text right after the removal brought the member back")
        XCTAssertEqual(impl?.endGroupMarksOnLiveText(forChatKey: chatKey, peerId: 4, publicKeyHex: key("D1"), at: removedAt + 1),
                       false)
        groups.refreshPeers(for: chat)
        XCTAssertEqual(Set(members().map { $0.name }), others)

        // A minute later toxcore lists her again, and her text comes in: she is back.
        XCTAssertEqual(impl?.endGroupMarksOnLiveText(forChatKey: chatKey, peerId: 4, publicKeyHex: key("D1"), at: removedAt + 60),
                       true)
        groups.refreshPeers(for: chat)
        XCTAssertEqual(Set(members().map { $0.name }), others.union(["Dana"]))
        XCTAssertEqual(impl?.endGroupMarksOnLiveText(forChatKey: chatKey, peerId: 4, publicKeyHex: key("D1"), at: removedAt + 61),
                       false, "no mark was left to end")
    }

    /// A member said a minute ago that it is leaving, no exit followed, and its text comes in: it is back at once (docs/
    /// MEMBERS.md, "When a gone key is back"). The exit that comes after it is still the leave its notice told.
    func testALiveTextAfterALeaveNoticeBringsTheMemberBackAndAnExitAfterItStillEndsTheMembership() throws {
        let groups = try start(listing: [amina(1), dana(4)])
        groups.refreshPeers(for: chat)
        let chatKey: String = chat.uniqueIdentifier
        XCTAssertEqual(impl?.noteGroupLeaveNotice(forChatKey: chatKey, peerId: 4, publicKeyHex: key("D1"),
                                                  at: Date().timeIntervalSince1970 - 60), true)
        // As the notice of a member is handled: it is not one of the members kept by key any more.
        try XCTUnwrap(bed).realmManager.forgetGroupMember(withPublicKeyHex: key("D1"), for: chat)
        groups.refreshPeers(for: chat)
        XCTAssertFalse(members().contains { $0.name == "Dana" }, "a member that said it is leaving was still shown")

        impl?.tox(tox, groupMessage: "still here", type: .normal, groupNumber: groupNumber, peerId: 4, messageId: 0)
        XCTAssertTrue(members().contains { $0.name == "Dana" }, "a live text a minute after the notice left the member out")
        XCTAssertEqual(reach().total, 3)

        drop(peerId: 4, exitType: .quit)
        XCTAssertFalse(members().contains { $0.name == "Dana" }, "the exit after the notice did not end the membership")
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

    // MARK: - The wakes of a member who was removed

    /// A text or a file of ours to the group wakes nobody for a member we removed: at once, while toxcore still lists
    /// them, once it keeps them saved (it does, after a start too) and after a start. Saved and still on the record of
    /// joins, they were woken as a member who is away, with what we wrote. Once their key joins again they are a member
    /// again, and woken when they are away.
    func testAMemberWeRemoveIsWokenForNothingAtOnceAndAfterAStartUntilTheyJoinAgain() throws {
        let groups = try start(listing: [amina(1), dana(4, online: false)])
        join(1)
        join(4)
        let danaKey = key("D1").lowercased()
        XCTAssertEqual(woken(), [danaKey], "Dana, away, was not woken before")

        try groups.kickPeer(withId: 4, in: chat)
        XCTAssertEqual(woken(), [], "the member we removed was woken while toxcore still listed them")
        // toxcore drops Dana, with no exit, and keeps her saved.
        tox?.peers.removeAll { $0.peerId == 4 }
        tox?.saved = [key("D1")]
        XCTAssertEqual(woken(), [], "the member we removed was woken, saved")

        _ = try start(listing: [], saved: [key("D1")])
        XCTAssertEqual(woken(), [], "the member we removed was woken after a start")

        // Dana joins again with her key, then goes away.
        tox?.peers.append(dana(5))
        join(5)
        drop(peerId: 5, exitType: .timeout)
        tox?.saved = [key("D1")]
        XCTAssertEqual(woken(), [danaKey], "Dana, back with her key and away, was not woken")
    }

    /// The same for a member another moderator removes: toxcore reports their exit as a kick and keeps them saved.
    func testAMemberAModeratorRemovesIsWokenForNothingAtOnceAndAfterAStartUntilTheyJoinAgain() throws {
        _ = try start(listing: [amina(1), bilal(2), dana(4, online: false)])
        join(1)
        join(2)
        join(4)
        let danaKey = key("D1").lowercased()
        XCTAssertEqual(woken(), [danaKey], "Dana, away, was not woken before")

        drop(peerId: 4, exitType: .kick)
        tox?.saved = [key("D1")]
        XCTAssertEqual(woken(), [], "the member a moderator removed was woken, saved")

        _ = try start(listing: [], saved: [key("D1")])
        XCTAssertEqual(woken(), [], "the member a moderator removed was woken after a start")

        tox?.peers.append(dana(5))
        join(5)
        drop(peerId: 5, exitType: .quit)
        tox?.saved = [key("D1")]
        XCTAssertEqual(woken(), [danaKey], "Dana, back with her key and away, was not woken")
    }

    /// A member who closed the app or timed out, saved, is woken as before, after a start too. A key toxcore keeps saved
    /// that never joined while this device was there is not, as before.
    func testAMemberWhoClosedTheAppOrTimedOutIsWokenAsBefore() throws {
        _ = try start(listing: [amina(1), dana(4)])
        join(1)
        join(4)
        drop(peerId: 1, exitType: .quit)
        drop(peerId: 4, exitType: .timeout)
        let saved = [key("A1"), key("D1"), key("F1")]
        tox?.saved = saved
        let away: Set<String> = [key("A1").lowercased(), key("D1").lowercased()]
        XCTAssertEqual(woken(), away)

        _ = try start(listing: [], saved: saved)
        XCTAssertEqual(woken(), away, "a member who is away was not woken after a start")
    }

    /// A reaction of ours to a text or a file of a member wakes their contact, away, as before: a member whose app closed
    /// too, after a start as well. Not a member we or another moderator removed, at once or after a start, until their
    /// key joins again: their contact keeps the presence of the group, and the wake took them their own text and the
    /// emoji.
    func testAReactionWakesNoMemberWhoWasRemovedUntilTheyJoinAgain() throws {
        let groups = try start(listing: [amina(1), dana(4)])
        join(1)
        join(4)
        let aminasContact = try addContact(key("CA"), ofMember: key("A1"))
        let danasContact = try addContact(key("CD"), ofMember: key("D1"))
        drop(peerId: 1, exitType: .quit)
        XCTAssertEqual(reactionWakes(key("A1")), aminasContact, "a member whose app closed was not woken")
        XCTAssertEqual(reactionWakes(key("D1")), danasContact, "a member was not woken")

        try groups.kickPeer(withId: 4, in: chat)
        XCTAssertNil(reactionWakes(key("D1")), "the member we removed was woken while toxcore still listed them")
        tox?.peers.removeAll { $0.peerId == 4 }
        tox?.saved = [key("A1"), key("D1")]
        XCTAssertNil(reactionWakes(key("D1")), "the member we removed was woken, saved")
        _ = try start(listing: [], saved: [key("A1"), key("D1")])
        XCTAssertNil(reactionWakes(key("D1")), "the member we removed was woken after a start")
        XCTAssertEqual(reactionWakes(key("A1")), aminasContact, "a member whose app closed was not woken after a start")

        // Dana joins again with her key, then another moderator removes her.
        tox?.peers.append(dana(5))
        join(5)
        XCTAssertEqual(reactionWakes(key("D1")), danasContact, "Dana, back with her key, was not woken")
        drop(peerId: 5, exitType: .kick)
        tox?.saved = [key("A1"), key("D1")]
        XCTAssertNil(reactionWakes(key("D1")), "the member a moderator removed was woken")
        _ = try start(listing: [], saved: [key("A1"), key("D1")])
        XCTAssertNil(reactionWakes(key("D1")), "the member a moderator removed was woken after a start")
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

    // MARK: - The count of a group that was read

    /// Inbox #79 (iPhone 1.4.34): Khandaq Community, read, showed 3 unread in the list a while later, then 2, with nothing
    /// new in it, and the count came and went with its members. A group's row counts its private messages when it has
    /// unread ones (ChatListContent.unreadCount), and their read mark was kept on the row of a member's peer number alone:
    /// the row goes when toxcore lists the number no more (refreshPeersForChat), and the one made when the number is listed
    /// again had no mark, so every private message kept under that number counted again. Reading the group reads its
    /// private messages, whatever happens to the numbers after; one that comes after the reading still counts.
    func testAReadGroupStaysReadWhileItsMembersComeAndGo() throws {
        let groups = try start(listing: [amina(1), bilal(2)])
        groups.refreshPeers(for: chat)
        let anHourAgo = Date().timeIntervalSince1970 - 3600
        for text in ["Salam", "Are you there?", "Call me"] {
            try receivePrivately(text, fromPeerId: 1, key: key("A1"), name: "Amina", at: anHourAgo)
        }
        XCTAssertEqual(unread(groups), 3)

        try readGroup(groups)
        XCTAssertEqual(unread(groups), 0)

        // Amina's app closes, and she comes back on the same number.
        drop(peerId: 1, exitType: .quit)
        XCTAssertEqual(unread(groups), 0)
        tox?.peers.append(amina(1))
        groups.refreshPeers(for: chat)
        XCTAssertEqual(unread(groups), 0, "the private messages read before counted again when their author came back")

        // A start of the app: toxcore lists the members as they reconnect, Farid first, on the number Amina had.
        let restarted = try start(listing: [])
        restarted.refreshPeers(for: chat)
        tox?.peers = [MembersTox.Peer(peerId: 1, key: key("F1"), name: "Farid", role: .user, online: true), amina(2)]
        restarted.refreshPeers(for: chat)
        XCTAssertEqual(unread(restarted), 0, "the private messages read before counted again under the number they came on")

        // A private message that comes after the reading counts, on the number its author has now.
        try receivePrivately("One more", fromPeerId: 2, key: key("A1"), name: "Amina", at: nil)
        XCTAssertEqual(unread(restarted), 1)
    }

    /// The mark of one private conversation (GroupPeerPrivateController) still reads what came before it, to the second:
    /// NSPredicate kept the moment as a float (%f), 128 s steps at today's times, so a private message read up to a minute
    /// before counted unread, or one that came up to a minute after the reading did not.
    func testAPrivateConversationCountsUnreadToTheSecondOfItsReading() throws {
        let groups = try start(listing: [amina(1), bilal(2)])
        groups.refreshPeers(for: chat)
        // As a float, 1 764 244 790 is 1 764 244 736 and 1 764 244 860 is 1 764 244 864 (KhandaqCommunityTests).
        let readings: [(peer: MembersTox.Peer, at: TimeInterval)] = [(amina(1), 1_764_244_790), (bilal(2), 1_764_244_860)]
        for reading in readings {
            for offset: TimeInterval in [-30, -1, 1, 30] {
                try receivePrivately("At \(offset)", fromPeerId: reading.peer.peerId, key: reading.peer.key, name: reading.peer.name,
                                     at: reading.at + offset)
            }
            groups.setPrivateLastReadDateInterval(reading.at, peerId: reading.peer.peerId, for: chat)
            XCTAssertEqual(groups.unreadPrivateMessageCount(forPeerId: reading.peer.peerId, in: chat), 2,
                           "\(reading.peer.name), read at \(reading.at)")
        }
        XCTAssertEqual(unread(groups), 4)
    }

    // MARK: - Names and keys

    /// A member is the key: a new name is kept, a new peer id is the same member, and the id another member takes is
    /// that other member. A member without a name shows the label of their key (docs/NAMES.md §5.3, "Member #0A0A0A"),
    /// not the stand-in "Peer 2" of OCTTox, whose number is not theirs once they are offline.
    func testAMemberIsKeptByKeyThroughANewNameAndANewPeerId() throws {
        let groups = try start(listing: [amina(1), MembersTox.Peer(peerId: 2, key: key("0A"), name: "", role: .user, online: true)])
        groups.refreshPeers(for: chat)
        tox?.peers = [MembersTox.Peer(peerId: 1, key: key("A1"), name: "Amina K", role: .user, online: true)]
        groups.refreshPeers(for: chat)

        let restarted = try start(listing: [])
        restarted.refreshPeers(for: chat)
        XCTAssertEqual(members().map { $0.name }, ["AZ iOS", "Amina K", NameDisplay.member(raw: "", publicKey: key("0A"))])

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

    // MARK: - The first sight (docs/NETWORK.md C6 rule 36)

    /// The long catch-up serves a member only rows written after this device first saw it online in the group: a member
    /// toxcore lists online is first seen then and keeps that time; one it lists offline, or a new name alone, is not
    /// seen until it is online; a member kept before schema 57 is first seen when it is online again, though within the
    /// minute it was last seen.
    func testAMemberIsFirstSeenWhenItIsOnlineAndKeepsThatTime() throws {
        let groups = try start(listing: [amina(1), dana(4, online: false)])
        let listed = Date().timeIntervalSince1970
        groups.refreshPeers(for: chat)
        let aminaSeen = try XCTUnwrap(firstSeen(key("A1")), "the member listed online is not kept")
        XCTAssertGreaterThanOrEqual(aminaSeen, listed)
        XCTAssertLessThanOrEqual(aminaSeen, Date().timeIntervalSince1970)
        XCTAssertEqual(firstSeen(key("D1")), 0, "the member listed offline was seen")

        let realmManager = try XCTUnwrap(bed).realmManager
        realmManager.rememberGroupMembers([["publicKeyHex": key("C1"), "name": "Chen"]], for: chat, at: listed + 60)
        XCTAssertEqual(firstSeen(key("C1")), 0, "a new name alone saw its member")

        let kept = try GroupTestBed.appClass("OCTGroupMember", as: OCTGroupMember.Type.self).init()
        kept.uniqueIdentifier = chat.uniqueIdentifier + ":" + key("E1").lowercased()
        kept.chatUniqueIdentifier = chat.uniqueIdentifier
        kept.publicKeyHex = key("E1").lowercased()
        kept.name = "Emre"
        kept.role = Int32(OCTToxGroupRole.user.rawValue)
        kept.lastSeenDateInterval = listed + 3590
        realmManager.add(kept)

        let role = NSNumber(value: OCTToxGroupRole.user.rawValue)
        func online(_ byte: String, _ name: String) -> [String: Any] {
            return ["publicKeyHex": key(byte), "name": name, "role": role, "online": true]
        }
        realmManager.rememberGroupMembers([online("A1", "Amina"), online("C1", "Chen"), online("D1", "Dana"),
                                           online("E1", "Emre")], for: chat, at: listed + 3600)
        XCTAssertEqual(firstSeen(key("A1")), aminaSeen, "a member seen again was first seen again")
        XCTAssertEqual(firstSeen(key("C1")), listed + 3600)
        XCTAssertEqual(firstSeen(key("D1")), listed + 3600)
        XCTAssertEqual(firstSeen(key("E1")), listed + 3600, "a member kept before was not seen within the minute")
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
    /// you and `peers`, and keeping `saved` saved.
    private func start(listing peers: [MembersTox.Peer], saved: [String] = []) throws -> OCTSubmanagerGroups {
        let bed = try self.bed ?? GroupTestBed(peerName: "AZ iOS")
        self.bed = bed
        let tox = MembersTox(real: bed.tox, selfKey: key("5E"), peers: peers)
        tox.saved = saved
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

    /// toxcore drops the peer, then reports its exit; the read of the peers it asks for comes at the end of its quarter
    /// of a second (task 19A, PWR-02: the exits are read as the joins are).
    private func drop(peerId: UInt32, exitType: OCTToxGroupExitType) {
        let name = tox?.peers.first { $0.peerId == peerId }?.name ?? ""
        tox?.peers.removeAll { $0.peerId == peerId }
        impl?.tox(tox, groupPeerExitWithGroupNumber: groupNumber, peerId: peerId, exitType: exitType, name: name, partMessage: nil)
        let read = expectation(description: "the read of the peers the exit asked for")
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
            read.fulfill()
        }
        wait(for: [read], timeout: 30)
    }

    /// toxcore reports the join of a peer it lists.
    private func join(_ peerId: UInt32) {
        impl?.tox(tox, groupPeerJoinWithGroupNumber: groupNumber, peerId: peerId)
    }

    /// A private message of a member, kept as the private message callback keeps it, at `date` when one is given.
    private func receivePrivately(_ text: String, fromPeerId peerId: UInt32, key: String, name: String, at date: TimeInterval?) throws {
        let realmManager = try XCTUnwrap(bed).realmManager
        let message = try XCTUnwrap(realmManager.addGroupPrivateMessage(withText: text, type: .normal, chat: chat, peerId: peerId,
                                                                        peerName: name, counterpartyId: peerId,
                                                                        counterpartyPubkey: key, messageId: 0, isOutgoing: false))
        guard let date = date else {
            return
        }
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        message.dateInterval = date
        message.sortTimestamp = date
        try realm.commitWriteTransaction()
    }

    /// What opening the group and leaving it does (ChatGroupController.updateLastReadDate): the group's read mark, as
    /// OCTSubmanagerObjects changeChat:lastReadDateInterval: writes it, then the marks of its private conversations.
    private func readGroup(_ groups: OCTSubmanagerGroups) throws {
        let realm: RLMRealm = try XCTUnwrap(bed).realmManager.realm
        realm.beginWriteTransaction()
        chat.lastReadDateInterval = Date().timeIntervalSince1970
        try realm.commitWriteTransaction()
        groups.markAllPrivateThreadsRead(for: chat)
    }

    /// The count on the group's row in the list.
    private func unread(_ groups: OCTSubmanagerGroups) -> Int {
        let objects = OCTSubmanagerObjectsMock(realm: bed!.realmManager.realm)
        return ChatListContent.unreadCount(for: chat, submanagerGroups: groups, submanagerObjects: objects)
    }

    /// The members a text or a file of ours to the group wakes (-wakeAwayContactsInGroupNumber:...), keys in lower case:
    /// the members as the wake sees them (-groupWakeMembersOfChat:...), each claimed in the 190/03 set of a contact of
    /// its own, who is away.
    private func woken() -> Set<String> {
        let members = NSMutableArray()
        let connected = NSMutableArray()
        let left = NSMutableArray()
        guard let impl = impl, let chatIdHex = chat.groupChatIdHex,
              let own = impl.groupWakeMembers(of: chat, groupNumber: groupNumber, chatIdHex: nil, members: members,
                                              connected: connected, left: left) else {
            XCTFail("toxcore has no such group")
            return []
        }
        let keys = members.compactMap { $0 as? String }
        var wakeSets: [String: [String]] = [:]
        for (index, memberKey) in keys.enumerated() {
            if let hash = OCTPushPreview.groupPresenceHash(forChatIdHex: chatIdHex, peerPublicKeyHex: memberKey) {
                wakeSets[String(format: "%02X", index + 1) + String(repeating: "C0", count: 31)] = [hash]
            }
        }
        let claims = OCTPushPreview.groupWakeMembers(forChatIdHex: chatIdHex,
                                                     memberKeys: keys,
                                                     connectedKeys: connected.compactMap { $0 as? String },
                                                     ownKey: own,
                                                     leftKeys: left.compactMap { $0 as? String },
                                                     contactWakeSets: wakeSets)
        return Set(claims.values.map { $0.lowercased() })
    }

    /// A contact of ours, offline, who is the member with this key in the group: their presence (190/02) holds the hash
    /// of the group and that key, as their client sends it.
    private func addContact(_ contactKey: String, ofMember memberKey: String) throws -> String {
        let bed = try XCTUnwrap(self.bed)
        let chatIdHex = try XCTUnwrap(chat.groupChatIdHex)
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "QA " + String(contactKey.prefix(2))
        friend.publicKey = contactKey
        friend.capabilities2 = ""
        bed.realmManager.add(friend)
        contacts.append(contactKey)
        let hash = try XCTUnwrap(OCTPushPreview.groupPresenceHash(forChatIdHex: chatIdHex, peerPublicKeyHex: memberKey))
        OCTPushPreview.storeGroupPresence([hash], forFriendPublicKey: contactKey)
        return contactKey
    }

    /// The contact a reaction of ours to a text or a file of the member with this key wakes
    /// (-groupReactionWakeContactForAuthorHex:..., which -wakeAuthorOfGroupMessage:... sends the wake to).
    private func reactionWakes(_ authorKey: String) -> String? {
        return impl?.groupReactionWakeContact(forAuthorHex: authorKey, chatIdHex: chat.groupChatIdHex, in: chat)?.publicKey
    }

    /// When this device first saw the member with this key online in the bed's group (0: not yet), nil when it keeps no
    /// such member.
    private func firstSeen(_ memberKey: String) -> TimeInterval? {
        let member = storedMembers(chatKey: chat.uniqueIdentifier).first {
            ($0.value(forKey: "publicKeyHex") as? String) == memberKey.lowercased()
        }
        return member?.value(forKey: "firstSeenDateInterval") as? TimeInterval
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

    private func dana(_ peerId: UInt32, online: Bool = true) -> MembersTox.Peer {
        return MembersTox.Peer(peerId: peerId, key: key("D1"), name: "Dana", role: .user, online: online)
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
    /// The calls the groups submanager made into toxcore (task 19A, PWR-02), the ones forwarded to the real Tox too.
    var calls = 0
    private let real: OCTTox
    private let selfKey: String

    init(real: OCTTox, selfKey: String, peers: [Peer]) {
        self.real = real
        self.selfKey = selfKey
        self.peers = peers
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        calls += 1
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
        calls += 1
        return 0
    }

    /// As OCTTox lists them: a peer without a name is "Peer" and its number.
    @objc(groupPeersForGroupNumber:error:)
    func groupPeers(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> [NSDictionary] {
        calls += 1
        return listed.map {
            ["peerId": NSNumber(value: $0.peerId),
             "name": $0.name.isEmpty ? "Peer \($0.peerId)" : $0.name,
             "role": NSNumber(value: $0.role.rawValue)]
        }
    }

    @objc(groupPeerCountForGroupNumber:error:)
    func groupPeerCount(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        calls += 1
        return UInt32(listed.count)
    }

    /// As OCTTox gives them: the numbers of the peers it lists, you among them.
    @objc(groupPeerIdsForGroupNumber:error:)
    func groupPeerIds(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> [NSNumber] {
        calls += 1
        return listed.map { NSNumber(value: $0.peerId) }
    }

    @objc(groupPeerPublicKeyHexForGroupNumber:peerId:error:)
    func groupPeerPublicKeyHex(groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> String? {
        calls += 1
        return listed.first { $0.peerId == peerId }?.key
    }

    @objc(groupPeerConnectionStatusForGroupNumber:peerId:error:)
    func groupPeerConnectionStatus(groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> OCTToxConnectionStatus {
        calls += 1
        return listed.first { $0.peerId == peerId }?.online == true ? .UDP : OCTToxConnectionStatus.none
    }

    @objc(groupPeerRoleForGroupNumber:peerId:error:)
    func groupPeerRole(groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> OCTToxGroupRole {
        calls += 1
        return listed.first { $0.peerId == peerId }?.role ?? .user
    }

    /// The peers we removed. As toxcore does (gc_kick_peer), the peer stays listed until the test drops it, and no exit
    /// is reported for it.
    private(set) var kicked: [UInt32] = []

    @objc(groupKickPeerWithId:groupNumber:error:)
    func groupKickPeer(withId peerId: UInt32, groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Bool {
        calls += 1
        kicked.append(peerId)
        return peers.contains { $0.peerId == peerId }
    }

    /// The keys toxcore keeps saved for the group: a member stays saved after it goes, whether it closed its app, left or
    /// was removed, and after a start too. As OCTTox gives them, the ones it does not list now, in upper case.
    var saved: [String] = []

    @objc(groupSavedPeerPublicKeyHexesForGroupNumber:error:)
    func groupSavedPeerPublicKeyHexes(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> [String] {
        calls += 1
        return saved.filter { savedKey in !listed.contains { $0.key.caseInsensitiveCompare(savedKey) == .orderedSame } }
            .map { $0.uppercased() }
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

/**
 Task 19A (PWR-02): what one presence event of a group costs on iOS, in a synthetic group of 128 and of 1000 members, on
 the groups submanager of objcTox with a profile of the test's own (GroupTestBed) and a stand-in for Tox (MembersTox).

 Counted, with bounds: the write transactions of the profile (RealmWrites) and the posts of octGroupPeersUpdated, each
 of which every open group screen, dossier and the chat list answer. A read of the peers that finds the group as it was
 writes nothing; one join writes what it adds; the 36 joins of a group coming online are read and posted at most a few
 times. Before task 19A a read was up to 2N+3 writes, and a storm of 36 joins 36 reads and 36 posts. The times of the
 simulator are only printed (T19A ios ...).
 */
final class GroupPresenceCostTests: XCTestCase {
    private var bed: GroupTestBed?
    private var tox: MembersTox?
    private var dataSource: CostDataSource?
    private var impl: OCTSubmanagerGroupsImpl?
    private var ownNode: AirNetworkState = .connecting
    private var writes: RealmWrites?

    override func setUp() {
        super.setUp()
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
        writes = RealmWrites()
    }

    override func tearDown() {
        writes?.remove()
        writes = nil
        AirSelfNetwork.update(ownNode)
        impl = nil
        dataSource = nil
        tox = nil
        if let chat = bed?.chat, !chat.isInvalidated {
            UserDefaults.standard.removeObject(forKey: "KhandaqAnnouncedJoins:" + chat.uniqueIdentifier)
        }
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    func testAPresenceEventInAGroupOf128CostsLittle() throws {
        try measureGroup(members: 128, online: 37, storm: true)
    }

    func testAPresenceEventInAGroupOf1000CostsLittle() throws {
        try measureGroup(members: 1000, online: 290, storm: false)
    }

    private func measureGroup(members: Int, online: Int, storm: Bool) throws {
        let writes = try XCTUnwrap(self.writes, "the writes of the profile cannot be counted")
        func peer(_ number: Int) -> MembersTox.Peer {
            return MembersTox.Peer(peerId: UInt32(number), key: String(format: "%064lX", 0x1000 + number),
                                   name: "Member \(number)", role: .user, online: true)
        }
        let groups = try start(listing: [])
        let chat = try XCTUnwrap(bed?.chat)
        var posts = 0
        let center = try XCTUnwrap(dataSource?.center)
        let token = center.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: nil) { _ in posts += 1 }
        defer {
            center.removeObserver(token)
        }

        // All of them seen once, so the offline ones stay members this device knows; then the ones online now.
        tox?.peers = (1..<members).map(peer)
        groups.refreshPeers(for: chat)
        tox?.peers = (1..<online).map(peer)
        groups.refreshPeers(for: chat)
        settle(0.4)

        // 1. A read of the peers that finds the group as it was: objcTox runs one on every exit and connection change.
        posts = 0
        writes.count = 0
        let refresh = median(runs: 5) { groups.refreshPeers(for: chat) }
        report(members, "refreshPeersForChat", refresh, "writes=\(writes.count / 5) posts=\(posts / 5)")
        XCTAssertEqual(writes.count, 0, "a read that found the group as it was wrote the profile")
        XCTAssertEqual(posts, 5, "a read is told once")

        // 2. What the header, the hint and the dossier read after each post.
        let read = median(runs: 5) { _ = AirGroupMembers.counts(chat: chat, submanagerGroups: groups) }
        report(members, "AirGroupMembers.counts", read, "members=\(AirGroupMembers.counts(chat: chat, submanagerGroups: groups).members.count)")

        // 3. One join as objcTox handles it, after a quiet moment.
        settle(0.4)
        let joiner = online
        tox?.peers.append(peer(joiner))
        posts = 0
        writes.count = 0
        let join = median(runs: 1) {
            impl?.tox(tox, groupPeerJoinWithGroupNumber: bed!.group, peerId: UInt32(joiner))
        }
        report(members, "one join", join, "writes=\(writes.count) posts=\(posts)")
        XCTAssertLessThanOrEqual(writes.count, 5, "a join wrote more than what it adds (its row, its member, its line)")
        XCTAssertEqual(posts, 1, "a join is told once")

        // 4. A storm: the group comes online and its members join one by one, as fast as toxcore tells them.
        if storm {
            tox?.peers = []
            groups.refreshPeers(for: chat)
            settle(0.4)
            posts = 0
            writes.count = 0
            let started = CACurrentMediaTime()
            for number in 1..<online {
                tox?.peers.append(peer(number))
                impl?.tox(tox, groupPeerJoinWithGroupNumber: bed!.group, peerId: UInt32(number))
            }
            let joins = CACurrentMediaTime() - started
            settle(0.5)
            report(members, "storm of \(online - 1) joins", joins, "writes=\(writes.count) posts=\(posts)")
            XCTAssertLessThanOrEqual(posts, 3, "the joins of a group coming online were read and told one by one")
            XCTAssertLessThanOrEqual(writes.count, 2 * (online - 1), "the joins of a storm wrote the whole group each time")
            let listed = AirGroupMembers.counts(chat: chat, submanagerGroups: groups).members.filter { $0.isListed && !$0.isSelf }.count
            XCTAssertEqual(listed, online - 1, "the last state of the storm was lost")
        }
    }

    // MARK: Task 19A's last part (PWR-02): exits, and the history a join serves

    func testTheExitsOfMembersWhoGoTogetherAreReadAsOneWith10Online() throws {
        try measureExits(online: 10)
    }

    func testTheExitsOfMembersWhoGoTogetherAreReadAsOneWith100Online() throws {
        try measureExits(online: 100)
    }

    func testTheExitsOfMembersWhoGoTogetherAreReadAsOneWith500Online() throws {
        try measureExits(online: 500)
    }

    /**
     One exit after a quiet moment, then 20 members who go together (8 of 10), as toxcore tells their exits (a timeout:
     their phones went away), with `online` members online. An exit read the group's whole list of peers at once, each exit
     again (about 5 calls into toxcore per member online): 20 exits were 20 reads and 20 posts. They are read as the joins
     are, once a quarter of a second.
     */
    private func measureExits(online: Int) throws {
        func peer(_ number: Int) -> MembersTox.Peer {
            return MembersTox.Peer(peerId: UInt32(number), key: String(format: "%064lX", 0x1000 + number),
                                   name: "Member \(number)", role: .user, online: true)
        }
        let groups = try start(listing: [])
        let chat = try XCTUnwrap(bed?.chat)
        let group = try XCTUnwrap(bed?.group)
        let tox = try XCTUnwrap(self.tox)
        var posts = 0
        let center = try XCTUnwrap(dataSource?.center)
        let token = center.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: nil) { _ in posts += 1 }
        defer {
            center.removeObserver(token)
        }
        tox.peers = (1...online).map(peer)
        groups.refreshPeers(for: chat)
        settle(0.4)

        func leave(_ number: Int) {
            tox.peers.removeAll { $0.peerId == UInt32(number) }
            impl?.tox(tox, groupPeerExitWithGroupNumber: group, peerId: UInt32(number), exitType: .timeout,
                      name: "Member \(number)", partMessage: nil)
        }

        // One exit alone: a read of the list, now or at the end of its quarter of a second.
        tox.calls = 0
        posts = 0
        leave(online)
        settle(0.4)
        let alone = tox.calls
        let alonePosts = posts

        // Twenty members who go together (8 of a group of 10).
        let together = min(20, online - 2)
        tox.calls = 0
        posts = 0
        let started = CACurrentMediaTime()
        for number in (online - together)..<online {
            leave(number)
        }
        let exits = CACurrentMediaTime() - started
        settle(0.5)
        report(online, "one exit", 0, "calls=\(alone) posts=\(alonePosts)")
        report(online, "\(together) exits together", exits, "calls=\(tox.calls) posts=\(posts)")
        XCTAssertEqual(alonePosts, 1, "an exit is told once")
        XCTAssertLessThanOrEqual(posts, 3, "the exits of members who went together were read and told one by one")
        XCTAssertLessThanOrEqual(tox.calls, 3 * alone + 16 * together,
                                 "the exits of members who went together read the whole list each")
        let listed = AirGroupMembers.counts(chat: chat, submanagerGroups: groups).members.filter { $0.isListed && !$0.isSelf }
        XCTAssertEqual(listed.count, online - 1 - together, "the last state of the exits was lost")
    }

    /**
     A join serves our history to the member who came, at each join, and to the group's other members once for the joins
     of 30 s, as Android's resync does; with 10, 100 and 500 online, five members who come. Each join served every member
     online, 1 to 7 s on: a list of the history built for each (historySyncPacketsForGroupBlock) and sent to each. The
     lists here are empty, so nothing is sent but the requests.
     */
    func testAJoinServesTheMemberWhoCameAndTheOthersOnceWith10_100And500Online() throws {
        let sizes: [UInt32: Int] = [1: 10, 2: 100, 3: 500]
        let joins = 5
        let lock = NSLock()
        var built: [UInt32: Int] = [:]
        var asked: [UInt32: Set<UInt32>] = [:]
        let sync = try XCTUnwrap(GroupTestBed.appClass("OCTNgcGroupHistSync", as: OCTNgcGroupHistSync.Type.self).init(
            sendPrivatePacketBlock: { group, peer, _, _ in
                lock.lock()
                asked[group, default: []].insert(peer)
                lock.unlock()
                return true
            },
            peerPublicKeyBlock: { _, peer in String(format: "%064lX", 0x1000 + Int(peer)) },
            peerNameForPeerIdBlock: { _, peer in "Member \(peer)" },
            defaultPeerNameBlock: { "Member" },
            selfPublicKeyBlock: { _ in String(repeating: "5E", count: 32) },
            peerIdForPublicKeyBlock: { _, _ in UInt32.max },
            isPublicGroupBlock: { _ in true },
            selfPeerIdBlock: { _ in 0 },
            peerIdsBlock: { group in
                // The members online and the ones who came, toxcore listing them all.
                (1...UInt32((sizes[group] ?? 0) + joins)).map { NSNumber(value: $0) }
            },
            chatForGroupBlock: { _, _ in nil },
            messagesToSyncBlock: { _ in [] },
            messageExistsBlock: { _, _, _, _, _, _, _ in false },
            fileExistsBlock: { _, _ in false },
            insertSyncedMessageBlock: { _, _, _, _, _, _, _, _, _ in nil },
            insertSyncedFileBlock: { _, _, _, _, _, _, _, _, _, _, _ in nil },
            incomingFilesDirectoryBlock: { _ in NSTemporaryDirectory() },
            fileUTIBlock: { _ in "public.data" },
            isBlockedPeerBlock: { _, _ in false },
            deliveryReceiptBlock: { _, _, _ in },
            fileSyncConfirmationBlock: { _, _, _ in }))
        sync.historySyncPacketsForGroupBlock = { group, _ in
            lock.lock()
            built[group, default: 0] += 1
            lock.unlock()
            return []
        }
        for (group, online) in sizes {
            for join in 1...joins {
                sync.handlePeerJoined(withGroupNumber: group, peerId: UInt32(online + join))
            }
        }
        // A join is answered 1 to 7 s on.
        settle(8.5)
        lock.lock()
        defer {
            lock.unlock()
        }
        for (group, online) in sizes.sorted(by: { $0.value < $1.value }) {
            let lists = built[group, default: 0]
            report(online, "\(joins) joins: lists of history built", 0, "lists=\(lists)")
            let joiners = Set((1...joins).map { UInt32(online + $0) })
            XCTAssertTrue(joiners.isSubset(of: asked[group, default: []]), "a member who came was not asked for history")
            XCTAssertGreaterThanOrEqual(lists, joins, "a member who came was not served our history")
            // Each member who came, and the others once: not every member online for each join.
            XCTAssertLessThanOrEqual(lists, 2 * joins + online, "each join served every member online")
        }
    }

    private func median(runs: Int, _ step: () -> Void) -> CFTimeInterval {
        var times: [CFTimeInterval] = []
        for _ in 0..<runs {
            let started = CACurrentMediaTime()
            step()
            times.append(CACurrentMediaTime() - started)
        }
        return times.sorted()[times.count / 2]
    }

    private func report(_ members: Int, _ step: String, _ seconds: CFTimeInterval, _ extra: String) {
        print(String(format: "T19A ios members=%d step=%@ ms=%.2f %@", members, step, seconds * 1000, extra))
    }

    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }

    private func start(listing peers: [MembersTox.Peer]) throws -> OCTSubmanagerGroups {
        let bed = try self.bed ?? GroupTestBed(peerName: "AZ iOS")
        self.bed = bed
        let tox = MembersTox(real: bed.tox, selfKey: String(repeating: "5E", count: 32), peers: peers)
        let dataSource = CostDataSource(tox: tox, realmManager: bed.realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        impl.setValue(dataSource, forKey: "dataSource")
        self.tox = tox
        self.dataSource = dataSource
        self.impl = impl
        return impl as AnyObject as! OCTSubmanagerGroups
    }
}

/**
 Task 19A (PWR-02, inbox #124): what presence costs the screens. The chat list builds itself at most once a second for
 members and contacts who come and go: it was built and sorted again at each, and a tester saw the app hang a little
 while a group of 128 came online. A person's chat decodes their photo once for its bytes: a flip of typing decoded it
 again, with the presence line worked out three times per change.
 */
final class PresenceScreensCostTests: XCTestCase {
    private let screens = HeaderScreens()
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    private var ownNode: AirNetworkState = .connecting

    override func setUp() {
        super.setUp()
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        // Our own node back while the screens still have their submanagers, then the screens go.
        AirSelfNetwork.update(ownNode)
        screens.close()
        window?.isHidden = true
        window = nil
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    func testTheListIsBuiltAtMostOnceASecondForMembersWhoComeAndGo() throws {
        let list = try showList()
        let counter = ListUpdates()
        list.delegate = counter
        kept.append(counter)
        settle(1.2)
        counter.updates = 0
        // Ten reads of a group's members, 60 ms apart, as a group coming online tells them; then the quiet after.
        for _ in 0..<10 {
            NotificationCenter.default.post(name: .octGroupPeersUpdated, object: nil, userInfo: nil)
            settle(0.06)
        }
        settle(1.2)
        print("T19A ios list builds for 10 posts in 0.6 s: \(counter.updates)")
        XCTAssertGreaterThanOrEqual(counter.updates, 1, "the list did not follow the members")
        XCTAssertLessThanOrEqual(counter.updates, 2, "the list was built again for each member who came")
    }

    func testAChangeOfThePersonDecodesTheirPhotoNoMore() throws {
        let photo = UIGraphicsImageRenderer(size: CGSize(width: 64, height: 64)).pngData { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 64, height: 64))
        }
        let screen = try screens.openPersonChat(over: "Chats", connection: .UDP, photo: photo)
        settle(0.4)
        let item = try XCTUnwrap(screen.navigationItem.ownLeftItems.first)
        guard #available(iOS 16.0, *) else {
            throw XCTSkip("menu representations need iOS 16")
        }
        let before = try XCTUnwrap((item.menuRepresentation as? UIAction)?.image, "the title has no picture of the photo")
        let friend = try XCTUnwrap(screens.friend)
        let realm = try XCTUnwrap(friend.realm)
        for typing in [true, false, true] {
            realm.beginWriteTransaction()
            friend.isTyping = typing
            try realm.commitWriteTransaction()
            settle(0.2)
        }
        let after = try XCTUnwrap((screen.navigationItem.ownLeftItems.first?.menuRepresentation as? UIAction)?.image)
        XCTAssertTrue(after === before, "a flip of typing decoded the photo again")
    }

    /// The chat list of a profile of the test's own with a person and a group, its table in a window (OwnNodeSendTests).
    private func showList() throws -> AirListDataSource {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("list-cost-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "6E", count: 32)
        friend.capabilities2 = ""
        realmManager.add(friend)
        _ = realmManager.getOrCreateChat(with: friend)
        let group = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        group.isGroup = true
        group.groupNumber = 12
        group.groupName = "Book club"
        group.groupPeerCount = 128
        group.lastActivityDateInterval = 1_800_000_000
        realmManager.add(group)
        let realm: RLMRealm = realmManager.realm
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = scene.screen.bounds
        let table = UITableView(frame: window.bounds)
        window.addSubview(table)
        window.isHidden = false
        self.window = window
        // The list holds its submanagers weakly: the test keeps them.
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        groups.onlinePeers[group.groupNumber] = [3]
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(),
                                     tableView: table,
                                     submanagerChats: chats,
                                     submanagerGroups: groups,
                                     submanagerObjects: objects,
                                     submanagerFriends: friends)
        kept += [realmManager, table, chats, groups, objects, friends, list]
        list.willAppear()
        return list
    }

    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }
}

/// Counts the builds of the chat list it is told of.
private final class ListUpdates: AirListDataSourceDelegate {
    var updates = 0

    func airList(_ list: AirListDataSource, didSelectChat chat: OCTChat) {}
    func airList(_ list: AirListDataSource, didRequestGroupInfo chat: OCTChat) {}
    func airList(_ list: AirListDataSource, didRequestPersonInfo chat: OCTChat) {}
    func airList(_ list: AirListDataSource, didRequestNewGroupWith friend: OCTFriend) {}
    func airList(_ list: AirListDataSource, present controller: UIViewController) {}
    func airListDidUpdate(_ list: AirListDataSource) {
        updates += 1
    }
    func airListSelectionDidChange(_ list: AirListDataSource) {}
    func airList(_ list: AirListDataSource, didRequestSelectionStartingAt indexPath: IndexPath) {}
}

/// Counts the write transactions of every profile while it is installed: -[RLMRealm beginWriteTransaction] counts, then
/// runs as it did. The app and this bundle each carry Realm, and objcTox writes with the app's (GroupTestBed.appClass),
/// so both classes count. objcTox writes on its realm queue while the main thread waits for it (dispatch_sync); the
/// count is read and set on the main thread between steps.
final class RealmWrites {
    private let lock = NSLock()
    private var counted = 0
    private var installed: [(method: Method, original: IMP)] = []

    var count: Int {
        get {
            lock.lock()
            defer { lock.unlock() }
            return counted
        }
        set {
            lock.lock()
            counted = newValue
            lock.unlock()
        }
    }

    init?() {
        let selector = #selector(RLMRealm.beginWriteTransaction)
        var classes: [AnyClass] = [RLMRealm.self]
        if let app = NSClassFromString("RLMRealm"), app !== RLMRealm.self {
            classes.append(app)
        }
        typealias Begin = @convention(c) (AnyObject, Selector) -> Void
        for cls in classes {
            guard let method = class_getInstanceMethod(cls, selector) else {
                continue
            }
            let original = method_getImplementation(method)
            let begin = unsafeBitCast(original, to: Begin.self)
            let counting: @convention(block) (AnyObject) -> Void = { [weak self] realm in
                if let self = self {
                    self.lock.lock()
                    self.counted += 1
                    self.lock.unlock()
                }
                begin(realm, selector)
            }
            method_setImplementation(method, imp_implementationWithBlock(counting))
            installed.append((method, original))
        }
        guard !installed.isEmpty else {
            return nil
        }
    }

    /// Puts the methods back as they were.
    func remove() {
        for (method, original) in installed {
            method_setImplementation(method, original)
        }
        installed = []
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox.
private final class CostDataSource: NSObject {
    private let tox: MembersTox
    private let realmManager: OCTRealmManager
    let center = NotificationCenter()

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
        return center
    }

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return false
    }
}
