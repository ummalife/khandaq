// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import ObjectiveC
import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 10.2 and rule 5): the founder's word in objcTox's groups submanager,
 with a profile of the test's own (GroupTestBed) and a stand-in for Tox (FounderTox: toxcore's friends and their
 lossless packets, and the peers of the group, we a moderator). A friend's packet 162 of why 06 is asked about by member
 proof, of the founder that toxcore lists; member proof's yes makes it stand, its no and the friend gone offline take it
 away; a why 08 is told on the main thread once what runs there is done; a peer that joins asks about a word that waited
 for its founder; a group left and a group deleted take the word. And the app's rule and objcTox's agree on what a
 moderator may give (rule 5).
 */
final class GroupFounderWordStoreTests: XCTestCase {
    static let selfKey = String(repeating: "5E", count: 32)
    static let founderKey = String(repeating: "88", count: 32)
    static let memberKey = String(repeating: "44", count: 32)
    static let f = GroupFounderWordTests.f
    static let fn: OCTToxFriendNumber = 5

    private var bed: GroupTestBed?
    private var dataSource: FounderDataSource?
    private var groups: OCTSubmanagerGroupsImpl?

    override func tearDown() {
        groups = nil
        dataSource = nil
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    func testAFriendsWordStandsOnMemberProofsYesAndGoesWithItsNoAndTheFriendGoneOffline() throws {
        let (bed, tox, groups, friend) = try start()
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        let subject = try XCTUnwrap(OCTGroupMemberProof.subject(chatIdHex: chatIdHex, memberPublicKeyHex: Self.founderKey))

        groups.tox(tox, friendFounderPacket: try word(bed), friendNumber: Self.fn)
        XCTAssertEqual(tox.questions.map { $0.friendNumber }, [Self.fn], "member proof asked nothing of the friend")
        XCTAssertEqual(tox.questions.first?.subject, subject, "not about the founder toxcore lists")
        XCTAssertFalse(groups.groupFounderWord.stands(chatId: chatIdHex))

        groups.tox(tox, friendMemberProofPacket: OCTGroupMemberProofPacket(why: .yes, subject: subject), friendNumber: Self.fn)
        XCTAssertTrue(groups.groupFounderWord.stands(chatId: chatIdHex.lowercased()), "the yes made nothing stand")
        groups.friendConnectionStatusChange(Notification(name: Notification.Name("FounderWordFriendWent"), object: friend))
        XCTAssertFalse(groups.groupFounderWord.stands(chatId: chatIdHex), "the friend gone offline left the word")

        groups.tox(tox, friendFounderPacket: try word(bed), friendNumber: Self.fn)
        groups.tox(tox, friendMemberProofPacket: OCTGroupMemberProofPacket(why: .no, subject: subject), friendNumber: Self.fn)
        groups.groupFounderWord.answered(contact: Self.f, subject: subject, yes: true)
        XCTAssertFalse(groups.groupFounderWord.stands(chatId: chatIdHex), "the no left the word")

        // A question about a member is no answer.
        groups.tox(tox, friendFounderPacket: try word(bed), friendNumber: Self.fn)
        groups.tox(tox, friendMemberProofPacket: OCTGroupMemberProofPacket(why: .question, subject: subject), friendNumber: Self.fn)
        XCTAssertFalse(groups.groupFounderWord.stands(chatId: chatIdHex))
    }

    func testAWhy08IsToldOnTheMainThreadOnceWhatRunsThereIsDone() throws {
        let (bed, tox, groups, _) = try start()
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        try stand(bed, tox, groups)

        let told = expectation(description: "the answer of the founder")
        var outcomes: [OCTGroupFounderWordOutcome] = []
        groups.groupFounderWord.ask(chatId: chatIdHex, member: Self.memberKey, role: OCTToxGroupRole.moderator.rawValue) {
            XCTAssertTrue(Thread.isMainThread)
            outcomes.append($0)
            told.fulfill()
        }
        let asked = OCTGroupModeration.readProof(try XCTUnwrap(tox.lossless.last).packet)
        XCTAssertEqual(asked.why, OCTGroupModerationWhy.roleAsk.rawValue)
        XCTAssertEqual(asked.member, OCTNewMemberHistory.data(hex: Self.memberKey))
        groups.tox(tox, friendFounderPacket: OCTGroupModeration.resultPacket(nonce: asked.nonce, result: 0), friendNumber: Self.fn)
        XCTAssertTrue(outcomes.isEmpty, "told before what runs on the main thread was done")
        wait(for: [told], timeout: 5)
        XCTAssertEqual(outcomes, [.done])
    }

    func testAPeerThatJoinsAsksAboutAWordThatWaitedForItsFounder() throws {
        let (bed, tox, groups, _) = try start()
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        tox.founderListed = false
        groups.tox(tox, friendFounderPacket: try word(bed), friendNumber: Self.fn)
        XCTAssertTrue(tox.questions.isEmpty, "asked about no founder")

        tox.founderListed = true
        groups.tox(tox, groupPeerJoinWithGroupNumber: bed.group, peerId: 4)
        XCTAssertEqual(tox.questions.map { $0.friendNumber }, [Self.fn], "the join of the founder asked nothing")
        XCTAssertEqual(tox.questions.first?.subject,
                       OCTGroupMemberProof.subject(chatIdHex: chatIdHex, memberPublicKeyHex: Self.founderKey))
    }

    func testAGroupLeftTakesTheWord() throws {
        let (bed, tox, groups, _) = try start()
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        try stand(bed, tox, groups)
        try (groups as AnyObject as! OCTSubmanagerGroups).leaveGroupKeepingHistory(in: bed.chat)
        XCTAssertFalse(groups.groupFounderWord.stands(chatId: chatIdHex), "a group left kept its word")
    }

    func testAGroupDeletedTakesTheWord() throws {
        let (bed, tox, groups, _) = try start()
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        try stand(bed, tox, groups)
        (groups as AnyObject as! OCTSubmanagerGroups).removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: false)
        XCTAssertTrue(bed.chat.isInvalidated)
        XCTAssertFalse(groups.groupFounderWord.stands(chatId: chatIdHex), "a group deleted kept its word")
    }

    /// The manager hands toxcore's call to the submanager that answers it, among the optional methods of the delegate.
    func testTheFoundersPacketIsAMethodOfTheDelegateOfTox() {
        let description = protocol_getMethodDescription(OCTToxDelegate.self,
                                                        #selector(OCTToxDelegate.tox(_:friendFounderPacket:friendNumber:)),
                                                        false, true)
        XCTAssertNotNil(description.name)
    }

    /// Rule 5: what objcTox lets a member give is what the app's menus offer, but for the founder's giving the role a
    /// member has, which no screen offers.
    func testTheAppAndObjcToxAgreeOnWhoMayGiveWhichRole() {
        let roles: [OCTToxGroupRole] = [.founder, .moderator, .user, .observer]
        for actor in roles {
            for target in roles {
                for role in roles {
                    let objcTox = OCTSubmanagerGroupsImpl.canSetPeerRole(role, peerRole: target, selfRole: actor, isSelfPeer: false)
                    let app = AirGroupRoles.canSet(role, on: target, by: actor)
                    let what = "\(actor.rawValue): \(target.rawValue) to \(role.rawValue)"
                    if actor == .founder && role == target && target != .founder {
                        XCTAssertTrue(objcTox && !app, what)
                    }
                    else {
                        XCTAssertEqual(objcTox, app, what)
                    }
                }
            }
        }
    }

    // MARK: - The bed

    private func start() throws -> (GroupTestBed, FounderTox, OCTSubmanagerGroupsImpl, OCTFriend) {
        let bed = try GroupTestBed(peerName: "This phone")
        self.bed = bed
        let members = MembersTox(real: bed.tox, selfKey: Self.selfKey, peers: [
            MembersTox.Peer(peerId: 2, key: Self.memberKey, name: "Member", role: .user, online: true),
            MembersTox.Peer(peerId: 4, key: Self.founderKey, name: "Founder", role: .founder, online: true),
        ])
        let photo = PhotoTox(members: members, real: bed.tox, selfKey: Self.selfKey, selfRole: .moderator)
        let tox = FounderTox(photo: photo, selfKey: Self.selfKey)
        tox.friends[Self.fn] = Self.f
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Founder's phone"
        friend.publicKey = Self.f
        friend.friendNumber = Self.fn
        friend.capabilities2 = ""
        bed.realmManager.add(friend)
        let dataSource = FounderDataSource(tox: tox, photo: photo, realmManager: bed.realmManager)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        groups.setValue(dataSource, forKey: "dataSource")
        self.dataSource = dataSource
        self.groups = groups
        return (bed, tox, groups, friend)
    }

    private func word(_ bed: GroupTestBed) throws -> Data {
        return OCTGroupModeration.wordPacket(chatId: try XCTUnwrap(OCTNewMemberHistory.data(hex: try XCTUnwrap(bed.chat.groupChatIdHex))),
                                             admin: 1)
    }

    /// The friend's word stands: given and confirmed by member proof.
    private func stand(_ bed: GroupTestBed, _ tox: FounderTox, _ groups: OCTSubmanagerGroupsImpl,
                       file: StaticString = #filePath, line: UInt = #line) throws {
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        let subject = try XCTUnwrap(OCTGroupMemberProof.subject(chatIdHex: chatIdHex, memberPublicKeyHex: Self.founderKey))
        groups.tox(tox, friendFounderPacket: try word(bed), friendNumber: Self.fn)
        groups.tox(tox, friendMemberProofPacket: OCTGroupMemberProofPacket(why: .yes, subject: subject), friendNumber: Self.fn)
        XCTAssertTrue(groups.groupFounderWord.stands(chatId: chatIdHex), file: file, line: line)
    }
}

/// Stands in for OCTTox where the founder's word meets it: toxcore's friends and their lossless packets, and the peers
/// of the group, we a moderator (peer 0), with its founder while the test lists one. Everything else goes to PhotoTox.
final class FounderTox: NSObject {
    struct Sent {
        let friendNumber: OCTToxFriendNumber
        let packet: Data
    }

    private let photo: PhotoTox
    private let selfKey: String
    var friends: [OCTToxFriendNumber: String] = [:]
    /// Whether toxcore lists the founder (peer 4).
    var founderListed = true
    private(set) var lossless: [Sent] = []

    init(photo: PhotoTox, selfKey: String) {
        self.photo = photo
        self.selfKey = selfKey
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return photo
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || photo.responds(to: aSelector)
    }

    /// Member proof's questions among the packets that went, with their subjects.
    var questions: [(friendNumber: OCTToxFriendNumber, subject: Data)] {
        return lossless.compactMap { sent in
            guard let proof = GroupFounderWordTests.proof(sent.packet), proof.why == .question else {
                return nil
            }
            return (sent.friendNumber, proof.subject)
        }
    }

    private var listed: [(peerId: UInt32, key: String, role: OCTToxGroupRole)] {
        var peers: [(peerId: UInt32, key: String, role: OCTToxGroupRole)] = [
            (0, selfKey, .moderator), (2, GroupFounderWordStoreTests.memberKey, .user),
        ]
        if founderListed {
            peers.append((4, GroupFounderWordStoreTests.founderKey, .founder))
        }
        return peers
    }

    @objc(groupPeersForGroupNumber:error:)
    func groupPeers(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> [NSDictionary] {
        return listed.map {
            ["peerId": NSNumber(value: $0.peerId), "name": "Peer \($0.peerId)", "role": NSNumber(value: $0.role.rawValue)]
        }
    }

    @objc(groupPeerPublicKeyHexForGroupNumber:peerId:error:)
    func groupPeerPublicKeyHex(groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> String? {
        return listed.first { $0.peerId == peerId }?.key
    }

    @objc(publicKeyFromFriendNumber:error:)
    func publicKey(fromFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return friends[friendNumber]
    }

    @objc(friendNumberWithPublicKey:error:)
    func friendNumber(withPublicKey publicKey: String, error: NSErrorPointer) -> OCTToxFriendNumber {
        if let number = friends.first(where: { $0.value.caseInsensitiveCompare(publicKey) == .orderedSame })?.key {
            return number
        }
        error?.pointee = NSError(domain: "FounderTox", code: 1, userInfo: nil)
        return kOCTToxFriendNumberFailure
    }

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        lossless.append(Sent(friendNumber: friendNumber, packet: bytes))
        return true
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with FounderTox.
final class FounderDataSource: NSObject {
    private let tox: FounderTox
    private let photo: PhotoTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: FounderTox, photo: PhotoTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.photo = photo
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return photo.connected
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

    /// No file storage: a group deleted here has no folder of files to take.
    @objc func managerGetFileStorage() -> NSObject? {
        return nil
    }
}
