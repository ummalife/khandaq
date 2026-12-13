// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 An invitation to a group with a password (GRP-10, docs/GROUP-SETTINGS.md section 4, rules 6, 8 and 9). An invitation
 says nothing of a password, toxcore takes it once, and a member refuses a wrong password or none. So an invitation is
 taken with what was typed (Join with a password), else with the password kept for the group, else none; a refusal for
 the password offers Enter password, which leaves the instance and joins the group by its ID with the password typed;
 and while that join waits, an invitation into the group is taken by itself with it, however long after it comes.

 The steps are the `invitation` cases of tools/groups/group_settings_v2_vectors.json, through OCTGroupPasswordJoin and
 the runs of refusals of OCTGroupJoinRefusals, and the passwords as typed are the `password_cases` of version 1. The groups
 submanager's part goes through objcTox's own methods on a Tox of the test's own (GroupTestBed) behind a stand-in that
 keeps what toxcore was asked to accept, join and leave.
 */
final class GroupInvitationPasswordTests: XCTestCase {
    private static let friendNumber: OCTToxFriendNumber = 4

    private var bed: GroupTestBed?
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    // MARK: - The rules, by the vectors

    /// Section 2, rules 1 and 2: the white space around taken off, at most 32 bytes (the cases of version 1).
    func testThePasswordsAsTypedOfTheVectors() throws {
        let cases = try XCTUnwrap(try vectors(version: 1)["password_cases"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 17)
        for item in cases {
            let id = try XCTUnwrap(item["id"] as? String)
            let typed = try XCTUnwrap(item["typed"] as? String, id)
            let expect = try XCTUnwrap(item["expect"] as? [String: Any], id)
            var fits: ObjCBool = false
            let clean = OCTGroupPasswordJoin.cleanPassword(typed, fits: &fits)
            XCTAssertEqual(clean, expect["clean"] as? String, id)
            XCTAssertEqual(clean.utf8.count, expect["bytes"] as? Int, id)
            // KHANDAQ (batch 0.2.111): the bytes toxcore gets, the same on every client (Android read them with GetStringUTFChars before).
            XCTAssertEqual(clean.utf8.map { String(format: "%02x", $0) }.joined(), expect["utf8"] as? String, id)
            XCTAssertEqual(fits.boolValue, expect["fits"] as? Bool, id)
        }
    }

    /// Each case of the vectors, step by step: what is done, with which password, whether it is told, the wait, what is
    /// offered, the password held and the line of 9.4.
    func testTheInvitationsOfTheVectors() throws {
        let all = try XCTUnwrap(try vectors(version: 2)["cases"] as? [String: Any])
        let cases = try XCTUnwrap(all["invitation"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 16)
        let chat = String(repeating: "c1", count: 32)
        for item in cases {
            let name = try XCTUnwrap(item["name"] as? String)
            let steps = try XCTUnwrap(item["steps"] as? [[String: Any]], name)
            let expected = try XCTUnwrap(item["expect"] as? [[String: Any]], name)
            XCTAssertEqual(steps.count, expected.count, name)

            let join = OCTGroupPasswordJoin()
            join.held = item["held"] as? String
            join.waits = item["waits"] as? Bool ?? false
            let refusals = OCTGroupJoinRefusals()
            var now: Int64 = 9_000_000
            for (index, (step, expect)) in zip(steps, expected).enumerated() {
                let label = "\(name), step \(index + 1)"
                var done = [String]()
                var password: String?
                var told = false
                var wait: Int?
                switch try XCTUnwrap(step["event"] as? String, label) {
                    case "invited":
                        let taken = join.invited(from: try XCTUnwrap(step["from"] as? String, label))
                        done = taken.actions
                        password = taken.password
                        if done == [kOCTGroupInvitationTakeByItself] {
                            refusals.forget(chatIdHex: chat)
                        }
                    case "join":
                        let taken = join.join(typed: step["typed"] as? String)
                        done = taken.actions
                        password = taken.password
                        if done == [kOCTGroupInvitationTake] {
                            refusals.forget(chatIdHex: chat)
                        }
                    case "refused":
                        let reason = try XCTUnwrap(step["reason"] as? String, label)
                        now += 1_000
                        told = refusals.note(chatIdHex: chat, reason: reason == "invalid_password" ? .invalidPassword
                                             : (reason == "peer_limit" ? .peerLimit : .unknown),
                                             member: false, nowMs: now)
                        let due = refusals.dueMs(chatIdHex: chat)
                        wait = due < 0 ? nil : Int((due - now) / 1000)
                        join.refused(forPassword: reason == "invalid_password")
                    case "enter":
                        let taken = join.enter(typed: try XCTUnwrap(step["typed"] as? String, label))
                        done = taken.actions
                        password = taken.password
                        if done.contains(kOCTGroupInvitationJoinById) {
                            refusals.forget(chatIdHex: chat)
                        }
                    case "synced", "left":
                        join.reset()
                        refusals.forget(chatIdHex: chat)
                    case let other:
                        XCTFail("\(label): no event \(other)")
                }
                XCTAssertEqual(done, try XCTUnwrap(expect["do"] as? [String], label), "\(label): do")
                XCTAssertEqual(password, expect["password"] as? String, "\(label): password")
                XCTAssertEqual(told, expect["told"] as? Bool, "\(label): told")
                XCTAssertEqual(wait, expect["wait"] as? Int, "\(label): wait")
                XCTAssertEqual(join.asks ? "enterPassword" : nil, expect["offer"] as? String, "\(label): offer")
                XCTAssertEqual(join.held, expect["held"] as? String, "\(label): held")
                XCTAssertEqual(join.line, expect["line"] as? String, "\(label): line")
            }
        }
    }

    /// What is kept between starts of the app: the password, the join that waits and its line (9.6).
    func testAWaitingJoinIsKeptBetweenStarts() {
        let join = OCTGroupPasswordJoin()
        _ = join.invited(from: "AMINA")
        _ = join.join(typed: nil)
        join.refused(forPassword: true)
        _ = join.enter(typed: " secret ")
        let back = OCTGroupPasswordJoin.fromSerialized(join.serialized())
        XCTAssertEqual(back.held, "secret")
        XCTAssertTrue(back.waits)
        XCTAssertEqual(back.line, "AMINA")
        XCTAssertEqual(back.invited(from: "BILAL").actions, [kOCTGroupInvitationTakeByItself])
        XCTAssertNil(OCTGroupPasswordJoin.fromSerialized("not json").held)
    }

    // MARK: - The groups submanager

    /// Join on a card takes the invitation with the password kept for a join of the group by its ID (rule 8).
    func testJoinOnACardTakesThePasswordKeptForTheGroup() throws {
        let (groups, tox) = try submanager()
        let group = String(repeating: "d2", count: 32)
        keep("{\"held\":\"abc\"}", for: group)

        try join(groups, invitationTo: group, typed: nil)

        XCTAssertEqual(tox.accepted, ["abc"], "the invitation was not taken with the password kept for the group")
    }

    /// Join with a password: what was typed, white space around it taken off; past 32 bytes nothing is taken.
    func testJoinWithAPasswordTakesWhatWasTyped() throws {
        let (groups, tox) = try submanager()
        let group = String(repeating: "d3", count: 32)

        XCTAssertThrowsError(try join(groups, invitationTo: group, typed: String(repeating: "x", count: 33)))
        XCTAssertEqual(tox.accepted, [], "a password past 32 bytes was taken")
        try join(groups, invitationTo: group, typed: "\u{00A0}secret\t")

        XCTAssertEqual(tox.accepted, ["secret"])
    }

    /// While a join by its ID after Enter password waits, an invitation into the group is taken by itself with the
    /// password kept (9.5), however long after it comes, and no card is shown.
    func testAnInvitationWhileTheJoinWaitsIsTakenByItself() throws {
        let (groups, tox) = try submanager()
        let recorder = InvitationRecorder()
        (groups as AnyObject as! OCTSubmanagerGroups).delegate = recorder
        kept.append(recorder)
        let group = String(repeating: "d4", count: 32)
        keep("{\"held\":\"secret\",\"inviter\":\"AMINA\",\"line\":\"AMINA\",\"waits\":true}", for: group)

        groups.receiveGroupInvite(tox: bed!.tox, friendNumber: GroupInvitationPasswordTests.friendNumber,
                                  inviteData: invitation(to: group), groupName: "With a password")
        settle(0.5)

        XCTAssertEqual(tox.accepted, ["secret"], "the invitation the join waited for was not taken by itself")
        XCTAssertEqual(recorder.cards, 0, "an invitation the join waited for came as a card")
    }

    /// Without a join that waits, an invitation comes as a card.
    func testAnInvitationComesAsACard() throws {
        let (groups, tox) = try submanager()
        let recorder = InvitationRecorder()
        (groups as AnyObject as! OCTSubmanagerGroups).delegate = recorder
        kept.append(recorder)

        groups.receiveGroupInvite(tox: bed!.tox, friendNumber: GroupInvitationPasswordTests.friendNumber,
                                  inviteData: invitation(to: String(repeating: "d5", count: 32)), groupName: "Open")
        settle(0.5)

        XCTAssertEqual(tox.accepted, [])
        XCTAssertEqual(recorder.cards, 1)
    }

    /// An instance the members refused for its password never synced: it is no membership, and the next invitation
    /// into it is a card again (the case i16), not dropped as one to a group we are in.
    func testAnInvitationToAnInstanceThatNeverSyncedIsACard() throws {
        let (groups, tox) = try submanager()
        tox.synced = false
        let recorder = InvitationRecorder()
        (groups as AnyObject as! OCTSubmanagerGroups).delegate = recorder
        kept.append(recorder)
        let group = try XCTUnwrap(bed?.chat.groupChatIdHex)

        groups.tox(bed!.tox, groupJoinFail: .invalidPassword, groupNumber: bed!.group)
        groups.receiveGroupInvite(tox: bed!.tox, friendNumber: GroupInvitationPasswordTests.friendNumber,
                                  inviteData: invitation(to: group), groupName: "Refused")
        settle(0.5)

        XCTAssertEqual(recorder.cards, 1, "an invitation into a group refused before it synced was dropped")
    }

    /// Refused for its password before it synced: Enter password is offered, and leaves the instance and joins the
    /// group by its ID with the password typed, white space around it taken off; the join then waits for an invitation.
    func testEnterPasswordLeavesTheInstanceAndJoinsByItsId() throws {
        let (groups, tox) = try submanager()
        tox.synced = false
        let api = groups as AnyObject as! OCTSubmanagerGroups
        let chat = try XCTUnwrap(bed?.chat)
        guard api.responds(to: NSSelectorFromString("groupOffersPasswordEntryForChat:")) else {
            XCTFail("the submanager offers no Enter password")
            return
        }

        XCTAssertFalse(api.groupOffersPasswordEntry(for: chat), "Enter password offered before a refusal")
        groups.tox(bed!.tox, groupJoinFail: .invalidPassword, groupNumber: bed!.group)
        XCTAssertTrue(api.groupOffersPasswordEntry(for: chat), "Enter password not offered after a refusal for it")
        XCTAssertFalse(api.groupPasswordEntryRejoinsAsNewMember(for: chat))
        XCTAssertThrowsError(try api.enterGroupPassword("   ", for: chat), "an empty password was taken")
        XCTAssertEqual(tox.joined, [])

        XCTAssertThrowsError(try api.enterGroupPassword(" secret ", for: chat)) // the stand-in refuses the join itself

        XCTAssertEqual(tox.left, [bed!.group], "the instance the invitation began was not left")
        XCTAssertEqual(tox.joined, ["secret"], "the group was not joined by its ID with the password typed")
        XCTAssertEqual(api.groupPasswordJoinInviterKey(for: chat), "", "the join does not wait for an invitation")
    }

    /// A group by invitation only that this device synced cannot be joined by its ID: no Enter password (rule 6).
    func testNoEnterPasswordForAGroupByInvitationOnlyThatSynced() throws {
        let (groups, _) = try submanager()
        let api = groups as AnyObject as! OCTSubmanagerGroups
        let chat = try XCTUnwrap(bed?.chat)
        guard api.responds(to: NSSelectorFromString("groupOffersPasswordEntryForChat:")) else {
            XCTFail("the submanager offers no Enter password")
            return
        }

        groups.tox(bed!.tox, groupJoinFail: .invalidPassword, groupNumber: bed!.group)

        XCTAssertFalse(api.groupOffersPasswordEntry(for: chat))
    }

    /// A public group this device synced: Enter password is offered, and joins it as a new member (rule 6).
    func testEnterPasswordOfAPublicGroupThatSyncedJoinsAsANewMember() throws {
        let (groups, _) = try submanager()
        let api = groups as AnyObject as! OCTSubmanagerGroups
        guard api.responds(to: NSSelectorFromString("groupOffersPasswordEntryForChat:")) else {
            XCTFail("the submanager offers no Enter password")
            return
        }
        var error: NSError?
        let group = bed!.tox.groupNew(with: .public, groupName: "Public", peerName: "AZ iOS", error: &error)
        let chatIdHex = try bed!.tox.groupChatIdHex(forGroupNumber: group).uppercased()
        let chat = try XCTUnwrap(bed!.realmManager.getOrCreateGroupChat(withGroupNumber: group, chatIdHex: chatIdHex,
                                                                        groupName: "Public", privacyState: .public))

        groups.tox(bed!.tox, groupJoinFail: .invalidPassword, groupNumber: group)

        XCTAssertTrue(api.groupOffersPasswordEntry(for: chat))
        XCTAssertTrue(api.groupPasswordEntryRejoinsAsNewMember(for: chat))
    }

    // MARK: - Helpers

    private func vectors(version: Int) throws -> [String: Any] {
        // tools/groups in the checkout the tests were built from.
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent(version == 1 ? "tools/groups/group_settings_vectors.json"
                                                 : "tools/groups/group_settings_v2_vectors.json")
        let data = try Data(contentsOf: url)
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func submanager() throws -> (OCTSubmanagerGroupsImpl, InvitationTox) {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "By invitation")
        self.bed = bed
        let tox = InvitationTox(real: bed.tox)
        let dataSource = InvitationDataSource(tox: tox, realmManager: bed.realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        impl.setValue(dataSource, forKey: "dataSource")
        kept += [tox, dataSource, impl]
        return (impl, tox)
    }

    /// What the profile keeps of the steps of the group's invitation, as objcTox keeps it.
    private func keep(_ value: String, for chatIdHex: String) {
        bed?.realmManager.setNgcValue(value, forKey: "kqpwjoin:" + chatIdHex.lowercased())
    }

    /// An invitation as toxcore hands it over: the group's chat id, the inviter's key in the group, the group's name.
    private func invitation(to chatIdHex: String) -> Data {
        var bytes = [UInt8]()
        var index = chatIdHex.startIndex
        while index < chatIdHex.endIndex {
            let next = chatIdHex.index(index, offsetBy: 2)
            bytes.append(UInt8(chatIdHex[index..<next], radix: 16) ?? 0)
            index = next
        }
        bytes += [UInt8](repeating: 0x7E, count: 32)
        bytes += Array("Group".utf8)
        return Data(bytes)
    }

    private func join(_ groups: OCTSubmanagerGroupsImpl, invitationTo chatIdHex: String, typed: String?) throws {
        let api = groups as AnyObject as! OCTSubmanagerGroups
        let selector = "joinGroupInviteFromFriendNumber:inviteData:groupName:typedPassword:error:"
        guard api.responds(to: NSSelectorFromString(selector)) else {
            XCTFail("the submanager has no Join with a password")
            return
        }
        do {
            _ = try api.joinGroupInvite(fromFriendNumber: GroupInvitationPasswordTests.friendNumber,
                                        invite: invitation(to: chatIdHex), groupName: "Group", typedPassword: typed)
        }
        catch let error as NSError where error.domain == "InvitationTox" {
            // The stand-in refuses every invitation once it kept its password.
            _ = error
        }
    }

    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main queue ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }
}

/// Hears the invitations that come as cards (OCTSubmanagerGroupsDelegate).
private final class InvitationRecorder: NSObject, OCTSubmanagerGroupsDelegate {
    private(set) var cards = 0

    func submanagerGroups(_ submanager: OCTSubmanagerGroups, didReceiveInviteFromFriendNumber friendNumber: OCTToxFriendNumber,
                          invite inviteData: Data, groupName: String?) {
        cards += 1
    }

    func submanagerGroups(_ submanager: OCTSubmanagerGroups, groupJoinDidFail failType: OCTToxGroupJoinFail, for chat: OCTChat) {}
}

/// Stands in for OCTTox: keeps the passwords toxcore was asked to accept an invitation and to join a group by its
/// ID with ("" for none), and the groups it was asked to leave, and refuses each (nothing is joined); says the group
/// has no shared state yet while `synced` is false. Everything else goes to the bed's Tox.
private final class InvitationTox: NSObject {
    var synced = true
    private(set) var accepted: [String] = []
    private(set) var joined: [String] = []
    private(set) var left: [OCTToxGroupNumber] = []
    private let real: OCTTox

    init(real: OCTTox) {
        self.real = real
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return real
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || real.responds(to: aSelector)
    }

    @objc(groupInviteAcceptWithFriendNumber:inviteData:peerName:password:error:)
    func groupInviteAccept(friendNumber: OCTToxFriendNumber, inviteData: Data, peerName: String, password: String?,
                           error: NSErrorPointer) -> OCTToxGroupNumber {
        accepted.append(password ?? "")
        error?.pointee = NSError(domain: "InvitationTox", code: 1, userInfo: nil)
        return kOCTToxGroupNumberFailure
    }

    @objc(groupJoinWithChatIdHex:peerName:password:error:)
    func groupJoin(chatIdHex: String, peerName: String, password: String?, error: NSErrorPointer) -> OCTToxGroupNumber {
        joined.append(password ?? "")
        error?.pointee = NSError(domain: "InvitationTox", code: 2, userInfo: nil)
        return kOCTToxGroupNumberFailure
    }

    @objc(groupLeaveWithGroupNumber:partMessage:error:)
    func groupLeave(groupNumber: OCTToxGroupNumber, partMessage: String?, error: NSErrorPointer) -> Bool {
        left.append(groupNumber)
        return true
    }

    @objc(groupNameForGroupNumber:error:)
    func groupName(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        return synced ? ((try? real.groupName(forGroupNumber: groupNumber)) ?? "") : ""
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox.
private final class InvitationDataSource: NSObject {
    private let tox: InvitationTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: InvitationTox, realmManager: OCTRealmManager) {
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
