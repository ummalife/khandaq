// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// The keys of the contacts and of the members, 64 hex digits each.
private let aminaKey = String(repeating: "A1A2", count: 16)
private let bilalKey = String(repeating: "B1B2", count: 16)
private let chenKey = String(repeating: "C1C2", count: 16)
private let danaKey = String(repeating: "D1D2", count: 16)

/**
 KHANDAQ (PRS-01, inbox #127, docs/DESIGN-online-badge.md sections 3 and 4): the online dot in every list of people, as
 OnlineDotListsTest and AirContactReachReadTest hold it on Android. Forward, Invite, New group, the members of a group,
 the list of "@" and New call draw the dot of the chat list on the tile of a person who is online while our own node is;
 a group, Saved Messages and your own tile have none. A list to choose from reads the contacts by one query while it is
 open; who comes online or goes changes their own row where it stands, and no other is drawn again.
 */
final class OnlineDotListsTests: XCTestCase {
    private var worlds: [DotWorld] = []
    private var windows: [UIWindow] = []
    private var ownNode: AirNetworkState = .connecting

    override func setUp() {
        super.setUp()
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        // The screens go before the profile they read.
        for window in windows {
            window.endEditing(true)
            window.rootViewController = nil
            window.isHidden = true
        }
        windows = []
        settle(0.05)
        worlds.forEach { $0.remove() }
        worlds = []
        AirSelfNetwork.update(ownNode)
        super.tearDown()
    }

    // MARK: - The rule and the dot

    func testAContactIsOnlineWhileTheirLinkIsUpAndOurOwnNodeIs() {
        for own in [AirNetworkState.direct, .relay] {
            XCTAssertTrue(AirReach.isOnline(connection: .UDP, ownNode: own))
            XCTAssertTrue(AirReach.isOnline(connection: .TCP, ownNode: own), "a contact through a relay")
            XCTAssertFalse(AirReach.isOnline(connection: .none, ownNode: own))
        }
        for own in [AirNetworkState.connecting, .restricted, .offline] {
            XCTAssertFalse(AirReach.isOnline(connection: .UDP, ownNode: own), "somebody is online while our node is \(own)")
        }
    }

    /// A quarter of the side of a smaller tile, the presence dot on the tile of the chat list.
    func testTheDotIsAQuarterOfASmallerTile() {
        XCTAssertEqual(AirOnlineDot.side(onTile: 40), 10)
        XCTAssertEqual(AirOnlineDot.side(onTile: 44), 11)
        XCTAssertEqual(AirOnlineDot.side(onTile: 48), KQSize.presenceDot)
        XCTAssertEqual(AirOnlineDot.side(onTile: 52), KQSize.presenceDot)
    }

    /// The last call holds, whatever fades still: a dot that went and came back at once stays, one that came and went at
    /// once is away.
    func testTheDotComesAndGoesAndTheLastCallHolds() throws {
        let host = try window()
        let dot = AirOnlineDot(ring: KQColor.surface, dot: 11)
        dot.isHidden = true
        dot.frame = CGRect(x: 20, y: 20, width: dot.outerSide, height: dot.outerSide)
        host.addSubview(dot)
        XCTAssertFalse(dot.isShown)

        dot.show(true, animated: true)
        XCTAssertTrue(dot.isShown)
        settle(0.3)
        XCTAssertFalse(dot.isHidden)
        XCTAssertEqual(dot.alpha, 1)

        dot.show(false, animated: true)
        XCTAssertFalse(dot.isShown, "a dot that fades away still says online")
        settle(0.3)
        XCTAssertTrue(dot.isHidden)
        XCTAssertEqual(dot.alpha, 1, "the next dot of the row would not show")

        dot.show(true, animated: true)
        dot.show(false, animated: true)
        dot.show(true, animated: true)
        settle(0.3)
        XCTAssertTrue(dot.isShown, "the fade that was overtaken took the dot away")
        XCTAssertFalse(dot.isHidden)
        XCTAssertEqual(dot.alpha, 1)

        dot.show(false, animated: true)
        dot.show(true, animated: false)
        settle(0.3)
        XCTAssertFalse(dot.isHidden, "the row was given to somebody online while the dot of the one before faded")
        XCTAssertEqual(dot.alpha, 1)

        dot.show(true, animated: true)
        dot.show(false, animated: false)
        XCTAssertTrue(dot.isHidden, "the row was given to a group")
        settle(0.3)
        XCTAssertTrue(dot.isHidden)
    }

    /// On every tile: the dot at the end and the foot of the tile, its ring past the edge, in the ground of the rows.
    func testTheDotStandsOnTheTileOfEveryRow() throws {
        let person = AirInviteCandidate(friendNumber: 1, publicKey: aminaKey, name: "Amina", isOnline: true, isMember: false)
        let pick = AirChatPickCell(style: .default, reuseIdentifier: AirChatPickCell.reuseId)
        pick.configure(chat: chat("amina", .person, "Amina"), tile: (.person(initials: "A", tone: 1), nil), chosen: false, online: true)
        let amina = member("Amina", key: aminaKey, online: true)
        let rows: [(String, UIView, CGFloat)] = [
            ("Forward", pick, 10),
            ("Invite", AirInviteRow(candidate: person), 11),
            ("a member", AirGroupMemberRow(member: amina, status: "member, online", presence: "online", opens: true), 11),
            ("@", AirMentionRow(candidate: GroupMentionHelper.Candidate(member: amina, handle: "amina")), 11),
        ]
        for (name, row, side) in rows {
            row.frame = CGRect(x: 0, y: 0, width: 358, height: 70)
            row.layoutIfNeeded()
            let dot = try XCTUnwrap(allViews(AirOnlineDot.self, in: row).first, "\(name): no dot")
            let tile = try XCTUnwrap(allViews(AirTileView.self, in: row).first, "\(name): no tile")
            XCTAssertTrue(dot.isShown, "\(name): somebody online has no dot")
            XCTAssertEqual(allViews(AirOnlineDot.self, in: row).count, 1, "\(name): a second dot")
            XCTAssertEqual(dot.layer.borderWidth, KQStroke.focus, name)
            XCTAssertEqual(dot.bounds.width - 2 * dot.layer.borderWidth, side, accuracy: 0.01, name)
            XCTAssertEqual(dot.layer.borderColor, KQColor.surface.resolvedColor(with: dot.traitCollection).cgColor,
                           "\(name): the ring is not the ground of the row")
            let onRow = dot.convert(dot.bounds, to: row)
            let tileOnRow = tile.convert(tile.bounds, to: row)
            XCTAssertEqual(onRow.maxX, tileOnRow.maxX + KQStroke.focus, accuracy: 0.5, name)
            XCTAssertEqual(onRow.maxY, tileOnRow.maxY + KQStroke.focus, accuracy: 0.5, name)
        }
    }

    // MARK: - Who is online now

    /// One query of the contacts when the list opens and none after it; nothing is read once it is closed.
    func testTheContactsAreReadByOneQueryWhileTheListIsOpen() throws {
        let world = try makeWorld()
        let amina = try world.contact("Amina", key: aminaKey, connection: .UDP)
        let bilal = try world.contact("Bilal", key: bilalKey)
        let presence = AirContactsOnline(submanagerObjects: world.objects)
        var told: [Set<String>] = []
        presence.onChange = { told.append($0) }
        XCTAssertEqual(world.objects.contactQueries, 0, "read before the list opens")

        presence.start()
        XCTAssertEqual(presence.keys, [aminaKey])
        XCTAssertTrue(presence.isOnline(aminaKey.lowercased()), "a key in small letters is another contact")
        XCTAssertFalse(presence.isOnline(bilalKey))
        XCTAssertEqual(told, [[aminaKey]])
        settle(0.3)
        XCTAssertEqual(told.count, 1, "the first answer of the query is told as a change")

        try world.connect(bilal, .TCP)
        runMainLoop(until: { told.count == 2 })
        XCTAssertEqual(told.last, [bilalKey], "not only the contact who came online is told")
        XCTAssertEqual(presence.keys, [aminaKey, bilalKey])
        presence.start()
        XCTAssertEqual(world.objects.contactQueries, 1, "more than one query while the list is open")

        presence.stop()
        try world.connect(amina, .none)
        AirSelfNetwork.update(.offline)
        settle(0.3)
        XCTAssertEqual(told.count, 2, "a list that is closed is told")
        XCTAssertEqual(world.objects.contactQueries, 1)

        AirSelfNetwork.update(.direct)
        presence.start()
        XCTAssertEqual(world.objects.contactQueries, 2)
        XCTAssertEqual(presence.keys, [bilalKey], "opened again, the list has not read who went")
        XCTAssertEqual(told.last, [aminaKey])
    }

    /// A contact's other news, a link that goes from direct to a relay among them, tells nobody.
    func testOnlyAChangeOfPresenceIsTold() throws {
        let world = try makeWorld()
        let amina = try world.contact("Amina", key: aminaKey, connection: .UDP)
        let presence = AirContactsOnline(submanagerObjects: world.objects)
        presence.start()
        settle(0.2)
        var told: [Set<String>] = []
        presence.onChange = { told.append($0) }
        try world.connect(amina, .TCP)
        try world.write {
            amina.statusMessage = "At sea"
        }
        settle(0.3)
        XCTAssertEqual(told, [])
        XCTAssertEqual(presence.keys, [aminaKey])
        presence.stop()
    }

    func testWhileOurOwnNodeIsNotOnlineNobodyIs() throws {
        let world = try makeWorld()
        try world.contact("Amina", key: aminaKey, connection: .UDP)
        try world.contact("Bilal", key: bilalKey)
        AirSelfNetwork.update(.connecting)
        let presence = AirContactsOnline(submanagerObjects: world.objects)
        var told: [Set<String>] = []
        presence.onChange = { told.append($0) }
        presence.start()
        XCTAssertEqual(presence.keys, [])
        XCTAssertEqual(told, [[]], "a list that opens is told, though nobody came or went")
        AirSelfNetwork.update(.relay)
        XCTAssertEqual(told, [[], [aminaKey]])
        AirSelfNetwork.update(.direct)
        XCTAssertEqual(told.count, 2)
        AirSelfNetwork.update(.offline)
        XCTAssertEqual(told, [[], [aminaKey], [aminaKey]])
        XCTAssertEqual(presence.keys, [])
        presence.stop()
    }

    // MARK: - Forward

    /// The dot of each person who is online, "online" after their name for VoiceOver, neither on a group and Saved
    /// Messages; a change draws the row of that person and no other, where it stands.
    func testTheRowsOfForwardFollowTheirPeople() throws {
        let world = try makeWorld()
        try world.contact("Amina", key: aminaKey, connection: .UDP)
        let bilal = try world.contact("Bilal", key: bilalKey)
        let picker = ForwardPicker(title: "Forward",
                                   chats: [chat("saved", .saved, "Saved Messages"), chat("group", .group, "Book club", latest: 4),
                                           chat("amina-chat", .person, "Amina", latest: 3),
                                           chat("bilal-chat", .person, "Bilal", latest: 2), chat(chenKey, .person, "Chen")],
                                   tiles: ["saved": (.saved, nil)],
                                   people: ["amina-chat": aminaKey, "bilal-chat": bilalKey.lowercased(), chenKey: chenKey],
                                   submanagerObjects: world.objects,
                                   privateOf: nil,
                                   chosen: { _, _ in })
        try show(picker)
        let table = try XCTUnwrap(allViews(UITableView.self, in: picker.view).first)
        table.layoutIfNeeded()
        settle(0.2)
        let online = String(localized: "air_reach_live")
        func rows() -> [AirChatPickCell] {
            return (0..<table.numberOfRows(inSection: 0)).compactMap {
                table.cellForRow(at: IndexPath(row: $0, section: 0)) as? AirChatPickCell
            }
        }
        let before = rows()
        XCTAssertEqual(before.map { $0.titleLabel.text }, ["Saved Messages", "Book club", "Amina", "Bilal", "Chen"])
        XCTAssertEqual(before.map { $0.onlineDot.isShown }, [false, false, true, false, false])
        XCTAssertEqual(before.map { $0.accessibilityValue }, [nil, nil, online, nil, nil])
        XCTAssertEqual(world.objects.contactQueries, 1)

        // A row drawn again would say its name again.
        before.forEach { $0.titleLabel.text = "as it stood" }
        try world.connect(bilal, .UDP)
        runMainLoop(until: { before[3].onlineDot.isShown })
        XCTAssertEqual(rows().map { ObjectIdentifier($0) }, before.map { ObjectIdentifier($0) }, "the rows were made again")
        XCTAssertEqual(before.map { $0.onlineDot.isShown }, [false, false, true, true, false])
        XCTAssertEqual(before.map { $0.accessibilityValue }, [nil, nil, online, online, nil])
        XCTAssertEqual(Set(before.map { $0.titleLabel.text }), ["as it stood"], "a row was drawn again")

        AirSelfNetwork.update(.offline)
        XCTAssertEqual(before.map { $0.onlineDot.isShown }, [false, false, false, false, false], "a dot while our node is away")
        XCTAssertEqual(before.compactMap { $0.accessibilityValue }, [])
        XCTAssertEqual(world.objects.contactQueries, 1, "a change asked for the contacts again")
    }

    /// A row given again to a group, to Saved Messages or to a chat a file goes to keeps neither the dot nor the word.
    func testARowGivenAgainKeepsNeitherTheDotNorTheWord() {
        let row = AirChatPickCell(style: .default, reuseIdentifier: AirChatPickCell.reuseId)
        func givePerson() {
            row.configure(chat: chat("amina", .person, "Amina"), tile: (.person(initials: "A", tone: 1), nil), chosen: false, online: true)
            XCTAssertTrue(row.onlineDot.isShown)
            XCTAssertEqual(row.accessibilityValue, String(localized: "air_reach_live"))
        }
        givePerson()
        row.configure(chat: chat("group", .group, "Book club"), tile: (.group(initials: "BC", tone: 2), nil), chosen: false)
        XCTAssertFalse(row.onlineDot.isShown)
        XCTAssertNil(row.accessibilityValue)
        givePerson()
        row.configure(title: "Lessons", line: "Every Friday", tile: (.group(initials: "L", tone: 2), nil), identifier: "group")
        XCTAssertFalse(row.onlineDot.isShown)
        XCTAssertNil(row.accessibilityValue)
    }

    // MARK: - Invite and New group

    /// The order is the one the list opened with; a contact who comes online or goes, or who is in the group now, says it
    /// in the row they have, and a contact who is new comes after the others.
    func testTheInviteListKeepsItsOrderWhileItIsOpen() throws {
        let list = AirInviteListView(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
        list.configure(candidates: [candidate("Bilal", bilalKey), candidate("Amina", aminaKey, online: true),
                                    candidate("Chen", chenKey, online: true, member: true)])
        let rows = allViews(AirInviteRow.self, in: list)
        XCTAssertEqual(rows.map { $0.candidate.name }, ["Amina", "Bilal", "Chen"])
        XCTAssertEqual(rows.map { $0.onlineDot.isShown }, [true, false, true], "a member of the group who is online has the dot too")
        let online = String(localized: "air_reach_live")
        let later = String(localized: "air_invite_when_online")
        let already = String(localized: "air_invite_already_member")
        XCTAssertEqual(rows.map { $0.accessibilityValue }, [online, later, already + ", " + online])
        rows[0].sendActions(for: .touchUpInside)
        rows[1].sendActions(for: .touchUpInside)

        // Bilal comes online and Amina goes; the names say whether a row that did not change was drawn again.
        let names = rows.map { row in allViews(UILabel.self, in: row).first { $0.text == row.candidate.name } }
        names.forEach { $0?.text = "as it stood" }
        list.show(online: [bilalKey, chenKey])
        XCTAssertEqual(allViews(AirInviteRow.self, in: list).map { ObjectIdentifier($0) }, rows.map { ObjectIdentifier($0) },
                       "the rows moved or were made again")
        XCTAssertEqual(rows.map { $0.onlineDot.isShown }, [false, true, true])
        XCTAssertEqual(rows.map { $0.accessibilityValue }, [later, online, already + ", " + online])
        XCTAssertEqual(names.map { $0?.text }, ["Amina", "Bilal", "as it stood"], "a row that did not change was drawn again")
        XCTAssertEqual(list.chosen.map { $0.name }, ["Amina", "Bilal"], "presence changed the choice")
        let word = try XCTUnwrap(allViews(UILabel.self, in: rows[1]).first { $0.text == online })
        XCTAssertEqual(word.textColor, KQColor.live)
        XCTAssertTrue(allViews(UILabel.self, in: rows[0]).contains { $0.text == later && $0.textColor == KQColor.ink2 })

        // Bilal is in the group now, and Dana is a new contact, online.
        list.configure(candidates: [candidate("Dana", danaKey, online: true), candidate("Chen", chenKey, online: true, member: true),
                                    candidate("Bilal", bilalKey, online: true, member: true), candidate("Amina", aminaKey)])
        XCTAssertEqual(allViews(AirInviteRow.self, in: list).map { $0.candidate.name }, ["Amina", "Bilal", "Chen", "Dana"],
                       "the list was put in another order while it was open")
        XCTAssertEqual(list.chosen.map { $0.name }, ["Amina"], "a member of the group stays chosen")

        // The same people: the rows stay, with what changed.
        let now = allViews(AirInviteRow.self, in: list)
        list.configure(candidates: [candidate("Amina", aminaKey, online: true), candidate("Bilal", bilalKey, online: true),
                                    candidate("Chen", chenKey, online: true, member: true), candidate("Dana", danaKey)])
        XCTAssertEqual(allViews(AirInviteRow.self, in: list).map { ObjectIdentifier($0) }, now.map { ObjectIdentifier($0) })
        XCTAssertEqual(now.map { $0.onlineDot.isShown }, [true, true, true, false])
        XCTAssertEqual(now.map { $0.isEnabled }, [true, true, false, true])
    }

    /// New group while it is open, by the contacts of the profile: nothing of them is asked once the sheet has gone.
    func testNewGroupFollowsTheContacts() throws {
        let world = try makeWorld()
        let amina = try world.contact("Amina", key: aminaKey, connection: .UDP)
        let bilal = try world.contact("Bilal", key: bilalKey)
        let sheet = AirNewGroupController(candidates: AirInviteCandidates.load(from: world.objects, memberKeys: []),
                                          submanagerObjects: world.objects)
        try show(sheet)
        settle(0.2)
        let rows = allViews(AirInviteRow.self, in: sheet.view)
        XCTAssertEqual(rows.map { $0.candidate.name }, ["Amina", "Bilal"])
        XCTAssertEqual(rows.map { $0.onlineDot.isShown }, [true, false])

        try world.connect(bilal, .UDP)
        try world.connect(amina, .none)
        runMainLoop(until: { rows[1].onlineDot.isShown && !rows[0].onlineDot.isShown })
        XCTAssertEqual(rows.map { $0.onlineDot.isShown }, [false, true])
        XCTAssertEqual(allViews(AirInviteRow.self, in: sheet.view).map { ObjectIdentifier($0) }, rows.map { ObjectIdentifier($0) },
                       "the rows moved while the person chooses")

        AirSelfNetwork.update(.connecting)
        XCTAssertEqual(rows.map { $0.onlineDot.isShown }, [false, false], "a dot while our node connects")
        AirSelfNetwork.update(.direct)
        XCTAssertEqual(rows.map { $0.onlineDot.isShown }, [false, true])

        let queries = world.objects.contactQueries
        windows.last?.rootViewController = nil
        settle(0.2)
        try world.connect(amina, .UDP)
        settle(0.2)
        XCTAssertEqual(rows.map { $0.onlineDot.isShown }, [false, true], "a sheet that is gone still follows the contacts")
        XCTAssertEqual(world.objects.contactQueries, queries)
    }

    /// The candidates are read before the sheet comes up: who went between the two has no dot, though nobody else came.
    func testWhoWentBeforeTheSheetCameUpHasNoDot() throws {
        let world = try makeWorld()
        let amina = try world.contact("Amina", key: aminaKey, connection: .UDP)
        let candidates = AirInviteCandidates.load(from: world.objects, memberKeys: [])
        XCTAssertEqual(candidates.map { $0.isOnline }, [true])
        try world.connect(amina, .none)
        let sheet = AirNewGroupController(candidates: candidates, submanagerObjects: world.objects)
        try show(sheet)
        settle(0.2)
        XCTAssertEqual(allViews(AirInviteRow.self, in: sheet.view).map { $0.onlineDot.isShown }, [false])
    }

    /// Invite of a group, whose rows say who is in it too.
    func testInviteFollowsTheContacts() throws {
        let world = try makeWorld()
        try world.contact("Amina", key: aminaKey, connection: .UDP)
        let bilal = try world.contact("Bilal", key: bilalKey)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = world.realm
        world.kept.append(groups)
        let screen = AirGroupInviteController(chat: try world.group("Book club", number: 12), submanagerGroups: groups,
                                              submanagerObjects: world.objects, store: AirLocalStore())
        try show(UINavigationController(rootViewController: screen))
        settle(0.2)
        let rows = allViews(AirInviteRow.self, in: screen.view)
        XCTAssertEqual(rows.map { $0.candidate.name }, ["Amina", "Bilal"])
        XCTAssertEqual(rows.map { $0.onlineDot.isShown }, [true, false])
        try world.connect(bilal, .TCP)
        runMainLoop(until: { rows[1].onlineDot.isShown })
        XCTAssertEqual(rows.map { $0.onlineDot.isShown }, [true, true])
        XCTAssertEqual(rows[1].accessibilityValue, String(localized: "air_reach_live"))
        XCTAssertEqual(allViews(AirInviteRow.self, in: screen.view).map { ObjectIdentifier($0) }, rows.map { ObjectIdentifier($0) })
        AirSelfNetwork.update(.offline)
        XCTAssertEqual(rows.map { $0.onlineDot.isShown }, [false, false])
    }

    /// Opened while our own node is not online, the list says "online" of nobody.
    func testNobodyIsOnlineInTheListWhileOurOwnNodeIsNot() throws {
        let world = try makeWorld()
        try world.contact("Amina", key: aminaKey, connection: .UDP)
        XCTAssertEqual(AirInviteCandidates.load(from: world.objects, memberKeys: []).map { $0.isOnline }, [true])
        for own in [AirNetworkState.connecting, .restricted, .offline] {
            XCTAssertEqual(AirInviteCandidates.load(from: world.objects, memberKeys: [], ownNode: own).map { $0.isOnline }, [false])
        }
    }

    // MARK: - The members of a group and "@"

    /// A member's dot comes and goes with their word; your own tile has none, and your word stays.
    func testAMembersRowHasTheDotAndYourOwnHasOnlyTheWord() throws {
        let row = AirGroupMemberRow(member: member("Amina", key: aminaKey, online: true), status: "member, online",
                                    presence: "online", opens: true)
        let dot = try XCTUnwrap(allViews(AirOnlineDot.self, in: row).first)
        XCTAssertTrue(dot.isShown)
        row.update(member: member("Amina", key: aminaKey, online: false), status: "member, offline", presence: "offline")
        XCTAssertFalse(dot.isShown)
        row.update(member: member("Amina", key: aminaKey, online: true), status: "member, online", presence: "online")
        XCTAssertTrue(dot.isShown)

        let you = AirGroupMember(peerId: 9, name: "Isa", publicKey: danaKey, role: .founder, isOnline: true, lastSeen: 0, isSelf: true)
        let own = AirGroupMemberRow(member: you, status: "founder, online", presence: "online", opens: false)
        XCTAssertEqual(allViews(AirOnlineDot.self, in: own).map { $0.isShown }, [false], "a dot on your own tile")
        XCTAssertTrue(allViews(UILabel.self, in: own).contains { $0.text == "online" && !$0.isHidden }, "your word is gone")
    }

    /// The members "@" offers keep the order they came with while they are the same members; another letter that leaves
    /// others brings the order of now.
    func testTheListOfMentionsKeepsItsOrderWhileItIsOpen() throws {
        let host = UIView(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        let picker = AirMentionPickerView()
        host.addSubview(picker)
        func offer(_ members: [AirGroupMember], query: String = "") {
            picker.show(GroupMentionHelper.candidates(from: members, handles: GroupMentionHelper.handles(for: members), query: query))
        }
        func rows() -> [AirMentionRow] {
            return allViews(AirMentionRow.self, in: picker)
        }
        let atFirst = [member("Amina", key: aminaKey, online: false), member("Bilal", key: bilalKey, online: true),
                       member("Bashir", key: chenKey, online: false)]
        offer(atFirst)
        let shown = rows()
        XCTAssertEqual(shown.map { $0.candidate.member.name }, ["Bilal", "Amina", "Bashir"], "online first, then by name")
        XCTAssertEqual(shown.map { $0.onlineDot.isShown }, [true, false, false])
        let online = String(localized: "air_reach_live")
        XCTAssertEqual(shown.map { $0.accessibilityValue }, ["@Bilal, " + online, "@Amina", "@Bashir"])

        // Bashir comes online and Bilal goes: the rows stand, and Amina's is not drawn again.
        let names = shown.map { row in allViews(UILabel.self, in: row).first { $0.text == row.candidate.member.name } }
        names.forEach { $0?.text = "as it stood" }
        let later = [member("Amina", key: aminaKey, online: false), member("Bilal", key: bilalKey, online: false),
                     member("Bashir", key: chenKey, online: true), member("Dana", key: danaKey, online: true)]
        picker.follow(later)
        XCTAssertEqual(rows().map { ObjectIdentifier($0) }, shown.map { ObjectIdentifier($0) }, "the rows moved or were made again")
        XCTAssertEqual(shown.map { $0.onlineDot.isShown }, [false, false, true])
        XCTAssertEqual(shown.map { $0.accessibilityValue }, ["@Bilal", "@Amina", "@Bashir, " + online])
        XCTAssertEqual(names.map { $0?.text }, ["Bilal", "as it stood", "Bashir"])

        // The caret moves in the same word: the same three members, in their places.
        offer(Array(later.prefix(3)))
        XCTAssertEqual(rows().map { ObjectIdentifier($0) }, shown.map { ObjectIdentifier($0) })
        // "@b" leaves other members: those online first again.
        offer(later, query: "b")
        XCTAssertEqual(rows().map { $0.candidate.member.name }, ["Bashir", "Bilal"])
        XCTAssertEqual(rows().map { $0.onlineDot.isShown }, [true, false])

        picker.hide()
        XCTAssertTrue(rows().isEmpty)
        picker.follow(atFirst)
        XCTAssertTrue(picker.isHidden, "a change of the members opened the list")
        XCTAssertTrue(rows().isEmpty)
    }

    // MARK: - New call and Send to a contact

    /// The dot on the photo and the words while our own node is online, neither while it is not.
    func testThePickerOfNewCallHasTheDotAndNothingWhileOurNodeIsAway() throws {
        let world = try makeWorld()
        try world.contact("Amina", key: aminaKey, connection: .UDP)
        let bilal = try world.contact("Bilal", key: bilalKey)
        let screen = FriendSelectController(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: world.objects)
        try show(UINavigationController(rootViewController: screen))
        settle(0.2)
        let table = try XCTUnwrap(allViews(UITableView.self, in: screen.view).first)
        func rows() -> [String: FriendListCell] {
            table.layoutIfNeeded()
            var rows: [String: FriendListCell] = [:]
            for case let cell as FriendListCell in table.visibleCells {
                rows[cell.accessibilityLabel ?? ""] = cell
            }
            return rows
        }
        var shown = rows()
        XCTAssertEqual(Set(shown.keys), ["Amina", "Bilal"])
        XCTAssertEqual(shown["Amina"]?.onlineDot.isShown, true)
        XCTAssertEqual(shown["Amina"]?.accessibilityValue, String(localized: "status_online"))
        XCTAssertEqual(shown["Bilal"]?.onlineDot.isShown, false)
        let dot = try XCTUnwrap(shown["Amina"]?.onlineDot)
        XCTAssertEqual(dot.bounds.width - 2 * dot.layer.borderWidth, 10, accuracy: 0.01)

        try world.connect(bilal, .UDP)
        runMainLoop(until: { rows()["Bilal"]?.onlineDot.isShown == true })
        XCTAssertEqual(rows()["Bilal"]?.onlineDot.isShown, true)

        AirSelfNetwork.update(.offline)
        shown = rows()
        XCTAssertEqual(Set(shown.keys), ["Amina", "Bilal"])
        for (name, row) in shown {
            XCTAssertFalse(row.onlineDot.isShown, "\(name): a dot while our node is away")
            XCTAssertEqual(row.accessibilityValue, "", "\(name): a word of presence while our node is away")
        }
        AirSelfNetwork.update(.direct)
        XCTAssertEqual(rows()["Amina"]?.onlineDot.isShown, true)
    }

    // MARK: - Helpers

    private func makeWorld() throws -> DotWorld {
        let world = try DotWorld()
        worlds.append(world)
        return world
    }

    /// `latest`: when its last message is; 0 for a contact without a conversation.
    private func chat(_ id: String, _ kind: ForwardTargets.Kind, _ title: String, latest: Int64 = 0) -> ForwardTargets.Chat {
        return ForwardTargets.Chat(id: id, kind: kind, title: title, pinned: false, pinIndex: 0, latestMs: latest, refusal: "",
                                   gone: .none)
    }

    private func candidate(_ name: String, _ key: String, online: Bool = false, member: Bool = false) -> AirInviteCandidate {
        return AirInviteCandidate(friendNumber: 1, publicKey: key, name: name, isOnline: online, isMember: member)
    }

    private func member(_ name: String, key: String, online: Bool) -> AirGroupMember {
        return AirGroupMember(peerId: 3, name: name, publicKey: key, role: .user, isOnline: online, lastSeen: 0, isSelf: false)
    }

    /// A window of the app's scene on the screen, for what fades.
    private func window() throws -> UIWindow {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first, "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.isHidden = false
        windows.append(window)
        return window
    }

    private func show(_ controller: UIViewController) throws {
        let window = try self.window()
        window.rootViewController = controller
        window.layoutIfNeeded()
    }

    private func settle(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date(timeIntervalSinceNow: seconds))
    }

    /// Lets the main loop run until `condition` holds, 5 seconds at the most: a change of the profile comes through Realm
    /// on a later turn of the loop.
    private func runMainLoop(until condition: () -> Bool) {
        let end = Date(timeIntervalSinceNow: 5)
        while !condition() && Date() < end {
            settle(0.05)
        }
    }

    private func allViews<T: UIView>(_ type: T.Type, in view: UIView) -> [T] {
        var found: [T] = []
        for subview in view.subviews {
            if let match = subview as? T {
                found.append(match)
            }
            found += allViews(type, in: subview)
        }
        return found
    }
}

/// The contacts of a profile, with how often they were asked for.
private final class CountingObjects: OCTSubmanagerObjectsMock {
    private(set) var contactQueries = 0

    override func objects(for type: OCTFetchRequestType, predicate: NSPredicate!) -> RLMResults<AnyObject>! {
        if type == .friend {
            contactQueries += 1
        }
        return super.objects(for: type, predicate: predicate)
    }
}

/// A profile of the test's own, every object of the app's copy of its class (OwnCaptionOrderTests says why).
private final class DotWorld {
    let objects: CountingObjects
    /// What else the screens hold weakly.
    var kept: [AnyObject] = []
    private let directory: URL
    private let realmManager: OCTRealmManager

    var realm: RLMRealm {
        return realmManager.realm
    }

    init() throws {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent("online-dot-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                            encryptionKey: nil))
        objects = CountingObjects(realm: realmManager.realm)
    }

    func remove() {
        try? FileManager.default.removeItem(at: directory)
    }

    @discardableResult
    func contact(_ name: String, key: String, connection: OCTToxConnectionStatus = .none) throws -> OCTFriend {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = key
        friend.nickname = name
        friend.name = name
        friend.capabilities2 = ""
        friend.friendNumber = 1
        friend.connectionStatus = connection
        friend.isConnected = connection != .none
        realmManager.add(friend)
        return friend
    }

    func group(_ name: String, number: Int32) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = number
        chat.groupName = name
        chat.groupChatIdHex = String(repeating: "AB12", count: 16)
        realmManager.add(chat)
        return chat
    }

    /// The link of a contact comes up or goes, as objcTox writes it.
    func connect(_ friend: OCTFriend, _ connection: OCTToxConnectionStatus) throws {
        try write {
            friend.connectionStatus = connection
            friend.isConnected = connection != .none
        }
    }

    func write(_ change: () -> Void) throws {
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }
}
