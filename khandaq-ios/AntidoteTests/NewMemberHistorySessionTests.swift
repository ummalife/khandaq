// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (inbox #137): the window of a new member's session (docs/DESIGN-history-new-members.md, rules 27 to 30). From
 the server of an open session a history row is taken from `since - 300` to `now + 300` in place of the 200 minutes;
 any other row keeps today's rules. A row of the session is kept as history sync keeps one, read, with no receipt, and
 bounded by the session's own 500 rows and 8 MiB, not by the budget of the run. First the session as objcTox keeps it,
 then the history sync of a group handed the rows as toxcore hands them over.
 */
final class NewMemberHistorySessionTests: XCTestCase {
    private let server = String(repeating: "5E", count: 32)
    private let authorKey = String(repeating: "A07A", count: 16)
    /// The member that serves the session.
    private let serverPeer: UInt32 = 7
    /// Another member, who relays the history of today.
    private let otherPeer: UInt32 = 11
    /// The author's own peer, when a test has them in the group.
    private let authorPeer: UInt32 = 9
    private let day: TimeInterval = 86_400

    private var bed: GroupTestBed?
    private var dataSource: NSObject?
    private var window: SessionWindow?

    override func tearDown() {
        window = nil
        dataSource = nil
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    // MARK: - The session

    func testTheWindowRunsFromFiveMinutesBeforeSinceToFiveMinutesAfterNow() {
        let now: UInt64 = 1_764_806_400
        let since = now - 604_800
        let session = OCTNewMemberHistorySession(serverKey: server, since: since)
        XCTAssertEqual(session.accept(peerKey: server, timestamp: since - 300, now: now), .session)
        XCTAssertEqual(session.accept(peerKey: server, timestamp: since - 301, now: now), .drop)
        XCTAssertEqual(session.accept(peerKey: server, timestamp: now + 300, now: now), .session)
        XCTAssertEqual(session.accept(peerKey: server, timestamp: now + 301, now: now), .drop)
        XCTAssertEqual(session.accept(peerKey: server.lowercased(), timestamp: now - 3 * 86_400, now: now), .session,
                       "a key in lower case is the same server")
        XCTAssertEqual(session.accept(peerKey: authorKey, timestamp: now - 3 * 86_400, now: now), .today,
                       "a row from another member keeps today's rules")
        XCTAssertEqual(session.accept(peerKey: nil, timestamp: now, now: now), .today)
    }

    func testASessionHoldsFiveHundredRowsAndEightMiB() {
        let session = OCTNewMemberHistorySession(serverKey: server, since: 1)
        XCTAssertTrue(session.fits(bytes: 8_388_608))
        XCTAssertFalse(session.fits(bytes: 8_388_609))
        session.stored(timestamp: 50, bytes: 8_388_000)
        XCTAssertTrue(session.fits(bytes: 608))
        XCTAssertFalse(session.fits(bytes: 609))

        let rows = OCTNewMemberHistorySession(serverKey: server, since: 1)
        for n in 0..<499 {
            rows.stored(timestamp: UInt64(100 + n), bytes: 10)
        }
        XCTAssertTrue(rows.fits(bytes: 10))
        rows.stored(timestamp: 20, bytes: 10)
        XCTAssertFalse(rows.fits(bytes: 1), "the 501st row of a session is dropped (rule 30)")
        XCTAssertEqual(rows.got, 500)
        XCTAssertEqual(rows.bytes, 5_000)
        XCTAssertEqual(rows.newest, 598, "the newest is the latest time stored, whatever the order")
    }

    // MARK: - The history sync with a session

    /// A text of three days ago from the server of the session is kept, counted for the session and read; it sends no
    /// receipt to its author, who is in the group.
    func testATextOfDaysAgoFromTheServerIsKeptReadAndSendsNoReceipt() throws {
        let bed = try makeBed()
        let window = try openSession(in: bed)
        let receipts = seatAuthor(in: bed)
        let sent = UInt32(Date().timeIntervalSince1970 - 3 * day)

        serve(historyPacket(id: 41, at: sent, text: "Salam from Monday"), from: serverPeer, to: bed)

        XCTAssertEqual(texts(in: bed), ["Salam from Monday"], "the row of the session was dropped as too old")
        XCTAssertEqual(window.session.got, 1)
        XCTAssertEqual(window.session.newest, UInt64(sent))
        XCTAssertEqual(unread(in: bed), 0, "a row of the session counts as unread")
        // A receipt goes from the queue of the sync, 200 ms after the insert.
        RunLoop.current.run(until: Date().addingTimeInterval(1))
        XCTAssertEqual(receipts.sent, [], "a row of the session sent a receipt")
    }

    /// Without a session a row keeps the 200 minutes: three days ago is dropped, an hour ago is kept, unread, with its
    /// receipt, as before.
    func testWithoutASessionTheTwoHundredMinutesStay() throws {
        let bed = try makeBed()
        let receipts = seatAuthor(in: bed)
        let now = Date().timeIntervalSince1970

        serve(historyPacket(id: 42, at: UInt32(now - 3 * day), text: "Too old"), from: serverPeer, to: bed)
        serve(historyPacket(id: 43, at: UInt32(now - 3600), text: "An hour ago"), from: serverPeer, to: bed)

        XCTAssertEqual(texts(in: bed), ["An hour ago"])
        XCTAssertEqual(unread(in: bed), 1)
        RunLoop.current.run(until: Date().addingTimeInterval(1))
        XCTAssertEqual(receipts.sent, ["message 43 to peer \(authorPeer)"])
    }

    /// From the server, a row before the window or past it is dropped, whatever today's rules say.
    func testARowOfTheServerOutOfTheWindowIsDropped() throws {
        let bed = try makeBed()
        let window = try openSession(in: bed)
        let since = TimeInterval(window.session.since)
        let now = Date().timeIntervalSince1970

        serve(historyPacket(id: 44, at: UInt32(since - 400), text: "Before the window"), from: serverPeer, to: bed)
        serve(historyPacket(id: 45, at: UInt32(now + 900), text: "From the future"), from: serverPeer, to: bed)
        serve(historyPacket(id: 46, at: UInt32(since + 60), text: "First of the window"), from: serverPeer, to: bed)

        XCTAssertEqual(texts(in: bed), ["First of the window"])
        XCTAssertEqual(window.session.got, 1)
    }

    /// Another member's rows keep today's rules while a session is open: their old row is dropped, their recent one is
    /// kept as today, unread, and the session does not count it.
    func testAnotherMembersRowsKeepTodaysRules() throws {
        let bed = try makeBed()
        let window = try openSession(in: bed)
        let now = Date().timeIntervalSince1970

        serve(historyPacket(id: 47, at: UInt32(now - 3 * day), text: "Old, relayed"), from: otherPeer, to: bed)
        serve(historyPacket(id: 48, at: UInt32(now - 3600), text: "Recent, relayed"), from: otherPeer, to: bed)

        XCTAssertEqual(texts(in: bed), ["Recent, relayed"])
        XCTAssertEqual(window.session.got, 0)
        XCTAssertEqual(unread(in: bed), 1)
    }

    /// A file of the session, three days old, is kept and counted; the session keeps the file's bytes.
    func testAFileOfDaysAgoFromTheServerIsKept() throws {
        let bed = try makeBed()
        giveFilesFolder(to: bed)
        let window = try openSession(in: bed)
        let sent = UInt32(Date().timeIntervalSince1970 - 3 * day)

        serve(historyFilePacket(hash: String(repeating: "C3", count: 32), at: sent, fileName: "notes.txt"), from: serverPeer, to: bed)

        let row = try XCTUnwrap(rows(in: bed).first, "the file of the session was dropped")
        XCTAssertEqual((row as NSObject).value(forKeyPath: "messageFile.fileName") as? String, "notes.txt")
        XCTAssertTrue(row.groupHistorySync)
        XCTAssertEqual(window.session.got, 1)
        XCTAssertEqual(window.session.bytes, UInt64(fileBody.count))
        XCTAssertEqual(unread(in: bed), 0)
    }

    /// A preview (02 62) and a voice note (02 63, 02 64) the new member's side stores from the serve count in got as its
    /// texts and files do, with their bytes and their time (rule 19): they go the way its storeFileBlock sends them. One
    /// not stored, the same file again, counts for nothing.
    func testAPreviewAndAVoiceNoteOfTheServeCountAsRowsStored() throws {
        let bed = try makeBed()
        giveFilesFolder(to: bed)
        let window = try openSession(in: bed)
        let histSync: OCTNgcGroupHistSync = bed.impl.histSync
        let pictureTime = UInt64(Date().timeIntervalSince1970 - 3 * day)
        let voiceTime = UInt64(Date().timeIntervalSince1970 - 2 * day)
        let preview = Data([0xFF, 0xD8, 0xFF, 0xE0] + [UInt8](repeating: 0x01, count: 100))
        let voice = Data(repeating: 0x33, count: 1_000)
        func store(_ fileName: String, id: String, at time: UInt64, _ data: Data) -> OCTMessageAbstract? {
            return histSync.storeNewMemberFile(withGroupNumber: bed.group, peerId: serverPeer, senderPubkeyHex: authorKey,
                                               timestamp: time, peerName: "Author", fileName: fileName,
                                               msgIdHashHex: String(repeating: id, count: 32), fileData: data)
        }

        XCTAssertNotNil(store("photo.jpg", id: "55", at: pictureTime, preview))
        XCTAssertNotNil(store("note.file.m4a", id: "66", at: voiceTime, voice))
        XCTAssertEqual(window.session.got, 2)
        XCTAssertEqual(window.session.bytes, UInt64(preview.count + voice.count))
        XCTAssertEqual(window.session.newest, voiceTime)

        XCTAssertNil(store("note.file.m4a", id: "66", at: voiceTime, voice))
        XCTAssertEqual(window.session.got, 2)
    }

    /// A session that holds its 500 rows takes no more (rule 30), and today's budget never saw its rows.
    func testASessionTakesNoRowPastItsBounds() throws {
        let bed = try makeBed()
        let window = try openSession(in: bed)
        for n in 0..<500 {
            window.session.stored(timestamp: UInt64(n + 1), bytes: 1)
        }
        let sent = UInt32(Date().timeIntervalSince1970 - 3 * day)

        serve(historyPacket(id: 49, at: sent, text: "One too many"), from: serverPeer, to: bed)

        XCTAssertEqual(texts(in: bed), [])
        XCTAssertEqual(window.session.got, 500)
    }

    // MARK: - Helpers

    private let fileBody = Array("Peace be upon you".utf8)

    private func makeBed() throws -> GroupTestBed {
        let bed = try GroupTestBed(peerName: "Newcomer", privacy: .public)
        self.bed = bed
        bed.impl.setupHistSyncIfNeeded()
        return bed
    }

    /// The history sync of the bed asks a session of the test's own, whose server is `serverPeer`; its rows are read as
    /// the submanager reads them (markNewMemberHistoryRowRead).
    private func openSession(in bed: GroupTestBed) throws -> SessionWindow {
        let histSync = try XCTUnwrap(bed.impl.histSync)
        let now = UInt64(Date().timeIntervalSince1970)
        let window = SessionWindow(session: OCTNewMemberHistorySession(serverKey: server, since: now - 604_800),
                                   serverPeer: serverPeer,
                                   server: server,
                                   groups: bed.impl)
        // The sync keeps its window weakly: the test keeps it.
        self.window = window
        histSync.sessionWindow = window
        return window
    }

    /// Puts the author in the group as `authorPeer` and keeps the receipts the sync sends from toxcore.
    private func seatAuthor(in bed: GroupTestBed) -> SessionReceipts {
        let histSync: OCTNgcGroupHistSync = bed.impl.histSync
        let receipts = SessionReceipts()
        let author = authorKey
        let authorPeer = self.authorPeer
        histSync.peerIdForPublicKeyBlock = { _, key in
            return key?.caseInsensitiveCompare(author) == .orderedSame ? authorPeer : 0
        }
        histSync.isBlockedPeerBlock = { _, _ in
            return false
        }
        histSync.sendPrivatePacketBlock = { _, peer, packet, _ in
            let bytes = [UInt8](packet)
            if bytes.count == 12, bytes[7] == 0x04 {
                let messageId = UInt32(bytes[8]) << 24 | UInt32(bytes[9]) << 16 | UInt32(bytes[10]) << 8 | UInt32(bytes[11])
                receipts.note("message \(messageId) to peer \(peer)")
            }
            return true
        }
        return receipts
    }

    /// The bed's submanager keeps the files of the group in a folder of the bed's own.
    private func giveFilesFolder(to bed: GroupTestBed) {
        let source = SessionFilesSource(tox: bed.tox, realmManager: bed.realmManager, folder: bed.directory.path)
        // The data source is weak: the test keeps it.
        bed.impl.setValue(source, forKey: "dataSource")
        dataSource = source
    }

    /// A message of the history sync (0x02): magic, layer 1, type 2, the id, the author's key, the time, the name in 25
    /// bytes, the text.
    private func historyPacket(id: UInt32, at time: UInt32, text: String) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02]
        bytes += bigEndian(id)
        bytes += hexBytes(authorKey)
        bytes += bigEndian(time)
        let name = Array("Author".utf8)
        bytes += name + [UInt8](repeating: 0, count: 25 - name.count)
        bytes += Array(text.utf8)
        return Data(bytes)
    }

    /// A file of the history sync (0x03): magic, layer 1, type 3, the file's id, the author's key, the time, the name in
    /// 25 bytes, the file's name in 255, the file.
    private func historyFilePacket(hash: String, at time: UInt32, fileName: String) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x03]
        bytes += hexBytes(hash)
        bytes += hexBytes(authorKey)
        bytes += bigEndian(time)
        let name = Array("Author".utf8)
        bytes += name + [UInt8](repeating: 0, count: 25 - name.count)
        let file = Array(fileName.utf8)
        bytes += file + [UInt8](repeating: 0, count: 255 - file.count)
        bytes += fileBody
        return Data(bytes)
    }

    private func serve(_ packet: Data, from peer: UInt32, to bed: GroupTestBed) {
        bed.impl.histSync.handleIncomingPrivatePacket(withGroupNumber: bed.group, peerId: peer, data: packet)
    }

    private func unread(in bed: GroupTestBed) -> Int {
        return ChatListContent.unreadCount(for: bed.chat, submanagerGroups: bed.groups,
                                           submanagerObjects: OCTSubmanagerObjectsMock(realm: bed.realmManager.realm))
    }

    private func rows(in bed: GroupTestBed) -> [OCTMessageAbstract] {
        guard let messageClass = NSClassFromString("OCTMessageAbstract"),
              let results = bed.realmManager.objects(with: messageClass,
                                                     predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO",
                                                                            bed.chat.uniqueIdentifier)) else {
            XCTFail("no messages to read")
            return []
        }
        return (0..<results.count).map { unsafeBitCast(results.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    private func texts(in bed: GroupTestBed) -> [String] {
        return rows(in: bed).compactMap { ($0 as NSObject).value(forKeyPath: "messageText.text") as? String }
    }

    private func bigEndian(_ value: UInt32) -> [UInt8] {
        return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
    }

    private func hexBytes(_ hex: String) -> [UInt8] {
        return [UInt8](OCTNewMemberHistory.data(hex: hex) ?? Data())
    }
}

/// The window of an open session as the new member's side gives it to the history sync (OCTNewMemberHistoryClient): a
/// session of the test's own, whose server is one peer; a row stored is counted and read as the submanager reads it.
private final class SessionWindow: NSObject, OCTNgcGroupHistSyncSessionWindow {
    let session: OCTNewMemberHistorySession
    private let serverPeer: UInt32
    private let server: String
    private weak var groups: OCTSubmanagerGroupsImpl?

    init(session: OCTNewMemberHistorySession, serverPeer: UInt32, server: String, groups: OCTSubmanagerGroupsImpl) {
        self.session = session
        self.serverPeer = serverPeer
        self.server = server
        self.groups = groups
        super.init()
    }

    func sessionWindowAccept(inGroupNumber groupNumber: UInt32, peerId: UInt32, timestamp: UInt64) -> OCTNewMemberHistoryAccept {
        let key = peerId == serverPeer ? server : String(repeating: "0F", count: 32)
        return session.accept(peerKey: key, timestamp: timestamp, now: UInt64(Date().timeIntervalSince1970))
    }

    func sessionWindowFits(inGroupNumber groupNumber: UInt32, bytes: UInt64) -> Bool {
        return session.fits(bytes: bytes)
    }

    func sessionWindowStored(_ message: OCTMessageAbstract, in chat: OCTChat, groupNumber: UInt32, peerId: UInt32,
                             timestamp: UInt64, bytes: UInt64) {
        session.stored(timestamp: timestamp, bytes: bytes)
        groups?.markNewMemberHistoryRowRead(message, in: chat)
    }
}

/// The receipts the history sync sent, from its queue.
private final class SessionReceipts {
    private let lock = NSLock()
    private var entries: [String] = []

    var sent: [String] {
        lock.lock()
        defer { lock.unlock() }
        return entries
    }

    func note(_ entry: String) {
        lock.lock()
        entries.append(entry)
        lock.unlock()
    }
}

/// What the groups submanager asks its manager for while the history brings a file: the bed's Tox and Realm, and a
/// folder of the test's own for the files of the group (OCTFileStorageProtocol).
private final class SessionFilesSource: NSObject {
    private let tox: OCTTox
    private let realmManager: OCTRealmManager
    private let folder: String
    private let notificationCenter = NotificationCenter()

    init(tox: OCTTox, realmManager: OCTRealmManager, folder: String) {
        self.tox = tox
        self.realmManager = realmManager
        self.folder = folder
        super.init()
    }

    @objc func managerGetTox() -> OCTTox {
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

    @objc func managerGetChats() -> NSObject? {
        return nil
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
}
