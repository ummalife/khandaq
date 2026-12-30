// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 E13 to E15, the group screens as plain values: the order of the members, who gets a message now and
 what the header and the hint say about it, who may write, what the founder and a moderator may change,
 the invitation list, the name of a new group and the one name of a group (inbox #13), the length
 counter, and how the transcript names authors, marks a mention of you and the state of our own message.
 */
class AirGroupModelTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private let now: TimeInterval = 1_800_000_000
    /// The profiles of the dossier tests, removed after each test.
    private var directories: [URL] = []
    private var ownNode: AirNetworkState = .connecting

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        use("en")
        // The dossiers count who is online only while our own node is (UX-1, NET-01); the test host has no session.
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        AirSelfNetwork.update(ownNode)
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    // MARK: - Members

    func testMembersGoByRoleThenOnlineThenLastSeenThenName() {
        let members = [
            member(1, "Yusuf", .user, online: false, lastSeen: now - 600),
            member(2, "Ibrahim", .observer, online: true),
            member(3, "Bilal", .user, online: true),
            member(4, "Amina", .moderator, online: false, lastSeen: now - 60),
            member(5, "Samir", .founder, online: true, isSelf: true),
            member(6, "Zaynab", .user, online: false, lastSeen: now - 3600),
            member(7, "Hamza", .user, online: false, lastSeen: 0),
            member(8, "Aisha", .user, online: true),
        ]
        XCTAssertEqual(AirGroupRoster.sorted(members).map { $0.name },
                       ["Samir", "Amina", "Aisha", "Bilal", "Yusuf", "Zaynab", "Hamza", "Ibrahim"])

        XCTAssertEqual(AirGroupRoster.moderators(members).map { $0.name }, ["Amina"], "you are never offered to yourself")

        let founderElsewhere = members + [member(9, "Imam Khalid", .founder, online: false, lastSeen: now - 100)]
        XCTAssertEqual(AirGroupRoster.moderators(founderElsewhere).map { $0.name }, ["Imam Khalid", "Amina"],
                       "the founder is among the ones in charge")
    }

    /// KHANDAQ (inbox #105, docs/MEMBERS.md "The list"): when this device saw a member online says nothing of the ones
    /// online now, who go by name; two of one name, role and presence go by key, whatever their peer ids.
    func testMembersOnlineGoByNameAndTheSameNameByKey() {
        let now = Date().timeIntervalSince1970
        let online = [
            member(1, "Zaid", .user, online: true, lastSeen: now - 10),
            member(2, "Adam", .user, online: true, lastSeen: now - 5_000),
        ]
        XCTAssertEqual(AirGroupRoster.sorted(online).map { $0.name }, ["Adam", "Zaid"])

        let twins = [
            member(3, "Isa", .user, lastSeen: now - 60, key: key(2)),
            member(4, "Isa", .user, lastSeen: now - 60, key: key(1)),
        ]
        XCTAssertEqual(AirGroupRoster.sorted(twins).map { $0.peerId }, [4, 3])
    }

    func testSearchByNameIgnoresCaseAndDiacritics() {
        let members = [member(1, "Zaynab Alieva", .user), member(2, "Ibrahim Gasanov", .user), member(3, "Zoë", .user)]
        XCTAssertEqual(AirGroupRoster.filtered(members, query: "  ").count, 3, "an empty query keeps everyone")
        XCTAssertEqual(AirGroupRoster.filtered(members, query: "alieva").map { $0.peerId }, [1])
        XCTAssertEqual(AirGroupRoster.filtered(members, query: "zoe").map { $0.peerId }, [3])
        XCTAssertTrue(AirGroupRoster.filtered(members, query: "Omar").isEmpty)
        XCTAssertEqual(AirGroupRoster.searchThreshold, 20)
    }

    func testMemberRowSaysTheRoleAndThePresence() {
        XCTAssertEqual(AirGroupRoster.statusLine(for: member(1, "Amina", .moderator, online: true), now: now), "moderator, online")
        XCTAssertEqual(AirGroupRoster.statusLine(for: member(2, "Hamza", .user, online: false, lastSeen: 0), now: now), "member, offline")
        XCTAssertEqual(AirGroupRoster.statusLine(for: member(3, "Yusuf", .observer, online: false, lastSeen: now - 25 * 60), now: now),
                       "observer, offline for 25 minutes")

        use("ru")
        XCTAssertEqual(AirGroupRoster.statusLine(for: member(1, "Амина", .founder, online: true), now: now), "основатель, в сети")
        XCTAssertEqual(AirGroupRoster.statusLine(for: member(2, "Хамза", .user, online: false, lastSeen: 0), now: now), "участник, не в сети")
    }

    /// KHANDAQ (redesign v2, C06): the kit's member row: the tile of a row 14 in, the name, the presence alone under it
    /// (online in the live colour) and the role at the end; VoiceOver hears the whole status line as before.
    func testTheMemberRowHasTheRoleAtItsEnd() throws {
        let amina = member(1, "Amina", .moderator, online: true)
        let row = AirGroupMemberRow(member: amina, status: AirGroupRoster.statusLine(for: amina, now: now),
                                    presence: AirGroupRoster.presenceLine(for: amina, now: now), opens: true)
        row.frame = CGRect(x: 0, y: 0, width: 358, height: 66)
        row.layoutIfNeeded()
        let labels = subviews(of: row).compactMap { $0 as? UILabel }.filter { !$0.isHidden }
        let role = try XCTUnwrap(labels.first { $0.accessibilityIdentifier == "air.group.member.role" })
        XCTAssertEqual(role.text, "Moderator")
        let presence = try XCTUnwrap(labels.first { $0.text == "online" })
        XCTAssertEqual(presence.textColor, KQColor.live)
        let name = try XCTUnwrap(labels.first { $0.text == "Amina" })
        XCTAssertGreaterThan(role.convert(role.bounds, to: row).minX, name.convert(name.bounds, to: row).maxX,
                             "the role stands after the name")
        let tile = try XCTUnwrap(subviews(of: row).first { $0 is AirTileView })
        XCTAssertEqual(tile.bounds.size, CGSize(width: KQSize.tileRow, height: KQSize.tileRow))
        XCTAssertEqual(tile.convert(tile.bounds, to: row).minX, KQSpacing.rowInline, accuracy: 0.5)
        XCTAssertEqual(row.accessibilityLabel, "Amina")
        XCTAssertEqual(row.accessibilityValue, "moderator, online")

        let hamza = member(2, "Hamza", .user, online: false, lastSeen: now - 25 * 60)
        row.update(member: hamza, status: AirGroupRoster.statusLine(for: hamza, now: now),
                   presence: AirGroupRoster.presenceLine(for: hamza, now: now))
        XCTAssertEqual(role.text, "Member")
        XCTAssertEqual(presence.text, "offline for 25 minutes")
        XCTAssertEqual(presence.textColor, KQColor.ink2)
    }

    /// KHANDAQ (redesign v2, C06): the round mark of an invitation row is a circle in any frame (the square of its shorter
    /// side in the middle), never an ellipse; the row gives it a square of the icon's side.
    func testTheRoundMarkIsACircleInAnyFrame() {
        XCTAssertEqual(AirRoundMark.circle(in: CGRect(x: 0, y: 0, width: 20, height: 20)), CGRect(x: 0, y: 0, width: 20, height: 20))
        XCTAssertEqual(AirRoundMark.circle(in: CGRect(x: 0, y: 0, width: 30, height: 20)), CGRect(x: 5, y: 0, width: 20, height: 20))
        XCTAssertEqual(AirRoundMark.circle(in: CGRect(x: 0, y: 0, width: 20, height: 26)), CGRect(x: 0, y: 3, width: 20, height: 20))

        let candidate = AirInviteCandidate(friendNumber: 1, publicKey: key(1), name: "Amina", isOnline: true, isMember: false)
        let row = AirInviteRow(candidate: candidate)
        row.frame = CGRect(x: 0, y: 0, width: 358, height: 66)
        row.layoutIfNeeded()
        let mark = subviews(of: row).compactMap { $0 as? AirRoundMark }.first
        XCTAssertEqual(mark?.bounds.size, CGSize(width: KQSize.icon, height: KQSize.icon))
        row.isSelected = true
        XCTAssertEqual(mark?.isOn, true)
    }

    /// KHANDAQ (20.12.2026, main): the round mark on (a chat marked in the forward picker, a group a file goes to, a
    /// contact to invite) is the check of a choice of the list and of Select: a disc of switch-on under a white check
    /// (fixed-white, 4.5:1 on switch-on in every palette), in the light theme and the dark one. In the dark one it was
    /// the accent, pale, under its dark label colour (on-accent).
    func testTheRoundMarkOnIsSwitchOnUnderAWhiteCheck() throws {
        /// The colour, 8 bits a channel in sRGB.
        func channels(_ color: UIColor) -> [Int] {
            var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
            color.getRed(&red, green: &green, blue: &blue, alpha: &alpha)
            return [red, green, blue, alpha].map { Int(($0 * 255).rounded()) }
        }
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(userInterfaceStyle: style)
            let side = KQSize.icon
            let mark = AirRoundMark(frame: CGRect(x: 0, y: 0, width: side, height: side))
            mark.isOn = true
            mark.layoutIfNeeded()
            let check = try XCTUnwrap(subviews(of: mark).compactMap { $0 as? UIImageView }.first,
                                      "the mark has no check")
            XCTAssertFalse(check.isHidden, "style \(style.rawValue): the mark on shows no check")
            XCTAssertEqual(channels(check.tintColor.resolvedColor(with: traits)),
                           channels(KQColor.fixedWhite.resolvedColor(with: traits)),
                           "style \(style.rawValue): the check is not white")

            // The disc as the mark draws it in these traits (its check, a view of its own, is not in it), read in the
            // middle: one pixel drawn at one pixel a point.
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            format.preferredRange = .standard
            let drawn = UIGraphicsImageRenderer(bounds: mark.bounds, format: format).image { _ in
                traits.performAsCurrent {
                    mark.draw(mark.bounds)
                }
            }
            let picture = try XCTUnwrap(drawn.cgImage, "the disc was not drawn")
            var pixel = [UInt8](repeating: 0, count: 4)
            let space = try XCTUnwrap(CGColorSpace(name: CGColorSpace.sRGB))
            let read = pixel.withUnsafeMutableBytes { buffer -> Bool in
                guard let context = CGContext(data: buffer.baseAddress, width: 1, height: 1, bitsPerComponent: 8,
                                              bytesPerRow: 4, space: space,
                                              bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
                    return false
                }
                let middle = CGFloat(picture.width / 2)
                context.draw(picture, in: CGRect(x: -middle, y: -CGFloat(picture.height / 2),
                                                 width: CGFloat(picture.width), height: CGFloat(picture.height)))
                return true
            }
            XCTAssertTrue(read, "the disc was not read")
            let wanted = channels(KQColor.switchOn.resolvedColor(with: traits))
            let found = pixel.map { Int($0) }
            for (index, (got, want)) in zip(found, wanted).enumerated() {
                XCTAssertEqual(Double(got), Double(want), accuracy: 1,
                               "style \(style.rawValue): the disc is \(pixel), not \(wanted), channel \(index)")
            }
        }
    }

    /// The sheet of a member's row in the dossier offers each item of rule 2 once, then Cancel; the UI walks found two
    /// "Write privately" and two "Make moderator" in it (17.12), the words of one action the system showed twice: the
    /// sheet adds every action once, by its own identifier. An observer gets no Write privately (toxcore refuses an
    /// observer's private message).
    func testTheSheetOfAMemberOffersEachItemOnce() throws {
        for role in [OCTToxGroupRole.founder, .observer] {
            let groups = OCTSubmanagerGroupsMock()
            let world = try dossierWorld(privacy: .public, role: role, groups: groups)
            try addMember(1, to: world)
            // A member, not the founder a new peer row holds (role 0). The row is of the classes `appClass` gives: `as?
            // OCTGroupPeer` asks the test bundle's copy of objcTox alone, and while the runtime names the app's copy the
            // role stayed the founder's.
            let realm: RLMRealm = world.realmManager.realm
            let peers = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).objects(in: realm, with: NSPredicate(format: "peerId == 1"))
            let peer = unsafeBitCast(try XCTUnwrap(peers.firstObject(), "no row of peer 1"), to: OCTGroupPeer.self)
            realm.beginWriteTransaction()
            peer.peerRole = Int32(OCTToxGroupRole.user.rawValue)
            try realm.commitWriteTransaction()
            let host = try KeyWindowHost(world.members)
            defer {
                world.members.presentedViewController?.dismiss(animated: false, completion: nil)
                host.close()
            }
            world.members.viewWillAppear(false)
            world.members.view.layoutIfNeeded()
            let row = try XCTUnwrap(memberRowsByName(world.members)[memberName(1)], "no row of \(memberName(1))")
            row.sendActions(for: .touchUpInside)
            runMainQueue()
            let sheet = try XCTUnwrap(world.members.presentedViewController as? UIAlertController, "the row opened no sheet")
            let titles = sheet.actions.map { $0.title ?? "" }
            XCTAssertEqual(titles.count, Set(titles).count, "an item twice in the sheet: \(titles), role \(role.rawValue)")
            let identifiers = sheet.actions.compactMap { $0.accessibilityIdentifier }
            XCTAssertEqual(identifiers.count, Set(identifiers).count, "\(identifiers)")
            XCTAssertEqual(titles.last, String(localized: "alert_cancel"))
            let write = String(localized: "air_group_write_privately")
            XCTAssertEqual(titles.filter { $0 == write }.count, role == .observer ? 0 : 1, "role \(role.rawValue)")
        }
    }

    func testToneFollowsTheGroupKeyWhenKnown() {
        XCTAssertEqual(member(1, "Amina", .user, key: "ABC").toneKey, "ABC")
        XCTAssertEqual(member(1, "Amina", .user).toneKey, "Amina")
    }

    // MARK: - Who gets it now

    /// In a real group toxcore gives you peer id 0, and the strip of who got a message, since removed (task 17),
    /// named you instead of the others (found on the App Review path, stage 5); the demo world gives you 900.
    func testYouAreTheFirstPeerOfARealGroup() {
        XCTAssertTrue(AirGroupMembers.isSelfPeer(0, selfPeerId: 0, groupNumber: 0))
        XCTAssertFalse(AirGroupMembers.isSelfPeer(1, selfPeerId: 0, groupNumber: 0))
        XCTAssertTrue(AirGroupMembers.isSelfPeer(900, selfPeerId: 900, groupNumber: 3))
        XCTAssertFalse(AirGroupMembers.isSelfPeer(0, selfPeerId: 0, groupNumber: -1), "a chat without a group number has no you")
    }

    /// Task 19A: "9 members, 4 online", no "now"; while someone gets a message nothing is said under the field (the
    /// dossier says who gets it now).
    func testHeaderAndHintCountTheMembersAndTheOnesOnline() {
        // The plan's group: 9 members with you, 4 others online. A message is for the 8 others.
        let reach = AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: true)
        XCTAssertEqual(reach.total, 9)
        XCTAssertEqual(reach.recipients, 8)
        XCTAssertEqual(reach.headerText, "9 members, 4 online")
        XCTAssertEqual(reach.hintKind, .some(4, of: 8))
        XCTAssertEqual(reach.hint, AirComposeHint.none)
        XCTAssertEqual(AirGroupReach(peerCount: 9, knownMembers: 9, online: 1, connected: true).hint.text, "")

        use("ru")
        XCTAssertEqual(reach.headerText, "9 участников, 4 в сети")
        let large = AirGroupReach(peerCount: 31, knownMembers: 31, online: 21, connected: true)
        XCTAssertEqual(large.headerText, "31 участник, 21 в сети")
        XCTAssertEqual(AirGroupReach(peerCount: 3, knownMembers: 3, online: 1, connected: true).headerText, "3 участника, 1 в сети")
    }

    /// KHANDAQ (UX-1, NET-01): while our own node is not online nothing of the members' presence is known, though toxcore
    /// still counts the group connected and four of them online: the line under the header says the state of our node in
    /// the words of the Network screen, with no count; nobody is online, the group counts as not connected, and the hint
    /// and the note over the members speak of our node. Online again, the numbers are back at once.
    func testOurOwnNodeNotOnlineTakesTheNumbersOfTheHeader() {
        let titles: [(AirNetworkState, String)] = [(.offline, "No network"),
                                                   (.connecting, "Connecting"),
                                                   (.restricted, "No connection through this internet")]
        for (own, title) in titles {
            for isPublic in [false, true] {
                let reach = AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: true, isPublic: isPublic, ownNode: own)
                XCTAssertEqual(reach.header, .ownNode(own))
                XCTAssertEqual(reach.headerText, title, "\(own), public \(isPublic)")
                XCTAssertEqual(reach.online, 0)
                XCTAssertFalse(reach.connected)
                XCTAssertEqual(reach.hint, AirComposeHint.ownNode(own))
                XCTAssertEqual(reach.noteText, AirComposeHint.ownNode(own)?.text)
            }
        }
        for own in [AirNetworkState.direct, .relay] {
            let reach = AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: true, ownNode: own)
            XCTAssertEqual(reach.headerText, "9 members, 4 online")
            XCTAssertEqual(reach.hint.text, "")
        }

        use("ru")
        XCTAssertEqual(AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: true, ownNode: .offline).headerText, "Нет сети")
    }

    /// KHANDAQ (UX-1, NET-01): the members while our own node is not online: nobody is online, you neither, and nobody gets
    /// a message now; who they are and when this device last saw them stay.
    func testOurOwnNodeNotOnlineLeavesNoMemberOnline() {
        let you = member(0, "AZ iOS", .founder, online: true, isSelf: true, key: key(1))
        let live = [member(1, "Amina", .user, online: true, lastSeen: 1_800_000_000, key: key(2)),
                    member(2, "Bilal", .moderator, online: true, key: key(3))]
        let off = AirGroupMemberCounts.make(isPublic: false, connected: true, now: 1_800_000_100, you: you, live: live, known: [],
                                            peerCount: 3, ownNode: .connecting)
        XCTAssertEqual(off.members.map { $0.name }.sorted(), ["AZ iOS", "Amina", "Bilal"])
        XCTAssertEqual(off.members.filter { $0.isOnline }.map { $0.name }, [])
        XCTAssertEqual(off.reach.headerText, "Connecting")
        XCTAssertEqual(off.members.first { $0.name == "Amina" }?.lastSeen, 1_800_000_000)

        let on = AirGroupMemberCounts.make(isPublic: false, connected: true, now: 1_800_000_100, you: you, live: live, known: [],
                                           peerCount: 3, ownNode: .direct)
        XCTAssertEqual(on.members.filter { $0.isOnline }.map { $0.name }.sorted(), ["AZ iOS", "Amina", "Bilal"])
        XCTAssertEqual(on.reach.headerText, "3 members, 2 online")
    }

    func testEveryoneOnlineNobodyOnlineAloneAndNotConnected() {
        // Everyone gets it now: nothing to say under the field (task 19A); the kinds stay for the dossier.
        XCTAssertEqual(AirGroupReach(peerCount: 5, knownMembers: 5, online: 4, connected: true).hintKind, .all(4))
        XCTAssertEqual(AirGroupReach(peerCount: 5, knownMembers: 5, online: 4, connected: true).hint, AirComposeHint.none)
        XCTAssertEqual(AirGroupReach(peerCount: 2, knownMembers: 2, online: 1, connected: true).hintKind, .oneOther)
        XCTAssertEqual(AirGroupReach(peerCount: 2, knownMembers: 2, online: 1, connected: true).hint, AirComposeHint.none)

        let nobody = AirGroupReach(peerCount: 9, knownMembers: 9, online: 0, connected: true)
        XCTAssertEqual(nobody.headerText, "9 members, only you online")
        XCTAssertEqual(nobody.hint.dot, .transit)
        XCTAssertEqual(nobody.hint.text, "Nobody is online: members get it when they come online")

        let alone = AirGroupReach(peerCount: 1, knownMembers: 1, online: 0, connected: true)
        XCTAssertEqual(alone.headerText, "1 member, only you online")
        XCTAssertEqual(alone.hint, AirComposeHint(text: "Only you are in the group so far: invite people from the group dossier", dot: .none))

        let offline = AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: false)
        XCTAssertEqual(offline.online, 0, "nobody gets anything while the group is not connected")
        XCTAssertEqual(offline.headerText, "9 members, not connected to the group")
        XCTAssertEqual(offline.hint.dot, .transit)

        use("ru")
        XCTAssertEqual(alone.headerText, "1 участник, в сети только вы",
                       "you are online in a group you are alone in, so the header must not say nobody is")
        XCTAssertEqual(nobody.headerText, "9 участников, в сети только вы")
    }

    func testCountsNeverContradictEachOther() {
        // The roster arrived before peerCount did: the known members count.
        XCTAssertEqual(AirGroupReach(peerCount: 0, knownMembers: 4, online: 2, connected: true).total, 4)
        // Never fewer than you.
        XCTAssertEqual(AirGroupReach(peerCount: 0, knownMembers: 0, online: 0, connected: true).total, 1)
        // More online than there are others: capped, so "5 of 3" cannot happen.
        let capped = AirGroupReach(peerCount: 4, knownMembers: 4, online: 9, connected: true)
        XCTAssertEqual(capped.online, 3)
        XCTAssertEqual(capped.hintKind, .all(3))
        XCTAssertEqual(AirGroupReach(peerCount: 4, knownMembers: 4, online: -2, connected: true).online, 0)
    }

    // MARK: - Who may write

    func testObserversAndTheVoiceStateDecideWhoWrites() {
        for voice in [OCTToxGroupVoiceState.all, .moderator, .founder] {
            XCTAssertEqual(AirGroupComposeRight.make(selfRole: .observer, voiceState: voice), .observer)
        }
        XCTAssertEqual(AirGroupComposeRight.make(selfRole: .user, voiceState: .all), .write)
        XCTAssertEqual(AirGroupComposeRight.make(selfRole: .user, voiceState: .moderator), .moderatorsOnly)
        XCTAssertEqual(AirGroupComposeRight.make(selfRole: .moderator, voiceState: .moderator), .write)
        XCTAssertEqual(AirGroupComposeRight.make(selfRole: .founder, voiceState: .moderator), .write)
        XCTAssertEqual(AirGroupComposeRight.make(selfRole: .moderator, voiceState: .founder), .founderOnly)
        XCTAssertEqual(AirGroupComposeRight.make(selfRole: .founder, voiceState: .founder), .write)

        XCTAssertNil(AirGroupComposeRight.write.readOnlyText)
        XCTAssertNil(AirGroupComposeRight.write.askTitle)
        XCTAssertEqual(AirGroupComposeRight.observer.readOnlyText, "Read only. You are an observer: a moderator can give you the right to write.")
        XCTAssertEqual(AirGroupComposeRight.moderatorsOnly.askTitle, "Write to a moderator")
        XCTAssertEqual(AirGroupComposeRight.founderOnly.askTitle, "Write to the founder")

        use("ru")
        XCTAssertEqual(AirGroupComposeRight.observer.readOnlyText, "Только чтение. Вы наблюдатель: право писать может дать модератор.")
        XCTAssertEqual(AirGroupComposeRight.moderatorsOnly.askTitle, "Написать модератору")
    }

    /// GRP-05 (02.12.2026): "Your role" of a member where only the moderators and the founder write, or only the
    /// founder, is the bar in place of the field, never "You write in the group"; a member where everyone writes, the
    /// founder, a moderator and an observer keep their sentences whoever writes. In every language of the app.
    func testYourRoleSaysWhoWritesInTheWordsOfTheBar() {
        let voices: [OCTToxGroupVoiceState] = [.all, .moderator, .founder]
        XCTAssertEqual(AirGroupRoles.explanation(.user, voiceState: .moderator),
                       "Read only. Here only the moderators and the founder write.")
        XCTAssertEqual(AirGroupRoles.explanation(.user, voiceState: .founder),
                       "Read only. Here only the founder writes.")
        XCTAssertEqual(AirGroupRoles.explanation(.user, voiceState: .all),
                       "You are a member. You write in the group; the founder and the moderators manage it.")
        for voice in voices {
            XCTAssertEqual(AirGroupRoles.explanation(.founder, voiceState: voice),
                           "You founded the group. You manage its members, moderators and settings.")
            XCTAssertEqual(AirGroupRoles.explanation(.observer, voiceState: voice),
                           "You are an observer. You read the group but cannot write; "
                               + "a moderator can give you the right to write.")
        }

        for language in ["en", "ru", "ar", "zh"] {
            use(language)
            let member = String(localized: "air_group_you_user")
            XCTAssertEqual(AirGroupRoles.explanation(.user, voiceState: .moderator),
                           String(localized: "air_group_read_only_moderators"), language)
            XCTAssertEqual(AirGroupRoles.explanation(.user, voiceState: .moderator),
                           AirGroupComposeRight.moderatorsOnly.readOnlyText, language)
            XCTAssertEqual(AirGroupRoles.explanation(.user, voiceState: .founder),
                           AirGroupComposeRight.founderOnly.readOnlyText, language)
            XCTAssertNotEqual(AirGroupRoles.explanation(.user, voiceState: .founder), member, language)
            XCTAssertEqual(AirGroupRoles.explanation(.user, voiceState: .all), member, language)
            for voice in voices {
                XCTAssertEqual(AirGroupRoles.explanation(.founder, voiceState: voice),
                               String(localized: "air_group_you_founder"), "\(language) \(voice.rawValue)")
                // Where only the founder writes, the bar of a moderator reads only; their role does not.
                XCTAssertEqual(AirGroupRoles.explanation(.moderator, voiceState: voice),
                               String(localized: "air_group_you_moderator"), "\(language) \(voice.rawValue)")
                XCTAssertEqual(AirGroupRoles.explanation(.observer, voiceState: voice),
                               String(localized: "air_group_you_observer"), "\(language) \(voice.rawValue)")
            }
        }
    }

    /// The dossier asks who writes in the group for the line of your role, as the bar of the chat does.
    func testTheDossierSaysYourRoleByWhoWritesInTheGroup() throws {
        let cases: [(OCTToxGroupRole, OCTToxGroupVoiceState, String)] = [
            (.user, .all, "You are a member. You write in the group; the founder and the moderators manage it."),
            (.user, .moderator, "Read only. Here only the moderators and the founder write."),
            (.user, .founder, "Read only. Here only the founder writes."),
            (.founder, .founder, "You founded the group. You manage its members, moderators and settings."),
            (.moderator, .founder, String(localized: "air_group_you_moderator")),
            (.observer, .moderator,
             "You are an observer. You read the group but cannot write; a moderator can give you the right to write."),
        ]
        for (role, voice, line) in cases {
            let world = try dossierWorld(privacy: .public, role: role)
            let realm: RLMRealm = world.realmManager.realm
            realm.beginWriteTransaction()
            world.chat.groupVoiceState = Int32(voice.rawValue)
            try realm.commitWriteTransaction()
            world.dossier.loadViewIfNeeded()
            XCTAssertEqual((view(in: world.dossier, "air.group.dossier.role") as? UILabel)?.text, line,
                           "role \(role.rawValue), voice \(voice.rawValue)")
        }
    }

    /// Who writes may change while the dossier is open: the founder switches it in the group settings or on another
    /// device, and objcTox stores it from toxcore. The line of your role and the heading of the members follow the
    /// store within three seconds, without the dossier being opened again, as on Android. A group open by invitation:
    /// the heading of a public group names the members this device has seen whoever writes (docs/MEMBERS.md, #105).
    func testTheDossierFollowsWhoWritesAsTheProfileStoresIt() throws {
        let world = try dossierWorld(privacy: .private, role: .user)
        world.dossier.loadViewIfNeeded()
        world.members.loadViewIfNeeded()
        let role = { (self.view(in: world.dossier, "air.group.dossier.role") as? UILabel)?.text }
        let heading = { (self.view(in: world.members, "air.group.dossier.membersHeading") as? UILabel)?.text }
        let writes = "You are a member. You write in the group; the founder and the moderators manage it."
        XCTAssertEqual(role(), writes)
        XCTAssertEqual(heading(), "Who gets a message now")

        let steps: [(OCTToxGroupVoiceState, String, String)] = [
            (.founder, "Read only. Here only the founder writes.", "Members"),
            (.moderator, "Read only. Here only the moderators and the founder write.", "Members"),
            (.all, writes, "Who gets a message now"),
        ]
        let realm: RLMRealm = world.realmManager.realm
        for (voice, line, title) in steps {
            // As objcTox stores it from the voice state callback of toxcore.
            realm.beginWriteTransaction()
            world.chat.groupVoiceState = Int32(voice.rawValue)
            try realm.commitWriteTransaction()

            let followed = expectation(description: "the line of your role says who writes: \(voice.rawValue)")
            pollUntil({ role() == line }) {
                followed.fulfill()
            }
            wait(for: [followed], timeout: 3)
            XCTAssertEqual(role(), line, "voice \(voice.rawValue)")
            XCTAssertEqual(heading(), title, "voice \(voice.rawValue)")
        }
    }

    /// KHANDAQ (UX-1, NET-01): while our own node is not online nobody gets a message now, and the list of an invite-only
    /// group is headed as the members, to whoever may write too, as on every client (docs/MEMBERS.md). The open dossier
    /// follows our node.
    func testWithOurNodeNotOnlineTheDossierHeadsItsListAsTheMembers() throws {
        let world = try dossierWorld(privacy: .private, role: .user)
        world.members.loadViewIfNeeded()
        let heading = { (self.view(in: world.members, "air.group.dossier.membersHeading") as? UILabel)?.text }
        XCTAssertEqual(heading(), "Who gets a message now")
        for state in [AirNetworkState.offline, .connecting, .restricted, .relay] {
            AirSelfNetwork.update(state)
            let title = state.isOnline ? "Who gets a message now" : "Members"
            // A wait of its own, which ends: what does not come leaves nothing polling after the test.
            let deadline = Date(timeIntervalSinceNow: 3)
            while heading() != title, Date() < deadline {
                RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
            }
            XCTAssertEqual(heading(), title, "our node \(state)")
        }
    }

    /// toxcore refuses an observer's private messages (gc_send_private_message returns -5 while your role
    /// is observer), whatever the voice state: an observer has no one to ask inside the group and cannot
    /// answer a moderator's private message. A member where only the moderators or the founder write
    /// still writes privately, which is how they ask.
    func testAnObserverCanNeitherAskNorAnswerPrivately() {
        let members = [
            member(1, "Imam Khalid", .founder, online: false, lastSeen: now - 600),
            member(2, "Hamza", .moderator, online: true),
            member(3, "Maryam", .moderator, online: false, lastSeen: now - 7200),
            member(4, "Bilal", .user, online: true),
            member(5, "Samir", .observer, online: true, isSelf: true),
        ]
        for voice in [OCTToxGroupVoiceState.all, .moderator, .founder] {
            let right = AirGroupComposeRight.make(selfRole: .observer, voiceState: voice)
            XCTAssertNil(right.askTitle, "an observer has no Write to a moderator")
            XCTAssertFalse(right.canWritePrivately, "an observer cannot answer privately")
            XCTAssertEqual(right.privateRefusalText,
                           "An observer cannot write here, not even privately: ask a moderator outside the group.")
            XCTAssertTrue(AirGroupRoster.askable(members, right: right).isEmpty, "nobody to ask inside the group")
        }

        let moderatorsOnly = AirGroupComposeRight.make(selfRole: .user, voiceState: .moderator)
        XCTAssertEqual(moderatorsOnly.askTitle, "Write to a moderator")
        XCTAssertTrue(moderatorsOnly.canWritePrivately)
        XCTAssertNil(moderatorsOnly.privateRefusalText)
        XCTAssertEqual(AirGroupRoster.askable(members, right: moderatorsOnly).map { $0.name }, ["Imam Khalid", "Hamza", "Maryam"])

        let founderOnly = AirGroupComposeRight.make(selfRole: .user, voiceState: .founder)
        XCTAssertEqual(founderOnly.askTitle, "Write to the founder")
        XCTAssertTrue(founderOnly.canWritePrivately)
        XCTAssertNil(founderOnly.privateRefusalText)
        XCTAssertEqual(AirGroupRoster.askable(members, right: founderOnly).map { $0.name }, ["Imam Khalid"],
                       "Write to the founder writes to the founder alone")

        XCTAssertTrue(AirGroupComposeRight.write.canWritePrivately)
        XCTAssertNil(AirGroupComposeRight.write.privateRefusalText)
        XCTAssertTrue(AirGroupRoster.askable(members, right: .write).isEmpty, "nothing to ask while you write")

        // The words the desktop says, so that the three clients say one thing.
        let words = [
            "ru": "Наблюдатель не может писать здесь, даже лично: попросите модератора вне группы.",
            "ar": "لا يستطيع المراقب الكتابة هنا ولو على انفراد: اطلب ذلك من مشرف خارج المجموعة.",
            "zh": "旁观者不能在这里发言，私信也不行：请在群组之外联系管理员。",
        ]
        for (language, text) in words {
            use(language)
            XCTAssertEqual(AirGroupComposeRight.observer.privateRefusalText, text, language)
        }
    }

    /// At AX5 the bar of a group you only read took 522 of 874 points with the line of an observer and
    /// left the log 83. Held to its share of the screen, as ChatGroupController holds it, the bar is as
    /// tall as its text up to that share and scrolls past it; no line of it is cut.
    func testTheReadOnlyBarKeepsToItsShareOfTheScreen() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        let rights: [AirGroupComposeRight] = [.observer, .moderatorsOnly]
        for language in ["ru", "ar"] {
            use(language)
            for right in rights {
                for category in [UIContentSizeCategory.large, .accessibilityExtraExtraExtraLarge] {
                    let context = "\(right), \(language), \(category.rawValue)"
                    let laid = layOutReadOnlyBar(right, category: category)
                    let cap = laid.screen * AirGroupReadOnlyBar.screenShare
                    XCTAssertEqual(laid.bar, min(laid.content, cap), accuracy: 0.5, "the bar is not its text up to its share: \(context)")
                    XCTAssertFalse(laid.cut, "a line of the bar lost its tail: \(context)")
                    if category == .large {
                        XCTAssertLessThan(laid.content, cap, "the bar scrolls at the usual size: \(context)")
                    }
                }
            }
            let observer = layOutReadOnlyBar(.observer, category: .accessibilityExtraExtraExtraLarge)
            XCTAssertGreaterThan(observer.content, observer.screen * AirGroupReadOnlyBar.screenShare,
                                 "the text of an observer fits at AX5 without scrolling (\(language)): the cap went untested")
        }
    }

    /// KHANDAQ (redesign v2, C06): the bar stands on the composer's surface with no rule over it, as the kit draws no
    /// rule over the composer (Android 900a682da).
    func testTheReadOnlyBarStandsOnTheComposersSurfaceWithoutARule() {
        let bar = AirGroupReadOnlyBar(frame: CGRect(x: 0, y: 0, width: 390, height: 120))
        bar.configure(text: "Only moderators write here.", askTitle: "Write to a moderator", canAsk: true)
        bar.layoutIfNeeded()
        XCTAssertEqual(bar.backgroundColor, KQColor.surface)
        let rules = subviews(of: bar).filter { $0.backgroundColor == KQColor.line }
        XCTAssertEqual(rules, [], "a rule over the bar")
    }

    // MARK: - Roles

    func testFounderAndModeratorsChangeRolesWithinTheirRights() {
        let roles: [OCTToxGroupRole] = [.founder, .moderator, .user, .observer]
        for target in roles {
            for role in roles {
                XCTAssertFalse(AirGroupRoles.canSet(role, on: target, by: .user), "a member manages nothing")
                XCTAssertFalse(AirGroupRoles.canSet(role, on: target, by: .observer), "an observer manages nothing")
                XCTAssertFalse(AirGroupRoles.canSet(.founder, on: target, by: .founder), "nobody is made founder")
                XCTAssertFalse(AirGroupRoles.canSet(role, on: .founder, by: .founder), "the founder's role stays")
            }
            XCTAssertFalse(AirGroupRoles.canKick(target, by: .user))
            XCTAssertFalse(AirGroupRoles.canKick(target, by: .observer))
        }

        XCTAssertEqual(AirGroupMemberAction.available(on: .user, by: .founder), [.makeModerator, .makeObserver, .kick])
        XCTAssertEqual(AirGroupMemberAction.available(on: .moderator, by: .founder), [.makeUser, .makeObserver, .kick])
        XCTAssertEqual(AirGroupMemberAction.available(on: .observer, by: .founder), [.makeModerator, .makeUser, .kick])
        XCTAssertEqual(AirGroupMemberAction.available(on: .founder, by: .founder), [])

        XCTAssertEqual(AirGroupMemberAction.available(on: .user, by: .moderator), [.makeObserver, .kick])
        XCTAssertEqual(AirGroupMemberAction.available(on: .observer, by: .moderator), [.makeUser, .kick])
        XCTAssertEqual(AirGroupMemberAction.available(on: .moderator, by: .moderator), [], "moderators do not manage each other")
        XCTAssertEqual(AirGroupMemberAction.available(on: .founder, by: .moderator), [])
        XCTAssertEqual(AirGroupMemberAction.available(on: .user, by: .user), [])
    }

    func testEveryChangeIsAskedInOneSentenceAndToldOnceDone() {
        let ask = AirGroupMemberAction.makeModerator.confirmation(name: "Amina")
        XCTAssertEqual(ask.title, "Make \u{2068}Amina\u{2069} a moderator?")
        XCTAssertEqual(ask.message, "A moderator makes members observers and back and can remove them.")
        XCTAssertEqual(AirGroupMemberAction.makeModerator.doneText(name: "Amina"), "\u{2068}Amina\u{2069} is a moderator now")
        XCTAssertEqual(AirGroupMemberAction.kick.confirmation(name: "Omar").title, "Remove \u{2068}Omar\u{2069} from the group?")
        XCTAssertEqual(AirGroupMemberAction.kick.doneText(name: "Omar"), "\u{2068}Omar\u{2069} is no longer in the group")
        XCTAssertEqual(AirGroupMemberAction.makeObserver.role, .observer)
        XCTAssertNil(AirGroupMemberAction.kick.role)

        use("ru")
        // The name stays as it is written, so it opens the question instead of taking a case ending. KHANDAQ (names,
        // docs/NAMES.md §6.2): isolated (FSI ... PDI), so a name in another direction cannot turn the sentence.
        XCTAssertEqual(AirGroupMemberAction.makeObserver.confirmation(name: "Амина").title, "\u{2068}Амина\u{2069}: сделать наблюдателем?")
        XCTAssertEqual(AirGroupMemberAction.makeUser.doneText(name: "Омар"), "\u{2068}Омар\u{2069} теперь участник")
        XCTAssertEqual(AirGroupRoles.explanation(.observer, voiceState: .all), "Вы наблюдатель: читаете группу, но писать не можете. Право писать может дать модератор.")
    }

    // MARK: - Invitations

    func testInvitationListPutsWhoCanBeInvitedFirst() {
        let candidates = [
            candidate(1, "Yusuf", online: false),
            candidate(2, "Bilal", online: true, member: true),
            candidate(3, "Amina", online: true),
            candidate(4, "Timur", online: true),
            candidate(5, "Aisha", online: false),
            candidate(-1, "Zaid", online: true),
        ]
        // KHANDAQ (0.2.60): those offline come right after those online: their invitation waits for them.
        XCTAssertEqual(AirInviteList.arranged(candidates, query: "").map { $0.name },
                       ["Amina", "Timur", "Aisha", "Yusuf", "Bilal", "Zaid"])
        XCTAssertEqual(AirInviteList.arranged(candidates, query: "AMI").map { $0.name }, ["Amina"])

        XCTAssertTrue(candidate(3, "Amina", online: true).canInvite)
        XCTAssertFalse(candidate(2, "Bilal", online: true, member: true).canInvite, "already in the group")
        XCTAssertTrue(candidate(1, "Yusuf", online: false).canInvite, "a contact offline is invited too")
        XCTAssertFalse(candidate(-1, "Zaid", online: true).canInvite, "no friend number, nothing to send it over")

        XCTAssertNil(AirInviteList.note(for: candidate(3, "Amina", online: true)))
        XCTAssertEqual(AirInviteList.note(for: candidate(2, "Bilal", online: true, member: true)), "already in the group")
        XCTAssertEqual(AirInviteList.note(for: candidate(1, "Yusuf", online: false)), "gets the invitation once online")
        XCTAssertNil(AirInviteList.note(for: candidate(-1, "Zaid", online: false)), "nothing waits for a contact who cannot be invited")
    }

    func testInvitationListChoosesContactsByKey() {
        // A friend number is a slot of one session (the demo world gives every contact 0): choosing one
        // contact must not choose the others in the same slot.
        let list = AirInviteListView(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
        list.configure(candidates: [candidate(0, "Amina", online: true), candidate(0, "Bilal", online: true),
                                    candidate(0, "Yusuf", online: false)])
        let rows = subviews(of: list).compactMap { $0 as? AirInviteRow }
        XCTAssertEqual(rows.map { $0.candidate.name }, ["Amina", "Bilal", "Yusuf"])
        rows[0].sendActions(for: .touchUpInside)
        XCTAssertEqual(list.chosen.map { $0.name }, ["Amina"])
        rows[1].sendActions(for: .touchUpInside)
        rows[0].sendActions(for: .touchUpInside)
        XCTAssertEqual(list.chosen.map { $0.name }, ["Bilal"])

        // Yusuf is offline: his row takes a choice and says that the invitation waits for him (0.2.60).
        XCTAssertTrue(rows[2].isEnabled)
        XCTAssertEqual(rows[2].accessibilityValue, "gets the invitation once online")
        rows[2].sendActions(for: .touchUpInside)
        XCTAssertEqual(list.chosen.map { $0.name }, ["Bilal", "Yusuf"])

        // Bilal goes offline: he stays chosen, his invitation will wait. Yusuf joined in the meantime.
        list.configure(candidates: [candidate(0, "Amina", online: true), candidate(0, "Bilal", online: false),
                                    candidate(0, "Yusuf", online: true, member: true)])
        XCTAssertEqual(list.chosen.map { $0.name }, ["Bilal"])
    }

    func testSentInvitationsAreCounted() {
        XCTAssertEqual(String(localized: "air_invite_sent", 1), "Invitation sent")
        XCTAssertEqual(String(localized: "air_invite_sent", 3), "3 invitations sent")
        XCTAssertEqual(String(localized: "air_invite_later", 1), "Invitation will go once the contact is online")
        XCTAssertEqual(String(localized: "air_invite_later", 2), "2 invitations will go once the contacts are online")
        var tally = AirInviteTally()
        XCTAssertNil(tally.toastText, "nothing went and nothing waits: no toast")
        tally.sent = 1
        tally.later = 2
        XCTAssertEqual(tally.toastText, "Invitation sent\n2 invitations will go once the contacts are online")
        use("ru")
        XCTAssertEqual(String(localized: "air_invite_sent", 1), "Отправлено 1 приглашение")
        XCTAssertEqual(String(localized: "air_invite_sent", 3), "Отправлено 3 приглашения")
        XCTAssertEqual(String(localized: "air_invite_sent", 5), "Отправлено 5 приглашений")
        XCTAssertEqual(String(localized: "air_invite_later", 1), "1 приглашение уйдёт при появлении в сети")
        XCTAssertEqual(String(localized: "air_invite_later", 21), "21 приглашение уйдёт при появлении в сети")
        XCTAssertEqual(String(localized: "air_invite_later", 3), "3 приглашения уйдут при появлении в сети")
        XCTAssertEqual(String(localized: "air_invite_later", 5), "5 приглашений уйдут при появлении в сети")
        XCTAssertEqual(String(localized: "air_invite_when_online"), "получит приглашение, когда будет в сети")
    }

    /// KHANDAQ (0.2.60): an invitation a contact offline now cannot take waits on this device; one sent or
    /// refused does not, and only toxcore's "not sent now" counts as offline.
    func testAnInvitationThatCannotGoNowWaitsOnThisDevice() {
        let store = AirLocalStore()
        let date = Date(timeIntervalSince1970: now)
        let friends: [(number: OCTToxFriendNumber, key: String)] = [(1, key(1)), (2, key(2).lowercased()), (3, key(3)), (4, key(4)), (-1, key(5))]
        let answers: [OCTToxFriendNumber: OCTToxErrorGroupInviteFriend] = [2: .inviteFail, 3: .disconnected, 4: .friendNotFound]
        var asked: [OCTToxFriendNumber] = []
        let tally = AirOutgoingInvites.invite(friends: friends, groupNumber: 7, groupKey: groupKey(1), store: store, now: date) { friend, group in
            XCTAssertEqual(group, 7)
            asked.append(friend)
            if let code = answers[friend] {
                throw toxError(code)
            }
        }
        XCTAssertEqual(asked, [1, 2, 3, 4], "a contact without a friend number is not asked for")
        XCTAssertEqual(tally.sent, 1)
        XCTAssertEqual(tally.later, 2)
        XCTAssertEqual(tally.refused, 2)
        XCTAssertEqual(tally.firstRefusal?.code, OCTToxErrorGroupInviteFriend.friendNotFound.rawValue)
        XCTAssertEqual(store.outgoingInvites, [AirOutgoingInvite(friendKey: key(2), groupKey: groupKey(1), date: date),
                                               AirOutgoingInvite(friendKey: key(3), groupKey: groupKey(1), date: date)])
        XCTAssertEqual(tally.toastText, "Invitation sent\n2 invitations will go once the contacts are online")

        // Asked again while it waits: it goes now, and from the store too.
        let again = AirOutgoingInvites.invite(friends: [(2, key(2))], groupNumber: 7, groupKey: groupKey(1), store: store, now: date) { _, _ in }
        XCTAssertEqual(again.sent, 1)
        XCTAssertEqual(store.outgoingInvites.map { $0.friendKey }, [key(3)])

        // A group whose key is not known cannot keep one: it is a refusal, with the error said.
        let unknownGroup = AirOutgoingInvites.invite(friends: [(4, key(4))], groupNumber: 7, groupKey: "", store: store, now: date) { _, _ in
            throw toxError(.inviteFail)
        }
        XCTAssertEqual(unknownGroup.refused, 1)
        XCTAssertEqual(unknownGroup.firstRefusal?.code, OCTToxErrorGroupInviteFriend.inviteFail.rawValue)

        XCTAssertEqual(AirInviteOutcome(error: nil), .sent)
        XCTAssertEqual(AirInviteOutcome(error: toxError(.failSend)), .later)
        XCTAssertEqual(AirInviteOutcome(error: toxError(.groupNotFound)), .refused)
        XCTAssertEqual(AirInviteOutcome(error: toxError(.unknown)), .refused)
        XCTAssertEqual(AirInviteOutcome(error: NSError(domain: "other", code: OCTToxErrorGroupInviteFriend.inviteFail.rawValue)), .refused)
    }

    /// KHANDAQ (0.2.60): the invitations that wait go once the contact is online and the group is with toxcore;
    /// those of a contact or a group gone, those refused and those older than thirty days go from the store.
    func testWaitingInvitationsGoOnceTheContactIsOnline() {
        let store = AirLocalStore()
        let date = Date(timeIntervalSince1970: now)
        let waiting = [(key(1), groupKey(1)), (key(2), groupKey(1)), (key(3), groupKey(1)), (key(1), groupKey(2)),
                       (key(4), groupKey(3)), (key(5), groupKey(1)), (key(6), groupKey(1))]
        for (friend, group) in waiting {
            XCTAssertTrue(store.keepOutgoingInvite(friendKey: friend, groupKey: group, at: date, now: date))
        }
        let contacts: [String: AirOutgoingInvites.Contact] = [key(1): .online(1), key(2): .offline, key(3): .gone,
                                                               key(4): .online(4), key(5): .online(5), key(6): .online(6)]
        let groups: [String: AirOutgoingInvites.Group] = [groupKey(1): .ready(7), groupKey(2): .gone, groupKey(3): .waiting]
        var asked: [OCTToxFriendNumber] = []
        let sent = AirOutgoingInvites.sendWaiting(store: store, now: date.addingTimeInterval(3600),
                                                  contact: { contacts[$0] ?? .gone },
                                                  group: { groups[$0] ?? .gone }) { friend, group in
            XCTAssertEqual(group, 7)
            asked.append(friend)
            if friend == 5 {
                throw toxError(.failSend)
            }
            if friend == 6 {
                throw toxError(.friendNotFound)
            }
        }
        XCTAssertEqual(sent, 1)
        XCTAssertEqual(asked, [1, 5, 6], "only a contact online now, in a group with toxcore, is asked for")
        XCTAssertEqual(store.outgoingInvites.map { $0.friendKey }, [key(2), key(4), key(5)])

        // Thirty days after they were asked for, those still waiting go without a word to toxcore.
        asked = []
        let late = AirOutgoingInvites.sendWaiting(store: store, now: date.addingTimeInterval(AirLocalStore.outgoingInviteKeepSeconds + 1),
                                                  contact: { _ in .online(9) },
                                                  group: { _ in .ready(7) }) { friend, _ in
            asked.append(friend)
        }
        XCTAssertEqual(late, 0)
        XCTAssertTrue(asked.isEmpty)
        XCTAssertTrue(store.outgoingInvites.isEmpty)
    }

    // MARK: - Who is in the group already (29.11.2026, inbox #70)

    /// DESIGN-group-invite-members.md §3: a contact's own key is never a member's, so it marks nobody. A contact is in the
    /// group when the key they said is theirs there (packet 162) is the key of a member the dossier lists, online or kept
    /// by key, or when the group exchange links a listed member to them; such a row is shown with its note and cannot be
    /// chosen. Once that member is not listed (they left), the contact can be invited again.
    func testAContactWhoseKeptKeyIsListedIsInTheGroupAndCannotBeChosen() throws {
        let groups = ExchangeGroups()
        let world = try dossierWorld(privacy: .private, role: .founder, groups: groups)
        try addMember(1, name: "Amina in the group", to: world)
        try addMember(2, name: "Bilal in the group", to: world)
        try addMember(4, name: "Dana in the group", to: world)
        try addContact(key(1), number: 11, name: "Amina", online: true, to: world)
        try addContact(key(2), number: 12, name: "Bilal", online: false, to: world)
        try addContact(key(3), number: 13, name: "Chen", online: true, to: world)
        // A contact whose own key is the key of member 04: before, the only way to be marked.
        try addContact(memberKey(4), number: 14, name: "Dana", online: true, to: world)
        let store = AirLocalStore()
        XCTAssertTrue(store.keepInviteMember(friendKey: key(1), groupKey: DossierWorld.key, memberKey: memberKey(1)))

        var list = inviteCandidates(world, groups: groups, store: store)
        XCTAssertEqual(list["Amina"]?.isMember, true)
        XCTAssertEqual(list["Amina"]?.canInvite, false, "a member can be chosen")
        XCTAssertEqual(list["Amina"].flatMap { AirInviteList.note(for: $0) }, String(localized: "air_invite_already_member"))
        XCTAssertEqual(list["Bilal"]?.canInvite, true, "nothing said which member Bilal is")
        XCTAssertEqual(list["Chen"]?.canInvite, true)
        XCTAssertEqual(list["Dana"]?.canInvite, true, "a contact was taken for the member with their own key")
        XCTAssertEqual(AirInviteList.arranged(Array(list.values), query: "").map { $0.name }, ["Chen", "Dana", "Bilal", "Amina"],
                       "the rows that can be chosen come first")

        // The group exchange links member 02 to Bilal: he is in it too.
        groups.links[memberKey(2).uppercased()] = key(2)
        list = inviteCandidates(world, groups: groups, store: store)
        XCTAssertEqual(list["Bilal"]?.canInvite, false)

        // Amina is offline, and toxcore lists her no more: this device keeps her by key (inbox #50), she is still in.
        try unlistMember(1, in: world)
        XCTAssertEqual(inviteCandidates(world, groups: groups, store: store)["Amina"]?.canInvite, false)

        // She left: not listed any more, she can be invited again.
        try unlistMember(1, in: world, leaving: true)
        list = inviteCandidates(world, groups: groups, store: store)
        XCTAssertEqual(list["Amina"]?.isMember, false)
        XCTAssertEqual(list["Amina"]?.canInvite, true)
        XCTAssertNil(list["Amina"].flatMap { AirInviteList.note(for: $0) })

        // Nobody is in a group not made yet ("New group").
        let realm: RLMRealm = world.realmManager.realm
        XCTAssertTrue(AirInviteCandidates.load(from: OCTSubmanagerObjectsMock(realm: realm), memberKeys: []).allSatisfy { $0.canInvite })
    }

    /// An open list shows at once a contact who said they are in the group, and a member who left: a contact chosen who
    /// is in the group now is chosen no more.
    func testAnOpenInviteListShowsAtOnceWhoIsInTheGroup() throws {
        let groups = ExchangeGroups()
        let world = try dossierWorld(privacy: .private, role: .founder, groups: groups)
        try addMember(1, name: "Amina in the group", to: world)
        try addContact(key(1), number: 11, name: "Amina", online: true, to: world)
        let store = AirLocalStore()
        let realm: RLMRealm = world.realmManager.realm
        let invite = AirGroupInviteController(chat: world.chat, submanagerGroups: groups,
                                              submanagerObjects: OCTSubmanagerObjectsMock(realm: realm), store: store)
        invite.loadViewIfNeeded()
        let send = try XCTUnwrap(view(in: invite, "air.group.invite.send") as? UIControl)
        var row = try XCTUnwrap(inviteRow("Amina", in: invite))
        XCTAssertTrue(row.isEnabled)
        row.sendActions(for: .touchUpInside)
        XCTAssertTrue(send.isEnabled, "Amina was not chosen")

        // Her packet comes while the list is open.
        AirInviteMembers.receive(reason: OCTGroupInviteMemberReason.joined.rawValue, groupKey: DossierWorld.key,
                                 friendKey: key(1), memberKey: memberKey(1), store: store)
        runMainQueue()
        row = try XCTUnwrap(inviteRow("Amina", in: invite))
        XCTAssertFalse(row.isEnabled, "a member can be chosen")
        XCTAssertFalse(send.isEnabled, "a member stays chosen")

        // She left the group.
        try unlistMember(1, in: world, leaving: true)
        postPeersUpdated(world)
        XCTAssertEqual(inviteRow("Amina", in: invite)?.isEnabled, true)
    }

    /// The inviter's side of DESIGN-group-invite-members.md §2: the key is kept, our invitation that waits for that
    /// contact and group goes, and "«name» is already in the group" is due for why 02 within two minutes of toxcore
    /// taking our invitation (at once, or once it waited for the contact to be online), once.
    /// KHANDAQ (inbox #161, docs/DESIGN-group-member-proof.md section 8): the member's own page says that their link to
    /// one of your contacts, kept before the proof, waits for that contact, naming nobody, and shows their key as for
    /// anyone who is not a contact; a contact's page and another member's say nothing of it.
    func testAMembersPageSaysALinkKeptBeforeTheProofWaitsForItsContact() throws {
        let groups = ExchangeGroups()
        let world = try dossierWorld(privacy: .public, role: .user, groups: groups)
        try addMember(1, name: "Amina in the group", to: world)
        try addMember(2, name: "Bilal in the group", to: world)
        try addContact(key(2), number: 12, name: "Bilal", online: true, to: world)
        groups.links[memberKey(2).uppercased()] = key(2)
        let realm: RLMRealm = world.realmManager.realm
        func page(_ number: Int) throws -> UIViewController {
            let member = try XCTUnwrap(AirGroupMembers.load(chat: world.chat, submanagerGroups: groups)
                .first { $0.publicKey.lowercased() == memberKey(number) })
            let page = AirGroupMemberPageController(theme: ThemeAppearance.resolvedTheme(),
                                                    chat: world.chat,
                                                    member: member,
                                                    submanagerGroups: groups,
                                                    submanagerObjects: OCTSubmanagerObjectsMock(realm: realm),
                                                    submanagerFriends: OCTSubmanagerFriendsMock())
            page.loadViewIfNeeded()
            return page
        }
        func shown(_ identifier: String, on page: UIViewController) -> UIView? {
            return subviews(of: page.view).first { $0.accessibilityIdentifier == identifier }
        }

        XCTAssertNil(shown("air.group.memberPage.keptLink", on: try page(1)), "a member of no such link")
        groups.kept = [memberKey(1).uppercased(), memberKey(2).uppercased()]
        let amina = try page(1)
        let line = try XCTUnwrap(shown("air.group.memberPage.keptLink", on: amina) as? UILabel)
        XCTAssertEqual(line.text, String(localized: "air_group_member_kept_link"))
        XCTAssertNotNil(shown("air.group.memberPage.key", on: amina), "the key as for anyone who is not a contact")
        XCTAssertNotNil(shown("air.group.memberPage.copyKey", on: amina))
        // KHANDAQ (redesign v2, C06): the key, its sentence and Copy key on one card of the kit under their heading.
        let keyCard = try XCTUnwrap(shown("air.group.memberPage.key", on: amina)?.superview?.superview)
        XCTAssertEqual(keyCard.layer.cornerRadius, KQRadius.cardPhone)
        XCTAssertEqual(keyCard.backgroundColor, KQColor.surface)
        XCTAssertTrue(try XCTUnwrap(shown("air.group.memberPage.copyKey", on: amina)).isDescendant(of: keyCard))
        let texts = subviews(of: amina.view).compactMap { ($0 as? UILabel)?.text }
        XCTAssertFalse(texts.contains { $0.contains("Bilal") }, "the page names a contact")
        // A contact's page: no key and no line.
        let bilal = try page(2)
        XCTAssertNil(shown("air.group.memberPage.keptLink", on: bilal))
        XCTAssertNil(shown("air.group.memberPage.key", on: bilal))
    }

    func testAContactInTheGroupAlreadyIsToldOnlyRightAfterOurInvitationWent() {
        let store = AirLocalStore()
        let date = Date(timeIntervalSince1970: now)
        let alreadyMember = OCTGroupInviteMemberReason.alreadyMember.rawValue
        let joined = OCTGroupInviteMemberReason.joined.rawValue
        func told(_ reason: UInt8, by friend: Int, about group: String, at seconds: TimeInterval) -> Bool {
            return AirInviteMembers.receive(reason: reason, groupKey: group, friendKey: key(friend), memberKey: memberKey(friend),
                                            store: store, now: date.addingTimeInterval(seconds))
        }

        // toxcore takes it at once: Amina was in the group already and says so within two minutes; it is told once.
        _ = AirOutgoingInvites.invite(friends: [(1, key(1))], groupNumber: 7, groupKey: groupKey(1), store: store, now: date) { _, _ in }
        XCTAssertTrue(told(alreadyMember, by: 1, about: groupKey(1), at: 90))
        XCTAssertEqual(store.inviteMemberKey(friendKey: key(1), groupKey: groupKey(1)), memberKey(1).uppercased())
        XCTAssertFalse(told(alreadyMember, by: 1, about: groupKey(1), at: 95), "told twice for one invitation")

        // Bilal is offline: the invitation waits, and the two minutes start when it goes, once he is online.
        let later = AirOutgoingInvites.invite(friends: [(2, key(2))], groupNumber: 7, groupKey: groupKey(1), store: store, now: date) { _, _ in
            throw toxError(.failSend)
        }
        XCTAssertEqual(later.later, 1)
        let went = AirOutgoingInvites.sendWaiting(store: store, now: date.addingTimeInterval(600), contact: { _ in .online(2) },
                                                  group: { _ in .ready(7) }) { _, _ in }
        XCTAssertEqual(went, 1)
        XCTAssertTrue(told(alreadyMember, by: 2, about: groupKey(1), at: 630))

        // Chen's invitation waits: his packet (about one of ours that went before) drops it, and tells nothing.
        _ = AirOutgoingInvites.invite(friends: [(3, key(3))], groupNumber: 7, groupKey: groupKey(1), store: store, now: date) { _, _ in
            throw toxError(.failSend)
        }
        XCTAssertTrue(store.hasOutgoingInvite(friendKey: key(3), groupKey: groupKey(1)))
        XCTAssertFalse(told(alreadyMember, by: 3, about: groupKey(1), at: 10), "no invitation of ours went to him now")
        XCTAssertFalse(store.hasOutgoingInvite(friendKey: key(3), groupKey: groupKey(1)), "the invitation still waits")

        // Two minutes after the invitation went, or for why 01, nothing is told.
        _ = AirOutgoingInvites.invite(friends: [(4, key(4))], groupNumber: 7, groupKey: groupKey(1), store: store, now: date) { _, _ in }
        XCTAssertFalse(told(alreadyMember, by: 4, about: groupKey(1), at: 120))
        _ = AirOutgoingInvites.invite(friends: [(5, key(5))], groupNumber: 7, groupKey: groupKey(1), store: store, now: date) { _, _ in }
        XCTAssertFalse(told(joined, by: 5, about: groupKey(1), at: 10))
        // Nor without an invitation of ours, nor for our invitation to another group.
        XCTAssertFalse(told(alreadyMember, by: 6, about: groupKey(1), at: 0))
        _ = AirOutgoingInvites.invite(friends: [(7, key(7))], groupNumber: 8, groupKey: groupKey(2), store: store, now: date) { _, _ in }
        XCTAssertFalse(told(alreadyMember, by: 7, about: groupKey(1), at: 10))
        XCTAssertEqual(store.inviteMemberKeys(groupKey: groupKey(1)).count, 7, "each of them said which member they are")

        XCTAssertEqual(String(localized: "air_invite_already_member_format", "Amina"), "«Amina» is already in the group")
        use("ru")
        XCTAssertEqual(String(localized: "air_invite_already_member_format", "Амина"), "«Амина» уже в группе")
    }

    // MARK: - New group

    func testPrivacyIsSaidWithItsConsequence() {
        XCTAssertEqual(AirGroupPrivacy(state: .private), .inviteOnly)
        XCTAssertEqual(AirGroupPrivacy(state: .public), .openById)
        XCTAssertEqual(AirGroupPrivacy.inviteOnly.title, "By invitation only")
        XCTAssertEqual(AirGroupPrivacy.openById.consequence, "Anyone who has the group key can join, no invitation needed.")
    }

    /// A group by invitation only cannot be joined by its key, and its answer says so.
    func testInvitationOnlySaysTheKeyLetsNobodyIn() {
        XCTAssertEqual(AirGroupPrivacy.inviteOnly.consequence,
                       "Only people invited by a member can join. The group key does not let anyone in.")
        use("ru")
        XCTAssertEqual(AirGroupPrivacy.inviteOnly.consequence,
                       "Войти можно только по приглашению кого-то из участников. По ключу группы войти нельзя.")
    }

    /// A new group is open to anyone with its key unless its founder closes it on the sheet.
    func testANewGroupOpensByItsKeyUnlessItsFounderClosesIt() throws {
        var created: [Bool] = []
        let sheet = AirNewGroupController(candidates: [])
        sheet.onCreate = { _, inviteOnly, _ in
            created.append(inviteOnly)
        }
        sheet.loadViewIfNeeded()

        // KHANDAQ (redesign v2, C06): Who can join is the kit's option row; its menu offers the open answer first.
        let row = try XCTUnwrap(subviews(of: sheet.view).first { $0.accessibilityIdentifier == "air.newGroup.privacy" } as? AirOptionRow)
        XCTAssertEqual(row.choices.map { $0.identifier }, ["air.newGroup.privacy.open", "air.newGroup.privacy.inviteOnly"],
                       "the open answer comes first")
        XCTAssertEqual(row.chosen, 0)
        XCTAssertEqual(row.valueLabel.text, AirGroupPrivacy.openById.title)
        let note = try XCTUnwrap(subviews(of: sheet.view).first { $0.accessibilityIdentifier == "air.newGroup.privacy.note" } as? UILabel)
        XCTAssertEqual(note.text, AirGroupPrivacy.openById.consequence)
        XCTAssertFalse(subviews(of: sheet.view).compactMap { $0 as? UILabel }
                           .contains { $0.text == "Who can join" && $0.accessibilityTraits & UIAccessibilityTraitHeader != 0 },
                       "a heading over Who can join")

        let name = try XCTUnwrap(subviews(of: sheet.view).first { $0.accessibilityIdentifier == "air.newGroup.name" } as? UITextView)
        name.text = "Book club"
        name.delegate?.textViewDidChange?(name)
        let create = try XCTUnwrap(subviews(of: sheet.view).first { $0.accessibilityIdentifier == "air.newGroup.create" } as? UIControl)
        create.sendActions(for: .touchUpInside)

        row.pick(1)
        XCTAssertEqual(row.chosen, 1)
        XCTAssertEqual(note.text, AirGroupPrivacy.inviteOnly.consequence)
        create.sendActions(for: .touchUpInside)
        XCTAssertEqual(created, [false, true])
    }

    /// The dossier of a group by invitation only neither shows nor hands out its key: it says how members
    /// join, with Invite, and its founder can open the group to anyone with the key from there.
    func testTheDossierOfAGroupByInvitationOnlyKeepsItsKey() throws {
        let world = try dossierWorld(privacy: .private, role: .founder)
        world.dossier.loadViewIfNeeded()
        XCTAssertNotNil(view(in: world.dossier, "air.group.dossier.inviteOnly"))
        XCTAssertNotNil(view(in: world.dossier, "air.group.dossier.invite"))
        for gone in ["air.group.dossier.key", "air.group.dossier.copy", "air.group.dossier.qr"] {
            XCTAssertNil(view(in: world.dossier, gone), "\(gone) in a group by invitation only")
        }
        XCTAssertFalse(showsKey(world.dossier), "the key is on the screen")

        let open = try XCTUnwrap(view(in: world.dossier, "air.group.dossier.openByKey") as? UISwitch)
        XCTAssertFalse(open.isOn)
        open.isOn = true
        open.sendActions(for: .valueChanged)

        XCTAssertEqual(world.chat.groupPrivacyState, Int32(OCTToxGroupPrivacyState.public.rawValue))
        for shown in ["air.group.dossier.key", "air.group.dossier.copy", "air.group.dossier.qr", "air.group.dossier.invite"] {
            XCTAssertNotNil(view(in: world.dossier, shown), "\(shown) once the group is open")
        }
        XCTAssertNil(view(in: world.dossier, "air.group.dossier.inviteOnly"))
        XCTAssertNil(view(in: world.dossier, "air.group.dossier.openByKey"))
        XCTAssertTrue(showsKey(world.dossier))
    }

    func testOnlyTheFounderCanOpenAGroupByInvitationOnly() throws {
        for role in [OCTToxGroupRole.moderator, .user, .observer] {
            let world = try dossierWorld(privacy: .private, role: role)
            world.dossier.loadViewIfNeeded()
            XCTAssertNotNil(view(in: world.dossier, "air.group.dossier.inviteOnly"))
            XCTAssertNil(view(in: world.dossier, "air.group.dossier.openByKey"), "a switch for role \(role.rawValue)")
        }
    }

    /// Who can join may change while the dossier is open: in the group settings, on another device of the
    /// founder, or when the group's state first arrives from its members. objcTox stores it, and the
    /// dossier follows the store.
    func testTheDossierFollowsWhoCanJoinAsTheProfileStoresIt() throws {
        let world = try dossierWorld(privacy: .public, role: .user)
        world.dossier.loadViewIfNeeded()
        XCTAssertNotNil(view(in: world.dossier, "air.group.dossier.key"))
        XCTAssertNil(view(in: world.dossier, "air.group.dossier.inviteOnly"))

        // As objcTox stores it from the privacy callback of toxcore.
        let realm: RLMRealm = world.realmManager.realm
        realm.beginWriteTransaction()
        world.chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.private.rawValue)
        try realm.commitWriteTransaction()

        let closed = expectation(description: "the dossier took the key away")
        pollUntil({ self.view(in: world.dossier, "air.group.dossier.inviteOnly") != nil }) {
            closed.fulfill()
        }
        wait(for: [closed], timeout: 5)
        XCTAssertNil(view(in: world.dossier, "air.group.dossier.key"))
        XCTAssertFalse(showsKey(world.dossier))
    }

    /// The settings of a group open by its key, Khandaq Community among them. Opening them asks objcTox to
    /// store what toxcore holds of the group, one write after another through the queue of the realm
    /// manager, and Realm hands the screen the stored "who can join" inside the next of those writes. The
    /// screen answered there, wrote once more from inside the queue and stopped the app (16.11); it answers
    /// once the write is done, and only when who can join is not what it shows.
    func testTheSettingsOfAGroupOpenByItsKeyOpenAndFollowItWithoutWritingInsideAWrite() throws {
        for role in [OCTToxGroupRole.user, .founder] {
            let groups = StoringGroups()
            let world = try dossierWorld(privacy: .public, role: role, groups: groups)
            groups.realmManager = world.realmManager
            let settings = GroupInfoController(chat: world.chat, submanagerGroups: groups)
            settings.loadViewIfNeeded()
            settings.viewWillAppear(false)
            runMainQueue()
            XCTAssertEqual(groups.callsInsideAWrite, [], "role \(role.rawValue)")
            XCTAssertEqual(groups.refreshes, 1, "an unchanged state rebuilt the screen, role \(role.rawValue)")
            if role == .founder {
                XCTAssertEqual((view(in: settings, "air.group.settings.join") as? AirOptionRow)?.chosen, 1, "open by its key")
            }

            // The founder closes the group elsewhere: the screen follows, once.
            groups.storeAsThePrivacyCallbackDoes(.private, for: world.chat)
            let followed = expectation(description: "the settings followed who can join, role \(role.rawValue)")
            pollUntil({ groups.refreshes == 2 }) {
                followed.fulfill()
            }
            wait(for: [followed], timeout: 5)
            runMainQueue()
            XCTAssertEqual(groups.refreshes, 2, "role \(role.rawValue)")
            XCTAssertEqual(groups.callsInsideAWrite, [], "role \(role.rawValue)")
            if role == .founder {
                XCTAssertEqual((view(in: settings, "air.group.settings.join") as? AirOptionRow)?.chosen, 0, "by invitation only")
            }
        }
    }

    /// The same change as toxcore's privacy callback brings it while the dossier is open: objcTox stores who
    /// can join, then the system line that says so, and Realm hands the dossier the change inside that second
    /// write. Rebuilt there, the dossier counted the group's system lines through the queue of the realm
    /// manager from inside it, which stops the app; it rebuilds once the write is done.
    func testTheDossierFollowsWhoCanJoinWithoutReadingInsideAWrite() throws {
        let groups = StoringGroups()
        let world = try dossierWorld(privacy: .public, role: .user, groups: groups)
        groups.realmManager = world.realmManager
        world.dossier.loadViewIfNeeded()
        XCTAssertNotNil(view(in: world.dossier, "air.group.dossier.key"))

        groups.storeAsThePrivacyCallbackDoes(.private, for: world.chat)
        XCTAssertEqual(groups.callsInsideAWrite, [])
        let closed = expectation(description: "the dossier took the key away")
        pollUntil({ self.view(in: world.dossier, "air.group.dossier.inviteOnly") != nil }) {
            closed.fulfill()
        }
        wait(for: [closed], timeout: 5)
        XCTAssertNil(view(in: world.dossier, "air.group.dossier.key"))
        XCTAssertEqual(groups.callsInsideAWrite, [])
    }

    /// The questions of the dossier come up from below with their verb and Cancel, not over its title. Inbox #51: iOS 27
    /// shows the iOS 26 design whatever the app asks, and an action sheet is a popover there, by its source: anchored to
    /// the whole screen, the question of Clear history stood squeezed in the bar, its red verb cut in half. Anchored to
    /// its row then (TF 143033), it stood as a narrow see-through popover over the rows, its title wrapped and no Cancel.
    /// On a phone a question has no source now, and only an iPad points it at its row (AirConfirm.place). The dossier is
    /// shown as the app shows it, scrolled to its end as the tester had it.
    func testTheQuestionsOfTheDossierComeFromBelowWithTheirCancel() throws {
        let world = try dossierWorld(privacy: .public, role: .user, groups: SystemLineGroups())
        let navigation = UINavigationController(rootViewController: UIViewController())
        ThemeChrome.apply(to: navigation, theme: ThemeAppearance.resolvedTheme())
        navigation.pushViewController(world.dossier, animated: false)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = navigation
        window.isHidden = false
        defer {
            navigation.presentedViewController?.dismiss(animated: false, completion: nil)
            window.isHidden = true
        }
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        let scroll = world.dossier.scroll
        let end = scroll.contentSize.height - scroll.bounds.height + scroll.adjustedContentInset.bottom
        scroll.setContentOffset(CGPoint(x: 0, y: max(-scroll.adjustedContentInset.top, end)), animated: false)
        window.layoutIfNeeded()

        for identifier in ["air.group.dossier.system", "air.group.dossier.clear", "air.group.dossier.leave"] {
            let control = try XCTUnwrap(view(in: world.dossier, identifier) as? UIControl, identifier)
            control.sendActions(for: .touchUpInside)
            let sheet = try XCTUnwrap(presentation(of: navigation) as? UIAlertController, "\(identifier) asked nothing")
            XCTAssertEqual(sheet.preferredStyle, .actionSheet, identifier)
            // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 1): Leave asks whether the history stays, two red verbs.
            let red = identifier == "air.group.dossier.leave" ? 2 : 1
            XCTAssertEqual(sheet.actions.filter { $0.style == .destructive }.count, red, "\(identifier): its red verbs")
            XCTAssertEqual(sheet.actions.filter { $0.style == .cancel }.map { $0.title }, [String(localized: "alert_cancel")],
                           "\(identifier): and Cancel")
            XCTAssertNil(sheet.popoverPresentationController?.sourceView, "\(identifier): a popover at its row on a phone")
            XCTAssertNil(sheet.popoverPresentationController?.barButtonItem, identifier)
            let frame = sheet.view.convert(sheet.view.bounds, to: window)
            XCTAssertGreaterThanOrEqual(frame.minY, navigation.navigationBar.frame.maxY - 0.5, "\(identifier): over the title")
            let gone = expectation(description: "\(identifier): the question went away")
            sheet.dismiss(animated: false) {
                gone.fulfill()
            }
            wait(for: [gone], timeout: 5)
        }
    }

    func testNameIsOneLineAndFitsInFortyEightBytes() {
        XCTAssertEqual(AirGroupName.clean("  Book\nclub \r\n2026 "), "Book club 2026")
        XCTAssertNil(AirGroupName.overflow(String(repeating: "a", count: 48)))
        XCTAssertEqual(AirGroupName.overflow(String(repeating: "a", count: 50)), 2)
        // Cyrillic takes two bytes a letter: 25 letters are 50 bytes.
        XCTAssertEqual(AirGroupName.overflow(String(repeating: "ж", count: 25)), 2)
        XCTAssertNil(AirGroupName.overflow(String(repeating: "ж", count: 24)))
        XCTAssertNil(AirGroupName.overflow("  " + String(repeating: "a", count: 48) + "  "), "trimmed before it is counted")
    }

    // MARK: - The search among the members

    /// From 20 members on the dossier offers a search by name, and the members are every member the group has (inbox
    /// #55): counted by the ones toxcore listed, the field went away at 20 members, 19 online, when one went offline.
    /// Once offered it stays while the screen is open, with a member who leaves; a dossier opened then has none.
    func testTheSearchAmongTheMembersStaysWhenOneGoesOfflineAndWhileTheScreenIsOpen() throws {
        let groups = OCTSubmanagerGroupsMock()
        // Open by invitation, whose header says the total (docs/MEMBERS.md, #105).
        let world = try dossierWorld(privacy: .private, role: .user, groups: groups)
        for number in 1...19 {
            try addMember(number, to: world)
        }
        groups.onlinePeers[DossierWorld.groupNumber] = Set((1...19).map { Int32($0) })
        world.dossier.loadViewIfNeeded()
        world.members.loadViewIfNeeded()
        let search = try XCTUnwrap(view(in: world.members, "air.group.dossier.search"))
        let counts = try XCTUnwrap(view(in: world.dossier, "air.group.dossier.counts") as? UILabel)
        XCTAssertFalse(search.isHidden)
        XCTAssertEqual(counts.text, "20 members, 19 online")

        // Member 19 goes offline: toxcore lists them no more, this device keeps them.
        try unlistMember(19, in: world)
        groups.onlinePeers[DossierWorld.groupNumber]?.remove(19)
        postPeersUpdated(world)
        XCTAssertFalse(search.isHidden, "the search went away with a member who went offline")
        XCTAssertEqual(counts.text, "20 members, 18 online")

        // Member 18 leaves: 19 members, and the open dossier keeps its search.
        try unlistMember(18, in: world, leaving: true)
        groups.onlinePeers[DossierWorld.groupNumber]?.remove(18)
        postPeersUpdated(world)
        XCTAssertFalse(search.isHidden)
        XCTAssertEqual(counts.text, "19 members, 17 online")

        let opened = dossier(of: world, groups: groups, membersOnly: true)
        opened.loadViewIfNeeded()
        XCTAssertEqual(view(in: opened, "air.group.dossier.search")?.isHidden, true, "19 members have no search")
    }

    /// Inbox #105 (docs/MEMBERS.md): a public group says how many are online and no total, which nobody knows there,
    /// and heads its list with the members this device has seen; one not seen for 30 days stands apart, at the end.
    func testAPublicGroupsDossierSaysWhoIsOnlineAndSetsApartWhoWasNotSeenFor30Days() throws {
        let groups = OCTSubmanagerGroupsMock()
        let world = try dossierWorld(privacy: .public, role: .user, groups: groups)
        for number in 1...4 {
            try addMember(number, seenDaysAgo: number == 4 ? 45 : 0, to: world)
        }
        groups.onlinePeers[DossierWorld.groupNumber] = [1, 2]
        try unlistMember(3, in: world)
        try unlistMember(4, in: world)
        world.dossier.loadViewIfNeeded()
        XCTAssertEqual((view(in: world.dossier, "air.group.dossier.counts") as? UILabel)?.text, "2 online")
        // Laid out at the size of a phone, so the rows have their places.
        world.members.loadViewIfNeeded()
        world.members.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        world.members.view.layoutIfNeeded()
        XCTAssertEqual((view(in: world.members, "air.group.dossier.membersHeading") as? UILabel)?.text,
                       "Members this device has seen: 5")
        let old = try XCTUnwrap(view(in: world.members, "air.group.dossier.membersOld") as? UILabel)
        XCTAssertFalse(old.isHidden)
        XCTAssertEqual(old.text, String(localized: "air_group_members_old"))
        let rows = memberRowsByName(world.members)
        let apart = try XCTUnwrap(rows[memberName(4)], "the member not seen for 45 days is listed")
        let recent = try XCTUnwrap(rows[memberName(3)])
        XCTAssertGreaterThan(screenTop(apart, of: world.members), screenTop(old, of: world.members),
                             "under the heading of the members not seen for a long time")
        XCTAssertLessThan(screenTop(recent, of: world.members), screenTop(old, of: world.members),
                          "a member seen today stands with the others")
    }

    /// KHANDAQ (redesign v2, C06 `members`; a tester of TestFlight 1.4.43, 19.12.2026, and inbox #184): the dossier lists
    /// no member: its row Members says how many there are and opens their screen, under the bar's Members and the line of
    /// the counts, with Invite and Group settings in the bar, the search and every member; a member's row there opens the
    /// actions on them as it did in the dossier.
    func testTheDossiersRowMembersOpensTheMembersOnAScreenOfTheirOwn() throws {
        let groups = OCTSubmanagerGroupsMock()
        let world = try dossierWorld(privacy: .private, role: .founder, groups: groups)
        for number in 1...30 {
            try addMember(number, to: world)
        }
        groups.onlinePeers[DossierWorld.groupNumber] = Set((1...12).map { Int32($0) })
        let host = try KeyWindowHost(world.dossier)
        defer {
            host.close()
        }
        world.dossier.view.layoutIfNeeded()
        XCTAssertTrue(memberRowsByName(world.dossier).isEmpty, "the dossier still lists the members")
        XCTAssertNil(view(in: world.dossier, "air.group.dossier.search"), "the dossier still searches the members")
        let row = try XCTUnwrap(view(in: world.dossier, "air.group.dossier.members") as? AirSettingRow)
        XCTAssertEqual(row.titleLabel.text, String(localized: "air_group_members"))
        XCTAssertEqual(row.valueLabel.text, "31")
        XCTAssertNotNil(view(in: world.dossier, "air.group.dossier.files"), "Attachments left the dossier")

        row.sendActions(for: .touchUpInside)
        spin(1)
        let navigation = try XCTUnwrap(world.dossier.navigationController)
        let members = try XCTUnwrap(navigation.topViewController as? AirGroupDossierController, "Members did not open")
        XCTAssertTrue(members.membersOnly)
        XCTAssertEqual(members.view.accessibilityIdentifier, "air.group.members")
        let title = try XCTUnwrap(members.navigationItem.titleView as? ChatGalleryTitleView)
        XCTAssertEqual(title.title.text, String(localized: "air_group_members"))
        XCTAssertEqual(title.subtitle.text, "31 members, 12 online")
        XCTAssertTrue(title.isAccessibilityElement, "VoiceOver does not hear the title with its counts")
        XCTAssertEqual(title.accessibilityLabel, String(localized: "air_group_members") + ", 31 members, 12 online")
        XCTAssertTrue(title.accessibilityTraits & UIAccessibilityTraitHeader != 0)
        XCTAssertEqual(members.navigationItem.rightBarButtonItems?.map { $0.accessibilityIdentifier ?? "" },
                       ["air.group.members.settings", "air.group.members.invite"])
        XCTAssertNotNil(view(in: members, "air.group.dossier.search"))
        XCTAssertEqual(memberRowsByName(members).count, 31, "a member is missing from their screen")
        XCTAssertNil(view(in: members, "air.group.dossier.files"), "the members' screen shows the dossier's sections")
        XCTAssertNil(view(in: members, "air.group.dossier.leave"))

        // A member's row opens the actions on them, as in the dossier before.
        let first = try XCTUnwrap(memberRowsByName(members)[memberName(1)])
        first.sendActions(for: .touchUpInside)
        runMainQueue()
        let sheet = try XCTUnwrap(members.presentedViewController as? UIAlertController, "the row opened no sheet")
        XCTAssertTrue(sheet.actions.contains { $0.title == String(localized: "air_group_write_privately") })
        sheet.dismiss(animated: false, completion: nil)
    }

    /// KHANDAQ (inbox #184, 21.12.2026; design/DESIGN.md, "The dossier"): one plate right under Your role holds
    /// Attachments, Group settings and Members, in that order, each with its glyph, before the key, Notifications and the
    /// history (Attachments and the settings stood under all three); the history keeps its service messages and Clear
    /// history. The rows only the founder or a moderator sees keep their places and their order: the photo's under the
    /// head, the founder's Open to anyone with the group key with who can join. A group left with its history has its
    /// Attachments and its members on that plate, with no settings.
    func testTheDossierPutsAttachmentsAndTheGroupSettingsAboveTheMembers() throws {
        let groups = SystemLineGroups()
        let world = try dossierWorld(privacy: .private, role: .founder, groups: groups)
        let host = try KeyWindowHost(world.dossier)
        defer {
            host.close()
        }
        world.dossier.view.layoutIfNeeded()
        let order = ["air.group.dossier.photo.choose", "air.group.dossier.role", "air.group.dossier.files",
                     "air.group.dossier.settings", "air.group.dossier.members", "air.group.dossier.openByKey",
                     "air.group.dossier.notify", "air.group.dossier.system", "air.group.dossier.clear",
                     "air.group.dossier.leave"]
        let tops = try order.map { identifier -> CGFloat in
            screenTop(try XCTUnwrap(view(in: world.dossier, identifier), "no \(identifier)"), of: world.dossier)
        }
        for index in order.indices.dropFirst() {
            XCTAssertGreaterThan(tops[index], tops[index - 1], "\(order[index]) is not under \(order[index - 1])")
        }
        let plate = try ["air.group.dossier.files", "air.group.dossier.settings", "air.group.dossier.members"].map {
            try XCTUnwrap(view(in: world.dossier, $0) as? AirSettingRow, $0)
        }
        XCTAssertEqual(plate.map { $0.superview }.compactMap { $0 }.count, 3)
        XCTAssertTrue(plate.allSatisfy { $0.superview === plate[0].superview }, "the three rows stand on more than one plate")
        XCTAssertTrue(plate.allSatisfy { $0.iconView?.image != nil }, "a row of the plate has no glyph")
        let clear = try XCTUnwrap(view(in: world.dossier, "air.group.dossier.clear"))
        XCTAssertFalse(plate[0].superview === clear.superview, "Attachments stayed in the history")

        // A group left with its history: its Attachments, its members, then Delete.
        try groups.leaveGroupKeepingHistory(in: world.chat)
        world.dossier.viewWillAppear(false)
        world.dossier.view.layoutIfNeeded()
        let leftOrder = ["air.group.dossier.files", "air.group.dossier.members", "air.group.dossier.delete"]
        let leftTops = try leftOrder.map { identifier -> CGFloat in
            screenTop(try XCTUnwrap(view(in: world.dossier, identifier), "no \(identifier) in a group we left"),
                      of: world.dossier)
        }
        for index in leftOrder.indices.dropFirst() {
            XCTAssertGreaterThan(leftTops[index], leftTops[index - 1],
                                 "a group we left: \(leftOrder[index]) is not under \(leftOrder[index - 1])")
        }
        XCTAssertNil(view(in: world.dossier, "air.group.dossier.settings"), "the settings of a group we left")
        XCTAssertTrue(view(in: world.dossier, "air.group.dossier.files")?.superview
                          === view(in: world.dossier, "air.group.dossier.members")?.superview,
                      "a group we left: Attachments and the members on two plates")
    }

    // MARK: - The list of the members while you search

    /// Inbox #52: you search the members with the keyboard open and scroll down the list; a member comes online and
    /// another goes offline, a third joins above the rows on the screen, the group's connection is told again. The rows
    /// stay the same rows, the search field keeps the keyboard, and the rows on the screen stay where they were: the
    /// list was made again on every update, and the screen went back up to the field.
    func testAnUpdateOfTheMembersKeepsTheListWhereYouScrolledIt() throws {
        let groups = OCTSubmanagerGroupsMock()
        let world = try dossierWorld(privacy: .public, role: .user, groups: groups)
        for number in 1...30 {
            try addMember(number, to: world)
        }
        var online = Set((1...30).filter { $0 % 2 == 0 }.map { Int32($0) })
        groups.onlinePeers[DossierWorld.groupNumber] = online
        let host = try KeyWindowHost(world.members)
        defer {
            host.close()
        }
        let dossier = world.members
        let field = try XCTUnwrap(view(in: dossier, "air.group.dossier.search") as? AirSearchField)
        scrollDownTheList(of: dossier, searchingWith: field, in: host.window)

        let before = memberRowsByName(dossier)
        let watched = try XCTUnwrap(before.values
            .filter { onScreen($0, of: dossier) && ![memberName(1), memberName(30)].contains($0.member.name) }
            .min { screenTop($0, of: dossier) < screenTop($1, of: dossier) }, "no row on the screen")
        let top = screenTop(watched, of: dossier)

        online.insert(1)
        online.remove(30)
        groups.onlinePeers[DossierWorld.groupNumber] = online
        postPeersUpdated(world)
        spin(1)
        XCTAssertEqual(screenTop(watched, of: dossier), top, accuracy: 0.5, "a change of presence moved the rows on the screen")

        try addMember(31, name: "Aaron", to: world)
        online.insert(31)
        groups.onlinePeers[DossierWorld.groupNumber] = online
        postPeersUpdated(world)
        spin(1)
        XCTAssertEqual(screenTop(watched, of: dossier), top, accuracy: 0.5, "a member who joined moved the rows on the screen")

        let chatKey: String = world.chat.uniqueIdentifier
        NotificationCenter.default.post(name: .octGroupConnectionStatusChange, object: nil,
                                        userInfo: [kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey: chatKey])
        spin(0.5)
        XCTAssertEqual(screenTop(watched, of: dossier), top, accuracy: 0.5)

        let after = memberRowsByName(dossier)
        XCTAssertEqual(after.count, before.count + 1)
        for (name, row) in before {
            XCTAssertTrue(after[name] === row, "the row of \(name) was made again")
        }
        XCTAssertEqual(after[memberName(1)]?.member.isOnline, true)
        XCTAssertEqual(after[memberName(30)]?.member.isOnline, false)
        XCTAssertTrue(field.textField.isFirstResponder, "the search field lost the keyboard")
        XCTAssertFalse(onScreen(field, of: dossier), "the screen went back up to the search field")
    }

    /// Inbox #52: UIKit tells of the same keyboard again while you have scrolled the list away from the search field;
    /// the screen stays where you scrolled it. A keyboard that grows over the field still brings the field out.
    func testTheSameKeyboardToldAgainLeavesTheListWhereYouScrolledIt() throws {
        let groups = OCTSubmanagerGroupsMock()
        let world = try dossierWorld(privacy: .public, role: .user, groups: groups)
        for number in 1...30 {
            try addMember(number, to: world)
        }
        let host = try KeyWindowHost(world.members)
        defer {
            host.close()
        }
        let dossier = world.members
        let field = try XCTUnwrap(view(in: dossier, "air.group.dossier.search") as? AirSearchField)
        scrollDownTheList(of: dossier, searchingWith: field, in: host.window)
        let offset = dossier.scroll.contentOffset.y

        postKeyboard(height: KeyWindowHost.keyboardHeight, in: host.window)
        spin(1)
        XCTAssertEqual(dossier.scroll.contentOffset.y, offset, accuracy: 0.5, "the same keyboard took the screen back to the field")

        postKeyboard(height: KeyWindowHost.keyboardHeight + 60, in: host.window)
        spin(1)
        XCTAssertTrue(onScreen(field, of: dossier), "a keyboard that grew left the field under it")
    }

    // MARK: - Field and transcript

    func testCounterShowsTheLastTenthOfAGroupMessage() {
        XCTAssertNil(AirGroupComposeLimit.remaining(forBytes: 0))
        XCTAssertNil(AirGroupComposeLimit.remaining(forBytes: 1234))
        XCTAssertEqual(AirGroupComposeLimit.remaining(forBytes: 1235), 137)
        XCTAssertEqual(AirGroupComposeLimit.remaining(forBytes: 1372), 0)
        XCTAssertEqual(AirGroupComposeLimit.remaining(forBytes: 1400), -28, "over the limit: toxcore would refuse it")
    }

    func testAuthorsAreNamedWithTheRoleOfTheOnesInCharge() {
        // KHANDAQ (names, docs/NAMES.md §6.2): a name with a role after it is isolated; one alone is not.
        XCTAssertEqual(AirGroupTranscript.authorLabel(name: "Amina", role: .moderator), "\u{2068}Amina\u{2069}, moderator")
        XCTAssertEqual(AirGroupTranscript.authorLabel(name: "Imam Khalid", role: .founder), "\u{2068}Imam Khalid\u{2069}, founder")
        XCTAssertEqual(AirGroupTranscript.authorLabel(name: "Bilal", role: .user), "Bilal")
        XCTAssertEqual(AirGroupTranscript.authorLabel(name: "Ibrahim", role: .observer), "Ibrahim")
        XCTAssertEqual(AirGroupTranscript.authorLabel(name: "Omar", role: nil), "Omar")
        use("ar")
        XCTAssertEqual(AirGroupTranscript.authorLabel(name: "أمينة", role: .moderator), "\u{2068}أمينة\u{2069}، مشرف")
    }

    /// KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 1): your key in the block names you only with a
    /// handle of yours, the handle of your name alone or with "_" and the first 4 or 8 hex of your key, in any case;
    /// another key, or an entry without one while your key is known, names nobody. Without your key the handle of an
    /// entry decides, as before.
    func testMentionOfYouGoesByKeyAndByNameOnlyWithoutOne() {
        let selfKey = String(repeating: "5E", count: 32)
        let other = String(repeating: "A1", count: 32)
        XCTAssertTrue(AirGroupTranscript.mentionsMe([mention(selfKey.lowercased(), "Samir_Valiev")], selfKey: selfKey, selfName: "Samir Valiev"))
        XCTAssertTrue(AirGroupTranscript.mentionsMe([mention(selfKey, "samir_valiev_5E5E")], selfKey: selfKey, selfName: "Samir Valiev"),
                      "the handle of your name with the suffix of your key, in another case")
        XCTAssertFalse(AirGroupTranscript.mentionsMe([mention(selfKey, "Samir")], selfKey: selfKey, selfName: "Samir Valiev"),
                       "your key with a handle not yours")
        XCTAssertFalse(AirGroupTranscript.mentionsMe([mention(other, "Samir")], selfKey: selfKey, selfName: "Samir Valiev"),
                       "another Samir in the group is not you")
        XCTAssertFalse(AirGroupTranscript.mentionsMe([mention(other, "Lina"), mention("", "samir_valiev")], selfKey: selfKey,
                                                     selfName: "Samir Valiev"),
                       "an entry without a key, your key known")
        XCTAssertTrue(AirGroupTranscript.mentionsMe([mention("", "Samir Valiev")], selfKey: nil, selfName: "Samir Valiev"))
        XCTAssertTrue(AirGroupTranscript.mentionsMe([mention(other, "Самир")], selfKey: nil, selfName: "Самир Валиев"),
                      "without your key the handle decides")
        XCTAssertFalse(AirGroupTranscript.mentionsMe([], selfKey: selfKey, selfName: "Samir"))
        XCTAssertFalse(AirGroupTranscript.mentionsMe([mention("", "Samir")], selfKey: nil, selfName: nil))
    }

    func testOwnMessageWaitsLeavesAndIsConfirmed() {
        XCTAssertEqual(AirGroupTranscript.status(pending: true, confirmations: 2), .transit)
        XCTAssertEqual(AirGroupTranscript.status(pending: false, confirmations: 0), .sent)
        XCTAssertEqual(AirGroupTranscript.status(pending: false, confirmations: 1), .delivered)
    }

    /// KHANDAQ (0.2.58): the name over an entry opens the member who wrote it. Amina wrote with number 5,
    /// left, and toxcore gave 5 to Bilal, who came next: her entry is hers by the key it kept, never Bilal's
    /// by the number, and with Amina gone it is nobody's.
    func testTheAuthorOfAnEntryIsTheMemberWithTheKeyItKept() {
        let aminaKey = String(repeating: "A1", count: 32)
        let bilalKey = String(repeating: "B2", count: 32)
        let bilal = member(5, "Bilal", .user, key: bilalKey)
        let amina = member(9, "Amina", .moderator, key: aminaKey)

        XCTAssertEqual(AirGroupTranscript.author(key: aminaKey, peerId: 5, name: "Amina", among: [bilal, amina]), amina,
                       "she came back with another number")
        XCTAssertEqual(AirGroupTranscript.author(key: aminaKey.lowercased(), peerId: 5, name: nil, among: [bilal, amina]), amina,
                       "a file keeps its author's key in lower case")
        XCTAssertNil(AirGroupTranscript.author(key: aminaKey, peerId: 5, name: "Amina", among: [bilal]),
                     "Bilal has her number now, not her entry")
        XCTAssertNil(AirGroupTranscript.author(key: aminaKey, peerId: 5, name: "Amina", among: [member(5, "Amina", .user)]),
                     "a member whose key is not known yet is nobody's author")
        XCTAssertNil(AirGroupTranscript.author(key: aminaKey, peerId: 9, name: "Amina", among: []))
    }

    /// KHANDAQ (0.2.63): the role over an entry is its author's. QA-Live of 0.2.63: the founder came back with
    /// the old peer number of a member, and that member's entry was labeled "founder".
    func testTheRoleOverAnEntryIsItsAuthorsNotThatOfItsOldNumber() {
        let memberKey = String(repeating: "C3", count: 32)
        let founderKey = String(repeating: "D4", count: 32)
        let founder = member(2, "Droid", .founder, key: founderKey)
        let windows = member(7, "QA A", .user, key: memberKey)

        XCTAssertNil(AirGroupTranscript.authorRole(key: memberKey, peerId: 2, name: "QA A", among: [founder]),
                     "the founder has the member's old number now, not the member's entry")
        XCTAssertEqual(AirGroupTranscript.authorLabel(name: "QA A",
                                                      role: AirGroupTranscript.authorRole(key: memberKey, peerId: 2, name: "QA A",
                                                                                          among: [founder])),
                       "QA A")
        XCTAssertEqual(AirGroupTranscript.authorRole(key: memberKey, peerId: 2, name: "QA A", among: [founder, windows]), .user,
                       "the member came back with another number")
        XCTAssertEqual(AirGroupTranscript.authorRole(key: founderKey.lowercased(), peerId: 7, name: nil, among: [founder, windows]),
                       .founder, "the founder's own entry, with a number someone else has now")
        XCTAssertNil(AirGroupTranscript.authorRole(key: "", peerId: 2, name: "QA A", among: [founder]),
                     "an entry without a key whose number went to someone else")
        XCTAssertEqual(AirGroupTranscript.authorRole(key: "", peerId: 2, name: "Droid", among: [founder]), .founder,
                       "an older entry without a key, while its number still has its author")
        XCTAssertNil(AirGroupTranscript.authorRole(key: "", peerId: 0, name: "Droid", among: [member(0, "Droid", .founder)]))
    }

    /// An older entry kept no key: its author is the member with its number, while that member has the name
    /// the entry kept; an entry without a number names nobody.
    func testAnEntryWithoutAKeyGoesByItsNumberWhileTheNameItKeptAgrees() {
        let bilal = member(5, "Bilal", .user, key: String(repeating: "B2", count: 32))
        let far = member(UInt32.max - 1, "Omar", .user)

        XCTAssertEqual(AirGroupTranscript.author(key: "", peerId: 5, name: nil, among: [bilal]), bilal, "the entry kept no name")
        XCTAssertEqual(AirGroupTranscript.author(key: "  ", peerId: 5, name: " Bilal ", among: [bilal]), bilal)
        XCTAssertNil(AirGroupTranscript.author(key: "", peerId: 5, name: "Amina", among: [bilal]), "number 5 went to someone else")
        XCTAssertNil(AirGroupTranscript.author(key: "", peerId: 6, name: nil, among: [bilal]), "the author is not in the group now")
        XCTAssertNil(AirGroupTranscript.author(key: "", peerId: 0, name: "Bilal", among: [member(0, "Bilal", .user)]),
                     "toxcore numbers only the entries of others")
        XCTAssertEqual(AirGroupTranscript.author(key: "", peerId: Int32(bitPattern: UInt32.max - 1), name: "Omar", among: [bilal, far]), far,
                       "a number past Int32.max is stored by its bits")
    }

    /// The key and the name an entry kept of its author: a text from the group's history keeps them on its
    /// text, a file on its file, a live text the key on the entry; our own entries keep the key of nobody.
    func testAnEntryKeepsTheKeyAndTheNameOfItsAuthorWhereItCame() throws {
        let key = String(repeating: "C3", count: 32)

        let live = try groupEntry(peerId: 5)
        live.groupPrivatePeerPubkey = key.lowercased()
        let liveText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        liveText.groupPeerName = "Amina"
        live.messageText = liveText
        XCTAssertEqual(AirGroupTranscript.authorKey(of: live), key.lowercased())
        XCTAssertEqual(AirGroupTranscript.authorName(of: live), "Amina")

        let synced = try groupEntry(peerId: 5)
        let syncedText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        syncedText.groupSenderPubkey = key
        synced.messageText = syncedText
        XCTAssertEqual(AirGroupTranscript.authorKey(of: synced), key)
        XCTAssertNil(AirGroupTranscript.authorName(of: synced), "it kept no name")

        let file = try groupEntry(peerId: 5)
        let messageFile = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        messageFile.groupSenderPubkey = key.lowercased()
        messageFile.groupPeerName = "Bilal"
        file.messageFile = messageFile
        XCTAssertEqual(AirGroupTranscript.authorKey(of: file), key.lowercased())
        XCTAssertEqual(AirGroupTranscript.authorName(of: file), "Bilal")

        let ours = try groupEntry(peerId: 0)
        ours.groupPrivateMessage = true
        ours.groupPrivatePeerPubkey = key
        XCTAssertEqual(AirGroupTranscript.authorKey(of: ours), "", "the key of the member it went to")
    }

    /// KHANDAQ (0.2.63): a member is one tone wherever their entry came from, the tone of their tile. QA-Live of
    /// 0.2.63: the live texts of QA Mac went by the name and the text the history brought of them by the key, two
    /// tones for one member. The runs go by the key too, and an entry of the history keeps a run of its own.
    func testAMemberIsOneToneWhereverTheirEntryCameFrom() throws {
        let key = String(repeating: "5E", count: 32)
        let tile = member(3, "QA Mac", .user, key: key)

        let live = try groupEntry(peerId: 3)
        live.groupPrivatePeerPubkey = key.lowercased()
        let liveText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        liveText.groupPeerName = "QA Mac"
        live.messageText = liveText

        let relayed = try groupEntry(peerId: 0)
        relayed.groupHistorySync = true
        let relayedText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        relayedText.groupSenderPubkey = key
        relayedText.groupPeerName = "QA Mac"
        relayed.messageText = relayedText

        let file = try groupEntry(peerId: 3)
        let liveFile = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        liveFile.groupSenderPubkey = key.lowercased()
        file.messageFile = liveFile

        let tone = AirTone.index(for: tile.toneKey)
        for (entry, what) in [(live, "a live text"), (relayed, "a text of the history"), (file, "a live file")] {
            XCTAssertEqual(AirGroupTranscript.toneKey(of: entry, name: "QA Mac"), key, what)
            XCTAssertEqual(AirTone.index(for: AirGroupTranscript.toneKey(of: entry, name: "QA Mac")), tone,
                           "\(what) is not in the tone of the member's tile")
        }

        let keyless = try groupEntry(peerId: 3)
        XCTAssertEqual(AirGroupTranscript.toneKey(of: keyless, name: "Omar"), "Omar", "an entry that kept no key")

        // The runs: by the key, so two members of one name are two runs; the history apart, and its unattributed
        // entries apart again.
        XCTAssertEqual(AirGroupTranscript.runAuthor(of: live, attributed: true, name: "QA Mac"), key)
        XCTAssertEqual(AirGroupTranscript.runAuthor(of: file, attributed: true, name: "QA Mac"), key)
        let namesake = try groupEntry(peerId: 4)
        namesake.groupPrivatePeerPubkey = String(repeating: "A7", count: 32).lowercased()
        XCTAssertNotEqual(AirGroupTranscript.runAuthor(of: namesake, attributed: true, name: "QA Mac"),
                          AirGroupTranscript.runAuthor(of: live, attributed: true, name: "QA Mac"),
                          "two members of one name made one run")
        let fromHistory = AirGroupTranscript.runAuthor(of: relayed, attributed: true, name: "QA Mac")
        let unattributed = AirGroupTranscript.runAuthor(of: relayed, attributed: false, name: "QA Mac")
        XCTAssertNotEqual(fromHistory, key, "an entry of the history joined the live run")
        XCTAssertNotEqual(unattributed, fromHistory, "an unattributed entry joined an attributed run")
        XCTAssertNotEqual(unattributed, key)
        XCTAssertEqual(AirGroupTranscript.runAuthor(of: keyless, attributed: true, name: "Omar"), "Omar")
    }

    /// KHANDAQ (0.2.63): the rows are drawn again when what their labels take from the members changes, and only
    /// then. QA-Live of 0.2.63: a chat opened before the group connected kept the founder's entries without
    /// "founder" once the members came.
    func testTheLabelsAreDrawnAgainWhenWhoHasWhichRoleChanges() {
        let founderKey = String(repeating: "D4", count: 32)
        let founder = member(1, "QA Droid B", .founder, online: true, lastSeen: 10, key: founderKey)
        let mac = member(2, "QA Mac", .user, key: String(repeating: "5E", count: 32))
        let facts = AirGroupTranscript.authorFacts(of: [founder, mac])

        XCTAssertNotEqual(AirGroupTranscript.authorFacts(of: []), facts, "the members the group got once it connected")
        XCTAssertEqual(AirGroupTranscript.authorFacts(of: [mac, founder]), facts, "the same members in another order")
        XCTAssertEqual(AirGroupTranscript.authorFacts(of: [member(1, "QA Droid B", .founder, online: false, lastSeen: 99,
                                                                  key: founderKey.lowercased()), mac]),
                       facts, "who is online and when they were seen is not over the entries")
        XCTAssertNotEqual(AirGroupTranscript.authorFacts(of: [member(1, "QA Droid B", .moderator, key: founderKey), mac]),
                          facts, "a role changed")
        XCTAssertNotEqual(AirGroupTranscript.authorFacts(of: [member(1, "Droid", .founder, key: founderKey), mac]),
                          facts, "a name changed")
        XCTAssertNotEqual(AirGroupTranscript.authorFacts(of: [member(3, "QA Droid B", .founder, key: founderKey), mac]),
                          facts, "a peer number went to another member")

        // The label names no role but these two: a member without one comes and goes unseen over the entries.
        XCTAssertEqual(AirGroupTranscript.authorFacts(of: [founder]), facts, "a member without a role left")
        XCTAssertEqual(AirGroupTranscript.authorFacts(of: [founder, mac, member(4, "Guest", .observer, key: "AB")]), facts,
                       "an observer came")
        XCTAssertNotEqual(AirGroupTranscript.authorFacts(of: [founder, member(2, "QA Mac", .moderator,
                                                                              key: String(repeating: "5E", count: 32))]),
                          facts, "a member became a moderator")
    }

    /// KHANDAQ (0.2.63): the rows drawn again keep the messages you picked for Delete or Copy picked. reloadRows
    /// alone takes the selection off every row it reloads (rows 1 and 3 picked, none after it).
    func testTheRowsDrawnAgainKeepWhatYouPicked() {
        let rows = PlainRows(count: 30)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        let table = UITableView(frame: window.bounds, style: .plain)
        table.register(UITableViewCell.self, forCellReuseIdentifier: PlainRows.identifier)
        table.dataSource = rows
        table.allowsMultipleSelectionDuringEditing = true
        window.addSubview(table)
        window.isHidden = false
        table.reloadData()
        table.layoutIfNeeded()
        table.setEditing(true, animated: false)
        let picked = [IndexPath(row: 1, section: 0), IndexPath(row: 3, section: 0)]
        picked.forEach { table.selectRow(at: $0, animated: false, scrollPosition: .none) }
        let offscreen = IndexPath(row: 29, section: 0)
        table.selectRow(at: offscreen, animated: false, scrollPosition: .none)
        table.scrollToRow(at: IndexPath(row: 0, section: 0), at: .top, animated: false)
        table.layoutIfNeeded()
        XCTAssertFalse(table.indexPathsForVisibleRows?.contains(offscreen) ?? true, "row 29 is off the screen")

        table.reloadVisibleRowsKeepingSelection()
        table.layoutIfNeeded()

        XCTAssertEqual(Set(table.indexPathsForSelectedRows ?? []), Set(picked + [offscreen]))
        for indexPath in picked {
            XCTAssertTrue(table.cellForRow(at: indexPath)?.isSelected ?? false, "row \(indexPath.row) is drawn picked")
        }
        window.isHidden = true
    }

    // MARK: - Joining by key, the group settings

    func testJoinKeyFieldSaysWhatItHolds() {
        let key = "5D0A7C3E9B1F4A6C8E2D0B5F7A9C1E3D5B7F9A1C3E5D7B9F1A3C5E7D9B1F3A5C"
        let stranger: (String) -> Bool = { _ in false }

        XCTAssertEqual(AirGroupKeyVerdict.of("", isMember: stranger), .empty)
        XCTAssertEqual(AirGroupKeyVerdict.of(" \n ", isMember: stranger), .empty)
        XCTAssertEqual(AirGroupKeyVerdict.of(String(key.prefix(40)), isMember: stranger), .partial(40))
        // In lines as the dossier shows it, in lower case, from a link, or typed full width: the same key.
        XCTAssertEqual(AirGroupKeyVerdict.of(AirKeyFormat.lines(key).lowercased(), isMember: stranger), .ok(key))
        XCTAssertEqual(AirGroupKeyVerdict.of("khandaq://group/" + key, isMember: stranger), .ok(key))
        XCTAssertEqual(AirGroupKeyVerdict.of("KHANDAQ:GROUP:" + key, isMember: stranger), .ok(key))
        let fullWidth = key.applyingTransform(.fullwidthToHalfwidth, reverse: true) ?? key
        XCTAssertNotEqual(fullWidth, key)
        XCTAssertEqual(AirGroupKeyVerdict.of(fullWidth, isMember: stranger), .ok(key))
        // A person's ID is named as one; anything longer or not hex is not a key.
        XCTAssertEqual(AirGroupKeyVerdict.of(key + "0123456789AB", isMember: stranger), .personId)
        XCTAssertEqual(AirGroupKeyVerdict.of(key + "0", isMember: stranger), .notKey)
        XCTAssertEqual(AirGroupKeyVerdict.of("Hiking club", isMember: stranger), .notKey)
        XCTAssertEqual(AirGroupKeyVerdict.of(String(key.prefix(63)) + "\u{0663}", isMember: stranger), .notKey)
        // A group already on this device opens instead of a second join.
        XCTAssertEqual(AirGroupKeyVerdict.of(key, isMember: { $0 == key }), .member(key))

        XCTAssertEqual(AirGroupKeyVerdict.of(key, isMember: stranger).key, key)
        XCTAssertNil(AirGroupKeyVerdict.of(key, isMember: { _ in true }).key)
        XCTAssertNil(AirGroupKeyVerdict.partial(40).key)
        XCTAssertNil(AirGroupKeyVerdict.ok(key).note)
        XCTAssertNil(AirGroupKeyVerdict.empty.note)
        XCTAssertEqual(AirGroupKeyVerdict.partial(40).note, "40 of 64 characters")
        for verdict in [AirGroupKeyVerdict.personId, .notKey, .member(key)] {
            XCTAssertFalse(verdict.note?.isEmpty ?? true, "\(verdict) says nothing")
        }
    }

    /// KHANDAQ (task 46): a group's link of today pasted whole into the field reads as its key (docs/LINKS.md section 6):
    /// its web form with or without the name, its app form, the sentence it was shared in; a person's link says it is a
    /// person's; a damaged one is not a key. The links are build-g and build-g-name of tools/links.
    func testJoinKeyFieldReadsAGroupsLinkOfTodayAsItsKey() {
        let group = "C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604"
        let web = "https://khandaq.org/g#1." + group + ".0KHQtdC80YzRjw.D9A2F0"
        let stranger: (String) -> Bool = { _ in false }

        XCTAssertEqual(AirGroupKeyVerdict.of(web, isMember: stranger), .ok(group))
        XCTAssertEqual(AirGroupKeyVerdict.of("https://khandaq.org/g#1." + group + ".6ABFC3", isMember: stranger), .ok(group))
        XCTAssertEqual(AirGroupKeyVerdict.of("khandaq://g/1." + group + ".0KHQtdC80YzRjw.D9A2F0", isMember: stranger), .ok(group))
        XCTAssertEqual(AirGroupKeyVerdict.of("Join «Семья» on Khandaq: " + web + "\n", isMember: stranger), .ok(group))
        XCTAssertEqual(AirGroupKeyVerdict.of(web, isMember: { $0 == group }), .member(group))
        let person = "https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A.AE7226"
        XCTAssertEqual(AirGroupKeyVerdict.of(person, isMember: stranger), .personId)
        XCTAssertEqual(AirGroupKeyVerdict.of("https://khandaq.org/g#1." + group + ".6ABFC4", isMember: stranger), .notKey)
        XCTAssertEqual(AirGroupKeyVerdict.of("https://example.org/g#1." + group + ".6ABFC3", isMember: stranger), .notKey)
        // The legacy forms are read as they always were; the reader of links of today leaves them to that.
        XCTAssertNil(AirGroupKey.linked("khandaq:group:" + group))
        XCTAssertEqual(AirGroupKey.linked(web), group)
    }

    /// KHANDAQ (GRP-30): the texts the desktop read otherwise until it read the key field by the branches of
    /// `AirGroupKeyVerdict.of` (its 34 rows "desktop: ..." of airgroup_test theKeyFieldReadsATextAsBothPhonesDo, the
    /// same texts here and in Android's AirGroupKeyVerdictTest), each with its verdict here: a text with more than hex
    /// in it and no link of a group of today or of a person is not a key, nor is a key with an invisible character in
    /// it or before it, and only the two prefixes of a group's legacy link come off; a person's link is a person's
    /// wherever it stands, and one with a wrong check is not a key; full-width letters and digits are the ordinary
    /// ones and spaces of every kind come off.
    func testJoinKeyFieldGivesTheTextsTheDesktopReadOtherwiseTheirVerdicts() {
        // airgroup_test's key, and airmodel_test's ID with its check and with a wrong one.
        let key = "8F2A41C07D3B9E6152A4F0C8B7D3E9A1C2F4B6D8E0A1C3E5F7B9D1F3A5C7E9B1"
        let id = "56A1ADE4B65B86BCD51CC73E2CD4E542179F4795" + "9FE3E0E21B4B0ACDADE51855D34D34D37CB5"
        let wrongCheck = String(id.prefix(75)) + "6"
        let stranger: (String) -> Bool = { _ in false }
        // Hex as a Chinese or Japanese keyboard types it: U+FF10 for 0, U+FF21 (U+FF41 in lower case) for A.
        func fullWidth(_ hex: String, lower: Bool = false) -> String {
            var wide = String.UnicodeScalarView()
            for scalar in hex.unicodeScalars {
                let digit = scalar.value <= 0x39
                let first: UInt32 = digit ? 0xFF10 : (lower ? 0xFF41 : 0xFF21)
                wide.append(Unicode.Scalar(first + scalar.value - (digit ? 0x30 : 0x41))!)
            }
            return String(wide)
        }
        // `text` in groups of four characters with `between` between them.
        func groups(_ text: String, _ between: String) -> String {
            var parts: [String] = []
            var rest = Substring(text)
            while !rest.isEmpty {
                parts.append(String(rest.prefix(4)))
                rest = rest.dropFirst(4)
            }
            return parts.joined(separator: between)
        }
        // `text` in lines of four groups, a space between the groups and `lineBreak` between the lines.
        func lines(_ text: String, _ lineBreak: String) -> String {
            var parts: [String] = []
            var rest = Substring(text)
            while !rest.isEmpty {
                parts.append(groups(String(rest.prefix(16)), " "))
                rest = rest.dropFirst(16)
            }
            return parts.joined(separator: lineBreak)
        }
        func inserted(_ text: String, at offset: Int, _ character: String) -> String {
            return String(text.prefix(offset)) + character + String(text.dropFirst(offset))
        }
        // One statement a row: the type checker reads each alone.
        var rows: [(tag: String, text: String, verdict: AirGroupKeyVerdict)] = []
        func row(_ tag: String, _ text: String, _ verdict: AirGroupKeyVerdict) {
            rows.append((tag, text, verdict))
        }
        row("a key in a sentence", "the key: " + key + ", join us", .notKey)
        row("a key in groups in a sentence", "the key: " + groups(key, " ") + ", join us", .notKey)
        row("a key and a full stop", key + ".", .notKey)
        row("an ID in a sentence", "my ID: " + id, .notKey)
        row("an ID in groups in a sentence", "my ID: " + groups(id, " "), .notKey)
        row("a zero-width non-joiner in a key", inserted(key, at: 32, "\u{200C}"), .notKey)
        row("a zero-width joiner in a key", inserted(key, at: 32, "\u{200D}"), .notKey)
        row("a word joiner in a key", inserted(key, at: 32, "\u{2060}"), .notKey)
        row("a byte order mark in a key", inserted(key, at: 32, "\u{FEFF}"), .notKey)
        row("a soft hyphen in a key", inserted(key, at: 32, "\u{00AD}"), .notKey)
        row("a byte order mark before a key", inserted(key, at: 0, "\u{FEFF}"), .notKey)
        row("tox: and a key", "tox:" + key, .notKey)
        row("TOX:// and a key", "TOX://" + key, .notKey)
        row("khandaq: and a key", "khandaq:" + key, .notKey)
        row("KHANDAQ:// and a key", "KHANDAQ://" + key, .notKey)
        row("tox-id: and a key", "tox-id:" + key, .notKey)
        row("toxid: and a key", "toxid:" + key, .notKey)
        row("tox-id: and an ID", "tox-id:" + id, .notKey)
        row("toxid: and an ID", "toxid:" + id, .notKey)
        row("khandaq: and an ID", "khandaq:" + id, .notKey)
        row("tox: and an ID in a sentence", "my id tox:" + id + " thanks", .personId)
        row("TOX:// and an ID", "TOX://" + id, .personId)
        row("tox: and an ID of a wrong check", "tox:" + wrongCheck, .notKey)
        row("full width in lower case", fullWidth(key, lower: true), .ok(key))
        row("full width in groups of ideographic spaces", groups(fullWidth(key), "\u{3000}"), .ok(key))
        row("the start of a key in full width", fullWidth(String(key.prefix(9))), .partial(9))
        row("groups of no-break spaces", groups(key, "\u{00A0}"), .ok(key))
        row("groups of narrow no-break spaces", groups(key, "\u{202F}"), .ok(key))
        row("groups of tabs", groups(key, "\t"), .ok(key))
        row("lines of CR LF", lines(key, "\r\n"), .ok(key))
        row("groups of line separators", groups(key, "\u{2028}"), .ok(key))
        row("groups of paragraph separators", groups(key, "\u{2029}"), .ok(key))
        row("xyz", "xyz", .notKey)
        row("x after the start of a key", groups(String(key.prefix(8)), " ") + "x", .notKey)
        XCTAssertEqual(rows.count, 34)
        XCTAssertEqual(Set(rows.map { $0.tag }).count, 34)
        for (tag, text, verdict) in rows {
            XCTAssertEqual(AirGroupKeyVerdict.of(text, isMember: stranger), verdict, tag)
        }
    }

    /// KHANDAQ (GRP-30): the key field reads the compatibility forms of digits and letters as the ordinary ones, by
    /// NFKC and then upper case, as Android (AirGroupKeyVerdict.clean) and the desktop (Air::GroupKeyText) read them:
    /// circled digits and letters, superscripts, the digits of mathematics, the small letters of modifiers. It read
    /// full width alone. "①②③" is the text of Android's guard.
    func testJoinKeyFieldReadsCircledDigitsAndTheOtherCompatibilityFormsAsAndroidAndTheDesktop() {
        let key = "5D0A7C3E9B1F4A6C8E2D0B5F7A9C1E3D5B7F9A1C3E5D7B9F1A3C5E7D9B1F3A5C"
        let stranger: (String) -> Bool = { _ in false }
        // `hex` with each digit and letter in the form `forms` gives it, the others as they are.
        func written(_ hex: String, _ forms: [Character: String]) -> String {
            return hex.map { forms[$0] ?? String($0) }.joined()
        }
        // Circled digits, U+24EA for 0 and U+2460 to U+2468 for 1 to 9, and circled capitals, U+24B6 to U+24BB.
        var circled: [Character: String] = ["0": "\u{24EA}"]
        for (offset, digit) in "123456789".enumerated() {
            circled[digit] = String(Character(Unicode.Scalar(0x2460 + UInt32(offset))!))
        }
        for (offset, letter) in "ABCDEF".enumerated() {
            circled[letter] = String(Character(Unicode.Scalar(0x24B6 + UInt32(offset))!))
        }
        // The small letters of modifiers: NFKC gives a to f, which have no upper case of their own before it.
        let modifiers: [Character: String] = ["A": "\u{1D43}", "B": "\u{1D47}", "C": "\u{1D9C}", "D": "\u{1D48}",
                                              "E": "\u{1D49}", "F": "\u{1DA0}"]

        XCTAssertEqual(AirGroupKeyVerdict.of("\u{2460}\u{2461}\u{2462}", isMember: stranger), .partial(3),
                       "circled 1, 2 and 3")
        XCTAssertEqual(AirGroupKeyVerdict.of("\u{2469}", isMember: stranger), .partial(2), "circled ten, two digits")
        XCTAssertEqual(AirGroupKeyVerdict.of(written(key, circled), isMember: stranger), .ok(key),
                       "a key in circled digits and letters")
        XCTAssertEqual(AirGroupKeyVerdict.of("\u{00B9}\u{00B2}\u{00B3}\u{1D7CE}", isMember: stranger), .partial(4),
                       "superscripts and a bold zero of mathematics")
        XCTAssertEqual(AirGroupKeyVerdict.of(written(key, modifiers), isMember: stranger), .ok(key),
                       "a key with the small letters of modifiers")
    }

    /// The guard: a form with no compatibility mapping stays what it is on every client, and a key with one in it is
    /// no key: the dingbats' negative circled one (U+2776) and the double circled one (U+24F5).
    func testJoinKeyFieldLeavesAFormWithoutACompatibilityMappingAsItIs() {
        let key = "5D0A7C3E9B1F4A6C8E2D0B5F7A9C1E3D5B7F9A1C3E5D7B9F1A3C5E7D9B1F3A5C"
        let stranger: (String) -> Bool = { _ in false }
        XCTAssertEqual(AirGroupKeyVerdict.of("\u{2776}", isMember: stranger), .notKey, "a negative circled one")
        XCTAssertEqual(AirGroupKeyVerdict.of(String(key.prefix(63)) + "\u{24F5}", isMember: stranger), .notKey,
                       "a double circled one")
    }

    func testJoinRefusalsAreWords() {
        let badKey = NSError(domain: "OCTToxErrorDomain", code: OCTToxErrorGroupJoin.badChatId.rawValue)
        let longPassword = NSError(domain: "OCTToxErrorDomain", code: OCTToxErrorGroupJoin.password.rawValue)
        XCTAssertEqual(AirGroupJoinError.text(for: badKey), String(localized: "air_join_key_not_key"))
        XCTAssertEqual(AirGroupJoinError.text(for: longPassword), String(localized: "group_password_too_long"))
        XCTAssertEqual(AirGroupJoinError.text(for: nil), String(localized: "group_join_failed"))
        for text in [AirGroupJoinError.text(for: badKey), AirGroupJoinError.text(for: nil)] {
            XCTAssertFalse(text.contains("_"), "a key instead of words: \(text)")
        }
    }

    func testMemberLimitTakesDigitsOfAnyScriptInRange() {
        XCTAssertEqual(AirGroupSettingsText.peerLimit(from: "100"), 100)
        XCTAssertEqual(AirGroupSettingsText.peerLimit(from: " 65535 "), 65535)
        XCTAssertEqual(AirGroupSettingsText.peerLimit(from: "1"), 1)
        // The Arabic keyboard gives Arabic-Indic digits.
        XCTAssertEqual(AirGroupSettingsText.peerLimit(from: "\u{0661}\u{0662}\u{0663}"), 123)
        XCTAssertNil(AirGroupSettingsText.peerLimit(from: ""))
        XCTAssertNil(AirGroupSettingsText.peerLimit(from: "0"))
        XCTAssertNil(AirGroupSettingsText.peerLimit(from: "65536"))
        XCTAssertNil(AirGroupSettingsText.peerLimit(from: "-5"))
        XCTAssertNil(AirGroupSettingsText.peerLimit(from: "12a"))
        XCTAssertNil(AirGroupSettingsText.peerLimit(from: "1.5"))
        XCTAssertNil(AirGroupSettingsText.peerLimit(from: "99999999999999999999"))
        // A count as the region writes it, with its grouping (the separator is the region's), in the digits of the
        // language (UX-1, CNT-10): Arabic-Indic in Arabic.
        for language in ["en", "ru", "ar"] {
            use(language)
            let written = AirGroupSettingsText.number(65535)
            XCTAssertEqual(written.filter { $0.isNumber }, AppDigits.local("65535", language: language), language)
            XCTAssertNotEqual(written, "65535", "no grouping in \(language)")
        }
    }

    func testWhoCanWriteNamesEachState() {
        let titles = [OCTToxGroupVoiceState.all, .moderator, .founder].map { AirGroupSettingsText.voiceTitle($0) }
        XCTAssertEqual(Set(titles).count, 3)
        XCTAssertNotNil(AirGroupSettingsText.voiceDetail(.all))
        XCTAssertNil(AirGroupSettingsText.voiceDetail(.moderator))
    }

    // MARK: - One name for a group (inbox #13)

    /// KHANDAQ (inbox #13, 27.11): the name a group is made with never changes and its topic is its title (#46), so
    /// its settings show that title as the group's name: the topic, else the name it was made with, else the
    /// default title, never "No topic". Its screen opens with the same title.
    func testTheGroupNameRowShowsTheTitleTheGroupGoesBy() throws {
        let renamed = try groupChat(name: "Book club", topic: "Reading circle")
        let named = try groupChat(name: "Book club", topic: nil)
        let clearedTopic = try groupChat(name: "Book club", topic: "")
        let unnamed = try groupChat(name: nil, topic: nil)
        let words = AirGroupTopicWords(chat: renamed)
        XCTAssertEqual(words, .groupName)

        XCTAssertEqual(words.value(topic: "Reading circle", chat: renamed), "Reading circle")
        XCTAssertEqual(words.value(topic: "", chat: named), "Book club")
        XCTAssertEqual(words.value(topic: "", chat: clearedTopic), "Book club")
        XCTAssertEqual(words.value(topic: "", chat: unnamed), String(localized: "group_chat_default_title"))
        for chat in [renamed, named, clearedTopic, unnamed] {
            XCTAssertEqual(words.value(topic: chat.groupTopic ?? "", chat: chat), ChatListContent.groupTitle(for: chat),
                           "the title of the list and of the group's header")
        }

        XCTAssertEqual(words.initialValue(topic: "Reading circle", chat: renamed), "Reading circle")
        XCTAssertEqual(words.initialValue(topic: "", chat: named), "Book club")
        XCTAssertEqual(words.initialValue(topic: "", chat: unnamed), "", "no default title to save as a name")
    }

    /// A group's settings say "name" where Khandaq Community's keep the words of its topic.
    func testAGroupSaysNameWhereKhandaqCommunitySaysTopic() throws {
        let name = AirGroupTopicWords.groupName
        XCTAssertEqual(name.title, "Group name")
        XCTAssertEqual(name.note(canEdit: true, locked: true), "Every member sees it in the chat list and at the top of the group.")
        XCTAssertEqual(name.note(canEdit: false, locked: true), "Only the founder and the moderators change the name.")
        XCTAssertEqual(name.note(canEdit: false, locked: false), "Everyone but observers can change the name.")
        XCTAssertEqual(name.lockTitle, "Only the founder and moderators change the name")
        XCTAssertEqual(name.settingsDetail, "Your name in the group, the group's name, who joins and who writes")
        XCTAssertEqual(name.fieldKind, .groupName)
        XCTAssertEqual(name.lockErrorType, .setGroupNameLock)
        XCTAssertEqual(AirGroupFieldController.Kind.groupName.title, "Group name")
        XCTAssertEqual(AirGroupFieldController.Kind.groupName.hint, name.note(canEdit: true, locked: false))
        XCTAssertEqual(AirGroupFieldController.Kind.groupName.errorType, .renameGroup)
        XCTAssertEqual(AirGroupFieldController.Kind.groupName.maxBytes, 512, "the limit of a topic")
        XCTAssertEqual(String(localized: "air_new_group_name_note"),
                       "Everyone you invite sees it. You can change it later in the group's settings.")

        let community = try groupChat(name: "Khandaq Community", topic: "Be kind", chatIdHex: KhandaqCommunity.chatIdHex)
        let topic = AirGroupTopicWords(chat: community)
        XCTAssertEqual(topic, .topic)
        XCTAssertEqual(topic.title, "Topic")
        XCTAssertEqual(topic.value(topic: "Be kind", chat: community), "Be kind")
        XCTAssertEqual(topic.value(topic: "", chat: community), "No topic")
        XCTAssertEqual(topic.initialValue(topic: "Be kind", chat: community), "Be kind")
        XCTAssertEqual(topic.note(canEdit: true, locked: false),
                       "Every member sees the topic: in the list and at the top of the group it stands in place of the name.")
        XCTAssertEqual(topic.note(canEdit: false, locked: true), "Only the founder and the moderators change the topic.")
        XCTAssertEqual(topic.note(canEdit: false, locked: false), "Everyone but observers can change the topic.")
        XCTAssertEqual(topic.lockTitle, "Only the founder and moderators change the topic")
        XCTAssertEqual(topic.settingsDetail, "Your name in the group, the topic, who joins and who writes")
        XCTAssertEqual(topic.fieldKind, .topic)
        XCTAssertEqual(topic.lockErrorType, .setGroupTopicLock)
        XCTAssertEqual(AirGroupFieldController.Kind.topic.title, "Topic")
        XCTAssertEqual(AirGroupFieldController.Kind.topic.errorType, .setGroupTopic)
    }

    /// In every language of the app a group's name has words of its own, and none of them says "topic".
    func testTheWordsOfAGroupsNameAreInEveryLanguageAndNoneSaysTopic() throws {
        let renamed = try groupChat(name: "Book club", topic: "Reading circle")
        let topicWords = ["en": ["topic"], "ru": ["тем"], "ar": ["موضوع"], "zh": ["主题", "话题"]]
        // The words of "topic" this test knows; every other language offered is held to having all its texts.
        XCTAssertTrue(Set(topicWords.keys).isSubset(of: Set(AppLanguage.supportedCodes)))
        let tooLong = NSError(domain: kOCTToxErrorDomain, code: OCTToxErrorGroupTopicSet.tooLong.rawValue, userInfo: nil)
        let refused = NSError(domain: kOCTToxErrorDomain, code: OCTToxErrorGroupFounderSetTopicLock.permissions.rawValue, userInfo: nil)
        for language in AppLanguage.supportedCodes {
            use(language)
            let words = AirGroupTopicWords.groupName
            let rename = errorAlert(for: .renameGroup, error: tooLong)
            let lock = errorAlert(for: .setGroupNameLock, error: refused)
            let texts = [words.title,
                         words.note(canEdit: true, locked: false),
                         words.note(canEdit: false, locked: true),
                         words.note(canEdit: false, locked: false),
                         words.lockTitle,
                         words.settingsDetail,
                         String(localized: "air_new_group_name_note"),
                         String(localized: "air_group_settings_group_name_empty"),
                         rename?.title,
                         rename?.message,
                         errorAlert(for: .renameGroup, error: nil)?.title,
                         lock?.title,
                         lock?.message,
                         AirGroupTopicWords.originalNameLine(for: renamed)].map { $0 ?? "" }
            for text in texts {
                XCTAssertFalse(text.isEmpty, "\(language): a text is missing")
                XCTAssertNil(text.range(of: "^[a-z0-9_]+$", options: .regularExpression), "\(language): a key instead of words: \(text)")
                for word in topicWords[language] ?? [] {
                    XCTAssertFalse(text.lowercased().contains(word), "\(language) says topic: \(text)")
                }
            }
        }

        use("ru")
        XCTAssertEqual(AirGroupTopicWords.groupName.title, "Название группы")
        XCTAssertEqual(AirGroupTopicWords.originalNameLine(for: renamed), "Изначально «\u{2068}Book club\u{2069}»")
        XCTAssertEqual(errorAlert(for: .renameGroup, error: tooLong)?.title, "Не удалось сменить название")
        XCTAssertEqual(errorAlert(for: .renameGroup, error: tooLong)?.message, "Название слишком длинное.")
    }

    /// A failed change of a group's name says "name"; Khandaq Community's topic keeps the words it had.
    func testAFailedChangeOfAGroupsNameSaysName() {
        let tooLong = NSError(domain: kOCTToxErrorDomain, code: OCTToxErrorGroupTopicSet.tooLong.rawValue, userInfo: nil)
        let offline = NSError(domain: kOCTToxErrorDomain, code: OCTToxErrorGroupTopicSet.disconnected.rawValue, userInfo: nil)
        XCTAssertEqual(errorAlert(for: .renameGroup, error: tooLong)?.title, "Couldn't change the name")
        XCTAssertEqual(errorAlert(for: .renameGroup, error: tooLong)?.message, "The name is too long.")
        XCTAssertEqual(errorAlert(for: .renameGroup, error: offline)?.message, String(localized: "group_error_disconnected"))
        XCTAssertEqual(errorAlert(for: .renameGroup, error: nil)?.title, "Couldn't change the name")

        XCTAssertEqual(errorAlert(for: .setGroupTopic, error: tooLong)?.title, "Could not update group topic.")
        XCTAssertEqual(errorAlert(for: .setGroupTopic, error: tooLong)?.message, "Topic is too long.")
        XCTAssertEqual(errorAlert(for: .setGroupTopic, error: nil)?.title, "Could not update group topic.")

        let refused = NSError(domain: kOCTToxErrorDomain, code: OCTToxErrorGroupFounderSetTopicLock.permissions.rawValue, userInfo: nil)
        XCTAssertEqual(errorAlert(for: .setGroupNameLock, error: refused)?.title, "Couldn't change the group's settings")
        XCTAssertEqual(errorAlert(for: .setGroupNameLock, error: refused)?.message, String(localized: "group_error_permissions"))
        XCTAssertEqual(errorAlert(for: .setGroupTopicLock, error: refused)?.title, "Could not update topic lock.")
    }

    /// The dossier tells the name a group was made with only while the group goes by another, and says what it is;
    /// Khandaq Community has one name.
    func testTheDossierTellsTheNameAGroupWasMadeWithOnlyWhileItGoesByAnother() throws {
        XCTAssertEqual(AirGroupTopicWords.originalNameLine(for: try groupChat(name: "Book club", topic: "Reading circle")),
                       "Originally “\u{2068}Book club\u{2069}”")
        XCTAssertNil(AirGroupTopicWords.originalNameLine(for: try groupChat(name: "Book club", topic: nil)))
        XCTAssertNil(AirGroupTopicWords.originalNameLine(for: try groupChat(name: "Book club", topic: "")))
        XCTAssertNil(AirGroupTopicWords.originalNameLine(for: try groupChat(name: "Book club", topic: "Book club")), "renamed back")
        XCTAssertNil(AirGroupTopicWords.originalNameLine(for: try groupChat(name: nil, topic: "Reading circle")))
        XCTAssertNil(AirGroupTopicWords.originalNameLine(for: try groupChat(name: "Khandaq Community", topic: "Be kind",
                                                                            chatIdHex: KhandaqCommunity.chatIdHex)))

        // The dossiers themselves: the title, the line under it, and what their settings hold.
        let group = try dossierWorld(privacy: .public, role: .user)
        let community = try dossierWorld(privacy: .public, role: .user)
        for (world, chatIdHex) in [(group, DossierWorld.key), (community, KhandaqCommunity.chatIdHex)] {
            let realm: RLMRealm = world.realmManager.realm
            realm.beginWriteTransaction()
            world.chat.groupChatIdHex = chatIdHex
            world.chat.groupTopic = "Reading circle"
            try realm.commitWriteTransaction()
            world.dossier.loadViewIfNeeded()
        }
        XCTAssertEqual((view(in: group.dossier, "air.group.dossier.name") as? UILabel)?.text, "Reading circle")
        XCTAssertEqual((view(in: group.dossier, "air.group.dossier.originalName") as? UILabel)?.text, "Originally “\u{2068}Book club\u{2069}”")
        XCTAssertEqual((view(in: group.dossier, "air.group.dossier.settings") as? AirSettingRow)?.detailLabel.text,
                       "Your name in the group, the group's name, who joins and who writes")
        XCTAssertEqual((view(in: community.dossier, "air.group.dossier.name") as? UILabel)?.text, "Khandaq Community")
        XCTAssertNil(view(in: community.dossier, "air.group.dossier.originalName"))
        XCTAssertEqual((view(in: community.dossier, "air.group.dossier.settings") as? AirSettingRow)?.detailLabel.text,
                       "Your name in the group, the topic, who joins and who writes")
    }

    /// The founder's settings of a group: "Group name" with the title the group goes by, and its screen opened with
    /// it, which refuses an empty name in the words of a name and saves the rest as the topic. Nothing there says
    /// "topic".
    func testTheSettingsOfAGroupCallItsTopicItsName() throws {
        let chat = try groupChat(name: "Book club", topic: "Reading circle")
        chat.groupNumber = 7
        let groups = TopicRecordingGroups()
        groups.selfRoles[7] = .founder
        let settings = GroupInfoController(chat: chat, submanagerGroups: groups)
        let navigation = UINavigationController(rootViewController: settings)
        settings.loadViewIfNeeded()
        settings.viewWillAppear(false)

        let row = try XCTUnwrap(view(in: settings, "air.group.settings.topic") as? AirSettingRow)
        XCTAssertEqual(row.titleLabel.text, "Group name")
        XCTAssertEqual(row.valueLabel.text, "Reading circle")
        XCTAssertEqual((view(in: settings, "air.group.settings.topicLock") as? UISwitch)?.accessibilityLabel,
                       "Only the founder and moderators change the name")
        let texts = subviews(of: settings.view).compactMap { ($0 as? UILabel)?.text }
        XCTAssertTrue(texts.contains("Every member sees it in the chat list and at the top of the group."), "\(texts)")
        XCTAssertFalse(texts.contains { $0.lowercased().contains("topic") }, "\(texts)")

        row.sendActions(for: .touchUpInside)
        let field = try XCTUnwrap(navigation.topViewController as? AirGroupFieldController)
        field.loadViewIfNeeded()
        XCTAssertEqual(field.title, "Group name")
        let input = try XCTUnwrap(view(in: field, "air.group.field.input") as? UITextField)
        XCTAssertEqual(input.text, "Reading circle", "opened with the name the group goes by")
        XCTAssertEqual(input.placeholder, "Group name")
        let note = try XCTUnwrap(view(in: field, "air.field.note") as? UILabel)
        XCTAssertEqual(note.text, "Every member sees it in the chat list and at the top of the group.")

        let save = try XCTUnwrap(view(in: field, "air.group.field.save") as? UIControl)
        input.text = "   "
        save.sendActions(for: .touchUpInside)
        XCTAssertEqual(note.text, "The name cannot be empty.")
        XCTAssertEqual(groups.topicsSet, [], "an empty name is not sent")

        input.text = " Reading circle 2026 "
        save.sendActions(for: .touchUpInside)
        XCTAssertEqual(groups.topicsSet, ["Reading circle 2026"], "the name is saved as the topic")
    }

    /// Khandaq Community's settings keep "Topic" with its topic and the words of a topic; an observer of a group sees
    /// the name it was made with and who may change it.
    func testTheSettingsOfKhandaqCommunityKeepItsTopic() throws {
        let groups = TopicRecordingGroups()
        let community = try groupChat(name: "Khandaq Community", topic: "Be kind", chatIdHex: KhandaqCommunity.chatIdHex)
        community.groupNumber = 8
        community.groupTopicLockEnabled = true
        let settings = GroupInfoController(chat: community, submanagerGroups: groups)
        settings.loadViewIfNeeded()
        settings.viewWillAppear(false)
        let row = try XCTUnwrap(view(in: settings, "air.group.settings.topic") as? AirSettingRow)
        XCTAssertEqual(row.titleLabel.text, "Topic")
        XCTAssertEqual(row.valueLabel.text, "Be kind")
        XCTAssertTrue(subviews(of: settings.view).compactMap { ($0 as? UILabel)?.text }
            .contains("Only the founder and the moderators change the topic."))

        let observed = try groupChat(name: "Book club", topic: nil)
        observed.groupNumber = 9
        groups.selfRoles[9] = .observer
        let observer = GroupInfoController(chat: observed, submanagerGroups: groups)
        observer.loadViewIfNeeded()
        observer.viewWillAppear(false)
        let nameRow = try XCTUnwrap(view(in: observer, "air.group.settings.topic") as? AirSettingRow)
        XCTAssertEqual(nameRow.titleLabel.text, "Group name")
        XCTAssertEqual(nameRow.valueLabel.text, "Book club", "the name it was made with, not No topic")
        XCTAssertFalse(nameRow.isEnabled)
        XCTAssertTrue(subviews(of: observer.view).compactMap { ($0 as? UILabel)?.text }
            .contains("Everyone but observers can change the name."))
    }

    // MARK: - Events of a real group (stage 5)

    /// objcTox posts a group's events to a center of its own; the screens hear them on the default one.
    /// Without the bridge the demo group, joined on a real profile, said "1 member, nobody online now"
    /// under the founder's welcome.
    func testTheGroupEventsOfTheManagersOwnCenterReachTheScreens() {
        let manager = OwnCenterManager()
        XCTAssertTrue(ToxNotificationBridge.install(on: manager), "the bridge did not find the manager's center")
        for name in ToxNotificationBridge.names {
            let chatId = "bridge-\(name.rawValue)"
            let arrived = expectation(forNotification: name, object: nil) { note in
                (note.userInfo?["chat"] as? String) == chatId
            }
            manager.notificationCenter.post(name: name, object: nil, userInfo: ["chat": chatId])
            wait(for: [arrived], timeout: 1)
        }
    }

    /// The demo world's manager posts to the default center itself: nothing to bridge, and no echo.
    func testAManagerWithoutACenterOfItsOwnIsLeftAlone() {
        XCTAssertFalse(ToxNotificationBridge.install(on: NSObject()))
        XCTAssertFalse(ToxNotificationBridge.install(on: DefaultCenterManager()))
    }
}

/// Stands for objcTox's manager: a notification center of its own under the same key.
private final class OwnCenterManager: NSObject {
    @objc let notificationCenter = NotificationCenter()
}

/// A manager whose center is the default one: bridging it would post every event twice.
private final class DefaultCenterManager: NSObject {
    @objc let notificationCenter = NotificationCenter.default
}

// MARK: - Fixtures

private extension AirGroupModelTests {
    func use(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    func member(_ peerId: UInt32, _ name: String, _ role: OCTToxGroupRole, online: Bool = false, lastSeen: TimeInterval = 0,
                isSelf: Bool = false, key: String = "") -> AirGroupMember {
        return AirGroupMember(peerId: peerId, name: name, publicKey: key, role: role, isOnline: online, lastSeen: lastSeen, isSelf: isSelf)
    }

    /// A contact's key or a group's chat id: 64 hexadecimal characters in upper case.
    func key(_ index: Int) -> String {
        return String(repeating: "A", count: 60) + String(format: "%04X", index)
    }

    func groupKey(_ index: Int) -> String {
        return String(repeating: "C", count: 60) + String(format: "%04X", index)
    }

    func toxError(_ code: OCTToxErrorGroupInviteFriend) -> NSError {
        return NSError(domain: kOCTToxErrorDomain, code: code.rawValue, userInfo: nil)
    }

    func candidate(_ number: Int32, _ name: String, online: Bool, member: Bool = false) -> AirInviteCandidate {
        return AirInviteCandidate(friendNumber: number, publicKey: name.uppercased(), name: name, isOnline: online, isMember: member)
    }

    /// The key of member `number` in the world's group, as addMember gives it.
    func memberKey(_ number: Int) -> String {
        return String(repeating: String(format: "%02x", number), count: 32)
    }

    /// A contact of the world's profile, as objcTox keeps one.
    func addContact(_ publicKey: String, number: OCTToxFriendNumber, name: String, online: Bool, to world: DossierWorld) throws {
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = publicKey
        friend.name = name
        friend.nickname = name
        friend.friendNumber = number
        friend.connectionStatus = online ? .UDP : OCTToxConnectionStatus.none
        world.realmManager.add(friend)
    }

    /// The invite list of the world's group, by name.
    func inviteCandidates(_ world: DossierWorld, groups: OCTSubmanagerGroupsMock, store: AirLocalStore) -> [String: AirInviteCandidate] {
        let realm: RLMRealm = world.realmManager.realm
        let list = AirInviteCandidates.load(for: world.chat, submanagerGroups: groups,
                                            submanagerObjects: OCTSubmanagerObjectsMock(realm: realm), store: store)
        return Dictionary(list.map { ($0.name, $0) }, uniquingKeysWith: { first, _ in first })
    }

    func inviteRow(_ name: String, in controller: UIViewController) -> AirInviteRow? {
        return subviews(of: controller.view).compactMap { $0 as? AirInviteRow }.first { $0.candidate.name == name }
    }

    func subviews(of view: UIView) -> [UIView] {
        return view.subviews + view.subviews.flatMap { subviews(of: $0) }
    }

    /// The read-only bar of `right` at the foot of a 402 by 874 window at `category`, held to its share
    /// of the screen as ChatGroupController holds it: its height, the height of what it holds, the
    /// window's height, and whether either line of text is shorter than its text.
    @available(iOS 17.0, *)
    func layOutReadOnlyBar(_ right: AirGroupComposeRight, category: UIContentSizeCategory)
            -> (bar: CGFloat, content: CGFloat, screen: CGFloat, cut: Bool) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 402, height: 874))
        window.traitOverrides.preferredContentSizeCategory = category
        let bar = AirGroupReadOnlyBar()
        bar.translatesAutoresizingMaskIntoConstraints = false
        window.addSubview(bar)
        NSLayoutConstraint.activate([
            bar.leadingAnchor.constraint(equalTo: window.leadingAnchor),
            bar.trailingAnchor.constraint(equalTo: window.trailingAnchor),
            bar.bottomAnchor.constraint(equalTo: window.bottomAnchor),
            bar.heightAnchor.constraint(lessThanOrEqualTo: window.heightAnchor, multiplier: AirGroupReadOnlyBar.screenShare),
        ])
        window.isHidden = false
        bar.configure(text: right.readOnlyText ?? "", askTitle: right.askTitle, canAsk: true, note: right.privateRefusalText)
        window.layoutIfNeeded()

        let content = subviews(of: bar).compactMap { $0 as? UIScrollView }.first?.contentSize.height ?? 0
        let texts = subviews(of: bar).compactMap { $0 as? UILabel }.filter {
            ["air.group.readOnly.text", "air.group.readOnly.note"].contains($0.accessibilityIdentifier ?? "") && !$0.isHidden
        }
        XCTAssertEqual(texts.count, right == .observer ? 2 : 1, "the lines of the bar")
        let cut = texts.contains { label in
            label.sizeThatFits(CGSize(width: label.bounds.width, height: .greatestFiniteMagnitude)).height > label.bounds.height + 0.5
        }
        window.isHidden = true
        return (bar.bounds.height, content, window.bounds.height, cut)
    }

    func mention(_ key: String, _ handle: String) -> GroupMentionHelper.MentionEntry {
        return GroupMentionHelper.MentionEntry(pubkey: key, handle: handle)
    }

    /// A group in a profile of the test's own, joined with `role`, and its dossier (not loaded yet). The
    /// profile and its rows are made from the app's copies of the objcTox and Realm classes, which the
    /// screens use: this bundle has copies of its own, which do not mix with them (OwnCaptionOrderTests).
    func dossierWorld(privacy: OCTToxGroupPrivacyState,
                      role: OCTToxGroupRole,
                      groups: OCTSubmanagerGroupsMock = OCTSubmanagerGroupsMock()) throws -> DossierWorld {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("air-group-dossier-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = DossierWorld.groupNumber
        chat.groupName = "Book club"
        chat.groupPeerCount = 1
        chat.groupChatIdHex = DossierWorld.key
        chat.groupPrivacyState = Int32(privacy.rawValue)
        realmManager.add(chat)
        let realm: RLMRealm = realmManager.realm

        groups.realm = realm
        groups.selfRoles[DossierWorld.groupNumber] = role
        let screens = [false, true].map { membersOnly in
            AirGroupDossierController(theme: ThemeAppearance.resolvedTheme(),
                                      chat: chat,
                                      submanagerGroups: groups,
                                      submanagerObjects: OCTSubmanagerObjectsMock(realm: realm),
                                      submanagerChats: OCTSubmanagerChatsMock(realm: realm),
                                      submanagerFiles: OCTSubmanagerFilesMock(),
                                      submanagerFriends: OCTSubmanagerFriendsMock(),
                                      membersOnly: membersOnly)
        }
        return DossierWorld(realmManager: realmManager, chat: chat, dossier: screens[0], members: screens[1])
    }

    /// Another dossier of the world's group, or its Members (`membersOnly`), as one opened now.
    func dossier(of world: DossierWorld, groups: OCTSubmanagerGroupsMock, membersOnly: Bool = false) -> AirGroupDossierController {
        let realm: RLMRealm = world.realmManager.realm
        return AirGroupDossierController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: world.chat,
                                         submanagerGroups: groups,
                                         submanagerObjects: OCTSubmanagerObjectsMock(realm: realm),
                                         submanagerChats: OCTSubmanagerChatsMock(realm: realm),
                                         submanagerFiles: OCTSubmanagerFilesMock(),
                                         submanagerFriends: OCTSubmanagerFriendsMock(),
                                         membersOnly: membersOnly)
    }

    /// The name of member `number`, in letters only, in the order of the numbers: "Member Ab" for 1, "Member An" for 13.
    func memberName(_ number: Int) -> String {
        let letters = [UnicodeScalar(65 + number / 26), UnicodeScalar(97 + number % 26)].compactMap { $0 }
        return "Member " + String(String.UnicodeScalarView(letters))
    }

    /// Member `number` of the world's group (memberName(1) on) as objcTox has them once toxcore listed them: the peer
    /// row, and the row that keeps them by key (inbox #50), seen `seenDaysAgo` days ago (#105: one not seen for 30 days
    /// is not counted).
    func addMember(_ number: Int, name: String? = nil, online: Bool = true, seenDaysAgo: Double = 0,
                   to world: DossierWorld) throws {
        let chatKey: String = world.chat.uniqueIdentifier
        let key = String(repeating: String(format: "%02x", number), count: 32)
        let peer = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chatKey
        peer.peerId = Int32(number)
        peer.peerName = name ?? memberName(number)
        peer.peerPublicKeyHex = key
        world.realmManager.add(peer)
        let member = try appClass("OCTGroupMember", as: OCTGroupMember.Type.self).init()
        member.uniqueIdentifier = chatKey + ":" + key
        member.chatUniqueIdentifier = chatKey
        member.publicKeyHex = key
        member.name = peer.peerName
        member.lastSeenDateInterval = Date().timeIntervalSince1970 - seenDaysAgo * 86_400
        world.realmManager.add(member)
    }

    /// toxcore lists member `number` no more: they went offline, and this device keeps them by key, or they left.
    func unlistMember(_ number: Int, in world: DossierWorld, leaving: Bool = false) throws {
        let chatKey: String = world.chat.uniqueIdentifier
        let realm: RLMRealm = world.realmManager.realm
        let peers = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self)
            .objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@ AND peerId == %d", chatKey, Int32(number)))
        let kept = try appClass("OCTGroupMember", as: OCTGroupMember.Type.self)
            .objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@ AND publicKeyHex == %@",
                                                  chatKey, String(repeating: String(format: "%02x", number), count: 32)))
        realm.beginWriteTransaction()
        realm.deleteObjects(peers)
        if leaving {
            realm.deleteObjects(kept)
        }
        try realm.commitWriteTransaction()
    }

    /// As objcTox tells of a refresh of the members of the world's group.
    func postPeersUpdated(_ world: DossierWorld) {
        let chatKey: String = world.chat.uniqueIdentifier
        NotificationCenter.default.post(name: .octGroupPeersUpdated, object: nil,
                                        userInfo: [kOCTGroupPeersUpdatedChatUniqueIdentifierKey: chatKey])
        runMainQueue()
    }

    /// The search field takes the keyboard and the list is scrolled down, well past the field, as you look through it:
    /// Member 13 at the top of the screen.
    func scrollDownTheList(of dossier: AirGroupDossierController, searchingWith field: AirSearchField, in window: UIWindow) {
        var told = Date()
        let observer = NotificationCenter.default.addObserver(forName: .UIKeyboardWillChangeFrame, object: nil, queue: .main) { _ in
            told = Date()
        }
        defer {
            NotificationCenter.default.removeObserver(observer)
        }
        XCTAssertTrue(field.textField.becomeFirstResponder())
        // The simulator's own keyboard, should it have one, is up once nothing is told of it for a second; then one
        // taller than it, as UIKit tells of a keyboard.
        let settled = expectation(description: "the keyboard settled")
        pollUntil({ Date().timeIntervalSince(told) > 1 }) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: 15)
        postKeyboard(height: KeyWindowHost.keyboardHeight, in: window)
        spin(1)
        let scroll = dossier.scroll
        dossier.view.layoutIfNeeded()
        guard let row = memberRowsByName(dossier)[memberName(13)] else {
            XCTFail("no row of Member 13")
            return
        }
        let top = row.convert(row.bounds, to: scroll).minY
        scroll.setContentOffset(CGPoint(x: 0, y: top - scroll.adjustedContentInset.top), animated: false)
        dossier.view.layoutIfNeeded()
        XCTAssertFalse(onScreen(field, of: dossier), "the list is too short to scroll past the field")
        XCTAssertTrue(onScreen(row, of: dossier))
    }

    /// As UIKit tells of a keyboard `height` points tall at the foot of the window.
    func postKeyboard(height: CGFloat, in window: UIWindow) {
        let frame = CGRect(x: 0, y: window.bounds.maxY - height, width: window.bounds.width, height: height)
        NotificationCenter.default.post(name: .UIKeyboardWillChangeFrame, object: nil,
                                        userInfo: [UIKeyboardFrameEndUserInfoKey: NSValue(cgRect: frame)])
    }

    /// Lets the main loop run for `seconds`: the keyboard, the animations.
    func spin(_ seconds: TimeInterval) {
        let done = expectation(description: "\(seconds) seconds passed")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            done.fulfill()
        }
        wait(for: [done], timeout: seconds + 10)
    }

    /// The rows of the members on the dossier, by name.
    func memberRowsByName(_ dossier: AirGroupDossierController) -> [String: AirGroupMemberRow] {
        var rows: [String: AirGroupMemberRow] = [:]
        for row in subviews(of: dossier.view).compactMap({ $0 as? AirGroupMemberRow }) {
            rows[row.member.name] = row
        }
        return rows
    }

    /// Where a view stands on the screen of the dossier.
    func screenTop(_ view: UIView, of dossier: AirGroupDossierController) -> CGFloat {
        return view.convert(view.bounds, to: dossier.view).minY
    }

    /// Whether any of a view is on the screen of the dossier, between the bar and the keyboard.
    func onScreen(_ view: UIView, of dossier: AirGroupDossierController) -> Bool {
        let frame = view.convert(view.bounds, to: dossier.view)
        let inset = dossier.scroll.adjustedContentInset
        return frame.maxY > inset.top && frame.minY < dossier.scroll.bounds.height - inset.bottom
    }

    func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    /// A group's chat outside any Realm, made from the app's class (KhandaqCommunityTests).
    func groupChat(name: String?, topic: String?, chatIdHex: String = String(repeating: "B", count: 64)) throws -> OCTChat {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupChatIdHex = chatIdHex
        chat.groupName = name
        chat.groupTopic = topic
        return chat
    }

    /// An entry of a group outside any Realm, made from the app's class (GroupReportTests).
    func groupEntry(peerId: Int32) throws -> OCTMessageAbstract {
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.groupSenderPeerId = peerId
        return message
    }

    func view(in controller: UIViewController, _ identifier: String) -> UIView? {
        return subviews(of: controller.view).first { $0.accessibilityIdentifier == identifier }
    }

    /// Whether any text on the screen, read or spoken, holds the group key.
    func showsKey(_ controller: UIViewController) -> Bool {
        let start = AirKeyFormat.groups(DossierWorld.key).prefix(2).joined(separator: " ")
        return subviews(of: controller.view).contains { view in
            let texts = [(view as? UILabel)?.text, view.accessibilityLabel, view.accessibilityValue]
            return texts.contains { $0?.contains(start) == true || $0?.uppercased().contains(DossierWorld.key.uppercased()) == true }
        }
    }

    /// Runs what the main queue holds now, as the next turn of the main loop would.
    func runMainQueue() {
        let ran = expectation(description: "the main queue ran what it held")
        DispatchQueue.main.async {
            ran.fulfill()
        }
        wait(for: [ran], timeout: 2)
    }

    /// What `controller` presents, once its presentation is over.
    func presentation(of controller: UIViewController) -> UIViewController? {
        let deadline = Date().addingTimeInterval(5)
        while (controller.presentedViewController == nil || controller.presentedViewController?.isBeingPresented == true)
                  && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        return controller.presentedViewController
    }

    func pollUntil(_ condition: @escaping () -> Bool, then done: @escaping () -> Void) {
        if condition() {
            done()
            return
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) { [weak self] in
            self?.pollUntil(condition, then: done)
        }
    }
}

/// The groups of the dossier with the links of the group exchange the test gives (a member's key in upper case to the
/// key of their contact), in place of the demo's rule that a member who is a contact has their ID for their key, and
/// the members whose link kept before the proof waits for its contact (inbox #161), by their key in upper case.
private final class ExchangeGroups: OCTSubmanagerGroupsMock {
    var links: [String: String] = [:]
    var kept: Set<String> = []

    override func contactPublicKey(forMemberPublicKeyHex memberPublicKeyHex: String, in chat: OCTChat) -> String? {
        return links[memberPublicKeyHex.uppercased()]
    }

    override func keptLinkWaits(forMemberPublicKeyHex memberPublicKeyHex: String, in chat: OCTChat) -> Bool {
        return kept.contains(memberPublicKeyHex.uppercased())
    }
}

/// objcTox's groups as far as the group settings and the dossier go. What toxcore holds of a group is stored
/// as objcTox stores it (refreshGroupMetadataForChat:), one write after another through the queue of the
/// realm manager; a call that objcTox makes through that queue, made while one of those writes is still
/// running, is written down instead, as it would stop the app there.
private final class StoringGroups: OCTSubmanagerGroupsMock {
    var realmManager: OCTRealmManager?
    /// Who can join, as toxcore holds it.
    var privacyState = OCTToxGroupPrivacyState.public
    private(set) var refreshes = 0
    private(set) var callsInsideAWrite: [String] = []
    private var writing = false

    /// As toxcore's privacy callback stores a change: the state, then (here) another write of the chat
    /// where objcTox adds the system line that tells it.
    func storeAsThePrivacyCallbackDoes(_ state: OCTToxGroupPrivacyState, for chat: OCTChat) {
        privacyState = state
        write { $0.update(state, for: chat) }
        write { $0.update(OCTToxGroupVoiceState.all, for: chat) }
    }

    override func refreshGroupMetadata(for chat: OCTChat!) {
        guard !writing else {
            callsInsideAWrite.append("refreshGroupMetadata")
            return
        }
        refreshes += 1
        write { $0.update(privacyState, for: chat) }
        write { $0.update(OCTToxGroupVoiceState.all, for: chat) }
    }

    override func groupSystemMessageCount(for chat: OCTChat!) -> UInt {
        if writing {
            callsInsideAWrite.append("groupSystemMessageCount")
        }
        return 0
    }

    override func groupPrivacyState(for chat: OCTChat!, error: NSErrorPointer) -> OCTToxGroupPrivacyState {
        return privacyState
    }

    private func write(_ body: (OCTRealmManager) -> Void) {
        guard let realmManager = realmManager else {
            return
        }
        writing = true
        body(realmManager)
        writing = false
    }
}

/// objcTox's groups of a group with system lines in it: the dossier offers to remove them.
private final class SystemLineGroups: OCTSubmanagerGroupsMock {
    override func groupSystemMessageCount(for chat: OCTChat!) -> UInt {
        return 3
    }
}

/// objcTox's groups for the settings of a group outside any Realm: the topics set are kept here, in order.
private final class TopicRecordingGroups: OCTSubmanagerGroupsMock {
    private(set) var topicsSet: [String] = []

    override func setGroupTopic(_ topic: String!, for chat: OCTChat!) throws {
        topicsSet.append(topic ?? "")
    }
}

/// The profile of a dossier test, its group and the dossier.
private struct DossierWorld {
    static let groupNumber: Int32 = 41
    static let key = "7f3a91c05d2e8b4416a9c3e07d5f2b8164e0a3c9d7b25f1e8a4c6d0b3f9e2a71"

    let realmManager: OCTRealmManager
    let chat: OCTChat
    let dossier: AirGroupDossierController
    /// The group's Members, the screen the dossier's row Members opens (redesign v2, C06 `members`).
    let members: AirGroupDossierController
}

/// A screen in a navigation stack in a key window of the app's scene, as the app shows it; the keyboard it brings up
/// goes with it, and the window that was key before is key again.
private final class KeyWindowHost {
    /// A keyboard taller than the simulator's own.
    static let keyboardHeight: CGFloat = 420

    let window: UIWindow
    private let previousKey: UIWindow?

    init(_ controller: UIViewController) throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        previousKey = scene.windows.first { $0.isKeyWindow }
        window = UIWindow(windowScene: scene)
        window.frame = scene.coordinateSpace.bounds
        window.rootViewController = UINavigationController(rootViewController: controller)
        window.makeKeyAndVisible()
        window.layoutIfNeeded()
    }

    func close() {
        window.endEditing(true)
        window.isHidden = true
        previousKey?.makeKey()
    }
}

/// Rows of plain cells, for what a table does with its rows whatever they hold.
private final class PlainRows: NSObject, UITableViewDataSource {
    static let identifier = "plain"
    let count: Int

    init(count: Int) {
        self.count = count
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: PlainRows.identifier, for: indexPath)
        cell.textLabel?.text = "\(indexPath.row)"
        return cell
    }
}
