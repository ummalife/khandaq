// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 objcTox's part of docs/GROUP-SETTINGS.md version 2 (X-3) on iOS, on a Tox of the test's own (GroupTestBed):

 - Section 8: Leave and keep the history leaves the group in toxcore and keeps its chat, with its messages, as one we
   left: no group number, marked left, and nothing joins it again by itself (a read of its members, a start of the
   app); a join by its ID makes it ours again, the same chat; Delete takes it, its messages and its marks.
 - Section 6, rule 6, and section 3, rule 2: a group joined by its ID that no member answered has not synced: toxcore
   holds its own defaults (public, 100), so its privacy is not public, its limit is not known, and a read of its
   settings writes neither over what the profile has.
 - Section 7, rule 2: a member's mute is kept by their key: a peer number another member takes later takes nothing of
   it, the key under another number is muted, and a member toxcore does not list stays muted.
 - docs/DESIGN-group-mentions-hidden.md rule 6: a member muted in the group stays quiet in what the app tells, which
   finds the mute in the member's row under the id objcTox gives it.
 */
final class GroupLeaveSyncMuteTests: XCTestCase {
    private var bed: GroupTestBed?

    override func tearDown() {
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    // MARK: - Section 8

    func testLeaveAndKeepTheHistoryKeepsTheChatAndJoinsNothing() throws {
        let bed = try makeBed()
        try addTexts(3, to: bed)
        XCTAssertTrue(bed.groups.isGroupSynced(for: bed.chat))

        try bed.groups.leaveGroupKeepingHistory(in: bed.chat)

        XCTAssertFalse(bed.chat.isInvalidated, "the chat of a group left with its history went")
        XCTAssertEqual(bed.chat.groupNumber, -1)
        XCTAssertTrue(bed.groups.isGroupLeft(for: bed.chat))
        XCTAssertEqual(texts(in: bed), 3)
        XCTAssertEqual(bed.tox.groupNumbers().count, 0, "toxcore still has the group")

        // A read of its members and a start of the app join nothing.
        bed.groups.refreshPeers(for: bed.chat)
        try bed.restart()
        XCTAssertTrue(bed.groups.isGroupLeft(for: bed.chat), "the mark of a group left is not kept")
        bed.groups.refreshPeers(for: bed.chat)
        XCTAssertEqual(bed.tox.groupNumbers().count, 0, "a group left with its history was joined again by itself")
        XCTAssertEqual(bed.chat.groupNumber, -1)
    }

    func testAJoinByItsIdMakesTheGroupLeftOursAgainTheSameChat() throws {
        let bed = try makeBed()
        try addTexts(2, to: bed)
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)
        let chatId = bed.chat.uniqueIdentifier
        try bed.groups.leaveGroupKeepingHistory(in: bed.chat)

        var error: NSError?
        let number = bed.groups.joinGroup(withChatIdHex: chatIdHex, peerName: "AZ iOS", password: nil, error: &error)
        XCTAssertNil(error)
        XCTAssertNotEqual(number, kOCTToxGroupNumberFailure)

        let chat = try XCTUnwrap(bed.realmManager.chat(withGroupChatIdHex: chatIdHex))
        XCTAssertEqual(chat.uniqueIdentifier, chatId, "joined again, the group came as a new chat")
        XCTAssertFalse(bed.groups.isGroupLeft(for: chat))
        XCTAssertGreaterThanOrEqual(chat.groupNumber, 0)
        XCTAssertEqual(texts(in: bed), 2)
    }

    func testDeleteOfAGroupLeftTakesItsChatAndItsMarks() throws {
        let bed = try makeBed()
        try addTexts(2, to: bed)
        let chatId = bed.chat.uniqueIdentifier
        let key = String(repeating: "AB", count: 32)
        bed.groups.setGroupMemberMuted(true, publicKeyHex: key, for: bed.chat)
        try bed.groups.leaveGroupKeepingHistory(in: bed.chat)

        bed.groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: false)

        XCTAssertTrue(bed.chat.isInvalidated, "the chat stayed")
        XCTAssertNil(bed.realmManager.ngcValue(forKey: "kqgroupleft:" + (chatId ?? "")))
        XCTAssertNil(bed.realmManager.ngcValue(forKey: "kqgroupmuted:" + (chatId ?? "")))
    }

    // MARK: - Section 6, rule 6

    func testAGroupJoinedByItsIdThatNobodyAnsweredHasNoPrivacyNorLimit() throws {
        let bed = try makeBed()
        // The group of another Tox of the test's own, offline: nobody answers the join.
        let other = try GroupTestBed.makeTox(savedData: nil)
        var error: NSError?
        let theirs = other.groupNew(with: .public, groupName: "Somebody else's", peerName: "Founder", error: &error)
        XCTAssertNil(error)
        let chatIdHex = try other.groupChatIdHex(forGroupNumber: theirs).uppercased()
        let number = bed.groups.joinGroup(withChatIdHex: chatIdHex, peerName: "AZ iOS", password: nil, error: &error)
        XCTAssertNotEqual(number, kOCTToxGroupNumberFailure, "\(String(describing: error))")
        let chat = try XCTUnwrap(bed.realmManager.chat(withGroupChatIdHex: chatIdHex))
        // toxcore's own defaults before the shared state comes.
        XCTAssertEqual(bed.tox.groupPrivacyState(forGroupNumber: number, error: nil), .public)
        XCTAssertEqual(bed.tox.groupPeerLimit(forGroupNumber: number, error: nil), 100)

        XCTAssertFalse(bed.groups.isGroupSynced(for: chat))
        XCTAssertEqual(bed.groups.groupPrivacyState(for: chat, error: nil), .private, "a privacy toxcore cannot hold yet")
        XCTAssertEqual(bed.groups.knownGroupPeerLimit(for: chat), 0, "toxcore's 100 taken for the group's limit")

        // What the profile says of who can join stays, and no limit is written.
        bed.realmManager.update(.private, for: chat)
        bed.groups.refreshGroupMetadata(for: chat)
        XCTAssertEqual(chat.groupPrivacyState, Int32(OCTToxGroupPrivacyState.private.rawValue),
                       "toxcore's default public written over the group's")
        XCTAssertEqual(chat.groupPeerLimit, 0, "toxcore's default limit written as the group's")

        // The group of the bed has synced: its own.
        XCTAssertTrue(bed.groups.isGroupSynced(for: bed.chat))
        XCTAssertEqual(bed.groups.knownGroupPeerLimit(for: bed.chat), Int32(bed.tox.groupPeerLimit(forGroupNumber: bed.group, error: nil)))
        withExtendedLifetime(other) {}
    }

    // MARK: - Section 7, rule 2

    func testAMuteFollowsTheKeyNotThePeerNumber() throws {
        let bed = try makeBed()
        let amina = String(repeating: "a1", count: 32)
        let bilal = String(repeating: "b2", count: 32)
        let omar = String(repeating: "c3", count: 32)
        store([(3, amina), (4, bilal)], in: bed)
        bed.groups.setGroupMemberMuted(true, publicKeyHex: amina.uppercased(), for: bed.chat)
        XCTAssertEqual(silent(bed), [3: true, 4: false])

        // Amina comes back under another number, and Omar takes hers.
        store([(3, omar), (5, amina), (4, bilal)], in: bed)
        XCTAssertEqual(silent(bed), [3: false, 4: false, 5: true], "the mute stayed with the number")

        // Amina is not listed: still muted, and back under a number, muted again.
        store([(4, bilal)], in: bed)
        XCTAssertTrue(bed.groups.isGroupMemberMuted(withPublicKeyHex: amina, in: bed.chat))
        store([(4, bilal), (7, amina)], in: bed)
        XCTAssertEqual(silent(bed), [4: false, 7: true])

        bed.groups.setGroupMemberMuted(false, publicKeyHex: amina, for: bed.chat)
        XCTAssertFalse(bed.groups.isGroupMemberMuted(withPublicKeyHex: amina, in: bed.chat))
        XCTAssertEqual(silent(bed), [4: false, 7: false])
    }

    /// A mute made by the peer number before this version stays, by the key the row has.
    func testAMuteKeptByThePeerNumberBeforeIsTakenByItsKey() throws {
        let bed = try makeBed()
        let amina = String(repeating: "a1", count: 32)
        store([(3, amina)], in: bed)
        // The app's copy of the class, as Realm takes it: set by key.
        bed.realmManager.update(try XCTUnwrap(peer(3, in: bed))) { object in
            (object as AnyObject).setValue(true, forKey: "peerNotificationsSilent")
        }
        XCTAssertTrue(bed.groups.isGroupMemberMuted(withPublicKeyHex: amina, in: bed.chat))

        store([(6, amina)], in: bed)
        XCTAssertEqual(silent(bed), [6: true])
    }

    // MARK: - The notifications (docs/DESIGN-group-mentions-hidden.md rule 6)

    /// A text of a member muted in the group makes no notification or band, and another member's does: the
    /// notifications find the mute in the member's row, which objcTox keeps under "<chat>:<peer>" ("%@:%u").
    func testAMutedMembersTextIsQuietInWhatTheAppTells() throws {
        let bed = try makeBed()
        let amina = String(repeating: "a1", count: 32)
        let bilal = String(repeating: "b2", count: 32)
        store([(3, amina), (4, bilal)], in: bed)
        bed.groups.setGroupMemberMuted(true, publicKeyHex: amina, for: bed.chat)
        let objects = OCTSubmanagerObjectsMock(realm: bed.realmManager.realm)
        let chatId = try XCTUnwrap(bed.chat.uniqueIdentifier)
        let aminasRow = String(format: "%@:%u", chatId, UInt32(3))
        XCTAssertNotNil(objects.object(withUniqueIdentifier: aminasRow, for: .groupPeer),
                        "objcTox keeps the member's row under another id")
        let notifications = NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects)

        for (peerId, muted) in [(UInt32(3), true), (UInt32(4), false)] {
            let text = try XCTUnwrap(bed.realmManager.addGroupMessage(withText: "Salam", type: .normal, chat: bed.chat,
                                                                     peerId: peerId, peerName: "Member \(peerId)",
                                                                     messageId: OCTToxMessageId(peerId)))
            XCTAssertEqual(notifications.tellsOf(message: text), !muted,
                           muted ? "the muted member's text tells of itself" : "another member's text tells of nothing")
        }
    }

    // MARK: - Helpers

    private func makeBed() throws -> GroupTestBed {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Left with its history")
        self.bed = bed
        return bed
    }

    private func addTexts(_ count: Int, to bed: GroupTestBed) throws {
        for index in 0..<count {
            _ = try XCTUnwrap(bed.realmManager.addGroupMessage(withText: "Text \(index)", type: .normal, chat: bed.chat,
                                                               peerId: 7, peerName: "Amina", messageId: OCTToxMessageId(index + 1)))
        }
    }

    private func texts(in bed: GroupTestBed) -> Int {
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText != nil", bed.chat.uniqueIdentifier)
        guard let messageClass = NSClassFromString("OCTMessageAbstract"),
              let results = bed.realmManager.objects(with: messageClass, predicate: predicate) else {
            return 0
        }
        return Int(results.count)
    }

    private func store(_ peers: [(UInt32, String)], in bed: GroupTestBed) {
        let entries: [[String: Any]] = peers.map { ["peerId": NSNumber(value: $0.0), "name": "Member \($0.0)",
                                                    "role": NSNumber(value: OCTToxGroupRole.user.rawValue),
                                                    "peerPublicKeyHex": $0.1, "online": NSNumber(value: true)] }
        _ = bed.realmManager.storeGroupPeers(entries, for: bed.chat, peerCount: Int32(peers.count + 1), seenAt: 0)
    }

    private func peer(_ peerId: UInt32, in bed: GroupTestBed) -> OCTGroupPeer? {
        return bed.realmManager.groupPeer(for: bed.chat, peerId: peerId)
    }

    /// Whether the row of each peer number of the chat says it is muted.
    private func silent(_ bed: GroupTestBed) -> [UInt32: Bool] {
        var out: [UInt32: Bool] = [:]
        guard let peers = bed.groups.peers(for: bed.chat) else {
            return out
        }
        // Read by key: the rows are of the app's copy of the class, not the test bundle's.
        for index in 0..<peers.count {
            let peer = peers.object(at: index) as AnyObject
            guard let id = peer.value(forKey: "peerId") as? Int32, let muted = peer.value(forKey: "peerNotificationsSilent") as? Bool else {
                continue
            }
            out[UInt32(bitPattern: id)] = muted
        }
        return out
    }
}
