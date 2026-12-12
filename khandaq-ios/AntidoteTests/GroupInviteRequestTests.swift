// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 A friend's request for an invitation (lossless packet 184, version 1): the friend sends the chat id of a group and
 asks a member to invite them in. A chat id is not a secret: every member has it, and a member who was removed keeps
 it. For a public group it is what joins the group anyway; for a private group an invitation of a member is the whole
 access control. So the request is answered for a public group only, as the desktop and Android do since the audit of
 20.08.2026 (M-01 of docs/audits/INTERNAL-AUDIT-2026-08-22.md; docs/GROUP-SETTINGS.md section 4, rule 9). iOS answered
 it for any group it was in.

 The request goes through objcTox's own delegate method into the groups submanager, on a Tox of the test's own
 (GroupTestBed) behind a stand-in that keeps the invitations toxcore was asked to send.
 */
final class GroupInviteRequestTests: XCTestCase {
    private static let friendNumber: OCTToxFriendNumber = 3

    private var bed: GroupTestBed?
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    func testAFriendWhoAsksIsInvitedIntoAPublicGroup() throws {
        let bed = try makeBed()
        let group = try publicGroup(in: bed)
        let (groups, tox) = try submanager(on: bed)

        try ask(groups, for: group, in: bed)

        XCTAssertEqual(tox.invitations.map { $0.group }, [group])
        XCTAssertEqual(tox.invitations.map { $0.friend }, [GroupInviteRequestTests.friendNumber])
    }

    func testAFriendWhoAsksIsNotInvitedIntoAPrivateGroup() throws {
        let bed = try makeBed()
        XCTAssertEqual(bed.tox.groupPrivacyState(forGroupNumber: bed.group, error: nil), .private)
        let (groups, tox) = try submanager(on: bed)

        try ask(groups, for: bed.group, in: bed)

        XCTAssertTrue(tox.invitations.isEmpty, "a friend who knew the chat id was invited into a private group")
    }

    /// OCTTox says public when toxcore cannot tell the privacy of the group: the request is refused then, as the
    /// desktop refuses it.
    func testAFriendIsNotInvitedWhenThePrivacyOfTheGroupCannotBeRead() throws {
        let bed = try makeBed()
        let group = try publicGroup(in: bed)
        let (groups, tox) = try submanager(on: bed)
        tox.privacyUnreadable = true

        try ask(groups, for: group, in: bed)

        XCTAssertTrue(tox.invitations.isEmpty, "a friend was invited into a group whose privacy is unknown")
    }

    /// The request for an invitation (184) right after a join, before the shared state of the group came: toxcore says
    /// public then, without an error (its own default): no invitation; once the state came, the public group answers.
    func testAFriendIsNotInvitedIntoAGroupWhoseSharedStateHasNotCome() throws {
        let bed = try makeBed()
        let group = try publicGroup(in: bed)
        let (groups, tox) = try submanager(on: bed)
        tox.unsynced = true

        try ask(groups, for: group, in: bed)
        XCTAssertTrue(tox.invitations.isEmpty, "a friend was invited into a group whose shared state has not come")

        tox.unsynced = false
        try ask(groups, for: group, in: bed)
        XCTAssertEqual(tox.invitations.map { $0.group }, [group])
    }

    /// The private group the friend asked for still lets a public group of the same profile be answered.
    func testARefusedRequestLeavesTheNextOneForAPublicGroupAnswered() throws {
        let bed = try makeBed()
        let group = try publicGroup(in: bed)
        let (groups, tox) = try submanager(on: bed)

        try ask(groups, for: bed.group, in: bed)
        try ask(groups, for: group, in: bed)

        XCTAssertEqual(tox.invitations.map { $0.group }, [group])
    }

    // MARK: - Helpers

    private func makeBed() throws -> GroupTestBed {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Private 184")
        self.bed = bed
        return bed
    }

    private func publicGroup(in bed: GroupTestBed) throws -> OCTToxGroupNumber {
        var error: NSError?
        let group = bed.tox.groupNew(with: .public, groupName: "Public 184", peerName: "AZ iOS", error: &error)
        if let error = error {
            throw error
        }
        XCTAssertNotEqual(group, kOCTToxGroupNumberFailure)
        XCTAssertEqual(bed.tox.groupPrivacyState(forGroupNumber: group, error: nil), .public)
        return group
    }

    private func submanager(on bed: GroupTestBed) throws -> (OCTSubmanagerGroupsImpl, InviteRequestTox) {
        let tox = InviteRequestTox(real: bed.tox)
        let dataSource = InviteRequestDataSource(tox: tox, realmManager: bed.realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        impl.setValue(dataSource, forKey: "dataSource")
        kept += [tox, dataSource, impl]
        return (impl, tox)
    }

    /// The packet's payload after its two bytes (184, version 1): the group's chat id.
    private func ask(_ groups: OCTSubmanagerGroupsImpl, for group: OCTToxGroupNumber, in bed: GroupTestBed) throws {
        let chatIdHex = try bed.tox.groupChatIdHex(forGroupNumber: group)
        let chatId = try XCTUnwrap(inviteRequestBytes(ofHex: chatIdHex))
        XCTAssertEqual(chatId.count, 32)
        groups.tox(bed.tox, friendGroupInviteRequestFromFriendNumber: GroupInviteRequestTests.friendNumber, chatIdData: chatId)
    }
}

private func inviteRequestBytes(ofHex hex: String) -> Data? {
    guard hex.count % 2 == 0 else {
        return nil
    }
    var bytes = [UInt8]()
    var index = hex.startIndex
    while index < hex.endIndex {
        let next = hex.index(index, offsetBy: 2)
        guard let byte = UInt8(hex[index..<next], radix: 16) else {
            return nil
        }
        bytes.append(byte)
        index = next
    }
    return Data(bytes)
}

/// Stands in for OCTTox: keeps the invitations the groups submanager asks toxcore to send (toxcore without a network
/// sends none), and can say that the privacy of a group is unknown, as OCTTox says it then (public, with an error).
/// Everything else goes to the bed's Tox.
private final class InviteRequestTox: NSObject {
    struct Invitation {
        let group: OCTToxGroupNumber
        let friend: OCTToxFriendNumber
    }

    var privacyUnreadable = false
    /// The shared state of the group has not come yet: toxcore gives it no name, and its own default privacy (public).
    var unsynced = false
    private(set) var invitations: [Invitation] = []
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

    @objc(groupInviteFriendWithGroupNumber:friendNumber:error:)
    func groupInviteFriend(groupNumber: OCTToxGroupNumber, friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> Bool {
        invitations.append(Invitation(group: groupNumber, friend: friendNumber))
        return true
    }

    @objc(groupPrivacyStateForGroupNumber:error:)
    func groupPrivacyState(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> OCTToxGroupPrivacyState {
        if privacyUnreadable {
            error?.pointee = NSError(domain: "InviteRequestTox", code: 1,
                                     userInfo: [NSLocalizedDescriptionKey: "Cannot query group privacy state"])
            return .public
        }
        return real.groupPrivacyState(forGroupNumber: groupNumber, error: error)
    }

    @objc(groupNameForGroupNumber:error:)
    func groupName(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        return unsynced ? "" : ((try? real.groupName(forGroupNumber: groupNumber)) ?? "")
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox.
private final class InviteRequestDataSource: NSObject {
    private let tox: InviteRequestTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: InviteRequestTox, realmManager: OCTRealmManager) {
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
