// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 The history sync of a group (`01 01` asks, `01 02` and `01 03` answer with the rows of the last 130 minutes a member
 got first-hand) runs in public groups only: docs/DESIGN-history-new-members.md, rules 5 and 14 ("The 130 minutes of
 section 0 stay public groups only"), the desktop's handleGroupHistoryRequest, and Android on a join and on a request.
 In a private group a new member gets no earlier message unless its founder made the history Visible, which is the
 serve of that contract (`02 60`), not this one. iOS asked and served in any group it kept a chat of: a member who
 joined a private group, or asked, got the recent history of the iOS members there.

 Both ways (rule 38, 11.12.2026): what comes in a group that is not public (`01 02`, `02 02`, `01 03`) is dropped
 without a word, unless it comes from the server of a new member's open session (rule 27), which serves a private
 group whose founder made the history Visible (rule 14). iOS stored it, and judged the signed copies, in any group.

 The history sync is the groups submanager's own (setupHistSyncIfNeeded), on a Tox of the test's own (GroupTestBed)
 behind a stand-in that keeps the packets sent to a member and can say that the privacy of a group is unknown, as OCTTox
 says it then (public, with an error). What a serve would send is counted where it is built
 (historySyncPacketsForGroupBlock).
 */
final class GroupHistoryPrivacyTests: XCTestCase {
    /// A member of the group other than us (our own peer id here is 0).
    private static let member: UInt32 = 7
    /// `01 01`, the request for the history: magic, layer, packet.
    private static let request = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x01])

    private var bed: GroupTestBed?
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    func testAMemberOfAPrivateGroupWhoAsksIsServedNothing() throws {
        let bed = try makeBed()
        XCTAssertEqual(bed.tox.groupPrivacyState(forGroupNumber: bed.group, error: nil), .private)
        let (sync, _, served) = try historySync(on: bed)

        sync.handleIncomingPrivatePacket(withGroupNumber: bed.group, peerId: GroupHistoryPrivacyTests.member,
                                         data: GroupHistoryPrivacyTests.request)
        settle(1.5)

        XCTAssertEqual(served.count(bed.group), 0, "a member of a private group who asked was served its history")
    }

    func testAMemberOfAPublicGroupWhoAsksIsServed() throws {
        let bed = try makeBed()
        let group = try publicGroup(in: bed)
        let (sync, _, served) = try historySync(on: bed)

        sync.handleIncomingPrivatePacket(withGroupNumber: group, peerId: GroupHistoryPrivacyTests.member,
                                         data: GroupHistoryPrivacyTests.request)
        settle(1.5)

        XCTAssertEqual(served.count(group), 1, "a member of a public group who asked was not served")
    }

    /// OCTTox says public when toxcore cannot tell the privacy of the group: nothing is served then, as the request for
    /// an invitation (184) is refused then.
    func testAGroupWhosePrivacyCannotBeReadIsServedNothing() throws {
        let bed = try makeBed()
        let group = try publicGroup(in: bed)
        let (sync, tox, served) = try historySync(on: bed)
        tox.privacyUnreadable = true

        sync.handleIncomingPrivatePacket(withGroupNumber: group, peerId: GroupHistoryPrivacyTests.member,
                                         data: GroupHistoryPrivacyTests.request)
        settle(1.5)

        XCTAssertEqual(served.count(group), 0, "a group whose privacy is unknown was served its history")
    }

    /// The order of the events (rule 38): toxcore says public, without an error, for a group whose shared state has not
    /// come yet, which is its own default and no privacy of the group. A member who asks (`01 01`) right after the
    /// handshake, before the state, is served nothing; once the state came, the same request of a public group is.
    func testARequestBeforeTheSharedStateCameIsServedNothing() throws {
        let bed = try makeBed()
        let group = try publicGroup(in: bed)
        let (sync, tox, served) = try historySync(on: bed)
        tox.unsynced = true
        XCTAssertEqual(tox.groupPrivacyState(groupNumber: group, error: nil), .public, "toxcore's default before the state")

        sync.handleIncomingPrivatePacket(withGroupNumber: group, peerId: GroupHistoryPrivacyTests.member,
                                         data: GroupHistoryPrivacyTests.request)
        settle(1.5)
        XCTAssertEqual(served.count(group), 0, "a request before the shared state came was served the history")

        tox.unsynced = false
        sync.handleIncomingPrivatePacket(withGroupNumber: group, peerId: GroupHistoryPrivacyTests.member,
                                         data: GroupHistoryPrivacyTests.request)
        settle(1.5)
        XCTAssertEqual(served.count(group), 1, "the request of a public group whose state came was not served")
    }

    /// The same on toxcore itself, with no stand-in: a group joined by its ID that no member answered yet (the group of
    /// another Tox of the test's own, offline) has no name and says public, without an error; a request there is served
    /// nothing.
    func testARequestInAGroupJoinedByItsIdBeforeItsStateIsServedNothing() throws {
        let bed = try makeBed()
        let other = try GroupTestBed.makeTox(savedData: nil)
        var error: NSError?
        let theirs = other.groupNew(with: .public, groupName: "Somebody else's", peerName: "Founder", error: &error)
        XCTAssertNil(error)
        let chatIdHex = try other.groupChatIdHex(forGroupNumber: theirs).uppercased()
        let group = bed.tox.groupJoin(withChatIdHex: chatIdHex, peerName: "AZ iOS", password: nil, error: &error)
        XCTAssertNil(error)
        XCTAssertNotEqual(group, kOCTToxGroupNumberFailure)
        var privacyError: NSError?
        XCTAssertEqual(bed.tox.groupPrivacyState(forGroupNumber: group, error: &privacyError), .public)
        XCTAssertNil(privacyError, "toxcore says public without an error before the state")
        XCTAssertEqual((try? bed.tox.groupName(forGroupNumber: group)) ?? "", "")
        _ = bed.realmManager.getOrCreateGroupChat(withGroupNumber: group, chatIdHex: chatIdHex, groupName: "Joined by its ID",
                                                  privacyState: .public)
        let (sync, _, served) = try historySync(on: bed)

        sync.handleIncomingPrivatePacket(withGroupNumber: group, peerId: GroupHistoryPrivacyTests.member,
                                         data: GroupHistoryPrivacyTests.request)
        settle(1.5)

        XCTAssertEqual(served.count(group), 0, "a group whose shared state has not come was served its history")
        kept.append(other)
    }

    /// Both ways: a row that comes before the shared state is dropped without a word, as in a group that is not public;
    /// once the state came, a row of a public group is taken.
    func testARowBeforeTheSharedStateCameIsDroppedWithoutAWord() throws {
        let bed = try makeBed()
        let (group, chat) = try publicGroupWithChat(in: bed)
        let (sync, tox, _) = try historySync(on: bed)
        tox.unsynced = true

        sync.handleIncomingPrivatePacket(withGroupNumber: group, peerId: GroupHistoryPrivacyTests.member,
                                         data: historyPacket(id: 65, at: recently, text: "Before the state"))
        XCTAssertEqual(texts(in: chat, of: bed), [], "a row was taken before the shared state came")

        tox.unsynced = false
        sync.handleIncomingPrivatePacket(withGroupNumber: group, peerId: GroupHistoryPrivacyTests.member,
                                         data: historyPacket(id: 66, at: recently, text: "After the state"))
        XCTAssertEqual(texts(in: chat, of: bed), ["After the state"])
    }

    /// The signed copy of a row (`02 02`) that comes before the shared state is not even judged.
    func testASignedCopyBeforeTheSharedStateCameIsNotJudged() throws {
        let bed = try makeBed()
        let (group, _) = try publicGroupWithChat(in: bed)
        let (sync, tox, _) = try historySync(on: bed)
        tox.unsynced = true
        let judge = SignedCopyJudge()
        sync.setValue(judge, forKey: "signedHistory")
        kept.append(judge)

        sync.handleIncomingPrivatePacket(withGroupNumber: group, peerId: GroupHistoryPrivacyTests.member,
                                         data: GroupHistoryPrivacyTests.signedCopy)

        XCTAssertEqual(judge.judged, 0, "a signed copy was judged before the shared state came")
    }

    /// A member who joins a private group is neither asked for its history nor served ours (1 to 7 s after the join).
    func testAMemberWhoJoinsAPrivateGroupIsNeitherAskedNorServed() throws {
        let bed = try makeBed()
        let (sync, tox, served) = try historySync(on: bed)

        sync.handlePeerJoined(withGroupNumber: bed.group, peerId: GroupHistoryPrivacyTests.member)
        settle(8.5)

        XCTAssertEqual(tox.sent(to: GroupHistoryPrivacyTests.member), [],
                       "a member who joined a private group was asked for its history")
        XCTAssertEqual(served.count(bed.group), 0, "a member who joined a private group was served its history")
    }

    // MARK: - What comes (rule 38)

    func testARowOfAPrivateGroupIsDroppedWithoutAWord() throws {
        let bed = try makeBed()
        let (sync, _, _) = try historySync(on: bed)

        sync.handleIncomingPrivatePacket(withGroupNumber: bed.group, peerId: GroupHistoryPrivacyTests.member,
                                         data: historyPacket(id: 61, at: recently, text: "Salam"))

        XCTAssertEqual(texts(in: bed.chat, of: bed), [], "a row of the history sync was stored in a private group")
    }

    func testAFileOfAPrivateGroupIsDroppedWithoutAWord() throws {
        let bed = try makeBed()
        let (sync, _, _) = try historySync(on: bed)

        let file = historyFilePacket(hash: String(repeating: "F1", count: 32), at: recently)
        sync.handleIncomingPrivatePacket(withGroupNumber: bed.group, peerId: GroupHistoryPrivacyTests.member,
                                         data: file)

        XCTAssertEqual(files(in: bed.chat, of: bed), 0, "a file of the history sync was stored in a private group")
    }

    /// The signed copy of a row (`02 02`) is not even judged in a private group: no verdict is recorded for it.
    func testASignedCopyInAPrivateGroupIsNotJudged() throws {
        let bed = try makeBed()
        let (sync, _, _) = try historySync(on: bed)
        let judge = SignedCopyJudge()
        sync.setValue(judge, forKey: "signedHistory")
        kept.append(judge)

        sync.handleIncomingPrivatePacket(withGroupNumber: bed.group, peerId: GroupHistoryPrivacyTests.member,
                                         data: GroupHistoryPrivacyTests.signedCopy)

        XCTAssertEqual(judge.judged, 0, "a signed copy of a row was judged in a private group")
    }

    func testARowAndASignedCopyOfAPublicGroupAreTaken() throws {
        let bed = try makeBed()
        let (group, chat) = try publicGroupWithChat(in: bed)
        let (sync, _, _) = try historySync(on: bed)

        sync.handleIncomingPrivatePacket(withGroupNumber: group, peerId: GroupHistoryPrivacyTests.member,
                                         data: historyPacket(id: 62, at: recently, text: "Salam"))
        XCTAssertEqual(texts(in: chat, of: bed), ["Salam"], "a row of the history sync of a public group was dropped")

        let judge = SignedCopyJudge()
        sync.setValue(judge, forKey: "signedHistory")
        kept.append(judge)
        sync.handleIncomingPrivatePacket(withGroupNumber: group, peerId: GroupHistoryPrivacyTests.member,
                                         data: GroupHistoryPrivacyTests.signedCopy)
        XCTAssertEqual(judge.judged, 1, "a signed copy of a public group was not judged")
    }

    /// A private group whose founder made the history Visible is served by one member, the server of the new member's
    /// open session: its rows are taken, another member's are not.
    func testARowOfTheOpenSessionInAPrivateGroupIsTaken() throws {
        let bed = try makeBed()
        let (sync, _, _) = try historySync(on: bed)
        let window = OpenSessionWindow(server: GroupHistoryPrivacyTests.member)
        sync.sessionWindow = window
        kept.append(window)

        sync.handleIncomingPrivatePacket(withGroupNumber: bed.group, peerId: GroupHistoryPrivacyTests.member,
                                         data: historyPacket(id: 63, at: recently, text: "From the server"))
        sync.handleIncomingPrivatePacket(withGroupNumber: bed.group, peerId: GroupHistoryPrivacyTests.member + 1,
                                         data: historyPacket(id: 64, at: recently, text: "From another member"))

        XCTAssertEqual(texts(in: bed.chat, of: bed), ["From the server"])
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md section 8 rule 1, version 2.1): a row of the history sync is kept as the
    /// serve of the member who sent it, so that only that member's relayed end of it is taken, never another's.
    func testARowOfTheHistoryTakesOnlyTheRelayedEndOfTheMemberWhoServedIt() throws {
        let bed = try makeBed()
        let (group, chat) = try publicGroupWithChat(in: bed)
        let book = try GroupTestBed.appClass("OCTAutoDeleteBook", as: OCTAutoDeleteBook.Type.self)
            .init(realmManager: bed.realmManager)
        let (sync, tox, _) = try historySync(on: bed, chats: AutoDeleteChats(book: book))
        let server = GroupHistoryPrivacyTests.member
        tox.memberKeys = [server: String(repeating: "7E", count: 32), server + 1: String(repeating: "8E", count: 32)]
        let time = recently

        sync.handleIncomingPrivatePacket(withGroupNumber: group, peerId: server,
                                         data: historyPacket(id: 70, at: time, text: "Served by a member"))
        let row = try XCTUnwrap(rows(in: chat, of: bed, matching: "messageText != nil").first as AnyObject?)
        let end = try XCTUnwrap(OCTAutoDelete.groupEndPacket(kind: .text, anchor: OCTAutoDelete.textAnchor(groupMessageId: 70),
                                                             author: try XCTUnwrap(OCTAutoDelete.anchor(hex: GroupHistoryPrivacyTests.author)),
                                                             sentSeconds: Int64(time), period: kOCTAutoDeleteHour))

        book.takeGroupEndPacket(end, in: chat, senderKey: tox.memberKeys[server + 1], privately: true)
        XCTAssertEqual((row.value(forKey: "autoDeleteExpires") as? NSNumber)?.int64Value, 0,
                       "a member who did not serve the row named it")
        book.takeGroupEndPacket(end, in: chat, senderKey: tox.memberKeys[server], privately: true)
        XCTAssertEqual((row.value(forKey: "autoDeleteExpires") as? NSNumber)?.int64Value,
                       (Int64(time) + kOCTAutoDeleteHour) * 1000, "the member whose serve stored it")
    }

    // MARK: - Helpers

    /// The author of the rows that come: a member other than us.
    private static let author = String(repeating: "A07A", count: 16)
    /// `02 02`, a signed copy: magic, version 2, packet 2; what follows is the judge's.
    private static let signedCopy = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x02, 0x02]
                                         + [UInt8](repeating: 0, count: 150))

    /// Ten minutes ago: within the 200 minutes a row of the history sync is taken from.
    private var recently: UInt32 {
        return UInt32(Date().timeIntervalSince1970 - 600)
    }

    private func makeBed() throws -> GroupTestBed {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Private history")
        self.bed = bed
        return bed
    }

    /// A public group of the same profile, with its chat (the history sync serves only a group it keeps a chat of).
    private func publicGroup(in bed: GroupTestBed) throws -> OCTToxGroupNumber {
        return try publicGroupWithChat(in: bed).0
    }

    private func publicGroupWithChat(in bed: GroupTestBed) throws -> (OCTToxGroupNumber, OCTChat) {
        var error: NSError?
        let group = bed.tox.groupNew(with: .public, groupName: "Public history", peerName: "AZ iOS", error: &error)
        if let error = error {
            throw error
        }
        XCTAssertNotEqual(group, kOCTToxGroupNumberFailure)
        XCTAssertEqual(bed.tox.groupPrivacyState(forGroupNumber: group, error: nil), .public)
        let chatIdHex = try bed.tox.groupChatIdHex(forGroupNumber: group).uppercased()
        let chat = bed.realmManager.getOrCreateGroupChat(withGroupNumber: group, chatIdHex: chatIdHex,
                                                         groupName: "Public history", privacyState: .public)
        return (group, try XCTUnwrap(chat))
    }

    /// A message of the history sync (`01 02`): magic, layer 1, type 2, the id, the author's key, the time, the name in
    /// 25 bytes, the text.
    private func historyPacket(id: UInt32, at time: UInt32, text: String) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02]
        bytes += bigEndian(id)
        bytes += hexBytes(GroupHistoryPrivacyTests.author)
        bytes += bigEndian(time)
        let name = Array("Author".utf8)
        bytes += name + [UInt8](repeating: 0, count: 25 - name.count)
        bytes += Array(text.utf8)
        return Data(bytes)
    }

    /// A file of the history sync (`01 03`): magic, layer 1, type 3, its hash, the author's key, the time, the name in
    /// 25 bytes, the file's name in 255, its bytes.
    private func historyFilePacket(hash: String, at time: UInt32) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x03]
        bytes += hexBytes(hash)
        bytes += hexBytes(GroupHistoryPrivacyTests.author)
        bytes += bigEndian(time)
        let name = Array("Author".utf8)
        bytes += name + [UInt8](repeating: 0, count: 25 - name.count)
        let file = Array("note.txt".utf8)
        bytes += file + [UInt8](repeating: 0, count: 255 - file.count)
        bytes += Array("Peace be upon you".utf8)
        return Data(bytes)
    }

    private func texts(in chat: OCTChat, of bed: GroupTestBed) -> [String] {
        return rows(in: chat, of: bed, matching: "messageText != nil").map {
            ($0 as AnyObject).value(forKeyPath: "messageText.text") as? String ?? "?"
        }
    }

    private func files(in chat: OCTChat, of bed: GroupTestBed) -> Int {
        return rows(in: chat, of: bed, matching: "messageFile != nil").count
    }

    private func rows(in chat: OCTChat, of bed: GroupTestBed, matching condition: String) -> [Any] {
        let format = "chatUniqueIdentifier == %@ AND groupSystemMessage == NO AND \(condition)"
        let predicate = NSPredicate(format: format, chat.uniqueIdentifier)
        guard let messageClass = NSClassFromString("OCTMessageAbstract"),
              let results = bed.realmManager.objects(with: messageClass, predicate: predicate) else {
            XCTFail("no messages to read")
            return []
        }
        return (0..<results.count).map { results.object(at: $0) }
    }

    private func bigEndian(_ value: UInt32) -> [UInt8] {
        return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
    }

    private func hexBytes(_ hex: String) -> [UInt8] {
        var bytes = [UInt8]()
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            bytes.append(UInt8(hex[index..<next], radix: 16) ?? 0)
            index = next
        }
        return bytes
    }

    private func historySync(on bed: GroupTestBed,
                             chats: NSObject? = nil) throws -> (OCTNgcGroupHistSync, HistoryPrivacyTox, ServedHistory) {
        let tox = HistoryPrivacyTox(real: bed.tox)
        let dataSource = HistoryPrivacyDataSource(tox: tox, realmManager: bed.realmManager, folder: bed.directory.path)
        dataSource.chats = chats
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        impl.setValue(dataSource, forKey: "dataSource")
        impl.setupHistSyncIfNeeded()
        let sync = try XCTUnwrap(impl.histSync, "the submanager made no history sync")
        let served = ServedHistory()
        // What a serve would send, built on the main queue for each member it serves; nothing goes.
        sync.historySyncPacketsForGroupBlock = { group, _ in
            served.note(group)
            return []
        }
        kept += [tox, dataSource, impl, served]
        return (sync, tox, served)
    }

    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the history sync had its time")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }
}

/// The serves the history sync built, by group.
private final class ServedHistory: NSObject {
    private let lock = NSLock()
    private var counts: [OCTToxGroupNumber: Int] = [:]

    func note(_ group: OCTToxGroupNumber) {
        lock.lock()
        counts[group, default: 0] += 1
        lock.unlock()
    }

    func count(_ group: OCTToxGroupNumber) -> Int {
        lock.lock()
        defer {
            lock.unlock()
        }
        return counts[group, default: 0]
    }
}

/// Stands in for OCTTox: keeps the packets sent privately to a member of a group, and can say that the privacy of a
/// group is unknown, as OCTTox says it then (public, with an error). Everything else goes to the bed's Tox. The packets
/// are sent from the history sync's queue: locked.
private final class HistoryPrivacyTox: NSObject {
    var privacyUnreadable = false
    /// The shared state of the group has not come yet: toxcore gives it no name, and its own default privacy (public).
    var unsynced = false
    /// The keys of the members, by peer id; any other peer is the bed's Tox's to name.
    var memberKeys: [UInt32: String] = [:]
    private let lock = NSLock()
    private var packets: [UInt32: [Data]] = [:]
    private let real: OCTTox

    init(real: OCTTox) {
        self.real = real
        super.init()
    }

    func sent(to peer: UInt32) -> [Data] {
        lock.lock()
        defer {
            lock.unlock()
        }
        return packets[peer, default: []]
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return real
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || real.responds(to: aSelector)
    }

    @objc(groupSendCustomPrivatePacket:groupNumber:peerId:lossless:error:)
    func groupSendCustomPrivatePacket(_ data: Data, groupNumber: OCTToxGroupNumber, peerId: UInt32, lossless: Bool,
                                      error: NSErrorPointer) -> Bool {
        lock.lock()
        packets[peerId, default: []].append(data)
        lock.unlock()
        return true
    }

    @objc(groupPrivacyStateForGroupNumber:error:)
    func groupPrivacyState(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> OCTToxGroupPrivacyState {
        if privacyUnreadable {
            error?.pointee = NSError(domain: "HistoryPrivacyTox", code: 1,
                                     userInfo: [NSLocalizedDescriptionKey: "Cannot query group privacy state"])
            return .public
        }
        return real.groupPrivacyState(forGroupNumber: groupNumber, error: error)
    }

    @objc(groupPeerPublicKeyHexForGroupNumber:peerId:error:)
    func groupPeerPublicKeyHex(groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> String? {
        if let key = memberKeys[peerId] {
            return key
        }
        return try? real.groupPeerPublicKeyHex(forGroupNumber: groupNumber, peerId: peerId)
    }

    @objc(groupNameForGroupNumber:error:)
    func groupName(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        return unsynced ? "" : ((try? real.groupName(forGroupNumber: groupNumber)) ?? "")
    }
}

/// Stands in for the chats submanager: its auto-delete book alone (task 31).
private final class AutoDeleteChats: NSObject {
    @objc let autoDeleteBook: OCTAutoDeleteBook

    init(book: OCTAutoDeleteBook) {
        autoDeleteBook = book
        super.init()
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox, and a folder
/// of the test's own for the files that come.
private final class HistoryPrivacyDataSource: NSObject {
    private let tox: HistoryPrivacyTox
    private let realmManager: OCTRealmManager
    private let folder: String
    private let notificationCenter = NotificationCenter()

    init(tox: HistoryPrivacyTox, realmManager: OCTRealmManager, folder: String) {
        self.tox = tox
        self.realmManager = realmManager
        self.folder = folder
        super.init()
    }

    /// The chats submanager, for its auto-delete book; none by default.
    var chats: NSObject?

    @objc func managerGetChats() -> NSObject? {
        return chats
    }

    @objc func managerGetFriends() -> NSObject? {
        return nil
    }

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }

    @objc func managerGetFileStorage() -> NSObject {
        return self
    }

    @objc var pathForDownloadedFilesDirectory: String {
        return folder
    }

    @objc var pathForUploadedFilesDirectory: String {
        return folder
    }

    @objc var pathForTemporaryFilesDirectory: String {
        return folder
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

/// Stands in for the signed history of the sync (OCTNgcSignedHistory): counts the signed copies handed to it to judge,
/// and takes each.
private final class SignedCopyJudge: NSObject {
    private(set) var judged = 0

    @objc(handleIncomingPacketWithGroupNumber:peerId:data:)
    func handleIncomingPacket(groupNumber: UInt32, peerId: UInt32, data: Data?) -> Bool {
        judged += 1
        return true
    }
}

/// A new member's open session whose server is `server`: its rows are of the session whatever their time, any other
/// member's keep today's rules (OCTNewMemberHistoryClient answers so for an open session).
private final class OpenSessionWindow: NSObject, OCTNgcGroupHistSyncSessionWindow {
    private let server: UInt32

    init(server: UInt32) {
        self.server = server
        super.init()
    }

    func sessionWindowAccept(inGroupNumber groupNumber: UInt32, peerId: UInt32,
                             timestamp: UInt64) -> OCTNewMemberHistoryAccept {
        return peerId == server ? .session : .today
    }

    func sessionWindowFits(inGroupNumber groupNumber: UInt32, bytes: UInt64) -> Bool {
        return true
    }

    func sessionWindowStored(_ message: OCTMessageAbstract, in chat: OCTChat, groupNumber: UInt32, peerId: UInt32,
                             timestamp: UInt64, bytes: UInt64) {
    }
}
