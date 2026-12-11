// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 When the members of a group do not let us in (parity GRP-05, docs/GROUP-SETTINGS.md section 4). toxcore answers a join
 with PEER_LIMIT or INVALID_PASSWORD and leaves the group disconnected. iOS told every refusal of a full group or of a
 wrong password, and the group maintenance reconnected the group every 90 s, to be refused and told again; any other
 refusal was tried four times within 25 s and told after them. Now, as on the desktop: a refusal is never answered with
 a reconnect at once, the person is told once for each reason, a wrong password of a group this device was never in is
 not tried again by itself, and any other refusal is tried again after 20 s, 1 min, 3 min and then every 10 min.

 The runs of refusals are the vectors of tools/groups/group_settings_vectors.json (refusal_cases), read where the
 repository keeps them; the submanager's part goes through objcTox's own delegate methods on a Tox of the test's own
 (GroupTestBed) behind a stand-in that says the group is disconnected and counts the reconnects.
 */
final class GroupJoinRefusalTests: XCTestCase {
    private static let chatIdHex = String(repeating: "5a", count: 32)

    private var bed: GroupTestBed?
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    // MARK: - The rules, by the vectors

    func testTheWaitsAreThoseOfTheContract() throws {
        let constants = try XCTUnwrap(try vectors()["constants"] as? [String: Any])
        let seconds = try XCTUnwrap(constants["retry_seconds"] as? [Int])
        XCTAssertEqual(OCTGroupJoinRefusals.retryDelaysMs().map { $0.intValue / 1000 }, seconds)
        XCTAssertEqual(seconds, [20, 60, 180, 600])
    }

    /// Each run of refusals of the vectors: whether each refusal is told, and the wait before the next try (none for a
    /// wrong password of a group this device was never in). Each refusal after the first comes at the try after the
    /// wait before it.
    func testTheRunsOfRefusalsOfTheVectors() throws {
        let cases = try XCTUnwrap(try vectors()["refusal_cases"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 8)
        for item in cases {
            let id = try XCTUnwrap(item["id"] as? String)
            let reasons = try XCTUnwrap(item["reasons"] as? [String], id)
            let member = try XCTUnwrap(item["member"] as? Bool, id)
            let expect = try XCTUnwrap(item["expect"] as? [String: Any], id)
            let expectedTold = try XCTUnwrap(expect["told"] as? [Bool], id)
            let expectedWaits = try XCTUnwrap(expect["wait_seconds"] as? [Any], id).map { $0 as? Int }

            let refusals = OCTGroupJoinRefusals()
            var now: Int64 = 5_000_000
            var told = [Bool]()
            var waits = [Int?]()
            for reason in reasons {
                told.append(refusals.note(chatIdHex: GroupJoinRefusalTests.chatIdHex, reason: try refusal(reason, id),
                                          member: member, nowMs: now))
                XCTAssertTrue(refusals.holds(chatIdHex: GroupJoinRefusalTests.chatIdHex), id)
                let due = refusals.dueMs(chatIdHex: GroupJoinRefusalTests.chatIdHex)
                waits.append(due < 0 ? nil : Int((due - now) / 1000))
                if due >= 0 {
                    XCTAssertEqual(refusals.takeDue(atMs: due - 1), [], id)
                    now = due
                    XCTAssertEqual(refusals.takeDue(atMs: now), [GroupJoinRefusalTests.chatIdHex], id)
                } else {
                    XCTAssertEqual(refusals.takeDue(atMs: now + 86_400_000), [], "\(id): a held password was tried")
                }
            }
            XCTAssertEqual(told, expectedTold, id)
            XCTAssertEqual(waits, expectedWaits, id)
        }
    }

    /// A try that nobody answers waits the longest before the next; the groups are given sorted, in any case of hex.
    func testATryNobodyAnswersWaitsTenMinutes() {
        let refusals = OCTGroupJoinRefusals()
        let first = String(repeating: "B1", count: 32)
        let second = String(repeating: "a0", count: 32)
        XCTAssertTrue(refusals.note(chatIdHex: first, reason: .peerLimit, member: false, nowMs: 1_000))
        XCTAssertTrue(refusals.note(chatIdHex: second, reason: .unknown, member: true, nowMs: 2_000))
        XCTAssertEqual(refusals.nextDueMs(), 21_000)
        XCTAssertEqual(refusals.takeDue(atMs: 22_000), [second, first.lowercased()])
        XCTAssertEqual(refusals.dueMs(chatIdHex: first), 622_000)
        XCTAssertEqual(refusals.dueMs(chatIdHex: second.uppercased()), 622_000)
        XCTAssertEqual(refusals.times(chatIdHex: first), 1)
        XCTAssertEqual(refusals.takeDue(atMs: 621_999), [])
    }

    /// The group connects, is left, is joined again by the person, or an invitation to it is taken: the refusals from
    /// before are gone, and the next one is told again.
    func testAForgottenGroupIsToldAgain() {
        let refusals = OCTGroupJoinRefusals()
        let group = GroupJoinRefusalTests.chatIdHex
        XCTAssertTrue(refusals.note(chatIdHex: group, reason: .invalidPassword, member: false, nowMs: 0))
        XCTAssertEqual(refusals.nextDueMs(), -1)
        XCTAssertFalse(refusals.note(chatIdHex: group.uppercased(), reason: .invalidPassword, member: false, nowMs: 10))
        refusals.forget(chatIdHex: group.uppercased())
        XCTAssertFalse(refusals.holds(chatIdHex: group))
        XCTAssertEqual(refusals.times(chatIdHex: group), 0)
        XCTAssertEqual(refusals.dueMs(chatIdHex: group), -1)
        XCTAssertTrue(refusals.note(chatIdHex: group, reason: .invalidPassword, member: false, nowMs: 20))
    }

    // MARK: - The groups submanager

    /// A full group is told once, however often its members refuse us.
    func testAFullGroupIsToldOnceForARunOfRefusals() throws {
        let (groups, tox, recorder) = try submanager()

        for _ in 0..<3 {
            groups.tox(bed!.tox, groupJoinFail: .peerLimit, groupNumber: bed!.group)
        }

        XCTAssertEqual(recorder.failures, [.peerLimit], "a full group was told at every refusal")
        XCTAssertEqual(tox.reconnects, 0, "a refusal was answered with a reconnect at once")
    }

    /// The first refusal for another reason is told too, and only that one.
    func testARefusalForAnotherReasonIsToldOnce() throws {
        let (groups, _, recorder) = try submanager()

        groups.tox(bed!.tox, groupJoinFail: .peerLimit, groupNumber: bed!.group)
        groups.tox(bed!.tox, groupJoinFail: .invalidPassword, groupNumber: bed!.group)
        groups.tox(bed!.tox, groupJoinFail: .invalidPassword, groupNumber: bed!.group)
        groups.tox(bed!.tox, groupJoinFail: .peerLimit, groupNumber: bed!.group)

        XCTAssertEqual(recorder.failures, [.peerLimit, .invalidPassword, .peerLimit])
    }

    /// The group maintenance of every 90 s and an opened chat reconnect a disconnected group: not one whose members
    /// refused us. It is asked again when its time comes, and then the longest wait after, until it is refused again.
    func testAFullGroupIsAskedAgainInItsTimeOnly() throws {
        let (groups, tox, recorder) = try submanager()
        let chat = try XCTUnwrap(bed?.chat)
        tox.connected = true

        groups.tox(bed!.tox, groupJoinFail: .peerLimit, groupNumber: bed!.group)
        api(groups).syncGroupsWithTox()
        api(groups).foregroundReconnect(for: chat)
        XCTAssertEqual(tox.reconnects, 0, "a full group was reconnected before its time")

        let due = try XCTUnwrap(dueMs(groups), "the submanager keeps no time for the next try")
        retry(groups, atMs: due - 1)
        XCTAssertEqual(tox.reconnects, 0, "the group was asked again before its time")
        retry(groups, atMs: due)
        XCTAssertEqual(tox.reconnects, 1, "the group was not asked again in its time")
        XCTAssertEqual(dueMs(groups), due + 600_000, "a try nobody answers does not wait the longest")

        // Refused again at that try (now, on the submanager's clock): it waits one minute, and nothing more is said.
        groups.tox(bed!.tox, groupJoinFail: .peerLimit, groupNumber: bed!.group)
        let next = try XCTUnwrap(dueMs(groups))
        XCTAssertEqual(groups.groupJoinRefusals.times(chatIdHex: try XCTUnwrap(bed?.chat.groupChatIdHex)), 2)
        XCTAssertGreaterThan(next, due, "the second refusal does not wait longer than the first")
        XCTAssertLessThan(next, due + 600_000)
        XCTAssertEqual(recorder.failures, [.peerLimit])
    }

    /// A wrong password of a group this device was never in is not tried again by itself.
    func testAWrongPasswordOfANewGroupIsNotTriedAgainByItself() throws {
        let (groups, tox, recorder) = try submanager()
        let chat = try XCTUnwrap(bed?.chat)
        tox.synced = false
        tox.connected = true

        groups.tox(bed!.tox, groupJoinFail: .invalidPassword, groupNumber: bed!.group)
        api(groups).syncGroupsWithTox()
        api(groups).foregroundReconnect(for: chat)
        retry(groups, atMs: Int64.max / 2)

        XCTAssertEqual(tox.reconnects, 0, "a group refused for its password was asked again by itself")
        XCTAssertEqual(recorder.failures, [.invalidPassword])
        XCTAssertNil(dueMs(groups))
    }

    /// Any other refusal is not answered with a reconnect at once either (it was tried again 2.5 s after).
    func testAnUnknownRefusalIsNotAnsweredWithAReconnectAtOnce() throws {
        let (groups, tox, recorder) = try submanager()

        groups.tox(bed!.tox, groupJoinFail: .unknown, groupNumber: bed!.group)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 3.5))

        XCTAssertEqual(tox.reconnects, 0, "an unknown refusal was answered with a reconnect at once")
        XCTAssertEqual(recorder.failures, [.unknown])
        XCTAssertNotNil(dueMs(groups))
    }

    // MARK: - Helpers

    private func vectors() throws -> [String: Any] {
        // tools/groups/group_settings_vectors.json in the checkout the tests were built from.
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("tools/groups/group_settings_vectors.json")
        let data = try Data(contentsOf: url)
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func refusal(_ name: String, _ id: String) throws -> OCTGroupRefusal {
        switch name {
            case "unknown":
                return .unknown
            case "peer_limit":
                return .peerLimit
            case "invalid_password":
                return .invalidPassword
            default:
                throw NSError(domain: "GroupJoinRefusalTests", code: 1,
                              userInfo: [NSLocalizedDescriptionKey: "\(id): no reason \(name)"])
        }
    }

    private func submanager() throws -> (OCTSubmanagerGroupsImpl, RefusalTox, JoinFailRecorder) {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Refusals")
        self.bed = bed
        let tox = RefusalTox(real: bed.tox)
        let dataSource = RefusalDataSource(tox: tox, realmManager: bed.realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source and the delegate are weak: the test keeps them.
        impl.setValue(dataSource, forKey: "dataSource")
        let recorder = JoinFailRecorder()
        (impl as AnyObject as! OCTSubmanagerGroups).delegate = recorder
        kept += [tox, dataSource, impl, recorder]
        return (impl, tox, recorder)
    }

    private func api(_ groups: OCTSubmanagerGroupsImpl) -> OCTSubmanagerGroups {
        // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
        return groups as AnyObject as! OCTSubmanagerGroups
    }

    /// When the submanager asks the group again by itself; nil when it does not (or keeps no such time: before GRP-05).
    private func dueMs(_ groups: OCTSubmanagerGroupsImpl) -> Int64? {
        guard groups.responds(to: NSSelectorFromString("groupJoinRefusals")),
              let chatIdHex = bed?.chat.groupChatIdHex else {
            return nil
        }
        let due = groups.groupJoinRefusals.dueMs(chatIdHex: chatIdHex)
        return due < 0 ? nil : due
    }

    /// The retry of the refused groups at `nowMs` of the submanager's clock (it runs on a timer in the app).
    private func retry(_ groups: OCTSubmanagerGroupsImpl, atMs nowMs: Int64) {
        guard groups.responds(to: NSSelectorFromString("retryRefusedGroupsAtMs:")) else {
            XCTFail("the submanager does not ask refused groups again in their time")
            return
        }
        groups.retryRefusedGroups(atMs: nowMs)
    }
}

/// Hears the failed joins the groups submanager tells (OCTSubmanagerGroupsDelegate).
private final class JoinFailRecorder: NSObject, OCTSubmanagerGroupsDelegate {
    private(set) var failures: [OCTToxGroupJoinFail] = []

    func submanagerGroups(_ submanager: OCTSubmanagerGroups, didReceiveInviteFromFriendNumber friendNumber: OCTToxFriendNumber,
                          invite inviteData: Data, groupName: String?) {}

    func submanagerGroups(_ submanager: OCTSubmanagerGroups, groupJoinDidFail failType: OCTToxGroupJoinFail, for chat: OCTChat) {
        failures.append(failType)
    }
}

/// Stands in for OCTTox: the group is disconnected and counts the reconnects asked of it; it synced once (it has a
/// name) unless `synced` says otherwise. Everything else goes to the bed's Tox.
private final class RefusalTox: NSObject {
    var synced = true
    /// What the data source says of our own node (managerIsToxConnected): the maintenance runs only while it is online.
    var connected = false
    private(set) var reconnects = 0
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

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return -1
    }

    @objc(groupReconnectWithGroupNumber:error:)
    func groupReconnect(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Bool {
        reconnects += 1
        return true
    }

    @objc(groupNameForGroupNumber:error:)
    func groupName(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        return synced ? ((try? real.groupName(forGroupNumber: groupNumber)) ?? "") : ""
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox.
private final class RefusalDataSource: NSObject {
    private let tox: RefusalTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: RefusalTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return tox.connected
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
