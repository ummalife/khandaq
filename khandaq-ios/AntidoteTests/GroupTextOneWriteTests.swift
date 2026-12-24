// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 48): a member's text goes into its group's chat in one write transaction: the row, its author's key in
 lower case and the chat's last message and time. objcTox wrote the row, then its chat, then the key, and the text
 waited for each of the three. The key is found as before: the one toxcore gives for the peer, else the one the members
 of the group kept for its number, else none. A text of ours goes in one write too, with no key. The write transactions
 are counted as RealmWrites counts them, on the groups submanager of objcTox with a profile of the test's own
 (GroupTestBed) and a stand-in for Tox (MembersTox), as toxcore hands it a text.
 */
final class GroupTextOneWriteTests: XCTestCase {
    /// The keys of the members, 64 hex digits each, in upper case as OCTTox gives them.
    private static let aminaKey = String(repeating: "A1B2", count: 16)
    private static let yusufKey = String(repeating: "C3D4", count: 16)
    /// Amina, whom toxcore lists.
    private static let aminaPeer: UInt32 = 9
    /// Yusuf, whom toxcore no longer lists as his text comes; the members of the group still keep him.
    private static let yusufPeer: UInt32 = 11
    /// Karim, whom neither toxcore nor the members of the group know.
    private static let karimPeer: UInt32 = 13

    private var bed: GroupTestBed?
    private var tox: MembersTox?
    private var groups: OCTSubmanagerGroupsImpl?
    /// The stand-in for Tox, the data source (the submanager holds it weakly) and the submanager.
    private var kept: [AnyObject] = []
    private var writes: RealmWrites?

    override func setUpWithError() throws {
        try super.setUpWithError()
        let bed = try GroupTestBed(peerName: "This phone")
        self.bed = bed
        let tox = MembersTox(real: bed.tox, selfKey: String(repeating: "5E", count: 32), peers: [
            MembersTox.Peer(peerId: Self.aminaPeer, key: Self.aminaKey, name: "Amina", role: .user, online: true),
        ])
        let source = OneWriteSource(tox: tox, realmManager: bed.realmManager)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(source, forKey: "dataSource")
        self.tox = tox
        self.groups = groups
        kept = [tox, source, groups]
    }

    override func tearDown() {
        writes?.remove()
        writes = nil
        groups = nil
        tox = nil
        kept = []
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    /// A text of a member is one write: the row with its author's key in lower case, and its chat's last message and
    /// time. So is the next one.
    func testATextOfAMemberIsOneWriteWithItsAuthorsKeyAndItsChat() throws {
        let chat = try XCTUnwrap(bed).chat
        let writes = try counting()

        try receive("Salam", id: 0x0C01, from: Self.aminaPeer)
        XCTAssertEqual(writes.count, 1, "a member's text, its author's key and its chat did not go in in one write")
        let first = try XCTUnwrap(try text("Salam"), "the text of the member is not in the chat")
        XCTAssertEqual(first.groupPrivatePeerPubkey, Self.aminaKey.lowercased(),
                       "the row does not keep its author's key in lower case")
        XCTAssertEqual(first.messageText?.groupPeerName, "Amina")
        XCTAssertEqual(first.messageText?.messageId, 0x0C01)
        XCTAssertEqual(first.groupSenderPeerId, Int32(Self.aminaPeer))
        XCTAssertEqual(first.messageText?.isDelivered, false)
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, first.uniqueIdentifier,
                       "the chat's last message is not the text")
        XCTAssertEqual(chat.lastActivityDateInterval, first.dateInterval, "the chat's time is not the text's")

        writes.count = 0
        try receive("How are you?", id: 0x0C02, from: Self.aminaPeer)
        XCTAssertEqual(writes.count, 1, "the second text of the member did not go in in one write")
        let second = try XCTUnwrap(try text("How are you?"), "the second text of the member is not in the chat")
        XCTAssertEqual(second.groupPrivatePeerPubkey, Self.aminaKey.lowercased())
        XCTAssertEqual(try texts().count, 2)
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, second.uniqueIdentifier,
                       "the chat's last message is not the second text")
        XCTAssertEqual(chat.lastActivityDateInterval, second.dateInterval, "the chat's time is not the second text's")
    }

    /// Texts of a member one after another, as a group that talks gets them: a write each. The time a text takes to be
    /// stored is printed, to set against the three writes each took before.
    func testTextsOfAMemberOneAfterAnotherAreAWriteEach() throws {
        let chat = try XCTUnwrap(bed).chat
        let count = 100
        let writes = try counting()

        let started = CACurrentMediaTime()
        for index in 0 ..< count {
            try receive("Text \(index)", id: 0x0D00 + UInt32(index), from: Self.aminaPeer)
        }
        let seconds = CACurrentMediaTime() - started
        print("T48 ios \(count) texts of a member of a group: \(writes.count) writes, "
              + "\(String(format: "%.2f", seconds * 1000 / Double(count))) ms a text")

        XCTAssertEqual(writes.count, count, "the texts of the member did not go in in a write each")
        XCTAssertEqual(try texts().count, count, "not every text of the member is in the chat")
        XCTAssertEqual(chat.lastMessage?.messageText?.text, "Text \(count - 1)",
                       "the chat's last message is not the member's last text")
        XCTAssertEqual(chat.lastMessage?.groupPrivatePeerPubkey, Self.aminaKey.lowercased())
    }

    /// A member toxcore no longer lists as their text comes: the key the members of the group kept for that number, in
    /// lower case, in the same one write.
    func testAKeyToxcoreDidNotGiveIsTheOneTheMembersOfTheGroupKept() throws {
        let bed = try XCTUnwrap(self.bed)
        let chatId = try XCTUnwrap(bed.chat.uniqueIdentifier)
        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        // Keyed as objcTox keys a member of a group: by the chat and the number (-groupPeerForChat:peerId:).
        peer.uniqueIdentifier = "\(chatId):\(Self.yusufPeer)"
        peer.chatUniqueIdentifier = chatId
        peer.peerId = Int32(Self.yusufPeer)
        peer.peerName = "Yusuf"
        peer.peerPublicKeyHex = Self.yusufKey
        bed.realmManager.add(peer)
        let writes = try counting()

        try receive("Wa alaykum salam", id: 0x0C03, from: Self.yusufPeer)
        XCTAssertEqual(writes.count, 1, "the text of a member toxcore did not list did not go in in one write")
        let row = try XCTUnwrap(try text("Wa alaykum salam"), "the text of the member is not in the chat")
        XCTAssertEqual(row.groupPrivatePeerPubkey, Self.yusufKey.lowercased(),
                       "the row does not keep the key the members of the group kept, in lower case")
        XCTAssertEqual(bed.chat.lastMessage?.uniqueIdentifier, row.uniqueIdentifier)
        XCTAssertEqual(bed.chat.lastActivityDateInterval, row.dateInterval)
    }

    /// A member nobody knows: the row keeps no key, as before, and goes in with its chat in one write.
    func testATextOfAMemberNobodyKnowsKeepsNoKeyAsBefore() throws {
        let chat = try XCTUnwrap(bed).chat
        let writes = try counting()

        try receive("Who is here?", id: 0x0C04, from: Self.karimPeer)
        XCTAssertEqual(writes.count, 1, "the text of an unknown member and its chat did not go in in one write")
        let row = try XCTUnwrap(try text("Who is here?"), "the text of the unknown member is not in the chat")
        XCTAssertTrue((row.groupPrivatePeerPubkey ?? "").isEmpty, "a row of nobody's key keeps one")
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, row.uniqueIdentifier)
        XCTAssertEqual(chat.lastActivityDateInterval, row.dateInterval)
    }

    /// A text of ours as objcTox stores one toxcore took (peer 0): one write with its chat, delivered, and no key.
    func testATextOfOursIsOneWriteWithNoKey() throws {
        let bed = try XCTUnwrap(self.bed)
        let writes = try counting()

        let row = try XCTUnwrap(bed.realmManager.addGroupMessage(withText: "See you at six", type: .normal,
                                                                 chat: bed.chat, peerId: 0, peerName: nil,
                                                                 messageId: 0x0C05))
        XCTAssertEqual(writes.count, 1, "a text of ours and its chat did not go in in one write")
        XCTAssertTrue((row.groupPrivatePeerPubkey ?? "").isEmpty, "a text of ours keeps a key")
        XCTAssertEqual(row.messageText?.isDelivered, true)
        XCTAssertEqual(row.groupSenderPeerId, 0)
        XCTAssertEqual(bed.chat.lastMessage?.uniqueIdentifier, row.uniqueIdentifier,
                       "the chat's last message is not the text of ours")
        XCTAssertEqual(bed.chat.lastActivityDateInterval, row.dateInterval)
    }

    // MARK: - Helpers

    /// The write transactions of every profile from now on.
    private func counting() throws -> RealmWrites {
        let writes = try XCTUnwrap(RealmWrites(), "no write transaction to count")
        self.writes = writes
        return writes
    }

    /// A text of `peer` to the group, as toxcore hands one to the submanager.
    private func receive(_ words: String, id: UInt32, from peer: UInt32) throws {
        let bed = try XCTUnwrap(self.bed)
        try XCTUnwrap(groups).tox(try XCTUnwrap(tox), groupMessage: words, type: .normal, groupNumber: bed.group,
                                  peerId: peer, messageId: id)
    }

    /// The text of the chat with `words`.
    private func text(_ words: String) throws -> OCTMessageAbstract? {
        return try texts().first { $0.messageText?.text == words }
    }

    /// The texts of the group's chat, in the order they came.
    private func texts() throws -> [OCTMessageAbstract] {
        let bed = try XCTUnwrap(self.bed)
        let found = try XCTUnwrap(bed.realmManager.objects(
            with: try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self),
            predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText != nil",
                                   bed.chat.uniqueIdentifier)))
        let rows = (0 ..< found.count).map {
            unsafeBitCast(found.object(at: $0) as AnyObject, to: OCTMessageAbstract.self)
        }
        return rows.sorted { $0.dateInterval < $1.dateInterval }
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox.
private final class OneWriteSource: NSObject {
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
