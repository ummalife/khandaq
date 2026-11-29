// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (29.11.2026, owner: the files sent from the desktop did not reach the phones of a group): the packets a desktop
 sends into a group for a file, through the receiver of this app (objcTox OCTNgcGroupFileTransfer), as the custom packet
 callback hands them over. The bytes are the desktop's: built here by the TRIfA layout, they hash to the digests that the
 desktop's test TestCoreGroupFile::theFilesOfOursGoAsThePhonesReadThem pins for what its own builders make
 (Core::groupFilePackets). One file of one packet (0x11, 16 bytes), and one of a BEGIN (0x12) and two chunks (0x13), the
 last one short (37001 bytes). The create time of both is zero, as the desktop sends it.
 */
final class GroupFileFromDesktopTests: XCTestCase {
    private static let desktopKey = "D35C0000000000000000000000000000000000000000000000000000000000D3"
    private static let fileIdHex = "000102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F"
    private static let chunkPayload = 37000 - 48

    private struct Arrival {
        let name: String
        let path: String
        let size: UInt64
        let msgIdHex: String
        let sender: String?
    }

    private var incoming: URL!
    private var bed: GroupTestBed?
    private var dataSource: MemberPacketsDataSource?
    private var groups: OCTSubmanagerGroupsImpl?

    override func setUpWithError() throws {
        try super.setUpWithError()
        incoming = FileManager.default.temporaryDirectory
            .appendingPathComponent("GroupFileFromDesktopTests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: incoming, withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws {
        groups = nil
        dataSource = nil
        bed?.remove()
        bed = nil
        try? FileManager.default.removeItem(at: incoming)
        try super.tearDownWithError()
    }

    func testTheFilesOfADesktopArriveWhole() throws {
        let note = Self.content(count: 16, multiplier: 7, offset: 3, modulus: 256)
        let photo = Self.content(count: 37001, multiplier: 31, offset: 11, modulus: 251)
        let notePackets = Self.packets(name: "note.txt", data: note)
        let photoPackets = Self.packets(name: "photo.jpg", data: photo)
        XCTAssertEqual(notePackets.map(Self.sha256Hex), [
            "c2ccbc2bd5b305716ed2913f232bb667cf8d70e3a26043d7f8da21362acb5d6e",
        ])
        XCTAssertEqual(photoPackets.map(Self.sha256Hex), [
            "db2d20ccc472357ae6e1b489579fd3566b66a2d10faced52810aafd4de8e741c",
            "93c9d4f05b80942220fd3b3a0fca4ab2a4a92cbd9201362cbf72d44cd0e71827",
            "7493337e6b4636b12bc459605031d901783be7dd0a9b5e7c39fa2469ac2c32d7",
        ])

        var begun: [String] = []
        var arrivals: [Arrival] = []
        var packetsSent = 0
        let arrived = expectation(description: "both files of the desktop are complete")
        arrived.expectedFulfillmentCount = 2
        let directory = incoming.path
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { _, _, _ in
                packetsSent += 1
                return true
            },
            incomingFilesDirectory: { _ in directory },
            incomingBegin: { _, _, _, fileName, _, _, _, _ in
                begun.append(fileName)
            },
            incomingComplete: { _, _, sender, fileName, filePath, fileSize, msgIdHex, _ in
                arrivals.append(Arrival(name: fileName, path: filePath, size: fileSize, msgIdHex: msgIdHex,
                                        sender: sender))
                arrived.fulfill()
            },
            transferProgressBlock: nil)
        transfer.sendPrivatePacketBlock = { _, _, _, _ in
            packetsSent += 1
            return true
        }

        // The desktop sends each to the whole group (tox_group_send_custom_packet); the app hands each to the
        // transfer from its custom packet callback, on the main thread.
        for packet in notePackets + photoPackets {
            transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 1, peerPublicKeyHex: Self.desktopKey,
                                          data: packet)
        }
        wait(for: [arrived], timeout: 15)

        XCTAssertEqual(begun, ["photo.jpg"])
        XCTAssertEqual(arrivals.map { $0.name }, ["note.txt", "photo.jpg"])
        XCTAssertEqual(arrivals.map { $0.size }, [16, 37001])
        XCTAssertEqual(arrivals.map { $0.msgIdHex.uppercased() }, [Self.fileIdHex, Self.fileIdHex])
        XCTAssertEqual(arrivals.map { $0.sender }, [Self.desktopKey, Self.desktopKey])
        XCTAssertEqual(arrivals.count, 2)
        if arrivals.count == 2 {
            XCTAssertEqual(FileManager.default.contents(atPath: arrivals[0].path), note)
            XCTAssertEqual(FileManager.default.contents(atPath: arrivals[1].path), photo)
        }
        // Every chunk came: nothing of the photo was asked for again.
        XCTAssertEqual(packetsSent, 0)
    }

    // MARK: - The caption of a member's photo

    /// KHANDAQ (inbox #77): Android (since #281) and the desktop (#323) send a photo with a caption as the photo's offer, its
    /// BEGIN or its one packet, and the caption right after it, a text of its own; each app reads a text of the photo's
    /// author 0 to 5 s after the photo as its caption (ChatGroupController.isCaption, ChatCaptionHelper on Android,
    /// Air::isCaption on the desktop). The callbacks of the two run one after the other on the main thread, the caption's
    /// before the offer has gone through the transfer's queue, and the photo's row was written only once it had: after the
    /// caption's. The caption was older than its photo, above it and on its own (Khandaq Community, iPhone 1.4.34: the
    /// text, then the photo, both at 22:27).
    func testTheCaptionOfAPhotoInChunksStaysUnderThePhoto() throws {
        let photo = Self.content(count: 37001, multiplier: 31, offset: 11, modulus: 251)
        try assertTheCaptionStaysUnderThePhoto(named: "photo.jpg", packets: Self.packets(name: "photo.jpg", data: photo))
    }

    func testTheCaptionOfAPhotoOfOnePacketStaysUnderThePhoto() throws {
        let photo = Self.content(count: 4096, multiplier: 7, offset: 3, modulus: 256)
        try assertTheCaptionStaysUnderThePhoto(named: "small.jpg", packets: Self.packets(name: "small.jpg", data: photo))
    }

    /// The packets of `name` and its caption through the groups submanager of the app, as toxcore hands them over when one
    /// of its runs brings the offer and the caption: the offer's callback, the caption's, then the chunks.
    private func assertTheCaptionStaysUnderThePhoto(named name: String, packets: [Data]) throws {
        let bed = try GroupTestBed(peerName: "This phone")
        self.bed = bed
        let member = MembersTox.Peer(peerId: 1, key: Self.desktopKey, name: "Member", role: .user, online: true)
        let tox = MembersTox(real: bed.tox, selfKey: String(repeating: "5E", count: 32), peers: [member])
        let dataSource = MemberPacketsDataSource(tox: tox, realmManager: bed.realmManager, folder: incoming.path)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        groups.setValue(dataSource, forKey: "dataSource")
        self.dataSource = dataSource
        self.groups = groups

        let caption = "From the trip"
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: member.peerId, data: packets[0])
        groups.tox(tox, groupMessage: caption, type: .normal, groupNumber: bed.group, peerId: member.peerId, messageId: 0)
        for packet in packets.dropFirst() {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: member.peerId, data: packet)
        }

        let deadline = Date().addingTimeInterval(15)
        var rows = try entries(in: bed)
        while !rows.contains(where: { $0.isReadyFile }), Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
            rows = try entries(in: bed)
        }

        XCTAssertEqual(rows.map { $0.name }, [name, caption], "\(name): the caption is not the entry right after its photo")
        guard let photoRow = rows.first(where: { $0.name == name }),
              let captionRow = rows.first(where: { $0.name == caption }) else {
            XCTFail("\(name): the photo or its caption has no entry")
            return
        }
        XCTAssertTrue(photoRow.isReadyFile, "\(name) did not come whole")
        let delta = captionRow.at - photoRow.at
        XCTAssertTrue(delta >= 0 && delta <= 5, "\(name): the caption came \(delta) s after its photo, not 0 to 5 s")
        XCTAssertEqual(captionRow.senderPeerId, photoRow.senderPeerId, "\(name): the caption is not of the photo's author")
    }

    private struct Entry {
        let name: String
        let at: TimeInterval
        let senderPeerId: UInt32
        let isReadyFile: Bool
    }

    /// The entries of the bed's group as its conversation lists them: in the chat's order (sortTimestamp, then
    /// dateInterval), the oldest first; a text by its words, a file by its name.
    private func entries(in bed: GroupTestBed) throws -> [Entry] {
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let chatOrder = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
            .chatOrderSortDescriptors(ascending: true)
        let messages = bed.realmManager.objects(with: messageClass,
                                                predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO",
                                                                       bed.chat.uniqueIdentifier))
            .sortedResults(using: chatOrder)
        return (0..<messages.count).compactMap { index -> Entry? in
            guard let message = messages.object(at: index) as? NSObject else {
                return nil
            }
            let fileType = (message.value(forKeyPath: "messageFile.fileType") as? NSNumber)?.intValue
            return Entry(name: message.value(forKeyPath: "messageText.text") as? String
                             ?? message.value(forKeyPath: "messageFile.fileName") as? String
                             ?? "?",
                         at: (message.value(forKey: "dateInterval") as? NSNumber)?.doubleValue ?? 0,
                         senderPeerId: (message.value(forKey: "groupSenderPeerId") as? NSNumber)?.uint32Value ?? 0,
                         isReadyFile: fileType == OCTMessageFileType.ready.rawValue)
        }
    }

    /// The TRIfA layout: magic 66 77 88 11 34 35, version 01, the type, the file id; then for 0x11 the create time
    /// (4 bytes), the name (255) and the data; for 0x12 the create time, the name, the size (u64), the chunk payload
    /// and the chunk count (u32 each); for 0x13 the chunk index and size (u32 each) and its bytes. Big endian.
    private static func packets(name: String, data: Data) -> [Data] {
        var nameField = Data(name.utf8.prefix(254))
        nameField.append(Data(count: 255 - nameField.count))
        if data.count <= 36701 {
            var packet = head(type: 0x11)
            packet.append(Data(count: 4))
            packet.append(nameField)
            packet.append(data)
            return [packet]
        }
        let count = (data.count + chunkPayload - 1) / chunkPayload
        var begin = head(type: 0x12)
        begin.append(Data(count: 4))
        begin.append(nameField)
        begin.append(bigEndian(UInt64(data.count)))
        begin.append(bigEndian(UInt32(chunkPayload)))
        begin.append(bigEndian(UInt32(count)))
        var packets = [begin]
        for index in 0 ..< count {
            let part = data.subdata(in: index * chunkPayload ..< min(data.count, (index + 1) * chunkPayload))
            var chunk = head(type: 0x13)
            chunk.append(bigEndian(UInt32(index)))
            chunk.append(bigEndian(UInt32(part.count)))
            chunk.append(part)
            packets.append(chunk)
        }
        return packets
    }

    /// Magic, version 1, the type of the packet, and the file id 00..1F.
    private static func head(type: UInt8) -> Data {
        var head = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, type])
        head.append(Data((0 ..< 32).map { UInt8($0) }))
        return head
    }

    private static func bigEndian<T: FixedWidthInteger>(_ value: T) -> Data {
        return withUnsafeBytes(of: value.bigEndian) { Data($0) }
    }

    private static func content(count: Int, multiplier: Int, offset: Int, modulus: Int) -> Data {
        return Data((0 ..< count).map { UInt8(($0 * multiplier + offset) % modulus) })
    }

    private static func sha256Hex(_ data: Data) -> String {
        return SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }
}

/// What the groups submanager asks its manager for while a member's packets and texts come in (OCTSubmanagerDataSource),
/// with the stand-in for Tox and a folder of the test's own for the files of the group.
private final class MemberPacketsDataSource: NSObject {
    private let tox: MembersTox
    private let realmManager: OCTRealmManager
    private let fileStorage: GroupFilesFolder
    private let notificationCenter = NotificationCenter()

    init(tox: MembersTox, realmManager: OCTRealmManager, folder: String) {
        self.tox = tox
        self.realmManager = realmManager
        self.fileStorage = GroupFilesFolder(path: folder)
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
        return fileStorage
    }
}

/// The folders of OCTFileStorageProtocol the files of a group use, all in one folder of the test.
private final class GroupFilesFolder: NSObject {
    private let path: String

    init(path: String) {
        self.path = path
        super.init()
    }

    @objc var pathForDownloadedFilesDirectory: String {
        return path
    }

    @objc var pathForUploadedFilesDirectory: String {
        return path
    }

    @objc var pathForTemporaryFilesDirectory: String {
        return path
    }
}
